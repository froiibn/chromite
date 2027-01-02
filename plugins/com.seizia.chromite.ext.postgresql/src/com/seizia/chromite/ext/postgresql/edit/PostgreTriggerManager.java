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
import com.seizia.chromite.ext.postgresql.model.PostgreTableReal;
import com.seizia.chromite.ext.postgresql.model.PostgreTrigger;
import com.seizia.chromite.model.DBConstants;
import com.seizia.chromite.model.DBPDataSource;
import com.seizia.chromite.model.DBPEvaluationContext;
import com.seizia.chromite.model.DBUtils;
import com.seizia.chromite.model.edit.DBECommandContext;
import com.seizia.chromite.model.edit.DBEObjectRenamer;
import com.seizia.chromite.model.edit.DBEPersistAction;
import com.seizia.chromite.model.exec.DBCExecutionContext;
import com.seizia.chromite.model.impl.edit.SQLDatabasePersistAction;
import com.seizia.chromite.model.impl.sql.edit.struct.SQLTriggerManager;
import com.seizia.chromite.model.runtime.DBRProgressMonitor;
import com.seizia.chromite.model.sql.SQLConstants;
import com.seizia.chromite.model.sql.SQLDialect;
import com.seizia.chromite.model.sql.SQLUtils;
import com.seizia.chromite.model.struct.DBSObject;
import com.seizia.chromite.model.struct.cache.DBSObjectCache;
import org.jkiss.utils.CommonUtils;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * PostgreTriggerManager
 *
 * 설계: the change script of a saved trigger (Modify, Script as ALTER) must not lose the trigger, its comment or its firing
 * state. From PostgreSQL 14 a plain trigger is replaced in place ({@code CREATE OR REPLACE TRIGGER}): the trigger keeps its OID
 * and comment, and a failing statement leaves the old trigger as it was. Constraint triggers have no {@code OR REPLACE} and
 * older servers have none at all, so they are dropped and created again. Either way the server makes the new trigger fire on
 * origin, so the script ends with the comment and the firing state ({@link PostgreTrigger#getEnabledStateDDL}).
 * A drop and create runs as one {@code DO} block with the comment and the state ({@link #makeAtomicAction}): the server runs a
 * statement all or nothing, so a create that fails leaves the old trigger. A {@code BEGIN … COMMIT} would instead commit the
 * open transaction of a manual-commit session without asking; the block is one statement of that transaction.
 *
 * 변경 이력:
 * - 2026-12-19 Chromite: {@code CREATE OR REPLACE TRIGGER} from PostgreSQL 14, comment and firing state after the create. The
 *   script always dropped and created the trigger again: the comment was gone, a disabled trigger came back enabled, and a
 *   create that failed in auto-commit left no trigger (defect 478, docs/chromite/swing-source-editor.md).
 * - 2026-12-19 Chromite: the drop, create, comment and state statements of constraint triggers and servers below 14 run as one
 *   {@code DO} block. They ran one by one, so in auto-commit a create that failed left the trigger dropped (defect 499,
 *   docs/chromite/swing-source-editor.md).
 * - 2026-12-20 Chromite: the ';' after each statement of the {@code DO} block comes from {@code SQLUtils.getStatementEnd}; a
 *   statement that ended with a comment got the ';' in the comment (defect 519, docs/chromite/table-ddl-read-errors.md).
 * - 2026-12-29 Chromite: 이름을 바꿀 때 옛 이름을 서버의 이름으로 쌈. 따옴표로 싸인 것처럼 보이는 이름은 다른 객체를 가리켰다 (작업 869 PR 2,
 *   docs/chromite/model-fixes.md "따옴표로 싸인 것처럼 보이는 이름")
 * - 2027-01-02 Chromite: 설명만 비우면 설명만 지움. 값이 null이라 트리거도 다시 만들었다
 *   (작업 1461, docs/chromite/swing-object-properties.md "비운 설명")
 */
public class PostgreTriggerManager extends SQLTriggerManager<PostgreTrigger, PostgreTableReal> implements DBEObjectRenamer<PostgreTrigger> {

    /**
     * The start of a plain {@code CREATE TRIGGER} statement. {@code pg_get_triggerdef} writes {@code CREATE CONSTRAINT TRIGGER}
     * for a constraint trigger, which this does not match; the formatter may have changed the keywords' case.
     */
    private static final Pattern CREATE_TRIGGER = Pattern.compile("^(\\s*create)\\s+(trigger\\b)", Pattern.CASE_INSENSITIVE);

    /**
     * The tag of the dollar quote around a {@code DO} block ({@link #makeAtomicAction}); a number follows it while a statement
     * of the block contains it.
     */
    private static final String BLOCK_QUOTE_TAG = "chr";

    @Override
    public boolean canCreateObject(@NotNull Object container) {
        return true;
    }

    @Override
    public long getMakerOptions(@NotNull DBPDataSource dataSource) {
        return FEATURE_EDITOR_ON_CREATE;
    }

    @Override
    public DBSObjectCache<? extends DBSObject, PostgreTrigger> getObjectsCache(PostgreTrigger object) {
        return object.getParentObject().getTriggerCache();
    }

    @Override
    protected PostgreTrigger createDatabaseObject(
        @NotNull DBRProgressMonitor monitor,
        @NotNull DBECommandContext context,
        @NotNull Object container,
        @Nullable Object copyFrom,
        @NotNull Map<String, Object> options
    ) throws DBException {
        return new PostgreTrigger((PostgreTableReal) container, "new_trigger");
    }

    @Override
    protected void addObjectModifyActions(@NotNull DBRProgressMonitor monitor, @NotNull DBCExecutionContext executionContext, @NotNull List<DBEPersistAction> actions, @NotNull ObjectChangeCommand command, @NotNull Map<String, Object> options) {
        if (command.getProperties().size() > 1 || !command.hasProperty(DBConstants.PROP_ID_DESCRIPTION)) {
            createOrReplaceTriggerQuery(monitor, executionContext, actions, command.getObject(), false);
        }
    }

    @Override
    protected void addObjectExtraActions(@NotNull DBRProgressMonitor monitor, @NotNull DBCExecutionContext executionContext, @NotNull List<DBEPersistAction> actions, @NotNull NestedObjectCommand<PostgreTrigger, PropertyHandler> command, @NotNull Map<String, Object> options) throws DBException {
        if (command.hasProperty(DBConstants.PROP_ID_DESCRIPTION)) {
            actions.add(makeCommentAction(command.getObject()));
        }
    }

    @NotNull
    private static SQLDatabasePersistAction makeCommentAction(@NotNull PostgreTrigger trigger) {
        return new SQLDatabasePersistAction(
            "Comment trigger",
            "COMMENT ON TRIGGER " + DBUtils.getQuotedIdentifier(trigger) + " ON " + trigger.getTable().getFullyQualifiedName(DBPEvaluationContext.DDL) +
                " IS " + SQLUtils.quoteString(trigger, CommonUtils.notEmpty(trigger.getDescription())));
    }

    @Override
    protected void createOrReplaceTriggerQuery(@NotNull DBRProgressMonitor monitor, @NotNull DBCExecutionContext executionContext, @NotNull List<DBEPersistAction> actions, @NotNull PostgreTrigger trigger, boolean create) {
        if (!trigger.isPersisted()) {
            actions.add(new SQLDatabasePersistAction("Create trigger", trigger.getBody()));
            return;
        }
        String replaceText = getCreateOrReplaceText(trigger);
        List<DBEPersistAction> statements = new ArrayList<>();
        if (replaceText != null) {
            statements.add(new SQLDatabasePersistAction("Create or replace trigger", replaceText));
        } else {
            statements.add(new SQLDatabasePersistAction(
                "Drop trigger",
                "DROP TRIGGER IF EXISTS " + DBUtils.getQuotedIdentifier(trigger) + " ON " + trigger.getTable().getFullyQualifiedName(DBPEvaluationContext.DDL)
            ));
            statements.add(new SQLDatabasePersistAction("Create trigger", trigger.getBody()));
        }
        // The created (or replaced) trigger fires on origin, and a dropped one took its comment with it
        if (!CommonUtils.isEmpty(trigger.getDescription())) {
            statements.add(makeCommentAction(trigger));
        }
        String enabledStateDDL = trigger.getEnabledStateDDL();
        if (enabledStateDDL != null) {
            statements.add(new SQLDatabasePersistAction("Set trigger state", enabledStateDDL));
        }
        if (replaceText != null) {
            // A failing CREATE OR REPLACE leaves the trigger as it was
            actions.addAll(statements);
        } else {
            actions.add(makeAtomicAction("Recreate trigger", statements, trigger.getDataSource().getSQLDialect()));
        }
    }

    /**
     * The statements as one {@code DO} block, which the server runs all or nothing: a drop followed by a create that fails
     * leaves the object as it was. The block has no transaction control of its own, so in a manual-commit session it is one
     * more statement of the open transaction. The dollar-quote tag is one that no statement contains. The statements keep
     * their text; empty ones are left out, as {@code SQLUtils.generateScript} does, and the ';' after each is the one
     * {@code SQLUtils.getStatementEnd} gives (after a trailing comment's line, not into it).
     */
    @NotNull
    static SQLDatabasePersistAction makeAtomicAction(
        @NotNull String title,
        @NotNull List<DBEPersistAction> statements,
        @NotNull SQLDialect dialect
    ) {
        List<String> texts = new ArrayList<>();
        for (DBEPersistAction statement : statements) {
            String text = statement.getScript();
            if (!CommonUtils.isEmptyTrimmed(text)) {
                text = text.strip();
                texts.add(text + SQLUtils.getStatementEnd(dialect, text, SQLConstants.DEFAULT_STATEMENT_DELIMITER, "\n"));
            }
        }
        String tag = "$" + BLOCK_QUOTE_TAG + "$";
        for (int i = 1; containsAny(texts, tag); i++) {
            tag = "$" + BLOCK_QUOTE_TAG + i + "$";
        }
        return new SQLDatabasePersistAction(title, "DO " + tag + "\nBEGIN\n" + String.join("\n\n", texts) + "\nEND\n" + tag);
    }

    private static boolean containsAny(@NotNull List<String> texts, @NotNull String part) {
        for (String text : texts) {
            if (text.contains(part)) {
                return true;
            }
        }
        return false;
    }

    /**
     * The trigger's definition as {@code CREATE OR REPLACE TRIGGER} (PostgreSQL 14 and later), null where the server or the
     * statement has no such form (constraint triggers).
     */
    @Nullable
    private static String getCreateOrReplaceText(@NotNull PostgreTrigger trigger) {
        String body = trigger.getBody();
        if (body == null || !trigger.getDataSource().isServerVersionAtLeast(14, 0)) {
            return null;
        }
        Matcher matcher = CREATE_TRIGGER.matcher(body);
        if (!matcher.find()) {
            return null;
        }
        // Keep the case the formatter gave the keywords
        String orReplace = Character.isLowerCase(matcher.group(2).charAt(0)) ? "or replace" : "OR REPLACE";
        return matcher.group(1) + " " + orReplace + " " + matcher.group(2) + body.substring(matcher.end());
    }

    @Override
    protected void addObjectDeleteActions(@NotNull DBRProgressMonitor monitor, @NotNull DBCExecutionContext executionContext, @NotNull List<DBEPersistAction> actions, @NotNull ObjectDeleteCommand command, @NotNull Map<String, Object> options) {
        actions.add(new SQLDatabasePersistAction(
                "Drop trigger",
                "DROP TRIGGER " + DBUtils.getQuotedIdentifier(command.getObject()) + " ON " + command.getObject().getTable().getFullyQualifiedName(DBPEvaluationContext.DDL)
        ));
    }

    @Override
    public void renameObject(@NotNull DBECommandContext commandContext, @NotNull PostgreTrigger object, @NotNull Map<String, Object> options, @NotNull String newName) throws DBException {
        processObjectRename(commandContext, object, options, newName);
    }

    @Override
    protected void addObjectRenameActions(@NotNull DBRProgressMonitor monitor, @NotNull DBCExecutionContext executionContext, @NotNull List<DBEPersistAction> actions, @NotNull ObjectRenameCommand command, @NotNull Map<String, Object> options) {
        PostgreTrigger trigger = command.getObject();
        PostgreDataSource dataSource = trigger.getDataSource();
        actions.add(new SQLDatabasePersistAction(
            "Rename trigger",
            "ALTER TRIGGER " + dataSource.getSQLDialect().getQuotedObjectName(command.getOldName()) + " ON " + trigger.getTable().getFullyQualifiedName(DBPEvaluationContext.DDL) + " RENAME TO " + DBUtils.getQuotedIdentifier(dataSource, command.getNewName())
        ));
    }
}
