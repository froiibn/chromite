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

package com.seizia.chromite.model.impl.jdbc;

/**
 * What a statement's result that is not read to its end still does on the connection
 * ({@link JDBCDataSource#getResultReading}). Decides what happens when two sessions use one connection.
 * <p>
 * 설계: 결과를 읽는 동안 연결을 어떻게 쓰는지는 드라이버마다 다르다. 한 규칙으로 모두 막으면 이미 다 받은 결과 때문에 다른 창이 기다리고,
 * 모두 두면 취소가 다른 세션의 읽기에 닿는다. 그래서 드라이버를 아는 데이터 원본이 문장마다 답한다.
 *
 * 변경 이력:
 * - 2026-12-26 새로 만듦 (작업 746, docs/chromite/transactions.md "다른 세션이 결과를 읽는 동안")
 */
public enum JDBCResultReading {
    /**
     * The driver has the whole result: nothing of it runs on the connection.
     */
    RECEIVED,
    /**
     * The driver asks the server for more rows between the statements of other sessions, and a cancel sent to the
     * connection stops what it runs at that moment. Another session's cancel is held only while its call waits for a call of
     * this read: held longer, it would never be sent, because the read can't go on while the other statement runs.
     */
    SHARED,
    /**
     * As {@link #SHARED}, but the cancel of another statement ends the read also while the read is idle (SQLite interrupts
     * every open statement; PostgreSQL aborts the transaction with its cursors). The cancel is held until the read ends or
     * is to stop too.
     */
    ENDED_BY_CANCEL,
    /**
     * The rows are still coming on the connection, and the driver loses its place when another statement runs meanwhile.
     * Statements of other sessions wait in the app until the read ends; a cancel is held until then.
     */
    EXCLUSIVE,
    /**
     * The next statement on the connection first receives the rest of the result into memory, and nothing can cancel it
     * there. That wait is taken before the statement ({@link JDBCDataSource#receiveOpenResults}). The driver's cancel
     * reaches only its own statement.
     */
    RECEIVED_BY_NEXT
}
