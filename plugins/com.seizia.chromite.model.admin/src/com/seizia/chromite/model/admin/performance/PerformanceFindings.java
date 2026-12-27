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
import org.eclipse.osgi.util.NLS;
import org.jkiss.code.NotNull;
import org.jkiss.code.Nullable;

import java.util.ArrayList;
import java.util.List;

/**
 * The answer of one check while it is read: the list, and what a reader needs to know to trust it.
 *
 * 설계: 빈 목록은 "문제가 없다"로 읽힌다. 그래서 원천의 이름과 언제부터 센 것인지, 빠진 것을 목록과 함께 두고, 원천을 읽지 못했으면 행이 아니라
 * 이유({@link #setNotChecked})를 둔다. 요약과 목록의 설명이 같은 값에서 나와 서로 다른 말을 하지 않는다.
 *
 * 변경 이력:
 * - 2026-12-27 최초 작성 (작업 898, docs/chromite/performance-report.md)
 * - 2026-12-27 {@link #setRows}: 다 읽은 뒤 앞부분만 보이는 인덱스 목록 (작업 898)
 */
public final class PerformanceFindings {

    @NotNull
    private final PerformanceCheck check;
    @NotNull
    private AdminGrid grid;
    @Nullable
    private String source;
    @Nullable
    private String since;
    private final List<String> notes = new ArrayList<>();
    @Nullable
    private String notCheckedReason;
    private int count;

    PerformanceFindings(@NotNull PerformanceCheck check) {
        this.check = check;
        this.grid = new AdminGrid(check.getGridId(), check.getTitle());
    }

    public void setColumns(@NotNull List<SpaceColumn> columns) {
        grid = new AdminGrid(check.getGridId(), check.getTitle(), columns);
    }

    @NotNull
    AdminGrid getGrid() {
        return grid;
    }

    /**
     * One line of a list that is read whole before it is shown.
     *
     * @param tag    see {@link AdminGrid#addTaggedRow}
     * @param detail see {@link AdminGrid#addTaggedRow}
     */
    public record Row(@Nullable Object tag, @Nullable String detail, @NotNull Object... values) {
    }

    /**
     * Shows the first rows of a list and counts all of them. Columns without any value are left out: not every server knows them.
     */
    public void setRows(@NotNull List<SpaceColumn> columns, @NotNull List<Row> rows, int limit) {
        List<Integer> used = new ArrayList<>();
        for (int i = 0; i < columns.size(); i++) {
            int column = i;
            if (rows.isEmpty() || rows.stream().anyMatch(row -> row.values()[column] != null)) {
                used.add(column);
            }
        }
        setColumns(used.stream().map(columns::get).toList());
        for (Row row : rows.subList(0, Math.min(limit, rows.size()))) {
            addRow(row.tag(), row.detail(), used.stream().map(column -> row.values()[column]).toArray());
        }
        if (rows.size() > limit) {
            addNote(NLS.bind(PerformanceMessages.perf_first_shown, limit));
        }
        count = rows.size();
    }

    public void addRow(@Nullable Object tag, @Nullable String detail, @NotNull Object... values) {
        grid.addTaggedRow(tag, detail, values);
        count++;
    }

    void setCount(int count) {
        this.count = count;
    }

    int getCount() {
        return count;
    }

    /**
     * @param source name of what was read, with the words of the server
     */
    public void setSource(@NotNull String source) {
        this.source = source;
    }

    /**
     * @param since start of the counting, or null if the server does not tell
     */
    public void setSince(@Nullable String since) {
        this.since = since;
    }

    @NotNull
    String getSince() {
        return since == null ? PerformanceMessages.perf_since_unknown : since;
    }

    /**
     * Adds what is missing from the list or how to read it.
     */
    public void addNote(@NotNull String note) {
        notes.add(note);
    }

    @NotNull
    String getNotes() {
        return String.join(" ", notes); //$NON-NLS-1$
    }

    /**
     * The source is off, missing or closed to the login: nothing is known, which is not "none found". The notes stay in front: why another
     * source was left comes before what is wrong with this one.
     */
    public void setNotChecked(@NotNull String reason) {
        notCheckedReason = (getNotes() + " " + reason).trim(); //$NON-NLS-1$
    }

    @Nullable
    String getNotCheckedReason() {
        return notCheckedReason;
    }

    /**
     * Puts what is known about the list into its grid.
     */
    void complete(@NotNull String emptyText) {
        if (notCheckedReason != null) {
            grid.setUnavailable(notCheckedReason);
            return;
        }
        grid.setEmptyText(emptyText);
        String origin = source == null ? "" : NLS.bind(PerformanceMessages.perf_description, source, getSince()); //$NON-NLS-1$
        grid.setDescription((origin + " " + getNotes()).trim()); //$NON-NLS-1$
    }
}
