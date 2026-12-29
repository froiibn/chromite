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
package com.seizia.chromite.ext.postgresql.model;

import org.jkiss.code.NotNull;
import org.jkiss.code.Nullable;
import org.jkiss.dbeaver.DBException;
import com.seizia.chromite.ext.postgresql.PostgreConstants;
import com.seizia.chromite.model.DBUtils;
import com.seizia.chromite.model.connection.DBPConnectionBootstrap;
import com.seizia.chromite.model.exec.*;
import com.seizia.chromite.model.exec.jdbc.JDBCSession;
import com.seizia.chromite.model.exec.jdbc.JDBCStatement;
import com.seizia.chromite.model.exec.jdbc.JDBCTransactionStart;
import com.seizia.chromite.model.impl.jdbc.JDBCExecutionContext;
import com.seizia.chromite.model.impl.jdbc.JDBCUtils;
import com.seizia.chromite.model.runtime.DBRProgressMonitor;
import com.seizia.chromite.model.sql.SQLDialect;
import com.seizia.chromite.model.sql.SQLUtils;
import com.seizia.chromite.model.struct.DBSObject;
import org.jkiss.utils.CommonUtils;

import java.lang.reflect.InvocationTargetException;
import java.sql.Connection;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.ArrayList;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Collectors;

/**
 * PostgreExecutionContext
 *
 * 설계: {@link #refreshDefaults}는 세션의 실제 search_path·현재 스키마를 읽기만 한다. 쿼리 창이 실행 뒤마다 부르므로
 * (docs/chromite/swing-sql-editor-session-ui.md "현재 DB 따라가기") 읽기가 실패해도 알던 값을 지우지 않고, 연결 설정의 역할(SET ROLE)은
 * 세션을 시작할 때만 정한다. 수동 커밋 세션에 트랜잭션이 없을 때는 BEGIN 없이 읽는다: 그냥 읽으면 pgjdbc가 BEGIN을 먼저 보내, 사용자가 커밋한
 * 뒤에도 앱이 연 트랜잭션이 세션에 남아 스냅숏(xmin)과 카탈로그 잠금을 쥔다(앱이 사용자 세션에 묻지 않은 트랜잭션을 여는 것). 기본 스키마를 바꾸는 SET search_path도 같은 까닭으로 BEGIN 없이 보낸다: BEGIN이 앞서면 그 뒤의
 * ROLLBACK이 바뀐 스키마도 되돌려 다음 문장이 다른 스키마의 같은 이름 테이블을 바꾼다. 이미 열린 트랜잭션 안에서는 그 트랜잭션의 일부로 보낸다.
 * <p>
 * 기본 스키마는 OID가 아니라 이름({@code activeSchemaName})으로 기억하고 개체는 메모리에 있는 스키마 목록에서만 찾는다. 세션을 여는 길
 * ({@code PostgreDataSource.initializeContextState}: 연결, Invalidate/Reconnect, 쿼리 창의 새 세션)은 스키마 목록을 읽지 않는다
 * ({@link #refreshDefaults(DBRProgressMonitor, boolean, boolean)}). Invalidate/Reconnect는 인스턴스의 배타 잠금을 쥔 채 이 길을 지나는데, 목록을
 * 읽는 다른 스레드는 목록 캐시의 모니터를 쥔 채 닫힌 메타데이터 세션을 다시 열려고 그 잠금을 기다린다. 목록이 없을 때는 이름만 두고, 목록을
 * 읽으면 {@link #getDefaultSchema}가 다시 묻지 않고 그 이름의 개체를 돌려준다. 쿼리 창이 실행 뒤에 부르는 {@link #refreshDefaults}는 잠금
 * 밖이라 전처럼 목록을 읽는다(다른 세션이 만든 스키마 포함).
 *
 * 변경 이력:
 * - 2026-11-11 refreshDefaults: 읽은 뒤에 값을 바꿈(중단된 트랜잭션에서 읽기 실패 시 활성 스키마가 사라지던 것), SET ROLE은 시작할 때만(앱 변경 #33)
 * - 2026-11-12 setActiveSchema: 서버의 current_schema()가 캐시에 없으면(다른 세션이 만든 스키마) 스키마 목록을 다시 읽음. 그 스키마로
 *   SET search_path 하면 쿼리 창이 예전 스키마(public)를 보였다(앱 변경 #79, docs/chromite/swing-sql-editor-session-ui.md "캐시에 없는 현재 DB")
 * - 2026-11-15 refreshDefaults: 트랜잭션이 없는 수동 커밋 세션에서는 BEGIN 없이 읽음({@link #queryWithoutBegin}). 쿼리 창이 커밋·롤백 뒤,
 *   DDL 뒤 새로 고침 뒤에 기본 스키마를 읽으면 세션이 idle in transaction으로 남아 xmin(VACUUM이 지우지 못함)과 pg_settings 잠금을 쥐었고,
 *   상태 줄은 아무것도 보이지 않았다(앱 변경 #111, docs/chromite/idle-transactions.md "앱이 사용자 세션에 연 트랜잭션")
 * - 2026-11-22 기본 스키마를 이름으로 기억({@code activeSchemaId} 삭제), 세션을 여는 길은 스키마 목록을 읽지 않음, {@link #setDefaultSchemaFrom}.
 *   Invalidate/Reconnect가 배타 잠금을 쥔 채 {@code setActiveSchema}의 목록 읽기에서, 목록을 쥔 채 그 잠금을 기다리던 배경 작업(쿼리 창
 *   자동 완성)과 서로 기다려 연결이 앱을 다시 시작할 때까지 멈췄다(앱 변경 #170, docs/chromite/cancel-busy-connection.md "세션을 다시 열 때의 교착")
 * - 2026-11-28 격리 문맥(쿼리 창의 자기 세션 등)의 DB 바꾸기는 {@code JDBCExecutionContext.reconnectTo}로 다시 연결. 전에는 끊고 다시 연
 *   세션을 쿼리 관리자가 추적하지 않아 그 뒤 트랜잭션이 앱에 보이지 않았고, 문맥은 처음 DB의 문맥 목록에 남았다
 *   (docs/chromite/swing-sql-editor-session-ui.md "자기 세션을 다른 DB로 다시 연결할 때")
 * - 2026-12-26 setSearchPath: 트랜잭션이 없는 수동 커밋 세션에서는 BEGIN 없이 보냄({@link #updateWithoutBegin}). 전에는 첫 ROLLBACK이 고른 스키마를
 *   되돌려 그 뒤의 문장이 기본 스키마에서 돌았다 (작업 742, docs/chromite/swing-database-tasks.md "스크립트가 도는 세션과 DB")
 * - 2026-12-26 {@link #readSearchPath}, {@link #restoreSearchPath}: 에이전트 세션이 앞 호출의 SET search_path 뒤에 제자리로 돌아가려면
 *   세션의 지금 경로가 서버가 쓴 그대로 필요함({@link #computeSearchPath}는 세션이 시작할 때의 경로 앞에 기본 스키마를 놓는다)
 *   (작업 747, docs/chromite/ai-agent.md "호출이 시작하는 DB와 스키마")
 * - 2026-12-29 refreshDefaults: 첫 질의 전의 트랜잭션에는 SELECT를 보내지 않음({@link #readSchemaBeforeFirstQuery}). 세션이 시작할 때의 경로는
 *   한 번만 읽음: 짧은 statement_timeout에서 이 읽기가 끊겨 사용자의 트랜잭션을 중단시켰다. 남은 읽기는 저장점 안에서 함
 *   (작업 1139, docs/chromite/transactions.md "첫 질의 전의 트랜잭션")
 * - 2026-12-29 Chromite: 서버의 이름은 따옴표로 싸인 것처럼 보여도 다시 쌈. 다른 객체를 가리켰다 (작업 869 PR 2,
 *   docs/chromite/model-fixes.md "따옴표로 싸인 것처럼 보이는 이름")
 */
public class PostgreExecutionContext extends JDBCExecutionContext implements DBCExecutionContextDefaults<PostgreDatabase, PostgreSchema> {
    private static final String USER_SCHEMA = "$user"; //$NON-NLS-1$
    private static final Pattern QUOTED_NAME = Pattern.compile("\"[^\"]*+(?:\"\"[^\"]*+)*+\""); //$NON-NLS-1$
    private static final Pattern QUOTED_NAME_LIST = Pattern.compile(QUOTED_NAME + "(?:\\s*,\\s*" + QUOTED_NAME + ")+"); //$NON-NLS-1$ //$NON-NLS-2$
    // What SHOW role says without a SET ROLE
    private static final String NO_ROLE = "none"; //$NON-NLS-1$

    private final List<String> searchPath = new ArrayList<>();
    // The path the session started with as the server gave it, null until it is read
    @Nullable
    private volatile String startSearchPath;
    private String activeUser;
    // The server's current schema (current_schema()) or the schema Chromite put first in search_path
    @Nullable
    private String activeSchemaName;
    private boolean isolatedContext;

    public PostgreExecutionContext(@NotNull PostgreDatabase database, @NotNull String purpose) {
        super(database, purpose);
    }

    @NotNull
    @Override
    public PostgreDataSource getDataSource() {
        return (PostgreDataSource) super.getDataSource();
    }

    @Nullable
    @Override
    public PostgreExecutionContext getContextDefaults() {
        return this;
    }

    @NotNull
    @Override
    public PostgreDatabase getDefaultCatalog() {
        // Get value from cached, used in getCachedDefault()
        return (PostgreDatabase) getOwnerInstance();
    }

    @Nullable
    @Override
    public PostgreSchema getDefaultSchema() {
        // From the schema list in memory only, used in getCachedDefault()
        PostgreDatabase database = getDefaultCatalog();
        if (activeSchemaName != null) {
            PostgreSchema schema = database.schemaCache.getCachedObject(activeSchemaName);
            if (schema != null) {
                return schema;
            }
        }
        if (!database.schemaCache.isFullyCached()) {
            // Not read yet: whether the current schema is listed is not known
            return null;
        }
        // The current schema is not listed (hidden by a filter): the first listed schema of the search path
        for (String schemaName : searchPath) {
            PostgreSchema schema = database.schemaCache.getCachedObject(schemaName);
            if (schema != null) {
                return schema;
            }
        }
        return null;
    }

    /**
     * The name of the default schema: the schema {@link #getDefaultSchema} finds while the schema list is in memory,
     * else the name this session was given (the list is not read yet).
     */
    @Nullable
    private String getDefaultSchemaName() {
        PostgreSchema schema = getDefaultSchema();
        if (schema != null) {
            return schema.getName();
        }
        return getDefaultCatalog().schemaCache.isFullyCached() ? null : activeSchemaName;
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
        @NotNull PostgreDatabase catalog,
        @Nullable PostgreSchema schema
    ) throws DBCException {
        setDefaultCatalog(monitor, catalog, schema, false);
    }

    void setDefaultCatalog(
        @NotNull DBRProgressMonitor monitor,
        @NotNull PostgreDatabase catalog,
        @Nullable PostgreSchema schema,
        boolean force
    ) throws DBCException {
        try {
            catalog.checkInstanceConnection(monitor);

            DBSObject oldInstance = getOwnerInstance();
            boolean catalogChanged = false, schemaChanged = false;
            if (oldInstance != catalog) {
                // Changing catalog means reconnect
                // Change it only for isolated editor contexts
                if (isolatedContext) {
                    reconnectTo(monitor, catalog);
                } else {
                    getDataSource().setActiveDatabase(catalog, this);
                }
                catalogChanged = true;
            }
            if (schema != null) {
                if (catalogChanged && !isolatedContext) {
                    // Catalog has been changed. Get the new one and change schema there
                    PostgreDatabase newInstance = getDataSource().getDefaultInstance();
                    PostgreExecutionContext newContext = (PostgreExecutionContext) newInstance.getDefaultContext(false);
                    newContext.changeDefaultSchema(monitor, schema, true, force);
                } else {
                    schemaChanged = changeDefaultSchema(monitor, schema, true, force);
                }
            }
            if (catalogChanged || schemaChanged) {
                DBUtils.fireObjectSelectionChange(oldInstance, catalog, this);
            }
        } catch (DBException e) {
            throw new DBCException("Error changing default database", e);
        }
    }

    @Override
    public void setDefaultSchema(@NotNull DBRProgressMonitor monitor, @NotNull PostgreSchema schema) throws DBCException {
        setDefaultCatalog(monitor, schema.getDatabase(), schema, false);
    }

    private boolean changeDefaultSchema(
        @NotNull DBRProgressMonitor monitor,
        @NotNull PostgreSchema schema,
        boolean reflect,
        boolean force
    ) throws DBException {
        var oldActiveSchema = getDefaultSchema();
        if (oldActiveSchema != null && oldActiveSchema.getObjectId() == schema.getObjectId() && !force) {
            return false;
        }
        if (schema.isExternal() || schema.isSystem()) {
            return false;
        }

        setSearchPath(monitor, schema.getName());

        if (reflect) {
            DBUtils.fireObjectSelectionChange(oldActiveSchema, schema, this);
        }

        return true;
    }

    @Override
    public boolean refreshDefaults(@NotNull DBRProgressMonitor monitor, boolean useBootstrapSettings) throws DBException {
        return refreshDefaults(monitor, useBootstrapSettings, true);
    }

    /**
     * Reads the session's search path, current schema and user.
     *
     * @param readSchemaList false on the path that opens a session (see the class comment): the schema list is not read,
     *                       the current schema is kept by name until it is
     */
    boolean refreshDefaults(@NotNull DBRProgressMonitor monitor, boolean useBootstrapSettings, boolean readSchemaList) throws DBException {
        // Read first, then replace: a read that fails (a transaction aborted by an error) keeps the values known before
        // instead of leaving no active schema. The query window reads the defaults again after its runs.
        if (!useBootstrapSettings) {
            Connection connection = getConnectionOrNull();
            JDBCTransactionStart start = connection == null ? null : JDBCTransactionStart.get(getDataSource(), connection);
            if (start != null) {
                return start.isPlaceChanged() && readSchemaBeforeFirstQuery(monitor);
            }
        }
        boolean readPath = useBootstrapSettings || startSearchPath == null || !getDataSource().getServerType().isStartSearchPathQuery();
        String searchPathStr = startSearchPath;
        List<String> result;
        Connection idleConnection = getIdleManualCommitConnection();
        if (idleConnection != null) {
            try {
                if (readPath) {
                    List<String> searchPathRow = queryWithoutBegin(idleConnection, getDataSource().getServerType().getSearchPathQuery());
                    searchPathStr = searchPathRow.isEmpty() ? "" : CommonUtils.notEmpty(searchPathRow.getFirst());
                }
                result = queryWithoutBegin(idleConnection, "SELECT current_schema(),session_user");
            } catch (SQLException e) {
                throw new DBCException(e, this);
            }
        } else {
            // Guarded: a failed read must not abort the user's transaction
            try (var session = openSession(monitor, DBCExecutionPurpose.META, "Read context defaults");
                 var guard = SessionStatementGuard.begin(session)
            ) {
                if (readPath) {
                    monitor.subTask("Retrieve active search path");

                    searchPathStr = CommonUtils.notEmpty(JDBCUtils.queryString(
                        session,
                        getDataSource().getServerType().getSearchPathQuery()
                    ));
                }

                monitor.subTask("Retrieve active schema and user");

                result = JDBCUtils.queryStrings(session, "SELECT current_schema(),session_user");
                guard.succeeded();
            } catch (SQLException e) {
                throw new DBCException(e, this);
            }
        }
        this.startSearchPath = searchPathStr;
        this.activeUser = null;
        this.searchPath.clear();
        for (String str : searchPathStr.split(",")) {
            searchPath.add(DBUtils.getUnQuotedIdentifier(getDataSource(), str.trim()));
        }
        setActiveSchema(monitor, result.getFirst(), readSchemaList);
        setActiveUser(result.getLast());

        if (useBootstrapSettings) {
            DBPConnectionBootstrap bootstrap = getBootstrapSettings();
            String bsSchemaName = bootstrap.getDefaultSchemaName();
            if (!CommonUtils.isEmpty(bsSchemaName)) {
                List<String> names = getTypedSchemaNames(bsSchemaName);
                List<String> others = names.subList(1, names.size());
                searchPath.removeAll(others);
                searchPath.addAll(0, others);
                setSearchPath(monitor, names.getFirst());
            }
            // Only when the session starts: a later read of the defaults must not undo the user's own SET ROLE
            setSessionRole(monitor);
        }
        return true;
    }

    /**
     * Reads the current schema of a transaction that has run no query yet. A SELECT would be its first query: SET TRANSACTION
     * would be refused after it, and the snapshot of REPEATABLE READ would be taken. SHOW is none. It gives the path only, so
     * the first schema on it that exists counts, also one the user may not use; the read after the first query corrects that.
     */
    private boolean readSchemaBeforeFirstQuery(@NotNull DBRProgressMonitor monitor) throws DBException {
        if (!getDefaultCatalog().schemaCache.isFullyCached()) {
            // Reading the list may use this session
            return false;
        }
        String user;
        String path;
        try (var session = openSession(monitor, DBCExecutionPurpose.META, "Read context defaults");
             var guard = SessionStatementGuard.begin(session)
        ) {
            path = CommonUtils.notEmpty(JDBCUtils.queryString(session, "SHOW search_path"));
            user = path.contains(USER_SCHEMA) ? JDBCUtils.queryString(session, "SHOW role") : null;
            if (NO_ROLE.equals(user)) {
                user = JDBCUtils.queryString(session, "SHOW session_authorization");
            }
            guard.succeeded();
        } catch (SQLException e) {
            throw new DBCException(e, this);
        }
        String schemaName = null;
        for (String str : path.split(",")) {
            String name = DBUtils.getUnQuotedIdentifier(getDataSource(), str.trim());
            if (name.equals(USER_SCHEMA)) {
                name = user;
            }
            if (name != null && getDefaultCatalog().schemaCache.getCachedObject(name) != null) {
                schemaName = name;
                break;
            }
        }
        this.activeSchemaName = schemaName;
        return true;
    }

    /**
     * The session's pgjdbc connection when it is in manual commit and has no transaction (the server's ReadyForQuery
     * status, no round trip), else null. A query there would make the driver send BEGIN first, and the session would stay
     * idle in transaction after the read, holding a snapshot (xmin) and catalog locks the user never asked for.
     */
    @Nullable
    private Connection getIdleManualCommitConnection() {
        Connection connection = getConnectionOrNull();
        if (connection == null) {
            return null;
        }
        try {
            if (connection.getAutoCommit()) {
                return null;
            }
            Object state = connection.getClass().getMethod("getTransactionState").invoke(connection); //$NON-NLS-1$
            return state != null && "IDLE".equals(state.toString()) ? connection : null; //$NON-NLS-1$
        } catch (SQLException | ReflectiveOperationException | RuntimeException e) {
            // Not pgjdbc, or closed: the usual read
            return null;
        }
    }

    /**
     * Runs a query without letting pgjdbc begin a transaction ({@code BaseConnection.execSQLQuery}, the driver's own
     * path for its internal queries, which suppresses BEGIN) and returns the columns of its first row. Not recorded by
     * the query manager, like the transaction probe.
     */
    @NotNull
    private static List<String> queryWithoutBegin(@NotNull Connection connection, @NotNull String query) throws SQLException {
        ResultSet resultSet = (ResultSet) invokeWithoutBegin(connection, "execSQLQuery", query); //$NON-NLS-1$
        try (Statement statement = resultSet.getStatement(); resultSet) {
            List<String> values = new ArrayList<>();
            if (resultSet.next()) {
                for (int i = 1; i <= resultSet.getMetaData().getColumnCount(); i++) {
                    values.add(resultSet.getString(i));
                }
            }
            return values;
        }
    }

    /**
     * Runs a statement without a result as {@link #queryWithoutBegin} runs a query. Outside a transaction the server
     * keeps what a SET changed at once: a later ROLLBACK of the user's transaction does not take it back.
     */
    private static void updateWithoutBegin(@NotNull Connection connection, @NotNull String query) throws SQLException {
        invokeWithoutBegin(connection, "execSQLUpdate", query); //$NON-NLS-1$
    }

    @Nullable
    private static Object invokeWithoutBegin(
        @NotNull Connection connection,
        @NotNull String method,
        @NotNull String query
    ) throws SQLException {
        try {
            return connection.getClass().getMethod(method, String.class).invoke(connection, query);
        } catch (InvocationTargetException e) {
            if (e.getTargetException() instanceof SQLException sqlException) {
                throw sqlException;
            }
            throw new SQLException("Can't read or set the session defaults", e.getTargetException());
        } catch (ReflectiveOperationException e) {
            throw new SQLException("Can't read or set the session defaults", e);
        }
    }

    private void setActiveSchema(
        @NotNull DBRProgressMonitor monitor,
        @Nullable String activeSchemaName,
        boolean readSchemaList
    ) throws DBException {
        if (readSchemaList) {
            // Pre-cache schemas, we need them anyway
            getDefaultCatalog().getSchemas(monitor);
            if (CommonUtils.isNotEmpty(activeSchemaName)) {
                // A schema created after the list was read (another session) is read too: the server says it is the current one
                getDefaultCatalog().schemaCache.getObjectReadingNew(monitor, getDefaultCatalog(), activeSchemaName);
            }
        }
        // The schema object comes from the list when getDefaultSchema is asked (the search path when this one is not listed)
        this.activeSchemaName = CommonUtils.isEmpty(activeSchemaName) ? null : activeSchemaName;
    }

    private void setActiveUser(@Nullable String activeUser) {
        this.activeUser = activeUser;
    }

    @Nullable
    public String getActiveUser() {
        return activeUser;
    }

    /**
     * The session's search path now, as the server writes it. {@link #refreshDefaults} keeps the path the session started
     * with instead (the one a RESET returns to).
     */
    @NotNull
    public String readSearchPath(@NotNull DBRProgressMonitor monitor) throws DBException {
        return CommonUtils.notEmpty(querySearchPath(monitor, "SHOW search_path"));
    }

    /**
     * Sets the session's whole search path to one {@link #readSearchPath} returned. The new default schema is known after
     * the next {@link #refreshDefaults}.
     */
    public void restoreSearchPath(@NotNull DBRProgressMonitor monitor, @NotNull String path) throws DBException {
        querySearchPath(monitor, "SELECT pg_catalog.set_config('search_path', " + SQLUtils.quoteString(getDataSource(), path) + ", false)");
    }

    @Nullable
    private String querySearchPath(@NotNull DBRProgressMonitor monitor, @NotNull String query) throws DBException {
        Connection idleConnection = getIdleManualCommitConnection();
        try {
            if (idleConnection != null) {
                List<String> row = queryWithoutBegin(idleConnection, query);
                return row.isEmpty() ? null : row.getFirst();
            }
            try (JDBCSession session = openSession(monitor, DBCExecutionPurpose.UTIL, "Session search path")) {
                return JDBCUtils.queryString(session, query);
            }
        } catch (SQLException e) {
            throw new DBCException(e, this);
        }
    }

    /**
     * Computes the effective {@code search_path}.
     * <p>
     * The path consists of two parts (from first used to last used):
     * <ul>
     *     <li>the selected schema, if present</li>
     *     <li>the default search_path retrieved from {@code pg_settings}</li>
     * </ul>
     *
     * @return the effective {@code search_path}
     */
    @NotNull
    public List<String> computeSearchPath() {
        var path = new ArrayList<>(searchPath);

        var activeSchemaName = getDefaultSchemaName();
        if (activeSchemaName != null) {
            path.remove(activeSchemaName);
            path.addFirst(activeSchemaName);
        }

        return List.copyOf(path);
    }

    /**
     * Takes the default schema of another session of the same database (a session opened again by Invalidate/Reconnect,
     * or a new one) by its name, without reading the schema list (see the class comment). While the list is in memory
     * this is "Set as Default" with that schema (its checks and change notice); while it is not, the name goes first in
     * the search path and no notice is sent: the Object Explorer draws the default once the list is read.
     *
     * @return whether the search path was set
     */
    boolean setDefaultSchemaFrom(@NotNull DBRProgressMonitor monitor, @NotNull String schemaName) throws DBException {
        PostgreSchema schema = getDefaultCatalog().schemaCache.getCachedObject(schemaName);
        if (schema != null) {
            changeDefaultSchema(monitor, schema, true, true);
            return true;
        }
        if (getDefaultCatalog().schemaCache.isFullyCached()) {
            // The list read without it: the schema is gone
            return false;
        }
        setSearchPath(monitor, schemaName);
        return true;
    }

    private void setSearchPath(@NotNull DBRProgressMonitor monitor, @NotNull String activeSchemaName) throws DBException {
        // No list read (see the class comment): while the list is not in memory the name is taken as it is (the server
        // skips a search path schema that does not exist); a list that does not hold it says the schema does not exist
        var schemaCache = getDefaultCatalog().schemaCache;
        if (!schemaCache.isFullyCached() || schemaCache.getCachedObject(activeSchemaName) != null) {
            this.activeSchemaName = activeSchemaName;
        }

        var searchPath = computeSearchPath().stream()
            .map(this::getQuotedSchemaName)
            .collect(Collectors.joining(","));

        try (JDBCSession session = openSession(monitor, DBCExecutionPurpose.UTIL, "Change search path")) {
            DBExecUtils.tryExecuteRecover(session, session.getDataSource(), param -> {
                try {
                    String query = "SET search_path = " + searchPath;
                    Connection idleConnection = getIdleManualCommitConnection();
                    if (idleConnection != null) {
                        updateWithoutBegin(idleConnection, query);
                    } else {
                        JDBCUtils.executeSQL(session, query);
                    }
                } catch (SQLException e) {
                    throw new InvocationTargetException(e);
                }
            });
        } catch (DBException e) {
            throw new DBCException("Error setting search path", e, this);
        }
    }

    /**
     * The default schema that the user typed in the connection settings: a name, maybe in quotes, or a list of names that are
     * all in quotes. Such a list always worked, since the text went into SET search_path as it was.
     */
    @NotNull
    private List<String> getTypedSchemaNames(@NotNull String text) {
        List<String> names = new ArrayList<>();
        if (QUOTED_NAME_LIST.matcher(text).matches()) {
            Matcher matcher = QUOTED_NAME.matcher(text);
            while (matcher.find()) {
                names.add(DBUtils.getUnQuotedIdentifier(getDataSource(), matcher.group()));
            }
        } else {
            names.add(DBUtils.getUnQuotedIdentifier(getDataSource(), text));
        }
        return names;
    }

    /**
     * In quotes always, as "$user" needs them.
     */
    @NotNull
    private String getQuotedSchemaName(@NotNull String name) {
        SQLDialect dialect = getDataSource().getSQLDialect();
        return dialect.isQuotedIdentifier(name) ? dialect.getQuotedObjectName(name) : dialect.getQuotedIdentifier(name, true, true);
    }

    private void setSessionRole(@NotNull DBRProgressMonitor monitor) throws DBCException {
        final String roleName = getDataSource().getContainer().getConnectionConfiguration().getProviderProperty(PostgreConstants.PROP_CHOSEN_ROLE);
        if (CommonUtils.isEmpty(roleName)) {
            return;
        }
        try (JDBCSession session = openSession(monitor, DBCExecutionPurpose.UTIL, "Set active role")) {
            try (JDBCStatement dbStat = session.createStatement()) {
                String sql = "SET ROLE " + getDataSource().getSQLDialect().getQuotedIdentifier(roleName, false, true);
                dbStat.executeUpdate(sql);
            }
        } catch (SQLException e) {
            throw new DBCException(e, this);
        }
    }

    public void setIsolatedContext(boolean isolatedContext) {
        this.isolatedContext = isolatedContext;
    }

    @NotNull
    @Override
    public DBCCachedContextDefaults getCachedDefault() {
        //Method get cashed value
        return new DBCCachedContextDefaults(getOwnerInstance().getName(), getDefaultSchemaName());
    }

    @Override
    public boolean isDefaultsChangeTransactional() {
        return true;
    }
}
