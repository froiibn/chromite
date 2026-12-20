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
import com.google.gson.Strictness;
import com.google.gson.stream.JsonReader;
import com.google.gson.stream.JsonToken;
import org.jkiss.code.NotNull;
import org.jkiss.code.Nullable;
import org.jkiss.dbeaver.DBException;
import com.seizia.chromite.Log;
import com.seizia.chromite.model.DBPDataSourceContainer;
import com.seizia.chromite.model.ai.AIFunction;
import com.seizia.chromite.model.ai.AIFunctionContext;
import com.seizia.chromite.model.ai.AIFunctionDescriptor;
import com.seizia.chromite.model.ai.AIFunctionParameter;
import com.seizia.chromite.model.ai.AIFunctionResult;
import com.seizia.chromite.model.ai.engine.AIDatabaseContext;
import com.seizia.chromite.model.runtime.DBRProgressMonitor;
import org.jkiss.utils.CommonUtils;

import java.io.IOException;
import java.io.StringReader;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Consumer;

/**
 * The single entry point that runs an agent tool for the chat or the MCP server.
 *
 * 설계: 정책·확인·감사를 한 곳에 둬야 채팅과 MCP가 같은 규칙을 지킨다(docs/chromite/ai-agent.md "구조"). 순서:
 * <ol>
 *     <li>도구와 연결 찾기(없거나 모호하면 INVALID). {@code connection}이 비어 있으면 채팅의 현재 연결.</li>
 *     <li>필수 인수 검사.</li>
 *     <li>실제 분류 = 정적 분류와 {@link AIToolAccessClassifier} 결과 중 높은 것.</li>
 *     <li>읽기 전용 연결 + DB를 바꾸는 도구 → READ_ONLY. 정책으로 바꿀 수 없게 정책보다 먼저 본다.</li>
 *     <li>{@link AIToolPolicy#resolve}: BLOCKED면 끝, CONFIRM이면 미리 보기를 만들어 확인 처리기에 묻는다. 처리기가 없으면 거부.</li>
 *     <li>분류가 연결의 데이터 소스 없이 정해졌으면({@link AIToolCallContext#isDecidedWithoutDataSource}: 연결이 열리지 않아 방언과 읽기 전용
 *     판단을 묻지 못함) 정책이 실행을 허락한 뒤 연결하고 다시 분류한다. 올라갔으면 실행하지 않고 위의 읽기 전용 연결 검사·정책·확인을 새 분류로
 *     다시 지나고, 같거나 낮으면 처음 판정대로 실행한다. 그래서 호출은 정책이 정한 분류보다 높게 실행되지 않고, 연결하지 않은 연결의 진짜 읽기는
 *     새 질문 없이 실행된다. 도구마다가 아니라 여기서 한 번 한다(docs/chromite/ai-agent.md "권한 분류를 정하는 때").</li>
 *     <li>트랜잭션 안전(사용자 규칙 2026-11-07): {@link AIToolTransactionGuard}가 이 호출로 끝날 커밋 안 된 트랜잭션을 찾으면, AUTO여도
 *     Commit / Roll back / Cancel을 묻고 답대로 처리한 뒤에만 실행한다. 처리한 내용은 결과 JSON의
 *     {@value #RESULT_TRANSACTIONS_BEFORE_CALL}로 덧붙인다. 도구는 답과 상관없이 실행되므로(1단계 계약) 이것이 없으면 모델과 채팅 카드가
 *     커밋인지 롤백인지 알 수 없다.</li>
 *     <li>실행, 결과를 엄격한 JSON으로({@link #toStrictJson}), 결과 크기 한도, 감사 기록. 거부·막힘도 기록한다.</li>
 * </ol>
 * 실패는 예외가 아니라 {@link AIToolCallResult}의 오류 JSON으로 돌려준다. 모델이 오류를 읽고 다른 방법을 고를 수 있어야 하기 때문이다.
 * 도구가 예외를 담은 결과를 돌려주면(무언가 한 뒤의 실패, 예: 배치 중간의 SQL 오류) 그 예외가 오류이고 결과 값은 도구가 한 일이다.
 * 감사 기록의 {@code error}, 오류 JSON의 {@code error}(채팅 카드가 보이는 글)는 같은 요약이고, 오류 JSON에 도구가 한 일을 붙인다.
 *
 * 변경 이력:
 * - 2026-11-07 최초 작성
 * - 2026-11-07 트랜잭션 질문의 Commit/Roll back 답을 결과에 남김({@value #RESULT_TRANSACTIONS_BEFORE_CALL}): 롤백으로 답한
 *   {@code commitTransaction}이 커밋과 같은 "완료"로만 보이던 것(docs/chromite/ai-agent.md "트랜잭션 안전")
 * - 2026-11-08 도구의 진행 상황을 받을 수신자를 넘기는 {@code execute}(채팅 카드에 백업·복원 진행 표시)
 * - 2026-11-08 트랜잭션 질문의 Commit/Roll back 답을 감사 기록에도 남김(docs/chromite/ai-agent.md "실제 API 확인")
 * - 2026-11-08 확인 요청에 미리 보기 종류를 넣음(쿼리 창 글 고치기, docs/chromite/ai-agent.md "편집기 도구")
 * - 2026-11-12 예외를 담은 도구 결과: 오류는 예외의 글, 결과 값(도구가 한 일)은 오류 JSON에 붙임. 전에는 결과 값 전체를 오류 글로 썼다
 *   (docs/chromite/ai-agent.md "배치의 부분 실패")
 * - 2026-11-12 그 오류 JSON이 너무 길면 큰 멤버(행 데이터)만 줄임. 글 전체를 자르면 뒤에 있는 ranAfterError·트랜잭션 상태가 사라졌다
 *   (docs/chromite/ai-agent.md "배치의 부분 실패" 자르기)
 * - 2026-11-15 옛 도구 ID·인수 이름을 맨 먼저 지금 도구·인수로 바꿈({@code AIToolCatalog.resolveCall}). 분류·정책·확인·감사는 지금 도구로 하고,
 *   감사 기록에 부른 옛 ID({@code calledAs})와 합친 도구의 작업({@code operation})을 남김 (docs/chromite/ai-agent.md "별칭")
 * - 2026-11-15 읽기 전용 연결 검사가 호출마다 쓰는 대상({@link AIToolWritesClassifier})을 봄: 합친 백업 도구의 덤프는 이 컴퓨터의 파일만 쓴다
 * - 2026-12-04 옛 도구 ID·인수 이름 바꾸기와 감사 기록의 {@code calledAs}를 지움(26.2.0): 옛 ID는 "Unknown tool"(INVALID), 옛 인수 이름은
 *   도구의 인수가 아니다 (docs/chromite/ai-agent.md "별칭")
 * - 2026-12-14 연결하지 않은 연결에서 데이터 소스 없이 정한 분류를 연결한 뒤 다시 정하고, 올라가면 정책·확인을 다시 지남(앱 변경 339).
 *   {@code runLibraryQuery}·{@code getActualPlan}이 READ(자동 실행)로 판정된 뒤 도구 안에서 연결해 시퀀스를 진행하는 문장을 묻지 않고
 *   실행했다 (docs/chromite/ai-agent.md "권한 분류를 정하는 때")
 * - 2026-12-15 정한 분류를 결과({@link AIToolCallResult#access})에 담고, 분류를 정하기 전에 거절된 호출(모르는 도구·연결, 빠진 인수,
 *   분류기의 거절, 연결한 뒤 다시 분류하다 거절된 호출 포함)은 결과와 감사 기록에 분류가 없다. 전에는 도구의 정적 분류(모르는 도구는
 *   READ)나 데이터 소스 없이 정한 분류를 기록했다 (앱 변경 345, docs/chromite/ai-agent.md "분류 배지")
 * - 2026-12-21 도구 결과를 엄격한 JSON으로({@link #toStrictJson}): 계획 노드의 NaN 비용·행 수가 맨 {@code NaN}으로 나가 결과가 JSON이 아니었다.
 *   {@link #describe}가 JVM이 만든 프로그래밍 오류의 글("Cannot invoke … because … is null")과 원인의 {@code toString()}뿐인 감싼 예외의 글을
 *   뺌 (결함 648, docs/chromite/ai-agent.md "도구 결과의 JSON과 오류 글")
 * - 2026-12-21 실행기가 만들거나 다시 쓰는 결과 글(오류 결과와 그에 붙인 도구의 결과, Commit/Roll back 답을 붙인 결과, 잘라 낸 결과)을 도구와
 *   같은 설정의 Gson 하나({@code RESULT_GSON})로 씀. 기본 Gson이 null 멤버(행의 null 값 포함)를 빼고 {@code ' < > & =}를 유니코드
 *   이스케이프로 바꿨다 (결함 649, docs/chromite/ai-agent.md "도구 결과의 JSON과 오류 글")
 */
public final class AIToolExecutor {

    private static final Log log = Log.getLog(AIToolExecutor.class);
    // Writes every result text the executor makes or writes again (a strict-JSON rewrite, an error result, a result with the
    // transaction answer, a cut result, and the sizes the cut measures) as the tools write theirs (AgentJson): no HTML
    // escaping, null members kept. Another writer here changed the tools' texts and dropped their null members.
    private static final Gson RESULT_GSON = new GsonBuilder().disableHtmlEscaping().serializeNulls().create();

    /**
     * Upper bound of a result text; tools cap their own output earlier and report what they cut.
     */
    public static final int MAX_RESULT_CHARS = 1024 * 1024;
    // Smallest room in which a part of a cut result (a table, its rows) is still worth keeping
    private static final int MIN_SHORTENED_PART = 200;

    /**
     * Result member describing a Commit / Roll back answer carried out before the tool ran:
     * {@code {"action": "COMMITTED"|"ROLLED_BACK", "count": n, "note": "..."}}.
     */
    public static final String RESULT_TRANSACTIONS_BEFORE_CALL = "transactionsBeforeCall"; //$NON-NLS-1$

    private AIToolExecutor() {
    }

    /**
     * Runs a tool through the policy.
     *
     * @param toolId      function ID or full ID ({@code db_<id>})
     * @param arguments   tool arguments as decoded from JSON
     * @param chatContext the chat's function context (current connection, prompt), or null for MCP
     */
    @NotNull
    public static AIToolCallResult execute(
        @NotNull DBRProgressMonitor monitor,
        @NotNull AIToolClient client,
        @NotNull String toolId,
        @NotNull Map<String, Object> arguments,
        @Nullable AIFunctionContext chatContext
    ) {
        return execute(monitor, client, toolId, arguments, chatContext, null);
    }

    /**
     * Runs a tool through the policy and passes the tool's progress texts to a listener.
     *
     * @param progressListener receives {@link AIToolCallContext#reportProgress} texts on the tool's thread, or null
     */
    @NotNull
    public static AIToolCallResult execute(
        @NotNull DBRProgressMonitor monitor,
        @NotNull AIToolClient client,
        @NotNull String toolId,
        @NotNull Map<String, Object> arguments,
        @Nullable AIFunctionContext chatContext,
        @Nullable Consumer<String> progressListener
    ) {
        long start = System.currentTimeMillis();
        Map<String, Object> args = new LinkedHashMap<>(arguments);
        // A removed tool and a former id of a renamed or merged one (accepted until 26.1.x) are unknown tools alike
        AIFunctionDescriptor tool = AIToolCatalog.getTool(toolId);
        if (tool == null) {
            return finish(Audit.of(client, toolId, null), null, null, args, null, AIToolOutcome.INVALID, start,
                "Unknown tool '" + toolId + "'", null, null);
        }
        Audit audit = Audit.of(client, tool.getId(), operationOf(tool, args));
        DBPDataSourceContainer connection = null;
        // The decided class; null when the call is refused before its classifier decided (connection, arguments, the
        // classifier's own refusal, also when it decides again after connecting), so that no class is reported for it
        AIToolAccess access = null;
        AIToolDecision decision = null;
        // What the user's answer to a transaction question did before the call (null when there was no such question)
        Resolution resolution = null;
        try {
            connection = resolveConnection(tool, args, chatContext);
            checkRequired(tool, args);
            AIToolCallContext context = new AIToolCallContext(monitor, chatContext, tool, client, connection, progressListener);
            AIFunction instance = tool.getInstance();
            // The class the policy decided without the connection's data source; the call never runs above it
            AIToolAccess decidedWithout = null;
            while (true) {
                AIToolAccess callAccess = tool.getAccess();
                if (instance instanceof AIToolAccessClassifier classifier) {
                    try {
                        callAccess = callAccess.max(classifier.classify(context, args));
                    } catch (Exception e) {
                        if (decidedWithout != null) {
                            // The class decided without the data source was provisional; the one the call would run under
                            // ended in this refusal, so the call has no decided class, as with a refusal on the first pass
                            access = null;
                        }
                        throw e;
                    }
                }
                if (decidedWithout != null && callAccess.ordinal() <= decidedWithout.ordinal()) {
                    // Decided again with the data source and not higher: the decision stands, the user is not asked again
                    break;
                }
                access = callAccess;
                AIToolWrites writes = instance instanceof AIToolWritesClassifier writesClassifier
                    ? writesClassifier.classifyWrites(context, args)
                    : tool.getWrites();
                if (access.isWrite() && writes == AIToolWrites.DATABASE &&
                    connection != null && connection.isConnectionReadOnly()
                ) {
                    return finish(audit, access, connection, args, null, AIToolOutcome.READ_ONLY, start,
                        "Connection '" + connection.getName() + "' is read-only; this tool changes the database", null);
                }
                decision = AIToolPolicy.getInstance().resolve(connection, tool, access);
                if (decision.permission() == AIToolPermission.BLOCKED) {
                    return finish(audit, access, connection, args, decision, AIToolOutcome.BLOCKED, start,
                        "Blocked by the tool policy: " + decision.reason(), null);
                }
                // Transaction safety (user rule): a call that would end an uncommitted transaction always asks
                List<AIPendingTransaction> pending = instance instanceof AIToolTransactionGuard guard
                    ? guard.findPendingTransactions(context, args)
                    : List.of();
                if (!pending.isEmpty() || decision.permission() == AIToolPermission.CONFIRM) {
                    Confirmation confirmation = confirm(monitor, context, tool, access, connection, args, decision, instance, pending);
                    if (confirmation.denial() != null) {
                        return finish(audit, access, connection, args, decision, AIToolOutcome.DENIED, start,
                            confirmation.denial(), null, resolution);
                    }
                    if (confirmation.resolved() != null) {
                        resolution = new Resolution(confirmation.resolved(), pending.size());
                    }
                }
                if (!context.isDecidedWithoutDataSource() || monitor.isCanceled()) {
                    break;
                }
                // The classifier decided without the data source (the connection was not connected), where the SQL dialect and
                // the read-only check could not be asked: connect, as the tool would first, and decide again before it runs
                decidedWithout = access;
                connect(monitor, connection);
                context = new AIToolCallContext(monitor, chatContext, tool, client, connection, progressListener);
            }
            if (monitor.isCanceled()) {
                return finish(audit, access, connection, args, decision, AIToolOutcome.CANCELED,
                    start, "Canceled", null, resolution);
            }
            AIFunctionResult result = instance.callFunction(context, args);
            String text = toStrictJson(String.valueOf(result.getValue()));
            if (result.getException() != null) {
                // A failure after the tool had done something: the exception is the error, the value what the tool did
                return finish(audit, access, connection, args, decision, AIToolOutcome.ERROR,
                    start, describe(result.getException()), text, resolution);
            }
            return finish(audit, access, connection, args, decision, AIToolOutcome.SUCCESS,
                start, null, text, resolution);
        } catch (AIToolArgumentException e) {
            return finish(audit, access, connection, args, decision, AIToolOutcome.INVALID,
                start, e.getMessage(), null, resolution);
        } catch (Throwable e) {
            if (monitor.isCanceled()) {
                return finish(audit, access, connection, args, decision, AIToolOutcome.CANCELED,
                    start, "Canceled", null, resolution);
            }
            log.debug("AI tool " + tool.getId() + " failed", e);
            return finish(audit, access, connection, args, decision, AIToolOutcome.ERROR,
                start, describe(e), null, resolution);
        }
    }

    /**
     * The user's answer to a transaction question, already carried out before the tool ran.
     *
     * @param answer {@link AIToolConfirmationAnswer#COMMIT} or {@link AIToolConfirmationAnswer#ROLLBACK}
     * @param count  number of uncommitted transactions the answer ended
     */
    private record Resolution(@NotNull AIToolConfirmationAnswer answer, int count) {
        /** {@code COMMITTED} or {@code ROLLED_BACK}, as the result and the audit log name it. */
        @NotNull
        String action() {
            return answer == AIToolConfirmationAnswer.COMMIT ? "COMMITTED" : "ROLLED_BACK"; //$NON-NLS-1$ //$NON-NLS-2$
        }
    }

    /**
     * Adds what happened to the uncommitted transactions before the call to the result
     * ({@value #RESULT_TRANSACTIONS_BEFORE_CALL}). The tool runs after a Commit or Roll back answer (phase 1 contract), so
     * without this a "Roll back" answer to {@code commitTransaction} returned the same status as a commit: the model could
     * report a commit and the chat card only said "done".
     */
    @NotNull
    private static AIToolCallResult withResolution(@NotNull AIToolCallResult result, @Nullable Resolution resolution) {
        if (resolution == null) {
            return result;
        }
        JsonObject note = new JsonObject();
        boolean commit = resolution.answer() == AIToolConfirmationAnswer.COMMIT;
        note.addProperty("action", resolution.action());
        note.addProperty("count", resolution.count());
        note.addProperty("note", "Before this call the user chose " + (commit ? "Commit" : "Roll back") + ": " +
            resolution.count() + " uncommitted transaction(s) were " + (commit ? "committed" : "rolled back") +
            ". The rest of this result is what the tool did afterwards.");
        JsonObject json;
        try {
            JsonElement parsed = JsonParser.parseString(result.text());
            if (parsed.isJsonObject()) {
                json = parsed.getAsJsonObject();
            } else {
                json = new JsonObject();
                json.add("result", parsed);
            }
        } catch (RuntimeException e) {
            json = new JsonObject();
            json.addProperty("result", result.text());
        }
        json.add(RESULT_TRANSACTIONS_BEFORE_CALL, note);
        return new AIToolCallResult(result.outcome(), result.access(), RESULT_GSON.toJson(json));
    }

    /**
     * A tool's result text as strict JSON (RFC 8259), whatever the tool wrote. The tools build their results as Gson trees,
     * and Gson writes a tree leniently: a number that is not finite (a plan node's NaN cost or row count, a NaN computed
     * from the database's figures) comes out as a bare {@code NaN}, {@code Infinity} or {@code -Infinity}, which is not
     * JSON, and the model, an MCP client or anything that parses the result reads a broken text. Such a text is read
     * leniently, which reads those bare words as the strings {@code "NaN"}, {@code "Infinity"}, {@code "-Infinity"} (the
     * form the tools already give a NaN or infinite database value, {@code AgentJson}), and written again; nothing else
     * changes value. A text that is strict JSON already is returned as it is, byte for byte, and so is a text that is not
     * a JSON object or array (plain text; the paths after the call treat it as text).
     */
    @NotNull
    static String toStrictJson(@NotNull String text) {
        if (isStrictJson(text)) {
            return text;
        }
        JsonElement parsed;
        try {
            parsed = JsonParser.parseString(text);
        } catch (RuntimeException e) {
            return text;
        }
        return parsed.isJsonObject() || parsed.isJsonArray() ? RESULT_GSON.toJson(parsed) : text;
    }

    private static boolean isStrictJson(@NotNull String text) {
        try (JsonReader reader = new JsonReader(new StringReader(text))) {
            reader.setStrictness(Strictness.STRICT);
            reader.skipValue();
            return reader.peek() == JsonToken.END_DOCUMENT;
        } catch (IOException | RuntimeException e) {
            return false;
        }
    }

    /**
     * Error text of an exception chain: the messages, outermost first, joined with {@code " | "}. The model reads it, and
     * the chat card and the audit log show it, so it holds no JVM internals, as the app's error windows (ui.swing
     * {@code ErrorText}):
     * <ul>
     *     <li>The message of a programming error ({@link #isInternalError}) is the JVM's description of code ("Cannot
     *     invoke "java.util.Map.get(Object)" because "this.attributes" is null"), not of the problem: it is left out, and
     *     the messages around it stay (a plan error says "The execution plan has a node that can't be read").</li>
     *     <li>A wrapper whose message is its cause's {@code toString()} ({@code Throwable(Throwable)}) adds only the cause's
     *     class name: it is left out, and the cause's own message is read.</li>
     *     <li>Without any message left: "Unexpected internal error" when a programming error is in the chain, otherwise the
     *     error's simple class name.</li>
     * </ul>
     */
    @NotNull
    public static String describe(@NotNull Throwable error) {
        StringBuilder text = new StringBuilder();
        boolean internal = false;
        for (Throwable e = error; e != null && text.length() < 4000; e = e.getCause() == e ? null : e.getCause()) {
            if (isInternalError(e)) {
                internal = true;
                continue;
            }
            String message = e.getMessage();
            if (CommonUtils.isEmpty(message) || text.indexOf(message) >= 0 ||
                e.getCause() != null && message.equals(e.getCause().toString())
            ) {
                continue;
            }
            if (!text.isEmpty()) {
                text.append(" | ");
            }
            text.append(message);
        }
        if (!text.isEmpty()) {
            return text.toString();
        }
        return internal ? "Unexpected internal error" : error.getClass().getSimpleName();
    }

    /**
     * Programming errors whose JVM-made messages describe code, not the problem (the same kinds as ui.swing
     * {@code ErrorText}).
     */
    private static boolean isInternalError(@NotNull Throwable error) {
        return error instanceof NullPointerException || error instanceof ClassCastException
            || error instanceof IndexOutOfBoundsException || error instanceof ArrayStoreException;
    }

    @Nullable
    private static DBPDataSourceContainer resolveConnection(
        @NotNull AIFunctionDescriptor tool,
        @NotNull Map<String, Object> args,
        @Nullable AIFunctionContext chatContext
    ) throws AIToolArgumentException {
        if (tool.getParameter(AIToolConnections.PARAM_CONNECTION) == null) {
            return null;
        }
        String name = CommonUtils.toString(args.get(AIToolConnections.PARAM_CONNECTION), null);
        if (CommonUtils.isEmptyTrimmed(name)) {
            AIDatabaseContext databaseContext = chatContext == null ? null : chatContext.getContext();
            if (databaseContext != null) {
                DBPDataSourceContainer container = databaseContext.getExecutionContext().getDataSource().getContainer();
                args.put(AIToolConnections.PARAM_CONNECTION, container.getId());
                return container;
            }
            AIFunctionParameter parameter = tool.getParameter(AIToolConnections.PARAM_CONNECTION);
            if (parameter != null && parameter.isRequired()) {
                throw new AIToolArgumentException("Argument 'connection' is required (connection ID or name, see listConnections)");
            }
            return null;
        }
        return AIToolConnections.find(name);
    }

    /**
     * Connects the call's connection as the tools do before their work: a connection the call names (or the chat's current
     * one), whose classifier needed its data source.
     */
    private static void connect(@NotNull DBRProgressMonitor monitor, @NotNull DBPDataSourceContainer connection) throws DBException {
        if (!connection.isConnected()) {
            connection.connect(monitor, true, true);
        }
        if (connection.getDataSource() == null) {
            throw new DBException("Connection '" + connection.getName() + "' is not available");
        }
    }

    private static void checkRequired(@NotNull AIFunctionDescriptor tool, @NotNull Map<String, Object> args)
        throws AIToolArgumentException {
        for (AIFunctionParameter parameter : tool.getParameters()) {
            if (parameter.isRequired() && CommonUtils.isEmptyTrimmed(CommonUtils.toString(args.get(parameter.getName()), null))) {
                throw new AIToolArgumentException("Argument '" + parameter.getName() + "' is required");
            }
        }
    }

    /**
     * Answer of {@link #confirm}.
     *
     * @param denial   why the call does not run, or null when it runs
     * @param resolved COMMIT or ROLLBACK when the pending transactions were ended as the user answered, otherwise null
     */
    private record Confirmation(@Nullable String denial, @Nullable AIToolConfirmationAnswer resolved) {
    }

    @NotNull
    private static Confirmation confirm(
        @NotNull DBRProgressMonitor monitor,
        @NotNull AIToolCallContext context,
        @NotNull AIFunctionDescriptor tool,
        @NotNull AIToolAccess access,
        @Nullable DBPDataSourceContainer connection,
        @NotNull Map<String, Object> args,
        @NotNull AIToolDecision decision,
        @NotNull AIFunction instance,
        @NotNull List<AIPendingTransaction> pending
    ) throws DBException {
        String reason = pending.isEmpty()
            ? decision.reason()
            : "the call would end " + pending.size() + " uncommitted transaction(s): commit, roll back or cancel";
        AIToolConfirmationHandler handler = AIAgentServices.getConfirmationHandler();
        if (handler == null) {
            return new Confirmation("Denied: this call needs the user's confirmation (" + reason +
                ") and no confirmation UI is available", null);
        }
        String preview = null;
        AIToolPreviewProvider.Kind previewKind = AIToolPreviewProvider.Kind.RUN;
        if (instance instanceof AIToolPreviewProvider provider) {
            preview = provider.getPreview(context, args);
            previewKind = provider.getPreviewKind(context);
        }
        AIToolConfirmationRequest request = new AIToolConfirmationRequest(
            context.getClient(),
            tool.getId(),
            tool.getName(),
            access,
            connection,
            AIToolAuditLog.maskSecrets(args),
            preview,
            previewKind,
            reason,
            List.copyOf(pending)
        );
        AIToolConfirmationAnswer answer = handler.confirm(monitor, request);
        if (pending.isEmpty()) {
            return new Confirmation(answer == AIToolConfirmationAnswer.ALLOW ? null : "Denied by the user", null);
        }
        boolean canCommit = pending.stream().allMatch(AIPendingTransaction::canCommit);
        if (answer == AIToolConfirmationAnswer.ROLLBACK || answer == AIToolConfirmationAnswer.COMMIT && canCommit) {
            ((AIToolTransactionGuard) instance).resolvePendingTransactions(context, args, answer);
            return new Confirmation(null, answer);
        }
        // ALLOW is not an answer to a transaction question: never commit or roll back silently
        return new Confirmation("Canceled by the user (uncommitted transaction left as it is)", null);
    }

    /**
     * Who called which tool, as the audit log records it.
     *
     * @param tool      the tool id
     * @param operation the operation of a merged tool's call ({@link AIFunctionDescriptor#getOperationParameter()}), or null
     */
    private record Audit(@NotNull AIToolClient client, @NotNull String tool, @Nullable String operation) {
        @NotNull
        static Audit of(@NotNull AIToolClient client, @NotNull String tool, @Nullable String operation) {
            return new Audit(client, tool, operation);
        }
    }

    @Nullable
    private static String operationOf(@NotNull AIFunctionDescriptor tool, @NotNull Map<String, Object> args) {
        String parameter = tool.getOperationParameter();
        Object value = parameter == null ? null : args.get(parameter);
        return value == null || String.valueOf(value).isBlank() ? null : String.valueOf(value).trim();
    }

    @NotNull
    private static AIToolCallResult finish(
        @NotNull Audit audit,
        @Nullable AIToolAccess access,
        @Nullable DBPDataSourceContainer connection,
        @NotNull Map<String, Object> args,
        @Nullable AIToolDecision decision,
        @NotNull AIToolOutcome outcome,
        long start,
        @Nullable String error,
        @Nullable String text
    ) {
        return finish(audit, access, connection, args, decision, outcome, start, error, text, null);
    }

    /**
     * Audits the call and builds its result. A Commit / Roll back answer carried out before the call goes into both
     * ({@link #withResolution}): the audit log records the user's decision, not only the policy's.
     *
     * @param access the decided class, or null when the call was refused before it was decided
     */
    @NotNull
    private static AIToolCallResult finish(
        @NotNull Audit audit,
        @Nullable AIToolAccess access,
        @Nullable DBPDataSourceContainer connection,
        @NotNull Map<String, Object> args,
        @Nullable AIToolDecision decision,
        @NotNull AIToolOutcome outcome,
        long start,
        @Nullable String error,
        @Nullable String text,
        @Nullable Resolution resolution
    ) {
        long duration = System.currentTimeMillis() - start;
        String toolId = audit.tool();
        AIToolAuditLog.getInstance().append(AIToolAuditLog.newEntry(
            audit.client(), toolId, audit.operation(), access, connection, args, decision, outcome, duration, error,
            resolution == null ? null : resolution.action(), resolution == null ? 0 : resolution.count()));
        if (outcome == AIToolOutcome.SUCCESS && text != null) {
            if (text.length() > MAX_RESULT_CHARS) {
                JsonObject cut = new JsonObject();
                cut.addProperty("truncatedText", text.substring(0, MAX_RESULT_CHARS));
                cut.addProperty("note", "Result was cut at " + MAX_RESULT_CHARS + " characters; ask for fewer rows or columns");
                return withResolution(new AIToolCallResult(outcome, access, RESULT_GSON.toJson(cut)), resolution);
            }
            return withResolution(new AIToolCallResult(outcome, access, text), resolution);
        }
        JsonObject json = new JsonObject();
        json.addProperty("error", error == null ? outcome.name() : error);
        json.addProperty("outcome", outcome.name());
        json.addProperty("tool", toolId);
        if (decision != null) {
            json.addProperty("policy", decision.permission().name());
            json.addProperty("policyReason", decision.reason());
        }
        if (text != null) {
            addPartialResult(json, text);
        }
        return withResolution(new AIToolCallResult(outcome, access, RESULT_GSON.toJson(json)), resolution);
    }

    /**
     * Adds what a failed tool did before or after its error (a JSON object: results, update counts, errors in order) to the
     * error result, so that the model and the chat card see the error and everything that ran with it.
     */
    private static void addPartialResult(@NotNull JsonObject json, @NotNull String text) {
        JsonElement parsed;
        try {
            parsed = JsonParser.parseString(text);
        } catch (RuntimeException e) {
            json.addProperty("result", text.length() > MAX_RESULT_CHARS ? text.substring(0, MAX_RESULT_CHARS) : text);
            return;
        }
        if (parsed.isJsonObject()) {
            for (Map.Entry<String, JsonElement> e : parsed.getAsJsonObject().entrySet()) {
                if (!json.has(e.getKey())) {
                    json.add(e.getKey(), e.getValue());
                }
            }
        } else {
            json.add("result", parsed);
        }
        fitResult(json);
    }

    /**
     * Keeps an error result within {@link #MAX_RESULT_CHARS} by shortening its biggest members only (the row data), so that
     * the small members the model needs most (the error, the order of steps, what ran after the error, the transaction state)
     * stay whole. Cutting the text instead lost them: they come after the rows. A list of what was cut goes into the result.
     */
    private static void fitResult(@NotNull JsonObject json) {
        if (length(json) <= MAX_RESULT_CHARS) {
            return;
        }
        List<String> cut = new ArrayList<>();
        // Room left for the note about the cut
        shortenMembers(json, MAX_RESULT_CHARS - 2000, cut, "");
        json.addProperty("cut", "The result was longer than " + MAX_RESULT_CHARS + " characters, so these were shortened: " +
            String.join("; ", cut) + ". Everything else is whole. Ask for fewer rows or columns to see the rest.");
    }

    // Shortens the biggest members first until the object fits
    private static void shortenMembers(@NotNull JsonObject object, int budget, @NotNull List<String> cut, @NotNull String path) {
        List<Map.Entry<String, JsonElement>> members = new ArrayList<>(object.entrySet());
        members.sort(Comparator.comparingInt((Map.Entry<String, JsonElement> e) -> length(e.getValue())).reversed());
        for (Map.Entry<String, JsonElement> member : members) {
            int size = length(object);
            if (size <= budget) {
                return;
            }
            JsonElement value = member.getValue();
            int room = budget - (size - length(value));
            object.add(member.getKey(), shorten(value, room, cut, path + member.getKey()));
        }
    }

    /**
     * An object keeps its members and shortens the biggest ones; an array keeps its leading items, and the first one that
     * does not fit is shortened in turn (a table keeps its first rows); anything else becomes the start of its JSON text.
     */
    @NotNull
    private static JsonElement shorten(@NotNull JsonElement value, int budget, @NotNull List<String> cut, @NotNull String path) {
        if (length(value) <= budget) {
            return value;
        }
        if (value.isJsonObject()) {
            JsonObject copy = value.getAsJsonObject().deepCopy();
            shortenMembers(copy, budget, cut, path + ".");
            return copy;
        }
        if (value.isJsonArray()) {
            JsonArray source = value.getAsJsonArray();
            JsonArray kept = new JsonArray();
            int used = 2;
            for (JsonElement item : source) {
                int itemLength = length(item) + 1;
                if (used + itemLength <= budget) {
                    kept.add(item);
                    used += itemLength;
                    continue;
                }
                int rest = budget - used - 1;
                if (rest >= MIN_SHORTENED_PART && (item.isJsonObject() || item.isJsonArray())) {
                    kept.add(shorten(item, rest, cut, path + "[" + kept.size() + "]"));
                }
                break;
            }
            cut.add(path + ": " + kept.size() + " of " + source.size() + " items kept");
            return kept;
        }
        String text = RESULT_GSON.toJson(value);
        cut.add(path + ": text cut");
        return new JsonPrimitive(text.substring(0, Math.max(0, Math.min(text.length(), budget))));
    }

    private static int length(@NotNull JsonElement value) {
        return RESULT_GSON.toJson(value).length();
    }
}
