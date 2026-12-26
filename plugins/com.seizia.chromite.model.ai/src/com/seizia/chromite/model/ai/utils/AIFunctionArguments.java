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
package com.seizia.chromite.model.ai.utils;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.google.gson.JsonPrimitive;
import com.seizia.chromite.model.ai.AITextUtils;
import org.jkiss.code.NotNull;
import org.jkiss.code.Nullable;
import org.jkiss.dbeaver.DBException;
import org.jkiss.utils.CommonUtils;

import java.util.LinkedHashMap;
import java.util.Map;

/**
 * Arguments of a model's tool call as the tools take them, the same for every provider.
 *
 * 설계: 도구는 글자, 정수(Long), 소수(Double), 불리언, null을 받고, 객체와 배열은 JSON 글자로 받는다(도구가 스스로 해석한다, 예: insertRows의
 * 행). 제공자마다 따로 바꾸면 같은 호출이 제공자에 따라 다르게 돌기 때문에 모든 제공자가 여기를 지난다. 객체를 Java Map·List로 넘기면 도구가 그
 * {@code toString()}({@code {id=7.0, v=x, id=9}})을 읽어 거절하거나 다른 값으로 읽는다. JSON 글자에는 null을 남긴다(열을 NULL로 바꾸라는 뜻).
 *
 * 변경 이력:
 * - 2026-12-26 최초 작성: Anthropic·Chat Completions의 같은 코드 둘을 합치고 OpenAI·Ollama·Copilot도 씀. OpenAI·Ollama의 insertRows가
 *   모델이 준 것과 다른 값을 넣었고, 나머지는 객체 안의 null을 버렸다 (작업 743, docs/chromite/ai-agent.md "도구 호출의 인수")
 */
public final class AIFunctionArguments {

    private static final Gson GSON = new GsonBuilder().serializeNulls().disableHtmlEscaping().create();
    private static final int MAX_ERROR_TEXT = 200;

    private AIFunctionArguments() {
    }

    /**
     * The arguments of a call whose provider sends them as JSON text; empty for no text and for {@code null}.
     *
     * @param functionName the tool's name, for the error
     */
    @NotNull
    public static Map<String, Object> parse(@NotNull String functionName, @Nullable String json) throws DBException {
        if (CommonUtils.isEmptyTrimmed(json)) {
            return new LinkedHashMap<>();
        }
        JsonElement parsed;
        try {
            parsed = JsonParser.parseString(json);
        } catch (RuntimeException e) {
            throw new DBException("The model returned arguments of tool '" + functionName + "' that are not JSON: " +
                json.substring(0, AITextUtils.characterEnd(json, Math.min(json.length(), MAX_ERROR_TEXT))));
        }
        if (parsed.isJsonNull()) {
            return new LinkedHashMap<>();
        }
        if (!parsed.isJsonObject()) {
            throw new DBException("The model returned arguments of tool '" + functionName + "' that are not a JSON object");
        }
        return fromJson(parsed.getAsJsonObject());
    }

    /**
     * The arguments of a call whose provider sends them as a JSON object.
     */
    @NotNull
    public static Map<String, Object> fromJson(@Nullable JsonObject json) {
        Map<String, Object> arguments = new LinkedHashMap<>();
        if (json != null) {
            for (Map.Entry<String, JsonElement> e : json.entrySet()) {
                arguments.put(e.getKey(), toJava(e.getValue()));
            }
        }
        return arguments;
    }

    /**
     * JSON of a value with its nulls.
     */
    @NotNull
    public static JsonElement toJson(@Nullable Object value) {
        return GSON.toJsonTree(value);
    }

    @Nullable
    private static Object toJava(@NotNull JsonElement value) {
        if (value.isJsonNull()) {
            return null;
        }
        if (value instanceof JsonPrimitive primitive) {
            if (primitive.isBoolean()) {
                return primitive.getAsBoolean();
            }
            if (primitive.isNumber()) {
                Number number = primitive.getAsNumber();
                double d = number.doubleValue();
                return d == Math.rint(d) && Math.abs(d) < Long.MAX_VALUE ? (Object) number.longValue() : (Object) d;
            }
            return primitive.getAsString();
        }
        return GSON.toJson(value);
    }
}
