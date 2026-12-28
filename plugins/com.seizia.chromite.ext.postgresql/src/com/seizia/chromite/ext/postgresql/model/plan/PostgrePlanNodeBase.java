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
import com.seizia.chromite.model.DBPDataSource;
import com.seizia.chromite.model.exec.plan.DBCPlanCostNode;
import com.seizia.chromite.model.exec.plan.DBCPlanNodeKind;
import com.seizia.chromite.model.impl.PropertyDescriptor;
import com.seizia.chromite.model.impl.plan.AbstractExecutionPlanNode;
import com.seizia.chromite.model.meta.Property;
import com.seizia.chromite.model.preferences.DBPPropertyDescriptor;
import com.seizia.chromite.model.preferences.DBPPropertySource;
import com.seizia.chromite.model.runtime.DBRProgressMonitor;
import com.seizia.chromite.model.sql.format.SQLFormatUtils;
import org.jkiss.utils.CommonUtils;

import java.util.*;

/**
 * Postgre execution plan node
 *
 * 설계: 노드 종류는 서버가 쓴 노드 형식 이름 전체("Node Type", 병렬 노드에 표시용으로 붙이는 "Parallel " 앞의 이름)와 외부 테이블
 * 읽기의 "Operation"으로 정한다. 형식 이름은 낱말을 함께 쓰므로 이름에 든 낱말로는 다른 노드의 종류가 나온다.
 *
 * 변경 이력:
 * - 2026-12-21 노드 종류를 형식 이름에 든 낱말을 차례로 찾아 정해 Seq Scan과 Foreign Scan이 테이블 읽기가 아니었고("foregin" 오타),
 *   Hash Join은 HASH, Gather Merge는 MERGE였다. 형식 이름 전체로 정함(결함 636, docs/chromite/model-fixes.md
 *   "Oracle·PostgreSQL 계획 노드의 종류")
 * - 2026-12-21 Join-Type, Operation, CTE-Name, Actual-Total-Time 이름을 패키지에 엶: TEXT 계획을 읽는 {@link PostgrePlanNodeText}가
 *   XML 계획과 같은 속성 이름으로 둔다(결함 639, docs/chromite/model-fixes.md "PostgreSQL TEXT 계획의 노드 이름")
 * - 2026-12-28 서버가 쓴 노드 형식을 패키지에 엶: {@link PostgreExplainResultReader}가 노드 형식이 없는 것을 가림 (작업 1130)
 */
public abstract class PostgrePlanNodeBase<NODE extends PostgrePlanNodeBase<?>> extends AbstractExecutionPlanNode implements DBCPlanCostNode, DBPPropertySource {

    static final String ATTR_JOIN_TYPE = "Join-Type";
    private static final String ATTR_HASH_COND = "Hash-Cond";
    private static final String ATTR_INDEX_COND = "Index-Cond";
    static final String ATTR_NODE_TYPE = "Node-Type";
    static final String ATTR_RELATION_NAME = "Relation-Name";
    static final String ATTR_FUNCTION_NAME = "Function-Name";
    public static final String ATTR_ALIAS = "Alias";
    static final String ATTR_TOTAL_COST = "Total-Cost";
    static final String ATTR_STARTUP_COST = "Startup-Cost";
    static final String ATTR_INDEX_NAME = "Index-Name";
    static final String ATTR_CTE_NAME = "CTE-Name";
    static final String ATTR_ACTUAL_TOTAL_TIME = "Actual-Total-Time";
    static final String ATTR_ACTUAL_ROWS = "Actual-Rows";
    static final String ATTR_PLAN_ROWS = "Plan-Rows";
    private static final String ATTR_FILTER = "Filter";
    static final String ATTR_PARALLEL_AWARE = "Parallel-Aware";
    static final String ATTR_OPERATION = "Operation";
    // Put before the node type of a parallel-aware node, as PostgreSQL does in the TEXT format
    static final String PARALLEL_PREFIX = "Parallel ";
    
    static final String ATTR_OBJECT_NAME = "Object name";

    private final DBPDataSource dataSource;
    protected NODE parent;
    protected final List<NODE> nested = new ArrayList<>();

    protected String nodeType;
    // The node type as the server wrote it, without the "Parallel " of the displayed type
    String serverNodeType;
    private String entity;
    private String cost;
    protected Map<String, String> attributes = Collections.emptyMap();

    protected PostgrePlanNodeBase(DBPDataSource dataSource, NODE parent) {
        this.parent = parent;
        this.dataSource = dataSource;

    }

    protected void setAttributes(Map<String, String> attributes) {
        this.attributes = attributes;
        nodeType = attributes.remove(ATTR_NODE_TYPE);
        serverNodeType = nodeType;
        entity = attributes.get(ATTR_RELATION_NAME);
        if (entity == null) {
            entity = attributes.get(ATTR_FUNCTION_NAME);
        }
        if (entity == null) {
            entity = attributes.get(ATTR_INDEX_NAME);
        }
        if (entity == null) {
            entity = attributes.get(ATTR_CTE_NAME);
        }
        String startCost = attributes.get(ATTR_STARTUP_COST);
        String totalCost = attributes.get(ATTR_TOTAL_COST);
        if (CommonUtils.isEmpty(startCost) && CommonUtils.isEmpty(totalCost)) {
            // "COSTS FALSE" option enabled.
            cost = "";
        } else {
            cost = startCost + " - " + totalCost;
        }
        String parallelAware = attributes.get(ATTR_PARALLEL_AWARE);
        if ("true".equals(parallelAware)) {
            // PG adds the "Parallel" word to the scan type in the TEXT format but not in XML format. In XML format, there is a special Parallel-Aware tag.
            nodeType = PARALLEL_PREFIX + nodeType;
        }
    }

    @Nullable
    @Override
    public String getNodeName() {
        return entity;
    }

    @Nullable
    @Override
    @Property(order = 0, viewable = true)
    public String getNodeType() {
        return nodeType;
    }

    @Nullable
    @Override
    public String getNodeDescription() {
        return attributes.get(ATTR_FILTER);
    }

    @Property(order = 2, viewable = true)
    public String getEntity() {
        return entity;
    }

    @Property(order = 3, viewable = true)
    public String getCost() {
        return cost;
    }

    /*
    @Property(order = 20, viewable = true)
    public String getPlanRows() {
        return attributes.get("Plan-Rows");
    }
     */

    @Property(order = 21, viewable = true)
    public String getActualRows() {
        String rows = attributes.get(ATTR_ACTUAL_ROWS);
        if (rows == null) {
            rows = attributes.get(ATTR_PLAN_ROWS);
        }
        return rows;
    }

    @Property(order = 22, viewable = true)
    public String getTotalTime() {
        return attributes.get(ATTR_ACTUAL_TOTAL_TIME);
    }

    @Nullable
    @Property(order = 23, viewable = true)
    public String getNodeCondition() {
        String cond = attributes.get(ATTR_INDEX_COND);
        if (cond == null) {
            cond = attributes.get(ATTR_HASH_COND);
        }
        if (cond == null) {
            cond = attributes.get(ATTR_FILTER);
        }
        if (!CommonUtils.isEmpty(cond)) {
            cond = SQLFormatUtils.formatSQL(dataSource, cond);
        }
        return cond;
    }

    @Nullable
    @Override
    public NODE getParent()
    {
        return parent;
    }

    @NotNull
    @Override
    public List<NODE> getNested()
    {
        return nested;
    }

    @Override
    public Number getNodeCost() {
        String totalCost = attributes.get(ATTR_TOTAL_COST);
        return totalCost == null ? null : CommonUtils.toDouble(totalCost);
    }

    @Override
    public Number getNodePercent() {
        return null;
        //        String costPercent = attributes.get(ATTR_TOTAL_COST);
        //        return costPercent == null ? null : CommonUtils.toDouble(costPercent);
    }

    @Override
    public Number getNodeDuration() {
        String time = attributes.get(ATTR_ACTUAL_TOTAL_TIME);
        return time == null ? null : CommonUtils.toDouble(time);
    }

    @Override
    public Number getNodeRowCount() {
        String rows = attributes.get(ATTR_ACTUAL_ROWS);
        if (rows == null) {
            rows = attributes.get(ATTR_PLAN_ROWS);
        }
        return rows == null ? null : CommonUtils.toLong(rows);
    }

    @Override
    public String toString() {
        StringBuilder title = new StringBuilder();
        title.append("Type: ").append(nodeType);
        String joinType = attributes.get(ATTR_JOIN_TYPE);
        if (!CommonUtils.isEmpty(joinType)) {
            title.append(" (").append(joinType).append(")");
        }
        title.append("; ");
        if (!CommonUtils.isEmpty(entity)) {
            title.append("Rel: ").append(entity).append(" ");
        }
        title.append("; Cost: ").append(cost);

        return title.toString();
    }
    
    /**
     * The kind of the node, by its whole node type as PostgreSQL writes it ("Node Type" of an XML plan, {@code ExplainNode}
     * of explain.c) and, for a foreign scan, its "Operation". The type names share words ("Hash" in Hash Join, "Merge"
     * in Merge Join and Gather Merge, "Index" in Bitmap Index Scan), so a word found in a name gives another node's kind.
     */
    @NotNull
    @Override
    public DBCPlanNodeKind getNodeKind() {
        return switch (CommonUtils.notEmpty(serverNodeType)) {
            case "Seq Scan", "Sample Scan" -> DBCPlanNodeKind.TABLE_SCAN;
            // A read of the foreign table (Operation "Select"), or an INSERT, UPDATE or DELETE done by the foreign server
            case "Foreign Scan" -> {
                String operation = attributes.get(ATTR_OPERATION);
                yield CommonUtils.isEmpty(operation) || "Select".equals(operation) ? DBCPlanNodeKind.TABLE_SCAN : DBCPlanNodeKind.MODIFY;
            }
            // Bitmap Heap Scan reads the table pages its Bitmap Index Scan found, as Index Scan does
            case "Index Scan", "Index Only Scan", "Bitmap Index Scan" -> DBCPlanNodeKind.INDEX_SCAN;
            case "Nested Loop", "Hash Join", "Merge Join" -> DBCPlanNodeKind.JOIN;
            case "Hash" -> DBCPlanNodeKind.HASH;
            case "Sort", "Incremental Sort" -> DBCPlanNodeKind.SORT;
            case "Aggregate" -> DBCPlanNodeKind.AGGREGATE;
            case "Group" -> DBCPlanNodeKind.GROUP;
            case "Append", "Merge Append", "Recursive Union" -> DBCPlanNodeKind.UNION;
            // INTERSECT and EXCEPT, and duplicate removal
            case "SetOp", "Unique" -> DBCPlanNodeKind.SET;
            case "Materialize", "Memoize" -> DBCPlanNodeKind.MATERIALIZE;
            case "Result" -> DBCPlanNodeKind.RESULT;
            // Set-returning functions in the select list, in FROM, and XMLTABLE or JSON_TABLE
            case "ProjectSet", "Function Scan", "Table Function Scan" -> DBCPlanNodeKind.FUNCTION;
            case "ModifyTable" -> DBCPlanNodeKind.MODIFY;
            default -> DBCPlanNodeKind.DEFAULT;
        };
    }

    //////////////////////////////////////////////////////////
    // Properties


    @NotNull
    @Override
    public Object getEditableValue() {
        return this;
    }

    @NotNull
    @Override
    public DBPPropertyDescriptor[] getProperties() {
        DBPPropertyDescriptor[] props = new DBPPropertyDescriptor[attributes.size()];
        int index = 0;
        for (Map.Entry<String, String> attr : attributes.entrySet()) {
            props[index++] = new PropertyDescriptor(
                    "Details",
                    attr.getKey(),
                    attr.getKey(),
                    null,
                    String.class,
                    false,
                    null,
                    null,
                    false);
        }
        return props;
    }

    @Nullable
    @Override
    public Object getPropertyValue(@Nullable DBRProgressMonitor monitor, @NotNull String id) {
        return attributes.get(id.toString());
    }

    @Override
    public boolean isPropertySet(@NotNull String id) {
        return false;//attributes.containsKey(id.toString());
    }

    @Override
    public boolean isPropertyResettable(@NotNull String id) {
        return false;
    }

    @Override
    public void resetPropertyValue(@Nullable DBRProgressMonitor monitor, @NotNull String id) {

    }

    @Override
    public void resetPropertyValueToDefault(@NotNull String id) {

    }

    @Override
    public void setPropertyValue(@Nullable DBRProgressMonitor monitor, @NotNull String id, @Nullable Object value) {

    }

}
