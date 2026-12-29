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
package com.seizia.chromite.model.impl.sql.edit.struct;

import org.jkiss.code.NotNull;
import org.jkiss.code.Nullable;
import org.jkiss.dbeaver.DBException;
import com.seizia.chromite.model.DBPDataSource;
import com.seizia.chromite.model.DBPScriptObject;
import com.seizia.chromite.model.DBUtils;
import com.seizia.chromite.model.edit.DBEPersistAction;
import com.seizia.chromite.model.edit.DBERegistry;
import com.seizia.chromite.model.exec.DBCExecutionContext;
import com.seizia.chromite.model.impl.edit.SQLDatabasePersistAction;
import com.seizia.chromite.model.impl.edit.SQLDatabasePersistActionComment;
import com.seizia.chromite.model.impl.sql.edit.SQLObjectEditor;
import com.seizia.chromite.model.impl.sql.edit.SQLStructEditor;
import com.seizia.chromite.model.messages.ModelMessages;
import com.seizia.chromite.model.runtime.DBRProgressMonitor;
import com.seizia.chromite.model.sql.SQLDialect;
import com.seizia.chromite.model.sql.SQLUtils;
import com.seizia.chromite.model.struct.*;
import com.seizia.chromite.model.struct.rdb.*;
import com.seizia.chromite.runtime.DBWorkbench;
import com.seizia.chromite.utils.GeneralUtils;
import org.jkiss.utils.CommonUtils;

import java.util.*;

/**
 * JDBC table manager
 *
 * 설계: {@link #getTableDDL} reads the table's constraints, check constraints, foreign keys and indexes from the server, group
 * by group. Each group, and each index or foreign key whose own check reads the server, is caught on its own: a part that
 * can't be read is written as a one-line comment with the reason and the rest of the DDL follows, so the DDL shows what is
 * missing instead of looking complete. The columns of a key or foreign key that can't be read while its declaration is
 * written are not such a part: that error ({@link ColumnsReadException}) stops the DDL, also where foreign keys are written
 * one by one. An index whose columns can't be written is a comment of the same form, written by the index manager.
 *
 * 변경 이력:
 * - 2026-12-19 Chromite: a group or object of the table DDL that can't be read is a comment; the error was only logged and the
 *   group, or the objects after the failing one, were left out (defect 511, docs/chromite/table-ddl-read-errors.md).
 * - 2026-12-20 Chromite: the column read error of a foreign key written on its own stops the DDL instead of becoming its
 *   comment; the index manager writes its comment with the same part name (defect 514, docs/chromite/table-ddl-read-errors.md).
 * - 2026-12-20 Chromite: {@link #OPTION_STORAGE_SOURCE}, the saved table whose storage a new table takes. Schema Compare made a
 *   SQL Server table of a partitioned table without its partition scheme (defect 614, docs/chromite/schema-compare.md
 *   "새 테이블이 놓이는 곳").
 * - 2026-12-29 Chromite: a comment for each column, key and index that the table knows it is missing ({@link DBSPartiallyRead})
 *   (task 1083, docs/chromite/unread-table-parts.md).
 * - 2026-12-29 Chromite: {@link #getTableElement} and {@link #isIncludeColumnInDDL}: the period of a SQL Server temporal table and its
 *   hidden columns (task 1212, docs/chromite/mssql-schema-ddl.md "시스템 버전 관리 테이블").
 */
public abstract class SQLTableManager<OBJECT_TYPE extends DBSEntity, CONTAINER_TYPE extends DBSObjectContainer>
    extends SQLStructEditor<OBJECT_TYPE, CONTAINER_TYPE>
{

    public static final String BASE_TABLE_NAME = "NewTable"; //$NON-NLS-1$
    public static final String BASE_VIEW_NAME = "NewView"; //$NON-NLS-1$
    public static final String BASE_MATERIALIZED_VIEW_NAME = "NewMView"; //$NON-NLS-1$
    /**
     * Option of a new table's create statement: a saved table of the same database type whose storage the new table takes
     * (SQL Server: its filegroup or partition scheme). Set by tools that make a table like another (Schema Compare); a driver
     * that has no storage clause ignores it.
     */
    public static final String OPTION_STORAGE_SOURCE = "table.storageSource"; //$NON-NLS-1$

    // Names of the parts of the table DDL in the comment written when a part can't be read
    private static final String PART_CONSTRAINTS = "Constraints"; //$NON-NLS-1$
    private static final String PART_CHECK_CONSTRAINTS = "Check constraints"; //$NON-NLS-1$
    private static final String PART_FOREIGN_KEYS = "Foreign keys"; //$NON-NLS-1$
    private static final String PART_FOREIGN_KEY = "Foreign key"; //$NON-NLS-1$
    private static final String PART_INDEXES = "Indexes"; //$NON-NLS-1$
    // Also the index manager's comment for an index it can't write (SQLIndexManager)
    static final String PART_INDEX = "Index"; //$NON-NLS-1$

    @Override
    public long getMakerOptions(@NotNull DBPDataSource dataSource) {
        long options = FEATURE_EDITOR_ON_CREATE;
        {
            if (dataSource.getSQLDialect().supportsTableDropCascade()) {
                options |= FEATURE_DELETE_CASCADE;
            }
        }
        return options;
    }

    protected String beginCreateTableStatement(
        @NotNull DBRProgressMonitor monitor,
        @NotNull OBJECT_TYPE table,
        @NotNull String tableName,
        @NotNull Map<String, Object> options) throws DBException {

        String queryPart = "CREATE " + getCreateTableType(table) + " " + tableName + " (";  //$NON-NLS-1$ //$NON-NLS-2$ //$NON-NLS-3$
        if (!isCompact(options)) {
            queryPart += GeneralUtils.getDefaultLineSeparator();
        }

        return queryPart;
    }

    protected boolean hasAttrDeclarations(OBJECT_TYPE table) {
        return true;
    }

    @Override
    protected void addStructObjectCreateActions(
        @NotNull DBRProgressMonitor monitor,
        @NotNull DBCExecutionContext executionContext,
        @NotNull List<DBEPersistAction> actions,
        @NotNull StructCreateCommand command,
        @NotNull Map<String, Object> options
    ) throws DBException {
        // Make options modifiable
        options = new HashMap<>(options);

        final OBJECT_TYPE table = command.getObject();
        final boolean isCompact = isCompact(options);


        final NestedObjectCommand<?, ?> tableProps = command.getObjectCommands().get(table);
        if (tableProps == null) {
            log.warn("Object change command not found"); //$NON-NLS-1$
            return;
        }
        final String tableName = DBUtils.getEntityScriptName(table, options);

        final SQLDialect sqlDialect = SQLUtils.getDialectFromObject(table);
        final String lineSeparator = GeneralUtils.getDefaultLineSeparator();
        StringBuilder createQuery = new StringBuilder(100);
        createQuery.append(beginCreateTableStatement(monitor, table, tableName, options));
        boolean hasNestedDeclarations = false;
        int lastComment = 0;
        final Collection<NestedObjectCommand> orderedCommands = getNestedOrderedCommands(command);
        for (NestedObjectCommand<?, ?> nestedCommand : orderedCommands) {
            if (nestedCommand.getObject() == table) {
                continue;
            }
            if (excludeFromDDL(nestedCommand, orderedCommands)) {
                continue;
            }
            options.put(DBPScriptObject.OPTION_COMPOSITE_OBJECT, table);
            String nestedDeclaration = nestedCommand.getNestedDeclaration(monitor, table, options);
            options.remove(DBPScriptObject.OPTION_COMPOSITE_OBJECT);
            if (!CommonUtils.isEmpty(nestedDeclaration)) {

                if (isCompact) {
                    int commentPos = SQLUtils.findLineCommentPos(sqlDialect, nestedDeclaration, 0);
                    if (commentPos != -1) {
                        nestedDeclaration = nestedDeclaration.substring(0, commentPos - 1);
                    }
                }

                if (hasNestedDeclarations) {
                    if (!isCompact) {
                        // Check for embedded comment
                        lastComment = appendCommaBeforeLastComment(createQuery, sqlDialect, lastComment);
                        createQuery.append(lineSeparator);
                    } else {
                        createQuery.append(","); //$NON-NLS-1$
                    }
                }

                // Insert nested declaration
                if (!hasNestedDeclarations && !hasAttrDeclarations(table)) {
                    createQuery.append('(');
                    if (isCompact) {
                        createQuery.append(" ");
                    } else {
                        createQuery.append(lineSeparator).append('\t');
                    }
                } else {
                    createQuery.append(isCompact ? " " : "\t");
                }
                createQuery.append(nestedDeclaration); //$NON-NLS-1$
                hasNestedDeclarations = true;
            } else {
                // This command should be executed separately
                final DBEPersistAction[] nestedActions = nestedCommand.getPersistActions(monitor, executionContext, options);
                if (nestedActions != null) {
                    Collections.addAll(actions, nestedActions);
                }
            }
        }
        if (hasNestedDeclarations) {
            String element = getTableElement(monitor, table);
            if (element != null) {
                if (isCompact) {
                    createQuery.append(", "); //$NON-NLS-1$
                } else {
                    appendCommaBeforeLastComment(createQuery, sqlDialect, lastComment);
                    createQuery.append(lineSeparator).append('\t');
                }
                createQuery.append(element);
            }
        }
        if (hasAttrDeclarations(table) || hasNestedDeclarations) {
            if (!isCompact) {
                createQuery.append(lineSeparator);
            }
            createQuery.append(")"); //$NON-NLS-1$
        }
        appendTableModifiers(monitor, table, tableProps, createQuery, false, options);
        actions.add(0, new SQLDatabasePersistAction(ModelMessages.model_jdbc_create_new_table, createQuery.toString()));
    }

    /**
     * What CREATE TABLE has among the columns and keys that is no object of its own (the period of a SQL Server temporal table).
     */
    @Nullable
    protected String getTableElement(@NotNull DBRProgressMonitor monitor, @NotNull OBJECT_TYPE table) throws DBException {
        return null;
    }

    @Override
    protected boolean isIncludeChildObjectReference(
        @NotNull DBRProgressMonitor monitor,
        @NotNull DBSObject childObject
    ) throws DBException {
        if (childObject instanceof DBSTableIndex) {
            return isIncludeIndexInDDL(monitor, (DBSTableIndex) childObject);
        }
        return super.isIncludeChildObjectReference(monitor, childObject);
    }

    protected String getCreateTableType(OBJECT_TYPE table) {
        return DBUtils.isView(table) ? "VIEW" : "TABLE";//$NON-NLS-1$ //$NON-NLS-2$
    }

    protected String getDropTableType(OBJECT_TYPE table) {
        return getCreateTableType(table);
    }

    protected boolean excludeFromDDL(
        @NotNull NestedObjectCommand command,
        @NotNull Collection<NestedObjectCommand> orderedCommands
    ) {
        return false;
    }

    @Override
    protected void addObjectDeleteActions(
        @NotNull DBRProgressMonitor monitor,
        @NotNull DBCExecutionContext executionContext,
        @NotNull List<DBEPersistAction> actions,
        @NotNull ObjectDeleteCommand command,
        @NotNull Map<String, Object> options
    ) {
        OBJECT_TYPE object = command.getObject();
        final String tableName = DBUtils.getEntityScriptName(object, options);
        actions.add(
            new SQLDatabasePersistAction(
                ModelMessages.model_jdbc_drop_table,
                "DROP " + getDropTableType(object) +  //$NON-NLS-2$
                " " + tableName + //$NON-NLS-2$
                (!DBUtils.isView(object) && CommonUtils.getOption(options, OPTION_DELETE_CASCADE) ? " CASCADE" : "") //$NON-NLS-2$
            )
        );
    }

    protected void appendTableModifiers(
        @NotNull DBRProgressMonitor monitor,
        @NotNull OBJECT_TYPE table,
        @NotNull NestedObjectCommand tableProps,
        @NotNull StringBuilder ddl,
        boolean alter,
        @NotNull Map<String, Object> options
    ) throws DBException {

    }

    @NotNull
    protected String getBaseObjectName() {
        return BASE_TABLE_NAME;
    }

    @NotNull
    public DBEPersistAction[] getTableDDL(
        @NotNull DBRProgressMonitor monitor,
        @NotNull OBJECT_TYPE table,
        @NotNull Map<String, Object> options
    ) throws DBException {

        List<DBEPersistAction> actions = new ArrayList<>();

        final DBERegistry editorsRegistry = DBWorkbench.getPlatform().getEditorsRegistry();
        SQLObjectEditor<DBSEntityAttribute, OBJECT_TYPE> tcm = getObjectEditor(editorsRegistry, DBSEntityAttribute.class);
        /*
         * FIXME: We have a pretty major problem with inheritance and managers
         * FIXME: we search for constraint manager by class which is also a parent
         * FIXME: for indexes and foreign keys this may lead to incorrect manager provided for key
         * Temporary workaround - provide primary key before indexes and foreign keys in getChildTypes
         */
        SQLObjectEditor<DBSEntityConstraint, OBJECT_TYPE> pkm = getObjectEditor(editorsRegistry, DBSEntityConstraint.class);
        SQLObjectEditor<DBSTableForeignKey, OBJECT_TYPE> fkm = getObjectEditor(editorsRegistry, DBSTableForeignKey.class);
        SQLObjectEditor<DBSTableIndex, OBJECT_TYPE> im = getObjectEditor(editorsRegistry, DBSTableIndex.class);
        SQLObjectEditor<DBSTableCheckConstraint, OBJECT_TYPE> ccm = getObjectEditor(editorsRegistry, DBSTableCheckConstraint.class);

        DBCExecutionContext executionContext = DBUtils.getDefaultContext(table, true);

        if (CommonUtils.getOption(options, DBPScriptObject.OPTION_DDL_ONLY_FOREIGN_KEYS)) {
            if (fkm != null) {
                // Create only foreign keys
                try {
                    for (DBSEntityAssociation foreignKey : CommonUtils.safeCollection(table.getAssociations(monitor))) {
                        if (!(foreignKey instanceof DBSTableForeignKey) ||
                            skipObject(foreignKey) ||
                            DBSPartiallyRead.isUnread(table, DBSPartiallyRead.Part.FOREIGN_KEY, foreignKey)) {
                            continue;
                        }
                        try {
                            DBEPersistAction[] cmdActions = fkm.makeCreateCommand((DBSTableForeignKey) foreignKey, options).getPersistActions(monitor, executionContext, options);
                            if (cmdActions != null) {
                                Collections.addAll(actions, cmdActions);
                            }
                        } catch (ColumnsReadException e) {
                            throw e;
                        } catch (DBException e) {
                            addReadError(actions, table, PART_FOREIGN_KEY + " " + foreignKey.getName(), e);
                        }
                    }
                } catch (ColumnsReadException e) {
                    throw e;
                } catch (DBException e) {
                    addReadError(actions, table, PART_FOREIGN_KEYS, e);
                }
                addUnreadParts(actions, table, Set.of(DBSPartiallyRead.Part.FOREIGN_KEY));
            }
            return actions.toArray(new DBEPersistAction[0]);
        }

        if (table.isPersisted() &&
            isIncludeDropInDDL(table) &&
            !CommonUtils.getOption(options, DBPScriptObject.OPTION_SKIP_DROPS)
        ) {
            actions.add(new SQLDatabasePersistActionComment(table.getDataSource(), "Drop table"));
            for (DBEPersistAction delAction : new ObjectDeleteCommand(table, ModelMessages.model_jdbc_delete_object).getPersistActions(monitor, executionContext, options)) {
                String script = delAction.getScript();
                String delimiter = SQLUtils.getScriptLineDelimiter(SQLUtils.getDialectFromObject(table));
                if (!script.endsWith(delimiter)) {
                    script += delimiter;
                }
                actions.add(
                    new SQLDatabasePersistActionComment(
                        table.getDataSource(),
                        script));
            }
        }

        StructCreateCommand command = makeCreateCommand(table, options);
        if (tcm != null) {
            // Aggregate nested column, constraint and index commands
            for (DBSEntityAttribute column : CommonUtils.safeCollection(table.getAttributes(monitor))) {
                if (!isIncludeColumnInDDL(column)) {
                    // Do not include hidden (pseudo?) and inherited columns in DDL
                    continue;
                }
                command.aggregateCommand(tcm.makeCreateCommand(column, options));
            }
        }
        // The comments of the parts that can't be read go before the table's statements: keys, check constraints and foreign
        // keys are declared inside CREATE TABLE, where a statement-level comment can't stand
        if (pkm != null && !CommonUtils.getOption(options, DBPScriptObject.OPTION_SKIP_UNIQUE_KEYS)) {
            try {
                for (DBSEntityConstraint constraint : CommonUtils.safeCollection(table.getConstraints(monitor))) {
                    if (!isIncludeConstraintInDDL(monitor, constraint)
                        || DBSPartiallyRead.isUnread(table, DBSPartiallyRead.Part.CONSTRAINT, constraint)) {
                        continue;
                    }
                    command.aggregateCommand(pkm.makeCreateCommand(constraint, options));
                }
            } catch (DBException e) {
                addReadError(actions, table, PART_CONSTRAINTS, e);
            }
        }
        if (ccm != null) {
            try {
                if (table instanceof DBSCheckConstraintContainer) {
                    for (DBSTableCheckConstraint constraint : CommonUtils.safeCollection(((DBSCheckConstraintContainer)table).getCheckConstraints(monitor))) {
                        if (skipObject(constraint)) {
                            continue;
                        }
                        command.aggregateCommand(ccm.makeCreateCommand(constraint, options));
                    }
                }
            } catch (DBException e) {
                addReadError(actions, table, PART_CHECK_CONSTRAINTS, e);
            }
        }
        if (fkm != null && !CommonUtils.getOption(options, DBPScriptObject.OPTION_DDL_SKIP_FOREIGN_KEYS)) {
            try {
                for (DBSEntityAssociation foreignKey : CommonUtils.safeCollection(table.getAssociations(monitor))) {
                    if (!(foreignKey instanceof DBSTableForeignKey) || skipObject(foreignKey)
                        || DBSPartiallyRead.isUnread(table, DBSPartiallyRead.Part.FOREIGN_KEY, foreignKey)) {
                        continue;
                    }
                    command.aggregateCommand(fkm.makeCreateCommand((DBSTableForeignKey) foreignKey, options));
                }
            } catch (DBException e) {
                addReadError(actions, table, PART_FOREIGN_KEYS, e);
            }
        }
        if (im != null && table instanceof DBSTable && !CommonUtils.getOption(options, DBPScriptObject.OPTION_SKIP_INDEXES)) {
            try {
                for (DBSTableIndex index : CommonUtils.safeCollection(((DBSTable)table).getIndexes(monitor))) {
                    // Deciding whether an index is in the DDL may read the server (its key constraints): only that index is missing
                    try {
                        if (!isIncludeIndexInDDL(monitor, index)
                            || DBSPartiallyRead.isUnread(table, DBSPartiallyRead.Part.INDEX, index)) {
                            continue;
                        }
                    } catch (DBException e) {
                        addReadError(actions, table, PART_INDEX + " " + index.getName(), e);
                        continue;
                    }
                    command.aggregateCommand(im.makeCreateCommand(index, options));
                }
            } catch (DBException e) {
                addReadError(actions, table, PART_INDEXES, e);
            }
        }
        Set<DBSPartiallyRead.Part> parts = EnumSet.allOf(DBSPartiallyRead.Part.class);
        if (CommonUtils.getOption(options, DBPScriptObject.OPTION_SKIP_UNIQUE_KEYS)) {
            parts.remove(DBSPartiallyRead.Part.CONSTRAINT);
        }
        if (CommonUtils.getOption(options, DBPScriptObject.OPTION_DDL_SKIP_FOREIGN_KEYS)) {
            parts.remove(DBSPartiallyRead.Part.FOREIGN_KEY);
        }
        if (CommonUtils.getOption(options, DBPScriptObject.OPTION_SKIP_INDEXES)) {
            parts.remove(DBSPartiallyRead.Part.INDEX);
        }
        addUnreadParts(actions, table, parts);
        addExtraDDLCommands(monitor, table, options, command);
        Collections.addAll(actions, command.getPersistActions(monitor, executionContext, options));

        return actions.toArray(new DBEPersistAction[0]);
    }

    private static void addReadError(
        @NotNull List<DBEPersistAction> actions,
        @NotNull DBSEntity table,
        @NotNull String part,
        @NotNull DBException error
    ) {
        log.debug("Can't read " + part + " of the table DDL", error);
        actions.add(SQLDatabasePersistActionComment.makeReadErrorComment(table.getDataSource(), part, error));
    }

    /**
     * Comments for the parts that the lists just read leave out, or have without all their columns: those have no statement.
     */
    private static void addUnreadParts(
        @NotNull List<DBEPersistAction> actions,
        @NotNull DBSEntity table,
        @NotNull Set<DBSPartiallyRead.Part> parts
    ) {
        for (DBSPartiallyRead.UnreadPart part : DBSPartiallyRead.of(table)) {
            if (parts.contains(part.part())) {
                addReadError(actions, table, part.part().getLabel() + " " + part.name(), new DBException(part.reason()));
            }
        }
    }

    private boolean skipObject(Object object) {
        return DBUtils.isHiddenObject(object) || DBUtils.isInheritedObject(object);
    }

    protected boolean isIncludeColumnInDDL(@NotNull DBSEntityAttribute column) {
        return !skipObject(column);
    }

    protected void addExtraDDLCommands(DBRProgressMonitor monitor, OBJECT_TYPE table, Map<String, Object> options, StructCreateCommand createCommand) {

    }

    protected boolean isIncludeConstraintInDDL(DBRProgressMonitor monitor, DBSEntityConstraint constraint) {
        return !skipObject(constraint);
    }

    protected boolean isIncludeIndexInDDL(DBRProgressMonitor monitor, DBSTableIndex index) throws DBException {
        return !DBUtils.isHiddenObject(index) && !DBUtils.isInheritedObject(index);
    }

    protected boolean isIncludeDropInDDL(@NotNull OBJECT_TYPE table) {
        return true;
    }

    public static boolean isCompact(Map<String, Object> options) {
        return Boolean.TRUE.equals(options.get(DBPScriptObject.OPTION_SCRIPT_FORMAT_COMPACT));
    }

    public static String getDelimiter(Map<String, Object> options) {
        return isCompact(options) ? " " : GeneralUtils.getDefaultLineSeparator();
    }

    /**
     * Inserts a comma before the inline comment of the preceding declaration (if needed).
     *
     * @param query       the current SQL buffer
     * @param dialect     the dialect providing the comment marker and the quoting rules
     * @param startFrom   the position from which to start searching for a comment
     * @return updated index to be used for the next comment insertion pass
     */
    public static int appendCommaBeforeLastComment(@NotNull StringBuilder query, @NotNull SQLDialect dialect, int startFrom) {
        int commentPos = SQLUtils.findLineCommentPos(dialect, query, startFrom);
        if (commentPos != -1) {
            int insertPos = commentPos;
            while (insertPos > 0 && Character.isWhitespace(query.charAt(insertPos - 1))) {
                insertPos--;
            }

            boolean hasCommaBefore = insertPos > 0 && query.charAt(insertPos - 1) == ',';

            if (!hasCommaBefore) {
                query.insert(insertPos, ","); //$NON-NLS-1$
            }

            // Resume at the buffer end so that the next search never starts inside this comment
            return query.length();
        } else {
            query.append(","); //$NON-NLS-1$
            return query.length();
        }
    }
}

