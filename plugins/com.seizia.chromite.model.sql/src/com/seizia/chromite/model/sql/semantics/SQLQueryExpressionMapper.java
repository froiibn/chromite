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
package com.seizia.chromite.model.sql.semantics;

import org.antlr.v4.runtime.misc.Interval;
import org.jkiss.code.NotNull;
import org.jkiss.code.Nullable;
import com.seizia.chromite.Log;
import com.seizia.chromite.model.lsm.sql.impl.syntax.SQLStandardParser;
import com.seizia.chromite.model.sql.semantics.model.dml.SQLQuerySelectIntoModel;
import com.seizia.chromite.model.sql.semantics.model.dml.SQLQuerySelectIntoResultModel;
import com.seizia.chromite.model.sql.semantics.model.expressions.SQLQueryValueExpression;
import com.seizia.chromite.model.sql.semantics.model.expressions.SQLQueryValueFlattenedExpression;
import com.seizia.chromite.model.sql.semantics.model.expressions.SQLQueryValueTupleReferenceExpression;
import com.seizia.chromite.model.sql.semantics.model.select.*;
import com.seizia.chromite.model.stm.STMKnownRuleNames;
import com.seizia.chromite.model.stm.STMTreeNode;
import com.seizia.chromite.model.stm.STMTreeTermNode;
import com.seizia.chromite.model.stm.STMUtils;

import java.util.*;
import java.util.function.Function;

/**
 * Maps the syntax tree of a query to the models of its rows sources
 * <p>
 * 설계: {@code WITH}의 하위 쿼리는 한 곳({@code collectCteSubqueries})에서 읽는다. SELECT와 INSERT, UPDATE, DELETE, MERGE가 같은 모양으로 쓴다.
 * <p>
 * 변경 이력:
 * - 2027-01-02 Chromite: 서브쿼리 안의 WITH를 읽음 (작업 1446, docs/chromite/swing-sql-completion.md "서브쿼리의 이름")
 * - 2027-01-02 Chromite: CROSS APPLY와 OUTER APPLY를 읽음 (작업 1426, docs/chromite/swing-sql-completion.md "CROSS APPLY와 OUTER APPLY")
 * - 2026-12-30 Chromite: INSERT의 열 목록 없는 쿼리도 읽음. UNION, EXCEPT, INTERSECT를 잇는 코드를 하나로 모음 (작업 1348,
 *   docs/chromite/swing-sql-completion.md "열 목록 없는 INSERT와 그 뒤의 WITH")
 * - 2026-12-30 Chromite: WITH를 읽는 부분을 메서드로 뺌 (작업 1340, docs/chromite/swing-sql-completion.md "INSERT, UPDATE, DELETE, MERGE 앞의 WITH")
 */
public class SQLQueryExpressionMapper extends SQLQueryTreeMapper<SQLQueryRowsSourceModel, SQLQueryModelRecognizer> {

    private static final Log log = Log.getLog(SQLQueryExpressionMapper.class);

    public SQLQueryExpressionMapper(@NotNull SQLQueryModelRecognizer recognizer) {
        super(SQLQueryRowsSourceModel.class, queryExpressionSubtreeNodeNames, translations, recognizer);
    }

    @NotNull
    private static final Set<String> queryExpressionSubtreeNodeNames = Set.of(
        STMKnownRuleNames.sqlQuery,
        STMKnownRuleNames.sqlQueryBody,
        STMKnownRuleNames.directSqlDataStatement,
        STMKnownRuleNames.selectStatement,
        STMKnownRuleNames.withClause,
        STMKnownRuleNames.cteList,
        STMKnownRuleNames.with_list_element,
        STMKnownRuleNames.subquery,
        STMKnownRuleNames.subqueryWithQuery,
        STMKnownRuleNames.unionTerm,
        STMKnownRuleNames.exceptTerm,
        STMKnownRuleNames.nonJoinQueryExpression,
        STMKnownRuleNames.nonJoinQueryTerm,
        STMKnownRuleNames.intersectTerm,
        STMKnownRuleNames.nonJoinQueryPrimary,
        STMKnownRuleNames.simpleTable,
        STMKnownRuleNames.querySpecification,
        STMKnownRuleNames.tableExpression,
        STMKnownRuleNames.queryPrimary,
        STMKnownRuleNames.queryTerm,
        STMKnownRuleNames.queryExpression,
        STMKnownRuleNames.insertQuery,
        STMKnownRuleNames.selectStatementSingleRow,
        STMKnownRuleNames.fromClause,
        STMKnownRuleNames.nonjoinedTableReference,
        STMKnownRuleNames.tableReference,
        STMKnownRuleNames.fromClauseTerm,
        STMKnownRuleNames.joinedTable,
        STMKnownRuleNames.derivedTable,
        STMKnownRuleNames.tableSubquery,
        STMKnownRuleNames.crossJoinTerm,
        STMKnownRuleNames.naturalJoinTerm,
        STMKnownRuleNames.explicitTable
    );

    @NotNull
    private static final Map<String, TreeMapperCallback<SQLQueryRowsSourceModel, SQLQueryModelRecognizer>> translations =
        Map.<String, TreeMapperCallback<SQLQueryRowsSourceModel, SQLQueryModelRecognizer>>ofEntries(
        Map.entry(STMKnownRuleNames.directSqlDataStatement,
            (n, cc, r) -> combineWithQuery(n, n.findFirstChildOfName(STMKnownRuleNames.withClause), cc, r)),
        Map.entry(STMKnownRuleNames.subqueryWithQuery, (n, cc, r) -> combineWithQuery(n, n, cc, r)),
        Map.entry(STMKnownRuleNames.selectStatement, (n, cc, r) -> {
            if (cc.isEmpty()) {
                return makeEmptyRowsModel(n);
            }
            return n.findFirstChildOfName(STMKnownRuleNames.selectIntoClause) == null
                ? cc.getFirst() : SQLQuerySelectIntoResultModel.recognize(n, cc.getFirst(), r);
        }),
        Map.entry(STMKnownRuleNames.queryExpression, SQLQueryExpressionMapper::combineQueries),
        Map.entry(STMKnownRuleNames.nonJoinQueryTerm, SQLQueryExpressionMapper::combineQueries),
        Map.entry(STMKnownRuleNames.insertQuery, SQLQueryExpressionMapper::combineQueries),
        Map.entry(STMKnownRuleNames.joinedTable, (n, cc, r) -> {
            // joinedTable: (nonjoinedTableReference|(LeftParen joinedTable RightParen)) (naturalJoinTerm|crossJoinTerm)+;
            if (cc.isEmpty()) {
                return makeEmptyRowsModel(n);
            } else {
                SubsourcesMap subsources = new SubsourcesMap(cc, n);
                List<STMTreeNode> childNodes = n.findNonErrorChildren();
                SQLQueryRowsSourceModel source = subsources.getOrEmpty(childNodes.get(0));
                for (STMTreeNode childNode : childNodes.subList(1, childNodes.size())) {
                    if (!(childNode instanceof STMTreeTermNode)) {
                        final SQLQueryRowsSourceModel currSource = source;
                        final SQLQueryRowsSourceModel nextSource = subsources.getOrNull(childNode);
                        STMTreeNode lastTermChild = nextSource != null ? null : STMUtils.expandTerms(childNode).getLast();
                        SQLQueryLexicalScope rightTableScope = lastTermChild == null ? null : new SQLQueryLexicalScope();
                        if (lastTermChild != null) {
                            rightTableScope.setInterval(Interval.of(lastTermChild.getRealInterval().b + 1, Integer.MAX_VALUE));
                        }
                        // TODO see second case of the first source if parens are correctly ignored here
                        Interval range = Interval.of(n.getRealInterval().a, childNode.getRealInterval().b);
                        boolean isLateral = childNode.findFirstChildOfName(STMKnownRuleNames.LATERAL_TERM) != null;
                        source = switch (childNode.getNodeKindId()) {
                            case SQLStandardParser.RULE_naturalJoinTerm -> {
                                Optional<STMTreeNode> joinSpecificationNode = Optional.ofNullable(childNode.findFirstChildOfName(STMKnownRuleNames.joinSpecification));
                                Optional<STMTreeNode> joinConditionNode = joinSpecificationNode.map(cn -> cn.findFirstChildOfName(STMKnownRuleNames.joinCondition));
                                try (SQLQueryModelRecognizer.LexicalScopeHolder condScope = r.openScope()) {
                                    if (joinSpecificationNode.isPresent()) {
                                        if (joinConditionNode.isPresent()) {
                                            joinSpecificationNode.map(cn -> cn.findFirstNonErrorChild())
                                                .map(cn -> cn.findFirstNonErrorChild()) // condition scope starts after the ON keyword when present
                                                .filter(cn -> cn instanceof STMTreeTermNode) // after the whitespace following the inclusive end position
                                                .ifPresent(kw -> condScope.lexicalScope.setInterval(Interval.of(kw.getRealInterval().b + 2, Integer.MAX_VALUE)));
                                            yield joinConditionNode.map(cn -> cn.findFirstChildOfName(STMKnownRuleNames.searchCondition))
                                                .map(cn -> r.collectValueExpression(cn, condScope.lexicalScope))
                                                .map(e -> new SQLQueryRowsNaturalJoinModel(
                                                    range, childNode, currSource, nextSource, rightTableScope, isLateral,
                                                    e, condScope.lexicalScope
                                                ))
                                                .orElseGet(() -> new SQLQueryRowsNaturalJoinModel(
                                                    range, childNode, currSource, nextSource, rightTableScope, isLateral,
                                                    (SQLQueryValueExpression) null, condScope.lexicalScope
                                                ));
                                        } else {
                                            Optional<STMTreeNode> columnsSpecNode = joinSpecificationNode
                                                .map(cn -> cn.findFirstNonErrorChild());
                                            int condScopeEnd = columnsSpecNode
                                                .map(cn -> cn.findLastChildOfName(STMKnownRuleNames.RIGHT_PAREN_TERM))
                                                .map(cn -> cn.getRealInterval().a)
                                                .orElse(Integer.MAX_VALUE);
                                            columnsSpecNode
                                                .map(cn -> cn.findFirstChildOfName(STMKnownRuleNames.LEFT_PAREN_TERM))
                                                .ifPresent(cn -> condScope.lexicalScope.setInterval(Interval.of(cn.getRealInterval().b + 1, condScopeEnd)));
                                            yield new SQLQueryRowsNaturalJoinModel(
                                                range, childNode, currSource, nextSource, rightTableScope, isLateral,
                                                r.collectColumnNameList(childNode), condScope.lexicalScope
                                            );
                                        }
                                    } else {
                                        yield new SQLQueryRowsNaturalJoinModel(
                                            range,
                                            childNode,
                                            currSource,
                                            nextSource,
                                            rightTableScope,
                                            isLateral,
                                            (List<SQLQuerySymbolEntry>) null,
                                            condScope.lexicalScope
                                        );
                                    }
                                }
                            }
                            case SQLStandardParser.RULE_crossJoinTerm -> {
                                boolean isApply = childNode.findFirstChildOfName(STMKnownRuleNames.applyWords) != null;
                                if (!isApply) {
                                    showTablesToLateralJoins(currSource, childNode, nextSource);
                                }
                                yield new SQLQueryRowsCrossJoinModel(
                                    range, childNode, currSource, nextSource, rightTableScope, isLateral || isApply);
                            }
                            default -> throw new UnsupportedOperationException(
                                "Unexpected child node kind at queryExpression: " + childNode.getNodeName());
                        };
                    }
                }
                return source;
            }
        }),
        Map.entry(STMKnownRuleNames.fromClause, (n, cc, r) -> {
            if (cc.isEmpty()) {
                return makeEmptyRowsModel(n);
            } else {
                STMTreeNode firstTermChild = n.findFirstNonErrorChild() instanceof STMTreeTermNode t ? t : null; // FROM term
                SQLQueryLexicalScope rightTableScope = firstTermChild != null ? new SQLQueryLexicalScope() : null;
                if (firstTermChild != null) {
                    rightTableScope.setInterval(Interval.of(firstTermChild.getRealInterval().b + 1, Integer.MAX_VALUE));
                }
                SubsourcesMap subsources = new SubsourcesMap(cc, n);
                STMTreeNode firstChild = n.findFirstChildOfName(STMKnownRuleNames.tableReference);
                List<STMTreeNode> restChilds = n.findChildrenOfName(STMKnownRuleNames.fromClauseTerm);
                SQLQueryRowsSourceModel source = subsources.getOrEmpty(firstChild);
                for (STMTreeNode childNode : restChilds) {
                    SQLQueryRowsSourceModel nextSource = subsources.getOrEmpty(childNode);
                    if (nextSource != null) {
                        Interval range = Interval.of(n.getRealInterval().a, childNode.getRealInterval().b);
                        boolean isLateral = childNode.findFirstChildOfName(STMKnownRuleNames.LATERAL_TERM) != null;
                        source = new SQLQueryRowsCrossJoinModel(range, childNode, source, nextSource, rightTableScope, isLateral);
                    } else {
                        // certain tableReference subtree was not recognized correctly, consider error message
                    }
                }
                return source;
            }
        }),
        Map.entry(STMKnownRuleNames.querySpecification, (n, cc, r) -> {
            return SQLQueryRowsProjectionModel.recognize(n, cc, r);
        }),
        Map.entry(STMKnownRuleNames.selectStatementSingleRow, (n, cc, r) -> {
            return SQLQuerySelectIntoModel.recognize(n, cc, r);
        }),
        Map.entry(STMKnownRuleNames.nonjoinedTableReference, (n, cc, r) -> {
            // can they both be missing?
            STMTreeNode callNode = n.findFirstChildOfName(STMKnownRuleNames.functionCallExpression);
            STMTreeNode tableNode = n.findFirstChildOfName(STMKnownRuleNames.tableName);
            SQLQueryRowsSourceModel source;
            if (!cc.isEmpty()) {
                source = cc.getFirst();
            } else if (tableNode != null) {
                source = r.collectTableReference(tableNode, false);
            } else if (callNode != null) {
                source = new SQLQueryRowsTableProcModel(r.collectFunctionCall(callNode, null, true));
            } else {
                source = makeEmptyRowsModel(n);
            }

            // TODO column reference at PARTITION clause

            STMTreeNode correlationSpecNode = n.findLastChildOfName(STMKnownRuleNames.correlationSpecification);
            if (correlationSpecNode != null) {
                STMTreeNode correlationNameNode = correlationSpecNode.findFirstChildOfName(STMKnownRuleNames.correlationName);
                SQLQuerySymbolEntry correlationName = correlationNameNode == null ? null : r.collectIdentifier(correlationNameNode, null);
                if (correlationName != null) {
                    List<SQLQuerySymbolEntry> correlationColumNames = r.collectColumnNameList(correlationSpecNode);
                    source = new SQLQueryRowsCorrelatedSourceModel(n, source, correlationName, correlationColumNames);
                    SQLQueryLexicalScope aliasesScope = new SQLQueryLexicalScope(correlationColumNames.size() + 1);
                    // TODO use r.openScope() instead?
                    aliasesScope.registerItem(correlationName);
                    correlationColumNames.forEach(aliasesScope::registerItem);
                    source.registerLexicalScope(aliasesScope);
                }
            }
            return source;
        }),
        Map.entry(STMKnownRuleNames.explicitTable, (n, cc, r) -> r.collectTableReference(n, false)),
        Map.entry(STMKnownRuleNames.tableValueConstructor, (n, cc, r) -> {
            List<STMTreeNode> rowNodes = n.findChildrenOfName(STMKnownRuleNames.rowValueConstructor);
            boolean hasErrors = false;
            List<List<SQLQueryValueExpression>> rows = new LinkedList<>();

            for (STMTreeNode rowNode : rowNodes) {
                STMTreeNode valueNode = rowNode.findFirstChildOfName(STMKnownRuleNames.rowValueConstructorElement);
                if (valueNode != null) {
                    hasErrors |= rowNode.hasErrorChildren() || valueNode.hasErrorChildren();
                    STMTreeNode actualValueNode = valueNode.findFirstNonErrorChild();
                    List<SQLQueryValueExpression> values = actualValueNode == null
                        ? Collections.emptyList()
                        : List.of(r.collectValueExpression(actualValueNode, null));
                    rows.addLast(values);
                } else {
                    STMTreeNode rowValuesNode = rowNode.findFirstChildOfName(STMKnownRuleNames.rowValueConstructorList);
                    if (rowValuesNode != null) {
                        List<SQLQueryValueExpression> values = rowValuesNode.findChildrenOfName(
                            STMKnownRuleNames.rowValueConstructorElement).stream()
                                .map(en -> {
                                    STMTreeNode vn = en.findFirstNonErrorChild();
                                    return vn != null
                                        ? r.collectValueExpression(vn, null)
                                        : new SQLQueryValueFlattenedExpression(en, Collections.emptyList());
                                }).toList();
                        hasErrors |= rowNode.hasErrorChildren() || rowValuesNode.hasErrorChildren();
                        rows.addLast(values);
                    } else if (cc.isEmpty()) {
                        rows.addLast(Collections.emptyList());
                    } else {
                        // TODO subquery as table-value rows source
                    }
                }
            }
            return new SQLQueryRowsTableValueModel(n, rows, hasErrors);
        })
    );

    private static class SubsourcesMap {
        private final Map<STMTreeNode, SQLQueryRowsSourceModel> subsourceByNode;

        public SubsourcesMap(@NotNull List<SQLQueryRowsSourceModel> subqueries, @NotNull STMTreeNode subroot) {
            this.subsourceByNode = new HashMap<>(subqueries.size());
            for (SQLQueryRowsSourceModel subquery : subqueries) {
                STMTreeNode subrootChild = findImmediateChild(subroot, subquery.getSyntaxNode());
                this.subsourceByNode.put(subrootChild, subquery);
            }
        }

        @Nullable
        public SQLQueryRowsSourceModel getOrNull(@NotNull STMTreeNode subrootsChild) {
            return this.subsourceByNode.get(subrootsChild);
        }

        @NotNull
        public SQLQueryRowsSourceModel getOrEmpty(STMTreeNode subrootsChild) {
            SQLQueryRowsSourceModel source = this.subsourceByNode.get(subrootsChild);
            if (source == null) {
                source = makeEmptyRowsModel(subrootsChild);
            }
            return source;
        }
    }

    private static STMTreeNode findImmediateChild(STMTreeNode subroot, STMTreeNode deeperChild) {
        STMTreeNode current = deeperChild;
        STMTreeNode parent = current.getParentNode();
        while (parent != subroot && parent != null) {
            current = parent;
            parent = current.getParentNode();
        }
        return current;
    }

    /**
     * {@code a CROSS JOIN b CROSS APPLY c} has the APPLY in the right side of the CROSS JOIN, but c sees the columns of a too.
     */
    private static void showTablesToLateralJoins(
        @NotNull SQLQueryRowsSourceModel tables,
        @NotNull STMTreeNode joinTerm,
        @Nullable SQLQueryRowsSourceModel joined
    ) {
        STMTreeNode tableNode = joinTerm.findFirstChildOfName(STMKnownRuleNames.tableReference);
        STMTreeNode joinNode = tableNode == null ? null : tableNode.findFirstChildOfName(STMKnownRuleNames.joinedTable);
        if (joinNode == null) {
            return;
        }
        List<STMTreeNode> terms = joinNode.findNonErrorChildren();
        // The last join holds the ones before it on its left
        for (int i = terms.size() - 1; i > 0 && joined instanceof SQLQueryRowsSetOperationModel join; i--) {
            if (join instanceof SQLQueryRowsCrossJoinModel crossJoin) {
                if (crossJoin.isLateral()) {
                    crossJoin.addTablesBefore(tables);
                } else {
                    showTablesToLateralJoins(tables, terms.get(i), crossJoin.getRight());
                }
            }
            joined = join.getLeft();
        }
    }

    /**
     * The first query with those that UNION, EXCEPT and INTERSECT add to it, in the written order
     */
    @NotNull
    private static SQLQueryRowsSourceModel combineQueries(
        @NotNull STMTreeNode n,
        @NotNull List<SQLQueryRowsSourceModel> cc,
        @NotNull SQLQueryModelRecognizer r
    ) {
        if (cc.isEmpty()) {
            return makeEmptyRowsModel(n);
        }
        SubsourcesMap subsources = new SubsourcesMap(cc, n);
        List<STMTreeNode> childNodes = n.findNonErrorChildren();
        SQLQueryRowsSourceModel source = subsources.getOrEmpty(childNodes.get(0));
        for (STMTreeNode childNode : childNodes.subList(1, childNodes.size())) {
            List<SQLQuerySymbolEntry> corresponding = r.collectColumnNameList(childNode);
            SQLQueryRowsSourceModel nextSource = subsources.getOrEmpty(childNode);
            Interval range = Interval.of(n.getRealInterval().a, childNode.getRealInterval().b);
            SQLQueryRowsSetCorrespondingOperationKind opKind = switch (childNode.getNodeKindId()) {
                case SQLStandardParser.RULE_exceptTerm -> SQLQueryRowsSetCorrespondingOperationKind.EXCEPT;
                case SQLStandardParser.RULE_unionTerm -> SQLQueryRowsSetCorrespondingOperationKind.UNION;
                case SQLStandardParser.RULE_intersectTerm -> SQLQueryRowsSetCorrespondingOperationKind.INTERSECT;
                default -> throw new UnsupportedOperationException(
                    "Unexpected child node kind at " + n.getNodeName() + ": " + childNode.getNodeName());
            };
            source = new SQLQueryRowsSetCorrespondingOperationModel(range, childNode, source, nextSource, corresponding, opKind);
        }
        return source;
    }

    /**
     * @param withNode the parent of the list of common table expressions, null without a WITH
     */
    @Nullable
    private static SQLQueryRowsSourceModel combineWithQuery(
        @NotNull STMTreeNode n,
        @Nullable STMTreeNode withNode,
        @NotNull List<SQLQueryRowsSourceModel> cc,
        @NotNull SQLQueryModelRecognizer r
    ) {
        if (cc.isEmpty()) {
            return null;
        } else if (cc.size() == 1) {
            return cc.get(0);
        } else {
            List<SQLQueryRowsSourceModel> subqueries = cc.subList(0, cc.size() - 1);
            SQLQueryRowsSourceModel resultQuery = cc.get(cc.size() - 1);
            if (findImmediateChild(n, resultQuery.getSyntaxNode()) != n.findLastNonErrorChild()) {
                resultQuery = makeEmptyRowsModel(n.findLastNonErrorChild());
            }

            if (withNode != null) {
                STMTreeNode cteListNode = withNode.findLastChildOfName(STMKnownRuleNames.cteList);
                SubsourcesMap subsources = cteListNode == null ? null : new SubsourcesMap(subqueries, cteListNode);
                List<SQLQueryRowsCteSubqueryModel> cteSubqueries = collectCteSubqueries(
                    withNode, node -> subsources == null ? null : subsources.getOrNull(node), r);
                return new SQLQueryRowsCteModel(n, cteSubqueries, resultQuery);
            } else {
                return new SQLQueryRowsCteModel(n, Collections.emptyList(), resultQuery);
            }
        }
    }

    /**
     * Collects the common table expressions of WITH
     *
     * @param subquerySources the rows of the subquery for its {@code with_list_element}, null when nothing was read there
     */
    @NotNull
    static List<SQLQueryRowsCteSubqueryModel> collectCteSubqueries(
        @NotNull STMTreeNode withNode,
        @NotNull Function<STMTreeNode, SQLQueryRowsSourceModel> subquerySources,
        @NotNull SQLQueryModelRecognizer r
    ) {
        List<SQLQueryRowsCteSubqueryModel> cteSubqueries = new ArrayList<>();
        STMTreeNode cteListNode = withNode.findLastChildOfName(STMKnownRuleNames.cteList);
        if (cteListNode != null) {
            for (STMTreeNode cteSubqueryNode : cteListNode.findChildrenOfName(STMKnownRuleNames.with_list_element)) {
                STMTreeNode subqueryNameNode = cteSubqueryNode.findFirstChildOfName(STMKnownRuleNames.queryName);
                SQLQuerySymbolEntry subqueryName = subqueryNameNode == null ? null : r.collectIdentifier(subqueryNameNode, null);

                STMTreeNode columnListNode = cteSubqueryNode.findFirstChildOfName(STMKnownRuleNames.columnNameList);
                List<SQLQuerySymbolEntry> columnList = columnListNode == null
                    ? Collections.emptyList()
                    : r.collectColumnNameList(columnListNode);

                SQLQueryRowsSourceModel foundSource = subquerySources.apply(cteSubqueryNode);
                SQLQueryRowsSourceModel subquerySource = foundSource == null ? makeEmptyRowsModel(cteSubqueryNode) : foundSource;
                SQLQueryLexicalScope subqueryTailScope = null;

                STMTreeNode subqueryNode = cteSubqueryNode.findLastChildOfName(STMKnownRuleNames.subquery);
                if (subqueryNode != null){
                    STMTreeNode subqueryTrailingNode = subqueryNode.findLastChildOfName(STMKnownRuleNames.RIGHT_PAREN_TERM);
                    if (subqueryTrailingNode != null) {
                        subqueryTailScope = new SQLQueryLexicalScope();
                        subqueryTailScope.setInterval(
                            Interval.of(subquerySource.getInterval().b + 1, subqueryTrailingNode.getRealInterval().a - 1)
                        );
                    }
                }
                cteSubqueries.add(new SQLQueryRowsCteSubqueryModel(
                    cteSubqueryNode,
                    subqueryName,
                    columnList,
                    subquerySource,
                    subqueryTailScope
                ));
            }
        }
        return cteSubqueries;
    }

    /**
     * Prepare fake table rows source used to represent invalid query fragments when the adequate semantic model item cannot be constructed
     */
    public static SQLQueryRowsSourceModel makeEmptyRowsModel(STMTreeNode n) {
        return new SQLQueryRowsTableValueModel(n, Collections.emptyList(), true);
    }
}
