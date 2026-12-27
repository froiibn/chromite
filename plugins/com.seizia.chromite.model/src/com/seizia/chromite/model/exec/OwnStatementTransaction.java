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
import com.seizia.chromite.model.qm.QMUtils;
import org.jkiss.code.NotNull;
import org.jkiss.code.Nullable;

/**
 * Ends the transaction that a command's own statement begins in the user's session, and no other.
 *
 * 설계: 수동 커밋에서는 표를 읽기만 하는 앱의 문장(실행 계획)도 트랜잭션을 연다. 문장 앞에서 트랜잭션에 잃을 것이 있는지 물어
 * ({@link QMUtils#isNothingToLose}) 없으면 그 뒤의 트랜잭션은 앱의 것이므로 끝에서 롤백한다. 있거나, 그 사이 다른 세션이 문장을
 * 실행했으면({@link DBCTransactionManager#rollbackOwn}) 사용자의 것이라 그대로 둔다. 자동 커밋에서는 아무것도 하지 않는다: 문장이 트랜잭션을
 * 남기지 않고, 열려 있으면 사용자가 BEGIN으로 연 것이다.
 *
 * 변경 이력:
 * - 2026-12-27 최초 작성: MariaDB·MySQL과 Oracle의 실행 계획이 손대지 않은 창에 트랜잭션을 남겼다 (작업 783,
 *   docs/chromite/transactions.md "앱이 통째로 롤백해도 되는 트랜잭션")
 */
public final class OwnStatementTransaction implements AutoCloseable {

    private static final Log log = Log.getLog(OwnStatementTransaction.class);

    private final DBCSession session;
    // Null when the transaction is not the command's
    @Nullable
    private final DBCTransactionManager txnManager;
    private final long otherWork;

    private OwnStatementTransaction(@NotNull DBCSession session, @Nullable DBCTransactionManager txnManager, long otherWork) {
        this.session = session;
        this.txnManager = txnManager;
        this.otherWork = otherWork;
    }

    /**
     * Before the command's statement, in the session it runs in. May ask the database; never call in the UI thread.
     */
    @NotNull
    public static OwnStatementTransaction begin(@NotNull DBCSession session) throws DBCException {
        DBCExecutionContext context = session.getExecutionContext();
        DBCTransactionManager txnManager = DBUtils.getTransactionManager(context);
        if (txnManager == null || !txnManager.isSupportsTransactions() || txnManager.isAutoCommit()) {
            return new OwnStatementTransaction(session, null, 0);
        }
        // Before the question: a statement the user starts while it is asked must count as run meanwhile
        long otherWork = txnManager.getOtherWork(session);
        return new OwnStatementTransaction(session, QMUtils.isNothingToLose(context) ? txnManager : null, otherWork);
    }

    @Override
    public void close() {
        if (txnManager == null) {
            return;
        }
        try {
            txnManager.rollbackOwn(session, otherWork);
        } catch (Throwable e) {
            log.debug("Can't end the transaction of the command's own statement", e);
        }
    }
}
