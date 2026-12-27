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
package com.seizia.chromite.ext.mysql.edit;

import org.jkiss.code.NotNull;
import org.jkiss.code.Nullable;
import org.jkiss.dbeaver.DBException;
import com.seizia.chromite.ext.mysql.model.MySQLCatalog;
import com.seizia.chromite.ext.mysql.model.MySQLPackage;
import com.seizia.chromite.model.DBPDataSource;
import com.seizia.chromite.model.DBPEvaluationContext;
import com.seizia.chromite.model.edit.DBECommandContext;
import com.seizia.chromite.model.edit.DBEPersistAction;
import com.seizia.chromite.model.exec.DBCExecutionContext;
import com.seizia.chromite.model.impl.edit.SQLDatabasePersistAction;
import com.seizia.chromite.model.impl.sql.edit.SQLObjectEditor;
import com.seizia.chromite.model.runtime.DBRProgressMonitor;
import com.seizia.chromite.model.struct.cache.DBSObjectCache;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/**
 * Object manager of MariaDB packages: Modify (the ALTER script of the specification and the body) and delete.
 *
 * 설계: 프로시저({@link MySQLProcedureManager})처럼 고치기는 {@code DROP … IF EXISTS} 뒤에 서버가 준 {@code CREATE} 글을 다시 실행한다.
 * {@code DROP PACKAGE}는 명세와 본문을 함께 지우므로 명세와 본문을 차례로 만든다. 서버 글은 만들 때의 {@code sql_mode}에서만 맞는
 * 문법이라 DDL 보기 글({@link MySQLPackage#getObjectDefinitionText})과 같이 그 모드로 바꿨다가 돌려놓는 문장 사이에 둔다.
 * 새 패키지는 이름만으로 만들 수 없어(명세가 필요함) 관리자로 만들지 않는다: 탐색기의 New Package…가 실행할 수 있는 틀을
 * 쿼리 창에 연다. 지우기는 {@code DROP PACKAGE}만 보낸다: 주 세션에서 바로 실행되는 길이라, 모드를 바꾼 뒤 실패하면 주 세션이
 * 그 모드로 남는다.
 *
 * 변경 이력:
 * - 2026-12-15 최초 작성 (앱 변경 396, docs/chromite/swing-source-editor.md "MariaDB 패키지")
 * - 2026-12-27 {@code sql_mode}를 저장하고 바꾸고 돌려놓는 문장을 준비 문장과 마무리 문장으로 (작업 842,
 *   docs/chromite/swing-table-designer.md "세션을 되돌리는 문장")
 */
public class MySQLPackageManager extends SQLObjectEditor<MySQLPackage, MySQLCatalog> {

    @Nullable
    @Override
    public DBSObjectCache<MySQLCatalog, MySQLPackage> getObjectsCache(MySQLPackage object) {
        return object.getCatalog().getPackageCache();
    }

    @Override
    public long getMakerOptions(@NotNull DBPDataSource dataSource) {
        return FEATURE_EDITOR_ON_CREATE;
    }

    @Override
    public boolean canCreateObject(@NotNull Object container) {
        return false;
    }

    @Override
    protected MySQLPackage createDatabaseObject(
        @NotNull DBRProgressMonitor monitor,
        @NotNull DBECommandContext context,
        @NotNull Object container,
        @Nullable Object copyFrom,
        @NotNull Map<String, Object> options
    ) throws DBException {
        throw new DBException("A package is created from its specification (New Package template)");
    }

    @Override
    protected void addObjectCreateActions(
        @NotNull DBRProgressMonitor monitor,
        @NotNull DBCExecutionContext executionContext,
        @NotNull List<DBEPersistAction> actions,
        @NotNull ObjectCreateCommand command,
        @NotNull Map<String, Object> options
    ) throws DBException {
        addCreateActions(monitor, actions, command.getObject(), false);
    }

    @Override
    protected void addObjectModifyActions(
        @NotNull DBRProgressMonitor monitor,
        @NotNull DBCExecutionContext executionContext,
        @NotNull List<DBEPersistAction> actionList,
        @NotNull ObjectChangeCommand command,
        @NotNull Map<String, Object> options
    ) throws DBException {
        addCreateActions(monitor, actionList, command.getObject(), true);
    }

    @Override
    protected void addObjectDeleteActions(
        @NotNull DBRProgressMonitor monitor,
        @NotNull DBCExecutionContext executionContext,
        @NotNull List<DBEPersistAction> actions,
        @NotNull ObjectDeleteCommand command,
        @NotNull Map<String, Object> options
    ) {
        actions.add(new SQLDatabasePersistAction("Drop package", //$NON-NLS-1$
            "DROP PACKAGE " + command.getObject().getFullyQualifiedName(DBPEvaluationContext.DDL))); //$NON-NLS-1$
    }

    /**
     * The specification and the body in the {@code sql_mode} of each, the session's mode saved first and restored last.
     *
     * @param dropFirst drop the package (specification and body) after switching to its mode
     */
    private void addCreateActions(
        @NotNull DBRProgressMonitor monitor,
        @NotNull List<DBEPersistAction> actions,
        @NotNull MySQLPackage pack,
        boolean dropFirst
    ) throws DBException {
        List<MySQLPackage.Source> units = new ArrayList<>();
        units.add(pack.getDeclarationSource(monitor));
        MySQLPackage.Source body = pack.getBodySource(monitor);
        if (body != null) {
            units.add(body);
        }
        actions.add(new SQLDatabasePersistAction("Save sql_mode", MySQLPackage.SQL_MODE_SAVE, DBEPersistAction.ActionType.INITIALIZER)); //$NON-NLS-1$
        String mode = null;
        for (MySQLPackage.Source unit : units) {
            if (!unit.sqlMode().equals(mode)) {
                mode = unit.sqlMode();
                actions.add(new SQLDatabasePersistAction("Set sql_mode", MySQLPackage.getSqlModeStatement(pack.getDataSource(), mode),
                    DBEPersistAction.ActionType.INITIALIZER)); //$NON-NLS-1$
            }
            if (dropFirst) {
                actions.add(new SQLDatabasePersistAction("Drop package", //$NON-NLS-1$
                    "DROP PACKAGE IF EXISTS " + pack.getFullyQualifiedName(DBPEvaluationContext.DDL))); //$NON-NLS-1$
                dropFirst = false;
            }
            actions.add(new SQLDatabasePersistAction(unit == body ? "Create package body" : "Create package", //$NON-NLS-1$ //$NON-NLS-2$
                unit.createStatement(), true));
        }
        actions.add(new SQLDatabasePersistAction("Restore sql_mode", MySQLPackage.SQL_MODE_RESTORE, DBEPersistAction.ActionType.FINALIZER)); //$NON-NLS-1$
    }
}
