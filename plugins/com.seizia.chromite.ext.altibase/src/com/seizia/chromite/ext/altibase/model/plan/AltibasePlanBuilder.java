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
 * 설계: 계획 글은 깊이 우선 순서이고 들여쓰기가 깊이다. 같은 깊이의 연속된 줄을 한 노드로 모으고, 깊이가 바뀔 때 모은 줄로 노드를 만든다.
 * 계획 줄이 없는 글(빈 글, 구분선만 있는 글)과 들여쓰기로 나무를 만들 수 없는 글은 일부만 만든 나무 대신 이유를 적은 {@link DBException}으로
 * 멈춘다. 계획 보기가 그 글을 보인다(다른 계획기처럼, 예: SQL Server의 "The server returned no execution plan").
 *
 * 변경 이력:
 * - 2026-12-21 빈 글, null, 계획 줄이 없는 글, 첫 계획 줄이 들여쓰인 글이 NPE를, 위에 같은 깊이의 줄이 없는 곳으로 내어 쓴 글이
 *   {@code IllegalArgumentException}을 내어 계획 보기에 "내부 오류"만 보였다. 줄을 모은 노드만 만들고, 계획이 없거나 나무를 만들 수 없으면
 *   {@link DBException}을 던짐. 개발자용 {@code main}의 경고도 예외와 함께 남김(결함 632, docs/chromite/model-fixes.md
 *   "Altibase 계열의 빈 계획 글과 들여쓰기")
 */
public class AltibasePlanBuilder {

    private static final Log log = Log.getLog(AltibasePlanBuilder.class);

    private static final String pattern4TrcLogSkipLine = "[\\s*|\\s*|]*-{3,}+";

    /**
     * Return plans tree structure based on the result from Altibase.
     *
     * @throws DBException if the text has no plan line, or its indentation does not form a tree
     */
    @NotNull
    public static List<AltibasePlanNode> build(AltibaseDataSource dataSource, @Nullable String planStr) throws DBException {
        List<AltibasePlanNode> rootNodes = new ArrayList<>();
        AltibasePlanNode node = null;

        String [] plans = CommonUtils.notEmpty(planStr).split("\\n");
        int idIdx = 0;
        int lineIdx = 0;
        int depth;
        int prevDepth = 0;
        String plan = null;
        StringBuilder nodeStr = null;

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

            // reset depth between trclog and plan
            if (plan.trim().length() < 1) {
                depth = 0;
                continue;
            }

            // Remove "|" in trcLog
            if (plan.startsWith("|")) {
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

            // New node required, except before the first plan line: no lines were collected yet
            if (prevDepth != depth && nodeStr != null) {
                node = createNode(dataSource, rootNodes, prevDepth, node, idIdx++, nodeStr);
                nodeStr = null;
            } 

            if (nodeStr == null)
                nodeStr = new StringBuilder();

            if (nodeStr.length() > 0)
                nodeStr.append("\n");

            nodeStr.append(plan);

            prevDepth = depth;
        }
        if (nodeStr == null) {
            // Empty text, or only separator and blank lines: the driver gave no plan for the statement
            throw new DBException("The server returned no execution plan");
        }
        // last one
        node = createNode(dataSource, rootNodes, prevDepth, node, idIdx++, nodeStr);

        return rootNodes;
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
        // The first plan line is indented, or the lines go back to a depth that no line above them has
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
                        + "|  |[[ SORTING GRAPH ]]"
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