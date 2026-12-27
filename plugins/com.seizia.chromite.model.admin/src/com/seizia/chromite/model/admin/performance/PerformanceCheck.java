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
package com.seizia.chromite.model.admin.performance;

import org.jkiss.code.NotNull;

/**
 * What the report looks at. The tag of a summary row: the view opens the list of the check.
 *
 * 변경 이력:
 * - 2026-12-27 최초 작성 (작업 898, docs/chromite/performance-report.md)
 * - 2026-12-27 인덱스와 전체 읽기 (작업 898)
 */
public enum PerformanceCheck {
    /**
     * Its list is the Locks tab, not a grid of the report.
     */
    BLOCKED_SESSIONS(PerformanceMessages.perf_check_blocked),
    STATEMENTS(PerformanceMessages.perf_grid_statements),
    /**
     * SQL Server only: no other server advises indexes on its own.
     */
    SUGGESTED_INDEXES(PerformanceMessages.perf_grid_suggested),
    DUPLICATE_INDEXES(PerformanceMessages.perf_grid_duplicates),
    UNUSED_INDEXES(PerformanceMessages.perf_grid_unused),
    /**
     * The servers without {@link #SUGGESTED_INDEXES}.
     */
    FULL_SCANS(PerformanceMessages.perf_grid_scans);

    private final String title;

    PerformanceCheck(@NotNull String title) {
        this.title = title;
    }

    @NotNull
    public String getTitle() {
        return title;
    }

    /**
     * Id of the grid with the list ({@code AdminGrid#getId}).
     */
    @NotNull
    public String getGridId() {
        return name();
    }
}
