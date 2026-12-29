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

import org.jkiss.code.NotNull;
import org.jkiss.code.Nullable;
import org.jkiss.dbeaver.DBException;
import com.seizia.chromite.model.DBConfigurationController;
import com.seizia.chromite.utils.ContentUtils;
import com.seizia.chromite.utils.WholeFileWriter;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;

/**
 * Local configuration controller. Keeps files on hard drive.
 *
 * 변경 이력:
 * - 2026-12-29 쓰다가 끊겨도 옛 파일이나 새 파일이 온전하게 {@link WholeFileWriter}로 씀 (작업 1207, docs/chromite/settings-files.md)
 * - 2026-12-29 {@link #replaceUnreadFile}: 읽지 못한 파일을 설정 가져오기로 바꿀 때 하루 한 번의 백업을 만들지 않음. 손상된 파일이 온전한
 *   백업을 바꿨다 (작업 1292, docs/chromite/settings-files.md "하루 한 번의 백업")
 */
public class LocalConfigurationController implements DBConfigurationController {

    protected final Path configFolder;
    private Path legacyConfigFolder;

    public LocalConfigurationController(@NotNull Path configFolder) {
        this.configFolder = configFolder;
    }

    public void setLegacyConfigFolder(@NotNull Path legacyConfigFolder) {
        this.legacyConfigFolder = legacyConfigFolder;
    }

    @Nullable
    @Override
    public String loadConfigurationFile(@NotNull String filePath) throws DBException {
        Path localPath = configFolder.resolve(filePath);
        if (!localPath.normalize().startsWith(configFolder)) {
            throw new DBException("Invalid configuration path");
        }

        WholeFileWriter.deleteLeftover(localPath);

        if (!Files.exists(localPath)) {
            // Try to get it from legacy location
            if (legacyConfigFolder != null) {
                localPath = legacyConfigFolder.resolve(filePath);
            }
            if (!Files.exists(localPath)) {
                return null;
            }
        }
        try {
            return Files.readString(localPath, StandardCharsets.UTF_8);
        } catch (IOException e) {
            throw new DBException("Error reading configuration file '" + filePath + "'", e);
        }
    }

    @Override
    public void saveConfigurationFile(@NotNull String filePath, @NotNull String data) throws DBException {
        write(filePath, data, true);
    }

    /**
     * Saves a file whose content could not be read: it is no backup, and must not replace the last good one.
     */
    void replaceUnreadFile(@NotNull String filePath, @NotNull String data) throws DBException {
        write(filePath, data, false);
    }

    private void write(@NotNull String filePath, @NotNull String data, boolean backup) throws DBException {
        Path localPath = configFolder.resolve(filePath);
        if (!localPath.normalize().startsWith(configFolder)) {
            throw new DBException("Invalid configuration path '" + localPath + "'");
        }
        try {
            Path localFolder = localPath.getParent();
            if (!Files.exists(localFolder)) {
                Files.createDirectories(localFolder);
            }
            if (backup && Files.exists(localPath)) {
                ContentUtils.makeFileBackup(localPath);
            }
            WholeFileWriter.writeString(localPath, data);
        } catch (IOException e) {
            throw new DBException("Error writing configuration file '" + filePath + "'", e);
        }
    }
}
