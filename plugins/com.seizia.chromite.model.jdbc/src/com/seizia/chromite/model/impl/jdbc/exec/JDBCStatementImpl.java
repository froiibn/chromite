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
import com.seizia.chromite.DBRuntimeException;
import com.seizia.chromite.Log;
import com.seizia.chromite.model.exec.DBCException;
import com.seizia.chromite.model.exec.DBCExecutionPurpose;
import com.seizia.chromite.model.exec.DBCServerTransaction;
import com.seizia.chromite.model.exec.jdbc.JDBCObjectSupplier;
import com.seizia.chromite.model.exec.jdbc.JDBCResultSet;
import com.seizia.chromite.model.exec.jdbc.JDBCSession;
import com.seizia.chromite.model.exec.jdbc.JDBCStatement;
import com.seizia.chromite.model.exec.jdbc.JDBCTransactionProbe;
import com.seizia.chromite.model.exec.jdbc.JDBCTransactionRestore;
import com.seizia.chromite.model.exec.jdbc.JDBCTransactionStart;
import com.seizia.chromite.model.impl.AbstractStatement;
import com.seizia.chromite.model.impl.jdbc.JDBCExecutionContext;
import com.seizia.chromite.model.impl.jdbc.JDBCResultReading;
import com.seizia.chromite.model.impl.jdbc.JDBCTrace;
import com.seizia.chromite.model.impl.jdbc.JDBCUtils;
import com.seizia.chromite.model.messages.ModelMessages;
import com.seizia.chromite.model.qm.QMUtils;
import com.seizia.chromite.model.runtime.DBRProgressMonitor;
import com.seizia.chromite.model.sql.DBSQLException;
import com.seizia.chromite.model.sql.SQLQuery;
import com.seizia.chromite.model.sql.SQLQueryType;
import com.seizia.chromite.model.sql.SQLState;
import com.seizia.chromite.model.sql.SQLUtils;
import org.jkiss.utils.CommonUtils;

import java.sql.*;
import java.util.ArrayList;
import java.util.List;

/**
 * Manageable statement.
 * Stores information about execution in query manager and operated progress monitor.
 *
 * 변경 이력:
 * - 2026-11-08 실패한 문장 뒤에 수동 커밋 트랜잭션을 롤백하던 {@code query.rollback-on-error}를 지움. 묻지 않고 롤백해 트랜잭션 안전
 *   규칙에 어긋나고, 설정 파일이나 설정 가져오기로 다시 켜지지 않게 키를 읽지 않는다 (docs/chromite/swing-options.md "Errors and Timeouts")
 * - 2026-11-22 execute 호출 동안 문맥에 알리고, 다른 세션의 문장 뒤에서 연결을 기다리는 문장의 취소는 드라이버에 보내지 않음. PostgreSQL·MariaDB
 *   드라이버의 문장 취소는 연결이 지금 실행하는 문장(다른 세션의 것)을 멈춘다 (앱 변경 #161, docs/chromite/cancel-busy-connection.md)
 * - 2026-12-06 다음 결과로 넘어가다가 난 오류({@code getMoreResults}, {@link #nextResults})를 쿼리 관리자에 알린다. SQL Server는 배치의 뒤 문장의
 *   오류(RAISERROR, 0으로 나누기)를 여기서 알리는데, 실행 기록은 이미 OK로 닫혀 있었다 (앱 변경 286, docs/chromite/swing-query-manager.md
 *   "결과를 읽다가 난 오류")
 * - 2026-12-07 execute와 결과 열기를 문맥의 취소 관문으로 추적하고, 이 문장의 취소는 문장이 아직 드라이버 호출 안에 있을 때만 관문을 쥔 채
 *   보낸다. 블록 스레드는 추적하는 호출 안에서만 둔다. 비동기 취소 작업이 문장이 끝난 뒤에 도착하면 MariaDB의 {@code KILL QUERY}가 같은 세션의
 *   다음 문장을 멈췄다 (앱 변경 297, docs/chromite/transactions.md "늦은 취소")
 * - 2026-12-08 다른 세션의 문장이 연결을 쓰는 동안 이 문장은 드라이버가 아니라 앱에서 기다린다(execute 앞 {@link #beforeExecute}, Oracle을
 *   위해 문장 열기 앞의 생성자). 기다리는 동안의 취소는 기다림을 끝내고 문장을 실행하지 않는다. 전에는 드라이버의 연결 잠금에서 기다려
 *   취소를 보낼 수 없었고(다른 세션의 문장을 멈추므로), 취소된 문장이 그 문장이 끝난 뒤 서버에서 실행됐다
 *   (앱 변경 309, docs/chromite/transactions.md "기다리는 문장의 취소")
 * - 2026-12-08 오류로 중단된 트랜잭션을 이 문장(직접 입력한 COMMIT·END 등)이 끝내면({@link #recordAbortedTransactionEnd}) 롤백으로 기록하고
 *   문장의 출력에 DB가 롤백했다고 알린다. PostgreSQL은 중단된 트랜잭션의 COMMIT을 성공으로 답하고 롤백해, 쿼리 창이 커밋으로
 *   기록했고(END는 기록이 열린 채 남음) 화면에는 아무 말이 없었다. ROLLBACK 문장은 전처럼 호출한 쪽이 기록한다 (앱 변경 287,
 *   docs/chromite/transactions.md "기록과 서버가 다를 때")
 * - 2026-12-08 그 표시는 문장을 실행한 세션의 것이고(수동 커밋, ROLLBACK 아닌 모든 문장), 그 세션의 다음 문장이 시작하면 지운다. 전에는
 *   COMMIT으로 분류된 문장에만 문맥 전체의 표시를 남기고 다음 커밋만 지워, 커밋이 따르지 않는 경로(스크립트 작업)에서 남은 표시가 나중에
 *   정말 커밋한 COMMIT 문장 뒤의 커밋을 롤백으로 바꿨다 (앱 변경 287 검토 뒤)
 * - 2026-12-10 실행 끝에서 문맥에 문장의 글과 오류를 넘겨, 문장이 끝낸 트랜잭션을 드라이버 대신 다시 시작하게 하고(SQLite) 그 끝을 문장의 기록
 *   뒤에 기록한다. 쿼리 창의 {@code END}, 스크립트 작업의 {@code ROLLBACK} 뒤 문장이 하나씩 커밋됐다 (앱 변경 315,
 *   docs/chromite/transactions.md "문장이 트랜잭션을 끝낸 뒤 드라이버의 BEGIN")
 * - 2026-12-12 다음 결과로 넘어가기({@link #getMoreResults()})와 닫기({@link #close()})도 이 문장의 추적하는 드라이버 호출로 둔다.
 *   SQL Server는 execute가 돌아온 뒤에도 배치의 나머지를 실행하며 보내고, 드라이버는 그 응답을 이 호출들 안에서 읽는다(닫기는 끝까지
 *   읽는다). 추적하지 않아 그동안의 중지가 세션 취소로 가서 아무것도 보내지 않았고, 끝나지 않는 배치(오류가 나는 문장의 무한 루프)는
 *   연결을 끊어야 멈췄다 (앱 변경 325, docs/chromite/transactions.md "실행이 돌아온 뒤의 중지")
 * - 2026-12-12 드라이버 문장을 연 때부터 닫을 때(추적하는 닫기 호출 안)까지 세션에 열린 문장으로 알린다. 결과를 읽는 동안의 중지는 세션의
 *   취소로 가는데, 연결 취소가 없는 드라이버(SQL Server, MariaDB/MySQL)에서는 세션이 이 문장들의 취소를 보낸다. 행·값을 읽는 호출을
 *   추적하지 않아 읽기 속도는 그대로다 (앱 변경 328, docs/chromite/transactions.md "결과를 읽는 중의 중지")
 * - 2026-12-21 Chromite: 블록 시작의 주석 속 {@code JDBCUtils.limitQueryLength} 호출을 지움. 그 메서드를 지웠다 (작업 667,
 *   docs/chromite/model-fixes.md "작업 중 찾은 죽은 코드와 틀린 주석")
 * - 2026-12-26 execute 앞부터 결과나 문장을 닫거나 다시 실행하거나 실패할 때까지 문맥에 열린 결과로 알린다. 다른 세션이 결과를
 *   읽는 동안의 취소는 그 읽기를 멈출 수 있어 문맥이 미룬다 (작업 746, docs/chromite/transactions.md "다른 세션이 결과를 읽는 동안")
 * - 2026-12-27 답이 오지 않은 COMMIT 문장을 롤백으로 기록하지 않음 (작업 803,
 *   docs/chromite/transactions.md "답이 오지 않은 커밋")
 * - 2026-12-28 {@link #close}: 문장이 바꾼 커밋 방식을 서버에 물음 (작업 998, docs/chromite/transactions.md "입력한 IMPLICIT_TRANSACTIONS")
 * - 2026-12-28 앱의 목록을 한 번에 받는 DB에서는 메타데이터 읽기의 페치 크기를 두지 않음({@link #setFetchSize}) (작업 1089, docs/chromite/transactions.md)
 * - 2026-12-29 보내는 문장을 {@link JDBCTransactionStart}에 알림: 첫 질의 전의 트랜잭션을 앱의 질의 없이 앎
 *   (작업 1139, docs/chromite/transactions.md "첫 질의 전의 트랜잭션")
 */
public class JDBCStatementImpl<STATEMENT extends Statement> extends AbstractStatement<JDBCSession> implements JDBCStatement {

    private static final Log log = Log.getLog(JDBCStatementImpl.class);
    // PostgreSQL's synonym of ROLLBACK, which the parser does not classify: it ended the transaction as asked
    private static final String ABORT_KEYWORD = "ABORT";

    protected final STATEMENT original;
    protected String query;
    protected boolean disableLogging;


    private long rsOffset = -1;
    private long rsMaxRows = -1;

    private long updateCount;
    private Throwable executeError;
    // The driver said before the execute that an error had aborted the session's transaction (PostgreSQL)
    private boolean startedAborted;
    // Says that this statement ended an aborted transaction with a rollback (getStatementWarnings), once
    @Nullable
    private SQLWarning abortedEndWarning;
    private boolean closed;
    // In a tracked driver call (execute or result open): only then a cancel for this statement goes to the driver
    private volatile boolean inDriverCall;
    // The number and thread of the last such call: a cancel held for one call must not reach a later one
    private volatile int driverCallNumber;
    private volatile Thread driverCallThread;
    // The running statement, for what the transaction holds before its first query
    @Nullable
    private JDBCTransactionStart.Sending transactionStart;
    // Statements of a batch are not known by the query text
    private boolean batched;
    // The last execute returned a result set
    private boolean hasResult;
    // The result of the statement itself, not its generated keys or a cursor value
    @Nullable
    private JDBCResultSet ownResult;

    public JDBCStatementImpl(
        @NotNull JDBCSession connection,
        @NotNull JDBCObjectSupplier<STATEMENT> original,
        @Nullable String queryString,
        boolean disableLogging
    ) throws SQLException {
        super(connection);
        this.disableLogging = disableLogging;
        this.query = queryString;
        if (connection instanceof JDBCConnectionImpl session) {
            session.callStarted();
        }

        if (isQMLoggingEnabled()) {
            QMUtils.getDefaultHandler().handleStatementOpen(this);
        }

        // We signal statement open BEFORE we get actual one
        // because opening a statement may take a time and we have to measure it
        try {
            if (waitsForConnection()) {
                // Oracle opens a statement under its connection lock: while another session's statement runs, wait here,
                // where the session's cancel ends the wait (JDBCConnectionImpl.cancelBlock), not in the driver
                connection.getExecutionContext().awaitConnection(connection);
            }
            this.original = original.get();
            if (waitsForConnection() && connection instanceof JDBCConnectionImpl session) {
                // The session's cancel reaches the driver through this statement while its result is read (cancelBlock)
                session.statementOpened(this);
            }
        } catch (SQLException e) {
            if (isQMLoggingEnabled()) {
                QMUtils.getDefaultHandler().handleStatementClose(this, -1);
            }
            throw e;
        }
    }

    public STATEMENT getOriginal() {
        return original;
    }

    protected boolean isQMLoggingEnabled() {
        return !disableLogging;
    }

    /**
     * Whether the statement waits in the app while another session's statement runs on the connection
     * ({@link com.seizia.chromite.model.impl.jdbc.JDBCExecutionContext#statementExecuteStarted}). False for a statement that
     * makes no driver call of its own.
     */
    protected boolean waitsForConnection() {
        return true;
    }


    protected void startBlock() {
        this.connection.getProgressMonitor().startBlock(
            this, null);
    }

    protected void endBlock() {
        connection.getProgressMonitor().endBlock();
    }

    @Override
    public void cancelBlock(
        @NotNull DBRProgressMonitor monitor,
        @Nullable Thread blockThread
    ) throws DBException {
        if (connection.getExecutionContext().cancelWaiting(connection)) {
            // It waited in the app behind another session's statement: it ends there and never runs
            return;
        }
        if (connection.getExecutionContext().isServingOtherSession(connection)) {
            // Not yet waiting or registered, while another session's statement runs: the driver's cancel would stop that one
            log.debug("Statement is about to wait for the connection behind another session; cancel not sent");
            return;
        }
        // Once the statement left its driver call, MariaDB's cancel (KILL QUERY) would stop the session's next statement
        int callNumber = driverCallNumber;
        if (!connection.getExecutionContext().cancelCall(
            connection,
            driverCallThread,
            () -> inDriverCall && driverCallNumber == callNumber,
            () -> true,
            () -> getConnection().getDataSource().cancelStatementExecute(monitor, this))
        ) {
            log.debug("Statement is no longer in its driver call; cancel not sent");
        }
    }

    private void driverCallStarted() {
        if (connection instanceof JDBCConnectionImpl session) {
            session.callStarted();
        }
        connection.getExecutionContext().driverCallStarted(() -> {
            driverCallNumber++;
            driverCallThread = Thread.currentThread();
            inDriverCall = true;
        });
    }

    private void driverCallEnded() {
        inDriverCall = false;
        connection.getExecutionContext().driverCallEnded();
    }

    /**
     * Runs a driver call of this statement after its execute returned, under the statement's block and as its tracked call,
     * so that a cancel reaches the driver as the statement's cancel. The driver may still run the statement there: SQL Server
     * sends the rest of a batch while the driver reads it, and closing the statement reads it to the end.
     */
    private <T> T callTracked(@NotNull DriverCall<T> call) throws SQLException {
        this.startBlock();
        try {
            this.driverCallStarted();
            try {
                return call.call();
            } finally {
                this.driverCallEnded();
            }
        } finally {
            this.endBlock();
        }
    }

    // The statement is about to get a result: other sessions are kept from it as its driver needs
    private void resultOpened() {
        if (!waitsForConnection()) {
            return;
        }
        JDBCResultReading reading;
        try {
            reading = connection.getDataSource().getResultReading(getOriginal());
        } catch (Throwable e) {
            log.debug("Can't tell how the driver reads the result: " + e.getMessage());
            reading = JDBCResultReading.SHARED;
        }
        connection.getExecutionContext().resultOpened(this, connection, reading);
    }

    private void resultClosed() {
        connection.getExecutionContext().resultClosed(this);
    }

    /**
     * A result set made with this statement is about to be closed.
     */
    void resultSetClosing(@NotNull JDBCResultSet resultSet) {
        if (resultSet == ownResult) {
            connection.getExecutionContext().resultClosing(this);
        }
    }

    /**
     * A result set made with this statement was closed, or failed.
     */
    void resultSetEnded(@NotNull JDBCResultSet resultSet) {
        if (resultSet == ownResult) {
            ownResult = null;
            resultClosed();
        }
    }

    private boolean moveToNextResult(@NotNull DriverCall<Boolean> call) throws SQLException {
        // Before the call: closing the result before it ended that result, and the driver goes on receiving the same response
        resultOpened();
        boolean hasResult = false;
        try {
            hasResult = callTracked(call);
            return hasResult;
        } catch (SQLException e) {
            handleMoreResultsError(e);
            throw e;
        } finally {
            if (!hasResult) {
                resultClosed();
            }
        }
    }

    @FunctionalInterface
    private interface DriverCall<T> {
        T call() throws SQLException;
    }

    @NotNull
    @Override
    public JDBCSession getConnection() {
        return connection;
    }

    ////////////////////////////////////////////////////////////////////
    // DBC Statement overrides

    /// /////////////////////////////////////////////////////////////////

    @Nullable
    @Override
    public String getQueryString() {
        return query;
    }

    @Override
    public void setQueryString(@Nullable String query) {
        this.query = query;
    }

    @Override
    public boolean executeStatement() throws DBCException {
        try {
            //            return SecurityManagerUtils.wrapDriverActions(connection.getDataSource().getContainer(), () -> execute(query));
            return execute(query);
        } catch (Throwable e) {
            throw new DBSQLException(query, e, connection.getExecutionContext());
        }
    }

    @Override
    public void addToBatch() throws DBCException {
        try {
            addBatch(query);
        } catch (SQLException e) {
            throw new DBCException(e, connection.getExecutionContext());
        }
    }

    @Override
    public long[] executeStatementBatch() throws DBCException {
        try {
            try {
                return this.executeLargeBatch();
            } catch (SQLFeatureNotSupportedException | UnsupportedOperationException | IncompatibleClassChangeError e) {
                int[] result = this.executeBatch();
                long[] longResult = new long[result.length];
                for (int i = 0; i < result.length; i++) {
                    longResult[i] = result[i];
                }
                return longResult;
            }
        } catch (Throwable e) {
            throw new DBSQLException(query, e, connection.getExecutionContext());
        }
    }

    @Nullable
    @Override
    public JDBCResultSet openResultSet() throws DBCException {
        // Some driver perform real RS fetch at this moment.
        // So let's start the block
        this.startBlock();
        try {
            this.driverCallStarted();
            try {
                return getResultSet();
            } finally {
                this.driverCallEnded();
            }
        } catch (SQLException e) {
            resultClosed();
            throw new DBCException(e, connection.getExecutionContext());
        } finally {
            this.endBlock();
        }
    }

    @Nullable
    @Override
    public JDBCResultSet openGeneratedKeysResultSet() throws DBCException {
        try {
            return makeKeysResultSet();
        } catch (SQLException e) {
            throw new DBCException(e, connection.getExecutionContext());
        }
    }

    @Override
    public long getUpdateRowCount() throws DBCException {
        if (closed) {
            return updateCount;
        }
        try {
            try {
                return getLargeUpdateCount();
            } catch (Throwable ignored) {
                return getUpdateCount();
            }
        } catch (SQLException e) {
            throw new DBCException(e, connection.getExecutionContext());
        }
    }

    @Override
    public boolean nextResults() throws DBCException {
        try {
            return getMoreResults();
        } catch (SQLException e) {
            throw new DBCException(e, connection.getExecutionContext());
        }
    }

    @Override
    public void setLimit(long offset, long limit) throws DBCException {
        int totalRows;
        if (offset <= 0) {
            // Just set max row num
            totalRows = (int) limit;
            this.rsMaxRows = limit;
        } else {
            // Remember limit values - we'll use them in resultset fetch routine
            this.rsOffset = offset;
            this.rsMaxRows = limit;
            totalRows = limit > 0 ? (int) (offset + limit) : -1;
        }
        if (totalRows > 0 && connection.getDataSource().getInfo().supportsResultSetLimit()) {
            try {
                setMaxRows(totalRows);
            } catch (SQLException e) {
                // [JDBC:ODBC] Probably setMaxRows is not supported. Just log this error
                // We'll use rsOffset and rsMaxRows anyway
                log.debug(getOriginal().getClass().getName() + ".setMaxRows not supported?", e);
            }
        }
    }

    @Nullable
    protected JDBCResultSet makeResultSet(@Nullable ResultSet resultSet) throws SQLException {
        if (resultSet == null) {
            return null;
        }
        JDBCResultSet dbResult = createResultSetImpl(resultSet);
        // Scroll original result set if needed
        if (rsOffset > 0) {
            JDBCUtils.scrollResultSet(resultSet, rsOffset, !getConnection().getDataSource().getInfo().supportsResultSetScroll());
        }

        if (rsMaxRows > 0 && connection.getDataSource().getInfo().supportsResultSetLimit()) {
            dbResult.setMaxRows(rsMaxRows);
        }
        return dbResult;
    }

    @Nullable
    private JDBCResultSet makeKeysResultSet() throws SQLException {
        JDBCResultSet own = ownResult;
        try {
            return makeResultSet(getOriginal().getGeneratedKeys());
        } finally {
            ownResult = own;
        }
    }

    protected JDBCResultSet createResultSetImpl(ResultSet resultSet) throws SQLException {
        hasResult = true;
        ownResult = connection.getDataSource().getJdbcFactory().createResultSet(connection, this, resultSet, disableLogging);
        return ownResult;
    }

    ////////////////////////////////////////////////////////////////////
    // Statement overrides

    /// /////////////////////////////////////////////////////////////////

    protected boolean handleExecuteResult(boolean result) {
        hasResult = result;
        return result;
    }

    protected int handleExecuteResult(int result) {
        updateCount = result;
        return result;
    }

    @NotNull
    protected SQLException handleExecuteError(@NotNull Throwable ex) {
        this.executeError = ex;
        if (ex instanceof SQLException sqlException) {
            return sqlException;
        } else {
            return new SQLException(ModelMessages.model_jdbc_exception_internal_jdbc_driver_error, ex);
        }
    }

    /**
     * @throws SQLException the statement was canceled while it waited for the connection behind another session's statement;
     *                      it did not run and {@link #afterExecute} must not follow
     */
    protected void beforeExecute() throws SQLException {
        this.updateCount = -1;
        this.executeError = null;
        this.startedAborted = false;
        this.abortedEndWarning = null;
        // Running the statement again ends its result
        this.ownResult = null;
        this.hasResult = false;
        resultClosed();
        // A commit that follows the session's earlier statement can no longer come
        this.connection.getExecutionContext().abortedEndMarkExpired(connection);
        this.connection.getExecutionContext().lockStatementExecution(this);

        if (isQMLoggingEnabled()) {
            QMUtils.getDefaultHandler().handleStatementExecuteBegin(this);
        }
        if (JDBCTrace.isApiTraceEnabled()) {
            JDBCTrace.traceQueryBegin(getQueryString());
        }
        this.startBlock();
        if (waitsForConnection()) {
            // Waits in the app, under this statement's block, while another session's statement runs
            try {
                this.connection.getExecutionContext().statementExecuteStarted(this, connection);
            } catch (SQLException e) {
                this.executeError = e;
                this.endBlock();
                if (isQMLoggingEnabled()) {
                    QMUtils.getDefaultHandler().handleStatementExecuteEnd(this, this.updateCount, e);
                }
                throw e;
            }
        }
        resultOpened();
        // Read after the wait: another session's statement on the connection may have aborted or ended the transaction
        this.startedAborted = isTransactionAborted();
        this.transactionStart = startSending();
        this.driverCallStarted();
        // Set only inside the tracked call: a session cancel that is being sent never sees this thread
        this.connection.setBlockThread(Thread.currentThread());
    }

    protected void afterExecute() {
        if (transactionStart != null) {
            transactionStart.ended(executeError == null);
            transactionStart = null;
        }
        if (!hasResult) {
            resultClosed();
        }
        // Before the other session's statements may run: a transaction this statement ended is begun again (SQLite)
        JDBCTransactionRestore.End restoredEnd =
            this.connection.getExecutionContext().statementExecuteEnded(this, getQueryString(), executeError);
        this.connection.setBlockThread(null);
        this.driverCallEnded();
        if (JDBCUtils.LOG_JDBC_WARNINGS) {
            try {
                JDBCUtils.reportWarnings(getSession(), this.getWarnings());
            } catch (Throwable e) {
                log.debug("Error reading JDBC warnings: " + e.getMessage());
            }
        }

        this.endBlock();
        if (isQMLoggingEnabled()) {
            QMUtils.getDefaultHandler().handleStatementExecuteEnd(this, this.updateCount, this.executeError);
        }
        if (startedAborted && executeError == null) {
            recordAbortedTransactionEnd();
        }
        if (executeError != null && isCommitStatement()) {
            connection.getExecutionContext().recordUnansweredCommit(executeError, isQMLoggingEnabled());
        }
        if (restoredEnd != null) {
            // After the statement's own record, so that it counts in the transaction it ended
            connection.getExecutionContext().transactionEndedAtStatement(
                connection, restoredEnd == JDBCTransactionRestore.End.COMMITTED, isQMLoggingEnabled());
        }
    }

    private boolean isCommitStatement() {
        String queryString = getQueryString();
        return queryString != null && new SQLQuery(connection.getDataSource(), queryString).getType() == SQLQueryType.COMMIT;
    }

    @Nullable
    private JDBCTransactionStart.Sending startSending() {
        try {
            return JDBCTransactionStart.sending(
                connection.getDataSource(), connection.getOriginal(), batched ? null : getQueryString());
        } catch (Throwable e) {
            // Without its connection the statement fails too
            log.debug("Can't follow the start of the transaction: " + e.getMessage());
            return null;
        }
    }

    private boolean isTransactionAborted() {
        try {
            return JDBCTransactionProbe.isAborted(connection.getDataSource(), connection.getOriginal());
        } catch (Throwable e) {
            log.debug("Can't read the driver's transaction state: " + e.getMessage());
            return false;
        }
    }

    /**
     * An aborted transaction accepts only statements that end it. PostgreSQL ends it with a rollback for COMMIT and END
     * too, and reports success, so the record would stay open (END) or end as committed (the query window commits after
     * a COMMIT statement). Here the record ends as rolled back and the statement's output says why. A ROLLBACK statement
     * is left to its caller, as before; ROLLBACK TO SAVEPOINT keeps the transaction, so the driver does not say NONE.
     */
    private void recordAbortedTransactionEnd() {
        JDBCExecutionContext context = connection.getExecutionContext();
        try {
            Connection driverConnection = connection.getOriginal();
            DBCServerTransaction state = JDBCTransactionProbe.readDriver(connection.getDataSource(), driverConnection);
            String queryString = getQueryString();
            if (state == null || state.kind() != DBCServerTransaction.Kind.NONE || queryString == null) {
                return;
            }
            SQLQueryType queryType = new SQLQuery(connection.getDataSource(), queryString).getType();
            if (queryType == SQLQueryType.ROLLBACK) {
                return;
            }
            if (isQMLoggingEnabled()) {
                QMUtils.getDefaultHandler().handleTransactionRollback(context, null);
            } else {
                QMUtils.handleUnloggedTransactionEnd(context, false, null);
            }
            if (!driverConnection.getAutoCommit()) {
                // The query window commits after a statement it classifies as COMMIT in manual commit: that commit has
                // nothing left to end. Marked whatever this side's classification says, as the caller's may differ
                context.abortedTransactionEndedByStatement(connection);
            }
            if (!ABORT_KEYWORD.equalsIgnoreCase(SQLUtils.getFirstKeyword(connection.getDataSource().getSQLDialect(), queryString))) {
                abortedEndWarning = new SQLWarning(
                    ModelMessages.model_jdbc_aborted_transaction_rolled_back, SQLState.SQL_01000.getCode());
            }
        } catch (Throwable e) {
            log.debug("Can't record the end of the aborted transaction: " + e.getMessage());
        }
    }

    /// /////////////////////////////////
    // Executions
    @Override
    public boolean execute(@NotNull String sql) throws SQLException {
        setQueryString(sql);
        this.beforeExecute();
        try {
            return handleExecuteResult(getOriginal().execute(sql));
        } catch (Throwable e) {
            throw this.handleExecuteError(e);
        } finally {
            this.afterExecute();
        }
    }

    @Nullable
    @Override
    public JDBCResultSet executeQuery(@NotNull String sql) throws SQLException {
        setQueryString(sql);
        this.beforeExecute();
        try {
            return makeResultSet(getOriginal().executeQuery(sql));
        } catch (Throwable e) {
            throw this.handleExecuteError(e);
        } finally {
            this.afterExecute();
        }
    }

    @Override
    public int executeUpdate(String sql) throws SQLException {
        setQueryString(sql);
        this.beforeExecute();
        try {
            return handleExecuteResult(getOriginal().executeUpdate(sql));
        } catch (Throwable e) {
            throw this.handleExecuteError(e);
        } finally {
            this.afterExecute();
        }
    }

    @Override
    public int[] executeBatch() throws SQLException {
        this.beforeExecute();
        try {
            return getOriginal().executeBatch();
        } catch (Throwable e) {
            throw this.handleExecuteError(e);
        } finally {
            this.afterExecute();
        }
    }

    @Override
    public int executeUpdate(String sql, int autoGeneratedKeys) throws SQLException {
        setQueryString(sql);
        this.beforeExecute();
        try {
            return handleExecuteResult(getOriginal().executeUpdate(sql, autoGeneratedKeys));
        } catch (Throwable e) {
            throw this.handleExecuteError(e);
        } finally {
            this.afterExecute();
        }
    }

    @Override
    public int executeUpdate(String sql, int[] columnIndexes) throws SQLException {
        setQueryString(sql);
        this.beforeExecute();
        try {
            return handleExecuteResult(getOriginal().executeUpdate(sql, columnIndexes));
        } catch (Throwable e) {
            throw this.handleExecuteError(e);
        } finally {
            this.afterExecute();
        }
    }

    @Override
    public int executeUpdate(String sql, String[] columnNames) throws SQLException {
        setQueryString(sql);
        this.beforeExecute();
        try {
            return handleExecuteResult(getOriginal().executeUpdate(sql, columnNames));
        } catch (Throwable e) {
            throw this.handleExecuteError(e);
        } finally {
            this.afterExecute();
        }
    }

    @Override
    public boolean execute(String sql, int autoGeneratedKeys) throws SQLException {
        setQueryString(sql);
        this.beforeExecute();
        try {
            return handleExecuteResult(getOriginal().execute(sql, autoGeneratedKeys));
        } catch (Throwable e) {
            throw this.handleExecuteError(e);
        } finally {
            this.afterExecute();
        }
    }

    @Override
    public boolean execute(String sql, int[] columnIndexes) throws SQLException {
        setQueryString(sql);
        this.beforeExecute();
        try {
            return handleExecuteResult(getOriginal().execute(sql, columnIndexes));
        } catch (Throwable e) {
            throw this.handleExecuteError(e);
        } finally {
            this.afterExecute();
        }
    }

    @Override
    public boolean execute(String sql, String[] columnNames) throws SQLException {
        setQueryString(sql);
        this.beforeExecute();
        try {
            return handleExecuteResult(getOriginal().execute(sql, columnNames));
        } catch (Throwable e) {
            throw this.handleExecuteError(e);
        } finally {
            this.afterExecute();
        }
    }

    /// /////////////////////////////////
    // Close
    @Override
    public void close() {
/*
        // Do not check for warnings here
        // Sometimes warnings are cached in connection and as a result we got a lot of spam in log
        // for each closed statement on this connection (MySQL)
        try {
            JDBCUtils.reportWarnings(getOriginal().getWarnings());
            getOriginal().clearWarnings();
        } catch (Throwable e) {
            log.debug("Can't check for statement warnings", e);
        }
*/

        // Close statement
        connection.getExecutionContext().resultClosing(this);
        Throwable closeError = null;
        try {
            if (waitsForConnection()) {
                callTracked(() -> {
                    try {
                        getOriginal().close();
                    } finally {
                        // Inside the tracked call: a session cancel runs only when no tracked call does, so it never sends
                        // the cancel of a statement that is closing or closed
                        if (connection instanceof JDBCConnectionImpl session) {
                            session.statementClosed(this);
                        }
                    }
                    return null;
                });
            } else {
                getOriginal().close();
            }
        } catch (Throwable e) {
            closeError = e;
        }
        // After the driver's close, which may receive the rest of the result
        this.ownResult = null;
        resultClosed();

        this.closed = true;
        getConnection().getExecutionContext().unlockStatementExecution(this);
        // Now that the whole batch has run: the driver would keep the rest of its results in memory for a question before
        connection.getExecutionContext().followServerCommitMode(getQueryString());

        try {
            super.close();
        } catch (Throwable e) {
            if (closeError != null) {
                log.error("Error closing statement (suppressed", e);
            }
            throw new DBRuntimeException(e);
        }
        if (closeError != null) {
            throw new DBRuntimeException(closeError);
        }
    }

    /// /////////////////////////////////
    // Other
    @Override
    public int getMaxFieldSize() throws SQLException {
        return getOriginal().getMaxFieldSize();
    }

    @Override
    public void setMaxFieldSize(int max) throws SQLException {
        getOriginal().setMaxFieldSize(max);
    }

    @Override
    public int getMaxRows() throws SQLException {
        return getOriginal().getMaxRows();
    }

    @Override
    public void setMaxRows(int max) throws SQLException {
        getOriginal().setMaxRows(max);
    }

    @Override
    public void setEscapeProcessing(boolean enable) throws SQLException {
        getOriginal().setEscapeProcessing(enable);
    }

    @Override
    public int getQueryTimeout() throws SQLException {
        return getOriginal().getQueryTimeout();
    }

    @Override
    public void setQueryTimeout(int seconds) throws SQLException {
        getOriginal().setQueryTimeout(seconds);
    }

    @Override
    public void cancel() throws SQLException {
        getOriginal().cancel();
    }

    @Override
    public SQLWarning getWarnings() throws SQLException {
        return getOriginal().getWarnings();
    }

    @Override
    public void clearWarnings() throws SQLException {
        getOriginal().clearWarnings();
    }

    @Override
    public void setCursorName(String name) throws SQLException {
        getOriginal().setCursorName(name);
    }

    @Nullable
    @Override
    public JDBCResultSet getResultSet() throws SQLException {
        return makeResultSet(getOriginal().getResultSet());
    }

    @Nullable
    @Override
    public Throwable[] getStatementWarnings() throws DBCException {
        try {
            List<Throwable> warnings = null;
            SQLWarning abortedEnd = abortedEndWarning;
            if (abortedEnd != null) {
                abortedEndWarning = null;
                warnings = new ArrayList<>();
                warnings.add(abortedEnd);
            }
            for (SQLWarning warning = getWarnings(); warning != null; warning = warning.getNextWarning()) {
                if (warning.getMessage() == null && warning.getErrorCode() == 0) {
                    // Skip trash [Excel driver]
                    continue;
                }
                if (warnings == null) {
                    warnings = new ArrayList<>();
                }
                if (warnings.contains(warning)) {
                    // Cycle
                    break;
                }
                warnings.add(warning);
            }
            if (!CommonUtils.isEmpty(warnings)) {
                try {
                    clearWarnings();
                } catch (Throwable e) {
                    log.debug("Internal error during clearWarnings", e);
                }
            }
            return warnings == null ? null : warnings.toArray(new Throwable[0]);
        } catch (SQLException e) {
            throw new DBCException(e, connection.getExecutionContext());
        }
    }

    @Override
    public void setStatementTimeout(int timeout) throws DBCException {
        try {
            getOriginal().setQueryTimeout(timeout);
        } catch (SQLException e) {
            throw new DBCException(e, connection.getExecutionContext());
        }
    }

    @Override
    public void setResultsFetchSize(int fetchSize) throws DBCException {
        try {
            getOriginal().setFetchSize(fetchSize);
        } catch (SQLException e) {
            throw new DBCException(e, connection.getExecutionContext());
        }
    }

    @Override
    public int getUpdateCount() throws SQLException {
        if (closed) {
            return (int) updateCount;
        }
        int uc = getOriginal().getUpdateCount();
        if (uc >= 0) {
            // Cache update count (for QM logging)
            this.updateCount = uc;
        }
        return uc;
    }

    @Override
    public long getLargeUpdateCount() throws SQLException {
        if (closed) {
            return updateCount;
        }
        final long uc = getOriginal().getLargeUpdateCount();
        if (uc >= 0) {
            // Cache update count (for QM logging)
            this.updateCount = uc;
        }
        return uc;
    }

    @Override
    public boolean getMoreResults() throws SQLException {
        return moveToNextResult(() -> getOriginal().getMoreResults());
    }

    /**
     * The execute call has returned and its execution is already recorded as it ended. SQL Server reports the error of a
     * later statement of the batch only here, so the query manager records it as the execution's error.
     */
    private void handleMoreResultsError(@NotNull SQLException error) {
        if (isQMLoggingEnabled()) {
            QMUtils.getDefaultHandler().handleStatementError(this, error);
        }
    }

    @Override
    public void setFetchDirection(int direction) throws SQLException {
        getOriginal().setFetchDirection(direction);
    }

    @Override
    public int getFetchDirection() throws SQLException {
        return getOriginal().getFetchDirection();
    }

    @Override
    public void setFetchSize(int rows) throws SQLException {
        // Integer.MIN_VALUE, which asks Connector/J to stream, is the caller's explicit wish
        if (rows > 0 && connection.getPurpose() == DBCExecutionPurpose.META && connection.getDataSource().isMetadataReadWhole()) {
            return;
        }
        getOriginal().setFetchSize(rows);
    }

    @Override
    public int getFetchSize() throws SQLException {
        return getOriginal().getFetchSize();
    }

    @Override
    public int getResultSetConcurrency() throws SQLException {
        return getOriginal().getResultSetConcurrency();
    }

    @Override
    public int getResultSetType() throws SQLException {
        return getOriginal().getResultSetType();
    }

    @Override
    public void addBatch(String sql) throws SQLException {
        batched = true;
        getOriginal().addBatch(sql);
    }

    @Override
    public void clearBatch() throws SQLException {
        getOriginal().clearBatch();
    }

    @Override
    public boolean getMoreResults(int current) throws SQLException {
        return moveToNextResult(() -> getOriginal().getMoreResults(current));
    }

    @Nullable
    @Override
    public ResultSet getGeneratedKeys() throws SQLException {
        return makeKeysResultSet();
    }

    @Override
    public int getResultSetHoldability() throws SQLException {
        return getOriginal().getResultSetHoldability();
    }

    @Override
    public boolean isClosed() throws SQLException {
        return getOriginal().isClosed();
    }

    @Override
    public boolean isStatementClosed() throws DBCException {
        try {
            return isClosed();
        } catch (SQLException e) {
            throw new DBCException("Unable to determine if statement is closed", e);
        }
    }

    @Override
    public void setPoolable(boolean poolable) throws SQLException {
        getOriginal().setPoolable(poolable);
    }

    @Override
    public boolean isPoolable() throws SQLException {
        return getOriginal().isPoolable();
    }

    @Override
    public void closeOnCompletion() throws SQLException {
        getOriginal().closeOnCompletion();
    }

    @Override
    public boolean isCloseOnCompletion() throws SQLException {
        return getOriginal().isCloseOnCompletion();
    }

    @Override
    public <T> T unwrap(Class<T> iface) throws SQLException {
        return getOriginal().unwrap(iface);
    }

    @Override
    public boolean isWrapperFor(Class<?> iface) throws SQLException {
        return getOriginal().isWrapperFor(iface);
    }

    @Override
    public String toString() {
        return "JDBC Statement [" + query + "]";
    }
}
