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
package com.seizia.chromite.ext.iotdb.model;

import org.jkiss.code.NotNull;
import org.jkiss.code.Nullable;
import org.jkiss.dbeaver.DBException;
import com.seizia.chromite.Log;
import com.seizia.chromite.ext.generic.model.GenericExecutionContext;
import com.seizia.chromite.ext.generic.model.GenericObjectContainer;
import com.seizia.chromite.ext.generic.model.GenericSchema;
import com.seizia.chromite.ext.iotdb.model.meta.IoTDBTableMetaModel;
import com.seizia.chromite.model.DBUtils;
import com.seizia.chromite.model.connection.DBPConnectionBootstrap;
import com.seizia.chromite.model.exec.DBCCachedContextDefaults;
import com.seizia.chromite.model.exec.DBCException;
import com.seizia.chromite.model.exec.DBCExecutionPurpose;
import com.seizia.chromite.model.exec.jdbc.JDBCSession;
import com.seizia.chromite.model.exec.jdbc.JDBCStatement;
import com.seizia.chromite.model.impl.jdbc.JDBCRemoteInstance;
import com.seizia.chromite.model.runtime.DBRProgressMonitor;
import org.jkiss.utils.CommonUtils;

import java.sql.SQLException;

/**
 * IoTDB execution context.
 *
 * IoTDB's table-dialect JDBC implementation turns {@code setSchema(name)} into
 * a parameterized {@code USE ?} statement. JDBC string binding then produces a
 * string literal, while IoTDB requires an identifier. Execute {@code USE}
 * directly for table-dialect connections and keep the generic behavior for the
 * tree dialect.
 *
 * 변경 이력:
 * - 2026-12-27 원본 세션의 데이터베이스를 서버가 거절하면 옛 이름을 두지 않고 세션의 값을 읽음 (작업 795,
 *   docs/chromite/swing-sql-editor-session-ui.md "세션을 다시 열 때 옛 이름을 남기던 곳")
 */
class IoTDBExecutionContext extends GenericExecutionContext {
    private static final Log log = Log.getLog(IoTDBExecutionContext.class);

    @Nullable
    private String activeDatabaseName;

    IoTDBExecutionContext(@NotNull JDBCRemoteInstance instance, @NotNull String purpose) {
        super(instance, purpose);
    }

    @NotNull
    @Override
    public IoTDBDataSource getDataSource() {
        return (IoTDBDataSource) super.getDataSource();
    }

    @Nullable
    @Override
    public GenericSchema getDefaultSchema() {
        if (!isTableModel()) {
            return super.getDefaultSchema();
        }
        return CommonUtils.isEmpty(activeDatabaseName) ? null : getDataSource().getSchema(activeDatabaseName);
    }

    @Nullable
    @Override
    public GenericObjectContainer getDefaultObject() {
        return isTableModel() ? getDefaultSchema() : super.getDefaultObject();
    }

    @Override
    public boolean supportsSchemaChange() {
        return isTableModel() || super.supportsSchemaChange();
    }

    @Override
    public void setDefaultSchema(
        @NotNull DBRProgressMonitor monitor,
        @Nullable GenericSchema schema
    ) throws DBCException {
        if (!isTableModel()) {
            super.setDefaultSchema(monitor, schema);
            return;
        }
        if (schema == null) {
            log.debug("Null current schema");
            return;
        }

        GenericSchema oldSchema = getDefaultSchema();
        setActiveDatabase(monitor, schema.getName());
        activeDatabaseName = schema.getName();
        DBUtils.fireObjectSelectionChange(oldSchema, schema, this);
    }

    @Override
    public void initDefaultsFrom(
        @NotNull DBRProgressMonitor monitor,
        @NotNull GenericExecutionContext context
    ) throws DBCException {
        if (!isTableModel()) {
            super.initDefaultsFrom(monitor, context);
            return;
        }

        // Taken first: a session is reopened from itself
        String databaseName = context instanceof IoTDBExecutionContext iotdbContext
            ? iotdbContext.activeDatabaseName
            : context.getDefaultSchemaCached();
        activeDatabaseName = null;
        if (CommonUtils.isNotEmpty(databaseName)) {
            try {
                setActiveDatabase(monitor, databaseName);
                activeDatabaseName = databaseName;
                return;
            } catch (DBCException e) {
                log.warn("Can't set active database '" + databaseName + "': " + e.getMessage());
            }
        }
        try {
            refreshDefaults(monitor, false);
        } catch (DBException e) {
            throw new DBCException(e.getMessage(), e, this);
        }
    }

    @Override
    public boolean refreshDefaults(@NotNull DBRProgressMonitor monitor, boolean useBootstrapSettings) throws DBException {
        if (!isTableModel()) {
            return super.refreshDefaults(monitor, useBootstrapSettings);
        }

        String oldDatabaseName = activeDatabaseName;
        GenericSchema oldSchema = getDefaultSchema();

        if (useBootstrapSettings) {
            DBPConnectionBootstrap bootstrap = getBootstrapSettings();
            if (CommonUtils.isNotEmpty(bootstrap.getDefaultSchemaName())) {
                setActiveDatabase(monitor, bootstrap.getDefaultSchemaName());
                activeDatabaseName = bootstrap.getDefaultSchemaName();
            }
        }

        try (JDBCSession session = openSession(monitor, DBCExecutionPurpose.META, "Determine active database")) {
            String schemaName = session.getSchema();
            if (CommonUtils.isNotEmpty(schemaName)) {
                activeDatabaseName = schemaName;
            }
        } catch (SQLException e) {
            log.debug("Unable to determine the active IoTDB database", e);
        }

        if (!CommonUtils.equalObjects(oldDatabaseName, activeDatabaseName)) {
            DBUtils.fireObjectSelectionChange(oldSchema, getDefaultSchema(), this);
            return true;
        }
        return false;
    }

    @Nullable
    @Override
    public String getDefaultSchemaCached() {
        return isTableModel() ? activeDatabaseName : super.getDefaultSchemaCached();
    }

    @NotNull
    @Override
    public DBCCachedContextDefaults getCachedDefault() {
        if (!isTableModel()) {
            return super.getCachedDefault();
        }
        return new DBCCachedContextDefaults(getDefaultCatalogCached(), activeDatabaseName);
    }

    private void setActiveDatabase(@NotNull DBRProgressMonitor monitor, @NotNull String databaseName) throws DBCException {
        try (JDBCSession session = openSession(monitor, DBCExecutionPurpose.UTIL, TASK_TITLE_SET_SCHEMA)) {
            try (JDBCStatement statement = session.createStatement()) {
                statement.execute("USE " + DBUtils.getQuotedIdentifier(getDataSource(), databaseName));
            }
        } catch (SQLException e) {
            throw new DBCException(e, this);
        }
    }

    private boolean isTableModel() {
        // The data source's isTree field is initialized after the generic constructor opens this context.
        return getDataSource().getMetaModel() instanceof IoTDBTableMetaModel;
    }
}
