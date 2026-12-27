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
package com.seizia.chromite.model.impl.edit;

import org.jkiss.code.NotNull;
import org.jkiss.code.Nullable;
import com.seizia.chromite.model.DBUtils;
import com.seizia.chromite.model.exec.DBCException;
import com.seizia.chromite.model.exec.DBCSession;
import com.seizia.chromite.model.exec.DBCTransactionManager;

/**
 * Atomic persist action. Executed in auto-commit mode
 *
 * 변경 이력:
 * - 2026-12-27 Chromite: 수동 커밋 세션이 동작 중에 없어지면 다음 세션도 수동 커밋으로 열림({@link DBCTransactionManager#restoreAutoCommit})
 *   (작업 802, docs/chromite/transactions.md "연결이 끊긴 세션의 커밋 방식")
 */
public class SQLDatabasePersistActionAtomic extends SQLDatabasePersistAction {

    private boolean makeAtomic;
    private boolean wasTransactional = false;

    public SQLDatabasePersistActionAtomic(String title, String script) {
        this(title, script, true);
    }

    public SQLDatabasePersistActionAtomic(String title, String script, boolean makeAtomic) {
        super(title, script, false);
        this.makeAtomic = makeAtomic;
    }

    @Override
    public void beforeExecute(@NotNull DBCSession session) throws DBCException {
        super.beforeExecute(session);
        if (this.makeAtomic) {
            DBCTransactionManager txnManager = DBUtils.getTransactionManager(session.getExecutionContext());
            if (txnManager != null && txnManager.isSupportsTransactions() && !txnManager.isAutoCommit()) {
                txnManager.setAutoCommit(session.getProgressMonitor(), true);
                wasTransactional = true;
            }
        }
    }

    @Override
    public void afterExecute(@NotNull DBCSession session, @Nullable Throwable error) throws DBCException {
        super.afterExecute(session, error);
        if (wasTransactional) {
            DBCTransactionManager txnManager = DBUtils.getTransactionManager(session.getExecutionContext());
            if (txnManager != null) {
                txnManager.restoreAutoCommit(session.getProgressMonitor(), false);
            }
        }
    }

}
