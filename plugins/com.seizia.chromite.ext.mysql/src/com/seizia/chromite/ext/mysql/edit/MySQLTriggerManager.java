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

package com.seizia.chromite.ext.mysql.edit;

import org.jkiss.code.NotNull;
import org.jkiss.code.Nullable;
import com.seizia.chromite.ext.mysql.model.MySQLTable;
import com.seizia.chromite.ext.mysql.model.MySQLTrigger;
import com.seizia.chromite.model.DBPEvaluationContext;
import com.seizia.chromite.model.edit.DBECommandContext;
import com.seizia.chromite.model.edit.DBEPersistAction;
import com.seizia.chromite.model.exec.DBCExecutionContext;
import com.seizia.chromite.model.impl.edit.SQLDatabasePersistAction;
import com.seizia.chromite.model.impl.sql.edit.struct.SQLTriggerManager;
import com.seizia.chromite.model.runtime.DBRProgressMonitor;
import com.seizia.chromite.model.struct.DBSObject;
import com.seizia.chromite.model.struct.cache.DBSObjectCache;

import java.util.List;
import java.util.Map;

/**
 * MySQLTriggerManager
 *
 * 설계: 만들기·고치기 글은 {@code DROP TRIGGER IF EXISTS} 다음 트리거의 정의 글이고 {@code USE}가 없다. 정의 글의 트리거 이름에 DB가 붙어 있어
 * ({@link MySQLTrigger}, 서버의 SHOW CREATE TRIGGER 글에 없으면 모델이 붙임) 서버가 표를 그 DB에서 찾고, 본문의 이름도 그 DB에서 찾는다(본문의
 * {@code DATABASE()}가 트리거의 DB이고 정렬 규칙도 그 DB의 것, MySQL 8.4·MariaDB 11.8에서 다른 DB의 세션으로 만들어 확인). 그래서 글은 어느 세션에서
 * 실행해도 그 세션의 DB를 바꾸지 않는다.
 *
 * 변경 이력:
 * - 2026-11-29 Chromite: 명령 옵션 {@code OPTION_SKIP_DEFAULTS_RESTORE}이면 끝의 {@code USE <기본 DB>}를 넣지 않음.
 *   Modify 스크립트를 받는 자기 세션 창은 트리거의 DB에서 열리는데, 그 문장이 실행 뒤 창의 세션을 기본 DB로 옮겼다
 *   (docs/chromite/swing-sql-editor-session-ui.md "주 세션을 옮기던 명령: 개체의 DB/스키마에서 여는 창")
 * - 2026-12-20 Chromite: {@code USE <트리거 DB>} … {@code USE <기본 DB>} 쌍을 뺌(옵션도 볼 일이 없어 옵션을 받는 메서드를 지움). Script as ALTER To ▸
 *   Clipboard 글을 다른 DB의 쿼리 창에 붙여 실행하면 창의 세션이 실행 문맥의 기본 DB로, 가운데 문장이 실패하면 트리거의 DB로 옮겨졌다
 *   (결함 554, docs/chromite/table-ddl-read-errors.md "MySQL·MariaDB 관리자의 USE 쌍")
 */
public class MySQLTriggerManager extends SQLTriggerManager<MySQLTrigger, MySQLTable> {

    @Nullable
    @Override
    public DBSObjectCache<? extends DBSObject, MySQLTrigger> getObjectsCache(MySQLTrigger object)
    {
        return object.getCatalog().getTriggerCache();
    }

    @Override
    protected MySQLTrigger createDatabaseObject(
        @NotNull DBRProgressMonitor monitor,
        @NotNull DBECommandContext context,
        @NotNull Object container,
        @Nullable Object copyFrom,
        @NotNull Map<String, Object> options
    ) {
        MySQLTable table = (MySQLTable) container;
        return new MySQLTrigger(table.getContainer(), table, "NewTrigger");
    }

    @Override
    protected void createOrReplaceTriggerQuery(@NotNull DBRProgressMonitor monitor, @NotNull DBCExecutionContext executionContext, @NotNull List<DBEPersistAction> actions, @NotNull MySQLTrigger trigger, boolean create) {
        if (trigger.isPersisted()) {
            actions.add(
                new SQLDatabasePersistAction("Drop trigger",
                    "DROP TRIGGER IF EXISTS " + trigger.getFullyQualifiedName(DBPEvaluationContext.DDL))
            );
        }
        // No USE: the trigger name carries its database (MySQLTrigger), the server looks for the table there and runs the body there
        actions.add(new SQLDatabasePersistAction("Create trigger", trigger.getBody(), true)); //$NON-NLS-1$
    }

}

