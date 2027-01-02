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
package com.seizia.chromite.ext.postgresql.edit;

import org.jkiss.code.NotNull;
import org.jkiss.code.Nullable;
import org.jkiss.dbeaver.DBException;
import com.seizia.chromite.ext.postgresql.PostgreConstants;
import com.seizia.chromite.ext.postgresql.model.*;
import com.seizia.chromite.model.DBConstants;
import com.seizia.chromite.model.DBPEvaluationContext;
import com.seizia.chromite.model.DBPEvent;
import com.seizia.chromite.model.DBPNamedObject2;
import com.seizia.chromite.model.DBPScriptObject;
import com.seizia.chromite.model.DBUtils;
import com.seizia.chromite.model.edit.DBECommandContext;
import com.seizia.chromite.model.edit.DBEObjectRenamer;
import com.seizia.chromite.model.edit.DBEPersistAction;
import com.seizia.chromite.model.exec.DBCExecutionContext;
import com.seizia.chromite.model.impl.edit.DBECommandAbstract;
import com.seizia.chromite.model.impl.edit.SQLDatabasePersistAction;
import com.seizia.chromite.model.impl.jdbc.cache.JDBCCompositeCache;
import com.seizia.chromite.model.impl.sql.edit.struct.SQLConstraintManager;
import com.seizia.chromite.model.messages.ModelMessages;
import com.seizia.chromite.model.runtime.DBRProgressMonitor;
import com.seizia.chromite.model.struct.DBSEntityConstraintType;
import com.seizia.chromite.model.struct.DBSObject;
import com.seizia.chromite.model.struct.cache.DBSObjectCache;
import com.seizia.chromite.model.struct.rdb.DBSTableIndex;
import org.jkiss.utils.CommonUtils;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Postgre constraint manager
 *
 * 설계: 기본 키·고유·배제 제약 조건은 서버에서 자기 인덱스({@code pg_constraint.conindid}, 이름도 같다)를 가지고, 제약을 지우면 인덱스도
 * 지워진다. 모델은 제약(스키마의 제약 조건 캐시)과 인덱스(스키마의 인덱스 캐시)를 따로 두므로, 제약의 삭제가 실행된 뒤
 * ({@link ConstraintDeleteCommand#updateModel}) 그 인덱스도 인덱스 캐시에서 빼고 제거 이벤트를 보낸다. 이벤트는 탐색기의 Indexes 노드를,
 * 캐시는 인덱스 목록을 맞춘다. 인덱스는 이름이 아니라 OID로 찾는다(외래 키의 conindid는 참조한 키의 인덱스라 빼야 하고, 자기 참조 외래 키면
 * 같은 테이블에 있다). 테이블을 통째로 다시 읽지 않고 명령이 바꾼 것만 반영한다. 반대쪽(키의 인덱스 삭제)은 서버가 거절한다.
 * 이름 바꾸기도 같다: 서버는 제약의 이름을 바꾸면 그 인덱스도 같은 새 이름으로 바꾸고, 인덱스의 이름을 바꾸면 그 제약도 바꾼다. 이름 바꾸기가
 * 실행된 뒤({@link ConstraintRenameCommand#updateModel}, {@link PostgreIndexManager}의 같은 명령) 짝의 이름도 모델에서 바꾸고 이름 바꾸기
 * 이벤트를 보낸다({@link #renameInModel}).
 *
 * 변경 이력:
 * - 2026-12-15 Chromite: 키를 지운 뒤 같은 이름의 인덱스가 새로 고침 전까지 모델에 남던 것을 고침(앱 변경 382,
 *   docs/chromite/swing-explorer-object-actions.md "MariaDB·MySQL·PostgreSQL 키를 지운 뒤 남던 인덱스")
 * - 2026-12-19 Chromite: 테이블 DDL 안의 저장된 제약 정의를 그 DDL의 새로 읽기 옵션으로 읽음. 처음 읽은 글을 써서 제약 이름을 바꾼 뒤에도
 *   옛 이름이 보였다 (결함 473, docs/chromite/postgresql-ddl-after-rename.md)
 * - 2026-12-19 Chromite: 키의 이름을 바꾼 뒤 그 인덱스도 모델에서 새 이름으로 바꿈. 서버는 바꾸었는데 모델과 탐색기의 Indexes 목록이 새로 고침
 *   전까지 옛 이름이었다 (결함 476, docs/chromite/postgresql-ddl-after-rename.md)
 * - 2026-12-28 Chromite: 그 인덱스의 이름은 친 글이 아니라 서버의 이름(따옴표를 벗긴 것) (작업 869, docs/chromite/model-fixes.md "따옴표로
 *   싸인 것처럼 보이는 이름")
 * - 2026-12-29 Chromite: 이름을 바꿀 때 옛 이름을 서버의 이름으로 쌈. 따옴표로 싸인 것처럼 보이는 이름은 다른 객체를 가리켰다 (작업 869 PR 2,
 *   docs/chromite/model-fixes.md "따옴표로 싸인 것처럼 보이는 이름")
 * - 2027-01-02 Chromite: 설명을 비우면 서버에서도 지움. 값이 null이라 아무 문장도 쓰지 않았다
 *   (작업 1461, docs/chromite/swing-object-properties.md "비운 설명")
 * - 2027-01-02 Chromite: 저장된 키를 복사 원본으로 받은 새 키에 그 키와 인덱스의 설명을 씀. 테이블 디자이너가 다시 만든 기본 키가 설명을
 *   잃었다 (작업 1484, docs/chromite/swing-table-designer.md "다시 만드는 키의 설명")
 */
public class PostgreConstraintManager extends SQLConstraintManager<PostgreTableConstraintBase<?>, PostgreTableBase> implements DBEObjectRenamer<PostgreTableConstraintBase<?>> {

    @Override
    public boolean canRenameObject(@NotNull PostgreTableConstraintBase<?> object) {
        return object.getDataSource().getServerType().supportsKeyAndIndexRename();
    }

    @Nullable
    @Override
    public DBSObjectCache<PostgreTableContainer, PostgreTableConstraintBase<?>> getObjectsCache(PostgreTableConstraintBase<?> object) {
        return object.getTable().getContainer().getSchema().getConstraintCache();
    }

    @Override
    public void deleteObject(
        @NotNull DBECommandContext commandContext,
        @NotNull PostgreTableConstraintBase<?> object,
        @NotNull Map<String, Object> options
    ) {
        commandContext.addCommand(
            new ConstraintDeleteCommand(object),
            new DeleteObjectReflector<>(this),
            true);
    }

    @Override
    protected PostgreTableConstraintBase<?> createDatabaseObject(
        @NotNull DBRProgressMonitor monitor,
        @NotNull DBECommandContext context,
        @NotNull Object container,
        @Nullable Object from,
        @NotNull Map<String, Object> options
    ) throws DBException {
        PostgreTableBase table = (PostgreTableBase) container;
        PostgreTableConstraint constraint = new PostgreTableConstraint(table, "NewConstraint", DBSEntityConstraintType.UNIQUE_KEY);
        if (from instanceof PostgreTableConstraintBase<?> key && key.isPersisted() && key.getTable() == table) {
            // The table designer drops that key and makes this one with other columns
            PostgreIndex keyIndex = null;
            for (DBSTableIndex tableIndex : CommonUtils.safeCollection(table.getIndexes(monitor))) {
                if (tableIndex instanceof PostgreIndex index && index.getObjectId() == key.getIndexId()) {
                    keyIndex = index;
                }
            }
            constraint.replace(key, keyIndex);
        }
        return constraint;
    }

    @Override
    protected void addObjectCreateActions(
        @NotNull DBRProgressMonitor monitor,
        @NotNull DBCExecutionContext executionContext,
        @NotNull List<DBEPersistAction> actions,
        @NotNull ObjectCreateCommand command,
        @NotNull Map<String, Object> options
    ) {
        super.addObjectCreateActions(monitor, executionContext, actions, command, options);
        if (command.getObject() instanceof PostgreTableConstraint constraint && !constraint.isPersisted()) {
            if (!CommonUtils.isEmpty(constraint.getDescription())) {
                addConstraintCommentAction(actions, constraint);
            }
            PostgreIndex index = constraint.getReplacedIndex();
            if (index != null && !CommonUtils.isEmpty(index.getDescription())) {
                // The index of a key has the key's name
                actions.add(new SQLDatabasePersistAction(
                    "Comment index",
                    index.getDescriptionStatement(constraint.getName(), index.getDescription())));
            }
        }
    }

    @Override
    public StringBuilder getNestedDeclaration(
        @NotNull DBRProgressMonitor monitor,
        @NotNull PostgreTableBase owner,
        @NotNull DBECommandAbstract<PostgreTableConstraintBase<?>> command,
        @NotNull Map<String, Object> options
    ) {
        PostgreTableConstraintBase<?> constr = command.getObject();
        if (constr.isPersisted()) {
            try {
                String constrDDL = constr.getObjectDefinitionText(
                    monitor,
                    Map.of(
                        DBPScriptObject.OPTION_EMBEDDED_SOURCE, true,
                        DBPScriptObject.OPTION_REFRESH, CommonUtils.getOption(options, DBPScriptObject.OPTION_REFRESH)));
                if (!CommonUtils.isEmpty(constrDDL)) {
                    return new StringBuilder(constrDDL);
                }
            } catch (DBException e) {
                log.warn("Can't extract constraint DDL", e);
            }
        }
        return super.getNestedDeclaration(monitor, owner, command, options);
    }

    @Override
    protected void appendConstraintDefinition(@NotNull StringBuilder decl, @NotNull DBECommandAbstract<PostgreTableConstraintBase<?>> command) {
        if (command.getObject().getConstraintType() == DBSEntityConstraintType.CHECK) {
            decl.append(" (").append(((PostgreTableConstraint) command.getObject()).getSource()).append(")");
        } else {
            super.appendConstraintDefinition(decl, command);
        }
    }

    @Override
    protected void addObjectModifyActions(@NotNull DBRProgressMonitor monitor, @NotNull DBCExecutionContext executionContext, @NotNull List<DBEPersistAction> actionList, @NotNull ObjectChangeCommand command, @NotNull Map<String, Object> options)
    {
        if (command.hasProperty(DBConstants.PROP_ID_DESCRIPTION)) {
            addConstraintCommentAction(actionList, command.getObject());
        }
    }

    static void addConstraintCommentAction(List<DBEPersistAction> actionList, PostgreTableConstraintBase<?> constr) {
        actionList.add(new SQLDatabasePersistAction(
            "Comment sequence",
            constr.getDescriptionStatement(constr.getName(), CommonUtils.notEmpty(constr.getDescription()))));
    }

    @Override
    protected String getDropConstraintPattern(PostgreTableConstraintBase<?> constraint)
    {
        return "ALTER TABLE " + PATTERN_ITEM_TABLE + " DROP CONSTRAINT " + PATTERN_ITEM_CONSTRAINT; //$NON-NLS-1$ //$NON-NLS-2$ //$NON-NLS-3$
    }

    @Override
    public void renameObject(@NotNull DBECommandContext commandContext, @NotNull PostgreTableConstraintBase<?> object, @NotNull Map<String, Object> options, @NotNull String newName) throws DBException {
        // processObjectRename, with the command that also renames the key's own index in the model
        commandContext.addCommand(new ConstraintRenameCommand(object, options, newName), new RenameObjectReflector(), true);
    }

    @Override
    protected void addObjectRenameActions(
        @NotNull DBRProgressMonitor monitor,
        @NotNull DBCExecutionContext executionContext,
        @NotNull List<DBEPersistAction> actions,
        @NotNull ObjectRenameCommand command,
        @NotNull Map<String, Object> options
    ) {
        PostgreTableConstraintBase<?> constraint = command.getObject();
        PostgreDataSource dataSource = constraint.getDataSource();
        actions.add(
                new SQLDatabasePersistAction(
                        "Rename constraint",
                        "ALTER TABLE " + constraint.getTable().getFullyQualifiedName(DBPEvaluationContext.DDL) + //$NON-NLS-1$
                                " RENAME CONSTRAINT " + dataSource.getSQLDialect().getQuotedObjectName(command.getOldName()) + //$NON-NLS-1$
                                " TO " + DBUtils.getQuotedIdentifier(dataSource, command.getNewName())) //$NON-NLS-1$
        );
    }

    /**
     * Delete command that also takes the constraint's own index out of the model once the drop has been executed (the
     * model is updated only for executed commands). Only primary keys, unique and exclusion constraints own an index:
     * a foreign key's {@code conindid} is the referenced key's index, which stays (it may be on the same table).
     */
    private class ConstraintDeleteCommand extends ObjectDeleteCommand {

        ConstraintDeleteCommand(@NotNull PostgreTableConstraintBase<?> object) {
            super(object, ModelMessages.model_jdbc_delete_object);
        }

        @Override
        public void updateModel() {
            super.updateModel();
            PostgreIndex ownIndex = getOwnIndex(getObject());
            if (ownIndex != null) {
                getIndexCache(ownIndex.getTable()).removeObject(ownIndex, false);
                DBUtils.fireObjectRemove(ownIndex);
            }
        }
    }

    /**
     * Rename command that also gives the constraint's own index the new name in the model once the rename has been
     * executed: the server renames the index of a primary key, unique or exclusion constraint with it.
     */
    private class ConstraintRenameCommand extends ObjectRenameCommand {

        ConstraintRenameCommand(@NotNull PostgreTableConstraintBase<?> object, @NotNull Map<String, Object> options, @NotNull String newName) {
            super(object, ModelMessages.model_jdbc_rename_object, options, newName);
        }

        @Override
        public void updateModel() {
            super.updateModel();
            PostgreIndex ownIndex = getOwnIndex(getObject());
            if (ownIndex != null) {
                renameInModel(getIndexCache(ownIndex.getTable()), ownIndex, getObject().getName());
            }
        }
    }

    /**
     * The index a saved primary key, unique or exclusion constraint owns ({@code conindid}), as the model has it read; null
     * for other constraints and when the table's indexes have not been read. A foreign key's {@code conindid} is the
     * referenced key's index, which it does not own (it may be on the same table).
     */
    @Nullable
    private static PostgreIndex getOwnIndex(@NotNull PostgreTableConstraintBase<?> constraint) {
        PostgreTableBase table = constraint.getTable();
        JDBCCompositeCache<PostgreTableContainer, PostgreTableBase, PostgreIndex, PostgreIndexColumn> indexCache = getIndexCache(table);
        if (!constraint.isPersisted() || constraint.getIndexId() == 0 || indexCache == null || !ownsIndex(constraint.getConstraintType())) {
            return null;
        }
        for (PostgreIndex index : CommonUtils.safeList(indexCache.getCachedObjects(table))) {
            if (index.getObjectId() == constraint.getIndexId()) {
                return index;
            }
        }
        return null;
    }

    /**
     * The schema's index cache, typed as its public base class (the cache class is not visible here).
     */
    private static JDBCCompositeCache<PostgreTableContainer, PostgreTableBase, PostgreIndex, PostgreIndexColumn> getIndexCache(
        @NotNull PostgreTableBase table
    ) {
        return table.getContainer().getSchema().getIndexCache();
    }

    /**
     * True for the constraint types that own their index ({@code conindid}): primary keys, unique and exclusion constraints.
     */
    static boolean ownsIndex(@NotNull DBSEntityConstraintType type) {
        return type == DBSEntityConstraintType.PRIMARY_KEY || type == DBSEntityConstraintType.UNIQUE_KEY
            || type == PostgreConstants.CONSTRAINT_EXCLUSIVE;
    }

    /**
     * Gives an object the name the server gave it as a side effect of another object's rename (a key and its index), as
     * the rename reflector does for the renamed object: the name, the cache's name key and a rename event, which the
     * explorer's node and the open documents follow.
     */
    static <T extends DBSObject & DBPNamedObject2> void renameInModel(@NotNull DBSObjectCache<?, T> cache, @NotNull T object, @NotNull String newName) {
        String oldName = object.getName();
        if (oldName.equals(newName)) {
            return;
        }
        object.setName(newName);
        cache.renameObject(object, oldName, newName);
        Map<String, Object> options = new LinkedHashMap<>();
        options.put(DBEObjectRenamer.PROP_OLD_NAME, oldName);
        options.put(DBEObjectRenamer.PROP_NEW_NAME, newName);
        DBUtils.fireObjectUpdate(object, options, DBPEvent.RENAME);
    }
}
