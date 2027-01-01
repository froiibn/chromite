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

import org.jkiss.code.NotNull;
import org.jkiss.code.Nullable;
import com.seizia.chromite.model.lsm.sql.impl.syntax.SQLStandardParser;
import com.seizia.chromite.model.sql.SQLDialectFeatures;
import com.seizia.chromite.model.sql.semantics.*;
import com.seizia.chromite.model.sql.semantics.context.*;
import com.seizia.chromite.model.sql.semantics.model.SQLQueryNodeModelVisitor;
import com.seizia.chromite.model.sql.semantics.model.expressions.SQLQueryValueExpression;
import com.seizia.chromite.model.sql.semantics.model.select.SQLQueryRowsSourceModel;
import com.seizia.chromite.model.stm.STMKnownRuleNames;
import com.seizia.chromite.model.stm.STMTreeNode;

import java.util.ArrayList;
import java.util.List;

/**
 * Declares one or more local variables, or a routine parameter with its explicit type.
 * <p>
 * 변경 이력:
 * - 2027-01-02 Chromite: {@code r t%ROWTYPE}와 {@code r c%ROWTYPE}를 행으로 둠 (작업 1387,
 *   docs/chromite/swing-sql-completion.md "선언한 레코드와 반복문의 행")
 */
public final class SQLQueryVariableDeclarationStatement extends SQLQueryStatementModel {
    private static final String ROWTYPE = "ROWTYPE"; //$NON-NLS-1$

    public static final class Declaration {
        @NotNull
        private final SQLQuerySymbolEntry name;
        private final boolean parameter;
        @Nullable
        private final String typeRefString;
        @Nullable
        private SQLQueryExprType type;
        @Nullable
        private final SQLQueryValueExpression initializer;
        @Nullable
        private SQLQueryRowsSourceContext initializerContext;
        @Nullable
        private final SQLQueryModelRecognizer.TypeReference typeReference;
        @NotNull
        private final List<String> modifiers;
        // The table or cursor before %ROWTYPE
        @Nullable
        private final STMTreeNode rowTypeOwner;

        @NotNull
        public List<String> getModifiers() {
            return this.modifiers;
        }

        public Declaration(@NotNull SQLQuerySymbolEntry name, boolean parameter, @Nullable String typeRefString) {
            this(name, parameter, typeRefString, null, null, List.of(), null);
        }

        private Declaration(
            @NotNull SQLQuerySymbolEntry name, boolean parameter, @Nullable String typeRefString,
            @Nullable SQLQueryValueExpression initializer,
            @Nullable SQLQueryModelRecognizer.TypeReference typeReference,
            @NotNull List<String> modifiers,
            @Nullable STMTreeNode rowTypeOwner
        ) {
            this.name = name;
            this.parameter = parameter;
            this.typeRefString = typeRefString;
            this.initializer = initializer;
            this.typeReference = typeReference;
            this.modifiers = List.copyOf(modifiers);
            this.rowTypeOwner = rowTypeOwner;
        }

        @NotNull
        public SQLQuerySymbolEntry getName() {
            return this.name;
        }

        public boolean isParameter() {
            return this.parameter;
        }

        @Nullable
        public String getTypeRefString() {
            return this.typeRefString;
        }

        @NotNull
        public SQLQueryExprType getType() {
            if (this.type == null) {
                throw new IllegalStateException("Local variable type has not been resolved");
            }
            return this.type;
        }

        private void setType(@NotNull SQLQueryExprType type) {
            if (this.type != null) {
                throw new IllegalStateException("Local variable type has already been resolved");
            }
            this.type = type;
        }
    }

    @NotNull
    private final List<Declaration> declarations;
    private final boolean individuallyTyped;
    private final boolean sharedType;

    private SQLQueryVariableDeclarationStatement(
        @NotNull STMTreeNode node, @NotNull List<Declaration> declarations, boolean individuallyTyped, boolean sharedType
    ) {
        super(node, declarations.stream().map(d -> d.initializer).filter(i -> i != null).toArray(SQLQueryValueExpression[]::new));
        this.declarations = List.copyOf(declarations);
        this.individuallyTyped = individuallyTyped;
        this.sharedType = sharedType;
    }

    @NotNull
    public static SQLQueryVariableDeclarationStatement recognize(@NotNull SQLQueryModelRecognizer recognizer, @NotNull STMTreeNode node) {
        List<Declaration> declarations = new ArrayList<>();
        boolean individuallyTyped = false;
        boolean sharedType = false;
        if (node.getNodeKindId() == SQLStandardParser.RULE_routineArgument) {
            STMTreeNode identifier = node.findFirstChildOfName(STMKnownRuleNames.identifier);
            STMTreeNode type = node.findFirstChildOfName(STMKnownRuleNames.dataType);
            if (identifier != null && type != null) {
                SQLQuerySymbolEntry name = recognizer.collectLocalVariableName(identifier);
                STMTreeNode defaults = node.findFirstChildOfName(STMKnownRuleNames.routineParameterDefault);
                STMTreeNode value = defaults == null ? null : defaults.findFirstChildOfName(STMKnownRuleNames.valueExpression);
                if (name != null) {
                    SQLQueryModelRecognizer.TypeReference typeReference = recognizer.collectTypeReference(node);
                    Declaration declaration = new Declaration(name, true, typeReference.spelling(),
                        value == null ? null : recognizer.collectValueExpression(value, null), typeReference,
                        recognizer.collectSignatureModifiers(node), null);
                    declarations.add(declaration);
                }
            }
        } else {
            List<STMTreeNode> typed = node.findChildrenOfName(STMKnownRuleNames.localTypedVariable);
            individuallyTyped = typed.size() > 1;
            for (STMTreeNode item : typed) {
                STMTreeNode identifier = item.findFirstChildOfName(STMKnownRuleNames.identifier);
                SQLQuerySymbolEntry name = identifier == null ? null : recognizer.collectLocalVariableName(identifier);
                if (name != null) {
                    STMTreeNode type = item.findFirstChildOfName(STMKnownRuleNames.localVariableType);
                    STMTreeNode value = item.findFirstChildOfName(STMKnownRuleNames.valueExpression);
                    SQLQueryModelRecognizer.TypeReference typeReference = type == null ? null : recognizer.collectTypeReference(type);
                    declarations.add(new Declaration(name, false, typeReference == null ? null : typeReference.spelling(),
                        value == null ? null : recognizer.collectValueExpression(value, null),
                        typeReference, List.of(), findRowTypeOwner(type)));
                }
            }
            if (typed.isEmpty()) {
                List<STMTreeNode> names = node.findChildrenOfName(STMKnownRuleNames.identifier);
                sharedType = names.size() > 1;
                STMTreeNode type = node.findFirstChildOfName(STMKnownRuleNames.localVariableType);
                STMTreeNode value = node.findFirstChildOfName(STMKnownRuleNames.valueExpression);
                SQLQueryValueExpression initializer = value == null ? null : recognizer.collectValueExpression(value, null);
                SQLQueryModelRecognizer.TypeReference typeReference = type == null ? null : recognizer.collectTypeReference(type);
                for (STMTreeNode child : names) {
                    SQLQuerySymbolEntry name = recognizer.collectLocalVariableName(child);
                    if (name != null) {
                        // A shared DEFAULT expression belongs to the declaration group, not to every name.
                        declarations.add(new Declaration(name, false, typeReference == null ? null : typeReference.spelling(),
                            initializer, typeReference, List.of(), findRowTypeOwner(type)));
                        initializer = null;
                    }
                }
            }
        }
        return new SQLQueryVariableDeclarationStatement(node, declarations, individuallyTyped, sharedType);
    }

    @Nullable
    private static STMTreeNode findRowTypeOwner(@Nullable STMTreeNode type) {
        STMTreeNode anchor = type == null ? null : type.findNonErrorChildren().stream()
            .filter(child -> child.getNodeKindId() == SQLStandardParser.RULE_anchoredTypeReference).findFirst().orElse(null);
        STMTreeNode word = anchor == null ? null : anchor.findLastNonErrorChild();
        return word == null || !ROWTYPE.equalsIgnoreCase(word.getTextContent())
            ? null : anchor.findFirstChildOfName(STMKnownRuleNames.qualifiedName);
    }

    @Nullable
    private static SQLQueryRowsSourceModel resolveRowType(
        @NotNull STMTreeNode owner, @NotNull SQLQueryRowsSourceContext context, @NotNull SQLQueryRecognitionContext statistics
    ) {
        SQLQueryRowsSourceModel cursorRow = findCursorRow(owner, context);
        return cursorRow != null
            ? cursorRow : resolveQueryRow("SELECT * FROM " + owner.getTextContent(), 0, context, statistics); //$NON-NLS-1$
    }

    @NotNull
    public List<Declaration> getDeclarations() {
        return this.declarations;
    }

    @NotNull
    @Override
    protected SQLQueryRowsSourceContext resolveStatementImpl(
        @NotNull SQLQueryRowsSourceContext context, @NotNull SQLQueryRecognitionContext statistics
    ) {
        SQLDialectFeatures.ProceduralSyntaxFamily family = context.getDialect().getDialectFeatures().getProceduralSyntaxFamily();
        boolean unsupportedTyped = this.individuallyTyped && family == SQLDialectFeatures.ProceduralSyntaxFamily.FIREBIRD_PSQL;
        boolean unsupportedShared = this.sharedType && family != SQLDialectFeatures.ProceduralSyntaxFamily.GENERIC;
        if (unsupportedTyped || unsupportedShared) {
            statistics.appendError(this.getSyntaxNode(), "Unsupported local variable declaration for this dialect");
            return context;
        }
        for (Declaration declaration : this.declarations) {
            if (declaration.initializer != null) {
                declaration.initializerContext = context;
                declaration.initializer.resolveRowSources(context, statistics);
            }
            String typeRefString = declaration.getTypeRefString();
            SQLQueryExprType type = declaration.typeReference != null
                ? SQLQuerySemanticUtils.resolveTypeReference(context, statistics, declaration.typeReference)
                : typeRefString == null
                ? SQLQueryExprType.UNKNOWN
                : SQLQuerySemanticUtils.resolveTypeReference(
                    context, statistics, declaration.getName().getSyntaxNode(), typeRefString);
            declaration.setType(type);
            SQLQueryRowsSourceModel row = declaration.rowTypeOwner == null
                ? null : resolveRowType(declaration.rowTypeOwner, context, statistics);
            SQLDialectFeatures.LocalVariableKind kind = row != null ? SQLDialectFeatures.LocalVariableKind.ROW_VALUE
                : "refcursor".equalsIgnoreCase(typeRefString)
                ? SQLDialectFeatures.LocalVariableKind.CURSOR_VALUE : SQLDialectFeatures.LocalVariableKind.VALUE;
            SQLQueryLocalVariableInfo binding = new SQLQueryLocalVariableInfo(
                declaration.getName(), kind, declaration.getType(), row, declaration.isParameter());
            SQLQueryLocalVariablesContext next = context.getLocalVariables().withLocalVariable(binding);
            if (next == context.getLocalVariables()) {
                statistics.appendError(declaration.getName().getSyntaxNode(), "Local variable is already declared in this scope");
                if (declaration.getName().isNotClassified()) {
                    declaration.getName().getSymbol().setSymbolClass(SQLQuerySymbolClass.ERROR);
                }
            } else {
                declaration.getName().setDefinition(binding);
                context = context.withLocalVariables(next);
            }
        }
        return context;
    }

    @Override
    public boolean tryResolveValueRelations(@NotNull SQLQueryRowsDataContext context, @NotNull SQLQueryRecognitionContext statistics) {
        for (Declaration declaration : this.declarations) {
            if (declaration.initializer != null && declaration.initializerContext != null &&
                !declaration.initializer.tryResolveValueRelations(declaration.initializerContext.makeEmptyTuple(), statistics)) {
                return false;
            }
        }
        return true;
    }

    @Override
    protected <R, T> R applyImpl(@NotNull SQLQueryNodeModelVisitor<T, R> visitor, T arg) {
        return visitor.visitVariableDeclarationStatement(this, arg);
    }
}
