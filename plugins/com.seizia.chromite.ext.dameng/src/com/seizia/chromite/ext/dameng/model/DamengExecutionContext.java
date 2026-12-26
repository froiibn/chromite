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

package com.seizia.chromite.ext.dameng.model;

import org.jkiss.code.NotNull;
import org.jkiss.dbeaver.DBException;
import com.seizia.chromite.Log;
import com.seizia.chromite.model.DBUtils;
import com.seizia.chromite.model.connection.DBPConnectionBootstrap;
import com.seizia.chromite.model.exec.*;
import com.seizia.chromite.model.exec.jdbc.JDBCSession;
import com.seizia.chromite.model.impl.jdbc.JDBCExecutionContext;
import com.seizia.chromite.model.impl.jdbc.JDBCRemoteInstance;
import com.seizia.chromite.model.impl.jdbc.JDBCUtils;
import com.seizia.chromite.model.runtime.DBRProgressMonitor;
import com.seizia.chromite.model.struct.DBSObject;
import com.seizia.chromite.model.struct.rdb.DBSCatalog;
import org.jkiss.utils.CommonUtils;

import java.sql.SQLException;

/**
 * @author Shengkai Bai
 *
 * 변경 이력:
 * - 2026-12-27 {@link #setCurrentSchemaFrom} 추가. Invalidate/Reconnect는 세션을 자기 자신에서 다시 여는데, {@link #setDefaultSchema}는 이미 그
 *   스키마라고 보고 문장을 보내지 않아 표시와 다른 스키마에서 실행했다 (작업 794, docs/chromite/swing-sql-editor-session-ui.md
 *   "이름만 옮기던 데이터 소스")
 */
public class DamengExecutionContext extends JDBCExecutionContext implements DBCExecutionContextDefaults<DBSCatalog, DamengSchema> {
    private static final Log log = Log.getLog(DamengExecutionContext.class);

    private String activeSchemaName;

    public DamengExecutionContext(JDBCRemoteInstance instance, String purpose) {
        super(instance, purpose);
    }

    @Override
    public DBSCatalog getDefaultCatalog() {
        return null;
    }

    @Override
    public DamengSchema getDefaultSchema() {
        return activeSchemaName == null ? null : (DamengSchema) getDataSource().getSchemaCache().getCachedObject(activeSchemaName);
    }

    @Override
    public boolean supportsCatalogChange() {
        return false;
    }

    @Override
    public boolean supportsSchemaChange() {
        return true;
    }

    @Override
    public void setDefaultCatalog(DBRProgressMonitor monitor, DBSCatalog catalog, DamengSchema schema) throws DBCException {
        throw new DBCFeatureNotSupportedException();
    }

    @Override
    public void setDefaultSchema(DBRProgressMonitor monitor, DamengSchema schema) throws DBCException {
        final DamengSchema oldSelectedEntity = getDefaultSchema();
        if (schema == null || oldSelectedEntity == schema) {
            return;
        }
        setCurrentSchema(monitor, schema.getName());
        activeSchemaName = schema.getName();
    }

    @Override
    public boolean refreshDefaults(DBRProgressMonitor monitor, boolean useBootstrapSettings) throws DBException {
        try (JDBCSession session = openSession(monitor, DBCExecutionPurpose.META, "Query active schema")) {
            if (useBootstrapSettings) {
                DBPConnectionBootstrap bootstrap = getBootstrapSettings();
                String bootstrapSchemaName = bootstrap.getDefaultSchemaName();
                if (!CommonUtils.isEmpty(bootstrapSchemaName) && !bootstrapSchemaName.equals(activeSchemaName)) {
                    setCurrentSchema(monitor, bootstrap.getDefaultSchemaName());
                }
            }
            this.activeSchemaName = JDBCUtils.queryString(session, "SELECT SYS_CONTEXT( 'USERENV', 'CURRENT_SCHEMA' ) FROM DUAL");
        } catch (Exception e) {
            throw new DBCException(e, this);
        }

        return true;
    }

    @NotNull
    @Override
    public DamengDataSource getDataSource() {
        return (DamengDataSource) super.getDataSource();
    }

    @Override
    public DamengExecutionContext getContextDefaults() {
        return this;
    }

    /**
     * Gives this session the current schema of another session of the connection by the name that session holds: the schema
     * list may not hold it, and Invalidate/Reconnect reopens a session from itself. A schema that cannot be set is not
     * kept: the session's own one is read.
     */
    void setCurrentSchemaFrom(@NotNull DBRProgressMonitor monitor, @NotNull DamengExecutionContext source) throws DBException {
        String schemaName = source.activeSchemaName;
        activeSchemaName = null;
        if (!CommonUtils.isEmpty(schemaName)) {
            try {
                setCurrentSchema(monitor, schemaName);
                return;
            } catch (DBCException e) {
                log.warn("Can't set current schema '" + schemaName + "': " + e.getMessage());
            }
        }
        refreshDefaults(monitor, false);
    }

    private void setCurrentSchema(DBRProgressMonitor monitor, String activeSchemaName) throws DBCException {
        DBSObject oldDefaultSchema = getDefaultSchema();
        try (JDBCSession session = openSession(monitor, DBCExecutionPurpose.UTIL, TASK_TITLE_SET_SCHEMA)) {
            JDBCUtils.executeSQL(session, "SET SCHEMA " + DBUtils.getQuotedIdentifier(session.getDataSource(), activeSchemaName));
            this.activeSchemaName = activeSchemaName;
            DBSObject newDefaultSchema = getDefaultSchema();
            DBUtils.fireObjectSelectionChange(oldDefaultSchema, newDefaultSchema, this);
        } catch (SQLException e) {
            throw new DBCException(e, this);
        }
    }

    @NotNull
    @Override
    public DBCCachedContextDefaults getCachedDefault() {
        return new DBCCachedContextDefaults(null, activeSchemaName);
    }
}
