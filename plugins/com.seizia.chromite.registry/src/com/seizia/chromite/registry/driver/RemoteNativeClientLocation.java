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
package com.seizia.chromite.registry.driver;

import org.jkiss.code.NotNull;
import org.jkiss.dbeaver.DBException;
import com.seizia.chromite.model.connection.DBPDriver;
import com.seizia.chromite.model.connection.DBPNativeClientLocation;
import com.seizia.chromite.model.runtime.DBRProgressMonitor;
import com.seizia.chromite.registry.NativeClientDescriptor;
import com.seizia.chromite.registry.NativeClientDistributionDescriptor;

import java.io.File;

/**
 * A native client that the data source provider defines ({@code nativeClients} in the plugin.xml), in the drivers folder.
 *
 * 변경 이력:
 * - 2026-12-25 원격 저장소에서 내려받지 않음: 드라이버 폴더에 있는 파일이나 제품에 든 파일만 씀(작업 714,
 *   docs/chromite/swing-backup-restore.md "내려받는 클라이언트")
 */
public class RemoteNativeClientLocation implements DBPNativeClientLocation {
    private final NativeClientDescriptor clientDescriptor;
    private final DBPDriver driver;

    public RemoteNativeClientLocation(@NotNull NativeClientDescriptor clientDescriptor, @NotNull DBPDriver driver) {
        this.clientDescriptor = clientDescriptor;
        this.driver = driver;
    }

    @NotNull
    @Override
    public String getName() {
        return clientDescriptor.getId();
    }

    @NotNull
    @Override
    public File getPath() {
        NativeClientDistributionDescriptor distribution = clientDescriptor.findDistribution(driver);
        if (distribution != null) {
            File driversHome = DriverDescriptor.getCustomDriversHome().toFile();
            return new File(driversHome, distribution.getTargetPath());
        }
        return new File(getName());
    }

    @NotNull
    @Override
    public String getDisplayName() {
        return clientDescriptor.getLabel();
    }

    @Override
    public boolean validateFilesPresence(@NotNull DBRProgressMonitor progressMonitor) throws DBException, InterruptedException {
        NativeClientDistributionDescriptor distribution = clientDescriptor.findDistribution(driver);
        if (distribution != null) {
            return distribution.copyMissingFiles(progressMonitor, this);
        }
        return false;
    }

    @Override
    public String toString() {
        return "Remote: " + clientDescriptor.getId();
    }
}
