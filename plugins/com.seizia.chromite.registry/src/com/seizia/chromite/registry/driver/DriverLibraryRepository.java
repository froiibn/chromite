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
package com.seizia.chromite.registry.driver;

import org.eclipse.core.runtime.IConfigurationElement;
import org.jkiss.code.NotNull;
import org.jkiss.code.Nullable;
import com.seizia.chromite.model.connection.DBPDriverLibrary;
import com.seizia.chromite.model.runtime.DBRProgressMonitor;

/**
 * A driver file of the file sources ({@code ui.drivers.sources}), {@code repo:/} and its path.
 *
 * 설계: Chromite의 드라이버 정의에는 {@code repo:/} 항목이 없다. 전에 복사한 드라이버의 저장된 설정에만 남아 있다. 파일 원본이 비어 있으면(기본값)
 * 내려받을 곳이 없으므로 로컬 파일로 다룬다: 전에 받아 둔 파일은 같은 폴더에서 찾고, 없으면 내려받을지 묻지 않는다.
 *
 * 변경 이력:
 * - 2026-12-25 파일 원본이 있을 때만 내려받는 파일로 본다({@link #isDownloadable()}, 작업 714,
 *   docs/chromite/drivers.md "사용자가 추가하는 드라이버 파일")
 */
public class DriverLibraryRepository extends DriverLibraryLocal
{
    public static final String PATH_PREFIX = "repo:/";

    public DriverLibraryRepository(@NotNull DriverDescriptor driver, @NotNull FileType type, @NotNull String path) {
        super(driver, type, path);
    }

    public DriverLibraryRepository(@NotNull DriverDescriptor driver, @NotNull IConfigurationElement config) {
        super(driver, config);
    }

    private DriverLibraryRepository(@NotNull DriverDescriptor driver, @NotNull DriverLibraryRepository copyFrom) {
        super(driver, copyFrom);
    }

    @NotNull
    @Override
    public DBPDriverLibrary copyLibrary(@NotNull DriverDescriptor driverDescriptor) {
        return new DriverLibraryRepository(driver, this);
    }

    @Override
    public boolean isDownloadable()
    {
        return !DriverDescriptor.getDriversPrimarySource().isEmpty();
    }

    @Override
    protected String getLocalFilePath() {
        return path.substring(PATH_PREFIX.length());
    }

    @Nullable
    @Override
    public String getExternalURL(@NotNull DBRProgressMonitor monitor) {
        String localPath = getLocalFilePath();
        String primarySource = DriverDescriptor.getDriversPrimarySource();
        if (!primarySource.endsWith("/") && !localPath.startsWith("/")) {
            primarySource += '/';
        }
        return primarySource + localPath;
    }



}
