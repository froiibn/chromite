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
package com.seizia.chromite.ext.mysql.model;

import org.jkiss.code.NotNull;
import org.jkiss.code.Nullable;
import com.seizia.chromite.DBDatabaseException;
import org.jkiss.dbeaver.DBException;
import com.seizia.chromite.Log;
import com.seizia.chromite.ext.mysql.MySQLConstants;
import com.seizia.chromite.ext.mysql.MySQLMessages;
import com.seizia.chromite.model.*;
import com.seizia.chromite.model.exec.DBCException;
import com.seizia.chromite.model.exec.jdbc.*;
import com.seizia.chromite.model.impl.jdbc.JDBCConstants;
import com.seizia.chromite.model.impl.jdbc.JDBCUtils;
import com.seizia.chromite.model.impl.jdbc.cache.JDBCObjectCache;
import com.seizia.chromite.model.meta.*;
import com.seizia.chromite.model.runtime.DBRProgressMonitor;
import com.seizia.chromite.model.struct.*;
import com.seizia.chromite.model.struct.cache.DBSObjectCache;
import com.seizia.chromite.model.struct.cache.SimpleObjectCache;
import com.seizia.chromite.model.struct.rdb.DBSForeignKeyModifyRule;
import com.seizia.chromite.model.struct.rdb.DBSPartitionContainer;
import com.seizia.chromite.model.struct.rdb.DBSTable;
import com.seizia.chromite.model.struct.rdb.DBSTableIndex;
import org.jkiss.utils.ByteNumberFormat;
import org.jkiss.utils.CommonUtils;

import java.sql.DatabaseMetaData;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.*;

/**
 * MySQLTable
 *
 * 설계: 파티션({@link MySQLPartition})은 이 테이블의 파티션 캐시에만 있다. 파티션의 새로 고침은 그 캐시를 다시 읽어 같은 이름의 새 객체를
 * 준다({@link #refreshPartition}). 파티션 캐시는 한 행을 읽지 못하는 목록 캐시이고 하위 파티션은 파티션 객체의 목록에 있다.
 *
 * 변경 이력:
 * - 2026-12-20 {@link #refreshPartition}: 파티션·하위 파티션의 새로 고침 (결함 518, docs/chromite/navigator-refresh-dropped-object.md)
 * - 2026-12-20 키가 아닌 인덱스를 가리키는 외래 키의 대신 만든 참조 키를 외래 키마다 따로 두고 그 외래 키가 참조하는 열을 모두 넣음.
 *   전에는 첫 열만 넣어 {@code c3(x, y) → p3(x, y)}의 참조 키가 {@code (x)}였고, MySQL Connector/J(키 이름을 알려 주지 않음)에서는 같은 테이블을
 *   가리키는 외래 키들이 한 키를 나눠 가졌다 (결함 618, docs/chromite/schema-compare.md "외래 키의 참조 열")
 * - 2026-12-28 트랜잭션이 없는 엔진(MyISAM, Aria, MEMORY)과 모르는 엔진의 행은 롤백되지 않는다고 알림({@link #canRollBackRows}) (작업 1032,
 *   docs/chromite/swing-grid-editing.md "여러 행을 바꾼 저장")
 * - 2026-12-28 {@link #loadAdditionalInfo}: 테이블의 상태를 이름이 같은 행에서만 읽음. 이름을 {@code LIKE}의 패턴으로 보내 {@code a_b}가 {@code a1b}의
 *   엔진, 문자 집합, 설명을 보였다 (작업 1117, docs/chromite/model-fixes.md "MySQL·MariaDB의 패턴으로 읽히는 테이블 이름")
 * - 2026-12-29 외래 키의 열이 목록에 없으면 새 열을 한 번 읽고, 그래도 없으면 테이블에 적음 (작업 1083, docs/chromite/unread-table-parts.md)
 * - 2026-12-29 {@link #getDescription(DBRProgressMonitor)}: 설명은 테이블의 상태와 함께 나중에 읽으므로, 필요한 곳이 읽게 할 수 있음. 데이터 전송이
 *   아직 보지 않은 테이블의 주석을 잃었다 (작업 1258, docs/chromite/swing-data-transfer.md "새 테이블의 주석")
 * - 2026-12-30 로그인의 권한으로는 보이지 않을 수 있는 열({@link #noteHiddenColumns})과 CHECK({@link #isCheckConstraintsHidden}). Schema Compare가
 *   대상의 것을 지웠다 (작업 1370, docs/chromite/unread-table-parts.md
 *   "권한으로 가려진 열과 CHECK")
 */
public class MySQLTable extends MySQLTableBase
    implements DBPObjectStatistics, DBPReferentialIntegrityController, DBSPartitionContainer, DBSEntityConstrainable, DBSDescriptionEditable,
    DBPObjectWithLazyDescription
{
    private static final Log log = Log.getLog(MySQLTable.class);

    private static final String INNODB_COMMENT = "InnoDB free";
    private static final String PARTITIONED_STATUS = "partitioned";

    public static class AdditionalInfo {
        private volatile boolean loaded = false;
        private long rowCount;
        private long autoIncrement;
        private String description;
        private Date createTime, updateTime, checkTime;
        private MySQLCharset charset;
        private MySQLCollation collation;
        private MySQLEngine engine;
        private long avgRowLength;
        private long dataLength;
        private long maxDataLength;
        private long dataFree;
        private long indexLength;
        private String rowFormat;
        private boolean partitioned;

        @Property(viewable = true, editable = true, updatable = true, listProvider = EngineListProvider.class,
            visibleIf = PartitionedTablePropertyValidator.class, order = 3)
        public MySQLEngine getEngine() {
            return engine;
        }

        @Property(viewable = true, editable = true, updatable = true, visibleIf = PartitionedTablePropertyValidator.class, order = 4)
        public long getAutoIncrement() {
            return autoIncrement;
        }

        @Property(editable = true, updatable = true, listProvider = CharsetListProvider.class,
            visibleIf = PartitionedTablePropertyValidator.class, order = 5)
        public MySQLCharset getCharset() {
            return charset;
        }

        @Property(editable = true, updatable = true, listProvider = CollationListProvider.class,
            visibleIf = PartitionedTablePropertyValidator.class, order = 6)
        public MySQLCollation getCollation() {
            return collation;
        }

        @Property(viewable = true, editable = true, updatable = true, length = PropertyLength.MULTILINE,
            visibleIf = PartitionedTablePropertyValidator.class, order = 100)
        public String getDescription() {
            return description;
        }

        @Property(category = DBConstants.CAT_STATISTICS, visibleIf = PartitionedTablePropertyValidator.class, order = 10)
        public long getRowCount() {
            return rowCount;
        }

        @Property(category = DBConstants.CAT_STATISTICS, visibleIf = PartitionedTablePropertyValidator.class, order = 11)
        public long getAvgRowLength() {
            return avgRowLength;
        }

        @Property(category = DBConstants.CAT_STATISTICS, viewable = true, order = 12,
            visibleIf = PartitionedTablePropertyValidator.class, formatter = ByteNumberFormat.class)
        public long getDataLength() {
            return dataLength;
        }

        @Property(category = DBConstants.CAT_STATISTICS, order = 13,
            visibleIf = PartitionedTablePropertyValidator.class, formatter = ByteNumberFormat.class)
        public long getMaxDataLength() {
            return maxDataLength;
        }

        @Property(category = DBConstants.CAT_STATISTICS, order = 14,
            visibleIf = PartitionedTablePropertyValidator.class, formatter = ByteNumberFormat.class)
        public long getDataFree() {
            return dataFree;
        }

        @Property(category = DBConstants.CAT_STATISTICS, order = 15,
            visibleIf = PartitionedTablePropertyValidator.class, formatter = ByteNumberFormat.class)
        public long getIndexLength() {
            return indexLength;
        }

        @Property(category = DBConstants.CAT_STATISTICS, order = 16,
            visibleIf = PartitionedTablePropertyValidator.class)
        public String getRowFormat() {
            return rowFormat;
        }

        @Property(category = DBConstants.CAT_STATISTICS, visibleIf = PartitionedTablePropertyValidator.class, order = 20)
        public Date getCreateTime() {
            return createTime;
        }

        @Property(category = DBConstants.CAT_STATISTICS, visibleIf = PartitionedTablePropertyValidator.class, order = 21)
        public Date getUpdateTime() {
            return updateTime;
        }

        @Property(category = DBConstants.CAT_STATISTICS, visibleIf = PartitionedTablePropertyValidator.class, order = 22)
        public Date getCheckTime() {
            return checkTime;
        }

        @Property(viewable = true, visibleIf = PartitionedTablePropertyValidator.class, order = 23)
        public boolean isPartitioned() {
            return partitioned;
        }

        public void setEngine(MySQLEngine engine) { this.engine = engine; }
        public void setAutoIncrement(long autoIncrement) { this.autoIncrement = autoIncrement; }
        public void setDescription(String description) { this.description = description; }

        public void setCharset(MySQLCharset charset) { this.charset = charset; this.collation = charset == null ? null : charset.getDefaultCollation(); }
        public void setCollation(MySQLCollation collation) { this.collation = collation; }
    }

    public static class AdditionalInfoValidator implements IPropertyCacheValidator<MySQLTable> {
        @Override
        public boolean isPropertyCached(@NotNull MySQLTable object, @NotNull Object propertyId)
        {
            return object.additionalInfo.loaded;
        }
    }

    private final SimpleObjectCache<MySQLTable, MySQLTableForeignKey> foreignKeys = new SimpleObjectCache<>();
    private final PartitionCache partitionCache = new PartitionCache();

    private final AdditionalInfo additionalInfo = new AdditionalInfo();
    private volatile List<MySQLTableForeignKey> referenceCache;
    @Nullable
    private String disableReferentialIntegrityStatement;
    @Nullable
    private String enableReferentialIntegrityStatement;

    public MySQLTable(@NotNull MySQLCatalog catalog)
    {
        super(catalog);
    }

    // Copy constructor
    public MySQLTable(@NotNull DBRProgressMonitor monitor, @NotNull MySQLCatalog catalog, @NotNull DBSEntity source) throws DBException {
        super(monitor, catalog, source);
        if (source instanceof MySQLTable mt) {
            AdditionalInfo sourceAI = mt.getAdditionalInfo(monitor);
            additionalInfo.loaded = true;
            additionalInfo.description = sourceAI.description;
            additionalInfo.charset = sourceAI.charset;
            additionalInfo.collation = sourceAI.collation;
            additionalInfo.engine = sourceAI.engine;
            additionalInfo.partitioned = sourceAI.partitioned;

            // Copy triggers
            for (MySQLTrigger srcTrigger : CommonUtils.safeCollection(mt.getTriggers(monitor))) {
                MySQLTrigger trigger = new MySQLTrigger(catalog, this, srcTrigger);
                getContainer().triggerCache.cacheObject(trigger);
            }
            // Copy partitions
            for (MySQLPartition partition : mt.partitionCache.getCachedObjects()) {
                partitionCache.cacheObject(new MySQLPartition(monitor, this, partition, source));
            }
        }
        if (source instanceof DBSTable dbsTable) {
            // Copy indexes
            for (DBSTableIndex srcIndex : CommonUtils.safeCollection(dbsTable.getIndexes(monitor))) {
                if (srcIndex instanceof MySQLTableIndex && srcIndex.isPrimary()) {
                    // Skip primary key index (it will be created implicitly)
                    continue;
                }
                MySQLTableIndex index = new MySQLTableIndex(monitor, this, srcIndex);
                this.getContainer().indexCache.cacheObject(index);
            }
        }

        // Copy constraints
        for (DBSEntityConstraint srcConstr : CommonUtils.safeCollection(source.getConstraints(monitor))) {
            MySQLTableConstraint constr = new MySQLTableConstraint(monitor, this, srcConstr);
            this.getContainer().uniqueKeyCache.cacheObject(constr);
        }

        // Copy FKs
        List<MySQLTableForeignKey> fkList = new ArrayList<>();
        for (DBSEntityAssociation srcFK : CommonUtils.safeCollection(source.getAssociations(monitor))) {
            MySQLTableForeignKey fk = new MySQLTableForeignKey(monitor, this, srcFK);
            if (fk.getReferencedConstraint() != null) {
                fk.setName(fk.getName() + "_copy"); // Fix FK name - they are unique within schema
                fkList.add(fk);
            } else {
                log.debug("Can't copy association '" + srcFK.getName() + "' - can't find referenced constraint");
            }
        }
        this.foreignKeys.setCache(fkList);
    }

    public MySQLTable(
        MySQLCatalog catalog,
        ResultSet dbResult)
    {
        super(catalog, dbResult);
    }

    @PropertyGroup()
    @LazyProperty(cacheValidator = AdditionalInfoValidator.class)
    public AdditionalInfo getAdditionalInfo(DBRProgressMonitor monitor) throws DBCException
    {
        synchronized (additionalInfo) {
            if (!additionalInfo.loaded) {
                loadAdditionalInfo(monitor);
            }
            return additionalInfo;
        }
    }

    @Override
    public boolean hasStatistics() {
        return additionalInfo.loaded;
    }

    @Override
    public long getStatObjectSize() {
        return additionalInfo.dataLength + additionalInfo.indexLength;
    }


    @Override
    public boolean isView()
    {
        return false;
    }

    @Association
    public boolean hasPartitions() {
        return additionalInfo.partitioned;
    }

    @Override
    @Association
    public Collection<MySQLTableIndex> getIndexes(@NotNull DBRProgressMonitor monitor)
        throws DBException
    {
        // Read indexes using cache
        return this.getContainer().indexCache.getObjects(monitor, getContainer(), this);
    }

    @NotNull
    @Override
    public List<DBSEntityConstraintInfo> getSupportedConstraints() {
        List<DBSEntityConstraintInfo> result = new ArrayList<>();
        result.add(DBSEntityConstraintInfo.of(DBSEntityConstraintType.PRIMARY_KEY, MySQLTableConstraint.class));
        result.add(DBSEntityConstraintInfo.of(DBSEntityConstraintType.UNIQUE_KEY, MySQLTableConstraint.class));
        if (getDataSource().supportsCheckConstraints()) {
            result.add(DBSEntityConstraintInfo.of(DBSEntityConstraintType.CHECK, MySQLTableConstraint.class));
        }
        return result;
    }

    @Nullable
    @Override
    @Association
    public Collection<MySQLTableConstraint> getConstraints(@NotNull DBRProgressMonitor monitor)
        throws DBException
    {
        List<MySQLTableConstraint> constraintObjects = new ArrayList<>();

        List<MySQLTableConstraint> uniqueKeyConstraints = getContainer().uniqueKeyCache.getObjects(monitor, getContainer(), this);
        if (uniqueKeyConstraints != null) {
            constraintObjects.addAll(uniqueKeyConstraints);
        }

        if (getDataSource().supportsCheckConstraints()) {
            List<MySQLTableConstraint> checkConstraintObjects = getContainer().checkConstraintCache.getObjects(monitor, getContainer(), this);
            if (!CommonUtils.isEmpty(checkConstraintObjects)) {
                constraintObjects.addAll(checkConstraintObjects);
            }
        }
        return constraintObjects;
    }

    public MySQLTableConstraint getUniqueKey(DBRProgressMonitor monitor, String ukName)
        throws DBException
    {
        return getContainer().uniqueKeyCache.getObject(monitor, getContainer(), this, ukName);
    }

    @Association
    public Collection<MySQLTableConstraint> getCheckConstraints(@NotNull DBRProgressMonitor monitor)
            throws DBException
    {
         return getContainer().checkConstraintCache.getObjects(monitor, getContainer(), this);
    }

    public MySQLTableConstraint getCheckConstraint(DBRProgressMonitor monitor, String constName)
            throws DBException
    {
        return getContainer().checkConstraintCache.getObject(monitor, getContainer(), this, constName);
    }

    @Override
    @Association
    public Collection<MySQLTableForeignKey> getReferences(@NotNull DBRProgressMonitor monitor)
        throws DBException
    {
        if (referenceCache == null && !monitor.isForceCacheUsage()) {
            referenceCache = loadForeignKeys(monitor, true);
        }
        return referenceCache;
    }

    @Override
    public synchronized Collection<MySQLTableForeignKey> getAssociations(@NotNull DBRProgressMonitor monitor)
        throws DBException
    {
        if (!foreignKeys.isFullyCached() && getDataSource().getInfo().supportsReferentialIntegrity() && !monitor.isForceCacheUsage()) {
            noteHiddenColumns(monitor);
            clearUnreadParts(foreignKeys);
            List<MySQLTableForeignKey> fkList = loadForeignKeys(monitor, false);
            foreignKeys.setCache(fkList);
        }
        return foreignKeys.getCachedObjects();
    }

    /**
     * Notes that columns can be missing, with the keys and indexes on them, when the login doesn't have a privilege on all of them. Here
     * and not where the columns are read, since only those who need all parts of the table ask for its foreign keys.
     */
    private void noteHiddenColumns(@NotNull DBRProgressMonitor monitor) throws DBException {
        clearUnreadParts(MySQLLoginGrants.class);
        if (isPersisted() && !getContainer().isSystem() && getLoginAccess(monitor) == MySQLLoginGrants.Access.UNKNOWN) {
            // MariaDB leaves out a key or an index as a whole when it has such a column
            for (Part part : List.of(Part.COLUMN, Part.CONSTRAINT, Part.INDEX, Part.FOREIGN_KEY)) {
                addUnreadPart(MySQLLoginGrants.class, new UnreadPart(part, MySQLMessages.columns_hidden, "the login may not see all of them"));
            }
        }
    }

    @NotNull
    private MySQLLoginGrants.Access getLoginAccess(@NotNull DBRProgressMonitor monitor) throws DBException {
        return getDataSource().getLoginGrants(monitor).getAccess(getContainer().getName(), getName(),
            getDataSource().getLowerCaseTableNames() != 0);
    }

    /**
     * Whether the table can have CHECK constraints that the login doesn't see: MariaDB lists none for a login whose privilege is on the
     * table and not on its database.
     */
    @Property(hidden = true)
    public boolean isCheckConstraintsHidden(@NotNull DBRProgressMonitor monitor) throws DBException {
        return isPersisted() && getDataSource().supportsCheckConstraints() && getDataSource().isMariaDBServer()
            && getLoginAccess(monitor) != MySQLLoginGrants.Access.DATABASE && CommonUtils.isEmpty(getCheckConstraints(monitor));
    }

    @Nullable
    public MySQLTableForeignKey getAssociation(@NotNull DBRProgressMonitor monitor, @NotNull String fkName)
        throws DBException
    {
        return DBUtils.findObject(getAssociations(monitor), fkName);
    }

    @NotNull
    public DBSObjectCache<MySQLTable, MySQLTableForeignKey> getForeignKeyCache()
    {
        return foreignKeys;
    }

    @Override
    public boolean canRollBackRows(@NotNull DBRProgressMonitor monitor) throws DBException {
        MySQLEngine engine = getAdditionalInfo(monitor).getEngine();
        return engine != null && engine.isSupportsTransactions();
    }

    @Nullable
    @Association
    public List<MySQLTrigger> getTriggers(@NotNull DBRProgressMonitor monitor)
        throws DBException
    {
        List<MySQLTrigger> triggers = new ArrayList<>();
        for (MySQLTrigger trigger : getContainer().triggerCache.getAllObjects(monitor, getContainer())) {
            if (trigger.getTable() == this) {
                triggers.add(trigger);
            }
        }
        return triggers;
    }

    @NotNull
    @Association
    public Collection<MySQLPartition> getPartitions(@NotNull DBRProgressMonitor monitor)
        throws DBException
    {
        return partitionCache.getAllObjects(monitor, this);
    }

    /**
     * Re-reads this table's partitions and returns the new object of the given partition or sub-partition, null when it is gone.
     * The other partition nodes keep their old objects until they are refreshed themselves.
     */
    @Nullable
    MySQLPartition refreshPartition(@NotNull DBRProgressMonitor monitor, @NotNull MySQLPartition partition) throws DBException {
        partitionCache.clearCache();
        MySQLPartition parent = partition.getPartitionParent();
        if (parent == null) {
            return DBUtils.findObject(partitionCache.getAllObjects(monitor, this), partition.getName());
        }
        MySQLPartition newParent = DBUtils.findObject(partitionCache.getAllObjects(monitor, this), parent.getName());
        return newParent == null ? null : DBUtils.findObject(newParent.getSubPartitions(), partition.getName());
    }

    private void loadAdditionalInfo(@NotNull DBRProgressMonitor monitor) throws DBCException {
        if (!isPersisted()) {
            additionalInfo.loaded = true;
            return;
        }
        try (JDBCSession session = DBUtils.openMetaSession(monitor, this, "Load table status")) {
            // As a parameter: the driver writes a backslash the way the sql_mode of the session reads it
            try (JDBCPreparedStatement dbStat = session.prepareStatement(
                "SHOW TABLE STATUS FROM " + DBUtils.getQuotedIdentifier(getContainer()) + " WHERE Name = ?")) {
                dbStat.setString(1, getName());
                boolean ignoreCase = getDataSource().getSQLDialect().useCaseInsensitiveNameLookup();
                try (JDBCResultSet dbResult = dbStat.executeQuery()) {
                    while (dbResult.next()) {
                        // The server compares without case and accents, also where these are two tables
                        String tableName = JDBCUtils.safeGetString(dbResult, "Name");
                        if (getName().equals(tableName) || ignoreCase && getName().equalsIgnoreCase(tableName)) {
                            fetchAdditionalInfo(dbResult);
                            break;
                        }
                    }
                    additionalInfo.loaded = true;
                }
            } catch (SQLException e) {
                throw new DBCException(e, session.getExecutionContext());
            }
        }
    }

    void fetchAdditionalInfo(JDBCResultSet dbResult) {
        MySQLDataSource dataSource = getDataSource();
        // filer table description (for INNODB it contains some system information)
        String desc = JDBCUtils.safeGetString(dbResult, MySQLConstants.COL_TABLE_COMMENT);
        if (desc != null) {
            if (desc.startsWith(INNODB_COMMENT)) {
                desc = "";
            } else if (!CommonUtils.isEmpty(desc)) {
                int divPos = desc.indexOf("; " + INNODB_COMMENT);
                if (divPos != -1) {
                    desc = desc.substring(0, divPos);
                }
            }
            additionalInfo.description = desc;
        }
        additionalInfo.engine = dataSource.getEngine(JDBCUtils.safeGetString(dbResult, MySQLConstants.COL_ENGINE));
        additionalInfo.rowCount = JDBCUtils.safeGetLong(dbResult, MySQLConstants.COL_ROWS);
        additionalInfo.autoIncrement = JDBCUtils.safeGetLong(dbResult, MySQLConstants.COL_AUTO_INCREMENT);
        additionalInfo.createTime = JDBCUtils.safeGetTimestamp(dbResult, MySQLConstants.COL_CREATE_TIME);
        additionalInfo.updateTime = JDBCUtils.safeGetTimestamp(dbResult, "Update_time");
        additionalInfo.checkTime = JDBCUtils.safeGetTimestamp(dbResult, "Check_time");
        additionalInfo.collation = dataSource.getCollation(JDBCUtils.safeGetString(dbResult, MySQLConstants.COL_COLLATION));
        if (additionalInfo.collation != null) {
            additionalInfo.charset = additionalInfo.collation.getCharset();
        }
        additionalInfo.avgRowLength = JDBCUtils.safeGetLong(dbResult, MySQLConstants.COL_AVG_ROW_LENGTH);
        additionalInfo.dataLength = JDBCUtils.safeGetLong(dbResult, MySQLConstants.COL_DATA_LENGTH);
        additionalInfo.maxDataLength = JDBCUtils.safeGetLong(dbResult, "Max_data_length");
        additionalInfo.dataFree = JDBCUtils.safeGetLong(dbResult, "Data_free");
        additionalInfo.indexLength = JDBCUtils.safeGetLong(dbResult, "Index_length");
        additionalInfo.rowFormat = JDBCUtils.safeGetString(dbResult, "Row_format");
        String createOptions = JDBCUtils.safeGetString(dbResult, "Create_options");
        if (CommonUtils.isNotEmpty(createOptions)) {
            additionalInfo.partitioned = createOptions.contains(PARTITIONED_STATUS);
        }
        additionalInfo.loaded = true;
    }

    @NotNull
    private List<MySQLTableForeignKey> loadForeignKeys(
        @Nullable DBRProgressMonitor monitor,
        boolean references
    ) throws DBException {
        List<MySQLTableForeignKey> fkList = new ArrayList<>();
        if (!isPersisted() || monitor == null || monitor.isForceCacheUsage()) {
            return fkList;
        }

        try (JDBCSession session = DBUtils.openMetaSession(monitor, this, "Load table relations")) {
            Map<String, MySQLTableForeignKey> fkMap = new HashMap<>();
            Map<String, MySQLTableConstraint> pkMap = new HashMap<>();

            if (references) {
                String sql = """
                    SELECT
                      kcu.TABLE_SCHEMA             AS fk_table_schema,
                      kcu.TABLE_NAME               AS fk_table_name,
                      kcu.COLUMN_NAME              AS fk_column_name,
                      rc.UNIQUE_CONSTRAINT_SCHEMA  AS pk_table_schema,
                      rc.REFERENCED_TABLE_NAME     AS pk_table_name,
                      kcu.REFERENCED_COLUMN_NAME   AS pk_column_name,
                      kcu.ORDINAL_POSITION         AS key_seq,
                      kcu.CONSTRAINT_NAME          AS fk_name,
                      rc.UPDATE_RULE,
                      rc.DELETE_RULE,
                      rc.UNIQUE_CONSTRAINT_NAME    AS pk_name
                    FROM information_schema.REFERENTIAL_CONSTRAINTS rc
                    JOIN information_schema.KEY_COLUMN_USAGE kcu
                      ON kcu.CONSTRAINT_SCHEMA = rc.CONSTRAINT_SCHEMA
                     AND kcu.CONSTRAINT_NAME   = rc.CONSTRAINT_NAME
                    WHERE rc.UNIQUE_CONSTRAINT_SCHEMA = ? AND rc.REFERENCED_TABLE_NAME = ?
                    """;

                try (JDBCPreparedStatement stmt = session.prepareStatement(sql)) {
                    stmt.setString(1, getContainer().getName());
                    stmt.setString(2, getName());

                    try (JDBCResultSet dbResult = stmt.executeQuery()) {
                        while (dbResult.next()) {
                            String pkTableCatalog = JDBCUtils.safeGetString(dbResult, "pk_table_schema");
                            String pkTableName = JDBCUtils.safeGetString(dbResult, "pk_table_name");
                            String pkColumnName = JDBCUtils.safeGetString(dbResult, "pk_column_name");
                            String fkTableCatalog = JDBCUtils.safeGetString(dbResult, "fk_table_schema");
                            String fkTableName = JDBCUtils.safeGetString(dbResult, "fk_table_name");
                            String fkColumnName = JDBCUtils.safeGetString(dbResult, "fk_column_name");
                            int keySeq = JDBCUtils.safeGetInt(dbResult, "key_seq");
                            int updateRule = convertRuleToNum(JDBCUtils.safeGetString(dbResult, "UPDATE_RULE"));
                            int deleteRule = convertRuleToNum(JDBCUtils.safeGetString(dbResult, "DELETE_RULE"));
                            String fkName = JDBCUtils.safeGetString(dbResult, "fk_name");
                            String pkName = JDBCUtils.safeGetString(dbResult, "pk_name");

                            processRow(
                                session,
                                references,
                                updateRule,
                                deleteRule,
                                pkTableCatalog,
                                pkTableName,
                                fkTableCatalog,
                                fkTableName,
                                pkColumnName,
                                fkColumnName,
                                pkName,
                                pkMap,
                                keySeq,
                                fkName,
                                fkList,
                                fkMap
                            );
                        }
                    }
                }
            } else {
                JDBCDatabaseMetaData meta = session.getMetaData();
                try (JDBCResultSet dbResult = meta.getImportedKeys(
                    getContainer().getName(), null, getName()
                )) {
                    while (dbResult.next()) {
                        String pkTableCatalog = JDBCUtils.safeGetString(dbResult, JDBCConstants.PKTABLE_CAT);
                        String pkTableName = JDBCUtils.safeGetString(dbResult, JDBCConstants.PKTABLE_NAME);
                        String pkColumnName = JDBCUtils.safeGetString(dbResult, JDBCConstants.PKCOLUMN_NAME);
                        String fkTableCatalog = JDBCUtils.safeGetString(dbResult, JDBCConstants.FKTABLE_CAT);
                        String fkTableName = JDBCUtils.safeGetString(dbResult, JDBCConstants.FKTABLE_NAME);
                        String fkColumnName = JDBCUtils.safeGetString(dbResult, JDBCConstants.FKCOLUMN_NAME);
                        int keySeq = JDBCUtils.safeGetInt(dbResult, JDBCConstants.KEY_SEQ);
                        int updateRule = JDBCUtils.safeGetInt(dbResult, JDBCConstants.UPDATE_RULE);
                        int deleteRule = JDBCUtils.safeGetInt(dbResult, JDBCConstants.DELETE_RULE);
                        String fkName = JDBCUtils.safeGetString(dbResult, JDBCConstants.FK_NAME);
                        String pkName = JDBCUtils.safeGetString(dbResult, JDBCConstants.PK_NAME);

                        processRow(
                            session,
                            references,
                            updateRule,
                            deleteRule,
                            pkTableCatalog,
                            pkTableName,
                            fkTableCatalog,
                            fkTableName,
                            pkColumnName,
                            fkColumnName,
                            pkName,
                            pkMap,
                            keySeq,
                            fkName,
                            fkList,
                            fkMap
                        );

                    }
                }
            }
            return fkList;
        } catch (SQLException ex) {
            throw new DBDatabaseException(ex, getDataSource());
        }
    }

    private void processRow(
        @NotNull JDBCSession session,
        boolean references,
        int updateRule,
        int deleteRule,
        String pkTableCatalog,
        String pkTableName,
        String fkTableCatalog,
        String fkTableName,
        String pkColumnName,
        String fkColumnName,
        String pkName,
        Map<String, MySQLTableConstraint> pkMap,
        int keySeq,
        String fkName,
        List<MySQLTableForeignKey> fkList,
        Map<String, MySQLTableForeignKey> fkMap
    ) throws DBException {
        DBRProgressMonitor monitor = session.getProgressMonitor();
        MySQLTable pkTable = getDataSource().findTable(monitor, pkTableCatalog, pkTableName);
        if (pkTable == null) {
            log.debug("Can't find PK table " + pkTableName);
            if (references) {
                return;
            }
        }
        MySQLTable fkTable = getDataSource().findTable(monitor, fkTableCatalog, fkTableName);
        if (fkTable == null) {
            log.warn("Can't find FK table " + fkTableName);
            if (!references) {
                return;
            }
        }
        MySQLTableColumn pkColumn = pkTable == null ? null : findColumn(session, pkTable, pkColumnName);
        if (pkColumn == null) {
            log.debug("Can't find PK table " + pkTableName + " column " + pkColumnName);
            if (references) {
                return;
            }
            if (pkTable != null) {
                addUnreadForeignKey(fkName, pkColumnName);
            }
        }
        MySQLTableColumn fkColumn = fkTable == null ? null : findColumn(session, fkTable, fkColumnName);
        if (fkColumn == null) {
            log.debug("Can't find FK table " + fkTableName + " column " + fkColumnName);
            if (!references) {
                addUnreadForeignKey(fkName, fkColumnName);
                return;
            }
        }

        // Find PK
        MySQLTableConstraint pk = null;
        if (pkTable != null) {
            // Find pk based on referenced columns
            Collection<MySQLTableConstraint> constraints = pkTable.getConstraints(monitor);
            if (constraints != null) {
                for (MySQLTableConstraint pkConstraint : constraints) {
                    if (pkConstraint.getConstraintType().isUnique()
                        && DBUtils.getConstraintAttribute(monitor, pkConstraint, pkColumn) != null) {
                        pk = pkConstraint;
                        if (pkConstraint.getName().equals(pkName)) {
                            break;
                        }
                        // If pk name does not match, keep searching (actual pk might not be this one)
                    }
                }
            }
        }
        if (pk == null && pkTable != null && pkName != null) {
            // Find pk based on name
            Collection<MySQLTableConstraint> constraints = pkTable.getConstraints(monitor);
            pk = DBUtils.findObject(constraints, pkName);
            if (pk == null) {
                log.warn("Unique key '" + pkName + "' not found in table " + pkTable.getFullyQualifiedName(
                    DBPEvaluationContext.DDL));
            }
        }
        if (pk == null && pkTable != null) {
            log.warn("Can't find primary key for table " + pkTable.getFullyQualifiedName(DBPEvaluationContext.DDL));
            // Too bad. But we have to create new fake PK for this FK: one for each FK, with every column it references
            // (an FK on the first columns of an index that is no key has no key to point at; MySQL names no key for it)
            String pkFullName = pkTable.getFullyQualifiedName(DBPEvaluationContext.DDL) + "." + pkName
                + " " + fkTableCatalog + "." + fkTableName + "." + fkName;
            pk = pkMap.get(pkFullName);
            if (pk == null) {
                pk = new MySQLTableConstraint(pkTable, pkName, null, DBSEntityConstraintType.PRIMARY_KEY, true);
                pk.addColumn(new MySQLTableConstraintColumn(pk, pkColumn, keySeq));
                pkMap.put(pkFullName, pk);
            } else if (pkColumn != null && DBUtils.getConstraintAttribute(monitor, pk, pkColumn) == null) {
                pk.addColumn(new MySQLTableConstraintColumn(pk, pkColumn, keySeq));
            }
        }

        // Find (or create) FK
        MySQLTableForeignKey fk = null;
        if (references && fkTable != null) {
            fk = DBUtils.findObject(fkTable.getAssociations(monitor), fkName);
            if (fk == null) {
                log.warn("Can't find foreign key '" + fkName + "' for table " + fkTable.getFullyQualifiedName(
                    DBPEvaluationContext.DDL));
                // No choice, we have to create fake foreign key :(
            } else {
                if (!fkList.contains(fk)) {
                    fkList.add(fk);
                }
            }
        }

        DBSForeignKeyModifyRule deleteRuleEnum = JDBCUtils.getCascadeFromNum(deleteRule);
        DBSForeignKeyModifyRule updateRuleEnum = JDBCUtils.getCascadeFromNum(updateRule);
        if (fk == null) {
            fk = fkMap.get(fkName);
            if (fk == null) {
                fk = new MySQLTableForeignKey(fkTable, fkName, null, pk, deleteRuleEnum, updateRuleEnum, true);
                fkMap.put(fkName, fk);
                fkList.add(fk);
            }
            MySQLTableForeignKeyColumn fkColumnInfo = new MySQLTableForeignKeyColumn(fk, fkColumn, keySeq, pkColumn);
            if (fk.hasColumn(fkColumnInfo)) {
                // Known MySQL bug, metaData.getImportedKeys() can return duplicates
                // https://bugs.mysql.com/bug.php?id=95280
                log.debug("FK " + fkName + " has already been added, skip");
            } else {
                fk.addColumn(fkColumnInfo);
            }
        }
    }

    /**
     * A column of a foreign key. One that is not in the list may have been added since: the new columns are read once
     * ({@link #readNewColumns}).
     */
    @Nullable
    private static MySQLTableColumn findColumn(@NotNull JDBCSession session, @NotNull MySQLTable table, @NotNull String name) throws DBException {
        MySQLTableColumn column = table.getAttribute(session.getProgressMonitor(), name);
        if (column == null && table.readNewColumns(session)) {
            column = table.getAttribute(session.getProgressMonitor(), name);
        }
        if (column == null) {
            table.addMissingColumn(name);
        }
        return column;
    }

    private void addUnreadForeignKey(@NotNull String name, @NotNull String columnName) {
        addUnreadPart(foreignKeys, new UnreadPart(Part.FOREIGN_KEY, name, "column " + columnName + " was not found"));
    }

    private int convertRuleToNum(String rule) {
        if (rule == null) {
            return DatabaseMetaData.importedKeyNoAction;
        }

        return switch (rule.toUpperCase()) {
            case "CASCADE" -> DatabaseMetaData.importedKeyCascade;
            case "SET NULL" -> DatabaseMetaData.importedKeySetNull;
            case "SET DEFAULT" -> DatabaseMetaData.importedKeySetDefault;
            case "RESTRICT" -> DatabaseMetaData.importedKeyRestrict;
            default -> DatabaseMetaData.importedKeyNoAction;
        };
    }

    @NotNull
    @Override
    public String getObjectDefinitionText(@NotNull DBRProgressMonitor monitor, @NotNull Map<String, Object> options) throws DBException {
        return getDDL(monitor, options);
    }

    @Override
    public void setObjectDefinitionText(String sourceText) throws DBException {
        throw new DBException("Table DDL is read-only");
    }

    class PartitionCache extends JDBCObjectCache<MySQLTable, MySQLPartition> {
        Map<String, MySQLPartition> partitionMap = new HashMap<>();
        @NotNull
        @Override
        protected JDBCStatement prepareObjectsStatement(@NotNull JDBCSession session, @NotNull MySQLTable mySQLTable) throws SQLException
        {
            JDBCPreparedStatement dbStat = session.prepareStatement(
                "SELECT * FROM " + MySQLConstants.META_TABLE_PARTITIONS +
                " WHERE TABLE_SCHEMA=? AND TABLE_NAME=? " +
                " ORDER BY PARTITION_ORDINAL_POSITION,SUBPARTITION_ORDINAL_POSITION");
            dbStat.setString(1, getContainer().getName());
            dbStat.setString(2, getName());
            return dbStat;
        }

        @Override
        protected MySQLPartition fetchObject(@NotNull JDBCSession session, @NotNull MySQLTable table, @NotNull JDBCResultSet dbResult) {
            String partitionName = JDBCUtils.safeGetString(dbResult, MySQLConstants.COL_PARTITION_NAME);
            String subPartitionName = JDBCUtils.safeGetString(dbResult, MySQLConstants.COL_SUBPARTITION_NAME);
            if (CommonUtils.isEmpty(partitionName) && CommonUtils.isEmpty(subPartitionName)) {
                // This is default empty info partition for tables without partitions. Do not create it.
                return null;
            }
            if (partitionName == null) {
                partitionName = "PARTITION";
            }
            if (CommonUtils.isEmpty(subPartitionName)) {
                return new MySQLPartition(table, null, partitionName, dbResult);
            } else {
                MySQLPartition parentPartition = partitionMap.get(partitionName);
                boolean parentFetched = false;
                if (parentPartition == null) {
                    parentPartition = new MySQLPartition(table, null, partitionName, dbResult);
                    partitionMap.put(partitionName, parentPartition);
                } else {
                    parentFetched = true;
                }
                // create subpartition
                new MySQLPartition(table, parentPartition, subPartitionName, dbResult);
                if (!parentFetched) {
                    return parentPartition;
                }
                return null;
            }
        }

        @Override
        protected void invalidateObjects(DBRProgressMonitor monitor, MySQLTable owner, Iterator<MySQLPartition> objectIter)
        {
            partitionMap.clear();
        }
    }

    @Nullable
    @Override
    public String getDescription()
    {
        return additionalInfo.description;
    }

    @Nullable
    @Override
    public String getDescription(@NotNull DBRProgressMonitor monitor) throws DBException {
        return getAdditionalInfo(monitor).description;
    }

    @Override
    public void setDescription(@Nullable String description) {
        additionalInfo.description = description;
    }

    @Override
    public DBSObject refreshObject(@NotNull DBRProgressMonitor monitor) throws DBException {
        getContainer().uniqueKeyCache.clearObjectCache(this);
        if (getDataSource().supportsCheckConstraints()) {
            getContainer().checkConstraintCache.clearObjectCache(this);
        }
        getContainer().indexCache.clearObjectCache(this);
        getContainer().triggerCache.clearChildrenOf(this);
        getContainer().resetStatistics();
        getDataSource().resetLoginGrants();
        this.referenceCache = null;

        return super.refreshObject(monitor);
    }

    @Override
    public boolean supportsChangingReferentialIntegrity(@NotNull DBRProgressMonitor monitor) {
        return true;
    }

    @Override
    public void enableReferentialIntegrity(@NotNull DBRProgressMonitor monitor, boolean enable) throws DBException {
        String sql = getChangeReferentialIntegrityStatement(monitor, enable);
        sql = sql.replace("?", getFullyQualifiedName(DBPEvaluationContext.DDL));
        try {
            JDBCUtils.executeInMetaSession(monitor, this, "Changing referential integrity", sql);
        } catch (SQLException e) {
            throw new DBException("Unable to change referential integrity", e);
        }
    }

    @NotNull
    public String getChangeReferentialIntegrityStatement(@NotNull DBRProgressMonitor monitor, boolean enable) {
        if (enable && enableReferentialIntegrityStatement != null) {
            return enableReferentialIntegrityStatement;
        } else if (!enable && disableReferentialIntegrityStatement != null) {
            return disableReferentialIntegrityStatement;
        }

        boolean supportsAlterTableKeysStmt = false; // ALTER TABLE ... ENABLE/DISABLE KEYS statement works per table and speeds up insert
        try {
            AdditionalInfo info = getAdditionalInfo(monitor);
            if (info != null && info.getEngine() != null && MySQLEngine.MYISAM.equals(info.getEngine().getName())) {
                supportsAlterTableKeysStmt = true;
            }
        } catch (DBCException e) {
            log.debug("Unable to retrieve additional info for mysql table", e);
        }

        if (supportsAlterTableKeysStmt) {
            disableReferentialIntegrityStatement = "ALTER TABLE ? DISABLE KEYS";
            enableReferentialIntegrityStatement = "ALTER TABLE ? ENABLE KEYS";
        } else {
            disableReferentialIntegrityStatement = "SET GLOBAL FOREIGN_KEY_CHECKS=0";
            enableReferentialIntegrityStatement = "SET GLOBAL FOREIGN_KEY_CHECKS=1";
        }

        if (enable) {
            return enableReferentialIntegrityStatement;
        }
        return disableReferentialIntegrityStatement;
    }

    public static class EngineListProvider implements IPropertyValueListProvider<MySQLTable> {
        @Override
        public boolean allowCustomValue()
        {
            return false;
        }
        @Nullable
        @Override
        public Object[] getPossibleValues(MySQLTable object)
        {
            final List<MySQLEngine> engines = new ArrayList<>();
            for (MySQLEngine engine : object.getDataSource().getEngines()) {
                if (engine.getSupport() == MySQLEngine.Support.YES || engine.getSupport() == MySQLEngine.Support.DEFAULT) {
                    engines.add(engine);
                }
            }
            engines.sort(DBUtils.<MySQLEngine>nameComparator());
            return engines.toArray(new MySQLEngine[0]);
        }
    }

    public static class CharsetListProvider implements IPropertyValueListProvider<MySQLTable> {
        @Override
        public boolean allowCustomValue()
        {
            return false;
        }
        @Nullable
        @Override
        public Object[] getPossibleValues(MySQLTable object)
        {
            return object.getDataSource().getCharsets().toArray();
        }
    }

    public static class CollationListProvider implements IPropertyValueListProvider<MySQLTable> {
        @Override
        public boolean allowCustomValue()
        {
            return false;
        }
        @Nullable
        @Override
        public Object[] getPossibleValues(MySQLTable object)
        {
            if (object.additionalInfo.charset == null) {
                return null;
            } else {
                return object.additionalInfo.charset.getCollations().toArray();
            }
        }
    }

    public static class PartitionedTablePropertyValidator implements IPropertyValueValidator<MySQLTable, Object> {
        @Override
        public boolean isValidValue(@NotNull MySQLTable object, @Nullable Object value) throws IllegalArgumentException {
            return !object.isPartition();
        }
    }

}
