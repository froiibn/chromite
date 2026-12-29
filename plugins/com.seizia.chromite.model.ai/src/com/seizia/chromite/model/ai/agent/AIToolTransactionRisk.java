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
package com.seizia.chromite.model.ai.agent;

import org.jkiss.code.NotNull;
import org.jkiss.code.Nullable;
import org.jkiss.dbeaver.DBException;

import java.util.Map;

/**
 * Optional interface of a tool implementation whose call may run in a session with an open transaction, so that the call can
 * end that transaction in a way its text does not show.
 *
 * 설계: {@link AIToolTransactionGuard}는 호출이 트랜잭션을 끝내는 경우이고 Commit / Roll back / Cancel을 묻는다. 여기서는 끝낼지 글로 알 수
 * 없으므로(실패하거나, 부른 코드가 커밋하면) 평소의 허용 질문에 한 줄을 더한다. 허용 규칙(AUTO)에서도 매번 묻고, 답할 사람이 없으면 거절한다.
 *
 * 변경 이력:
 * - 2026-12-28 최초 작성 (작업 1010, docs/chromite/ai-agent.md "공유 세션에서 실패한 문장")
 * - 2026-12-29 {@link Risk}: 부른 코드가 트랜잭션을 커밋할 수 있는 호출도 (작업 1208, docs/chromite/ai-agent.md "열린 트랜잭션을 커밋할 수 있는 호출")
 */
public interface AIToolTransactionRisk {

    enum Risk {
        /** An error of the call can undo the transaction */
        LOSS("an error of this call can undo the transaction that is open in the user's session"), //$NON-NLS-1$
        /** The call runs code that can commit the transaction */
        COMMIT("this call runs code that may commit the open transaction"), //$NON-NLS-1$
        /** Both */
        COMMIT_OR_LOSS("this call runs code that may commit the open transaction, and an error of it can undo that transaction"); //$NON-NLS-1$

        private final String reason;

        Risk(@NotNull String reason) {
            this.reason = reason;
        }

        /**
         * The reason of the question when no rule asks for one.
         */
        @NotNull
        public String getReason() {
            return reason;
        }

        /**
         * Whether the text is the reason of a question that no rule asks for.
         */
        public static boolean isReason(@NotNull String reason) {
            for (Risk risk : values()) {
                if (risk.reason.equals(reason)) {
                    return true;
                }
            }
            return false;
        }
    }

    /**
     * Called before a call that changes the database.
     *
     * @return null when no transaction is open in the session the call runs in, or the call does not put it at risk
     */
    @Nullable
    Risk findTransactionRisk(@NotNull AIToolCallContext context, @NotNull Map<String, Object> arguments) throws DBException;
}
