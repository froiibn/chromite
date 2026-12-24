/*
 * DBeaver - Universal Database Manager
 * Copyright (C) 2010-2025 DBeaver Corp and others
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

import org.eclipse.core.runtime.FileLocator;
import org.eclipse.core.runtime.IConfigurationElement;
import org.jkiss.code.NotNull;
import org.jkiss.dbeaver.DBException;
import com.seizia.chromite.Log;
import com.seizia.chromite.model.connection.DBPDriver;
import com.seizia.chromite.model.connection.DBPNativeClientLocation;
import com.seizia.chromite.model.runtime.DBRProgressMonitor;
import com.seizia.chromite.model.runtime.OSDescriptor;
import com.seizia.chromite.registry.driver.DriverUtils;
import com.seizia.chromite.utils.ContentUtils;

import java.io.*;
import java.net.URL;
import java.util.*;

/**
 * The files of a native client for one operating system and the folder they are used from.
 *
 * 설계: Chromite는 클라이언트를 내려받지 않는다. 정의는 전에 받아 둔 클라이언트(드라이버 폴더의 {@code clients/})를 쓰는 연결이 그대로 백업·복원하도록
 * 남긴다({@link #isAvailable}, docs/chromite/swing-backup-restore.md "내려받는 클라이언트").
 *
 * 변경 이력:
 * - 2026-12-25 파일 원본(DBeaver 서버)에서 내려받기를 지움(작업 714)
 */
public class NativeClientDistributionDescriptor {
    private static final Log log = Log.getLog(NativeClientDistributionDescriptor.class);

    private final List<NativeClientFileDescriptor> files = new ArrayList<>();
    private final Set<String> supportedDrivers = new HashSet<>();
    private OSDescriptor os;
    private String targetPath;
    private String resourcePath;

    public NativeClientDistributionDescriptor(IConfigurationElement config) {
        String osName = config.getAttribute(RegistryConstants.ATTR_OS);
        this.os = osName == null ? null : new OSDescriptor(
            osName,
            config.getAttribute(RegistryConstants.ATTR_ARCH));

        this.targetPath = config.getAttribute("targetPath");
        this.resourcePath = config.getAttribute("resourcePath");
        for (IConfigurationElement fileElement : config.getChildren("file")) {
            if (DriverUtils.matchesBundle(fileElement)) {
                this.files.add(new NativeClientFileDescriptor(fileElement));
            }
        }
        for (IConfigurationElement element : config.getChildren(RegistryConstants.TAG_DRIVER)) {
            supportedDrivers.add(element.getAttribute(RegistryConstants.ATTR_ID));
        }
    }

    public OSDescriptor getOs() {
        return os;
    }

    public boolean supports(@NotNull DBPDriver driver) {
        return supportedDrivers.isEmpty() || supportedDrivers.contains(driver.getId());
    }

    public String getTargetPath() {
        return targetPath;
    }

    public String getResourcePath() {
        return resourcePath;
    }

    /**
     * Whether the client can be used on this computer: every file is in the client folder or comes with the product.
     */
    public boolean isAvailable(@NotNull File clientFolder) {
        for (NativeClientFileDescriptor file : files) {
            if (!new File(clientFolder, file.getName()).exists()
                && DataSourceProviderRegistry.getInstance().findResourceURL(resourcePath + "/" + file.getName()) == null
            ) {
                return false;
            }
        }
        return true;
    }

    /**
     * Copies the client files that come with the product and are not in the client folder yet.
     */
    public boolean copyMissingFiles(DBRProgressMonitor monitor, DBPNativeClientLocation location) throws DBException, InterruptedException {
        File targetPath = location.getPath();
        List<NativeClientFileDescriptor> missingFiles = new ArrayList<>();
        for (NativeClientFileDescriptor file : files) {
            String fileName = file.getName();
            File targetFile = new File(targetPath, fileName);
            if (!targetFile.exists()) {
                missingFiles.add(file);
            }
        }

        if (missingFiles.isEmpty()) {
            return true;
        }

        if (!targetPath.exists()) {
            if (!targetPath.mkdirs()) {
                throw new DBException("Can't create target folder '" + targetPath.getAbsolutePath() + "'");
            }
        }
        for (NativeClientFileDescriptor file : missingFiles) {
            if (monitor.isCanceled()) {
                throw new InterruptedException();
            }
            String fileName = file.getName();
            File targetFile = new File(targetPath, fileName);

            String localResourcePath = resourcePath + "/" + file.getName();

            {
                // Try to extract local resource file
                URL url = DataSourceProviderRegistry.getInstance().findResourceURL(localResourcePath);
                if (url != null) {
                    try {
                        url = FileLocator.toFileURL(url);
                        File localFile = new File(url.getFile());
                        if (localFile.exists()) {
                            try (InputStream is = new FileInputStream(localFile)) {
                                try (OutputStream os = new FileOutputStream(targetFile)) {
                                    ContentUtils.copyStreams(is, localFile.length(), os, monitor);
                                }
                                continue;
                            } catch (IOException e) {
                                if (targetFile.exists()) {
                                    if (!targetFile.delete()) {
                                        log.debug("Error deleting client file '" + targetFile.getAbsolutePath() + "'");
                                    }
                                }
                                log.debug("IO error copying resource file '" + localResourcePath + "'", e);
                            }
                        }
                    } catch (IOException ex) {
                        log.debug("Error locating resource file '" + localResourcePath + "'", ex);
                    }
                }
            }
            throw new DBException("Client file '" + targetFile.getAbsolutePath() + "' not found");
        }
        return true;
    }

    @Override
    public String toString() {
        return os.toString();
    }
}
