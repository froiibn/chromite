/*
 * DBeaver - Universal Database Manager
 * Copyright (C) 2010-2026 DBeaver Corp and others
 * Modifications Copyright (C) 2026-2027 Chromite contributors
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
package com.seizia.chromite.ext.postgresql.model;

import org.jkiss.code.NotNull;
import org.jkiss.code.Nullable;
import com.seizia.chromite.DBDatabaseException;
import org.jkiss.dbeaver.DBException;
import com.seizia.chromite.Log;
import com.seizia.chromite.ext.postgresql.PostgreConstants;
import com.seizia.chromite.ext.postgresql.PostgreUtils;
import com.seizia.chromite.model.DBPScriptObject;
import com.seizia.chromite.model.DBUtils;
import com.seizia.chromite.model.data.DBDPseudoAttribute;
import com.seizia.chromite.model.data.DBDPseudoAttributeContainer;
import com.seizia.chromite.model.exec.DBCException;
import com.seizia.chromite.model.exec.jdbc.JDBCPreparedStatement;
import com.seizia.chromite.model.exec.jdbc.JDBCResultSet;
import com.seizia.chromite.model.exec.jdbc.JDBCSession;
import com.seizia.chromite.model.exec.jdbc.JDBCStatement;
import com.seizia.chromite.model.impl.jdbc.JDBCUtils;
import com.seizia.chromite.model.impl.jdbc.cache.JDBCObjectCache;
import com.seizia.chromite.model.impl.struct.AbstractTableConstraint;
import com.seizia.chromite.model.meta.Association;
import com.seizia.chromite.model.meta.IPropertyValueValidator;
import com.seizia.chromite.model.meta.Property;
import com.seizia.chromite.model.runtime.DBRProgressMonitor;
import com.seizia.chromite.model.struct.*;
import com.seizia.chromite.model.struct.cache.SimpleObjectCache;
import org.jkiss.utils.ArrayUtils;
import org.jkiss.utils.CommonUtils;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.*;
import java.util.stream.Collectors;

/**
 * PostgreTable
 *
 * 설계: 파티션 키(Partition by)는 CREATE TABLE에서만 정한다. PostgreSQL은 있는 테이블의 파티션 방식을 바꾸는 문장이 없어
 * 저장된 테이블에서는 고칠 수 없는 속성이다.
 *
 * 변경 이력:
 * - 2026-11-08 Partition by를 저장된 테이블에서 읽기 전용으로 함(전에는 고칠 수 있어 잘못된 ALTER TABLE … PARTITION BY를 만듦)
 *   (docs/chromite/model-fixes.md "PostgreSQL Partition by")
 * - 2026-12-26 {@link #getReferences}가 외래 키의 참조 테이블을 객체가 아니라 OID로 비교함. 새로 고침은 테이블 객체를 새로 만들어서, 새로 고치기
 *   전에 받은 테이블과 다른 스키마에서 참조되는 테이블의 참조가 빠졌다 (작업 750, docs/chromite/postgresql-references-after-refresh.md)
 * - 2026-12-26 {@link #readAttributeKeys}: 열 목록을 보일 때 기본 키의 열 번호만 읽음. 제약 조건 캐시를 채우면 외래 키마다 참조 테이블의 열까지
 *   읽는다 (작업 755, docs/chromite/column-key-icons.md)
 * - 2026-12-27 {@link #getSupportedFeatures}가 INHERITS로 상속하는 테이블이 있음을 알림. 테이블 목록을 읽을 때 받은 값이라 문장을 더 보내지 않는다
 *   (작업 820, docs/chromite/swing-grid-editing.md "키가 한 행을 가리키지 않을 때")
 * - 2026-12-29 찾지 못한 상위 테이블을 적음({@link #isSuperTableMissing}): DDL이 INHERITS를 말없이 빼지 않는다 (작업 1083,
 *   docs/chromite/table-ddl-read-errors.md)
 * - 2027-01-02 {@link #isForceRowLevelSecurity}: 행 보안이 소유자에게도 적용되는지를 테이블 목록에서 읽음. 테이블 DDL이 쓴다 (작업 1399,
 *   docs/chromite/model-fixes.md "테이블 DDL의 FORCE ROW LEVEL SECURITY")
 * - 2027-01-02 {@link #getRowSecurity}, {@link #getSchemaPolicies}: 스키마 비교가 읽는 행 보안. 정책은 스키마의 모든 테이블 것을 질의 하나로
 *   읽는다 (작업 1399, docs/chromite/schema-compare.md "PostgreSQL의 행 보안")
 */
public abstract class PostgreTable extends PostgreTableReal
    implements PostgreTableContainer, DBDPseudoAttributeContainer, DBSEntityConstrainable, DBSAttributeKeyReader
{
    private static final Log log = Log.getLog(PostgreTable.class);

    private final SimpleObjectCache<PostgreTable, PostgreTableForeignKey> foreignKeys = new SimpleObjectCache<>();
    //private List<PostgreTablePartition>  partitions  = null;

    private final PolicyCache policyCache = new PolicyCache();

    private boolean hasOids;
    private long tablespaceId;
    private List<PostgreTableInheritance> superTables;
    // A parent is left out of the list above, as it was not found
    private boolean superTableMissing;
    private List<PostgreTableInheritance> subTables;
    private boolean hasSubClasses;

    private boolean hasPartitions;
    private boolean hasRowLevelSecurity;
    private boolean forceRowLevelSecurity;
    private String partitionKey;
    private String partitionRange;
    private long depObjectId;
    private long depObjectAttrNumber;
    // Numbers of the primary key's columns, null until read
    @Nullable
    private volatile Set<Integer> primaryKeyColumns;

    public PostgreTable(PostgreTableContainer container)
    {
        super(container);
    }

    public PostgreTable(
        PostgreTableContainer container,
        ResultSet dbResult)
    {
        super(container, dbResult);

        if (getDataSource().getServerType().supportsHasOidsColumn()) {
            this.hasOids = JDBCUtils.safeGetBoolean(dbResult, "relhasoids");
        }
        this.tablespaceId = JDBCUtils.safeGetLong(dbResult, "reltablespace");
        this.hasSubClasses = JDBCUtils.safeGetBoolean(dbResult, "relhassubclass");

        this.partitionKey = getDataSource().isServerVersionAtLeast(10, 0) ? JDBCUtils.safeGetString(dbResult, "partition_key")  : null;
        this.hasPartitions = this.partitionKey != null;
        this.hasRowLevelSecurity = getDataSource().getServerType().supportsRowLevelSecurity()
            && JDBCUtils.safeGetBoolean(dbResult, "relrowsecurity");
        this.forceRowLevelSecurity = getDataSource().getServerType().supportsRowLevelSecurity()
            && JDBCUtils.safeGetBoolean(dbResult, "relforcerowsecurity");
    }

    // Copy constructor
    public PostgreTable(DBRProgressMonitor monitor, PostgreTableContainer container, PostgreTable source, boolean persisted) throws DBException {
        super(monitor, container, source, persisted);
        this.hasOids = source.hasOids;
        this.tablespaceId = container == source.getContainer() ? source.tablespaceId : 0;

        this.partitionKey = source.partitionKey;

        PostgreSchema.IndexCache indexCache = getSchema().getIndexCache();
        if (indexCache != null) {
            for (PostgreIndex srcIndex : CommonUtils.safeCollection(source.getIndexes(monitor))) {
                if (srcIndex.isPrimaryKeyIndex()) {
                    continue;
                }
                PostgreIndex constr = new PostgreIndex(monitor, this, srcIndex);
                indexCache.cacheObject(constr);
            }
        }

/*
        // Copy FKs
        List<PostgreTableForeignKey> fkList = new ArrayList<>();
        for (PostgreTableForeignKey srcFK : CommonUtils.safeCollection(source.getForeignKeys(monitor))) {
            PostgreTableForeignKey fk = new PostgreTableForeignKey(monitor, this, srcFK);
            if (fk.getReferencedConstraint() != null) {
                fk.setName(fk.getName() + "_copy"); // Fix FK name - they are unique within schema
                fkList.add(fk);
            } else {
                log.debug("Can't copy association '" + srcFK.getName() + "' - can't find referenced constraint");
            }
        }
        this.foreignKeys.setCache(fkList);
*/
    }

    public SimpleObjectCache<PostgreTable, PostgreTableForeignKey> getForeignKeyCache() {
        return foreignKeys;
    }

    public boolean isTablespaceSpecified() {
        return tablespaceId != 0;
    }

    @Property(viewable = true, editable = true, updatable = true, order = 20, listProvider = TablespaceListProvider.class)
    public PostgreTablespace getTablespace(DBRProgressMonitor monitor) throws DBException {
        if (tablespaceId == 0) {
            return getDatabase().getDefaultTablespace(monitor);
        }
        return PostgreUtils.getObjectById(monitor, getDatabase().tablespaceCache, getDatabase(), tablespaceId);
    }

    public void setTablespace(PostgreTablespace tablespace) {
        this.tablespaceId = tablespace.getObjectId();
    }

    @Override
    public boolean isView() {
        return false;
    }

    @Property(editable = true, updatable = true, order = 40, visibleIf = PostgreColumnHasOidsValidator.class)
    public boolean isHasOids() {
        return hasOids;
    }

    public void setHasOids(boolean hasOids) {
        this.hasOids = hasOids;
    }

    @Property(viewable = true, updatable = true, order = 41, visibleIf = PostgreColumnHasRowLevelSecurity.class)
    public boolean isHasRowLevelSecurity() {
        return hasRowLevelSecurity;
    }

    public void setHasRowLevelSecurity(boolean hasRowLevelSecurity) {
        this.hasRowLevelSecurity = hasRowLevelSecurity;
    }

    /**
     * Whether row security applies to the table's owner too. The server keeps it apart from {@link #isHasRowLevelSecurity}: a
     * table can have it while row security is off.
     */
    public boolean isForceRowLevelSecurity() {
        return forceRowLevelSecurity;
    }

    /**
     * What is turned on of the table's row security, in the words of ALTER TABLE (ENABLE, FORCE). Null when the server has none.
     */
    @Nullable
    @Property(hidden = true)
    public List<String> getRowSecurity() {
        if (!getDataSource().getServerType().supportsRowLevelSecurity()) {
            return null;
        }
        List<String> clauses = new ArrayList<>();
        if (hasRowLevelSecurity) {
            clauses.add("ENABLE");
        }
        if (forceRowLevelSecurity) {
            clauses.add("FORCE");
        }
        return clauses;
    }

    /**
     * The primary key of a partitioned table covers its partitions; that of a table with INHERITS children only its own rows.
     */
    @NotNull
    @Override
    public String[] getSupportedFeatures() {
        String[] features = super.getSupportedFeatures();
        return hasSubClasses && !hasPartitions && getDataSource().getServerType().supportsInheritance()
            ? ArrayUtils.add(String.class, features, DBSDataManipulator.FEATURE_DATA_INHERITED_ROWS) : features;
    }

    @Property(viewable = true, order = 42)
    public boolean hasPartitions() {
        return hasPartitions;
    }

    // Set by CREATE TABLE only: PostgreSQL can't partition an existing table (no ALTER TABLE … PARTITION BY)
    @Property(viewable = true, editable = true, order = 43)
    public String getPartitionKey() {
        return partitionKey;
    }

    public void setPartitionKey(String partitionKey) {
        this.partitionKey = partitionKey;
    }

    @Override
    protected void fetchStatistics(JDBCResultSet dbResult) throws DBException, SQLException {
        super.fetchStatistics(dbResult);
        if (diskSpace != null && diskSpace == 0 && hasSubClasses) {
            // Prefetch partitions (shouldn't be too expensive, we already have all tables in cache)
            getPartitions(dbResult.getSession().getProgressMonitor());
        }
    }

    @Override
    public long getStatObjectSize() {
        if (diskSpace != null && subTables != null) {
            long partSizeSum = diskSpace;
            for (PostgreTableInheritance ti : subTables) {
                PostgreTableBase partTable = ti.getParentObject();
                if (partTable.isPartition() && partTable instanceof PostgreTableReal) {
                    partSizeSum += ((PostgreTableReal) partTable).getStatObjectSize();
                }
            }
            return partSizeSum;
        }
        return super.getStatObjectSize();
    }

    @Override
    public Collection<PostgreIndex> getIndexes(@NotNull DBRProgressMonitor monitor) throws DBException {
        if (!getDataSource().getServerType().supportsIndexes()) {
            return Collections.emptyList();
        }
        return getSchema().getIndexes(monitor, this);
    }

    @NotNull
    @Override
    public String getObjectDefinitionText(@NotNull DBRProgressMonitor monitor, @NotNull Map<String, Object> options) throws DBException {
        return DBStructUtils.generateTableDDL(monitor, this, options, false);
    }

    private boolean hasOidPseudoAttribute() {
        return this.hasOids && getDataSource().getServerType().supportsOids();
    }

    @Nullable
    @Override
    public DBDPseudoAttribute[] getPseudoAttributes() {
        if (this.hasOidPseudoAttribute()) {
            return new DBDPseudoAttribute[]{PostgreConstants.PSEUDO_ATTR_OID};
        } else {
            return null;
        }
    }

    @NotNull
    @Override
    public DBDPseudoAttribute[] getAllPseudoAttributes(@NotNull DBRProgressMonitor monitor) throws DBException {
        return DBDPseudoAttribute.EMPTY_ARRAY;
    }

    @Association
    @Override
    public synchronized Collection<? extends DBSEntityAssociation> getAssociations(@NotNull DBRProgressMonitor monitor)
        throws DBException
    {

        final List<PostgreTableInheritance> superTables = getSuperInheritance(monitor);
        final Collection<PostgreTableForeignKey> foreignKeys = getForeignKeys(monitor);
        if (CommonUtils.isEmpty(superTables)) {
            return foreignKeys;
        } else if (CommonUtils.isEmpty(foreignKeys)) {
            return superTables;
        }
        List<DBSEntityAssociation> agg = new ArrayList<>(superTables.size() + foreignKeys.size());
        agg.addAll(superTables);
        agg.addAll(foreignKeys);
        return agg;
    }

    @Override
    public Collection<? extends DBSEntityAssociation> getReferences(@NotNull DBRProgressMonitor monitor) throws DBException {
        if (monitor == null || monitor.isForceCacheUsage()) {
            return null;
        }
        List<DBSEntityAssociation> refs = new ArrayList<>(
            CommonUtils.safeList(getSubInheritance(monitor)));
        // Obtain a list of schemas containing references to this table to avoid fetching everything
        try (JDBCSession session = DBUtils.openMetaSession(monitor, this, "Read referencing schemas")) {
            try (JDBCPreparedStatement dbStat = session.prepareStatement("SELECT DISTINCT connamespace FROM pg_catalog.pg_constraint WHERE confrelid=?")) {
                dbStat.setLong(1, getObjectId());
                try (JDBCResultSet dbResult = dbStat.executeQuery()) {
                    while (dbResult.next()) {
                        final long schemaId = JDBCUtils.safeGetLong(dbResult, 1);
                        final PostgreSchema schema = getContainer().getDatabase().getSchema(monitor, schemaId);
                        if (schema == null) {
                            continue;
                        }
                        final Collection<PostgreTableForeignKey> allForeignKeys =
                            schema.getConstraintCache().getTypedObjects(monitor, schema, PostgreTableForeignKey.class);
                        for (PostgreTableForeignKey constraint : allForeignKeys) {
                            if (isSameTable(constraint.getAssociatedEntity())) {
                                refs.add(constraint);
                            }
                        }
                    }
                }
            } catch (SQLException e) {
                throw new DBDatabaseException(e, getDataSource());
            }
        }
        return refs;
    }

    @Association
    public Collection<PostgreTableForeignKey> getForeignKeys(@NotNull DBRProgressMonitor monitor) throws DBException {
        return getSchema().getConstraintCache().getTypedObjects(monitor, getSchema(), this, PostgreTableForeignKey.class);
    }

    @Nullable
    @Property(viewable = false, optional = true, order = 30)
    public List<PostgreTableBase> getSuperTables(DBRProgressMonitor monitor) throws DBException {
        final List<PostgreTableInheritance> si = getSuperInheritance(monitor);
        if (CommonUtils.isEmpty(si)) {
            return null;
        }
        List<PostgreTableBase> result = new ArrayList<>(si.size());
        for (int i1 = 0; i1 < si.size(); i1++) {
            result.add(si.get(i1).getAssociatedEntity());
        }
        return result;
    }

    /**
     * Sub tables = child tables
     */
    @Nullable
    @Property(viewable = false, optional = true, order = 31)
    public List<PostgreTableBase> getSubTables(DBRProgressMonitor monitor) throws DBException {
        final List<PostgreTableInheritance> si = getSubInheritance(monitor);
        if (CommonUtils.isEmpty(si)) {
            return null;
        }
        List<PostgreTableBase> result = new ArrayList<>(si.size());
        for (PostgreTableInheritance aSi : si) {
            PostgreTableBase table = aSi.getParentObject();
            if (!table.isPartition()) {
                result.add(table);
            }
        }
        return result;
    }

    @Nullable
    public List<PostgreTableInheritance> getSuperInheritance(DBRProgressMonitor monitor) throws DBException {
        if (superTables == null && getDataSource().getServerType().supportsInheritance() && isPersisted() && monitor != null) {
            if (monitor.isForceCacheUsage()) {
                return Collections.emptyList();
            }
            superTables = initSuperTables(monitor);
        }
        return superTables == null || superTables.isEmpty() ? null : superTables;
    }

    /**
     * Whether the table inherits from one that {@link #getSuperInheritance} doesn't have. The lists show the others; a DDL
     * without it would make the table without the columns it inherits.
     */
    public boolean isSuperTableMissing() {
        return superTableMissing;
    }

    void setSuperTableMissing() {
        superTableMissing = true;
    }

    void addSuperTableInheritance(PostgreTableBase superTable, int seqNum) {
        PostgreTableInheritance inheritance = new PostgreTableInheritance(this, superTable, seqNum, true);
        if (superTables == null) {
            superTables = new ArrayList<>();
        }
        superTables.add(inheritance);
    }

    void nullifyEmptySuperTableInheritance() {
        if (superTables == null) {
            superTables = new ArrayList<>();
        }
    }

    void resetSuperInheritance() {
        superTables = null;
        superTableMissing = false;
    }

    private List<PostgreTableInheritance> initSuperTables(DBRProgressMonitor monitor) throws DBException {
        List<PostgreTableInheritance> inheritanceList = new ArrayList<>();
        try (JDBCSession session = DBUtils.openMetaSession(monitor, this, "Load table inheritance info")) {
            try (JDBCPreparedStatement dbStat = session.prepareStatement(
                "SELECT i.*,c.relnamespace,c.relname " +
                "FROM pg_catalog.pg_inherits i,pg_catalog.pg_class c " +
                "WHERE i.inhrelid=? AND c.oid=i.inhparent " +
                "ORDER BY i.inhseqno")) {
                dbStat.setLong(1, getObjectId());
                try (JDBCResultSet dbResult = dbStat.executeQuery()) {
                    while (dbResult.next()) {
                        final long parentSchemaId = JDBCUtils.safeGetLong(dbResult, "relnamespace");
                        final long parentTableId = JDBCUtils.safeGetLong(dbResult, "inhparent");
                        PostgreTableBase parentTable = getDatabase().findSuperTable(
                            monitor, parentSchemaId, parentTableId, JDBCUtils.safeGetString(dbResult, "relname"));
                        if (parentTable == null) {
                            log.warn("Can't find parent table '" + parentTableId + "' in schema '" + parentSchemaId + "'");
                            superTableMissing = true;
                            continue;
                        }
                        inheritanceList.add(
                            new PostgreTableInheritance(
                                this,
                                parentTable,
                                JDBCUtils.safeGetInt(dbResult, "inhseqno"),
                                true));
                    }
                }
                return inheritanceList;
            } catch (SQLException e) {
                throw new DBCException(e, session.getExecutionContext());
            }
        }
    }

    @Nullable
    public String getPartitionRange(DBRProgressMonitor monitor) throws DBException {
        if (partitionRange == null && getDataSource().getServerType().supportsInheritance()) {
            try (JDBCSession session = DBUtils.openMetaSession(monitor, this, "Load table partition range")) {
                try (JDBCPreparedStatement dbStat = session.prepareStatement(
                        "select pg_get_expr(c.relpartbound, c.oid, true) as partition_range from \"pg_catalog\".pg_class c where relname = ? and relnamespace = ?;")) { //$NON-NLS-1$
                    dbStat.setString(1, getName());
                    dbStat.setLong(2, getSchema().oid);
                    try (JDBCResultSet dbResult = dbStat.executeQuery()) {
                        dbResult.next();
                        partitionRange = JDBCUtils.safeGetString(dbResult, "partition_range"); //$NON-NLS-1$
                    }
                } catch (SQLException e) {
                    throw new DBCException(e, session.getExecutionContext());
                }
            }
        }
        return partitionRange;
    }

    public boolean hasSubClasses() {
        return hasSubClasses;
    }

    @Nullable
    public List<PostgreTableInheritance> getSubInheritance(@NotNull DBRProgressMonitor monitor) throws DBException {
        if (isPersisted() && subTables == null && hasSubClasses && getDataSource().getServerType().supportsInheritance()) {
            List<PostgreTableInheritance> tables = new ArrayList<>();
            try (JDBCSession session = DBUtils.openMetaSession(monitor, this, "Load table inheritance info")) {
                String sql = "SELECT i.*,c.relnamespace " +
                    "FROM pg_catalog.pg_inherits i,pg_catalog.pg_class c " +
                    "WHERE i.inhparent=? AND c.oid=i.inhrelid";
//                if (getDataSource().isServerVersionAtLeast(10, 0)) {
//                    sql += " AND c.relispartition=false";
//                }
                try (JDBCPreparedStatement dbStat = session.prepareStatement(sql)) {
                    dbStat.setLong(1, getObjectId());
                    try (JDBCResultSet dbResult = dbStat.executeQuery()) {
                        while (dbResult.next()) {
                            final long subSchemaId = JDBCUtils.safeGetLong(dbResult, "relnamespace"); //$NON-NLS-1$
                            final long subTableId = JDBCUtils.safeGetLong(dbResult, "inhrelid"); //$NON-NLS-1$
                            PostgreSchema schema = getDatabase().getSchema(monitor, subSchemaId);
                            if (schema == null) {
                                log.warn("Can't find sub-table's schema '" + subSchemaId + "'");
                                continue;
                            }
                            PostgreTableBase subTable = schema.getTable(monitor, subTableId);
                            if (subTable == null) {
                                log.warn("Can't find sub-table '" + subTableId + "' in '" + schema.getName() + "'");
                                continue;
                            }
                            tables.add(
                                new PostgreTableInheritance(
                                    subTable,
                                    this,
                                    JDBCUtils.safeGetInt(dbResult, "inhseqno"),//$NON-NLS-1$
                                    true));
                        }
                    }
                } catch (SQLException e) {
                    throw new DBCException(e, session.getExecutionContext());
                }
            }
            DBUtils.orderObjects(tables);
            this.subTables = tables;
        }
        return subTables == null || subTables.isEmpty() ? null : subTables;
    }

    @Nullable
    @Association
    public List<PostgreTableBase> getPartitions(DBRProgressMonitor monitor) throws DBException {
        final List<PostgreTableInheritance> si = getSubInheritance(monitor);
        if (CommonUtils.isEmpty(si)) {
            return null;
        }
        return si.stream()
            .map(AbstractTableConstraint::getParentObject)
            .filter(PostgreTableBase::isPartition)
            .collect(Collectors.toList());
    }

    @NotNull
    @Association
    public List<PostgreTablePolicy> getPolicies(@NotNull DBRProgressMonitor monitor) throws DBException {
        return policyCache.getAllObjects(monitor, this);
    }

    /**
     * The table's policies, read with those of all tables of the schema: for who needs them of many tables. Null when the server
     * has none.
     */
    @Nullable
    @Property(hidden = true)
    public List<PostgreTablePolicy> getSchemaPolicies(@NotNull DBRProgressMonitor monitor) throws DBException {
        if (!getDataSource().getServerType().supportsRowLevelSecurity()) {
            return null;
        }
        if (!isPersisted()) {
            return List.of();
        }
        if (!policyCache.isFullyCached()) {
            PolicyCache.readSchema(monitor, getSchema());
        }
        return getPolicies(monitor);
    }

    @Nullable
    public PostgreTablePolicy getPolicy(@NotNull DBRProgressMonitor monitor, @NotNull String name) throws DBException {
        return policyCache.getObject(monitor, this, name);
    }

    @NotNull
    public PolicyCache getPolicyCache() {
        return policyCache;
    }

    @Override
    public boolean supportsObjectDefinitionOption(@NotNull String option) {
        if (hasPartitions && DBPScriptObject.OPTION_INCLUDE_PARTITIONS.equals(option)) {
            return true;
        }
        return super.supportsObjectDefinitionOption(option);
    }

    @Override
    public DBSObject refreshObject(@NotNull DBRProgressMonitor monitor) throws DBException {
        resetSuperInheritance();
        subTables = null;
        primaryKeyColumns = null;
        policyCache.clearCache();
        return super.refreshObject(monitor);
    }

    @Override
    public void readAttributeKeys(@NotNull DBRProgressMonitor monitor) throws DBException {
        if (!isPersisted() || primaryKeyColumns != null || getSchema().getConstraintCache().getCachedObjects(this) != null) {
            return;
        }
        Set<Integer> columns = new HashSet<>();
        try (JDBCSession session = DBUtils.openMetaSession(monitor, this, "Read primary key columns")) {
            try (JDBCPreparedStatement dbStat = session.prepareStatement(
                "SELECT conkey FROM pg_catalog.pg_constraint WHERE conrelid=? AND contype='p'")
            ) {
                dbStat.setLong(1, getObjectId());
                try (JDBCResultSet dbResult = dbStat.executeQuery()) {
                    while (dbResult.next()) {
                        Number[] numbers = PostgreUtils.safeGetNumberArray(dbResult, "conkey");
                        if (numbers != null) {
                            for (Number number : numbers) {
                                columns.add(number.intValue());
                            }
                        }
                    }
                }
            }
        } catch (SQLException e) {
            throw new DBDatabaseException(e, getDataSource());
        }
        primaryKeyColumns = columns;
    }

    /**
     * Numbers of the primary key's columns, or null if {@link #readAttributeKeys} has not read them.
     */
    @Nullable
    Set<Integer> getPrimaryKeyColumns() {
        return primaryKeyColumns;
    }

    @NotNull
    @Override
    public List<DBSEntityConstraintInfo> getSupportedConstraints() {
        return List.of(
            DBSEntityConstraintInfo.of(DBSEntityConstraintType.PRIMARY_KEY, PostgreTableConstraint.class),
            DBSEntityConstraintInfo.of(DBSEntityConstraintType.UNIQUE_KEY, PostgreTableConstraint.class),
            DBSEntityConstraintInfo.of(DBSEntityConstraintType.INDEX, PostgreIndex.class),
            DBSEntityConstraintInfo.of(DBSEntityConstraintType.CHECK, PostgreTableConstraint.class)
        );
    }

    public static class PostgreColumnHasOidsValidator implements IPropertyValueValidator<PostgreTable, Object> {

        @Override
        public boolean isValidValue(@NotNull PostgreTable object, @Nullable Object value) throws IllegalArgumentException {
            return object.getDataSource().getServerType().supportsHasOidsColumn();
        }
    }

    public static class PostgreColumnHasRowLevelSecurity implements IPropertyValueValidator<PostgreTable, Object> {
        @Override
        public boolean isValidValue(@NotNull PostgreTable object, @Nullable Object value) throws IllegalArgumentException {
            return object.getDataSource().getServerType().supportsRowLevelSecurity();
        }
    }

    public static class PolicyCache extends JDBCObjectCache<PostgreTable, PostgreTablePolicy> {
        @NotNull
        @Override
        protected JDBCStatement prepareObjectsStatement(
            @NotNull JDBCSession session,
            @NotNull PostgreTable table
        ) throws SQLException {
            final var stmt = session.prepareStatement("select * from pg_catalog.pg_policies where schemaname=? and tablename=?");
            stmt.setString(1, table.getSchema().getName());
            stmt.setString(2, table.getName());
            return stmt;
        }

        @Nullable
        @Override
        protected PostgreTablePolicy fetchObject(
            @NotNull JDBCSession session,
            @NotNull PostgreTable table,
            @NotNull JDBCResultSet resultSet
        ) throws SQLException, DBException {
            return new PostgreTablePolicy(session.getProgressMonitor(), table, resultSet);
        }

        private static void readSchema(@NotNull DBRProgressMonitor monitor, @NotNull PostgreSchema schema) throws DBException {
            Map<String, PostgreTable> tables = new HashMap<>();
            Map<PostgreTable, List<PostgreTablePolicy>> policies = new LinkedHashMap<>();
            for (PostgreTable table : schema.getTableCache().getTypedObjects(monitor, schema, PostgreTable.class)) {
                if (!table.policyCache.isFullyCached()) {
                    tables.put(table.getName(), table);
                    policies.put(table, new ArrayList<>());
                }
            }
            try (JDBCSession session = DBUtils.openMetaSession(monitor, schema, "Read policies of the schema");
                 JDBCPreparedStatement dbStat = session.prepareStatement(
                     "select * from pg_catalog.pg_policies where schemaname=? order by tablename,policyname")
            ) {
                dbStat.setString(1, schema.getName());
                try (JDBCResultSet dbResult = dbStat.executeQuery()) {
                    while (dbResult.next()) {
                        PostgreTable table = tables.get(JDBCUtils.safeGetString(dbResult, "tablename"));
                        if (table != null) {
                            policies.get(table).add(new PostgreTablePolicy(monitor, table, dbResult));
                        }
                    }
                }
            } catch (SQLException e) {
                throw new DBDatabaseException(e, schema.getDataSource());
            }
            policies.forEach((table, tablePolicies) -> table.policyCache.setCache(tablePolicies));
        }
    }
}
