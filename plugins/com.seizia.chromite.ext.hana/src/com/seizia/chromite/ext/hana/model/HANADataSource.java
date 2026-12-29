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
package com.seizia.chromite.ext.hana.model;

import com.seizia.chromite.ext.hana.internal.HANAMessages;
import org.jkiss.code.NotNull;
import org.jkiss.code.Nullable;
import org.jkiss.dbeaver.DBException;
import com.seizia.chromite.Log;
import com.seizia.chromite.ModelPreferences;
import com.seizia.chromite.ext.generic.model.GenericDataSource;
import com.seizia.chromite.ext.generic.model.meta.GenericMetaModel;
import com.seizia.chromite.ext.hana.model.plan.HANAPlanAnalyser;
import com.seizia.chromite.model.DBPDataKind;
import com.seizia.chromite.model.DBPDataSourceContainer;
import com.seizia.chromite.model.DBPDataSourceInfo;
import com.seizia.chromite.model.DBUtils;
import com.seizia.chromite.model.access.DBAPasswordChangeInfo;
import com.seizia.chromite.model.access.DBAuthUtils;
import com.seizia.chromite.model.access.DBAUserPasswordManager;
import com.seizia.chromite.model.connection.DBPConnectionConfiguration;
import com.seizia.chromite.model.connection.DBPDriver;
import com.seizia.chromite.model.exec.DBCException;
import com.seizia.chromite.model.exec.DBCConnectException;
import com.seizia.chromite.model.exec.DBCSession;
import com.seizia.chromite.model.exec.jdbc.JDBCDatabaseMetaData;
import com.seizia.chromite.model.exec.jdbc.JDBCPreparedStatement;
import com.seizia.chromite.model.exec.jdbc.JDBCStatement;
import com.seizia.chromite.model.exec.jdbc.JDBCResultSet;
import com.seizia.chromite.model.exec.jdbc.JDBCSession;
import com.seizia.chromite.model.exec.plan.DBCPlan;
import com.seizia.chromite.model.exec.plan.DBCPlanStyle;
import com.seizia.chromite.model.exec.plan.DBCQueryPlanner;
import com.seizia.chromite.model.exec.plan.DBCQueryPlannerConfiguration;
import com.seizia.chromite.model.impl.jdbc.JDBCExecutionContext;
import com.seizia.chromite.model.impl.jdbc.JDBCUtils;
import com.seizia.chromite.model.runtime.DBRProgressMonitor;
import com.seizia.chromite.model.struct.DBSStructureAssistant;
import com.seizia.chromite.runtime.DBWorkbench;
import org.eclipse.osgi.util.NLS;

import java.sql.Connection;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.SQLWarning;
import java.sql.Statement;
import java.util.HashMap;
import java.util.Map;

/**
 * SAP HANA data source.
 *
 * 설계: 만료된 암호를 바꿀 때 새 암호는 {@link HANAUserPasswordManager#quotePassword}로 넣는다(암호 바꾸기 명령과 같은 따옴표 처리).
 *
 * 변경 이력:
 * - 2026-11-08 만료된 암호 바꾸기의 새 암호를 식별자가 아니라 암호로 따옴표 처리 (docs/chromite/password-handling.md)
 * - 2026-12-27 {@link #openConnection}: 돌려주지 않는 연결은 언제나 닫음. 라이선스를 바꾼 뒤 다시 열 때와 확인 중의 예외에서 서버에 세션이 남았다
 *   (작업 793, docs/chromite/connection-lifecycle.md "열다가 실패한 연결")
 * - 2026-12-30 Chromite: 만료된 암호를 바꾸는 문장의 사용자 이름을 필요하면 따옴표로 쌈 (작업 1344, docs/chromite/quoted-names.md)
 */
public class HANADataSource extends GenericDataSource implements DBCQueryPlanner {

    private static final Log log = Log.getLog(HANADataSource.class);

    private HashMap<String, String> sysViewColumnUnits; 
    private boolean isPasswordExpireWarningShown;

    public HANADataSource(DBRProgressMonitor monitor, DBPDataSourceContainer container, GenericMetaModel metaModel)
        throws DBException
    {
        super(monitor, container, metaModel, new HANASQLDialect());
    }

    @NotNull
    @Override
    protected DBPDataSourceInfo createDataSourceInfo(@NotNull DBRProgressMonitor monitor, @NotNull JDBCDatabaseMetaData metaData) {
        final HANADataSourceInfo info = new HANADataSourceInfo(metaData);
        return info;
    }

    
    @NotNull
    @Override
    public DBPDataKind resolveDataKind(@NotNull String typeName, int valueType) {
        if (HANAConstants.DATA_TYPE_NAME_HALF_VECTOR.equalsIgnoreCase(typeName) ||
            HANAConstants.DATA_TYPE_NAME_REAL_VECTOR.equalsIgnoreCase(typeName)) {
            return DBPDataKind.ARRAY;
        }
        return super.resolveDataKind(typeName, valueType);
    }

    /*
     * search
     */
    @Override
    public <T> T getAdapter(@NotNull Class<T> adapter) {
        if (adapter == DBSStructureAssistant.class) {
            return adapter.cast(new HANAStructureAssistant(this));
        } else if (adapter == DBAUserPasswordManager.class) {
            return adapter.cast(new HANAUserPasswordManager(this));
        }
        return super.getAdapter(adapter);
    }

    /*
     * explain
     */
    @NotNull
    @Override
    public DBCPlan planQueryExecution(@NotNull DBCSession session, @NotNull String query, @NotNull DBCQueryPlannerConfiguration configuration)
    throws DBCException {
        HANAPlanAnalyser plan = new HANAPlanAnalyser(this, query);
        plan.explain(session);
        return plan;
    }

    @NotNull
    @Override
    public DBCPlanStyle getPlanStyle() {
        return DBCPlanStyle.PLAN;
    }

    /*
     * application
     */
    @Override
    protected boolean isPopulateClientAppName() { 
        return false; // basically true, but different property name 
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
        Map<String, String> props = new HashMap<>();
        if (!getContainer().getPreferenceStore().getBoolean(ModelPreferences.META_CLIENT_NAME_DISABLE)) {
            String appName = DBUtils.getClientApplicationName(getContainer(), context, purpose);
            props.put(HANAConstants.CONN_PROP_APPLICATION_NAME, appName);
        }
        if (getContainer().isConnectionReadOnly()) {
            props.put(HANAConstants.CONN_PROP_READONLY, "TRUE");
        }
        // Represent geometries as EWKB (instead of as WKB) so that we can extract the SRID
        props.put(HANAConstants.CONN_PROP_SPATIAL_OUTPUT_REPRESENTATION, HANAConstants.CONN_VALUE_SPATIAL_OUTPUT_REPRESENTATION);
        // Represent empty points using NaN-coordinates
        props.put(HANAConstants.CONN_PROP_SPATIAL_WKB_EMPTY_POINT_REPRESENTATION, HANAConstants.CONN_VALUE_SPATIAL_WKB_EMPTY_POINT_REPRESENTATION);
        return props;
    }

    @NotNull
    @Override
    public ErrorType discoverErrorType(@NotNull Throwable error) {
        if (JDBCUtils.matchesSQLException(
            error,
            exception -> exception.getErrorCode() == HANAConstants.ERR_SQL_ALTER_PASSWORD_NEEDED
        )) {
            return ErrorType.PASSWORD_EXPIRED;
        }
        return super.discoverErrorType(error);
    }

    @Override
    protected Connection openConnection(@NotNull DBRProgressMonitor monitor, @Nullable JDBCExecutionContext context,
                                        @NotNull String purpose) throws DBCException {
        Connection connection = super.openConnection(monitor, context, purpose);
        Connection usedConnection = null;
        try {
            usedConnection = checkPasswordAndLicense(monitor, context, purpose, connection);
            return usedConnection;
        } finally {
            if (usedConnection != connection) {
                // Failed, or another one was opened after the password or the license was changed
                closeConnection(connection, purpose, false);
            }
        }
    }

    /**
     * @return the given connection, or a new one opened after the user changed the expired password or the license
     */
    @NotNull
    private Connection checkPasswordAndLicense(
        @NotNull DBRProgressMonitor monitor,
        @Nullable JDBCExecutionContext context,
        @NotNull String purpose,
        @NotNull Connection connection
    ) throws DBCException {
        try (Statement statement = connection.createStatement()) {
            statement.execute("SELECT * FROM SYS.M_MONITOR_COLUMNS");
        } catch (SQLException e) {
            if (e.getErrorCode() == HANAConstants.ERR_SQL_ALTER_PASSWORD_NEEDED) {
                if (changeExpiredPassword(monitor, context, purpose)) {
                    return openConnection(monitor, context, purpose);
                }
                throw new DBCConnectException("Password has expired", e, this);
            } else if (e.getErrorCode() == HANAConstants.ERR_SQL_ALTER_LICENSE_NEEDED) {
                if (changeLicense(monitor, context, purpose)) {
                    return openConnection(monitor, context, purpose);
                }
            } else {
                log.debug("password expired check failed ", e);
            }
        }

        try {
            for (SQLWarning warning = connection.getWarnings(); warning != null; warning = warning.getNextWarning()) {
                if (warning.getErrorCode() == HANAConstants.WRN_SQL_NEARLY_EXPIRED_PASSWORD && !isPasswordExpireWarningShown) {
                    isPasswordExpireWarningShown = true;
                    DBWorkbench.getPlatformUI().showWarningMessageBox("Warning", warning.getMessage());
                }
            }
        } catch (SQLException e) {
            log.debug("password expire check failed", e);
        }
        return connection;
    }    

    private boolean changeExpiredPassword(DBRProgressMonitor monitor, JDBCExecutionContext context, String purpose) throws DBCException {
        DBPConnectionConfiguration connectionInfo = getContainer().getActualConnectionConfiguration();
        DBAPasswordChangeInfo passwordInfo = DBAuthUtils.getPendingPasswordChange(connectionInfo);
        boolean interactive = passwordInfo == null;
        if (interactive) {
            if (DBWorkbench.getPlatform().getApplication().isHeadlessMode()) {
                return false;
            }
            passwordInfo = DBWorkbench.getPlatformUI().promptUserPasswordChange(
                HANAMessages.dialog_user_expired_password_change_label,
                connectionInfo.getUserName(),
                connectionInfo.getUserPassword(),
                false,
                false
            );
        }
        if (passwordInfo == null) {
            return false;
        }
        try {
            if (passwordInfo.getNewPassword() == null) {
                throw new DBException(HANAMessages.dialog_user_expired_password_empty_input);
            }
            try (Connection connection = super.openConnection(monitor, context, purpose);
                 Statement statement = connection.createStatement()) {
                statement.execute("ALTER USER " + HANAUserPasswordManager.quoteUserName(this, passwordInfo.getUserName()) + " PASSWORD " + HANAUserPasswordManager.quotePassword(passwordInfo.getNewPassword()));
            }
            
            connectionInfo.setUserPassword(passwordInfo.getNewPassword());
            getContainer().getConnectionConfiguration().setUserPassword(passwordInfo.getNewPassword());
            DBAuthUtils.clearPendingPasswordChange(connectionInfo);
            if (interactive) {
                getContainer().persistConfiguration();
            }
        } catch (Exception e) {
            if (!interactive) {
                throw new DBCException("Error changing expired password", e);
            }
            DBWorkbench.getPlatformUI().showError(HANAMessages.dialog_user_expired_password_error_title, HANAMessages.dialog_user_expired_password_error_message, e);
            return false;
        }
        return true;
    }

    private boolean changeLicense(DBRProgressMonitor monitor, JDBCExecutionContext context, String purpose) {
        String hardwareKey="???????????", systemID="???", databaseName=null;
        try (Connection connection = super.openConnection(monitor, context, purpose)) {
            try (Statement statement = connection.createStatement()) {
                statement.execute("SELECT HARDWARE_KEY, SYSTEM_ID FROM SYS.M_LICENSE");
                ResultSet resultSet = statement.getResultSet();
                if (resultSet.next()) {
                    hardwareKey = resultSet.getString(1);
                    systemID = resultSet.getString(2);
                } else {
                    throw new DBException("Cannot determine hardware key and system ID");
                }
                statement.execute("SELECT DATABASE_NAME FROM SYS.M_DATABASE");
                resultSet = statement.getResultSet();
                if (resultSet.next()) {
                    databaseName = resultSet.getString(1);
                } else {
                    throw new DBException("Cannot determine database name");
                }
            }
        } catch (Exception e) {
            DBWorkbench.getPlatformUI().showError(HANAMessages.dialog_invalid_license_error_title, HANAMessages.dialog_invalid_license_error_message, e);
            return false;
        }
        StringBuilder label = new StringBuilder(NLS.bind(HANAMessages.dialog_invalid_license_input_label, systemID, hardwareKey));
        if ("SYSTEMDB".equals(databaseName)) {
            label.append(NLS.bind(HANAMessages.dialog_invalid_license_input_label_systemdb));
        } else {
            label.append(NLS.bind(HANAMessages.dialog_invalid_license_input_label_tenantdb));
        }
        DBPConnectionConfiguration connectionInfo = getContainer().getActualConnectionConfiguration();
        String newLicense = DBWorkbench.getPlatformUI().promptText(
                NLS.bind(HANAMessages.dialog_invalid_license_input_title, getContainer().getName()),
                label.toString(),
                "----- Begin SAP License -----\n...");
        if (newLicense == null) {
            return false;
        }
        try {
            if (newLicense.length() < 1) {
                throw new DBException(HANAMessages.dialog_invalid_license_empty_input);
            }
            try (Connection connection = super.openConnection(monitor, context, purpose)) {
                try (Statement statement = connection.createStatement()) {
                    // force remove old licenses which can interfere with new
                    statement.execute("UNSET SYSTEM LICENSE ALL");
                    statement.execute("SET SYSTEM LICENSE '" + newLicense + "'");
                }
            }
        } catch (Exception e) {
            DBWorkbench.getPlatformUI().showError(HANAMessages.dialog_invalid_license_error_title, HANAMessages.dialog_invalid_license_error_message, e);
            return false;
        }
        return true;
    }

    /*
     * column unit for views in SYS schema
     */
    public void initializeSysViewColumnUnits(@NotNull DBRProgressMonitor monitor) throws DBException {
        if (sysViewColumnUnits != null)
            return;
        sysViewColumnUnits = new HashMap<String, String>();
        String stmt = "SELECT VIEW_NAME||'.'||VIEW_COLUMN_NAME, UNIT FROM SYS.M_MONITOR_COLUMNS WHERE UNIT IS NOT NULL";
        try (JDBCSession session = DBUtils.openMetaSession(monitor, this, "Read generic metadata")) {
            try {
                try (JDBCPreparedStatement dbStat = session.prepareStatement(stmt)) {
                    try (JDBCResultSet resultSet = dbStat.executeQuery()) {
                        while(resultSet.next()) {
                            sysViewColumnUnits.put(resultSet.getString(1), resultSet.getString(2));
                        }
                    }
                }
            } catch (SQLException e) {
                log.debug("Error getting SYS column units: " + e.getMessage());
            }
        }
    }
    
    String getSysViewColumnUnit(String objectName, String columnName)
    {
        return sysViewColumnUnits.get(objectName+"."+columnName);
    }
}
