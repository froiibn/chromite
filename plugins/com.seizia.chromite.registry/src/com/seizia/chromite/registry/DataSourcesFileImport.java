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
import com.google.gson.JsonParseException;
import com.google.gson.JsonParser;
import com.seizia.chromite.model.DBConstants;
import com.seizia.chromite.model.app.DBPDataSourceRegistry;
import com.seizia.chromite.model.connection.DBPDriverConfigurationType;
import org.jkiss.code.NotNull;
import org.jkiss.code.Nullable;
import org.jkiss.dbeaver.DBException;
import org.jkiss.utils.CommonUtils;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

/**
 * Reads a project's {@code data-sources.json} for the import preview.
 *
 * 설계:
 * <ul>
 *     <li>이 파일은 레지스트리가 쓰는 형식 그대로라, 다른 도구의 파일처럼 {@link ForeignConnection}으로 줄이지 않고 {@link ConnectionTransfer}의
 *     가져오기 파일로 넘긴다. 그래서 네트워크 설정, 연결 유형, 필터, 초기화 SQL 같은 설정이 그대로 온다. 이름 변경 전의 이름은
 *     {@link LegacyNames}로 바꾼다.</li>
 *     <li>자격 증명은 가져오지 않는다. 저장된 비밀번호는 보통 이 파일이 아니라 옆의 암호화한 파일에 있고 그 파일은 읽지 않는다. 이 파일에
 *     평문으로 남은 값(예전 형식의 {@code password}, 인증 속성, 드라이버 속성, URL)은 이름으로 찾아 뺀다. 어느 드라이버가 어떤 이름을 쓰는지
 *     다 알 수 없어, 비밀 값의 이름으로 보이면 뺀다(연결할 때 다시 묻는 쪽이 남기는 쪽보다 낫다). 사용자 이름은 남긴다.
 *     초기화 SQL과 셸 명령은 문장이라 그 안에 적은 비밀번호는 찾지 못한다.</li>
 *     <li>호스트·포트·데이터베이스로 만든 연결의 URL은 가져오지 않는다. {@link ConnectionTransfer}가 그 값으로 다시 만든다. URL로 만든
 *     연결의 URL만 {@link UrlSecrets}를 거쳐 가져온다.</li>
 *     <li>프로젝트의 것(인증 프로필, 저장한 필터, 외부 구성)은 가져오지 않는다. 네트워크 프로필은 연결이 쓰는 것만 가져온다.</li>
 *     <li>연결 전후의 셸 명령은 그대로 둔다. 처음 실행하기 전에 승인을 묻는다(docs/chromite/shell-command-approval.md).</li>
 *     <li>JSON 오류의 문구에는 파일 내용이 들어갈 수 있어 읽을 수 없다는 것만 알린다.</li>
 * </ul>
 *
 * 변경 이력:
 * - 2026-12-28 최초 작성 (작업 945, docs/chromite/connection-transfer.md "data-sources.json")
 */
public final class DataSourcesFileImport {

    private static final String CFG_NETWORK_PROFILES = "network-profiles"; //$NON-NLS-1$
    private static final String CFG_CONFIGURATION = "configuration"; //$NON-NLS-1$
    private static final String CFG_CREDENTIALS = "credentials"; //$NON-NLS-1$
    private static final String CFG_PROFILE = "config-profile"; //$NON-NLS-1$
    private static final String CFG_PROFILE_SOURCE = "config-profile-source"; //$NON-NLS-1$
    /**
     * Sections taken over besides the network profiles.
     */
    private static final Set<String> KEPT_SECTIONS = Set.of(
        ConnectionTransfer.CFG_CONNECTIONS, "connection-types", "virtual-models"); //$NON-NLS-1$ //$NON-NLS-2$
    /**
     * Where the connection came from (a cloud, a shared configuration): not reachable from here.
     */
    private static final String ATTR_ORIGIN = "origin"; //$NON-NLS-1$

    // Names of secret values, compared in lower case without punctuation
    private static final List<String> SECRET_NAME_PARTS = List.of(
        "password", "passwd", "pwd", "passphrase", "secret", "token", "credential", "apikey"); //$NON-NLS-1$ //$NON-NLS-2$ //$NON-NLS-3$ //$NON-NLS-4$ //$NON-NLS-5$ //$NON-NLS-6$ //$NON-NLS-7$ //$NON-NLS-8$
    // Only at the end: "privateKeyPath" and the like name a file
    private static final List<String> SECRET_NAME_ENDS = List.of(
        "pass", "privatekey", "privatekeybase64", "pvtkey", "accesskey", "keyvalue"); //$NON-NLS-1$ //$NON-NLS-2$ //$NON-NLS-3$ //$NON-NLS-4$ //$NON-NLS-5$ //$NON-NLS-6$

    private static final Set<String> UNUSED_WITHOUT_SECRETS = Set.of(
        RegistryConstants.ATTR_SAVE_PASSWORD, RegistryConstants.ATTR_SHARED_CREDENTIALS);

    private static final List<String> ADDRESS_PARTS = List.of(
        RegistryConstants.ATTR_HOST, RegistryConstants.ATTR_PORT, RegistryConstants.ATTR_SERVER, RegistryConstants.ATTR_DATABASE);
    /**
     * An Oracle connection of this type is made from its URL, also when it is not marked as a URL connection.
     */
    private static final String PROP_ORACLE_CONNECTION_TYPE = DBConstants.INTERNAL_PROP_PREFIX + "connection-type@"; //$NON-NLS-1$
    private static final String ORACLE_CUSTOM = "CUSTOM"; //$NON-NLS-1$

    private DataSourcesFileImport() {
    }

    /**
     * Reads the file; conflicts are checked against the target registry. Nothing is changed.
     */
    @NotNull
    public static ConnectionTransfer.ImportFile read(@NotNull Path file, @NotNull DBPDataSourceRegistry target) throws DBException {
        if (!(target instanceof DataSourceRegistry<?> registry)) {
            throw new DBException("Unsupported connection registry: " + target.getClass().getName());
        }
        String text;
        try {
            text = new String(Files.readAllBytes(file), StandardCharsets.UTF_8);
        } catch (IOException e) {
            throw new DBException("Cannot read " + file, e);
        }
        JsonObject source;
        try {
            JsonElement element = JsonParser.parseString(LegacyNames.map(text.startsWith("\uFEFF") ? text.substring(1) : text)); //$NON-NLS-1$
            source = element.isJsonObject() ? element.getAsJsonObject() : null;
        } catch (JsonParseException e) {
            source = null;
        }
        JsonObject connections = source == null ? null : getObject(source, ConnectionTransfer.CFG_CONNECTIONS);
        if (connections == null) {
            throw new DBException("The file is not a data-sources.json file, or it is encrypted");
        }

        JsonObject configuration = new JsonObject();
        for (String section : KEPT_SECTIONS) {
            JsonObject content = getObject(source, section);
            if (content != null) {
                configuration.add(section, content);
            }
        }
        configuration.add(ConnectionTransfer.CFG_FOLDERS, getFolders(getObject(source, ConnectionTransfer.CFG_FOLDERS)));

        Set<String> profileNames = new HashSet<>();
        for (String id : connections.keySet()) {
            JsonObject connection = getObject(connections, id);
            if (connection == null) {
                continue;
            }
            JsonObject settings = getObject(connection, CFG_CONFIGURATION);
            String user = settings == null ? null : getUser(settings);
            connection.remove(ATTR_ORIGIN);
            removeSecrets(connection);
            if (settings == null) {
                continue;
            }
            settings.remove(RegistryConstants.TAG_AUTH_PROPERTIES);
            putUser(settings, user);
            cleanAddress(settings);
            String profile = getString(settings, CFG_PROFILE);
            if (profile != null && CommonUtils.isEmpty(getString(settings, CFG_PROFILE_SOURCE))) {
                profileNames.add(profile);
            }
        }
        configuration.add(CFG_NETWORK_PROFILES, getProfiles(getObject(source, CFG_NETWORK_PROFILES), profileNames));
        return ConnectionTransfer.readConfiguration(configuration, false, Map.of(), Map.of(), registry);
    }

    /**
     * Leaves either the host, port and database or the URL: the one that the connection is made from.
     */
    private static void cleanAddress(@NotNull JsonObject settings) {
        JsonObject providerProperties = getObject(settings, RegistryConstants.TAG_PROVIDER_PROPERTIES);
        boolean usesUrl = DBPDriverConfigurationType.URL.toString().equals(getString(settings, RegistryConstants.ATTR_CONFIGURATION_TYPE))
            || providerProperties != null && ORACLE_CUSTOM.equals(getString(providerProperties, PROP_ORACLE_CONNECTION_TYPE))
            || ADDRESS_PARTS.stream().allMatch(part -> CommonUtils.isEmpty(getString(settings, part)));
        // A password may be typed into them: "u:password@host", "database?password=x"
        boolean cleanParts = ADDRESS_PARTS.stream().noneMatch(part -> {
            String value = CommonUtils.notEmpty(getString(settings, part));
            return UrlSecrets.hasSecretParameter(value) || value.indexOf('@') >= 0 && !part.equals(RegistryConstants.ATTR_DATABASE);
        });
        if (!usesUrl && cleanParts) {
            settings.remove(RegistryConstants.ATTR_URL);
            return;
        }
        String url = CommonUtils.notEmpty(getString(settings, RegistryConstants.ATTR_URL));
        String cleanUrl = UrlSecrets.remove(url);
        if (!cleanParts || !cleanUrl.equals(url)) {
            ADDRESS_PARTS.forEach(settings::remove);
        }
        settings.addProperty(RegistryConstants.ATTR_URL, cleanUrl);
    }

    /**
     * The folders by their full path. The file may name a nested folder by its own name with the path of its parent.
     */
    @NotNull
    private static JsonObject getFolders(@Nullable JsonObject source) {
        JsonObject folders = new JsonObject();
        if (source != null) {
            for (String name : source.keySet()) {
                JsonObject folder = getObject(source, name);
                if (folder != null) {
                    String parent = getString(folder, RegistryConstants.ATTR_PARENT);
                    folder.remove(RegistryConstants.ATTR_PARENT);
                    folders.add(parent == null ? name : parent + "/" + name, folder); //$NON-NLS-1$
                }
            }
        }
        return folders;
    }

    /**
     * The network profiles with these names, without their secrets.
     */
    @NotNull
    private static JsonObject getProfiles(@Nullable JsonObject source, @NotNull Set<String> names) {
        JsonObject profiles = new JsonObject();
        if (source != null) {
            for (String id : source.keySet()) {
                JsonObject profile = getObject(source, id);
                if (profile == null) {
                    continue;
                }
                String name = CommonUtils.toString(getString(profile, RegistryConstants.ATTR_NAME), id);
                if (names.contains(name)) {
                    removeSecrets(profile);
                    // Connections refer to a profile by its name
                    profiles.add(name, profile);
                }
            }
        }
        return profiles;
    }

    //////////////////////////////////////////////////////////
    // Secrets

    /**
     * Removes every member with the name of a secret, also in nested objects. The network handlers keep their user names.
     * A yes/no value is a setting ("encrypt password"), except that no password is saved any more.
     */
    static void removeSecrets(@NotNull JsonObject object) {
        for (String name : new ArrayList<>(object.keySet())) {
            JsonElement value = object.get(name);
            if (isSecretName(name) && (!isYesNo(value) || UNUSED_WITHOUT_SECRETS.contains(name))) {
                object.remove(name);
            } else if (RegistryConstants.TAG_HANDLERS.equals(name) && value.isJsonObject()) {
                for (String id : value.getAsJsonObject().keySet()) {
                    JsonObject handler = getObject(value.getAsJsonObject(), id);
                    if (handler != null) {
                        String user = getUser(handler);
                        removeSecrets(handler);
                        putUser(handler, user);
                    }
                }
            } else {
                removeNestedSecrets(value);
            }
        }
    }

    private static void removeNestedSecrets(@NotNull JsonElement value) {
        if (value.isJsonObject()) {
            removeSecrets(value.getAsJsonObject());
        } else if (value instanceof JsonArray array) {
            array.forEach(DataSourcesFileImport::removeNestedSecrets);
        }
    }

    private static boolean isYesNo(@NotNull JsonElement value) {
        return value.isJsonPrimitive() && isYesNo(value.getAsString());
    }

    static boolean isYesNo(@NotNull String value) {
        return value.equalsIgnoreCase("true") || value.equalsIgnoreCase("false"); //$NON-NLS-1$ //$NON-NLS-2$
    }

    static boolean isSecretName(@NotNull String name) {
        StringBuilder letters = new StringBuilder(name.length());
        for (char c : name.toLowerCase(Locale.ENGLISH).toCharArray()) {
            if (Character.isLetterOrDigit(c)) {
                letters.append(c);
            }
        }
        String key = letters.toString();
        return SECRET_NAME_PARTS.stream().anyMatch(key::contains) || SECRET_NAME_ENDS.stream().anyMatch(key::endsWith);
    }

    /**
     * The user name next to the password (older files) or with it under "credentials".
     */
    @Nullable
    private static String getUser(@NotNull JsonObject settings) {
        String user = getString(settings, RegistryConstants.ATTR_USER);
        JsonObject credentials = getObject(settings, CFG_CREDENTIALS);
        return user != null || credentials == null ? user : getString(credentials, RegistryConstants.ATTR_USER);
    }

    private static void putUser(@NotNull JsonObject settings, @Nullable String user) {
        settings.remove(RegistryConstants.ATTR_USER);
        if (!CommonUtils.isEmpty(user)) {
            JsonObject credentials = new JsonObject();
            credentials.addProperty(RegistryConstants.ATTR_USER, user);
            settings.add(CFG_CREDENTIALS, credentials);
        }
    }

    @Nullable
    private static JsonObject getObject(@NotNull JsonObject object, @NotNull String name) {
        JsonElement element = object.get(name);
        return element != null && element.isJsonObject() ? element.getAsJsonObject() : null;
    }

    @Nullable
    private static String getString(@NotNull JsonObject object, @NotNull String name) {
        JsonElement element = object.get(name);
        return element != null && element.isJsonPrimitive() ? element.getAsString() : null;
    }
}
