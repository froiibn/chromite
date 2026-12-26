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
package com.seizia.chromite.ext.snowflake.model;

import org.jkiss.code.NotNull;
import org.jkiss.code.Nullable;
import org.jkiss.dbeaver.DBException;
import com.seizia.chromite.Log;
import com.seizia.chromite.ext.generic.model.GenericCatalog;
import com.seizia.chromite.ext.generic.model.GenericExecutionContext;
import com.seizia.chromite.ext.generic.model.GenericSchema;
import com.seizia.chromite.ext.generic.model.GenericUtils;
import com.seizia.chromite.ext.snowflake.SnowflakeConstants;
import com.seizia.chromite.model.DBUtils;
import com.seizia.chromite.model.connection.DBPConnectionBootstrap;
import com.seizia.chromite.model.connection.DBPConnectionConfiguration;
import com.seizia.chromite.model.exec.DBCCachedContextDefaults;
import com.seizia.chromite.model.exec.DBCException;
import com.seizia.chromite.model.exec.DBCExecutionPurpose;
import com.seizia.chromite.model.exec.jdbc.JDBCPreparedStatement;
import com.seizia.chromite.model.exec.jdbc.JDBCResultSet;
import com.seizia.chromite.model.exec.jdbc.JDBCSession;
import com.seizia.chromite.model.exec.jdbc.JDBCStatement;
import com.seizia.chromite.model.impl.jdbc.JDBCRemoteInstance;
import com.seizia.chromite.model.impl.jdbc.JDBCUtils;
import com.seizia.chromite.model.runtime.DBRProgressMonitor;
import com.seizia.chromite.model.runtime.LocalCacheProgressMonitor;
import com.seizia.chromite.model.runtime.VoidProgressMonitor;
import com.seizia.chromite.model.struct.DBSObject;
import org.jkiss.utils.CommonUtils;

import java.sql.SQLException;

/**
 * Snowflake execution context: the active database and schema of the session.
 *
 * 설계(Chromite): {@link #getDefaultSchema}는 기본 데이터베이스의 스키마 목록이 없으면 서버에서 읽는다. 화면을 그리는 코드가 그 읽기를
 * 하지 않도록 {@link #isDefaultSchemaLoaded}로 먼저 답한다.
 *
 * 변경 이력:
 * - 2026-12-27 서버에서 온 DB·스키마 이름을 {@link GenericUtils#getObjectIdentifier}로 보냄: 따옴표로 시작하고 끝나는 이름은 싸지 않고 보냈다.
 *   연결 설정에 적은 이름은 전처럼 보내고 기록은 세션에서 읽음 (작업 804,
 *   docs/chromite/swing-sql-editor-session-ui.md "고른 이름을 보내는 문장")
 * - 2026-12-27 {@link #setDefaultCatalog}: 데이터베이스만 바꾼 뒤 옛 스키마 이름을 두지 않고 세션에서 읽음. 새 데이터베이스의 같은 이름 스키마를
 *   고르면 아무것도 보내지 않던 것도 고쳐짐 (작업 804, docs/chromite/swing-sql-editor-session-ui.md "카탈로그만 바꾼 뒤의 이름")
 * - 2026-12-27 {@link #refreshDefaults}: 서버가 말한 것만 기록. 현재 스키마가 없을 때 PUBLIC으로 적거나 옛 데이터베이스 이름을 남기지 않음
 *   (작업 801, docs/chromite/swing-sql-editor-session-ui.md "서버가 말하지 않은 이름")
 * - 2026-12-27 원본 세션의 데이터베이스·스키마를 목록의 개체가 아니라 이름으로 받음({@link #setDefaultsFrom}). 스키마 목록을 읽지 않고,
 *   거절되면 세션의 값을 읽음 (작업 795, docs/chromite/swing-sql-editor-session-ui.md "세션을 다시 열 때 옛 이름을 남기던 곳")
 * - 2026-11-22 {@link #isDefaultSchemaLoaded} 추가(앱 변경 #164, docs/chromite/swing-explorer-productivity.md "기본값 굵게 표시")
 */
class SnowflakeExecutionContext extends GenericExecutionContext {
    private static final Log log = Log.getLog(SnowflakeExecutionContext.class);

    @Nullable
    private String activeDatabaseName;
    @Nullable
    private String activeSchemaName;

    SnowflakeExecutionContext(JDBCRemoteInstance instance, String purpose) {
        super(instance, purpose);
    }

    /**
     * Gives this session the current database and schema of another session of the connection (a session opened again by
     * Invalidate/Reconnect or after it was lost, or a new query window session) by the names that session holds. What
     * cannot be set (dropped, no access since) is read from the session. The schema list is not read: Invalidate/Reconnect
     * runs this under the instance's exclusive lock.
     */
    void setDefaultsFrom(@NotNull DBRProgressMonitor monitor, @NotNull SnowflakeExecutionContext source) throws DBException {
        // Taken first: a session is reopened from itself
        String databaseName = source.activeDatabaseName;
        String schemaName = source.activeSchemaName;
        activeDatabaseName = null;
        activeSchemaName = null;
        try {
            if (!CommonUtils.isEmpty(databaseName)) {
                setActiveDatabase(monitor, databaseName, false);
                activeDatabaseName = databaseName;
            }
            if (!CommonUtils.isEmpty(schemaName)) {
                setActiveSchema(monitor, schemaName, false);
                activeSchemaName = schemaName;
            }
        } catch (DBCException e) {
            log.warn("Can't set active schema '" + schemaName + "' of database '" + databaseName + "': " + e.getMessage());
        }
        if (CommonUtils.isEmpty(activeDatabaseName) || CommonUtils.isEmpty(activeSchemaName)) {
            refreshDefaults(monitor, false);
        }
    }

    @Nullable
    @Override
    public GenericCatalog getDefaultCatalog() {
        if (CommonUtils.isEmpty(activeDatabaseName)) {
            return null;
        }
        return getDataSource().getCatalog(activeDatabaseName);
    }

    @Nullable
    @Override
    public GenericSchema getDefaultSchema() {
        if (CommonUtils.isEmpty(activeSchemaName)) {
            return null;
        }
        GenericCatalog defaultCatalog = getDefaultCatalog();
        if (defaultCatalog == null) {
            return null;
        }
        try {
            return defaultCatalog.getSchema(new VoidProgressMonitor(), activeSchemaName);
        } catch (DBException e) {
            log.error("Unable to retrieve active schema by its name", e);
            return null;
        }
    }

    /**
     * The default database's schema list is read (getDefaultSchema would read it otherwise).
     */
    @Override
    public boolean isDefaultSchemaLoaded() {
        GenericCatalog defaultCatalog = CommonUtils.isEmpty(activeSchemaName) ? null : getDefaultCatalog();
        if (defaultCatalog == null) {
            return true;
        }
        try {
            // A monitor that forces the cache gets the list read so far: null while it is not read
            return defaultCatalog.getSchemas(new LocalCacheProgressMonitor(new VoidProgressMonitor())) != null;
        } catch (DBException e) {
            return false;
        }
    }

    @Override
    public boolean supportsCatalogChange() {
        return true;
    }

    @Override
    public boolean supportsSchemaChange() {
        return true;
    }

    @Override
    public void setDefaultCatalog(
        @NotNull DBRProgressMonitor monitor,
        @NotNull GenericCatalog catalog,
        @Nullable GenericSchema schema
    ) throws DBCException {
        String catalogName = catalog.getName();
        if (catalogName.equals(activeDatabaseName) && (schema == null || schema.getName().equals(activeSchemaName))) {
            return;
        }
        DBSObject oldActiveDatabase = getDefaultCatalog();
        DBSObject oldActiveSchema = isDefaultSchemaLoaded() ? getDefaultSchema() : null;
        setActiveDatabase(monitor, catalogName, false);

        try {
            catalog.getSchemas(monitor);
        } catch (DBException e) {
            log.debug("Error caching database schemas", e);
        }
        activeDatabaseName = catalogName;
        // The schema the session is in there. The name from the database before would also make setDefaultSchema skip a schema
        // of the same name
        activeSchemaName = readActiveSchema(monitor);

        DBUtils.fireObjectSelectionChange(oldActiveDatabase, catalog, this);
        DBUtils.fireObjectSelectionChange(oldActiveSchema, getDefaultSchema(), this);

        if (schema != null) {
            setDefaultSchema(monitor, schema);
        }
    }

    @Override
    public void setDefaultSchema(
        @NotNull DBRProgressMonitor monitor,
        @Nullable GenericSchema newActiveSchema
    ) throws DBCException {
        GenericSchema oldActiveSchema = getDefaultSchema();
        if (newActiveSchema == null) {
            activeSchemaName = null;
        } else {
            String newSchemaName = newActiveSchema.getName();
            if (newSchemaName.equals(activeSchemaName)) {
                return;
            }
            setActiveSchema(monitor, newSchemaName, false);
            activeSchemaName = newSchemaName;
        }
        DBUtils.fireObjectSelectionChange(oldActiveSchema, newActiveSchema, this);
    }

    @Override
    public boolean refreshDefaults(@NotNull DBRProgressMonitor monitor, boolean useBootstrapSettings) throws DBException {
        boolean isRefreshed = false;
        String currentDatabase = null;
        String currentSchema = null;

        try (JDBCSession session = openSession(monitor, DBCExecutionPurpose.META, "Query active database and schema")) {
            // First: the names are recorded as the session gives them, and not as they were typed
            if (useBootstrapSettings) {
                DBPConnectionBootstrap bootstrap = getBootstrapSettings();
                DBPConnectionConfiguration connectionConfiguration = getDataSource().getContainer().getConnectionConfiguration();
                if (!CommonUtils.isEmpty(bootstrap.getDefaultCatalogName()) &&
                    CommonUtils.isEmpty(connectionConfiguration.getProviderProperty(SnowflakeConstants.PROP_SCHEMA))
                ) {
                    setActiveDatabase(monitor, bootstrap.getDefaultCatalogName(), true);
                }
                if (!CommonUtils.isEmpty(bootstrap.getDefaultSchemaName()) &&
                    CommonUtils.isEmpty(connectionConfiguration.getDatabaseName())
                ) {
                    setActiveSchema(monitor, bootstrap.getDefaultSchemaName(), true);
                }
            }

            try (JDBCStatement dbStat = session.createStatement()) {
                try (JDBCResultSet dbResult = dbStat.executeQuery("SELECT CURRENT_DATABASE(), CURRENT_SCHEMA()")) {
                    if (dbResult != null) {
                        dbResult.next();
                        currentDatabase = dbResult.getString(1);
                        currentSchema = dbResult.getString(2);
                    }
                }
            } catch (SQLException e) {
                log.debug("Exception caught when refreshing defaults for Snowflake execution context", e);
                throw new DBException("Unable to refresh defaults for Snowflake execution context", e);
            }
        }

        // Also when the session names none: a name assumed or left here would show a place the next statement does not run in
        if (!CommonUtils.equalObjects(currentDatabase, activeDatabaseName)) {
            activeDatabaseName = currentDatabase;
            isRefreshed = true;
        }
        if (!CommonUtils.equalObjects(currentSchema, activeSchemaName)) {
            activeSchemaName = currentSchema;
            isRefreshed = true;
        }

        return isRefreshed;
    }

    @Nullable
    private String readActiveSchema(@NotNull DBRProgressMonitor monitor) {
        try (JDBCSession session = openSession(monitor, DBCExecutionPurpose.META, "Query active schema")) {
            return JDBCUtils.queryString(session, "SELECT CURRENT_SCHEMA()");
        } catch (SQLException e) {
            log.debug("Can't read the active schema", e);
            return null;
        }
    }

    void setActiveWarehouse(@NotNull DBRProgressMonitor monitor, @NotNull String warehouseName) throws DBCException {
        try (JDBCSession session = openSession(monitor, DBCExecutionPurpose.UTIL, "Set active warehouse")) {
            try (JDBCPreparedStatement dbStat = session.prepareStatement("USE WAREHOUSE IDENTIFIER(?)")) {
                dbStat.setString(1, warehouseName);
                dbStat.executeUpdate();
            }
        } catch (SQLException e) {
            log.error("Unable to set active warehouse due to unexpected SQLException. warehouseName=" + warehouseName);
            throw new DBCException(e, this);
        }
    }

    private void setActiveDatabase(DBRProgressMonitor monitor, @NotNull String databaseName, boolean isTyped) throws DBCException {
        try (JDBCSession session = openSession(monitor, DBCExecutionPurpose.UTIL, "Set active database")) {
            try (JDBCStatement dbStat = session.createStatement()) {
                dbStat.executeUpdate("USE DATABASE " + GenericUtils.getObjectIdentifier(getDataSource(), databaseName, isTyped));
            }
        } catch (SQLException e) {
            log.error("Unable to set active database due to unexpected SQLException. databaseName=" + databaseName);
            throw new DBCException(e, this);
        }
    }

    private void setActiveSchema(DBRProgressMonitor monitor, @NotNull String schemaName, boolean isTyped) throws DBCException {
        try (JDBCSession session = openSession(monitor, DBCExecutionPurpose.UTIL, TASK_TITLE_SET_SCHEMA)) {
            try (JDBCStatement dbStat = session.createStatement()) {
                dbStat.executeUpdate("USE SCHEMA " + GenericUtils.getObjectIdentifier(getDataSource(), schemaName, isTyped));
            }
        } catch (SQLException e) {
            log.error("Unable to set active schema due to unexpected SQLException. schemaName=" + schemaName);
            throw new DBCException(e, this);
        }
    }
    @NotNull
    @Override
    public DBCCachedContextDefaults getCachedDefault() {
        return new DBCCachedContextDefaults(activeDatabaseName, activeSchemaName);
    }
}
