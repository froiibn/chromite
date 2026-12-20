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
import org.jkiss.dbeaver.DBException;
import com.seizia.chromite.ext.mssql.model.SQLServerDataType;
import com.seizia.chromite.ext.mssql.model.SQLServerSchema;
import com.seizia.chromite.model.DBPDataSource;
import com.seizia.chromite.model.DBPEvaluationContext;
import com.seizia.chromite.model.edit.DBECommandContext;
import com.seizia.chromite.model.edit.DBEPersistAction;
import com.seizia.chromite.model.exec.DBCExecutionContext;
import com.seizia.chromite.model.impl.edit.SQLDatabasePersistAction;
import com.seizia.chromite.model.runtime.DBRProgressMonitor;
import com.seizia.chromite.model.struct.DBSObject;
import com.seizia.chromite.model.struct.cache.DBSObjectCache;

import java.util.List;
import java.util.Map;

/**
 * SQL Server user type manager: DROP TYPE of an alias, table or CLR type.
 *
 * 설계: DROP TYPE은 DB 이름을 앞에 받지 않으므로(형식 이름은 접두사를 하나만 받는다) 형식의 DDL 이름({@code 스키마.형식})을 쓰고, 다른 관리자처럼
 * 형식의 DB로 갔다가 돌아오는 {@code USE} 쌍을 둔다({@link SQLServerObjectManager}).
 *
 * 변경 이력:
 * - 2026-12-20 Chromite: 지우기에 형식의 DB로 가는 {@code USE} 쌍을 둠. 연결의 기본 DB가 형식의 DB와 다르면 DROP TYPE이 기본 DB에서 돌아
 *   218("Could not find the type")로 실패하거나 기본 DB의 같은 이름 형식을 지울 수 있었다 (결함 565, docs/chromite/mssql-schema-ddl.md)
 */
public class SQLServerDataTypeManager extends SQLServerObjectManager<SQLServerDataType, SQLServerSchema> {

    @Override
    public boolean canEditObject(@NotNull SQLServerDataType object) {
        return false;
    }

    @Override
    public boolean canCreateObject(@NotNull Object container) {
        return false;
    }

    @Override
    public boolean canDeleteObject(@NotNull SQLServerDataType object) {
        return object.isUserType();
    }

    @Override
    protected SQLServerDataType createDatabaseObject(
        @NotNull DBRProgressMonitor monitor,
        @NotNull DBECommandContext context,
        @NotNull Object container,
        @Nullable Object copyFrom,
        @NotNull Map<String, Object> options
    ) throws DBException {
        throw new IllegalStateException("Not implemented");
    }

    @Override
    protected void addObjectCreateActions(@NotNull DBRProgressMonitor monitor, @NotNull DBCExecutionContext executionContext, @NotNull List<DBEPersistAction> actions, @NotNull ObjectCreateCommand command, @NotNull Map<String, Object> options) throws DBException {
        throw new IllegalStateException("Not implemented");
    }

    @Override
    protected void addObjectDeleteActions(@NotNull DBRProgressMonitor monitor, @NotNull DBCExecutionContext executionContext, @NotNull List<DBEPersistAction> actions, @NotNull ObjectDeleteCommand command, @NotNull Map<String, Object> options) {
        SQLServerDataType type = command.getObject();
        addDatabaseSwitchAction1(executionContext, actions, type.getDatabase());
        actions.add(
                new SQLDatabasePersistAction("Drop type", "DROP TYPE " + type.getFullyQualifiedName(DBPEvaluationContext.DDL)) //$NON-NLS-2$
        );
        addDatabaseSwitchAction2(executionContext, actions, type.getDatabase(), options);
    }

    @Override
    public long getMakerOptions(@NotNull DBPDataSource dataSource) {
        return FEATURE_EDITOR_ON_CREATE;
    }

    @Nullable
    @Override
    public DBSObjectCache<? extends DBSObject, SQLServerDataType> getObjectsCache(SQLServerDataType object) {
        return object.getContainer().getDataTypesCache();
    }
}
