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
package com.seizia.chromite.model.ai.tools;

import com.google.gson.JsonElement;
import com.google.gson.JsonParser;
import org.jkiss.code.NotNull;
import org.jkiss.code.Nullable;
import com.seizia.chromite.model.ai.agent.AIToolArgumentException;
import com.seizia.chromite.model.ai.agent.AIToolExecutor;
import org.jkiss.utils.CommonUtils;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.regex.Pattern;

/**
 * Reads tool arguments. Models send numbers as strings and lists as JSON or comma-separated text; all are accepted.
 *
 * 변경 이력:
 * - 2026-11-07 최초 작성
 * - 2026-12-27 글이 없는 오류를 결과에 말로 적음({@link AIToolExecutor#getMessage}): "null"이라고 적었다 (작업 777)
 * - 2026-12-27 {@link #getCount}: 틀린 값을 기본값으로 바꾸지 않고 인수 오류로 답함 (작업 807)
 * - 2026-12-28 {@link #isNetworkPath}: 다른 컴퓨터로 갈 수 있는 경로, {@link #requireLine}: 확인 요청에 줄을 더할 수 없는 값
 *   (작업 1120, docs/chromite/ai-agent.md "묻기 전에 보지 않는 경로")
 * - 2026-12-29 {@link #getLine}, {@link #toLine}: 있어도 되고 없어도 되는 값과, 거절하지 않고 한 줄로 보이는 글 (작업 1124, docs/chromite/ai-agent.md
 *   "확인 요청의 줄")
 */
public final class AgentArgs {

    // Two slashes of either kind (a host's share, a device, a \\?\ path), the \??\ form of the last, or a URL
    private static final Pattern NETWORK_PATH = Pattern.compile("([\\\\/]{2}|\\\\\\?\\?|[A-Za-z][A-Za-z0-9+.-]+:[\\\\/]{2}).*", Pattern.DOTALL);

    // Control characters, line and paragraph separators, and the marks that turn the direction of the text after them
    private static final Pattern CONTROL_CHARACTER = Pattern.compile("[\\p{Cc}\\p{Zl}\\p{Zp}\\u202A-\\u202E\\u2066-\\u2069]");

    private AgentArgs() {
    }

    /**
     * Whether a path that the model wrote may lead to another computer, by its text. Only looking at such a path makes
     * Windows sign in to that computer, so no tool may do it before the user agreed. A mapped drive is not recognized.
     */
    public static boolean isNetworkPath(@NotNull String path) {
        return NETWORK_PATH.matcher(path.strip()).matches();
    }

    @Nullable
    public static String getString(@NotNull Map<String, Object> args, @NotNull String name) {
        Object value = args.get(name);
        if (value == null) {
            return null;
        }
        String text = value.toString();
        return text.isBlank() ? null : text;
    }

    @NotNull
    public static String require(@NotNull Map<String, Object> args, @NotNull String name) throws AIToolArgumentException {
        String value = getString(args, name);
        if (value == null) {
            throw new AIToolArgumentException("Argument '" + name + "' is required");
        }
        return value;
    }

    /**
     * {@link #getString} for a value that the question to the user shows as part of a line: a line break in it would let
     * the model write further lines of the question.
     */
    @Nullable
    public static String getLine(@NotNull Map<String, Object> args, @NotNull String name) throws AIToolArgumentException {
        String value = getString(args, name);
        if (value != null && CONTROL_CHARACTER.matcher(value).find()) {
            throw new AIToolArgumentException("Argument '" + name + "' holds a line break or control character");
        }
        return value;
    }

    /**
     * {@link #getLine} for a required argument.
     */
    @NotNull
    public static String requireLine(@NotNull Map<String, Object> args, @NotNull String name) throws AIToolArgumentException {
        require(args, name);
        return getLine(args, name);
    }

    /**
     * The text for a line of the question, with the characters that {@link #getLine} refuses written as in JSON: for values
     * that may hold them. The text of a JSON value stays the same value.
     */
    @NotNull
    public static String toLine(@NotNull String text) {
        return CONTROL_CHARACTER.matcher(text).replaceAll(match -> String.format("\\\\u%04x", (int) match.group().charAt(0)));
    }

    public static int getInt(@NotNull Map<String, Object> args, @NotNull String name, int defaultValue) {
        Object value = args.get(name);
        if (value instanceof Number number) {
            return number.intValue();
        }
        if (value != null && !value.toString().isBlank()) {
            try {
                return (int) Double.parseDouble(value.toString().trim());
            } catch (NumberFormatException e) {
                return defaultValue;
            }
        }
        return defaultValue;
    }

    /**
     * A number of rows. Anything else is refused, unlike in {@link #getInt}: the user is shown the number as the model's.
     *
     * @return null when the argument is not given
     */
    @Nullable
    public static Long getCount(@NotNull Map<String, Object> args, @NotNull String name) throws AIToolArgumentException {
        String text = getString(args, name);
        if (text == null) {
            return null;
        }
        try {
            long count = new BigDecimal(text.trim()).longValueExact();
            if (count >= 0) {
                return count;
            }
        } catch (ArithmeticException | NumberFormatException e) {
            // Refused below
        }
        throw new AIToolArgumentException("Argument '" + name + "' must be a whole number of 0 or more");
    }

    public static boolean getBoolean(@NotNull Map<String, Object> args, @NotNull String name, boolean defaultValue) {
        Object value = args.get(name);
        if (value == null || value.toString().isBlank()) {
            return defaultValue;
        }
        return CommonUtils.toBoolean(value);
    }

    /**
     * A list argument: a JSON array or comma-separated text.
     */
    @NotNull
    public static List<String> getList(@NotNull Map<String, Object> args, @NotNull String name) {
        String text = getString(args, name);
        List<String> result = new ArrayList<>();
        if (text == null) {
            return result;
        }
        String trimmed = text.trim();
        if (trimmed.startsWith("[")) {
            try {
                for (JsonElement element : JsonParser.parseString(trimmed).getAsJsonArray()) {
                    result.add(element.isJsonPrimitive() ? element.getAsString() : element.toString());
                }
                return result;
            } catch (RuntimeException e) {
                // fall back to commas
            }
        }
        for (String part : trimmed.split(",")) {
            if (!part.isBlank()) {
                result.add(part.trim());
            }
        }
        return result;
    }

    /**
     * A JSON argument (object or array), given as JSON text or already decoded by the MCP layer.
     */
    @Nullable
    public static JsonElement getJson(@NotNull Map<String, Object> args, @NotNull String name) throws AIToolArgumentException {
        Object value = args.get(name);
        if (value == null) {
            return null;
        }
        if (value instanceof JsonElement element) {
            return element;
        }
        String text = value.toString().trim();
        if (text.isEmpty()) {
            return null;
        }
        try {
            return JsonParser.parseString(text);
        } catch (RuntimeException e) {
            throw new AIToolArgumentException("Argument '" + name + "' must be JSON: " + AIToolExecutor.getMessage(e));
        }
    }
}
