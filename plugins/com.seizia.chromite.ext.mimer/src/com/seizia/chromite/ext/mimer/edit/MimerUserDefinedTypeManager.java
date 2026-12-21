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
import com.seizia.chromite.ext.mimer.model.MimerSchema;
import com.seizia.chromite.ext.mimer.model.MimerUserDefinedType;
import com.seizia.chromite.ext.mimer.model.MimerUtils;
import com.seizia.chromite.model.DBPDataSource;
import com.seizia.chromite.model.edit.DBECommandContext;
import com.seizia.chromite.model.edit.DBEObjectManager;
import com.seizia.chromite.model.edit.DBEPersistAction;
import com.seizia.chromite.model.exec.DBCExecutionContext;
import com.seizia.chromite.model.impl.edit.SQLDatabasePersistAction;
import com.seizia.chromite.model.impl.sql.edit.SQLObjectEditor;
import com.seizia.chromite.model.navigator.DBNDatabaseFolder;
import com.seizia.chromite.model.navigator.meta.DBXTreeItem;
import com.seizia.chromite.model.navigator.meta.DBXTreeNode;
import com.seizia.chromite.model.runtime.DBRProgressMonitor;
import com.seizia.chromite.model.struct.DBSObject;
import com.seizia.chromite.model.struct.cache.DBSObjectCache;

import java.util.List;
import java.util.Map;

/**
 * CREATE/DROP support for Mimer SQL user-defined types. The "Distinct Types" and "Structured
 * Types" tree folders both bind to {@link MimerUserDefinedType} (distinguished only by {@link
 * MimerUserDefinedType#getCategory}); {@link #detectCategory} would pre-seed a new type's category
 * from the folder it is created in, same "one class, folder detection" pattern as
 * {@link MimerProcedureManager#detectProcedureType}. No ALTER beyond Comment - Mimer SQL has no
 * {@code ALTER TYPE} clause for changing a distinct type's base type or a structured type's
 * attribute list wholesale (only {@code ADD}/{@code DROP ATTRIBUTE}, not modeled here). {@code
 * DROP TYPE} supports an optional {@code CASCADE} (default {@code RESTRICT}) via the stock
 * delete-confirmation checkbox, same {@code FEATURE_DELETE_CASCADE} mechanism used elsewhere.
 * <p>
 * 설계: 이 관리자로 새 형식을 만들지 않는다({@link #canCreateObject}가 거짓). 앱에서 만드는 길은 Swing의 이름만 받는 New …뿐인데,
 * {@link MimerUserDefinedType}은 {@code DBPNamedObject2}가 아니어서 그 길이 이름을 넣지 못하고 늘 실패했다. 이름이 들어가더라도 형식은 바탕
 * 형식(distinct)이나 속성 목록(structured)이 있어야 하는데 이름만 길은 그것을 묻지 않는다. 형식은 쿼리 창에서 {@code CREATE TYPE}으로 만든다.
 *
 * 변경 이력:
 * - 2026-12-21 Chromite: 새 사용자 정의 형식 만들기를 끔. 늘 실패하던 Distinct·Structured Types 폴더의 New …가 없어짐
 *   (결함 678, docs/chromite/model-fixes.md "Mimer의 이름만 받는 New …")
 *
 * @author Mimer Information Technology
 */
public class MimerUserDefinedTypeManager extends SQLObjectEditor<MimerUserDefinedType, MimerSchema> {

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
    public boolean canEditObject(@NotNull MimerUserDefinedType object) {
        return true;
    }

    @Nullable
    @Override
    public DBSObjectCache<? extends DBSObject, MimerUserDefinedType> getObjectsCache(@NotNull MimerUserDefinedType object) {
        return object.getSchema().getUserDefinedTypeCache();
    }

    @NotNull
    @Override
    protected String getBaseObjectName() {
        return "NEW_TYPE";
    }

    @NotNull
    @Override
    protected MimerUserDefinedType createDatabaseObject(
        @NotNull DBRProgressMonitor monitor,
        @NotNull DBECommandContext context,
        @NotNull Object container,
        @Nullable Object copyFrom,
        @NotNull Map<String, Object> options
    ) {
        return new MimerUserDefinedType((MimerSchema) container, detectCategory(options), getBaseObjectName());
    }

    /**
     * Reads the actually-clicked {@code DBNDatabaseFolder} from {@link
     * DBEObjectManager#OPTION_CONTAINER} and its {@code <items property="...">} binding ({@code
     * structuredTypes} vs {@code distinctTypes}) so "Create New Structured Type" pre-selects that
     * category even though the two folders share one Java class - see {@link
     * MimerProcedureManager#detectProcedureType} for the identical trick. Falls back to {@code
     * DISTINCT} if the folder can't be identified.
     */
    @NotNull
    private static String detectCategory(@NotNull Map<String, Object> options) {
        if (options.get(DBEObjectManager.OPTION_CONTAINER) instanceof DBNDatabaseFolder folder) {
            for (DBXTreeNode child : folder.getMeta().getChildren(folder)) {
                if (child instanceof DBXTreeItem item && "structuredTypes".equals(item.getPropertyName())) {
                    return "STRUCTURED";
                }
            }
        }
        return "DISTINCT";
    }

    @Override
    protected void addObjectCreateActions(
        @NotNull DBRProgressMonitor monitor,
        @NotNull DBCExecutionContext executionContext,
        @NotNull List<DBEPersistAction> actions,
        @NotNull ObjectCreateCommand command,
        @NotNull Map<String, Object> options
    ) {
        actions.add(new SQLDatabasePersistAction("Create type", command.getObject().buildCreateDDL()));
    }

    @Override
    protected void addObjectDeleteActions(
        @NotNull DBRProgressMonitor monitor,
        @NotNull DBCExecutionContext executionContext,
        @NotNull List<DBEPersistAction> actions,
        @NotNull ObjectDeleteCommand command,
        @NotNull Map<String, Object> options
    ) {
        MimerUserDefinedType type = command.getObject();
        boolean cascade = MimerCascadeDropUtil.isCascade(options);
        actions.add(MimerCascadeDropUtil.confirmedDrop("Drop type",
            "DROP TYPE \"" + type.getSchema().getName().replace("\"", "\"\"")
                + "\".\"" + type.getName().replace("\"", "\"\"") + "\"" + (cascade ? " CASCADE" : " RESTRICT"),
            cascade, "type", type.getName(), executionContext));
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
        MimerUserDefinedType type = command.getObject();
        String name = "\"" + type.getSchema().getName().replace("\"", "\"\"")
            + "\".\"" + type.getName().replace("\"", "\"\"") + "\"";
        MimerUtils.addCommentModifyAction(actionList, type, "TYPE", name, "Comment type", monitor);
    }
}
