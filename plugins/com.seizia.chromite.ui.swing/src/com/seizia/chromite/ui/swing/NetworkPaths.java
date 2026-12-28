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
package com.seizia.chromite.ui.swing;

import com.seizia.chromite.model.ai.tools.AgentArgs;
import com.seizia.chromite.utils.RuntimeUtils;
import com.sun.jna.platform.win32.Kernel32;
import com.sun.jna.platform.win32.WinBase;
import org.jkiss.code.NotNull;

/**
 * Tells a path that leads to another computer without looking at the file.
 *
 * 설계: Windows는 다른 컴퓨터의 경로를 보기만 해도 이 PC의 계정으로 그 컴퓨터에 로그인한다. 그래서 파일에서 온 경로는 사용자가 연결하기 전에
 * 열어 보지 않는다. 공유 경로는 글로 알아보고(Agent와 같은 규칙), 연결된 네트워크 드라이브는 Windows가 이 PC에 적어 둔 드라이브 종류로 안다.
 * 이 물음은 드라이브를 열지 않는다. 폴더 안의 연결 지점이 다른 컴퓨터로 이어지는 것은 열어 봐야 알 수 있어 가려내지 못한다.
 *
 * 변경 이력:
 * - 2026-12-29 최초 작성 (작업 1177, docs/chromite/settings-transfer.md "직접 골라야 하는 항목")
 */
final class NetworkPaths {

    private NetworkPaths() {
    }

    static boolean isNetwork(@NotNull String path) {
        String text = path.strip();
        if (AgentArgs.isNetworkPath(text)) {
            return true;
        }
        return RuntimeUtils.isWindows() && text.length() > 1 && text.charAt(1) == ':' && Character.isLetter(text.charAt(0))
            && Kernel32.INSTANCE.GetDriveType(text.substring(0, 2) + '\\') == WinBase.DRIVE_REMOTE;
    }
}
