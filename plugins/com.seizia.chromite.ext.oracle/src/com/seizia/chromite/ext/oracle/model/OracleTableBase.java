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
package com.seizia.chromite.ext.oracle.model;

import org.jkiss.code.NotNull;
import org.jkiss.code.Nullable;
import org.jkiss.dbeaver.DBException;
import com.seizia.chromite.DBDatabaseException;
import com.seizia.chromite.Log;
import com.seizia.chromite.ext.oracle.model.source.OracleStatefulObject;
import com.seizia.chromite.model.*;
import com.seizia.chromite.model.exec.jdbc.JDBCPreparedStatement;
import com.seizia.chromite.model.exec.jdbc.JDBCResultSet;
import com.seizia.chromite.model.exec.jdbc.JDBCSession;
import com.seizia.chromite.model.exec.jdbc.JDBCStatement;
import com.seizia.chromite.model.impl.DBObjectNameCaseTransformer;
import com.seizia.chromite.model.impl.jdbc.JDBCUtils;
import com.seizia.chromite.model.impl.jdbc.cache.JDBCObjectCache;
import com.seizia.chromite.model.impl.jdbc.cache.JDBCStructCache;
import com.seizia.chromite.model.impl.jdbc.struct.JDBCTable;
import com.seizia.chromite.model.impl.jdbc.struct.JDBCTableColumn;
import com.seizia.chromite.model.meta.*;
import com.seizia.chromite.model.runtime.DBRProgressMonitor;
import com.seizia.chromite.model.struct.*;
import com.seizia.chromite.model.struct.cache.DBSObjectCache;
import com.seizia.chromite.model.struct.rdb.DBSTableForeignKey;
import com.seizia.chromite.model.struct.rdb.DBSTableIndex;
import com.seizia.chromite.runtime.DBWorkbench;
import org.jkiss.utils.CommonUtils;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.*;

/**
 * OracleTable base
 *
 * 변경 이력:
 * - 2026-12-26 Chromite: {@link #readAttributeKeys}: the navigator reads the names of the primary key's columns with a list of
 *   columns, for their icons (task 757, docs/chromite/column-key-icons.md).
 * - 2026-12-26 Chromite: {@link #getSupportedFeatures}: a materialized view that is not FOR UPDATE, and the table that holds its
 *   rows, take no data changes (task 760, docs/chromite/oracle-materialized-view-names.md).
 * - 2026-12-28 Chromite: {@link #getObjectId}: tells a table from another one that took its name. Not a DBPObjectWithLongId: the
 *   number would become part of the navigator node's id, which saved virtual foreign keys refer to (task 1111,
 *   docs/chromite/swing-explorer-object-actions.md "바꿀 테이블을 서버에 묻기").
 * - 2026-12-29 Chromite: a failed read of the comments is an error, not an empty comment: Schema Compare took it for a table
 *   without one and offered to remove the target's (task 1211, docs/chromite/unread-table-parts.md "설명을 읽지 못하면").
 * - 2026-12-29 Chromite: {@link #getSeparateColumns}: transfers read INVISIBLE columns, whose values were left out without a word
 *   (task 1246, docs/chromite/swing-data-transfer.md "INVISIBLE 열").
 */
public abstract class OracleTableBase extends JDBCTable<OracleDataSource, OracleSchema>
    implements DBPNamedObject2, DBPRefreshableObject, OracleStatefulObject, DBPObjectWithLazyDescription, DBSEntityConstrainable, DBSDescriptionEditable,
    DBSAttributeKeyReader, DBSEntitySeparateColumns
{
    private static final Log log = Log.getLog(OracleTableBase.class);

    @Nullable
    private volatile Set<String> primaryKeyColumns;

    public static class TableAdditionalInfo {
        public volatile boolean loaded = false;

        boolean isLoaded() { return loaded; }
    }

    public static class AdditionalInfoValidator implements IPropertyCacheValidator<OracleTableBase> {
        @Override
        public boolean isPropertyCached(@NotNull OracleTableBase object, @NotNull Object propertyId) {
            return object.getAdditionalInfo().isLoaded() // for isLazy() check when property already loaded in the cache returns true
                || object.getDataSource().getDataTypeCache().isFullyCached();
        }
    }

    public static class CommentsValidator implements IPropertyCacheValidator<OracleTableBase> {
        @Override
        public boolean isPropertyCached(@NotNull OracleTableBase object, @NotNull Object propertyId)
        {
            return object.comment != null;
        }
    }

    private final TablePrivCache tablePrivCache = new TablePrivCache();

    @Nullable
    public abstract TableAdditionalInfo getAdditionalInfo();

    protected abstract String getTableTypeName();

    protected boolean valid;
    private boolean readOnlyMaterializedView;
    private Date created;
    private Date lastDDLTime;
    private long objectId;
    private String comment;

    protected OracleTableBase(OracleSchema schema, String name, boolean persisted)
    {
        super(schema, name, persisted);
    }

    protected OracleTableBase(OracleSchema oracleSchema, ResultSet dbResult)
    {
        super(oracleSchema, true);
        setName(JDBCUtils.safeGetString(dbResult, OracleConstants.COLUMN_OBJECT_NAME));
        this.valid = OracleConstants.RESULT_STATUS_VALID.equals(JDBCUtils.safeGetString(dbResult, OracleConstants.COLUMN_STATUS));
        this.created = JDBCUtils.safeGetTimestamp(dbResult, OracleConstants.COLUMN_CREATED);
        this.lastDDLTime = JDBCUtils.safeGetTimestamp(dbResult, OracleConstants.COLUMN_LAST_DDL_TIME);
        this.objectId = JDBCUtils.safeGetLong(dbResult, OracleConstants.COLUMN_OBJECT_ID);
        // Null for other tables and views
        this.readOnlyMaterializedView =
            OracleConstants.RESULT_NO_VALUE.equals(JDBCUtils.safeGetString(dbResult, OracleConstants.COLUMN_MVIEW_UPDATABLE));
        //this.comment = JDBCUtils.safeGetString(dbResult, "COMMENTS");
    }

    protected OracleTableBase(@NotNull OracleSchema oracleSchema, @NotNull String name) {
        // Table partition
        super(oracleSchema, true);
        setName(name);
        this.valid = true;
    }

    @NotNull
    @Override
    public String[] getSupportedFeatures() {
        if (readOnlyMaterializedView) {
            // The server refuses INSERT, UPDATE and DELETE (ORA-01732), but not TRUNCATE
            return new String[] {FEATURE_DATA_COUNT, FEATURE_DATA_FILTER, FEATURE_DATA_SEARCH, FEATURE_DATA_TRUNCATE};
        }
        return super.getSupportedFeatures();
    }

    @Override
    public JDBCStructCache<OracleSchema, ? extends JDBCTable, ? extends JDBCTableColumn> getCache()
    {
        return getContainer().getTableCache();
    }

    @Override
    @NotNull
    public OracleSchema getSchema()
    {
        return super.getContainer();
    }

    @NotNull
    @Override
    @Property(viewable = true, editable = true, valueTransformer = DBObjectNameCaseTransformer.class, order = 1)
    public String getName()
    {
        return super.getName();
    }

    @Nullable
    @Override
    public String getDescription()
    {
        return getComment();
    }

    @Property(viewable = true, order = 13, visibleIf = OracleTableNotPartitionPropertyValidator.class)
    public Date getCreated() {
        return created;
    }

    @Property(viewable = true, order = 14, visibleIf = OracleTableNotPartitionPropertyValidator.class)
    public Date getLastDDLTime() {
        return lastDDLTime;
    }

    /**
     * The number of the object on the server, which an ALTER and a rename keep; 0 for a new table, a partition and where the
     * table list was read without it (the connection's alternative table query).
     */
    long getObjectId() {
        return objectId;
    }

    @NotNull
    @Override
    public String getFullyQualifiedName(@NotNull DBPEvaluationContext context)
    {
        return DBUtils.getFullQualifiedName(getDataSource(),
            getContainer(),
            this);
    }

    @Property(viewable = true, editable = true, updatable = true, length = PropertyLength.MULTILINE, order = 100,
        visibleIf = OracleTableNotPartitionPropertyValidator.class)
    @LazyProperty(cacheValidator = CommentsValidator.class)
    public String getComment(DBRProgressMonitor monitor) throws DBException {
        if (comment == null) {
            if (isPersisted() && !DBWorkbench.getPlatform().isUnitTestMode()) {
                try (JDBCSession session = DBUtils.openMetaSession(monitor, this, "Load table comments")) {
                    comment = CommonUtils.notEmpty(queryTableComment(session));
                } catch (SQLException e) {
                    throw new DBDatabaseException(e, getDataSource());
                }
            } else {
                comment = "";
            }
        }
        return comment;
    }

    @Nullable
    @Override
    public String getDescription(@NotNull DBRProgressMonitor monitor) throws DBException {
        return getComment(monitor);
    }

    @Association
    public Collection<OracleDependencyGroup> getDependencies(DBRProgressMonitor monitor) {
        return OracleDependencyGroup.of(this);
    }

    @Association
    public List<? extends OracleTableColumn> getCachedAttributes()
    {
        final DBSObjectCache<OracleTableBase, OracleTableColumn> childrenCache = getContainer().getTableCache().getChildrenCache(this);
        if (childrenCache != null) {
            return childrenCache.getCachedObjects();
        }
        return Collections.emptyList();
    }

    protected String queryTableComment(JDBCSession session) throws SQLException {
        return JDBCUtils.queryString(
            session,
            "SELECT COMMENTS FROM " + OracleUtils.getAdminAllViewPrefix(session.getProgressMonitor(), (OracleDataSource) session.getDataSource(), "TAB_COMMENTS") + " " +
                "WHERE OWNER=? AND TABLE_NAME=? AND TABLE_TYPE=?",
            getSchema().getName(),
            getName(),
            getTableTypeName());
    }

    void loadColumnComments(DBRProgressMonitor monitor) throws DBException {
        try {
            try (JDBCSession session = DBUtils.openMetaSession(monitor, this, "Load table column comments")) {
                try (JDBCPreparedStatement stat = session.prepareStatement("SELECT COLUMN_NAME,COMMENTS FROM " +
                    OracleUtils.getAdminAllViewPrefix(session.getProgressMonitor(), (OracleDataSource) session.getDataSource(), "COL_COMMENTS") + " cc " +
                    "WHERE CC.OWNER=? AND cc.TABLE_NAME=?"))
                {
                    stat.setString(1, getSchema().getName());
                    stat.setString(2, getName());
                    try (JDBCResultSet resultSet = stat.executeQuery()) {
                        while (resultSet.next()) {
                            String colName = resultSet.getString(1);
                            String colComment = resultSet.getString(2);
                            OracleTableColumn col = getAttribute(monitor, colName);
                            if (col == null) {
                                log.warn("Column '" + colName + "' not found in table '" + getFullyQualifiedName(DBPEvaluationContext.DDL) + "'");
                            } else {
                                col.setComment(CommonUtils.notEmpty(colComment));
                            }
                        }
                    }
                }
            }
            for (OracleTableColumn col : CommonUtils.safeCollection(getAttributes(monitor))) {
                col.cacheComment();
            }
        } catch (SQLException e) {
            throw new DBDatabaseException(e, getDataSource());
        }
    }

    public String getComment()
    {
        return comment;
    }

    @Override
    public void setDescription(@Nullable String description) {
        setComment(description);
    }

    public void setComment(String comment)
    {
        this.comment = comment;
    }

    @Override
    public List<OracleTableColumn> getAttributes(@NotNull DBRProgressMonitor monitor)
        throws DBException
    {
        return getContainer().getTableCache().getChildren(monitor, getContainer(), this);
    }

    /**
     * The columns of a table with INVISIBLE ones, which {@code SELECT *} leaves out. They have no position, and come last.
     */
    @Nullable
    @Override
    public List<OracleTableColumn> getSeparateColumns(@NotNull DBRProgressMonitor monitor) throws DBException {
        List<OracleTableColumn> columns = new ArrayList<>();
        List<OracleTableColumn> invisible = new ArrayList<>();
        for (OracleTableColumn column : CommonUtils.safeCollection(getAttributes(monitor))) {
            if (column.isInvisible()) {
                invisible.add(column);
            } else if (!column.isHidden()) {
                columns.add(column);
            }
        }
        if (invisible.isEmpty()) {
            return null;
        }
        columns.addAll(invisible);
        return columns;
    }

    @Override
    public OracleTableColumn getAttribute(@NotNull DBRProgressMonitor monitor, @NotNull String attributeName)
        throws DBException
    {
        return getContainer().getTableCache().getChild(monitor, getContainer(), this, attributeName);
    }

    @Override
    public void readAttributeKeys(@NotNull DBRProgressMonitor monitor) throws DBException {
        if (!isPersisted() || primaryKeyColumns != null || getContainer().getConstraintCache().getCachedObjects(this) != null) {
            return;
        }
        // Not through the constraint cache: it reads every constraint of the table, also the text of each check
        Set<String> columns = new HashSet<>();
        try (JDBCSession session = DBUtils.openMetaSession(monitor, this, "Read primary key columns")) {
            try (JDBCPreparedStatement dbStat = session.prepareStatement(
                "SELECT " + OracleUtils.getSysCatalogHint(getDataSource()) + " col.COLUMN_NAME\n" +
                    "FROM " + OracleUtils.getAdminAllViewPrefix(monitor, getDataSource(), "CONSTRAINTS") + " c, " +
                    OracleUtils.getAdminAllViewPrefix(monitor, getDataSource(), "CONS_COLUMNS") + " col\n" +
                    "WHERE c.OWNER=? AND c.TABLE_NAME=? AND c.CONSTRAINT_TYPE='P'\n" +
                    "AND col.OWNER=c.OWNER AND col.TABLE_NAME=c.TABLE_NAME AND col.CONSTRAINT_NAME=c.CONSTRAINT_NAME")
            ) {
                dbStat.setString(1, getContainer().getName());
                dbStat.setString(2, getName());
                try (JDBCResultSet dbResult = dbStat.executeQuery()) {
                    while (dbResult.next()) {
                        columns.add(dbResult.getString(1));
                    }
                }
            }
        } catch (SQLException e) {
            throw new DBDatabaseException(e, getDataSource());
        }
        primaryKeyColumns = columns;
    }

    /**
     * Names of the primary key's columns, or null if {@link #readAttributeKeys} has not read them.
     */
    @Nullable
    Set<String> getPrimaryKeyColumns() {
        return primaryKeyColumns;
    }

    void clearPrimaryKeyColumns() {
        primaryKeyColumns = null;
    }

    @Override
    public DBSObject refreshObject(@NotNull DBRProgressMonitor monitor) throws DBException
    {
        clearPrimaryKeyColumns();
        getContainer().getConstraintCache().clearObjectCache(this);
        getContainer().getTableTriggerCache().clearObjectCache(this);

        return getContainer().getTableCache().refreshObject(monitor, getContainer(), this);
    }

    @Nullable
    @Association
    public List<OracleTableTrigger> getTriggers(@NotNull DBRProgressMonitor monitor)
        throws DBException
    {
        return getSchema().getTableTriggerCache().getObjects(monitor, getSchema(), this);
    }

    @Override
    public Collection<? extends DBSTableIndex> getIndexes(@NotNull DBRProgressMonitor monitor) throws DBException
    {
        return null;
    }

    @NotNull
    @Override
    public List<DBSEntityConstraintInfo> getSupportedConstraints() {
        return List.of(
            DBSEntityConstraintInfo.of(DBSEntityConstraintType.PRIMARY_KEY, OracleTableConstraint.class),
            DBSEntityConstraintInfo.of(DBSEntityConstraintType.UNIQUE_KEY, OracleTableConstraint.class),
            DBSEntityConstraintInfo.of(DBSEntityConstraintType.INDEX, OracleTableIndex.class),
            DBSEntityConstraintInfo.of(DBSEntityConstraintType.CHECK, OracleTableConstraint.class)
        );
    }

    @Nullable
    @Override
    @Association
    public Collection<OracleTableConstraint> getConstraints(@NotNull DBRProgressMonitor monitor)
        throws DBException
    {
        return getContainer().getConstraintCache().getObjects(monitor, getContainer(), this);
    }

    public OracleTableConstraint getConstraint(DBRProgressMonitor monitor, String ukName)
        throws DBException
    {
        return getContainer().getConstraintCache().getObject(monitor, getContainer(), this, ukName);
    }

    public DBSTableForeignKey getForeignKey(DBRProgressMonitor monitor, String ukName) throws DBException
    {
        return DBUtils.findObject(getAssociations(monitor), ukName);
    }

    @Override
    public Collection<OracleTableForeignKey> getAssociations(@NotNull DBRProgressMonitor monitor) throws DBException
    {
        return null;
    }

    @Override
    public Collection<OracleTableForeignKey> getReferences(@NotNull DBRProgressMonitor monitor) throws DBException
    {
        return null;
    }

    public String getDDL(DBRProgressMonitor monitor, OracleDDLFormat ddlFormat, Map<String, Object> options)
        throws DBException
    {
        return OracleUtils.getDDL(monitor, getTableTypeName(), this, ddlFormat, options);
    }

    @NotNull
    @Override
    public DBSObjectState getObjectState()
    {
        return valid ? DBSObjectState.NORMAL : DBSObjectState.INVALID;
    }

    public static OracleTableBase findTable(DBRProgressMonitor monitor, OracleDataSource dataSource, String ownerName, String tableName) throws DBException
    {
        OracleSchema refSchema = dataSource.getSchema(monitor, ownerName);
        if (refSchema == null) {
            log.warn("Referenced schema '" + ownerName + "' not found");
            return null;
        } else {
            OracleTableBase refTable = refSchema.getTableCache().getObject(monitor, refSchema, tableName);
            if (refTable == null && tableName != null) {
                refTable = refSchema.getTableCache().readReferencedTable(monitor, refSchema, tableName);
            }
            if (refTable == null) {
                log.warn("Referenced table '" + tableName + "' not found in schema '" + ownerName + "'");
            }
            return refTable;
        }
    }

    @Association
    public Collection<OraclePrivTable> getTablePrivs(DBRProgressMonitor monitor) throws DBException
    {
        return tablePrivCache.getAllObjects(monitor, this);
    }

    static class TablePrivCache extends JDBCObjectCache<OracleTableBase, OraclePrivTable> {
        @NotNull
        @Override
        protected JDBCStatement prepareObjectsStatement(
            @NotNull JDBCSession session,
            @NotNull OracleTableBase tableBase) throws SQLException {

            final OracleDataSource dataSource = tableBase.getDataSource();
            final boolean hasDBA = dataSource
                .isViewAvailable(session.getProgressMonitor(), OracleConstants.SCHEMA_SYS, OracleConstants.VIEW_DBA_TAB_PRIVS);
            final boolean hasCommonTypeCols = dataSource.isAtLeastV12();
            final boolean hasHierarchy = dataSource.isAtLeastV9();

            final String ownerColTab = hasDBA ? "OWNER" : "TABLE_SCHEMA";

            // avoid ANSI CAST(...) here: Oracle (8.x) raises ORA-00600 on CAST within a UNION ALL.
            final String hierarchyTabExpr = hasHierarchy ? "p.HIERARCHY" : "TO_CHAR(NULL)";
            final String commonTabExpr = hasDBA && hasCommonTypeCols ? "p.COMMON" : "TO_CHAR(NULL)";
            final String typeTabExpr   = hasDBA && hasCommonTypeCols ? "p.TYPE"   : "'TABLE'";
            final String commonColExpr = hasDBA && hasCommonTypeCols ? "p.COMMON" : "TO_CHAR(NULL)";
            final String typeColExpr   = "'COLUMN'";

            final String tabView = hasDBA ? "DBA_TAB_PRIVS" : "ALL_TAB_PRIVS";
            final String colView = hasDBA ? "DBA_COL_PRIVS" : "ALL_COL_PRIVS";

            final JDBCPreparedStatement dbStat = session.prepareStatement("""
                SELECT
                    p.GRANTEE,
                    p.%s,
                    p.TABLE_NAME,
                    NULL AS COLUMN_NAME,
                    p.GRANTOR,
                    p.PRIVILEGE,
                    p.GRANTABLE,
                    %s AS HIERARCHY,
                    %s AS COMMON,
                    %s AS TYPE
                FROM %s p
                WHERE p.%s = ? AND p.TABLE_NAME = ?
                UNION ALL
                SELECT
                    p.GRANTEE,
                    p.%s,
                    p.TABLE_NAME,
                    p.COLUMN_NAME,
                    p.GRANTOR,
                    p.PRIVILEGE,
                    p.GRANTABLE,
                    NULL AS HIERARCHY,
                    %s AS COMMON,
                    %s AS TYPE
                FROM %s p
                WHERE p.%s = ? AND p.TABLE_NAME = ?
                """.formatted(
                    ownerColTab, hierarchyTabExpr, commonTabExpr, typeTabExpr, tabView, ownerColTab,
                    ownerColTab, commonColExpr, typeColExpr, colView, ownerColTab)
            );
            dbStat.setString(1, tableBase.getSchema().getName());
            dbStat.setString(2, tableBase.getName());
            dbStat.setString(3, tableBase.getSchema().getName());
            dbStat.setString(4, tableBase.getName());
            return dbStat;
        }

        @Override
        protected OraclePrivTable fetchObject(
            @NotNull JDBCSession session,
            @NotNull OracleTableBase tableBase,
            @NotNull JDBCResultSet resultSet) throws SQLException, DBException {

            String type = JDBCUtils.safeGetString(resultSet, "TYPE");
            if (OraclePrivTableColumn.COLUMN_TYPE.equals(type)) {
                return new OraclePrivTableColumn(tableBase, resultSet);
            } else {
                return new OraclePrivTable(tableBase, resultSet);
            }
        }
    }

}
