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
package com.seizia.chromite.ext.athena.model;

import org.jkiss.code.NotNull;
import com.seizia.chromite.model.connection.DBPDriver;

/**
 * 설계: 드라이버의 버전은 연결하기 전에 정해야 해서 드라이버의 ID로 정한다. 복사한 드라이버도 원본의 ID에 맞는다.
 *
 * 변경 이력:
 * - 2026-12-28 Chromite: 복사한 이전 드라이버도 이전 드라이버로 봄 (작업 954, docs/chromite/driver-copies.md)
 */
public class AthenaUtils {

    private static final String DRIVER_LEGACY = "aws_athena_jdbc_legacy";

    /**
     * The driver of version 2 and copies of it: the properties have other names in version 3.
     */
    public static boolean isLegacyDriver(@NotNull DBPDriver driver) {
        return driver.matchesId(DRIVER_LEGACY);
    }

}
