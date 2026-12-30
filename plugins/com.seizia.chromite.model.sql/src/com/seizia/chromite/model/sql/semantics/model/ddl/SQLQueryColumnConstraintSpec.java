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
package com.seizia.chromite.model.sql.semantics.model.ddl;

import org.antlr.v4.runtime.Token;
import org.antlr.v4.runtime.misc.Interval;
import org.jkiss.code.NotNull;
import org.jkiss.code.Nullable;
import org.jkiss.dbeaver.DBException;
import com.seizia.chromite.model.lsm.sql.impl.syntax.SQLStandardLexer;
import com.seizia.chromite.model.sql.semantics.*;
import com.seizia.chromite.model.sql.semantics.context.SQLQueryExprType;
import com.seizia.chromite.model.sql.semantics.context.SQLQueryResultColumn;
import com.seizia.chromite.model.sql.semantics.context.SQLQueryRowsDataContext;
import com.seizia.chromite.model.sql.semantics.context.SQLQueryRowsSourceContext;
import com.seizia.chromite.model.sql.semantics.model.SQLQueryNodeModel;
import com.seizia.chromite.model.sql.semantics.model.SQLQueryNodeModelVisitor;
import com.seizia.chromite.model.sql.semantics.model.expressions.SQLQueryValueExpression;
import com.seizia.chromite.model.sql.semantics.model.select.SQLQueryRowsTableDataModel;
import com.seizia.chromite.model.stm.STMTreeNode;
import com.seizia.chromite.model.struct.*;

import java.util.*;
import java.util.stream.Collectors;

/**
 * Describes a constraint in the definition of a column
 * <p>
 * 변경 이력:
 * - 2026-12-30 Chromite: 괄호 안이 비어 있어도 열을 제안함 (작업 1363, docs/chromite/swing-sql-completion.md "비어 있는 값과 열 목록")
 */
public class SQLQueryColumnConstraintSpec extends SQLQueryNodeModel {
    @Nullable
    private final SQLQueryComplexName constraintName;
    @NotNull
    private final SQLQueryColumnConstraintKind kind;

    @Nullable
    private final SQLQueryRowsTableDataModel referencedTable;
    @Nullable
    private final List<SQLQuerySymbolEntry> referencedColumns;
    @Nullable
    private final SQLQueryValueExpression checkExpression;
    @Nullable
    private final SQLQueryLexicalScope referencedColumnsScope;

    public SQLQueryColumnConstraintSpec(
        @NotNull STMTreeNode syntaxNode,
        @Nullable SQLQueryComplexName constraintName,
        @NotNull SQLQueryColumnConstraintKind kind,
        @Nullable SQLQueryRowsTableDataModel referencedTable,
        @Nullable List<SQLQuerySymbolEntry> referencedColumns,
        @Nullable SQLQueryValueExpression checkExpression,
        @Nullable SQLQueryLexicalScope referencedColumnsScope
    ) {
        super(syntaxNode.getRealInterval(), syntaxNode, checkExpression);
        this.constraintName = constraintName;
        this.kind = kind;
        this.referencedTable = referencedTable;
        this.referencedColumns = referencedColumns;
        this.checkExpression = checkExpression;
        this.referencedColumnsScope = referencedColumnsScope;
        if (referencedColumnsScope != null) {
            this.registerLexicalScope(referencedColumnsScope);
        }
    }

    /**
     * The place between the first brackets of the node, where the names of columns go
     */
    @Nullable
    static SQLQueryLexicalScope findColumnsPlace(@NotNull STMTreeNode node) {
        STMTreeNode open = findTerm(node, SQLStandardLexer.LeftParen);
        if (open == null) {
            return null;
        }
        STMTreeNode close = findTerm(node, SQLStandardLexer.RightParen);
        SQLQueryLexicalScope scope = new SQLQueryLexicalScope();
        scope.setInterval(Interval.of(open.getRealInterval().b + 1, close == null ? Integer.MAX_VALUE : close.getRealInterval().a));
        return scope;
    }

    @Nullable
    private static STMTreeNode findTerm(@NotNull STMTreeNode node, int tokenType) {
        return node.findNonErrorChildren().stream()
            .filter(child -> child.getPayload() instanceof Token token && token.getType() == tokenType)
            .findFirst().orElse(null);
    }

    @Nullable
    public SQLQueryComplexName getConstraintName() {
        return this.constraintName;
    }

    @NotNull
    public SQLQueryColumnConstraintKind getKind() {
        return this.kind;
    }

    @Override
    protected <R, T> R applyImpl(@NotNull SQLQueryNodeModelVisitor<T, R> visitor, T arg) {
        return visitor.visitColumnConstraintSpec(this, arg);
    }

    /**
     * Propagate semantics context and establish relations through the query model
     */
    public boolean tryResolveRelations(
        @NotNull SQLQueryRowsSourceContext rowsContext,
        @Nullable SQLQueryRowsDataContext tableDataContext,
        @NotNull SQLQueryRecognitionContext statistics
    ) {

        if (this.referencedTable != null) {
            SQLQueryRowsDataContext referencedContext = propagateForReferencedEntity(
                this.referencedTable, this.referencedColumns, this.referencedColumnsScope, rowsContext, statistics);
            if (referencedContext != null) {
                if (referencedContext.getColumnsList().size() != 1) {
                    statistics.appendWarning(this.getSyntaxNode(), "Inconsistent foreign key tuple size");
                }
            }
        }

        if (this.checkExpression != null && tableDataContext != null) {
            this.checkExpression.resolveRowSources(tableDataContext.getRowsSources(), statistics);
            return this.checkExpression.tryResolveValueRelations(tableDataContext, statistics);
        }
        return true;
    }

    /**
     * Propagate semantics context for referenced entity
     *
     * @param columnsPlace the brackets for the names of its columns
     */
    @Nullable
    public static SQLQueryRowsDataContext propagateForReferencedEntity(
        @NotNull SQLQueryRowsTableDataModel referencedTable,
        @Nullable List<SQLQuerySymbolEntry> referencedColumns,
        @Nullable SQLQueryLexicalScope columnsPlace,
        @NotNull SQLQueryRowsSourceContext rowsContext,
        @NotNull SQLQueryRecognitionContext statistics
    ) {
        statistics.setTreatErrorAsWarnings(true);
        referencedTable.resolveObjectAndRowsReferences(rowsContext, statistics);
        if (!referencedTable.tryResolveValueRelations(rowsContext.makeEmptyTuple(), statistics)) {
            statistics.setTreatErrorAsWarnings(false);
            return null;
        }
        SQLQueryRowsDataContext referencedContext = referencedTable.getRowsDataContext();
        statistics.setTreatErrorAsWarnings(false);
        DBSEntity realTable = referencedTable.getTable();
        SQLQueryRowsDataContext resultContext;

        SQLQuerySymbolOrigin referencedColumnNameOrigin = new SQLQuerySymbolOrigin.ColumnNameFromRowsData(referencedContext);
        if (columnsPlace != null) {
            columnsPlace.setSymbolsOrigin(referencedColumnNameOrigin);
        }
        if (referencedColumns != null && !referencedColumns.isEmpty()) {
            List<SQLQueryResultColumn> resultColumns = new ArrayList<>(referencedColumns.size());
            if (realTable != null) {
                for (SQLQuerySymbolEntry columnRef : referencedColumns) {
                    SQLQueryResultColumn rc = referencedContext.resolveColumn(statistics.getMonitor(), columnRef.getName());
                    if (rc != null) {
                        if (columnRef.isNotClassified()) {
                            SQLQuerySemanticUtils.propagateColumnDefinition(columnRef, rc, statistics, referencedColumnNameOrigin);
                        }
                        resultColumns.add(rc.withNewIndex(resultColumns.size()));
                    } else {
                        statistics.appendWarning(columnRef, "Failed to resolve column " + columnRef.getName());
                        columnRef.getSymbol().setSymbolClass(SQLQuerySymbolClass.COLUMN);
                        columnRef.setOrigin(referencedColumnNameOrigin);

                        resultColumns.add(new SQLQueryResultColumn(
                            resultColumns.size(), columnRef.getSymbol(),
                            referencedTable, realTable,
                            null, SQLQueryExprType.UNKNOWN
                        ));
                    }
                }
            } else {
                // table reference resolution failed, so cannot resolve its columns as well
                statistics.appendWarning(
                    referencedTable.getName().syntaxNode,
                    "Failed to validate " + (referencedColumns.size() > 1 ? "compound " : "") +
                    "foreign key columns of table " + referencedTable.getName().getNameString()
                );
                for (SQLQuerySymbolEntry columnRef : referencedColumns) {
                    if (columnRef.isNotClassified()) {
                        columnRef.getSymbol().setSymbolClass(SQLQuerySymbolClass.COLUMN);
                    }
                    resultColumns.add(new SQLQueryResultColumn(
                        resultColumns.size(), columnRef.getSymbol(),
                        referencedTable, referencedTable.getTable(),
                        null, SQLQueryExprType.UNKNOWN
                    ));
                }
            }
            resultContext = referencedContext.getRowsSources().makeTuple(null, resultColumns, Collections.emptyList());
        } else {
            if (realTable != null) {
                try {
                    Optional<? extends DBSEntityConstraint> pk = Optional.ofNullable(realTable.getConstraints(statistics.getMonitor()))
                        .orElse(Collections.emptyList()).stream()
                        .filter(c -> c.getConstraintType().equals(DBSEntityConstraintType.PRIMARY_KEY))
                        .findFirst();
                    if (pk.isPresent() && pk.get() instanceof DBSEntityReferrer referrer) {
                        List<DBSEntityAttribute> pkAttrs = Optional.ofNullable(referrer.getAttributeReferences(statistics.getMonitor()))
                            .orElse(Collections.emptyList()).stream()
                            .map(DBSEntityAttributeRef::getAttribute).collect(Collectors.toList());
                        if (pkAttrs.isEmpty()) {
                            statistics.appendWarning(
                                referencedTable.getName().syntaxNode,
                                "Failed to obtain primary key attribute of the referenced table " + referencedTable.getName().getNameString()
                            );
                            resultContext = null;
                        } else {
                            resultContext = referencedContext.getRowsSources().makeTuple(null, SQLQuerySemanticUtils.prepareResultColumnsList(
                                referencedTable.getName().syntaxNode, referencedTable, realTable, referencedContext.getConnection().dialect, statistics, pkAttrs
                            ));
                        }
                    } else {
                        statistics.appendWarning(
                            referencedTable.getName().syntaxNode,
                            "Failed to obtain primary key of the referenced table " + referencedTable.getName().getNameString()
                        );
                        resultContext = null;
                    }
                } catch (DBException e) {
                    statistics.appendError(
                        referencedTable.getName().syntaxNode,
                        "Failed to resolve primary key of the referenced table " + referencedTable.getName().getNameString(),
                        e
                    );
                    resultContext = null;
                }
            } else {
                // no explicit foreign key columns, and table is not resolved, so no way to validate the reference
                resultContext = null;
            }
        }

        return resultContext;
    }


}
