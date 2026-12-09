/*
 * DBeaver - Universal Database Manager
 * Copyright (C) 2010-2026 DBeaver Corp and others
 * Modifications Copyright (C) 2026 Chromite contributors
 *
 * Licensed under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License.
 * You may obtain a copy of the License at
 *
 *     http://www.apache.org/licenses/LICENSE-2.0
 *
 * Unless required by applicable law or agreed to in writing, software
 * distributed under the License is distributed on an "AS IS" BASIS,
 * WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
 * See the License for the specific language governing permissions and
 * limitations under the License.
 */
package com.seizia.chromite.ext.hana.model.plan;

import org.jkiss.code.NotNull;
import org.jkiss.code.Nullable;
import com.seizia.chromite.Log;
import com.seizia.chromite.ext.hana.model.HANADataSource;
import com.seizia.chromite.model.exec.DBCException;
import com.seizia.chromite.model.exec.DBCSession;
import com.seizia.chromite.model.exec.jdbc.JDBCPreparedStatement;
import com.seizia.chromite.model.exec.jdbc.JDBCResultSet;
import com.seizia.chromite.model.exec.jdbc.JDBCSession;
import com.seizia.chromite.model.exec.jdbc.JDBCTransactionProbe;
import com.seizia.chromite.model.exec.plan.DBCPlanNode;
import com.seizia.chromite.model.exec.plan.DBCPlanSourceFormat;
import com.seizia.chromite.model.impl.jdbc.JDBCUtils;
import com.seizia.chromite.model.impl.local.CachedResultSet;
import com.seizia.chromite.model.impl.plan.AbstractExecutionPlan;
import com.seizia.chromite.model.qm.QMTransactionState;
import com.seizia.chromite.model.qm.QMUtils;

import java.sql.SQLException;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/**
 * HANA execution plan analyser
 *
 * 설계: {@link #explain}은 {@code SYS.EXPLAIN_PLAN_TABLE}을 지우고 {@code EXPLAIN PLAN}으로 채운 뒤 읽고, 끝에서 트랜잭션 전체를 롤백해 그 표의
 * 내용을 되돌린다. 세션은 쿼리 창의 세션(공유하면 연결의 기본 세션)이라 수동 커밋이면 그 트랜잭션에 사용자의 저장하지 않은 일이 있을 수 있다.
 * 그래서 수동 커밋이고 트랜잭션이 잃을 것을 쥐지 않았다고 알 수 없으면({@link #isNothingToLose}) 문장을 보내기 전, 자동 커밋을 건드리기
 * 전에 거절한다. 거절은 롤백하는 {@code finally}가 있는 {@code try} 앞에서 던진다. 저장점(PostgreSQL 계획기, 앱 변경 298)이 아니라 거절인 이유:
 * 실행해 볼 HANA 서버가 없어, 오래 써 온 upstream 문장과 롤백을 그대로 두고 그 앞에서 막는 것만 바꿨다(사용자 결정 2026-12-10,
 * docs/chromite/transactions.md "실행 계획의 트랜잭션"). HANA에는 트랜잭션을 묻는 방법({@code JDBCTransactionProbe})이 없어 앱의 기록으로
 * 정한다: 상태 줄과 닫기·끊기 질문이 읽는 그 기록이 수동 커밋이고 마지막 커밋·롤백 뒤 사용자 문장이 없을 때만 진행한다. 그래서 앱의 Commit·Roll
 * Back 뒤에는 진행하고, SELECT만 했어도 거절한다(그 트랜잭션이 쥔 것을 알 수 없음). 기록에 남지 않는 일(기록을 끈 세션, 단일 연결의 에이전트
 * 문장)은 이 기록으로 보이지 않는다(docs/chromite/transactions.md "Exasol·HANA: 실행 전 거절").
 *
 * 변경 이력:
 * - 2026-12-10 수동 커밋 세션에서 잃을 것이 있을 수 있으면 실행 계획을 거절(앱 변경 312). 전에는 끝의 롤백이 사용자의 트랜잭션을 묻지 않고
 *   롤백했다. HANA 서버에서 실행해 보지 않았다
 * - 2026-12-10 거절 조건을 앱의 기록으로 바꿈(앱 변경 312 검토): DB에 물을 수 없어 수동 커밋이면 커밋한 뒤에도 늘 거절되어 "Commit or roll it
 *   back first"가 사실이 아니었다. 문구도 동작부터 짧게 바꿈. HANA 서버에서 실행해 보지 않았다
 */
public class HANAPlanAnalyser extends AbstractExecutionPlan {

    private static final Log log = Log.getLog(HANAPlanAnalyser.class);

    private static final String PLAN_REFUSED_OPEN_TRANSACTION =
        "Commit or roll back first: the plan would end the open transaction."; //$NON-NLS-1$

    private final HANADataSource dataSource;
    private final String query;
    private List<HANAPlanNode> rootNodes;
    private CachedResultSet planResults;

    public HANAPlanAnalyser(HANADataSource dataSource, String query) {
        this.dataSource = dataSource;
        this.query = query;
    }

    @NotNull
    @Override
    public String getQueryString() {
        return query;
    }

    @NotNull
    @Override
    public String getPlanQueryString() {
        return "SELECT * FROM SYS.EXPLAIN_PLAN_TABLE";
    }

    @NotNull
    @Override
    public List<? extends DBCPlanNode> getPlanNodes(@NotNull Map<String, Object> options) {
        return rootNodes;
    }

    public void explain(DBCSession session)  throws DBCException {
        rootNodes = new ArrayList<>();
        List<HANAPlanNode> allNodes = new ArrayList<>();
        JDBCSession connection = (JDBCSession) session;
        boolean oldAutoCommit;
        try {
            oldAutoCommit = connection.getAutoCommit();
        } catch (SQLException e) {
            throw new DBCException(e, session.getExecutionContext());
        }
        // Refused before the try: its finally rolls back the whole transaction, which here may hold the user's work
        if (!oldAutoCommit && !isNothingToLose(connection)) {
            throw new DBCException(PLAN_REFUSED_OPEN_TRANSACTION);
        }
        try {
            if (oldAutoCommit)
                connection.setAutoCommit(false);

            JDBCUtils.executeSQL(connection, "DELETE FROM SYS.EXPLAIN_PLAN_TABLE");
            JDBCUtils.executeSQL(connection, "EXPLAIN PLAN FOR "+ query);

            String planQueryString = getPlanQueryString();
            try (JDBCPreparedStatement stmt = connection.prepareStatement(planQueryString)) {
                try (JDBCResultSet dbResult = stmt.executeQuery()) {
                    planResults = new CachedResultSet(planQueryString, dbResult.getMetaData());
                    while (dbResult.next()) {
                        HANAPlanNode node = new HANAPlanNode(dbResult);
                        for (HANAPlanNode parent : allNodes) {
                            if (node.getParentOperatorId() == parent.getOperatorId()) {
                                node.setParent(parent);
                                parent.addNested(node);
                            }
                        }
                        allNodes.add(node);
                        planResults.addRow(dbResult);
                    }
                }
            }
            connection.rollback();
            for (HANAPlanNode node : allNodes) {
                if (node.getParent() == null)
                    rootNodes.add(node);
            }

        } catch (SQLException e) {
            throw new DBCException(e, session.getExecutionContext());
        } finally {
            //rollback temporary EXPLAIN_PLAN_TABLE content
            try {
                connection.rollback();
                if (oldAutoCommit)
                    connection.setAutoCommit(true);
            } catch (SQLException e) {
                log.error("Error closing plan analyser", e);
            }
        }
    }

    /**
     * Whether ending the manual-commit session's transaction loses nothing of the user's. A database that can be asked
     * ({@link JDBCTransactionProbe}) must say so ({@link QMUtils#isNothingToLose}). HANA cannot be asked, so the app's
     * own record decides, the one the status line and the close and disconnect questions read: a record in manual-commit
     * mode with no user statement since its last commit or rollback. No record, or one in auto-commit mode, does not tell.
     */
    private static boolean isNothingToLose(@NotNull JDBCSession session) {
        if (session.getDataSource().getSQLDialect() instanceof JDBCTransactionProbe) {
            return QMUtils.isNothingToLose(session.getExecutionContext());
        }
        QMTransactionState state = QMUtils.getTransactionState(session.getExecutionContext());
        return state.isTransactionMode() && state.getStatus() == QMTransactionState.Status.NONE;
    }

    public HANADataSource getDataSource() {
        return this.dataSource;
    }

    @NotNull
    @Override
    public DBCPlanSourceFormat getPlanSourceDataFormat() {
        return DBCPlanSourceFormat.RESULT_SET;
    }

    @Nullable
    @Override
    public Object getPlanSourceData() {
        return planResults;
    }
}
