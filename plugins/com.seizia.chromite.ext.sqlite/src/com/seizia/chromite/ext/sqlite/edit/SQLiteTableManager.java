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
package com.seizia.chromite.ext.sqlite.edit;

import org.eclipse.osgi.util.NLS;
import org.jkiss.code.NotNull;
import org.jkiss.code.Nullable;
import org.jkiss.dbeaver.DBException;
import com.seizia.chromite.DBDatabaseException;
import com.seizia.chromite.ext.generic.edit.GenericTableManager;
import com.seizia.chromite.ext.generic.model.*;
import com.seizia.chromite.ext.sqlite.internal.SQLiteMessages;
import com.seizia.chromite.ext.sqlite.model.SQLiteTable;
import com.seizia.chromite.ext.sqlite.model.SQLiteTableColumn;
import com.seizia.chromite.ext.sqlite.model.SQLiteTableForeignKey;
import com.seizia.chromite.model.DBPEvaluationContext;
import com.seizia.chromite.model.DBUtils;
import com.seizia.chromite.model.edit.*;
import com.seizia.chromite.model.exec.DBCExecutionContext;
import com.seizia.chromite.model.exec.DBCExecutionPurpose;
import com.seizia.chromite.model.exec.jdbc.JDBCSession;
import com.seizia.chromite.model.impl.edit.DBECommandAbstract;
import com.seizia.chromite.model.impl.edit.SQLDatabasePersistAction;
import com.seizia.chromite.model.impl.edit.SQLDatabasePersistActionComment;
import com.seizia.chromite.model.impl.jdbc.JDBCUtils;
import com.seizia.chromite.model.messages.ModelMessages;
import com.seizia.chromite.model.runtime.DBRProgressMonitor;
import com.seizia.chromite.model.sql.SQLUtils;
import com.seizia.chromite.model.struct.DBSEntityConstraint;
import com.seizia.chromite.model.struct.DBSEntityConstraintType;
import com.seizia.chromite.model.struct.DBSObject;
import com.seizia.chromite.runtime.DBWorkbench;
import org.jkiss.utils.CommonUtils;

import java.sql.SQLException;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;

/**
 * SQLite table manager
 * <p>
 * 설계: SQLite는 저장된 테이블의 외래 키를 ALTER TABLE로 더하거나 지울 수 없다. 그래서 외래 키 관리자는 테이블의 다시 만들기
 * 명령({@link TableRecreateCommand})에 그 변경을 넣고, 이 명령이 SQLite가 저장한 CREATE TABLE 글({@code sqlite_master.sql})에서
 * 그 외래 키 절만 고쳐 테이블을 다시 만든다. 모델에서 만든 CREATE TABLE에는 Generic 메타 모델이 읽지 않는 정의(CHECK, COLLATE,
 * 생성 열, ON CONFLICT, DEFERRABLE, WITHOUT ROWID)가 빠지고, 인덱스와 트리거는 테이블과 함께 지워지므로, 원래 글을 쓰고
 * 인덱스·트리거도 저장된 글로 다시 만든다. 열 삭제는 다시 만들지 않고 SQLite의 ALTER TABLE … DROP COLUMN을 쓴다
 * ({@link SQLiteTableColumnManager}).
 * <p>
 * 변경 이력:
 * - 2026-12-16 테이블 다시 만들기를 모델의 DDL 대신 저장된 CREATE TABLE 글로 하고 인덱스·트리거·AUTOINCREMENT 값을 다시 만듦, 외래 키 검사가
 *   켜져 있고 다른 테이블이 참조하면 거절, 한 테이블의 외래 키 변경을 한 다시 만들기로 모음, 명령을 집계기에서 일반 명령으로 바꿈
 *   (결함 430, docs/chromite/swing-table-designer.md "SQLite 테이블 다시 만들기")
 */
public class SQLiteTableManager extends GenericTableManager implements DBEObjectRenamer<GenericTableBase> {

    private static final Class<? extends DBSObject>[] CHILD_TYPES = CommonUtils.array(
        SQLiteTableColumn.class,
        GenericUniqueKey.class,
        SQLiteTableForeignKey.class,
        GenericTableIndex.class
    );

    @NotNull
    @Override
    public Class<? extends DBSObject>[] getChildTypes() {
        return CHILD_TYPES;
    }

    @Override
    protected void addObjectRenameActions(@NotNull DBRProgressMonitor monitor, @NotNull DBCExecutionContext executionContext, @NotNull List<DBEPersistAction> actions, @NotNull ObjectRenameCommand command, @NotNull Map<String, Object> options)
    {
        final GenericDataSource dataSource = command.getObject().getDataSource();
        actions.add(
            new SQLDatabasePersistAction(
                "Rename table",
                "ALTER TABLE " + (command.getObject().getSchema() != null ?
                                  DBUtils.getQuotedIdentifier(dataSource, command.getObject().getSchema().getName())
                                      + "." : "") + DBUtils.getQuotedIdentifier(dataSource, command.getOldName()) +//$NON-NLS-1$
                    " RENAME TO " + DBUtils.getQuotedIdentifier(dataSource, command.getNewName())) //$NON-NLS-1$
        );
    }

    /**
     * The statements that rebuild a saved table with its pending foreign key changes: the rows go to a temporary table,
     * the table is dropped and created again from its stored {@code CREATE TABLE} text with only those foreign key
     * clauses changed, the rows come back, and the indexes and triggers (dropped with the table) are created again
     * from their stored text. The AUTOINCREMENT counter (its {@code sqlite_sequence} row, deleted with the table) is
     * kept the same way. Views and other tables' triggers name the table and stay as they are.
     * <p>
     * Refused (no statement) when the stored text has no single clause of a deleted foreign key, and when foreign keys
     * are enforced and a table references this one: dropping it would run their ON DELETE actions (CASCADE deletes the
     * referencing rows), and the enforcement cannot be turned off inside the transaction the save runs in.
     */
    protected void addTableRecreateActions(@NotNull DBRProgressMonitor monitor, @NotNull DBCExecutionContext executionContext, @NotNull List<DBEPersistAction> actions, @NotNull TableRecreateCommand command, @NotNull Map<String, Object> options) throws DBException
    {
        final SQLiteTable table = command.getObject();
        final GenericDataSource dataSource = table.getDataSource();
        List<GenericTableForeignKey> deletedKeys = command.deletedKeys.stream()
            .filter(key -> key.isPersisted() && !command.createdKeys.contains(key))
            .toList();
        List<GenericTableForeignKey> createdKeys = command.createdKeys.stream()
            .filter(key -> !command.deletedKeys.contains(key))
            .toList();
        if (deletedKeys.isEmpty() && createdKeys.isEmpty()) {
            return;
        }
        final String tableName = table.getName();
        String definition;
        List<String> dependents;
        List<String> columns;
        boolean hasSequence;
        try (JDBCSession session = (JDBCSession) executionContext.openSession(monitor, DBCExecutionPurpose.META, "Read SQLite table definition")) {
            definition = JDBCUtils.queryString(session, "SELECT sql FROM sqlite_master WHERE type = 'table' AND name = ?", tableName);
            dependents = JDBCUtils.queryStrings(session,
                "SELECT sql FROM sqlite_master WHERE type IN ('index', 'trigger') AND tbl_name = ? COLLATE NOCASE AND sql IS NOT NULL"
                    + " ORDER BY type, rowid", tableName);
            // Generated columns (hidden 2 and 3) cannot be inserted: they are computed again from the stored text
            columns = JDBCUtils.queryStrings(session, "SELECT name FROM pragma_table_xinfo(?) WHERE hidden = 0 ORDER BY cid", tableName);
            if ("1".equals(JDBCUtils.queryString(session, "PRAGMA foreign_keys"))) {
                List<String> referencing = JDBCUtils.queryStrings(session,
                    "SELECT DISTINCT m.name FROM sqlite_master m, pragma_foreign_key_list(m.name) f"
                        + " WHERE m.type = 'table' AND f.\"table\" = ? COLLATE NOCASE ORDER BY m.name", tableName);
                if (!referencing.isEmpty()) {
                    throw new DBException(NLS.bind(SQLiteMessages.table_rebuild_referenced, tableName, String.join(", ", referencing)));
                }
            }
            hasSequence = JDBCUtils.queryString(session, "SELECT name FROM sqlite_master WHERE type = 'table' AND name = 'sqlite_sequence'") != null
                && JDBCUtils.queryString(session, "SELECT name FROM sqlite_sequence WHERE name = ?", tableName) != null;
        } catch (SQLException e) {
            throw new DBDatabaseException(e, dataSource);
        }
        SQLiteTableDefinition parsed = definition == null ? null : SQLiteTableDefinition.parse(definition);
        if (parsed == null || columns.isEmpty()) {
            throw new DBException(NLS.bind(SQLiteMessages.table_rebuild_unsupported, tableName));
        }
        String newDefinition = definition;
        for (GenericTableForeignKey key : deletedKeys) {
            List<String> keyColumns = new ArrayList<>();
            for (GenericTableForeignKeyColumnTable column : CommonUtils.safeCollection(key.getAttributeReferences(monitor))) {
                keyColumns.add(column.getAttribute().getName());
            }
            GenericTableBase refTable = key.getReferencedTable();
            SQLiteTableDefinition current = SQLiteTableDefinition.parse(newDefinition);
            String edited = current == null || refTable == null ? null : current.removeForeignKey(keyColumns, refTable.getName(), key.getName());
            if (edited == null) {
                throw new DBException(NLS.bind(SQLiteMessages.table_rebuild_key_not_found, tableName, key.getName()));
            }
            newDefinition = edited;
        }
        if (!createdKeys.isEmpty()) {
            if (!(DBWorkbench.getPlatform().getEditorsRegistry().getObjectManager(SQLiteTableForeignKey.class) instanceof SQLiteTableForeignKeyManager keyManager)) {
                throw new DBException("SQLite foreign key manager not found");
            }
            for (GenericTableForeignKey key : createdKeys) {
                SQLiteTableDefinition current = SQLiteTableDefinition.parse(newDefinition);
                if (current == null) {
                    throw new DBException(NLS.bind(SQLiteMessages.table_rebuild_unsupported, tableName));
                }
                newDefinition = current.addTableConstraint(keyManager.getTableConstraintDeclaration(monitor, key));
            }
        }

        String quotedTable = table.getFullyQualifiedName(DBPEvaluationContext.DDL);
        String rowsTable = "temp." + DBUtils.getQuotedIdentifier(dataSource, "chromite_rebuild_" + tableName);
        String sequenceTable = "temp." + DBUtils.getQuotedIdentifier(dataSource, "chromite_rebuild_" + tableName + "_seq");
        String nameLiteral = SQLUtils.quoteString(dataSource, tableName);
        String columnList = columns.stream()
            .map(column -> DBUtils.getQuotedIdentifier(dataSource, column))
            .collect(Collectors.joining(", "));

        actions.add(new SQLDatabasePersistActionComment(dataSource,
            "Rebuild " + tableName + " from its stored definition (SQLite changes foreign keys only with a new table)"));
        actions.add(new SQLDatabasePersistAction("Copy the rows",
            "CREATE TEMP TABLE " + rowsTable + " AS SELECT " + columnList + " FROM " + quotedTable));
        if (hasSequence) {
            actions.add(new SQLDatabasePersistAction("Keep the AUTOINCREMENT counter",
                "CREATE TEMP TABLE " + sequenceTable + " AS SELECT seq FROM sqlite_sequence WHERE name = " + nameLiteral));
        }
        actions.add(new SQLDatabasePersistAction("Drop the table", "DROP TABLE " + quotedTable));
        actions.add(new SQLDatabasePersistAction("Create the table", newDefinition));
        actions.add(new SQLDatabasePersistAction("Restore the rows",
            "INSERT INTO " + quotedTable + " (" + columnList + ") SELECT " + columnList + " FROM " + rowsTable));
        if (hasSequence) {
            actions.add(new SQLDatabasePersistAction("Restore the AUTOINCREMENT counter",
                "DELETE FROM sqlite_sequence WHERE name = " + nameLiteral));
            actions.add(new SQLDatabasePersistAction("Restore the AUTOINCREMENT counter",
                "INSERT INTO sqlite_sequence (name, seq) SELECT " + nameLiteral + ", seq FROM " + sequenceTable));
            actions.add(new SQLDatabasePersistAction("Drop the counter copy", "DROP TABLE " + sequenceTable));
        }
        actions.add(new SQLDatabasePersistAction("Drop the row copy", "DROP TABLE " + rowsTable));
        for (String dependent : dependents) {
            actions.add(new SQLDatabasePersistAction("Create the index or trigger again", dependent));
        }
    }

    @Override
    public void renameObject(@NotNull DBECommandContext commandContext, @NotNull GenericTableBase object, @NotNull Map<String, Object> options, @NotNull String newName) throws DBException {
        if (object.isView()) {
            throw new DBException("View rename is not supported");
        }
        processObjectRename(commandContext, object, options, newName);
    }

    @Override
    protected boolean isIncludeConstraintInDDL(DBRProgressMonitor monitor, DBSEntityConstraint constraint) {
        if (constraint.getConstraintType() == DBSEntityConstraintType.PRIMARY_KEY && constraint instanceof GenericUniqueKey key) {
			List<GenericTableConstraintColumn> columns = key.getAttributeReferences(monitor);
            if (columns.size() == 1 && columns.get(0).getAttribute().isAutoIncrement()) {
                return false;
            }
        }
        return super.isIncludeConstraintInDDL(monitor, constraint);
    }

    @Override
    protected boolean isIncludeDropInDDL(@NotNull GenericTableBase tableBase) {
        return false;
    }

    @Override
    protected void appendTableModifiers(
        @NotNull DBRProgressMonitor monitor,
        @NotNull GenericTableBase table,
        @NotNull NestedObjectCommand tableProps,
        @NotNull StringBuilder ddl,
        boolean alter,
        @NotNull Map<String, Object> options
    ) {
        if (table instanceof SQLiteTable sqliteTable && sqliteTable.isHasStrictTyping()) {
            ddl.append(" STRICT"); //$NON-NLS-1$
        }
    }

    /**
     * Adds a foreign key change of a saved table to the table's rebuild command in this context, creating the command
     * on the first change: all foreign key changes of one table go into one rebuild, made from the stored text.
     *
     * @param created true for a new foreign key, false for a deleted one
     */
    public void addRecreateCommand(@NotNull DBECommandContext commandContext, @NotNull SQLiteTable table, @NotNull DBECommand<?> sourceCommand,
                                   @NotNull GenericTableForeignKey foreignKey, boolean created) {
        TableRecreateCommand recreateCommand = null;
        for (DBECommand<?> command : commandContext.getFinalCommands()) {
            if (command instanceof TableRecreateCommand pending && pending.getObject() == table) {
                recreateCommand = pending;
            }
        }
        if (recreateCommand == null) {
            recreateCommand = new TableRecreateCommand(table, ModelMessages.model_jdbc_create_new_object);
            commandContext.addCommand(recreateCommand, new TableRecreateReflector(), true, sourceCommand);
        }
        (created ? recreateCommand.createdKeys : recreateCommand.deletedKeys).add(foreignKey);
    }

    /**
     * Rebuild of a saved table for its foreign key changes. Not a command aggregator (as the table's create command
     * is): an aggregator takes over the other commands of the context and would hide them from the save.
     */
    public class TableRecreateCommand extends DBECommandAbstract<SQLiteTable> {

        private final List<GenericTableForeignKey> createdKeys = new ArrayList<>();
        private final List<GenericTableForeignKey> deletedKeys = new ArrayList<>();

        public TableRecreateCommand(@NotNull SQLiteTable object, @NotNull String title)
        {
            super(object, title);
        }

        @Nullable
        @Override
        public DBEPersistAction[] getPersistActions(@NotNull DBRProgressMonitor monitor, @NotNull DBCExecutionContext executionContext, @NotNull Map<String, Object> options) throws DBException {
            List<DBEPersistAction> actions = new ArrayList<>();
            addTableRecreateActions(monitor, executionContext, actions, this, options);
            return actions.toArray(new DBEPersistAction[0]);
        }
    }

    public static class TableRecreateReflector implements DBECommandReflector<SQLiteTable, TableRecreateCommand> {

        @Override
        public void redoCommand(@NotNull TableRecreateCommand command) {
            DBUtils.fireObjectUpdate(command.getObject(), true);
        }

        @Override
        public void undoCommand(@NotNull TableRecreateCommand command) {
            DBUtils.fireObjectUpdate(command.getObject(), true);
        }
    }
}
