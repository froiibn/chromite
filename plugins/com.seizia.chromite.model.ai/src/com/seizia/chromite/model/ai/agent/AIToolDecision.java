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

import com.seizia.chromite.model.DBPDataSourceContainer;
import org.jkiss.code.NotNull;
import org.jkiss.code.Nullable;

/**
 * Policy decision for one tool on one connection, with the rule that produced it (shown to the user and the model).
 *
 * @param other the rule of another connection that asks or blocks, or null when none does
 *
 * 변경 이력:
 * - 2026-11-07 최초 작성 (docs/chromite/ai-agent.md "설정과 판정 순서")
 * - 2026-12-29 둘째 연결의 규칙이 정한 판정({@link Other}) (작업 1231,
 *   docs/chromite/ai-agent.md "둘째 연결의 규칙")
 */
public record AIToolDecision(
    @NotNull AIToolPermission permission,
    @NotNull String reason,
    @Nullable Other other
) {
    /**
     * @param only the call's own connection would let the call run without asking
     */
    public record Other(@NotNull DBPDataSourceContainer connection, boolean only) {
    }

    AIToolDecision(@NotNull AIToolPermission permission, @NotNull String reason) {
        this(permission, reason, null);
    }
}
