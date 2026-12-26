/*
 * Chromite - Database Workbench
 * Copyright (C) 2026 Chromite contributors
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

import com.seizia.chromite.Log;
import com.seizia.chromite.model.connection.DBPCompanyPolicy;
import com.seizia.chromite.utils.RuntimeUtils;
import com.sun.jna.platform.win32.Advapi32Util;
import com.sun.jna.platform.win32.WinReg;
import org.jkiss.code.NotNull;
import org.jkiss.code.Nullable;

import java.nio.file.Path;

/**
 * Where this computer keeps the company policy ({@link DBPCompanyPolicy}).
 *
 * 설계: 자리는 하나이고 사용자가 바꿀 수 없어야 한다. Windows의 공용 데이터 폴더를 환경 변수({@code %ProgramData%})로 물으면 바꾼 환경으로
 * Chromite를 시작해 정책을 피할 수 있고, 셸의 폴더 함수도 {@code %SystemDrive%}를 그 프로세스의 환경으로 푼다. 그래서 관리자만 고칠 수 있는
 * 레지스트리(HKLM)의 값과 Windows 폴더의 드라이브로 자리를 정한다.
 *
 * 변경 이력:
 * - 2026-12-26 최초 작성 (작업 738, docs/chromite/company-policy.md "파일의 자리")
 */
public final class CompanyPolicyFile {

    private static final Log log = Log.getLog(CompanyPolicyFile.class);

    private static final String FILE_NAME = "policy.json"; //$NON-NLS-1$
    private static final String FOLDER_NAME = "Chromite"; //$NON-NLS-1$
    private static final Path MAC_FOLDER = Path.of("/Library/Application Support"); //$NON-NLS-1$

    private static final String WINDOWS_KEY = "SOFTWARE\\Microsoft\\Windows NT\\CurrentVersion"; //$NON-NLS-1$
    private static final String PROFILES_KEY = WINDOWS_KEY + "\\ProfileList"; //$NON-NLS-1$
    private static final String SYSTEM_DRIVE = "%SystemDrive%"; //$NON-NLS-1$

    private CompanyPolicyFile() {
    }

    /**
     * Reads the policy of this run. Before connections, connection types and the Chromite Agent.
     */
    public static void load() {
        Path file = getPath();
        if (file != null) {
            DBPCompanyPolicy.load(file);
        }
    }

    @Nullable
    private static Path getPath() {
        if (RuntimeUtils.isMacOS()) {
            return MAC_FOLDER.resolve(FOLDER_NAME).resolve(FILE_NAME);
        }
        return RuntimeUtils.isWindows() ? Path.of(getProgramData(), FOLDER_NAME, FILE_NAME) : null;
    }

    @NotNull
    private static String getProgramData() {
        String drive = "C:"; //$NON-NLS-1$
        try {
            drive = Advapi32Util.registryGetStringValue(WinReg.HKEY_LOCAL_MACHINE, WINDOWS_KEY, "SystemRoot").substring(0, 2); //$NON-NLS-1$
            // The value as it is stored: the variable is not resolved with the environment of this process
            String folder = Advapi32Util.registryGetExpandableStringValue(WinReg.HKEY_LOCAL_MACHINE, PROFILES_KEY, "ProgramData") //$NON-NLS-1$
                .replace(SYSTEM_DRIVE, drive);
            if (folder.indexOf('%') < 0) {
                return folder;
            }
            log.warn("Unexpected program data folder: " + folder);
        } catch (RuntimeException | LinkageError e) {
            log.warn("Can't read the program data folder", e);
        }
        return drive + "\\ProgramData"; //$NON-NLS-1$
    }
}
