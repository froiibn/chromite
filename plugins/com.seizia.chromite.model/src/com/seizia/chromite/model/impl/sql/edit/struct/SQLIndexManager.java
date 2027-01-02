/*
 * DBeaver - Universal Database Manager
 * Copyright (C) 2010-2024 DBeaver Corp and others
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
package com.seizia.chromite.model.impl.sql.edit.struct;

import org.jkiss.code.NotNull;
import org.jkiss.dbeaver.DBException;
import com.seizia.chromite.model.DBPDataSource;
import com.seizia.chromite.model.DBPEvaluationContext;
import com.seizia.chromite.model.DBUtils;
import com.seizia.chromite.model.edit.DBEPersistAction;
import com.seizia.chromite.model.exec.DBCExecutionContext;
import com.seizia.chromite.model.impl.edit.SQLDatabasePersistAction;
import com.seizia.chromite.model.impl.edit.SQLDatabasePersistActionComment;
import com.seizia.chromite.model.impl.sql.edit.SQLObjectEditor;
import com.seizia.chromite.model.impl.struct.AbstractTable;
import com.seizia.chromite.model.impl.struct.AbstractTableIndex;
import com.seizia.chromite.model.messages.ModelMessages;
import com.seizia.chromite.model.runtime.DBRProgressMonitor;
import com.seizia.chromite.model.runtime.VoidProgressMonitor;
import com.seizia.chromite.model.struct.rdb.DBSTableIndexColumn;
import org.jkiss.utils.CommonUtils;

import java.util.List;
import java.util.Map;

/**
 * JDBC index manager
 *
 * 설계: an index read from the database whose columns can't be read (an error), or that has none, is written as a one-line
 * comment with the reason ({@code -- Index name: reason}) in place of its statement, never as an empty column list
 * ({@code CREATE INDEX … ()}), which fails when it is run. An index is a statement of its own after {@code CREATE TABLE}, so
 * the rest of the table DDL can follow; keys and foreign keys are declared inside {@code CREATE TABLE} and stop the DDL
 * instead ({@link ColumnsReadException}). Where the DDL of the index alone comes from here (the Agent's DDL tool for an
 * index that is not a script object) it is the same comment, which says what is missing and why; View DDL and Generate SQL
 * of an index node use the index's own definition text instead. An expression index of a driver whose model has no
 * expression columns (Firebird {@code COMPUTED BY} in the generic model) has no columns here too. A new index (an editor) is
 * not commented, as saving skips comments: a read error stops it.
 *
 * 변경 이력:
 * - 2026-12-20 Chromite: an index whose columns can't be read, or that has none, is a comment; the error was only logged and
 *   the column list left empty (defect 514, docs/chromite/table-ddl-read-errors.md)
 * - 2026-12-28 Chromite: the declaration of a saved index quotes its name as the server's (task 869, docs/chromite/model-fixes.md
 *   "따옴표로 싸인 것처럼 보이는 이름"). Writing the DDL no longer gives the index its quoted name: a saved index {@code My Idx}
 *   was shown as {@code "My Idx"} after its DDL was written once
 * - 2027-01-02 Chromite: {@link #appendIndexOptions}, for what a product writes after the columns: MySQL has the comment of the
 *   index there (task 1484, docs/chromite/swing-object-properties.md "다시 만드는 객체의 설명")
 */
public abstract class SQLIndexManager<OBJECT_TYPE extends AbstractTableIndex, TABLE_TYPE extends AbstractTable>
    extends SQLObjectEditor<OBJECT_TYPE, TABLE_TYPE>
{
    private static final String NO_COLUMNS = "no columns to write (an expression index, or columns not read yet; refresh the table)"; //$NON-NLS-1$

    @Override
    public long getMakerOptions(@NotNull DBPDataSource dataSource)
    {
        return FEATURE_EDITOR_ON_CREATE;
    }

    @Override
    protected void addObjectCreateActions(@NotNull DBRProgressMonitor monitor, @NotNull DBCExecutionContext executionContext, @NotNull List<DBEPersistAction> actions, @NotNull ObjectCreateCommand command, @NotNull Map<String, Object> options)
    {
        final TABLE_TYPE table = (TABLE_TYPE)command.getObject().getTable();
        final OBJECT_TYPE index = command.getObject();

        // Create index
        final String indexName = DBUtils.getQuotedIdentifier(index);
        final String tableName = DBUtils.getEntityScriptName(table, options);

        StringBuilder decl = new StringBuilder(40);
        decl.append("CREATE");
        appendIndexModifiers(index, decl);
        decl.append(" INDEX ").append(indexName); //$NON-NLS-1$
        appendIndexType(index, decl);
        decl.append(" ON ").append(tableName); //$NON-NLS-1$
        appendIndexTypeAfterOn(index, decl);
        decl.append(" ("); //$NON-NLS-1$
        boolean firstColumn = true;
        try {
            // Get columns using void monitor
            for (DBSTableIndexColumn indexColumn : CommonUtils.safeCollection(command.getObject().getAttributeReferences(new VoidProgressMonitor()))) {
                if (!firstColumn) decl.append(","); //$NON-NLS-1$
                firstColumn = false;
                decl.append(DBUtils.getQuotedIdentifier(indexColumn));
                appendIndexColumnModifiers(monitor, decl, indexColumn);
            }
        } catch (DBException e) {
            if (!index.isPersisted()) {
                throw ColumnsReadException.carry(ColumnsReadException.COLUMNS, index, e);
            }
            actions.add(SQLDatabasePersistActionComment.makeReadErrorComment(
                index.getDataSource(), SQLTableManager.PART_INDEX + " " + index.getName(), e));
            return;
        }
        // An index read from the database has columns: none means the model has none for it (an expression index) or a column
        // the cache does not have yet
        if (firstColumn && index.isPersisted()) {
            actions.add(new SQLDatabasePersistActionComment(
                index.getDataSource(), SQLTableManager.PART_INDEX + " " + index.getName() + ": " + NO_COLUMNS));
            return;
        }
        decl.append(")"); //$NON-NLS-1$
        appendIndexOptions(index, decl);

        actions.add(
            new SQLDatabasePersistAction(ModelMessages.model_jdbc_create_new_index, decl.toString())
        );
    }

    protected void appendIndexType(OBJECT_TYPE index, StringBuilder decl) {

    }

    protected void appendIndexTypeAfterOn(OBJECT_TYPE index, StringBuilder decl) {

    }

    protected void appendIndexModifiers(OBJECT_TYPE index, StringBuilder decl) {
        if (index.isUnique()) {
            decl.append(" UNIQUE");
        }
    }

    protected void appendIndexColumnModifiers(DBRProgressMonitor monitor, StringBuilder decl, DBSTableIndexColumn indexColumn) {
        if (!indexColumn.isAscending()) {
            decl.append(" DESC"); //$NON-NLS-1$
        }
    }

    protected void appendIndexOptions(OBJECT_TYPE index, StringBuilder decl) {

    }

    @Override
    protected void addObjectDeleteActions(@NotNull DBRProgressMonitor monitor, @NotNull DBCExecutionContext executionContext, @NotNull List<DBEPersistAction> actions, @NotNull ObjectDeleteCommand command, @NotNull Map<String, Object> options)
    {
        actions.add(
            new SQLDatabasePersistAction(
                ModelMessages.model_jdbc_drop_index,
                getDropIndexPattern(command.getObject())
                    .replace(PATTERN_ITEM_TABLE, DBUtils.getObjectFullName(command.getObject().getTable(), DBPEvaluationContext.DDL))
                    .replace(PATTERN_ITEM_INDEX, command.getObject().getFullyQualifiedName(DBPEvaluationContext.DDL))
                    .replace(PATTERN_ITEM_INDEX_SHORT, DBUtils.getQuotedIdentifier(command.getObject())))
        );
    }

    protected String getDropIndexPattern(OBJECT_TYPE index)
    {
        return "DROP INDEX " + PATTERN_ITEM_INDEX; //$NON-NLS-1$
    }


}

