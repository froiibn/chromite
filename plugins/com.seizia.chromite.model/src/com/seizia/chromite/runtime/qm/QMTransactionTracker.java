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
package com.seizia.chromite.runtime.qm;

import com.seizia.chromite.Log;
import com.seizia.chromite.model.exec.DBCExecutionContext;
import com.seizia.chromite.model.exec.DBCExecutionPurpose;
import com.seizia.chromite.model.exec.DBCSavepoint;
import com.seizia.chromite.model.exec.DBCServerTransaction;
import com.seizia.chromite.model.exec.DBCSession;
import com.seizia.chromite.model.exec.DBCStatement;
import com.seizia.chromite.model.exec.DBCTransactionProbe;
import com.seizia.chromite.model.qm.QMUtils;
import com.seizia.chromite.model.qm.meta.QMMConnectionInfo;
import com.seizia.chromite.model.qm.meta.QMMStatementExecuteInfo;
import com.seizia.chromite.model.qm.meta.QMMTransactionSavepointInfo;
import com.seizia.chromite.model.runtime.AbstractJob;
import com.seizia.chromite.model.runtime.DBRProgressMonitor;
import com.seizia.chromite.model.sql.SQLImplicitCommit;
import com.seizia.chromite.runtime.jobs.IdleTransactionMonitor;
import org.eclipse.core.runtime.IStatus;
import org.eclipse.core.runtime.Status;
import org.jkiss.code.NotNull;
import org.jkiss.code.Nullable;

import java.util.Collections;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.function.Consumer;

/**
 * Keeps, per execution context, what the database last said about the session's transaction
 * ({@link DBCTransactionProbe}), and asks again after the user's work.
 *
 * 설계(docs/chromite/idle-transactions.md "트랜잭션 상태"): 사용자 원칙 "실제로 쥐고 있을 때만 하라"(2026-11-08).
 * <ul>
 *     <li>언제 묻나: 사용자 문장(메타데이터 읽기·내부 작업이 아닌 문장, {@code QMUtils}와 같은 기준)이 실행된 문맥은 "다시 물을 것"으로
 *     표시하고, 사용자 문장을 실행한 세션이 모두 닫힐 때 묻는다. SQL 실행 작업, 결과 더 읽기, 표 저장이 모두 세션을 열고 닫으므로 작업 하나가
 *     끝날 때 한 번이고, 스크립트의 문장 사이나 그 안에서 열고 닫는 내부 세션 뒤에는 묻지 않는다. 그 스레드는 실행 작업 스레드다(EDT가 아님,
 *     주기적으로 묻지 않음). 모든 세션을 세지 않는 것은 기록을 끈 세션은 닫힐 때 알려지지 않기 때문이다.</li>
 *     <li>내부 세션(메타데이터 읽기·내부 작업, 2026-12-07 앱 변경 294): 수동 커밋 문맥에서 문장을 실행한 내부 세션이 모두 닫힐 때도 묻는다.
 *     실행 계획, 필터 값 목록, 매개변수 값 목록, 새 연결 없이 내보내기, 단일 연결의 메타데이터 읽기가 창 세션에 트랜잭션(pgjdbc BEGIN, InnoDB
 *     읽기 뷰, 메타데이터 잠금, Oracle PLAN_TABLE)을 남기는데, 기능마다 고치지 않고 여기서 한 번에 묻는다(어느 기능이든 같은 원인). 사용자
 *     작업이 진행 중이면 그 끝에 묻고, 이미 열린 트랜잭션을 알고 있으면 묻지 않는다(읽기는 열린 트랜잭션을 닫지 않음). 그래서 왕복은 트랜잭션이
 *     없다고 알 때 내부 세션마다 한 번이다. 자동 커밋 문맥의 내부 문장은 보지 않는다(문장과 함께 끝남). 내부 문장도 "다시 물을 것"으로 표시해
 *     묻는 중인 답을 현재가 아니게 하고, 시작 시각이 없으면 정한다. 문장 수·쿼리 관리자·트랜잭션 로그는 그대로 사용자 문장만 센다.</li>
 *     <li>커밋·롤백·커밋 방식 변경 뒤에도 묻는다. 세션 밖에서 일어나면(열린 세션이 없으면) 작은 작업으로 묻는다. 커밋·롤백 직후에는 묻기 전에
 *     "트랜잭션 없음"으로 둔다: 다른 기능(스마트 커밋)이 커밋 직후 상태를 읽기 때문이다. 중첩 BEGIN TRAN처럼 커밋 뒤에도 남는 트랜잭션은
 *     곧 이어 묻는 답이 고친다. 세이브포인트까지의 롤백은 예외로 "다시 물을 것"만 표시한다: 그 롤백은 세이브포인트를 잡은 작업 안에서
 *     일어나고 그 작업이 같은 연결을 계속 쓰므로, 곁에서 묻는 작업이 연결을 함께 쓰게 된다. 기록을 끈 세션(데이터 적재)의 커밋·롤백도
 *     같은 이유로 "트랜잭션 없음"과 "다시 물을 것"만 둔다: 그 세션은 문장을 알리지 않아 언제 끝나는지 알 수 없다. 그 "없음"은 묻지 않고
 *     정한 답이라 적재가 도는 동안(중간 커밋 뒤 넣은 행이 있어도) 그대로이고, 다음 사용자 작업·수동 커밋 문맥의 내부 세션이 끝나거나 기록되는
 *     커밋·롤백·커밋 방식 변경, {@code refreshTransactionState}가 있을 때 묻는다. 닫기·끊기·종료 질문은 읽기만 한다. 그 세션의 커밋·롤백이
 *     실패하면 실패한 호출의 스레드가 곧바로 묻는다({@code QMUtils.handleTransactionEndFailure}): 곁에서 도는 작업이 아니고, 정한 "없음"이
 *     남은 행을 가리지 않게 한다. 기록을 켠 세션의 실패한 커밋·롤백도 같다(커밋·롤백은 성공한 뒤에만 알려지므로 실패는 "없음"을 두지
 *     않는다).</li>
 *     <li>시작 시각({@link Snapshot#since()}): 트랜잭션이 없다고 확인된 뒤 처음 실행된 사용자 문장의 시작 시각. 서버의 트랜잭션은 그 문장에서
 *     시작했다(쥔 것이 없던 SELECT라도). 쥔 것이 생긴 뒤에도 같은 값을 써서 커밋·롤백 메뉴와 알림이 같은 트랜잭션을 가리킨다.</li>
 *     <li>답이 늦게 오면: 묻는 동안 새 작업이 시작되었으면 답은 저장하되 "다시 물을 것"을 지우지 않고, "없음"이라는 답이어도 시작 시각을
 *     지우지 않는다. 그 답은 새 작업의 문장보다 앞선 것일 수 있고, 지우면 그 문장이 트랜잭션의 문장으로 세어지지 않아 작업 끝의 답이
 *     조회만 한 트랜잭션을 "문장 0개의 열린 트랜잭션"으로 보이게 한다(저장하고 커밋 뒤 다시 읽기, MariaDB에서 확인, 앱 변경 292).</li>
 *     <li>질의는 문맥의 JDBC 연결에 직접 보내므로 쿼리 관리자에 기록되지 않고 이 처리기를 다시 부르지 않는다.</li>
 *     <li>조회만 한 트랜잭션 자동으로 끝내기(2026-11-09, 앱 변경 #31): 사용자 작업 뒤에 물은 답이 그 사이 새 작업 없이 그대로이면
 *     {@code IdleTransactionMonitor.endReadOnlyAfterWork}가 연결 종류의 설정을 보고 같은 스레드에서 끝낸다. 문장이 끝난 바로 그 자리라서
 *     다른 작업이 끼어들 틈이 가장 작고, 별도 작업으로 미루면 끝나 가는 실행 작업 자신 때문에 늘 "실행 중"으로 보이기 때문이다. 끝낸 시각은
 *     다음 사용자 문장까지 남겨 상태 줄이 짧게 알린다({@link Snapshot#readOnlyEnded()}).</li>
 *     <li>기록을 끈 세션의 작업({@link #handleUnloggedWork}, 앱 변경 314): "단일 연결 사용" 연결에서 Chromite Agent는 쿼리 창과 같은
 *     세션에서 기록을 끄고 문장을 실행한다. DB에 물을 수 없으면(방언의 질의가 없는 SQLite 등) 상태는 사용자 문장으로 정해지는데 그 문장이
 *     기록에 없어, 수동 커밋 세션에 남은 에이전트의 변경이 "트랜잭션 없음"으로 보이고 닫기·끊기·종료가 묻지 않은 채 잃었다. 그래서 그 작업의
 *     문장 수·변경 문장 수·시각만 따로 둔다({@link Snapshot#unlogged()}). 이벤트·쿼리 관리자 행·트랜잭션 로그 줄은 만들지 않고, 묻지도
 *     "다시 물을 것"으로 표시하지도 않는다(DB에 물을 수 있는 연결은 그 답이 그대로 정한다). 트랜잭션이 끝난 것을 볼 때 지운다: 기록되는
 *     커밋·롤백, 기록을 끈 세션의 커밋·전체 롤백, 커밋 방식 변경, DB의 현재 "없음" 답, 문맥을 다시 열거나 닫을 때.</li>
 *     <li>열린 트랜잭션에 남은 일({@link Snapshot#work()}, {@link QMOpenWork}, 작업 1296): 상태를 읽을 때 거슬러 보는 문장 수에 한도가 있어서,
 *     그보다 앞의 명시적 BEGIN과 변경은 문장이 끝날 때 여기에 남긴다. 트랜잭션이 확실히 끝났을 때만 지운다: 커밋·롤백, 앞을 커밋한 문장, 자동
 *     커밋으로의 전환, DB의 현재 "없음" 답, 문맥을 다시 열거나 닫을 때. 세이브포인트까지의 롤백, 실패한 문장, 답이 없는 질문은 지우지 않는다.</li>
 *     <li>바뀐 것을 알림({@link #addStateListener}, 작업 993): 작업이 끝나 상태가 정해진 때와 세션 밖의 커밋·롤백에서만 알린다. 문장마다나 도는
 *     스크립트 안의 커밋마다 알리지 않는다: 그동안은 다른 창도 트랜잭션을 끝낼 수 없고, 긴 스크립트가 화면을 바쁘게 한다. 알림은 이미 아는
 *     상태를 읽으라는 뜻이고 DB에 묻는 일을 늘리지 않는다.</li>
 * </ul>
 *
 * 변경 이력:
 * - 2026-11-08 최초 작성 (docs/chromite/idle-transactions.md "트랜잭션 상태")
 * - 2026-11-09 다시 묻기({@link #refresh}), 조회만 한 트랜잭션 자동으로 끝내기와 끝낸 시각
 *   (docs/chromite/idle-transactions.md "조회만 한 트랜잭션 끝내기")
 * - 2026-12-07 늦게 온 "없음" 답이 그 사이 시작한 사용자 문장의 시작 시각을 지우지 않음: 커밋 직후 묻는 동안 시작한 저장 뒤 다시 읽기가
 *   세어지지 않던 것(앱 변경 292, docs/chromite/idle-transactions.md "저장하고 커밋 뒤 표의 다시 읽기")
 * - 2026-12-07 세이브포인트까지 롤백한 뒤에는 작업으로 묻지 않고 "다시 물을 것"만 표시: 내보내기 원본 읽기가 사용자 세션의
 *   세이브포인트로 되돌린 뒤 곁에서 돈 질문이 PostgreSQL 트랜잭션을 중단시켰다(앱 변경 291, docs/chromite/transactions.md)
 * - 2026-12-07 수동 커밋 문맥의 내부 세션이 끝날 때도 DB에 물음: 실행 계획·값 목록·내보내기 읽기가 연 트랜잭션이 보이지 않고 닫을 때
 *   묻지 않던 것(앱 변경 294, docs/chromite/idle-transactions.md "앱의 내부 읽기가 연 트랜잭션")
 * - 2026-12-08 기록을 끈 세션의 커밋·롤백({@link #handleUnloggedTransactionEnd}): 보고된 것처럼 "트랜잭션 없음"으로 두되 작업으로 묻지
 *   않음. 데이터 적재가 사용자의 답대로 트랜잭션을 끝낸 뒤에도 앞서 받은 "쥠" 답이 남아 열린 트랜잭션으로 보였다 (앱 변경 306,
 *   docs/chromite/transactions.md "기록과 서버가 다를 때")
 * - 2026-12-08 위 "없음"이 묻지 않고 정한 답이며 무엇이 실제로 다시 묻는지 주석을 바로잡음(전에는 "다음 작업이나 질문이 묻는다"였으나
 *   닫기·끊기·종료 질문은 묻지 않고 읽기만 함)
 * - 2026-12-08 기록을 끈 세션의 커밋·롤백이 실패하면 그 스레드에서 {@link #refresh}로 묻는다(QMUtils): 적재 끝의 롤백이 실패하고 연결이
 *   살아 있으면 앞선 커밋 뒤 정한 "없음"이 커밋하지 않은 행을 가렸다
 * - 2026-12-08 주석만: 실패한 커밋·롤백은 기록을 켠 세션도 그 스레드에서 묻는다({@code QMUtils.handleTransactionEndFailure}, 앱 변경 287)
 * - 2026-12-10 기록을 끈 세션의 작업({@link #handleUnloggedWork}, {@link Snapshot#unlogged()}): 방언의 질의가 없는 DB의 "단일 연결 사용"
 *   연결에서 에이전트가 남긴 변경이 보이지 않고 끊기·종료가 묻지 않던 것 (앱 변경 314, docs/chromite/transactions.md
 *   "에이전트의 공유 세션 작업과 기록")
 * - 2026-12-28 상태가 바뀌면 알림({@link #addStateListener}): 같은 세션의 다른 창이나 에이전트가 남긴 변경이 1초까지 보이지 않아 그동안
 *   Commit·Roll Back이 꺼져 있던 것 (작업 993, docs/chromite/transactions.md "다른 곳의 작업이 곧바로 보임")
 * - 2026-12-29 {@link #handleStatementExecuteEnd}: COMMIT이 아닌데 앞의 트랜잭션을 확실히 커밋한 문장 뒤에는 그 전의 답과 시작 시각을 버림.
 *   서버에는 작업이 끝날 때 전과 같이 한 번만 묻는다 (작업 1165, docs/chromite/idle-transactions.md "커밋하는 다른 문장")
 * - 2026-12-29 {@link QMOpenWork}: 문장이 1,000개를 넘으면 그 앞의 BEGIN과 변경이 잊혀, DB에 물을 수 없는 연결의 열린 트랜잭션이 "없음"으로
 *   보이고 창 닫기·끊기·종료가 묻지 않던 것. 자동 커밋으로 바꾸면 시작 시각도 지움: 그 전환이 커밋한 BEGIN이 열린 것으로 남았다
 *   (작업 1296, docs/chromite/idle-transactions.md "문장이 1,000개를 넘을 때")
 */
public class QMTransactionTracker extends DefaultExecutionHandler {

    private static final Log log = Log.getLog(QMTransactionTracker.class);

    /**
     * What is known about the transaction of one context.
     *
     * @param server  the database's last answer; null when it has none (no probe for this database, or not asked yet)
     * @param pending user work, an internal statement in manual-commit mode, a commit, a rollback or a commit mode change
     *                happened after the last answer
     * @param since   start time of the first user statement (or internal statement in manual-commit mode) since the
     *                transaction was last seen ended, 0 when none
     * @param readOnlyEnded when a read-only transaction was ended automatically after the user's work, 0 when not since
     *                      the last user statement
     * @param unlogged what sessions with logging off ran since the transaction was last seen ended ({@link #handleUnloggedWork}),
     *                 null when nothing
     * @param work     what the recorded statements left since the transaction was last seen ended, however many ran; null
     *                 when nothing
     * @param lastWork when the last statement that this tracker saw started or its session closed, 0 when none ran
     */
    public record Snapshot(@Nullable DBCServerTransaction server, boolean pending, long since, long readOnlyEnded,
        @Nullable UnloggedWork unlogged, @Nullable QMOpenWork work, long lastWork) {
    }

    /**
     * Statements that sessions with logging off ran in a context in manual-commit mode, since its transaction was last
     * seen ended.
     *
     * @param statements statements run
     * @param changes    those of them that may have changed data or failed (the record's "transactional" statements)
     * @param start      when the first of them started
     * @param last       when the last of them ended
     */
    public record UnloggedWork(int statements, int changes, long start, long last) {
    }

    private static final class Tracked {
        // Open sessions that ran user statements. Not a count of all sessions: a session whose logging is turned off
        // is not reported when it closes.
        final Set<DBCSession> workingSessions = Collections.newSetFromMap(new IdentityHashMap<>());
        // Open internal (metadata, utility) sessions that ran statements in manual-commit mode
        final Set<DBCSession> internalSessions = Collections.newSetFromMap(new IdentityHashMap<>());
        boolean pending;
        long generation;
        @Nullable
        DBCServerTransaction server;
        long since;
        long readOnlyEnded;
        @Nullable
        UnloggedWork unlogged;
        @Nullable
        QMOpenWork work;
        long lastWork;
        boolean manualCommit;

        // The transaction is known to have ended
        void ended() {
            since = 0;
            unlogged = null;
            work = null;
        }

        void setManualCommit(boolean manualCommit) {
            if (this.manualCommit == manualCommit) {
                return;
            }
            this.manualCommit = manualCommit;
            if (manualCommit) {
                if (work != null && !work.begunInAutoCommit()) {
                    // Each statement was committed with itself
                    work = null;
                }
            } else {
                // The switch commits
                work = null;
                if (server == null) {
                    // Else the answer to the question that follows ends it
                    since = 0;
                }
            }
        }
    }

    // Guarded by itself
    private final Map<DBCExecutionContext, Tracked> contexts = new IdentityHashMap<>();
    private final List<Consumer<DBCExecutionContext>> stateListeners = new CopyOnWriteArrayList<>();

    @NotNull
    @Override
    public String getHandlerName() {
        return "Transaction state tracker";
    }

    @Nullable
    public Snapshot get(@NotNull DBCExecutionContext context) {
        synchronized (contexts) {
            Tracked tracked = contexts.get(context);
            return tracked == null ? null : new Snapshot(tracked.server, tracked.pending, tracked.since, tracked.readOnlyEnded,
                tracked.unlogged, tracked.work, tracked.lastWork);
        }
    }

    /**
     * Adds a listener told the context whose transaction state may have changed: when work in it ended (the user's, or the
     * app's own read, during which the state says that a statement runs) and the database answered or was not asked, and at
     * a commit, rollback or commit mode change outside the user's work. Not for each statement. Called on the thread that
     * did the work, without this tracker's lock; the listener must return at once and read the state later
     * ({@link QMUtils#getTransactionState}).
     */
    public void addStateListener(@NotNull Consumer<DBCExecutionContext> listener) {
        stateListeners.add(listener);
    }

    public void removeStateListener(@NotNull Consumer<DBCExecutionContext> listener) {
        stateListeners.remove(listener);
    }

    // Never while holding the lock of contexts
    private void stateChanged(@NotNull DBCExecutionContext context) {
        for (Consumer<DBCExecutionContext> listener : stateListeners) {
            try {
                listener.accept(context);
            } catch (Throwable e) {
                // The statement or commit that changed the state succeeded
                log.error("Error in a transaction state listener", e); //$NON-NLS-1$
            }
        }
    }

    @Override
    public void handleContextOpen(@NotNull DBCExecutionContext context, boolean transactional) {
        // A new or reopened server session has no transaction
        Tracked tracked = new Tracked();
        tracked.manualCommit = transactional;
        synchronized (contexts) {
            contexts.put(context, tracked);
        }
    }

    @Override
    public void handleContextUpdate(@NotNull DBCExecutionContext context, boolean transactional) {
        synchronized (contexts) {
            tracked(context).setManualCommit(transactional);
        }
    }

    @Override
    public void handleContextClose(@NotNull DBCExecutionContext context) {
        synchronized (contexts) {
            contexts.remove(context);
        }
    }

    @Override
    public void handleSessionClose(@NotNull DBCSession session) {
        DBCExecutionContext context = session.getExecutionContext();
        long generation;
        boolean ask;
        synchronized (contexts) {
            Tracked tracked = contexts.get(context);
            if (tracked == null) {
                return;
            }
            if (tracked.workingSessions.remove(session)) {
                tracked.lastWork = System.currentTimeMillis();
                ask = tracked.pending;
            } else if (tracked.internalSessions.remove(session)) {
                // A transaction already seen open stays open after a read
                ask = tracked.internalSessions.isEmpty() && tracked.pending && !isKnownOpen(tracked.server);
            } else {
                ask = false;
            }
            if (!tracked.workingSessions.isEmpty()) {
                // The user's work asks and tells at its own end
                return;
            }
            generation = tracked.generation;
        }
        if (!ask) {
            // Nothing to ask, but the session's statement no longer runs: a transaction can't be ended while one does, and
            // a listener that read the state during an app's own read would not look again
            stateChanged(context);
            return;
        }
        if (probe(context, generation) && IdleTransactionMonitor.endReadOnlyAfterWork(context)) {
            synchronized (contexts) {
                Tracked tracked = contexts.get(context);
                if (tracked != null) {
                    tracked.readOnlyEnded = System.currentTimeMillis();
                }
            }
            stateChanged(context);
        }
    }

    /**
     * Asks the database about the context's transaction now, on the calling thread (not the UI thread).
     */
    public void refresh(@NotNull DBCExecutionContext context) {
        long generation;
        synchronized (contexts) {
            Tracked tracked = contexts.get(context);
            if (tracked == null) {
                return;
            }
            generation = tracked.generation;
        }
        probe(context, generation);
    }

    @Override
    public void handleStatementExecuteBegin(@NotNull DBCStatement statement) {
        DBCSession session = statement.getSession();
        boolean internal = isInternal(session);
        DBCExecutionContext context = session.getExecutionContext();
        // The query manager recorded the execution just before this handler (it was registered first)
        QMMConnectionInfo connectionInfo = QMUtils.getCurrentConnection(context);
        if (internal && (connectionInfo == null || !connectionInfo.isTransactional())) {
            // In auto-commit mode an internal statement ends with itself
            return;
        }
        QMMStatementExecuteInfo exec = connectionInfo == null ? null : connectionInfo.getExecutionStack();
        long start = exec != null ? exec.getOpenTime() : System.currentTimeMillis();
        synchronized (contexts) {
            Tracked tracked = tracked(context);
            if (internal) {
                tracked.internalSessions.add(session);
            } else {
                tracked.workingSessions.add(session);
                tracked.lastWork = start;
                tracked.readOnlyEnded = 0;
            }
            // Also for an internal statement: an answer being asked now predates it (the race of app change 292)
            markPending(tracked);
            if (tracked.since == 0) {
                tracked.since = start;
            }
        }
    }

    /**
     * Keeps what the statement left in the transaction ({@link QMOpenWork}).
     * <p>
     * After a statement that certainly committed what was open before it ({@link SQLImplicitCommit}) the last answer and the
     * start time are those of the ended transaction. Assumed "none" as after a commit in a script; the question at the end
     * of the work, already due since the statement began, replaces it.
     */
    @Override
    public void handleStatementExecuteEnd(@NotNull DBCStatement statement, long rows, @Nullable Throwable error) {
        DBCExecutionContext context = statement.getSession().getExecutionContext();
        // The query manager closed the execution just before this handler (it was registered first)
        QMMConnectionInfo connectionInfo = QMUtils.getCurrentConnection(context);
        QMMStatementExecuteInfo exec = connectionInfo == null ? null : connectionInfo.getExecution(statement);
        if (exec == null) {
            return;
        }
        QMMTransactionSavepointInfo current = connectionInfo.isTransactional() && connectionInfo.getTransaction() != null
            ? connectionInfo.getTransaction().getCurrentSavepoint() : null;
        SQLImplicitCommit implicitCommit = exec.getImplicitCommit();
        synchronized (contexts) {
            Tracked tracked = contexts.get(context);
            if (tracked == null) {
                return;
            }
            if (implicitCommit != SQLImplicitCommit.NONE) {
                tracked.work = null;
                // Else nothing would ask the database after it
                if (tracked.pending) {
                    if (tracked.server != null) {
                        tracked.server = DBCServerTransaction.NONE;
                    }
                    tracked.since = implicitCommit == SQLImplicitCommit.BEGINS ? exec.getOpenTime() : 0;
                    tracked.unlogged = null;
                }
            }
            if (implicitCommit != SQLImplicitCommit.ENDS && tracked.since > 0 && exec.getOpenTime() >= tracked.since) {
                tracked.work = QMOpenWork.add(tracked.work, exec, isInternal(statement.getSession()), current);
            }
        }
    }

    @Override
    public void handleTransactionCommit(@NotNull DBCExecutionContext context) {
        transactionEnded(context);
    }

    @Override
    public void handleTransactionRollback(@NotNull DBCExecutionContext context, @Nullable DBCSavepoint savepoint) {
        if (savepoint == null) {
            transactionEnded(context);
        } else {
            // Inside the work that set the savepoint, which goes on using the connection on its own thread (an export
            // reading or a load inserting in an internal session): a job asking now would run beside it, and the
            // work's RELEASE of its savepoint would drop the PostgreSQL probe's inner one and abort the transaction.
            // The transaction stays open; the next user work or question asks.
            synchronized (contexts) {
                markPending(tracked(context));
            }
        }
    }

    @Override
    public void handleTransactionAutocommit(@NotNull DBCExecutionContext context, boolean autoCommit) {
        // Switching to auto-commit mode commits; in manual-commit mode nothing ran yet
        synchronized (contexts) {
            Tracked tracked = tracked(context);
            tracked.unlogged = null;
            tracked.setManualCommit(!autoCommit);
        }
        changed(context);
    }

    /**
     * Statements that a session with logging off ran in the context in manual-commit mode ({@link QMUtils#handleUnloggedWork}):
     * kept apart from the record ({@link Snapshot#unlogged()}) until the transaction is seen ended, for
     * {@link QMUtils#getTransactionState} when the database cannot be asked. Does not ask and does not mark the answer
     * pending: where the database can be asked its answer decides, as before.
     */
    public void handleUnloggedWork(@NotNull DBCExecutionContext context, int statements, int changes, long start, long last) {
        synchronized (contexts) {
            Tracked tracked = tracked(context);
            UnloggedWork known = tracked.unlogged;
            tracked.unlogged = known == null
                ? new UnloggedWork(statements, changes, start, last)
                : new UnloggedWork(known.statements() + statements, known.changes() + changes, Math.min(known.start(), start),
                    Math.max(known.last(), last));
        }
        stateChanged(context);
    }

    /**
     * A commit or rollback by a session with logging off ({@link QMUtils#handleUnloggedTransactionEnd}), after it
     * succeeded. Ended like a reported one, but never asked in a job: such a session (a data transfer load) goes on
     * using the connection on its own thread without reporting its statements, so this tracker cannot tell when it is
     * done, and a job asking now would run beside it (as after a rollback to a savepoint). So this "none" is assumed,
     * not asked, and {@link QMUtils#getTransactionState} reports it as a server answer. What really asks next: the end
     * of the next user work in the context or of an internal session in manual-commit mode ({@link #handleSessionClose}),
     * a reported commit, rollback or commit mode change ({@code changed}), and the callers of
     * {@link QMUtils#refreshTransactionState} and {@link QMUtils#isNothingToLose}. The questions on close, disconnect,
     * exit and commit mode change only read it. A failed commit or rollback is asked about at once, on its own thread
     * ({@link QMUtils#handleTransactionEndFailure}, through {@link #refresh}): what the session left open shows.
     *
     * @param savepoint the savepoint rolled back to (the transaction stays open); null when the transaction ended
     */
    public void handleUnloggedTransactionEnd(@NotNull DBCExecutionContext context, @Nullable DBCSavepoint savepoint) {
        synchronized (contexts) {
            Tracked tracked = tracked(context);
            if (savepoint == null) {
                if (tracked.server != null) {
                    tracked.server = DBCServerTransaction.NONE;
                }
                tracked.ended();
            }
            markPending(tracked);
        }
        stateChanged(context);
    }

    private void transactionEnded(@NotNull DBCExecutionContext context) {
        synchronized (contexts) {
            Tracked tracked = tracked(context);
            if (tracked.server != null) {
                tracked.server = DBCServerTransaction.NONE;
            }
            tracked.ended();
        }
        changed(context);
    }

    // Asks after the change: at the end of the user's work it happened in (a COMMIT in a script), else now in a job
    private void changed(@NotNull DBCExecutionContext context) {
        long generation;
        synchronized (contexts) {
            Tracked tracked = tracked(context);
            markPending(tracked);
            if (!tracked.workingSessions.isEmpty()) {
                return;
            }
            generation = tracked.generation;
        }
        stateChanged(context);
        new AbstractJob("Check the transaction of " + context.getContextName()) { //$NON-NLS-1$
            {
                setSystem(true);
                setUser(false);
            }

            @NotNull
            @Override
            protected IStatus run(@NotNull DBRProgressMonitor monitor) {
                probe(context, generation);
                return Status.OK_STATUS;
            }
        }.schedule();
    }

    /**
     * @return true when the answer is current: no user work, commit or rollback happened while asking
     */
    private boolean probe(@NotNull DBCExecutionContext context, long generation) {
        DBCServerTransaction answer = null;
        boolean current;
        long asked = System.currentTimeMillis();
        if (context instanceof DBCTransactionProbe probe && context.isConnected()) {
            answer = probe.probeTransaction();
        }
        synchronized (contexts) {
            Tracked tracked = contexts.get(context);
            if (tracked == null) {
                return false;
            }
            current = tracked.generation == generation;
            tracked.server = answer;
            if (answer != null) {
                if (answer.kind() == DBCServerTransaction.Kind.NONE) {
                    // A late "none" may predate a statement that began while asking: keep its start time then
                    if (current) {
                        tracked.ended();
                    }
                } else if (tracked.since == 0 && answer.kind() != DBCServerTransaction.Kind.EMPTY) {
                    // Still open after a commit (nested BEGIN TRAN), or open without a statement of the user seen
                    tracked.since = asked;
                }
            }
            if (current) {
                tracked.pending = false;
            }
        }
        if (log.isDebugEnabled()) {
            log.debug("Transaction of " + context.getDataSource().getContainer().getName() + "::" + context.getContextName()
                + ": " + (answer == null ? "no probe" : answer.kind() + " " + answer.holds() + (answer.readsOnly() ? " reads only" : "")));
        }
        stateChanged(context);
        return current;
    }

    private static boolean isInternal(@NotNull DBCSession session) {
        DBCExecutionPurpose purpose = session.getPurpose();
        return purpose == DBCExecutionPurpose.META || purpose == DBCExecutionPurpose.UTIL;
    }

    private static boolean isKnownOpen(@Nullable DBCServerTransaction server) {
        return server != null && (server.kind() == DBCServerTransaction.Kind.HOLDING || server.kind() == DBCServerTransaction.Kind.UNVERIFIED);
    }

    private static void markPending(@NotNull Tracked tracked) {
        tracked.pending = true;
        tracked.generation++;
    }

    // Contexts opened before the tracker (none in practice) are tracked from their first event
    @NotNull
    private Tracked tracked(@NotNull DBCExecutionContext context) {
        return contexts.computeIfAbsent(context, c -> new Tracked());
    }
}
