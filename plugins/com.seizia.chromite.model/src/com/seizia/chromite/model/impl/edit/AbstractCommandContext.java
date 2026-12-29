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
package com.seizia.chromite.model.impl.edit;

import org.jkiss.code.NotNull;
import org.jkiss.code.Nullable;
import org.jkiss.dbeaver.DBException;
import com.seizia.chromite.Log;
import com.seizia.chromite.model.DBPObject;
import com.seizia.chromite.model.DBUtils;
import com.seizia.chromite.model.edit.*;
import com.seizia.chromite.model.edit.prop.DBECommandDeleteObject;
import com.seizia.chromite.model.exec.*;
import com.seizia.chromite.model.messages.ModelMessages;
import com.seizia.chromite.model.runtime.DBRProgressMonitor;
import com.seizia.chromite.model.runtime.VoidProgressMonitor;
import com.seizia.chromite.runtime.DBInterruptedException;
import com.seizia.chromite.runtime.DBWorkbench;
import org.jkiss.utils.ArrayUtils;
import org.jkiss.utils.CommonUtils;

import java.util.*;

/**
 * DBECommandContextImpl
 *
 * 변경 이력:
 * - 2026-11-08 Chromite: 저장이 중간에 실패하면 실행된 명령에 합쳐진 명령(같은 객체의 속성 편집들, 복합 명령)도 명령 목록에서 지움.
 *   실행된 명령 정보만 지워서 합쳐진 원래 명령이 남았고, 다음 저장이 이미 적용한 변경을 다시 실행했으며 편집기는 모든 변경을 대기로 보였다.
 *   저장한 문장({@link #getAppliedActions})도 기록해 편집기가 무엇이 적용됐는지 보일 수 있게 함
 *   (docs/chromite/swing-table-designer.md "저장이 중간에 실패할 때")
 * - 2026-12-05 Chromite: 저장이 실패한 뒤의 롤백을 쿼리 관리자에 기록한다. 전에는 기록을 끈 채 롤백해서 서버에는 트랜잭션이 없는데
 *   열린 트랜잭션 표시가 오류 직후 드라이버가 알린 상태(PostgreSQL 중단됨, SQL Server 변경 있음)를 계속 보였고, 다음 개체 변경·연결 끊기·
 *   종료 질문이 없는 트랜잭션을 물었다. 롤백은 서버가 트랜잭션을 중단했어도 명령이 직접 한다(사용자 결정 B): 개체 변경 전 질문이 열린
 *   트랜잭션을 이미 끝내게 하므로 이 트랜잭션에는 이 명령의 문장만 있고, 중단된 트랜잭션은 롤백으로만 끝나며, 묻는 동안 세션을 쓸 수
 *   없다(앱 변경 #230, docs/chromite/transactions.md "실패한 개체 저장의 트랜잭션")
 * - 2026-12-27 Chromite: 저장하다 연결이 끊기면 다음 세션을 사용자의 커밋 방식으로 엶. 롤백이 실패하면 자동 커밋으로 바꾸지 않음. 바꾸면 롤백하지
 *   못한 문장이 커밋된다 (작업 802, docs/chromite/transactions.md "연결이 끊긴 세션의 커밋 방식")
 * - 2026-12-27 롤백이 실패해 세션이 수동 커밋으로 남으면 오류가 그것을 말함({@code ModelMessages.error_save_manual_commit}) (작업 803,
 *   docs/chromite/transactions.md "답이 오지 않은 커밋")
 * - 2026-12-27 저장을 취소하면 {@link DBInterruptedException}으로 끝나고 실행하지 않은 명령이 남음. 전에는 반만 실행한 명령을 커밋하고 나머지를
 *   버린 뒤 다 저장한 것처럼 돌아갔다. DDL을 스스로 커밋하는 DB에서 반만 실행된 명령의 문장도 {@link #getAppliedActions}가 알림
 *   (작업 837, docs/chromite/swing-table-designer.md "저장을 취소할 때")
 * - 2026-12-27 세션을 되돌리는 문장이 실패해도 먼저 난 오류를 알리고, 세션이 실제로 있는 곳을 다시 읽음. 전에는 모델이 떠난 곳을 기본으로 알아
 *   다음 명령이 다른 DB에서 돌 수 있었다 (작업 842, docs/chromite/swing-table-designer.md "세션을 되돌리는 문장")
 * - 2026-12-27 실행 중인 문장을 취소해 드라이버가 낸 오류도 저장의 취소로 끝남({@link DBExecUtils#isCanceledByUser}). 전에는 저장의 실패로 보였다 (작업 844,
 *   docs/chromite/swing-table-designer.md "저장을 취소할 때")
 * - 2026-12-27 {@link #isStoppedStatementUnknown}: 롤백한 저장의 문장은 드라이버가 답을 받지 못했어도 적용되지 않은 것임을 화면이 알 수 있게 함
 *   (작업 894, docs/chromite/transactions.md "드라이버가 만든 취소")
 * - 2026-12-28 저장의 첫 문장 전에 모든 명령을 객체 관리자에게 물음({@link DBEObjectManager#checkBeforeSave}). 거절하면 아무 문장도 보내지 않고 변경은
 *   그대로 남는다 (작업 1071, docs/chromite/mysql-narrowed-columns.md)
 * - 2026-12-28 {@link DBECommandRename#isRunLast}인 이름 바꾸기는 다른 모든 명령 뒤에 실행함. 모델이 저장까지 서버의 이름을 지키므로 다른 문장은 모두
 *   옛 이름을 쓴다 (작업 1101, docs/chromite/swing-table-designer.md "테이블의 새 이름은 저장까지 디자이너에만")
 * - 2026-12-28 그 이름 바꾸기들의 차례를 이름으로 정하고, 이름을 맞바꾸면 임시 이름을 거침({@link LastRenames}). 한 번에 저장할 수 없는 변경은 첫 문장
 *   전에 거절함({@link #createValidateOptions}). 디자이너의 이름 바꾸기가 모두 저장의 끝으로 가서, 이름 바꾸기를 하위 개체의 명령보다 앞에 두던 규칙
 *   (작업 1092)은 지움 (작업 1127·1080, docs/chromite/swing-table-designer.md "열·키·인덱스의 새 이름도 저장까지 디자이너에만")
 * - 2026-12-28 서버에 있는 개체를 고친 뒤 지우면 삭제만 남음 (작업 1103, docs/chromite/swing-table-designer.md "고친 열을 지우기")
 * - 2026-12-29 기록하지 않는 문장이 실패해도 세션의 기록을 다시 켬. 같은 저장에서 그 뒤에 실행한 문장과 롤백이 쿼리 관리자에 남지 않았다
 *   (작업 1310, docs/chromite/password-handling.md)
 * - 2026-12-29 기록하지 않는 문장의 오류에서 문장을 뺌({@link DBExecUtils#withoutStatement}). Oracle이 거절한 문장의 비밀번호가 디버그 로그에 남았다
 *   (작업 1316, docs/chromite/password-handling.md "거절된 문장의 오류")
 */
public abstract class AbstractCommandContext implements DBECommandContext {

    private static final Log log = Log.getLog(AbstractCommandContext.class);

    private final DBCExecutionContext executionContext;
    private final List<CommandInfo> commands = new ArrayList<>();
    private final List<CommandInfo> undidCommands = new ArrayList<>();
    private List<CommandQueue> commandQueues;
    // Of the command queues
    private LastRenames lastRenames;
    // The statements saves applied to the database since the last completed save (committed, or run without a transaction)
    private final List<DBEPersistAction> appliedActions = new ArrayList<>();
    private boolean stoppedStatementUnknown;

    private final Map<Object, Object> userParams = new HashMap<>();
    private final List<DBECommandListener> listeners = new ArrayList<>();

    private final boolean atomic;

    /**
     * Creates new context
     * @param executionContext Execution context
     * @param atomic atomic context reflect commands in UI only after all commands were executed. Non-atomic
     *               reflects each command at the moment it executed
     */
    public AbstractCommandContext(DBCExecutionContext executionContext, boolean atomic)
    {
        this.executionContext = executionContext;
        this.atomic = atomic;
    }

    @Nullable
    @Override
    public DBCExecutionContext getExecutionContext()
    {
        return executionContext;
    }

    @Override
    public boolean isDirty()
    {
        synchronized (commands) {
            for (CommandQueue queue : getCommandQueues()) {
                if (!queue.isEmpty()) {
                    return true;
                }
            }
            return false;
        }
    }

    /**
     * The statements {@link #saveChanges} applied to the database since the last save that completed (or the last reset).
     * After a save that failed or was canceled partway, also one retried by the error recovery, these are the changes that
     * stay in the database although the save did not complete. The statements that only set up the session and put it back
     * (initializers, finalizers) are not among those of a command that ran in part.
     */
    @NotNull
    public List<DBEPersistAction> getAppliedActions() {
        return List.copyOf(appliedActions);
    }

    /**
     * Whether the statement at which the last save ended, the first one that is not among {@link #getAppliedActions}, may be
     * applied all the same: its answer never came, and the save did not take it back with its own transaction.
     */
    public boolean isStoppedStatementUnknown() {
        return stoppedStatementUnknown;
    }

    /**
     * Saves the pending changes. A cancel is noticed between two statements and ends the save as a failure there does, with
     * {@link DBInterruptedException}: what was not run stays pending. A cancel after the last statement changes nothing.
     */
    @Override
    public void saveChanges(@NotNull DBRProgressMonitor monitor, @NotNull Map<String, Object> options) throws DBException {
        stoppedStatementUnknown = false;
        if (!executionContext.isConnected()) {
            executionContext.invalidateContext(monitor);
            if (!executionContext.isConnected()) {
                throw new DBException("Context [" + executionContext.getContextName() + "] isn't connected to the database");
            }
        }

        // Execute commands in transaction
        DBCTransactionManager txnManager = DBUtils.getTransactionManager(executionContext);
        boolean useAutoCommit;

        // Validate commands
        {
            Map<String, Object> validateOptions = createValidateOptions();
            for (CommandQueue queue : getCommandQueues()) {
                for (CommandInfo cmd : queue.commands) {
                    cmd.command.validateCommand(monitor, validateOptions);
                }
            }
            useAutoCommit = CommonUtils.getOption(validateOptions, OPTION_AVOID_TRANSACTIONS);
        }

        if (!executionContext.getDataSource().getInfo().supportsTransactionsForDDL()) {
            // Use transaction mode of the session instead
            txnManager = null;
        }

        boolean oldAutoCommit = false;
        if (txnManager != null && txnManager.isSupportsTransactions()) {
            oldAutoCommit = txnManager.isAutoCommit();
            if (oldAutoCommit != useAutoCommit) {
                try {
                    txnManager.setAutoCommit(monitor, useAutoCommit);
                } catch (DBCException e) {
                    log.warn("Can't switch to transaction mode", e);
                }
            }
        }

        boolean rollbackFailed = false;
        boolean undone = false;
        boolean checked = false;
        try {
            checkCommands(monitor);
            checked = true;
            executeCommands(monitor, options, useAutoCommit ? null : txnManager);

            // Clear commands. We can't undo after save
            clearCommandQueues();
        } catch (Throwable e) {
            // Rollback changes of last command, also when the server aborted the transaction (PostgreSQL): the question
            // before an object change already ended any open transaction, so this one holds only the command's own
            // statements, and an aborted transaction ends only with a rollback (asking would leave the session unusable
            // until the user answers). Recorded like any rollback, so that the open transaction indicators do not keep
            // showing the state the database reported right after the error
            if (txnManager != null && txnManager.isSupportsTransactions() && !txnManager.isAutoCommit()) {
                try (DBCSession session = executionContext.openSession(monitor, DBCExecutionPurpose.UTIL, "Rollback script transaction")) {
                    txnManager.rollback(session, null);
                    undone = !txnManager.isDdlCommitting() && !DBCUnansweredCommitException.isCauseOf(e);
                } catch (DBCException e1) {
                    log.warn("Can't rollback transaction after error", e1);
                    rollbackFailed = true;
                }
            }
            stoppedStatementUnknown = checked && !undone && DBExecUtils.isStatementAnswerLost(executionContext.getDataSource(), e);
            if (rollbackFailed && oldAutoCommit != useAutoCommit && !txnManager.restoreLostSessionMode(oldAutoCommit)) {
                // The session keeps manual commit: switching to auto-commit would commit what could not be rolled back
                throw new DBException(ModelMessages.error_save_manual_commit, e);
            }
            throw e;
        } finally {
            if (txnManager != null && txnManager.isSupportsTransactions()) {
                if (oldAutoCommit != useAutoCommit && !rollbackFailed) {
                    txnManager.restoreAutoCommit(monitor, oldAutoCommit);
                }
            }
        }
    }

    /**
     * The options to validate the commands of this context with, before their statements are shown or run.
     *
     * @throws DBException the changes can't be saved together
     */
    @NotNull
    public Map<String, Object> createValidateOptions() throws DBException {
        synchronized (commands) {
            getCommandQueues();
            if (lastRenames.getConflict() != null) {
                throw new DBException(lastRenames.getConflict());
            }
            Map<String, Object> options = new HashMap<>();
            options.put(DBEObjectRenamer.OPTION_RENAMED_OBJECTS, lastRenames.getNewNames());
            return options;
        }
    }

    /**
     * The new names of the objects that keep their names in the model until the save has renamed them, by object (identity).
     */
    @NotNull
    public Map<DBPObject, String> getPendingNames() {
        synchronized (commands) {
            getCommandQueues();
            return lastRenames.getNewNames();
        }
    }

    /**
     * Whether SQL text that the user typed, and that the statements of the command contain, uses a column of this name. The
     * user means the columns as they are named when the save is done.
     *
     * @param certain only where the name can't be anything else than a column
     */
    protected boolean isNameTyped(@NotNull DBECommand<?> command, @NotNull String name, boolean certain) {
        return false;
    }

    /**
     * In the transaction mode of the save, so that what the checks read ends with it.
     */
    private void checkCommands(@NotNull DBRProgressMonitor monitor) throws DBException {
        Map<DBECommand<?>, CommandQueue> saved = new LinkedHashMap<>();
        for (CommandQueue queue : getCommandQueues()) {
            for (CommandInfo cmd : queue.commands) {
                while (cmd.mergedBy != null) {
                    cmd = cmd.mergedBy;
                }
                if (cmd.command instanceof RenameCycleCommand cycle) {
                    // The manager knows only the renames in it
                    cycle.getRenames().forEach(rename -> saved.putIfAbsent((DBECommand<?>) rename, queue));
                } else {
                    saved.putIfAbsent(cmd.command, queue);
                }
            }
        }
        List<DBECommand<?>> savedCommands = List.copyOf(saved.keySet());
        for (Map.Entry<DBECommand<?>, CommandQueue> entry : saved.entrySet()) {
            if (monitor.isCanceled()) {
                // Noticed before the first statement
                return;
            }
            try {
                entry.getValue().objectManager.checkBeforeSave(monitor, executionContext, entry.getKey(), savedCommands);
            } catch (DBException e) {
                throw DBExecUtils.isCanceledByUser(monitor, executionContext.getDataSource(), e) ? createCancelError(e) : e;
            }
        }
    }

    private void executeCommands(DBRProgressMonitor monitor, Map<String, Object> options, DBCTransactionManager txnManager) throws DBException {
        List<CommandQueue> commandQueues = getCommandQueues();
        // MySQL and Oracle commit each DDL statement, also in a transaction
        boolean ddlCommits = txnManager != null && txnManager.isDdlCommitting();

        // Execute commands
        List<CommandInfo> executedCommands = new ArrayList<>();
        try {
            for (CommandQueue queue : commandQueues) {
                // Make list of not-executed commands
                for (int i = 0; i < queue.commands.size(); i++) {
                    CommandInfo cmd = queue.commands.get(i);
                    while (cmd.mergedBy != null) {
                        cmd = cmd.mergedBy;
                    }
                    if (!cmd.executed) {
                        // Persist changes
                        //if (CommonUtils.isEmpty(cmd.persistActions)) {
                            DBEPersistAction[] persistActions = readPersistActions(monitor, cmd.command, options);
                            if (!ArrayUtils.isEmpty(persistActions)) {
                                cmd.persistActions = new ArrayList<>(persistActions.length);
                                for (DBEPersistAction action : persistActions) {
                                    cmd.persistActions.add(new PersistInfo(action));
                                }
                            }
                        //}
                        if (!CommonUtils.isEmpty(cmd.persistActions)) {
                            List<DBEPersistAction> commandApplied = new ArrayList<>();
                            try (DBCSession session = openCommandPersistContext(monitor, cmd.command)) {
                                DBException error = null;
                                boolean sent = false;
                                for (PersistInfo persistInfo : cmd.persistActions) {
                                    DBEPersistAction.ActionType actionType = persistInfo.action.getType();
                                    if (actionType == DBEPersistAction.ActionType.COMMENT) {
                                        // Skip pure comments
                                        continue;
                                    }
                                    if (persistInfo.executed && actionType == DBEPersistAction.ActionType.NORMAL) {
                                        continue;
                                    }
                                    if (error == null && actionType != DBEPersistAction.ActionType.FINALIZER && monitor.isCanceled()) {
                                        // The command ran in part: as after a failed statement, only the finalizers still run.
                                        // They put the session the whole connection shares back (SQL Server's current database)
                                        error = createCancelError(null);
                                    }
                                    try {
                                        if (error == null || sent && actionType == DBEPersistAction.ActionType.FINALIZER) {
                                            sent = true;
                                            boolean disableSessionLogging = session.isLoggingEnabled() && cmd.command.isDisableSessionLogging();
                                            if (disableSessionLogging) {
                                                session.enableLogging(false);
                                            }
                                            try {
                                                queue.objectManager.executePersistAction(session, cmd.command, persistInfo.action);
                                            } finally {
                                                if (disableSessionLogging) {
                                                    session.enableLogging(true);
                                                }
                                            }
                                            commandApplied.add(persistInfo.action);
                                        }
                                        persistInfo.executed = true;
                                    } catch (DBException e) {
                                        DBException shown = cmd.command.isDisableSessionLogging() ? DBExecUtils.withoutStatement(e) : e;
                                        persistInfo.error = shown;
                                        persistInfo.executed = false;
                                        if (actionType == DBEPersistAction.ActionType.FINALIZER) {
                                            // The session stays where the command took it: the next command has to know
                                            log.warn("Error putting the session back", shown);
                                            DBCExecutionContextDefaults<?, ?> contextDefaults = executionContext.getContextDefaults();
                                            if (contextDefaults != null) {
                                                DBUtils.refreshContextDefaultsAndReflect(monitor, contextDefaults, executionContext);
                                            }
                                        }
                                        if (error == null && actionType != DBEPersistAction.ActionType.OPTIONAL) {
                                            error = DBExecUtils.isCanceledByUser(monitor, executionContext.getDataSource(), e)
                                                ? createCancelError(shown) : shown;
                                        }
                                    }
                                }
                                boolean inTransaction = txnManager != null && txnManager.isSupportsTransactions() && !txnManager.isAutoCommit();
                                if (error != null) {
                                    if (!inTransaction || ddlCommits) {
                                        // The statements before the failed one or the cancel stay; in a transaction that
                                        // holds DDL, the save rolls them back
                                        for (DBEPersistAction action : commandApplied) {
                                            if (action.getType() != DBEPersistAction.ActionType.INITIALIZER
                                                && action.getType() != DBEPersistAction.ActionType.FINALIZER) {
                                                appliedActions.add(action);
                                            }
                                        }
                                        if (cmd.command instanceof RenameCycleCommand cycle) {
                                            cycle.applyToModel(commandApplied);
                                        }
                                    }
                                    throw error;
                                }
                                if (inTransaction) {
                                    // Commit all processed changes for every command
                                    // Because most databases do not support transactional DDL
                                    /// and we cannot revert saved changes anyway
                                    txnManager.commit(session);
                                }
                                appliedActions.addAll(commandApplied);
                            }
                            cmd.executed = true;
                        }
                    }
                    if (cmd.executed) {
                        // Remove only executed commands
                        // Commands which do not perform any persist actions
                        // should remain - they constructs queue by merging with other commands
                        synchronized (commands) {
                            // Remove original command from stack
                            //final CommandInfo thisCommand = queue.commands.get(i);
                            commands.remove(cmd);
                            // And the commands merged into it (property edits merged into one change): left in the stack,
                            // a save that fails later would keep them, and the next save would run them again
                            CommandInfo executed = cmd;
                            commands.removeIf(info -> getMergeTarget(info) == executed);
                        }
                    }
                    if (!executedCommands.contains(cmd)) {
                        executedCommands.add(cmd);
                    }
                }
            }

            // Let's clear commands
            // If everything went well then there should be nothing to do else.
            // But some commands may still remain in queue if they merged each other
            // (e.g. create + delete of the same entity produce 2 commands and zero actions).
            // There were no exceptions during save (a cancel is one) so we assume that everything went well
            commands.clear();
            userParams.clear();
            appliedActions.clear();

/*
            // Refresh object states
            for (CommandQueue queue : commandQueues) {
                if (queue.getObject() instanceof DBPStatefulObject) {
                    try {
                        ((DBPStatefulObject) queue.getObject()).refreshObjectState(monitor);
                    } catch (DBCException e) {
                        // Just report an error
                        log.error(e);
                    }
                }
            }
*/
        }
        finally {
            try {
                // Update UI
                if (atomic) {
                    for (CommandInfo cmd : executedCommands) {
                        if (cmd.reflector != null) {
                            cmd.reflector.redoCommand(cmd.command);
                        }
                    }
                }

                // Update model
                for (CommandInfo cmd : executedCommands) {
                    cmd.command.updateModel();
                }
            } catch (Exception e) {
                log.warn("Error updating model", e);
            }

            clearCommandQueues();
            clearUndidCommands();

            // Notify listeners
            for (DBECommandListener listener : getListeners()) {
                listener.onSave();
            }
        }
    }

    /**
     * The statements of a command that is about to run. After a cancel nothing may run any more: they are read only to know
     * whether the command has any (some commands only make up others, and leave nothing undone), with a monitor of its own,
     * because a read with the canceled one may be cut short.
     *
     * @throws DBInterruptedException the save was canceled before this command
     */
    @Nullable
    private DBEPersistAction[] readPersistActions(
        @NotNull DBRProgressMonitor monitor,
        @NotNull DBECommand<?> command,
        @NotNull Map<String, Object> options
    ) throws DBException {
        if (!monitor.isCanceled()) {
            DBEPersistAction[] persistActions = command.getPersistActions(monitor, executionContext, options);
            if (!monitor.isCanceled()) {
                return persistActions;
            }
        }
        DBEPersistAction[] persistActions = command.getPersistActions(new VoidProgressMonitor(), executionContext, options);
        if (persistActions != null) {
            for (DBEPersistAction action : persistActions) {
                if (action.getType() != DBEPersistAction.ActionType.COMMENT) {
                    throw createCancelError(null);
                }
            }
        }
        return persistActions;
    }

    @NotNull
    private static DBInterruptedException createCancelError(@Nullable DBException cause) {
        return new DBInterruptedException("The save was canceled", cause);
    }

    @Override
    public void resetChanges(boolean undoCommands)
    {
        synchronized (commands) {
            try {
                if (undoCommands) {
                    while (!commands.isEmpty()) {
                        undoCommand();
                    }
                }
                clearUndidCommands();
                clearCommandQueues();

                commands.clear();
                userParams.clear();
                appliedActions.clear();
            } finally {
                for (DBECommandListener listener : getListeners()) {
                    listener.onReset();
                }
            }
        }
    }

    @NotNull
    @Override
    public Collection<? extends DBECommand<?>> getFinalCommands()
    {
        synchronized (commands) {
            List<DBECommand<?>> cmdCopy = new ArrayList<>(commands.size());
            for (CommandQueue queue : getCommandQueues()) {
                for (CommandInfo cmdInfo : queue.commands) {
                    while (cmdInfo.mergedBy != null) {
                        cmdInfo = cmdInfo.mergedBy;
                    }
                    if (!cmdCopy.contains(cmdInfo.command)) {
                        cmdCopy.add(cmdInfo.command);
                    }
                }
            }
            return cmdCopy;
        }
    }

    @NotNull
    @Override
    public Collection<? extends DBECommand<?>> getUndoCommands()
    {
        synchronized (commands) {
            List<DBECommand<?>> result = new ArrayList<>();
            for (int i = commands.size() - 1; i >= 0; i--) {
                CommandInfo cmd = commands.get(i);
                while (cmd.linkedCommand != null) {
                    cmd = cmd.linkedCommand;
                    i--;
                }
                if (!cmd.command.isUndoable()) {
                    break;
                }
                result.add(cmd.command);
            }
            return result;
        }
    }

    @NotNull
    @Override
    public Collection<DBPObject> getEditedObjects()
    {
        final List<CommandQueue> queues = getCommandQueues();
        List<DBPObject> result = new ArrayList<>(queues.size());
        for (CommandQueue queue : queues) {
            // A renamed object may have two queues (LastRenames)
            if (result.stream().noneMatch(object -> object == queue.getObject())) {
                result.add(queue.getObject());
            }
        }
        return result;
    }

    @Override
    public void addCommand(
        @NotNull DBECommand<?> command,
        @Nullable DBECommandReflector reflector)
    {
        addCommand(command, reflector, false);
    }

    @Override
    public void addCommand(@NotNull DBECommand<?> command, @Nullable DBECommandReflector reflector, boolean execute) {
        addCommand(command, reflector, execute, null);
    }

    @Override
    public void addCommand(@NotNull DBECommand<?> command, @Nullable DBECommandReflector reflector, boolean execute, @Nullable DBECommand<?> linkedCommand) {
        synchronized (commands) {

            CommandInfo newCommand = new CommandInfo(command, reflector);
            if (linkedCommand != null) {
                for (CommandInfo cmd : commands) {
                    if (cmd.command == linkedCommand) {
                        newCommand.linkedCommand = cmd;
                        break;
                    }
                }
            }

            commands.add(newCommand);

            clearUndidCommands();
            clearCommandQueues();
        }
        fireCommandChange(command);
        if (execute && reflector != null && !atomic) {
            reflector.redoCommand(command);
        }
        refreshCommandState();
    }

    @Override
    public void removeCommand(@NotNull DBECommand<?> command) {
        synchronized (commands) {
            for (CommandInfo cmd : commands) {
                if (cmd.command == command) {
                    commands.remove(cmd);
                    break;
                }
            }
            clearUndidCommands();
            clearCommandQueues();
        }
        fireCommandChange(command);
    }

    @Override
    public void updateCommand(@NotNull DBECommand<?> command, @Nullable DBECommandReflector commandReflector) {
        synchronized (commands) {
            boolean found = false;
            for (CommandInfo cmd : commands) {
                if (cmd.command == command) {
                    found = true;
                    break;
                }
            }
            if (!found) {
                // Actually it is a new command
                addCommand(command, commandReflector);
            } else {
                clearUndidCommands();
                clearCommandQueues();
            }
        }
        fireCommandChange(command);
    }

    @Override
    public void addCommandListener(@NotNull DBECommandListener listener) {
        synchronized (listeners) {
            listeners.add(listener);
        }
    }

    @Override
    public void removeCommandListener(@NotNull DBECommandListener listener) {
        synchronized (listeners) {
            listeners.remove(listener);
        }
    }

    @NotNull
    @Override
    public Map<Object, Object> getUserParams()
    {
        return userParams;
    }

    private void fireCommandChange(@NotNull DBECommand<?> command) {
        for (DBECommandListener listener : getListeners()) {
            listener.onCommandChange(command);
        }
    }

    @NotNull
    DBECommandListener[] getListeners() {
        synchronized (listeners) {
            return listeners.toArray(new DBECommandListener[0]);
        }
    }

    @Nullable
    @Override
    public DBECommand<?> getUndoCommand() {
        synchronized (commands) {
            if (!commands.isEmpty()) {
                CommandInfo cmd = commands.get(commands.size() - 1);
                while (cmd.linkedCommand != null) {
                    cmd = cmd.linkedCommand;
                }
                if (cmd.command.isUndoable()) {
                    return cmd.command;
                }
            }
            return null;
        }
    }

    @Nullable
    @Override
    public DBECommand<?> getRedoCommand() {
        synchronized (commands) {
            if (!undidCommands.isEmpty()) {
                CommandInfo cmd = undidCommands.getLast();
                while (cmd.linkedCommand != null) {
                    cmd = cmd.linkedCommand;
                }
                return cmd.command;
            }
            return null;
        }
    }

    @Override
    public void undoCommand() {
        if (getUndoCommand() == null) {
            throw new IllegalStateException("Can't undo command");
        }
        List<CommandInfo> processedCommands = new ArrayList<>();
        synchronized (commands) {
            CommandInfo lastCommand = commands.getLast();
            if (!lastCommand.command.isUndoable()) {
                throw new IllegalStateException("Last executed command is not undoable");
            }
            // Undo command batch
            while (lastCommand != null) {
                commands.remove(lastCommand);
                undidCommands.add(lastCommand);
                processedCommands.add(lastCommand);
                lastCommand = lastCommand.linkedCommand;
            }
            clearCommandQueues();
            getCommandQueues();
        }
        refreshCommandState();

        // Undo UI changes (always because undo doesn't make sense in atomic contexts)
        for (CommandInfo cmd : processedCommands) {
            if (cmd.reflector != null && !atomic) {
                cmd.reflector.undoCommand(cmd.command);
            }
        }
    }

    @Override
    public void redoCommand() {
        if (getRedoCommand() == null) {
            throw new IllegalStateException("Can't redo command");
        }
        List<CommandInfo> processedCommands = new ArrayList<>();
        synchronized (commands) {
            // Just redo UI changes and put command on the top of stack
            CommandInfo commandInfo = null;
            // Redo batch
            while (!undidCommands.isEmpty() &&
                (commandInfo == null || undidCommands.getLast().linkedCommand == commandInfo))
            {
                commandInfo = undidCommands.removeLast();
                commands.add(commandInfo);
                processedCommands.add(commandInfo);
            }
            clearCommandQueues();
            getCommandQueues();
        }

        // Redo UI changes (always because redo doesn't make sense in atomic contexts)
        for (CommandInfo cmd : processedCommands) {
            if (cmd.reflector != null) {
                cmd.reflector.redoCommand(cmd.command);
            }
        }

        refreshCommandState();
    }

    private void clearUndidCommands()
    {
        undidCommands.clear();
    }

    private List<CommandQueue> getCommandQueues() {
        if (commandQueues != null) {
            return commandQueues;
        }
        commandQueues = new ArrayList<>();

        CommandInfo aggregator = null;
        // Create queues from commands
        for (CommandInfo commandInfo : commands) {
            if (commandInfo.command instanceof DBECommandAggregator && !commandInfo.command.ignoreNestedCommands()) {
                aggregator = commandInfo;
            }
            DBPObject object = commandInfo.command.getObject();
            CommandQueue queue = null;
            if (!commandQueues.isEmpty()) {
                for (CommandQueue tmpQueue : commandQueues) {
                    if (tmpQueue.getObject() == object) {
                        queue = tmpQueue;
                        break;
                    }
                }
            }
            if (queue == null) {
                DBEObjectManager<?> objectManager = DBWorkbench.getPlatform().getEditorsRegistry().getObjectManager(object.getClass());
                if (objectManager == null) {
                    throw new IllegalStateException("Can't find object manager for '" + object.getClass().getName() + "'");
                }
                queue = new CommandQueue(objectManager, null, object);
                commandQueues.add(queue);
            }
            queue.addCommand(commandInfo);
        }

        // Merge commands
        for (CommandQueue queue : commandQueues) {
            final Map<DBECommand, CommandInfo> mergedByMap = new IdentityHashMap<>();
            final List<CommandInfo> mergedCommands = new ArrayList<>();
            for (int i = 0; i < queue.commands.size(); i++) {
                CommandInfo lastCommand = queue.commands.get(i);
                lastCommand.mergedBy = null;
                CommandInfo firstCommand = null;
                DBECommand<?> result = lastCommand.command;
                if (mergedCommands.isEmpty()) {
                    result = lastCommand.command.merge(null, userParams);
                } else {
                    boolean skipCommand = false;
                    for (int k = mergedCommands.size(); k > 0; k--) {
                        firstCommand = mergedCommands.get(k - 1);
                        result = lastCommand.command.merge(firstCommand.command, userParams);
                        if (result == null) {
                            // Remove first and skip last command
                            mergedCommands.remove(firstCommand);
                            skipCommand = true;
                        } else if (result != lastCommand.command) {
                            break;
                        } else if (result instanceof DBECommandDeleteObject<?>) {
                            // What was changed before the drop needs no statement
                            mergedCommands.remove(firstCommand);
                            firstCommand.mergedBy = lastCommand;
                        }
                    }
                    if (skipCommand) {
                        continue;
                    }
                }

                mergedCommands.add(lastCommand);
                if (result == lastCommand.command) {
                    // No changes
                    //firstCommand.mergedBy = lastCommand;
                } else if (firstCommand != null && result == firstCommand.command) {
                    // Remove last command from queue
                    lastCommand.mergedBy = firstCommand;
                } else {
                    // Some other command
                    // May be it is some earlier command from queue or some new command (e.g. composite)
                    CommandInfo mergedBy = mergedByMap.get(result);
                    if (mergedBy == null) {
                        // Try to find in command stack
                        for (int k = i; k >= 0; k--) {
                            if (queue.commands.get(k).command == result) {
                                mergedBy = queue.commands.get(k);
                                break;
                            }
                        }
                        if (mergedBy == null) {
                            // Create new command info
                            mergedBy = new CommandInfo(result, null);
                        }
                        mergedByMap.put(result, mergedBy);
                    }
                    lastCommand.mergedBy = mergedBy;
                    if (!mergedCommands.contains(mergedBy)) {
                        mergedCommands.add(mergedBy);
                    }
                }
            }
            queue.commands = mergedCommands;
        }

        // Filter commands
        for (CommandQueue queue : commandQueues) {
            if (queue.objectManager instanceof DBECommandFilter) {
                ((DBECommandFilter) queue.objectManager).filterCommands(queue);
            }
        }

        // Aggregate commands
        if (aggregator != null) {
            ((DBECommandAggregator)aggregator.command).resetAggregatedCommands();
            for (CommandQueue queue : commandQueues) {
                for (CommandInfo cmd : queue.commands) {
                    if (cmd.command != aggregator.command && cmd.mergedBy == null && ((DBECommandAggregator)aggregator.command).aggregateCommand(cmd.command)) {
                        cmd.mergedBy = aggregator;
                    }
                }
            }
        }

        // Move rename commands in the head (#7512)
        for (CommandQueue queue : commandQueues) {
            int headIndex = 0;
            for (CommandInfo cmd : new ArrayList<>(queue.commands)) {
                if (cmd.mergedBy == null && cmd.command instanceof DBECommandRename rename && !rename.isRunLast()) {
                    queue.commands.remove(cmd);
                    queue.commands.add(headIndex++, cmd);
                }
            }
        }
        lastRenames = LastRenames.arrange(this, commandQueues);

        return commandQueues;
    }

    @NotNull
    static CommandInfo getMergeTarget(@NotNull CommandInfo info) {
        while (info.mergedBy != null) {
            info = info.mergedBy;
        }
        return info;
    }

    private void clearCommandQueues()
    {
        commandQueues = null;
    }

    protected DBCSession openCommandPersistContext(
        DBRProgressMonitor monitor,
        DBECommand<?> command)
        throws DBException
    {
        return executionContext.openSession(
            monitor,
            DBCExecutionPurpose.META_DDL,
            ModelMessages.model_edit_execute_ + command.getTitle());
    }

    protected void refreshCommandState()
    {
    }

    private static class PersistInfo {
        final DBEPersistAction action;
        boolean executed = false;
        Throwable error;

        public PersistInfo(DBEPersistAction action)
        {
            this.action = action;
        }
    }

    public static class CommandInfo {
        final DBECommand<?> command;
        final DBECommandReflector<?, DBECommand<?>> reflector;
        List<PersistInfo> persistActions;
        CommandInfo mergedBy = null;
        CommandInfo linkedCommand = null;
        boolean executed = false;

        CommandInfo(DBECommand<?> command, DBECommandReflector<?, DBECommand<?>> reflector) {
            this.command = command;
            this.reflector = reflector;
        }

        @Override
        public String toString() {
            return command.toString() + " [executed=" + executed + ";merged by: " + mergedBy + "]";
        }
    }

    static class CommandQueue extends AbstractCollection<DBECommand<DBPObject>> implements DBECommandQueue<DBPObject> {
        private final CommandQueue parent;
        private List<DBECommandQueue> subQueues;
        private final DBPObject object;
        final DBEObjectManager objectManager;
        List<CommandInfo> commands = new ArrayList<>();

        CommandQueue(@NotNull DBEObjectManager objectManager, @Nullable CommandQueue parent, @NotNull DBPObject object) {
            this.parent = parent;
            this.object = object;
            this.objectManager = objectManager;
            if (parent != null) {
                parent.addSubQueue(this);
            }
        }

        void addSubQueue(@NotNull CommandQueue queue) {
            if (subQueues == null) {
                subQueues = new ArrayList<>();
            }
            subQueues.add(queue);
        }

        void addCommand(@NotNull CommandInfo info)
        {
            commands.add(info);
        }

        @NotNull
        @Override
        public DBPObject getObject()
        {
            return object;
        }

        @Override
        public DBECommandQueue getParentQueue()
        {
            return parent;
        }

        @Nullable
        @Override
        public Collection<DBECommandQueue> getSubQueues()
        {
            return subQueues;
        }

        @Override
        public boolean add(@NotNull DBECommand dbeCommand)
        {
            return commands.add(new CommandInfo(dbeCommand, null));
        }

        @NotNull
        @Override
        public Iterator<DBECommand<DBPObject>> iterator() {
            return new Iterator<>() {
                private int index = -1;

                @Override
                public boolean hasNext() {
                    return index < commands.size() - 1;
                }

                @Override
                public DBECommand<DBPObject> next() {
                    index++;
                    return (DBECommand<DBPObject>) commands.get(index).command;
                }

                @Override
                public void remove() {
                    commands.remove(index);
                }
            };
        }

        @Override
        public int size()
        {
            return commands.size();
        }
    }

}