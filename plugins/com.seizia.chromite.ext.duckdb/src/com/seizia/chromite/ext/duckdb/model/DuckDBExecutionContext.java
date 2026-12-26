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
package com.seizia.chromite.ext.duckdb.model;

import org.jkiss.code.NotNull;
import org.jkiss.code.Nullable;
import org.jkiss.dbeaver.DBException;
import com.seizia.chromite.ext.generic.model.GenericCatalog;
import com.seizia.chromite.ext.generic.model.GenericExecutionContext;
import com.seizia.chromite.ext.generic.model.GenericSchema;
import com.seizia.chromite.ext.generic.model.GenericUtils;
import com.seizia.chromite.model.DBUtils;
import com.seizia.chromite.model.connection.DBPConnectionBootstrap;
import com.seizia.chromite.model.exec.DBCCachedContextDefaults;
import com.seizia.chromite.model.exec.DBCException;
import com.seizia.chromite.model.exec.DBCExecutionPurpose;
import com.seizia.chromite.model.exec.jdbc.JDBCSession;
import com.seizia.chromite.model.impl.jdbc.JDBCRemoteInstance;
import com.seizia.chromite.model.impl.jdbc.JDBCUtils;
import com.seizia.chromite.model.runtime.DBRProgressMonitor;
import org.jkiss.utils.CommonUtils;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.sql.SQLException;

/**
 * DuckDB session: its current catalog (an attached database).
 *
 * 변경 이력:
 * - 2026-12-27 서버에서 온 DB·스키마 이름을 {@link GenericUtils#getObjectIdentifier}로 보냄: 따옴표로 시작하고 끝나는 이름은 싸지 않고 보냈다.
 *   연결 설정에 적은 이름은 전과 같음 (작업 804, docs/chromite/swing-sql-editor-session-ui.md "고른 이름을 보내는 문장")
 * - 2026-12-27 {@link #initDefaultsFrom}: 원본의 스키마도 받도록 USE를 먼저 보냄. 기록은 언제나 세션에서 읽음 (작업 800, 같은 문서
 *   "카탈로그와 스키마를 둘 다 말하는 드라이버")
 * - 2026-12-27 현재 카탈로그를 기록이 비었을 때만이 아니라 늘 서버에 물음({@link #refreshDefaults}). 전에는 쿼리의 USE를 알아채지 못해 창이 옛
 *   카탈로그를 보였다 (작업 796, docs/chromite/swing-sql-editor-session-ui.md "쿼리의 USE를 알아채지 못하던 DuckDB")
 * - 2026-12-27 원본 세션의 카탈로그({@link #initDefaultsFrom})와 연결 설정의 카탈로그({@link #refreshDefaults})를 USE로 서버에서도 받음. 전에는 이름만
 *   옮겨 표시와 다른 카탈로그에서 실행했다 (작업 794, docs/chromite/swing-sql-editor-session-ui.md "이름만 옮기던 데이터 소스")
 */
public class DuckDBExecutionContext extends GenericExecutionContext {

    private static final Logger log = LoggerFactory.getLogger(DuckDBExecutionContext.class);
    private String activeCatalogName;

    public DuckDBExecutionContext(@NotNull JDBCRemoteInstance instance, String purpose) {
        super(instance, purpose);
    }

    @Override
    public boolean supportsCatalogChange() {
        return true;
    }

    @Nullable
    @Override
    public GenericCatalog getDefaultCatalog() {
        return activeCatalogName == null ? null : getDataSource().getCatalog(activeCatalogName);
    }

    @Override
    public boolean refreshDefaults(@NotNull DBRProgressMonitor monitor, boolean useBootstrapSettings) throws DBException {
        boolean changed = super.refreshDefaults(monitor, useBootstrapSettings);

        if (useBootstrapSettings) {
            DBPConnectionBootstrap bootstrap = getBootstrapSettings();
            String bootstrapCatalogName = bootstrap.getDefaultCatalogName();

            if (!CommonUtils.isEmpty(bootstrapCatalogName) && !bootstrapCatalogName.equals(activeCatalogName)) {
                try {
                    useCatalog(monitor, bootstrapCatalogName, true);
                    changed = true;
                } catch (DBCException e) {
                    log.warn("Error setting active catalog", e);
                }
            }
        }

        if (supportsCatalogChange()) {
            // Every time, also when a name is recorded: a USE in a script moves the session
            try (JDBCSession session = openSession(monitor, DBCExecutionPurpose.META, "Query active catalog")) {
                String currentCatalog = JDBCUtils.queryString(session, "SELECT current_catalog()");
                if (!CommonUtils.isEmpty(currentCatalog) && !currentCatalog.equals(activeCatalogName)) {
                    activeCatalogName = currentCatalog;
                    changed = true;
                }
            } catch (Exception e) {
                log.warn("Error while setting active catalog", e);
            }
        }

        return changed;
    }

    @Override
    public void setDefaultCatalog(@NotNull DBRProgressMonitor monitor, @NotNull GenericCatalog catalog, @Nullable GenericSchema schema) throws DBCException {
        if (catalog == null) {
            return;
        }

        String newCatalogName = catalog.getName();
        if (CommonUtils.equalObjects(activeCatalogName, newCatalogName)) {
            return;
        }

        try {
            useCatalog(monitor, newCatalogName, false);
        } catch (DBCException e) {
            log.warn("Error setting active catalog", e);
        }

        super.setDefaultCatalog(monitor, catalog, schema);
    }

    /**
     * @param isTyped see {@link GenericUtils#getObjectIdentifier}
     */
    private void useCatalog(@NotNull DBRProgressMonitor monitor, @NotNull String catalogName, boolean isTyped) throws DBCException {
        try (JDBCSession session = openSession(monitor, DBCExecutionPurpose.UTIL, "Set active catalog")) {
            JDBCUtils.executeSQL(session, "USE " + GenericUtils.getObjectIdentifier(getDataSource(), catalogName, isTyped));
            activeCatalogName = catalogName;
        } catch (SQLException e) {
            throw new DBCException("Failed to set active catalog to " + catalogName, e, this);
        }
    }

    /**
     * By the name the source holds, with its own statement: the generic code uses the driver's {@code setCatalog}. Before the
     * generic code, which gives the schema: USE would replace it. A catalog that cannot be set (detached since) is not kept:
     * the record is what the session says.
     */
    @Override
    public void initDefaultsFrom(@NotNull DBRProgressMonitor monitor, @NotNull GenericExecutionContext context) throws DBCException {
        // Taken first: Invalidate/Reconnect reopens a session from itself
        String catalogName = context instanceof DuckDBExecutionContext duckDBContext ? duckDBContext.activeCatalogName : null;
        if (!CommonUtils.isEmpty(catalogName)) {
            try {
                useCatalog(monitor, catalogName, false);
            } catch (DBCException e) {
                log.warn("Error taking over the active catalog", e);
            }
        }
        try {
            super.initDefaultsFrom(monitor, context);
        } catch (DBCException e) {
            log.warn("Error initializing defaults from context", e);
        }

        activeCatalogName = null;
        try {
            refreshDefaults(monitor, false);
        } catch (DBException e) {
            throw new DBCException(e.getMessage(), e, this);
        }
    }

    @NotNull
    @Override
    public DBCCachedContextDefaults getCachedDefault() {
        return new DBCCachedContextDefaults(activeCatalogName, getDefaultSchemaCached());
    }
}