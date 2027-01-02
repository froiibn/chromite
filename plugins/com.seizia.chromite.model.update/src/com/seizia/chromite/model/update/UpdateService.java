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
package com.seizia.chromite.model.update;

import com.seizia.chromite.Log;
import com.seizia.chromite.model.connection.DBPCompanyPolicy;
import com.seizia.chromite.utils.GeneralUtils;
import org.jkiss.code.NotNull;
import org.jkiss.code.Nullable;

import java.io.IOException;
import java.net.URI;
import java.nio.file.DirectoryStream;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.time.Duration;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.Callable;
import java.util.concurrent.CancellationException;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.ScheduledFuture;
import java.util.concurrent.ThreadLocalRandom;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.BooleanSupplier;
import java.util.function.Function;
import java.util.function.LongConsumer;
import java.util.function.LongSupplier;
import java.util.regex.Pattern;
import java.util.stream.Stream;

/**
 * The in-app updater: checks the update site, receives and checks a newer release in the background, and applies it
 * when Chromite ends.
 *
 * 설계: Turbrix 데스크톱 {@code updater.cjs}의 규칙을 옮겼다(docs/chromite/auto-update.md).
 * <ul>
 *     <li>언제: 시작하고 {@value #FIRST_CHECK_MS}ms 뒤 한 번, 그 뒤 켜져 있는 동안 한 시간마다. 자동 확인은 끌 수 있고 기본은 켬이다.
 *     [지금 확인]은 자동 확인이 꺼져 있어도 돈다.</li>
 *     <li>무엇을: {@link UpdateFeed}가 고른, 지금보다 엄격히 높은 버전. 이미 받아 확인한 버전이면 그 차례를 끝낸다.
 *     앞선 시작에 받아 둔 파일은 다시 받지 않고 확인만 한다.</li>
 *     <li>실패: 오프라인·시간 초과·사이트 오류·형식 오류는 조용히 넘어가고 다음 차례에 다시 본다(폐쇄망에서 아무것도 보이지 않음).
 *     받은 파일이 확인을 통과하지 못하면 지우고 그 버전을 실패로 적는다. 그 버전은 스스로는 하루에 한 번까지만 다시 받는다
 *     ([다시 시도]는 바로 받는다). 실패 기록은 {@code update.json}에 남아 다시 시작해도 하루가 줄지 않는다.
 *     [닫기]는 그 버전의 실패 알림을 숨긴다(하루 한 번 재시도는 계속, 통과하면 기록이 지워짐, 다른 버전이 실패하면 다시 보임).</li>
 *     <li>받아서 확인한 버전은 더 높은 버전이 확인을 마쳐야 바뀐다(더 높은 버전이 실패해도 받아 둔 것은 계속 보이고 끝날 때 적용됨).</li>
 *     <li>되돌리기용으로 지금 버전의 설치 파일도 같은 확인을 거쳐 둔다(Windows, {@code previous/<버전>/}). 지금 버전을 이 업데이터가 설치했으면
 *     그때의 파일을 쓰고, 없을 때만 받는다.
 *     업데이트 뒤 새 버전이 시작하지 못하면 업데이트 진행 창의 [이전 버전으로 되돌리기]가 이 파일을 설치한다(기록의 {@code previous}).</li>
 *     <li>파일에서({@link #receiveFile}): 사용자가 고른 파일을 업데이트 폴더로 복사해 그 사본만 확인하고, 통과하면 받은 버전과 같은 길을 간다.
 *     목록이 없으므로 크기와 SHA-256은 사본의 것이고, 버전은 파일이 말하는 것을 서명이 확인한다. 통과하지 못한 것은 실패 기록에 적지 않는다
 *     (기록은 다시 받을 때를 정하는 것이다).</li>
 *     <li>적용: 끝날 때({@link #applyAtExit}) 확인한 파일을 한 번 더 확인한 뒤 도우미({@link UpdateApplier})를 띄운다.
 *     사용자의 정상 종료 경로(저장 안 한 편집기·트랜잭션 질문)를 거친 뒤에만 불린다. 자동 확인이 꺼져 있거나(사용자가 고른 파일은 그래도 적용) Windows 모든 사용자 설치이면
 *     [다시 시작]을 눌렀을 때만 적용한다({@link #isAppliedAtClose}, 모든 사용자 설치는 관리자 확인 창이 뜨므로 진행 창과 함께만). 지난번 끝날 때 설치하지 못한 버전({@link #getInstallFailure}, 도우미가 남긴 결과)은
 *     다음 시작에 한 번 알리고, 그냥 닫을 때는 다시 적용하지 않는다([다시 시작]은 다시 시도한다, 끝날 때마다 실패를 되풀이하지 않게).</li>
 * </ul>
 * 모든 확인·받기는 데몬 스레드 하나({@value #THREAD_NAME})에서 차례로 돈다(겹치지 않아 잠금이 거의 필요 없다).
 * 화면은 {@link Listener}로 상태를 받는다(이 스레드에서 불리므로 UI 스레드로 넘겨야 한다).
 * Eclipse Job 대신 실행기를 쓴 이유: 진행 표시 UI가 없는 주기 작업이고, OSGi 없이 같은 클래스를 시험할 수 있다.
 *
 * <p>
 * 업데이트 진행 창(Turbrix #747, docs/chromite/auto-update.md "업데이트 진행 창"): 적용할 때마다 업데이트 기록({@link UpdateRun})을 쓴다.
 * [지금 다시 시작]이면 화면({@link ExitWindow})이 다시 확인하는 동안 창을 보이고, Windows에서는 화면이 만든 앱의 사본이 설치 프로그램을
 * 실행한다(사본을 만들지 못하면 지금까지처럼 도우미). 받는 동안의 시각·받은 양({@link #getDetail})은 창이 보인다.
 * 지난번 설치 결과는 도우미의 결과 파일이나 기록의 종료 코드에서 읽는다. 사본의 창이 실패를 이미 보였으면 알림을 되풀이하지 않는다.
 *
 * 변경 이력:
 * - 2026-11-07 최초 작성 (docs/chromite/auto-update.md)
 * - 2026-11-08 업데이트 진행 창: 업데이트 기록, [지금 다시 시작]의 창과 앱의 사본({@link ExitWindow}), 받기 시각({@link #getDetail}),
 *   업데이트 뒤 첫 시작의 판단({@link #detectFirstStart}) (docs/chromite/auto-update.md "업데이트 진행 창")
 * - 2026-11-09 Windows 모든 사용자 설치({@link #isAllUsers}): [지금 다시 시작]에서만 관리자 권한으로 설치하고 그냥 닫을 때는 적용하지 않음.
 *   macOS: 새 앱 묶음을 zip 안의 이름으로 놓음 (docs/chromite/auto-update.md "관리자 권한으로 설치", "적용")
 * - 2026-11-12 끝날 때 도는 중인 확인·받기를 기다리지 않고 멈춤({@link #applyAtExit}, 최대 {@value #EXIT_BUSY_SECONDS}초).
 *   네트워크가 없으면 창이 닫힌 뒤에도 확인의 시간 제한(10초, 이름 풀이는 그보다 길 수 있음)만큼 프로세스가 남아 설치 프로그램이
 *   "실행 중"이라고 했다. 받아서 확인한 파일의 마지막 확인만 기다린다 (앱 변경 #96, docs/chromite/exit-process.md)
 * - 2027-01-02 파일에서 업데이트({@link #receiveFile}), 창을 닫을 때 설치하는지를 화면도 같은 판단으로 말함({@link #isAppliedAtClose}), 이미 확인한
 *   버전보다 낮은 버전은 목록에 있어도 받지 않음 (작업 1442, docs/chromite/auto-update.md "파일에서 업데이트")
 * - 2027-01-02 지금 버전을 설치한 파일을 되돌리기용으로 씀({@link #keepPrevious}): 다시 받지 않고, 파일에서 한 업데이트도 되돌릴 수 있음
 *   (작업 1442, docs/chromite/auto-update.md "받기")
 * - 2027-01-02 앞선 업데이트가 남긴 파일을 지움({@link #removeLeftovers}): 이전 버전 설치 파일이 업데이트마다 하나씩 쌓이던 것
 *   (작업 1462, docs/chromite/auto-update.md "남은 파일 정리")
 * - 2027-01-02 회사 폴더에서 업데이트({@link #checkFolder}): 웹사이트에 묻지 않음. 사용자가 고른 파일도 따로 도는 스레드가 읽음({@link UpdateReader}):
 *   죽은 공유가 업데이터를 세우지 않음 (작업 1444, docs/chromite/auto-update.md "회사 폴더")
 */
public final class UpdateService {

    private static final Log log = Log.getLog(UpdateService.class);

    /**
     * The one update site (never another host, never dbeaver.io).
     */
    public static final String ORIGIN_TEXT = "https://chromite.seizia.com"; //$NON-NLS-1$
    public static final URI ORIGIN = URI.create(ORIGIN_TEXT);
    public static final long FIRST_CHECK_MS = 10_000;
    public static final long EVERY_MS = 60 * 60 * 1000L;
    public static final long RETRY_FAILED_MS = 24 * 60 * 60 * 1000L;
    /**
     * The company's folder: the PCs of a company copy a new version spread over this time, and look at other times of the hour.
     */
    public static final long FOLDER_SPREAD_MS = 30 * 60 * 1000L;
    private static final long FOLDER_JITTER_MS = 10 * 60 * 1000L;
    private static final Duration FOLDER_LIST_TIMEOUT = Duration.ofSeconds(30);
    private static final Duration FILE_READ_TIMEOUT = UpdateHttp.STALL_TIMEOUT;
    // How long the end waits for the final check of a received file (a signature check)
    private static final long EXIT_CHECK_SECONDS = 120;
    // How long the end waits for a stopped check or download to let the updater's thread go
    private static final long EXIT_BUSY_SECONDS = 2;
    private static final String THREAD_NAME = "Chromite updater"; //$NON-NLS-1$
    private static final String PREVIOUS_FOLDER = "previous"; //$NON-NLS-1$
    private static final String ASIDE_PREFIX = "before-"; //$NON-NLS-1$
    private static final String APP_SUFFIX = ".app"; //$NON-NLS-1$
    // The state files while they are written (UpdatePrefs, UpdateRun)
    private static final Pattern STATE_PART = Pattern.compile(
        "(" + Pattern.quote(UpdatePrefs.FILE_NAME) + "|" + Pattern.quote(UpdateRun.RUN_FILE) + ")\\.\\d+\\.part"); //$NON-NLS-1$ //$NON-NLS-2$ //$NON-NLS-3$
    // A file unfinished for this long was left by a process that ended
    private static final long OLD_PART_MS = 24 * 60 * 60 * 1000L;
    private static final String INCOMING_FOLDER = "incoming"; //$NON-NLS-1$
    private static final String INCOMING_FILE = "update-"; //$NON-NLS-1$
    // How often a waiting receiveFile looks whether the user cancelled
    private static final long CANCEL_POLL_MS = 100;

    public enum Phase {
        /** Nothing to show. */
        IDLE,
        /** Receiving {@link State#version()}, {@link State#progress()} percent. */
        DOWNLOADING,
        /** {@link State#version()} is received and checked; it is applied when Chromite ends. */
        READY,
        /** {@link State#version()} is out, but this copy is not updated in place ({@link UpdatePlace.Mode#NOTIFY}). */
        AVAILABLE,
        /** The file of {@link State#version()} did not pass {@link State#step()}. */
        FAILED
    }

    /**
     * What the last check found (Options shows it after [Check now]).
     */
    public enum CheckResult {
        NONE,
        UP_TO_DATE,
        UNREACHABLE,
        FOUND
    }

    /**
     * What became of a file the user picked ({@link #receiveFile}).
     */
    public enum FileOutcome {
        /** Checked and ready, as a received version. */
        READY,
        /** The user cancelled, or Chromite ends. */
        CANCELLED,
        /** Not a file this installation updates from. */
        OTHER_FILE,
        /** The version in use. */
        SAME_VERSION,
        /** A version below the one in use. */
        OLDER_VERSION,
        /** A version below the one that is ready, which stays ({@link FileResult#version()} is the picked one). */
        BELOW_READY,
        /** The check {@link FileResult#step()} did not pass. */
        REFUSED
    }

    /**
     * @param version the version of the file, null for {@link FileOutcome#CANCELLED} and {@link FileOutcome#OTHER_FILE}
     */
    public record FileResult(@NotNull FileOutcome outcome, @Nullable String version, @Nullable UpdateStep step) {
    }

    /**
     * The place of a file does not answer (a share that is off).
     */
    public static final class NoAnswerException extends IOException {
        NoAnswerException() {
            super("The place of the file does not answer"); //$NON-NLS-1$
        }
    }

    /**
     * What a window shows. Nothing of it is sent anywhere.
     *
     * @param dismissed the user dismissed the failure of this version
     * @param checking  a check runs now
     */
    public record State(
        @NotNull UpdatePlace.Mode mode,
        boolean enabled,
        @NotNull Phase phase,
        @Nullable String version,
        @Nullable String notesUrl,
        @Nullable UpdateStep step,
        int progress,
        boolean dismissed,
        @NotNull CheckResult lastCheck,
        boolean checking
    ) {
    }

    public interface Listener {
        /**
         * Called on the updater's thread.
         */
        void stateChanged(@NotNull State state);
    }

    /**
     * The last applied update did not install: this start still runs the version before it.
     *
     * @param code the installer's exit code (1 cancelled, 2 failed), or a negative value of the helper
     *             (-1 the helper failed, -2 the installer changed after its check, -3 Chromite did not end, -4 macOS:
     *             the app was not replaced)
     */
    public record InstallFailure(@NotNull String version, int code) {
    }

    /**
     * What the update window shows of a download: when it began, how much is received of how much, and how long the
     * download of the version ready took (null when it was received at an earlier start).
     */
    public record Detail(@Nullable Long startedAt, long bytes, long size, @Nullable Long receivedMs) {
    }

    /**
     * The update window while Chromite ends (the UI's). Called on the exiting thread.
     */
    public interface ExitWindow {
        /**
         * Adds what the window knows to the record of an update applied now: language, theme, its place, the log folder.
         */
        void describe(@NotNull UpdateRun.Record record);

        /**
         * [Restart now]: the window shows while the file of {@code to} is checked again.
         */
        void checking(@NotNull String from, @NotNull String to, long restartAt, @Nullable Long downloadMs);

        /**
         * The file passed its check again.
         */
        void checked(long checkEndAt);

        /**
         * Windows: the command that starts the copy of this app that shows the window and runs the installer (made since
         * {@link #checking}), or null when there is none (the helper applies the update as before).
         */
        @Nullable
        List<String> copyCommand();

        /**
         * The copy runs: returns once its window is up (or after a while). The window goes.
         */
        void handedOver(@NotNull UpdateRun run);

        /**
         * The window goes: nothing is applied, or the helper applies it.
         */
        void close();
    }

    /**
     * A checked file to apply, and the bundle extracted from it (macOS).
     *
     * @param picked the user picked the file ({@link #receiveFile}): a plain close applies it also while automatic checks are off
     */
    private record Ready(@NotNull UpdateEntry entry, @NotNull Path file, @Nullable Path app, boolean picked) {
    }

    private static final FileResult CANCELLED = new FileResult(FileOutcome.CANCELLED, null, null);

    private static UpdateService instance;

    private final Callable<UpdatePlace> detector;
    private final Path folder;
    private final UpdateSource source;
    private final UpdateReader folderReader = new UpdateReader();
    private final UpdateHttp http;
    private final Function<UpdatePlace, UpdateVerifier> verifiers;
    private final LongSupplier clock;
    private final ScheduledExecutorService executor;
    private final List<Listener> listeners = new CopyOnWriteArrayList<>();
    private final UpdateRun runs;

    // Read and written on the updater's thread only, except where volatile
    private volatile UpdatePlace place = UpdatePlace.off("not detected yet"); //$NON-NLS-1$
    private volatile State state;
    private volatile boolean cancelled;
    private volatile boolean stopped;
    /**
     * The updater's thread while a check (and its download) runs: the end interrupts it ({@link #applyAtExit}).
     */
    @Nullable
    private volatile Thread checkingThread;
    /**
     * Guards {@link #checkingThread} against an interrupt that would reach the task after the one it was meant for.
     */
    private final Object checkLock = new Object();
    /**
     * What {@link #checkingThread} does is the check of a picked file, which no other picked file stops.
     */
    private volatile boolean checkingFile;
    @Nullable
    private volatile InstallFailure installFailure;
    /**
     * The version whose installation failed at the last end: not applied again by a plain close, only by [Restart now].
     */
    @Nullable
    private volatile String failedInstallVersion;
    private UpdatePrefs prefs;
    private UpdateVerifier verifier;
    @Nullable
    private volatile Ready ready;
    @Nullable
    private UpdateEntry previous;
    @Nullable
    private ScheduledFuture<?> timer;
    private volatile Detail detail = new Detail(null, 0, 0, null);
    private int copies;

    /**
     * @param source    where new versions come from
     * @param detector  where this copy runs ({@link UpdatePlace#detect}), called once on the updater's thread
     * @param folder    the updates folder
     * @param verifiers the checks for a place ({@link #defaultVerifier})
     * @param clock     milliseconds since the epoch
     */
    public UpdateService(
        @NotNull UpdateSource source,
        @NotNull Callable<UpdatePlace> detector,
        @NotNull Path folder,
        @NotNull UpdateHttp http,
        @NotNull Function<UpdatePlace, UpdateVerifier> verifiers,
        @NotNull LongSupplier clock
    ) {
        this.source = source;
        this.detector = detector;
        this.folder = folder;
        this.http = http;
        this.verifiers = verifiers;
        this.clock = clock;
        this.executor = Executors.newSingleThreadScheduledExecutor(r -> {
            Thread t = new Thread(r, THREAD_NAME);
            t.setDaemon(true);
            return t;
        });
        this.runs = new UpdateRun(folder);
        this.prefs = UpdatePrefs.read(folder);
        this.state = new State(UpdatePlace.Mode.OFF, prefs.enabled, Phase.IDLE, null, null, null, 0, false, CheckResult.NONE, false);
    }

    /**
     * The updater of this application: the company policy's source, the running product version, the system's place, the default
     * folder. Call after the policy was read.
     */
    @NotNull
    public static synchronized UpdateService getInstance() {
        if (instance == null) {
            String version = GeneralUtils.getPlainVersion();
            DBPCompanyPolicy policy = DBPCompanyPolicy.getCurrent();
            UpdateSource source = !policy.isUpdateSourceKnown() ? UpdateSource.UNKNOWN
                : policy.getUpdateFolder() != null ? UpdateSource.folder(policy.getUpdateFolder()) : UpdateSource.SITE;
            instance = new UpdateService(source, () -> UpdatePlace.detect(version), defaultFolder(), new UpdateHttp(),
                UpdateService::defaultVerifier, System::currentTimeMillis);
        }
        return instance;
    }

    /**
     * Windows {@code %LOCALAPPDATA%/Chromite/updates} (not the roaming profile: installers are large),
     * macOS {@code ~/Library/Application Support/Chromite/updates}.
     */
    @NotNull
    public static Path defaultFolder() {
        String home = System.getProperty("user.home"); //$NON-NLS-1$
        if (System.getProperty("os.name", "").startsWith("Windows")) { //$NON-NLS-1$ //$NON-NLS-2$ //$NON-NLS-3$
            String local = System.getenv("LOCALAPPDATA"); //$NON-NLS-1$
            return Path.of(local != null ? local : Path.of(home, "AppData", "Local").toString(), "Chromite", "updates"); //$NON-NLS-1$ //$NON-NLS-2$ //$NON-NLS-3$ //$NON-NLS-4$
        }
        return Path.of(home, "Library", "Application Support", "Chromite", "updates"); //$NON-NLS-1$ //$NON-NLS-2$ //$NON-NLS-3$ //$NON-NLS-4$
    }

    /**
     * The production checks of a place, or the dev test mode's.
     */
    @Nullable
    public static UpdateVerifier defaultVerifier(@NotNull UpdatePlace place) {
        if (place.target() == null || place.home() == null) {
            return null;
        }
        UpdateTestMode test = place.test();
        if (UpdateTarget.PLATFORM_WINDOWS.equals(place.target().platform())) {
            return test == null ? new WindowsUpdateVerifier() : new WindowsUpdateVerifier(
                test.publisher() != null ? test.publisher() : WindowsUpdateVerifier.PUBLISHER,
                test.productName() != null ? test.productName() : WindowsUpdateVerifier.PRODUCT_NAME,
                WindowsUpdateVerifier::readSignature);
        }
        return new MacUpdateVerifier(place.home(), test != null);
    }

    /**
     * Whether a helper is applying an update now: a new start waits for it.
     */
    public static boolean isApplyRunning() {
        return UpdateApplier.isRunning(defaultFolder());
    }

    /**
     * Whether this start of {@code version} is the first start after an update (the update window shows it). Call before
     * the updater starts: it reads the helper's result, which the updater then removes. A record of this version that is
     * not of a first start any more is removed with the copy.
     */
    @Nullable
    public static UpdateRun.FirstStart detectFirstStart(@NotNull String version) {
        Path folder = defaultFolder();
        UpdateRun runs = new UpdateRun(folder);
        UpdateRun.Record run = runs.read();
        UpdateRun.FirstStart first = UpdateRun.firstStart(run, UpdateApplier.peekOutcome(folder), previousVersion(folder),
            version, System.currentTimeMillis());
        if (first == null && run != null && version.equals(run.to)) {
            runs.remove();
            runs.removeCopy();
        }
        return first;
    }

    /**
     * The version of the installer kept for a rollback ({@code previous/<version>/}), when there is exactly one.
     */
    @Nullable
    private static String previousVersion(@NotNull Path folder) {
        try (Stream<Path> children = Files.list(folder.resolve(PREVIOUS_FOLDER))) {
            List<String> versions = children.filter(Files::isDirectory).map(p -> p.getFileName().toString())
                .filter(UpdateVersion::isValid).toList();
            return versions.size() == 1 ? versions.get(0) : null;
        } catch (IOException e) {
            return null;
        }
    }

    /**
     * The record of the updates of this installation.
     */
    @NotNull
    public UpdateRun getRuns() {
        return runs;
    }

    @NotNull
    public Detail getDetail() {
        return detail;
    }

    public void addListener(@NotNull Listener listener) {
        listeners.add(listener);
    }

    public void removeListener(@NotNull Listener listener) {
        listeners.remove(listener);
    }

    @NotNull
    public State getState() {
        return state;
    }

    /**
     * The update the last end did not install, until {@link #acknowledgeInstallFailure} (the window told the user).
     */
    @Nullable
    public InstallFailure getInstallFailure() {
        return installFailure;
    }

    public void acknowledgeInstallFailure() {
        installFailure = null;
    }

    /**
     * Where new versions come from.
     */
    @NotNull
    public UpdateSource getSource() {
        return source;
    }

    /**
     * The update site of this copy ({@link #ORIGIN}, or the dev test mode's).
     */
    @NotNull
    public URI getOrigin() {
        UpdateTestMode test = place.test();
        return test != null ? test.origin() : ORIGIN;
    }

    /**
     * Windows: this copy is installed for all users. A version received is installed by [Restart now] only, after the
     * administrator prompt; a plain close does not install it.
     */
    public boolean isAllUsers() {
        return place.allUsers();
    }

    /**
     * Whether a plain close installs the version that is ready; otherwise only [Restart now] does.
     */
    public boolean isAppliedAtClose() {
        Ready r = ready;
        return r != null && isAppliedAtClose(r);
    }

    private boolean isAppliedAtClose(@NotNull Ready r) {
        return (state.enabled() || r.picked())
            // An installation that failed at the last end is tried again only when the user asks ([Restart now])
            && !r.entry().version().equals(failedInstallVersion)
            // An installation for all users asks for administrator rights: only with the update window ([Restart now]),
            // never as a prompt out of nowhere after the window was closed
            && !place.allUsers();
    }

    /**
     * Detects the place and schedules the first check. Call once, when the main window is up.
     */
    public void start() {
        executor.execute(() -> {
            try {
                place = detector.call();
            } catch (Exception e) {
                place = UpdatePlace.off("detection failed"); //$NON-NLS-1$
                log.debug("Update place detection failed: " + e.getMessage()); //$NON-NLS-1$
            }
            // Left when Chromite ended while it checked a picked file
            UpdateFiles.deleteTree(folder.resolve(INCOMING_FOLDER));
            log.debug("Updates: " + place.mode() + " (" + place.reason() + ")"); //$NON-NLS-1$ //$NON-NLS-2$ //$NON-NLS-3$
            verifier = verifiers.apply(place);
            if (verifier == null && place.mode() == UpdatePlace.Mode.APPLY) {
                place = UpdatePlace.off("no checks for this place"); //$NON-NLS-1$
            }
            // The outcome of the update applied at the last end: told once, on this start. A helper writes it to its result
            // file, the copy of the app to the record (its window has told a failure already).
            UpdateApplier.Outcome outcome = UpdateApplier.takeOutcome(folder);
            UpdateRun.Record run = runs.read();
            boolean toldByWindow = false;
            if (run != null && place.target() != null && !run.to.equals(place.target().version())) {
                if (outcome == null && run.installCode != null) {
                    outcome = new UpdateApplier.Outcome(run.to, run.installCode, run.installEndAt != null ? run.installEndAt : 0);
                    toldByWindow = run.helperShownAt != null;
                }
                // Not an update to this version: done with (the first start of a version removes its own record)
                runs.remove();
                runs.removeCopy();
            }
            if (outcome != null && outcome.code() != 0 && place.target() != null
                && !outcome.version().equals(place.target().version())) {
                log.warn("Update " + outcome.version() + " was not installed: code " + outcome.code()); //$NON-NLS-1$ //$NON-NLS-2$
                failedInstallVersion = outcome.version();
                if (!toldByWindow) {
                    installFailure = new InstallFailure(outcome.version(), outcome.code());
                }
            }
            publish(state.phase(), state.version(), state.notesUrl(), state.step(), state.progress());
            // Later than the first start's window, which removes its copy
            executor.schedule(this::removeLeftovers, FIRST_CHECK_MS, TimeUnit.MILLISECONDS);
            if (place.mode() != UpdatePlace.Mode.OFF && prefs.enabled) {
                schedule(FIRST_CHECK_MS);
            }
        });
    }

    /**
     * [Check now] in Options and [Try again] on a failure: checks at once, and receives a failed version again.
     */
    public void checkNow() {
        if (stopped) {
            return;
        }
        executor.execute(() -> check(true));
    }

    /**
     * Options' "Check for updates automatically". Off stops a download that runs; a received version stays.
     */
    public void setEnabled(boolean enabled) {
        if (!enabled) {
            cancelled = true;
        }
        executor.execute(() -> {
            prefs.enabled = enabled;
            prefs.write();
            cancelled = false;
            if (timer != null) {
                timer.cancel(false);
                timer = null;
            }
            if (enabled && place.mode() != UpdatePlace.Mode.OFF) {
                schedule(FIRST_CHECK_MS);
            }
            if (!enabled && state.phase() == Phase.DOWNLOADING) {
                publish(ready != null ? Phase.READY : Phase.IDLE, ready != null ? ready.entry().version() : null,
                    ready != null ? ready.entry().notesUrl() : null, null, 0);
            } else {
                publish(state.phase(), state.version(), state.notesUrl(), state.step(), state.progress());
            }
        });
    }

    /**
     * [Dismiss] on a failure: hides the failure of that version for good (its record keeps it).
     */
    public void dismiss() {
        executor.execute(() -> {
            UpdatePrefs.Failure f = prefs.failed;
            if (state.phase() != Phase.FAILED || f == null || !f.version().equals(state.version()) || f.dismissed()) {
                return;
            }
            prefs.failed = new UpdatePrefs.Failure(f.version(), f.at(), f.step(), true);
            prefs.write();
            publish(state.phase(), state.version(), state.notesUrl(), state.step(), state.progress());
        });
    }

    private void schedule(long delayMs) {
        if (source.kind() == UpdateSource.Kind.UNKNOWN) {
            return;
        }
        if (timer != null) {
            timer.cancel(false);
        }
        timer = executor.schedule(() -> {
            timer = null;
            check(false);
            if (prefs.enabled && !stopped) {
                schedule(nextCheckMs());
            }
        }, delayMs, TimeUnit.MILLISECONDS);
    }

    /**
     * When to look again. In the company's folder not at the same time as the other PCs, and when the copy is due.
     */
    private long nextCheckMs() {
        if (source.kind() != UpdateSource.Kind.FOLDER) {
            return EVERY_MS;
        }
        long next = EVERY_MS + ThreadLocalRandom.current().nextLong(-FOLDER_JITTER_MS, FOLDER_JITTER_MS);
        UpdatePrefs.Waiting waiting = prefs.waiting;
        long due = waiting == null ? 0 : waiting.copyAt() - clock.getAsLong();
        return due > 0 ? Math.min(due, next) : next;
    }

    /**
     * One round (on the updater's thread).
     *
     * @param manual [Check now] / [Try again]: runs while automatic checks are off, and receives a failed version again
     */
    void check(boolean manual) {
        // Set before the stop is read: the end sets stopped before it reads this, so one of the two sees the other
        checkingThread = Thread.currentThread();
        if (stopped || place.mode() == UpdatePlace.Mode.OFF || place.target() == null || (!manual && !prefs.enabled)
            || source.kind() == UpdateSource.Kind.UNKNOWN) {
            releaseChecking();
            return;
        }
        UpdateTarget here = place.target();
        setChecking(true);
        try {
            if (source.folder() != null) {
                checkFolder(source.folder(), manual, here);
                return;
            }
            String text = http.fetchFeed(getOrigin());
            if (text == null) {
                lastCheck(CheckResult.UNREACHABLE);
                return;
            }
            List<UpdateEntry> entries = UpdateFeed.parse(text, getOrigin());
            UpdateEntry entry = UpdateFeed.pick(entries, here);
            if (entry == null) {
                lastCheck(CheckResult.UP_TO_DATE);
                if (state.phase() == Phase.AVAILABLE || state.phase() == Phase.FAILED) {
                    publish(Phase.IDLE, null, null, null, 0);
                }
                return;
            }
            lastCheck(CheckResult.FOUND);
            if (place.mode() == UpdatePlace.Mode.NOTIFY) {
                publish(Phase.AVAILABLE, entry.version(), entry.notesUrl(), null, 0);
                return;
            }
            if (ready != null && !UpdateVersion.isNewer(entry.version(), ready.entry().version())) {
                return;
            }
            if (!manual && waitsAfterFailure(entry.version(), entry.notesUrl())) {
                return;
            }
            receive(entry, entries, here);
        } catch (InterruptedException e) {
            // The end stopped this check (a stray interrupt is cleared by the executor before its next task)
            Thread.currentThread().interrupt();
        } finally {
            releaseChecking();
            setChecking(false);
        }
    }

    /**
     * Whether the version failed its check within the last day: it is not received again by itself.
     */
    private boolean waitsAfterFailure(@NotNull String version, @Nullable String notesUrl) {
        UpdatePrefs.Failure failed = prefs.failed;
        if (failed == null || !failed.version().equals(version) || clock.getAsLong() - failed.at() >= RETRY_FAILED_MS) {
            return false;
        }
        if (!keepReady() && (state.phase() != Phase.FAILED || !version.equals(state.version()))) {
            publish(Phase.FAILED, version, notesUrl, failed.step(), 0);
        }
        return true;
    }

    /**
     * {@link #check} in the company's folder, instead of the update site: nothing is asked there.
     */
    private void checkFolder(@NotNull Path company, boolean manual, @NotNull UpdateTarget here) throws InterruptedException {
        List<UpdateFolder.Found> files;
        try {
            files = folderReader.read(FOLDER_LIST_TIMEOUT, () -> stopped, bytes -> { }, progress -> UpdateFolder.list(company, here));
        } catch (IOException e) {
            log.debug("Update folder not read: " + e); //$NON-NLS-1$
            lastCheck(CheckResult.UNREACHABLE);
            return;
        }
        UpdateFolder.Found found = UpdateFolder.pick(files, here);
        if (found == null) {
            lastCheck(CheckResult.UP_TO_DATE);
            if (state.phase() == Phase.AVAILABLE || state.phase() == Phase.FAILED) {
                publish(Phase.IDLE, null, null, null, 0);
            }
            return;
        }
        lastCheck(CheckResult.FOUND);
        String version = found.version();
        if (place.mode() == UpdatePlace.Mode.NOTIFY) {
            publish(Phase.AVAILABLE, version, null, null, 0);
            return;
        }
        if (ready != null && !UpdateVersion.isNewer(version, ready.entry().version())
            || !manual && (waitsAfterFailure(version, null) || waitsForTurn(version))) {
            return;
        }
        publish(Phase.DOWNLOADING, version, null, null, 0);
        cancelled = false;
        FileResult result;
        Path incoming = folder.resolve(INCOMING_FOLDER);
        try {
            result = takeReceived(version, here);
            if (result == null) {
                result = takeFound(found, UpdateFolder.current(files, here), incoming, here);
            }
        } catch (IOException e) {
            // Cut, cancelled, changed meanwhile: quietly, the next round tries again
            log.debug("Update copy stopped: " + e); //$NON-NLS-1$
            result = CANCELLED;
        } finally {
            UpdateFiles.deleteTree(incoming);
        }
        if (result.outcome() == FileOutcome.READY) {
            return;
        }
        if (result.outcome() != FileOutcome.CANCELLED) {
            // A file that says another version than its name
            UpdateStep step = result.step() != null ? result.step()
                : result.outcome() == FileOutcome.OTHER_FILE ? UpdateStep.PRODUCT : UpdateStep.VERSION;
            log.warn("Update " + version + " did not pass the check: " + step); //$NON-NLS-1$ //$NON-NLS-2$
            failedNow(version, step);
            if (!keepReady()) {
                publish(Phase.FAILED, version, null, step, 0);
            }
        } else if (!keepReady()) {
            publish(Phase.IDLE, null, null, null, 0);
        }
    }

    /**
     * Whether this PC still waits before it copies the version: until a time within {@link #FOLDER_SPREAD_MS} after it saw the
     * version first, kept over starts.
     */
    private boolean waitsForTurn(@NotNull String version) {
        long now = clock.getAsLong();
        UpdatePrefs.Waiting waiting = prefs.waiting;
        // (a time further away comes from a clock that was set back)
        if (waiting == null || !waiting.version().equals(version) || waiting.copyAt() - now > FOLDER_SPREAD_MS) {
            waiting = new UpdatePrefs.Waiting(version, now + ThreadLocalRandom.current().nextLong(FOLDER_SPREAD_MS));
            prefs.waiting = waiting;
            prefs.write();
        }
        return now < waiting.copyAt();
    }

    private void receive(@NotNull UpdateEntry entry, @NotNull List<UpdateEntry> entries, @NotNull UpdateTarget here)
        throws InterruptedException {
        publish(Phase.DOWNLOADING, entry.version(), entry.notesUrl(), null, 0);
        Path versionFolder = folder.resolve(entry.version());
        Path file = versionFolder.resolve(entry.file());
        UpdateVerifier.Verdict verdict = null;
        try {
            // Received at an earlier start: checked again, not received again
            if (Files.isRegularFile(file)) {
                verdict = verifier.verify(file, entry);
            }
            if (verdict == null || !verdict.ok()) {
                cancelled = false;
                long startedAt = clock.getAsLong();
                detail = new Detail(startedAt, 0, entry.size(), null);
                file = http.download(entry, versionFolder, bytes -> {
                    detail = new Detail(startedAt, bytes, entry.size(), null);
                    int progress = (int) (bytes * 100 / entry.size());
                    if (progress != state.progress()) {
                        publish(Phase.DOWNLOADING, entry.version(), entry.notesUrl(), null, progress);
                    }
                }, () -> cancelled || stopped);
                detail = new Detail(startedAt, entry.size(), entry.size(), clock.getAsLong() - startedAt);
                verdict = verifier.verify(file, entry);
            } else {
                // Received at an earlier start: its time is not known
                detail = new Detail(null, entry.size(), entry.size(), null);
            }
        } catch (IOException e) {
            // Offline, cut, cancelled: quietly, the next round tries again
            log.debug("Update download stopped: " + e.getMessage()); //$NON-NLS-1$
            if (!keepReady()) {
                publish(Phase.IDLE, null, null, null, 0);
            }
            return;
        }
        if (!verdict.ok()) {
            log.warn("Update " + entry.version() + " did not pass the check: " + verdict.step()); //$NON-NLS-1$ //$NON-NLS-2$
            UpdateFiles.deleteTree(versionFolder);
            failedNow(entry.version(), verdict.step());
            if (!keepReady()) {
                publish(Phase.FAILED, entry.version(), entry.notesUrl(), verdict.step(), 0);
            }
            return;
        }
        ready = new Ready(entry, file, verdict.app(), false);
        if (prefs.failed != null) {
            prefs.failed = null;
            prefs.write();
        }
        keepPrevious(UpdateFeed.current(entries, here), here, true);
        removeOtherVersions(entry.version());
        publish(Phase.READY, entry.version(), entry.notesUrl(), null, 100);
    }

    private void releaseChecking() {
        synchronized (checkLock) {
            checkingThread = null;
            checkingFile = false;
        }
    }

    /**
     * Takes the update from a file the user picked, without the list: a copy of it goes through the checks of this place, and
     * is then ready like a received version. The picked file is only read. A check or download that runs is stopped and
     * starts again after this. Blocks; call it off the UI thread.
     *
     * @param stop polled; true ends this without a change
     * @throws IOException the file could not be read, or not copied
     */
    @NotNull
    public FileResult receiveFile(@NotNull Path source, @NotNull BooleanSupplier stop) throws IOException {
        AtomicBoolean begun = new AtomicBoolean();
        AtomicBoolean ended = new AtomicBoolean();
        boolean checkStopped = stopChecking(false);
        Future<FileResult> taken;
        try {
            taken = executor.submit(() -> {
                try {
                    return begun.compareAndSet(false, true) ? takeFile(source, ended::get) : CANCELLED;
                } finally {
                    cancelled = false;
                    if (checkStopped && prefs.enabled && !stopped) {
                        schedule(FIRST_CHECK_MS);
                    }
                }
            });
        } catch (RejectedExecutionException e) {
            // (Chromite ends)
            return CANCELLED;
        }
        boolean interrupted = false;
        try {
            while (true) {
                try {
                    return taken.get(CANCEL_POLL_MS, TimeUnit.MILLISECONDS);
                } catch (TimeoutException e) {
                    if (!ended.get() && (stop.getAsBoolean() || stopped)) {
                        ended.set(true);
                        if (begun.compareAndSet(false, true)) {
                            // Still behind a check that could not be stopped at once
                            return CANCELLED;
                        }
                        stopChecking(true);
                    }
                } catch (InterruptedException e) {
                    // The user's cancel, too: the file is let go before this returns
                    interrupted = true;
                    ended.set(true);
                    if (begun.compareAndSet(false, true)) {
                        return CANCELLED;
                    }
                    stopChecking(true);
                } catch (CancellationException e) {
                    return CANCELLED;
                } catch (ExecutionException e) {
                    if (e.getCause() instanceof IOException io) {
                        throw io;
                    }
                    throw new IOException(e.getCause());
                }
            }
        } finally {
            if (interrupted) {
                Thread.currentThread().interrupt();
            }
        }
    }

    /**
     * Interrupts a running check and its download, or the check of a picked file.
     *
     * @return whether there was one
     */
    private boolean stopChecking(boolean file) {
        synchronized (checkLock) {
            Thread thread = checkingThread;
            if (thread == null || checkingFile != file) {
                return false;
            }
            cancelled = true;
            thread.interrupt();
            return true;
        }
    }

    /**
     * {@link #receiveFile} on the updater's thread.
     */
    @NotNull
    private FileResult takeFile(@NotNull Path source, @NotNull BooleanSupplier ended) throws IOException {
        UpdateTarget here = place.target();
        if (place.mode() != UpdatePlace.Mode.APPLY || here == null) {
            throw new IOException("This copy of Chromite is not updated in place"); //$NON-NLS-1$
        }
        synchronized (checkLock) {
            checkingThread = Thread.currentThread();
            checkingFile = true;
        }
        if (state.phase() == Phase.DOWNLOADING && !keepReady()) {
            publish(Phase.IDLE, null, null, null, 0);
        }
        Path incoming = folder.resolve(INCOMING_FOLDER);
        try {
            FileResult result = takeFile(source, incoming, here, () -> stopped || ended.getAsBoolean());
            if (result.step() != null) {
                log.warn("Update file " + result.version() + " did not pass the check: " + result.step()); //$NON-NLS-1$ //$NON-NLS-2$
            }
            return result;
        } catch (InterruptedException e) {
            return CANCELLED;
        } catch (IOException e) {
            if (stopped || ended.getAsBoolean()) {
                return CANCELLED;
            }
            throw e;
        } finally {
            releaseChecking();
            UpdateFiles.deleteTree(incoming);
        }
    }

    @NotNull
    private FileResult takeFile(@NotNull Path source, @NotNull Path incoming, @NotNull UpdateTarget here, @NotNull BooleanSupplier ended)
        throws IOException, InterruptedException {
        // (not the folder's: a dead share does not stop a file from another place)
        UpdateReader reader = new UpdateReader();
        // Before the copy, which takes its time: what it claims is enough to refuse it
        FileResult refused = compare(reader.read(FILE_READ_TIMEOUT, ended, bytes -> { }, progress -> verifier.claimedVersion(source)), here);
        if (refused != null) {
            return refused;
        }
        UpdateFiles.deleteTree(incoming);
        Path copy = nextCopy(incoming);
        String sha256 = copyFrom(reader, source, copy, bytes -> { }, ended);
        return takeCopy(copy, sha256, null, null, incoming, here, ended, true);
    }

    /**
     * The version received at an earlier start: checked again, not copied again. Null when there is none that passes.
     */
    @Nullable
    private FileResult takeReceived(@NotNull String version, @NotNull UpdateTarget here) throws IOException, InterruptedException {
        Path versionFolder = folder.resolve(version);
        Path file = versionFolder.resolve(String.valueOf(UpdateFeed.expectedFileName(version, here.arch(), here.kind())));
        if (!Files.isRegularFile(file)) {
            return null;
        }
        UpdateEntry entry = newEntry(file, version, UpdateVerifier.sha256Of(file), here);
        UpdateVerifier.Verdict verdict = version.equals(verifier.claimedVersion(file)) ? verifier.verify(file, entry) : null;
        if (verdict == null || !verdict.ok()) {
            UpdateFiles.deleteTree(versionFolder);
            return null;
        }
        detail = new Detail(null, entry.size(), entry.size(), null);
        keepPrevious(null, here, false);
        ready = new Ready(entry, file, verdict.app(), false);
        removeOtherVersions(version);
        publishReady();
        return new FileResult(FileOutcome.READY, version, null);
    }

    /**
     * Takes the version found in the company's folder: as a picked file, from its copy.
     *
     * @param current the version in use in that folder, null when it is not there
     */
    @NotNull
    private FileResult takeFound(
        @NotNull UpdateFolder.Found found,
        @Nullable UpdateFolder.Found current,
        @NotNull Path incoming,
        @NotNull UpdateTarget here
    ) throws IOException, InterruptedException {
        BooleanSupplier ended = () -> cancelled || stopped;
        UpdateFiles.deleteTree(incoming);
        Path copy = nextCopy(incoming);
        long startedAt = clock.getAsLong();
        detail = new Detail(startedAt, 0, found.size(), null);
        String sha256 = copyFound(found, copy, bytes -> {
            detail = new Detail(startedAt, bytes, found.size(), null);
            int progress = (int) (bytes * 100 / found.size());
            if (progress != state.progress()) {
                publish(Phase.DOWNLOADING, found.version(), null, null, progress);
            }
        }, ended);
        detail = new Detail(startedAt, found.size(), found.size(), clock.getAsLong() - startedAt);
        return takeCopy(copy, sha256, found.version(), current, incoming, here, ended, false);
    }

    /**
     * Copies a file of the company's folder; not one that changed meanwhile (the administrator still writes it).
     */
    @NotNull
    private String copyFound(
        @NotNull UpdateFolder.Found found,
        @NotNull Path copy,
        @NotNull LongConsumer received,
        @NotNull BooleanSupplier ended
    ) throws IOException, InterruptedException {
        String sha256 = copyFrom(folderReader, found.file(), copy, received, ended);
        UpdateFolder.Found after = folderReader.read(FOLDER_LIST_TIMEOUT, ended, bytes -> { },
            progress -> UpdateFolder.read(found.version(), found.file()));
        if (!found.equals(after) || Files.size(copy) != found.size()) {
            throw new IOException("The file changed while it was copied"); //$NON-NLS-1$
        }
        return sha256;
    }

    /**
     * The installer of the version in use for a rollback ({@link #keepPrevious}), when this PC has none and the company's folder has it.
     */
    private void keepCurrent(
        @Nullable UpdateFolder.Found current,
        @NotNull UpdateTarget here,
        @NotNull BooleanSupplier ended
    ) throws InterruptedException {
        if (current == null || previous != null || !UpdateTarget.PLATFORM_WINDOWS.equals(here.platform())) {
            return;
        }
        String name = current.file().getFileName().toString();
        Path previousFolder = folder.resolve(PREVIOUS_FOLDER).resolve(here.version());
        Path file = previousFolder.resolve(name);
        if (Files.exists(file) || Files.exists(folder.resolve(here.version()).resolve(name))) {
            return;
        }
        Path copy = previousFolder.resolve(name + UpdateHttp.PART);
        try {
            Files.createDirectories(previousFolder);
            copyFound(current, copy, bytes -> { }, ended);
            if (here.version().equals(verifier.claimedVersion(copy))) {
                Files.move(copy, file);
                return;
            }
        } catch (IOException e) {
            log.debug("Previous installer not copied: " + e); //$NON-NLS-1$
        }
        UpdateFiles.delete(copy);
        UpdateFiles.delete(previousFolder);
    }

    /**
     * A name for a copy. Never one used before: a read given up can still hold its file.
     */
    @NotNull
    private Path nextCopy(@NotNull Path incoming) throws IOException {
        Files.createDirectories(incoming);
        return incoming.resolve(INCOMING_FILE + ++copies + UpdateHttp.PART);
    }

    @NotNull
    private static String copyFrom(
        @NotNull UpdateReader reader,
        @NotNull Path source,
        @NotNull Path copy,
        @NotNull LongConsumer received,
        @NotNull BooleanSupplier ended
    ) throws IOException, InterruptedException {
        return reader.read(FILE_READ_TIMEOUT, ended, received, progress -> {
            String sha256 = UpdateFiles.copy(source, copy, UpdateFeed.MAX_FILE_BYTES, progress::received, progress::isGivenUp);
            if (sha256 == null) {
                UpdateFiles.delete(copy);
                throw new IOException("Cancelled"); //$NON-NLS-1$
            }
            return sha256;
        });
    }

    /**
     * Checks a copy in {@code incoming}, and makes it the version that is ready. Only the copy counts, whatever its source is now.
     *
     * @param expected the version the name of the source says, null when that name can be anything
     * @param current  the version in use in the company's folder, null when it is not there
     * @param picked   the user picked the file
     */
    @NotNull
    private FileResult takeCopy(
        @NotNull Path copy,
        @NotNull String sha256,
        @Nullable String expected,
        @Nullable UpdateFolder.Found current,
        @NotNull Path incoming,
        @NotNull UpdateTarget here,
        @NotNull BooleanSupplier ended,
        boolean picked
    ) throws IOException, InterruptedException {
        String version = verifier.claimedVersion(copy);
        FileResult refused = compare(version, here);
        if (refused != null) {
            return refused;
        }
        if (expected != null && !expected.equals(version)) {
            return new FileResult(FileOutcome.REFUSED, version, UpdateStep.VERSION);
        }
        String name = UpdateFeed.expectedFileName(version, here.arch(), here.kind());
        if (name == null) {
            return new FileResult(FileOutcome.OTHER_FILE, null, null);
        }
        Path file = Files.move(copy, incoming.resolve(name));
        UpdateEntry entry = newEntry(file, version, sha256, here);
        UpdateVerifier.Verdict verdict = verifier.verify(file, entry);
        if (ended.getAsBoolean()) {
            return CANCELLED;
        }
        if (!verdict.ok()) {
            return new FileResult(FileOutcome.REFUSED, version, verdict.step());
        }
        keepCurrent(current, here, ended);
        keepPrevious(null, here, false);
        Ready waiting = ready;
        if (waiting != null && waiting.entry().version().equals(version)) {
            ready = new Ready(waiting.entry(), waiting.file(), waiting.app(), picked);
        } else {
            Path versionFolder = folder.resolve(version);
            UpdateFiles.deleteTree(versionFolder);
            Files.createDirectories(versionFolder);
            try (DirectoryStream<Path> children = Files.newDirectoryStream(incoming)) {
                for (Path child : children) {
                    Files.move(child, versionFolder.resolve(child.getFileName()), StandardCopyOption.REPLACE_EXISTING);
                }
            }
            ready = new Ready(entry, versionFolder.resolve(name),
                verdict.app() == null ? null : versionFolder.resolve(incoming.relativize(verdict.app())), picked);
            if (picked) {
                detail = new Detail(null, entry.size(), entry.size(), null);
            }
            removeOtherVersions(version);
        }
        // The user asks for this version again
        if (picked && version.equals(failedInstallVersion)) {
            failedInstallVersion = null;
        }
        publishReady();
        return new FileResult(FileOutcome.READY, version, null);
    }

    /**
     * Tells that the version in {@link #ready} passed its checks.
     */
    private void publishReady() {
        if (prefs.failed != null) {
            prefs.failed = null;
            prefs.write();
        }
        publish(Phase.READY, ready.entry().version(), ready.entry().notesUrl(), null, 100);
    }

    /**
     * Why a file that claims {@code version} (null: not an update file) is not taken; null when it is above the version in use and
     * not below the one that is ready.
     */
    @Nullable
    private FileResult compare(@Nullable String version, @NotNull UpdateTarget here) {
        Integer order = UpdateVersion.compare(version, here.version());
        if (order == null) {
            return new FileResult(FileOutcome.OTHER_FILE, null, null);
        }
        if (order <= 0) {
            return new FileResult(order == 0 ? FileOutcome.SAME_VERSION : FileOutcome.OLDER_VERSION, version, null);
        }
        Ready waiting = ready;
        return waiting != null && UpdateVersion.isNewer(waiting.entry().version(), version)
            ? new FileResult(FileOutcome.BELOW_READY, version, null) : null;
    }

    /**
     * The installer of the version installed now, for a rollback: once, with the same checks (Windows; the macOS
     * helper keeps the replaced bundle instead). It is the one this updater installed that version with, otherwise it is
     * received. A failure only means a rollback has to fetch it from the site.
     *
     * @param listed  the version in the list, null when it is not there or the list was not read
     * @param receive false to contact nothing
     */
    private void keepPrevious(@Nullable UpdateEntry listed, @NotNull UpdateTarget here, boolean receive) throws InterruptedException {
        String name = UpdateFeed.expectedFileName(here.version(), here.arch(), here.kind());
        if (previous != null || name == null || !UpdateTarget.PLATFORM_WINDOWS.equals(here.platform())) {
            return;
        }
        Path previousFolder = folder.resolve(PREVIOUS_FOLDER).resolve(here.version());
        Path file = previousFolder.resolve(name);
        try {
            Path installed = folder.resolve(here.version()).resolve(name);
            if (Files.isRegularFile(installed) && !Files.exists(file)) {
                Files.createDirectories(previousFolder);
                Files.move(installed, file);
            }
            if (Files.isRegularFile(file)) {
                UpdateEntry entry = listed != null ? listed : newEntry(file, here.version(), UpdateVerifier.sha256Of(file), here);
                if (verifier.verify(file, entry).ok()) {
                    previous = entry;
                    removeLeftovers();
                    return;
                }
            }
            if (!receive || listed == null) {
                UpdateFiles.deleteTree(previousFolder);
                return;
            }
            file = http.download(listed, previousFolder, bytes -> { }, () -> cancelled || stopped);
            if (!verifier.verify(file, listed).ok()) {
                UpdateFiles.deleteTree(previousFolder);
                return;
            }
            previous = listed;
            removeLeftovers();
        } catch (IOException e) {
            log.debug("Previous installer not kept: " + e.getMessage()); //$NON-NLS-1$
        }
    }

    /**
     * The entry of a file that no list describes.
     */
    @NotNull
    private UpdateEntry newEntry(@NotNull Path file, @NotNull String version, @NotNull String sha256, @NotNull UpdateTarget here)
        throws IOException {
        String name = file.getFileName().toString();
        return new UpdateEntry(name, version, here.arch(), here.kind(), here.platform(), Files.size(file), sha256,
            URI.create(UpdateFeed.originText(getOrigin()) + UpdateFeed.DOWNLOADS_PATH + name), null, null);
    }

    /**
     * Removes what the updates before left: the installers kept for a rollback and the bundles put aside ({@code before-*}), all
     * but the newest one up to the version in use, and unfinished files. Not while an update is under way ({@link UpdateRun#isBusy}),
     * and only what this updater names so: anything else in a folder keeps the folder.
     */
    private void removeLeftovers() {
        UpdateTarget here = place.target();
        if (stopped || here == null || place.mode() != UpdatePlace.Mode.APPLY || runs.isBusy(clock.getAsLong())) {
            return;
        }
        Path installers = folder.resolve(PREVIOUS_FOLDER);
        removeOlderThanNewest(installers, "", here, v -> installerNames(v, here)); //$NON-NLS-1$
        removeOlderThanNewest(folder, ASIDE_PREFIX, here, v -> namesIn(folder.resolve(ASIDE_PREFIX + v), APP_SUFFIX));
        for (String version : versionsIn(folder, "")) { //$NON-NLS-1$
            removeOldPart(folder.resolve(version).resolve(installerPart(version, here)));
        }
        for (String version : versionsIn(installers, "")) { //$NON-NLS-1$
            removeOldPart(installers.resolve(version).resolve(installerPart(version, here)));
        }
        for (String name : namesIn(folder, UpdateHttp.PART)) {
            if (STATE_PART.matcher(name).matches()) {
                removeOldPart(folder.resolve(name));
            }
        }
    }

    /**
     * Of the folders {@code <prefix><version>} up to the version in use, all but the newest.
     */
    private static void removeOlderThanNewest(
        @NotNull Path parent,
        @NotNull String prefix,
        @NotNull UpdateTarget here,
        @NotNull Function<String, List<String>> names
    ) {
        String newest = null;
        List<String> versions = versionsIn(parent, prefix);
        for (String version : versions) {
            if (!UpdateVersion.isNewer(version, here.version()) && (newest == null || UpdateVersion.isNewer(version, newest))) {
                newest = version;
            }
        }
        for (String version : versions) {
            if (newest != null && UpdateVersion.isNewer(newest, version)) {
                removeOwn(parent.resolve(prefix + version), names.apply(version));
            }
        }
    }

    /**
     * The versions of the folders {@code <prefix><version>} in {@code parent}; links are left out.
     */
    @NotNull
    private static List<String> versionsIn(@NotNull Path parent, @NotNull String prefix) {
        if (!UpdateFiles.isRealFolder(parent)) {
            return List.of();
        }
        return namesIn(parent, "").stream() //$NON-NLS-1$
            .filter(n -> n.startsWith(prefix) && UpdateVersion.isValid(n.substring(prefix.length())) && UpdateFiles.isRealFolder(parent.resolve(n)))
            .map(n -> n.substring(prefix.length())).toList();
    }

    @NotNull
    private static List<String> namesIn(@NotNull Path parent, @NotNull String suffix) {
        try (Stream<Path> children = Files.list(parent)) {
            return children.map(p -> p.getFileName().toString()).filter(n -> n.endsWith(suffix)).toList();
        } catch (IOException e) {
            return List.of();
        }
    }

    /**
     * The names of the installer of {@code version} in its folder, whole and while it is received.
     */
    @NotNull
    private static List<String> installerNames(@NotNull String version, @NotNull UpdateTarget here) {
        return List.of(UpdateFeed.expectedFileName(version, here.arch(), here.kind()), installerPart(version, here));
    }

    @NotNull
    private static String installerPart(@NotNull String version, @NotNull UpdateTarget here) {
        return UpdateFeed.expectedFileName(version, here.arch(), here.kind()) + UpdateHttp.PART;
    }

    /**
     * Removes {@code names} in {@code parent}, and {@code parent} when nothing else is in it.
     */
    private static void removeOwn(@NotNull Path parent, @NotNull List<String> names) {
        for (String name : names) {
            UpdateFiles.deleteTree(parent.resolve(name));
        }
        UpdateFiles.delete(parent);
        log.debug("Removed from the updates folder: " + parent.getFileName()); //$NON-NLS-1$
    }

    private void removeOldPart(@NotNull Path part) {
        try {
            if (Files.isRegularFile(part, LinkOption.NOFOLLOW_LINKS)
                && clock.getAsLong() - Files.getLastModifiedTime(part).toMillis() > OLD_PART_MS) {
                UpdateFiles.delete(part);
            }
        } catch (IOException ignored) {
            // (left for the next time)
        }
    }

    /**
     * Removes the received files of other versions (a version superseded by a newer one). The installer kept for a
     * rollback ({@code previous/}) and the bundles put aside ({@code before-*}) stay ({@link #removeLeftovers}).
     */
    private void removeOtherVersions(@NotNull String keep) {
        try (Stream<Path> children = Files.list(folder)) {
            children.filter(p -> Files.isDirectory(p) && UpdateVersion.isValid(p.getFileName().toString())
                    && !p.getFileName().toString().equals(keep))
                .forEach(UpdateFiles::deleteTree);
        } catch (IOException ignored) {
            // (left for the next time)
        }
    }

    /**
     * A version received and checked stays what is shown (it is still applied at the end) while a newer one is cut,
     * fails its check or waits for its day.
     */
    private boolean keepReady() {
        if (ready == null) {
            return false;
        }
        UpdateEntry e = ready.entry();
        if (state.phase() != Phase.READY || !e.version().equals(state.version())) {
            publish(Phase.READY, e.version(), e.notesUrl(), null, 100);
        }
        return true;
    }

    private void failedNow(@NotNull String version, @Nullable UpdateStep step) {
        // The same version failing again stays dismissed
        boolean dismissed = prefs.failed != null && prefs.failed.version().equals(version) && prefs.failed.dismissed();
        prefs.failed = new UpdatePrefs.Failure(version, clock.getAsLong(), step, dismissed);
        prefs.write();
    }

    /**
     * Applies a checked update when Chromite ends: called after the normal exit path (unsaved editors, open
     * transactions) has finished, on the exiting thread. Checks the file once more, writes the record of the update,
     * then starts the copy of the app ([Restart now] on Windows) or the helper, and stops the updater. Without an update,
     * [Restart now] still starts Chromite again. A check or download that still runs is stopped, not waited for (at most
     * {@value #EXIT_BUSY_SECONDS} s); its version is then not applied at this end.
     *
     * @param restart the user chose [Restart now]
     * @param window  the update window ([Restart now] shows it while the file is checked again)
     */
    public void applyAtExit(boolean restart, @Nullable ExitWindow window) {
        long endAt = clock.getAsLong();
        stopped = true;
        cancelled = true;
        UpdatePlace here = place;
        State shown = state;
        String from = here.target() != null ? here.target().version() : null;
        boolean showing = restart && window != null && from != null && here.mode() == UpdatePlace.Mode.APPLY
            && shown.phase() == Phase.READY && shown.version() != null;
        if (showing) {
            window.checking(from, shown.version(), endAt, detail.receivedMs());
        }
        Ready plan = null;
        // A check or download in flight is cancelled, never waited for: without a network it waits for its time limit or
        // longer (a name that does not resolve), and the process, which has no window any more, keeps the installation
        // in use (app change #96). Only the final check of a received file is waited for.
        synchronized (checkLock) {
            Thread checking = checkingThread;
            if (checking != null) {
                checking.interrupt();
            }
        }
        CountDownLatch started = new CountDownLatch(1);
        try {
            Future<Ready> checked = executor.submit(() -> {
                started.countDown();
                return toApply(restart);
            });
            if (started.await(EXIT_BUSY_SECONDS, TimeUnit.SECONDS)) {
                plan = checked.get(EXIT_CHECK_SECONDS, TimeUnit.SECONDS);
            } else {
                log.warn("Update not applied: the updater did not stop within " + EXIT_BUSY_SECONDS + " s"); //$NON-NLS-1$ //$NON-NLS-2$
            }
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        } catch (ExecutionException | TimeoutException | RuntimeException e) {
            log.warn("Update not applied: " + e.getMessage()); //$NON-NLS-1$
        } finally {
            executor.shutdownNow();
        }
        long checkEndAt = clock.getAsLong();
        try {
            if (here.home() == null || (plan == null && !restart)) {
                return;
            }
            boolean windows = here.target() != null && UpdateTarget.PLATFORM_WINDOWS.equals(here.target().platform());
            UpdateRun.Record record = plan != null && from != null ? newRecord(plan, from, restart, endAt, checkEndAt, windows) : null;
            if (record != null && window != null) {
                window.describe(record);
            }
            if (windows) {
                if (record != null && showing) {
                    window.checked(checkEndAt);
                    if (handOver(window, plan, record, here)) {
                        return;
                    }
                }
                writeRecord(record);
                UpdateApplier.startWindowsHelper(folder, plan != null ? plan.file() : null, plan != null ? plan.entry().sha256() : null,
                    plan != null ? plan.entry().version() : null, restart ? here.launcher() : null, here.test() != null, here.allUsers());
            } else {
                writeRecord(record);
                Path app = here.home();
                Path aside = folder.resolve(ASIDE_PREFIX + (plan != null ? plan.entry().version() : "restart")).resolve(app.getFileName()); //$NON-NLS-1$
                Path next = plan != null && here.test() == null ? plan.app() : null;
                UpdateApplier.startMacHelper(folder, app, next, UpdateApplier.macTarget(app, next), aside,
                    plan != null ? plan.entry().version() : null, restart);
            }
            log.debug("Update helper started" + (plan != null ? " for " + plan.entry().version() : "")); //$NON-NLS-1$ //$NON-NLS-2$ //$NON-NLS-3$
        } catch (IOException | RuntimeException e) {
            log.warn("Update helper not started: " + e.getMessage()); //$NON-NLS-1$
        } finally {
            if (showing) {
                window.close();
            }
        }
    }

    /**
     * The record of the update applied now: [Restart now] counts from its press, a plain close from the new version's
     * first start.
     */
    @NotNull
    private UpdateRun.Record newRecord(@NotNull Ready plan, @NotNull String from, boolean restart, long endAt, long checkEndAt,
                                       boolean windows) {
        UpdateRun.Record r = new UpdateRun.Record();
        r.from = from;
        r.to = plan.entry().version();
        if (restart) {
            r.restartAt = endAt;
            r.downloadMs = detail.receivedMs();
            r.checkEndAt = checkEndAt;
        } else {
            r.quitAt = endAt;
        }
        r.language = Locale.getDefault().getLanguage();
        r.downloadPage = getOrigin() + "/"; //$NON-NLS-1$
        UpdateEntry back = previous;
        if (windows && back != null) {
            Path file = folder.resolve(PREVIOUS_FOLDER).resolve(back.version()).resolve(back.file());
            if (Files.isRegularFile(file)) {
                r.previous = new UpdateRun.Installer(back.version(), file, back.sha256());
            }
        }
        return r;
    }

    /**
     * Windows, [Restart now]: the copy of the app made by the window shows the installation and runs the installer as
     * its child. False when there is no copy, or it did not start: the helper applies the update as before.
     */
    private boolean handOver(@NotNull ExitWindow window, @NotNull Ready plan, @NotNull UpdateRun.Record r, @NotNull UpdatePlace here) {
        List<String> command = window.copyCommand();
        if (command == null || here.launcher() == null || here.home() == null) {
            return false;
        }
        try {
            r.installer = new UpdateRun.Installer(plan.entry().version(), plan.file().toAbsolutePath(), plan.entry().sha256());
            r.installDir = here.home().toString();
            r.launcher = here.launcher().toString();
            r.pid = ProcessHandle.current().pid();
            r.allUsers = here.allUsers() ? Boolean.TRUE : null;
            if (here.test() != null) {
                r.dryRun = true;
                r.testCode = here.test().installerCode();
            }
            runs.write(r);
            UpdateApplier.startWindowCopy(folder, command);
        } catch (IOException | RuntimeException e) {
            log.warn("The update window's copy did not start: " + e.getMessage()); //$NON-NLS-1$
            r.installer = null;
            r.installDir = null;
            r.launcher = null;
            r.pid = null;
            r.allUsers = null;
            r.dryRun = null;
            r.testCode = null;
            return false;
        }
        log.debug("Update " + r.to + " handed over to the update window's copy"); //$NON-NLS-1$ //$NON-NLS-2$
        window.handedOver(runs);
        return true;
    }

    private void writeRecord(@Nullable UpdateRun.Record record) {
        if (record == null) {
            return;
        }
        try {
            runs.write(record);
        } catch (IOException e) {
            // (the new version's first start then shows no window)
            log.debug("Update record not written: " + e.getMessage()); //$NON-NLS-1$
        }
    }

    /**
     * What the end applies: the checked file, checked ONCE MORE (it has not changed since), or nothing.
     */
    @Nullable
    private Ready toApply(boolean restart) throws InterruptedException {
        if (timer != null) {
            timer.cancel(false);
            timer = null;
        }
        if (ready == null || place.mode() != UpdatePlace.Mode.APPLY || (!restart && !isAppliedAtClose(ready))) {
            return null;
        }
        UpdateVerifier.Verdict again = verifier.verify(ready.file(), ready.entry());
        if (!again.ok()) {
            log.warn("Update " + ready.entry().version() + " changed since its check: " + again.step()); //$NON-NLS-1$ //$NON-NLS-2$
            UpdateFiles.deleteTree(folder.resolve(ready.entry().version()));
            failedNow(ready.entry().version(), again.step());
            ready = null;
            return null;
        }
        return again.app() != null ? new Ready(ready.entry(), ready.file(), again.app(), ready.picked()) : ready;
    }

    private void setChecking(boolean checking) {
        State s = state;
        state = new State(place.mode(), prefs.enabled, s.phase(), s.version(), s.notesUrl(), s.step(), s.progress(),
            s.dismissed(), s.lastCheck(), checking);
        fire();
    }

    private void lastCheck(@NotNull CheckResult result) {
        State s = state;
        state = new State(place.mode(), prefs.enabled, s.phase(), s.version(), s.notesUrl(), s.step(), s.progress(),
            s.dismissed(), result, s.checking());
        fire();
    }

    private void publish(@NotNull Phase phase, @Nullable String version, @Nullable String notesUrl, @Nullable UpdateStep step, int progress) {
        UpdatePrefs.Failure f = prefs.failed;
        boolean dismissed = phase == Phase.FAILED && f != null && f.dismissed() && f.version().equals(version);
        State s = state;
        state = new State(place.mode(), prefs.enabled, phase, version, notesUrl, step, progress, dismissed, s.lastCheck(), s.checking());
        fire();
    }

    private void fire() {
        State s = state;
        for (Listener listener : listeners) {
            try {
                listener.stateChanged(s);
            } catch (RuntimeException e) {
                log.debug(e);
            }
        }
    }
}
