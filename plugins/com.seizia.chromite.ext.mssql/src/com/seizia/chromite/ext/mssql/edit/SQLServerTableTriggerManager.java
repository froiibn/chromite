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

package com.seizia.chromite.ext.mssql.edit;

import org.jkiss.code.NotNull;
import org.jkiss.code.Nullable;
import com.seizia.chromite.ext.mssql.SQLServerUtils;
import com.seizia.chromite.ext.mssql.model.SQLServerExecutionContext;
import com.seizia.chromite.ext.mssql.model.SQLServerTableBase;
import com.seizia.chromite.ext.mssql.model.SQLServerTableTrigger;
import com.seizia.chromite.model.DBPEvaluationContext;
import com.seizia.chromite.model.DBPScriptObject;
import com.seizia.chromite.model.DBUtils;
import com.seizia.chromite.model.edit.DBECommandContext;
import com.seizia.chromite.model.edit.DBEPersistAction;
import com.seizia.chromite.model.exec.DBCExecutionContext;
import com.seizia.chromite.model.impl.edit.SQLDatabasePersistAction;
import com.seizia.chromite.model.impl.sql.edit.struct.SQLTriggerManager;
import com.seizia.chromite.model.runtime.DBRProgressMonitor;
import com.seizia.chromite.model.struct.DBSObject;
import com.seizia.chromite.model.struct.cache.DBSObjectCache;
import org.jkiss.utils.CommonUtils;

import java.util.List;
import java.util.Map;

/**
 * SQLServerTableTriggerManager
 *
 * 변경 이력:
 * - 2026-11-29 Chromite: 명령 옵션 {@link DBPScriptObject#OPTION_SKIP_DEFAULTS_RESTORE}이면 끝의 {@code USE <기본 DB>}를 넣지 않음
 *   (docs/chromite/swing-sql-editor-session-ui.md "주 세션을 옮기던 명령: 개체의 DB/스키마에서 여는 창")
 * - 2026-12-02 Chromite: 지우기도 같은 옵션을 따름. Schema Compare 글에서 지우기 뒤의 {@code USE <기본 DB>}가 창의 세션을 옮겨
 *   다음 {@code CREATE TRIGGER}가 기본 DB에서 돌았다 (docs/chromite/schema-compare.md "SQL Server: 지우기 뒤의 USE")
 * - 2026-12-27 Chromite: {@code USE} 쌍을 준비 문장과 마무리 문장으로. 가운데 문장이 실패하거나 취소돼도 함께 쓰는 세션이 기본 DB로 돌아옴
 *   (작업 842, docs/chromite/swing-table-designer.md "세션을 되돌리는 문장")
 */
public class SQLServerTableTriggerManager extends SQLTriggerManager<SQLServerTableTrigger, SQLServerTableBase> {
    @Nullable
    @Override
    public DBSObjectCache<? extends DBSObject, SQLServerTableTrigger> getObjectsCache(SQLServerTableTrigger object)
    {
        return object.getSchema().getTriggerCache();
    }

    @Override
    protected SQLServerTableTrigger createDatabaseObject(
        @NotNull DBRProgressMonitor monitor,
        @NotNull DBECommandContext context,
        @NotNull Object container,
        @Nullable Object copyFrom,
        @NotNull Map<String, Object> options
    ) {
        SQLServerTableBase table = (SQLServerTableBase) container;
        String newTriggerName = "NewTrigger";
        SQLServerTableTrigger newTrigger = new SQLServerTableTrigger(table, newTriggerName);
        newTrigger.setBody(
            "CREATE OR ALTER TRIGGER " + newTriggerName + " ON " + table.getFullyQualifiedName(DBPEvaluationContext.DDL) + "\n" +
            "AFTER INSERT\n" +
            "AS\n" +
            ";\n"
        );
        return newTrigger;
    }

    protected void createOrReplaceTriggerQuery(@NotNull DBRProgressMonitor monitor, @NotNull DBCExecutionContext executionContext, @NotNull List<DBEPersistAction> actions, @NotNull SQLServerTableTrigger trigger, boolean create) {
        createOrReplaceTriggerQuery(monitor, executionContext, actions, trigger, create, DBPScriptObject.EMPTY_OPTIONS);
    }

    @Override
    protected void createOrReplaceTriggerQuery(
        @NotNull DBRProgressMonitor monitor,
        @NotNull DBCExecutionContext executionContext,
        @NotNull List<DBEPersistAction> actions,
        @NotNull SQLServerTableTrigger trigger,
        boolean create,
        @NotNull Map<String, Object> options
    ) {
        DBSObject defaultDatabase = ((SQLServerExecutionContext)executionContext).getDefaultCatalog();
        SQLServerTableBase table = trigger.getTable();
        if (defaultDatabase != table.getDatabase()) {
            actions.add(new SQLDatabasePersistAction("Set current database", "USE " + //$NON-NLS-2$
                DBUtils.getQuotedIdentifier(table.getDatabase()), DBEPersistAction.ActionType.INITIALIZER));
        }

        if (create) {
            actions.add(new SQLDatabasePersistAction("Create trigger", trigger.getBody(), true)); //$NON-NLS-2$
        } else {
            actions.add(new SQLDatabasePersistAction("Alter trigger",
                SQLServerUtils.changeCreateToAlterDDL(trigger.getDataSource(), trigger.getBody()), true)); //$NON-NLS-2$
        }

        if (defaultDatabase != table.getDatabase() && !CommonUtils.getOption(options, DBPScriptObject.OPTION_SKIP_DEFAULTS_RESTORE)) {
            String defaultCatalogName = getDefaultCatalogName((SQLServerExecutionContext) executionContext, defaultDatabase, table);
            actions.add(new SQLDatabasePersistAction("Set current database ", //$NON-NLS-1$
                "USE " + defaultCatalogName, DBEPersistAction.ActionType.FINALIZER)); //$NON-NLS-1$
        }
    }

    @Override
    protected void addObjectDeleteActions(@NotNull DBRProgressMonitor monitor, @NotNull DBCExecutionContext executionContext, @NotNull List<DBEPersistAction> actions, @NotNull ObjectDeleteCommand command, @NotNull Map<String, Object> options) {
        SQLServerTableTrigger trigger = command.getObject();
        DBSObject defaultDatabase = ((SQLServerExecutionContext)executionContext).getDefaultCatalog();
        SQLServerTableBase table = trigger.getTable();
        if (defaultDatabase != table.getDatabase()) {
            actions.add(new SQLDatabasePersistAction("Set current database", "USE " + //$NON-NLS-2$
                DBUtils.getQuotedIdentifier(table.getDatabase()), DBEPersistAction.ActionType.INITIALIZER));
        }

        super.addObjectDeleteActions(monitor, executionContext, actions, command, options);

        if (defaultDatabase != table.getDatabase() && !CommonUtils.getOption(options, DBPScriptObject.OPTION_SKIP_DEFAULTS_RESTORE)) {
            String defaultCatalogName = getDefaultCatalogName((SQLServerExecutionContext) executionContext, defaultDatabase, table);
            actions.add(new SQLDatabasePersistAction("Set current database ",
                "USE " + defaultCatalogName, DBEPersistAction.ActionType.FINALIZER)); //$NON-NLS-1$
        }
    }

    @NotNull
    private static String getDefaultCatalogName(
        @NotNull SQLServerExecutionContext executionContext,
        @Nullable DBSObject defaultDatabase,
        @NotNull SQLServerTableBase table
    ) {
        String defaultCatalogName;
        if (defaultDatabase != null) {
            defaultCatalogName = DBUtils.getQuotedIdentifier(defaultDatabase);
        } else {
            defaultCatalogName = DBUtils.getQuotedIdentifier(
                table.getDataSource(),
                executionContext.getActiveDatabaseName());
        }
        return defaultCatalogName;
    }
}
