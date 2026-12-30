/*
 * DBeaver - Universal Database Manager
 * Copyright (C) 2010-2024 DBeaver Corp and others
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
package com.seizia.chromite.ext.hive.model.edit;

import org.jkiss.code.NotNull;
import org.jkiss.dbeaver.DBException;
import com.seizia.chromite.Log;
import com.seizia.chromite.ext.generic.edit.GenericTableColumnManager;
import com.seizia.chromite.ext.generic.model.GenericTableBase;
import com.seizia.chromite.ext.generic.model.GenericTableColumn;
import com.seizia.chromite.ext.hive.model.HiveTable;
import com.seizia.chromite.ext.hive.model.HiveTableColumn;
import com.seizia.chromite.model.DBPEvaluationContext;
import com.seizia.chromite.model.DBUtils;
import com.seizia.chromite.model.edit.DBEPersistAction;
import com.seizia.chromite.model.exec.DBCExecutionContext;
import com.seizia.chromite.model.impl.edit.DBECommandAbstract;
import com.seizia.chromite.model.impl.edit.SQLDatabasePersistAction;
import com.seizia.chromite.model.runtime.DBRProgressMonitor;
import com.seizia.chromite.model.sql.SQLUtils;

import java.util.List;
import java.util.Map;
import java.util.StringJoiner;

/**
 * 변경 이력:
 * - 2026-12-30 Chromite: 열을 지울 때 남는 열의 설명을 이스케이프하고, 지우는 열을 이름으로 찾음: 목록을 그 사이에 다시 읽었으면 지울 열이 문장에 남았다
 *   (작업 1358, docs/chromite/model-fixes.md "Hive 열 지우기")
 */
public class HiveTableColumnManager extends GenericTableColumnManager {

    private static final Log log = Log.getLog(HiveTableColumnManager.class);

    @Override
    public boolean canCreateObject(@NotNull Object container) {
        return true;
    }

    @Override
    public boolean canDeleteObject(@NotNull GenericTableColumn object) {
        return true;
    }

    @Override
    protected void addObjectCreateActions(@NotNull DBRProgressMonitor monitor, @NotNull DBCExecutionContext executionContext, @NotNull List<DBEPersistAction> actions, @NotNull ObjectCreateCommand command, @NotNull Map<String, Object> options) {
        HiveTable table = (HiveTable) command.getObject().getParentObject();
        actions.add(
                new SQLDatabasePersistAction(
                        "Add table column",
                        "ALTER TABLE " + DBUtils.getObjectFullName(table, DBPEvaluationContext.DDL) + " ADD COLUMNS ("  +
                                getNestedDeclaration(monitor, table, command, options) + ")") );
    }

    @Override
    public StringBuilder getNestedDeclaration(@NotNull DBRProgressMonitor monitor, @NotNull GenericTableBase owner, @NotNull DBECommandAbstract<GenericTableColumn> command, @NotNull Map<String, Object> options) {
        StringBuilder decl = super.getNestedDeclaration(monitor, owner, command, options);
        return decl;
    }

    @Override
    protected void addObjectDeleteActions(@NotNull DBRProgressMonitor monitor, @NotNull DBCExecutionContext executionContext, @NotNull List<DBEPersistAction> actions, @NotNull ObjectDeleteCommand command, @NotNull Map<String, Object> options) throws DBException {
        HiveTableColumn hiveTableColumn = (HiveTableColumn) command.getObject();
        HiveTable table = (HiveTable) hiveTableColumn.getParentObject();
        try {
            List<? extends GenericTableColumn> attributes = table.getAttributes(monitor);
            //It may not be the best option. Some of the column data may still be lost. It might be worth using a temporary table
            StringJoiner columns = new StringJoiner(", ");
            if (attributes != null) {
                for (GenericTableColumn column : attributes) {
                    // By name: the columns may have been read again since this one was dropped. Hive ignores the case of names
                    if (!column.getName().equalsIgnoreCase(hiveTableColumn.getName())) {
                        StringBuilder ddl = new StringBuilder();
                        ddl.append(DBUtils.getQuotedIdentifier(column)).append(" ").append(column.getTypeName());
                        String typeModifiers = SQLUtils.getColumnTypeModifiers(table.getDataSource(), column, column.getTypeName(), column.getDataKind());
                        if (typeModifiers != null) {
                            ddl.append(typeModifiers);
                        }
                        String description = column.getDescription();
                        if (description != null) {
                            ddl.append(" COMMENT ").append(SQLUtils.quoteString(table.getDataSource(), description));
                        }
                        columns.add(ddl);
                    }
                }
            }
            actions.add(new SQLDatabasePersistAction(
                "Drop table column",
                "ALTER TABLE " + DBUtils.getObjectFullName(table, DBPEvaluationContext.DDL) + " REPLACE COLUMNS (" + columns + ")"));
        } catch (DBException e) {
            log.debug("Columns not found in table: " + table.getName(), e);
        }
    }

}
