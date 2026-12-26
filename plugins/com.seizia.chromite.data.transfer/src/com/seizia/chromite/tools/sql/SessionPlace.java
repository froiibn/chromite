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
package com.seizia.chromite.tools.sql;

import com.seizia.chromite.Log;
import com.seizia.chromite.model.DBPDataSource;
import com.seizia.chromite.model.DBUtils;
import com.seizia.chromite.model.exec.DBCCachedContextDefaults;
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
import org.eclipse.osgi.util.NLS;
import org.jkiss.code.NotNull;
import org.jkiss.code.Nullable;
import org.jkiss.dbeaver.DBException;
import org.jkiss.utils.CommonUtils;

import java.sql.Connection;

/**
 * 세션이 문장을 실행할 DB·스키마(Query Library 머리말, SQL 스크립트 작업). 세션을 그곳으로 옮기거나 그곳에 있는지 확인하고, 아니면 아무 문장도 보내지
 * 않게 오류를 낸다. null인 칸은 정하지 않은 것이라 보지 않는다.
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
 * - 2026-12-26 최초 작성: SQL 스크립트 작업도 쓰도록 {@code QueryDefaults}에서 옮김. 옮기지 않고 확인만 하는 {@link #check}와 실행 뒤에 되돌리는
 *   {@link #putBack}을 더함 (작업 742, docs/chromite/swing-database-tasks.md "스크립트가 도는 세션과 DB")
 */
public record SessionPlace(@Nullable String database, @Nullable String schema) {

    private static final Log log = Log.getLog(SessionPlace.class);

    public static final SessionPlace NOT_SET = new SessionPlace(null, null);

    /**
     * {@code database.schema}, one of them, or an empty string.
     */
    @NotNull
    public String getDisplayName() {
        return database == null || schema == null ? CommonUtils.notEmpty(database) + CommonUtils.notEmpty(schema) : database + "." + schema; //$NON-NLS-1$
    }

    /**
     * Makes this database/schema the default of the execution context, as the database combo of a query window does. The
     * session moves: only for a session of the caller's own. Job thread.
     *
     * @throws DBException the session is not in that database/schema: nothing may be sent. It is where it was before.
     */
    public void apply(@NotNull DBRProgressMonitor monitor, @NotNull DBCExecutionContext context) throws DBException {
        DBCExecutionContextDefaults<?, ?> defaults = context.getContextDefaults();
        if (database == null && schema == null || defaults == null) {
            return;
        }
        refresh(monitor, defaults);
        DBCCachedContextDefaults before = defaults.getCachedDefault();
        if (isNamed(before)) {
            return;
        }
        DBPDataSource dataSource = context.getDataSource();
        DBSObject catalog = defaults.getDefaultCatalog();
        String catalogName = catalog != null ? catalog.getName() : before.catalogName();
        try {
            DBExecUtils.setExecutionContextDefaults(monitor, dataSource, context,
                database != null ? database : catalogName, catalogName, schema);
            refresh(monitor, defaults);
            compare(monitor, context, defaults);
        } catch (DBException e) {
            restore(monitor, context, defaults, before);
            throw e;
        }
    }

    /**
     * Refuses a session that is not in this database/schema, without moving it. Job thread.
     *
     * @throws DBException the session is somewhere else: nothing may be sent
     */
    public void check(@NotNull DBRProgressMonitor monitor, @NotNull DBCExecutionContext context) throws DBException {
        DBCExecutionContextDefaults<?, ?> defaults = context.getContextDefaults();
        if (database == null && schema == null || defaults == null) {
            return;
        }
        refresh(monitor, defaults);
        if (!isNamed(defaults.getCachedDefault())) {
            compare(monitor, context, defaults);
        }
    }

    /**
     * Where the session is now, as the server says. Job thread.
     */
    @NotNull
    public static SessionPlace read(@NotNull DBRProgressMonitor monitor, @NotNull DBCExecutionContext context) {
        DBCExecutionContextDefaults<?, ?> defaults = context.getContextDefaults();
        if (defaults == null) {
            return NOT_SET;
        }
        refresh(monitor, defaults);
        DBCCachedContextDefaults now = defaults.getCachedDefault();
        return new SessionPlace(now.catalogName(), now.schemaName());
    }

    /**
     * Puts a session back in this place ({@link #read} before a run) after the statements of the run moved it. Job thread.
     */
    public void putBack(@NotNull DBRProgressMonitor monitor, @NotNull DBCExecutionContext context) {
        DBCExecutionContextDefaults<?, ?> defaults = context.getContextDefaults();
        if (defaults != null) {
            refresh(monitor, defaults);
            restore(monitor, context, defaults, new DBCCachedContextDefaults(database, schema));
        }
    }

    private boolean isNamed(@NotNull DBCCachedContextDefaults now) {
        return (database == null || database.equals(now.catalogName())) && (schema == null || schema.equals(now.schemaName()));
    }

    private void compare(
        @NotNull DBRProgressMonitor monitor,
        @NotNull DBCExecutionContext context,
        @NotNull DBCExecutionContextDefaults<?, ?> defaults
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
