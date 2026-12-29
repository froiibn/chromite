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

import org.eclipse.osgi.util.NLS;
import org.jkiss.code.NotNull;
import org.jkiss.code.Nullable;
import org.jkiss.dbeaver.DBException;
import com.seizia.chromite.ext.mssql.SQLServerMessages;
import com.seizia.chromite.ext.mssql.model.*;
import com.seizia.chromite.model.DBConstants;
import com.seizia.chromite.model.DBPEvaluationContext;
import com.seizia.chromite.model.DBUtils;
import com.seizia.chromite.model.edit.DBECommandContext;
import com.seizia.chromite.model.edit.DBEPersistAction;
import com.seizia.chromite.model.exec.DBCExecutionContext;
import com.seizia.chromite.model.impl.edit.SQLDatabasePersistAction;
import com.seizia.chromite.model.impl.edit.SQLDatabasePersistActionComment;
import com.seizia.chromite.model.impl.sql.edit.SQLObjectEditor;
import com.seizia.chromite.model.messages.ModelMessages;
import com.seizia.chromite.model.runtime.DBRProgressMonitor;
import com.seizia.chromite.model.struct.DBSEntityAttribute;
import com.seizia.chromite.model.struct.DBSEntityConstraint;
import com.seizia.chromite.model.struct.DBSEntityConstraintType;
import com.seizia.chromite.model.struct.DBSObject;
import com.seizia.chromite.model.struct.rdb.DBSIndexType;
import com.seizia.chromite.model.struct.rdb.DBSTableIndex;
import org.jkiss.utils.CommonUtils;

import java.util.ArrayList;
import java.util.Collection;
import java.util.List;
import java.util.Map;

/**
 * SQLServer table manager
 *
 * 설계: the check constraints of the table DDL are written by the generic table DDL ({@code SQLTableManager.getTableDDL}),
 * which reads them as one part and writes a comment when they can't be read. This manager adds no second reading of them.
 * A partitioned table is written on its partition scheme ({@code ON [ps]([column])}, its heap's or clustered index's data
 * space); the text of a table on a filegroup has no {@code ON}, as before, and runs on the default filegroup. A new table
 * made like a saved one ({@code SQLTableManager#OPTION_STORAGE_SOURCE}, Schema Compare) is written where that one is: its
 * partition scheme, or its filegroup with {@code TEXTIMAGE_ON} where its large values are elsewhere. The separate
 * {@code CREATE INDEX} statements start with the clustered index, so that no nonclustered index is built on the heap first,
 * and end with the secondary XML indexes, which are made on a primary XML index.
 *
 * 변경 이력:
 * - 2026-12-20 Chromite: removed {@code addExtraDDLCommands}, which read the check constraints again and only logged a read
 *   error. It was never called: its raw {@code StructCreateCommand} parameter did not override the generic method, and the
 *   generic DDL already aggregates the same check constraints (defect 516, docs/chromite/table-ddl-read-errors.md).
 * - 2026-12-20 Chromite: the DDL of a partitioned table ends with {@code ON} its partition scheme and partitioning column; it
 *   was created as a table that is not partitioned. Removed the commented-out tablespace code of {@code appendTableModifiers}
 *   (task 597, docs/chromite/mssql-schema-ddl.md "파티션").
 * - 2026-12-20 Chromite: the clustered index is written before the other indexes ({@link #getNestedOrderedCommands}). They
 *   were in name order: a nonclustered index named before it was built on the heap and built again by the clustered index
 *   (defect 610, docs/chromite/mssql-schema-ddl.md "인덱스의 순서").
 * - 2026-12-20 Chromite: the secondary XML indexes are written after the other indexes ({@link #getNestedOrderedCommands}).
 *   In name order one named before its primary XML index came first and failed (defect 611,
 *   docs/chromite/mssql-schema-ddl.md "XML·공간·columnstore 인덱스").
 * - 2026-12-20 Chromite: a new table made like a saved one ({@code SQLTableManager#OPTION_STORAGE_SOURCE}) is written on that
 *   one's partition scheme or filegroup and {@code TEXTIMAGE_ON}. Schema Compare made a partitioned table unpartitioned, so
 *   its partition-aligned clustered columnstore index failed with 35316 (defect 614, docs/chromite/mssql-schema-ddl.md "파티션").
 * - 2026-12-29 Chromite: a temporal table has its period, hidden period columns too, and in the DDL its versioning. It was written
 *   as an ordinary table without a word (task 1212, docs/chromite/mssql-schema-ddl.md "시스템 버전 관리 테이블").
 * - 2026-12-29 Chromite: a comment for a column whose XML schema collection can't be read or isn't in the target (task 1076,
 *   docs/chromite/mssql-schema-ddl.md "열의 성질").
 * - 2026-12-29 Chromite: the compression of a table without a clustered index is in its {@code WITH} (task 1064,
 *   docs/chromite/mssql-schema-ddl.md "인덱스와 키의 옵션").
 * - 2026-12-29 Chromite: 서버의 이름은 따옴표로 싸인 것처럼 보여도 다시 쌈. 다른 객체를 가리켰다 (작업 869 PR 2,
 *   docs/chromite/model-fixes.md "따옴표로 싸인 것처럼 보이는 이름")
 * - 2026-12-29 Chromite: a memory-optimized table is written as one, with its indexes inside. It was written as a table on disk
 *   without a word, a {@code SCHEMA_ONLY} one too (task 1270, docs/chromite/mssql-schema-ddl.md "메모리 최적화 테이블").
 */
public class SQLServerTableManager extends SQLServerBaseTableManager<SQLServerTableBase> {

    // What can't be read, in the error that stops the declaration
    private static final String PARTITION_SCHEME = "partition scheme"; //$NON-NLS-1$
    private static final String HEAP_OPTIONS = "table options"; //$NON-NLS-1$

    private static final Class<? extends DBSObject>[] CHILD_TYPES = CommonUtils.array(
        SQLServerTableColumn.class,
        SQLServerTableUniqueKey.class,
        SQLServerTableForeignKey.class,
        SQLServerTableIndex.class,
        SQLServerTableCheckConstraint.class,
        SQLServerExtendedProperty.class
        );

    @Override
    protected SQLServerTable createDatabaseObject(
        @NotNull DBRProgressMonitor monitor,
        @NotNull DBECommandContext context,
        @NotNull Object container,
        @Nullable Object copyFrom,
        @NotNull Map<String, Object> options
    ) {
        SQLServerSchema schema = (SQLServerSchema) container;
        SQLServerTable table = new SQLServerTable(schema);
        setNewObjectName(monitor, schema, table);
        return table; //$NON-NLS-1$
    }

    @Override
    protected void addObjectModifyActions(
        @NotNull DBRProgressMonitor monitor,
        @NotNull DBCExecutionContext executionContext,
        @NotNull List<DBEPersistAction> actionList,
        @NotNull ObjectChangeCommand command,
        @NotNull Map<String, Object> options) {
        if (command.getProperties().size() > 1 || !command.hasProperty(DBConstants.PROP_ID_DESCRIPTION)) {
            StringBuilder query = new StringBuilder("ALTER TABLE "); //$NON-NLS-1$
            query.append(command.getObject().getFullyQualifiedName(DBPEvaluationContext.DDL)).append(" "); //$NON-NLS-1$
            appendTableModifiers(monitor, command.getObject(), command, query, true, options);
            actionList.add(new SQLDatabasePersistAction(query.toString()));
        }
    }

    @Override
    protected void appendTableModifiers(
        @NotNull DBRProgressMonitor monitor,
        @NotNull SQLServerTableBase table,
        @NotNull NestedObjectCommand tableProps,
        @NotNull StringBuilder ddl,
        boolean alter,
        @NotNull Map<String, Object> options) {
        if (alter || !(table instanceof SQLServerTable sqlServerTable)) {
            return;
        }
        appendDataSpace(monitor, sqlServerTable, ddl, options);
        List<String> tableOptions = getHeapOptions(monitor, sqlServerTable, options);
        if (table.isPersisted() && sqlServerTable.getMemoryDurability() != null) {
            tableOptions.add("MEMORY_OPTIMIZED = ON"); //$NON-NLS-1$
            tableOptions.add("DURABILITY = " + sqlServerTable.getMemoryDurability()); //$NON-NLS-1$
        }
        // A new table made like a saved one gets its versioning later: that needs the primary key
        if (table.isPersisted()) {
            addSystemVersioning(sqlServerTable, tableOptions);
        }
        if (!tableOptions.isEmpty()) {
            ddl.append(" WITH (").append(String.join(", ", tableOptions)).append(")"); //$NON-NLS-1$ //$NON-NLS-2$ //$NON-NLS-3$
        }
    }

    /**
     * {@code WITH (SYSTEM_VERSIONING = ON (HISTORY_TABLE = …))}: the server makes the history table, or takes one that is there.
     * One it named itself gets such a name again where the DDL runs, as does one that can't be read, which gets a comment
     * ({@link #addHistoryTableComment}): the right to read a table doesn't include its history table.
     */
    private static void addSystemVersioning(@NotNull SQLServerTable table, @NotNull List<String> tableOptions) {
        List<String> arguments = new ArrayList<>();
        try {
            SQLServerTable.SystemVersioning versioning = table.getSystemVersioning();
            if (versioning == null) {
                return;
            }
            if (!versioning.systemNamed()) {
                arguments.add("HISTORY_TABLE = " + table.getDataSource().getSQLDialect().getQuotedObjectName(versioning.schema()) //$NON-NLS-1$
                    + "." + table.getDataSource().getSQLDialect().getQuotedObjectName(versioning.table())); //$NON-NLS-1$
            }
        } catch (DBException e) {
            // addHistoryTableComment says it
        }
        if (table.getHistoryRetention() != null) {
            arguments.add("HISTORY_RETENTION_PERIOD = " + table.getHistoryRetention()); //$NON-NLS-1$
        }
        tableOptions.add("SYSTEM_VERSIONING = ON" //$NON-NLS-1$
            + (arguments.isEmpty() ? "" : " (" + String.join(", ", arguments) + ")")); //$NON-NLS-1$ //$NON-NLS-2$ //$NON-NLS-3$ //$NON-NLS-4$
    }

    /**
     * The options of the table's heap, or of the heap of the saved table that a new one is made like. None when a clustered
     * index holds the rows: they are written with that index.
     */
    @NotNull
    private static List<String> getHeapOptions(
        @NotNull DBRProgressMonitor monitor,
        @NotNull SQLServerTable table,
        @NotNull Map<String, Object> options
    ) {
        SQLServerTable saved = table.isPersisted() ? table
            : options.get(OPTION_STORAGE_SOURCE) instanceof SQLServerTable source && source.isPersisted() ? source : null;
        List<String> tableOptions = new ArrayList<>();
        if (saved != null) {
            try {
                SQLServerIndexOptions heap = saved.getIndexOptions(monitor, 0);
                if (heap != null) {
                    tableOptions.addAll(heap.getDeclarationOptions(options));
                }
            } catch (DBException e) {
                throw SQLObjectEditor.ColumnsReadException.carry(HEAP_OPTIONS, saved, e);
            }
        }
        return tableOptions;
    }

    /**
     * Says that the DDL of a saved table doesn't name its history table because the server doesn't show it.
     */
    private static void addHistoryTableComment(@NotNull List<DBEPersistAction> actions, @NotNull SQLServerTable table) {
        try {
            table.getSystemVersioning();
        } catch (DBException e) {
            actions.add(new SQLDatabasePersistActionComment(table.getDataSource(), NLS.bind(SQLServerMessages.table_history_unread, table.getName())));
        }
    }

    /**
     * Says that the DDL of a memory-optimized table lacks the number of buckets of a hash index, without which it doesn't run. (The
     * server takes no description for these indexes.)
     */
    private static void addUnreadBucketCountComments(
        @NotNull DBRProgressMonitor monitor,
        @NotNull List<DBEPersistAction> actions,
        @NotNull SQLServerTable table
    ) throws DBException {
        for (SQLServerTableIndex index : CommonUtils.safeCollection(table.getIndexes(monitor))) {
            if (index.isBucketCountUnread(monitor)) {
                actions.add(new SQLDatabasePersistActionComment(
                    table.getDataSource(), NLS.bind(SQLServerMessages.index_bucket_count_unread, index.getName())));
            }
        }
    }

    @Nullable
    @Override
    protected String getTableElement(@NotNull DBRProgressMonitor monitor, @NotNull SQLServerTableBase table) throws DBException {
        SQLServerTableColumn start = null;
        SQLServerTableColumn end = null;
        for (SQLServerTableColumn column : CommonUtils.safeCollection(table.getAttributes(monitor))) {
            if (column.isPeriodStart()) {
                start = column;
            } else if (column.isPeriodEnd()) {
                end = column;
            }
        }
        return start == null || end == null ? null
            : "PERIOD FOR SYSTEM_TIME (" + DBUtils.getQuotedIdentifier(start) + ", " + DBUtils.getQuotedIdentifier(end) + ")"; //$NON-NLS-1$ //$NON-NLS-2$ //$NON-NLS-3$
    }

    @Override
    protected boolean isIncludeColumnInDDL(@NotNull DBSEntityAttribute column) {
        return super.isIncludeColumnInDDL(column) || column instanceof SQLServerTableColumn tableColumn && tableColumn.getPeriodClause() != null;
    }

    private static void appendDataSpace(
        @NotNull DBRProgressMonitor monitor,
        @NotNull SQLServerTable sqlServerTable,
        @NotNull StringBuilder ddl,
        @NotNull Map<String, Object> options
    ) {
        // A saved table's own DDL places it only on a partition scheme. A new table made like a saved one (Schema Compare)
        // goes where that one is, a filegroup too: the database's default filegroup may be another
        boolean copy = !sqlServerTable.isPersisted();
        SQLServerTable placed = sqlServerTable;
        if (copy) {
            placed = options.get(OPTION_STORAGE_SOURCE) instanceof SQLServerTable source && source.isPersisted() ? source : null;
            if (placed == null) {
                return;
            }
        }
        try {
            SQLServerTable.DataSpace dataSpace = placed.getTableDataSpace(monitor);
            if (dataSpace == null || !copy && !dataSpace.partitionScheme()) {
                return;
            }
            ddl.append(" ON ").append(dataSpace.clause()); //$NON-NLS-1$
            // Large values are where the rows are unless TEXTIMAGE_ON put them elsewhere; a partition scheme takes them along
            SQLServerTable.DataSpace lobSpace = copy && !dataSpace.partitionScheme() ? placed.getLobDataSpace(monitor) : null;
            if (lobSpace != null && !lobSpace.equals(dataSpace)) {
                ddl.append(" TEXTIMAGE_ON ").append(lobSpace.clause()); //$NON-NLS-1$
            }
        } catch (DBException e) {
            // Without it the table would look complete and be created elsewhere (without partitions): the declaration stops instead
            throw SQLObjectEditor.ColumnsReadException.carry(PARTITION_SCHEME, placed, e);
        }
    }

    @Override
    protected void addObjectDeleteActions(@NotNull DBRProgressMonitor monitor, @NotNull DBCExecutionContext executionContext, @NotNull List<DBEPersistAction> actions, @NotNull ObjectDeleteCommand command, @NotNull Map<String, Object> options)
    {
        SQLServerTableBase object = command.getObject();
        actions.add(
            new SQLDatabasePersistAction(
                ModelMessages.model_jdbc_drop_table,
                "DROP " + getCreateTableType(object) +  //$NON-NLS-2$
                    " " + object.getFullyQualifiedName(DBPEvaluationContext.DDL) +
                    (!object.isView() && CommonUtils.getOption(options, OPTION_DELETE_CASCADE) ? " CASCADE CONSTRAINTS" : "")
            )
        );
    }

    @NotNull
    @Override
    public Class<? extends DBSObject>[] getChildTypes()
    {
        return CHILD_TYPES;
    }

    @Override
    public void renameObject(@NotNull DBECommandContext commandContext, @NotNull SQLServerTableBase object, @NotNull Map<String, Object> options, @NotNull String newName) throws DBException
    {
        processObjectRename(commandContext, object, options, newName);
    }

    /**
     * The table's statements in the generic order, except that the clustered index comes before the other indexes (as SSMS
     * writes it): a nonclustered index made first is built on the heap and built again when the clustered index is made.
     * The other indexes keep their order (by name), except that the secondary XML indexes come last: each is made on a
     * primary XML index, which must be there first. A key's clustered index is declared by the key inside
     * {@code CREATE TABLE}, before every index, and is not among them ({@link #isIncludeIndexInDDL}); so is the clustered
     * primary key that an XML or spatial index needs.
     */
    @NotNull
    @Override
    protected Collection<NestedObjectCommand> getNestedOrderedCommands(@NotNull StructCreateCommand structCommand) {
        List<NestedObjectCommand> commands = new ArrayList<>(super.getNestedOrderedCommands(structCommand));
        // The generic order puts the indexes together: the clustered one moves to the place of the first
        int firstIndex = -1;
        List<NestedObjectCommand> clustered = new ArrayList<>();
        for (int i = 0; i < commands.size(); i++) {
            if (commands.get(i).getObject() instanceof SQLServerTableIndex index) {
                if (firstIndex < 0) {
                    firstIndex = i;
                }
                if (DBSIndexType.CLUSTERED.equals(index.getIndexType())) {
                    clustered.add(commands.get(i));
                }
            }
        }
        if (!clustered.isEmpty()) {
            commands.removeAll(clustered);
            commands.addAll(firstIndex, clustered);
        }
        // A secondary XML index is made on its primary XML index: the secondary ones move after the last index
        int lastIndex = -1;
        List<NestedObjectCommand> secondaryXml = new ArrayList<>();
        for (int i = 0; i < commands.size(); i++) {
            if (commands.get(i).getObject() instanceof SQLServerTableIndex index) {
                lastIndex = i;
                if (index.isSecondaryXmlIndex()) {
                    secondaryXml.add(commands.get(i));
                }
            }
        }
        if (!secondaryXml.isEmpty()) {
            commands.removeAll(secondaryXml);
            commands.addAll(lastIndex + 1 - secondaryXml.size(), secondaryXml);
        }
        return commands;
    }

    @Override
    protected boolean isIncludeIndexInDDL(@NotNull DBRProgressMonitor monitor, @NotNull DBSTableIndex index) throws DBException {
        Collection<? extends DBSEntityConstraint> constraints = index.getTable().getConstraints(monitor);
        if (constraints.size() > 0 && index.isUnique()) {
            for (DBSEntityConstraint constraint : constraints) {
                if (constraint instanceof SQLServerTableUniqueKey
                    && constraint.getConstraintType() == DBSEntityConstraintType.UNIQUE_KEY
                    && ((SQLServerTableUniqueKey) constraint).getIndex() == index
                ) {
                   return false;
                }
            }
        }
        
        return !index.isPrimary() && super.isIncludeIndexInDDL(monitor, index);
    }

    @Override
    protected void addObjectExtraActions(
        @NotNull DBRProgressMonitor monitor,
        @NotNull DBCExecutionContext executionContext,
        @NotNull List<DBEPersistAction> actionList,
        @NotNull NestedObjectCommand<SQLServerTableBase, PropertyHandler> command,
        @NotNull Map<String, Object> options
    ) throws DBException {
        super.addObjectExtraActions(monitor, executionContext, actionList, command, options);
        SQLServerTableBase tableBase = command.getObject();
        if (tableBase.isPersisted() && tableBase instanceof SQLServerTable table) {
            addHistoryTableComment(actionList, table);
            if (table.getMemoryDurability() != null) {
                addUnreadBucketCountComments(monitor, actionList, table);
            }
        }
        for (SQLServerTableColumn column : CommonUtils.safeCollection(tableBase.getAttributes(monitor))) {
            SQLServerTableColumnManager.addLeftOutComments(monitor, actionList, column);
        }
        if (!tableBase.isPersisted()) {
            // Column comments for the newly created table
            for (SQLServerTableColumn column : CommonUtils.safeCollection(tableBase.getAttributes(monitor))) {
                if (!CommonUtils.isEmpty(column.getDescription())) {
                    SQLServerTableColumnManager.addColumnCommentAction(actionList, column, column.getDescription(), false);
                }
            }
        }
    }
}
