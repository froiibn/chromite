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
import com.seizia.chromite.ext.postgresql.model.*;
import com.seizia.chromite.model.DBPEvaluationContext;
import com.seizia.chromite.model.DBUtils;
import com.seizia.chromite.model.edit.DBECommandContext;
import com.seizia.chromite.model.edit.DBEObjectRenamer;
import com.seizia.chromite.model.edit.DBEPersistAction;
import com.seizia.chromite.model.exec.DBCExecutionContext;
import com.seizia.chromite.model.impl.edit.SQLDatabasePersistAction;
import com.seizia.chromite.model.impl.sql.edit.struct.SQLIndexManager;
import com.seizia.chromite.model.messages.ModelMessages;
import com.seizia.chromite.model.runtime.DBRProgressMonitor;
import com.seizia.chromite.model.sql.SQLUtils;
import com.seizia.chromite.model.struct.cache.DBSObjectCache;
import com.seizia.chromite.model.struct.rdb.DBSIndexType;
import com.seizia.chromite.model.struct.rdb.DBSTableIndexColumn;
import org.jkiss.utils.CommonUtils;

import java.util.List;
import java.util.Map;

/**
 * Postgre index manager
 *
 * 설계: the server renames the primary key, unique or exclusion constraint that owns an index when the index is renamed
 * (and the index when the constraint is): once the rename has been executed ({@link IndexRenameCommand#updateModel}) the
 * constraint gets the new name in the model too, as {@code PostgreConstraintManager} does for the other way.
 *
 * 변경 이력:
 * - 2026-12-19 Chromite: a saved index's definition in a table's DDL is read with the options of that DDL, so the DDL
 *   generator's refresh reaches the index; with no options the index kept the text of its first read, with the names before a
 *   rename of the index or its table (defect 473, docs/chromite/postgresql-ddl-after-rename.md).
 * - 2026-12-19 Chromite: the constraint that owns a renamed index gets the new name in the model; the server renamed it, but
 *   the model and the explorer's Constraints list kept the old name until a refresh (defect 476,
 *   docs/chromite/postgresql-ddl-after-rename.md).
 * - 2026-12-19 Chromite: the refusal to drop a key's index no longer says "unique": the index of an exclusion constraint is
 *   refused the same way now (defect 479, docs/chromite/postgresql-table-ddl-constraints.md).
 * - 2026-12-28 Chromite: that constraint gets the name on the server, not the text typed, which may be in quotes (task 869,
 *   docs/chromite/model-fixes.md "따옴표로 싸인 것처럼 보이는 이름").
 * - 2026-12-29 Chromite: 이름을 바꿀 때 옛 이름을 서버의 이름으로 쌈. 따옴표로 싸인 것처럼 보이는 이름은 다른 객체를 가리켰다 (작업 869 PR 2,
 *   docs/chromite/model-fixes.md "따옴표로 싸인 것처럼 보이는 이름")
 * - 2026-12-30 Chromite: 연산자 클래스의 이름을 필요하면 따옴표로 쌈 (작업 1334,
 *   docs/chromite/quoted-names.md)
 * - 2026-12-30 Chromite: pg_catalog 밖의 연산자 클래스는 스키마와 함께 씀. 같은 이름의 기본 연산자 클래스로 만들어졌다 (작업 1343,
 *   docs/chromite/quoted-names.md)
 */
public class PostgreIndexManager extends SQLIndexManager<PostgreIndex, PostgreTableBase> implements DBEObjectRenamer<PostgreIndex> {

    @Override
    public boolean canRenameObject(@NotNull PostgreIndex object) {
        return object.getDataSource().getServerType().supportsKeyAndIndexRename();
    }

    @Nullable
    @Override
    public DBSObjectCache<PostgreTableContainer, PostgreIndex> getObjectsCache(PostgreIndex object)
    {
        return object.getTable().getContainer().getSchema().getIndexCache();
    }

    @Override
    protected void appendIndexTypeAfterOn(PostgreIndex index, StringBuilder decl) {
        DBSIndexType indexType = index.getIndexType();
        if(indexType == DBSIndexType.HASHED){
            decl.append(" USING ").append("HASH");
        }
    }

    @Override
    protected PostgreIndex createDatabaseObject(
        @NotNull DBRProgressMonitor monitor,
        @NotNull DBECommandContext context,
        @NotNull Object container,
        @Nullable Object from,
        @NotNull Map<String, Object> options
    ) {
        PostgreTableBase tableBase = (PostgreTableBase) container;
        return new PostgreIndex(
            tableBase,
            "NewIndex",
            DBSIndexType.UNKNOWN,
            false);
    }

    protected void appendIndexColumnModifiers(DBRProgressMonitor monitor, StringBuilder decl, DBSTableIndexColumn indexColumn) {
        try {
            final PostgreOperatorClass operatorClass = ((PostgreIndexColumn) indexColumn).getOperatorClass(monitor);
            if (operatorClass != null) {
                decl.append(" ").append(operatorClass.getSchemaPrefixInSQL(monitor)).append(DBUtils.getQuotedIdentifier(operatorClass));
            }
        } catch (DBException e) {
            log.warn(e);
        }
        if (!indexColumn.isAscending()) {
            decl.append(" DESC"); //$NON-NLS-1$
        }
    }

    @Override
    public void deleteObject(@NotNull DBECommandContext commandContext, @NotNull PostgreIndex object, @NotNull Map<String, Object> options) throws DBException {
        if (object.isPrimaryKeyIndex()) {
            throw new DBException("You can not drop constraint-based index.\n" +
                "Try to drop constraint '" + object.getName() + "'.");
        }
        super.deleteObject(commandContext, object, options);
    }

    @Override
    protected String getDropIndexPattern(PostgreIndex index)
    {
        return "DROP INDEX " + PATTERN_ITEM_INDEX; //$NON-NLS-1$
    }

    @Override
    protected void addObjectCreateActions(@NotNull DBRProgressMonitor monitor, @NotNull DBCExecutionContext executionContext, @NotNull List<DBEPersistAction> actions, @NotNull ObjectCreateCommand command, @NotNull Map<String, Object> options) {
        boolean hasDDL = false;
        PostgreIndex index = command.getObject();
        if (index.isPersisted()) {
            try {
                String indexDDL = index.getObjectDefinitionText(monitor, options);
                if (!CommonUtils.isEmpty(indexDDL)) {
                    actions.add(
                        new SQLDatabasePersistAction(ModelMessages.model_jdbc_create_new_index, indexDDL)
                    );
                    hasDDL = true;
                }
            } catch (DBException e) {
                log.warn("Can't extract index DDL", e);
            }
        }
        if (!hasDDL) {
            super.addObjectCreateActions(monitor, executionContext, actions, command, options);
        }
        if (!CommonUtils.isEmpty(index.getDescription())) {
            addIndexCommentAction(actions, index);
        }
    }

    private static void addIndexCommentAction(List<DBEPersistAction> actions, PostgreIndex index) {
        actions.add(new SQLDatabasePersistAction(
            "Comment index",
            "COMMENT ON INDEX " + index.getFullyQualifiedName(DBPEvaluationContext.DDL) +
                " IS " + SQLUtils.quoteString(index, index.getDescription())));
    }

    @Override
    public void renameObject(@NotNull DBECommandContext commandContext, @NotNull PostgreIndex object, @NotNull Map<String, Object> options, @NotNull String newName) throws DBException {
        // processObjectRename, with the command that also renames the constraint owning the index in the model
        commandContext.addCommand(new IndexRenameCommand(object, options, newName), new RenameObjectReflector(), true);
    }

    @Override
    protected void addObjectRenameActions(@NotNull DBRProgressMonitor monitor, @NotNull DBCExecutionContext executionContext, @NotNull List<DBEPersistAction> actions, @NotNull ObjectRenameCommand command, @NotNull Map<String, Object> options) {
        PostgreIndex index = command.getObject();
        PostgreDataSource dataSource = index.getDataSource();
        actions.add(
                new SQLDatabasePersistAction(
                        "Rename index",
                        "ALTER INDEX " + DBUtils.getQuotedIdentifier(index.getTable().getContainer()) + "." + //$NON-NLS-1$
                                dataSource.getSQLDialect().getQuotedObjectName(command.getOldName()) +
                                " RENAME TO " + DBUtils.getQuotedIdentifier(dataSource, command.getNewName())) //$NON-NLS-1$
        );
    }

    /**
     * Rename command that also gives the constraint owning the index (its {@code conindid}: a primary key, unique or
     * exclusion constraint) the new name in the model once the rename has been executed: the server renames it with the
     * index. Constraints the model has not read yet are read with the new name.
     */
    private class IndexRenameCommand extends ObjectRenameCommand {

        IndexRenameCommand(@NotNull PostgreIndex object, @NotNull Map<String, Object> options, @NotNull String newName) {
            super(object, ModelMessages.model_jdbc_rename_object, options, newName);
        }

        @Override
        public void updateModel() {
            super.updateModel();
            PostgreIndex index = getObject();
            PostgreTableBase table = index.getTable();
            PostgreSchema.ConstraintCache constraintCache = table.getContainer().getSchema().getConstraintCache();
            for (PostgreTableConstraintBase<?> constraint : CommonUtils.safeList(constraintCache.getCachedObjects(table))) {
                if (constraint.isPersisted() && constraint.getIndexId() == index.getObjectId()
                    && PostgreConstraintManager.ownsIndex(constraint.getConstraintType())) {
                    PostgreConstraintManager.renameInModel(constraintCache, constraint, index.getName());
                }
            }
        }
    }
}
