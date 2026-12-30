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

package com.seizia.chromite.ext.gaussdb.edit;

import org.jkiss.code.NotNull;
import org.jkiss.code.Nullable;
import org.jkiss.dbeaver.DBException;
import com.seizia.chromite.ext.gaussdb.model.GaussDBDatabase;
import com.seizia.chromite.ext.gaussdb.model.GaussDBPackage;
import com.seizia.chromite.ext.gaussdb.model.GaussDBSchema;
import com.seizia.chromite.model.DBConstants;
import com.seizia.chromite.model.DBPDataSource;
import com.seizia.chromite.model.DBUtils;
import com.seizia.chromite.model.edit.DBECommandContext;
import com.seizia.chromite.model.edit.DBEObjectRenamer;
import com.seizia.chromite.model.edit.DBEPersistAction;
import com.seizia.chromite.model.exec.DBCExecutionContext;
import com.seizia.chromite.model.impl.edit.SQLDatabasePersistAction;
import com.seizia.chromite.model.impl.sql.edit.SQLObjectEditor;
import com.seizia.chromite.model.messages.ModelMessages;
import com.seizia.chromite.model.runtime.DBRProgressMonitor;
import com.seizia.chromite.model.sql.SQLConstants;
import com.seizia.chromite.model.sql.SQLDialect;
import com.seizia.chromite.model.sql.SQLUtils;
import com.seizia.chromite.model.struct.DBSObject;
import com.seizia.chromite.model.struct.cache.DBSObjectCache;
import org.jkiss.utils.CommonUtils;

import java.util.List;
import java.util.Map;

/**
 * GaussDB package manager.
 *
 * 설계: 머리와 본문을 각자의 문장으로 실행하므로 둘 다 {@code ;}로 끝낸다. 끝의 판단은 다른 DDL 생성기와 같은
 * {@code SQLUtils.getStatementEnd}에 맡긴다: 원본이 주석으로 끝나도 {@code ;}가 주석 안에 들어가지 않는다.
 *
 * 변경 이력:
 * - 2026-12-20 Chromite: 머리·본문 끝의 {@code ;}를 {@code SQLUtils.getStatementEnd}로 (결함 519,
 *   docs/chromite/table-ddl-read-errors.md "끝의 구분자")
 * - 2026-12-30 Chromite: 지우는 문장의 패키지 이름을 필요하면 따옴표로 쌈 (작업 1344, docs/chromite/quoted-names.md)
 * - 2026-12-30 Chromite: 지우는 문장에 스키마를 씀: 현재 스키마의 같은 이름의 패키지를 지울 수 있었다 (작업 1352, docs/chromite/quoted-names.md)
 */
public class GaussDBPackageManager extends SQLObjectEditor<GaussDBPackage, GaussDBDatabase>
    implements DBEObjectRenamer<GaussDBPackage> {

    @Override
    public long getMakerOptions(@NotNull DBPDataSource dataSource) {
        return 1 << 2;
    }

    @Override
    public DBSObjectCache<? extends DBSObject, GaussDBPackage> getObjectsCache(GaussDBPackage object) {
        return object.getSchema().packageCache;
    }

    @Override
    public void renameObject(
        @NotNull DBECommandContext commandContext, @NotNull GaussDBPackage object, @NotNull Map<String, Object> options,
        @NotNull String newName) throws DBException {
        ObjectRenameCommand command = new ObjectRenameCommand(object, ModelMessages.model_jdbc_rename_object, options, newName);
        commandContext.addCommand(command, new RenameObjectReflector(), true);
    }

    @Override
    public boolean canCreateObject(@NotNull Object container) {
        return true;
    }

    @Override
    public boolean canDeleteObject(@NotNull GaussDBPackage object) {
        return true;
    }

    @Override
    protected GaussDBPackage createDatabaseObject(
        @NotNull DBRProgressMonitor monitor,
        @NotNull DBECommandContext context,
        @NotNull Object container,
        @Nullable Object copyFrom,
        @NotNull Map<String, Object> options
    ) throws DBException {
        GaussDBSchema schema = (GaussDBSchema) container;
        return new GaussDBPackage(schema, monitor, "NewPackage");
    }

    @Override
    protected void addObjectCreateActions(@NotNull DBRProgressMonitor monitor, @NotNull DBCExecutionContext executionContext,
                                          @NotNull List<DBEPersistAction> actions, @NotNull SQLObjectEditor<GaussDBPackage, GaussDBDatabase>.ObjectCreateCommand command,
                                          @NotNull Map<String, Object> options) throws DBException {
        GaussDBPackage pack = command.getObject();
        createOrReplaceProcedureQuery(actions, pack);

    }

    @Override
    protected void addObjectModifyActions(@NotNull DBRProgressMonitor monitor, @NotNull DBCExecutionContext executionContext,
                                          @NotNull List<DBEPersistAction> actionList, @NotNull ObjectChangeCommand command, @NotNull Map<String, Object> options) throws DBException {
        if (command.getProperties().size() > 1 || command.getProperty(DBConstants.PROP_ID_DESCRIPTION) == null) {
            createOrReplaceProcedureQuery(actionList, command.getObject());
        }
    }

    @Override
    protected void addObjectDeleteActions(@NotNull DBRProgressMonitor monitor, @NotNull DBCExecutionContext executionContext,
                                          @NotNull List<DBEPersistAction> actions, @NotNull SQLObjectEditor<GaussDBPackage, GaussDBDatabase>.ObjectDeleteCommand command,
                                          @NotNull Map<String, Object> options) throws DBException {

        GaussDBPackage pack = command.getObject();
        actions.add(new SQLDatabasePersistAction("Drop package", "DROP PACKAGE " + getFullName(pack)) //$NON-NLS-2$
        );
    }

    @NotNull
    private static String getFullName(@NotNull GaussDBPackage pack) {
        return DBUtils.getFullQualifiedName(pack.getDataSource(), pack.getSchema(), pack);
    }

    private void createOrReplaceProcedureQuery(List<DBEPersistAction> actionList, GaussDBPackage pack) throws DBException {
        SQLDialect dialect = pack.getDataSource().getSQLDialect();
        String header = pack.getObjectDefinitionText().trim();
        header += SQLUtils.getStatementEnd(dialect, header, SQLConstants.DEFAULT_STATEMENT_DELIMITER, "\n");
        if (!CommonUtils.isEmpty(header)) {
            actionList.add(new SQLDatabasePersistAction("Create package header", header)); // $NON-NLS-1$
        }
        String body = pack.getExtendedDefinitionText();
        if (!CommonUtils.isEmpty(body)) {
            body = body.trim();
            body += SQLUtils.getStatementEnd(dialect, body, SQLConstants.DEFAULT_STATEMENT_DELIMITER, "\n");
            actionList.add(new SQLDatabasePersistAction("Create package body", body));
        } else {
            actionList.add(new SQLDatabasePersistAction("Drop package header", "DROP PACKAGE BODY " + getFullName(pack),
                DBEPersistAction.ActionType.OPTIONAL) // $NON-NLS-1$
            );
        }
    }
}
