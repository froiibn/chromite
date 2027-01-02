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
package com.seizia.chromite.model.runtime;

import org.eclipse.core.runtime.IProgressMonitor;
import org.eclipse.core.runtime.IStatus;
import org.eclipse.core.runtime.MultiStatus;
import org.eclipse.core.runtime.Status;
import org.eclipse.core.runtime.jobs.Job;
import org.jkiss.code.NotNull;
import org.jkiss.code.Nullable;
import org.jkiss.dbeaver.DBException;
import com.seizia.chromite.Log;
import com.seizia.chromite.LoggedError;
import com.seizia.chromite.utils.GeneralUtils;
import com.seizia.chromite.utils.RuntimeUtils;
import org.jkiss.utils.CommonUtils;

import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.Consumer;

/**
 * Abstract job
 *
 * 변경 이력:
 * - 2026-11-08 취소가 듣지 않으면 {@code execute.cancel.checkTimeout} 뒤 바깥 블록(세션)까지 취소하던 것을 지움. 세션 단위 취소는
 *   연결과 열린 트랜잭션을 묻지 않고 잃을 수 있어 트랜잭션 안전 규칙에 어긋나고, 설정 파일이나 설정 가져오기로 다시 켜지지 않게 키를 읽지
 *   않는다 (docs/chromite/swing-options.md "Errors and Timeouts")
 * - 2026-11-25 {@link #cancelUnneeded}: 결과가 더는 필요 없어 앱이 직접 취소한 작업을 표시한다. 문장 취소는 {@link #cancel()}과 같고, 모델은
 *   취소된 모니터만 보므로 Query Manager({@code QMMConnectionInfo})가 지금 스레드의 작업({@link #isCurrentJobCanceledAsUnneeded})에서 누가 취소를
 *   요청했는지 읽어, 그 실행을 사용자의 취소 오류가 아니라 취소로 기록한다 (docs/chromite/swing-query-manager.md "앱이 취소한 읽기")
 * - 2026-12-27 보내지 못한 취소를 작업을 맡긴 화면에 알리고({@link #setCancelErrorHandler}) 다시 취소할 수 있게 함({@link #cancelByUser}).
 *   전에는 디버그 로그뿐이고 두 번째 {@link #cancel()}은 아무 일도 하지 않아, 문장이 계속 도는데 화면은 취소하는 중이었다. 앱이 스스로
 *   보내는 취소는 처리기를 달지 않으므로 전처럼 조용하다 (작업 787, docs/chromite/cancel-busy-connection.md "보내지 못한 취소")
 * - 2026-12-29 실패한 결과에 드라이버가 오류에 넣은 문장이 없음. 작업 관리자가 그 결과를 플랫폼 로그에 쓴다
 *   (작업 1317, docs/chromite/support-tools.md "오류에 실린 문장")
 * - 2027-01-02 {@link #setScheduleListener}: 누가 작업을 일정에 올리는지 그 스레드에서 알림. Eclipse의 {@code scheduled} 알림은 작업을 돌릴 스레드가
 *   대신 보낼 수 있어, 예약 실행이 올린 작업이 드물게 표시되지 않고 대화상자를 띄웠다 (작업 1416, docs/chromite/task-scheduling.md "무인 실행")
 */
public abstract class AbstractJob extends Job {
    private static final Log log = Log.getLog(AbstractJob.class);

    private DBRProgressMonitor progressMonitor;
    private volatile boolean finished = false;
    private volatile boolean blockCanceled = false;
    private volatile long cancelTimestamp = -1;
    private volatile boolean canceledAsUnneeded;
    private AbstractJob attachedJob = null;
    private boolean skipErrorOnCanceling;
    private volatile boolean runDirectly = false;
    @Nullable
    private volatile Consumer<Throwable> cancelErrorHandler;
    // The last cancel could not be sent, and what it was to stop goes on
    private volatile boolean cancelFailed;
    // Jobs that do a part of this one's work (joinCurrentJob)
    private final Set<AbstractJob> parts = ConcurrentHashMap.newKeySet();

    // Attached job may be used to "overwrite" current job.
    // It happens if some other AbstractJob runs in sync mode
    protected final static ThreadLocal<AbstractJob> CURRENT_JOB = new ThreadLocal<>();

    @Nullable
    private static volatile Consumer<Job> scheduleListener;

    protected AbstractJob(@NotNull String name)
    {
        super(name);
    }

    public boolean isFinished() {
        return finished;
    }

    private boolean isSkipErrorOnCanceling() {
        return skipErrorOnCanceling;
    }

    protected void setSkipErrorOnCanceling(boolean skipErrorOnCanceling) {
        this.skipErrorOnCanceling = skipErrorOnCanceling;
    }

    public void setAttachedJob(@Nullable AbstractJob attachedJob) {
        this.attachedJob = attachedJob;
    }

    public final IStatus runDirectly(@NotNull DBRProgressMonitor monitor) {
        progressMonitor = monitor;
        blockCanceled = false;
        runDirectly = true;
        try {
            finished = false;
            IStatus result;
            try {
                result = this.run(progressMonitor);
            } catch (Throwable e) {
                result = GeneralUtils.makeExceptionStatus(e);
            }
            return result;
        } finally {
            finished = true;
        }
    }

    @Override
    @NotNull
    protected final IStatus run(@NotNull IProgressMonitor monitor) {
        progressMonitor = RuntimeUtils.makeMonitor(monitor);
        blockCanceled = false;
        CURRENT_JOB.set(this);
        final Thread currentThread = Thread.currentThread();
        final String oldThreadName = currentThread.getName();
        try {
            finished = false;
            RuntimeUtils.setThreadName(getName());

            IStatus result = this.run(progressMonitor);
            if (!logErrorStatus(result)) {
                if (!result.isOK() && result != Status.CANCEL_STATUS) {
                    log.error("Error running job '" + getName() + "' execution: " + result.getMessage());
                }
            }
            // The job manager writes a failed result to the platform log itself. A result that it does not write (a data
            // transfer's, whose errors the wizard shows) keeps the error as it is
            return result.matches(IStatus.ERROR | IStatus.WARNING) ? LoggedError.of(result) : result;
        } catch (Throwable e) {
            log.error(e);
            return LoggedError.of(GeneralUtils.makeExceptionStatus(e));
        } finally {
            CURRENT_JOB.remove();
            finished = true;
            currentThread.setName(oldThreadName);
        }
    }

    public final void schedule(@NotNull Duration delay) {
        schedule(delay.toMillis());
    }

    /**
     * Sets who is told in the thread that schedules a job, before any other thread can run it. Eclipse's own
     * {@code scheduled} event can come in the thread that runs the job. The listener is told of every attempt, also of one
     * that starts nothing because the job waits or runs already, and once more when a job that was scheduled again during its
     * run has ended. That last call holds the lock of the job manager: the listener must not wait for anything.
     */
    public static void setScheduleListener(@Nullable Consumer<Job> listener) {
        scheduleListener = listener;
    }

    /**
     * Only the place where Eclipse asks in the scheduling thread. Final, so that what the listener is told of is scheduled.
     */
    @Override
    public final boolean shouldSchedule() {
        Consumer<Job> listener = scheduleListener;
        if (listener != null) {
            listener.accept(this);
        }
        return super.shouldSchedule();
    }

    private boolean logErrorStatus(@NotNull IStatus status) {
        if (status.getException() != null) {
            log.error("Error during job '" + getName() + "' execution", status.getException());
            return true;
        } else if (status instanceof MultiStatus) {
            for (IStatus cStatus : status.getChildren()) {
                if (logErrorStatus(cStatus)) {
                    return true;
                }
            }
        }
        return false;
    }

    @NotNull
    protected abstract IStatus run(@NotNull DBRProgressMonitor monitor);

    public boolean isCanceled() {
        return cancelTimestamp > 0;
    }

    /**
     * Cancels the job because the application no longer needs its result (a view that shows another object now), not
     * because the user asked. Its running statement is canceled as by {@link #cancel()}; the Query Manager records the
     * statement as canceled by the application instead of as the user's cancel error. A job the user already canceled
     * stays the user's.
     */
    public final boolean cancelUnneeded() {
        if (!isCanceled()) {
            canceledAsUnneeded = true;
        }
        return cancel();
    }

    /**
     * Whether the job running on the current thread was canceled with {@link #cancelUnneeded}. The model sees only a
     * canceled progress monitor; the statements of a job run on its thread, so this tells who asked for the cancel.
     */
    public static boolean isCurrentJobCanceledAsUnneeded() {
        AbstractJob job = CURRENT_JOB.get();
        return job != null && job.canceledAsUnneeded;
    }

    /**
     * Cancels the job because the user asked. Unlike {@link #cancel()}, which does nothing for a job that is already
     * canceled, it sends the cancel again after one that failed ({@link #setCancelErrorHandler}).
     */
    public final void cancelByUser() {
        if (!isCanceled()) {
            cancel();
            return;
        }
        if (cancelFailed) {
            canceling();
        }
        parts.forEach(part -> {
            if (part.cancelFailed) {
                part.canceling();
            }
        });
    }

    /**
     * Sets who tells the user that a cancel of this job could not be sent, so that its statement runs on. Called in a job
     * thread with the driver's error, once per cancel; not when the statement ended by itself meanwhile.
     */
    public final void setCancelErrorHandler(@Nullable Consumer<Throwable> cancelErrorHandler) {
        this.cancelErrorHandler = cancelErrorHandler;
    }

    /**
     * Makes this job a part of the job that runs on the current thread and waits for it: a failed cancel of this one is
     * told to that job's {@link #setCancelErrorHandler}, and its {@link #cancelByUser} sends it again. Before scheduling.
     */
    public final void joinCurrentJob() {
        AbstractJob owner = CURRENT_JOB.get();
        if (owner != null) {
            owner.parts.add(this);
            cancelErrorHandler = owner::tellCancelError;
        }
    }

    /**
     * Whether the last cancel could not be sent: an error of the running statement is then its own, not the cancel's.
     */
    protected final boolean isCancelFailed() {
        return cancelFailed;
    }

    public long getCancelTimestamp() {
        return cancelTimestamp;
    }

    @Override
    protected void canceling() {
        if (cancelTimestamp == -1) {
            cancelTimestamp = System.currentTimeMillis();
        }
        if (attachedJob != null) {
            attachedJob.canceling();
            return;
        }
        // Run canceling job
        if (!blockCanceled) {
            runBlockCanceler();
        }
    }

    public boolean isForceCancel() {
        return true;
    }

    @Nullable
    protected DBRProgressMonitor getCancellationMonitor() {
        return progressMonitor;
    }

    private void runBlockCanceler() {
        DBRProgressMonitor cancellationMonitor = getCancellationMonitor();
        if (cancellationMonitor == null) {
            return;
        }
        final List<DBRBlockingObject> activeBlocks = new ArrayList<>(
            CommonUtils.safeList(cancellationMonitor.getActiveBlocks()));
        if (activeBlocks.isEmpty()) {
            // Nothing to cancel
            return;
        }

        if (!isForceCancel() && activeBlocks.size() < 2) {
            return;
        }

        final DBRBlockingObject lastBlock = activeBlocks.removeLast();

        // Only the innermost block (the statement) is canceled. Upstream could escalate to the outer blocks (the session)
        // after execute.cancel.checkTimeout; Chromite removed that because a session-level cancel can drop the connection
        // and its open transaction without asking.
        cancelFailed = false;
        blockCanceled = true;
        try {
            new JobCanceler(lastBlock, cancellationMonitor).schedule();
        } catch (Exception e) {
            // If this happens during shutdown and job manager is not active
            log.debug(e);
        }
    }

    private void cancelFailed(@NotNull DBRProgressMonitor cancellationMonitor, @NotNull DBRBlockingObject block, @NotNull Throwable error) {
        log.debug("Block cancel error", error); //$NON-NLS-1$
        blockCanceled = false;
        if (finished || !CommonUtils.safeList(cancellationMonitor.getActiveBlocks()).contains(block)) {
            // It ended by itself meanwhile
            return;
        }
        cancelFailed = true;
        tellCancelError(error);
    }

    private void tellCancelError(@NotNull Throwable error) {
        Consumer<Throwable> handler = cancelErrorHandler;
        if (handler != null) {
            handler.accept(error);
        }
    }

    private class JobCanceler extends Job {
        private final DBRBlockingObject block;
        private final DBRProgressMonitor cancellationMonitor;

        public JobCanceler(DBRBlockingObject block, DBRProgressMonitor cancellationMonitor) {
            super("Operation cancel"); //$NON-N LS-1$
            this.block = block;
            this.cancellationMonitor = cancellationMonitor;
            setSystem(true);
            setUser(false);
        }

        @Override
        @NotNull
        protected IStatus run(@NotNull IProgressMonitor monitor) {
            if (!finished) {
                try {
                    BlockCanceler.cancelBlock(cancellationMonitor, block, e -> cancelFailed(cancellationMonitor, block, e));
                } catch (DBException e) {
                    cancelFailed(cancellationMonitor, block, e);
                    if (!isSkipErrorOnCanceling()) {
                        return GeneralUtils.makeExceptionStatus(e);
                    }
                } catch (Throwable e) {
                    cancelFailed(cancellationMonitor, block, e);
                    return Status.CANCEL_STATUS;
                }
            }
            return Status.OK_STATUS;
        }
    }

    public boolean isRunDirectly() {
        return runDirectly;
    }
}
