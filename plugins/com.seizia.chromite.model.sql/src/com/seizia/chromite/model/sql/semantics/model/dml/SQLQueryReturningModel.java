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
import com.seizia.chromite.model.sql.semantics.SQLQueryModelRecognizer;
import com.seizia.chromite.model.sql.semantics.SQLQueryRecognitionContext;
import com.seizia.chromite.model.sql.semantics.SQLQuerySymbolOrigin;
import com.seizia.chromite.model.sql.semantics.context.SQLQueryRowsDataContext;
import com.seizia.chromite.model.sql.semantics.context.SQLQueryRowsSourceContext;
import com.seizia.chromite.model.sql.semantics.model.SQLQueryNodeModel;
import com.seizia.chromite.model.sql.semantics.model.SQLQueryNodeModelVisitor;
import com.seizia.chromite.model.sql.semantics.model.expressions.SQLQueryValueExpression;
import com.seizia.chromite.model.stm.STMKnownRuleNames;
import com.seizia.chromite.model.stm.STMTreeNode;
import com.seizia.chromite.model.stm.STMUtils;
import org.antlr.v4.runtime.misc.Interval;
import org.jkiss.code.NotNull;
import org.jkiss.code.Nullable;

import java.util.List;
import java.util.Set;

/**
 * Describes RETURNING of an INSERT, UPDATE or DELETE
 * <p>
 * 설계: 문장의 마지막 하위 노드로 둔다. 그래야 그 앞의 조건이나 쿼리의 범위가 RETURNING 뒤까지 닿지 않는다.
 * <p>
 * 변경 이력:
 * - 2026-12-30 새로 만듦 (작업 1364, docs/chromite/swing-sql-completion.md "RETURNING과 괄호로 묶은 INSERT의 쿼리")
 */
public class SQLQueryReturningModel extends SQLQueryNodeModel {

    @NotNull
    private final List<SQLQueryValueExpression> values;
    @NotNull
    private final SQLQueryLexicalScope scope;

    private SQLQueryReturningModel(
        @NotNull STMTreeNode syntaxNode,
        @NotNull List<SQLQueryValueExpression> values,
        @NotNull SQLQueryLexicalScope scope
    ) {
        super(syntaxNode.getRealInterval(), syntaxNode, values.toArray(SQLQueryNodeModel[]::new));
        this.values = values;
        this.scope = scope;
        this.registerLexicalScope(scope);
    }

    /**
     * @param statementNode the INSERT, UPDATE or DELETE
     */
    @Nullable
    static SQLQueryReturningModel recognize(@NotNull SQLQueryModelRecognizer recognizer, @NotNull STMTreeNode statementNode) {
        STMTreeNode node = statementNode.findFirstChildOfName(STMKnownRuleNames.returningClause);
        if (node == null) {
            return null;
        }
        STMTreeNode listNode = node.findFirstChildOfName(STMKnownRuleNames.selectList);
        try (SQLQueryModelRecognizer.LexicalScopeHolder holder = recognizer.openScope()) {
            SQLQueryLexicalScope scope = holder.lexicalScope;
            List<SQLQueryValueExpression> values = listNode == null ? List.of() : STMUtils.expandSubtree(
                listNode,
                Set.of(STMKnownRuleNames.selectList, STMKnownRuleNames.selectSublist, STMKnownRuleNames.derivedColumn),
                Set.of(STMKnownRuleNames.valueExpression)
            ).stream().map(value -> recognizer.collectValueExpression(value, scope)).toList();
            scope.setInterval(Interval.of(node.findFirstNonErrorChild().getRealInterval().b + 2, Integer.MAX_VALUE));
            return new SQLQueryReturningModel(node, values, scope);
        }
    }

    void resolveRowSources(@NotNull SQLQueryRowsSourceContext context, @NotNull SQLQueryRecognitionContext statistics) {
        this.values.forEach(value -> value.resolveRowSources(context, statistics));
    }

    boolean tryResolveValueRelations(@NotNull SQLQueryRowsDataContext context, @NotNull SQLQueryRecognitionContext statistics) {
        SQLQuerySymbolOrigin origin = new SQLQuerySymbolOrigin.RowsDataRef(context);
        this.scope.setSymbolsOrigin(origin);
        this.setTailOrigin(origin);
        return this.values.stream().allMatch(value -> value.tryResolveValueRelations(context, statistics));
    }

    @Nullable
    @Override
    protected <R, T> R applyImpl(@NotNull SQLQueryNodeModelVisitor<T, R> visitor, @NotNull T arg) {
        return visitor.visitTableStatementReturning(this, arg);
    }
}
