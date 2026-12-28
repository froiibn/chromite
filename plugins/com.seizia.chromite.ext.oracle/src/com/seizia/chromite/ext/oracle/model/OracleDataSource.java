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
package com.seizia.chromite.ext.oracle.model;

import org.eclipse.osgi.util.NLS;
import org.jkiss.code.NotNull;
import org.jkiss.code.Nullable;
import com.seizia.chromite.DBDatabaseException;
import org.jkiss.dbeaver.DBException;
import com.seizia.chromite.Log;
import com.seizia.chromite.ModelPreferences;
import com.seizia.chromite.ModelPreferences.SeparateConnectionBehavior;
import com.seizia.chromite.ext.oracle.data.QueryTransformerFetchFirst;
import com.seizia.chromite.ext.oracle.internal.OracleMessages;
import com.seizia.chromite.ext.oracle.model.plan.OracleActualPlanProvider;
import com.seizia.chromite.ext.oracle.model.plan.OracleQueryPlanner;
import com.seizia.chromite.ext.oracle.model.session.OracleServerSessionManager;
import com.seizia.chromite.model.*;
import com.seizia.chromite.model.access.DBAPasswordChangeInfo;
import com.seizia.chromite.model.access.DBAUserPasswordManager;
import com.seizia.chromite.model.access.DBAuthUtils;
import com.seizia.chromite.model.admin.sessions.DBAServerSessionManager;
import com.seizia.chromite.model.connection.DBPConnectionConfiguration;
import com.seizia.chromite.model.connection.DBPDriver;
import com.seizia.chromite.model.data.DBDAttributeContentTypeProvider;
import com.seizia.chromite.model.data.DBDPseudoAttribute;
import com.seizia.chromite.model.data.DBDPseudoAttributeContainer;
import com.seizia.chromite.model.data.DBDPseudoAttributeType;
import com.seizia.chromite.model.exec.*;
import com.seizia.chromite.model.exec.jdbc.*;
import com.seizia.chromite.model.exec.output.DBCOutputWriter;
import com.seizia.chromite.model.exec.output.DBCServerOutputReader;
import com.seizia.chromite.model.exec.plan.DBCQueryPlanner;
import com.seizia.chromite.model.impl.jdbc.JDBCDataSource;
import com.seizia.chromite.model.impl.jdbc.JDBCExecutionContext;
import com.seizia.chromite.model.impl.jdbc.JDBCRemoteInstance;
import com.seizia.chromite.model.impl.jdbc.JDBCUtils;
import com.seizia.chromite.model.impl.jdbc.cache.JDBCObjectCache;
import com.seizia.chromite.model.impl.jdbc.cache.JDBCStructCache;
import com.seizia.chromite.model.meta.Association;
import com.seizia.chromite.model.meta.ForTest;
import com.seizia.chromite.model.runtime.DBRProgressMonitor;
import com.seizia.chromite.model.sql.SQLConstants;
import com.seizia.chromite.model.sql.SQLState;
import com.seizia.chromite.model.sql.exec.SQLActualPlanProvider;
import com.seizia.chromite.model.struct.DBSDataType;
import com.seizia.chromite.model.struct.DBSObject;
import com.seizia.chromite.model.struct.DBSObjectFilter;
import com.seizia.chromite.model.struct.DBSStructureAssistant;
import com.seizia.chromite.runtime.DBWorkbench;
import com.seizia.chromite.utils.GeneralUtils;
import org.jkiss.utils.BeanUtils;
import org.jkiss.utils.CommonUtils;
import org.jkiss.utils.StandardConstants;

import java.sql.*;
import java.util.*;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * GenericDataSource
 *
 * 변경 이력:
 * - 2026-11-07 Chromite: v$session.program keeps printable ASCII ('.', '-' and the like) and replaces only
 *   '(' / ')' and non-ASCII characters with '?'. Before, every character except letters, digits and space became
 *   '?' ("Chromite 0?1?0 ? Activity Monitor") (docs/chromite/swing-followup-fixes.md).
 * - 2026-11-08 Chromite: the PLAN_TABLE create question is a warning confirmation (No is the default button), so a
 *   habitual Enter does not create a table. DBMS_OUTPUT: each execution context remembers whether it is enabled on the
 *   server, and {@link OracleOutputReader#syncServerOutput} enables or disables it on the open session when the setting
 *   changed. Before, the setting reached the server only when a session opened, so turning it off left the session
 *   buffering (until ORU-10027 once 1 MB was not read) and turning it on showed nothing until reconnect
 *   (docs/chromite/model-fixes.md "작은 모델·안전·라이선스 수정").
 * - 2026-11-08 Chromite: actual plan adapter ({@link OracleActualPlanProvider}, docs/chromite/swing-sql-editor-plus.md
 *   "실제 계획 토글을 Altibase·Oracle로")
 * - 2026-11-11 Chromite: SQL*Plus {@code SET SERVEROUTPUT} of a query window turns DBMS_OUTPUT on or off on that window's
 *   session only ({@link OracleOutputReader#setSessionServerOutput}); the session's value goes before the connection's
 *   setting in reading, syncing and reconnecting, and the setting is not changed (docs/chromite/oracle-sqlplus-commands.md).
 * - 2026-11-15 Chromite: the tablespace list also reads the default and active undo tablespaces ({@link OracleStorageRoles})
 *   for the storage commands of Object Explorer (app change #127, docs/chromite/oracle-storage.md).
 * - 2026-11-22 Chromite: {@link #discoverErrorType} reports ORA-01031 and DBMS_METADATA's ORA-31603 as a missing privilege,
 *   so the DDL commands' error window says so first (app change #159, docs/chromite/swing-routines.md).
 * - 2026-11-22 Chromite: on Oracle 23ai and later the metadata session's default optimizer version is 11.2.0.4 instead
 *   of 10.2.0.5. There the server's DBMS_METADATA fails with ORA-38802 under any value up to 11.2.0.2, so every table
 *   DDL was the dictionary-view fallback and an index DDL an error; 11.2.0.4 keeps the dictionary queries as fast as
 *   10.2.0.5 did (app change #162, docs/chromite/model-fixes.md #30). A version set in the connection is applied as is.
 * - 2026-11-22 Chromite: {@link #initializeContextState} gives a reopened or new session the current schema by the name
 *   the source session holds ({@link OracleExecutionContext#setCurrentSchemaFrom}) instead of the schema object, whose
 *   lookup read the schema list. Invalidate/Reconnect holds the instance's exclusive lock there, and a background job
 *   (query window completion) that read the list waited for that lock to reopen the metadata session: both waited
 *   forever (app change #165, docs/chromite/cancel-busy-connection.md).
 * - 2026-11-22 Chromite: {@link #discoverErrorType} reports ORA-01013 as a canceled execution, so the driver's report of the
 *   user's Cancel in a progress dialog is a cancel, not an error window. The driver raises the same error for a query timeout
 *   and for another session's ALTER SYSTEM CANCEL SQL; only callers that know the user canceled take it as the user's
 *   (app change #169, docs/chromite/swing-frontend.md).
 * - 2026-11-24 Chromite: {@link #createQueryTransformer} answers the generated script's row limit
 *   ({@link DBCQueryTransformType#SCRIPT_ROW_LIMIT}, {@code FETCH FIRST n ROWS ONLY} on 12c and later); "Select Top 1000 Rows"
 *   opened a SELECT without a limit (app change #183, docs/chromite/swing-explorer-object-actions.md "행 수 제한").
 * - 2026-12-27 Chromite: {@link #createPlanTable} runs its DDL over a connection of its own. In the session of the plan it
 *   committed the user's open transaction (task 805, docs/chromite/transactions.md "Oracle 계획 테이블 만들기").
 * - 2026-12-27 Chromite: {@link #discoverErrorType} knows a unique key violation by its number, ORA-00001. SQLSTATE 23000 stands
 *   for the other constraints too (task 915, docs/chromite/swing-data-transfer.md "고유 키를 어기는 행만 건너뛰기").
 * - 2026-12-29 Chromite: {@link #resolveDataType} takes a quoted type name, as a column with such a type says it
 *   (task 1152, docs/chromite/schema-compare.md "Oracle의 스키마에 속한 형식").
 * - 2026-12-29 Chromite: {@link #createJdbcFactory}: the columns of a query result are {@link OracleColumnMetaData}
 *   (task 1150, docs/chromite/swing-data-transfer.md "Oracle 쿼리 결과의 형식").
 */
public class OracleDataSource extends JDBCDataSource implements DBPObjectStatisticsCollector, DBPAdaptable, DBDPseudoAttributeContainer {
    private static final Log log = Log.getLog(OracleDataSource.class);

    /** Characters the client program name ({@code v$session.program}) must not carry, see getInternalConnectionProperties */
    private static final Pattern PROGRAM_NAME_UNSAFE_CHARS = Pattern.compile("[^\\x20-\\x7E]|[()]");

    public static final DBDPseudoAttribute[] KNOWN_GLOBAL_PSEUDO_ATTRS = new DBDPseudoAttribute[] {
        new DBDPseudoAttribute(
            DBDPseudoAttributeType.ROWID,
            "rownum",
            null,
            null,
            OracleMessages.pseudo_column_rowid_description,
            true,
            DBDPseudoAttribute.PropagationPolicy.ROWSET_LOCAL
        )
    };

    final public SchemaCache schemaCache = new SchemaCache();
    final DataTypeCache dataTypeCache = new DataTypeCache();
    final TablespaceCache tablespaceCache = new TablespaceCache();
    final UserCache userCache = new UserCache();
    final ProfileCache profileCache = new ProfileCache();
    final RoleCache roleCache = new RoleCache();

    protected OracleOutputReader outputReader;
    protected OracleSchema publicSchema;
    protected boolean isAdmin;
    protected boolean isAdminVisible;
    private String planTableName;
    private boolean useRuleHint;
    private boolean resolveGeometryAsStruct = true;
    private boolean hasStatistics;
    private boolean isPasswordExpireWarningShown;

    private final Map<String, Boolean> availableViews = new HashMap<>();

    public OracleDataSource(@NotNull DBRProgressMonitor monitor, @NotNull DBPDataSourceContainer container) throws DBException {
        super(monitor, container, new OracleSQLDialect());
        this.init();
    }

    public OracleDataSource(
        @NotNull DBRProgressMonitor monitor,
        @NotNull DBPDataSourceContainer container,
        @NotNull OracleSQLDialect dialect
    ) throws DBException {
        super(monitor, container, dialect);
        this.init();
    }

    // Constructor for tests
    @ForTest
    public OracleDataSource(@NotNull DBPDataSourceContainer container) {
        super(container, new OracleSQLDialect());
        this.init();
        this.hasStatistics = false;

        OracleSchema defSchema = new OracleSchema(this, -1, "TEST_SCHEMA");
        schemaCache.setCache(Collections.singletonList(defSchema));
    }

    private void init() {
        this.outputReader = new OracleOutputReader();

        OracleConfigurator configurator = GeneralUtils.adapt(this, OracleConfigurator.class);
        if (configurator != null) {
            resolveGeometryAsStruct = configurator.resolveGeometryAsStruct();
        }
    }

    @NotNull
    OracleSchema getPublicSchema() {
        return this.publicSchema;
    }

    @NotNull
    public UserCache getUserCache() {
        return this.userCache;
    }

    @Override
    public Object getDataSourceFeature(String featureId) {
        switch (featureId) {
            case DBPDataSource.FEATURE_MAX_STRING_LENGTH:
                return 4000;
        }

        return super.getDataSourceFeature(featureId);
    }

    public boolean isViewAvailable(@NotNull DBRProgressMonitor monitor, @Nullable String schemaName, @NotNull String viewName) {
        viewName = viewName.toUpperCase();
        Boolean available;
        synchronized (availableViews) {
            available = availableViews.get(viewName);
        }
        if (available == null) {
            try {
                try (JDBCSession session = DBUtils.openMetaSession(monitor, this, "Check view existence")) {
                    String viewNameQuoted = DBUtils.getQuotedIdentifier(this, viewName);
                    try (final JDBCPreparedStatement dbStat = session.prepareStatement(
                        "SELECT 1 FROM " +
                            (schemaName == null ? viewNameQuoted : DBUtils.getQuotedIdentifier(this, schemaName) + "." + viewNameQuoted) +
                            " WHERE 1<>1"))
                    {
                        dbStat.setFetchSize(1);
                        dbStat.execute();
                        available = true;
                    }
                }
            } catch (Exception e) {
                available = false;
            }
            synchronized (availableViews) {
                availableViews.put(viewName, available);
            }
        }
        return available;
    }

    @Override
    protected Connection openConnection(@NotNull DBRProgressMonitor monitor, @Nullable JDBCExecutionContext context, @NotNull String purpose) throws DBCException {
/*
        // Set tns admin directory
        DBPConnectionConfiguration connectionInfo = getContainer().getActualConnectionConfiguration();
        String tnsPathProp = CommonUtils.toString(connectionInfo.getProviderProperty(OracleConstants.PROP_TNS_PATH));
        if (!CommonUtils.isEmpty(tnsPathProp)) {
            System.setProperty(OracleConstants.VAR_ORACLE_NET_TNS_ADMIN, tnsPathProp);
        } else {
            DBPNativeClientLocation clientHome = getContainer().getNativeClientHome();
            if (clientHome != null) {
                System.setProperty(OracleConstants.VAR_ORACLE_NET_TNS_ADMIN, new File(clientHome.getPath(), OCIUtils.TNSNAMES_FILE_PATH).getAbsolutePath());
            }
        }
*/

        try {
            Connection connection = super.openConnection(monitor, context, purpose);
            try {
                for (SQLWarning warninig = connection.getWarnings();
                    warninig != null && !isPasswordExpireWarningShown;
                    warninig = warninig.getNextWarning()
                ) {
                    if (checkForPasswordWillExpireWarning(warninig)) {
                        isPasswordExpireWarningShown = true;
                    }
                }
            } catch (SQLException e) {
                log.debug("Can't get connection warnings", e);
            }
            return connection;
        } catch (DBCException e) {
            if (JDBCUtils.matchesSQLException(e, exception -> exception.getErrorCode() == OracleConstants.EC_PASSWORD_EXPIRED)) {
                // Here we could try to ask for expired password change
                // This is supported  for thin driver since Oracle 12.2
                if (changeExpiredPassword(monitor, context, purpose)) {
                    // Retry
                    return openConnection(monitor, context, purpose);
                }
            }
            throw e;
        }
    }

    static boolean isPasswordWillExpireWarning(@NotNull SQLWarning warning) {
        int errorCode = warning.getErrorCode();
        return errorCode == OracleConstants.EC_PASSWORD_WILL_EXPIRE
            || errorCode == OracleConstants.EC_PASSWORD_GRACE_PERIOD;
    }

    private boolean checkForPasswordWillExpireWarning(@NotNull SQLWarning warning) {
        if (isPasswordWillExpireWarning(warning)) {
            DBWorkbench.getPlatformUI().showWarningMessageBox(
                OracleMessages.oracle_password_will_expire_warn_name,
                NLS.bind(OracleMessages.oracle_password_will_expire_warn_description, warning.getMessage())
            );
            return true;
        }
        return false;
    }

    private boolean changeExpiredPassword(
        @NotNull DBRProgressMonitor monitor,
        @Nullable JDBCExecutionContext context,
        @NotNull String purpose
    ) throws DBCException {
        // Ref: https://stackoverflow.com/questions/21733300/oracle-password-expiry-and-grace-period-handling-using-java-oracle-jdbc

        DBPConnectionConfiguration connectionInfo = getContainer().getActualConnectionConfiguration();
        DBAPasswordChangeInfo passwordInfo = DBAuthUtils.getPendingPasswordChange(connectionInfo);
        boolean interactive = passwordInfo == null;
        if (interactive) {
            if (DBWorkbench.getPlatform().getApplication().isHeadlessMode()) {
                return false;
            }
            passwordInfo = DBWorkbench.getPlatformUI().promptUserPasswordChange(
                "Password has expired. Set new password.",
                connectionInfo.getUserName(),
                connectionInfo.getUserPassword(),
                true,
                true
            );
        }
        if (passwordInfo == null) {
            return false;
        }

        // Obtain connection
        try {
            if (passwordInfo.getNewPassword() == null) {
                throw new DBException("You can't set empty password");
            }
            Properties connectProps = getAllConnectionProperties(monitor, context, purpose, connectionInfo);
            connectProps.setProperty(DBConstants.PROP_USER, passwordInfo.getUserName());
            connectProps.setProperty(DBConstants.PROP_PASSWORD, passwordInfo.getOldPassword());
            connectProps.setProperty("oracle.jdbc.newPassword", passwordInfo.getNewPassword());

            final String url = getConnectionURL(connectionInfo);
            monitor.subTask("Connecting for expired password change");
            Driver driverInstance = getDriverInstance(monitor);
            try (Connection connection = driverInstance.connect(url, connectProps)) {
                if (connection == null) {
                    throw new DBCException("Null connection returned");
                }
            }

            connectionInfo.setUserPassword(passwordInfo.getNewPassword());
            getContainer().getConnectionConfiguration().setUserPassword(passwordInfo.getNewPassword());
            DBAuthUtils.clearPendingPasswordChange(connectionInfo);
            if (interactive) {
                getContainer().persistConfiguration();
            }
            return true;
        } catch (Exception e) {
            if (!interactive) {
                throw new DBCException("Error changing expired password", e);
            }
            DBWorkbench.getPlatformUI().showError("Error changing password", "Error changing expired password", e);
            return false;
        }
    }

    @NotNull
    @Override
    protected JDBCExecutionContext createExecutionContext(@NotNull JDBCRemoteInstance instance, @NotNull String type) {
        return new OracleExecutionContext(instance, type);
    }

    protected void initializeContextState(
        @NotNull DBRProgressMonitor monitor,
        @NotNull JDBCExecutionContext context,
        @Nullable JDBCExecutionContext initFrom
    ) throws DBException {
        if (outputReader == null) {
            outputReader = new OracleOutputReader();
        }
        // Enable DBMS output (a reconnected session keeps the window's SET SERVEROUTPUT)
        outputReader.enableServerOutput(
            monitor,
            context,
            outputReader.isServerOutputEnabled(context));
        if (initFrom != null) {
            // By name: Invalidate/Reconnect runs this under the instance's exclusive lock, and reading the schema list
            // here waited for a thread that held the list while it waited for that lock
            ((OracleExecutionContext)context).setCurrentSchemaFrom(monitor, (OracleExecutionContext)initFrom);
        } else {
            ((OracleExecutionContext)context).refreshDefaults(monitor, true);
        }

        {
            DBPConnectionConfiguration connectionInfo = getContainer().getConnectionConfiguration();

            try (JDBCSession session = context.openSession(monitor, DBCExecutionPurpose.META, "Set connection parameters")) {
                try {
                    readDatabaseServerVersion(session, session.getMetaData());
                } catch (SQLException e) {
                    log.debug("Error reading metadata", e);
                }

                Map<String, String> paramsMap = new LinkedHashMap<>();
                // Set session settings
                String sessionLanguage = connectionInfo.getProviderProperty(OracleConstants.PROP_SESSION_LANGUAGE);
                if (sessionLanguage != null) {
                    paramsMap.put("NLS_LANGUAGE", "'" + sessionLanguage + "'");
                }
                String sessionTerritory = connectionInfo.getProviderProperty(OracleConstants.PROP_SESSION_TERRITORY);
                if (sessionTerritory != null) {
                    paramsMap.put("NLS_TERRITORY", "'" + sessionTerritory + "'");
                }
                setNLSParameter(paramsMap, connectionInfo, "NLS_DATE_FORMAT", OracleConstants.PROP_SESSION_NLS_DATE_FORMAT);
                setNLSParameter(paramsMap, connectionInfo, "NLS_TIMESTAMP_FORMAT", OracleConstants.PROP_SESSION_NLS_TIMESTAMP_FORMAT);
                setNLSParameter(paramsMap, connectionInfo, "NLS_LENGTH_SEMANTICS", OracleConstants.PROP_SESSION_NLS_LENGTH_FORMAT);
                setNLSParameter(paramsMap, connectionInfo, "NLS_CURRENCY", OracleConstants.PROP_SESSION_NLS_CURRENCY_FORMAT);

                SeparateConnectionBehavior behavior = SeparateConnectionBehavior.parse(
                    getContainer().getPreferenceStore().getString(ModelPreferences.META_SEPARATE_CONNECTION)
                );
                boolean isMetaConnectionSeparate = switch (behavior) {
                    case ALWAYS -> true;
                    case NEVER -> false;
                    default -> !container.isForceUseSingleConnection();
                };

                boolean isMetadataContext = isMetaConnectionSeparate
                    ? JDBCExecutionContext.TYPE_METADATA.equals(context.getContextName())
                    : JDBCExecutionContext.TYPE_MAIN.equals(context.getContextName());

                if (isMetadataContext) {
                    if (CommonUtils.getBoolean(
                        connectionInfo.getProviderProperty(OracleConstants.PROP_USE_META_OPTIMIZER),
                        getContainer().getPreferenceStore().getBoolean(OracleConstants.PROP_USE_META_OPTIMIZER))) {
                        // See #5633
                        paramsMap.put("\"_optimizer_push_pred_cost_based\"", "FALSE");
                        paramsMap.put("\"_optimizer_squ_bottomup\"", "FALSE");
                        paramsMap.put("\"_optimizer_cost_based_transformation\"", "'OFF'");

                        String optimizerVersion = connectionInfo.getProviderProperty(OracleConstants.PROP_USE_META_OPTIMIZER_VERSION);
                        if (CommonUtils.isEmpty(optimizerVersion) && isServerVersionAtLeast(10, 2)) {
                            // From 23ai the server's DBMS_METADATA fails with ORA-38802 under 11.2.0.2 or older
                            // (tables with indexes or constraints, indexes, materialized views)
                            optimizerVersion = isServerVersionAtLeast(OracleConstants.OPTIMIZER_VERSION_DEFAULT_23_SERVER, 0)
                                ? OracleConstants.OPTIMIZER_VERSION_DEFAULT_23
                                : OracleConstants.OPTIMIZER_VERSION_DEFAULT;
                        }
                        if (!CommonUtils.isEmpty(optimizerVersion)) {
                            paramsMap.put("OPTIMIZER_FEATURES_ENABLE", "'" + optimizerVersion + "'");
                        }
                    }
                }

                if (!paramsMap.isEmpty()) {
                    StringBuilder query = new StringBuilder("ALTER SESSION SET ");
                    for (Map.Entry<String, String> pe : paramsMap.entrySet()) {
                        query.append(" ").append(pe.getKey()).append("=").append(pe.getValue());
                    }
                    try {
                        JDBCUtils.executeQuery(session, query.toString());
                    } catch (SQLException e) {
                        log.error("Error settings Oracle session parameters", e);
                    }
                }
            }
        }
    }

    private void setNLSParameter(Map<String, String> paramsMap, DBPConnectionConfiguration connectionInfo, String oraNlsName, String paramName) {
        String paramValue = connectionInfo.getProviderProperty(paramName);
        if (!CommonUtils.isEmpty(paramValue)) {
            paramsMap.put(oraNlsName, "'" + paramValue + "'");
        }
    }

    public OracleSchema getDefaultSchema() {
        return (OracleSchema) DBUtils.getDefaultContext(this, true).getContextDefaults().getDefaultSchema();
    }

    @NotNull
    @Override
    protected DBPDataSourceInfo createDataSourceInfo(@NotNull DBRProgressMonitor monitor, @NotNull JDBCDatabaseMetaData metaData) {
        return new OracleDataSourceInfo(metaData);
    }

    @NotNull
    @Override
    public ErrorType discoverErrorType(@NotNull Throwable error) {
        if (JDBCUtils.matchesSQLException(error, exception -> exception.getErrorCode() == OracleConstants.EC_PASSWORD_EXPIRED)) {
            return ErrorType.PASSWORD_EXPIRED;
        }
        if (JDBCUtils.matchesSQLException(error, exception -> exception.getErrorCode() == OracleConstants.EC_INVALID_USERNAME_PASSWORD
            || exception.getErrorCode() == OracleConstants.EC_INVALID_OLD_PASSWORD)) {
            return ErrorType.AUTHENTICATION_FAILED;
        }
        if (JDBCUtils.matchesSQLException(error, exception -> exception.getErrorCode() == OracleConstants.EC_NO_RESULTSET_AVAILABLE)) {
            return ErrorType.RESULT_SET_MISSING;
        }
        if (JDBCUtils.matchesSQLException(error, exception -> exception.getErrorCode() == OracleConstants.EC_FEATURE_NOT_SUPPORTED)) {
            return ErrorType.FEATURE_UNSUPPORTED;
        }
        // ORA-31603 says "not found" for an object the account sees but may not read with DBMS_METADATA. The DDL readers
        // raise their own error for an object that is gone (OracleUtils.checkObjectExists), so here it is the missing privilege
        if (JDBCUtils.matchesSQLException(error, exception -> exception.getErrorCode() == OracleConstants.EC_INSUFFICIENT_PRIVILEGES
            || exception.getErrorCode() == OracleConstants.EC_METADATA_OBJECT_NOT_FOUND)) {
            return ErrorType.PERMISSION_DENIED;
        }
        if (JDBCUtils.matchesSQLException(error, exception -> exception.getErrorCode() == OracleConstants.EC_USER_REQUESTED_CANCEL)) {
            return ErrorType.EXECUTION_CANCELED;
        }
        // With the state: 1 is a number that the driver of another database using this class may give to anything
        if (JDBCUtils.matchesSQLException(error, exception -> exception.getErrorCode() == OracleConstants.EC_UNIQUE_CONSTRAINT_VIOLATED
            && SQLState.SQL_23000.getCode().equals(exception.getSQLState()))) {
            return ErrorType.UNIQUE_KEY_VIOLATION;
        }
        return super.discoverErrorType(error);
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
        Map<String, String> connectionsProps = new HashMap<>();
        if (!getContainer().getPreferenceStore().getBoolean(ModelPreferences.META_CLIENT_NAME_DISABLE)) {
            // Program name
            String appName = DBUtils.getClientApplicationName(getContainer(), context, purpose);
            // The thin driver rejects '(' and ')' and values over 48 characters (ORA-17190). Other characters
            // outside printable ASCII would be stored per the database character set, so they become '?' too
            appName = PROGRAM_NAME_UNSAFE_CHARS.matcher(appName).replaceAll("?");
            connectionsProps.put("v$session.program", CommonUtils.truncateString(appName, 48));
        }
        // FIXME: left for backward compatibility. Replaced by auth model. Remove in future.
        if (CommonUtils.toBoolean(connectionInfo.getProviderProperty(OracleConstants.OS_AUTH_PROP))) {
            connectionsProps.put(OracleConstants.CONN_PROP_SESSION_OS_USER, System.getProperty(StandardConstants.ENV_USER_NAME));
        }
        return connectionsProps;
    }

    public boolean isAdmin() {
        return isAdmin;
    }

    public boolean isAdminVisible() {
        return isAdmin || isAdminVisible;
    }

    public boolean isUseRuleHint() {
        return useRuleHint;
    }

    @Association
    public Collection<OracleSchema> getSchemas(@NotNull DBRProgressMonitor monitor) throws DBException {
        return schemaCache.getAllObjects(monitor, this);
    }

    public OracleSchema getSchema(DBRProgressMonitor monitor, String name) throws DBException {
        if (publicSchema != null && publicSchema.getName().equals(name)) {
            return publicSchema;
        }
        // Schema cache may be null during DataSource initialization
        return schemaCache == null ? null : schemaCache.getObject(monitor, this, name);
    }

    /**
     * OracleSchema or its children classes can be created by this method.
     */
    public OracleSchema createSchemaImpl(@NotNull OracleDataSource owner, @NotNull JDBCResultSet resultSet) {
        return new OracleSchema(owner, resultSet);
    }

    @Association
    public Collection<OracleTablespace> getTablespaces(DBRProgressMonitor monitor) throws DBException {
        return getTablespaceCache().getAllObjects(monitor, this);
    }

    public TablespaceCache getTablespaceCache() {
        return tablespaceCache;
    }

    @Association
    public Collection<OracleUser> getUsers(DBRProgressMonitor monitor) throws DBException {
        return userCache.getAllObjects(monitor, this);
    }

    @Association
    public OracleUser getUser(DBRProgressMonitor monitor, String name) throws DBException {
        return userCache.getObject(monitor, this, name);
    }

    @NotNull
    public JDBCStructCache<OracleDataSource, OracleUserProfile, OracleUserProfile.ProfileResource> getProfileCache() {
        return profileCache;
    }

    @NotNull
    @Association
    public Collection<OracleUserProfile> getProfiles(@NotNull DBRProgressMonitor monitor) throws DBException {
        return profileCache.getAllObjects(monitor, this);
    }

    @Association
    public Collection<OracleRole> getRoles(DBRProgressMonitor monitor) throws DBException {
        return roleCache.getAllObjects(monitor, this);
    }

    public OracleGrantee getGrantee(DBRProgressMonitor monitor, String name) throws DBException {
        OracleUser user = userCache.getObject(monitor, this, name);
        if (user != null) {
            return user;
        }
        return roleCache.getObject(monitor, this, name);
    }

    @Association
    public Collection<OracleSynonym> getPublicSynonyms(DBRProgressMonitor monitor) throws DBException {
        return publicSchema.getSynonyms(monitor);
    }

    @Association
    public Collection<OracleDBLink> getPublicDatabaseLinks(DBRProgressMonitor monitor) throws DBException {
        return publicSchema.getDatabaseLinks(monitor);
    }

    @Association
    public Collection<OracleRecycledObject> getUserRecycledObjects(DBRProgressMonitor monitor) throws DBException {
        return publicSchema.getRecycledObjects(monitor);
    }

    public boolean isAtLeastV9() {
        return getInfo().getDatabaseVersion().getMajor() >= 9;
    }

    public boolean isAtLeastV10() {
        return getInfo().getDatabaseVersion().getMajor() >= 10;
    }

    public boolean isAtLeastV11() {
        return getInfo().getDatabaseVersion().getMajor() >= 11;
    }

    public boolean isAtLeastV12() {
        return getInfo().getDatabaseVersion().getMajor() >= 12;
    }

    @Override
    public void initialize(@NotNull DBRProgressMonitor monitor)
        throws DBException {
        super.initialize(monitor);

        DBPConnectionConfiguration connectionInfo = getContainer().getConnectionConfiguration();

        {
            String useRuleHintProp = connectionInfo.getProviderProperty(OracleConstants.PROP_USE_RULE_HINT);
            if (useRuleHintProp != null) {
                useRuleHint = CommonUtils.getBoolean(useRuleHintProp, false);
            }
        }

        this.publicSchema = new OracleSchema(this, 1, OracleConstants.USER_PUBLIC);
        {
            try (JDBCSession session = DBUtils.openMetaSession(monitor, this, "Load data source meta info")) {
                // Check DBA role
                this.isAdmin = "YES".equals(
                    JDBCUtils.queryString(
                        session,
                        "SELECT 'YES' FROM USER_ROLE_PRIVS WHERE GRANTED_ROLE='DBA'"));
                this.isAdminVisible = isAdmin;
                if (!isAdminVisible) {
                    String showAdmin = connectionInfo.getProviderProperty(OracleConstants.PROP_ALWAYS_SHOW_DBA);
                    if (showAdmin != null) {
                        isAdminVisible = CommonUtils.getBoolean(showAdmin, false);
                    }
                }
            } catch (SQLException e) {
                //throw new DBException(e);
                log.warn(e);
            }
        }
        // Cache data types
        getDataTypeCache().setCaseSensitive(false);
        {
            List<OracleDataType> dtList = new ArrayList<>();
            for (Map.Entry<String, OracleDataType.TypeDesc> predefinedType : OracleDataType.PREDEFINED_TYPES.entrySet()) {
                OracleDataType.TypeDesc typeDesc = predefinedType.getValue();
                if (this.isServerVersionAtLeast(typeDesc.serverAtLeastMajor, typeDesc.serverAtLeastMinor)) {
                    OracleDataType dataType = new OracleDataType(this, predefinedType.getKey(), true);
                    dtList.add(dataType);
                }
            }
            getDataTypeCache().setCache(dtList);
        }
    }

    @Override
    public DBSObject refreshObject(@NotNull DBRProgressMonitor monitor)
        throws DBException {
        super.refreshObject(monitor);

        this.schemaCache.clearCache();
        //this.dataTypeCache.clearCache();
        this.getTablespaceCache().clearCache();
        this.userCache.clearCache();
        this.profileCache.clearCache();
        this.roleCache.clearCache();
        hasStatistics = false;

        this.initialize(monitor);

        return this;
    }

    @Nullable
    @Override
    public Collection<OracleSchema> getChildren(@NotNull DBRProgressMonitor monitor)
        throws DBException {
        return getSchemas(monitor);
    }

    @Override
    public OracleSchema getChild(@NotNull DBRProgressMonitor monitor, @NotNull String childName)
        throws DBException {
        return getSchema(monitor, childName);
    }

    @NotNull
    @Override
    public Class<? extends OracleSchema> getPrimaryChildType(@Nullable DBRProgressMonitor monitor)
        throws DBException {
        return OracleSchema.class;
    }

    @Override
    public void cacheStructure(@NotNull DBRProgressMonitor monitor, int scope)
        throws DBException {

    }

    @Nullable
    @Override
    public <T> T getAdapter(@NotNull Class<T> adapter) {
        if (adapter == DBSStructureAssistant.class) {
            return adapter.cast(new OracleStructureAssistant(this));
        } else if (adapter == DBCServerOutputReader.class) {
            return adapter.cast(outputReader);
        } else if (adapter == DBAServerSessionManager.class) {
            return adapter.cast(new OracleServerSessionManager(this));
        } else if (adapter == DBCQueryPlanner.class) {
            return adapter.cast(new OracleQueryPlanner(this));
        } else if (adapter == SQLActualPlanProvider.class) {
            return adapter.cast(new OracleActualPlanProvider(this));
        } else if(adapter == DBAUserPasswordManager.class) {
            return adapter.cast(new OracleChangeUserPasswordManager(this));
        } else if (adapter == DBDAttributeContentTypeProvider.class) {
            return adapter.cast(OracleAttributeContentTypeProvider.INSTANCE);
        }
        return super.getAdapter(adapter);
    }

    @Override
    public void cancelStatementExecute(@NotNull DBRProgressMonitor monitor, @NotNull JDBCStatement statement) throws DBException {
        if (driverSupportsQueryCancel()) {
            super.cancelStatementExecute(monitor, statement);
        } else {
            // Oracle server doesn't support single query cancel?
            // But we could try to cancel all
            try {
                Connection connection = statement.getConnection().getOriginal();
                BeanUtils.invokeObjectMethod(connection, "cancel");
            } catch (Throwable e) {
                throw new DBDatabaseException("Can't cancel session queries", e, this);
            }
        }
    }

    @Override
    public boolean cancelCurrentExecution(@NotNull Connection connection, @Nullable Thread connectionThread) throws DBException {
        try {
            BeanUtils.invokeObjectMethod(connection, "cancel");
            return true;
        } catch (Throwable e) {
            throw new DBDatabaseException("Can't cancel session queries", e, this);
        }
    }

    private boolean driverSupportsQueryCancel() {
        return true;
    }

    @NotNull
    @Override
    protected JDBCFactory createJdbcFactory() {
        // What the driver of a data source made from this one (YashanDB) says about a number is not known
        return getClass() == OracleDataSource.class ? new OracleJdbcFactory() : super.createJdbcFactory();
    }

    @NotNull
    @Override
    public DBPDataKind resolveDataKind(@NotNull String typeName, int valueType) {
        if ((typeName.equals(OracleConstants.TYPE_NAME_XML) || typeName.equals(OracleConstants.TYPE_FQ_XML))) {
            return DBPDataKind.CONTENT;
        }
        if ((typeName.equals(OracleConstants.TYPE_NAME_GEOMETRY) || typeName.equals(OracleConstants.TYPE_FQ_GEOMETRY))) {
            return resolveGeometryAsStruct ? DBPDataKind.STRUCT : DBPDataKind.OBJECT;
        }
        DBPDataKind dataKind = OracleDataType.getDataKind(typeName);
        if (dataKind != null) {
            return dataKind;
        }
        return super.resolveDataKind(typeName, valueType);
    }

    @NotNull
    @Override
    public Collection<? extends DBSDataType> getLocalDataTypes() {
        return getDataTypeCache().getCachedObjects();
    }

    @Nullable
    @Override
    public OracleDataType getLocalDataType(String typeName) {
        return getDataTypeCache().getCachedObject(typeName);
    }

    public DataTypeCache getDataTypeCache() {
        return dataTypeCache;
    }

    @Nullable
    @Override
    public OracleDataType resolveDataType(@NotNull DBRProgressMonitor monitor, @NotNull String typeFullName) throws DBException {
        int divPos = typeFullName.indexOf(SQLConstants.STRUCT_SEPARATOR);
        if (divPos == -1) {
            // Simple type name
            return getLocalDataType(typeFullName);
        } else {
            String schemaName = DBUtils.getUnQuotedIdentifier(this, typeFullName.substring(0, divPos));
            String typeName = DBUtils.getUnQuotedIdentifier(this, typeFullName.substring(divPos + 1));
            OracleSchema schema = getSchema(monitor, schemaName);
            if (schema == null) {
                return null;
            }
            return schema.getDataType(monitor, typeName);
        }
    }

    @Nullable
    public String getPlanTableName(JDBCSession session)
        throws DBException
    {
        if (planTableName == null) {
            String[] candidateNames;
            String tableName = getContainer().getPreferenceStore().getString(OracleConstants.PREF_EXPLAIN_TABLE_NAME);
            if (!CommonUtils.isEmpty(tableName)) {
                candidateNames = new String[]{tableName};
            } else {
                candidateNames = new String[]{"PLAN_TABLE", "TOAD_PLAN_TABLE"};
            }
            for (String candidate : candidateNames) {
                try {
                    JDBCUtils.executeSQL(session, "SELECT 1 FROM " + candidate);
                } catch (SQLException e) {
                    // No such table
                    continue;
                }
                planTableName = candidate;
                break;
            }
            if (planTableName == null) {
                final String newPlanTableName = candidateNames[0];
                // Plan table not found - try to create new one
                if (!DBWorkbench.getPlatformUI().confirmAction(
                    "Oracle PLAN_TABLE missing",
                    "PLAN_TABLE not found in current user's session. " +
                        "Do you want Chromite to create new PLAN_TABLE (" + newPlanTableName + ")?",
                    true)) {
                    return null;
                }
                planTableName = createPlanTable(session, newPlanTableName);
            }
        }
        return planTableName;
    }

    /**
     * Creates the plan table over a connection of its own, closed afterwards: Oracle commits the transaction of the session
     * that runs a DDL statement, and the session of the plan may hold the user's open transaction.
     */
    @NotNull
    private String createPlanTable(@NotNull JDBCSession session, @NotNull String tableName) throws DBException {
        DBRProgressMonitor monitor = session.getProgressMonitor();
        DBCExecutionContext context = null;
        try {
            // The table goes where the plan's session looks for its name
            String fullName = tableName.indexOf('.') >= 0 ? tableName :
                DBUtils.getQuotedIdentifier(this, OracleUtils.getCurrentSchema(session)) + '.' + tableName;
            context = session.getExecutionContext().getOwnerInstance().openIsolatedContext(
                monitor, "Create PLAN_TABLE", session.getExecutionContext()); //$NON-NLS-1$
            try (JDBCSession ddlSession = (JDBCSession) context.openSession(
                monitor, DBCExecutionPurpose.UTIL, "Create PLAN_TABLE")) { //$NON-NLS-1$
                JDBCUtils.executeSQL(ddlSession, OracleConstants.PLAN_TABLE_DEFINITION.replace("${TABLE_NAME}", fullName));
            }
        } catch (SQLException e) {
            throw new DBDatabaseException("Error creating PLAN table", e, this);
        } finally {
            if (context != null) {
                context.close();
            }
        }
        return tableName;
    }

    @Nullable
    @Override
    public DBCQueryTransformer createQueryTransformer(@NotNull DBCQueryTransformType type) {
        if (type == DBCQueryTransformType.RESULT_SET_LIMIT) {
            //return new QueryTransformerRowNum();
        }
        // Only the generated script's row limit: the engine's RESULT_SET_LIMIT stays off. The clause is Oracle 12c's,
        // older servers keep the script without a limit.
        if (type == DBCQueryTransformType.SCRIPT_ROW_LIMIT && isAtLeastV12()) {
            return new QueryTransformerFetchFirst();
        }
        return super.createQueryTransformer(type);
    }

    private final static Pattern ERROR_POSITION_PATTERN = Pattern.compile(".+\\s+line ([0-9]+), column ([0-9]+)");
    private final static Pattern ERROR_POSITION_PATTERN_2 = Pattern.compile(".+\\s+at line ([0-9]+)");
    private final static Pattern ERROR_POSITION_PATTERN_3 = Pattern.compile(".+\\s+at position\\: ([0-9]+)");

    @Nullable
    @Override
    public ErrorPosition[] getErrorPosition(@NotNull DBRProgressMonitor monitor, @NotNull DBCExecutionContext context, @NotNull String query, @NotNull Throwable error) {
        while (error instanceof DBException) {
            if (error.getCause() == null) {
                break;
            }
            error = error.getCause();
        }
        String message = error.getMessage();
        if (!CommonUtils.isEmpty(message)) {
            List<ErrorPosition> positions = new ArrayList<>();
            Matcher matcher = ERROR_POSITION_PATTERN.matcher(message);
            while (matcher.find()) {
                DBPErrorAssistant.ErrorPosition pos = new DBPErrorAssistant.ErrorPosition();
                pos.info = matcher.group(1);
                pos.line = Integer.parseInt(matcher.group(1)) - 1;
                pos.position = Integer.parseInt(matcher.group(2)) - 1;
                positions.add(pos);
            }
            if (positions.isEmpty()) {
                matcher = ERROR_POSITION_PATTERN_2.matcher(message);
                while (matcher.find()) {
                    DBPErrorAssistant.ErrorPosition pos = new DBPErrorAssistant.ErrorPosition();
                    pos.info = matcher.group(1);
                    pos.line = Integer.parseInt(matcher.group(1)) - 1;
                    positions.add(pos);
                }
            }
            if (positions.isEmpty()) {
                matcher = ERROR_POSITION_PATTERN_3.matcher(message);
                while (matcher.find()) {
                    DBPErrorAssistant.ErrorPosition pos = new DBPErrorAssistant.ErrorPosition();
                    pos.info = matcher.group(1);
                    pos.position = Integer.parseInt(matcher.group(1)) - 1;
                    positions.add(pos);
                }
            }

            if (!positions.isEmpty()) {
                return positions.toArray(new ErrorPosition[positions.size()]);
            }
        }
        if (error.getCause() != null) {
            // Maybe OracleDatabaseException
            try {
                Object errorPosition = BeanUtils.readObjectProperty(error.getCause(), "errorPosition");
                if (errorPosition instanceof Number) {
                    DBPErrorAssistant.ErrorPosition pos = new DBPErrorAssistant.ErrorPosition();
                    pos.position = ((Number) errorPosition).intValue();
                    return new ErrorPosition[]{pos};
                }
            } catch (Exception e) {
                // Nope, its not it
            }

        }
        if (error instanceof SQLException && SQLState.SQL_42000.getCode().equals(((SQLException) error).getSQLState())) {
            try (JDBCSession session = (JDBCSession) context.openSession(monitor, DBCExecutionPurpose.UTIL, "Extract last error position")) {
                try (CallableStatement stat = session.prepareCall(
                    "declare\n" +
                        "  l_cursor integer default dbms_sql.open_cursor; \n" +
                        "begin \n" +
                        "  begin \n" +
                        "  dbms_sql.parse(  l_cursor, ?, dbms_sql.native ); \n" +
                        "    exception \n" +
                        "      when others then ? := dbms_sql.last_error_position; \n" +
                        "    end; \n" +
                        "    dbms_sql.close_cursor( l_cursor );\n" +
                        "end;")) {
                    stat.setString(1, query);
                    stat.registerOutParameter(2, Types.INTEGER);
                    stat.execute();
                    int errorPos = stat.getInt(2);
                    if (errorPos <= 0) {
                        return null;
                    }

                    DBPErrorAssistant.ErrorPosition pos = new DBPErrorAssistant.ErrorPosition();
                    pos.position = errorPos;
                    return new ErrorPosition[]{pos};

                } catch (SQLException e) {
                    // Something went wrong
                    log.debug("Can't extract parse error info: " + e.getMessage());
                }
            }
        }
        return null;
    }

    /**
     * Returns true if partitions creation is supported.
     */
    public boolean supportsPartitionsCreation() {
        return CommonUtils.getBoolean(getContainer().getDriver().getDriverParameter("supports-partitions-creation"), false);
    }

    ///////////////////////////////////////////////
    // Statistics

    @Override
    public boolean isStatisticsCollected() {
        return hasStatistics;
    }

    void resetStatistics() {
        hasStatistics = false;
    }

    @Override
    public void collectObjectStatistics(@NotNull DBRProgressMonitor monitor, boolean totalSizeOnly, boolean forceRefresh) throws DBException {
        if (hasStatistics && !forceRefresh) {
            return;
        }
        try (final JDBCSession session = DBUtils.openMetaSession(monitor, this, "Load tablespace '" + getName() + "' statistics")) {
            // Tablespace stats
            try (JDBCStatement dbStat = session.createStatement()) {
                try (JDBCResultSet dbResult = dbStat.executeQuery(
                    "SELECT\n" +
                    "\tTS.TABLESPACE_NAME, F.AVAILABLE_SPACE, S.USED_SPACE\n" +
                    "FROM\n" +
                    "\tSYS.DBA_TABLESPACES TS,\n" +
                    "\t(SELECT TABLESPACE_NAME, SUM(BYTES) AVAILABLE_SPACE FROM DBA_DATA_FILES GROUP BY TABLESPACE_NAME) F,\n" +
                    "\t(SELECT TABLESPACE_NAME, SUM(BYTES) USED_SPACE FROM DBA_SEGMENTS GROUP BY TABLESPACE_NAME) S\n" +
                    "WHERE\n" +
                    "\tF.TABLESPACE_NAME(+) = TS.TABLESPACE_NAME AND S.TABLESPACE_NAME(+) = TS.TABLESPACE_NAME")) {
                    while (dbResult.next()) {
                        String tsName = dbResult.getString(1);
                        OracleTablespace tablespace = getTablespaceCache().getObject(monitor, OracleDataSource.this, tsName);
                        if (tablespace != null) {
                            tablespace.fetchSizes(dbResult);
                        }
                    }
                }
            }
        } catch (SQLException e) {
            throw new DBDatabaseException("Can't read tablespace statistics", e, getDataSource());
        } finally {
            hasStatistics = true;
        }
    }

    public class OracleOutputReader implements DBCServerOutputReader {
        @Override
        public boolean isServerOutputEnabled() {
            return getContainer().getPreferenceStore().getBoolean(OracleConstants.PREF_DBMS_OUTPUT);
        }

        @Override
        public boolean isServerOutputEnabled(@NotNull DBCExecutionContext context) {
            if (context instanceof OracleExecutionContext oracleContext) {
                Boolean override = oracleContext.getServerOutputOverride();
                if (override != null) {
                    return override;
                }
            }
            return isServerOutputEnabled();
        }

        @Override
        public boolean isAsyncOutputReadSupported() {
            return false;
        }

        /**
         * SQL*Plus {@code SET SERVEROUTPUT} of a query window: turns DBMS_OUTPUT on or off on the context's session now and
         * keeps it so for that session, whatever the connection's setting (which is not changed).
         *
         * @param bufferSize buffer size of {@code ON} (null: UNLIMITED)
         */
        public void setSessionServerOutput(
            @NotNull DBRProgressMonitor monitor,
            @NotNull OracleExecutionContext context,
            boolean enable,
            @Nullable Integer bufferSize
        ) throws DBCException {
            context.setServerOutputOverride(enable, bufferSize);
            enableServerOutput(monitor, context, enable);
        }

        public void enableServerOutput(DBRProgressMonitor monitor, DBCExecutionContext context, boolean enable) throws DBCException {
            String bufferSize = String.valueOf(OracleConstants.MAXIMUM_DBMS_OUTPUT_SIZE);
            if (context instanceof OracleExecutionContext oracleContext && Boolean.TRUE.equals(oracleContext.getServerOutputOverride())) {
                // The window's SET SERVEROUTPUT ON SIZE n; NULL is UNLIMITED
                Integer size = oracleContext.getServerOutputSize();
                bufferSize = size == null ? "NULL" : String.valueOf(size);
            }
            String sql = enable ?
                "BEGIN DBMS_OUTPUT.ENABLE(" + bufferSize + "); END;" :
                "BEGIN DBMS_OUTPUT.DISABLE; END;";
            try (DBCSession session = context.openSession(monitor, DBCExecutionPurpose.UTIL, (enable ? "Enable" : "Disable ") + "DBMS output")) {
                JDBCUtils.executeSQL((JDBCSession) session, sql);
            } catch (SQLException e) {
                throw new DBCException(e, context);
            }
            if (context instanceof OracleExecutionContext oracleContext) {
                oracleContext.setServerOutputEnabled(enable);
            }
        }

        @Override
        public void syncServerOutput(@NotNull DBRProgressMonitor monitor, @NotNull DBCExecutionContext context) throws DBCException {
            boolean enable = isServerOutputEnabled(context);
            if (context instanceof OracleExecutionContext oracleContext && oracleContext.isServerOutputEnabled() != enable) {
                enableServerOutput(monitor, context, enable);
            }
        }

        @Override
        public void readServerOutput(
            @NotNull DBRProgressMonitor monitor,
            @NotNull DBCExecutionContext context,
            @Nullable DBCExecutionResult executionResult,
            @Nullable DBCStatement statement,
            @NotNull DBCOutputWriter output
        ) throws DBCException {
            try (JDBCSession session = (JDBCSession) context.openSession(monitor, DBCExecutionPurpose.UTIL, "Read DBMS output")) {
                try (CallableStatement getLineProc = session.getOriginal().prepareCall("{CALL DBMS_OUTPUT.GET_LINE(?, ?)}")) {
                    getLineProc.registerOutParameter(1, java.sql.Types.VARCHAR);
                    getLineProc.registerOutParameter(2, java.sql.Types.INTEGER);
                    int status = 0;
                    while (status == 0) {
                        getLineProc.execute();
                        status = getLineProc.getInt(2);
                        if (status == 0) {
                            output.println(null, getLineProc.getString(1));
                        }
                    }
                } catch (SQLException e) {
                    throw new DBCException(e, context);
                }
            }
        }
    }

    public static class SchemaCache extends JDBCObjectCache<OracleDataSource, OracleSchema> {
        protected SchemaCache() {
            setListOrderComparator(DBUtils.<OracleSchema>nameComparator());
        }

        @NotNull
        @Override
        protected JDBCStatement prepareObjectsStatement(@NotNull JDBCSession session, @NotNull OracleDataSource owner) throws SQLException {
            StringBuilder schemasQuery = new StringBuilder();
            DBPConnectionConfiguration configuration = owner.getContainer().getConnectionConfiguration();
            boolean showOnlyOneSchema = CommonUtils.toBoolean(configuration.getProviderProperty(OracleConstants.PROP_SHOW_ONLY_ONE_SCHEMA));
            // PROP_CHECK_SCHEMA_CONTENT set to true when option "Hide empty schemas" is set
            boolean showAllSchemas = !showOnlyOneSchema && !CommonUtils.toBoolean(configuration.getProviderProperty(OracleConstants.PROP_CHECK_SCHEMA_CONTENT));
            schemasQuery.append("SELECT U.* FROM ").append(OracleUtils.getAdminAllViewPrefix(session.getProgressMonitor(), owner, "USERS")).append(" U\n");

//                if (owner.isAdmin() && false) {
//                    schemasQuery.append(
//                        "WHERE (U.USER_ID IN (SELECT DISTINCT OWNER# FROM SYS.OBJ$) ");
//                } else {

            schemasQuery.append(
                "WHERE (");
            if (showOnlyOneSchema) {
                schemasQuery.append("(U.USERNAME) = ?");
            } else if (showAllSchemas) {
                schemasQuery.append("U.USERNAME IS NOT NULL");
            } else {
                schemasQuery.append("U.USERNAME IN (SELECT DISTINCT OWNER FROM ").append(OracleUtils.getAdminAllViewPrefix(session.getProgressMonitor(), owner, "OBJECTS")).append(")");
            }
//                }

            DBSObjectFilter schemaFilters = owner.getContainer().getObjectFilter(OracleSchema.class, null, false);
            if (!showOnlyOneSchema && schemaFilters != null) {
                JDBCUtils.appendFilterClause(schemasQuery, schemaFilters, "U.USERNAME", false, owner);
            }
            schemasQuery.append(")");
            //if (!CommonUtils.isEmpty(owner.activeSchemaName)) {
            //schemasQuery.append("\nUNION ALL SELECT '").append(owner.activeSchemaName).append("' AS USERNAME FROM DUAL");
            //}
            //schemasQuery.append("\nORDER BY USERNAME");

            JDBCPreparedStatement dbStat = session.prepareStatement(schemasQuery.toString());

            if (showOnlyOneSchema) {
                String userName = configuration.getUserName();
                if (CommonUtils.isEmpty(userName)) {
                    userName = JDBCUtils.queryString(session, "SELECT SYS_CONTEXT('USERENV', 'SESSION_USER') FROM DUAL");
                }
                if (!CommonUtils.isEmpty(userName)) {
                    dbStat.setString(1, DBUtils.getUnQuotedIdentifier(owner, userName.toUpperCase(Locale.ENGLISH))); // Unquoted + upper = all this things only for lower-named users
                }
            } else if (schemaFilters != null) {
                JDBCUtils.setFilterParameters(dbStat, 1, schemaFilters);
            }
            return dbStat;
        }

        @Override
        protected OracleSchema fetchObject(@NotNull JDBCSession session, @NotNull OracleDataSource owner, @NotNull JDBCResultSet resultSet) throws SQLException, DBException {
            return owner.createSchemaImpl(owner, resultSet);
        }

        @Override
        protected void invalidateObjects(DBRProgressMonitor monitor, OracleDataSource owner, Iterator<OracleSchema> objectIter) {
            setListOrderComparator(DBUtils.<OracleSchema>nameComparator());
        }
    }

    public static class DataTypeCache extends JDBCObjectCache<OracleDataSource, OracleDataType> {
        @NotNull
        @Override
        protected JDBCStatement prepareObjectsStatement(@NotNull JDBCSession session, @NotNull OracleDataSource owner) throws SQLException {
            return session.prepareStatement(
                "SELECT " + OracleUtils.getSysCatalogHint(owner) + " * FROM " +
                    OracleUtils.getAdminAllViewPrefix(session.getProgressMonitor(), owner, "TYPES") + " WHERE OWNER IS NULL ORDER BY TYPE_NAME");
        }

        @Override
        protected OracleDataType fetchObject(@NotNull JDBCSession session, @NotNull OracleDataSource owner, @NotNull JDBCResultSet resultSet) throws SQLException, DBException {
            return new OracleDataType(owner, resultSet);
        }
    }

    public static class TablespaceCache extends JDBCObjectCache<OracleDataSource, OracleTablespace> {
        // Read with the list, so the Object Explorer menu decides without database access (OracleTablespace.isFixedStorage)
        private volatile OracleStorageRoles storageRoles = OracleStorageRoles.UNKNOWN;

        @NotNull
        public OracleStorageRoles getStorageRoles() {
            return storageRoles;
        }

        @NotNull
        @Override
        protected JDBCStatement prepareObjectsStatement(@NotNull JDBCSession session, @NotNull OracleDataSource owner) throws SQLException {
            storageRoles = OracleStorageRoles.read(session);
            return session.prepareStatement(
                "SELECT * FROM " + OracleUtils.getSysUserViewName(session.getProgressMonitor(), owner, "TABLESPACES") + " ORDER BY TABLESPACE_NAME");
        }

        @Override
        protected OracleTablespace fetchObject(@NotNull JDBCSession session, @NotNull OracleDataSource owner, @NotNull JDBCResultSet resultSet) throws SQLException, DBException {
            return new OracleTablespace(owner, resultSet);
        }
    }

    static class UserCache extends JDBCObjectCache<OracleDataSource, OracleUser> {
        @NotNull
        @Override
        protected JDBCStatement prepareObjectsStatement(@NotNull JDBCSession session, @NotNull OracleDataSource owner) throws SQLException {
            return session.prepareStatement(
                "SELECT * FROM " + OracleUtils.getAdminAllViewPrefix(session.getProgressMonitor(), owner, "USERS") + " ORDER BY USERNAME");
        }

        @Override
        protected OracleUser fetchObject(@NotNull JDBCSession session, @NotNull OracleDataSource owner, @NotNull JDBCResultSet resultSet) throws SQLException, DBException {
            return new OracleUser(owner, resultSet);
        }
    }

    static class RoleCache extends JDBCObjectCache<OracleDataSource, OracleRole> {
        @NotNull
        @Override
        protected JDBCStatement prepareObjectsStatement(@NotNull JDBCSession session, @NotNull OracleDataSource owner) throws SQLException {
            return session.prepareStatement(
                "SELECT * FROM DBA_ROLES ORDER BY ROLE");
        }

        @Override
        protected OracleRole fetchObject(@NotNull JDBCSession session, @NotNull OracleDataSource owner, @NotNull JDBCResultSet resultSet) throws SQLException, DBException {
            return new OracleRole(owner, resultSet);
        }
    }

    static class ProfileCache extends JDBCStructCache<OracleDataSource, OracleUserProfile, OracleUserProfile.ProfileResource> {
        protected ProfileCache() {
            super("PROFILE");
        }

        @NotNull
        @Override
        protected JDBCStatement prepareObjectsStatement(@NotNull JDBCSession session, @NotNull OracleDataSource owner) throws SQLException {
            return session.prepareStatement(
                "SELECT DISTINCT PROFILE FROM DBA_PROFILES ORDER BY PROFILE");
        }

        @Override
        protected OracleUserProfile fetchObject(@NotNull JDBCSession session, @NotNull OracleDataSource owner, @NotNull JDBCResultSet resultSet) throws SQLException, DBException {
            return new OracleUserProfile(owner, resultSet);
        }

        @Override
        protected JDBCStatement prepareChildrenStatement(@NotNull JDBCSession session, @NotNull OracleDataSource dataSource, @Nullable OracleUserProfile forObject) throws SQLException {
            final JDBCPreparedStatement dbStat = session.prepareStatement(
                "SELECT RESOURCE_NAME,RESOURCE_TYPE,LIMIT FROM DBA_PROFILES " +
                    (forObject == null ? "" : "WHERE PROFILE=? ") +
                    "ORDER BY RESOURCE_NAME");
            if (forObject != null) {
                dbStat.setString(1, forObject.getName());
            }
            return dbStat;
        }

        @Override
        protected OracleUserProfile.ProfileResource fetchChild(@NotNull JDBCSession session, @NotNull OracleDataSource dataSource, @NotNull OracleUserProfile parent, @NotNull JDBCResultSet dbResult) throws SQLException, DBException {
            return new OracleUserProfile.ProfileResource(parent, dbResult);
        }
    }

    @NotNull
    @Override
    protected String getStandardSQLDataTypeName(@NotNull DBPDataKind dataKind) {
        switch (dataKind) {
            case BOOLEAN: return SQLConstants.DATA_TYPE_BOOLEAN;
            case NUMERIC: return OracleConstants.TYPE_NAME_NUMERIC;
            case DATETIME: return OracleConstants.TYPE_NAME_TIMESTAMP;
            case BINARY:
            case CONTENT:
                return OracleConstants.TYPE_NAME_BLOB;
            case ROWID: return OracleConstants.TYPE_NAME_ROWID;
            default: return OracleConstants.TYPE_NAME_VARCHAR2;
        }
    }

    @Nullable
    @Override
    public DBDPseudoAttribute[] getPseudoAttributes() throws DBException {
        return DBDPseudoAttribute.EMPTY_ARRAY;
    }

    @NotNull
    @Override
    public DBDPseudoAttribute[] getAllPseudoAttributes(@NotNull DBRProgressMonitor monitor) throws DBException {
        return KNOWN_GLOBAL_PSEUDO_ATTRS;
    }

    public boolean supportsUserEdit() {
        return false;
    }

    public boolean supportsSchedulerJobEdit() {
        return false;
    }
}
