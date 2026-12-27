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
package com.seizia.chromite.model.admin.alerts;

import com.seizia.chromite.Log;
import com.seizia.chromite.model.DBPDataSource;
import com.seizia.chromite.model.DBPDataSourceContainer;
import com.seizia.chromite.model.DBUtils;
import com.seizia.chromite.model.admin.ServerAdminProfile;
import com.seizia.chromite.model.connection.DBPConnectionType;
import com.seizia.chromite.model.exec.DBCExecutionContext;
import com.seizia.chromite.model.exec.DBCExecutionPurpose;
import com.seizia.chromite.model.exec.DBCTransactionManager;
import com.seizia.chromite.model.exec.DBExecUtils;
import com.seizia.chromite.model.exec.jdbc.JDBCSession;
import com.seizia.chromite.model.runtime.AbstractJob;
import com.seizia.chromite.model.runtime.DBRProgressMonitor;
import com.seizia.chromite.model.struct.DBSInstance;
import com.seizia.chromite.runtime.DBWorkbench;
import org.eclipse.core.runtime.IStatus;
import org.eclipse.core.runtime.Status;
import org.jkiss.code.NotNull;
import org.jkiss.code.Nullable;
import org.jkiss.dbeaver.DBException;

import java.util.ArrayList;
import java.util.Collections;
import java.util.EnumSet;
import java.util.IdentityHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;

/**
 * The alerts of one connection: opens and closes their session and runs the checks that are due.
 *
 * 설계:
 * <ul>
 *     <li>알림은 자기 세션({@value #SESSION_NAME}) 하나로만 서버를 읽는다. 늘 자동 커밋이라 확인이 트랜잭션을 열어 두지 않고, 쿼리 관리자에
 *     남기지 않는다. 켜진 확인이 없으면 세션도 닫는다.</li>
 *     <li>확인은 작업 하나에서 차례로 하고, 앞 작업이 끝나지 않았으면 새로 시작하지 않는다: 느린 서버에 확인이 쌓이지 않는다. 문장이
 *     {@value #STATEMENT_LIMIT_MILLIS}밀리초를 넘으면 취소한다. 실패할 때마다 간격을 두 배로 늘리고(최대 {@value #MAX_DELAY_MILLIS}밀리초)
 *     {@value #FAILURES_TO_TELL}번 이어지면 한 번 알린다.</li>
 *     <li>확인은 복구 없이 실행한다({@link DBExecUtils#executeWithoutRecovery}): 끊긴 연결을 알림이 먼저 알아도 사용자의 세션을 다시 열거나
 *     되돌리지 않는다.</li>
 *     <li>세션을 여는 동안 인스턴스의 배타 잠금을 쥔다. 그래서 세션이 끊겼거나 열지 못했으면 사용자가 이 연결에서 새 세션을 열 때까지 다시 열지
 *     않는다({@link #mayOpen}). 서버가 답하는지 알림이 스스로 시험하면, 답하지 않는 서버에서 사용자의 새 창이 그 시험을 기다리게 된다.</li>
 *     <li>작업은 연결이나 세션에 속한다고 알리지 않는다({@code belongsTo}): 알림이 유휴 연결 닫기를 막지 않는다.</li>
 * </ul>
 *
 * 변경 이력:
 * - 2026-12-27 최초 작성 (작업 816, docs/chromite/server-alerts.md)
 * - 2026-12-27 확인이 둘(오래 열린 트랜잭션): 없는 권한은 한 알림에 모으고, 한 확인이 성공해도 다른 확인이 실패하는 동안은 실패 알림을 닫지 않음 (작업 816)
 * - 2026-12-27 세션 한도 확인을 더함 (작업 816)
 * - 2026-12-28 디스크 공간 확인을 더함 (작업 816)
 */
final class ServerAlertWatch {

    private static final Log log = Log.getLog(ServerAlertWatch.class);

    // Part of the program name the server shows, as "Activity Monitor" is
    private static final String SESSION_NAME = "Alerts"; //$NON-NLS-1$
    private static final long STATEMENT_LIMIT_MILLIS = 5_000;
    private static final long NO_ANSWER_MILLIS = 60_000;
    private static final long MAX_DELAY_MILLIS = 600_000;
    private static final int FAILURES_TO_TELL = 3;
    // A reconnect usually brings the session back by then
    private static final long PAUSE_TO_TELL_MILLIS = 30_000;

    private final DBPDataSourceContainer container;

    // Guarded by this
    @Nullable
    private DBPDataSource dataSource;
    private List<CheckState> checks = List.of();
    @Nullable
    private WatchJob job;
    // No new session until the user opened one, see mayOpen
    private boolean paused;
    private long pauseTime;
    @Nullable
    private Throwable pauseError;
    private boolean pauseTold;
    // A notice says that the checks do not work: it is to be closed when they do again, or are no longer wanted
    private boolean problemTold;
    // The numbers of the sessions seen open. By identity: each session reads its own String, while a server that
    // restarted gives the same numbers again
    private Set<String> seenSessions = newIdentitySet();

    // Written by the job
    @Nullable
    private volatile DBCExecutionContext session;
    // The last closed session: a reconnect that began before the close can still open it again
    @Nullable
    private volatile DBCExecutionContext closedSession;
    @Nullable
    private ServerAdminProfile profile;

    ServerAlertWatch(@NotNull DBPDataSourceContainer container) {
        this.container = container;
    }

    private static final class CheckState {
        final ServerAlertCheck check;
        long nextTime;
        int failures;
        boolean rightsRead;
        // The statement that grants it, null when nothing is missing
        @Nullable
        String missingRight;

        CheckState(@NotNull ServerAlertCheck check) {
            this.check = check;
        }

        void reset() {
            check.stop();
            nextTime = 0;
            failures = 0;
            rightsRead = false;
            // Turning the option off and on again asks the server once more
            missingRight = null;
        }
    }

    static boolean isAnyEnabled(@NotNull DBPConnectionType type) {
        return type.isAlertBlockedSessions() || type.isAlertLongTransactions() || type.isAlertSessionLimit()
            || type.isAlertDiskSpace();
    }

    @NotNull
    private static List<CheckState> createChecks(@NotNull DBPDataSourceContainer container, @NotNull DBPDataSource dataSource) {
        List<CheckState> checks = new ArrayList<>();
        if (container.isForceUseSingleConnection() || container.getDriver().isEmbedded()) {
            // No second session, or no other sessions
            return checks;
        }
        BlockedSessionsCheck blockedSessions = BlockedSessionsCheck.create(container, dataSource);
        if (blockedSessions != null) {
            checks.add(new CheckState(blockedSessions));
        }
        LongTransactionsCheck longTransactions = LongTransactionsCheck.create(container, dataSource);
        if (longTransactions != null) {
            checks.add(new CheckState(longTransactions));
        }
        SessionLimitCheck sessionLimit = SessionLimitCheck.create(container, dataSource);
        if (sessionLimit != null) {
            checks.add(new CheckState(sessionLimit));
        }
        DiskSpaceCheck diskSpace = DiskSpaceCheck.create(container, dataSource);
        if (diskSpace != null) {
            checks.add(new CheckState(diskSpace));
        }
        return checks;
    }

    @NotNull
    private static Set<String> newIdentitySet() {
        return Collections.newSetFromMap(new IdentityHashMap<>());
    }

    @NotNull
    DBPDataSourceContainer getContainer() {
        return container;
    }

    boolean isSession(@NotNull DBCExecutionContext context) {
        return session == context || closedSession == context;
    }

    /**
     * Starts what is due, in a job. Called in the thread of the connection monitor.
     */
    synchronized void pass() {
        if (job != null) {
            job.limitTime();
            return;
        }
        DBPDataSource current = container.getDataSource();
        if (current == null) {
            return;
        }
        if (current != dataSource) {
            stopChecks();
            closeProblem();
            dataSource = current;
            checks = createChecks(container, current);
            // The disconnect closed it with the other sessions
            session = null;
            profile = null;
            paused = false;
            pauseTold = false;
            seenSessions = newIdentitySet();
        }
        DBPConnectionType type = container.getConnectionConfiguration().getConnectionType();
        long now = System.currentTimeMillis();
        boolean wanted = false;
        List<CheckState> due = new ArrayList<>();
        for (CheckState state : checks) {
            if (!state.check.isEnabled(type)) {
                state.reset();
            } else if (state.missingRight == null) {
                wanted = true;
                if (now >= state.nextTime) {
                    due.add(state);
                }
            }
        }
        DBCExecutionContext context = session;
        if (!wanted) {
            closeProblem();
            // Turned off and on again, the alerts may open a session again
            paused = false;
            pauseTold = false;
            if (context != null || isClosedSessionOpen()) {
                startJob(current, List.of());
            }
            return;
        }
        if (context != null && context.isConnected()) {
            // Also after a reconnect, which opens it with the others
            paused = false;
        } else if (context != null && !paused) {
            // Closed by a reconnect that is not through or failed. It stays in the list of the reconnect: seenSessions is
            // from before it, so that any session it opens ends the pause
            pause(null);
        }
        if (paused && !mayOpen(current)) {
            tellPaused();
            if (isClosedSessionOpen()) {
                startJob(current, List.of());
            }
        } else if (!due.isEmpty()) {
            startJob(current, due);
        }
    }

    private void startJob(@Nullable DBPDataSource current, @NotNull List<CheckState> due) {
        job = new WatchJob(current, container.getConnectionConfiguration().getConnectionType(), due);
        job.schedule();
    }

    private boolean isClosedSessionOpen() {
        DBCExecutionContext context = closedSession;
        return context != null && context.isConnected();
    }

    /**
     * Whether the paused alerts may open their session: only when the connection has a session that was not there before, so
     * somebody else has just reached the server. Nothing is asked of the server to find out.
     */
    private boolean mayOpen(@NotNull DBPDataSource current) {
        for (String id : readSessions(current)) {
            if (!seenSessions.contains(id)) {
                paused = false;
                return true;
            }
        }
        return false;
    }

    @NotNull
    private Set<String> readSessions(@NotNull DBPDataSource current) {
        Set<String> sessions = newIdentitySet();
        for (DBSInstance instance : current.getAvailableInstances()) {
            for (DBCExecutionContext context : instance.getAllContexts()) {
                String id = isSession(context) ? null : context.getServerSessionId();
                if (id != null) {
                    sessions.add(id);
                }
            }
        }
        return sessions;
    }

    /**
     * Whether the connection is closed and nothing is left to do for it.
     */
    synchronized boolean isOver() {
        if (container.isConnected() || job != null) {
            return false;
        }
        if (isClosedSessionOpen()) {
            startJob(null, List.of());
            return false;
        }
        stopChecks();
        closeProblem();
        return true;
    }

    private void stopChecks() {
        for (CheckState state : checks) {
            state.reset();
        }
    }

    /**
     * The session was lost or could not be opened: no more until {@link #mayOpen}.
     */
    private synchronized void pause(@Nullable Throwable error) {
        paused = true;
        pauseTime = System.currentTimeMillis();
        pauseError = error;
        // What they told can no longer be followed
        for (CheckState state : checks) {
            state.reset();
        }
    }

    private void tellPaused() {
        UIServiceServerAlerts ui = DBWorkbench.findService(UIServiceServerAlerts.class);
        if (!pauseTold && System.currentTimeMillis() - pauseTime >= PAUSE_TO_TELL_MILLIS && ui != null) {
            pauseTold = true;
            problemTold = true;
            ui.showPaused(container, pauseError);
        }
    }

    private void closeProblem() {
        UIServiceServerAlerts ui = DBWorkbench.findService(UIServiceServerAlerts.class);
        if (problemTold && ui != null) {
            ui.closeProblem(container);
        }
        problemTold = false;
    }

    private synchronized void succeeded(@NotNull CheckState state) {
        state.failures = 0;
        state.nextTime = System.currentTimeMillis() + state.check.getIntervalMillis();
        pauseTold = false;
        if (checks.stream().noneMatch(other -> other.failures >= FAILURES_TO_TELL)) {
            closeProblem();
        }
        rememberSessions();
    }

    /**
     * One notice for all checks that miss a right: usually the same statement grants it.
     */
    private synchronized void tellMissingRights() {
        Set<ServerAlertKind> kinds = EnumSet.noneOf(ServerAlertKind.class);
        Set<String> grants = new LinkedHashSet<>();
        for (CheckState state : checks) {
            if (state.missingRight != null) {
                kinds.add(state.check.getKind());
                grants.addAll(state.missingRight.lines().toList());
            }
        }
        UIServiceServerAlerts ui = DBWorkbench.findService(UIServiceServerAlerts.class);
        if (!kinds.isEmpty() && ui != null) {
            ui.showMissingRight(container, kinds, String.join("\n", grants)); //$NON-NLS-1$
        }
    }

    private synchronized void rememberSessions() {
        if (dataSource != null) {
            seenSessions = readSessions(dataSource);
        }
    }

    private synchronized void failed(@NotNull CheckState state, @Nullable Throwable error) {
        state.failures++;
        long delay = Math.min(MAX_DELAY_MILLIS, state.check.getIntervalMillis() << Math.min(state.failures, 10));
        state.nextTime = System.currentTimeMillis() + delay;
        UIServiceServerAlerts ui = DBWorkbench.findService(UIServiceServerAlerts.class);
        if (state.failures == FAILURES_TO_TELL && ui != null) {
            problemTold = true;
            ui.showFailing(container, state.check.getKind(), error);
        }
    }

    private final class WatchJob extends AbstractJob {

        // Null only when there is no check to run
        @Nullable
        private final DBPDataSource source;
        private final DBPConnectionType type;
        // None: a session is left to close
        private final List<CheckState> due;
        private final long startTime = System.currentTimeMillis();
        // When the running check began, 0 while the session opens or closes
        private volatile long checkTime;
        // The running check, or the next one
        @Nullable
        private volatile CheckState current;
        private volatile boolean outOfTime;
        // The monitor's thread only
        private boolean hangTold;

        WatchJob(@Nullable DBPDataSource source, @NotNull DBPConnectionType type, @NotNull List<CheckState> due) {
            super("Server alerts of " + container.getName()); //$NON-NLS-1$
            this.source = source;
            this.type = type;
            this.due = due;
            this.current = due.isEmpty() ? null : due.getFirst();
            setUser(false);
            setSystem(true);
        }

        /**
         * Cancels a check that takes too long; tells when not even the cancel is answered. Called in the monitor's thread.
         */
        void limitTime() {
            long now = System.currentTimeMillis();
            long begun = checkTime;
            if (begun > 0 && now - begun > STATEMENT_LIMIT_MILLIS && !outOfTime) {
                outOfTime = true;
                cancel();
            }
            UIServiceServerAlerts ui = DBWorkbench.findService(UIServiceServerAlerts.class);
            CheckState waiting = current;
            if (now - startTime > NO_ANSWER_MILLIS && waiting != null && !hangTold && ui != null) {
                hangTold = true;
                problemTold = true;
                ui.showFailing(container, waiting.check.getKind(), null);
            }
        }

        @NotNull
        @Override
        protected IStatus run(@NotNull DBRProgressMonitor monitor) {
            try {
                if (isClosedSessionOpen()) {
                    close(closedSession);
                }
                if (due.isEmpty()) {
                    closeSession();
                } else {
                    DBExecUtils.executeWithoutRecovery(() -> runChecks(monitor));
                }
            } catch (Throwable e) {
                // Not the job's status: a failed check is no error of the application
                log.debug("Error in the server alerts of " + container.getName(), e); //$NON-NLS-1$
            } finally {
                synchronized (ServerAlertWatch.this) {
                    job = null;
                }
            }
            return Status.OK_STATUS;
        }

        private void runChecks(@NotNull DBRProgressMonitor monitor) {
            DBCExecutionContext context = session;
            if (context == null || !context.isConnected()) {
                closeSession();
                rememberSessions();
                try {
                    context = openSession(monitor);
                } catch (Throwable e) {
                    log.debug("Can't open the alert session of " + container.getName() + ": " + e.getMessage()); //$NON-NLS-1$ //$NON-NLS-2$
                    if (isStillConnected()) {
                        pause(e);
                    }
                    return;
                }
                if (context == null) {
                    return;
                }
            }
            boolean newRightMissing = false;
            for (CheckState state : due) {
                if (monitor.isCanceled()) {
                    break;
                }
                try {
                    current = state;
                    checkTime = System.currentTimeMillis();
                    runCheck(monitor, context, state);
                    newRightMissing |= state.missingRight != null;
                    succeeded(state);
                } catch (Throwable e) {
                    if (!isStillConnected()) {
                        closeSession();
                        return;
                    }
                    log.debug("Server alert check failed on " + container.getName() + ": " + e.getMessage()); //$NON-NLS-1$ //$NON-NLS-2$
                    if (!context.isConnected() || DBExecUtils.isConnectionLost(source, e)) {
                        closeSession();
                        pause(e);
                        return;
                    }
                    failed(state, outOfTime ? null : e);
                } finally {
                    checkTime = 0;
                }
            }
            if (newRightMissing) {
                tellMissingRights();
            }
        }

        private void runCheck(
            @NotNull DBRProgressMonitor monitor,
            @NotNull DBCExecutionContext context,
            @NotNull CheckState state
        ) throws Exception {
            if (!context.isConnected()) {
                // Closed by a reconnect that failed. A statement would open it again by itself
                throw new DBException("The alert session is closed");
            }
            // The auto-commit of the connection settings, applied to the open sessions, reaches this one too
            DBCTransactionManager transactions = DBUtils.getTransactionManager(context);
            if (transactions != null && !transactions.isAutoCommit()) {
                transactions.setAutoCommit(monitor, true);
            }
            try (JDBCSession dbSession = (JDBCSession) context.openSession(monitor, DBCExecutionPurpose.UTIL, SESSION_NAME)) {
                dbSession.enableLogging(false);
                if (!state.rightsRead) {
                    state.missingRight = state.check.findMissingRight(dbSession, profile);
                    state.rightsRead = true;
                    if (state.missingRight != null) {
                        return;
                    }
                }
                state.check.run(dbSession, profile, type);
            }
        }

        @Nullable
        private DBCExecutionContext openSession(@NotNull DBRProgressMonitor monitor) throws DBException {
            DBCExecutionContext context = source.getDefaultInstance().openIsolatedContext(monitor, SESSION_NAME, null);
            session = context;
            profile = ServerAdminProfile.forDataSource(source);
            if (!isStillConnected()) {
                // Opened while the user disconnected: nobody else would close it
                closeSession();
                return null;
            }
            return context;
        }

        private boolean isStillConnected() {
            return container.isConnected() && container.getDataSource() == source;
        }

        private void closeSession() {
            DBCExecutionContext context = session;
            if (context != null) {
                closedSession = context;
                session = null;
                close(context);
            }
        }

        private void close(@NotNull DBCExecutionContext context) {
            try {
                context.close();
            } catch (Throwable e) {
                log.debug("Error closing the alert session", e); //$NON-NLS-1$
            }
        }
    }
}
