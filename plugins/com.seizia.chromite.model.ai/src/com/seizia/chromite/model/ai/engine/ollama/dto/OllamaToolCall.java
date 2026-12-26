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
package com.seizia.chromite.model.ai.engine.ollama.dto;

import com.google.gson.JsonObject;
import org.jkiss.code.NotNull;
import org.jkiss.code.Nullable;
import com.seizia.chromite.model.ai.AIFunctionCall;
import com.seizia.chromite.model.ai.utils.AIFunctionArguments;

/**
 * 설계: 인수는 받은 JSON 그대로 두고 도구 호출로 바꿀 때 {@link AIFunctionArguments}가 다른 제공자와 같은 값으로 바꾼다.
 *
 * 변경 이력:
 * - 2026-12-26 인수를 Java Map 대신 JSON 객체로 받음: 객체 인수를 도구가 {@code {a=1.0}} 글자로 읽었다
 *   (작업 743, docs/chromite/ai-agent.md "도구 호출의 인수")
 */
public record OllamaToolCall(@NotNull Function function) {

    public OllamaToolCall(@NotNull AIFunctionCall functionCall) {
        this(new Function(functionCall.getFunctionName(), AIFunctionArguments.toJson(functionCall.getArguments()).getAsJsonObject()));
    }

    @NotNull
    public AIFunctionCall toFunctionCall() {
        return new AIFunctionCall(function.name(), AIFunctionArguments.fromJson(function.arguments()));
    }

    public record Function(@NotNull String name, @Nullable JsonObject arguments) {
    }
}
