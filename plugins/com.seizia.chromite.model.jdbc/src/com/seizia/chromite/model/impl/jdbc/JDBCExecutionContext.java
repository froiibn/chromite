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
package com.seizia.chromite.model.impl.jdbc;

import org.eclipse.core.runtime.IStatus;
import org.eclipse.core.runtime.Status;
import org.eclipse.osgi.util.NLS;
import org.jkiss.code.NotNull;
import org.jkiss.code.Nullable;
import org.jkiss.dbeaver.DBException;
import com.seizia.chromite.Log;
import com.seizia.chromite.model.DBPAdaptable;
import com.seizia.chromite.model.DBPTransactionIsolation;
import com.seizia.chromite.model.connection.DBPWriteHours;
import com.seizia.chromite.model.exec.*;
import com.seizia.chromite.model.exec.jdbc.JDBCServerSessionIdReader;
import com.seizia.chromite.model.exec.jdbc.JDBCSession;
import com.seizia.chromite.model.exec.jdbc.JDBCTransactionProbe;
import com.seizia.chromite.model.exec.jdbc.JDBCTransactionRestore;
import com.seizia.chromite.model.impl.AbstractExecutionContext;
import com.seizia.chromite.model.impl.jdbc.exec.JDBCSavepointImpl;
import com.seizia.chromite.model.messages.ModelMessages;
import com.seizia.chromite.model.qm.QMUtils;
import com.seizia.chromite.model.runtime.AbstractJob;
import com.seizia.chromite.model.runtime.DBRProgressMonitor;
import com.seizia.chromite.model.sql.SQLDialect;
import com.seizia.chromite.model.sql.SQLScriptElement;
import com.seizia.chromite.model.sql.SQLSyntaxManager;
import com.seizia.chromite.model.sql.exec.SQLReadOnlyCheck;
import com.seizia.chromite.model.sql.exec.SQLTransactionEnds;
import com.seizia.chromite.model.sql.parser.SQLScriptParser;
import com.seizia.chromite.runtime.DBWorkbench;
import com.seizia.chromite.utils.RuntimeUtils;
import org.jkiss.utils.CommonUtils;

import java.lang.reflect.InvocationTargetException;
import java.sql.Connection;
import java.sql.SQLException;
import java.sql.SQLFeatureNotSupportedException;
import java.sql.Savepoint;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Queue;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ConcurrentLinkedQueue;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.locks.Condition;
import java.util.concurrent.locks.ReentrantLock;
import java.util.function.BooleanSupplier;
import java.util.function.Consumer;

/**
 * JDBCExecutionContext.
 * Implements transaction manager and execution context defaults.
 * Both depend on datasource implementation.
 *
 * 변경 이력:
 * - 2026-11-08 {@link DBCTransactionProbe}: 세션의 트랜잭션이 무엇을 쥐었는지 방언의 질의({@link JDBCTransactionProbe})로 이 문맥의
 *   JDBC 연결에 물음. 쿼리 관리자의 추적기가 사용자 작업 뒤에 부름 (docs/chromite/idle-transactions.md "트랜잭션 상태")
 * - 2026-11-22 드라이버 execute 호출 안의 문장을 시작 순서로 기억하고({@link #isServingOtherSession}), 다른 세션의 문장 뒤에서 기다리는 세션의
 *   취소가 그 문장을 멈추지 않게 함 (앱 변경 #161, docs/chromite/cancel-busy-connection.md)
 * - 2026-11-25 닫힌 세션을 읽기가 다시 열 때({@link #getConnection(DBRProgressMonitor, boolean)}) Invalidate/Reconnect처럼 이 문맥의 커밋 방식·격리
 *   수준·상태로 열고, {@code connect}는 잠금을 기다리는 동안 다른 스레드가 연 세션을 하나 더 열지 않음. Invalidate/Reconnect 중에 메타데이터를
 *   읽으면 세션이 둘 열려 하나는 연결을 끊은 뒤에도 서버에 남았고, 남은 메타데이터 세션은 연결의 기본값(수동 커밋)으로 열려 첫 읽기부터 트랜잭션을
 *   쥐었다 (앱 변경 #186, docs/chromite/connection-lifecycle.md "닫힌 세션을 다시 열 때")
 * - 2026-11-28 쿼리 관리자에 닫혔다고 알린 문맥이 다시 연결하면({@code disconnect(true)} 뒤 {@code connect}) 새 서버 세션을 다시 알림
 *   ({@code handleContextOpen}), 다른 인스턴스로 세션 옮기기({@link #reconnectTo}): 옛 인스턴스의 문맥 목록에서 빠지고 새 인스턴스의 목록에 듦.
 *   PostgreSQL 쿼리 창의 자기 세션이 다른 DB로 다시 연결된 뒤 열린 트랜잭션이 앱에 보이지 않아(상태 줄, 창 닫기 질문) 묻지 않고 끝났고,
 *   문맥은 처음 DB의 목록에 남았다 (docs/chromite/swing-sql-editor-session-ui.md "자기 세션을 다른 DB로 다시 연결할 때")
 * - 2026-11-28 {@link #getServerSessionId}: 세션을 열 때({@link #connect}) 방언({@link JDBCServerSessionIdReader})으로 서버의 세션 번호를 한 번
 *   읽어 둠. 쿼리 창 탭이 EDT에서 서버를 부르지 않고 보이게 하려는 것이다. 새 세션의 부트스트랩 문장·상태 초기화보다 먼저, 인스턴스의 배타 잠금 아래에서 읽는다
 *   (앱 변경 #193, docs/chromite/swing-sql-editor-session-ui.md "탭의 세션 번호")
 * - 2026-12-06 읽기 전용 연결의 시작 쿼리 중 쓰는 문장을 보내기 전에 거절({@link #filterBootstrapQueries}): "SQL 오류 무시"면 빼고 연결마다
 *   한 번 알리며, 아니면 {@link #connect}가 거절로 문맥 열기를 실패시킨다(서버의 시작 쿼리 오류는 전처럼 경고만). 알림과 실패 글 모두 거절한
 *   시작 쿼리를 적는다. 닫힌 문맥을 다시 열다 거절되면 쿼리 관리자에 닫힘을 알리고 다음 연결에서 다시 열림을 알린다. 판단이 없어 SQL Server·Oracle은
 *   시작 쿼리의 INSERT를 문맥마다 실행·커밋했다 (앱 변경 284, docs/chromite/swing-sql-exec-safety.md "시작 쿼리의 읽기 전용 거절")
 * - 2026-12-07 취소 관문({@link #sendCancel}, {@link #driverCallStarted}): 취소는 관문을 쥔 채 대상 호출이 아직 진행 중일 때만 드라이버에
 *   보내고, 추적하는 드라이버 호출(문장 실행·결과 열기, 이 클래스와 세션의 트랜잭션 제어)은 보내는 동안 시작하지 않는다. 기다림은 둘 다
 *   {@link #CANCEL_GATE_TIMEOUT_MS}까지다. 비동기 취소 작업이 문장이 끝난 뒤에 도착해 같은 세션의 다음 문장을 멈췄다(MariaDB {@code KILL QUERY},
 *   PostgreSQL {@code cancelQuery}가 세이브포인트 문장을 멈추면 트랜잭션이 중단됨) (앱 변경 297, docs/chromite/transactions.md "늦은 취소")
 * - 2026-12-07 실행 중인 문장 목록이 {@link DBCStatement}가 아닌 문장도 세션과 함께 받음({@code statementExecuteStarted(Object, DBCSession)}):
 *   Chromite Agent의 JDBC 문장이 "단일 연결 사용" 연결에서 쿼리 창 문장과 같은 연결을 쓰는데 목록에 없어, 에이전트 취소가 쿼리 창 문장을,
 *   쿼리 창 중지가 에이전트 문장을 멈췄다(PostgreSQL·MariaDB) (앱 변경 308, docs/chromite/transactions.md "늦은 취소")
 * - 2026-12-08 다른 세션의 문장이 실행 중이면 새 문장은 드라이버가 아니라 앱에서 기다린다({@link #statementExecuteStarted}: 확인과 등록이
 *   한 단계, {@link #awaitConnection}: Oracle의 문장 열기 앞). 기다리는 세션의 취소({@link #cancelWaiting})는 드라이버에 아무것도 보내지 않고
 *   기다림을 끝내며, 그 문장은 실행되지 않는다. 전에는 드라이버의 연결 잠금에서 기다리는 문장에 취소를 보낼 수 없어(다른 세션의 문장을
 *   멈추므로) 취소된 문장이 앞 문장이 끝난 뒤 서버에서 실행됐다. 같은 스레드가 연 다른 세션의 문장은 기다리지 않는다(자기를 기다리게 됨)
 *   (앱 변경 309, docs/chromite/transactions.md "기다리는 문장의 취소")
 * - 2026-12-08 주석만: {@link #statementExecuteStarted}에 기다림의 범위(두 세션이 쓰는 모든 문맥)와 문장을 나누지 않는 드라이버에서 바뀌는 점을 적음
 *   (앱 변경 309 검토, docs/chromite/transactions.md "기다리는 문장의 취소"의 "적용 범위"·"한계")
 * - 2026-12-08 {@link #commit}·{@link #rollback}: 기록을 끈 세션(데이터 적재)의 커밋·롤백도 성공하면 기록과 추적기에 반영
 *   ({@link QMUtils#handleUnloggedTransactionEnd}, 이벤트 없음). 전에는 적재가 사용자의 답대로 트랜잭션을 끝낸 뒤에도 앱이 열린 트랜잭션을
 *   보이고 닫기·끊기·자동 커밋 전환에서 물었다 (앱 변경 306, docs/chromite/transactions.md "기록과 서버가 다를 때")
 * - 2026-12-08 {@link #commit}·{@link #rollback}: 기록을 끈 세션의 커밋·롤백이 실패하면 예외를 넘기기 전에 이 스레드에서 DB에 한 번 묻는다
 *   ({@code QMUtils.handleUnloggedTransactionFailure}). 앞선 커밋 뒤 정한 "없음"이 남아 커밋하지 않은 행을 가렸다(롤백 경고는 성공)
 * - 2026-12-08 {@link #commit}·{@link #rollback}: 성공한 뒤에만 커밋·롤백으로 기록한다(전에는 {@code finally}에서 실패해도 기록). 실패하면
 *   기록을 켠 세션도 DB에 묻고 트랜잭션이 없으면 롤백으로 기록한다({@link QMUtils#handleTransactionEndFailure}). 드라이버가 중단됐다고 아는
 *   트랜잭션에는 커밋을 보내지 않고 실패시키며({@link #isTransactionAborted}), 바로 앞 COMMIT 문장이 중단된 트랜잭션을 끝내 롤백으로
 *   기록했으면({@link #abortedTransactionEndedByStatement}) 뒤따르는 커밋은 아무것도 하지 않는다. 문맥을 열 때의 커밋은 시작 쿼리가
 *   트랜잭션을 중단시켰으면 롤백으로 끝낸다. PostgreSQL에서 중단된 트랜잭션의 커밋과 지연 제약으로 실패한 커밋이 "committed"로 기록되고,
 *   커밋이 실제로는 롤백했는데 성공으로 보였다 (앱 변경 287, docs/chromite/transactions.md "기록과 서버가 다를 때")
 * - 2026-12-08 {@link #abortedTransactionEndedByStatement}의 표시를 문장을 실행한 세션에 묶고, 그 세션의 다음 문장이나 닫기에서 지운다
 *   ({@link #abortedEndMarkExpired}). 문맥 전체의 표시가 커밋이 따르지 않는 경로(스크립트 작업의 COMMIT)에서 남아, 다른 세션이 정말 커밋한
 *   COMMIT 문장 뒤의 커밋을 기록하지 않고 롤백으로 알렸다 (앱 변경 287 검토 뒤)
 * - 2026-12-10 {@link #transactionEndedByStatement}: 입력한 COMMIT·ROLLBACK 문장이 끝낸 트랜잭션은 드라이버가 뒤따르는 커밋·롤백을 거절해도
 *   끝난 것으로 기록하고, 드라이버의 수동 커밋을 되살린다({@link #restoreManualCommit}). SQLite 드라이버는 거절하며 다음 트랜잭션의 BEGIN을
 *   보내지 않아, 문장은 오류로 보이고 기록은 열린 채였으며 그 뒤 문장은 사용자가 모르게 하나씩 커밋되고 Commit·Roll Back은 다시 연결할
 *   때까지 거절됐다. 받아들이는 드라이버(PostgreSQL·MariaDB·SQL Server·Oracle)에는 전과 같은 호출이 간다 (앱 변경 313,
 *   docs/chromite/transactions.md "COMMIT/ROLLBACK 문장")
 * - 2026-12-10 문장의 실행 끝({@link #statementExecuteEnded})에서 방언({@link JDBCTransactionRestore}, SQLite)에 그 문장이 트랜잭션을 끝냈는지
 *   묻고, 끝냈으면 방언이 트랜잭션을 다시 시작한 뒤 끝을 기록한다({@link #transactionEndedAtStatement}, Chromite Agent 문장은 바로). 쿼리 창의
 *   {@code END}·{@code COMMIT TRANSACTION}, 스크립트 작업의 {@code ROLLBACK}, Agent의 {@code COMMIT}처럼 드라이버를 다시 부르지 않는 경로에서
 *   SQLite 드라이버의 {@code begin;}이 없어 뒤 문장이 사용자가 모르게 하나씩 커밋됐다. 그 끝을 기록한 세션의 {@link #transactionEndedByStatement}는
 *   아무것도 보내지 않는다. 다른 DB에는 보내는 것이 없다 (앱 변경 315, docs/chromite/transactions.md "문장이 트랜잭션을 끝낸 뒤 드라이버의 BEGIN")
 * - 2026-12-12 주석만: 추적하는 드라이버 호출에 문장의 다음 결과로 넘어가기와 닫기를 더해 적음 (앱 변경 325, docs/chromite/transactions.md
 *   "실행이 돌아온 뒤의 중지")
 * - 2026-12-12 {@link #filterBootstrapQueries}: 읽기 전용 연결의 시작 쿼리 중 세션이나 트랜잭션을 읽기·쓰기로 바꾸는 것도
 *   ({@link SQLReadOnlyCheck#hasReadWriteSwitch}) 쓰는 문장과 같은 길로 거절하고, 알림과 실패 글은 찾은 종류마다 거절 글을 적는다.
 *   {@code SET SESSION CHARACTERISTICS AS TRANSACTION READ WRITE}, {@code SET SESSION TRANSACTION READ WRITE} 같은 시작 쿼리가 드라이버의
 *   읽기 전용을 풀어, 뒤따르는 프로시저 호출이 PostgreSQL·MariaDB·MySQL에서 썼다 (앱 변경 317, docs/chromite/swing-sql-exec-safety.md
 *   "읽기·쓰기로 바꾸는 시작 쿼리")
 * - 2026-12-15 문장이 트랜잭션을 끝냈는지는 보낸 텍스트를 문장으로 나눠 한곳에서 읽는다({@link #readEndedTransaction},
 *   {@code SQLTransactionEnds}). 물어볼 수 없고 드라이버가 다음 트랜잭션을 시작하지 않는 DB(Altibase 등)에서는 COMMIT·ROLLBACK 하나뿐인
 *   텍스트가 수동 커밋에서 성공했을 때만 끝을 기록한다: Agent 문장은 바로, 문장 계층은 쿼리 창이 뒤이어 알리면 전처럼 그때, 알리지 않으면
 *   그 세션의 다음 문장이나 닫기에서({@link #abortedEndMarkExpired}). 그 사이 다른 세션의 문장이 돌면 기록하지 않는다. 전에는 Agent의
 *   COMMIT·ROLLBACK과 스크립트 작업의 COMMIT 뒤에도 기록이 열려 있어 Commit·Roll Back과 닫기 질문이 아무것도 없는 트랜잭션에 작용했고,
 *   SQLite는 주석 뒤의 COMMIT·END를 놓쳐 뒤 문장이 하나씩 커밋됐다. 물어볼 수 있는 DB({@link JDBCTransactionProbe})는 읽지 않는다
 *   (앱 변경 352, docs/chromite/transactions.md "보낸 텍스트 안의 끝")
 * - 2026-12-26 {@link #filterBootstrapQueries}: 연결 유형의 쓰기 허용 시간 밖이면 쓰는 시작 쿼리도 읽기 전용 연결처럼 거절 (작업 722,
 *   docs/chromite/production-protection.md "쓰기 허용 시간")
 * - 2026-12-26 {@link #setAutoCommit}: 쿼리 관리자에는 드라이버가 답한 방식을 기록한다. 전에는 실패한 전환도 바뀐 것으로 기록해, 상태 줄의
 *   트랜잭션 표시와 도구 막대·세션의 커밋 방식이 서로 달랐다 (작업 748, docs/chromite/transactions.md "실패한 전환").
 *   {@link #readEndedTransaction}: 자동 커밋에서 BEGIN으로 연 트랜잭션을 SQLite가 오류로 롤백하면 끝을 기록한다
 */
public class JDBCExecutionContext extends AbstractExecutionContext<JDBCDataSource, JDBCRemoteInstance>
    implements DBCTransactionManager, DBCTransactionProbe, DBPAdaptable {
    public static final String TYPE_MAIN = "Main";
    public static final String TYPE_METADATA = "Metadata";

    protected static final String TASK_TITLE_SET_SCHEMA = "Set active schema"; //$NON-NLS-1$

    private static final Log log = Log.getLog(JDBCExecutionContext.class);

    // Time to wait for txn level/auto-commit detection
    static final int TXN_INFO_READ_TIMEOUT = 5000;
    // Longest wait at the cancel gate, for a driver call and for a cancel. The PostgreSQL driver gives up sending a cancel
    // after 10 s (cancelSignalTimeout); a cancel that hangs longer must not hold the session.
    static final long CANCEL_GATE_TIMEOUT_MS = 10_000;

    private volatile Connection connection;
    // The server's number of the session of this connection (JDBCServerSessionIdReader), read once when it opens
    @Nullable
    private volatile String serverSessionId;
    private volatile Boolean autoCommit;
    private volatile Integer transactionIsolationLevel;
    private transient volatile boolean txnIsolationLevelReadInProgress;
    private final List<DBCTransactionListener> transactionListeners = new CopyOnWriteArrayList<>();

    // The query manager was told this context closed (disconnect(true)): the next connect opens a new server session,
    // which it must track again (handleContextOpen)
    private volatile boolean reopenInQueryManager;
    // The session whose last statement ended an aborted transaction and recorded the rollback
    // (abortedTransactionEndedByStatement); null when no commit of that session may follow it
    @Nullable
    private volatile DBCSession abortedEndSession;
    // The session whose last statement ended the transaction, which was begun again and recorded at the statement's end
    // (transactionEndedAtStatement); null when no transactionEndedByStatement of that session may follow it
    @Nullable
    private volatile DBCSession restoredEndSession;
    // The end of the transaction that a statement of the session certainly made, on a database that can't be asked and
    // whose driver does not begin the next transaction itself, not recorded yet (statementExecuteEnded); null when none
    @Nullable
    private volatile PendingEnd pendingEnd;

    private StatementLock statementLock = NoOpLock.INSTANCE;
    // Statements inside a driver execute call, oldest first, with the session and thread each one runs for. A statement of
    // another session waits in the app until none is left (statementExecuteStarted), so the entries are of one session, apart
    // from a session that runs a call of another session on its own thread.
    // The Chromite Agent's raw JDBC statements are here too, for their tracked span: on a "single connection" connection
    // they share the connection with the query window's statements (app change 308).
    private final Queue<ExecutingStatement> executingStatements = new ConcurrentLinkedQueue<>();
    // Guards the check and the registration of a statement that may start ({@link #statementExecuteStarted}) and the waiting
    // sessions. Never held while taking the cancel gate, and never held during a driver call.
    private final ReentrantLock connectionLock = new ReentrantLock();
    private final Condition connectionFree = connectionLock.newCondition();
    private final List<Waiter> waiters = new ArrayList<>();
    // A cancel goes to the driver only while holding the gate, and a tracked driver call (statement execute, result open, next
    // result or close, transaction control) starts only after passing it: a cancel being sent cannot reach a call that started after the
    // cancel checked its target. Fair, so a call queued behind one cancel starts before a later cancel checks it.
    private final ReentrantLock cancelGate = new ReentrantLock(true);
    // Tracked driver calls in progress on this connection, of any session
    private final AtomicInteger driverCallsInProgress = new AtomicInteger();

    public JDBCExecutionContext(@NotNull JDBCRemoteInstance instance, String purpose) {
        super(instance, purpose);
        if (!instance.getDataSource().getContainer().getDriver().isThreadSafeDriver()) {
            statementLock = new SingleThreadLock();
        }
    }

    public JDBCExecutionContext(@NotNull JDBCRemoteInstance instance, boolean test) {
        super(instance, "Test for " + instance);
    }

    @NotNull
    private Connection getConnection() throws DBCException {
        Connection dbCon = this.connection;
        if (dbCon == null) {
            throw new DBCException("Disconnected");
        }
        return dbCon;
    }

    @Nullable
    public Connection getConnectionOrNull() {
        return this.connection;
    }

    public void connect(DBRProgressMonitor monitor) throws DBCException {
        connect(monitor, null, null, null, true);
    }

    protected void connect(@NotNull DBRProgressMonitor monitor, Boolean autoCommit, @Nullable Integer txnLevel, JDBCExecutionContext initFrom, boolean addContext) throws DBCException {
        if (connection != null && addContext) {
            log.error("Reopening not-closed connection");
            close();
        }
        final JDBCRemoteInstance currentInstance = this.instance;

        DBExecUtils.startContextInitiation(dataSource.getContainer());

        Object exclusiveLock = currentInstance.getExclusiveLock().acquireExclusiveLock();
        try {
            if (this.connection != null) {
                // Opened by another thread while this one waited for the lock: Invalidate/Reconnect and a read that found
                // the session closed (getConnection) reopen the same context. A second connection here replaced the first
                // without closing it, and that session stayed open on the server, also after a disconnect
                return;
            }
            this.connection = dataSource.openConnection(monitor, this, purpose);
            if (this.connection == null) {
                throw new DBCException("Null connection returned");
            }
            monitor.subTask("Set connection defaults");
            // Get defaults from preferences
            if (autoCommit == null) {
                autoCommit = dataSource.getContainer().isDefaultAutoCommit();
            }
            // Get default txn isolation level
            if (txnLevel == null) {
                txnLevel = dataSource.getContainer().getDefaultTransactionsIsolation();
            }

            if (txnLevel != null) {
                try {
                    this.getConnection().setTransactionIsolation(txnLevel);
                    this.transactionIsolationLevel = txnLevel;
                } catch (Throwable e) {
                    log.debug("Can't set transaction isolation level", e); //$NON-NLS-1$
                }
            }

            try {
                connection.setAutoCommit(autoCommit);
                this.autoCommit = autoCommit;
            } catch (Throwable e) {
                log.debug("Can't set auto-commit state: " + e.getMessage()); //$NON-NLS-1$
            }
            {
                // Cache auto-commit
                try {
                    this.autoCommit = connection.getAutoCommit();
                } catch (Throwable e) {
                    log.debug("Can't check auto-commit state", e); //$NON-NLS-1$
                    this.autoCommit = false;
                }
            }
            boolean reportedOpen = reopenInQueryManager;
            if (reportedOpen) {
                // Before the bootstrap, which reports the commit mode to the query manager's record of this context
                QMUtils.getDefaultHandler().handleContextOpen(this, !this.autoCommit);
                reopenInQueryManager = false;
            }

            // On the new session before its bootstrap queries and state, under the instance's exclusive lock
            this.serverSessionId = JDBCServerSessionIdReader.read(dataSource, connection);

            try {
                this.initContextBootstrap(monitor, autoCommit);
            } catch (BootstrapRefusedException e) {
                // Unlike a bootstrap error of the server, the read-only refusal fails the open: swallowed, it reached nobody.
                // Nothing of the bootstrap was sent, so the session closes without a rollback
                Connection refusedConnection = this.connection;
                this.serverSessionId = null;
                this.connection = null;
                dataSource.closeConnection(refusedConnection, purpose, false);
                if (reportedOpen) {
                    // A closed context reopening (after disconnect(true): reading a closed session, moving to another
                    // instance) told the query manager it opened: tell it the close too, and report the open again at
                    // the next connect, or the query manager keeps a session that is not there and misses the next one.
                    // A new context's open (constructor) is ended by its caller: the contexts of JDBCRemoteInstance open
                    // through DBExecUtils.tryOpenContext, which closes them. Invalidate/Reconnect tells the query manager
                    // neither the close nor the open, so its record stays as after any failed Invalidate
                    super.closeContext();
                    reopenInQueryManager = true;
                }
                throw e;
            } catch (DBException e) {
                log.warn("Error while running context bootstrap", e);
            }

            if (addContext) {
                // Add self to context list
                currentInstance.addContext(this);
            }
        } finally {
            DBExecUtils.finishContextInitiation(dataSource.getContainer());
            currentInstance.getExclusiveLock().releaseExclusiveLock(exclusiveLock);
        }

        // Now initialize context state
        // Do it outside of exclusive lock to avoid dead locks
        {
            try {
                // Init (or copy) context state
                this.dataSource.initializeContextState(monitor, this, initFrom);
            } catch (DBException e) {
                log.warn("Error while initializing context state", e);
            }

            try {
                // Commit transaction. We can perform init SQL which potentially may lock some resources
                // Let's free them.
                if (!this.autoCommit) {
                    try (JDBCSession session = openSession(monitor, DBCExecutionPurpose.META, "Start transaction")) {
                        session.enableLogging(false); // Disable logging to avoid smart commit recovery activation
                        if (JDBCTransactionProbe.isAborted(dataSource, session.getOriginal())) {
                            // A bootstrap query failed and aborted the app's own start transaction (no user statement in
                            // it): the commit is refused there, and the database would have rolled it back anyway
                            session.rollback();
                        } else {
                            session.commit();
                        }
                    }
                }
            } catch (Throwable e) {
                log.error("Error ending transaction after context initialize", e);
            }
        }

    }

    /**
     * Outside the write hours of the connection's type the bootstrap queries that write are refused in the same way as below
     * ({@link SQLReadOnlyCheck#isRefusedOutsideWriteHours}); a switch to read-write is not.
     * <p>
     * On a read-only connection the bootstrap queries that change data or objects ({@link SQLReadOnlyCheck#hasWritingStatement})
     * are not sent, as the query window does not send them, and neither are those that switch the session or its
     * transactions to read-write ({@link SQLReadOnlyCheck#hasReadWriteSwitch}): the drivers of PostgreSQL, MySQL and MariaDB
     * make the session read-only on the server, and such a query lifts that for every later statement of the session.
     * "Ignore SQL errors" keeps its meaning: with it they are left out, logged and shown once per connect, and the rest
     * run; without it the open fails with the refusal naming them ({@link #connect}) before any of them is sent. Other
     * session settings and statements the check cannot judge (procedure calls, blocks) are sent as before.
     */
    @NotNull
    @Override
    protected List<String> filterBootstrapQueries(@NotNull List<String> queries, boolean ignoreErrors) throws DBException {
        boolean readOnly = dataSource.getContainer().isConnectionReadOnly();
        String writingRefusal = readOnly ? SQLReadOnlyCheck.getRefusedMessage() : DBPWriteHours.getRefusal(dataSource.getContainer());
        if (queries.isEmpty() || writingRefusal == null) {
            return queries;
        }
        SQLSyntaxManager syntaxManager = SQLReadOnlyCheck.createSyntaxManager(dataSource);
        List<String> sent = new ArrayList<>(queries.size());
        List<String> refused = new ArrayList<>();
        boolean writing = false;
        boolean switching = false;
        for (String query : queries) {
            // One bootstrap query is sent as one text: it may hold several statements
            List<SQLScriptElement> statements = SQLScriptParser.parseScript(dataSource, query);
            if (readOnly ? SQLReadOnlyCheck.hasWritingStatement(dataSource, syntaxManager, statements)
                : SQLReadOnlyCheck.isRefusedOutsideWriteHours(dataSource, syntaxManager, statements)
            ) {
                writing = true;
                refused.add(query);
            } else if (readOnly && SQLReadOnlyCheck.hasReadWriteSwitch(dataSource, syntaxManager, statements)) {
                switching = true;
                refused.add(query);
            } else {
                sent.add(query);
            }
        }
        if (refused.isEmpty()) {
            return queries;
        }
        for (String query : refused) {
            log.warn((readOnly ? "Read-only connection" : "Outside write hours") + ": bootstrap query not run: " + query);
        }
        String message = getBootstrapRefusedMessage(refused, writing ? writingRefusal : null, switching);
        if (!ignoreErrors) {
            throw new BootstrapRefusedException(message);
        }
        // Main and metadata contexts open together, query windows later: one notice for the connection, not one per session
        if (dataSource.bootstrapRefusalShown.compareAndSet(false, true)) {
            DBWorkbench.getPlatformUI().showWarningNotification(dataSource.getContainer().getName(), message);
        }
        return sent;
    }

    // The refusal of each kind found and the refused queries: the queries were written into the connection's settings,
    // maybe long ago, and the refusal alone does not say that they are what failed
    @NotNull
    private static String getBootstrapRefusedMessage(@NotNull List<String> refused, @Nullable String writingRefusal, boolean switching) {
        StringBuilder message = new StringBuilder();
        if (writingRefusal != null) {
            message.append(writingRefusal).append('\n');
        }
        if (switching) {
            message.append(SQLReadOnlyCheck.getReadWriteSwitchRefusedMessage()).append('\n');
        }
        return message.append(NLS.bind(ModelMessages.model_connection_bootstrap_refused, String.join("\n", refused))).toString();
    }

    /**
     * The refusal of bootstrap queries (read-only connection, outside the write hours), naming them. It carries no database
     * error, so execution recovery does not take it for a lost connection and open the session again.
     */
    private static class BootstrapRefusedException extends DBCException {
        BootstrapRefusedException(@NotNull String message) {
            super(message);
        }
    }

    protected void disconnect() {
        disconnect(true);
    }

    protected void disconnect(boolean removeContext) {
        notifyTransactionListeners(DBCTransactionListener::transactionContextClosed);
        transactionListeners.clear();
        // [JDBC] Need sync here because real connection close could take some time
        // while UI may invoke callbacks to operate with connection
        synchronized (this) {
            // If we cannot determine if connection is in autocommit mode, assume that it is not
            if (connection != null && !dataSource.closeConnection(connection, purpose, !isAutoCommit(false))) {
                log.debug("Connection close timeout");
            }
            this.serverSessionId = null;
            this.connection = null;
        }
        if (removeContext) {
            // Notify QM
            super.closeContext();
            reopenInQueryManager = true;
        }
    }

    /**
     * Moves this context's session to another instance of the data source (PostgreSQL: a database is an instance, and a
     * server session belongs to one database). The server session ends, which ends its transaction: callers ask about it
     * first. The context leaves the old instance's context list and joins the new one's, and the query manager tracks the
     * new server session as this context reopened. The new session gets the connection's default commit mode and
     * isolation, as a context opened there does.
     */
    protected void reconnectTo(@NotNull DBRProgressMonitor monitor, @NotNull JDBCRemoteInstance newInstance) throws DBCException {
        closeContext(true);
        setOwnerInstance(newInstance);
        connect(monitor, null, null, null, true);
    }

    @NotNull
    public Connection getConnection(DBRProgressMonitor monitor) throws SQLException {
        Connection result = getConnection(monitor, true);
        if (result == null) {
            throw new SQLException("Null connection returned");
        }
        return result;
    }

    @Nullable
    public Connection getConnection(DBRProgressMonitor monitor, boolean openIfNeeded) throws SQLException {
        if (connection == null && openIfNeeded) {
            try {
                // Reopened as Invalidate/Reconnect reopens it (invalidateContext): with this context's own commit mode,
                // isolation and state. With the connection's defaults a metadata session became manual-commit and kept a
                // transaction open after its first read. A context that never connected has no state of its own yet
                connect(monitor, autoCommit, transactionIsolationLevel, autoCommit == null ? null : this, true);
            } catch (DBCException e) {
                if (e.getCause() instanceof SQLException) {
                    throw (SQLException) e.getCause();
                } else {
                    throw new SQLException(e);
                }
            }
        }
        return connection;
    }

    @NotNull
    @Override
    public JDBCSession openSession(@NotNull DBRProgressMonitor monitor, @NotNull DBCExecutionPurpose purpose, @NotNull String taskTitle) {
        return dataSource.createConnection(monitor, this, purpose, taskTitle);
    }

    @Override
    public void checkContextAlive(DBRProgressMonitor monitor) throws DBException {
        if (!JDBCUtils.isConnectionAlive(getDataSource(), getConnection())) {
            throw new DBCException("Connection is dead");
        }
    }

    @Override
    public boolean isConnected() {
        return connection != null;
    }

    /**
     * Read in {@link #connect} on the new session, before anything else runs on it; Invalidate/Reconnect, reopening a
     * closed session and moving to another instance ({@link #reconnectTo}) connect again and so read the new session's
     * number, a disconnect forgets it.
     */
    @Nullable
    @Override
    public String getServerSessionId() {
        return connection != null ? serverSessionId : null;
    }

    @Override
    public void invalidateContext(@NotNull DBRProgressMonitor monitor, @NotNull DBCInvalidatePhase phase) throws DBException {
        if (phase == DBCInvalidatePhase.BEFORE_INVALIDATE) {
            closeContext(false);
        }

        if (phase == DBCInvalidatePhase.INVALIDATE) {
            // Try to connect again.
            // If connect will fail then context will remain in the list but with null connection.
            // On next invalidate it will try to reopen
            connect(monitor, autoCommit, transactionIsolationLevel, this, false);
        }
    }

    @Override
    public void close() {
        closeContext(true);
        statementLock.close();
    }

    private void closeContext(boolean removeContext) {
        // We remove context before it is actually closed.
        // Because disconnect may (potentially) hang in socket forever
        if (removeContext) {
            // Remove self from context list
            this.instance.removeContext(this);
        }

        disconnect(removeContext);
    }

    //////////////////////////////////////////////////////////////
    // Transaction manager
    //////////////////////////////////////////////////////////////

    @Override
    public DBPTransactionIsolation getTransactionIsolation() throws DBCException {
        if (transactionIsolationLevel == null) {
            if (isAutoCommit()) {
                return JDBCTransactionIsolation.getByCode(Connection.TRANSACTION_NONE);
            }
            if (!txnIsolationLevelReadInProgress) {
                txnIsolationLevelReadInProgress = true;
                new AbstractJob("Get transaction isolation level") {
                    @NotNull
                    @Override
                    protected IStatus run(@NotNull DBRProgressMonitor monitor) {
                        try {
                            DBExecUtils.tryExecuteRecover(monitor, getDataSource(), monitor1 -> {
                                try {
                                    transactionIsolationLevel = getConnection().getTransactionIsolation();
                                } catch (Throwable e) {
                                    transactionIsolationLevel = Connection.TRANSACTION_NONE;
                                    log.error("Error getting transaction isolation level", e);
                                }
                            });
                        } catch (DBException e) {
                            log.debug("Error determining transaction isolation level", e);
                        } finally {
                            txnIsolationLevelReadInProgress = false;
                        }
                        return Status.OK_STATUS;
                    }
                }.schedule();
            }
            if (transactionIsolationLevel == null) {
                return JDBCTransactionIsolation.getByCode(Connection.TRANSACTION_NONE);
                //log.error("Cannot determine transaction isolation level due to connection hanging. Setting to NONE.");
            }
        }
        return JDBCTransactionIsolation.getByCode(transactionIsolationLevel);
    }

    @Override
    public void setTransactionIsolation(@NotNull DBRProgressMonitor monitor, @NotNull DBPTransactionIsolation transactionIsolation)
        throws DBCException {
        if (!(transactionIsolation instanceof JDBCTransactionIsolation jdbcTIL)) {
            throw new DBCException(ModelMessages.model_jdbc_exception_invalid_transaction_isolation_parameter);
        }
        try {
            getConnection().setTransactionIsolation(jdbcTIL.getCode());
            transactionIsolationLevel = jdbcTIL.getCode();
        } catch (SQLException e) {
            throw new JDBCException(e, this);
        } finally {
            QMUtils.getDefaultHandler().handleTransactionIsolation(this, transactionIsolation);
        }

        //QMUtils.getDefaultHandler().handleTransactionIsolation(getConnection(), jdbcTIL);
    }

    @Override
    public boolean isAutoCommit()
        throws DBCException {
        if (autoCommit == null) {
            // Run in task with timeout
            if (!RuntimeUtils.runTask(monitor -> {
                try {
                    DBExecUtils.tryExecuteRecover(monitor, getDataSource(), monitor1 -> {
                        try {
                            autoCommit = getConnection().getAutoCommit();
                            if (!autoCommit) {
                                try {
                                    transactionIsolationLevel = getConnection().getTransactionIsolation();
                                } catch (Throwable e) {
                                    transactionIsolationLevel = Connection.TRANSACTION_NONE;
                                    log.debug("Error getting transaction isolation level: " + e.getMessage());
                                }
                            }
                        } catch (Exception e) {
                            log.error("Error getting auto commit state", e);
                        }
                    });
                } catch (DBException e) {
                    throw new InvocationTargetException(e);
                }
            }, "Get auto commit state", TXN_INFO_READ_TIMEOUT)) {
                throw new DBCException("Can't determine auto-commit state - timeout");
            }
            if (autoCommit == null) {
                log.error("Cannot determine autocommit state due to connection hanging. Setting to manual commit mode.");
                autoCommit = false;
            }
        }
        return autoCommit;
    }

    private boolean isAutoCommit(boolean defaultValue) {
        try {
            return isAutoCommit();
        } catch (DBCException e) {
            log.debug("Unable to determine if connection is in autocommit mode", e);
            return defaultValue;
        }
    }

    @Override
    public void setAutoCommit(@NotNull DBRProgressMonitor monitor, boolean autoCommit)
        throws DBCException {
        if (this.autoCommit != null && this.autoCommit == autoCommit) {
            return;
        }
        monitor.subTask("Set JDBC connection auto-commit " + autoCommit);
        Connection dbCon = getConnection();
        try {
            switchDriverCommitMode(dbCon, autoCommit);
            commitModeSwitched(dbCon, dbCon.getAutoCommit());
        } catch (SQLException e) {
            Boolean driverMode = null;
            try {
                driverMode = dbCon.getAutoCommit();
            } catch (SQLException ex) {
                log.debug("Can't read the commit mode after a failed switch: " + ex.getMessage());
            }
            if (driverMode != null && !driverMode.equals(this.autoCommit)) {
                commitModeSwitched(dbCon, driverMode);
            } else if (autoCommit) {
                // The commit of the switch failed: the database may have rolled the transaction back
                QMUtils.handleTransactionEndFailure(this, true);
            }
            throw new JDBCException(e, this);
        }
    }

    /**
     * Switches the driver's commit mode. A driver that begins each transaction itself ({@link JDBCTransactionRestore},
     * SQLite) takes the new mode before the statement that may fail. So manual commit is refused while a transaction the
     * user began is open, and a failed switch to auto-commit is put back.
     */
    public void switchDriverCommitMode(@NotNull Connection dbCon, boolean autoCommit) throws SQLException {
        JDBCTransactionRestore restore = dataSource.getSQLDialect() instanceof JDBCTransactionRestore r ? r : null;
        driverCallStarted(null);
        try {
            if (restore != null && !autoCommit && dbCon.getAutoCommit() && restore.isTransactionOpen(dataSource, dbCon)) {
                throw new SQLException(ModelMessages.model_jdbc_exception_manual_commit_transaction_open);
            }
            dbCon.setAutoCommit(autoCommit);
        } catch (SQLException e) {
            if (restore != null && autoCommit) {
                restore.keepManualCommit(dataSource, dbCon);
            }
            throw e;
        } finally {
            driverCallEnded();
        }
    }

    // The mode the driver says, for every reader: this context (tool bar), the query manager's record, the listeners
    private void commitModeSwitched(@NotNull Connection dbCon, boolean autoCommit) {
        this.autoCommit = autoCommit;
        if (!autoCommit) {
            try {
                transactionIsolationLevel = dbCon.getTransactionIsolation();
            } catch (Throwable e) {
                transactionIsolationLevel = Connection.TRANSACTION_NONE;
                log.debug("Error getting transaction isolation level: " + e.getMessage());
            }
        } else {
            transactionIsolationLevel = null;
        }
        QMUtils.getDefaultHandler().handleTransactionAutocommit(this, autoCommit);
        notifyTransactionListeners(listener -> listener.autoCommitChanged(autoCommit));
    }

    @Override
    public DBCSavepoint setSavepoint(@NotNull DBRProgressMonitor monitor, String name)
        throws DBCException {
        Savepoint savepoint;
        try {
            Connection dbCon = getConnection();
            driverCallStarted(null);
            try {
                if (name == null) {
                    savepoint = dbCon.setSavepoint();
                } else {
                    savepoint = dbCon.setSavepoint(name);
                }
            } finally {
                driverCallEnded();
            }
        } catch (SQLException e) {
            throw new DBCException(e, this);
        }
        return new JDBCSavepointImpl(this, savepoint);
    }

    @Override
    public boolean supportsSavepoints() {
        return getDataSource().getInfo().supportsSavepoints();
    }

    @Override
    public void releaseSavepoint(@NotNull DBRProgressMonitor monitor, @NotNull DBCSavepoint savepoint)
        throws DBCException {
        try {
            Connection dbCon = getConnection();
            driverCallStarted(null);
            try {
                if (savepoint instanceof JDBCSavepointImpl) {
                    dbCon.releaseSavepoint(((JDBCSavepointImpl) savepoint).getOriginal());
                } else if (savepoint instanceof Savepoint) {
                    dbCon.releaseSavepoint((Savepoint) savepoint);
                } else {
                    throw new SQLFeatureNotSupportedException(ModelMessages.model_jdbc_exception_bad_savepoint_object);
                }
            } finally {
                driverCallEnded();
            }
        } catch (SQLException e) {
            throw new JDBCException(e, this);
        }
    }

    /**
     * Reported only after it succeeded: a failed commit may have left the transaction open, or the database may have
     * rolled it back; {@link QMUtils#handleTransactionEndFailure} asks which. Not sent when the driver knows that an error
     * aborted the transaction ({@link JDBCTransactionProbe#isAborted}): the database would roll it back and report
     * success, so the user would take it for a commit. The transaction then stays as it was, for the user to roll back.
     */
    @Override
    public void commit(@NotNull DBCSession session)
        throws DBCException {
        commit(session, false);
    }

    /**
     * Sends the commit or rollback as {@link #commit} and {@link #rollback} do, so the databases whose drivers accept it see
     * the same calls. A refusal of the driver does not fail it: the statement ended the transaction, and the driver's
     * manual commit is restored ({@link #restoreManualCommit}). It is then recorded as committed or rolled back.
     * Nothing is sent when the statement's end already began the transaction again and recorded the end
     * ({@link #transactionEndedAtStatement}, SQLite): a commit or rollback now would end that new transaction and record a
     * second end. An end that the statement's end kept for the session on another database
     * ({@link #statementExecuteEnded(DBCStatement, String, Throwable)}) is recorded by this commit or rollback, as before.
     */
    @Override
    public void transactionEndedByStatement(@NotNull DBCSession session, boolean commit) throws DBCException {
        if (restoredEndSession == session) {
            restoredEndSession = null;
            if (commit) {
                notifyTransactionListeners(DBCTransactionListener::transactionCommitted);
            } else {
                notifyTransactionListeners(listener -> listener.transactionRolledBack(null));
            }
            return;
        }
        if (commit) {
            commit(session, true);
        } else {
            rollback(session, null, true);
        }
    }

    private void commit(@NotNull DBCSession session, boolean endedByStatement)
        throws DBCException {
        // The commit's own record ends the transaction that a statement ended, as before (transactionEndedByStatement)
        pendingEnd = null;
        if (takeAbortedEndByStatement(session)) {
            // The session's statement just before ended the aborted transaction, recorded as rolled back: nothing is left
            notifyTransactionListeners(listener -> listener.transactionRolledBack(null));
            return;
        }
        try {
            Connection dbCon = getConnection();
            if (JDBCTransactionProbe.isAborted(dataSource, dbCon)) {
                throw JDBCTransactionProbe.abortedCommitError();
            }
            driverCallStarted(null);
            try {
                dbCon.commit();
            } catch (SQLException e) {
                if (!endedByStatement || !restoreManualCommit(dbCon, e)) {
                    throw e;
                }
            } finally {
                driverCallEnded();
            }
        } catch (SQLException e) {
            QMUtils.handleTransactionEndFailure(this, session.isLoggingEnabled());
            throw new JDBCException(e, this);
        }
        if (session.isLoggingEnabled()) {
            QMUtils.getDefaultHandler().handleTransactionCommit(this);
        } else {
            QMUtils.handleUnloggedTransactionEnd(this, true, null);
        }
        notifyTransactionListeners(DBCTransactionListener::transactionCommitted);
    }

    /**
     * A statement of the session (a typed COMMIT or END) ended a transaction that an error had aborted, and recorded it
     * as rolled back ({@code JDBCStatementImpl}). A commit the same session sends next, before any other statement of
     * it (the query window commits after a statement it classifies as COMMIT), has nothing left to end and must not
     * record a second end, as committed. The mark belongs to that session alone: whether such a commit follows depends on
     * the caller (the query window's commit type and classification, a script task never follows), so a mark that no
     * commit takes must not reach a later commit of another session, nor one after the session's next statement, where
     * the driver's "no transaction" may come from a COMMIT that really committed.
     */
    public void abortedTransactionEndedByStatement(@NotNull DBCSession session) {
        this.abortedEndSession = session;
    }

    /**
     * Drops the marks of {@link #abortedTransactionEndedByStatement} and {@link #transactionEndedAtStatement} when the
     * session runs its next statement or closes. An end that a statement of the session made and that no
     * {@link #transactionEndedByStatement} followed ({@link #statementExecuteEnded(DBCStatement, String, Throwable)}) is
     * recorded now, before the next statement's record.
     */
    public void abortedEndMarkExpired(@NotNull DBCSession session) {
        if (abortedEndSession == session) {
            abortedEndSession = null;
        }
        if (restoredEndSession == session) {
            restoredEndSession = null;
        }
        PendingEnd pending = pendingEnd;
        if (pending != null && pending.session() == session) {
            pendingEnd = null;
            recordTransactionEnd(session, session.isLoggingEnabled(), pending.commit());
        }
    }

    // Takes the mark of abortedTransactionEndedByStatement for the committing session: true while the session still has
    // no transaction (work sent past the statement layer, such as the Chromite Agent's on a shared session, may have
    // begun a new one since). A mark of another session stays for that session.
    private boolean takeAbortedEndByStatement(@NotNull DBCSession session) {
        if (abortedEndSession != session) {
            return false;
        }
        abortedEndSession = null;
        Connection dbCon = this.connection;
        if (dbCon == null) {
            return false;
        }
        DBCServerTransaction state = JDBCTransactionProbe.readDriver(dataSource, dbCon);
        return state != null && state.kind() == DBCServerTransaction.Kind.NONE;
    }

    @Override
    public void rollback(@NotNull DBCSession session, DBCSavepoint savepoint)
        throws DBCException {
        rollback(session, savepoint, false);
    }

    private void rollback(@NotNull DBCSession session, @Nullable DBCSavepoint savepoint, boolean endedByStatement)
        throws DBCException {
        if (savepoint == null) {
            // As in commit
            pendingEnd = null;
        }
        try {
            Connection dbCon = getConnection();
            driverCallStarted(null);
            try {
                if (savepoint != null) {
                    if (savepoint instanceof JDBCSavepointImpl) {
                        dbCon.rollback(((JDBCSavepointImpl) savepoint).getOriginal());
                    } else if (savepoint instanceof Savepoint) {
                        dbCon.rollback((Savepoint) savepoint);
                    } else {
                        throw new SQLFeatureNotSupportedException(ModelMessages.model_jdbc_exception_bad_savepoint_object);
                    }
                } else {
                    dbCon.rollback();
                }
            } catch (SQLException e) {
                // A rollback warning is a rollback already (below)
                if (!endedByStatement || JDBCUtils.isRollbackWarning(e) || !restoreManualCommit(dbCon, e)) {
                    throw e;
                }
            } finally {
                driverCallEnded();
            }
        } catch (SQLException e) {
            if (JDBCUtils.isRollbackWarning(e)) {
                log.debug("Rollback warning: " + e.getMessage());
            } else {
                // Not reported as a rollback: the database is asked whether the transaction is still there
                QMUtils.handleTransactionEndFailure(this, session.isLoggingEnabled());
                throw new JDBCException(e, this);
            }
        }
        if (session.isLoggingEnabled()) {
            QMUtils.getDefaultHandler().handleTransactionRollback(this, savepoint);
        } else {
            QMUtils.handleUnloggedTransactionEnd(this, false, savepoint);
        }
        notifyTransactionListeners(listener -> listener.transactionRolledBack(savepoint));
    }

    /**
     * The session's COMMIT or ROLLBACK statement ended the transaction, and the driver then refused its own commit or
     * rollback. SQLite's driver does ("cannot commit - no transaction is active"): its commit and rollback send COMMIT or
     * ROLLBACK and then BEGIN, so after the refusal the BEGIN is never sent. The database then runs the session's next
     * statements in auto-commit, each committed at once while the driver and the app say manual commit, and every later
     * commit or rollback is refused the same way, until the connection is opened again. Switching the driver to
     * auto-commit and back makes it begin a transaction again (JDBC has no other way to ask for it). The switch commits
     * nothing: the statement has just ended the transaction, and the driver has just said there is none. SQLite's driver
     * switches and then gets the same refusal for the COMMIT it sends; only whether it switched counts.
     * On SQLite the statement's end has usually begun the transaction again already ({@link #transactionEndedAtStatement}),
     * so that nothing is sent; this remains for an end that could not begin it, and for a driver that refuses the same way.
     * Called inside the driver call of the commit or rollback.
     *
     * @return true when the driver is in manual commit again after it switched; false leaves the refusal to the caller
     */
    private boolean restoreManualCommit(@NotNull Connection dbCon, @NotNull SQLException refusal) {
        log.debug("The driver refused to end the transaction that a statement ended: " + refusal.getMessage());
        try {
            try {
                dbCon.setAutoCommit(true);
            } catch (SQLException e) {
                log.debug("Switch to auto-commit after a statement ended the transaction: " + e.getMessage());
            }
            if (!dbCon.getAutoCommit()) {
                return false;
            }
            dbCon.setAutoCommit(false);
            return !dbCon.getAutoCommit();
        } catch (SQLException e) {
            log.debug("Can't return the connection to manual commit: " + e.getMessage());
            return false;
        }
    }

    @Override
    public boolean isSupportsTransactions() {
        return instance.getDataSource().getInfo().supportsTransactions();
    }

    @Nullable
    @Override
    public DBCServerTransaction probeTransaction() {
        Connection dbCon = this.connection;
        if (dbCon == null) {
            // Disconnected: the server ended the session and its transaction
            return DBCServerTransaction.NONE;
        }
        return JDBCTransactionProbe.probe(dataSource, dbCon);
    }

    @Override
    public boolean isTransactionAborted() {
        Connection dbCon = this.connection;
        return dbCon != null && JDBCTransactionProbe.isAborted(dataSource, dbCon);
    }

    @NotNull
    @Override
    public DBCDDLTransactionBehavior getDDLTransactionBehavior() {
        try {
            return DBCDDLTransactionBehavior.resolve(this.getConnection().getMetaData());
        } catch (Throwable e) {
            log.debug("Error determining DDL transaction behavior", e);
            return DBCDDLTransactionBehavior.TRANSACTIONAL;
        }
    }

    @Override
    public boolean supportsTransactionListeners() {
        return true;
    }

    @Override
    public void addTransactionListener(@NotNull DBCTransactionListener listener) {
        transactionListeners.add(listener);
    }

    @Override
    public void removeTransactionListener(@NotNull DBCTransactionListener listener) {
        transactionListeners.remove(listener);
    }

    private void notifyTransactionListeners(@NotNull Consumer<DBCTransactionListener> notification) {
        for (DBCTransactionListener listener : transactionListeners) {
            try {
                notification.accept(listener);
            } catch (Throwable e) {
                log.debug("Error notifying transaction listener", e);
            }
        }
    }

    @Override
    public <T> T getAdapter(@NotNull Class<T> adapter) {
        if (adapter == DBCTransactionManager.class) {
            return adapter.cast(this);
        }
        return null;
    }

    @Override
    public String toString() {
        if (CommonUtils.equalObjects(instance.getName(), dataSource.getName())) {
            return super.toString();
        }
        return dataSource.getName() + " - " + instance.getName() + " - " + getContextName();
    }

    public void lockStatementExecution(@NotNull DBCStatement stmt) {
        statementLock.lock(stmt);
    }

    public void unlockStatementExecution(@NotNull DBCStatement stmt) {
        statementLock.unlock(stmt);
    }

    private record ExecutingStatement(@NotNull Object statement, @NotNull DBCSession session, @NotNull Thread thread) {
    }

    private record PendingEnd(@NotNull DBCSession session, boolean commit) {
    }

    // A session that waits in the app for the connection ({@link #awaitConnection}); canceled by cancelWaiting
    private static final class Waiter {
        final DBCSession session;
        boolean canceled;

        Waiter(@NotNull DBCSession session) {
            this.session = session;
        }
    }

    /**
     * Waits until no statement of another session runs on the connection, then counts the statement as executing
     * ({@link #statementExecuteEnded} with the same object ends it). The statement may be a {@link DBCStatement} or a raw JDBC
     * statement of the Chromite Agent.
     * <p>
     * The wait is in the app, not in the driver: a statement that waited for the driver's connection lock could not be
     * canceled (the driver's cancel reaches the statement the connection runs, the other session's one) and ran on the server
     * after its cancel (app change 309). A waiting statement is canceled with {@link #cancelWaiting}; it then never reaches the
     * driver. The check and the registration are one step, so of several waiting statements one goes on and the others wait
     * behind it.
     * <p>
     * This holds on any context two sessions use from different threads, not only on a "single connection" one: the metadata
     * context (navigator loads run as parallel jobs) and a main context that query windows share. For a driver that runs one
     * statement per connection at a time this is the order its connection lock gave; a driver that ran two statements of one
     * connection at once now runs them one after the other (docs/chromite/transactions.md "기다리는 문장의 취소").
     *
     * @throws SQLException the wait was canceled; the statement did not run
     */
    public void statementExecuteStarted(@NotNull Object stmt, @NotNull DBCSession session) throws SQLException {
        connectionLock.lock();
        try {
            awaitOtherSessions(session);
            PendingEnd pending = pendingEnd;
            if (pending != null && pending.session() != session) {
                // Another session's statement runs before the end was recorded, and the record may count it already (a
                // statement is recorded before it waits here): recorded now or later, the end could hide that statement's
                // work, so the record stays open
                pendingEnd = null;
            }
            executingStatements.add(new ExecutingStatement(stmt, session, Thread.currentThread()));
        } finally {
            connectionLock.unlock();
        }
    }

    /**
     * Waits, like {@link #statementExecuteStarted}, until no statement of another session runs on the connection, for a
     * driver call that blocks on the driver's connection lock before any statement executes (Oracle {@code createStatement}
     * and {@code prepareStatement}). Nothing is registered: the statement that follows waits again at its execute.
     *
     * @throws SQLException the wait was canceled
     */
    public void awaitConnection(@NotNull DBCSession session) throws SQLException {
        connectionLock.lock();
        try {
            awaitOtherSessions(session);
        } finally {
            connectionLock.unlock();
        }
    }

    // Called holding connectionLock
    private void awaitOtherSessions(@NotNull DBCSession session) throws SQLException {
        if (!isRunningOtherSession(session)) {
            return;
        }
        Waiter waiter = new Waiter(session);
        waiters.add(waiter);
        try {
            // A thread interrupt does not end the wait (a stale one would drop the statement); a cancel does
            while (!waiter.canceled && isRunningOtherSession(session)) {
                connectionFree.awaitUninterruptibly();
            }
        } finally {
            waiters.remove(waiter);
        }
        if (waiter.canceled) {
            throw new SQLException("Canceled while waiting for the connection, which another session's statement was using; " +
                "the statement did not run");
        }
    }

    // A statement of another session executes, other than one of this thread (a session that runs another session's call
    // inside its own would wait for itself)
    private boolean isRunningOtherSession(@NotNull DBCSession session) {
        Thread current = Thread.currentThread();
        for (ExecutingStatement e : executingStatements) {
            if (e.session() != session && e.thread() != current) {
                return true;
            }
        }
        return false;
    }

    /**
     * Cancels the waits of a session in {@link #statementExecuteStarted} and {@link #awaitConnection}: the waiting calls throw
     * and their statements never reach the driver. Nothing is sent to the driver, so the other session's running statement
     * is not touched.
     *
     * @return whether the session was waiting
     */
    public boolean cancelWaiting(@NotNull DBCSession session) {
        connectionLock.lock();
        try {
            boolean found = false;
            for (Waiter waiter : waiters) {
                if (waiter.session == session) {
                    waiter.canceled = true;
                    found = true;
                }
            }
            if (found) {
                connectionFree.signalAll();
            }
            return found;
        } finally {
            connectionLock.unlock();
        }
    }

    /**
     * A raw JDBC statement of the Chromite Agent ({@link #statementExecuteStarted}) left its driver execute call and its
     * results were read; sessions waiting for the connection check again. If the statement ended the transaction
     * ({@link #readEndedTransaction}), the end is recorded for the statement's session; where the driver begins the next
     * transaction itself ({@link JDBCTransactionRestore}, SQLite), a transaction was begun again first. The agent's
     * statements are not recorded, so there is no statement record that the end must follow.
     *
     * @param query the statement's text, or null when the caller does not know it (then the end, if any, is recorded as
     *              rolled back: it is not known to have committed)
     * @param error the statement's error, or null when it succeeded or is not known
     * @return how the statement ended the transaction, else null
     */
    @Nullable
    public JDBCTransactionRestore.End statementExecuteEnded(
        @NotNull Object stmt,
        @Nullable String query,
        @Nullable Throwable error
    ) {
        DBCSession session = null;
        for (ExecutingStatement e : executingStatements) {
            if (e.statement() == stmt) {
                session = e.session();
                break;
            }
        }
        JDBCTransactionRestore.End end = null;
        if (session != null) {
            end = readEndedTransaction(query, error);
            if (end != null) {
                recordTransactionEnd(session, session.isLoggingEnabled(), end == JDBCTransactionRestore.End.COMMITTED);
            }
        }
        removeExecutingStatement(stmt);
        return end;
    }

    /**
     * A statement of the statement layer left its driver execute call; sessions waiting for the connection check again.
     * Before that, while no other session's statement can run on the connection, a transaction that the statement ended
     * where the driver begins the next one itself ({@link JDBCTransactionRestore}, SQLite) is begun again. The caller
     * records that end after it recorded the statement ({@link #transactionEndedAtStatement}): recorded before it, the
     * statement would count in the new transaction.
     * <p>
     * An end the statement certainly made on another database that can't be asked ({@link #readEndedTransaction}) is kept
     * for the session instead: the query window tells the manager right after such a statement
     * ({@link #transactionEndedByStatement}), which then commits or rolls back as before and records the end. Where no
     * one tells (the SQL script task), the end is recorded when the session runs its next statement or closes
     * ({@link #abortedEndMarkExpired}), after the statement's own record.
     *
     * @return how the statement ended the transaction when it was begun again, else null
     */
    @Nullable
    public JDBCTransactionRestore.End statementExecuteEnded(
        @NotNull DBCStatement stmt,
        @Nullable String query,
        @Nullable Throwable error
    ) {
        JDBCTransactionRestore.End end = readEndedTransaction(query, error);
        if (end != null && !(dataSource.getSQLDialect() instanceof JDBCTransactionRestore)) {
            // Before another session may take the connection (statementExecuteStarted drops it then)
            pendingEnd = new PendingEnd(stmt.getSession(), end == JDBCTransactionRestore.End.COMMITTED);
            end = null;
        }
        removeExecutingStatement(stmt);
        return end;
    }

    /**
     * Records the end of a transaction that the session's statement ended and that its end began again
     * ({@link #statementExecuteEnded(DBCStatement, String, Throwable)}). The query window tells the manager after a
     * COMMIT or ROLLBACK statement that the statement ended the transaction ({@link #transactionEndedByStatement}); that
     * finds the end recorded and sends nothing.
     *
     * @param logged whether the statement is recorded in the query manager
     */
    public void transactionEndedAtStatement(@NotNull DBCSession session, boolean commit, boolean logged) {
        recordTransactionEnd(session, logged, commit);
        restoredEndSession = session;
    }

    private void recordTransactionEnd(@NotNull DBCSession session, boolean logged, boolean commit) {
        if (logged) {
            if (commit) {
                QMUtils.getDefaultHandler().handleTransactionCommit(this);
            } else {
                QMUtils.getDefaultHandler().handleTransactionRollback(this, null);
            }
        } else {
            QMUtils.handleUnloggedTransactionEnd(this, commit, null);
        }
        log.debug("A statement of " + session.getTaskTitle() + " ended the transaction (" + (commit ? "committed" : "rolled back")
            + ")");
    }

    /**
     * Whether a statement that left its driver execute call ended the session's transaction, read from the text the driver
     * was given ({@link SQLTransactionEnds}, the same for every path that sends one). A database that can be asked
     * ({@link JDBCTransactionProbe}) is asked by the record's own rules instead, and is not read here.
     * <ul>
     *     <li>Where the driver begins the next transaction itself ({@link JDBCTransactionRestore}, SQLite), the dialect
     *     checks after every statement that may have ended it, a failed one or one whose text is not known included, and
     *     begins a transaction again: the database tells whether one was there.</li>
     *     <li>Elsewhere nothing is sent, and only an end that is certain counts: a text of one COMMIT or ROLLBACK statement
     *     (as the query window classifies it) that succeeded on a connection in manual commit. A failed statement, a text of
     *     several statements, a procedure call, a savepoint or a word the classification does not read as an end is not
     *     known to have ended the transaction, and the record stays open, which keeps the user asked.</li>
     * </ul>
     */
    @Nullable
    private JDBCTransactionRestore.End readEndedTransaction(@Nullable String query, @Nullable Throwable error) {
        SQLDialect dialect = dataSource.getSQLDialect();
        if (dialect instanceof JDBCTransactionProbe) {
            return null;
        }
        Connection dbCon = this.connection;
        if (dbCon == null) {
            return null;
        }
        try {
            if (dialect instanceof JDBCTransactionRestore restore) {
                SQLTransactionEnds.Reading reading = query == null ? null : SQLTransactionEnds.read(dataSource, query);
                if (reading != null && error == null && !reading.mayEnd()) {
                    return null;
                }
                if (dbCon.getAutoCommit()) {
                    // A transaction the user began (BEGIN): some errors make the database roll it back. A COMMIT or
                    // ROLLBACK that succeeded is read from its text by the record
                    return error != null && QMUtils.getTransactionState(this).isOpen() && !restore.isTransactionOpen(dataSource, dbCon)
                        ? JDBCTransactionRestore.End.ROLLED_BACK : null;
                }
                return restore.restoreTransaction(dataSource, dbCon, reading != null && error == null && reading.onlyCommits());
            }
            if (query == null || error != null) {
                return null;
            }
            Boolean commit = SQLTransactionEnds.read(dataSource, query).certainCommit();
            if (commit == null || dbCon.getAutoCommit()) {
                return null;
            }
            return commit ? JDBCTransactionRestore.End.COMMITTED : JDBCTransactionRestore.End.ROLLED_BACK;
        } catch (Throwable e) {
            log.debug("Can't check whether a statement ended the transaction: " + e.getMessage());
            return null;
        }
    }

    private void removeExecutingStatement(@NotNull Object stmt) {
        connectionLock.lock();
        try {
            executingStatements.removeIf(e -> e.statement() == stmt);
            connectionFree.signalAll();
        } finally {
            connectionLock.unlock();
        }
    }

    /**
     * Whether the connection serves a statement of another session that entered its execute call first. A call of the given
     * session then waits (in {@link #statementExecuteStarted}, or for the driver's connection lock in a call the app does not
     * track), and a cancel sent to the driver now would stop that other
     * statement: Oracle {@code Connection.cancel}, the PostgreSQL backend cancel and MariaDB {@code KILL QUERY} reach whatever the
     * connection runs. Without executing statements (the session's own {@code DatabaseMetaData} call or result reading) this is
     * false, so such a cancel works as before.
     */
    public boolean isServingOtherSession(@NotNull DBCSession session) {
        ExecutingStatement oldest = executingStatements.peek();
        return oldest != null && oldest.session() != session;
    }

    /**
     * A tracked driver call of this context starts: a statement execute, result open, next result or close, or a transaction
     * control call.
     * Waits while a cancel is being sent ({@link #sendCancel}), at most {@link #CANCEL_GATE_TIMEOUT_MS}, then starts anyway.
     * Every call must be followed by {@link #driverCallEnded}.
     *
     * @param atStart runs while the gate is held (the statement marks itself as in its call there)
     */
    public void driverCallStarted(@Nullable Runnable atStart) {
        // An interrupt left on the thread must not skip the wait; it is kept for the caller
        boolean interrupted = Thread.interrupted();
        boolean locked = false;
        try {
            locked = cancelGate.tryLock(CANCEL_GATE_TIMEOUT_MS, TimeUnit.MILLISECONDS);
        } catch (InterruptedException e) {
            interrupted = true;
        }
        try {
            if (!locked) {
                log.debug("A cancel is still being sent; the driver call starts without waiting longer");
            }
            driverCallsInProgress.incrementAndGet();
            if (atStart != null) {
                atStart.run();
            }
        } finally {
            if (locked) {
                cancelGate.unlock();
            }
            if (interrupted) {
                Thread.currentThread().interrupt();
            }
        }
    }

    /**
     * A tracked driver call of this context ended.
     */
    public void driverCallEnded() {
        driverCallsInProgress.decrementAndGet();
    }

    /**
     * Whether a tracked driver call of any session runs on this connection.
     */
    public boolean hasDriverCallsInProgress() {
        return driverCallsInProgress.get() > 0;
    }

    /**
     * Sends a cancel to the driver if its target still holds, and starts no tracked driver call of this context until the
     * driver's cancel returned. A cancel reaches whatever the connection runs when it arrives (MariaDB
     * {@code KILL QUERY} and PostgreSQL {@code cancelQuery} arrive 0.1 s or more later over a second connection, and return
     * once the server took them), so the next call must not start while the cancel is on its way.
     *
     * @param target checked under the gate: the call the cancel was asked for is still in progress
     * @return false if not sent (the target ended, or another cancel held the gate longer than {@link #CANCEL_GATE_TIMEOUT_MS})
     */
    public boolean sendCancel(@NotNull BooleanSupplier target, @NotNull CancelSender sender) throws DBException {
        boolean locked;
        try {
            locked = cancelGate.tryLock(CANCEL_GATE_TIMEOUT_MS, TimeUnit.MILLISECONDS);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            return false;
        }
        if (!locked) {
            return false;
        }
        try {
            if (!target.getAsBoolean()) {
                return false;
            }
            sender.send();
            return true;
        } finally {
            cancelGate.unlock();
        }
    }

    /**
     * The driver's cancel, sent by {@link #sendCancel}.
     */
    @FunctionalInterface
    public interface CancelSender {
        void send() throws DBException;
    }

    ///////////////////////
    /// Statement locks

    private interface StatementLock {
        void lock(@NotNull Object owner);
        void unlock(@NotNull Object owner);
        void close();
    }

    private static class NoOpLock implements StatementLock {
        private static final NoOpLock INSTANCE = new NoOpLock();
        @Override
        public void lock(@NotNull Object owner) {
            // no-op
        }
        @Override
        public void unlock(@NotNull Object owner) {
            // no-op
        }
        @Override
        public void close() {
            // no-op
        }
    }

    // Used for non-thread-safe drivers
    // All statements and their result sets are executed/fetched consequently
    private static class SingleThreadLock implements StatementLock {
        private final ReentrantLock lock = new ReentrantLock(true);
        private final Map<Long, LockInfo> traces = new ConcurrentHashMap<>();
        private volatile boolean closed = false;

        public void lock(@NotNull Object owner) {
            if (closed) {
                throw new IllegalStateException("Lock already closed");
            }

            long identity = getIdentity(owner);

            if (lock.isHeldByCurrentThread() && traces.containsKey(identity)) {
                traces.put(identity, new LockInfo(Thread.currentThread()));
                return;
            }

            try {
                lock.lockInterruptibly();
                if (closed) {
                    lock.unlock();
                    throw new IllegalStateException("Lock was closed while waiting for lock");
                }
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                throw new IllegalStateException(
                    "Thread " + Thread.currentThread().getName() + " was interrupted while waiting for lock", e
                );
            }
            traces.put(identity, new LockInfo(Thread.currentThread()));
        }

        public void unlock(@NotNull Object owner) {
            long identity = getIdentity(owner);

            if (!traces.containsKey(identity)) {
                return;
            }

            if (lock.isHeldByCurrentThread()) {
                traces.remove(identity);
                lock.unlock();
            } else {
                if (traces.containsKey(identity)) {
                    throw new IllegalMonitorStateException(
                        "unlock() called from thread " + Thread.currentThread().getName() +
                            " but owner " + owner + " belongs to another thread"
                    );
                }
            }
        }

        private static long getIdentity(Object owner) {
            return  ((long) System.identityHashCode(owner) << 32)
                | (System.identityHashCode(Thread.currentThread()) & 0xffffffffL);
        }

        public void close() {
            closed = true;
        }

        private static class LockInfo {
            final StackTraceElement[] trace;
            final Thread thread;
            final long timestamp;

            LockInfo(Thread thread) {
                this.thread = thread;
                this.trace = thread.getStackTrace();
                this.timestamp = System.currentTimeMillis();
            }
        }


    }


}
