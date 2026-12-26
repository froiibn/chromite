/*
 * DBeaver - Universal Database Manager
 * Copyright (C) 2010-2025 DBeaver Corp and others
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
package com.seizia.chromite.ext.starrocks.model;

import org.jkiss.code.NotNull;
import org.jkiss.code.Nullable;
import org.jkiss.dbeaver.DBException;
import com.seizia.chromite.Log;
import com.seizia.chromite.ext.generic.model.GenericUtils;
import com.seizia.chromite.model.DBUtils;
import com.seizia.chromite.model.connection.DBPConnectionBootstrap;
import com.seizia.chromite.model.exec.DBCCachedContextDefaults;
import com.seizia.chromite.model.exec.DBCException;
import com.seizia.chromite.model.exec.DBCExecutionContextDefaults;
import com.seizia.chromite.model.exec.DBCExecutionPurpose;
import com.seizia.chromite.model.exec.jdbc.JDBCPreparedStatement;
import com.seizia.chromite.model.exec.jdbc.JDBCResultSet;
import com.seizia.chromite.model.exec.jdbc.JDBCSession;
import com.seizia.chromite.model.impl.jdbc.JDBCExecutionContext;
import com.seizia.chromite.model.impl.jdbc.JDBCRemoteInstance;
import com.seizia.chromite.model.impl.jdbc.JDBCUtils;
import com.seizia.chromite.model.runtime.DBRProgressMonitor;
import org.jkiss.utils.CommonUtils;

import java.sql.SQLException;

/**
 * StarRocks Execution Context - manages active catalog and database context.
 * Supports 2-level context: Catalog and Database (schema).
 *
 * 설계: 이름은 서버가 받아들였거나 서버에서 읽은 것만 가진다. 쿼리 창이 이 이름을 보이고 사용자는 그것을 믿고 문장을 실행한다.
 *
 * 변경 이력:
 * - 2026-12-27 서버에서 온 DB·스키마 이름을 {@link GenericUtils#getObjectIdentifier}로 보냄: 따옴표로 시작하고 끝나는 이름은 싸지 않고 보냈다.
 *   연결 설정에 적은 이름은 전과 같음 (작업 804,
 *   docs/chromite/swing-sql-editor-session-ui.md "고른 이름을 보내는 문장")
 * - 2026-12-27 {@link #switchCatalog}: 카탈로그만 바꾼 뒤와 데이터베이스가 거절된 뒤에 옛 카탈로그의 데이터베이스 이름을 두지 않고 세션에서 읽음
 *   (작업 804, docs/chromite/swing-sql-editor-session-ui.md "카탈로그만 바꾼 뒤의 이름")
 * - 2026-12-27 {@link #refreshDefaults}: 서버가 현재 카탈로그를 말하지 않으면 default_catalog로 적지 않고 비움. 세션이 아무 답도 못 하면(끊김)
 *   다시 열 세션이 받을 이름을 그대로 둠 (작업 801, 같은 문서 "서버가 말하지 않은 이름")
 * - 2026-12-27 {@link #setDefaultsFrom} 추가, 문장 없이 이름만 바꾸던 메서드 삭제 (작업 794, docs/chromite/swing-sql-editor-session-ui.md
 *   "이름만 옮기던 데이터 소스")
 */
public class StarRocksExecutionContext extends JDBCExecutionContext
        implements DBCExecutionContextDefaults<StarRocksCatalog, StarRocksDatabase> {

    private static final Log log = Log.getLog(StarRocksExecutionContext.class);

    private String activeCatalogName;
    private String activeDatabaseName;

    StarRocksExecutionContext(@NotNull JDBCRemoteInstance instance, @NotNull String purpose) {
        super(instance, purpose);
    }

    @NotNull
    @Override
    public StarRocksDataSource getDataSource() {
        return (StarRocksDataSource) super.getDataSource();
    }

    @NotNull
    @Override
    public StarRocksExecutionContext getContextDefaults() {
        return this;
    }

    /**
     * Gives this session the current catalog and database of another session of the connection (a session opened again by
     * Invalidate/Reconnect or after it was lost, or a new query window session) by the names that session holds. What
     * cannot be set (dropped, no access since) is read from the session. The catalog list is not read: Invalidate/Reconnect
     * runs this under the instance's exclusive lock.
     */
    void setDefaultsFrom(@NotNull DBRProgressMonitor monitor, @NotNull StarRocksExecutionContext source) throws DBException {
        // Taken first: a session is reopened from itself
        String catalogName = source.activeCatalogName;
        String databaseName = source.activeDatabaseName;
        activeCatalogName = null;
        activeDatabaseName = null;
        try {
            if (!CommonUtils.isEmpty(catalogName)) {
                setCurrentCatalog(monitor, catalogName, false);
                activeCatalogName = catalogName;
            }
            if (!CommonUtils.isEmpty(databaseName)) {
                setCurrentDatabase(monitor, databaseName, false);
            }
        } catch (DBCException e) {
            log.warn("Can't set current database '" + databaseName + "' of catalog '" + catalogName + "': " + e.getMessage());
        }
        if (CommonUtils.isEmpty(activeCatalogName) || CommonUtils.isEmpty(activeDatabaseName)) {
            refreshDefaults(monitor, false);
        }
    }

    @Nullable
    @Override
    public StarRocksCatalog getDefaultCatalog() {
        return CommonUtils.isEmpty(activeCatalogName) ? null : getDataSource().getCatalog(activeCatalogName); 
    }

    @Nullable
    @Override
    public StarRocksDatabase getDefaultSchema() {
        StarRocksCatalog catalog = getDefaultCatalog();
        if (catalog == null) {
            return null;
        }
        return CommonUtils.isEmpty(activeDatabaseName) ? null : catalog.getCachedDatabase(activeDatabaseName);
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
        @Nullable StarRocksCatalog catalog,
        @Nullable StarRocksDatabase schema
    ) throws DBCException {
        if (catalog == null || isAlreadyActive(catalog, schema)) {
            return;
        }

        final StarRocksCatalog oldCatalog = getDefaultCatalog();
        final StarRocksDatabase oldSchema = getDefaultSchema();

        switchCatalog(monitor, catalog.getName());

        if (schema != null) {
            setCurrentDatabase(monitor, schema.getName(), false);
        }

        fireSelectionChangeEvents(oldCatalog, catalog, oldSchema, schema != null ? schema : getDefaultSchema());
    }

    private boolean isAlreadyActive(@NotNull StarRocksCatalog catalog, @Nullable StarRocksDatabase schema) {
        String newCatalogName = catalog.getName();
        boolean catalogMatch = newCatalogName.equals(activeCatalogName);
        boolean schemaMatch = schema == null || schema.getName().equals(activeDatabaseName);
        return catalogMatch && schemaMatch;
    }

    private void fireSelectionChangeEvents(
        @Nullable StarRocksCatalog oldCatalog,
        @NotNull StarRocksCatalog newCatalog,
        @Nullable StarRocksDatabase oldSchema,
        @Nullable StarRocksDatabase newSchema
    ) {
        if (oldCatalog != null) {
            DBUtils.fireObjectSelectionChange(oldCatalog, newCatalog, this);
        }
        if (oldSchema != null && newSchema != null) {
            DBUtils.fireObjectSelectionChange(oldSchema, newSchema, this);
        }
    }

    @Override
    public void setDefaultSchema(@NotNull DBRProgressMonitor monitor, @Nullable StarRocksDatabase schema) throws DBCException {
        if (schema == null) {
            return;
        }

        // Ensure we're in the correct catalog first
        StarRocksCatalog catalog = schema.getCatalog();
        if (catalog != null && !catalog.getName().equals(activeCatalogName)) {
            switchCatalog(monitor, catalog.getName());
        }

        final StarRocksDatabase oldSchema = getDefaultSchema();

        if (!setCurrentDatabase(monitor, schema.getName(), false)) {
            return;
        }
        activeDatabaseName = schema.getName();

        // Send notifications
        if (oldSchema != null) {
            DBUtils.fireObjectSelectionChange(oldSchema, schema, this);
        }
    }

    @Override
    public boolean refreshDefaults(@NotNull DBRProgressMonitor monitor, boolean useBootstrapSettings) throws DBException {
        boolean catalogKnown = false;
        try (JDBCSession session = openSession(monitor, DBCExecutionPurpose.META, "Query active catalog and database")) { //$NON-NLS-1$
            if (useBootstrapSettings) {
                DBPConnectionBootstrap bootstrap = getBootstrapSettings();
                if (!CommonUtils.isEmpty(bootstrap.getDefaultCatalogName())) {
                    setCurrentCatalog(monitor, bootstrap.getDefaultCatalogName(), true);
                    activeCatalogName = bootstrap.getDefaultCatalogName();
                    catalogKnown = true;
                }
                if (!CommonUtils.isEmpty(bootstrap.getDefaultSchemaName())) {
                    setCurrentDatabase(monitor, bootstrap.getDefaultSchemaName(), true);
                    activeDatabaseName = bootstrap.getDefaultSchemaName();
                }
            }

            // Get current catalog
            try (JDBCPreparedStatement dbStat = session.prepareStatement("SELECT CATALOG()")) { //$NON-NLS-1$
                try (JDBCResultSet dbResult = dbStat.executeQuery()) {
                    if (dbResult.next()) {
                        activeCatalogName = JDBCUtils.safeGetString(dbResult, 1);
                        catalogKnown = true;
                    }
                }
            } catch (SQLException e) {
                log.debug("Error getting current catalog", e); //$NON-NLS-1$
            }

            // Get current database
            try (JDBCPreparedStatement dbStat = session.prepareStatement("SELECT DATABASE()")) { //$NON-NLS-1$
                try (JDBCResultSet dbResult = dbStat.executeQuery()) {
                    if (dbResult.next()) {
                        activeDatabaseName = JDBCUtils.safeGetString(dbResult, 1);
                        if (!catalogKnown) {
                            // The session works but does not name its catalog, and a SET CATALOG in a script may have changed
                            // the recorded one. A session that answers neither query is lost: the one opened next gets the names
                            activeCatalogName = null;
                        }
                    }
                }
            } catch (SQLException e) {
                log.debug("Error getting current database", e); //$NON-NLS-1$
            }
        }

        return true;
    }

    /**
     * Moves the session to the catalog and records the database it is in there. Read before another one is asked for: when
     * that is refused, the name from the catalog before would be a place the session is not in.
     */
    private void switchCatalog(@NotNull DBRProgressMonitor monitor, @NotNull String catalogName) throws DBCException {
        setCurrentCatalog(monitor, catalogName, false);
        activeCatalogName = catalogName;
        activeDatabaseName = null;
        try (JDBCSession session = openSession(monitor, DBCExecutionPurpose.META, "Query active database")) { //$NON-NLS-1$
            activeDatabaseName = JDBCUtils.queryString(session, "SELECT DATABASE()"); //$NON-NLS-1$
        } catch (SQLException e) {
            log.debug("Error getting current database", e); //$NON-NLS-1$
        }
    }

    /**
     * @param isTyped see {@link GenericUtils#getObjectIdentifier}
     */
    private boolean setCurrentCatalog(
        @NotNull DBRProgressMonitor monitor,
        @NotNull String catalogName,
        boolean isTyped
    ) throws DBCException {
        try (JDBCSession session = openSession(monitor, DBCExecutionPurpose.UTIL, "Set active catalog")) { //$NON-NLS-1$
            try (JDBCPreparedStatement dbStat = session.prepareStatement(
                    "SET CATALOG " + GenericUtils.getObjectIdentifier(getDataSource(), catalogName, isTyped))) { //$NON-NLS-1$
                dbStat.execute();
            } catch (SQLException e) {
                throw new DBCException(e, session.getExecutionContext());
            }
            return true;
        }
    }

    /**
     * See {@link #setCurrentCatalog}.
     */
    private boolean setCurrentDatabase(
        @NotNull DBRProgressMonitor monitor,
        @NotNull String databaseName,
        boolean isTyped
    ) throws DBCException {
        try (JDBCSession session = openSession(monitor, DBCExecutionPurpose.UTIL, "Set active database")) { //$NON-NLS-1$
            try (JDBCPreparedStatement dbStat = session.prepareStatement(
                    "USE " + GenericUtils.getObjectIdentifier(getDataSource(), databaseName, isTyped))) { //$NON-NLS-1$
                dbStat.execute();
            } catch (SQLException e) {
                throw new DBCException(e, session.getExecutionContext());
            }
            this.activeDatabaseName = databaseName;
            return true;
        }
    }

    @NotNull
    @Override
    public DBCCachedContextDefaults getCachedDefault() {
        return new DBCCachedContextDefaults(activeCatalogName, activeDatabaseName);
    }
}
