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
package com.seizia.chromite.ext.oracle.edit;

import org.jkiss.code.NotNull;
import org.jkiss.code.Nullable;
import com.seizia.chromite.ext.oracle.model.OracleDataType;
import com.seizia.chromite.ext.oracle.model.OracleSchema;
import com.seizia.chromite.ext.oracle.model.OracleUtils;
import com.seizia.chromite.model.DBPDataSource;
import com.seizia.chromite.model.DBPEvaluationContext;
import com.seizia.chromite.model.edit.DBECommandContext;
import com.seizia.chromite.model.edit.DBEPersistAction;
import com.seizia.chromite.model.exec.DBCExecutionContext;
import com.seizia.chromite.model.impl.edit.SQLDatabasePersistAction;
import com.seizia.chromite.model.impl.sql.edit.SQLObjectEditor;
import com.seizia.chromite.model.runtime.DBRProgressMonitor;
import com.seizia.chromite.model.struct.DBSObject;
import com.seizia.chromite.model.struct.cache.DBSObjectCache;
import org.jkiss.utils.CommonUtils;

import java.util.List;
import java.util.Map;
import java.util.regex.Pattern;

/**
 * OracleDataTypeManager
 *
 * 변경 이력:
 * - 2026-12-05 Chromite: 형식 머리의 {@code CREATE OR REPLACE}를 {@link OracleUtils#insertCreateReplace}로 붙임(이미 있으면 그대로).
 *   읽은 선언({@code OracleDataType#getObjectDefinitionText})은 이미 {@code CREATE OR REPLACE TYPE …}이라 앞에 또 붙어
 *   {@code CREATE OR REPLACE CREATE OR REPLACE TYPE …}가 되었다. 새 형식의 선언({@code TYPE … AS OBJECT})에는 전처럼 붙는다
 *   (앱 변경 #256, docs/chromite/swing-source-editor.md "Oracle 형식 머리의 CREATE OR REPLACE")
 * - 2026-12-20 Chromite: 본문도 읽은 글이 이미 {@code CREATE}로 시작하면 그대로 씀. 읽은 본문이 {@code CREATE OR REPLACE TYPE BODY 스키마.이름}이
 *   되어 앞에 또 붙으면 {@code CREATE OR REPLACE CREATE OR REPLACE …}가 된다 (결함 546, docs/chromite/table-ddl-read-errors.md "Oracle 형식 본문")
 */
public class OracleDataTypeManager extends SQLObjectEditor<OracleDataType, OracleSchema> {

    private static final Pattern CREATE_PREFIX = Pattern.compile("\\s*CREATE\\s", Pattern.CASE_INSENSITIVE);

    @Nullable
    @Override
    public DBSObjectCache<? extends DBSObject, OracleDataType> getObjectsCache(@NotNull OracleDataType object) {
        return object.getSchema().getDataTypeCache();
    }

    @Override
    public boolean canCreateObject(@NotNull Object container) {
        return container instanceof OracleSchema;
    }

    @Override
    protected OracleDataType createDatabaseObject(
        @NotNull DBRProgressMonitor monitor,
        @NotNull DBECommandContext context,
        @NotNull Object container,
        @Nullable Object copyFrom,
        @NotNull Map<String, Object> options
    ) {
        OracleSchema schema = (OracleSchema) container;
        OracleDataType dataType = createDataType(schema);
        dataType.setObjectDefinitionText("TYPE " + dataType.getName() + " AS OBJECT\n" + //$NON-NLS-1$ //$NON-NLS-2$
            "(\n" + //$NON-NLS-1$
            ")"); //$NON-NLS-1$
        return dataType;
    }

    @NotNull
    protected OracleDataType createDataType(@NotNull OracleSchema schema) {
        return new OracleDataType(
            schema,
            "DataType",
            false);
    }

    @Override
    protected void addObjectCreateActions(@NotNull DBRProgressMonitor monitor, @NotNull DBCExecutionContext executionContext, @NotNull List<DBEPersistAction> actions, @NotNull ObjectCreateCommand objectCreateCommand, @NotNull Map<String, Object> options)
    {
        createOrReplaceProcedureQuery(monitor, executionContext, actions, objectCreateCommand.getObject());
    }

    @Override
    protected void addObjectDeleteActions(@NotNull DBRProgressMonitor monitor, @NotNull DBCExecutionContext executionContext, @NotNull List<DBEPersistAction> actions, @NotNull ObjectDeleteCommand objectDeleteCommand, @NotNull Map<String, Object> options)
    {
        final OracleDataType object = objectDeleteCommand.getObject();
        actions.add(
            new SQLDatabasePersistAction("Drop type",
                "DROP TYPE " + object.getFullyQualifiedName(DBPEvaluationContext.DDL)) //$NON-NLS-1$
        );
    }

    @Override
    protected void addObjectModifyActions(@NotNull DBRProgressMonitor monitor, @NotNull DBCExecutionContext executionContext, @NotNull List<DBEPersistAction> actionList, @NotNull ObjectChangeCommand objectChangeCommand, @NotNull Map<String, Object> options)
    {
        createOrReplaceProcedureQuery(monitor, executionContext, actionList, objectChangeCommand.getObject());
    }

    @Override
    public long getMakerOptions(@NotNull DBPDataSource dataSource)
    {
        return FEATURE_EDITOR_ON_CREATE;
    }

    protected void createOrReplaceProcedureQuery(
        @NotNull DBRProgressMonitor monitor,
        @NotNull DBCExecutionContext executionContext,
        @NotNull List<DBEPersistAction> actionList,
        @NotNull OracleDataType dataType
    ) {
        String header = OracleUtils.normalizeSourceName(monitor, dataType, false);
        if (!CommonUtils.isEmpty(header)) {
            actionList.add(
                new SQLDatabasePersistAction(
                    "Create type header",
                    OracleUtils.insertCreateReplace(dataType, false, header)));
        }
        String body = OracleUtils.normalizeSourceName(monitor, dataType, true);
        if (!CommonUtils.isEmpty(body)) {
            // The body read is already CREATE OR REPLACE TYPE BODY schema.name (OracleDataType#getExtendedDefinitionText); a body
            // whose name was not recognized, or one set by the editor, starts with TYPE BODY
            actionList.add(
                new SQLDatabasePersistAction(
                    "Create type body",
                    CREATE_PREFIX.matcher(body).lookingAt() ? body : "CREATE OR REPLACE " + body)); //$NON-NLS-1$
        }
        OracleUtils.addSchemaChangeActions(executionContext, actionList, dataType);
    }

}

