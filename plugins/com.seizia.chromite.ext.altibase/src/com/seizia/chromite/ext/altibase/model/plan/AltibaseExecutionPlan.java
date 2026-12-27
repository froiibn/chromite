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
package com.seizia.chromite.ext.altibase.model.plan;

import org.jkiss.code.NotNull;
import org.jkiss.code.Nullable;
import org.jkiss.dbeaver.DBException;
import com.seizia.chromite.Log;
import com.seizia.chromite.ext.altibase.AltibaseConstants;
import com.seizia.chromite.ext.altibase.AltibaseConstants.ExplainPlan;
import com.seizia.chromite.ext.altibase.model.AltibaseDataSource;
import com.seizia.chromite.model.exec.DBCException;
import com.seizia.chromite.model.exec.jdbc.JDBCSession;
import com.seizia.chromite.model.exec.plan.DBCPlanNode;
import com.seizia.chromite.model.exec.plan.DBCPlanSourceFormat;
import com.seizia.chromite.model.impl.plan.AbstractExecutionPlan;

import java.lang.reflect.InvocationTargetException;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.SQLException;
import java.util.List;
import java.util.Map;

/**
 * Altibase execution plan: the plan text the driver gives for a statement, as plan nodes.
 *
 * 설계: 예상 계획은 쿼리 창의 세션에서 만든다. 드라이버의 계획 모드는 세션에 남으므로 켜기 전 값을 읽어 두었다가 어느 단계가
 * 실패해도 되돌린다(실제 계획과 같은 메서드, {@link AltibaseActualPlanProvider}). 실패는 서버의 메시지와 코드를 단 오류로 던진다.
 *
 * 변경 이력:
 * - 2026-11-08 Chromite: 실행한 문장의 실제 계획 글자로 만드는 생성자(실제 계획 토글, {@link AltibaseActualPlanProvider},
 *   docs/chromite/swing-sql-editor-plus.md "실제 계획 토글을 Altibase·Oracle로")
 * - 2026-12-21 계획 문장을 닫지 못한 오류를 표준 오류 출력이 아니라 로그에 경고로 남김: 스택 추적이 앱 로그에 없어 오류 보고에서 빠졌다
 *   (결함 630, docs/chromite/model-fixes.md "Altibase 계열의 표준 오류 스택 추적")
 * - 2026-12-21 계획을 만들지 못하면 오류를 던짐(전에는 로그에 한 줄을 남기고 빈 계획이나 앞 계획을 돌려줌), 계획 모드를 켜기 전 값으로
 *   되돌림(전에는 켠 채 두어 그 세션의 다음 문장에 계획 모드가 남았다), 쓰지 않는 문장 준비를 지움
 *   (결함 631, docs/chromite/model-fixes.md "Altibase 계열 예상 계획의 오류와 계획 모드")
 * - 2026-12-21 실제 계획 생성자가 계획 글을 읽지 못한 오류({@link AltibasePlanBuilder#build})를 던짐(결함 632, docs/chromite/model-fixes.md
 *   "Altibase 계열의 빈 계획 글과 들여쓰기")
 * - 2026-12-27 모드 켜기 자체가 실패하거나 취소돼도 되돌림. 서버에서 실행해 보지 않았다 (작업 867,
 *   docs/chromite/model-fixes.md "취소되거나 실패한 계획의 세션 설정")
 */
public class AltibaseExecutionPlan extends AbstractExecutionPlan {

    static final Log log = Log.getLog(AltibaseExecutionPlan.class);
    
    private AltibaseDataSource dataSource;
    private JDBCSession session;
    private final String query;
    private List<AltibasePlanNode> rootNodes;
    private String planQuery;

    /**
     * Read from database
     */
    public AltibaseExecutionPlan(AltibaseDataSource dataSource, JDBCSession session, String query) {
        this.dataSource = dataSource;
        this.session = session;
        this.query = query;
        this.planQuery = "";
    }
    
    /**
     * Plan of a statement that was executed: the plan text the driver gave for it, which is also the plan source.
     */
    AltibaseExecutionPlan(AltibaseDataSource dataSource, String query, String planText) throws DBException {
        this.dataSource = dataSource;
        this.query = query;
        this.planQuery = planText;
        this.rootNodes = AltibasePlanBuilder.build(dataSource, planText);
    }

    /** 
     * Deserialize execution plan
     */
    public AltibaseExecutionPlan(String query, List<AltibasePlanNode> nodes) {
        this.query = query;
        this.rootNodes = nodes;
    }

    /**
     * Get Execution Plan by firing query to database. 
     */
    public void explain() throws DBException {
        rootNodes = AltibasePlanBuilder.build(dataSource, getExplainPlan(session, query));
    }

    @NotNull
    @Override
    public String getQueryString() {
        return query;
    }

    @NotNull
    @Override
    public String getPlanQueryString() {
        return "";
    }

    @NotNull
    @Override
    public DBCPlanSourceFormat getPlanSourceDataFormat() {
        return DBCPlanSourceFormat.TEXT;
    }

    @Nullable
    @Override
    public Object getPlanSourceData() {
        return planQuery;
    }

    @NotNull
    @Override
    public List<? extends DBCPlanNode> getPlanNodes(@NotNull Map<String, Object> options) {
        return rootNodes;
    }

    /**
     * The plan text of the query. The session's explain plan mode is set to the configured type for the statement and set
     * back to what it was before, also when a step fails.
     */
    @NotNull
    private String getExplainPlan(@NotNull JDBCSession session, @NotNull String query) throws DBException {
        ExplainPlan expPlan = AltibaseConstants.ExplainPlan.getByIndex(
                dataSource.getContainer().getPreferenceStore().getInt(
                        AltibaseConstants.PREF_EXPLAIN_PLAN_TYPE));
        Connection conn = AltibaseActualPlanProvider.getConnection(session);
        byte previousMode = AltibaseActualPlanProvider.readExplainPlanMode(conn);
        String plan;
        try {
            // Inside the try: a canceled change may have been done on the server
            AltibaseActualPlanProvider.setExplainPlanMode(session, conn, expPlan.getArgValue());
            plan = readExplainPlan(session, conn, expPlan, query);
        } catch (Throwable e) {
            try {
                AltibaseActualPlanProvider.setExplainPlanMode(session, conn, previousMode);
            } catch (DBException resetError) {
                log.warn("Can't set the explain plan mode of the session back", resetError);
                e.addSuppressed(resetError);
            }
            throw e;
        }
        // Also after a plan that was read: a failure to set the mode back is thrown, the session's next statement would run in it
        AltibaseActualPlanProvider.setExplainPlanMode(session, conn, previousMode);
        planQuery = plan;
        return plan;
    }

    @NotNull
    private static String readExplainPlan(
        @NotNull JDBCSession session,
        @NotNull Connection conn,
        @NotNull ExplainPlan expPlan,
        @NotNull String query
    ) throws DBException {
        try {
            PreparedStatement stmt = conn.prepareStatement(query);
            try {
                // In case of EXPLAIN_PLAN_ON, need to execute query
                if (expPlan == AltibaseConstants.ExplainPlan.ON) {
                    if (query.trim().toUpperCase().startsWith("SELECT")) {
                        stmt.executeQuery();
                    } else {
                        stmt.execute();
                    }
                }
                return (String) stmt.getClass().getMethod(AltibaseActualPlanProvider.GET_EXPLAIN_PLAN).invoke(stmt);
            } finally {
                try {
                    stmt.close();
                } catch (SQLException e) {
                    log.warn("Can't close the explain plan statement", e);
                }
            }
        } catch (SQLException e) {
            throw new DBCException(e, session.getExecutionContext());
        } catch (InvocationTargetException e) {
            if (e.getTargetException() instanceof SQLException sqlError) {
                throw new DBCException(sqlError, session.getExecutionContext());
            }
            throw new DBException("Can't read the explain plan of the statement", e.getTargetException());
        } catch (ReflectiveOperationException e) {
            throw new DBException("The driver does not give statement plans (getExplainPlan)", e);
        }
    }
}
