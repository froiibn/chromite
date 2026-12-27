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
package com.seizia.chromite.registry.task;

import org.eclipse.core.runtime.IStatus;
import org.eclipse.core.runtime.Status;
import org.jkiss.code.NotNull;
import org.jkiss.code.Nullable;
import org.jkiss.dbeaver.DBException;
import com.seizia.chromite.Log;
import com.seizia.chromite.model.exec.DBExecUtils;
import com.seizia.chromite.model.qm.QMTaskExecution;
import com.seizia.chromite.model.runtime.AbstractJob;
import com.seizia.chromite.model.runtime.DBRProgressMonitor;
import com.seizia.chromite.model.runtime.DBRRunnableContext;
import com.seizia.chromite.model.runtime.DBRRunnableWithProgress;
import com.seizia.chromite.model.task.*;
import com.seizia.chromite.utils.GeneralUtils;
import org.jkiss.utils.CommonUtils;
import org.jkiss.utils.StandardConstants;

import java.io.PrintStream;
import java.io.PrintWriter;
import java.io.StringWriter;
import java.lang.reflect.InvocationTargetException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.time.Instant;
import java.util.Date;
import java.util.Locale;
import java.util.Objects;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * TaskRunJob
 *
 * 변경 이력(Chromite):
 * - 2026-11-12 실행 기록의 "시작한 것"을 실행 알림이 정할 수 있게({@link DBTTaskExecutionListener#getStartedBy}, 예약 실행), 처리기 전에
 *   알림의 사전 확인({@link DBTTaskExecutionListener#checkBeforeRun})을 부름. 알림이 이미 확인을 받았다고 하면
 *   ({@link DBTTaskExecutionListener#isTaskConfirmed}, 일정을 켤 때 받은 확인) 작업 확인을 다시 묻지 않음(앱 변경 #104,
 *   docs/chromite/task-scheduling.md "무인 실행")
 * - 2026-12-02 데이터베이스를 바꾸는 형식({@code requiresMutability})의 작업은 처리기가 알려 주는 연결이 읽기 전용이면 확인을 묻기 전에
 *   거절({@link ReadOnlyConnectionGuard#checkTask}, 앱 변경 226, docs/chromite/swing-sql-exec-safety.md "읽기 전용 연결의 작업 거절")
 * - 2026-12-26 그 검사를 확인 질문 뒤에도 함: 질문이 열려 있는 동안 쓰기 허용 시간이 끝났으면 실행하지 않음 (작업 722,
 *   docs/chromite/production-protection.md "쓰기 허용 시간")
 * - 2026-12-27 취소를 누른 실행은 그 취소로 끝났을 때만 "Canceled"({@link #isEndedByCancel}). 전에는 답이 오지 않은 커밋, 끊긴 연결, 다 끝난 뒤의
 *   취소도 "Canceled"라 무엇이 잘못되었는지 기록에 없었다. 취소로 멈춘 처리기는 오류로 끝나야 한다 (작업 852,
 *   docs/chromite/swing-database-tasks.md "실행을 취소했을 때의 결과")
 */
public class TaskRunJob extends AbstractJob implements DBRRunnableContext {

    private static final Log log = Log.getLog(TaskRunJob.class);

    private static final long PROCESS_ID = ProcessHandle.current().pid();

    private final TaskImpl task;
    private final Locale locale;
    private final DBTTaskExecutionListener executionListener;
    // Kept in the run record: the product for a run by the user, or what the listener names (the scheduler)
    private final String startedBy;
    private Log taskLog = log;
    private volatile DBRProgressMonitor activeMonitor;
    private volatile boolean cancellationRequested;
    private DBTTaskRunStatus taskRunStatus = new DBTTaskRunStatus();

    private Instant taskStartTime = Instant.now();
    private Duration elapsedTime = Duration.ZERO;
    private Throwable taskError;
    private QMTaskExecution executionHistory;
    private volatile String runId;

    private final AtomicBoolean canceledByTimeOut = new AtomicBoolean();

    public TaskRunJob(TaskImpl task, Locale locale, DBTTaskExecutionListener executionListener) {
        super("Task [" + task.getType().getName() + "] runner - " + task.getName());
        setUser(true);
        setSystem(false);
        this.task = task;
        this.locale = locale;
        this.executionListener = new LoggingExecutionListener(executionListener);
        this.startedBy = CommonUtils.toString(executionListener.getStartedBy(), GeneralUtils.getProductTitle());

    }

    @Override
    public void run(boolean fork, boolean cancelable, @NotNull DBRRunnableWithProgress runnable)
        throws InvocationTargetException, InterruptedException {
        if (executionHistory == null) {
            runnable.run(activeMonitor);
        } else {
            executionHistory.run((f, c, operation) -> operation.run(activeMonitor), fork, cancelable, runnable);
        }
    }

    @NotNull
    @Override
    protected IStatus run(@NotNull DBRProgressMonitor monitor) {
        activeMonitor = new TaskLoggingProgressMonitor(monitor, task);
        // A direct execution can be canceled after registration but before its monitor is available.
        if (cancellationRequested) {
            monitor.getNestedMonitor().setCanceled(true);
            return Status.CANCEL_STATUS;
        }
        Date startTime = new Date();
        taskStartTime = startTime.toInstant();
        runId = UUID.randomUUID().toString();
        TaskRunImpl taskRun = new TaskRunImpl(
            runId,
            startTime,
            System.getProperty(StandardConstants.ENV_USER_NAME),
            startedBy,
            null, null);
        executionHistory = new QMTaskExecution(task, taskRun);
        try {
            task.getTaskStatsFolder(true);
            Path logFile = Objects.requireNonNull(task.getRunLog(taskRun)); // must exist on local machine
            task.addNewRun(taskRun);
            try (PrintStream logStream = new PrintStream(Files.newOutputStream(logFile), true, StandardCharsets.UTF_8)) {
                taskLog = Log.getLog(TaskRunJob.class);
                PrintStream oldLogWriter = Log.getLogWriter();
                Log.setLogWriter(logStream);
                try {
                    taskLog.info(getExecutionDescription() + " started (mode=" + (isRunDirectly() ? "direct" : "background") + ")");
                    monitor.beginTask("Run task '" + task.getName() + " (" + task.getType().getName() + ")", 1);
                    try {
                        taskRunStatus = executeTask(activeMonitor, logStream);
                        taskRun.setExtraMessage(taskRunStatus.getResultMessage());
                        executionHistory.recordResultMessage(taskRunStatus.getResultMessage());
                    } catch (Throwable e) {
                        taskError = e;
                        executionHistory.recordError(e);
                        taskLog.error(getExecutionDescription() + " execution failed", e);
                    } finally {
                        monitor.done();
                        elapsedTime = getElapsedTime();
                        taskRun.setRunDuration(elapsedTime.toMillis());
                        if (isEndedByCancel()) {
                            taskRun.setErrorMessage("Canceled");
                            taskLog.info(getExecutionDescription() + " canceled after " + elapsedTime.toMillis() + " ms"
                                + (canceledByTimeOut.get() ? " (timeout)" : ""));
                        } else if (taskError != null) {
                            String errorMessage = taskError.getMessage();
                            if (CommonUtils.isEmpty(errorMessage)) {
                                errorMessage = taskError.getClass().getName();
                            }
                            taskRun.setErrorMessage(errorMessage);
                            StringWriter buf = new StringWriter();
                            taskError.printStackTrace(new PrintWriter(buf, true));
                            taskRun.setErrorStackTrace(buf.toString());
                            taskLog.info(getExecutionDescription() + " finished with errors in " + elapsedTime.toMillis() + " ms");
                        } else {
                            taskLog.info(getExecutionDescription() + " finished successfully in " + elapsedTime.toMillis() + " ms");
                        }
                        taskLog.flush();
                    }
                } finally {
                    Log.setLogWriter(oldLogWriter);
                }
            }
        } catch (Exception e) {
            taskError = e;
            executionHistory.recordError(e);
            taskRun.setErrorMessage(e.getMessage() != null ? e.getMessage() : e.getClass().getName());
            log.error("Error preparing run log for " + getExecutionDescription(), e);
        } finally {
            executionHistory.recordCancellation(monitor.isCanceled() || activeMonitor.isCanceled());
            executionHistory.close();
            executionHistory = null;
            taskRun.setRunDuration(getElapsedTime().toMillis());
            task.updateRun(taskRun);
        }
        return Status.OK_STATUS;
    }

    private DBTTaskRunStatus executeTask(
        @NotNull DBRProgressMonitor monitor,
        @NotNull PrintStream logWriter
    ) throws DBException, InterruptedException {
        activeMonitor = monitor;
        DBTTaskHandler taskHandler = task.getType().createHandler();
        // Before the scheduler's checks and the confirmation: a refused run is not asked about
        ReadOnlyConnectionGuard.checkTask(task, taskHandler);
        executionListener.checkBeforeRun(task);
        if (executionListener.isTaskConfirmed(task)) {
            taskLog.info("The task's confirmation was given when its schedule was turned on");
        } else {
            DBTaskUtils.confirmTaskOrThrow(task, taskLog, logWriter);
            // The write hours may have ended while the question was open
            ReadOnlyConnectionGuard.checkTask(task, taskHandler);
        }
        DBTTaskRunStatus taskStatus = taskHandler.executeTask(this, task, locale, taskLog, logWriter, executionListener);
        if (isEndedByCancel()) {
            if (canceledByTimeOut.get()) {
                taskStatus.setResultMessage("by timeout reached");
            }
            if (taskStatus.getResultMessage() == null) {
                taskStatus.setResultMessage("by user");
            }
        }
        return taskStatus;
    }

    /**
     * Whether the run ended because it was canceled. A run without an error did all of its work before the cancel came, and
     * any other error (a lost connection, a commit without an answer) is what the run has to report.
     */
    private boolean isEndedByCancel() {
        return taskError != null && DBExecUtils.isCanceledByUser(activeMonitor, null, taskError);
    }

    @NotNull
    public DBTTaskRunStatus getTaskRunStatus() {
        return taskRunStatus;
    }

    @Nullable
    public Throwable getTaskError() {
        return taskError;
    }

    private class LoggingExecutionListener implements DBTTaskExecutionListener {

        DBTTaskExecutionListener parent;

        public LoggingExecutionListener(DBTTaskExecutionListener src) {
            this.parent = src;
        }

        @Override
        public void taskStarted(@Nullable DBTTask task) {
            parent.taskStarted(task);
        }

        @Override
        public void taskFinished(@Nullable DBTTask task, @Nullable Object result, @Nullable Throwable error, @Nullable Object settings) {
            if (executionHistory != null) {
                executionHistory.recordError(error);
            }
            parent.taskFinished(task, result, error, settings);
            elapsedTime = getElapsedTime();
            taskError = error;
        }

        @Override
        public void subTaskFinished(@Nullable DBTTask task, @Nullable Throwable error, @Nullable Object settings) {
            parent.subTaskFinished(task, error, settings);
        }

        @Override
        public void checkBeforeRun(@NotNull DBTTask task) throws DBException {
            parent.checkBeforeRun(task);
        }

        @Override
        public boolean isTaskConfirmed(@NotNull DBTTask task) {
            return parent.isTaskConfirmed(task);
        }
    }

    public void cancelByTimeout() {
        if (canceledByTimeOut.compareAndSet(false, true)) {
            taskLog.info("Timeout cancellation requested for " + getExecutionDescription()
                + " [elapsedMs=" + getElapsedTime().toMillis() + ", limitMs=" + task.getMaxExecutionTime().toMillis() + "]");
        }
        cancelExecution();
    }

    /** Cancels both scheduled jobs and executions invoked outside the Eclipse job manager. */
    public void cancelExecution() {
        cancellationRequested = true;
        cancel();
        DBRProgressMonitor monitor = activeMonitor;
        if (monitor != null) {
            monitor.getNestedMonitor().setCanceled(true);
            if (isRunDirectly()) {
                canceling();
            }
        }
    }

    @NotNull
    String getExecutionDescription() {
        return "Task '" + task.getName() + "' [project=" + task.getProject().getId()
            + ", task=" + task.getId() + ", type=" + task.getType().getId()
            + ", run=" + (runId == null ? "pending" : runId) + ", pid=" + PROCESS_ID + "]";
    }

    @NotNull
    public Duration getElapsedTime() {
        return Duration.between(taskStartTime, Instant.now());
    }

    @NotNull
    public TaskImpl getTask() {
        return task;
    }
}
