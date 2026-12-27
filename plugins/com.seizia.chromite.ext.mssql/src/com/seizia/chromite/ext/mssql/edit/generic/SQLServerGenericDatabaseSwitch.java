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
import com.seizia.chromite.DBRuntimeException;
import com.seizia.chromite.ext.generic.model.GenericCatalog;
import com.seizia.chromite.ext.generic.model.GenericExecutionContext;
import com.seizia.chromite.model.DBPEvaluationContext;
import com.seizia.chromite.model.DBPScriptObject;
import com.seizia.chromite.model.DBUtils;
import com.seizia.chromite.model.edit.DBEPersistAction;
import com.seizia.chromite.model.exec.DBCExecutionContext;
import com.seizia.chromite.model.exec.DBCExecutionContextDefaults;
import com.seizia.chromite.model.impl.edit.SQLDatabasePersistAction;
import com.seizia.chromite.model.struct.DBSObject;
import com.seizia.chromite.model.struct.rdb.DBSCatalog;
import org.jkiss.utils.CommonUtils;

import java.util.List;
import java.util.Map;

/**
 * The {@code USE} pair around the statements a manager of the generic SQL Server model writes for an object of another
 * database than the session's.
 *
 * 설계: SQL Server의 DROP TRIGGER·PROCEDURE·FUNCTION·VIEW·SEQUENCE, 옛 형식의 DROP INDEX, ALTER VIEW·TRIGGER는 DB 이름을 앞에 받지
 * 않아(Msg 166) 세션의 DB에서 돈다. 그래서 관리자는 개체의 DB로 가는 {@code USE}, 문장, 세션의 DB로 돌아오는 {@code USE}를 쓴다(세션 DB가
 * 개체의 DB면 문장만).
 * 세션의 DB는 실행 문맥의 기본 개체(일반 실행 문맥이 {@code query-get-active-db}로 읽은 DB, jTDS·Sybase 항목)이고, 없으면 문맥의 기본
 * 카탈로그다. 기본 카탈로그만으로는 모자란다: 드라이버 매개변수 {@code active-entity-type}이 {@code catalog}이거나 DB를 고른 뒤에만
 * 채워져 jTDS 항목에서 비어 있다. 세션의 DB를 모르면 문장을 쓰지 않고 오류를 낸다: {@code USE} 없이는 같은 스키마·이름의 다른 DB 개체를
 * 지우거나 바꿀 수 있고, {@code USE}만 쓰면 돌아갈 곳이 없어 세션이 개체의 DB에 남는다(명령은 세션을 다른 DB로 옮기지 않는다). 명령 옵션
 * {@link DBPScriptObject#OPTION_SKIP_DEFAULTS_RESTORE}(Modify의 쿼리 창 글과 Schema Compare 글: 그 창은 개체의 DB에서 돌고 그곳에 머문다)이면
 * 돌아오는 {@code USE}를 쓰지 않고, 세션의 DB를 몰라도 개체의 DB로 가는 {@code USE}를 쓴다. 전용 드라이버의 {@code SQLServerObjectManager}와
 * 같은 동작이고, 이 모델의 관리자가 같은 판단을 한 곳에서 쓰도록 모았다.
 *
 * 변경 이력:
 * - 2026-12-20 최초 작성. 시퀀스 관리자의 USE 쌍을 옮겨 트리거·루틴·뷰·인덱스 지우기도 씀. 트리거 지우기는 비어 있는 기본 카탈로그로
 *   돌아오는 USE를 쓰려다 실패했고, 루틴·뷰·인덱스 지우기는 USE 없이 세션의 DB에서 돌아 같은 이름의 다른 DB 개체를 지웠다
 *   (결함 576, docs/chromite/model-fixes.md "일반 SQL Server 모델의 다른 DB 개체")
 * - 2026-12-20 뷰·트리거 Modify(ALTER)도 씀. 오류 글을 지우기만이 아닌 문장으로 바꿈 (결함 582, docs/chromite/model-fixes.md
 *   "일반 SQL Server 모델의 Modify와 카탈로그 없는 연결")
 * - 2026-12-27 {@code USE} 쌍을 준비 문장과 마무리 문장으로. 가운데 문장이 실패하거나 취소돼도 함께 쓰는 세션이 기본 DB로 돌아옴
 *   (작업 842, docs/chromite/swing-table-designer.md "세션을 되돌리는 문장")
 */
final class SQLServerGenericDatabaseSwitch {

    /**
     * Adds the statements of {@code statements} to run in {@code database}, between a switch to it and a switch back to the
     * session's database, as the class comment says.
     *
     * @param object    the object the statements are for (named in the error)
     * @param database  the object's database; null runs the statements where the session is
     * @param statement the statement that takes no database name (named in the error, e.g. {@code DROP TRIGGER}, {@code ALTER VIEW})
     * @throws DBException when the session's database is not known and the session is to come back to it
     */
    static void addActionsInDatabase(
        @NotNull DBCExecutionContext executionContext,
        @NotNull List<DBEPersistAction> actions,
        @NotNull DBSObject object,
        @Nullable DBSCatalog database,
        @NotNull String statement,
        @NotNull Map<String, Object> options,
        @NotNull Statements statements
    ) throws DBException {
        DBSCatalog sessionDatabase = getSessionDatabase(executionContext);
        boolean keepDatabase = CommonUtils.getOption(options, DBPScriptObject.OPTION_SKIP_DEFAULTS_RESTORE);
        if (database != null && sessionDatabase == null && !keepDatabase) {
            throw new DBException("Cannot write " + statement + " for " + DBUtils.getObjectFullName(object, DBPEvaluationContext.UI) +
                ": the connection's current database is not known, and " + statement + " takes no database name");
        }
        boolean switchDatabase = database != null && sessionDatabase != database;
        if (switchDatabase) {
            actions.add(new SQLDatabasePersistAction("Set current database", "USE " + DBUtils.getQuotedIdentifier(database), DBEPersistAction.ActionType.INITIALIZER)); //$NON-NLS-2$
        }
        statements.add();
        if (switchDatabase && !keepDatabase) {
            actions.add(new SQLDatabasePersistAction("Set current database ", "USE " + DBUtils.getQuotedIdentifier(sessionDatabase), DBEPersistAction.ActionType.FINALIZER)); //$NON-NLS-2$
        }
    }

    /**
     * {@link #addActionsInDatabase} for a manager whose delete or modify actions declare no checked exception (the generic
     * trigger, routine, view and index managers): the refusal comes as a {@link DBRuntimeException} around the {@link DBException},
     * whose message error windows show under their "unexpected error" line.
     */
    static void addActionsInDatabaseUnchecked(
        @NotNull DBCExecutionContext executionContext,
        @NotNull List<DBEPersistAction> actions,
        @NotNull DBSObject object,
        @Nullable DBSCatalog database,
        @NotNull String statement,
        @NotNull Map<String, Object> options,
        @NotNull Runnable statements
    ) {
        try {
            addActionsInDatabase(executionContext, actions, object, database, statement, options, statements::run);
        } catch (DBException e) {
            throw new DBRuntimeException(e.getMessage(), e);
        }
    }

    /**
     * The database the context's session is in: on a generic connection the active database it read
     * ({@code query-get-active-db}: the jTDS and Sybase entries) is its default object, while its default catalog stays empty
     * unless the driver's {@code active-entity-type} is {@code catalog} or a database was picked. Null when it is not known.
     */
    @Nullable
    private static DBSCatalog getSessionDatabase(@NotNull DBCExecutionContext executionContext) {
        if (executionContext instanceof GenericExecutionContext genericContext && genericContext.getDefaultObject() instanceof GenericCatalog catalog) {
            return catalog;
        }
        DBCExecutionContextDefaults<?, ?> defaults = executionContext.getContextDefaults();
        return defaults == null ? null : defaults.getDefaultCatalog();
    }

    /**
     * Adds a manager's own statements for the object.
     */
    @FunctionalInterface
    interface Statements {
        void add() throws DBException;
    }

    private SQLServerGenericDatabaseSwitch() {
    }
}
