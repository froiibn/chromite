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

import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonPrimitive;
import org.jkiss.code.NotNull;
import org.jkiss.code.Nullable;
import org.jkiss.utils.CommonUtils;

import java.util.Collection;
import java.util.List;
import java.util.Map;

/**
 * A connection of a connection file that can't be read, kept as it is in the file.
 *
 * 설계: 저장은 등록된 연결만으로 파일을 새로 쓴다. 읽지 못한 연결은 등록되지 않으므로, 파일에 있던 모양 그대로(그 연결만 가리키는 가상 모델, 연결
 * 유형, 드라이버, 외부 구성과 저장된 비밀번호까지) 들고 있다가 저장할 때마다 다시 넣는다. 읽기 전에 모양을 보는 까닭은 읽다가 멈추면 연결과 레지스트리가
 * 반쯤 바뀐 채 남기 때문이다. 모르는 키는 새 버전의 것일 수 있어 손상으로 보지 않는다.
 *
 * 변경 이력:
 * - 2026-12-29 최초 작성 (작업 1203, docs/chromite/connection-files.md)
 *
 * @param content     a configuration that has only this connection and what it refers to
 * @param credentials its saved login and secrets, by node
 */
record DamagedConnection(
    @NotNull String id,
    @NotNull String name,
    @NotNull JsonObject content,
    @Nullable Map<String, Map<String, String>> credentials
) {
    private static final String KEY_CONNECTIONS = "connections"; //$NON-NLS-1$
    private static final String KEY_CONFIGURATION = "configuration"; //$NON-NLS-1$
    private static final String KEY_VIRTUAL_MODELS = "virtual-models"; //$NON-NLS-1$
    private static final String KEY_VIRTUAL_MODEL_ID = "virtual-model-id"; //$NON-NLS-1$
    private static final String KEY_CONNECTION_TYPES = "connection-types"; //$NON-NLS-1$
    private static final String KEY_DRIVERS = "drivers"; //$NON-NLS-1$
    private static final String KEY_EXTERNAL_CONFIGURATIONS = "external-configurations"; //$NON-NLS-1$

    private static final List<String> TEXTS = List.of(
        RegistryConstants.ATTR_PROVIDER, RegistryConstants.ATTR_DRIVER, RegistryConstants.ATTR_NAME, RegistryConstants.TAG_DESCRIPTION,
        RegistryConstants.ATTR_FOLDER, RegistryConstants.ATTR_LOCK_PASSWORD, KEY_VIRTUAL_MODEL_ID,
        DataSourceSerializerModern.ATTR_ORIGINAL_PROVIDER, DataSourceSerializerModern.ATTR_ORIGINAL_DRIVER,
        DataSourceSerializerModern.ATTR_DRIVER_SUBSTITUTION);
    private static final List<String> OBJECTS = List.of(
        KEY_CONFIGURATION, DataSourceSerializerModern.TAG_ORIGIN, "security", RegistryConstants.TAG_PROPERTIES, //$NON-NLS-1$
        RegistryConstants.TAG_EXTENSIONS);
    private static final List<String> TEXT_MAPS = List.of(RegistryConstants.TAG_CUSTOM_PROPERTIES, RegistryConstants.TAG_TAGS);
    private static final List<String> CONFIGURATION_TEXTS = List.of(
        RegistryConstants.ATTR_HOST, RegistryConstants.ATTR_PORT, RegistryConstants.ATTR_SERVER, RegistryConstants.ATTR_DATABASE,
        RegistryConstants.ATTR_URL, RegistryConstants.ATTR_USER, RegistryConstants.ATTR_PASSWORD, RegistryConstants.ATTR_HOME,
        RegistryConstants.ATTR_TYPE, RegistryConstants.ATTR_CONFIGURATION_TYPE, RegistryConstants.ATTR_COLOR,
        RegistryConstants.ATTR_AUTH_MODEL, "config-profile", "config-profile-source"); //$NON-NLS-1$ //$NON-NLS-2$
    private static final List<String> CONFIGURATION_TEXT_MAPS = List.of(
        RegistryConstants.TAG_PROPERTIES, RegistryConstants.TAG_PROVIDER_PROPERTIES, RegistryConstants.TAG_AUTH_PROPERTIES,
        "credentials"); //$NON-NLS-1$

    @NotNull
    static DamagedConnection create(
        @NotNull String id,
        @NotNull JsonObject configuration,
        @Nullable Map<String, Map<String, String>> credentials
    ) {
        JsonElement connection = configuration.getAsJsonObject(KEY_CONNECTIONS).get(id);
        JsonObject content = new JsonObject();
        copy(configuration, content, KEY_CONNECTIONS, id);
        String modelId = getText(connection, KEY_VIRTUAL_MODEL_ID);
        copy(configuration, content, KEY_VIRTUAL_MODELS, modelId == null ? id : modelId);
        copy(configuration, content, KEY_CONNECTION_TYPES, getText(get(connection, KEY_CONFIGURATION), RegistryConstants.ATTR_TYPE));
        copy(configuration, content, KEY_EXTERNAL_CONFIGURATIONS,
            getText(get(connection, DataSourceSerializerModern.TAG_ORIGIN), "$configuration")); //$NON-NLS-1$
        JsonObject drivers = new JsonObject();
        copy(get(configuration, KEY_DRIVERS), drivers,
            getText(connection, RegistryConstants.ATTR_PROVIDER), getText(connection, RegistryConstants.ATTR_DRIVER));
        copy(get(configuration, KEY_DRIVERS), drivers, getText(connection, DataSourceSerializerModern.ATTR_ORIGINAL_PROVIDER),
            getText(connection, DataSourceSerializerModern.ATTR_ORIGINAL_DRIVER));
        if (!drivers.isEmpty()) {
            content.add(KEY_DRIVERS, drivers);
        }
        String name = getText(connection, RegistryConstants.ATTR_NAME);
        return new DamagedConnection(id, toName(name, id), content, credentials);
    }

    /**
     * The name, or the ID of a connection without one.
     */
    @NotNull
    static String toName(@Nullable String name, @NotNull String id) {
        return !CommonUtils.isEmptyTrimmed(name) ? toLine(name) : CommonUtils.isEmptyTrimmed(id) ? "?" : toLine(id); //$NON-NLS-1$
    }

    /**
     * A name for a message: the file is not checked, so line ends and characters that are not seen are replaced.
     */
    @NotNull
    static String toLine(@NotNull String name) {
        return name.replaceAll("\\p{C}", "\uFFFD"); //$NON-NLS-1$ //$NON-NLS-2$
    }

    @Nullable
    String getFolder() {
        String folder = getText(content.getAsJsonObject(KEY_CONNECTIONS).get(id), RegistryConstants.ATTR_FOLDER);
        return CommonUtils.isEmpty(folder) ? null : folder;
    }

    /**
     * Puts the connection and what it refers to back into a configuration to save. What the configuration has already stays.
     */
    void addTo(@NotNull JsonObject configuration) {
        for (String section : content.keySet()) {
            if (section.equals(KEY_DRIVERS)) {
                JsonObject drivers = getOrAdd(configuration, KEY_DRIVERS);
                for (String provider : content.getAsJsonObject(KEY_DRIVERS).keySet()) {
                    addMissing(getOrAdd(drivers, provider), content.getAsJsonObject(KEY_DRIVERS).getAsJsonObject(provider));
                }
            } else {
                addMissing(getOrAdd(configuration, section), content.getAsJsonObject(section));
            }
        }
    }

    private static void addMissing(@NotNull JsonObject target, @NotNull JsonObject source) {
        for (Map.Entry<String, JsonElement> entry : source.entrySet()) {
            if (!target.has(entry.getKey())) {
                target.add(entry.getKey(), entry.getValue());
            }
        }
    }

    @NotNull
    private static JsonObject getOrAdd(@NotNull JsonObject object, @NotNull String name) {
        if (!(object.get(name) instanceof JsonObject)) {
            object.add(name, new JsonObject());
        }
        return object.getAsJsonObject(name);
    }

    private static void copy(@Nullable JsonElement source, @NotNull JsonObject target, @Nullable String section, @Nullable String name) {
        JsonElement value = section == null || name == null ? null : get(get(source, section), name);
        if (value != null) {
            getOrAdd(target, section).add(name, value);
        }
    }

    @Nullable
    private static JsonElement get(@Nullable JsonElement object, @NotNull String name) {
        return object instanceof JsonObject json ? json.get(name) : null;
    }

    @Nullable
    private static String getText(@Nullable JsonElement object, @NotNull String name) {
        return get(object, name) instanceof JsonPrimitive value ? value.getAsString() : null;
    }

    //////////////////////////////////////////////////////////
    // Structure

    /**
     * Whether a part of the connection (as Gson reads it into a map) is not of the kind it has to be. A part that is not there
     * is no damage, except the driver: without it there is no connection to register.
     */
    static boolean isDamaged(@Nullable Object connection) {
        if (!(connection instanceof Map<?, ?> con) || hasContainer(con, TEXTS) || hasOther(con, Map.class, OBJECTS)
            || TEXT_MAPS.stream().anyMatch(key -> isBadTextMap(con.get(key)))
            || isBadList(con.get(RegistryConstants.TAG_FILTERS), Map.class) || !hasDriver(con)) {
            return true;
        }
        if (con.get("security") instanceof Map<?, ?> security && hasOther(security, Collection.class, List.of("permission-restrictions"))) { //$NON-NLS-1$ //$NON-NLS-2$
            return true;
        }
        if (con.get(RegistryConstants.TAG_FILTERS) instanceof Collection<?> filters && filters.stream().anyMatch(filter ->
            hasOther((Map<?, ?>) filter, Collection.class, List.of(RegistryConstants.TAG_INCLUDE, RegistryConstants.TAG_EXCLUDE)))) {
            return true;
        }
        if (!(con.get(KEY_CONFIGURATION) instanceof Map<?, ?> cfg)) {
            return false;
        }
        return hasContainer(cfg, CONFIGURATION_TEXTS)
            || CONFIGURATION_TEXT_MAPS.stream().anyMatch(key -> isBadTextMap(cfg.get(key)))
            || isBadMap(cfg.get(RegistryConstants.TAG_EVENTS))
            || isBadMap(cfg.get(RegistryConstants.TAG_HANDLERS))
            || cfg.get(RegistryConstants.TAG_HANDLERS) instanceof Map<?, ?> handlers && handlers.values().stream().anyMatch(handler ->
                hasOther((Map<?, ?>) handler, Map.class, List.of(RegistryConstants.TAG_PROPERTIES)))
            || hasOther(cfg, Map.class, List.of(RegistryConstants.TAG_BOOTSTRAP))
            || cfg.get(RegistryConstants.TAG_BOOTSTRAP) instanceof Map<?, ?> bootstrap
                && hasOther(bootstrap, Collection.class, List.of(RegistryConstants.TAG_QUERY));
    }

    private static boolean hasDriver(@NotNull Map<?, ?> connection) {
        return !CommonUtils.isEmpty(CommonUtils.toString(connection.get(RegistryConstants.ATTR_PROVIDER)))
            && !CommonUtils.isEmpty(CommonUtils.toString(connection.get(RegistryConstants.ATTR_DRIVER)));
    }

    /**
     * A whole number where a text belongs is read as that text ("5432"). Gson gives every number as a Double, which would be
     * read and saved as "5432.0".
     */
    static void readNumbersAsText(@NotNull Map<String, Object> connection) {
        toText(connection, TEXTS);
        TEXT_MAPS.forEach(key -> toText(connection.get(key), null));
        if (connection.get(KEY_CONFIGURATION) instanceof Map<?, ?> cfg) {
            toText(cfg, CONFIGURATION_TEXTS);
            CONFIGURATION_TEXT_MAPS.forEach(key -> toText(cfg.get(key), null));
        }
    }

    @SuppressWarnings("unchecked")
    private static void toText(@Nullable Object object, @Nullable Collection<String> keys) {
        if (object instanceof Map<?, ?> map) {
            ((Map<String, Object>) map).replaceAll((key, value) -> (keys == null || keys.contains(key))
                && value instanceof Double number && number == Math.rint(number) && Math.abs(number) < Long.MAX_VALUE
                ? String.valueOf(number.longValue()) : value);
        }
    }

    private static boolean isContainer(@Nullable Object value) {
        return value instanceof Map || value instanceof Collection;
    }

    private static boolean hasContainer(@NotNull Map<?, ?> map, @NotNull Collection<String> keys) {
        return keys.stream().anyMatch(key -> isContainer(map.get(key)));
    }

    private static boolean hasOther(@NotNull Map<?, ?> map, @NotNull Class<?> type, @NotNull Collection<String> keys) {
        return keys.stream().map(map::get).anyMatch(value -> value != null && !type.isInstance(value));
    }

    private static boolean isBadTextMap(@Nullable Object value) {
        return value != null && !(value instanceof Map<?, ?> map && map.values().stream().noneMatch(DamagedConnection::isContainer));
    }

    private static boolean isBadMap(@Nullable Object value) {
        return value != null && !(value instanceof Map<?, ?> map && map.values().stream().allMatch(Map.class::isInstance));
    }

    private static boolean isBadList(@Nullable Object value, @NotNull Class<?> type) {
        return value != null && !(value instanceof Collection<?> list && list.stream().allMatch(type::isInstance));
    }
}
