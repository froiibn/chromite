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
package com.seizia.chromite.ext.mysql.model;

import org.jkiss.code.NotNull;
import org.jkiss.code.Nullable;
import com.seizia.chromite.DBDatabaseException;
import org.jkiss.dbeaver.DBException;
import com.seizia.chromite.ModelPreferences;
import com.seizia.chromite.Log;
import com.seizia.chromite.ext.mysql.MySQLConstants;
import com.seizia.chromite.model.*;
import com.seizia.chromite.model.exec.DBCException;
import com.seizia.chromite.model.exec.jdbc.JDBCPreparedStatement;
import com.seizia.chromite.model.exec.jdbc.JDBCResultSet;
import com.seizia.chromite.model.exec.jdbc.JDBCSession;
import com.seizia.chromite.model.exec.jdbc.JDBCStatement;
import com.seizia.chromite.model.impl.jdbc.JDBCConstants;
import com.seizia.chromite.model.impl.jdbc.JDBCUtils;
import com.seizia.chromite.model.impl.jdbc.cache.JDBCCompositeCache;
import com.seizia.chromite.model.impl.jdbc.cache.JDBCObjectCache;
import com.seizia.chromite.model.impl.jdbc.cache.JDBCObjectLookupCache;
import com.seizia.chromite.model.impl.jdbc.cache.JDBCStructLookupCache;
import com.seizia.chromite.model.meta.*;
import com.seizia.chromite.model.runtime.DBRProgressMonitor;
import com.seizia.chromite.model.runtime.MissingObjectReadMonitor;
import com.seizia.chromite.model.sql.SQLUtils;
import com.seizia.chromite.model.struct.DBSEntity;
import com.seizia.chromite.model.struct.DBSEntityConstraintType;
import com.seizia.chromite.model.struct.DBSObject;
import com.seizia.chromite.model.struct.DBSObjectFilter;
import com.seizia.chromite.model.struct.rdb.DBSCatalog;
import com.seizia.chromite.model.struct.rdb.DBSIndexType;
import com.seizia.chromite.model.struct.rdb.DBSProcedureContainer;
import com.seizia.chromite.model.struct.rdb.DBSProcedureParameterKind;
import org.jkiss.utils.ByteNumberFormat;
import org.jkiss.utils.CommonUtils;

import java.sql.DatabaseMetaData;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.*;
import java.util.concurrent.ConcurrentHashMap;

/**
 * MySQLCatalog
 *
 * 변경 이력:
 * - 2026-11-07 refreshObject가 패키지 캐시(MariaDB 패키지)도 비움: 데이터베이스나 Packages 폴더를 새로 고쳐도 밖에서 만들거나
 *   지운 패키지가 보이지 않던 문제 (docs/chromite/model-fixes.md)
 * - 2026-12-15 {@link #getPackageCache}: MariaDB 패키지의 객체 관리자(Modify, 삭제)가 지운 패키지를 캐시에서 뺀다
 *   (앱 변경 396, docs/chromite/swing-source-editor.md "MariaDB 패키지")
 * - 2026-12-20 {@link #getObjectDefinitionText}: 서버가 정의를 주지 않으면(행 없음) 주석 글을 정의로 두지 않고 오류를 올림. 그 글은 새로 고치기
 *   전까지 DDL로 남았다 (결함 535, docs/chromite/table-ddl-read-errors.md "MySQL·MariaDB 개체의 정의")
 * - 2026-12-27 CHECK 제약을 읽는 문장을 드라이버가 아니라 서버로 정함 (작업 824, docs/chromite/mysql-server-kind.md)
 * - 2026-12-27 문자 집합만 바꾸면 정렬 규칙은 새 문자 집합의 기본값({@link AdditionalInfo#getDefaultCollation}). 전의 정렬 규칙을 함께
 *   보내 서버가 거절했다 (작업 870, docs/chromite/model-fixes.md "MySQL·MariaDB 데이터베이스의 문자 집합만 바꾸기")
 * - 2026-12-28 {@link TableCache}: 테이블 하나를 이름으로 찾을 때 이름을 그대로 견줌. 이름을 {@code LIKE}의 패턴으로 보내 역슬래시가 든 테이블을
 *   새로 고치면 없어진 것으로 보였다 (작업 1117, docs/chromite/model-fixes.md "MySQL·MariaDB의 패턴으로 읽히는 테이블 이름")
 * - 2026-12-29 외래 키가 가리키는데 목록에 없는 테이블을 서버에서 읽음({@link TableCache#readReferencedTable}). 다른 데이터베이스의 새 테이블을 가리키는 키가 참조
 *   테이블 없이 남아 Schema Compare가 대상의 키를 지웠다 (작업 1146, docs/chromite/schema-compare.md "다른 스키마의 테이블을 가리키는 외래 키")
 * - 2026-12-28 {@link TableCache}: 목록과 함께 테이블마다 만든 시각({@code CREATE_TIME})을 읽음. 객체 번호가 없어, 이름을 넘겨받은 다른 테이블을
 *   삭제할 수 있었다 (작업 1112, docs/chromite/swing-explorer-object-actions.md "바꿀 테이블을 서버에 묻기")
 * - 2026-12-29 {@link #cacheTablesAdditionalInfo}: 테이블의 상태를 읽고 데이터베이스의 정보까지 읽은 것으로 표시하지 않음. 그 뒤로 데이터베이스의 문자 집합과
 *   정렬 규칙이 빈 칸으로 보였다 (작업 1179, docs/chromite/model-fixes.md "MySQL·MariaDB 데이터베이스의 문자 집합이 비는 문제")
 * - 2026-12-29 {@link #refreshObject}: 새로 고치면 문자 집합과 정렬 규칙도 다시 읽음. 밖에서 바꾼 뒤에도 앱이 만드는 테이블이 전의 문자 집합을 가졌다
 *   (작업 1201, docs/chromite/model-fixes.md "MySQL·MariaDB 데이터베이스를 새로 고칠 때의 문자 집합")
 * - 2026-12-29 모델에 없는 열을 쓰는 키와 인덱스를 테이블에 적음 (작업 1083, docs/chromite/unread-table-parts.md)
 * - 2026-12-29 Chromite: CHECK의 조회가 ENFORCED와 LEVEL도 받음({@link MySQLTableConstraint#getCheckState}) (작업 1154,
 *   docs/chromite/schema-compare.md "CHECK 제약 조건")
 * - 2026-12-30 Chromite: 새로 고치면 로그인의 권한도 다시 읽음({@link MySQLLoginGrants}) (작업 1370, docs/chromite/unread-table-parts.md
 *   "권한으로 가려진 열과 CHECK")
 * - 2027-01-02 Chromite: 새로 고치면 서버에 있는지 확인함({@link #isDropped}). 서버에서 지운 데이터베이스가 탐색기에 남아 열면 오류였다 (작업 1084,
 *   docs/chromite/navigator-refresh-dropped-object.md "스키마와 데이터베이스")
 */
public class MySQLCatalog implements
    DBSCatalog, DBPSaveableObject, DBPRefreshableObject, DBPSystemObject,
    DBSProcedureContainer, DBPObjectStatisticsCollector, DBPObjectStatistics,
    DBPScriptObject, DBPScriptObjectExt2
{
    private static final Log log = Log.getLog(MySQLCatalog.class);

    private final TableCache tableCache = new TableCache() {
        protected void detectCaseSensitivity(DBSObject object) {
            this.setCaseSensitive(!getDataSource().getSQLDialect().useCaseInsensitiveNameLookup());
        }
    };
    private final ProceduresCache proceduresCache = new ProceduresCache();
    private final PackageCache packageCache = new PackageCache();
    final TriggerCache triggerCache = new TriggerCache();
    final UniqueKeyCache uniqueKeyCache = new UniqueKeyCache(tableCache);
    final CheckConstraintCache checkConstraintCache = new CheckConstraintCache(tableCache);
    final IndexCache indexCache = new IndexCache(tableCache);
    private final EventCache eventCache = new EventCache();
    private final SequenceCache sequenceCache = new SequenceCache();

    private final MySQLDataSource dataSource;
    private String name;
    private Long databaseSize;
    private boolean persisted;
    private volatile boolean hasStatistics;
    private long dbSize;

    private transient String databaseDDL;
    
    protected final AdditionalInfo additionalInfo = new AdditionalInfo();
    private boolean tableAdditionalInfoCached;


    public static class AdditionalInfo {
        private volatile boolean loaded = false;
        private MySQLCharset defaultCharset;
        private MySQLCollation defaultCollation;
        private String sqlPath;

        @Property(viewable = true, editable = true, updatable = true, listProvider = CharsetListProvider.class, order = 2)
        public MySQLCharset getDefaultCharset()
        {
            return defaultCharset;
        }

        public void setDefaultCharset(MySQLCharset defaultCharset)
        {
            this.defaultCharset = defaultCharset;
        }

        /**
         * The collation, or the default one of the character set if that was changed and the collation belongs to another.
         * It is not replaced when the character set is set: undoing that change (Cancel in the script preview) must give
         * the database its own collation back.
         */
        @Property(viewable = true, editable = true, updatable = true, listProvider = CollationListProvider.class, order = 3)
        public MySQLCollation getDefaultCollation()
        {
            if (defaultCharset != null && defaultCollation != null
                && !defaultCollation.getCharset().getName().equals(defaultCharset.getName())) {
                return defaultCharset.getDefaultCollation();
            }
            return defaultCollation;
        }

        public void setDefaultCollation(MySQLCollation defaultCollation)
        {
            this.defaultCollation = defaultCollation;
        }

        @Property(viewable = true, order = 4)
        public String getSqlPath()
        {
            return sqlPath;
        }

        void setSqlPath(String sqlPath)
        {
            this.sqlPath = sqlPath;
        }

    }

    public static class AdditionalInfoValidator implements IPropertyCacheValidator<MySQLCatalog> {
        @Override
        public boolean isPropertyCached(@NotNull MySQLCatalog object, @NotNull Object propertyId)
        {
            return object.additionalInfo.loaded;
        }
    }

    @PropertyGroup()
    @LazyProperty(cacheValidator = AdditionalInfoValidator.class)
    public AdditionalInfo getAdditionalInfo(DBRProgressMonitor monitor) throws DBCException {
        synchronized (additionalInfo) {
            if (!additionalInfo.loaded) {
                loadAdditionalInfo(monitor);
            }
            return additionalInfo;
        }
    }

    // for internal use only
    public AdditionalInfo getAdditionalInfo() {
        return additionalInfo;
    }

    /**
     * Read right away: marked as not read, a failed read would leave the database without the values it had.
     */
    private void refreshAdditionalInfo(@NotNull DBRProgressMonitor monitor) {
        synchronized (additionalInfo) {
            if (additionalInfo.loaded) {
                try {
                    loadAdditionalInfo(monitor);
                } catch (DBCException e) {
                    log.debug("Error refreshing the database properties", e);
                }
            }
        }
    }

    protected void loadAdditionalInfo(DBRProgressMonitor monitor) throws DBCException
    {
        if (!isPersisted()) {
            additionalInfo.loaded = true;
            return;
        }
        MySQLDataSource dataSource = getDataSource();
        if (!getDataSource().supportsInformationSchema()) {
            additionalInfo.loaded = false;
            return;
        }
        try (JDBCSession session = DBUtils.openMetaSession(monitor, this, "Load table status")) {
            try (JDBCPreparedStatement dbStat = session.prepareStatement(
                "SELECT * FROM " + MySQLConstants.INFO_SCHEMA_NAME + ".SCHEMATA WHERE SCHEMA_NAME=?")) {
                dbStat.setString(1, getName());
                try (JDBCResultSet dbResult = dbStat.executeQuery()) {
                    if (dbResult.next()) {
                        additionalInfo.defaultCharset = dataSource.getCharset(JDBCUtils.safeGetString(dbResult, MySQLConstants.COL_DEFAULT_CHARACTER_SET_NAME));
                        additionalInfo.defaultCollation = dataSource.getCollation(JDBCUtils.safeGetString(dbResult, MySQLConstants.COL_DEFAULT_COLLATION_NAME));
                        additionalInfo.sqlPath = JDBCUtils.safeGetString(dbResult, MySQLConstants.COL_SQL_PATH);
                    }
                    additionalInfo.loaded = true;
                }
            } catch (SQLException e) {
                throw new DBCException(e, session.getExecutionContext());
            }
        }
    }

    public MySQLCatalog(MySQLDataSource dataSource, ResultSet dbResult)
    {
        tableCache.setCaseSensitive(false);
        this.dataSource = dataSource;
        if (dbResult != null) {
            this.name = JDBCUtils.safeGetString(dbResult, 1);
            persisted = true;
        } else {
            this.additionalInfo.loaded = true;
            this.additionalInfo.defaultCharset = dataSource.getCharset("utf8");
            this.additionalInfo.defaultCollation = dataSource.getCollation("utf8_general_ci");
            this.additionalInfo.sqlPath = "";
            persisted = false;
        }
    }

    @Override
    public boolean hasStatistics() {
        return true;
    }

    @Override
    public long getStatObjectSize() {
        return dbSize;
    }

    void setDatabaseSize(long dbSize) {
        this.dbSize = dbSize;
    }

    @Override
    public DBSObject getParentObject()
    {
        return dataSource.getContainer();
    }

    @NotNull
    @Override
    public MySQLDataSource getDataSource()
    {
        return dataSource;
    }

    @NotNull
    @Override
    @Property(viewable = true, editable = true, order = 1)
    public String getName()
    {
        return name;
    }

    public void setName(String name)
    {
        this.name = name;
    }

    @Override
    public boolean isPersisted()
    {
        return persisted;
    }

    @Override
    public void setPersisted(boolean persisted)
    {
        this.persisted = persisted;
    }

    @Nullable
    @Override
    public String getDescription()
    {
        return null;
    }

    @Property(viewable = true, order = 20, formatter = ByteNumberFormat.class)
    public Long getDatabaseSize(DBRProgressMonitor monitor) throws DBException {
        if (databaseSize == null && getDataSource().supportsInformationSchema()) {
            try (JDBCSession session = DBUtils.openUtilSession(monitor, this, "Read database size")) {
                try (JDBCPreparedStatement dbStat = session.prepareStatement(
                    "SELECT SUM((DATA_LENGTH+INDEX_LENGTH))\n" +
                    "FROM INFORMATION_SCHEMA.TABLES \n" +
                    "WHERE TABLE_SCHEMA=?"))
                {
                    dbStat.setString(1, getName());
                    try (JDBCResultSet dbResult = dbStat.executeQuery()) {
                        if (dbResult.next()) {
                            databaseSize = dbResult.getLong(1);
                        } else {
                            databaseSize = 0L;
                        }
                    }
                }
            } catch (SQLException e) {
                throw new DBDatabaseException(e, getDataSource());
            }
        }
        return databaseSize;
    }

    public TableCache getTableCache()
    {
        return tableCache;
    }

    public ProceduresCache getProceduresCache()
    {
        return proceduresCache;
    }

    public TriggerCache getTriggerCache()
    {
        return triggerCache;
    }

    public UniqueKeyCache getUniqueKeyCache()
    {
        return uniqueKeyCache;
    }

    public CheckConstraintCache getCheckConstraintCache()
    {
        return checkConstraintCache;
    }

    public IndexCache getIndexCache()
    {
        return indexCache;
    }

    public EventCache getEventCache() {
        return eventCache;
    }

    public SequenceCache getSequenceCache() {
        return sequenceCache;
    }

    public JDBCObjectLookupCache<MySQLCatalog, MySQLPackage> getPackageCache() {
        return packageCache;
    }

    @Association
    public Collection<MySQLTableIndex> getIndexes(DBRProgressMonitor monitor) throws DBException {
        return getDataSource().supportsInformationSchema() ?
                indexCache.getObjects(monitor, this, null) :
                Collections.emptyList();
    }

    @Association
    public Collection<MySQLTable> getTables(DBRProgressMonitor monitor) throws DBException {
        List<MySQLTable> tables = getTableCache().getTypedObjects(monitor, this, MySQLTable.class);
        if (getDataSource().readKeysWithColumns()) {
            // Read constraints with columns
            uniqueKeyCache.getAllObjects(monitor, this);
        }
        return tables;
    }

    public MySQLTable getTable(DBRProgressMonitor monitor, String name)
        throws DBException
    {
        return getTableCache().getObject(monitor, this, name, MySQLTable.class);
    }

    @Association
    public Collection<MySQLView> getViews(DBRProgressMonitor monitor)
        throws DBException
    {
        return getTableCache().getTypedObjects(monitor, this, MySQLView.class);
    }

    @Override
    @Association
    public Collection<MySQLProcedure> getProcedures(DBRProgressMonitor monitor) throws DBException {
        return getDataSource().supportsInformationSchema() ?
                getProceduresCache().getAllObjects(monitor, this) :
                Collections.emptyList();
    }

    @Override
    public MySQLProcedure getProcedure(DBRProgressMonitor monitor, String procName)
        throws DBException
    {
        return getProceduresCache().getObject(monitor, this, procName);
    }

    @Association
    public Collection<MySQLPackage> getPackages(DBRProgressMonitor monitor)
        throws DBException
    {
        return monitor == null ? packageCache.getCachedObjects() : packageCache.getAllObjects(monitor, this);
    }

    @Association
    public Collection<MySQLTrigger> getTriggers(DBRProgressMonitor monitor) throws DBException {
        return getDataSource().supportsInformationSchema() ?
            (monitor == null ? triggerCache.getCachedObjects() : triggerCache.getAllObjects(monitor, this)) :
                Collections.emptyList();
    }

    public MySQLTrigger getTrigger(DBRProgressMonitor monitor, String name)
        throws DBException
    {
        return triggerCache.getObject(monitor, this, name);
    }

    @Association
    public Collection<MySQLEvent> getEvents(DBRProgressMonitor monitor) throws DBException {
        return getDataSource().supportsInformationSchema() ?
            (monitor == null ? eventCache.getCachedObjects() : eventCache.getAllObjects(monitor, this)) :
                Collections.emptyList();
    }

    @Association
    public Collection<MySQLSequence> getSequences(DBRProgressMonitor monitor) throws DBException {
        return getDataSource().supportsInformationSchema() ?
            (monitor == null ? sequenceCache.getCachedObjects() : sequenceCache.getAllObjects(monitor, this)) :
                Collections.emptyList();
    }

    @Override
    public Collection<MySQLTableBase> getChildren(@NotNull DBRProgressMonitor monitor)
        throws DBException
    {
        return tableCache.getAllObjects(monitor, this);
    }

    @Override
    public MySQLTableBase getChild(@NotNull DBRProgressMonitor monitor, @NotNull String childName)
        throws DBException
    {
        return getTableCache().getObject(monitor, this, childName);
    }

    @NotNull
    @Override
    public Class<? extends DBSEntity> getPrimaryChildType(@Nullable DBRProgressMonitor monitor)
        throws DBException
    {
        return MySQLTable.class;
    }

    @Override
    public synchronized void cacheStructure(@NotNull DBRProgressMonitor monitor, int scope)
        throws DBException
    {
        monitor.subTask("Cache tables");
        getTableCache().getAllObjects(monitor, this);
        if ((scope & STRUCT_ENTITIES) != 0) {
            indexCache.getAllObjects(monitor, this);
        }
        if ((scope & STRUCT_ATTRIBUTES) != 0) {
            monitor.subTask("Cache table columns");
            getTableCache().loadChildren(monitor, this, null);
            cacheTablesAdditionalInfo(monitor);
        }
        if ((scope & STRUCT_ASSOCIATIONS) != 0) {
            monitor.subTask("Cache table constraints");
            uniqueKeyCache.getAllObjects(monitor, this);
            if (getDataSource().supportsCheckConstraints()) {
                checkConstraintCache.getAllObjects(monitor, this);
            }
        }
    }

    private void cacheTablesAdditionalInfo(@NotNull DBRProgressMonitor monitor) throws DBException {
        if (this.tableAdditionalInfoCached) {
            return;
        }
        try (JDBCSession session = DBUtils.openMetaSession(monitor, this, "Load database tables status")) {
            try (JDBCPreparedStatement dbStat = session.prepareStatement(
                "SHOW TABLE STATUS FROM " + DBUtils.getQuotedIdentifier(this))) {
                try (JDBCResultSet dbResult = dbStat.executeQuery()) {
                    while (dbResult.next()) {
                        String tableName = JDBCUtils.safeGetString(dbResult, "Name");
                        MySQLTableBase table = getTableCache().getCachedObject(tableName);
                        if (table instanceof MySQLTable t) {
                            t.fetchAdditionalInfo(dbResult);
                        }
                    }
                }
            } catch (SQLException e) {
                throw new DBCException(e, session.getExecutionContext());
            }
        } finally {
            this.tableAdditionalInfoCached = true;
        }
    }

    @Override
    public boolean isStatisticsCollected() {
        return hasStatistics;
    }

    @Override
    public void collectObjectStatistics(@NotNull DBRProgressMonitor monitor, boolean totalSizeOnly, boolean forceRefresh) throws DBException {
        if (hasStatistics && !forceRefresh) {
            return;
        }
        if (isSystem()) {
            hasStatistics = true;
            return;
        }
        try (JDBCSession session = DBUtils.openMetaSession(monitor, this, "Load table status")) {
            try (JDBCStatement dbStat = session.createStatement()) {
                try (JDBCResultSet dbResult = dbStat.executeQuery("SHOW TABLE STATUS FROM " + DBUtils.getQuotedIdentifier(this))) {
                    while (dbResult.next()) {
                        String tableName = dbResult.getString("Name");
                        MySQLTableBase table = getTableCache().getObject(monitor, this, tableName);
                        if (table instanceof MySQLTable) {
                            ((MySQLTable) table).fetchAdditionalInfo(dbResult);
                        }
                    }
                }
            } catch (SQLException e) {
                throw new DBCException(e, session.getExecutionContext());
            }
        } finally {
            hasStatistics = true;
        }
    }

    @Override
    public boolean supportsObjectDefinitionOption(@NotNull String option) {
        return OPTION_INCLUDE_NESTED_OBJECTS.equals(option);
    }

    @NotNull
    @Override
    public String getObjectDefinitionText(@NotNull DBRProgressMonitor monitor, @NotNull Map<String, Object> options) throws DBException {
        if (databaseDDL == null) {
            try (JDBCSession session = DBUtils.openMetaSession(monitor, this, "Load database DDL")) {
                try (JDBCStatement dbStat = session.createStatement()) {
                    try (JDBCResultSet dbResult = dbStat.executeQuery("SHOW CREATE DATABASE " + DBUtils.getQuotedIdentifier(this))) {
                        if (!dbResult.nextRow()) {
                            throw new DBException("Database " + DBUtils.getQuotedIdentifier(this) + " definition not found");
                        }
                        databaseDDL = JDBCUtils.safeGetString(dbResult, "Create Database");
                    }
                }
            } catch (SQLException e) {
                throw new DBException("Error reading database DDL", e);
            }
        }

        if (CommonUtils.getOption(options, OPTION_INCLUDE_NESTED_OBJECTS)) {

        }
        return databaseDDL;
    }

    @Override
    public synchronized DBSObject refreshObject(@NotNull DBRProgressMonitor monitor)
        throws DBException
    {
        hasStatistics = false;
        tableAdditionalInfoCached = false;
        databaseDDL = null;
        getDataSource().resetLoginGrants();
        getTableCache().clearCache();
        indexCache.clearCache();
        uniqueKeyCache.clearCache();
        if (getDataSource().supportsCheckConstraints()) {
            checkConstraintCache.clearCache();
        }
        getProceduresCache().clearCache();
        packageCache.clearCache();
        triggerCache.clearCache();
        eventCache.clearCache();
        sequenceCache.clearCache();
        if (isDropped(monitor)) {
            getDataSource().getCatalogCache().removeObject(this, false);
            return null;
        }
        refreshAdditionalInfo(monitor);
        return this;
    }

    /**
     * Whether the server no longer has the database. {@code information_schema.SCHEMATA} has no row either for a database the
     * login may not see, so the server is asked for the database itself: it tells the two apart, error 1049 for an unknown
     * database and 1044 for one the login has no rights on. Any other failure tells nothing, so the database stays.
     */
    private boolean isDropped(@NotNull DBRProgressMonitor monitor) {
        if (!isPersisted()) {
            return false;
        }
        try (JDBCSession session = DBUtils.openMetaSession(monitor, this, "Check database");
             JDBCPreparedStatement dbStat = session.prepareStatement(
                 "SHOW CREATE DATABASE " + getDataSource().getSQLDialect().getQuotedObjectName(getName()))
        ) {
            dbStat.executeQuery().close();
        } catch (SQLException e) {
            if (e.getErrorCode() == MySQLConstants.ER_BAD_DB_ERROR) {
                return true;
            }
            log.debug("Can't check whether database '" + getName() + "' exists", e);
        } catch (DBException e) {
            log.debug("Can't check whether database '" + getName() + "' exists", e);
        }
        return false;
    }

    @Override
    public boolean isSystem() {
        return getDataSource().isSystemCatalog(getName());
    }

    @Override
    public String toString()
    {
        return name + " [" + dataSource.getContainer().getName() + "]";
    }

    public static class TableCache extends JDBCStructLookupCache<MySQLCatalog, MySQLTableBase, MySQLTableColumn> {

        // MariaDB and MySQL before 8 open each table for its creation time
        private static final int MAX_OPENED_TABLES = 2000;
        private static final int SIGN_TIMEOUT_SECONDS = 10;

        // The names of referenced tables that the server was asked for in vain since the list was read. The user may have no
        // right to see such a table: a foreign key must not cost a query each time it is read
        private final Set<String> unreadReferences = ConcurrentHashMap.newKeySet();

        public TableCache()
        {
            super(JDBCConstants.TABLE_NAME);
        }

        /**
         * Reads a table that a foreign key references and the list doesn't have: another connection may have created it since.
         * It is added to the list, whose objects stay. Without success the name isn't asked for again until the next refresh.
         *
         * @return the table of that name in the list
         */
        @Nullable
        MySQLTableBase readReferencedTable(@NotNull DBRProgressMonitor monitor, @NotNull MySQLCatalog owner, @NotNull String tableName)
            throws DBException {
            if (monitor.isForceCacheUsage() || unreadReferences.contains(tableName)) {
                return null;
            }
            DBSObjectFilter filter = owner.getDataSource().getContainer().getObjectFilter(MySQLTable.class, owner, true);
            if (filter != null && !filter.isNotApplicable() && !filter.matches(tableName)) {
                // Not in the list since the filter hides it, not since it is new
                return null;
            }
            MySQLTableBase table = getObject(new MissingObjectReadMonitor(monitor), owner, tableName);
            if (table == null && !monitor.isCanceled()) {
                unreadReferences.add(tableName);
            }
            return table;
        }

        @Override
        public void clearCache() {
            super.clearCache();
            unreadReferences.clear();
        }

        @Override
        protected boolean isSignRead(@NotNull MySQLCatalog owner, int objectCount) {
            MySQLDataSource dataSource = owner.getDataSource();
            return objectCount <= MAX_OPENED_TABLES || !dataSource.isMariaDBServer() && dataSource.isServerVersionAtLeast(8, 0);
        }

        @NotNull
        @Override
        protected JDBCStatement prepareSignStatement(
            @NotNull JDBCSession session,
            @NotNull MySQLCatalog owner,
            @Nullable String objectName
        ) throws SQLException {
            JDBCPreparedStatement dbStat = session.prepareStatement(
                "SELECT TABLE_NAME, UNIX_TIMESTAMP(CREATE_TIME) FROM " + MySQLConstants.META_TABLE_TABLES
                    + " WHERE TABLE_SCHEMA = ?" + (objectName == null ? "" : " AND TABLE_NAME = ?"));
            dbStat.setQueryTimeout(SIGN_TIMEOUT_SECONDS);
            dbStat.setString(1, owner.getName());
            if (objectName != null) {
                dbStat.setString(2, objectName);
            }
            return dbStat;
        }

        @NotNull
        @Override
        public JDBCStatement prepareLookupStatement(
            @NotNull JDBCSession session,
            @NotNull MySQLCatalog owner,
            @Nullable MySQLTableBase object,
            @Nullable String objectName
        ) throws SQLException {
            StringBuilder sql = new StringBuilder("SHOW ");
            MySQLDataSource dataSource = owner.getDataSource();
            if (session.getMetaData().getDatabaseMajorVersion() > 4) {
                sql.append("FULL ");
            }
            sql.append("TABLES FROM ").append(DBUtils.getQuotedIdentifier(owner));
            String tableName = object != null ? object.getName() : objectName;
            if (!session.getDataSource().getContainer().getPreferenceStore().getBoolean(ModelPreferences.META_USE_SERVER_SIDE_FILTERS)) {
                // Client side filter
                if (tableName != null) {
                    // Any character in place of a backslash: how to escape one in a pattern depends on the sql_mode.
                    // The caller takes the table with the very name
                    tableName = tableName.replace('\\', '_');
                    sql.append(" LIKE ?");
                }
            } else {
                String tableNameCol = DBUtils.getQuotedIdentifier(dataSource, "Tables_in_" + owner.getName());
                if (tableName != null) {
                    sql.append(" WHERE ").append(tableNameCol).append(" = ?");
                    if (dataSource.supportsSequences()) {
                        sql.append(" AND Table_type <> 'SEQUENCE'");
                    }
                } else {
                    DBSObjectFilter tableFilters = dataSource.getContainer().getObjectFilter(MySQLTable.class, owner, true);
                    if (tableFilters != null && !tableFilters.isNotApplicable()) {
                        sql.append(" WHERE ");
                        if (!CommonUtils.isEmpty(tableFilters.getInclude())) {
                            sql.append("(");
                            boolean hasCond = false;
                            for (String incName : tableFilters.getInclude()) {
                                if (hasCond) sql.append(" OR ");
                                hasCond = true;
                                sql.append(tableNameCol).append(" LIKE ").append(SQLUtils.quoteString(session.getDataSource(), SQLUtils.makeSQLLike(incName)));
                            }
                            sql.append(")");
                        }
                        if (!CommonUtils.isEmpty(tableFilters.getExclude())) {
                            if (!CommonUtils.isEmpty(tableFilters.getInclude())) {
                                sql.append(" AND ");
                            }
                            sql.append("(");
                            boolean hasCond = false;
                            for (String incName : tableFilters.getExclude()) {
                                if (hasCond) sql.append(" OR ");
                                hasCond = true;
                                sql.append(tableNameCol).append(" NOT LIKE ").append(SQLUtils.quoteString(session.getDataSource(), incName));
                            }
                            sql.append(")");
                        }
                    } else if (dataSource.supportsSequences()) {
                        sql.append(" WHERE Table_type <> 'SEQUENCE'");
                    }
                }
            }

            JDBCPreparedStatement dbStat = session.prepareStatement(sql.toString());
            if (tableName != null) {
                dbStat.setString(1, tableName);
            }
            return dbStat;
        }

        @Override
        protected MySQLTableBase fetchObject(@NotNull JDBCSession session, @NotNull MySQLCatalog owner, @NotNull JDBCResultSet dbResult)
            throws SQLException, DBException
        {
            final String tableType = JDBCUtils.safeGetString(dbResult, MySQLConstants.COL_TABLE_TYPE);
            if (tableType != null && tableType.contains("VIEW")) {
                return new MySQLView(owner, dbResult);
            } else {
                return new MySQLTable(owner, dbResult);
            }
        }

        @Override
        protected JDBCStatement prepareChildrenStatement(@NotNull JDBCSession session, @NotNull MySQLCatalog owner, @Nullable MySQLTableBase forTable)
            throws SQLException
        {
            StringBuilder sql = new StringBuilder();
            sql
                .append("SELECT * FROM ").append(MySQLConstants.META_TABLE_COLUMNS)
                .append(" WHERE ").append(MySQLConstants.COL_TABLE_SCHEMA).append("=?");
            if (forTable != null) {
                sql.append(" AND ").append(MySQLConstants.COL_TABLE_NAME).append("=?");
            }
            sql.append(" ORDER BY ").append(MySQLConstants.COL_ORDINAL_POSITION);

            JDBCPreparedStatement dbStat = session.prepareStatement(sql.toString());
            dbStat.setString(1, owner.getName());
            if (forTable != null) {
                dbStat.setString(2, forTable.getName());
            }
            return dbStat;
        }

        @Override
        protected MySQLTableColumn fetchChild(@NotNull JDBCSession session, @NotNull MySQLCatalog owner, @NotNull MySQLTableBase table, @NotNull JDBCResultSet dbResult)
            throws SQLException, DBException
        {
            return new MySQLTableColumn(table, dbResult);
        }

    }

    /**
     * Index cache implementation
     */
    static class IndexCache extends JDBCCompositeCache<MySQLCatalog, MySQLTable, MySQLTableIndex, MySQLTableIndexColumn> {
        IndexCache(TableCache tableCache)
        {
            super(tableCache, MySQLTable.class, MySQLConstants.COL_TABLE_NAME, MySQLConstants.COL_INDEX_NAME);
        }

        @NotNull
        @Override
        protected JDBCStatement prepareObjectsStatement(@NotNull JDBCSession session, @NotNull MySQLCatalog owner, MySQLTable forTable)
            throws SQLException
        {
            StringBuilder sql = new StringBuilder();
            sql
                .append("SELECT * FROM ").append(MySQLConstants.META_TABLE_STATISTICS)
                .append(" WHERE ").append(MySQLConstants.COL_TABLE_SCHEMA).append("=?");
            if (forTable != null) {
                sql.append(" AND ").append(MySQLConstants.COL_TABLE_NAME).append("=?");
            }
            sql.append(" ORDER BY ").append(MySQLConstants.COL_TABLE_NAME).append(",").append(MySQLConstants.COL_INDEX_NAME).append(",").append(MySQLConstants.COL_SEQ_IN_INDEX);

            JDBCPreparedStatement dbStat = session.prepareStatement(sql.toString());
            dbStat.setString(1, owner.getName());
            if (forTable != null) {
                dbStat.setString(2, forTable.getName());
            }
            return dbStat;
        }

        @Nullable
        @Override
        protected MySQLTableIndex fetchObject(@NotNull JDBCSession session, @NotNull MySQLCatalog owner, @NotNull MySQLTable parent, @NotNull
        String indexName, @NotNull
        JDBCResultSet dbResult)
            throws SQLException, DBException
        {
            String indexTypeName = JDBCUtils.safeGetString(dbResult, MySQLConstants.COL_INDEX_TYPE);
            DBSIndexType indexType;
            if (MySQLConstants.INDEX_TYPE_BTREE.getId().equals(indexTypeName)) {
                indexType = MySQLConstants.INDEX_TYPE_BTREE;
            } else if (MySQLConstants.INDEX_TYPE_FULLTEXT.getId().equals(indexTypeName)) {
                indexType = MySQLConstants.INDEX_TYPE_FULLTEXT;
            } else if (CommonUtils.isNotEmpty(indexTypeName) &&
                indexTypeName.toUpperCase(Locale.ENGLISH).contains(MySQLConstants.INDEX_TYPE_HASH.getId().toUpperCase(Locale.ENGLISH))
            ) {
                indexType = MySQLConstants.INDEX_TYPE_HASH;
            } else if (MySQLConstants.INDEX_TYPE_RTREE.getId().equals(indexTypeName)) {
                indexType = MySQLConstants.INDEX_TYPE_RTREE;
            } else {
                indexType = DBSIndexType.OTHER;
            }
            return new MySQLTableIndex(
                parent,
                indexName,
                indexType,
                dbResult);
        }

        @Nullable
        @Override
        protected MySQLTableIndexColumn[] fetchObjectRow(
            @NotNull JDBCSession session,
            @NotNull MySQLTable parent, @NotNull MySQLTableIndex object, @NotNull JDBCResultSet dbResult)
            throws SQLException, DBException
        {
            int ordinalPosition = JDBCUtils.safeGetInt(dbResult, MySQLConstants.COL_SEQ_IN_INDEX);
            String columnName = JDBCUtils.safeGetStringTrimmed(dbResult, MySQLConstants.COL_COLUMN_NAME);
            String ascOrDesc = JDBCUtils.safeGetStringTrimmed(dbResult, MySQLConstants.COL_COLLATION);
            boolean nullable = "YES".equals(JDBCUtils.safeGetStringTrimmed(dbResult, MySQLConstants.COL_NULLABLE));
            String subPart = JDBCUtils.safeGetStringTrimmed(dbResult, MySQLConstants.COL_SUB_PART);

            MySQLTableColumn tableColumn = columnName == null ? null : parent.getAttribute(session.getProgressMonitor(), columnName);
            if (tableColumn == null) {
                log.debug("Column '" + columnName + "' not found in table '" + parent.getName() + "' for index '" + object.getName() + "'");
                if (columnName != null) {
                    noteMissingColumn(object, parent, columnName);
                }
                return null;
            }

            return new MySQLTableIndexColumn[] { new MySQLTableIndexColumn(
                object,
                tableColumn,
                ordinalPosition,
                "A".equalsIgnoreCase(ascOrDesc),
                nullable,
                subPart)
            };
        }

        @Override
        protected void cacheChildren(@NotNull DBRProgressMonitor monitor, @NotNull MySQLTableIndex index, @NotNull List<MySQLTableIndexColumn> rows)
        {
            index.setColumns(rows);
        }
    }

    /**
     * Constraint cache implementation
     */
    static class UniqueKeyCache extends JDBCCompositeCache<MySQLCatalog, MySQLTable, MySQLTableConstraint, MySQLTableConstraintColumn> {
        UniqueKeyCache(TableCache tableCache)
        {
            super(tableCache, MySQLTable.class, MySQLConstants.COL_TABLE_NAME, MySQLConstants.COL_CONSTRAINT_NAME);
        }

        @NotNull
        @Override
        protected JDBCStatement prepareObjectsStatement(@NotNull JDBCSession session, @NotNull MySQLCatalog owner, @Nullable MySQLTable forTable)
            throws SQLException
        {
            StringBuilder sql = new StringBuilder(500);
            sql.append(
                "SELECT kc.CONSTRAINT_NAME,kc.TABLE_NAME,kc.COLUMN_NAME,kc.ORDINAL_POSITION\n" +
                "FROM INFORMATION_SCHEMA.KEY_COLUMN_USAGE kc WHERE kc.TABLE_SCHEMA=? AND kc.REFERENCED_TABLE_NAME IS NULL");
            if (forTable != null) {
                sql.append(" AND kc.TABLE_NAME=?");
            }
            sql.append("\nORDER BY kc.CONSTRAINT_NAME,kc.ORDINAL_POSITION");

            JDBCPreparedStatement dbStat = session.prepareStatement(sql.toString());
            dbStat.setString(1, owner.getName());
            if (forTable != null) {
                dbStat.setString(2, forTable.getName());
            }
            return dbStat;
        }

        @Nullable
        @Override
        protected MySQLTableConstraint fetchObject(@NotNull JDBCSession session, @NotNull MySQLCatalog owner, @NotNull MySQLTable parent, @NotNull
        String constraintName, @NotNull
        JDBCResultSet dbResult)
            throws SQLException, DBException
        {
            if (constraintName.equals(MySQLConstants.CONSTRAINT_PRIMARY_KEY_NAME)) {
                return new MySQLTableConstraint(
                    parent, constraintName, null, DBSEntityConstraintType.PRIMARY_KEY, true);
            } else {
                return new MySQLTableConstraint(
                    parent, constraintName, null, DBSEntityConstraintType.UNIQUE_KEY, true);
            }
        }

        @Nullable
        @Override
        protected MySQLTableConstraintColumn[] fetchObjectRow(
            @NotNull JDBCSession session,
            @NotNull MySQLTable parent, @NotNull MySQLTableConstraint object, @NotNull JDBCResultSet dbResult)
            throws SQLException, DBException
        {
            String columnName = JDBCUtils.safeGetString(dbResult, MySQLConstants.COL_COLUMN_NAME);
            MySQLTableColumn column = parent.getAttribute(session.getProgressMonitor(), columnName);
            if (column == null) {
                log.warn("Column '" + columnName + "' not found in table '" + parent.getFullyQualifiedName(DBPEvaluationContext.DDL) + "'");
                noteMissingColumn(object, parent, columnName);
                return null;
            }
            int ordinalPosition = JDBCUtils.safeGetInt(dbResult, MySQLConstants.COL_ORDINAL_POSITION);

            return new MySQLTableConstraintColumn[] { new MySQLTableConstraintColumn(
                object,
                column,
                ordinalPosition) };
        }

        @Override
        protected void cacheChildren(@NotNull DBRProgressMonitor monitor, @NotNull MySQLTableConstraint constraint, @NotNull List<MySQLTableConstraintColumn> rows)
        {
            constraint.setAttributeReferences(rows);
        }
    }

    /**
     * Check constraint cache implementation
     */

    static class CheckConstraintCache extends JDBCCompositeCache<MySQLCatalog, MySQLTable, MySQLTableConstraint, MySQLTableConstraintColumn> {
        CheckConstraintCache(TableCache tableCache)
        {
            super(tableCache, MySQLTable.class, MySQLConstants.COL_TABLE_NAME, MySQLConstants.COL_CONSTRAINT_NAME);
        }

        @NotNull
        @Override
        protected JDBCStatement prepareObjectsStatement(@NotNull JDBCSession session, @NotNull MySQLCatalog owner, @Nullable MySQLTable forTable) throws SQLException {
            JDBCPreparedStatement dbStat = session.prepareStatement(
                buildCheckConstraintsQuery(owner.getDataSource().isMariaDBServer(), forTable != null));
            dbStat.setString(1, owner.getName());
            if (forTable != null) {
                dbStat.setString(2, forTable.getName());
            }
            return dbStat;
        }

        /**
         * Builds the check constraint lookup used by {@link #prepareObjectsStatement}.
         *
         * <p>The schema is bound as the first parameter and, when {@code forSingleTable},
         * the table name as the second.
         *
         * <p>Example: {@code buildCheckConstraintsQuery(true, false)} reads every check
         * constraint of a MariaDB schema.
         */
        @NotNull
        static String buildCheckConstraintsQuery(boolean mariaDB, boolean forSingleTable) {
            return mariaDB
                ? buildMariaDBCheckConstraintsQuery(forSingleTable)
                : buildMySQLCheckConstraintsQuery(forSingleTable);
        }

        /**
         * MariaDB exposes TABLE_NAME in CHECK_CONSTRAINTS, so TABLE_CONSTRAINTS is not needed.
         *
         * <p>Joining it is actively harmful there. TABLE_CONSTRAINTS returns no rows to accounts
         * holding only SELECT on the schema, so read-only users saw no check constraints at all
         * (dbeaver/dbeaver#41909). It also scopes check constraint names per table, so matching
         * on schema + name alone mixed up same-named constraints of different tables
         * (dbeaver/dbeaver#41941).
         *
         * <p>All columns, as older servers have no LEVEL ({@link MySQLTableConstraint#getCheckState}).
         */
        @NotNull
        private static String buildMariaDBCheckConstraintsQuery(boolean forSingleTable) {
            return "SELECT cc.*\n" +
                "FROM INFORMATION_SCHEMA.CHECK_CONSTRAINTS cc\n" +
                "WHERE cc.CONSTRAINT_SCHEMA = ?\n" +
                (forSingleTable ? "AND cc.TABLE_NAME = ?\n" : "") +
                "ORDER BY cc.TABLE_NAME, cc.CONSTRAINT_NAME";
        }

        /**
         * MySQL has no TABLE_NAME in CHECK_CONSTRAINTS, so the owning table has to come from
         * TABLE_CONSTRAINTS. Matching on the name alone is unambiguous there because MySQL
         * rejects duplicate check constraint names within a schema, and TABLE_CONSTRAINTS is
         * readable with plain SELECT.
         *
         * <p>All columns, as a server of the MySQL protocol can be without ENFORCED
         * ({@link MySQLTableConstraint#getCheckState}).
         */
        @NotNull
        private static String buildMySQLCheckConstraintsQuery(boolean forSingleTable) {
            return "SELECT tc.*, cc.CHECK_CLAUSE\n" +
                "FROM INFORMATION_SCHEMA.CHECK_CONSTRAINTS cc, INFORMATION_SCHEMA.TABLE_CONSTRAINTS tc\n" +
                "WHERE tc.CONSTRAINT_SCHEMA = ?\n" +
                "AND tc.CONSTRAINT_SCHEMA=cc.CONSTRAINT_SCHEMA AND tc.CONSTRAINT_NAME=cc.CONSTRAINT_NAME\n" +
                (forSingleTable ? "AND tc.TABLE_NAME = ?\n" : "") +
                "ORDER BY tc.TABLE_NAME, cc.CONSTRAINT_NAME";
        }

        @Override
        protected MySQLTableConstraint fetchObject(@NotNull JDBCSession session, @NotNull MySQLCatalog owner, @NotNull MySQLTable parent, @NotNull
        String checkConstraintName, @NotNull
        JDBCResultSet resultSet) throws SQLException, DBException {
            return new MySQLTableConstraint(parent, checkConstraintName, null, DBSEntityConstraintType.CHECK, true, resultSet);
        }

        @Override
        protected MySQLTableConstraintColumn[] fetchObjectRow(@NotNull JDBCSession session, @NotNull MySQLTable mySQLTable, @NotNull
        MySQLTableConstraint forObject, @NotNull
        JDBCResultSet resultSet) throws SQLException, DBException {
            return new MySQLTableConstraintColumn[0];
        }

        @Override
        protected void cacheChildren(@NotNull DBRProgressMonitor monitor, @NotNull MySQLTableConstraint object, @NotNull List<MySQLTableConstraintColumn> children) {

        }
    }

    /**
     * Procedures cache implementation
     */
    public class ProceduresCache extends JDBCStructLookupCache<MySQLCatalog, MySQLProcedure, MySQLProcedureParameter> {

        public ProceduresCache()
        {
            super(JDBCConstants.PROCEDURE_NAME);
        }

        @Override
        protected MySQLProcedure fetchObject(@NotNull JDBCSession session, @NotNull MySQLCatalog owner, @NotNull JDBCResultSet dbResult)
            throws SQLException, DBException
        {
            return new MySQLProcedure(owner, dbResult);
        }

        @Override
        protected JDBCStatement prepareChildrenStatement(@NotNull JDBCSession session, @NotNull MySQLCatalog owner, @Nullable MySQLProcedure procedure)
            throws SQLException
        {
            // Load procedure columns through MySQL metadata
            // There is no metadata table about proc/func columns -
            // it should be parsed from SHOW CREATE PROCEDURE/FUNCTION query
            // Lets driver do it instead of me
            return session.getMetaData().getProcedureColumns(
                owner.getName(),
                null,
                procedure == null ? null : JDBCUtils.escapeWildCards(session, procedure.getName()),
                "%").getSourceStatement();
        }

        @Override
        protected MySQLProcedureParameter fetchChild(@NotNull JDBCSession session, @NotNull MySQLCatalog owner, @NotNull MySQLProcedure parent, @NotNull JDBCResultSet dbResult)
            throws SQLException, DBException
        {
            String columnName = JDBCUtils.safeGetString(dbResult, JDBCConstants.COLUMN_NAME);
            int columnTypeNum = JDBCUtils.safeGetInt(dbResult, JDBCConstants.COLUMN_TYPE);
            int valueType = JDBCUtils.safeGetInt(dbResult, JDBCConstants.DATA_TYPE);
            String typeName = JDBCUtils.safeGetString(dbResult, JDBCConstants.TYPE_NAME);
            int position = JDBCUtils.safeGetInt(dbResult, JDBCConstants.ORDINAL_POSITION);
            long columnSize = JDBCUtils.safeGetLong(dbResult, JDBCConstants.LENGTH);
            boolean notNull = JDBCUtils.safeGetInt(dbResult, JDBCConstants.NULLABLE) == DatabaseMetaData.procedureNoNulls;
            int scale = JDBCUtils.safeGetInt(dbResult, JDBCConstants.SCALE);
            int precision = JDBCUtils.safeGetInt(dbResult, JDBCConstants.PRECISION);
            //int radix = JDBCUtils.safeGetInt(dbResult, JDBCConstants.RADIX);
            //DBSDataType dataType = getDataSourceContainer().getInfo().getSupportedDataType(typeName);
            DBSProcedureParameterKind parameterType;
            switch (columnTypeNum) {
                case DatabaseMetaData.procedureColumnIn: parameterType = DBSProcedureParameterKind.IN; break;
                case DatabaseMetaData.procedureColumnInOut: parameterType = DBSProcedureParameterKind.INOUT; break;
                case DatabaseMetaData.procedureColumnOut: parameterType = DBSProcedureParameterKind.OUT; break;
                case DatabaseMetaData.procedureColumnReturn: parameterType = DBSProcedureParameterKind.RETURN; break;
                case DatabaseMetaData.procedureColumnResult: parameterType = DBSProcedureParameterKind.RESULTSET; break;
                default: parameterType = DBSProcedureParameterKind.UNKNOWN; break;
            }
            if (CommonUtils.isEmpty(columnName) && parameterType == DBSProcedureParameterKind.RETURN) {
                columnName = "RETURN";
            }
            return new MySQLProcedureParameter(
                parent,
                columnName,
                typeName,
                valueType,
                position,
                columnSize,
                scale, precision, notNull,
                    parameterType);
        }

        @NotNull
        @Override
        public JDBCStatement prepareLookupStatement(@NotNull JDBCSession session, @NotNull MySQLCatalog owner, @Nullable MySQLProcedure object, @Nullable String objectName) throws SQLException {
            JDBCPreparedStatement dbStat = session.prepareStatement(
                "SELECT * FROM " + MySQLConstants.META_TABLE_ROUTINES +
                    "\nWHERE " + MySQLConstants.COL_ROUTINE_SCHEMA + "=?" +
                    (object == null && objectName == null ? "" : " AND " + MySQLConstants.COL_ROUTINE_NAME + "=?") +
                    " AND ROUTINE_TYPE" + (object == null ? " IN ('PROCEDURE','FUNCTION')" : "=?") +
                    "\nORDER BY " + MySQLConstants.COL_ROUTINE_NAME
            );
            dbStat.setString(1, owner.getName());
            if (object != null || objectName != null) {
                dbStat.setString(2, object != null ? object.getName() : objectName);
                if (object != null) {
                    dbStat.setString(3, String.valueOf(object.getProcedureType()));
                }
            }
            return dbStat;
        }
    }

    static class PackageCache extends JDBCObjectLookupCache<MySQLCatalog, MySQLPackage> {

        @Override
        protected MySQLPackage fetchObject(@NotNull JDBCSession session, @NotNull MySQLCatalog owner, @NotNull JDBCResultSet dbResult)
            throws SQLException, DBException
        {
            return new MySQLPackage(owner, dbResult);
        }

        @NotNull
        @Override
        public JDBCStatement prepareLookupStatement(@NotNull JDBCSession session, @NotNull MySQLCatalog owner, @Nullable MySQLPackage object, @Nullable String objectName) throws SQLException {
            JDBCPreparedStatement dbStat = session.prepareStatement(
                "SELECT name,comment FROM mysql.proc\n" +
                    "WHERE db = ? AND type = 'PACKAGE'" +
                    (object == null && objectName == null ? "" : " \nAND name = ?")
            );
            dbStat.setString(1, owner.getName());
            if (object != null || objectName != null) {
                dbStat.setString(2, object != null ? object.getName() : objectName);
            }
            return dbStat;
        }
    }

    static class TriggerCache extends JDBCObjectLookupCache<MySQLCatalog, MySQLTrigger> {

        @Override
        protected MySQLTrigger fetchObject(@NotNull JDBCSession session, @NotNull MySQLCatalog owner, @NotNull JDBCResultSet dbResult)
            throws SQLException, DBException
        {
            String tableName = JDBCUtils.safeGetString(dbResult, "EVENT_OBJECT_TABLE");
            MySQLTable triggerTable = CommonUtils.isEmpty(tableName) ? null : owner.getTable(session.getProgressMonitor(), tableName);
            return new MySQLTrigger(owner, triggerTable, dbResult);
        }

        @NotNull
        @Override
        public JDBCStatement prepareLookupStatement(@NotNull JDBCSession session, @NotNull MySQLCatalog owner, @Nullable MySQLTrigger object, @Nullable String objectName) throws SQLException {
            JDBCPreparedStatement dbStat = session.prepareStatement(
                "SELECT * FROM INFORMATION_SCHEMA.TRIGGERS\n" +
                "WHERE TRIGGER_SCHEMA = ?" +
                ((object == null && objectName == null ? "" : " \nAND TRIGGER_NAME = ?\n") +
                 " ORDER BY EVENT_OBJECT_SCHEMA, TRIGGER_NAME;")
            );
            dbStat.setString(1, owner.getName());
            if (object != null || objectName != null) {
                dbStat.setString(2, object != null ? object.getName() : objectName);
            }
            return dbStat;
        }
    }

    static class EventCache extends JDBCObjectCache<MySQLCatalog, MySQLEvent> {
        @NotNull
        @Override
        protected JDBCStatement prepareObjectsStatement(@NotNull JDBCSession session, @NotNull MySQLCatalog owner)
            throws SQLException
        {
            final JDBCPreparedStatement dbStat = session.prepareStatement(
                "SELECT * FROM information_schema.EVENTS WHERE EVENT_SCHEMA=? ORDER BY EVENT_NAME");
            dbStat.setString(1, owner.getName());
            return dbStat;
        }

        @Override
        protected MySQLEvent fetchObject(@NotNull JDBCSession session, @NotNull MySQLCatalog owner, @NotNull JDBCResultSet dbResult)
            throws SQLException, DBException
        {
            return new MySQLEvent(owner, dbResult);
        }

    }

    static class SequenceCache extends JDBCObjectCache<MySQLCatalog, MySQLSequence> {

        @NotNull
        @Override
        protected JDBCStatement prepareObjectsStatement(@NotNull JDBCSession session, @NotNull MySQLCatalog mySQLCatalog) throws SQLException {
            final JDBCPreparedStatement dbStat = session.prepareStatement(
                    "SELECT TABLE_NAME FROM information_schema.TABLES WHERE TABLE_SCHEMA=? AND TABLE_TYPE = 'SEQUENCE'");
            dbStat.setString(1, mySQLCatalog.getName());
            return dbStat;
        }

        @Nullable
        @Override
        protected MySQLSequence fetchObject(@NotNull JDBCSession session, @NotNull MySQLCatalog mySQLCatalog, @NotNull JDBCResultSet resultSet) throws SQLException, DBException {
            String sequenceName = JDBCUtils.safeGetString(resultSet, "TABLE_NAME");
            return new MySQLSequence(mySQLCatalog, sequenceName);
        }
    }

    public static class CharsetListProvider implements IPropertyValueListProvider<MySQLCatalog> {
        @Override
        public boolean allowCustomValue()
        {
            return false;
        }
        @Nullable
        @Override
        public Object[] getPossibleValues(MySQLCatalog object)
        {
            return object.getDataSource().getCharsets().toArray();
        }
    }

    public static class CollationListProvider implements IPropertyValueListProvider<MySQLCatalog> {
        @Override
        public boolean allowCustomValue()
        {
            return false;
        }
        @Nullable
        @Override
        public Object[] getPossibleValues(MySQLCatalog object)
        {
            if (object.additionalInfo.defaultCharset == null) {
                return null;
            } else {
                return object.additionalInfo.defaultCharset.getCollations().toArray();
            }
        }
    }

    void resetStatistics() {
        this.hasStatistics = false;
    }

}
