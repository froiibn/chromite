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
import org.antlr.v4.runtime.misc.Interval;
import org.jkiss.code.NotNull;
import org.jkiss.code.Nullable;
import com.seizia.chromite.model.lsm.sql.impl.syntax.SQLStandardLexer;
import com.seizia.chromite.model.lsm.sql.impl.syntax.SQLStandardParser;
import com.seizia.chromite.model.sql.SQLDialect;
import com.seizia.chromite.model.sql.SQLDialectFeatures;
import com.seizia.chromite.model.sql.SQLUtils;
import com.seizia.chromite.model.sql.semantics.SQLQueryComplexName;
import com.seizia.chromite.model.sql.semantics.SQLQueryLexicalScope;
import com.seizia.chromite.model.sql.semantics.SQLQueryModelRecognizer;
import com.seizia.chromite.model.sql.semantics.SQLQueryRecognitionContext;
import com.seizia.chromite.model.sql.semantics.SQLQuerySymbolClass;
import com.seizia.chromite.model.sql.semantics.SQLQuerySymbolEntry;
import com.seizia.chromite.model.sql.semantics.SQLQuerySymbolOrigin;
import com.seizia.chromite.model.sql.semantics.context.SQLQueryLocalVariableInfo;
import com.seizia.chromite.model.sql.semantics.context.SQLQueryRowsDataContext;
import com.seizia.chromite.model.sql.semantics.context.SQLQueryRowsSourceContext;
import com.seizia.chromite.model.sql.semantics.model.SQLQueryMemberAccessEntry;
import com.seizia.chromite.model.sql.semantics.model.SQLQueryModel;
import com.seizia.chromite.model.sql.semantics.model.SQLQueryModelContent;
import com.seizia.chromite.model.sql.semantics.model.SQLQueryNodeModel;
import com.seizia.chromite.model.sql.semantics.model.SQLQueryNodeModelVisitor;
import com.seizia.chromite.model.sql.semantics.model.select.SQLQueryRowsSourceModel;
import com.seizia.chromite.model.stm.STMTreeNode;

import java.util.ArrayList;
import java.util.List;

/**
 * A statement transfers the bindings and temporary relations visible to its successor.
 * <p>
 * 설계: 문법 규칙마다 모델 하나를 고른다. 같은 뜻의 선언이 문법에서 다른 규칙이면(PL/SQL의 {@code CURSOR c IS}) 같은 모델로 보낸다.
 * <p>
 * 변경 이력:
 * - 2027-01-02 Chromite: 레코드와 반복문의 행을 커서와 질의에서 얻음 (작업 1387,
 *   docs/chromite/swing-sql-completion.md "선언한 레코드와 반복문의 행")
 * - 2027-01-02 Chromite: 문법이 식으로 읽지 않는 조건, 대입, 호출에서도 행 이름의 점 뒤에 열을 제안함 (작업 1381,
 *   docs/chromite/swing-sql-completion.md "SQL 문장 밖의 행 이름")
 * - 2026-12-15 PL/SQL 커서 선언({@code proceduralCursorDeclaration})도 커서 선언 모델로. 문법이 그 형태를 선언부 전용 규칙으로
 *   읽게 되었다(앱 변경 398, docs/chromite/swing-sql-completion.md "PL/SQL 선언부")
 */
public abstract class SQLQueryStatementModel extends SQLQueryModelContent {
    @Nullable
    private SQLQueryRowsSourceContext inputContext;

    protected SQLQueryStatementModel(@NotNull STMTreeNode node, @Nullable SQLQueryNodeModel... children) {
        super(node.getRealInterval(), node, children);
    }

    @NotNull
    public static SQLQueryStatementModel recognize(@NotNull SQLQueryModelRecognizer recognizer, @NotNull STMTreeNode node) {
        return switch (node.getNodeKindId()) {
            case SQLStandardParser.RULE_proceduralBlock -> SQLQueryStatementBlock.recognize(recognizer, node);
            case SQLStandardParser.RULE_proceduralIf, SQLStandardParser.RULE_proceduralCase,
                SQLStandardParser.RULE_proceduralLoop, SQLStandardParser.RULE_proceduralRepeat,
                SQLStandardParser.RULE_proceduralTryCatch -> SQLQueryConditionalStatement.recognize(recognizer, node);
            case SQLStandardParser.RULE_routineArgument, SQLStandardParser.RULE_localVariableDeclaration ->
                SQLQueryVariableDeclarationStatement.recognize(recognizer, node);
            case SQLStandardParser.RULE_cursorDeclaration, SQLStandardParser.RULE_proceduralCursorDeclaration,
                SQLStandardParser.RULE_localRelationDeclaration ->
                SQLQueryRelationDeclarationStatement.recognize(recognizer, node);
            case SQLStandardParser.RULE_createTableStatement ->
                SQLQueryRelationDeclarationStatement.isTemporaryCreate(node)
                    ? SQLQueryRelationDeclarationStatement.recognize(recognizer, node)
                    : SQLQueryEmbeddedStatement.recognize(recognizer, node);
            case SQLStandardParser.RULE_cursorOperation -> SQLQueryCursorOperationStatement.recognize(recognizer, node);
            case SQLStandardParser.RULE_variableAssignmentStatement -> SQLQueryAssignmentStatement.recognize(recognizer, node);
            case SQLStandardParser.RULE_directSqlDataStatement, SQLStandardParser.RULE_selectStatementSingleRow,
                SQLStandardParser.RULE_dropTableStatement,
                SQLStandardParser.RULE_callStatement ->
                SQLQueryEmbeddedStatement.recognize(recognizer, node);
            case SQLStandardParser.RULE_proceduralStatements, SQLStandardParser.RULE_proceduralDeclarations,
                SQLStandardParser.RULE_routineDeclarationsAndBlock, SQLStandardParser.RULE_firebirdBlock,
                SQLStandardParser.RULE_dollarBodyContents,
                SQLStandardParser.RULE_routineSignature -> SQLQueryStatementSequence.recognize(recognizer, node);
            case SQLStandardParser.RULE_proceduralStatement, SQLStandardParser.RULE_proceduralDeclaration,
                SQLStandardParser.RULE_variableStatement,
                SQLStandardParser.RULE_sqlQueryBody,
                SQLStandardParser.RULE_sqlSchemaStatement, SQLStandardParser.RULE_routineDefinition,
                SQLStandardParser.RULE_routineBody, SQLStandardParser.RULE_routineBodyContent,
                SQLStandardParser.RULE_triggerBody, SQLStandardParser.RULE_dollarQuotedBody,
                SQLStandardParser.RULE_dollarBodyElement, SQLStandardParser.RULE_anonymousBlockStatement,
                SQLStandardParser.RULE_createNamedObjectStatement, SQLStandardParser.RULE_alterNamedObjectStatement,
                SQLStandardParser.RULE_createTriggerStatement, SQLStandardParser.RULE_alterTriggerStatement ->
                SQLQueryStatementSequence.recognize(recognizer, node);
            default -> new SQLQueryUnknownStatement(node);
        };
    }

    @NotNull
    static List<SQLQueryStatementModel> recognizeChildren(@NotNull SQLQueryModelRecognizer recognizer, @NotNull STMTreeNode node) {
        List<SQLQueryStatementModel> result = new ArrayList<>();
        for (STMTreeNode child : node.findNonErrorChildren()) {
            if (!(child.getPayload() instanceof Token)) {
                if (isSyntaxWrapper(child.getNodeKindId())) {
                    result.addAll(recognizeChildren(recognizer, child));
                } else {
                    SQLQueryStatementModel statement = recognize(recognizer, child);
                    if (!(statement instanceof SQLQueryUnknownStatement) ||
                        child.getNodeKindId() == SQLStandardParser.RULE_proceduralStatementTokens) {
                        result.add(statement);
                    }
                }
            }
        }
        return result;
    }

    private static boolean isSyntaxWrapper(int kind) {
        return switch (kind) {
            case SQLStandardParser.RULE_proceduralStatement, SQLStandardParser.RULE_routineDefinition,
                SQLStandardParser.RULE_proceduralDeclaration,
                SQLStandardParser.RULE_routineTrailing,
                SQLStandardParser.RULE_routineBody, SQLStandardParser.RULE_routineBodyContent,
                SQLStandardParser.RULE_triggerBody, SQLStandardParser.RULE_dollarQuotedBody,
                SQLStandardParser.RULE_dollarBodyElement, SQLStandardParser.RULE_sqlQueryBody,
                SQLStandardParser.RULE_sqlSchemaStatement -> true;
            default -> false;
        };
    }

    /** Resolve once in source order, retaining the incoming context for the value phase. */
    @NotNull
    public final SQLQueryRowsSourceContext resolveStatement(
        @NotNull SQLQueryRowsSourceContext context,
        @NotNull SQLQueryRecognitionContext statistics
    ) {
        this.inputContext = context;
        return this.resolveStatementImpl(context, statistics);
    }

    @NotNull
    protected abstract SQLQueryRowsSourceContext resolveStatementImpl(
        @NotNull SQLQueryRowsSourceContext context,
        @NotNull SQLQueryRecognitionContext statistics
    );

    @Override
    public final void resolveObjectAndRowsReferences(
        @NotNull SQLQueryRowsSourceContext context,
        @NotNull SQLQueryRecognitionContext statistics
    ) {
        this.resolveStatement(context, statistics);
    }

    /**
     * The grammar takes the conditions, assignments and calls of a procedural language as loose words, without expressions. A name
     * before a period can still be one of a row, such as NEW in a trigger: its columns go behind the period.
     */
    protected final void resolveLooseRowNames(@NotNull STMTreeNode words, @NotNull SQLQueryRowsSourceContext context) {
        SQLDialect dialect = context.getDialect();
        for (int i = 1; i < words.getChildCount(); i++) {
            STMTreeNode period = words.getChildNode(i);
            STMTreeNode rowName = words.getChildNode(i - 1);
            if (!isPeriod(period) || !(rowName.getPayload() instanceof Token) || i > 1 && isPeriod(words.getChildNode(i - 2))) {
                continue;
            }
            SQLQuerySymbolEntry name = makeUnregisteredName(rowName, dialect);
            if (context.getLocalVariables().findLocalVariable(name, SQLDialectFeatures.LocalVariableCapability.FIELDS) == null) {
                continue;
            }
            SQLQueryRowsSourceContext.SourceResolutionInfo row = context.findReferencedSource(
                new SQLQueryComplexName(rowName, List.of(name), 0, null));
            if (row != null) {
                SQLQuerySymbolOrigin columns = new SQLQuerySymbolOrigin.ColumnRefFromReferencedContext(row.target());
                SQLQueryLexicalScope scope = new SQLQueryLexicalScope();
                // The period itself: behind a name that is no keyword, completion looks for it before the origin of the scope
                SQLQueryMemberAccessEntry access = new SQLQueryMemberAccessEntry(period);
                access.setOrigin(columns);
                scope.registerItem(access);
                int start = period.getRealInterval().b + 1;
                int end = start;
                STMTreeNode next = i + 1 < words.getChildCount() ? words.getChildNode(i + 1) : null;
                if (next != null && next.getRealInterval().a == start && isName(dialect, next.getTextContent())) {
                    // Only completion sees this entry: whether the row has the column is not checked, so nothing may highlight it.
                    // The class keeps keywords out of the list.
                    SQLQuerySymbolEntry column = makeUnregisteredName(next, dialect);
                    column.getSymbol().setSymbolClass(SQLQuerySymbolClass.COLUMN);
                    column.setOrigin(columns);
                    scope.registerItem(column);
                    end = next.getRealInterval().b + 1;
                }
                scope.setInterval(Interval.of(start, end));
                scope.setSymbolsOrigin(columns);
                this.registerLexicalScope(scope);
            }
        }
    }

    /**
     * The row a cursor declared before gives, or null when there is no such cursor or its query is not known.
     */
    @Nullable
    protected static SQLQueryRowsSourceModel findCursorRow(@NotNull STMTreeNode cursorName, @NotNull SQLQueryRowsSourceContext context) {
        SQLQueryLocalVariableInfo cursor = context.getLocalVariables().findLocalVariable(
            makeUnregisteredName(cursorName, context.getDialect()), SQLDialectFeatures.LocalVariableCapability.CURSOR);
        return cursor == null ? null : cursor.rows();
    }

    /**
     * The row of a query that is not in the syntax tree as one, or null when it has no known columns. It is analyzed on its own:
     * neither its names nor its errors get into the analysis of this statement.
     *
     * @param offset where the query stands in this statement, as Ctrl+click goes to the place that names a column
     */
    @Nullable
    protected static SQLQueryRowsSourceModel resolveQueryRow(
        @NotNull String query,
        int offset,
        @NotNull SQLQueryRowsSourceContext context,
        @NotNull SQLQueryRecognitionContext statistics
    ) {
        if (!statistics.useRealMetadata() || context.getConnectionInfo().isDummy()) {
            return null;
        }
        SQLQueryModel model = SQLQueryModelRecognizer.recognizeQueryPart(new SQLQueryRecognitionContext(
            statistics.getMonitor(), statistics.getExecutionContext(), true, false, statistics.getSyntaxManager(), context.getDialect()
        ), query, offset);
        return model != null && model.getQueryModel() instanceof SQLQueryRowsSourceModel rows
            && !rows.getRowsDataContext().getColumnsList().isEmpty() ? rows : null;
    }

    /**
     * A name only this model knows: it is not highlighted, and completion and navigation don't find it.
     */
    @NotNull
    protected static SQLQuerySymbolEntry makeUnregisteredName(@NotNull STMTreeNode node, @NotNull SQLDialect dialect) {
        String rawName = node.getTextContent();
        return new SQLQuerySymbolEntry(node, SQLUtils.identifierToCanonicalForm(dialect, rawName, false, false), rawName, null);
    }

    private static boolean isPeriod(@NotNull STMTreeNode node) {
        return node.getPayload() instanceof Token token && token.getType() == SQLStandardLexer.Period;
    }

    private static boolean isName(@NotNull SQLDialect dialect, @NotNull String text) {
        return !text.isEmpty() && Character.isUnicodeIdentifierStart(text.charAt(0)) || dialect.isQuotedIdentifier(text);
    }

    @NotNull
    protected final SQLQueryRowsDataContext valueContext(@NotNull SQLQueryRowsDataContext fallback) {
        return this.inputContext == null ? fallback : this.inputContext.makeEmptyTuple();
    }

    @Nullable
    @Override
    protected <R, T> R applyImpl(@NotNull SQLQueryNodeModelVisitor<T, R> visitor, @Nullable T arg) {
        return visitor.visitStatement(this, arg);
    }
}
