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

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.google.gson.Strictness;
import com.google.gson.reflect.TypeToken;
import com.google.gson.stream.JsonReader;
import com.google.gson.stream.JsonToken;
import com.google.gson.stream.JsonWriter;
import org.eclipse.osgi.util.NLS;
import org.jkiss.code.NotNull;
import org.jkiss.code.Nullable;
import org.jkiss.dbeaver.DBException;
import com.seizia.chromite.Log;
import com.seizia.chromite.model.*;
import com.seizia.chromite.model.access.DBAAuthProfile;
import com.seizia.chromite.model.app.DBPApplication;
import com.seizia.chromite.model.app.DBPDataSourceRegistry;
import com.seizia.chromite.model.app.DBPProject;
import com.seizia.chromite.model.auth.SMObjectType;
import com.seizia.chromite.model.connection.*;
import com.seizia.chromite.model.data.json.JSONUtils;
import com.seizia.chromite.model.impl.app.BaseProjectImpl;
import com.seizia.chromite.model.impl.preferences.SimplePreferenceStore;
import com.seizia.chromite.model.net.DBWHandlerConfiguration;
import com.seizia.chromite.model.net.DBWNetworkProfile;
import com.seizia.chromite.model.runtime.DBRProgressMonitor;
import com.seizia.chromite.model.runtime.DBRShellCommand;
import com.seizia.chromite.model.secret.DBSValueEncryptor;
import com.seizia.chromite.model.struct.DBSObjectFilter;
import com.seizia.chromite.model.virtual.DBVModel;
import com.seizia.chromite.registry.driver.DriverDescriptor;
import com.seizia.chromite.registry.driver.DriverDescriptorSerializerModern;
import com.seizia.chromite.registry.internal.RegistryMessages;
import com.seizia.chromite.runtime.DBInterruptedException;
import com.seizia.chromite.runtime.DBWorkbench;
import org.jkiss.utils.ArrayUtils;
import org.jkiss.utils.CommonUtils;
import org.jkiss.utils.IOUtils;

import java.io.*;
import java.nio.charset.StandardCharsets;
import java.util.*;
import java.util.stream.Collectors;

/**
 * Reads and writes the data-sources*.json connection files.
 *
 * 변경 이력:
 * - 2026-11-07 연결의 유휴 트랜잭션 설정(idleTransactionReminder, idleTransactionPeriod, idleTransactionRollback)을 읽고 씀.
 *   기본값과 같으면 쓰지 않아 기존 파일은 그대로 연결 종류를 따르고 자동 롤백은 꺼져 있다 (docs/chromite/idle-transactions.md)
 * - 2026-11-07 데스크톱 프로젝트 파일({@link DataSourceConfigurationManagerNIO})의 자격 증명을 {@code credentials-config*.json}(소스에
 *   있는 고정 키로 암호화) 대신 OS 보안 저장소에 읽고 씀({@link ProjectCredentialsStorage}). 저장 실패는 로그만 남기지 않고 예외로
 *   올려 레지스트리의 마지막 오류로 사용자에게 보인다 (docs/chromite/credential-storage.md)
 * - 2026-11-08 연결 설정에서 Chromite가 지운 키({@link RemovedPreferences})를 읽을 때 뺌 (docs/chromite/swing-options.md "Errors and Timeouts")
 * - 2026-11-09 연결 유형 사본의 조회만 한 트랜잭션 자동으로 끝내기({@code auto-end-read-only-transactions})를 읽고 씀
 *   (docs/chromite/idle-transactions.md "조회만 한 트랜잭션 끝내기")
 * - 2026-12-26 연결 유형 사본의 쓰기 전 연결 이름 입력({@code type-name-before-writes})을 읽고 씀
 *   (작업 721, docs/chromite/production-protection.md)
 * - 2026-12-26 연결 유형 사본의 쓰기 허용 시간({@code write-hours})과 새 연결 읽기 전용({@code new-connections-read-only})을 읽고 씀
 *   (작업 722, docs/chromite/production-protection.md)
 * - 2026-12-26 회사 정책의 연결도 가상 모델을 쓰고, 프로젝트의 인증 프로필은 건드리지 않음 (작업 740, docs/chromite/company-policy.md)
 * - 2026-12-27 연결 유형 사본의 차단된 세션 알림({@code alert-blocked-sessions}, {@code blocked-sessions-seconds})을 읽고 씀
 *   (작업 816, docs/chromite/server-alerts.md)
 * - 2026-12-27 오래 열린 트랜잭션 알림({@code alert-long-transactions}, {@code long-transactions-minutes})과 세션 한도 알림
 *   ({@code alert-session-limit}, {@code session-limit-percent})도 같은 방식 (작업 816)
 * - 2026-12-28 디스크 공간 알림({@code alert-disk-space}, {@code disk-space-percent})도 같은 방식 (작업 816)
 * - 2026-12-29 읽을 수 없는 연결은 건너뛰어 다른 연결을 막지 않고({@link DamagedConnection}), 저장할 때 파일에 다시 넣음. 파일을 읽지 못하면
 *   빈 목록으로 보지 않고 오류를 냄 (작업 1203, docs/chromite/connection-files.md)
 * - 2026-12-29 쓸 내용을 만들다 난 오류를 로그에만 남기고 덜 만든 내용을 쓰던 것을 저장 실패로 냄
 *   (작업 1207, docs/chromite/settings-files.md)
 * - 2026-12-29 읽고 쓴 내용을 파일마다 기억함. 밖에서 바뀌었는지의 확인은 쓰기 전에 모든 파일을 함께 보는 레지스트리로 옮김 (작업 1218, docs/chromite/connection-files.md "밖에서 바뀐 파일")
 * - 2026-12-29 프로젝트 설정을 읽지 못했으면 암호화된 연결 파일을 손상된 파일로 말하지 않음 (작업 1281, docs/chromite/settings-files.md)
 */
public class DataSourceSerializerModern<T extends DataSourceDescriptor> implements DataSourceSerializer<T> {

    static final String ATTR_ORIGINAL_PROVIDER = "original-provider"; //$NON-NLS-1$
    static final String ATTR_ORIGINAL_DRIVER = "original-driver"; //$NON-NLS-1$
    static final String ATTR_DRIVER_SUBSTITUTION = "driver-substitution"; //$NON-NLS-1$

    public static final String TAG_ORIGIN = "origin"; //$NON-NLS-1$
    private static final String ATTR_ORIGIN_TYPE = "$type"; //$NON-NLS-1$
    private static final String ATTR_ORIGIN_CONFIGURATION = "$configuration";
    public static final String ATTR_DPI_ENABLED = "dpi-enabled";

    private static final Log log = Log.getLog(DataSourceSerializerModern.class);
    private static final String USE_PROJECT_PASSWORD = "useProjectPassword"; //$NON-NLS-1$
    private static final String CONFIGURATION_FOLDERS = "folders"; //$NON-NLS-1$
    private static final String ENCRYPTED_CONFIGURATION = "secureProject"; //$NON-NLS-1$

    protected static final Gson CONFIG_GSON = new GsonBuilder()
        .setStrictness(Strictness.LENIENT)
        .serializeNulls()
        .create();

    protected final FilterSerializer<T> filterSerializer = new FilterSerializer<>();

    @NotNull
    private final DataSourceRegistry<T> registry;
    // Secure props.
    //  0 level: datasource ID
    //  1 level: object type (connection or handler id)
    //  2 level: map of secured properties
    private final Map<String, Map<String, Map<String, String>>> secureProperties = new LinkedHashMap<>();
    private final boolean isDetachedProcess = DBWorkbench.getPlatform().getApplication().isDetachedProcess();

    protected DataSourceSerializerModern(@NotNull DataSourceRegistry<T> registry) {
        this.registry = registry;
    }

    @NotNull
    protected DBPApplication getApplication() {
        return DBWorkbench.getPlatform().getApplication();
    }

    @NotNull
    protected DBPDataSourceProviderRegistry getDataSourceProviderRegistry() {
        return DBWorkbench.getPlatform().getDataSourceProviderRegistry();
    }

    @Override
    public void saveDataSources(
        @NotNull DBRProgressMonitor monitor,
        @NotNull DataSourceConfigurationManager configurationManager,
        @NotNull DBPDataSourceConfigurationStorage configurationStorage,
        @NotNull List<T> localDataSources
    ) throws DBException, IOException {
        // An export has only what was chosen for it
        List<DamagedConnection> damagedConnections = configurationManager == registry.getConfigurationManager()
            ? registry.getDamagedConnections(configurationStorage) : List.of();

        DataSourceParser.ContextParameters contextParameters = new DataSourceParser.ContextParameters(
            registry.getProject(),
            configurationManager,
            secureProperties
        );

        ByteArrayOutputStream dsConfigBuffer = new ByteArrayOutputStream(10000);
        try (OutputStreamWriter osw = new OutputStreamWriter(dsConfigBuffer, StandardCharsets.UTF_8)) {
            try (JsonWriter jsonWriter = CONFIG_GSON.newJsonWriter(osw)) {
                jsonWriter.setIndent(JSONUtils.DEFAULT_INDENT);
                jsonWriter.beginObject();

                // Save folders
                if (configurationStorage.isDefault()) {
                    jsonWriter.name(CONFIGURATION_FOLDERS);
                    jsonWriter.beginObject();
                    // Folders (only for default storage)
                    Set<DBPDataSourceFolder> globalFolders = registry.getTemporaryFolders();
                    for (DataSourceFolder folder : registry.getAllFolders()) {
                        if (!globalFolders.contains(folder)) {
                            saveFolder(jsonWriter, folder);
                        }
                    }
                    jsonWriter.endObject();
                }

                Map<String, DBVModel> virtualModels = new LinkedHashMap<>();
                Map<String, DBPConnectionType> connectionTypes = new LinkedHashMap<>();
                Map<String, Map<String, DBPDriver>> drivers = new LinkedHashMap<>();
                Map<String, DBPExternalConfiguration> externalConfigurations = new LinkedHashMap<>();
                {
                    // Save connections
                    jsonWriter.name("connections");
                    jsonWriter.beginObject();
                    for (T dataSource : localDataSources) {
                        // Skip temporary
                        if (!dataSource.isDetached()) {
                            saveDataSource(contextParameters, jsonWriter, dataSource, externalConfigurations);
                            if (dataSource.getVirtualModel().hasValuableData()) {
                                virtualModels.put(dataSource.getVirtualModel().getId(), dataSource.getVirtualModel());
                            }
                            DBPConnectionType connectionType = dataSource.getConnectionConfiguration().getOwnConnectionType().withoutPolicy();
                            /*if (!connectionType.isPredefined()) */{
                                connectionTypes.put(connectionType.getId(), connectionType);
                            }
                            DBPDriver driver = dataSource.getDriver();
                            if (driver.isCustom() && !driver.getProviderDescriptor().isTemporary()) {
                                Map<String, DBPDriver> driverMap = drivers.computeIfAbsent(driver.getProviderId(), s -> new LinkedHashMap<>());
                                driverMap.put(driver.getId(), driver);
                            }
                        }
                    }
                    jsonWriter.endObject();
                }

                if (configurationStorage.isDefault() || CompanyPolicyConnections.isPolicyStorage(configurationStorage)) {
                    if (!virtualModels.isEmpty()) {
                        // Save virtual models
                        jsonWriter.name("virtual-models");
                        jsonWriter.beginObject();
                        jsonWriter.setIndent(JSONUtils.EMPTY_INDENT);
                        for (DBVModel model : virtualModels.values()) {
                            model.serialize(monitor, jsonWriter);
                        }
                        jsonWriter.endObject();
                        jsonWriter.setIndent(JSONUtils.DEFAULT_INDENT);
                    }
                }
                if (configurationStorage.isDefault()) {
                    // Network profiles
                    List<DBWNetworkProfile> profiles = registry.getNetworkProfiles().getProfiles();
                    if (!CommonUtils.isEmpty(profiles)) {
                        DataSourceParser.saveNetworkProfiles(contextParameters, jsonWriter, profiles);
                    }
                    // Auth profiles
                    List<DBAAuthProfile> authProfiles = registry.getAllAuthProfiles();
                    if (!CommonUtils.isEmpty(authProfiles)) {
                        saveAuthProfiles(contextParameters, jsonWriter, authProfiles);
                    }
                    // Filters
                    List<DBSObjectFilter> savedFilters = registry.getSavedFilters();
                    if (!CommonUtils.isEmpty(savedFilters)) {
                        jsonWriter.name("saved-filters");
                        jsonWriter.beginArray();
                        for (DBSObjectFilter cf : savedFilters) {
                            if (!cf.isEmpty()) {
                                filterSerializer.saveObjectFilter(jsonWriter, null, null, cf);
                            }
                        }
                        jsonWriter.endArray();
                    }
                    // Connection types
                    if (!CommonUtils.isEmpty(connectionTypes)) {
                        jsonWriter.name("connection-types");
                        jsonWriter.beginObject();
                        for (DBPConnectionType ct : connectionTypes.values()) {
                            jsonWriter.name(ct.getId());
                            jsonWriter.beginObject();
                            JSONUtils.fieldNE(jsonWriter, RegistryConstants.ATTR_NAME, ct.getName());
                            JSONUtils.fieldNE(jsonWriter, RegistryConstants.ATTR_COLOR, ct.getColorLight());
                            JSONUtils.fieldNE(jsonWriter, RegistryConstants.ATTR_COLOR_DARK, ct.getColorDark());
                            JSONUtils.fieldNE(jsonWriter, RegistryConstants.ATTR_DESCRIPTION, ct.getDescription());
                            JSONUtils.field(jsonWriter, "auto-commit", ct.isAutocommit());
                            JSONUtils.field(jsonWriter, "confirm-execute", ct.isConfirmExecute());
                            JSONUtils.field(jsonWriter, "confirm-data-change", ct.isConfirmDataChange());
                            JSONUtils.field(jsonWriter, "smart-commit", ct.isSmartCommit());
                            JSONUtils.field(jsonWriter, "smart-commit-recover", ct.isSmartCommitRecover());
                            JSONUtils.field(jsonWriter, "auto-close-transactions", ct.isAutoCloseTransactions());
                            JSONUtils.field(jsonWriter, "close-transactions-period", ct.getCloseIdleTransactionPeriod());
                            JSONUtils.field(jsonWriter, "auto-end-read-only-transactions", ct.isAutoEndReadOnlyTransactions());
                            JSONUtils.field(jsonWriter, "type-name-before-writes", ct.isTypeNameBeforeWrites());
                            if (ct.getWriteHours() != null) {
                                JSONUtils.field(jsonWriter, "write-hours", ct.getWriteHours().toString());
                            }
                            JSONUtils.field(jsonWriter, "new-connections-read-only", ct.isNewConnectionsReadOnly());
                            JSONUtils.field(jsonWriter, "alert-blocked-sessions", ct.isAlertBlockedSessions());
                            JSONUtils.field(jsonWriter, "blocked-sessions-seconds", ct.getBlockedSessionsSeconds());
                            JSONUtils.field(jsonWriter, "alert-long-transactions", ct.isAlertLongTransactions());
                            JSONUtils.field(jsonWriter, "long-transactions-minutes", ct.getLongTransactionsMinutes());
                            JSONUtils.field(jsonWriter, "alert-session-limit", ct.isAlertSessionLimit());
                            JSONUtils.field(jsonWriter, "session-limit-percent", ct.getSessionLimitPercent());
                            JSONUtils.field(jsonWriter, "alert-disk-space", ct.isAlertDiskSpace());
                            JSONUtils.field(jsonWriter, "disk-space-percent", ct.getDiskSpacePercent());
                            JSONUtils.field(jsonWriter, "auto-close-connections", ct.isAutoCloseConnections());
                            JSONUtils.field(jsonWriter, "close-connections-period", ct.getCloseIdleConnectionPeriod());
                            serializeModifyPermissions(jsonWriter, ct, true);
                            jsonWriter.endObject();
                        }
                        jsonWriter.endObject();
                    }

                    // Drivers
                    if (!CommonUtils.isEmpty(drivers)) {
                        jsonWriter.name("drivers");
                        jsonWriter.beginObject();
                        for (Map.Entry<String, Map<String, DBPDriver>> dmap : drivers.entrySet()) {
                            jsonWriter.name(dmap.getKey());
                            jsonWriter.beginObject();
                            for (DBPDriver driver : dmap.getValue().values()) {
                                new DriverDescriptorSerializerModern().serializeDriver(
                                    jsonWriter, (DriverDescriptor) driver, true);
                            }
                            jsonWriter.endObject();
                        }
                        jsonWriter.endObject();
                    }

                    // External configurations
                    if (!DBWorkbench.isDistributed() && !DBWorkbench.getPlatform().getApplication().isMultiuser() && !CommonUtils.isEmpty(externalConfigurations)) {
                        jsonWriter.name("external-configurations");
                        jsonWriter.beginObject();
                        for (Map.Entry<String, DBPExternalConfiguration> ecfg : externalConfigurations.entrySet()) {
                            jsonWriter.name(ecfg.getKey());
                            JSONUtils.serializeMap(jsonWriter, ecfg.getValue().getProperties());
                        }
                        jsonWriter.endObject();
                    }
                }

                jsonWriter.endObject();
                jsonWriter.flush();
            }
        }

        String jsonString = dsConfigBuffer.toString(StandardCharsets.UTF_8);
        if (!damagedConnections.isEmpty()) {
            jsonString = addDamagedConnections(jsonString, damagedConnections);
        }
        saveConfigFile(
            configurationManager,
            configurationStorage.getStorageName(),
            jsonString,
            //don't encrypt data for read only configuration manager
            registry.getProject().isEncryptedProject() && !configurationManager.isReadOnly()
        );

        if (configurationManager == registry.getConfigurationManager()) {
            registry.getFileContents().remember(configurationStorage, jsonString);
        }

        if (!configurationManager.isSecure()) {
            saveSecureCredentialsFile(configurationManager, configurationStorage);
        }
    }

    @NotNull
    private String addDamagedConnections(@NotNull String jsonString, @NotNull List<DamagedConnection> damagedConnections) throws IOException {
        JsonObject configuration = JsonParser.parseString(jsonString).getAsJsonObject();
        for (DamagedConnection connection : damagedConnections) {
            connection.addTo(configuration);
            if (connection.credentials() != null) {
                secureProperties.putIfAbsent(connection.id(), connection.credentials());
            }
        }
        StringWriter result = new StringWriter();
        try (JsonWriter jsonWriter = CONFIG_GSON.newJsonWriter(result)) {
            jsonWriter.setIndent(JSONUtils.DEFAULT_INDENT);
            CONFIG_GSON.toJson(configuration, jsonWriter);
        }
        return result.toString();
    }

    private void saveAuthProfiles(
        @NotNull DataSourceParser.ContextParameters contextParameters,
        @NotNull JsonWriter jsonWriter,
        @NotNull List<DBAAuthProfile> authProfiles
    ) throws IOException {
        jsonWriter.name("auth-profiles");
        jsonWriter.beginObject();
        for (DBAAuthProfile authProfile : authProfiles) {
            jsonWriter.name(authProfile.getProfileId());
            jsonWriter.beginObject();
            JSONUtils.fieldNE(jsonWriter, RegistryConstants.ATTR_NAME, authProfile.getProfileName());
            JSONUtils.fieldNE(jsonWriter, RegistryConstants.ATTR_DESCRIPTION, authProfile.getProfileDescription());
            JSONUtils.fieldNE(jsonWriter, RegistryConstants.ATTR_AUTH_MODEL, authProfile.getAuthModelId());
            if (authProfile.isSavePassword()) {
                JSONUtils.field(jsonWriter, RegistryConstants.ATTR_SAVE_PASSWORD, authProfile.isSavePassword());
            }
            if (contextParameters.configurationManager().isTrusted()) {
                SecureCredentials credentials = new SecureCredentials(authProfile);
                if (contextParameters.configurationManager().isSecure()) {
                    DataSourceParser.savePlainCredentials(jsonWriter, credentials);
                } else {
                    // Save all auth properties in secure storage
                    DataSourceParser.saveSecuredCredentials(contextParameters, null, authProfile, null, credentials);
                }
            }
            jsonWriter.endObject();
        }
        jsonWriter.endObject();
    }

    @NotNull
    private static String loadConfigFile(
        @NotNull DBPProject project,
        @NotNull InputStream stream,
        boolean decrypt
    ) throws DBException, IOException {
        ByteArrayOutputStream credBuffer = new ByteArrayOutputStream();
        IOUtils.copyStream(stream, credBuffer);
        if (!decrypt) {
            return credBuffer.toString(StandardCharsets.UTF_8);
        } else {
            DBSValueEncryptor encryptor = project.getValueEncryptor();
            try {
                return new String(encryptor.decryptValue(credBuffer.toByteArray()), StandardCharsets.UTF_8);
            } catch (Exception e) {
                throw new IOException("Error decrypting encrypted file", e);
            }
        }
    }

    private void saveConfigFile(
        DataSourceConfigurationManager configurationManager,
        String name,
        String contents,
        boolean encrypt
    ) throws DBException, IOException {
        byte[] binaryContents = null;
        if (contents != null) {
            if (encrypt) {
                // Serialize and encrypt
                DBSValueEncryptor valueEncryptor = registry.getProject().getValueEncryptor();
                binaryContents = valueEncryptor.encryptValue(contents.getBytes(StandardCharsets.UTF_8));
            } else {
                binaryContents = contents.getBytes(StandardCharsets.UTF_8);
            }
        }

        // Save result to file
        configurationManager.writeConfiguration(name, binaryContents);
    }

    void saveSecureCredentialsFile(
        @NotNull DataSourceConfigurationManager configurationManager,
        @NotNull DBPDataSourceConfigurationStorage storage
    ) throws DBException {
        if (configurationManager instanceof DataSourceConfigurationManagerNIO files) {
            // Desktop project files: credentials go to the OS secure storage, a failure reaches the registry's last error
            files.saveCredentials(storage, secureProperties);
            return;
        }
        String credFile = DBPDataSourceRegistry.CREDENTIALS_CONFIG_FILE_PREFIX + storage.getStorageSubId() + DBPDataSourceRegistry.CREDENTIALS_CONFIG_FILE_EXT;
        try {
            if (secureProperties.isEmpty()) {
                saveConfigFile(configurationManager, credFile, null, true);
            } else {
                // Serialize and encrypt
                String jsonString = CONFIG_GSON.toJson(secureProperties, Map.class);
                saveConfigFile(configurationManager, credFile, jsonString, true);
            }
        } catch (Exception e) {
            log.error("Error saving secure credentials", e);
        }
    }

    @Override
    public boolean parseDataSources(
        @NotNull DBPDataSourceConfigurationStorage configurationStorage,
        @NotNull DataSourceConfigurationManager configurationManager,
        @NotNull DataSourceParseResults parseResults,
        @Nullable Collection<String> dataSourceIds
    ) throws DBException, IOException {
        var connectionConfigurationChanged = false;

        // Read in this particular order to handle configuration reading errors first, but process in reverse order later
        Map<String, Map<String, Map<String, String>>> secureCredentialsMap = null;

        // process projectConfiguration
        if (!DBWorkbench.getPlatform().getApplication().isHeadlessMode()
            && DBWorkbench.getPlatform().getApplication().isCommunity()
            && CommonUtils.toBoolean(registry.getProject().getProjectProperty(ENCRYPTED_CONFIGURATION))
        ) {
            DBWorkbench.getPlatformUI().showWarningMessageBox(
                RegistryMessages.project_open_cannot_read_configuration_title,
                NLS.bind(RegistryMessages.project_open_cannot_read_configuration_message,
                    registry.getProject().getName()));
            throw new DBInterruptedException("Project secure credentials read canceled by user.");
        }
        String configurationText = readConfigurationText(registry.getProject(), configurationStorage, configurationManager, dataSourceIds);
        if (configurationText != null && !configurationText.isBlank() && !configurationText.stripLeading().startsWith("{")
            && registry.getProject() instanceof BaseProjectImpl project && project.isSettingsUnread()
        ) {
            // The mark of a project encrypted by another edition is in the settings: not a damaged connection file
            throw new DBException(BaseProjectImpl.SETTINGS_STORAGE_FILE + " can't be read, so it is not known whether "
                + configurationStorage.getStorageName() + " is encrypted");
        }
        if (configurationText != null) {
            parseResults.contents.put(configurationStorage.getStorageId(), configurationText);
        }
        // process project credential
        if (!DBWorkbench.getPlatform().getApplication().isHeadlessMode()
            && DBWorkbench.getPlatform().getApplication().isCommunity() &&
            CommonUtils.toBoolean(registry.getProject().getProjectProperty(USE_PROJECT_PASSWORD))
        ) {
            if (Boolean.parseBoolean(registry.getProject().getRuntimeProperty(RuntimeProjectPropertiesConstant.IS_USER_DECLINE_PROJECT_DECRYPTION))) {
                throw new DBInterruptedException("Project secure credentials read canceled by user.");
            }
            if (DBWorkbench.getPlatformUI().confirmAction(
                RegistryMessages.project_open_cannot_read_credentials_title,
                NLS.bind(RegistryMessages.project_open_cannot_read_credentials_message,
                    registry.getProject().getName()),
                RegistryMessages.project_open_cannot_read_credentials_button_text, true)) {
                // in case of user agreed lost project credentials - proceed opening
                log.info("The user agreed lost project credentials.");
                registry.getProject().setRuntimeProperty(RuntimeProjectPropertiesConstant.IS_USER_DECLINE_PROJECT_DECRYPTION, Boolean.FALSE.toString());

            } else {
                // in case of canceling erase credentials intercept original exception
                registry.getProject().setRuntimeProperty(RuntimeProjectPropertiesConstant.IS_USER_DECLINE_PROJECT_DECRYPTION, Boolean.TRUE.toString());
                throw new DBInterruptedException("Project secure credentials read canceled by user.");
            }
        }
        try {
            secureCredentialsMap = readSecureCredentials(configurationStorage, configurationManager, dataSourceIds);
        } catch (DBInterruptedException e) {
            throw e;
        } catch (DBException e) {
            log.error(e);
        }
        if (secureCredentialsMap != null) {
            secureProperties.putAll(secureCredentialsMap);
        }
        if (configurationText != null && configurationText.isBlank() && !secureProperties.isEmpty()) {
            // An interrupted write leaves an empty file. Without connections the next save would remove the saved passwords
            throw new DBException(configurationStorage.getStorageName() + " is empty, but passwords are saved for its connections");
        }
        String uniqueText = configurationText == null || configurationText.isBlank() ? configurationText
            : makeIdsUnique(configurationManager, configurationStorage, configurationText, parseResults);
        Map<String, Object> configurationMap = uniqueText == null ? null
            : JSONUtils.parseMap(CONFIG_GSON, new StringReader(uniqueText));

        DataSourceParser.ContextParameters contextParameters = new DataSourceParser.ContextParameters(
            registry.getProject(),
            configurationManager,
            secureProperties
        );

        if (configurationMap != null) {
            // Folders
            for (Map.Entry<String, Map<String, Object>> folderMap : JSONUtils.getNestedObjects(configurationMap, CONFIGURATION_FOLDERS)) {
                String folderPath = getFolderPath(folderMap.getKey(), folderMap.getValue());
                int separatorIndex = folderPath.lastIndexOf('/');
                String name = separatorIndex < 0 ? folderPath : folderPath.substring(separatorIndex + 1);
                String parentFolder = separatorIndex < 0 ? null : folderPath.substring(0, separatorIndex);
                String description = JSONUtils.getObjectProperty(folderMap.getValue(), RegistryConstants.ATTR_DESCRIPTION);
                DataSourceFolder parent = parentFolder == null ? null : registry.findFolderByPath(parentFolder, true, parseResults);
                DataSourceFolder folder = parent == null ? registry.findFolderByPath(name, true, parseResults) : parent.getChild(name);
                if (folder == null) {
                    folder = new DataSourceFolder(registry, parent, name, description);
                    parseResults.addedFolders.add(folder);
                } else {
                    folder.setDescription(description);
                    parseResults.updatedFolders.add(folder);
                }
            }

            // Connection types are managed globally in multi-user environments.
            if (!getApplication().isMultiuser() && !getApplication().isDistributed()) {
                DBPDataSourceProviderRegistry providerRegistry = getDataSourceProviderRegistry();
                for (Map.Entry<String, Map<String, Object>> ctMap : JSONUtils.getNestedObjects(configurationMap, "connection-types")) {
                    String id = ctMap.getKey();
                    Map<String, Object> ctConfig = ctMap.getValue();
                    //if type exists we dont override it from datasources
                    if (providerRegistry
                        .getConnectionType(id, null) != null
                    ) {
                        continue;
                    }
                    String name = JSONUtils.getObjectProperty(ctConfig, RegistryConstants.ATTR_NAME);
                    String description = JSONUtils.getObjectProperty(ctConfig, RegistryConstants.ATTR_DESCRIPTION);
                    String color = JSONUtils.getObjectProperty(ctConfig, RegistryConstants.ATTR_COLOR);
                    String alternativeColor = JSONUtils.getObjectProperty(ctConfig, RegistryConstants.ATTR_COLOR_DARK);
                    Boolean autoCommit = JSONUtils.getObjectProperty(ctConfig, "auto-commit");
                    Boolean confirmExecute = JSONUtils.getObjectProperty(ctConfig, "confirm-execute");
                    Boolean confirmDataChange = JSONUtils.getObjectProperty(ctConfig, "confirm-data-change");
                    Boolean smartCommit = JSONUtils.getObjectProperty(ctConfig, "smart-commit");
                    Boolean smartCommitRecover = JSONUtils.getObjectProperty(ctConfig, "smart-commit-recover");
                    Boolean autoCloseTransactions = JSONUtils.getObjectProperty(ctConfig, "auto-close-transactions");
                    Object closeTransactionsPeriod = JSONUtils.getObjectProperty(ctConfig, "close-transactions-period");
                    Boolean autoEndReadOnlyTransactions = JSONUtils.getObjectProperty(ctConfig, "auto-end-read-only-transactions");
                    Boolean typeNameBeforeWrites = JSONUtils.getObjectProperty(ctConfig, "type-name-before-writes");
                    String writeHours = JSONUtils.getObjectProperty(ctConfig, "write-hours");
                    Boolean newConnectionsReadOnly = JSONUtils.getObjectProperty(ctConfig, "new-connections-read-only");
                    Boolean alertBlockedSessions = JSONUtils.getObjectProperty(ctConfig, "alert-blocked-sessions");
                    Object blockedSessionsSeconds = JSONUtils.getObjectProperty(ctConfig, "blocked-sessions-seconds");
                    Boolean alertLongTransactions = JSONUtils.getObjectProperty(ctConfig, "alert-long-transactions");
                    Object longTransactionsMinutes = JSONUtils.getObjectProperty(ctConfig, "long-transactions-minutes");
                    Boolean alertSessionLimit = JSONUtils.getObjectProperty(ctConfig, "alert-session-limit");
                    Object sessionLimitPercent = JSONUtils.getObjectProperty(ctConfig, "session-limit-percent");
                    Boolean alertDiskSpace = JSONUtils.getObjectProperty(ctConfig, "alert-disk-space");
                    Object diskSpacePercent = JSONUtils.getObjectProperty(ctConfig, "disk-space-percent");
                    Boolean autoCloseConnections = JSONUtils.getObjectProperty(ctConfig, "auto-close-connections");
                    Object closeConnectionsPeriod = JSONUtils.getObjectProperty(ctConfig, "close-connections-period");
                    DBPConnectionType ct = new DBPConnectionType(
                        id,
                        name,
                        color,
                        alternativeColor,
                        description,
                        CommonUtils.toBoolean(autoCommit),
                        CommonUtils.toBoolean(confirmExecute),
                        CommonUtils.toBoolean(confirmDataChange),
                        CommonUtils.toBoolean(smartCommit),
                        CommonUtils.toBoolean(smartCommitRecover),
                        CommonUtils.toBoolean(autoCloseTransactions),
                        CommonUtils.toInt(closeTransactionsPeriod),
                        CommonUtils.toBoolean(autoCloseConnections),
                        CommonUtils.toInt(closeConnectionsPeriod)
                    );
                    ct.setAutoEndReadOnlyTransactions(CommonUtils.toBoolean(autoEndReadOnlyTransactions));
                    ct.setTypeNameBeforeWrites(CommonUtils.toBoolean(typeNameBeforeWrites));
                    ct.setWriteHours(DBPWriteHours.parse(writeHours));
                    ct.setNewConnectionsReadOnly(CommonUtils.toBoolean(newConnectionsReadOnly));
                    ct.setAlertBlockedSessions(CommonUtils.toBoolean(alertBlockedSessions));
                    ct.setBlockedSessionsSeconds(CommonUtils.toInt(blockedSessionsSeconds, DBPConnectionType.DEFAULT_BLOCKED_SESSIONS_SECONDS));
                    ct.setAlertLongTransactions(CommonUtils.toBoolean(alertLongTransactions));
                    ct.setLongTransactionsMinutes(CommonUtils.toInt(longTransactionsMinutes, DBPConnectionType.DEFAULT_LONG_TRANSACTIONS_MINUTES));
                    ct.setAlertSessionLimit(CommonUtils.toBoolean(alertSessionLimit));
                    ct.setSessionLimitPercent(CommonUtils.toInt(sessionLimitPercent, DBPConnectionType.DEFAULT_SESSION_LIMIT_PERCENT));
                    ct.setAlertDiskSpace(CommonUtils.toBoolean(alertDiskSpace));
                    ct.setDiskSpacePercent(CommonUtils.toInt(diskSpacePercent, DBPConnectionType.DEFAULT_DISK_SPACE_PERCENT));
                    providerRegistry.addConnectionType(ct);
                    deserializeModifyPermissions(ctConfig, ct);
                }
            }

            // Drivers
            // TODO: load drivers config

            // External configurations
            Map<String, DBPExternalConfiguration> externalConfigurations = new LinkedHashMap<>();
            if (!DBWorkbench.isDistributed()) {
                // External configurations not used in distributed mode
                for (Map.Entry<String, Map<String, Object>> ctMap : JSONUtils.getNestedObjects(configurationMap, "external-configurations")) {
                    String id = ctMap.getKey();
                    Map<String, Object> configMap = ctMap.getValue();
                    externalConfigurations.put(id, new DBPExternalConfiguration(id, () -> configMap));
                }
            }

            // Virtual models
            Map<String, DBVModel> modelMap = new LinkedHashMap<>();
            for (Map.Entry<String, Map<String, Object>> vmMap : JSONUtils.getNestedObjects(configurationMap, "virtual-models")) {
                String id = vmMap.getKey();
                DBVModel model = new DBVModel(id, vmMap.getValue());
                modelMap.put(id, model);
            }

            // Network profiles
            for (Map.Entry<String, Map<String, Object>> vmMap : JSONUtils.getNestedObjects(configurationMap, "network-profiles")) {
                String profileId = vmMap.getKey();
                Map<String, Object> profileMap = vmMap.getValue();
                DBWNetworkProfile profile = new DBWNetworkProfile(registry.getProject());
                profile.setProfileName(profileId);
                profile.setProfileName(profileId);
                profile.setProperties(JSONUtils.deserializeStringMap(profileMap, "properties"));

                for (Map.Entry<String, Map<String, Object>> handlerMap : JSONUtils.getNestedObjects(profileMap, "handlers")) {
                    DBWHandlerConfiguration configuration = DataSourceParser.parseNetworkHandlerConfig(contextParameters, null, profile, handlerMap);
                    if (configuration != null) {
                        profile.updateConfiguration(configuration);
                    }
                }

                registry.getNetworkProfiles().addOrUpdateProfile(profile);
                parseResults.updatedProfiles.add(profile);
            }

            // Auth profiles
            List<DBAAuthProfile> profiles = new ArrayList<>();
            for (Map.Entry<String, Map<String, Object>> vmMap : JSONUtils.getNestedObjects(configurationMap, "auth-profiles")) {
                String profileId = vmMap.getKey();
                Map<String, Object> profileMap = vmMap.getValue();
                DBAAuthProfile profile = new DBAAuthProfile(registry.getProject());
                profile.setProfileId(profileId);
                profile.setProfileName(JSONUtils.getString(profileMap, RegistryConstants.ATTR_NAME));
                profile.setAuthModelId(JSONUtils.getString(profileMap, RegistryConstants.ATTR_AUTH_MODEL));
                profile.setSavePassword(JSONUtils.getBoolean(profileMap, RegistryConstants.ATTR_SAVE_PASSWORD));

                SecureCredentials authCreds = configurationManager.isSecure() ?
                    DataSourceParser.readPlainCredentials(profileMap) :
                    DataSourceParser.readSecuredCredentials(contextParameters, null, profile, null);
                profile.setUserName(authCreds.getUserName());
                profile.setUserPassword(authCreds.getUserPassword());
                profile.setProperties(authCreds.getProperties());
                profiles.add(profile);
            }
            if (!CompanyPolicyConnections.isPolicyStorage(configurationStorage)) {
                registry.setAuthProfiles(profiles);
            }

            // Connections
            Set<String> damagedIds = findDamagedConnections(configurationStorage, uniqueText, configurationMap, parseResults);
            for (Map.Entry<String, Map<String, Object>> conMap : JSONUtils.getNestedObjects(configurationMap, "connections")) {
                String id = conMap.getKey();
                if (damagedIds.contains(id)) {
                    continue;
                }
                Map<String, Object> conObject = conMap.getValue();
                DamagedConnection.readNumbersAsText(conObject);
                if (CompanyPolicyConnections.isReplaced(configurationManager, configurationStorage, id)) {
                    log.warn("Connection " + id + " of " + configurationStorage.getStorageName() + " is left out: the company policy gives one with this ID");
                    continue;
                }

                final String originalProviderId = CommonUtils.toString(conObject.get(ATTR_ORIGINAL_PROVIDER));
                final String originalDriverId = CommonUtils.toString(conObject.get(ATTR_ORIGINAL_DRIVER));
                final String substitutedProviderId = CommonUtils.toString(conObject.get(RegistryConstants.ATTR_PROVIDER));
                final String substitutedDriverId = CommonUtils.toString(conObject.get(RegistryConstants.ATTR_DRIVER));

                DBPDriver originalDriver;
                DBPDriver substitutedDriver;

                if (CommonUtils.isEmpty(originalProviderId) || CommonUtils.isEmpty(originalDriverId)) {
                    originalDriver = parseOrCreateDriver(id, substitutedProviderId, substitutedDriverId, !isDetachedProcess);
                    substitutedDriver = originalDriver;
                } else {
                    originalDriver = parseOrCreateDriver(id, originalProviderId, originalDriverId, !isDetachedProcess);
                    substitutedDriver = parseOrCreateDriver(id, substitutedProviderId, substitutedDriverId, false);
                }
                if (originalDriver == null) {
                    continue;
                }
                if (substitutedDriver == null || substitutedDriver.isTemporary()) {
                    substitutedDriver = originalDriver;
                }

                if (getReplacementDriver(substitutedDriver) == originalDriver) {
                    final DBPDriver original = originalDriver;
                    originalDriver = substitutedDriver;
                    substitutedDriver = original;
                }

                substitutedDriver = getReplacementDriver(substitutedDriver);

                T dataSource = registry.getDataSource(id);
                boolean newDataSource = (dataSource == null);
                T oldDataSource = null;
                if (newDataSource) {
                    DBPDataSourceOrigin origin;
                    Map<String, Object> originProperties = JSONUtils.deserializeProperties(conObject, TAG_ORIGIN);
                    if (CommonUtils.isEmpty(originProperties) || !originProperties.containsKey(ATTR_ORIGIN_TYPE)) {
                        origin = DataSourceOriginLocal.INSTANCE;
                    } else {
                        String originID = CommonUtils.toString(originProperties.remove(ATTR_ORIGIN_TYPE));
                        String extConfigID = CommonUtils.toString(originProperties.remove(ATTR_ORIGIN_CONFIGURATION));
                        DBPExternalConfiguration extConfig = null;
                        if (!CommonUtils.isEmpty(extConfigID)) {
                            extConfig = externalConfigurations.get(extConfigID);
                        }
                        origin = new DataSourceOriginLazy(originID, originProperties, extConfig);
                    }
                    dataSource = (T) registry.createDataSource(
                        configurationStorage.isVirtual() ? registry.getDefaultStorage() : configurationStorage,
                        origin,
                        id,
                        originalDriver,
                        substitutedDriver,
                        new DBPConnectionConfiguration());
                } else {
                    oldDataSource = (T) registry.createDataSource(dataSource);
                    oldDataSource.setId(id);
                    // Clean settings - they have to be loaded later by parser
                    dataSource.getConnectionConfiguration().setProperties(Collections.emptyMap());
                    dataSource.getConnectionConfiguration().setHandlers(Collections.emptyList());
                    dataSource.clearFilters();
                }
                boolean sharedCredentialsDisabled = !newDataSource && dataSource.isSharedCredentials() && !JSONUtils.getBoolean(
                    conObject,
                    RegistryConstants.ATTR_SHARED_CREDENTIALS
                );
                deserializeDataSource(parseResults, dataSource, conObject);

                // Connection settings
                {
                    Map<String, Object> cfgObject = JSONUtils.getObject(conObject, "configuration");
                    DBPConnectionConfiguration config = dataSource.getConnectionConfiguration();
                    config.setHostName(JSONUtils.getString(cfgObject, RegistryConstants.ATTR_HOST));
                    config.setHostPort(JSONUtils.getString(cfgObject, RegistryConstants.ATTR_PORT));
                    config.setServerName(JSONUtils.getString(cfgObject, RegistryConstants.ATTR_SERVER));
                    config.setDatabaseName(JSONUtils.getString(cfgObject, RegistryConstants.ATTR_DATABASE));
                    config.setUrl(JSONUtils.getString(cfgObject, RegistryConstants.ATTR_URL));

                    final SecureCredentials creds = configurationManager.isSecure() ?
                        DataSourceParser.readPlainCredentials(cfgObject) :
                        DataSourceParser.readSecuredCredentials(contextParameters, dataSource, null, null);
                    boolean credentialsUpdated = shouldUpdateCreds(creds);
                    boolean serializedCredentialsConfigured = credentialsUpdated ||
                        cfgObject.containsKey(RegistryConstants.ATTR_USER) ||
                        cfgObject.containsKey(RegistryConstants.ATTR_PASSWORD) ||
                        cfgObject.containsKey(RegistryConstants.TAG_AUTH_PROPERTIES);
                    if (!credentialsUpdated && serializedCredentialsConfigured) {
                        config.setUserName(null);
                        config.setUserPassword(null);
                        config.setAuthProperties(null);
                    }
                    if (credentialsUpdated) {
                        config.setUserName(creds.getUserName());
                        if (dataSource.isSavePassword() || !CommonUtils.isEmpty(creds.getUserPassword())) {
                            config.setUserPassword(creds.getUserPassword());
                        } else {
                            config.setUserPassword(null);
                        }
                        boolean savePasswordApplicable = (!dataSource.getProject()
                            .isUseSecretStorage() || dataSource.isSharedCredentials());
                        if (savePasswordApplicable && !CommonUtils.isEmpty(creds.getUserPassword())) {
                            dataSource.setSavePassword(true);
                        }
                        dataSource.getConnectionConfiguration().setAuthProperties(creds.getProperties());
                    }
                    {
                        // Still try to read credentials directly from configuration (#6564)
                        String userName = JSONUtils.getString(cfgObject, RegistryConstants.ATTR_USER);
                        if (!CommonUtils.isEmpty(userName)) config.setUserName(userName);
                        String userPassword = JSONUtils.getString(cfgObject, RegistryConstants.ATTR_PASSWORD);
                        if (!CommonUtils.isEmpty(userPassword)) config.setUserPassword(userPassword);
                    }

                    config.setClientHomeId(JSONUtils.getString(cfgObject, RegistryConstants.ATTR_HOME));
                    config.setConfigProfileSource(JSONUtils.getString(cfgObject, "config-profile-source"));
                    config.setConfigProfileName(JSONUtils.getString(cfgObject, "config-profile"));
                    config.setConnectionType(
                        DataSourceProviderRegistry.getInstance().getConnectionType(
                            CommonUtils.notEmpty(JSONUtils.getString(cfgObject, RegistryConstants.ATTR_TYPE)),
                            DBPConnectionType.DEFAULT_TYPE));
                    String configurationType = JSONUtils.getString(cfgObject, RegistryConstants.ATTR_CONFIGURATION_TYPE);
                    if (!CommonUtils.isEmpty(configurationType)) {
                        config.setConfigurationType(
                            CommonUtils.valueOf(DBPDriverConfigurationType.class, configurationType, DBPDriverConfigurationType.MANUAL));
                    }
                    String colorValue = JSONUtils.getString(cfgObject, RegistryConstants.ATTR_COLOR);
                    if (!CommonUtils.isEmpty(colorValue)) {
                        config.setConnectionColor(colorValue);
                    }
                    int keepAlive = JSONUtils.getInteger(cfgObject, RegistryConstants.ATTR_KEEP_ALIVE);
                    if (keepAlive > 0) {
                        config.setKeepAliveInterval(keepAlive);
                    }
                    config.setCloseIdleConnection(readCloseIdleConnectionSetting(cfgObject));
                    int closeIdle = JSONUtils.getInteger(cfgObject, RegistryConstants.ATTR_CLOSE_IDLE);
                    if (closeIdle > 0) {
                        config.setCloseIdleInterval(closeIdle);
                    }
                    Object idleTxnReminder = cfgObject.get(RegistryConstants.ATTR_IDLE_TXN_REMINDER);
                    if (idleTxnReminder != null) {
                        config.setIdleTransactionReminder(CommonUtils.toBoolean(idleTxnReminder));
                    }
                    int idleTxnPeriod = JSONUtils.getInteger(cfgObject, RegistryConstants.ATTR_IDLE_TXN_PERIOD);
                    if (idleTxnPeriod > 0) {
                        config.setIdleTransactionPeriod(idleTxnPeriod);
                    }
                    config.setIdleTransactionRollback(JSONUtils.getBoolean(cfgObject, RegistryConstants.ATTR_IDLE_TXN_ROLLBACK, false));

                    config.setProperties(JSONUtils.deserializeStringMap(cfgObject, RegistryConstants.TAG_PROPERTIES));
                    config.setProviderProperties(JSONUtils.deserializeStringMap(cfgObject, RegistryConstants.TAG_PROVIDER_PROPERTIES));
                    config.setAuthModelId(JSONUtils.getString(cfgObject, RegistryConstants.ATTR_AUTH_MODEL));
                    //backward compatibility
                    //in the current version the configuration should not contain auth-properties, they should be in secrets
                    if (cfgObject.containsKey(RegistryConstants.TAG_AUTH_PROPERTIES)) {
                        config.setAuthProperties(JSONUtils.deserializeStringMapOrNull(cfgObject, RegistryConstants.TAG_AUTH_PROPERTIES));
                    }
                    if (serializedCredentialsConfigured) {
                        dataSource.sharedCredentialsRevoked = false;
                    } else if (sharedCredentialsDisabled) {
                        dataSource.sharedCredentialsRevoked = true;
                    }
                    if (serializedCredentialsConfigured || sharedCredentialsDisabled) {
                        dataSource.resetAllSecrets();
                    }

                    // Events
                    //clear config before reading it, to remove any disabled commands
                    config.clearEvents();
                    for (Map.Entry<String, Map<String, Object>> eventObject : JSONUtils.getNestedObjects(cfgObject, RegistryConstants.TAG_EVENTS)) {
                        DBPConnectionEventType eventType = CommonUtils.valueOf(DBPConnectionEventType.class, eventObject.getKey(), DBPConnectionEventType.BEFORE_CONNECT);
                        Map<String, Object> eventCfg = eventObject.getValue();
                        DBRShellCommand command = new DBRShellCommand("");
                        command.setEnabled(JSONUtils.getBoolean(eventCfg, RegistryConstants.ATTR_ENABLED));
                        command.setShowProcessPanel(JSONUtils.getBoolean(eventCfg, RegistryConstants.ATTR_SHOW_PANEL));
                        command.setWaitProcessFinish(JSONUtils.getBoolean(eventCfg, RegistryConstants.ATTR_WAIT_PROCESS));
                        if (command.isWaitProcessFinish()) {
                            command.setWaitProcessTimeoutMs(JSONUtils.getInteger(eventCfg, RegistryConstants.ATTR_WAIT_PROCESS_TIMEOUT));
                        }
                        command.setTerminateAtDisconnect(JSONUtils.getBoolean(eventCfg, RegistryConstants.ATTR_TERMINATE_AT_DISCONNECT));
                        command.setPauseAfterExecute(JSONUtils.getInteger(eventCfg, RegistryConstants.ATTR_PAUSE_AFTER_EXECUTE));
                        command.setWorkingDirectory(JSONUtils.getString(eventCfg, RegistryConstants.ATTR_WORKING_DIRECTORY));
                        command.setCommand(JSONUtils.getString(eventCfg, RegistryConstants.ATTR_COMMAND));

                        config.setEvent(eventType, command);
                    }

                    // Handlers
                    for (Map.Entry<String, Map<String, Object>> handlerObject : JSONUtils.getNestedObjects(cfgObject, RegistryConstants.TAG_HANDLERS)) {
                        DBWHandlerConfiguration configuration = DataSourceParser.parseNetworkHandlerConfig(contextParameters, dataSource, null, handlerObject);
                        if (configuration != null) {
                            dataSource.getConnectionConfiguration().updateHandler(configuration);
                        }
                    }

                    // Bootstrap
                    Map<String, Object> bootstrapCfg = JSONUtils.getObject(cfgObject, RegistryConstants.TAG_BOOTSTRAP);
                    DBPConnectionBootstrap bootstrap = config.getBootstrap();
                    // we need to reset bootstrap to avoid keeping old values when bootstrap is not specified in the configuration
                    bootstrap.reset();
                    if (!bootstrapCfg.isEmpty()) {
                        if (bootstrapCfg.containsKey(RegistryConstants.ATTR_AUTOCOMMIT)) {
                            bootstrap.setDefaultAutoCommit(JSONUtils.getBoolean(bootstrapCfg, RegistryConstants.ATTR_AUTOCOMMIT));
                        }
                        if (bootstrapCfg.containsKey(RegistryConstants.ATTR_TXN_ISOLATION)) {
                            bootstrap.setDefaultTransactionIsolation(JSONUtils.getInteger(
                                bootstrapCfg,
                                RegistryConstants.ATTR_TXN_ISOLATION
                            ));
                        }
                        bootstrap.setDefaultCatalogName(JSONUtils.getString(bootstrapCfg, RegistryConstants.ATTR_DEFAULT_CATALOG));
                        bootstrap.setDefaultSchemaName(JSONUtils.getString(bootstrapCfg, RegistryConstants.ATTR_DEFAULT_SCHEMA));
                        String defObjectName = JSONUtils.getString(bootstrapCfg, RegistryConstants.ATTR_DEFAULT_OBJECT);
                        if (!CommonUtils.isEmpty(defObjectName) && CommonUtils.isEmpty(bootstrap.getDefaultSchemaName())) {
                            bootstrap.setDefaultSchemaName(JSONUtils.getString(bootstrapCfg, defObjectName));
                        }

                        if (bootstrapCfg.containsKey(RegistryConstants.ATTR_IGNORE_ERRORS)) {
                            bootstrap.setIgnoreErrors(JSONUtils.getBoolean(bootstrapCfg, RegistryConstants.ATTR_IGNORE_ERRORS));
                        }
                        bootstrap.setInitQueries(JSONUtils.deserializeStringList(bootstrapCfg, RegistryConstants.TAG_QUERY));
                    }

                    if (originalDriver != substitutedDriver) {
                        if (shouldCheckProviderMigration(substitutedDriver.getProviderDescriptor(), config)) {
                            final DBPDataSourceProvider dataSourceProvider = substitutedDriver.getDataSourceProvider();
                            if (dataSourceProvider instanceof DBPConnectionConfigurationMigrator migrator) {
                                if (migrator.migrationRequired(config)) {
                                    final DBPConnectionConfiguration migrated = new DBPConnectionConfiguration(config);
                                    try {
                                        migrator.migrateConfiguration(config, migrated);
                                        dataSource.setConnectionInfo(migrated);
                                        log.debug("Connection configuration for data source '" + id + "' was migrated successfully");
                                    } catch (DBException e) {
                                        log.error("Unable to migrate connection configuration for data source '" + id + "'", e);
                                    }
                                }
                            }
                        }
                    }
                }

                // Permissions
                {
                    deserializeModifyPermissions(conObject, dataSource);
                }

                // Filters
                for (Map<String, Object> filterCfg : JSONUtils.getObjectList(conObject, RegistryConstants.TAG_FILTERS)) {
                    var filterConfiguration = filterSerializer.deserializeObjectFilterConfig(filterCfg);
                    if (filterConfiguration.typeNamePresent()) {
                        dataSource.setObjectFilter(
                            filterConfiguration.typeName(),
                            filterConfiguration.objectID(),
                            filterConfiguration.filter()
                        );
                    }
                }

                // Preferences
                DataSourcePreferenceStore preferenceStore = dataSource.getPreferenceStore();
                preferenceStore.clear();
                Map<String, String> customProperties = JSONUtils.deserializeStringMap(conObject, RegistryConstants.TAG_CUSTOM_PROPERTIES);
                RemovedPreferences.removeFrom(customProperties, dataSource.getName());
                customProperties.forEach(preferenceStore::setValue);

                setCurrentUserSettings(dataSource, conObject);

                dataSource.setTags(
                    JSONUtils.deserializeStringMap(conObject, RegistryConstants.TAG_TAGS));

                {
                    // Extensions
                    Map<String, Object> extensions = null;
                    if (conObject.containsKey(RegistryConstants.TAG_PROPERTIES)) {
                        // Backward compatibility
                        extensions = JSONUtils.deserializeProperties(conObject, RegistryConstants.TAG_PROPERTIES);
                    } else if (conObject.containsKey(RegistryConstants.TAG_EXTENSIONS)) {
                        extensions = JSONUtils.deserializeProperties(conObject, RegistryConstants.TAG_EXTENSIONS);
                    }
                    if (extensions == null) {
                        extensions = new LinkedHashMap<>();
                    }
                    dataSource.setExtensions(extensions);
                }

                // Virtual model
                String vmID = CommonUtils.toString(conObject.get("virtual-model-id"), id);
                DBVModel dbvModel = modelMap.get(vmID);
                if (dbvModel != null) {
                    dataSource.setVirtualModel(dbvModel);
                }

                deserializeAdditionalProperties(dataSource, conObject);
                // Add to the list
                if (newDataSource) {
                    parseResults.addedDataSources.add(dataSource);
                    connectionConfigurationChanged = true;
                } else {
                    parseResults.updatedDataSources.add(dataSource);
                    try {
                        if (!dataSource.equalSettings(oldDataSource)) {
                            connectionConfigurationChanged = true;
                        }
                    } finally {
                        oldDataSource.dispose();
                    }
                }
            }

            // Saved filters
            for (Map<String, Object> ctMap : JSONUtils.getObjectList(configurationMap, "saved-filters")) {
                DBSObjectFilter filter = filterSerializer.deserializeObjectFilter(ctMap);
                registry.addSavedFilter(filter);
            }
            // Shared and unused parsed models are templates, not owned by a data source.
            for (DBVModel model : modelMap.values()) {
                if (model.getDataSourceContainer() == null) {
                    model.dispose();
                }
            }
        }
        return connectionConfigurationChanged;

    }

    /**
     * The connections that can't be read, found before anything is changed. They are kept, so that a save puts them back.
     */
    @NotNull
    private Set<String> findDamagedConnections(
        @NotNull DBPDataSourceConfigurationStorage storage,
        @NotNull String configurationText,
        @NotNull Map<String, Object> configurationMap,
        @NotNull DataSourceParseResults parseResults
    ) throws DBException {
        Set<String> ids = new LinkedHashSet<>();
        if (configurationMap.get("connections") instanceof Map<?, ?> connections) { //$NON-NLS-1$
            for (Map.Entry<?, ?> connection : connections.entrySet()) {
                if (DamagedConnection.isDamaged(connection.getValue())) {
                    ids.add((String) connection.getKey());
                }
            }
        } else if (configurationMap.get("connections") != null) { //$NON-NLS-1$
            throw new DBException("The connections of " + storage.getStorageName() + " can't be read");
        }
        if (ids.isEmpty()) {
            return ids;
        }
        JsonObject configuration = JsonParser.parseString(configurationText).getAsJsonObject();
        List<DamagedConnection> damagedConnections = new ArrayList<>();
        for (String id : ids) {
            T dataSource = registry.getDataSource(id);
            if (dataSource != null && storage.equals(dataSource.getStorage())) {
                // Read again while it is in use: leaving it out would close it, keeping it would overwrite the file
                throw new DBException("Connection " + id + " of " + storage.getStorageName() + " can't be read");
            }
            log.warn("Connection " + id + " of " + storage.getStorageName() + " can't be read; it is left out and kept in the file");
            DamagedConnection damaged = DamagedConnection.create(id, configuration, secureProperties.get(id));
            damagedConnections.add(damaged);
            if (damaged.getFolder() != null) {
                // Not removed as a folder that nothing is in
                registry.findFolderByPath(damaged.getFolder(), true, parseResults);
            }
        }
        parseResults.damagedConnections.put(storage.getStorageId(), damagedConnections);
        return ids;
    }

    /**
     * An edited file can have two connections with one ID, or the ID of a connection of another file of the project. Only one of
     * them would be read and saved again. The other one gets an ID of its own and a copy of the saved login. The connections of
     * the default file keep theirs.
     */
    @NotNull
    private String makeIdsUnique(
        @NotNull DataSourceConfigurationManager configurationManager,
        @NotNull DBPDataSourceConfigurationStorage storage,
        @NotNull String configurationText,
        @NotNull DataSourceParseResults parseResults
    ) throws IOException {
        if (CompanyPolicyConnections.isPolicyStorage(storage)) {
            return configurationText;
        }
        List<Map.Entry<String, JsonElement>> connections = readConnections(configurationText);
        Set<String> otherIds = new HashSet<>();
        if (!storage.isDefault()) {
            for (Set<DBPDataSourceContainer> read : List.of(parseResults.addedDataSources, parseResults.updatedDataSources)) {
                read.forEach(dataSource -> otherIds.add(dataSource.getId()));
            }
            try {
                String defaultText = readConfigurationText(registry.getProject(), registry.getDefaultStorage(), configurationManager, null);
                if (!CommonUtils.isEmptyTrimmed(defaultText)) {
                    readConnections(defaultText).forEach(connection -> otherIds.add(connection.getKey()));
                }
            } catch (DBException | IOException | RuntimeException e) {
                // Told when the default file itself is read
                log.debug("Can't read the IDs of the default file", e);
            }
        }
        Set<String> ids = connections.stream().map(Map.Entry::getKey).collect(Collectors.toCollection(HashSet::new));
        JsonObject unique = new JsonObject();
        boolean changed = false;
        for (int i = 0; i < connections.size(); i++) {
            String id = connections.get(i).getKey();
            JsonElement connection = connections.get(i).getValue();
            boolean repeated = connections.subList(i + 1, connections.size()).stream().anyMatch(other -> other.getKey().equals(id))
                || otherIds.contains(id) && !CompanyPolicyConnections.isReplaced(configurationManager, storage, id)
                && !DamagedConnection.isDamaged(CONFIG_GSON.fromJson(connection, Object.class));
            String newId = id;
            for (int number = 2; repeated && (ids.contains(newId) || otherIds.contains(newId)); number++) {
                newId = id + "-" + number; //$NON-NLS-1$
            }
            if (repeated) {
                log.warn("The ID " + id + " is used twice, in " + storage.getStorageName() + " too: one connection gets the ID " + newId);
                ids.add(newId);
                if (secureProperties.get(id) != null) {
                    secureProperties.putIfAbsent(newId, new LinkedHashMap<>(secureProperties.get(id)));
                }
                changed = true;
            }
            unique.add(newId, connection);
        }
        if (!changed) {
            return configurationText;
        }
        JsonObject configuration = JsonParser.parseString(configurationText).getAsJsonObject();
        configuration.add("connections", unique); //$NON-NLS-1$
        return CONFIG_GSON.toJson(configuration);
    }

    /**
     * The connections by ID, as they are in the text: a JSON object would keep only the last one of an ID.
     */
    @NotNull
    private static List<Map.Entry<String, JsonElement>> readConnections(@NotNull String configurationText) throws IOException {
        List<Map.Entry<String, JsonElement>> connections = new ArrayList<>();
        JsonReader reader = new JsonReader(new StringReader(configurationText));
        reader.setStrictness(Strictness.LENIENT);
        reader.beginObject();
        while (reader.hasNext()) {
            if (reader.nextName().equals("connections") && reader.peek() == JsonToken.BEGIN_OBJECT) { //$NON-NLS-1$
                reader.beginObject();
                while (reader.hasNext()) {
                    connections.add(new AbstractMap.SimpleEntry<>(reader.nextName(), JsonParser.parseReader(reader)));
                }
                reader.endObject();
            } else {
                reader.skipValue();
            }
        }
        return connections;
    }

    public static boolean shouldCheckProviderMigration(
        @NotNull DBPDataSourceProviderDescriptor providerDescriptor,
        @NotNull DBPConnectionConfiguration configuration
    ) {
        if (!providerDescriptor.supportsDriverMigration()) {
            return false;
        }
        String completedProperty = providerDescriptor instanceof DataSourceProviderDescriptor descriptor
            ? descriptor.getMigrationCompletedProperty() : null;
        return completedProperty == null || configuration.getProviderProperty(completedProperty) == null;
    }

    public static boolean readCloseIdleConnectionSetting(@NotNull Map<String, Object> configuration) {
        return JSONUtils.getBoolean(
            configuration,
            RegistryConstants.ATTR_CLOSE_IDLE_ENABLED,
            DBPConnectionConfiguration.CLOSE_IDLE_CONNECTION_DEFAULT
        );
    }

    protected void deserializeDataSource(
        @NotNull DataSourceParseResults parseResults,
        @NotNull T dataSource,
        @NotNull Map<String, Object> conObject
    ) {
        dataSource.setName(CommonUtils.notNull(JSONUtils.getString(conObject, RegistryConstants.ATTR_NAME), "?"));
        dataSource.setDescription(JSONUtils.getString(conObject, RegistryConstants.TAG_DESCRIPTION));
        boolean sharedCredentials = JSONUtils.getBoolean(
            conObject,
            RegistryConstants.ATTR_SHARED_CREDENTIALS);
        dataSource.forceSetSharedCredentials(sharedCredentials);
        dataSource.setSavePassword(JSONUtils.getBoolean(conObject, RegistryConstants.ATTR_SAVE_PASSWORD));
        dataSource.setDriverSubstitution(DataSourceProviderRegistry.getInstance()
            .getDriverSubstitution(CommonUtils.notEmpty(JSONUtils.getString(conObject, ATTR_DRIVER_SUBSTITUTION))));

        dataSource.setConnectionReadOnly(JSONUtils.getBoolean(conObject, RegistryConstants.ATTR_READ_ONLY));
        final String folderPath = JSONUtils.getString(conObject, RegistryConstants.ATTR_FOLDER);
        dataSource.setFolder(folderPath == null ? null : registry.findFolderByPath(folderPath, true, parseResults));
        dataSource.setLockPasswordHash(CommonUtils.toString(conObject.get(RegistryConstants.ATTR_LOCK_PASSWORD)));
    }


    private void setCurrentUserSettings(@NotNull T dataSource, @NotNull Map<String, Object> conObject) {
        DBPObjectSettingsProvider settingsProvider = DBUtils.getAdapter(DBPObjectSettingsProvider.class, dataSource.getProject());
        Map<String, String> userSettings = null;
        if (settingsProvider != null) {
            try {
                userSettings = settingsProvider.getObjectSettings(SMObjectType.datasource, dataSource.getId());
            } catch (Exception e) {
                log.warn("Error reading user datasource settings", e);
            }
        }

        DataSourcePreferenceStore preferenceStore = dataSource.getPreferenceStore();
        if (userSettings != null) {

            Map<String, String> datasourceUserSettings = userSettings.entrySet().stream()
                .filter(setting -> !DataSourceNavigatorSettings.NAVIGATOR_SETTINGS.contains(setting.getKey()))
                .collect(Collectors.toMap(Map.Entry::getKey, Map.Entry::getValue));
            preferenceStore.putUserSettings(datasourceUserSettings);
        }

        dataSource.getNavigatorSettings().reset();

        // Navigator settings
        if (!CommonUtils.isEmpty(userSettings) && userSettings.keySet().stream().anyMatch(
            DataSourceNavigatorSettings.NAVIGATOR_SETTINGS::contains)
        ) {
            // There are custom navigator settings
            DataSourceNavigatorSettingsUtils.loadSettingsFromMap(dataSource.getNavigatorSettings(), userSettings);
            dataSource.getNavigatorSettings().setUserSettings(true);
            DataSourceNavigatorSettings originalSettings = new DataSourceNavigatorSettings();
            DataSourceNavigatorSettingsUtils.loadSettingsFromMap(originalSettings, conObject);
            dataSource.getNavigatorSettings().setOriginalSettings(originalSettings);
        } else {
            DataSourceNavigatorSettingsUtils.loadSettingsFromMap(dataSource.getNavigatorSettings(), conObject);
        }

        if (!CommonUtils.isEmpty(userSettings)) {
            UserDBSObjectFilterUtils.setUserObjectFilters(dataSource, userSettings);
        }
    }

    private boolean shouldUpdateCreds(@NotNull SecureCredentials creds) {
        boolean isCredsResolved = (creds.getUserName() != null && creds.getUserPassword() != null) ||
            !CommonUtils.isEmpty(creds.getProperties());
        return isCredsResolved
            // in TE secrets must be resolved by dataSource itself, if not present here
            || !DBWorkbench.isDistributed();
    }


    /**
     * Deserialize additional datasource properties
     * @param dataSource - deserializable datasource
     * @param conObject - full datasource config
     */
    protected void deserializeAdditionalProperties(@NotNull T dataSource, @NotNull Map<String, Object> conObject) {

    }

    @Nullable
    private Map<String, Map<String, Map<String, String>>> readSecureCredentials(
        @NotNull DBPDataSourceConfigurationStorage configurationStorage,
        @NotNull DataSourceConfigurationManager configurationManager,
        @Nullable Collection<String> dataSourceIds
    ) throws DBException {
        if (configurationManager.isSecure()) {
            return null;
        }
        if (configurationManager instanceof DataSourceConfigurationManagerNIO files) {
            // Desktop project files: credentials are in the OS secure storage (an old file is moved there)
            return registry.isTrial() ? files.previewCredentials(configurationStorage) : files.loadCredentials(configurationStorage);
        }
        final String name = DBPDataSourceRegistry.CREDENTIALS_CONFIG_FILE_PREFIX
                + configurationStorage.getStorageSubId() + DBPDataSourceRegistry.CREDENTIALS_CONFIG_FILE_EXT;
        try (InputStream is = configurationManager.readConfiguration(name, dataSourceIds)) {
            if (is == null) {
                return null;
            }
            String data = loadConfigFile(registry.getProject(), is, true);
            return CONFIG_GSON.fromJson(data, new TypeToken<Map<String, Map<String, Map<String, String>>>>() {
            }.getType());
        } catch (IOException e) {
            // here we catch any exceptions that happens for secure credential
            // reading
            throw new DBException("Project secure credentials can not be read", e);
        }
    }

    @Nullable
    static Map<String, Object> readConfiguration(
        @NotNull DBPProject project,
        @NotNull DBPDataSourceConfigurationStorage configurationStorage,
        @NotNull DataSourceConfigurationManager configurationManager,
        @Nullable Collection<String> dataSourceIds
    ) throws DBException, IOException {
        String text = readConfigurationText(project, configurationStorage, configurationManager, dataSourceIds);
        return text == null ? null : JSONUtils.parseMap(CONFIG_GSON, new StringReader(text));
    }

    @Nullable
    static String readConfigurationText(
        @NotNull DBPProject project,
        @NotNull DBPDataSourceConfigurationStorage configurationStorage,
        @NotNull DataSourceConfigurationManager configurationManager,
        @Nullable Collection<String> dataSourceIds
    ) throws DBException, IOException {
        InputStream is;
        if (configurationStorage instanceof DataSourceMemoryStorage) {
            is = ((DataSourceMemoryStorage) configurationStorage).getInputStream();
        } else {
            is = configurationManager.readConfiguration(configurationStorage.getStorageName(), dataSourceIds);
        }
        if (is == null) {
            return null;
        }
        try (is) {
            return loadConfigFile(project, is, project.isEncryptedProject());
        } catch (DBInterruptedException e) {
            // happens only if user cancelled entering password
            // not a community level
            throw e;
        } catch (IOException e) {
            // intercept exceptions for crypted configuration
            // for community provide a dialog
            throw new DBException(e.getMessage(), e);
        }
    }

    @Nullable
    private static DBPDriver parseOrCreateDriver(
        @NotNull String id,
        @NotNull String providerId,
        @NotNull String driverId,
        boolean createIfAbsent
    ) {
        if (CommonUtils.isEmpty(providerId)) {
            log.debug("Empty datasource provider for datasource '" + id + "'");
            return null;
        }

        if (CommonUtils.isEmpty(driverId)) {
            log.debug("Empty driver for datasource '" + id + "'");
            return null;
        }

        DataSourceProviderDescriptor provider = DataSourceProviderRegistry.getInstance().getDataSourceProvider(providerId);
        if (provider == null) {
            if (createIfAbsent) {
                log.debug("Can't find datasource provider " + providerId + " for datasource '" + id + "'");
                provider = (DataSourceProviderDescriptor) DataSourceProviderRegistry.getInstance().makeFakeProvider(providerId);
            } else {
                return null;
            }
        }

        DBPDriver curDriver = provider.getOriginalDriver(driverId);
        if (curDriver == null) {
            if (createIfAbsent) {
                log.debug("Can't find driver " + driverId + " in datasource provider "
                    + provider.getId() + " for datasource '" + id + "'. Create new driver");
                DriverDescriptor driver = provider.createDriver(driverId);
                driver.setName(driverId);
                driver.setDescription("Missing driver " + driverId);
                driver.setTemporary(true);
                provider.addDriver(driver);
                curDriver = driver;
            }
        }
        return curDriver;
    }

    private void deserializeModifyPermissions(
        @Nullable Map<String, Object> conObject,
        @NotNull DBPDataSourcePermissionOwner permissionOwner
    ) {
        if (conObject == null) {
            return;
        }
        Map<String, Object> securityCfg = JSONUtils.getObject(conObject, "security");
        List<DBPDataSourcePermission> permissions = new ArrayList<>();
        if (!CommonUtils.isEmpty(securityCfg)) {
            List<String> permissionRestrictions = JSONUtils.deserializeStringList(securityCfg, "permission-restrictions");
            if (!CommonUtils.isEmpty(permissionRestrictions)) {
                for (String perm : permissionRestrictions) {
                    try {
                        permissions.add(DBPDataSourcePermission.getById(perm));
                    } catch (IllegalArgumentException e) {
                        log.debug(e);
                    }
                }
            }
        }
        permissionOwner.setModifyPermissions(permissions);
    }

    private static void saveFolder(@NotNull JsonWriter json, @NotNull DataSourceFolder folder) throws IOException {
        json.name(folder.getFolderPath());

        json.beginObject();
        JSONUtils.fieldNE(json, RegistryConstants.ATTR_DESCRIPTION, folder.getDescription());

        json.endObject();
    }

    protected void saveDataSource(
        @NotNull DataSourceParser.ContextParameters contextParameters,
        @NotNull JsonWriter json,
        @NotNull T dataSource,
        @NotNull Map<String, DBPExternalConfiguration> externalConfigurations
    ) throws IOException {
        json.name(dataSource.getId());
        json.beginObject();
        serializeDataSource(contextParameters, json, dataSource, externalConfigurations);
        json.endObject();
    }

    protected void serializeDataSource(
        @NotNull DataSourceParser.ContextParameters contextParameters,
        @NotNull JsonWriter json,
        @NotNull T dataSource,
        @NotNull Map<String, DBPExternalConfiguration> externalConfigurations
    ) throws IOException {
        JSONUtils.field(json, RegistryConstants.ATTR_PROVIDER, dataSource.getDriver().getProviderDescriptor().getId());
        JSONUtils.field(json, RegistryConstants.ATTR_DRIVER, dataSource.getDriver().getId());
        if (dataSource.getDriver() != dataSource.getOriginalDriver()) {
            JSONUtils.field(json, ATTR_ORIGINAL_PROVIDER, dataSource.getOriginalDriver().getProviderDescriptor().getId());
            JSONUtils.field(json, ATTR_ORIGINAL_DRIVER, dataSource.getOriginalDriver().getId());
        }
        if (dataSource.getDriverSubstitution() != null) {
            JSONUtils.field(json, ATTR_DRIVER_SUBSTITUTION, dataSource.getDriverSubstitution().getId());
        }
        DBPDataSourceOrigin origin = dataSource.getOriginSource();
        if (origin != DataSourceOriginLocal.INSTANCE) {
            Map<String, Object> originProps = new LinkedHashMap<>();
            originProps.put(ATTR_ORIGIN_TYPE, origin.getType());
            if (origin instanceof DBPDataSourceOriginExternal) {
                DBPExternalConfiguration externalConfiguration = ((DBPDataSourceOriginExternal) origin).getExternalConfiguration();
                if (externalConfiguration != null) {
                    originProps.put(ATTR_ORIGIN_CONFIGURATION, externalConfiguration.getId());
                    externalConfigurations.put(externalConfiguration.getId(), externalConfiguration);
                }
            }
            originProps.putAll(origin.getDataSourceConfiguration());
            JSONUtils.serializeProperties(json, TAG_ORIGIN, originProps);
        }
        JSONUtils.field(json, RegistryConstants.ATTR_NAME, dataSource.getName());
        JSONUtils.fieldNE(json, RegistryConstants.TAG_DESCRIPTION, dataSource.getDescription());
        if (dataSource.isSavePassword()) JSONUtils.field(json, RegistryConstants.ATTR_SAVE_PASSWORD, true);
        if (dataSource.isSharedCredentials()) JSONUtils.field(json, RegistryConstants.ATTR_SHARED_CREDENTIALS, true);

        DataSourceNavigatorSettings.saveSettingsToMap(json, dataSource.getOriginalNavigatorSettings());

        if (dataSource.isOwnConnectionReadOnly()) JSONUtils.field(json, RegistryConstants.ATTR_READ_ONLY, true);

        if (dataSource.getFolder() != null) {
            JSONUtils.field(json, RegistryConstants.ATTR_FOLDER, dataSource.getFolder().getFolderPath());
        }
        final String lockPasswordHash = dataSource.getLockPasswordHash();
        if (!CommonUtils.isEmpty(lockPasswordHash)) {
            JSONUtils.field(json, RegistryConstants.ATTR_LOCK_PASSWORD, lockPasswordHash);
        }

        if (dataSource.hasSharedVirtualModel()) {
            JSONUtils.field(json, "virtual-model-id", dataSource.getVirtualModel().getId());
        }

        DataSourceConfigurationManager configurationManager = contextParameters.configurationManager();
        {
            // Connection info
            DBPConnectionConfiguration connectionInfo = dataSource.getConnectionConfiguration();
            json.name("configuration");
            json.beginObject();
            JSONUtils.fieldNE(json, RegistryConstants.ATTR_HOST, connectionInfo.getHostName());
            JSONUtils.fieldNE(json, RegistryConstants.ATTR_PORT, connectionInfo.getHostPort());
            JSONUtils.fieldNE(json, RegistryConstants.ATTR_SERVER, connectionInfo.getServerName());
            JSONUtils.fieldNE(json, RegistryConstants.ATTR_DATABASE, connectionInfo.getDatabaseName());
            JSONUtils.fieldNE(json, RegistryConstants.ATTR_URL, connectionInfo.getUrl());
            JSONUtils.fieldNE(json, RegistryConstants.ATTR_CONFIGURATION_TYPE, connectionInfo.getConfigurationType().toString());

            if (dataSource.getProject().isUseSecretStorage()) {
                // should be stored in secrets
            } else if (configurationManager.isTrusted()) {
                if (configurationManager.isSecure()) {
                    // Secure manager == save to buffer
                    DataSourceParser.savePlainCredentials(json, new SecureCredentials(dataSource));
                } else {
                    DataSourceParser.saveSecuredCredentials(
                        contextParameters,
                        dataSource,
                        null,
                        null,
                        new SecureCredentials(dataSource)
                    );
                }
            }

            JSONUtils.fieldNE(json, RegistryConstants.ATTR_HOME, connectionInfo.getClientHomeId());
            if (connectionInfo.getOwnConnectionType() != null) {
                JSONUtils.field(json, RegistryConstants.ATTR_TYPE, connectionInfo.getOwnConnectionType().getId());
            }
            JSONUtils.fieldNE(json, RegistryConstants.ATTR_COLOR, connectionInfo.getConnectionColor());
            // Save other
            if (connectionInfo.getKeepAliveInterval() > 0) {
                JSONUtils.field(json, RegistryConstants.ATTR_KEEP_ALIVE, connectionInfo.getKeepAliveInterval());
            }
            if (connectionInfo.isCloseIdleConnection() != DBPConnectionConfiguration.CLOSE_IDLE_CONNECTION_DEFAULT) {
                JSONUtils.field(json, RegistryConstants.ATTR_CLOSE_IDLE_ENABLED, connectionInfo.isCloseIdleConnection());
            }
            if (connectionInfo.getCloseIdleInterval() > 0) {
                JSONUtils.field(json, RegistryConstants.ATTR_CLOSE_IDLE, connectionInfo.getCloseIdleInterval());
            }
            if (connectionInfo.getIdleTransactionReminder() != null) {
                JSONUtils.field(json, RegistryConstants.ATTR_IDLE_TXN_REMINDER, connectionInfo.getIdleTransactionReminder());
            }
            if (connectionInfo.getIdleTransactionPeriod() > 0) {
                JSONUtils.field(json, RegistryConstants.ATTR_IDLE_TXN_PERIOD, connectionInfo.getIdleTransactionPeriod());
            }
            if (connectionInfo.isIdleTransactionRollback()) {
                JSONUtils.field(json, RegistryConstants.ATTR_IDLE_TXN_ROLLBACK, true);
            }
            JSONUtils.fieldNE(json, "config-profile-source", connectionInfo.getConfigProfileSource());
            JSONUtils.fieldNE(json, "config-profile", connectionInfo.getConfigProfileName());
            JSONUtils.serializeProperties(json, RegistryConstants.TAG_PROPERTIES, connectionInfo.getProperties(), true);
            JSONUtils.serializeProperties(json, RegistryConstants.TAG_PROVIDER_PROPERTIES, connectionInfo.getProviderProperties(), true);
            JSONUtils.fieldNE(json, RegistryConstants.ATTR_AUTH_MODEL, connectionInfo.getAuthModelId());

            // Save events
            if (!ArrayUtils.isEmpty(connectionInfo.getDeclaredEvents())) {
                json.name(RegistryConstants.TAG_EVENTS);
                json.beginObject();
                for (DBPConnectionEventType eventType : connectionInfo.getDeclaredEvents()) {
                    DBRShellCommand command = connectionInfo.getEvent(eventType);
                    if (command == null) {
                        continue;
                    }
                    json.name(eventType.name());
                    json.beginObject();
                    JSONUtils.field(json, RegistryConstants.ATTR_ENABLED, command.isEnabled());
                    JSONUtils.field(json, RegistryConstants.ATTR_SHOW_PANEL, command.isShowProcessPanel());
                    JSONUtils.field(json, RegistryConstants.ATTR_WAIT_PROCESS, command.isWaitProcessFinish());
                    if (command.isWaitProcessFinish()) {
                        JSONUtils.field(json, RegistryConstants.ATTR_WAIT_PROCESS_TIMEOUT, command.getWaitProcessTimeoutMs());
                    }
                    JSONUtils.field(json, RegistryConstants.ATTR_TERMINATE_AT_DISCONNECT, command.isTerminateAtDisconnect());
                    JSONUtils.field(json, RegistryConstants.ATTR_PAUSE_AFTER_EXECUTE, command.getPauseAfterExecute());
                    JSONUtils.fieldNE(json, RegistryConstants.ATTR_WORKING_DIRECTORY, command.getWorkingDirectory());
                    JSONUtils.fieldNE(json, RegistryConstants.ATTR_COMMAND, command.getCommand());
                    json.endObject();
                }
                json.endObject();
            }

            {
                // Save network handlers' configurations
                if (!CommonUtils.isEmpty(connectionInfo.getHandlers())) {
                    json.name(RegistryConstants.TAG_HANDLERS);
                    json.beginObject();

                    String configProfileName = connectionInfo.getConfigProfileName();
                    DBWNetworkProfile networkProfile = CommonUtils.isEmpty(configProfileName) ? null :
                        registry.getNetworkProfiles().getProfile(connectionInfo.getConfigProfileSource(), configProfileName);
                    for (DBWHandlerConfiguration configuration : connectionInfo.getHandlers()) {
                        if (configuration.isEnabled()) {
                            DBWHandlerConfiguration profileConfig = networkProfile == null ? null :
                                networkProfile.getConfiguration(configuration.getHandlerDescriptor());
                            DataSourceParser.saveNetworkHandlerConfiguration(
                                contextParameters,
                                json,
                                dataSource,
                                null,
                                configuration,
                                profileConfig != null && !configurationManager.isTrusted()
                            );
                        }
                    }
                    json.endObject();
                }
            }

            // Save bootstrap info
            {
                DBPConnectionBootstrap bootstrap = connectionInfo.getBootstrap();
                if (bootstrap.hasData()) {
                    json.name(RegistryConstants.TAG_BOOTSTRAP);
                    json.beginObject();
                    if (bootstrap.getDefaultAutoCommit() != null) {
                        JSONUtils.field(json, RegistryConstants.ATTR_AUTOCOMMIT, bootstrap.getDefaultAutoCommit());
                    }
                    if (bootstrap.getDefaultTransactionIsolation() != null) {
                        JSONUtils.field(json, RegistryConstants.ATTR_TXN_ISOLATION, bootstrap.getDefaultTransactionIsolation());
                    }
                    JSONUtils.fieldNE(json, RegistryConstants.ATTR_DEFAULT_CATALOG, bootstrap.getDefaultCatalogName());
                    JSONUtils.fieldNE(json, RegistryConstants.ATTR_DEFAULT_SCHEMA, bootstrap.getDefaultSchemaName());
                    if (bootstrap.isIgnoreErrors()) {
                        JSONUtils.field(json, RegistryConstants.ATTR_IGNORE_ERRORS, true);
                    }
                    JSONUtils.serializeStringList(json, RegistryConstants.TAG_QUERY, bootstrap.getInitQueries());
                    json.endObject();
                }
            }

            json.endObject();
        }

        // Permissions
        serializeModifyPermissions(json, dataSource);

        // Filters
        filterSerializer.saveObjectFilters(json, RegistryConstants.TAG_FILTERS, dataSource, false);

        // Tags
        JSONUtils.serializeProperties(json, RegistryConstants.TAG_TAGS, dataSource.getTags(), true);

        // Preferences
        {
            // Save only properties who are differs from default values
            SimplePreferenceStore prefStore = dataSource.getPreferenceStore();
            Map<String, String> props = new TreeMap<>();
            for (String propName : prefStore.preferenceNames()) {
                String propValue = prefStore.getString(propName);
                String defValue = prefStore.getDefaultString(propName);
                if (propValue != null && !CommonUtils.equalObjects(propValue, defValue)) {
                    props.put(propName, propValue);
                }
            }
            if (!props.isEmpty()) {
                JSONUtils.serializeProperties(json, RegistryConstants.TAG_CUSTOM_PROPERTIES, props, true);
            }
        }

        // Extensions
        JSONUtils.serializeProperties(json, RegistryConstants.TAG_EXTENSIONS, dataSource.getExtensions(), true);
    }

    private void serializeModifyPermissions(
        @NotNull JsonWriter json,
        @NotNull DBPDataSourcePermissionOwner permissionOwner
    ) throws IOException {
        serializeModifyPermissions(json, permissionOwner, false);
    }

    private void serializeModifyPermissions(
        @NotNull JsonWriter json,
        @NotNull DBPDataSourcePermissionOwner permissionOwner,
        boolean serializeEmpty
    ) throws IOException {
        List<DBPDataSourcePermission> permissions = permissionOwner.getModifyPermission();
        if (!CommonUtils.isEmpty(permissions) || serializeEmpty) {
            json.name("security");
            json.beginObject();
            List<String> permIds = new ArrayList<>(permissions.size());
            for (DBPDataSourcePermission perm : permissions) permIds.add(perm.getId());
            JSONUtils.serializeStringList(json, "permission-restrictions", permIds, true, serializeEmpty);
            json.endObject();
        }
    }


    @NotNull
    protected static String getFolderPath(@NotNull String name, @NotNull Map<String, Object> configuration) {
        String parentFolder = JSONUtils.getObjectProperty(configuration, RegistryConstants.ATTR_PARENT);
        return parentFolder == null ? name : parentFolder + "/" + name;
    }

    @NotNull
    private static DBPDriver getReplacementDriver(@NotNull DBPDriver driver) {
        DBPDriver replacement = driver;

        while (replacement.getReplacedBy() != null) {
            replacement = replacement.getReplacedBy();
        }

        return replacement;
    }
}
