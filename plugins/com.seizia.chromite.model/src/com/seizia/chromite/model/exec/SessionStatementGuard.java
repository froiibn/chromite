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
package com.seizia.chromite.model.exec;

import com.seizia.chromite.Log;
import com.seizia.chromite.model.DBUtils;
import com.seizia.chromite.model.runtime.VoidProgressMonitor;
import org.jkiss.code.NotNull;
import org.jkiss.code.Nullable;

/**
 * Keeps the user's open transaction usable when a statement that the app itself sends in the user's session fails.
 *
 * 설계: 문장 하나가 실패하면 열린 트랜잭션 전체를 못 쓰게 만드는 데이터베이스({@link com.seizia.chromite.model.sql.SQLDialect#isTransactionAbortedByError})에서만
 * 저장점({@link SessionSavepoints})을 두고, 실패하면 그 저장점까지만 되돌린다. 다른 데이터베이스는 실패한 문장만 취소되므로 묻지도, 저장점을 두지도
 * 않는다(왕복이 늘지 않음). 자동 커밋에서는 사용자가 BEGIN으로 연 트랜잭션이 있을 때만 둔다. 저장점을 두지 못하면 지키지 않고 그대로 보낸다: 이미
 * 중단된 트랜잭션이면 문장도 같은 까닭으로 실패한다. 커밋이나 전체 롤백은 하지 않는다. 사용자의 중지는 지키는 문장에만 닿는다: 저장점을 두고 놓는
 * 문장이 취소되면 그 실패가 트랜잭션을 중단시키므로 작업의 모니터를 넘기지 않고, 그 사이에 온 중지는 지키는 문장을 보내지 않는 것으로 받는다.
 * 저장점을 둔 동안 연결을 쥔다({@link DBCTransactionManager#holdConnection}): 저장점까지의 롤백은 그 사이 다른 세션이 실행한 문장도 되돌린다.
 * 지키는 문장이 짧아 그 문장이 끝나기를 기다리던 것과 다르지 않다.
 *
 * 변경 이력:
 * - 2026-12-26 최초 작성 (작업 759, docs/chromite/transactions.md "앱이 보낸 문장의 실패")
 * - 2026-12-27 저장점을 둔 동안 연결을 쥠. 같은 세션에서 그 사이 실행한 사용자의 문장이 실패한 문장과 함께 말없이 되돌아갔다
 *   (작업 799, docs/chromite/transactions.md "앱의 저장점과 그 사이의 문장")
 */
public final class SessionStatementGuard implements AutoCloseable {

    private static final Log log = Log.getLog(SessionStatementGuard.class);

    private final DBCSession session;
    @Nullable
    private DBCTransactionManager.ConnectionHold hold;
    @Nullable
    private DBCSavepoint savepoint;
    private boolean succeeded;

    private SessionStatementGuard(@NotNull DBCSession session) {
        this.session = session;
    }

    /**
     * Before the statement, in the session it runs in. Close the guard after the statement and its result are closed. May run
     * server round trips; never call in the UI thread.
     *
     * @throws DBCException the user stopped the work meanwhile: the statement must not be sent
     */
    @NotNull
    public static SessionStatementGuard begin(@NotNull DBCSession session) throws DBCException {
        return begin(session, true);
    }

    /**
     * As {@link #begin}, but does nothing in manual commit, for a caller that protects its statement there itself.
     */
    @NotNull
    public static SessionStatementGuard beginInAutoCommit(@NotNull DBCSession session) throws DBCException {
        return begin(session, false);
    }

    @NotNull
    private static SessionStatementGuard begin(@NotNull DBCSession session, boolean inManualCommit) throws DBCException {
        SessionStatementGuard guard = new SessionStatementGuard(session);
        guard.setSavepoint(inManualCommit);
        if (guard.savepoint != null && session.getProgressMonitor().isCanceled()) {
            guard.succeeded();
            guard.close();
            throw new DBCException("Canceled");
        }
        return guard;
    }

    /**
     * The statement did not fail: {@link #close} keeps what it did.
     */
    public void succeeded() {
        succeeded = true;
    }

    @Override
    public void close() {
        if (savepoint == null) {
            return;
        }
        if (!succeeded) {
            try {
                SessionSavepoints.rollback(session, savepoint);
            } catch (Throwable e) {
                log.debug("Can't roll back to the savepoint of the app's own statement", e);
            }
        }
        try {
            SessionSavepoints.release(new VoidProgressMonitor(), savepoint);
        } catch (Throwable e) {
            log.debug("Can't release the savepoint of the app's own statement: " + e.getMessage());
        } finally {
            hold.close();
        }
    }

    private void setSavepoint(boolean inManualCommit) throws DBCException {
        DBCExecutionContext context = session.getExecutionContext();
        if (!context.getDataSource().getSQLDialect().isTransactionAbortedByError(context)) {
            return;
        }
        DBCTransactionManager txnManager = DBUtils.getTransactionManager(context);
        if (txnManager == null || !txnManager.isSupportsTransactions() || !txnManager.isAutoCommit() && !inManualCommit) {
            return;
        }
        // A stop during the wait for another session's statement ends the work here
        hold = txnManager.holdConnection(session);
        try {
            savepoint = SessionSavepoints.set(new VoidProgressMonitor(), context);
        } catch (Throwable e) {
            log.debug("Can't set a savepoint before the app's own statement: " + e.getMessage());
            hold.close();
        }
    }
}
