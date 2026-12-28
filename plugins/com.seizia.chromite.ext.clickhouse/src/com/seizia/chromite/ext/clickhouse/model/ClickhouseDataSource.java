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
package com.seizia.chromite.ext.clickhouse.model;

import org.jkiss.code.NotNull;
import org.jkiss.code.Nullable;
import org.jkiss.dbeaver.DBException;
import com.seizia.chromite.DBDatabaseException;
import com.seizia.chromite.Log;
import com.seizia.chromite.ModelPreferences;
import com.seizia.chromite.ext.clickhouse.ClickhouseConstants;
import com.seizia.chromite.ext.clickhouse.ClickhouseDataSourceInfo;
import com.seizia.chromite.ext.clickhouse.ClickhouseTypeParser;
import com.seizia.chromite.ext.clickhouse.model.jdbc.ClickhouseJdbcFactory;
import com.seizia.chromite.ext.generic.model.GenericDataSource;
import com.seizia.chromite.ext.generic.model.meta.GenericMetaModel;
import com.seizia.chromite.ext.generic.model.meta.GenericMetaObject;
import com.seizia.chromite.model.*;
import com.seizia.chromite.model.connection.DBPConnectionConfiguration;
import com.seizia.chromite.model.exec.DBCConnectException;
import com.seizia.chromite.model.exec.DBCException;
import com.seizia.chromite.model.exec.jdbc.*;
import com.seizia.chromite.model.impl.jdbc.JDBCExecutionContext;
import com.seizia.chromite.model.impl.jdbc.JDBCUtils;
import com.seizia.chromite.model.impl.jdbc.cache.JDBCObjectCache;
import com.seizia.chromite.model.impl.jdbc.exec.JDBCStatementImpl;
import com.seizia.chromite.model.impl.net.SSLHandlerTrustStoreImpl;
import com.seizia.chromite.model.net.DBWHandlerConfiguration;
import com.seizia.chromite.model.preferences.DBPPreferenceStore;
import com.seizia.chromite.model.runtime.DBRProgressMonitor;
import com.seizia.chromite.model.struct.DBSDataType;
import com.seizia.chromite.model.struct.DBSObject;
import com.seizia.chromite.model.struct.DBSObjectFilter;
import com.seizia.chromite.runtime.DBWorkbench;
import org.jkiss.utils.BeanUtils;
import org.jkiss.utils.CommonUtils;
import org.osgi.framework.Version;

import java.io.IOException;
import java.lang.reflect.Method;
import java.sql.Connection;
import java.sql.DatabaseMetaData;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.*;

/**
 * ClickHouse data source.
 *
 * 설계: 취소는 드라이버의 취소를 먼저 부르고, 세션이 바빠 거절되면 새 세션에서 {@code KILL QUERY}를 보낸다. 실패는 다른 DB처럼 호출자에게
 * 던진다. 삼키면 문장이 서버에서 계속 도는데 취소된 것으로 보인다. 읽기 전용 연결의 세션을 서버에서 읽기 전용으로 만들지 못하면, 드라이버가
 * {@code setReadOnly}를 거절한 다른 DB처럼 연결이 실패한다. 이미 읽기 전용인 세션은 설정을 바꿀 수 없을 뿐이므로 연다.
 *
 * 변경 이력:
 * - 2026-12-27 {@link #cancelStatementExecute}: "세션이 바쁨"이 아닌 취소 오류를 삼키지 않고, 글이 없는 오류에서 NPE를 내지 않음.
 *   {@link #fallbackForServerID}: 드라이버가 쿼리 ID를 주지 않으면 오류 (작업 786, docs/chromite/model-fixes.md "ClickHouse의 취소 오류")
 * - 2026-12-27 {@link #openConnection}: 읽기 전용으로 만들지 못한 세션을 로그만 남기고 열지 않음 (작업 788, docs/chromite/model-fixes.md
 *   "ClickHouse의 읽기 전용 연결")
 * - 2026-12-28 {@link #initSSL}: 복사한 드라이버도 원본처럼 클라이언트 인증서와 키를 보냄 (작업 954, docs/chromite/driver-copies.md)
 */
public class ClickhouseDataSource extends GenericDataSource {

    private static final Log log = Log.getLog(ClickhouseDataSource.class);

    private static Map<String, String> dataTypeMap = new HashMap<>();
    private final TableEnginesCache engineCache = new TableEnginesCache();
    // output_format_binary_write_json_as_string was introduced in ClickHouse 24.10.
    private static final Version JSON_AS_STRING_MIN_VERSION = new Version(24, 10, 0);
    // Driver methods used to enable JSON-as-string serialization. Resolved once (the driver class does not
    // change during a data source's lifetime) and reused, so we don't re-resolve on every connection.
    private Method getDefaultQuerySettingsMethod;
    private Method serverSettingMethod;
    private Method setDefaultQuerySettingsMethod;

    static {
        dataTypeMap.put(String.class.getName(), "String");
        dataTypeMap.put(Integer.class.getName(), "Int32");
        dataTypeMap.put(Long.class.getName(), "Int64");
        dataTypeMap.put(Short.class.getName(), "Int16");
        dataTypeMap.put(Byte.class.getName(), "Int8");
        dataTypeMap.put(Float.class.getName(), "Float32");
        dataTypeMap.put(Double.class.getName(), "Float64");
        dataTypeMap.put(Date.class.getName(), "DateTime");

    }

    public ClickhouseDataSource(DBRProgressMonitor monitor, DBPDataSourceContainer container, GenericMetaModel metaModel)
        throws DBException
    {
        super(monitor, container, metaModel, new ClickhouseSQLDialect());
        engineCache.getAllObjects(monitor, this);
    }

    List<ClickhouseTableEngine> getTableEngines() {
        return engineCache.getCachedObjects();
    }

    ClickhouseTableEngine getEngineByName(@NotNull String engineName) {
        return engineCache.getCachedObject(engineName);
    }

    @NotNull
    @Override
    protected Properties getAllConnectionProperties(
        @NotNull DBRProgressMonitor monitor,
        @Nullable JDBCExecutionContext context,
        @NotNull String purpose,
        @NotNull DBPConnectionConfiguration connectionInfo
    ) throws DBCException {
        Properties properties = super.getAllConnectionProperties(monitor, context, purpose, connectionInfo);
        if (!CommonUtils.toBoolean(properties.getProperty(ClickhouseConstants.PROP_USE_SERVER_TIME_ZONE)) &&
            !CommonUtils.toBoolean(properties.getProperty(ClickhouseConstants.PROP_USE_TIME_ZONE))
        ) {
            DBPPreferenceStore preferenceStore = DBWorkbench.getPlatform().getPreferenceStore();
            String customTimeZone = preferenceStore.getString(ModelPreferences.CLIENT_TIMEZONE);
            if (customTimeZone.equals(DBConstants.DEFAULT_TIMEZONE)) {
                customTimeZone = TimeZone.getDefault().getID();
            }
            properties.put(ClickhouseConstants.PROP_USE_TIME_ZONE, customTimeZone);
        }
        properties.put(ClickhouseConstants.PROP_IGNORE_UNKNOWN_CONFIG_KEY, "true");


        final DBWHandlerConfiguration sslConfig = getContainer().getActualConnectionConfiguration().getHandler("clickhouse-ssl");

        if (sslConfig != null && sslConfig.isEnabled()) {
            try {
                initSSL(monitor, properties, sslConfig);
            } catch (Exception e) {
                throw new DBCException("Error configuring SSL certificates", e);
            }
        }

        configureSession(properties);

        return properties;
    }

    private void initSSL(DBRProgressMonitor monitor, Properties properties, DBWHandlerConfiguration sslConfig) throws DBException {
        monitor.subTask("Initialising SSL configuration");
        properties.put(ClickhouseConstants.SSL_PARAM, "true");
        try {
            if (getContainer().getDriver().matchesId("com_clickhouse")) {
                if (DBWorkbench.isDistributed() || DBWorkbench.getPlatform().getApplication().isMultiuser()) {
                    String clientCertProp =
                        sslConfig.getSecureProperty(SSLHandlerTrustStoreImpl.PROP_SSL_CLIENT_CERT_VALUE);
                    if (!CommonUtils.isEmpty(clientCertProp)) {
                        properties.put(ClickhouseConstants.SSL_PATH, saveCertificateToFile(clientCertProp));
                    }
                    String clientKeyProp = sslConfig.getSecureProperty(SSLHandlerTrustStoreImpl.PROP_SSL_CLIENT_KEY_VALUE);
                    if (!CommonUtils.isEmpty(clientKeyProp)) {
                        properties.put(ClickhouseConstants.SSL_KEY_PASSWORD, saveCertificateToFile(clientKeyProp));
                    }
                } else {
                    properties.put(ClickhouseConstants.SSL_PATH,
                        sslConfig.getStringProperty(SSLHandlerTrustStoreImpl.PROP_SSL_CLIENT_CERT)
                    );
                    properties.put(ClickhouseConstants.SSL_KEY_PASSWORD,
                        sslConfig.getStringProperty(SSLHandlerTrustStoreImpl.PROP_SSL_CLIENT_KEY)
                    );
                }
                properties.put(ClickhouseConstants.SSL_MODE,
                    sslConfig.getStringProperty(ClickhouseConstants.SSL_MODE_CONF)
                );
            } else {
                // Old clickhouse used lowercase for sslmode, we should send it in the lowercase
                String mode = sslConfig.getStringProperty(ClickhouseConstants.SSL_MODE_CONF);
                if (mode != null) {
                    properties.put(ClickhouseConstants.SSL_MODE, mode.toLowerCase());
                }
            }
            if (DBWorkbench.isDistributed() || DBWorkbench.getPlatform().getApplication().isMultiuser()) {
                String caCertProp = sslConfig.getSecureProperty(SSLHandlerTrustStoreImpl.PROP_SSL_CA_CERT_VALUE);
                if (!CommonUtils.isEmpty(caCertProp)) {
                    properties.put(ClickhouseConstants.SSL_ROOT_CERTIFICATE, saveCertificateToFile(caCertProp));
                }
            } else {
                properties.put(ClickhouseConstants.SSL_ROOT_CERTIFICATE,
                    sslConfig.getStringProperty(SSLHandlerTrustStoreImpl.PROP_SSL_CA_CERT)
                );
            }
        } catch (IOException e) {
            throw new DBException("Can not configure SSL", e);
        }
    }

    private void configureSession(@NotNull Properties properties) {
        properties.put(ClickhouseConstants.CLICKHOUSE_SETTING_SESSION_ID, "sess_" + UUID.randomUUID());
    }

    // Canceling
    @Override
    public void cancelStatementExecute(@NotNull DBRProgressMonitor monitor, @NotNull JDBCStatement statement) throws DBException {
        try {

            super.cancelStatementExecute(monitor, statement);
        } catch (Throwable ex) {
            if (CommonUtils.notEmpty(ex.getMessage()).contains(ClickhouseConstants.SESSION_BUSY_ERROR_CODE_MESSAGE)) {
                fallbackForServerID(monitor, statement);
            } else if (ex instanceof DBException dbe) {
                throw dbe;
            } else {
                // The callers that cancel several statements go on to the next one only after a DBException
                throw new DBDatabaseException("Error during cancelling query", ex, this);
            }
        }
    }

    // same session_id will lead to impossibility of cancelling the query, because the session is already busy...
    // So we need to temporarily create a new one
    protected void fallbackForServerID(@NotNull DBRProgressMonitor monitor, @NotNull JDBCStatement statement) throws DBCException {
        try (Connection connection = openConnection(monitor, statement.getConnection().getExecutionContext(), "Close Query")) {
            try (Statement dbStat = connection.createStatement()) {
                Statement original = ((JDBCStatementImpl) statement).getOriginal();
                String getLastQueryId = (String) BeanUtils.invokeObjectDeclaredMethod(
                    original,
                    ClickhouseConstants.DRIVER_GET_LAST_QUERY_METHOD,
                    new Class[0],
                    new Object[0]
                );
                if (CommonUtils.isEmpty(getLastQueryId)) {
                    // KILL QUERY without an ID finds no query and succeeds
                    throw new DBCException("The driver does not tell the ID of the query");
                }
                dbStat.execute("KILL QUERY WHERE query_id='%s'".formatted(getLastQueryId));
            }
        } catch (Throwable e) {
            throw new DBCException("Error during cancelling query", e);
        }
    }

    @Override
    protected synchronized void readDatabaseServerVersion(Connection session, DatabaseMetaData metaData) {
        if (databaseVersion == null) {
            try {
                String version = JDBCUtils.executeQuery(session, "SELECT VERSION()");
                if (version != null) {
                    databaseVersion = new Version(version);
                }
            } catch (Throwable e) {
                log.error("Error determining server version", e);
            }
            if (databaseVersion == null) {
                super.readDatabaseServerVersion(session, metaData);
            }
        }
    }

    @Nullable
    @Override
    public DBSDataType getLocalDataType(@Nullable String typeName) {
        return super.getLocalDataType(ClickhouseTypeParser.getTypeNameWithoutModifiers(typeName));
    }

    @Nullable
    @Override
    public DBSDataType resolveDataType(@NotNull DBRProgressMonitor monitor, @NotNull String typeFullName) throws DBException {
        String shortName = dataTypeMap.get(typeFullName);
        if (shortName != null) {
            typeFullName = shortName;
        }
        if (ClickhouseTypeParser.isComplexType(typeFullName)) {
            final DBSDataType type = ClickhouseTypeParser.getType(monitor, this, typeFullName);
            if (type != null) {
                return type;
            }
        }

        DBSDataType type = super.resolveDataType(monitor, typeFullName);
        if (type != null) {
            return type;
        }

        // As a last resort, try to find the type without modifiers
        String baseTypeName = ClickhouseTypeParser.getTypeNameWithoutModifiers(typeFullName);
        return super.resolveDataType(monitor, baseTypeName);
    }

    @NotNull
    @Override
    public String getDefaultDataTypeName(@NotNull DBPDataKind dataKind) {
        switch (dataKind) {
            case STRING:
                return ClickhouseConstants.DATA_TYPE_STRING;
            default:
                return super.getDefaultDataTypeName(dataKind);
        }
    }

    @NotNull
    @Override
    protected DBPDataSourceInfo createDataSourceInfo(@NotNull DBRProgressMonitor monitor, @NotNull JDBCDatabaseMetaData metaData) {
        return new ClickhouseDataSourceInfo(metaData);
    }

    @Override
    public List<String> getCatalogsNames(
        @NotNull DBRProgressMonitor monitor,
        @NotNull JDBCDatabaseMetaData metaData,
        GenericMetaObject catalogObject,
        @Nullable DBSObjectFilter catalogFilters
    ) throws DBException {
        // We use custom catalog read because of https://github.com/ClickHouse/clickhouse-java/issues/1921
        try (JDBCSession session = DBUtils.openMetaSession(monitor, this, "Read Clickhouse databases")) {
            try (JDBCStatement dbStat = session.createStatement()) {
                try (JDBCResultSet dbResults = dbStat.executeQuery("SHOW DATABASES")) {
                    List<String> catalogNames = new ArrayList<>();
                    while (dbResults.next()) {
                        String catalogName = dbResults.getString(1);
                        if (catalogFilters == null || catalogFilters.matches(catalogName)) {
                            catalogNames.add(catalogName);
                            monitor.subTask("Extract catalogs - " + catalogName);
                        } else {
                            catalogsFiltered = true;
                        }
                    }
                    return catalogNames;
                }
            }
        } catch (SQLException e) {
            log.debug(e);
            return super.getCatalogsNames(monitor, metaData, catalogObject, catalogFilters);
        }
    }

    @NotNull
    @Override
    public JDBCFactory getJdbcFactory() {
        return new ClickhouseJdbcFactory();
    }

    @Override
    public boolean isOmitCatalog() {
        return isDriverVersionAtLeast(0, 8);
    }

    @NotNull
    @Override
    public DBPDataKind resolveDataKind(@NotNull String typeName, int valueType) {
        if (typeName.startsWith(ClickhouseConstants.DATA_TYPE_ARRAY)) {
            return DBPDataKind.ARRAY;
        } else if (typeName.startsWith(ClickhouseConstants.DATA_TYPE_TUPLE)) {
            return DBPDataKind.STRUCT;
        } else if (typeName.equalsIgnoreCase(ClickhouseConstants.DATA_TYPE_JSON)) {
            // Render JSON columns through the JSON content viewer/editor (see ClickhouseJSONValueHandler).
            // Exact match only: parameterized JSON(...) and Nullable(JSON)/Array(JSON)/Map(_,JSON) stay UNKNOWN.
            return DBPDataKind.CONTENT;
        }
        return super.resolveDataKind(typeName, valueType);
    }

    boolean isSupportTableComments() {
        return isServerVersionAtLeast(21, 6);
    }

    static class TableEnginesCache extends JDBCObjectCache<ClickhouseDataSource, ClickhouseTableEngine> {

        TableEnginesCache() {
            setListOrderComparator(DBUtils.nameComparator());
        }

        @NotNull
        @Override
        protected JDBCStatement prepareObjectsStatement(
            @NotNull JDBCSession session,
            @NotNull ClickhouseDataSource clickhouseDataSource) throws SQLException {
            return session.prepareStatement("SELECT name FROM system.table_engines");
        }
        
        @Override
        protected void detectCaseSensitivity(DBSObject object) {
            this.setCaseSensitive(true);
        }

        @Nullable
        @Override
        protected ClickhouseTableEngine fetchObject(
            @NotNull JDBCSession session,
            @NotNull ClickhouseDataSource clickhouseDataSource,
            @NotNull JDBCResultSet dbResult) {

            final String engineName = JDBCUtils.safeGetString(dbResult, 1);
            if (CommonUtils.isNotEmpty(engineName)) {
                return new ClickhouseTableEngine(engineName, clickhouseDataSource);
            }
            return null;
        }
    }

    @Override
    protected boolean isConnectionReadOnlyBroken() {
        return isDriverVersionAtLeast(0, 8);
    }

    @Override
    protected Connection openConnection(@NotNull DBRProgressMonitor monitor, @Nullable JDBCExecutionContext context, @NotNull String purpose) throws DBCException {
        Connection connection = super.openConnection(monitor, context, purpose);

        if (getContainer().isConnectionReadOnly() && isConnectionReadOnlyBroken()) {
            try (Statement stmt = connection.createStatement()) {
                stmt.execute("SET readonly=1");
            } catch (Exception e) {
                // The server refuses the change in a session that is read-only already, by the user's profile (1 or 2)
                if (getReadOnlyMode(connection) == 0) {
                    try {
                        connection.close();
                    } catch (Exception closeError) {
                        log.debug("Can't close the connection", closeError);
                    }
                    throw new DBCConnectException(e.getMessage(), e, this);
                }
                log.debug("The session is read-only already: " + e.getMessage());
            }
        }

        enableJsonStringSerialization(connection);

        return connection;
    }

    /**
     * Makes the driver serialize {@code JSON} columns as canonical JSON strings, so that
     * {@code getString()} returns valid JSON instead of a flattened {@code java.util.Map}. This is what
     * lets the JSON content viewer/editor render those columns (see {@code ClickhouseJSONValueHandler}).
     * <p>
     * The {@code output_format_binary_write_json_as_string} setting is applied through the driver's own
     * default query settings rather than a {@code SET} statement: a server-side {@code SET} changes the
     * wire format without the driver knowing, which desynchronizes its binary reader. The setting is only
     * applied when the server actually exposes it, so connecting to servers that predate it is unaffected.
     */
    private void enableJsonStringSerialization(@NotNull Connection connection) {
        if (!isJsonStringSerializationSupported(connection) || getReadOnlyMode(connection) == 1) {
            return;
        }
        try {
            if (getDefaultQuerySettingsMethod == null) {
                getDefaultQuerySettingsMethod = connection.getClass()
                    .getMethod(ClickhouseConstants.DRIVER_GET_DEFAULT_QUERY_SETTINGS_METHOD);
            }
            Object querySettings = getDefaultQuerySettingsMethod.invoke(connection);
            if (serverSettingMethod == null) {
                serverSettingMethod = querySettings.getClass()
                    .getMethod(ClickhouseConstants.DRIVER_SERVER_SETTING_METHOD, String.class, String.class);
                setDefaultQuerySettingsMethod = connection.getClass()
                    .getMethod(ClickhouseConstants.DRIVER_SET_DEFAULT_QUERY_SETTINGS_METHOD, querySettings.getClass());
            }
            serverSettingMethod.invoke(querySettings, ClickhouseConstants.SETTING_JSON_AS_STRING, "1");
            setDefaultQuerySettingsMethod.invoke(connection, querySettings);
        } catch (Throwable e) {
            log.debug("Can't enable JSON string serialization for ClickHouse JSON columns", e);
        }
    }

    /**
     * Whether the connected server is new enough to expose the
     * {@code output_format_binary_write_json_as_string} setting (introduced in ClickHouse 24.10). The
     * version is taken from the already-open connection, so it is available even for the very first
     * connection (before the data source caches the server version) and needs no access to
     * {@code system.settings}, which may be restricted or fail for some users.
     */
    private boolean isJsonStringSerializationSupported(@NotNull Connection connection) {
        try {
            String serverVersion = connection.getMetaData().getDatabaseProductVersion();
            return new Version(serverVersion).compareTo(JSON_AS_STRING_MIN_VERSION) >= 0;
        } catch (Throwable e) {
            log.debug("Can't determine ClickHouse server version for JSON rendering", e);
            return false;
        }
    }

    /**
     * The session's {@code readonly} setting, 0 if it can't be read. With 1 the server rejects any setting change, so forcing
     * {@code output_format_binary_write_json_as_string} would fail every query; with 2 only {@code readonly} can't change.
     */
    private int getReadOnlyMode(@NotNull Connection connection) {
        try (Statement stmt = connection.createStatement()) {
            try (ResultSet rs = stmt.executeQuery("SELECT getSetting('readonly')")) { //$NON-NLS-1$
                return rs.next() ? rs.getInt(1) : 0;
            }
        } catch (Throwable e) {
            log.debug("Can't determine ClickHouse readonly mode", e);
            return 0;
        }
    }
}
