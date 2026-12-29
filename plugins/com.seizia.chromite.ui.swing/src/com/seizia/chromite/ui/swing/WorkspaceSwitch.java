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

import com.seizia.chromite.ui.swing.internal.CoreMessages;
import org.eclipse.core.runtime.Platform;
import org.eclipse.equinox.app.IApplication;
import org.eclipse.equinox.app.IApplicationContext;
import org.eclipse.osgi.service.datalocation.Location;
import org.eclipse.osgi.util.NLS;
import org.jkiss.code.NotNull;
import org.jkiss.code.Nullable;
import com.seizia.chromite.Log;
import com.seizia.chromite.runtime.DBWorkbench;
import com.seizia.chromite.utils.GeneralUtils;
import com.seizia.chromite.utils.RuntimeUtils;
import org.jkiss.utils.CommonUtils;

import javax.swing.*;
import java.awt.Component;
import java.awt.event.KeyEvent;
import java.awt.event.WindowEvent;
import java.io.File;
import java.io.IOException;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.InvalidPathException;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;

/**
 * 작업 영역 전환(File &gt; Switch Workspace)과 최근 작업 영역 목록, 잠긴 작업 영역을 만났을 때 다른 작업 영역 고르기.
 *
 * 설계: 작업 영역은 Equinox 인스턴스 위치이고 한 프로세스에서 한 번만 정해진다. 그래서 전환은 SWT 제품
 * (Eclipse "Switch Workspace")처럼 고른 작업 영역으로 다시 시작하는 것이다.
 * <ul>
 *     <li>다시 시작은 Eclipse 런처의 다시 실행이다: 앱이 {@link IApplication#EXIT_RELAUNCH}를 돌려주고 종료 데이터
 *     ({@value IApplicationContext#EXIT_DATA_PROPERTY})에 {@code -data <폴더>}를 두면 런처가 처음 받은 인수 뒤에 이 인수를 붙여
 *     다시 실행한다(뒤의 {@code -data}가 이긴다). 업데이트의 [지금 다시 시작]은 모델 번들의 도우미가 인수 없이 런처를 다시
 *     실행하고, 개발 빌드에서는 꺼져 있으며, 받아 둔 업데이트를 설치하므로 작업 영역 전환에 쓸 수 없다.
 *     macOS에서는 앱이 {@link System#exit}로 끝나 런처가 다시 실행하지 못하므로({@link MacOSMainThread}) 명령을 두지 않는다.</li>
 *     <li>다시 시작은 메인 창의 끝내기 경로를 탄다(업데이트의 [지금 다시 시작]과 같은 방법): 저장하지 않은 쿼리 창, 실행 중인 작업,
 *     열린 트랜잭션(커밋 / 롤백 / 취소)을 끝낼 때와 똑같이 묻고, 취소하면 전환도 취소된다. "끝내시겠습니까?"는 묻지 않는다.</li>
 *     <li>최근 작업 영역은 SWT와 같은 파일, 데이터 폴더(ChromiteData)의 {@value #RECENT_FILE}(한 줄에 경로 하나, 첫 줄이 마지막에 쓴
 *     작업 영역, 최대 {@value #RECENT_MAX}개)에 둔다. 작업 영역 안이 아닌 까닭은 여러 작업 영역의 목록이기 때문이다.
 *     {@code -data}와 {@code CHROMITE_WORKSPACE} 없이 시작하면 SWT처럼 첫 줄의 작업 영역을 연다(폴더가 없으면 기본 작업 영역).
 *     첫 줄을 쓰는 것은 {@code -data} 없는 시작(잠근 작업 영역)과 {@link #relaunch}뿐이다. {@code -data}로만 연 작업 영역은 SWT처럼
 *     적지 않는다: 두 번째 실행이나 바로 가기 한 번이 다음의 보통 시작을 바꾸지 않게 하기 위해서다.</li>
 *     <li>작업 영역은 사용자가 고른 폴더 그대로다. 옮기거나 복사하거나 지우지 않는다. 아직 작업 영역이 아닌 폴더는 첫 시작처럼
 *     시작이 만든다({@code .metadata}, {@code General} 프로젝트, {@code QueryLibrary}).</li>
 *     <li>잠긴 작업 영역을 만나면 다른 작업 영역을 고르거나 끝낸다. "잠금 무시"는 두지 않는다(결정 D11: 두 프로세스가 한 작업 영역을
 *     쓰면 설정과 연결 파일이 서로 덮인다).</li>
 * </ul>
 *
 * 변경 이력:
 * - 2026-12-15 최초 작성 (앱 변경 394, SWT 이식 P35, docs/chromite/workspace-switch.md)
 * - 2026-12-15 {@code -data}로만 연 작업 영역은 최근 목록에 적지 않음(SWT와 같게, 앱 변경 394 검토)
 * - 2026-12-15 File &gt; Switch Workspace의 다시 실행은 종료 데이터에 {@link StartFiles#ARG_SWITCHED}를 붙임: 런처가 처음 인수(시작 파일)를
 *   다시 넘겨도 새 시작이 그 파일을 또 열지 않게 (앱 변경 402, SWT 이식 P36, docs/chromite/single-instance.md)
 * - 2026-12-29 Windows에서 경로에 빈칸 같은 글자가 있거나 네트워크 경로인 작업 영역이 다른 이름의 폴더에 열리던 것을 고침
 *   ({@link #lock}). 이미 그 폴더에 있는 기본 작업 영역은 계속 연다({@link #getDefaultWorkspace}, 작업 1222)
 * - 2026-12-29 경로에 {@code #}이 있는 폴더는 고르지 못하게 함: Equinox가 {@code #} 앞까지의 다른 폴더를 연다 (작업 1227)
 */
final class WorkspaceSwitch {

    private static final Log log = Log.getLog(WorkspaceSwitch.class);

    /** The recent workspaces in the data folder, the SWT product's file. */
    static final String RECENT_FILE = ".workspaces"; //$NON-NLS-1$
    /** As many as the SWT product kept (Eclipse ChooseWorkspaceData). */
    static final int RECENT_MAX = 10;

    private static final String CMD_DATA = "-data"; //$NON-NLS-1$
    private static final String PROP_LAUNCHER = "eclipse.launcher"; //$NON-NLS-1$

    /** The workspace the main window closed for, null for a plain exit. */
    @Nullable
    private static volatile Path requested;

    private WorkspaceSwitch() {
    }

    /**
     * Whether this process can start again in another workspace: started by the native launcher, which relaunches, and not on
     * macOS, where the application ends with {@link System#exit} before the launcher could.
     */
    static boolean isAvailable() {
        return !CommonUtils.isEmpty(System.getProperty(PROP_LAUNCHER)) && !RuntimeUtils.isMacOS();
    }

    /**
     * The recent workspaces, the last used first. Unreadable lines are skipped.
     *
     * @param dataFolder the data folder ({@code ChromiteData}), known before the platform exists
     */
    @NotNull
    static List<Path> getRecent(@NotNull Path dataFolder) {
        Path file = dataFolder.resolve(RECENT_FILE);
        List<Path> result = new ArrayList<>();
        if (!Files.isRegularFile(file)) {
            return result;
        }
        try {
            for (String line : Files.readAllLines(file, StandardCharsets.UTF_8)) {
                Path path = toPath(line);
                if (path != null && !result.contains(path) && result.size() < RECENT_MAX) {
                    result.add(path);
                }
            }
        } catch (IOException e) {
            log.debug("Recent workspaces not read: " + e.getMessage()); //$NON-NLS-1$
        }
        return result;
    }

    /**
     * Puts {@code workspace} first in the recent workspaces.
     */
    static void remember(@NotNull Path dataFolder, @NotNull Path workspace) {
        Path file = dataFolder.resolve(RECENT_FILE);
        Path path = workspace.toAbsolutePath().normalize();
        List<Path> recent = getRecent(dataFolder);
        recent.remove(path);
        recent.addFirst(path);
        while (recent.size() > RECENT_MAX) {
            recent.removeLast();
        }
        try {
            Files.createDirectories(file.getParent());
            Files.write(file, recent.stream().map(Path::toString).toList(), StandardCharsets.UTF_8);
        } catch (IOException e) {
            log.debug("Recent workspaces not written: " + e.getMessage()); //$NON-NLS-1$
        }
    }

    /**
     * The workspace a start without {@code -data} and without {@code CHROMITE_WORKSPACE} opens: the last used one, as in the SWT
     * product. Null for the default workspace (no record, or its folder is gone).
     *
     * @param dataFolder the data folder ({@code ChromiteData}); called before the platform exists
     */
    @Nullable
    static Path getStartWorkspace(@NotNull Path dataFolder) {
        if (!CommonUtils.isEmpty(System.getenv(RuntimeUtils.ENV_WORKSPACE_PATH))) {
            return null;
        }
        List<Path> recent = getRecent(dataFolder);
        return !recent.isEmpty() && Files.isDirectory(recent.getFirst()) ? recent.getFirst() : null;
    }

    /**
     * The default workspace a start opens: {@code workspace}, or on Windows the folder versions up to 26.5.0 used in its place
     * when that one holds a workspace. For a path with a space or another character a URL encodes, and for a network path,
     * they opened a folder of another name ({@link #getEncodedFolder}); the user's connections are there. Nothing is moved.
     *
     * @param workspace the default workspace or {@code CHROMITE_WORKSPACE}, not a recorded one: a record names the folder that
     *                  was open
     */
    @NotNull
    static Path getDefaultWorkspace(@NotNull Path workspace) {
        try {
            if (!isPlain(workspace) && WorkspaceLocationMigration.isChromiteWorkspace(getEncodedFolder(workspace))) {
                return getEncodedFolder(workspace);
            }
        } catch (IOException | InvalidPathException e) {
            log.debug("Default workspace not checked: " + e.getMessage()); //$NON-NLS-1$
        }
        return workspace;
    }

    /**
     * Sets {@code location} to {@code workspace} and locks it.
     *
     * @return whether this process has the lock
     */
    static boolean lock(@NotNull Location location, @NotNull Path workspace) throws IOException {
        if (!isPlain(workspace)) {
            createFolder(workspace);
        }
        return location.set(getLocation(workspace), true);
    }

    /**
     * Makes the folder of {@code workspace} that Equinox locks. Equinox would make it with {@link File#mkdirs}, which calls
     * itself without end for a network folder out of reach.
     */
    static void createFolder(@NotNull Path workspace) throws IOException {
        Files.createDirectories(GeneralUtils.getMetadataFolder(workspace));
    }

    /**
     * The URL that makes Equinox open {@code workspace} itself. Equinox takes the path of the URL as it is on Windows, so an
     * encoded URL names another folder there; on macOS and Linux it decodes the path.
     */
    @NotNull
    private static URL getLocation(@NotNull Path workspace) throws IOException {
        return isPlain(workspace) ? workspace.toUri().toURL() : workspace.toFile().toURL();
    }

    /**
     * Whether the encoded URL of {@code workspace} names the same folder for Equinox. A path with {@code #} counts as such
     * too: Equinox keeps only the part before it with either URL, so it stays as it was.
     */
    private static boolean isPlain(@NotNull Path workspace) throws IOException {
        return !RuntimeUtils.isWindows() || workspace.toString().indexOf('#') >= 0
            || getEncodedFolder(workspace).equals(workspace.toAbsolutePath());
    }

    /**
     * The folder Equinox makes of the encoded URL of {@code workspace} on Windows, which takes the path of the URL as it is:
     * {@code %20} stays, and a network path loses its server and is on the current drive.
     */
    @NotNull
    private static Path getEncodedFolder(@NotNull Path workspace) throws IOException {
        return Path.of(new File(workspace.toUri().toURL().getPath()).getPath()).toAbsolutePath();
    }

    /**
     * The workspace the main window closed for, or null.
     */
    @Nullable
    static Path getRequested() {
        return requested;
    }

    /**
     * Ends this run so that the launcher starts Chromite again in {@code workspace}. The value is the application's result.
     *
     * @param filesOpened this run opened its file arguments (File &gt; Switch Workspace): the launcher gives them to the new start
     *                    again, which must not open them a second time ({@link StartFiles#ARG_SWITCHED}). A start that ends at the
     *                    locked workspace's question opened nothing: the new start opens them.
     */
    @NotNull
    static Integer relaunch(@NotNull Path dataFolder, @NotNull Path workspace, boolean filesOpened) {
        // Also a start without the launcher's relaunch (or a later plain start) opens it
        remember(dataFolder, workspace);
        System.setProperty(IApplicationContext.EXIT_DATA_PROPERTY, CMD_DATA + '\n' + workspace + '\n'
            + (filesOpened ? StartFiles.ARG_SWITCHED + '\n' : "")); //$NON-NLS-1$
        log.debug("Starting again in workspace '" + workspace + "'"); //$NON-NLS-1$ //$NON-NLS-2$
        return IApplication.EXIT_RELAUNCH;
    }

    /**
     * Fills File &gt; Switch Workspace: the recent workspaces but the current one, then Other.
     */
    static void fillMenu(@NotNull JMenu menu, @NotNull JFrame frame) {
        menu.removeAll();
        Path current = getCurrent();
        int number = 0;
        for (Path workspace : getRecent(getDataFolder())) {
            if (workspace.equals(current)) {
                continue;
            }
            number++;
            JMenuItem item = new JMenuItem(number + " " + workspace); //$NON-NLS-1$
            if (number < 10) {
                item.setMnemonic(KeyEvent.VK_0 + number);
            }
            item.addActionListener(e -> switchTo(frame, workspace));
            menu.add(item);
        }
        if (number > 0) {
            menu.addSeparator();
        }
        JMenuItem other = new JMenuItem(CoreMessages.workspace_menu_other);
        other.addActionListener(e -> {
            Path chosen = chooseFolder(frame, current);
            if (chosen != null) {
                switchTo(frame, chosen);
            }
        });
        menu.add(other);
    }

    /**
     * Starts Chromite again in {@code workspace} through the main window's exit path (its questions; Cancel there keeps
     * everything). A workspace in use by another running Chromite is told and not switched to.
     */
    static void switchTo(@NotNull JFrame frame, @NotNull Path workspace) {
        Path target = workspace.toAbsolutePath().normalize();
        if (target.equals(getCurrent()) || !checkPath(frame, target)) {
            return;
        }
        if (isLocked(target)) {
            JOptionPane.showMessageDialog(frame,
                new Object[]{CoreMessages.app_cant_lock_title,
                    NLS.bind(CoreMessages.app_cant_lock_message, target, GeneralUtils.getProductName())},
                GeneralUtils.getProductName(), JOptionPane.WARNING_MESSAGE);
            return;
        }
        requested = target;
        frame.dispatchEvent(new WindowEvent(frame, WindowEvent.WINDOW_CLOSING));
        if (frame.isDisplayable()) {
            // The user cancelled a question of the exit path
            requested = null;
        }
    }

    /**
     * A folder for a workspace, or null. An existing folder or a new name the user typed (created by the start). A folder that
     * can't be a workspace is told and asked again.
     *
     * @param start where the chooser opens: its parent folder is shown
     */
    @Nullable
    static Path chooseFolder(@Nullable Component parent, @Nullable Path start) {
        JFileChooser chooser = new JFileChooser(start != null && start.getParent() != null ? start.getParent().toFile() : null);
        chooser.setDialogTitle(CoreMessages.workspace_choose_title);
        chooser.setFileSelectionMode(JFileChooser.DIRECTORIES_ONLY);
        chooser.setAcceptAllFileFilterUsed(false);
        while (chooser.showOpenDialog(parent) == JFileChooser.APPROVE_OPTION && chooser.getSelectedFile() != null) {
            Path folder = chooser.getSelectedFile().toPath().toAbsolutePath().normalize();
            if (checkPath(parent, folder)) {
                return folder;
            }
        }
        return null;
    }

    /**
     * Tells the user when Equinox would open another folder than {@code workspace}: it keeps only the part of the path before
     * a {@code #}, whatever URL it gets.
     */
    private static boolean checkPath(@Nullable Component parent, @NotNull Path workspace) {
        if (workspace.toString().indexOf('#') < 0) {
            return true;
        }
        JOptionPane.showMessageDialog(parent,
            new Object[]{CoreMessages.app_cant_open_title, NLS.bind(CoreMessages.workspace_path_hash, workspace)},
            GeneralUtils.getProductName(), JOptionPane.WARNING_MESSAGE);
        return false;
    }

    /**
     * Whether another process holds the workspace's lock, checked without taking it (no lock file is made).
     */
    static boolean isLocked(@NotNull Path workspace) {
        try {
            URL url = getLocation(workspace);
            Location location = Platform.getInstanceLocation().createLocation(null, url, false);
            location.set(url, false);
            return location.isLocked();
        } catch (Exception e) {
            log.debug("Workspace lock not checked: " + e.getMessage()); //$NON-NLS-1$
            return false;
        }
    }

    /**
     * The running workspace (the main window exists, so the platform does).
     */
    @NotNull
    private static Path getCurrent() {
        return DBWorkbench.getPlatform().getApplication().getWorkspacePath().toAbsolutePath().normalize();
    }

    @NotNull
    private static Path getDataFolder() {
        return DBWorkbench.getPlatform().getApplication().getGlobalDataPath();
    }

    @Nullable
    private static Path toPath(@NotNull String line) {
        if (line.isBlank()) {
            return null;
        }
        try {
            return Path.of(line.trim()).toAbsolutePath().normalize();
        } catch (InvalidPathException e) {
            return null;
        }
    }
}
