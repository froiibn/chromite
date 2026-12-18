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
package com.seizia.chromite.model.net;

import org.jkiss.code.NotNull;
import org.jkiss.code.Nullable;
import org.jkiss.dbeaver.DBException;
import com.seizia.chromite.model.DBPDataSourceContainer;
import com.seizia.chromite.model.connection.DBPDriver;
import com.seizia.chromite.model.data.json.JSONUtils;
import com.seizia.chromite.model.meta.SecureProperty;
import com.seizia.chromite.runtime.DBWorkbench;
import com.seizia.chromite.runtime.IVariableResolver;
import com.seizia.chromite.utils.GeneralUtils;
import org.jkiss.utils.CommonUtils;

import java.util.LinkedHashMap;
import java.util.Map;
import java.util.UUID;

/**
 * Network handler configuration
 *
 * 설계(Chromite): {@link #saveToMap()}(전역 네트워크 프로필의 비밀)도 설정 파일의 자격 증명과 같이 처리기 서버의 "비밀번호 저장"을 따른다.
 * 점프 서버 비밀번호 같은 보안 속성은 각자의 표시를 따라 이미 채워지거나 비어 있다(SSHUtils). {@link #saveToSecret()}(프로젝트 비밀 저장소,
 * 데스크톱 프로젝트는 쓰지 않음)는 표시가 꺼지면 아무것도 넣지 않는 upstream 동작 그대로다(docs/chromite/swing-conn-advanced.md "남긴 것").
 *
 * 변경 이력:
 * - 2026-12-19 {@link #saveToMap()}가 "비밀번호 저장"이 꺼진 처리기의 비밀번호도 저장해, 전역 네트워크 프로필의 SOCKS 프록시
 *   비밀번호가 확인란을 끈 뒤에도 보안 저장소에 남았다. 비밀번호는 표시가 켜졌을 때만 넣는다(결함 454,
 *   docs/chromite/swing-conn-advanced.md "네트워크 프로필")
 */
public class DBWHandlerConfiguration {

    public static final String PROP_HOST = "host";
    public static final String PROP_PORT = "port";

    @NotNull
    private String id;
    private transient DBWHandlerDescriptor descriptor;
    private transient DBPDataSourceContainer dataSource;
    private boolean enabled;
    @SecureProperty
    private String userName;
    @SecureProperty
    private String password;
    private boolean savePassword = true;
    private final Map<String, Object> properties;
    @SecureProperty
    private final Map<String, String> secureProperties;

    DBWHandlerConfiguration() {
        this.id = UUID.randomUUID().toString();
        this.properties = new LinkedHashMap<>();
        this.secureProperties = new LinkedHashMap<>();
    }

    public DBWHandlerConfiguration(@NotNull DBWHandlerDescriptor descriptor, DBPDataSourceContainer dataSource) {
        this.id = descriptor.getId();
        this.descriptor = descriptor;
        this.dataSource = dataSource;
        this.properties = new LinkedHashMap<>();
        this.secureProperties = new LinkedHashMap<>();
    }

    public DBWHandlerConfiguration(@NotNull DBWHandlerConfiguration configuration) {
        this.id = configuration.id;
        this.descriptor = configuration.descriptor;
        this.dataSource = configuration.dataSource;
        this.enabled = configuration.enabled;
        this.userName = configuration.userName;
        this.password = configuration.password;
        this.savePassword = configuration.savePassword;
        this.properties = new LinkedHashMap<>(configuration.properties);
        this.secureProperties = new LinkedHashMap<>(configuration.secureProperties);
    }

    @NotNull
    public DBWHandlerDescriptor getHandlerDescriptor() {
        if (descriptor == null) {
            descriptor = DBWorkbench.getPlatform().getNetworkHandlerRegistry().getDescriptor(this.id);
            if (descriptor == null) {
                throw new IllegalStateException("Network handler '" + id + "' not found");
            }
        }
        return descriptor;
    }

    @NotNull
    public <T extends DBWNetworkHandler> T createHandler(@NotNull Class<T> type) throws DBException {
        try {
            return getHandlerDescriptor().createHandler(type);
        } catch (Exception e) {
            throw new DBException("Cannot create tunnel '" + getHandlerDescriptor().getLabel() + "'", e);
        }
    }

    @Nullable
    public DBPDriver getDriver() {
        return dataSource == null ? null : dataSource.getDriver();
    }

    @Nullable
    public DBPDataSourceContainer getDataSource() {
        return dataSource;
    }

    public void setDataSource(@Nullable DBPDataSourceContainer dataSource) {
        this.dataSource = dataSource;
    }

    @NotNull
    public DBWHandlerType getType() {
        return getHandlerDescriptor().getType();
    }

    public boolean isSecured() {
        return getHandlerDescriptor().isSecured();
    }

    @NotNull
    public String getId() {
        return this.id;
    }

    @NotNull
    public String getTitle() {
        return getHandlerDescriptor().getLabel();
    }

    public boolean isEnabled() {
        return enabled;
    }

    public void setEnabled(boolean enabled) {
        this.enabled = enabled;
    }

    @Nullable
    public String getUserName() {
        return userName;
    }

    public void setUserName(@Nullable String userName) {
        this.userName = userName;
    }

    @Nullable
    public String getPassword() {
        return password;
    }

    public void setPassword(@Nullable String password) {
        this.password = password;
    }

    public boolean isSavePassword() {
        return savePassword;
    }

    public void setSavePassword(boolean savePassword) {
        this.savePassword = savePassword;
    }

    @Nullable
    public Object getProperty(@NotNull String name) {
        return this.properties.get(name);
    }

    @Nullable
    public String getStringProperty(@NotNull String name) {
        return CommonUtils.toString(this.properties.get(name), null);
    }

    public int getIntProperty(@NotNull String name) {
        return CommonUtils.toInt(this.properties.get(name));
    }

    public int getIntProperty(@NotNull String name, int defValue) {
        return CommonUtils.toInt(this.properties.get(name), defValue);
    }

    public boolean getBooleanProperty(@NotNull String name) {
        return this.getBooleanProperty(name, false);
    }

    public boolean getBooleanProperty(@NotNull String name, boolean defValue) {
        return CommonUtils.getBoolean(this.properties.get(name), defValue);
    }

    public void setProperty(@NotNull String name, @Nullable Object value) {
        if (value == null) {
            this.properties.remove(name);
        } else {
            this.properties.put(name, value);
        }
    }

    @NotNull
    public Map<String, Object> getProperties() {
        return properties;
    }

    public void setProperties(@NotNull Map<String, Object> properties) {
        this.properties.clear();
        this.properties.putAll(properties);
    }

    @Nullable
    public String getSecureProperty(@NotNull String name) {
        String value = secureProperties.get(name);
        if (value == null) {
            value = CommonUtils.toString(properties.get(name), null);
        }
        return value;
    }

    @NotNull
    public Map<String, String> getSecureProperties() {
        return secureProperties;
    }

    public void setSecureProperty(@NotNull String name, @Nullable String value) {
        if (value == null) {
            secureProperties.remove(name);
        } else {
            secureProperties.put(name, value);
        }
    }

    public void setSecureProperties(@NotNull Map<String, String> secureProperties) {
        this.secureProperties.clear();
        this.secureProperties.putAll(secureProperties);
    }

    @NotNull
    public Map<String, Object> saveToMap() {
        return saveToMap(false);
    }

    @NotNull
    public Map<String, Object> saveToSecret() {
        return saveToMap(true);
    }

    @NotNull
    private Map<String, Object> saveToMap(boolean ignoreSecureProperties) {
        Map<String, Object> handlerProps = new LinkedHashMap<>();
        if (!isSavePassword() && ignoreSecureProperties) {
            return handlerProps;
        }
        if (!CommonUtils.isEmpty(userName)) {
            handlerProps.put("user", userName);
        }
        // As the configuration file's credentials (SecureCredentials): the password only with "Save password"
        if (isSavePassword() && !CommonUtils.isEmpty(password)) {
            handlerProps.put("password", password);
        }
        if (!CommonUtils.isEmpty(secureProperties)) {
            handlerProps.put("properties", secureProperties);
        }
        return handlerProps;
    }

    void loadFromMap(@NotNull Map<String, Object> handlerMap) {
        userName = JSONUtils.getString(handlerMap, "user");
        password = JSONUtils.getString(handlerMap, "password");
        secureProperties.clear();
        secureProperties.putAll(JSONUtils.deserializeStringMap(handlerMap, "properties"));
    }

    @Override
    public boolean equals(Object obj) {
        if (!(obj instanceof DBWHandlerConfiguration source)) {
            return false;
        }
        return
            CommonUtils.equalObjects(this.id, source.id) &&
                CommonUtils.equalObjects(this.dataSource, source.dataSource) &&
                this.enabled == source.enabled &&
                CommonUtils.equalObjects(this.userName, source.userName) &&
                CommonUtils.equalObjects(this.password, source.password) &&
                this.savePassword == source.savePassword &&
                CommonUtils.equalObjects(this.properties, source.properties) &&
                CommonUtils.equalObjects(this.secureProperties, source.secureProperties);
    }

    public void resolveDynamicVariables(@NotNull IVariableResolver variableResolver) {
        userName = GeneralUtils.replaceVariables(userName, variableResolver);
        password = GeneralUtils.replaceVariables(password, variableResolver);
        for (Map.Entry<String, Object> prop : properties.entrySet()) {
            if (prop.getValue() instanceof String && CommonUtils.isNotEmpty((String) prop.getValue())) {
                prop.setValue(GeneralUtils.replaceVariables((String) prop.getValue(), variableResolver));
            }
        }
        for (Map.Entry<String, String> prop : secureProperties.entrySet()) {
            if (CommonUtils.isNotEmpty(prop.getValue())) {
                prop.setValue(GeneralUtils.replaceVariables(prop.getValue(), variableResolver));
            }
        }
    }

    public boolean hasValuableInfo() {
        return !CommonUtils.isEmpty(userName) ||
            !CommonUtils.isEmpty(password) ||
            !CommonUtils.isEmpty(properties) ||
            !CommonUtils.isEmpty(secureProperties);
    }

    @Override
    public String toString() {
        return id;
    }

}
