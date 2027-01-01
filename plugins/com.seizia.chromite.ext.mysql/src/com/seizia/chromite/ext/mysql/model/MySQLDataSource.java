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
import com.seizia.chromite.ModelPreferences;
import com.seizia.chromite.ext.mysql.MySQLConstants;
import com.seizia.chromite.ext.mysql.MySQLDataSourceProvider;
import com.seizia.chromite.ext.mysql.MySQLMessages;
import com.seizia.chromite.ext.mysql.data.MySQLSessionZone;
import com.seizia.chromite.ext.mysql.model.plan.MySQLPlanAnalyser;
import com.seizia.chromite.ext.mysql.model.session.MySQLSessionManager;
import com.seizia.chromite.model.*;
import com.seizia.chromite.model.access.DBAPasswordChangeInfo;
import com.seizia.chromite.model.access.DBAuthUtils;
import com.seizia.chromite.model.admin.sessions.DBAServerSessionManager;
import com.seizia.chromite.model.app.DBACertificateStorage;
import com.seizia.chromite.model.connection.DBPConnectionConfiguration;
import com.seizia.chromite.model.connection.DBPDriver;
import com.seizia.chromite.model.data.DBDSessionZone;
import com.seizia.chromite.model.exec.DBCException;
import com.seizia.chromite.model.exec.DBCExecutionContext;
import com.seizia.chromite.model.exec.DBCQueryTransformType;
import com.seizia.chromite.model.exec.DBCQueryTransformer;
import com.seizia.chromite.model.exec.jdbc.*;
import com.seizia.chromite.model.exec.plan.DBCQueryPlanner;
import com.seizia.chromite.model.gis.GisConstants;
import com.seizia.chromite.model.gis.SpatialDataProvider;
import com.seizia.chromite.model.impl.jdbc.*;
import com.seizia.chromite.model.impl.jdbc.cache.JDBCBasicDataTypeCache;
import com.seizia.chromite.model.impl.jdbc.cache.JDBCObjectCache;
import com.seizia.chromite.model.impl.jdbc.struct.JDBCDataType;
import com.seizia.chromite.model.impl.net.SSLConstants;
import com.seizia.chromite.model.impl.net.SSLHandlerTrustStoreImpl;
import com.seizia.chromite.model.impl.sql.QueryTransformerLimit;
import com.seizia.chromite.model.meta.Association;
import com.seizia.chromite.model.net.DBWHandlerConfiguration;
import com.seizia.chromite.model.net.DBWUtils;
import com.seizia.chromite.model.runtime.DBRProgressMonitor;
import com.seizia.chromite.model.sql.SQLDialect;
import com.seizia.chromite.model.sql.SQLHelpProvider;
import com.seizia.chromite.model.sql.SQLState;
import com.seizia.chromite.model.sql.SQLUtils;
import com.seizia.chromite.model.struct.DBSDataType;
import com.seizia.chromite.model.struct.DBSObject;
import com.seizia.chromite.model.struct.DBSObjectFilter;
import com.seizia.chromite.model.struct.DBSStructureAssistant;
import com.seizia.chromite.model.struct.rdb.DBSIndexType;
import com.seizia.chromite.runtime.DBWorkbench;
import org.jkiss.utils.CommonUtils;
import org.osgi.framework.Version;

import java.net.MalformedURLException;
import java.nio.file.Path;
import java.sql.*;
import java.util.*;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * GenericDataSource
 *
 * 설계(SSL): CA 인증서가 없으면 드라이버에 빈 신뢰 저장소가 넘어가, 서버 인증서 확인이 켜져 있으면 연결이 늘
 * "the trustAnchors parameter must be non-empty"로 실패한다. 그 문구는 무엇을 바꿔야 하는지 말하지 않아 연결 전에
 * "CA 인증서를 지정하거나 확인을 끄라"는 오류로 멈춘다.
 *
 * 변경 이력:
 * - 2026-11-12 서버 인증서 확인 + CA 인증서 없음을 연결 전에 알림(앱 변경 #81)
 * - 2026-11-22 {@link #discoverErrorType}: 1317(KILL QUERY로 멈춘 문장)과 MySQL Connector/J의 자기 취소 예외를 실행 취소로 알림.
 *   진행 창에서 사용자가 누른 취소가 오류 창으로 보이지 않게 한다. 1317은 다른 세션의 KILL QUERY도 같으므로 취소를 요청했는지
 *   아는 쪽만 사용자의 취소로 본다. 시간 초과(MariaDB 1969, MySQL 3024, Connector/J의 시간 초과 예외)는 분류하지 않는다
 *   (앱 변경 #169, docs/chromite/swing-frontend.md "DB별 취소 오류의 분류")
 * - 2026-11-25 {@link #initializeContextState}: 읽기 전용 연결에서 원본 세션이 있는 세션(Invalidate/Reconnect)을 열 때 DB 목록을 다시 읽지 않음.
 *   배타 잠금 아래에서 목록 캐시를 기다릴 수 있었다(앱 변경 #186, docs/chromite/cancel-busy-connection.md "세션을 다시 열 때의 교착")
 * - 2026-11-25 {@link #initializeContextState}: 다시 열거나 새로 여는 세션의 현재 DB를 원본 세션이 가진 이름으로 정함
 *   ({@link MySQLExecutionContext#setCurrentDatabaseFrom}). DB 개체를 목록에서 찾지 못하면 아무것도 하지 않아, Invalidate/Reconnect로
 *   다시 연 세션이 옛 이름을 가진 채 DB 없이 실행했다(docs/chromite/swing-sql-editor-session-ui.md "다시 연결 뒤의 DB")
 * - 2026-12-20 {@link #supportsViewTableUsage}: 뷰 관리자가 뷰를 읽는 뷰를 어디서 읽을지 정함(결함 533, docs/chromite/table-list-ddl.md)
 * - 2026-12-26 {@link #initialize}가 DB·엔진·문자 집합·플러그인 목록을 다 읽은 뒤에 바꿈. 새로 고침이 먼저 비워서 그동안 DB가 하나도 없는 것처럼
 *   보였고, 실패하거나 취소하면 빈 채로 남았다 (작업 750, docs/chromite/generic-refresh.md "MySQL·MariaDB")
 * - 2026-12-26 {@link #initialize}가 MariaDB에서 공간 데이터 형식 8개를 새로 고칠 때마다 목록에 다시 더하지 않음
 *   (작업 752, docs/chromite/generic-refresh.md "MariaDB의 공간 데이터 형식")
 * - 2026-12-26 {@link #getResultReading}: 행을 조금씩 받는 읽기 중에는 다른 세션의 문장이 기다린다 (작업 746, docs/chromite/transactions.md
 *   "다른 세션이 결과를 읽는 동안")
 * - 2026-12-27 {@link #openConnection}: MariaDB의 만료된 암호 확인이 실패하면 연 연결을 닫음. 실패하거나 암호를 바꾸고 다시 열 때마다 서버에 세션이
 *   남았다 (작업 793, docs/chromite/connection-lifecycle.md "열다가 실패한 연결")
 * - 2026-12-27 {@link #initializeContextState}: 읽기 전용 연결의 세션도 원본 세션의 DB를 받음. 읽기 전용 세션에서 USE를 거절하던 드라이버 때문에
 *   건너뛰었고, 다시 연 쿼리 창이 알림 없이 연결 설정의 DB에서 실행했다 (작업 792, docs/chromite/swing-sql-editor-session-ui.md
 *   "읽기 전용 연결의 다시 연결 뒤의 DB")
 * - 2026-12-27 {@link #isMariaDBServer}: 서버에 대한 물음을 드라이버가 아니라 서버로 정함. MariaDB 드라이버로 연결한 MySQL 8에서 잠금 탭, 복제, 오류
 *   로그가 실패하고 CHECK 제약과 생성 열의 식이 보이지 않았다 (작업 824, docs/chromite/mysql-server-kind.md)
 * - 2026-12-27 {@link #loadSharedCollations}: MariaDB의 uca1400 정렬 규칙도 읽음. 그런 열의 다른 것을 고치면 문자 집합이 테이블의 것으로 바뀌었다
 *   (작업 876, docs/chromite/model-fixes.md "MariaDB의 uca1400 정렬 규칙")
 * - 2026-12-27 {@link #discoverErrorType}: 고유 키 위반은 오류 번호로 앎. SQLSTATE 23000은 다른 제약 위반에도 온다 (작업 915,
 *   docs/chromite/swing-data-transfer.md "고유 키를 어기는 행만 건너뛰기")
 * - 2026-12-27 {@link #countsRowLockWaits}: 성능 보고가 잠금 대기를 따로 보일 수 있는 서버. 버전 뒤에 글이 없는 서버(8.0.28)의 끝 숫자를 잘라
 *   읽던 것(8.0.2)도 고침 (작업 938, docs/chromite/performance-report.md)
 * - 2026-12-28 {@link CatalogCache}: 기본 데이터베이스만 보이는 연결이 그 이름 그대로 찾음. LIKE여서 app_1이 app21도 보였다 (작업 986,
 *   docs/chromite/navigator-refresh-dropped-object.md)
 * - 2026-12-28 {@link #isMetadataReadWhole}: 앱의 목록을 실행할 때 한 번에 받음 (작업 1089, docs/chromite/transactions.md)
 * - 2026-12-28 {@link #isDefaultWrittenAsSql}: 열의 기본값을 어떤 글로 알려 주는 서버인지 (작업 1102, docs/chromite/model-fixes.md
 *   "MySQL·MariaDB 열의 기본값")
 * - 2026-12-29 다른 연결이 만든 데이터베이스의 테이블도 결과에서 편집되게 함: 없는 이름이면 목록을 다시 읽음 (작업 1183,
 *   docs/chromite/swing-grid-editing.md "다른 연결이 만든 테이블의 결과")
 * - 2026-12-30 세션의 시간대를 읽는 어댑터({@link DBDSessionZone.Reader})와 {@link #supportsTimestampOffsets} (작업 1359,
 *   docs/chromite/swing-data-transfer.md "MySQL과 MariaDB의 TIMESTAMP")
 * - 2026-12-30 {@link #getLoginGrants}: 로그인이 볼 수 있는 것을 연결마다 한 번 읽음 (작업 1370, docs/chromite/unread-table-parts.md
 *   "권한으로 가려진 열과 CHECK")
 */
public class MySQLDataSource extends JDBCDataSource implements DBPObjectStatisticsCollector {
    private static final Log log = Log.getLog(MySQLDataSource.class);
    // MariaDB before 11 puts 5.5.5- in front of its version for old clients, and only its own driver takes it away
    private static final Pattern VERSION_PATTERN = Pattern.compile("(?:5\\.5\\.5-)?([0-9]+\\.[0-9]+\\.[0-9]+).*");

    private final JDBCBasicDataTypeCache<MySQLDataSource, JDBCDataType> dataTypeCache;
    // The lists read by initialize are replaced when they are complete: other threads read them during a refresh
    private volatile List<MySQLEngine> engines;
    private final CatalogCache catalogCache = new CatalogCache();
    private List<MySQLPrivilege> privileges;
    private volatile List<MySQLUser> users;
    private volatile List<MySQLCharset> charsets;
    private volatile List<MySQLPlugin> plugins;
    private volatile Map<String, MySQLCollation> collations;
    private String defaultCharset, defaultCollation;
    private int lowerCaseTableNames = 1;
    private SQLHelpProvider helpProvider;
    private volatile boolean hasStatistics;
    private boolean containsCheckConstraintTable;
    // The MariaDB driver is connected to a server that runs MySQL's code
    private volatile boolean mySQLCode;
    private volatile MySQLLoginGrants loginGrants;

    private transient boolean inServerTimezoneHandle;

    private Boolean readeAllCaches;
    private Version version;

    public MySQLDataSource(DBRProgressMonitor monitor, DBPDataSourceContainer container) throws DBException {
        this(monitor, container, new MySQLDialect());
    }
    
    public MySQLDataSource(DBRProgressMonitor monitor, DBPDataSourceContainer container, SQLDialect dialect)
            throws DBException {
        super(monitor, container, dialect);
        dataTypeCache = new JDBCBasicDataTypeCache<>(this);
        hasStatistics = !container.getPreferenceStore().getBoolean(ModelPreferences.READ_EXPENSIVE_STATISTICS);
    }

    @Override
    public Object getDataSourceFeature(String featureId) {
        switch (featureId) {
            case DBPDataSource.FEATURE_MAX_STRING_LENGTH:
                if (isServerVersionAtLeast(5, 0)) {
                    return 65535;
                } else {
                    return 255;
                }
            case DBPDataSource.FEATURE_LIMIT_AFFECTS_DML:
                return true;
        }
        return super.getDataSourceFeature(featureId);
    }

    int getLowerCaseTableNames() {
        return lowerCaseTableNames;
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
        Map<String, String> props = new LinkedHashMap<>(MySQLDataSourceProvider.getConnectionsProps());
        final DBWHandlerConfiguration sslConfig = getContainer().getActualConnectionConfiguration().getHandler(MySQLConstants.HANDLER_SSL);
        if (sslConfig != null && sslConfig.isEnabled()) {
            try {
                initSSL(monitor, props, sslConfig);
            } catch (Exception e) {
                throw new DBCException("Error configuring SSL certificates", e);
            }
        } else {
            // Newer MySQL servers/connectors requires explicit SSL disable
            props.put("useSSL", "false");
        }

        String serverTZ = connectionInfo.getProviderProperty(MySQLConstants.PROP_SERVER_TIMEZONE);
        if (CommonUtils.isEmpty(serverTZ) && inServerTimezoneHandle/*&& getContainer().getDriver().getId().equals(MySQLConstants.DRIVER_ID_MYSQL8)*/) {
            serverTZ = "UTC";
        }
        if (!CommonUtils.isEmpty(serverTZ)) {
            props.put("serverTimezone", serverTZ);
        }

        if (!isMariaDB()) {
            // Hacking different MySQL drivers zeroDateTimeBehavior property (#4103)
            String zeroDateTimeBehavior = connectionInfo.getProperty(MySQLConstants.PROP_ZERO_DATETIME_BEHAVIOR);
            if (zeroDateTimeBehavior == null) {
                try {
                    Driver driverInstance = driver.getDriverLoader(getContainer()).getDriverInstance(monitor);
                    if (driverInstance != null) {
                        if (driverInstance.getMajorVersion() >= 8) {
                            props.put(MySQLConstants.PROP_ZERO_DATETIME_BEHAVIOR, "CONVERT_TO_NULL");
                        } else {
                            props.put(MySQLConstants.PROP_ZERO_DATETIME_BEHAVIOR, "convertToNull");
                        }
                    }
                } catch (Exception e) {
                    log.debug("Error setting MySQL " + MySQLConstants.PROP_ZERO_DATETIME_BEHAVIOR + " property default");
                }
            }
        }

        return props;
    }

    @NotNull
    @Override
    protected DBPDataSourceInfo createDataSourceInfo(@NotNull DBRProgressMonitor monitor, @NotNull JDBCDatabaseMetaData metaData) {
        return new MySQLDataSourceInfo(metaData);
    }

    private void initSSL(DBRProgressMonitor monitor, Map<String, String> props, DBWHandlerConfiguration sslConfig) throws Exception {
        monitor.subTask("Install SSL certificates");
        final DBACertificateStorage securityManager = DBWorkbench.getPlatform().getCertificateStorage();

        props.put("useSSL", "true");
        if (isMariaDB()) {
            props.put("trustServerCertificate", String.valueOf(!sslConfig.getBooleanProperty(MySQLConstants.PROP_VERIFY_SERVER_SERT)));
        } else {
            props.put("verifyServerCertificate", String.valueOf(sslConfig.getBooleanProperty(MySQLConstants.PROP_VERIFY_SERVER_SERT)));
            props.put("requireSSL", String.valueOf(sslConfig.getBooleanProperty(MySQLConstants.PROP_REQUIRE_SSL)));
        }

        {
            // Trust keystore
            byte[] caCertData = SSLHandlerTrustStoreImpl.readCertificate(sslConfig, SSLHandlerTrustStoreImpl.PROP_SSL_CA_CERT, MySQLConstants.PROP_SSL_CA_CERT);
            byte[] clientCertData = SSLHandlerTrustStoreImpl.readCertificate(sslConfig, SSLHandlerTrustStoreImpl.PROP_SSL_CLIENT_CERT, MySQLConstants.PROP_SSL_CLIENT_CERT);
            byte[] keyData = SSLHandlerTrustStoreImpl.readCertificate(sslConfig, SSLHandlerTrustStoreImpl.PROP_SSL_CLIENT_KEY, MySQLConstants.PROP_SSL_CLIENT_KEY);
            if (caCertData == null && sslConfig.getBooleanProperty(MySQLConstants.PROP_VERIFY_SERVER_SERT)) {
                // The trust store below would hold no CA: the TLS handshake then fails with "the trustAnchors parameter
                // must be non-empty", which does not say what to change
                throw new DBException(MySQLMessages.ssl_verify_without_ca);
            }
            if (caCertData != null || clientCertData != null) {
                securityManager.addCertificate(getContainer(), SSLConstants.SSL_CERT_TYPE, caCertData, clientCertData, keyData);
            } else {
                securityManager.deleteCertificate(getContainer(), SSLConstants.SSL_CERT_TYPE);
            }
            final String ksPath = makeKeyStorePath(securityManager.getKeyStorePath(getContainer(), SSLConstants.SSL_CERT_TYPE));
            final char[] ksPass = securityManager.getKeyStorePassword(getContainer(), SSLConstants.SSL_CERT_TYPE);
            if (isMariaDB()) {
                props.put("trustStore", ksPath);
                props.put("trustStorePassword", String.valueOf(ksPass));
            } else {
                props.put("clientCertificateKeyStoreUrl", ksPath);
                props.put("trustCertificateKeyStoreUrl", ksPath);
                props.put("clientCertificateKeyStorePassword", String.valueOf(ksPass));
                props.put("trustCertificateKeyStorePassword", String.valueOf(ksPass));
            }
        }
        final String cipherSuites = sslConfig.getStringProperty(MySQLConstants.PROP_SSL_CIPHER_SUITES);
        if (!CommonUtils.isEmpty(cipherSuites)) {
            props.put("enabledSSLCipherSuites;", cipherSuites);
        }
        final boolean retrievePublicKey = sslConfig.getBooleanProperty(MySQLConstants.PROP_SSL_PUBLIC_KEY_RETRIEVE);
        if (retrievePublicKey) {
            props.put("allowPublicKeyRetrieval", "true");
        }
    }

    private String makeKeyStorePath(Path keyStorePath) throws MalformedURLException {
        if (isMariaDB()) {
            return keyStorePath.toAbsolutePath().toString();
        } else {
            return keyStorePath.toUri().toURL().toString();
        }
    }

    @NotNull
    @Override
    protected JDBCExecutionContext createExecutionContext(@NotNull JDBCRemoteInstance instance, @NotNull String type) {
        return new MySQLExecutionContext(instance, type);
    }

    protected void initializeContextState(
        @NotNull DBRProgressMonitor monitor,
        @NotNull JDBCExecutionContext context,
        @Nullable JDBCExecutionContext initFrom
    ) throws DBException {
        if (initFrom != null) {
            // By name: the catalog list may not hold the source's database (an Object Explorer filter), and
            // Invalidate/Reconnect reopens a session from itself, so a database not set here would still be shown while
            // the new session runs without it
            ((MySQLExecutionContext) context).setCurrentDatabaseFrom(monitor, (MySQLExecutionContext) initFrom);
        } else {
            ((MySQLExecutionContext) context).refreshDefaults(monitor, true);
        }
    }

    public String[] getTableTypes() {
        return MySQLConstants.TABLE_TYPES;
    }

    public CatalogCache getCatalogCache() {
        return catalogCache;
    }

    public Collection<MySQLCatalog> getCatalogs() {
        return catalogCache.getCachedObjects();
    }

    public MySQLCatalog getCatalog(String name) {
        return catalogCache.getCachedObject(name);
    }

    @Override
    public void initialize(@NotNull DBRProgressMonitor monitor)
        throws DBException {
        super.initialize(monitor);
        readServerKind(monitor);

        dataTypeCache.getAllObjects(monitor, this);
        if ((!isMariaDBServer() && isServerVersionAtLeast(5, 7))
            && dataTypeCache.getCachedObject(MySQLConstants.TYPE_JSON) == null)
        {
            // For MariaDB JSON is an alias for LONGTEXT introduced for compatibility reasons with MySQL's JSON data type.
            // Even if you through the SQL Editor create a JSON column, it will turn into longtext
            dataTypeCache.cacheObject(
                new JDBCDataType<>(
                    this,
                    java.sql.Types.OTHER,
                    MySQLConstants.TYPE_JSON,
                    MySQLConstants.TYPE_JSON,
                    false,
                    true,
                    0,
                    0,
                    0));
        }
        // A refresh keeps the data types, so only types that are not there yet are added
        if ((isMariaDBServer() ? isServerVersionAtLeast(5, 4) : isServerVersionAtLeast(5, 7))
            && dataTypeCache.getCachedObject(MySQLConstants.TYPE_GEOMETRY) == null) {
            addGISDatatype(MySQLConstants.TYPE_GEOMETRY);
            addGISDatatype(MySQLConstants.TYPE_POINT);
            addGISDatatype(MySQLConstants.TYPE_LINESTRING);
            addGISDatatype(MySQLConstants.TYPE_POLYGON);
            addGISDatatype(MySQLConstants.TYPE_MULTIPOINT);
            addGISDatatype(MySQLConstants.TYPE_MULTILINESTRING);
            addGISDatatype(MySQLConstants.TYPE_MULTIPOLYGON);
            addGISDatatype(MySQLConstants.TYPE_GEOMETRYCOLLECTION);

        }
        if (isMariaDBServer() && isServerVersionAtLeast(10, 7) && dataTypeCache.getCachedObject(MySQLConstants.TYPE_UUID) == null) {
            // Not supported by MariaDB driver for now (3.0.8). Waiting for the driver support
            dataTypeCache.cacheObject(
                new JDBCDataType<>(
                    this,
                    Types.CHAR,
                    MySQLConstants.TYPE_UUID,
                    MySQLConstants.TYPE_UUID,
                    false,
                    true,
                    0,
                    0,
                    0));
        }
        List<MySQLEngine> engines = new ArrayList<>();
        List<MySQLCharset> charsets = new ArrayList<>();
        Map<String, MySQLCollation> collations = new LinkedHashMap<>();
        List<MySQLPlugin> plugins = new ArrayList<>();
        try (JDBCSession session = DBUtils.openMetaSession(monitor, this, "Load basic datasource metadata")) {
            // Read engines
            {
                try (JDBCPreparedStatement dbStat = session.prepareStatement("SHOW ENGINES")) {
                    try (JDBCResultSet dbResult = dbStat.executeQuery()) {
                        while (dbResult.next()) {
                            MySQLEngine engine = new MySQLEngine(this, dbResult);
                            engines.add(engine);
                        }
                    }
                } catch (SQLException ex) {
                    // Engines are not supported. Shame on it. Leave this list empty
                }
            }

            // Read charsets and collations
            {
                try (JDBCPreparedStatement dbStat = session.prepareStatement("SHOW CHARSET")) {
                    try (JDBCResultSet dbResult = dbStat.executeQuery()) {
                        while (dbResult.next()) {
                            MySQLCharset charset = new MySQLCharset(this, dbResult);
                            charsets.add(charset);
                        }
                    }
                } catch (SQLException ex) {
                    // Engines are not supported. Shame on it. Leave this list empty
                }
                charsets.sort(DBUtils.<MySQLCharset>nameComparator());

                boolean hasShared = false;
                try (JDBCPreparedStatement dbStat = session.prepareStatement("SHOW COLLATION")) {
                    try (JDBCResultSet dbResult = dbStat.executeQuery()) {
                        while (dbResult.next()) {
                            String charsetName = JDBCUtils.safeGetString(dbResult, MySQLConstants.COL_CHARSET);
                            if (charsetName == null) {
                                hasShared = true;
                                continue;
                            }
                            MySQLCharset charset = DBUtils.findObject(charsets, charsetName);
                            if (charset == null) {
                                log.warn("Charset '" + charsetName + "' not found.");
                                continue;
                            }
                            MySQLCollation collation = new MySQLCollation(charset, dbResult);
                            collations.put(collation.getName(), collation);
                            charset.addCollation(collation);
                        }
                    }
                } catch (SQLException ex) {
                    // Engines are not supported. Shame on it. Leave this list empty
                }
                if (hasShared) {
                    loadSharedCollations(session, charsets, collations);
                }

                try (JDBCPreparedStatement dbStat = session.prepareStatement("SELECT @@GLOBAL.character_set_server,@@GLOBAL.collation_server")) {
                    try (JDBCResultSet dbResult = dbStat.executeQuery()) {
                        if (dbResult.next()) {
                            defaultCharset = JDBCUtils.safeGetString(dbResult, 1);
                            defaultCollation = JDBCUtils.safeGetString(dbResult, 2);
                        }
                    }
                } catch (Throwable ex) {
                    log.debug("Error reading default server charset/collation", ex);
                }

            }

            // Read plugins
            {
                if (supportsPlugins()) {
                    try (JDBCPreparedStatement dbStat = session.prepareStatement("SHOW PLUGINS")) {
                        try (JDBCResultSet dbResult = dbStat.executeQuery()) {
                            while (dbResult.next()) {
                                plugins.add(new MySQLPlugin(this, dbResult));
                            }
                        }
                    } catch (SQLException e) {
                        log.debug("Error reading plugins information", e);
                    }
                }
            }

            try (JDBCPreparedStatement dbStat = session.prepareStatement("SHOW VARIABLES LIKE 'lower_case_table_names'")) {
                try (JDBCResultSet dbResult = dbStat.executeQuery()) {
                    if (dbResult.next()) {
                        lowerCaseTableNames = JDBCUtils.safeGetInt(dbResult, 2);
                    }
                }
            } catch (Throwable ex) {
                log.debug("Error reading default server charset/collation", ex);
            }

            // Read catalogs. Into a cache of its own: loading catalogCache again would keep the old catalogs and what they have
            // cached (mergeCache)
            CatalogCache newCatalogs = new CatalogCache();
            List<MySQLCatalog> catalogs = newCatalogs.getAllObjects(monitor, this);
            if (newCatalogs.isFullyCached() || this.engines == null) {
                // Not after a cancelled refresh: the old lists stay
                this.engines = engines;
                this.charsets = charsets;
                this.collations = collations;
                this.plugins = plugins;
                this.users = null;
            }
            if (newCatalogs.isFullyCached()) {
                synchronized (catalogCache.getCacheSync()) {
                    // Clearing also lets getObjectReadingNew read again for a name it did not find
                    catalogCache.clearCache();
                    catalogCache.setCache(catalogs);
                }
            }
            //activeCatalogName = MySQLUtils.determineCurrentDatabase(session);

            if (supportsInformationSchema()) {
                // Check check constraints in base
                try {
                    String resultSet = JDBCUtils.queryString(session, "SELECT * FROM information_schema.TABLES t\n" +
                            "WHERE\n" +
                            "\tt.TABLE_SCHEMA = 'information_schema'\n" +
                            "\tAND t.TABLE_NAME = 'CHECK_CONSTRAINTS'");
                    containsCheckConstraintTable = (resultSet != null);
                } catch (SQLException e) {
                    log.debug("Error reading information schema", e);
                }
            }
        }
    }

    private void addGISDatatype(String typeGeometry) {
        dataTypeCache.cacheObject(new JDBCDataType<>(this,
            Types.OTHER,
            typeGeometry.toUpperCase(Locale.ROOT),
            typeGeometry.toUpperCase(Locale.ROOT),
            false,
            true,
            0,
            0,
            0));
    }

    @Override
    public DBSObject refreshObject(@NotNull DBRProgressMonitor monitor)
        throws DBException {
        super.refreshObject(monitor);
        resetLoginGrants();

        // Replaces what it has read at the end; if that fails, the old lists stay
        this.initialize(monitor);

        return this;
    }

    /**
     * What the login may see, read once until the data source, a database or a table is refreshed.
     */
    @NotNull
    MySQLLoginGrants getLoginGrants(@NotNull DBRProgressMonitor monitor) throws DBException {
        MySQLLoginGrants grants = loginGrants;
        if (grants == null) {
            try (JDBCSession session = DBUtils.openMetaSession(monitor, this, "Read the grants of the login")) {
                grants = MySQLLoginGrants.read(session);
            }
            if (!monitor.isCanceled()) {
                loginGrants = grants;
            }
        }
        return grants;
    }

    void resetLoginGrants() {
        loginGrants = null;
    }

    public void resetUsers() {
        this.users = null;
    }

    MySQLTable findTable(DBRProgressMonitor monitor, String catalogName, String tableName)
        throws DBException {
        if (CommonUtils.isEmpty(catalogName)) {
            return null;
        }
        MySQLCatalog catalog = getCatalog(catalogName);
        if (catalog == null) {
            log.error("Catalog " + catalogName + " not found");
            return null;
        }
        MySQLTable table = catalog.getTable(monitor, tableName);
        return table != null || tableName == null ? table
            : catalog.getTableCache().readReferencedTable(monitor, catalog, tableName) instanceof MySQLTable newTable ? newTable : null;
    }

    @Override
    public Collection<? extends MySQLCatalog> getChildren(@NotNull DBRProgressMonitor monitor) {
        return getCatalogs();
    }

    @Override
    public MySQLCatalog getChild(@NotNull DBRProgressMonitor monitor, @NotNull String childName) throws DBException {
        return monitor.isMissingObjectReadAllowed() ? catalogCache.getObject(monitor, this, childName) : getCatalog(childName);
    }

    @NotNull
    @Override
    public Class<? extends MySQLCatalog> getPrimaryChildType(@Nullable DBRProgressMonitor monitor) {
        return MySQLCatalog.class;
    }

    @Override
    public void cacheStructure(@NotNull DBRProgressMonitor monitor, int scope) {

    }

    @Override
    protected Connection openConnection(@NotNull DBRProgressMonitor monitor, @Nullable JDBCExecutionContext context, @NotNull String purpose) throws DBCException {
        Connection mysqlConnection;
        try {
            mysqlConnection = super.openConnection(monitor, context, purpose);

            if (isMariaDB()) {
                // Execute a dummy statement that will cause an exception to be thrown if the password is expired
                boolean usable = false;
                try (Statement stmt = mysqlConnection.createStatement()) {
                    stmt.execute("SELECT 1");
                    usable = true;
                } catch (SQLException e) {
                    throw new DBCException(e, context);
                } finally {
                    if (!usable) {
                        // Nobody gets this connection: the retries below open another one
                        closeConnection(mysqlConnection, purpose, false);
                    }
                }
            }
        } catch (DBCException e) {
            if (e.getCause() instanceof SQLException &&
                SQLState.SQL_01S00.getCode().equals (((SQLException) e.getCause()).getSQLState()) &&
                CommonUtils.isEmpty(getContainer().getActualConnectionConfiguration().getProviderProperty(MySQLConstants.PROP_SERVER_TIMEZONE)))
            {
                // Workaround for nasty problem with MySQL 8 driver and serverTimezone error
                log.debug("Error connecting without serverTimezone. Trying to set serverTimezone=UTC. Original error: " + e.getMessage());
                inServerTimezoneHandle = true;
                try {
                    mysqlConnection = super.openConnection(monitor, context, purpose);
                } catch (DBCException e2) {
                    inServerTimezoneHandle = false;
                    throw e2;
                }
            } else if (isPasswordExpired(e) && changeExpiredPassword(monitor)) {
                return openConnection(monitor, context, purpose);
            } else {
                throw e;
            }
        }

        if (!getContainer().getPreferenceStore().getBoolean(ModelPreferences.META_CLIENT_NAME_DISABLE)) {
            // Provide client info
            try {
                mysqlConnection.setClientInfo(JDBCConstants.APPLICATION_NAME_CLIENT_PROPERTY, DBUtils.getClientApplicationName(getContainer(), context, purpose));
            } catch (Throwable e) {
                // just ignore
                log.debug(e);
            }
        }

        return mysqlConnection;
    }

    public List<MySQLUser> getUsers(DBRProgressMonitor monitor)
        throws DBException {
        List<MySQLUser> users = this.users;
        if (users == null) {
            users = loadUsers(monitor);
            this.users = users;
        }
        return users;
    }

    public MySQLUser getUser(DBRProgressMonitor monitor, String name)
        throws DBException {
        return DBUtils.findObject(getUsers(monitor), name);
    }

    private List<MySQLUser> loadUsers(DBRProgressMonitor monitor)
        throws DBException {
        try (JDBCSession session = DBUtils.openMetaSession(monitor, this, "Load users")) {
            try (JDBCPreparedStatement dbStat = session.prepareStatement("SELECT * FROM mysql.user ORDER BY user")) {
                try (JDBCResultSet dbResult = dbStat.executeQuery()) {
                    List<MySQLUser> userList = new ArrayList<>();
                    while (dbResult.next()) {
                        MySQLUser user = new MySQLUser(this, dbResult);
                        userList.add(user);
                    }
                    return userList;
                }
            }
        } catch (SQLException ex) {
            throw new DBDatabaseException(ex, this);
        }
    }

    public List<MySQLEngine> getEngines() {
        return engines;
    }

    public MySQLEngine getEngine(String name) {
        return DBUtils.findObject(engines, name);
    }

    public MySQLEngine getDefaultEngine() {
        for (MySQLEngine engine : engines) {
            if (engine.getSupport() == MySQLEngine.Support.DEFAULT) {
                return engine;
            }
        }
        return null;
    }

    public Collection<MySQLCharset> getCharsets() {
        return charsets;
    }

    public MySQLCharset getCharset(String name) {
        for (MySQLCharset charset : charsets) {
            if (charset.getName().equals(name)) {
                return charset;
            }
        }
        return null;
    }

    public MySQLCollation getCollation(String name) {
        return collations.get(name);
    }

    /**
     * Adds the collations SHOW COLLATION lists without a character set, because several share them (MariaDB's uca1400 ones).
     * Columns, tables and databases have them under a name of their own for each character set.
     */
    private void loadSharedCollations(
        @NotNull JDBCSession session,
        @NotNull List<MySQLCharset> charsets,
        @NotNull Map<String, MySQLCollation> collations
    ) {
        try (JDBCPreparedStatement dbStat = session.prepareStatement(
            "SELECT a.*, c.IS_COMPILED, c.SORTLEN FROM information_schema.COLLATION_CHARACTER_SET_APPLICABILITY a " +
            "JOIN information_schema.COLLATIONS c ON c.COLLATION_NAME = a.COLLATION_NAME WHERE c.CHARACTER_SET_NAME IS NULL");
             JDBCResultSet dbResult = dbStat.executeQuery()) {
            while (dbResult.next()) {
                String name = JDBCUtils.safeGetString(dbResult, "FULL_COLLATION_NAME"); //$NON-NLS-1$
                MySQLCharset charset = DBUtils.findObject(
                    charsets, JDBCUtils.safeGetString(dbResult, MySQLConstants.COL_CHARACTER_SET_NAME));
                if (name != null && charset != null) {
                    MySQLCollation collation = new MySQLCollation(charset, name, dbResult);
                    collations.put(name, collation);
                    charset.addCollation(collation);
                }
            }
        } catch (SQLException e) {
            log.debug("Error reading the collations shared by character sets", e);
        }
    }

    public MySQLCharset getDefaultCharset() {
        return getCharset(defaultCharset);
    }

    public MySQLCollation getDefaultCollation() {
        return getCollation(defaultCollation);
    }

    @NotNull
    public Collection<MySQLPlugin> getPlugins() {
        return plugins;
    }

    @Nullable
    public MySQLPlugin getPlugin(@NotNull String name) {
        for (MySQLPlugin plugin : plugins) {
            if (plugin.getName().equals(name)) {
                return plugin;
            }
        }
        return null;
    }

    public List<MySQLPrivilege> getPrivileges(DBRProgressMonitor monitor)
        throws DBException {
        if (privileges == null) {
            privileges = loadPrivileges(monitor);
        }
        return privileges;
    }

    public List<MySQLPrivilege> getPrivilegesByKind(DBRProgressMonitor monitor, MySQLPrivilege.Kind kind)
        throws DBException {
        List<MySQLPrivilege> privs = new ArrayList<>();
        for (MySQLPrivilege priv : getPrivileges(monitor)) {
            if (priv.getKind() == kind) {
                privs.add(priv);
            }
        }
        return privs;
    }

    public MySQLPrivilege getPrivilege(DBRProgressMonitor monitor, String name)
        throws DBException {
        return DBUtils.findObject(getPrivileges(monitor), name, true);
    }

    private List<MySQLPrivilege> loadPrivileges(DBRProgressMonitor monitor)
        throws DBException {
        try (JDBCSession session = DBUtils.openMetaSession(monitor, this, "Load privileges")) {
            try (JDBCPreparedStatement dbStat = session.prepareStatement("SHOW PRIVILEGES")) {
                try (JDBCResultSet dbResult = dbStat.executeQuery()) {
                    List<MySQLPrivilege> privileges = new ArrayList<>();
                    while (dbResult.next()) {
                        String context = JDBCUtils.safeGetString(dbResult, "context");
                        if (CommonUtils.isEmpty(context)) {
                            log.debug("Skip privilege with an empty context.");
                            continue;
                        }
                        MySQLPrivilege user = new MySQLPrivilege(this, context, dbResult);
                        privileges.add(user);
                    }
                    return privileges;
                }
            }
        } catch (SQLException ex) {
            throw new DBDatabaseException(ex, this);
        }
    }

    public List<MySQLParameter> getSessionStatus(DBRProgressMonitor monitor)
        throws DBException {
        return loadParameters(monitor, true, false);
    }

    public List<MySQLParameter> getGlobalStatus(DBRProgressMonitor monitor)
        throws DBException {
        return loadParameters(monitor, true, true);
    }

    public List<MySQLParameter> getSessionVariables(DBRProgressMonitor monitor)
        throws DBException {
        return loadParameters(monitor, false, false);
    }

    public List<MySQLParameter> getGlobalVariables(DBRProgressMonitor monitor)
        throws DBException {
        return loadParameters(monitor, false, true);
    }

    public List<MySQLDataSource> getInformation() {
        return Collections.singletonList(this);
    }

    private List<MySQLParameter> loadParameters(DBRProgressMonitor monitor, boolean status, boolean global) throws DBException {
        try (JDBCSession session = DBUtils.openMetaSession(monitor, this, "Load status")) {
            try (JDBCPreparedStatement dbStat = session.prepareStatement(
                "SHOW " +
                    (global ? "GLOBAL " : "") +
                    (status ? "STATUS" : "VARIABLES"))) {
                try (JDBCResultSet dbResult = dbStat.executeQuery()) {
                    List<MySQLParameter> parameters = new ArrayList<>();
                    while (dbResult.next()) {
                        MySQLParameter parameter = new MySQLParameter(
                            this,
                            JDBCUtils.safeGetString(dbResult, "variable_name"),
                            JDBCUtils.safeGetString(dbResult, "value"));
                        parameters.add(parameter);
                    }
                    return parameters;
                }
            }
        } catch (SQLException ex) {
            throw new DBDatabaseException(ex, this);
        }
    }

    @Override
    public DBCQueryTransformer createQueryTransformer(@NotNull DBCQueryTransformType type) {
        if (type == DBCQueryTransformType.RESULT_SET_LIMIT) {
            return new QueryTransformerLimit();
        } else if (type == DBCQueryTransformType.FETCH_ALL_TABLE) {
            return new QueryTransformerFetchAll(this);
        }
        return super.createQueryTransformer(type);
    }

    @Override
    public <T> T getAdapter(@NotNull Class<T> adapter) {
        if (adapter == DBSStructureAssistant.class) {
            return adapter.cast(new MySQLStructureAssistant(this));
        } else if (adapter == SQLHelpProvider.class) {
            if (helpProvider == null) {
                helpProvider = new MySQLHelpProvider(this);
            }
            return adapter.cast(helpProvider);
        } else if (adapter == DBAServerSessionManager.class) {
            return adapter.cast(new MySQLSessionManager(this));
        } else if (adapter == SpatialDataProvider.class) {
            return adapter.cast(new SpatialDataProvider() {
                @Override
                public boolean isFlipCoordinates() {
                    return false;
                }
                @Override
                public int getDefaultSRID() {
                    return GisConstants.SRID_4326;
                }
            });
        } else if (adapter == DBDSessionZone.Reader.class) {
            return adapter.cast(new MySQLSessionZone.Reader());
        } else if (adapter == DBCQueryPlanner.class) {
            return adapter.cast(new MySQLPlanAnalyser(this));
        } else if (adapter == JDBCConnectionValidator.class) {
            return adapter.cast(new MySQLConnectionValidator());
        }
        return super.getAdapter(adapter);
    }

    @NotNull
    @Override
    public Collection<? extends DBSDataType> getLocalDataTypes() {
        return dataTypeCache.getCachedObjects();
    }

    public JDBCBasicDataTypeCache<MySQLDataSource, JDBCDataType> getDataTypeCache() {
        return dataTypeCache;
    }

    @Nullable
    @Override
    public DBSDataType getLocalDataType(String typeName) {
        return dataTypeCache.getCachedObject(typeName);
    }

    @Nullable
    @Override
    public DBSDataType getLocalDataType(int typeID) {
        return dataTypeCache.getCachedObject(typeID);
    }

    @NotNull
    @Override
    public String getDefaultDataTypeName(@NotNull DBPDataKind dataKind) {
        switch (dataKind) {
            case BOOLEAN:
                return "TINYINT(1)";
            case NUMERIC:
                return "BIGINT";
            case DATETIME:
                return "TIMESTAMP";
            case BINARY:
                return "BINARY";
            case CONTENT:
                return "LONGBLOB";
            case ROWID:
                return "BINARY";
            default:
                return "VARCHAR";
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
        if (!this.isMariaDBServer() && !this.isServerVersionAtLeast(4, 1)) {
            // Not supported by MySQL server
            hasStatistics = true;
            return;
        }

        try (JDBCSession session = DBUtils.openMetaSession(monitor, this, "Load table status")) {
            try (JDBCPreparedStatement dbStat = session.prepareStatement(
                "SELECT table_schema, SUM(data_length + index_length) \n" +
                    "FROM information_schema.tables \n" +
                    "GROUP BY table_schema"))
            {
                try (JDBCResultSet dbResult = dbStat.executeQuery()) {
                    while (dbResult.next()) {
                        String dbName = dbResult.getString(1);
                        MySQLCatalog catalog = catalogCache.getObject(monitor, this, dbName);
                        if (catalog != null) {
                            long dbSize = dbResult.getLong(2);
                            catalog.setDatabaseSize(dbSize);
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

    public class CatalogCache extends JDBCObjectCache<MySQLDataSource, MySQLCatalog> {
        @Override
        protected void detectCaseSensitivity(DBSObject object) {
            setCaseSensitive(!getDataSource().getSQLDialect().useCaseInsensitiveNameLookup());
        }

        @Override
        protected boolean isReadAgainForMissingObject() {
            return true;
        }

        @NotNull
        @Override
        protected JDBCStatement prepareObjectsStatement(@NotNull JDBCSession session, @NotNull MySQLDataSource owner) throws SQLException {
            StringBuilder catalogQuery = new StringBuilder("show databases");
            DBSObjectFilter catalogFilters = owner.getContainer().getObjectFilter(MySQLCatalog.class, null, false);
            DBPConnectionConfiguration configuration = owner.getContainer().getConnectionConfiguration();
            boolean showAllDatabases = CommonUtils.getBoolean(
                configuration.getProviderProperty(MySQLConstants.PROP_SHOW_ALL_DBS),
                MySQLConstants.PROP_SHOW_ALL_DBS_DEFAULT
            );
            String databaseName = getDatabaseName(configuration);
            boolean defaultDatabaseOnly = !showAllDatabases && CommonUtils.isNotEmpty(databaseName);
            if (defaultDatabaseOnly || catalogFilters != null) {
                boolean supportsCondition = owner.supportsConditionForShowDatabasesStatement();
                if (!supportsCondition) {
                    catalogQuery.setLength(0);
                    catalogQuery.append("SELECT SCHEMA_NAME FROM ").append(MySQLConstants.META_TABLE_SCHEMATA);
                }
                String nameColumn = supportsCondition ? MySQLConstants.COL_DATABASE_NAME : MySQLConstants.COL_SCHEMA_NAME;
                if (defaultDatabaseOnly) {
                    // Not a filter: that is a pattern, and the _ in app_1 would also find app21
                    SQLUtils.appendFirstClause(catalogQuery, true);
                    catalogQuery.append(nameColumn).append("=?");
                } else {
                    JDBCUtils.appendFilterClause(catalogQuery, catalogFilters, nameColumn, true, owner);
                }
            }
            JDBCPreparedStatement dbStat = session.prepareStatement(catalogQuery.toString());
            if (defaultDatabaseOnly) {
                dbStat.setString(1, databaseName);
            } else if (catalogFilters != null) {
                JDBCUtils.setFilterParameters(dbStat, 1, catalogFilters);
            }
            return dbStat;
        }

        @Override
        protected MySQLCatalog fetchObject(@NotNull JDBCSession session, @NotNull MySQLDataSource owner, @NotNull JDBCResultSet resultSet) throws SQLException, DBException {
            return createCatalogInstance(owner, resultSet);
        }

        @Override
        protected boolean handleCacheReadError(@NotNull Exception error) {
            String sqlState = SQLState.getStateFromException(error);
            return SQLState.SQL_42000.getCode().equals(sqlState);
        }

        @Nullable
        private String getDatabaseName(@NotNull DBPConnectionConfiguration configuration) {
            try {
                DBWUtils.ConnectivityParameters connectivityParameters = DBWUtils.getConnectivityParameters(
                    configuration,
                    getContainer().getDriver()
                );
                return connectivityParameters.databaseName();
            } catch (DBException e) {
                log.error(e);
                return null;
            }
        }
    }

    @NotNull
    public MySQLCatalog createCatalogInstance(@NotNull MySQLDataSource owner, @NotNull JDBCResultSet resultSet) {
        return new MySQLCatalog(owner, resultSet);
    }

    /**
     * The MariaDB driver would stream the lists of the app ({@link #getResultReading}). Connector/J receives them whole anyway.
     */
    @Override
    public boolean isMetadataReadWhole() {
        return true;
    }

    /**
     * Without a fetch size both drivers receive the whole result in execute. The MariaDB driver streams with any fetch
     * size, Connector/J with {@link Integer#MIN_VALUE}: when another thread runs a statement meanwhile, the MariaDB driver
     * returned rows twice, and Connector/J refuses the statement. Connector/J ignores another fetch size unless the
     * connection uses cursors ({@code useCursorFetch}), which it does not tell here.
     */
    @NotNull
    @Override
    public JDBCResultReading getResultReading(@Nullable Statement statement) throws SQLException {
        int fetchSize = statement == null ? 0 : statement.getFetchSize();
        if (fetchSize == 0) {
            return JDBCResultReading.RECEIVED;
        }
        return isMariaDB() || fetchSize == Integer.MIN_VALUE ? JDBCResultReading.EXCLUSIVE : JDBCResultReading.SHARED;
    }

    /**
     * Whether the driver is MariaDB's: for its properties and behavior. It also connects to MySQL, so what the server can do
     * is a question for {@link #isMariaDBServer}.
     */
    public boolean isMariaDB() {
        return MySQLConstants.DRIVER_CLASS_MARIA_DB.equals(
            getContainer().getDriver().getDriverClassName());
    }

    /**
     * Whether the server is MariaDB, whatever the driver:
     * <ul>
     *     <li>MariaDB writes its name in the version it reports, also through the MySQL driver.</li>
     *     <li>Any other server is not MariaDB through the MySQL driver and those of other vendors.</li>
     *     <li>Through the MariaDB driver, servers that run MySQL's code (MySQL, Percona Server, Aurora MySQL) are not MariaDB
     *     ({@link #readServerKind}). Servers that only speak the protocol (TiDB, Doris, StarRocks) count as MariaDB: as MySQL
     *     they would get statements such as {@code EXPLAIN FORMAT=JSON}, which nobody has tried on them.</li>
     * </ul>
     * Before the connection has read the version, or when it could not, the driver decides.
     */
    public boolean isMariaDBServer() {
        return isMariaDBVersion(getInfo().getDatabaseProductVersion()) || isMariaDB() && !mySQLCode;
    }

    private static boolean isMariaDBVersion(@Nullable String version) {
        return version != null && version.toLowerCase(Locale.ENGLISH).contains("mariadb"); //$NON-NLS-1$
    }

    /**
     * MySQL's code is recognized by the engine of its performance schema, which it lists also when the schema is turned off.
     * TiDB lists InnoDB alone, Doris and StarRocks nothing. The version does not tell: such servers report one of MySQL.
     */
    private void readServerKind(@NotNull DBRProgressMonitor monitor) {
        if (!isMariaDB() || isMariaDBVersion(getInfo().getDatabaseProductVersion())) {
            return;
        }
        try (JDBCSession session = DBUtils.openMetaSession(monitor, this, "Read the kind of server")) {
            mySQLCode = JDBCUtils.queryString(session,
                "SELECT ENGINE FROM information_schema.ENGINES WHERE ENGINE = 'PERFORMANCE_SCHEMA'") != null; //$NON-NLS-1$
        } catch (Exception e) {
            log.debug("Error reading the kind of server", e);
        }
    }

    @NotNull
    @Override
    public ErrorType discoverErrorType(@NotNull Throwable error) {
        if (isPasswordExpired(error)) {
            return ErrorType.PASSWORD_EXPIRED;
        }
        if (JDBCUtils.matchesSQLException(error, exception -> exception.getErrorCode() == MySQLConstants.ER_ACCESS_DENIED_ERROR)) {
            return ErrorType.AUTHENTICATION_FAILED;
        }
        if (JDBCUtils.matchesSQLException(error, exception -> exception.getErrorCode() == MySQLConstants.ER_QUERY_INTERRUPTED
            || MySQLConstants.CJ_STATEMENT_CANCELLED_EXCEPTION.equals(exception.getClass().getName()))) {
            return ErrorType.EXECUTION_CANCELED;
        }
        if (JDBCUtils.matchesSQLException(error, exception -> exception.getErrorCode() == MySQLConstants.ER_DUP_ENTRY
            || exception.getErrorCode() == MySQLConstants.ER_DUP_ENTRY_WITH_KEY_NAME)) {
            return ErrorType.UNIQUE_KEY_VIOLATION;
        }
        if (isMariaDB()) {
            // MariaDB-specific. They have bad SQLState support
            if ("08".equals(SQLState.getStateFromException(error))) {
                return ErrorType.CONNECTION_LOST;
            }
        }
        return super.discoverErrorType(error);
    }

    private Pattern ERROR_POSITION_PATTERN = Pattern.compile(" at line ([0-9]+)");

    @Nullable
    @Override
    public ErrorPosition[] getErrorPosition(@NotNull DBRProgressMonitor monitor, @NotNull DBCExecutionContext context, @NotNull String query, @NotNull Throwable error) {
        String message = error.getMessage();
        if (!CommonUtils.isEmpty(message)) {
            Matcher matcher = ERROR_POSITION_PATTERN.matcher(message);
            if (matcher.find()) {
                DBPErrorAssistant.ErrorPosition pos = new DBPErrorAssistant.ErrorPosition();
                pos.line = Integer.parseInt(matcher.group(1)) - 1;
                return new ErrorPosition[]{pos};
            }
        }
        return null;
    }

    public boolean supportsCheckConstraints() {
        if (this.isMariaDBServer()) {
            return this.isServerVersionAtLeast(10, 2) && containsCheckConstraintTable;
        }
        else {
            return this.isServerVersionAtLeast(8, 0) && containsCheckConstraintTable;
        }
    }

    /**
     * Checks if information_schema table is supported.
     *
     * <p>The table was not supported up until MySQL 5.0
     *
     * @return {@code true} if information_schema is supported
     */
    public boolean supportsInformationSchema() {
        return isServerVersionAtLeast(5, 0);
    }

    public boolean supportsSequences() {
        if (this.isMariaDBServer()) {
            return this.isServerVersionAtLeast(10, 3);
        }
        return false;
    }

    /**
     * Checks if column statistics is supported.
     *
     * @return {@code true} if column statistics is supported
     */
    public boolean supportsColumnStatistics() {
        return !isMariaDBServer() && isServerVersionAtLeast(8, 0);
    }

    public boolean supportsUserManagement() {
        return CommonUtils.getBoolean(getContainer().getDriver().getDriverParameter("supports-users"), true);
    }

    public boolean supportsEvents() {
        return CommonUtils.getBoolean(getContainer().getDriver().getDriverParameter("supports-events"), true);
    }

    public boolean supportsAlterView() {
        return CommonUtils.getBoolean(getContainer().getDriver().getDriverParameter("supports-alter-view"), false);
    }

    /**
     * Whether the server has {@code information_schema.VIEW_TABLE_USAGE} (the tables and views each view reads): MySQL 8.0.13
     * and later. MariaDB has no such table.
     */
    public boolean supportsViewTableUsage() {
        if (isMariaDBServer()) {
            return false;
        }
        Version serverVersion = getVersion();
        return serverVersion != null ? serverVersion.compareTo(new Version(8, 0, 13)) >= 0 : isServerVersionAtLeast(8, 1);
    }

    /**
     * Whether COLUMN_DEFAULT is the text that follows DEFAULT in a definition ({@code 'a'}, {@code uuid()}): MariaDB 10.2.7
     * and later. The others give the value of a literal without quotes, so it can look like NULL or like a function.
     */
    boolean isDefaultWrittenAsSql() {
        if (!isMariaDBServer()) {
            return false;
        }
        Version serverVersion = getVersion();
        return serverVersion != null ? serverVersion.compareTo(new Version(10, 2, 7)) >= 0 : isServerVersionAtLeast(10, 3);
    }

    /**
     * Whether {@code LOCK_TIME} of the performance schema has the waits for InnoDB row locks: MySQL 8.0.28 and later. MariaDB
     * and older MySQL set it when the tables are locked, before the statement meets a locked row.
     */
    public boolean countsRowLockWaits() {
        if (isMariaDBServer()) {
            return false;
        }
        Version serverVersion = getVersion();
        return serverVersion != null ? serverVersion.compareTo(new Version(8, 0, 28)) >= 0 : isServerVersionAtLeast(8, 1);
    }

    /**
     * Whether the server reads the offset of a text for a TIMESTAMP ({@code '2026-11-01 06:30:00+00:00'}): MySQL 8.0.19 and later.
     * MariaDB refuses it.
     */
    public boolean supportsTimestampOffsets() {
        if (isMariaDBServer()) {
            return false;
        }
        Version serverVersion = getVersion();
        return serverVersion != null ? serverVersion.compareTo(new Version(8, 0, 19)) >= 0 : isServerVersionAtLeast(8, 1);
    }

    /**
     * Checks plugins list reading is supported.
     *
     * @return {@code true} if plugins list reading is supported
     */
    @Association
    public boolean supportsPlugins() {
        return CommonUtils.getBoolean(getContainer().getDriver().getDriverParameter("supports-plugins"), true);
    }


    /**
     * Checks if table partitioning is supported.
     *
     * @return {@code true} if table partitioning is supported
     */
    @Association
    public boolean supportsPartitions() {
        return
            CommonUtils.getBoolean(getContainer().getDriver().getDriverParameter("supports-partitions"), true) &&
            isServerVersionAtLeast(5, 1);
    }

    /**
     * Returns true if table/catalog triggers are supported.
     */
    @Association
    public boolean supportsTriggers() {
        return CommonUtils.getBoolean(getContainer().getDriver().getDriverParameter("supports-triggers"), true);
    }

    /**
     * Returns true if the charsets information is supported. Ex. for table creation.
     */
    @Association
    public boolean supportsCharsets() {
        return CommonUtils.getBoolean(getContainer().getDriver().getDriverParameter("supports-charsets"), true);
    }

    /**
     * Returns true if the collation information is supported. Ex. for table creation.
     */
    @Association
    public boolean supportsCollations() {
        return CommonUtils.getBoolean(getContainer().getDriver().getDriverParameter("supports-collations"), true);
    }

    /**
     * Returns true if ADD COLUMN syntax is required for column creation.
     */
    @Association
    public boolean supportsAlterTableAddColumn() {
        return CommonUtils.getBoolean(getContainer().getDriver().getDriverParameter("alter-table-add-column"), false);
    }

    /**
     * Returns true if local clients using is supported.
     */
    @Association
    public boolean supportsNativeClients() {
        return CommonUtils.getBoolean(getContainer().getDriver().getDriverParameter(MySQLConstants.DRIVER_PARAM_CLIENTS), true);
    }

    public boolean isSystemCatalog(String name) {
        return MySQLConstants.INFO_SCHEMA_NAME.equalsIgnoreCase(name) ||
            MySQLConstants.PERFORMANCE_SCHEMA_NAME.equalsIgnoreCase(name) ||
            MySQLConstants.MYSQL_SCHEMA_NAME.equalsIgnoreCase(name) ||
            MySQLConstants.SYS_SCHEMA_NAME.equalsIgnoreCase(name);
    }

    /**
     * Checks if it is possible to fetch transform
     */
    public boolean supportsFetchTransform() {
        return CommonUtils.getBoolean(getContainer().getDriver().getDriverParameter("supports-mysql-fetch-transform"), true);
    }

    public boolean supportsSysSchema() {
        return isMariaDBServer() ? isServerVersionAtLeast(10, 6) : isServerVersionAtLeast(5, 7);
    }

    /**
     * Returns list of supported index types
     */
    public List<DBSIndexType> supportedIndexTypes() {
        return Arrays.asList(MySQLConstants.INDEX_TYPE_BTREE,
            MySQLConstants.INDEX_TYPE_FULLTEXT,
            MySQLConstants.INDEX_TYPE_HASH,
            MySQLConstants.INDEX_TYPE_RTREE);
    }

    /**
     * Returns true if different rename table syntax is used
     */
    public boolean supportsAlterTableRenameSyntax() {
        return false;
    }

    /**
     * Return true if WHERE condition can be added for SHOW DATABASES statement
     */
    public boolean supportsConditionForShowDatabasesStatement() {
        return true;
    }

    private Version getVersion() {
        if (version == null) {
            String versionInfo = getInfo().getDatabaseProductVersion(); // getInfo().getDatabaseVersion() can return incorrect value
            Matcher matcher = VERSION_PATTERN.matcher(versionInfo);
            if (matcher.matches()) {
                version = new Version(matcher.group(1));
            }
        }
        return version;
    }

    /**
     * Return true if a special setting about metadata cache reading was enabled in advanced driver parameters or by version number.
     */
    public boolean readKeysWithColumns() {
        if (readeAllCaches == null) {
            readeAllCaches = CommonUtils.getBoolean(getContainer().getDriver().getDriverParameter(
                MySQLConstants.PROP_CACHE_META_DATA),
                true);
            if (readeAllCaches) {
                if (isMariaDBServer()) {
                    readeAllCaches = isServerVersionAtLeast(10, 4);
                } else if (getVersion() != null) {
                    Version version = getVersion();
                    readeAllCaches = version.getMajor() >= 8 && version.getMinor() >= 0 && version.getMicro() >= 21;
                }
            }
        }
        return readeAllCaches;
    }

    /**
     * The server refuses the login or lets it in and refuses the first statement, whichever it is set to: neither the driver
     * nor the kind of server tells which code comes.
     */
    private boolean isPasswordExpired(@NotNull Throwable error) {
        return JDBCUtils.matchesSQLException(error, exception ->
            exception.getErrorCode() == MySQLConstants.ER_MUST_CHANGE_PASSWORD_LOGIN
                || exception.getErrorCode() == MySQLConstants.ER_MUST_CHANGE_PASSWORD);
    }

    private boolean changeExpiredPassword(@NotNull DBRProgressMonitor monitor) throws DBCException {
        DBAPasswordChangeInfo passwordChangeInfo = DBAuthUtils.getPendingPasswordChange(
            container.getActualConnectionConfiguration());
        if (passwordChangeInfo == null) {
            return DBAuthUtils.promptAndChangePasswordForCurrentUser(monitor, container, this::changeUserPassword);
        }
        try {
            DBAuthUtils.changePasswordForCurrentUser(
                monitor,
                container,
                this::changeUserPassword,
                passwordChangeInfo
            );
            return true;
        } catch (DBException e) {
            throw new DBCException("Error changing expired password", e);
        }
    }

    private void changeUserPassword(
        @NotNull DBRProgressMonitor monitor,
        @NotNull String userName,
        @NotNull String newPassword,
        @NotNull String oldPassword
    ) throws DBException {
        container.getActualConnectionConfiguration().setProperty("disconnectOnExpiredPasswords", "false");
        try (Connection connection = super.openConnection(monitor, null, "Change expired password")) {
            try (Statement stmt = connection.createStatement()) {
                // This session may only change the password: the kind of server cannot be read (readServerKind), its version
                // can. PASSWORD() is gone since MySQL 8.0. TiDB reports an 8.0 version and does not know REPLACE
                DatabaseMetaData metaData = connection.getMetaData();
                String version = CommonUtils.notEmpty(metaData.getDatabaseProductVersion());
                if (isMariaDBVersion(version)
                    || isMariaDB() && (metaData.getDatabaseMajorVersion() < 8 || version.contains("TiDB"))) { //$NON-NLS-1$
                    stmt.execute("SET PASSWORD FOR %s = PASSWORD(%s)".formatted(
                        SQLUtils.quoteString(this, userName),
                        SQLUtils.quoteString(this, newPassword)
                    ));
                } else {
                    stmt.execute("SET PASSWORD = %s REPLACE %s".formatted(
                        SQLUtils.quoteString(this, newPassword),
                        SQLUtils.quoteString(this, oldPassword)
                    ));
                }
            }
        } catch (SQLException e) {
            throw new DBDatabaseException("Unable to change expired password", e);
        }
    }
}
