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
import com.seizia.chromite.Log;
import com.seizia.chromite.ext.generic.edit.GenericTableColumnManager;
import com.seizia.chromite.ext.generic.model.GenericTableColumn;
import com.seizia.chromite.ext.sqlite.internal.SQLiteMessages;
import com.seizia.chromite.ext.sqlite.model.SQLiteAffinity;
import com.seizia.chromite.ext.sqlite.model.SQLiteDataSource;
import com.seizia.chromite.ext.sqlite.model.SQLiteTable;
import com.seizia.chromite.ext.sqlite.model.SQLiteTableColumn;
import com.seizia.chromite.model.DBPEvaluationContext;
import com.seizia.chromite.model.DBUtils;
import com.seizia.chromite.model.data.DBDAttributeBinding;
import com.seizia.chromite.model.edit.DBECommandContext;
import com.seizia.chromite.model.edit.DBEObjectRenamer;
import com.seizia.chromite.model.edit.DBEPersistAction;
import com.seizia.chromite.model.exec.DBCExecutionContext;
import com.seizia.chromite.model.impl.edit.DBECommandAbstract;
import com.seizia.chromite.model.impl.edit.SQLDatabasePersistAction;
import com.seizia.chromite.model.impl.edit.SQLDatabasePersistActionComment;
import com.seizia.chromite.model.impl.sql.edit.struct.SQLTableManager;
import com.seizia.chromite.model.messages.ModelMessages;
import com.seizia.chromite.model.runtime.DBRProgressMonitor;

import java.util.List;
import java.util.Map;

/**
 * SQLiteTableColumnManager
 * <p>
 * 설계: 저장된 테이블의 열 삭제는 SQLite의 ALTER TABLE … DROP COLUMN(3.35.0부터)으로 한다. 테이블을 다시 만들지 않으므로 열 말고는
 * 정의가 그대로 남는다. 그 열을 인덱스, 키, 외래 키, CHECK, 생성 열, 트리거, 뷰가 쓰면 SQLite가 이유와 함께 거절하고 아무것도
 * 바꾸지 않는다. 3.35.0보다 낮은 SQLite에는 문장을 만들지 않고 거절한다.
 * <p>
 * 형식 없는 열은 모델에서 ANY로 보이지만, STRICT가 아닌 테이블에서 SQLite의 {@code ANY}는 숫자로 보이는 글을 숫자로 바꾼다. 그래서 값을 그대로
 * 두는 열({@link SQLiteTableColumn#isKeepingValues})을 본뜬 새 열은 형식 없이 쓴다. 본뜬 열이 없으면 고른 형식을 그대로 쓴다.
 * <p>
 * 다른 SQLite DB의 열을 본떠 있는 테이블에 더하는 열(스키마 비교)은 그 열의 저장된 글로 쓴다: 모델에는 형식의 길이, CHECK, 생성 열의 식이 없다.
 * ALTER TABLE이 받지 않는 키는 글에서 뺀다. STORED 생성 열은 SQLite가 더하지 못하므로 문장 대신 주석을 쓴다.
 * <p>
 * 변경 이력:
 * - 2026-12-16 열 삭제를 테이블 다시 만들기(모델의 DDL로, CHECK·COLLATE·인덱스·트리거 등을 잃음) 대신 ALTER TABLE … DROP COLUMN으로 함
 *   (결함 430, docs/chromite/swing-table-designer.md "SQLite 테이블 다시 만들기")
 * - 2026-12-28 새 열의 COLLATE를 씀 (작업 884, docs/chromite/schema-compare.md "PostgreSQL과 SQLite의 열 정렬 규칙")
 * - 2026-12-28 형식 없는 열을 형식 없이 쓰고 그 기본값인 수를 따옴표 없이 씀: {@code '007'}이 7로 저장되었다 (작업 960,
 *   docs/chromite/sqlite-untyped-columns.md)
 * - 2026-12-28 본뜬 열의 저장된 글로 열을 더함 (작업 960, docs/chromite/schema-compare.md "SQLite의 저장된 정의")
 * - 2026-12-29 테이블의 열이 아닌 쿼리 결과의 열도 형식 없이 씀 (작업 1004, docs/chromite/sqlite-untyped-columns.md "쿼리 결과의 새 열")
 * - 2026-12-29 Chromite: 이름을 바꿀 때 옛 이름을 서버의 이름으로 쌈. 따옴표로 싸인 것처럼 보이는 이름은 다른 객체를 가리켰다 (작업 869 PR 2,
 *   docs/chromite/model-fixes.md "따옴표로 싸인 것처럼 보이는 이름")
 */
public class SQLiteTableColumnManager extends GenericTableColumnManager implements DBEObjectRenamer<GenericTableColumn> {

    private static final Log log = Log.getLog(SQLiteTableColumnManager.class);

    @Override
    public boolean canCreateObject(@NotNull Object container) {
        return true;
    }

    @NotNull
    @Override
    protected ColumnModifier[] getSupportedModifiers(
        GenericTableColumn column, Map<String, Object> options
    ) {
        return new ColumnModifier[]{
            sqliteDataTypeModifier, sqliteDefaultModifier, NotNullModifier, sqliteCollateModifier
        };
    }

    private final ColumnModifier<GenericTableColumn> sqliteDataTypeModifier = (monitor, column, sql, command) -> {
        boolean untyped = isAnyType(column) && column instanceof SQLiteTableColumn sqliteColumn && sqliteColumn.isKeepingValues()
            && !(column.getTable() instanceof SQLiteTable table && table.isHasStrictTyping());
        if (!untyped) {
            DataTypeModifier.appendModifier(monitor, column, sql, command);
        }
    };

    protected SQLiteDefaultModifier sqliteDefaultModifier = new SQLiteDefaultModifier();

    private final ColumnModifier<GenericTableColumn> sqliteCollateModifier = (monitor, column, sql, command) -> {
        String collation = column instanceof SQLiteTableColumn sqliteColumn ? sqliteColumn.getCollationName() : null;
        if (collation != null && !collation.equalsIgnoreCase(SQLiteTableColumn.COLLATION_BINARY)) {
            sql.append(" COLLATE ").append(DBUtils.getQuotedIdentifier(column.getDataSource(), collation));
        }
    };

    @Override
    protected GenericTableColumn createDatabaseObject(
        @NotNull DBRProgressMonitor monitor,
        @NotNull DBECommandContext context,
        @NotNull Object container,
        @Nullable Object copyFrom,
        @NotNull Map<String, Object> options
    ) throws DBException {
        GenericTableColumn column = super.createDatabaseObject(monitor, context, container, copyFrom, options);
        if (column instanceof SQLiteTableColumn sqliteColumn) {
            Object source = options.get(OPTION_SOURCE_COLUMN);
            if (source instanceof SQLiteTableColumn sourceColumn) {
                sqliteColumn.setKeepingValues(isAnyType(sourceColumn) && sourceColumn.isKeepingValues());
            } else if (source instanceof DBDAttributeBinding binding) {
                // A result column that is no column of a table has the values of every type
                sqliteColumn.setKeepingValues(binding.getDataSource() instanceof SQLiteDataSource);
            }
        }
        return column;
    }

    @Override
    protected void addObjectCreateActions(
        @NotNull DBRProgressMonitor monitor,
        @NotNull DBCExecutionContext executionContext,
        @NotNull List<DBEPersistAction> actions,
        @NotNull ObjectCreateCommand command,
        @NotNull Map<String, Object> options
    ) throws DBException {
        if (!(options.get(SQLTableManager.OPTION_STORAGE_SOURCE) instanceof SQLiteTable source) || !source.isPersisted()
            || !(options.get(OPTION_SOURCE_COLUMN) instanceof SQLiteTableColumn sourceColumn)
            || !(command.getObject() instanceof SQLiteTableColumn column)
        ) {
            super.addObjectCreateActions(monitor, executionContext, actions, command, options);
            return;
        }
        String columnName = column.getTable().getName() + "." + column.getName();
        SQLiteTableDefinition definition = null;
        try {
            String stored = SQLiteTableManager.readStoredDefinition(monitor, source);
            definition = stored == null ? null : SQLiteTableDefinition.parse(stored);
            if (definition != null) {
                definition = SQLiteTableDefinition.parse(SQLiteTableManager.removeMissingCollation(definition, definition.getCollations(), column));
            }
        } catch (DBException e) {
            log.debug("Can't read the stored definition of " + source.getName(), e);
        }
        String declaration = definition == null ? null : definition.getAddedColumn(sourceColumn.getName());
        if (declaration == null) {
            super.addObjectCreateActions(monitor, executionContext, actions, command, options);
            actions.add(new SQLDatabasePersistActionComment(column.getDataSource(), NLS.bind(SQLiteMessages.table_definition_not_copied, columnName)));
        } else if (definition.isStoredColumn(sourceColumn.getName())) {
            actions.add(new SQLDatabasePersistActionComment(column.getDataSource(), NLS.bind(SQLiteMessages.column_stored_not_added, columnName)));
        } else {
            actions.add(new SQLDatabasePersistAction(ModelMessages.model_jdbc_create_new_table_column,
                "ALTER TABLE " + column.getTable().getFullyQualifiedName(DBPEvaluationContext.DDL) + " ADD COLUMN " + declaration));
        }
    }

    private static boolean isAnyType(@NotNull GenericTableColumn column) {
        return SQLiteAffinity.ANY.name().equalsIgnoreCase(column.getTypeName());
    }

    @Override
    public boolean canDeleteObject(@NotNull GenericTableColumn object) {
        return true;
    }

    @Override
    protected void addObjectDeleteActions(@NotNull DBRProgressMonitor monitor, @NotNull DBCExecutionContext executionContext, @NotNull List<DBEPersistAction> actions, @NotNull ObjectDeleteCommand command, @NotNull Map<String, Object> options) throws DBException {
        if (!command.getObject().getDataSource().isServerVersionAtLeast(3, 35)) {
            throw new DBException(NLS.bind(SQLiteMessages.column_drop_needs_version, command.getObject().getName()));
        }
        super.addObjectDeleteActions(monitor, executionContext, actions, command, options);
    }

    @Override
    protected void addObjectRenameActions(@NotNull DBRProgressMonitor monitor, @NotNull DBCExecutionContext executionContext, @NotNull List<DBEPersistAction> actions, @NotNull ObjectRenameCommand command, @NotNull Map<String, Object> options) {
        final GenericTableColumn column = command.getObject();

        actions.add(
            new SQLDatabasePersistAction(
                "Rename column",
                "ALTER TABLE " + column.getTable().getFullyQualifiedName(DBPEvaluationContext.DDL) + " RENAME "
                    + "COLUMN " +
                    column.getDataSource().getSQLDialect().getQuotedObjectName(command.getOldName()) +
                    " TO " + DBUtils.getQuotedIdentifier(column.getDataSource(), command.getNewName())));
    }

    @Override
    public void renameObject(@NotNull DBECommandContext commandContext, @NotNull GenericTableColumn object, @NotNull Map<String, Object> options, @NotNull String newName) throws DBException {
        processObjectRename(commandContext, object, options, newName);
    }

    private class SQLiteDefaultModifier extends BaseDefaultModifier {
        @Override
        public void appendModifier(
            @NotNull DBRProgressMonitor monitor,
            @NotNull GenericTableColumn column,
            @NotNull StringBuilder sql,
            @NotNull DBECommandAbstract<GenericTableColumn> command
        ) {
            String defaultValue = column.getDefaultValue();
            if (isAnyType(column) && SQLiteTableColumn.isNumericText(defaultValue)) {
                // A quoted number would be a text there
                sql.append(" DEFAULT "); //$NON-NLS-1$
                appendDefaultValue(sql, defaultValue, false);
            } else {
                super.appendModifier(monitor, column, sql, command);
            }
        }

        @Override
        protected void appendDefaultValue(@NotNull StringBuilder sql, @NotNull String defaultValue, boolean useQuotes) {
            sql.append("(");
            super.appendDefaultValue(sql, defaultValue, useQuotes);
            sql.append(")");
        }
    }

}
