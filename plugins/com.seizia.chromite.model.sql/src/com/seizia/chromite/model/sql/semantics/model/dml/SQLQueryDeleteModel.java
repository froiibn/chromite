/*
 * DBeaver - Universal Database Manager
 * Copyright (C) 2010-2026 DBeaver Corp and others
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
package com.seizia.chromite.model.sql.semantics.model.dml;

import org.antlr.v4.runtime.misc.Interval;
import org.jkiss.code.NotNull;
import org.jkiss.code.Nullable;
import com.seizia.chromite.model.sql.semantics.*;
import com.seizia.chromite.model.sql.semantics.context.SQLQueryRowsDataContext;
import com.seizia.chromite.model.sql.semantics.context.SQLQueryRowsSourceContext;
import com.seizia.chromite.model.sql.semantics.model.SQLQueryModelContent;
import com.seizia.chromite.model.sql.semantics.model.SQLQueryNodeModel;
import com.seizia.chromite.model.sql.semantics.model.SQLQueryNodeModelVisitor;
import com.seizia.chromite.model.sql.semantics.model.expressions.SQLQueryValueExpression;
import com.seizia.chromite.model.sql.semantics.model.select.SQLQueryRowsCorrelatedSourceModel;
import com.seizia.chromite.model.sql.semantics.model.select.SQLQueryRowsSourceModel;
import com.seizia.chromite.model.stm.STMKnownRuleNames;
import com.seizia.chromite.model.stm.STMTreeNode;
import com.seizia.chromite.model.stm.STMTreeTermNode;

import java.util.Collections;
import java.util.List;
import java.util.Objects;
import java.util.stream.Stream;

/**
 * Describes DELETE statement
 * <p>
 * 설계: 조인({@code DELETE l FROM t l JOIN u …})은 SELECT의 FROM과 같은 모델로 읽는다. USING과 두 번째 FROM의 테이블은 지우는 테이블이
 * 아니므로 {@code getRowsSource()}에 넣지 않고 따로 두어, 조건의 이름을 풀 때만 함께 본다.
 * <p>
 * 변경 이력:
 * - 2027-01-02 Chromite: 조건의 괄호 안에도 지우는 테이블의 열을 보임. 범위를 등록하지 않아 문장 끝에서만 나왔다 (작업 1388, 같은 문서
 *   "비어 있는 값과 열 목록")
 * - 2026-12-30 Chromite: RETURNING을 읽음 (작업 1364, docs/chromite/swing-sql-completion.md "RETURNING과 괄호로 묶은 INSERT의 쿼리")
 * - 2026-12-30 Chromite: 조건을 하위 노드로 등록함: 그 안의 쿼리에도 자리마다 제 이름이 있음
 *   (작업 1347, docs/chromite/swing-sql-completion.md "INSERT, UPDATE, DELETE 안의 쿼리")
 * - 2026-12-30 Chromite: 지울 테이블 자리에 WITH의 이름을 내놓지 않음
 *   (작업 1340, docs/chromite/swing-sql-completion.md "INSERT, UPDATE, DELETE, MERGE 앞의 WITH")
 * - 2026-12-29 Chromite: 조인, USING, FROM 앞의 대상 이름을 읽음 (작업 1278, docs/chromite/swing-sql-completion.md "DELETE의 다른 테이블")
 */
public class SQLQueryDeleteModel extends SQLQueryModelContent {

    @Nullable
    private final SQLQueryValueExpression whereClause;
    @Nullable
    private final SQLQueryRowsSourceModel rowsSource;
    @NotNull
    private final List<SQLQueryRowsSourceModel> otherSources;
    @Nullable
    private final SQLQueryLexicalScope sourceScope;
    @Nullable
    private final SQLQueryLexicalScope conditionsScope;
    @Nullable
    private final SQLQueryLexicalScope tailScope;
    @Nullable
    private final SQLQueryReturningModel returning;

    private SQLQueryDeleteModel(
        @NotNull STMTreeNode syntaxNode,
        @Nullable SQLQueryRowsSourceModel rowsSource,
        @NotNull List<SQLQueryRowsSourceModel> otherSources,
        @Nullable SQLQueryValueExpression whereClause,
        @Nullable SQLQueryLexicalScope sourceScope,
        @Nullable SQLQueryLexicalScope conditionsScope,
        @Nullable SQLQueryLexicalScope tailScope,
        @Nullable SQLQueryReturningModel returning
    ) {
        super(
            syntaxNode.getRealInterval(),
            syntaxNode,
            Stream.concat(Stream.of(rowsSource, whereClause, returning), otherSources.stream()).toArray(SQLQueryNodeModel[]::new)
        );
        this.whereClause = whereClause;
        this.rowsSource = rowsSource;
        this.otherSources = otherSources;
        this.sourceScope = sourceScope;
        this.conditionsScope = conditionsScope;
        this.tailScope = tailScope;
        this.returning = returning;

        if (conditionsScope != null) {
            this.registerLexicalScope(conditionsScope);
        }
    }

    @NotNull
    public static SQLQueryModelContent recognize(@NotNull SQLQueryModelRecognizer recognizer, @NotNull STMTreeNode node) {
        STMTreeNode bareTableNode = node.findFirstChildOfName(STMKnownRuleNames.deleteTable); // DELETE t WHERE …
        STMTreeNode tableNameNode = (bareTableNode != null ? bareTableNode : node).findFirstChildOfName(STMKnownRuleNames.tableName);
        STMTreeNode joinNode = node.findFirstChildOfName(STMKnownRuleNames.deleteJoin);
        STMTreeNode joinedTableNode = joinNode == null ? null : joinNode.findFirstChildOfName(STMKnownRuleNames.joinedTable);
        STMTreeNode otherSourcesNode = node.findFirstChildOfName(STMKnownRuleNames.deleteSources);
        STMTreeNode aliasNode = node.findFirstChildOfName(STMKnownRuleNames.correlationName);
        STMTreeNode whereClauseNode = node.findFirstChildOfName(STMKnownRuleNames.whereClause);

        SQLQueryRowsSourceModel rowsSource;
        List<SQLQueryRowsSourceModel> otherSources;
        SQLQueryLexicalScope sourceScope;
        try (SQLQueryModelRecognizer.LexicalScopeHolder holder = recognizer.openScope()) {
            sourceScope = holder.lexicalScope;
            rowsSource = joinedTableNode != null ? recognizer.collectQueryExpression(joinedTableNode)
                : tableNameNode == null ? null : recognizer.collectTableReference(tableNameNode, false);
            otherSources = otherSourcesNode == null ? List.of() : otherSourcesNode.findNonErrorChildren().stream()
                .filter(source -> !(source instanceof STMTreeTermNode))
                .map(recognizer::collectQueryExpression)
                .filter(Objects::nonNull) // no table after USING yet
                .toList();

            List<STMTreeNode> immediateChildren = node.getChildren();
            STMTreeNode sourceNode = bareTableNode != null ? bareTableNode : joinNode != null ? joinNode : tableNameNode;
            int from = sourceNode != null ? immediateChildren.get(immediateChildren.indexOf(sourceNode) - 1).getRealInterval().b + 2
                : immediateChildren.size() <= 2 ? immediateChildren.get(immediateChildren.size() - 1).getRealInterval().b + 2
                : 0;
            int to = joinNode != null || otherSourcesNode != null
                ? whereClauseNode != null ? whereClauseNode.getRealInterval().a - 1 : Integer.MAX_VALUE
                : tableNameNode != null ? tableNameNode.getRealInterval().b
                : aliasNode != null ? aliasNode.getRealInterval().a - 1
                : Integer.MAX_VALUE;
            sourceScope.setInterval(Interval.of(from, to));
        }

        SQLQuerySymbolEntry alias = aliasNode == null ? null : recognizer.collectIdentifier(aliasNode, null);

        if (alias != null && rowsSource != null) {
            Interval correlatedRegion = Interval.of(rowsSource.getInterval().a, alias.getInterval().b);
            rowsSource = new SQLQueryRowsCorrelatedSourceModel(node, rowsSource, alias, Collections.emptyList());
        }

        SQLQueryLexicalScope tailScope;
        SQLQueryLexicalScope conditionsScope;
        SQLQueryValueExpression whereClauseExpr;
        if (whereClauseNode != null) {
            try (SQLQueryModelRecognizer.LexicalScopeHolder holder = recognizer.openScope()) {
                conditionsScope = holder.lexicalScope;
                whereClauseExpr = recognizer.collectValueExpression(whereClauseNode, conditionsScope);
            }
            STMTreeNode lastConditionKwNode =  whereClauseNode.findFirstNonErrorChild();
            int from = lastConditionKwNode != null ? lastConditionKwNode.getRealInterval().b + 2 : whereClauseNode.getRealInterval().a;
            int to = Integer.MAX_VALUE;
            conditionsScope.setInterval(Interval.of(from, to));
            tailScope = conditionsScope;
        } else {
            whereClauseExpr = null;
            conditionsScope = null;
            tailScope = sourceScope;
        }

        return new SQLQueryDeleteModel(
            node, rowsSource, otherSources, whereClauseExpr, sourceScope, conditionsScope, tailScope,
            SQLQueryReturningModel.recognize(recognizer, node)
        );
    }

    @Nullable
    public SQLQueryValueExpression getCondition() {
        return this.whereClause;
    }
    
    @Nullable
    public SQLQueryRowsSourceModel getRowsSource() {
        return this.rowsSource;
    }

    @Override
    public void resolveObjectAndRowsReferences(@NotNull SQLQueryRowsSourceContext context, @NotNull SQLQueryRecognitionContext statistics) {
        SQLQueryRowsSourceContext outerContext = context;
        if (this.rowsSource != null) {
            context = this.rowsSource.resolveRowSources(context, statistics);
        }
        for (SQLQueryRowsSourceModel source : this.otherSources) {
            context = context.combine(source.resolveRowSources(outerContext, statistics));
        }

        if (this.sourceScope != null) {
            // The place of the changed table alone: a name of WITH cannot stand there in most databases
            boolean isTargetOnly = this.getSyntaxNode().findFirstChildOfName(STMKnownRuleNames.deleteSources) == null
                && this.getSyntaxNode().findFirstChildOfName(STMKnownRuleNames.deleteJoin) == null;
            this.sourceScope.setSymbolsOrigin(
                new SQLQuerySymbolOrigin.RowsSourceRef(isTargetOnly ? context.withoutCteSources() : context));
        }

        if (this.whereClause != null) {
            this.whereClause.resolveRowSources(context, statistics);
        }
        if (this.returning != null) {
            this.returning.resolveRowSources(context, statistics);
        }
    }

    @Override
    public boolean tryResolveValueRelations(@NotNull SQLQueryRowsDataContext context, @NotNull SQLQueryRecognitionContext statistics) {
        SQLQueryRowsDataContext rowsContext;
        if (this.rowsSource != null) {
            if (!this.rowsSource.tryResolveValueRelations(context, statistics)) {
                return false;
            }
            rowsContext = this.rowsSource.getRowsDataContext();
        } else {
            rowsContext = context;
        }
        for (SQLQueryRowsSourceModel source : this.otherSources) {
            if (!source.tryResolveValueRelations(context, statistics)) {
                return false;
            }
            rowsContext = rowsContext.combine(source.getRowsDataContext());
        }

        if (this.whereClause != null) {
            if (!this.whereClause.tryResolveValueRelations(rowsContext, statistics)) {
                return false;
            }
        }

        if (this.conditionsScope != null) {
            this.conditionsScope.setSymbolsOrigin(new SQLQuerySymbolOrigin.RowsDataRef(rowsContext));
        }

        if (this.returning != null) {
            if (!this.returning.tryResolveValueRelations(rowsContext, statistics)) {
                return false;
            }
            this.setTailOrigin(this.returning.getTailOrigin());
        } else if (this.tailScope != null) {
            SQLQueryRowsSourceModel lastSource = this.otherSources.isEmpty() ? this.rowsSource : this.otherSources.getLast();
            // At the end of a join the names of its condition come next
            SQLQuerySymbolOrigin joinTail = this.tailScope == this.sourceScope && lastSource != null ? lastSource.getTailOrigin() : null;
            this.setTailOrigin(joinTail != null ? joinTail : this.tailScope.getSymbolsOrigin());
        }
        return true;
    }

    @Nullable
    @Override
    protected <R, T> R applyImpl(@NotNull SQLQueryNodeModelVisitor<T, R> visitor, @NotNull T arg) {
        return visitor.visitTableStatementDelete(this, arg);
    }
}
