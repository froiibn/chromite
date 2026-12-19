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
import com.seizia.chromite.ext.mssql.SQLServerUtils;
import com.seizia.chromite.ext.mssql.model.SQLServerDatabase;
import com.seizia.chromite.ext.mssql.model.SQLServerExecutionContext;
import com.seizia.chromite.ext.mssql.model.SQLServerSchema;
import com.seizia.chromite.ext.mssql.model.SQLServerTableBase;
import com.seizia.chromite.ext.mssql.model.SQLServerView;
import com.seizia.chromite.model.DBConstants;
import com.seizia.chromite.model.DBPEvaluationContext;
import com.seizia.chromite.model.DBPScriptObject;
import com.seizia.chromite.model.DBUtils;
import com.seizia.chromite.model.edit.DBECommandContext;
import com.seizia.chromite.model.edit.DBEObjectWithDependencies;
import com.seizia.chromite.model.edit.DBEPersistAction;
import com.seizia.chromite.model.exec.DBCException;
import com.seizia.chromite.model.exec.DBCExecutionContext;
import com.seizia.chromite.model.exec.jdbc.JDBCPreparedStatement;
import com.seizia.chromite.model.exec.jdbc.JDBCResultSet;
import com.seizia.chromite.model.exec.jdbc.JDBCSession;
import com.seizia.chromite.model.impl.edit.SQLDatabasePersistAction;
import com.seizia.chromite.model.impl.sql.edit.struct.SQLTableManager;
import com.seizia.chromite.model.preferences.DBPPropertyDescriptor;
import com.seizia.chromite.model.runtime.DBRProgressMonitor;
import com.seizia.chromite.model.struct.DBSObject;
import org.jkiss.utils.CommonUtils;

import java.sql.SQLException;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/**
 * SQLServerViewManager
 *
 * 설계: 뷰에 기대는 개체({@link #getDependentObjectsList})는 그 뷰를 읽는 같은 DB의 뷰다. 여러 뷰의 DDL({@code DBStructUtils.generateTableListDDL},
 * 스키마 DDL)이 뷰마다 그 뷰가 읽는 뷰 뒤에 쓰게 한다. 서버가 기록한 {@code sys.sql_expression_dependencies}에서 읽는다(Dependencies 폴더와 같은
 * 카탈로그). 스키마 없이 쓴 이름도, 읽히는 뷰를 지우고 다시 만든 뒤에도 서버가 물을 때 {@code referenced_id}를 채운다.
 *
 * 변경 이력:
 * - 2026-11-29 Chromite: 명령 옵션 {@link DBPScriptObject#OPTION_SKIP_DEFAULTS_RESTORE}이면 끝의 {@code USE <기본 DB>}를 넣지 않음
 *   (docs/chromite/swing-sql-editor-session-ui.md "주 세션을 옮기던 명령: 개체의 DB/스키마에서 여는 창")
 * - 2026-12-20 Chromite: 뷰를 읽는 뷰를 알림({@link DBEObjectWithDependencies}). 여러 뷰의 DDL이 고른 순서·캐시 순서로 나와, 읽는 뷰보다 먼저
 *   나온 뷰에서 스크립트가 실패했다(결함 533, docs/chromite/table-list-ddl.md)
 */
public class SQLServerViewManager extends SQLServerBaseTableManager<SQLServerView> implements DBEObjectWithDependencies {

    enum ViewAction {
        CREATE,
        ALTER,
        DROP
    }

    @NotNull
    @Override
    public Class<? extends DBSObject>[] getChildTypes() {
        return new Class[0];
    }

    @Override
    protected void validateObjectProperty(
        @NotNull SQLServerView object,
        @NotNull DBPPropertyDescriptor property,
        @Nullable Object value
    ) throws DBException {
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
    protected SQLServerView createDatabaseObject(
        @NotNull DBRProgressMonitor monitor,
        @NotNull DBECommandContext context,
        @NotNull Object container,
        @Nullable Object copyFrom,
        @NotNull Map<String, Object> options
    ) {
        SQLServerView newView = new SQLServerView((SQLServerSchema) container);
        setNewObjectName(monitor, (SQLServerSchema) container, newView);
        return newView;
    }

    @Override
    protected void addStructObjectCreateActions(
        @NotNull DBRProgressMonitor monitor,
        @NotNull DBCExecutionContext executionContext,
        @NotNull List<DBEPersistAction> actions,
        @NotNull StructCreateCommand command,
        @NotNull Map<String, Object> options
    ) {
        createOrReplaceViewQuery(monitor, executionContext, actions, command.getObject(), ViewAction.CREATE, options);
    }

    @Override
    protected void addObjectModifyActions(
        @NotNull DBRProgressMonitor monitor,
        @NotNull DBCExecutionContext executionContext,
        @NotNull List<DBEPersistAction> actionList,
        @NotNull ObjectChangeCommand command,
        @NotNull Map<String, Object> options
    ) throws DBException {
        if (command.getProperties().size() > 1 || !command.hasProperty(DBConstants.PROP_ID_DESCRIPTION)) {
            createOrReplaceViewQuery(monitor, executionContext, actionList, command.getObject(), ViewAction.ALTER, options);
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
        createOrReplaceViewQuery(monitor, executionContext, actions, command.getObject(), ViewAction.DROP, options);
    }

    private void createOrReplaceViewQuery(
        @NotNull DBRProgressMonitor monitor,
        @NotNull DBCExecutionContext executionContext,
        @NotNull List<DBEPersistAction> actions,
        @NotNull SQLServerView view,
        @NotNull ViewAction action,
        @NotNull Map<String, Object> options
    ) {
        SQLServerDatabase procDatabase = view.getContainer().getDatabase();
        SQLServerDatabase defaultDatabase = ((SQLServerExecutionContext)executionContext).getDefaultCatalog();
        boolean addUse = defaultDatabase != null && procDatabase != null && defaultDatabase != procDatabase;
        if (addUse) {
            actions.add(new SQLDatabasePersistAction("Set current database", "USE " + DBUtils.getQuotedIdentifier(procDatabase), false)); //$NON-NLS-2$
        }

        switch (action) {
            case CREATE:
                actions.add(new SQLDatabasePersistAction("Create view", view.getDDL()));
                break;
            case ALTER:
                actions.add(new SQLDatabasePersistAction("Alter view", SQLServerUtils.changeCreateToAlterDDL(view.getDataSource(), view.getDDL())));
                break;
            case DROP:
                actions.add(new SQLDatabasePersistAction("Drop view", "DROP VIEW " + view.getFullyQualifiedName(DBPEvaluationContext.DDL))); //$NON-NLS-2$
                break;
        }

        if (addUse && !CommonUtils.getOption(options, DBPScriptObject.OPTION_SKIP_DEFAULTS_RESTORE)) {
            actions.add(new SQLDatabasePersistAction("Set current database ", "USE " + DBUtils.getQuotedIdentifier(defaultDatabase), false)); //$NON-NLS-2$
        }
    }

    /**
     * The views of the view's database whose query reads it, as the server records it ({@code sys.sql_expression_dependencies}).
     * Views of other databases that read it are not in this database's catalog.
     */
    @NotNull
    @Override
    public List<? extends DBSObject> getDependentObjectsList(@NotNull DBRProgressMonitor monitor, @NotNull DBSObject object) throws DBException {
        if (!(object instanceof SQLServerView view) || view.getDatabase() == null) {
            return List.of();
        }
        SQLServerDatabase database = view.getDatabase();
        String dependencies = SQLServerUtils.getSystemTableName(database, "sql_expression_dependencies");
        String objects = SQLServerUtils.getSystemTableName(database, "objects");
        // Schema id and name of each view; the views are looked up after the session is closed
        List<Object[]> dependentNames = new ArrayList<>();
        try (JDBCSession session = DBUtils.openMetaSession(monitor, view, "Read the views that read " + view.getName())) {
            // referencing_class 1: an object or a column of it (one row per column it reads)
            try (JDBCPreparedStatement dbStat = session.prepareStatement(
                "SELECT DISTINCT o.schema_id, o.name FROM " + dependencies + " d\n" +
                "JOIN " + objects + " o ON o.object_id = d.referencing_id\n" +
                "WHERE d.referenced_id = ? AND d.referencing_class = 1 AND o.type = 'V' AND o.object_id <> d.referenced_id")) {
                dbStat.setLong(1, view.getObjectId());
                try (JDBCResultSet dbResult = dbStat.executeQuery()) {
                    while (dbResult.next()) {
                        dependentNames.add(new Object[] {dbResult.getLong(1), dbResult.getString(2)});
                    }
                }
            } catch (SQLException e) {
                throw new DBCException(e, session.getExecutionContext());
            }
        }
        List<SQLServerView> dependents = new ArrayList<>();
        for (Object[] names : dependentNames) {
            SQLServerSchema schema = database.getSchema(monitor, (Long) names[0]);
            SQLServerTableBase dependent = schema == null ? null : schema.getTable(monitor, (String) names[1]);
            if (dependent instanceof SQLServerView dependentView && dependentView != view) {
                dependents.add(dependentView);
            }
        }
        return dependents;
    }

    @Override
    public void renameObject(
        @NotNull DBECommandContext commandContext,
        @NotNull SQLServerView object,
        @NotNull Map<String, Object> options,
        @NotNull String newName
    ) throws DBException {
        processObjectRename(commandContext, object, options, newName);
    }


}
