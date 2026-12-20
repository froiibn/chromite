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
import com.seizia.chromite.ext.altibase.AltibaseConstants;
import com.seizia.chromite.ext.altibase.model.AltibaseDataSource;
import com.seizia.chromite.model.data.json.JSONUtils;
import com.seizia.chromite.model.exec.plan.DBCPlanNode;
import com.seizia.chromite.model.exec.plan.DBCPlanNodeKind;
import com.seizia.chromite.model.impl.plan.AbstractExecutionPlanNode;
import com.seizia.chromite.model.meta.Property;

import java.util.*;

/**
 * Altibase execution plan node.
 *
 * 변경 이력:
 * - 2026-11-08 Chromite: 저장한 계획의 노드는 읽는 쪽이 넘긴 부모를 쓰고 스스로 자식으로 붙지 않음(자식이 두 번 들어갔다),
 *   parent_id를 담음 (evening #24의 같은 원인, docs/chromite/model-fixes.md "후속 수정 3")
 * - 2026-12-21 계획 줄이 "("로 끝나면 연산 이름을 나누다 {@code ArrayIndexOutOfBoundsException}을 냄: 끝의 빈 조각도 남김. 위에 그 깊이의 노드가
 *   없으면 {@code IllegalArgumentException} 대신 null을 돌려주어 계획 글을 읽는 쪽이 이유를 적은 오류를 냄
 *   (결함 632, docs/chromite/model-fixes.md "Altibase 계열의 빈 계획 글과 들여쓰기")
 * - 2026-12-21 INSERT 노드의 종류가 오타("INERT")로 MODIFY가 아니었음. 노드 글이 연산 줄과 그 자세한 줄이 되어 연산 이름과 옵션을 첫 줄에서만
 *   읽음. 저장한 계획 파일에 plan이 없으면 NPE 대신 빈 글(결함 633, docs/chromite/model-fixes.md "Altibase 계열 계획 나무의 형제 노드")
 * - 2026-12-21 노드 종류를 연산 이름에 든 낱말을 차례로 찾아 정해 VIEW-SCAN과 PARALLEL-SCAN-COORDINATOR가 인덱스 읽기, 인덱스 전체 읽기
 *   ("INDEX: …, FULL SCAN")가 테이블 전체 읽기가 됐다. 연산 이름 전체로 정하고 SCAN은 옵션의 INDEX 항목으로 나눔(결함 635,
 *   docs/chromite/model-fixes.md "Altibase 계열 계획 노드의 종류")
 */
public class AltibasePlanNode extends AbstractExecutionPlanNode  {

    private final AltibaseDataSource dataSource;

    private int id;
    private int parentId;

    private int depth;
    private String plan;
    AltibasePlanNode parent;
    private final List<AltibasePlanNode> nested = new ArrayList<AltibasePlanNode>();

    private String operation;
    private String options;

    /**
     * Create plan node from database result.
     */
    public AltibasePlanNode(AltibaseDataSource dataSource, int id, int depth, String plan, AltibasePlanNode parent) {
        this.id = id;
        this.dataSource = dataSource;
        this.depth = depth;
        this.plan = plan;
        this.parent = parent;
        if (this.parent == null) {
            this.parentId = 0;
        } else {
            this.parent.addChildNode(this);
            this.parentId = this.parent.getId();
        }

        // e.g. SCAN ( PARTITION: " )
        setOperation();
    }

    /**
     * Load plan from saved execution plan. The parent is the node the deserializer reads this one under, which also adds
     * it to that node's children.
     */
    public AltibasePlanNode(AltibaseDataSource dataSource, @Nullable AltibasePlanNode parent, Map<String, Object> attributes) {
        this.dataSource = dataSource;
        this.parent = parent;

        this.id = JSONUtils.getInteger(attributes, "id");
        this.depth = JSONUtils.getInteger(attributes, "depth");
        // A hand-edited file may have no plan: an empty one, as the other planners load missing attributes
        this.plan = JSONUtils.getString(attributes, "plan", "");
        this.parentId = JSONUtils.getInteger(attributes, "parent_id", 0);

        setOperation();
    }

    /**
     * Set operation type from the operator line, the first line of the plan (the detail lines follow it)
     * 1. SCAN (PARTITON:...) -> operation: SCAN, options: PARTITION...
     * 2. Otherwise -> set operation only.
     */
    private void setOperation() {
        String operatorLine = plan.split("\n", 2)[0];
        // e.g. SCAN ( PARTITION: " )
        if (operatorLine.contains("(")) {
            // Keep the trailing empty part: a plan ending with "(" still has the options part
            String[] splittedPlan = operatorLine.trim().split("\\(", -1);
            operation = splittedPlan[0].trim();
            options = splittedPlan[1].replace(")", "").trim();
        } else {
            operation = operatorLine.trim();
            options = "";
        }
    }

    /**
     * 
     * Returns its own ID
     */
    public int getId() {
        return id;
    }

    /**
     * Returns its parent ID;
     */
    public int getParentId() {
        return parentId;
    }

    /**
     * Add a node as its child.
     */
    public void addChildNode(AltibasePlanNode node) {
        nested.add(node);
    }

    @Nullable
    @Override
    public String getNodeName() {
        return operation;
    }

    /**
     * Returns operation
     */
    public String getOperation() {
        return operation;
    }

    /**
     * Returns options
     */
    public String getOptions() {
        return options;
    }

    @Nullable
    @Override
    public DBCPlanNode getParent() {
        return parent;
    }

    @NotNull
    @Override
    public Collection<? extends DBCPlanNode> getNested() {
        return nested;
    }

    /**
     * Returns depth
     */
    public int getDepth() { 
        return depth; 
    }

    /**
     * If PREF_PLAN_PREFIX option has checked, then returns prefix + string. 
     * Otherwise, returns plan string only.
     */
    @Property(order = 1, viewable = true)
    public String getPlanString() {
        if (dataSource.getContainer().getPreferenceStore().getBoolean(AltibaseConstants.PREF_PLAN_PREFIX)) {
            return getPrefix(this.depth) + plan;
        } else {
            return plan;
        }
    }

    /**
     * Returns plan as string
     */
    public String getPlan() {
        return plan;
    }

    @Override
    public String toString() {
        return getPlanString();
    }

    /**
     * Returns prefix starts with "└" and append "-" as many as its depth except root node.
     */
    private static String getPrefix(int depth) {
        StringBuilder sb = new StringBuilder();
        
        if (depth > 0) {
            sb.append("└");

            for (int i = 0; i < depth; i++) {
                sb.append('-');
            }
        }
        
        return sb.toString();
    }

    /**
     * Return debugging string for a plan node.
     */
    public String toString4Debug() {
        StringBuilder sb = new StringBuilder();

        sb.append(String.format("[depth:%3d] ", depth));

        for (int i = 0; i < depth; i++) {
            sb.append("-");
        }

        sb.append(plan).append(AltibaseConstants.NEW_LINE);
        for (AltibasePlanNode node : nested) {
            sb.append(node.toString4Debug());
        }

        return sb.toString();
    }

    /**
     * Return the parent of the node at the depth among this node and its ancestors.
     *
     * @return null if no such node has the depth, or that node is a root node
     */
    @Nullable
    public AltibasePlanNode getParentNodeAtDepth(int depth) {
        if (this.depth > depth) {
            return this.parent == null ? null : this.parent.getParentNodeAtDepth(depth);
        } else if (this.depth == depth) {
            return this.parent;
        } else {
            return null;
        }
    }

    @Nullable
    @Override
    public String getNodeType() {
        return operation;
    }

    /**
     * The kind of the operator, by its whole name: the names share words ("SCAN" in VIEW-SCAN and
     * PARALLEL-SCAN-COORDINATOR, "MERGE" in MERGE-JOIN, "GROUP" in GROUP-AGGREGATION), so a word found in the name gives
     * another operator's kind. The names are those of {@code AltibasePlanBuilder.OPERATOR_NAMES}; others (the trace log
     * graphs, the subquery lines) are DEFAULT.
     */
    @NotNull
    @Override
    public DBCPlanNodeKind getNodeKind() {
        return switch (operation) {
            case "SCAN" -> getScanKind();
            // The rows of a view (VIEW-SCAN reads them as its MATERIALIZATION child stored them) and the select list
            case "VIEW", "VIEW-SCAN", "PROJECT" -> DBCPlanNodeKind.SELECT;
            case "FILTER" -> DBCPlanNodeKind.FILTER;
            case "SORT", "LIMIT-SORT", "WINDOW SORT" -> DBCPlanNodeKind.SORT;
            case "HASH" -> DBCPlanNodeKind.HASH;
            // COUNT is a COUNT(*) without GROUP BY, counted by the node itself from the table or an index
            case "AGGREGATION", "GROUP-AGGREGATION", "GROUP-CUBE", "GROUP-ROLLUP", "COUNT" -> DBCPlanNodeKind.AGGREGATE;
            case "GROUPING" -> DBCPlanNodeKind.GROUP;
            case "JOIN", "SEMI-JOIN", "ANTI-JOIN", "LEFT-OUTER-JOIN", "FULL-OUTER-JOIN", "ANTI-OUTER-JOIN", "MERGE-JOIN",
                "SEMI-MERGE-JOIN", "ANTI-MERGE-JOIN" -> DBCPlanNodeKind.JOIN;
            case "BAG-UNION", "CONCATENATION", "RECURSIVE UNION ALL" -> DBCPlanNodeKind.UNION;
            // Duplicate removal by hashing, MINUS and INTERSECT
            case "DISTINCT", "SET-DIFFERENCE", "SET-INTERSECT" -> DBCPlanNodeKind.SET;
            case "MATERIALIZATION", "STORE" -> DBCPlanNodeKind.MATERIALIZE;
            // MERGE and MOVE are the statements, not the merge join
            case "INSERT", "MULTIPLE-INSERT", "SHARD-INSERT", "UPDATE", "DELETE", "MERGE", "MOVE", "SHARD-DML-EXECUTOR" ->
                DBCPlanNodeKind.MODIFY;
            default -> DBCPlanNodeKind.DEFAULT;
        };
    }

    /**
     * The kind of a SCAN node by its access method: an index scan names the index ("INDEX: name, RANGE SCAN" or
     * "INDEX: name, FULL SCAN"), a full table scan has only "FULL SCAN", and a RID SCAN reads records by their row ids
     * (neither a table nor an index scan).
     */
    @NotNull
    private DBCPlanNodeKind getScanKind() {
        boolean ridScan = false;
        for (String item : options.split(",")) {
            String name = item.trim();
            if (name.startsWith("INDEX:")) {
                return DBCPlanNodeKind.INDEX_SCAN;
            }
            ridScan |= name.equals("RID SCAN");
        }
        return ridScan ? DBCPlanNodeKind.DEFAULT : DBCPlanNodeKind.TABLE_SCAN;
    }
}
