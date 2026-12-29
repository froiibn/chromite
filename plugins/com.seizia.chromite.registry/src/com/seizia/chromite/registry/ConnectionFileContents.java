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
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParseException;
import com.google.gson.JsonParser;
import com.seizia.chromite.model.DBPDataSourceConfigurationStorage;
import com.seizia.chromite.runtime.jobs.DataSourceMonitorJob;
import org.jkiss.code.NotNull;
import org.jkiss.code.Nullable;
import org.jkiss.dbeaver.DBException;
import org.jkiss.utils.CommonUtils;

import java.io.IOException;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;

/**
 * The connection files of a project as Chromite last read or wrote them, to find what was changed outside.
 *
 * 설계: 저장은 파일을 통째로 새로 쓰므로, 실행 중에 밖에서 고친 파일은 다음 저장이 지운다. 저장하기 전에 마지막으로 읽거나 쓴 내용과 비교한다. 시각이 아니라
 * 내용을 보는 까닭은 동기화 프로그램이 시각만 바꿀 때가 있기 때문이다. 없어진 파일은 바뀐 것이 아니다: 다음 저장이 다시 쓴다.
 * 다시 읽기는 연결 개체를 그 자리에서 바꾸거나 없앤다. 열린 연결은 옛 설정의 세션을 그대로 쥐고 있어, 설정이 달라지거나 연결이 없어지면 목록과 세션이 서로
 * 달라지거나 닫을 길이 없는 세션이 남는다. 그래서 그런 연결을 찾아({@link #findOpenConnections}) 먼저 닫게 한다.
 *
 * 변경 이력:
 * - 2026-12-29 최초 작성 (작업 1218, docs/chromite/connection-files.md "밖에서 바뀐 파일")
 */
final class ConnectionFileContents {

    private static final Gson GSON = new Gson();
    private static final String KEY_CONNECTIONS = "connections"; //$NON-NLS-1$
    private static final String KEY_NETWORK_PROFILES = "network-profiles"; //$NON-NLS-1$
    private static final String KEY_CONFIGURATION = "configuration"; //$NON-NLS-1$
    private static final String KEY_CONFIG_PROFILE = "config-profile"; //$NON-NLS-1$
    // What an open connection can change without another session
    private static final List<String> LABELS = List.of(
        RegistryConstants.ATTR_NAME, RegistryConstants.TAG_DESCRIPTION, RegistryConstants.ATTR_FOLDER);

    @NotNull
    private final DataSourceRegistry<?> registry;
    // By storage ID; none for a file that was not there
    private final Map<String, String> contents = new ConcurrentHashMap<>();

    ConnectionFileContents(@NotNull DataSourceRegistry<?> registry) {
        this.registry = registry;
    }

    void rememberAll(@NotNull Map<String, String> read) {
        contents.clear();
        contents.putAll(read);
    }

    void remember(@NotNull DBPDataSourceConfigurationStorage storage, @NotNull String content) {
        contents.put(storage.getStorageId(), content);
    }

    /**
     * Whether no file was read or written yet.
     */
    boolean isEmpty() {
        return contents.isEmpty();
    }

    /**
     * The name of a file whose content is not the last one read or written, or null.
     *
     * @param missing whether a file that is gone counts too
     * @throws DBException if a file can't be read now
     */
    @Nullable
    String findChangedFile(@NotNull List<DBPDataSourceConfigurationStorage> storages, boolean missing) throws DBException {
        if (!(registry.getConfigurationManager() instanceof DataSourceConfigurationManagerNIO files)) {
            return null;
        }
        for (DBPDataSourceConfigurationStorage storage : storages) {
            // The part of the user of the company's connections is merged with the policy when it is read
            if (CompanyPolicyConnections.isPolicyStorage(storage) || storage.isVirtual()) {
                continue;
            }
            String content = read(storage);
            if (content == null ? missing && contents.containsKey(storage.getStorageId())
                : !content.equals(contents.get(storage.getStorageId()))) {
                return storage.getStorageName();
            }
            if (files.isCredentialsFileChanged(storage)) {
                return DataSourceConfigurationManagerNIO.getCredentialsName(storage);
            }
        }
        return null;
    }

    /**
     * The names of the open connections that reading the files again would remove or change so that the open session no longer
     * fits: only the labels of a connection may change, and only while nothing runs in it.
     *
     * @throws DBException if a file, or a connection in use, can't be read; then the files must not be read again
     */
    @NotNull
    List<String> findOpenConnections() throws DBException {
        JsonObject before = new JsonObject();
        for (String content : contents.values()) {
            addSections(before, content);
        }
        JsonObject now = new JsonObject();
        Set<String> newLogins = new HashSet<>();
        for (DBPDataSourceConfigurationStorage storage : registry.getConfigurationManager().getConfigurationStorages()) {
            if (CompanyPolicyConnections.isPolicyStorage(storage)) {
                continue;
            }
            String content = read(storage);
            if (content != null) {
                try {
                    addSections(now, content);
                } catch (JsonParseException | IllegalStateException e) {
                    throw new DBException("Can't read " + storage.getStorageName(), e);
                }
            }
            if (registry.getConfigurationManager() instanceof DataSourceConfigurationManagerNIO files) {
                newLogins.addAll(files.findNewLogins(storage));
            }
        }
        List<String> names = new ArrayList<>();
        for (DataSourceDescriptor connection : registry.getDataSources()) {
            if (connection.isDetached() || connection.isProvided() || connection.isExternallyProvided()
                || CompanyPolicyConnections.isPolicyStorage(connection.getStorage())) {
                continue;
            }
            String id = connection.getId();
            JsonElement newEntry = get(now, KEY_CONNECTIONS, id);
            if (newEntry != null && DamagedConnection.isDamaged(GSON.fromJson(newEntry, Object.class))) {
                throw new DBException("Connection " + id + " can't be read");
            }
            if (!connection.isConnected() && !connection.isConnecting()) {
                continue;
            }
            JsonElement oldEntry = get(before, KEY_CONNECTIONS, id);
            String profile = getProfile(newEntry);
            if (newEntry == null || !withoutLabels(newEntry).equals(withoutLabels(oldEntry))
                || newLogins.contains(id)
                || profile != null && (newLogins.contains(DataSourceParser.PROFILE_ID_PREFIX + profile)
                    || !Objects.equals(get(before, KEY_NETWORK_PROFILES, profile), get(now, KEY_NETWORK_PROFILES, profile)))
                || !newEntry.equals(oldEntry) && DataSourceMonitorJob.isInUse(connection)) {
                names.add(connection.getName());
            }
        }
        return names;
    }

    @Nullable
    private String read(@NotNull DBPDataSourceConfigurationStorage storage) throws DBException {
        try {
            return DataSourceSerializerModern.readConfigurationText(
                registry.getProject(), storage, registry.getConfigurationManager(), null);
        } catch (IOException e) {
            throw new DBException("Can't read " + storage.getStorageName(), e);
        }
    }

    private static void addSections(@NotNull JsonObject target, @NotNull String content) {
        if (content.isBlank()) {
            return;
        }
        JsonObject configuration = JsonParser.parseString(content).getAsJsonObject();
        for (String section : List.of(KEY_CONNECTIONS, KEY_NETWORK_PROFILES)) {
            if (configuration.get(section) instanceof JsonObject entries) {
                if (!target.has(section)) {
                    target.add(section, new JsonObject());
                }
                entries.entrySet().forEach(entry -> target.getAsJsonObject(section).add(entry.getKey(), entry.getValue()));
            }
        }
    }

    @Nullable
    private static JsonElement get(@NotNull JsonObject configuration, @NotNull String section, @NotNull String id) {
        return configuration.get(section) instanceof JsonObject entries ? entries.get(id) : null;
    }

    @Nullable
    private static String getProfile(@Nullable JsonElement entry) {
        return entry instanceof JsonObject connection && connection.get(KEY_CONFIGURATION) instanceof JsonObject configuration
            && configuration.get(KEY_CONFIG_PROFILE) != null && configuration.get(KEY_CONFIG_PROFILE).isJsonPrimitive()
            ? CommonUtils.nullIfEmpty(configuration.get(KEY_CONFIG_PROFILE).getAsString()) : null;
    }

    @NotNull
    private static JsonObject withoutLabels(@Nullable JsonElement entry) {
        JsonObject settings = entry instanceof JsonObject connection ? connection.deepCopy() : new JsonObject();
        LABELS.forEach(settings::remove);
        return settings;
    }
}
