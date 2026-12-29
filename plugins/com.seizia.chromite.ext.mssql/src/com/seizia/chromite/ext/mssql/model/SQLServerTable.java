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
package com.seizia.chromite.ext.mssql.model;

import org.jkiss.code.NotNull;
import org.jkiss.code.Nullable;
import org.jkiss.dbeaver.DBException;
import com.seizia.chromite.DBDatabaseException;
import com.seizia.chromite.Log;
import com.seizia.chromite.ext.mssql.SQLServerConstants;
import com.seizia.chromite.ext.mssql.SQLServerUtils;
import com.seizia.chromite.model.*;
import com.seizia.chromite.model.exec.DBCException;
import com.seizia.chromite.model.exec.jdbc.JDBCPreparedStatement;
import com.seizia.chromite.model.exec.jdbc.JDBCResultSet;
import com.seizia.chromite.model.exec.jdbc.JDBCSession;
import com.seizia.chromite.model.exec.jdbc.JDBCStatement;
import com.seizia.chromite.model.impl.jdbc.JDBCUtils;
import com.seizia.chromite.model.impl.jdbc.cache.JDBCObjectCache;
import com.seizia.chromite.model.meta.Association;
import com.seizia.chromite.model.meta.Property;
import com.seizia.chromite.model.runtime.DBRProgressMonitor;
import com.seizia.chromite.model.struct.*;
import com.seizia.chromite.model.struct.rdb.DBSCheckConstraintContainer;
import org.jkiss.utils.CommonUtils;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * SQLServerTable
 *
 * 변경 이력:
 * - 2026-12-20 Chromite: 검사 제약 조건 목록이 설명(확장 속성 MS_Description)을 함께 읽음 (결함 580, docs/chromite/mssql-schema-ddl.md "설명")
 * - 2026-12-20 Chromite: 테이블과 그 인덱스가 놓인 곳({@link #getDataSpaces}: 파일 그룹, 또는 파티션 구성표와 분할 열)을 테이블 DDL을 위해 읽음.
 *   파티션된 테이블의 DDL에 {@code ON}이 없어 파티션되지 않은 테이블이 만들어졌다 (작업 597, docs/chromite/mssql-schema-ddl.md "파티션")
 * - 2026-12-20 Chromite: 큰 값이 놓인 곳({@link #getLobDataSpace}, {@code TEXTIMAGE_ON})을 읽음. 스키마 비교가 이 테이블처럼 만드는 새 테이블이
 *   그곳에 큰 값을 둔다 (결함 614, docs/chromite/mssql-schema-ddl.md "파티션")
 * - 2026-12-20 Chromite: 통계를 스키마·테이블 이름으로 읽음(일반 SQL Server 모델과 같은 문장). 문장이 테이블마다 한 행을 돌려주어 파티션된
 *   테이블과 필터 인덱스가 있는 테이블의 행 수·크기가 한 파티션·인덱스의 값이 아니라 테이블 전체다 (결함 620, docs/chromite/model-fixes.md
 *   "일반 SQL Server 모델의 테이블 통계")
 * - 2026-12-29 Chromite: 시스템 버전 관리(이력 테이블, 보존 기간)를 테이블 목록과 함께 읽음({@link #getSystemVersioning}). 버전 관리 테이블이
 *   DDL과 새 테이블에서 보통 테이블이 되었다 (작업 1212, docs/chromite/mssql-schema-ddl.md "시스템 버전 관리 테이블")
 * - 2026-12-29 Chromite: 열 집합이 있는 테이블의 열({@link #getSeparateColumns}) (작업 1229, docs/chromite/swing-data-transfer.md
 *   "결과에 없는 원본 열")
 * - 2026-12-29 Chromite: 메모리 최적화 테이블의 {@code DURABILITY}({@link #getMemoryDurability}) (작업 1270,
 *   docs/chromite/mssql-schema-ddl.md "메모리 최적화 테이블")
 * - 2026-12-28 Chromite: Babelfish인지를 드라이버가 아니라 서버의 답으로 (작업 954, docs/chromite/sqlserver-server-kind.md)
 * - 2026-12-29 Chromite: 스키마의 모든 CHECK를 질의 하나로 읽음({@link #getSchemaCheckConstraints}): 스키마 비교가 테이블마다 질의하지 않는다
 *   (작업 1154, docs/chromite/schema-compare.md "SQL Server의 CHECK")
 * - 2026-12-29 Chromite: 그 질의로 로그인이 테이블의 정의를 볼 수 있는지도 읽음({@link #isCheckConstraintsHidden}): 볼 수 없으면 서버가 CHECK를 빼거나
 *   식을 주지 않아, 없는 것과 가려지지 않는다 (작업 1154, 같은 문서의 같은 절)
 */
public class SQLServerTable extends SQLServerTableBase
        implements DBPObjectStatistics, DBSCheckConstraintContainer, DBPReferentialIntegrityController, DBSEntityConstrainable,
        DBSEntitySeparateColumns {
    private static final Log log = Log.getLog(SQLServerTable.class);

    private static final int MAX_SELECT_COLUMNS = 4096;

    private static final String DISABLE_REFERENTIAL_INTEGRITY_STATEMENT = "ALTER TABLE ? NOCHECK CONSTRAINT ALL";
    private static final String ENABLE_REFERENTIAL_INTEGRITY_STATEMENT = "ALTER TABLE ? WITH CHECK CHECK CONSTRAINT ALL";
    // sys.tables.temporal_type
    private static final int TEMPORAL_HISTORY_TABLE = 1;
    private static final int TEMPORAL_SYSTEM_VERSIONED = 2;
    // Before the name that the server gives a history table without one
    private static final String HISTORY_TABLE_PREFIX = "MSSQL_TemporalHistoryFor_"; //$NON-NLS-1$
    // sys.data_spaces.type of a partition scheme
    private static final String DATA_SPACE_PARTITION_SCHEME = "PS"; //$NON-NLS-1$

    private final CheckConstraintCache checkConstraintCache = new CheckConstraintCache();

    private transient volatile List<SQLServerTableForeignKey> references;

    private transient volatile long totalBytes = -1;
    private transient volatile long usedBytes = -1;
    private transient volatile Map<Long, DataSpace> dataSpaces;
    private transient volatile DataSpace lobDataSpace;
    private transient volatile boolean lobDataSpaceRead;

    private int temporalType;
    private String historySchema;
    private String historyTable;
    private String historyRetention;
    private String memoryDurability;

    public SQLServerTable(SQLServerSchema schema) {
        super(schema);
    }

    public SQLServerTable(@NotNull SQLServerSchema catalog, @NotNull ResultSet dbResult, @NotNull String name) {
        super(catalog, dbResult, name);
        if (JDBCUtils.safeGetBoolean(dbResult, "is_memory_optimized")) {
            this.memoryDurability = JDBCUtils.safeGetString(dbResult, "durability_desc");
        }
        this.temporalType = JDBCUtils.safeGetInt(dbResult, "temporal_type");
        if (temporalType == TEMPORAL_SYSTEM_VERSIONED) {
            this.historySchema = JDBCUtils.safeGetString(dbResult, "history_schema");
            this.historyTable = JDBCUtils.safeGetString(dbResult, "history_table");
            // -1: kept forever, as without the option
            int retention = JDBCUtils.safeGetInt(dbResult, "history_retention_period");
            if (retention > 0) {
                this.historyRetention = retention + " " + JDBCUtils.safeGetString(dbResult, "history_retention_period_unit_desc");
            }
        }
    }

    /**
     * The columns of a table with a column set: {@code SELECT *} gives the set's XML instead of the sparse columns. A SELECT takes
     * fewer names than a table can have sparse columns.
     */
    @Nullable
    @Override
    public List<SQLServerTableColumn> getSeparateColumns(@NotNull DBRProgressMonitor monitor) throws DBException {
        List<SQLServerTableColumn> columns = new ArrayList<>(CommonUtils.safeCollection(getAttributes(monitor)));
        if (!columns.removeIf(SQLServerTableColumn::isColumnSet)) {
            return null;
        }
        columns.removeIf(SQLServerTableColumn::isHidden);
        return columns.size() > MAX_SELECT_COLUMNS ? null : columns;
    }

    /**
     * The history of a system-versioned temporal table.
     *
     * @param systemNamed whether the server made up the table's name
     * @param retention   such as {@code 6 MONTH}, null for ever
     */
    public record SystemVersioning(@NotNull String schema, @NotNull String table, boolean systemNamed, @Nullable String retention) {
    }

    /**
     * The table's history, null for a table without one. Fails when the server doesn't show the history table: the table must not
     * look like one without versions.
     */
    @Nullable
    public SystemVersioning getSystemVersioning() throws DBException {
        if (temporalType != TEMPORAL_SYSTEM_VERSIONED) {
            return null;
        }
        if (historySchema == null || historyTable == null) {
            throw new DBException("Can't read the history table of " + getName());
        }
        return new SystemVersioning(historySchema, historyTable, historyTable.startsWith(HISTORY_TABLE_PREFIX), historyRetention);
    }

    /**
     * How long the history is kept, such as {@code 6 MONTH}, null for ever: known without the history table too.
     */
    @Nullable
    public String getHistoryRetention() {
        return historyRetention;
    }

    /**
     * {@link #getSystemVersioning} for Schema Compare, which reads it by this name: {@code schema}, {@code table},
     * {@code systemNamed} (only if so) and {@code retention} (only if limited).
     */
    @Nullable
    @Property(hidden = true)
    public Map<String, String> getSystemVersioningOptions() throws DBException {
        SystemVersioning versioning = getSystemVersioning();
        if (versioning == null) {
            return null;
        }
        Map<String, String> options = new HashMap<>();
        options.put("schema", versioning.schema());
        options.put("table", versioning.table());
        if (versioning.systemNamed()) {
            options.put("systemNamed", Boolean.TRUE.toString());
        }
        if (versioning.retention() != null) {
            options.put("retention", versioning.retention());
        }
        return options;
    }

    /**
     * Whether the table holds the old rows of a temporal table. The server makes and changes it with that table.
     */
    @Property(hidden = true)
    public boolean isHistoryTable() {
        return temporalType == TEMPORAL_HISTORY_TABLE;
    }

    /**
     * What a memory-optimized table keeps when the server stops, as {@code DURABILITY} of its {@code CREATE TABLE} has it:
     * {@code SCHEMA_AND_DATA}, or {@code SCHEMA_ONLY} for a table that comes back without rows. Null for a table on disk.
     */
    @Nullable
    @Property(hidden = true)
    public String getMemoryDurability() {
        return memoryDurability;
    }

    @Override
    public boolean isView()
    {
        return false;
    }

    @Property(viewable = true, category = DBConstants.CAT_STATISTICS, visibleIf = IsPersistedValidator.class, order = 30)
    @Override
    public Long getRowCount(@Nullable DBRProgressMonitor monitor) throws DBCException {
        readTableStats(monitor);
        return super.getRowCount(monitor);
    }

    @Property(viewable = true, category = DBConstants.CAT_STATISTICS, visibleIf = IsPersistedValidator.class, order = 31)
    public long getTotalBytes(@Nullable DBRProgressMonitor monitor) throws DBCException {
        readTableStats(monitor);
        return totalBytes;
    }

    @Property(viewable = true, category = DBConstants.CAT_STATISTICS, visibleIf = IsPersistedValidator.class, order = 32)
    public long getUsedBytes(@Nullable DBRProgressMonitor monitor) throws DBCException {
        readTableStats(monitor);
        return usedBytes;
    }

    @Nullable
    @Override
    @Association
    public Collection<SQLServerTableUniqueKey> getConstraints(@NotNull DBRProgressMonitor monitor)
        throws DBException
    {
        return getContainer().getUniqueConstraintCache().getObjects(monitor, getSchema(), this);
    }

    @Nullable
    @Association
    public synchronized Collection<SQLServerTableCheckConstraint> getCheckConstraints(@NotNull DBRProgressMonitor monitor)
        throws DBException
    {
        return checkConstraintCache.getAllObjects(monitor, this);
    }

    /**
     * The table's CHECK constraints, read with those of all tables of the schema: for who needs them of many tables.
     */
    @Nullable
    @Property(hidden = true)
    public Collection<SQLServerTableCheckConstraint> getSchemaCheckConstraints(@NotNull DBRProgressMonitor monitor) throws DBException {
        return isCheckConstraintsHidden(monitor) ? List.of() : getCheckConstraints(monitor);
    }

    /**
     * Whether the table can have CHECK constraints that {@link #getSchemaCheckConstraints} doesn't have: the login may not see the
     * table's definition, or the server didn't answer.
     */
    @Property(hidden = true)
    public boolean isCheckConstraintsHidden(@NotNull DBRProgressMonitor monitor) throws DBException {
        if (!isPersisted()) {
            return false;
        }
        if (checkConstraintCache.hidden == null) {
            CheckConstraintCache.readSchema(monitor, getSchema());
        }
        return !Boolean.FALSE.equals(checkConstraintCache.hidden);
    }

    public CheckConstraintCache getCheckConstraintCache() {
        return checkConstraintCache;
    }

    @Override
    @Association
    public List<SQLServerTableForeignKey> getReferences(@NotNull DBRProgressMonitor monitor)
        throws DBException
    {
        if (references != null || monitor == null) {
            return references;
        }
        try (JDBCSession session = DBUtils.openMetaSession(monitor, this,  "Read table references")) {
            try (JDBCPreparedStatement dbStat = session.prepareStatement(
                "SELECT t.schema_id as schema_id,t.name as table_name,fk.name as key_name\n" +
                    "FROM " +
                    SQLServerUtils.getSystemTableName(getDatabase(), "tables") + " t, " +
                    SQLServerUtils.getSystemTableName(getDatabase(), "foreign_keys") + " fk, " +
                    SQLServerUtils.getSystemTableName(getDatabase(), "tables") + " tr\n" +
                    "WHERE t.object_id = fk.parent_object_id AND tr.object_id=fk.referenced_object_id AND fk.referenced_object_id=?\n" +
                    "ORDER BY 1,2,3")) {
                dbStat.setLong(1, getObjectId());
                try (JDBCResultSet dbResult = dbStat.executeQuery()) {
                    List<SQLServerTableForeignKey> result = new ArrayList<>();
                    while (dbResult.next()) {
                        long schemaId = JDBCUtils.safeGetLong(dbResult, "schema_id");
                        String tableName = JDBCUtils.safeGetString(dbResult, "table_name");
                        String fkName = JDBCUtils.safeGetString(dbResult, "key_name");

                        SQLServerSchema schema = getDatabase().getSchema(monitor, schemaId);
                        if (schema != null) {
                            SQLServerTableBase table = schema.getTable(monitor, tableName);
                            if (table != null) {
                                DBSEntityAssociation object = DBUtils.findObject(table.getAssociations(monitor), fkName);
                                if (object instanceof SQLServerTableForeignKey) {
                                    result.add((SQLServerTableForeignKey) object);
                                }
                            }
                        }
                    }
                    this.references = result;
                    return result;
                }
            } catch (SQLException e) {
                throw new DBCException(e, session.getExecutionContext());
            }
        }
    }

    @Override
    public Collection<SQLServerTableForeignKey> getAssociations(@NotNull DBRProgressMonitor monitor)
        throws DBException
    {
        return getSchema().getForeignKeyCache().getObjects(monitor, getSchema(), this);
    }

    @NotNull
    @Override
    public String getObjectDefinitionText(@NotNull DBRProgressMonitor monitor, @NotNull Map<String, Object> options) throws DBException {
        return DBStructUtils.generateTableDDL(monitor, this, options, false);
    }

    @Override
    public boolean supportsObjectDefinitionOption(@NotNull String option) {
        return OPTION_DDL_ONLY_FOREIGN_KEYS.equals(option)
            || OPTION_DDL_SKIP_FOREIGN_KEYS.equals(option)
            || OPTION_INCLUDE_NESTED_OBJECTS.equals(option);
    }

    /**
     * Where an index (or the table's heap) is stored, as {@code CREATE TABLE} and {@code CREATE INDEX} write it after
     * {@code ON}: a filegroup {@code [fg]}, or a partition scheme with its partitioning column {@code [ps]([column])}.
     */
    public record DataSpace(@NotNull String clause, boolean partitionScheme) {
    }

    /**
     * The data spaces of the table's heap or clustered index and of its other indexes, by index id. Read once for the table
     * DDL; a refresh reads them again. None on Babelfish and Synapse, whose DDL places no table or key with {@code ON}.
     */
    @NotNull
    public Map<Long, DataSpace> getDataSpaces(@NotNull DBRProgressMonitor monitor) throws DBCException {
        Map<Long, DataSpace> result = dataSpaces;
        if (result != null) {
            return result;
        }
        if (getDataSource().isBabelfish() || getDataSource().isSynapseDatabase()) {
            result = Map.of();
            dataSpaces = result;
            return result;
        }
        result = new HashMap<>();
        try (JDBCSession session = DBUtils.openMetaSession(monitor, this, "Read table data spaces")) {
            try (JDBCPreparedStatement dbStat = session.prepareStatement(
                "SELECT i.index_id, ds.type, QUOTENAME(ds.name) + ISNULL('(' + QUOTENAME(c.name) + ')', '') AS clause\n" +
                    "FROM " + SQLServerUtils.getSystemTableName(getDatabase(), "indexes") + " i\n" +
                    "JOIN " + SQLServerUtils.getSystemTableName(getDatabase(), "data_spaces") + " ds ON ds.data_space_id = i.data_space_id\n" +
                    // A partition scheme's partitioning column; a filegroup has none
                    "LEFT OUTER JOIN " + SQLServerUtils.getSystemTableName(getDatabase(), "index_columns") +
                    " ic ON ic.object_id = i.object_id AND ic.index_id = i.index_id AND ic.partition_ordinal = 1\n" +
                    "LEFT OUTER JOIN " + SQLServerUtils.getSystemTableName(getDatabase(), "columns") +
                    " c ON c.object_id = ic.object_id AND c.column_id = ic.column_id\n" +
                    "WHERE i.object_id = ?")) {
                dbStat.setLong(1, getObjectId());
                try (JDBCResultSet dbResult = dbStat.executeQuery()) {
                    while (dbResult.next()) {
                        result.put(JDBCUtils.safeGetLong(dbResult, "index_id"), new DataSpace(
                            JDBCUtils.safeGetString(dbResult, "clause"),
                            DATA_SPACE_PARTITION_SCHEME.equals(JDBCUtils.safeGetStringTrimmed(dbResult, "type"))));
                    }
                }
            }
        } catch (SQLException e) {
            throw new DBCException("Error reading table data spaces", e);
        }
        dataSpaces = result;
        return result;
    }

    /**
     * The options of the table's heap that differ from the server's defaults ({@code DATA_COMPRESSION = PAGE}). Null when a
     * clustered index holds the rows: they are that index's. Schema Compare reads it by this name.
     */
    @Nullable
    @Property(hidden = true)
    public List<String> getHeapOptions(@NotNull DBRProgressMonitor monitor) throws DBException {
        SQLServerIndexOptions options = getIndexOptions(monitor, 0);
        return options == null ? null : options.getAll();
    }

    /**
     * Where the table's rows are: the data space of its heap or of its clustered index (index id 0 or 1).
     */
    @Nullable
    public DataSpace getTableDataSpace(@NotNull DBRProgressMonitor monitor) throws DBCException {
        Map<Long, DataSpace> spaces = getDataSpaces(monitor);
        DataSpace heap = spaces.get(0L);
        return heap != null ? heap : spaces.get(1L);
    }

    /**
     * Where the table's large values (max types, xml) are, as {@code TEXTIMAGE_ON} writes it: the data space of
     * {@code sys.tables.lob_data_space_id}. Null when the table has none, and on Babelfish and Synapse. Read once; a refresh
     * reads it again.
     */
    @Nullable
    public DataSpace getLobDataSpace(@NotNull DBRProgressMonitor monitor) throws DBCException {
        if (lobDataSpaceRead) {
            return lobDataSpace;
        }
        DataSpace result = null;
        if (!getDataSource().isBabelfish() && !getDataSource().isSynapseDatabase()) {
            try (JDBCSession session = DBUtils.openMetaSession(monitor, this, "Read table LOB data space")) {
                try (JDBCPreparedStatement dbStat = session.prepareStatement(
                    "SELECT ds.type, QUOTENAME(ds.name) AS clause\n" +
                        "FROM " + SQLServerUtils.getSystemTableName(getDatabase(), "tables") + " t\n" +
                        "JOIN " + SQLServerUtils.getSystemTableName(getDatabase(), "data_spaces") + " ds ON ds.data_space_id = t.lob_data_space_id\n" +
                        "WHERE t.object_id = ?")) {
                    dbStat.setLong(1, getObjectId());
                    try (JDBCResultSet dbResult = dbStat.executeQuery()) {
                        if (dbResult.next()) {
                            result = new DataSpace(
                                JDBCUtils.safeGetString(dbResult, "clause"),
                                DATA_SPACE_PARTITION_SCHEME.equals(JDBCUtils.safeGetStringTrimmed(dbResult, "type")));
                        }
                    }
                }
            } catch (SQLException e) {
                throw new DBCException("Error reading table LOB data space", e);
            }
        }
        lobDataSpace = result;
        lobDataSpaceRead = true;
        return result;
    }

    @Override
    public DBSObject refreshObject(@NotNull DBRProgressMonitor monitor) throws DBException {
        references = null;
        dataSpaces = null;
        lobDataSpace = null;
        lobDataSpaceRead = false;
        totalBytes = -1;
        usedBytes = -1;
        getSchema().resetTableStatistics();

        getContainer().getIndexCache().clearObjectCache(this);
        getContainer().getUniqueConstraintCache().clearObjectCache(this);
        getContainer().getForeignKeyCache().clearObjectCache(this);

        return super.refreshObject(monitor);
    }

    @Override
    boolean supportsTriggers() {
        return true;
    }

    @Override
    public void setObjectDefinitionText(String source) {
        // Nope
    }

    @Override
    public boolean hasStatistics() {
        return totalBytes != -1;
    }

    @Override
    public long getStatObjectSize() {
        return totalBytes;
    }

    private void readTableStats(@Nullable DBRProgressMonitor monitor) throws DBCException {
        if (monitor == null || monitor.isForceCacheUsage() || hasStatistics()) {
            return;
        }
        if (getDataSource().isBabelfish()) {
            setDefaultTableStats();
            return;
        }
        try (JDBCSession session = DBUtils.openMetaSession(monitor, this, "Load table statistics")) {
            try (JDBCPreparedStatement dbStat = SQLServerUtils.prepareTableStatisticLoadStatement(
                session,
                getDataSource(),
                getDatabase(),
                getSchema().getName(),
                getSchema().getObjectId(),
                getName(),
                true)) {
                try (JDBCResultSet dbResult = dbStat.executeQuery()) {
                    if (dbResult.next()) {
                        fetchTableStats(dbResult);
                    } else {
                        setDefaultTableStats();
                    }
                }
            }
        } catch (SQLException e) {
            throw new DBCException("Error reading table statistics", e);
        }
    }

    void fetchTableStats(JDBCResultSet dbResult) throws SQLException {
        rowCount = dbResult.getLong("rows");
        totalBytes = dbResult.getLong("totalSize") * 1024;
        usedBytes = dbResult.getLong("usedSize") * 1024;
    }

    void setDefaultTableStats() {
        totalBytes = 0;
        usedBytes = 0;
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
    @Override
    public String getChangeReferentialIntegrityStatement(@NotNull DBRProgressMonitor monitor, boolean enable) throws DBException {
        if (enable) {
            return ENABLE_REFERENTIAL_INTEGRITY_STATEMENT;
        }
        return DISABLE_REFERENTIAL_INTEGRITY_STATEMENT;
    }

    @NotNull
    @Override
    public List<DBSEntityConstraintInfo> getSupportedConstraints() {
        return List.of(
            DBSEntityConstraintInfo.of(DBSEntityConstraintType.PRIMARY_KEY, SQLServerTableUniqueKey.class),
            DBSEntityConstraintInfo.of(DBSEntityConstraintType.UNIQUE_KEY, SQLServerTableUniqueKey.class)
            // DBSEntityConstraintInfo.of(DBSEntityConstraintType.CHECK, SQLServerTableCheckConstraint.class) only as a separate key class
        );
    }

    /**
     * Constraint cache implementation
     */
    static class CheckConstraintCache extends JDBCObjectCache<SQLServerTable, SQLServerTableCheckConstraint> {
        // Null until readSchema
        @Nullable
        private volatile Boolean hidden;

        @Override
        public void clearCache() {
            super.clearCache();
            hidden = null;
        }

        @NotNull
        @Override
        protected JDBCStatement prepareObjectsStatement(@NotNull JDBCSession session, @NotNull SQLServerTable table) throws SQLException {
            JDBCPreparedStatement dbStat = session.prepareStatement("SELECT c.*,ep.value as description FROM " +
                SQLServerUtils.getSystemTableName(table.getDatabase(), "check_constraints") + " c" +
                getDescriptionJoin(table.getDatabase()) +
                "\nWHERE c.parent_object_id=?");
            dbStat.setLong(1, table.getObjectId());
            return dbStat;
        }

        // The description of each constraint (the MS_Description extended property, as tables and routines read theirs)
        @NotNull
        private static String getDescriptionJoin(@NotNull SQLServerDatabase database) {
            return "\nLEFT OUTER JOIN " + SQLServerUtils.getExtendedPropsTableName(database) + " ep ON ep.class=" +
                SQLServerObjectClass.OBJECT_OR_COLUMN.getClassId() + " AND ep.major_id=c.object_id AND ep.minor_id=0 AND ep.name='" +
                SQLServerConstants.PROP_MS_DESCRIPTION + "'";
        }

        /**
         * One query for all tables. Each table has a row, also one without a constraint: whether the login sees them is asked for
         * the table. A server that refuses the query leaves them all hidden, so that it isn't asked again for each table.
         */
        private static void readSchema(@NotNull DBRProgressMonitor monitor, @NotNull SQLServerSchema schema) throws DBException {
            Map<Long, SQLServerTable> tables = new HashMap<>();
            Map<SQLServerTable, List<SQLServerTableCheckConstraint>> constraints = new HashMap<>();
            for (SQLServerTableBase object : schema.getTableCache().getAllObjects(monitor, schema)) {
                if (object instanceof SQLServerTable table && table.checkConstraintCache.hidden == null) {
                    tables.put(table.getObjectId(), table);
                }
            }
            SQLServerDatabase database = schema.getDatabase();
            try (JDBCSession session = DBUtils.openMetaSession(monitor, schema, "Read check constraints of the schema");
                 // HAS_PERMS_BY_NAME looks in the session's database for a name without one
                 JDBCPreparedStatement dbStat = session.prepareStatement(
                     "SELECT t.object_id AS table_id," +
                         "HAS_PERMS_BY_NAME(QUOTENAME(?)+'.'+QUOTENAME(?)+'.'+QUOTENAME(t.name),'OBJECT','VIEW DEFINITION') AS definition_visible," +
                         "c.*,ep.value as description FROM " + SQLServerUtils.getSystemTableName(database, "tables") + " t" +
                         "\nLEFT OUTER JOIN " + SQLServerUtils.getSystemTableName(database, "check_constraints") + " c ON c.parent_object_id=t.object_id" +
                         getDescriptionJoin(database) +
                         "\nWHERE t.schema_id=?")) {
                dbStat.setString(1, database.getName());
                dbStat.setString(2, schema.getName());
                dbStat.setLong(3, schema.getObjectId());
                try (JDBCResultSet dbResult = dbStat.executeQuery()) {
                    while (dbResult.next()) {
                        SQLServerTable table = tables.get(JDBCUtils.safeGetLong(dbResult, "table_id"));
                        if (table != null && JDBCUtils.safeGetInt(dbResult, "definition_visible") == 1) {
                            List<SQLServerTableCheckConstraint> tableConstraints = constraints.computeIfAbsent(table, t -> new ArrayList<>());
                            if (JDBCUtils.safeGetLong(dbResult, "object_id") != 0) {
                                tableConstraints.add(new SQLServerTableCheckConstraint(table, dbResult));
                            }
                        }
                    }
                }
            } catch (SQLException e) {
                if (monitor.isCanceled()) {
                    throw new DBDatabaseException(e, schema.getDataSource());
                }
                log.debug("Can't read the check constraints of " + schema.getName(), e);
                constraints.clear();
            }
            for (SQLServerTable table : tables.values()) {
                List<SQLServerTableCheckConstraint> tableConstraints = constraints.get(table);
                if (tableConstraints != null && !table.checkConstraintCache.isFullyCached()) {
                    table.checkConstraintCache.setCache(tableConstraints);
                }
                table.checkConstraintCache.hidden = tableConstraints == null;
            }
        }

        @Override
        protected SQLServerTableCheckConstraint fetchObject(@NotNull JDBCSession session, @NotNull SQLServerTable table, @NotNull JDBCResultSet resultSet) throws SQLException, DBException {
            return new SQLServerTableCheckConstraint(table, resultSet);
        }
    }
}
