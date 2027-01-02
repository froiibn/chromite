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
import com.seizia.chromite.ext.mssql.SQLServerConstants;
import com.seizia.chromite.ext.mssql.model.SQLServerIndexOptions;
import com.seizia.chromite.ext.mssql.model.SQLServerTable;
import com.seizia.chromite.ext.mssql.model.SQLServerTableBase;
import com.seizia.chromite.ext.mssql.model.SQLServerTableIndex;
import com.seizia.chromite.ext.mssql.model.SQLServerTableType;
import com.seizia.chromite.ext.mssql.model.SQLServerTableUniqueKey;
import com.seizia.chromite.model.DBUtils;
import com.seizia.chromite.model.edit.DBECommandContext;
import com.seizia.chromite.model.edit.DBEPersistAction;
import com.seizia.chromite.model.exec.DBCExecutionContext;
import com.seizia.chromite.model.impl.edit.DBECommandAbstract;
import com.seizia.chromite.model.impl.edit.SQLDatabasePersistAction;
import com.seizia.chromite.model.impl.sql.edit.SQLObjectEditor;
import com.seizia.chromite.model.impl.sql.edit.struct.SQLConstraintManager;
import com.seizia.chromite.model.messages.ModelMessages;
import com.seizia.chromite.model.runtime.DBRProgressMonitor;
import com.seizia.chromite.model.struct.DBSEntityConstraintType;
import com.seizia.chromite.model.struct.DBSObject;
import com.seizia.chromite.model.struct.cache.DBSObjectCache;
import com.seizia.chromite.model.struct.rdb.DBSIndexType;
import org.jkiss.utils.CommonUtils;

import java.util.List;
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
 * 키의 선언({@link #getNestedDeclaration})은 테이블이나 키의 인덱스가 파티션 구성표에 있고 키의 인덱스가 테이블과 다른 곳에 있을 때만 그 곳을
 * {@code ON}으로 쓴다. {@code ON}이 없는 키는 테이블이 놓인 곳에 만들어지므로, 파티션된 테이블의 정렬되지 않은 고유 키(분할 열이 키에 없음)는
 * 1908로 실패한다. 파일 그룹에만 있는 테이블과 키의 글은 전과 같다.
 * 키의 형식({@link #getAddConstraintTypeClause})은 키의 인덱스가 SQL Server의 기본과 다를 때만 {@code CLUSTERED}·{@code NONCLUSTERED}를
 * 붙인다: 기본 키는 클러스터형이 기본이라 {@code PRIMARY KEY NONCLUSTERED}, 고유 키는 비클러스터형이 기본이라 {@code UNIQUE CLUSTERED}.
 * 붙이지 않으면 비클러스터형 기본 키가 클러스터형으로 만들어져, 뒤따르는 테이블의 클러스터형 인덱스가 1902로 실패한다. 기본과 같은 키는
 * 쓰지 않아 대부분의 테이블 글은 전과 같다. 인덱스를 모르는 키(디자이너나 New가 새로 만든 키)는 서버의 기본을 따른다.
 * 저장된 키를 지우고 다른 열로 다시 만드는 키(테이블 디자이너의 PK 확인란: 그 키를 복사 원본으로 넘긴다, {@link #createDatabaseObject})는 옛 키의
 * 인덱스를 들고 있어, 클러스터형·옵션({@code WITH})·놓인 곳({@code ON})·열 방향({@link SQLServerTableUniqueKey#addAttributeReference})이 옛 키와
 * 같게 쓰인다. 옵션은 서버의 기본과 다른 것만 쓴다({@link SQLServerIndexOptions}).
 * 놓인 곳({@code SQLServerTable#getDataSpaces})은 처음 쓸 때 읽어 새로 고칠 때까지 두므로, 디자이너가 저장 전에 만드는 글이 읽은 것을 옛 키를
 * 지운 뒤 만드는 저장 글도 쓴다.
 *
 * 변경 이력:
 * - 2026-12-15 Chromite: 키를 지운 뒤 같은 이름의 인덱스가 새로 고침 전까지 모델에 남던 것을 고침(앱 변경 374,
 *   docs/chromite/swing-explorer-object-actions.md "SQL Server 키를 지운 뒤 남던 인덱스")
 * - 2026-12-20 Chromite: 파티션이 걸린 테이블·키의 선언에 키의 인덱스가 놓인 곳({@code ON [fg]}, {@code ON [ps]([열])})을 씀
 *   (작업 597, docs/chromite/mssql-schema-ddl.md "파티션")
 * - 2026-12-20 Chromite: 키의 인덱스가 기본과 다르면 {@code PRIMARY KEY NONCLUSTERED}, {@code UNIQUE CLUSTERED}로 씀. 비클러스터형 기본 키와
 *   다른 클러스터형 인덱스가 있는 테이블의 DDL이 1902로 실패했다 (결함 600, docs/chromite/mssql-schema-ddl.md "키의 클러스터형")
 * - 2026-12-20 Chromite: 저장된 키를 복사 원본으로 받은 새 키가 그 키의 인덱스를 들고, 그 키의 선언이 저장된 키처럼 {@code ON}을 씀. 테이블
 *   디자이너가 열을 바꾸며 다시 만든 키가 서버의 기본으로 만들어졌다 (결함 609, docs/chromite/mssql-schema-ddl.md "키의 클러스터형")
 * - 2026-12-29 Chromite: 키의 옵션을 {@code WITH}로 씀. {@code IGNORE_DUP_KEY}를 잃은 키는 원본이 받는 중복된 행에서 넣기를 멈췄다
 *   (작업 1064, docs/chromite/mssql-schema-ddl.md "인덱스와 키의 옵션")
 * - 2026-12-29 Chromite: 메모리 최적화 테이블의 해시 키를 {@code NONCLUSTERED HASH}로 씀 (작업 1270, docs/chromite/mssql-schema-ddl.md "메모리 최적화 테이블")
 * - 2027-01-02 Chromite: 저장된 키를 복사 원본으로 받은 새 키에 그 키와 인덱스의 설명을 씀 (작업 1484,
 *   docs/chromite/swing-table-designer.md "다시 만드는 키의 설명")
 */
public class SQLServerUniqueKeyManager extends SQLConstraintManager<SQLServerTableUniqueKey, SQLServerTableBase> {

    // What can't be read, in the error that stops the declaration
    private static final String PARTITION_SCHEME = "partition scheme"; //$NON-NLS-1$
    private static final String INDEX_OPTIONS = "index options"; //$NON-NLS-1$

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
    public StringBuilder getNestedDeclaration(
        @NotNull DBRProgressMonitor monitor,
        @NotNull SQLServerTableBase owner,
        @NotNull DBECommandAbstract<SQLServerTableUniqueKey> command,
        @NotNull Map<String, Object> options
    ) {
        StringBuilder decl = super.getNestedDeclaration(monitor, owner, command, options);
        SQLServerTableUniqueKey key = command.getObject();
        // A saved key, or a key that replaces one (it holds the replaced key's index); a new key has no index
        SQLServerTableIndex index = key.getIndex();
        if (index == null || !(owner instanceof SQLServerTable table)) {
            return decl;
        }
        try {
            SQLServerIndexOptions indexOptions = index.isPersisted() ? table.getIndexOptions(monitor, index.getObjectId()) : null;
            List<String> keyOptions = indexOptions == null ? List.of() : indexOptions.getDeclarationOptions(options);
            if (!keyOptions.isEmpty()) {
                decl.append(" WITH (").append(String.join(", ", keyOptions)).append(")"); //$NON-NLS-1$ //$NON-NLS-2$ //$NON-NLS-3$
            }
        } catch (DBException e) {
            throw SQLObjectEditor.ColumnsReadException.carry(INDEX_OPTIONS, key, e);
        }
        try {
            SQLServerTable.DataSpace tableSpace = table.getTableDataSpace(monitor);
            SQLServerTable.DataSpace keySpace = table.getDataSpaces(monitor).get(index.getObjectId());
            if (tableSpace != null && keySpace != null && !keySpace.equals(tableSpace)
                && (keySpace.partitionScheme() || tableSpace.partitionScheme())) {
                decl.append(" ON ").append(keySpace.clause()); //$NON-NLS-1$
            }
        } catch (DBException e) {
            throw SQLObjectEditor.ColumnsReadException.carry(PARTITION_SCHEME, key, e);
        }
        return decl;
    }

    /**
     * The key type with the clustering of the key's index where it is not SQL Server's default for that key type: a primary
     * key is clustered and a unique key nonclustered unless the declaration says otherwise. A key without an index (a new key
     * of the designer or New) is left to the server's default; a key that replaces a saved key has that key's index.
     */
    @NotNull
    @Override
    protected String getAddConstraintTypeClause(SQLServerTableUniqueKey constraint) {
        String clause = super.getAddConstraintTypeClause(constraint);
        SQLServerTableIndex index = constraint.getIndex();
        if (index == null) {
            return clause;
        }
        DBSIndexType indexType = index.getIndexType();
        if (DBSIndexType.HASHED.equals(indexType)) {
            // A key of a memory-optimized table
            return clause + " NONCLUSTERED HASH"; //$NON-NLS-1$
        }
        if (constraint.getConstraintType() == DBSEntityConstraintType.PRIMARY_KEY
            && SQLServerConstants.INDEX_TYPE_NON_CLUSTERED.equals(indexType)) {
            return clause + " NONCLUSTERED"; //$NON-NLS-1$
        }
        if (constraint.getConstraintType() == DBSEntityConstraintType.UNIQUE_KEY && DBSIndexType.CLUSTERED.equals(indexType)) {
            return clause + " CLUSTERED"; //$NON-NLS-1$
        }
        return clause;
    }

    /**
     * A new key. Created from a saved key of the same table ({@code from}: the table designer drops that key and creates it
     * again with other columns), it takes that key's index, so that its declaration keeps what the index says: the clustering,
     * the data space and the column directions. Without it the key came back with the server's defaults. It takes the
     * description too.
     */
    @Override
    protected SQLServerTableUniqueKey createDatabaseObject(
        @NotNull DBRProgressMonitor monitor,
        @NotNull DBECommandContext context,
        @NotNull Object container,
        @Nullable Object from,
        @NotNull Map<String, Object> options
    ) {
        SQLServerTable table = (SQLServerTable) container;
        SQLServerTableUniqueKey replaced = from instanceof SQLServerTableUniqueKey source && source.isPersisted() && source.getTable() == table
            ? source : null;
        return new SQLServerTableUniqueKey(
            table,
            "PK",
            replaced == null ? null : replaced.getDescription(),
            DBSEntityConstraintType.PRIMARY_KEY,
            replaced == null ? null : replaced.getIndex(),
            true,
            false);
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
        SQLServerTableUniqueKey key = command.getObject();
        if (key.isPersisted()) {
            return;
        }
        // Those of the saved key that this one replaces
        if (!CommonUtils.isEmpty(key.getDescription())) {
            actions.add(new SQLDatabasePersistAction("Set key comment", key.getDescriptionStatement(key.getName(), key.getDescription())));
        }
        SQLServerTableIndex index = key.getIndex();
        if (index != null && !CommonUtils.isEmpty(index.getDescription())) {
            actions.add(new SQLDatabasePersistAction("Set index comment", index.getDescriptionStatement(key.getName(), index.getDescription())));
        }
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
