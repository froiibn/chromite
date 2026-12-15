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

import org.jkiss.code.NotNull;
import org.jkiss.code.Nullable;
import com.seizia.chromite.Log;

import javax.swing.*;
import java.awt.Dialog;
import java.awt.Frame;
import java.awt.Window;
import java.nio.file.InvalidPathException;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Set;

/**
 * 시작할 때 받은 파일과 두 번째 실행이 넘긴 파일을 메인 창의 File &gt; Open 경로({@link MainFrame#openFiles})로 여는 곳.
 *
 * 설계:
 * <ul>
 *     <li>파일은 런처가 넘긴 애플리케이션 인수다. Swing 제품의 런처에는 SWT가 없어 {@code --launcher.openFile}과 SWT
 *     {@code OpenDocument} 이벤트가 없고, 옵션이 아닌 인수는 Equinox가 그대로 애플리케이션 인수({@code Platform.getApplicationArgs})로
 *     넘긴다. 그래서 파일 연결과 명령줄은 {@code Chromite.exe "<파일>"}이다. 인수는 경로로만 쓴다: {@code -}로 시작하는 인수는
 *     옵션이라 파일이 아니고, 값을 받는 런처·Equinox 옵션({@link #VALUE_OPTIONS})의 값도 파일이 아니다. 명령은 없다(결정 D13).</li>
 *     <li>File &gt; Switch Workspace의 다시 실행은 런처가 처음 받은 인수를 다시 붙이므로, 그 표시({@link #ARG_SWITCHED})가 있는 시작은
 *     파일을 열지 않는다. 그 파일은 처음 시작이 이미 열었다.</li>
 *     <li>열기는 메인 창이 있고 모달 대화상자가 없을 때만 한다. 시작할 때의 질문이나 끝내기의 질문(저장, 실행 중인 작업, 트랜잭션)이
 *     떠 있으면 그 뒤에 창이 생기지 않게 기다렸다가 열고, 그동안 메인 창이 닫히면(끝내기, 작업 영역 전환) 열지 않고 버린다.
 *     닫히는 앱을 되살리지 않기 위해서다.</li>
 *     <li>두 번째 실행의 요청({@link InstanceChannel})은 메인 창을 앞으로 가져온다(최소화돼 있으면 되돌림). 모달 대화상자가 떠 있으면
 *     그 대화상자도 앞으로.</li>
 *     <li>상태는 모두 EDT에서만 다룬다.</li>
 * </ul>
 *
 * 변경 이력:
 * - 2026-12-15 최초 작성 (앱 변경 402, SWT 이식 P36, docs/chromite/single-instance.md)
 */
final class StartFiles {

    private static final Log log = Log.getLog(StartFiles.class);

    /** At most this many files per start or request; the rest is dropped (logged): a malformed request cannot flood the window. */
    static final int MAX_FILES = 64;

    /**
     * Added to the exit data of File &gt; Switch Workspace ({@link WorkspaceSwitch#relaunch}): the launcher starts again with the
     * first start's arguments, whose files that start opened already.
     */
    static final String ARG_SWITCHED = "--chromite.switchedWorkspace"; //$NON-NLS-1$

    private static final String ARG_VMARGS = "-vmargs"; //$NON-NLS-1$

    /**
     * Options of the native launcher, the Equinox launcher, the framework and the runtime that take a value: the value is not a
     * file. Most are taken out before the application sees them; {@code -eclipse.keyring} and {@code -eclipse.password} are not
     * (the secure storage reads them from the application arguments).
     */
    private static final Set<String> VALUE_OPTIONS = Set.of(
        "-data", "-configuration", "-user", "-install", "-nl", "-os", "-ws", "-arch", "-vm", "-startup", "-launcher", "-name", //$NON-NLS-1$ //$NON-NLS-2$ //$NON-NLS-3$ //$NON-NLS-4$ //$NON-NLS-5$ //$NON-NLS-6$ //$NON-NLS-7$ //$NON-NLS-8$ //$NON-NLS-9$ //$NON-NLS-10$ //$NON-NLS-11$ //$NON-NLS-12$
        "-showsplash", "--launcher.library", "-exitdata", "-product", "-application", "-eclipse.keyring", "-eclipse.password", //$NON-NLS-1$ //$NON-NLS-2$ //$NON-NLS-3$ //$NON-NLS-4$ //$NON-NLS-5$ //$NON-NLS-6$ //$NON-NLS-7$
        "-keyring", "-password", "-plugincustomization"); //$NON-NLS-1$ //$NON-NLS-2$ //$NON-NLS-3$

    /** How often the queue looks again for the main window and for the end of a modal dialog. */
    private static final int RETRY_MS = 300;

    @Nullable
    private static MainFrame frame;
    private static boolean closed;
    private static final List<Path> pending = new ArrayList<>();
    @Nullable
    private static Timer retry;

    private StartFiles() {
    }

    /**
     * The files among the application arguments, as absolute paths in the order given (at most {@link #MAX_FILES}). Relative paths
     * are taken from the current folder. A name that is not a valid path on this system is left out (logged).
     */
    @NotNull
    static List<Path> fromArguments(@NotNull String[] args) {
        List<Path> files = new ArrayList<>();
        int skipped = 0;
        for (String arg : args) {
            if (ARG_SWITCHED.equals(arg)) {
                log.debug("Started again by File > Switch Workspace: the file arguments are not opened");
                return List.of();
            }
        }
        for (int i = 0; i < args.length; i++) {
            String arg = args[i];
            if (arg.startsWith("-")) { //$NON-NLS-1$
                if (arg.equalsIgnoreCase(ARG_VMARGS)) {
                    break;
                }
                if (VALUE_OPTIONS.contains(arg.toLowerCase(Locale.ROOT)) && i + 1 < args.length && !args[i + 1].startsWith("-")) { //$NON-NLS-1$
                    i++;
                }
                continue;
            }
            if (files.size() == MAX_FILES) {
                skipped++;
                continue;
            }
            try {
                files.add(Path.of(arg).toAbsolutePath().normalize());
            } catch (InvalidPathException e) {
                skipped++;
            }
        }
        if (!files.isEmpty() || skipped > 0) {
            log.debug("File arguments: " + files.size() + " to open, " + skipped + " left out");
        }
        return files;
    }

    /**
     * The main window is shown: the files given at start and those requested meanwhile open now, or when a startup question is
     * answered. Call in the EDT.
     */
    static void mainWindowOpened(@NotNull MainFrame mainFrame, @NotNull List<Path> files) {
        frame = mainFrame;
        add(files);
        openWhenReady();
    }

    /**
     * The main window closed (exit, switch workspace) or the application is stopped: nothing is opened any more. Call in the EDT.
     */
    static void mainWindowClosed() {
        closed = true;
        frame = null;
        if (!pending.isEmpty()) {
            log.debug("Main window closed: " + pending.size() + " requested files not opened");
            pending.clear();
        }
        stopRetry();
    }

    /**
     * A second start's request ({@link InstanceChannel}): the main window comes to the front and opens the files. Before the main
     * window is shown the files wait for it. Call in the EDT.
     *
     * @return false when the main window has closed: the application is ending and opens nothing
     */
    static boolean request(@NotNull List<Path> files) {
        if (closed) {
            return false;
        }
        add(files);
        MainFrame mainFrame = frame;
        if (mainFrame != null) {
            toFront(mainFrame);
            openWhenReady();
        }
        return true;
    }

    private static void add(@NotNull List<Path> files) {
        int room = MAX_FILES - pending.size();
        if (files.size() > room) {
            log.debug("Too many requested files: " + (files.size() - Math.max(room, 0)) + " not opened");
        }
        pending.addAll(files.subList(0, Math.max(0, Math.min(room, files.size()))));
    }

    /**
     * Opens the waiting files through File &gt; Open when no modal dialog is showing, else looks again shortly: a window opened
     * now would come up behind the question, and the question may be the exit's.
     */
    private static void openWhenReady() {
        MainFrame mainFrame = frame;
        if (pending.isEmpty() || mainFrame == null) {
            stopRetry();
            return;
        }
        if (!mainFrame.isDisplayable()) {
            mainWindowClosed();
            return;
        }
        if (findModalDialog() != null) {
            if (retry == null) {
                retry = new Timer(RETRY_MS, e -> openWhenReady());
                retry.start();
            }
            return;
        }
        stopRetry();
        List<Path> files = new ArrayList<>(pending);
        pending.clear();
        mainFrame.openFiles(files);
    }

    private static void stopRetry() {
        if (retry != null) {
            retry.stop();
            retry = null;
        }
    }

    /**
     * Restores the main window if it is minimised and brings it to the front, with the modal dialog it shows. Windows lets this
     * process take the foreground because the second start allowed it ({@link InstanceChannel#handOver}).
     */
    private static void toFront(@NotNull MainFrame mainFrame) {
        if (!mainFrame.isDisplayable()) {
            return;
        }
        int state = mainFrame.getExtendedState();
        if ((state & Frame.ICONIFIED) != 0) {
            mainFrame.setExtendedState(state & ~Frame.ICONIFIED);
        }
        mainFrame.toFront();
        Dialog dialog = findModalDialog();
        if (dialog != null) {
            dialog.toFront();
        } else {
            mainFrame.requestFocus();
        }
    }

    /**
     * The modal dialog showing last (the top one), or null.
     */
    @Nullable
    private static Dialog findModalDialog() {
        Dialog found = null;
        for (Window window : Window.getWindows()) {
            if (window instanceof Dialog dialog && dialog.isShowing() && dialog.isModal()) {
                found = dialog;
            }
        }
        return found;
    }
}
