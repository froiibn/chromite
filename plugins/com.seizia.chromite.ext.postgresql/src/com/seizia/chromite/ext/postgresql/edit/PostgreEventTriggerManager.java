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

package com.seizia.chromite.ext.postgresql.edit;

import org.jkiss.code.NotNull;
import org.jkiss.code.Nullable;
import org.jkiss.dbeaver.DBException;
import com.seizia.chromite.ext.postgresql.model.PostgreDataSource;
import com.seizia.chromite.ext.postgresql.model.PostgreDatabase;
import com.seizia.chromite.ext.postgresql.model.PostgreEventTrigger;
import com.seizia.chromite.model.DBConstants;
import com.seizia.chromite.model.DBPDataSource;
import com.seizia.chromite.model.DBUtils;
import com.seizia.chromite.model.edit.DBECommandContext;
import com.seizia.chromite.model.edit.DBEObjectRenamer;
import com.seizia.chromite.model.edit.DBEPersistAction;
import com.seizia.chromite.model.exec.DBCExecutionContext;
import com.seizia.chromite.model.impl.edit.SQLDatabasePersistAction;
import com.seizia.chromite.model.impl.sql.edit.struct.SQLTriggerManager;
import com.seizia.chromite.model.runtime.DBRProgressMonitor;
import com.seizia.chromite.model.sql.SQLUtils;
import com.seizia.chromite.model.struct.DBSObject;
import com.seizia.chromite.model.struct.cache.DBSObjectCache;
import org.jkiss.utils.CommonUtils;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/**
 * PostgreEventTriggerManager
 *
 * 설계: PostgreSQL has no {@code CREATE OR REPLACE EVENT TRIGGER}, and the event, the tags and the function cannot be
 * changed by {@code ALTER EVENT TRIGGER}, so the change script of a saved event trigger (Modify, Script as ALTER) drops it and
 * creates it again. The new trigger fires on origin and has no comment, so the script ends with the comment and the firing
 * state ({@link PostgreEventTrigger#getEnabledStateDDL}). The four statements run as one {@code DO} block
 * ({@link PostgreTriggerManager#makeAtomicAction}), so a create that fails leaves the old trigger.
 *
 * 변경 이력:
 * - 2026-12-19 Chromite: comment and firing state after the create; a disabled, replica or always event trigger came back
 *   enabled on origin and without its comment (defect 478, docs/chromite/swing-source-editor.md).
 * - 2026-12-19 Chromite: the drop, create, comment and state statements run as one {@code DO} block. They ran one by one, so in
 *   auto-commit a create that failed left the event trigger dropped (defect 499, docs/chromite/swing-source-editor.md).
 * - 2026-12-20 Chromite: passes the dialect to {@link PostgreTriggerManager#makeAtomicAction}, which ends each statement with
 *   {@code SQLUtils.getStatementEnd} (defect 519, docs/chromite/table-ddl-read-errors.md).
 * - 2026-12-29 Chromite: 이름을 바꿀 때 옛 이름을 서버의 이름으로 쌈. 따옴표로 싸인 것처럼 보이는 이름은 다른 객체를 가리켰다 (작업 869 PR 2,
 *   docs/chromite/model-fixes.md "따옴표로 싸인 것처럼 보이는 이름")
 * - 2027-01-02 Chromite: 설명만 비우면 설명만 지움. 값이 null이라 이벤트 트리거도 다시 만들었다
 *   (작업 1461, docs/chromite/swing-object-properties.md "비운 설명")
 */
public class PostgreEventTriggerManager extends SQLTriggerManager<PostgreEventTrigger, PostgreDatabase> implements DBEObjectRenamer<PostgreEventTrigger> {

    @Override
    public boolean canCreateObject(@NotNull Object container) {
        return true;
    }

    @Override
    public long getMakerOptions(@NotNull DBPDataSource dataSource) {
        return FEATURE_EDITOR_ON_CREATE;
    }

    @Override
    public DBSObjectCache<? extends DBSObject, PostgreEventTrigger> getObjectsCache(PostgreEventTrigger object) {
        return object.getDatabase().getEventTriggersCache();
    }

    @Override
    protected PostgreEventTrigger createDatabaseObject(
        @NotNull DBRProgressMonitor monitor,
        @NotNull DBECommandContext context,
        @NotNull Object container,
        @Nullable Object copyFrom,
        @NotNull Map<String, Object> options
    ) {
        return new PostgreEventTrigger((PostgreDatabase) container, "new_event_trigger");
    }

    @Override
    protected void addObjectModifyActions(@NotNull DBRProgressMonitor monitor, @NotNull DBCExecutionContext executionContext, @NotNull List<DBEPersistAction> actions, @NotNull ObjectChangeCommand command, @NotNull Map<String, Object> options) {
        if (command.getProperties().size() > 1 || !command.hasProperty(DBConstants.PROP_ID_DESCRIPTION)) {
            createOrReplaceTriggerQuery(monitor, executionContext, actions, command.getObject(), false);
        }
    }

    @Override
    protected void addObjectExtraActions(@NotNull DBRProgressMonitor monitor, @NotNull DBCExecutionContext executionContext, @NotNull List<DBEPersistAction> actions, @NotNull NestedObjectCommand<PostgreEventTrigger, PropertyHandler> command, @NotNull Map<String, Object> options) {
        if (command.hasProperty(DBConstants.PROP_ID_DESCRIPTION)) {
            actions.add(makeCommentAction(command.getObject()));
        }
    }

    @NotNull
    private static SQLDatabasePersistAction makeCommentAction(@NotNull PostgreEventTrigger trigger) {
        return new SQLDatabasePersistAction(
            "Comment event trigger",
            "COMMENT ON EVENT TRIGGER " + DBUtils.getQuotedIdentifier(trigger) +
                " IS " + SQLUtils.quoteString(trigger, CommonUtils.notEmpty(trigger.getDescription())));
    }

    @Override
    protected void createOrReplaceTriggerQuery(@NotNull DBRProgressMonitor monitor, @NotNull DBCExecutionContext executionContext, @NotNull List<DBEPersistAction> actions, @NotNull PostgreEventTrigger trigger, boolean create) {
        if (!trigger.isPersisted()) {
            actions.add(new SQLDatabasePersistAction("Create trigger", trigger.getBody()));
            return;
        }
        List<DBEPersistAction> statements = new ArrayList<>();
        statements.add(new SQLDatabasePersistAction(
            "Drop event trigger",
            "DROP EVENT TRIGGER IF EXISTS " + DBUtils.getQuotedIdentifier(trigger)
        ));
        statements.add(new SQLDatabasePersistAction("Create trigger", trigger.getBody()));
        // The created trigger fires on origin and has no comment: give back the dropped one's
        if (!CommonUtils.isEmpty(trigger.getDescription())) {
            statements.add(makeCommentAction(trigger));
        }
        String enabledStateDDL = trigger.getEnabledStateDDL();
        if (enabledStateDDL != null) {
            statements.add(new SQLDatabasePersistAction("Set event trigger state", enabledStateDDL));
        }
        actions.add(PostgreTriggerManager.makeAtomicAction("Recreate event trigger", statements, trigger.getDataSource().getSQLDialect()));
    }

    @Override
    protected void addObjectDeleteActions(@NotNull DBRProgressMonitor monitor, @NotNull DBCExecutionContext executionContext, @NotNull List<DBEPersistAction> actions, @NotNull ObjectDeleteCommand command, @NotNull Map<String, Object> options) {
        actions.add(new SQLDatabasePersistAction(
            "Drop event trigger",
            "DROP EVENT TRIGGER " + DBUtils.getQuotedIdentifier(command.getObject())
        ));
    }

    @Override
    public void renameObject(@NotNull DBECommandContext commandContext, @NotNull PostgreEventTrigger object, @NotNull Map<String, Object> options, @NotNull String newName) throws DBException {
        processObjectRename(commandContext, object, options, newName);
    }

    @Override
    protected void addObjectRenameActions(@NotNull DBRProgressMonitor monitor, @NotNull DBCExecutionContext executionContext, @NotNull List<DBEPersistAction> actions, @NotNull ObjectRenameCommand command, @NotNull Map<String, Object> options) {
        PostgreDataSource dataSource = command.getObject().getDataSource();
        actions.add(new SQLDatabasePersistAction(
            "Rename event trigger",
            "ALTER EVENT TRIGGER " + dataSource.getSQLDialect().getQuotedObjectName(command.getOldName()) + " RENAME TO " + DBUtils.getQuotedIdentifier(dataSource, command.getNewName())
        ));
    }
}
