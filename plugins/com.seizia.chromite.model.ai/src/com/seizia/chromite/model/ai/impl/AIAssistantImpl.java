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
package com.seizia.chromite.model.ai.impl;

import org.jkiss.code.NotNull;
import org.jkiss.code.Nullable;
import org.jkiss.dbeaver.DBException;
import com.seizia.chromite.Log;
import com.seizia.chromite.model.DBPDataSourceContainer;
import com.seizia.chromite.model.DBUtils;
import com.seizia.chromite.model.ai.*;
import com.seizia.chromite.model.ai.agent.AIAgentProviders;
import com.seizia.chromite.model.ai.agent.AISecretMask;
import com.seizia.chromite.model.ai.agent.AIToolCallResult;
import com.seizia.chromite.model.ai.agent.AIToolClient;
import com.seizia.chromite.model.ai.agent.AIToolExecutor;
import com.seizia.chromite.model.ai.engine.*;
import com.seizia.chromite.model.ai.internal.AIMessages;
import com.seizia.chromite.model.ai.qm.AIChatStorage;
import com.seizia.chromite.model.ai.qm.QMAIChatStorageInMemory;
import com.seizia.chromite.model.ai.registry.AIEngineDescriptor;
import com.seizia.chromite.model.ai.registry.AISettingsManager;
import com.seizia.chromite.model.ai.registry.AIToolboxRegistry;
import com.seizia.chromite.model.ai.utils.AIUtils;
import com.seizia.chromite.model.ai.utils.ThrowableSupplier;
import com.seizia.chromite.model.app.DBPWorkspace;
import com.seizia.chromite.model.exec.DBCFeatureNotSupportedException;
import com.seizia.chromite.model.exec.DBCMessageException;
import com.seizia.chromite.model.runtime.DBRProgressMonitor;
import com.seizia.chromite.runtime.DBWorkbench;
import com.seizia.chromite.utils.RuntimeUtils;
import org.jkiss.utils.CommonUtils;

import java.time.Duration;
import java.time.Instant;
import java.util.*;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.stream.Collectors;

/**
 * Default AI assistant: chat completion and function calls.
 *
 * 변경 이력:
 * - 2026-11-07 내부 도구 상자의 함수 호출이 {@link AIToolExecutor}(연결·도구별 권한 정책, 확인, 감사 기록)를 거친다
 *   (docs/chromite/ai-agent.md "2단계(채팅 화면) 인터페이스")
 * - 2026-12-24 제공자가 없는 대화의 요청을 맨 먼저 설정한 제공자 대신 고른 제공자로 보내고, 요청을 로그에 남길지를 요청을 받는 제공자의 설정으로
 *   정함 (작업 702, docs/chromite/ai-agent.md "{@code @ai}의 제공자")
 * - 2026-12-27 로그에 남기는 요청·응답·함수 호출에서 문장의 비밀번호를 가림 (결함 811, docs/chromite/ai-agent.md "문장에 적힌 비밀번호 가리기")
 */
public class AIAssistantImpl implements AIAssistant {
    private static final Log log = Log.getLog(AIAssistantImpl.class);

    private static final boolean PRINT_SCOPE_INFO = false;
    private static final int MANY_REQUESTS_RETRIES = 3;
    private static final int MANY_REQUESTS_TIMEOUT = 500;
    public static final String LOG_INDENT = "\t";
    protected static final int MAX_FUNCTION_CALLS = 10;

    protected final DBPWorkspace workspace;
    private final String chatSessionId;

    private AIEngineRequestFactory requestFactory;
    private AIToolboxManager toolboxManager;

    public AIAssistantImpl(@NotNull DBPWorkspace workspace) {
        this.workspace = workspace;
        this.chatSessionId = UUID.randomUUID().toString();
    }

    @NotNull
    protected AIToolboxManager createToolboxManager() {
        return new AIToolboxRegistry();
    }

    @NotNull
    protected AIEngineRequestFactory getRequestFactory() {
        if (requestFactory == null) {
            requestFactory = createRequestFactory();
        }
        return requestFactory;
    }

    @NotNull
    protected AIEngineRequestFactory createRequestFactory() {
        return new AIEngineRequestFactory(new DummyTokenCounter());
    }

    @NotNull
    @Override
    public AIAssistantResponse generateText(
        @NotNull DBRProgressMonitor monitor,
        @NotNull AIConfigurationProfile profile,
        @NotNull AIFunctionContext functionContext,
        @NotNull List<AIMessage> messages
    ) throws DBException {
        checkAiEnablement();

        AIEngineDescriptor engineDescriptor = profile.getEngineDescriptor();
        try (AIEngine<?> engine = engineDescriptor.createEngineInstance(profile)) {
            AIEngineRequest completionRequest = buildAiEngineRequest(
                monitor,
                profile,
                functionContext,
                messages,
                engine
            );

            AIEngineRequest request = completionRequest;

            for (int tryIndex = 0; tryIndex < MAX_FUNCTION_CALLS; tryIndex++) {
                Instant now = Instant.now();
                AIEngineResponse completionResponse = requestCompletion(engine, profile, monitor, request);
                int systemPromptLength = AIPromptUtils.calcSystemPromptLength(completionRequest.getMessages());
                AIUsage usage = completionResponse.getUsage() != null ?
                    completionResponse.getUsage() :
                    new AIUsage(0, 0, 0, 0);

                AIMessageMeta requestMeta = new AIMessageMeta(
                    AIMetaTypes.PROMPT,
                    engineDescriptor.getId(),
                    engine.getProperties().getModelDisplayName(),
                    usage,
                    Duration.between(now, Instant.now()),
                    systemPromptLength
                );

                if (completionResponse.getType() == AIMessageType.FUNCTION) {
                    AIFunctionCall functionCall = completionResponse.getFunctionCall();
                    if (functionCall != null) {
                        logFunctionCall(profile, functionCall);
                        AIFunctionResult result = callFunction(functionContext, functionCall);
                        String stringValue = CommonUtils.toString(result.getValue());
                        if (result.getType() == AIFunctionType.ACTION) {
                            return new AIAssistantResponse(
                                AIAssistantResponse.Type.FUNCTION,
                                stringValue,
                                List.of(requestMeta)
                            );
                        } else {
                            List<AIMessage> newMessages = new ArrayList<>(request.getMessages());
                            AIMessage fcMessage = AIMessage.functionCall(functionCall, result);
                            newMessages.add(fcMessage);
                            AIEngineRequest newRequest = new AIEngineRequest(newMessages);
                            newRequest.setFunctions(request.getFunctions());

                            request = newRequest;
                            continue;
                        }
                    }
                } else {
                    List<String> variants = completionResponse.getVariants();
                    if (variants != null && !variants.isEmpty()) {
                        return new AIAssistantResponse(
                            AIAssistantResponse.Type.TEXT,
                            variants.getFirst(),
                            List.of(requestMeta)
                        );
                    }
                }
                return new AIAssistantResponse(
                    AIAssistantResponse.Type.ERROR,
                    AIMessages.ai_empty_engine_response,
                    List.of(requestMeta)
                );
            }
            throw new DBException("Too many AI function calls (" + MAX_FUNCTION_CALLS + ")");
        }
    }

    @NotNull
    @Override
    public CompletableFuture<AIChatConversation> generateTextStream(
        @NotNull DBRProgressMonitor monitor,
        @NotNull AIChatSession chatSession,
        @NotNull AIChatConversation conversation,
        @NotNull AIChatRequest request,
        @NotNull AIChatResponseConsumer chatListener
    ) throws DBException {
        checkAiEnablement();
        AIConfigurationProfile configurationProfile = conversation.getProfile();
        if (configurationProfile == null) {
            configurationProfile = AIAgentProviders.getRequestProfile();
        }
        CompletableFuture<AIChatConversation> future = conversation.startConversation();

        try {
            AIEngineDescriptor engineDescriptor = configurationProfile.getEngineDescriptor();
            AIEngine<?> engine = engineDescriptor.createEngineInstance(configurationProfile);
            AIFunctionContext functionContext = new AIFunctionContext(
                monitor,
                request.context(),
                conversation.getPromptGenerator()
            );
            List<AIMessage> curMessages = new ArrayList<>(request.messages());

            AIEngineResponseConsumerImpl engineResponseConsumer = new AIEngineResponseConsumerImpl(
                chatListener,
                monitor,
                engine,
                conversation,
                engineDescriptor,
                new AIFunctionCallConsumer(chatSession, chatListener, conversation, monitor)
            );
            engineResponseConsumer.setLogResponses(isLoggingEnabled(configurationProfile));

            if (request.confirmation() != null) {
                if (request.confirmation() instanceof AIFunctionCallConfirmation fcc) {
                    processFunctionCalls(
                        chatSession,
                        conversation,
                        chatListener,
                        functionContext,
                        request,
                        fcc.getFunctionCalls()
                    );
                } else {
                    conversation.promptProcessed(true);
                    throw new DBCFeatureNotSupportedException();
                }
            } else {
                // Stream request runs in async mode
                // When request finishes we process all function calls in response consumer
                executeEngineStreamRequest(
                    monitor,
                    configurationProfile,
                    functionContext,
                    engine,
                    curMessages,
                    engineResponseConsumer
                );
            }

            return future;
        } catch (Exception e) {
            if (e instanceof DBException dbe) {
                throw dbe;
            } else {
                throw new DBException("Error requesting completion stream", e);
            }
        }
    }

    private void executeEngineStreamRequest(
        @NotNull DBRProgressMonitor monitor,
        @NotNull AIConfigurationProfile profile,
        @NotNull AIFunctionContext functionContext,
        @NotNull AIEngine<?> engine,
        @NotNull List<AIMessage> messages,
        @NotNull AIEngineResponseConsumer listener
    ) throws DBException {
        AIEngineRequest request = getRequestFactory().build(
            monitor,
            this,
            profile,
            engine,
            functionContext,
            messages
        );

        if (isLoggingEnabled(profile)) {
            log.debug("AI chat request (" + getEngineInfo(profile, engine) + "):\n"
                + CommonUtils.addTextIndent(AISecretMask.maskStatements(request.getMessages().toString()), LOG_INDENT));
            log.debug("AI chat request functions: " + request.getFunctions().stream().map(AIFunctionDescriptor::getId).toList());

            AIDatabaseContext context = functionContext.getContext();
            if (context != null && PRINT_SCOPE_INFO) {
                if (context.getScope() == AIDatabaseScope.CUSTOM && !CommonUtils.isEmpty(context.getCustomEntities())) {
                    List<String> selectedObjects = context.getCustomEntities().stream().filter(Objects::nonNull)
                        .map(it -> DBUtils.getObjectTypeName(it) + ": " + it.getName()).toList();
                    log.debug("AI chat request custom scope selected objects (" + selectedObjects.size() + "): " + selectedObjects);
                } else {
                    log.debug("AI chat request scope: " + context.getScope());
                }
            }
        }

        AtomicBoolean isTruncated = new AtomicBoolean();
        isTruncated.set(request.wasPromptTruncated());
        callWithRetry(listener, () -> {
            if (isTruncated.get()) {
                isTruncated.set(false);
                listener.warning(AIUtils.getSettingsAccessMessage(
                    AIMessages.ai_warning_chat_history_truncated,
                    AIMessages.ai_warning_chat_history_truncated_linked,
                    AIMessages.ai_warning_chat_history_truncated_admin));
            }
            int systemPromptLength = AIPromptUtils.calcSystemPromptLength(request.getMessages());
            listener.systemPromptLength(systemPromptLength);
            if (AIUtils.useStreamMode()) {
                engine.requestCompletionStream(monitor, request, listener);
            } else {
                AIEngineResponse response = engine.requestCompletion(monitor, request);

                if (response.getFunctionCall() != null) {
                    listener.nextChunk(new AIEngineResponseChunk(response.getFunctionCall()));
                    listener.usage(response.getUsage());
                    listener.completeBlock();
                } else if (response.getVariants() != null) {
                    listener.nextChunk(new AIEngineResponseChunk(response.getVariants()));
                    listener.usage(response.getUsage());
                    listener.completeBlock();
                } else {
                    listener.error(new DBException("Empty response"));
                }
            }

            return null;
        });
    }

    private void processFunctionCalls(
        @NotNull AIChatSession chatSession,
        @NotNull AIChatConversation conversation,
        @NotNull AIChatResponseConsumer chatListener,
        @NotNull AIFunctionContext functionContext,
        @NotNull AIChatRequest request,
        @NotNull List<AIFunctionCall> functionCalls
    ) {
        if (chatSession.isClosed()) {
            return;
        }
        List<AIMessage> messages = request.messages();
        AIDatabaseContext context = request.context();
        List<AIMessage> newMessages = new ArrayList<>(messages);
        RuntimeUtils.scheduleJob("Process AI function calls", monitor -> {
            // Post-process function calls
            for (AIFunctionCall fc : functionCalls) {
                AIFunctionDescriptor function = fc.getOrResolveFunction(getToolboxManager());
                if (function == null) {
                    log.warn("Invalid function call without function reference");
                    continue;
                }
                if (functionContext.getFunctionCalls().size() >= AIAssistantImpl.MAX_FUNCTION_CALLS) {
                    chatListener.error(
                        new DBException(
                            "Too many AI function calls (" + AIAssistantImpl.MAX_FUNCTION_CALLS + ")"));
                    chatListener.complete(List.of(), true, false);
                    return;
                }
                fc.transformArguments(context, functionContext);
                functionContext.addFunctionCall(fc);

                try {
                    // Call
                    AIFunctionResult result;
                    if (function.getType() == AIFunctionType.ACTION && DBWorkbench.getPlatform().getApplication().isHeadlessMode()) {
                        result = new AIFunctionResult(AIFunctionType.ACTION, fc.getArguments());
                    } else {
                        logFunctionCall(conversation.getProfile(), fc);
                        result = this.callFunction(functionContext, fc);
                    }
                    // Create meta info
                    AIMessage fcMessage = AIMessage.functionCall(fc, result);
                    // Visualize result in chat
                    chatListener.processFunctionCall(fcMessage);
                    if (result.getException() != null) {
                        chatListener.error(result.getException());
                        chatListener.complete(List.of(), true, false);
                        return;
                    }
                    if (function.getType() == AIFunctionType.INFORMATION) {
                        newMessages.add(fcMessage);
                    }
                } catch (Exception e) {
                    chatListener.error(e);
                    chatListener.complete(List.of(), true, false);
                    return;
                }
            }
            if (!conversation.isActive()) {
                return;
            }
            if (!newMessages.equals(messages)) {
                try {
                    generateTextStream(monitor, chatSession, conversation, new AIChatRequest(context, newMessages, null), chatListener);
                } catch (Exception e) {
                    chatListener.error(e);
                    chatListener.complete(List.of(), true, false);
                }
            } else {
                // No more messages for AI
                conversation.promptProcessed(true);
            }
        });
    }

    @Override
    public boolean isFunctionSupported(@NotNull AIConfigurationProfile profile) {
        AIToolboxManager toolboxManager = this.getToolboxManager();
        AIFunctionSettings functionSettings = toolboxManager.getFunctionSettings();
        if (!functionSettings.isFunctionsEnabled()) {
            return false;
        }
        try {
            AIEngineDescriptor engineDescriptor = profile.getEngineDescriptor();
            return engineDescriptor.isSupportsFunctions();
        } catch (DBException e) {
            log.debug(e);
            return false;
        }
    }

    @NotNull
    @Override
    public AIToolboxManager getToolboxManager() {
        if (toolboxManager == null) {
            toolboxManager = createToolboxManager();
        }
        return toolboxManager;
    }

    @NotNull
    @Override
    public AIChatSession.SessionIdProvider getChatSessionProvider() {
        return monitor -> chatSessionId;
    }

    @NotNull
    @Override
    public AIChatStorage createChatStorage() {
        return new QMAIChatStorageInMemory();
    }

    @NotNull
    public AIEngineRequest buildAiEngineRequest(
        @NotNull DBRProgressMonitor monitor,
        @NotNull AIConfigurationProfile profile,
        @NotNull AIFunctionContext functionContext,
        @NotNull List<AIMessage> messages,
        @NotNull AIEngine<?> engine
    ) throws DBException {
        return getRequestFactory().build(
            monitor,
            this,
            profile,
            engine,
            functionContext,
            messages
        );
    }

    private static void logFunctionCall(@Nullable AIConfigurationProfile profile, @NotNull AIFunctionCall functionCall) {
        if (isLoggingEnabled(profile)) {
            log.debug("Call AI function " + functionCall.getFunctionName() + "(" +
                functionCall.getArguments().entrySet().stream()
                    .map(e -> e.getKey() + "=" + AISecretMask.maskStatements(String.valueOf(e.getValue())))
                    .collect(Collectors.joining(",")) +
                ")");
        }
    }

    @NotNull
    protected AIFunctionResult callFunction(
        @NotNull AIFunctionContext context,
        @NotNull AIFunctionCall functionCall
    ) throws DBException {
        String functionName = functionCall.getFunctionName();
        if (CommonUtils.isEmpty(functionName)) {
            throw new DBCMessageException("Function name not specified");
        }
        AIFunctionDescriptor function = functionCall.getFunction();
        if (function == null) {
            function = getToolboxManager().getFunctionByFullId(functionName);
            if (function != null) {
                functionCall.setFunction(function);
            }
        }
        if (function == null) {
            throw new DBCMessageException("Function '" + functionName + "' not found");
        }
        Map<String, Object> arguments = functionCall.getArguments();

        DBPDataSourceContainer container = context.getContext() != null
            ? context.getContext().getExecutionContext().getDataSource().getContainer() : null;
        AIBaseFeatures.AI_CHAT_FUNCTION_CALL.use(AIBaseFeatures.buildFeatureParameters(
            container,
            Map.of(
                AIBaseFeatures.FUNCTION_NAME, functionCall.getFunctionName(),
                AIBaseFeatures.PROMPT_TYPE, context.getPrompt().generatorId()
            )
        ));
        AIFunctionResult result;
        if (AIConstants.INTERNAL_TOOLBOX_ID.equals(function.getToolbox().getToolboxId())) {
            // Chromite tools: the same policy, confirmation and audit as the MCP server
            AIToolCallResult toolResult = AIToolExecutor.execute(
                context.getMonitor(), AIToolClient.CHAT, function.getId(), arguments, context);
            return toolResult.isError()
                ? new AIFunctionResult(function.getType(), toolResult.text(), null, new DBException(toolResult.text()))
                : new AIFunctionResult(function.getType(), toolResult.text());
        }
        try {
            result = function.getToolbox().callFunction(context, function, arguments);
        } catch (DBException e) {
            result = new AIFunctionResult(
                function.getType(),
                "Error calling function '" + function.getId() + "': " + e.getMessage(),
                null,
                e
            );
        }

        return result;
    }

    protected void checkAiEnablement() throws DBException {
        AISettings aiSettings = AISettingsManager.getInstance().getSettings();
        if (aiSettings.isAiDisabled()) {
            throw new DBException("AI integration is disabled");
        }
        aiSettings.resolveSecrets();
    }

    @NotNull
    public AIEngine<?> createEngine(@NotNull AIConfigurationProfile profile) throws DBException {
        return profile.getEngineDescriptor().createEngineInstance(profile);
    }

    @NotNull
    protected AIEngineResponse requestCompletion(
        @NotNull AIEngine<?> engine,
        @NotNull AIConfigurationProfile profile,
        @NotNull DBRProgressMonitor monitor,
        @NotNull AIEngineRequest request
    ) throws DBException {
        try {
            boolean loggingEnabled = isLoggingEnabled(profile);
            if (loggingEnabled) {
                log.debug("AI request (" + getEngineInfo(profile, engine) + "):\n"
                    + CommonUtils.addTextIndent(AISecretMask.maskStatements(request.getMessages().toString()), LOG_INDENT));
            }

            AIEngineResponse completionResponse = callWithRetry(() -> engine.requestCompletion(monitor, request));

            if (loggingEnabled) {
                log.debug("AI response:\n" +
                    CommonUtils.addTextIndent(AISecretMask.maskStatements(completionResponse.toString()), LOG_INDENT));
            }

            return completionResponse;
        } catch (Exception e) {
            if (e instanceof DBException dbe) {
                throw dbe;
            } else {
                throw new DBException("Error requesting completion", e);
            }
        }
    }

    @NotNull
    protected static String getEngineInfo(@NotNull AIConfigurationProfile profile, @NotNull AIEngine<?> engine) {
        return "profile: " + profile.getProfileName()
            + ", engine: " + profile.getEngineId()
            + ", model: " + engine.getProperties().getModelDisplayName();
    }

    private static boolean isLoggingEnabled(@Nullable AIConfigurationProfile profile) {
        try {
            return profile != null && profile.getConfiguration().isLoggingEnabled();
        } catch (DBException e) {
            log.debug("Error getting AI configuration: " + e.getMessage());
            return false;
        }
    }

    protected static <T> T callWithRetry(ThrowableSupplier<T, DBException> supplier) throws DBException {
        return callWithRetry(null, supplier);
    }

    protected static <T> T callWithRetry(
        @Nullable AIEngineResponseConsumer listener,
        @NotNull ThrowableSupplier<T, DBException> supplier
    ) throws DBException {
        int retry = 0;
        while (retry < MANY_REQUESTS_RETRIES) {
            try {
                return supplier.get();
            } catch (TooManyRequestsException e) {
                retry++;
                if (retry < MANY_REQUESTS_RETRIES) {
                    log.debug("Too many engine requests. Retry after " + MANY_REQUESTS_TIMEOUT + "ms");
                    RuntimeUtils.pause(MANY_REQUESTS_TIMEOUT);
                }
            }
        }
        DBException dbException = new DBException("Request failed after " + MANY_REQUESTS_RETRIES + " attempts");
        if (listener != null) {
            listener.error(dbException);
        }
        throw new DBException("Request failed after " + MANY_REQUESTS_RETRIES + " attempts");
    }

}
