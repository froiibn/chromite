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
package com.seizia.chromite.model.sql.exec;

import com.seizia.chromite.model.DBPEvaluationContext;
import com.seizia.chromite.model.DBUtils;
import com.seizia.chromite.model.runtime.DBRProgressMonitor;
import com.seizia.chromite.model.struct.DBSEntity;
import com.seizia.chromite.model.struct.DBSEntityAssociation;
import com.seizia.chromite.model.struct.DBSEntityConstraintType;
import com.seizia.chromite.model.struct.DBSObject;
import com.seizia.chromite.model.struct.DBSObjectContainer;
import com.seizia.chromite.model.struct.rdb.DBSTablePartition;
import org.jkiss.code.NotNull;
import org.jkiss.code.Nullable;
import org.jkiss.dbeaver.DBException;
import org.jkiss.utils.CommonUtils;

import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.function.Consumer;
import java.util.stream.Collectors;

/**
 * Compares the tables of one place with those of another, one pair after the other ({@link SQLDataCompare}).
 *
 * 설계:
 * <ul>
 *     <li>이름이 같은 테이블끼리 짝짓고, 대소문자만 다른 이름은 짝이 하나뿐일 때만 짝짓는다. 짝이 없는 테이블은 따로 돌려준다.</li>
 *     <li>테이블과 그 파티션이 함께 있으면 파티션은 뺀다(PostgreSQL은 파티션도 테이블 목록에 있다). 같은 행을 두 번 비교하고 스크립트에 두 번
 *     쓰게 된다. 파티션의 테이블은 상속 관계로 찾는다: PostgreSQL의 {@link DBSTablePartition#getParentTable()}은 읽어 온 파티션에서 null이고, 다시
 *     파티션을 가진 파티션은 {@link DBSTablePartition}이 아니다.</li>
 *     <li>한 테이블의 거절이나 오류는 그 테이블의 결과이고 나머지는 계속한다. 연결 설정처럼 모든 테이블이 같은 이유로 거절될 것은 처음에 한 번
 *     거절한다.</li>
 *     <li>한 번에 한 쌍만 읽는다. 연결은 양쪽에 하나씩 열어 이어 쓰고, 화면에 남기는 행과 키의 한도는 전체에 하나다
 *     ({@link SQLDataCompare.Limits}).</li>
 * </ul>
 *
 * 변경 이력:
 * - 2026-12-27 최초 작성 (작업 833, docs/chromite/data-compare.md)
 */
public final class SQLDataCompareTables {

    public record Pair(@NotNull DBSEntity source, @NotNull DBSEntity target) {
    }

    /**
     * @param onlySource tables without a partner in the target
     */
    public record Pairs(@NotNull List<Pair> pairs, @NotNull List<DBSEntity> onlySource, @NotNull List<DBSEntity> onlyTarget) {
    }

    /**
     * A finished table.
     *
     * @param result null when it was not compared
     * @param error  why not, else null
     */
    public record Compared(@NotNull Pair pair, @Nullable SQLDataCompare.Result result, @Nullable DBException error) {
    }

    /**
     * Told in the thread of the comparison, a few times a second.
     */
    public interface Progress {
        /**
         * @param index of the pair being compared
         */
        void rowsRead(int index, long sourceRows, long targetRows);
    }

    private SQLDataCompareTables() {
    }

    /**
     * Pairs tables by their names, without the partitions of tables that are there too.
     */
    @NotNull
    public static Pairs pair(
        @NotNull DBRProgressMonitor monitor,
        @NotNull Collection<? extends DBSEntity> sourceTables,
        @NotNull Collection<? extends DBSEntity> targetTables
    ) throws DBException {
        List<DBSEntity> sources = removePartitions(monitor, sourceTables);
        List<DBSEntity> targets = removePartitions(monitor, targetTables);
        Map<String, DBSEntity> targetsByName = new HashMap<>();
        targets.forEach(target -> targetsByName.put(target.getName(), target));
        Map<DBSEntity, DBSEntity> partners = new HashMap<>();
        List<DBSEntity> sourcesLeft = new ArrayList<>();
        for (DBSEntity source : sources) {
            DBSEntity target = targetsByName.get(source.getName());
            if (target != null) {
                partners.put(source, target);
            } else {
                sourcesLeft.add(source);
            }
        }
        List<DBSEntity> targetsLeft = new ArrayList<>(targets);
        targetsLeft.removeAll(partners.values());

        // Names that differ in case only, where there is no other choice
        Map<String, List<DBSEntity>> sourcesIgnoreCase = groupIgnoreCase(sourcesLeft);
        Map<String, List<DBSEntity>> targetsIgnoreCase = groupIgnoreCase(targetsLeft);
        sourcesIgnoreCase.forEach((name, tables) -> {
            List<DBSEntity> others = targetsIgnoreCase.getOrDefault(name, List.of());
            if (tables.size() == 1 && others.size() == 1) {
                partners.put(tables.getFirst(), others.getFirst());
            }
        });
        sourcesLeft.removeAll(partners.keySet());
        targetsLeft.removeAll(partners.values());

        List<Pair> pairs = new ArrayList<>();
        for (DBSEntity source : sources) {
            if (partners.containsKey(source)) {
                pairs.add(new Pair(source, partners.get(source)));
            }
        }
        return new Pairs(pairs, sourcesLeft, targetsLeft);
    }

    // Their rows are those of the table: they would be compared, and written, twice
    @NotNull
    private static List<DBSEntity> removePartitions(
        @NotNull DBRProgressMonitor monitor,
        @NotNull Collection<? extends DBSEntity> tables
    ) throws DBException {
        List<DBSEntity> partitions = tables.stream().filter(DBSTablePartition.class::isInstance).collect(Collectors.toList());
        if (partitions.isEmpty()) {
            return new ArrayList<>(tables);
        }
        // Reads at once what is asked of each partition below
        for (DBSObject parent : partitions.stream().map(DBSObject::getParentObject).collect(Collectors.toSet())) {
            if (parent instanceof DBSObjectContainer container) {
                container.cacheStructure(monitor, DBSObjectContainer.STRUCT_ENTITIES | DBSObjectContainer.STRUCT_ASSOCIATIONS);
            }
        }
        // By name: the tables may have been read anew since they were listed
        Set<String> names = tables.stream().map(SQLDataCompareTables::getFullName).collect(Collectors.toSet());
        Set<String> removed = new HashSet<>();
        for (DBSEntity partition : partitions) {
            // Tables between a partition and the topmost table do not say that they are partitions too
            Set<String> parts = new LinkedHashSet<>();
            for (DBSEntity table = partition; table != null && parts.add(getFullName(table)); ) {
                table = getPartitionedTable(monitor, table);
                if (table != null && names.contains(getFullName(table))) {
                    removed.addAll(parts);
                }
            }
        }
        return tables.stream().filter(table -> !removed.contains(getFullName(table))).collect(Collectors.toList());
    }

    /**
     * The table above a partition, or above a table that has partitions: only another partitioned table can be there.
     */
    @Nullable
    private static DBSEntity getPartitionedTable(@NotNull DBRProgressMonitor monitor, @NotNull DBSEntity table) throws DBException {
        for (DBSEntityAssociation association : CommonUtils.safeCollection(table.getAssociations(monitor))) {
            if (association.getConstraintType() == DBSEntityConstraintType.INHERITANCE) {
                return association.getAssociatedEntity();
            }
        }
        return null;
    }

    @NotNull
    private static String getFullName(@NotNull DBSEntity table) {
        return DBUtils.getObjectFullName(table, DBPEvaluationContext.DML);
    }

    @NotNull
    private static Map<String, List<DBSEntity>> groupIgnoreCase(@NotNull List<DBSEntity> tables) {
        Map<String, List<DBSEntity>> groups = new HashMap<>();
        tables.forEach(table -> groups.computeIfAbsent(table.getName().toUpperCase(Locale.ROOT), name -> new ArrayList<>()).add(table));
        return groups;
    }

    /**
     * Compares the pairs in their order, in sessions of its own. Runs in a job, whose cancel stops it: the pairs finished by
     * then have been told.
     *
     * @param finished told of every pair, in the thread of the comparison
     * @throws SQLDataCompareRefusedException when none of them can be compared
     */
    public static void compare(
        @NotNull DBRProgressMonitor monitor,
        @NotNull List<Pair> pairs,
        @NotNull Progress progress,
        @NotNull Consumer<Compared> finished
    ) throws DBException {
        if (pairs.isEmpty()) {
            return;
        }
        SQLDataCompare.Limits limits = new SQLDataCompare.Limits(pairs.size());
        try (SQLDataCompareSide.Connections connections = new SQLDataCompareSide.Connections()) {
            // What it refuses holds for all tables of the two connections
            SQLDataCompare.create(pairs.getFirst().source(), pairs.getFirst().target(), connections);
            for (int i = 0; i < pairs.size(); i++) {
                SQLDataCompareSide.checkCanceled(monitor);
                Pair pair = pairs.get(i);
                int index = i;
                SQLDataCompare.Result result = null;
                DBException error = null;
                try {
                    result = SQLDataCompare.compare(monitor, pair.source(), pair.target(),
                        (sourceRows, targetRows) -> progress.rowsRead(index, sourceRows, targetRows), limits, connections);
                } catch (DBException e) {
                    if (monitor.isCanceled()) {
                        throw e;
                    }
                    error = e;
                    connections.close();
                }
                finished.accept(new Compared(pair, result, error));
            }
        }
    }
}
