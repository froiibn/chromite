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
import com.seizia.chromite.ext.mimer.model.MimerCollation;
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
 * DROP support for Mimer SQL collations; {@link MimerCollation#buildCreateDDL()} still holds the
 * CREATE DDL the manager would emit, but nothing creates collations through it (see below). No
 * ALTER support beyond Comment: a collation is always based on an existing one and has
 * no further alterable state (a new definition means dropping and recreating it) - same reasoning
 * as {@link MimerDomainManager}, whose Comment-only / cascade-drop shape this mirrors exactly.
 * <p>
 * 설계: 이 관리자로 새 정렬을 만들지 않는다({@link #canCreateObject}가 거짓). 앱에서 만드는 길은 Swing의 이름만 받는 New …뿐인데,
 * {@link MimerCollation}은 {@code DBPNamedObject2}가 아니어서 그 길이 이름을 넣지 못하고 늘 실패했다. 이름이 들어가더라도 정렬은 바탕 정렬
 * ({@code FROM})이 있어야 하는데 이름만 길은 그것을 묻지 않는다. 정렬은 쿼리 창에서 {@code CREATE COLLATION}으로 만든다.
 *
 * 변경 이력:
 * - 2026-12-21 Chromite: 새 정렬 만들기를 끔. 늘 실패하던 New Collation…이 없어짐
 *   (결함 678, docs/chromite/model-fixes.md "Mimer의 이름만 받는 New …")
 *
 * @author Mimer Information Technology
 */
public class MimerCollationManager extends SQLObjectEditor<MimerCollation, MimerSchema> {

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
    public boolean canEditObject(@NotNull MimerCollation object) {
        return true;
    }

    @Nullable
    @Override
    public DBSObjectCache<? extends DBSObject, MimerCollation> getObjectsCache(@NotNull MimerCollation object) {
        return object.getSchema().getCollationCache();
    }

    @NotNull
    @Override
    protected String getBaseObjectName() {
        return "NEW_COLLATION";
    }

    @NotNull
    @Override
    protected MimerCollation createDatabaseObject(
        @NotNull DBRProgressMonitor monitor,
        @NotNull DBECommandContext context,
        @NotNull Object container,
        @Nullable Object copyFrom,
        @NotNull Map<String, Object> options
    ) {
        return new MimerCollation((MimerSchema) container, getBaseObjectName());
    }

    @Override
    protected void addObjectCreateActions(
        @NotNull DBRProgressMonitor monitor,
        @NotNull DBCExecutionContext executionContext,
        @NotNull List<DBEPersistAction> actions,
        @NotNull ObjectCreateCommand command,
        @NotNull Map<String, Object> options
    ) {
        actions.add(new SQLDatabasePersistAction("Create collation", command.getObject().buildCreateDDL()));
    }

    @Override
    protected void addObjectDeleteActions(
        @NotNull DBRProgressMonitor monitor,
        @NotNull DBCExecutionContext executionContext,
        @NotNull List<DBEPersistAction> actions,
        @NotNull ObjectDeleteCommand command,
        @NotNull Map<String, Object> options
    ) {
        MimerCollation collation = command.getObject();
        actions.add(MimerCascadeDropUtil.dropAction("Drop collation",
            "DROP COLLATION \"" + collation.getSchema().getName().replace("\"", "\"\"")
                + "\".\"" + collation.getName().replace("\"", "\"\"") + "\"",
            options, "collation", collation.getName(), executionContext));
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
        MimerCollation collation = command.getObject();
        String name = "\"" + collation.getSchema().getName().replace("\"", "\"\"")
            + "\".\"" + collation.getName().replace("\"", "\"\"") + "\"";
        MimerUtils.addCommentModifyAction(actionList, collation, "COLLATION", name, "Comment collation", monitor);
    }
}
