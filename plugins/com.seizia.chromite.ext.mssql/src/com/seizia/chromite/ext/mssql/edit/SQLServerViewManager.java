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
import com.seizia.chromite.ext.mssql.model.SQLServerTableIndex;
import com.seizia.chromite.ext.mssql.model.SQLServerTableIndexColumn;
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
import com.seizia.chromite.model.impl.edit.SQLDatabasePersistActionComment;
import com.seizia.chromite.model.impl.jdbc.cache.JDBCCompositeCache;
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
 * <p>
 * 수정의 {@code ALTER VIEW}({@link #getAlterViewActions})는 인덱스된 뷰의 인덱스와 그 설명을 서버가 모두 지운다. 그래서 글이 실행 전에 보이는 그대로
 * 인덱스를 다시 만든다: {@code ALTER VIEW} 다음에 그렇다고 알리는 주석과, 뷰의 DDL과 같은 인덱스 글({@code SQLServerView.getIndexActions},
 * 클러스터형 먼저, 설명 포함)을 인덱스마다 한 동작(쿼리 창의 한 배치)으로 쓴다. 인덱스는 지금 서버의 것을 읽는다(그 사이 더한 인덱스도 지워지므로).
 * 새 정의에 {@code WITH SCHEMABINDING}이 없으면 인덱스를 만들 수 없어(1939) 쓰지 않고, {@code ALTER VIEW} 앞에 몇 개가 지워지는지 경고 주석을 쓴다.
 *
 * 변경 이력:
 * - 2026-11-29 Chromite: 명령 옵션 {@link DBPScriptObject#OPTION_SKIP_DEFAULTS_RESTORE}이면 끝의 {@code USE <기본 DB>}를 넣지 않음
 *   (docs/chromite/swing-sql-editor-session-ui.md "주 세션을 옮기던 명령: 개체의 DB/스키마에서 여는 창")
 * - 2026-12-20 Chromite: 뷰를 읽는 뷰를 알림({@link DBEObjectWithDependencies}). 여러 뷰의 DDL이 고른 순서·캐시 순서로 나와, 읽는 뷰보다 먼저
 *   나온 뷰에서 스크립트가 실패했다(결함 533, docs/chromite/table-list-ddl.md)
 * - 2026-12-20 Chromite: 인덱스된 뷰의 {@code ALTER VIEW} 뒤에 그 인덱스(와 설명)를 다시 만듦, 스키마 바인딩이 없는 새 정의는 경고 주석.
 *   전에는 수정이 알리지 않고 뷰의 인덱스와 그 설명을 모두 잃었고, {@code NOEXPAND}로 읽는 뷰가 8171로 실패했다
 *   (결함 596, docs/chromite/mssql-schema-ddl.md "인덱스된 뷰의 수정")
 * - 2026-12-27 Chromite: {@code USE} 쌍을 준비 문장과 마무리 문장으로. 가운데 문장이 실패하거나 취소돼도 함께 쓰는 세션이 기본 DB로 돌아옴
 *   (작업 842, docs/chromite/swing-table-designer.md "세션을 되돌리는 문장")
 */
public class SQLServerViewManager extends SQLServerBaseTableManager<SQLServerView> implements DBEObjectWithDependencies {

    private static final String INDEXES_RECREATED = "ALTER VIEW drops the view's indexes: they are created again below"; //$NON-NLS-1$
    private static final String INDEXES_DROPPED =
        "WARNING: the view's %d %s will be dropped: ALTER VIEW drops them, and without WITH SCHEMABINDING they can't be created again"; //$NON-NLS-1$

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
        SQLServerView view = command.getObject();
        createOrReplaceViewQuery(executionContext, actions, view, List.of(new SQLDatabasePersistAction("Create view", view.getDDL())), options);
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
            SQLServerView view = command.getObject();
            createOrReplaceViewQuery(executionContext, actionList, view, getAlterViewActions(monitor, view), options);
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
        SQLServerView view = command.getObject();
        createOrReplaceViewQuery(executionContext, actions, view, List.of(new SQLDatabasePersistAction("Drop view",
            "DROP VIEW " + view.getFullyQualifiedName(DBPEvaluationContext.DDL))), options); //$NON-NLS-2$
    }

    /**
     * The view's statements in the view's database: between a switch to it and back to the context's default database when
     * that is another one.
     */
    private void createOrReplaceViewQuery(
        @NotNull DBCExecutionContext executionContext,
        @NotNull List<DBEPersistAction> actions,
        @NotNull SQLServerView view,
        @NotNull List<DBEPersistAction> statements,
        @NotNull Map<String, Object> options
    ) {
        SQLServerDatabase procDatabase = view.getContainer().getDatabase();
        SQLServerDatabase defaultDatabase = ((SQLServerExecutionContext)executionContext).getDefaultCatalog();
        boolean addUse = defaultDatabase != null && procDatabase != null && defaultDatabase != procDatabase;
        if (addUse) {
            actions.add(new SQLDatabasePersistAction("Set current database", "USE " + DBUtils.getQuotedIdentifier(procDatabase), DBEPersistAction.ActionType.INITIALIZER)); //$NON-NLS-2$
        }

        actions.addAll(statements);

        if (addUse && !CommonUtils.getOption(options, DBPScriptObject.OPTION_SKIP_DEFAULTS_RESTORE)) {
            actions.add(new SQLDatabasePersistAction("Set current database ", "USE " + DBUtils.getQuotedIdentifier(defaultDatabase), DBEPersistAction.ActionType.FINALIZER)); //$NON-NLS-2$
        }
    }

    /**
     * {@code ALTER VIEW} with the view's definition, and what it does to the view's indexes in the text shown before it runs:
     * the server drops every index of an indexed view, with the indexes' descriptions. They follow the statement as the
     * view's DDL writes them, one action each (a batch of its own in the query window), after a comment that says why. A
     * definition without {@code WITH SCHEMABINDING} can't have an index: then a warning comment before the statement says
     * how many are dropped, and no index follows.
     */
    @NotNull
    private List<DBEPersistAction> getAlterViewActions(@NotNull DBRProgressMonitor monitor, @NotNull SQLServerView view) throws DBException {
        String definition = view.getDDL();
        List<DBEPersistAction> actions = new ArrayList<>();
        List<DBEPersistAction> indexActions = List.of();
        if (view.isPersisted()) {
            // The server's indexes now: one made since the list was read would be dropped too
            JDBCCompositeCache<SQLServerSchema, SQLServerTableBase, SQLServerTableIndex, SQLServerTableIndexColumn> indexCache =
                view.getContainer().getIndexCache();
            indexCache.clearObjectCache(view);
            // ALTER VIEW drops the descriptions with the indexes
            indexActions = view.getIndexActions(monitor, Map.of(DBPScriptObject.OPTION_INCLUDE_COMMENTS, true));
        }
        boolean createIndexes = !indexActions.isEmpty() && isSchemaBound(CommonUtils.notEmpty(definition));
        if (!indexActions.isEmpty() && !createIndexes) {
            actions.add(new SQLDatabasePersistActionComment(view.getDataSource(),
                String.format(INDEXES_DROPPED, indexActions.size(), indexActions.size() == 1 ? "index" : "indexes"))); //$NON-NLS-1$ //$NON-NLS-2$
        }
        actions.add(new SQLDatabasePersistAction("Alter view", SQLServerUtils.changeCreateToAlterDDL(view.getDataSource(), definition)));
        if (createIndexes) {
            actions.add(new SQLDatabasePersistActionComment(view.getDataSource(), INDEXES_RECREATED));
            actions.addAll(indexActions);
        }
        return actions;
    }

    /**
     * Whether a {@code CREATE}/{@code ALTER VIEW} text declares {@code WITH SCHEMABINDING}: the word after {@code WITH} in the
     * header, between {@code VIEW} and the {@code AS} of the query. Comments (block comments nest in T-SQL), quoted names,
     * strings and the column list are skipped, so a name or a comment with these words does not count.
     */
    private static boolean isSchemaBound(@NotNull String definition) {
        boolean afterView = false;
        boolean afterWith = false;
        int depth = 0;
        int length = definition.length();
        int i = 0;
        while (i < length) {
            char c = definition.charAt(i);
            char next = i + 1 < length ? definition.charAt(i + 1) : 0;
            if (c == '-' && next == '-') {
                int end = definition.indexOf('\n', i);
                i = end < 0 ? length : end + 1;
            } else if (c == '/' && next == '*') {
                int nesting = 1;
                i += 2;
                while (i < length && nesting > 0) {
                    if (definition.startsWith("/*", i)) {
                        nesting++;
                        i += 2;
                    } else if (definition.startsWith("*/", i)) {
                        nesting--;
                        i += 2;
                    } else {
                        i++;
                    }
                }
            } else if (c == '[' || c == '"' || c == '\'') {
                // A quoted name or a string; a doubled closing quote is part of it
                char close = c == '[' ? ']' : c;
                i++;
                while (i < length) {
                    if (definition.charAt(i) == close) {
                        if (i + 1 < length && definition.charAt(i + 1) == close) {
                            i += 2;
                            continue;
                        }
                        i++;
                        break;
                    }
                    i++;
                }
            } else if (c == '(') {
                depth++;
                i++;
            } else if (c == ')') {
                depth--;
                i++;
            } else if (Character.isLetter(c) || c == '_' || c == '@' || c == '#') {
                int start = i;
                while (i < length && (Character.isLetterOrDigit(definition.charAt(i)) || "_@#$".indexOf(definition.charAt(i)) >= 0)) {
                    i++;
                }
                String word = definition.substring(start, i);
                if (depth != 0) {
                    continue;
                }
                if (!afterView) {
                    afterView = word.equalsIgnoreCase("VIEW"); //$NON-NLS-1$
                } else if (word.equalsIgnoreCase("AS")) { //$NON-NLS-1$
                    return false;
                } else if (word.equalsIgnoreCase("WITH")) { //$NON-NLS-1$
                    afterWith = true;
                } else if (afterWith && word.equalsIgnoreCase("SCHEMABINDING")) { //$NON-NLS-1$
                    return true;
                }
            } else {
                i++;
            }
        }
        return false;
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
