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

import com.google.gson.JsonObject;
import com.seizia.chromite.model.data.json.JSONUtils;
import com.seizia.chromite.model.net.DBWHandlerConfiguration;
import com.seizia.chromite.model.net.DBWNetworkProfile;
import com.seizia.chromite.model.net.DBWNetworkProfileManager;
import com.seizia.chromite.runtime.DBWorkbench;
import com.seizia.chromite.utils.DataSourceUtils;
import org.jkiss.code.NotNull;
import org.jkiss.code.Nullable;
import org.jkiss.utils.CommonUtils;

import java.util.*;
import java.util.regex.Pattern;

/**
 * What becomes of the network profiles of a connection file when its connections are imported.
 *
 * 설계:
 * <ul>
 *     <li>같은 이름의 프로필이 이미 있으면 설정을 비교한다. 같으면 있는 것을 쓰고, 다르면 파일의 것을 "이름 (2)"로 더해 가져온 연결이 그것을
 *     쓰게 한다. 있는 것을 바꾸면 그것을 쓰던 연결이, 그대로 쓰면 가져온 연결이 다른 터널로 나간다.</li>
 *     <li>로그인(사용자 이름, 비밀번호, 개인 키의 내용과 경로, SSH 로그인 방식)은 비교하지 않는다. 인수인계를 받은 사람은 같은 터널을 자기
 *     계정과 자기 키 파일로 쓴다. 비교하면 같은 사람이 보낸 다음 파일이 그 사람의 키 경로로 "이름 (2)"를 더한다.</li>
 *     <li>전역 프로필을 읽지 못했으면 같은 이름이 거기 있을 수 있으므로 그 이름을 쓰지 않는다. 다시 읽었을 때 프로젝트 프로필이 전역 프로필을
 *     가려 기존 연결의 터널이 바뀐다.</li>
 *     <li>미리 보기와 가져오기가 같은 계산을 쓴다. 아무것도 바꾸지 않고 정하고, 바꾸는 것은 {@link #apply}와 {@link #fillLogins}뿐이다.</li>
 * </ul>
 *
 * 변경 이력:
 * - 2026-12-29 최초 작성 (작업 1266, docs/chromite/connection-transfer.md "네트워크 프로필")
 */
final class NetworkProfileImport {

    private static final String JUMP_SERVER = Pattern.quote(DataSourceUtils.PROP_JUMP_SERVER) + "\\d+\\."; //$NON-NLS-1$
    // The user name of a jump server, the key file and the agent's socket (SSHConstants) are plain properties (SSHUtils)
    private static final Pattern PLAIN_LOGIN = Pattern.compile(JUMP_SERVER + RegistryConstants.ATTR_NAME
        + "|(" + JUMP_SERVER + ")?(" + ForeignConnectionImport.SSH_PROP_KEY_PATH + "|agentAuthSockPath)"); //$NON-NLS-1$ //$NON-NLS-2$ //$NON-NLS-3$
    private static final Pattern LOGIN_METHOD = Pattern.compile(
        "(" + JUMP_SERVER + ")?" + ForeignConnectionImport.SSH_PROP_AUTH_TYPE); //$NON-NLS-1$ //$NON-NLS-2$

    private record SameProfile(@NotNull DBWNetworkProfile existing, @NotNull DBWNetworkProfile imported) {
    }

    private final DataSourceRegistry<?> registry;
    private final Map<String, String> names = new LinkedHashMap<>();
    private final Set<String> addedNames = new HashSet<>();
    private final List<SameProfile> sameProfiles = new ArrayList<>();
    private final List<String> renamed = new ArrayList<>();
    private final List<String> missing = new ArrayList<>();
    private final List<String> unread = new ArrayList<>();

    /**
     * @param configuration the configuration of the file, with the connections to import
     * @param secrets       the file has passwords and the other secure properties
     */
    NetworkProfileImport(@NotNull DataSourceRegistry<?> registry, @NotNull JsonObject configuration, boolean secrets) {
        this.registry = registry;
        JsonObject profilesJson = ConnectionTransfer.getObject(configuration, ConnectionTransfer.CFG_NETWORK_PROFILES);
        Set<String> fileNames = profilesJson == null ? Set.of() : profilesJson.keySet();
        DBWNetworkProfileManager manager = registry.getNetworkProfiles();
        for (String name : getUsedNames(configuration)) {
            JsonObject profileJson = profilesJson == null ? null : ConnectionTransfer.getObject(profilesJson, name);
            boolean unreadHere = manager.getProfile(null, name) == null && manager.getReadError() != null;
            if (unreadHere) {
                unread.add(name);
            }
            if (profileJson == null) {
                if (!unreadHere && manager.getProfile(null, name) == null) {
                    missing.add(name);
                }
                continue;
            }
            DBWNetworkProfile profile = parseProfile(name, profileJson);
            String newName = name;
            for (int i = 2; ; i++) {
                DBWNetworkProfile existing = manager.getProfile(null, newName);
                boolean free = newName.equals(name) ? !unreadHere : !fileNames.contains(newName);
                if (free && (existing == null || isSame(existing, profile, secrets))) {
                    if (existing == null) {
                        addedNames.add(newName);
                        if (!newName.equals(name)) {
                            renamed.add(newName);
                        }
                    } else {
                        sameProfiles.add(new SameProfile(existing, profile));
                    }
                    break;
                }
                newName = name + " (" + i + ")"; //$NON-NLS-1$ //$NON-NLS-2$
            }
            names.put(name, newName);
        }
    }

    /**
     * The name here of each profile of the file that a connection uses.
     */
    @NotNull
    Map<String, String> getNames() {
        return names;
    }

    /**
     * New names of the profiles that are added beside another one with their name.
     */
    @NotNull
    List<String> getRenamed() {
        return renamed;
    }

    /**
     * Profiles that are neither in the file nor here.
     */
    @NotNull
    List<String> getMissing() {
        return missing;
    }

    /**
     * Profiles that may be in the file of the global profiles, which could not be read.
     */
    @NotNull
    List<String> getUnread() {
        return unread;
    }

    /**
     * Gives the connections the new names, and leaves only the profiles to add.
     */
    void apply(@NotNull JsonObject configuration) {
        for (JsonObject cfgJson : getConnections(configuration)) {
            String name = getProfileName(cfgJson);
            if (name != null && names.containsKey(name)) {
                cfgJson.addProperty(ConnectionTransfer.CFG_CONFIG_PROFILE, names.get(name));
            }
        }
        JsonObject profilesJson = ConnectionTransfer.getObject(configuration, ConnectionTransfer.CFG_NETWORK_PROFILES);
        if (profilesJson == null) {
            return;
        }
        JsonObject addedJson = new JsonObject();
        names.forEach((name, newName) -> {
            if (addedNames.contains(newName)) {
                addedJson.add(newName, profilesJson.get(name));
            }
        });
        configuration.add(ConnectionTransfer.CFG_NETWORK_PROFILES, addedJson);
    }

    /**
     * Gives the logins of the file to the profiles here that are the same and have none. A login that is here stays.
     */
    void fillLogins() {
        boolean globalChanged = false;
        for (SameProfile same : sameProfiles) {
            if (!isLoginKnown(same.existing) || hasLogin(same.existing) || !hasLogin(same.imported)) {
                continue;
            }
            for (DBWHandlerConfiguration source : same.imported.getConfigurations()) {
                DBWHandlerConfiguration target = same.existing.getConfiguration(source.getId());
                if (target != null) {
                    copyLogin(source, target);
                }
            }
            globalChanged |= same.existing.isGlobal();
        }
        if (globalChanged) {
            // The profiles of the project are saved with its connections
            DBWorkbench.getPlatform().getNetworkProfiles().saveSettings();
        }
    }

    /**
     * False if the login could not be read: the profile looks as if it had none.
     */
    private boolean isLoginKnown(@NotNull DBWNetworkProfile profile) {
        return profile.isGlobal()
            ? DBWorkbench.getPlatform().getNetworkProfiles() instanceof GlobalNetworkProfileManager manager && manager.isLoginRead(profile)
            : !registry.getProject().isUseSecretStorage();
    }

    private static void copyLogin(@NotNull DBWHandlerConfiguration source, @NotNull DBWHandlerConfiguration target) {
        target.setUserName(source.getUserName());
        if (!CommonUtils.isEmpty(source.getPassword())) {
            target.setPassword(source.getPassword());
            target.setSavePassword(true);
        }
        source.getProperties().forEach((name, value) -> {
            if (isSecret(name, value)) {
                // From older settings: not into the settings file here
                target.setSecureProperty(name, value.toString());
            } else if (isLogin(name)) {
                target.setProperty(name, value);
            }
        });
        source.getSecureProperties().forEach((name, value) -> {
            if (isLogin(name)) {
                target.setSecureProperty(name, value);
            }
        });
    }

    private static boolean hasLogin(@NotNull DBWNetworkProfile profile) {
        for (DBWHandlerConfiguration handler : profile.getConfigurations()) {
            if (!CommonUtils.isEmpty(handler.getUserName()) || !CommonUtils.isEmpty(handler.getPassword())
                || hasLogin(handler.getProperties()) || hasLogin(handler.getSecureProperties())) {
                return true;
            }
        }
        return false;
    }

    private static boolean hasLogin(@NotNull Map<String, ?> properties) {
        return properties.entrySet().stream().anyMatch(property -> {
            String name = property.getKey();
            String value = CommonUtils.toString(property.getValue());
            return isSecret(name, value) || PLAIN_LOGIN.matcher(name).matches() && !value.isEmpty()
                // The other methods need a password or a key; the agent has them
                || LOGIN_METHOD.matcher(name).matches() && value.equals(ForeignConnectionImport.SSH_AUTH_AGENT);
        });
    }

    /**
     * "Save password" is no secret.
     */
    private static boolean isSecret(@NotNull String name, @Nullable Object value) {
        String text = CommonUtils.toString(value);
        return DataSourcesFileImport.isSecretName(name) && !text.isEmpty() && !DataSourcesFileImport.isYesNo(text);
    }

    private static boolean isLogin(@NotNull String name) {
        return PLAIN_LOGIN.matcher(name).matches() || LOGIN_METHOD.matcher(name).matches() || DataSourcesFileImport.isSecretName(name);
    }

    private static boolean isSame(@NotNull DBWNetworkProfile existing, @NotNull DBWNetworkProfile imported, boolean secrets) {
        return getSettings(existing, secrets).equals(getSettings(imported, secrets));
    }

    /**
     * The settings of the handlers without the logins, as text: numbers of a file and of the settings page have other types.
     */
    @NotNull
    private static Map<String, String> getSettings(@NotNull DBWNetworkProfile profile, boolean secrets) {
        Map<String, String> settings = new HashMap<>();
        for (DBWHandlerConfiguration handler : profile.getConfigurations()) {
            if (!handler.hasValuableInfo()) {
                // Not saved, so not in a file either
                continue;
            }
            settings.put(handler.getId(), String.valueOf(handler.isEnabled()));
            addSettings(settings, handler, handler.getProperties());
            if (secrets) {
                // A certificate. A file without passwords has none, so it says nothing about it
                addSettings(settings, handler, handler.getSecureProperties());
            }
        }
        return settings;
    }

    private static void addSettings(
        @NotNull Map<String, String> settings,
        @NotNull DBWHandlerConfiguration handler,
        @NotNull Map<String, ?> properties
    ) {
        properties.forEach((name, value) -> {
            String text = CommonUtils.toString(value);
            if (!text.isEmpty() && !isLogin(name)) {
                settings.put(handler.getId() + "/" + name, text); //$NON-NLS-1$
            }
        });
    }

    @NotNull
    private DBWNetworkProfile parseProfile(@NotNull String name, @NotNull JsonObject profileJson) {
        JsonObject profilesJson = new JsonObject();
        profilesJson.add(name, profileJson);
        JsonObject json = new JsonObject();
        json.add(ConnectionTransfer.CFG_NETWORK_PROFILES, profilesJson);
        // As the import reads it: the login is in the JSON
        return DataSourceParser.parseProfiles(
            new DataSourceParser.ContextParameters(registry.getProject(), new DataSourceConfigurationManagerBuffer(), Map.of()),
            JSONUtils.GSON.fromJson(json, JSONUtils.MAP_TYPE_TOKEN)).getFirst();
    }

    @NotNull
    private static Set<String> getUsedNames(@NotNull JsonObject configuration) {
        Set<String> names = new LinkedHashSet<>();
        for (JsonObject cfgJson : getConnections(configuration)) {
            String name = getProfileName(cfgJson);
            if (name != null) {
                names.add(name);
            }
        }
        return names;
    }

    /**
     * The network profile of a connection; null also for one of an external source, which is not in a file.
     */
    @Nullable
    private static String getProfileName(@NotNull JsonObject cfgJson) {
        return CommonUtils.isEmpty(ConnectionTransfer.getString(cfgJson, ConnectionTransfer.CFG_CONFIG_PROFILE_SOURCE))
            ? CommonUtils.nullIfEmpty(ConnectionTransfer.getString(cfgJson, ConnectionTransfer.CFG_CONFIG_PROFILE)) : null;
    }

    @NotNull
    private static List<JsonObject> getConnections(@NotNull JsonObject configuration) {
        List<JsonObject> result = new ArrayList<>();
        JsonObject connectionsJson = ConnectionTransfer.getObject(configuration, ConnectionTransfer.CFG_CONNECTIONS);
        if (connectionsJson != null) {
            for (String id : connectionsJson.keySet()) {
                JsonObject connectionJson = ConnectionTransfer.getObject(connectionsJson, id);
                JsonObject cfgJson = connectionJson == null ? null
                    : ConnectionTransfer.getObject(connectionJson, ConnectionTransfer.CFG_CONFIGURATION);
                if (cfgJson != null) {
                    result.add(cfgJson);
                }
            }
        }
        return result;
    }
}
