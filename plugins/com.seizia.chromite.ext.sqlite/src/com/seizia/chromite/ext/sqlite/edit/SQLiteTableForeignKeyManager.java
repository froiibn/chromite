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
package com.seizia.chromite.ext.sqlite.edit;

import org.jkiss.code.NotNull;
import org.jkiss.dbeaver.DBException;
import com.seizia.chromite.ext.generic.edit.GenericForeignKeyManager;
import com.seizia.chromite.ext.generic.model.GenericTableForeignKey;
import com.seizia.chromite.ext.sqlite.SQLiteUtils;
import com.seizia.chromite.ext.sqlite.model.SQLiteTable;
import com.seizia.chromite.model.edit.DBECommandContext;
import com.seizia.chromite.model.edit.DBEPersistAction;
import com.seizia.chromite.model.exec.DBCExecutionContext;
import com.seizia.chromite.model.messages.ModelMessages;
import com.seizia.chromite.model.runtime.DBRProgressMonitor;

import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * SQLite foreign key manager
 * <p>
 * 설계: 저장된 테이블의 외래 키 추가·삭제는 SQLite에서 테이블을 다시 만들어야 한다. 이 관리자의 명령은 문장을 내지 않고, 테이블의
 * 다시 만들기 명령({@link SQLiteTableManager.TableRecreateCommand})에 변경을 넣는다. 그 명령이 저장된 CREATE TABLE 글에서 절을 빼거나
 * ({@link SQLiteTableDefinition}) 이 관리자가 쓰는 선언({@link #getTableConstraintDeclaration})을 넣는다. 새 테이블의 외래 키는 테이블의
 * CREATE TABLE에 들어간다.
 * <p>
 * 변경 이력:
 * - 2026-12-16 저장된 테이블의 외래 키 추가·삭제 명령은 문장 없이 다시 만들기 명령에 변경을 넣음(전에는 문장이 오류를 내고, 다시 만들기
 *   명령이 이 명령들을 집계해 감췄다), 다시 만들기에 넣을 선언을 줌(결함 430, docs/chromite/swing-table-designer.md "SQLite 테이블 다시 만들기")
 */
public class SQLiteTableForeignKeyManager extends GenericForeignKeyManager {
    @Override
    public boolean canCreateObject(@NotNull Object container) {
        return true;
    }

    @Override
    public boolean canEditObject(@NotNull GenericTableForeignKey object) {
        return true;
    }

    @Override
    public boolean canDeleteObject(@NotNull GenericTableForeignKey object) {
        return true;
    }
 
    @Override
    protected void addObjectCreateActions(@NotNull DBRProgressMonitor monitor, @NotNull DBCExecutionContext executionContext, @NotNull List<DBEPersistAction> actions, @NotNull ObjectCreateCommand command, @NotNull Map<String, Object> options) throws DBException {
        if (!command.getObject().getTable().isPersisted()) {
            throw new DBException("Foreign key creation needs table recreation");
        }
        // The table's rebuild command adds it
    }

    @Override
    protected void addObjectModifyActions(@NotNull DBRProgressMonitor monitor, @NotNull DBCExecutionContext executionContext, @NotNull List<DBEPersistAction> actions, @NotNull ObjectChangeCommand command, @NotNull Map<String, Object> options) throws DBException {
        throw new DBException("Forein key modification needs table recreation");
    }

    @Override
    protected void addObjectDeleteActions(@NotNull DBRProgressMonitor monitor, @NotNull DBCExecutionContext executionContext, @NotNull List<DBEPersistAction> actions, @NotNull ObjectDeleteCommand command, @NotNull Map<String, Object> options) throws DBException {
        if (!command.getObject().getTable().isPersisted()) {
            throw new DBException("Foreign key deletion needs table recreation");
        }
        // The table's rebuild command removes it
    }

    @Override
    public void deleteObject(@NotNull DBECommandContext commandContext, @NotNull GenericTableForeignKey object, @NotNull Map<String, Object> options) throws DBException {
        ObjectDeleteCommand deleteCommand = new ObjectDeleteCommand(object, ModelMessages.model_jdbc_delete_object);
        commandContext.addCommand(
            deleteCommand,
            new DeleteObjectReflector<>(this),
            true);
        if (object.getTable() instanceof SQLiteTable table && table.isPersisted()) {
            SQLiteUtils.makeRecreateTableCommand(commandContext, table, deleteCommand, object, false);
        }
    }

    @Override
    protected void createObjectReferences(
        @NotNull DBRProgressMonitor monitor,
        @NotNull DBECommandContext commandContext,
        @NotNull ObjectCreateCommand createCommand
    ) {
        if (createCommand.getObject().getTable() instanceof SQLiteTable table && table.isPersisted()) {
            SQLiteUtils.makeRecreateTableCommand(commandContext, table, createCommand, createCommand.getObject(), true);
        }
    }

    /**
     * The table constraint that a rebuild adds to the stored {@code CREATE TABLE} text for a new foreign key.
     */
    @NotNull
    String getTableConstraintDeclaration(@NotNull DBRProgressMonitor monitor, @NotNull GenericTableForeignKey foreignKey) {
        Map<String, Object> options = new HashMap<>();
        return getNestedDeclaration(monitor, foreignKey.getTable(), makeCreateCommand(foreignKey, options), options).toString();
    }

}
