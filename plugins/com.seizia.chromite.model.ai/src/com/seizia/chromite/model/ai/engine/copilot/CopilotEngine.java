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

import com.microsoft.copilot.generated.rpc.Model;
import com.microsoft.copilot.generated.rpc.ModelCapabilities;
import com.microsoft.copilot.generated.rpc.ModelCapabilitiesLimits;
import com.microsoft.copilot.generated.rpc.ModelPolicyState;
import com.microsoft.copilot.generated.rpc.ModelsListParams;
import com.microsoft.copilot.generated.rpc.ModelsListResult;
import com.seizia.chromite.Log;
import com.seizia.chromite.model.ai.AIFunctionCall;
import com.seizia.chromite.model.ai.AIMessageType;
import com.seizia.chromite.model.ai.AIUsage;
import com.seizia.chromite.model.ai.engine.AIEngineRequest;
import com.seizia.chromite.model.ai.engine.AIEngineResponse;
import com.seizia.chromite.model.ai.engine.AIEngineResponseChunk;
import com.seizia.chromite.model.ai.engine.AIEngineResponseConsumer;
import com.seizia.chromite.model.ai.engine.AIModel;
import com.seizia.chromite.model.ai.engine.AIModelFeature;
import com.seizia.chromite.model.ai.engine.BaseCompletionEngine;
import com.seizia.chromite.model.ai.internal.AIMessages;
import com.seizia.chromite.model.runtime.DBRProgressMonitor;
import com.seizia.chromite.runtime.DBInterruptedException;
import org.jkiss.code.NotNull;
import org.jkiss.code.Nullable;
import org.jkiss.dbeaver.DBException;
import org.jkiss.utils.CommonUtils;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;

/**
 * Completion engine over the official GitHub Copilot SDK.
 *
 * 설계:
 * <ul>
 *     <li>다른 엔진은 HTTP 요청을 스스로 만들지만 Copilot은 공개된 HTTP API가 없다. 공식 길은 SDK가 띄우는 실행 파일뿐이라, 이 엔진은
 *     {@link CopilotRuntime}의 프로세스와 {@link CopilotConversation}의 세션으로 요청한다.</li>
 *     <li>엔진은 한 차례(사용자 메시지부터 마지막 답까지)를 산다. 실행 파일이 도구 결과를 기다리면 다음 요청은 같은 세션을 잇고, 아니면 새 세션을
 *     연다.</li>
 *     <li>요청은 부른 스레드에서 답이 끝날 때까지 기다린다. 부르는 쪽(대화의 Job, {@code @ai})은 모두 배경 스레드다. 취소되면 조용히 돌아가고
 *     {@link #close}가 모델을 멈춘다.</li>
 *     <li>모델 목록은 늘 {@link CopilotProperties#AUTO_MODEL}로 시작한다. 실행 파일의 목록에는 이것이 없고, 자동 선택만 되는 요금제(Copilot Free)에서는
 *     목록이 비어 고를 것이 없었다. 요금제를 보고 정하지 않는다: 자동 선택은 다른 요금제에서도 되고, 목록이 빈 까닭은 응답에 없다.</li>
 *     <li>SDK에 temperature 옵션이 없어 보내지 않는다. 이미지도 보내지 않는다(Chromite Agent에 이미지 입력이 없다).</li>
 * </ul>
 *
 * 변경 이력:
 * - 2026-12-25 최초 작성 (작업 36, docs/chromite/copilot-provider.md)
 * - 2026-12-27 모델 목록에 {@code auto}를 넣고, 목록에서 뺀 모델의 수를 까닭별로 디버그 로그에 남김 (작업 772)
 */
public class CopilotEngine extends BaseCompletionEngine<CopilotProperties> {

    private static final Log log = Log.getLog(CopilotEngine.class);

    private static final int MODEL_LIST_TIMEOUT_SECONDS = 60;

    @Nullable
    private CopilotConversation conversation;

    public CopilotEngine(@NotNull CopilotProperties properties) {
        super(properties);
    }

    /**
     * Automatic selection, then the models the account may use in a chat with tools: those the user or the organization turned
     * off are left out.
     */
    @NotNull
    @Override
    public List<AIModel> getModels(@NotNull DBRProgressMonitor monitor) throws DBException {
        String token = getToken();
        ModelsListResult result = CopilotErrors.await(
            monitor,
            CopilotRuntime.getInstance().getClient(monitor).getRpc().models.list(new ModelsListParams(null, token, null, null)),
            MODEL_LIST_TIMEOUT_SECONDS,
            token);
        List<Model> listed = CommonUtils.safeList(result.models());
        List<AIModel> models = new ArrayList<>();
        models.add(createModel(CopilotProperties.AUTO_MODEL, null));
        Map<String, Integer> leftOut = new TreeMap<>();
        for (Model model : listed) {
            String reason = getLeaveOutReason(model);
            if (reason != null) {
                leftOut.merge(reason, 1, Integer::sum);
            } else if (!CopilotProperties.AUTO_MODEL.equals(model.id())) {
                models.add(createModel(model.id(), model.capabilities() == null ? null : model.capabilities().limits()));
            }
        }
        // Tells an account without models from one whose models were all left out here
        log.debug("GitHub Copilot listed " + listed.size() + " models, left out: " + leftOut);
        return models;
    }

    /**
     * Why the model can't be offered, for the log, or null if it can.
     */
    @Nullable
    private static String getLeaveOutReason(@NotNull Model model) {
        ModelPolicyState policy = model.policy() == null ? null : model.policy().state();
        if (policy != null && !ModelPolicyState.ENABLED.equals(policy)) {
            return "policy " + policy.getValue();
        }
        ModelCapabilities capabilities = model.capabilities();
        if (capabilities != null && capabilities.supports() != null && Boolean.FALSE.equals(capabilities.supports().toolCalls())) {
            return "no tool calls";
        }
        return Boolean.TRUE.equals(model.utility()) ? "utility" : null;
    }

    @NotNull
    private static AIModel createModel(@NotNull String name, @Nullable ModelCapabilitiesLimits limits) {
        return new AIModel(
            name,
            getContextSize(limits),
            Set.of(AIModelFeature.CHAT, AIModelFeature.STREAMING, AIModelFeature.TOOL_CALL),
            0.0,
            false);
    }

    @Nullable
    private static Integer getContextSize(@Nullable ModelCapabilitiesLimits limits) {
        if (limits == null) {
            return null;
        }
        Long size = limits.maxPromptTokens() != null ? limits.maxPromptTokens() : limits.maxContextWindowTokens();
        return size == null ? null : size.intValue();
    }

    @NotNull
    @Override
    public AIEngineResponse requestCompletion(
        @NotNull DBRProgressMonitor monitor,
        @NotNull AIEngineRequest request
    ) throws DBException {
        ResponseCollector collector = new ResponseCollector();
        request(monitor, request, collector);
        // One call per answer, as the other engines; the runtime is told that further calls were not run
        return collector.call != null
            ? new AIEngineResponse(collector.call, collector.usage)
            : new AIEngineResponse(AIMessageType.ASSISTANT, List.of(collector.text.toString()), collector.usage);
    }

    @Override
    public void requestCompletionStream(
        @NotNull DBRProgressMonitor monitor,
        @NotNull AIEngineRequest request,
        @NotNull AIEngineResponseConsumer listener
    ) {
        try {
            request(monitor, request, listener);
        } catch (DBInterruptedException e) {
            if (!monitor.isCanceled()) {
                listener.error(e);
            }
        } catch (DBException e) {
            listener.error(e);
        }
    }

    private void request(
        @NotNull DBRProgressMonitor monitor,
        @NotNull AIEngineRequest request,
        @NotNull AIEngineResponseConsumer consumer
    ) throws DBException {
        try {
            if (conversation != null && conversation.isWaitingForTools()) {
                conversation.answerTools(monitor, request);
            } else {
                close();
                String token = getToken();
                conversation = CopilotConversation.start(
                    monitor, CopilotRuntime.getInstance().getClient(monitor), token, properties.getModel(), request);
            }
            conversation.readAnswer(monitor, consumer);
        } catch (DBException e) {
            close();
            throw e;
        }
    }

    @NotNull
    private String getToken() throws DBException {
        String token = properties.getGitHubToken();
        if (CommonUtils.isEmpty(token)) {
            // Never let the runtime look for another sign-in
            throw new DBException(AIMessages.ai_copilot_token_missing);
        }
        return token;
    }

    @Override
    public void close() {
        if (conversation != null) {
            conversation.close();
            conversation = null;
        }
    }

    /**
     * Collects an answer that is not streamed: the text, or the first tool call.
     */
    private static final class ResponseCollector implements AIEngineResponseConsumer {
        private final StringBuilder text = new StringBuilder();
        @Nullable
        private AIFunctionCall call;
        @Nullable
        private AIUsage usage;

        @Override
        public void nextChunk(@NotNull AIEngineResponseChunk chunk) {
            chunk.getChoices().forEach(text::append);
            if (call == null) {
                call = chunk.getFunctionCall();
            }
        }

        @Override
        public void usage(@Nullable AIUsage usage) {
            this.usage = usage;
        }

        @Override
        public void error(@NotNull Throwable throwable) {
            // Errors are thrown
        }

        @Override
        public void completeBlock() {
            // The request has returned
        }

        @Override
        public void systemPromptLength(int length) {
            // Not needed
        }

        @Override
        public void warning(@NotNull String message) {
            // None from this engine
        }
    }
}
