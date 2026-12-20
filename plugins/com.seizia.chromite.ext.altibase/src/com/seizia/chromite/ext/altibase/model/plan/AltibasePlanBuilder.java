/*
 * DBeaver - Universal Database Manager
 * Copyright (C) 2010-2024 DBeaver Corp and others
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

import com.seizia.chromite.Log;
import com.seizia.chromite.ext.altibase.AltibaseConstants;
import com.seizia.chromite.ext.altibase.model.AltibaseDataSource;
import org.jkiss.code.NotNull;
import org.jkiss.code.Nullable;
import org.jkiss.dbeaver.DBException;
import org.jkiss.utils.CommonUtils;

import java.util.ArrayList;
import java.util.List;

/**
 * Plan nodes from the plan text the Altibase driver gives for a statement.
 *
 * 설계: 계획 글은 깊이 우선 순서이고 들여쓰기가 깊이다(자식은 부모보다 한 칸 더 들여 쓴다). 서버는 계획 노드 하나를 연산 줄 한 줄로 쓰고,
 * 추적 설정이 켜져 있으면 그 뒤에 자세한 줄("[ ... ]" 머리 줄과 그 아래 줄: 조건, 열 목록)을 노드의 깊이나 더 깊이 쓴다. 그래서 연산 줄마다
 * 노드를 만들고, 자세한 줄은 앞 노드의 글에 붙인다. 같은 깊이의 연산 줄은 형제 노드다. 자세한 줄 뒤에서 한 칸 더 들여 쓴 줄은 연산 이름으로
 * 시작할 때만 자식이다(조건 줄도 그 깊이에 오기 때문이다). 추적 로그("|" 줄)의 그래프는 "[[ ... ]]" 줄마다 노드다. 빈 줄은 나무 하나의 끝이다.
 * 계획 줄이 없는 글(빈 글, 구분선만 있는 글)과 들여쓰기로 나무를 만들 수 없는 글은 일부만 만든 나무 대신 이유를 적은 {@link DBException}으로
 * 멈춘다. 계획 보기가 그 글을 보인다(다른 계획기처럼, 예: SQL Server의 "The server returned no execution plan").
 *
 * 변경 이력:
 * - 2026-12-21 빈 글, null, 계획 줄이 없는 글, 첫 계획 줄이 들여쓰인 글이 NPE를, 위에 같은 깊이의 줄이 없는 곳으로 내어 쓴 글이
 *   {@code IllegalArgumentException}을 내어 계획 보기에 "내부 오류"만 보였다. 줄을 모은 노드만 만들고, 계획이 없거나 나무를 만들 수 없으면
 *   {@link DBException}을 던짐. 개발자용 {@code main}의 경고도 예외와 함께 남김(결함 632, docs/chromite/model-fixes.md
 *   "Altibase 계열의 빈 계획 글과 들여쓰기")
 * - 2026-12-21 같은 깊이의 연속된 줄을 한 노드로 모아, 형제 연산(예: JOIN 밑의 SCAN과 VIEW)이 한 노드가 되고 조건 줄은 자식 노드가 됐다.
 *   연산 줄마다 노드를 만들고 자세한 줄은 그 노드에 붙임. 빈 줄에서 깊이를 되돌린다는 주석과 달리 쓰지 않는 변수만 바꿨다: 빈 줄에서 노드를
 *   끝내고 다음 줄부터 새 나무를 시작함. CRLF 글을 줄로 나눔. 계획 뒤의 "* " 알림 줄을 노드로 만들지 않음(결함 633,
 *   docs/chromite/model-fixes.md "Altibase 계열 계획 나무의 형제 노드")
 * - 2026-12-21 개발자용 {@code main} 예시의 "[[ SORTING GRAPH ]]" 줄에 줄바꿈이 빠져 다음 구분선이 그 줄에 붙었음(결함 635,
 *   docs/chromite/model-fixes.md "Altibase 계열 계획 노드의 종류")
 */
public class AltibasePlanBuilder {

    private static final Log log = Log.getLog(AltibasePlanBuilder.class);

    private static final String pattern4TrcLogSkipLine = "[\\s*|\\s*|]*-{3,}+";

    /**
     * Names of the plan operators, as the server writes them at the start of an operator line (the plan nodes of the
     * Performance Tuning Guide, and the DML and other operators of the server's plan output).
     */
    private static final List<String> OPERATOR_NAMES = List.of(
        "AGGREGATION", "ANTI-JOIN", "ANTI-MERGE-JOIN", "ANTI-OUTER-JOIN", "BAG-UNION", "CONCATENATION", "CONNECT BY",
        "COUNT", "COUNTER", "DELAY", "DELETE", "DISTINCT", "FILTER", "FULL-OUTER-JOIN", "GROUP-AGGREGATION", "GROUP-CUBE",
        "GROUP-ROLLUP", "GROUPING", "HASH", "INSERT", "JOIN", "LEFT-OUTER-JOIN", "LIMIT-SORT", "MATERIALIZATION", "MERGE",
        "MERGE-JOIN", "MOVE", "MULTIPLE-INSERT", "PARALLEL-QUEUE", "PARALLEL-SCAN-COORDINATOR", "PARTITION-COORDINATOR",
        "PROJECT", "RECURSIVE UNION ALL", "SCAN", "SEMI-JOIN", "SEMI-MERGE-JOIN", "SET-DIFFERENCE", "SET-INTERSECT",
        "SHARD-COORDINATOR", "SHARD-DML-EXECUTOR", "SHARD-INSERT", "SORT", "STORE", "UPDATE", "VIEW", "VIEW-SCAN",
        "WINDOW SORT");

    /**
     * Return plans tree structure based on the result from Altibase.
     *
     * @throws DBException if the text has no plan line, or its indentation does not form a tree
     */
    @NotNull
    public static List<AltibasePlanNode> build(AltibaseDataSource dataSource, @Nullable String planStr) throws DBException {
        List<AltibasePlanNode> rootNodes = new ArrayList<>();
        // The last node made: the parent of the next node is found from it by depth
        AltibasePlanNode node = null;

        String [] plans = CommonUtils.notEmpty(planStr).split("\\r?\\n");
        int idIdx = 0;
        int lineIdx = 0;
        int depth;
        String plan = null;
        // The node being read: its lines, its depth, whether its detail section began, whether it is a trace log graph
        StringBuilder nodeStr = null;
        int nodeDepth = 0;
        boolean nodeDetails = false;
        boolean nodeTrcLog = false;

        // Altibase plan string is a depth-first traversal
        for (lineIdx = 0; lineIdx < plans.length; lineIdx++) {

            plan = plans[lineIdx];

            // Skip lines
            if (plan == null || plan.matches(pattern4TrcLogSkipLine)) {
                continue;
            }

            // No need line that starts with "* SIMPLE QUERY PLAN"
            if (plan.trim().startsWith("* SIMPLE")) {
                break;
            }

            // Notes the server writes after a plan (e.g. "* AUTO STATISTICS USED: 2") are not plan lines
            if (plan.trim().startsWith("* ")) {
                continue;
            }

            // A blank line ends a tree (between the trace log and the plan, and between plans): the next line starts a new tree
            if (plan.trim().length() < 1) {
                if (nodeStr != null) {
                    createNode(dataSource, rootNodes, nodeDepth, node, idIdx++, nodeStr);
                    nodeStr = null;
                }
                node = null;
                continue;
            }

            boolean trcLog = plan.startsWith("|");
            // Remove "|" in trcLog
            if (trcLog) {
                plan = plan.substring(1);
            }

            // Count leading space to determine tree depth
            depth = plan.indexOf(plan.trim());
            plan = plan.trim();

            // Remove "|" in trcLog
            if (plan.startsWith("|")) {
                depth = depth / 2; // two spaces for a depth in case of trclog
                plan = plan.substring(1);
            }

            if (nodeStr != null && !isNodeStart(trcLog, depth, plan, nodeTrcLog, nodeDepth, nodeDetails)) {
                // A detail line of the node being read. Keep its indentation below the node: a predicate's AND/OR tree
                // is written by indentation
                nodeStr.append("\n");
                if (!trcLog) {
                    nodeStr.append(" ".repeat(Math.max(0, depth - nodeDepth)));
                    if (plan.startsWith("[")) {
                        nodeDetails = true;
                    }
                }
                nodeStr.append(plan);
                continue;
            }

            // New node required, except before the first plan line: no lines were collected yet
            if (nodeStr != null) {
                node = createNode(dataSource, rootNodes, nodeDepth, node, idIdx++, nodeStr);
            }
            nodeStr = new StringBuilder(plan);
            nodeDepth = depth;
            nodeDetails = false;
            nodeTrcLog = trcLog;
        }
        if (nodeStr == null && rootNodes.isEmpty()) {
            // Empty text, or only separator and blank lines: the driver gave no plan for the statement
            throw new DBException("The server returned no execution plan");
        }
        // last one
        if (nodeStr != null) {
            node = createNode(dataSource, rootNodes, nodeDepth, node, idIdx++, nodeStr);
        }

        return rootNodes;
    }

    /**
     * Whether a line starts a new node, given the node being read.
     *
     * <p>The server writes each plan node as one operator line. Trace settings (TRCLOG_DETAIL_PREDICATE,
     * TRCLOG_DETAIL_MTRNODE, TRCLOG_RESULT_DESC) add detail sections after it: a "[ ... ]" header line at the node's
     * depth or one deeper, and lines at that depth or deeper. The node's children come after them, one deeper, so a line
     * one deeper than the node is a child only if it is an operator line. The trace log graphs ("|" lines) start with
     * their "[[ ... ]]" header.
     */
    private static boolean isNodeStart(boolean trcLog, int depth, @NotNull String line, boolean nodeTrcLog, int nodeDepth,
            boolean nodeDetails) {
        if (trcLog != nodeTrcLog) {
            return true;
        }
        if (trcLog) {
            return line.trim().startsWith("[[");
        }
        if (line.startsWith("::")) {
            // ::SUB-QUERY BEGIN and END, written at the depth of the subquery's plan
            return true;
        }
        if (line.startsWith("[")) {
            return false;
        }
        if (!nodeDetails) {
            return true;
        }
        return depth <= nodeDepth + 1 && isOperatorLine(line);
    }

    /**
     * Whether a line is an operator line: an operator name the server writes, then nothing, a space, or "( " (functions
     * in predicates and result lists are written as "NAME(" without a space).
     */
    private static boolean isOperatorLine(@NotNull String line) {
        for (String name : OPERATOR_NAMES) {
            if (line.startsWith(name)) {
                String rest = line.substring(name.length());
                if (rest.isEmpty() || rest.startsWith(" ") || rest.startsWith("( ")) {
                    return true;
                }
            }
        }
        return false;
    }

    @NotNull
    private static AltibasePlanNode createNode(AltibaseDataSource dataSource, List<AltibasePlanNode> rootNodes, 
            int depth, @Nullable AltibasePlanNode node, int idIdx, @NotNull StringBuilder nodeStr) throws DBException {
        AltibasePlanNode parentNode = null;
        AltibasePlanNode newNode = null;

        // root node
        if (depth == 0) {
            parentNode = null;
            // not root-node
        } else if (depth > 0 && node != null) {
            // sibling
            if (node.getDepth() == depth) {
                parentNode = (AltibasePlanNode) node.getParent();
                // prevNode is parent
            } else if (node.getDepth() < depth) {
                parentNode = node;
                // prevNode.getDepth() > depth
            } else {
                parentNode = node.getParentNodeAtDepth(depth);
            }
        }
        // The first line of a tree is indented, or the lines go back to a depth that no line above them in the tree has
        if (parentNode == null && depth != 0) {
            throw new DBException("Can't read the execution plan: these lines are indented to depth " + depth
                + ", but no plan line above them has that depth:\n" + nodeStr);
        }

        newNode = new AltibasePlanNode(dataSource, idIdx, depth, nodeStr.toString(), parentNode);
        if (depth == 0) {
            rootNodes.add(newNode);
        }

        return newNode;
    }

    /**
     * Test code
     */
    public static void main(String[] args) {
        String plan =
                "||----------------------------------------------------------" + "\n"
                        + "||-------------------------------------------------" + "\n"
                        + "||[[ PROJECTION GRAPH ]]" + "\n"
                        + "||-------------------------------------------------" + "\n"
                        + "||== Cost Information ==" + "\n"
                        + "||INPUT_RECORD_COUNT : 1137.77777778" + "\n"
                        + "||OUTPUT_RECORD_COUNT: 1137.77777778" + "\n"
                        + "||RECORD_SIZE        : 12" + "\n"
                        + "||SELECTIVITY        : 1" + "\n"
                        + "||GRAPH_ACCESS_COST  : 38.5706666667" + "\n"
                        + "||GRAPH_DISK_COST    : 0" + "\n"
                        + "||GRAPH_TOTAL_COST   : 38.5706666667" + "\n"
                        + "||TOTAL_ACCESS_COST  : 11210.6750981" + "\n"
                        + "||TOTAL_DISK_COST    : 0" + "\n"
                        + "||TOTAL_ALL_COST     : 11210.6750981" + "\n"
                        + "|  |-------------------------------------------------" + "\n"
                        + "|  |[[ SORTING GRAPH ]]" + "\n"
                        + "|  |-------------------------------------------------" + "\n"
                        + "|  |== Cost Information ==" + "\n"
                        + "|  |INPUT_RECORD_COUNT : 1137.77777778" + "\n"
                        + "|  |OUTPUT_RECORD_COUNT: 1137.77777778" + "\n"
                        + "|  |RECORD_SIZE        : 12" + "\n"
                        + "|  |SELECTIVITY        : 1" + "\n"
                        + "|  |GRAPH_ACCESS_COST  : 237.832431457" + "\n"
                        + "|  |GRAPH_DISK_COST    : 0" + "\n"
                        + "|  |GRAPH_TOTAL_COST   : 237.832431457" + "\n"
                        + "|  |TOTAL_ACCESS_COST  : 11172.1044315" + "\n"
                        + "|  |TOTAL_DISK_COST    : 0" + "\n"
                        + "|  |TOTAL_ALL_COST     : 11172.1044315" + "\n"
                        + "|    |-------------------------------------------------" + "\n"
                        + "|    |[[ SELECTION GRAPH ]]" + "\n"
                        + "|    |-------------------------------------------------" + "\n"
                        + "|    |== Cost Information ==" + "\n"
                        + "|    |INPUT_RECORD_COUNT : 10240" + "\n"
                        + "|    |OUTPUT_RECORD_COUNT: 1137.77777778" + "\n"
                        + "|    |RECORD_SIZE        : 12" + "\n"
                        + "|    |SELECTIVITY        : 0.111111111111" + "\n"
                        + "|    |GRAPH_ACCESS_COST  : 10934.272" + "\n"
                        + "|    |GRAPH_DISK_COST    : 0" + "\n"
                        + "|    |GRAPH_TOTAL_COST   : 10934.272" + "\n"
                        + "|    |TOTAL_ACCESS_COST  : 10934.272" + "\n"
                        + "|    |TOTAL_DISK_COST    : 0" + "\n"
                        + "|    |TOTAL_ALL_COST     : 10934.272" + "\n"
                        + "|    |== Table Information ==" + "\n"
                        + "|    |TABLE NAME         : T50764" + "\n"
                        + "|    |  I1 : 100" + "\n"
                        + "|    |  I2 : 100" + "\n"
                        + "|    |  I3 : 100" + "\n"
                        + "|    |== Index Information ==" + "\n"
                        + "|    |== Access Method Information ==" + "\n"
                        + "|    |FULL SCAN" + "\n"
                        + "|    |  ACCESS_COST : 10934.272" + "\n"
                        + "|    |  DISK_COST   : 0" + "\n"
                        + "|    |  TOTAL_COST  : 10934.272" + "\n"
                        + "||----------------------------------------------------------" + "\n"
                        + "                   " + "\n"
                        + "-----------------------------------------------------------" + "\n"
                        + "PROJECT ( COLUMN_COUNT: 2, TUPLE_SIZE: 34, COST: 151146.46 )" + "\n"
                        + "[ TARGET INFO ]" + "\n"
                        + "sTargetColumn[0] : [2, 0],sTargetColumn->arg[X, X]" + "\n"
                        + "sTargetColumn[1] : [2, 1],sTargetColumn->arg[X, X]" + "\n"
                        + "sTargetColumn[2] : [2, 2],sTargetColumn->arg[X, X]" + "\n"
                        + " JOIN ( METHOD: NL, COST: 148444.31 )" + "\n"
                        + "  SCAN ( TABLE: CUSTOMERS, FULL SCAN, ACCESS: ??, COST: 116.76 )" + "\n"
                        + "  VIEW ( ORDERS_T, ACCESS: ??, COST: 14.49 )" + "\n"
                        + "   PROJECT ( COLUMN_COUNT: 6, TUPLE_SIZE: 48, COST: 2.81 )" + "\n"
                        + "    VIEW ( ACCESS: ??, COST: 2.02 )" + "\n"
                        + "     BAG-UNION" + "\n"
                        + "      PROJECT ( COLUMN_COUNT: 6, TUPLE_SIZE: 48, COST: 0.67 )" + "\n"
                        + "       SCAN ( TABLE: ORDERS ORDERS_01, INDEX: SYS.ODR_IDX2, RANGE SCAN, ACCESS: ??, COST: 0.41 )" + "\n"
                        + "        [ VARIABLE KEY ]" + "\n"
                        + "        OR" + "\n"
                        + "         AND" + "\n"
                        + "          CUSTOMERS.CNO = ORDERS_01.CNO" + "\n"
                        + "        [ FILTER ]" + "\n"
                        + "        ORDERS_01.QTY >= 10000" + "\n"
                        + "      PROJECT ( COLUMN_COUNT: 6, TUPLE_SIZE: 48, COST: 0.67 )" + "\n"
                        + "       SCAN ( TABLE: ORDERS ORDERS_02, INDEX: SYS.ODR_IDX2, RANGE SCAN, ACCESS: ??, COST: 0.41 )" + "\n"
                        + "        [ VARIABLE KEY ]" + "\n"
                        + "        OR" + "\n"
                        + "         AND" + "\n"
                        + "          CUSTOMERS.CNO = ORDERS_02.CNO" + "\n"
                        + "        [ FILTER ]" + "\n"
                        + "        ORDERS_02.QTY >= 10000" + "\n"
                        + "      PROJECT ( COLUMN_COUNT: 6, TUPLE_SIZE: 48, COST: 0.67 )" + "\n"
                        + "       SCAN ( TABLE: ORDERS ORDERS_03, INDEX: ODR_IDX2, RANGE SCAN, ACCESS: ??, COST: 0.41 ) " + "\n"
                        + "        [ VARIABLE KEY ]" + "\n"
                        + "        OR" + "\n"
                        + "         AND" + "\n"
                        + "          CUSTOMERS.CNO = ORDERS_03.CNO" + "\n"
                        + "        [ FILTER ]" + "\n"
                        + "        ORDERS_03.QTY >= 10000" + "\n"
                        + "-----------------------------------------------------------" + "\n"
                        + "                   " + "\n"
                        + "-----------------------------------------------------------" + "\n"
                        + "PROJECT ( COLUMN_COUNT: 3, TUPLE_SIZE: 12, COST: 127.83 )" + "\n"
                        + "[ TARGET INFO ]" + "\n"
                        + "sTargetColumn[0] : [2, 0],sTargetColumn->arg[X, X]" + "\n"
                        + "sTargetColumn[1] : [2, 1],sTargetColumn->arg[X, X]" + "\n"
                        + "sTargetColumn[2] : [2, 2],sTargetColumn->arg[X, X]" + "\n"
                        + "[ RESULT ]" + "\n"
                        + "T50764.I1" + "\n"
                        + "T50764.I2" + "\n"
                        + "T50764.I3" + "\n"
                        + " SORT ( ITEM_SIZE: 16, ITEM_COUNT: 16, ACCESS: 16, COST: 127.39 )" + "\n"
                        + " [ myNode NODE INFO, SELF: 3, REF1: 2, REF2: -1 ]" + "\n"
                        + " sMtrNode[0] : src[2, ROWPTR],dst[3, 0]" + "\n"
                        + " sMtrNode[1] : src[2, *0],dst[3, 1]" + "\n"
                        + " [ RESULT ]" + "\n"
                        + " #T50764.I1" + "\n"
                        + " T50764.I2" + "\n"
                        + " T50764.I3" + "\n"
                        + "  SCAN ( TABLE: SYS.T50764, FULL SCAN, ACCESS: 16, COST: 124.68 )" + "\n"
                        + "  [ SELF NODE INFO, SELF: 2 ]" + "\n"
                        + "  [ RESULT ]" + "\n"
                        + "  T50764.I1" + "\n"
                        + "  T50764.I2" + "\n"
                        + "  T50764.I3" + "\n"
                        + "-----------------------------------------------------------" + "\n"
                        + "* SIMPLE QUERY PLAN";

        try {

            if (!AltibaseConstants.DEBUG) {
                return;
            }
            
            for(AltibasePlanNode node:AltibasePlanBuilder.build(null, plan)) {
                log.debug(node.toString4Debug());
            }
        } catch (Exception e) {
            log.warn("Can't build the plan of the sample text", e);
        }
    }
}