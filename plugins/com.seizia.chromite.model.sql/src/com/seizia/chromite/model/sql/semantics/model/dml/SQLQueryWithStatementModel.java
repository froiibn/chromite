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
package com.seizia.chromite.model.sql.semantics.model.dml;

import com.seizia.chromite.model.sql.semantics.SQLQueryLexicalScope;
import com.seizia.chromite.model.sql.semantics.SQLQueryRecognitionContext;
import com.seizia.chromite.model.sql.semantics.SQLQuerySymbolOrigin;
import com.seizia.chromite.model.sql.semantics.context.SQLQueryRowsDataContext;
import com.seizia.chromite.model.sql.semantics.context.SQLQueryRowsSourceContext;
import com.seizia.chromite.model.sql.semantics.model.SQLQueryModelContent;
import com.seizia.chromite.model.sql.semantics.model.SQLQueryNodeModel;
import com.seizia.chromite.model.sql.semantics.model.SQLQueryNodeModelVisitor;
import com.seizia.chromite.model.sql.semantics.model.select.SQLQueryRowsCorrelatedSourceModel;
import com.seizia.chromite.model.sql.semantics.model.select.SQLQueryRowsCteSubqueryModel;
import com.seizia.chromite.model.sql.semantics.model.select.SQLQueryRowsSourceModel;
import com.seizia.chromite.model.sql.semantics.model.select.SQLQueryRowsTableDataModel;
import com.seizia.chromite.model.stm.STMTreeNode;
import org.antlr.v4.runtime.misc.Interval;
import org.jkiss.code.NotNull;
import org.jkiss.code.Nullable;
import org.jkiss.utils.Pair;

import java.util.List;
import java.util.stream.Stream;

/**
 * Describes INSERT, UPDATE, DELETE or MERGE with the common table expressions written before it
 * <p>
 * 설계: SELECT의 WITH({@link com.seizia.chromite.model.sql.semantics.model.select.SQLQueryRowsCteModel})는 그 자체가 행을 내는 원천이지만
 * 이 문장들은 행을 내지 않으므로 따로 둔다. 하위 쿼리의 모델과 이름을 찾는 맥락은 SELECT와 같은 것을 쓴다.
 * <p>
 * 바뀌는 테이블의 이름은 실제 테이블에서 먼저 찾는다. 대부분의 DB는 그 자리에서 WITH의 이름을 보지 않고,
 * SQL Server는 {@code WITH d AS (…) DELETE FROM d}처럼 본다.
 * <p>
 * 변경 이력:
 * - 2026-12-30 처음 만듦 (작업 1340, docs/chromite/swing-sql-completion.md "INSERT, UPDATE, DELETE, MERGE 앞의 WITH")
 */
public class SQLQueryWithStatementModel extends SQLQueryModelContent {
    @NotNull
    private final List<SQLQueryRowsCteSubqueryModel> subqueries;
    @NotNull
    private final SQLQueryModelContent statement;
    @Nullable
    private final SQLQueryLexicalScope sourcesScope;

    public SQLQueryWithStatementModel(
        @NotNull STMTreeNode syntaxNode,
        @NotNull List<SQLQueryRowsCteSubqueryModel> subqueries,
        @NotNull SQLQueryModelContent statement
    ) {
        super(
            syntaxNode.getRealInterval(),
            syntaxNode,
            Stream.concat(subqueries.stream(), Stream.of(statement)).toArray(SQLQueryNodeModel[]::new)
        );
        this.subqueries = List.copyOf(subqueries);
        this.statement = statement;

        SQLQueryRowsTableDataModel target = findTargetTable(statement);
        if (target != null) {
            target.markAsStatementTarget();
        }
        if (target == null || statement instanceof SQLQueryUpdateModel) {
            this.sourcesScope = null;
        } else {
            // These statements have no scope for every place of a table: FROM of the query behind INSERT, USING of MERGE.
            // UPDATE has them, and what is left there is the place of the columns to set.
            this.sourcesScope = new SQLQueryLexicalScope();
            this.sourcesScope.setInterval(Interval.of(target.getInterval().b + 2, Integer.MAX_VALUE));
            this.registerLexicalScope(this.sourcesScope);
        }
    }

    @Nullable
    private static SQLQueryRowsTableDataModel findTargetTable(@NotNull SQLQueryModelContent statement) {
        SQLQueryRowsSourceModel rows = switch (statement) {
            case SQLQueryInsertModel insert -> insert.getTableModel();
            case SQLQueryUpdateModel update -> update.getTargetRows();
            case SQLQueryDeleteModel delete -> delete.getRowsSource();
            case SQLQueryMergeModel merge -> merge.getTargetRows();
            default -> null;
        };
        if (rows instanceof SQLQueryRowsCorrelatedSourceModel aliased) {
            rows = aliased.getSource();
        }
        return rows instanceof SQLQueryRowsTableDataModel table ? table : null;
    }

    /**
     * Get all subqueries of WITH and the statement itself
     */
    @NotNull
    public List<SQLQueryModelContent> getAllParts() {
        return Stream.concat(this.subqueries.stream(), Stream.of(this.statement)).toList();
    }

    @Override
    public void resolveObjectAndRowsReferences(
        @NotNull SQLQueryRowsSourceContext context,
        @NotNull SQLQueryRecognitionContext statistics
    ) {
        SQLQueryRowsSourceContext cteContext = context.appendCteSources(this.subqueries.stream().map(
            q -> Pair.of(q.subqueryName, (SQLQueryRowsSourceModel) q)
        ).toList());
        this.subqueries.forEach(q -> q.resolveRowSources(cteContext, statistics));
        this.statement.resolveObjectAndRowsReferences(cteContext, statistics);
        if (this.sourcesScope != null) {
            this.sourcesScope.setSymbolsOrigin(new SQLQuerySymbolOrigin.KnownRowsSources(cteContext));
        }
    }

    @Override
    public boolean tryResolveValueRelations(@NotNull SQLQueryRowsDataContext context, @NotNull SQLQueryRecognitionContext statistics) {
        // In the written order: a subquery may read those before it
        for (SQLQueryRowsCteSubqueryModel subquery : this.subqueries) {
            if (!subquery.tryResolveValueRelations(context, statistics)) {
                return false;
            }
        }
        return this.statement.tryResolveValueRelations(context, statistics);
    }

    @Nullable
    @Override
    protected <R, T> R applyImpl(@NotNull SQLQueryNodeModelVisitor<T, R> visitor, @NotNull T arg) {
        return visitor.visitTableStatementWith(this, arg);
    }
}
