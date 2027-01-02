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
package com.seizia.chromite.model.impl.jdbc;

import org.jkiss.api.ObjectWithContextParameters;
import org.jkiss.api.verification.FileSystemAccessVerifyer;
import org.jkiss.api.verification.ObjectWithVerification;
import org.jkiss.code.NotNull;
import org.jkiss.code.Nullable;
import com.seizia.chromite.DBDatabaseException;
import org.jkiss.dbeaver.DBException;
import com.seizia.chromite.Log;
import com.seizia.chromite.ModelPreferences;
import com.seizia.chromite.model.*;
import com.seizia.chromite.model.access.DBAAuthCredentials;
import com.seizia.chromite.model.access.DBAAuthModel;
import com.seizia.chromite.model.app.DBPProject;
import com.seizia.chromite.model.connection.*;
import com.seizia.chromite.model.data.DBDComplexValue;
import com.seizia.chromite.model.exec.*;
import com.seizia.chromite.model.exec.jdbc.JDBCDatabaseMetaData;
import com.seizia.chromite.model.exec.jdbc.JDBCFactory;
import com.seizia.chromite.model.exec.jdbc.JDBCSession;
import com.seizia.chromite.model.exec.jdbc.JDBCStatement;
import com.seizia.chromite.model.impl.AbstractDataSource;
import com.seizia.chromite.model.impl.auth.AuthModelDatabaseNative;
import com.seizia.chromite.model.impl.jdbc.exec.JDBCConnectionImpl;
import com.seizia.chromite.model.impl.jdbc.exec.JDBCFactoryDefault;
import com.seizia.chromite.model.messages.ModelMessages;
import com.seizia.chromite.model.runtime.DBRProgressMonitor;
import com.seizia.chromite.model.runtime.VoidProgressMonitor;
import com.seizia.chromite.model.sql.SQLConstants;
import com.seizia.chromite.model.sql.SQLDialect;
import com.seizia.chromite.model.sql.SQLState;
import com.seizia.chromite.model.struct.DBSDataType;
import com.seizia.chromite.model.struct.DBSInstanceContainer;
import com.seizia.chromite.model.struct.DBSObject;
import com.seizia.chromite.model.struct.DBSObjectContainer;
import com.seizia.chromite.runtime.DBWorkbench;
import com.seizia.chromite.utils.GeneralUtils;
import com.seizia.chromite.utils.RuntimeUtils;
import org.jkiss.utils.CommonUtils;
import org.jkiss.utils.IOUtils;
import org.osgi.framework.Version;

import java.io.IOException;
import java.net.SocketException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.*;
import java.util.*;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * JDBC data source
 *
 * 설계: 데이터 원본 정보({@link #getInfo()})는 연결할 때 {@link #initialize}에서 엔진의 정보 클래스로 만든다
 * ({@link #createDataSourceInfo}). 실행 엔진은 이 정보로 한 문장의 여러 결과를 읽을지({@code supportsMultipleResults}), 배치의
 * 문장 오류 뒤를 계속 읽을지({@code isMultipleResultsFetchBroken}), 트랜잭션을 쓰는지를 정한다. 그래서 새로 고침
 * ({@link #refreshObject})은 정보를 버리지 않는다. 서버를 다시 읽는 엔진은 새로 고침에서 {@link #initialize}를 불러 새 정보를 만든다.
 *
 * 변경 이력:
 * - 2026-11-12 {@link #refreshObject}가 정보를 빈 {@link JDBCDataSourceInfo}로 바꾸지 않음. 탐색기 새로 고침이나 쿼리 창의
 *   DDL 뒤 새로 고침 다음에 SQL Server 배치의 둘째 결과부터와 뒤 문장 오류가 사라지고 실행이 성공으로 끝났다
 *   (앱 변경 #76, docs/chromite/sql-batch-errors.md "새로 고침 뒤 결과와 오류가 사라짐")
 * - 2026-12-06 읽기 전용 연결에서 보내지 않은 시작 쿼리를 이 연결에 알렸는지({@code bootstrapRefusalShown}): 문맥마다가 아니라 연결마다 한 번
 *   알린다 (앱 변경 284, docs/chromite/swing-sql-exec-safety.md "시작 쿼리의 읽기 전용 거절")
 * - 2026-12-12 {@link #cancelCurrentExecution}의 기본(스레드 인터럽트만)은 false를 돌려준다. 그러면 세션이 연 문장들의 취소를 보낸다.
 *   SQL Server와 MariaDB/MySQL에서 결과를 읽는 동안의 중지가 서버의 요청을 멈추지 못했다 (앱 변경 328, docs/chromite/transactions.md
 *   "결과를 읽는 중의 중지")
 * - 2026-12-26 {@link #getResultReading}, {@link #receiveOpenResults}: 다 읽지 않은 결과가 연결을 어떻게 쓰는지 드라이버를 아는 데이터 원본이
 *   답한다. 모르는 드라이버에서는 다른 세션의 취소를 미룬다 (작업 746, docs/chromite/transactions.md "다른 세션이 결과를 읽는 동안")
 * - 2026-12-27 {@link #openConnection}: 드라이버가 연결을 연 뒤 실패하면(읽기 전용 거절, 시간 초과) 그 연결을 닫음. 전에는 서버에 세션이 남았다
 *   (작업 790, docs/chromite/connection-lifecycle.md "열다가 실패한 연결")
 * - 2026-12-27 {@link #closeConnection}: 롤백이 실패한 연결은 닫기 전에 끊음({@link Connection#abort}). Oracle은 닫으면서 롤백하지 못한 변경을
 *   커밋했다 (작업 818, docs/chromite/connection-lifecycle.md "롤백이 실패한 연결 닫기")
 * - 2026-12-27 {@link #discoverErrorType}: SQLSTATE 57014도 취소. PostgreSQL 말고 DB2와 H2의 문서도 이 값을 취소라고 한다
 *   (작업 852, docs/chromite/swing-frontend.md "DB별 취소 오류의 분류")
 * - 2026-12-27 {@link #discoverErrorType}: SQLSTATE 23000을 고유 키 위반으로 보지 않음. NOT NULL, CHECK, 외래 키 위반도 이 값이다. 23000만 주는
 *   DB는 자기 오류 번호로 답한다 (작업 915, docs/chromite/swing-data-transfer.md "고유 키를 어기는 행만 건너뛰기")
 * - 2026-12-28 {@link #isRefusedDuringRead}: 열린 결과 옆에서 거절될 수 있는 문장인지 데이터 원본이 답함 (작업 999, docs/chromite/transactions.md
 *   "앱의 읽기를 기다리는 문장")
 * - 2026-12-28 {@link #isMetadataReadWhole}: 앱의 목록을 조금씩 받지 않는 DB (작업 1089, docs/chromite/transactions.md)
 * - 2026-12-29 연결 오류와 디버그 로그에서 URL의 비밀번호를 가림 (작업 1200, docs/chromite/connection-lifecycle.md "URL의 비밀번호 가리기")
 * - 2026-12-29 {@link #getServerText}: 배열과 복합 값의 글을 데이터 원본이 답함 (작업 1199, docs/chromite/swing-data-transfer.md
 *   "글자 열에 넣는 배열과 복합 값")
 * - 2027-01-02 {@link #closeConnection}: 제때 닫히지 않은 연결에 열린 트랜잭션이 없으면 abort. 답이 없는 서버를 기다리는 닫기의 스레드가 남았다
 *   (작업 1453, docs/chromite/transactions.md "닫히지 않는 연결")
 */
public abstract class JDBCDataSource extends AbstractDataSource
    implements
        DBPDataTypeProvider,
        DBPErrorAssistant,
        DBPRefreshableObject,
        DBSObject,
        DBSObjectContainer,
        DBSInstanceContainer,
        DBCQueryTransformProvider
{
    private static final Log log = Log.getLog(JDBCDataSource.class);

    private static final boolean REFRESH_CREDENTIALS_ON_CONNECT = false;
    private static final long CONNECTION_ABORT_TIMEOUT_MS = 2000;

    @NotNull
    protected volatile DBPDataSourceInfo dataSourceInfo;
    protected final SQLDialect sqlDialect;
    protected final JDBCFactory jdbcFactory;
    @Nullable
    private JDBCRemoteInstance defaultRemoteInstance;

    protected Version databaseVersion = null;
    protected Version driverVersion = null;

    private final transient List<Connection> closingConnections = new ArrayList<>();
    protected List<Path> tempFiles;
    // A read-only refusal of bootstrap queries was shown for this connect (JDBCExecutionContext.filterBootstrapQueries):
    // a connect makes a new data source, Invalidate/Reconnect and later query windows keep this one
    final AtomicBoolean bootstrapRefusalShown = new AtomicBoolean();


    protected JDBCDataSource(
        @NotNull DBRProgressMonitor monitor,
        @NotNull DBPDataSourceContainer container,
        @NotNull SQLDialect dialect
    ) throws DBException {
        this(monitor, container, dialect, true);
    }

    protected JDBCDataSource(
        @NotNull DBRProgressMonitor monitor,
        @NotNull DBPDataSourceContainer container,
        @NotNull SQLDialect dialect,
        boolean initContext
    ) throws DBException {
        this(container, dialect);
        if (initContext) {
            try {
                initializeRemoteInstance(monitor);
            } catch (DBException e) {
                shutdown(monitor);
                throw e;
            }
        }
    }

    protected JDBCDataSource(@NotNull DBPDataSourceContainer container, @NotNull SQLDialect dialect) {
        super(container);
        this.dataSourceInfo = new JDBCDataSourceInfo(container);
        this.sqlDialect = dialect;
        this.jdbcFactory = createJdbcFactory();
    }

    protected void initializeRemoteInstance(@NotNull DBRProgressMonitor monitor) throws DBException {
        this.defaultRemoteInstance = new JDBCRemoteInstance(monitor, this, true);
    }

    protected Connection openConnection(
        @NotNull DBRProgressMonitor monitor,
        @Nullable JDBCExecutionContext context,
        @NotNull String purpose
    ) throws DBCException {
        return openConnection(
            monitor,
            context,
            new DBPConnectionConfiguration(container.getActualConnectionConfiguration()),
            purpose);
    }

    public void validateUserPassword(
        @NotNull DBRProgressMonitor monitor,
        @NotNull String userName,
        @NotNull String userPassword
    ) throws DBCException {
        DBPConnectionConfiguration actualConnectionInfo = container.getActualConnectionConfiguration();
        if (!isUserPasswordAuthentication(actualConnectionInfo)) {
            throw new DBCException("Current password validation requires database username/password authentication");
        }
        DBPConnectionConfiguration connectionInfo = new DBPConnectionConfiguration(actualConnectionInfo);
        prepareUserPasswordValidationConfiguration(connectionInfo);
        connectionInfo.setUserName(userName);
        connectionInfo.setUserPassword(userPassword);
        try (Connection ignored = openConnectionForPasswordValidation(monitor, connectionInfo)) {
            // The successful connection validates the supplied credentials.
            log.trace("Connection has been established");
        } catch (SQLException e) {
            throw new DBCException("Error validating current user password", e);
        }
    }

    protected boolean isUserPasswordAuthentication(@NotNull DBPConnectionConfiguration connectionInfo) {
        return CommonUtils.isEmpty(connectionInfo.getAuthModelId())
            || AuthModelDatabaseNative.ID.equals(connectionInfo.getAuthModelId());
    }

    protected void prepareUserPasswordValidationConfiguration(@NotNull DBPConnectionConfiguration connectionInfo) {
        connectionInfo.setAuthModelId(AuthModelDatabaseNative.ID);
        connectionInfo.setAuthProperties(null);
    }

    protected Connection openConnectionForPasswordValidation(
        @NotNull DBRProgressMonitor monitor,
        @NotNull DBPConnectionConfiguration connectionInfo
    ) throws DBCException {
        return openConnection(monitor, null, connectionInfo, "Validate current user password");
    }

    protected Connection openConnection(
        @NotNull DBRProgressMonitor monitor,
        @Nullable JDBCExecutionContext context,
        @NotNull DBPConnectionConfiguration connectionInfo,
        @NotNull String purpose
    ) throws DBCException {
        DBPDriver driver = container.getDriver();
        Properties connectProps = getAllConnectionProperties(monitor, context, purpose, connectionInfo);
        String url;
        try {
            url = getConnectionURL(connectionInfo);
        } catch (DBException ex) {
            throw new DBCException("Connection URL preparation error", ex);
        }

        url = substituteDriverIfNeeded(monitor, connectionInfo, connectProps, url);

        final JDBCConnectionConfigurer connectionConfigurer = GeneralUtils.adapt(this, JDBCConnectionConfigurer.class);

        DBPAuthModelDescriptor authModelDescriptor = driver.getDataSourceProvider().detectConnectionAuthModel(driver, connectionInfo);
        if (!authModelDescriptor.isApplicableTo(driver)) {
            throw new DBCException(
                "Authentication model '" + authModelDescriptor.getId() + "' is not applicable to connection '" + getName() + "'");
        }

        DBAAuthModel<DBAAuthCredentials> authModel = authModelDescriptor.getInstance();

        JDBCConnectionOpener connectTask = null;
        boolean opened = false;
        // Obtain connection
        try {
            if (connectionConfigurer != null) {
                connectionConfigurer.beforeConnection(monitor, connectionInfo, connectProps);
            }
            boolean isInvalidURL = false;

            monitor.subTask("Connecting " + purpose);
            int openTimeout = container.getPreferenceStore().getInt(ModelPreferences.CONNECTION_OPEN_TIMEOUT);

            // Init authentication first (it may affect driver properties or driver configuration or even driver libraries)
            Object authResult;
            try {
                DBAAuthCredentials credentials = authModel.loadCredentials(container, connectionInfo);

                if (REFRESH_CREDENTIALS_ON_CONNECT) {
                    // Refresh credentials
                    authModel.refreshCredentials(monitor, container, connectionInfo, credentials);
                }
                final String host = connectionInfo.getHostName();
                final String port = connectionInfo.getHostPort();
                final String database = connectionInfo.getDatabaseName();
                authResult = authModel.initAuthentication(monitor, this, credentials, connectionInfo, connectProps);
                if (!CommonUtils.equalObjects(host, connectionInfo.getHostName()) ||
                    !CommonUtils.equalObjects(port, connectionInfo.getHostPort()) ||
                    !CommonUtils.equalObjects(database, connectionInfo.getDatabaseName())) {
                    url = getConnectionURL(connectionInfo);
                    log.debug("Configuration info was changed after auth initialization. Connection URL was updated to: "
                        + maskUrl(connectionInfo, url));
                }
            } catch (DBException e) {
                throw new DBCException("Authentication error: " + e.getMessage(), e);
            }

            boolean openTaskFinished;
            try {
                try {
                    this.fixupConnectionProperties(monitor, connectionInfo, url, connectProps);
                } catch (DBException e) {
                    throw new DBCException("Error preparing connection properties", e);
                }
                // Authentication and driver substitution may have changed both the URL and properties.
                // Validate before creating the driver or invoking any of its URL-processing APIs.
                validateConnectionProperties(url, connectProps);
                validateConnectionParameters(monitor, url, connectProps);
                Driver driverInstance = createDriverInstance(monitor, driver);
                if (driverInstance != null) {
                    try {
                        if (!driverInstance.acceptsURL(url)) {
                            // Just set the mark. Some drivers are poorly coded and always returns false here.
                            isInvalidURL = true;
                        }
                    } catch (Throwable e) {
                        log.debug("Error in " + driverInstance.getClass().getName() + ".acceptsURL() - "
                            + maskUrl(connectionInfo, url), e);
                    }
                    initializeDriverContext(driverInstance);
                }

                connectTask = new JDBCConnectionOpener(
                    this,
                    driver,
                    driverInstance,
                    url,
                    connectProps,
                    authResult
                );
                if (openTimeout <= 0) {
                    connectTask.run(monitor);
                    openTaskFinished = true;
                } else {
                    openTaskFinished = RuntimeUtils.runTask(connectTask, "Opening database connection", openTimeout + 2000);
                }
            } finally {
                authModel.endAuthentication(container, connectionInfo, connectProps);

                if (connectionConfigurer != null && connectTask != null) {
                    try {
                        connectionConfigurer.afterConnection(
                            monitor,
                            connectionInfo,
                            connectProps,
                            connectTask.getConnection(),
                            connectTask.getError());
                    } catch (Exception e) {
                        log.debug(e);
                    }
                }
            }

            if (connectTask.getError() != null) {
                throw connectTask.getError();
            }
            if (!openTaskFinished) {
                throw new DBCException("Connection has timed out");
            }
            if (connectTask.getConnection() == null) {
                if (isInvalidURL) {
                    throw new DBCException("Invalid JDBC URL: " + maskUrl(connectionInfo, url));
                } else {
                    throw new DBCException("Null connection returned");
                }
            }

            // Set read-only flag
            if (container.isConnectionReadOnly() && !isConnectionReadOnlyBroken()) {
                connectTask.getConnection().setReadOnly(true);
            }

            opened = true;
            return connectTask.getConnection();
        }
        catch (SQLException ex) {
            throw new DBCConnectException(ex.getMessage(), ex, this);
        }
        catch (DBCException ex) {
            throw ex;
        }
        catch (Throwable e) {
            throw new DBCConnectException("Unexpected driver error occurred while connecting to the database", e);
        }
        finally {
            if (!opened && connectTask != null) {
                connectTask.discard(purpose);
            }
        }
    }

    protected void validateConnectionParameters(
        @NotNull DBRProgressMonitor monitor,
        @Nullable String url,
        @NotNull Properties connectProps
    ) throws DBCException {
    }

    /**
     * Adjusts final runtime properties after driver substitution and authentication initialization, before opening a connection.
     * The URL is supplied for interpreting overrides; implementations must not modify the saved connection configuration.
     */
    protected void fixupConnectionProperties(
        @NotNull DBRProgressMonitor monitor,
        @NotNull DBPConnectionConfiguration connectionInfo,
        @NotNull String connectionUrl,
        @NotNull Properties connectionProperties
    ) throws DBException {
    }

    /**
     * Enforces connection policy on the final connection inputs, before any driver URL parsing.
     * Implementations may sanitize the transient properties or reject the connection with a DBCException.
     */
    protected void validateConnectionProperties(@Nullable String url, @NotNull Properties connectProps) throws DBCException {
        if (DBWorkbench.getPlatform().getApplication().isMultiuser()
            || DBWorkbench.getPlatform().getPreferenceStore().getBoolean(ModelPreferences.CONNECTION_SANITIZE_DRIVER_PROPERTIES)) {
            JDBCConnectionValidator validator = GeneralUtils.adapt(this, JDBCConnectionValidator.class);
            if (validator != null) {
                validator.validateConnectionProperties(url, connectProps);
            }
        }
    }

    private void initializeDriverContext(@NotNull Driver driverInstance) {
        if (driverInstance instanceof ObjectWithContextParameters owcp) {
            DBPProject project = getContainer().getProject();
            owcp.setObjectContextParameter(DBConstants.CONTEXT_PARAMETER_PROJECT, getContainer().getProject());
            owcp.setObjectContextParameter(DBConstants.CONTEXT_PARAMETER_DATA_SOURCE, getContainer());
            if (driverInstance instanceof ObjectWithVerification
                && DBWorkbench.getPlatform().getApplication().isMultiuser()
            ) {
                owcp.setObjectContextParameter(ObjectWithVerification.CONTEXT_PARAMETER_FILE_SYSTEM_VERIFIER,
                    (FileSystemAccessVerifyer) path -> {
                        if (IOUtils.isFileFromDefaultFS(path)) {
                            return path.normalize().startsWith(project.getAbsolutePath());
                        }
                        //allow all files from external storage
                        return true;
                    });

            }
        }
    }

    private String substituteDriverIfNeeded(@NotNull DBRProgressMonitor monitor, @NotNull DBPConnectionConfiguration connectionInfo, Properties connectProps, String url) {
        final DBPDriverSubstitutionDescriptor driverSubstitution = container.getDriverSubstitution();
        if (driverSubstitution != null) {
            final DBPDataSourceProviderDescriptor dataSourceProvider = DBWorkbench.getPlatform().getDataSourceProviderRegistry()
                .getDataSourceProvider(driverSubstitution.getProviderId());

            if (dataSourceProvider != null) {
                final DBPDriver substitutedDriver = dataSourceProvider.getDriver(driverSubstitution.getDriverId());

                if (substitutedDriver != null) {
                    final DBPDriverSubstitution substitution = driverSubstitution.getInstance();
                    final Properties substitutedProperties = substitution.getConnectionProperties(monitor, container, connectionInfo);
                    final String substitutedUrl = substitution.getConnectionURL(container, connectionInfo);

                    if (substitutedProperties != null) {
                        connectProps.putAll(substitutedProperties);
                    }

                    if (substitutedUrl != null) {
                        url = substitutedUrl;
                    }
                } else {
                    log.warn("Couldn't find driver '" + driverSubstitution.getDriverId()
                        + "' for driver substitution '" + driverSubstitution.getId() + "', using original driver");
                }
            } else {
                log.warn("Couldn't find data source provider '" + driverSubstitution.getProviderId()
                    + "' for driver substitution '" + driverSubstitution.getId() + "', using original driver");
            }
        }
        return url;
    }

    @Nullable
    protected Driver createDriverInstance(@NotNull DBRProgressMonitor monitor, DBPDriver driver) throws DBCException {
        // It MUST be a JDBC driver
        Driver driverInstance = null;
        String driverClassName = driver.getDriverClassName();
        if (driver.isInstantiable() && !CommonUtils.isEmpty(driverClassName)) {
            try {
                driverInstance = getDriverInstance(monitor);
            } catch (DBException e) {
                throw new DBCConnectException("Can't create driver instance"
                    + " (class '"
                    + driverClassName
                    + "').",
                    e, this);
            }
        } else {
            if (!CommonUtils.isEmpty(driverClassName)) {
                try {
                    DBPDriverLoader driverLoader = driver.getDriverLoader(getContainer());
                    driverLoader.loadDriver(monitor);
                    Class.forName(driverClassName, true, driverLoader.getClassLoader());
                } catch (Exception e) {
                    throw new DBCConnectException("Driver class '" + driverClassName + "' not found", e, this);
                }
            }
        }
        return driverInstance;
    }

    protected void fillConnectionProperties(
        @NotNull DBPConnectionConfiguration connectionInfo,
        @NotNull Properties connectProps
    ) {
        {
            // Use driver properties
            final Map<String, Object> driverProperties = container.getDriver().getConnectionProperties();
            for (Map.Entry<String, Object> prop : driverProperties.entrySet()) {
                connectProps.setProperty(prop.getKey(), CommonUtils.toString(prop.getValue()));
            }
        }

        for (Map.Entry<String, String> prop : connectionInfo.getProperties().entrySet()) {
            connectProps.setProperty(CommonUtils.toString(prop.getKey()), CommonUtils.toString(prop.getValue()));
        }
    }

    @NotNull
    protected Properties getAllConnectionProperties(
        @NotNull DBRProgressMonitor monitor,
        @Nullable JDBCExecutionContext context,
        @NotNull String purpose,
        @NotNull DBPConnectionConfiguration connectionInfo
    ) throws DBCException {
        // Set properties
        Properties connectProps = new Properties();

        {
            // Use properties defined by datasource itself
            Map<String,String> internalProps = getInternalConnectionProperties(monitor, getContainer().getDriver(), context, purpose, connectionInfo);
            if (internalProps != null) {
                connectProps.putAll(internalProps);
            }
        }

        fillConnectionProperties(connectionInfo, connectProps);

        return connectProps;
    }

    @Nullable
    private String maskUrl(@NotNull DBPConnectionConfiguration connectionInfo, @Nullable String url) {
        return url == null ? null : new DataSourceVariableResolver(container, connectionInfo).maskUrlForLog(url);
    }

    @Nullable
    protected String getConnectionURL(@NotNull DBPConnectionConfiguration connectionInfo) throws DBException {
        String url = connectionInfo.getUrl();
        if (CommonUtils.isEmpty(url)) {
            url = getContainer().getDriver().getConnectionURL(connectionInfo);
        }
        return url;
    }

    /**
     * Closes JDBC connection. If the rollback before it fails, the connection is aborted, so that closing commits nothing.
     * Do actual close in separate thread.
     * After ModelPreferences.CONNECTION_CLOSE_TIMEOUT delay returns false.
     * @return true on successful connection close
     */
    public boolean closeConnection(final Connection connection, String purpose, boolean doRollback) {
        return closeConnection(connection, purpose, doRollback, false);
    }

    /**
     * @param abortUnanswered whether a connection that did not close in that time is aborted: a close that waits for a server
     *                        that does not answer keeps its thread, and those of the calls it waits behind, for as long as the
     *                        network is silent. Only for a connection that is known to have no open transaction.
     */
    boolean closeConnection(final Connection connection, String purpose, boolean doRollback, boolean abortUnanswered) {
        if (connection != null) {
            synchronized (closingConnections) {
                if (closingConnections.contains(connection)) {
                    return true;
                }
                closingConnections.add(connection);
            }
            try {
                // Close datasource (in async task)
                boolean closed = RuntimeUtils.runTask(monitor -> {
                        if (doRollback) {
                            try {
                                // If we in transaction - rollback it.
                                // Any valuable transaction changes should be committed by UI
                                // so here we do it just in case to avoid error messages on close with open transaction
                                connection.rollback();
                            } catch (Throwable e) {
                                if (e instanceof SQLException se && JDBCUtils.isRollbackWarning(se)) {
                                    // ignore
                                    log.debug("Warning during active transaction close: " + e.getMessage());
                                } else {
                                    // Do not write warning because connection maybe broken before the moment of close
                                    log.debug("Error closing active transaction", e);
                                    // On Oracle close() commits what could not be rolled back, abort() does not.
                                    // A driver without abort() is only closed, as before
                                    try {
                                        connection.abort(Runnable::run);
                                    } catch (Throwable ex) {
                                        log.debug("Error aborting connection", ex);
                                    }
                                }
                            }
                        }
                        try {
                            connection.close();
                        } catch (Throwable ex) {
                            log.debug("Error closing connection", ex);
                        }
                    }, "Close JDBC connection " + getContainer().getName() + " (" + purpose + ")",
                    getContainer().getPreferenceStore().getInt(ModelPreferences.CONNECTION_CLOSE_TIMEOUT));
                if (!closed && abortUnanswered) {
                    abortConnection(connection, purpose);
                }
                return closed;
            } finally {
                synchronized (closingConnections) {
                    closingConnections.remove(connection);
                }
            }
        } else {
            log.debug("Null connection parameter");
            return true;
        }
    }

    // The abort may wait too (SQL Server, for the calls on the connection): it gets its own short time
    private void abortConnection(@NotNull Connection connection, @NotNull String purpose) {
        boolean aborted = RuntimeUtils.runTask(monitor -> {
            try {
                connection.abort(Runnable::run);
            } catch (Throwable e) {
                // AbstractMethodError of an old driver too
                log.debug("Error aborting connection", e);
            }
        }, "Abort JDBC connection " + getContainer().getName() + " (" + purpose + ")", CONNECTION_ABORT_TIMEOUT_MS);
        log.debug("Connection did not close in time, abort " + (aborted ? "returned" : "did not return"));
    }

    protected void initializeContextState(
        @NotNull DBRProgressMonitor monitor,
        @NotNull JDBCExecutionContext context,
        @Nullable JDBCExecutionContext initFrom
    ) throws DBException {

    }

    @NotNull
    protected JDBCConnectionImpl createConnection(
        @NotNull DBRProgressMonitor monitor,
        @NotNull JDBCExecutionContext context,
        @NotNull DBCExecutionPurpose purpose,
        @NotNull String taskTitle)
    {
        return new JDBCConnectionImpl(context, monitor, purpose, taskTitle);
    }

    @NotNull
    @Override
    public DBPDataSourceInfo getInfo()
    {
        return dataSourceInfo;
    }

    @NotNull
    @Override
    public SQLDialect getSQLDialect() {
        return sqlDialect;
    }

    @NotNull
    public JDBCFactory getJdbcFactory() {
        return jdbcFactory;
    }

    /**
     * The text this database itself gives an array or a composite of its own, as a cast to text does. It is what a text column
     * gets, also one of another database.
     *
     * @return null if the driver doesn't know it
     * @throws DBCException the value can't be read
     */
    @Nullable
    public String getServerText(@NotNull DBDComplexValue value) throws DBCException {
        return null;
    }

    @NotNull
    @Override
    public JDBCRemoteInstance getDefaultInstance() {
        JDBCRemoteInstance instance = defaultRemoteInstance;
        if (instance == null) {
            throw new IllegalStateException("Default JDBC instance is not initialized");
        }
        return instance;
    }

    @Override
    public boolean hasDefaultInstance() {
        return defaultRemoteInstance != null;
    }

    @NotNull
    @Override
    public List<? extends JDBCRemoteInstance> getAvailableInstances() {
        return !hasDefaultInstance() ?
            Collections.emptyList() :
            Collections.singletonList(getDefaultInstance());
    }

    @Override
    public void shutdown(@NotNull DBRProgressMonitor monitor) {
        for (JDBCRemoteInstance instance : getAvailableInstances()) {
            Object exclusiveLock = instance.getExclusiveLock().acquireExclusiveLock();
            try {
                monitor.subTask("Disconnect from '" + instance.getName() + "'");
                instance.shutdown(monitor);
                monitor.worked(1);
            } finally {
                instance.getExclusiveLock().releaseExclusiveLock(exclusiveLock);
            }
        }
        defaultRemoteInstance = null;

        if (tempFiles != null) {
            for (Path tmpFile : tempFiles) {
                try {
                    if (Files.isDirectory(tmpFile)) {
                        IOUtils.deleteDirectory(tmpFile);
                    } else {
                        Files.delete(tmpFile);
                    }
                } catch (IOException e) {
                    log.debug("Error deleting temp file for '" + getContainer().getName() + "'", e);
                }
            }
            tempFiles = null;
        }
    }

    @Override
    public void initialize(@NotNull DBRProgressMonitor monitor) throws DBException {
        if (!hasDefaultInstance()) {
            throw new DBCException("Can't obtain default instance");
        }
        JDBCRemoteInstance defaultInstance = getDefaultInstance();
        defaultInstance.initializeMetaContext(monitor);
        try (JDBCSession session = DBUtils.openMetaSession(monitor, this, ModelMessages.model_jdbc_read_database_meta_data)) {
            JDBCDatabaseMetaData metaData = session.getMetaData();

            readDatabaseServerVersion(session, metaData);
            readDriverVersion(metaData);

            if (this.sqlDialect instanceof JDBCSQLDialect jdbcDialect) {
                try {
                    jdbcDialect.initDriverSettings(session, this, metaData);
                } catch (Throwable e) {
                    log.error("Error initializing dialect driver settings", e);
                }
            }

            try {
                dataSourceInfo = createDataSourceInfo(monitor, metaData);
            } catch (Throwable e) {
                log.error("Error obtaining database info", e);
            }
        } catch (SQLException ex) {
            throw new DBDatabaseException("Error getting JDBC meta data", ex, this);
        } finally {
            if (dataSourceInfo == null) {
                log.warn("NULL datasource info was created");
                dataSourceInfo = new JDBCDataSourceInfo(container);
            }
        }
    }

    Version getDatabaseServerVersion() {
        return databaseVersion;
    }

    protected synchronized void readDatabaseServerVersion(Connection session, DatabaseMetaData metaData) {
        if (databaseVersion == null) {
            try {
                databaseVersion = new Version(
                    metaData.getDatabaseMajorVersion(),
                    metaData.getDatabaseMinorVersion(),
                    0);
            } catch (Throwable e) {
                log.error("Error determining server version", e);
                databaseVersion = new Version(0, 0, 0);
            }
        }
    }

    protected synchronized void readDriverVersion(@NotNull DatabaseMetaData metaData) {
        if (driverVersion == null) {
            try {
                driverVersion = new Version(
                    metaData.getDriverMajorVersion(),
                    metaData.getDriverMinorVersion(),
                    0);
            } catch (Throwable e) {
                log.error("Error determining driver version", e);
                driverVersion = new Version(0, 0, 0);
            }
        }
    }

    public boolean isServerVersionAtLeast(int major, int minor) {
        if (databaseVersion == null) {
            log.warn(new DBException("Checking server version before connection initialization"));
            return false;
        }
        if (databaseVersion.getMajor() < major) {
            return false;
        } else if (databaseVersion.getMajor() == major && databaseVersion.getMinor() < minor) {
            return false;
        }
        return true;
    }

    public boolean isDriverVersionAtLeast(int major, int minor) {
        if (driverVersion != null) {
            if (driverVersion.getMajor() < major) {
                return false;
            } else {
                return driverVersion.getMajor() != major || driverVersion.getMinor() >= minor;
            }
        }
        try {
            Driver driver = getDriverInstance(new VoidProgressMonitor());
            int majorVersion = driver.getMajorVersion();
            if (majorVersion < major) {
                return false;
            } else {
                return majorVersion != major || driver.getMinorVersion() >= minor;
            }
        } catch (DBException e) {
            log.debug("Can't obtain driver instance", e);
            return false;
        }
    }

    /**
     * Keeps the data source info: it is the engine's own ({@link #createDataSourceInfo}) and still describes the same
     * server. Data sources that read the server again on refresh call {@link #initialize}, which makes a new one.
     */
    @Override
    public DBSObject refreshObject(@NotNull DBRProgressMonitor monitor) throws DBException {
        return this;
    }

    @NotNull
    protected JDBCExecutionContext createExecutionContext(
        @NotNull JDBCRemoteInstance instance,
        @NotNull String type
    ) throws DBCException {
        return new JDBCExecutionContext(instance, type);
    }

    @Nullable
    @Override
    public DBCQueryTransformer createQueryTransformer(@NotNull DBCQueryTransformType type) {
        return null;
    }

    private static int getValueTypeByTypeName(@NotNull String typeName, int valueType) {
        // [JDBC: SQLite driver uses VARCHAR value type for all LOBs]
        if (valueType == Types.OTHER || valueType == Types.VARCHAR) {
            if ("BLOB".equalsIgnoreCase(typeName)) {
                return Types.BLOB;
            } else if ("CLOB".equalsIgnoreCase(typeName)) {
                return Types.CLOB;
            } else if ("NCLOB".equalsIgnoreCase(typeName)) {
                return Types.NCLOB;
            }
        } else if (valueType == Types.BIT) {
            // Workaround for MySQL (and maybe others) when TINYINT(1) == BOOLEAN
            if (SQLConstants.DATA_TYPE_TINYINT.equalsIgnoreCase(typeName)) {
                return Types.TINYINT;
            }
        }
        return valueType;
    }

    @NotNull
    public DBPDataKind resolveDataKind(@NotNull String typeName, int valueType)
    {
        return getDataKind(typeName, valueType);
    }

    @NotNull
    public static DBPDataKind getDataKind(@NotNull String typeName, int valueType) {
        int typeId = getValueTypeByTypeName(typeName, valueType);
        return JDBCUtils.getDataKindByTypeID(typeId, typeName);
    }

    @Nullable
    @Override
    public DBSDataType resolveDataType(
        @NotNull DBRProgressMonitor monitor,
        @NotNull String typeFullName
    ) throws DBException {
        return getLocalDataType(typeFullName);
    }

    @Nullable
    @Override
    public DBSDataType getLocalDataType(int typeID) {
        for (DBSDataType dataType : getLocalDataTypes()) {
            if (dataType.getTypeID() == typeID) {
                return dataType;
            }
        }
        return null;
    }

    @NotNull
    @Override
    public String getDefaultDataTypeName(@NotNull DBPDataKind dataKind) {
        String typeName = getStandardSQLDataTypeName(dataKind);
        DBSDataType dataType = getLocalDataType(typeName);
        if (dataType == null) {
            // No such data type
            // Try to find first data type of this kind
            for (DBSDataType type : getLocalDataTypes()) {
                if (type.getDataKind() == dataKind) {
                    return type.getName();
                }
            }
        }
        return typeName;
    }

    @NotNull
    protected String getStandardSQLDataTypeName(@NotNull DBPDataKind dataKind) {
        return JDBCUtils.getTypeNameByDataKind(dataKind);
    }

    /////////////////////////////////////////////////
    // Overridable functions

    protected boolean isConnectionReadOnlyBroken() {
        return false;
    }

    @NotNull
    protected Driver getDriverInstance(@NotNull DBRProgressMonitor monitor) throws DBException {
        final DBPDriverSubstitutionDescriptor driverSubstitution = container.getDriverSubstitution();
        if (driverSubstitution != null) {
            return driverSubstitution.getInstance().getSubstitutingDriverInstance(monitor);
        } else {
            return container.getDriver().getDriverLoader(getContainer()).getDriverInstance(monitor);
        }
    }

    /**
     * Could be overridden by extenders. May contain any additional connection properties.
     * Note: these properties may be overwritten by connection advanced properties.
     * @return predefined connection properties
     */
    @Nullable
    protected Map<String, String> getInternalConnectionProperties(
        @NotNull DBRProgressMonitor monitor,
        @NotNull DBPDriver driver,
        @Nullable JDBCExecutionContext context,
        @NotNull String purpose,
        @NotNull DBPConnectionConfiguration connectionInfo
    ) throws DBCException {
        return null;
    }

    @NotNull
    protected DBPDataSourceInfo createDataSourceInfo(
        @NotNull DBRProgressMonitor monitor,
        @NotNull JDBCDatabaseMetaData metaData
    ) {
        return new JDBCDataSourceInfo(metaData);
    }

    @NotNull
    protected JDBCFactory createJdbcFactory() {
        return new JDBCFactoryDefault();
    }

    /////////////////////////////////////////////////
    // Error assistance

    @NotNull
    @Override
    public ErrorType discoverErrorType(@NotNull Throwable error) {
        String sqlState = SQLState.getStateFromException(error);
        if (sqlState != null) {
            if (SQLState.SQL_HY008.getCode().equals(sqlState) ||
                SQLState.SQL_57014.getCode().equals(sqlState)) {
                return ErrorType.EXECUTION_CANCELED;
            }
            if (SQLState.SQL_08000.getCode().equals(sqlState) ||
                    SQLState.SQL_08003.getCode().equals(sqlState) ||
                    SQLState.SQL_08006.getCode().equals(sqlState) ||
                    SQLState.SQL_08007.getCode().equals(sqlState) ||
                    SQLState.SQL_08S01.getCode().equals(sqlState)) {
                return ErrorType.CONNECTION_LOST;
            }
            // Not 23000: any integrity constraint, NOT NULL, CHECK and foreign keys as well. The data sources of the databases
            // that report no more than that know the error number
            if (SQLState.SQL_23505.getCode().equals(sqlState)) {
                return ErrorType.UNIQUE_KEY_VIOLATION;
            }
            if (SQLState.SQL_28000.getCode().equals(sqlState) ||
                SQLState.SQL_28P01.getCode().equals(sqlState)) {
                return ErrorType.AUTHENTICATION_FAILED;
            }
        }
        if (CommonUtils.getRootCause(error) instanceof SocketException) {
            return ErrorType.CONNECTION_LOST;
        }
        if (error instanceof DBCConnectException) {
            Throwable rootCause = CommonUtils.getRootCause(error);
            if (rootCause instanceof ClassNotFoundException) {
                // Looks like bad driver configuration
                return ErrorType.DRIVER_CLASS_MISSING;
            }
        }

        return ErrorType.NORMAL;
    }

    @Nullable
    @Override
    public ErrorPosition[] getErrorPosition(
        @NotNull DBRProgressMonitor monitor,
        @NotNull DBCExecutionContext context,
        @NotNull String query,
        @NotNull Throwable error
    ) {
        return null;
    }

    @Nullable
    @Override
    public <T> T getAdapter(@NotNull Class<T> adapter) {
        if (adapter == DBCTransactionManager.class) {
            if (!hasDefaultInstance()) {
                return null;
            }
            return adapter.cast(DBUtils.getDefaultContext(getDefaultInstance(), false));
        } else if (adapter == DBCQueryTransformProvider.class) {
            return adapter.cast(this);
        }
        return null;
    }

    /////////////////////////////////////////////////
    // Canceling

    public void cancelStatementExecute(
        @NotNull DBRProgressMonitor monitor,
        @NotNull JDBCStatement statement
    ) throws DBException {
        try {
            statement.cancel();
        } catch (SQLException e) {
            if (JDBCUtils.isFeatureNotSupportedError(this, e)) {
                // ignore
                return;
            }
            throw new DBDatabaseException(e, this);
        }
    }

    /**
     * Cancels what the connection runs now, for a session cancel. Returns whether the driver was asked to cancel; this default
     * only interrupts the thread (most drivers ignore it while they wait for the server) and returns false, and then the
     * session cancels its open statements ({@link JDBCConnectionImpl#cancelBlock}).
     */
    public boolean cancelCurrentExecution(
        @NotNull Connection connection,
        @Nullable Thread connectionThread
    ) throws DBException {
        if (connectionThread != null) {
            connectionThread.interrupt();
        }
        return false;
    }

    /**
     * What the result of an executed statement does on the connection until it is closed. The default is for a driver
     * that is not known: its cancel may reach whatever the connection runs.
     *
     * @param statement the driver's statement that has a result, or null for a result of {@code DatabaseMetaData}
     */
    @NotNull
    public JDBCResultReading getResultReading(@Nullable Statement statement) throws SQLException {
        return JDBCResultReading.SHARED;
    }

    /**
     * Whether the reads of the app's lists ({@link DBCExecutionPurpose#META}) go without a fetch size, so that the driver
     * receives the whole list in execute. For a driver whose read in parts keeps the connection's other sessions out
     * ({@link JDBCResultReading#EXCLUSIVE}): such a read may need the lock of another list for its rows, and the thread that
     * holds that lock may wait for the connection. One of the two would have to fail.
     */
    public boolean isMetadataReadWhole() {
        return false;
    }

    /**
     * Whether the database may refuse the statement while a result of another session is open on the same connection. Such a
     * statement first waits for the reads of the app itself ({@link JDBCExecutionContext#statementExecuteStarted}).
     *
     * @param query the text, or null if the caller does not know it
     */
    protected boolean isRefusedDuringRead(@Nullable String query) {
        return false;
    }

    /**
     * Makes the driver receive the open results of the connection to their end, without changing anything in the server's
     * session ({@link JDBCResultReading#RECEIVED_BY_NEXT}). Returns when they are received.
     */
    protected void receiveOpenResults(@NotNull Connection connection) throws SQLException {
        // Only for data sources that answer RECEIVED_BY_NEXT
    }

    /////////////////////////////////////////////////
    // Certs

    @NotNull
    protected String saveCertificateToFile(@NotNull String rootCertProp) throws IOException {
        Path certPath = Files.createTempFile(
            DBWorkbench.getPlatform().getCertificateStorage().getStorageFolder(),
            getContainer().getDriver().getId() + "-" + getContainer().getId(),
            ".cert");
        Files.writeString(certPath, rootCertProp);
        trackTempFile(certPath);
        return certPath.toAbsolutePath().toString();
    }

    @NotNull
    protected String saveTrustStoreToFile(@NotNull byte[] trustStoreData) throws IOException {
        Path trustStorePath = Files.createTempFile(
            DBWorkbench.getPlatform().getCertificateStorage().getStorageFolder(),
            getContainer().getDriver().getId() + "-" + getContainer().getId(),
            ".jks");
        Files.write(trustStorePath, trustStoreData);
        trackTempFile(trustStorePath);
        return trustStorePath.toAbsolutePath().toString();
    }

    public void trackTempFile(@NotNull Path file) {
        if (this.tempFiles == null) {
            this.tempFiles = new ArrayList<>();
        }
        this.tempFiles.add(file);
    }

}
