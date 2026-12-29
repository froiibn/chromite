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
package com.seizia.chromite.model.impl.app;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import com.google.gson.Strictness;
import com.google.gson.stream.JsonReader;
import com.google.gson.stream.JsonWriter;
import org.eclipse.core.runtime.IStatus;
import org.eclipse.core.runtime.Status;
import org.eclipse.osgi.util.NLS;
import org.jkiss.code.NotNull;
import org.jkiss.code.Nullable;
import org.jkiss.dbeaver.DBException;
import com.seizia.chromite.DBRuntimeException;
import com.seizia.chromite.Log;
import com.seizia.chromite.model.app.DBPDataSourceRegistry;
import com.seizia.chromite.model.app.DBPProject;
import com.seizia.chromite.model.app.DBPWorkspace;
import com.seizia.chromite.model.auth.SMSessionContext;
import com.seizia.chromite.model.data.json.JSONUtils;
import com.seizia.chromite.model.fs.DBFFileSystemManager;
import com.seizia.chromite.model.messages.ModelMessages;
import com.seizia.chromite.model.navigator.DBNModel;
import com.seizia.chromite.model.runtime.AbstractJob;
import com.seizia.chromite.model.runtime.DBRProgressMonitor;
import com.seizia.chromite.model.runtime.VoidProgressMonitor;
import com.seizia.chromite.model.secret.DBSSecretSubject;
import com.seizia.chromite.model.secret.DBSValueEncryptor;
import com.seizia.chromite.runtime.DBWorkbench;
import com.seizia.chromite.utils.ContentUtils;
import com.seizia.chromite.utils.RuntimeUtils;
import com.seizia.chromite.utils.UnreadFiles;
import com.seizia.chromite.utils.WholeFileWriter;
import org.jkiss.utils.CommonUtils;

import java.io.IOException;
import java.io.Reader;
import java.io.StringWriter;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.*;
import java.util.concurrent.ConcurrentHashMap;
import javax.crypto.SecretKey;
import javax.crypto.spec.SecretKeySpec;

/**
 * Base project implementation.
 *
 * 변경 이력:
 * - 2026-11-07 옛 XML 연결 설정({@code .chromite-data-sources*.xml}) 형식 값 {@code LEGACY}를 지움. 내부 이름 변경(#59)으로 찾는 이름이
 *   어떤 빌드도 쓰지 않는 이름이 됐다(docs/chromite/internal-rename.md "사용자 데이터 이전")
 * - 2026-11-07 예전 {@code credentials-config*.json}을 읽는 고정 키 암호기({@link #getLegacyCredentialsEncryptor()})를 더함. 데스크톱
 *   연결 비밀번호는 OS 보안 저장소로 옮겼다(docs/chromite/credential-storage.md). {@link #getValueEncryptor()}는 그대로다(암호화
 *   프로젝트 설정, 네이티브 도구 작업 설정이 쓴다)
 * - 2026-12-29 프로젝트의 설정 파일들을 쓰다가 끊겨도 옛 파일이나 새 파일이 온전하게 {@link WholeFileWriter}로 씀 (작업 1207, docs/chromite/settings-files.md)
 * - 2026-12-29 읽지 못한 프로젝트 설정과 메타데이터 파일에 쓰지 않음({@link UnreadFiles}). 설정을 읽지 못했으면 프로젝트 ID를 이번 실행에만 만든다
 *   (작업 1281, docs/chromite/settings-files.md "읽지 못했을 때")
 * - 2026-12-29 메타데이터 파일을 쓰기 전에 다시 읽어 실행 중에 밖에서 바뀐 것을 이어받음. 그때 읽지 못하면 잠시 뒤 다시 저장함
 *   (작업 1286, docs/chromite/settings-files.md "실행 중에 밖에서 바뀌었을 때")
 * - 2026-12-29 프로젝트 ID가 UUID가 아니면 읽지 못한 설정처럼 다룸: 이번 실행에만 쓰는 ID를 만들고 파일은 그대로 둔다. 전에는 ID를 쓰는 곳마다
 *   오류가 났다 (작업 1286, docs/chromite/settings-files.md "읽지 못했을 때")
 */
public abstract class BaseProjectImpl implements DBPProject, DBSSecretSubject {

    private static final Log log = Log.getLog(BaseProjectImpl.class);

    public static final String SETTINGS_STORAGE_FILE = "project-settings.json";
    public static final String METADATA_STORAGE_FILE = "project-metadata.json";
    public static final String PROP_PROJECT_ID = "id";
    public static final String PROP_PROJECT_NAME = "name";
    public static final String PROP_PROJECT_DESCRIPTION = "description";
    public static final String PROJECT_FILE = ".project";

    private static final String EMPTY_PROJECT_TEMPLATE = """
        <?xml version="1.0" encoding="UTF-8"?>
        <projectDescription>
        <name>${project-name}</name>
        <comment></comment>
        <projects>
        </projects>
        <buildSpec>
        </buildSpec>
        <natures>
            <nature>com.seizia.chromite.ChromiteNature</nature>
        </natures>
        </projectDescription>""";

    public enum ProjectFormat {
        UNKNOWN,    // Project is not open or corrupted
        MODERN,     // 6.1+ version
    }

    public static final Gson METADATA_GSON = new GsonBuilder()
        .setStrictness(Strictness.LENIENT)
        .serializeNulls()
        .create();

    private static final byte[] LOCAL_KEY_CACHE = new byte[] { -70, -69, 74, -97, 119, 74, -72, 83, -55, 108, 45, 101, 61, -2, 84, 74 };

    @NotNull
    private final DBPWorkspace workspace;
    @NotNull
    private final SMSessionContext sessionContext;

    private volatile ProjectFormat format = ProjectFormat.UNKNOWN;
    private volatile DBPDataSourceRegistry dataSourceRegistry;
    private volatile DBFFileSystemManager fileSystemManager;
    private volatile Map<String, String> runtimeProperties = new ConcurrentHashMap<>();
    private volatile Map<String, Object> properties;
    protected volatile Map<String, Map<String, String>> resourceProperties;
    // As the file last had them: tells what changed here from what changed outside
    private Map<String, Map<String, String>> savedResourceProperties = Map.of();
    private UUID projectID;

    private final Object propertiesSync = new Object();
    protected final Object metadataSync = new Object();
    protected final Object resourcesSync = new Object();
    private ProjectSyncJob metadataSyncJob;

    private boolean inMemory;

    public BaseProjectImpl(@NotNull DBPWorkspace workspace, @Nullable SMSessionContext sessionContext) {
        this.workspace = workspace;
        this.sessionContext = sessionContext == null ? workspace.getAuthContext() : sessionContext;
    }

    public void setInMemory(boolean inMemory) {
        this.inMemory = inMemory;
    }

    public boolean isInMemory() {
        return inMemory;
    }

    @NotNull
    @Override
    public String getId() {
        return getName();
    }

    @Nullable
    @Override
    public String getDescription() {
        Object projectDescription = this.getProjectProperty(PROP_PROJECT_DESCRIPTION);
        if (projectDescription != null) {
            return projectDescription.toString();
        }
        return null;
    }

    @NotNull
    @Override
    public String getDisplayName() {
        Object projectName = this.getProjectProperty(PROP_PROJECT_NAME);
        if (projectName != null) {
            return projectName.toString();
        }
        return getName();
    }

    @NotNull
    @Override
    public DBPWorkspace getWorkspace() {
        return workspace;
    }

    @NotNull
    @Override
    public UUID getProjectID() {
        if (projectID == null) {
            if (isInMemory()) {
                // anonymous project does not have properties file, so we need to generate random uuid
                projectID = UUID.randomUUID();
                return projectID;
            }
            String idStr = CommonUtils.toString(this.getProjectProperty(PROP_PROJECT_ID), null);
            if (isSettingsUnread()) {
                projectID = UUID.randomUUID();
            } else if (CommonUtils.isEmpty(idStr)) {
                projectID = UUID.randomUUID();
                this.setProjectProperty(PROP_PROJECT_ID, projectID.toString());
            } else {
                projectID = UUID.fromString(idStr);
            }
        }
        return projectID;
    }

    @NotNull
    @Override
    public Path getMetadataFolder(boolean create) {
        Path metadataFolder = getMetadataPath();
        if (create && !Files.exists(metadataFolder)) {
            try {
                Files.createDirectories(metadataFolder);
            } catch (IOException e) {
                log.error("Error creating metadata folder" + metadataFolder, e);
            }
        }

        return metadataFolder;
    }

    @NotNull
    protected Path getMetadataPath() {
        return getAbsolutePath().resolve(METADATA_FOLDER);
    }
    
    @Override
    public boolean isRegistryLoaded() {
        return dataSourceRegistry != null;
    }

    @Override
    public boolean isEncryptedProject() {
        return false;
    }

    @Override
    public boolean isPrivateProject() {
        return true;
    }

    @NotNull
    @Override
    public DBPDataSourceRegistry getDataSourceRegistry() {
        if (dataSourceRegistry == null) {
            Runnable registryOpener = () -> {
                if (dataSourceRegistry == null) {
                    synchronized (metadataSync) {
                        ensureOpen();
                        if (dataSourceRegistry == null) {
                            dataSourceRegistry = createDataSourceRegistry();
                            dataSourceRegistry.initializeDataSources();
                        }
                    }
                }
            };
            if (DBWorkbench.isDistributed() || DBWorkbench.getPlatform().getApplication().isMultiuser()) {
                // Run it directly in distributed UI (because it may trigger other conflicting
                // UI interactions which may freeze app)
                registryOpener.run();
            } else {
                RuntimeUtils.runTask(monitor -> registryOpener.run(), "Load registry", 0);
            }
            if (dataSourceRegistry == null) {
                throw new DBRuntimeException("Internal error - datasource registry is null after init");
            }
        }
        return dataSourceRegistry;
    }

    @NotNull
    protected abstract DBPDataSourceRegistry createDataSourceRegistry();

    ////////////////////////////////////////////////////////
    // Secure storage

    @NotNull
    @Override
    public DBSValueEncryptor getValueEncryptor() throws DBException {
        SecretKey key = getLocalSecretKey();
        if (key == null) {
            throw new IllegalStateException("Can't obtain secret key");
        }
        return new DefaultValueEncryptor(key);
    }

    @Nullable
    protected SecretKey getLocalSecretKey() {
        return new SecretKeySpec(LOCAL_KEY_CACHE, DefaultValueEncryptor.KEY_ALGORITHM);
    }

    /**
     * The encryptor of the {@code credentials-config*.json} files that earlier versions wrote with the key fixed in the
     * source. Only for reading those files once, before they are moved to the OS secure storage and deleted: anyone
     * with the source can decrypt them.
     */
    @NotNull
    public static DBSValueEncryptor getLegacyCredentialsEncryptor() {
        return new DefaultValueEncryptor(new SecretKeySpec(LOCAL_KEY_CACHE, DefaultValueEncryptor.KEY_ALGORITHM));
    }

    @NotNull
    @Override
    public SMSessionContext getSessionContext() {
        return sessionContext;
    }

    @NotNull
    @Override
    public DBFFileSystemManager getFileSystemManager() {
        if (fileSystemManager == null) {
            synchronized (this) {
                if (fileSystemManager == null) {
                    fileSystemManager = new DBFFileSystemManager(this);
                }
            }
        }

        return fileSystemManager;
    }

    ////////////////////////////////////////////////////////
    // Properties

    @Nullable
    @Override
    public Object getProjectProperty(String propName) {
        synchronized (propertiesSync) {
            loadProperties();
            return properties.get(propName);
        }
    }

    @Override
    public void setProjectProperty(@NotNull String propName, @Nullable Object propValue) {
        synchronized (propertiesSync) {
            loadProperties();
            if (propValue == null) {
                properties.remove(propName);
            } else {
                properties.put(propName, propValue);
            }
            saveProperties();
        }
    }

    public void setProjectProperties(@NotNull Map<String, Object> properties) {
        synchronized (propertiesSync) {
            loadProperties();
            this.properties.putAll(properties);
            saveProperties();
        }
    }

    /**
     * Whether the project settings are there but could not be read, or have an ID that is none: what they say (the project's
     * ID, whether the project is protected with a password) is not known then.
     */
    public boolean isSettingsUnread() {
        synchronized (propertiesSync) {
            loadProperties();
        }
        return UnreadFiles.contains(getSettingsFile().toString());
    }

    @NotNull
    private Path getSettingsFile() {
        return getMetadataPath().resolve(SETTINGS_STORAGE_FILE);
    }

    protected void loadProperties() {
        if (properties != null) {
            return;
        }
        if (isInMemory() || DBWorkbench.isDistributed()) {
            properties = new LinkedHashMap<>();
            return;
        }

        synchronized (propertiesSync) {
            Path settingsFile = getSettingsFile();
            WholeFileWriter.deleteLeftover(settingsFile);
            WholeFileWriter.deleteLeftover(getAbsolutePath().resolve(PROJECT_FILE));

            if (fileExistsAndNonEmpty(settingsFile)) {
                // Parse metadata
                try (Reader settingsReader = Files.newBufferedReader(settingsFile, StandardCharsets.UTF_8)) {
                    properties = JSONUtils.parseMap(METADATA_GSON, settingsReader);
                    String idStr = CommonUtils.toString(properties.get(PROP_PROJECT_ID), null);
                    if (!CommonUtils.isEmpty(idStr)) {
                        // Another ID can't be guessed, and a new one in the file would hide that this one is damaged
                        UUID.fromString(idStr);
                    }
                } catch (Throwable e) {
                    UnreadFiles.add(settingsFile.toString(), ModelMessages.settings_unread_project, e);
                }
            }
            if (properties == null) {
                properties = new LinkedHashMap<>();
            }
        }
    }

    private void saveProperties() {
        if (isInMemory() || DBWorkbench.isDistributed() || UnreadFiles.refuseSave(getSettingsFile().toString())) {
            return;
        }

        Path settingsFile = getMetadataFolder(true).resolve(SETTINGS_STORAGE_FILE);
        String settingsString = METADATA_GSON.toJson(properties);

        try {
            Path configFolder = settingsFile.getParent();
            if (!Files.exists(configFolder)) {
                Files.createDirectories(configFolder);
            }

            WholeFileWriter.writeString(settingsFile, settingsString);
        } catch (Exception e) {
            log.error("Error writing project '" + getName() + "' setting to "  + settingsFile.toAbsolutePath(), e);
        }
    }

    ////////////////////////////////////////////////////////
    // Resources

    @NotNull
    @Override
    public String[] findResources(@NotNull Map<String, String> properties) throws DBException {
        loadMetadata();

        synchronized (resourcesSync) {
            final List<String> resources = new ArrayList<>();

            for (var resource : resourceProperties.entrySet()) {
                boolean containsRequiredProperties = true;
                final Map<String, String> props = resource.getValue();
                for (var property : properties.entrySet()) {
                    final String propName = property.getKey();
                    final String propValue = property.getValue();

                    if (!props.containsKey(propName) || !Objects.equals(props.get(propName), propValue)) {
                        containsRequiredProperties = false;
                        break;
                    }
                }
                if (containsRequiredProperties) {
                    resources.add(resource.getKey());
                }
            }

            return resources.toArray(String[]::new);
        }
    }

    @Nullable
    @Override
    public String getResourceProperty(@NotNull String resourcePath, @NotNull String propName) {
        loadMetadata();
        resourcePath = CommonUtils.normalizeResourcePath(resourcePath);
        synchronized (resourcesSync) {
            Map<String, String> resProps = resourceProperties.get(resourcePath);
            if (resProps != null) {
                return resProps.get(propName);
            }
        }
        return null;
    }

    @Nullable
    @Override
    public Map<String, String> getResourceProperties(@NotNull String resourcePath) {
        loadMetadata();
        resourcePath = CommonUtils.normalizeResourcePath(resourcePath);
        synchronized (resourcesSync) {
            return resourceProperties.get(resourcePath);
        }
    }

    @Override
    public void setResourceProperties(@NotNull String resourcePath, @NotNull Map<String, String> newProps) {
        loadMetadata();
        resourcePath = CommonUtils.normalizeResourcePath(resourcePath);
        synchronized (resourcesSync) {
            this.resourceProperties.put(resourcePath, new LinkedHashMap<>(newProps));
        }
        flushMetadata();
    }

    @Override
    public void setResourceProperty(@NotNull String resourcePath, @NotNull String propName, @Nullable String propValue) {
        loadMetadata();
        resourcePath = CommonUtils.normalizeResourcePath(resourcePath);
        synchronized (resourcesSync) {
            Map<String, String> resProps = resourceProperties.get(resourcePath);
            if (resProps == null) {
                if (propValue == null) {
                    // No props + no new value - ignore
                    return;
                }
                resProps = new LinkedHashMap<>();
                resourceProperties.put(resourcePath, resProps);
            }
            if (propValue == null) {
                if (resProps.remove(propName) == null) {
                    if (resProps.isEmpty()) {
                        resourceProperties.remove(resourcePath);
                    } else {
                        // No changes
                        return;
                    }
                }
            } else {
                Object oldValue = resProps.put(propName, propValue);
                if (Objects.equals(oldValue, propValue)) {
                    // No changes
                    return;
                }
            }
        }
        flushMetadata();
    }

    @Override
    public void moveResourceProperties(@NotNull String oldResourcePath, @NotNull String newResourcePath) {
        loadMetadata();
        oldResourcePath = CommonUtils.normalizeResourcePath(oldResourcePath);
        newResourcePath = CommonUtils.normalizeResourcePath(newResourcePath);
        synchronized (resourcesSync) {
            Map<String, String> resProps = resourceProperties.remove(oldResourcePath);
            if (resProps != null) {
                resourceProperties.put(newResourcePath, resProps);
            }
        }
        flushMetadata();
    }

    @Override
    public void refreshProject() {
        synchronized (propertiesSync) {
            properties = null;
        }
    }

    /**
     * Replace project name in .project file
     * @param projectPath path to project folder
     * @param name project name
     */
    public static void updateProjectFile(@NotNull Path projectPath, @NotNull String name) throws IOException {
        Path projectFile = projectPath.resolve(PROJECT_FILE);
        if (Files.exists(projectFile)) {
            String content = Files.readString(projectFile);
            if (content.contains("<name>") && content.contains("</name>")) {
                int start = content.indexOf("<name>");
                int end = content.indexOf("</name>", start);
                if (start != -1 && end != -1) {
                    String newContent = content.substring(0, start + 6) + name + content.substring(end);
                    if (!content.equals(newContent)) {
                        WholeFileWriter.writeString(projectFile, newContent);
                    }
                    return;
                }
            }
        }
        WholeFileWriter.writeString(projectFile, EMPTY_PROJECT_TEMPLATE.replace("${project-name}", name));
    }

    public static boolean isHiddenProjectName(@NotNull String name) {
        return name.startsWith(".");
    }

    @Override
    public void updateProject(@Nullable String newName, @Nullable String description) throws DBException {
        if (isSettingsUnread()) {
            UnreadFiles.checkCanSave(getSettingsFile().toString());
        }
        Map<String, Object> properties = new LinkedHashMap<>();
        if (CommonUtils.isNotEmpty(newName)) {
            properties.put(PROP_PROJECT_NAME, newName);
        }
        if (description != null) {
            properties.put(PROP_PROJECT_DESCRIPTION, CommonUtils.notEmpty(description));
        }
        setProjectProperties(properties);
    }

    public boolean resetResourceProperties(@NotNull String resourcePath) {
        loadMetadata();
        resourcePath = CommonUtils.normalizeResourcePath(resourcePath);
        boolean hadProperties;
        synchronized (resourcesSync) {
            hadProperties = resourceProperties.remove(resourcePath) != null;
        }
        if (hadProperties) {
            flushMetadata();
        }
        return hadProperties;
    }

    protected void setResourceProperties(Map<String, Map<String, String>> resourceProperties) {
        synchronized (resourcesSync) {
            this.resourceProperties = resourceProperties;
        }
    }

    ////////////////////////////////////////////////////////
    // Realm

    @Override
    public boolean hasRealmPermission(@NotNull String permission) {
        return true;
    }

    @Override
    public boolean supportsRealmFeature(@NotNull String feature) {
        return true;
    }

    ////////////////////////////////////////////////////////
    // Misc

    public void dispose() {
        if (dataSourceRegistry != null) {
            dataSourceRegistry.dispose();
            dataSourceRegistry = null;
        }
        if (fileSystemManager != null) {
            fileSystemManager.close();
            fileSystemManager = null;
        }
    }

    public ProjectFormat getFormat() {
        return format;
    }

    protected void setFormat(ProjectFormat format) {
        this.format = format;
    }

    @NotNull
    private Path getMetadataFile() {
        return getMetadataPath().resolve(METADATA_STORAGE_FILE);
    }

    /**
     * For a change that must not stop halfway (the settings import and its undo).
     *
     * @throws DBException if the properties of the project's resources could not be read, so that they are not saved
     */
    public void checkCanSaveMetadata() throws DBException {
        loadMetadata();
        UnreadFiles.checkCanSave(getMetadataFile().toString());
    }

    protected void loadMetadata() {
        if (isInMemory()) {
            return;
        }
        ensureOpen();
        synchronized (resourcesSync) {
            if (resourceProperties != null) {
                return;
            }

            Path mdFile = getMetadataFile();
            WholeFileWriter.deleteLeftover(mdFile);
            if (fileExistsAndNonEmpty(mdFile)) {
                try {
                    resourceProperties = readMetadata(mdFile);
                    savedResourceProperties = copyResourceProperties(resourceProperties);
                } catch (Throwable e) {
                    UnreadFiles.add(mdFile.toString(), ModelMessages.settings_unread_scripts, e);
                }
            }
            if (resourceProperties == null) {
                resourceProperties = new TreeMap<>();
            }
        }
    }

    @NotNull
    private static Map<String, Map<String, String>> readMetadata(@NotNull Path mdFile) throws IOException {
        Map<String, Map<String, String>> resources = new TreeMap<>();
        try (JsonReader jsonReader = METADATA_GSON.newJsonReader(Files.newBufferedReader(mdFile, StandardCharsets.UTF_8))) {
            jsonReader.beginObject();
            while (jsonReader.hasNext()) {
                String topName = jsonReader.nextName();
                if ("resources".equals(topName)) {
                    jsonReader.beginObject();

                    while (jsonReader.hasNext()) {
                        String resourceName = jsonReader.nextName();
                        Map<String, String> resProperties = new HashMap<>();
                        jsonReader.beginObject();
                        while (jsonReader.hasNext()) {
                            String propName = jsonReader.nextName();
                            String propValue = jsonReader.nextString();
                            resProperties.put(propName, propValue);
                        }
                        jsonReader.endObject();
                        if (!resProperties.isEmpty()) {
                            resources.put(resourceName, resProperties);
                        }
                    }
                    jsonReader.endObject();
                }
            }

            jsonReader.endObject();
        }
        return resources;
    }

    @NotNull
    private static Map<String, Map<String, String>> copyResourceProperties(@NotNull Map<String, Map<String, String>> resources) {
        Map<String, Map<String, String>> copy = new TreeMap<>();
        resources.forEach((path, properties) -> copy.put(path, new LinkedHashMap<>(properties)));
        return copy;
    }

    /**
     * Takes over the resources that changed in the file since it was last read or written here. If one changed on both
     * sides, the change made here stays. A missing or empty file is no deletion of all resources.
     */
    private void takeOverMetadata(@NotNull Path mdFile) throws IOException {
        if (!fileExistsAndNonEmpty(mdFile)) {
            return;
        }
        Map<String, Map<String, String>> merged = readMetadata(mdFile);
        synchronized (resourcesSync) {
            Map<String, Map<String, String>> fileResources = copyResourceProperties(merged);
            Set<String> paths = new HashSet<>(resourceProperties.keySet());
            paths.addAll(savedResourceProperties.keySet());
            for (String path : paths) {
                Map<String, String> properties = resourceProperties.get(path);
                if (Objects.equals(properties, savedResourceProperties.get(path))) {
                    continue;
                }
                if (properties == null) {
                    merged.remove(path);
                } else {
                    merged.put(path, properties);
                }
            }
            savedResourceProperties = fileResources;
            resourceProperties = merged;
        }
    }

    protected void flushMetadata() {
        if (inMemory || UnreadFiles.refuseSave(getMetadataFile().toString())) {
            return;
        }
        synchronized (metadataSync) {
            if (metadataSyncJob == null) {
                metadataSyncJob = new ProjectSyncJob();
            }
            // if this is a web app, we want to wait the sync job
            if (DBWorkbench.getPlatform().getApplication().isMultiuser()) {
                metadataSyncJob.run(new VoidProgressMonitor());
            } else {
                metadataSyncJob.schedule(100);
            }
        }
    }

    @Override
    public String getRuntimeProperty(@NotNull String key) {
        return runtimeProperties.get(key);
    }

    @Override
    public void setRuntimeProperty(@NotNull String key, String value) {
        runtimeProperties.put(key, value);
    }

    @Override
    public String toString() {
        return getName();
    }

    private class ProjectSyncJob extends AbstractJob {
        private static final int RETRY_DELAY = 5000;
        // Another program may have the file for a moment; the user is told if it takes longer
        private static final int TRIES_BEFORE_NOTICE = 3;

        private int failedReads;

        ProjectSyncJob() {
            super("Project metadata sync");
        }

        @NotNull
        @Override
        protected IStatus run(@NotNull DBRProgressMonitor monitor) {
            setName("Project '" + BaseProjectImpl.this.getName() + "' sync job");

            synchronized (metadataSync) {
                Path mdFile = getMetadataFolder(true).resolve(METADATA_STORAGE_FILE);
                try {
                    takeOverMetadata(mdFile);
                    failedReads = 0;
                } catch (IOException | RuntimeException e) {
                    retryLater(mdFile, e);
                    return Status.OK_STATUS;
                }
                ContentUtils.makeFileBackup(mdFile);
                if (CommonUtils.isEmpty(resourceProperties) && !Files.exists(mdFile)) {
                    // Nothing to save and metadata file doesn't exist
                    return Status.OK_STATUS;
                }
                Map<String, Map<String, String>> resources;
                synchronized (resourcesSync) {
                    resources = copyResourceProperties(resourceProperties);
                }
                StringWriter mdWriter = new StringWriter();
                try (JsonWriter jsonWriter = METADATA_GSON.newJsonWriter(mdWriter)) {
                    jsonWriter.beginObject();

                    jsonWriter.name("resources");
                    jsonWriter.beginObject();
                    for (var resEntry : resources.entrySet()) {
                        jsonWriter.name(resEntry.getKey());
                        jsonWriter.beginObject();
                        Map<String, String> resProps = resEntry.getValue();
                        for (var propEntry : resProps.entrySet()) {
                            jsonWriter.name(propEntry.getKey());
                            jsonWriter.value(propEntry.getValue());
                        }
                        jsonWriter.endObject();
                    }
                    jsonWriter.endObject();

                    jsonWriter.endObject();
                    jsonWriter.flush();
                    WholeFileWriter.writeString(mdFile, mdWriter.toString());
                    synchronized (resourcesSync) {
                        savedResourceProperties = resources;
                    }
                } catch (IOException e) {
                    log.error("Error flushing project metadata", e);
                }
            }

            return Status.OK_STATUS;
        }

        /**
         * Writing without the file's content would lose what changed outside. What is to be saved stays in the memory.
         */
        private void retryLater(@NotNull Path mdFile, @NotNull Exception error) {
            failedReads++;
            if (failedReads == 1) {
                log.warn("Can't read " + mdFile + " before saving it. The save is tried again", error);
            } else if (failedReads == TRIES_BEFORE_NOTICE) {
                UnreadFiles.showNotSaved(NLS.bind(ModelMessages.settings_not_saved, ModelMessages.settings_unread_scripts), error);
            }
            schedule(RETRY_DELAY);
        }
    }

    @NotNull
    @Override
    public DBNModel getNavigatorModel() {
        // FIXME: It mustn't return null actually
        return null;
    }

    @Override
    public String getSecretSubjectId() {
        return "project/" + getId();
    }

    private boolean fileExistsAndNonEmpty(@NotNull Path path) {
        boolean fileNotEmpty = false;
        if (Files.exists(path)) {
            try {
                return Files.size(path) > 0;
            } catch (IOException e) {
                // Not a missing file: reading it tells what is wrong
                log.debug(e.getMessage(), e);
                return true;
            }
        }
        return fileNotEmpty;
    }

    // Called by model itself when some project-dependent entities change their state
    // E.g. when we save/load datasource registry
    // By default does nothing
    public void updateProjectNature() {

    }
}
