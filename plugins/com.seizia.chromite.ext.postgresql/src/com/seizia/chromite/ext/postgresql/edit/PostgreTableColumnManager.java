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
import com.seizia.chromite.ext.postgresql.PostgreConstants;
import com.seizia.chromite.ext.postgresql.PostgreUtils;
import com.seizia.chromite.ext.postgresql.model.*;
import com.seizia.chromite.model.*;
import com.seizia.chromite.model.edit.DBECommandContext;
import com.seizia.chromite.model.edit.DBECommandWithOptions;
import com.seizia.chromite.model.edit.DBEObjectRenamer;
import com.seizia.chromite.model.edit.DBEPersistAction;
import com.seizia.chromite.model.exec.DBCExecutionContext;
import com.seizia.chromite.model.impl.edit.DBECommandAbstract;
import com.seizia.chromite.model.impl.edit.SQLDatabasePersistAction;
import com.seizia.chromite.model.impl.edit.SQLDatabasePersistActionAtomic;
import com.seizia.chromite.model.impl.sql.edit.struct.SQLTableColumnManager;
import com.seizia.chromite.model.runtime.DBRProgressMonitor;
import com.seizia.chromite.model.sql.SQLUtils;
import com.seizia.chromite.model.struct.DBSObject;
import com.seizia.chromite.model.struct.cache.DBSObjectCache;
import org.jkiss.utils.ArrayUtils;
import org.jkiss.utils.CommonUtils;

import java.util.List;
import java.util.Map;

/**
 * Postgre table column manager
 *
 * 변경 이력:
 * - 2026-11-07 COLLATE는 정렬 규칙을 받는 형식(pg_type.typcollation &lt;&gt; 0)에만, STORAGE는 PLAIN이 아닌 저장 방식을 받는
 *   형식(typstorage &lt;&gt; 'p')에만 붙임: 비기본 정렬 규칙이 있는 text 열을 복사해 형식을 int4로 바꾸면 ADD COLUMN이
 *   "collations are not supported by type integer", "can only have storage PLAIN"으로 실패하던 문제 (docs/chromite/model-fixes.md)
 * - 2026-12-19 열 형식은 {@link PostgreDataType#getTypeNameInSQL}로 씀: "char" 열과 길이 없는 "bit" 열이 DDL에서 char, bit로 써져
 *   character(1), bit(1) 열을 만들던 문제 (결함 470, docs/chromite/postgresql-type-names-in-sql.md)
 * - 2026-12-28 있는 열의 형식을 바꾸는 문장에 COLLATE를 쓰고({@link #getCollateClause}) 정렬 규칙만의 변경에도 그 문장을 씀. 서버는 COLLATE가
 *   없으면 열의 정렬 규칙을 형식의 기본값으로 바꾼다. pg_catalog 밖의 정렬 규칙은 스키마와 함께 씀 (작업 884,
 *   docs/chromite/schema-compare.md "PostgreSQL과 SQLite의 열 정렬 규칙")
 * - 2026-12-28 형식을 바꾸는 문장의 USING이 새 길이보다 긴 값을 말없이 자르지 않음({@link #getTypeCast}): 길이 없는 형식으로 바꾸고, 길이는
 *   서버가 확인해 거절한다 (작업 1070, docs/chromite/postgresql-column-type-change.md)
 * - 2026-12-29 새 serial 열에 NULL을 쓰지 않음({@link #PostgreNullModifier}): 서버가 거절한다. 쿼리 결과로 만드는 새 테이블의 열은 NOT NULL이
 *   아니다 (작업 1230, docs/chromite/swing-data-transfer.md "새 테이블의 NOT NULL")
 * - 2026-12-29 Chromite: 이름을 바꿀 때 옛 이름을 서버의 이름으로 쌈. 따옴표로 싸인 것처럼 보이는 이름은 다른 객체를 가리켰다 (작업 869 PR 2,
 *   docs/chromite/model-fixes.md "따옴표로 싸인 것처럼 보이는 이름")
 * - 2026-12-29 생성 열의 형식을 바꾸는 문장에 USING을 쓰지 않음: 서버가 거절한다 (작업 853, docs/chromite/schema-compare.md "같은 제품의 생성 열")
 * - 2026-12-30 Chromite: 정렬 규칙의 이름에 든 따옴표를 두 번 씀 (작업 1334,
 *   docs/chromite/quoted-names.md)
 * - 2026-12-30 Chromite: 스키마 목록에 없는 스키마의 정렬 규칙도 스키마와 함께 씀 (작업 1343, 같은 문서)
 */
public class PostgreTableColumnManager extends SQLTableColumnManager<PostgreTableColumn, PostgreTableBase>
        implements DBEObjectRenamer<PostgreTableColumn>, DBPScriptObjectExt2 {

    String OPTION_NON_STRUCT_CREATE_ACTION = "non.struct.create.action";

    protected final ColumnModifier<PostgreTableColumn> PostgreDataTypeModifier = (monitor, column, sql, command) -> {
        sql.append(' ');

        final PostgreDataType dataType = column.getDataType();
        if (dataType != null) {
            sql.append(dataType.getTypeNameInSQL(column.getTypeMod()));
        } else {
            sql.append(column.getTypeName());
        }

        if (column.getTable() instanceof PostgreTableForeign) {
            String[] foreignTableColumnOptions = column.getForeignTableColumnOptions();
            if (foreignTableColumnOptions != null && foreignTableColumnOptions.length != 0) {
                sql.append(" OPTIONS").append(PostgreUtils.getOptionsString(column.getDataSource(), foreignTableColumnOptions));
            }
        }
    };

    protected final ColumnModifier<PostgreTableColumn> PostgreStorageModifier = (monitor, column, sql, command) -> {
        if (!column.hasDefaultStorage() && acceptsStorage(column)) {
            sql.append(" STORAGE ");
            sql.append(column.getStorage());
        }
    };

    // A serial type makes the column NOT NULL itself, and NULL next to it is an error
    protected final ColumnModifier<PostgreTableColumn> PostgreNullModifier = (monitor, column, sql, command) -> {
        if (column.isRequired() || column.getDataType() == null
            || !PostgreConstants.SERIAL_TYPES.containsKey(column.getDataType().getName())) {
            NullNotNullModifier.appendModifier(monitor, column, sql, command);
        }
    };

    protected final ColumnModifier<PostgreTableColumn> PostgreDefaultModifier = (monitor, column, sql, command) -> {
        String defaultValue = column.getDefaultValue();
        if (!CommonUtils.isEmpty(defaultValue) && defaultValue.startsWith("nextval")) {
            // Remove serial type default value from DDL
            if (PostgreConstants.SERIAL_TYPES.containsKey(column.getDataType().getName())) {
                return;
            }
        }
        DefaultModifier.appendModifier(monitor, column, sql, command);
    };

    protected final ColumnModifier<PostgreTableColumn> PostgreIdentityModifier = (monitor, column, sql, command) -> {
        PostgreAttributeIdentity identity = column.getIdentity();
        if (identity != null) {
            sql.append(" ").append(identity.getDefinitionClause());
        }
        if (column.getDepObjectId() != 0) {
            // This column has dependency with object
            try {
                PostgreTableBase table = column.getSchema().getTable(monitor, column.getDepObjectId());
                if (table instanceof PostgreSequence) {
                    sql.append("(");
                    ((PostgreSequence) table).getSequenceBody(monitor, sql, false);
                    sql.append(")");
                }
            } catch (DBException e) {
                log.debug("Can't find the depended object.");
            }
        }
    };

    protected final ColumnModifier<PostgreTableColumn> PostgreCollateModifier = (monitor, column, sql, command) ->
        sql.append(getCollateClause(monitor, column, true));

    /**
     * The COLLATE clause of a column, empty for the collation that its type gives it: "default", or that of a domain.
     *
     * @param chosen the collation is set for this type; otherwise "default" is just that of the type before
     */
    @NotNull
    private static String getCollateClause(@NotNull DBRProgressMonitor monitor, @NotNull PostgreAttribute<?> column, boolean chosen) {
        try {
            // The column keeps its collation when its type is changed (a copied text column changed to int4), but
            // PostgreSQL accepts COLLATE only for collatable types (pg_type.typcollation <> 0)
            PostgreDataType dataType = column.getDataType();
            PostgreCollation typeCollation = dataType == null ? null : dataType.getCollationId(monitor);
            if (dataType != null && typeCollation == null) {
                return "";
            }
            PostgreCollation collation = column.getCollation(monitor);
            if (collation != null
                && (typeCollation == null || collation.getObjectId() != typeCollation.getObjectId())
                && (chosen && typeCollation != null || !PostgreConstants.COLLATION_DEFAULT.equals(collation.getName()))) {
                return " COLLATE " + collation.getSchemaPrefixInSQL(monitor) +
                    PostgreUtils.getAlwaysQuotedName(collation.getName());
            }
        } catch (DBException e) {
            log.debug(e);
        }
        return "";
    }

    protected final ColumnModifier<PostgreTableColumn> PostgreCommentModifier = (monitor, column, sql, command) -> {
        String comment = column.getDescription();
        boolean createNonStructAction = command instanceof DBECommandWithOptions && ((DBECommandWithOptions) command).getOptions().containsKey(OPTION_NON_STRUCT_CREATE_ACTION); // Column already has comment in this action
        if (!createNonStructAction && !CommonUtils.isEmpty(comment)) {
            sql.append(" -- ").append(CommonUtils.getSingleLineString(comment));
        }
    };

    protected final ColumnModifier<PostgreTableColumn> PostgreGeneratedModifier = (monitor, column, sql, command) -> {
        String generatedValue = column.getGeneratedValue();
        if (!CommonUtils.isEmpty(generatedValue)) {
            sql.append(" GENERATED ALWAYS AS (").append(generatedValue).append(") ")
                .append(column.getGeneratedColumnTypeName());
        }
    };

    @Override
    public boolean canEditObject(@NotNull PostgreTableColumn object) {
        return true;
    }

    @Nullable
    @Override
    public DBSObjectCache<? extends DBSObject, PostgreTableColumn> getObjectsCache(PostgreTableColumn object)
    {
        return object.getParentObject().getContainer().getSchema().getTableCache().getChildrenCache(object.getParentObject());
    }

    @NotNull
    protected ColumnModifier[] getSupportedModifiers(PostgreTableColumn column, Map<String, Object> options)
    {
        ColumnModifier[] modifiers = {
            PostgreDataTypeModifier,
            PostgreDefaultModifier,
            PostgreIdentityModifier,
            PostgreCollateModifier,
            PostgreGeneratedModifier
        };
        if (column.getDataSource().getServerType().supportsColumnsRequiring()) {
            modifiers = ArrayUtils.add(ColumnModifier.class, modifiers, PostgreNullModifier);
        }
        if (CommonUtils.getOption(options, DBPScriptObject.OPTION_INCLUDE_COMMENTS)) {
            modifiers = ArrayUtils.add(ColumnModifier.class, modifiers, PostgreCommentModifier);
        }
        if (column.getDataSource().getServerType().supportsStorageModifier()) {
            modifiers = ArrayUtils.insertArea(ColumnModifier.class, modifiers, 1, new ColumnModifier[]{PostgreStorageModifier});
        }
        return modifiers;
    }

    @Override
    public StringBuilder getNestedDeclaration(@NotNull DBRProgressMonitor monitor, @NotNull PostgreTableBase owner, @NotNull DBECommandAbstract<PostgreTableColumn> command, @NotNull Map<String, Object> options)
    {
        StringBuilder decl = super.getNestedDeclaration(monitor, owner, command, options);
        final PostgreAttribute column = command.getObject();
        return decl;
    }

    @Override
    protected PostgreTableColumn createDatabaseObject(
        @NotNull DBRProgressMonitor monitor,
        @NotNull DBECommandContext context,
        @NotNull Object container,
        @Nullable Object copyFrom,
        @NotNull Map<String, Object> options
    ) throws DBException {
        PostgreTableBase table = (PostgreTableBase) container;

        final PostgreTableColumn column;
        if (copyFrom instanceof PostgreTableColumn) {
            column = new PostgreTableColumn(monitor, table, (PostgreTableColumn)copyFrom);
        } else {
            column = new PostgreTableColumn(table);
            column.setName(getNewColumnName(monitor, context, table));
            final PostgreDataType dataType = table.getDatabase().getDataType(monitor, PostgreOid.VARCHAR);
            if (dataType != null) {
                column.setDataType(dataType);
            }
            column.setOrdinalPosition(-1);
        }
        return column;
    }

    @Override
    protected void addObjectCreateActions(@NotNull DBRProgressMonitor monitor, @NotNull DBCExecutionContext executionContext, @NotNull List<DBEPersistAction> actions, @NotNull ObjectCreateCommand command, @NotNull Map<String, Object> options) {
        options.put(OPTION_NON_STRUCT_CREATE_ACTION, true);
        PostgreTableBase table = command.getObject().getParentObject();
        String sql = "ALTER " + table.getTableTypeName() + " " + DBUtils.getObjectFullName(table, DBPEvaluationContext.DDL) + " ADD " +
            getNestedDeclaration(monitor, table, command, options);
        actions.add(new SQLDatabasePersistAction("Create new table column", sql));
        if (command.getObject().getStorage() != null
            && acceptsStorage(command.getObject())
            && table.getDataSource().getServerType().supportsAlterStorageStrategy()
            && !table.getDataSource().getServerType().supportsStorageModifier()) {
            addColumnStorageAction(actions, command.getObject());
        }
        if (!CommonUtils.isEmpty(command.getObject().getDescription())) {
            addColumnCommentAction(actions, command.getObject());
        }
    }

    @Override
    protected void addObjectModifyActions(@NotNull DBRProgressMonitor monitor, @NotNull DBCExecutionContext executionContext, @NotNull List<DBEPersistAction> actionList, @NotNull ObjectChangeCommand command, @NotNull Map<String, Object> options)
    {
        final PostgreAttribute column = command.getObject();
        boolean isAtomic = column.getDataSource().getServerType().isAlterTableAtomic();
        PostgreTableBase table = (PostgreTableBase) column.getTable();
        // PostgreSQL can't perform all changes by one query
//        ALTER [ COLUMN ] column [ SET DATA ] TYPE data_type [ COLLATE collation ] [ USING expression ]
//        ALTER [ COLUMN ] column SET DEFAULT expression
//        ALTER [ COLUMN ] column DROP DEFAULT
//        ALTER [ COLUMN ] column { SET | DROP } NOT NULL
//        ALTER [ COLUMN ] column SET STATISTICS integer
//        ALTER [ COLUMN ] column SET ( attribute_option = value [, ... ] )
//        ALTER [ COLUMN ] column RESET ( attribute_option [, ... ] )
//        ALTER [ COLUMN ] column SET STORAGE { PLAIN | EXTERNAL | EXTENDED | MAIN }
        String prefix = "ALTER " + table.getTableTypeName() + " " + DBUtils.getObjectFullName(table, DBPEvaluationContext.DDL) +
            " ALTER COLUMN " + DBUtils.getQuotedIdentifier(column) + " ";
        final String fullTypeName = column.getFullTypeName();
        String typeClause = fullTypeName + getCollateClause(monitor, column, command.hasProperty("collation"));
        // PostgreSQL takes no USING clause for a column of a foreign table, nor for a generated one, which it computes again
        if (!(table instanceof PostgreTableForeign) && !column.isGeneratedAlways()
            && column.getDataSource().getServerType().supportsAlterTableColumnWithUSING()) {
            typeClause += " USING ";
            typeClause += getTypeCast(
                monitor, column, column.getDataSource().getSQLDialect().getTypeCastClause(column, DBUtils.getQuotedIdentifier(column), true));
        }
        if (command.hasProperty("fullTypeName") || command.hasProperty("maxLength") || command.hasProperty("precision") || command.hasProperty("scale")
            || command.hasProperty("collation")) {
            actionList.add(new SQLDatabasePersistActionAtomic("Set column type", prefix + "TYPE " + typeClause, isAtomic));
        }
        if (command.hasProperty(DBConstants.PROP_ID_REQUIRED)) {
            actionList.add(new SQLDatabasePersistActionAtomic("Set column nullability", prefix + (column.isRequired() ? "SET" : "DROP") + " NOT NULL", isAtomic));
        }
        if (command.hasProperty("storage") && column.getStorage() != null) {
            addColumnStorageAction(actionList, column);
        }

        if (command.hasProperty(DBConstants.PROP_ID_DEFAULT_VALUE)) {
            if (CommonUtils.isEmpty(column.getDefaultValue())) {
                actionList.add(new SQLDatabasePersistActionAtomic("Drop column default", prefix + "DROP DEFAULT", isAtomic));
            } else {
                actionList.add(new SQLDatabasePersistActionAtomic("Set column default", prefix + "SET DEFAULT " + column.getDefaultValue(), isAtomic));
            }
        }
        if (command.hasProperty(DBConstants.PROP_ID_DESCRIPTION)) {
            addColumnCommentAction(actionList, column);
        }
    }

    /**
     * An explicit cast to a type with a length cuts a longer value without a word, while the conversion to the column that
     * follows it refuses one. So the cast names the type without its length: bpchar and varbit, since a bare char or bit has
     * the length 1. A shorter bit string still gets its zeros, which only the explicit cast adds.
     */
    @NotNull
    private static String getTypeCast(@NotNull DBRProgressMonitor monitor, @NotNull PostgreAttribute<?> column, @NotNull String expression) {
        PostgreDataType type = column.getDataType();
        int typeMod = column.getTypeMod();
        boolean isArray = false;
        while (type != null) {
            final PostgreDataType elementType = type.getArrayElementType();
            if (elementType != null) {
                isArray = true;
                type = elementType;
            } else if (type.getTypeType() == PostgreTypeType.d) {
                typeMod = type.getTypeMod();
                type = type.getBaseType(monitor);
            } else {
                break;
            }
        }
        if (type != null && typeMod >= 0) {
            final long typeId = type.getObjectId();
            final String typeWithoutLength =
                typeId == PostgreOid.VARCHAR ? PostgreConstants.TYPE_VARCHAR :
                typeId == PostgreOid.BPCHAR ? PostgreConstants.TYPE_BPCHAR :
                typeId == PostgreOid.BIT || typeId == PostgreOid.VARBIT ? PostgreConstants.TYPE_VARBIT : null;
            if (typeWithoutLength != null) {
                final String openCast = expression + "::" + typeWithoutLength + (isArray ? "[]" : "");
                return typeId != PostgreOid.BIT || isArray ? openCast :
                    "CASE WHEN length(" + openCast + ") <= " + typeMod + " THEN " + expression + "::" + column.getFullTypeName() +
                        " ELSE " + openCast + " END";
            }
        }
        return expression + "::" + column.getFullTypeName();
    }

    /**
     * A type stored PLAIN (pg_type.typstorage 'p': int4, bool, uuid) takes no other storage, but a column keeps its
     * storage when its type is changed (a copied text column changed to int4 kept EXTENDED).
     */
    private static boolean acceptsStorage(@NotNull PostgreAttribute<?> column) {
        PostgreDataType dataType = column.getDataType();
        return dataType == null || dataType.getStorage() != PostgreTypeStorage.p;
    }

    public static void addColumnStorageAction(List<DBEPersistAction> actionList, PostgreAttribute column) {
        PostgreTableBase table = (PostgreTableBase) column.getTable();
        String prefix = "ALTER " + table.getTableTypeName() + " " + DBUtils.getObjectFullName(table, DBPEvaluationContext.DDL) +
            " ALTER COLUMN " + DBUtils.getQuotedIdentifier(column) + " ";
        actionList.add(new SQLDatabasePersistActionAtomic("Set column storage", prefix + "SET STORAGE " + column.getStorage(), column.getDataSource().getServerType().isAlterTableAtomic()));
    }

    public static void addColumnCommentAction(List<DBEPersistAction> actionList, PostgreAttribute column) {
        actionList.add(new SQLDatabasePersistAction("Set column comment", "COMMENT ON COLUMN " +
            DBUtils.getObjectFullName(column.getTable(), DBPEvaluationContext.DDL) + "." + DBUtils.getQuotedIdentifier(column) +
            " IS " + SQLUtils.quoteString(column, CommonUtils.notEmpty(column.getDescription()))));
    }

    @Override
    public void renameObject(@NotNull DBECommandContext commandContext, @NotNull PostgreTableColumn object, @NotNull Map<String, Object> options, @NotNull String newName) throws DBException {
        processObjectRename(commandContext, object, options, newName);
        final PostgreTableBase table = object.getTable();
        if (table.isPersisted() && table instanceof PostgreViewBase) {
            table.setObjectDefinitionText(null);
            commandContext.addCommand(new EmptyCommand(table), new RefreshObjectReflector(), true);
        }
    }

    @Override
    protected void addObjectRenameActions(@NotNull DBRProgressMonitor monitor, @NotNull DBCExecutionContext executionContext, @NotNull List<DBEPersistAction> actions, @NotNull ObjectRenameCommand command, @NotNull Map<String, Object> options)
    {
        final PostgreAttribute column = command.getObject();
        PostgreTableBase table = (PostgreTableBase) column.getTable();

        actions.add(
            new SQLDatabasePersistAction(
                "Rename column",
                "ALTER " + table.getTableTypeName() + " " + DBUtils.getObjectFullName(table, DBPEvaluationContext.DDL) +
                    " RENAME COLUMN " +
                    column.getDataSource().getSQLDialect().getQuotedObjectName(command.getOldName()) + " TO " +
                    DBUtils.getQuotedIdentifier(column.getDataSource(), command.getNewName())));
    }

    @Override
    public boolean supportsObjectDefinitionOption(@NotNull String option) {
        return DBPScriptObject.OPTION_INCLUDE_COMMENTS.equals(option);
    }

    @Override
    protected void addObjectDeleteActions(
        @NotNull DBRProgressMonitor monitor,
        @NotNull DBCExecutionContext executionContext,
        @NotNull List<DBEPersistAction> actions,
        @NotNull ObjectDeleteCommand command,
        @NotNull Map<String, Object> options
    ) {
        PostgreTableColumn column = command.getObject();
        PostgreTableBase table = column.getParentObject();
        String ddl = "ALTER " + table.getTableTypeName() + " " + DBUtils.getObjectFullName(table, DBPEvaluationContext.DDL) +
            " DROP COLUMN " + DBUtils.getQuotedIdentifier(column);
        actions.add(new SQLDatabasePersistAction("Drop table column", ddl));
    }
}
