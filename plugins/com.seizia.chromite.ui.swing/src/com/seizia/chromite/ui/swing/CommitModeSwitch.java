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
import com.seizia.chromite.model.DBPTransactionIsolation;
import com.seizia.chromite.model.DBUtils;
import com.seizia.chromite.model.exec.DBCExecutionContext;
import com.seizia.chromite.model.exec.DBCExecutionPurpose;
import com.seizia.chromite.model.exec.DBCSession;
import com.seizia.chromite.model.exec.DBCTransactionManager;
import com.seizia.chromite.model.qm.QMTransactionState;
import com.seizia.chromite.model.qm.QMUtils;
import com.seizia.chromite.model.runtime.DBRProgressMonitor;
import com.seizia.chromite.ui.swing.internal.CoreMessages;
import com.seizia.chromite.ui.swing.internal.LifecycleMessages;
import org.eclipse.core.runtime.jobs.Job;
import org.eclipse.osgi.util.NLS;
import org.jkiss.code.NotNull;
import org.jkiss.code.Nullable;
import org.jkiss.dbeaver.DBException;

import javax.swing.*;
import java.awt.*;

/**
 * Query &gt; Auto-Commit and the commit mode button of the SQL Editor tool bar: switches the commit mode of the active
 * query window's session (auto-commit or manual commit), without changing the connection's saved default. Query &gt;
 * Isolation Level sets the session's transaction isolation level the same way ({@link #switchIsolation}).
 *
 * 설계:
 * <ul>
 *     <li>사용자 결정(2026-11-08, B-S18): 실행 중 커밋 방식 전환은 Query 메뉴와 SQL Editor 도구 막대에 둔다. 상태 줄은 방식을 보이기만 하고
 *     바꾸지 않는다(B-S18a). SWT의 {@code DataSourceAutoCommitHandler}처럼 활성 편집기의 실행 문맥 하나에
 *     {@link DBCTransactionManager#setAutoCommit}을 부른다. 연결 설정의 기본값({@code isDefaultAutoCommit})은 바꾸지 않으므로 다시 연결하면
 *     설정의 방식으로 돌아간다(무효화·다시 연결은 문맥의 지금 방식을 이어받는다, {@code JDBCExecutionContext.invalidateContext}).</li>
 *     <li>트랜잭션 안전 규칙: JDBC는 {@code setAutoCommit(true)}에서 열린 트랜잭션을 묻지 않고 커밋한다. SWT는 그대로 바꿨다. 여기서는 수동 커밋에서
 *     자동 커밋으로 바꿀 때 세션에 커밋하지 않은 문장이 있으면(상태 줄의 열린 트랜잭션 {@link QMTransactionState#isOpen}, 또는 데이터를 바꾼 실행
 *     {@link QMUtils#isTransactionActive}) 커밋하고 전환 / 롤백하고 전환 / 취소를 묻고 취소가 기본이다. 커밋·롤백은 전환 전에 명시적으로 한다.
 *     자동 커밋에서 수동 커밋으로 바꾸기는 잃을 것이 없어 묻지 않는다.</li>
 *     <li>실행 중에는 바꾸지 않는다: 쿼리 창은 실행·계획·결과 저장 중에 명령을 끄고({@link SqlEditorPanel#canSwitchCommitMode}), 작업도 바꾸기 직전에
 *     그 세션에서 도는 문장이나 {@code DataSourceJob}을 다시 확인해 있으면 아무것도 바꾸지 않고 알린다(주 문맥을 함께 쓰는 다른 창의 실행).
 *     질문 뒤 트랜잭션이 바뀌었으면(다른 창이 문장을 더 실행) 묻지 않은 트랜잭션을 끝내지 않도록 멈춘다.</li>
 *     <li>세션을 함께 쓰는 창(쿼리 창마다 별도 연결이 꺼져 있거나 "단일 연결" 연결): 바뀌는 것은 연결의 주 문맥이라 같은 연결의 모든 창(과 결과 편집)에
 *     적용된다. 그래서 그 창 목록을 보이고 확인을 받는다(취소가 기본). 열린 트랜잭션 질문이 있으면 같은 질문에 적는다.</li>
 *     <li>JDBC 호출은 {@link ProgressDialog}의 작업 스레드에서 한다. 짧은 호출이라 결과를 기다리는 모달 진행 창이 다른 명령과 섞이지 않게 한다.</li>
 *     <li>스마트 커밋({@link SmartCommit})과 맞물림: 스마트 커밋이 수동 커밋으로 바꾼 세션을 여기서 자동 커밋으로 되돌리면 모델이 알리는
 *     {@code handleTransactionAutocommit}으로 스마트 커밋의 되돌릴 목록에서 빠진다. 여기서 수동 커밋으로 바꾼 세션은 스마트 커밋이 바꾼 것이 아니라
 *     커밋·롤백 뒤에도 수동 커밋으로 남는다.</li>
 *     <li>격리 수준(결정 D1, B-S19): SWT의 {@code DataSourceTransactionModeContributor}처럼 연결된 DB가 지원한다고 알린 수준
 *     ({@code DBPDataSourceInfo.getSupportedTransactionsIsolation})을 고르게 하고 {@link DBCTransactionManager#setTransactionIsolation}을 부른다.
 *     JDBC는 트랜잭션 안에서 수준을 바꿀 때의 동작을 드라이버에 맡기므로(커밋, 오류, 다음 트랜잭션부터) 열린 트랜잭션이 있으면 커밋 방식 전환과
 *     같은 질문(커밋하고 바꾸기 / 롤백하고 바꾸기 / 취소)을 먼저 한다. SWT는 묻지 않고 바꾼 뒤 연결 설정의 기본 격리 수준까지 저장했다. 여기서는
 *     세션만 바꾸고 연결 설정은 그대로 둔다(커밋 방식과 같음, 연결의 기본값은 연결 대화상자). 모델은 무효화·다시 연결 때 문맥의 수준을 이어받는다.
 *     두 명령은 질문·확인·작업을 {@link #change} 하나로 한다.</li>
 * </ul>
 *
 * 변경 이력:
 * - 2026-11-08 최초 작성 (docs/chromite/transactions.md "커밋 방식 전환")
 * - 2026-11-25 도구 설명({@link #describe})이 "활성 쿼리 창"을 말하지 않음: 2026-11-23(앱 변경 #175)부터 도구 막대마다 자기 창의 쿼리 창을
 *   보여 활성이 아닌 창의 막대에서는 틀린 말이었음 (앱 변경 #186, docs/chromite/transactions.md "커밋 방식 전환")
 * - 2026-12-15 Query &gt; Isolation Level({@link #switchIsolation}, 결정 D1, 앱 변경 392 P29): 질문·확인·작업을 {@link #change}로 나눠
 *   커밋 방식 전환과 함께 씀 (docs/chromite/transactions.md "격리 수준 바꾸기")
 * - 2026-12-26 바꾸지 못했을 때 이유를 대화상자 본문에도 보임: 접힌 "자세히"에만 있어, SQLite가 열린 트랜잭션 때문에 거절한 것을 알 수
 *   없었음 (작업 748, docs/chromite/transactions.md "실패한 전환")
 * - 2026-12-27 바꾸기 전의 커밋에 서버가 답하지 않았으면 저장되었는지 알 수 없다고 알림 (작업 797, docs/chromite/transactions.md
 *   "답이 오지 않은 커밋")
 */
final class CommitModeSwitch {

    private static final Log log = Log.getLog(CommitModeSwitch.class);

    private enum Outcome {
        SWITCHED, RUNNING, CHANGED
    }

    private CommitModeSwitch() {
    }

    /**
     * Switches the session to the other commit mode after the questions the transaction rule asks. Call in the EDT.
     *
     * @param context    the window's execution context (its own session, or the connection's main context it shares)
     * @param autoCommit the new mode
     * @param shared     the window shares the connection's main context with the other windows of the connection
     * @param windowName the window's file name
     * @return true when the mode was switched
     */
    static boolean switchMode(@NotNull Component parent, @NotNull DBCExecutionContext context, boolean autoCommit, boolean shared,
                              @NotNull String windowName) {
        String modeName = autoCommit ? LifecycleMessages.commit_mode_auto : LifecycleMessages.commit_mode_manual;
        Texts texts = new Texts(LifecycleMessages.commit_mode_title, LifecycleMessages.commit_mode_txn_message,
            LifecycleMessages.commit_mode_txn_cancel_note, LifecycleMessages.commit_mode_shared_note, modeName,
            NLS.bind(LifecycleMessages.commit_mode_switch_to, modeName), LifecycleMessages.commit_mode_progress,
            LifecycleMessages.commit_mode_running, LifecycleMessages.commit_mode_changed, LifecycleMessages.commit_mode_error,
            autoCommit ? "auto-commit" : "manual commit"); //$NON-NLS-1$ //$NON-NLS-2$
        // Only switching to auto-commit ends a transaction (the driver commits it)
        return change(parent, context, shared, windowName, texts, autoCommit, (monitor, txnManager) -> txnManager.setAutoCommit(monitor, autoCommit));
    }

    /**
     * Query &gt; Isolation Level: sets the transaction isolation level of the window's session after the questions the
     * transaction rule asks. Call in the EDT.
     *
     * @param context    the window's execution context (its own session, or the connection's main context it shares)
     * @param level      the new level, one of the levels the connected database supports
     * @param shared     the window shares the connection's main context with the other windows of the connection
     * @param windowName the window's file name
     * @return true when the level was set
     */
    static boolean switchIsolation(@NotNull Component parent, @NotNull DBCExecutionContext context, @NotNull DBPTransactionIsolation level,
                                   boolean shared, @NotNull String windowName) {
        Texts texts = new Texts(LifecycleMessages.isolation_title, LifecycleMessages.isolation_txn_message,
            LifecycleMessages.isolation_txn_cancel_note, LifecycleMessages.isolation_shared_note, level.getTitle(),
            LifecycleMessages.isolation_change, LifecycleMessages.isolation_progress, LifecycleMessages.isolation_running,
            LifecycleMessages.isolation_changed, LifecycleMessages.isolation_error, "isolation level " + level.getTitle()); //$NON-NLS-1$
        // In a transaction the driver decides what a new level does (commit, error, the next transaction): end it first
        return change(parent, context, shared, windowName, texts, true,
            (monitor, txnManager) -> txnManager.setTransactionIsolation(monitor, level));
    }

    /**
     * The texts of one command: the dialogs' title, the open transaction question ({0} window, {1} connection), what Cancel
     * keeps, the shared session note ({0} connection, {1} windows, {2} the new mode or level), the new mode or level, the
     * button of the shared session confirmation, the progress, the two "nothing was changed" messages, the error ({0} window,
     * {1} connection) and the log's name of the change.
     */
    private record Texts(@NotNull String title, @NotNull String txnMessage, @NotNull String txnCancelNote, @NotNull String sharedNote,
                         @NotNull String target, @NotNull String confirm, @NotNull String progress, @NotNull String running,
                         @NotNull String changed, @NotNull String error, @NotNull String logName) {
    }

    /**
     * The session change after the open transaction has been ended as the user answered (job thread).
     */
    @FunctionalInterface
    private interface SessionChange {
        void apply(@NotNull DBRProgressMonitor monitor, @NotNull DBCTransactionManager txnManager) throws DBException;
    }

    /**
     * Changes the session after the questions of the transaction rule: an open transaction is committed or rolled back
     * first as the user answers (Cancel is the default), a shared session's windows are listed and confirmed.
     *
     * @param endsTransaction the change would end or change an open transaction, so one is asked about first
     */
    private static boolean change(@NotNull Component parent, @NotNull DBCExecutionContext context, boolean shared, @NotNull String windowName,
                                  @NotNull Texts texts, boolean endsTransaction, @NotNull SessionChange sessionChange) {
        String connection = context.getDataSource().getContainer().getName();
        String sharedNote = null;
        if (shared) {
            String windows = SwingIdleTransactionService.describeQueryWindows(context);
            sharedNote = NLS.bind(texts.sharedNote(), new Object[]{connection, windows != null ? windows : windowName, texts.target()});
        }
        QMTransactionState transaction = QMUtils.getTransactionState(context);
        boolean open = endsTransaction && (transaction.isOpen() || QMUtils.isTransactionActive(context));
        Boolean commit = null;
        if (open) {
            String message = NLS.bind(texts.txnMessage(), windowName, connection);
            if (sharedNote != null) {
                message += "\n\n" + sharedNote; //$NON-NLS-1$
            }
            message += "\n\n" + texts.txnCancelNote(); //$NON-NLS-1$
            String[] options = {LifecycleMessages.commit_mode_commit_switch, LifecycleMessages.commit_mode_rollback_switch, CoreMessages.common_cancel};
            int answer = JOptionPane.showOptionDialog(parent, message, texts.title(),
                JOptionPane.YES_NO_CANCEL_OPTION, JOptionPane.WARNING_MESSAGE, null, options, options[2]);
            if (answer != 0 && answer != 1) {
                return false;
            }
            commit = answer == 0;
        } else if (sharedNote != null) {
            String[] options = {texts.confirm(), CoreMessages.common_cancel};
            int answer = JOptionPane.showOptionDialog(parent, sharedNote, texts.title(),
                JOptionPane.OK_CANCEL_OPTION, JOptionPane.QUESTION_MESSAGE, null, options, options[1]);
            if (answer != 0) {
                return false;
            }
        }
        Boolean endTransaction = commit;
        long transactionStart = transaction.getTransactionStartTime();
        // Written by the task before it fails, read after it
        String[] unknownCommit = {""}; //$NON-NLS-1$
        Outcome outcome;
        try {
            outcome = ProgressDialog.runTask(texts.progress(), monitor -> {
                DBCTransactionManager txnManager = DBUtils.getTransactionManager(context);
                if (txnManager == null) {
                    throw new DBException("The session has no transaction manager"); //$NON-NLS-1$
                }
                QMTransactionState now = QMUtils.getTransactionState(context);
                if (now.isExecuting() || Job.getJobManager().find(context).length > 0) {
                    return Outcome.RUNNING;
                }
                boolean openNow = endsTransaction && (now.isOpen() || QMUtils.isTransactionActive(context));
                if (openNow && (endTransaction == null || now.getTransactionStartTime() != transactionStart)) {
                    // Not the transaction the user answered for: the change would end it without asking
                    return Outcome.CHANGED;
                }
                if (openNow) {
                    try (DBCSession session = context.openSession(monitor, DBCExecutionPurpose.UTIL,
                        endTransaction ? "Commit before " + texts.logName() : "Roll back before " + texts.logName())) { //$NON-NLS-1$ //$NON-NLS-2$
                        if (endTransaction) {
                            try {
                                txnManager.commit(session);
                            } catch (DBException e) {
                                unknownCommit[0] = SwingIdleTransactionService.describeUnansweredCommit(monitor, context, e);
                                throw e;
                            }
                        } else {
                            txnManager.rollback(session, null);
                        }
                    }
                }
                sessionChange.apply(monitor, txnManager);
                return Outcome.SWITCHED;
            });
        } catch (DBException e) {
            log.warn("Cannot switch " + connection + " (" + context.getContextName() + ") to " + texts.logName(), e); //$NON-NLS-1$ //$NON-NLS-2$ //$NON-NLS-3$
            // The reason in sight, not only in the collapsed details: a refused switch says there what to do first
            ErrorDialog.show(parent, texts.title(),
                NLS.bind(texts.error(), windowName, connection) + "\n\n" + unknownCommit[0] + ErrorText.describe(e), e); //$NON-NLS-1$
            return false;
        }
        if (outcome == Outcome.RUNNING || outcome == Outcome.CHANGED) {
            JOptionPane.showMessageDialog(parent, outcome == Outcome.RUNNING ? texts.running() : texts.changed(),
                texts.title(), JOptionPane.INFORMATION_MESSAGE);
            return false;
        }
        log.info("Switched " + connection + " (" + context.getContextName() + ") to " + texts.logName() //$NON-NLS-1$ //$NON-NLS-2$ //$NON-NLS-3$
            + (endTransaction == null ? "" : endTransaction ? " after a commit" : " after a rollback")); //$NON-NLS-1$ //$NON-NLS-2$ //$NON-NLS-3$
        return true;
    }

    /**
     * The tool tip of the command for a query window's commit mode, or for no mode (not connected, running). It names no
     * window: the Query menu's command acts on the active query window, each SQL Editor tool bar's on its own window's.
     */
    @NotNull
    static String describe(@Nullable Boolean autoCommit, boolean shared) {
        if (autoCommit == null) {
            return LifecycleMessages.commit_mode_tip_unavailable;
        }
        String tip = autoCommit ? LifecycleMessages.commit_mode_tip_auto : LifecycleMessages.commit_mode_tip_manual;
        return shared ? tip + " " + LifecycleMessages.commit_mode_tip_shared : tip; //$NON-NLS-1$
    }
}
