/*
 * DBeaver - Universal Database Manager
 * Copyright (C) 2010-2026 DBeaver Corp and others
 * Modifications Copyright (C) 2026-2027 Chromite contributors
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
import com.seizia.chromite.ext.mysql.MySQLConstants;
import com.seizia.chromite.ext.mysql.model.*;
import com.seizia.chromite.model.DBPEvaluationContext;
import com.seizia.chromite.model.DBUtils;
import com.seizia.chromite.model.edit.DBECommand;
import com.seizia.chromite.model.edit.DBECommandContext;
import com.seizia.chromite.model.edit.DBEPersistAction;
import com.seizia.chromite.model.edit.prop.DBECommandDeleteObject;
import com.seizia.chromite.model.exec.DBCExecutionContext;
import com.seizia.chromite.model.impl.edit.DBECommandAbstract;
import com.seizia.chromite.model.impl.edit.SQLDatabasePersistAction;
import com.seizia.chromite.model.impl.jdbc.cache.JDBCCompositeCache;
import com.seizia.chromite.model.impl.sql.edit.SQLObjectEditor;
import com.seizia.chromite.model.impl.sql.edit.struct.SQLConstraintManager;
import com.seizia.chromite.model.messages.ModelMessages;
import com.seizia.chromite.model.runtime.DBRProgressMonitor;
import com.seizia.chromite.model.sql.SQLUtils;
import com.seizia.chromite.model.struct.DBSEntityConstraintType;
import com.seizia.chromite.model.struct.cache.DBSObjectCache;
import org.jkiss.utils.CommonUtils;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * MySQL constraint manager
 *
 * 설계(기본 키, MySQL·MariaDB):
 * <ul>
 *     <li>기본 키에는 이름이 없다. 카탈로그(information_schema, SHOW INDEX)는 모든 기본 키를 {@code PRIMARY}로 알려 주지만,
 *     MariaDB는 {@code ADD CONSTRAINT `PRIMARY` PRIMARY KEY}를 1280(Incorrect index name)으로 거절하고 MySQL은 받은 이름을 버린다.
 *     그래서 기본 키는 서버의 {@code SHOW CREATE TABLE}처럼 이름 없이 {@code PRIMARY KEY (…)}로 쓴다.
 *     특정 이름을 걸러 내지 않고 기본 키 종류로 정한다(디자이너가 넣은 {@code 테이블_pk} 같은 이름도 서버가 버린다).</li>
 *     <li>이 DB의 DDL은 바로 커밋되어 되돌릴 수 없다. 같은 명령 묶음에 저장된 기본 키 삭제와 새 기본 키 만들기가 함께 있으면
 *     (테이블 디자이너의 PK 확인란) 한 문장 {@code ALTER TABLE … DROP PRIMARY KEY, ADD PRIMARY KEY (…)}으로 쓴다.
 *     서버는 이 문장을 통째로 하거나 하지 않으므로, 실패해도 테이블이 키 없이 남지 않는다. 두 명령은 서로 다른 개체(옛 키, 새 키)의
 *     명령이라 짝을 찾으려면 명령 묶음을 알아야 한다: 이 관리자의 만들기·삭제 명령은 자기 명령 묶음을 기억한다
 *     ({@link ConstraintCreateCommand}, {@link ConstraintDeleteCommand}). 문장은 묶음에서 앞선 명령이 내고 뒤 명령은 아무것도 내지 않는다
 *     (앞선 명령이 실패하면 뒤 명령의 모델 갱신이 일어나지 않는다).</li>
 *     <li>AUTO_INCREMENT 열은 어떤 인덱스의 첫 열이어야 한다(두 서버 모두 1075, 시험 DB에서 확인). 키를 지우거나 바꾼 뒤 그렇지 않게
 *     되는 변경은 문장을 만들 때(미리 보기, 저장, Schema Compare) 거절해 아무것도 보내지 않는다({@link DBException}: 디자이너는
 *     "변경 스크립트를 생성하지 못했습니다"로 알린다). 새 키가 그 열로 시작하거나 다른 인덱스가 그 열로 시작하면 서버가 받으므로 보낸다.
 *     전에는 AUTO_INCREMENT 열 하나의 키 삭제를 늘 말없이 빼서, 키를 바꾸면 DROP 없이 ADD만 나가 1068로 실패하고 키를 지우면
 *     아무것도 하지 않았다. 그 열도 같은 묶음에서 지우는 경우만 지금도 뺀다(DROP COLUMN이 키를 함께 지운다).</li>
 *     <li>새 AUTO_INCREMENT 열 하나의 새 기본 키는 그 열의 문장({@code ADD COLUMN}·{@code MODIFY COLUMN} …)이
 *     {@code PRIMARY KEY}를 함께 쓴다({@link MySQLTableColumnManager#getNestedDeclaration}). 그 열의 명령이 같은 묶음에 없으면
 *     전에는 키가 아무 문장으로도 나가지 않았다. 이제 열의 명령이 있을 때만 키 문장을 뺀다.</li>
 *     <li>서버에서 기본 키·고유 키와 같은 이름의 인덱스는 한 개체다(키를 지우면 인덱스도, 인덱스를 지우면 키도 없어진다. MariaDB 11·MySQL 8.4,
 *     InnoDB·MyISAM에서 확인). 모델은 키(고유 키 캐시)와 인덱스(인덱스 캐시)를 따로 두므로, 키의 삭제가 실행된 뒤
 *     ({@link ConstraintDeleteCommand#updateModel}) 같은 테이블의 같은 이름 인덱스도 인덱스 캐시에서 빼고 제거 이벤트를 보낸다.
 *     반대쪽(인덱스 삭제)은 {@link MySQLIndexManager}가 맞춘다. 테이블을 통째로 다시 읽지 않고 명령이 바꾼 것만 반영한다.</li>
 * </ul>
 *
 * 변경 이력:
 * - 2026-12-06 Chromite: 기본 키를 이름 없이 쓰고, 같은 묶음의 기본 키 바꾸기는 DROP·ADD 한 문장, AUTO_INCREMENT 열이 키를 잃는 변경은
 *   보내기 전에 거절(앱 변경 #280, docs/chromite/swing-table-designer.md "MySQL·MariaDB 기본 키 바꾸기")
 * - 2026-12-15 Chromite: 키를 지운 뒤 같은 이름의 인덱스가 새로 고침 전까지 모델에 남던 것을 고침(앱 변경 382,
 *   docs/chromite/swing-explorer-object-actions.md "MariaDB·MySQL·PostgreSQL 키를 지운 뒤 남던 인덱스")
 * - 2027-01-02 Chromite: 저장된 기본 키를 복사 원본으로 받은 새 키에 그 키의 설명(같은 이름의 인덱스에 있다)을 {@code COMMENT}로 씀 (작업 1484,
 *   docs/chromite/swing-table-designer.md "다시 만드는 키의 설명")
 */
public class MySQLConstraintManager extends SQLConstraintManager<MySQLTableConstraint, MySQLTable> {

    @Nullable
    @Override
    public DBSObjectCache<MySQLCatalog, MySQLTableConstraint> getObjectsCache(MySQLTableConstraint object) {
        if (object.getConstraintType() == DBSEntityConstraintType.CHECK) {
            return object.getTable().getContainer().getCheckConstraintCache();
        } else {
            return object.getTable().getContainer().getUniqueKeyCache();
        }
    }

    @Override
    public void deleteObject(
        @NotNull DBECommandContext commandContext,
        @NotNull MySQLTableConstraint object,
        @NotNull Map<String, Object> options
    ) {
        commandContext.addCommand(
            new ConstraintDeleteCommand(object, commandContext),
            new DeleteObjectReflector<>(this),
            true);
    }

    @NotNull
    @Override
    public SQLObjectEditor<MySQLTableConstraint, MySQLTable>.ObjectCreateCommand makeCreateCommand(
        @NotNull MySQLTableConstraint object,
        @NotNull Map<String, Object> options
    ) {
        return new ConstraintCreateCommand(object, options);
    }

    @Override
    protected void createObjectReferences(
        @NotNull DBRProgressMonitor monitor,
        @NotNull DBECommandContext commandContext,
        @NotNull SQLObjectEditor<MySQLTableConstraint, MySQLTable>.ObjectCreateCommand createCommand
    ) {
        if (createCommand instanceof ConstraintCreateCommand command) {
            command.commandContext = commandContext;
        }
    }

    @Override
    protected void addObjectCreateActions(
        @NotNull DBRProgressMonitor monitor,
        @NotNull DBCExecutionContext executionContext,
        @NotNull List<DBEPersistAction> actions,
        @NotNull SQLObjectEditor<MySQLTableConstraint, MySQLTable>.ObjectCreateCommand command,
        @NotNull Map<String, Object> options
    ) {
        MySQLTableConstraint constraint = command.getObject();
        if (constraint.getConstraintType() == DBSEntityConstraintType.PRIMARY_KEY) {
            DBECommandContext commandContext = command instanceof ConstraintCreateCommand own ? own.commandContext : null;
            KeyReplacement replacement = findReplacement(commandContext, constraint.getTable());
            if (replacement != null) {
                addReplaceAction(monitor, actions, command, replacement, options);
                return;
            }
            if (isDeclaredByColumn(monitor, commandContext, constraint)) {
                return;
            }
        }
        super.addObjectCreateActions(monitor, executionContext, actions, command, options);
    }

    @Override
    protected void addObjectDeleteActions(
        @NotNull DBRProgressMonitor monitor,
        @NotNull DBCExecutionContext executionContext,
        @NotNull List<DBEPersistAction> actions,
        @NotNull SQLObjectEditor<MySQLTableConstraint, MySQLTable>.ObjectDeleteCommand command,
        @NotNull Map<String, Object> options
    ) {
        MySQLTableConstraint constraint = command.getObject();
        if (constraint.getConstraintType() == DBSEntityConstraintType.PRIMARY_KEY) {
            DBECommandContext commandContext = command instanceof ConstraintDeleteCommand own ? own.commandContext : null;
            KeyReplacement replacement = findReplacement(commandContext, constraint.getTable());
            if (replacement != null) {
                addReplaceAction(monitor, actions, command, replacement, options);
                return;
            }
            if (isDroppedWithColumn(monitor, commandContext, constraint)) {
                return;
            }
        }
        super.addObjectDeleteActions(monitor, executionContext, actions, command, options);
    }

    /**
     * The AUTO_INCREMENT column of a new primary key that has only this column: its column statement declares the key
     * ({@link MySQLTableColumnManager#getNestedDeclaration}).
     */
    @Nullable
    public static MySQLTableColumn tryGetColumnOfPrimaryKeyConstraintForAutoincrementColumn(
        @NotNull DBRProgressMonitor monitor,
        @NotNull MySQLTableConstraint tc
    ) {
        if (tc.getConstraintType() == DBSEntityConstraintType.PRIMARY_KEY && !tc.isPersisted()) {
            List<MySQLTableConstraintColumn> tcc = tc.getAttributeReferences(monitor);
            if (tcc != null && tcc.size() == 1) {
                MySQLTableColumn column = tcc.get(0).getAttribute();
                if (isAutoIncrement(column)) {
                    return column;
                }
            }
        }
        return null;
    }

    private static boolean isAutoIncrement(@Nullable MySQLTableColumn column) {
        return column != null && column.isAutoGenerated()
            && CommonUtils.notEmpty(column.getExtraInfo()).toLowerCase(Locale.ENGLISH).contains(MySQLConstants.EXTRA_AUTO_INCREMENT);
    }

    /**
     * Whether a new primary key is written by its column's statement instead of its own: a key of one AUTO_INCREMENT
     * column whose column has a pending statement in the same command context (add, change, rename and reorder all
     * write the column declaration). Without a command context (a create command not made by {@link #createNewObject})
     * the column statement is assumed, as before.
     */
    private static boolean isDeclaredByColumn(
        @NotNull DBRProgressMonitor monitor,
        @Nullable DBECommandContext commandContext,
        @NotNull MySQLTableConstraint constraint
    ) {
        MySQLTableColumn column = tryGetColumnOfPrimaryKeyConstraintForAutoincrementColumn(monitor, constraint);
        if (column == null) {
            return false;
        }
        if (commandContext == null) {
            return true;
        }
        for (DBECommand<?> command : commandContext.getFinalCommands()) {
            if (command.getObject() == column && !(command instanceof DBECommandDeleteObject<?>)) {
                return true;
            }
        }
        return false;
    }

    /**
     * A saved primary key of one AUTO_INCREMENT column whose column is deleted in the same command context: the
     * column's DROP COLUMN removes the key with it, and a DROP PRIMARY KEY before it would fail (1075).
     */
    private static boolean isDroppedWithColumn(
        @NotNull DBRProgressMonitor monitor,
        @Nullable DBECommandContext commandContext,
        @NotNull MySQLTableConstraint constraint
    ) {
        List<MySQLTableConstraintColumn> columns = constraint.getAttributeReferences(monitor);
        if (commandContext == null || columns == null || columns.size() != 1 || !isAutoIncrement(columns.get(0).getAttribute())) {
            return false;
        }
        for (DBECommand<?> command : commandContext.getFinalCommands()) {
            if (command instanceof DBECommandDeleteObject<?> && command.getObject() == columns.get(0).getAttribute()) {
                return true;
            }
        }
        return false;
    }

    /**
     * A saved primary key deleted and a new one created in the same command context.
     *
     * @param first  the command of the two that comes first in the context: it writes the statement, the other none
     * @param create the create command of the new key
     */
    private record KeyReplacement(@NotNull DBECommand<?> first, @NotNull ConstraintCreateCommand create) {
    }

    @Nullable
    private static KeyReplacement findReplacement(@Nullable DBECommandContext commandContext, @NotNull MySQLTable table) {
        if (commandContext == null) {
            return null;
        }
        DBECommand<?> first = null;
        boolean deleted = false;
        ConstraintCreateCommand create = null;
        for (DBECommand<?> command : commandContext.getFinalCommands()) {
            if (!(command.getObject() instanceof MySQLTableConstraint key) || key.getTable() != table
                || key.getConstraintType() != DBSEntityConstraintType.PRIMARY_KEY) {
                continue;
            }
            if (command instanceof DBECommandDeleteObject<?> && key.isPersisted()) {
                deleted = true;
            } else if (command instanceof ConstraintCreateCommand createCommand && !key.isPersisted()) {
                create = createCommand;
            } else {
                continue;
            }
            if (first == null) {
                first = command;
            }
        }
        return deleted && create != null ? new KeyReplacement(first, create) : null;
    }

    /**
     * {@code ALTER TABLE … DROP PRIMARY KEY, ADD PRIMARY KEY (…)} from the first command of a replacement: one statement,
     * done whole or not at all.
     */
    private void addReplaceAction(
        @NotNull DBRProgressMonitor monitor,
        @NotNull List<DBEPersistAction> actions,
        @NotNull DBECommand<?> command,
        @NotNull KeyReplacement replacement,
        @NotNull Map<String, Object> options
    ) {
        if (replacement.first() != command) {
            return;
        }
        MySQLTable table = replacement.create().getObject().getTable();
        actions.add(
            new SQLDatabasePersistAction(
                ModelMessages.model_jdbc_create_new_constraint,
                "ALTER TABLE " + table.getFullyQualifiedName(DBPEvaluationContext.DDL) + " DROP PRIMARY KEY, ADD "
                    + getNestedDeclaration(monitor, table, replacement.create(), options)));
    }

    /**
     * Refuses, before any statement is made, a primary key change the server would refuse after the drop or that
     * would add the new key while the saved one is still there. Runs when a script is made (preview, save, Schema
     * Compare), so nothing is sent.
     */
    private static void checkPrimaryKeyChange(
        @NotNull DBRProgressMonitor monitor,
        @Nullable DBECommandContext commandContext,
        @NotNull MySQLTableConstraint constraint,
        boolean delete
    ) throws DBException {
        if (constraint.getConstraintType() != DBSEntityConstraintType.PRIMARY_KEY) {
            return;
        }
        MySQLTable table = constraint.getTable();
        KeyReplacement replacement = findReplacement(commandContext, table);
        List<MySQLTableColumn> newKey = new ArrayList<>();
        if (replacement != null) {
            MySQLTableConstraint newConstraint = replacement.create().getObject();
            MySQLTableColumn column = tryGetColumnOfPrimaryKeyConstraintForAutoincrementColumn(monitor, newConstraint);
            if (isDeclaredByColumn(monitor, replacement.create().commandContext, newConstraint) && column != null) {
                // The column statement would add the new key while the saved one is still there (1068)
                throw new DBException("The primary key of " + table.getName() + " can't be replaced in the same save as a change of its "
                    + "AUTO_INCREMENT column " + DBUtils.getQuotedIdentifier(column) + ": save the column change first");
            }
            for (MySQLTableConstraintColumn keyColumn : CommonUtils.safeList(newConstraint.getAttributeReferences(monitor))) {
                newKey.add(keyColumn.getAttribute());
            }
        } else if (!delete || isDroppedWithColumn(monitor, commandContext, constraint)) {
            // Adding a key never takes a key away from the AUTO_INCREMENT column
            return;
        }
        MySQLTableColumn autoIncrement = null;
        for (MySQLTableColumn column : CommonUtils.safeList(table.getAttributes(monitor))) {
            if (isAutoIncrement(column)) {
                autoIncrement = column;
                break;
            }
        }
        if (autoIncrement == null || (!newKey.isEmpty() && newKey.get(0) == autoIncrement)) {
            return;
        }
        // Both servers want the AUTO_INCREMENT column to lead an index (1075); another index that starts with it keeps it valid
        for (MySQLTableIndex index : CommonUtils.safeCollection(table.getIndexes(monitor))) {
            List<MySQLTableIndexColumn> columns = index.getAttributeReferences(monitor);
            if (!index.isPrimary() && !CommonUtils.isEmpty(columns) && columns.get(0).getTableColumn() == autoIncrement) {
                return;
            }
        }
        throw new DBException("The AUTO_INCREMENT column " + DBUtils.getQuotedIdentifier(autoIncrement) + " of " + table.getName()
            + " must stay the first column of a key (MySQL/MariaDB error 1075): make it the first column of the primary key, "
            + "or save an index that starts with it first");
    }

    /**
     * Create command that knows its command context (to find a primary key replacement).
     */
    private class ConstraintCreateCommand extends ObjectCreateCommand {
        @Nullable
        private DBECommandContext commandContext;

        ConstraintCreateCommand(@NotNull MySQLTableConstraint object, @NotNull Map<String, Object> options) {
            super(object, ModelMessages.model_jdbc_create_new_object, options);
        }

        @Nullable
        @Override
        public DBEPersistAction[] getPersistActions(
            @NotNull DBRProgressMonitor monitor,
            @NotNull DBCExecutionContext executionContext,
            @NotNull Map<String, Object> options
        ) throws DBException {
            checkPrimaryKeyChange(monitor, commandContext, getObject(), false);
            return super.getPersistActions(monitor, executionContext, options);
        }
    }

    /**
     * Delete command that knows its command context (to find a primary key replacement) and, once the drop has been
     * executed (the model is updated only for executed commands), also takes the key's index out of the model.
     */
    private class ConstraintDeleteCommand extends ObjectDeleteCommand {
        @NotNull
        private final DBECommandContext commandContext;

        ConstraintDeleteCommand(@NotNull MySQLTableConstraint object, @NotNull DBECommandContext commandContext) {
            super(object, ModelMessages.model_jdbc_delete_object);
            this.commandContext = commandContext;
        }

        @Nullable
        @Override
        public DBEPersistAction[] getPersistActions(
            @NotNull DBRProgressMonitor monitor,
            @NotNull DBCExecutionContext executionContext,
            @NotNull Map<String, Object> options
        ) throws DBException {
            checkPrimaryKeyChange(monitor, commandContext, getObject(), true);
            return super.getPersistActions(monitor, executionContext, options);
        }

        @Override
        public void updateModel() {
            super.updateModel();
            MySQLTableConstraint constraint = getObject();
            if (constraint.isPersisted() && constraint.getConstraintType() != DBSEntityConstraintType.CHECK) {
                // The server drops the key's index with it (they are one object there)
                MySQLTable table = constraint.getTable();
                JDBCCompositeCache<MySQLCatalog, MySQLTable, MySQLTableIndex, MySQLTableIndexColumn> indexCache =
                    table.getContainer().getIndexCache();
                MySQLTableIndex index = DBUtils.findObject(indexCache.getCachedObjects(table), constraint.getName(), true);
                if (index != null) {
                    indexCache.removeObject(index, false);
                    DBUtils.fireObjectRemove(index);
                }
            }
        }
    }

    @Override
    protected MySQLTableConstraint createDatabaseObject(
        @NotNull DBRProgressMonitor monitor,
        @NotNull DBECommandContext context,
        @NotNull Object container,
        @Nullable Object from,
        @NotNull Map<String, Object> options
    ) throws DBException {
        MySQLTable table = (MySQLTable) container;
        // The table designer drops a saved key and makes it again with other columns. The server describes its index
        MySQLTableIndex replaced = from instanceof MySQLTableConstraint key && key.isPersisted() && key.getTable() == table
            ? DBUtils.findObject(table.getIndexes(monitor), key.getName(), true) : null;
        return new MySQLTableConstraint(
            table,
            "NewConstraint",
            replaced == null ? null : replaced.getDescription(),
            DBSEntityConstraintType.PRIMARY_KEY,
            false);
    }

    @NotNull
    @Override
    protected String getAddConstraintTypeClause(MySQLTableConstraint constraint) {
        if (constraint.getConstraintType() == DBSEntityConstraintType.UNIQUE_KEY) {
            return MySQLConstants.CONSTRAINT_UNIQUE; //$NON-NLS-1$
        } else if (constraint.getConstraintType() == DBSEntityConstraintType.CHECK) {
            return MySQLConstants.CONSTRAINT_CHECK; //$NON-NLS-1$
        }
        return super.getAddConstraintTypeClause(constraint);
    }

    @Override
    protected String getDropConstraintPattern(MySQLTableConstraint constraint) {
        if (constraint.getConstraintType() == DBSEntityConstraintType.PRIMARY_KEY) {
            return "ALTER TABLE " + PATTERN_ITEM_TABLE + " DROP PRIMARY KEY"; //$NON-NLS-1$ //$NON-NLS-2$ //$NON-NLS-3$
        } else if (constraint.getConstraintType() == DBSEntityConstraintType.CHECK) {
            return "ALTER TABLE " + constraint.getParentObject().getFullyQualifiedName(DBPEvaluationContext.DDL) +
                    " DROP CONSTRAINT " + DBUtils.getQuotedIdentifier(constraint);
        } else {
            return "ALTER TABLE " + PATTERN_ITEM_TABLE + " DROP KEY " + PATTERN_ITEM_CONSTRAINT; //$NON-NLS-1$ //$NON-NLS-2$ //$NON-NLS-3$
        }
    }

    @Override
    public StringBuilder getNestedDeclaration(
        @NotNull DBRProgressMonitor monitor,
        @NotNull MySQLTable owner,
        @NotNull DBECommandAbstract<MySQLTableConstraint> command,
        @NotNull Map<String, Object> options
    ) {
        if (command.getObject().getConstraintType() != DBSEntityConstraintType.PRIMARY_KEY) {
            return super.getNestedDeclaration(monitor, owner, command, options);
        }
        // A primary key has no name here: the catalog's name PRIMARY is refused by MariaDB (1280), any name is dropped by MySQL
        StringBuilder decl = new StringBuilder(40);
        decl.append(getAddConstraintTypeClause(command.getObject()));
        appendConstraintDefinition(decl, command);
        if (!CommonUtils.isEmpty(command.getObject().getDescription())) {
            decl.append(" COMMENT ").append(SQLUtils.quoteString(command.getObject(), command.getObject().getDescription())); //$NON-NLS-1$
        }
        return decl;
    }

    @Override
    protected void appendConstraintDefinition(@NotNull StringBuilder decl, @NotNull DBECommandAbstract<MySQLTableConstraint> command) {
        if (command.getObject().getConstraintType() == DBSEntityConstraintType.CHECK) {
            decl.append(" (").append((command.getObject()).getCheckClause()).append(")");
        } else {
            super.appendConstraintDefinition(decl, command);
        }
    }
}
