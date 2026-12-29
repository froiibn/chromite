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

package com.seizia.chromite.model.qm;

import org.jkiss.code.NotNull;
import org.jkiss.code.Nullable;
import org.jkiss.dbeaver.DBException;
import com.seizia.chromite.Log;
import com.seizia.chromite.model.DBPDataSource;
import com.seizia.chromite.model.DBUtils;
import com.seizia.chromite.model.app.DBPProject;
import com.seizia.chromite.model.app.DBPWorkspace;
import com.seizia.chromite.model.auth.SMAuthSpace;
import com.seizia.chromite.model.auth.SMSession;
import com.seizia.chromite.model.auth.SMSessionContext;
import com.seizia.chromite.model.auth.SMSessionPersistent;
import com.seizia.chromite.model.exec.DBCException;
import com.seizia.chromite.model.exec.DBCExecutionContext;
import com.seizia.chromite.model.exec.DBCExecutionPurpose;
import com.seizia.chromite.model.exec.DBCSavepoint;
import com.seizia.chromite.model.exec.DBCServerTransaction;
import com.seizia.chromite.model.exec.DBCSession;
import com.seizia.chromite.model.exec.DBCTransactionManager;
import com.seizia.chromite.model.preferences.DBPPreferenceStore;
import com.seizia.chromite.model.qm.filters.QMEventCriteria;
import com.seizia.chromite.model.qm.meta.QMMConnectionInfo;
import com.seizia.chromite.model.qm.meta.QMMStatementExecuteInfo;
import com.seizia.chromite.model.qm.meta.QMMTransactionInfo;
import com.seizia.chromite.model.qm.meta.QMMTransactionSavepointInfo;
import com.seizia.chromite.model.runtime.DBRProgressMonitor;
import com.seizia.chromite.model.sql.SQLImplicitCommit;
import com.seizia.chromite.model.runtime.LoggingProgressMonitor;
import com.seizia.chromite.runtime.DBWorkbench;
import com.seizia.chromite.runtime.qm.QMOpenWork;
import com.seizia.chromite.runtime.qm.QMRegistryImpl;
import com.seizia.chromite.runtime.qm.QMTransactionTracker;
import org.jkiss.utils.CommonUtils;

import java.util.ArrayList;
import java.util.Collection;
import java.util.Collections;
import java.util.EnumSet;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Set;
import java.util.function.Consumer;

/**
 * Query Manager utils
 *
 * 변경 이력:
 * - 2026-11-07 {@link #getTransactionState}: 열린 트랜잭션 표시와 유휴 트랜잭션 감시가 쓰도록 마지막 문장 시각과 실행 중 여부를 더함
 *   (docs/chromite/idle-transactions.md)
 * - 2026-11-07 {@link #getLastUseTime}: 유휴 연결 닫기가 연결마다 마지막으로 쓴 시각을 읽음(전역 마우스·키보드 활동 대신)
 *   (docs/chromite/idle-transactions.md "유휴 연결 닫기")
 * - 2026-11-07 {@link #getTransactionStatements}: 트랜잭션 로그가 상태 줄의 문장 수와 같은 문장을 보이도록 같은 기준({@link #isUserStatement})으로 읽음
 *   (docs/chromite/transactions.md)
 * - 2026-11-08 {@link #getRecentTransactionStatements}: 트랜잭션 로그의 "지난 트랜잭션 보이기"(같은 문장 기준)
 *   (docs/chromite/connection-lifecycle.md "트랜잭션 로그의 지난 트랜잭션")
 * - 2026-11-08 {@link #getTransactionState}: 열림을 DB의 답({@link QMTransactionTracker})으로 정하고, 답할 수 없을 때만 문장 분류로.
 *   세는 문장은 트랜잭션이 없다고 확인된 뒤의 것(자동 커밋 모드 포함) (docs/chromite/idle-transactions.md "트랜잭션 상태")
 * - 2026-11-09 조회만 한 트랜잭션({@link QMTransactionState#isReadOnly()}), 끝내기 직전에 다시 묻기({@link #refreshTransactionState}),
 *   자동으로 끝낸 시각({@link #getReadOnlyEndTime}) (docs/chromite/idle-transactions.md "조회만 한 트랜잭션 끝내기")
 * - 2026-12-06 {@link #getTransactionState}: 한 세션에서 여러 문장을 실행하는 작업(SQL 스크립트 작업) 중에는 DB의 답이 그 문장들보다
 *   먼저라서, "쥔 것 없음" 답 뒤에 변경·실패한 문장·잠그는 읽기·명시적 BEGIN이 보이면 문장 분류로 정함. 낡은 "없음" 때문에 실행 복구가
 *   사용자 문장이 든 중단된 트랜잭션을 묻지 않고 롤백하고, 끊긴 연결을 묻지 않고 다시 연결했다 (앱 변경 282,
 *   docs/chromite/transactions.md "실행 중인 작업의 트랜잭션 상태")
 * - 2026-12-07 {@link #isNothingToLose}: 명령이 자기 문장을 실행하기 전 트랜잭션이 잃을 것을 쥐지 않았는지(앱 변경 290의 결과 집합 저장 판단을
 *   옮김). 데이터 내보내기 원본 읽기도 같은 판단으로 자기 트랜잭션인지 정함 (앱 변경 291, docs/chromite/transactions.md
 *   "데이터 전송 원본의 트랜잭션")
 * - 2026-12-07 {@link #getTransactionState}: 사용자 문장 없이 앱의 내부 읽기만 연 트랜잭션은 그 내부 문장으로 "조회만" 여부를 봄. 전에는
 *   사용자 문장 1개 이상이 조건이라 DB가 조회만 했다고 답해도 "열린 트랜잭션 (문장 0개)"였고 자동으로 끝내기가 듣지 않았다. 세는 문장 수는
 *   그대로 사용자 문장만 (앱 변경 294, docs/chromite/idle-transactions.md "앱의 내부 읽기가 연 트랜잭션")
 * - 2026-12-08 {@link #isTransactionActive}: DB가 "열린 트랜잭션 없음"이라고 답했으면(서버 확인 {@code NONE}) 기록의 트랜잭션 문장보다
 *   그 답을 따름. SQL Server에서 서버가 이미 롤백한 뒤 직접 입력한 ROLLBACK이 3903으로 실패하거나, Oracle에서 첫 DML이 실패하면 그
 *   실패한 문장 때문에 자동 커밋 전환과 새 연결 없는 데이터 적재가 열린 트랜잭션이 있다고 물었다 (앱 변경 289,
 *   docs/chromite/transactions.md "기록과 서버가 다를 때")
 * - 2026-12-08 {@link #handleUnloggedTransactionEnd}: 기록을 끈 세션(데이터 적재 등)의 커밋·롤백도 기록과 추적기에 반영(이벤트 없이).
 *   전에는 알려지지 않아, 적재가 사용자의 답대로 트랜잭션을 끝낸 뒤에도 상태 줄·닫기·끊기·자동 커밋 전환이 열린 트랜잭션을 보였다
 *   (앱 변경 306, docs/chromite/transactions.md "기록과 서버가 다를 때")
 * - 2026-12-08 {@link #handleUnloggedTransactionEnd} 주석: 실패한 호출은 묻는 쪽으로 가지 않고 그 전 답을 둔다고 바로잡음
 * - 2026-12-08 {@code handleUnloggedTransactionFailure}: 기록을 끈 세션의 커밋·롤백이 실패하면 그 스레드에서 DB에 한 번 묻는다. 앞선
 *   커밋 뒤 정한 "없음"이 남아, 적재 끝의 롤백이 실패하고 연결이 살아 있을 때 커밋하지 않은 행을 가렸다 (앱 변경 306,
 *   docs/chromite/transactions.md "기록과 서버가 다를 때")
 * - 2026-12-08 {@code handleUnloggedTransactionFailure}를 {@link #handleTransactionEndFailure}로 바꿈: 기록을 켠 세션의 실패한 커밋·롤백도
 *   묻고, DB에 트랜잭션이 없으면 기록을 롤백으로 끝낸다. 전에는 문맥의 커밋이 실패해도 커밋으로 기록되어(PostgreSQL 지연 제약,
 *   Oracle ORA-02091) 쿼리 관리자가 "committed"로 보였다 (앱 변경 287, docs/chromite/transactions.md "기록과 서버가 다를 때")
 * - 2026-12-10 {@link #handleUnloggedWork}: 기록을 끈 세션(공유 세션의 Chromite Agent)이 수동 커밋 문맥에서 실행한 문장을 추적기에 알리고,
 *   DB에 물을 수 없을 때 {@link #getTransactionState}가 사용자 문장처럼 셈(이벤트·쿼리 관리자 행·트랜잭션 로그 줄 없이). 방언의 질의가 없는
 *   SQLite의 "단일 연결 사용" 연결에서 에이전트의 커밋하지 않은 변경이 "트랜잭션 없음"으로 보이고 끊기·종료가 묻지 않아 잃었다
 *   (앱 변경 314, docs/chromite/transactions.md "에이전트의 공유 세션 작업과 기록")
 * - 2026-12-26 {@link #getTransactionControl}: 예약 실행이 글이 스스로 커밋하는지 같은 분류로 봄 (결함 725,
 *   docs/chromite/swing-query-library.md "예약 실행")
 * - 2026-12-26 {@link #getTransactionState}: 수동 커밋에서는 지금 트랜잭션에 기록된 문장만 셈(자동 커밋에서 시작한 명시적 BEGIN은 그 BEGIN부터).
 *   전에는 "없음"을 확인한 뒤의 자동 커밋 문장까지 세어, DB에 물을 수 없는 SQLite에서 이미 커밋된 UPDATE가 열린 트랜잭션으로 보이고 시작
 *   시각이 앞섰다. 실패한 COMMIT은 명시적 트랜잭션을 끝낸 것으로 보지 않음 (작업 745, docs/chromite/idle-transactions.md
 *   "자동 커밋에서 실행한 문장")
 * - 2026-12-26 {@link #isAutoCommitTransactionOpen}: 자동 커밋을 잠시 끄는 기능이 그 전에 묻는 공통 질문. 사용자가 BEGIN으로 연 트랜잭션이
 *   있는데 끄면 드라이버가 그 트랜잭션을 이어받아, 기능의 커밋·롤백·되돌리기가 사용자의 트랜잭션을 끝냈다 (작업 751,
 *   docs/chromite/transactions.md "자동 커밋에서 BEGIN으로 연 트랜잭션과 기능")
 * - 2026-12-27 {@link #isNothingToLose}: "조회만 한 트랜잭션"과 "쥔 것이 없는 트랜잭션"을 모두 앱의 것으로 보아, 앱이 자기 읽기 뒤에
 *   사용자의 커서·SET·스냅숏·LISTEN을 롤백했다. 사용자 문장이 든 트랜잭션은 DB의 답이 빠짐없을 때만 앱의 것이다.
 *   {@link QMTransactionState#isReadOnly()}는 열린 커서와 롤백하면 되돌아가는 SET이 있으면 거짓 (작업 769,
 *   docs/chromite/transactions.md "앱이 통째로 롤백해도 되는 트랜잭션")
 * - 2026-12-27 {@link #handleUnansweredCommit}, {@link #isLastCommitUnanswered}: 답이 오지 않은 커밋을 롤백으로 기록하지 않음
 *   (작업 803, docs/chromite/transactions.md "답이 오지 않은 커밋")
 * - 2026-12-27 {@link #isTransactionAnswerPending}: 쿼리 기록이 문장 앞의 답으로 그 문장의 트랜잭션을 정하지 않게 (작업 810,
 *   docs/chromite/swing-sql-editor-plus.md "쿼리 창 밖의 변경")
 * - 2026-12-28 {@link #addTransactionStateListener}: 쿼리 창이 같은 세션의 다른 작업이 바꾼 상태를 곧바로 보이게 (작업 993,
 *   docs/chromite/transactions.md "다른 곳의 작업이 곧바로 보임")
 * - 2026-12-28 {@link #getTransactionState}: 문장의 글을 읽을 때마다 다시 분류하지 않고 문장이 기억한 분류를 씀(작업 1099)
 * - 2026-12-29 COMMIT이 아닌 문장(MySQL·MariaDB의 START TRANSACTION, LOCK TABLES, DDL, Oracle의 DDL)이 이미 커밋한 문장을 열린 트랜잭션의
 *   문장으로 세지 않음. 커밋된 INSERT가 "변경 있음"으로 보였다 (작업 1165, docs/chromite/idle-transactions.md "커밋하는 다른 문장")
 * - 2026-12-29 {@link #getTransactionState}: 문장이 1,000개를 넘으면 그 앞의 BEGIN과 변경을 추적기의 기록({@link QMOpenWork})에서 읽음
 *   (작업 1296, docs/chromite/idle-transactions.md "문장이 1,000개를 넘을 때")
 * - 2026-12-29 {@link #getTransactionState}: 열려 있는 세션의 기록이 없거나 닫혀 있으면 "없음" 대신 추적기의 답을 쓰고, 그것도 없으면
 *   "확인할 수 없음" (작업 1296, docs/chromite/idle-transactions.md "앱의 기록이 없을 때")
 */
public class QMUtils {

    private static final Log log = Log.getLog(QMUtils.class);

    // Statements looked at, at most, for one transaction state (auto-commit mode without a probe has no end to stop at).
    // The counts end there; what the older ones left open is in QMOpenWork
    private static final int MAX_TRANSACTION_STATEMENTS = 1000;

    private static final QMTransactionState NO_TRANSACTION = new QMTransactionState(0, 0, false, 0, 0, false,
        QMTransactionState.Status.NONE, Set.of(), false, false, false);

    private static QMRegistryImpl qmRegistry;
    private static QMExecutionHandler defaultHandler;

    public static void initPlatform(boolean useLogger) {
        QMUtils.qmRegistry = new QMRegistryImpl(useLogger);
    }

    @NotNull
    public static QMExecutionHandler getDefaultHandler() {
        if (defaultHandler == null) {
            defaultHandler = getQueryManager().getDefaultHandler();
        }
        return defaultHandler;
    }

    @NotNull
    private static QMRegistry getQueryManager() {
        if (qmRegistry == null) {
            throw new IllegalStateException("Query manager registry is not initialized");
        }
        return qmRegistry;
    }

    public static void registerHandler(@NotNull QMExecutionHandler handler) {
        getQueryManager().registerHandler(handler);
    }

    public static void unregisterHandler(@NotNull QMExecutionHandler handler) {
        getQueryManager().unregisterHandler(handler);
    }

    public static void registerMetaListener(@NotNull QMMetaListener metaListener) {
        getQueryManager().registerMetaListener(metaListener);
    }

    public static void unregisterMetaListener(@NotNull QMMetaListener metaListener) {
        getQueryManager().unregisterMetaListener(metaListener);
    }

    @Nullable
    public static QMEventBrowser getEventBrowser(boolean currentSessionOnly) {
        if (qmRegistry == null) {
            return null;
        }
        return getQueryManager().getEventBrowser(currentSessionOnly);
    }

    public static boolean isTransactionActive(@Nullable DBCExecutionContext executionContext) {
        return isTransactionActive(executionContext, true);
    }

    /**
     * Whether the query manager's record shows a transaction statement (a change or a failed statement) since the
     * context's last commit or rollback. The record is built from the calls the app made, so it cannot see the server
     * end a transaction by itself (SQL Server XACT_ABORT, a failed typed ROLLBACK, an Oracle DML that failed as the
     * first statement): when the database itself answered that nothing is open ({@link #getTransactionState},
     * server-checked {@link QMTransactionState.Status#NONE}), that answer wins, because it reflects every statement
     * run since (later statements make it pending and override it).
     */
    public static boolean isTransactionActive(@Nullable DBCExecutionContext executionContext, boolean checkQueries) {
        if (executionContext == null || qmRegistry == null) {
            return false;
        } else {
            QMTransactionState state = getTransactionState(executionContext);
            if (state.getStatus() == QMTransactionState.Status.NONE && state.isServerChecked()) {
                return false;
            }
            QMMConnectionInfo sessionInfo = getCurrentConnection(executionContext);
            if (sessionInfo == null || sessionInfo.isClosed()) {
                return state.isOpen();
            }
            if (sessionInfo.isTransactional()) {
                QMMTransactionInfo txnInfo = sessionInfo.getTransaction();
                if (txnInfo != null) {
                    QMMTransactionSavepointInfo sp = txnInfo.getCurrentSavepoint();
                    if (sp != null) {
                        if (checkQueries) {
                            // If transaction was enabled all statements are transactional
                            for (QMMStatementExecuteInfo ei = getOpen(sp.getLastExecute()); ei != null && ei.getSavepoint() == sp; ei = getPreviousOpen(ei)) {
                                if (ei.isTransactional()) {
                                    return true;
                                }
                            }
                        } else {
                            return sp.getLastExecute() != null;
                        }
                    }
                }
            }
        }
        return false;
    }

    @Nullable
    public static QMMConnectionInfo getCurrentConnection(@NotNull DBCExecutionContext executionContext) {
        return getQueryManager().getMetaCollector().getConnectionInfo(executionContext);
    }

    @Nullable
    public static QMMTransactionSavepointInfo getCurrentTransaction(@NotNull DBCExecutionContext executionContext) {
        QMMConnectionInfo sessionInfo = getCurrentConnection(executionContext);
        if (sessionInfo != null && !sessionInfo.isClosed() && sessionInfo.isTransactional()) {
            QMMTransactionInfo txnInfo = sessionInfo.getTransaction();
            if (txnInfo != null) {
                return txnInfo.getCurrentSavepoint();
            }
        }
        return null;
    }

    /**
     * The transaction of the context (see {@link QMTransactionState} for the rule): the database's last answer
     * ({@link QMTransactionTracker}) with the user statements run since the transaction was last seen ended. In
     * manual-commit mode statements that ran in auto-commit mode before it are not among them, unless an explicit begin
     * there is still open: the others ended with themselves. Nor are those that a later statement certainly committed
     * ({@link SQLImplicitCommit}). An answer
     * that nothing is held does not count while user statements that ran after it show a change, a failed statement, a
     * locking read or an explicit begin (a script still running). When the database could not answer, the statements that
     * sessions with logging off ran in manual-commit mode ({@link #handleUnloggedWork}) count with the user's. Of a live
     * session without a record the tracker's last answer decides, and without one the state is
     * {@link QMTransactionState.Status#UNKNOWN} once a statement ran; so it is when the state can't be read. Never throws. Reads
     * only in-memory records, so it is cheap enough for the UI thread.
     */
    @NotNull
    public static QMTransactionState getTransactionState(@Nullable DBCExecutionContext executionContext) {
        if (executionContext == null || qmRegistry == null) {
            return NO_TRANSACTION;
        }
        try {
            QMMConnectionInfo sessionInfo = getCurrentConnection(executionContext);
            if (sessionInfo != null && !sessionInfo.isClosed()) {
                return readTransactionState(executionContext, sessionInfo);
            }
            // Asked after the record: a session being closed loses its record first
            return executionContext.isConnected() ? getUnrecordedTransactionState(executionContext) : NO_TRANSACTION;
        } catch (Throwable e) {
            log.debug("Can't read the transaction state of " + executionContext.getContextName(), e);
            // As if a statement ran: nothing may end the transaction as idle when its times are not known
            return executionContext.isConnected()
                ? new QMTransactionState(0, 0, false, 0, 0, true, QMTransactionState.Status.UNKNOWN, Set.of(), false, false, false)
                : NO_TRANSACTION;
        }
    }

    // The query manager has no record of the live session: its open was not recorded, or it was recorded as closed
    @NotNull
    private static QMTransactionState getUnrecordedTransactionState(@NotNull DBCExecutionContext executionContext) {
        QMTransactionTracker tracker = qmRegistry.getTransactionTracker();
        QMTransactionTracker.Snapshot tracked = tracker == null ? null : tracker.get(executionContext);
        if (tracked == null || tracked.since() == 0 && tracked.unlogged() == null) {
            // Nothing ran since the session opened or its transaction ended
            return NO_TRANSACTION;
        }
        DBCServerTransaction server = tracked.pending() ? null : tracked.server();
        DBCServerTransaction.Kind kind = server == null ? DBCServerTransaction.Kind.FAILED : server.kind();
        QMTransactionState.Status status = switch (kind) {
            case NONE, EMPTY -> QMTransactionState.Status.NONE;
            case HOLDING -> QMTransactionState.Status.OPEN;
            case UNVERIFIED, FAILED -> QMTransactionState.Status.UNKNOWN;
        };
        boolean open = status != QMTransactionState.Status.NONE;
        return new QMTransactionState(0, 0, false, open ? tracked.since() : 0, tracked.lastWork(), tracked.pending(), status,
            status == QMTransactionState.Status.OPEN ? Set.copyOf(server.holds()) : Set.of(),
            kind != DBCServerTransaction.Kind.UNVERIFIED && kind != DBCServerTransaction.Kind.FAILED, false,
            kind == DBCServerTransaction.Kind.NONE);
    }

    @NotNull
    private static QMTransactionState readTransactionState(
        @NotNull DBCExecutionContext executionContext,
        @NotNull QMMConnectionInfo sessionInfo
    ) {
        // The last statement of the context, of any purpose and transaction mode
        QMMStatementExecuteInfo lastExec = sessionInfo.getExecutionStack();
        boolean executing = lastExec != null && !lastExec.isClosed();
        boolean txnMode = sessionInfo.isTransactional();
        QMTransactionTracker tracker = qmRegistry.getTransactionTracker();
        QMTransactionTracker.Snapshot tracked = tracker == null ? null : tracker.get(executionContext);
        long since = tracked == null ? 0 : tracked.since();

        // Newest first. The statements of the current commit mode: in manual-commit mode those recorded in the current
        // transaction, in auto-commit mode (no transaction is recorded) those since the last manual-commit one. "Since" does
        // not tell them apart: a mode change does not reset it, and only the database's answer does in auto-commit mode.
        QMMTransactionSavepointInfo current = txnMode && sessionInfo.getTransaction() != null
            ? sessionInfo.getTransaction().getCurrentSavepoint() : null;
        StatementCounts ofMode = new StatementCounts();
        // Every statement back to the oldest explicit begin that no COMMIT or ROLLBACK ended. A begin in auto-commit mode
        // also covers the manual-commit statements after it: that mode change does not end the transaction
        StatementCounts walked = new StatementCounts();
        StatementCounts begun = null;
        boolean begunInAutoCommit = false;
        boolean ended = false;
        // The app's own statements (metadata reads, internal work): not counted, only looked at for "reads only"
        StatementCounts internal = new StatementCounts();
        int looked = 0;
        for (QMMStatementExecuteInfo exec = getOpen(lastExec); since > 0 && exec != null && exec.getOpenTime() >= since
            && looked < MAX_TRANSACTION_STATEMENTS; exec = getPreviousOpen(exec), looked++) {
            boolean inMode = exec.getSavepoint() == current;
            if (!inMode && (exec.getSavepoint() != null || ended)) {
                // Another manual-commit transaction, which the commit or the mode change after it ended, or auto-commit
                // statements before a COMMIT or ROLLBACK: nothing older is in this transaction
                break;
            }
            if (!isUserStatement(exec)) {
                if (inMode) {
                    internal.add(exec);
                }
                continue;
            }
            if (inMode) {
                ofMode.add(exec);
            }
            if (!ended) {
                walked.add(exec);
                Boolean control = exec.getTransactionControl();
                if (Boolean.TRUE.equals(control)) {
                    begun = walked.copy();
                    begunInAutoCommit = exec.getSavepoint() == null;
                }
                ended = Boolean.FALSE.equals(control);
            }
        }
        QMOpenWork work = tracked == null || looked < MAX_TRANSACTION_STATEMENTS ? null : tracked.work();
        if (work != null) {
            if (!ended && work.begin() > 0) {
                begun = walked.copy();
                begunInAutoCommit = work.begunInAutoCommit();
            }
            (begunInAutoCommit ? begun : ofMode).addEarlier(work.user());
            internal.addEarlier(work.internal());
        }
        boolean explicit = begun != null;
        StatementCounts counts = begunInAutoCommit ? begun : ofMode;
        DBCServerTransaction server = tracked == null ? null : tracked.server();
        DBCServerTransaction.Kind kind = server == null ? null : server.kind();
        // Statements of sessions with logging off (handleUnloggedWork) count with the user's in manual-commit mode when the
        // database could not answer (no probe, no permission, a failed question): only the record can tell then, and it
        // does not have them. An answer of the database (NONE, HOLDING, EMPTY) decides alone, as before.
        QMTransactionTracker.UnloggedWork unlogged = tracked == null ? null : tracked.unlogged();
        if (unlogged != null && txnMode && (kind == null || kind == DBCServerTransaction.Kind.UNVERIFIED)) {
            counts.add(unlogged);
        }
        if (tracked != null && tracked.pending() && (kind == DBCServerTransaction.Kind.NONE || kind == DBCServerTransaction.Kind.EMPTY)
            && (txnMode ? !counts.holds(explicit).isEmpty() : explicit)) {
            // The database is asked when the user's work ends (QMTransactionTracker), so while a job runs several
            // statements in one session (a script) its last answer is from before them. "Nothing held" does not cover
            // a change, a failed statement, a locking read or an explicit begin seen since: they decide, as when the
            // database cannot be asked. The answer at the end of the work replaces this.
            server = null;
            kind = null;
        }
        // The recorded changes, if any, were committed by something their text does not show (a block, a procedure). They stay
        // counted: the count decides whether a commit is asked about, and asking once too often is the safe side. Not while a
        // script runs: the answer is from before its statements
        boolean noChanges = server != null && server.noChanges() && !tracked.pending();
        // Auto-commit mode that the database could not be asked about: only an explicit begin keeps a transaction
        boolean classifyAutoCommit = !txnMode && kind != DBCServerTransaction.Kind.NONE && kind != DBCServerTransaction.Kind.HOLDING
            && kind != DBCServerTransaction.Kind.EMPTY && kind != DBCServerTransaction.Kind.UNVERIFIED;
        // What the statements show, for when the database cannot tell
        Set<DBCServerTransaction.Hold> seen = counts.holds(explicit);

        QMTransactionState.Status status;
        Set<DBCServerTransaction.Hold> holds = Set.of();
        boolean serverChecked = kind == DBCServerTransaction.Kind.NONE || kind == DBCServerTransaction.Kind.HOLDING
            || kind == DBCServerTransaction.Kind.EMPTY;
        if (kind == DBCServerTransaction.Kind.NONE) {
            status = QMTransactionState.Status.NONE;
        } else if (kind == DBCServerTransaction.Kind.HOLDING) {
            status = QMTransactionState.Status.OPEN;
            holds = EnumSet.noneOf(DBCServerTransaction.Hold.class);
            // The server's own list; a database that only says "there is one" (Oracle) is described by the statements
            if (!noChanges) {
                holds.addAll(server.holds().isEmpty() ? seen : server.holds());
            }
            if (explicit) {
                holds.add(DBCServerTransaction.Hold.EXPLICIT);
            }
        } else if (kind == DBCServerTransaction.Kind.EMPTY) {
            status = explicit ? QMTransactionState.Status.OPEN : QMTransactionState.Status.NONE;
            holds = explicit ? Set.of(DBCServerTransaction.Hold.EXPLICIT) : Set.of();
        } else if (classifyAutoCommit) {
            status = explicit ? QMTransactionState.Status.OPEN : QMTransactionState.Status.NONE;
            holds = explicit ? seen : Set.of();
        } else if (counts.count == 0 && kind != DBCServerTransaction.Kind.UNVERIFIED) {
            // Manual commit without a probe (or a failed question), and nothing ran since the transaction was last seen ended
            status = QMTransactionState.Status.NONE;
        } else if (!seen.isEmpty()) {
            // No probe, no permission or a failed question: the statements tell
            status = QMTransactionState.Status.OPEN;
            holds = seen;
        } else {
            status = QMTransactionState.Status.UNKNOWN;
        }
        // Ending it discards nothing only when both the database and the statements say so (and some were seen). The
        // app's own statements speak only for a transaction that no user statement is in (an internal read opened it).
        StatementCounts judged = counts.count > 0 ? counts : internal;
        // A setting is not in the database's answer (mayHoldMore), and a rollback reverts it, the app's own (the schema
        // the user picked) as well.
        boolean unlistedSetting = server != null && server.mayHoldMore() && counts.settings + internal.settings > 0;
        boolean readOnly = status == QMTransactionState.Status.OPEN && kind == DBCServerTransaction.Kind.HOLDING && server.readsOnly()
            && !server.holds().contains(DBCServerTransaction.Hold.CURSOR) && !unlistedSetting
            && !explicit && judged.count > 0 && judged.updates == 0 && !judged.lockingRead;
        // A rollback the user did not ask for: their statements may have left what no answer lists (a function that set
        // something), and their read locks and snapshot are theirs too. Only a complete answer "holds nothing" covers them.
        boolean usersWork = counts.count > 0 || unlogged != null;
        boolean nothingToLose = kind == DBCServerTransaction.Kind.NONE
            || kind == DBCServerTransaction.Kind.EMPTY && !explicit && (!server.mayHoldMore() || !usersWork && !unlistedSetting)
            || readOnly && !usersWork;
        int execCount = counts.count;
        int updateCount = counts.updates;
        long txnStartTime = counts.start;
        long lastExecTime = counts.last;
        if (status == QMTransactionState.Status.NONE) {
            txnStartTime = 0;
        } else {
            // Open with no statement of the user since it was last seen ended: a nested BEGIN TRAN that survived a commit
            txnStartTime = txnStartTime > 0 ? txnStartTime : since;
            lastExecTime = lastExecTime > 0 ? lastExecTime : since;
        }
        return new QMTransactionState(execCount, updateCount, txnMode, txnStartTime, lastExecTime, executing,
            status, holds.isEmpty() ? Set.of() : Collections.unmodifiableSet(holds), serverChecked, readOnly, nothingToLose);
    }

    /**
     * Adds a listener told the context whose {@link #getTransactionState} may have changed
     * ({@link QMTransactionTracker#addStateListener}). Any thread; it must return at once.
     */
    public static void addTransactionStateListener(@NotNull Consumer<DBCExecutionContext> listener) {
        QMTransactionTracker tracker = qmRegistry == null ? null : qmRegistry.getTransactionTracker();
        if (tracker != null) {
            tracker.addStateListener(listener);
        }
    }

    public static void removeTransactionStateListener(@NotNull Consumer<DBCExecutionContext> listener) {
        QMTransactionTracker tracker = qmRegistry == null ? null : qmRegistry.getTransactionTracker();
        if (tracker != null) {
            tracker.removeStateListener(listener);
        }
    }

    /**
     * Asks the database about the context's transaction now and returns the new state ({@link #getTransactionState}):
     * before an action that relies on what the transaction holds. Runs a server round trip; never call in the UI thread.
     */
    @NotNull
    public static QMTransactionState refreshTransactionState(@NotNull DBCExecutionContext executionContext) {
        QMTransactionTracker tracker = qmRegistry == null ? null : qmRegistry.getTransactionTracker();
        if (tracker != null) {
            tracker.refresh(executionContext);
        }
        return getTransactionState(executionContext);
    }

    /**
     * Whether the statement begins a transaction explicitly (true) or ends it, by a commit or a rollback (false); null for
     * others.
     */
    @Nullable
    public static Boolean getTransactionControl(@NotNull String text) {
        return QMStatementClassifier.getTransactionControl(text);
    }

    /**
     * A commit or rollback that a session with logging off ({@link DBCSession#enableLogging}) made: the data
     * transfer load, the rollback of an invalidated connection, the commit after a context opens. Updates the query
     * manager's record of the context and tells the transaction tracker, without an event and without the other
     * handlers: logging off stays off for what the user sees (no Query Manager row, no transaction log line) and for
     * the handlers that act on a commit (smart commit's return to auto-commit). Call only after the call succeeded;
     * a failed one asks the database ({@link #handleTransactionEndFailure}).
     *
     * @param savepoint the savepoint rolled back to; null for a commit or a rollback of the whole transaction
     */
    public static void handleUnloggedTransactionEnd(@NotNull DBCExecutionContext executionContext, boolean commit,
        @Nullable DBCSavepoint savepoint) {
        if (qmRegistry == null) {
            return;
        }
        QMMConnectionInfo sessionInfo = getCurrentConnection(executionContext);
        if (sessionInfo != null) {
            if (commit) {
                sessionInfo.commit();
            } else {
                sessionInfo.rollback(savepoint);
            }
        }
        QMTransactionTracker tracker = qmRegistry.getTransactionTracker();
        if (tracker != null) {
            tracker.handleUnloggedTransactionEnd(executionContext, commit ? null : savepoint);
        }
    }

    /**
     * Statements that a session with logging off ran in the context in manual-commit mode, where they stay in the
     * transaction: the Chromite Agent on a "single connection" connection, whose calls run in the query windows' session.
     * Tells the transaction tracker only, without an event, a Query Manager row or a transaction log line, so the
     * transaction state ({@link #getTransactionState}) counts them like the user's statements when the database cannot be
     * asked about the transaction; without them a change left there showed no open transaction and closing, disconnecting
     * and exiting did not ask. Kept until the transaction is seen ended (a commit, a rollback, a commit mode change, the
     * database answering that none is open, the context reopened). Call after the statements ran, also when they failed.
     *
     * @param statements statements that reached the driver
     * @param changes    those of them that may have changed data or failed (as the record classifies a statement:
     *                   a data-changing statement, an update count, an error)
     * @param start      when the first of them started
     * @param last       when the last of them ended
     */
    public static void handleUnloggedWork(@NotNull DBCExecutionContext executionContext, int statements, int changes,
        long start, long last) {
        QMTransactionTracker tracker = qmRegistry == null ? null : qmRegistry.getTransactionTracker();
        if (tracker != null && statements > 0) {
            tracker.handleUnloggedWork(executionContext, statements, changes, start, last);
        }
    }

    /**
     * A commit or rollback failed, or a commit was not sent because an error had aborted the transaction: asks the
     * database now, on the calling thread, once, and records what it says. Nothing was reported for the call: a commit
     * or rollback is reported only after it succeeded.
     * <ul>
     *     <li>No transaction any more (the database rolled it back: PostgreSQL at a deferred constraint, Oracle
     *     ORA-02091): the record ends it as rolled back (with logging off without an event, as
     *     {@link #handleUnloggedTransactionEnd}).</li>
     *     <li>Still there, or no answer (a lost connection, a database without a probe, a failed question, an answer that
     *     a statement begun meanwhile made stale): the record keeps it open and the tracker keeps the answer. Shown open
     *     when it is gone, the app asks once more about a transaction that holds nothing; shown ended when it is open, the
     *     app would let it end without asking.</li>
     * </ul>
     * The answer before the call may be the "none" assumed after an earlier commit of a session with logging off, which
     * would hide what that session left open (the rows a data load inserted after its last commit, when its final
     * rollback fails). Asked here, not in a job: the failing call's own thread asks after its driver call ended, so
     * nothing runs beside it. Never throws: the caller goes on with the original failure.
     *
     * @param logged whether the session that called it has logging on ({@link DBCSession#isLoggingEnabled})
     */
    public static void handleTransactionEndFailure(@NotNull DBCExecutionContext executionContext, boolean logged) {
        QMTransactionTracker tracker = qmRegistry == null ? null : qmRegistry.getTransactionTracker();
        if (tracker == null) {
            return;
        }
        try {
            tracker.refresh(executionContext);
            QMTransactionTracker.Snapshot answer = tracker.get(executionContext);
            if (answer == null || answer.pending() || answer.server() == null
                || answer.server().kind() != DBCServerTransaction.Kind.NONE) {
                return;
            }
            if (logged) {
                getDefaultHandler().handleTransactionRollback(executionContext, null);
            } else {
                handleUnloggedTransactionEnd(executionContext, false, null);
            }
        } catch (Throwable e) {
            log.debug("Can't ask about the transaction after a failed commit or rollback: " + e.getMessage());
        }
    }

    /**
     * A commit was sent and its answer never came. The record says so instead of a rollback when the transaction ends.
     *
     * @param logged      as in {@link #handleTransactionEndFailure}
     * @param sessionGone the transaction ended with its session, so the record ends it now; else it stays as it is
     */
    public static void handleUnansweredCommit(@NotNull DBCExecutionContext executionContext, boolean logged, boolean sessionGone) {
        if (qmRegistry == null) {
            return;
        }
        QMMConnectionInfo sessionInfo = getCurrentConnection(executionContext);
        if (sessionInfo != null) {
            sessionInfo.commitUnanswered();
        }
        if (!sessionGone) {
            return;
        }
        if (logged) {
            getDefaultHandler().handleTransactionRollback(executionContext, null);
        } else {
            handleUnloggedTransactionEnd(executionContext, false, null);
        }
    }

    /**
     * Whether the last transaction of the context ended with a commit that was not answered, and nothing ran since.
     */
    public static boolean isLastCommitUnanswered(@NotNull DBCExecutionContext executionContext) {
        QMMConnectionInfo sessionInfo = qmRegistry == null ? null : getCurrentConnection(executionContext);
        QMMTransactionInfo transaction = sessionInfo == null ? null : sessionInfo.getTransaction();
        if (transaction == null || transaction.getCurrentSavepoint().getLastExecute() != null) {
            return transaction != null && transaction.isCommitUnanswered();
        }
        return transaction.isCommitUnanswered()
            || transaction.getPrevious() != null && transaction.getPrevious().isCommitUnanswered();
    }

    /**
     * Whether the context's transaction holds nothing the user could lose, before a command runs its own statements in
     * it. Then the transaction the command leaves is its own, and the command may roll it back as a whole:
     * <ul>
     *     <li>the database says there is none;</li>
     *     <li>it holds nothing, and the database's answer lists everything a rollback ends (SQL Server), whoever ran
     *     statements in it;</li>
     *     <li>only the app's own statements ran in it and they only read (a list the explorer loaded), without changing a
     *     setting.</li>
     * </ul>
     * Narrower than {@link QMTransactionState#isReadOnly()}, which is about a transaction the user or their setting ends:
     * with a statement of the user in it, a cursor, a setting, a snapshot or a LISTEN may be lost that the database does
     * not tell about, so the command has to work in a savepoint.
     * The database is asked ({@link #refreshTransactionState}, one probe) only when the state the query manager keeps does
     * not already show an open transaction that is the user's: a transaction with earlier changes costs no round trip.
     * Everything else (no answer, no permission, a failed question, the answer overridden by statements run since) counts
     * as "may hold something". Runs a server round trip; never call in the UI thread.
     */
    public static boolean isNothingToLose(@Nullable DBCExecutionContext executionContext) {
        if (executionContext == null) {
            return false;
        }
        QMTransactionState known = getTransactionState(executionContext);
        if (known.getStatus() == QMTransactionState.Status.OPEN && !known.isNothingToLose()) {
            return false;
        }
        return refreshTransactionState(executionContext).isNothingToLose();
    }

    /**
     * Whether a transaction the user began with a statement (BEGIN, BEGIN TRAN, START TRANSACTION) is open in a session in
     * auto-commit mode. To ask before a command turns auto-commit off for its own work: the drivers take the open
     * transaction over (SQLite's refuses), and the command's commit, rollback or return to auto-commit would end it. Such a
     * command works inside the transaction instead, with a {@link com.seizia.chromite.model.exec.SessionSavepoints savepoint}.
     * The answer is the one the query window shows as its open transaction, after asking the database
     * ({@link #refreshTransactionState}). Runs a server round trip; never call in the UI thread.
     */
    public static boolean isAutoCommitTransactionOpen(@Nullable DBCExecutionContext executionContext) throws DBCException {
        DBCTransactionManager txnManager = executionContext == null ? null : DBUtils.getTransactionManager(executionContext);
        return txnManager != null && txnManager.isSupportsTransactions() && txnManager.isAutoCommit()
            && refreshTransactionState(executionContext).isOpen();
    }

    /**
     * Whether work ran in the context after the database's last answer about its transaction, so that
     * {@link #getTransactionState} still tells the state before that work. Cheap like {@link #getTransactionState}.
     */
    public static boolean isTransactionAnswerPending(@NotNull DBCExecutionContext executionContext) {
        QMTransactionTracker tracker = qmRegistry == null ? null : qmRegistry.getTransactionTracker();
        QMTransactionTracker.Snapshot tracked = tracker == null ? null : tracker.get(executionContext);
        return tracked != null && tracked.pending();
    }

    /**
     * When Chromite last ended a read-only transaction of the context by itself after the user's work (the connection
     * type's setting), or 0 when it did not since the last user statement. In-memory, cheap like {@link #getTransactionState}.
     */
    public static long getReadOnlyEndTime(@Nullable DBCExecutionContext executionContext) {
        QMTransactionTracker tracker = executionContext == null || qmRegistry == null ? null : qmRegistry.getTransactionTracker();
        QMTransactionTracker.Snapshot tracked = tracker == null ? null : tracker.get(executionContext);
        return tracked == null ? 0 : tracked.readOnlyEnded();
    }

    /**
     * The user statements of the context's current transaction, oldest first: the statements that
     * {@link #getTransactionState} counts, for the transaction log. Empty in auto-commit mode and when none ran since
     * the last commit or rollback. Cheap like {@link #getTransactionState}.
     */
    @NotNull
    public static List<QMMStatementExecuteInfo> getTransactionStatements(@Nullable DBCExecutionContext executionContext) {
        List<QMMStatementExecuteInfo> statements = new ArrayList<>();
        QMMTransactionSavepointInfo sp = executionContext == null || qmRegistry == null ? null : getCurrentTransaction(executionContext);
        if (sp != null) {
            for (QMMStatementExecuteInfo exec = getOpen(sp.getLastExecute()); exec != null && exec.getSavepoint() == sp; exec = getPreviousOpen(exec)) {
                if (isUserStatement(exec)) {
                    statements.addFirst(exec);
                }
            }
        }
        return statements;
    }

    /**
     * The user statements of the context's last transactions in manual-commit mode, the current one included, oldest
     * first: the transaction log's "Show previous transactions". Each statement's transaction is
     * {@code getSavepoint().getTransaction()} (committed, rolled back, or still open). Statements run in auto-commit mode
     * belong to no transaction and are left out. Reads only the query manager's in-memory records.
     *
     * @param maxTransactions how many transactions, newest first
     * @param maxStatements   how many statements of the session to look through at most, newest first
     */
    @NotNull
    public static List<QMMStatementExecuteInfo> getRecentTransactionStatements(
        @Nullable DBCExecutionContext executionContext,
        int maxTransactions,
        int maxStatements
    ) {
        List<QMMStatementExecuteInfo> statements = new ArrayList<>();
        QMMConnectionInfo sessionInfo = executionContext == null || qmRegistry == null ? null : getCurrentConnection(executionContext);
        if (sessionInfo == null) {
            return statements;
        }
        Set<QMMTransactionInfo> transactions = Collections.newSetFromMap(new IdentityHashMap<>());
        int looked = 0;
        for (QMMStatementExecuteInfo exec = sessionInfo.getExecutionStack(); exec != null && looked < maxStatements; exec = exec.getPrevious()) {
            looked++;
            QMMTransactionSavepointInfo savepoint = exec.getSavepoint();
            if (savepoint == null || !isUserStatement(exec)) {
                continue;
            }
            if (transactions.add(savepoint.getTransaction()) && transactions.size() > maxTransactions) {
                break;
            }
            statements.addFirst(exec);
        }
        return statements;
    }

    // The statement, or null when it left no transaction: what came before it is committed too
    @Nullable
    private static QMMStatementExecuteInfo getOpen(@Nullable QMMStatementExecuteInfo exec) {
        return exec == null || exec.getImplicitCommit() == SQLImplicitCommit.ENDS ? null : exec;
    }

    // The statement before it, or null when that one was committed by this one or by itself
    @Nullable
    private static QMMStatementExecuteInfo getPreviousOpen(@NotNull QMMStatementExecuteInfo exec) {
        return exec.getImplicitCommit() == SQLImplicitCommit.BEGINS ? null : getOpen(exec.getPrevious());
    }

    /**
     * User statements of a stretch of the transaction, newest first ({@link #getTransactionState}).
     */
    private static final class StatementCounts {
        int count;
        int updates;
        boolean lockingRead;
        int settings;
        // First (oldest) statement's start, last (newest) statement's end (its start while it runs)
        long start;
        long last;

        @NotNull
        StatementCounts copy() {
            StatementCounts copy = new StatementCounts();
            copy.count = count;
            copy.updates = updates;
            copy.lockingRead = lockingRead;
            copy.settings = settings;
            copy.start = start;
            copy.last = last;
            return copy;
        }

        void add(@NotNull QMMStatementExecuteInfo exec) {
            count++;
            QMStatementClassifier.Traits text = exec.getTextTraits();
            if (exec.isTransactional() && !text.sessionStatement()) {
                updates++;
            }
            lockingRead |= text.lockingRead();
            if (text.setting()) {
                settings++;
            }
            if (last == 0) {
                last = exec.isClosed() ? exec.getCloseTime() : exec.getOpenTime();
            }
            start = exec.getOpenTime();
        }

        // Statements the record does not have (QMTransactionTracker.handleUnloggedWork), their times merged with the others'
        void add(@NotNull QMTransactionTracker.UnloggedWork work) {
            count += work.statements();
            updates += work.changes();
            start = start == 0 ? work.start() : Math.min(start, work.start());
            last = Math.max(last, work.last());
        }

        // Statements before the ones looked at. How many is not known, only that there were some
        void addEarlier(@Nullable QMOpenWork.Statements work) {
            if (work == null) {
                return;
            }
            count = Math.max(count, 1);
            if (work.changes()) {
                updates = Math.max(updates, 1);
            }
            lockingRead |= work.lockingRead();
            if (work.setting()) {
                settings = Math.max(settings, 1);
            }
            start = start == 0 ? work.start() : Math.min(start, work.start());
            last = Math.max(last, work.last());
        }

        @NotNull
        Set<DBCServerTransaction.Hold> holds(boolean explicit) {
            Set<DBCServerTransaction.Hold> holds = EnumSet.noneOf(DBCServerTransaction.Hold.class);
            if (updates > 0) {
                holds.add(DBCServerTransaction.Hold.CHANGES);
            }
            if (lockingRead) {
                holds.add(DBCServerTransaction.Hold.LOCKS);
            }
            if (explicit) {
                holds.add(DBCServerTransaction.Hold.EXPLICIT);
            }
            return holds;
        }
    }

    /**
     * Metadata reads (META) and internal work (UTIL, the commit and rollback sessions among them) are not statements
     * of the user's transaction.
     */
    private static boolean isUserStatement(@NotNull QMMStatementExecuteInfo exec) {
        DBCExecutionPurpose purpose = exec.getStatement().getPurpose();
        return purpose != DBCExecutionPurpose.META && purpose != DBCExecutionPurpose.UTIL;
    }

    /**
     * When the context was last used, as the query manager saw it: the end of its last statement of any purpose (user,
     * metadata, internal), its last commit, rollback or commit mode change, or its (re)connection. The current time while
     * a statement runs or fetches; 0 when the query manager has no record of the context. Cheap like
     * {@link #getTransactionState}.
     */
    public static long getLastUseTime(@Nullable DBCExecutionContext executionContext) {
        if (executionContext == null || qmRegistry == null) {
            return 0;
        }
        QMMConnectionInfo sessionInfo = getCurrentConnection(executionContext);
        if (sessionInfo == null || sessionInfo.isClosed()) {
            return 0;
        }
        long time = sessionInfo.getOpenTime();
        QMMStatementExecuteInfo lastExec = sessionInfo.getExecutionStack();
        if (lastExec != null) {
            if (!lastExec.isClosed() || lastExec.isFetching()) {
                return System.currentTimeMillis();
            }
            time = Math.max(time, Math.max(lastExec.getCloseTime(), lastExec.getFetchEndTime()));
        }
        // A commit or rollback starts a new transaction record
        QMMTransactionInfo txnInfo = sessionInfo.getTransaction();
        if (txnInfo != null) {
            time = Math.max(time, txnInfo.getOpenTime());
        }
        return time;
    }

    @NotNull
    public static QMEventCriteria createDefaultCriteria(@NotNull DBPPreferenceStore store) {
        QMEventCriteria criteria = new QMEventCriteria();

        Collection<QMObjectType> objectTypes = QMObjectType.fromString(store.getString(QMConstants.PROP_OBJECT_TYPES));
        criteria.setObjectTypes(objectTypes.toArray(new QMObjectType[0]));
        List<DBCExecutionPurpose> queryTypes = new ArrayList<>();
        for (String queryType : CommonUtils.splitString(store.getString(QMConstants.PROP_QUERY_TYPES), ',')) {
            try {
                queryTypes.add(DBCExecutionPurpose.valueOf(queryType));
            } catch (IllegalArgumentException e) {
                // ignore
            }
        }
        criteria.setQueryTypes(queryTypes.toArray(new DBCExecutionPurpose[0]));
        return criteria;
    }

    /**
     * Extract QM session from execution context
     */
    @Nullable
    public static String getQmSessionId(@NotNull DBCExecutionContext executionContext) throws DBException {
        if (DBWorkbench.getPlatform().getApplication() instanceof QMSessionProvider provider) {
            return provider.getQueryManagerSessionId();
        }
        return getQmSessionId(executionContext.getDataSource());
    }

    /**
     * Extract QM session id from data source
     */
    @Nullable
    public static String getQmSessionId(@NotNull DBPDataSource dataSource) throws DBException {
        return getQmSessionId(dataSource.getContainer().getProject());
    }

    /**
     * Extract QM session id from project
     */
    @Nullable
    public static String getQmSessionId(@NotNull DBPProject project) throws DBException {
        SMSessionContext projectAuthContext = project.getSessionContext();
        SMAuthSpace projectPrimaryAuthSpace = projectAuthContext.getPrimaryAuthSpace();

        SMSession session = null;
        DBRProgressMonitor monitor = new LoggingProgressMonitor();
        if (projectPrimaryAuthSpace != null) {
            session = project.getSessionContext().getSpaceSession(monitor, projectPrimaryAuthSpace, false);
        }
        if (session == null) {
            DBPWorkspace workspace = project.getWorkspace();
            session = workspace.getAuthContext().getSpaceSession(monitor, workspace, false);
        }

        return getQmSessionId(session);
    }

    @Nullable
    public static String getQmSessionId(@Nullable SMSession session) {
        SMSessionPersistent sessionPersistent = DBUtils.getAdapter(SMSessionPersistent.class, session);
        if (sessionPersistent == null) {
            log.warn("Session persistent not found");
            return null;
        }

        return sessionPersistent.getAttribute(QMConstants.QM_SESSION_ID_ATTR);
    }

    /**
     * Return close time for events that were ended
     */
    public static long getObjectEventTime(@NotNull QMEvent event) {
        if (event instanceof QMMetaEvent metaEvent) {
            return metaEvent.getTimestamp();
        }

        if (event.getAction() == QMEventAction.END) {
            return event.getObject().getCloseTime();
        }
        return event.getObject().getOpenTime();
    }

    /**
     * Returns workspace session
     */
    public static SMSession getWorkspaceSession(@NotNull DBRProgressMonitor monitor) throws DBException {
        DBPWorkspace workspace = DBWorkbench.getPlatform().getWorkspace();
        SMSession workspaceSession = workspace.getAuthContext().getSpaceSession(monitor, workspace, false);
        if (workspaceSession == null) {
            throw new DBException("No workspace session");
        }
        return workspaceSession;
    }

    public static void disposePlatform() {
        if (qmRegistry != null) {
            qmRegistry.dispose();
        }
    }

    public static void flushPendingEvents() {
        if (qmRegistry != null) {
            qmRegistry.flushPendingEvents();
        }
    }

    public static class ListCursorImpl implements QMEventCursor {

        private final List<QMMetaEvent> events;
        private int position;

        public ListCursorImpl(List<QMMetaEvent> events) {
            this.events = events;
            this.position = 0;
        }

        @Override
        public long getTotalSize() {
            return events.size();
        }

        @Override
        public void scroll(int position, DBRProgressMonitor monitor) throws DBException {
            if (position < 0 || position >= events.size()) {
                throw new DBException("Position is out of range (" + getTotalSize() + ")");
            }
        }

        @Override
        public boolean hasNextEvent(DBRProgressMonitor monitor) {
            return position < events.size();
        }

        @Override
        public QMMetaEventEntity nextEvent(DBRProgressMonitor monitor) {
            QMMetaEvent event = events.get(position);
            position++;
            return new QMMetaEventEntity(event.getObject(), event.getAction(), position, "", null);
        }

        @Override
        public void close() {

        }

    }

}
