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
import com.seizia.chromite.ext.generic.model.GenericObjectContainer;
import com.seizia.chromite.ext.generic.model.GenericStructContainer;
import com.seizia.chromite.ext.mimer.model.MimerProcedure;
import com.seizia.chromite.ext.mimer.model.MimerUtils;
import com.seizia.chromite.model.DBPDataSource;
import com.seizia.chromite.model.edit.DBECommandContext;
import com.seizia.chromite.model.edit.DBEObjectManager;
import com.seizia.chromite.model.edit.DBEPersistAction;
import com.seizia.chromite.model.exec.DBCExecutionContext;
import com.seizia.chromite.model.impl.edit.SQLDatabasePersistAction;
import com.seizia.chromite.model.impl.sql.edit.SQLObjectEditor;
import com.seizia.chromite.model.messages.ModelMessages;
import com.seizia.chromite.model.navigator.DBNDatabaseFolder;
import com.seizia.chromite.model.navigator.meta.DBXTreeItem;
import com.seizia.chromite.model.navigator.meta.DBXTreeNode;
import com.seizia.chromite.model.rm.RMConstants;
import com.seizia.chromite.model.runtime.DBRProgressMonitor;
import com.seizia.chromite.model.struct.DBSObject;
import com.seizia.chromite.model.struct.cache.DBSObjectCache;
import com.seizia.chromite.model.struct.cache.ListCache;
import com.seizia.chromite.model.struct.rdb.DBSProcedureType;
import com.seizia.chromite.runtime.DBWorkbench;

import java.util.List;
import java.util.Map;

/**
 * CREATE/DROP/edit for Mimer SQL procedures and functions. The "Procedures" and "Functions" tree
 * folders both bind to {@link MimerProcedure} (distinguished only by {@link DBSProcedureType});
 * {@link #detectProcedureType} takes the type of a new routine from the folder it is created in,
 * since Mimer SQL (unlike Oracle/PostgreSQL) has a separate Functions folder. The Swing app creates
 * no routine through this manager (see {@link MimerProcedure}'s Javadoc).
 * <p>
 * Mimer SQL has no {@code ALTER FUNCTION}/{@code ALTER PROCEDURE}, so editing an existing routine's
 * body drops and recreates it - see {@link #addObjectModifyActions}; Object Explorer's Modify and
 * Script as &gt; ALTER To open that script in a query window. Not used for a module's own
 * routines - see {@link MimerModuleRoutine}, a separate, non-editable class for those.
 *
 * 변경 이력:
 * - 2026-12-21 Chromite: 지운 SWT 만들기 대화상자(Type 콤보, 구성기)를 적은 주석을 지금 동작으로 고침
 *   (결함 674, docs/chromite/model-fixes.md "Mimer 모듈 만들기")
 *
 * @author Mimer Information Technology
 */
public class MimerProcedureManager extends SQLObjectEditor<MimerProcedure, GenericStructContainer> {

    @Override
    public long getMakerOptions(@NotNull DBPDataSource dataSource) {
        return FEATURE_EDITOR_ON_CREATE | FEATURE_DELETE_CASCADE;
    }

    @Override
    public boolean canCreateObject(@NotNull Object container) {
        return DBWorkbench.getPlatform().getWorkspace().hasRealmPermission(RMConstants.PERMISSION_METADATA_EDITOR);
    }

    @Override
    public boolean canEditObject(@NotNull MimerProcedure object) {
        return true;
    }

    @Nullable
    @Override
    @SuppressWarnings("unchecked")
    public DBSObjectCache<? extends DBSObject, MimerProcedure> getObjectsCache(@NotNull MimerProcedure object) {
        GenericStructContainer container = object.getContainer();
        List<MimerProcedure> procedures = (List<MimerProcedure>) (List<?>) ((GenericObjectContainer) container).getProcedureCache();
        return new ListCache<>(procedures);
    }

    @NotNull
    @Override
    protected MimerProcedure createDatabaseObject(
        @NotNull DBRProgressMonitor monitor,
        @NotNull DBECommandContext context,
        @NotNull Object container,
        @Nullable Object copyFrom,
        @NotNull Map<String, Object> options
    ) {
        GenericStructContainer structContainer = (GenericStructContainer) container;
        MimerProcedure stub = new MimerProcedure(
            structContainer, "NEW_PROCEDURE", null, null, detectProcedureType(options), null);
        stub.setPersisted(false);
        return stub;
    }

    /**
     * Reads the actually-clicked {@code DBNDatabaseFolder} from {@link
     * DBEObjectManager#OPTION_CONTAINER} and its {@code <items property="...">} binding
     * ({@code proceduresOnly} vs {@code functionsOnly}) so a routine created in a Functions folder
     * is a function even though the two folders share one Java class. Falls back to {@code PROCEDURE}
     * if the folder can't be identified.
     */
    @NotNull
    private static DBSProcedureType detectProcedureType(@NotNull Map<String, Object> options) {
        if (options.get(DBEObjectManager.OPTION_CONTAINER) instanceof DBNDatabaseFolder folder) {
            for (DBXTreeNode child : folder.getMeta().getChildren(folder)) {
                if (child instanceof DBXTreeItem item && "functionsOnly".equals(item.getPropertyName())) {
                    return DBSProcedureType.FUNCTION;
                }
            }
        }
        return DBSProcedureType.PROCEDURE;
    }

    @Override
    protected void addObjectCreateActions(
        @NotNull DBRProgressMonitor monitor,
        @NotNull DBCExecutionContext executionContext,
        @NotNull List<DBEPersistAction> actions,
        @NotNull ObjectCreateCommand command,
        @NotNull Map<String, Object> options
    ) {
        String title = command.getObject().getProcedureType() == DBSProcedureType.FUNCTION ? "Create function" : "Create procedure";
        actions.add(new SQLDatabasePersistAction(title, command.getObject().getSource()));
    }

    @Override
    protected void addObjectDeleteActions(
        @NotNull DBRProgressMonitor monitor,
        @NotNull DBCExecutionContext executionContext,
        @NotNull List<DBEPersistAction> actions,
        @NotNull ObjectDeleteCommand command,
        @NotNull Map<String, Object> options
    ) {
        MimerProcedure object = command.getObject();
        actions.add(MimerCascadeDropUtil.dropAction(
            "Drop " + object.getProcedureType().name().toLowerCase(),
            buildDropSql(object), options,
            object.getProcedureType().name().toLowerCase(), object.getName(), executionContext));
    }

    /**
     * Mimer SQL has no {@code ALTER FUNCTION}/{@code ALTER PROCEDURE}, so editing an existing
     * routine's body drops and recreates it. Each branch fires only when that property actually
     * changed.
     */
    @Override
    protected void addObjectModifyActions(
        @NotNull DBRProgressMonitor monitor,
        @NotNull DBCExecutionContext executionContext,
        @NotNull List<DBEPersistAction> actionList,
        @NotNull ObjectChangeCommand command,
        @NotNull Map<String, Object> options
    ) throws DBException {
        MimerProcedure object = command.getObject();
        if (command.hasProperty("objectDefinitionText")) {
            actionList.add(new SQLDatabasePersistAction(ModelMessages.model_jdbc_drop_table, buildDropSql(object)));
            String title = object.getProcedureType() == DBSProcedureType.FUNCTION ? "Create function" : "Create procedure";
            actionList.add(new SQLDatabasePersistAction(title, object.getObjectDefinitionText(monitor, options)));
        }
        if (command.hasProperty("comment")) {
            String keyword = object.getProcedureType() == DBSProcedureType.FUNCTION ? "SPECIFIC FUNCTION" : "SPECIFIC PROCEDURE";
            String name = "\"" + object.getContainer().getName().replace("\"", "\"\"")
                + "\".\"" + object.getUniqueName().replace("\"", "\"\"") + "\"";
            MimerUtils.addCommentModifyAction(actionList, object, keyword, name,
                "Comment " + object.getProcedureType().name().toLowerCase(), monitor);
        }
    }

    /**
     * {@code DROP SPECIFIC PROCEDURE|FUNCTION "<schema>"."<specific-name>"}. A plain {@code DROP PROCEDURE
     * "<schema>"."<name>"} fails if a second overload exists.
     * Mimer SQL always assigns a real, unique specific name (auto-generated if the user never set
     * one - see {@link MimerProcedure#getUniqueName}), so there's no reason to fall back to the
     * plain, ambiguity-prone form even for a non-overloaded routine - this matches the same
     * "SPECIFIC" convention already used below for {@code COMMENT ON SPECIFIC PROCEDURE/FUNCTION}
     * and by {@code DROP SPECIFIC METHOD} on a UDT method. No {@code CASCADE} here; the delete
     * flow adds it via {@link MimerCascadeDropUtil} when the "Cascade" box is ticked.
     */
    @NotNull
    private String buildDropSql(@NotNull MimerProcedure object) {
        String keyword = "SPECIFIC " + object.getProcedureType().name();
        String name = "\"" + object.getContainer().getName().replace("\"", "\"\"")
            + "\".\"" + object.getUniqueName().replace("\"", "\"\"") + "\"";
        return "DROP " + keyword + " " + name;
    }
}
