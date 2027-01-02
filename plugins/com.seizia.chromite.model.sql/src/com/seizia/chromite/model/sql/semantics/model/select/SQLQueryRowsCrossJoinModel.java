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
package com.seizia.chromite.model.sql.semantics.model.select;

import org.antlr.v4.runtime.misc.Interval;
import org.jkiss.code.NotNull;
import org.jkiss.code.Nullable;
import com.seizia.chromite.model.sql.semantics.SQLQueryLexicalScope;
import com.seizia.chromite.model.sql.semantics.SQLQueryRecognitionContext;
import com.seizia.chromite.model.sql.semantics.SQLQuerySymbolOrigin;
import com.seizia.chromite.model.sql.semantics.context.SQLQueryRowsDataContext;
import com.seizia.chromite.model.sql.semantics.context.SQLQueryRowsSourceContext;
import com.seizia.chromite.model.sql.semantics.model.SQLQueryNodeModel;
import com.seizia.chromite.model.sql.semantics.model.SQLQueryNodeModelVisitor;
import com.seizia.chromite.model.stm.STMTreeNode;

import java.util.ArrayList;
import java.util.List;

/**
 * Describes cross join clause, and the APPLY of SQL Server and Oracle
 * <p>
 * 설계: {@code APPLY}의 오른쪽은 {@code LATERAL}처럼 왼쪽 테이블의 열을 본다. {@code a CROSS JOIN b CROSS APPLY c}는 트리에서 {@code b CROSS APPLY c}가
 * {@code CROSS JOIN}의 오른쪽에 들어가지만 {@code c}는 {@code a}의 열도 본다. 그런 앞 테이블을 {@link #addTablesBefore}로 받는다.
 * <p>
 * 변경 이력:
 * - 2027-01-02 Chromite: 서브쿼리 안의 {@code APPLY}와 {@code LATERAL}이 바깥 쿼리의 열도 봄 (작업 1431, 위와 같은 문서)
 * - 2027-01-02 Chromite: {@code CROSS JOIN}의 오른쪽에 든 {@code APPLY}와 {@code LATERAL}이 그 앞 테이블의 열도 봄 (작업 1426,
 *   docs/chromite/swing-sql-completion.md "CROSS APPLY와 OUTER APPLY")
 */
public class SQLQueryRowsCrossJoinModel extends SQLQueryRowsSetOperationModel
    implements SQLQueryNodeModel.NodeSubtreeTraverseControl<SQLQueryRowsSourceModel, SQLQueryRowsDataContext> {

    private final boolean isLateral;
    @NotNull
    private final List<SQLQueryRowsSourceModel> tablesBefore = new ArrayList<>(0);

    @Nullable
    private final SQLQueryLexicalScope rightSourceScope;

    public SQLQueryRowsCrossJoinModel(
        @NotNull Interval range,
        @NotNull STMTreeNode syntaxNode,
        @NotNull SQLQueryRowsSourceModel left,
        @NotNull SQLQueryRowsSourceModel right,
        @Nullable SQLQueryLexicalScope rightSourceScope,
        boolean isLateral
    ) {
        super(range, syntaxNode, left, right);
        this.rightSourceScope = rightSourceScope;
        this.isLateral = isLateral;

        if (rightSourceScope != null) {
            this.registerLexicalScope(rightSourceScope);
        }
    }

    public boolean isLateral() {
        return this.isLateral;
    }

    /**
     * Adds the left side of a join that has this lateral join in its right side.
     */
    public void addTablesBefore(@NotNull SQLQueryRowsSourceModel tables) {
        this.tablesBefore.add(tables);
    }

    @Override
    protected SQLQueryRowsSourceContext resolveRowSourcesImpl(
        @NotNull SQLQueryRowsSourceContext context,
        @NotNull SQLQueryRecognitionContext statistics
    ) {
        SQLQueryRowsSourceContext left = this.left.resolveRowSources(context, statistics);
        SQLQueryRowsSourceContext visible = context;
        if (this.isLateral) {
            visible = left;
            for (SQLQueryRowsSourceModel tables : this.tablesBefore) {
                visible = tables.getRowsSources().combine(visible);
            }
        }
        SQLQueryRowsSourceContext right = this.right != null
            ? this.right.resolveRowSources(visible, statistics)
            : context.resetAsUnresolved();
        SQLQueryRowsSourceContext combined = left.combine(right);
        return combined;
    }

    @Override
    public boolean overridesContextForChild(@NotNull SQLQueryRowsSourceModel child) {
        return this.isLateral && child == this.right;
    }

    @Nullable
    @Override
    public SQLQueryRowsDataContext getContextForChild(
        @NotNull SQLQueryRowsSourceModel child,
        @Nullable SQLQueryRowsDataContext defaultContext
    ) {
        if (!this.isLateral || child != this.right) {
            return defaultContext;
        }
        SQLQueryRowsDataContext visible = this.left.getRowsDataContext();
        for (SQLQueryRowsSourceModel tables : this.tablesBefore) {
            visible = tables.getRowsDataContext().combine(visible);
        }
        return defaultContext == null ? visible : visible.combineWithOuter(defaultContext);
    }

    @Override
    protected SQLQueryRowsDataContext resolveRowDataImpl(
        @NotNull SQLQueryRowsDataContext context,
        @NotNull SQLQueryRecognitionContext statistics
    ) {
        var rightSourceOrigin = new SQLQuerySymbolOrigin.RowsSourceRef(this.getRowsSources());
        if (this.rightSourceScope != null) {
            this.rightSourceScope.setSymbolsOrigin(rightSourceOrigin);
            this.setTailOrigin(rightSourceOrigin);
        }

        if (this.right != null) {
            return this.left.getRowsDataContext().combine(this.right.getRowsDataContext());
        } else {
            statistics.appendError(this.getSyntaxNode(), "Table to join is not specified");
            return this.left.getRowsDataContext();
        }
    }

    @Override
    protected <R, T> R applyImpl(@NotNull SQLQueryNodeModelVisitor<T, R> visitor, @NotNull T arg) {
        return visitor.visitRowsCrossJoin(this, arg);
    }
}