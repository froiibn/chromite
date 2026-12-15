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

import org.jkiss.code.NotNull;
import org.jkiss.code.Nullable;
import com.seizia.chromite.ext.mssql.model.SQLServerTable;
import com.seizia.chromite.ext.mssql.model.SQLServerTableBase;
import com.seizia.chromite.ext.mssql.model.SQLServerTableIndex;
import com.seizia.chromite.ext.mssql.model.SQLServerTableType;
import com.seizia.chromite.ext.mssql.model.SQLServerTableUniqueKey;
import com.seizia.chromite.model.DBUtils;
import com.seizia.chromite.model.edit.DBECommandContext;
import com.seizia.chromite.model.impl.sql.edit.struct.SQLConstraintManager;
import com.seizia.chromite.model.messages.ModelMessages;
import com.seizia.chromite.model.runtime.DBRProgressMonitor;
import com.seizia.chromite.model.struct.DBSEntityConstraintType;
import com.seizia.chromite.model.struct.DBSObject;
import com.seizia.chromite.model.struct.cache.DBSObjectCache;

import java.util.Map;

/**
 * SQL server unique constraint manager
 *
 * 설계: SQL Server의 기본 키·고유 키는 같은 이름의 인덱스로 서버에 있고, 모델도 키({@link SQLServerTableUniqueKey})와 그 인덱스
 * ({@link SQLServerTableIndex}, {@link SQLServerTableUniqueKey#getIndex})를 서로 다른 캐시(스키마의 고유 제약 조건 캐시와 인덱스 캐시)에
 * 둔다. {@code ALTER TABLE … DROP CONSTRAINT}는 그 인덱스도 지우므로, 키의 삭제 명령({@link UniqueKeyDeleteCommand})은 저장된 뒤
 * 키의 캐시와 함께 인덱스 캐시에서도 그 인덱스를 빼고 인덱스의 제거 이벤트를 보낸다. 이벤트는 탐색기의 Indexes 노드를, 캐시는 테이블 DDL
 * ({@code SQLServerTableManager#isIncludeIndexInDDL}: 키가 없는 고유 인덱스는 {@code CREATE UNIQUE INDEX}로 나간다)을 맞춘다.
 * 테이블 전체를 다시 읽지 않는 것은 다른 관리자처럼 명령이 바꾼 것만 모델에 반영하기 위해서다(테이블 디자이너는 저장 뒤 스스로 다시 읽는다).
 *
 * 변경 이력:
 * - 2026-12-15 Chromite: 키를 지운 뒤 같은 이름의 인덱스가 새로 고침 전까지 모델에 남던 것을 고침(앱 변경 374,
 *   docs/chromite/swing-explorer-object-actions.md "SQL Server 키를 지운 뒤 남던 인덱스")
 */
public class SQLServerUniqueKeyManager extends SQLConstraintManager<SQLServerTableUniqueKey, SQLServerTableBase> {

    @Nullable
    @Override
    public DBSObjectCache<? extends DBSObject, SQLServerTableUniqueKey> getObjectsCache(SQLServerTableUniqueKey object)
    {
        return object.getParentObject().getContainer().getUniqueConstraintCache();
    }

    @Override
    public void deleteObject(
        @NotNull DBECommandContext commandContext,
        @NotNull SQLServerTableUniqueKey object,
        @NotNull Map<String, Object> options
    ) {
        commandContext.addCommand(
            new UniqueKeyDeleteCommand(object),
            new DeleteObjectReflector<>(this),
            true);
    }

    @Override
    protected SQLServerTableUniqueKey createDatabaseObject(
        @NotNull DBRProgressMonitor monitor,
        @NotNull DBECommandContext context,
        @NotNull Object container,
        @Nullable Object from,
        @NotNull Map<String, Object> options
    ) {
        SQLServerTable table = (SQLServerTable) container;
        return new SQLServerTableUniqueKey(
            table,
            "PK",
            null,
            DBSEntityConstraintType.PRIMARY_KEY,
            null,
            false);
    }

    @Override
    protected boolean isShortNotation(SQLServerTableBase owner) {
        return owner instanceof SQLServerTableType;
    }

    @Override
    public boolean canCreateObject(@NotNull Object container) {
        return container instanceof SQLServerTable;
    }

    @Override
    protected boolean isPrimaryKeyOrdered() {
        return true;
    }

    /**
     * Delete command of a key that also takes the key's index out of the model once the drop is saved (the model is
     * updated only for executed commands). A key that was never saved has no index of its own on the server.
     */
    private class UniqueKeyDeleteCommand extends ObjectDeleteCommand {

        UniqueKeyDeleteCommand(@NotNull SQLServerTableUniqueKey object) {
            super(object, ModelMessages.model_jdbc_delete_object);
        }

        @Override
        public void updateModel() {
            super.updateModel();
            SQLServerTableUniqueKey key = getObject();
            SQLServerTableIndex index = key.getIndex();
            if (key.isPersisted() && index != null) {
                DBSObjectCache<? extends DBSObject, SQLServerTableIndex> indexCache = index.getTable().getContainer().getIndexCache();
                indexCache.removeObject(index, false);
                DBUtils.fireObjectRemove(index);
            }
        }
    }

}
