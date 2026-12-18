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
import com.seizia.chromite.ext.postgresql.model.*;
import com.seizia.chromite.model.DBConstants;
import com.seizia.chromite.model.DBPEvaluationContext;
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
import com.seizia.chromite.model.sql.SQLUtils;
import com.seizia.chromite.model.struct.DBSEntityConstraintType;
import com.seizia.chromite.model.struct.cache.DBSObjectCache;
import org.jkiss.utils.CommonUtils;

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
 *
 * 변경 이력:
 * - 2026-12-15 Chromite: 키를 지운 뒤 같은 이름의 인덱스가 새로 고침 전까지 모델에 남던 것을 고침(앱 변경 382,
 *   docs/chromite/swing-explorer-object-actions.md "MariaDB·MySQL·PostgreSQL 키를 지운 뒤 남던 인덱스")
 * - 2026-12-19 Chromite: 테이블 DDL 안의 저장된 제약 정의를 그 DDL의 새로 읽기 옵션으로 읽음. 처음 읽은 글을 써서 제약 이름을 바꾼 뒤에도
 *   옛 이름이 보였다 (결함 473, docs/chromite/postgresql-ddl-after-rename.md)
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
        @NotNull Map<String, Object> options)
    {
        return new PostgreTableConstraint((PostgreTableBase) container, "NewConstraint", DBSEntityConstraintType.UNIQUE_KEY);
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
        if (command.getProperty(DBConstants.PROP_ID_DESCRIPTION) != null) {
            addConstraintCommentAction(actionList, command.getObject());
        }
    }

    static void addConstraintCommentAction(List<DBEPersistAction> actionList, PostgreTableConstraintBase<?> constr) {
        actionList.add(new SQLDatabasePersistAction(
            "Comment sequence",
            "COMMENT ON CONSTRAINT " + DBUtils.getQuotedIdentifier(constr) + " ON " + constr.getTable().getFullyQualifiedName(DBPEvaluationContext.DDL) +
                " IS " + SQLUtils.quoteString(constr, constr.getDescription())));
    }

    @Override
    protected String getDropConstraintPattern(PostgreTableConstraintBase<?> constraint)
    {
        return "ALTER TABLE " + PATTERN_ITEM_TABLE + " DROP CONSTRAINT " + PATTERN_ITEM_CONSTRAINT; //$NON-NLS-1$ //$NON-NLS-2$ //$NON-NLS-3$
    }

    @Override
    public void renameObject(@NotNull DBECommandContext commandContext, @NotNull PostgreTableConstraintBase<?> object, @NotNull Map<String, Object> options, @NotNull String newName) throws DBException {
        processObjectRename(commandContext, object, options, newName);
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
                                " RENAME CONSTRAINT " + DBUtils.getQuotedIdentifier(dataSource, command.getOldName()) + //$NON-NLS-1$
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
            PostgreTableConstraintBase<?> constraint = getObject();
            DBSEntityConstraintType type = constraint.getConstraintType();
            PostgreTableBase table = constraint.getTable();
            JDBCCompositeCache<PostgreTableContainer, PostgreTableBase, PostgreIndex, PostgreIndexColumn> indexCache =
                table.getContainer().getSchema().getIndexCache();
            if (!constraint.isPersisted() || constraint.getIndexId() == 0 || indexCache == null
                || (type != DBSEntityConstraintType.PRIMARY_KEY && type != DBSEntityConstraintType.UNIQUE_KEY
                    && type != PostgreConstants.CONSTRAINT_EXCLUSIVE)) {
                return;
            }
            PostgreIndex ownIndex = null;
            for (PostgreIndex index : CommonUtils.safeList(indexCache.getCachedObjects(table))) {
                if (index.getObjectId() == constraint.getIndexId()) {
                    ownIndex = index;
                }
            }
            if (ownIndex != null) {
                indexCache.removeObject(ownIndex, false);
                DBUtils.fireObjectRemove(ownIndex);
            }
        }
    }
}
