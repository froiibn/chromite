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
package com.seizia.chromite.ui.swing;

import com.seizia.chromite.Log;
import com.seizia.chromite.model.DBPDataSourceContainer;
import com.seizia.chromite.model.connection.DBPConnectionConfiguration;
import com.seizia.chromite.model.runtime.AbstractJob;
import com.seizia.chromite.model.runtime.DBRQuestionRefusedException;
import com.seizia.chromite.ui.swing.internal.ConnectionMessages;
import com.seizia.chromite.ui.swing.internal.DatabaseTasksMessages;
import org.eclipse.core.runtime.jobs.IJobChangeEvent;
import org.eclipse.core.runtime.jobs.Job;
import org.eclipse.core.runtime.jobs.JobChangeAdapter;
import org.eclipse.osgi.util.NLS;
import org.jkiss.code.NotNull;
import org.jkiss.code.Nullable;
import org.jkiss.dbeaver.DBException;
import org.jkiss.utils.CommonUtils;

import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArrayList;

/**
 * Runs that ask nothing (scheduled saved tasks, a test of many connections): no question is shown and none is answered by itself.
 *
 * 설계:
 * <ul>
 *     <li>예약 실행의 Job을 {@link #begin}으로 표시한다. 표시된 Job이 일정에 올리는 Job도 표시된다. 데이터 전송은 파이프를 다른
 *     Job({@code DataTransferJob})에서 돌리므로 스레드만 보아서는 모자란다.</li>
 *     <li>누가 올렸는지는 올리는 스레드에서 적어 두고({@link #noteAttempt}) Job이 돌기 전에 오는 {@code scheduled} 알림에서 표시로 바꾼다. 그 알림만
 *     보지 않는 것은, 알림이 올리는 스레드가 아니라 Job을 돌릴 스레드에서 올 수 있고 그 스레드는 누가 올렸는지 모르기 때문이다. 사용자도 같은
 *     Job을 올렸으면 표시하지 않는다: 사용자의 질문을 거절하지 않는다.</li>
 *     <li>{@link AbstractJob}이 아닌 Job은 올리는 스레드에서 알 길이 없어 알림이 온 스레드로 판단하고, 드물게 놓친다. 물을 수 있는 Job은
 *     {@link AbstractJob}이어야 한다.</li>
 *     <li>모델이 화면에 묻는 입구(플랫폼 UI의 확인·선택·입력, 셸 명령 승인, 드라이버 내려받기, 초기화 SQL 승인, 확인이 필요한 쿼리)는 표시된 Job에서
 *     불리면 묻지 않고 {@link #refuseQuestion}이 {@link DBRQuestionRefusedException}을 던진다: 실행은 "손으로 실행해 정해야 함"과 그 질문으로 실패한다.
 *     취소 같은 답을 대신 돌려주지 않는 것은, 취소를 받은 코드가 그 뒤에 무엇을 할지(건너뛰고 계속, 열어 두기) 질문마다 달라 "대신 답함"이
 *     되기 때문이다.</li>
 *     <li>모달 메시지 상자(오류, 알림)와 화면을 바꾸는 요청(개체 탐색기에서 보이기, 파일 탐색기 열기)은 {@link #skip}이 로그에만 남긴다.</li>
 *     <li>작업 자신의 명령(네이티브 도구의 명령줄, 데이터 전송 끝의 프로그램 실행)은 묻지 않고 승인된 것으로 본다({@link #acceptTaskCommand}):
 *     사용자가 그 작업의 일정을 켠 것이 변수가 무엇으로 풀리든 그 명령을 무인으로 실행하는 데 대한 동의다(사용자 결정 2026-11-12, "규칙은 레거시처럼").
 *     연결 이벤트 명령처럼 작업 밖의 명령은 그대로 거절한다.</li>
 *     <li>거절한 질문, 승인으로 본 명령, 건너뛴 화면은 실행마다 모아 두었다가({@link Run#getNotes}) 작업 로그에 덧붙인다({@link TaskScheduler}).</li>
 * </ul>
 *
 * 변경 이력:
 * - 2026-11-12 최초 작성(앱 변경 #104, docs/chromite/task-scheduling.md "무인 실행")
 * - 2026-12-26 거절 예외를 모델의 {@link DBRQuestionRefusedException}으로 옮김: 예약 실행의 연결이 물을 수 없어 끝나면, 그 연결을 기다리던
 *   사용자의 연결은 스스로 연결하며 묻는다(결함 726, docs/chromite/connection-lifecycle.md "함께 온 연결 요청")
 * - 2026-12-27 거절한 질문, 승인으로 본 명령, 건너뛴 화면의 글을 {@link DatabaseTasksMessages}로 옮김: 한국어 화면에 영어로 나왔다
 *   (작업 895, docs/chromite/task-scheduling.md "무인 실행")
 * - 2026-12-29 여러 연결의 테스트({@link ConnectionTestRun})도 묻지 않는 실행으로 표시함. 승인된 것으로 보는 명령은 없다 (작업 1164)
 * - 2026-12-29 {@link #isPasswordMissing}: 저장된 작업과 라이브러리 쿼리의 예약 실행이 같은 확인을 씀. 저장할 비밀번호가 없는 인증 방식(Windows, OS,
 *   pgpass)은 비밀번호가 없는 것이 아니다 (작업 1252, docs/chromite/task-scheduling.md "무인 실행")
 * - 2027-01-02 표시된 Job이 올린 Job을 올리는 스레드에서 적음({@link #noteAttempt}). 전에는 2천 개에 하나쯤 표시되지 않았고, 그 Job이 물으면
 *   예약 실행이 대화상자를 띄우고 끝나지 않았다 (작업 1416, docs/chromite/task-scheduling.md "무인 실행")
 */
final class UnattendedRuns {

    private static final Log log = Log.getLog(UnattendedRuns.class);

    /**
     * One unattended run: its name and what it could not ask or show.
     */
    static final class Run {
        private final String name;
        // Approval scope of the task's own command line (UIServiceShellCommands.getTaskScope)
        @Nullable
        private final String taskScope;
        // False: a test of connections, which has no command of its own
        private final boolean task;
        // What a refused question says, with {0} for the question
        private final String refusal;
        private final List<String> notes = new CopyOnWriteArrayList<>();
        // The job that began the run, and whether it has ended
        @Nullable
        private volatile Job job;
        private volatile boolean ended;

        Run(@NotNull String name, @Nullable String taskScope) {
            this(name, taskScope, true, DatabaseTasksMessages.tasks_schedule_question_refused);
        }

        private Run(@NotNull String name, @Nullable String taskScope, boolean task, @NotNull String refusal) {
            this.name = name;
            this.taskScope = taskScope;
            this.task = task;
            this.refusal = refusal;
        }

        /**
         * The connect of one server in a test of many ({@link ConnectionTestRun}).
         */
        @NotNull
        static Run forConnectionTest(@NotNull String name) {
            return new Run(name, null, false, ConnectionMessages.test_servers_question);
        }

        @NotNull
        List<String> getNotes() {
            return notes;
        }
    }

    /**
     * Who schedules a job.
     *
     * @param run null: no unattended run, or not only one
     * @param past the job ran or was canceled since: a new attempt takes the note's place. It is not deleted, because its
     *     thread can still be on its way to the job manager
     */
    private record Attempt(@Nullable Run run, boolean past) {
    }

    private static final Map<Job, Run> RUNS = new ConcurrentHashMap<>();
    private static final Map<Job, Attempt> ATTEMPTS = new ConcurrentHashMap<>();
    private static volatile boolean installed;

    private UnattendedRuns() {
    }

    /**
     * Marks a job, before it is scheduled, as an unattended run; the jobs it schedules belong to the run too.
     */
    static void begin(@NotNull Job job, @NotNull Run run) {
        install();
        run.job = job;
        RUNS.put(job, run);
    }

    private static synchronized void install() {
        if (installed) {
            return;
        }
        Job.getJobManager().addJobChangeListener(new JobChangeAdapter() {
            @Override
            public void scheduled(IJobChangeEvent event) {
                Job job = event.getJob();
                Run run;
                if (job instanceof AbstractJob) {
                    Attempt attempt = ATTEMPTS.remove(job);
                    run = attempt == null ? null : attempt.run();
                } else {
                    run = current();
                }
                if (run != null) {
                    RUNS.putIfAbsent(job, run);
                }
            }

            @Override
            public void aboutToRun(IJobChangeEvent event) {
                // Attempts made while the job waited started nothing
                endAttempts(event.getJob());
            }

            @Override
            public void done(IJobChangeEvent event) {
                Job job = event.getJob();
                endAttempts(job);
                Run run = RUNS.remove(job);
                if (run != null && run.job == job) {
                    run.ended = true;
                }
                if (RUNS.isEmpty()) {
                    // The job itself can be scheduled again already: its event follows this one
                    ATTEMPTS.entrySet().removeIf(entry -> entry.getValue().past() && entry.getKey() != job);
                }
            }
        });
        AbstractJob.setScheduleListener(UnattendedRuns::noteAttempt);
        installed = true;
    }

    /**
     * Notes who schedules the job, in the thread that does.
     */
    private static void noteAttempt(@NotNull Job job) {
        if (RUNS.isEmpty() && ATTEMPTS.isEmpty()) {
            return;
        }
        Job scheduler = Job.getJobManager().currentJob();
        if (scheduler == job && job.getState() == Job.NONE) {
            // The end of a job that was scheduled again during its run: who did that is noted
            return;
        }
        Run run = scheduler == null ? null : RUNS.get(scheduler);
        // A job that schedules itself forever must not stay in a run that is over
        Run scheduling = run != null && scheduler == job && run.ended ? null : run;
        ATTEMPTS.compute(job, (key, attempt) -> new Attempt(
            attempt == null || attempt.past() || attempt.run() == scheduling ? scheduling : null,
            false));
    }

    private static void endAttempts(@NotNull Job job) {
        ATTEMPTS.computeIfPresent(job, (key, attempt) -> new Attempt(attempt.run(), true));
    }

    /**
     * The unattended run of the calling thread's job, or null.
     */
    @Nullable
    static Run current() {
        if (RUNS.isEmpty()) {
            return null;
        }
        Job job = Job.getJobManager().currentJob();
        return job == null ? null : RUNS.get(job);
    }

    /**
     * Whether an unattended run would have to ask for the password of the connection. Asked before the run, so that nothing
     * goes to the server. The conditions are those under which the connect asks ({@code DataSourceDescriptor}): an
     * authentication without a password to save (Windows, operating system, password file) asks nothing, whatever user name is
     * left in the settings.
     */
    static boolean isPasswordMissing(@NotNull DBPDataSourceContainer container) {
        DBPConnectionConfiguration configuration = container.getConnectionConfiguration();
        if (container.isConnected() || CommonUtils.isEmpty(configuration.getUserName())
            || container.getDriver().isAnonymousAccess() || !configuration.getAuthModel().isCredentialsPromptRequired()) {
            return false;
        }
        try {
            return !container.isCredentialsSaved();
        } catch (DBException e) {
            log.debug("Can't read whether the credentials are saved", e);
            // Unknown: a scheduled run must not end up asking for them
            return true;
        }
    }

    /**
     * Called first by every question to the user: in an unattended run it is not asked and the run fails.
     *
     * @throws DBRQuestionRefusedException in an unattended run
     */
    static void refuseQuestion(@Nullable String title, @Nullable String question) {
        Run run = current();
        if (run == null) {
            return;
        }
        String message = NLS.bind(run.refusal, describe(title, question));
        run.notes.add(message);
        log.warn("Unattended run '" + run.name + "': " + message); //$NON-NLS-1$ //$NON-NLS-2$
        throw new DBRQuestionRefusedException(message);
    }

    /**
     * Whether a shell command that asks for approval is the scheduled task's own command: its native tool command line
     * (the task's approval scope) or the command of its data transfer's "execute process" step (no scope). The schedule
     * the user turned on is the consent to run it; the command is noted in the run's log.
     *
     * @param scope the approval scope of the command
     * @return false outside a scheduled run or for any other command (a connection event command)
     */
    static boolean acceptTaskCommand(@Nullable String scope, @NotNull String command) {
        Run run = current();
        if (run == null || !run.task || scope != null && !scope.equals(run.taskScope)) {
            return false;
        }
        String text = NLS.bind(DatabaseTasksMessages.tasks_schedule_command_accepted, command);
        run.notes.add(text);
        log.info("Scheduled run '" + run.name + "': " + text); //$NON-NLS-1$ //$NON-NLS-2$
        return true;
    }

    /**
     * Called first by a modal message or a request that changes the screen: in an unattended run it is only logged.
     *
     * @return true when the caller must not show it
     */
    static boolean skip(@Nullable String title, @Nullable String message) {
        Run run = current();
        if (run == null) {
            return false;
        }
        String text = NLS.bind(DatabaseTasksMessages.tasks_schedule_not_shown, describe(title, message));
        run.notes.add(text);
        log.warn("Unattended run '" + run.name + "': " + text); //$NON-NLS-1$ //$NON-NLS-2$
        return true;
    }

    @NotNull
    private static String describe(@Nullable String title, @Nullable String text) {
        String body = CommonUtils.notEmpty(text).strip().replaceAll("\\s*\\R\\s*", " "); //$NON-NLS-1$ //$NON-NLS-2$
        if (CommonUtils.isEmpty(title)) {
            return body;
        }
        return body.isEmpty() ? "\"" + title + "\"" : "\"" + title + "\" " + body; //$NON-NLS-1$ //$NON-NLS-2$ //$NON-NLS-3$ //$NON-NLS-4$
    }
}
