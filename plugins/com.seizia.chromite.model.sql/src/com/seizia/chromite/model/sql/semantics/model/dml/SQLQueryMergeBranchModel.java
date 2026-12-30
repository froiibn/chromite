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
import com.seizia.chromite.model.sql.semantics.model.expressions.SQLQueryValueTargetReferenceExpression;
import com.seizia.chromite.model.stm.STMKnownRuleNames;
import com.seizia.chromite.model.stm.STMTreeNode;
import com.seizia.chromite.model.stm.STMTreeTermNode;
import org.antlr.v4.runtime.misc.Interval;
import org.jkiss.code.NotNull;
import org.jkiss.code.Nullable;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.stream.Stream;

/**
 * Describes one WHEN of the MERGE statement
 * <p>
 * 설계: 가지마다 볼 수 있는 행이 다르다. {@code MATCHED}는 대상과 원본, {@code NOT MATCHED}는 원본, {@code NOT MATCHED BY SOURCE}는 대상이다.
 * 바꾸거나 넣을 열의 이름은 언제나 대상에서만 찾는다. 이 자리들이 한 가지 안에서 번갈아 나오므로 자리마다 범위({@link Part})를 하나씩 둔다.
 * <p>
 * 변경 이력:
 * - 2026-12-30 자리를 모으는 코드를 INSERT의 ON CONFLICT와 함께 씀 (작업 1348, docs/chromite/swing-sql-completion.md "이미 있는 행을 만난 INSERT")
 * - 2026-12-30 새로 만듦 (작업 1277, docs/chromite/swing-sql-completion.md "MERGE 문장")
 */
public class SQLQueryMergeBranchModel extends SQLQueryNodeModel {

    private enum Rows {
        TARGET,
        SOURCE,
        BOTH
    }

    enum PartKind {
        SET_TARGET,
        INSERT_COLUMN,
        VALUE
    }

    record Part(@NotNull SQLQueryLexicalScope scope, @NotNull PartKind kind) {
        void setOrigin(@NotNull SQLQueryRowsDataContext target, @NotNull SQLQueryRowsDataContext visible) {
            this.scope.setSymbolsOrigin(switch (this.kind) {
                case SET_TARGET -> new SQLQuerySymbolOrigin.SyntaxBasedFromRowsData(target);
                case INSERT_COLUMN -> new SQLQuerySymbolOrigin.ColumnNameFromRowsData(target);
                case VALUE -> new SQLQuerySymbolOrigin.RowsDataRef(visible);
            });
        }
    }

    @NotNull
    private final Rows visibleRows;
    @NotNull
    private final List<SQLQueryValueExpression> conditions;
    @NotNull
    private final List<SQLQueryUpdateSetClauseModel> setClauses;
    @NotNull
    private final List<SQLQueryValueExpression> insertColumns;
    @NotNull
    private final List<SQLQueryValueExpression> insertValues;
    @NotNull
    private final List<Part> parts;

    private SQLQueryMergeBranchModel(
        @NotNull STMTreeNode syntaxNode,
        @NotNull Rows visibleRows,
        @NotNull List<SQLQueryValueExpression> conditions,
        @NotNull List<SQLQueryUpdateSetClauseModel> setClauses,
        @NotNull List<SQLQueryValueExpression> insertColumns,
        @NotNull List<SQLQueryValueExpression> insertValues,
        @NotNull List<Part> parts
    ) {
        super(
            syntaxNode.getRealInterval(),
            syntaxNode,
            Stream.of(conditions, setClauses, insertColumns, insertValues).flatMap(List::stream).toArray(SQLQueryNodeModel[]::new)
        );
        this.visibleRows = visibleRows;
        this.conditions = conditions;
        this.setClauses = setClauses;
        this.insertColumns = insertColumns;
        this.insertValues = insertValues;
        this.parts = parts;
        for (Part part : parts) {
            this.registerLexicalScope(part.scope);
        }
    }

    /**
     * @param end the last position of the branch, behind its text when nothing follows it
     */
    @NotNull
    static SQLQueryMergeBranchModel recognize(@NotNull SQLQueryModelRecognizer recognizer, @NotNull STMTreeNode node, int end) {
        STMTreeNode sideNode = node.findFirstChildOfName(STMKnownRuleNames.mergeSide);
        Rows visibleRows = node.findFirstChildOfName(STMKnownRuleNames.NOT_TERM) == null ? Rows.BOTH
            : sideNode != null && sideNode.getTextContent().toUpperCase(Locale.ROOT).endsWith("SOURCE") ? Rows.TARGET : Rows.SOURCE;

        List<SQLQueryValueExpression> conditions = new ArrayList<>();
        List<SQLQueryUpdateSetClauseModel> setClauses = new ArrayList<>();
        List<SQLQueryValueExpression> insertColumns = new ArrayList<>();
        List<SQLQueryValueExpression> insertValues = new ArrayList<>();
        List<Part> parts = new ArrayList<>();
        try (SQLQueryModelRecognizer.LexicalScopeHolder holder = recognizer.openScope()) {
            SQLQueryLexicalScope items = holder.lexicalScope;

            STMTreeNode andNode = node.findFirstChildOfName(STMKnownRuleNames.AND_TERM);
            if (andNode != null) {
                STMTreeNode thenNode = node.findFirstChildOfName(STMKnownRuleNames.THEN_TERM);
                addPart(parts, PartKind.VALUE, andNode, thenNode, end);
                STMTreeNode conditionNode = node.findFirstChildOfName(STMKnownRuleNames.searchCondition);
                if (conditionNode != null) {
                    conditions.add(recognizer.collectValueExpression(conditionNode, items));
                }
            }

            STMTreeNode actionNode = node.findFirstChildOfName(STMKnownRuleNames.mergeAction);
            STMTreeNode statementNode = actionNode == null ? null : actionNode.findFirstNonErrorChild();
            if (statementNode != null) {
                STMTreeNode whereNode = statementNode.findFirstChildOfName(STMKnownRuleNames.whereClause);
                STMTreeNode deleteNode = statementNode.findFirstChildOfName(STMKnownRuleNames.mergeDelete); // of an UPDATE
                STMTreeNode deleteWhereNode = deleteNode == null ? null : deleteNode.findFirstChildOfName(STMKnownRuleNames.whereClause);

                STMTreeNode setNode = statementNode.findFirstChildOfName(STMKnownRuleNames.SET_TERM);
                if (setNode != null) {
                    int setEnd = whereNode != null ? whereNode.getRealInterval().a - 1
                        : deleteNode != null ? deleteNode.getRealInterval().a - 1 : end;
                    collectSetClauses(recognizer, statementNode, setNode, setEnd, items, setClauses, parts);
                }
                collectInsert(recognizer, statementNode, whereNode != null ? whereNode.getRealInterval().a - 1 : end, items,
                    insertColumns, insertValues, parts);

                if (whereNode != null) {
                    addPart(parts, PartKind.VALUE, whereNode.findFirstNonErrorChild(), deleteNode, end);
                    conditions.add(recognizer.collectValueExpression(whereNode, items));
                }
                if (deleteWhereNode != null) {
                    addPart(parts, PartKind.VALUE, deleteWhereNode.findFirstNonErrorChild(), null, end);
                    conditions.add(recognizer.collectValueExpression(deleteWhereNode, items));
                }
            }
        }
        return new SQLQueryMergeBranchModel(node, visibleRows, conditions, setClauses, insertColumns, insertValues, parts);
    }

    static void collectSetClauses(
        @NotNull SQLQueryModelRecognizer recognizer,
        @NotNull STMTreeNode statementNode,
        @NotNull STMTreeNode setNode,
        int end,
        @NotNull SQLQueryLexicalScope items,
        @NotNull List<SQLQueryUpdateSetClauseModel> setClauses,
        @NotNull List<Part> parts
    ) {
        STMTreeNode listNode = statementNode.findFirstChildOfName(STMKnownRuleNames.setClauseList);
        STMTreeNode before = setNode;
        STMTreeNode equalsNode = null;
        for (STMTreeNode child : listNode == null ? List.<STMTreeNode>of() : listNode.getChildren()) {
            if (child.getNodeName().equals(STMKnownRuleNames.setClause)) {
                equalsNode = child.findFirstChildOfName(STMKnownRuleNames.EQUALS_TERM);
                setClauses.add(SQLQueryUpdateModel.collectSetClause(recognizer, child, items));
            } else if (child.getNodeName().equals(STMKnownRuleNames.COMMA_TERM)) {
                addSetClauseParts(parts, before, equalsNode, child, end);
                before = child;
                equalsNode = null;
            }
        }
        addSetClauseParts(parts, before, equalsNode, null, end);
    }

    private static void addSetClauseParts(
        @NotNull List<Part> parts,
        @NotNull STMTreeNode before,
        @Nullable STMTreeNode equalsNode,
        @Nullable STMTreeNode after,
        int end
    ) {
        addPart(parts, PartKind.SET_TARGET, before, equalsNode != null ? equalsNode : after, end);
        if (equalsNode != null) {
            addPart(parts, PartKind.VALUE, equalsNode, after, end);
        }
    }

    private static void collectInsert(
        @NotNull SQLQueryModelRecognizer recognizer,
        @NotNull STMTreeNode statementNode,
        int end,
        @NotNull SQLQueryLexicalScope items,
        @NotNull List<SQLQueryValueExpression> insertColumns,
        @NotNull List<SQLQueryValueExpression> insertValues,
        @NotNull List<Part> parts
    ) {
        STMTreeNode columnsNode = statementNode.findFirstChildOfName(STMKnownRuleNames.mergeColumns);
        if (columnsNode != null) {
            addPart(parts, PartKind.INSERT_COLUMN, columnsNode.findFirstNonErrorChild(),
                columnsNode.findLastChildOfName(STMKnownRuleNames.RIGHT_PAREN_TERM), end);
            for (STMTreeNode columnNode : columnsNode.findChildrenOfName(STMKnownRuleNames.setTarget)) {
                insertColumns.add(SQLQueryUpdateModel.collectTarget(recognizer, columnNode));
            }
        }
        STMTreeNode valuesNode = statementNode.findFirstChildOfName(STMKnownRuleNames.mergeValues);
        if (valuesNode != null) {
            addPart(parts, PartKind.VALUE, valuesNode.findFirstNonErrorChild(),
                valuesNode.findLastChildOfName(STMKnownRuleNames.RIGHT_PAREN_TERM), end);
            for (STMTreeNode valueNode : valuesNode.findChildrenOfName(STMKnownRuleNames.updateValue)) {
                STMTreeNode expressionNode = valueNode.findFirstChildOfName(STMKnownRuleNames.valueExpression); // or DEFAULT
                if (expressionNode != null) {
                    insertValues.add(recognizer.collectValueExpression(expressionNode, items));
                }
            }
        }
    }

    /**
     * The place between two words, or up to the end of the branch when the second is not written yet.
     */
    static void addPart(
        @NotNull List<Part> parts,
        @NotNull PartKind kind,
        @NotNull STMTreeNode before,
        @Nullable STMTreeNode after,
        int end
    ) {
        int from = before.getRealInterval().b + 1;
        int to = after == null ? end : after.getRealInterval().a;
        if (from <= to) {
            SQLQueryLexicalScope scope = new SQLQueryLexicalScope();
            scope.setInterval(Interval.of(from, to));
            parts.add(new Part(scope, kind));
        }
    }

    /**
     * The words of the branch without its condition and values: {@code WHEN NOT MATCHED BY SOURCE THEN UPDATE}.
     */
    @NotNull
    public String getTitle() {
        List<String> words = new ArrayList<>();
        for (STMTreeNode child : this.getSyntaxNode().getChildren()) {
            STMTreeNode action = child.getNodeName().equals(STMKnownRuleNames.mergeAction) ? child.findFirstNonErrorChild() : null;
            if (action != null && !(action instanceof STMTreeTermNode)) {
                words.add(action.findFirstNonErrorChild().getTextContent()); // UPDATE, INSERT or DELETE without the rest
            } else if (!child.getNodeName().equals(STMKnownRuleNames.searchCondition)
                && !child.getNodeName().equals(STMKnownRuleNames.AND_TERM)) {
                words.add(child.getTextContent());
            }
        }
        return String.join(" ", words).toUpperCase(Locale.ROOT);
    }

    /**
     * The condition after AND, the WHERE of the action and the WHERE of the DELETE in an UPDATE, as far as they are there.
     */
    @NotNull
    public List<SQLQueryValueExpression> getConditions() {
        return this.conditions;
    }

    @NotNull
    public List<SQLQueryUpdateSetClauseModel> getSetClauses() {
        return this.setClauses;
    }

    @NotNull
    public List<SQLQueryValueExpression> getInsertColumns() {
        return this.insertColumns;
    }

    @NotNull
    public List<SQLQueryValueExpression> getInsertValues() {
        return this.insertValues;
    }

    void resolveRowSources(
        @NotNull SQLQueryRowsSourceContext target,
        @NotNull SQLQueryRowsSourceContext source,
        @NotNull SQLQueryRowsSourceContext both,
        @NotNull SQLQueryRecognitionContext statistics
    ) {
        SQLQueryRowsSourceContext visible = switch (this.visibleRows) {
            case TARGET -> target;
            case SOURCE -> source;
            case BOTH -> both;
        };
        for (SQLQueryValueExpression name : this.getTargetNames()) {
            name.resolveRowSources(target, statistics);
        }
        for (SQLQueryValueExpression value : this.getValues()) {
            value.resolveRowSources(visible, statistics);
        }
    }

    boolean tryResolveValueRelations(
        @NotNull SQLQueryRowsDataContext target,
        @NotNull SQLQueryRowsDataContext source,
        @NotNull SQLQueryRowsDataContext both,
        @NotNull SQLQueryRecognitionContext statistics
    ) {
        SQLQueryRowsDataContext visible = switch (this.visibleRows) {
            case TARGET -> target;
            case SOURCE -> source;
            case BOTH -> both;
        };
        for (SQLQueryValueExpression name : this.getTargetNames()) {
            if (!name.tryResolveValueRelations(target, statistics)) {
                return false;
            }
        }
        for (SQLQueryValueExpression value : this.getValues()) {
            if (!value.tryResolveValueRelations(visible, statistics)) {
                return false;
            }
        }
        for (Part part : this.parts) {
            part.setOrigin(target, visible);
        }
        return true;
    }

    @NotNull
    private List<SQLQueryValueExpression> getTargetNames() {
        return Stream.concat(this.setClauses.stream().flatMap(clause -> clause.targets.stream()), this.insertColumns.stream()).toList();
    }

    @NotNull
    private List<SQLQueryValueExpression> getValues() {
        return Stream.of(
            this.conditions.stream(),
            this.setClauses.stream().flatMap(clause -> clause.sources.stream()),
            this.insertValues.stream()
        ).flatMap(values -> values).toList();
    }

    @Nullable
    @Override
    protected <R, T> R applyImpl(@NotNull SQLQueryNodeModelVisitor<T, R> visitor, @NotNull T arg) {
        return visitor.visitTableStatementMergeBranch(this, arg);
    }
}
