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
package com.seizia.chromite.model.sql.semantics.model.ddl;

import org.antlr.v4.runtime.misc.Interval;
import org.jkiss.code.NotNull;
import org.jkiss.code.Nullable;
import com.seizia.chromite.model.lsm.sql.impl.syntax.SQLStandardLexer;
import com.seizia.chromite.model.sql.semantics.SQLQueryLexicalScope;
import com.seizia.chromite.model.sql.semantics.SQLQueryModelRecognizer;
import com.seizia.chromite.model.sql.semantics.SQLQueryRecognitionContext;
import com.seizia.chromite.model.sql.semantics.SQLQuerySymbolOrigin;
import com.seizia.chromite.model.sql.semantics.context.SQLQueryRowsDataContext;
import com.seizia.chromite.model.sql.semantics.context.SQLQueryRowsSourceContext;
import com.seizia.chromite.model.sql.semantics.model.SQLQueryModelContent;
import com.seizia.chromite.model.sql.semantics.model.SQLQueryNodeModel;
import com.seizia.chromite.model.sql.semantics.model.SQLQueryNodeModelVisitor;
import com.seizia.chromite.model.sql.semantics.model.expressions.SQLQueryValueExpression;
import com.seizia.chromite.model.sql.semantics.model.select.SQLQueryRowsTableDataModel;
import com.seizia.chromite.model.stm.STMKnownRuleNames;
import com.seizia.chromite.model.stm.STMTreeNode;

import java.util.List;
import java.util.Objects;
import java.util.stream.Stream;

/**
 * Describes CREATE INDEX statement
 * <p>
 * 설계: 테이블과 괄호 안의 열, WHERE의 조건만 읽는다. 그 밖의 것(USING, INCLUDE, 저장 옵션)은 DB마다 달라 읽지 않는다.
 * <p>
 * 변경 이력:
 * - 2027-01-02 이름 없는 색인의 테이블을 읽음 (작업 1415, 같은 문서의 같은 절)
 * - 2027-01-02 WHERE의 조건을 읽음 (작업 1388, 같은 문서의 같은 절)
 * - 2026-12-30 새로 만듦 (작업 1363, docs/chromite/swing-sql-completion.md "비어 있는 값과 열 목록")
 */
public class SQLQueryIndexCreateModel extends SQLQueryModelContent {

    @NotNull
    private final SQLQueryRowsTableDataModel table;
    @NotNull
    private final List<SQLQueryValueExpression> columns;
    @Nullable
    private final SQLQueryLexicalScope columnsScope;
    @Nullable
    private final SQLQueryValueExpression condition;
    @Nullable
    private final SQLQueryLexicalScope conditionScope;

    private SQLQueryIndexCreateModel(
        @NotNull STMTreeNode syntaxNode,
        @NotNull SQLQueryRowsTableDataModel table,
        @NotNull List<SQLQueryValueExpression> columns,
        @Nullable SQLQueryLexicalScope columnsScope,
        @Nullable SQLQueryValueExpression condition,
        @Nullable SQLQueryLexicalScope conditionScope
    ) {
        super(
            syntaxNode.getRealInterval(),
            syntaxNode,
            Stream.concat(columns.stream(), Stream.ofNullable(condition)).toArray(SQLQueryNodeModel[]::new)
        );
        this.table = table;
        this.columns = columns;
        this.columnsScope = columnsScope;
        this.condition = condition;
        this.conditionScope = conditionScope;
        this.registerSubnode(table);
        if (columnsScope != null) {
            this.registerLexicalScope(columnsScope);
        }
        if (conditionScope != null) {
            this.registerLexicalScope(conditionScope);
        }
    }

    /**
     * @return null while there are neither brackets nor a condition behind the table
     */
    @Nullable
    public static SQLQueryIndexCreateModel recognize(@NotNull SQLQueryModelRecognizer recognizer, @NotNull STMTreeNode node) {
        STMTreeNode unnamedNode = node.findFirstChildOfName(STMKnownRuleNames.unnamedIndex);
        STMTreeNode tableNode = (unnamedNode == null ? node : unnamedNode).findFirstChildOfName(STMKnownRuleNames.tableName);
        STMTreeNode columnsNode = node.findFirstChildOfName(STMKnownRuleNames.indexColumns);
        STMTreeNode conditionNode = node.findFirstChildOfName(STMKnownRuleNames.indexCondition);
        STMTreeNode whereNode = conditionNode == null ? null
            : SQLQueryColumnConstraintSpec.findTerm(conditionNode, SQLStandardLexer.WHERE);
        SQLQueryLexicalScope columnsScope = columnsNode == null ? null : SQLQueryColumnConstraintSpec.findColumnsPlace(columnsNode);
        SQLQueryRowsTableDataModel table = tableNode == null || columnsScope == null && whereNode == null ? null
            : recognizer.collectTableReference(tableNode, false);
        if (table == null) {
            return null;
        }
        List<SQLQueryValueExpression> columns = columnsScope == null ? List.of()
            : columnsNode.findChildrenOfName(STMKnownRuleNames.indexColumn).stream()
                .map(column -> column.findFirstChildOfName(STMKnownRuleNames.valueExpression))
                .filter(Objects::nonNull)
                .map(value -> recognizer.collectValueExpression(value, columnsScope))
                .toList();
        if (whereNode == null) {
            return new SQLQueryIndexCreateModel(node, table, columns, columnsScope, null, null);
        }
        STMTreeNode expressionNode = conditionNode.findFirstChildOfName(STMKnownRuleNames.searchCondition);
        try (SQLQueryModelRecognizer.LexicalScopeHolder holder = recognizer.openScope()) {
            SQLQueryLexicalScope conditionScope = holder.lexicalScope;
            SQLQueryValueExpression condition = expressionNode == null ? null
                : recognizer.collectValueExpression(expressionNode, conditionScope);
            conditionScope.setInterval(Interval.of(whereNode.getRealInterval().b + 2, Integer.MAX_VALUE));
            return new SQLQueryIndexCreateModel(node, table, columns, columnsScope, condition, conditionScope);
        }
    }

    @Override
    public void resolveObjectAndRowsReferences(@NotNull SQLQueryRowsSourceContext context, @NotNull SQLQueryRecognitionContext statistics) {
        this.table.resolveObjectAndRowsReferences(context, statistics);
        this.columns.forEach(column -> column.resolveRowSources(context, statistics));
        if (this.condition != null) {
            this.condition.resolveRowSources(context, statistics);
        }
    }

    @Override
    public boolean tryResolveValueRelations(@NotNull SQLQueryRowsDataContext context, @NotNull SQLQueryRecognitionContext statistics) {
        if (!this.table.tryResolveValueRelations(context, statistics)) {
            return false;
        }
        SQLQueryRowsDataContext rows = this.table.getRowsDataContext();
        if (this.columnsScope != null) {
            this.columnsScope.setSymbolsOrigin(new SQLQuerySymbolOrigin.RowsDataRef(rows));
        }
        if (this.conditionScope != null) {
            this.conditionScope.setSymbolsOrigin(new SQLQuerySymbolOrigin.RowsDataRef(rows));
            this.setTailOrigin(this.conditionScope.getSymbolsOrigin());
        }
        return this.columns.stream().allMatch(column -> column.tryResolveValueRelations(rows, statistics))
            && (this.condition == null || this.condition.tryResolveValueRelations(rows, statistics));
    }

    @Nullable
    @Override
    protected <R, T> R applyImpl(@NotNull SQLQueryNodeModelVisitor<T, R> visitor, @NotNull T arg) {
        return visitor.visitCreateIndex(this, arg);
    }
}
