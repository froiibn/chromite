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

import com.seizia.chromite.model.sql.SQLDialectFeatures;
import com.seizia.chromite.model.sql.SQLUtils;
import com.seizia.chromite.model.sql.semantics.SQLQueryLexicalScope;
import com.seizia.chromite.model.sql.semantics.SQLQueryModelRecognizer;
import com.seizia.chromite.model.sql.semantics.SQLQueryRecognitionContext;
import com.seizia.chromite.model.sql.semantics.SQLQuerySymbolEntry;
import com.seizia.chromite.model.sql.semantics.context.SQLQueryExprType;
import com.seizia.chromite.model.sql.semantics.context.SQLQueryLocalVariableInfo;
import com.seizia.chromite.model.sql.semantics.context.SQLQueryRowsDataContext;
import com.seizia.chromite.model.sql.semantics.context.SQLQueryRowsSourceContext;
import com.seizia.chromite.model.sql.semantics.model.SQLQueryNodeModel;
import com.seizia.chromite.model.sql.semantics.model.SQLQueryNodeModelVisitor;
import com.seizia.chromite.model.sql.semantics.model.expressions.SQLQueryValueExpression;
import com.seizia.chromite.model.sql.semantics.model.select.SQLQueryRowsTableDataModel;
import com.seizia.chromite.model.stm.STMKnownRuleNames;
import com.seizia.chromite.model.stm.STMTreeNode;
import org.jkiss.code.NotNull;
import org.jkiss.code.Nullable;

import java.util.ArrayList;
import java.util.List;
import java.util.stream.Stream;

/**
 * Describes ON CONFLICT and ON DUPLICATE KEY UPDATE of the INSERT statement
 * <p>
 * 설계: 여기서 볼 수 있는 행은 넣을 테이블의 이미 있는 행이다. 넣으려던 행은 {@code ON CONFLICT}에서만 {@code excluded}라는 이름으로 보이므로
 * 트리거의 {@code NEW}처럼 행을 가리키는 이름으로 둔다. 자리마다 범위를 하나씩 두는 방식은 {@link SQLQueryMergeBranchModel}과 같다.
 * <p>
 * 변경 이력:
 * - 2026-12-30 새로 만듦 (작업 1348, docs/chromite/swing-sql-completion.md "이미 있는 행을 만난 INSERT")
 */
public class SQLQueryInsertConflictModel extends SQLQueryNodeModel {

    private static final String EXCLUDED = "excluded";

    @NotNull
    private final List<SQLQueryValueExpression> keys;
    @NotNull
    private final List<SQLQueryUpdateSetClauseModel> setClauses;
    @NotNull
    private final List<SQLQueryValueExpression> conditions;
    @NotNull
    private final List<SQLQueryMergeBranchModel.Part> parts;
    private final boolean onConflict;
    @Nullable
    private SQLQueryRowsSourceContext visibleRows = null;

    private SQLQueryInsertConflictModel(
        @NotNull STMTreeNode syntaxNode,
        @NotNull List<SQLQueryValueExpression> keys,
        @NotNull List<SQLQueryUpdateSetClauseModel> setClauses,
        @NotNull List<SQLQueryValueExpression> conditions,
        @NotNull List<SQLQueryMergeBranchModel.Part> parts,
        boolean onConflict
    ) {
        super(
            syntaxNode.getRealInterval(),
            syntaxNode,
            Stream.of(keys, setClauses, conditions).flatMap(List::stream).toArray(SQLQueryNodeModel[]::new)
        );
        this.keys = keys;
        this.setClauses = setClauses;
        this.conditions = conditions;
        this.parts = parts;
        this.onConflict = onConflict;
        parts.forEach(part -> this.registerLexicalScope(part.scope()));
    }

    @NotNull
    static SQLQueryInsertConflictModel recognize(@NotNull SQLQueryModelRecognizer recognizer, @NotNull STMTreeNode node) {
        List<SQLQueryValueExpression> keys = new ArrayList<>();
        List<SQLQueryUpdateSetClauseModel> setClauses = new ArrayList<>();
        List<SQLQueryValueExpression> conditions = new ArrayList<>();
        List<SQLQueryMergeBranchModel.Part> parts = new ArrayList<>();
        STMTreeNode duplicateNode = node.findFirstChildOfName(STMKnownRuleNames.insertDuplicateUpdate);
        STMTreeNode targetNode = node.findFirstChildOfName(STMKnownRuleNames.insertConflictTarget);
        STMTreeNode updateNode = node.findFirstChildOfName(STMKnownRuleNames.insertConflictUpdate);
        try (SQLQueryModelRecognizer.LexicalScopeHolder holder = recognizer.openScope()) {
            SQLQueryLexicalScope items = holder.lexicalScope;
            if (targetNode != null) {
                STMTreeNode openNode = targetNode.findFirstChildOfName(STMKnownRuleNames.LEFT_PAREN_TERM);
                if (openNode != null) {
                    SQLQueryMergeBranchModel.addPart(parts, SQLQueryMergeBranchModel.PartKind.VALUE, openNode,
                        targetNode.findFirstChildOfName(STMKnownRuleNames.RIGHT_PAREN_TERM), Integer.MAX_VALUE);
                }
                for (STMTreeNode keyNode : targetNode.findChildrenOfName(STMKnownRuleNames.insertConflictKey)) {
                    keys.add(recognizer.collectValueExpression(keyNode.findFirstNonErrorChild(), items));
                }
                collectCondition(recognizer, targetNode, node.findFirstChildOfName(STMKnownRuleNames.DO_TERM), items, conditions, parts);
            }
            if (duplicateNode != null) {
                SQLQueryMergeBranchModel.collectSetClauses(
                    recognizer, duplicateNode, duplicateNode.findFirstNonErrorChild(), Integer.MAX_VALUE, items, setClauses, parts);
            } else if (updateNode != null) {
                STMTreeNode setNode = updateNode.findFirstChildOfName(STMKnownRuleNames.SET_TERM);
                STMTreeNode whereNode = updateNode.findFirstChildOfName(STMKnownRuleNames.whereClause);
                if (setNode != null) {
                    int setEnd = whereNode == null ? Integer.MAX_VALUE : whereNode.getRealInterval().a - 1;
                    SQLQueryMergeBranchModel.collectSetClauses(recognizer, updateNode, setNode, setEnd, items, setClauses, parts);
                }
                collectCondition(recognizer, updateNode, null, items, conditions, parts);
            }
        }
        return new SQLQueryInsertConflictModel(
            node, keys, setClauses, conditions, parts, node.findFirstChildOfName(STMKnownRuleNames.KEY_TERM) == null);
    }

    private static void collectCondition(
        @NotNull SQLQueryModelRecognizer recognizer,
        @NotNull STMTreeNode node,
        @Nullable STMTreeNode after,
        @NotNull SQLQueryLexicalScope items,
        @NotNull List<SQLQueryValueExpression> conditions,
        @NotNull List<SQLQueryMergeBranchModel.Part> parts
    ) {
        STMTreeNode whereNode = node.findFirstChildOfName(STMKnownRuleNames.whereClause);
        if (whereNode != null) {
            SQLQueryMergeBranchModel.addPart(
                parts, SQLQueryMergeBranchModel.PartKind.VALUE, whereNode.findFirstNonErrorChild(), after, Integer.MAX_VALUE);
            conditions.add(recognizer.collectValueExpression(whereNode, items));
        }
    }

    /**
     * The words that start the clause: ON CONFLICT or ON DUPLICATE KEY UPDATE.
     */
    @NotNull
    public String getTitle() {
        return this.onConflict ? "ON CONFLICT" : "ON DUPLICATE KEY UPDATE";
    }

    /**
     * The columns and expressions in brackets after ON CONFLICT.
     */
    @NotNull
    public List<SQLQueryValueExpression> getKeys() {
        return this.keys;
    }

    @NotNull
    public List<SQLQueryUpdateSetClauseModel> getSetClauses() {
        return this.setClauses;
    }

    /**
     * The WHERE of the conflict target and the WHERE of the update, as far as they are there.
     */
    @NotNull
    public List<SQLQueryValueExpression> getConditions() {
        return this.conditions;
    }

    void resolveRowSources(
        @NotNull SQLQueryRowsTableDataModel table,
        @NotNull SQLQueryRowsSourceContext context,
        @NotNull SQLQueryRecognitionContext statistics
    ) {
        SQLQueryRowsSourceContext rows = this.onConflict ? withExcludedRow(table, context) : context;
        this.visibleRows = rows;
        this.children().forEach(expression -> expression.resolveRowSources(rows, statistics));
    }

    @NotNull
    private static SQLQueryRowsSourceContext withExcludedRow(
        @NotNull SQLQueryRowsTableDataModel table,
        @NotNull SQLQueryRowsSourceContext context
    ) {
        String name = SQLUtils.identifierToCanonicalForm(context.getDialect(), EXCLUDED, false, false);
        SQLQuerySymbolEntry entry = new SQLQuerySymbolEntry(table.getSyntaxNode(), name, EXCLUDED, null);
        SQLQueryLocalVariableInfo row = new SQLQueryLocalVariableInfo(
            entry, SQLDialectFeatures.LocalVariableKind.ROW_REFERENCE, SQLQueryExprType.UNKNOWN, table, false);
        entry.setDefinition(row);
        return context.withLocalVariables(context.getLocalVariables().withLocalVariable(row));
    }

    boolean tryResolveValueRelations(@NotNull SQLQueryRowsDataContext target, @NotNull SQLQueryRecognitionContext statistics) {
        SQLQueryRowsDataContext visible = this.visibleRows == null
            ? target : this.visibleRows.makeTuple(target.getColumnsList(), target.getPseudoColumnsList());
        if (!this.children().allMatch(expression -> expression.tryResolveValueRelations(visible, statistics))) {
            return false;
        }
        this.parts.forEach(part -> part.setOrigin(target, visible));
        return true;
    }

    @NotNull
    private Stream<SQLQueryValueExpression> children() {
        return Stream.of(
            this.keys.stream(),
            this.setClauses.stream().flatMap(clause -> Stream.concat(clause.targets.stream(), clause.sources.stream())),
            this.conditions.stream()
        ).flatMap(expressions -> expressions);
    }

    @Nullable
    @Override
    protected <R, T> R applyImpl(@NotNull SQLQueryNodeModelVisitor<T, R> visitor, @NotNull T arg) {
        return visitor.visitTableStatementInsertConflict(this, arg);
    }
}
