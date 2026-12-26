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
package com.seizia.chromite.model.ai.registry;

import org.eclipse.core.runtime.IConfigurationElement;
import org.jkiss.code.NotNull;
import org.jkiss.code.Nullable;
import org.jkiss.dbeaver.DBException;
import com.seizia.chromite.model.DBPImage;
import com.seizia.chromite.model.ai.AIConfigurationProfile;
import com.seizia.chromite.model.ai.agent.AIAgentProviders;
import com.seizia.chromite.model.ai.engine.AIEngine;
import com.seizia.chromite.model.ai.engine.AIEngineProperties;
import com.seizia.chromite.model.connection.DBPCompanyPolicy;
import com.seizia.chromite.model.impl.AbstractDescriptor;
import com.seizia.chromite.model.messages.ModelMessages;
import com.seizia.chromite.registry.RegistryConstants;
import org.eclipse.osgi.util.NLS;
import org.jkiss.utils.CommonUtils;

import java.net.URI;
import java.net.URISyntaxException;

/**
 * 설계: 제공자로 가는 요청은 모두 {@link #createEngineInstance}로 만든 엔진에서 나가므로 회사 정책은 여기서 거절한다. 화면은 같은 판정
 * ({@link #getPolicyRefusal})으로 고를 수 있는 것만 보인다.
 *
 * 변경 이력:
 * - 2026-12-26 회사 정책이 허용한 제공자와 주소로만 요청 (작업 739, docs/chromite/company-policy.md)
 */
public class AIEngineDescriptor extends AbstractDescriptor {

    public static final String EXTENSION_ID = "com.seizia.chromite.ai.engine";

    private final IConfigurationElement contributorConfig;
    private final String id;
    private final DBPImage icon;
    private final ObjectType objectType;
    private final ObjectType propertiesType;
    private final boolean promoted;
    private final boolean supportsFunctions;
    private final boolean providesMetadata;

    protected AIEngineDescriptor(@NotNull IConfigurationElement contributorConfig) {
        super(contributorConfig);
        this.contributorConfig = contributorConfig;
        this.id = contributorConfig.getAttribute("id");
        this.icon = iconToImage(contributorConfig.getAttribute(RegistryConstants.ATTR_ICON));
        this.objectType = new ObjectType(contributorConfig, RegistryConstants.ATTR_CLASS);
        this.promoted = CommonUtils.toBoolean(contributorConfig.getAttribute("promoted"));
        this.supportsFunctions = CommonUtils.toBoolean(contributorConfig.getAttribute("supportsFunctions"));
        this.propertiesType = new ObjectType(contributorConfig, "properties");
        this.providesMetadata = CommonUtils.toBoolean(contributorConfig.getAttribute("providesMetadata"), true);
    }

    @NotNull
    public String getId() {
        return id;
    }

    @NotNull
    public DBPImage getIcon() {
        return icon;
    }

    @NotNull
    public String getLabel() {
        return contributorConfig.getAttribute("label");
    }

    @Nullable
    public String getReplaces() {
        return contributorConfig.getAttribute("replaces");
    }

    @Nullable
    public String getFallbacks() {
        return contributorConfig.getAttribute("fallbacks");
    }

    public boolean isDefault() {
        return CommonUtils.toBoolean(contributorConfig.getAttribute("default"));
    }

    public boolean isPromoted() {
        return promoted;
    }

    /**
     * Indicates whether the engine provides model metadata such as context window size.
     *
     * @return true if the engine provides model metadata, false otherwise
     */
    public boolean isProvidesMetadata() {
        return providesMetadata;
    }


    public boolean isSupportsFunctions() {
        return supportsFunctions;
    }

    @NotNull
    public Class<? extends AIEngineProperties> getPropertiesType() {
        return propertiesType.getImplClass(AIEngineProperties.class);
    }

    @NotNull
    public <T extends AIEngineProperties> T createPropertiesInstance() throws DBException {
        return (T) propertiesType.createInstance(AIEngineProperties.class);
    }

    @NotNull
    public ObjectType getEngineObjectType() {
        return objectType;
    }

    @NotNull
    public AIEngine<?> createEngineInstance(@NotNull AIConfigurationProfile profile) throws DBException {
        return createEngineInstance(profile.getConfiguration());
    }

    /**
     * Whether the company policy lets the user use this provider; where its requests go is {@link #getPolicyRefusal}'s.
     */
    public boolean isAllowedByPolicy() throws DBException {
        return DBPCompanyPolicy.isAgentProviderAllowed(id, createPropertiesInstance().getRequestAddress() != null);
    }

    /**
     * What tells the user that the company policy refuses requests with these settings, or null.
     */
    @Nullable
    public String getPolicyRefusal(@NotNull AIEngineProperties properties) {
        String agentRefusal = DBPCompanyPolicy.getAgentRefusal();
        if (agentRefusal != null) {
            return agentRefusal;
        }
        String address = properties.getRequestAddress();
        if (!DBPCompanyPolicy.isAgentProviderAllowed(id, address != null)) {
            return NLS.bind(ModelMessages.company_policy_agent_provider_refused, AIAgentProviders.getLabel(id));
        }
        if (CommonUtils.isEmptyTrimmed(address)) {
            // Its own service, or nothing to send a request to
            return null;
        }
        String host;
        try {
            // As the request reads it (AIHttpUtils.resolve): "http://allowed@other/" goes to "other"
            host = new URI(address).getHost();
        } catch (URISyntaxException e) {
            host = null;
        }
        // Only the host is told: the address may hold a password
        return DBPCompanyPolicy.isAgentHostAllowed(host) ? null
            : NLS.bind(ModelMessages.company_policy_agent_address_refused, AIAgentProviders.getLabel(id), CommonUtils.toString(host, "?")); //$NON-NLS-1$
    }

    /**
     * Every request to a provider starts here, so this is where the company policy refuses it.
     */
    @NotNull
    public AIEngine<?> createEngineInstance(@NotNull AIEngineProperties properties) throws DBException {
        String refusal = getPolicyRefusal(properties);
        if (refusal != null) {
            throw new DBException(refusal);
        }
        return objectType.createInstance(AIEngine.class, properties);
    }
}
