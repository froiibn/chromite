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
import com.seizia.chromite.model.exec.DBCExecutionContext;
import com.seizia.chromite.model.exec.DBExecUtils;
import com.seizia.chromite.model.exec.jdbc.JDBCPreparedStatement;
import com.seizia.chromite.model.exec.jdbc.JDBCResultSet;
import com.seizia.chromite.model.exec.jdbc.JDBCSession;
import com.seizia.chromite.model.exec.jdbc.JDBCStatement;
import com.seizia.chromite.model.impl.jdbc.JDBCUtils;
import com.seizia.chromite.model.impl.jdbc.cache.JDBCObjectCache;
import com.seizia.chromite.model.impl.jdbc.cache.JDBCObjectLookupCache;
import com.seizia.chromite.model.meta.Association;
import com.seizia.chromite.model.meta.Property;
import com.seizia.chromite.model.meta.PropertyLength;
import com.seizia.chromite.model.qm.QMUtils;
import com.seizia.chromite.model.runtime.DBRProgressMonitor;
import com.seizia.chromite.model.runtime.VoidProgressMonitor;
import com.seizia.chromite.model.sql.DBSQLException;
import com.seizia.chromite.model.sql.SQLUtils;
import com.seizia.chromite.model.struct.DBSCollationProvider;
import com.seizia.chromite.model.struct.DBSColumnNameComparator;
import com.seizia.chromite.model.struct.DBSObject;
import com.seizia.chromite.model.struct.DBSObjectFilter;
import com.seizia.chromite.model.struct.DBSObjectState;
import com.seizia.chromite.model.struct.DBStructUtils;
import com.seizia.chromite.model.struct.rdb.DBSCatalog;
import com.seizia.chromite.runtime.DBInterruptedException;
import org.jkiss.utils.ArrayUtils;
import org.jkiss.utils.CommonUtils;
import org.jkiss.utils.LongKeyMap;

import java.sql.SQLException;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collection;
import java.util.List;
import java.util.Locale;
import java.util.NavigableSet;
import java.util.Set;
import java.util.TreeSet;

/**
* SQL Server database
*
* 변경 이력:
* - 2026-11-08 {@link #getCollationNames}: 새 데이터베이스 대화상자가 정렬 규칙 목록을 고르게 공개 (docs/chromite/swing-create-objects.md)
* - 2026-11-09 Babelfish 스키마 목록 질의: 데이터베이스 이름을 식별자 따옴표가 아니라 이스케이프한 문자열로 비교. 따옴표가 필요한 이름은
*   {@code [이름]}이 되어 맞지 않았고 {@code '}가 있으면 질의가 깨졌다 (docs/chromite/swing-table-designer.md "sp_rename의 옛 이름")
* - 2026-11-15 파일 그룹·로그 파일 목록({@link #getFilegroups}, {@link #getLogFiles})과 저장소 명령을 받는지({@link #supportsStorageChanges}):
*   탐색기의 Storage 폴더. 목록은 폴더를 열 때 그 데이터베이스의 카탈로그 뷰에서 읽는다 (앱 변경 #128, docs/chromite/mssql-storage.md)
* - 2026-11-22 {@link #isSchemaListLoaded}: 실행 문맥이 기본 스키마를 읽지 않고 답할 수 있는지 안다(앱 변경 #164,
*   docs/chromite/swing-explorer-productivity.md "기본값 굵게 표시")
* - 2026-12-20 사용자 정의 형식 목록이 형식마다 스키마 이름({@code schema_name})을 함께 읽음. 형식의 SQL 이름이 {@code 스키마.형식}이 된다
*   (결함 539, docs/chromite/model-fixes.md "SQL Server 사용자 정의 형식 열")
* - 2026-12-20 Chromite: 목록에 없는 사용자 형식 번호({@link #getDataTypeByUserTypeId})는 그 형식만 읽어 목록에 더함. 목록을 읽은 뒤 만든 형식의
*   열·매개변수가 새로 고쳐도 번호(259)로 보였다(결함 556, docs/chromite/model-fixes.md "SQL Server 형식 목록에 없는 형식")
* - 2026-12-20 사용자 정의 형식 목록과 데이터베이스 트리거 목록이 설명(확장 속성 MS_Description)을 함께 읽음 (결함 580,
*   docs/chromite/mssql-schema-ddl.md "설명")
* - 2026-12-20 파일 그룹·파일 목록이 설명(MS_Description, class 20·22)을 함께 읽음({@link #getFilegroupQuery}, {@link #getDatabaseFileQuery})
*   (작업 593, docs/chromite/mssql-storage.md)
* - 2026-12-28 Chromite: Babelfish인지를 드라이버가 아니라 서버의 답으로 (작업 954, docs/chromite/sqlserver-server-kind.md)
* - 2026-12-29 다른 연결이 만든 스키마의 테이블도 결과에서 편집되게 함: 없는 이름이면 목록을 다시 읽음 (작업 1183,
*   docs/chromite/swing-grid-editing.md "다른 연결이 만든 테이블의 결과")
* - 2026-12-29 {@link #findSameColumnNames}: 데이터베이스의 collation이 같은 이름으로 보는 두 열 (작업 1282)
* - 2027-01-02 Chromite: 새로 고치면 서버에 있는지를 이름으로 확인함({@link #refreshDatabaseId}). 서버에서 지운 데이터베이스가 탐색기에 남아 열면
*   오류였다 (작업 1084, docs/chromite/navigator-refresh-dropped-object.md "스키마와 데이터베이스")
*/
public class SQLServerDatabase
    implements
        DBSCatalog,
        DBPSaveableObject,
        DBPRefreshableObject,
        DBPSystemObject,
        DBPNamedObject2,
        DBPObjectStatistics,
        DBPObjectWithLazyDescription,
        DBPStatefulObject,
        DBSCollationProvider,
        DBSColumnNameComparator {

    private static final Log log = Log.getLog(SQLServerDatabase.class);

    // uniqueidentifier and xml are deliberately not here: their data kind is STRING/CONTENT
    // but SQL Server rejects COLLATE on them
    private static final Set<String> COLLATABLE_TYPES = Set.of(
        SQLServerConstants.TYPE_CHAR,
        SQLServerConstants.TYPE_NCHAR,
        SQLServerConstants.TYPE_VARCHAR,
        SQLServerConstants.TYPE_NVARCHAR,
        SQLServerConstants.TYPE_TEXT,
        SQLServerConstants.TYPE_NTEXT,
        SQLServerConstants.TYPE_SYSNAME);

    // trailing parts of a collation name which select sensitivity options rather than the language
    private static final Set<String> COLLATION_FLAGS = Set.of(
        "CI", "CS", "AI", "AS", "KS", "WS", "BIN", "BIN2", "SC", "UTF8");

    private final SQLServerDataSource dataSource;
    private volatile long databaseId;
    private final boolean isTempDatabase;
    private boolean persisted;
    private String name;
    private String description;
    private String stateDesc;
    private DBSObjectState objectState = DBSObjectState.NORMAL;
    private String collationName;
    private volatile NavigableSet<String> supportedCollations;
    private DataTypeCache typesCache = new DataTypeCache();
    private SchemaCache schemaCache = new SchemaCache();
    private TriggerCache triggerCache = new TriggerCache();
    private final FilegroupCache filegroupCache = new FilegroupCache();
    private final LogFileCache logFileCache = new LogFileCache();

    private Long databaseTotalSize;

    SQLServerDatabase(
        @NotNull JDBCSession session,
        @NotNull SQLServerDataSource dataSource,
        @NotNull JDBCResultSet resultSet,
        @NotNull String name
    ) {
        this.dataSource = dataSource;
        this.databaseId = JDBCUtils.safeGetLong(resultSet, "database_id");
        this.name = name;
        this.isTempDatabase = name.equalsIgnoreCase(SQLServerConstants.TEMPDB_DATABASE);
        this.collationName = JDBCUtils.safeGetString(resultSet, "collation_name");
        //this.description = JDBCUtils.safeGetString(resultSet, "description");
        setStateDesc(JDBCUtils.safeGetString(resultSet, "state_desc"));

        this.persisted = true;

        if (CommonUtils.equalObjects(
            ((SQLServerExecutionContext) session.getExecutionContext()).getActiveDatabaseName(),
            this.name))
        {
            try {
                getSchemas(session.getProgressMonitor());
            } catch (DBException e) {
                log.debug("Error reading default database schemas", e);
            }
        }
    }

    public SQLServerDatabase(SQLServerDataSource dataSource) {
        this.dataSource = dataSource;
        this.databaseId = 0;
        this.persisted = false;
        this.isTempDatabase = false;
    }

    @NotNull
    @Override
    public SQLServerDataSource getDataSource() {
        return dataSource;
    }

    @NotNull
    @Override
    @Property(viewable = true, editable = true, order = 1)
    public String getName() {
        return name;
    }

    @Override
    public void setName(@NotNull String newName) {
        name = newName;
    }

    @Nullable
    @Override
    public String getDescription() {
        return description;
    }

    @Nullable
    @Override
    @Property(viewable = true, editable = true, updatable = true, length = PropertyLength.MULTILINE, order = 100)
    public String getDescription(@NotNull DBRProgressMonitor monitor) {
        if (description != null) {
            return description;
        }
        // Database-level extended properties live in the database itself, so they cannot be read
        // together with the database list and are not readable at all while the database is not online
        if (!isExtendedPropertyAddressable(DBUtils.getDefaultContext(this, false))) {
            // Left uncached - the property becomes readable once the connection switches to this database
            return "";
        }
        try (JDBCSession session = DBUtils.openUtilSession(monitor, this, "Read database description")) {
            description = JDBCUtils.queryString(
                session,
                "SELECT CAST([value] AS nvarchar(max)) FROM " + SQLServerUtils.getExtendedPropsTableName(this) +
                    " WHERE [class] = ? AND [major_id] = 0 AND [minor_id] = 0 AND [name] = ?",
                SQLServerObjectClass.DATABASE.getClassId(),
                SQLServerConstants.PROP_MS_DESCRIPTION);
        } catch (Exception e) {
            log.debug("Error reading description of database " + getName(), e);
        }
        if (description == null) {
            description = "";
        }
        return description;
    }

    /**
     * Without cross-database queries the extended properties table cannot be qualified with a catalog name,
     * so it resolves inside the database the connection currently uses - addressing it for any other database
     * would read or write that one's properties instead.
     */
    public boolean isExtendedPropertyAddressable(@Nullable DBCExecutionContext executionContext) {
        if (SQLServerUtils.supportsCrossDatabaseQueries(dataSource)) {
            return true;
        }
        return executionContext instanceof SQLServerExecutionContext context && this == context.getDefaultCatalog();
    }

    public void setDescription(String description) {
        this.description = description;
    }

    @Nullable
    @Property(viewable = true, order = 5)
    public String getState() {
        return stateDesc;
    }

    @NotNull
    @Override
    public DBSObjectState getObjectState() {
        return objectState;
    }

    @Override
    public void refreshObjectState(@NotNull DBRProgressMonitor monitor) throws DBCException {
        // Queried on the data source context, because an offline database cannot host the query itself,
        // and read the same way the database list reads it, so a server that does not expose the column
        // leaves the database unmarked here as well instead of failing the refresh
        try (JDBCSession session = DBUtils.openMetaSession(monitor, dataSource, "Read database state")) {
            try (JDBCPreparedStatement dbStat = session.prepareStatement(
                "SELECT db.* FROM sys.databases db WHERE db.database_id = ?"))
            {
                dbStat.setLong(1, databaseId);
                try (JDBCResultSet dbResult = dbStat.executeQuery()) {
                    if (dbResult.next()) {
                        setStateDesc(JDBCUtils.safeGetString(dbResult, "state_desc"));
                    }
                }
            }
        } catch (SQLException e) {
            throw new DBCException("Error reading database state", e);
        }
    }

    private void setStateDesc(@Nullable String stateDesc) {
        this.stateDesc = stateDesc;
        if (stateDesc == null || SQLServerConstants.DATABASE_STATE_ONLINE.equalsIgnoreCase(stateDesc)) {
            // A server that does not report a state leaves the database unmarked
            this.objectState = DBSObjectState.NORMAL;
        } else {
            this.objectState = new DBSObjectState(stateDesc, DBIcon.OVER_ERROR);
        }
    }

    public long getDatabaseId() {
        return databaseId;
    }

    @Override
    public DBSObject getParentObject() {
        return dataSource;
    }

    @Override
    public boolean isPersisted() {
        return this.persisted;
    }

    @Override
    public void setPersisted(boolean persisted) {
        this.persisted = persisted;
    }

    @Override
    public boolean isSystem() {
        SQLServerDatabase defaultDatabase = dataSource.getDefaultDatabase(new VoidProgressMonitor());
        return ArrayUtils.contains(SQLServerConstants.SYSTEM_DATABASES, name)
            && !CommonUtils.equalObjects(this, defaultDatabase);
    }

    public DataTypeCache getDataTypesCache() {
        return typesCache;
    }

    @Override
    public DBSObject refreshObject(@NotNull DBRProgressMonitor monitor) {
        typesCache.clearCache();
        schemaCache.clearCache();
        triggerCache.clearCache();
        filegroupCache.clearCache();
        logFileCache.clearCache();
        databaseTotalSize = null;
        description = null;
        supportedCollations = null;
        if (!refreshDatabaseId(monitor)) {
            dataSource.getDatabaseCache().removeObject(this, false);
            return null;
        }
        try {
            refreshObjectState(monitor);
        } catch (DBCException e) {
            log.debug("Error refreshing database state", e);
        }
        return this;
    }

    /**
     * Reads the database's id by its name: a database that was dropped and created again may have another one.
     *
     * @return false if the server no longer has the database. {@code sys.databases} hides databases from a login that may not
     * see them, and one that is offline from every login without ALTER ANY DATABASE: for such a login the database stays, as
     * after a failed read
     */
    private boolean refreshDatabaseId(@NotNull DBRProgressMonitor monitor) {
        if (!persisted) {
            return true;
        }
        try (JDBCSession session = DBUtils.openMetaSession(monitor, dataSource, "Read database");
             JDBCPreparedStatement dbStat = session.prepareStatement(
                 "SELECT (SELECT db.database_id FROM sys.databases db WHERE db.name = N'" + SQLServerUtils.escapeLiteral(name) + "')," +
                     " HAS_PERMS_BY_NAME(NULL, NULL, 'ALTER ANY DATABASE')");
             JDBCResultSet dbResult = dbStat.executeQuery()
        ) {
            if (dbResult.next()) {
                long id = dbResult.getLong(1);
                if (dbResult.wasNull()) {
                    return dbResult.getInt(2) != 1;
                }
                databaseId = id;
            }
        } catch (DBException | SQLException e) {
            log.debug("Can't read the row of database '" + name + "'", e);
        }
        return true;
    }

    void removeSchema(@NotNull SQLServerSchema schema) {
        schemaCache.removeObject(schema, false);
    }

    void refreshDataTypes() {
        typesCache.clearCache();
    }

    /**
     * Whether this database represents the {@code tempdb} database.
     */
    public boolean isTempDatabase() {
        return isTempDatabase;
    }

    //////////////////////////////////////////////////
    // Collations

    @Nullable
    @Override
    @Property(viewable = true, order = 20)
    public String getDefaultCollation() {
        return collationName;
    }

    /**
     * The server compares: a collation can take ß for ss and full-width letters for the others, and none looks at trailing spaces.
     * The rule of the dialect answers when the server refuses the query, so that no transfer fails because of this check. It also
     * answers inside an open transaction, which the metadata session has when the connection allows one session only: with
     * XACT_ABORT ON a refused query rolls that transaction back.
     */
    @Nullable
    @Override
    public int[] findSameColumnNames(@NotNull DBRProgressMonitor monitor, @NotNull List<String> names) throws DBException {
        if (names.size() < 2) {
            return null;
        }
        // Not FROM (VALUES …): SQL Server 2005 and the dedicated pools of Azure Synapse don't take it
        StringBuilder sql = new StringBuilder("SELECT MIN(n), MAX(n) FROM (SELECT 0 AS n, ? AS c");
        for (int i = 1; i < names.size(); i++) {
            sql.append(" UNION ALL SELECT ").append(i).append(", ?");
        }
        sql.append(") t GROUP BY c COLLATE ").append(collationName == null ? "DATABASE_DEFAULT" : collationName)
            .append(" HAVING COUNT(*) > 1");
        try (JDBCSession session = DBUtils.openMetaSession(monitor, this, "Compare column names")) {
            DBCExecutionContext context = session.getExecutionContext();
            if (QMUtils.isTransactionActive(context) || QMUtils.getTransactionState(context).isOpen()) {
                return DBStructUtils.findSameColumnNames(dataSource.getSQLDialect(), names);
            }
            try (JDBCPreparedStatement dbStat = session.prepareStatement(sql.toString())) {
                for (int i = 0; i < names.size(); i++) {
                    dbStat.setString(i + 1, names.get(i));
                }
                try (JDBCResultSet dbResult = dbStat.executeQuery()) {
                    return dbResult.next() ? new int[] {dbResult.getInt(1), dbResult.getInt(2)} : null;
                }
            }
        } catch (SQLException e) {
            if (monitor.isCanceled()) {
                throw new DBInterruptedException("Canceled while the column names were compared", e, dataSource);
            }
            if (DBExecUtils.discoverErrorType(dataSource, e) == DBPErrorAssistant.ErrorType.CONNECTION_LOST) {
                throw new DBDatabaseException(e, dataSource);
            }
            log.debug("Column names compared by the rule of the dialect: the server refused the query", e);
            return DBStructUtils.findSameColumnNames(dataSource.getSQLDialect(), names);
        }
    }

    @Override
    public boolean isCollatableType(@NotNull String typeName) {
        return COLLATABLE_TYPES.contains(typeName.toLowerCase(Locale.ENGLISH));
    }

    @Override
    public boolean isCollationSupported(@NotNull DBRProgressMonitor monitor, @NotNull String collationName) {
        NavigableSet<String> collations = getSupportedCollations(monitor);
        // an unreadable list must not reject anything
        return collations.isEmpty() || collations.contains(collationName);
    }

    @NotNull
    @Override
    public List<String> getRelatedCollations(@NotNull DBRProgressMonitor monitor, @Nullable String collationName) {
        String family = getCollationFamily(collationName);
        if (family == null) {
            return List.of();
        }
        List<String> related = new ArrayList<>();
        for (String collation : getSupportedCollations(monitor)) {
            if (collation.regionMatches(true, 0, family, 0, family.length())) {
                related.add(collation);
            }
        }
        return related;
    }

    /**
     * Names of the collations the server supports ({@code sys.fn_helpcollations()}), sorted; empty when they cannot be read.
     */
    @NotNull
    public List<String> getCollationNames(@NotNull DBRProgressMonitor monitor) {
        return List.copyOf(getSupportedCollations(monitor));
    }

    @NotNull
    private NavigableSet<String> getSupportedCollations(@NotNull DBRProgressMonitor monitor) {
        if (supportedCollations == null) {
            supportedCollations = readSupportedCollations(monitor);
        }
        return supportedCollations;
    }

    @NotNull
    private NavigableSet<String> readSupportedCollations(@NotNull DBRProgressMonitor monitor) {
        NavigableSet<String> collations = new TreeSet<>(String.CASE_INSENSITIVE_ORDER);
        try (JDBCSession session = DBUtils.openMetaSession(monitor, this, "Read supported collations")) {
            try (JDBCPreparedStatement dbStat = session.prepareStatement(
                "SELECT name FROM sys.fn_helpcollations() ORDER BY name")) {
                try (JDBCResultSet dbResult = dbStat.executeQuery()) {
                    while (dbResult.next()) {
                        String collation = JDBCUtils.safeGetString(dbResult, "name");
                        if (!CommonUtils.isEmpty(collation)) {
                            collations.add(collation);
                        }
                    }
                }
            }
        } catch (Exception e) {
            // not every SQL Server flavor exposes fn_helpcollations, e.g. Synapse.
            // an empty set means "unknown" and disables validation, refreshObject retries the read
            log.debug("Can't read supported collations", e);
        }
        return collations;
    }

    /**
     * Name prefix shared by collations which differ only in sensitivity flags,
     * e.g. Danish_Norwegian_CI_AS -> Danish_Norwegian_. Null if no flags can be stripped.
     */
    @Nullable
    private static String getCollationFamily(@Nullable String collation) {
        if (CommonUtils.isEmpty(collation)) {
            return null;
        }
        String[] parts = collation.split("_");
        int end = parts.length;
        while (end > 1 && COLLATION_FLAGS.contains(parts[end - 1].toUpperCase(Locale.ENGLISH))) {
            end--;
        }
        if (end == parts.length) {
            return null;
        }
        return String.join("_", Arrays.copyOfRange(parts, 0, end)) + "_";
    }

    //////////////////////////////////////////////////
    // Data types

    @Association
    public Collection<SQLServerDataType> getDataTypes(DBRProgressMonitor monitor) throws DBException {
        return typesCache.getAllObjects(monitor, this);
    }

    public SQLServerDataType getDataType(DBRProgressMonitor monitor, String typeName) throws DBException {
        return typesCache.getObject(monitor, this, typeName);
    }

    /**
     * The type of a column or parameter ({@code user_type_id}): a user type of this database or a system type. A user type
     * created after the type list was read is read alone and added to the list, so that a refreshed column or parameter
     * shows it. Null if the database has no such type.
     */
    @Nullable
    SQLServerDataType getDataTypeByUserTypeId(DBRProgressMonitor monitor, int typeID) throws DBException {
        try {
            typesCache.getAllObjects(monitor, this);

            SQLServerDataType dataType = typesCache.getDataType(typeID);
            if (dataType != null) {
                return dataType;
            }
        } catch (DBException e) {
            log.error("Error reading database data types", e);
        }

        SQLServerDataType dataType = dataSource.getSystemDataType(typeID);
        if (dataType != null) {
            return dataType;
        }
        dataType = typesCache.readDataType(monitor, this, typeID);
        if (dataType == null) {
            log.debug("Data type '" + typeID + "' not found in database " + getName());
        }
        return dataType;
    }

    @Override
    public String toString() {
        return getName();
    }

    @Override
    public boolean hasStatistics() {
        return databaseTotalSize != null;
    }

    @Override
    public long getStatObjectSize() {
        return databaseTotalSize == null ? 0 : databaseTotalSize;
    }

    void setDatabaseTotalSize(long databaseTotalSize) {
        this.databaseTotalSize = databaseTotalSize;
    }

    ///////////////////////////////////////////////////////
    // Caches

    private class DataTypeCache extends JDBCObjectCache<SQLServerDatabase, SQLServerDataType> {

        private final LongKeyMap<SQLServerDataType> dataTypeMap = new LongKeyMap<>();
        
        @NotNull
        @Override
        protected JDBCStatement prepareObjectsStatement(@NotNull JDBCSession session, @NotNull SQLServerDatabase database) throws SQLException {
            return session.prepareStatement(getTypesQuery(database));
        }

        /**
         * The user types of the database. Both forms name the types view {@code ss}, so that {@link #readDataType} can add
         * its condition.
         */
        @NotNull
        private String getTypesQuery(@NotNull SQLServerDatabase database) {
            String statement;
            if (database.getDataSource().isSynapseDatabase()) {
                // sys.table_types is supported only for SQL Server and Azure SQL Database, not for Azure Synapse.
                statement = "SELECT * FROM " + SQLServerUtils.getSystemTableName(database, "types") + " ss WHERE ss.is_user_defined = 1";
            } else {
                // The schema name of each type (SQLServerDataType.getFullyQualifiedName), from this database's catalog, and its
                // description (the MS_Description extended property of the type, as tables and routines read theirs)
                statement = "SELECT ss.*, tt.type_table_object_id,tto.schema_id as type_table_schema_id, sch.name as schema_name, ep.value as description\n" +
                    "FROM " + SQLServerUtils.getSystemTableName(database, "types") + " ss\n" +
                    "LEFT JOIN " + SQLServerUtils.getSystemTableName(database, "table_types") + " tt ON " +
                        "ss.name = tt.name AND ss.user_type_id = tt.user_type_id\n" +
                    "LEFT OUTER JOIN " + SQLServerUtils.getSystemTableName(database, "objects") + " tto ON " +
                        "tto.object_id = tt.type_table_object_id\n" +
                    "LEFT OUTER JOIN " + SQLServerUtils.getSystemTableName(database, "schemas") + " sch ON " +
                        "sch.schema_id = ss.schema_id\n" +
                    "LEFT OUTER JOIN " + SQLServerUtils.getExtendedPropsTableName(database) + " ep ON " +
                        "ep.class = " + SQLServerObjectClass.TYPE.getClassId() + " AND ep.major_id = ss.user_type_id AND ep.minor_id = 0 AND " +
                        "ep.name = '" + SQLServerConstants.PROP_MS_DESCRIPTION + "'\n" +
                    "WHERE ss.is_user_defined = 1";
            }
            return statement;
        }

        /**
         * Reads one user type, created after the list was read, and adds it to the list. Null if the database has none of
         * this id.
         */
        @Nullable
        SQLServerDataType readDataType(@NotNull DBRProgressMonitor monitor, @NotNull SQLServerDatabase database, int userTypeId) throws DBException {
            SQLServerDataType dataType = null;
            try (JDBCSession session = DBUtils.openMetaSession(monitor, database, "Read data type " + userTypeId);
                 JDBCPreparedStatement dbStat = session.prepareStatement(getTypesQuery(database) + " AND ss.user_type_id = ?")) {
                dbStat.setInt(1, userTypeId);
                try (JDBCResultSet dbResult = dbStat.executeQuery()) {
                    if (dbResult.next()) {
                        dataType = new SQLServerDataType(database, dbResult);
                    }
                }
            } catch (SQLException e) {
                throw new DBDatabaseException(e, database.getDataSource());
            }
            if (dataType != null) {
                cacheObject(dataType);
            }
            return dataType;
        }

        @Override
        protected SQLServerDataType fetchObject(@NotNull JDBCSession session, @NotNull SQLServerDatabase database, @NotNull JDBCResultSet resultSet) {
            return new SQLServerDataType(database, resultSet);
        }

        SQLServerDataType getDataType(long typeID) {
            return dataTypeMap.get(typeID);
        }

        @Override
        public void clearCache() {
            super.clearCache();
            dataTypeMap.clear();
        }

        @Override
        public void removeObject(@NotNull SQLServerDataType object, boolean resetFullCache) {
            super.removeObject(object, resetFullCache);
            dataTypeMap.remove(object.getObjectId());
        }

        @Override
        public void cacheObject(@NotNull SQLServerDataType object) {
            super.cacheObject(object);
            dataTypeMap.put(object.getObjectId(), object);
        }

        @Override
        public void setCache(@NotNull List<SQLServerDataType> cache) {
            super.setCache(cache);
            for (SQLServerDataType dt : cache) {
                dataTypeMap.put(dt.getObjectId(), dt);
            }
        }

    }

    //////////////////////////////////////////////////
    // Schemas

    @Association
    public Collection<SQLServerSchema> getSchemas(DBRProgressMonitor monitor) throws DBException {
        return getChildren(monitor);
    }

    public SQLServerSchema getSchema(DBRProgressMonitor monitor, long schemaId) throws DBException {
        for (SQLServerSchema schema : getSchemas(monitor)) {
            if (schema.getObjectId() == schemaId) {
                return schema;
            }
        }
        if (!monitor.isCanceled()) {
            log.debug("Schema '" + schemaId + "' not found");
        }
        return null;
    }

    public SQLServerSchema getSchema(DBRProgressMonitor monitor, String name) throws DBException {
        return schemaCache.getObject(monitor, this, name);
    }

    public SQLServerSchema getSchema(String name) {
        return schemaCache.getCachedObject(name);
    }

    /**
     * True when the schema list is read: {@link #getSchema(DBRProgressMonitor, String)} then answers from memory.
     */
    boolean isSchemaListLoaded() {
        return schemaCache.isFullyCached();
    }

    public SQLServerSchema getSysSchema(DBRProgressMonitor monitor) throws DBException {
        for (SQLServerSchema schema : getSchemas(monitor)) {
            if (schema.getName().equalsIgnoreCase("sys")) {
                return schema;
            }
        }
        if (!monitor.isCanceled()) {
            log.debug("System schema not found");
        }
        return null;
    }

    @Nullable
    @Override
    public Collection<SQLServerSchema> getChildren(@NotNull DBRProgressMonitor monitor) throws DBException {
        try {
            return schemaCache.getAllObjects(monitor, this);
        } catch (DBSQLException exception) {
            throw SQLServerUtils.mapException(exception);
        }
    }

    @Override
    public DBSObject getChild(@NotNull DBRProgressMonitor monitor, @NotNull String childName) throws DBException {
        return schemaCache.getObject(monitor, this, childName);
    }

    @NotNull
    @Override
    public Class<? extends DBSObject> getPrimaryChildType(@Nullable DBRProgressMonitor monitor) {
        return SQLServerSchema.class;
    }

    @Override
    public void cacheStructure(@NotNull DBRProgressMonitor monitor, int scope) throws DBException {
        schemaCache.getAllObjects(monitor, this);
    }

    static class SchemaCache extends JDBCObjectCache<SQLServerDatabase, SQLServerSchema> {
        SchemaCache() {
            setListOrderComparator(DBUtils.nameComparatorIgnoreCase());
        }

        @Override
        protected boolean isReadAgainForMissingObject() {
            return true;
        }

        @NotNull
        @Override
        protected JDBCStatement prepareObjectsStatement(@NotNull JDBCSession session, @NotNull SQLServerDatabase owner) throws SQLException {
            SQLServerDataSource dataSource = owner.getDataSource();
            boolean showAllSchemas = SQLServerUtils.isShowAllSchemas(dataSource);

            String sysSchema = SQLServerUtils.getSystemSchemaFQN(dataSource, owner.getName(), SQLServerConstants.SQL_SERVER_SYSTEM_SCHEMA);
            StringBuilder sql = new StringBuilder();
            sql.append("SELECT ");
            if (!showAllSchemas) {
                sql.append("DISTINCT ");
            }
            sql.append("s.*,ep.value as description FROM ");
            if (dataSource.isBabelfish()) {
                sql.append("(SELECT CAST(ext.orig_name AS sysname) AS name, base.oid AS schema_id, base.nspowner AS principal_id FROM pg_namespace base JOIN babelfish_namespace_ext ext ON base.nspname = ext.nspname JOIN babelfish_sysdatabases dbs ON dbs.dbid = ext.dbid WHERE dbs.name = '" + SQLUtils.escapeString(dataSource, owner.getName()) + "') AS s");
            }
            else {
                sql.append(sysSchema).append(".schemas s");
            }
            sql.append("\nLEFT OUTER JOIN ").append(SQLServerUtils.getExtendedPropsTableName(owner)).append(" ep ON ep.class=").append(SQLServerObjectClass.SCHEMA.getClassId())
                .append(" AND ep.major_id=s.schema_id AND ep.minor_id=0 AND ep.name='").append(SQLServerConstants.PROP_MS_DESCRIPTION).append("'");
            if (!showAllSchemas) {
                sql.append("\nINNER JOIN ").append(sysSchema).append(".");
                if (dataSource.isServerVersionAtLeast(SQLServerConstants.SQL_SERVER_2008_VERSION_MAJOR, 0)) {
                    sql.append("all_objects o ").append("ON s.schema_id=o.schema_id");
                } else {
                    sql.append("sysobjects o ").append("ON s.schema_id=o.uid");
                }
            }
            final DBSObjectFilter schemaFilters = dataSource.getContainer().getObjectFilter(SQLServerSchema.class, owner, false);
            if (schemaFilters != null && schemaFilters.isEnabled()) {
                sql.append("\n");
                JDBCUtils.appendFilterClause(sql, schemaFilters, "s.name", true, owner.getDataSource());
            }

            JDBCPreparedStatement dbStat = session.prepareStatement(sql.toString());
            if (schemaFilters != null) {
                JDBCUtils.setFilterParameters(dbStat, 1, schemaFilters);
            }

            return dbStat;
        }

        @Override
        protected SQLServerSchema fetchObject(@NotNull JDBCSession session, @NotNull SQLServerDatabase owner, @NotNull JDBCResultSet resultSet) {
            return new SQLServerSchema(owner, resultSet);
        }

    }

    //////////////////////////////////////////////////
    // Triggers

    @Association
    public Collection<SQLServerDatabaseTrigger> getTriggers(DBRProgressMonitor monitor) throws DBException {
        try {
            return triggerCache.getAllObjects(monitor, this);
        } catch (DBSQLException exception) {
            throw SQLServerUtils.mapException(exception);
        }
    }

    TriggerCache getTriggerCache() {
        return triggerCache;
    }

    class TriggerCache extends JDBCObjectLookupCache<SQLServerDatabase, SQLServerDatabaseTrigger> {

        @NotNull
        @Override
        public JDBCStatement prepareLookupStatement(@NotNull JDBCSession session, @NotNull SQLServerDatabase database, @Nullable SQLServerDatabaseTrigger object, @Nullable String objectName) throws SQLException {
            StringBuilder sql = new StringBuilder(500);
            // The description (the MS_Description extended property, as tables and routines read theirs)
            sql.append(
                "SELECT t.*,ep.value as description FROM \n")
                .append(SQLServerUtils.getSystemTableName(database, "triggers")).append(" t")
                .append("\nLEFT OUTER JOIN ").append(SQLServerUtils.getExtendedPropsTableName(database))
                .append(" ep ON ep.class=").append(SQLServerObjectClass.OBJECT_OR_COLUMN.getClassId())
                .append(" AND ep.major_id=t.object_id AND ep.minor_id=0 AND ep.name='").append(SQLServerConstants.PROP_MS_DESCRIPTION).append("'");
            sql.append("\nWHERE t.parent_id=0");
            if (object != null || objectName != null) {
                sql.append(" AND t.name=?");
            }
            sql.append("\nORDER BY t.name");

            JDBCPreparedStatement dbStat = session.prepareStatement(sql.toString());
            if (object != null || objectName != null) {
                dbStat.setString(1, object != null ? object.getName() : objectName);
            }
            return dbStat;
        }

        @Override
        protected SQLServerDatabaseTrigger fetchObject(@NotNull JDBCSession session, @NotNull SQLServerDatabase database, @NotNull JDBCResultSet resultSet) {
            return new SQLServerDatabaseTrigger(database, resultSet);
        }

    }

    //////////////////////////////////////////////////
    // Storage: filegroups and log files (Chromite, docs/chromite/mssql-storage.md)

    // database_id of master, tempdb, model and msdb (fixed by the server)
    private static final long MAX_SYSTEM_DATABASE_ID = 4;

    @Association
    @NotNull
    public Collection<SQLServerFilegroup> getFilegroups(@NotNull DBRProgressMonitor monitor) throws DBException {
        return filegroupCache.getAllObjects(monitor, this);
    }

    @NotNull
    public FilegroupCache getFilegroupCache() {
        return filegroupCache;
    }

    @Association
    @NotNull
    public Collection<SQLServerDatabaseFile> getLogFiles(@NotNull DBRProgressMonitor monitor) throws DBException {
        return logFileCache.getAllObjects(monitor, this);
    }

    @NotNull
    public LogFileCache getLogFileCache() {
        return logFileCache;
    }

    /**
     * Whether Object Explorer offers storage commands (filegroups, files) for this database: a user database (not master,
     * tempdb, model, msdb: tempdb file changes take effect only at the next start and the others belong to the server),
     * online, on a server whose files users manage ({@link SQLServerDataSource#supportsDatabaseFiles}).
     */
    public boolean supportsStorageChanges() {
        return persisted && databaseId > MAX_SYSTEM_DATABASE_ID && dataSource.supportsDatabaseFiles()
            && (stateDesc == null || SQLServerConstants.DATABASE_STATE_ONLINE.equalsIgnoreCase(stateDesc));
    }

    /**
     * The server's default folder for new data or log files ({@code SERVERPROPERTY('InstanceDefaultDataPath' |
     * 'InstanceDefaultLogPath')}, with its trailing separator); empty if the server does not tell (before SQL Server 2012).
     */
    @NotNull
    public String readDefaultFileFolder(@NotNull DBRProgressMonitor monitor, boolean log) throws DBException {
        try (JDBCSession session = DBUtils.openMetaSession(monitor, this, "Read default file folder")) { //$NON-NLS-1$
            String folder = JDBCUtils.queryString(session, log
                ? "SELECT CAST(SERVERPROPERTY('InstanceDefaultLogPath') AS nvarchar(260))" //$NON-NLS-1$
                : "SELECT CAST(SERVERPROPERTY('InstanceDefaultDataPath') AS nvarchar(260))"); //$NON-NLS-1$
            return CommonUtils.notEmpty(folder);
        } catch (SQLException e) {
            throw new DBDatabaseException("Can't read the default file folder", e, dataSource);
        }
    }

    /**
     * The filegroup rows of the database with their file counts (a filegroup without files cannot become the default or
     * read-only) and descriptions.
     */
    @NotNull
    static String getFilegroupQuery(@NotNull SQLServerDatabase database) {
        return "SELECT fg.name, fg.data_space_id, fg.type, fg.type_desc, fg.is_default, fg.is_read_only, " //$NON-NLS-1$
            + "(SELECT COUNT(*) FROM " + SQLServerUtils.getSystemTableName(database, "database_files") //$NON-NLS-1$ //$NON-NLS-2$
            + " f WHERE f.data_space_id = fg.data_space_id) AS file_count, " //$NON-NLS-1$
            + getStorageDescriptionColumn(database, SQLServerObjectClass.DATASPACE, "fg.data_space_id") + " FROM " //$NON-NLS-1$ //$NON-NLS-2$
            + SQLServerUtils.getSystemTableName(database, "filegroups") + " fg"; //$NON-NLS-1$ //$NON-NLS-2$
    }

    /**
     * The file rows of the database ({@code f.*}) with their descriptions; conditions are added with unqualified column names.
     */
    @NotNull
    static String getDatabaseFileQuery(@NotNull SQLServerDatabase database) {
        return "SELECT f.*, " + getStorageDescriptionColumn(database, SQLServerObjectClass.DATABASE_FILE, "f.file_id") //$NON-NLS-1$
            + " FROM " + SQLServerUtils.getSystemTableName(database, "database_files") + " f"; //$NON-NLS-1$ //$NON-NLS-2$ //$NON-NLS-3$
    }

    /**
     * The {@code description} column of a filegroup or file query: the {@code MS_Description} extended property of the
     * filegroup (class 20, the data space) or the data file (class 22; a log file can't have one). A subquery, so that the
     * conditions added to the query keep their unqualified names.
     */
    @NotNull
    private static String getStorageDescriptionColumn(@NotNull SQLServerDatabase database, @NotNull SQLServerObjectClass objectClass, @NotNull String majorId) {
        return "(SELECT ep.value FROM " + SQLServerUtils.getExtendedPropsTableName(database) + " ep WHERE ep.class = " //$NON-NLS-1$ //$NON-NLS-2$
            + objectClass.getClassId() + " AND ep.major_id = " + majorId + " AND ep.minor_id = 0 AND ep.name = '" //$NON-NLS-1$ //$NON-NLS-2$
            + SQLServerConstants.PROP_MS_DESCRIPTION + "') AS description"; //$NON-NLS-1$
    }

    /**
     * Reads the rows of the cached filegroups again in place (a new default filegroup also changes the old one) and tells
     * the navigator about the other filegroups that changed.
     *
     * @return false if the target filegroup no longer exists
     */
    boolean reloadFilegroups(@NotNull JDBCSession session, @NotNull SQLServerFilegroup target) throws SQLException {
        boolean found = false;
        try (JDBCPreparedStatement dbStat = session.prepareStatement(getFilegroupQuery(this));
             JDBCResultSet dbResult = dbStat.executeQuery()) {
            while (dbResult.next()) {
                int dataSpaceId = JDBCUtils.safeGetInt(dbResult, "data_space_id");
                for (SQLServerFilegroup filegroup : filegroupCache.getCachedObjects()) {
                    if (filegroup.getDataSpaceId() != dataSpaceId) {
                        continue;
                    }
                    boolean wasDefault = filegroup.isDefault();
                    boolean wasReadOnly = filegroup.isReadOnly();
                    filegroup.loadRow(dbResult);
                    if (filegroup == target) {
                        found = true;
                    } else if (wasDefault != filegroup.isDefault() || wasReadOnly != filegroup.isReadOnly()) {
                        DBUtils.fireObjectUpdate(filegroup);
                    }
                }
            }
        }
        return found;
    }

    public class FilegroupCache extends JDBCObjectCache<SQLServerDatabase, SQLServerFilegroup> {
        @NotNull
        @Override
        protected JDBCStatement prepareObjectsStatement(@NotNull JDBCSession session, @NotNull SQLServerDatabase database) throws SQLException {
            return session.prepareStatement(getFilegroupQuery(database) + " ORDER BY fg.data_space_id"); //$NON-NLS-1$
        }

        @Override
        protected SQLServerFilegroup fetchObject(@NotNull JDBCSession session, @NotNull SQLServerDatabase database, @NotNull JDBCResultSet resultSet) {
            return new SQLServerFilegroup(database, resultSet);
        }
    }

    public class LogFileCache extends JDBCObjectCache<SQLServerDatabase, SQLServerDatabaseFile> {
        @NotNull
        @Override
        protected JDBCStatement prepareObjectsStatement(@NotNull JDBCSession session, @NotNull SQLServerDatabase database) throws SQLException {
            JDBCPreparedStatement dbStat = session.prepareStatement(getDatabaseFileQuery(database) + " WHERE type = ? ORDER BY file_id"); //$NON-NLS-1$
            dbStat.setInt(1, SQLServerDatabaseFile.TYPE_LOG);
            return dbStat;
        }

        @Override
        protected SQLServerDatabaseFile fetchObject(@NotNull JDBCSession session, @NotNull SQLServerDatabase database, @NotNull JDBCResultSet resultSet) {
            return new SQLServerDatabaseFile(database, database, resultSet);
        }
    }

}
