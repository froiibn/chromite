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
package com.seizia.chromite.ext.h2.model;

import org.jkiss.code.NotNull;
import org.jkiss.code.Nullable;
import org.jkiss.dbeaver.DBException;
import org.osgi.framework.Version;
import com.seizia.chromite.Log;
import com.seizia.chromite.ext.generic.model.GenericDataSource;
import com.seizia.chromite.ext.generic.model.GenericExecutionContext;
import com.seizia.chromite.ext.h2.util.H2InitScriptValidator;
import com.seizia.chromite.model.DBPDataKind;
import com.seizia.chromite.model.DBPDataSource;
import com.seizia.chromite.model.DBPDataSourceContainer;
import com.seizia.chromite.model.connection.DBPConnectionConfiguration;
import com.seizia.chromite.model.exec.DBCException;
import com.seizia.chromite.model.exec.DBCExecutionPurpose;
import com.seizia.chromite.model.exec.jdbc.JDBCFactory;
import com.seizia.chromite.model.exec.jdbc.JDBCObjectSupplier;
import com.seizia.chromite.model.exec.jdbc.JDBCPreparedStatement;
import com.seizia.chromite.model.exec.jdbc.JDBCSession;
import com.seizia.chromite.model.impl.jdbc.JDBCExecutionContext;
import com.seizia.chromite.model.impl.jdbc.JDBCRemoteInstance;
import com.seizia.chromite.model.impl.jdbc.exec.JDBCConnectionImpl;
import com.seizia.chromite.model.impl.jdbc.exec.JDBCFactoryDefault;
import com.seizia.chromite.model.runtime.DBRProgressMonitor;
import com.seizia.chromite.model.struct.DBSDataType;
import com.seizia.chromite.runtime.DBWorkbench;
import com.seizia.chromite.runtime.ui.UIServiceConnectionInit;
import com.seizia.chromite.utils.GeneralUtils;

import java.sql.PreparedStatement;
import java.sql.SQLException;
import java.util.List;
import java.util.Properties;
import java.util.function.Predicate;

/**
 * H2 datasource
 *
 * 변경 이력:
 * - 2026-12-28 Chromite: 글자 형식의 최대 길이를 알림 (작업 1088, docs/chromite/swing-data-transfer.md "최대 형식 길이")
 * - 2026-12-29 Chromite: H2 2.x가 형식 목록에 넣지 않는 DECIMAL, DEC, NUMBER를 수로 앎({@link #resolveDataKind}). 새 DECIMAL(12,2) 열이
 *   자릿수 없는 DECIMAL이 되어 소수를 말없이 잃었음 (작업 1151, docs/chromite/swing-data-transfer.md "H2의 DECIMAL")
 * - 2026-12-29 Chromite: 날짜와 시각을 java.time의 값으로 보내는 문장을 씀({@link H2PreparedStatementImpl}) (작업 1214,
 *   docs/chromite/bc-dates.md "H2")
 */
public class H2DataSource extends GenericDataSource {

    private static final Log log = Log.getLog(H2DataSource.class);

    public static final String H2_URL_PREFIX_TCP = "jdbc:h2:tcp:";
    public static final String H2_URL_PREFIX_SSL = "jdbc:h2:ssl:";
    public static final String H2_URL_PREFIX = "jdbc:h2:";
    public static final String H2_DB_FILE_EXTENSION = ".mv.db";

    // DataType.convertToValue knows java.time from this version of the driver
    private static final Version JAVA_TIME_DRIVER_VERSION = new Version(1, 4, 193);

    @Nullable
    private H2InitScriptValidator initScriptValidator;
    // No initial value here: the superclass constructor sends statements
    @Nullable
    private volatile Boolean javaTimeSupported;

    public H2DataSource(@NotNull DBRProgressMonitor monitor, @NotNull DBPDataSourceContainer container) throws DBException {
        super(monitor, container, new H2MetaModel(), new H2SQLDialect());
    }

    @Nullable
    @Override
    protected String getConnectionURL(@NotNull DBPConnectionConfiguration connectionInfo) throws DBException {
        String url = connectionInfo.getUrl();
        if (url == null || url.startsWith(H2_URL_PREFIX_TCP)) {
            return url;
        }
        if (url.startsWith(H2_URL_PREFIX)) {
            String filePath = url.substring(H2_URL_PREFIX.length());
            String params = null;
            int divPos = filePath.indexOf('?');
            if (divPos != -1) {
                params = filePath.substring(divPos);
                filePath = filePath.substring(0, divPos);
            }
            if (filePath.endsWith(H2_DB_FILE_EXTENSION)) {
                // Remove extension from database name
                url = H2_URL_PREFIX + filePath.substring(0, filePath.length() - H2_DB_FILE_EXTENSION.length());
                if (params != null) {
                    url += params;
                }
                return url;
            }
        }
        return super.getConnectionURL(connectionInfo);
    }

    @Override
    protected void validateConnectionParameters(
        @NotNull DBRProgressMonitor monitor,
        @Nullable String url,
        @NotNull Properties connectProps
    ) throws DBCException {
        var application = DBWorkbench.getPlatform().getApplication();
        Predicate<String> confirmation = script -> {
            if (application.isMultiuser()) {
                return false;
            }
            UIServiceConnectionInit service = DBWorkbench.getService(UIServiceConnectionInit.class);
            return service != null && service.confirmInitScript(getContainer(), url, script);
        };
        H2InitScriptValidator validator = getInitScriptValidator();
        validator.validate(url, connectProps, confirmation);
        validateBootstrapQueries(url, getContainer().getActualConnectionConfiguration().getBootstrap().getInitQueries().stream()
            .map(query -> GeneralUtils.replaceVariables(query, getContainer().getVariablesResolver(true)))
            .toList());
    }

    private void validateBootstrapQueries(@Nullable String url, @NotNull List<String> queries) throws DBCException {
        getInitScriptValidator().validateScripts(url, queries, scripts -> {
            if (DBWorkbench.getPlatform().getApplication().isMultiuser()) {
                return false;
            }
            UIServiceConnectionInit service = DBWorkbench.getService(UIServiceConnectionInit.class);
            return service != null && service.confirmInitScripts(getContainer(), url, scripts);
        });
    }

    @NotNull
    @Override
    protected JDBCExecutionContext createExecutionContext(@NotNull JDBCRemoteInstance instance, @NotNull String type) {
        return new GenericExecutionContext(instance, type) {
            @Override
            protected void validateBootstrapQueries(@NotNull List<String> queries) throws DBException {
                if (!queries.isEmpty()) {
                    String url = getConnectionURL(getContainer().getActualConnectionConfiguration());
                    H2DataSource.this.validateBootstrapQueries(url, queries);
                }
            }
        };
    }

    /**
     * H2 2.x names a column DECIMAL as it was declared, but its type list has NUMERIC only. A new column takes the kind of its
     * type from the list and is text otherwise, so it was written without its digits, and DECIMAL alone is DECIMAL(100000,0) there.
     */
    @NotNull
    @Override
    public DBPDataKind resolveDataKind(@NotNull String typeName, int valueType) {
        return H2SQLDialect.isDecimalName(typeName) ? DBPDataKind.NUMERIC : super.resolveDataKind(typeName, valueType);
    }

    @Override
    public Object getDataSourceFeature(String featureId) {
        if (DBPDataSource.FEATURE_MAX_STRING_LENGTH.equals(featureId)) {
            // As the server tells it: 1048576 up to 2.1.210, 1000000000 later, no limit in 1.x, which has the other name
            DBSDataType textType = getLocalDataType("CHARACTER VARYING"); //$NON-NLS-1$
            if (textType == null) {
                textType = getLocalDataType("VARCHAR"); //$NON-NLS-1$
            }
            return textType == null || textType.getMaxLength() <= 0 ? null : textType.getMaxLength();
        }
        return super.getDataSourceFeature(featureId);
    }

    @NotNull
    private synchronized H2InitScriptValidator getInitScriptValidator() {
        // generic datasource opens its first connection from the superclass constructor
        if (initScriptValidator == null) {
            initScriptValidator = new H2InitScriptValidator();
        }
        return initScriptValidator;
    }

    @NotNull
    @Override
    protected JDBCFactory createJdbcFactory() {
        return new JDBCFactoryDefault() {
            @Override
            public JDBCPreparedStatement createPreparedStatement(
                @NotNull JDBCSession session,
                @NotNull JDBCObjectSupplier<PreparedStatement> stmtSupplier,
                @Nullable String sql,
                boolean disableLogging
            ) throws SQLException {
                return new H2PreparedStatementImpl(session, stmtSupplier, sql, disableLogging);
            }
        };
    }

    /**
     * Whether the driver takes java.time values. An older one makes serialized Java objects of them, not dates.
     */
    public boolean isJavaTimeSupported(@NotNull JDBCSession session) {
        Boolean supported = javaTimeSupported;
        if (supported == null) {
            try {
                // 2.2.220 (2023-07-04)
                String version = session.getMetaData().getDriverVersion();
                supported = Version.parseVersion(version.split(" ")[0]).compareTo(JAVA_TIME_DRIVER_VERSION) >= 0; //$NON-NLS-1$
            } catch (SQLException | IllegalArgumentException e) {
                log.debug("Can't read the version of the H2 driver", e);
                supported = false;
            }
            javaTimeSupported = supported;
        }
        return supported;
    }

    @NotNull
    @Override
    protected JDBCConnectionImpl createConnection(
        @NotNull DBRProgressMonitor monitor,
        @NotNull JDBCExecutionContext context,
        @NotNull DBCExecutionPurpose purpose,
        @NotNull String taskTitle
    ) {
        String url = getContainer().getActualConnectionConfiguration().getUrl();
        if (url != null &&
            url.startsWith(H2_URL_PREFIX) &&
            !url.startsWith(H2_URL_PREFIX_TCP) &&
            !url.startsWith(H2_URL_PREFIX_SSL)
        ) {
            return new H2ConnectionImpl(context, monitor, purpose, taskTitle);
        }
        return super.createConnection(monitor, context, purpose, taskTitle);
    }
}
