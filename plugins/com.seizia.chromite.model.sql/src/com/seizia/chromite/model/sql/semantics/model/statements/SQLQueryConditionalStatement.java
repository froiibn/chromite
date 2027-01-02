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
package com.seizia.chromite.model.sql.semantics.model.statements;

import org.antlr.v4.runtime.Token;
import org.jkiss.code.NotNull;
import org.jkiss.code.Nullable;
import com.seizia.chromite.model.lsm.sql.impl.syntax.SQLStandardLexer;
import com.seizia.chromite.model.lsm.sql.impl.syntax.SQLStandardParser;
import com.seizia.chromite.model.sql.SQLDialectFeatures;
import com.seizia.chromite.model.sql.semantics.SQLQueryModelRecognizer;
import com.seizia.chromite.model.sql.semantics.SQLQueryRecognitionContext;
import com.seizia.chromite.model.sql.semantics.context.SQLQueryExprType;
import com.seizia.chromite.model.sql.semantics.context.SQLQueryLocalVariableInfo;
import com.seizia.chromite.model.sql.semantics.context.SQLQueryLocalVariablesContext;
import com.seizia.chromite.model.sql.semantics.context.SQLQueryRowsDataContext;
import com.seizia.chromite.model.sql.semantics.context.SQLQueryRowsSourceContext;
import com.seizia.chromite.model.sql.semantics.model.SQLQueryNodeModelVisitor;
import com.seizia.chromite.model.sql.semantics.model.select.SQLQueryRowsSourceModel;
import com.seizia.chromite.model.stm.STMTreeNode;

import java.util.ArrayList;
import java.util.List;

/**
 * Control-flow bodies are resolved in source order without leaking lexical branch declarations.
 * <p>
 * 변경 이력:
 * - 2027-01-02 Chromite: {@code FOR r IN c}와 {@code FOR r IN (SELECT …)}의 {@code r}을 본문에서 행으로 둠 (작업 1387,
 *   docs/chromite/swing-sql-completion.md "선언한 레코드와 반복문의 행")
 * - 2027-01-02 Chromite: 조건에서 행 이름의 점 뒤에 열을 제안함 (작업 1381, docs/chromite/swing-sql-completion.md "SQL 문장 밖의 행 이름")
 */
public final class SQLQueryConditionalStatement extends SQLQueryStatementModel {
    public enum Kind { IF, CASE, LOOP, REPEAT, TRY_CATCH, EXCEPTION }

    @NotNull
    private final Kind kind;
    @NotNull
    private final List<SQLQueryStatementModel> branches;

    private SQLQueryConditionalStatement(@NotNull STMTreeNode node, @NotNull Kind kind, @NotNull List<SQLQueryStatementModel> branches) {
        super(node, branches.toArray(SQLQueryStatementModel[]::new));
        this.kind = kind;
        this.branches = List.copyOf(branches);
    }

    @NotNull
    public static SQLQueryConditionalStatement recognize(@NotNull SQLQueryModelRecognizer recognizer, @NotNull STMTreeNode node) {
        Kind kind = switch (node.getNodeKindId()) {
            case SQLStandardParser.RULE_proceduralIf -> Kind.IF;
            case SQLStandardParser.RULE_proceduralCase -> Kind.CASE;
            case SQLStandardParser.RULE_proceduralLoop -> Kind.LOOP;
            case SQLStandardParser.RULE_proceduralRepeat -> Kind.REPEAT;
            case SQLStandardParser.RULE_proceduralTryCatch -> Kind.TRY_CATCH;
            default -> Kind.EXCEPTION;
        };
        List<SQLQueryStatementModel> branches = new ArrayList<>();
        for (STMTreeNode child : node.findNonErrorChildren()) {
            if (child.getNodeKindId() == SQLStandardParser.RULE_proceduralStatements ||
                child.getNodeKindId() == SQLStandardParser.RULE_proceduralStatement) {
                branches.add(SQLQueryStatementModel.recognize(recognizer, child));
            }
        }
        return new SQLQueryConditionalStatement(node, kind, branches);
    }

    @NotNull
    public Kind getKind() {
        return this.kind;
    }

    @NotNull
    public List<SQLQueryStatementModel> getBranches() {
        return this.branches;
    }

    @NotNull
    @Override
    protected SQLQueryRowsSourceContext resolveStatementImpl(
        @NotNull SQLQueryRowsSourceContext context, @NotNull SQLQueryRecognitionContext statistics
    ) {
        for (STMTreeNode child : this.getSyntaxNode().findNonErrorChildren()) {
            switch (child.getNodeKindId()) {
                case SQLStandardParser.RULE_proceduralCondition, SQLStandardParser.RULE_proceduralCaseCondition,
                    SQLStandardParser.RULE_proceduralRepeatCondition -> this.resolveLooseRowNames(child, context);
                default -> {
                    // A branch or a word
                }
            }
        }
        SQLQueryLocalVariableInfo loopRow = this.resolveLoopRow(context, statistics);
        SQLQueryRowsSourceContext result = context;
        for (SQLQueryStatementModel branch : this.branches) {
            if (statistics.getMonitor().isCanceled()) {
                break;
            }
            SQLQueryLocalVariablesContext variables = result.getLocalVariables().withNestedBlock();
            SQLQueryRowsSourceContext resolved = branch.resolveStatement(
                result.withLocalVariables(loopRow == null ? variables : variables.withLocalVariable(loopRow)), statistics);
            result = result.withProgramVariablesFrom(resolved);
        }
        // No arm is guaranteed to execute; neither declarations nor temporary table changes escape.
        return result;
    }

    /**
     * The name between FOR and IN, when a cursor or a query follows, which the grammar takes as loose words. Only its columns are
     * bound: the name itself is not proposed as a value.
     */
    @Nullable
    private SQLQueryLocalVariableInfo resolveLoopRow(
        @NotNull SQLQueryRowsSourceContext context, @NotNull SQLQueryRecognitionContext statistics
    ) {
        STMTreeNode loop = this.getSyntaxNode();
        STMTreeNode condition = this.kind != Kind.LOOP || loop.getChildCount() < 2 || !isToken(loop.getChildNode(0), SQLStandardLexer.FOR)
            ? null : loop.getChildNode(1);
        if (condition == null || condition.getNodeKindId() != SQLStandardParser.RULE_proceduralCondition
            || condition.getChildCount() < 3 || !isToken(condition.getChildNode(1), SQLStandardLexer.IN)) {
            return null;
        }
        int last = condition.getChildCount() - 1;
        int first = 2;
        if (isToken(condition.getChildNode(first), SQLStandardLexer.LeftParen)
            && isToken(condition.getChildNode(last), SQLStandardLexer.RightParen)) {
            first++;
            last--;
        }
        STMTreeNode source = condition.getChildNode(first);
        SQLQueryRowsSourceModel row;
        if (isToken(source, SQLStandardLexer.SELECT) || isToken(source, SQLStandardLexer.WITH)) {
            int from = source.getRealInterval().a;
            int conditionStart = condition.getRealInterval().a;
            String query = condition.getTextContent().substring(
                from - conditionStart, condition.getChildNode(last).getRealInterval().b + 1 - conditionStart);
            row = resolveQueryRow(query, from, context, statistics);
        } else {
            row = first == 2 ? findCursorRow(source, context) : null;
        }
        return row == null ? null : new SQLQueryLocalVariableInfo(makeUnregisteredName(condition.getChildNode(0), context.getDialect()),
            SQLDialectFeatures.LocalVariableKind.ROW_REFERENCE, SQLQueryExprType.UNKNOWN, row, false);
    }

    private static boolean isToken(@NotNull STMTreeNode node, int type) {
        return node.getPayload() instanceof Token token && token.getType() == type;
    }

    @Override
    public boolean tryResolveValueRelations(@NotNull SQLQueryRowsDataContext context, @NotNull SQLQueryRecognitionContext statistics) {
        for (SQLQueryStatementModel branch : this.branches) {
            if (statistics.getMonitor().isCanceled() || !branch.tryResolveValueRelations(this.valueContext(context), statistics)) {
                return false;
            }
        }
        return true;
    }

    @Override
    protected <R, T> R applyImpl(@NotNull SQLQueryNodeModelVisitor<T, R> visitor, T arg) {
        return visitor.visitConditionalStatement(this, arg);
    }
}
