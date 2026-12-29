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
import org.jkiss.dbeaver.DBException;
import com.seizia.chromite.ext.mssql.SQLServerConstants;
import com.seizia.chromite.ext.mssql.SQLServerUtils;
import com.seizia.chromite.ext.mssql.model.SQLServerDatabase;
import com.seizia.chromite.ext.mssql.model.SQLServerObjectClass;
import com.seizia.chromite.ext.mssql.model.SQLServerProcedure;
import com.seizia.chromite.ext.mssql.model.SQLServerSchema;
import com.seizia.chromite.model.DBConstants;
import com.seizia.chromite.model.DBPDataSource;
import com.seizia.chromite.model.DBPEvaluationContext;
import com.seizia.chromite.model.DBUtils;
import com.seizia.chromite.model.edit.DBECommandContext;
import com.seizia.chromite.model.edit.DBEObjectRenamer;
import com.seizia.chromite.model.edit.DBEPersistAction;
import com.seizia.chromite.model.exec.DBCExecutionContext;
import com.seizia.chromite.model.impl.edit.SQLDatabasePersistAction;
import com.seizia.chromite.model.runtime.DBRProgressMonitor;
import com.seizia.chromite.model.sql.SQLUtils;
import com.seizia.chromite.model.struct.cache.DBSObjectCache;
import com.seizia.chromite.model.struct.rdb.DBSProcedureType;
import org.jkiss.utils.CommonUtils;

import java.util.List;
import java.util.Map;

/**
 * SQLServerProcedureManager
 *
 * 변경 이력:
 * - 2026-11-09 Chromite: {@code sp_rename}의 옛 이름(스키마까지 붙인 이름)을 문자열로 따옴표 처리. 전에는 {@code N'…'} 안에 그대로 넣어
 *   이름에 {@code '}가 있으면 문장이 깨졌다 (docs/chromite/swing-table-designer.md "sp_rename의 옛 이름")
 * - 2026-11-29 Chromite: 만들기·고치기가 명령 옵션 {@link com.seizia.chromite.model.DBPScriptObject#OPTION_SKIP_DEFAULTS_RESTORE}을 따라
 *   끝의 {@code USE <기본 DB>}를 뺄 수 있음
 *   (docs/chromite/swing-sql-editor-session-ui.md "주 세션을 옮기던 명령: 개체의 DB/스키마에서 여는 창")
 * - 2026-12-02 Chromite: 지우기도 같은 옵션을 따름. Schema Compare 글에서 지우기 뒤의 {@code USE <기본 DB>}가 창의 세션을 옮겨
 *   다음 만들기가 기본 DB에서 돌았다 (docs/chromite/schema-compare.md "SQL Server: 지우기 뒤의 USE")
 * - 2026-12-28 Chromite: sp_rename의 새 이름을 대괄호로 싸서 치면 벗겨서 넘김. 대괄호까지 이름이 되어 모델의 이름과 달랐다 (작업 869,
 *   docs/chromite/model-fixes.md "따옴표로 싸인 것처럼 보이는 이름")
 * - 2026-12-29 Chromite: 이름을 바꿀 때 옛 이름을 서버의 이름으로 쌈. 따옴표로 싸인 것처럼 보이는 이름은 다른 객체를 가리켰다 (작업 869 PR 2,
 *   docs/chromite/model-fixes.md "따옴표로 싸인 것처럼 보이는 이름")
 */
public class SQLServerProcedureManager extends SQLServerObjectManager<SQLServerProcedure, SQLServerSchema>
    implements DBEObjectRenamer<SQLServerProcedure> {

    @Nullable
    @Override
    public DBSObjectCache<SQLServerSchema, SQLServerProcedure> getObjectsCache(SQLServerProcedure object) {
        return object.getContainer().getProcedureCache();
    }

    @Override
    public long getMakerOptions(@NotNull DBPDataSource dataSource) {
        return FEATURE_EDITOR_ON_CREATE;
    }

    @Override
    protected void validateObjectProperties(
        @NotNull DBRProgressMonitor monitor,
        @NotNull ObjectChangeCommand command,
        @NotNull Map<String, Object> options
    ) throws DBException {
        if (CommonUtils.isEmpty(command.getObject().getName())) {
            throw new DBException("Procedure name cannot be empty");
        }
        if (!command.getObject().isPersisted() && CommonUtils.isEmpty(command.getObject().getBody())) {
            throw new DBException("Procedure body cannot be empty");
        }
    }

    @Override
    protected SQLServerProcedure createDatabaseObject(
        @NotNull DBRProgressMonitor monitor,
        @NotNull DBECommandContext context,
        @NotNull Object container,
        @Nullable Object copyFrom,
        @NotNull Map<String, Object> options
    ) {
        return new SQLServerProcedure((SQLServerSchema) container);
    }

    @Override
    protected void addObjectCreateActions(@NotNull DBRProgressMonitor monitor, @NotNull DBCExecutionContext executionContext, @NotNull List<DBEPersistAction> actions, @NotNull ObjectCreateCommand command, @NotNull Map<String, Object> options) throws DBException {
        createOrReplaceProcedureQuery(executionContext, actions, command.getObject(), true, options);
    }

    @Override
    protected void addObjectModifyActions(@NotNull DBRProgressMonitor monitor, @NotNull DBCExecutionContext executionContext, @NotNull List<DBEPersistAction> actionList, @NotNull ObjectChangeCommand command, @NotNull Map<String, Object> options) throws DBException {
        if (command.getProperties().size() > 1 || !command.hasProperty(DBConstants.PROP_ID_DESCRIPTION)) {
            createOrReplaceProcedureQuery(executionContext, actionList, command.getObject(), false, options);
        }
    }

    @Override
    protected void addObjectDeleteActions(@NotNull DBRProgressMonitor monitor, @NotNull DBCExecutionContext executionContext, @NotNull List<DBEPersistAction> actions, @NotNull ObjectDeleteCommand command, @NotNull Map<String, Object> options) {
        addDatabaseSwitchAction1(executionContext, actions, command.getObject().getContainer().getDatabase());

        actions.add(
            new SQLDatabasePersistAction("Drop procedure", "DROP " + command.getObject().getProcedureType() + " " + command.getObject().getFullyQualifiedName(DBPEvaluationContext.DDL)) //$NON-NLS-2$
        );

        addDatabaseSwitchAction2(executionContext, actions, command.getObject().getContainer().getDatabase(), options);
    }

    private void createOrReplaceProcedureQuery(
        @NotNull DBCExecutionContext executionContext,
        @NotNull List<DBEPersistAction> actions,
        @NotNull SQLServerProcedure procedure,
        boolean create,
        @NotNull Map<String, Object> options
    ) throws DBException {
        addDatabaseSwitchAction1(executionContext, actions, procedure.getContainer().getDatabase());

        if (create) {
            actions.add(new SQLDatabasePersistAction("Create procedure", procedure.getBody()));
        } else {
            actions.add(new SQLDatabasePersistAction(
                "Alter procedure",
                SQLServerUtils.changeCreateToAlterDDL(procedure.getDataSource(), procedure.getBody())
            ));
        }

        addDatabaseSwitchAction2(executionContext, actions, procedure.getContainer().getDatabase(), options);
    }

    @Override
    protected void addObjectRenameActions(
        @NotNull DBRProgressMonitor monitor,
        @NotNull DBCExecutionContext executionContext,
        @NotNull List<DBEPersistAction> actions,
        @NotNull ObjectRenameCommand command,
        @NotNull Map<String, Object> options
    ) {
        final SQLServerProcedure procedure = command.getObject();
        if (procedure.getDatabase() == null) {
            return;
        }
        actions.add(
            new SQLDatabasePersistAction(
                "Rename procedure",
                "EXEC " + SQLServerUtils.getSystemTableName(procedure.getDatabase(), "sp_rename") + " " +
                    SQLUtils.quoteString(procedure.getDataSource(), procedure.getContainer().getFullyQualifiedName(DBPEvaluationContext.DML) + "." +
                        procedure.getDataSource().getSQLDialect().getQuotedObjectName(command.getOldName())) +
                    ", " + SQLUtils.quoteString(
                        procedure.getDataSource(), DBUtils.getUnQuotedIdentifier(procedure.getDataSource(), command.getNewName()))));
    }

    @Override
    protected void addObjectExtraActions(@NotNull DBRProgressMonitor monitor, @NotNull DBCExecutionContext executionContext, @NotNull List<DBEPersistAction> actions, @NotNull NestedObjectCommand<SQLServerProcedure, PropertyHandler> command, @NotNull Map<String, Object> options) throws DBException {
        final SQLServerProcedure procedure = command.getObject();
        if (command.hasProperty(DBConstants.PROP_ID_DESCRIPTION)) {
            final String description = CommonUtils.toString(command.getProperty(DBConstants.PROP_ID_DESCRIPTION), null);
            SQLServerDatabase database = procedure.getContainer().getDatabase();
            if (procedure.getDatabase() == null) {
                return;
            }
            String procedureType;
            if (procedure.getProcedureType().equals(DBSProcedureType.FUNCTION)) {
                procedureType = "function";
            } else {
                procedureType = "procedure";
            }
            boolean commentSet = SQLServerUtils.isCommentSet(
                monitor,
                database,
                SQLServerObjectClass.OBJECT_OR_COLUMN,
                procedure.getObjectId(),
                0);
            if (CommonUtils.isEmpty(description) && !commentSet) {
                return;
            }
            actions.add(
                new SQLDatabasePersistAction(
                    "Set procedure comment",
                    "EXEC " + SQLServerUtils.getSystemTableName(
                        database,
                        SQLServerUtils.getCommentProcedureName(description, commentSet)) +
                        " '" + SQLServerConstants.PROP_MS_DESCRIPTION + "'" +
                        SQLServerUtils.getCommentValueArgument(procedure.getDataSource(), description) + "," +
                        " 'schema', " + SQLUtils.quoteString(procedure, procedure.getContainer().getName()) + "," +
                        "'" + procedureType + "' ," + SQLUtils.quoteString(procedure, procedure.getName())));
        }
    }

    @Override
    public void renameObject(
        @NotNull DBECommandContext commandContext,
        @NotNull SQLServerProcedure object,
        @NotNull Map<String, Object> options,
        @NotNull String newName
    ) throws DBException {
        processObjectRename(commandContext, object, options, newName);
    }
}

