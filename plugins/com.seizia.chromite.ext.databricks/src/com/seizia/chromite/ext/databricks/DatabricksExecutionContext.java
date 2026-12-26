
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
package com.seizia.chromite.ext.databricks;

import org.jkiss.code.NotNull;
import org.jkiss.code.Nullable;
import org.jkiss.dbeaver.DBException;
import com.seizia.chromite.Log;
import com.seizia.chromite.ext.generic.model.GenericCatalog;
import com.seizia.chromite.ext.generic.model.GenericExecutionContext;
import com.seizia.chromite.ext.generic.model.GenericSchema;
import com.seizia.chromite.model.exec.DBCException;
import com.seizia.chromite.model.exec.DBCExecutionPurpose;
import com.seizia.chromite.model.exec.jdbc.JDBCResultSet;
import com.seizia.chromite.model.exec.jdbc.JDBCSession;
import com.seizia.chromite.model.exec.jdbc.JDBCStatement;
import com.seizia.chromite.model.impl.jdbc.JDBCRemoteInstance;
import com.seizia.chromite.model.runtime.DBRProgressMonitor;
import org.jkiss.utils.CommonUtils;

import java.sql.SQLException;

/**
 * Databricks session: its current catalog and schema.
 *
 * 설계: 상위 클래스의 기록은 드라이버의 API가 말한 이름이다. 카탈로그는 서버에 물은 값을 여기에 따로 적는다.
 *
 * 변경 이력:
 * - 2026-12-27 {@link #setDefaultCatalog}: 거절된 카탈로그를 디버그 로그에만 남기지 않고 부른 쪽에 알림. 오류 창이 서버의
 *   이유를 말하지 못했다 (작업 804, 같은 문서 "카탈로그만 바꾼 뒤의 이름")
 * - 2026-12-27 {@link #setDefaultCatalog}: 고른 이름이 아니라 드라이버에서 다시 읽은 이름을 적음 (작업 800, 같은 문서
 *   "카탈로그와 스키마를 둘 다 말하는 드라이버")
 * - 2026-12-27 원본 세션의 카탈로그를 목록의 개체가 아니라 이름으로 받고 스키마도 받음({@link #initDefaultsFrom}). 거절되면 세션의 값을 읽음.
 *   {@link #getDefaultCatalogCached}가 스키마 이름을 카탈로그 이름으로 답하지 않음 (작업 795,
 *   docs/chromite/swing-sql-editor-session-ui.md "세션을 다시 열 때 옛 이름을 남기던 곳")
 */
public class DatabricksExecutionContext extends GenericExecutionContext {

    private static final Log log = Log.getLog(DatabricksExecutionContext.class);

    @Nullable
    private String activeCatalogName;
    @Nullable
    private String activeSchemaName;

    DatabricksExecutionContext(JDBCRemoteInstance instance, String purpose) {
        super(instance, purpose);
    }

    @Nullable
    @Override
    public GenericCatalog getDefaultCatalog() {
        if (CommonUtils.isEmpty(activeCatalogName)) {
            return super.getDefaultCatalog();
        }
        return getDataSource().getCatalog(activeCatalogName);
    }

    @Nullable
    @Override
    public String getDefaultCatalogCached() {
        return CommonUtils.isEmpty(activeCatalogName) ? super.getDefaultCatalogCached() : activeCatalogName;
    }

    /**
     * Gives this session the current catalog and schema of another session of the connection (a session opened again by
     * Invalidate/Reconnect or after it was lost, or a new query window session), by the names that session holds. The
     * record is read from this session.
     */
    @Override
    public void initDefaultsFrom(@NotNull DBRProgressMonitor monitor, @NotNull GenericExecutionContext context) throws DBCException {
        // Taken first: a session is reopened from itself
        DatabricksExecutionContext source = (DatabricksExecutionContext) context;
        String catalogName = source.activeCatalogName;
        String schemaName = source.activeSchemaName;
        activeCatalogName = null;
        activeSchemaName = null;
        try (JDBCSession session = openSession(monitor, DBCExecutionPurpose.UTIL, "Set active catalog and schema")) {
            if (!CommonUtils.isEmpty(catalogName)) {
                session.setCatalog(catalogName);
            }
            if (!CommonUtils.isEmpty(schemaName)) {
                session.setSchema(schemaName);
            }
        } catch (SQLException e) {
            log.warn("Can't set current schema '" + schemaName + "' of catalog '" + catalogName + "': " + e.getMessage());
        }
        try {
            refreshDefaults(monitor, false);
        } catch (DBException e) {
            throw new DBCException(e.getMessage(), e, this);
        }
    }

    @Override
    public void setDefaultCatalog(
        @NotNull DBRProgressMonitor monitor,
        @NotNull GenericCatalog catalog,
        @Nullable GenericSchema schema
    ) throws DBCException {
        super.setDefaultCatalog(monitor, catalog, schema);
        // Read back there: a driver may ignore the change
        activeCatalogName = super.getDefaultCatalogCached();
        // The catalog brings its own schema: not known until the session is asked
        activeSchemaName = null;
    }

    @Override
    public boolean refreshDefaults(@NotNull DBRProgressMonitor monitor, boolean useBootstrapSettings) throws DBException {
        boolean isRefreshed = super.refreshDefaults(monitor, useBootstrapSettings);

        try (JDBCSession session = openSession(monitor, DBCExecutionPurpose.META, "Query current catalog and schema")) {
            try (JDBCStatement dbStat = session.createStatement()) {
                try (JDBCResultSet dbResult = dbStat.executeQuery("SELECT CURRENT_CATALOG(), CURRENT_DATABASE()")) {
                    if (dbResult != null && dbResult.next()) {
                        String currentCatalog = dbResult.getString(1);
                        if (CommonUtils.isNotEmpty(currentCatalog)) {
                            if (!CommonUtils.equalObjects(currentCatalog, activeCatalogName)) {
                                activeCatalogName = currentCatalog;
                                isRefreshed = true;
                            }
                        }
                        activeSchemaName = dbResult.getString(2);
                    }
                }
            } catch (SQLException e) {
                log.debug("Failed to get current catalog and schema", e);
            }
        }

        return isRefreshed;
    }
}
