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
package com.seizia.chromite.ext.mssql.edit;

import com.seizia.chromite.ext.mssql.model.SQLServerDatabase;
import com.seizia.chromite.ext.mssql.model.SQLServerExecutionContext;
import com.seizia.chromite.model.DBPScriptObject;
import com.seizia.chromite.model.DBUtils;
import com.seizia.chromite.model.edit.DBEPersistAction;
import com.seizia.chromite.model.exec.DBCExecutionContext;
import com.seizia.chromite.model.impl.edit.SQLDatabasePersistAction;
import com.seizia.chromite.model.impl.sql.edit.SQLObjectEditor;
import com.seizia.chromite.model.struct.DBSObject;
import org.jkiss.utils.CommonUtils;

import java.util.List;
import java.util.Map;

/**
 * SQLServerObjectManager
 *
 * 변경 이력:
 * - 2026-11-29 Chromite: {@link #addDatabaseSwitchAction2(DBCExecutionContext, List, SQLServerDatabase, Map)}: 명령 옵션
 *   {@link DBPScriptObject#OPTION_SKIP_DEFAULTS_RESTORE}이면 끝의 {@code USE <기본 DB>}를 넣지 않는다. Modify 스크립트를 받는 자기 세션 창은
 *   개체의 DB에서 열리는데, 그 문장이 실행 뒤 창의 세션을 기본 DB로 옮겼다
 *   (docs/chromite/swing-sql-editor-session-ui.md "주 세션을 옮기던 명령: 개체의 DB/스키마에서 여는 창")
 * - 2026-12-02 Chromite: 옵션을 받지 않는 {@code addDatabaseSwitchAction2}를 지우고 옵션을 받는 것 하나로 합침. 지우기 동작도 옵션을 넘긴다.
 *   전에는 프로시저·동의어 지우기가 옵션 없는 것을 불러 Schema Compare 글 가운데에 {@code USE <기본 DB>}가 남았고, 그 뒤의 만들기가 기본 DB에서 돌았다
 *   (docs/chromite/schema-compare.md "SQL Server: 지우기 뒤의 USE")
 * - 2026-12-27 Chromite: {@code USE} 쌍을 준비 문장과 마무리 문장으로. 가운데 문장이 실패하거나 취소돼도 함께 쓰는 세션이 기본 DB로 돌아옴
 *   (작업 842, docs/chromite/swing-table-designer.md "세션을 되돌리는 문장")
 */
public abstract class SQLServerObjectManager<OBJECT_TYPE extends DBSObject, CONTAINER_TYPE extends DBSObject>
    extends SQLObjectEditor<OBJECT_TYPE, CONTAINER_TYPE> {

    protected void addDatabaseSwitchAction1(DBCExecutionContext executionContext, List<DBEPersistAction> actions, SQLServerDatabase objDatabase) {
        SQLServerDatabase defaultDatabase = ((SQLServerExecutionContext) executionContext).getDefaultCatalog();
        if (defaultDatabase != null && defaultDatabase != objDatabase) {
            actions.add(new SQLDatabasePersistAction("Set current database", "USE " + DBUtils.getQuotedIdentifier(objDatabase), DBEPersistAction.ActionType.INITIALIZER)); //$NON-NLS-2$
        }
    }

    /**
     * Puts the switch back to the context's default database last, when {@link #addDatabaseSwitchAction1} switched away
     * from it, unless the command's options keep the session in the object's database
     * ({@link DBPScriptObject#OPTION_SKIP_DEFAULTS_RESTORE}). Create, alter and delete actions all take the options, so a
     * script that runs in the object's database never leaves it halfway (Schema Compare joins drops and creates).
     */
    protected void addDatabaseSwitchAction2(
        DBCExecutionContext executionContext,
        List<DBEPersistAction> actions,
        SQLServerDatabase objDatabase,
        Map<String, Object> options
    ) {
        SQLServerDatabase defaultDatabase = ((SQLServerExecutionContext) executionContext).getDefaultCatalog();
        if (defaultDatabase != null && defaultDatabase != objDatabase && !CommonUtils.getOption(options, DBPScriptObject.OPTION_SKIP_DEFAULTS_RESTORE)) {
            actions.add(new SQLDatabasePersistAction("Set current database ", "USE " + DBUtils.getQuotedIdentifier(defaultDatabase), DBEPersistAction.ActionType.FINALIZER)); //$NON-NLS-2$
        }
    }

}

