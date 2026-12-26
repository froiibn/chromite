/*
 * Chromite - Database Workbench
 * Copyright (C) 2026 Chromite contributors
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
package com.seizia.chromite.ui.swing;

import com.seizia.chromite.Log;
import com.seizia.chromite.ext.postgresql.PostgreConstants;
import com.seizia.chromite.ext.postgresql.model.PostgreDataSource;
import com.seizia.chromite.model.DBPDataSource;
import com.seizia.chromite.model.DBUtils;
import com.seizia.chromite.model.exec.DBCCachedContextDefaults;
import com.seizia.chromite.model.exec.DBCException;
import com.seizia.chromite.model.exec.DBCExecutionContext;
import com.seizia.chromite.model.exec.DBCExecutionContextDefaults;
import com.seizia.chromite.model.exec.DBCExecutionPurpose;
import com.seizia.chromite.model.exec.DBCSession;
import com.seizia.chromite.model.exec.DBCTransactionManager;
import com.seizia.chromite.model.exec.DBExecUtils;
import com.seizia.chromite.model.messages.ModelMessages;
import com.seizia.chromite.model.runtime.DBRProgressMonitor;
import com.seizia.chromite.model.struct.DBSObject;
import com.seizia.chromite.model.struct.DBSObjectContainer;
import com.seizia.chromite.ui.swing.internal.SettingsMessages;
import com.seizia.chromite.ui.swing.internal.ToolsMessages;
import org.eclipse.osgi.util.NLS;
import org.jkiss.code.NotNull;
import org.jkiss.code.Nullable;
import org.jkiss.dbeaver.DBException;
import org.jkiss.utils.CommonUtils;

import java.sql.Connection;

/**
 * 쿼리에 적힌 DB·스키마(Query Library 머리말)로 세션을 옮기고, 실제로 그곳인지 확인한다. 아니면 아무 문장도 보내지 않게 오류를 낸다.
 *
 * 설계:
 * <ul>
 *     <li>옮기기는 모델({@link DBExecUtils#setExecutionContextDefaults})이 하고 여기서는 서버가 알려 주는 지금 이름과 비교한다. 바꿀 수 없는 단계의
 *     이름(SQL Server의 스키마)이나 조용히 무시되는 이름(PostgreSQL 시스템 스키마)은 모델이 오류를 내지 않기 때문이다.</li>
 *     <li>이름은 글자 그대로 비교하고, 대소문자만 다르면 모델이 같은 개체로 찾을 때만 같다고 본다(SQL Server, Windows의 MySQL). 대소문자를
 *     무시하고 비교하면 PostgreSQL의 {@code Sales}와 {@code sales}가 같은 DB로 보였다.</li>
 *     <li>일반 JDBC 드라이버의 문맥은 스키마 이름을 카탈로그 이름으로 알리는 때가 있어, 다르게 보이면 JDBC 연결에 한 번 더 묻는다.</li>
 *     <li>그 단계가 없는 연결(SQLite, Oracle의 Database 칸)은 이름을 보지 않는다. 머리말의 칸도 쓰지 않는다고 보인다. 스키마가 없고 DB가 있는
 *     연결(MySQL)에 Schema만 적힌 쿼리는 그 이름이 지금 DB일 때만 실행한다.</li>
 *     <li>거절하면 세션을 처음 있던 DB·스키마로 되돌린다.</li>
 * </ul>
 *
 * 변경 이력:
 * - 2026-12-26 최초 작성: {@code QueryParameterBinder.applyDefaults}에서 옮겨 와 확인을 더함. 전에는 찾지 못한 DB를 조용히 넘겨 쿼리가 세션이
 *   있던 DB에서 실행됐다 (앱 변경 727, docs/chromite/swing-query-library.md "머리말 DB를 쓸 수 없을 때")
 */
final class QueryDefaults {

    private static final Log log = Log.getLog(QueryDefaults.class);

    private QueryDefaults() {
    }

    /**
     * Makes the query's database/schema the default of the execution context, as the database combo of a query window does.
     * A window that shares a main context is in that database's main context already on PostgreSQL, and elsewhere in a
     * session of its own ({@code SqlEditorPanel.getRunContext}): the shared session is not moved. Job thread.
     *
     * @throws DBException the session is not in that database/schema: nothing may be sent. It is where it was before.
     */
    static void apply(
        @NotNull DBRProgressMonitor monitor,
        @NotNull DBCExecutionContext context,
        @Nullable String database,
        @Nullable String schema
    ) throws DBException {
        DBCExecutionContextDefaults<?, ?> defaults = context.getContextDefaults();
        if (database == null && schema == null || defaults == null) {
            return;
        }
        refresh(monitor, defaults);
        DBCCachedContextDefaults before = defaults.getCachedDefault();
        if ((database == null || database.equals(before.catalogName())) && (schema == null || schema.equals(before.schemaName()))) {
            return;
        }
        DBPDataSource dataSource = context.getDataSource();
        DBSObject catalog = defaults.getDefaultCatalog();
        String catalogName = catalog != null ? catalog.getName() : before.catalogName();
        try {
            DBExecUtils.setExecutionContextDefaults(monitor, dataSource, context,
                database != null ? database : catalogName, catalogName, schema);
            refresh(monitor, defaults);
            check(monitor, context, defaults, database, schema);
        } catch (DBException e) {
            restore(monitor, context, defaults, before);
            throw refusal(dataSource, database, e);
        }
    }

    /**
     * The error of a run that is not sent because its database or schema can't be used.
     *
     * @param database the database asked for, or null if only a schema was
     */
    @NotNull
    static DBException refusal(@NotNull DBPDataSource dataSource, @Nullable String database, @NotNull DBException reason) {
        log.debug("Query not run: its database or schema can't be used", reason); //$NON-NLS-1$
        String message = NLS.bind(ToolsMessages.library_run_refused, ErrorText.describe(reason));
        if (database != null && dataSource instanceof PostgreDataSource postgres
            && postgres.getAvailableInstances().stream().noneMatch(instance -> instance.getName().equals(database))
            && !CommonUtils.getBoolean(postgres.getContainer().getConnectionConfiguration()
                .getProviderProperty(PostgreConstants.PROP_SHOW_NON_DEFAULT_DB), false)) {
            // The connection lists its own database only: another one may well exist on the server
            message += "\n" + NLS.bind(ToolsMessages.library_run_refused_hidden, SettingsMessages.postgresql_show_non_default); //$NON-NLS-1$
        }
        return new DBException(message);
    }

    private static void check(
        @NotNull DBRProgressMonitor monitor,
        @NotNull DBCExecutionContext context,
        @NotNull DBCExecutionContextDefaults<?, ?> defaults,
        @Nullable String database,
        @Nullable String schema
    ) throws DBException {
        DBSObjectContainer root = DBUtils.getAdapter(DBSObjectContainer.class, context.getDataSource());
        DBCCachedContextDefaults now = defaults.getCachedDefault();
        if (database != null && !isSame(monitor, root, database, now.catalogName())) {
            String reported = readName(monitor, context, true);
            String actual = reported != null ? reported : now.catalogName();
            if (actual != null && !isSame(monitor, root, database, reported)) {
                throw new DBException(NLS.bind(ModelMessages.error_default_database_not_changed, database, actual));
            }
        }
        if (schema == null) {
            return;
        }
        if (now.schemaName() == null && !defaults.supportsSchemaChange() && now.catalogName() != null && database == null) {
            // A server without schemas (MySQL): the name can only mean a database
            if (!isSame(monitor, root, schema, now.catalogName())) {
                throw new DBException(NLS.bind(ModelMessages.error_default_database_not_changed, schema, now.catalogName()));
            }
            return;
        }
        DBSObjectContainer schemas = defaults.getDefaultCatalog() instanceof DBSObjectContainer container ? container : root;
        if (!isSame(monitor, schemas, schema, now.schemaName())) {
            // In manual commit the read could begin a transaction (PostgreSQL) that a refused run would leave open
            DBCTransactionManager transactions = DBUtils.getTransactionManager(context);
            String reported = transactions == null || transactions.isAutoCommit() ? readName(monitor, context, false) : null;
            String actual = reported != null ? reported : now.schemaName();
            if (actual != null && !isSame(monitor, schemas, schema, reported)) {
                throw new DBException(NLS.bind(ModelMessages.error_default_schema_not_changed, schema, actual));
            }
        }
    }

    /**
     * Whether the session's name is the one asked for: spelled the same, or the same object of a server that ignores case.
     */
    private static boolean isSame(
        @NotNull DBRProgressMonitor monitor,
        @Nullable DBSObjectContainer container,
        @NotNull String requested,
        @Nullable String actual
    ) throws DBException {
        if (requested.equals(actual)) {
            return true;
        }
        if (container == null || !requested.equalsIgnoreCase(actual)) {
            return false;
        }
        DBSObject object = DBExecUtils.findDefaultObject(monitor, container, requested);
        return object != null && object.getName().equals(actual);
    }

    /**
     * The current database or schema as the JDBC connection reports it, or null when it does not.
     */
    @Nullable
    private static String readName(@NotNull DBRProgressMonitor monitor, @NotNull DBCExecutionContext context, boolean database) {
        try (DBCSession session = context.openSession(monitor, DBCExecutionPurpose.META, "Read current database")) { //$NON-NLS-1$
            if (session instanceof Connection connection) {
                return CommonUtils.nullIfEmpty(database ? connection.getCatalog() : connection.getSchema());
            }
        } catch (Exception | LinkageError e) {
            // Also a driver older than JDBC 4.1 (getSchema)
            log.debug("Can't read the current database or schema", e); //$NON-NLS-1$
        }
        return null;
    }

    /**
     * Reads the session's current database and schema: the user's statements may have changed them. When that fails (an
     * aborted transaction) the names known before are compared.
     */
    private static void refresh(@NotNull DBRProgressMonitor monitor, @NotNull DBCExecutionContextDefaults<?, ?> defaults) {
        try {
            defaults.refreshDefaults(monitor, false);
        } catch (DBException e) {
            log.debug("Can't read the session's database and schema", e); //$NON-NLS-1$
        }
    }

    /**
     * Puts the session back where it was before a run that is refused after it moved.
     */
    private static void restore(
        @NotNull DBRProgressMonitor monitor,
        @NotNull DBCExecutionContext context,
        @NotNull DBCExecutionContextDefaults<?, ?> defaults,
        @NotNull DBCCachedContextDefaults before
    ) {
        DBCCachedContextDefaults now = defaults.getCachedDefault();
        if (now.equals(before)) {
            return;
        }
        try {
            DBExecUtils.setExecutionContextDefaults(monitor, context.getDataSource(), context,
                before.catalogName(), now.catalogName(), defaults.supportsSchemaChange() ? before.schemaName() : null);
            refresh(monitor, defaults);
        } catch (DBException e) {
            log.warn("Can't put the session back in its database and schema", e); //$NON-NLS-1$
        }
    }
}
