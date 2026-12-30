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

import org.jkiss.code.NotNull;
import org.jkiss.code.Nullable;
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

/**
 * Describes CREATE INDEX statement
 * <p>
 * 설계: 테이블과 괄호 안의 열만 읽는다. 괄호 뒤(WHERE, INCLUDE, 저장 옵션)는 DB마다 달라 읽지 않는다.
 * <p>
 * 변경 이력:
 * - 2026-12-30 새로 만듦 (작업 1363, docs/chromite/swing-sql-completion.md "비어 있는 값과 열 목록")
 */
public class SQLQueryIndexCreateModel extends SQLQueryModelContent {

    @NotNull
    private final SQLQueryRowsTableDataModel table;
    @NotNull
    private final List<SQLQueryValueExpression> columns;
    @NotNull
    private final SQLQueryLexicalScope columnsScope;

    private SQLQueryIndexCreateModel(
        @NotNull STMTreeNode syntaxNode,
        @NotNull SQLQueryRowsTableDataModel table,
        @NotNull List<SQLQueryValueExpression> columns,
        @NotNull SQLQueryLexicalScope columnsScope
    ) {
        super(syntaxNode.getRealInterval(), syntaxNode, columns.toArray(SQLQueryNodeModel[]::new));
        this.table = table;
        this.columns = columns;
        this.columnsScope = columnsScope;
        this.registerSubnode(table);
        this.registerLexicalScope(columnsScope);
    }

    /**
     * @return null while there are no brackets behind the table
     */
    @Nullable
    public static SQLQueryIndexCreateModel recognize(@NotNull SQLQueryModelRecognizer recognizer, @NotNull STMTreeNode node) {
        STMTreeNode tableNode = node.findFirstChildOfName(STMKnownRuleNames.tableName);
        STMTreeNode columnsNode = node.findFirstChildOfName(STMKnownRuleNames.indexColumns);
        SQLQueryLexicalScope scope = columnsNode == null ? null : SQLQueryColumnConstraintSpec.findColumnsPlace(columnsNode);
        SQLQueryRowsTableDataModel table = tableNode == null || scope == null ? null : recognizer.collectTableReference(tableNode, false);
        if (table == null) {
            return null;
        }
        List<SQLQueryValueExpression> columns = columnsNode.findChildrenOfName(STMKnownRuleNames.indexColumn).stream()
            .map(column -> column.findFirstChildOfName(STMKnownRuleNames.valueExpression))
            .filter(Objects::nonNull)
            .map(value -> recognizer.collectValueExpression(value, scope))
            .toList();
        return new SQLQueryIndexCreateModel(node, table, columns, scope);
    }

    @Override
    public void resolveObjectAndRowsReferences(@NotNull SQLQueryRowsSourceContext context, @NotNull SQLQueryRecognitionContext statistics) {
        this.table.resolveObjectAndRowsReferences(context, statistics);
        this.columns.forEach(column -> column.resolveRowSources(context, statistics));
    }

    @Override
    public boolean tryResolveValueRelations(@NotNull SQLQueryRowsDataContext context, @NotNull SQLQueryRecognitionContext statistics) {
        if (!this.table.tryResolveValueRelations(context, statistics)) {
            return false;
        }
        SQLQueryRowsDataContext rows = this.table.getRowsDataContext();
        this.columnsScope.setSymbolsOrigin(new SQLQuerySymbolOrigin.RowsDataRef(rows));
        return this.columns.stream().allMatch(column -> column.tryResolveValueRelations(rows, statistics));
    }

    @Nullable
    @Override
    protected <R, T> R applyImpl(@NotNull SQLQueryNodeModelVisitor<T, R> visitor, @NotNull T arg) {
        return visitor.visitCreateIndex(this, arg);
    }
}
