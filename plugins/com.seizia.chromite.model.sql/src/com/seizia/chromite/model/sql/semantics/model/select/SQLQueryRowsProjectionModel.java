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
package com.seizia.chromite.model.sql.semantics.model.select;

import org.antlr.v4.runtime.misc.Interval;
import org.jkiss.code.NotNull;
import org.jkiss.code.Nullable;
import com.seizia.chromite.Log;
import com.seizia.chromite.model.lsm.sql.impl.syntax.SQLStandardParser;
import com.seizia.chromite.model.sql.SQLDialectFeatures.ProjectionAliasVisibilityScope;
import com.seizia.chromite.model.sql.semantics.*;
import com.seizia.chromite.model.sql.semantics.context.SQLQueryResultColumn;
import com.seizia.chromite.model.sql.semantics.context.SQLQueryResultPseudoColumn;
import com.seizia.chromite.model.sql.semantics.context.SQLQueryRowsDataContext;
import com.seizia.chromite.model.sql.semantics.context.SQLQueryRowsSourceContext;
import com.seizia.chromite.model.sql.semantics.model.SQLQueryNodeModelVisitor;
import com.seizia.chromite.model.sql.semantics.model.SQLQueryTupleRefEntry;
import com.seizia.chromite.model.sql.semantics.model.expressions.SQLQueryValueExpression;
import com.seizia.chromite.model.sql.semantics.model.expressions.SQLQueryValueTupleReferenceExpression;
import com.seizia.chromite.model.stm.STMKnownRuleNames;
import com.seizia.chromite.model.stm.STMTreeNode;
import com.seizia.chromite.model.stm.STMTreeTermNode;

import java.util.EnumSet;
import java.util.Iterator;
import java.util.List;
import java.util.Objects;
import java.util.stream.Stream;

/**
 * Describes SELECT clause
 * <p>
 * 설계: 목록이 쉼표로 끝나면 범위를 닫지 않는다. 다음 항목은 아래 줄에 쓸 수 있고, 그 뒤에 오는 것은 블록의 {@code END}뿐이다.
 * <p>
 * 변경 이력:
 * - 2027-01-02 Chromite: 서브쿼리에서 안쪽 이름이 바깥 이름을 이기고, 별표가 자기 FROM의 열만 나타냄 (작업 1437,
 *   docs/chromite/swing-sql-completion.md "서브쿼리의 이름")
 * - 2026-12-30 Chromite: FROM 없는 SELECT의 WHERE를 읽음 (작업 1363, docs/chromite/swing-sql-completion.md "트리거의 NEW와 OLD")
 * - 2026-12-29 Chromite: 블록 안의 {@code SELECT a, ⏎ |}도 목록의 자리로 봄 (작업 1250, docs/chromite/swing-sql-completion.md
 *   "세미콜론 없이 이어진 문장")
 */
public class SQLQueryRowsProjectionModel extends SQLQueryRowsSourceModel {

    private static final Log log = Log.getLog(SQLQueryRowsProjectionModel.class);

    public static class FiltersData<T> {

        private static final FiltersData<?> EMPTY = new FiltersData<>(null, null, null, null);

        @SuppressWarnings("unchecked")
        public static <T> FiltersData<T> empty() {
            return (FiltersData<T>) EMPTY;
        }

        @NotNull
        public static <T> FiltersData<T> of(T where, T groupBy, T having, T orderBy) {
            return new FiltersData<T>(where, groupBy, having, orderBy);
        }

        public final T whereClause;
        public final T groupByClause;
        public final T havingClause;
        public final T orderByClause;

        private FiltersData(T where, T groupBy, T having, T orderBy) {
            this.whereClause = where;
            this.groupByClause = groupBy;
            this.havingClause = having;
            this.orderByClause = orderBy;
        }
    }

    @NotNull
    private final SQLQueryLexicalScope selectListScope;
    @NotNull
    
    private final SQLQueryRowsSourceModel fromSource; // from tableExpression
    @NotNull
    private final SQLQuerySelectionResultModel result; // selectList

    @NotNull
    private final FiltersData<SQLQueryValueExpression> filterExprs;
    @NotNull
    private final FiltersData<SQLQueryLexicalScope> filterScopes;

    @Nullable
    private final SQLQueryLexicalScope fromScope;
    @Nullable
    private final SQLQueryLexicalScope tailScope;

    public SQLQueryRowsProjectionModel(
        @NotNull STMTreeNode syntaxNode,
        @NotNull SQLQueryLexicalScope selectListScope,
        @NotNull SQLQueryRowsSourceModel fromSource,
        @Nullable SQLQueryLexicalScope fromScope,
        @NotNull FiltersData<SQLQueryValueExpression> filterExprs,
        @NotNull FiltersData<SQLQueryLexicalScope> filterScopes,
        @NotNull SQLQuerySelectionResultModel result,
        @Nullable SQLQueryLexicalScope tailScope
    ) {
        super(syntaxNode, fromSource, result, filterExprs.whereClause, filterExprs.havingClause, filterExprs.groupByClause, filterExprs.orderByClause);
        this.result = result;
        this.selectListScope = selectListScope;
        this.fromSource = fromSource;
        this.filterExprs = filterExprs;
        this.filterScopes = filterScopes;

        this.registerLexicalScope(selectListScope);
        if (fromScope != null) {
            this.registerLexicalScope(fromScope);
        }
        Stream.of(filterScopes.whereClause, filterScopes.havingClause, filterScopes.groupByClause, filterScopes.orderByClause)
            .filter(Objects::nonNull).forEach(this::registerLexicalScope);

        this.fromScope = fromScope;
        this.tailScope = tailScope;
    }

    @NotNull
    public SQLQueryRowsSourceModel getFromSource() {
        return fromSource;
    }

    @NotNull
    public SQLQuerySelectionResultModel getResult() {
        return result;
    }

    @Nullable
    public SQLQueryValueExpression getWhereClause() {
        return this.filterExprs.whereClause;
    }

    @Nullable
    public SQLQueryValueExpression getHavingClause() {
        return this.filterExprs.havingClause;
    }

    @Nullable
    public SQLQueryValueExpression getGroupByClause() {
        return this.filterExprs.groupByClause;
    }

    @Nullable
    public SQLQueryValueExpression getOrderByClause() {
        return this.filterExprs.orderByClause;
    }

    @Override
    protected SQLQueryRowsSourceContext resolveRowSourcesImpl(
        @NotNull SQLQueryRowsSourceContext context,
        @NotNull SQLQueryRecognitionContext statistics
    ) {
        if (this.fromScope != null) {
            this.fromScope.setSymbolsOrigin(new SQLQuerySymbolOrigin.RowsSourceRef(context));
        }

        SQLQueryRowsSourceContext resolvedContext = this.fromSource.resolveRowSources(context, statistics).setCteSourcesFrom(context);

        if (this.filterExprs.whereClause != null) {
            this.filterExprs.whereClause.resolveRowSources(resolvedContext, statistics);
        }
        if (this.filterExprs.havingClause != null) {
            this.filterExprs.havingClause.resolveRowSources(resolvedContext, statistics);
        }
        if (this.filterExprs.groupByClause != null) {
            this.filterExprs.groupByClause.resolveRowSources(resolvedContext, statistics);
        }
        if (this.filterExprs.orderByClause != null) {
            this.filterExprs.orderByClause.resolveRowSources(resolvedContext, statistics);
        }
        return resolvedContext.reset();
    }

    @Override
    protected SQLQueryRowsDataContext resolveRowDataImpl(
        @NotNull SQLQueryRowsDataContext context,
        @NotNull SQLQueryRecognitionContext statistics
    ) {
        SQLQueryRowsDataContext ownRows = this.fromSource.getRowsDataContext();
        SQLQueryRowsDataContext unresolvedResult = ownRows.combineWithOuter(context);
        this.selectListScope.setSymbolsOrigin(new SQLQuerySymbolOrigin.RowsDataRef(unresolvedResult));
        EnumSet<ProjectionAliasVisibilityScope> aliasVisibilities = this.getRowsSources().getDialect().getDialectFeatures().getProjectionAliasVisibilityScope();

        List<SQLQueryResultColumn> resultColumns = this.result.expandColumns(unresolvedResult, this, statistics);
        List<SQLQueryResultPseudoColumn> resultPseudoColumns = ownRows.getPseudoColumnsList().stream()
            .filter(s -> s.propagationPolicy.projected).toList();
        SQLQueryRowsDataContext resolvedResult = this.getRowsSources().makeTuple(this, resultColumns, resultPseudoColumns);

        SQLQueryRowsDataContext filtersContext = ownRows.combine(resolvedResult).combineWithOuter(context);
        if (this.filterExprs.whereClause != null) {
            SQLQueryRowsDataContext clauseCtx = aliasVisibilities.contains(ProjectionAliasVisibilityScope.WHERE)
                ? filtersContext
                : unresolvedResult;
            if (this.filterExprs.whereClause.tryResolveValueRelations(clauseCtx, statistics)) {
                this.filterScopes.whereClause.setSymbolsOrigin(new SQLQuerySymbolOrigin.RowsDataRef(clauseCtx));
            } else {
                return resolvedResult;
            }
        }
        if (this.filterExprs.havingClause != null) {
            SQLQueryRowsDataContext clauseCtx = aliasVisibilities.contains(ProjectionAliasVisibilityScope.HAVING)
                ? filtersContext
                : unresolvedResult;
            if (this.filterExprs.havingClause.tryResolveValueRelations(clauseCtx, statistics)) {
                this.filterScopes.havingClause.setSymbolsOrigin(new SQLQuerySymbolOrigin.RowsDataRef(clauseCtx));
            } else {
                return resolvedResult;
            }
        }
        if (this.filterExprs.groupByClause != null) { // TODO consider dropping certain pseudocolumns
            SQLQueryRowsDataContext clauseCtx = aliasVisibilities.contains(ProjectionAliasVisibilityScope.GROUP_BY)
                ? filtersContext
                : unresolvedResult;
            if (this.filterExprs.groupByClause.tryResolveValueRelations(clauseCtx, statistics)) {
                this.filterScopes.groupByClause.setSymbolsOrigin(new SQLQuerySymbolOrigin.RowsDataRef(clauseCtx));
            } else {
                return resolvedResult;
            }
        }
        if (this.filterExprs.orderByClause != null) {
            SQLQueryRowsDataContext clauseCtx = aliasVisibilities.contains(ProjectionAliasVisibilityScope.ORDER_BY)
                ? filtersContext
                : unresolvedResult;
            if (this.filterExprs.orderByClause.tryResolveValueRelations(clauseCtx, statistics)) {
                this.filterScopes.orderByClause.setSymbolsOrigin(new SQLQuerySymbolOrigin.RowsDataRef(clauseCtx));
            } else {
                return resolvedResult;
            }
        }

        if (this.tailScope != null) {
            this.setTailOrigin(this.tailScope == this.fromScope ? this.fromSource.getTailOrigin() : this.tailScope.getSymbolsOrigin());
        }

        return resolvedResult;
    }

    @Override
    protected <R, T> R applyImpl(@NotNull SQLQueryNodeModelVisitor<T, R> visitor, @NotNull T arg) {
        return visitor.visitRowsProjection(this, arg);
    }

    public static SQLQueryRowsSourceModel recognize(
        @NotNull STMTreeNode n,
        @NotNull List<SQLQueryRowsSourceModel> sourceModels,
        @NotNull SQLQueryModelRecognizer recognizer
    ) {
        return recognize(n, sourceModels, recognizer, SQLQueryRowsProjectionModel::new);
    }

    @FunctionalInterface
    public interface ProjectionModelCtor {
        SQLQueryRowsSourceModel apply(
            @NotNull STMTreeNode syntaxNode,
            @NotNull SQLQueryLexicalScope selectListScope,
            @NotNull SQLQueryRowsSourceModel fromSource,
            @Nullable SQLQueryLexicalScope fromScope,
            @NotNull FiltersData<SQLQueryValueExpression> filterExprs,
            @NotNull FiltersData<SQLQueryLexicalScope> filterScopes,
            @NotNull SQLQuerySelectionResultModel result,
            @Nullable SQLQueryLexicalScope tailScope
        );
    }

    @NotNull
    public static SQLQueryRowsSourceModel recognize(
        @NotNull STMTreeNode syntaxNode,
        @NotNull List<SQLQueryRowsSourceModel> sourceModels,
        @NotNull  SQLQueryModelRecognizer recognizer,
        @NotNull ProjectionModelCtor ctor
    ) {
        STMTreeNode selectListNode = syntaxNode.findFirstChildOfName(STMKnownRuleNames.selectList);
        if (selectListNode == null) {
            log.debug("Invalid querySpecification: missing selectList");
            return SQLQueryExpressionMapper.makeEmptyRowsModel(syntaxNode);
        }

        List<STMTreeNode> selectSublists = selectListNode.findChildrenOfName(STMKnownRuleNames.selectSublist);
        SQLQuerySelectionResultModel resultModel = new SQLQuerySelectionResultModel(selectListNode, selectSublists.size());

        SQLQueryLexicalScope selectListScope;
        STMTreeNode selectKeywordNode;
        try (SQLQueryModelRecognizer.LexicalScopeHolder selectListScopeHolder = recognizer.openScope()) {
            selectListScope = selectListScopeHolder.lexicalScope;
            selectKeywordNode = syntaxNode.findFirstChildOfName(STMKnownRuleNames.SELECT_TERM);
            if (selectKeywordNode == null) {
                log.debug("SELECT keyword is missing in projection model");
                return SQLQueryExpressionMapper.makeEmptyRowsModel(syntaxNode);
            }

            for (STMTreeNode selectSublist : selectSublists) {
                STMTreeNode sublistNode = selectSublist.findFirstNonErrorChild();
                if (sublistNode != null) {
                    switch (sublistNode.getNodeKindId()) { // selectSublist: (Asterisk|derivedColumn)? anyUnexpected??;
                        case SQLStandardParser.RULE_derivedColumn -> {
                            // derivedColumn: valueExpression (asClause)?; asClause: (AS)? columnName;
                            STMTreeNode exprNode = sublistNode.findFirstChildOfName(STMKnownRuleNames.valueExpression);
                            SQLQueryValueExpression expr = exprNode == null
                                ? null
                                : recognizer.collectValueExpression(exprNode, selectListScope);
                            if (expr instanceof SQLQueryValueTupleReferenceExpression tupleRef) {
                                if (tupleRef.getTupleRefEntry() != null) {
                                    recognizer.registerScopeItem(tupleRef.getTupleRefEntry());
                                }
                                resultModel.addTupleSpec(sublistNode, tupleRef);
                            } else {
                                STMTreeNode asClauseNode = sublistNode.findLastChildOfName(STMKnownRuleNames.asClause);
                                if (asClauseNode != null) {
                                    STMTreeNode columnNameNode = asClauseNode.findLastChildOfName(STMKnownRuleNames.columnName);
                                    SQLQuerySymbolEntry asColumnName = columnNameNode == null
                                        ? null
                                        : recognizer.collectIdentifier(columnNameNode, null);
                                    resultModel.addColumnSpec(sublistNode, expr, asColumnName);
                                } else {
                                    resultModel.addColumnSpec(sublistNode, expr);
                                }
                            }
                        }
                        case SQLStandardParser.RULE_anyUnexpected -> {
                            // TODO register these pieces in the lexical scope?
                            // error in query text, ignoring it
                        }
                        default -> {
                            if (STMKnownRuleNames.ASTERISK_TERM.equals(sublistNode.getNodeName())) {
                                SQLQueryTupleRefEntry tupleRefEntry = new SQLQueryTupleRefEntry(sublistNode);
                                recognizer.registerScopeItem(tupleRefEntry);
                                resultModel.addCompleteTupleSpec(sublistNode, tupleRefEntry);
                            }
                        }
                    }
                }
            }
        }

        STMTreeNode setQuantifierNode = syntaxNode.findFirstChildOfName(STMKnownRuleNames.setQuantifier);
        // keyword itself should not be included to the scope
        // antlr give us interval end as the pos of the las symbol of the keyword
        // so, move completion context to the place after the keyword and space
        int selectListScopeStart = (setQuantifierNode != null ? setQuantifierNode : selectKeywordNode).getRealInterval().b + 2;

        SQLQueryRowsSourceModel source = sourceModels.isEmpty()
            ? SQLQueryExpressionMapper.makeEmptyRowsModel(syntaxNode)
            : sourceModels.get(0);
        STMTreeNode tableExpr = syntaxNode.findFirstChildOfName(STMKnownRuleNames.tableExpression);
        if (tableExpr == null) {
            tableExpr = syntaxNode.findFirstChildOfName(STMKnownRuleNames.selectCondition); // WHERE without FROM
        }
        SQLQueryRowsSourceModel projectionModel;
        if (tableExpr != null) {
            selectListScope.setInterval(Interval.of(selectListScopeStart, tableExpr.getRealInterval().a - 1));
            SQLQueryLexicalScope fromScope = new SQLQueryLexicalScope();
            STMTreeNode[] filterNodes = new STMTreeNode[]{
                tableExpr.findFirstChildOfName(STMKnownRuleNames.whereClause),
                tableExpr.findFirstChildOfName(STMKnownRuleNames.groupByClause),
                tableExpr.findFirstChildOfName(STMKnownRuleNames.havingClause),
                tableExpr.findFirstChildOfName(STMKnownRuleNames.orderByClause)
            };
            SQLQueryValueExpression[] filterExprs = new SQLQueryValueExpression[filterNodes.length];
            SQLQueryLexicalScope[] scopes = new SQLQueryLexicalScope[filterNodes.length + 1];
            SQLQueryLexicalScope[] prevScopes = new SQLQueryLexicalScope[filterNodes.length + 1];
            STMTreeNode[] nextScopeNodes = new STMTreeNode[filterNodes.length + 1];
            {
                scopes[0] = fromScope;
                prevScopes[0] = selectListScope;
                int prevScopeIndex = 0;
                for (int i = 0; i < filterNodes.length; i++) {
                    STMTreeNode filterNode = filterNodes[i];
                    int scopeIndex = i + 1;
                    if (filterNode != null) {
                        try (SQLQueryModelRecognizer.LexicalScopeHolder exprScope = recognizer.openScope()) {
                            filterExprs[i] = recognizer.collectValueExpression(filterNode, exprScope.lexicalScope);
                            nextScopeNodes[prevScopeIndex] = filterNode;
                            scopes[scopeIndex] = exprScope.lexicalScope;
                            prevScopes[scopeIndex] = scopes[prevScopeIndex];
                            prevScopeIndex = scopeIndex;
                        }
                    }
                }
            }
            SQLQueryLexicalScope tailScope = null;
            for (int i = 0; i < scopes.length; i++) {
                SQLQueryLexicalScope scope = scopes[i];
                if (scope != null) {
                    tailScope = scope;

                    Interval leadingKeywordInterval = null;
                    STMTreeNode leadingNode;
                    if (i == 0) {
                        leadingNode = tableExpr.findFirstNonErrorChild();
                    } else {
                        leadingNode = filterNodes[i - 1];
                    }
                    if (leadingNode != null) {
                        leadingKeywordInterval = findLeadingKeywordsInterval(leadingNode);
                    }

                    int from;
                    if (leadingKeywordInterval != null) {
                        // interval end points to the last keyword character
                        // so we need to assume this last character and space after to find next position
                        from = leadingKeywordInterval.b + 2;
                    } else {
                        from = prevScopes[i].getInterval().b;
                    }
                    int to = nextScopeNodes[i] != null ? nextScopeNodes[i].getRealInterval().a : Integer.MAX_VALUE;
                    scope.setInterval(Interval.of(from, to));
                }
            }

            STMTreeNode limitNode = tableExpr.findFirstChildOfName(STMKnownRuleNames.limitClause);
            if (limitNode != null) {
                tailScope = null;
            }

            projectionModel = ctor.apply(
                syntaxNode, selectListScope, source, fromScope,
                SQLQueryRowsProjectionModel.FiltersData.of(filterExprs[0], filterExprs[1], filterExprs[2], filterExprs[3]),
                SQLQueryRowsProjectionModel.FiltersData.of(scopes[1], scopes[2], scopes[3], scopes[4]),
                resultModel, tailScope
            );
        } else {
            // After a comma the next item can also stand on a line below, before the END of the block
            boolean itemExpected = !selectSublists.isEmpty() && selectSublists.getLast().getChildCount() == 0;
            int selectListScopeEnd = itemExpected ? Integer.MAX_VALUE : syntaxNode.getRealInterval().b;
            selectListScope.setInterval(Interval.of(selectListScopeStart, selectListScopeEnd));
            projectionModel = ctor.apply(
                syntaxNode, selectListScope, source, null, FiltersData.empty(), FiltersData.empty(), resultModel, selectListScope
            );
        }

        return projectionModel;
    }

    @Nullable
    private static Interval findLeadingKeywordsInterval(@NotNull STMTreeNode node) {
        Iterator<STMTreeNode> it = node.getChildren().iterator();
        if (it.hasNext() && it.next() instanceof STMTreeTermNode t1) {
            Interval i = t1.getRealInterval();
            int from = i.a;
            int to = i.b;
            while (it.hasNext() && it.next() instanceof STMTreeTermNode t) {
                to = t.getRealInterval().b;
            }
            return Interval.of(from, to);
        } else {
            return null;
        }
    }
}
