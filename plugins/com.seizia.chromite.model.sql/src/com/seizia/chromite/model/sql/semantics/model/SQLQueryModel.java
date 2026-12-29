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
package com.seizia.chromite.model.sql.semantics.model;

import org.antlr.v4.runtime.misc.Interval;
import org.jkiss.code.NotNull;
import org.jkiss.code.Nullable;
import com.seizia.chromite.model.sql.semantics.*;
import com.seizia.chromite.model.sql.semantics.context.SQLQueryRowsSourceContext;
import com.seizia.chromite.model.stm.STMTreeNode;
import com.seizia.chromite.model.stm.STMUtils;
import com.seizia.chromite.utils.ListNode;

import java.util.Collection;
import java.util.Comparator;
import java.util.List;
import java.util.Set;

/**
 * Query model for recognition
 *
 * 변경 이력:
 * - 2026-12-29 Chromite: 문장에서 보이는 스크립트 변수({@link #getScriptVariables})를 가짐. 의미 모델이 없는 문장에서도 자동완성이 변수를
 *   제안한다 (작업 1170, docs/chromite/swing-sql-completion.md "본문 안의 문장")
 */
public class SQLQueryModel extends SQLQueryNodeModel {
    @NotNull
    private final Set<SQLQuerySymbolEntry> symbolEntries;
    @Nullable
    private final SQLQueryModelContent queryContent;
    @NotNull
    private final List<SQLQueryLexicalScopeItem> lexicalItems;
    @NotNull
    private final SQLQueryVariablesSubset scriptVariables;

    public SQLQueryModel(
        @NotNull STMTreeNode syntaxNode,
        @Nullable SQLQueryModelContent queryContent,
        @NotNull Set<SQLQuerySymbolEntry> symbolEntries,
        @NotNull List<SQLQueryLexicalScopeItem> lexicalItems,
        @NotNull SQLQueryVariablesSubset scriptVariables
    ) {
        super(syntaxNode.getRealInterval(), syntaxNode, queryContent);
        this.queryContent = queryContent;
        this.symbolEntries = symbolEntries;
        this.lexicalItems = lexicalItems;
        this.scriptVariables = scriptVariables;
    }

    @NotNull
    public Collection<SQLQuerySymbolEntry> getAllSymbols() {
        return symbolEntries;
    }

    /**
     * The script variables visible in the statement, those it declares itself included. Unlike the contexts of the content, they
     * are there also when the statement has no semantic model (T-SQL: IF, PRINT).
     */
    @NotNull
    public SQLQueryVariablesSubset getScriptVariables() {
        return this.queryContent instanceof SQLQueryVariableStatementModel declaring
            ? declaring.getResultingVariables() : this.scriptVariables;
    }

    @Nullable
    public SQLQueryModelContent getQueryModel() {
        return this.queryContent;
    }

    public boolean tryResolveRelations(@NotNull SQLQueryRowsSourceContext rowsContext, @NotNull SQLQueryRecognitionContext recognitionContext) {

        if (this.queryContent != null) {
            this.queryContent.resolveObjectAndRowsReferences(rowsContext, recognitionContext);

            if (recognitionContext.getMonitor().isCanceled()) {
                return false;
            }

            if (!this.queryContent.tryResolveValueRelations(rowsContext.makeEmptyTuple(), recognitionContext)) {
                return false;
            }
        }

        int actualTailPosition = this.getSyntaxNode().getRealInterval().b;
        SQLQueryNodeModel tailNode = this.findNodeContaining(actualTailPosition);
        if (tailNode != this) {
            SQLQuerySymbolOrigin tailOrigin = tailNode.getTailOrigin();
            if (tailOrigin == null) {
                SQLQueryLexicalScope tailNodeScope = tailNode.findLexicalScope(actualTailPosition);
                if (tailNodeScope != null) {
                    tailOrigin = tailNodeScope.getSymbolsOrigin();
                }
            }
            if (tailOrigin != null) {
                this.setTailOrigin(tailOrigin);
            }
        }

        // ensure we didn't misinterpret cancellation during metadata reading as resolution failure
        return !recognitionContext.getMonitor().isCanceled();
    }

    /**
     * Returns nested node of the query model for the specified offset in the source text
     */
    @NotNull
    public SQLQueryNodeModel findNodeContaining(int textOffset) {
        SQLQueryNodeModel node = this;
        SQLQueryNodeModel nested = node.findChildNodeContaining(textOffset);
        while (nested != null) {
            node = nested;
            nested = nested.findChildNodeContaining(textOffset);
        }
        return node;
    }

    public record LexicalContextResolutionResult(
        int textOffset,
        SQLQueryLexicalScopeItem lexicalItem,
        SQLQuerySymbolOrigin symbolsOrigin
    ) {
    }

    /**
     * Returns nested node of the query model for the specified offset in the source text
     */
    public LexicalContextResolutionResult findLexicalContext(int textOffset) {
        ListNode<SQLQueryNodeModel> stack = ListNode.of(this);
        { // walk down through the model till the deepest node describing given position
            SQLQueryNodeModel node = this;
            SQLQueryNodeModel nested = node.findChildNodeForLexicalContext(textOffset);
            while (nested != null) {
                stack = ListNode.push(stack, nested);
                nested = nested.findChildNodeForLexicalContext(textOffset);
            }
        }

        SQLQueryLexicalScopeItem lexicalItem = null;
        SQLQueryLexicalScope scope = null;
        SQLQuerySymbolOrigin deepestTailOrigin = null;

        // walk up till the lexical scope covering given position
        // TODO consider corner-cases with adjacent scopes, maybe better use condition on lexicalItem!=null instead of the scope?
        while (stack != null && (scope == null || deepestTailOrigin == null)) {
            SQLQueryNodeModel node = stack.data;
            if (scope == null) {
                scope = node.findLexicalScope(textOffset);
                if (scope != null) {
                    lexicalItem = scope.findNearestItem(textOffset);
                }
            }
            if (deepestTailOrigin == null && node.getTailOrigin() != null) {
                deepestTailOrigin = node.getTailOrigin();
            }
            stack = stack.next;
        }

        if (lexicalItem == null) {
            // table refs are not registered in lexical scopes properly for now (because rowsets model being build bottom-to-top),
            // so trying to find their components in the global list
            int index = STMUtils.binarySearchByKey(this.lexicalItems, n -> n.getSyntaxNode().getRealInterval().a, textOffset - 1, Comparator.comparingInt(x -> x));
            if (index < 0) {
                index = ~index - 1;
            }
            if (index >= 0) {
                SQLQueryLexicalScopeItem item = lexicalItems.get(index);
                Interval interval = item.getSyntaxNode().getRealInterval();
                if (interval.a < textOffset && interval.b + 1 >= textOffset) {
                    lexicalItem = item;
                }
            }
        }

        SQLQuerySymbolOrigin symbolsOrigin = lexicalItem == null ? null : lexicalItem.getOrigin();
        if (symbolsOrigin == null && textOffset > this.getInterval().b) {
            symbolsOrigin = this.getTailOrigin();
            if (symbolsOrigin == null) {
                symbolsOrigin = deepestTailOrigin;
            }
        }
        if (symbolsOrigin == null && scope != null) {
            symbolsOrigin = scope.getSymbolsOrigin();
        }

        return new LexicalContextResolutionResult(textOffset, lexicalItem, symbolsOrigin);
    }

    @Override
    protected <R, T> R applyImpl(@NotNull SQLQueryNodeModelVisitor<T, R> visitor, @NotNull T arg) {
        return visitor.visitSelectionModel(this, arg);
    }
}
