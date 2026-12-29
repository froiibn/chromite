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

import org.eclipse.core.runtime.IConfigurationElement;
import org.eclipse.core.runtime.IExtensionRegistry;
import org.eclipse.core.runtime.Platform;
import org.jkiss.api.CompositeObjectId;
import org.jkiss.code.NotNull;
import org.jkiss.code.Nullable;
import org.jkiss.dbeaver.DBException;
import com.seizia.chromite.Log;
import com.seizia.chromite.model.*;
import com.seizia.chromite.model.app.DBPRegistryListener;
import com.seizia.chromite.model.connection.*;
import com.seizia.chromite.model.impl.preferences.SimplePreferenceStore;
import com.seizia.chromite.model.preferences.DBPPreferenceListener;
import com.seizia.chromite.model.preferences.DBPPreferenceStore;
import com.seizia.chromite.registry.driver.DriverDescriptor;
import com.seizia.chromite.registry.driver.DriverDescriptorSerializerLegacy;
import com.seizia.chromite.registry.internal.RegistryMessages;
import com.seizia.chromite.runtime.DBWorkbench;
import com.seizia.chromite.utils.GeneralUtils;
import org.jkiss.utils.CommonUtils;
import org.jkiss.utils.xml.SAXListener;
import org.jkiss.utils.xml.SAXReader;
import org.jkiss.utils.xml.XMLBuilder;
import org.jkiss.utils.xml.XMLException;
import org.xml.sax.Attributes;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.Reader;
import java.io.StringReader;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.*;
import java.util.function.Consumer;
import java.util.stream.Collectors;

/**
 * 변경 이력:
 * - 2026-11-08 Chromite: {@code connection-types.xml}에 기본 연결 유형의 이름·설명을 화면 언어와 상관없이 저장하고 읽음
 *   ({@link DBPConnectionType#toStoredText}, {@link DBPConnectionType#fromStoredText})
 *   (docs/chromite/model-fixes.md "작은 모델·안전·라이선스 수정")
 * - 2026-11-09 Chromite: 연결 유형의 조회만 한 트랜잭션 자동으로 끝내기({@link DBPConnectionType#isAutoEndReadOnlyTransactions})를
 *   저장하고 읽음. 없는 파일은 꺼짐 (docs/chromite/idle-transactions.md "조회만 한 트랜잭션 끝내기")
 * - 2026-12-26 Chromite: 연결 유형의 쓰기 전 연결 이름 입력({@link DBPConnectionType#isTypeNameBeforeWrites})을 저장하고 읽음.
 *   없는 파일은 꺼짐 (작업 721, docs/chromite/production-protection.md)
 * - 2026-12-26 Chromite: 연결 유형의 쓰기 허용 시간({@link DBPConnectionType#getWriteHours})과 새 연결 읽기 전용
 *   ({@link DBPConnectionType#isNewConnectionsReadOnly})을 저장하고 읽음. 없는 파일은 꺼짐 (작업 722, docs/chromite/production-protection.md)
 * - 2026-12-26 Chromite: 회사 정책이 더하는 연결 유형을 사용자의 유형 뒤에 더하고, 파일에는 사용자의 값만 저장함
 *   (작업 738, docs/chromite/company-policy.md)
 * - 2026-12-27 Chromite: 연결 유형의 차단된 세션 알림({@link DBPConnectionType#isAlertBlockedSessions})과 초를 저장하고 읽음.
 *   없는 파일은 꺼짐 (작업 816, docs/chromite/server-alerts.md)
 * - 2026-12-27 Chromite: 오래 열린 트랜잭션 알림({@link DBPConnectionType#isAlertLongTransactions})과 분, 세션 한도 알림
 *   ({@link DBPConnectionType#isAlertSessionLimit})과 비율도 같은 방식 (작업 816)
 * - 2026-12-28 Chromite: 디스크 공간 알림({@link DBPConnectionType#isAlertDiskSpace})과 비율도 같은 방식 (작업 816)
 * - 2026-12-28 Chromite: 복사한 드라이버가 원본의 설정을 받음 (작업 954, docs/chromite/driver-copies.md)
 * - 2026-12-29 Chromite: 연결 유형을 저장하지 못하면 화면에 보임 (작업 1221, docs/chromite/settings-files.md)
 * - 2026-12-29 Chromite: 연결 유형 파일을 읽지 못했으면 저장하지 않음 (작업 1245, docs/chromite/settings-files.md)
 * - 2026-12-29 Chromite: 드라이버 파일도 읽지 못했으면 저장하지 않음 (작업 1261, docs/chromite/settings-files.md)
 */
public class DataSourceProviderRegistry implements DBPDataSourceProviderRegistry {
    private static final Log log = Log.getLog(DataSourceProviderRegistry.class);

    private static DataSourceProviderRegistry instance = null;

    public static synchronized boolean isInstantiated() {
        return instance != null;
    }

    @NotNull
    public static synchronized DataSourceProviderRegistry getInstance() {
        if (instance == null) {
            instance = new DataSourceProviderRegistry();
            instance.loadExtensions(Platform.getExtensionRegistry());
        }
        return instance;
    }

    private final List<DataSourceProviderDescriptor> dataSourceProviders = new ArrayList<>();
    private final Map<String, DataSourceProviderDescriptor> dataSourceProvidersMap = new LinkedHashMap<>();
    private final Map<String, DataSourceTypeDescriptor> dataSourceTypes = new LinkedHashMap<>();
    private final List<DBPRegistryListener> registryListeners = new ArrayList<>();
    private final List<DataSourceHandlerDescriptor> dataSourceHandlers = new ArrayList<>();
    private final Map<String, DBPConnectionType> connectionTypes = new LinkedHashMap<>();
    private final Object connectionTypesReloadLock = new Object();
    private final SaveErrorNotice typesSaveError = new SaveErrorNotice();
    // Saving would write only the types that were read
    private volatile Throwable typesReadError;
    // The same for the drivers
    private volatile Throwable driversReadError;
    private final Map<String, ExternalResourceDescriptor> resourceContributions = new LinkedHashMap<>();

    private final List<EditorContributionDescriptor> editorContributors = new ArrayList<>();
    private final Map<String, List<EditorContributionDescriptor>> contributionCategoryMap = new HashMap<>();

    private final Map<String, DataSourceAuthModelDescriptor> authModels = new LinkedHashMap<>();
    private final List<DataSourceConfigurationStorageDescriptor> dataSourceConfigurationStorageDescriptors = new ArrayList<>();

    private final DBPPreferenceStore globalDataSourcePreferenceStore;

    private final Map<String, DataSourceOriginProviderDescriptor> dataSourceOrigins = new LinkedHashMap<>();
    private final Map<String, DBPDriverSubstitutionDescriptor> driverSubstitutions = new HashMap<>();

    private DataSourceProviderRegistry() {
        dataSourceTypes.put(DBPDataSourceType.CUSTOM_ID, new DataSourceTypeDescriptor(
            DBPDataSourceType.CUSTOM_ID, "Custom", "Custom data source", "User-defined data source type", DBIcon.DATABASE_DEFAULT));
        globalDataSourcePreferenceStore = new SimplePreferenceStore() {
            @Override
            public void addPropertyChangeListener(@NotNull DBPPreferenceListener listener) {
                super.addPropertyChangeListener(listener);
            }

            @Override
            public void removePropertyChangeListener(@NotNull DBPPreferenceListener listener) {
                super.removePropertyChangeListener(listener);
            }

            @Override
            public void save() {
                // do nothing
            }
        };
        WorkspaceConfigEventManager.addConfigChangedListener(DriverDescriptorSerializerLegacy.DRIVERS_FILE_NAME,
            o -> onDriversConfigChanged()
        );
        WorkspaceConfigEventManager.addConfigChangedListener(
            RegistryConstants.CONNECTION_TYPES_FILE_NAME,
            o -> reloadConnectionTypes()
        );
    }

    private void onDriversConfigChanged() {
        // Delete custom drivers because they are removed from drivers.xml
        for (DataSourceProviderDescriptor dsp : dataSourceProviders) {
            dsp.removeCustomAndDisabledDrivers();
        }
        readDriversConfig();

        fireRegistryReload();
    }

    private void loadExtensions(@NotNull IExtensionRegistry registry) {
        // Load datasource providers from external plugins
        {
            // Sort - parse providers with parent in the end
            List<IConfigurationElement> allConfigurationElements = Arrays.asList(
                registry.getConfigurationElementsFor(DataSourceProviderDescriptor.EXTENSION_ID));

            for (IConfigurationElement ext : allConfigurationElements) {
                if (RegistryConstants.TAG_DATASOURCE_TYPE.equals(ext.getName())) {
                    DataSourceTypeDescriptor type = new DataSourceTypeDescriptor(ext);
                    DataSourceTypeDescriptor oldType = dataSourceTypes.putIfAbsent(type.getId(), type);
                    if (oldType != null) {
                        log.warn("Duplicate data source type '" + type.getId() + "'");
                    }
                }
            }

            List<IConfigurationElement> configurationElements = sortConfigurationElements(allConfigurationElements.stream()
                .filter(ext -> RegistryConstants.TAG_DATASOURCE.equals(ext.getName()))
                .toArray(IConfigurationElement[]::new));
            configurationElements.addAll(allConfigurationElements.stream()
                .filter(ext -> !RegistryConstants.TAG_DATASOURCE.equals(ext.getName()))
                .filter(ext -> !RegistryConstants.TAG_DATASOURCE_TYPE.equals(ext.getName()))
                .toList());

            // Load datasource providers in three steps to link them with parent providers and load the rest of config
            for (IConfigurationElement ext : configurationElements) {
                switch (ext.getName()) {
                    case RegistryConstants.TAG_DATASOURCE: {
                        DataSourceProviderDescriptor provider = new DataSourceProviderDescriptor(this, ext);
                        dataSourceProviders.add(provider);
                        dataSourceProvidersMap.put(provider.getId(), provider);
                        break;
                    }
                    case RegistryConstants.TAG_DATASOURCE_ORIGIN: {
                        DataSourceOriginProviderDescriptor provider = new DataSourceOriginProviderDescriptor(ext);
                        dataSourceOrigins.put(provider.getId(), provider);
                        break;
                    }
                }
            }

            for (IConfigurationElement ext : configurationElements) {
                switch (ext.getName()) {
                    case RegistryConstants.TAG_DATASOURCE: {
                        DataSourceProviderDescriptor provider = getDataSourceProvider(ext.getAttribute(RegistryConstants.ATTR_ID));
                        if (provider != null) {
                            provider.linkParentProvider(ext);
                        }
                        break;
                    }
                    case RegistryConstants.TAG_DATASOURCE_PATCH: {
                        String dsId = ext.getAttribute(RegistryConstants.ATTR_ID);
                        DataSourceProviderDescriptor dataSourceProvider = getDataSourceProvider(dsId);
                        if (dataSourceProvider != null) {
                            dataSourceProvider.patchConfigurationFrom(ext);
                        } else {
                            log.warn("Datasource '" + dsId + "' not found for patch");
                        }
                        break;
                    }
                    case "datasourceReplace": {
                        String providerId = ext.getAttribute("provider");
                        String providerClass = ext.getAttribute("class");
                        if (providerId != null && providerClass != null) {
                            DataSourceProviderDescriptor provider = getDataSourceProvider(providerId);
                            if (provider == null) {
                                log.error("Cannot replace provider '" + providerId + "' - bad provider ID");
                            } else {
                                provider.replaceImplClass(ext.getContributor(), providerClass);
                            }
                        }
                        break;
                    }
                    case RegistryConstants.TAG_EDITOR_CONTRIBUTION: {
                        // Load tree contributions
                        EditorContributionDescriptor descriptor = new EditorContributionDescriptor(ext);
                        editorContributors.add(descriptor);
                        List<EditorContributionDescriptor> list = contributionCategoryMap.computeIfAbsent(
                            descriptor.getCategory(), k -> new ArrayList<>());
                        list.add(descriptor);
                        break;
                    }
                    case RegistryConstants.TAG_DRIVER_SUBSTITUTION: {
                        final DBPDriverSubstitutionDescriptor descriptor = new DriverSubstitutionDescriptor(ext);
                        driverSubstitutions.put(descriptor.getId(), descriptor);
                        break;
                    }
                }
            }
            for (IConfigurationElement ext : configurationElements) {
                if (RegistryConstants.TAG_DATASOURCE.equals(ext.getName())) {
                    DataSourceProviderDescriptor provider = getDataSourceProvider(ext.getAttribute(RegistryConstants.ATTR_ID));
                    if (provider != null) {
                        provider.loadExtraConfig(ext);
                    }
                }
            }

            dataSourceProviders.sort((o1, o2) -> {
                if (o1.isDriversManageable() && !o2.isDriversManageable()) {
                    return 1;
                }
                if (o2.isDriversManageable() && !o1.isDriversManageable()) {
                    return -1;
                }
                return o1.getName().compareToIgnoreCase(o2.getName());
            });
        }

        // Load connection types
        {
            reloadConnectionTypes();
        }

        // Load external resources information
        {
            IConfigurationElement[] extElements = registry.getConfigurationElementsFor(ExternalResourceDescriptor.EXTENSION_ID);
            for (IConfigurationElement ext : extElements) {
                ExternalResourceDescriptor resource = new ExternalResourceDescriptor(ext);
                resourceContributions.put(resource.getName(), resource);
                if (!CommonUtils.isEmpty(resource.getAlias())) {
                    for (String alias : resource.getAlias().split(",")) {
                        resourceContributions.put(alias, resource);
                    }
                }
            }
        }

        // Load datasource handlers
        {
            IConfigurationElement[] extElements = registry.getConfigurationElementsFor(DataSourceHandlerDescriptor.EXTENSION_ID);
            for (IConfigurationElement ext : extElements) {
                DataSourceHandlerDescriptor descriptor = new DataSourceHandlerDescriptor(ext);
                dataSourceHandlers.add(descriptor);
            }
        }

        // Load auth models
        {
            IConfigurationElement[] extElements = registry.getConfigurationElementsFor(DataSourceAuthModelDescriptor.EXTENSION_ID);
            for (IConfigurationElement ext : extElements) {
                DataSourceAuthModelDescriptor descriptor = new DataSourceAuthModelDescriptor(ext);
                authModels.put(descriptor.getId(), descriptor);
            }
        }

        // Load DS configuration configuration storages
        {
            IConfigurationElement[] extElements = registry.getConfigurationElementsFor(DataSourceConfigurationStorageDescriptor.EXTENSION_ID);
            for (IConfigurationElement ext : extElements) {
                DataSourceConfigurationStorageDescriptor descriptor = new DataSourceConfigurationStorageDescriptor(ext);
                dataSourceConfigurationStorageDescriptors.add(descriptor);
            }
        }

        // Load initial drivers config
        readDriversConfig();
    }

    /**
     * Sorts extension elements so parents appear before their children.
     * Scans remaining elements, appends those with no parent or whose parent was processed,
     * removes appended items and repeats until all are processed.
     */
    @NotNull
    private List<IConfigurationElement> sortConfigurationElements(@NotNull IConfigurationElement[] extElements) {

        List<IConfigurationElement> sortedElements = new ArrayList<>();
        List<IConfigurationElement> remainingElements = new ArrayList<>(Arrays.asList(extElements));
        Set<String> processedIds = new HashSet<>();

        // Progress flag: if a full pass over `remaining` doesn't process any element,
        // then further passes are pointless (cycle or missing parents detected).
        boolean progress = true;
        while (!remainingElements.isEmpty() && progress) {
            progress = false;
            Iterator<IConfigurationElement> it = remainingElements.iterator();
            while (it.hasNext()) {
                IConfigurationElement element = it.next();
                String parentId = element.getAttribute(RegistryConstants.ATTR_PARENT);
                String id = element.getAttribute(RegistryConstants.ATTR_ID);

                // If element has no parent (root) or its parent was already processed,
                // it is safe to append it to the result now.
                if (CommonUtils.isEmpty(parentId) || processedIds.contains(parentId)) {
                    sortedElements.add(element);
                    processedIds.add(id);
                    it.remove();
                    progress = true;
                }
            }
        }
        // If there are still remaining elements, then we have a cycle or broken dependencies
        if (!remainingElements.isEmpty()) {
            log.error("Cyclic or broken dependencies detected among datasource providers: " +
                remainingElements.stream()
                    .map(e -> e.getAttribute(RegistryConstants.ATTR_ID))
                    .collect(Collectors.joining(", ")));
        }
        if (sortedElements.size() != extElements.length) {
            log.error("Sorted elements size doesn't match the original one");
        }

        return sortedElements;
    }

    public void readDriversConfig() {
        String providedDriversConfig = System.getProperty("chromite.drivers.configuration-file");
        if (!CommonUtils.isEmpty(providedDriversConfig)) {
            Path configFile = Path.of(providedDriversConfig);
            if (Files.exists(configFile)) {
                log.debug("Loading provided drivers configuration from '" + configFile.toAbsolutePath() + "'");
                loadDrivers(providedDriversConfig, true);
            } else {
                log.debug("Provided drivers configuration file '" + configFile.toAbsolutePath() + "' doesn't exist");
            }
        }

        // Load user drivers
        driversReadError = loadDrivers(DriverDescriptorSerializerLegacy.DRIVERS_FILE_NAME, false);

        // Resolve all driver replacements
        {
            List<DBPDriver> allDrivers = new ArrayList<>();
            for (DataSourceProviderDescriptor provider : dataSourceProviders) {
                allDrivers.addAll(provider.getDrivers());
            }
            resolveDriverReplacements(allDrivers);
        }

        // Set provider properties to drivers
        dataSourceProviders.forEach(DataSourceProviderDescriptor::setDriverProviderProperties);

        // The copies need the replacements and the provider properties of the drivers they were made from
        for (DataSourceProviderDescriptor provider : dataSourceProviders) {
            for (DBPDriver driver : provider.getDrivers()) {
                if (driver instanceof DriverDescriptor descriptor) {
                    descriptor.restoreFromSource();
                }
            }
        }

        int driverCount = 0;
        int customDriverCount = 0;
        for (DataSourceProviderDescriptor pd : dataSourceProviders) {
            for (DBPDriver dd : pd.getDrivers()) {
                if (!dd.isDisabled() && dd.getReplacedBy() == null) {
                    driverCount++;
                    if (dd.isCustom()) {
                        customDriverCount++;
                    }
                }
            }
        }
        log.debug("Total database drivers: " + driverCount + " (" + (driverCount - customDriverCount) + ")");
    }

    private record DriverId(@NotNull String providerId, @NotNull String driverId) {
    }

    private static void resolveDriverReplacements(@NotNull List<DBPDriver> allDrivers) {
        Map<DriverId, List<DriverDescriptor>> replacersByTarget = new HashMap<>();
        for (DBPDriver driver : allDrivers) {
            if (!(driver instanceof DriverDescriptor replacer)) {
                continue;
            }
            var replacements = replacer.getDriverReplacementsInfo();
            if (replacements.isEmpty()) {
                continue;
            }
            Set<DriverId> seenTargets = new HashSet<>();
            for (var replacement : replacements) {
                DriverId targetId = new DriverId(replacement.getFirst(), replacement.getSecond());
                if (seenTargets.add(targetId)) {
                    replacersByTarget.computeIfAbsent(targetId, id -> new ArrayList<>()).add(replacer);
                }
            }
        }
        for (DBPDriver driver : allDrivers) {
            if (driver instanceof DriverDescriptor target) {
                List<DriverDescriptor> replacers = replacersByTarget.get(
                    new DriverId(target.getProviderDescriptor().getId(), target.getId())
                );
                if (replacers != null) {
                    // As before, the last eligible replacer in driver order takes precedence.
                    for (DriverDescriptor replacer : replacers) {
                        if (replacer != target) {
                            target.setReplacedBy(replacer);
                        }
                    }
                }
            }
        }
    }

    public static void dispose() {
        if (instance != null) {
            instance.dispose0();
            instance = null;
        }
    }

    private void dispose0() {
        synchronized (registryListeners) {
            if (!registryListeners.isEmpty()) {
                log.warn("Some datasource registry listeners are still registered: " + registryListeners);
            }
            registryListeners.clear();
        }
        for (DataSourceProviderDescriptor providerDescriptor : this.dataSourceProviders) {
            providerDescriptor.dispose();
        }
        this.dataSourceProviders.clear();
        this.dataSourceTypes.clear();
        this.resourceContributions.clear();
        this.dataSourceConfigurationStorageDescriptors.clear();
    }

    @Override
    @Nullable
    public DataSourceProviderDescriptor getDataSourceProvider(@NotNull String id) {
        return dataSourceProvidersMap.get(id);
    }

    @Nullable
    @Override
    public DBPDataSourceProviderDescriptor makeFakeProvider(@NotNull String providerID) {
        DataSourceProviderDescriptor provider = new DataSourceProviderDescriptor(this, providerID);
        dataSourceProviders.add(provider);
        dataSourceProvidersMap.put(providerID, provider);
        return provider;
    }

    @NotNull
    public List<DataSourceProviderDescriptor> getDataSourceProviders() {
        return dataSourceProviders;
    }

    public void refreshProvidedDrivers() {
        dataSourceProviders.forEach(DataSourceProviderDescriptor::refreshProvidedDrivers);
    }

    @Override
    public @NotNull List<DataSourceTypeDescriptor> getDataSourceTypes() {
        for (DataSourceProviderDescriptor provider : dataSourceProviders) {
            provider.getDrivers().forEach(DBPDriver::getDataSourceType);
        }
        return dataSourceTypes.values().stream()
            .filter(type -> !type.getEnabledDrivers().isEmpty())
            .toList();
    }

    @Override
    public @Nullable DataSourceTypeDescriptor getDataSourceType(@NotNull String id) {
        return dataSourceTypes.get(id);
    }

    @NotNull
    public DataSourceTypeDescriptor resolveDataSourceType(@Nullable String typeId, @NotNull DBPDriver driver) {
        String resolvedId;
        if (driver.isCustom()) {
            resolvedId = DBPDataSourceType.CUSTOM_ID;
        } else {
            if (CommonUtils.isEmpty(typeId)) {
                log.debug("Cannot determine datasource type for driver " + driver.getFullId() + "'");
                resolvedId = driver.getProviderId() + ":" + driver.getId();
            } else {
                resolvedId = typeId;
            }
        }
        DataSourceTypeDescriptor type = dataSourceTypes.get(resolvedId);
        if (type == null) {
            // Shouldn't be here. But it happens in unit tests.
            log.trace("Create new datasource type '" + resolvedId + "'");
            type = new DataSourceTypeDescriptor(resolvedId, driver);
            dataSourceTypes.put(resolvedId, type);
        }
        type.addDriver(driver);
        return type;
    }

    void removeDriver(@NotNull DBPDriver driver) {
        dataSourceTypes.values().forEach(type -> type.removeDriver(driver));
    }

    @NotNull
    public List<DBPDataSourceProviderDescriptor> getEnabledDataSourceProviders() {
        //IActivityManager activityManager = PlatformUI.getWorkbench().getActivitySupport().getActivityManager();
        List<DBPDataSourceProviderDescriptor> enabled = new ArrayList<>(dataSourceProviders);
/*
        enabled.removeIf(p ->
            !activityManager.getIdentifier(p.getFullIdentifier()).isEnabled()
        );
*/
        return enabled;
    }

    @Nullable
    @Override
    public DBPDriver findDriver(@NotNull CompositeObjectId ref) {
        DataSourceProviderDescriptor dsProvider = getDataSourceProvider(ref.primaryId());
        if (dsProvider != null) {
            return dsProvider.getDriver(ref.secondaryId());
        }
        return null;
    }

    @Nullable
    public DBPDriver findDriver(@NotNull String driverIdOrName) {
        DBPDriver driver = null;
        if (driverIdOrName.contains(":")) {
            String[] driverPath = driverIdOrName.split(":");
            if (driverPath.length == 2) {
                DataSourceProviderDescriptor dsProvider = getDataSourceProvider(driverPath[0]);
                if (dsProvider != null) {
                    driver = dsProvider.getDriver(driverPath[1]);
                }
            }
        }
        if (driver == null) {
            // Try to find by ID
            for (DataSourceProviderDescriptor pd : dataSourceProviders) {
                driver = pd.getDriver(driverIdOrName);
                if (driver != null) {
                    break;
                }
            }
        }
        if (driver == null) {
            // Try to find by name
            for (DataSourceProviderDescriptor pd : dataSourceProviders) {
                for (DBPDriver d : pd.getDrivers()) {
                    if (d.getName().equalsIgnoreCase(driverIdOrName)) {
                        driver = d;
                    }
                }
            }
        }
        // Find replacement
        if (driver != null) {
            while (driver.getReplacedBy() != null) {
                driver = driver.getReplacedBy();
            }
        }

        return driver;
    }

    @Nullable
    @Override
    public DBPDriverSubstitutionDescriptor getDriverSubstitution(@NotNull String id) {
        return driverSubstitutions.get(id);
    }

    @NotNull
    @Override
    public DBPDriverSubstitutionDescriptor[] getAllDriverSubstitutions() {
        return driverSubstitutions.values().toArray(DBPDriverSubstitutionDescriptor[]::new);
    }

    //////////////////////////////////////////////
    // Editor contributions

    @NotNull
    @Override
    public DBPEditorContribution[] getContributedEditors(@NotNull String category, @NotNull DBPDataSourceContainer dataSource) {
        List<EditorContributionDescriptor> ec = contributionCategoryMap.get(category);
        if (ec == null) {
            return new DBPEditorContribution[0];
        }
        List<EditorContributionDescriptor> ecCopy = new ArrayList<>();
        boolean hasExactDataSourceContribution = false;
        for (EditorContributionDescriptor editor : ec) {
            if (editor.supportsDataSource(dataSource)) {
                ecCopy.add(editor);
                if (editor.supportsExactDataSource(dataSource)) {
                    hasExactDataSourceContribution = true;
                }
            }
        }
        if (hasExactDataSourceContribution) {
            ecCopy.removeIf(editor -> editor.supportsInheritedDataSource(dataSource));
        }
        return ecCopy.toArray(new DBPEditorContribution[0]);
    }

    @NotNull
    @Override
    public DBPPreferenceStore getGlobalDataSourcePreferenceStore() {
        return globalDataSourcePreferenceStore;
    }

    //////////////////////////////////////////////
    // Persistence

    /**
     * Adds the drivers up to the damaged place if the file is damaged.
     *
     * @return why the file was not read or not read to its end
     */
    @Nullable
    private Throwable loadDrivers(@NotNull String configFileName, boolean provided) {
        try {
            String driversConfig;
            if (provided) {
                driversConfig = Files.readString(Path.of(configFileName), StandardCharsets.UTF_8);
            } else {
                driversConfig = DBWorkbench.getPlatform().getConfigurationController().loadConfigurationFile(configFileName);
            }

            if (CommonUtils.isEmpty(driversConfig)) {
                return null;
            }

            try (StringReader is = new StringReader(driversConfig)) {
                new SAXReader(is).parse(
                    new DriverDescriptorSerializerLegacy.DriversParser(provided));
            } catch (XMLException ex) {
                log.warn("Drivers config parse error", ex);
                return new DBException("Error parsing configuration file '" + configFileName + "'", ex);
            }
            return null;
        } catch (Exception ex) {
            log.warn("Error loading drivers from " + configFileName, ex);
            return ex;
        }
    }

    boolean isDriversUnread() {
        return driversReadError != null;
    }

    public boolean isConnectionTypesUnread() {
        return typesReadError != null;
    }

    public void saveDrivers() throws DBException {
        saveDrivers(DBWorkbench.getPlatform().getConfigurationController());
    }

    public void saveDrivers(@NotNull DBConfigurationController configurationController) throws DBException {
        saveDriversConfigFile(configurationController);
    }

    public void saveDriversConfigFile(@NotNull DBConfigurationController configurationController) throws DBException {
        Throwable readError = driversReadError;
        if (readError != null) {
            throw new DBException(RegistryMessages.drivers_not_saved_unread, readError);
        }
        try {
            ByteArrayOutputStream baos = new ByteArrayOutputStream();
            new DriverDescriptorSerializerLegacy().serializeDrivers(baos, this.dataSourceProviders);
            configurationController.saveConfigurationFile(
                DriverDescriptorSerializerLegacy.DRIVERS_FILE_NAME,
                baos.toString(StandardCharsets.UTF_8)
            );
        } catch (IOException e) {
            throw new DBException("Error serializing drivers configuration file", e);
        }
    }

    /**
     * Resolve all jar files in all enabled drivers.
     */
    public void linkDriverFiles(@NotNull Path targetFileLocation) throws DBException {
        boolean didResolve = false;
        for (DataSourceProviderDescriptor dspd : this.dataSourceProviders) {
            for (DBPDriver driver : dspd.getDrivers()) {
                if (driver.isDisabled() || driver.getReplacedBy() != null) {
                    continue;
                }
                for (DBPDriverLoader driverLoader : driver.getAllDriverLoaders()) {
                    if (driverLoader.resolveDriverFiles(targetFileLocation)) {
                        didResolve = true;
                    }
                }
            }
        }
        if (didResolve) {
            saveDrivers();
        }
    }

    private void reloadConnectionTypes() {
        synchronized (connectionTypesReloadLock) {
            Map<String, DBPConnectionType> reloadedConnectionTypes = getSystemConnectionTypes();
            typesReadError = loadConnectionTypes(reloadedConnectionTypes);
            DBPCompanyPolicy.getCurrent().addTypes(reloadedConnectionTypes);
            synchronized (connectionTypes) {
                if (typesReadError == null || connectionTypes.isEmpty()) {
                    connectionTypes.clear();
                    connectionTypes.putAll(reloadedConnectionTypes);
                }
            }
        }
    }

    @NotNull
    private static Map<String, DBPConnectionType> getSystemConnectionTypes() {
        Map<String, DBPConnectionType> systemConnectionTypes = new LinkedHashMap<>();
        for (DBPConnectionType connectionType : DBPConnectionType.SYSTEM_TYPES) {
            systemConnectionTypes.put(connectionType.getId(), connectionType);
        }
        return systemConnectionTypes;
    }

    /**
     * @param target gets the types up to the damaged place if the file is damaged
     * @return why the file was not read or not read to its end
     */
    @Nullable
    private Throwable loadConnectionTypes(@NotNull Map<String, DBPConnectionType> target) {
        try {
            String ctConfig = DBWorkbench.getPlatform().getConfigurationController().loadConfigurationFile(RegistryConstants.CONNECTION_TYPES_FILE_NAME);
            if (!CommonUtils.isEmpty(ctConfig)) {
                try (Reader is = new StringReader(ctConfig)) {
                    new SAXReader(is).parse(new ConnectionTypeParser(target));
                } catch (XMLException ex) {
                    log.warn("Can't load connection types config from " + RegistryConstants.CONNECTION_TYPES_FILE_NAME, ex);
                    return new DBException("Error parsing configuration file '" + RegistryConstants.CONNECTION_TYPES_FILE_NAME + "'", ex);
                }
            }
            return null;
        } catch (Exception ex) {
            log.warn("Error parsing connection types", ex);
            return ex;
        }
    }

    /**
     * The connection types a configuration file gives, with the built-in ones it does not have.
     */
    @NotNull
    static Map<String, DBPConnectionType> readConnectionTypes(@NotNull String config) throws XMLException, IOException {
        Map<String, DBPConnectionType> types = getSystemConnectionTypes();
        if (!CommonUtils.isEmpty(config)) {
            try (Reader reader = new StringReader(config)) {
                new SAXReader(reader).parse(new ConnectionTypeParser(types));
            }
        }
        return types;
    }

    //////////////////////////////////////////////
    // Connection types

    public Collection<DBPConnectionType> getConnectionTypes() {
        synchronized (connectionTypes) {
            return List.copyOf(connectionTypes.values());
        }
    }

    @Nullable
    public DBPConnectionType getConnectionType(@NotNull String id, @Nullable DBPConnectionType defaultType) {
        synchronized (connectionTypes) {
            DBPConnectionType connectionType = connectionTypes.get(id);
            return connectionType == null ? defaultType : connectionType;
        }
    }

    public void addConnectionType(@NotNull DBPConnectionType connectionType) {
        synchronized (connectionTypesReloadLock) {
            synchronized (connectionTypes) {
                if (this.connectionTypes.containsKey(connectionType.getId())) {
                    log.warn("Duplicate connection type id: " + connectionType.getId());
                    return;
                }
                this.connectionTypes.put(connectionType.getId(), connectionType);
            }
        }
    }

    public void removeConnectionType(@NotNull DBPConnectionType connectionType) {
        synchronized (connectionTypesReloadLock) {
            synchronized (connectionTypes) {
                if (!this.connectionTypes.containsKey(connectionType.getId())) {
                    log.warn("Connection type doesn't exist: " + connectionType.getId());
                    return;
                }
                this.connectionTypes.remove(connectionType.getId());
            }
        }
    }

    @Override
    public void saveConnectionTypes() {
        Throwable readError = typesReadError;
        if (readError != null) {
            typesSaveError.failed(RegistryMessages.connection_types_title, RegistryMessages.connection_types_not_saved_unread, readError);
            return;
        }
        try {
            List<DBPConnectionType> connectionTypesSnapshot;
            synchronized (connectionTypes) {
                connectionTypesSnapshot = DBPCompanyPolicy.getCurrent().getUserTypes(connectionTypes.values());
            }
            ByteArrayOutputStream baos = new ByteArrayOutputStream();
            XMLBuilder xml = new XMLBuilder(baos, GeneralUtils.UTF8_ENCODING);
            xml.setBeautify(true);
            try (var ignored = xml.startElement(RegistryConstants.TAG_TYPES)) {
                for (DBPConnectionType connectionType : connectionTypesSnapshot) {
                    try (var ignored2 = xml.startElement(RegistryConstants.TAG_TYPE)) {
                        xml.addAttribute(RegistryConstants.ATTR_ID, connectionType.getId());
                        xml.addAttribute(RegistryConstants.ATTR_NAME, CommonUtils.toString(
                            DBPConnectionType.toStoredText(connectionType.getId(), false, connectionType.getName())));
                        xml.addAttribute(RegistryConstants.ATTR_COLOR, connectionType.getColorLight());
                        xml.addAttribute(RegistryConstants.ATTR_COLOR_DARK, connectionType.getColorDark());
                        xml.addAttribute(RegistryConstants.ATTR_DESCRIPTION, CommonUtils.toString(
                            DBPConnectionType.toStoredText(connectionType.getId(), true, connectionType.getDescription())));
                        xml.addAttribute(RegistryConstants.ATTR_AUTOCOMMIT, connectionType.isAutocommit());
                        xml.addAttribute(RegistryConstants.ATTR_CONFIRM_EXECUTE, connectionType.isConfirmExecute());
                        xml.addAttribute(RegistryConstants.ATTR_CONFIRM_DATA_CHANGE, connectionType.isConfirmDataChange());
                        xml.addAttribute(RegistryConstants.ATTR_SMART_COMMIT, connectionType.isSmartCommit());
                        xml.addAttribute(RegistryConstants.ATTR_SMART_COMMIT_RECOVER, connectionType.isSmartCommitRecover());
                        xml.addAttribute(RegistryConstants.ATTR_AUTO_CLOSE_TRANSACTIONS, connectionType.isAutoCloseTransactions());
                        xml.addAttribute(RegistryConstants.ATTR_CLOSE_TRANSACTIONS_PERIOD, connectionType.getCloseIdleTransactionPeriod());
                        xml.addAttribute(RegistryConstants.ATTR_AUTO_END_READ_ONLY_TRANSACTIONS, connectionType.isAutoEndReadOnlyTransactions());
                        xml.addAttribute(RegistryConstants.ATTR_TYPE_NAME_BEFORE_WRITES, connectionType.isTypeNameBeforeWrites());
                        if (connectionType.getWriteHours() != null) {
                            xml.addAttribute(RegistryConstants.ATTR_WRITE_HOURS, connectionType.getWriteHours().toString());
                        }
                        xml.addAttribute(RegistryConstants.ATTR_NEW_CONNECTIONS_READ_ONLY, connectionType.isNewConnectionsReadOnly());
                        xml.addAttribute(RegistryConstants.ATTR_ALERT_BLOCKED_SESSIONS, connectionType.isAlertBlockedSessions());
                        xml.addAttribute(RegistryConstants.ATTR_BLOCKED_SESSIONS_SECONDS, connectionType.getBlockedSessionsSeconds());
                        xml.addAttribute(RegistryConstants.ATTR_ALERT_LONG_TRANSACTIONS, connectionType.isAlertLongTransactions());
                        xml.addAttribute(RegistryConstants.ATTR_LONG_TRANSACTIONS_MINUTES, connectionType.getLongTransactionsMinutes());
                        xml.addAttribute(RegistryConstants.ATTR_ALERT_SESSION_LIMIT, connectionType.isAlertSessionLimit());
                        xml.addAttribute(RegistryConstants.ATTR_SESSION_LIMIT_PERCENT, connectionType.getSessionLimitPercent());
                        xml.addAttribute(RegistryConstants.ATTR_ALERT_DISK_SPACE, connectionType.isAlertDiskSpace());
                        xml.addAttribute(RegistryConstants.ATTR_DISK_SPACE_PERCENT, connectionType.getDiskSpacePercent());
                        xml.addAttribute(RegistryConstants.ATTR_AUTO_CLOSE_CONNECTIONS, connectionType.isAutoCloseConnections());
                        xml.addAttribute(RegistryConstants.ATTR_CLOSE_CONNECTIONS_PERIOD, connectionType.getCloseIdleConnectionPeriod());
                        List<DBPDataSourcePermission> modifyPermission = connectionType.getModifyPermission();
                        if (!CommonUtils.isEmpty(modifyPermission)) {
                            xml.addAttribute(
                                "modifyPermission",
                                modifyPermission.stream().map(DBPDataSourcePermission::name).collect(Collectors.joining(","))
                            );
                        }
                    }
                }
            }
            xml.flush();

            DBWorkbench.getPlatform().getConfigurationController().saveConfigurationFile(
                RegistryConstants.CONNECTION_TYPES_FILE_NAME,
                baos.toString(StandardCharsets.UTF_8));
            typesSaveError.saved();
        } catch (Exception ex) {
            typesSaveError.failed(RegistryMessages.connection_types_title, RegistryMessages.connection_types_not_saved, ex);
        }
    }

    //////////////////////////////////////////////
    // Configuration storages

    @Nullable
    @Override
    public DBPDataSourceOriginProvider getDataSourceOriginProvider(@NotNull String id) {
        DataSourceOriginProviderDescriptor descriptor = dataSourceOrigins.get(id);
        if (descriptor == null) {
            return null;
        }
        try {
            return descriptor.getProvider();
        } catch (Exception e) {
            log.error(e);
            return null;
        }
    }

    //////////////////////////////////////////////
    // Handlers

    @NotNull
    public List<DataSourceHandlerDescriptor> getDataSourceHandlers() {
        return dataSourceHandlers;
    }

    //////////////////////////////////////////////
    // Auth models

    @Nullable
    public DataSourceAuthModelDescriptor getAuthModel(@NotNull String id) {
        return authModels.get(id);
    }

    @NotNull
    public List<DataSourceAuthModelDescriptor> getAllAuthModels() {
        return new ArrayList<>(authModels.values());
    }

    @NotNull
    @Override
    public List<? extends DBPAuthModelDescriptor> getApplicableAuthModels(@NotNull DBPDriver driver) {
        List<DataSourceAuthModelDescriptor> models = new ArrayList<>();
        List<String> replaced = new ArrayList<>();
        boolean desktopNotDistributed = !DBWorkbench.getPlatform().getApplication().isHeadlessMode() && !DBWorkbench.isDistributed();
        for (DataSourceAuthModelDescriptor amd : authModels.values()) {
            if (desktopNotDistributed && amd.requiresServerApplication()) {
                continue;
            }
            if (amd.appliesTo(driver)) {
                models.add(amd);
                replaced.addAll(amd.getReplaces(driver));
            }
        }
        if (!replaced.isEmpty()) {
            models.removeIf(
                dataSourceAuthModelDescriptor -> replaced.contains(dataSourceAuthModelDescriptor.getId()));
        }
        return models;
    }

    //////////////////////////////////////////////
    // Driver resources

    /**
     * Searches for resource within external resources provided by plugins
     *
     * @param resourcePath path
     * @return URL or null if specified resource not found
     */
    @Nullable
    public URL findResourceURL(@NotNull String resourcePath) {
        ExternalResourceDescriptor descriptor = resourceContributions.get(resourcePath);
        return descriptor == null ? null : descriptor.getURL();
    }

    public void addDataSourceRegistryListener(@NotNull DBPRegistryListener listener) {
        synchronized (registryListeners) {
            registryListeners.add(listener);
        }
    }

    public void removeDataSourceRegistryListener(@NotNull DBPRegistryListener listener) {
        synchronized (registryListeners) {
            registryListeners.remove(listener);
        }
    }

    void fireRegistryChange(@NotNull DataSourceRegistry<?> registry, boolean load) {
        forEachRegistryListener(l -> {
            if (load) {
                l.handleRegistryLoad(registry);
            } else {
                l.handleRegistryUnload(registry);
            }
        });
    }

    void fireRegistryReload() {
        forEachRegistryListener(DBPRegistryListener::handleRegistryReload);
    }

    private void forEachRegistryListener(@NotNull Consumer<DBPRegistryListener> consumer) {
        List<DBPRegistryListener> lCopy;
        synchronized (registryListeners) {
            lCopy = new ArrayList<>(registryListeners);
        }
        for (DBPRegistryListener listener : lCopy) {
            consumer.accept(listener);
        }
    }

    static class ConnectionTypeParser implements SAXListener {
        private final Map<String, DBPConnectionType> connectionTypes;

        ConnectionTypeParser(@NotNull Map<String, DBPConnectionType> connectionTypes) {
            this.connectionTypes = connectionTypes;
        }

        @Override
        public void saxStartElement(
            @NotNull SAXReader reader,
            @Nullable String namespaceURI,
            @NotNull String localName,
            @NotNull Attributes attributes
        ) {
            if (localName.equals(RegistryConstants.TAG_TYPE)) {
                String typeId = attributes.getValue(RegistryConstants.ATTR_ID);
                DBPConnectionType origType = null;
                for (DBPConnectionType ct : DBPConnectionType.SYSTEM_TYPES) {
                    if (ct.getId().equals(typeId)) {
                        origType = ct;
                        break;
                    }
                }
                String colorLight = attributes.getValue(RegistryConstants.ATTR_COLOR);
                String colorDark = attributes.getValue(RegistryConstants.ATTR_COLOR_DARK);

                boolean colorConstantUsed = origType != null && CommonUtils.equalObjects(origType.getColorConstant(), colorLight);
                DBPConnectionType connectionType = new DBPConnectionType(
                    typeId,
                    DBPConnectionType.fromStoredText(typeId, false, attributes.getValue(RegistryConstants.ATTR_NAME)),
                    colorConstantUsed ? origType.getColorLight() : colorLight,
                    colorConstantUsed ? origType.getColorDark() : colorDark,
                    DBPConnectionType.fromStoredText(typeId, true, attributes.getValue(RegistryConstants.ATTR_DESCRIPTION)),
                    CommonUtils.getBoolean(attributes.getValue(RegistryConstants.ATTR_AUTOCOMMIT), origType != null && origType.isAutocommit()),
                    CommonUtils.getBoolean(attributes.getValue(RegistryConstants.ATTR_CONFIRM_EXECUTE), origType != null && origType.isConfirmExecute()),
                    CommonUtils.getBoolean(attributes.getValue(RegistryConstants.ATTR_CONFIRM_DATA_CHANGE), origType != null && origType.isConfirmDataChange()),
                    CommonUtils.getBoolean(
                        attributes.getValue(RegistryConstants.ATTR_SMART_COMMIT),
                        origType != null && origType.isSmartCommit()),
                    CommonUtils.getBoolean(
                        attributes.getValue(RegistryConstants.ATTR_SMART_COMMIT_RECOVER),
                        origType != null && origType.isSmartCommitRecover()),
                    CommonUtils.getBoolean(
                        attributes.getValue(RegistryConstants.ATTR_AUTO_CLOSE_TRANSACTIONS),
                        origType != null && origType.isAutoCloseTransactions()),
                    CommonUtils.toInt(
                        attributes.getValue(RegistryConstants.ATTR_CLOSE_TRANSACTIONS_PERIOD),
                        origType != null ? origType.getCloseIdleTransactionPeriod() : DBPConnectionType.DEFAULT_TYPE.getCloseIdleTransactionPeriod()),
                    CommonUtils.getBoolean(
                        attributes.getValue(RegistryConstants.ATTR_AUTO_CLOSE_CONNECTIONS),
                        origType != null && origType.isAutoCloseConnections()),
                    CommonUtils.toInt(
                        attributes.getValue(RegistryConstants.ATTR_CLOSE_CONNECTIONS_PERIOD),
                        origType != null ? origType.getCloseIdleConnectionPeriod() : DBPConnectionType.DEFAULT_TYPE.getCloseIdleConnectionPeriod())
                    );
                connectionType.setPredefined(origType != null);
                connectionType.setAutoEndReadOnlyTransactions(
                    CommonUtils.getBoolean(attributes.getValue(RegistryConstants.ATTR_AUTO_END_READ_ONLY_TRANSACTIONS), false));
                connectionType.setTypeNameBeforeWrites(
                    CommonUtils.getBoolean(attributes.getValue(RegistryConstants.ATTR_TYPE_NAME_BEFORE_WRITES), false));
                connectionType.setWriteHours(DBPWriteHours.parse(attributes.getValue(RegistryConstants.ATTR_WRITE_HOURS)));
                connectionType.setNewConnectionsReadOnly(
                    CommonUtils.getBoolean(attributes.getValue(RegistryConstants.ATTR_NEW_CONNECTIONS_READ_ONLY), false));
                connectionType.setAlertBlockedSessions(
                    CommonUtils.getBoolean(attributes.getValue(RegistryConstants.ATTR_ALERT_BLOCKED_SESSIONS), false));
                connectionType.setBlockedSessionsSeconds(CommonUtils.toInt(
                    attributes.getValue(RegistryConstants.ATTR_BLOCKED_SESSIONS_SECONDS), DBPConnectionType.DEFAULT_BLOCKED_SESSIONS_SECONDS));
                connectionType.setAlertLongTransactions(
                    CommonUtils.getBoolean(attributes.getValue(RegistryConstants.ATTR_ALERT_LONG_TRANSACTIONS), false));
                connectionType.setLongTransactionsMinutes(CommonUtils.toInt(
                    attributes.getValue(RegistryConstants.ATTR_LONG_TRANSACTIONS_MINUTES), DBPConnectionType.DEFAULT_LONG_TRANSACTIONS_MINUTES));
                connectionType.setAlertSessionLimit(
                    CommonUtils.getBoolean(attributes.getValue(RegistryConstants.ATTR_ALERT_SESSION_LIMIT), false));
                connectionType.setSessionLimitPercent(CommonUtils.toInt(
                    attributes.getValue(RegistryConstants.ATTR_SESSION_LIMIT_PERCENT), DBPConnectionType.DEFAULT_SESSION_LIMIT_PERCENT));
                connectionType.setAlertDiskSpace(
                    CommonUtils.getBoolean(attributes.getValue(RegistryConstants.ATTR_ALERT_DISK_SPACE), false));
                connectionType.setDiskSpacePercent(CommonUtils.toInt(
                    attributes.getValue(RegistryConstants.ATTR_DISK_SPACE_PERCENT), DBPConnectionType.DEFAULT_DISK_SPACE_PERCENT));
                String modifyPermissionList = attributes.getValue("modifyPermission");
                if (!CommonUtils.isEmpty(modifyPermissionList)) {
                    List<DBPDataSourcePermission> permList = new ArrayList<>();
                    for (String permItem : modifyPermissionList.split(",")) {
                        permList.add(CommonUtils.valueOf(DBPDataSourcePermission.class, permItem, DBPDataSourcePermission.PERMISSION_EDIT_DATA));
                    }
                    connectionType.setModifyPermissions(permList);
                }
                connectionTypes.put(connectionType.getId(), connectionType);
            }
        }

        @Override
        public void saxText(@NotNull SAXReader reader, @NotNull String data) {
        }

        @Override
        public void saxEndElement(@NotNull SAXReader reader, @Nullable String namespaceURI, @NotNull String localName) {
        }
    }

}
