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
import com.seizia.chromite.model.sql.semantics.SQLQuerySymbolEntry;
import com.seizia.chromite.model.sql.semantics.SQLQuerySymbolOrigin;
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
import org.antlr.v4.runtime.misc.Interval;
import org.jkiss.code.NotNull;
import org.jkiss.code.Nullable;

import java.util.ArrayList;
import java.util.List;
import java.util.stream.Stream;

/**
 * Describes MERGE statement
 * <p>
 * 설계: 대상과 USING의 원본을 따로 둔다. ON은 둘의 열을 모두 보지만, 가지({@link SQLQueryMergeBranchModel})는 종류에 따라 한쪽만 본다.
 * <p>
 * 변경 이력:
 * - 2026-12-30 새로 만듦 (작업 1277, docs/chromite/swing-sql-completion.md "MERGE 문장")
 */
public class SQLQueryMergeModel extends SQLQueryModelContent {
    @Nullable
    private final SQLQueryRowsSourceModel targetRows;
    @Nullable
    private final SQLQueryRowsSourceModel sourceRows;
    @Nullable
    private final SQLQueryValueExpression condition;
    @NotNull
    private final List<SQLQueryMergeBranchModel> branches;
    @Nullable
    private final SQLQueryLexicalScope conditionScope;
    @Nullable
    private final SQLQueryLexicalScope tailScope;

    private SQLQueryMergeModel(
        @NotNull STMTreeNode syntaxNode,
        @Nullable SQLQueryRowsSourceModel targetRows,
        @Nullable SQLQueryRowsSourceModel sourceRows,
        @Nullable SQLQueryValueExpression condition,
        @NotNull List<SQLQueryMergeBranchModel> branches,
        @Nullable SQLQueryLexicalScope conditionScope,
        @Nullable SQLQueryLexicalScope tailScope
    ) {
        super(
            syntaxNode.getRealInterval(),
            syntaxNode,
            Stream.concat(Stream.of(targetRows, sourceRows, condition), branches.stream()).toArray(SQLQueryNodeModel[]::new)
        );
        this.targetRows = targetRows;
        this.sourceRows = sourceRows;
        this.condition = condition;
        this.branches = branches;
        this.conditionScope = conditionScope;
        this.tailScope = tailScope;
        if (conditionScope != null) {
            this.registerLexicalScope(conditionScope);
        }
        if (tailScope != null) {
            this.registerLexicalScope(tailScope);
        }
    }

    @NotNull
    public static SQLQueryModelContent recognize(@NotNull SQLQueryModelRecognizer recognizer, @NotNull STMTreeNode node) {
        STMTreeNode onNode = node.findFirstChildOfName(STMKnownRuleNames.ON_TERM);
        STMTreeNode conditionNode = node.findFirstChildOfName(STMKnownRuleNames.searchCondition);
        STMTreeNode tailNode = node.findFirstChildOfName(STMKnownRuleNames.mergeTail);
        List<STMTreeNode> branchNodes = node.findChildrenOfName(STMKnownRuleNames.mergeBranch);

        SQLQueryRowsSourceModel targetRows = collectTargetRows(recognizer, node.findFirstChildOfName(STMKnownRuleNames.mergeTarget));
        STMTreeNode sourceNode = node.findFirstChildOfName(STMKnownRuleNames.mergeSource);
        STMTreeNode sourceTableNode = sourceNode == null ? null : sourceNode.findFirstChildOfName(STMKnownRuleNames.tableReference);
        // Nothing is written after USING yet: the rule matched no text
        SQLQueryRowsSourceModel sourceRows = sourceTableNode == null || sourceTableNode.getChildCount() == 0
            ? null : recognizer.collectQueryExpression(sourceTableNode);

        int end = tailNode == null ? Integer.MAX_VALUE : tailNode.getRealInterval().a - 1;
        SQLQueryLexicalScope conditionScope = null;
        SQLQueryValueExpression condition = null;
        if (onNode != null) {
            try (SQLQueryModelRecognizer.LexicalScopeHolder holder = recognizer.openScope()) {
                conditionScope = holder.lexicalScope;
                condition = conditionNode == null ? null : recognizer.collectValueExpression(conditionNode, conditionScope);
            }
            conditionScope.setInterval(Interval.of(
                onNode.getRealInterval().b + 2,
                branchNodes.isEmpty() ? end : branchNodes.getFirst().getRealInterval().a - 1
            ));
        }

        List<SQLQueryMergeBranchModel> branches = new ArrayList<>(branchNodes.size());
        for (int i = 0; i < branchNodes.size(); i++) {
            branches.add(SQLQueryMergeBranchModel.recognize(
                recognizer,
                branchNodes.get(i),
                i + 1 < branchNodes.size() ? branchNodes.get(i + 1).getRealInterval().a - 1 : end
            ));
        }

        SQLQueryLexicalScope tailScope = null;
        if (tailNode != null) {
            tailScope = new SQLQueryLexicalScope();
            tailScope.setInterval(Interval.of(tailNode.findFirstNonErrorChild().getRealInterval().b + 2, Integer.MAX_VALUE));
        }
        return new SQLQueryMergeModel(node, targetRows, sourceRows, condition, branches, conditionScope, tailScope);
    }

    @Nullable
    private static SQLQueryRowsSourceModel collectTargetRows(
        @NotNull SQLQueryModelRecognizer recognizer,
        @Nullable STMTreeNode targetNode
    ) {
        STMTreeNode tableNode = targetNode == null ? null : targetNode.findFirstChildOfName(STMKnownRuleNames.nonjoinedTableReference);
        if (tableNode == null) {
            return null;
        }
        SQLQueryRowsSourceModel rows = recognizer.collectQueryExpression(tableNode);
        // An alias behind the hints is not a part of the table reference
        STMTreeNode correlationNode = targetNode.findFirstChildOfName(STMKnownRuleNames.correlationSpecification);
        STMTreeNode aliasNode = correlationNode == null ? null : correlationNode.findFirstChildOfName(STMKnownRuleNames.correlationName);
        SQLQuerySymbolEntry alias = aliasNode == null ? null : recognizer.collectIdentifier(aliasNode, null);
        return alias == null ? rows : new SQLQueryRowsCorrelatedSourceModel(targetNode, rows, alias, List.of());
    }

    @Nullable
    public SQLQueryRowsSourceModel getTargetRows() {
        return this.targetRows;
    }

    @Nullable
    public SQLQueryRowsSourceModel getSourceRows() {
        return this.sourceRows;
    }

    @Nullable
    public SQLQueryValueExpression getCondition() {
        return this.condition;
    }

    @NotNull
    public List<SQLQueryMergeBranchModel> getBranches() {
        return this.branches;
    }

    @Override
    public void resolveObjectAndRowsReferences(@NotNull SQLQueryRowsSourceContext context, @NotNull SQLQueryRecognitionContext statistics) {
        SQLQueryRowsSourceContext target = this.targetRows == null ? context : this.targetRows.resolveRowSources(context, statistics);
        SQLQueryRowsSourceContext source = this.sourceRows == null ? context : this.sourceRows.resolveRowSources(context, statistics);
        SQLQueryRowsSourceContext both = target.combine(source);
        if (this.condition != null) {
            this.condition.resolveRowSources(both, statistics);
        }
        for (SQLQueryMergeBranchModel branch : this.branches) {
            branch.resolveRowSources(target, source, both, statistics);
        }
    }

    @Override
    public boolean tryResolveValueRelations(@NotNull SQLQueryRowsDataContext context, @NotNull SQLQueryRecognitionContext statistics) {
        SQLQueryRowsDataContext target = context;
        if (this.targetRows != null) {
            if (!this.targetRows.tryResolveValueRelations(context, statistics)) {
                return false;
            }
            target = this.targetRows.getRowsDataContext();
        }
        SQLQueryRowsDataContext source = context;
        if (this.sourceRows != null) {
            if (!this.sourceRows.tryResolveValueRelations(context, statistics)) {
                return false;
            }
            source = this.sourceRows.getRowsDataContext();
        }
        SQLQueryRowsDataContext both = target.combine(source);

        if (this.condition != null && !this.condition.tryResolveValueRelations(both, statistics)) {
            return false;
        }
        for (SQLQueryMergeBranchModel branch : this.branches) {
            if (!branch.tryResolveValueRelations(target, source, both, statistics)) {
                return false;
            }
        }

        SQLQuerySymbolOrigin bothOrigin = new SQLQuerySymbolOrigin.RowsDataRef(both);
        if (this.conditionScope != null) {
            this.conditionScope.setSymbolsOrigin(bothOrigin);
        }
        if (this.tailScope != null) {
            this.tailScope.setSymbolsOrigin(bothOrigin);
        }
        if (this.tailScope != null || this.conditionScope != null && this.branches.isEmpty()) {
            this.setTailOrigin(bothOrigin);
        } else if (this.branches.isEmpty() && this.sourceRows != null) {
            this.setTailOrigin(this.sourceRows.getTailOrigin());
        }
        return true;
    }

    @Nullable
    @Override
    protected <R, T> R applyImpl(@NotNull SQLQueryNodeModelVisitor<T, R> visitor, @NotNull T arg) {
        return visitor.visitTableStatementMerge(this, arg);
    }
}
