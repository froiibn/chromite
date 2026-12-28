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

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.google.gson.JsonPrimitive;
import org.jkiss.code.NotNull;
import org.jkiss.code.Nullable;
import com.seizia.chromite.Log;
import com.seizia.chromite.model.DBPDataSourceContainer;
import com.seizia.chromite.model.ai.AIFunctionDescriptor;
import com.seizia.chromite.model.ai.AITextUtils;

import java.io.BufferedReader;
import java.io.FileNotFoundException;
import java.io.IOException;
import java.io.InputStreamReader;
import java.io.RandomAccessFile;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.nio.file.StandardOpenOption;
import java.time.OffsetDateTime;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.function.UnaryOperator;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Audit log of every agent tool call (allowed or not): {@code <workspace>/.metadata/chromite-ai/audit.jsonl}.
 *
 * 설계:
 * <ul>
 *     <li>한 호출 = JSON 한 줄 덧붙이기. 앱이 비정상 종료되어도 그때까지의 기록이 남고, 파일 전체를 다시 쓰지 않는다
 *     (Swing 쿼리 기록 {@code QueryHistory}와 같은 방식).</li>
 *     <li>10 MB를 넘으면 {@code audit.1.jsonl}로 바꾸고 새로 시작한다. 하나만 보관해 디스크를 무한히 쓰지 않는다.</li>
 *     <li>이름이 비밀인 인수는 {@link #maskSecrets}로 지운다. 확인 요청에도 같은 함수를 쓴다. 문장에 적힌 비밀번호는 기록에서만 가린다
 *     ({@link AISecretMask#maskStatements}): 확인 창은 사용자가 허락할 문장을 그대로 보여야 한다.</li>
 *     <li>트랜잭션 질문에 Commit / Roll back으로 답했으면 그 답을 {@code transactionsBeforeCall}로 남긴다. 그런 호출의 정책 판정은 대개
 *     AUTO라, 이것이 없으면 사용자가 물음을 받고 무엇을 골랐는지 기록에 없다.</li>
 * </ul>
 *
 * 변경 이력:
 * - 2026-11-07 최초 작성 (docs/chromite/ai-agent.md "감사 기록")
 * - 2026-11-08 트랜잭션 질문의 답(transactionsBeforeCall)을 기록함 (docs/chromite/ai-agent.md "실제 API 확인")
 * - 2026-11-15 {@code tool}은 지금 도구 ID이고, 옛 ID로 부른 호출은 {@code calledAs}, 합친 도구의 호출은 {@code operation}을 함께 남김.
 *   예전 기록(옛 ID)은 그대로 읽힌다: 형식은 필드를 더했을 뿐이다 (docs/chromite/ai-agent.md "감사 기록")
 * - 2026-12-04 {@code calledAs}를 더 쓰지 않음: 26.2.0에서 옛 ID로 부를 수 없다. 그 필드가 있는 예전 기록은 그대로 읽힌다
 * - 2026-12-15 분류를 정하기 전에 거절된 호출의 기록에는 {@code access}가 없다. 전에는 도구의 정적 분류(모르는 도구는 READ)를 적었다
 *   (앱 변경 345, docs/chromite/ai-agent.md "감사 기록")
 * - 2026-12-21 2,000자를 넘는 인수를 두 반쪽 문자 사이에서 자르지 않음({@link AITextUtils#characterEnd}). 반쪽이 남으면 기록 줄을 UTF-8로
 *   쓰지 못해 그 호출의 기록이 통째로 빠졌다 (결함 654, docs/chromite/ai-agent.md "감사 기록")
 * - 2026-12-27 호출의 되돌리기 스크립트({@code undoScript}: 파일 이름과 행 수)를 기록함 (작업 767, docs/chromite/undo-script.md "Chromite Agent")
 * - 2026-12-27 인수의 문장에 적힌 비밀번호를 가림: {@code runSql}의 {@code CREATE USER ... IDENTIFIED BY}가 그대로 남았다 (결함 811,
 *   docs/chromite/ai-agent.md "문장에 적힌 비밀번호 가리기")
 * - 2026-12-27 객체와 목록 안의 비밀 이름도 가림: 채팅과 MCP는 객체와 목록을 JSON 글로 넘기는데 글은 이름을 보지 않아, {@code insertRows}의
 *   {@code rows}와 {@code updateRows}의 {@code values}에 든 비밀번호가 기록과 확인 창의 인수에 그대로 남았다 (결함 813,
 *   docs/chromite/ai-agent.md "감사 기록")
 * - 2026-12-27 {@link #readChanges}: 쿼리 기록의 목록과 내보내기가 에이전트의 변경을 읽음 (작업 810, docs/chromite/ai-agent.md "감사 기록")
 * - 2026-12-28 깨진 바이트는 그 줄에서만 잃음. 전에는 글자 하나가 깨지면 {@link #readRecent}는 비고 {@link #readChanges}는 그 뒤를 잃었다
 *   (작업 1133, docs/chromite/ai-agent.md "감사 기록")
 * - 2026-12-28 앞서 죽은 앱이 자른 줄 뒤에는 새 줄에서 시작함({@link #lineEndKnown}). 전에는 첫 호출이 잘린 줄에 붙어 둘 다 목록에서 빠졌다
 *   (작업 1136, docs/chromite/ai-agent.md "감사 기록")
 */
public final class AIToolAuditLog {

    private static final Log log = Log.getLog(AIToolAuditLog.class);

    public static final String FILE_NAME = "audit.jsonl"; //$NON-NLS-1$
    private static final String OLD_FILE_NAME = "audit.1.jsonl"; //$NON-NLS-1$
    private static final long MAX_FILE_SIZE = 10L * 1024 * 1024;
    private static final int MAX_ARGUMENT_CHARS = 2000;
    private static final String MASK = "***"; //$NON-NLS-1$
    private static final String[] SECRET_NAME_PARTS = {"password", "secret", "token", "key", "credential", "pwd"}; //$NON-NLS-1$

    // The SQL of runSql and runScript
    private static final List<String> STATEMENT_ARGUMENTS = List.of("sql", "script"); //$NON-NLS-1$ //$NON-NLS-2$

    // "name": in JSON text that cannot be read
    private static final Pattern JSON_NAME = Pattern.compile("[\"']([^\"'\\\\]{1,200}+)[\"']\\s*+:"); //$NON-NLS-1$

    private static final Gson GSON = new Gson();
    private static final Gson ARGUMENT_GSON = new GsonBuilder().serializeNulls().disableHtmlEscaping().create();
    private static final AIToolAuditLog instance = new AIToolAuditLog();

    /**
     * One audit record.
     */
    public record Entry(
        @NotNull String time,
        @NotNull AIToolClient client,
        @NotNull String tool,
        @Nullable String operation,
        @Nullable AIToolAccess access,
        @Nullable String connectionId,
        @Nullable String connectionName,
        @NotNull Map<String, Object> arguments,
        @Nullable AIToolPermission permission,
        @Nullable String reason,
        @NotNull AIToolOutcome outcome,
        long durationMs,
        @Nullable String error,
        @Nullable String transactionAction,
        int transactionCount,
        @Nullable AIToolRowChange.Outcome undoScript
    ) {
        @NotNull
        JsonObject toJson() {
            JsonObject json = new JsonObject();
            json.addProperty("time", time);
            json.addProperty("client", client.name());
            json.addProperty("tool", tool);
            if (operation != null) {
                json.addProperty("operation", operation);
            }
            if (access != null) {
                json.addProperty("access", access.name());
            }
            if (connectionId != null) {
                json.addProperty("connectionId", connectionId);
                json.addProperty("connectionName", connectionName);
            }
            json.add("arguments", GSON.toJsonTree(arguments));
            if (permission != null) {
                json.addProperty("permission", permission.name());
            }
            if (reason != null) {
                json.addProperty("reason", reason);
            }
            json.addProperty("outcome", outcome.name());
            json.addProperty("durationMs", durationMs);
            if (error != null) {
                json.addProperty("error", error);
            }
            if (transactionAction != null) {
                JsonObject transactions = new JsonObject();
                transactions.addProperty("action", transactionAction);
                transactions.addProperty("count", transactionCount);
                json.add(AIToolExecutor.RESULT_TRANSACTIONS_BEFORE_CALL, transactions);
            }
            AIToolExecutor.addUndoScript(json, undoScript);
            return json;
        }
    }

    /**
     * A call that changed a database or may have.
     *
     * @param time      when it ended (epoch milliseconds)
     * @param statement the call's SQL, or the tool with its arguments; masked and cut as the log has it
     */
    public record Change(
        long time,
        @NotNull AIToolClient client,
        @NotNull String connectionId,
        @Nullable String connectionName,
        @NotNull String statement,
        @NotNull AIToolOutcome outcome,
        long durationMs,
        @Nullable String error
    ) {
    }

    // Whether the file is known to end with a whole line: looked at for the first call of the run, and again after a failed write
    private boolean lineEndKnown;

    private AIToolAuditLog() {
    }

    @NotNull
    public static AIToolAuditLog getInstance() {
        return instance;
    }

    @NotNull
    public Path getFile() {
        return AIAgentServices.getAgentFolder().resolve(FILE_NAME);
    }

    /**
     * Builds an entry with the current time and masked arguments.
     *
     * @param tool              the tool id
     * @param operation         the operation of a merged tool's call, or null
     * @param access            the class the executor decided, or null when the call was refused before it was decided
     * @param transactionAction the user's answer to a transaction question, carried out before the call
     *                          ({@code COMMITTED} or {@code ROLLED_BACK}), or null when there was no such question
     * @param transactionCount  number of uncommitted transactions that answer ended
     * @param undoScript        the undo script of the call, or null
     */
    @NotNull
    public static Entry newEntry(
        @NotNull AIToolClient client,
        @NotNull String tool,
        @Nullable String operation,
        @Nullable AIToolAccess access,
        @Nullable DBPDataSourceContainer connection,
        @NotNull Map<String, Object> arguments,
        @Nullable AIToolDecision decision,
        @NotNull AIToolOutcome outcome,
        long durationMs,
        @Nullable String error,
        @Nullable String transactionAction,
        int transactionCount,
        @Nullable AIToolRowChange.Outcome undoScript
    ) {
        return new Entry(
            OffsetDateTime.now().format(DateTimeFormatter.ISO_OFFSET_DATE_TIME),
            client,
            tool,
            operation,
            access,
            connection == null ? null : connection.getId(),
            connection == null ? null : connection.getName(),
            maskSecrets(maskStatements(arguments)),
            decision == null ? null : decision.permission(),
            decision == null ? null : decision.reason(),
            outcome,
            durationMs,
            error,
            transactionAction,
            transactionCount,
            undoScript
        );
    }

    public synchronized void append(@NotNull Entry entry) {
        Path file = getFile();
        try {
            Files.createDirectories(file.getParent());
            if (Files.exists(file) && Files.size(file) > MAX_FILE_SIZE) {
                Files.move(file, file.resolveSibling(OLD_FILE_NAME), StandardCopyOption.REPLACE_EXISTING);
            }
            String start = lineEndKnown || !endsInsideLine(file) ? "" : "\n"; //$NON-NLS-1$ //$NON-NLS-2$
            lineEndKnown = false;
            Files.writeString(file, start + GSON.toJson(entry.toJson()) + "\n", StandardCharsets.UTF_8, //$NON-NLS-1$
                StandardOpenOption.CREATE, StandardOpenOption.APPEND);
            lineEndKnown = true;
        } catch (IOException e) {
            log.warn("Can't write the AI tool audit log " + file, e);
        }
    }

    // A crash or a full disk may have cut the last line. True also when the end can't be read: an empty line does no harm
    private static boolean endsInsideLine(@NotNull Path file) {
        try (RandomAccessFile access = new RandomAccessFile(file.toFile(), "r")) { //$NON-NLS-1$
            if (access.length() == 0) {
                return false;
            }
            access.seek(access.length() - 1);
            return access.read() != '\n';
        } catch (FileNotFoundException e) {
            return Files.exists(file);
        } catch (IOException e) {
            return true;
        }
    }

    /**
     * The newest records first, as JSON objects (for an audit page).
     */
    @NotNull
    public synchronized List<JsonObject> readRecent(int limit) {
        Path file = getFile();
        List<JsonObject> result = new ArrayList<>();
        if (!Files.exists(file)) {
            return result;
        }
        try (BufferedReader reader = newReader(file)) {
            List<String> lines = new ArrayList<>();
            for (String line = reader.readLine(); line != null; line = reader.readLine()) {
                lines.add(line);
            }
            for (int i = lines.size() - 1; i >= 0 && result.size() < limit; i--) {
                String line = lines.get(i).trim();
                if (line.isEmpty()) {
                    continue;
                }
                try {
                    JsonElement element = JsonParser.parseString(line);
                    if (element.isJsonObject()) {
                        result.add(element.getAsJsonObject());
                    }
                } catch (RuntimeException e) {
                    // A torn last line after a crash: skip it
                    log.debug("Skipping a broken audit line");
                }
            }
        } catch (IOException e) {
            log.warn("Can't read the AI tool audit log " + file, e);
        }
        return result;
    }

    /**
     * The calls that ran and are no reads, in both files, oldest first. Refused and denied calls changed nothing and are
     * left out, and so are tools that write no database.
     */
    @NotNull
    public synchronized List<Change> readChanges() {
        Path file = getFile();
        List<Change> result = new ArrayList<>();
        for (Path part : List.of(file.resolveSibling(OLD_FILE_NAME), file)) {
            if (!Files.exists(part)) {
                continue;
            }
            try (BufferedReader reader = newReader(part)) {
                for (String line = reader.readLine(); line != null; line = reader.readLine()) {
                    try {
                        Change change = readChange(line);
                        if (change != null) {
                            result.add(change);
                        }
                    } catch (RuntimeException e) {
                        // A torn line after a crash, or a value of another version
                        log.debug("Skipping an audit line that cannot be read");
                    }
                }
            } catch (IOException e) {
                log.warn("Can't read the AI tool audit log " + part, e);
            }
        }
        return result;
    }

    // Not Files.newBufferedReader: it ends at the first damaged byte, and the calls after it would be missing
    @NotNull
    private static BufferedReader newReader(@NotNull Path file) throws IOException {
        return new BufferedReader(new InputStreamReader(Files.newInputStream(file), StandardCharsets.UTF_8));
    }

    @Nullable
    private static Change readChange(@NotNull String line) {
        if (line.isBlank() || !(JsonParser.parseString(line) instanceof JsonObject json) || !json.has("access") || !json.has("connectionId")
            || !AIToolAccess.valueOf(json.get("access").getAsString()).isWrite()) {
            return null;
        }
        AIToolOutcome outcome = AIToolOutcome.valueOf(json.get("outcome").getAsString());
        if (outcome != AIToolOutcome.SUCCESS && outcome != AIToolOutcome.ERROR && outcome != AIToolOutcome.CANCELED) {
            return null;
        }
        String toolId = json.get("tool").getAsString();
        AIFunctionDescriptor tool = AIToolCatalog.getTool(toolId);
        if (tool != null && tool.getWrites() != AIToolWrites.DATABASE) {
            return null;
        }
        return new Change(
            OffsetDateTime.parse(json.get("time").getAsString()).toInstant().toEpochMilli(),
            AIToolClient.valueOf(json.get("client").getAsString()),
            json.get("connectionId").getAsString(),
            getText(json, "connectionName"),
            getStatement(toolId, json),
            outcome,
            json.get("durationMs").getAsLong(),
            getText(json, "error"));
    }

    @NotNull
    private static String getStatement(@NotNull String toolId, @NotNull JsonObject json) {
        JsonObject arguments = json.has("arguments") ? json.getAsJsonObject("arguments") : new JsonObject();
        for (String name : STATEMENT_ARGUMENTS) {
            String text = getText(arguments, name);
            if (text != null) {
                return text;
            }
        }
        JsonObject others = arguments.deepCopy();
        others.remove("connection");
        return toolId + " " + ARGUMENT_GSON.toJson(others);
    }

    @Nullable
    private static String getText(@NotNull JsonObject json, @NotNull String name) {
        return json.get(name) instanceof JsonPrimitive value ? value.getAsString() : null;
    }

    // Before the long ones are cut: a cut statement may have lost what tells its password
    @NotNull
    private static Map<String, Object> maskStatements(@NotNull Map<String, Object> arguments) {
        Map<String, Object> result = new LinkedHashMap<>();
        arguments.forEach((name, value) -> result.put(name, maskValue(value, AISecretMask::maskStatements, AISecretMask::maskJson)));
        return result;
    }

    /**
     * A copy of the arguments with secret-looking names masked, also the ones inside objects and lists, and long strings cut.
     */
    @NotNull
    public static Map<String, Object> maskSecrets(@NotNull Map<String, Object> arguments) {
        Map<String, Object> result = new LinkedHashMap<>();
        for (Map.Entry<String, Object> e : arguments.entrySet()) {
            Object value = isSecretName(e.getKey()) ? MASK
                : maskValue(e.getValue(), AIToolAuditLog::maskBrokenJson, AIToolAuditLog::maskNames);
            result.put(e.getKey(), value instanceof String text ? cut(text) : value);
        }
        return result;
    }

    /**
     * An argument with one of the masks applied. The chat and the MCP server hand objects and lists over as JSON text, which is
     * read for the mask and stays as it was written when there is nothing to mask in it.
     */
    @Nullable
    private static Object maskValue(@Nullable Object value, @NotNull UnaryOperator<String> maskText, @NotNull UnaryOperator<JsonElement> maskJson) {
        if (value instanceof String text) {
            JsonElement json = parseJson(text);
            if (json == null) {
                return maskText.apply(text);
            }
            String before = ARGUMENT_GSON.toJson(json);
            String masked = ARGUMENT_GSON.toJson(maskJson.apply(json));
            return masked.equals(before) ? text : masked;
        }
        if (value instanceof Map<?, ?> || value instanceof Iterable<?>) {
            return maskJson.apply(ARGUMENT_GSON.toJsonTree(value));
        }
        return value;
    }

    // An object or a list; null for any other text, and for JSON that cannot be read
    @Nullable
    private static JsonElement parseJson(@NotNull String text) {
        if (!isJsonLike(text)) {
            return null;
        }
        try {
            return JsonParser.parseString(text);
        } catch (RuntimeException e) {
            return null;
        }
    }

    private static boolean isJsonLike(@NotNull String text) {
        String start = text.stripLeading();
        return start.startsWith("{") || start.startsWith("["); //$NON-NLS-1$ //$NON-NLS-2$
    }

    @NotNull
    private static JsonElement maskNames(@NotNull JsonElement value) {
        if (value.isJsonObject()) {
            for (Map.Entry<String, JsonElement> member : value.getAsJsonObject().entrySet()) {
                member.setValue(isSecretName(member.getKey()) ? new JsonPrimitive(MASK) : maskNames(member.getValue()));
            }
        } else if (value.isJsonArray()) {
            JsonArray array = value.getAsJsonArray();
            for (int i = 0; i < array.size(); i++) {
                array.set(i, maskNames(array.get(i)));
            }
        } else if (value.isJsonPrimitive() && value.getAsJsonPrimitive().isString()) {
            String text = value.getAsString();
            return text.length() > MAX_ARGUMENT_CHARS ? new JsonPrimitive(cut(text)) : value;
        }
        return value;
    }

    // JSON the model wrote wrong, which the tool refuses: where the value of a secret name ends is not certain, so the rest goes
    @NotNull
    private static String maskBrokenJson(@NotNull String text) {
        if (isJsonLike(text)) {
            Matcher name = JSON_NAME.matcher(text);
            while (name.find()) {
                if (isSecretName(name.group(1))) {
                    return text.substring(0, name.end()) + MASK;
                }
            }
        }
        return text;
    }

    @NotNull
    private static String cut(@NotNull String text) {
        return text.length() <= MAX_ARGUMENT_CHARS ? text
            : text.substring(0, AITextUtils.characterEnd(text, MAX_ARGUMENT_CHARS)) + "... (" + text.length() + " chars)"; //$NON-NLS-1$ //$NON-NLS-2$
    }

    private static boolean isSecretName(@NotNull String name) {
        String lower = name.toLowerCase(Locale.ROOT);
        for (String part : SECRET_NAME_PARTS) {
            // "key" alone would hit legitimate arguments such as keyColumns or the row key of updateRows
            if (part.equals("key")) { //$NON-NLS-1$
                if (lower.equals("apikey") || lower.endsWith("_key") && !lower.equals("row_key") || lower.equals("privatekey")) { //$NON-NLS-1$ //$NON-NLS-2$ //$NON-NLS-3$ //$NON-NLS-4$
                    return true;
                }
            } else if (lower.contains(part)) {
                return true;
            }
        }
        return false;
    }
}
