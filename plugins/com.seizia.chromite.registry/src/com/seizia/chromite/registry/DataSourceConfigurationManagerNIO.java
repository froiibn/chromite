/*
 * DBeaver - Universal Database Manager
 * Copyright (C) 2010-2024 DBeaver Corp and others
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

import org.jkiss.code.NotNull;
import org.jkiss.code.Nullable;
import com.seizia.chromite.Log;
import com.seizia.chromite.model.DBPDataSourceConfigurationStorage;
import com.seizia.chromite.model.app.DBPProject;
import com.seizia.chromite.model.app.DBPDataSourceRegistry;
import com.seizia.chromite.model.security.ChromiteSecureStorage;
import com.seizia.chromite.utils.ContentUtils;
import com.seizia.chromite.utils.WholeFileWriter;
import org.jkiss.dbeaver.DBException;

import java.io.IOException;
import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.NoSuchFileException;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.Stream;

/**
 * Configuration files manager on FS
 *
 * 변경 이력:
 * - 2026-11-07 프로젝트 폴더의 옛 XML 연결 설정({@code .chromite-data-sources*.xml}) 읽기를 지움. 내부 이름 변경(#59)으로
 *   찾는 이름이 어떤 빌드도 쓰지 않는 이름이 됐다(docs/chromite/internal-rename.md "사용자 데이터 이전")
 * - 2026-12-26 자격 증명의 읽기와 쓰기를 직렬화기에서 옮겨 옴: 회사 정책의 연결({@link CompanyPolicyConnections})이 달리 한다
 *   (작업 740, docs/chromite/company-policy.md "회사가 주는 연결")
 * - 2026-12-29 쓰다가 끊겨도 옛 파일이나 새 파일이 온전하게 {@link WholeFileWriter}로 씀 (작업 1207, docs/chromite/settings-files.md)
 * - 2026-12-29 연결 파일 없이 남은 비밀번호({@link #getPasswordsWithoutFile}). 프로젝트 폴더가 없으면 연결이 없는 것이 아니라 읽지 못한 것으로 봄
 *   (작업 1217, docs/chromite/connection-files.md)
 * - 2026-12-29 옆에 다시 놓인 예전 자격 증명 파일을 알아봄 (작업 1218, docs/chromite/connection-files.md "밖에서 바뀐 파일")
 */
public class DataSourceConfigurationManagerNIO implements DataSourceConfigurationManager {

    private static final Log log = Log.getLog(DataSourceConfigurationManagerNIO.class);

    @NotNull
    private final DBPProject project;

    public DataSourceConfigurationManagerNIO(@NotNull DBPProject project) {
        this.project = project;
    }

    private Path getConfigurationPath(boolean create) {
        return project.getMetadataFolder(create);
    }

    @Override
    public boolean isReadOnly() {
        return false;
    }

    @Override
    public boolean isSecure() {
        return false;
    }

    @Override
    public List<DBPDataSourceConfigurationStorage> getConfigurationStorages() {
        List<DBPDataSourceConfigurationStorage> storages = new ArrayList<>();
        Path metadataFolder = project.getMetadataFolder(false);
        if (Files.exists(metadataFolder)) {
            try (Stream<Path> list = Files.list(metadataFolder)) {
                List<Path> mdFiles = list
                    .filter(path -> !Files.isDirectory(path) && Files.exists(path))
                    .toList();
                for (Path res : mdFiles) {
                    String fileName = res.getFileName().toString();
                    if (fileName.startsWith(DataSourceRegistry.MODERN_CONFIG_FILE_PREFIX) &&
                        fileName.endsWith(DataSourceRegistry.MODERN_CONFIG_FILE_EXT))
                    {
                        storages.add(new DataSourceFileStorage(res, fileName.equals(DataSourceRegistry.MODERN_CONFIG_FILE_NAME)));
                    }
                }
            } catch (IOException e) {
                log.error("Error during project files read", e);
            }
        }
        if (storages.isEmpty()) {
            storages.add(
                new DataSourceFileStorage(
                    metadataFolder.resolve(DataSourceRegistry.MODERN_CONFIG_FILE_NAME), true));
        }
        return storages;
    }

    @Override
    public InputStream readConfiguration(@NotNull String name, Collection<String> dataSourceIds) throws IOException {
        Path path = getConfigurationPath(false).resolve(name);
        WholeFileWriter.deleteLeftover(path);
        if (Files.notExists(path)) {
            if (Files.notExists(project.getAbsolutePath())) {
                // A drive that is not there now: the file may be on it
                throw new NoSuchFileException(project.getAbsolutePath().toString());
            }
            return null;
        }
        return Files.newInputStream(path);
    }

    @Override
    public void writeConfiguration(@NotNull String name, @Nullable byte[] data) throws IOException {
        Path configFile = getConfigurationPath(true).resolve(name);
        ContentUtils.makeFileBackup(configFile);

        if (data == null || data.length == 0) {
            if (Files.exists(configFile)) {
                try {
                    Files.delete(configFile);
                } catch (IOException e) {
                    log.debug("Error deleting file " + configFile.toAbsolutePath(), e);
                }
            }
        } else {
            WholeFileWriter.write(configFile, data);
        }
    }

    /**
     * The data source and profile IDs that passwords are saved for while the default connection file is missing. Empty when
     * the file is there, and for a folder Chromite has not used yet (a new project in the place of an old one).
     */
    @NotNull
    Set<String> getPasswordsWithoutFile() {
        Path folder = project.getMetadataFolder(false);
        Path file = folder.resolve(DataSourceRegistry.MODERN_CONFIG_FILE_NAME);
        if (!Files.notExists(file) || !Files.exists(folder.resolve(ChromiteSecureStorage.STATE_FILE))) {
            return Set.of();
        }
        try {
            Map<String, Map<String, Map<String, String>>> credentials = loadCredentials(new DataSourceFileStorage(file, true));
            return credentials == null ? Set.of() : Set.copyOf(credentials.keySet());
        } catch (DBException e) {
            // Then they are not overwritten either (ProjectCredentialsStorage.save)
            log.debug("Can't read the passwords saved without a connection file", e);
            return Set.of();
        }
    }

    /**
     * Reads the credentials of a storage from the OS secure storage (an old file is moved there).
     *
     * @return data source ID, node, property; null when there are none
     */
    @Nullable
    Map<String, Map<String, Map<String, String>>> loadCredentials(@NotNull DBPDataSourceConfigurationStorage storage) throws DBException {
        return ProjectCredentialsStorage.load(project.getMetadataFolder(false), getCredentialsName(storage));
    }

    void saveCredentials(
        @NotNull DBPDataSourceConfigurationStorage storage,
        @NotNull Map<String, Map<String, Map<String, String>>> credentials
    ) throws DBException {
        ProjectCredentialsStorage.save(project.getMetadataFolder(false), getCredentialsName(storage), credentials);
    }

    /**
     * The credentials without moving an old credentials file into the secure storage.
     */
    @Nullable
    Map<String, Map<String, Map<String, String>>> previewCredentials(@NotNull DBPDataSourceConfigurationStorage storage) throws DBException {
        return ProjectCredentialsStorage.preview(project.getMetadataFolder(false), getCredentialsName(storage));
    }

    /**
     * Whether an old credentials file was put next to the connection file since the credentials were read.
     */
    boolean isCredentialsFileChanged(@NotNull DBPDataSourceConfigurationStorage storage) throws DBException {
        return ProjectCredentialsStorage.isFileChanged(project.getMetadataFolder(false), getCredentialsName(storage));
    }

    /**
     * The data source and profile IDs that get a login from an old credentials file when it is read.
     *
     * @throws DBException if the file can't be read
     */
    @NotNull
    Set<String> findNewLogins(@NotNull DBPDataSourceConfigurationStorage storage) throws DBException {
        return ProjectCredentialsStorage.findNewLogins(project.getMetadataFolder(false), getCredentialsName(storage));
    }

    @NotNull
    static String getCredentialsName(@NotNull DBPDataSourceConfigurationStorage storage) {
        return DBPDataSourceRegistry.CREDENTIALS_CONFIG_FILE_PREFIX + storage.getStorageSubId() + DBPDataSourceRegistry.CREDENTIALS_CONFIG_FILE_EXT;
    }
}
