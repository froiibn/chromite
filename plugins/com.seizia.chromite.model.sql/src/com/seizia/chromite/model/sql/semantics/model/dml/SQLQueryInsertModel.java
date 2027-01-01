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
import com.seizia.chromite.model.sql.SQLDialectFeatures;
import com.seizia.chromite.model.sql.semantics.*;
import com.seizia.chromite.model.sql.semantics.context.SQLQueryExprType;
import com.seizia.chromite.model.sql.semantics.context.SQLQueryLocalVariableInfo;
import com.seizia.chromite.model.sql.semantics.context.SQLQueryResultColumn;
import com.seizia.chromite.model.sql.semantics.context.SQLQueryRowsDataContext;
import com.seizia.chromite.model.sql.semantics.context.SQLQueryRowsSourceContext;
import com.seizia.chromite.model.sql.semantics.model.SQLQueryModelContent;
import com.seizia.chromite.model.sql.semantics.model.SQLQueryNodeModelVisitor;
import com.seizia.chromite.model.sql.semantics.model.select.SQLQueryRowsCteModel;
import com.seizia.chromite.model.sql.semantics.model.select.SQLQueryRowsSourceModel;
import com.seizia.chromite.model.sql.semantics.model.select.SQLQueryRowsTableDataModel;
import com.seizia.chromite.model.stm.STMKnownRuleNames;
import com.seizia.chromite.model.stm.STMTreeNode;

import java.util.Collections;
import java.util.List;
import java.util.Objects;
import java.util.stream.Stream;

/**
 * Describes INSERT statement
 * <p>
 * 변경 이력:
 * - 2026-12-30 Chromite: 테이블과 넣을 행의 별칭을 읽음 (작업 1363, docs/chromite/swing-sql-completion.md "INSERT의 별칭")
 * - 2026-12-30 Chromite: 괄호로 묶은 쿼리와 RETURNING을 읽음
 *   (작업 1364, docs/chromite/swing-sql-completion.md "RETURNING과 괄호로 묶은 INSERT의 쿼리")
 * - 2026-12-30 Chromite: ON CONFLICT와 ON DUPLICATE KEY UPDATE를 읽음
 *   (작업 1348, docs/chromite/swing-sql-completion.md "이미 있는 행을 만난 INSERT")
 * - 2026-12-30 Chromite: 열 목록 없이 쓴 쿼리와 WITH가 앞에 온 쿼리를 읽음
 *   (작업 1348, docs/chromite/swing-sql-completion.md "열 목록 없는 INSERT와 그 뒤의 WITH")
 * - 2026-12-30 Chromite: 넣을 행의 쿼리를 하위 노드로 등록함
 *   (작업 1347, docs/chromite/swing-sql-completion.md "INSERT, UPDATE, DELETE 안의 쿼리")
 * - 2026-12-29 Chromite: INTO 없이 쓴 테이블을 읽음 (작업 1250, docs/chromite/swing-sql-completion.md "세미콜론 없이 이어진 문장")
 */
public class SQLQueryInsertModel extends SQLQueryDMLStatementModel {
    @Nullable
    private final List<SQLQuerySymbolEntry> columnNames;
    @Nullable
    private final SQLQueryRowsSourceModel valuesRows;
    @Nullable
    private final SQLQueryLexicalScope columnsScope;
    @Nullable
    private final SQLQueryInsertConflictModel conflict;
    @Nullable
    private final SQLQueryReturningModel returning;
    @NotNull
    private final List<SQLQuerySymbolEntry> rowNames; // the aliases of the table and of the new row
    @Nullable
    private SQLQueryRowsSourceContext namedRows;

    @NotNull
    public static SQLQueryModelContent recognize(@NotNull SQLQueryModelRecognizer recognizer, @NotNull STMTreeNode node) {
        STMTreeNode bareTableNode = node.findFirstChildOfName(STMKnownRuleNames.insertTable); // INSERT t (…)
        STMTreeNode tableNameNode = (bareTableNode != null ? bareTableNode : node).findFirstChildOfName(STMKnownRuleNames.tableName);
        SQLQueryRowsTableDataModel tableModel = tableNameNode == null ? null : recognizer.collectTableReference(tableNameNode, false);

        List<SQLQuerySymbolEntry> columnNames;
        SQLQueryRowsSourceModel valuesRows;
        SQLQueryLexicalScope insertColumnsScope;

        STMTreeNode insertColumnsAndSource = node.findFirstChildOfName(STMKnownRuleNames.insertColumnsAndSource);
        if (insertColumnsAndSource != null) {
            STMTreeNode insertColumnList = insertColumnsAndSource.findFirstChildOfName(STMKnownRuleNames.insertColumnList);
            columnNames = insertColumnList == null ? null : recognizer.collectColumnNameList(insertColumnList);

            STMTreeNode bareQueryNode = insertColumnsAndSource.findFirstChildOfName(STMKnownRuleNames.insertQuery); // no list of columns
            if (bareQueryNode == null) {
                bareQueryNode = insertColumnsAndSource.findFirstChildOfName(STMKnownRuleNames.insertBracketQuery);
            }
            STMTreeNode valuesNode = findQuery(bareQueryNode != null ? bareQueryNode : insertColumnsAndSource);
            valuesRows = valuesNode == null ? null : collectRows(recognizer, valuesNode);

            if (bareQueryNode != null) {
                insertColumnsScope = null;
            } else {
                int columnsScopeFrom = insertColumnsAndSource.getRealInterval().a;
                int columnsScopeTo = valuesNode == null ? insertColumnsAndSource.getRealInterval().b : valuesNode.getRealInterval().a;

                insertColumnsScope = new SQLQueryLexicalScope();
                insertColumnsScope.setInterval(Interval.of(columnsScopeFrom, columnsScopeTo));
            }
        } else {
            columnNames = Collections.emptyList();
            valuesRows = null; // use default table?
            insertColumnsScope = null;
        }

        STMTreeNode conflictNode = node.findFirstChildOfName(STMKnownRuleNames.insertConflict);
        SQLQueryInsertConflictModel conflict = conflictNode == null ? null : SQLQueryInsertConflictModel.recognize(recognizer, conflictNode);

        return new SQLQueryInsertModel(
            node, tableModel, columnNames, valuesRows, insertColumnsScope, conflict,
            SQLQueryReturningModel.recognize(recognizer, node), collectRowNames(recognizer, node)
        );
    }

    /**
     * An alias with names for its columns is left out: they are not those of the table.
     */
    @NotNull
    private static List<SQLQuerySymbolEntry> collectRowNames(@NotNull SQLQueryModelRecognizer recognizer, @NotNull STMTreeNode node) {
        return Stream.of(STMKnownRuleNames.insertAlias, STMKnownRuleNames.insertRowAlias)
            .map(node::findFirstChildOfName)
            .filter(alias -> alias != null && alias.findFirstChildOfName(STMKnownRuleNames.columnNameList) == null)
            .map(alias -> alias.findFirstChildOfName(STMKnownRuleNames.identifier))
            .filter(Objects::nonNull)
            .map(name -> recognizer.collectIdentifier(name, null))
            .filter(Objects::nonNull)
            .toList();
    }

    /**
     * @param node {@code insertColumnsAndSource} or {@code insertQuery}
     * @return null for DEFAULT VALUES and when nothing is written yet
     */
    @Nullable
    private static STMTreeNode findQuery(@NotNull STMTreeNode node) {
        STMTreeNode withQueryNode = node.findFirstChildOfName(STMKnownRuleNames.insertWithQuery);
        if (withQueryNode != null) {
            return withQueryNode;
        }
        return node.findFirstChildOfName(STMKnownRuleNames.simpleTable) != null
            ? node : node.findFirstChildOfName(STMKnownRuleNames.queryExpression);
    }

    @NotNull
    private static SQLQueryRowsSourceModel collectRows(@NotNull SQLQueryModelRecognizer recognizer, @NotNull STMTreeNode node) {
        STMTreeNode withNode = node.findFirstChildOfName(STMKnownRuleNames.withClause);
        if (withNode == null) {
            return recognizer.collectQueryExpression(node);
        }
        STMTreeNode queryNode = node.findFirstChildOfName(STMKnownRuleNames.queryExpression);
        return new SQLQueryRowsCteModel(
            node,
            recognizer.collectCteSubqueries(withNode),
            queryNode == null ? SQLQueryExpressionMapper.makeEmptyRowsModel(node) : recognizer.collectQueryExpression(queryNode)
        );
    }

    private SQLQueryInsertModel(
        @NotNull STMTreeNode syntaxNode,
        @Nullable SQLQueryRowsTableDataModel tableModel,
        @Nullable List<SQLQuerySymbolEntry> columnNames,
        @Nullable SQLQueryRowsSourceModel valuesRows,
        @Nullable SQLQueryLexicalScope columnsScope,
        @Nullable SQLQueryInsertConflictModel conflict,
        @Nullable SQLQueryReturningModel returning,
        @NotNull List<SQLQuerySymbolEntry> rowNames) {
        super(syntaxNode, tableModel);
        this.columnNames = columnNames;
        this.valuesRows = valuesRows;
        this.columnsScope = columnsScope;
        this.conflict = conflict;
        this.returning = returning;
        this.rowNames = rowNames;
        if (valuesRows != null) {
            this.registerSubnode(valuesRows);
        }
        if (conflict != null) {
            this.registerSubnode(conflict);
        }
        if (returning != null) {
            this.registerSubnode(returning);
        }
        if (columnsScope != null) {
            this.registerLexicalScope(columnsScope);
        }
    }

    @Nullable
    public List<SQLQuerySymbolEntry> getColumnNames() {
        return this.columnNames;
    }

    @Nullable
    public SQLQueryRowsSourceModel getValuesRows() {
        return this.valuesRows;
    }

    @Nullable
    public SQLQueryInsertConflictModel getConflict() {
        return this.conflict;
    }

    @Override
    protected void resolveRowsReferencesImpl(@NotNull SQLQueryRowsSourceContext context, @NotNull SQLQueryRecognitionContext statistics) {
        if (this.valuesRows != null) {
            this.valuesRows.resolveRowSources(context, statistics);
        }
        SQLQueryRowsSourceContext rows = this.bindRowNames(context);
        this.namedRows = rows;
        if (this.conflict != null && this.getTableModel() != null) {
            this.conflict.resolveRowSources(this.getTableModel(), rows, statistics);
        }
        if (this.returning != null) {
            this.returning.resolveRowSources(rows, statistics);
        }
    }

    @NotNull
    private SQLQueryRowsSourceContext bindRowNames(@NotNull SQLQueryRowsSourceContext context) {
        SQLQueryRowsSourceContext rows = context;
        if (this.getTableModel() != null) {
            for (SQLQuerySymbolEntry name : this.rowNames) {
                SQLQueryLocalVariableInfo row = new SQLQueryLocalVariableInfo(
                    name, SQLDialectFeatures.LocalVariableKind.ROW_REFERENCE, SQLQueryExprType.UNKNOWN, this.getTableModel(), false);
                if (name.isNotClassified()) {
                    name.setDefinition(row);
                }
                rows = rows.withLocalVariables(rows.getLocalVariables().withLocalVariable(row));
            }
        }
        return rows;
    }

    @Override
    public boolean tryResolveValueRelations(@NotNull SQLQueryRowsDataContext context, @NotNull SQLQueryRecognitionContext statistics) {
        if (this.getTableModel() != null) {
            if (!this.getTableModel().tryResolveValueRelations(context, statistics)) {
                return false;
            }
            SQLQueryRowsDataContext columnsContext = this.getTableModel().getRowsDataContext();
            var origin = new SQLQuerySymbolOrigin.ColumnNameFromRowsData(columnsContext);
            if (this.columnsScope != null) {
                this.columnsScope.setSymbolsOrigin(origin);
            }
            if (this.columnNames != null) {
                for (SQLQuerySymbolEntry columnName : this.columnNames) {
                    if (columnName.isNotClassified()) {
                        SQLQueryResultColumn column = columnsContext.resolveColumn(statistics.getMonitor(), columnName.getName());
                        if (column != null || !columnsContext.getRowsSources().hasUnresolvedSource()) {
                            SQLQuerySemanticUtils.propagateColumnDefinition(columnName, column, statistics, origin);
                        }
                    }
                }
            }

            if (this.valuesRows != null) {
                if (this.valuesRows.tryResolveValueRelations(context, statistics)) {
                    // TODO validate column tuples consistency
                } else {
                    return false;
                }
            }
            if (this.conflict != null && !this.conflict.tryResolveValueRelations(columnsContext, statistics)) {
                return false;
            }
            if (this.returning != null) {
                SQLQueryRowsDataContext returned = this.namedRows == null || this.rowNames.isEmpty() ? columnsContext
                    : this.namedRows.makeTuple(columnsContext.getColumnsList(), columnsContext.getPseudoColumnsList());
                if (!this.returning.tryResolveValueRelations(returned, statistics)) {
                    return false;
                }
            }
        }
        return true;
    }

    @Nullable
    @Override
    protected <R, T> R applyImpl(@NotNull SQLQueryNodeModelVisitor<T, R> visitor, @NotNull T arg) {
        return visitor.visitTableStatementInsert(this, arg);
    }
}
