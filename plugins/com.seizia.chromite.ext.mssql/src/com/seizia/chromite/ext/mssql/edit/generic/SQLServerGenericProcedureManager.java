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
import com.seizia.chromite.ext.generic.edit.GenericProcedureManager;
import com.seizia.chromite.ext.generic.model.GenericProcedure;
import com.seizia.chromite.ext.mssql.model.generic.SQLServerMetaModel;
import com.seizia.chromite.model.DBUtils;
import com.seizia.chromite.model.edit.DBEPersistAction;
import com.seizia.chromite.model.exec.DBCExecutionContext;
import com.seizia.chromite.model.impl.edit.SQLDatabasePersistAction;
import com.seizia.chromite.model.messages.ModelMessages;
import com.seizia.chromite.model.runtime.DBRProgressMonitor;
import com.seizia.chromite.model.struct.rdb.DBSProcedureType;

import java.util.List;
import java.util.Map;

/**
 * SQL Server Generic procedure manager
 *
 * 설계: 전용 드라이버({@code SQLServerProcedureManager})처럼 루틴의 종류로 {@code DROP PROCEDURE}·{@code DROP FUNCTION}을 쓴다. 이름은
 * {@code 스키마.이름}이다(SQL Server의 DROP은 데이터베이스 이름을 받지 않는다). 그래서 루틴의 DB로 갔다가 세션의 DB로 돌아오는 {@code USE} 쌍 안에서
 * 지운다({@link SQLServerGenericDatabaseSwitch}: 세션의 DB를 모르면 지우지 않고 오류). 종류는 메타 모델이 카탈로그에서 읽은 경우만 믿는다
 * ({@link SQLServerMetaModel#readsRoutineKinds}). 그 밖(SQL Server 2000 등)에서는 JDBC 메타데이터가 모든 루틴을 함수로 주므로 전처럼
 * {@code DROP PROCEDURE}다.
 *
 * 변경 이력:
 * - 2026-12-20 Chromite: 함수를 {@code DROP FUNCTION}으로 지움. 모든 루틴을 {@code DROP PROCEDURE}로 써서 함수 삭제가 3705로 실패했다
 *   (결함 562, docs/chromite/model-fixes.md "일반 SQL Server 모델의 루틴 삭제")
 * - 2026-12-20 Chromite: 루틴의 DB에서 지움({@code USE} 쌍). 문장이 세션의 DB에서 돌아 다른 DB의 루틴은 3701로 실패했고, 세션의 DB에 같은
 *   스키마·이름의 루틴이 있으면 그것을 지웠다 (결함 576, docs/chromite/model-fixes.md "일반 SQL Server 모델의 다른 DB 개체")
 */
public class SQLServerGenericProcedureManager extends GenericProcedureManager {

    @Override
    protected void addObjectDeleteActions(@NotNull DBRProgressMonitor monitor, @NotNull DBCExecutionContext executionContext, @NotNull List<DBEPersistAction> actions, @NotNull ObjectDeleteCommand command, @NotNull Map<String, Object> options)
    {
        // DROP takes no database name: the statement runs in the routine's database
        GenericProcedure object = command.getObject();
        String statement = "DROP " + (isFunction(object) ? "FUNCTION" : "PROCEDURE");
        SQLServerGenericDatabaseSwitch.addActionsInDatabaseUnchecked(executionContext, actions, object, object.getCatalog(), statement, options,
            () -> actions.add(
                new SQLDatabasePersistAction(
                    ModelMessages.model_jdbc_drop_table,
                    statement + " " + DBUtils.getQuotedIdentifier(object.getContainer()) + "." + DBUtils.getQuotedIdentifier(object))
            ));
    }

    private static boolean isFunction(@NotNull GenericProcedure procedure) {
        return procedure.getProcedureType() == DBSProcedureType.FUNCTION
            && procedure.getDataSource().getMetaModel() instanceof SQLServerMetaModel metaModel
            && metaModel.readsRoutineKinds(procedure.getContainer());
    }

}
