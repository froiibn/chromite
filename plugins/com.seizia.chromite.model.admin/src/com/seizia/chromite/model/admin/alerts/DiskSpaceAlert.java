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
 * What the disk space alert tells: the volume or tablespace that is running out of space.
 *
 * 설계: 화면 번들이 받는 값만 담는다.
 *
 * 변경 이력:
 * - 2026-12-28 최초 작성 (작업 816, docs/chromite/server-alerts.md)
 *
 * @param tablespace whether the place is a tablespace, otherwise a volume
 * @param free       bytes
 * @param size       bytes the volume has, or the tablespace can have
 * @param others     further places that are as full
 * @param time       when they were read
 * @param closed     to be called when the user closes the notice
 */
public record DiskSpaceAlert(
    @NotNull DBPDataSourceContainer container,
    @NotNull String place,
    boolean tablespace,
    long free,
    long size,
    int others,
    long time,
    @NotNull Runnable closed
) {
}
