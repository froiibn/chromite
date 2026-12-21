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
package com.seizia.chromite.ext.generic.edit;

import org.jkiss.code.NotNull;
import org.jkiss.code.Nullable;
import org.jkiss.dbeaver.DBException;
import com.seizia.chromite.ext.generic.model.GenericObjectContainer;
import com.seizia.chromite.ext.generic.model.GenericProcedure;
import com.seizia.chromite.ext.generic.model.GenericStructContainer;
import com.seizia.chromite.ext.generic.model.meta.GenericMetaModel;
import com.seizia.chromite.model.DBPDataSource;
import com.seizia.chromite.model.edit.DBECommandContext;
import com.seizia.chromite.model.edit.DBEPersistAction;
import com.seizia.chromite.model.exec.DBCException;
import com.seizia.chromite.model.exec.DBCExecutionContext;
import com.seizia.chromite.model.exec.DBCFeatureNotSupportedException;
import com.seizia.chromite.model.impl.edit.SQLDatabasePersistAction;
import com.seizia.chromite.model.impl.sql.edit.SQLObjectEditor;
import com.seizia.chromite.model.messages.ModelMessages;
import com.seizia.chromite.model.runtime.DBRProgressMonitor;
import com.seizia.chromite.model.struct.DBSObject;
import com.seizia.chromite.model.struct.cache.DBSObjectCache;
import com.seizia.chromite.model.struct.cache.ListCache;

import java.util.List;
import java.util.Map;

/**
 * Generic procedure manager
 *
 * 설계: DROP이 루틴을 가리키는 글은 메타 모델이 쓴다({@code getProcedureDropTarget}). 같은 이름의 루틴을 가르는 서버(메타 모델의
 * {@code supportsOverloadedProcedureNames})에서는 루틴의 입력 인수 형식({@code getProcedureSignature})이나 특정 이름(Db2·HSQLDB의
 * {@code DROP SPECIFIC FUNCTION})으로 그 루틴 하나를 가리킨다. 그것을 읽지 못하면 인수 없는 이름으로 대신하지 않고 오류를 낸다. 인수 없는
 * 이름은 같은 이름이 여럿이면 서버가 거절하고, 하나만 남았으면 고르지 않은 루틴이라도 그 이름의 루틴을 지운다.
 *
 * 변경 이력:
 * - 2026-12-21 Chromite: 서명을 메타 모델에서 받고, 읽지 못하면 인수 없는 이름을 쓰던 것을 오류로 바꿈 (결함 628,
 *   docs/chromite/model-fixes.md "일반 PostgreSQL 모델의 루틴 지우기")
 * - 2026-12-21 Chromite: DROP 뒤의 글 전체(종류, SPECIFIC, 이름이나 서명)를 메타 모델에서 받음. 특정 이름으로 가리키는 서버는 종류 앞에
 *   SPECIFIC을 쓴다 (결함 657, docs/chromite/model-fixes.md "다른 서버의 일반 모델 루틴 지우기")
 */
public class GenericProcedureManager extends SQLObjectEditor<GenericProcedure, GenericStructContainer> {

    @Override
    public long getMakerOptions(@NotNull DBPDataSource dataSource) {
        return FEATURE_EDITOR_ON_CREATE;
    }

    @Nullable
    @Override
    public DBSObjectCache<? extends DBSObject, GenericProcedure> getObjectsCache(GenericProcedure object) {
        GenericStructContainer container = object.getContainer();
        return new ListCache<>(((GenericObjectContainer) container).getProcedureCache());
    }

    @Override
    protected GenericProcedure createDatabaseObject(
        @NotNull DBRProgressMonitor monitor, @NotNull DBECommandContext context, @NotNull final Object container,
        @Nullable Object from, @NotNull Map<String, Object> options
    ) throws DBException {
        throw new DBCFeatureNotSupportedException();
    }

    @Override
    protected void addObjectCreateActions(@NotNull DBRProgressMonitor monitor, @NotNull DBCExecutionContext executionContext, @NotNull List<DBEPersistAction> actions, @NotNull ObjectCreateCommand command, @NotNull Map<String, Object> options) throws DBCException {
        throw new DBCFeatureNotSupportedException();
    }

    @Override
    protected void addObjectDeleteActions(@NotNull DBRProgressMonitor monitor, @NotNull DBCExecutionContext executionContext, @NotNull List<DBEPersistAction> actions, @NotNull ObjectDeleteCommand command, @NotNull Map<String, Object> options) throws DBException {
        GenericProcedure object = command.getObject();
        GenericMetaModel metaModel = object.getDataSource().getMetaModel();
        actions.add(
            new SQLDatabasePersistAction(
                ModelMessages.model_jdbc_drop_table,
                "DROP " + metaModel.getProcedureDropTarget(monitor, object))
        );
    }

    @Override
    public boolean canCreateObject(@NotNull Object container) {
        return false;
    }

    @Override
    public boolean canDeleteObject(@NotNull GenericProcedure object) {
        return true;
    }

}
