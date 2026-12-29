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
package com.seizia.chromite.ext.vertica.model;

import org.eclipse.osgi.util.NLS;
import org.jkiss.code.NotNull;
import org.jkiss.code.Nullable;
import org.jkiss.dbeaver.DBException;
import com.seizia.chromite.DBDatabaseException;
import com.seizia.chromite.Log;
import com.seizia.chromite.ext.generic.model.GenericDataSource;
import com.seizia.chromite.ext.generic.model.meta.GenericMetaModel;
import com.seizia.chromite.ext.vertica.VerticaConstants;
import com.seizia.chromite.ext.vertica.VerticaSSLUtils;
import com.seizia.chromite.ext.vertica.internal.VerticaMessages;
import com.seizia.chromite.model.DBPDataKind;
import com.seizia.chromite.model.DBPDataSourceContainer;
import com.seizia.chromite.model.DBUtils;
import com.seizia.chromite.model.access.DBAUserPasswordManager;
import com.seizia.chromite.model.access.DBAuthUtils;
import com.seizia.chromite.model.connection.DBPConnectionConfiguration;
import com.seizia.chromite.model.exec.DBCException;
import com.seizia.chromite.model.exec.DBExecUtils;
import com.seizia.chromite.model.exec.jdbc.JDBCPreparedStatement;
import com.seizia.chromite.model.exec.jdbc.JDBCResultSet;
import com.seizia.chromite.model.exec.jdbc.JDBCSession;
import com.seizia.chromite.model.exec.jdbc.JDBCStatement;
import com.seizia.chromite.model.impl.auth.AuthModelDatabaseNative;
import com.seizia.chromite.model.impl.jdbc.JDBCExecutionContext;
import com.seizia.chromite.model.impl.jdbc.cache.JDBCObjectCache;
import com.seizia.chromite.model.meta.Association;
import com.seizia.chromite.model.runtime.DBRProgressMonitor;
import com.seizia.chromite.model.struct.DBSStructureAssistant;
import com.seizia.chromite.runtime.DBWorkbench;
import org.jkiss.utils.CommonUtils;

import java.io.File;
import java.io.IOException;
import java.nio.file.Path;
import java.security.GeneralSecurityException;
import java.sql.Connection;
import java.sql.SQLException;
import java.sql.SQLWarning;
import java.util.Collection;
import java.util.Locale;
import java.util.Properties;

/**
 * VerticaDataSource
 *
 * 변경 이력:
 * - 2026-12-29 Chromite: a lost connection or a cancel is no answer to {@link #isChildCommentColumnAvailable} (task 1211,
 *   docs/chromite/unread-table-parts.md "설명을 읽지 못하면").
 */
public class VerticaDataSource extends GenericDataSource {

    private static final Log log = Log.getLog(VerticaDataSource.class);

    private static final String VERTICA_GENERAL_WARNING_CODE = "01000";
    private static final String VERTICA_EXPIRED_PASSWORD_CODE = "100069";
    private Boolean childObjectColumnAvailable;
    private boolean isPasswordExpireWarningShown;
    private boolean isPasswordChangingDialogShown;

    private NodeCache nodeCache = new NodeCache();

    public VerticaDataSource(DBRProgressMonitor monitor, DBPDataSourceContainer container, GenericMetaModel metaModel)
        throws DBException
    {
        super(monitor, container, metaModel, new VerticaSQLDialect());
    }

    @Override
    protected boolean isPopulateClientAppName() {
        return false;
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
        // Java 25 treats File("") as the current directory. Vertica then tries to read the absent default keystore
        // from an empty filename (#41625). Supply an actual empty store without changing JVM-wide SSL settings.
        if (new File("").exists()) {
            try {
                if (VerticaSSLUtils.needsEmptyKeyStore(
                    properties, getConnectionURL(connectionInfo), System.getProperty(VerticaConstants.PROP_SYSTEM_KEYSTORE)
                )) {
                    Path tempFolder = DBWorkbench.getPlatform().getTempFolder(monitor, "vertica");
                    properties.setProperty(VerticaConstants.PROP_KEYSTORE_PATH, VerticaSSLUtils.getEmptyKeyStore(tempFolder).toString());
                    properties.setProperty(VerticaConstants.PROP_KEYSTORE_PASSWORD, VerticaSSLUtils.EMPTY_KEYSTORE_PASSWORD);
                }
            } catch (DBException | IOException | GeneralSecurityException e) {
                throw new DBCException("Error preparing the Vertica TLS keystore", e);
            }
        }
        return properties;
    }

    @Override
    public boolean isOmitCatalog() {
        return true;
    }

    @NotNull
    public DBPDataKind resolveDataKind(@NotNull String typeName, int valueType)
    {
        int divPos = typeName.indexOf('(');
        if (divPos != -1) {
            typeName = typeName.substring(0, divPos);
        }
        typeName = typeName.trim().toLowerCase(Locale.ENGLISH);
        switch (typeName) {
            case "binary":
            case "varbinary":
            case "long varbinary":
            case "bytea":
            case "raw":
                return DBPDataKind.BINARY;

            case "boolean":
                return DBPDataKind.BOOLEAN;

            case "char":
            case "varchar":
            case "long varchar":
                return DBPDataKind.STRING;

            case "date":
            case "datetime":
            case "smalldatetime":
            case "time":
            case "time with timezone":
            case "timetz":
            case "timestamp": case "timestamptz":
            case "timestamp with timezone":
            case "interval":
            case "interval day":
                return DBPDataKind.DATETIME;

            case "double precision":
            case "float":
            case "float8":
            case "real":

            case "integer":
            case "int":
            case "bigint":
            case "int8":
            case "smallint":
            case "tinyint":
            case "decimal":
            case "numeric":
            case "number":
            case "money":
                return DBPDataKind.NUMERIC;

            default:
                return DBPDataKind.OBJECT;
        }
    }

    @Override
    protected Connection openConnection(
        @NotNull DBRProgressMonitor monitor,
        @Nullable JDBCExecutionContext context,
        @NotNull String purpose
    ) throws DBCException {
        Connection connection = super.openConnection(monitor, context, purpose);
        try {
            for (SQLWarning warning = connection.getWarnings();
                 warning != null && !isPasswordExpireWarningShown;
                 warning = warning.getNextWarning()
            ) {
                if (checkForPasswordWillExpireWarning(warning)) {
                    isPasswordExpireWarningShown = true;
                }
            }
        } catch (SQLException e) {
            log.debug("Can't get connection warnings", e);
        }
        return connection;
    }

    @Override
    protected void initializeRemoteInstance(@NotNull DBRProgressMonitor monitor) throws DBException {
        super.initializeRemoteInstance(monitor);
        if (isPasswordExpireWarningShown && !isPasswordChangingDialogShown &&
            AuthModelDatabaseNative.ID.equals(getContainer().getActualConnectionConfiguration().getAuthModelId())
        ) {
            DBAUserPasswordManager manager = getAdapter(DBAUserPasswordManager.class);
            if (manager != null &&
                DBWorkbench.getPlatformUI().confirmAction(
                    VerticaMessages.data_source_prompt_to_change_pass_title,
                    VerticaMessages.data_source_prompt_to_change_pass_message)
            ) {
                DBAuthUtils.promptAndChangePasswordForCurrentUser(monitor, getContainer(), manager);
                isPasswordChangingDialogShown = true;
            }
        }
    }

    private boolean checkForPasswordWillExpireWarning(@NotNull SQLWarning warning) {
        // Example of the message is:
        // [Vertica][VJDBC](100069) The password for user chromite_test3 will expire soon.  Please consider changing it.
        if (CommonUtils.isNotEmpty(warning.getSQLState()) && VERTICA_GENERAL_WARNING_CODE.equals(warning.getSQLState())
            && CommonUtils.isNotEmpty(warning.getMessage()) && warning.getMessage().contains("(" + VERTICA_EXPIRED_PASSWORD_CODE + ")"))
        {
            DBWorkbench.getPlatformUI().showWarningMessageBox(
                VerticaMessages.vertica_password_will_expire_warn_name,
                NLS.bind(VerticaMessages.vertica_password_will_expire_warn_description, warning.getMessage())
            );
            return true;
        }
        return false;
    }

    @Association
    public Collection<VerticaNode> getClusterNodes(DBRProgressMonitor monitor) throws DBException {
        return nodeCache.getAllObjects(monitor, this);
    }

    public VerticaNode getClusterNode(DBRProgressMonitor monitor, String name) throws DBException {
        return nodeCache.getObject(monitor, this, name);
    }

    @Override
    public <T> T getAdapter(@NotNull Class<T> adapter) {
        if (adapter == DBAUserPasswordManager.class) {
            return adapter.cast(new VerticaChangeUserPasswordManager(this));
        } else if (adapter == DBSStructureAssistant.class) {
            return adapter.cast(new VerticaStructureAssistant(this));
        }
        return super.getAdapter(adapter);
    }

    public boolean isChildCommentColumnAvailable(@NotNull DBRProgressMonitor monitor) throws DBException {
        // child_object is very helpful column in v_catalog.comments table, but it's not childObjectColumnAvailable in Vertica versions < 9.3 and in some other cases
        if (childObjectColumnAvailable == null) {
            if (avoidCommentsReading()) {
                childObjectColumnAvailable = false;
                return false;
            }
            try {
                try (JDBCSession session = DBUtils.openMetaSession(monitor, this, "Check child comment column existence")) {
                    try (final JDBCPreparedStatement dbStat = session.prepareStatement(
                        "SELECT child_object FROM v_catalog.comments WHERE 1<>1")) {
                        dbStat.setFetchSize(1);
                        dbStat.execute();
                        childObjectColumnAvailable = true;
                    }
                }
            } catch (SQLException e) {
                if (DBExecUtils.isAnswerLost(this, e) || DBExecUtils.isExecutionCanceled(this, e)) {
                    // Not an answer: the columns would seem to have no comments until the next connect
                    throw new DBDatabaseException(e, this);
                }
                childObjectColumnAvailable = false;
            }
        }
        return childObjectColumnAvailable;
    }

    /**
     *
     * v_catalog.comments dramatically reduces data loading speed. User can disable metadata objects comments reading to avoid it.
     */
    boolean avoidCommentsReading() {
        return CommonUtils.toBoolean(
            getContainer().getConnectionConfiguration().getProviderProperty(VerticaConstants.PROP_DISABLE_COMMENTS_READING));
    }


    class NodeCache extends JDBCObjectCache<VerticaDataSource, VerticaNode> {
        @NotNull
        @Override
        protected JDBCStatement prepareObjectsStatement(@NotNull JDBCSession session, @NotNull VerticaDataSource mySQLTable) throws SQLException
        {
            return session.prepareStatement(
                "SELECT * FROM v_catalog.nodes ORDER BY nodE_name");
        }

        @Override
        protected VerticaNode fetchObject(@NotNull JDBCSession session, @NotNull VerticaDataSource dataSource, @NotNull JDBCResultSet dbResult) throws SQLException, DBException
        {
            return new VerticaNode(dataSource, dbResult);
        }

    }

}
