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
package com.seizia.chromite.registry;

import com.google.gson.FormattingStyle;
import com.google.gson.stream.JsonWriter;
import org.jkiss.code.NotNull;
import org.jkiss.code.Nullable;
import org.jkiss.dbeaver.DBException;
import com.seizia.chromite.Log;
import com.seizia.chromite.model.DBPDataSourceContainer;
import com.seizia.chromite.model.WorkspaceConfigEventManager;
import com.seizia.chromite.model.app.DBPPlatform;
import com.seizia.chromite.model.data.json.JSONUtils;
import com.seizia.chromite.model.net.DBWNetworkProfile;
import com.seizia.chromite.model.net.DBWNetworkProfileManager;
import com.seizia.chromite.model.net.DBWNetworkProfileProvider;
import com.seizia.chromite.model.net.DBWNetworkProfileUsageProvider;
import com.seizia.chromite.model.secret.DBSSecretController;
import com.seizia.chromite.registry.internal.RegistryMessages;
import com.seizia.chromite.runtime.DBWorkbench;
import com.seizia.chromite.utils.RuntimeUtils;
import org.jkiss.utils.CommonUtils;

import java.io.IOException;
import java.io.StringWriter;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.stream.Collectors;

/**
 * Global network profile manager.
 *
 * 설계(Chromite): 데스크톱에서 전역 프로필의 사용자 이름, 비밀번호, 보안 속성은 {@code network-profiles.json}이 아니라 작업 공간
 * 보안 저장소의 프로필 비밀에 있다. 프로필을 읽을 때 그 비밀도 함께 읽는다: 프로젝트 프로필과 연결이 읽을 때 저장된 자격 증명을
 * 함께 읽는 것과 같다. 그래서 메모리의 프로필이 저장된 상태 그대로이고, 저장({@link #saveSettings})은 메모리 상태를 그대로 쓴다.
 * 비밀을 읽지 못한 프로필은 그 비밀을 저장하지 않는다(프로젝트 자격 증명의 "읽지 못함"과 같은 이유).
 *
 * 변경 이력:
 * - 2026-12-19 다시 시작한 뒤 전역 프로필을 비밀 없이 읽어(연결할 때만 읽음), Network Profiles의 OK가 모든 전역 프로필의 저장된
 *   사용자 이름과 SSH·프록시 비밀번호를 지웠다. 읽을 때 비밀도 읽는다(결함 455, docs/chromite/swing-conn-advanced.md "네트워크 프로필")
 * - 2026-12-29 저장하지 못한 것과 비밀을 읽지 못해 저장하지 않은 것을 화면에 보임 (작업 1221, docs/chromite/settings-files.md)
 * - 2026-12-29 파일을 읽지 못했으면 저장하지 않음. 손상된 파일이 프로필을 쓰는 모든 곳에서 예외를 내던 것도 고침
 *   (작업 1245, docs/chromite/settings-files.md)
 * - 2026-12-29 {@link #getReadError}: 읽지 못한 프로필을 쓰는 연결이 열리지 않게 함 (작업 1245, docs/chromite/swing-conn-advanced.md)
 * - 2026-12-29 {@link #isLoginRead}: 가져오기가 읽지 못한 로그인을 없는 것으로 보지 않게 함 (작업 1266, docs/chromite/connection-transfer.md)
 */
public final class GlobalNetworkProfileManager extends DBWNetworkProfileManager implements DBWNetworkProfileUsageProvider {
    public static final String CONFIG_FILE_NAME = "network-profiles.json";

    private static final Log log = Log.getLog(GlobalNetworkProfileManager.class);

    private final DBPPlatform platform;
    // IDs of the loaded profiles whose secrets could not be read
    private final Set<String> unreadSecrets = ConcurrentHashMap.newKeySet();
    private final SaveErrorNotice saveError = new SaveErrorNotice();
    // Saving would write a file without the profiles that were not read
    private volatile Throwable readError;

    GlobalNetworkProfileManager(@NotNull DBPPlatform platform) {
        this.platform = platform;
        WorkspaceConfigEventManager.addConfigChangedListener(CONFIG_FILE_NAME, o -> reloadProfiles());
    }

    @NotNull
    @Override
    public Map<String, String> findLocalProfileConflicts(@NotNull String profileName) throws DBException {
        return getUsageProvider().findLocalProfileConflicts(profileName);
    }

    @NotNull
    @Override
    public List<ProjectConnections> findGlobalProfileConnections(@NotNull String profileName) throws DBException {
        return getUsageProvider().findGlobalProfileConnections(profileName);
    }

    @NotNull
    private DBWNetworkProfileUsageProvider getUsageProvider() {
        DBWNetworkProfileUsageProvider provider = RuntimeUtils.getObjectAdapter(
            platform.getWorkspace(), DBWNetworkProfileUsageProvider.class, true);
        if (provider == null) {
            log.warn("Workspace does not provide network profile usage queries; using project registries");
            return new LegacyNetworkProfileUsageProvider(platform.getWorkspace());
        }
        return provider;
    }

    @NotNull
    @Override
    protected List<DBWNetworkProfile> loadProfiles() {
        readError = null;
        try {
            String npConfig = DBWorkbench.getPlatform().getConfigurationController().loadConfigurationFile(CONFIG_FILE_NAME);
            if (!CommonUtils.isEmpty(npConfig)) {
                Map<String, Object> json = JSONUtils.GSON.fromJson(npConfig, JSONUtils.MAP_TYPE_TOKEN);
                List<DBWNetworkProfile> profiles = DataSourceParser.parseProfiles(
                    new DataSourceParser.ContextParameters(
                        null,
                        usesGlobalSecretController() ? null : new DataSourceConfigurationManagerBuffer(),
                        Map.of()
                    ),
                    json
                );
                if (usesGlobalSecretController()) {
                    resolveProfileSecrets(profiles);
                }
                return profiles;
            }
        } catch (DBException | RuntimeException e) {
            log.error("Error loading global network profiles", e);
            readError = e instanceof DBException
                ? e : new DBException("Error parsing configuration file '" + CONFIG_FILE_NAME + "'", e);
        }
        return super.loadProfiles();
    }

    @Nullable
    @Override
    public Throwable getReadError() {
        getProfiles();
        return readError;
    }

    /**
     * False if the saved login of the profile could not be read: the profile looks as if it had none.
     */
    boolean isLoginRead(@NotNull DBWNetworkProfile profile) {
        return !unreadSecrets.contains(profile.getProfileId());
    }

    /**
     * Reads the user names, passwords and secure properties of the loaded profiles from the workspace secure storage,
     * as a project's profiles get theirs from its saved credentials when they are loaded. A profile whose secret
     * can't be read is remembered: saving it would write its empty state over the stored secret.
     */
    private void resolveProfileSecrets(@NotNull List<DBWNetworkProfile> profiles) {
        unreadSecrets.clear();
        DBSSecretController secretController;
        try {
            secretController = getSecretController();
        } catch (DBException e) {
            log.error("Error reading global network profile secrets", e);
            profiles.forEach(profile -> unreadSecrets.add(profile.getProfileId()));
            return;
        }
        for (DBWNetworkProfile profile : profiles) {
            try {
                profile.resolveSecrets(secretController);
            } catch (DBException e) {
                log.error("Error reading the secrets of global network profile '" + profile.getProfileName() + "'", e);
                unreadSecrets.add(profile.getProfileId());
            }
        }
    }

    @Override
    public void saveSettings() {
        Throwable error = readError;
        if (error != null) {
            saveError.failed(RegistryMessages.network_profiles_title, RegistryMessages.network_profiles_not_saved_unread, error);
            return;
        }
        try {
            List<DBWNetworkProfile> profiles = getProfiles();
            DataSourceParser.ContextParameters contextParameters = new DataSourceParser.ContextParameters(
                null,
                usesGlobalSecretController() ? null : new DataSourceConfigurationManagerBuffer(),
                new LinkedHashMap<>()
            );
            StringWriter strWriter = new StringWriter();
            JsonWriter jsonWriter = new JsonWriter(strWriter);
            jsonWriter.setFormattingStyle(FormattingStyle.PRETTY);
            jsonWriter.setIndent("\t");
            jsonWriter.beginObject();
            DataSourceParser.saveNetworkProfiles(contextParameters, jsonWriter, profiles);
            jsonWriter.endObject();
            jsonWriter.flush();
            DBWorkbench.getPlatform().getConfigurationController().saveConfigurationFile(
                CONFIG_FILE_NAME,
                strWriter.toString()
            );
            if (usesGlobalSecretController()) {
                DBSSecretController secretController = getSecretController();
                for (DBWNetworkProfile profile : profiles) {
                    if (!unreadSecrets.contains(profile.getProfileId())) {
                        profile.persistSecrets(secretController);
                    }
                }
                secretController.flushChanges();
                String unread = profiles.stream().filter(profile -> unreadSecrets.contains(profile.getProfileId()))
                    .map(DBWNetworkProfile::getProfileName).collect(Collectors.joining(", "));
                if (!unread.isEmpty()) {
                    throw new DBException("The saved logins of these profiles could not be read, so they were not changed: " + unread);
                }
            }
            saveError.saved();
        } catch (IOException | DBException e) {
            saveError.failed(RegistryMessages.network_profiles_title, RegistryMessages.network_profiles_not_saved, e);
        }
    }

    @Override
    public void removeProfile(@NotNull DBWNetworkProfile profile) {
        super.removeProfile(profile);
        unreadSecrets.remove(profile.getProfileId());
        // A profile that was not read can have the same name: its saved login stays
        if (usesGlobalSecretController() && readError == null) {
            try {
                DBSSecretController secretController = getSecretController();
                secretController.setPrivateSecretValue(profile.getSecretKeyId(), null);
                secretController.flushChanges();
            } catch (DBException e) {
                log.error("Error removing global network profile secrets", e);
            }
        }
    }

    private boolean usesGlobalSecretController() {
        return !DBWorkbench.isMultiuserOrDistributed();
    }

    public void detachProfile(
        @NotNull DBWNetworkProfile profile,
        @NotNull List<? extends DBPDataSourceContainer> dataSources
    ) throws DBException {
        if (!profile.isGlobal()) {
            throw new IllegalArgumentException("Global network profile expected");
        }
        for (DBPDataSourceContainer dataSource : dataSources) {
            var configuration = dataSource.getConnectionConfiguration();
            // Local profiles can share the global name and have the same empty source.
            if (profile.getProfileName().equals(configuration.getConfigProfileName()) &&
                CommonUtils.isEmpty(configuration.getConfigProfileSource()) &&
                dataSource.getRegistry().getNetworkProfiles().getProfile(null, profile.getProfileName()) == profile) {
                configuration.setConfigProfile(null);
                configuration.setHandlers(List.of());
                dataSource.getRegistry().updateDataSource(dataSource, false);
            }
        }
    }

    @NotNull
    @Override
    protected DBSSecretController getSecretController() throws DBException {
        return DBSSecretController.getGlobalSecretController();
    }

    @Nullable
    @Override
    protected DBWNetworkProfileProvider getProfileProvider() {
        return RuntimeUtils.getObjectAdapter(platform, DBWNetworkProfileProvider.class);
    }
}
