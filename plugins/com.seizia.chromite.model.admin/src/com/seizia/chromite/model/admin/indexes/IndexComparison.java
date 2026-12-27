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
package com.seizia.chromite.model.admin.indexes;

import com.seizia.chromite.model.admin.indexes.IndexDefinition.Key;
import com.seizia.chromite.model.admin.indexes.IndexDefinition.State;
import org.jkiss.code.NotNull;
import org.jkiss.code.Nullable;

import java.util.ArrayList;
import java.util.Collection;
import java.util.Comparator;
import java.util.EnumMap;
import java.util.EnumSet;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;

/**
 * Finds the indexes another index of the table makes needless, and those nothing reads. The one implementation for the Agent's
 * getUnusedIndexes and the Activity Monitor.
 *
 * 설계: 틀린 "지워도 된다"는 데이터 규칙이나 성능을 깨므로, 확실할 때만 말한다.
 * <ul>
 *     <li>같은 열로 시작해도 고유성, 조건, 포함 열, 방향, 콜레이션·연산자 클래스, 접두 길이, 종류, 표시 여부, 파티션 가운데 하나라도 다르면
 *     필요 없다고 하지 않고, 무엇이 다른지와 함께 겹침({@link Overlap#differences})으로 돌려준다. 판단은 사람이 한다.</li>
 *     <li>제약 조건의 인덱스, 고유 인덱스, 외래 키를 받치는 인덱스는 읽기가 0이어도 "안 쓰임"이 아니다. 서버의 카운터는 규칙을 지키는 일을 세지 않는다.
 *     뺀 수는 이유별로 알린다({@link Unused#leftOut}).</li>
 *     <li>카운터가 없는 인덱스는 "읽기 0"이 아니라 "모름"이다.</li>
 * </ul>
 *
 * 변경 이력:
 * - 2026-12-27 최초 작성 (작업 897, docs/chromite/index-advice.md)
 */
public final class IndexComparison {

    public enum Relation {
        SAME_KEYS,
        LEFT_PREFIX
    }

    public enum Difference {
        TYPE("type"),
        UNIQUENESS("uniqueness"),
        FILTER("filter"),
        INCLUDED_COLUMNS("included columns"),
        ORDER("sort order"),
        COLLATION("collation"),
        OPERATOR_CLASS("operator class"),
        PREFIX_LENGTH("prefix length"),
        STATE("visibility"),
        STORAGE("partitioning");

        private final String label;

        Difference(@NotNull String label) {
            this.label = label;
        }

        /**
         * In English, for the Agent.
         */
        @NotNull
        public String getLabel() {
            return label;
        }
    }

    /**
     * Two indexes of a table of which one starts with the keys of the other.
     *
     * @param index       the one that could go
     * @param other       the one that would stay
     * @param differences empty = the other index does all the first one does
     */
    public record Overlap(
        @NotNull IndexDefinition index,
        @NotNull IndexDefinition other,
        @NotNull Relation relation,
        @NotNull Set<Difference> differences
    ) {
        public boolean isRedundant() {
            return differences.isEmpty();
        }
    }

    /**
     * Why an index that nothing read is not called unused.
     */
    public enum LeftOut {
        UNIQUE("unique, or the index of a constraint"),
        FOREIGN_KEY("supports a foreign key"),
        DISABLED("disabled: costs no writes"),
        NOT_COUNTED("the server has no read counter for it");

        private final String label;

        LeftOut(@NotNull String label) {
            this.label = label;
        }

        /**
         * In English, for the Agent.
         */
        @NotNull
        public String getLabel() {
            return label;
        }
    }

    /**
     * The indexes nothing read, and how many more were not read but are left out.
     */
    public record Unused(@NotNull List<IndexDefinition> indexes, @NotNull Map<LeftOut, Integer> leftOut) {
    }

    // The one to keep of two with the same keys comes first
    private static final Comparator<IndexDefinition> KEEP_ORDER = Comparator
        .comparing((IndexDefinition index) -> !index.table())
        .thenComparing(index -> index.constraint() == null)
        .thenComparing(index -> index.uniqueness() == null)
        .thenComparing(index -> !index.foreignKey())
        .thenComparing(IndexDefinition::name);

    private IndexComparison() {
    }

    /**
     * The indexes no statement read, the largest first.
     */
    @NotNull
    public static Unused findUnused(@NotNull Collection<IndexDefinition> indexes, @NotNull Map<String, IndexUsage> usage) {
        List<IndexDefinition> unused = new ArrayList<>();
        Map<LeftOut, Integer> leftOut = new EnumMap<>(LeftOut.class);
        for (IndexDefinition index : indexes) {
            if (index.table()) {
                continue;
            }
            Long reads = index.usageCounted() ? usage.getOrDefault(index.id(), IndexUsage.UNKNOWN).reads() : null;
            if (reads != null && reads > 0) {
                continue;
            }
            LeftOut reason = index.uniqueness() != null || index.constraint() != null ? LeftOut.UNIQUE
                : index.foreignKey() ? LeftOut.FOREIGN_KEY
                : index.state() == State.DISABLED ? LeftOut.DISABLED
                : reads == null ? LeftOut.NOT_COUNTED
                : null;
            if (reason == null) {
                unused.add(index);
            } else {
                leftOut.merge(reason, 1, Integer::sum);
            }
        }
        unused.sort(Comparator
            .comparingLong((IndexDefinition index) -> -bytes(usage.get(index.id())))
            .thenComparing(IndexDefinition::fullTableName)
            .thenComparing(IndexDefinition::name));
        return new Unused(unused, leftOut);
    }

    private static long bytes(@Nullable IndexUsage usage) {
        return usage == null || usage.bytes() == null ? 0 : usage.bytes();
    }

    /**
     * The indexes that start another index of their table, each once: with the index that makes it redundant when there is
     * one, otherwise with the one that differs least.
     */
    @NotNull
    public static List<Overlap> findOverlaps(@NotNull Collection<IndexDefinition> indexes) {
        Map<List<String>, List<IndexDefinition>> tables = new LinkedHashMap<>();
        for (IndexDefinition index : indexes) {
            tables.computeIfAbsent(List.of(index.schema(), index.tableName()), name -> new ArrayList<>()).add(index);
        }
        List<Overlap> overlaps = new ArrayList<>();
        for (List<IndexDefinition> table : tables.values()) {
            for (IndexDefinition index : table) {
                Overlap closest = null;
                for (IndexDefinition other : table) {
                    Overlap overlap = compare(index, other);
                    if (overlap != null && (closest == null || isCloser(overlap, closest))) {
                        closest = overlap;
                    }
                }
                if (closest != null) {
                    overlaps.add(closest);
                }
            }
        }
        return overlaps;
    }

    private static boolean isCloser(@NotNull Overlap overlap, @NotNull Overlap than) {
        int differences = Integer.compare(overlap.differences().size(), than.differences().size());
        if (differences != 0) {
            return differences < 0;
        }
        if (overlap.relation() != than.relation()) {
            return overlap.relation() == Relation.SAME_KEYS;
        }
        return KEEP_ORDER.compare(overlap.other(), than.other()) < 0;
    }

    /**
     * Whether an index that could be dropped starts another one.
     *
     * @return null if it does not, or if it can't be dropped (it enforces a constraint or is the table), or if of two
     * indexes with the same keys this is the one to keep
     */
    @Nullable
    public static Overlap compare(@NotNull IndexDefinition index, @NotNull IndexDefinition other) {
        if (index == other || index.table() || index.constraint() != null
            || index.state() == State.DISABLED || other.state() == State.DISABLED) {
            return null;
        }
        List<Key> keys = index.keys();
        List<Key> otherKeys = other.keys();
        if (keys.isEmpty() || keys.size() > otherKeys.size()) {
            return null;
        }
        Set<Difference> differences = EnumSet.noneOf(Difference.class);
        for (int i = 0; i < keys.size(); i++) {
            Key key = keys.get(i);
            Key otherKey = otherKeys.get(i);
            if (key.text() == null || !key.text().equals(otherKey.text())) {
                return null;
            }
            addIfDiffers(differences, Difference.ORDER, key.order(), otherKey.order());
            addIfDiffers(differences, Difference.COLLATION, key.collation(), otherKey.collation());
            addIfDiffers(differences, Difference.OPERATOR_CLASS, key.operatorClass(), otherKey.operatorClass());
            addIfDiffers(differences, Difference.PREFIX_LENGTH, key.prefix(), otherKey.prefix());
        }
        Relation relation = keys.size() == otherKeys.size() ? Relation.SAME_KEYS : Relation.LEFT_PREFIX;
        if (relation == Relation.SAME_KEYS && KEEP_ORDER.compare(index, other) < 0) {
            return null;
        }
        if (relation == Relation.LEFT_PREFIX && !(index.ordered() && other.ordered())) {
            // A hash or full-text index does not serve a search on its first keys
            return null;
        }
        addIfDiffers(differences, Difference.TYPE, index.type(), other.type());
        addIfDiffers(differences, Difference.UNIQUENESS, index.uniqueness(), other.uniqueness());
        if (index.uniqueness() != null && relation == Relation.LEFT_PREFIX) {
            // Unique on fewer columns is a stricter rule than unique on more
            differences.add(Difference.UNIQUENESS);
        }
        addIfDiffers(differences, Difference.FILTER, index.filter(), other.filter());
        addIfDiffers(differences, Difference.INCLUDED_COLUMNS, new HashSet<>(index.included()), new HashSet<>(other.included()));
        addIfDiffers(differences, Difference.STATE, index.state(), other.state());
        addIfDiffers(differences, Difference.STORAGE, index.storage(), other.storage());
        return new Overlap(index, other, relation, differences);
    }

    private static void addIfDiffers(
        @NotNull Set<Difference> differences,
        @NotNull Difference difference,
        @Nullable Object value,
        @Nullable Object otherValue
    ) {
        if (!Objects.equals(value, otherValue)) {
            differences.add(difference);
        }
    }
}
