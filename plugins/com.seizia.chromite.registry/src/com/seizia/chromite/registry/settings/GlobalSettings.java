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

package com.seizia.chromite.registry.settings;

import org.jkiss.code.NotNull;
import org.jkiss.code.Nullable;
import com.seizia.chromite.Log;
import com.seizia.chromite.runtime.DBWorkbench;
import com.seizia.chromite.utils.WholeFileWriter;

import java.io.IOException;
import java.io.Reader;
import java.io.StringWriter;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Properties;

/**
 * GlobalSettings
 *
 * Change history:
 * - 2026-12-19 The comment line written at the top of the file names Chromite instead of the upstream product. The file is read
 *   only through Properties.load, which skips comments (docs/chromite/branding.md).
 * - 2026-12-29 The file is written with {@link WholeFileWriter}, so an interrupted write leaves the old or the new file whole
 *   (docs/chromite/settings-files.md).
 */
public class GlobalSettings {

    private static final String CHROMITE_CONFIG_FILE = "global-settings.ini";

    private static final Log log = Log.getLog(GlobalSettings.class);

    private static GlobalSettings instance;

    private Properties properties;

    public static synchronized GlobalSettings getInstance() {
        if (instance == null) {
            instance = new GlobalSettings();
        }
        return instance;
    }

    public synchronized String getGlobalProperty(@NotNull String key) {
        loadProperties();
        return properties.getProperty(key);
    }

    public synchronized void setGlobalProperty(@NotNull String key, @Nullable String value) {
        loadProperties();

        if (value != null) {
            properties.setProperty(key, value);
        } else {
            properties.remove(key);
        }

        saveProperties();
    }

    private void loadProperties() {
        if (properties != null) {
            return;
        }
        properties = new Properties();

        final Path file = getPropertiesFile();
        WholeFileWriter.deleteLeftover(file);

        try {
            if (Files.exists(file)) {
                try (Reader reader = Files.newBufferedReader(file)) {
                    properties.load(reader);
                }
            }
        } catch (IOException e) {
            log.error("Error loading global properties", e);
        }
    }

    @NotNull
    private static Path getPropertiesFile() {
        return DBWorkbench.getPlatform().getGlobalConfigurationFile(CHROMITE_CONFIG_FILE);
    }

    private void saveProperties() {
        if (properties == null) {
            properties = new Properties();
        }
        try {
            final Path file = getPropertiesFile();
            // Ensure the config directory exists
            Files.createDirectories(file.getParent());

            StringWriter writer = new StringWriter();
            properties.store(writer, "Chromite configuration");
            WholeFileWriter.writeString(file, writer.toString());
        } catch (IOException e) {
            log.error("Error saving global properties", e);
        }
    }


}
