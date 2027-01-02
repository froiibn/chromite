/*
 * DBeaver - Universal Database Manager
 * Copyright (C) 2010-2026 DBeaver Corp and others
 * Modifications Copyright (C) 2026-2027 Chromite contributors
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
import com.seizia.chromite.DBDatabaseException;
import com.seizia.chromite.ext.mssql.SQLServerConstants;
import com.seizia.chromite.ext.mssql.model.*;
import com.seizia.chromite.model.DBPEvaluationContext;
import com.seizia.chromite.model.DBPScriptObject;
import com.seizia.chromite.model.DBUtils;
import com.seizia.chromite.model.edit.DBECommandContext;
import com.seizia.chromite.model.edit.DBEPersistAction;
import com.seizia.chromite.model.exec.DBCExecutionContext;
import com.seizia.chromite.model.impl.edit.DBECommandAbstract;
import com.seizia.chromite.model.impl.edit.SQLDatabasePersistAction;
import com.seizia.chromite.model.impl.edit.SQLDatabasePersistActionComment;
import com.seizia.chromite.model.impl.sql.edit.struct.SQLIndexManager;
import com.seizia.chromite.model.messages.ModelMessages;
import com.seizia.chromite.model.runtime.DBRProgressMonitor;
import com.seizia.chromite.model.struct.DBSObject;
import com.seizia.chromite.model.struct.cache.DBSObjectCache;
import com.seizia.chromite.model.struct.rdb.DBSIndexType;
import org.jkiss.utils.CommonUtils;

import java.sql.SQLException;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;
import java.util.stream.Stream;

/**
 * SQL Server index manager
 *
 * 설계: an index read from the database is written as the server's definition. When it can't be written (its definition
 * can't be read, or the definition is not there and the model has no key column or a column it does not know) its
 * statement is the comment {@code -- Index name: reason} of the generic index manager ({@code SQLIndexManager}), never a
 * statement without the definition's filter and options or with an empty column list: an index is a statement of its own
 * after {@code CREATE TABLE}, so the rest of the table DDL follows. Changing an index drops and creates it again, so there
 * it stops with the error instead. A new index (an editor) reads nothing and is written from the model as before.
 *
 * 변경 이력:
 * - 2026-12-20 Chromite: an index read from the database that can't be written is a comment, and its change stops before
 *   the drop; a definition read error was only logged and the index written from the model without its filter and options,
 *   a column the column list did not have failed with an internal error (defect 516, docs/chromite/table-ddl-read-errors.md).
 * - 2026-12-20 Chromite: with comments asked for ({@code OPTION_INCLUDE_COMMENTS}) the server's definition of an index is
 *   followed by the statement of its description (defect 580, docs/chromite/mssql-schema-ddl.md "설명").
 * - 2026-12-29 Chromite: the indexes of a memory-optimized table are in its {@code CREATE TABLE} ({@link #getNestedDeclaration}):
 *   the server doesn't make the table without one (task 1270, docs/chromite/mssql-schema-ddl.md "메모리 최적화 테이블").
 * - 2027-01-02 Chromite: an index that is made again for a changed property gets its description again (task 1484,
 *   docs/chromite/swing-object-properties.md "다시 만드는 객체의 설명").
 */
public class SQLServerIndexManager extends SQLIndexManager<SQLServerTableIndex, SQLServerTableBase> {

    // The comment of an index that can't be written has the generic index manager's form (SQLIndexManager,
    // SQLTableManager.PART_INDEX), whose constants are not visible to this bundle
    private static final String PART_INDEX = "Index"; //$NON-NLS-1$
    // What can't be read, in the error that stops the declaration of a table
    private static final String INDEX_DEFINITION = "definition"; //$NON-NLS-1$
    private static final String COLUMNS_NOT_READ = "no columns to write (columns not read yet; refresh the table)"; //$NON-NLS-1$

    @Nullable
    @Override
    public DBSObjectCache<? extends DBSObject, SQLServerTableIndex> getObjectsCache(SQLServerTableIndex object)
    {
        return object.getTable().getContainer().getIndexCache();
    }

    @Override
    protected SQLServerTableIndex createDatabaseObject(
        @NotNull DBRProgressMonitor monitor,
        @NotNull DBECommandContext context,
        @NotNull Object container,
        @Nullable Object from,
        @NotNull Map<String, Object> options
    ) {
        SQLServerTable table = (SQLServerTable) container;

        return new SQLServerTableIndex(
            table,
            true,
            false,
            null,
            DBSIndexType.UNKNOWN,
            null,
            false);
    }

    @Nullable
    @Override
    protected StringBuilder getNestedDeclaration(
        @NotNull DBRProgressMonitor monitor,
        @NotNull SQLServerTableBase owner,
        @NotNull DBECommandAbstract<SQLServerTableIndex> command,
        @NotNull Map<String, Object> options
    ) {
        SQLServerTableIndex index = command.getObject();
        if (!index.isPersisted() || !(owner instanceof SQLServerTable table) || table.getMemoryDurability() == null) {
            return super.getNestedDeclaration(monitor, owner, command, options);
        }
        try {
            return new StringBuilder(index.getTableElement(monitor, options));
        } catch (DBException e) {
            // Without the index the table can't be made, or is another one
            throw ColumnsReadException.carry(INDEX_DEFINITION, index, e);
        }
    }

    @Override
    protected void addObjectCreateActions(@NotNull DBRProgressMonitor monitor, @NotNull DBCExecutionContext executionContext, @NotNull List<DBEPersistAction> actions, @NotNull ObjectCreateCommand command, @NotNull Map<String, Object> options) {
        SQLServerTableIndex index = command.getObject();
        try {
            addIndexCreateActions(monitor, executionContext, actions, command, options);
        } catch (DBException e) {
            // Only an index read from the database gets here; the definition's error names only what was read, the
            // server's message and error number are its cause's
            DBException reason = e.getCause() instanceof SQLException sqlError
                ? new DBDatabaseException(sqlError, index.getDataSource())
                : e;
            actions.add(SQLDatabasePersistActionComment.makeReadErrorComment(
                index.getDataSource(), PART_INDEX + " " + index.getName(), reason));
        }
    }

    /**
     * The statement of the index: the server's definition of an index read from the database, else written from the model.
     *
     * @throws DBException when an index read from the database can't be written: its definition can't be read, or the
     *                     model has no key column for it or a column it does not know
     */
    private void addIndexCreateActions(
        @NotNull DBRProgressMonitor monitor,
        @NotNull DBCExecutionContext executionContext,
        @NotNull List<DBEPersistAction> actions,
        @NotNull ObjectCreateCommand command,
        @NotNull Map<String, Object> options
    ) throws DBException {
        SQLServerTableIndex index = command.getObject();
        SQLServerTableBase indexTable = index.getTable();
        if (indexTable instanceof SQLServerTableType) {
            return;
        }
        if (index.isPersisted()) {
            // The definition has what the model has not (a filter, the options, the storage): written from the model
            // instead, the index would look complete without them
            Object target = options.get(DBPScriptObject.OPTION_DDL_TARGET);
            String indexDDL = index.getObjectDefinitionText(monitor,
                target == null ? DBPScriptObject.EMPTY_OPTIONS : Map.of(DBPScriptObject.OPTION_DDL_TARGET, target));
            if (!CommonUtils.isEmpty(indexDDL)) {
                actions.add(
                    new SQLDatabasePersistAction(ModelMessages.model_jdbc_create_new_index, indexDDL)
                );
                if (!CommonUtils.isEmpty(index.getDescription()) && CommonUtils.getOption(options, DBPScriptObject.OPTION_INCLUDE_COMMENTS)) {
                    actions.add(new SQLDatabasePersistAction("Set index comment", index.getDescriptionStatement()));
                }
                return;
            }
        }
        DBSIndexType indexType = index.getIndexType();
        String sqlServerIndexType = null;
        if (indexType == DBSIndexType.CLUSTERED) {
            sqlServerIndexType = "CLUSTERED";
        } else if (indexType == SQLServerConstants.INDEX_TYPE_NON_CLUSTERED) {
            sqlServerIndexType = "NONCLUSTERED";
        }
        StringBuilder ddl = new StringBuilder();
        ddl.append("CREATE ");
        if (index.isUnique()) {
            ddl.append("UNIQUE ");
        }
        boolean columnStore = index.isColumnStore();
        if (sqlServerIndexType != null) {
            ddl.append(sqlServerIndexType).append(" ");
            if (columnStore) {
                ddl.append("COLUMNSTORE ");
            }
        }
        ddl.append("INDEX ").append(DBUtils.getQuotedIdentifier(index)).append(" ON ").append(indexTable.getFullyQualifiedName(DBPEvaluationContext.DDL));
        List<SQLServerTableIndexColumn> indexColumns = index.getAttributeReferences(monitor);
        if (columnStore && index.getIndexType() == DBSIndexType.CLUSTERED) {
            // Do not add columns list in this case, it will not work (SQL Error [35335] [S0001])
        } else if (indexColumns != null) {
            List<SQLServerTableIndexColumn> keyColumns = indexColumns.stream()
                .filter(x -> !x.isIncluded() || columnStore)
                .toList();
            List<SQLServerTableIndexColumn> includedColumns = columnStore ? List.of() : indexColumns.stream()
                .filter(SQLServerTableIndexColumn::isIncluded)
                .toList();
            // An index read from the database has key columns; a column the column list read before does not have (added
            // since) has no table column
            if (index.isPersisted() && (keyColumns.isEmpty()
                || Stream.concat(keyColumns.stream(), includedColumns.stream()).anyMatch(x -> x.getTableColumn() == null))) {
                throw new DBException(COLUMNS_NOT_READ);
            }
            ddl.append(keyColumns.stream()
                .map(DBUtils::getQuotedIdentifier)
                .collect(Collectors.joining(", ", " (", ")"))
            );

            if (!includedColumns.isEmpty()) {
                ddl.append(" INCLUDE (").append(includedColumns.stream()
                    .map(DBUtils::getQuotedIdentifier)
                    .collect(Collectors.joining(", "))).append(")");
            }
        } else if (index.isPersisted()) {
            throw new DBException(COLUMNS_NOT_READ);
        } else {
            super.addObjectCreateActions(monitor, executionContext, actions, command, options);
            return;
        }
        actions.add(
                new SQLDatabasePersistAction("Create new SQL Server index", ddl.toString())
        );
    }

    protected String getDropIndexPattern(SQLServerTableIndex index)
    {
        return "DROP INDEX " + DBUtils.getQuotedIdentifier(index) + " ON " + index.getTable().getFullyQualifiedName(DBPEvaluationContext.DDL);
    }


    @Override
    protected void addObjectModifyActions(
        @NotNull DBRProgressMonitor monitor,
        @NotNull DBCExecutionContext executionContext,
        @NotNull List<DBEPersistAction> actionList,
        @NotNull ObjectChangeCommand command,
        @NotNull Map<String, Object> options
    ) throws DBException {
        // Dropped and created again: an index that can't be written stops the change before the drop (its comment, as the
        // DDL has it, is skipped when saving and would leave the index dropped)
        List<DBEPersistAction> createActions = new ArrayList<>();
        // The description goes with the dropped index
        Map<String, Object> createOptions = new HashMap<>(options);
        createOptions.put(DBPScriptObject.OPTION_INCLUDE_COMMENTS, true);
        addIndexCreateActions(monitor, executionContext, createActions, makeCreateCommand(command.getObject(), createOptions), createOptions);
        addObjectDeleteActions(monitor, executionContext, actionList, new ObjectDeleteCommand(command.getObject(), command.getTitle()), options);
        actionList.addAll(createActions);
    }

}
