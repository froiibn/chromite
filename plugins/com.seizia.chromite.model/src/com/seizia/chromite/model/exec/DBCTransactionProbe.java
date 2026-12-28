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

import org.jkiss.code.Nullable;

/**
 * An execution context that can ask its database what the session's transaction holds.
 *
 * 설계(docs/chromite/idle-transactions.md "트랜잭션 상태"): 쿼리 관리자의 추적기가 사용자 작업이 끝난 뒤(세션을 닫을 때, 커밋·롤백
 * 뒤) 실행 작업 스레드에서 부른다. EDT에서 부르지 않고 주기적으로 묻지도 않는다. 모델 계층은 JDBC를 모르므로 이 인터페이스만 보고,
 * JDBC 문맥이 방언의 질의({@code JDBCTransactionProbe})로 구현한다.
 *
 * 변경 이력:
 * - 2026-11-08 최초 작성 (docs/chromite/idle-transactions.md "트랜잭션 상태")
 * - 2026-12-08 {@link #isTransactionAborted}, {@link #ABORTED_COMMIT_MESSAGE}: 앱이 보내는 커밋은 드라이버가 이미 중단됐다고 아는
 *   트랜잭션에 보내지 않는다. 자동 커밋 모드의 COMMIT 문장(유휴 트랜잭션 끝내기)도 모델 계층에서 같은 판단을 쓰려고 여기에 둠.
 *   PostgreSQL은 중단된 트랜잭션의 커밋을 오류 없이 롤백으로 끝내, 앱이 커밋했다고 기록하고 보였다 (앱 변경 287,
 *   docs/chromite/transactions.md "기록과 서버가 다를 때")
 * - 2026-12-28 {@link #commitMayLeaveTransaction}: 커밋 뒤에도 트랜잭션이 남을 수 있는 DB인지. 그런 DB에서만 답을 기다리고 커밋을 되풀이한다
 *   (docs/chromite/transactions.md "중첩 트랜잭션의 커밋")
 */
public interface DBCTransactionProbe {

    /**
     * Why a commit the app was asked to send was not sent ({@link #isTransactionAborted}). English: exception text. It
     * says nothing of the transaction's state after the refusal: a caller may roll back on any failure of its own work
     * (an object editor's save does).
     */
    String ABORTED_COMMIT_MESSAGE = "Not committed: an earlier error aborted the transaction, and the database would roll it " //$NON-NLS-1$
        + "back instead of committing it. Nothing was sent. Only a rollback ends an aborted transaction."; //$NON-NLS-1$

    /**
     * Asks the database about the session's transaction. Runs a server round trip; never call in the UI thread.
     * Does not throw: a failed question is {@link DBCServerTransaction#FAILED}.
     *
     * @return the answer, or null when this database has no probe (statement classification decides instead)
     */
    @Nullable
    DBCServerTransaction probeTransaction();

    /**
     * Whether the driver already knows, without a round trip, that an error aborted the session's transaction: a commit
     * would end it with a rollback. False when the driver cannot tell. Does not throw.
     */
    default boolean isTransactionAborted() {
        return false;
    }

    /**
     * Whether a commit without an error may still leave the session in a transaction, because it ends only the innermost of
     * nested ones: only {@link #probeTransaction} tells then. False where a commit always ends the whole transaction, and
     * where the server can't be asked. No round trip.
     */
    default boolean commitMayLeaveTransaction() {
        return false;
    }
}
