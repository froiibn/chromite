/*
 * Chromite - Database Workbench
 * Copyright (C) 2026 Chromite contributors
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
import com.seizia.chromite.ext.generic.edit.GenericSequenceManager;
import com.seizia.chromite.ext.generic.model.GenericSequence;
import com.seizia.chromite.ext.generic.model.GenericStructContainer;
import com.seizia.chromite.model.DBPScriptObject;
import com.seizia.chromite.model.edit.DBEPersistAction;
import com.seizia.chromite.model.exec.DBCExecutionContext;
import com.seizia.chromite.model.impl.sql.edit.SQLObjectEditor;
import com.seizia.chromite.model.runtime.DBRProgressMonitor;

import java.util.List;
import java.util.Map;

/**
 * Sequence manager of the generic SQL Server model.
 *
 * 설계: {@code DROP SEQUENCE}는 DB 이름을 앞에 받지 않으므로(Msg 166) 시퀀스의 DDL 이름({@code 스키마.이름},
 * {@code SQLServerGenericSequence.getFullyQualifiedName})을 쓰는 상위 관리자의 문장을 그대로 두고, 이 모델의 다른 관리자와 전용 드라이버의
 * 관리자처럼 시퀀스의 DB로 갔다가 돌아오는 {@code USE} 쌍을 둔다({@link SQLServerGenericDatabaseSwitch}: 세션의 DB를 모르면 지우지 않고 오류,
 * 명령 옵션 {@link DBPScriptObject#OPTION_SKIP_DEFAULTS_RESTORE}(Schema Compare 글)이면 돌아오는 {@code USE} 없음).
 *
 * 변경 이력:
 * - 2026-12-20 최초 작성. 일반 모델의 시퀀스 지우기가 {@code DROP SEQUENCE db.s.n}을 써서 Msg 166으로 실패했다
 *   (결함 569, docs/chromite/model-fixes.md "일반 SQL Server 모델의 시퀀스")
 * - 2026-12-20 {@code USE} 쌍과 세션의 DB 판단을 트리거·루틴·뷰·인덱스 관리자와 함께 쓰는 {@link SQLServerGenericDatabaseSwitch}로 옮김. 동작은
 *   같다 (결함 576, docs/chromite/model-fixes.md "일반 SQL Server 모델의 다른 DB 개체")
 */
public class SQLServerGenericSequenceManager extends GenericSequenceManager {

    @Override
    protected void addObjectDeleteActions(
        @NotNull DBRProgressMonitor monitor,
        @NotNull DBCExecutionContext executionContext,
        @NotNull List<DBEPersistAction> actions,
        @NotNull SQLObjectEditor<GenericSequence, GenericStructContainer>.ObjectDeleteCommand command,
        @NotNull Map<String, Object> options
    ) throws DBException {
        GenericSequence sequence = command.getObject();
        SQLServerGenericDatabaseSwitch.addActionsInDatabase(executionContext, actions, sequence,
            sequence.getParentObject() instanceof GenericStructContainer container ? container.getCatalog() : null,
            "DROP SEQUENCE", options, () -> super.addObjectDeleteActions(monitor, executionContext, actions, command, options));
    }
}
