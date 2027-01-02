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
package com.seizia.chromite.ext.mysql.edit;

import org.jkiss.code.NotNull;
import org.jkiss.code.Nullable;
import org.jkiss.dbeaver.DBException;
import com.seizia.chromite.ext.mysql.MySQLConstants;
import com.seizia.chromite.ext.mysql.model.*;
import com.seizia.chromite.model.DBPEvaluationContext;
import com.seizia.chromite.model.DBUtils;
import com.seizia.chromite.model.edit.DBECommandContext;
import com.seizia.chromite.model.edit.DBEObjectRenamer;
import com.seizia.chromite.model.edit.DBEPersistAction;
import com.seizia.chromite.model.exec.DBCExecutionContext;
import com.seizia.chromite.model.impl.edit.SQLDatabasePersistAction;
import com.seizia.chromite.model.impl.jdbc.cache.JDBCCompositeCache;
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
 * MySQL index manager
 *
 * 설계: 서버에서 기본 키·고유 키와 같은 이름의 인덱스는 한 개체라 {@code ALTER TABLE … DROP INDEX}로 키도 지워진다(MariaDB 11·MySQL 8.4에서 확인,
 * {@code PRIMARY}도 같음). 모델은 키(고유 키 캐시)와 인덱스(인덱스 캐시)를 따로 두므로, 인덱스의 삭제가 실행된 뒤
 * ({@link IndexDeleteCommand#updateModel}) 같은 테이블의 같은 이름 키도 고유 키 캐시에서 빼고 제거 이벤트를 보낸다. 반대쪽(키 삭제)은
 * {@link MySQLConstraintManager}가 맞춘다.
 *
 * 변경 이력:
 * - 2026-12-15 Chromite: 키의 인덱스를 지운 뒤 키가 새로 고침 전까지 모델에 남던 것을 고침(앱 변경 382,
 *   docs/chromite/swing-explorer-object-actions.md "MariaDB·MySQL·PostgreSQL 키를 지운 뒤 남던 인덱스")
 * - 2026-12-29 Chromite: 이름을 바꿀 때 옛 이름을 서버의 이름으로 쌈. 따옴표로 싸인 것처럼 보이는 이름은 다른 객체를 가리켰다 (작업 869 PR 2,
 *   docs/chromite/model-fixes.md "따옴표로 싸인 것처럼 보이는 이름")
 * - 2027-01-02 Chromite: 인덱스의 CREATE 문에 설명을 씀. 고유 여부나 종류를 바꾸느라 다시 만든 인덱스가 설명을 잃었다 (작업 1484,
 *   docs/chromite/swing-object-properties.md "다시 만드는 객체의 설명")
 */
public class MySQLIndexManager extends SQLIndexManager<MySQLTableIndex, MySQLTable> implements DBEObjectRenamer<MySQLTableIndex> {

    @Nullable
    @Override
    public DBSObjectCache<MySQLCatalog, MySQLTableIndex> getObjectsCache(MySQLTableIndex object)
    {
        return object.getTable().getContainer().getIndexCache();
    }

    @Override
    public void deleteObject(
        @NotNull DBECommandContext commandContext,
        @NotNull MySQLTableIndex object,
        @NotNull Map<String, Object> options
    ) {
        commandContext.addCommand(
            new IndexDeleteCommand(object),
            new DeleteObjectReflector<>(this),
            true);
    }

    @Override
    protected MySQLTableIndex createDatabaseObject(
        @NotNull DBRProgressMonitor monitor,
        @NotNull DBECommandContext context,
        @NotNull Object container,
        @Nullable Object from,
        @NotNull Map<String, Object> options
    ) {
        return new MySQLTableIndex(
            (MySQLTable) container,
            false,
            null,
            DBSIndexType.OTHER,
            null,
            false);
    }

    @Override
    protected String getDropIndexPattern(MySQLTableIndex index)
    {
        return "ALTER TABLE " + PATTERN_ITEM_TABLE + " DROP INDEX " + PATTERN_ITEM_INDEX_SHORT; //$NON-NLS-1$ //$NON-NLS-2$
    }

    protected void appendIndexType(MySQLTableIndex index, StringBuilder decl) {
        DBSIndexType indexType = index.getIndexType();
        if (indexType != MySQLConstants.INDEX_TYPE_FULLTEXT) {
            decl.append(" USING ").append(indexType.getId());
        }
    }

    protected void appendIndexModifiers(MySQLTableIndex index, StringBuilder decl) {
        if (index.getIndexType() == MySQLConstants.INDEX_TYPE_FULLTEXT) {
            decl.append(" FULLTEXT");
        } else {
            super.appendIndexModifiers(index, decl);
        }
    }

    protected void appendIndexColumnModifiers(DBRProgressMonitor monitor, StringBuilder decl, DBSTableIndexColumn indexColumn) {
        final String subPart = ((MySQLTableIndexColumn) indexColumn).getSubPart();
        if (!CommonUtils.isEmpty(subPart)) {
            decl.append(" (").append(subPart).append(")");
        }
        if (!indexColumn.isAscending()) {
            decl.append(" DESC"); //$NON-NLS-1$
        }
    }

    @Override
    protected void appendIndexOptions(MySQLTableIndex index, StringBuilder decl) {
        if (!CommonUtils.isEmpty(index.getDescription())) {
            decl.append(" COMMENT ").append(SQLUtils.quoteString(index, index.getDescription())); //$NON-NLS-1$
        }
    }

    @Override
    protected void addObjectModifyActions(@NotNull DBRProgressMonitor monitor, @NotNull DBCExecutionContext executionContext, @NotNull List<DBEPersistAction> actionList, @NotNull ObjectChangeCommand command, @NotNull Map<String, Object> options) throws DBException {
        addObjectDeleteActions(monitor, executionContext, actionList, new ObjectDeleteCommand(command.getObject(), command.getTitle()), options);
        addObjectCreateActions(monitor, executionContext, actionList, makeCreateCommand(command.getObject(), options), options);
    }

    @Override
    public void renameObject(@NotNull DBECommandContext commandContext, @NotNull MySQLTableIndex object, @NotNull Map<String, Object> options, @NotNull String newName) throws DBException {
        processObjectRename(commandContext, object, options, newName);
    }

    @Override
    protected void addObjectRenameActions(@NotNull DBRProgressMonitor monitor, @NotNull DBCExecutionContext executionContext, @NotNull List<DBEPersistAction> actions, @NotNull ObjectRenameCommand command, @NotNull Map<String, Object> options)
    {
        final MySQLDataSource dataSource = command.getObject().getDataSource();
        actions.add(
            new SQLDatabasePersistAction(
                "Rename table",
                "ALTER TABLE " + command.getObject().getTable().getFullyQualifiedName(DBPEvaluationContext.DDL) +
                    "\nRENAME INDEX " + dataSource.getSQLDialect().getQuotedObjectName(command.getOldName()) +
                    " TO " + DBUtils.getQuotedIdentifier(dataSource, command.getNewName())) //$NON-NLS-1$
        );
    }

    /**
     * Delete command that also takes the key of the same name (primary or unique key) out of the model once the drop has
     * been executed (the model is updated only for executed commands).
     */
    private class IndexDeleteCommand extends ObjectDeleteCommand {

        IndexDeleteCommand(@NotNull MySQLTableIndex object) {
            super(object, ModelMessages.model_jdbc_delete_object);
        }

        @Override
        public void updateModel() {
            super.updateModel();
            MySQLTableIndex index = getObject();
            if (index.isPersisted()) {
                // The server drops the key with its index (they are one object there)
                MySQLTable table = index.getTable();
                JDBCCompositeCache<MySQLCatalog, MySQLTable, MySQLTableConstraint, MySQLTableConstraintColumn> keyCache =
                    table.getContainer().getUniqueKeyCache();
                MySQLTableConstraint key = DBUtils.findObject(keyCache.getCachedObjects(table), index.getName(), true);
                if (key != null) {
                    keyCache.removeObject(key, false);
                    DBUtils.fireObjectRemove(key);
                }
            }
        }
    }
}
