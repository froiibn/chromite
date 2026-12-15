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
import com.seizia.chromite.utils.GeneralUtils;

import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.file.DirectoryStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Properties;
import java.util.Set;
import java.util.stream.Stream;

/**
 * Help &gt; Reset Settings: the options and the window layout go back to their defaults at the next start, after a backup.
 *
 * 설계:
 * <ul>
 *     <li>명령은 작업 공간 {@code .metadata}에 표시 파일({@value #MARKER})만 쓴다. 실행 중인 앱은 설정 저장소와 창 배치를 메모리에 들고 있고
 *     끝날 때 다시 저장하므로, 파일은 다음 시작에서 설정 저장소를 만들기 전({@link ChromiteSwingApplication}, 작업 공간 잠금 뒤
 *     {@code initPreferences} 앞)에 바꾼다. 앱을 다시 띄우는 일반 경로가 없어(다시 시작은 업데이트 도우미만 함) 다음 시작으로 둔다.</li>
 *     <li>초기화하는 파일: {@code .metadata/.plugins/org.eclipse.core.runtime/.settings/com.seizia.chromite.*.prefs}(Chromite 번들의
 *     인스턴스 설정, 모델 설정도 제품 번들 노드에 있다)와 {@code .metadata/chromite-window-layout-*.xml}(도구 창 배치). 설정 파일은
 *     {@link #isKept}의 키만 남기고 다시 쓰며(남는 키가 없으면 지움), 배치 파일은 지운다. 연결({@code .chromite/data-sources*.json}),
 *     자격 증명, 스크립트, 쿼리 라이브러리 파일, 쿼리 기록, 쿼리 창 복원 파일, 드라이버·연결 유형·템플릿 같은 설정 파일, OS 보안 저장소는
 *     건드리지 않는다.</li>
 *     <li>남기는 키: 연결과 데이터가 기대는 값이다. 지우면 쿼리 라이브러리의 공유 루트가 사라지고, 예약 실행이 이 PC에서 멈추고, 드라이버 파일
 *     위치와 오프라인 모드(내려받지 않음)가 바뀐다. 기록 키는 기록 지우기({@link SupportCommands})가 따로 맡는다. 키 주인 클래스의 상수는
 *     {@code private}이라 설정 내보내기({@code SettingsTransferCommands.isExported})처럼 글자로 한곳에 주인 이름과 함께 적었다.</li>
 *     <li>백업 먼저: 바꿀 파일을 모두 {@code .metadata/}{@value #BACKUP_FOLDER}{@code /<시각>/}에 같은 상대 경로로 복사한 뒤에만 바꾼다.
 *     복사가 하나라도 실패하면 아무것도 바꾸지 않는다. 표시 파일은 성공·실패 모두 지운다(실패가 매 시작마다 되풀이되지 않게). 백업은
 *     최근 {@value #MAX_BACKUPS}개만 둔다. 되돌리기는 백업 폴더의 파일을 앱을 끈 채 같은 자리로 복사하는 것이다.</li>
 *     <li>IP 주소 선호({@link StartupIpPreferences})는 작업 공간을 잠그기 전에 설정 파일을 직접 읽으므로, 초기화한 그 시작에는 이전 값이
 *     쓰이고 다음 시작부터 기본값이다.</li>
 * </ul>
 *
 * 변경 이력:
 * - 2026-12-15 최초 작성 (앱 변경 388, docs/chromite/support-tools.md)
 */
final class SettingsReset {

    private static final Log log = Log.getLog(SettingsReset.class);

    private static final String MARKER = "chromite-reset-settings"; //$NON-NLS-1$
    static final String BACKUP_FOLDER = "chromite-reset-backups"; //$NON-NLS-1$
    private static final int MAX_BACKUPS = 10;
    // Eclipse instance preferences of the workspace, relative to .metadata
    private static final String PREFS_FOLDER = ".plugins/org.eclipse.core.runtime/.settings"; //$NON-NLS-1$
    private static final String PREFS_PREFIX = "com.seizia.chromite."; //$NON-NLS-1$
    private static final String PREFS_SUFFIX = ".prefs"; //$NON-NLS-1$
    // ToolWindowDocking.LAYOUT_FILE, all format versions
    private static final String LAYOUT_PREFIX = "chromite-window-layout-"; //$NON-NLS-1$
    private static final String LAYOUT_SUFFIX = ".xml"; //$NON-NLS-1$
    private static final DateTimeFormatter BACKUP_NAME = DateTimeFormatter.ofPattern("yyyyMMdd-HHmmss"); //$NON-NLS-1$

    /**
     * Keys that stay: the preference file format, and the values connections and data depend on. Owners: QueryLibrary
     * ({@code queryLibrary.roots}), RecentFiles, ConnectionHistory.
     */
    private static final Set<String> KEPT_KEYS = Set.of(
        "eclipse.preferences.version", //$NON-NLS-1$
        "queryLibrary.roots", //$NON-NLS-1$
        "sqlEditor.recentFiles", //$NON-NLS-1$
        "connectDialog.recentDrivers"); //$NON-NLS-1$
    /**
     * Key prefixes that stay. Owners: QueryLibraryState (last values, scheduled runs on this PC, alert state), TaskScheduler
     * (scheduled tasks on this PC), ConnectionHistory, ModelPreferences ({@code ui.drivers.*}: driver files folder, global
     * libraries, offline mode, sources; {@code ui.maven.*}: Maven repositories).
     */
    private static final List<String> KEPT_PREFIXES = List.of(
        "queryLibrary.lastValues.", //$NON-NLS-1$
        "queryLibrary.schedule.active.", //$NON-NLS-1$
        "queryLibrary.alert.", //$NON-NLS-1$
        "databaseTasks.schedule.active.", //$NON-NLS-1$
        "connectDialog.serverHistory.", //$NON-NLS-1$
        "ui.drivers.", //$NON-NLS-1$
        "ui.maven."); //$NON-NLS-1$

    private SettingsReset() {
    }

    /**
     * Whether a reset is scheduled for the next start (of the current workspace).
     */
    static boolean isScheduled() {
        return Files.exists(getMetadataFolder().resolve(MARKER));
    }

    static void schedule() throws IOException {
        Path marker = getMetadataFolder().resolve(MARKER);
        Files.createDirectories(marker.getParent());
        Files.writeString(marker, LocalDateTime.now().toString());
    }

    static void unschedule() throws IOException {
        Files.deleteIfExists(getMetadataFolder().resolve(MARKER));
    }

    /**
     * The folder the backups of the current workspace go to.
     */
    @NotNull
    static Path getBackupRoot() {
        return getMetadataFolder().resolve(BACKUP_FOLDER);
    }

    /**
     * Applies a scheduled reset. Called once at startup, after the workspace is locked and before anything reads its
     * preferences.
     *
     * @return null when no reset was scheduled
     */
    @Nullable
    static Result applyAtStart(@NotNull Path workspace) {
        Path metadata = GeneralUtils.getMetadataFolder(workspace);
        Path marker = metadata.resolve(MARKER);
        if (!Files.exists(marker)) {
            return null;
        }
        try {
            List<Path> files;
            Path backup = metadata.resolve(BACKUP_FOLDER).resolve(LocalDateTime.now().format(BACKUP_NAME));
            try {
                files = findFiles(metadata);
                for (int i = 2; Files.exists(backup); i++) {
                    backup = backup.resolveSibling(backup.getFileName() + "-" + i); //$NON-NLS-1$
                }
                // All copies first: nothing changes unless every file is in the backup
                Files.createDirectories(backup);
                for (Path file : files) {
                    Path target = backup.resolve(metadata.relativize(file).toString());
                    Files.createDirectories(target.getParent());
                    Files.copy(file, target, StandardCopyOption.COPY_ATTRIBUTES);
                }
            } catch (IOException | RuntimeException e) {
                log.error("Settings reset failed before any change", e);
                return new Result(null, List.of(), describe(e));
            }
            List<String> reset = new ArrayList<>();
            try {
                for (Path file : files) {
                    if (file.getFileName().toString().endsWith(PREFS_SUFFIX)) {
                        resetPreferences(file);
                    } else {
                        Files.delete(file);
                    }
                    reset.add(metadata.relativize(file).toString().replace('\\', '/'));
                }
            } catch (IOException | RuntimeException e) {
                log.error("Settings reset stopped after " + reset.size() + " of " + files.size() + " files", e);
                return new Result(backup, reset, describe(e));
            }
            pruneBackups(metadata.resolve(BACKUP_FOLDER));
            return new Result(backup, reset, null);
        } finally {
            try {
                Files.deleteIfExists(marker);
            } catch (IOException e) {
                log.error("Can't delete the settings reset marker", e);
            }
        }
    }

    /**
     * The files a reset changes: the Chromite preference files and the window layout files.
     */
    @NotNull
    private static List<Path> findFiles(@NotNull Path metadata) throws IOException {
        List<Path> files = new ArrayList<>();
        Path prefsFolder = metadata.resolve(PREFS_FOLDER);
        if (Files.isDirectory(prefsFolder)) {
            try (DirectoryStream<Path> stream = Files.newDirectoryStream(prefsFolder)) {
                for (Path file : stream) {
                    String name = file.getFileName().toString();
                    if (name.startsWith(PREFS_PREFIX) && name.endsWith(PREFS_SUFFIX) && Files.isRegularFile(file)) {
                        files.add(file);
                    }
                }
            }
        }
        try (DirectoryStream<Path> stream = Files.newDirectoryStream(metadata)) {
            for (Path file : stream) {
                String name = file.getFileName().toString();
                if (name.startsWith(LAYOUT_PREFIX) && name.endsWith(LAYOUT_SUFFIX) && Files.isRegularFile(file)) {
                    files.add(file);
                }
            }
        }
        files.sort(Comparator.naturalOrder());
        return files;
    }

    /**
     * Rewrites a preference file with the kept keys only, in the format Eclipse reads it (a properties file), or deletes it
     * when no key is kept.
     */
    private static void resetPreferences(@NotNull Path file) throws IOException {
        Properties properties = new Properties();
        try (InputStream in = Files.newInputStream(file)) {
            properties.load(in);
        }
        Properties kept = new Properties();
        boolean data = false;
        for (String key : properties.stringPropertyNames()) {
            if (isKept(key)) {
                kept.setProperty(key, properties.getProperty(key));
                data |= !key.equals("eclipse.preferences.version"); //$NON-NLS-1$
            }
        }
        if (!data) {
            Files.delete(file);
            return;
        }
        Path temp = file.resolveSibling(file.getFileName() + ".tmp"); //$NON-NLS-1$
        try (OutputStream out = Files.newOutputStream(temp)) {
            kept.store(out, null);
        }
        Files.move(temp, file, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
    }

    static boolean isKept(@NotNull String key) {
        return KEPT_KEYS.contains(key) || KEPT_PREFIXES.stream().anyMatch(key::startsWith);
    }

    private static void pruneBackups(@NotNull Path root) {
        try (Stream<Path> stream = Files.list(root)) {
            List<Path> backups = stream.filter(Files::isDirectory).sorted(Comparator.comparing(Path::getFileName)).toList();
            for (int i = 0; i < backups.size() - MAX_BACKUPS; i++) {
                try (Stream<Path> files = Files.walk(backups.get(i))) {
                    for (Path path : files.sorted(Comparator.reverseOrder()).toList()) {
                        Files.delete(path);
                    }
                }
            }
        } catch (IOException e) {
            log.warn("Can't remove old settings reset backups", e);
        }
    }

    @NotNull
    private static Path getMetadataFolder() {
        return GeneralUtils.getMetadataFolder();
    }

    @NotNull
    private static String describe(@NotNull Throwable e) {
        return e.getMessage() == null ? e.getClass().getSimpleName() : e.getMessage();
    }

    /**
     * The outcome of a reset at startup.
     *
     * @param backup the backup folder, null when the reset failed before any change
     * @param files  the reset files (relative to {@code .metadata})
     * @param error  why the reset failed or stopped, or null
     */
    record Result(@Nullable Path backup, @NotNull List<String> files, @Nullable String error) {

        @NotNull
        String describe() {
            if (error == null) {
                return "Settings reset; backup in " + backup + "; reset files: " + String.join(", ", files); //$NON-NLS-1$ //$NON-NLS-2$ //$NON-NLS-3$
            }
            return backup == null ? "Settings reset failed, nothing was changed: " + error //$NON-NLS-1$
                : "Settings reset stopped: " + error + "; backup in " + backup + "; reset files: " + String.join(", ", files); //$NON-NLS-1$ //$NON-NLS-2$ //$NON-NLS-3$ //$NON-NLS-4$
        }
    }
}
