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

package com.seizia.chromite.model.exec;

import org.jkiss.code.NotNull;
import org.jkiss.code.Nullable;
import com.seizia.chromite.model.DBPTransactionIsolation;
import com.seizia.chromite.model.runtime.DBRProgressMonitor;
import com.seizia.chromite.model.runtime.VoidProgressMonitor;
import org.jkiss.dbeaver.DBException;

/**
* Transaction manager.
 * It can be implemented by execution context.
 *
 * 설계: 사용자가 입력한 COMMIT·ROLLBACK 문장이 트랜잭션을 끝낸 것을 알리는 {@link #transactionEndedByStatement}를 커밋·롤백과 따로 둔다.
 * 끝낸 것은 문장이라 관리자의 커밋·롤백이 드라이버에서 거절되어도 트랜잭션은 끝났고, 그 판단은 연결을 아는 구현(JDBC 문맥)이 한다.
 *
 * 변경 이력:
 * - 2026-12-10 {@link #transactionEndedByStatement} 추가. 쿼리 창이 입력한 COMMIT·ROLLBACK 뒤에 부르던 {@link #commit}·{@link #rollback}을
 *   SQLite 드라이버가 "no transaction is active"로 거절해, 성공한 문장이 오류로 보이고 기록이 열린 채 남았다 (앱 변경 313,
 *   docs/chromite/transactions.md "COMMIT/ROLLBACK 문장")
 * - 2026-12-27 {@link #getOtherWork}, {@link #rollbackOwn}: 앱이 자기 트랜잭션을 롤백하기 전에 사용자가 그 안에서 일했는지 보는 것과 롤백을
 *   한 동작으로 함. {@link #holdConnection}: 변경을 만드는 앱의 트랜잭션에는 사용자의 문장이 들어오지 않게 함
 *   (작업 782, docs/chromite/transactions.md "묻고 롤백하기를 한 동작으로")
 * - 2026-12-27 {@link #setOwnSavepoint}: 사용자의 트랜잭션 안에서 오래 읽는 앱이 저장점까지 롤백할 때, 그 사이 사용자가 실행한 문장을 말없이
 *   되돌리지 않게 함 (작업 799, docs/chromite/transactions.md "앱의 저장점과 그 사이의 문장")
 * - 2026-12-27 {@link #restoreAutoCommit}, {@link #restoreLostSessionMode}: 앱이 자기 일을 위해 바꾼 커밋 방식을 되돌릴 때 세션이 이미 없으면
 *   다음에 여는 세션이 되돌릴 방식을 받게 함. 결과 표 저장이 연결을 잃으면 자동 커밋 사용자의 세션이 수동 커밋으로 다시 열렸다
 *   (작업 802, docs/chromite/transactions.md "연결이 끊긴 세션의 커밋 방식")
 * - 2026-12-28 {@link #isStatementEndReported}: 트랜잭션이 열린 채 입력한 문장이 자동 커밋을 켰으면, 그 트랜잭션을 끝낸 문장도 알림
 *   (작업 998, docs/chromite/transactions.md "입력한 IMPLICIT_TRANSACTIONS")
 * - 2026-12-27 {@link #isDdlCommitting}: 반만 실행된 저장이 롤백되는지 앎 (작업 837, docs/chromite/swing-table-designer.md "저장을 취소할 때")
 * - 2026-12-28 {@link #isManualCommitTyped}: 스마트 커밋이 입력한 글이 정한 수동 커밋을 자기가 바꾼 것과 구별함
 *   (작업 1043, docs/chromite/connection-lifecycle.md "입력한 커밋 방식")
 */
public interface DBCTransactionManager {
    DBPTransactionIsolation getTransactionIsolation() throws DBCException;

    void setTransactionIsolation(@NotNull DBRProgressMonitor monitor, @NotNull DBPTransactionIsolation transactionIsolation) throws DBCException;

    boolean isAutoCommit() throws DBCException;

    void setAutoCommit(@NotNull DBRProgressMonitor monitor, boolean autoCommit) throws DBCException;

    /**
     * Whether the session is in manual commit because a text said so ({@code SET autocommit = 0}, SQL Server
     * {@code SET IMPLICIT_TRANSACTIONS ON}), also when it was in manual commit already. Smart commit then doesn't return it
     * to auto-commit. False again after the app switched the mode ({@link #setAutoCommit}).
     * <p>
     * A failed text counts: a SET before the error in it may have run, and a session that stays in manual commit makes
     * nothing final that the user did not commit.
     */
    default boolean isManualCommitTyped() {
        return false;
    }

    /**
     * Returns to the commit mode that was there before a command changed it for its own work. When the session is lost it
     * does not fail as {@link #setAutoCommit} does: the session opened next has the mode ({@link #restoreLostSessionMode}). It
     * still fails when the switch was to commit an open transaction, which may be lost with the session; the next session
     * has the mode then too. Not after a rollback that failed: the switch to auto-commit commits what is left, so
     * such a command calls only {@link #restoreLostSessionMode}.
     */
    default void restoreAutoCommit(@NotNull DBRProgressMonitor monitor, boolean autoCommit) throws DBCException {
        setAutoCommit(monitor, autoCommit);
    }

    /**
     * When the session is gone, sets the commit mode of the session that is opened next, for a command that changed the mode
     * for its own work and could not put it back. Its transaction ended with the session, so nothing can be
     * committed by it. A session that is still there keeps its mode.
     *
     * @return false when the session is still there; nothing was changed
     */
    default boolean restoreLostSessionMode(boolean autoCommit) {
        return false;
    }

    boolean supportsSavepoints();

    DBCSavepoint setSavepoint(@NotNull DBRProgressMonitor monitor, String name)
        throws DBCException;

    void releaseSavepoint(@NotNull DBRProgressMonitor monitor, @NotNull DBCSavepoint savepoint) throws DBCException;

    void commit(@NotNull DBCSession session) throws DBCException;

    void rollback(@NotNull DBCSession session, @Nullable DBCSavepoint savepoint) throws DBCException;

    /**
     * A mark of what the other sessions of this context have run in the current transaction, for {@link #rollbackOwn}. To read
     * before the command asks whether the transaction holds anything to lose and before its own statements: a statement that
     * another session starts meanwhile then counts as run after the mark. Does not ask the database.
     *
     * @param session the command's session, or null when it is not open yet
     */
    default long getOtherWork(@Nullable DBCSession session) {
        return 0;
    }

    /**
     * Rolls back a transaction that a command began for its own statements in a session it may share with the user, unless
     * another session has worked in it since: the transaction is not the command's any more then, and the user's
     * statement would be lost with it. The question and the rollback are one step. Not for the UI thread.
     *
     * @param otherWork {@link #getOtherWork} from before the command's work
     * @return false when another session joined the transaction; nothing was rolled back
     */
    default boolean rollbackOwn(@NotNull DBCSession session, long otherWork) throws DBCException {
        rollback(session, null);
        return true;
    }

    /**
     * Keeps the statements of other sessions waiting until the hold is closed, also between the statements of this
     * session: for a command whose own changes have to be undone or committed together. If the user's statement could join
     * its transaction ({@link #rollbackOwn}), either that statement or a part of the command would end the wrong way. They wait
     * as for a running statement and can be canceled. Only for work that ends by itself, on the calling thread; not for the
     * UI thread.
     */
    @NotNull
    default ConnectionHold holdConnection(@NotNull DBCSession session) throws DBCException {
        return () -> {
        };
    }

    /**
     * {@link #holdConnection}
     */
    interface ConnectionHold extends AutoCloseable {
        @Override
        void close();
    }

    /**
     * Sets a savepoint in the open transaction for a command that reads long in the user's session: other sessions go on
     * working meanwhile, where {@link #holdConnection} would keep them waiting. The savepoint remembers whether they did, as
     * a rollback to it undoes their statements too, and as they may have ended the transaction. {@link OwnSavepoint#release}
     * must follow. Not for the UI thread.
     *
     * @param session the command's session; what runs on its thread is the command's own work
     * @throws DBException the server has no savepoints (nothing was sent), or the driver or the database set none
     */
    @NotNull
    default OwnSavepoint setOwnSavepoint(@NotNull DBCSession session) throws DBException {
        DBCSavepoint savepoint = SessionSavepoints.set(new VoidProgressMonitor(), session.getExecutionContext());
        return new OwnSavepoint() {
            @Override
            public boolean rollback() throws DBException {
                SessionSavepoints.rollback(session, savepoint);
                return false;
            }

            @Override
            public void release() throws DBException {
                SessionSavepoints.release(new VoidProgressMonitor(), savepoint);
            }
        };
    }

    /**
     * {@link #setOwnSavepoint}
     */
    interface OwnSavepoint {
        /**
         * Undoes the command's failed work. When another session has worked in the transaction since, it is rolled back to the
         * savepoint only if an error has aborted it (PostgreSQL): its work can't be kept then. Otherwise nothing is rolled back.
         *
         * @return true when statements of other sessions were undone with it: the user must be told
         */
        boolean rollback() throws DBException;

        /**
         * Removes the savepoint after the work, failed or not. It stays until the transaction ends where the driver has no
         * release, and when the user has set a savepoint since, which a release would remove too.
         */
        void release() throws DBException;
    }

    /**
     * Whether {@link #transactionEndedByStatement} must follow a COMMIT or ROLLBACK statement: in manual commit mode, and
     * while a transaction begun there is still open after a statement set auto-commit (SQL Server).
     */
    default boolean isStatementEndReported() throws DBCException {
        return !isAutoCommit();
    }

    /**
     * A COMMIT or ROLLBACK statement of the session ran without an error ({@link #isStatementEndReported}) and ended the
     * transaction in the database. Ends it in this manager too, as committed or rolled back, so that the Query Manager, the
     * transaction listeners and the transaction tracker see it ended. The default ends it with {@link #commit} or
     * {@link #rollback}.
     *
     * @param commit true after a COMMIT statement, false after a ROLLBACK statement
     */
    default void transactionEndedByStatement(@NotNull DBCSession session, boolean commit) throws DBCException {
        if (commit) {
            commit(session);
        } else {
            rollback(session, null);
        }
    }

    boolean isSupportsTransactions();

    /**
     * Returns when successful DDL becomes visible outside this transaction context.
     */
    @NotNull
    default DBCDDLTransactionBehavior getDDLTransactionBehavior() {
        return DBCDDLTransactionBehavior.AUTO;
    }

    /**
     * Whether a DDL statement commits the transaction it runs in (MySQL, Oracle), so that a rollback does not undo it.
     * {@link #getDDLTransactionBehavior} answers another question: when DDL becomes visible.
     */
    default boolean isDdlCommitting() {
        return false;
    }

    /**
     * Returns whether this manager emits successful transaction state changes to registered listeners.
     */
    default boolean supportsTransactionListeners() {
        return false;
    }

    /**
     * Registers a listener for successful transaction state changes when supported by this manager.
     */
    default void addTransactionListener(@NotNull DBCTransactionListener listener) {
    }

    /**
     * Removes a previously registered transaction listener.
     */
    default void removeTransactionListener(@NotNull DBCTransactionListener listener) {
    }
}
