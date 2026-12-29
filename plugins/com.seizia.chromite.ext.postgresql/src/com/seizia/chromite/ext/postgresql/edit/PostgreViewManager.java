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
package com.seizia.chromite.ext.postgresql.edit;

import org.jkiss.code.NotNull;
import org.jkiss.code.Nullable;
import org.jkiss.dbeaver.DBException;
import com.seizia.chromite.DBDatabaseException;
import com.seizia.chromite.ext.postgresql.model.*;
import com.seizia.chromite.model.DBConstants;
import com.seizia.chromite.model.DBPEvaluationContext;
import com.seizia.chromite.model.DBUtils;
import com.seizia.chromite.model.edit.DBECommandContext;
import com.seizia.chromite.model.edit.DBEObjectRenamer;
import com.seizia.chromite.model.edit.DBEObjectWithDependencies;
import com.seizia.chromite.model.edit.DBEPersistAction;
import com.seizia.chromite.model.exec.DBCExecutionContext;
import com.seizia.chromite.model.exec.jdbc.JDBCPreparedStatement;
import com.seizia.chromite.model.exec.jdbc.JDBCResultSet;
import com.seizia.chromite.model.exec.jdbc.JDBCSession;
import com.seizia.chromite.model.impl.edit.SQLDatabasePersistAction;
import com.seizia.chromite.model.impl.sql.edit.struct.SQLTableManager;
import com.seizia.chromite.model.runtime.DBRProgressMonitor;
import com.seizia.chromite.model.sql.SQLUtils;
import com.seizia.chromite.model.struct.DBSObject;
import com.seizia.chromite.model.struct.cache.DBSObjectCache;
import org.jkiss.utils.ArrayUtils;
import org.jkiss.utils.CommonUtils;

import java.sql.SQLException;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * PostgreViewManager
 *
 * 설계: Create and Modify write the view's own statement ({@code CREATE OR REPLACE VIEW}, {@code CREATE MATERIALIZED VIEW})
 * from the view's definition without its triggers ({@link #OPTION_DDL_SKIP_TRIGGERS}): replacing a view keeps its triggers
 * and rules, so writing them again would fail with "already exists". The rules and comments are not in that text either
 * (they need the DDL source and comment options).
 * The objects that depend on a view ({@link #getDependentObjectsList}) are the views and materialized views whose query reads
 * it, from {@code pg_depend} as the schema DDL reads it, so that the DDL of a list of views writes each after the views it
 * reads ({@code DBStructUtils.generateTableListDDL}).
 *
 * 변경 이력:
 * - 2026-12-20 Chromite: the view's statement leaves out its triggers; Modify of a view with an INSTEAD OF trigger wrote
 *   {@code create trigger} after the view and the script failed (defect 527, docs/chromite/postgresql-schema-ddl.md).
 * - 2026-12-20 Chromite: names the views that read a view ({@link DBEObjectWithDependencies}); the DDL of several views came in
 *   the order they were selected and failed when a view came before a view it reads (defect 531, docs/chromite/table-list-ddl.md).
 * - 2026-12-21 Chromite: the view's comment statement is one method ({@link #addCommentAction}); the materialized view's Modify
 *   writes it again after dropping the view (defect 643, docs/chromite/model-fixes.md "일반 모델 구체화된 뷰의 Modify").
 * - 2026-12-29 Chromite: 이름을 바꿀 때 옛 이름을 서버의 이름으로 쌈. 따옴표로 싸인 것처럼 보이는 이름은 다른 객체를 가리켰다 (작업 869 PR 2,
 *   docs/chromite/model-fixes.md "따옴표로 싸인 것처럼 보이는 이름")
 */
public class PostgreViewManager extends PostgreTableManagerBase implements DBEObjectRenamer<PostgreTableBase>, DBEObjectWithDependencies {

    private static final Class<? extends DBSObject>[] CHILD_TYPES = CommonUtils.array(
        PostgreTableColumn.class);

    @NotNull
    @Override
    public Class<? extends DBSObject>[] getChildTypes() {
        return CHILD_TYPES;
    }

    @Nullable
    @Override
    public DBSObjectCache<PostgreTableContainer, PostgreTableBase> getObjectsCache(PostgreTableBase object) {
        return object.getContainer().getSchema().getTableCache();
    }

    @Override
    protected void validateObjectProperties(
        @NotNull DBRProgressMonitor monitor,
        @NotNull ObjectChangeCommand command,
        @NotNull Map<String, Object> options
    ) throws DBException {
        PostgreTableBase object = command.getObject();
        if (CommonUtils.isEmpty(object.getName())) {
            throw new DBException("View name cannot be empty");
        }
    }

    @NotNull
    @Override
    protected String getBaseObjectName() {
        return SQLTableManager.BASE_VIEW_NAME;
    }

    @Override
    protected PostgreViewBase createDatabaseObject(
        @NotNull DBRProgressMonitor monitor,
        @NotNull DBECommandContext context,
        @NotNull Object container,
        @Nullable Object copyFrom,
        @NotNull Map<String, Object> options
    ) throws DBException {
        PostgreSchema schema = (PostgreSchema) container;
        PostgreView newView = (PostgreView) schema.getDataSource().getServerType().createNewRelation(
            monitor, schema, PostgreClass.RelKind.v, null);
        setNewObjectName(monitor, schema, newView);
        return newView;
    }

    @Override
    protected void addStructObjectCreateActions(
        @NotNull DBRProgressMonitor monitor,
        @NotNull DBCExecutionContext executionContext,
        @NotNull List<DBEPersistAction> actions,
        @NotNull StructCreateCommand command,
        @NotNull Map<String, Object> options
    ) throws DBException {
        if (!command.hasProperty(DBConstants.PROP_ID_DESCRIPTION) || command.getProperties().size() > 1) {
            createOrReplaceViewQuery(monitor, actions, (PostgreViewBase) command.getObject(), options);
        }
    }

    @Override
    protected void addObjectModifyActions(
        @NotNull DBRProgressMonitor monitor,
        @NotNull DBCExecutionContext executionContext,
        @NotNull List<DBEPersistAction> actionList,
        @NotNull ObjectChangeCommand command,
        @NotNull Map<String, Object> options
    ) throws DBException {
        if (!command.hasProperty(DBConstants.PROP_ID_DESCRIPTION) || command.getProperties().size() > 1) {
            createOrReplaceViewQuery(monitor, actionList, (PostgreViewBase) command.getObject(), options);
        }
    }

    @Override
    protected void addObjectDeleteActions(
        @NotNull DBRProgressMonitor monitor,
        @NotNull DBCExecutionContext executionContext,
        @NotNull List<DBEPersistAction> actions,
        @NotNull ObjectDeleteCommand command,
        @NotNull Map<String, Object> options
    ) {
        PostgreViewBase view = (PostgreViewBase) command.getObject();
        actions.add(
            new SQLDatabasePersistAction(
                "Drop view",
                "DROP " + view.getTableTypeName() +
                    " " + view.getFullyQualifiedName(DBPEvaluationContext.DDL) +
                    (CommonUtils.getOption(options, OPTION_DELETE_CASCADE) ? " CASCADE" : ""))
        );
    }

    protected void createOrReplaceViewQuery(
        @NotNull DBRProgressMonitor monitor,
        @NotNull List<DBEPersistAction> actions,
        @NotNull PostgreViewBase view,
        @NotNull Map<String, Object> options
    ) throws DBException {
        // Source may be empty if it wasn't yet read. Then it definitely wasn't changed.
        // The view's own statement only: CREATE OR REPLACE VIEW keeps the view's triggers, and creating them again fails
        String sql = view.getObjectDefinitionText(monitor, Map.of(OPTION_DDL_SKIP_TRIGGERS, true));
        if (!sql.toLowerCase(Locale.ENGLISH).contains("create")) {
            StringBuilder sqlBuf = new StringBuilder();
            sqlBuf.append("CREATE ");
            if (!(view instanceof PostgreMaterializedView)) {
                sqlBuf.append("OR REPLACE ");
            }
            sqlBuf.append(view.getTableTypeName()).append(" ").append(DBUtils.getObjectFullName(view, DBPEvaluationContext.DDL));
            appendViewDeclarationPrefix(monitor, sqlBuf, view);
            sqlBuf.append("\nAS ").append(sql);
            appendViewDeclarationPostfix(monitor, sqlBuf, view);
            sql = sqlBuf.toString();
        }
        actions.add(
            new SQLDatabasePersistAction("Create view", sql));
    }

    public void appendViewDeclarationPrefix(DBRProgressMonitor monitor, StringBuilder sqlBuf, PostgreViewBase view) throws DBException {
        String[] relOptions = view.getRelOptions();
        if (!ArrayUtils.isEmpty(relOptions)) {
            sqlBuf.append("\nWITH(").append(String.join(",", relOptions)).append(")");
        }
    }

    public void appendViewDeclarationPostfix(DBRProgressMonitor monitor, StringBuilder sqlBuf, PostgreViewBase view) {

    }

    /**
     * The views and materialized views whose query reads the view, as the server records it: the dependencies of their
     * {@code _RETURN} rule (pg_depend). Their other rules and their triggers do not count; the DDL of a list of tables and
     * views writes those after all tables and views.
     */
    @NotNull
    @Override
    public List<? extends DBSObject> getDependentObjectsList(@NotNull DBRProgressMonitor monitor, @NotNull DBSObject object) throws DBException {
        if (!(object instanceof PostgreTableBase view)) {
            return List.of();
        }
        // Schema and relation OIDs; the relations are looked up after the session is closed
        List<long[]> dependentIds = new ArrayList<>();
        try (JDBCSession session = DBUtils.openMetaSession(monitor, view, "Read the views that read " + view.getName())) {
            try (JDBCPreparedStatement dbStat = session.prepareStatement(
                "SELECT DISTINCT c.relnamespace, c.oid FROM pg_catalog.pg_depend d" +
                "\nJOIN pg_catalog.pg_rewrite rw ON rw.oid = d.objid AND rw.rulename = '_RETURN'" +
                "\nJOIN pg_catalog.pg_class c ON c.oid = rw.ev_class" +
                "\nWHERE d.classid = 'pg_catalog.pg_rewrite'::regclass AND d.refclassid = 'pg_catalog.pg_class'::regclass" +
                "\nAND d.refobjid = ? AND d.deptype = 'n' AND c.oid <> d.refobjid" +
                "\nORDER BY c.oid")) {
                dbStat.setLong(1, view.getObjectId());
                try (JDBCResultSet dbResult = dbStat.executeQuery()) {
                    while (dbResult.next()) {
                        dependentIds.add(new long[] {dbResult.getLong(1), dbResult.getLong(2)});
                    }
                }
            }
        } catch (SQLException e) {
            throw new DBDatabaseException(e, view.getDataSource());
        }
        List<PostgreTableBase> dependents = new ArrayList<>();
        for (long[] ids : dependentIds) {
            PostgreSchema schema = view.getDatabase().getSchema(monitor, ids[0]);
            PostgreTableBase dependent = schema == null ? null : schema.getTable(monitor, ids[1]);
            if (dependent != null) {
                dependents.add(dependent);
            }
        }
        return dependents;
    }

    @Override
    public void renameObject(@NotNull DBECommandContext commandContext, @NotNull PostgreTableBase object, @NotNull Map<String, Object> options, @NotNull String newName) throws DBException {
        processObjectRename(commandContext, object, options, newName);
    }

    @Override
    protected void addObjectRenameActions(@NotNull DBRProgressMonitor monitor, @NotNull DBCExecutionContext executionContext, @NotNull List<DBEPersistAction> actions, @NotNull ObjectRenameCommand command, @NotNull Map<String, Object> options) {
        PostgreViewBase view = (PostgreViewBase) command.getObject();
        String tableType;
        if (view.getDataSource().getServerType().supportsAlterTableForViewRename()) {
            tableType = "TABLE"; //$NON-NLS-1$
        } else {
            tableType = view.getTableTypeName();
        }
        actions.add(
            new SQLDatabasePersistAction(
                "Rename view",
                "ALTER " + tableType + " " + DBUtils.getQuotedIdentifier(view.getSchema()) //$NON-NLS-1$
                    + "." + view.getDataSource().getSQLDialect().getQuotedObjectName(command.getOldName()) +
                    " RENAME TO " + DBUtils.getQuotedIdentifier(view.getDataSource(), command.getNewName())) //$NON-NLS-1$
        );
    }

    @Override
    protected void addObjectExtraActions(@NotNull DBRProgressMonitor monitor, @NotNull DBCExecutionContext executionContext, @NotNull List<DBEPersistAction> actions, @NotNull NestedObjectCommand<PostgreTableBase, PropertyHandler> command, @NotNull Map<String, Object> options) {
        if (command.hasProperty(DBConstants.PROP_ID_DESCRIPTION)) {
            addCommentAction(actions, (PostgreViewBase) command.getObject());
        }
    }

    protected void addCommentAction(@NotNull List<DBEPersistAction> actions, @NotNull PostgreViewBase view) {
        actions.add(new SQLDatabasePersistAction(
            "Comment view",
            "COMMENT ON " + view.getTableTypeName() + " " + view.getFullyQualifiedName(DBPEvaluationContext.DDL) +
                " IS " + SQLUtils.quoteString(view, CommonUtils.notEmpty(view.getDescription()))));
    }

}

