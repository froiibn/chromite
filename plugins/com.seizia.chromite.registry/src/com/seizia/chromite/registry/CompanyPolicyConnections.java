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
package com.seizia.chromite.registry;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import com.google.gson.JsonParseException;
import com.google.gson.ToNumberPolicy;
import com.seizia.chromite.Log;
import com.seizia.chromite.model.DBPDataSourceConfigurationStorage;
import com.seizia.chromite.model.DatabaseURL;
import com.seizia.chromite.model.app.DBPProject;
import com.seizia.chromite.model.connection.DBPAuthModelDescriptor;
import com.seizia.chromite.model.connection.DBPCompanyPolicy;
import com.seizia.chromite.model.connection.DBPConnectionConfiguration;
import com.seizia.chromite.model.connection.DBPConnectionType;
import com.seizia.chromite.model.connection.DBPDriver;
import com.seizia.chromite.model.connection.DBPDriverConfigurationType;
import com.seizia.chromite.model.data.json.JSONUtils;
import com.seizia.chromite.model.preferences.DBPPropertyDescriptor;
import com.seizia.chromite.runtime.DBWorkbench;
import org.jkiss.code.NotNull;
import org.jkiss.code.Nullable;
import org.jkiss.dbeaver.DBException;
import org.jkiss.utils.CommonUtils;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.Reader;
import java.io.StringReader;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;

/**
 * The project's connection files with the connections of the company policy as one more storage beside them.
 *
 * 설계: 회사가 주는 연결은 연결 파일이 하나 더 있는 것처럼 읽는다. 그래야 연결 목록, 그룹, 이벤트, 저장이 모두 있던 길로 가고, 연결을 새로 만드는
 * 코드가 둘이 되지 않는다. 읽을 때는 정책의 값에 사용자의 몫(로그인, 보기, 필터 등)을 얹고, 쓸 때는 사용자의 몫만 남긴다. 무엇을 남길지는 남길 것의
 * 목록으로 정한다: 연결에 새 설정이 생겨도 정책의 값이 사용자의 파일로 새지 않는다. 로그인은 다른 연결처럼 OS 보안 저장소에 둔다.
 * 이 클래스는 정책 파일을 쓸 수 있을 때만 쓰인다. 파일이 없거나 틀렸으면 사용자의 몫을 읽지도 쓰지도 않으므로, 파일이 다시 맞으면 그대로 돌아온다.
 * 앱은 프로젝트 하나(활성 프로젝트)의 연결만 보여 준다. 그 프로젝트에만 넣는다: 모든 프로젝트를 도는 코드에 같은 ID의 연결이 두 번 나오지 않는다.
 *
 * 변경 이력:
 * - 2026-12-26 최초 작성 (작업 740, docs/chromite/company-policy.md "회사가 주는 연결")
 * - 2026-12-29 사용자의 몫을 읽지 못하면 다음 저장이 덮어쓰기 전에 옆에 남김 (작업 1203, docs/chromite/connection-files.md)
 */
final class CompanyPolicyConnections extends DataSourceConfigurationManagerNIO {

    private static final Log log = Log.getLog(CompanyPolicyConnections.class);

    // Not data-sources*.json: those are connection files, also for earlier versions
    private static final String FILE_NAME = "company-policy-connections.json"; //$NON-NLS-1$
    private static final String STORAGE_SUB_ID = "-company-policy"; //$NON-NLS-1$

    private static final String KEY_CONNECTIONS = "connections"; //$NON-NLS-1$
    private static final String KEY_CONFIGURATION = "configuration"; //$NON-NLS-1$
    private static final String KEY_VIRTUAL_MODELS = "virtual-models"; //$NON-NLS-1$
    /**
     * What a user may set on a connection of the policy, beside the view of Object Explorer, the local client and the login.
     */
    private static final List<String> USER_KEYS = List.of(
        RegistryConstants.ATTR_SAVE_PASSWORD, RegistryConstants.TAG_FILTERS, RegistryConstants.TAG_CUSTOM_PROPERTIES,
        RegistryConstants.TAG_TAGS, RegistryConstants.TAG_EXTENSIONS);

    private static final Gson GSON = new GsonBuilder()
        .setPrettyPrinting()
        .disableHtmlEscaping()
        .setObjectToNumberStrategy(ToNumberPolicy.LONG_OR_DOUBLE)
        .create();

    private static final class Storage implements DBPDataSourceConfigurationStorage {
        @NotNull
        @Override
        public String getStorageId() {
            return FILE_NAME;
        }

        @Override
        public boolean isValid() {
            return true;
        }

        @Override
        public boolean isDefault() {
            return false;
        }

        @Override
        public boolean isVirtual() {
            return false;
        }

        @NotNull
        @Override
        public String getStorageSubId() {
            return STORAGE_SUB_ID;
        }
    }

    @NotNull
    private final DBPProject project;
    @NotNull
    private final Map<String, DBPCompanyPolicy.ConnectionOptions> connections;
    private final Storage storage = new Storage();
    private boolean userPartDamaged;

    private CompanyPolicyConnections(@NotNull DBPProject project, @NotNull DBPCompanyPolicy policy) {
        super(project);
        this.project = project;
        this.connections = policy.getConnections();
    }

    /**
     * The files of a project's own registry.
     */
    @NotNull
    static DataSourceConfigurationManagerNIO createManager(@NotNull DBPProject project) {
        DBPCompanyPolicy policy = DBPCompanyPolicy.getCurrent();
        return policy.getFile() == null || policy.getError() != null
            ? new DataSourceConfigurationManagerNIO(project) : new CompanyPolicyConnections(project, policy);
    }

    static boolean isPolicyStorage(@NotNull DBPDataSourceConfigurationStorage storage) {
        return storage instanceof Storage;
    }

    /**
     * Whether a connection of the user's own file has the ID of a connection of the policy, which only an edited file has:
     * the policy's is used.
     */
    static boolean isReplaced(
        @NotNull DataSourceConfigurationManager manager,
        @NotNull DBPDataSourceConfigurationStorage storage,
        @NotNull String id
    ) {
        return manager instanceof CompanyPolicyConnections policy && !isPolicyStorage(storage) && policy.connections.containsKey(id);
    }

    @Override
    public List<DBPDataSourceConfigurationStorage> getConfigurationStorages() {
        List<DBPDataSourceConfigurationStorage> storages = super.getConfigurationStorages();
        if (project.getWorkspace().getActiveProject() == project) {
            storages.add(storage);
        }
        return storages;
    }

    //////////////////////////////////////////////////////////
    // Configuration

    @Override
    public InputStream readConfiguration(@NotNull String name, @Nullable Collection<String> dataSourceIds) throws IOException {
        if (!name.equals(FILE_NAME)) {
            return super.readConfiguration(name, dataSourceIds);
        }
        Map<String, Object> userPart = readUserPart();
        Map<String, Object> userConnections = JSONUtils.getObject(userPart, KEY_CONNECTIONS);
        List<String> removed = userConnections.keySet().stream().filter(id -> !connections.containsKey(id)).toList();
        if (!removed.isEmpty()) {
            // The company took them back: as for a deleted connection, nothing of them stays
            removed.forEach(userConnections::remove);
            removed.forEach(JSONUtils.getObject(userPart, KEY_VIRTUAL_MODELS)::remove);
            writeUserPart(userPart);
        }
        Map<String, Object> merged = new LinkedHashMap<>();
        for (DBPCompanyPolicy.ConnectionOptions connection : connections.values()) {
            Map<String, Object> json = createConnection(connection, JSONUtils.getObject(userConnections, connection.id()));
            if (json != null) {
                merged.put(connection.id(), json);
            }
        }
        Map<String, Object> result = new LinkedHashMap<>();
        result.put(KEY_CONNECTIONS, merged);
        result.put(KEY_VIRTUAL_MODELS, JSONUtils.getObject(userPart, KEY_VIRTUAL_MODELS));
        return new ByteArrayInputStream(GSON.toJson(result).getBytes(StandardCharsets.UTF_8));
    }

    @Override
    public void writeConfiguration(@NotNull String name, @Nullable byte[] data) throws IOException {
        if (!name.equals(FILE_NAME)) {
            super.writeConfiguration(name, data);
            return;
        }
        Map<String, Object> saved = data == null ? new LinkedHashMap<>()
            : JSONUtils.parseMap(GSON, new StringReader(new String(data, StandardCharsets.UTF_8)));
        Map<String, Object> userConnections = new LinkedHashMap<>();
        for (Map.Entry<String, Map<String, Object>> connection : JSONUtils.getNestedObjects(saved, KEY_CONNECTIONS)) {
            Map<String, Object> userPart = getUserPart(connection.getValue());
            // A connection file leaves out what is off: here a view that is not the default one is kept whole
            Map<String, String> view = getView(connection.getValue());
            if (!view.equals(getDefaultView())) {
                userPart.putAll(view);
            }
            if (!userPart.isEmpty()) {
                userConnections.put(connection.getKey(), userPart);
            }
        }
        Map<String, Object> result = new LinkedHashMap<>();
        result.put(KEY_CONNECTIONS, userConnections);
        result.put(KEY_VIRTUAL_MODELS, JSONUtils.getObject(saved, KEY_VIRTUAL_MODELS));
        writeUserPart(result);
    }

    @NotNull
    private Map<String, Object> readUserPart() throws IOException {
        try (InputStream stream = super.readConfiguration(FILE_NAME, null)) {
            if (stream != null) {
                try (Reader reader = new InputStreamReader(stream, StandardCharsets.UTF_8)) {
                    Map<String, Object> userPart = JSONUtils.parseMap(GSON, reader);
                    if (!isMapOfMaps(userPart.get(KEY_CONNECTIONS)) || !isMapOfMaps(userPart.get(KEY_VIRTUAL_MODELS))) {
                        throw new JsonParseException("Not a file of connections");
                    }
                    userPartDamaged = false;
                    return userPart;
                }
            }
        } catch (JsonParseException e) {
            // The connections themselves do not depend on it. The next save writes a new one and keeps this one beside it
            userPartDamaged = true;
            log.error("Can't read " + FILE_NAME, e);
        }
        return new LinkedHashMap<>();
    }

    private static boolean isMapOfMaps(@Nullable Object value) {
        return value == null || value instanceof Map<?, ?> map && map.values().stream().allMatch(Map.class::isInstance);
    }

    private void writeUserPart(@NotNull Map<String, Object> userPart) throws IOException {
        Path file = project.getMetadataFolder(false).resolve(FILE_NAME);
        if (userPartDamaged && Files.exists(file)) {
            Files.copy(file, file.resolveSibling(FILE_NAME + ".damaged"), StandardCopyOption.REPLACE_EXISTING); //$NON-NLS-1$
        }
        userPartDamaged = false;
        userPart.values().removeIf(value -> value instanceof Map<?, ?> map && map.isEmpty());
        super.writeConfiguration(FILE_NAME, userPart.isEmpty() ? null : GSON.toJson(userPart).getBytes(StandardCharsets.UTF_8));
    }

    /**
     * What the user set on a connection but the view of Object Explorer, out of all that a connection file holds of it.
     */
    @NotNull
    private static Map<String, Object> getUserPart(@NotNull Map<String, Object> connection) {
        Map<String, Object> result = new LinkedHashMap<>();
        for (String key : USER_KEYS) {
            Object value = connection.get(key);
            if (value != null) {
                result.put(key, value);
            }
        }
        Object home = JSONUtils.getObject(connection, KEY_CONFIGURATION).get(RegistryConstants.ATTR_HOME);
        if (home != null) {
            result.put(KEY_CONFIGURATION, Map.of(RegistryConstants.ATTR_HOME, home));
        }
        return result;
    }

    @NotNull
    private static Map<String, String> getView(@NotNull Map<String, Object> connection) {
        DataSourceNavigatorSettings view = new DataSourceNavigatorSettings();
        DataSourceNavigatorSettingsUtils.loadSettingsFromMap(view, connection);
        return DataSourceNavigatorSettings.saveSettingsToMap(view);
    }

    @NotNull
    private static Map<String, String> getDefaultView() {
        return DataSourceNavigatorSettings.saveSettingsToMap(new DataSourceNavigatorSettings(DataSourceNavigatorSettings.getDefaultSettings()));
    }

    /**
     * The connection as a connection file has it: the policy's values, what a new connection of the driver starts with, and
     * the user's part.
     */
    @Nullable
    private static Map<String, Object> createConnection(
        @NotNull DBPCompanyPolicy.ConnectionOptions connection,
        @NotNull Map<String, Object> userPart
    ) {
        DataSourceProviderRegistry registry = DataSourceProviderRegistry.getInstance();
        DBPDriver driver = registry.findDriver(connection.providerId() + ":" + connection.driverId()); //$NON-NLS-1$
        if (driver == null) {
            log.error("Driver " + connection.driverId() + " of the company policy's connection " + connection.id() + " is not available");
            return null;
        }
        Map<String, Object> result = new LinkedHashMap<>();
        result.put(RegistryConstants.ATTR_PROVIDER, driver.getProviderId());
        result.put(RegistryConstants.ATTR_DRIVER, driver.getId());
        result.put(RegistryConstants.ATTR_NAME, connection.name());
        if (connection.readOnly()) {
            result.put(RegistryConstants.ATTR_READ_ONLY, true);
        }
        if (connection.folder() != null) {
            result.put(RegistryConstants.ATTR_FOLDER, connection.folder());
        }
        result.putAll(userPart.keySet().stream().anyMatch(DataSourceNavigatorSettings.NAVIGATOR_SETTINGS::contains)
            ? getView(userPart) : getDefaultView());
        Map<String, Object> user = getUserPart(userPart);
        Map<String, Object> configuration = createConfiguration(connection, driver);
        configuration.putAll(JSONUtils.getObject(user, KEY_CONFIGURATION));
        result.putAll(user);
        result.put(KEY_CONFIGURATION, configuration);
        return result;
    }

    @NotNull
    private static Map<String, Object> createConfiguration(
        @NotNull DBPCompanyPolicy.ConnectionOptions connection,
        @NotNull DBPDriver driver
    ) {
        DBPConnectionConfiguration configuration = new DBPConnectionConfiguration();
        if (connection.url() != null) {
            // The address in the URL is what the lists show and the connection rules match
            DBPConnectionConfiguration address = CommonUtils.isEmpty(driver.getSampleURL()) ? null
                : DatabaseURL.extractConfigurationFromUrl(driver.getSampleURL(), connection.url());
            if (address != null) {
                configuration = address;
            }
            configuration.setConfigurationType(DBPDriverConfigurationType.URL);
            configuration.setUrl(connection.url());
        } else {
            configuration.setConfigurationType(DBPDriverConfigurationType.MANUAL);
            configuration.setHostName(connection.host());
            configuration.setHostPort(connection.port() != null ? connection.port().toString()
                : connection.host() == null ? null : driver.getDefaultPort());
            configuration.setDatabaseName(connection.database() != null ? connection.database() : driver.getDefaultDatabase());
            try {
                configuration.setUrl(driver.getConnectionURL(configuration));
            } catch (DBException e) {
                // Made again when connecting, which shows the error
                log.debug("No URL for the company policy's connection " + connection.id(), e);
            }
        }
        if (connection.authModel() != null) {
            configuration.setAuthModelId(connection.authModel());
        }
        DBPAuthModelDescriptor authModel = driver.getDataSourceProvider().detectConnectionAuthModel(driver, configuration);
        DBPConnectionType type = DataSourceProviderRegistry.getInstance().getConnectionType(
            CommonUtils.notEmpty(connection.typeId()), DBPConnectionType.DEFAULT_TYPE);

        Map<String, Object> result = new LinkedHashMap<>();
        result.put(RegistryConstants.ATTR_HOST, configuration.getHostName());
        result.put(RegistryConstants.ATTR_PORT, configuration.getHostPort());
        result.put(RegistryConstants.ATTR_SERVER, configuration.getServerName());
        result.put(RegistryConstants.ATTR_DATABASE, configuration.getDatabaseName());
        result.put(RegistryConstants.ATTR_URL, configuration.getUrl());
        result.put(RegistryConstants.ATTR_CONFIGURATION_TYPE, configuration.getConfigurationType().toString());
        result.put(RegistryConstants.ATTR_TYPE, type.getId());
        result.put(RegistryConstants.ATTR_CLOSE_IDLE_ENABLED, type.isAutoCloseConnections());
        result.put(RegistryConstants.ATTR_AUTH_MODEL, authModel.getId());
        result.values().removeIf(Objects::isNull);

        // Options of the user for new connections of the provider (Options > PostgreSQL)
        Map<String, Object> providerProperties = new LinkedHashMap<>();
        for (DBPPropertyDescriptor property : driver.getProviderPropertyDescriptors()) {
            String value = DBWorkbench.getPlatform().getPreferenceStore().getString(property.getId());
            if (!CommonUtils.isEmpty(value)) {
                providerProperties.put(property.getId(), value);
            }
        }
        result.put(RegistryConstants.TAG_PROVIDER_PROPERTIES, providerProperties);
        return result;
    }

    //////////////////////////////////////////////////////////
    // Login

    @Nullable
    @Override
    Map<String, Map<String, Map<String, String>>> loadCredentials(@NotNull DBPDataSourceConfigurationStorage storage) throws DBException {
        Map<String, Map<String, Map<String, String>>> credentials = super.loadCredentials(storage);
        if (!isPolicyStorage(storage)) {
            return credentials;
        }
        Map<String, Map<String, Map<String, String>>> result = new LinkedHashMap<>();
        if (credentials != null) {
            result.putAll(credentials);
            if (result.keySet().retainAll(connections.keySet())) {
                try {
                    super.saveCredentials(storage, result);
                } catch (DBException e) {
                    log.error("The logins of connections the company policy no longer gives are still stored", e);
                }
            }
        }
        for (DBPCompanyPolicy.ConnectionOptions connection : connections.values()) {
            if (connection.user() != null) {
                result.computeIfAbsent(connection.id(), id -> new LinkedHashMap<>())
                    .computeIfAbsent(DataSourceParser.NODE_CONNECTION, node -> new LinkedHashMap<>())
                    .putIfAbsent(RegistryConstants.ATTR_USER, connection.user());
            }
        }
        return result;
    }

    @Override
    void saveCredentials(
        @NotNull DBPDataSourceConfigurationStorage storage,
        @NotNull Map<String, Map<String, Map<String, String>>> credentials
    ) throws DBException {
        if (isPolicyStorage(storage)) {
            // The policy's user name alone is not the user's login: a name changed in the policy has to arrive
            credentials.entrySet().removeIf(entry -> {
                DBPCompanyPolicy.ConnectionOptions connection = connections.get(entry.getKey());
                return connection != null && connection.user() != null && entry.getValue().equals(
                    Map.of(DataSourceParser.NODE_CONNECTION, Map.of(RegistryConstants.ATTR_USER, connection.user())));
            });
        }
        super.saveCredentials(storage, credentials);
    }
}
