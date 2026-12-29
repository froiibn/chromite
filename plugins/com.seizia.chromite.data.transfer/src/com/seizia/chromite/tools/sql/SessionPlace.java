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
import com.seizia.chromite.model.DBPDataSourceContainer;
import com.seizia.chromite.model.DBUtils;
import com.seizia.chromite.model.connection.DBPConnectionConfiguration;
import com.seizia.chromite.model.connection.DBPDriverConfigurationType;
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
import com.seizia.chromite.registry.DataSourceDescriptor;
import com.seizia.chromite.tools.transfer.internal.DTMessages;
import org.eclipse.osgi.util.NLS;
import org.jkiss.code.NotNull;
import org.jkiss.code.Nullable;
import org.jkiss.dbeaver.DBException;
import org.jkiss.utils.CommonUtils;

import java.sql.Connection;
import java.util.Set;

/**
 * 세션이 문장을 실행할 DB·스키마(Query Library 머리말, SQL 스크립트 작업, 쿼리를 읽는 데이터 전송 작업). 세션을 그곳으로 옮기거나 그곳에 있는지 확인하고, 아니면 아무 문장도 보내지
 * 않게 오류를 낸다. null인 칸은 정하지 않은 것이라 보지 않는다.
 *
 * 설계:
 * <ul>
 *     <li>옮기기는 모델({@link DBExecUtils#setExecutionContextDefaults})이 하고 여기서는 서버가 알려 주는 지금 이름과 비교한다. 바꿀 수 없는 단계의
 *     이름(SQL Server의 스키마)이나 조용히 무시되는 이름(PostgreSQL 시스템 스키마)은 모델이 오류를 내지 않기 때문이다.</li>
 *     <li>이름은 글자 그대로 비교하고, 대소문자만 다르면 모델이 같은 개체로 찾을 때만 같다고 본다(SQL Server, Windows의 MySQL). 대소문자를
 *     무시하고 비교하면 PostgreSQL의 {@code Sales}와 {@code sales}가 같은 DB로 보였다.</li>
 *     <li>DB는 모델이 서버에서 읽은 이름이 이긴다. 드라이버에는 모델이 DB를 모르거나, 일반 JDBC 연결의 문맥이 스키마 이름을 DB 이름으로 알린 때만 묻는다.
 *     MySQL 드라이버는 문장으로 보낸 {@code USE}를 몰라 전의 DB를 답한다. 그래서 MySQL·MariaDB·TiDB에서는 드라이버에 묻지 않는다: 모델이 이름을 모르면 세션이
 *     어느 DB에도 있지 않은 것이고(쓰던 DB를 지움), 서버가 답하지 않으면 전에 알던 이름으로 짐작하지 않고 거절한다.</li>
 *     <li>그 단계가 없는 연결(SQLite, Oracle의 Database 칸)은 이름을 보지 않는다. 머리말의 칸도 쓰지 않는다고 보인다. 스키마가 없고 DB가 있는
 *     연결(MySQL)에 Schema만 적힌 쿼리는 그 이름이 지금 DB일 때만 실행한다.</li>
 *     <li>거절하면 세션을 처음 있던 DB·스키마로 되돌린다.</li>
 *     <li>이름이 없는 단계는 "아무 데나"가 아니다. 세션이 그 단계의 어딘가에 있으면({@link #findUnchosen}) 사용자나 앞의 스크립트가 옮긴 것이다. MySQL의 세션은
 *     DB에서 나올 수 없으므로(그런 문장이 없음) 부르는 쪽은 DB 없이 돌릴 수 없고 거절해야 한다.</li>
 * </ul>
 *
 * 변경 이력:
 * - 2026-12-26 최초 작성: SQL 스크립트 작업도 쓰도록 {@code QueryDefaults}에서 옮김. 옮기지 않고 확인만 하는 {@link #check}와 실행 뒤에 되돌리는
 *   {@link #putBack}을 더함 (작업 742, docs/chromite/swing-database-tasks.md "스크립트가 도는 세션과 DB")
 * - 2026-12-29 드라이버가 기억하던 DB와 같기만 해도 통과하던 것을 고침({@link #readDatabase}): 사용자가 {@code USE}로 옮긴 세션에서 작업의 스크립트가
 *   다른 DB에 썼다 (작업 1219, 같은 문서 같은 절)
 * - 2026-12-29 {@link #findUnchosen}, {@link #isWithoutDatabase}: 작업에도 연결에도 DB가 없으면 {@link #check}가 아무것도 보지 않고 통과해, 단일 연결의
 *   작업이 세션이 있던 DB에 썼다 (작업 1237, 같은 문서 같은 절)
 * - 2026-12-29 쿼리를 내보내는 작업도 쓰도록 {@link #withStart}와 {@link #findMismatch}로 묶음 (작업 1241, docs/chromite/swing-data-transfer.md
 *   "저장된 쿼리가 읽는 DB")
 */
public record SessionPlace(@Nullable String database, @Nullable String schema) {

    private static final Log log = Log.getLog(SessionPlace.class);

    // The dialects of the MySQL model, whose sessions are asked with SELECT DATABASE()
    private static final Set<String> MYSQL_DIALECT_IDS = Set.of("mysql", "tidb"); //$NON-NLS-1$ //$NON-NLS-2$

    private static final String SQL_SERVER_DIALECT_ID = "sqlserver"; //$NON-NLS-1$

    public static final SessionPlace NOT_SET = new SessionPlace(null, null);

    /**
     * A session that is not where the statements of a task start.
     *
     * @param actual where it is
     * @param start  where the statements start, or null when neither the task nor the connection says it
     */
    public record Mismatch(@NotNull SessionPlace actual, @Nullable SessionPlace start) {
    }

    /**
     * This place, and what it does not name from the connection's default database and schema, which are known while it is
     * connected.
     */
    @NotNull
    public SessionPlace withStart(@NotNull DBPDataSourceContainer container) {
        DBCCachedContextDefaults start = getStartDefaults(container);
        if (start == null || isOtherDatabase(container)) {
            return this;
        }
        return new SessionPlace(start.catalogName(), schema != null ? schema : start.schemaName());
    }

    /**
     * Whether this place names another database than the connection's default one: its default schema is not known.
     */
    private boolean isOtherDatabase(@NotNull DBPDataSourceContainer container) {
        DBCCachedContextDefaults start = getStartDefaults(container);
        return database != null && (start == null || !database.equals(start.catalogName()));
    }

    @Nullable
    private static DBCCachedContextDefaults getStartDefaults(@NotNull DBPDataSourceContainer container) {
        return container instanceof DataSourceDescriptor descriptor ? descriptor.getStartDefaults() : null;
    }

    /**
     * Compares a session that must not be moved, the user's too, with the place a task names, completed by the connection's
     * default one. A level that neither names must be empty in the session: any other place was chosen by somebody else.
     * Job thread.
     *
     * @return null when the statements of the task may run in the session
     * @throws DBCException the server does not tell where the session is
     */
    @Nullable
    public Mismatch findMismatch(@NotNull DBRProgressMonitor monitor, @NotNull DBCExecutionContext context) throws DBException {
        DBPDataSourceContainer container = context.getDataSource().getContainer();
        SessionPlace start = withStart(container);
        SessionPlace unchosen;
        try {
            start.check(monitor, context);
            unchosen = start.findUnchosen(monitor, context, isOtherDatabase(container));
        } catch (DBCException e) {
            throw e;
        } catch (DBException e) {
            return new Mismatch(read(monitor, context), start);
        }
        return unchosen == null ? null : new Mismatch(unchosen, null);
    }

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
        readPlace(monitor, context, defaults);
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
            readPlace(monitor, context, defaults);
            compare(monitor, context, defaults);
        } catch (DBException e) {
            restore(monitor, context, defaults, before);
            throw e;
        }
    }

    /**
     * Refuses a session that is not in this database/schema, without moving it. A level this place does not name is not
     * compared: see {@link #findUnchosen}. Job thread.
     *
     * @throws DBException the session is somewhere else, or the server does not tell where (a {@code DBCException}): nothing
     *                     may be sent
     */
    private void check(@NotNull DBRProgressMonitor monitor, @NotNull DBCExecutionContext context) throws DBException {
        DBCExecutionContextDefaults<?, ?> defaults = context.getContextDefaults();
        if (defaults == null) {
            return;
        }
        readPlace(monitor, context, defaults);
        if (!isNamed(defaults.getCachedDefault())) {
            compare(monitor, context, defaults);
        }
    }

    /**
     * Where the session is at a level that this place does not name: a statement of the user or of an earlier script put it
     * there. Call after {@link #check}, which reads the session's place. Job thread.
     *
     * @param anySchema this place names a database whose default schema is not known: a missing schema says nothing
     * @return the database, or the database and schema when only the schema is not named; null when there is no such level
     */
    @Nullable
    private SessionPlace findUnchosen(
        @NotNull DBRProgressMonitor monitor,
        @NotNull DBCExecutionContext context,
        boolean anySchema
    ) throws DBException {
        DBCExecutionContextDefaults<?, ?> defaults = context.getContextDefaults();
        if (defaults == null) {
            return null;
        }
        DBCCachedContextDefaults now = defaults.getCachedDefault();
        // A schema named on a server without schemas (MySQL) is the database, which check() compared
        if (database == null && (schema == null || now.schemaName() != null)) {
            String actual = now.catalogName();
            if (actual == null && SQL_SERVER_DIALECT_ID.equals(context.getDataSource().getSQLDialect().getDialectId())) {
                // Always in a database: the model could not read which
                actual = readDatabase(monitor, context, null);
            }
            if (actual != null) {
                return new SessionPlace(actual, null);
            }
        }
        return schema == null && !anySchema && now.schemaName() != null ? new SessionPlace(now.catalogName(), now.schemaName()) : null;
    }

    /**
     * Whether a session starts in no database (MySQL) on a connection whose start place names none: a connected one, or one
     * whose settings name no database either. Does not connect.
     */
    public static boolean isWithoutDatabase(@NotNull DBPDataSourceContainer container) {
        if (!MYSQL_DIALECT_IDS.contains(container.getScriptDialect().getId())) {
            return false;
        }
        DBPConnectionConfiguration configuration = container.getConnectionConfiguration();
        return container.isConnected() || configuration.getConfigurationType() != DBPDriverConfigurationType.URL
            && CommonUtils.isEmpty(configuration.getDatabaseName())
            && CommonUtils.isEmpty(configuration.getBootstrap().getDefaultCatalogName());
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
            String actual = readDatabase(monitor, context, now.catalogName());
            if (actual == null ? isMySQL(context) : !isSame(monitor, root, database, actual)) {
                throw notInDatabase(database, actual);
            }
        }
        if (schema == null) {
            return;
        }
        if (now.schemaName() == null && !defaults.supportsSchemaChange() && database == null
            && (now.catalogName() != null || isMySQL(context))
        ) {
            // A server without schemas (MySQL): the name can only mean a database
            if (!isSame(monitor, root, schema, now.catalogName())) {
                throw notInDatabase(schema, now.catalogName());
            }
            return;
        }
        DBSObjectContainer schemas = defaults.getDefaultCatalog() instanceof DBSObjectContainer container ? container : root;
        if (!isSame(monitor, schemas, schema, now.schemaName())) {
            String reported = readSchema(monitor, context);
            String actual = reported != null ? reported : now.schemaName();
            if (actual != null && !isSame(monitor, schemas, schema, reported)) {
                throw new DBException(NLS.bind(ModelMessages.error_default_schema_not_changed, schema, actual));
            }
        }
    }

    @NotNull
    private static DBException notInDatabase(@NotNull String requested, @Nullable String actual) {
        return new DBException(NLS.bind(ModelMessages.error_default_database_not_changed, requested,
            actual != null ? actual : DTMessages.sql_script_task_no_database));
    }

    private static boolean isMySQL(@NotNull DBCExecutionContext context) {
        return MYSQL_DIALECT_IDS.contains(context.getDataSource().getSQLDialect().getDialectId());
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
     * The session's database when the model's name is not the one asked for. The model read its name from the server; only a
     * generic connection's can be the session's schema instead, and then the driver tells the database. In general the driver's
     * answer must not count: Connector/J keeps the database it was told and does not notice a {@code USE}.
     *
     * @param known the database as the model read it, or null when it does not know (MySQL: when the session is in none)
     */
    @Nullable
    private static String readDatabase(
        @NotNull DBRProgressMonitor monitor,
        @NotNull DBCExecutionContext context,
        @Nullable String known
    ) throws DBException {
        if (isMySQL(context) || known != null && !known.equals(readSchema(monitor, context))) {
            return known;
        }
        String reported = readName(monitor, context, true);
        return reported != null ? reported : known;
    }

    /**
     * The driver's current schema; null in manual commit, where the read could begin a transaction (PostgreSQL) that a
     * refused run would leave open.
     */
    @Nullable
    private static String readSchema(@NotNull DBRProgressMonitor monitor, @NotNull DBCExecutionContext context) throws DBException {
        DBCTransactionManager transactions = DBUtils.getTransactionManager(context);
        return transactions == null || transactions.isAutoCommit() ? readName(monitor, context, false) : null;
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
     * {@link #refresh} before a decision whether to run. MySQL must answer: the name known before may be another database than
     * the one a {@code USE} moved the session to. PostgreSQL's session can't leave its database.
     */
    private static void readPlace(
        @NotNull DBRProgressMonitor monitor,
        @NotNull DBCExecutionContext context,
        @NotNull DBCExecutionContextDefaults<?, ?> defaults
    ) throws DBException {
        if (isMySQL(context)) {
            defaults.refreshDefaults(monitor, false);
        } else {
            refresh(monitor, defaults);
        }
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
