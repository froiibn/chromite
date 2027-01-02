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
import com.seizia.chromite.model.sql.semantics.*;
import com.seizia.chromite.model.sql.semantics.context.*;
import com.seizia.chromite.model.sql.semantics.model.SQLQueryModelContent;
import com.seizia.chromite.model.sql.semantics.model.SQLQueryNodeModelVisitor;
import com.seizia.chromite.model.sql.semantics.model.ddl.SQLQueryColumnSpec;
import com.seizia.chromite.model.sql.semantics.model.select.SQLQueryRowsLocalTableModel;
import com.seizia.chromite.model.sql.semantics.model.select.SQLQueryRowsSourceModel;
import com.seizia.chromite.model.stm.STMKnownRuleNames;
import com.seizia.chromite.model.stm.STMTreeNode;

import java.util.ArrayList;
import java.util.List;

/**
 * Cursor, table variable or temporary table declaration.
 * <p>
 * 설계: 커서는 이름과 질의만 본다. 그래서 커서 이름이 키워드 앞에 오는 형태({@code cursorDeclaration})와 뒤에 오는
 * PL/SQL 형태({@code proceduralCursorDeclaration})를 같은 길로 읽는다.
 * <p>
 * 변경 이력:
 * - 2026-12-15 PL/SQL {@code CURSOR c [(params)] [RETURN type] IS query}도 커서로 읽음(앱 변경 398,
 *   docs/chromite/swing-sql-completion.md "PL/SQL 선언부")
 * - 2026-12-29 {@link #getBinding}: 앞 문장의 테이블 변수를 뒤 문장의 분석에 넘김 (작업 1239, docs/chromite/swing-sql-completion.md "본문 안의 문장")
 * - 2027-01-02 커서의 이름에 그 질의의 행을 더함 (작업 1387,
 *   docs/chromite/swing-sql-completion.md "선언한 레코드와 반복문의 행")
 */
public final class SQLQueryRelationDeclarationStatement extends SQLQueryStatementModel {
    @Nullable
    private final SQLQuerySymbolEntry name;
    @Nullable
    private final SQLDialectFeatures.LocalVariableKind kind;
    private final boolean temporary;
    @Nullable
    private final SQLQueryRowsLocalTableModel rows;
    @Nullable
    private final SQLQueryModelContent sql;
    @Nullable
    private SQLQueryLocalVariableInfo binding;

    private SQLQueryRelationDeclarationStatement(
        @NotNull STMTreeNode node, @Nullable SQLQuerySymbolEntry name,
        @Nullable SQLDialectFeatures.LocalVariableKind kind, boolean temporary, @Nullable SQLQueryRowsLocalTableModel rows,
        @Nullable SQLQueryModelContent sql
    ) {
        super(node, sql, rows);
        this.name = name;
        this.kind = kind;
        this.temporary = temporary;
        this.rows = rows;
        this.sql = sql;
    }

    @NotNull
    public static SQLQueryRelationDeclarationStatement recognize(@NotNull SQLQueryModelRecognizer recognizer, @NotNull STMTreeNode node) {
        int kind = node.getNodeKindId();
        boolean cursor = kind == SQLStandardParser.RULE_cursorDeclaration || kind == SQLStandardParser.RULE_proceduralCursorDeclaration;
        boolean create = kind == SQLStandardParser.RULE_createTableStatement;
        STMTreeNode tableName = node.findFirstChildOfName(STMKnownRuleNames.tableName);
        STMTreeNode cursorName = node.findFirstChildOfName(STMKnownRuleNames.cursorName);
        boolean temporary = create
            ? isTemporaryCreate(node)
            : tableName != null || hasTemporaryModifier(node);
        SQLQuerySymbolEntry name;
        // TODO: Retain the full qualified relation name (e.g. SESSION.items), not just its final symbol.
        // Qualification and temporary-table visibility are dialect-specific: supported qualified
        // FROM/DROP references must match the declaration without conflating same-leaf names.
        // Temporary-relation storage and removal must follow the same dialect-aware naming rules.
        if (create) {
            SQLQueryComplexName qualified = temporary ? recognizer.collectTableName(node) : null;
            name = qualified == null || qualified.parts.isEmpty() ? null : qualified.parts.getLast();
        } else if (tableName != null) {
            SQLQueryComplexName qualified = recognizer.collectQualifiedName(tableName);
            name = qualified == null || qualified.parts.isEmpty() ? null : qualified.parts.getLast();
        } else {
            name = collectCursorName(recognizer, cursorName);
        }
        SQLQueryModelContent sql = null;
        if (cursor) {
            STMTreeNode query = node.findFirstChildOfName(STMKnownRuleNames.directSqlDataStatement);
            if (query != null) {
                sql = recognizer.recognizeDataStatement(query);
            }
        }
        SQLDialectFeatures.LocalVariableKind bindingKind = null;
        SQLQueryRowsLocalTableModel rows = null;
        if (name != null) {
            bindingKind = cursor ? SQLDialectFeatures.LocalVariableKind.CURSOR : SQLDialectFeatures.LocalVariableKind.ROWSET;
            if (!cursor) {
                List<SQLQueryColumnSpec> columns = new ArrayList<>();
                STMTreeNode elements = node.findFirstChildOfName(STMKnownRuleNames.tableElementList);
                if (elements != null) {
                    for (STMTreeNode element : elements.findChildrenOfName(STMKnownRuleNames.tableElement)) {
                        STMTreeNode column = element.findFirstChildOfName(STMKnownRuleNames.columnDefinition);
                        if (column != null) {
                            columns.add(SQLQueryColumnSpec.recognize(recognizer, column));
                        }
                    }
                }
                rows = new SQLQueryRowsLocalTableModel(node, name, columns);
            }
        }
        return new SQLQueryRelationDeclarationStatement(node, name, bindingKind, temporary, rows, sql);
    }

    static boolean isTemporaryCreate(@NotNull STMTreeNode node) {
        STMTreeNode head = node.findFirstChildOfName(STMKnownRuleNames.createTableHead);
        STMTreeNode table = node.findFirstChildOfName(STMKnownRuleNames.tableName);
        return head != null && (hasTemporaryModifier(head) ||
            table != null && table.getTextContent().startsWith("#"));
    }

    private static boolean hasTemporaryModifier(@NotNull STMTreeNode node) {
        return node.findNonErrorChildren().stream().anyMatch(child -> child.getPayload() instanceof Token token &&
            (token.getType() == SQLStandardLexer.TEMP || token.getType() == SQLStandardLexer.TEMPORARY));
    }

    @Nullable
    static SQLQuerySymbolEntry collectCursorName(@NotNull SQLQueryModelRecognizer recognizer, @Nullable STMTreeNode node) {
        STMTreeNode identifier = node == null ? null : node.findFirstChildOfName(STMKnownRuleNames.identifier);
        return identifier == null ? null : recognizer.collectIdentifier(identifier, null);
    }

    @Nullable
    public SQLQuerySymbolEntry getName() {
        return this.name;
    }

    /**
     * What the statement declares, once it is resolved: a later statement of the script that is analyzed alone gets it with
     * {@link SQLQueryModelRecognizer#recognizeQuery(SQLQueryRecognitionContext, String, SQLQueryVariablesSubset, List)}.
     */
    @Nullable
    public SQLQueryLocalVariableInfo getBinding() {
        return this.binding;
    }

    @NotNull
    @Override
    protected SQLQueryRowsSourceContext resolveStatementImpl(
        @NotNull SQLQueryRowsSourceContext context, @NotNull SQLQueryRecognitionContext statistics
    ) {
        if (this.sql != null) {
            this.sql.resolveObjectAndRowsReferences(context, statistics);
        }
        if (this.name != null && this.kind != null) {
            if (this.rows != null) {
                this.rows.resolveRowSources(context, statistics);
            }
            SQLQueryRowsSourceModel bindingRows = this.sql instanceof SQLQueryRowsSourceModel query ? query : this.rows;
            this.binding = new SQLQueryLocalVariableInfo(
                this.name, this.kind, SQLQueryExprType.UNKNOWN, bindingRows, false);
            if (this.temporary) {
                context = context.withTemporaryRelation(this.binding);
                this.name.setDefinition(this.binding);
            } else {
                SQLQueryLocalVariablesContext next = context.getLocalVariables().withLocalVariable(this.binding);
                if (next == context.getLocalVariables()) {
                    statistics.appendError(this.name.getSyntaxNode(), "Local relation is already declared in this scope");
                    if (this.name.isNotClassified()) {
                        this.name.getSymbol().setSymbolClass(SQLQuerySymbolClass.ERROR);
                    }
                } else {
                    this.name.setDefinition(this.binding);
                    context = context.withLocalVariables(next);
                }
            }
        }
        return context;
    }

    @Override
    public boolean tryResolveValueRelations(@NotNull SQLQueryRowsDataContext context, @NotNull SQLQueryRecognitionContext statistics) {
        SQLQueryRowsDataContext input = this.valueContext(context);
        return (this.sql == null || this.sql.tryResolveValueRelations(input, statistics)) &&
            (this.rows == null || this.rows.tryResolveValueRelations(input, statistics));
    }

    @Override
    protected <R, T> R applyImpl(@NotNull SQLQueryNodeModelVisitor<T, R> visitor, T arg) {
        return visitor.visitRelationDeclarationStatement(this, arg);
    }
}
