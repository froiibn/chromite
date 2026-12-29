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

import com.seizia.chromite.Log;
import com.seizia.chromite.model.ai.AIConfigurationProfile;
import com.seizia.chromite.model.ai.AISettings;
import com.seizia.chromite.model.ai.engine.AIEngine;
import com.seizia.chromite.model.ai.engine.AIEngineProperties;
import com.seizia.chromite.model.ai.engine.AIModel;
import com.seizia.chromite.model.ai.engine.chatcompletions.ChatCompletionsEngine;
import com.seizia.chromite.model.ai.engine.copilot.CopilotProperties;
import com.seizia.chromite.model.ai.internal.AIMessages;
import com.seizia.chromite.model.ai.registry.AIEngineDescriptor;
import com.seizia.chromite.model.ai.registry.AIEngineRegistry;
import com.seizia.chromite.model.ai.registry.AISettingsManager;
import com.seizia.chromite.model.connection.DBPCompanyPolicy;
import com.seizia.chromite.model.impl.preferences.BundlePreferenceStore;
import com.seizia.chromite.model.preferences.DBPPreferenceStore;
import com.seizia.chromite.model.runtime.DBRProgressMonitor;
import com.seizia.chromite.utils.PrefUtils;
import com.seizia.chromite.utils.UnreadFiles;
import org.eclipse.osgi.util.NLS;
import org.jkiss.code.NotNull;
import org.jkiss.code.Nullable;
import org.jkiss.dbeaver.DBException;
import org.jkiss.utils.CommonUtils;

import java.util.ArrayList;
import java.util.List;

/**
 * The AI providers of the assistant (Anthropic Claude, OpenAI, Google Gemini, GitHub Copilot, Ollama, vLLM): their settings profiles, engines and
 * model lists, and the provider the user chose for requests.
 *
 * 설계:
 * <ul>
 *     <li>제공자마다 설정 프로필({@link AIConfigurationProfile}) 하나를 쓰고, 프로필 ID는 엔진 ID와 같다. 기존 AI 설정 파일({@code ai-configuration.json})을
 *     그대로 쓰고, API 키는 {@code @SecureProperty}라 설정 파일에 쓰이지 않고 OS 보안 저장소({@code AIUtils.setSecretValue})에 저장된다
 *     (docs/chromite/ai-agent.md "엔진").</li>
 *     <li>{@code AISettingsManager.saveSettings}는 기본 프로필의 비밀만 보안 저장소에 쓴다. 채팅은 대화마다 제공자를 고르므로 어느 프로필도 기본이 아닐 수 있어
 *     {@link #save}가 각 프로필의 비밀을 직접 쓴다. 비밀을 먼저 쓰므로 보안 저장소를 쓸 수 없으면 설정도 저장하지 않고 오류를 호출자(설정 화면)에 돌려준다.</li>
 *     <li>대화의 모델은 프로필 설정의 사본에 넣어 엔진을 만든다({@link #createEngine}). 대화에서 모델을 바꿔도 설정 화면의 기본 모델은 바뀌지 않는다.</li>
 *     <li>대화 밖의 요청({@code @ai})은 사용자가 Chromite Agent에서 마지막으로 고른 제공자로만 간다({@link #getRequestProfile}). 설정의 기본 프로필은
 *     아무도 정하지 않아 맨 먼저 저장된 프로필일 뿐이라 쓰지 않는다. 고른 제공자를 쓸 수 없으면 다른 제공자로 넘어가지 않고 오류를 낸다: 사내 서버를
 *     고른 사람의 요청이 말없이 외부로 나가면 안 된다. 이 규칙을 대화와 {@code @ai}가 함께 쓰므로 이 클래스를 {@code model.ai}에 둔다.</li>
 * </ul>
 *
 * 변경 이력:
 * - 2026-11-07 최초 작성 (docs/chromite/ai-agent.md "2단계")
 * - 2026-11-07 비밀을 설정보다 먼저 저장(보안 저장소 실패 시 오류 대화상자 한 번, 아무것도 저장 안 함). 키가 실제로 OS 보안 저장소에 가도록
 *   {@code AIUtils}를 고쳐 설명을 사실에 맞춤
 * - 2026-11-07 "설정하지 않음" 오류의 설정 경로를 바뀐 탭 이름(Options &gt; Chromite Agent &gt; Providers)으로 고침
 *   (docs/chromite/ai-agent.md "명칭")
 * - 2026-11-11 Google Gemini·vLLM 제공자(Chat Completions 엔진)와 Test의 도구 호출 확인({@link #checkToolCalls}) (app round 2 #34, #35)
 * - 2026-11-12 모델의 컨텍스트 크기({@link #getContextTokens}), Test가 모델 목록의 컨텍스트 크기도 받음 (앱 변경 #64, "도구 묶음")
 * - 2026-12-24 {@code model.ai.tools}에서 {@code model.ai}로 옮기고, 고른 제공자·모델의 저장({@link #saveChoice})을 대화 창에서 가져옴.
 *   {@code @ai}가 고른 제공자가 아니라 맨 먼저 설정한 제공자로 요청을 보내던 결함 (작업 702, docs/chromite/ai-agent.md "{@code @ai}의 제공자")
 * - 2026-12-25 GitHub Copilot 제공자 (작업 36, docs/chromite/copilot-provider.md)
 * - 2026-12-26 회사 정책이 허용한 제공자만 고르고 씀 (작업 739, docs/chromite/company-policy.md)
 * - 2026-12-27 GitHub Copilot의 {@code auto}를 Test 전에도 권함 (작업 772, docs/chromite/copilot-provider.md "설정")
 * - 2026-12-29 설정 파일을 읽지 못했으면 비밀도 저장하지 않음: 새로 만든 프로필이 저장된 키를 덮어쓴다 (작업 1281, docs/chromite/settings-files.md)
 */
public final class AIAgentProviders {

    private static final Log log = Log.getLog(AIAgentProviders.class);

    public static final String ANTHROPIC = "anthropic"; //$NON-NLS-1$
    public static final String OPENAI = "openai"; //$NON-NLS-1$
    public static final String OLLAMA = "ollama"; //$NON-NLS-1$
    public static final String GEMINI = "gemini"; //$NON-NLS-1$
    public static final String VLLM = "vllm"; //$NON-NLS-1$
    public static final String COPILOT = "copilot"; //$NON-NLS-1$

    /**
     * Providers of the assistant, in picker order: hosted services, then servers of one's own.
     */
    public static final List<String> PROVIDERS = List.of(ANTHROPIC, OPENAI, GEMINI, COPILOT, OLLAMA, VLLM);

    // Context windows assumed when the provider's settings have none (getContextTokens)
    private static final int ASSUMED_VLLM_CONTEXT_TOKENS = 8192;
    private static final int ASSUMED_HOSTED_CONTEXT_TOKENS = 128_000;

    /**
     * Models offered before the provider's model list was loaded (Anthropic names its models, and GitHub Copilot has automatic
     * selection on every plan; the others depend on the account or on what is installed).
     */
    private static final List<String> ANTHROPIC_MODELS = List.of("claude-opus-5-5", "claude-sonnet-5-5", "claude-haiku-5-5"); //$NON-NLS-1$ //$NON-NLS-2$ //$NON-NLS-3$
    private static final List<String> COPILOT_MODELS = List.of(CopilotProperties.AUTO_MODEL);

    // The choice stays in the preferences of the Swing bundle, where the chat has always kept it: a choice made before
    // this class read it counts, and an earlier version still finds it
    private static final String CHOICE_BUNDLE = "com.seizia.chromite.ui.swing"; //$NON-NLS-1$
    private static final String PREF_ENGINE = "ai.chat.engine"; //$NON-NLS-1$
    private static final String PREF_MODEL_PREFIX = "ai.chat.model."; //$NON-NLS-1$

    private AIAgentProviders() {
    }

    /**
     * Picker name of a provider. Product names are allowed here: they name the provider the user picks.
     */
    @NotNull
    public static String getLabel(@NotNull String engineId) {
        return switch (engineId) {
            case ANTHROPIC -> "Anthropic Claude"; //$NON-NLS-1$
            case OPENAI -> "OpenAI"; //$NON-NLS-1$
            case OLLAMA -> "Ollama"; //$NON-NLS-1$
            case GEMINI -> "Google Gemini"; //$NON-NLS-1$
            case VLLM -> "vLLM"; //$NON-NLS-1$
            case COPILOT -> "GitHub Copilot"; //$NON-NLS-1$
            default -> engineId;
        };
    }

    /**
     * The {@link #PROVIDERS} the company policy lets the user choose.
     */
    @NotNull
    public static List<String> getAllowedProviders() {
        return PROVIDERS.stream().filter(engineId -> {
            try {
                return getEngine(engineId).isAllowedByPolicy();
            } catch (DBException e) {
                log.debug("Can't judge the AI provider " + engineId, e);
                return false;
            }
        }).toList();
    }

    /**
     * What tells the user that the company policy refuses the provider or the address in its settings, or null.
     */
    @Nullable
    public static String getPolicyRefusal(@NotNull String engineId) {
        AIEngineDescriptor engine = AIEngineRegistry.getInstance().getEngineDescriptor(engineId);
        if (engine == null) {
            return null;
        }
        AIConfigurationProfile profile = getProfile(engineId);
        try {
            return engine.getPolicyRefusal(profile == null ? engine.createPropertiesInstance() : profile.getConfiguration());
        } catch (DBException e) {
            log.debug("Can't read the settings of the AI provider " + engineId, e);
            return null;
        }
    }

    /**
     * The provider's profile, or null if it was never set up.
     */
    @Nullable
    public static AIConfigurationProfile getProfile(@NotNull String engineId) {
        AISettings settings = AISettingsManager.getInstance().getSettings();
        AIConfigurationProfile profile = settings.getConfigurationOrNull(engineId);
        if (profile != null) {
            return profile;
        }
        for (AIConfigurationProfile p : settings.getConfigurations()) {
            if (engineId.equals(p.getEngineId())) {
                return p;
            }
        }
        return null;
    }

    /**
     * The provider's profile, created (not saved) if missing.
     */
    @NotNull
    public static AIConfigurationProfile getOrCreateProfile(@NotNull String engineId) throws DBException {
        AIConfigurationProfile profile = getProfile(engineId);
        if (profile == null) {
            AIEngineDescriptor descriptor = getEngine(engineId);
            profile = AISettingsManager.getInstance().getSettings().createConfiguration(engineId, descriptor);
            profile.setProfileName(getLabel(engineId));
        }
        return profile;
    }

    @NotNull
    private static AIEngineDescriptor getEngine(@NotNull String engineId) throws DBException {
        AIEngineDescriptor descriptor = AIEngineRegistry.getInstance().getEngineDescriptor(engineId);
        if (descriptor == null) {
            throw new DBException("AI engine '" + engineId + "' is not installed");
        }
        return descriptor;
    }

    /**
     * Whether the provider has what it needs to answer (key, host, model) and the company policy does not refuse it.
     */
    public static boolean isConfigured(@NotNull String engineId) {
        AIConfigurationProfile profile = getProfile(engineId);
        if (profile == null || getPolicyRefusal(engineId) != null) {
            return false;
        }
        try {
            profile.resolveSecrets();
            return profile.getConfiguration().isValidConfiguration();
        } catch (DBException e) {
            return false;
        }
    }

    /**
     * The model of the provider's settings, or null.
     */
    @Nullable
    public static String getDefaultModel(@NotNull String engineId) {
        AIConfigurationProfile profile = getProfile(engineId);
        try {
            if (profile != null) {
                return profile.getConfiguration().getEffectiveModel();
            }
        } catch (DBException e) {
            return null;
        }
        return engineId.equals(ANTHROPIC) ? ANTHROPIC_MODELS.get(1) : null;
    }

    /**
     * Model names to offer before the provider's list was loaded: the configured model and the known names.
     */
    @NotNull
    public static List<String> getSuggestedModels(@NotNull String engineId) {
        List<String> models = new ArrayList<>();
        String configured = getDefaultModel(engineId);
        if (!CommonUtils.isEmpty(configured)) {
            models.add(configured);
        }
        List<String> known = switch (engineId) {
            case ANTHROPIC -> ANTHROPIC_MODELS;
            case COPILOT -> COPILOT_MODELS;
            default -> List.of();
        };
        for (String model : known) {
            if (!models.contains(model)) {
                models.add(model);
            }
        }
        return models;
    }

    /**
     * Saves the secrets of every assistant provider profile (OS secure storage, never the settings file), then the settings.
     * If a secret can't be saved or the settings file could not be read, nothing is saved and the error goes to the caller.
     */
    public static void save() throws DBException {
        AISettingsManager manager = AISettingsManager.getInstance();
        AISettings settings = manager.getSettings();
        UnreadFiles.checkCanSave(AISettingsManager.AI_CONFIGURATION_FILE_NAME);
        if (!AISettingsManager.saveSecretsAsPlainText()) {
            for (String engineId : PROVIDERS) {
                AIConfigurationProfile profile = settings.getConfigurationOrNull(engineId);
                if (profile != null) {
                    profile.saveSecrets();
                }
            }
        }
        manager.saveSettings(settings);
    }

    /**
     * The provider last chosen in Chromite Agent, or null if none was ever chosen. It may not be set up any more, and a
     * later version may have saved one that is not in {@link #PROVIDERS}.
     */
    @Nullable
    public static String getChosenEngine() {
        return CommonUtils.nullIfEmpty(new BundlePreferenceStore(CHOICE_BUNDLE).getString(PREF_ENGINE));
    }

    /**
     * The provider's model last chosen in Chromite Agent, or null.
     */
    @Nullable
    public static String getChosenModel(@NotNull String engineId) {
        return CommonUtils.nullIfEmpty(new BundlePreferenceStore(CHOICE_BUNDLE).getString(PREF_MODEL_PREFIX + engineId));
    }

    /**
     * Remembers the provider and the model the user chose, for new conversations and {@link #getRequestProfile}.
     */
    public static void saveChoice(@NotNull String engineId, @Nullable String model) {
        DBPPreferenceStore preferences = new BundlePreferenceStore(CHOICE_BUNDLE);
        preferences.setValue(PREF_ENGINE, engineId);
        if (!CommonUtils.isEmptyTrimmed(model)) {
            preferences.setValue(PREF_MODEL_PREFIX + engineId, model.trim());
        }
        PrefUtils.savePreferenceStore(preferences);
    }

    /**
     * The profile for a request that belongs to no conversation with a provider of its own ({@code @ai}): the provider and
     * the model last chosen in Chromite Agent. A chosen provider that is not set up is an error, never a reason to use another
     * one. Only when none was ever chosen, the first one that is set up answers, as in a new conversation.
     */
    @NotNull
    public static AIConfigurationProfile getRequestProfile() throws DBException {
        String agentRefusal = DBPCompanyPolicy.getAgentRefusal();
        if (agentRefusal != null) {
            throw new DBException(agentRefusal);
        }
        String engineId = getChosenEngine();
        if (engineId == null) {
            engineId = PROVIDERS.stream().filter(AIAgentProviders::isConfigured).findFirst().orElse(null);
            if (engineId == null) {
                throw new DBException(AIMessages.ai_command_no_provider);
            }
        }
        String refusal = getPolicyRefusal(engineId);
        if (refusal != null) {
            throw new DBException(refusal);
        }
        AIConfigurationProfile profile = createProfile(engineId, getChosenModel(engineId));
        if (profile == null) {
            throw new DBException(NLS.bind(AIMessages.ai_command_provider_not_set_up, getLabel(engineId)));
        }
        return profile;
    }

    /**
     * A copy of the provider's profile with the given model and the secrets resolved (not part of the settings, so the saved
     * default model stays), or null if the provider is not set up.
     */
    @Nullable
    private static AIConfigurationProfile createProfile(@NotNull String engineId, @Nullable String model) throws DBException {
        AIConfigurationProfile profile = getProfile(engineId);
        if (profile == null) {
            return null;
        }
        profile.resolveSecrets();
        AIEngineProperties source = profile.getConfiguration();
        AIEngineProperties copy = AISettingsManager.READ_PROPS_GSON.fromJson(
            AISettingsManager.READ_PROPS_GSON.toJson(source), source.getClass());
        if (!CommonUtils.isEmptyTrimmed(model) && copy.isModelSelectionSupported()) {
            copy.setModel(model.trim());
        }
        if (!copy.isValidConfiguration()) {
            return null;
        }
        AIConfigurationProfile result = new AIConfigurationProfile();
        result.setProfileId(profile.getProfileId());
        result.setProfileName(profile.getProfileName());
        result.setEngineId(profile.getEngineId());
        result.setConfiguration(copy);
        return result;
    }

    /**
     * A new engine of the provider with the given model (a copy of the settings, so the saved default model stays).
     * The caller closes it.
     */
    @NotNull
    public static AIEngine<?> createEngine(@NotNull String engineId, @Nullable String model) throws DBException {
        AIConfigurationProfile profile = createProfile(engineId, model);
        if (profile == null) {
            throw new DBException(getLabel(engineId) + " is not configured (Options > Chromite Agent > Providers)");
        }
        return profile.getEngineDescriptor().createEngineInstance(profile);
    }

    /**
     * A copy of the provider's settings with the secrets resolved (new default settings if it was never set up), for a
     * settings page to edit and test before saving.
     */
    @NotNull
    public static AIEngineProperties copyProperties(@NotNull String engineId) throws DBException {
        AIConfigurationProfile profile = getProfile(engineId);
        if (profile == null) {
            return getEngine(engineId).createPropertiesInstance();
        }
        profile.resolveSecrets();
        AIEngineProperties source = profile.getConfiguration();
        return AISettingsManager.READ_PROPS_GSON.fromJson(AISettingsManager.READ_PROPS_GSON.toJson(source), source.getClass());
    }

    /**
     * Makes the edited settings the provider's settings and saves them (secrets to the secure storage).
     */
    public static void saveProperties(@NotNull String engineId, @NotNull AIEngineProperties properties) throws DBException {
        AIConfigurationProfile profile = getOrCreateProfile(engineId);
        profile.setConfiguration(properties);
        save();
    }

    /**
     * The provider's models with the given (maybe unsaved) settings: a request to the provider, used by the settings page's
     * Test button. Never logs the settings.
     */
    @NotNull
    public static List<AIModel> loadModels(
        @NotNull DBRProgressMonitor monitor,
        @NotNull String engineId,
        @NotNull AIEngineProperties properties
    ) throws DBException {
        try (AIEngine<?> engine = getEngine(engineId).createEngineInstance(properties)) {
            return engine.getModels(monitor);
        }
    }

    /**
     * Context window of the provider's model in tokens, for the chat's tool set and size check: the provider's setting, or
     * an assumed size when it has none. vLLM gets the smallest size of the in-house servers it is meant for (8k), so an
     * unknown server is not overrun; hosted models have at least 128k.
     */
    public static int getContextTokens(@NotNull String engineId) {
        AIConfigurationProfile profile = getProfile(engineId);
        Integer size = null;
        try {
            size = profile == null ? null : profile.getConfiguration().getContextWindowSize();
        } catch (DBException e) {
            // Not configured: the assumed size below
        }
        if (size != null && size > 0) {
            return size;
        }
        return engineId.equals(VLLM) ? ASSUMED_VLLM_CONTEXT_TOKENS : ASSUMED_HOSTED_CONTEXT_TOKENS;
    }

    /**
     * Why the provider's server does not take tool calls with the given (maybe unsaved) settings, or null when it does or the
     * provider needs no check (only vLLM servers can be started without tool calls). A request to the provider, used by the
     * settings page's Test button after the model list loaded.
     */
    @Nullable
    public static String checkToolCalls(
        @NotNull DBRProgressMonitor monitor,
        @NotNull String engineId,
        @NotNull AIEngineProperties properties
    ) throws DBException {
        try (AIEngine<?> engine = getEngine(engineId).createEngineInstance(properties)) {
            return engine instanceof ChatCompletionsEngine chatEngine ? chatEngine.checkToolCalls(monitor) : null;
        }
    }
}
