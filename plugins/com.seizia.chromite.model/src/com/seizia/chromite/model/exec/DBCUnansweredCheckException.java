/*
 * Chromite - Database Workbench
 * Copyright (C) 2027 Chromite contributors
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

/**
 * {@link DBCExecutionContext#checkContextAlive} waited as long as it may and the server has not answered. The session may
 * still be there: only a check that fails otherwise says that it is gone.
 *
 * 설계: 답이 없는 것과 끊긴 것은 다른 일인데 확인은 답이 없으면 살아 있다고 했다. 살았다고도 끊겼다고도 하지 않도록 따로 던지고, 무엇을 할지는
 * 부르는 쪽이 정한다: 연결 유지는 {@code UnansweredSessions}, 끊긴 세션 찾기는 {@code TransactionRecoveryGuard}.
 *
 * 변경 이력:
 * - 2027-01-02 최초 작성 (작업 1453, docs/chromite/transactions.md "답이 없는 연결 확인")
 */
public class DBCUnansweredCheckException extends DBCException {

    private static final long serialVersionUID = 1L;

    private final long checkStart;

    public DBCUnansweredCheckException(@NotNull DBCExecutionContext context, long checkStart) {
        super("The server has not answered the connection check", null, context);
        this.checkStart = checkStart;
    }

    /**
     * When the check began ({@link System#nanoTime}). A later call that finds the same check still waiting gives the same
     * value.
     */
    public long getCheckStart() {
        return checkStart;
    }
}
