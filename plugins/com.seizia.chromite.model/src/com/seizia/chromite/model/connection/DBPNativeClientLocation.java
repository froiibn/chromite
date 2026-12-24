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

package com.seizia.chromite.model.connection;

import org.jkiss.code.NotNull;
import com.seizia.chromite.model.DBPNamedObject;

import java.io.File;

/**
 * Native client home descriptor
 *
 * 변경 이력:
 * - 2026-12-25 처음 쓸 때 파일을 내려받던 {@code validateFilesPresence}를 지움: 클라이언트는 모두 이 컴퓨터의 폴더다(작업 714,
 *   docs/chromite/swing-backup-restore.md "로컬 클라이언트")
 */
public interface DBPNativeClientLocation extends DBPNamedObject {

    @NotNull
    File getPath();

    @NotNull
    String getDisplayName();

}
