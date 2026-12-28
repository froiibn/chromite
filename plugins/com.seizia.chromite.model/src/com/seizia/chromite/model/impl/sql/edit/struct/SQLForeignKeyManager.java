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
import com.seizia.chromite.model.DBPEvaluationContext;
import com.seizia.chromite.model.DBUtils;
import com.seizia.chromite.model.edit.DBEPersistAction;
import com.seizia.chromite.model.exec.DBCExecutionContext;
import com.seizia.chromite.model.impl.DBObjectNameCaseTransformer;
import com.seizia.chromite.model.impl.edit.DBECommandAbstract;
import com.seizia.chromite.model.impl.edit.SQLDatabasePersistAction;
import com.seizia.chromite.model.impl.sql.edit.SQLObjectEditor;
import com.seizia.chromite.model.impl.struct.AbstractTable;
import com.seizia.chromite.model.impl.struct.AbstractTableConstraint;
import com.seizia.chromite.model.messages.ModelMessages;
import com.seizia.chromite.model.runtime.DBRProgressMonitor;
import com.seizia.chromite.model.runtime.VoidProgressMonitor;
import com.seizia.chromite.model.struct.*;
import com.seizia.chromite.model.struct.cache.DBSObjectCache;
import com.seizia.chromite.model.struct.rdb.DBSForeignKeyModifyRule;
import com.seizia.chromite.model.struct.rdb.DBSTableForeignKey;
import com.seizia.chromite.model.struct.rdb.DBSTableForeignKeyColumn;
import com.seizia.chromite.runtime.DBWorkbench;
import org.jkiss.utils.CommonUtils;

import java.util.ArrayList;
import java.util.Collection;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * JDBC foreign key manager
 *
 * 설계: a foreign key whose own or referenced columns can't be read (an error), or a foreign key read from the database
 * that has none of them, stops the DDL with {@link ColumnsReadException} instead of writing an empty column list
 * ({@code FOREIGN KEY () REFERENCES <?>()}), which fails when it is run. A new foreign key in an editor keeps the empty
 * list until its columns are chosen. The referenced table and columns are the foreign key's own, not those of the key the
 * driver found for it: a foreign key may name the columns of the key in another order (then the PostgreSQL model has no key
 * for it), and MySQL's only the first ones of them.
 *
 * 변경 이력:
 * - 2026-12-20 Chromite: the columns that can't be read stop the DDL; the error was only logged and the column list left empty
 *   (defect 514, docs/chromite/table-ddl-read-errors.md)
 * - 2026-12-28 Chromite: the declaration of a saved foreign key quotes its name as the server's (task 869, docs/chromite/model-fixes.md
 *   "따옴표로 싸인 것처럼 보이는 이름")
 * - 2026-12-29 Chromite: the referenced columns in the order of the foreign key's columns, in place of the referenced key's
 *   order, which gave the columns other partners (task 1167, docs/chromite/generic-keys.md "키 열의 순서")
 */
public abstract class SQLForeignKeyManager<OBJECT_TYPE extends AbstractTableConstraint & DBSTableForeignKey, TABLE_TYPE extends AbstractTable>
    extends SQLObjectEditor<OBJECT_TYPE, TABLE_TYPE>
{

    public static final String OPTION_REF_TABLE = "refTable";
    public static final String OPTION_REF_CONSTRAINT = "refConstraint";
    public static final String OPTION_REF_ATTRIBUTES = "refAttributes";
    public static final String OPTION_OWN_ATTRIBUTES = "ownAttributes";

    @Override
    public long getMakerOptions(@NotNull DBPDataSource dataSource)
    {
        return FEATURE_EDITOR_ON_CREATE;
    }

    @Override
    protected void addObjectCreateActions(@NotNull DBRProgressMonitor monitor, @NotNull DBCExecutionContext executionContext, @NotNull List<DBEPersistAction> actions, @NotNull ObjectCreateCommand command, @NotNull Map<String, Object> options) throws DBException
    {
        final TABLE_TYPE table = (TABLE_TYPE) command.getObject().getTable();
        final String tableName = DBUtils.getEntityScriptName(table, options);
        actions.add(
            new SQLDatabasePersistAction(
                ModelMessages.model_jdbc_create_new_foreign_key,
                "ALTER TABLE " + tableName + " ADD " + getNestedDeclaration(monitor, table, command, options)) //$NON-NLS-1$ //$NON-NLS-2$
        );
    }

    @Override
    protected void addObjectDeleteActions(@NotNull DBRProgressMonitor monitor, @NotNull DBCExecutionContext executionContext, @NotNull List<DBEPersistAction> actions, @NotNull ObjectDeleteCommand command, @NotNull Map<String, Object> options) throws DBException
    {
        actions.add(
            new SQLDatabasePersistAction(
                ModelMessages.model_jdbc_drop_foreign_key,
                getDropForeignKeyPattern(command.getObject())
                    .replace(PATTERN_ITEM_TABLE, command.getObject().getTable().getFullyQualifiedName(DBPEvaluationContext.DDL))
                    .replace(PATTERN_ITEM_CONSTRAINT, DBUtils.getQuotedIdentifier(command.getObject())))
        );
    }

    @Override
    protected StringBuilder getNestedDeclaration(
        @NotNull DBRProgressMonitor monitor,
        @NotNull TABLE_TYPE owner,
        @NotNull DBECommandAbstract<OBJECT_TYPE> command,
        @NotNull Map<String, Object> options
    ) {
        return getNestedDeclarationScript(owner, command, options);
    }

    private StringBuilder getNestedDeclarationScript(TABLE_TYPE owner, DBECommandAbstract<OBJECT_TYPE> command, Map<String, Object> options)
    {
        OBJECT_TYPE foreignKey = command.getObject();
        boolean legacySyntax = isLegacyForeignKeySyntax(owner);
        boolean constraintDuplicated = isFKConstraintDuplicated(owner);

        // Create column
        String constraintName = DBUtils.getQuotedIdentifier(foreignKey);

        StringBuilder decl = new StringBuilder(40);
        if (!legacySyntax || !foreignKey.isPersisted() || constraintDuplicated) {
            decl.append("CONSTRAINT ");
        }
        if (!legacySyntax) {
            decl.append(constraintName).append(" "); //$NON-NLS-1$
        }
        decl.append(foreignKey.getConstraintType().getName().toUpperCase(Locale.ENGLISH)) //$NON-NLS-1$
            .append(" ("); //$NON-NLS-1$
        boolean firstColumn = true;
        try {
            // Get columns using void monitor
            final Collection<? extends DBSEntityAttributeRef> columns = command.getObject().getAttributeReferences(new VoidProgressMonitor());
            for (DBSEntityAttributeRef constraintColumn : CommonUtils.safeCollection(columns)) {
                final DBSEntityAttribute attribute = constraintColumn.getAttribute();
                if (!firstColumn) decl.append(","); //$NON-NLS-1$
                firstColumn = false;
                if (attribute != null) {
                    decl.append(DBUtils.getQuotedIdentifier(attribute));
                }
            }
        } catch (DBException e) {
            throw ColumnsReadException.carry(ColumnsReadException.COLUMNS, foreignKey, e);
        }
        // A foreign key read from the database has columns: none means they were not read (a column the cache does not have yet)
        if (firstColumn && foreignKey.isPersisted()) {
            throw ColumnsReadException.carry(ColumnsReadException.COLUMNS, foreignKey, null);
        }
        final DBSEntityConstraint refConstraint = foreignKey.getReferencedConstraint();
        final DBSEntity refTable = refConstraint == null ? foreignKey.getAssociatedEntity() : refConstraint.getParentObject();

        final String refTableName = refTable == null ? "<?>" : DBUtils.getEntityScriptName(refTable, options);

        decl.append(") REFERENCES ").append(refTableName).append("("); //$NON-NLS-1$ //$NON-NLS-2$
        firstColumn = true;
        try {
            for (DBSEntityAttribute attribute : getReferencedColumns(foreignKey, refConstraint)) {
                if (!firstColumn) decl.append(","); //$NON-NLS-1$
                firstColumn = false;
                if (attribute != null) {
                    decl.append(DBUtils.getQuotedIdentifier(attribute));
                }
            }
        } catch (DBException e) {
            throw ColumnsReadException.carry(ColumnsReadException.REFERENCED_COLUMNS, foreignKey, e);
        }
        // Also when the referenced table is not known ("<?>"), which only a new foreign key in an editor may lack
        if (firstColumn && foreignKey.isPersisted()) {
            throw ColumnsReadException.carry(ColumnsReadException.REFERENCED_COLUMNS, foreignKey, null);
        }
        decl.append(")"); //$NON-NLS-1$
        appendUpdateDeleteRule(foreignKey, decl);

        if (legacySyntax) {
            decl.append(" CONSTRAINT ").append(constraintName); //$NON-NLS-1$
        }
        return decl;
    }

    /**
     * The columns the foreign key refers to, in the order of its own columns. A driver that doesn't give the referenced column
     * of each of them gets the columns of the referenced key, in the order of that key.
     */
    @NotNull
    private List<DBSEntityAttribute> getReferencedColumns(
        @NotNull OBJECT_TYPE foreignKey,
        @Nullable DBSEntityConstraint refConstraint
    ) throws DBException {
        final List<DBSEntityAttribute> referenced = new ArrayList<>();
        final Collection<? extends DBSEntityAttributeRef> ownColumns = foreignKey.getAttributeReferences(new VoidProgressMonitor());
        for (DBSEntityAttributeRef ownColumn : CommonUtils.safeCollection(ownColumns)) {
            final DBSEntityAttribute column = ownColumn instanceof DBSTableForeignKeyColumn keyColumn ? keyColumn.getReferencedColumn() : null;
            if (column == null) {
                referenced.clear();
                break;
            }
            referenced.add(column);
        }
        if (referenced.isEmpty() && refConstraint instanceof DBSEntityReferrer refKey) {
            for (DBSEntityAttributeRef keyColumn : CommonUtils.safeCollection(refKey.getAttributeReferences(new VoidProgressMonitor()))) {
                referenced.add(keyColumn.getAttribute());
            }
        }
        return referenced;
    }

    protected void appendUpdateDeleteRule(OBJECT_TYPE foreignKey, StringBuilder decl) {
        DBSForeignKeyModifyRule deleteRule = foreignKey.getDeleteRule();
        if (deleteRule != null && !CommonUtils.isEmpty(deleteRule.getClause())) {
            decl.append(" ON DELETE ").append(deleteRule.getClause()); //$NON-NLS-1$
        }
        DBSForeignKeyModifyRule updateRule = foreignKey.getUpdateRule();
        if (updateRule != null && !CommonUtils.isEmpty(updateRule.getClause())) {
            decl.append(" ON UPDATE ").append(updateRule.getClause()); //$NON-NLS-1$
        }
    }

    protected String getDropForeignKeyPattern(OBJECT_TYPE constraint)
    {
        return "ALTER TABLE " + PATTERN_ITEM_TABLE + " DROP CONSTRAINT " + PATTERN_ITEM_CONSTRAINT; //$NON-NLS-1$ //$NON-NLS-2$
    }

    protected String getNewConstraintName(DBRProgressMonitor monitor, OBJECT_TYPE foreignKey) {

        DBSEntityConstraint uniqueKey = foreignKey.getReferencedConstraint();
        DBSEntity targetTable = uniqueKey == null ? null : uniqueKey.getParentObject();

        TABLE_TYPE table = (TABLE_TYPE) foreignKey.getParentObject();
        String baseName = CommonUtils.escapeIdentifier(table.getName()) + "_" + //$NON-NLS-1$
            (uniqueKey == null ? "" : CommonUtils.escapeIdentifier(targetTable.getName()) + "_") + "FK"; //$NON-NLS-1$

        DBSObjectCache<? extends DBSObject, OBJECT_TYPE> objectsCache = getObjectsCache(foreignKey);
        if (objectsCache == null) {
            return baseName;
        }
        for (int i = 0; ; i++) {
            String constrName = DBObjectNameCaseTransformer.transformName(foreignKey.getDataSource(), i == 0 ? baseName : (baseName + "_" + i));
            DBSObject child = objectsCache.getCachedObject(constrName);
            if (child == null) {
                return constrName;
            }
        }
    }

    @NotNull
    public static String generateConstraintName(DBSEntity table, DBSEntityConstraint uniqueKey) {
        DBSEntity targetTable = uniqueKey == null ? null : uniqueKey.getParentObject();

        return CommonUtils.escapeIdentifier(table.getName()) + "_" + //$NON-NLS-1$
            (uniqueKey == null ? "" : CommonUtils.escapeIdentifier(targetTable.getName()) + "_") + "FK"; //$NON-NLS-1$
    }

    protected <T extends DBSEntityConstraint> T getReferencedKey(DBRProgressMonitor monitor, TABLE_TYPE table, Class<T> refKeyClass, Map<String, Object> options) {
        Object refConstraint = options.get(OPTION_REF_CONSTRAINT);
        if (refKeyClass.isInstance(refConstraint)) {
            return refKeyClass.cast(refConstraint);
        }
        Object refTable = options.get(OPTION_REF_TABLE);
        if (refTable instanceof DBSEntity) {
            Object refAttrs = options.get(OPTION_REF_ATTRIBUTES);
            if (refAttrs instanceof Collection) {
                try {
                    DBSEntityConstraint entityConstraint = DBUtils.findEntityConstraint(
                        monitor,
                        (DBSEntity) refTable,
                        (Collection<? extends DBSEntityAttribute>) refAttrs);
                    if (refKeyClass.isInstance(entityConstraint)) {
                        return refKeyClass.cast(entityConstraint);
                    }
                } catch (DBException e) {
                    log.debug("Error searching constraint by attributes", e);
                }
            }
        }
        return null;
    }

    protected boolean isLegacyForeignKeySyntax(TABLE_TYPE owner) {
        return false;
    }

    protected boolean isFKConstraintDuplicated(TABLE_TYPE owner) {
        return false;
    }

    public static <FK extends AbstractTableConstraint> void updateForeignKeyName(
        @NotNull DBRProgressMonitor monitor,
        @NotNull FK foreignKey) {
        SQLForeignKeyManager objectManager = DBWorkbench.getPlatform().getEditorsRegistry().getObjectManager(
            foreignKey.getClass(), SQLForeignKeyManager.class);
        if (objectManager == null) {
            log.debug("Foreign key manager not found for " + foreignKey.getClass().getName());
        } else {
            String fkName = objectManager.getNewConstraintName(monitor, foreignKey);
            foreignKey.setName(fkName);
        }
    }

}

