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

import com.seizia.chromite.ext.mssql.model.agent.SQLServerAgent;
import com.seizia.chromite.ext.mssql.model.plan.SQLServerQueryPlanner;
import com.seizia.chromite.model.sql.exec.SQLActualPlanProvider;
import net.sf.jsqlparser.expression.NextValExpression;
import net.sf.jsqlparser.statement.Statement;
import net.sf.jsqlparser.statement.select.PlainSelect;
import net.sf.jsqlparser.statement.select.TableFunction;
import org.jkiss.code.NotNull;
import org.jkiss.code.Nullable;
import org.jkiss.dbeaver.DBException;
import com.seizia.chromite.Log;
import com.seizia.chromite.ModelPreferences;
import com.seizia.chromite.ext.mssql.SQLServerConstants;
import com.seizia.chromite.ext.mssql.SQLServerMessages;
import com.seizia.chromite.ext.mssql.SQLServerUtils;
import com.seizia.chromite.ext.mssql.model.session.SQLServerSessionManager;
import com.seizia.chromite.model.*;
import com.seizia.chromite.model.access.DBAPasswordChangeInfo;
import com.seizia.chromite.model.access.DBAUserPasswordManager;
import com.seizia.chromite.model.admin.sessions.DBAServerSessionManager;
import com.seizia.chromite.model.connection.DBPConnectionConfiguration;
import com.seizia.chromite.model.connection.DBPDriver;
import com.seizia.chromite.model.exec.*;
import com.seizia.chromite.model.exec.jdbc.*;
import com.seizia.chromite.model.exec.plan.DBCQueryPlanner;
import com.seizia.chromite.model.impl.jdbc.JDBCDataSource;
import com.seizia.chromite.model.impl.jdbc.JDBCExecutionContext;
import com.seizia.chromite.model.impl.jdbc.JDBCRemoteInstance;
import com.seizia.chromite.model.impl.jdbc.JDBCResultReading;
import com.seizia.chromite.model.impl.jdbc.JDBCUtils;
import com.seizia.chromite.model.impl.jdbc.cache.JDBCObjectCache;
import com.seizia.chromite.model.impl.jdbc.exec.JDBCFactoryDefault;
import com.seizia.chromite.model.impl.net.SSLHandlerTrustStoreImpl;
import com.seizia.chromite.model.impl.sql.QueryTransformerTop;
import com.seizia.chromite.model.meta.Association;
import com.seizia.chromite.model.net.DBWHandlerConfiguration;
import com.seizia.chromite.model.runtime.DBRProgressMonitor;
import com.seizia.chromite.model.runtime.VoidProgressMonitor;
import com.seizia.chromite.model.sql.SQLQuery;
import com.seizia.chromite.model.sql.SQLState;
import com.seizia.chromite.model.sql.SQLUtils;
import com.seizia.chromite.model.sql.parser.SQLSemanticProcessor;
import com.seizia.chromite.model.struct.*;
import com.seizia.chromite.runtime.DBWorkbench;
import com.seizia.chromite.utils.GeneralUtils;
import com.seizia.chromite.utils.RuntimeUtils;
import org.jkiss.utils.BeanUtils;
import org.jkiss.utils.CommonUtils;

import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.Collection;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Properties;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.regex.Pattern;

/**
 * SQL Server data source.
 *
 * 설계(Chromite): 실행 계획 어댑터({@link DBCQueryPlanner}, {@link SQLActualPlanProvider})를 다른 DB의 계획기처럼
 * {@link #getAdapter}에서 돌려준다. DBeaver CE에는 SQL Server 계획기가 없어 Chromite가 추가했다.
 *
 * 탐색기의 "SQL Server 에이전트" 노드({@link SQLServerAgent})는 {@link #getAgent}가 만든다(Chromite, 에이전트 모델은 {@code model.agent} 패키지).
 *
 * 변경 이력:
 * - 2026-11-06 SQL Server 실행 계획 어댑터 {@link SQLServerQueryPlanner} (docs/chromite/swing-sql-editor-plus.md)
 * - 2026-11-07 SQL Server 에이전트 노드 {@link #getAgent}, 새로 고침 때 다시 만듦 (docs/chromite/swing-sqlserver-agent.md)
 * - 2026-11-08 {@link #discoverErrorType}: 로그인 오류가 아니면 {@code getNextException()} 사슬을 읽지 않음. 드라이버가 그 사슬을 배치의
 *   뒤 결과를 미리 읽어 만들어서, 쿼리 관리자가 오류 종류를 볼 때 뒤 문장의 행 수와 결과 집합이 사라졌다 (docs/chromite/sql-batch-errors.md)
 * - 2026-11-12 계획 어댑터의 드라이버 조건을 {@link SQLServerQueryPlanner#isSupported}로: 연결 전 판단과 같은 조건(앱 변경 #70)
 * - 2026-11-12 {@link #discoverErrorType}: 오류 596("session is in the kill state")을 연결 끊김으로. 세션이 KILL되면 실행 중인
 *   문장의 첫 오류가 596(SQLState S0001)이라 자동 복구도, 끊긴 세션 처리도 없었다(앱 변경 #75,
 *   docs/chromite/connection-lifecycle.md "끊긴 세션의 오류 분류")
 * - 2026-11-15 연결할 때 읽는 엔진 에디션을 기억하고 {@link #supportsDatabaseFiles}로 알림: 탐색기의 파일·파일 그룹 노드와 명령은
 *   SQL Server 자체(에디션 1-4)에만 (앱 변경 #128, docs/chromite/mssql-storage.md)
 * - 2026-11-22 {@link #initializeContextState}: 다시 열거나 새로 여는 세션의 기본 스키마를 원본 세션이 가진 이름으로 정함
 *   ({@link SQLServerExecutionContext#setDefaultSchemaFrom}). 스키마 개체를 찾느라 기본 DB의 스키마 목록을 읽으면, Invalidate/Reconnect의
 *   배타 잠금 아래에서 그 목록을 쥔 채 잠금을 기다리는 배경 작업과 서로 기다렸다(앱 변경 #165, docs/chromite/cancel-busy-connection.md)
 * - 2026-11-25 {@link #initializeContextState}: 현재 DB도 원본 세션이 가진 이름으로 정함
 *   ({@link SQLServerExecutionContext#setCurrentDatabaseFrom}). DB 개체를 목록에서 찾지 못하면 아무것도 하지 않아, Invalidate/Reconnect로
 *   다시 연 세션이 옛 이름을 가진 채 로그인 기본 DB에서 실행했다(docs/chromite/swing-sql-editor-session-ui.md "다시 연결 뒤의 DB")
 * - 2026-12-06 {@link #discoverErrorType}: 트랜잭션 안에서 실행할 수 없는 문장의 거절(226, 574, 3021, 15002)을
 *   {@link DBPErrorAssistant.ErrorType#TRANSACTION_NOT_ALLOWED}로. 쿼리 창이 자동 커밋 안내를 붙인다(앱 변경 #268,
 *   docs/chromite/swing-sql-exec-safety.md "트랜잭션 안에서 실행할 수 없는 문장")
 * - 2026-12-20 Chromite: {@link #getSystemDataType}가 모르는 번호에 형식을 지어내지 않고 null을 돌려줌. 번호를 이름으로 한 형식(240, 259)이
 *   시스템 형식 목록에 남아 열·매개변수의 형식과 DDL({@code c 259}, {@code FROM 240})에 쓰였다(결함 556, docs/chromite/model-fixes.md
 *   "SQL Server 형식 목록에 없는 형식")
 * - 2026-12-21 Chromite: 서버에 알리는 앱 이름(64자)을 두 반쪽 문자(UTF-16 서로게이트 쌍) 사이에서 자르지 않음(결함 658, docs/chromite/model-fixes.md "다른 번들의 글 자르기와 두 반쪽 문자")
 * - 2026-12-25 Chromite: {@link #validateConnectionParameters}: Windows가 아닌 곳에서 Microsoft 드라이버의 Windows 인증을 연결 전에 알기 쉬운 오류로
 *   멈춤(결함 698, docs/chromite/swing-conn-advanced.md "운영체제에서 쓸 수 없는 인증 방식")
 * - 2026-12-26 Chromite: {@link #getResultReading}, {@link #receiveOpenResults}: 다른 세션의 남은 결과를 빈 배치로 먼저 받아, 그동안 중지한 문장이
 *   실행되지 않게 함 (작업 746, docs/chromite/transactions.md "다른 세션이 결과를 읽는 동안")
 * - 2026-12-27 Chromite: {@link #discoverErrorType}: 고유 키 위반은 오류 번호로 앎. SQLSTATE 23000은 다른 제약 위반에도 온다
 *   (작업 915, docs/chromite/swing-data-transfer.md "고유 키를 어기는 행만 건너뛰기")
 * - 2026-12-27 Chromite: {@link #getErrorPosition}: 배치가 실행한 프로시저·함수·트리거 안의 오류와 배치에 없는 줄은 자리로 알리지 않음. 모듈 안의 줄을 배치의
 *   줄로 더해 스크립트에 없는 줄을 알렸다 (작업 929, docs/chromite/sql-batch-errors.md "오류의 줄")
 * - 2026-12-27 Chromite: {@link #createJdbcFactory}: 트리거가 있어도 새 행의 키를 찾는 {@link SQLServerPreparedStatement} (작업 930,
 *   docs/chromite/swing-grid-editing.md "행을 바꾸지 못한 저장")
 * - 2026-12-28 Chromite: {@link #createJdbcFactory}: 매개 변수가 없는 문장도 트리거의 답을 끝까지 읽음({@link SQLServerStatement}) (작업 959,
 *   docs/chromite/swing-data-transfer.md "트리거가 결과를 내는 테이블")
 * - 2026-12-28 Chromite: 서버의 종류(Babelfish, Azure SQL Database, Fabric)를 드라이버가 아니라 서버에 물음({@link #readServerProperties}). 버전과
 *   엔진 에디션을 따로 읽던 두 쿼리를 하나로 해 첫 세션에서 읽음 (작업 954, docs/chromite/sqlserver-server-kind.md)
 * - 2026-12-28 Chromite: {@link #isAzureDatabaseServer}: 드라이버를 빼고 서버의 답만. {@link #readServerProperties}는 첫 세션의 번호를 읽기 전에 물음
 *   (작업 1038, docs/chromite/sqlserver-server-kind.md)
 * - 2026-12-29 다른 연결이 만든 데이터베이스의 테이블도 결과에서 편집되게 함: 없는 이름이면 목록을 다시 읽음 (작업 1183,
 *   docs/chromite/swing-grid-editing.md "다른 연결이 만든 테이블의 결과")
 * - 2026-12-29 정렬 규칙마다 담을 수 있는 글자를 기억함({@link #checkCodePage}) (작업 1242, docs/chromite/swing-data-transfer.md "SQL Server
 *   varchar 열의 글자")
 * - 2026-12-29 글자의 확인을 열 객체 없이도 부를 수 있게 함({@link #checkCodePage}) (작업 1059, docs/chromite/ai-agent.md "SQL Server의 varchar 열")
 * - 2027-01-02 행 수 제한을 늘 문장의 글에 씀({@link #isLimitedByTextOnly}). 드라이버의 제한은 함수 안의 문장까지 잘랐다 (작업 1475,
 *   docs/chromite/model-fixes.md "함수 안을 자르던 행 수 제한")
 */
public class SQLServerDataSource
    extends JDBCDataSource
    implements DBSInstanceContainer, DBPObjectStatisticsCollector, DBPAdaptable, DBCQueryTransformProviderExt, DBSVisibilityScopeProvider {

    private static final Log log = Log.getLog(SQLServerDataSource.class);
    private static final String PROP_ENCRYPT_SSL = "encrypt";
    private static final String MICROSOFT_DRIVER_PACKAGE = "com.microsoft.sqlserver.jdbc."; //$NON-NLS-1$
    // A comment alone: the server runs no statement
    private static final String EMPTY_BATCH = "--"; //$NON-NLS-1$
    private static final Pattern URL_INTEGRATED_SECURITY = Pattern.compile(
        ";\\s*" + SQLServerConstants.PROP_CONNECTION_INTEGRATED_SECURITY + "\\s*=\\s*\\{?\\s*true", Pattern.CASE_INSENSITIVE);
    private static final Pattern URL_JAVA_SCHEME = Pattern.compile(
        ";\\s*" + SQLServerConstants.PROP_CONNECTION_AUTHENTICATION_SCHEME + "\\s*=\\s*\\{?\\s*("
            + SQLServerConstants.AUTH_SCHEME_KERBEROS + "|" + SQLServerConstants.AUTH_NTLM + ")", Pattern.CASE_INSENSITIVE);

    // Delegate data type reading to the driver
    private final SystemDataTypeCache dataTypeCache = new SystemDataTypeCache();
    private final DatabaseCache databaseCache = new DatabaseCache();
    private final ServerLoginCache serverLoginCache = new ServerLoginCache();
    private final Map<String, SQLServerCodePage> codePages = new ConcurrentHashMap<>();
    @Nullable
    private volatile SQLServerAgent agent;

    private boolean supportsColumnProperty;
    private String serverVersion;
    private volatile Boolean supportsIsExternalColumn;
    private volatile Set<String> tableDetailColumns;

    private volatile transient boolean hasStatistics;
    // SERVERPROPERTY('BabelfishVersion') is not NULL. No initializer here nor for the edition and the version: the main session
    // opens, and they are read, inside the constructor of the superclass
    private boolean babelfishServer;
    // SERVERPROPERTY('EngineEdition'), 0 if not read; editions 1-4 are SQL Server itself (supportsDatabaseFiles)
    private int engineEdition;
    private static final int MIN_FILE_EDITION = 1;
    private static final int MAX_FILE_EDITION = 4;
    private static final int EDITION_AZURE_DATABASE = 5;
    private static final int EDITION_SYNAPSE = 6;
    // A Synapse serverless pool, or a warehouse or SQL analytics endpoint of Microsoft Fabric
    private static final int EDITION_SERVERLESS_OR_FABRIC = 11;
    private static final int EDITION_FABRIC_DATABASE = 12;
    private static final String SERVER_PROPERTIES_QUERY =
        "SELECT @@VERSION, CAST(SERVERPROPERTY('EngineEdition') AS int), CAST(SERVERPROPERTY('BabelfishVersion') AS varchar(128))"; //$NON-NLS-1$

    public SQLServerDataSource(DBRProgressMonitor monitor, DBPDataSourceContainer container)
        throws DBException
    {
        super(monitor, container, new SQLServerDialectMssql());
    }

    public boolean supportsColumnProperty() {
        return supportsColumnProperty;
    }

    /**
     * @deprecated This method is intended to be used only within
     * the {@code visibleIf} attribute of a navigator tree node.
     * <p>
     * This method will be removed once #16366 is implemented.
     */
    @Deprecated(forRemoval = true)
    public boolean supportsExternalTables() {
        if (supportsIsExternalColumn != null) {
            return supportsIsExternalColumn;
        }
        try (JDBCSession session = DBUtils.openMetaSession(new VoidProgressMonitor(), this, "Determine external tables availability")) {
            return supportsExternalTables(session);
        } catch (DBCException ignored) {
            return false;
        }
    }

    /**
     * The columns of {@code sys.tables} on temporal and memory-optimized tables and of {@code sys.hash_indexes} that this server
     * has: by version 2014, 2016 and 2017, but Azure tells another version. A failed read is thrown, so that no such table looks
     * like an ordinary one.
     */
    @NotNull
    Set<String> getTableDetailColumns(@NotNull JDBCSession session) throws SQLException {
        Set<String> columns = tableDetailColumns;
        if (columns == null) {
            columns = isBabelfish() ? Set.of() : new HashSet<>(JDBCUtils.queryStrings(session,
                "SELECT name FROM sys.all_columns WHERE object_id = OBJECT_ID('sys.tables')"
                    + " AND name IN ('temporal_type', 'history_retention_period', 'is_memory_optimized', 'durability_desc')"
                    + " OR object_id = OBJECT_ID('sys.hash_indexes') AND name = 'bucket_count'"));
            tableDetailColumns = columns;
        }
        return columns;
    }

    public boolean supportsExternalTables(JDBCSession session) {
        if (supportsIsExternalColumn != null) {
            return supportsIsExternalColumn;
        }
        if (isBabelfish()) {
            supportsIsExternalColumn = false;
            return false;
        }

        // The "is_external" column can be used to identify external tables support.
        // But not all SQL Server versions supports this column in the all_columns view
        // Sometimes checking the version does not work for some reason - see #15036
        // Let's check the existence of column directly at the database
        try {
            JDBCUtils.queryString(session, "SELECT TOP 1 is_external from sys.tables where 1<>1");
            this.supportsIsExternalColumn = true;
        } catch (Exception ignored) {
            this.supportsIsExternalColumn = false;
        }

        return supportsIsExternalColumn;
    }

    @NotNull
    @Override
    protected DBPDataSourceInfo createDataSourceInfo(@NotNull DBRProgressMonitor monitor, @NotNull JDBCDatabaseMetaData metaData) {
        SQLServerDataSourceInfo info = new SQLServerDataSourceInfo(this, metaData);
        if (isDataWarehouseServer(monitor)) {
            info.setSupportsResultSetScroll(false);
        }
        return info;
    }

    @NotNull
    @Override
    protected JDBCFactory createJdbcFactory() {
        if (!SQLServerUtils.isDriverSqlServer(getContainer().getDriver())) {
            return super.createJdbcFactory();
        }
        return new JDBCFactoryDefault() {
            @Override
            public JDBCStatement createStatement(
                @NotNull JDBCSession session,
                @NotNull JDBCObjectSupplier<java.sql.Statement> stmtSupplier,
                boolean disableLogging
            ) throws SQLException {
                return new SQLServerStatement(session, stmtSupplier, disableLogging);
            }

            @Override
            public JDBCPreparedStatement createPreparedStatement(
                @NotNull JDBCSession session,
                @NotNull JDBCObjectSupplier<PreparedStatement> stmtSupplier,
                @Nullable String sql,
                boolean disableLogging
            ) throws SQLException {
                return new SQLServerPreparedStatement(session, stmtSupplier, sql, disableLogging);
            }
        };
    }

    @NotNull
    @Override
    public ErrorType discoverErrorType(@NotNull Throwable error) {
        if (isPasswordExpired(error)) {
            return ErrorType.PASSWORD_EXPIRED;
        }
        // The error itself, not its getNextException() chain: see isPasswordExpired
        int errorCode = SQLState.getCodeFromException(error);
        if (errorCode == SQLServerConstants.EC_SQL_SERVER_LOGON_FAILED) {
            return ErrorType.AUTHENTICATION_FAILED;
        }
        if (errorCode == SQLServerConstants.EC_SESSION_KILLED) {
            // The session is gone: the driver reports 08S01 (connection closed) only from the next statement on
            return ErrorType.CONNECTION_LOST;
        }
        if (errorCode == SQLServerConstants.EC_NOT_ALLOWED_IN_MULTI_STATEMENT_TRANSACTION
            || errorCode == SQLServerConstants.EC_NOT_ALLOWED_IN_USER_TRANSACTION
            || errorCode == SQLServerConstants.EC_BACKUP_RESTORE_IN_TRANSACTION
            || errorCode == SQLServerConstants.EC_PROCEDURE_NOT_ALLOWED_IN_TRANSACTION) {
            return ErrorType.TRANSACTION_NOT_ALLOWED;
        }
        if (errorCode == SQLServerConstants.EC_UNIQUE_CONSTRAINT_VIOLATED
            || errorCode == SQLServerConstants.EC_UNIQUE_INDEX_VIOLATED) {
            return ErrorType.UNIQUE_KEY_VIOLATION;
        }
        return super.discoverErrorType(error);
    }

    public boolean isDataWarehouseServer(@NotNull DBRProgressMonitor monitor) {
        return getServerVersion(monitor).contains(SQLServerConstants.SQL_DW_SERVER_LABEL);
    }

    public String getServerVersion() {
        return serverVersion;
    }

    public boolean supportsTriggers() {
        return !isBabelfish() && !isSynapseDatabase();
    }

    public boolean supportsSynonyms() {
        return !isBabelfish();
    }

    public boolean supportsSequences() {
        return !isBabelfish() && !isSynapseDatabase();
    }

    /**
     * Whether the server is Babelfish: it says so, whichever driver connected, or the driver is the Babelfish one (a server
     * that does not know the property).
     */
    public boolean isBabelfish() {
        return babelfishServer || SQLServerUtils.isDriverBabelfish(getContainer().getDriver());
    }

    /**
     * Whether the server is Azure SQL Database or a SQL database in Microsoft Fabric (the same engine), or the driver is an
     * Azure one. Only for what such a server does not have. Whether a session changes its database goes by the driver
     * ({@link SQLServerExecutionContext#supportsCatalogChange}): while it may, a query window that belongs to another
     * database is refused by the server, and otherwise nothing tells that it stays in the current one.
     */
    public boolean isAzureDatabase() {
        return isAzureDatabaseServer() || SQLServerUtils.isDriverAzure(getContainer().getDriver());
    }

    /**
     * Whether the server itself says that it is Azure SQL Database or a SQL database in Microsoft Fabric. For what an Azure
     * SQL Managed Instance has and they do not (SQL Server Agent, the error log, {@code sys.master_files}, event sessions of
     * the server): the Azure drivers connect to it too.
     */
    public boolean isAzureDatabaseServer() {
        return engineEdition == EDITION_AZURE_DATABASE || engineEdition == EDITION_FABRIC_DATABASE;
    }

    /**
     * Refuses a text with a character that a varchar, char or text column would store as another one.
     *
     * @param columnName for the message, as the type
     */
    public void checkCodePage(
        @NotNull DBRProgressMonitor monitor,
        @NotNull String columnName,
        @NotNull String columnType,
        @NotNull String collation,
        @Nullable Object value
    ) throws DBCException {
        codePages.computeIfAbsent(collation, name -> new SQLServerCodePage(this, name)).checkValue(monitor, columnName, columnType, value);
    }

    public boolean isSynapseDatabase() {
        return engineEdition == EDITION_SYNAPSE || isServerlessOrFabric();
    }

    /**
     * Whether the server is a warehouse or a SQL analytics endpoint of Microsoft Fabric, or a Synapse serverless pool: they
     * give the same edition.
     */
    public boolean isServerlessOrFabric() {
        return engineEdition == EDITION_SERVERLESS_OR_FABRIC;
    }

    /**
     * Whether the server has {@code BACKUP DATABASE} and {@code RESTORE DATABASE}.
     */
    public boolean supportsBackup() {
        return !isBabelfish() && !isAzureDatabase() && !isSynapseDatabase();
    }

    /**
     * Whether users manage the database files and filegroups of this server ({@code ALTER DATABASE … ADD FILE}): SQL Server
     * itself ({@code SERVERPROPERTY('EngineEdition')} 1-4: Personal/Desktop, Standard, Enterprise/Developer, Express). Azure
     * SQL Database (5), Synapse (6, 11), Azure SQL Managed Instance (8) and Azure SQL Edge (9) manage the files
     * themselves or take other forms of the statement; Babelfish has no such files. Also false when the edition could not
     * be read. Shows the Object Explorer Storage folder of a database (docs/chromite/mssql-storage.md).
     */
    public boolean supportsDatabaseFiles() {
        return !isBabelfish() && engineEdition >= MIN_FILE_EDITION && engineEdition <= MAX_FILE_EDITION;
    }

    public boolean isAtLeastV16() {
        return getInfo().getDatabaseVersion().getMajor() >= 16;
    }

    private String getServerVersion(DBRProgressMonitor monitor) {
        if (serverVersion == null) {
            try (JDBCSession session = DBUtils.openMetaSession(monitor, this, "Read server version")) {
                readServerProperties(session);
            } catch (Exception e) {
                log.debug("Error reading SQL Server version: " + e.getMessage());
                serverVersion = "";
            }
        }
        return serverVersion;
    }

    /**
     * Asks the server once what it is, on the first session of the connection: the dialect and the queries after it depend on
     * the answer. A server that does not answer is taken for SQL Server, unless the driver says otherwise.
     */
    void readServerProperties(@NotNull Connection connection) {
        if (serverVersion != null) {
            return;
        }
        String version = null;
        try (java.sql.Statement dbStat = connection.createStatement();
             ResultSet dbResult = dbStat.executeQuery(SERVER_PROPERTIES_QUERY)) {
            if (dbResult.next()) {
                version = dbResult.getString(1);
                engineEdition = dbResult.getInt(2);
                babelfishServer = dbResult.getString(3) != null;
            }
        } catch (SQLException e) {
            log.debug("Error reading SQL Server properties: " + e.getMessage());
        }
        serverVersion = CommonUtils.notEmpty(version);
    }

    public DatabaseCache getDatabaseCache() {
        return databaseCache;
    }

    @Association
    public List<SQLServerLogin> getLogins(@NotNull DBRProgressMonitor monitor) throws DBException {
        return serverLoginCache.getAllObjects(monitor, this);
    }

    @Association
    public SQLServerLogin getLogin(@NotNull DBRProgressMonitor monitor, @NotNull String loginName) throws DBException {
        return serverLoginCache.getObject(monitor, this, loginName);
    }

    public ServerLoginCache getServerLoginCache() {
        return serverLoginCache;
    }

    /**
     * The "SQL Server Agent" node: a list of one (navigator tree items are lists), empty on servers without an agent
     * (Azure SQL Database, Synapse, Babelfish).
     */
    @Association
    @NotNull
    public List<SQLServerAgent> getAgent(@NotNull DBRProgressMonitor monitor) {
        SQLServerAgent current = agent;
        if (current == null) {
            current = new SQLServerAgent(this);
            current.readState(monitor);
            agent = current;
        }
        return current.isAvailable() ? List.of(current) : List.of();
    }

    /**
     * The Microsoft driver receives the rest of an open result into memory before it sends the connection's next batch, and
     * ignores the next statement's cancel until then. Its cancel reaches only its own statement. Other drivers (jTDS) are
     * not known to do so.
     */
    @NotNull
    @Override
    public JDBCResultReading getResultReading(@Nullable java.sql.Statement statement) throws SQLException {
        return (statement == null ? SQLServerUtils.isDriverSqlServer(getContainer().getDriver())
            : statement.getClass().getName().startsWith(MICROSOFT_DRIVER_PACKAGE))
            ? JDBCResultReading.RECEIVED_BY_NEXT : super.getResultReading(statement);
    }

    /**
     * Sends a batch without a statement: @@ROWCOUNT, @@ERROR and the transaction stay as they are.
     */
    @Override
    protected void receiveOpenResults(@NotNull Connection connection) throws SQLException {
        try (java.sql.Statement statement = connection.createStatement()) {
            // The connection's own query timeout is for the user's statements
            statement.setQueryTimeout(0);
            statement.execute(EMPTY_BATCH);
        }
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
        if (!getContainer().getPreferenceStore().getBoolean(ModelPreferences.META_CLIENT_NAME_DISABLE)) { // App name
            properties.put(
                SQLServerUtils.isDriverJtds(getContainer().getDriver())
                    ? SQLServerConstants.APPNAME_CLIENT_PROPERTY : SQLServerConstants.APPLICATION_NAME_CLIENT_PROPERTY,
                GeneralUtils.truncateText(DBUtils.getClientApplicationName(getContainer(), context, purpose), 64));
        }

        if (SQLServerUtils.isDriverSqlServer(getContainer().getDriver())) {
            // Starting microsoft driver version 10.1 defaulted the encrypt option to true (previously false)
            // thus the driver will look for a certificate to validate unless trustServerCertificate is set to true
            // (i.e. do not validate, trust all when encrypt option is enabled)
            boolean trustCertificate = CommonUtils.getBoolean(
                connectionInfo.getProviderProperty(SQLServerConstants.PROP_SSL_TRUST_SERVER_CERTIFICATE),
                false);
            if (trustCertificate) {
                properties.put(SQLServerConstants.PROP_DRIVER_TRUST_SERVER_CERTIFICATE, Boolean.TRUE.toString());
            }
        }

        final DBWHandlerConfiguration sslConfig = getContainer().getActualConnectionConfiguration().getHandler(SQLServerConstants.HANDLER_SSL);
        if (sslConfig != null && sslConfig.isEnabled()) {
            initSSL(monitor, properties, sslConfig);
        } else if (CommonUtils.isEmpty(properties.getProperty(PROP_ENCRYPT_SSL))) {
            properties.setProperty(PROP_ENCRYPT_SSL, "false");
        }

        return properties;
    }

    /**
     * The driver's own error for a missing Windows library ("This driver is not configured for integrated authentication") does not tell
     * that the library exists for Windows only. The final URL and properties are read, because each of them may ask for the integrated
     * login or for a scheme that is written in Java and works everywhere.
     */
    @Override
    protected void validateConnectionParameters(
        @NotNull DBRProgressMonitor monitor,
        @Nullable String url,
        @NotNull Properties connectProps
    ) throws DBCException {
        super.validateConnectionParameters(monitor, url, connectProps);
        DBPDriver driver = getContainer().getDriver();
        if (RuntimeUtils.isWindows() || !SQLServerUtils.isDriverSqlServer(driver) || SQLServerUtils.isDriverJtds(driver)) {
            return;
        }
        String connectionUrl = CommonUtils.notEmpty(url);
        boolean integrated = URL_INTEGRATED_SECURITY.matcher(connectionUrl).find()
            || CommonUtils.toBoolean(connectProps.getProperty(SQLServerConstants.PROP_CONNECTION_INTEGRATED_SECURITY));
        String scheme = connectProps.getProperty(SQLServerConstants.PROP_CONNECTION_AUTHENTICATION_SCHEME);
        boolean javaScheme = URL_JAVA_SCHEME.matcher(connectionUrl).find()
            || SQLServerConstants.AUTH_SCHEME_KERBEROS.equalsIgnoreCase(scheme)
            || SQLServerConstants.AUTH_NTLM.equalsIgnoreCase(scheme);
        if (integrated && !javaScheme) {
            throw new DBCException(SQLServerMessages.authentication_windows_unsupported);
        }
    }

    private void initSSL(DBRProgressMonitor monitor, Properties properties, DBWHandlerConfiguration sslConfig) throws DBCException {
        monitor.subTask("Install SSL certificates");

        try {
//            SSLHandlerTrustStoreImpl.initializeTrustStore(monitor, this, sslConfig);
//            DBACertificateStorage certificateStorage = getContainer().getPlatform().getCertificateStorage();
//            String keyStorePath = certificateStorage.getKeyStorePath(getContainer(), "ssl").getAbsolutePath();

            properties.put(PROP_ENCRYPT_SSL, "true");

            final String keystoreFileProp;
            final String keystorePasswordProp;

            if (DBWorkbench.isDistributed() || DBWorkbench.getPlatform().getApplication().isMultiuser()) {
                var trustStoreData = SSLHandlerTrustStoreImpl.readTrustStoreData(
                    sslConfig, SSLHandlerTrustStoreImpl.PROP_SSL_KEYSTORE);
                if (trustStoreData != null && trustStoreData.length != 0) {
                    keystoreFileProp = saveTrustStoreToFile(trustStoreData);
                } else {
                    keystoreFileProp = null;
                }
                keystorePasswordProp = sslConfig.getSecureProperty(SSLHandlerTrustStoreImpl.PROP_SSL_KEYSTORE_PASSWORD);
            } else if (CommonUtils.isEmpty(sslConfig.getStringProperty(SSLHandlerTrustStoreImpl.PROP_SSL_METHOD))) {
                // Backward compatibility
                keystoreFileProp = sslConfig.getStringProperty(SQLServerConstants.PROP_SSL_KEYSTORE);
                keystorePasswordProp = sslConfig.getStringProperty(SQLServerConstants.PROP_SSL_KEYSTORE_PASSWORD);
            } else {
                keystoreFileProp = sslConfig.getStringProperty(SSLHandlerTrustStoreImpl.PROP_SSL_KEYSTORE);
                keystorePasswordProp = sslConfig.getPassword();
            }

            if (!CommonUtils.isEmpty(keystoreFileProp)) {
                properties.put("trustStore", keystoreFileProp);
            }

            if (!CommonUtils.isEmpty(keystorePasswordProp)) {
                properties.put("trustStorePassword", keystorePasswordProp);
            }

            final String keystoreHostnameProp = sslConfig.getStringProperty(SQLServerConstants.PROP_SSL_KEYSTORE_HOSTNAME);
            if (!CommonUtils.isEmpty(keystoreHostnameProp)) {
                properties.put("hostNameInCertificate", keystoreHostnameProp);
            }
        } catch (Exception e) {
            throw new DBCException("Error initializing SSL trust store", e);
        }
    }

    @Override
    protected Connection openConnection(@NotNull DBRProgressMonitor monitor, @Nullable JDBCExecutionContext context, @NotNull String purpose) throws DBCException {
        try {
            return super.openConnection(monitor, context, purpose);
        } catch (DBCException e) {
            if (SQLServerUtils.isDriverSqlServer(getContainer().getDriver())
                && isPasswordExpired(e)
                && updateExpiredPassword()) {
                return super.openConnection(monitor, context, purpose);
            }
            throw e;
        }
    }

    private boolean isPasswordExpired(@NotNull Throwable error) {
        for (Throwable cause = error; cause != null; cause = cause.getCause()) {
            if (cause instanceof SQLException sqle) {
                int topCode = sqle.getErrorCode();
                if (topCode != SQLServerConstants.EC_SQL_SERVER_LOGON_FAILED && topCode != SQLServerConstants.EC_PASSWORD_EXPIRED
                    && topCode != SQLServerConstants.EC_PASSWORD_MUST_CHANGE) {
                    // Not a login error: its chain is not read. For an error of a statement in a batch the driver builds
                    // getNextException() by reading the statement's later results ahead, and those results (update
                    // counts, result sets) are then lost to the query window (docs/chromite/sql-batch-errors.md)
                    continue;
                }
                // Check chained SQL exceptions for specific password expiry error codes
                for (SQLException se = sqle; se != null; se = se.getNextException()) {
                    int code = se.getErrorCode();
                    if (code == SQLServerConstants.EC_PASSWORD_EXPIRED
                        || code == SQLServerConstants.EC_PASSWORD_MUST_CHANGE) {
                        return true;
                    }
                }
                // Fallback: check login failure message for password expiry indicators
                if (sqle.getErrorCode() == SQLServerConstants.EC_SQL_SERVER_LOGON_FAILED) {
                    String message = sqle.getMessage();
                    if (message != null) {
                        String lower = message.toLowerCase(Locale.ROOT);
                        if (lower.contains("password")
                            && (lower.contains("expired") || lower.contains("must be changed"))) {
                            return true;
                        }
                    }
                }
            }
        }
        return false;
    }

    /**
     * Prompts the user to enter a new password after detecting an expired password.
     * The MSSQL JDBC driver does not support changing expired passwords during login,
     * so the user must change the password externally (via SSMS, sqlcmd, or a DBA)
     * and then enter the new password here so DBeaver can update stored credentials.
     */
    private boolean updateExpiredPassword() {
        if (DBWorkbench.getPlatform().getApplication().isHeadlessMode()) {
            return false;
        }
        DBPConnectionConfiguration connectionInfo = getContainer().getActualConnectionConfiguration();

        DBAPasswordChangeInfo passwordInfo = DBWorkbench.getPlatformUI().promptUserPasswordChange(
            SQLServerMessages.password_expired_prompt,
            connectionInfo.getUserName(),
            connectionInfo.getUserPassword(),
            false,
            false);
        if (passwordInfo == null || CommonUtils.isEmpty(passwordInfo.getNewPassword())) {
            return false;
        }

        connectionInfo.setUserPassword(passwordInfo.getNewPassword());
        getContainer().getConnectionConfiguration().setUserPassword(passwordInfo.getNewPassword());
        if (!getContainer().isTemporary()) {
            getContainer().persistConfiguration();
        }
        return true;
    }

    @NotNull
    @Override
    protected JDBCExecutionContext createExecutionContext(@NotNull JDBCRemoteInstance instance, @NotNull String type) {
        return new SQLServerExecutionContext(instance, type);
    }

    @Override
    protected void initializeContextState(
        @NotNull DBRProgressMonitor monitor,
        @NotNull JDBCExecutionContext context,
        @Nullable JDBCExecutionContext initFrom
    ) throws DBException {
        super.initializeContextState(monitor, context, initFrom);
        ((SQLServerExecutionContext) context).resetLockWait();
        if (initFrom != null) {
            if (!isDataWarehouseServer(monitor)) {
                SQLServerExecutionContext ssContext = (SQLServerExecutionContext) initFrom;
                // By name: the database list may not hold the source's database (an Object Explorer filter, a connection
                // that lists one database), and Invalidate/Reconnect reopens a session from itself, so a database not
                // set here would still be shown while the new session runs in the login's default database
                if (((SQLServerExecutionContext)context).setCurrentDatabaseFrom(monitor, ssContext)) {
                    // By name: Invalidate/Reconnect runs this under the instance's exclusive lock, and reading the schema list
                    // here waited for a thread that held the list while it waited for that lock
                    ((SQLServerExecutionContext)context).setDefaultSchemaFrom(ssContext);
                }
            }
        } else {
            ((SQLServerExecutionContext)context).refreshDefaults(monitor, true);
        }
    }

    @Override
    public Object getDataSourceFeature(String featureId) {
        return switch (featureId) {
            case DBPDataSource.FEATURE_LIMIT_AFFECTS_DML -> true;
            case DBPDataSource.FEATURE_MAX_STRING_LENGTH -> 8000;
            default -> super.getDataSourceFeature(featureId);
        };
    }

    @Override
    public void initialize(@NotNull DBRProgressMonitor monitor) throws DBException {
        super.initialize(monitor);

        this.dataTypeCache.getAllObjects(monitor, this);
        this.databaseCache.getAllObjects(monitor, this);

        try (JDBCSession session = DBUtils.openMetaSession(monitor, this, "Load data source meta info")) {
            try {
                JDBCUtils.queryString(session, "SELECT COLUMNPROPERTY(0, NULL, NULL)");
                this.supportsColumnProperty = true;
            } catch (Exception e) {
                this.supportsColumnProperty = false;
            }
        } catch (Throwable e) {
            log.error("Error during connection initialization", e);
        }
    }

    //////////////////////////////////////////////////////////////////
    // Data types

    @NotNull
    @Override
    public DBPDataKind resolveDataKind(@NotNull String typeName, int valueType) {
        return getLocalDataType(valueType).getDataKind();
    }

    @NotNull
    @Override
    public List<SQLServerDataType> getLocalDataTypes() {
        return dataTypeCache.getCachedObjects();
    }

    /**
     * The server's own type of this id, or null: a user type (id above 256, the database's type list) or the base of a type
     * that has no system type of its own (240 of CLR types, 243 of table types). No type is made up for an unknown id: a
     * type named by the number was cached with the system types and written into DDL ({@code c 259}, {@code FROM 240}).
     */
    @Nullable
    SQLServerDataType getSystemDataType(int systemTypeId) {
        for (SQLServerDataType dt : dataTypeCache.getCachedObjects()) {
            if (dt.getObjectId() == systemTypeId) {
                return dt;
            }
        }
        return null;
    }

    @Nullable
    @Override
    public SQLServerDataType getLocalDataType(String typeName) {
        return dataTypeCache.getCachedObject(typeName);
    }

    @Nullable
    @Override
    public SQLServerDataType getLocalDataType(int typeID) {
        DBSDataType dt = super.getLocalDataType(typeID);
        if (dt == null) {
            log.debug("System data type " + typeID + " not found");
        }
        return (SQLServerDataType) dt;
    }

    @NotNull
    @Override
    public String getDefaultDataTypeName(@NotNull DBPDataKind dataKind) {
        return switch (dataKind) {
            case BOOLEAN -> "bit";
            case NUMERIC -> "int";
            case STRING -> "varchar";
            case DATETIME -> SQLServerConstants.TYPE_DATETIME;
            case BINARY, CONTENT -> "varbinary";
            case ROWID -> "uniqueidentifier";
            default -> super.getDefaultDataTypeName(dataKind);
        };
    }

    //////////////////////////////////////////////////////////
    // Databases

    protected boolean isShowAllSchemas() {
        return CommonUtils.toBoolean(getContainer().getConnectionConfiguration().getProviderProperty(SQLServerConstants.PROP_SHOW_ALL_SCHEMAS));
    }

    //////////////////////////////////////////////////////////////
    // Databases

    @Association
    public Collection<SQLServerDatabase> getDatabases(DBRProgressMonitor monitor) throws DBException {
        return databaseCache.getAllObjects(monitor, this);
    }

    public SQLServerDatabase getDatabase(DBRProgressMonitor monitor, String name) throws DBException {
        return databaseCache.getObject(monitor, this, name);
    }

    public SQLServerDatabase getDatabase(DBRProgressMonitor monitor, long dbId) throws DBException {
        for (SQLServerDatabase db : databaseCache.getAllObjects(monitor, this)) {
            if (db.getDatabaseId() == dbId) {
                return db;
            }
        }
        return null;
    }

    public SQLServerDatabase getDatabase(String name) {
        return databaseCache.getCachedObject(name);
    }

    public SQLServerDatabase getDefaultDatabase(@NotNull DBRProgressMonitor monitor) {
        return ((SQLServerExecutionContext)getDefaultInstance().getDefaultContext(monitor, true)).getDefaultCatalog();
    }

    @Nullable
    @Override
    public Collection<? extends DBSObject> getChildren(@NotNull DBRProgressMonitor monitor) throws DBException {
        return databaseCache.getAllObjects(monitor, this);
    }

    @Override
    public DBSObject getChild(@NotNull DBRProgressMonitor monitor, @NotNull String childName) throws DBException {
        return databaseCache.getObject(monitor, this, childName);
    }

    @NotNull
    @Override
    public Class<? extends DBSObject> getPrimaryChildType(@Nullable DBRProgressMonitor monitor) {
        return SQLServerDatabase.class;
    }

    @Override
    public void cacheStructure(@NotNull DBRProgressMonitor monitor, int scope) throws DBException {
        databaseCache.getAllObjects(monitor, this);
    }

    @Override
    public DBSObject refreshObject(@NotNull DBRProgressMonitor monitor) throws DBException {
        databaseCache.clearCache();
        serverLoginCache.clearCache();
        agent = null;
        hasStatistics = false;
        return super.refreshObject(monitor);
    }

    @Override
    public DBCQueryTransformer createQueryTransformer(@NotNull DBCQueryTransformType type) {
        if (type == DBCQueryTransformType.RESULT_SET_LIMIT) {
            return isLimitedByTextOnly() ? new SQLServerQueryTransformerLimit() : new QueryTransformerTop();
        }
        if (type == DBCQueryTransformType.SCRIPT_ROW_LIMIT) {
            return new QueryTransformerTop();
        }
        return super.createQueryTransformer(type);
    }

    @Override
    public <T> T getAdapter(@NotNull Class<T> adapter) {
        if (adapter == DBSStructureAssistant.class) {
            return adapter.cast(new SQLServerStructureAssistant(this));
        } else if (adapter == DBAServerSessionManager.class) {
            return adapter.cast(new SQLServerSessionManager(this));
        } else if (adapter == DBAUserPasswordManager.class) {
            return adapter.cast(new SQLServerLoginPasswordManager(this));
        } else if ((adapter == DBCQueryPlanner.class || adapter == SQLActualPlanProvider.class)
            && SQLServerQueryPlanner.isSupported(getContainer().getDriver()) && !isBabelfish()) {
            // Chromite: the provider answers the same before connecting (SQLServerDataSourceProvider)
            return adapter.cast(new SQLServerQueryPlanner(this));
        }
        return super.getAdapter(adapter);
    }

    /**
     * The line the server gives counts from the start of the batch, but in an error of a procedure, a function or a trigger
     * that the batch ran it counts in that module, and in dynamic SQL in the dynamic text. There is no position then, and the
     * callers show where the batch starts. The server says nothing about dynamic SQL, so its line is only recognised when the
     * batch has no such line.
     */
    @Override
    public ErrorPosition[] getErrorPosition(@NotNull DBRProgressMonitor monitor, @NotNull DBCExecutionContext context, @NotNull String query, @NotNull Throwable error) {
        Throwable rootCause = CommonUtils.getRootCause(error);
        if (rootCause != null && SQLServerConstants.SQL_SERVER_EXCEPTION_CLASS_NAME.equals(rootCause.getClass().getName())) {
            // Read line number from SQLServerError class
            try {
                Object serverError = rootCause.getClass().getMethod("getSQLServerError").invoke(rootCause);
                if (serverError != null) {
                    Object serverErrorLine = BeanUtils.readObjectProperty(serverError, "lineNumber");
                    String module = CommonUtils.toString(BeanUtils.readObjectProperty(serverError, "procedureName"));
                    if (serverErrorLine instanceof Number number && number.longValue() <= query.chars().filter(c -> c == '\n').count() + 1
                        && (module.isEmpty() || isModuleDefinedIn(query, module))) {
                        ErrorPosition pos = new ErrorPosition();
                        pos.line = number.intValue() - 1;
                        return new ErrorPosition[] {pos};
                    }
                }
            } catch (Throwable e) {
                // ignore
            }
        }

        return super.getErrorPosition(monitor, context, query, error);
    }

    /**
     * Whether the batch creates or alters the module an error names: the server compiles it as a part of the batch and does not
     * run it. It names such a module as the definition does, without the schema, and a procedure or function that ran with it.
     */
    private boolean isModuleDefinedIn(@NotNull String query, @NotNull String module) {
        String name = "(?:" + Pattern.quote("[" + module.replace("]", "]]") + "]") + "|"
            + Pattern.quote("\"" + module.replace("\"", "\"\"") + "\"") + "|" + Pattern.quote(module) + ")(?![\\w@$#.])";
        return Pattern.compile("\\b(?:CREATE|ALTER)\\s+(?:PROC|PROCEDURE|FUNCTION|TRIGGER|VIEW)\\s+"
                + "(?:(?:\\[(?:[^]]|]])*]|\"[^\"]*\"|[^\\s.\\[\"]+)\\s*\\.\\s*)*" + name, Pattern.CASE_INSENSITIVE | Pattern.UNICODE_CASE)
            .matcher(SQLUtils.stripComments(getSQLDialect(), query)).find();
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
        if (isAzureDatabase() || isBabelfish() || isDataWarehouseServer(monitor)) {
            hasStatistics = true;
            return;
        }
        try (JDBCSession session = DBUtils.openMetaSession(monitor, this, "Load schema statistics")) {
            try (JDBCStatement dbStat = session.createStatement()) {
                try (JDBCResultSet dbResult = dbStat.executeQuery("SELECT database_id, SUM(size)\n" +
                    "FROM sys.master_files WITH(NOWAIT)\n" +
                    "GROUP BY database_id")) {
                    while (dbResult.next()) {
                        long dbId = JDBCUtils.safeGetLong(dbResult, 1);
                        long bytes = dbResult.getLong(2) * 8 * 1024;
                        SQLServerDatabase database = getDatabase(monitor, dbId);
                        if (database != null) {
                            database.setDatabaseTotalSize(bytes);
                        }
                    }
                }
            }
        } catch (SQLException e) {
            throw new DBCException("Error reading database statistics", e);
        } finally {
            hasStatistics = true;
        }
    }

    /**
     * Asked only where the driver may limit the rows, so not when {@link #isLimitedByTextOnly}.
     * Returns true if the query targets a table-valued function (TVF), or if the queried table
     * has a clustered COLUMNSTORE index. In both cases, TOP-based row limit injection is forced:
     * TVFs require it because SET ROWCOUNT (the fallback) is a session-level setting that also
     * limits DML inside multi-statement TVFs, causing the function to return fewer rows than
     * expected before the outer WHERE/ORDER BY is applied. Clustered COLUMNSTORE index tables
     * require it because they do not support scrollable result sets.
     */
    @Override
    public boolean isForceTransform(DBCSession session, SQLQuery sqlQuery) {
        try {
            Statement statement = SQLSemanticProcessor.parseQuery(this.sqlDialect, sqlQuery.getText());
            if (statement instanceof PlainSelect plainSelect
                && plainSelect.getFromItem() instanceof TableFunction) {
                return true;
            }
        } catch (DBException e) {
            log.debug("Could not parse query to check for table-valued function", e);
        }
        try {
            SQLServerTableBase table = SQLServerUtils.getTableFromQuery(session, sqlQuery, this);
            return table != null && table.isClustered(session.getProgressMonitor());
        } catch (DBException | SQLException e) {
            log.debug("Table not found. ", e);
        }
        return false;
    }

    /**
     * The row limit of the driver is SET ROWCOUNT, which also cuts the statements inside the functions that a query calls. And
     * without a cursor there is none that the server refuses, as on a table with a clustered columnstore index.
     * Other servers with this dialect, and jTDS, keep what they had: nobody has tried the limit in the text there.
     */
    @Override
    public boolean isLimitedByTextOnly() {
        return SQLServerUtils.isDriverMicrosoft(getContainer().getDriver())
            && !isBabelfish()
            && !isSynapseDatabase()
            && isServerVersionAtLeast(SQLServerConstants.SQL_SERVER_2005_VERSION_MAJOR, 0);
    }

    @Override
    public boolean isLimitApplicableTo(SQLQuery query) {
        boolean hasNextValExpr = false;
        try {
            Statement statement = SQLSemanticProcessor.parseQuery(this.sqlDialect, query.getText());
            if (statement instanceof PlainSelect plainSelect) {
                if (plainSelect.getFromItem() == null) {
                    hasNextValExpr = plainSelect.getSelectItems()
                        .stream()
                        .anyMatch(item -> item.getExpression() instanceof NextValExpression);
                }
            }
        } catch (DBCException e) {
            log.error("Can't parse query " + query.getText(), e);
        }
        return !hasNextValExpr;
    }

    @NotNull
    @Override
    public List<DBSObjectContainer> getPublicScopes(@NotNull DBRProgressMonitor monitor) throws DBException {
        var tempdb = getDatabase(monitor, SQLServerConstants.TEMPDB_DATABASE);
        if (tempdb != null) {
            var dbo = tempdb.getSchema(monitor, SQLServerConstants.DEFAULT_SCHEMA_NAME);
            if (dbo != null) {
                return List.of(dbo);
            }
        }
        return List.of();
    }

    public static class DatabaseCache extends JDBCObjectCache<SQLServerDataSource, SQLServerDatabase> {
        DatabaseCache() {
            setListOrderComparator(DBUtils.nameComparator());
        }

        @Override
        protected boolean isReadAgainForMissingObject() {
            return true;
        }

        @NotNull
        @Override
        protected JDBCStatement prepareObjectsStatement(@NotNull JDBCSession session, @NotNull SQLServerDataSource owner) throws SQLException {
            StringBuilder sql = new StringBuilder("SELECT db.* FROM sys.databases db");
            DBPDataSourceContainer container = owner.getContainer();
            DBPConnectionConfiguration configuration = container.getConnectionConfiguration();
            String property = configuration.getProviderProperty(SQLServerConstants.PROP_SHOW_ALL_DATABASES);
            // By default we will show all databases only for SQL Server
            // And for other databases if "Show All databases" setting is enabled
            boolean showSpecifiedDatabase = property != null && !CommonUtils.getBoolean(property) ||
                (property == null && (SQLServerUtils.isDriverBabelfish(container.getDriver()) || SQLServerUtils.isDriverAzure(container.getDriver())));
            String databaseName = configuration.getDatabaseName();
            boolean useCurrentDatabaseName = showSpecifiedDatabase && CommonUtils.isEmpty(databaseName);
            if (useCurrentDatabaseName) {
                sql.append("\nWHERE db.name = db_name()");
            } else if (showSpecifiedDatabase) {
                sql.append("\nWHERE db.name = ?");
            }
            JDBCPreparedStatement dbStat;
            if (!showSpecifiedDatabase) {
                DBSObjectFilter databaseFilters = container.getObjectFilter(
                    SQLServerDatabase.class,
                    null,
                    false);
                if (databaseFilters != null && databaseFilters.isEnabled()) {
                    JDBCUtils.appendFilterClause(
                        sql,
                        databaseFilters,
                        "name",
                        true,
                        owner);
                }
                sql.append("\nORDER BY db.name");
                dbStat = session.prepareStatement(sql.toString());
                if (databaseFilters != null) {
                    JDBCUtils.setFilterParameters(dbStat, 1, databaseFilters);
                }
            } else {
                dbStat = session.prepareStatement(sql.toString());
                if (!useCurrentDatabaseName) {
                    dbStat.setString(1, databaseName);
                }
            }
            return dbStat;
        }

        @Override
        protected SQLServerDatabase fetchObject(@NotNull JDBCSession session, @NotNull SQLServerDataSource owner, @NotNull JDBCResultSet resultSet) {
            String databaseName = JDBCUtils.safeGetString(resultSet, "name");
            if (CommonUtils.isEmpty(databaseName)) {
                log.debug("Empty database name fetched");
                return null;
            }
            return new SQLServerDatabase(session, owner, resultSet, databaseName);
        }

    }

    private static class SystemDataTypeCache extends JDBCObjectCache<SQLServerDataSource, SQLServerDataType> {
        @NotNull
        @Override
        protected JDBCStatement prepareObjectsStatement(@NotNull JDBCSession session, @NotNull SQLServerDataSource sqlServerDataSource) throws SQLException {
            return session.prepareStatement("SELECT * FROM sys.types WHERE is_user_defined = 0 order by name");
        }

        @Override
        protected SQLServerDataType fetchObject(@NotNull JDBCSession session, @NotNull SQLServerDataSource dataSource, @NotNull JDBCResultSet resultSet) {
            return new SQLServerDataType(dataSource, resultSet);
        }
    }

    public static class ServerLoginCache extends JDBCObjectCache<SQLServerDataSource, SQLServerLogin> {

        @NotNull
        @Override
        protected JDBCStatement prepareObjectsStatement(@NotNull JDBCSession session, @NotNull SQLServerDataSource dataSource) throws SQLException {
            return session.prepareStatement("SELECT * FROM sys.server_principals");
        }

        @Nullable
        @Override
        protected SQLServerLogin fetchObject(
            @NotNull JDBCSession session,
            @NotNull SQLServerDataSource dataSource,
            @NotNull JDBCResultSet resultSet
        ) {
            String loginName = JDBCUtils.safeGetString(resultSet, "name");
            if (CommonUtils.isNotEmpty(loginName)) {
                return new SQLServerLogin(dataSource, loginName, resultSet);
            }
            return null;
        }
    }
}
