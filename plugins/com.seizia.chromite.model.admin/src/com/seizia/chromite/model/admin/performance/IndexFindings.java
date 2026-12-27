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

import com.seizia.chromite.model.admin.indexes.IndexCatalog;
import com.seizia.chromite.model.admin.indexes.IndexComparison;
import com.seizia.chromite.model.admin.indexes.IndexComparison.Difference;
import com.seizia.chromite.model.admin.indexes.IndexComparison.LeftOut;
import com.seizia.chromite.model.admin.indexes.IndexComparison.Overlap;
import com.seizia.chromite.model.admin.indexes.IndexComparison.Relation;
import com.seizia.chromite.model.admin.indexes.IndexComparison.Unused;
import com.seizia.chromite.model.admin.indexes.IndexDefinition;
import com.seizia.chromite.model.admin.indexes.IndexDefinition.State;
import com.seizia.chromite.model.admin.indexes.IndexUsage;
import com.seizia.chromite.model.admin.space.SpaceColumn;
import org.eclipse.osgi.util.NLS;
import org.jkiss.code.NotNull;
import org.jkiss.code.Nullable;

import java.sql.SQLException;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;

/**
 * The index lists of a performance report, for one database or schema.
 *
 * 설계:
 * <ul>
 *     <li>무엇이 필요 없고 안 쓰이는지는 {@link IndexComparison}이 정한다. 여기는 그 답을 화면의 말로 적을 뿐이라 Agent의 도구와 답이 같다.</li>
 *     <li>정의는 한 번만 읽어 모든 목록이 함께 쓴다.</li>
 *     <li>중복의 수에는 "필요 없음"만 센다. 겹치지만 다른 짝은 목록 뒤에 다른 점과 함께 싣는다. 섞어 세면 요약이 지워도 되는 것처럼 읽힌다.</li>
 *     <li>로그인이 볼 수 있는 인덱스의 수를 늘 적는다. 카탈로그는 권한이 없는 테이블을 오류 없이 숨기므로 "없음"만으로는 다 본 것인지 알 수 없다.</li>
 *     <li>지우는 스크립트는 만들지 않는다(docs/chromite/index-advice.md).</li>
 * </ul>
 *
 * 변경 이력:
 * - 2026-12-27 최초 작성 (작업 898, docs/chromite/performance-report.md)
 */
public final class IndexFindings {

    @NotNull
    private final IndexCatalog catalog;
    @NotNull
    private final IndexCatalog.Queries queries;
    @Nullable
    private final String schema;
    @NotNull
    private final String place;
    @Nullable
    private List<IndexDefinition> definitions;

    /**
     * @param schema see {@link IndexCatalog#readDefinitions}
     * @param place  name of the database or schema, for the notes
     */
    public IndexFindings(
        @NotNull IndexCatalog catalog,
        @NotNull IndexCatalog.Queries queries,
        @Nullable String schema,
        @NotNull String place
    ) {
        this.catalog = catalog;
        this.queries = queries;
        this.schema = schema;
        this.place = place;
    }

    @NotNull
    public List<IndexDefinition> getDefinitions() throws SQLException {
        if (definitions == null) {
            definitions = catalog.readDefinitions(queries, schema);
        }
        return definitions;
    }

    /**
     * Lists the indexes another one makes needless, then those that overlap another one but differ from it.
     *
     * @param carriedKey the key every index of the server carries behind its own keys, or null if there is none
     */
    public void readDuplicates(@NotNull PerformanceFindings findings, int limit, @Nullable String carriedKey) throws SQLException {
        findings.setSince(PerformanceMessages.perf_since_now);
        findings.addNote(NLS.bind(PerformanceMessages.perf_idx_read, place, getDefinitions().size()));
        List<Overlap> overlaps = new ArrayList<>(IndexComparison.findOverlaps(getDefinitions()));
        overlaps.sort(Comparator.comparing(overlap -> !overlap.isRedundant()));
        int redundant = (int) overlaps.stream().filter(Overlap::isRedundant).count();
        if (redundant < overlaps.size()) {
            findings.addNote(NLS.bind(PerformanceMessages.perf_idx_overlaps, overlaps.size() - redundant));
        }
        if (carriedKey != null && overlaps.stream().anyMatch(overlap -> overlap.isRedundant() && overlap.relation() == Relation.LEFT_PREFIX)) {
            findings.addNote(NLS.bind(PerformanceMessages.perf_idx_carried_key, carriedKey));
        }
        List<PerformanceFindings.Row> rows = new ArrayList<>();
        for (Overlap overlap : overlaps) {
            IndexDefinition index = overlap.index();
            IndexDefinition other = overlap.other();
            rows.add(new PerformanceFindings.Row(null, describe(index) + "\n" + describe(other), //$NON-NLS-1$
                index.fullTableName(),
                index.name(),
                overlap.isRedundant() ? PerformanceMessages.perf_idx_not_needed
                    : NLS.bind(PerformanceMessages.perf_idx_differs,
                        overlap.differences().stream().map(IndexFindings::getLabel).collect(Collectors.joining(", "))), //$NON-NLS-1$
                index.keyList(),
                other.name(),
                other.keyList()));
        }
        findings.setRows(List.of(
            SpaceColumn.text(PerformanceMessages.perf_col_table),
            SpaceColumn.text(PerformanceMessages.perf_col_index),
            SpaceColumn.text(PerformanceMessages.perf_col_finding),
            SpaceColumn.text(PerformanceMessages.perf_col_keys),
            SpaceColumn.text(PerformanceMessages.perf_col_other_index),
            SpaceColumn.text(PerformanceMessages.perf_col_other_keys)), rows, limit);
        findings.setCount(redundant);
    }

    /**
     * Lists the indexes no statement read, and tells how many more were not read but have another purpose. The source of the counters must
     * have been checked: a source that is off counts zero reads for every index.
     */
    public void readUnused(@NotNull PerformanceFindings findings, int limit) throws SQLException {
        List<IndexDefinition> indexes = getDefinitions();
        findings.addNote(NLS.bind(PerformanceMessages.perf_idx_read, place, indexes.size()));
        Map<String, IndexUsage> usage = catalog.readUsage(queries, schema);
        Unused unused = IndexComparison.findUnused(indexes, usage);
        List<String> leftOut = new ArrayList<>();
        unused.leftOut().forEach((reason, count) -> leftOut.add(NLS.bind(getLabel(reason), count)));
        int inPlan = 0;
        List<PerformanceFindings.Row> rows = new ArrayList<>();
        for (IndexDefinition index : unused.indexes()) {
            IndexUsage counted = usage.getOrDefault(index.id(), IndexUsage.UNKNOWN);
            if (Boolean.TRUE.equals(counted.inCachedPlan())) {
                inPlan++;
                continue;
            }
            rows.add(new PerformanceFindings.Row(null, null,
                index.fullTableName(),
                index.name(),
                index.keyList(),
                index.included().isEmpty() ? null : String.join(", ", index.included()), //$NON-NLS-1$
                index.filter(),
                index.type(),
                index.state() == State.NORMAL ? null : index.state().name(),
                counted.bytes(),
                counted.writes()));
        }
        if (inPlan > 0) {
            leftOut.add(NLS.bind(PerformanceMessages.perf_idx_left_in_plan, inPlan));
        }
        if (!leftOut.isEmpty()) {
            findings.addNote(NLS.bind(PerformanceMessages.perf_idx_left_out, String.join(", ", leftOut))); //$NON-NLS-1$
        }
        findings.addNote(PerformanceMessages.perf_idx_unused_note);
        findings.setRows(List.of(
            SpaceColumn.text(PerformanceMessages.perf_col_table),
            SpaceColumn.text(PerformanceMessages.perf_col_index),
            SpaceColumn.text(PerformanceMessages.perf_col_keys),
            SpaceColumn.text(PerformanceMessages.perf_col_included),
            SpaceColumn.text(PerformanceMessages.perf_col_filter),
            SpaceColumn.text(PerformanceMessages.perf_col_type),
            SpaceColumn.text(PerformanceMessages.perf_col_state),
            SpaceColumn.bytes(PerformanceMessages.perf_col_size),
            SpaceColumn.count(PerformanceMessages.perf_col_writes)), rows, limit);
    }

    /**
     * An index on one line, with all that makes it differ from another one.
     */
    @NotNull
    public static String describe(@NotNull IndexDefinition index) {
        StringBuilder text = new StringBuilder(index.name()).append(" ("); //$NON-NLS-1$
        text.append(index.keyList()).append(')');
        if (!index.included().isEmpty()) {
            text.append(" INCLUDE (").append(String.join(", ", index.included())).append(')'); //$NON-NLS-1$ //$NON-NLS-2$
        }
        if (index.filter() != null) {
            text.append(" WHERE ").append(index.filter()); //$NON-NLS-1$
        }
        text.append(", ").append(index.type()); //$NON-NLS-1$
        if (index.constraint() != null) {
            text.append(", ").append(index.constraint()); //$NON-NLS-1$
        } else if (index.uniqueness() != null) {
            text.append(", ").append(index.uniqueness()); //$NON-NLS-1$
        }
        if (index.state() != State.NORMAL) {
            text.append(", ").append(index.state()); //$NON-NLS-1$
        }
        return text.toString();
    }

    @NotNull
    private static String getLabel(@NotNull Difference difference) {
        return switch (difference) {
            case TYPE -> PerformanceMessages.perf_diff_type;
            case UNIQUENESS -> PerformanceMessages.perf_diff_uniqueness;
            case FILTER -> PerformanceMessages.perf_diff_filter;
            case INCLUDED_COLUMNS -> PerformanceMessages.perf_diff_included;
            case ORDER -> PerformanceMessages.perf_diff_order;
            case COLLATION -> PerformanceMessages.perf_diff_collation;
            case OPERATOR_CLASS -> PerformanceMessages.perf_diff_operator_class;
            case PREFIX_LENGTH -> PerformanceMessages.perf_diff_prefix_length;
            case STATE -> PerformanceMessages.perf_diff_state;
            case STORAGE -> PerformanceMessages.perf_diff_storage;
        };
    }

    // With {0} for the number
    @NotNull
    private static String getLabel(@NotNull LeftOut reason) {
        return switch (reason) {
            case UNIQUE -> PerformanceMessages.perf_idx_left_unique;
            case FOREIGN_KEY -> PerformanceMessages.perf_idx_left_foreign_key;
            case DISABLED -> PerformanceMessages.perf_idx_left_disabled;
            case NOT_COUNTED -> PerformanceMessages.perf_idx_left_not_counted;
        };
    }
}
