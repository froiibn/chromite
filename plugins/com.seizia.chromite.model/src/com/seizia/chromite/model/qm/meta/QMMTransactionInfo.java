/*
 * DBeaver - Universal Database Manager
 * Copyright (C) 2010-2024 DBeaver Corp and others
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

package com.seizia.chromite.model.qm.meta;

import com.seizia.chromite.model.exec.DBCSavepoint;

/**
 * QM Transaction info
 *
 * 변경 이력:
 * - 2026-12-08 {@link #rollback}: 세이브포인트까지의 롤백은 트랜잭션을 닫지 않음. 수집기는 세이브포인트를 기록하지 않아 스택에 찾는
 *   세이브포인트가 없으므로 전에는 트랜잭션 전체를 "롤백됨"으로 닫았고, 표 저장의 세이브포인트 롤백 뒤 아직 열린 트랜잭션이 트랜잭션 로그의
 *   지난 트랜잭션에서 "롤백됨"으로 보였다 (앱 변경 302, docs/chromite/transactions.md "기록과 서버가 다를 때")
 * - 2026-12-27 {@link #isCommitUnanswered}: 답이 오지 않은 커밋. 끊긴 세션의 트랜잭션이 롤백으로 기록되어, 서버가 커밋한 문장도
 *   "롤백함"으로 보였다 (작업 803, docs/chromite/transactions.md "답이 오지 않은 커밋")
 */
public class QMMTransactionInfo extends QMMObject {

    private final QMMConnectionInfo connection;
    private final transient QMMTransactionInfo previous;
    private boolean committed;
    private boolean commitUnanswered;
    private final transient QMMTransactionSavepointInfo savepointStack = new QMMTransactionSavepointInfo(this, null, null, null);

    QMMTransactionInfo(QMMConnectionInfo connection, QMMTransactionInfo previous) {
        super(QMMetaObjectType.TRANSACTION_INFO);
        this.connection = connection;
        this.previous = previous;
    }

    public QMMTransactionInfo(QMMConnectionInfo connection, long openTime) {
        super(QMMetaObjectType.TRANSACTION_INFO, openTime, openTime);
        this.connection = connection;
        this.previous = null;
    }

    void commit() {
        this.committed = true;
        for (QMMTransactionSavepointInfo sp = savepointStack; sp != null; sp = sp.getPrevious()) {
            if (!sp.isClosed()) {
                // Commit all non-finished savepoints
                sp.close(true);
            }
        }
        super.close();
    }

    void commitUnanswered() {
        this.commitUnanswered = true;
    }

    void rollback(DBCSavepoint toSavepoint)
    {
        if (toSavepoint != null) {
            // The transaction goes on: only the savepoints set after it end. Savepoints that were not recorded (the
            // collector does not record them) end nothing.
            if (getSavepoint(toSavepoint) != null) {
                for (QMMTransactionSavepointInfo sp = savepointStack; sp != null && sp.getReference() != toSavepoint; sp = sp.getPrevious()) {
                    sp.close(false);
                }
            }
            return;
        }
        this.committed = false;
        for (QMMTransactionSavepointInfo sp = savepointStack; sp != null; sp = sp.getPrevious()) {
            sp.close(false);
        }
        super.close();
    }

    public QMMConnectionInfo getConnection() {
        return connection;
    }

    public QMMTransactionInfo getPrevious() {
        return previous;
    }

    public boolean isCommitted() {
        return committed;
    }

    /**
     * A commit was sent and its answer never came: when the transaction ended without {@link #isCommitted()}, it is not
     * known whether it was committed or rolled back.
     */
    public boolean isCommitUnanswered() {
        return commitUnanswered;
    }

    public QMMTransactionSavepointInfo getCurrentSavepoint()
    {
        return savepointStack;
    }

    public QMMObject getSavepoint(DBCSavepoint savepoint)
    {
        for (QMMTransactionSavepointInfo sp = this.savepointStack; sp != null; sp = sp.getPrevious()) {
            if (sp.getReference() == savepoint) {
                return sp;
            }
        }
        return null;
    }

    @Override
    public String toString()
    {
        return "TRANSACTION";
    }

    @Override
    public String getText() {
        return connection.getText();
    }

}
