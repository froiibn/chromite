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
package com.seizia.chromite.ext.mimer.edit;

import org.jkiss.code.NotNull;
import org.jkiss.code.Nullable;
import org.jkiss.dbeaver.DBException;
import com.seizia.chromite.ext.mimer.model.MimerDataSource;
import com.seizia.chromite.ext.mimer.model.MimerSchema;
import com.seizia.chromite.ext.mimer.model.MimerUtils;
import com.seizia.chromite.model.DBPDataSource;
import com.seizia.chromite.model.edit.DBECommandContext;
import com.seizia.chromite.model.edit.DBEPersistAction;
import com.seizia.chromite.model.exec.DBCExecutionContext;
import com.seizia.chromite.model.impl.edit.SQLDatabasePersistAction;
import com.seizia.chromite.model.impl.sql.edit.SQLObjectEditor;
import com.seizia.chromite.model.runtime.DBRProgressMonitor;
import com.seizia.chromite.model.struct.DBSObject;
import com.seizia.chromite.model.struct.cache.DBSObjectCache;

import java.util.List;
import java.util.Map;

/**
 * CREATE/DROP support for Mimer SQL schemas: {@code CREATE SCHEMA "n"} / {@code DROP SCHEMA "n"
 * [CASCADE]} (RESTRICT is implicit when omitted). {@code FEATURE_DELETE_CASCADE} adds DBeaver's
 * stock "Cascade" checkbox to the delete confirmation. No rename (Mimer SQL has no {@code ALTER
 * SCHEMA ... RENAME}); Comment is the only editable property. Mimer SQL's own built-in schemas
 * ({@link MimerSchema#isSystemSchema}) can't be dropped - {@link #canDeleteObject} disables it up
 * front rather than leave it to a server-side error.
 * <p>
 * 설계: 이 관리자로 새 스키마를 만들지 않는다({@link #canCreateObject}가 거짓). 앱에서 만드는 길은 Swing의 이름만 받는 New …뿐인데,
 * {@link MimerSchema}는 일부러 {@code DBPNamedObject2}가 아니어서 그 길이 이름을 넣지 못하고 늘 실패했다. 그래서 Schemas 폴더(그리고 사용자·
 * 프로그램의 Owned Schemas 폴더)에 New 항목을 두지 않고, 스키마는 쿼리 창에서 {@code CREATE SCHEMA}로 만든다.
 *
 * 변경 이력:
 * - 2026-12-21 Chromite: 새 스키마 만들기를 끔. 늘 실패하던 New Schema…가 없어짐. 클래스 주석의 지운 SWT 만들기 대화상자 설명을 지움
 *   (결함 678, docs/chromite/model-fixes.md "Mimer의 이름만 받는 New …")
 *
 * @author Mimer Information Technology
 */
public class MimerSchemaManager extends SQLObjectEditor<MimerSchema, MimerDataSource> {

    @Override
    public long getMakerOptions(@NotNull DBPDataSource dataSource) {
        return FEATURE_SAVE_IMMEDIATELY | FEATURE_DELETE_CASCADE;
    }

    /**
     * Never: see the class Javadoc.
     */
    @Override
    public boolean canCreateObject(@NotNull Object container) {
        return false;
    }

    @Override
    public boolean canEditObject(@NotNull MimerSchema object) {
        return true;
    }

    @Override
    public boolean canDeleteObject(@NotNull MimerSchema object) {
        // INFORMATION_SCHEMA / SYSTEM / MIMER / ODBC / BUILTIN can't be dropped.
        return !object.isSystemSchema() && super.canDeleteObject(object);
    }

    @Nullable
    @Override
    public DBSObjectCache<? extends DBSObject, MimerSchema> getObjectsCache(@NotNull MimerSchema object) {
        return object.getDataSource().getSchemaCache();
    }

    @NotNull
    @Override
    protected String getBaseObjectName() {
        return "NEW_SCHEMA";
    }

    @NotNull
    @Override
    protected MimerSchema createDatabaseObject(
        @NotNull DBRProgressMonitor monitor,
        @NotNull DBECommandContext context,
        @NotNull Object container,
        @Nullable Object copyFrom,
        @NotNull Map<String, Object> options
    ) {
        MimerSchema schema = new MimerSchema((MimerDataSource) container, null, getBaseObjectName());
        schema.setPersisted(false);
        return schema;
    }

    @Override
    protected void addObjectCreateActions(
        @NotNull DBRProgressMonitor monitor,
        @NotNull DBCExecutionContext executionContext,
        @NotNull List<DBEPersistAction> actions,
        @NotNull ObjectCreateCommand command,
        @NotNull Map<String, Object> options
    ) {
        actions.add(new SQLDatabasePersistAction("Create schema",
            "CREATE SCHEMA \"" + command.getObject().getName().replace("\"", "\"\"") + "\""));
    }

    @Override
    protected void addObjectDeleteActions(
        @NotNull DBRProgressMonitor monitor,
        @NotNull DBCExecutionContext executionContext,
        @NotNull List<DBEPersistAction> actions,
        @NotNull ObjectDeleteCommand command,
        @NotNull Map<String, Object> options
    ) {
        actions.add(MimerCascadeDropUtil.dropAction("Drop schema",
            "DROP SCHEMA \"" + command.getObject().getName().replace("\"", "\"\"") + "\"",
            options, "schema", command.getObject().getName(), executionContext));
    }

    @Override
    protected void addObjectModifyActions(
        @NotNull DBRProgressMonitor monitor,
        @NotNull DBCExecutionContext executionContext,
        @NotNull List<DBEPersistAction> actionList,
        @NotNull ObjectChangeCommand command,
        @NotNull Map<String, Object> options
    ) throws DBException {
        if (!command.hasProperty("comment")) {
            return;
        }
        MimerSchema schema = command.getObject();
        String quotedName = "\"" + schema.getName().replace("\"", "\"\"") + "\"";
        MimerUtils.addCommentModifyAction(actionList, schema, "SCHEMA", quotedName, "Comment schema", monitor);
    }
}
