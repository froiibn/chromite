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

/**
 * Result of {@link AIToolExecutor#execute}: JSON text for the model, whether it is an error, and the class the executor
 * decided for the call.
 *
 * 설계: 분류는 실행기가 정책에 넘긴 그 값을 결과에 담는다. 채팅 카드가 호출 뒤에 분류기를 다시 부르면, 분류 중에 거절된 호출에서 도구의
 * 정적 분류를 보이고 연결한 뒤 다시 정한 분류가 정책이 쓴 값과 다를 수 있었다.
 *
 * 변경 이력:
 * - 2026-11-07 최초 작성 (docs/chromite/ai-agent.md)
 * - 2026-12-15 {@code access}: 실행기가 정한 분류, 정하기 전에 거절된 호출은 null (앱 변경 345, docs/chromite/ai-agent.md "분류 배지")
 * - 2026-12-27 {@code undoScript}: 채팅 카드가 여는 되돌리기 스크립트. 글({@code text})에는 파일 이름과 행 수만 있다 (작업 767)
 *
 * @param access the class the executor decided for the call (the one the read-only check, the policy and the confirmation
 *               used); null when the call was refused before its class was decided (unknown
 *               tool or connection, missing argument, or a refusal of the tool's classifier, also when it classifies the
 *               call again after connecting)
 * @param undoScript what to tell the user about the undo script of the call, not for the model; null when there is none
 */
public record AIToolCallResult(
    @NotNull AIToolOutcome outcome,
    @Nullable AIToolAccess access,
    @NotNull String text,
    @Nullable AIToolRowChange.Outcome undoScript
) {

    public boolean isError() {
        return outcome != AIToolOutcome.SUCCESS;
    }
}
