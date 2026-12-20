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
import org.jkiss.code.Nullable;
import org.jkiss.dbeaver.DBException;
import com.seizia.chromite.ext.generic.edit.GenericSequenceManager;
import com.seizia.chromite.ext.generic.model.GenericCatalog;
import com.seizia.chromite.ext.generic.model.GenericExecutionContext;
import com.seizia.chromite.ext.generic.model.GenericSequence;
import com.seizia.chromite.ext.generic.model.GenericStructContainer;
import com.seizia.chromite.model.DBPEvaluationContext;
import com.seizia.chromite.model.DBPScriptObject;
import com.seizia.chromite.model.DBUtils;
import com.seizia.chromite.model.edit.DBEPersistAction;
import com.seizia.chromite.model.exec.DBCExecutionContext;
import com.seizia.chromite.model.exec.DBCExecutionContextDefaults;
import com.seizia.chromite.model.impl.edit.SQLDatabasePersistAction;
import com.seizia.chromite.model.impl.sql.edit.SQLObjectEditor;
import com.seizia.chromite.model.runtime.DBRProgressMonitor;
import com.seizia.chromite.model.struct.rdb.DBSCatalog;
import org.jkiss.utils.CommonUtils;

import java.util.List;
import java.util.Map;

/**
 * Sequence manager of the generic SQL Server model.
 *
 * 설계: {@code DROP SEQUENCE}는 DB 이름을 앞에 받지 않으므로(Msg 166) 시퀀스의 DDL 이름({@code 스키마.이름},
 * {@code SQLServerGenericSequence.getFullyQualifiedName})을 쓰는 상위 관리자의 문장을 그대로 두고, 이 모델의 트리거 관리자
 * ({@link SQLServerGenericTriggerManager})와 전용 드라이버의 관리자처럼 시퀀스의 DB로 갔다가 돌아오는 {@code USE} 쌍을 둔다. 실행 문맥이
 * 자기의 DB를 모르면 지우지 않고 오류를 낸다: {@code USE} 없이는 문장이 다른 DB의 같은 스키마·이름 시퀀스를 지울 수 있고, {@code USE}는
 * 돌아갈 곳이 없어 세션을 시퀀스의 DB에 남긴다(명령은 세션을 다른 DB로 옮기지 않는다). 실제로 쓰는 jTDS 항목은 세션의 DB를 읽는다
 * ({@code query-get-active-db}, 문맥의 기본 개체). 명령 옵션 {@link DBPScriptObject#OPTION_SKIP_DEFAULTS_RESTORE}(Schema Compare 글)이면 돌아오는
 * {@code USE}를 쓰지 않고, 세션의 DB를 몰라도 시퀀스의 DB로 가는 {@code USE}를 쓴다: 그 글은 돌아갈 것을 바라지 않는다.
 *
 * 변경 이력:
 * - 2026-12-20 최초 작성. 일반 모델의 시퀀스 지우기가 {@code DROP SEQUENCE db.s.n}을 써서 Msg 166으로 실패했다
 *   (결함 569, docs/chromite/model-fixes.md "일반 SQL Server 모델의 시퀀스")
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
        GenericCatalog database = sequence.getParentObject() instanceof GenericStructContainer container ? container.getCatalog() : null;
        DBSCatalog defaultDatabase = getDefaultDatabase(executionContext);
        boolean keepDatabase = CommonUtils.getOption(options, DBPScriptObject.OPTION_SKIP_DEFAULTS_RESTORE);
        if (database != null && defaultDatabase == null && !keepDatabase) {
            // Without the session's database the statement could run in another database and drop a sequence of the same
            // schema and name there, and a USE could not be undone
            throw new DBException("Cannot drop sequence " + DBUtils.getObjectFullName(sequence, DBPEvaluationContext.UI) +
                ": the connection's current database is not known, and DROP SEQUENCE takes no database name");
        }
        boolean switchDatabase = database != null && defaultDatabase != database;
        if (switchDatabase) {
            actions.add(new SQLDatabasePersistAction("Set current database", "USE " + DBUtils.getQuotedIdentifier(database), false)); //$NON-NLS-2$
        }
        super.addObjectDeleteActions(monitor, executionContext, actions, command, options);
        if (switchDatabase && !keepDatabase) {
            actions.add(new SQLDatabasePersistAction("Set current database ", "USE " + DBUtils.getQuotedIdentifier(defaultDatabase), false)); //$NON-NLS-2$
        }
    }

    /**
     * The database the context's session is in: on a generic connection the active database it read
     * ({@code query-get-active-db}, the jTDS entry) is its default object, while its default catalog stays empty unless the
     * driver's {@code active-entity-type} is {@code catalog} or a database was picked. Null when it is not known.
     */
    @Nullable
    private static DBSCatalog getDefaultDatabase(@NotNull DBCExecutionContext executionContext) {
        if (executionContext instanceof GenericExecutionContext genericContext && genericContext.getDefaultObject() instanceof GenericCatalog catalog) {
            return catalog;
        }
        DBCExecutionContextDefaults<?, ?> defaults = executionContext.getContextDefaults();
        return defaults == null ? null : defaults.getDefaultCatalog();
    }
}
