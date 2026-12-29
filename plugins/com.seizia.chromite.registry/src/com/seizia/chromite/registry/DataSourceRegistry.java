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

import org.eclipse.core.runtime.IProgressMonitor;
import org.eclipse.core.runtime.IStatus;
import org.eclipse.core.runtime.NullProgressMonitor;
import org.eclipse.core.runtime.Status;
import org.eclipse.core.runtime.jobs.Job;
import org.eclipse.osgi.util.NLS;
import org.jkiss.code.NotNull;
import org.jkiss.code.Nullable;
import org.jkiss.dbeaver.DBException;
import com.seizia.chromite.Log;
import com.seizia.chromite.model.*;
import com.seizia.chromite.model.access.DBAAuthProfile;
import com.seizia.chromite.model.access.DBACredentialsProvider;
import com.seizia.chromite.model.app.DBPDataSourceRegistry;
import com.seizia.chromite.model.app.DBPDataSourceRegistryCache;
import com.seizia.chromite.model.app.DBPProject;
import com.seizia.chromite.model.app.DBPWorkspace;
import com.seizia.chromite.model.connection.DBPAuthModelDescriptor;
import com.seizia.chromite.model.connection.DBPConnectionConfiguration;
import com.seizia.chromite.model.connection.DBPDataSourceProviderRegistry;
import com.seizia.chromite.model.connection.DBPDriver;
import com.seizia.chromite.model.impl.app.BaseProjectImpl;
import com.seizia.chromite.model.net.DBWNetworkProfile;
import com.seizia.chromite.model.net.DBWNetworkProfileManager;
import com.seizia.chromite.model.preferences.DBPPreferenceStore;
import com.seizia.chromite.model.runtime.*;
import com.seizia.chromite.model.secret.DBSSecretController;
import com.seizia.chromite.model.struct.DBSObject;
import com.seizia.chromite.model.struct.DBSObjectFilter;
import com.seizia.chromite.model.virtual.DBVModel;
import com.seizia.chromite.registry.internal.RegistryMessages;
import com.seizia.chromite.runtime.DBServiceConnections;
import com.seizia.chromite.runtime.DBWorkbench;
import com.seizia.chromite.utils.DataSourceUtils;
import com.seizia.chromite.utils.RuntimeUtils;
import org.jkiss.utils.CommonUtils;

import java.io.IOException;
import java.nio.file.Path;
import java.util.*;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.Function;
import java.util.function.Predicate;
import java.util.stream.Collectors;

/**
 * Connection registry of a project.
 *
 * 변경 이력:
 * - 2026-11-07 옛 XML 연결 설정({@code .chromite-data-sources*.xml}) 읽기를 지움. 내부 이름 변경(#59)으로 찾는 이름이
 *   어떤 빌드도 쓰지 않는 이름이 됐다(docs/chromite/internal-rename.md "사용자 데이터 이전")
 * - 2026-12-26 회사 정책의 연결({@link CompanyPolicyConnections})과 그 연결만 있는 그룹 (작업 740, docs/chromite/company-policy.md)
 * - 2026-12-29 여러 연결을 한꺼번에 바꿀 때 끝에 한 번 저장({@link #saveTogether}): 저장마다 모든 연결과 비밀번호를 다시 써서 서버 500개를
 *   가져오는 데 10초가 넘었다 (작업 1173, docs/chromite/connection-transfer.md)
 * - 2026-12-29 읽지 못한 연결은 파일에 그대로 두고, 파일을 읽지 못했거나 그 파일이 밖에서 바뀌었으면 저장하지 않음: 다음 저장이 읽지 못한 연결과
 *   그 비밀번호를 지웠다 (작업 1203, docs/chromite/connection-files.md)
 * - 2026-12-29 연결 파일이 없는데 비밀번호가 저장되어 있으면 저장하기 전에 물음({@link #askAboutMissingFile}): 다음 저장이 비밀번호를 지웠다.
 *   기본 파일이 없다고 빈 파일을 만들지 않음 (작업 1217, docs/chromite/connection-files.md)
 * - 2026-12-29 실행 중에 밖에서 바뀐 연결 파일을 덮어쓰지 않고 다시 읽을지 물음({@link #reloadChangedFiles}): 전에는 읽지 못한 연결이 있는
 *   파일만 보았다. 새로 고침도 열린 연결이 달라지면 다시 읽지 않음 (작업 1218, docs/chromite/connection-files.md "밖에서 바뀐 파일")
 * - 2026-12-29 버릴 레지스트리에 먼저 읽을 때 예전 자격 증명 파일을 옮기지 않음({@link #isTrial}): 다른 파일을 읽지 못하면 옮긴 로그인을 아는 곳이
 *   없어 다음 저장이 지웠다 (작업 1218)
 */
public class DataSourceRegistry<T extends DataSourceDescriptor> implements DBPDataSourceRegistry,
    DataSourcePersistentRegistry, DBPDataSourceRegistryCache {
    private static final Log log = Log.getLog(DataSourceRegistry.class);

    private static final long DISCONNECT_ALL_TIMEOUT = 5000;
    // Long enough for the one who saved to take the error
    private static final long SAVE_ERROR_DELAY = 1000;
    private static final int MAX_NAMES = 10;

    private final DBPProject project;
    private final DataSourceConfigurationManager configurationManager;
    @NotNull
    private final DBPPreferenceStore preferenceStore;

    private final List<DBPDataSourceConfigurationStorage> storages = new ArrayList<>();
    private final Map<String, T> dataSources = new LinkedHashMap<>();
    private final List<DataSourceFolder> dataSourceFolders = new ArrayList<>();
    // Folders only the connections of the company policy are in: not the user's, so their file does not get them
    private Set<DBPDataSourceFolder> policyFolders = Set.of();
    private final List<DBSObjectFilter> savedFilters = new ArrayList<>();
    private final DBWNetworkProfileManager networkProfileManager;
    private final Map<String, DBAAuthProfile> authProfiles = new LinkedHashMap<>();

    private final List<DBPEventListener> dataSourceListeners = new ArrayList<>();
    private final List<DBPEvent> dataSourceEvents = new ArrayList<>();
    private final EventProcessJob eventsJob = new EventProcessJob();
    private volatile boolean saveInProgress = false;
    private final AtomicReference<CombinedSave> combinedSave = new AtomicReference<>();

    private final DBVModel.ModelChangeListener modelChangeListener = new DBVModel.ModelChangeListener();
    private volatile ConfigSaver configSaver;
    private DBACredentialsProvider authCredentialsProvider;
    protected Throwable lastError;

    // Why the connection files were not read: then the registry has less than they have and must not be saved
    private volatile Throwable readError;
    // The read error when the file is missing though passwords are saved for its connections
    private volatile ConnectionsNotSavedException missingFile;
    private volatile Set<String> savedPasswords = Set.of();
    private final AtomicBoolean missingFileAsked = new AtomicBoolean();
    private volatile boolean passwordsGivenUp;
    private volatile boolean saveRefused;
    // By storage ID, like in DataSourceParseResults
    private volatile Map<String, List<DamagedConnection>> damagedConnections = Map.of();
    private final ConnectionFileContents fileContents = new ConnectionFileContents(this);
    // The question about files changed outside: open now, and when the last one was answered
    private final AtomicBoolean changedFilesAsked = new AtomicBoolean();
    private volatile long changedFilesAnswered = System.nanoTime();
    // Only to see whether the files can be read: nothing may be changed for it, not even the stored logins
    private boolean trial;
    private final Set<String> shownDamagedIds = ConcurrentHashMap.newKeySet();
    private volatile Throwable saveError;
    private volatile boolean saveErrorShown;

    public DataSourceRegistry(@NotNull DBPProject project) {
        this(project, CompanyPolicyConnections.createManager(project), DBWorkbench.getPlatform().getPreferenceStore());
    }

    public DataSourceRegistry(
        @NotNull DBPProject project,
        @NotNull DataSourceConfigurationManager configurationManager,
        @NotNull DBPPreferenceStore preferenceStore
    ) {
        this.project = project;
        this.configurationManager = configurationManager;
        this.preferenceStore = preferenceStore;

        this.networkProfileManager = new ProjectNetworkProfileManager(project);
    }

    // Multi-user registry:
    // - doesn't register listeners
    // -
    protected boolean isMultiUser() {
        return DBWorkbench.getPlatform().getApplication().isMultiuser();
    }

    @Override
    public void dispose() {
        if (!isMultiUser()) {
            removeDataSourceListener(modelChangeListener);
            DataSourceProviderRegistry.getInstance().fireRegistryChange(this, false);
        }
        synchronized (dataSourceListeners) {
            if (!this.dataSourceListeners.isEmpty()) {
                log.warn("Some data source listeners are still registered: " +
                    dataSourceListeners.stream()
                        .map(l -> l.getClass().getName() + ":" + l).collect(Collectors.joining(",")));
            }
            this.dataSourceListeners.clear();
        }
        // Disconnect in 5 seconds or die
        closeConnections(DISCONNECT_ALL_TIMEOUT);
        // Do not save config on shutdown.
        // Some data source might be broken due to misconfiguration
        // and we don't want to lose their config just after restart
//        if (getProjectNode().isOpen()) {
//            flushConfig();
//        }
        // Dispose and clear all descriptors
        synchronized (dataSources) {
            for (DataSourceDescriptor dataSourceDescriptor : this.dataSources.values()) {
                dataSourceDescriptor.dispose();
            }
            this.dataSources.clear();
        }
    }

    private void closeConnections(long waitTime) {
        boolean hasConnections = false;
        synchronized (dataSources) {
            for (DataSourceDescriptor dataSource : dataSources.values()) {
                if (dataSource.isConnected()) {
                    hasConnections = true;
                    break;
                }
            }
        }
        if (!hasConnections) {
            return;
        }
        final DisconnectTask disconnectTask = new DisconnectTask();
        if (!RuntimeUtils.runTask(disconnectTask, "Disconnect from data sources", waitTime)) {
            log.warn("Some data source connections wasn't closed on shutdown in " + waitTime + "ms. Probably network timeout occurred.");
        }
    }

    @NotNull
    public DBPPreferenceStore getPreferenceStore() {
        return preferenceStore;
    }

    @NotNull
    DBPDataSourceConfigurationStorage getDefaultStorage() {
        synchronized (storages) {
            for (DBPDataSourceConfigurationStorage storage : storages) {
                if (storage.isDefault()) {
                    return storage;
                }
            }
            List<DBPDataSourceConfigurationStorage> storages = getConfigurationManager().getConfigurationStorages();
            for (DBPDataSourceConfigurationStorage storage : storages) {
                if (storage.isDefault()) {
                    this.storages.add(storage);
                    return storage;
                }
            }
            // Only other files are there. The first save makes the default one: an empty file could not be told from a damaged one
            DBPDataSourceConfigurationStorage defaultStorage = new DataSourceFileStorage(
                getProject().getMetadataFolder(false).resolve(MODERN_CONFIG_FILE_NAME), true);
            this.storages.add(defaultStorage);
            return defaultStorage;
        }
    }

    ////////////////////////////////////////////////////
    // Data sources

    @Nullable
    @Override
    public T getDataSource(@NotNull String id) {
        synchronized (dataSources) {
            return dataSources.get(id);
        }
    }

    @Nullable
    @Override
    public T getDataSource(@NotNull DBPDataSource dataSource) {
        synchronized (dataSources) {
            for (T dsd : dataSources.values()) {
                if (dsd.getDataSource() == dataSource) {
                    return dsd;
                }
            }
        }
        return null;
    }

    @Nullable
    @Override
    public T findDataSourceByName(String name) {
        synchronized (dataSources) {
            for (T dsd : dataSources.values()) {
                if (!dsd.isHidden() && Objects.equals(dsd.getName(), name)) {
                    return dsd;
                }
            }
        }
        return null;
    }

    @NotNull
    @Override
    public List<? extends DBPDataSourceContainer> getDataSourcesByProfile(@NotNull DBWNetworkProfile profile) {
        List<T> dsCopy;
        synchronized (dataSources) {
            dsCopy = CommonUtils.copyList(dataSources.values());
        }
        dsCopy.removeIf(ds ->
            !CommonUtils.equalObjects(ds.getConnectionConfiguration().getConfigProfileSource(), profile.getProfileSource()) ||
            !CommonUtils.equalObjects(ds.getConnectionConfiguration().getConfigProfileName(), profile.getProfileName()));
        return dsCopy;
    }

    public int getDataSourceCount() {
        return dataSources.size();
    }

    @NotNull
    @Override
    public List<T> getDataSources() {
        List<T> dsCopy;
        synchronized (dataSources) {
            dsCopy = CommonUtils.copyList(dataSources.values());
        }
        dsCopy.sort((o1, o2) -> CommonUtils.notNull(o1.getName(), o1.getId()).compareToIgnoreCase(
            CommonUtils.notNull(o2.getName(), o2.getId())));
        return dsCopy;
    }

    @NotNull
    @Override
    public DataSourceDescriptor createDataSource(@NotNull DBPDriver driver, @NotNull DBPConnectionConfiguration connConfig) {
        return new DataSourceDescriptor(this, DataSourceDescriptor.generateNewId(driver), driver, connConfig);
    }

    @NotNull
    @Override
    public DataSourceDescriptor createDataSource(
        @NotNull String id,
        @NotNull DBPDriver driver,
        @NotNull DBPConnectionConfiguration connConfig
    ) {
        return new DataSourceDescriptor(this, id, driver, connConfig);
    }

    @NotNull
    @Override
    public DataSourceDescriptor createDataSource(
        @NotNull DBPDataSourceConfigurationStorage dataSourceStorage,
        @NotNull DBPDataSourceOrigin origin,
        @NotNull String id,
        @NotNull DBPDriver driver,
        @NotNull DBPConnectionConfiguration configuration
    ) {
        return new DataSourceDescriptor(this, dataSourceStorage, origin, id, driver, configuration);
    }

    @NotNull
    @Override
    public DataSourceDescriptor createDataSource(@NotNull DBPDataSourceContainer source) {
        DataSourceDescriptor newDS = new DataSourceDescriptor((DataSourceDescriptor) source, this);
        newDS.setId(DataSourceDescriptor.generateNewId(source.getDriver()));
        return newDS;
    }

    @NotNull
    public DataSourceDescriptor createDataSource(
        @NotNull DBPDataSourceConfigurationStorage dbpDataSourceConfigurationStorage,
        @NotNull DBPDataSourceOrigin origin,
        @NotNull String id,
        @NotNull DBPDriver originalDriver,
        @NotNull DBPDriver substitutedDriver,
        @NotNull DBPConnectionConfiguration dbpConnectionConfiguration
    ) {
        return new DataSourceDescriptor(this, dbpDataSourceConfigurationStorage, origin, id, originalDriver,
            substitutedDriver, dbpConnectionConfiguration);
    }

    @NotNull
    @Override
    public List<DataSourceFolder> getAllFolders() {
        return dataSourceFolders;
    }

    @NotNull
    @Override
    public List<DataSourceFolder> getRootFolders() {
        List<DataSourceFolder> rootFolders = new ArrayList<>();
        for (DataSourceFolder folder : dataSourceFolders) {
            if (folder.getParent() == null) {
                rootFolders.add(folder);
            }
        }
        return rootFolders;
    }

    @NotNull
    @Override
    public DataSourceFolder addFolder(@Nullable DBPDataSourceFolder parent, @NotNull String name) {
        return createFolder(parent, name);
    }

    protected DataSourceFolder createFolder(DBPDataSourceFolder parent, String name) {
        DataSourceFolder folder = new DataSourceFolder(this, (DataSourceFolder) parent, name, null);
        dataSourceFolders.add(folder);
        return folder;
    }

    @Override
    public void removeFolder(@NotNull DBPDataSourceFolder folder, boolean dropContents) {
        final DataSourceFolder folderImpl = (DataSourceFolder) folder;
        final String folderPath = folder.getFolderPath();
        removeFolderContents(folderImpl, dropContents);
        persistDataFolderDelete(folderPath, dropContents);
    }

    private void removeFolderContents(@NotNull DataSourceFolder folder, boolean dropContents) {
        for (DataSourceFolder child : folder.getChildren()) {
            removeFolderContents(child, dropContents);
        }
        dataSourceFolders.remove(folder);

        final DBPDataSourceFolder parent = folder.getParent();
        if (parent != null) {
            folder.setParent(null);
        }
        for (DataSourceDescriptor ds : new ArrayList<>(dataSources.values())) {
            if (ds.getFolder() == folder) {
                if (dropContents) {
                    removeDataSource(ds);
                } else {
                    ds.setFolder(parent);
                }
            }
        }
    }

    @Override
    public void moveFolder(@NotNull String oldPath, @NotNull String newPath) throws DBException {
        DBPDataSourceFolder folder = getFolder(oldPath);
        var result = Path.of(newPath);
        var newName = result.getFileName().toString();
        var parent = result.getParent();
        var parentFolder = parent == null ? null : getFolder(parent.toString().replace("\\", "/"));
        if (folder == parentFolder) {
            throw new DBException("Cannot move folder inside itself");
        }
        folder.setParent(parentFolder);
        if (!CommonUtils.equalObjects(folder.getName(), newName)) {
            folder.setName(newName);
        }
    }

    private DataSourceFolder findRootFolder(String name) {
        for (DataSourceFolder root : getRootFolders()) {
            if (root.getName().equals(name)) {
                return root;
            }
        }
        return null;
    }

    @NotNull
    @Override
    public DBPDataSourceFolder getFolder(@NotNull String path) {
        return findFolderByPath(path, true, null);
    }

    DataSourceFolder findFolderByPath(String path, boolean create, DataSourceParseResults results) {
        DataSourceFolder parent = null;
        for (String name : path.split("/")) {
            DataSourceFolder folder = parent == null ? findRootFolder(name) : parent.getChild(name);
            if (folder == null) {
                if (!create) {
                    log.warn("Folder '" + path + "' not found");
                    break;
                } else {
                    folder = createFolder(parent, name);
                }
            }
            parent = folder;
            if (results != null) {
                results.updatedFolders.add(parent);
            }
        }
        return parent;
    }

    void addDataSourceFolder(DataSourceFolder folder) {
        if (dataSourceFolders.contains(folder)) {
            return;
        }
        dataSourceFolders.add(folder);
    }

    ////////////////////////////////////////////////////
    // Saved filters

    @Nullable
    @Override
    public DBSObjectFilter getSavedFilter(String name) {
        for (DBSObjectFilter filter : savedFilters) {
            if (CommonUtils.equalObjects(filter.getName(), name)) {
                return filter;
            }
        }
        return null;
    }

    @NotNull
    @Override
    public List<DBSObjectFilter> getSavedFilters() {
        return savedFilters;
    }

    @Override
    public void updateSavedFilter(@NotNull DBSObjectFilter filter) {
        DBSObjectFilter filterCopy = new DBSObjectFilter(filter);
        for (int i = 0; i < savedFilters.size(); i++) {
            if (CommonUtils.equalObjects(savedFilters.get(i).getName(), filter.getName())) {
                savedFilters.set(i, filterCopy);
                return;
            }
        }
        savedFilters.add(filterCopy);
    }

    @Override
    public void removeSavedFilter(@NotNull String filterName) {
        for (int i = 0; i < savedFilters.size(); ) {
            if (CommonUtils.equalObjects(savedFilters.get(i).getName(), filterName)) {
                savedFilters.remove(i);
            } else {
                i++;
            }
        }
    }

    void addSavedFilter(DBSObjectFilter filter) {
        savedFilters.add(filter);
    }

    ////////////////////////////////////////////////////
    // Config profiles

    @NotNull
    @Override
    public DBWNetworkProfileManager getNetworkProfiles() {
        return networkProfileManager;
    }

    ////////////////////////////////////////////////////
    // Auth profiles

    @Nullable
    @Override
    public DBAAuthProfile getAuthProfile(@NotNull String id) {
        synchronized (authProfiles) {
            return authProfiles.get(id);
        }
    }

    @NotNull
    @Override
    public List<DBAAuthProfile> getAllAuthProfiles() {
        synchronized (authProfiles) {
            return new ArrayList<>(authProfiles.values());
        }
    }

    @NotNull
    @Override
    public List<DBAAuthProfile> getApplicableAuthProfiles(@Nullable DBPDriver driver) {
        DBPDataSourceProviderRegistry dspRegistry = DBWorkbench.getPlatform().getDataSourceProviderRegistry();
        synchronized (authProfiles) {
            return authProfiles.values().stream().filter(p -> {
                DBPAuthModelDescriptor authModel = dspRegistry.getAuthModel(p.getAuthModelId());
                return authModel != null && authModel.isApplicableTo(driver);
            }).collect(Collectors.toList());
        }
    }

    @Override
    public void updateAuthProfile(@NotNull DBAAuthProfile profile) {
        synchronized (authProfiles) {
            authProfiles.put(profile.getProfileId(), profile);
        }
    }

    /**
     * Set new collection of profiles.
     *
     * @param profiles - profile collection
     */
    @Override
    public void setAuthProfiles(@NotNull Collection<DBAAuthProfile> profiles) {
        synchronized (authProfiles) {
            authProfiles.clear();
            authProfiles.putAll(profiles.stream()
                .collect(Collectors.toMap(DBAAuthProfile::getProfileId, Function.identity())));
        }
    }

    @Override
    public void removeAuthProfile(@NotNull DBAAuthProfile profile) {
        // Remove secrets
        if (getProject().isUseSecretStorage()) {
            try {
                DBSSecretController secretController = DBSSecretController.getProjectSecretController(getProject());
                secretController.setPrivateSecretValue(
                    profile.getSecretKeyId(),
                    null);
                secretController.flushChanges();
            } catch (DBException e) {
                DBWorkbench.getPlatformUI().showError("Secret remove error", "Error removing auth profile credentials from secret storage", e);
            }
        }
        synchronized (authProfiles) {
            authProfiles.remove(profile.getProfileId());
        }
    }

    ////////////////////////////////////////////////////
    // Data sources

    public void addDataSource(@NotNull DBPDataSourceContainer dataSource) throws DBException {
        if (isDamagedConnection(dataSource.getId())) {
            throw new DBException("The connection ID " + dataSource.getId() + " is used by a damaged connection of the project");
        }
        final DataSourceDescriptor descriptor = (DataSourceDescriptor) dataSource;
        addDataSourceToList(descriptor);
        descriptor.persistSecretIfNeeded(true, true);
        if (!descriptor.isDetached()) {
            persistDataSourceCreate(dataSource);
        }
        notifyDataSourceListeners(new DBPEvent(DBPEvent.Action.OBJECT_ADD, descriptor, true));
    }

    @Override
    public void addDataSourceToList(@NotNull DBPDataSourceContainer dataSource) {
        final T descriptor = (T) dataSource;
        synchronized (dataSources) {
            this.dataSources.put(descriptor.getId(), descriptor);
            DBPDataSourceConfigurationStorage storage = descriptor.getStorage();
            if (!storages.contains(storage) && !descriptor.isDetached()) {
                storages.add(storage);
            }
        }
    }

    public void removeDataSource(@NotNull DBPDataSourceContainer dataSource) {
        final DataSourceDescriptor descriptor = (DataSourceDescriptor) dataSource;
        removeDataSourceFromList(descriptor);
        if (!descriptor.isDetached()) {
            persistDataSourceDelete(dataSource);
        }
        try {
            descriptor.removeSecretIfNeeded();
        } catch (DBException e) {
            log.error("Error deleting old secrets", e);
        }
    }

    @Override
    public void removeDataSourceFromList(@NotNull DBPDataSourceContainer dataSource) {
        synchronized (dataSources) {
            this.dataSources.remove(dataSource.getId());
        }
        try {
            this.fireDataSourceEvent(DBPEvent.Action.OBJECT_REMOVE, dataSource);
        } finally {
            dataSource.dispose();
        }
    }

    @Override
    public void updateDataSource(@NotNull DBPDataSourceContainer dataSource) throws DBException {
        updateDataSource(dataSource, true);
    }

    @Override
    public void updateDataSource(@NotNull DBPDataSourceContainer dataSource, boolean forcePersistSecrets) throws DBException {
        if (!(dataSource instanceof DataSourceDescriptor descriptor)) {
            return;
        }
        if (!dataSources.containsKey(dataSource.getId())) {
            addDataSource(dataSource);
        } else {
            if (!descriptor.isDetached()) {
                persistDataSourceUpdate(dataSource);
            }
            descriptor.persistSecretIfNeeded(forcePersistSecrets, false);
            this.fireDataSourceEvent(DBPEvent.Action.OBJECT_UPDATE, dataSource);
        }
    }

    protected void persistDataSourceCreate(@NotNull DBPDataSourceContainer container) {
        persistDataSourceUpdate(container);
    }

    protected void persistDataSourceUpdate(@NotNull DBPDataSourceContainer container) {
        persistDataSourceUpdates(List.of(container));
    }

    protected void persistDataSourceUpdates(@NotNull List<? extends DBPDataSourceContainer> containers) {
        saveChange();
    }

    protected void persistDataFolderDelete(@NotNull String folderPath, boolean dropContents) {
        saveChange();
    }

    protected void persistDataSourceDelete(@NotNull DBPDataSourceContainer container) {
        saveChange();
    }

    private void saveChange() {
        CombinedSave combined = combinedSave.get();
        if (combined != null && combined.thread == Thread.currentThread()) {
            combined.changed = true;
        } else {
            saveDataSources();
        }
    }

    /**
     * Saves the changes this thread makes until the result is closed once, when it is closed. Every save writes all
     * connections and their passwords, so hundreds of changes would take many seconds. Use it with try-with-resources: then
     * what was changed before an error is saved too.
     */
    @NotNull
    CombinedSave saveTogether() {
        CombinedSave combined = new CombinedSave();
        // While another one is open, this one does nothing: the changes are saved by that one, or one by one in another thread
        combinedSave.compareAndSet(null, combined);
        return combined;
    }

    @Override
    public void flushConfig() {
        if (project.isInMemory()) {
            // Do not save in-memory projects.
            return;
        }
        // Use async config saver to avoid too frequent configuration re-save during some massive configuration update
        if (configSaver == null) {
            configSaver = new ConfigSaver();
        }
        if (isUserAction()) {
            configSaver.userRequest.set(true);
        }
        configSaver.schedule(100);
    }

    @Override
    public void refreshConfig() {
        if (isSaving()) {
            return;
        }
        String changedFile;
        try {
            changedFile = fileContents.findChangedFile(configurationManager.getConfigurationStorages(), true);
            if (changedFile == null) {
                changedFile = fileContents.findChangedFile(getStorages(), true);
            }
        } catch (DBException e) {
            // Reading the files again tells it
            log.debug("Can't compare the connection files", e);
            changedFile = null;
        }
        // Changes that are only here: reading would drop them. Those refused because of an unread file go when it can be read
        boolean unsaved = saveRefused && (changedFile != null || readError == null);
        if (!unsaved && (changedFile == null || fileContents.isEmpty())) {
            readFilesAgain();
        } else if (!isUserAction()) {
            log.warn("Connections of " + project.getName() + " were not read again: a file was changed outside Chromite");
        } else if (unsaved) {
            askAboutChangedFiles(null);
        } else {
            reloadChangedFiles();
        }
    }

    private void readFilesAgain() {
        this.loadDataSources(true);
        showDamagedConnections();
        askAboutMissingFile();
    }

    public void refreshConfig(@Nullable Collection<String> dataSourceIds) {
        if (isSaving()) {
            return;
        }
        loadDataSources(
            configurationManager.getConfigurationStorages(),
            configurationManager,
            dataSourceIds,
            true,
            false);
    }

    /**
     * Reading the file again now would remove the connections that are not saved yet.
     */
    private boolean isSaving() {
        return saveInProgress || combinedSave.get() != null;
    }

    @Nullable
    @Override
    public Throwable getLastError() {
        Throwable error = this.lastError;
        this.lastError = null;
        if (error != null && error == saveError) {
            // Who asks for it shows it
            saveErrorShown = true;
        }
        return error;
    }

    @Override
    public boolean hasError() {
        return this.lastError != null;
    }

    @Override
    public void addDataSourceListener(@NotNull DBPEventListener listener) {
        synchronized (dataSourceListeners) {
            dataSourceListeners.add(listener);
        }
    }

    @Override
    public boolean removeDataSourceListener(@NotNull DBPEventListener listener) {
        synchronized (dataSourceListeners) {
            return dataSourceListeners.remove(listener);
        }
    }

    private void fireDataSourceEvent(
        DBPEvent.Action action,
        DBSObject object) {
        notifyDataSourceListeners(new DBPEvent(action, object));
    }

    public void notifyDataSourceListeners(@NotNull final DBPEvent event) {
        synchronized (dataSourceListeners) {
            dataSourceEvents.add(event);
        }
        if (DBWorkbench.getPlatform().getApplication().isHeadlessMode()) {
            // In headless mode we process events immediately
            eventsJob.run(new NullProgressMonitor());
        } else {
            eventsJob.schedule(20);
        }
    }

    /**
     * Flushes all pending data source events. This is a blocking operation.
     */
    public void flushDataSourceEvents() {
        final DBPEventListener[] listeners;
        final DBPEvent[] events;
        synchronized (dataSourceListeners) {
            events = dataSourceEvents.toArray(new DBPEvent[0]);
            dataSourceEvents.clear();

            if (dataSourceListeners.isEmpty()) {
                return;
            }
            listeners = dataSourceListeners.toArray(new DBPEventListener[0]);
        }

        for (DBPEvent event : events) {
            for (DBPEventListener listener : listeners) {
                listener.handleDataSourceEvent(event);
            }
        }
    }

    @Nullable
    @Override
    public DBACredentialsProvider getAuthCredentialsProvider() {
        return authCredentialsProvider;
    }

    @Override
    public void setAuthCredentialsProvider(DBACredentialsProvider authCredentialsProvider) {
        this.authCredentialsProvider = authCredentialsProvider;
    }


    public static List<DBPDataSourceContainer> getAllDataSources() {
        List<DBPDataSourceContainer> result = new ArrayList<>();
        DBPWorkspace workspace = DBWorkbench.getPlatform().getWorkspace();
        for (DBPProject project : workspace.getProjects()) {
            if (project.isOpen() && project.isRegistryLoaded()) {
                result.addAll(project.getDataSourceRegistry().getDataSources());
            }
        }
        return result;
    }

    @NotNull
    @Override
    public Set<DBPDataSourceFolder> getTemporaryFolders() {
        Set<DBPDataSourceFolder> result = new LinkedHashSet<>(policyFolders);
        Set<DBPDataSourceFolder> folders = getDataSources().stream()
            .filter(DBPDataSourceContainer::isTemporary)
            .map(DBPDataSourceContainer::getFolder)
            .collect(Collectors.toSet());
        for (DBPDataSourceFolder folder : folders) {
            while (folder != null) {
                result.add(folder);
                folder = folder.getParent();
            }
        }
        return result;
    }

    @Override
    public void initializeDataSources() {
        boolean isLoaded = loadDataSources(true) != null;
        if (!isMultiUser() && isLoaded) {
            DataSourceProviderRegistry.getInstance().fireRegistryChange(this, true);
            addDataSourceListener(modelChangeListener);
        }
    }

    private DataSourceParseResults loadDataSources(boolean refresh) {
        missingFile = findMissingFile();
        DataSourceParseResults results = loadDataSources(
            configurationManager.getConfigurationStorages(),
            configurationManager,
            null,
            refresh,
            true);
        if (results != null) {
            // The refused changes are gone: the registry has what the files have
            saveRefused = false;
        }
        return results;
    }

    @Nullable
    @Override
    public DataSourceParseResults loadDataSources(
        @NotNull List<DBPDataSourceConfigurationStorage> storages,
        @NotNull DataSourceConfigurationManager manager,
        @Nullable Collection<String> dataSourceIds,
        boolean refresh,
        boolean purgeUntouched
    ) {
        if (!project.isOpen() || project.isInMemory()) {
            return null;
        }
        // Clear filters before reload
        savedFilters.clear();

        // Parse datasources
        DataSourceParseResults parseResults = new DataSourceParseResults();
        // Modern way - search json configs in metadata folder
        for (DBPDataSourceConfigurationStorage cfgStorage : storages) {
            Set<DBPDataSourceFolder> userFolders = new HashSet<>(parseResults.updatedFolders);
            userFolders.addAll(parseResults.addedFolders);
            if (loadDataSources(cfgStorage, manager, dataSourceIds, parseResults)) {
            } else {
                if (lastError != null) {
                    readError = lastError;
                    saveErrorShown = false;
                    lastError = new DBException(NLS.bind(RegistryMessages.connections_unread, cfgStorage.getStorageName()), lastError);
                    return null;
                }
            }
            if (CompanyPolicyConnections.isPolicyStorage(cfgStorage)) {
                policyFolders = new HashSet<>(parseResults.updatedFolders);
                policyFolders.removeAll(userFolders);
            }
        }

        // Reflect changes
        if (refresh) {
            for (DBPDataSourceContainer ds : parseResults.updatedDataSources) {
                fireDataSourceEvent(DBPEvent.Action.OBJECT_UPDATE, ds);
            }
            for (DBPDataSourceContainer ds : parseResults.addedDataSources) {
                addDataSourceToList(ds);
                fireDataSourceEvent(DBPEvent.Action.OBJECT_ADD, ds);
            }
            for (DBPDataSourceFolder folder : parseResults.addedFolders) {
                addDataSourceFolder((DataSourceFolder) folder);
            }

            // Remove untouched profiles
            // purgeUntouched removes only data sources and folders
            // Profiles are always removed if they are not in the config
            Set<String> updatedProfileIds = parseResults.updatedProfiles.stream()
                .map(DBWNetworkProfile::getProfileId)
                .collect(Collectors.toSet());
            for (DBWNetworkProfile profile : networkProfileManager.getProfiles()) {
                if (!updatedProfileIds.contains(profile.getProfileId())) {
                    parseResults.removedProfiles.add(profile);
                }
            }
            for (DBWNetworkProfile profile : parseResults.removedProfiles) {
                networkProfileManager.removeProfile(profile);
            }

            if (purgeUntouched) {
                for (DataSourceDescriptor ds : dataSources.values()) {
                    if (!parseResults.addedDataSources.contains(ds) && !parseResults.updatedDataSources.contains(ds) &&
                        !ds.isProvided() && !ds.isExternallyProvided() && !ds.isDetached())
                    {
                        parseResults.removedDataSources.add(ds);
                    }
                }
                for (DBPDataSourceContainer ds : parseResults.removedDataSources) {
                    this.dataSources.remove(ds.getId());
                    this.fireDataSourceEvent(DBPEvent.Action.OBJECT_REMOVE, ds);
                    ds.dispose();
                }

                for (DataSourceFolder folder : dataSourceFolders) {
                    if (!parseResults.addedFolders.contains(folder) && !parseResults.updatedFolders.contains(folder)) {
                        parseResults.removedFolders.add(folder);
                    }
                }
                for (DBPDataSourceFolder folder : parseResults.removedFolders) {
                    if (!parseResults.addedFolders.contains(folder) && !parseResults.updatedFolders.contains(folder)
                        && !DataSourceUtils.isFolderHasTemporaryDataSources(folder)
                    ) {
                        dataSourceFolders.remove(folder);
                        folder.setParent(null);
                    }
                }
            }
        }

        readError = missingFile;
        saveErrorShown = false;
        damagedConnections = Map.copyOf(parseResults.damagedConnections);
        if (dataSourceIds == null && manager == configurationManager) {
            // Reading some of the connections again leaves the others as they were
            fileContents.rememberAll(parseResults.contents);
        }

        updateProjectNature();

        return parseResults;
    }

    protected boolean loadDataSources(
        @NotNull DBPDataSourceConfigurationStorage storage,
        @NotNull DataSourceConfigurationManager manager,
        @Nullable Collection<String> dataSourceIds,
        @NotNull DataSourceParseResults parseResults
    ) {
        boolean configChanged = false;
        try {
            DataSourceSerializer<T> serializer = createModernSerializer();
            configChanged = serializer.parseDataSources(storage, manager, parseResults, dataSourceIds);

            lastError = null;
        } catch (Exception ex) {
            lastError = ex;
            log.error("Error loading datasource config from " + storage.getStorageId(), ex);
        }
        return configChanged;
    }

    @NotNull
    protected DataSourceSerializer<T> createModernSerializer() {
        return new DataSourceSerializerModern<>(this);
    }

    @Override
    public void saveDataSources() {
        saveDataSources(new VoidProgressMonitor());
    }

    protected void saveDataSources(@NotNull DBRProgressMonitor monitor) {
        if (project.isInMemory()) {
            return;
        }

        if (readError != null) {
            saveRefused = true;
            showSaveError(createNotSavedError());
            return;
        }
        try {
            checkFilesUnchanged();
        } catch (ConnectionsChangedException e) {
            log.warn("Connections of " + project.getName() + " were not saved: " + e.getMessage());
            saveRefused = true;
            lastError = e;
            askAboutChangedFiles(e);
            return;
        } catch (DBException e) {
            saveRefused = true;
            showSaveError(e);
            return;
        }

        updateProjectNature();
        saveInProgress = true;
        // The error of one storage must not be lost when the next one is saved
        Throwable firstError = null;
        try {
            for (DBPDataSourceConfigurationStorage storage : storages) {
                List<T> localDataSources = getDataSources(storage);

                try {
                    DataSourceSerializer<T> serializer = createModernSerializer();
                    serializer.saveDataSources(
                        monitor,
                        configurationManager,
                        storage,
                        localDataSources);
                    try {
                        if (project.isUseSecretStorage() && !configurationManager.isSecure()) {
                            DBSSecretController
                                .getProjectSecretController(project)
                                .flushChanges();
                        }
                        lastError = null;
                    } catch (Throwable e) {
                        log.error("Error saving secured preferences", e);
                        lastError = e;
                    }
                } catch (Exception ex) {
                    log.error("Error saving datasources configuration", ex);
                    lastError = ex;
                }
                firstError = firstError == null ? lastError : firstError;
            }
            lastError = firstError;
        } finally {
            saveInProgress = false;
        }
        if (firstError == null) {
            saveRefused = false;
            saveErrorShown = false;
        } else {
            showSaveError(firstError);
        }
    }

    /**
     * Nobody looks at the error of many saves (a rename, a folder, a filter, the ones in the background). It is shown once until
     * a save works again, unless the one who saved takes it to show it.
     */
    private void showSaveError(@NotNull Throwable error) {
        log.error("Connections of " + project.getName() + " were not saved", error);
        saveError = error;
        lastError = error;
        new AbstractJob("Show that connections were not saved") {
            {
                setSystem(true);
            }

            @NotNull
            @Override
            protected IStatus run(@NotNull DBRProgressMonitor monitor) {
                if (lastError == error) {
                    lastError = null;
                    if (error == missingFile && !missingFileAsked.get()) {
                        askAboutMissingFile();
                    } else if (!saveErrorShown) {
                        saveErrorShown = true;
                        DBWorkbench.getPlatformUI().showError(RegistryMessages.connections_title,
                            error instanceof ConnectionsNotSavedException ? null : RegistryMessages.connections_not_saved, error);
                    }
                }
                return Status.OK_STATUS;
            }
        }.schedule(SAVE_ERROR_DELAY);
    }

    ////////////////////////////////////////////////////
    // Connections and files that can't be read

    @NotNull
    List<DamagedConnection> getDamagedConnections(@NotNull DBPDataSourceConfigurationStorage storage) {
        return damagedConnections.getOrDefault(storage.getStorageId(), List.of());
    }

    private boolean isDamagedConnection(@NotNull String id) {
        return damagedConnections.values().stream().flatMap(List::stream).anyMatch(connection -> connection.id().equals(id));
    }

    @NotNull
    private ConnectionsNotSavedException createNotSavedError() {
        return readError instanceof ConnectionsNotSavedException error
            ? error : new ConnectionsNotSavedException(RegistryMessages.connections_not_saved_unread, readError);
    }

    @Nullable
    private ConnectionsNotSavedException findMissingFile() {
        savedPasswords = project.isOpen() && !project.isInMemory() && configurationManager instanceof DataSourceConfigurationManagerNIO files
            ? files.getPasswordsWithoutFile() : Set.of();
        if (savedPasswords.isEmpty()) {
            missingFileAsked.set(false);
            passwordsGivenUp = false;
        }
        return savedPasswords.isEmpty() || passwordsGivenUp
            ? null : new ConnectionsNotSavedException(NLS.bind(RegistryMessages.connections_not_saved_missing, MODERN_CONFIG_FILE_NAME), null);
    }

    /**
     * Asks once what happens to the saved passwords when the connection file is missing. The next save would remove them, so
     * nothing is saved until the user gives them up.
     */
    public void askAboutMissingFile() {
        ConnectionsNotSavedException missing = missingFile;
        // Not while another file is unread: saving stays refused then, whatever the answer
        if (missing == null || readError != missing || !missingFileAsked.compareAndSet(false, true)) {
            return;
        }
        long connections = savedPasswords.stream().filter(id -> !id.startsWith(DataSourceParser.PROFILE_ID_PREFIX)).count();
        String message = connections == 0 ? RegistryMessages.connections_missing_profiles
            : connections == 1 ? RegistryMessages.connections_missing_one
            : RegistryMessages.connections_missing;
        int choice = DBWorkbench.getPlatformUI().showUserChoice(
            RegistryMessages.connections_title,
            NLS.bind(message, MODERN_CONFIG_FILE_NAME, connections),
            List.of(RegistryMessages.connections_missing_keep, RegistryMessages.connections_missing_remove),
            List.of(),
            0,
            0).choiceIndex;
        // The file may have been read again meanwhile
        if (choice == 1 && missingFile == missing && readError == missing) {
            passwordsGivenUp = true;
            missingFile = null;
            readError = null;
            if (saveRefused) {
                flushConfig();
            }
        }
    }

    /**
     * Whether a connection may be in a file though the registry does not have it.
     */
    public boolean isUnread(@NotNull String id) {
        return readError != null || isDamagedConnection(id);
    }

    /**
     * The names of the connections that can't be read; they are in no list.
     */
    @NotNull
    public List<String> getDamagedConnectionNames() {
        return damagedConnections.values().stream().flatMap(List::stream).map(DamagedConnection::name).toList();
    }

    /**
     * Tells which connections can't be read: one message for all of them, and each connection once.
     */
    public void showDamagedConnections() {
        Set<String> damagedIds = new HashSet<>();
        List<String> names = new ArrayList<>();
        List<String> files = new ArrayList<>();
        for (DBPDataSourceConfigurationStorage storage : configurationManager.getConfigurationStorages()) {
            for (DamagedConnection connection : getDamagedConnections(storage)) {
                String id = storage.getStorageId() + "/" + connection.id(); //$NON-NLS-1$
                damagedIds.add(id);
                if (shownDamagedIds.add(id)) {
                    names.add(connection.name());
                    if (!files.contains(storage.getStorageName())) {
                        files.add(storage.getStorageName());
                    }
                }
            }
        }
        shownDamagedIds.retainAll(damagedIds);
        if (!names.isEmpty()) {
            DBWorkbench.getPlatformUI().showWarningMessageBox(RegistryMessages.connections_title,
                NLS.bind(RegistryMessages.connections_damaged, joinNames(names), String.join(", ", files))); //$NON-NLS-1$
        }
    }

    @NotNull
    static String joinNames(@NotNull List<String> names) {
        return names.stream().limit(MAX_NAMES).collect(Collectors.joining(", ")) //$NON-NLS-1$
            + (names.size() > MAX_NAMES ? " (+" + (names.size() - MAX_NAMES) + ")" : ""); //$NON-NLS-1$ //$NON-NLS-2$ //$NON-NLS-3$
    }

    /**
     * Checks that a change can be saved, for what must not be done by halves.
     */
    void checkCanSave() throws DBException {
        if (readError != null) {
            throw createNotSavedError();
        }
        try {
            checkFilesUnchanged();
        } catch (ConnectionsChangedException e) {
            askAboutChangedFiles(e);
            throw e;
        }
    }

    boolean isTrial() {
        return trial;
    }

    @NotNull
    ConnectionFileContents getFileContents() {
        return fileContents;
    }

    @NotNull
    private List<DBPDataSourceConfigurationStorage> getStorages() {
        synchronized (dataSources) {
            return List.copyOf(storages);
        }
    }

    /**
     * A save writes the whole files: what was changed in them outside must not be overwritten.
     */
    private void checkFilesUnchanged() throws DBException {
        String changedFile = fileContents.findChangedFile(getStorages(), false);
        if (changedFile != null) {
            throw new ConnectionsChangedException(NLS.bind(RegistryMessages.connections_not_saved_changed, changedFile));
        }
    }

    /**
     * Whether the user waits for what this thread does: not a scheduled run and not a call of the Agent.
     */
    private boolean isUserAction() {
        ConfigSaver saver = configSaver;
        if (saver != null && Job.getJobManager().currentJob() == saver) {
            return saver.userAction;
        }
        DBServiceConnections service = DBWorkbench.findService(DBServiceConnections.class);
        return service == null || service.isUserAction();
    }

    /**
     * Asks whether to read files again that were changed outside. Asked in a job of its own: whoever saves does not wait, and
     * holds no lock meanwhile. Asked after every refused save of the user, because the changes stay in memory only; the ones
     * that come while the question is open, or before it, share it.
     *
     * @param error the error of the refused save, which nobody else has to show
     */
    private void askAboutChangedFiles(@Nullable ConnectionsChangedException error) {
        boolean userAction = isUserAction();
        long refused = System.nanoTime();
        new AbstractJob("Ask about changed connection files") {
            {
                setSystem(true);
            }

            @NotNull
            @Override
            protected IStatus run(@NotNull DBRProgressMonitor monitor) {
                if (error != null && lastError == error) {
                    lastError = null;
                }
                if (!userAction || refused - changedFilesAnswered < 0 || !changedFilesAsked.compareAndSet(false, true)) {
                    return Status.OK_STATUS;
                }
                try {
                    String changedFile = fileContents.findChangedFile(getStorages(), false);
                    if (changedFile == null && saveRefused) {
                        // Put back or deleted meanwhile
                        flushConfig();
                    } else if (changedFile != null && DBWorkbench.getPlatformUI().showUserChoice(
                        RegistryMessages.connections_title,
                        NLS.bind(RegistryMessages.connections_changed, changedFile),
                        List.of(RegistryMessages.connections_changed_reload, RegistryMessages.connections_changed_later),
                        List.of(),
                        1,
                        1).choiceIndex == 0) {
                        reloadChangedFiles();
                    }
                } catch (DBException e) {
                    DBWorkbench.getPlatformUI().showError(RegistryMessages.connections_title, RegistryMessages.connections_not_saved, e);
                } finally {
                    changedFilesAnswered = System.nanoTime();
                    changedFilesAsked.set(false);
                }
                return Status.OK_STATUS;
            }
        }.schedule(SAVE_ERROR_DELAY);
    }

    /**
     * Reads files again that were changed outside, or nothing at all: not while an open connection would lose its entry or
     * get other settings than its session has, and not when a file can't be read.
     */
    private void reloadChangedFiles() {
        while (isSaving()) {
            RuntimeUtils.pause(100);
        }
        List<String> openConnections;
        try {
            openConnections = fileContents.findOpenConnections();
            if (openConnections.isEmpty()) {
                checkFilesReadable();
            }
        } catch (DBException e) {
            // What is read stays, and saving stays refused: the file is still another one than was read
            DBWorkbench.getPlatformUI().showError(RegistryMessages.connections_title, RegistryMessages.connections_changed_unread, e);
            return;
        }
        if (openConnections.isEmpty()) {
            readFilesAgain();
        } else {
            DBWorkbench.getPlatformUI().showWarningMessageBox(RegistryMessages.connections_title,
                NLS.bind(RegistryMessages.connections_changed_open, joinNames(openConnections)));
        }
    }

    /**
     * Reads the files into a registry that is thrown away: an error in the middle would leave this one half changed.
     */
    private void checkFilesReadable() throws DBException {
        DataSourceRegistry<DataSourceDescriptor> trial = new DataSourceRegistry<>(project, configurationManager, preferenceStore);
        trial.trial = true;
        DataSourceParseResults results = trial.loadDataSources(
            configurationManager.getConfigurationStorages(), configurationManager, null, false, false);
        if (results != null) {
            results.addedDataSources.forEach(DBPDataSourceContainer::dispose);
        } else if (trial.readError != null) {
            throw trial.readError instanceof DBException e ? e : new DBException(trial.readError.getMessage(), trial.readError);
        }
    }

    /**
     * The connections were not saved because the save would lose something that is in the file.
     */
    static class ConnectionsNotSavedException extends DBException {
        ConnectionsNotSavedException(@NotNull String message, @Nullable Throwable cause) {
            super(message, cause);
        }
    }

    /**
     * A file was changed outside. The registry asks the user about it ({@link #askAboutChangedFiles}).
     */
    private static final class ConnectionsChangedException extends ConnectionsNotSavedException {
        ConnectionsChangedException(@NotNull String message) {
            super(message, null);
        }
    }

    /**
     * Whether the registry itself asks the user about this error of a save, so that the one who saved need not show it.
     */
    public static boolean isAsked(@Nullable Throwable saveError) {
        return saveError instanceof ConnectionsChangedException;
    }

    @NotNull
    private List<T> getDataSources(@NotNull DBPDataSourceConfigurationStorage storage) {
        List<T> result = new ArrayList<>();
        synchronized (dataSources) {
            for (T ds : dataSources.values()) {
                if (CommonUtils.equalObjects(ds.getStorage(), storage)) {
                    result.add(ds);
                }
            }
        }

        return result;
    }

    private void updateProjectNature() {
        if (project instanceof BaseProjectImpl bp) {
            bp.updateProjectNature();
        }
    }

    @NotNull
    @Override
    public DBPProject getProject() {
        return project;
    }

    @NotNull
    public DataSourceConfigurationManager getConfigurationManager() {
        return configurationManager;
    }

    @Override
    public String toString() {
        return project.getName() + " (" + getClass().getSimpleName() + ")";
    }

    public void saveConfigurationToManager(
        @NotNull DBRProgressMonitor monitor,
        @NotNull DataSourceConfigurationManager configurationManager,
        @Nullable Predicate<DBPDataSourceContainer> filter
    ) {
        List<T> localDataSources = getDataSources();
        if (filter != null) {
            localDataSources.removeIf(filter.negate());
        }

        try {
            DataSourceSerializer<T> serializer = createModernSerializer();
            serializer.saveDataSources(
                monitor,
                configurationManager,
                getDefaultStorage(),
                localDataSources);
            try {
                if (!configurationManager.isSecure()) {
                    DBSSecretController
                        .getProjectSecretController(project)
                        .flushChanges();
                }
                lastError = null;
            } catch (Throwable e) {
                lastError = e;
                log.error("Error saving secured preferences", e);
            }
        } catch (Exception ex) {
            lastError = ex;
            log.error("Error saving datasources configuration", ex);
        }

    }

    @Override
    public void checkForErrors() throws DBException {
        Throwable lastError = getLastError();
        if (lastError != null) {
            if (lastError instanceof DBException) {
                throw (DBException) lastError;
            }
            throw new DBException(lastError.getMessage(), lastError.getCause());
        }
    }

    @Override
    public void persistSecrets(@NotNull DBSSecretController secretController) throws DBException {
        for (DBPDataSourceContainer ds : getDataSources()) {
            ds.persistSecrets(secretController);
        }
        for (DBWNetworkProfile np : getNetworkProfiles().getProfiles()) {
            np.persistSecrets(secretController);
        }
        for (DBAAuthProfile ap : getAllAuthProfiles()) {
            ap.persistSecrets(secretController);
        }
    }

    @Override
    public void resolveSecrets(@NotNull DBSSecretController secretController) throws DBException {
        for (DBPDataSourceContainer ds : getDataSources()) {
            ds.resolveSecrets(secretController);
        }
        for (DBWNetworkProfile np : getNetworkProfiles().getProfiles()) {
            np.resolveSecrets(secretController);
        }
        for (DBAAuthProfile ap : getAllAuthProfiles()) {
            ap.resolveSecrets(secretController);
        }
    }

    private class EventProcessJob extends Job {

        public EventProcessJob() {
            super("Notify datasource events");
            setSystem(true);
        }

        @Override
        protected IStatus run(IProgressMonitor monitor) {
            flushDataSourceEvents();
            return Status.OK_STATUS;
        }
    }

    private class DisconnectTask implements DBRRunnableWithProgress {
        boolean disconnected;

        @Override
        public void run(DBRProgressMonitor monitor) {
            monitor = new ProxyProgressMonitor(monitor) {
                @Override
                public boolean isCanceled() {
                    // It is never canceled because we call DisconnectTask on shutdown when all tasks are canceled
                    return false;
                }
            };
            List<T> dsSnapshot;
            synchronized (dataSources) {
                dsSnapshot = CommonUtils.copyList(dataSources.values());
            }
            monitor.beginTask("Disconnect all databases", dsSnapshot.size());
            try {
                for (DataSourceDescriptor dataSource : dsSnapshot) {
                    if (monitor.isCanceled()) {
                        break;
                    }
                    if (dataSource.isConnected()) {
                        try {
                            // Disconnect
                            monitor.subTask("Disconnect from [" + dataSource.getName() + "]");
                            disconnected = dataSource.disconnect(monitor);
                        } catch (Exception ex) {
                            log.error("Can't shutdown data source '" + dataSource.getName() + "'", ex);
                        }
                    }
                    monitor.worked(1);
                }
            } finally {
                monitor.done();
            }
        }
    }

    final class CombinedSave implements AutoCloseable {
        private final Thread thread = Thread.currentThread();
        private boolean changed;

        private CombinedSave() {
        }

        @Override
        public void close() {
            if (combinedSave.get() != this) {
                return;
            }
            try {
                if (changed) {
                    saveDataSources();
                }
            } finally {
                combinedSave.set(null);
            }
        }
    }

    private class ConfigSaver extends AbstractJob {
        // Whether one of the changes it saves is the user's
        private final AtomicBoolean userRequest = new AtomicBoolean();
        private volatile boolean userAction;

        ConfigSaver() {
            super("Datasource configuration save");
        }
        @NotNull
        @Override
        protected IStatus run(@NotNull DBRProgressMonitor monitor) {
            synchronized (DataSourceRegistry.this) {
                //log.debug("Save column config " + System.currentTimeMillis());
                userAction = userRequest.getAndSet(false);
                saveDataSources(monitor);
            }
            return Status.OK_STATUS;
        }
    }

    private static class ProjectNetworkProfileManager extends DBWNetworkProfileManager {
        @NotNull
        private final DBPProject project;

        public ProjectNetworkProfileManager(@NotNull DBPProject project) {
            this.project = project;
        }

        @Override
        public void reloadProfiles() {
            project.getDataSourceRegistry().refreshConfig();
        }

        @Override
        public void saveSettings() {
            project.getDataSourceRegistry().flushConfig();
        }

        @NotNull
        @Override
        protected DBSSecretController getSecretController() throws DBException {
            return DBSSecretController.getProjectSecretController(project);
        }

        @NotNull
        @Override
        protected DBWNetworkProfileManager getParentManager() {
            return project.getWorkspace().getPlatform().getNetworkProfiles();
        }

        @Override
        public void removeProfile(@NotNull DBWNetworkProfile profile) {
            super.removeProfile(profile);
            if (!DBWorkbench.isDistributed() && project.isUseSecretStorage()) {
                try {
                    DBSSecretController secretController = getSecretController();
                    secretController.setPrivateSecretValue(
                        profile.getSecretKeyId(),
                        null
                    );
                    secretController.flushChanges();
                } catch (DBException e) {
                    log.error("Error removing network profile secrets", e);
                }
            }
        }
    }
}
