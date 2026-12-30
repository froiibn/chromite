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

import org.jkiss.code.NotNull;
import org.jkiss.code.Nullable;
import com.seizia.chromite.model.sql.semantics.*;
import com.seizia.chromite.model.sql.semantics.context.SQLQueryResultColumn;
import com.seizia.chromite.model.sql.semantics.context.SQLQueryRowsDataContext;
import com.seizia.chromite.model.sql.semantics.context.SQLQueryRowsSourceContext;
import com.seizia.chromite.model.sql.semantics.model.SQLQueryNodeModel;
import com.seizia.chromite.model.sql.semantics.model.SQLQueryNodeModelVisitor;
import com.seizia.chromite.model.stm.STMTreeNode;

/**
 * Describes one action of ALTER TABLE
 * <p>
 * 설계: 열의 이름은 둘로 나뉜다. 있는 열을 가리키는 이름에는 테이블의 열이라는 출처를 두고, {@code ADD COLUMN}의 새 이름에는 두지 않는다.
 * <p>
 * 변경 이력:
 * - 2026-12-30 Chromite: DROP COLUMN 바로 뒤에서도 테이블의 열을 제안하도록 그 자리의 범위를 둠
 *   (작업 1348, docs/chromite/swing-sql-completion.md "DROP COLUMN과 괄호로 묶은 SET의 값")
 * - 2026-12-30 Chromite: 새 열의 이름에서 출처를 뺌 (작업 1339, docs/chromite/swing-sql-completion.md "열 이름의 첫 글자를 친 뒤")
 */
public class SQLQueryTableAlterActionSpec extends SQLQueryNodeModel {
    @NotNull
    private final SQLQueryTableAlterActionKind actionKind;
    @Nullable
    private final SQLQueryColumnSpec columnSpec;
    @Nullable
    private final SQLQuerySymbolEntry columnName;
    @Nullable
    private final SQLQueryTableConstraintSpec tableConstraintSpec;
    @Nullable
    private final SQLQueryComplexName tableConstraintName;
    @Nullable
    private final SQLQueryLexicalScope columnNameScope;

    protected SQLQueryTableAlterActionSpec(
        @NotNull STMTreeNode syntaxNode,
        @NotNull SQLQueryTableAlterActionKind actionKind,
        @Nullable SQLQueryColumnSpec columnSpec,
        @Nullable SQLQuerySymbolEntry columnName,
        @Nullable SQLQueryTableConstraintSpec tableConstraintSpec,
        @Nullable SQLQueryComplexName tableConstraintName,
        @Nullable SQLQueryLexicalScope columnNameScope
    ) {
        super(syntaxNode.getRealInterval(), syntaxNode, columnSpec, tableConstraintSpec);
        this.actionKind = actionKind;
        this.columnSpec = columnSpec;
        this.columnName = columnName;
        this.tableConstraintSpec = tableConstraintSpec;
        this.tableConstraintName = tableConstraintName;
        this.columnNameScope = columnNameScope;
        if (columnNameScope != null) {
            this.registerLexicalScope(columnNameScope);
        }
    }

    @NotNull
    public SQLQueryTableAlterActionKind getActionKind() {
        return this.actionKind;
    }

    @Nullable
    public SQLQueryColumnSpec getColumnSpec() {
        return this.columnSpec;
    }

    @Nullable
    public SQLQueryTableConstraintSpec getTableConstraintSpec() {
        return this.tableConstraintSpec;
    }

    /**
     * Propagate semantics context and establish relations through the query model
     */
    public boolean tryResolveRelations(
        @NotNull SQLQueryRowsSourceContext dataContext,
        @Nullable SQLQueryRowsDataContext tableContext,
        @NotNull SQLQueryRecognitionContext statistics
    ) {
        SQLQuerySymbolOrigin columnRefOrigin = tableContext == null ? null : new SQLQuerySymbolOrigin.ColumnNameFromRowsData(tableContext);

        if (this.columnNameScope != null && columnRefOrigin != null) {
            this.columnNameScope.setSymbolsOrigin(columnRefOrigin);
        }

        if (this.columnSpec != null) {
            // The name of a new column: it gets no origin, so that completion does not propose the columns that are there already
            SQLQuerySymbolEntry columnRef = columnSpec.getColumnName();
            if (columnRef != null) {
                SQLQuerySymbol columnName = columnRef.getSymbol();
                if (columnRef.isNotClassified()) {
                    if (tableContext != null) {
                        SQLQueryResultColumn rc = tableContext.resolveColumn(statistics.getMonitor(), columnName.getName());
                        SQLQuerySemanticUtils.propagateColumnDefinition(columnRef, rc, statistics, null);
                    } else {
                        columnName.setDefinition(columnRef);
                        columnName.setSymbolClass(SQLQuerySymbolClass.COLUMN);
                    }
                }

                if (!this.columnSpec.tryResolveRelations(dataContext, tableContext, statistics)) {
                    return false;
                }
            }
        }

        if (this.columnName != null && this.columnName.isNotClassified()) {
            if (tableContext != null) {
                SQLQueryResultColumn rc = tableContext.resolveColumn(statistics.getMonitor(), this.columnName.getName());
                if (rc != null) {
                    SQLQuerySemanticUtils.propagateColumnDefinition(this.columnName, rc, statistics, columnRefOrigin);
                } else {
                    this.columnName.getSymbol().setSymbolClass(SQLQuerySymbolClass.COLUMN);
                    this.columnName.setOrigin(columnRefOrigin);
                    statistics.appendWarning(this.columnName, "Column " + this.columnName.getName() + " not found");
                }
            } else {
                // a message that the table doesn't exist will appear, so no need additional warning here, I assume
                this.columnName.getSymbol().setSymbolClass(SQLQuerySymbolClass.COLUMN);
            }
        }

        if (this.tableConstraintSpec != null) {
            if (!this.tableConstraintSpec.tryResolveRelations(dataContext, tableContext, statistics)) {
                return false;
            }
        }

        if (this.tableConstraintName != null) {
            // TODO validate if constraint is missing and produce a warning
        }

        return true;
    }

    @Override
    protected <R, T> R applyImpl(@NotNull SQLQueryNodeModelVisitor<T, R> visitor, T arg) {
        return visitor.visitAlterTableAction(this, arg);
    }
}
