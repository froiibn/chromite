/*
 * DBeaver - Universal Database Manager
 * Copyright (C) 2010-2024 DBeaver Corp and others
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

package com.seizia.chromite.ext.mssql.edit.generic;

import org.jkiss.code.NotNull;
import org.jkiss.dbeaver.DBException;
import com.seizia.chromite.DBRuntimeException;
import com.seizia.chromite.ext.generic.edit.GenericTriggerManager;
import com.seizia.chromite.ext.mssql.SQLServerUtils;
import com.seizia.chromite.ext.mssql.model.generic.SQLServerGenericTrigger;
import com.seizia.chromite.ext.mssql.model.generic.SQLServerMetaModel;
import com.seizia.chromite.model.DBPScriptObject;
import com.seizia.chromite.model.edit.DBEPersistAction;
import com.seizia.chromite.model.exec.DBCExecutionContext;
import com.seizia.chromite.model.impl.edit.SQLDatabasePersistAction;
import com.seizia.chromite.model.runtime.DBRProgressMonitor;

import java.util.List;
import java.util.Map;

/**
 * SQLServerGenericTriggerManager
 *
 * 설계: {@code DROP TRIGGER}는 DB 이름을 받지 않으므로 트리거의 테이블 DB로 갔다가 세션의 DB로 돌아오는 {@code USE} 쌍 안에서 지운다
 * ({@link SQLServerGenericDatabaseSwitch}: 세션의 DB를 모르면 지우지 않고 오류, 명령 옵션
 * {@link DBPScriptObject#OPTION_SKIP_DEFAULTS_RESTORE}이면 돌아오는 {@code USE} 없음). SQL Server 트리거의 고치기(Modify)는 정의의
 * {@code CREATE}를 {@code ALTER}로 바꾼 {@code ALTER TRIGGER}이고(전용 드라이버의 {@code SQLServerTableTriggerManager}와 같다), 이 문장도 DB
 * 이름을 받지 않으므로 같은 {@code USE} 쌍 안에 쓴다. 이 모델은 트리거 만들기를 주지 않고({@code canCreateObject}), Sybase의 고치기는 상위
 * 관리자 그대로다(문장이 없다).
 *
 * 변경 이력:
 * - 2026-12-02 Chromite: 지우기가 명령 옵션 {@link DBPScriptObject#OPTION_SKIP_DEFAULTS_RESTORE}이면 끝의 {@code USE <기본 DB>}를 넣지 않음.
 *   개체의 DB에서 도는 글(Schema Compare)에서 그 문장이 세션을 기본 DB로 옮겼다 (docs/chromite/schema-compare.md "SQL Server: 지우기 뒤의 USE")
 * - 2026-12-20 Chromite: 세션의 DB를 실행 문맥의 기본 개체(jTDS·Sybase 항목이 읽은 DB)에서 찾음({@link SQLServerGenericDatabaseSwitch}). 기본
 *   카탈로그는 그 항목들에서 비어 있어 지우기가 {@code USE null}을 쓰려다 "Unexpected error"(NullPointerException)로 실패했다. 세션의 DB를 모르면
 *   오류를 냄 (결함 576, docs/chromite/model-fixes.md "일반 SQL Server 모델의 다른 DB 개체")
 * - 2026-12-20 Chromite: SQL Server 트리거의 Modify를 트리거의 DB에서 도는 {@code ALTER TRIGGER}로 씀. 전에는 상위 관리자가 문장을 만들지
 *   못해 "Not implemented" 오류만 났다 (결함 582, docs/chromite/model-fixes.md "일반 SQL Server 모델의 Modify와 카탈로그 없는 연결")
 * - 2026-12-20 Chromite: 클래스 Javadoc이 이 클래스를 SQLServerTableTriggerManager(전용 드라이버의 관리자)라고 부르던 것을 고침 (결함 588)
 */
public class SQLServerGenericTriggerManager extends GenericTriggerManager<SQLServerGenericTrigger> {

    @Override
    protected void addObjectDeleteActions(
        @NotNull DBRProgressMonitor monitor,
        @NotNull DBCExecutionContext executionContext,
        @NotNull List<DBEPersistAction> actions,
        @NotNull ObjectDeleteCommand command,
        @NotNull Map<String, Object> options
    ) {
        SQLServerGenericTrigger trigger = command.getObject();
        SQLServerGenericDatabaseSwitch.addActionsInDatabaseUnchecked(executionContext, actions, trigger, trigger.getTable().getCatalog(), "DROP TRIGGER",
            options, () -> super.addObjectDeleteActions(monitor, executionContext, actions, command, options));
    }

    @Override
    protected void createOrReplaceTriggerQuery(
        @NotNull DBRProgressMonitor monitor,
        @NotNull DBCExecutionContext executionContext,
        @NotNull List<DBEPersistAction> actions,
        @NotNull SQLServerGenericTrigger trigger,
        boolean create,
        @NotNull Map<String, Object> options
    ) {
        if (create || !(trigger.getDataSource().getMetaModel() instanceof SQLServerMetaModel metaModel) || !metaModel.isSqlServer()) {
            super.createOrReplaceTriggerQuery(monitor, executionContext, actions, trigger, create, options);
            return;
        }
        String definition;
        try {
            // The definition Modify has just read again (kept by the trigger)
            definition = trigger.getObjectDefinitionText(monitor, DBPScriptObject.EMPTY_OPTIONS);
        } catch (DBException e) {
            throw new DBRuntimeException(e.getMessage(), e);
        }
        SQLServerGenericDatabaseSwitch.addActionsInDatabaseUnchecked(executionContext, actions, trigger, trigger.getTable().getCatalog(), "ALTER TRIGGER",
            options, () -> actions.add(new SQLDatabasePersistAction(
                "Alter trigger", SQLServerUtils.changeCreateToAlterDDL(trigger.getDataSource().getSQLDialect(), definition), true)));
    }
}

