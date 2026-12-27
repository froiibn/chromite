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
package com.seizia.chromite.model.admin.alerts;

import com.seizia.chromite.model.DBPDataSourceContainer;
import org.jkiss.code.NotNull;

/**
 * The sessions of a server have come close to its limit, as the notice tells it.
 *
 * 설계: 화면 번들이 받는 값만 담는다.
 *
 * 변경 이력:
 * - 2026-12-27 최초 작성 (작업 816, docs/chromite/server-alerts.md)
 *
 * @param time   when they were counted
 * @param closed run when the user has closed the notice, or none could be shown
 */
public record SessionLimitAlert(
    @NotNull DBPDataSourceContainer container,
    long used,
    long limit,
    long time,
    @NotNull Runnable closed
) {
}
