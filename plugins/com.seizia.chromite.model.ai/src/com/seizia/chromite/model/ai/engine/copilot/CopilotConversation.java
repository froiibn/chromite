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
package com.seizia.chromite.model.ai.engine.copilot;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import com.microsoft.copilot.CopilotClient;
import com.microsoft.copilot.CopilotSession;
import com.microsoft.copilot.SystemMessageMode;
import com.microsoft.copilot.generated.AssistantMessageDeltaEvent;
import com.microsoft.copilot.generated.AssistantMessageEvent;
import com.microsoft.copilot.generated.AssistantMessageToolRequest;
import com.microsoft.copilot.generated.AssistantUsageEvent;
import com.microsoft.copilot.generated.ExternalToolRequestedEvent;
import com.microsoft.copilot.generated.SessionErrorEvent;
import com.microsoft.copilot.generated.SessionEvent;
import com.microsoft.copilot.generated.SessionIdleEvent;
import com.microsoft.copilot.generated.ToolExecutionCompleteEvent;
import com.microsoft.copilot.generated.UserMessageEvent;
import com.microsoft.copilot.generated.rpc.HistoryImportConversationEvent;
import com.microsoft.copilot.generated.rpc.SessionHistoryImportConversationParams;
import com.microsoft.copilot.generated.rpc.SessionToolsHandlePendingToolCallParams;
import com.microsoft.copilot.rpc.CreateSessionOptions;
import com.microsoft.copilot.rpc.InfiniteSessionConfig;
import com.microsoft.copilot.rpc.LargeToolOutputConfig;
import com.microsoft.copilot.rpc.PermissionRequestResult;
import com.microsoft.copilot.rpc.SessionAgentOptions;
import com.microsoft.copilot.rpc.SessionEventOptions;
import com.microsoft.copilot.rpc.SessionGitHubOptions;
import com.microsoft.copilot.rpc.SessionHookOptions;
import com.microsoft.copilot.rpc.SessionPermissionOptions;
import com.microsoft.copilot.rpc.SessionStateOptions;
import com.microsoft.copilot.rpc.SessionToolOptions;
import com.microsoft.copilot.rpc.SystemMessageConfig;
import com.microsoft.copilot.rpc.ToolDefer;
import com.microsoft.copilot.rpc.ToolDefinition;
import com.microsoft.copilot.rpc.ToolSearchConfig;
import com.seizia.chromite.Log;
import com.seizia.chromite.model.ai.AIFunctionCall;
import com.seizia.chromite.model.ai.AIFunctionDescriptor;
import com.seizia.chromite.model.ai.AIMessage;
import com.seizia.chromite.model.ai.AIMessageType;
import com.seizia.chromite.model.ai.AIUsage;
import com.seizia.chromite.model.ai.engine.AIEngineRequest;
import com.seizia.chromite.model.ai.engine.AIEngineResponseChunk;
import com.seizia.chromite.model.ai.engine.AIEngineResponseConsumer;
import com.seizia.chromite.model.ai.engine.chatcompletions.ChatCompletionsClient;
import com.seizia.chromite.model.ai.internal.AIMessages;
import com.seizia.chromite.model.ai.utils.AIFunctionArguments;
import com.seizia.chromite.model.data.json.JSONUtils;
import com.seizia.chromite.model.runtime.DBRProgressMonitor;
import com.seizia.chromite.runtime.DBInterruptedException;
import org.jkiss.code.NotNull;
import org.jkiss.code.Nullable;
import org.jkiss.dbeaver.DBException;
import org.jkiss.utils.CommonUtils;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.TimeUnit;

/**
 * One turn of a conversation in the GitHub Copilot runtime: a session that lives from the user's message to the final answer.
 *
 * 설계:
 * <ul>
 *     <li>실행 파일은 모델을 부르고 도구를 돌리는 고리를 스스로 가진다. Chromite Agent의 고리(승인, 읽기 전용, 트랜잭션, 가림)를 지키려고 도구를
 *     <b>설명만</b> 넘긴다. 모델이 도구를 부르면 실행 파일은 {@code external_tool.requested}로 멈춰 기다리고, 이 클래스는 호출을 엔진의 응답으로
 *     돌려준다. 고리가 도구를 돌린 뒤 다음 요청에서 결과를 받아 멈춘 호출에 답한다. 도구를 돌리는 코드는 이 클래스에 없다.</li>
 *     <li>모델에 보이는 도구는 {@code custom:*}, 곧 이 요청에 준 도구뿐이다. 내장 도구(셸, 파일, 웹)는 목록에 없어 부를 수 없고, 모델이 이름을 지어
 *     불러도 실행 파일이 "없는 도구"라고 답한다. 그래도 준 적 없는 도구가 성공했다는 이벤트가 오면 그 자리에서 세션을 끊는다.
 *     권한 요청은 모두 거절한다.</li>
 *     <li>대화의 기록은 Chromite가 가진다. 차례마다 새 세션을 만들고 지난 대화를 넣은 뒤 마지막 사용자 메시지만 보낸다. 그래서 제공자를 바꾸거나
 *     기록을 줄여도 다른 제공자와 똑같이 동작한다. 끝나면 세션과 그 파일을 지운다.</li>
 *     <li>한 차례 안에서는 같은 세션을 쓴다. 실행 파일은 도구 결과를 새 세션의 첫 메시지로 받지 못하기 때문이다. 그래서 차례 중간에 바뀐 시스템
 *     프롬프트는 다음 차례부터 쓰이고, 바뀐 도구 목록은 바로 쓰인다.</li>
 *     <li>넣은 기록도 이벤트로 되돌아온다. 보낸 메시지의 {@code user.message}(ID가 있음)가 올 때까지의 이벤트는 버린다.</li>
 *     <li>이벤트는 SDK 스레드가 큐에 넣고 요청한 스레드가 꺼낸다. 꺼내는 동안 {@value #POLL_MS}ms마다 취소와 프로세스의 끝을 본다. 프로세스가 죽을 때
 *     오는 이벤트는 없다.</li>
 * </ul>
 *
 * 변경 이력:
 * - 2026-12-25 최초 작성 (작업 36, docs/chromite/copilot-provider.md "한 차례의 흐름")
 * - 2026-12-26 도구 인수의 객체 안에 있는 null을 버리지 않음({@link AIFunctionArguments}) (작업 743, docs/chromite/ai-agent.md "도구 호출의 인수")
 */
final class CopilotConversation {

    private static final Log log = Log.getLog(CopilotConversation.class);

    // Only the tools given with the request; no built-in tool of the runtime
    private static final List<String> OFFERED_TOOLS_ONLY = List.of("custom:*"); //$NON-NLS-1$

    private static final int REQUEST_TIMEOUT_SECONDS = 60;
    private static final int CLOSE_TIMEOUT_SECONDS = 5;
    private static final long POLL_MS = 200;

    private final CopilotClient client;
    private final String token;
    private final CopilotSession session;
    private final BlockingQueue<SessionEvent> events;

    private List<ToolDefinition> tools;
    // Calls handed to the caller and not answered yet: tool call ID, then the runtime's request ID (empty until it asked)
    private final Map<String, String> pendingCalls = new LinkedHashMap<>();
    private final Set<String> offeredCalls = new HashSet<>();
    private boolean started;

    private CopilotConversation(
        @NotNull CopilotClient client,
        @NotNull String token,
        @NotNull CopilotSession session,
        @NotNull BlockingQueue<SessionEvent> events,
        @NotNull List<ToolDefinition> tools
    ) {
        this.client = client;
        this.token = token;
        this.session = session;
        this.events = events;
        this.tools = tools;
    }

    /**
     * Opens a session with the request's system prompt, tools and earlier messages, and sends its last message.
     */
    @NotNull
    static CopilotConversation start(
        @NotNull DBRProgressMonitor monitor,
        @NotNull CopilotClient client,
        @NotNull String token,
        @NotNull String model,
        @NotNull AIEngineRequest request
    ) throws DBException {
        List<AIMessage> messages = request.getMessages();
        AIMessage prompt = messages.isEmpty() ? null : messages.getLast();
        if (prompt == null || prompt.getRole() != AIMessageType.USER) {
            throw new DBException("The last message of a GitHub Copilot request must be the user's");
        }
        BlockingQueue<SessionEvent> events = new LinkedBlockingQueue<>();
        List<ToolDefinition> tools = createTools(request.getFunctions());
        CopilotSession session = await(
            monitor, client, client.createSession(createOptions(token, model, getSystemPrompt(messages), tools, events)), token);
        CopilotConversation conversation = new CopilotConversation(client, token, session, events, tools);
        try {
            List<HistoryImportConversationEvent> history = createHistory(messages.subList(0, messages.size() - 1));
            if (!history.isEmpty()) {
                conversation.await(monitor, session.getRpc().history.importConversation(
                    new SessionHistoryImportConversationParams(null, history)));
            }
            conversation.await(monitor, session.send(prompt.getContent()));
        } catch (DBException e) {
            conversation.close();
            throw e;
        }
        return conversation;
    }

    /**
     * Whether the runtime waits for tool results, so that the next request continues this session.
     */
    boolean isWaitingForTools() {
        return !pendingCalls.isEmpty();
    }

    /**
     * Gives the results in the request's messages to the calls the runtime waits for.
     */
    void answerTools(@NotNull DBRProgressMonitor monitor, @NotNull AIEngineRequest request) throws DBException {
        List<ToolDefinition> newTools = createTools(request.getFunctions());
        if (!newTools.equals(tools)) {
            await(monitor, session.setTools(newTools));
            tools = newTools;
        }
        Map<String, AIMessage> results = new LinkedHashMap<>();
        for (AIMessage message : request.getMessages()) {
            AIFunctionCall call = message.getFunctionCall();
            if (call != null && message.getRole() == AIMessageType.FUNCTION) {
                results.put(ChatCompletionsClient.getToolCallId(call), message);
            }
        }
        for (String callId : List.copyOf(pendingCalls.keySet())) {
            while (pendingCalls.get(callId).isEmpty()) {
                SessionEvent event = nextEvent(monitor);
                readRequestId(event);
                if (event instanceof SessionErrorEvent error) {
                    throw CopilotErrors.toException(error.getData(), token);
                } else if (event instanceof SessionIdleEvent) {
                    throw new DBException(AIMessages.ai_copilot_request_failed);
                }
            }
            AIMessage result = results.get(callId);
            Map<String, Object> answer = Map.of(
                "textResultForLlm", result == null ? "This call was not run." : CommonUtils.notEmpty(result.getContent()), //$NON-NLS-1$ //$NON-NLS-2$
                "resultType", result == null || isFailed(result) ? "failure" : "success", //$NON-NLS-1$ //$NON-NLS-2$ //$NON-NLS-3$
                "skipLargeOutputProcessing", true); //$NON-NLS-1$
            await(monitor, session.getRpc().tools.handlePendingToolCall(new SessionToolsHandlePendingToolCallParams(
                session.getSessionId(), pendingCalls.get(callId), answer, null, null)));
            pendingCalls.remove(callId);
        }
    }

    /**
     * Passes the model's answer to the consumer until it ends or asks for tools.
     */
    void readAnswer(@NotNull DBRProgressMonitor monitor, @NotNull AIEngineResponseConsumer consumer) throws DBException {
        AIUsage usage = null;
        while (true) {
            SessionEvent event = nextEvent(monitor);
            if (!started) {
                started = event instanceof UserMessageEvent message && message.getData().messageId() != null;
                if (!started && !(event instanceof SessionErrorEvent)) {
                    continue;
                }
            }
            readRequestId(event);
            switch (event) {
                case AssistantMessageDeltaEvent delta when delta.getData().deltaContent() != null ->
                    consumer.nextChunk(new AIEngineResponseChunk(List.of(delta.getData().deltaContent())));
                case AssistantUsageEvent used -> usage = add(usage, used.getData());
                case AssistantMessageEvent message -> {
                    List<AIFunctionCall> calls = getOfferedCalls(message.getData().toolRequests());
                    if (!calls.isEmpty()) {
                        for (AIFunctionCall call : calls) {
                            consumer.nextChunk(new AIEngineResponseChunk(call));
                        }
                        consumer.usage(usage);
                        consumer.completeBlock();
                        return;
                    }
                    // A call of a tool that was not offered: the runtime answers it itself and asks the model again
                }
                case ToolExecutionCompleteEvent complete when Boolean.TRUE.equals(complete.getData().success())
                    && !offeredCalls.contains(complete.getData().toolCallId()) ->
                    throw new DBException(AIMessages.ai_copilot_foreign_tool);
                case SessionErrorEvent error -> throw CopilotErrors.toException(error.getData(), token);
                case SessionIdleEvent idle -> {
                    consumer.usage(usage);
                    consumer.completeBlock();
                    return;
                }
                default -> {
                    // Progress events the chat does not show
                }
            }
        }
    }

    /**
     * Stops the model if it still works and deletes the session with its files.
     */
    void close() {
        if (!CopilotRuntime.isAlive(client)) {
            // Its folder is deleted when the runtime starts again or the application ends
            return;
        }
        try {
            session.abort().get(CLOSE_TIMEOUT_SECONDS, TimeUnit.SECONDS);
            session.close();
            client.deleteSession(session.getSessionId()).get(CLOSE_TIMEOUT_SECONDS, TimeUnit.SECONDS);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        } catch (Exception e) {
            log.debug("Copilot session not closed: " + e.getClass().getSimpleName());
        }
    }

    private <T> T await(@NotNull DBRProgressMonitor monitor, @NotNull CompletableFuture<T> future) throws DBException {
        return await(monitor, client, future, token);
    }

    private static <T> T await(
        @NotNull DBRProgressMonitor monitor,
        @NotNull CopilotClient client,
        @NotNull CompletableFuture<T> future,
        @NotNull String token
    ) throws DBException {
        try {
            return CopilotErrors.await(monitor, future, REQUEST_TIMEOUT_SECONDS, token);
        } catch (DBInterruptedException e) {
            throw e;
        } catch (DBException e) {
            throw CopilotRuntime.isAlive(client) ? e : new DBException(AIMessages.ai_copilot_runtime_ended);
        }
    }

    @NotNull
    private SessionEvent nextEvent(@NotNull DBRProgressMonitor monitor) throws DBException {
        while (true) {
            try {
                SessionEvent event = events.poll(POLL_MS, TimeUnit.MILLISECONDS);
                if (monitor.isCanceled()) {
                    throw new DBInterruptedException("Canceled");
                }
                if (event != null) {
                    return event;
                }
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                throw new DBInterruptedException("Interrupted", e);
            }
            if (!CopilotRuntime.isAlive(client)) {
                throw new DBException(AIMessages.ai_copilot_runtime_ended);
            }
        }
    }

    private void readRequestId(@NotNull SessionEvent event) {
        if (event instanceof ExternalToolRequestedEvent requested) {
            pendingCalls.computeIfPresent(requested.getData().toolCallId(), (id, old) -> requested.getData().requestId());
        }
    }

    /**
     * The model's calls of tools given with the request. Each of them waits for {@link #answerTools}.
     */
    @NotNull
    private List<AIFunctionCall> getOfferedCalls(@Nullable List<AssistantMessageToolRequest> requests) throws DBException {
        List<AIFunctionCall> calls = new ArrayList<>();
        for (AssistantMessageToolRequest request : CommonUtils.safeList(requests)) {
            if (tools.stream().noneMatch(tool -> tool.name().equals(request.name()))) {
                continue;
            }
            Object arguments = request.arguments();
            calls.add(ChatCompletionsClient.toFunctionCall(
                request.toolCallId(),
                request.name(),
                arguments instanceof String text ? text : AIFunctionArguments.toJson(arguments).toString(),
                null));
            pendingCalls.put(request.toolCallId(), "");
            offeredCalls.add(request.toolCallId());
        }
        return calls;
    }

    @NotNull
    private static AIUsage add(@Nullable AIUsage sum, @NotNull AssistantUsageEvent.AssistantUsageEventData used) {
        // One answer may take several model calls (a call of a tool that does not exist)
        return new AIUsage(
            (sum == null ? 0 : sum.totalInputTokens()) + CommonUtils.toInt(used.inputTokens()),
            (sum == null ? 0 : sum.cachedTokens()) + CommonUtils.toInt(used.cacheReadTokens()),
            (sum == null ? 0 : sum.totalOutputTokens()) + CommonUtils.toInt(used.outputTokens()),
            (sum == null ? 0 : sum.reasoningTokens()) + CommonUtils.toInt(used.reasoningTokens()));
    }

    @NotNull
    private static CreateSessionOptions createOptions(
        @NotNull String token,
        @NotNull String model,
        @NotNull String systemPrompt,
        @NotNull List<ToolDefinition> tools,
        @NotNull BlockingQueue<SessionEvent> events
    ) {
        return new CreateSessionOptions()
            .setModel(model)
            .setSystemMessage(new SystemMessageConfig().setMode(SystemMessageMode.REPLACE).setContent(systemPrompt))
            .setTools(new SessionToolOptions()
                .setDefinitions(tools)
                .setAvailableTools(OFFERED_TOOLS_ONLY)
                .setSearch(new ToolSearchConfig().setEnabled(false))
                // Large results stay in the message: the runtime would write them to a file and offer to read it
                .setLargeOutput(new LargeToolOutputConfig().setEnabled(false)))
            .setAgents(new SessionAgentOptions().setIncludedBuiltInAgents(List.of()))
            .setHooks(new SessionHookOptions().setEnableHostHooks(false).setEnableRepositoryHooks(false))
            .setEnableConfigDiscovery(false)
            .setPermissions(new SessionPermissionOptions().setOnRequest((permission, invocation) ->
                CompletableFuture.completedFuture(PermissionRequestResult.reject("Not available in Chromite")))) //$NON-NLS-1$
            .setState(new SessionStateOptions().setInfiniteSessions(new InfiniteSessionConfig().setEnabled(false)))
            .setGitHub(new SessionGitHubOptions().setToken(token).setTelemetryEnabled(false))
            .setEvents(new SessionEventOptions().setStreaming(true).setOnEvent(events::add));
    }

    /**
     * The tools as descriptions without code: the runtime can only ask for them.
     */
    @NotNull
    private static List<ToolDefinition> createTools(@NotNull List<AIFunctionDescriptor> functions) {
        List<ToolDefinition> tools = new ArrayList<>();
        for (AIFunctionDescriptor function : functions) {
            JsonObject definition = ChatCompletionsClient.toTool(function).getAsJsonObject("function"); //$NON-NLS-1$
            Map<String, Object> parameters = JSONUtils.GSON.fromJson(definition.get("parameters"), JSONUtils.MAP_TYPE_TOKEN); //$NON-NLS-1$
            tools.add(ToolDefinition.create(
                    definition.get("name").getAsString(), //$NON-NLS-1$
                    definition.get("description").getAsString(), //$NON-NLS-1$
                    parameters,
                    null)
                // Chromite asks for the user's approval itself when it runs the call
                .skipPermission(true)
                .defer(ToolDefer.NEVER));
        }
        return tools;
    }

    @NotNull
    private static String getSystemPrompt(@NotNull List<AIMessage> messages) {
        Set<String> parts = new LinkedHashSet<>();
        for (AIMessage message : messages) {
            if (message.getRole() == AIMessageType.SYSTEM) {
                parts.add(message.getContent());
            }
        }
        return String.join("\n\n", parts); //$NON-NLS-1$
    }

    /**
     * Earlier messages as the events the runtime imports.
     */
    @NotNull
    private static List<HistoryImportConversationEvent> createHistory(@NotNull List<AIMessage> messages) throws DBException {
        JsonArray history = new JsonArray();
        for (AIMessage message : messages) {
            AIFunctionCall call = message.getFunctionCall();
            if (call != null) {
                if (message.getRole() == AIMessageType.FUNCTION) {
                    addToolCall(history, message, call);
                }
                continue;
            }
            String content = message.getContent();
            if (CommonUtils.isEmpty(content)) {
                continue;
            }
            JsonObject data = new JsonObject();
            data.addProperty("content", content); //$NON-NLS-1$
            if (message.getRole() == AIMessageType.USER) {
                addEvent(history, "user.message", data); //$NON-NLS-1$
            } else if (message.getRole() == AIMessageType.ASSISTANT) {
                data.addProperty("messageId", "m" + history.size()); //$NON-NLS-1$ //$NON-NLS-2$
                addEvent(history, "assistant.message", data); //$NON-NLS-1$
            }
            // The system prompt is an option of the session; local messages (warnings, errors) are never sent
        }
        try {
            return Arrays.asList(new ObjectMapper().readValue(history.toString(), HistoryImportConversationEvent[].class));
        } catch (JsonProcessingException e) {
            throw new DBException("The conversation can't be passed to GitHub Copilot", e);
        }
    }

    private static void addToolCall(@NotNull JsonArray history, @NotNull AIMessage message, @NotNull AIFunctionCall call) {
        String callId = ChatCompletionsClient.getToolCallId(call);
        JsonObject arguments = JSONUtils.GSON.toJsonTree(call.getArguments()).getAsJsonObject();

        JsonObject request = new JsonObject();
        request.addProperty("name", call.getFunctionName()); //$NON-NLS-1$
        request.addProperty("toolCallId", callId); //$NON-NLS-1$
        request.add("arguments", arguments); //$NON-NLS-1$
        JsonArray requests = new JsonArray();
        requests.add(request);
        JsonObject assistant = new JsonObject();
        assistant.addProperty("messageId", "m" + history.size()); //$NON-NLS-1$ //$NON-NLS-2$
        assistant.addProperty("content", ""); //$NON-NLS-1$ //$NON-NLS-2$
        assistant.add("toolRequests", requests); //$NON-NLS-1$
        addEvent(history, "assistant.message", assistant); //$NON-NLS-1$

        JsonObject start = new JsonObject();
        start.addProperty("toolCallId", callId); //$NON-NLS-1$
        start.addProperty("toolName", call.getFunctionName()); //$NON-NLS-1$
        start.add("arguments", arguments); //$NON-NLS-1$
        addEvent(history, "tool.execution_start", start); //$NON-NLS-1$

        JsonObject complete = new JsonObject();
        complete.addProperty("toolCallId", callId); //$NON-NLS-1$
        complete.addProperty("success", !isFailed(message)); //$NON-NLS-1$
        JsonObject result = new JsonObject();
        if (isFailed(message)) {
            result.addProperty("message", CommonUtils.notEmpty(message.getContent())); //$NON-NLS-1$
            complete.add("error", result); //$NON-NLS-1$
        } else {
            result.addProperty("content", CommonUtils.notEmpty(message.getContent())); //$NON-NLS-1$
            complete.add("result", result); //$NON-NLS-1$
        }
        addEvent(history, "tool.execution_complete", complete); //$NON-NLS-1$
    }

    private static void addEvent(@NotNull JsonArray history, @NotNull String type, @NotNull JsonObject data) {
        JsonObject event = new JsonObject();
        event.addProperty("type", type); //$NON-NLS-1$
        event.add("data", data); //$NON-NLS-1$
        history.add(event);
    }

    private static boolean isFailed(@NotNull AIMessage message) {
        return message.getFunctionResult() != null && message.getFunctionResult().getException() != null;
    }
}
