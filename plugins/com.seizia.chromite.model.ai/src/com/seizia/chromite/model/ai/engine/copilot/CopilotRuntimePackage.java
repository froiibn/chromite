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
package com.seizia.chromite.model.ai.engine.copilot;

import com.seizia.chromite.utils.RuntimeUtils;
import org.jkiss.code.NotNull;
import org.jkiss.code.Nullable;

/**
 * The GitHub Copilot runtime of one platform as published on Maven Central: where it is, how large it is and what it must hash to.
 *
 * 설계:
 * <ul>
 *     <li>버전, 크기, SHA-256을 코드에 고정한다. 내려받은 파일이 이 값과 다르면 쓰지 않으므로, 저장소나 중간의 프록시가 다른 파일을 주어도
 *     실행되지 않는다. 실행 파일의 버전은 SDK 번들({@code com.seizia.chromite.bundle.copilot}의 {@code copilot.sdk.version})과 같아야 한다.
 *     SDK와 실행 파일은 같은 버전끼리만 맞는다고 공개되므로 둘을 함께 올린다.</li>
 *     <li>제품이 나오는 두 플랫폼(Windows x64, macOS arm64)만 있다. 다른 플랫폼에서는 {@link #current()}가 null이고 제공자를 쓸 수 없다.</li>
 * </ul>
 *
 * 변경 이력:
 * - 2026-12-25 최초 작성 (작업 36, docs/chromite/copilot-provider.md "실행 파일 내려받기")
 */
public record CopilotRuntimePackage(
    @NotNull String classifier,
    @NotNull String url,
    long size,
    @NotNull String sha256
) {
    public static final String VERSION = "2.0.16"; //$NON-NLS-1$
    /** Host the file comes from, as named in the question before the download. */
    public static final String SOURCE = "repo1.maven.org"; //$NON-NLS-1$
    /** The terms of the runtime, linked in the question before the download. */
    public static final String LICENSE_URL = "https://github.com/github/copilot-cli/blob/main/LICENSE.md"; //$NON-NLS-1$

    private static final String BASE_URL = "https://" + SOURCE + "/maven2/com/microsoft/copilot-sdk-runtime/"; //$NON-NLS-1$ //$NON-NLS-2$

    private static final CopilotRuntimePackage WINDOWS_X64 = published("win32-x64", 95_801_897L, //$NON-NLS-1$
        "3ef82d64ba15998929fee7883e19af379fa1ce355ba402c8e74b84028e1e8393"); //$NON-NLS-1$
    private static final CopilotRuntimePackage MACOS_ARM64 = published("darwin-arm64", 104_016_244L, //$NON-NLS-1$
        "eebafdcdf9fc679d13de0f2600088e7c6663c079645e2fdb480fefd9b2de2735"); //$NON-NLS-1$

    @NotNull
    private static CopilotRuntimePackage published(@NotNull String classifier, long size, @NotNull String sha256) {
        return new CopilotRuntimePackage(
            classifier,
            BASE_URL + VERSION + "/copilot-sdk-runtime-" + VERSION + "-" + classifier + ".jar", //$NON-NLS-1$ //$NON-NLS-2$ //$NON-NLS-3$
            size,
            sha256);
    }

    /**
     * The package for this computer, or null when the provider is not available on it.
     */
    @Nullable
    public static CopilotRuntimePackage current() {
        if (RuntimeUtils.isWindows() && RuntimeUtils.isOSArchAMD64()) {
            return WINDOWS_X64;
        }
        if (RuntimeUtils.isMacOS() && RuntimeUtils.isOSArchAArch64()) {
            return MACOS_ARM64;
        }
        return null;
    }

    /**
     * Download size in megabytes (10^6 bytes), rounded.
     */
    public long sizeInMegabytes() {
        return Math.round(size / 1e6);
    }
}
