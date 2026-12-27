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
package com.seizia.chromite.ext.exasol.model.plan;

import org.jkiss.code.NotNull;
import org.jkiss.code.Nullable;
import com.seizia.chromite.Log;
import com.seizia.chromite.ext.exasol.model.ExasolDataSource;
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
 * 설계: {@link #explain}은 프로파일을 켜고 문장을 실제로 실행한 뒤(INSERT/UPDATE일 수 있음) 롤백하고, {@code FLUSH STATISTICS}를 커밋한 다음
 * 프로파일을 읽고, 끝에서 다시 롤백한다. 세션은 쿼리 창의 세션(공유하면 연결의 기본 세션)이라 수동 커밋이면 그 트랜잭션에 사용자의 저장하지 않은
 * 일이 있을 수 있다. 그래서 수동 커밋이고 트랜잭션이 잃을 것을 쥐지 않았다고 알 수 없으면({@link #isNothingToLose}) 문장을 보내기 전,
 * 자동 커밋을 건드리기 전에 거절한다. 거절은 롤백하는 {@code finally}가 있는 {@code try} 앞에서 던진다. 저장점(PostgreSQL 계획기, 앱 변경 298)이
 * 아니라 거절인 이유: 중간의 커밋은 저장점으로 지킬 수 없고, 실행해 볼 Exasol 서버가 없어 오래 써 온 upstream 문장을 그대로 두고 그 앞에서 막는
 * 것만 바꿨다(사용자 결정 2026-12-10, docs/chromite/transactions.md "실행 계획의 트랜잭션"). Exasol에는 트랜잭션을 묻는 방법
 * ({@code JDBCTransactionProbe})이 없어 앱의 기록으로 정한다: 상태 줄과 닫기·끊기 질문이 읽는 그 기록이 수동 커밋이고 마지막 커밋·롤백 뒤 사용자
 * 문장이 없을 때만 진행한다. 그래서 앱의 Commit·Roll Back 뒤에는 진행하고, SELECT만 했어도 거절한다(그 트랜잭션이 쥔 것을 알 수 없음). 기록에
 * 남지 않는 일(기록을 끈 세션의 문장: "새 연결 없이" 데이터 전송 적재)은 이 기록으로 보이지 않는다(docs/chromite/transactions.md "Exasol·HANA: 실행 전 거절").
 *
 * 변경 이력:
 * - 2026-12-10 수동 커밋 세션에서 잃을 것이 있을 수 있으면(앱의 기록이 마지막 커밋·롤백 뒤 사용자 문장을 보았거나 기록이 없으면) 문장을 보내기
 *   전에 실행 계획을 거절(앱 변경 312). 전에는 중간의 롤백·커밋과 끝의 롤백이 사용자의 트랜잭션을 묻지 않고 끝냈다. Exasol 서버에서 실행해 보지 않았다
 * - 2026-12-27 문장이 실패하거나 취소돼도 프로파일을 끔. 전에는 켜진 채 남았다. Exasol 서버에서 실행해 보지 않았다 (작업 867,
 *   docs/chromite/model-fixes.md "취소되거나 실패한 계획의 세션 설정")
 *
 * @author Karl
 */
public class ExasolPlanAnalyser extends AbstractExecutionPlan {

    private static final Log LOG = Log.getLog(ExasolPlanAnalyser.class);

    private static final String PLAN_REFUSED_OPEN_TRANSACTION =
        "Commit or roll back first: the plan would end the open transaction."; //$NON-NLS-1$

    private final ExasolDataSource dataSource;
    private final String query;
    private List<ExasolPlanNode> rootNodes;
    private CachedResultSet planResults;

    ExasolPlanAnalyser(ExasolDataSource dataSource, String query) {
        this.dataSource = dataSource;
        this.query = query;
    }

    ExasolPlanAnalyser(ExasolDataSource dataSource, String query, List<ExasolPlanNode> rootNodes) {
        this.dataSource = dataSource;
        this.query = query;
        this.rootNodes = rootNodes;
    }

    @NotNull
    @Override
    public String getQueryString() {
        return query;
    }

    @NotNull
    @Override
    public String getPlanQueryString() {
        return "/*snapshot execution*/ SELECT * FROM EXA_USER_PROFILE_LAST_DAY WHERE SESSION_ID = CURRENT_SESSION AND STMT_ID = (select max(stmt_id) from EXA_USER_PROFILE_LAST_DAY where sql_text = ?)";
    }

    @NotNull
    @Override
    public List<? extends DBCPlanNode> getPlanNodes(@NotNull Map<String, Object> options) {
        return rootNodes;
    }

    public void explain(DBCSession session)
        throws DBCException {
        rootNodes = new ArrayList<>();
        JDBCSession connection = (JDBCSession) session;
        boolean oldAutoCommit;
        try {
            oldAutoCommit = connection.getAutoCommit();
        } catch (SQLException e) {
            throw new DBCException(e, session.getExecutionContext());
        }
        // Refused before the try: the statements below roll back and commit the session's transaction, and its finally
        // rolls back again; here that transaction may hold the user's work
        if (!oldAutoCommit && !isNothingToLose(connection)) {
            throw new DBCException(PLAN_REFUSED_OPEN_TRANSACTION);
        }
        try {
            if (oldAutoCommit)
                connection.setAutoCommit(false);

            try {
                // Inside the try: a canceled ON may have been done on the server
                JDBCUtils.executeSQL(connection, "ALTER SESSION SET PROFILE = 'ON'");

                //execute query
                JDBCUtils.executeSQL(connection, query);
            } finally {
                try {
                    JDBCUtils.executeSQL(connection, "ALTER SESSION SET PROFILE = 'OFF'");
                } catch (SQLException e) {
                    LOG.warn("Can't turn the profiling off", e);
                }
            }

            //rollback in case of DML
            connection.rollback();

            //alter session
            JDBCUtils.executeSQL(connection, "FLUSH STATISTICS");
            connection.commit();

            //retrieve execute info
            String planQueryString = getPlanQueryString();
            try (JDBCPreparedStatement stmt = connection.prepareStatement(planQueryString)) {
	            stmt.setString(1, query);
	            try (JDBCResultSet dbResult = stmt.executeQuery()) {
                    planResults = new CachedResultSet(planQueryString, dbResult.getMetaData());
		            while (dbResult.next()) {
		                ExasolPlanNode node = new ExasolPlanNode(null, dbResult);
		                rootNodes.add(node);
                        planResults.addRow(dbResult);
		            }
	            }
            }

        } catch (SQLException e) {
            throw new DBCException(e, session.getExecutionContext());
        } finally {

            //rollback changes because profile actually executes query and it could be INSERT/UPDATE
            try {
                connection.rollback();
                if (oldAutoCommit)
                    connection.setAutoCommit(true);
            } catch (SQLException e) {
                LOG.error("Error closing plan analyser", e);
            }
        }
    }

    /**
     * Whether ending the manual-commit session's transaction loses nothing of the user's. A database that can be asked
     * ({@link JDBCTransactionProbe}) must say so ({@link QMUtils#isNothingToLose}). Exasol cannot be asked, so the app's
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

    public ExasolDataSource getDataSource() {
        return this.dataSource;
    }


}
