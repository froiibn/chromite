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
package com.seizia.chromite.ext.cloudflare.d1.model;

import org.jkiss.code.NotNull;
import org.jkiss.code.Nullable;
import org.jkiss.dbeaver.DBException;
import com.seizia.chromite.Log;
import com.seizia.chromite.ext.generic.model.GenericCatalog;
import com.seizia.chromite.ext.generic.model.GenericExecutionContext;
import com.seizia.chromite.ext.generic.model.GenericSchema;
import com.seizia.chromite.model.DBUtils;
import com.seizia.chromite.model.connection.DBPConnectionConfiguration;
import com.seizia.chromite.model.exec.DBCCachedContextDefaults;
import com.seizia.chromite.model.exec.DBCException;
import com.seizia.chromite.model.exec.DBCExecutionPurpose;
import com.seizia.chromite.model.exec.jdbc.JDBCSession;
import com.seizia.chromite.model.impl.jdbc.JDBCRemoteInstance;
import com.seizia.chromite.model.runtime.DBRProgressMonitor;
import org.jkiss.utils.CommonUtils;

import java.sql.Connection;
import java.sql.SQLException;
import java.util.Objects;

/**
 * Cloudflare D1 session: the database it is in.
 *
 * 변경 이력:
 * - 2026-12-27 원본 세션의 데이터베이스를 목록의 개체가 아니라 이름으로 받고, 기록은 언제나 세션에서 읽음 (작업 795,
 *   docs/chromite/swing-sql-editor-session-ui.md "세션을 다시 열 때 옛 이름을 남기던 곳")
 */
final class CloudflareD1ExecutionContext extends GenericExecutionContext {
    private static final Log log = Log.getLog(CloudflareD1ExecutionContext.class);

    private static final String URL_PREFIX = "jdbc:d1://";
    private final String databaseId;
    private String catalogName;

    CloudflareD1ExecutionContext(@NotNull JDBCRemoteInstance instance, @NotNull String purpose) {
        super(instance, purpose);
        databaseId = instance instanceof CloudflareD1Instance d1 ? d1.getDatabaseId() : null;
    }

    @Nullable
    @Override
    public synchronized Connection getConnection(@NotNull DBRProgressMonitor monitor, boolean openIfNeeded) throws SQLException {
        return super.getConnection(monitor, openIfNeeded);
    }

    @NotNull
    DBPConnectionConfiguration prepareConfiguration(@NotNull DBPConnectionConfiguration original) {
        DBPConnectionConfiguration configuration = new DBPConnectionConfiguration(original);
        if (this.databaseId != null) {
            configuration.setDatabaseName(this.databaseId);
            configuration.setUrl(URL_PREFIX + this.databaseId);
        }
        return configuration;
    }

    @Nullable
    @Override
    public GenericCatalog getDefaultObject() {
        return this.getDefaultCatalog();
    }

    @Nullable
    @Override
    public String getDefaultCatalogCached() {
        return this.catalogName;
    }

    @Nullable
    @Override
    public String getDefaultSchemaCached() {
        return null;
    }

    @Nullable
    @Override
    public GenericCatalog getDefaultCatalog() {
        return this.catalogName == null ? null : this.getDataSource().getCatalog(this.catalogName);
    }

    @Nullable
    @Override
    public GenericSchema getDefaultSchema() {
        return null;
    }

    @Override
    public boolean supportsCatalogChange() {
        return this.databaseId == null;
    }

    @Override
    public boolean supportsSchemaChange() {
        return false;
    }

    @Override
    public void setDefaultCatalog(
        @NotNull DBRProgressMonitor monitor, @NotNull GenericCatalog catalog, @Nullable GenericSchema schema
    ) throws DBCException {
        if (databaseId != null && (!(catalog instanceof CloudflareD1Catalog d1) || !databaseId.equals(d1.getDatabaseId()))) {
            throw new DBCException("This context belongs to another D1 database");
        }
        GenericCatalog previous = this.getDefaultCatalog();
        try (JDBCSession session = openSession(monitor, DBCExecutionPurpose.UTIL, "Select D1 database")) {
            session.setCatalog(catalog.getName());
            this.catalogName = catalog.getName();
        } catch (SQLException e) {
            throw new DBCException(e, this);
        }
        DBUtils.fireObjectSelectionChange(previous, catalog, this);
    }

    @Override
    public boolean refreshDefaults(@NotNull DBRProgressMonitor monitor, boolean useBootstrapSettings) throws DBException {
        String previous = this.catalogName;
        try (JDBCSession session = openSession(monitor, DBCExecutionPurpose.META, "Read active D1 database")) {
            String configuredCatalog = this.getBootstrapSettings().getDefaultCatalogName();
            if (this.databaseId == null && useBootstrapSettings && configuredCatalog != null && !configuredCatalog.isBlank()) {
                session.setCatalog(configuredCatalog);
            }
            this.catalogName = session.getCatalog();
        } catch (SQLException e) {
            throw new DBCException(e, this);
        }
        return !Objects.equals(previous, this.catalogName);
    }

    @Override
    public void initDefaultsFrom(@NotNull DBRProgressMonitor monitor, @NotNull GenericExecutionContext context) throws DBCException {
        // Taken first: a session is reopened from itself
        String name = context.getDefaultCatalogCached();
        this.catalogName = null;
        if (this.databaseId == null && !CommonUtils.isEmpty(name)) {
            try (JDBCSession session = openSession(monitor, DBCExecutionPurpose.UTIL, "Select D1 database")) {
                session.setCatalog(name);
            } catch (SQLException e) {
                log.warn("Can't select D1 database '" + name + "': " + e.getMessage());
            }
        }
        try {
            this.refreshDefaults(monitor, false);
        } catch (DBException e) {
            throw new DBCException(e, this);
        }
    }

    @NotNull
    @Override
    public DBCCachedContextDefaults getCachedDefault() {
        return new DBCCachedContextDefaults(this.catalogName, null);
    }
}
