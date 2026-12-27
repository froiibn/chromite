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

import com.seizia.chromite.model.admin.AdminGrid;
import com.seizia.chromite.model.admin.space.SpaceColumn;
import org.jkiss.code.NotNull;
import org.jkiss.code.Nullable;

import java.util.List;

/**
 * The performance of a server, read once.
 *
 * @param grids     the summary first, then the list of each check
 * @param databases databases (Oracle: schemas) the report can look into, empty when it always covers what the connection sees
 * @param database  the one it looked into, or null
 * @param source    where the statements come from; null when the server has one place
 *
 * 변경 이력:
 * - 2026-12-27 최초 작성 (작업 898, docs/chromite/performance-report.md)
 * - 2026-12-27 {@link #holdsRecordedSql}: Agent가 값을 가릴 열 (작업 899)
 */
public record PerformanceReport(
    @NotNull List<AdminGrid> grids,
    @NotNull List<String> databases,
    @Nullable String database,
    @Nullable StatementSource source
) {

    /**
     * What to read.
     *
     * @param database one of {@link PerformanceReport#databases}, or null: that of the session
     * @param source   null = the plan cache, or the Query Store when the login may not read the plan cache
     * @param limit    rows of a list; the summary still counts all of them
     */
    public record Request(@Nullable String database, @Nullable StatementSource source, @NotNull StatementOrder order, int limit) {
    }

    /**
     * The tag of a row with a statement to open: one the server ran, or a script the report wrote.
     *
     * @param database database (Oracle: schema) the statement ran in, or null if unknown
     */
    public record Statement(@Nullable String database, @NotNull String text) {
    }

    /**
     * Whether a column holds SQL that the server recorded, whose literals are values of the user's data.
     */
    public static boolean holdsRecordedSql(@NotNull SpaceColumn column) {
        return column.label().equals(PerformanceMessages.perf_col_statement)
            || column.label().equals(PerformanceMessages.perf_col_filter_predicate);
    }
}
