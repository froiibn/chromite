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
package com.seizia.chromite.ext.mssql.model.generic;

import org.jkiss.code.NotNull;
import org.jkiss.code.Nullable;
import org.jkiss.dbeaver.DBException;
import com.seizia.chromite.Log;
import com.seizia.chromite.ModelPreferences;
import com.seizia.chromite.ext.generic.model.GenericDataSource;
import com.seizia.chromite.ext.mssql.SQLServerConstants;
import com.seizia.chromite.ext.mssql.SQLServerUtils;
import com.seizia.chromite.ext.mssql.model.SQLServerDialectMssql;
import com.seizia.chromite.ext.mssql.model.SQLServerDialectSybase;
import com.seizia.chromite.ext.mssql.model.ServerType;
import com.seizia.chromite.model.DBPDataKind;
import com.seizia.chromite.model.DBPDataSource;
import com.seizia.chromite.model.DBPDataSourceContainer;
import com.seizia.chromite.model.DBUtils;
import com.seizia.chromite.model.connection.DBPConnectionConfiguration;
import com.seizia.chromite.model.connection.DBPDriver;
import com.seizia.chromite.model.exec.DBCException;
import com.seizia.chromite.model.exec.DBCExecutionPurpose;
import com.seizia.chromite.model.exec.jdbc.JDBCPreparedStatement;
import com.seizia.chromite.model.exec.jdbc.JDBCResultSet;
import com.seizia.chromite.model.exec.jdbc.JDBCSession;
import com.seizia.chromite.model.impl.PropertyDescriptor;
import com.seizia.chromite.model.impl.jdbc.JDBCExecutionContext;
import com.seizia.chromite.model.impl.jdbc.JDBCUtils;
import com.seizia.chromite.model.impl.jdbc.exec.JDBCConnectionImpl;
import com.seizia.chromite.model.preferences.DBPPropertyDescriptor;
import com.seizia.chromite.model.runtime.DBRProgressMonitor;
import com.seizia.chromite.utils.GeneralUtils;
import org.jkiss.utils.CommonUtils;

import java.sql.SQLException;
import java.sql.Types;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;

/**
 * SQL Server (and Sybase) data source of the generic model.
 *
 * 변경 이력:
 * - 2026-12-20 Chromite: 서버의 시스템 형식 이름({@link #isSystemTypeName})을 한 번 읽어 둠. 열 형식이 그 밖의 이름이면 사용자 정의 형식이고,
 *   그 열만 형식의 스키마를 찾는다(결함 547, docs/chromite/model-fixes.md "일반 SQL Server 모델의 사용자 정의 형식 열")
 * - 2026-12-20 Chromite: JDBC 형식 번호 NCHAR(-15)의 데이터 종류를 문자열로 정함({@link #resolveDataKind}, 형식 목록과 같은
 *   {@link SQLServerGenericDataType#getDataKind(DBPDataKind, int)}). 알 수 없음(UNKNOWN)이라 열이 문자열 값으로 다뤄지지 않았다
 *   (결함 556, docs/chromite/model-fixes.md "일반 SQL Server 모델의 nchar 길이")
 * - 2026-12-20 Chromite: 세션을 {@link SQLServerGenericConnectionImpl}로 만듦({@link #createConnection}). 드라이버의 메타데이터 호출이 연결의 DB를
 *   바꾸고 되돌리는 사이에 다른 작업의 호출이 끼어 15250·586이 났다(결함 615, docs/chromite/model-fixes.md "일반 SQL Server 모델의 동시 메타데이터
 *   읽기")
 * - 2026-12-21 Chromite: 서버에 알리는 앱 이름(64자)을 두 반쪽 문자(UTF-16 서로게이트 쌍) 사이에서 자르지 않음(결함 658, docs/chromite/model-fixes.md "다른 번들의 글 자르기와 두 반쪽 문자")
 */
public class SQLServerGenericDataSource extends GenericDataSource {

    private static final Log log = Log.getLog(SQLServerGenericDataSource.class);

    private static final String PROP_ENCRYPT_PASS = "ENCRYPT_PASSWORD";
    private boolean hasMetaDataProcedureView = false;
    // System type names of the server (sys.types), read when a column needs them: SQL Server refuses a user type of such a name
    private volatile Set<String> systemTypeNames;

    public SQLServerGenericDataSource(DBRProgressMonitor monitor, DBPDataSourceContainer container)
        throws DBException
    {
        this(
            monitor,
            container,
            new SQLServerMetaModel(SQLServerUtils.isDriverSqlServer(container.getDriver()))
        );
    }

    public SQLServerGenericDataSource(DBRProgressMonitor monitor, DBPDataSourceContainer container, SQLServerMetaModel metaModel)
        throws DBException
    {
        super(monitor, container, metaModel,
            metaModel.getServerType() == ServerType.SQL_SERVER ? new SQLServerDialectMssql() : new SQLServerDialectSybase());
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
            // App name
            connectionsProps.put(
                SQLServerUtils.isDriverJtds(driver) ? SQLServerConstants.APPNAME_CLIENT_PROPERTY : SQLServerConstants.APPLICATION_NAME_CLIENT_PROPERTY,
                GeneralUtils.truncateText(DBUtils.getClientApplicationName(getContainer(), context, purpose), 64));
        }
        if (CommonUtils.toBoolean(connectionInfo.getProviderProperty(SQLServerConstants.PROP_ENCRYPT_PASSWORD))) {
            try {
                DBPPropertyDescriptor[] properties = driver.getDataSourceProvider()
                    .getConnectionProperties(monitor, driver, container, connectionInfo);
                for (DBPPropertyDescriptor descriptor : properties) {
                    if (descriptor.getId().equals(PROP_ENCRYPT_PASS) && descriptor instanceof PropertyDescriptor) {
                        connectionInfo.setProperty(PROP_ENCRYPT_PASS, "true"); // To apply changes
                        context.getDataSource().getContainer().getConnectionConfiguration().setProperty(PROP_ENCRYPT_PASS, "true"); // To see changes in the Driver Properties tab
                        break;
                    }
                }
            } catch (DBException e) {
                log.error("Can't read driver properties", e);
            }
        }
        return connectionsProps;
    }

    @NotNull
    @Override
    protected JDBCConnectionImpl createConnection(
        @NotNull DBRProgressMonitor monitor,
        @NotNull JDBCExecutionContext context,
        @NotNull DBCExecutionPurpose purpose,
        @NotNull String taskTitle
    ) {
        return new SQLServerGenericConnectionImpl(context, monitor, purpose, taskTitle);
    }

    @Override
    public Object getDataSourceFeature(String featureId) {
        switch (featureId) {
            case DBPDataSource.FEATURE_LIMIT_AFFECTS_DML:
                return true;
            case DBPDataSource.FEATURE_MAX_STRING_LENGTH:
                return 8000;
        }
        return super.getDataSourceFeature(featureId);
    }

    @NotNull
    @Override
    public DBPDataKind resolveDataKind(@NotNull String typeName, int valueType) {
        if (valueType == Types.VARCHAR) {
            // Workaround for jTDS driver (#3555)
            switch (typeName) {
                case SQLServerConstants.TYPE_DATETIME:
                case SQLServerConstants.TYPE_DATETIME2:
                case SQLServerConstants.TYPE_SMALLDATETIME:
                    return DBPDataKind.DATETIME;
                case SQLServerConstants.TYPE_DATETIMEOFFSET:
                    return DBPDataKind.DATETIME;
            }
        }
        // nchar and an alias type on it (not in the driver's type list) as the types of the list
        return SQLServerGenericDataType.getDataKind(super.resolveDataKind(typeName, valueType), valueType);
    }

    //////////////////////////////////////////////////////////
    // Databases

    @Override
    protected boolean isPopulateClientAppName() {
        return false;
    }

    @Override
    public void initialize(@NotNull DBRProgressMonitor monitor) throws DBException {
        super.initialize(monitor);
        try (JDBCSession session = DBUtils.openMetaSession(monitor, this, "Read server information")) {
            JDBCUtils.executeStatement(session, "SELECT TOP 1 1 FROM SYS.SYSPROCEDURE WHERE 1 <> 1");
            hasMetaDataProcedureView = true;
        } catch (SQLException e) {
            hasMetaDataProcedureView = false;
        }
    }

    /**
     * Is meta info SYS.SYSPROCEDURE available for the data source
     */
    public boolean hasMetaDataProcedureView() {
        return hasMetaDataProcedureView;
    }

    /**
     * True for a type name of the server's own types. Any other column type is a user-defined type: JDBC column metadata
     * names it without its schema, so the column's type schema is read for it alone (SQL Server 2005 and later).
     */
    boolean isSystemTypeName(@NotNull JDBCSession session, @NotNull String typeName) throws SQLException {
        Set<String> names = systemTypeNames;
        if (names == null) {
            names = new HashSet<>();
            try (JDBCPreparedStatement dbStat = session.prepareStatement(
                "SELECT name FROM " + SQLServerConstants.SQL_SERVER_SYSTEM_SCHEMA + ".types WHERE is_user_defined = 0");
                 JDBCResultSet dbResult = dbStat.executeQuery()) {
                while (dbResult.next()) {
                    names.add(dbResult.getString(1));
                }
            }
            systemTypeNames = names;
        }
        return names.contains(typeName);
    }

}
