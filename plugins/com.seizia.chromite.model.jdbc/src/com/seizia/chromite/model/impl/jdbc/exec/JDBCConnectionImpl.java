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
package com.seizia.chromite.model.impl.jdbc.exec;

import org.jkiss.code.NotNull;
import org.jkiss.code.Nullable;
import org.jkiss.dbeaver.DBException;
import com.seizia.chromite.Log;
import com.seizia.chromite.model.data.DBDValueHandler;
import com.seizia.chromite.model.exec.DBCException;
import com.seizia.chromite.model.exec.DBCExecutionPurpose;
import com.seizia.chromite.model.exec.DBCSavepoint;
import com.seizia.chromite.model.exec.DBCStatementType;
import com.seizia.chromite.model.exec.jdbc.*;
import com.seizia.chromite.model.impl.AbstractSession;
import com.seizia.chromite.model.impl.jdbc.JDBCDataSource;
import com.seizia.chromite.model.impl.jdbc.JDBCException;
import com.seizia.chromite.model.impl.jdbc.JDBCExecutionContext;
import com.seizia.chromite.model.impl.jdbc.JDBCUtils;
import com.seizia.chromite.model.qm.QMUtils;
import com.seizia.chromite.model.runtime.DBRBlockingObject;
import com.seizia.chromite.model.runtime.DBRProgressMonitor;

import java.sql.*;
import java.util.Map;
import java.util.Properties;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.Executor;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * Manageable connection
 *
 * 변경 이력:
 * - 2026-11-22 {@link #cancelBlock}: 이 세션의 호출이 다른 세션의 문장 뒤에서 연결을 기다리면 드라이버의 연결 취소를 부르지 않음. Oracle
 *   {@code Connection.cancel}·PostgreSQL {@code cancelQuery}는 연결이 지금 실행하는 다른 세션의 문장(쿼리 창의 문장일 수도 있음)을 멈췄다
 *   (앱 변경 #161, docs/chromite/cancel-busy-connection.md)
 * - 2026-12-07 {@link #cancelBlock}: 연결 취소는 문맥의 취소 관문을 쥔 채, 어느 세션의 추적하는 드라이버 호출(문장 실행·결과 열기·트랜잭션
 *   제어)도 진행 중이 아닐 때만 보낸다. 위 2026-11-22의 판단(다른 세션의 문장 뒤에서 기다림)도 이 조건에 든다. 세이브포인트·커밋·롤백 호출을
 *   관문으로 추적한다. 비동기 취소 작업이 늦게 도착하면 PostgreSQL {@code cancelQuery}가 취소를 요청한 뒤에 시작한 다음 문장을 멈췄고,
 *   {@code RELEASE SAVEPOINT}도 멈춰 사용자의 트랜잭션을 중단시킬 수 있었다 (앱 변경 297, docs/chromite/transactions.md "늦은 취소")
 * - 2026-12-08 {@link #cancelBlock}: 이 세션의 호출이 다른 세션의 문장 뒤에서 앱에서 기다리면 그 기다림을 끝낸다(호출은 실행되지 않음).
 *   Oracle은 문장을 열 때 연결 잠금을 기다리는데, 그때 안쪽 블록이 이 세션이다 (앱 변경 309, docs/chromite/transactions.md
 *   "기다리는 문장의 취소")
 * - 2026-12-08 {@link #rollback(Savepoint)}: 쿼리 관리자에 세이브포인트를 그대로 알림. 드라이버의 세이브포인트로 바꾼 변수를 넘겨 늘 null이
 *   되어, PostgreSQL 익명 레코드 읽기의 세이브포인트 롤백이 트랜잭션 전체의 롤백으로 기록되고 트랜잭션 로그가 비었다 (앱 변경 302).
 *   기록을 끈 세션의 커밋·롤백도 성공하면 {@link QMUtils#handleUnloggedTransactionEnd}로 기록과 추적기에 반영 (앱 변경 306,
 *   docs/chromite/transactions.md "기록과 서버가 다를 때")
 * - 2026-12-08 기록을 끈 세션의 {@link #commit()}·{@link #rollback()}·{@link #rollback(Savepoint)}이 실패하면 예외를 그대로 넘기기 전에 이
 *   스레드에서 DB에 한 번 묻는다({@code QMUtils.handleUnloggedTransactionFailure}): 앞선 커밋 뒤 정한 "없음"이 남은 행을 가렸다
 * - 2026-12-08 {@link #commit()}: 드라이버가 트랜잭션이 이미 실패(PostgreSQL 중단)라고 하면 커밋을 보내지 않고 영어 예외로 실패한다.
 *   pgjdbc는 중단된 트랜잭션의 커밋을 오류 없이 롤백으로 바꿔, 앱이 커밋했다고 기록했다. 커밋·롤백이 실패하면 기록을 켠 세션도 DB에
 *   묻는다({@link QMUtils#handleTransactionEndFailure}): 트랜잭션이 없어졌으면 롤백으로 기록하고, 남았거나 답이 없으면 열린 채 둔다
 *   (앱 변경 287, docs/chromite/transactions.md "기록과 서버가 다를 때")
 * - 2026-12-08 {@link #close()}: 닫는 세션의 "중단된 트랜잭션을 문장이 끝냄" 표시를 지운다. 표시는 그 세션의 바로 다음 커밋에만 쓰인다
 *   (앱 변경 287 검토 뒤)
 * - 2026-12-12 {@link #cancelBlock}: 드라이버에 연결 취소가 없으면({@link JDBCDataSource#cancelCurrentExecution}이 false) 이 세션이 연
 *   문장들의 취소를 보낸다({@link #cancelOpenStatements}). 결과를 읽는 동안의 중지는 가장 안쪽 블록이 세션이라 여기로 오는데, SQL Server와
 *   MariaDB/MySQL에서는 스레드 인터럽트뿐이라 서버의 요청이 끝까지 돌았다(값·행을 기다리는 {@code ResultSet.getObject}·{@code next})
 *   (앱 변경 328, docs/chromite/transactions.md "결과를 읽는 중의 중지")
 * - 2026-12-26 {@link #setAutoCommit}: 문맥의 전환({@link JDBCExecutionContext#switchDriverCommitMode})을 거친다. SQLite에서 BEGIN으로 연
 *   트랜잭션이 있으면 드라이버의 방식이 바뀌기 전에 실패한다 (작업 748, docs/chromite/transactions.md "실패한 전환")
 * - 2026-12-26 다른 세션이 결과를 읽는 동안 {@link #cancelBlock}의 취소는 그 읽기가 끝날 때까지 미루고, 그 사이 이 세션이 다른 호출로
 *   넘어갔으면({@link #callStarted}) 버린다. 세션을 닫으면 이 세션의 열린 결과를 모두 뺀다 (작업 746, docs/chromite/transactions.md
 *   "다른 세션이 결과를 읽는 동안")
 * - 2026-12-27 {@link #cancelOpenStatements}: 아직 열린 문장의 취소를 보내지 못하면 부른 쪽에 알림. 전에는 디버그 로그뿐이었다 (작업 787,
 *   docs/chromite/cancel-busy-connection.md "보내지 못한 취소")
 * - 2026-12-27 {@link #commit}: 답이 오지 않은 커밋을 롤백으로 기록하지 않음 (작업 803,
 *   docs/chromite/transactions.md "답이 오지 않은 커밋")
 * - 2026-12-28 {@link #close()}: 세션의 마지막 문장이 남긴 커밋 방식을 문맥이 확인함 ({@link JDBCExecutionContext#sessionClosed}, 작업 978)
 * - 2026-12-29 {@link #getMetaData}와 {@link #getSchema}가 {@link JDBCTransactionStart}를 지움: 드라이버가 스스로 질의를 보낸다 (작업 1139,
 *   docs/chromite/transactions.md "첫 질의 전의 트랜잭션")
 */
public class JDBCConnectionImpl extends AbstractSession implements JDBCSession, DBRBlockingObject {

    private static final Log log = Log.getLog(JDBCConnectionImpl.class);

    @NotNull
    final JDBCExecutionContext context;
    private volatile Thread blockThread;
    private volatile JDBCDatabaseMetaDataImpl metaData;
    // Statements of this session with a driver statement, from open to close: the session cancel reaches their result reading
    private final Set<JDBCStatementImpl<?>> openStatements = ConcurrentHashMap.newKeySet();
    // Counts the calls of this session's statements, so that a held cancel knows whether its work still runs
    private final AtomicInteger callCount = new AtomicInteger();
    private volatile Thread callThread;

    public JDBCConnectionImpl(
        @NotNull JDBCExecutionContext context,
        @NotNull DBRProgressMonitor monitor,
        @NotNull DBCExecutionPurpose purpose,
        @NotNull String taskTitle
    ) {
        super(monitor, purpose, taskTitle);
        this.context = context;
    }

    @Override
    public Connection getOriginal() throws SQLException
    {
        return context.getConnection(getProgressMonitor(), true);
    }

    private Connection getOriginalOrNull() throws SQLException {
        return context.getConnection(getProgressMonitor(), false);
    }

    @NotNull
    @Override
    public JDBCExecutionContext getExecutionContext() {
        return context;
    }

    @NotNull
    @Override
    public JDBCDataSource getDataSource()
    {
        return context.getDataSource();
    }

    @Override
    public boolean isConnected() {
        try {
            if (context == null) {
                return false;
            }
            synchronized (context) {
                return !isClosed();
            }
        } catch (SQLException e) {
            log.error("could not check connection state", e);
            return false;
        }
    }

    @NotNull
    @Override
    public JDBCStatement prepareStatement(
        @NotNull DBCStatementType type,
        @NotNull String sqlQuery,
        boolean scrollable,
        boolean updatable,
        boolean returnGeneratedKeys)
        throws DBCException
    {
        try {
            // Check that connection is alive
            getOriginal();

            if (type == DBCStatementType.EXEC && JDBCUtils.queryHasOutputParameters(getDataSource().getSQLDialect(), sqlQuery)) {
                // Execute as call - only if we query has out parameters bounds
                try {
                    return prepareCall(
                        sqlQuery,
                        scrollable ? ResultSet.TYPE_SCROLL_INSENSITIVE : ResultSet.TYPE_FORWARD_ONLY,
                        updatable ? ResultSet.CONCUR_UPDATABLE : ResultSet.CONCUR_READ_ONLY);
                }
                catch (SQLSyntaxErrorException e) {
                    // Call syntax not supported. Let's try t execute it as a regular query
                    return prepareStatement(DBCStatementType.QUERY, sqlQuery, scrollable, updatable, returnGeneratedKeys);
                }
                catch (SQLFeatureNotSupportedException | UnsupportedOperationException | IncompatibleClassChangeError e) {
                    return prepareCall(sqlQuery);
                }
                catch (SQLException e) {
                    if (JDBCUtils.isFeatureNotSupportedError(getDataSource(), e)) {
                        return prepareCall(sqlQuery);
                    } else {
                        throw e;
                    }
                }
            } else if (type == DBCStatementType.SCRIPT) {
                // Just simplest statement for scripts
                // Sometimes prepared statements perform additional checks of queries
                // (e.g. in Oracle it parses IN/OUT parameters)
                JDBCStatement statement;
                try {
                    if (!scrollable && !updatable) {
                        statement = createStatement(ResultSet.TYPE_FORWARD_ONLY, ResultSet.CONCUR_READ_ONLY);
                    } else {
                        statement = createStatement(
                                scrollable ? ResultSet.TYPE_SCROLL_INSENSITIVE : ResultSet.TYPE_FORWARD_ONLY,
                                updatable ? ResultSet.CONCUR_UPDATABLE : ResultSet.CONCUR_READ_ONLY);
                    }
                }
                catch (Throwable e) {
                    if (!isInternalDriverError(e)) {
                        throw e;
                    }
                    try {
                        statement = createStatement();
                    } catch (Throwable e1) {
                        if (!isInternalDriverError(e)) {
                            throw e;
                        }
                        try {
                            statement = prepareStatement(
                                sqlQuery,
                                scrollable ? ResultSet.TYPE_SCROLL_INSENSITIVE : ResultSet.TYPE_FORWARD_ONLY,
                                updatable ? ResultSet.CONCUR_UPDATABLE : ResultSet.CONCUR_READ_ONLY);
                        } catch (Throwable e2) {
                            if (!isInternalDriverError(e)) {
                                throw e;
                            }
                            log.debug(e);
                            statement = prepareStatement(sqlQuery);
                        }
                    }
                }
                if (statement instanceof JDBCStatementImpl) {
                    statement.setQueryString(sqlQuery);
                }
                if (context.getDataSource().getSQLDialect().isDisableScriptEscapeProcessing()) {
                    disableStatementEscapeProcessing(statement);
                }
                return statement;
            } else if (returnGeneratedKeys) {
                // Return keys
                try {
                    return prepareStatement(
                        sqlQuery,
                        Statement.RETURN_GENERATED_KEYS);
                }
                catch (SQLFeatureNotSupportedException | UnsupportedOperationException | IncompatibleClassChangeError e) {
                    return prepareStatement(sqlQuery);
                }
                catch (SQLException e) {
                    if (JDBCUtils.isFeatureNotSupportedError(getDataSource(), e)) {
                        return prepareStatement(sqlQuery);
                    } else {
                        throw e;
                    }
                }
            } else {
                JDBCPreparedStatement dbStat;
                try {
                    // Generic prepared statement
                    dbStat = prepareStatement(
                        sqlQuery,
                        scrollable ? ResultSet.TYPE_SCROLL_INSENSITIVE : ResultSet.TYPE_FORWARD_ONLY,
                        updatable ? ResultSet.CONCUR_UPDATABLE : ResultSet.CONCUR_READ_ONLY);
                }
                catch (SQLFeatureNotSupportedException | UnsupportedOperationException | IncompatibleClassChangeError e) {
                    dbStat =  prepareStatement(sqlQuery);
                }
                catch (SQLException e) {
                    if (JDBCUtils.isFeatureNotSupportedError(getDataSource(), e)) {
                        dbStat = prepareStatement(sqlQuery);
                    } else {
                        throw e;
                    }
                }
                return dbStat;
            }
        }
        catch (SQLException e) {
            throw new JDBCException(e, getExecutionContext());
        }
    }

    private static boolean isInternalDriverError(Throwable e) {
        return !(e instanceof SQLException) || JDBCUtils.isFeatureNotSupportedError(null, e);
    }

    // Disable escaping (#3512)
    private void disableStatementEscapeProcessing(JDBCStatement statement) {
        if (statement != null) {
            try {
                statement.setEscapeProcessing(false);
            } catch (Throwable e) {
                log.debug(e);
            }
        }
    }

    @NotNull
    @Override
    public DBDValueHandler getDefaultValueHandler()
    {
        return context.getDataSource().getContainer().getDefaultValueHandler();
    }

    private JDBCStatement makeStatement(@NotNull JDBCObjectSupplier<Statement> statement)
        throws SQLException
    {
        return createStatementImpl(statement);
    }

    @NotNull
    @Override
    public JDBCStatement createStatement()
        throws SQLException
    {
        return makeStatement(() -> getOriginal().createStatement());
    }

    @NotNull
    @Override
    public JDBCPreparedStatement prepareStatement(String sql)
        throws SQLException
    {
        return createPreparedStatementImpl(() -> getOriginal().prepareStatement(sql), sql);
    }

    @NotNull
    @Override
    public JDBCCallableStatement prepareCall(String sql)
        throws SQLException
    {
        return createCallableStatementImpl(() -> getOriginal().prepareCall(sql), sql);
    }

    @Override
    public String nativeSQL(String sql)
        throws SQLException
    {
        return getOriginal().nativeSQL(sql);
    }

    @Override
    public void setAutoCommit(boolean autoCommit)
        throws SQLException
    {
        context.awaitExclusiveRead(this);
        context.switchDriverCommitMode(getOriginal(), autoCommit);

        if (isLoggingEnabled()) {
            QMUtils.getDefaultHandler().handleTransactionAutocommit(context, autoCommit);
        }
    }

    @Override
    public boolean getAutoCommit()
        throws SQLException
    {
        return getOriginal().getAutoCommit();
    }

    @Override
    public void commit()
        throws SQLException
    {
        context.awaitExclusiveRead(this);
        Connection original = getOriginal();
        // A commit on a session that is gone already is not sent
        boolean sent = !context.isSessionGone();
        try {
            if (JDBCTransactionProbe.isAborted(context.getDataSource(), original)) {
                // Not sent: the database would roll the aborted transaction back and report success
                throw JDBCTransactionProbe.abortedCommitError();
            }
            context.driverCallStarted(null);
            try {
                original.commit();
            } finally {
                context.driverCallEnded();
            }
        } catch (SQLException | RuntimeException e) {
            if (!sent || !context.recordUnansweredCommit(e, isLoggingEnabled())) {
                QMUtils.handleTransactionEndFailure(context, isLoggingEnabled());
            }
            throw e;
        }

        if (isLoggingEnabled()) {
            QMUtils.getDefaultHandler().handleTransactionCommit(context);
        } else {
            QMUtils.handleUnloggedTransactionEnd(context, true, null);
        }
    }

    @Override
    public void rollback()
        throws SQLException
    {
        context.awaitExclusiveRead(this);
        Connection original = getOriginal();
        try {
            context.driverCallStarted(null);
            try {
                original.rollback();
            } finally {
                context.driverCallEnded();
            }
        } catch (SQLException | RuntimeException e) {
            QMUtils.handleTransactionEndFailure(context, isLoggingEnabled());
            throw e;
        }

        if (isLoggingEnabled()) {
            QMUtils.getDefaultHandler().handleTransactionRollback(context, null);
        } else {
            QMUtils.handleUnloggedTransactionEnd(context, false, null);
        }
    }

    @Override
    public void close()
    {
        DBCExecutionPurpose purpose = getPurpose();
        if (purpose.isUser() && !context.isReadExclusively()) {
            // Check for warnings. MariaDB and MySQL ask the server for them, which would break another session's streaming read
            try {
                final Connection connection = getOriginalOrNull();
                if (connection != null) {
                    JDBCUtils.reportWarnings(this, connection.getWarnings());
                    connection.clearWarnings();
                }
            } catch (Throwable e) {
                log.debug("Can't check for connection warnings", e);
            }
        }
        // No commit of this session can follow its last statement any more
        context.abortedEndMarkExpired(this);
        // A held cancel of this session has nothing left to stop, and a statement left open nothing to read
        callStarted();
        context.sessionResultsClosed(this);
        context.sessionClosed();

        super.close();
    }

    @Override
    public boolean isClosed()
        throws SQLException
    {
        return getOriginal().isClosed();
    }

    @NotNull
    @Override
    public synchronized JDBCDatabaseMetaData getMetaData() throws SQLException {
        // The calls on it are requests of the driver, not statements of this session
        context.awaitExclusiveRead(this);
        JDBCTransactionStart.forget(getOriginal());
        if (metaData == null) {
            metaData = new JDBCDatabaseMetaDataImpl(this, getOriginal().getMetaData());
        }
        return metaData;
    }

    @Override
    public void setReadOnly(boolean readOnly)
        throws SQLException
    {
        getOriginal().setReadOnly(readOnly);
    }

    @Override
    public boolean isReadOnly()
        throws SQLException
    {
        return getOriginal().isReadOnly();
    }

    @Override
    public void setCatalog(String catalog)
        throws SQLException
    {
        getOriginal().setCatalog(catalog);
    }

    @Override
    public String getCatalog()
        throws SQLException
    {
        return getOriginal().getCatalog();
    }

    @Override
    public void setTransactionIsolation(int level)
        throws SQLException
    {
        getOriginal().setTransactionIsolation(level);
    }

    @Override
    public int getTransactionIsolation()
        throws SQLException
    {
        return getOriginal().getTransactionIsolation();
    }

    @Override
    public SQLWarning getWarnings()
        throws SQLException
    {
        return getOriginal().getWarnings();
    }

    @Override
    public void clearWarnings()
        throws SQLException
    {
        getOriginal().clearWarnings();
    }

    @Override
    public JDBCStatement createStatement(int resultSetType, int resultSetConcurrency)
        throws SQLException
    {
        return createStatementImpl(() -> getOriginal().createStatement(resultSetType, resultSetConcurrency));
    }

    @NotNull
    @Override
    public JDBCPreparedStatement prepareStatement(String sql, int resultSetType, int resultSetConcurrency)
        throws SQLException
    {
        return createPreparedStatementImpl(
            () -> getOriginal().prepareStatement(sql, resultSetType, resultSetConcurrency),
            sql);
    }

    @NotNull
    @Override
    public JDBCCallableStatement prepareCall(String sql, int resultSetType, int resultSetConcurrency)
        throws SQLException
    {
        return createCallableStatementImpl(
            () -> getOriginal().prepareCall(sql, resultSetType, resultSetConcurrency),
            sql
        );
    }

    @Override
    public Map<String, Class<?>> getTypeMap()
        throws SQLException
    {
        return getOriginal().getTypeMap();
    }

    @Override
    public void setTypeMap(Map<String, Class<?>> map)
        throws SQLException
    {
        getOriginal().setTypeMap(map);
    }

    @Override
    public void setHoldability(int holdability)
        throws SQLException
    {
        getOriginal().setHoldability(holdability);
    }

    @Override
    public int getHoldability()
        throws SQLException
    {
        return getOriginal().getHoldability();
    }

    @Override
    public Savepoint setSavepoint()
        throws SQLException
    {
        context.awaitExclusiveRead(this);
        Connection original = getOriginal();
        Savepoint savepoint;
        context.driverCallStarted(null);
        try {
            savepoint = original.setSavepoint();
        } finally {
            context.driverCallEnded();
        }

        JDBCSavepointImpl jdbcSavepoint = new JDBCSavepointImpl(context, savepoint);

        if (isLoggingEnabled()) {
            QMUtils.getDefaultHandler().handleTransactionSavepoint(jdbcSavepoint);
        }

        return jdbcSavepoint;
    }

    @Override
    public Savepoint setSavepoint(String name)
        throws SQLException
    {
        context.awaitExclusiveRead(this);
        Connection original = getOriginal();
        Savepoint savepoint;
        context.driverCallStarted(null);
        try {
            savepoint = original.setSavepoint(name);
        } finally {
            context.driverCallEnded();
        }

        JDBCSavepointImpl jdbcSavepoint = new JDBCSavepointImpl(context, savepoint);

        if (isLoggingEnabled()) {
            QMUtils.getDefaultHandler().handleTransactionSavepoint(jdbcSavepoint);
        }

        return jdbcSavepoint;
    }

    @Override
    public void rollback(Savepoint savepoint)
        throws SQLException
    {
        context.awaitExclusiveRead(this);
        // The query manager is told the savepoint itself: a null one would record the end of the whole transaction
        DBCSavepoint qmSavepoint = savepoint instanceof JDBCSavepointImpl wrapped ? wrapped : new JDBCSavepointImpl(context, savepoint);
        Savepoint driverSavepoint = savepoint instanceof JDBCSavepointImpl wrapped ? wrapped.getOriginal() : savepoint;
        Connection original = getOriginal();
        try {
            context.driverCallStarted(null);
            try {
                original.rollback(driverSavepoint);
            } finally {
                context.driverCallEnded();
            }
        } catch (SQLException | RuntimeException e) {
            QMUtils.handleTransactionEndFailure(context, isLoggingEnabled());
            throw e;
        }

        if (isLoggingEnabled()) {
            QMUtils.getDefaultHandler().handleTransactionRollback(context, qmSavepoint);
        } else {
            QMUtils.handleUnloggedTransactionEnd(context, false, qmSavepoint);
        }
    }

    @Override
    public void releaseSavepoint(Savepoint savepoint)
        throws SQLException
    {
        context.awaitExclusiveRead(this);
        if (savepoint instanceof JDBCSavepointImpl) {
            savepoint = ((JDBCSavepointImpl)savepoint).getOriginal();
        }
        Connection original = getOriginal();
        context.driverCallStarted(null);
        try {
            original.releaseSavepoint(savepoint);
        } finally {
            context.driverCallEnded();
        }
    }

    @NotNull
    @Override
    public JDBCStatement createStatement(int resultSetType, int resultSetConcurrency, int resultSetHoldability)
        throws SQLException
    {
        return makeStatement(
            () -> getOriginal().createStatement(resultSetType, resultSetConcurrency, resultSetHoldability));
    }

    @NotNull
    @Override
    public JDBCPreparedStatement prepareStatement(String sql, int resultSetType, int resultSetConcurrency, int resultSetHoldability)
        throws SQLException
    {
        return createPreparedStatementImpl(
            () -> getOriginal().prepareStatement(sql, resultSetType, resultSetConcurrency, resultSetHoldability),
            sql);
    }

    @NotNull
    @Override
    public JDBCCallableStatement prepareCall(String sql, int resultSetType, int resultSetConcurrency, int resultSetHoldability)
        throws SQLException
    {
        return createCallableStatementImpl(
            () -> getOriginal().prepareCall(sql, resultSetType, resultSetConcurrency, resultSetHoldability),
            sql);
    }

    @NotNull
    @Override
    public JDBCPreparedStatement prepareStatement(String sql, int autoGeneratedKeys)
        throws SQLException
    {
        return createPreparedStatementImpl(() -> getOriginal().prepareStatement(sql, autoGeneratedKeys), sql);
    }

    @NotNull
    @Override
    public JDBCPreparedStatement prepareStatement(String sql, int[] columnIndexes)
        throws SQLException
    {
        return createPreparedStatementImpl(() -> getOriginal().prepareStatement(sql, columnIndexes), sql);
    }

    @NotNull
    @Override
    public JDBCPreparedStatement prepareStatement(String sql, String[] columnNames)
        throws SQLException
    {
        return createPreparedStatementImpl(() -> getOriginal().prepareStatement(sql, columnNames), sql);
    }

    @Nullable
    @Override
    public String getSchema() throws SQLException
    {
        JDBCTransactionStart.forget(getOriginal());
        return getOriginal().getSchema();
    }

    @Override
    public void setSchema(String schema) throws SQLException
    {
        getOriginal().setSchema(schema);
    }

    @Override
    public void abort(Executor executor) throws SQLException {
        getOriginal().abort(executor);
    }

    @Override
    public void setNetworkTimeout(Executor executor, int milliseconds) throws SQLException {
        getOriginal().setNetworkTimeout(executor, milliseconds);
    }

    @Override
    public int getNetworkTimeout() throws SQLException {
        return getOriginal().getNetworkTimeout();
    }

    @Override
    public Clob createClob()
        throws SQLException
    {
        return getOriginal().createClob();
    }

    @Override
    public Blob createBlob()
        throws SQLException
    {
        return getOriginal().createBlob();
    }

    @Override
    public NClob createNClob()
        throws SQLException
    {
        return getOriginal().createNClob();
    }

    @Override
    public SQLXML createSQLXML()
        throws SQLException
    {
        return getOriginal().createSQLXML();
    }

    @Override
    public boolean isValid(int timeout)
        throws SQLException
    {
        return getOriginal().isValid(timeout);
    }

    @Override
    public void setClientInfo(String name, String value)
        throws SQLClientInfoException
    {
        try {
            getOriginal().setClientInfo(name, value);
        } catch (SQLException e) {
            if (e instanceof SQLClientInfoException) {
                throw (SQLClientInfoException)e;
            } else {
                throw new SQLClientInfoException();
            }
        }
    }

    @Override
    public void setClientInfo(Properties properties)
        throws SQLClientInfoException
    {
        try {
            getOriginal().setClientInfo(properties);
        } catch (SQLException e) {
            if (e instanceof SQLClientInfoException) {
                throw (SQLClientInfoException)e;
            } else {
                log.debug(e);
                throw new SQLClientInfoException();
            }
        }
    }

    @Override
    public String getClientInfo(String name)
        throws SQLException
    {
        return getOriginal().getClientInfo(name);
    }

    @Override
    public Properties getClientInfo()
        throws SQLException
    {
        return getOriginal().getClientInfo();
    }

    @Override
    public Array createArrayOf(String typeName, Object[] elements)
        throws SQLException
    {
        return getOriginal().createArrayOf(typeName, elements);
    }

    @Override
    public Struct createStruct(String typeName, Object[] attributes)
        throws SQLException
    {
        return getOriginal().createStruct(typeName, attributes);
    }

    @Override
    public <T> T unwrap(Class<T> iface)
        throws SQLException
    {
        return getOriginal().unwrap(iface);
    }

    @Override
    public boolean isWrapperFor(Class<?> iface)
        throws SQLException
    {
        return getOriginal().isWrapperFor(iface);
    }

    @Override
    public void cancelBlock(@NotNull DBRProgressMonitor monitor, @Nullable Thread blockThread) throws DBException {
        if (context.cancelWaiting(this)) {
            // A call of this session waited in the app behind another session's statement (Oracle: before opening its
            // statement): it ends there and never runs
            return;
        }
        Connection connection = context.getConnectionOrNull();
        if (connection == null) {
            return;
        }
        // The session is the innermost block only while none of its statements is in a driver call. A tracked call running
        // when the cancel is sent started after the cancel was asked for, or belongs to another session (app change #161):
        // the connection cancel would stop it. Untracked calls (DatabaseMetaData, result reading) are still canceled: by the
        // driver's connection cancel, or else by the cancel of this session's open statements (result reading only).
        // The block thread is read under the gate: it is set only inside a tracked call.
        int calls = callCount.get();
        if (!context.cancelCall(
            this,
            callThread,
            () -> callCount.get() == calls,
            () -> !context.hasDriverCallsInProgress(),
            () -> {
                if (!getDataSource().cancelCurrentExecution(connection, this.blockThread)) {
                    cancelOpenStatements(monitor);
                }
            })
        ) {
            log.debug("A statement or transaction call runs on the connection; session cancel not sent");
        }
    }

    /**
     * The session cancel of a driver without a connection cancel ({@link JDBCDataSource#cancelCurrentExecution} returned false):
     * the cancel of each statement this session has open. Runs under the cancel gate with no tracked call in progress, so a
     * statement is either reading its result (SQL Server reads values and rows from the stream, MariaDB/MySQL with a fetch
     * size stream the rows) or idle. An idle statement's cancel stopped nothing later in the measured drivers (SQL Server,
     * MariaDB {@code KILL QUERY} on MariaDB and MySQL, PostgreSQL, Oracle).
     *
     * @throws DBException the first cancel that failed, after all were tried, unless its statement was closed meanwhile
     */
    private void cancelOpenStatements(@NotNull DBRProgressMonitor monitor) throws DBException {
        DBException error = null;
        for (JDBCStatementImpl<?> statement : openStatements) {
            try {
                getDataSource().cancelStatementExecute(monitor, statement);
            } catch (DBException e) {
                log.debug("Statement cancel failed: " + e.getMessage());
                if (error == null && openStatements.contains(statement)) {
                    error = e;
                }
            }
        }
        if (error != null) {
            throw error;
        }
    }

    /**
     * A statement of this session is opened or starts a driver call, on the current thread.
     */
    void callStarted() {
        callThread = Thread.currentThread();
        callCount.incrementAndGet();
    }

    /**
     * A statement of this session that makes driver calls was opened ({@link JDBCStatementImpl}).
     */
    void statementOpened(@NotNull JDBCStatementImpl<?> statement) {
        openStatements.add(statement);
    }

    /**
     * Called inside the statement's tracked close call, so that the session cancel never sees a closed statement.
     */
    void statementClosed(@NotNull JDBCStatementImpl<?> statement) {
        openStatements.remove(statement);
    }

    @Override
    public Thread getBlockThread() {
        return blockThread;
    }

    public void setBlockThread(Thread blockThread) {
        this.blockThread = blockThread;
    }

    protected JDBCStatement createStatementImpl(@NotNull JDBCObjectSupplier<Statement> original)
        throws SQLException,IllegalArgumentException
    {
        return context.getDataSource().getJdbcFactory().createStatement(this, original, !isLoggingEnabled());
    }

    protected JDBCPreparedStatement createPreparedStatementImpl(
        @NotNull JDBCObjectSupplier<PreparedStatement> stmtSupplier,
        @Nullable String sql
    ) throws SQLException,IllegalArgumentException {
        return context.getDataSource().getJdbcFactory().createPreparedStatement(this, stmtSupplier, sql, !isLoggingEnabled());
    }

    protected JDBCCallableStatement createCallableStatementImpl(
        @NotNull JDBCObjectSupplier<CallableStatement> stmtSupplier,
        @Nullable String sql
    ) throws SQLException,IllegalArgumentException {
        return context.getDataSource().getJdbcFactory().createCallableStatement(this, stmtSupplier, sql, !isLoggingEnabled());
    }


}
