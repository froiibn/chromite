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
package com.seizia.chromite.ext.mssql;

import org.jkiss.code.NotNull;
import org.jkiss.dbeaver.DBException;
import com.seizia.chromite.ext.mssql.model.SQLServerAuthentication;
import com.seizia.chromite.ext.mssql.model.SQLServerDataSource;
import com.seizia.chromite.ext.mssql.model.plan.SQLServerQueryPlanner;
import com.seizia.chromite.model.DBPDataSourceContainer;
import com.seizia.chromite.model.connection.DBPAuthModelDescriptor;
import com.seizia.chromite.model.connection.DBPConnectionConfiguration;
import com.seizia.chromite.model.connection.DBPDriver;
import com.seizia.chromite.model.connection.DBPDriverConfigurationType;
import com.seizia.chromite.model.impl.auth.AuthModelDatabaseNative;
import com.seizia.chromite.model.impl.jdbc.JDBCDataSourceProvider;
import com.seizia.chromite.model.runtime.DBRProgressMonitor;
import com.seizia.chromite.model.sql.exec.SQLActualPlanSupport;
import com.seizia.chromite.runtime.DBWorkbench;
import org.jkiss.utils.CommonUtils;

/**
 * SQL Server data source provider.
 *
 * 변경 이력:
 * - 2026-11-12 연결 전에 실제 계획 여부를 답함({@link SQLActualPlanSupport}, 데이터 소스 어댑터와 같은
 *   {@link SQLServerQueryPlanner#isSupported}): 실제 계획이 없는 드라이버는 Actual Plan 토글이 처음부터 꺼짐(앱 변경 #70)
 * - 2026-12-28 Chromite: {@link #isActualPlanSupported}: 연결한 뒤에는 Babelfish인지 서버의 답으로 (작업 954, docs/chromite/sqlserver-server-kind.md)
 */
public class SQLServerDataSourceProvider extends JDBCDataSourceProvider<SQLServerDataSource> implements SQLActualPlanSupport {

    public SQLServerDataSourceProvider() {
        super(SQLServerDataSource.class);
    }

    public SQLServerDataSourceProvider(@NotNull Class<? extends SQLServerDataSource> dsClass) {
        super(dsClass);
    }

    @Override
    public long getFeatures() {
        return FEATURE_CATALOGS | FEATURE_SCHEMAS;
    }

    @Override
    public boolean isActualPlanSupported(@NotNull DBPDataSourceContainer container) {
        return SQLServerQueryPlanner.isSupported(container.getDriver()) && !SQLServerUtils.isBabelfish(container.getDataSource());
    }

    @NotNull
    @Override
    public String getConnectionURL(@NotNull DBPDriver driver, @NotNull DBPConnectionConfiguration connectionInfo) throws DBException {
        if (connectionInfo.getConfigurationType() == DBPDriverConfigurationType.URL) {
            return connectionInfo.getUrl();
        }
        
        StringBuilder url = new StringBuilder();
        boolean isJtds = SQLServerUtils.isDriverJtds(driver);
        boolean isSqlServer = SQLServerUtils.isDriverSqlServer(driver);
        boolean isDriverAzure = isSqlServer && SQLServerUtils.isDriverAzure(driver);

        if (isSqlServer) {
            // SQL Server
            if (isJtds) {
                url.append("jdbc:jtds:sqlserver://");
                url.append(connectionInfo.getHostName());
                if (!CommonUtils.isEmpty(connectionInfo.getHostPort()) && !connectionInfo.getHostPort().equals(driver.getDefaultPort())) {
                    url.append(":").append(connectionInfo.getHostPort());
                }
            } else {
                url.append("jdbc:sqlserver://");
                url.append(";serverName=").append(connectionInfo.getHostName());
                if (!CommonUtils.isEmpty(connectionInfo.getHostPort()) && !connectionInfo.getHostPort().equals(driver.getDefaultPort())) {
                    url.append(";port=").append(connectionInfo.getHostPort());
                }
            }
            if (isJtds) {
                if (!CommonUtils.isEmpty(connectionInfo.getDatabaseName())) {
                    url.append("/").append(connectionInfo.getDatabaseName());
                }
            } else {
                url.append(";");
                if (!CommonUtils.isEmpty(connectionInfo.getDatabaseName())) {
                    url.append("databaseName=").append(connectionInfo.getDatabaseName());
                }

                if (isDriverAzure) {
                    url.append(";encrypt=true"); // ;hostNameInCertificate=*.database.windows.net
                }
            }
/*
            if ("TRUE".equalsIgnoreCase(connectionInfo.getProviderProperty(SQLServerConstants.PROP_CONNECTION_WINDOWS_AUTH))) {
                url.append(";integratedSecurity=true");
            }
*/
        } else {
            // Sybase
            if (isJtds) {
                url.append("jdbc:jtds:sybase://");
                url.append(connectionInfo.getHostName());
                if (!CommonUtils.isEmpty(connectionInfo.getHostPort())) {
                    url.append(":").append(connectionInfo.getHostPort());
                }
                if (!CommonUtils.isEmpty(connectionInfo.getDatabaseName())) {
                    url.append("/").append(connectionInfo.getDatabaseName());
                }
            } else {
                url.append("jdbc:sybase:Tds:");
                url.append(connectionInfo.getHostName());
                if (!CommonUtils.isEmpty(connectionInfo.getHostPort())) {
                    url.append(":").append(connectionInfo.getHostPort());
                }
                if (!CommonUtils.isEmpty(connectionInfo.getDatabaseName())) {
                    url.append("?ServiceName=").append(connectionInfo.getDatabaseName());
                }
            }
        }

        return url.toString();
    }

    @NotNull
    @Override
    public SQLServerDataSource openDataSource(
            @NotNull DBRProgressMonitor monitor,
            @NotNull DBPDataSourceContainer container)
            throws DBException
    {
        return new SQLServerDataSource(monitor, container);
    }

    @NotNull
    @Override
    public DBPAuthModelDescriptor detectConnectionAuthModel(@NotNull DBPDriver driver, @NotNull DBPConnectionConfiguration connectionInfo) {
        if (driver.getProviderDescriptor().matchesId(SQLServerConstants.PROVIDER_SQL_SERVER) &&
            (CommonUtils.isEmpty(connectionInfo.getAuthModelId()) ||
            connectionInfo.getAuthModelId().equals(AuthModelDatabaseNative.ID)))
        {
            // Convert legacy config to auth model
            SQLServerAuthentication authSchema = SQLServerUtils.detectAuthSchema(connectionInfo);
            String amId = authSchema.getReplacedByAuthModelId();
            DBPAuthModelDescriptor authModel = DBWorkbench.getPlatform().getDataSourceProviderRegistry().getAuthModel(amId);
            if (authModel != null) {
                return authModel;
            }
            log.error("Replacement auth model " + amId + " not found");
        }
        return super.detectConnectionAuthModel(driver, connectionInfo);
    }

}
