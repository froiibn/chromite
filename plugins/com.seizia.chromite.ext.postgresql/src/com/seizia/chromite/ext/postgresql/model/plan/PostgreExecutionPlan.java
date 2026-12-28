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
package com.seizia.chromite.ext.postgresql.model.plan;

import org.jkiss.code.NotNull;
import org.jkiss.code.Nullable;
import org.jkiss.dbeaver.DBException;
import com.seizia.chromite.Log;
import com.seizia.chromite.model.DBPDataSource;
import com.seizia.chromite.model.exec.DBCException;
import com.seizia.chromite.model.exec.DBCSavepoint;
import com.seizia.chromite.model.exec.DBCSession;
import com.seizia.chromite.model.exec.DBCTransactionManager;
import com.seizia.chromite.model.exec.SessionSavepoints;
import com.seizia.chromite.model.exec.jdbc.JDBCResultSet;
import com.seizia.chromite.model.exec.jdbc.JDBCSession;
import com.seizia.chromite.model.exec.jdbc.JDBCStatement;
import com.seizia.chromite.model.exec.plan.DBCPlanCostNode;
import com.seizia.chromite.model.exec.plan.DBCPlanNode;
import com.seizia.chromite.model.exec.plan.DBCPlanSourceFormat;
import com.seizia.chromite.model.exec.plan.DBCPlanUtils;
import com.seizia.chromite.model.exec.plan.DBCQueryPlannerConfiguration;
import com.seizia.chromite.model.impl.plan.AbstractExecutionPlan;
import com.seizia.chromite.model.qm.QMUtils;
import com.seizia.chromite.model.runtime.DBRProgressMonitor;
import com.seizia.chromite.model.sql.SQLQuery;
import com.seizia.chromite.model.sql.exec.SQLReadOnlyCheck;
import org.jkiss.utils.CommonUtils;
import org.jkiss.utils.xml.XMLUtils;
import org.w3c.dom.Document;
import org.w3c.dom.Element;
import org.xml.sax.InputSource;

import java.sql.SQLException;
import java.sql.SQLXML;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Postgre execution plan analyser
 *
 * 설계: {@link #explain}은 자기가 한 일만 되돌린다. EXPLAIN ANALYZE는 문장을 실제로 실행하고(INSERT/UPDATE일 수 있음), 실패한 EXPLAIN은
 * PostgreSQL 트랜잭션을 중단 상태로 둔다. 그래서 끝에서 늘 되돌리되, 세션은 쿼리 창의 세션(공유하면 연결의 기본 세션)이라 그 트랜잭션에
 * 사용자의 저장하지 않은 일이 있을 수 있다. 트랜잭션이 계획기의 것(자동 커밋을 계획기가 껐거나, EXPLAIN 전 트랜잭션이 잃을 것을 쥐지 않음
 * {@link QMUtils#isNothingToLose})일 때만 트랜잭션 전체를 롤백하고, 그 밖에는 EXPLAIN 앞에 잡은 저장점까지만 롤백한다(앱 변경 290/291과
 * 같은 꼴, docs/chromite/transactions.md "실행 계획의 트랜잭션"). 자동 커밋이어도 사용자가 BEGIN으로 연 트랜잭션이 있으면
 * ({@link QMUtils#isAutoCommitTransactionOpen}) 자동 커밋을 끄지 않고 같은 저장점 길로 간다. 저장점을 잡을 수 없으면 아무것도 롤백하지 않는다.
 * 그래서 데이터를 바꾸는 문장의 EXPLAIN ANALYZE는 그때 보내지 않고 거절한다: 바꾼 것이 사용자의 트랜잭션에 남아 함께 커밋되기 때문이다.
 *
 * 설계: TEXT 형식 계획({@link #parsePlanText})은 노드 나무만 노드로 읽는다. explain.c는 나무 다음에 계획 전체의 줄(Settings, Planning Time,
 * JIT 들)을 왼쪽 끝에서 쓰는데, XML 계획을 읽을 때도 첫 Query의 Plan 요소만 노드가 되고 그 줄들은 원문({@link #getPlanSourceData})에만 남기
 * 때문이다.
 *
 * 설계: 계획이 없는 EXPLAIN 결과(노드가 하나도 없음)는 빈 계획이 아니라 "The server returned no execution plan" 오류로 멈춘다. 규칙이 문장을
 * 없애거나(INSTEAD NOTHING) NOTIFY로 바꾸면, 또는 문장이 아무것도 하지 않으면(이미 있는 테이블의 CREATE TABLE AS IF NOT EXISTS) 서버는
 * 계획 대신 XML에는 Query 요소가 없는 결과를, TEXT에는 계획이 아닌 줄({@link #NO_PLAN_LINES})이나 빈 결과를 준다. SQL Server와 Altibase
 * 계열의 계획기도 같은 글로 멈춘다. 서버가 대신 한 말(그 TEXT 줄, 문장의 알림)은 오류 글에 붙인다.
 *
 * 변경 이력:
 * - 2026-12-07 수동 커밋 세션에서 사용자의 트랜잭션을 롤백하지 않음(앱 변경 298). 전에는 끝에서 늘 {@code Connection.rollback()}을 불러
 *   쿼리 창에서 저장하지 않은 변경이 실행 계획(Ctrl+L, 일반 EXPLAIN)만으로 묻지 않고 사라졌다
 * - 2026-12-21 TEXT 계획에서 나무 다음 왼쪽 끝 줄을 노드로 읽지 않음. 전에는 둘째 줄부터 새 뿌리가 되어 EXPLAIN ANALYZE의
 *   "Execution Time" 줄이 계획 전체를 바꿨고, "JIT:" 묶음의 줄은 마지막 노드의 속성이 되었다(결함 642, docs/chromite/model-fixes.md
 *   "PostgreSQL TEXT 계획의 나무 다음 줄과 속성 이름")
 * - 2026-12-21 계획이 없는 결과를 오류로 알림. 전에는 TEXT 결과가 비면 뿌리가 null인 계획이 되어 계획 보기와 계획 파일 저장이 NPE였고,
 *   계획이 아닌 TEXT 줄("NOTIFY")은 뿌리 노드가 되어 그 뒤 계획을 가렸고, XML 결과는 말 없이 빈 계획이 되었다(결함 644,
 *   docs/chromite/model-fixes.md "PostgreSQL 계획이 없는 EXPLAIN 결과")
 * - 2026-12-26 자동 커밋에서 사용자가 BEGIN으로 연 트랜잭션을 롤백하지 않음. 전에는 자동 커밋을 끄고 끝에서 트랜잭션 전체를 롤백해, 실행 계획만
 *   보아도 그 트랜잭션의 변경이 사라졌다 (작업 751, docs/chromite/transactions.md "자동 커밋에서 BEGIN으로 연 트랜잭션과 기능")
 * - 2026-12-27 사용자의 트랜잭션에서 저장점을 잡을 수 없으면 데이터를 바꾸는 문장의 EXPLAIN ANALYZE를 거절하고, 저장점이 없는 서버에는 저장점을
 *   보내지 않음 (작업 764, docs/chromite/transactions.md "저장점이 없는 서버")
 * - 2026-12-27 계획이 끝날 때까지 다른 세션의 문장을 기다리게 함. EXPLAIN과 롤백 사이에 사용자가 같은 세션에서 실행한 문장이 함께 롤백됐다
 *   (작업 782, docs/chromite/transactions.md "묻고 롤백하기를 한 동작으로")
 * - 2026-12-28 TEXT 계획의 화살표와 계획이 아닌 줄을 패키지에 엶: {@link PostgreExplainResultReader}도 씀 (작업 1130)
 * - 2026-12-28 노드가 50개 넘게 겹친 계획도 읽음({@link #MAX_XML_DEPTH}) (작업 1135, docs/chromite/model-fixes.md "깊은 XML 계획")
 */
public class PostgreExecutionPlan extends AbstractExecutionPlan {

    private static final Log log = Log.getLog(PostgreExecutionPlan.class);

    static final String NODE_PREFIX = "->  ";
    private static final String PROP_PREFIX = "  ";

    // Two elements for each node: a plan of 126 nodes, the deepest that a plan file can be read back with (Gson nests 255 levels)
    static final int MAX_XML_DEPTH = 255;

    private static final String NO_PLAN_MESSAGE = "The server returned no execution plan";
    private static final String CHANGE_REFUSED_MESSAGE =
        "Commit or roll back first: the changes of this statement could not be undone.";

    /**
     * What explain.c writes in the TEXT format in place of a plan, at the left margin: a statement that rules rewrite into
     * nothing, a NOTIFY that a rule makes, any other utility statement. The XML format writes no Query element for them
     * (nothing, {@code <Notify />}, {@code <Utility-Statement />}).
     */
    static final Set<String> NO_PLAN_LINES = Set.of(
        "Query rewrites to nothing",
        "NOTIFY",
        "Utility statements have no plan structure");

    private boolean oldQuery;
    private boolean verbose;
    private final String query;
    private final DBCQueryPlannerConfiguration configuration;
    private String planText;
    private List<DBCPlanNode> rootNodes;

    public PostgreExecutionPlan(boolean oldQuery, boolean verbose, String query, DBCQueryPlannerConfiguration configuration)
    {
        this.oldQuery = oldQuery;
        this.verbose = verbose;
        this.query = query;
        this.configuration = configuration;
    }

    public PostgreExecutionPlan(String query, List<PostgrePlanNodeExternal> nodes) {
        this.query = query;
        this.rootNodes = new ArrayList<>();
        this.rootNodes.addAll(nodes);
        this.configuration = new DBCQueryPlannerConfiguration();
    }

    @Nullable
    @Override
    public Object getPlanFeature(@NotNull String feature) {
        if (DBCPlanCostNode.FEATURE_PLAN_COST.equals(feature) ||
            DBCPlanCostNode.FEATURE_PLAN_DURATION.equals(feature) ||
            DBCPlanCostNode.FEATURE_PLAN_ROWS.equals(feature))
        {
            return true;
        }
        return super.getPlanFeature(feature);
    }

    @NotNull
    @Override
    public String getQueryString()
    {
        return query;
    }

    @NotNull
    @Override
    public String getPlanQueryString() {
        if (oldQuery) {
            return "EXPLAIN " + (verbose ? "VERBOSE " : "") + query;
        } else {
            Map<String, Object> parameters = this.configuration.getParameters();
            StringBuilder explainStat = new StringBuilder(64);
            explainStat.append("EXPLAIN (FORMAT XML");
            for (Map.Entry<String, Object> entry : CommonUtils.safeCollection(parameters.entrySet())) {
                String key = entry.getKey();
                if (PostgreQueryPlaner.PARAM_TIMING.equals(key)
                    && !CommonUtils.toBoolean(parameters.get(PostgreQueryPlaner.PARAM_ANALYSE))
                ) {
                    // We can't add TIMING if ANALYZE is not add
                    continue;
                }
                if (PostgreQueryPlaner.PARAM_COSTS.equals(key) || PostgreQueryPlaner.PARAM_TIMING.equals(key)) {
                    // COSTS and TIMING are true by default, no need to add it to query if they are true, but we need to add them
                    // if they are false. And SUMMARY is true by default only for ANALYZE parameter
                    if (!CommonUtils.toBoolean(entry.getValue())) {
                        explainStat.append(",").append(key).append(" FALSE");
                    }
                    continue;
                }
                // In other cases we can just add parameter keyword
                if (CommonUtils.toBoolean(entry.getValue())) {
                    explainStat.append(",").append(key);
                }
            }
            explainStat.append(") ").append(query);
            return explainStat.toString();
        }
    }

    @NotNull
    @Override
    public DBCPlanSourceFormat getPlanSourceDataFormat() {
        return oldQuery? DBCPlanSourceFormat.TEXT : DBCPlanSourceFormat.XML;
    }

    @Nullable
    @Override
    public Object getPlanSourceData() {
        return planText;
    }

    @NotNull
    @Override
    public List<? extends DBCPlanNode> getPlanNodes(@NotNull Map<String, Object> options)
    {
        return rootNodes;
    }

    /**
     * Runs EXPLAIN in the session and reads the plan. Afterwards undoes what the explained statement did (EXPLAIN ANALYZE
     * executes it; a failed EXPLAIN aborts the transaction), and nothing the transaction held before it:
     * <ul>
     *     <li>Auto-commit without an open transaction: it is turned off for the EXPLAIN, and the transaction, the
     *     explainer's own, is rolled back.</li>
     *     <li>Manual commit and the transaction held nothing to lose before ({@link QMUtils#isNothingToLose}): the whole
     *     transaction is rolled back, the explainer's own.</li>
     *     <li>Manual commit and the transaction may hold the user's work, or auto-commit and the user began a transaction
     *     with a statement ({@link QMUtils#isAutoCommitTransactionOpen}): rolled back to a savepoint taken before the
     *     EXPLAIN, which is released then.</li>
     *     <li>No savepoint (the server or the driver has none): nothing is rolled back, since only the whole transaction could
     *     be, the user's work with it. EXPLAIN ANALYZE of a statement that changes data is refused before it is sent.</li>
     * </ul>
     * Statements of other sessions wait meanwhile ({@link DBCTransactionManager#holdConnection}): one that joined the
     * transaction could not be kept without keeping what EXPLAIN ANALYZE did too.
     */
    public void explain(DBCSession session)
        throws DBCException
    {
        JDBCSession connection = (JDBCSession) session;
        boolean switchedAutoCommit = false;
        // Whether the transaction the EXPLAIN runs in is the explainer's own: then it is rolled back as a whole
        boolean ownTransaction = false;
        DBCSavepoint savepoint = null;
        DBCTransactionManager.ConnectionHold hold = null;
        try {
            hold = connection.getExecutionContext().holdConnection(session);
            boolean autoCommit = connection.getAutoCommit();
            if (autoCommit && !QMUtils.isAutoCommitTransactionOpen(session.getExecutionContext())) {
                connection.setAutoCommit(false);
                switchedAutoCommit = true;
                ownTransaction = true;
            } else {
                ownTransaction = !autoCommit && QMUtils.isNothingToLose(session.getExecutionContext());
                if (!ownTransaction) {
                    savepoint = setExplainSavepoint(session);
                }
            }
            try (JDBCStatement dbStat = connection.createStatement()) {
                List<String> planLines = new ArrayList<>();
                try (JDBCResultSet dbResult = dbStat.executeQuery(getPlanQueryString())) {
                    if (oldQuery) {
                        while (dbResult.next()) {
                            String planLine = dbResult.getString(1);
                            if (!CommonUtils.isEmpty(planLine)) {
                                planLines.add(planLine);
                            }
                        }
                        parsePlanText(session, planLines);
                        planText = String.join("\n", planLines);
                    } else {
                        if (dbResult.next()) {
                            SQLXML planXML = dbResult.getSQLXML(1);
                            parsePlanXML(session, planXML);
                            planText = planXML.getString();
                        }
                    }
                }
                if (CommonUtils.isEmpty(rootNodes)) {
                    throw new DBCException(getNoPlanMessage(dbStat, planLines));
                }
            }
        } catch (SQLException e) {
            throw new DBCException(e, session.getExecutionContext());
        } finally {
            // Rollback changes because EXPLAIN ANALYZE actually executes query and it could be INSERT/UPDATE,
            // only as far as the transaction is the explainer's own (see the method comment)
            try {
                if (ownTransaction) {
                    connection.rollback();
                } else if (savepoint != null) {
                    SessionSavepoints.rollback(session, savepoint);
                    releaseExplainSavepoint(session.getProgressMonitor(), savepoint);
                }
                if (switchedAutoCommit) {
                    connection.setAutoCommit(true);
                }
            } catch (SQLException | DBException e) {
                log.error("Error closing plan analyser", e);
            } finally {
                if (hold != null) {
                    hold.close();
                }
            }
        }
    }

    /**
     * A savepoint before the EXPLAIN in a transaction that may hold the user's work, or null when the
     * server or the driver has none. The driver is asked by trying, as {@code DBDResultSetDataUpdater} does: {@code supportsSavepoints()}
     * of JDBC data sources is always false (upstream).
     *
     * @throws DBCException there is none, and the EXPLAIN would leave changes in the transaction
     */
    @Nullable
    private DBCSavepoint setExplainSavepoint(@NotNull DBCSession session) throws DBCException {
        try {
            return SessionSavepoints.set(session.getProgressMonitor(), session.getExecutionContext());
        } catch (Throwable e) {
            if (changesData(session.getDataSource())) {
                throw new DBCException(CHANGE_REFUSED_MESSAGE, e);
            }
            log.debug("Can't set a savepoint before the EXPLAIN: " + e.getMessage());
            return null;
        }
    }

    /**
     * Whether the EXPLAIN runs a statement that changes data. What a function called in a SELECT does can't be seen here.
     */
    private boolean changesData(@NotNull DBPDataSource dataSource) {
        return !oldQuery && CommonUtils.toBoolean(configuration.getParameters().get(PostgreQueryPlaner.PARAM_ANALYSE))
            && SQLReadOnlyCheck.hasWritingStatement(
                dataSource, SQLReadOnlyCheck.createSyntaxManager(dataSource), List.of(new SQLQuery(dataSource, query)));
    }

    private static void releaseExplainSavepoint(@NotNull DBRProgressMonitor monitor, @NotNull DBCSavepoint savepoint) {
        try {
            SessionSavepoints.release(monitor, savepoint);
        } catch (Throwable e) {
            log.debug("Can't release the savepoint of the EXPLAIN: " + e.getMessage());
        }
    }

    /**
     * The error text of an EXPLAIN that gave no plan, with what the server said instead: the TEXT lines (explain.c's
     * {@link #NO_PLAN_LINES}) and the statement's notices (for example that the table of a CREATE TABLE AS IF NOT EXISTS
     * exists).
     */
    @NotNull
    private static String getNoPlanMessage(@NotNull JDBCStatement dbStat, @NotNull List<String> planLines) throws DBCException {
        List<String> said = new ArrayList<>();
        for (String line : planLines) {
            if (!line.isBlank()) {
                said.add(line.strip());
            }
        }
        Throwable[] warnings = dbStat.getStatementWarnings();
        if (warnings != null) {
            for (Throwable warning : warnings) {
                if (!CommonUtils.isEmpty(warning.getMessage())) {
                    said.add(warning.getMessage());
                }
            }
        }
        return said.isEmpty() ? NO_PLAN_MESSAGE : NO_PLAN_MESSAGE + ": " + String.join("; ", said);
    }

    private void parsePlanXML(DBCSession session, SQLXML planXML) throws SQLException, DBCException {
        rootNodes = new ArrayList<>();
        Document planDocument = DBCPlanUtils.parsePlanXml(new InputSource(planXML.getBinaryStream()), MAX_XML_DEPTH);
        Element queryElement = XMLUtils.getChildElement(planDocument.getDocumentElement(), "Query");
        for (Element planElement : XMLUtils.getChildElementList(queryElement, "Plan")) {
            rootNodes.add(new PostgrePlanNodeXML(session.getDataSource(), null, planElement));
        }
    }

    /**
     * Reads the TEXT format plan as explain.c writes it: the root node at the left margin, then every other line of the
     * tree indented (a child node line starts with "->  ", other lines are properties of the node above them). The first
     * line after the root at the left margin ends the tree. From there on come the plan-level lines (Settings, Query
     * Identifier, "Planning:", Planning Time, Trigger, "JIT:", Serialization, Execution Time; a block's own lines are
     * indented under it) and, for a statement that rules rewrite into several, the next plans. They are not nodes: the XML
     * reading takes the Plan elements of the first Query only, and the plan text keeps them.
     * The tree starts at the first line at the left margin that is not one of {@link #NO_PLAN_LINES}: those stand for a
     * rewritten statement without a plan, which the XML reading passes over as well (it is no Query element). Lines before
     * the tree are not read; without a tree the plan has no nodes.
     */
    private void parsePlanText(DBCSession session, List<String> lines) {
        DBPDataSource dataSource = session.getDataSource();
        List<PostgrePlanNodeText> nodes = new ArrayList<>(lines.size());
        PostgrePlanNodeText rootNode = null, curNode = null, curParentNode = null;
        int curIndent = 0;
        for (String line : lines) {
            if (rootNode == null && (line.isBlank() || line.charAt(0) == ' ' || NO_PLAN_LINES.contains(line))) {
                // Before the tree
                continue;
            }
            int lineIndent = 0;
            for (int i = lineIndent; i < line.length(); i++) {
                if (line.charAt(i) != ' ') {
                    break;
                }
                lineIndent++;
            }
            if (lineIndent == 0) {
                if (rootNode != null) {
                    // The end of the tree
                    break;
                }
                // Root node
                curParentNode = curNode = rootNode = new PostgrePlanNodeText(dataSource, null, line, lineIndent);
                nodes.add(rootNode);
            } else if (lineIndent >= curIndent) {
                // Child node
                if (line.substring(lineIndent).startsWith(NODE_PREFIX)) {
                    //log.debug("New child " + line);
                    if (lineIndent > curNode.getIndent()) {
                        curParentNode = curNode;  
                    }
                    lineIndent += NODE_PREFIX.length();
                    curNode = new PostgrePlanNodeText(dataSource, curParentNode, line, lineIndent);
                    nodes.add(0,curNode);
                } else if (lineIndent == curIndent || lineIndent == curIndent) {
                    // Property
                    curNode.addProp(line);
                    continue;
                } else {
                    curNode.addProp(line);
                    continue;
                }
                curIndent = lineIndent;
            } else if (lineIndent < curIndent) {
                if (lineIndent + NODE_PREFIX.length() < curNode.getIndent()) {
                    //need find upper parent
                    curParentNode =  rootNode;
                    for(int i = 0;i<nodes.size();i++) {
                        if(nodes.get(i).getIndent() == lineIndent - 2) {
                            curParentNode = nodes.get(i);
                            break;
                        }
                    }
                }
                if (!line.substring(lineIndent).startsWith(NODE_PREFIX)) {
                    curNode.addProp(line);
                } else {
                    lineIndent += NODE_PREFIX.length();
                    curNode = new PostgrePlanNodeText(dataSource, curParentNode, line, lineIndent);
                    nodes.add(0,curNode);
                }
                curIndent = lineIndent;
            }
        }
        rootNodes = new ArrayList<>();
        if (rootNode != null) {
            rootNodes.add(rootNode);
        }
    }

}
