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
package com.seizia.chromite.ext.generic.edit;

import org.jkiss.code.NotNull;
import org.jkiss.code.Nullable;
import org.jkiss.dbeaver.DBException;
import com.seizia.chromite.ext.generic.GenericConstants;
import com.seizia.chromite.ext.generic.model.GenericDataSource;
import com.seizia.chromite.ext.generic.model.GenericStructContainer;
import com.seizia.chromite.ext.generic.model.GenericTableBase;
import com.seizia.chromite.ext.generic.model.GenericView;
import com.seizia.chromite.model.DBConstants;
import com.seizia.chromite.model.DBPDataSource;
import com.seizia.chromite.model.DBPEvaluationContext;
import com.seizia.chromite.model.edit.DBECommandContext;
import com.seizia.chromite.model.edit.DBEPersistAction;
import com.seizia.chromite.model.edit.prop.DBECommandComposite;
import com.seizia.chromite.model.exec.DBCExecutionContext;
import com.seizia.chromite.model.impl.edit.SQLDatabasePersistAction;
import com.seizia.chromite.model.impl.sql.edit.SQLObjectEditor;
import com.seizia.chromite.model.impl.sql.edit.struct.SQLTableManager;
import com.seizia.chromite.model.runtime.DBRProgressMonitor;
import com.seizia.chromite.model.sql.SQLUtils;
import com.seizia.chromite.model.struct.DBSObject;
import com.seizia.chromite.model.struct.cache.DBSObjectCache;
import org.jkiss.utils.CommonUtils;

import java.util.List;
import java.util.Map;

/**
 * Generic view manager
 *
 * 설계: the statements that name a view (DROP, COMMENT ON) name its kind ({@link #getViewType}); a materialized view, which the
 * driver reports with the table type {@code MATERIALIZED VIEW} (PgJDBC), is one, as the servers that have them require.
 * Modify runs the view's DDL; where the meta model says so ({@code GenericMetaModel.isViewRecreatedOnChange}: a materialized
 * view, which has no {@code CREATE OR REPLACE}), it drops the view first and writes its comment again after the DDL, which
 * makes its indexes again. Other views keep their DDL alone ({@code CREATE OR REPLACE VIEW}), and so do the materialized
 * views of models whose DDL does not make the indexes again: dropping them would lose the indexes without a word.
 *
 * 변경 이력:
 * - 2026-12-21 Chromite: a materialized view is dropped and commented as one; {@code DROP VIEW} of it failed, and Schema
 *   Compare's script replaces a changed one by dropping it (defect 641, docs/chromite/model-fixes.md "일반 PostgreSQL 모델의 뷰 DDL").
 * - 2026-12-21 Chromite: Modify of a materialized view drops it before its DDL and writes its comment again; its {@code CREATE
 *   MATERIALIZED VIEW} failed with "already exists" (defect 643, docs/chromite/model-fixes.md "일반 모델 구체화된 뷰의 Modify").
 */
public class GenericViewManager extends SQLObjectEditor<GenericTableBase, GenericStructContainer> {

    @Override
    public long getMakerOptions(@NotNull DBPDataSource dataSource)
    {
        return FEATURE_EDITOR_ON_CREATE;
    }

    @Override
    protected void validateObjectProperties(@NotNull DBRProgressMonitor monitor, @NotNull ObjectChangeCommand command, @NotNull Map<String, Object> options)
            throws DBException
    {
        if (CommonUtils.isEmpty(command.getObject().getName())) {
            throw new DBException("View name cannot be empty");
        }
        if (CommonUtils.isEmpty(command.getObject().getObjectDefinitionText(monitor, options))) {
            throw new DBException("View definition cannot be empty");
        }
    }

    @Nullable
    @Override
    public DBSObjectCache<? extends DBSObject, GenericTableBase> getObjectsCache(GenericTableBase object)
    {
        return object.getContainer().getTableCache();
    }

    @Override
    public boolean canCreateObject(@NotNull Object container) {
        if (container instanceof DBSObject) {
            DBPDataSource dataSource = ((DBSObject) container).getDataSource();
            if (dataSource instanceof GenericDataSource) {
                return ((GenericDataSource) dataSource).getMetaModel().supportsViews((GenericDataSource) dataSource);
            }
        }
        return super.canCreateObject(container);
    }

    @Override
    protected GenericTableBase createDatabaseObject(@NotNull DBRProgressMonitor monitor, @NotNull DBECommandContext context, @NotNull
    Object container, @Nullable
    Object copyFrom, @NotNull Map<String, Object> options)
    {
        GenericStructContainer structContainer = (GenericStructContainer) container;
        String tableName = getNewChildName(monitor, structContainer, SQLTableManager.BASE_VIEW_NAME);
        GenericTableBase viewImpl = structContainer.getDataSource().getMetaModel().createTableOrViewImpl(structContainer, tableName,
                GenericConstants.TABLE_TYPE_VIEW,
                null);
        if (viewImpl instanceof GenericView) {
            ((GenericView) viewImpl).setObjectDefinitionText("CREATE VIEW " + viewImpl.getFullyQualifiedName(DBPEvaluationContext.DDL) + " AS SELECT 1 as A\n");
        }
        return viewImpl;
    }

    @Override
    protected void addObjectCreateActions(@NotNull DBRProgressMonitor monitor, @NotNull DBCExecutionContext executionContext, @NotNull List<DBEPersistAction> actions, @NotNull ObjectCreateCommand command, @NotNull Map<String, Object> options)
    {
        createOrReplaceViewQuery(actions, command);
    }

    @Override
    protected void addObjectDeleteActions(@NotNull DBRProgressMonitor monitor, @NotNull DBCExecutionContext executionContext, @NotNull List<DBEPersistAction> actions, @NotNull ObjectDeleteCommand command, @NotNull Map<String, Object> options)
    {
        actions.add(
            new SQLDatabasePersistAction(
                "Drop view",
                "DROP " + getViewType(command.getObject()) + " " +
                command.getObject().getFullyQualifiedName(DBPEvaluationContext.DDL)) //$NON-NLS-2$
        );
    }

    /**
     * The kind of view as the statements name it: {@code MATERIALIZED VIEW} for a view of that table type, else {@code VIEW}.
     */
    protected String getViewType(GenericTableBase object) {
        return GenericConstants.TABLE_TYPE_MATERIALIZED_VIEW.equalsIgnoreCase(object.getTableType())
            ? GenericConstants.TABLE_TYPE_MATERIALIZED_VIEW : "VIEW";
    }

    private void createOrReplaceViewQuery(List<DBEPersistAction> actions, DBECommandComposite<GenericTableBase, PropertyHandler> command)
    {
        final GenericView view = (GenericView)command.getObject();
        actions.add(new SQLDatabasePersistAction("Create view", view.getDDL()));
    }

    @Override
    protected void addObjectModifyActions(@NotNull DBRProgressMonitor monitor, @NotNull DBCExecutionContext executionContext, @NotNull List<DBEPersistAction> actionList, @NotNull ObjectChangeCommand command, @NotNull Map<String, Object> options)
    {
        final GenericView view = (GenericView)command.getObject();
        boolean hasComment = command.hasProperty(DBConstants.PROP_ID_DESCRIPTION);
        if (!hasComment || command.getProperties().size() > 1) {
            // A materialized view's DDL fails on the existing view: it is dropped first, and its DDL makes its indexes again
            boolean recreate = view.isPersisted() && view.getDataSource().getMetaModel().isViewRecreatedOnChange(view);
            if (recreate) {
                addObjectDeleteActions(monitor, executionContext, actionList, new ObjectDeleteCommand(view, "Drop view"), options);
            }
            actionList.add(new SQLDatabasePersistAction("Create view", view.getDDL()));
            if (recreate && !hasComment && !CommonUtils.isEmpty(view.getDescription())) {
                // Dropping the view dropped its comment (a changed comment is written by addObjectExtraActions)
                addCommentAction(actionList, view);
            }
        }
    }

    @Override
    protected void addObjectExtraActions(
        @NotNull DBRProgressMonitor monitor,
        @NotNull DBCExecutionContext executionContext,
        @NotNull List<DBEPersistAction> actions,
        @NotNull NestedObjectCommand<GenericTableBase, PropertyHandler> command,
        @NotNull Map<String, Object> options
    ) {
        if (command.hasProperty(DBConstants.PROP_ID_DESCRIPTION)) {
            addCommentAction(actions, command.getObject());
        }
    }

    private void addCommentAction(@NotNull List<DBEPersistAction> actions, @NotNull GenericTableBase object) {
        actions.add(new SQLDatabasePersistAction(
            "Comment view",
            "COMMENT ON " + getViewType(object) + " " + object.getFullyQualifiedName(DBPEvaluationContext.DDL) +
                " IS " + SQLUtils.quoteString(object, CommonUtils.notEmpty(object.getDescription()))));
    }
}
