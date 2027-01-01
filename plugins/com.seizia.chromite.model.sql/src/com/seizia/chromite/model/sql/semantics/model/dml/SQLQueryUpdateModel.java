/*
 * DBeaver - Universal Database Manager
 * Copyright (C) 2010-2026 DBeaver Corp and others
 * Modifications Copyright (C) 2026 Chromite contributors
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
import com.seizia.chromite.model.lsm.sql.impl.syntax.SQLStandardParser;
import com.seizia.chromite.model.sql.semantics.*;
import com.seizia.chromite.model.sql.semantics.context.SQLQueryRowsDataContext;
import com.seizia.chromite.model.sql.semantics.context.SQLQueryRowsSourceContext;
import com.seizia.chromite.model.sql.semantics.model.SQLQueryModelContent;
import com.seizia.chromite.model.sql.semantics.model.SQLQueryNodeModel;
import com.seizia.chromite.model.sql.semantics.model.SQLQueryNodeModelVisitor;
import com.seizia.chromite.model.sql.semantics.model.expressions.SQLQueryValueTargetReferenceExpression;
import com.seizia.chromite.model.sql.semantics.model.expressions.SQLQueryValueExpression;
import com.seizia.chromite.model.sql.semantics.model.select.SQLQueryRowsSourceModel;
import com.seizia.chromite.model.stm.STMKnownRuleNames;
import com.seizia.chromite.model.stm.STMTreeNode;
import com.seizia.chromite.model.stm.STMUtils;

import java.util.*;
import java.util.stream.Collectors;
import java.util.stream.Stream;

/**
 * Describes UPDATE statement
 * <p>
 * 설계: SET의 대상은 두 가지로 푼다. 이름 하나로 쓴 열({@link SQLQueryValueTargetReferenceExpression})은 바꾸는 테이블에서만 찾고, 앞에
 * 테이블이나 별칭을 붙인 열은 FROM의 원본에서도 찾는다. T-SQL은 {@code UPDATE l SET l.x = … FROM t l}처럼 바꾸는 테이블의 별칭을 FROM에서 준다.
 * SET의 값은 FROM의 원본도 볼 수 있어서, FROM이 있으면 값의 자리가 대상의 자리와 따로 범위를 가진다.
 * <p>
 * 변경 이력:
 * - 2026-12-30 Chromite: RETURNING을 읽음 (작업 1364, docs/chromite/swing-sql-completion.md "RETURNING과 괄호로 묶은 INSERT의 쿼리")
 * - 2026-12-30 Chromite: 테이블과 식을 하위 노드로 등록함: 그 안의 쿼리에도 자리마다 제 이름이 있음. SET의 값에서 FROM의 열도 제안함
 *   (작업 1347, docs/chromite/swing-sql-completion.md "INSERT, UPDATE, DELETE 안의 쿼리")
 * - 2026-12-29 Chromite: SET의 대상에 붙은 테이블·별칭과 괄호로 묶은 대상 목록을 읽음 (작업 1250,
 *   docs/chromite/swing-sql-completion.md "UPDATE의 SET 대상")
 * - 2026-12-30 Chromite: SET 하나를 읽는 코드를 MERGE와 함께 씀 (작업 1277, docs/chromite/swing-sql-completion.md "MERGE 문장")
 */
public class SQLQueryUpdateModel extends SQLQueryModelContent {
    @Nullable
    private final SQLQueryRowsSourceModel targetRows;
    @Nullable
    private final List<SQLQueryUpdateSetClauseModel> setClauseList;
    @Nullable
    private final SQLQueryRowsSourceModel sourceRows;
    @Nullable
    private final SQLQueryValueExpression whereClause;
    @Nullable
    private final SQLQueryValueExpression orderByClause;
    @NotNull
    private final List<SQLQueryLexicalScope> valueScopes;
    @Nullable
    private final SQLQueryLexicalScope targetsScope;
    @Nullable
    private final SQLQueryLexicalScope conditionsScope;
    @Nullable
    private final SQLQueryLexicalScope tailScope;
    @Nullable
    private final SQLQueryReturningModel returning;

    public SQLQueryUpdateModel(
        @NotNull STMTreeNode syntaxNode,
        @Nullable SQLQueryRowsSourceModel targetRows,
        @Nullable List<SQLQueryUpdateSetClauseModel> setClauseList,
        @Nullable SQLQueryRowsSourceModel sourceRows,
        @Nullable SQLQueryValueExpression whereClause,
        @Nullable SQLQueryValueExpression orderByClause,
        @NotNull List<SQLQueryLexicalScope> valueScopes,
        @Nullable SQLQueryLexicalScope targetsScope,
        @Nullable SQLQueryLexicalScope conditionsScope,
        @Nullable SQLQueryLexicalScope tailScope,
        @Nullable SQLQueryReturningModel returning
    ) {
        super(
            syntaxNode.getRealInterval(),
            syntaxNode,
            Stream.concat(
                setClauseList == null ? Stream.empty() : setClauseList.stream(),
                Stream.of(targetRows, sourceRows, whereClause, orderByClause, returning)
            ).toArray(SQLQueryNodeModel[]::new)
        );
        this.targetRows = targetRows;
        this.setClauseList = setClauseList;
        this.sourceRows = sourceRows;
        this.whereClause = whereClause;
        this.orderByClause = orderByClause;
        this.valueScopes = valueScopes;
        this.targetsScope = targetsScope;
        this.conditionsScope = conditionsScope;
        this.tailScope = tailScope;
        this.returning = returning;

        valueScopes.forEach(this::registerLexicalScope); // before targetsScope, which covers the same places
        if (targetsScope != null) {
            this.registerLexicalScope(targetsScope);
        }
        if (conditionsScope != null) {
            this.registerLexicalScope(conditionsScope);
        }
    }

    @NotNull
    public static SQLQueryModelContent recognize(@NotNull SQLQueryModelRecognizer recognizer, @NotNull STMTreeNode node) {
        STMTreeNode targetTableNode = node.findFirstChildOfName(STMKnownRuleNames.tableReference);
        SQLQueryRowsSourceModel targetSet = targetTableNode == null ? null : recognizer.collectQueryExpression(targetTableNode);

        SQLQueryLexicalScope tailScope;
        SQLQueryLexicalScope targetsScope;
        STMTreeNode setTermNode = node.findFirstChildOfName(STMKnownRuleNames.SET_TERM);
        Interval targetsScopeInterval = Interval.of(setTermNode != null
            ? setTermNode.getRealInterval().b + 2
            : Integer.MAX_VALUE, Integer.MAX_VALUE);

        List<SQLQueryUpdateSetClauseModel> setClauseList = new ArrayList<>();
        STMTreeNode setClauseListNode = node.findFirstChildOfName(STMKnownRuleNames.setClauseList);
        if (setClauseListNode != null) {
            try (SQLQueryModelRecognizer.LexicalScopeHolder holder = recognizer.openScope()) {
                targetsScope = holder.lexicalScope;
                for (STMTreeNode setClauseNode : setClauseListNode.findChildrenOfName(STMKnownRuleNames.setClause)) {
                    setClauseList.add(collectSetClause(recognizer, setClauseNode, targetsScope));
                }
            }
        } else {
            targetsScope = null;
        }

        // updateStatement: UPDATE anyWordsWithProperty?? tableReference? (SET setClauseList? fromClause? whereClause? orderByClause? limitClause? anyWordsWithProperty?? returningClause?)?;

        STMTreeNode fromClauseNode = node.findFirstChildOfName(STMKnownRuleNames.fromClause);
        SQLQueryRowsSourceModel sourceSet = fromClauseNode == null ? null : recognizer.collectQueryExpression(fromClauseNode);

        List<SQLQueryLexicalScope> valueScopes = setClauseListNode == null || fromClauseNode == null
            ? List.of()
            : collectValueScopes(setClauseListNode, fromClauseNode);

        SQLQueryValueExpression whereClauseExpr;
        SQLQueryValueExpression orderByExpr;

        STMTreeNode whereClauseNode = node.findFirstChildOfName(STMKnownRuleNames.whereClause);
        STMTreeNode orderByClauseNode = node.findFirstChildOfName(STMKnownRuleNames.orderByClause);
        STMTreeNode limitClauseNode = node.findFirstChildOfName(STMKnownRuleNames.limitClause);
        SQLQueryLexicalScope conditionsScope;

        if (whereClauseNode != null || orderByClauseNode != null) {
            try (SQLQueryModelRecognizer.LexicalScopeHolder holder = recognizer.openScope()) {
                conditionsScope = holder.lexicalScope;
                whereClauseExpr = whereClauseNode == null ? null : recognizer.collectValueExpression(whereClauseNode, conditionsScope);
                orderByExpr = orderByClauseNode == null ? null : recognizer.collectValueExpression(orderByClauseNode, conditionsScope);
            }
            STMTreeNode lastConditionKwNode =  (whereClauseNode != null ? whereClauseNode : orderByClauseNode).findFirstNonErrorChild();
            int from = lastConditionKwNode != null ? lastConditionKwNode.getRealInterval().b + 2 : whereClauseNode.getRealInterval().a;
            int to;
            if (limitClauseNode != null) {
                to = limitClauseNode.getRealInterval().a;
                tailScope = null;
            } else {
                to = Integer.MAX_VALUE;
                tailScope = conditionsScope;
            }
            conditionsScope.setInterval(Interval.of(from, to));
        } else {
            whereClauseExpr = null;
            orderByExpr = null;
            conditionsScope = null;
            tailScope = limitClauseNode == null ? targetsScope : null;
        }

        if (targetsScope != null) {
            STMTreeNode firstConditionNode = whereClauseNode != null
                ? whereClauseNode
                : orderByClauseNode != null ? orderByClauseNode : limitClauseNode != null ? limitClauseNode : null;
            if (firstConditionNode != null) {
                targetsScopeInterval.b = firstConditionNode.getRealInterval().a - 1;
            }
            targetsScope.setInterval(targetsScopeInterval);
        }

        return new SQLQueryUpdateModel(
            node, targetSet, setClauseList, sourceSet, whereClauseExpr, orderByExpr, valueScopes, targetsScope, conditionsScope, tailScope,
            SQLQueryReturningModel.recognize(recognizer, node)
        );
    }

    /**
     * The places of the values of a SET list that a FROM follows: only there more is visible than the columns of the target.
     */
    @NotNull
    private static List<SQLQueryLexicalScope> collectValueScopes(@NotNull STMTreeNode setClauseListNode, @NotNull STMTreeNode fromClauseNode) {
        List<SQLQueryLexicalScope> scopes = new ArrayList<>();
        STMTreeNode after = fromClauseNode;
        for (STMTreeNode child : setClauseListNode.getChildren().reversed()) {
            if (child.getNodeName().equals(STMKnownRuleNames.COMMA_TERM)) {
                after = child;
            } else if (child.getNodeName().equals(STMKnownRuleNames.setClause)) {
                STMTreeNode equalsNode = child.findFirstChildOfName(STMKnownRuleNames.EQUALS_TERM);
                if (equalsNode != null) {
                    SQLQueryLexicalScope scope = new SQLQueryLexicalScope();
                    scope.setInterval(Interval.of(equalsNode.getRealInterval().b + 1, after.getRealInterval().a));
                    scopes.add(scope);
                }
            }
        }
        return scopes;
    }

    /**
     * One {@code target = value} of a SET list, of an UPDATE or of a MERGE.
     */
    @NotNull
    static SQLQueryUpdateSetClauseModel collectSetClause(
        @NotNull SQLQueryModelRecognizer recognizer,
        @NotNull STMTreeNode setClauseNode,
        @NotNull SQLQueryLexicalScope scope
    ) {
        STMTreeNode setTargetNode = setClauseNode.findFirstNonErrorChild();
        List<SQLQueryValueExpression> targets = setTargetNode == null
            ? Collections.emptyList()
            : switch (setTargetNode.getNodeKindId()) {
                case SQLStandardParser.RULE_setTarget -> List.of(collectTarget(recognizer, setTargetNode));
                case SQLStandardParser.RULE_setTargetList ->
                    setTargetNode.findChildrenOfName(STMKnownRuleNames.setTarget).stream()
                        .map(target -> collectTarget(recognizer, target))
                        .toList();
                case SQLStandardParser.RULE_anyUnexpected ->
                    // error in query text, ignoring it
                    Collections.emptyList();
                default -> throw new UnsupportedOperationException(
                    "Set target list expected while facing with " + setTargetNode.getNodeName()
                );
            };
        STMTreeNode updateSourceNode = setClauseNode.findFirstChildOfName(STMKnownRuleNames.updateSource);
        List<SQLQueryValueExpression> sources = updateSourceNode == null
            ? Collections.emptyList()
            : STMUtils.expandSubtree(
                updateSourceNode,
                Set.of(STMKnownRuleNames.updateSource),
                Set.of(STMKnownRuleNames.updateValue)
            ).stream()
            .map(STMTreeNode::findFirstNonErrorChild)
            .filter(Objects::nonNull)
            .map(cn -> recognizer.collectValueExpression(cn, scope))
            .collect(Collectors.toList());
        return new SQLQueryUpdateSetClauseModel(setClauseNode, targets, sources, setClauseNode.getTextContent());
    }

    @NotNull
    static SQLQueryValueExpression collectTarget(@NotNull SQLQueryModelRecognizer recognizer, @NotNull STMTreeNode setTargetNode) {
        SQLQueryValueExpression qualifiedTarget = recognizer.collectColumnReferenceExpression(setTargetNode, false);
        if (qualifiedTarget != null) {
            return qualifiedTarget;
        }
        STMTreeNode targetNameNode = setTargetNode.findFirstNonErrorChild();
        STMTreeNode identifier = targetNameNode == null ? null
            : STMKnownRuleNames.identifier.equals(targetNameNode.getNodeName()) ? targetNameNode
            : targetNameNode.findFirstChildOfName(STMKnownRuleNames.identifier);
        SQLQuerySymbolEntry targetName = identifier == null ? null : recognizer.collectLocalVariableName(identifier);
        return new SQLQueryValueTargetReferenceExpression(setTargetNode, targetName);
    }

    @Nullable
    public SQLQueryRowsSourceModel getTargetRows() {
        return targetRows;
    }

    @Nullable
    public List<SQLQueryUpdateSetClauseModel> getSetClauseList() {
        return setClauseList;
    }

    @Nullable
    public SQLQueryRowsSourceModel getSourceRows() {
        return sourceRows;
    }

    @Nullable
    public SQLQueryValueExpression getWhereClause() {
        return whereClause;
    }

    @Nullable
    public SQLQueryValueExpression getOrderByClause() {
        return orderByClause;
    }

    @Override
    public void resolveObjectAndRowsReferences(@NotNull SQLQueryRowsSourceContext context, @NotNull SQLQueryRecognitionContext statistics) {
        SQLQueryRowsSourceContext targetContext;
        if (this.targetRows != null) {
            targetContext = this.targetRows.resolveRowSources(context, statistics);

            if (this.setClauseList != null) {
                for (SQLQueryUpdateSetClauseModel updateSetClauseModel : this.setClauseList) {
                    // resolve target columns against target set
                    for (SQLQueryValueExpression valueExpression : updateSetClauseModel.targets) {
                        if (valueExpression instanceof SQLQueryValueTargetReferenceExpression) {
                            valueExpression.resolveRowSources(targetContext, statistics);
                        }
                    }
                }
            }
        } else {
            // leave target column names as unresolved
            targetContext = context;
        }

        SQLQueryRowsSourceContext sourceContext = this.sourceRows != null
            ? this.sourceRows.resolveRowSources(context, statistics)
            : context;

        if (targetContext != context || sourceContext != context) {
            context = targetContext.combine(sourceContext);
        }

        if (this.setClauseList != null) {
            for (SQLQueryUpdateSetClauseModel setClauseModel : this.setClauseList) {
                // resolve qualified targets and source value expressions against combined participating sets
                for (SQLQueryValueExpression valueExpression : setClauseModel.targets) {
                    if (!(valueExpression instanceof SQLQueryValueTargetReferenceExpression)) {
                        valueExpression.resolveRowSources(context, statistics);
                    }
                }
                for (SQLQueryValueExpression valueExpression : setClauseModel.sources) {
                    valueExpression.resolveRowSources(context, statistics);
                }
            }
        }

        if (this.whereClause != null) {
            this.whereClause.resolveRowSources(context, statistics);
        }
        if (this.orderByClause != null) {
            this.orderByClause.resolveRowSources(context, statistics);
        }
        if (this.returning != null) {
            this.returning.resolveRowSources(context, statistics);
        }
    }

    @Override
    public boolean tryResolveValueRelations(@NotNull SQLQueryRowsDataContext context, @NotNull SQLQueryRecognitionContext statistics) {
        SQLQueryRowsDataContext targetContext;
        if (this.targetRows != null) {
            if (!this.targetRows.tryResolveValueRelations(context, statistics)) {
                return false;
            }
            targetContext = this.targetRows.getRowsDataContext();

            if (this.targetsScope != null) {
                this.targetsScope.setSymbolsOrigin(new SQLQuerySymbolOrigin.SyntaxBasedFromRowsData(targetContext));
            }
            if (this.setClauseList != null) {
                for (SQLQueryUpdateSetClauseModel updateSetClauseModel : this.setClauseList) {
                    // resolve target columns against target set
                    for (SQLQueryValueExpression valueExpression : updateSetClauseModel.targets) {
                        if (valueExpression instanceof SQLQueryValueTargetReferenceExpression
                            && !valueExpression.tryResolveValueRelations(targetContext, statistics)) {
                            return false;
                        }
                    }
                }
            }
        } else {
            // leave target column names as unresolved
            targetContext = context;
        }

        SQLQueryRowsDataContext sourceContext;
        if (this.sourceRows != null) {
            if (!this.sourceRows.tryResolveValueRelations(context, statistics)) {
                return false;
            }
            sourceContext = this.sourceRows.getRowsDataContext();
        } else {
            sourceContext = context;
        }
        
        if (targetContext != context || sourceContext != context) {
            context = targetContext.combine(sourceContext);
        }
        for (SQLQueryLexicalScope valueScope : this.valueScopes) {
            valueScope.setSymbolsOrigin(new SQLQuerySymbolOrigin.RowsDataRef(context));
        }
        
        if (this.setClauseList != null) {
            for (SQLQueryUpdateSetClauseModel setClauseModel : this.setClauseList) {
                // resolve qualified targets and source value expressions against combined participating sets
                for (SQLQueryValueExpression valueExpression : setClauseModel.targets) {
                    if (!(valueExpression instanceof SQLQueryValueTargetReferenceExpression)
                        && !valueExpression.tryResolveValueRelations(context, statistics)) {
                        return false;
                    }
                }
                for (SQLQueryValueExpression valueExpression : setClauseModel.sources) {
                    if (!valueExpression.tryResolveValueRelations(context, statistics)) {
                        return false;
                    }
                }
            }
        }
        
        if (this.whereClause != null) {
            if (!this.whereClause.tryResolveValueRelations(context, statistics)) {
                return false;
            }
        }
        if (this.orderByClause != null) {
            if (!this.orderByClause.tryResolveValueRelations(context, statistics)) {
                return false;
            }
        }

        if (this.conditionsScope != null) {
            this.conditionsScope.setSymbolsOrigin(new SQLQuerySymbolOrigin.RowsDataRef(context));
        }

        if (this.returning != null) {
            if (!this.returning.tryResolveValueRelations(context, statistics)) {
                return false;
            }
            this.setTailOrigin(this.returning.getTailOrigin());
        } else if (this.tailScope != null) {
            this.setTailOrigin(this.tailScope.getSymbolsOrigin());
        }
        return true;
    }

    @Override
    protected <R, T> R applyImpl(@NotNull SQLQueryNodeModelVisitor<T, R> visitor, @NotNull T arg) {
        return visitor.visitTableStatementUpdate(this, arg);
    }
}
