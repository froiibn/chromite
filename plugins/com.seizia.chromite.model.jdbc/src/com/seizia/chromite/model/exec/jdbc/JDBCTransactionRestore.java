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
package com.seizia.chromite.model.exec.jdbc;

import com.seizia.chromite.model.DBPDataSource;
import org.jkiss.code.NotNull;
import org.jkiss.code.Nullable;

import java.sql.Connection;
import java.sql.SQLException;

/**
 * A SQL dialect whose driver keeps manual commit by beginning each transaction itself, so that a transaction a statement
 * ended leaves the database in auto-commit while the driver still says manual commit.
 *
 * 설계(docs/chromite/transactions.md "문장이 트랜잭션을 끝낸 뒤 드라이버의 BEGIN"): SQLite 드라이버(Xerial sqlite-jdbc)는 수동 커밋을
 * 클라이언트에서 흉내 낸다. 커밋·롤백 호출이 {@code commit;}/{@code rollback;} 뒤에 다음 트랜잭션의 {@code begin;}을 보내므로, 문장
 * ({@code END}, {@code COMMIT TRANSACTION}, 스크립트 작업의 {@code ROLLBACK}, Chromite Agent의 {@code COMMIT})이 트랜잭션을 끝내면
 * 아무도 {@code begin;}을 보내지 않고 뒤 문장은 하나씩 바로 커밋된다. 어느 경로의 문장이든 문맥의 실행 끝
 * ({@code JDBCExecutionContext.statementExecuteEnded})을 지나므로 거기서 방언에 묻는다. 무엇을 보내야 그 상태를 알 수 있는지는 드라이버마다
 * 다르므로 방언이 정하고, 이것을 구현하지 않은 방언(다른 모든 DB)에는 아무것도 보내지 않는다. 어느 문장이 끝냈을 수 있는지는 방언이 아니라
 * 문맥이 한곳({@code SQLTransactionEnds})에서 보낸 텍스트를 문장으로 나눠 읽는다.
 *
 * 변경 이력:
 * - 2026-12-10 최초 작성 (앱 변경 315, docs/chromite/transactions.md "문장이 트랜잭션을 끝낸 뒤 드라이버의 BEGIN")
 * - 2026-12-15 {@link #restoreTransaction}은 문장의 텍스트 대신 커밋으로 끝났는지만 받는다. 끝냈을 수 있는 문장인지는 문맥이 텍스트 전체를
 *   문장으로 나눠 판단한다: 방언이 텍스트의 첫 낱말만 보아 주석 뒤의 COMMIT을 놓쳤다 (앱 변경 352, docs/chromite/transactions.md
 *   "보낸 텍스트 안의 끝")
 * - 2026-12-26 {@link #isTransactionOpen}, {@link #keepManualCommit}: 드라이버는 자기 방식 표시를 먼저 바꾸고 {@code begin;}이나
 *   {@code commit;}을 보내므로, 그 문장이 실패하면 표시만 바뀐 채 남았다 (작업 748, docs/chromite/transactions.md "실패한 전환")
 */
public interface JDBCTransactionRestore {

    /**
     * How the statement ended the transaction.
     */
    enum End {
        /** A COMMIT (or a synonym) that succeeded */
        COMMITTED,
        /** A rollback, or an end that is not known to be a commit */
        ROLLED_BACK
    }

    /**
     * Called after a statement on the connection that may have ended the transaction left its driver execute call, before
     * another session's statement may run on the connection: a statement of the text begins with COMMIT, END or ROLLBACK,
     * the statement failed (SQLite rolls the transaction back at some errors), or its text is not known (statements a
     * Chromite Agent tool ran itself). If the connection is in manual commit and the transaction ended in the database,
     * begins a transaction again, so that the next statements are not committed by themselves. Must commit and roll back
     * nothing, and must not throw.
     *
     * @param committed whether the statement succeeded and every statement of its text that may end the transaction is a
     *                  commit (COMMIT, END)
     * @return how the transaction ended when one was begun again; null when the transaction was not ended (or the
     * connection is in auto-commit)
     */
    @Nullable
    End restoreTransaction(
        @NotNull DBPDataSource dataSource,
        @NotNull Connection connection,
        boolean committed
    );

    /**
     * Whether the connection, in auto-commit, has a transaction that a statement (BEGIN) began. Asked before the driver is
     * switched to manual commit: it takes manual commit first and sends its BEGIN then, which fails inside the
     * transaction, and going back to auto-commit would commit it. Asked too after a failed statement, which may have
     * ended the transaction. Must leave the transaction as it is.
     *
     * @return false also for a driver that does not begin transactions itself
     */
    boolean isTransactionOpen(@NotNull DBPDataSource dataSource, @NotNull Connection connection) throws SQLException;

    /**
     * Called after a switch to auto-commit failed: the driver may already say auto-commit while the transaction its commit
     * could not end is still open. Puts the driver back to manual commit. Must commit and roll back nothing, and must not
     * throw.
     */
    void keepManualCommit(@NotNull DBPDataSource dataSource, @NotNull Connection connection);
}
