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

package com.seizia.chromite.utils;

import org.jkiss.code.NotNull;

/**
 * Addresses of the online help pages.
 *
 * 변경 이력:
 * - 2026-12-25 부르는 곳이 없던 Team Edition·GitHub 위키 주소와 앵커를 받는 메서드를 지움(작업 701, docs/chromite/telemetry.md)
 */
public class HelpUtils {

    public static final String GLOBAL_HELP_PREFIX = "https://dbeaver.com/docs/dbeaver/";

    @NotNull
    public static String getHelpExternalReference(@NotNull String topicId) {
        return GLOBAL_HELP_PREFIX + topicId;
    }

}
