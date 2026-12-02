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
package com.seizia.chromite.ext.postgresql.tasks;

import org.jkiss.code.NotNull;
import com.seizia.chromite.ext.postgresql.model.PostgreServerExtension;
import com.seizia.chromite.ext.postgresql.model.PostgreTableBase;
import com.seizia.chromite.ext.postgresql.model.impls.PostgreServerExtensionBase;
import com.seizia.chromite.model.DBPEvaluationContext;
import com.seizia.chromite.model.edit.DBEPersistAction;
import com.seizia.chromite.model.exec.DBCException;
import com.seizia.chromite.model.exec.DBCSession;
import com.seizia.chromite.model.impl.edit.SQLDatabasePersistAction;
import org.jkiss.utils.CommonUtils;

import java.util.List;

/**
 * The TRUNCATE tool of PostgreSQL tables.
 *
 * 설계: DBeaver의 "Run in separate transaction"(저장 키 {@code run_in_separate_transaction})은 도구 문장 전에 도구 문맥의 열린 트랜잭션을
 * 커밋했다. 그 문맥이 주 세션이라 쿼리 창의 트랜잭션을 묻지 않고 커밋했다. 이제 SQL 도구는 실행만의 격리된 자동 커밋 문맥에서 돌아
 * ({@code SQLToolExecuteHandler}) 커밋할 것이 없고 TRUNCATE는 늘 자기 트랜잭션이므로 그 설정이 없다. 예전에 저장된 작업의 키는 읽지 않는다.
 *
 * 변경 이력:
 * - 2026-12-02 Chromite: "Run in separate transaction"과 그 커밋({@code commitChanges}) 삭제(앱 변경 235,
 *   docs/chromite/swing-sql-exec-safety.md "SQL 도구 작업의 실행 문맥")
 */
public class PostgreToolTableTruncate extends PostgreToolWithStatus<PostgreTableBase, PostgreToolTableTruncateSettings> {

    @NotNull
    @Override
    public PostgreToolTableTruncateSettings createToolSettings() {
        return new PostgreToolTableTruncateSettings();
    }

    @Override
    public void generateObjectQueries(DBCSession session, PostgreToolTableTruncateSettings settings, List<DBEPersistAction> queries, PostgreTableBase table) throws DBCException {
        PostgreServerExtension serverType = table.getDataSource().getServerType();
        String sql = "TRUNCATE TABLE";
        if (settings.isOnly() && CommonUtils.isBitSet(serverType.getTruncateToolModes(), PostgreServerExtensionBase.TRUNCATE_TOOL_MODE_SUPPORT_ONLY_ONE_TABLE)) sql += " ONLY";
        sql += " " + table.getFullyQualifiedName(DBPEvaluationContext.DDL);
        if (CommonUtils.isBitSet(serverType.getTruncateToolModes(), PostgreServerExtensionBase.TRUNCATE_TOOL_MODE_SUPPORT_IDENTITIES)) {
            if (settings.isRestarting())
                sql += " RESTART IDENTITY";
            else
                sql += " CONTINUE IDENTITY";
        }
        if (CommonUtils.isBitSet(serverType.getTruncateToolModes(), PostgreServerExtensionBase.TRUNCATE_TOOL_MODE_SUPPORT_CASCADE)) {
            if (settings.isCascading())
                sql += " CASCADE";
            else
                sql += " RESTRICT";
        }
        queries.add(new SQLDatabasePersistAction(sql));
    }

    public boolean needsRefreshOnFinish() {
        return true;
    }
}
