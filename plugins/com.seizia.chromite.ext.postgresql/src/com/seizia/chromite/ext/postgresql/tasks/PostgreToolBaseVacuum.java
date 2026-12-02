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

import com.seizia.chromite.ext.postgresql.model.PostgreTableBase;
import com.seizia.chromite.model.DBPEvaluationContext;
import com.seizia.chromite.model.edit.DBEPersistAction;
import com.seizia.chromite.model.exec.DBCException;
import com.seizia.chromite.model.exec.DBCSession;
import com.seizia.chromite.model.impl.edit.SQLDatabasePersistAction;
import com.seizia.chromite.model.struct.DBSObject;

import java.util.List;

/**
 * The VACUUM tool of a table or a database.
 *
 * 설계: VACUUM은 트랜잭션 블록 안에서 실행할 수 없다. DBeaver는 이 도구만 {@code isRunInAutoCommit}으로 실행 문맥을 잠시 자동 커밋으로 바꿨는데,
 * 그 문맥이 주 세션이라 그 세션의 열린 트랜잭션을 커밋했다. 이제 모든 SQL 도구가 자기 격리된 자동 커밋 문맥에서 실행되므로
 * ({@code SQLToolExecuteHandler}) 이 도구만의 설정이 없다.
 *
 * 변경 이력:
 * - 2026-12-02 Chromite: {@code isRunInAutoCommit} 재정의 삭제(앱 변경 235, docs/chromite/swing-sql-exec-safety.md "SQL 도구 작업의 실행 문맥")
 */
public class PostgreToolBaseVacuum extends PostgreToolWithStatus<DBSObject, PostgreToolBaseVacuumSettings> {
    @Override
    public PostgreToolBaseVacuumSettings createToolSettings() {
        return new PostgreToolBaseVacuumSettings();
    }

    @Override
    public void generateObjectQueries(DBCSession session, PostgreToolBaseVacuumSettings settings, List<DBEPersistAction> queries, DBSObject object) throws DBCException {
        String sql = "VACUUM (";
        if(settings.isFull()) sql += "FULL, ";
        if(settings.isFreeze()) sql += "FREEZE, ";
        sql += "VERBOSE";
        if(settings.isAnalyzed()) sql += ", ANALYZE";
        if(settings.isDisableSkipping()) sql += ", DISABLE_PAGE_SKIPPING";
        if(settings.isSkipLocked()) sql += ", SKIP_LOCKED";
        if(settings.isIndexCleaning()) sql += ", INDEX_CLEANUP";
        if(settings.isTruncated()) sql += ", TRUNCATE";
        sql += ")";
        if(object instanceof PostgreTableBase){
            PostgreTableBase postObject = (PostgreTableBase) object;
            sql += " " + postObject.getFullyQualifiedName(DBPEvaluationContext.DDL);
        }
        queries.add(new SQLDatabasePersistAction(sql));
    }
}
