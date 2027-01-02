/*
 * DBeaver - Universal Database Manager
 * Copyright (C) 2010-2025 DBeaver Corp and others
 * Modifications Copyright (C) 2026-2027 Chromite contributors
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
package com.seizia.chromite.model.sql.semantics.context;

import org.jkiss.code.NotNull;
import org.jkiss.code.Nullable;
import org.jkiss.dbeaver.DBException;
import com.seizia.chromite.Log;
import com.seizia.chromite.model.runtime.DBRProgressMonitor;
import com.seizia.chromite.model.sql.semantics.SQLQuerySymbolClass;
import com.seizia.chromite.model.sql.semantics.model.select.SQLQueryRowsNaturalJoinModel;
import com.seizia.chromite.model.sql.semantics.model.select.SQLQueryRowsSourceModel;
import com.seizia.chromite.model.stm.STMUtils;
import com.seizia.chromite.model.struct.DBSEntity;
import com.seizia.chromite.model.struct.DBSEntityAttribute;

import java.util.List;
import java.util.Objects;
import java.util.Set;
import java.util.stream.Collectors;

/**
 * Provides information about query sources (tables, subqueries, etc.) and columns used in the query
 * <p>
 * 설계: 서브쿼리에서 이름은 안쪽 쿼리에서 먼저 찾고, 없을 때만 바깥 쿼리에서 찾는다. 열을 한 목록으로 잇기만 하면 철자가 정확히 같은 바깥 열이
 * 대소문자만 다른 안쪽 열을 이기므로 안쪽과 바깥쪽을 {@link Nesting}에 따로 둔다.
 * <p>
 * 변경 이력:
 * - 2027-01-02 Chromite: 조인 조건의 문맥도 바깥 쿼리와 이음 (작업 1445, 위와 같은 문서)
 * - 2027-01-02 Chromite: 안쪽 이름이 바깥 이름을 이김 (작업 1437, docs/chromite/swing-sql-completion.md "서브쿼리의 이름")
 */
public class SQLQueryRowsDataContext {

    // TODO introduce class ResultColumnInfo extends SQLQueryResultColumn having reference for KnownRowsSourceInfo

    private static final Log log = Log.getLog(SQLQueryRowsDataContext.class);

    @NotNull
    private final SQLQueryRowsSourceContext rowsSources;
    @NotNull
    private final List<SQLQueryResultColumn> columns;
    @NotNull
    private final Set<DBSEntity> realSources;
    @NotNull
    private final List<SQLQueryResultPseudoColumn> pseudoColumns;
    @Nullable
    private final JoinInfo  joinInfo;
    @Nullable
    private final Nesting nesting;

    public SQLQueryRowsDataContext(
        @NotNull SQLQueryRowsSourceContext rowsSources,
        @NotNull List<SQLQueryResultColumn> columns,
        @NotNull List<SQLQueryResultPseudoColumn> pseudoColumns
    ) {
        this(rowsSources, columns, pseudoColumns, null);
    }

    public SQLQueryRowsDataContext(
        @NotNull SQLQueryRowsSourceContext rowsSources,
        @NotNull List<SQLQueryResultColumn> columns,
        @NotNull List<SQLQueryResultPseudoColumn> pseudoColumns,
        @Nullable JoinInfo joinInfo
    ) {
        this(rowsSources, columns, pseudoColumns, joinInfo, null);
    }

    private SQLQueryRowsDataContext(
        @NotNull SQLQueryRowsSourceContext rowsSources,
        @NotNull List<SQLQueryResultColumn> columns,
        @NotNull List<SQLQueryResultPseudoColumn> pseudoColumns,
        @Nullable JoinInfo joinInfo,
        @Nullable Nesting nesting
    ) {
        rowsSources.registerConsumingContext(this);
        this.rowsSources = rowsSources;
        this.columns = columns;
        this.realSources = columns.stream().map(c -> c.realSource).filter(Objects::nonNull).collect(Collectors.toSet());
        this.pseudoColumns = pseudoColumns;
        this.joinInfo = joinInfo;
        this.nesting = nesting;
    }

    public record JoinInfo(SQLQueryRowsDataContext left, SQLQueryRowsDataContext right) {
    }

    private record Nesting(@NotNull SQLQueryRowsDataContext inner, @NotNull SQLQueryRowsDataContext outer) {
    }

    @NotNull
    public SQLQueryConnectionContext getConnection() {
        return this.rowsSources.getConnectionInfo();
    }

    @NotNull
    public SQLQueryRowsSourceContext getRowsSources() {
        return this.rowsSources;
    }

    @NotNull
    public List<SQLQueryResultColumn> getColumnsList() {
        return this.columns;
    }

    @NotNull
    public List<SQLQueryResultPseudoColumn> getPseudoColumnsList() {
        return this.pseudoColumns;
    }

    @Nullable
    public JoinInfo getJoinInfo() {
        return this.joinInfo;
    }

    /**
     * Returns information about resolved column searching for specified column name in metadata
     */
    @Nullable
    public SQLQueryResultColumn resolveColumn(@NotNull DBRProgressMonitor monitor, @NotNull String columnName) {
        if (this.nesting != null) {
            SQLQueryResultColumn inner = this.nesting.inner.resolveColumn(monitor, columnName);
            return inner != null ? inner : this.nesting.outer.resolveColumn(monitor, columnName);
        }

        // TODO consider reporting ambiguity
        SQLQueryResultColumn result = this.columns.stream()
            .filter(
                c -> c.symbol.getSymbolClass() == SQLQuerySymbolClass.COLUMN_DERIVED
                    ? c.symbol.getName().equalsIgnoreCase(columnName) // ignore case for column aliases
                    : c.symbol.getName().equals(columnName)
            )
            .findFirst()
            .orElse(null);

        if (result != null) {
            return result;
        }

        String unquoted = this.getConnection().dialect.getUnquotedIdentifier(columnName);
        for (DBSEntity source : this.realSources) {
            try {
                DBSEntityAttribute attr = source.getAttribute(monitor, unquoted);
                if (attr != null) {
                    result = this.columns.stream()
                        .filter(c -> c.realAttr == attr)
                        .findFirst()
                        .orElse(null);
                }
            } catch (DBException e) {
                log.debug("Failed to resolve column", e);
            }

            if (result != null) {
                return result;
            }
        }

        return null;
    }


    /**
     * Return information about the pseudo column used in the query by the specified name
     */
    @Nullable
    public SQLQueryResultPseudoColumn resolvePseudoColumn(@NotNull String name) {
        SQLQueryResultPseudoColumn result = this.pseudoColumns.stream()
            .filter(c -> c.symbol.getName().equals(name))
            .findFirst()
            .orElse(null);

        return result;
    }

    /**
     * Combine information about query sources (tables, subqueries, etc.) and columns used in the query
     */
    @NotNull
    public SQLQueryRowsDataContext combine(@NotNull SQLQueryRowsDataContext other) {
        SQLQueryRowsSourceContext combinedSources = this.rowsSources.combine(other.rowsSources);
        return combinedSources.makeTuple(
            STMUtils.combineLists(this.getColumnsList(), other.getColumnsList()),
            // TODO consider ambiguity and/or propagation policy of pseudo-columns here
            STMUtils.combineLists(this.getPseudoColumnsList(), other.getPseudoColumnsList())
        );
    }

    /**
     * Combine what a subquery reads with what its outer query shows to it. A name that both have is the subquery's.
     */
    @NotNull
    public SQLQueryRowsDataContext combineWithOuter(@NotNull SQLQueryRowsDataContext outer) {
        // of two sources with the same alias the one combined last is found
        return this.combineWithOuter(outer, outer.rowsSources.combine(this.rowsSources), null);
    }

    /**
     * {@link #combineWithOuter} for the condition of a join. It keeps the two sides, from which a condition is proposed,
     * and the tables that are joined later, which SQLite takes there.
     */
    @NotNull
    public SQLQueryRowsDataContext combineJoinWithOuter(@NotNull SQLQueryRowsDataContext outer) {
        return this.combineWithOuter(outer, outer.rowsSources.combineForCondition(this.rowsSources), this.joinInfo);
    }

    @NotNull
    private SQLQueryRowsDataContext combineWithOuter(
        @NotNull SQLQueryRowsDataContext outer,
        @NotNull SQLQueryRowsSourceContext combinedSources,
        @Nullable JoinInfo joinInfo
    ) {
        return new SQLQueryRowsDataContext(
            combinedSources,
            STMUtils.combineLists(this.getColumnsList(), outer.getColumnsList()),
            STMUtils.combineLists(this.getPseudoColumnsList(), outer.getPseudoColumnsList()),
            joinInfo,
            new Nesting(this, outer)
        );
    }

    @NotNull
    public SQLQueryRowsDataContext combineForJoin(
        @NotNull SQLQueryRowsNaturalJoinModel joinSource,
        @NotNull SQLQueryRowsDataContext other
    ) {
        SQLQueryRowsSourceContext combinedSources = this.rowsSources.combine(other.rowsSources);
        return combinedSources.makeJoinTuple(
            STMUtils.combineLists(this.getColumnsList(), other.getColumnsList()),
            // TODO consider ambiguity and/or propagation policy of pseudo-columns here
            STMUtils.combineLists(
                this.getConnection().obtainRowsetPseudoColumns(joinSource),
                STMUtils.combineLists(this.getPseudoColumnsList(), other.getPseudoColumnsList())
            ),
            new JoinInfo(this, other)
        );
    }
}
