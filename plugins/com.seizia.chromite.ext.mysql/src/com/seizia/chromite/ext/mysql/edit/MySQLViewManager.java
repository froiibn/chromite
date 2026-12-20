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
package com.seizia.chromite.ext.mysql.edit;

import org.jkiss.code.NotNull;
import org.jkiss.code.Nullable;
import org.jkiss.dbeaver.DBException;
import com.seizia.chromite.ext.mysql.MySQLConstants;
import com.seizia.chromite.ext.mysql.model.MySQLCatalog;
import com.seizia.chromite.ext.mysql.model.MySQLDataSource;
import com.seizia.chromite.ext.mysql.model.MySQLTableBase;
import com.seizia.chromite.ext.mysql.model.MySQLView;
import com.seizia.chromite.model.DBPEvaluationContext;
import com.seizia.chromite.model.DBUtils;
import com.seizia.chromite.model.edit.DBECommandContext;
import com.seizia.chromite.model.edit.DBEObjectWithDependencies;
import com.seizia.chromite.model.edit.DBEPersistAction;
import com.seizia.chromite.model.exec.DBCException;
import com.seizia.chromite.model.exec.DBCExecutionContext;
import com.seizia.chromite.model.exec.DBCSession;
import com.seizia.chromite.model.exec.jdbc.JDBCPreparedStatement;
import com.seizia.chromite.model.exec.jdbc.JDBCResultSet;
import com.seizia.chromite.model.exec.jdbc.JDBCSession;
import com.seizia.chromite.model.impl.edit.SQLDatabasePersistAction;
import com.seizia.chromite.model.impl.sql.edit.struct.SQLTableManager;
import com.seizia.chromite.model.runtime.DBRProgressMonitor;
import com.seizia.chromite.model.sql.parser.SQLSemanticProcessor;
import com.seizia.chromite.model.struct.DBSObject;
import com.seizia.chromite.model.struct.cache.DBSObjectCache;
import com.seizia.chromite.utils.GeneralUtils;
import org.jkiss.utils.CommonUtils;

import java.sql.SQLException;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.regex.Matcher;

/**
 * MySQLViewManager
 *
 * 설계: the objects that depend on a view ({@link #getDependentObjectsList}) are the views whose query reads it, so that the
 * DDL of a list of views writes each after the views it reads ({@code DBStructUtils.generateTableListDDL}). MySQL 8.0.13 and
 * later record them in {@code information_schema.VIEW_TABLE_USAGE}. MariaDB and older MySQL record no view dependencies, so
 * they come from the query text the server stores ({@code information_schema.VIEWS.VIEW_DEFINITION}), where the server writes
 * every table and view the query reads as {@code `database`.`name`} ({@link #readsTableOrView}).
 * The CREATE/ALTER statement writes the check option clause once ({@link #createOrReplaceViewQuery}): the definition read
 * from the server already ends with it, and the Check Option property only replaces it when the two differ (a property edit).
 *
 * 변경 이력:
 * - 2026-12-20 Chromite: names the views that read a view ({@link DBEObjectWithDependencies}); the DDL of several views came in
 *   the order they were selected and failed when a view came before a view it reads (defect 533, docs/chromite/table-list-ddl.md).
 * - 2026-12-20 Chromite: the check option clause is written once. It was appended to a definition that already ended with it, so
 *   Modify and a Check Option property edit wrote {@code WITH … CHECK OPTION} twice (1064), and choosing NONE left the old clause
 *   (defect 543, docs/chromite/table-ddl-read-errors.md "MySQL·MariaDB 뷰의 확인 옵션").
 */
public class MySQLViewManager extends MySQLTableManager implements DBEObjectWithDependencies {

    @Nullable
    @Override
    public DBSObjectCache<MySQLCatalog, MySQLTableBase> getObjectsCache(MySQLTableBase object)
    {
        return object.getContainer().getTableCache();
    }

    @Override
    protected void validateObjectProperties(
        @NotNull DBRProgressMonitor monitor,
        @NotNull ObjectChangeCommand command,
        @NotNull Map<String, Object> options
    ) throws DBException {
        MySQLTableBase object = command.getObject();
        if (CommonUtils.isEmpty(object.getName())) {
            throw new DBException("View name cannot be empty");
        }
        if (CommonUtils.isEmpty(((MySQLView) object).getAdditionalInfo().getDefinition())) {
            throw new DBException("View definition cannot be empty");
        }
    }

    @NotNull
    @Override
    protected String getBaseObjectName() {
        return SQLTableManager.BASE_VIEW_NAME;
    }

    @Override
    protected MySQLView createDatabaseObject(
        @NotNull DBRProgressMonitor monitor,
        @NotNull DBECommandContext context,
        @NotNull Object container,
        @Nullable Object copyFrom,
        @NotNull Map<String, Object> options
    ) {
        MySQLCatalog catalog = (MySQLCatalog) container;
        MySQLView newView = new MySQLView(catalog);
        setNewObjectName(monitor, catalog, newView);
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
        createOrReplaceViewQuery(actions, (MySQLView) command.getObject());
    }

    @Override
    protected void addObjectModifyActions(@NotNull DBRProgressMonitor monitor, @NotNull DBCExecutionContext executionContext, @NotNull List<DBEPersistAction> actionList, @NotNull ObjectChangeCommand command, @NotNull Map<String, Object> options)
    {
        createOrReplaceViewQuery(actionList, (MySQLView) command.getObject());
    }

    @Override
    protected void addObjectDeleteActions(@NotNull DBRProgressMonitor monitor, @NotNull DBCExecutionContext executionContext, @NotNull List<DBEPersistAction> actions, @NotNull ObjectDeleteCommand command, @NotNull Map<String, Object> options)
    {
        actions.add(
            new SQLDatabasePersistAction("Drop view", "DROP VIEW " + command.getObject().getFullyQualifiedName(DBPEvaluationContext.DDL)) //$NON-NLS-2$
        );
    }

    /**
     * The views whose query reads the view, in any database: from {@code VIEW_TABLE_USAGE} where the server has it, otherwise
     * the views whose stored query text names the view ({@link #readsTableOrView}).
     */
    @NotNull
    @Override
    public List<? extends DBSObject> getDependentObjectsList(@NotNull DBRProgressMonitor monitor, @NotNull DBSObject object) throws DBException {
        if (!(object instanceof MySQLView view)) {
            return List.of();
        }
        MySQLDataSource dataSource = view.getDataSource();
        String catalogName = view.getContainer().getName();
        boolean viewTableUsage = dataSource.supportsViewTableUsage();
        // Database and name of each view; the views are looked up after the session is closed
        List<String[]> dependentNames = new ArrayList<>();
        try (JDBCSession session = DBUtils.openMetaSession(monitor, view, "Read the views that read " + view.getName())) {
            String sql = viewTableUsage
                ? "SELECT VIEW_SCHEMA, VIEW_NAME FROM " + MySQLConstants.META_TABLE_VIEW_TABLE_USAGE + " WHERE TABLE_SCHEMA=? AND TABLE_NAME=?"
                : "SELECT TABLE_SCHEMA, TABLE_NAME, VIEW_DEFINITION FROM " + MySQLConstants.META_TABLE_VIEWS + " WHERE LOCATE(?, VIEW_DEFINITION) > 0";
            try (JDBCPreparedStatement dbStat = session.prepareStatement(sql)) {
                if (viewTableUsage) {
                    dbStat.setString(1, catalogName);
                    dbStat.setString(2, view.getName());
                } else {
                    dbStat.setString(1, quoteName(catalogName) + "." + quoteName(view.getName()));
                }
                try (JDBCResultSet dbResult = dbStat.executeQuery()) {
                    while (dbResult.next()) {
                        if (viewTableUsage || readsTableOrView(dbResult.getString(3), catalogName, view.getName())) {
                            dependentNames.add(new String[] {dbResult.getString(1), dbResult.getString(2)});
                        }
                    }
                }
            } catch (SQLException e) {
                throw new DBCException(e, session.getExecutionContext());
            }
        }
        List<MySQLView> dependents = new ArrayList<>();
        for (String[] names : dependentNames) {
            MySQLCatalog catalog = dataSource.getCatalog(names[0]);
            MySQLTableBase dependent = catalog == null ? null : catalog.getTableCache().getObject(monitor, catalog, names[1]);
            if (dependent instanceof MySQLView dependentView && dependentView != view) {
                dependents.add(dependentView);
            }
        }
        return dependents;
    }

    @NotNull
    private static String quoteName(@NotNull String name) {
        return "`" + name.replace("`", "``") + "`";
    }

    /**
     * Whether a view's query text, as the server stores it, reads the table or view: outside string literals, the text has
     * the two quoted parts {@code `database`.`name`} and nothing joined to them by a dot. The server writes each table and view
     * of the query so. A column has three parts ({@code `database`.`table`.`column`}) or is written with its table's alias
     * ({@code `alias`.`column`}), which would only match with an alias named like the database and a column named like the
     * view. Names compare without case, as the server's {@code LOCATE} found them.
     */
    static boolean readsTableOrView(@Nullable String definition, @NotNull String catalogName, @NotNull String name) {
        if (definition == null) {
            return false;
        }
        int length = definition.length();
        List<String> parts = new ArrayList<>();
        int i = 0;
        while (i < length) {
            char c = definition.charAt(i);
            if (c == '`') {
                // A quoted name: a doubled backquote is one backquote of the name
                StringBuilder part = new StringBuilder();
                i++;
                while (i < length) {
                    char nameChar = definition.charAt(i++);
                    if (nameChar != '`') {
                        part.append(nameChar);
                    } else if (i < length && definition.charAt(i) == '`') {
                        part.append('`');
                        i++;
                    } else {
                        break;
                    }
                }
                parts.add(part.toString());
                if (i + 1 < length && definition.charAt(i) == '.' && definition.charAt(i + 1) == '`') {
                    i++;
                    continue;
                }
                if (parts.size() == 2 && parts.get(0).equalsIgnoreCase(catalogName) && parts.get(1).equalsIgnoreCase(name)) {
                    return true;
                }
                parts.clear();
            } else if (c == '\'' || c == '"') {
                // A string literal: a backslash escapes the next character, a doubled quote is one quote
                i++;
                while (i < length) {
                    char literalChar = definition.charAt(i++);
                    if (literalChar == '\\') {
                        i++;
                    } else if (literalChar == c) {
                        if (i < length && definition.charAt(i) == c) {
                            i++;
                        } else {
                            break;
                        }
                    }
                }
            } else {
                i++;
            }
        }
        return false;
    }

    private void createOrReplaceViewQuery(List<DBEPersistAction> actions, MySQLView view)
    {
        StringBuilder decl = new StringBuilder(200);
        final String lineSeparator = GeneralUtils.getDefaultLineSeparator();
        String viewDDL = view.getAdditionalInfo().getDefinition();
        if (viewDDL == null) {
            viewDDL = "";
        }
        
        if (!view.isPersisted() && SQLSemanticProcessor.isSelectQuery(view.getDataSource().getSQLDialect(), viewDDL)) {
            if (view.getDataSource().supportsAlterView()) {
                decl.append("CREATE");
            } else {
                decl.append("CREATE OR REPLACE");
            }
            decl.append(" VIEW ").append(view.getFullyQualifiedName(DBPEvaluationContext.DDL)).append(lineSeparator) //$NON-NLS-1$
                .append("AS "); //$NON-NLS-1$
        }

        // A definition read from the server already ends with its check option clause (SHOW CREATE VIEW's text): the property
        // decides the clause, so a clause that says the property's option is kept and any other is replaced. Without a
        // property value (a new view) the text stays as written
        final MySQLView.CheckOption checkOption = view.getAdditionalInfo().getCheckOption();
        if (checkOption != null) {
            String body = viewDDL.endsWith(";") ? viewDDL.substring(0, viewDDL.length() - 1) : viewDDL; //$NON-NLS-1$
            Matcher clause = MySQLView.CHECK_OPTION.matcher(body);
            boolean hasClause = clause.find();
            String option = checkOption.getDefinitionName();
            if (hasClause ? !clause.group(1).equalsIgnoreCase(option) : option != null) {
                if (hasClause) {
                    body = body.substring(0, clause.start());
                }
                viewDDL = option == null ? body : body + lineSeparator + "WITH " + option + " CHECK OPTION"; //$NON-NLS-1$ //$NON-NLS-2$
            }
        }
        decl.append(viewDDL);
        
        actions.add(new SQLDatabasePersistAction("Create view", decl.toString()) {
            @Override
            public void beforeExecute(@NotNull DBCSession session) throws DBCException {
                MySQLView schemaView;
                try {
                    schemaView = DBUtils.findObject(view.getParentObject().getViews(session.getProgressMonitor()), view.getName());
                } catch (DBException e) {
                    throw new DBCException(e, session.getExecutionContext());
                }
                if (schemaView != view) {
                    throw new DBCException("View with name '" + view.getName() + "' already exists. Choose another name");
                }
                super.beforeExecute(session);
            }
        });
    }

}

