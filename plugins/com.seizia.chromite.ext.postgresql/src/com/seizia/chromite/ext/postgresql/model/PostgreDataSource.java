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
import com.seizia.chromite.ModelPreferences;
import com.seizia.chromite.ext.postgresql.PostgreConstants;
import com.seizia.chromite.ext.postgresql.PostgreDataSourceProvider;
import com.seizia.chromite.ext.postgresql.PostgreUtils;
import com.seizia.chromite.ext.postgresql.model.data.PostgreArrayValueHandler;
import com.seizia.chromite.ext.postgresql.model.data.PostgreStructValueHandler;
import com.seizia.chromite.ext.postgresql.model.impls.PostgreServerPostgreSQL;
import com.seizia.chromite.ext.postgresql.model.impls.PostgreServerType;
import com.seizia.chromite.ext.postgresql.model.jdbc.PostgreJdbcFactory;
import com.seizia.chromite.ext.postgresql.model.net.PostgreSSLClientKeyManager;
import com.seizia.chromite.ext.postgresql.model.plan.PostgreExplainResultReader;
import com.seizia.chromite.ext.postgresql.model.plan.PostgreQueryPlaner;
import com.seizia.chromite.ext.postgresql.model.session.PostgreSessionManager;
import com.seizia.chromite.model.*;
import com.seizia.chromite.model.access.DBAUserPasswordManager;
import com.seizia.chromite.model.admin.sessions.DBAServerSessionManager;
import com.seizia.chromite.model.connection.DBPConnectionConfiguration;
import com.seizia.chromite.model.connection.DBPDriver;
import com.seizia.chromite.model.connection.DBPDriverConfigurationType;
import com.seizia.chromite.model.data.DBDCollection;
import com.seizia.chromite.model.data.DBDComplexValue;
import com.seizia.chromite.model.exec.*;
import com.seizia.chromite.model.exec.jdbc.*;
import com.seizia.chromite.model.exec.output.DBCServerOutputReader;
import com.seizia.chromite.model.exec.plan.DBCQueryPlanner;
import com.seizia.chromite.model.impl.jdbc.*;
import com.seizia.chromite.model.impl.jdbc.cache.JDBCObjectLookupCache;
import com.seizia.chromite.model.impl.jdbc.data.JDBCCompositeStatic;
import com.seizia.chromite.model.impl.net.SSLHandlerTrustStoreImpl;
import com.seizia.chromite.model.impl.sql.QueryTransformerLimit;
import com.seizia.chromite.model.meta.ForTest;
import com.seizia.chromite.model.net.DBWHandlerConfiguration;
import com.seizia.chromite.model.runtime.DBRProgressMonitor;
import com.seizia.chromite.model.sql.SQLDialect;
import com.seizia.chromite.model.sql.SQLState;
import com.seizia.chromite.model.sql.exec.SQLPlanResultReader;
import com.seizia.chromite.model.struct.*;
import com.seizia.chromite.model.struct.cache.SimpleObjectCache;
import com.seizia.chromite.registry.timezone.TimezoneRegistry;
import com.seizia.chromite.runtime.DBWorkbench;
import com.seizia.chromite.runtime.net.DefaultCallbackHandler;
import org.jkiss.utils.ArrayUtils;
import org.jkiss.utils.BeanUtils;
import org.jkiss.utils.CommonUtils;

import java.io.IOException;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.time.ZoneId;
import java.util.*;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * PostgreDataSource
 *
 * 설계: PostgreSQL 연결의 세션은 데이터베이스마다의 인스턴스({@link PostgreDatabase})가 가진다. 연결 새로 고침({@link #refreshObject}:
 * Object Explorer의 연결·Databases 폴더 새로 고침, 쿼리 창 DDL 뒤 연결 전체 새로 고침)은 서버를 다시 읽기만 하고 세션을 닫지 않는다.
 * 데이터베이스 목록을 다시 읽되 세션이 있는 데이터베이스는 같은 객체를 두고 그 정보와 캐시만 다시 읽는다({@link #reloadDatabases}).
 * 세션을 닫으면 그 세션의 커밋하지 않은 트랜잭션이 묻지 않고 롤백되고(사용자 규칙 "트랜잭션 안전"), 쿼리 창은 닫힌 문맥을 목록 밖의
 * 옛 인스턴스에서 다시 열어 연결을 끊어도 닫히지 않는 세션이 남는다.
 *
 * 변경 이력:
 * - 2026-11-13 {@link #refreshObject}가 세션을 닫고 다시 열지 않음. upstream은 모든 인스턴스를 닫고({@code shutdown}) 데이터베이스 객체를
 *   새로 만들어, 다른 쿼리 창의 트랜잭션이 묻지 않고 롤백되고 search_path·임시 테이블·커밋 방식이 사라졌으며, 옛 인스턴스에 다시 열린
 *   세션(주·메타데이터 한 쌍과 쿼리 창 세션)이 연결을 끊은 뒤에도 서버에 남았다(앱 변경 #109,
 *   docs/chromite/connection-lifecycle.md "연결 새로 고침과 세션")
 * - 2026-11-22 {@link #initializeContextState}: 다시 열거나 새로 여는 세션이 같은 데이터베이스의 원본 세션에서 기본 스키마를 이름으로 받고
 *   ({@link PostgreExecutionContext#setDefaultSchemaFrom}) 스키마 목록을 읽지 않음. Invalidate/Reconnect의 배타 잠금 아래에서 그 목록을 쥔 채
 *   잠금을 기다리는 배경 작업과 서로 기다렸다(앱 변경 #170, docs/chromite/cancel-busy-connection.md "세션을 다시 열 때의 교착")
 * - 2026-12-06 {@link #discoverErrorType}: 트랜잭션 블록 안에서 실행할 수 없는 문장의 거절(25001, 서버 루틴 PreventInTransactionBlock)을
 *   {@link DBPErrorAssistant.ErrorType#TRANSACTION_NOT_ALLOWED}로. 같은 25001인 SET TRANSACTION("must be called before any query")은
 *   자동 커밋으로 풀리지 않으므로 넣지 않는다(앱 변경 #268, docs/chromite/swing-sql-exec-safety.md "트랜잭션 안에서 실행할 수 없는 문장")
 * - 2026-12-26 {@link #getResultReading}: 커서로 읽는 결과만 취소를 미룬다 (작업 746, docs/chromite/transactions.md
 *   "다른 세션이 결과를 읽는 동안")
 * - 2026-12-28 직접 친 EXPLAIN의 결과에서 계획을 읽는 어댑터({@link PostgreExplainResultReader}) (작업 1130)
 * - 2026-12-29 {@link #getServerText}: 글자 열에 넣는 배열과 복합 값의 글 (작업 1199, docs/chromite/swing-data-transfer.md
 *   "글자 열에 넣는 배열과 복합 값")
 * - 2027-01-02 서버에서 지운 데이터베이스는 목록에서 빠지고, 남은 세션 때문에 인스턴스로만 남음({@link #removeDatabase}). 다시 만들면 같은
 *   객체가 목록에 돌아온다 (작업 1432, docs/chromite/navigator-refresh-dropped-object.md "PostgreSQL의 데이터베이스")
 */
public class PostgreDataSource extends JDBCDataSource implements DBSInstanceContainer, DBPAdaptable,
    DBPObjectStatisticsCollector {

    private static final Log log = Log.getLog(PostgreDataSource.class);
    private static final String PGJDBC_PACKAGE = "org.postgresql."; //$NON-NLS-1$

    private DatabaseCache databaseCache;
    private SettingCache settingCache;
    private String activeDatabaseName;
    // Gone from the server and from the list, kept for the sessions Chromite still has in them
    private final List<PostgreDatabase> droppedDatabases = new CopyOnWriteArrayList<>();
    private PostgreServerExtension serverExtension;
    protected String serverVersion;
    private boolean shouldShowStatistics;
    private volatile boolean hasStatistics;
    private boolean supportsEnumTable;
    private boolean supportsReltypeColumn = true;
    private PostgrePrivilegeType[] supportedPrivilegeTypes;
    private volatile boolean isConnectionRefreshing = false;
    private PostgreSSLClientKeyManager sslClientKeyManager;

    public PostgreDataSource(DBRProgressMonitor monitor, DBPDataSourceContainer container)
        throws DBException
    {
        super(monitor, container, new PostgreDialect());

        this.shouldShowStatistics = CommonUtils.getBoolean(container.getConnectionConfiguration().getProviderProperty(
            PostgreConstants.PROP_SHOW_DATABASE_STATISTICS));
    }

    public PostgreDataSource(@NotNull DBRProgressMonitor monitor,
                             @NotNull DBPDataSourceContainer container,
                             @NotNull SQLDialect dialect) throws DBException {
        super(monitor, container, dialect);

        this.shouldShowStatistics = CommonUtils.getBoolean(container.getConnectionConfiguration()
                    .getProviderProperty(PostgreConstants.PROP_SHOW_DATABASE_STATISTICS));
    }

    // Constructor for tests
    @ForTest
    public PostgreDataSource(DBPDataSourceContainer container, String serverVersion, String activeDatabaseName) {
        super(container, new PostgreDialect());
        this.serverVersion = serverVersion;
        this.activeDatabaseName = activeDatabaseName;
        this.hasStatistics = false;

        databaseCache = new DatabaseCache();
        PostgreDatabase defDatabase = new PostgreDatabase(
            this,
            activeDatabaseName);
        databaseCache.setCache(Collections.singletonList(defDatabase));
        settingCache = new SettingCache();
    }

    @Override
    public Object getDataSourceFeature(String featureId) {
        return switch (featureId) {
            case DBPDataSource.FEATURE_MAX_STRING_LENGTH -> 10485760;
            case DBPDataSource.FEATURE_LOB_REQUIRE_TRANSACTIONS -> true;
            default -> super.getDataSourceFeature(featureId);
        };
    }

    public void readDatabaseServerVersion(JDBCSession session) throws SQLException {
        super.readDatabaseServerVersion(session, session.getMetaData());
    }

    @Override
    protected void initializeRemoteInstance(@NotNull DBRProgressMonitor monitor) throws DBException {
        DBPConnectionConfiguration configuration = getContainer().getActualConnectionConfiguration();
        this.activeDatabaseName = getConfiguredDatabaseName(configuration);

        databaseCache = new DatabaseCache();
        settingCache = new SettingCache();

        final boolean showNDD = isReadDatabaseList(configuration);
        List<PostgreDatabase> dbList = new ArrayList<>();
        if (!showNDD) {
            PostgreDatabase defDatabase = createDatabaseImpl(monitor, activeDatabaseName);
            dbList.add(defDatabase);
        } else {
            loadAvailableDatabases(monitor, configuration, dbList);
        }
        databaseCache.setCache(dbList);
        // Initiate default context
        if (!this.isConnectionRefreshing()) {
            getDefaultInstance().checkInstanceConnection(monitor, false);
        }
        try {
            // Preload some settings, if available
            settingCache.getObject(monitor, this, PostgreConstants.OPTION_STANDARD_CONFORMING_STRINGS);
        } catch (DBException e) {
            // ignore
        }
    }

    /**
     * The database the connection settings name: the database field, else the user name, else {@code postgres}.
     */
    @NotNull
    private static String getConfiguredDatabaseName(@NotNull DBPConnectionConfiguration configuration) {
        String resolvedName = PostgreUtils.getDatabaseNameFromConfiguration(configuration);
        if (CommonUtils.isEmpty(resolvedName)) {
            if (!CommonUtils.isEmpty(configuration.getUserName())) {
                resolvedName = configuration.getUserName();
            } else {
                resolvedName = PostgreConstants.DEFAULT_DATABASE;
            }
        }
        return resolvedName;
    }

    private void loadAvailableDatabases(@NotNull DBRProgressMonitor monitor, DBPConnectionConfiguration configuration, List<PostgreDatabase> dbList) throws DBException {
        DBExecUtils.startContextInitiation(getContainer());
        try (Connection bootstrapConnection = openConnection(monitor, null, "Read PostgreSQL database list")) {
            // Read server version info here - it is needed during database metadata fetch (#8061)
            readDatabaseServerVersion(bootstrapConnection, bootstrapConnection.getMetaData());

            // Get all databases
            try (PreparedStatement dbStat = prepareReadDatabaseListStatement(monitor, bootstrapConnection, configuration)) {
                try (ResultSet dbResult = dbStat.executeQuery()) {
                    while (dbResult.next()) {
                        PostgreDatabase database = createDatabaseImpl(monitor, dbResult);
                        dbList.add(database);
                    }
                }
            }
            if (activeDatabaseName == null) {
                try (PreparedStatement stat = bootstrapConnection.prepareStatement("SELECT current_database()")) {
                    try (ResultSet rs = stat.executeQuery()) {
                        if (rs.next()) {
                            activeDatabaseName = JDBCUtils.safeGetString(rs, 1);
                        }
                    }
                }
            }
        } catch (SQLException e) {
            throw new DBException("Can't connect to remote PostgreSQL server", e);
        } finally {
            DBExecUtils.finishContextInitiation(getContainer());
        }
    }

    // True if we need multiple databases
    protected boolean isReadDatabaseList(DBPConnectionConfiguration configuration) {
        // It is configurable by default
        return CommonUtils.getBoolean(configuration.getProviderProperty(PostgreConstants.PROP_SHOW_NON_DEFAULT_DB), false);
    }

    protected PreparedStatement prepareReadDatabaseListStatement(
        @NotNull DBRProgressMonitor monitor,
        @NotNull Connection bootstrapConnection,
        @NotNull DBPConnectionConfiguration configuration) throws SQLException
    {
        // Make initial connection to read database list
        DBSObjectFilter catalogFilters = getContainer().getObjectFilter(PostgreDatabase.class, null, false);
        StringBuilder catalogQuery = new StringBuilder("SELECT db.oid,db.* FROM pg_catalog.pg_database db WHERE 1 = 1");
        boolean addExclusionName = false;
        String connectionDBName = PostgreUtils.getDatabaseNameFromConfiguration(getContainer().getConnectionConfiguration());
        {
            final boolean showTemplates = CommonUtils.toBoolean(configuration.getProviderProperty(PostgreConstants.PROP_SHOW_TEMPLATES_DB));
            final boolean showUnavailable = CommonUtils.toBoolean(configuration.getProviderProperty(PostgreConstants.PROP_SHOW_UNAVAILABLE_DB));

            if (!showUnavailable) {
                catalogQuery.append(" AND datallowconn");
            }
            if (!showTemplates) {
                catalogQuery.append(" AND NOT datistemplate ");
                if (!CommonUtils.isEmpty(connectionDBName)) {
                    // User can add the name of template database in the Database field of connection settings. We must take it into account
                    catalogQuery.append("OR db.datname =?");
                    addExclusionName = true;
                }
            }
            if (catalogFilters != null) {
                JDBCUtils.appendFilterClause(catalogQuery, catalogFilters, "datname", false, this);
            }
            catalogQuery.append("\nORDER BY db.datname");
        }

        // Get all databases
        PreparedStatement dbStat = bootstrapConnection.prepareStatement(catalogQuery.toString());

        if (addExclusionName) {
            dbStat.setString(1, connectionDBName);
        }
        if (catalogFilters != null) {
            JDBCUtils.setFilterParameters(dbStat, addExclusionName ? 2 : 1, catalogFilters);
        }

        return dbStat;
    }

    @NotNull
    public PostgreDatabase createDatabaseImpl(@NotNull DBRProgressMonitor monitor, ResultSet dbResult) throws DBException {
        return new PostgreDatabase(monitor, this, dbResult);
    }

    @NotNull
    public PostgreDatabase createDatabaseImpl(@NotNull DBRProgressMonitor monitor, String name) throws DBException {
        return new PostgreDatabase(monitor, this, name);
    }

    @NotNull
    public PostgreDatabase createDatabaseImpl(DBRProgressMonitor monitor, String name, PostgreRole owner, String templateName, PostgreTablespace tablespace, PostgreCharset encoding) throws DBException {
        return new PostgreDatabase(monitor, this, name, owner, templateName, tablespace, encoding);
    }

    @NotNull
    @Override
    protected Map<String, String> getInternalConnectionProperties(
        @NotNull DBRProgressMonitor monitor,
        @NotNull DBPDriver driver,
        @Nullable JDBCExecutionContext context,
        @NotNull String purpose,
        @NotNull DBPConnectionConfiguration connectionInfo
    ) throws DBCException {
        Map<String, String> props = new LinkedHashMap<>(PostgreDataSourceProvider.getConnectionsProps());
        final DBWHandlerConfiguration sslConfig = connectionInfo.getHandler(PostgreConstants.HANDLER_SSL);
        if (sslConfig != null && sslConfig.isEnabled()) {
            try {
                boolean useProxy = sslConfig.getBooleanProperty(PostgreConstants.PROP_SSL_PROXY);
                if (useProxy) {
                    this.initProxySSL(props, sslConfig);
                } else {
                    this.initServerSSL(props, sslConfig);
                }
            } catch (Exception e) {
                throw new DBCException("Error configuring SSL certificates", e);
            }
        } else {
            this.getServerType().initDefaultSSLConfig(connectionInfo, props);
        }

        PostgreServerType serverType = this.getType();
        if (serverType.turnOffPreparedStatements()) {
            boolean usePreparedStatements = CommonUtils.toBoolean(
                this.getContainer().getActualConnectionConfiguration().getProviderProperty(PostgreConstants.PROP_USE_PREPARED_STATEMENTS)
            );
            if (!usePreparedStatements) {
                // Turn off prepared statements using, to avoid error: "ERROR: prepared statement "S_1" already exists" from PGBouncer #10742
                props.put("prepareThreshold", "0");
            }
        }

        if (this.getContainer().isConnectionReadOnly()) {
            props.put("readOnly", "true");
            props.put("readOnlyMode", "always");
        }

        return props;
    }

    @Override
    protected void fixupConnectionProperties(
        @NotNull DBRProgressMonitor monitor,
        @NotNull DBPConnectionConfiguration connectionInfo,
        @NotNull String connectionUrl,
        @NotNull Properties connectionProperties
    ) throws DBException {
        super.fixupConnectionProperties(monitor, connectionInfo, connectionUrl, connectionProperties);
        DBWHandlerConfiguration sslConfig = connectionInfo.getHandler(PostgreConstants.HANDLER_SSL);
        if (sslConfig != null && sslConfig.isEnabled() && !sslConfig.getBooleanProperty(PostgreConstants.PROP_SSL_PROXY)) {
            try {
                this.getSSLClientKeyManager().prepareConnectionProperties(monitor, connectionProperties, connectionUrl);
            } catch (Exception e) {
                throw new DBCException("Error configuring SSL certificates", e);
            }
        }
    }

    @NotNull
    synchronized PostgreSSLClientKeyManager getSSLClientKeyManager() {
        // JDBCDataSource may open a connection before PostgreDataSource fields are initialized.
        if (this.sslClientKeyManager == null) {
            this.sslClientKeyManager = new PostgreSSLClientKeyManager(this::trackTempFile);
        }
        return this.sslClientKeyManager;
    }

    @Override
    public void shutdown(@NotNull DBRProgressMonitor monitor) {
        try {
            super.shutdown(monitor);
        } finally {
            synchronized (this) {
                if (this.sslClientKeyManager != null) {
                    this.sslClientKeyManager.clear();
                    this.sslClientKeyManager = null;
                }
            }
        }
    }

    private void initServerSSL(Map<String, String> props, DBWHandlerConfiguration sslConfig) throws DBException {
        props.put(PostgreConstants.PROP_SSL, "true");

        if (!isMultiUserOrDistributed()) {
            // Local FS mode
            final String rootCertProp;
            final String clientCertProp;
            final String keyCertProp;

            if (CommonUtils.isEmpty(sslConfig.getStringProperty(SSLHandlerTrustStoreImpl.PROP_SSL_METHOD))) {
                // Backward compatibility
                rootCertProp = sslConfig.getStringProperty(PostgreConstants.PROP_SSL_ROOT_CERT);
                clientCertProp = sslConfig.getStringProperty(PostgreConstants.PROP_SSL_CLIENT_CERT);
                keyCertProp = sslConfig.getStringProperty(PostgreConstants.PROP_SSL_CLIENT_KEY);
            } else {
                rootCertProp = sslConfig.getStringProperty(SSLHandlerTrustStoreImpl.PROP_SSL_CA_CERT);
                clientCertProp = sslConfig.getStringProperty(SSLHandlerTrustStoreImpl.PROP_SSL_CLIENT_CERT);
                keyCertProp = sslConfig.getStringProperty(SSLHandlerTrustStoreImpl.PROP_SSL_CLIENT_KEY);
            }

            if (!CommonUtils.isEmpty(rootCertProp)) {
                props.put("sslrootcert", rootCertProp);
            }
            if (!CommonUtils.isEmpty(clientCertProp)) {
                props.put("sslcert", clientCertProp);
            }
            if (!CommonUtils.isEmpty(keyCertProp)) {
                props.put("sslkey", keyCertProp);
            }
        } else {
            try {
                String rootCertProp = sslConfig.getSecureProperty(SSLHandlerTrustStoreImpl.PROP_SSL_CA_CERT_VALUE);
                if (!CommonUtils.isEmpty(rootCertProp)) {
                    props.put("sslrootcert", saveCertificateToFile(rootCertProp));
                }
                String clientCertProp = sslConfig.getSecureProperty(SSLHandlerTrustStoreImpl.PROP_SSL_CLIENT_CERT_VALUE);
                if (!CommonUtils.isEmpty(clientCertProp)) {
                    props.put("sslcert", saveCertificateToFile(clientCertProp));
                }
                String keyCertDer = sslConfig.getSecureProperty(SSLHandlerTrustStoreImpl.PROP_SSL_CLIENT_KEY);
                String keyCertProp = sslConfig.getSecureProperty(SSLHandlerTrustStoreImpl.PROP_SSL_CLIENT_KEY_VALUE);
                if (CommonUtils.isNotEmpty(keyCertDer)) { // may be after exception
                    props.put("sslkey", keyCertDer);
                } else if (CommonUtils.isNotEmpty(keyCertProp)) {
                    props.put("sslkey", saveCertificateToFile(keyCertProp));
                }
            } catch (IOException e) {
                throw new DBException("Can not configure SSL", e);
            }

        }

        final String modeProp = sslConfig.getStringProperty(PostgreConstants.PROP_SSL_MODE);
        if (!CommonUtils.isEmpty(modeProp)) {
            props.put("sslmode", modeProp);
        }
        final String factoryProp = sslConfig.getStringProperty(PostgreConstants.PROP_SSL_FACTORY);
        if (!CommonUtils.isEmpty(factoryProp)) {
            props.put("sslfactory", factoryProp);
        }
        props.put("sslpasswordcallback", DefaultCallbackHandler.class.getName());
    }

    private boolean isMultiUserOrDistributed() {
        return DBWorkbench.isDistributed() || DBWorkbench.getPlatform().getApplication().isMultiuser();
    }

    private void initProxySSL(Map<String, String> props, DBWHandlerConfiguration sslConfig) {
        // No special config
        //initServerSSL(props, sslConfig);
    }

    @NotNull
    @Override
    protected PostgreExecutionContext createExecutionContext(@NotNull JDBCRemoteInstance instance, @NotNull String type) {
        return new PostgreExecutionContext((PostgreDatabase) instance, type);
    }

    protected void initializeContextState(
        @NotNull DBRProgressMonitor monitor,
        @NotNull JDBCExecutionContext context,
        @Nullable JDBCExecutionContext initFrom
    ) throws DBException {
        PostgreExecutionContext postgreContext = (PostgreExecutionContext) context;
        // Taken before refreshDefaults: Invalidate/Reconnect reopens a session from itself. A session of the same database
        // gives the name: Invalidate/Reconnect runs this under the instance's exclusive lock, and reading the schema list
        // here waited for a thread that held the list while it waited for that lock
        String sourceSchemaName = null;
        PostgreSchema otherDatabaseSchema = null;
        if (initFrom != null) {
            PostgreExecutionContext source = (PostgreExecutionContext) initFrom;
            if (source.getDefaultCatalog() == postgreContext.getDefaultCatalog()) {
                sourceSchemaName = source.getCachedDefault().schemaName();
            } else {
                otherDatabaseSchema = source.getDefaultSchema();
            }
        }
        postgreContext.refreshDefaults(monitor, true, false);
        boolean schemaTaken = false;
        if (sourceSchemaName != null) {
            schemaTaken = postgreContext.setDefaultSchemaFrom(monitor, sourceSchemaName);
        } else if (otherDatabaseSchema != null) {
            postgreContext.setDefaultCatalog(monitor, otherDatabaseSchema.getDatabase(), otherDatabaseSchema, true);
            schemaTaken = true;
        }
        if (schemaTaken) {

            try {
                // Commit possible changes to search_path
                DBExecUtils.commitContextTransaction(monitor, context);
            } catch (DBCException e) {
                log.warn("Error committing changes context defaults for new connection", e);
            }
        }
    }

    public SimpleObjectCache<PostgreDataSource, PostgreDatabase> getDatabaseCache()
    {
        return databaseCache;
    }

    public List<PostgreDatabase> getDatabases()
    {
        return databaseCache.getCachedObjects();
    }

    public PostgreDatabase getDatabase(String name)
    {
        return databaseCache.getCachedObject(name);
    }

    SettingCache getSettingCache() {
        return settingCache;
    }

    public Collection<PostgreSetting> getSettings() {
        return settingCache.getCachedObjects();
    }

    public PostgreSetting getSetting(String name) {
        return settingCache.getCachedObject(name);
    }

    @Override
    public void initialize(@NotNull DBRProgressMonitor monitor)
        throws DBException {
        super.initialize(monitor);

        try (JDBCSession session = DBUtils.openMetaSession(monitor, this, "Read server information")) {
            session.enableLogging(false);
            try {
                serverVersion = JDBCUtils.queryString(session, "SELECT version()");
            } catch (Exception e) {
                log.debug("Error reading PostgreSQL version: " + e.getMessage());
                serverVersion = "";
            }


            if (isServerVersionAtLeast(12, 0)) {
                try {
                    supportsEnumTable = PostgreUtils.isMetaObjectExists(session, "pg_enum", "*");
                } catch (Exception e) {
                    log.debug("Error reading pg_enum " + e.getMessage());
                    supportsEnumTable = false;
                }
            }
            try {
                supportsReltypeColumn = PostgreUtils.isMetaObjectExists(session, "pg_class", "reltype");
            } catch (Exception e) {
                log.debug("Error reading pg_class.reltype " + e.getMessage());
                supportsReltypeColumn = false;
            }
        }

        // Read databases
        getDefaultInstance().cacheDataTypes(monitor, true);
    }

    /**
     * Reads the server again without closing a session: the database list, each connected database's information and
     * caches, the settings, the data types and the server information. The sessions of the connection (main, metadata,
     * query windows, tools) stay open with their transactions and session state.
     */
    @Override
    public synchronized DBSObject refreshObject(@NotNull DBRProgressMonitor monitor)
        throws DBException {
        super.refreshObject(monitor);

        Collection<PostgreDatabase> kept;
        try {
            this.isConnectionRefreshing = true;
            this.hasStatistics = false;
            kept = this.reloadDatabases(monitor);

            if (databaseCache.getCachedObjects().isEmpty()) {
                log.warn("Database cache is empty after refresh, skipping initialize");
                return this;
            }
        } finally {
            this.isConnectionRefreshing = false;
        }
        // After the refreshing state: metadata sessions are refused while it is set (DBUtils.getDefaultContext)
        for (PostgreDatabase database : kept) {
            database.refreshObject(monitor);
        }
        try {
            // Preload some settings, if available
            settingCache.getObject(monitor, this, PostgreConstants.OPTION_STANDARD_CONFORMING_STRINGS);
        } catch (DBException e) {
            // ignore
        }
        getDefaultInstance().checkInstanceConnection(monitor, false);

        this.initialize(monitor);

        return this;
    }

    /**
     * Reads the database list again (as {@link #initializeRemoteInstance} does) and keeps every database Chromite has a
     * session in: the same object, its sessions open. A database without a session is replaced by the one just read.
     * A database no longer listed keeps its place while it has a session, unless the server has dropped it
     * ({@link PostgreDatabase#refreshObject}): a filter can leave it out too.
     *
     * @return the databases kept, whose information and caches the caller reads again ({@link PostgreDatabase#refreshObject})
     */
    @NotNull
    private Collection<PostgreDatabase> reloadDatabases(@NotNull DBRProgressMonitor monitor) throws DBException {
        DBPConnectionConfiguration configuration = getContainer().getActualConnectionConfiguration();
        List<PostgreDatabase> previous = new ArrayList<>(databaseCache.getCachedObjects());
        Map<String, PostgreDatabase> connected = new LinkedHashMap<>();
        for (PostgreDatabase database : previous) {
            if (database.isInstanceConnected() || database.getAllContexts().length > 0) {
                connected.put(database.getName(), database);
            }
        }
        // One created again is the same object, so that the query windows in it find it
        droppedDatabases.removeIf(database -> database.getAllContexts().length == 0
            || connected.putIfAbsent(database.getName(), database) == null);

        List<PostgreDatabase> dbList = new ArrayList<>();
        if (!isReadDatabaseList(configuration)) {
            String name = getConfiguredDatabaseName(configuration);
            PostgreDatabase database = connected.get(name);
            dbList.add(database != null ? database : createDatabaseImpl(monitor, name));
        } else {
            List<PostgreDatabase> listed = new ArrayList<>();
            loadAvailableDatabases(monitor, configuration, listed);
            for (PostgreDatabase database : listed) {
                PostgreDatabase kept = connected.get(database.getName());
                dbList.add(kept != null ? kept : database);
            }
        }
        for (PostgreDatabase database : connected.values()) {
            if (!dbList.contains(database)) {
                dbList.add(database);
            }
        }

        settingCache.clearCache();
        databaseCache.setCache(dbList);
        if (databaseCache.getCachedObject(activeDatabaseName) == null) {
            // The database the connection worked in is gone: the default instance falls back as at connect
            activeDatabaseName = getConfiguredDatabaseName(configuration);
        }
        return connected.values();
    }

    @Override
    public List<? extends DBSObject> getChildren(@NotNull DBRProgressMonitor monitor) {
        return getDatabases();
    }

    @Override
    public DBSObject getChild(@NotNull DBRProgressMonitor monitor, @NotNull String childName) {
        return getDatabase(childName);
    }

    @NotNull
    @Override
    public Class<? extends DBSObject> getPrimaryChildType(@Nullable DBRProgressMonitor monitor) {
        return PostgreDatabase.class;
    }

    @Override
    public void cacheStructure(@NotNull DBRProgressMonitor monitor, int scope) {
        databaseCache.getAllObjects(monitor, this);
    }

    ////////////////////////////////////////////
    // Connections

    @Override
    protected Connection openConnection(@NotNull DBRProgressMonitor monitor, @Nullable JDBCExecutionContext context, @NotNull String purpose) throws DBCException {
        return openConnection(monitor, context, new DBPConnectionConfiguration(getContainer().getActualConnectionConfiguration()), purpose);
    }

    @Override
    protected boolean isUserPasswordAuthentication(@NotNull DBPConnectionConfiguration connectionInfo) {
        return super.isUserPasswordAuthentication(connectionInfo)
            || AuthModelPgPass.ID.equals(connectionInfo.getAuthModelId());
    }

    @Override
    protected Connection openConnection(
        @NotNull DBRProgressMonitor monitor,
        @Nullable JDBCExecutionContext context,
        @NotNull DBPConnectionConfiguration conConfig,
        @NotNull String purpose
    ) throws DBCException {

        JDBCRemoteInstance instance = context == null ? null : context.getOwnerInstance();
        Connection pgConnection;
        if (instance != null) {
            log.debug("Initiate connection to " + getServerType().getServerTypeName() + " database [" + instance.getName() + "@" + conConfig.getHostName() + "] for " + purpose);
        }
        String currentTimezoneId = ZoneId.systemDefault().getId();
        String legacyTimezoneOverridden = PostgreConstants.REPLACING_TIMEZONE.get(currentTimezoneId);

        try {
            // Old versions of postgres and some linux distributions, on which docker images are made, may not contain
            // new timezone, which will lead to the error while connecting, there is no way to know before connecting
            // so to be sure we will use the old name
            if (isNeedToReplaceLegacyTimezone() && legacyTimezoneOverridden != null) {
                TimezoneRegistry.setDefaultZone(ZoneId.of(legacyTimezoneOverridden), false);
            }

            if (isReadDatabaseList(conConfig) || !CommonUtils.isEmpty(conConfig.getBootstrap().getDefaultCatalogName())) {
                // If database was changed then use new name for connection
                String databaseName;
                if (instance != null) {
                    databaseName = instance.getName();
                } else {
                    databaseName = PostgreUtils.getDatabaseNameFromConfiguration(conConfig);
                }
                DBPConnectionConfiguration newConfig = new DBPConnectionConfiguration(conConfig);
                newConfig.setDatabaseName(databaseName);
                String newURL = newConfig.getUrl();
                if (newConfig.getConfigurationType() == DBPDriverConfigurationType.MANUAL) {
                    // Generate URL with new database name
                    if (CommonUtils.isEmpty(newConfig.getUrl()) || !CommonUtils.isEmpty(newConfig.getHostName())) {
                        final DBPDriver driver = getContainer().getDriver();
                        try {
                            newURL = driver.getDataSourceProvider().getConnectionURL(driver, newConfig);
                        } catch (DBException ex) {
                            throw new DBCException("Connection URL preparation error", ex);
                        }
                    }
                } else {
                    // Patch connection URL with new database name
                    newURL = PostgreUtils.updateDatabaseNameInURL(newConfig.getUrl(), databaseName);
                }
                newConfig.setUrl(newURL);
                // Also update the proxy source URL so the underlying connection targets the requested database
                String proxySourceUrl = newConfig.getProperty(DBConstants.PROP_PROXY_SOURCE_URL);
                if (proxySourceUrl != null) {
                    newConfig.setProperty(
                        DBConstants.PROP_PROXY_SOURCE_URL,
                        PostgreUtils.updateDatabaseNameInURL(proxySourceUrl, databaseName)
                    );
                }
                pgConnection = super.openConnection(monitor, context, newConfig, purpose);
            } else {
                pgConnection = super.openConnection(monitor, context, conConfig, purpose);
            }
        } catch (DBCException e) {
            DBPConnectionConfiguration retryConfig = this.getSSLClientKeyManager().prepareRetryConfiguration(monitor, conConfig, e);
            if (retryConfig != null) {
                return this.openConnection(monitor, context, retryConfig, purpose);
            }

            throw e;
        } finally {
            if (isNeedToReplaceLegacyTimezone() && legacyTimezoneOverridden != null) {
                TimezoneRegistry.setDefaultZone(ZoneId.of(currentTimezoneId), false);
            }
        }

        if (getServerType().supportsClientInfo() && !getContainer().getPreferenceStore().getBoolean(ModelPreferences.META_CLIENT_NAME_DISABLE)) {
            // Provide client info. Not supported by Redshift?
            try {
                pgConnection.setClientInfo(JDBCConstants.APPLICATION_NAME_CLIENT_PROPERTY, DBUtils.getClientApplicationName(getContainer(), context, purpose));
            } catch (Throwable e) {
                // just ignore
                log.debug(e);
            }
        }

        return pgConnection;
    }

    @Override
    public <T> T getAdapter(@NotNull Class<T> adapter) {
        if (adapter == DBSStructureAssistant.class) {
            return adapter.cast(new PostgreStructureAssistant(this));
        } else if (adapter == DBCServerOutputReader.class) {
            return adapter.cast(new PostgreServerOutputReader());
        } else if (adapter == DBAServerSessionManager.class) {
            return adapter.cast(new PostgreSessionManager(this));
        } else if (adapter == DBCQueryPlanner.class) {
            return adapter.cast(new PostgreQueryPlaner(this));
        } else if (adapter == SQLPlanResultReader.class) {
            return adapter.cast(new PostgreExplainResultReader(this));
        } else if (adapter == DBSDataBulkLoader.class) {
            if (getServerType().supportsCopyFromStdIn()) {
                return adapter.cast(new PostgreCopyLoader(this));
            }
        } else if (adapter == DBAUserPasswordManager.class) {
            if (getServerType().supportsAlterUserChangePassword()) {
                return adapter.cast(new PostgresUserPasswordManager(this));
            }
        }
        return super.getAdapter(adapter);
    }

    /**
     * pgjdbc reads with a cursor only with a fetch size in manual commit, and receives the whole result in execute
     * otherwise. A canceled statement aborts the transaction, and the cursor with it. Another driver (Redshift) is not known
     * to do so.
     */
    @NotNull
    @Override
    public JDBCResultReading getResultReading(@Nullable Statement statement) throws SQLException {
        if (statement == null) {
            return JDBCResultReading.RECEIVED;
        }
        if (!statement.getClass().getName().startsWith(PGJDBC_PACKAGE)) {
            return super.getResultReading(statement);
        }
        return statement.getFetchSize() > 0 && !statement.getConnection().getAutoCommit()
            ? JDBCResultReading.ENDED_BY_CANCEL : JDBCResultReading.RECEIVED;
    }

    @Override
    public boolean cancelCurrentExecution(@NotNull Connection connection, @Nullable Thread connectionThread) throws DBException {
        try {
            BeanUtils.invokeObjectMethod(connection, "cancelQuery");
            return true;
        } catch (Throwable e) {
            throw new DBDatabaseException("Can't cancel connection query", e, this);
        }

    }

    @Nullable
    @Override
    public DBSDataType resolveDataType(@NotNull DBRProgressMonitor monitor, @NotNull String typeFullName) throws DBException {
        DBSDataType dataType = super.resolveDataType(monitor, typeFullName);
        if (dataType != null) {
            return dataType;
        }
        return PostgreUtils.resolveTypeFullName(monitor, this, typeFullName);
    }

    @NotNull
    @Override
    public Collection<PostgreDataType> getLocalDataTypes()
    {
        return getDefaultInstance().getLocalDataTypes();
    }

    @Nullable
    @Override
    public PostgreDataType getLocalDataType(String typeName)
    {
        return getDefaultInstance().getLocalDataType(typeName);
    }

    @Nullable
    @Override
    public DBSDataType getLocalDataType(int typeID) {
        return getDefaultInstance().getLocalDataType(typeID);
    }

    @NotNull
    @Override
    public DBPDataKind resolveDataKind(@NotNull String typeName, int valueType) {
        return PostgreConstants.TYPE_RECORD.equals(typeName) ? DBPDataKind.STRUCT : super.resolveDataKind(typeName, valueType);
    }

    @NotNull
    @Override
    public String getDefaultDataTypeName(@NotNull DBPDataKind dataKind) {
        return getDefaultInstance().getDefaultDataTypeName(dataKind);
    }

    @Override
    public boolean hasDefaultInstance() {
        return databaseCache != null && !databaseCache.getCachedObjects().isEmpty();
    }

    @NotNull
    @Override
    public PostgreDatabase getDefaultInstance() {
        PostgreDatabase defDatabase = databaseCache.getCachedObject(activeDatabaseName);
        if (defDatabase == null) {
            defDatabase = databaseCache.getCachedObject(PostgreConstants.DEFAULT_DATABASE);
        }
        if (defDatabase == null) {
            final List<PostgreDatabase> allDatabases = databaseCache.getCachedObjects();
            if (allDatabases.isEmpty()) {
                // Looks like we are not connected or in connection process right now - no instance then
                throw new IllegalStateException("No databases found on the server");
            }
            defDatabase = allDatabases.get(0);
        }
        return defDatabase;
    }

    @NotNull
    @Override
    public List<PostgreDatabase> getAvailableInstances() {
        List<PostgreDatabase> listed = databaseCache.getCachedObjects();
        if (droppedDatabases.isEmpty()) {
            return listed;
        }
        // Their sessions are closed with the connection, and are asked about like the others
        List<PostgreDatabase> instances = new ArrayList<>(listed);
        for (PostgreDatabase database : droppedDatabases) {
            if (database.getAllContexts().length > 0) {
                instances.add(database);
            }
        }
        return instances;
    }

    /**
     * Takes a database that the server has no longer out of the list. No session is closed or moved: a query window in it
     * gets the server's error, and works again in the same object once the database is created again and listed
     * ({@link #reloadDatabases}).
     */
    void removeDatabase(@NotNull PostgreDatabase database) {
        databaseCache.removeObject(database, false);
        if (database.getAllContexts().length > 0 && !droppedDatabases.contains(database)) {
            droppedDatabases.add(database);
        }
    }

    void setActiveDatabase(PostgreDatabase newDatabase, DBCExecutionContext context) {
        final PostgreDatabase oldDatabase = getDefaultInstance();
        if (oldDatabase == newDatabase) {
            return;
        }

        activeDatabaseName = newDatabase.getName();

        // Notify UI
        DBUtils.fireObjectSelect(oldDatabase, false, context);
        DBUtils.fireObjectSelect(newDatabase, true, context);
    }

    public List<String> getTemplateDatabases(DBRProgressMonitor monitor) throws DBException {
        try (JDBCSession session = DBUtils.openMetaSession(monitor, this, "Load template databases")) {
            try (PreparedStatement dbStat = session.prepareStatement("SELECT db.datname FROM pg_catalog.pg_database db WHERE datistemplate")) {
                try (ResultSet resultSet = dbStat.executeQuery()) {
                    List<String> dbNames = new ArrayList<>();
                    while (resultSet.next()) {
                        dbNames.add(resultSet.getString(1));
                    }
                    return dbNames;
                }
            }
        } catch (Exception e) {
            throw new DBException("Error reading template databases", e);
        }
    }

    public PostgreServerExtension getServerType() {
        if (serverExtension == null) {
            PostgreServerType serverType = getType();

            try {
                serverExtension = serverType.createServerExtension(this);
            } catch (Throwable e) {
                log.error("Can't determine server type", e);
                serverExtension = new PostgreServerPostgreSQL(this);
            }
        }
        return serverExtension;
    }

    public PostgreServerType getType() {
        return PostgreUtils.getServerType(getContainer().getDriver());
    }

    public String getServerVersion() {
        return serverVersion;
    }

    public boolean supportsRoles() {
        return getServerType().supportsRoles() && !getContainer().getNavigatorSettings().isShowOnlyEntities() && !getContainer().getNavigatorSettings().isHideFolders();
    }

    @NotNull
    public PostgrePrivilegeType[] getSupportedPrivilegeTypes() {
        if (supportedPrivilegeTypes == null) {
            supportedPrivilegeTypes = computeSupportedPrivilegeTypes();
        }
        return supportedPrivilegeTypes;
    }

    @NotNull
    protected PostgrePrivilegeType[] computeSupportedPrivilegeTypes() {
        PostgrePrivilegeType[] types = {
            PostgrePrivilegeType.SELECT,
            PostgrePrivilegeType.INSERT,
            PostgrePrivilegeType.UPDATE,
            PostgrePrivilegeType.DELETE,
            PostgrePrivilegeType.TRUNCATE,
            PostgrePrivilegeType.REFERENCES,
            PostgrePrivilegeType.TRIGGER,
            PostgrePrivilegeType.CREATE,
            PostgrePrivilegeType.CONNECT,
            PostgrePrivilegeType.TEMPORARY,
            PostgrePrivilegeType.EXECUTE,
            PostgrePrivilegeType.USAGE
        };
        if (isServerVersionAtLeast(16, 0)) {
            types = ArrayUtils.add(PostgrePrivilegeType.class, types, PostgrePrivilegeType.MAINTAIN);
        }
        return types;
    }

    @Override
    public boolean isStatisticsCollected() {
        return !shouldShowStatistics || hasStatistics;
    }

    @Override
    public void collectObjectStatistics(@NotNull DBRProgressMonitor monitor, boolean totalSizeOnly, boolean forceRefresh) throws DBException {
        if (!shouldShowStatistics) {
            return;
        }
        
        if (hasStatistics && !forceRefresh) {
            return;
        }
        hasStatistics = true;
        if (!getServerType().supportsDatabaseSize()) {
            return;
        }
        try (JDBCSession session = DBUtils.openMetaSession(monitor, this, "Load table status")) {
            Collection<PostgreDatabase> databases = getDatabases();
            try (JDBCPreparedStatement dbStat = session.prepareStatement(
                "SELECT db.datname,pg_database_size(db.oid) FROM pg_catalog.pg_database db " +
                    (databases.size() == 1 ? "WHERE db.oid=?" : "")))
            {
                if (databases.size() == 1) {
                    dbStat.setLong(1, databases.iterator().next().getObjectId());
                }
                try (JDBCResultSet dbResult = dbStat.executeQuery()) {
                    while (dbResult.next()) {
                        String dbName = JDBCUtils.safeGetString(dbResult, 1);
                        long dbSize = dbResult.getLong(2);
                        PostgreDatabase database = getDatabase(dbName);
                        if (database != null) {
                            database.setDbTotalSize(dbSize);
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
    public boolean isConnectionRefreshing() {
        return isConnectionRefreshing;
    }

    private static class DatabaseCache extends SimpleObjectCache<PostgreDataSource, PostgreDatabase> {
    }

    static class SettingCache extends JDBCObjectLookupCache<PostgreDataSource, PostgreSetting> {
        @NotNull
        @Override
        public JDBCStatement prepareLookupStatement(@NotNull JDBCSession session, @NotNull PostgreDataSource owner, @Nullable PostgreSetting object, @Nullable String objectName) throws SQLException {
            if (object != null || objectName != null) {
                final JDBCPreparedStatement dbStat = session.prepareStatement("select * from pg_catalog.pg_settings where name=?");
                dbStat.setString(1, object != null ? object.getName() : objectName);
                return dbStat;
            }

            return session.prepareStatement("select * from pg_catalog.pg_settings");
        }

        @Nullable
        @Override
        protected PostgreSetting fetchObject(@NotNull JDBCSession session, @NotNull PostgreDataSource owner, @NotNull JDBCResultSet dbResult) throws SQLException, DBException {
            return new PostgreSetting(owner, dbResult);
        }
    }


    private final Pattern ERROR_POSITION_PATTERN = Pattern.compile("\\n\\s*\\p{L}+\\s*: ([0-9]+)");

    @Nullable
    @Override
    public ErrorPosition[] getErrorPosition(@NotNull DBRProgressMonitor monitor, @NotNull DBCExecutionContext context, @NotNull String query, @NotNull Throwable error) {
        Throwable rootCause = CommonUtils.getRootCause(error);
        if (PostgreConstants.PSQL_EXCEPTION_CLASS_NAME.equals(rootCause.getClass().getName())) {
            try {
                Object serverErrorMessage = BeanUtils.readObjectProperty(rootCause, "serverErrorMessage");
                if (serverErrorMessage != null) {
                    Object position = BeanUtils.readObjectProperty(serverErrorMessage, "position");
                    if (position instanceof Number) {
                        ErrorPosition pos = new ErrorPosition();
                        pos.position = ((Number) position).intValue() - 1;
                        return new ErrorPosition[] {pos};
                    }
                }
            } catch (Throwable e) {
                // Something went wrong. Doesn't matter, ignore it as we are already in error handling routine
            }
        }
        String message = error.getMessage();
        if (!CommonUtils.isEmpty(message)) {
            Matcher matcher = ERROR_POSITION_PATTERN.matcher(message);
            if (matcher.find()) {
                DBPErrorAssistant.ErrorPosition pos = new DBPErrorAssistant.ErrorPosition();
                pos.position = Integer.parseInt(matcher.group(1)) - 1;
                return new ErrorPosition[] {pos};
            }
        }
        return null;
    }

    @NotNull
    @Override
    protected JDBCFactory createJdbcFactory() {
        return new PostgreJdbcFactory();
    }

    @Nullable
    @Override
    public String getServerText(@NotNull DBDComplexValue value) throws DBCException {
        if (value instanceof DBDCollection collection && collection.getComponentType() instanceof PostgreDataType elementType) {
            return PostgreArrayValueHandler.getServerText(elementType, PostgreArrayValueHandler.INSTANCE, collection);
        }
        // A record without a type of its own keeps the server's text
        return value instanceof JDBCCompositeStatic composite
            ? PostgreArrayValueHandler.getServerText(composite.getDataType(), PostgreStructValueHandler.INSTANCE, composite) : null;
    }

    @NotNull
    @Override
    public ErrorType discoverErrorType(@NotNull Throwable error) {
        String sqlState = SQLState.getStateFromException(error);
        if (sqlState != null) {
            if (PostgreConstants.EC_QUERY_CANCELED.equals(sqlState)) {
                return ErrorType.EXECUTION_CANCELED;
            } else if (PostgreConstants.ERROR_ADMIN_SHUTDOWN.equals(sqlState)) {
                return ErrorType.CONNECTION_LOST;
            } else if (PostgreConstants.ERROR_TRANSACTION_ABORTED.equals(sqlState)) {
                return ErrorType.TRANSACTION_ABORTED;
            } else if (PostgreConstants.ERROR_ACTIVE_SQL_TRANSACTION.equals(sqlState) && isPreventedInTransactionBlock(error)) {
                return ErrorType.TRANSACTION_NOT_ALLOWED;
            }
        }
        if (getServerType() instanceof DBPErrorAssistant) {
            ErrorType errorType = ((DBPErrorAssistant) getServerType()).discoverErrorType(error);
            if (errorType != null) {
                return errorType;
            }
        }

        return super.discoverErrorType(error);
    }

    /**
     * Whether the server refused the statement in its routine PreventInTransactionBlock ("VACUUM cannot run inside a
     * transaction block"), which only auto-commit avoids. SQLSTATE 25001 also reports a SET TRANSACTION after the first
     * query of a transaction (routines call_enum_check_hook, call_bool_check_hook, ImportSnapshot), and the error has no
     * vendor code: the routine field tells them apart and, unlike the message, is not translated. It is read from the first
     * SQL exception (the one whose SQLSTATE was read) through pgjdbc's ServerErrorMessage by reflection, as the driver is
     * not a bundle dependency; another driver gives no routine and so no classification.
     */
    private static boolean isPreventedInTransactionBlock(@NotNull Throwable error) {
        for (Throwable cause = error; cause != null; cause = cause.getCause()) {
            if (cause instanceof SQLException) {
                try {
                    Object serverError = BeanUtils.invokeObjectMethod(cause, "getServerErrorMessage"); //$NON-NLS-1$
                    return serverError != null && PostgreConstants.ROUTINE_PREVENT_IN_TRANSACTION_BLOCK.equals(
                        BeanUtils.invokeObjectMethod(serverError, "getRoutine")); //$NON-NLS-1$
                } catch (Throwable e) {
                    return false;
                }
            }
        }
        return false;
    }

    @NotNull
    @Override
    protected DBPDataSourceInfo createDataSourceInfo(@NotNull DBRProgressMonitor monitor, @NotNull JDBCDatabaseMetaData metaData) {
        return new PostgreDataSourceInfo(this, metaData);
    }

    @Nullable
    @Override
    public DBCQueryTransformer createQueryTransformer(@NotNull DBCQueryTransformType type) {
        if (type == DBCQueryTransformType.RESULT_SET_LIMIT) {
            return new QueryTransformerLimit(false, true);
        } else if (type == DBCQueryTransformType.FETCH_ALL_TABLE) {
            return new QueryTransformerFetchAll();
        }
        return null;
    }

    public boolean supportReadingAllDataTypes() {
        return CommonUtils.toBoolean(getContainer().getActualConnectionConfiguration().getProviderProperty(PostgreConstants.PROP_READ_ALL_DATA_TYPES));
    }

    public boolean supportsReadingKeysWithColumns() {
        return CommonUtils.toBoolean(
            getContainer().getActualConnectionConfiguration().getProviderProperty(PostgreConstants.PROP_READ_KEYS_WITH_COLUMNS));
    }

    public boolean isNeedToReplaceLegacyTimezone() {
        return CommonUtils.toBoolean(
            getContainer().getActualConnectionConfiguration().getProviderProperty(PostgreConstants.PROP_REPLACE_LEGACY_TIMEZONE));
    }

    public boolean isSupportsEnumTable() {
        return supportsEnumTable;
    }

    /**
     * Returns true if a database support pg_ctalog.reltype column. True by default.
     */
    public boolean isSupportsReltypeColumn() {
        return supportsReltypeColumn;
    }
}
