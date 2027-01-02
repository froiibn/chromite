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
package com.seizia.chromite.tools.compare.schema;

import com.seizia.chromite.model.sql.exec.SQLSecurityPolicies;
import com.seizia.chromite.model.struct.DBSEntity;
import com.seizia.chromite.model.struct.DBSObject;
import com.seizia.chromite.model.struct.DBSObjectContainer;
import org.jkiss.code.NotNull;
import org.jkiss.code.Nullable;

import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * The result of {@link SchemaComparer#compare}: the differences and what the script generator needs to name target objects.
 *
 * 설계: 같은 테이블은 항목이 되지 않지만, 새 외래 키가 그 테이블을 가리킬 수 있으므로 원본 테이블 → 대상 테이블 짝을 모두 둔다
 * ({@link #getTargetTable}).
 *
 * 변경 이력:
 * - 2026-11-08 최초 작성 (docs/chromite/schema-compare.md)
 * - 2026-12-28 연결의 설정 때문에 비교하지 않은 것({@link LeftOut}) (작업 1073, docs/chromite/schema-compare.md "읽지 못한 것과 없는 것")
 * - 2026-12-29 새 인덱스의 이름({@link SchemaIndexNames}) (작업 1059, docs/chromite/schema-compare.md "다른 종류의 DB의 인덱스 이름")
 * - 2026-12-30 CHECK를 읽지 않아 비교하지 않은 제품({@link LeftOut#productsWithoutChecks}) (작업 1291, docs/chromite/schema-compare.md
 *   "CHECK 제약 조건")
 * - 2027-01-02 원본의 보안 정책({@link #getSourcePolicies})과 로그인에게 다 보이지 않아 비교하지 않은 쪽 (작업 1400, 같은 문서
 *   "SQL Server와 Oracle의 보안 정책")
 */
public final class SchemaCompareResult {

    /**
     * What was left out of the comparison, on both sides: by the settings of the connections, or because a driver doesn't read it.
     *
     * @param filtered         objects hidden by a filter
     * @param filteredBySource whether a filter of the source hid one of them
     * @param filteredByTarget whether a filter of the target hid one of them
     * @param onlyTablesSource the source's connection lists only tables and views, so routines and sequences weren't compared
     * @param onlyTablesTarget the same of the target's connection
     * @param productsWithoutChecks the drivers that don't read the CHECK constraints, which weren't compared then
     * @param policiesUnreadSource the source's security policies are not all visible to its login, so none were compared
     * @param policiesUnreadTarget the same of the target
     */
    public record LeftOut(
        int filtered,
        boolean filteredBySource,
        boolean filteredByTarget,
        boolean onlyTablesSource,
        boolean onlyTablesTarget,
        @NotNull List<String> productsWithoutChecks,
        boolean policiesUnreadSource,
        boolean policiesUnreadTarget
    ) {
    }

    private final DBSObjectContainer source;
    private final DBSObjectContainer target;
    private final boolean sameDialect;
    private final List<SchemaCompareItem> items;
    private final Map<DBSEntity, DBSEntity> tablePairs;
    private final Set<DBSEntity> filteredTables;
    private final SchemaNameMapper nameMapper;
    @Nullable
    private final SchemaIndexNames indexNames;
    private final int identical;
    private final int notCompared;
    private final SQLSecurityPolicies sourcePolicies;
    private final LeftOut leftOut;

    SchemaCompareResult(
        @NotNull DBSObjectContainer source,
        @NotNull DBSObjectContainer target,
        boolean sameDialect,
        @NotNull List<SchemaCompareItem> items,
        @NotNull Map<DBSEntity, DBSEntity> tablePairs,
        @NotNull Set<DBSEntity> filteredTables,
        @NotNull SchemaNameMapper nameMapper,
        @Nullable SchemaIndexNames indexNames,
        int identical,
        int notCompared,
        @NotNull SQLSecurityPolicies sourcePolicies,
        @NotNull LeftOut leftOut
    ) {
        this.source = source;
        this.target = target;
        this.sameDialect = sameDialect;
        this.items = items;
        this.tablePairs = tablePairs;
        this.filteredTables = filteredTables;
        this.nameMapper = nameMapper;
        this.indexNames = indexNames;
        this.identical = identical;
        this.notCompared = notCompared;
        this.sourcePolicies = sourcePolicies;
        this.leftOut = leftOut;
    }

    @NotNull
    public DBSObjectContainer getSource() {
        return source;
    }

    @NotNull
    public DBSObjectContainer getTarget() {
        return target;
    }

    /**
     * True when both sides are the same database type (the same data source class): definitions (views, routines,
     * triggers, sequences) are compared and copied only then.
     */
    public boolean isSameDialect() {
        return sameDialect;
    }

    /**
     * Top-level items: tables, views, routines and sequences, in source order, then the target-only ones.
     */
    @NotNull
    public List<SchemaCompareItem> getItems() {
        return Collections.unmodifiableList(items);
    }

    /**
     * The target table matched to a source table, or null when the target has none.
     */
    @Nullable
    public DBSEntity getTargetTable(@NotNull DBSEntity sourceTable) {
        return tablePairs.get(sourceTable);
    }

    /**
     * Whether a filter left the table out and the other side isn't known to have it.
     */
    boolean isFilteredTable(@NotNull DBSEntity table) {
        return filteredTables.contains(table);
    }

    /**
     * Rewrites source definitions for the target (schema and database names).
     */
    @NotNull
    public SchemaNameMapper getNameMapper() {
        return nameMapper;
    }

    /**
     * The names of new indexes, null where the source's names can stay.
     */
    @Nullable
    SchemaIndexNames getIndexNames() {
        return indexNames;
    }

    /**
     * Objects present on both sides without differences.
     */
    public int getIdenticalCount() {
        return identical;
    }

    /**
     * Objects present on both sides whose definitions were not compared (views, routines, triggers and sequences
     * between different database types).
     */
    public int getNotComparedCount() {
        return notCompared;
    }

    /**
     * The security policies of a table or view of the source (SQL Server, Oracle).
     */
    @NotNull
    List<SQLSecurityPolicies.Policy> getSourcePolicies(@NotNull DBSObject table) {
        return sourcePolicies.getPolicies(table);
    }

    @NotNull
    public LeftOut getLeftOut() {
        return leftOut;
    }
}
