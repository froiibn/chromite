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

import com.google.gson.annotations.SerializedName;
import com.seizia.chromite.model.ai.AIConfigurationProfile;
import com.seizia.chromite.model.ai.engine.BaseAIEngineProperties;
import com.seizia.chromite.model.ai.utils.AIUtils;
import com.seizia.chromite.model.meta.Property;
import com.seizia.chromite.model.meta.SecureProperty;
import org.jkiss.code.NotNull;
import org.jkiss.code.Nullable;
import org.jkiss.dbeaver.DBException;
import org.jkiss.utils.CommonUtils;

/**
 * Settings of the GitHub Copilot provider: the GitHub token and the model.
 *
 * 설계:
 * <ul>
 *     <li>토큰은 사용자가 만든 fine-grained personal access token이거나 로그인({@link CopilotAccountAuthenticator})으로 받은 토큰이다. 실행 파일은 둘을
 *     똑같이 받으므로 칸도 하나다. 다른 제공자의 키처럼 OS 보안 저장소에만 둔다.</li>
 *     <li>비밀 이름과 설정 키는 옛 Copilot 엔진의 것({@value #LEGACY_TOKEN_SECRET}, {@code gpt.model})을 쓰지 않는다. 옛 토큰은 DBeaver Corp의 OAuth
 *     앱에 준 것이라 다시 보내면 안 된다. 옛 설정은 읽어도 "설정하지 않음"이 되고, 저장하거나 지울 때 옛 토큰을 보안 저장소에서 지운다.</li>
 *     <li>모델을 고르지 않았으면 {@link #AUTO_MODEL}이다. 모든 요금제에서 되는 값이라 토큰만 넣으면 쓸 수 있다.</li>
 *     <li>환경 변수({@code GH_TOKEN} 등)는 읽지 않는다. 다른 도구에 준 토큰이 모르게 쓰이지 않게 한다.</li>
 * </ul>
 *
 * 변경 이력:
 * - 2026-12-25 최초 작성 (작업 36, docs/chromite/copilot-provider.md "설정")
 * - 2026-12-27 기본 모델 {@code auto} (작업 772)
 */
public class CopilotProperties extends BaseAIEngineProperties {

    /**
     * GitHub picks the model of each session: the only choice of the Copilot Free plan. The runtime does not list it.
     */
    public static final String AUTO_MODEL = "auto"; //$NON-NLS-1$

    private static final String TOKEN_SECRET = "copilot.githubToken"; //$NON-NLS-1$
    private static final String LEGACY_TOKEN_SECRET = "copilot.access.token"; //$NON-NLS-1$

    @Nullable
    @SecureProperty
    @SerializedName(TOKEN_SECRET)
    private String gitHubToken;

    @Nullable
    @SerializedName("copilot.model")
    private String model;

    @Nullable
    @Property(order = 1, password = true)
    public String getGitHubToken() {
        return gitHubToken;
    }

    public void setGitHubToken(@Nullable String gitHubToken) {
        this.gitHubToken = CommonUtils.isEmptyTrimmed(gitHubToken) ? null : gitHubToken.trim();
    }

    @NotNull
    @Override
    @Property(order = 2, required = true)
    public String getModel() {
        return CommonUtils.isEmpty(model) ? AUTO_MODEL : model;
    }

    @Override
    public void setModel(@NotNull String model) {
        this.model = CommonUtils.isEmptyTrimmed(model) ? null : model.trim();
    }

    /**
     * Not a setting: the runtime knows the model's limit, and the chat assumes the size of hosted models.
     */
    @Nullable
    @Override
    public Integer getContextWindowSize() {
        return null;
    }

    @Override
    public double getTemperature() {
        return AIUtils.normalizeTemperature(temperature);
    }

    @Override
    public boolean isValidConfiguration() {
        return !CommonUtils.isEmpty(gitHubToken);
    }

    @Override
    public void resolveSecrets(@NotNull AIConfigurationProfile profile) throws DBException {
        if (gitHubToken == null) {
            gitHubToken = AIUtils.getSecretValueOrDefault(profile, TOKEN_SECRET, null);
        }
    }

    @Override
    public void saveSecrets(@NotNull AIConfigurationProfile profile) throws DBException {
        AIUtils.setSecretValue(profile, TOKEN_SECRET, gitHubToken);
        AIUtils.deleteSecretValue(profile, LEGACY_TOKEN_SECRET);
    }

    @Override
    public void deleteSecrets(@NotNull AIConfigurationProfile profile) throws DBException {
        AIUtils.deleteSecretValue(profile, TOKEN_SECRET);
        AIUtils.deleteSecretValue(profile, LEGACY_TOKEN_SECRET);
    }
}
