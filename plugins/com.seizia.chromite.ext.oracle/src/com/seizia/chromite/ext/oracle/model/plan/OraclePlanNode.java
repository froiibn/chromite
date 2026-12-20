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
package com.seizia.chromite.ext.oracle.model.plan;

import org.jkiss.code.NotNull;
import org.jkiss.code.Nullable;
import org.jkiss.dbeaver.DBException;
import com.seizia.chromite.ext.oracle.model.OracleDataSource;
import com.seizia.chromite.ext.oracle.model.OracleObjectType;
import com.seizia.chromite.ext.oracle.model.OracleTablePhysical;
import com.seizia.chromite.model.data.json.JSONUtils;
import com.seizia.chromite.model.exec.plan.DBCPlanCostNode;
import com.seizia.chromite.model.exec.plan.DBCPlanNodeKind;
import com.seizia.chromite.model.impl.jdbc.JDBCUtils;
import com.seizia.chromite.model.impl.plan.AbstractExecutionPlanNode;
import com.seizia.chromite.model.meta.Property;
import com.seizia.chromite.model.runtime.DBRProgressMonitor;
import org.jkiss.utils.CommonUtils;
import org.jkiss.utils.IntKeyMap;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.util.*;

/**
 * Oracle execution plan node
 *
 * 변경 이력:
 * - 2026-11-08 Chromite: 적응 계획의 표시 부모로 다시 잇는 {@link #linkToDisplayParent}·{@link #clearNested}
 *   (docs/chromite/swing-sql-editor-plus.md "Oracle 적응 계획")
 * - 2026-11-08 Chromite: PARENT_ID를 {@link #getParentId}에 담음(늘 0이라 저장한 계획의 parent_id가 모두 0이었다). 저장한 계획을 읽을 때
 *   부모는 저장한 트리에서 받는다. 예전에는 parent_id(늘 0)로 부모를 찾고 스스로 자식으로 붙어, 읽는 쪽이 붙인 것과 겹쳤다
 *   (evening #24, docs/chromite/model-fixes.md "후속 수정 3")
 * - 2026-12-15 저장한 계획을 읽을 때 operation에서 붙은 options를 뗌: 쓰는 쪽은 표시용 {@link #getOperation}(연산과 옵션)을 쓰므로
 *   불러온 계획의 연산 열이 "TABLE ACCESS (FULL) (FULL)"이 되었다. 이미 저장된 파일도 그 형식이라 읽는 쪽에서 고친다
 *   (앱 변경 410, docs/chromite/swing-sql-editor-plus.md "계획 파일 저장과 불러오기")
 * - 2026-12-21 노드 종류를 OPERATION에 든 낱말을 차례로 찾아 정해 "TABLE ACCESS (FULL)"이 테이블 읽기가 아니었고(규칙 없음)
 *   HASH JOIN은 HASH, INSERT 문은 DEFAULT("inset" 오타)였다. OPERATION과 OPTIONS 값 전체로 정함(결함 636,
 *   docs/chromite/model-fixes.md "Oracle·PostgreSQL 계획 노드의 종류")
 */
public class OraclePlanNode extends AbstractExecutionPlanNode implements DBCPlanCostNode {

    public final static String CAT_DETAILS = "Details";
    
    private final OracleDataSource dataSource;
    private String statementId;
    private long plan_id;
    private Timestamp timestamp;
    private String remarks;
    private String operation;
    private String options;
    private String objectNode;
    private String objectOwner;
    private String objectName;
    private String objectAlias;
    private long objectInstance;
    private String objectType;
    private String optimizer;
    private long searchColumns;
    private int id;
    private int parentId;
    private int depth;
    private int position;
    private long cost;
    private long cardinality;
    private long bytes;
    private String otherTag;
    private String partitionStart;
    private String partitionStop;
    private long partitionId;
    private String other;
    private String distribution;
    private long cpuCost;
    private long ioCost;
    private long tempSpace;
    private String accessPredicates;
    private String filterPredicates;
    private String projection;
    private long time;
    private String qblockName;
    private String otherXml;

    private OraclePlanNode parent;
    protected final List<OraclePlanNode> nested = new ArrayList<>();
    
    /**
     * The kind of the row source, by the whole OPERATION and OPTIONS values Oracle writes in the plan table. The names
     * share words ("HASH" in HASH JOIN and HASH GROUP BY, "MERGE" in MERGE JOIN and the MERGE statement), so a word
     * found in a name gives another operation's kind. The options decide the kind where one operation does different
     * work: TABLE ACCESS FULL reads every block of the table, TABLE ACCESS BY INDEX ROWID only the rows an index found.
     * Options not listed keep the operation's own kind.
     */
    @NotNull
    @Override
    public DBCPlanNodeKind getNodeKind() {
        String opt = CommonUtils.notEmpty(options);
        return switch (CommonUtils.notEmpty(operation)) {
            case "TABLE ACCESS", "MAT_VIEW ACCESS", "MAT_VIEW REWRITE ACCESS" -> switch (opt) {
                // All blocks (INMEMORY and STORAGE say where they are read) or a sample of them; the others read by
                // rowid, a rowid range or a cluster key
                case "FULL", "SAMPLE", "INMEMORY FULL", "STORAGE FULL" -> DBCPlanNodeKind.TABLE_SCAN;
                default -> DBCPlanNodeKind.DEFAULT;
            };
            case "INDEX", "BITMAP INDEX", "DOMAIN INDEX" -> DBCPlanNodeKind.INDEX_SCAN;
            case "NESTED LOOPS", "HASH JOIN", "MERGE JOIN", "CUBE JOIN" -> DBCPlanNodeKind.JOIN;
            case "HASH" -> switch (opt) {
                case "GROUP BY", "GROUP BY PIVOT", "GROUP BY ROLLUP" -> DBCPlanNodeKind.AGGREGATE;
                case "UNIQUE" -> DBCPlanNodeKind.SET;
                default -> DBCPlanNodeKind.HASH;
            };
            case "SORT" -> switch (opt) {
                // SORT AGGREGATE applies a group function to all rows and sorts nothing
                case "AGGREGATE", "GROUP BY", "GROUP BY NOSORT", "GROUP BY PIVOT", "GROUP BY ROLLUP" -> DBCPlanNodeKind.AGGREGATE;
                case "UNIQUE", "UNIQUE NOSORT" -> DBCPlanNodeKind.SET;
                default -> DBCPlanNodeKind.SORT;
            };
            case "WINDOW" -> switch (opt) {
                case "SORT", "SORT PUSHED RANK" -> DBCPlanNodeKind.SORT;
                default -> DBCPlanNodeKind.DEFAULT;
            };
            // BUFFER SORT keeps its child's rows to read them again, it does not sort them
            case "BUFFER", "RESULT CACHE" -> DBCPlanNodeKind.MATERIALIZE;
            case "FILTER", "JOIN FILTER", "PART JOIN FILTER" -> DBCPlanNodeKind.FILTER;
            case "UNION-ALL", "UNION ALL PUSHED PREDICATE", "UNION ALL (RECURSIVE WITH)", "CONCATENATION", "UNION" -> DBCPlanNodeKind.UNION;
            case "MINUS", "INTERSECTION" -> DBCPlanNodeKind.SET;
            case "SELECT STATEMENT", "VIEW", "VIEW PUSHED PREDICATE" -> DBCPlanNodeKind.SELECT;
            // Table functions: TABLE(collection), polymorphic table functions, XMLTABLE and JSON_TABLE
            case "COLLECTION ITERATOR", "POLYMORPHIC TABLE FUNCTION", "XMLTABLE EVALUATION", "JSONTABLE EVALUATION" -> DBCPlanNodeKind.FUNCTION;
            // A WITH query materialized into a temporary table is also a LOAD AS SELECT
            case "LOAD AS SELECT" -> "(CURSOR DURATION MEMORY)".equals(opt) ? DBCPlanNodeKind.MATERIALIZE : DBCPlanNodeKind.MODIFY;
            // INTO is a table of a MULTI-TABLE INSERT
            case "INSERT STATEMENT", "UPDATE STATEMENT", "DELETE STATEMENT", "MERGE STATEMENT", "LOAD TABLE CONVENTIONAL",
                "MULTI-TABLE INSERT", "INTO", "UPDATE", "DELETE", "MERGE" -> DBCPlanNodeKind.MODIFY;
            default -> DBCPlanNodeKind.DEFAULT;
        };
    }

    /**
     * A node of a saved plan. The saved tree is the displayed plan (an adaptive plan's inactive rows are not in it), so the
     * parent is the node the deserializer reads this one under, which also adds it to that node's children.
     */
    public OraclePlanNode(OracleDataSource dataSource, @Nullable OraclePlanNode parent, Map<String, Object> attributes) {
        this.dataSource = dataSource;
        this.parent = parent;

        this.statementId = JSONUtils.getString(attributes, "statement_id");
        this.plan_id = JSONUtils.getLong(attributes, "plan_id", 0);
        this.timestamp = JSONUtils.getTimestamp(attributes, "timestamp");
        this.remarks = JSONUtils.getString(attributes, "remarks");
        this.options = JSONUtils.getString(attributes, "options");
        // The file has the displayed operation (getOperation: "TABLE ACCESS (FULL)"), the node keeps it without the options
        String savedOperation = JSONUtils.getString(attributes, "operation");
        String optionsSuffix = " (" + this.options + ")";
        this.operation = savedOperation != null && !CommonUtils.isEmpty(this.options) && savedOperation.endsWith(optionsSuffix)
            ? savedOperation.substring(0, savedOperation.length() - optionsSuffix.length()) : savedOperation;
        this.objectNode = JSONUtils.getString(attributes, "object_node");
        this.objectOwner = JSONUtils.getString(attributes, "object_owner");
        this.objectName = JSONUtils.getString(attributes, "object_name");
        this.objectAlias = JSONUtils.getString(attributes, "object_alias");
        this.objectInstance = JSONUtils.getLong(attributes, "object_instance", 0);
        this.objectType = JSONUtils.getString(attributes, "object_type");
        this.optimizer = JSONUtils.getString(attributes, "optimizer");
        this.searchColumns = JSONUtils.getLong(attributes, "search_columns", 0);
        this.id = JSONUtils.getInteger(attributes, "id");
        this.depth = JSONUtils.getInteger(attributes, "depth");
        this.position = JSONUtils.getInteger(attributes, "position");
        this.cost = JSONUtils.getLong(attributes, "cost", 0);
        this.cardinality = JSONUtils.getLong(attributes, "cardinality", 0);
        this.bytes = JSONUtils.getLong(attributes, "bytes", 0);
        this.otherTag = JSONUtils.getString(attributes, "other_tag");
        this.partitionStart = JSONUtils.getString(attributes, "partition_start");
        this.partitionStop = JSONUtils.getString(attributes, "partition_stop");
        this.partitionId = JSONUtils.getLong(attributes, "partition_id", 0);
        this.other = JSONUtils.getString(attributes, "other");
        this.distribution = JSONUtils.getString(attributes, "distribution");
        this.cpuCost = JSONUtils.getLong(attributes, "cpu_cost", 0);
        this.ioCost = JSONUtils.getLong(attributes, "io_cost", 0);
        this.tempSpace = JSONUtils.getLong(attributes, "temp_space", 0);
        this.accessPredicates = JSONUtils.getString(attributes, "access_predicates");
        this.filterPredicates = JSONUtils.getString(attributes, "filter_predicates");
        this.projection = JSONUtils.getString(attributes, "projection");
        this.time = JSONUtils.getLong(attributes, "time", 0);
        this.qblockName = JSONUtils.getString(attributes, "qblock_name");
        this.otherXml = JSONUtils.getString(attributes, "other_xml");
        this.parentId = JSONUtils.getInteger(attributes, "parent_id", 0);
    }

    public OraclePlanNode(OracleDataSource dataSource, IntKeyMap<OraclePlanNode> prevNodes, ResultSet dbResult) throws SQLException {
        this.dataSource = dataSource;
        this.statementId = JDBCUtils.safeGetString(dbResult, "statement_id");
        this.plan_id = JDBCUtils.safeGetLong(dbResult, "plan_id");
        this.timestamp = JDBCUtils.safeGetTimestamp(dbResult, "timestamp");
        this.remarks = JDBCUtils.safeGetString(dbResult, "remarks");
        this.operation = JDBCUtils.safeGetString(dbResult, "operation");
        this.options = JDBCUtils.safeGetString(dbResult, "options");
        this.objectNode = JDBCUtils.safeGetString(dbResult, "object_node");
        this.objectOwner = JDBCUtils.safeGetString(dbResult, "object_owner");
        this.objectName = JDBCUtils.safeGetString(dbResult, "object_name");
        this.objectAlias = JDBCUtils.safeGetString(dbResult, "object_alias");
        this.objectInstance = JDBCUtils.safeGetLong(dbResult, "object_instance");
        this.objectType = JDBCUtils.safeGetString(dbResult, "object_type");
        this.optimizer = JDBCUtils.safeGetString(dbResult, "optimizer");
        this.searchColumns = JDBCUtils.safeGetLong(dbResult, "search_columns");
        this.id = JDBCUtils.safeGetInt(dbResult, "id");
        this.depth = JDBCUtils.safeGetInt(dbResult, "depth");
        this.position = JDBCUtils.safeGetInt(dbResult, "position");
        this.cost = JDBCUtils.safeGetLong(dbResult, "cost");
        this.cardinality = JDBCUtils.safeGetLong(dbResult, "cardinality");
        this.bytes = JDBCUtils.safeGetLong(dbResult, "bytes");
        this.otherTag = JDBCUtils.safeGetString(dbResult, "other_tag");
        this.partitionStart = JDBCUtils.safeGetString(dbResult, "partition_start");
        this.partitionStop = JDBCUtils.safeGetString(dbResult, "partition_stop");
        this.partitionId = JDBCUtils.safeGetLong(dbResult, "partition_id");
        this.other = JDBCUtils.safeGetString(dbResult, "other");
        this.distribution = JDBCUtils.safeGetString(dbResult, "distribution");
        this.cpuCost = JDBCUtils.safeGetLong(dbResult, "cpu_cost");
        this.ioCost = JDBCUtils.safeGetLong(dbResult, "io_cost");
        this.tempSpace = JDBCUtils.safeGetLong(dbResult, "temp_space");
        this.accessPredicates = JDBCUtils.safeGetString(dbResult, "access_predicates");
        this.filterPredicates = JDBCUtils.safeGetString(dbResult, "filter_predicates");
        this.projection = JDBCUtils.safeGetString(dbResult, "projection");
        this.time = JDBCUtils.safeGetLong(dbResult, "time");
        this.qblockName = JDBCUtils.safeGetString(dbResult, "qblock_name");
        this.otherXml = JDBCUtils.safeGetString(dbResult, "other_xml");

        Integer parent_id = JDBCUtils.safeGetInteger(dbResult, "parent_id");
        if (parent_id != null) {
            parentId = parent_id;
            parent = prevNodes.get(parent_id);
        }
        if (parent != null) {
            parent.addChild(this);
        }
    }

    private void addChild(OraclePlanNode node) {
         this.nested.add(node);
    }

    /**
     * Removes the child nodes (the plan is linked again as Oracle displays it, see {@link #linkToDisplayParent}).
     */
    void clearNested() {
        nested.clear();
    }

    /**
     * Puts the node under the node Oracle displays as its parent: an adaptive plan skips its inactive rows, so the
     * displayed parent can be another node than the PARENT_ID row.
     */
    void linkToDisplayParent(@Nullable OraclePlanNode displayParent) {
        parent = displayParent;
        if (displayParent != null) {
            displayParent.addChild(this);
        }
    }

    @Nullable
    @Override
    public OraclePlanNode getParent() {
        return parent;
    }

    @NotNull
    @Override
    public Collection<OraclePlanNode> getNested() {
        return nested;
    }

    @Nullable
    @Override
    public String getNodeName() {
        return objectName;
    }

    @Nullable
    @Override
    public String getNodeType() {
        return operation;
    }

    @Nullable
    @Override
    public String getNodeDescription() {
        return null;
    }

    //@Property(name = "ID", order = 0, viewable = true, description = "Node ID")
    public int getId() {
        return id;
    }

    @Property(order = 1, viewable = true)
    public String getOperation() {
        if (CommonUtils.isEmpty(options)) {
            return operation;
        } else {
            return operation + " (" + options + ")";
        }
    }

    //@Property(name = "Options", order = 2, viewable = true, description = "A variation on the operation described in the Operation column")
    public String getOptions() {
        return options;
    }

    //@Property(name = "Type", order = 3, viewable = true, description = "Object type")
    public String getObjectType() {
        return objectType;
    }

    //@Property(name = "Owner", order = 4, viewable = true, description = "Object owner (schema)")
    //    public Object getObjectOwner()
    //    {
    //        final OracleSchema schema = dataSource.schemaCache.getCachedObject(objectOwner);
    //        return schema == null ? objectOwner : schema;
    //    }

    @Property(order = 5, viewable = true, supportsPreview = true)
    public Object getObject(DBRProgressMonitor monitor) throws DBException {
        if (monitor == null || CommonUtils.isEmpty(objectOwner) || CommonUtils.isEmpty(objectName)) {
            return objectName == null ? "" : objectName;
        }
        String objectTypeName = objectType;
        int divPos = objectTypeName == null ? -1 : objectTypeName.indexOf('(');
        if (divPos != -1) {
            objectTypeName = objectTypeName.substring(0, divPos).trim();
        }
        if (OracleObjectType.INDEX.name().equals(objectTypeName)) {
            // Get index from parent table - reading of all indexes takes too much time
            for (OraclePlanNode parentNode = parent; parentNode != null; parentNode = parentNode.getParent()) {
                final Object parentObject = parentNode.getObject(monitor);
                if (parentObject instanceof OracleTablePhysical) {
                    return ((OracleTablePhysical) parentObject).getIndex(monitor, objectName);
                }
            }
            return objectName;
        } else {
            objectTypeName = OracleObjectType.TABLE.name();
        }

        if (objectName.startsWith("X$")) {
            // Some internal stuff
            return objectName;
        }
        divPos = objectName.indexOf("(");
        String name = divPos == -1 ? objectName : objectName.substring(0, divPos);

        return OracleObjectType.resolveObject(
                monitor,
                dataSource,
                objectNode,
                objectTypeName,
                objectOwner,
                name.trim());
    }

    //@Property(name = "Alias", order = 6, viewable = true, description = "Object alias")
    public String getAlias() {
        return objectAlias;
    }

    @Property(category = CAT_DETAILS, order = 7, viewable = true)
    public String getOptimizer() {
        return optimizer;
    }

    @Property(order = 8, viewable = true)
    public long getCost() {
        return cost;
    }

    @Property(order = 9, viewable = true)
    public long getCardinality() {
        return cardinality;
    }

    @Property(category = CAT_DETAILS, order = 10, viewable = true)
    public long getBytes() {
        return bytes;
    }

    @Property(category = CAT_DETAILS, order = 20)
    public String getPartitionStart() {
        return partitionStart;
    }

    @Property(category = CAT_DETAILS, order = 21)
    public String getPartitionStop() {
        return partitionStop;
    }

    @Property(category = CAT_DETAILS, order = 22)
    public long getPartitionId() {
        return partitionId;
    }

    @Property(category = CAT_DETAILS, order = 23)
    public String getDistribution() {
        return distribution;
    }

    @Property(category = CAT_DETAILS, order = 24)
    public long getCpuCost() {
        return cpuCost;
    }

    @Property(category = CAT_DETAILS, order = 25)
    public long getIoCost() {
        return ioCost;
    }

    @Property(category = CAT_DETAILS, order = 26)
    public long getTempSpace() {
        return tempSpace;
    }

    @Property(category = CAT_DETAILS, order = 27)
    public String getAccessPredicates() {
        return accessPredicates;
    }

    @Property(category = CAT_DETAILS, order = 28)
    public String getFilterPredicates() {
        return filterPredicates;
    }

    @Property(category = CAT_DETAILS, order = 29)
    public String getProjection() {
        return projection;
    }

    @Property(category = CAT_DETAILS, order = 30)
    public long getTime() {
        return time;
    }

    @Property(category = CAT_DETAILS, order = 31)
    public String getQblockName() {
        return qblockName;
    }

    @Override
    public String toString() {
        return operation + " " + CommonUtils.toString(options) + " " + CommonUtils.toString(objectName);
    }

    @Override
    public Number getNodeCost() {
        return cost;
    }

    @Override
    public Number getNodePercent() {
        return null;
    }

    @Override
    public Number getNodeDuration() {
        return (double) cpuCost / 1000;
    }

    @Override
    public Number getNodeRowCount() {
        return cardinality;
    }

    public String getStatementId() {
        return statementId;
    }

    public long getPlanId() {
        return plan_id;
    }

    public Timestamp getTimestamp() {
        return timestamp;
    }

    public String getRemarks() {
        return remarks;
    }

    public String getObjectNode() {
        return objectNode;
    }

    public String getObjectOwner() {
        return objectOwner;
    }

    public String getObjectName() {
        return objectName;
    }

    public String getObjectAlias() {
        return objectAlias;
    }

    public long getObjectInstance() {
        return objectInstance;
    }

    public long getSearchColumns() {
        return searchColumns;
    }

    public int getParentId() {
        return parentId;
    }

    public int getDepth() {
        return depth;
    }

    public int getPosition() {
        return position;
    }

    public String getOtherTag() {
        return otherTag;
    }

    public String getOther() {
        return other;
    }

    public String getOtherXml() {
        return otherXml;
    }

    public void updateCosts() {
        if (nested != null) {
            for (OraclePlanNode child : nested) {
                child.updateCosts();
            }
        }
        if (this.cost == 0 && this.cpuCost == 0 && nested != null) {
            for (OraclePlanNode child : nested) {
                this.cost += child.cost;
                this.cpuCost += child.cpuCost;
            }
        }
    }


}
