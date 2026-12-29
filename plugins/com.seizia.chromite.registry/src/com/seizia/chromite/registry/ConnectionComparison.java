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

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.seizia.chromite.model.connection.ConnectionUrlMask;
import com.seizia.chromite.model.connection.DBPConnectionType;
import com.seizia.chromite.model.connection.DBPDriver;
import com.seizia.chromite.model.connection.DBPDriverConfigurationType;
import org.jkiss.code.NotNull;
import org.jkiss.code.Nullable;
import org.jkiss.utils.CommonUtils;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;

/**
 * What "Replace" would change in an existing connection.
 *
 * 설계:
 * <ul>
 *     <li>기존 연결도 내보낼 때와 같은 JSON으로 만들어 파일의 JSON과 항목마다 비교한다. 항목을 하나씩 정해 비교하면 나중에 생긴 설정이
 *     빠진 채 "같음"으로 보인다.</li>
 *     <li>비밀번호와 그 밖의 비밀은 다르다는 것만 남기고 값을 담지 않는다. 비밀번호 없이 내보낸 파일이면 기존 연결도 그렇게 만들어 비교하지 않는다.</li>
 *     <li>그룹은 비교하지 않는다. 받은 사람이 자기 트리에 맞게 옮긴 서버가 모두 바뀐 것으로 보이기 때문이다.</li>
 * </ul>
 *
 * 변경 이력:
 * - 2026-12-29 최초 작성 (작업 1164, docs/chromite/connection-transfer.md "기존 연결과 비교")
 * - 2026-12-29 네트워크 프로필은 가져온 뒤의 이름으로 비교함 (작업 1266, docs/chromite/connection-transfer.md "네트워크 프로필")
 */
public final class ConnectionComparison {

    public static final String NAME = RegistryConstants.ATTR_NAME;
    public static final String DRIVER = RegistryConstants.ATTR_DRIVER;
    public static final String USER = RegistryConstants.ATTR_USER;
    public static final String PASSWORD = RegistryConstants.ATTR_PASSWORD;
    public static final String VIRTUAL_MODEL = "virtual-model"; //$NON-NLS-1$

    private static final String DRIVER_SEPARATOR = "/"; //$NON-NLS-1$
    private static final String CFG_VIRTUAL_MODELS = "virtual-models"; //$NON-NLS-1$
    private static final List<String> ADDRESS = List.of(
        RegistryConstants.ATTR_DRIVER, RegistryConstants.ATTR_HOST, RegistryConstants.ATTR_PORT, RegistryConstants.ATTR_SERVER,
        RegistryConstants.ATTR_DATABASE);
    private static final String ATTR_VIRTUAL_MODEL_ID = "virtual-model-id"; //$NON-NLS-1$

    /**
     * One setting that differs.
     *
     * @param path     where the setting is in the configuration; the first element is one of the constants for those with a
     *                 meaning of their own
     * @param oldValue null: there is none
     * @param newValue null: there is none
     * @param hidden   a secret, or nothing that can be read: there are no values, they only differ
     */
    public record Change(@NotNull List<String> path, @Nullable String oldValue, @Nullable String newValue, boolean hidden) {
    }

    private ConnectionComparison() {
    }

    /**
     * @param existingConfiguration a configuration with the existing connection, as an export makes it
     * @param configuration         the configuration of the file
     * @param name                  the name that the connection of the file gets
     * @param profileNames          the names here of the network profiles of the file
     * @param account               replaces the one of the file, as in the import
     * @param existingPassword      the saved password of the existing connection, for a file without passwords
     */
    @NotNull
    static List<Change> compare(
        @NotNull JsonObject existingConfiguration,
        @NotNull String existingId,
        @NotNull JsonObject configuration,
        @NotNull String id,
        @NotNull String name,
        @NotNull Map<String, String> profileNames,
        @Nullable ConnectionTransfer.Account account,
        @Nullable String existingPassword
    ) {
        JsonObject existingJson = getConnection(existingConfiguration, existingId);
        JsonObject connectionJson = getConnection(configuration, id);
        Map<List<String>, String> oldValues = getValues(existingJson);
        Map<List<String>, String> newValues = getValues(connectionJson);
        newValues.put(List.of(NAME), name);
        if (!newValues.containsKey(List.of(ConnectionTransfer.CFG_CONFIG_PROFILE_SOURCE))) {
            newValues.computeIfPresent(
                List.of(ConnectionTransfer.CFG_CONFIG_PROFILE), (path, profile) -> profileNames.getOrDefault(profile, profile));
        }
        if (account != null) {
            boolean savePassword = !account.hasNoPassword();
            if (existingPassword != null) {
                oldValues.put(List.of(PASSWORD), existingPassword);
                oldValues.put(List.of(RegistryConstants.ATTR_SAVE_PASSWORD), String.valueOf(true));
            }
            put(newValues, List.of(USER), account.getUserName());
            put(newValues, List.of(PASSWORD), savePassword ? account.createPassword() : null);
            put(newValues, List.of(RegistryConstants.ATTR_SAVE_PASSWORD), savePassword ? String.valueOf(true) : null);
        }

        removeMadeUrl(oldValues, newValues);
        List<Change> changes = new ArrayList<>();
        Set<List<String>> paths = new LinkedHashSet<>(oldValues.keySet());
        paths.addAll(newValues.keySet());
        for (List<String> path : paths) {
            String oldValue = oldValues.get(path);
            String newValue = newValues.get(path);
            if (!Objects.equals(oldValue, newValue)) {
                changes.add(createChange(path, oldValue, newValue, configuration));
            }
        }
        if (!Objects.equals(
            getVirtualModel(existingConfiguration, existingJson, existingId), getVirtualModel(configuration, connectionJson, id))) {
            changes.add(new Change(List.of(VIRTUAL_MODEL), null, null, true));
        }
        return changes;
    }

    @NotNull
    private static JsonObject getConnection(@NotNull JsonObject configuration, @NotNull String id) {
        JsonObject connectionsJson = ConnectionTransfer.getObject(configuration, ConnectionTransfer.CFG_CONNECTIONS);
        JsonObject connectionJson = connectionsJson == null ? null : ConnectionTransfer.getObject(connectionsJson, id);
        return connectionJson == null ? new JsonObject() : connectionJson;
    }

    @Nullable
    private static JsonObject getVirtualModel(@NotNull JsonObject configuration, @NotNull JsonObject connectionJson, @NotNull String id) {
        JsonObject modelsJson = ConnectionTransfer.getObject(configuration, CFG_VIRTUAL_MODELS);
        String modelId = ConnectionTransfer.getString(connectionJson, ATTR_VIRTUAL_MODEL_ID);
        return modelsJson == null ? null : ConnectionTransfer.getObject(modelsJson, CommonUtils.isEmpty(modelId) ? id : modelId);
    }

    /**
     * The settings that have a value, by their path without the "configuration" level.
     */
    @NotNull
    private static Map<List<String>, String> getValues(@NotNull JsonObject connectionJson) {
        Map<List<String>, String> values = new LinkedHashMap<>();
        put(values, List.of(NAME), ConnectionTransfer.getString(connectionJson, RegistryConstants.ATTR_NAME));
        put(values, List.of(DRIVER), CommonUtils.notEmpty(ConnectionTransfer.getString(connectionJson, RegistryConstants.ATTR_PROVIDER))
            + DRIVER_SEPARATOR + CommonUtils.notEmpty(ConnectionTransfer.getString(connectionJson, RegistryConstants.ATTR_DRIVER)));
        JsonObject cfgJson = ConnectionTransfer.getObject(connectionJson, ConnectionTransfer.CFG_CONFIGURATION);
        if (cfgJson != null) {
            addValues(cfgJson, List.of(), values);
            // Older files have the login beside the other settings
            values.remove(List.of(ConnectionTransfer.CFG_CREDENTIALS, RegistryConstants.ATTR_USER));
            put(values, List.of(USER), ConnectionTransfer.getUserName(cfgJson));
            String password = values.remove(List.of(ConnectionTransfer.CFG_CREDENTIALS, RegistryConstants.ATTR_PASSWORD));
            if (password != null) {
                values.put(List.of(PASSWORD), password);
            }
            // What a connection has that says nothing else
            values.remove(List.of(RegistryConstants.ATTR_CONFIGURATION_TYPE), DBPDriverConfigurationType.MANUAL.name());
        }
        JsonObject otherJson = new JsonObject();
        for (Map.Entry<String, JsonElement> member : connectionJson.entrySet()) {
            switch (member.getKey()) {
                case ConnectionTransfer.CFG_CONFIGURATION, RegistryConstants.ATTR_NAME, RegistryConstants.ATTR_FOLDER,
                     RegistryConstants.ATTR_PROVIDER, RegistryConstants.ATTR_DRIVER -> {
                }
                default -> otherJson.add(member.getKey(), member.getValue());
            }
        }
        addValues(otherJson, List.of(), values);
        return values;
    }

    /**
     * The URL of a connection that is not set up by its URL is made from the address. The import adds one that is missing, and
     * a new one says nothing more than the address that changed.
     */
    private static void removeMadeUrl(@NotNull Map<List<String>, String> oldValues, @NotNull Map<List<String>, String> newValues) {
        List<String> url = List.of(RegistryConstants.ATTR_URL);
        List<String> type = List.of(RegistryConstants.ATTR_CONFIGURATION_TYPE);
        if (oldValues.containsKey(type) || newValues.containsKey(type)) {
            return;
        }
        boolean addressChanged = ADDRESS.stream()
            .anyMatch(name -> !Objects.equals(oldValues.get(List.of(name)), newValues.get(List.of(name))));
        if (addressChanged || !oldValues.containsKey(url) || !newValues.containsKey(url)) {
            oldValues.remove(url);
            newValues.remove(url);
        }
    }

    private static void addValues(@NotNull JsonObject json, @NotNull List<String> parentPath, @NotNull Map<List<String>, String> values) {
        for (Map.Entry<String, JsonElement> member : json.entrySet()) {
            List<String> path = new ArrayList<>(parentPath);
            path.add(member.getKey());
            JsonElement value = member.getValue();
            if (value.isJsonObject()) {
                addValues(value.getAsJsonObject(), path, values);
            } else if (value instanceof JsonArray array) {
                put(values, path, array.isEmpty() ? null : array.toString());
            } else if (value.isJsonPrimitive()) {
                put(values, path, value.getAsString());
            }
        }
    }

    private static void put(@NotNull Map<List<String>, String> values, @NotNull List<String> path, @Nullable String value) {
        if (CommonUtils.isEmpty(value)) {
            values.remove(path);
        } else {
            values.put(path, value);
        }
    }

    @NotNull
    private static Change createChange(
        @NotNull List<String> path,
        @Nullable String oldValue,
        @Nullable String newValue,
        @NotNull JsonObject configuration
    ) {
        String name = path.getLast();
        if (path.size() == 1) {
            switch (name) {
                case DRIVER -> {
                    return new Change(path, getDriverName(oldValue), getDriverName(newValue), false);
                }
                case RegistryConstants.ATTR_TYPE -> {
                    return new Change(
                        path, getConnectionTypeName(oldValue, configuration), getConnectionTypeName(newValue, configuration), false);
                }
                case RegistryConstants.ATTR_AUTH_MODEL -> {
                    return new Change(path, getAuthModelName(oldValue), getAuthModelName(newValue), false);
                }
                default -> {
                }
            }
        }
        // The filters are a list of objects, which says nothing as a text
        if (isSecret(path) || name.equals(RegistryConstants.TAG_FILTERS)) {
            return new Change(path, null, null, true);
        }
        String oldText = oldValue == null ? null : ConnectionUrlMask.mask(oldValue);
        String newText = newValue == null ? null : ConnectionUrlMask.mask(newValue);
        // Only a secret in it differs
        boolean hidden = Objects.equals(oldText, newText);
        return new Change(path, hidden ? null : oldText, hidden ? null : newText, hidden);
    }

    /**
     * Commands and initialization SQL are secrets too: a password may stand anywhere in them.
     */
    private static boolean isSecret(@NotNull List<String> path) {
        String name = path.getLast();
        if (name.equals(RegistryConstants.ATTR_SAVE_PASSWORD)) {
            return false;
        }
        boolean login = path.contains(ConnectionTransfer.CFG_CREDENTIALS) || path.contains(RegistryConstants.TAG_AUTH_PROPERTIES);
        boolean command = path.getFirst().equals(RegistryConstants.TAG_EVENTS) && name.equals(RegistryConstants.ATTR_COMMAND)
            || path.getFirst().equals(RegistryConstants.TAG_BOOTSTRAP) && name.equals(RegistryConstants.TAG_QUERY);
        // A driver takes the names that are secrets in its URL as properties too
        return login && !name.equals(RegistryConstants.ATTR_USER) || command || DataSourcesFileImport.isSecretName(name)
            || !ConnectionUrlMask.mask("?" + name + "=x").endsWith("=x"); //$NON-NLS-1$ //$NON-NLS-2$ //$NON-NLS-3$
    }

    /**
     * The import adds the types of the file that are not known here.
     */
    @Nullable
    private static String getConnectionTypeName(@Nullable String id, @NotNull JsonObject configuration) {
        if (id == null) {
            return null;
        }
        DBPConnectionType type = DataSourceProviderRegistry.getInstance().getConnectionType(id, null);
        if (type != null) {
            return type.getName();
        }
        JsonObject typesJson = ConnectionTransfer.getObject(configuration, ConnectionTransfer.CFG_CONNECTION_TYPES);
        JsonObject typeJson = typesJson == null ? null : ConnectionTransfer.getObject(typesJson, id);
        String name = typeJson == null ? null : ConnectionTransfer.getString(typeJson, RegistryConstants.ATTR_NAME);
        return CommonUtils.isEmpty(name) ? id : name;
    }

    @Nullable
    private static String getAuthModelName(@Nullable String id) {
        DataSourceAuthModelDescriptor authModel = id == null ? null : DataSourceProviderRegistry.getInstance().getAuthModel(id);
        return authModel == null ? id : authModel.getName();
    }

    /**
     * The name of a driver, or its ID if it is not installed here.
     */
    @Nullable
    private static String getDriverName(@Nullable String providerAndDriver) {
        if (providerAndDriver == null) {
            return null;
        }
        String[] ids = providerAndDriver.split(DRIVER_SEPARATOR, 2);
        DataSourceProviderDescriptor provider = DataSourceProviderRegistry.getInstance().getDataSourceProvider(ids[0]);
        DBPDriver driver = provider == null ? null : provider.getOriginalDriver(ids[1]);
        return driver == null ? ids[1] : driver.getFullName();
    }
}
