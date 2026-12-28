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
import com.seizia.chromite.ModelPreferences;
import com.seizia.chromite.model.DBPDataSourceContainer;
import com.seizia.chromite.model.DBUtils;
import com.seizia.chromite.model.exec.DBCException;
import com.seizia.chromite.model.exec.DBCExecutionContext;
import com.seizia.chromite.model.exec.DBCSavepoint;
import com.seizia.chromite.model.exec.DBCServerTransaction;
import com.seizia.chromite.model.exec.DBCSession;
import com.seizia.chromite.model.exec.DBCTransactionManager;
import com.seizia.chromite.model.exec.DBCTransactionProbe;
import com.seizia.chromite.model.preferences.DBPPreferenceStore;
import com.seizia.chromite.model.qm.QMTransactionState;
import com.seizia.chromite.model.qm.QMUtils;
import com.seizia.chromite.model.qm.meta.QMMConnectionInfo;
import com.seizia.chromite.model.runtime.AbstractJob;
import com.seizia.chromite.model.runtime.DBRProgressMonitor;
import com.seizia.chromite.runtime.qm.DefaultExecutionHandler;
import org.eclipse.core.runtime.IStatus;
import org.eclipse.core.runtime.Status;
import org.eclipse.core.runtime.jobs.Job;
import org.jkiss.code.NotNull;
import org.jkiss.code.Nullable;

import java.util.Collections;
import java.util.Set;
import java.util.WeakHashMap;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.regex.Pattern;

/**
 * Smart commit of the query windows: on an auto-commit connection, a statement that changes data switches its session to
 * manual commit, so that the change can still be rolled back; after the commit or rollback the session goes back to
 * auto-commit (when the connection type, or the connection's own setting, says so).
 *
 * 설계: 실행 엔진은 처리기의 {@code isSmartAutoCommit()}이 참일 때만 문장마다 {@code DBExecUtils.checkSmartAutoCommit}으로 수동 커밋으로 바꾼다.
 * SWT 편집기는 이것을 켰고 커밋·롤백 뒤 {@code TransactionMonitorToolbar}의 쿼리 관리자 처리기가 {@code DBExecUtils.recoverSmartCommit}으로
 * 자동 커밋으로 되돌렸다. Swing 쿼리 창은 켜지 않아 설정이 저장만 되고 효과가 없었다(docs/chromite/swt-parity/B-editors.md S16).
 * <ul>
 *     <li>켜기: 연결의 설정 저장소에 {@code transaction.smart.commit}이 있으면 그 값, 없으면 연결 유형의 값(SWT {@code SQLEditor.isSmartAutoCommit}과 같음).</li>
 *     <li>되돌릴 세션: 스마트 커밋이 바꾼 세션만 기억한다(쿼리 창 문장 전에 자동 커밋이었고 끝난 뒤 수동 커밋). 업스트림
 *     {@code recoverSmartCommit}은 켜져 있으면 모든 커밋·롤백 뒤 자동 커밋으로 바꿔서, 처음부터 수동 커밋인 연결도 커밋 한 번에 자동 커밋이
 *     되었다. 결과 표 저장이 잠시 자동 커밋을 끄는 것도 스마트 커밋으로 오인하지 않는다.</li>
 *     <li>수동 커밋을 입력한 글이 정했으면(MariaDB {@code SET autocommit = 0}, SQL Server {@code SET IMPLICIT_TRANSACTIONS ON}, 공유 세션에서는
 *     스크립트 작업의 글도) 그것이 이긴다. 스마트 커밋이 먼저 바꾼 세션이어도 잊는다({@link #isManualCommitTyped}).</li>
 *     <li>되돌리기(트랜잭션 안전 규칙): 커밋·롤백 기록을 받으면 Job에서, 그 세션에 열린 트랜잭션이 없고 실행 중이 아닐 때만 자동 커밋으로 바꾼다.
 *     그 사이 새 문장이 트랜잭션을 열었으면 바꾸지 않고 다음 커밋·롤백을 기다린다(자동 커밋으로 바꾸면 JDBC가 그 트랜잭션을 묻지 않고 커밋한다).</li>
 *     <li>쿼리 창에 친 COMMIT·ROLLBACK은 그 문장을 실행한 작업 스레드에서 바로 되돌린다({@link #afterStatement}). 위의 Job은 실행 작업이 끝나기
 *     전에 돌아 "실행 중"으로 보고 그만두고, 다음 문장이 수동 커밋에서 트랜잭션을 열기 전에 돌아가야 메뉴로 끝낸 것과 같다. 글자는 언제
 *     물을지만 정한다: 배치 안의 COMMIT, {@code COMMIT AND CHAIN}, 저장점 롤백, 실패한 COMMIT이 끝냈는지는 서버만 안다. 그래서 서버가 트랜잭션이
 *     없다고 답할 때만 바꾸고, 빈 트랜잭션이라는 답({@code COMMIT AND CHAIN}이 연 것)에는 바꾸지 않는다.</li>
 *     <li>수동 커밋으로 바꾸는 것은 잃을 것이 없다(BEGIN으로 연 트랜잭션은 그대로 이어지고, SQLite는 바꾸지 않는다). 바뀐 뒤에는 상태 줄·유휴
 *     알림·끝내기 질문이 다른 수동 커밋 세션과 똑같이 그 트랜잭션을 본다.</li>
 * </ul>
 *
 * 변경 이력:
 * - 2026-11-08 최초 작성 (docs/chromite/connection-lifecycle.md "스마트 커밋")
 * - 2026-12-26 쿼리 창에 친 COMMIT·ROLLBACK 뒤에도 자동 커밋으로 돌아감. 전에는 되돌리는 Job이 실행 작업 때문에 그만두어 수동 커밋으로 남았다
 *   (작업 733, docs/chromite/connection-lifecycle.md "친 COMMIT과 ROLLBACK")
 * - 2026-12-28 {@link #isAutoCommit}: 기록된 커밋 방식만 읽음. 전에는 문장마다 열린 트랜잭션의 문장을 다시 세어 수동 커밋의 긴 스크립트가
 *   느렸다 (작업 1052)
 * - 2026-12-28 입력한 글이 정한 수동 커밋을 자동 커밋으로 되돌리지 않음({@link #isManualCommitTyped}): 스마트 커밋이 바꾼 것과 구별하지 못했다
 *   (작업 1043, docs/chromite/connection-lifecycle.md "입력한 커밋 방식")
 */
final class SmartCommit {

    private static final Log log = Log.getLog(SmartCommit.class);

    // Sessions the smart commit switched to manual commit; weak, so that closed sessions drop out
    private static final Set<DBCExecutionContext> switched = Collections.synchronizedSet(Collections.newSetFromMap(new WeakHashMap<>()));
    private static final AtomicBoolean handlerRegistered = new AtomicBoolean();
    // Anywhere in the text: a T-SQL batch needs no separator before COMMIT. A match only makes the server be asked
    private static final Pattern TRANSACTION_END = Pattern.compile("\\b(COMMIT|ROLLBACK)\\b", Pattern.CASE_INSENSITIVE); //$NON-NLS-1$

    private SmartCommit() {
    }

    /**
     * Whether the query windows of the connection use smart commit: the connection's own setting, else its type's.
     */
    static boolean isEnabled(@Nullable DBPDataSourceContainer container) {
        if (container == null) {
            return false;
        }
        DBPPreferenceStore store = container.getPreferenceStore();
        return store.contains(ModelPreferences.TRANSACTIONS_SMART_COMMIT)
            ? store.getBoolean(ModelPreferences.TRANSACTIONS_SMART_COMMIT)
            : container.getConnectionConfiguration().getConnectionType().isSmartCommit();
    }

    private static boolean isRecoverEnabled(@NotNull DBPDataSourceContainer container) {
        DBPPreferenceStore store = container.getPreferenceStore();
        return store.contains(ModelPreferences.TRANSACTIONS_SMART_COMMIT_RECOVER)
            ? store.getBoolean(ModelPreferences.TRANSACTIONS_SMART_COMMIT_RECOVER)
            : container.getConnectionConfiguration().getConnectionType().isSmartCommitRecover();
    }

    /**
     * Whether the session is in auto-commit mode as the query manager saw it (no driver call). Asked before each
     * statement, so it reads the recorded mode only, which {@link QMTransactionState#isTransactionMode()} gives too: the
     * whole state also counts the statements of the transaction.
     */
    static boolean isAutoCommit(@NotNull DBCExecutionContext context) {
        QMMConnectionInfo connection = QMUtils.getCurrentConnection(context);
        return connection == null || connection.isClosed() || !connection.isTransactional();
    }

    /**
     * After a query window statement with smart commit on, failed ones too (job thread, the statement is closed):
     * remembers the session when the statement switched it from auto-commit to manual commit, forgets it when the text set
     * manual commit itself, and returns a remembered session to auto-commit when the text ended the transaction itself.
     *
     * @param text          the text that ran
     * @param wasAutoCommit the session's mode before the statement ({@link #isAutoCommit})
     */
    static void afterStatement(@NotNull DBCSession session, @NotNull String text, boolean wasAutoCommit) {
        DBCExecutionContext context = session.getExecutionContext();
        if (isManualCommitTyped(context)) {
            switched.remove(context);
        } else if (wasAutoCommit && !isAutoCommit(context)) {
            if (handlerRegistered.compareAndSet(false, true)) {
                QMUtils.registerHandler(new RecoverHandler());
            }
            if (switched.add(context)) {
                log.debug("Smart commit switched " + context.getDataSource().getContainer().getName() + "::" + context.getContextName()
                    + " to manual commit"); //$NON-NLS-1$
            }
        }
        if (switched.contains(context) && isRecoverEnabled(context.getDataSource().getContainer()) && mayEndTransaction(text)
            && hasNoTransaction(context)) {
            returnToAutoCommit(session.getProgressMonitor(), context);
        }
    }

    private static boolean isManualCommitTyped(@NotNull DBCExecutionContext context) {
        DBCTransactionManager txnManager = DBUtils.getTransactionManager(context);
        return txnManager != null && txnManager.isManualCommitTyped();
    }

    // END alone is COMMIT in PostgreSQL and SQLite; elsewhere in a text it closes a block or a CASE
    private static boolean mayEndTransaction(@NotNull String text) {
        return TRANSACTION_END.matcher(text).find() || Boolean.FALSE.equals(QMUtils.getTransactionControl(text));
    }

    /**
     * Whether the database says that the session has no transaction, not even one that holds nothing. A database that
     * can't be asked is judged by the query manager's record; no answer counts as a transaction.
     */
    private static boolean hasNoTransaction(@NotNull DBCExecutionContext context) {
        if (!context.isConnected()) {
            return false;
        }
        DBCServerTransaction answer = context instanceof DBCTransactionProbe probe ? probe.probeTransaction() : null;
        return answer == null
            ? QMUtils.getTransactionState(context).getStatus() == QMTransactionState.Status.NONE
            : answer.kind() == DBCServerTransaction.Kind.NONE;
    }

    // Only for a session without an open transaction: the switch would commit it
    private static void returnToAutoCommit(@NotNull DBRProgressMonitor monitor, @NotNull DBCExecutionContext context) {
        DBCTransactionManager txnManager = DBUtils.getTransactionManager(context);
        try {
            if (txnManager != null && !txnManager.isAutoCommit()) {
                txnManager.setAutoCommit(monitor, true);
            }
            switched.remove(context);
        } catch (DBCException e) {
            log.debug("Cannot return to auto-commit after smart commit: " + e.getMessage()); //$NON-NLS-1$
        }
    }

    private static void transactionEnded(@NotNull DBCExecutionContext context) {
        if (!switched.contains(context)) {
            return;
        }
        DBPDataSourceContainer container = context.getDataSource().getContainer();
        if (!isRecoverEnabled(container) || isManualCommitTyped(context)) {
            // Stays in manual commit. A script task in the shared session may have set it: no window statement ran since
            switched.remove(context);
            return;
        }
        // Not in the query manager's callback: switching the mode is a driver call, and the callback must stay fast
        new AbstractJob("Return to auto-commit after smart commit") { //$NON-NLS-1$
            @NotNull
            @Override
            protected IStatus run(@NotNull DBRProgressMonitor monitor) {
                if (!context.isConnected()) {
                    switched.remove(context);
                    return Status.OK_STATUS;
                }
                QMTransactionState state = QMUtils.getTransactionState(context);
                if (state.isOpen() || state.isExecuting() || QMUtils.isTransactionActive(context)
                    || Job.getJobManager().find(context).length > 0) {
                    // A new transaction started meanwhile: auto-commit would commit it without asking; wait for its end
                    return Status.OK_STATUS;
                }
                returnToAutoCommit(monitor, context);
                return Status.OK_STATUS;
            }
        }.schedule();
    }

    /**
     * Commits and rollbacks of the remembered sessions, from any path (Query menu, status line, the idle reminder, the
     * exit question). Those typed in the query window are reported too, but {@link #afterStatement} returns their session.
     */
    private static final class RecoverHandler extends DefaultExecutionHandler {
        @NotNull
        @Override
        public String getHandlerName() {
            return "Chromite smart commit"; //$NON-NLS-1$
        }

        @Override
        public void handleTransactionCommit(@NotNull DBCExecutionContext context) {
            transactionEnded(context);
        }

        @Override
        public void handleTransactionRollback(@NotNull DBCExecutionContext context, @Nullable DBCSavepoint savepoint) {
            // A rollback to a savepoint keeps the transaction open
            if (savepoint == null) {
                transactionEnded(context);
            }
        }

        @Override
        public void handleTransactionAutocommit(@NotNull DBCExecutionContext context, boolean autoCommit) {
            if (autoCommit) {
                // Back in auto-commit by any path (this class, the connection's Auto-commit setting)
                switched.remove(context);
            }
        }

        @Override
        public void handleContextClose(@NotNull DBCExecutionContext context) {
            switched.remove(context);
        }
    }
}
