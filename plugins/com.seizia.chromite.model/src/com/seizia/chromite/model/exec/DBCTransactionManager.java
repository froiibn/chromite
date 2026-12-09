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
 */
public interface DBCTransactionManager {
    DBPTransactionIsolation getTransactionIsolation() throws DBCException;

    void setTransactionIsolation(@NotNull DBRProgressMonitor monitor, @NotNull DBPTransactionIsolation transactionIsolation) throws DBCException;

    boolean isAutoCommit() throws DBCException;

    void setAutoCommit(@NotNull DBRProgressMonitor monitor, boolean autoCommit) throws DBCException;

    boolean supportsSavepoints();

    DBCSavepoint setSavepoint(@NotNull DBRProgressMonitor monitor, String name)
        throws DBCException;

    void releaseSavepoint(@NotNull DBRProgressMonitor monitor, @NotNull DBCSavepoint savepoint) throws DBCException;

    void commit(@NotNull DBCSession session) throws DBCException;

    void rollback(@NotNull DBCSession session, @Nullable DBCSavepoint savepoint) throws DBCException;

    /**
     * A COMMIT or ROLLBACK statement of the session ran without an error in manual commit mode and ended the transaction in
     * the database. Ends it in this manager too, as committed or rolled back, so that the Query Manager, the transaction
     * listeners and the transaction tracker see it ended. The default ends it with {@link #commit} or {@link #rollback}.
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
