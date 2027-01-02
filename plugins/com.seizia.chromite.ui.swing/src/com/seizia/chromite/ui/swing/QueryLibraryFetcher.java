/*
 * Chromite - Database Workbench
 * Copyright (C) 2026-2027 Chromite contributors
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
import com.seizia.chromite.model.preferences.DBPPreferenceStore;
import com.seizia.chromite.ui.swing.internal.ToolsMessages;
import com.seizia.chromite.utils.PrefUtils;
import org.jkiss.code.NotNull;
import org.jkiss.code.Nullable;

import java.io.IOException;
import java.nio.file.Path;
import java.time.LocalDateTime;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import javax.swing.SwingUtilities;
import javax.swing.Timer;

/**
 * Query Library의 Git 루트에 다른 사람이 올린 새 커밋이 있는지 원격에서 주기적으로 확인한다({@code git fetch}). 트리의 "받지 않은 커밋" 수가
 * Pull을 누르기 전에도 맞게 하려는 것이다.
 *
 * 설계:
 * <ul>
 *     <li>기본 {@value #DEFAULT_INTERVAL_MINUTES}분(설정 {@link #PREF_INTERVAL}, 0 = 확인 안 함). 많은 사용자의 Git 서버는 같은 내부망에 있어 닿지만, 닿지 않는 서버가
 *     앱에 부담을 주면 안 된다. 그래서 아래를 지킨다.</li>
 *     <li>Query Library 창이 보일 때만, 창이 뜨고 {@value #FIRST_CHECK_SECONDS}초 뒤부터 확인한다. 아무도 보지 않는 수를 위해 원격에 연결하지 않고, 앱의 시작을
 *     늦추지 않기 위해서다. 올라갈 브랜치가 있는 Git 루트가 없으면 git을 실행하지 않는다.</li>
 *     <li>스레드 하나가 작업 사본을 하나씩 확인하므로 느린 원격이 있어도 확인이 쌓이지 않는다. 실패하면 다음 확인까지의 시간을 두 배씩 늘린다
 *     (최대 {@value #MAX_PAUSE_MINUTES}분).</li>
 *     <li>사용자의 Pull과 Commit &amp; Push가 먼저다({@link #interrupt}): 하는 중이면 잠깐 기다렸다가 끝낸다. 그 명령이 도는 동안에는 새로 시작하지 않는다.</li>
 *     <li>묻지 않는다: 로그인이 필요하거나 호스트 키를 모르면 실패하고, 사용자가 누른 Pull에서 묻는다({@link QueryLibraryGit#fetchInBackground}).</li>
 *     <li>서버가 저장된 로그인을 거절하면 그 서버의 모든 루트를 쉬게 하고({@link #refusals}), 사용자의 Pull이나 Commit &amp; Push가 거기서 성공하면 다시 확인한다.
 *     도우미가 지우지 않은 비밀번호나 원격 주소에 든 비밀번호는 확인할 때마다 보내지고, 회사 계정은 몇 번 틀리면 잠길 수 있기 때문이다. 루트가 아니라 서버로 정하는 이유:
 *     같은 계정을 쓰는 루트가 여럿이면 저마다 한 번씩 보낸다. 앱을 다시 시작하면 기억하지 않는다.</li>
 *     <li>실패는 대화상자로 알리지 않고 트리에 "가져오기 실패"로, 이유와 마지막으로 확인한 시각은 도구 설명으로 보인다. 지난번 수가 새로 확인한 수로 보이면 안 된다.</li>
 * </ul>
 * 상태({@link State})와 타이머는 EDT에서만 쓴다. 한 번에 브랜치 하나만 받으므로 상태는 브랜치마다 둔다. 브랜치를 바꾸면 다른 브랜치를 확인한 시각이 보이면 안 된다.
 *
 * 변경 이력:
 * - 2027-01-02 처음 만듦 (작업 1448, docs/chromite/swing-query-library.md "새 커밋 확인")
 * - 2027-01-02 서버가 로그인을 거절하면 사용자의 다음 Pull까지 쉼 (작업 1448, docs/chromite/swing-query-library.md "새 커밋 확인")
 * - 2027-01-02 상태를 작업 사본이 아니라 그 브랜치마다 둠 (작업 1448, docs/chromite/swing-query-library.md "브랜치")
 */
final class QueryLibraryFetcher {

    private static final Log log = Log.getLog(QueryLibraryFetcher.class);

    static final String PREF_INTERVAL = "queryLibrary.fetchMinutes"; //$NON-NLS-1$
    static final int DEFAULT_INTERVAL_MINUTES = 10;
    static final int MAX_INTERVAL_MINUTES = 1440;
    private static final int MAX_PAUSE_MINUTES = 120;
    private static final int FIRST_CHECK_SECONDS = 60;
    private static final int CHECK_SECONDS = 30;
    // A fetch from a server that answers ends in this time; one that waits for a server has changed nothing yet
    private static final long GRACE_MILLIS = 2000;
    private static final long STOP_MILLIS = 5000;
    private static final long EXIT_MILLIS = 500;

    static {
        ChromiteSwingActivator.getInstance().getPreferences().setDefault(PREF_INTERVAL, DEFAULT_INTERVAL_MINUTES);
    }

    /**
     * What is known about the remote of a branch of a working copy.
     */
    static final class State {
        // System.nanoTime of the last check, if there was one
        @Nullable
        private Long lastCheck;
        private int failures;
        @Nullable
        private LocalDateTime succeeded;
        @Nullable
        private String problem;
        // The server that refused the sign-in: no check before it takes one
        @Nullable
        private String refusedBy;

        /**
         * When the number of commits to pull was last known to be right, or null if it was not checked since the start.
         */
        @Nullable
        LocalDateTime getSucceeded() {
            return succeeded;
        }

        /**
         * Why the last check failed, or null if it did not.
         */
        @Nullable
        String getProblem() {
            return problem;
        }
    }

    interface Host {
        /**
         * Whether the library is in view and no git command of the user runs.
         */
        boolean isReady();

        @NotNull
        List<QueryLibrary.Folder> getRoots();

        /**
         * A check of a branch ended.
         *
         * @param distance the commits to push and to pull, or null if it failed
         */
        void checked(@NotNull Path workTree, @NotNull String branch, @Nullable QueryLibraryGit.Distance distance);
    }

    private record Key(@NotNull Path workTree, @NotNull String branch) {
    }

    private record Run(@NotNull Future<?> task, @NotNull CountDownLatch done) {
    }

    private final Host host;
    private final Timer timer;
    private final ExecutorService worker = Executors.newSingleThreadExecutor(r -> {
        Thread thread = new Thread(r, "Query Library fetch"); //$NON-NLS-1$
        thread.setDaemon(true);
        return thread;
    });
    private final Map<Key, State> states = new HashMap<>();
    // Servers that refused a sign-in, with the text for the user. Read and written by the check and by the user's git commands
    private final Map<String, String> refusals = new ConcurrentHashMap<>();
    // Set on the EDT, read by the jobs of the user's git commands too
    @Nullable
    private volatile Run running;
    private volatile boolean interrupted;

    QueryLibraryFetcher(@NotNull Host host) {
        this.host = host;
        timer = new Timer(CHECK_SECONDS * 1000, e -> check());
        timer.setInitialDelay(FIRST_CHECK_SECONDS * 1000);
        timer.start();
    }

    /**
     * Minutes between two checks of a remote; 0 never checks.
     */
    static int getInterval() {
        int value = ChromiteSwingActivator.getInstance().getPreferences().getInt(PREF_INTERVAL);
        return Math.max(0, Math.min(MAX_INTERVAL_MINUTES, value));
    }

    static void setInterval(int minutes) {
        DBPPreferenceStore preferences = ChromiteSwingActivator.getInstance().getPreferences();
        preferences.setValue(PREF_INTERVAL, Math.max(0, Math.min(MAX_INTERVAL_MINUTES, minutes)));
        PrefUtils.savePreferenceStore(preferences);
    }

    @NotNull
    State getState(@NotNull Path workTree, @NotNull String branch) {
        return states.computeIfAbsent(new Key(workTree, branch), key -> new State());
    }

    /**
     * The user's Pull or Commit &amp; Push of a root reached its remote, so the number of its commits is right and the server took
     * the sign-in (job thread).
     */
    void reached(@NotNull Path root, @NotNull Path workTree, @Nullable String branch) throws IOException {
        String server = refusals.isEmpty() || branch == null ? null : QueryLibraryGit.getServer(root, branch);
        SwingUtilities.invokeLater(() -> {
            if (server != null && refusals.remove(server) != null) {
                for (State state : states.values()) {
                    if (server.equals(state.refusedBy)) {
                        state.refusedBy = null;
                        state.lastCheck = null;
                        state.failures = 0;
                    }
                }
            }
            if (branch != null) {
                fetched(workTree, branch);
            }
        });
    }

    private void fetched(@NotNull Path workTree, @NotNull String branch) {
        State state = getState(workTree, branch);
        state.lastCheck = System.nanoTime();
        state.failures = 0;
        state.succeeded = LocalDateTime.now();
        state.problem = null;
    }

    /**
     * Ends a check that runs, so that a git command of the user can start (job thread). Nothing is started before that command
     * ends, as {@link Host#isReady} says no.
     */
    void interrupt() {
        Run run = running;
        if (run == null) {
            return;
        }
        interrupted = true;
        try {
            if (!run.done.await(GRACE_MILLIS, TimeUnit.MILLISECONDS)) {
                run.task.cancel(true);
                run.done.await(STOP_MILLIS, TimeUnit.MILLISECONDS);
            }
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }

    /**
     * The main window closes. A git process would go on without the app, so a check that runs is ended.
     */
    void stop() {
        timer.stop();
        interrupted = true;
        worker.shutdownNow();
        try {
            if (running != null && !worker.awaitTermination(EXIT_MILLIS, TimeUnit.MILLISECONDS)) {
                log.debug("A git fetch is still running");
            }
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }

    private void check() {
        int interval = getInterval();
        if (interval == 0 || running != null || !host.isReady()) {
            return;
        }
        // Two roots can be in one working copy
        Map<Path, String> due = new LinkedHashMap<>();
        for (QueryLibrary.Folder root : host.getRoots()) {
            if (root.workTree != null && root.git != null && root.git.upstream() && root.git.branch() != null
                && isDue(getState(root.workTree, root.git.branch()), interval)) {
                due.putIfAbsent(root.workTree, root.git.branch());
            }
        }
        if (due.isEmpty()) {
            return;
        }
        interrupted = false;
        CountDownLatch done = new CountDownLatch(1);
        running = new Run(worker.submit(() -> {
            try {
                for (Map.Entry<Path, String> entry : due.entrySet()) {
                    if (interrupted) {
                        break;
                    }
                    fetch(entry.getKey(), entry.getValue());
                }
            } finally {
                done.countDown();
                SwingUtilities.invokeLater(() -> running = null);
            }
        }), done);
    }

    private static boolean isDue(@NotNull State state, int interval) {
        if (state.refusedBy != null) {
            return false;
        }
        if (state.lastCheck == null) {
            return true;
        }
        long pause = Math.min((long) interval << Math.min(state.failures, 10), Math.max(interval, MAX_PAUSE_MINUTES));
        return System.nanoTime() - state.lastCheck >= TimeUnit.MINUTES.toNanos(pause);
    }

    private void fetch(@NotNull Path workTree, @NotNull String branch) {
        QueryLibraryGit.Distance distance = null;
        String problem = null;
        String refusedBy = null;
        try {
            String server = QueryLibraryGit.getServer(workTree, branch);
            // Another root of this server can have been refused just now
            if (server == null || !refusals.containsKey(server)) {
                QueryLibraryGit.Result result = QueryLibraryGit.fetchInBackground(workTree, branch);
                if (result.ok()) {
                    distance = QueryLibraryGit.readDistance(workTree, branch);
                } else if (server != null && QueryLibraryGit.isSignInRefused(result)) {
                    refusals.put(server, ToolsMessages.library_git_sign_in_refused);
                } else if (server != null && QueryLibraryGit.isProxyRefused(result)) {
                    refusals.put(server, ToolsMessages.library_git_proxy_refused);
                } else {
                    problem = result.exitCode() == QueryLibraryGit.TIMED_OUT ? ToolsMessages.library_git_fetch_timeout
                        : result.output().lines().filter(line -> !line.isBlank()).findFirst().orElse(ToolsMessages.library_git_failed);
                }
            }
            if (server != null && refusals.containsKey(server)) {
                refusedBy = server;
                problem = refusals.get(server);
            }
        } catch (IOException e) {
            problem = e.getMessage();
        }
        if (problem != null) {
            log.debug("Can't fetch " + workTree + ": " + problem);
        }
        boolean stopped = interrupted;
        QueryLibraryGit.Distance found = distance;
        String reason = problem;
        String refusing = refusedBy;
        SwingUtilities.invokeLater(() -> {
            if (found != null) {
                fetched(workTree, branch);
            } else if (stopped && refusing == null) {
                // Ended for the user's own command: checked again after it
                return;
            } else {
                State state = getState(workTree, branch);
                state.lastCheck = System.nanoTime();
                state.failures++;
                state.problem = reason;
                state.refusedBy = refusing;
            }
            host.checked(workTree, branch, found);
        });
    }
}
