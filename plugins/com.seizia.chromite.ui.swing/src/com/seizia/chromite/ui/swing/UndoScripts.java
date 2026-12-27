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
import com.seizia.chromite.model.preferences.DBPPreferenceStore;
import com.seizia.chromite.model.runtime.AbstractJob;
import com.seizia.chromite.model.runtime.DBRProgressMonitor;
import com.seizia.chromite.model.sql.exec.SQLUndoScript;
import com.seizia.chromite.runtime.DBWorkbench;
import com.seizia.chromite.utils.GeneralUtils;
import com.seizia.chromite.utils.PrefUtils;
import org.eclipse.core.runtime.IStatus;
import org.eclipse.core.runtime.Status;
import org.jkiss.code.NotNull;
import org.jkiss.code.Nullable;

import java.io.IOException;
import java.io.Reader;
import java.io.Writer;
import java.nio.charset.StandardCharsets;
import java.nio.file.DirectoryStream;
import java.nio.file.FileAlreadyExistsException;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.nio.file.StandardOpenOption;
import java.nio.file.attribute.BasicFileAttributes;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.regex.Pattern;

/**
 * The files of the undo scripts ({@link SQLUndoScript}) and the choice whether to save them.
 *
 * 설계:
 * <ul>
 *     <li>스크립트에는 테이블의 데이터가 들어 있으므로 앱의 다른 사적인 데이터와 같이 작업 공간 {@code .metadata}의 자기 폴더({@value #FOLDER})에만 둔다.
 *     진단 정보({@link DiagnosticBundle})는 {@code .metadata}의 로그만 이름으로 골라 넣고 하위 폴더를 읽지 않으며, 설정 옮기기와 연결 내보내기는
 *     이 폴더를 읽지 않는다. 값과 스크립트의 글은 로그에 쓰지 않는다.</li>
 *     <li>임시 파일에 쓴 뒤 이름을 바꾼다. 이름이 {@code .sql}인 파일은 늘 완전한 스크립트다.</li>
 *     <li>앱이 시작할 때 {@value #KEEP_DAYS}일이 지난 파일을 지운다. 이 폴더 바로 아래에서 이 클래스가 만든 이름의 보통 파일만 지우고,
 *     하위 폴더에 들어가거나 링크를 따라가지 않는다. 사용자가 이 폴더에 둔 다른 파일은 건드리지 않는다.</li>
 *     <li>저장 여부는 앱 전체에 하나다. 처음 값은 {@link #SAVE_DEFAULT} 한 곳에서 정하고, 그 뒤에는 사용자가 마지막으로 고른 값이다.</li>
 * </ul>
 *
 * 변경 이력:
 * - 2026-12-26 최초 작성 (docs/chromite/undo-script.md)
 * - 2026-12-27 저장하지 못한 자식 테이블과, 데이터베이스가 세지 않을 수 있는 행 수 (작업 768)
 * - 2026-12-27 결과 표 저장의 스크립트({@code _SAVE.sql}) (작업 766)
 */
final class UndoScripts {

    private static final Log log = Log.getLog(UndoScripts.class);

    static final String FOLDER = "chromite-undo"; //$NON-NLS-1$

    private static final String PREF_SAVE = "sqlEditor.undoScript.save"; //$NON-NLS-1$
    // Before the user has chosen
    private static final boolean SAVE_DEFAULT = true;

    private static final int KEEP_DAYS = 30;
    private static final Duration KEEP_TEMP = Duration.ofDays(1);
    private static final String TEMP_SUFFIX = ".tmp"; //$NON-NLS-1$
    private static final DateTimeFormatter NAME_TIME = DateTimeFormatter.ofPattern("yyyyMMdd-HHmmss-SSS", Locale.ENGLISH); //$NON-NLS-1$
    // Time, table, what the script undoes (File)
    private static final Pattern NAME = Pattern.compile("\\d{8}-\\d{6}-\\d{3}_.+_(UPDATE|DELETE|SAVE)\\.sql(\\.tmp)?"); //$NON-NLS-1$
    private static final int MAX_TABLE_NAME = 60;
    private static final int MAX_NAME_TRIES = 100;

    private UndoScripts() {
    }

    static boolean isSaving() {
        DBPPreferenceStore preferences = DBWorkbench.getPlatform().getPreferenceStore();
        return preferences.contains(PREF_SAVE) ? preferences.getBoolean(PREF_SAVE) : SAVE_DEFAULT;
    }

    static void setSaving(boolean save) {
        DBPPreferenceStore preferences = DBWorkbench.getPlatform().getPreferenceStore();
        preferences.setValue(PREF_SAVE, String.valueOf(save));
        PrefUtils.savePreferenceStore(preferences);
    }

    @NotNull
    static Path getFolder() {
        return GeneralUtils.getMetadataFolder().resolve(FOLDER);
    }

    /**
     * The number of the scripts there are.
     */
    static int count() {
        return (int) list().stream().filter(file -> !file.getFileName().toString().endsWith(TEMP_SUFFIX)).count();
    }

    static void deleteAll() {
        for (Path file : list()) {
            delete(file);
        }
    }

    /**
     * Deletes the old files in a background job.
     */
    static void scheduleCleanup() {
        AbstractJob job = new AbstractJob("Delete old undo scripts") {
            @NotNull
            @Override
            protected IStatus run(@NotNull DBRProgressMonitor monitor) {
                deleteOld();
                return Status.OK_STATUS;
            }
        };
        job.setSystem(true);
        job.setUser(false);
        job.schedule();
    }

    private static void deleteOld() {
        Instant now = Instant.now();
        for (Path file : list()) {
            Duration keep = file.getFileName().toString().endsWith(TEMP_SUFFIX) ? KEEP_TEMP : Duration.ofDays(KEEP_DAYS);
            try {
                if (Files.getLastModifiedTime(file, LinkOption.NOFOLLOW_LINKS).toInstant().isBefore(now.minus(keep))) {
                    delete(file);
                }
            } catch (IOException e) {
                log.debug("Can't read the time of an undo script: " + e.getMessage());
            }
        }
    }

    // The files that this class made: by their name, plain files right in the folder
    @NotNull
    private static List<Path> list() {
        Path folder = getFolder();
        List<Path> files = new ArrayList<>();
        try {
            if (!Files.exists(folder, LinkOption.NOFOLLOW_LINKS)) {
                return files;
            }
            BasicFileAttributes attributes = Files.readAttributes(folder, BasicFileAttributes.class, LinkOption.NOFOLLOW_LINKS);
            // A Windows junction is a directory and "other"
            if (!attributes.isDirectory() || attributes.isOther()) {
                return files;
            }
            try (DirectoryStream<Path> stream = Files.newDirectoryStream(folder)) {
                for (Path file : stream) {
                    if (NAME.matcher(file.getFileName().toString()).matches() && Files.isRegularFile(file, LinkOption.NOFOLLOW_LINKS)) {
                        files.add(file);
                    }
                }
            }
        } catch (IOException e) {
            log.debug("Can't list the undo scripts: " + e.getMessage());
        }
        return files;
    }

    private static void delete(@NotNull Path file) {
        try {
            Files.deleteIfExists(file);
        } catch (IOException e) {
            log.warn("Can't delete an undo script: " + e.getMessage());
        }
    }

    /**
     * The file of one script, from before its statement runs until its outcome is known.
     */
    static final class File implements SQLUndoScript.Output {
        @Nullable
        private Path temp;
        @Nullable
        private Path file;
        private long rows;
        private boolean failureMayChange;
        private long cascadedRows;
        private List<String> unsavedTables = List.of();
        private volatile boolean statementStarted;

        @NotNull
        @Override
        public Writer open(@NotNull String table, @NotNull String kind) throws IOException {
            Path folder = getFolder();
            Files.createDirectories(folder);
            String name = table.replaceAll("[^\\p{L}\\p{N}_-]", "_"); //$NON-NLS-1$ //$NON-NLS-2$
            name = "_" + (name.length() > MAX_TABLE_NAME ? name.substring(0, MAX_TABLE_NAME) : name) //$NON-NLS-1$
                + '_' + kind + ".sql"; //$NON-NLS-1$
            LocalDateTime time = LocalDateTime.now();
            for (int i = 0; ; i++) {
                Path target = folder.resolve(NAME_TIME.format(time.plus(i, ChronoUnit.MILLIS)) + name);
                Path part = target.resolveSibling(target.getFileName() + TEMP_SUFFIX);
                try {
                    if (Files.exists(target)) {
                        throw new FileAlreadyExistsException(target.toString());
                    }
                    Writer writer = Files.newBufferedWriter(part, StandardCharsets.UTF_8, StandardOpenOption.CREATE_NEW, StandardOpenOption.WRITE);
                    temp = part;
                    file = target;
                    return writer;
                } catch (FileAlreadyExistsException e) {
                    if (i == MAX_NAME_TRIES) {
                        throw e;
                    }
                }
            }
        }

        /**
         * The script is complete.
         *
         * @param rows             the rows it holds; without rows there is no file
         * @param failureMayChange the statement may have changed rows also when it ends with an error
         */
        void keep(long rows, boolean failureMayChange) throws IOException {
            if (temp != null && file != null) {
                Files.move(temp, file, StandardCopyOption.ATOMIC_MOVE);
                temp = null;
            }
            this.rows = rows;
            this.failureMayChange = failureMayChange;
        }

        /**
         * @param cascadedRows  rows of the statement that the database may leave out of its number
         * @param unsavedTables tables whose rows the script does not bring back
         */
        void setChildRows(long cascadedRows, @NotNull List<String> unsavedTables) {
            this.cascadedRows = cascadedRows;
            this.unsavedTables = unsavedTables;
        }

        void delete() {
            if (temp != null) {
                UndoScripts.delete(temp);
            }
            if (file != null) {
                UndoScripts.delete(file);
            }
        }

        /**
         * Null when there were no rows to save.
         */
        @Nullable
        Path getPath() {
            return file;
        }

        long getRows() {
            return rows;
        }

        /**
         * Whether the number that the database reported is that of the rows saved.
         */
        boolean isReported(long count) {
            return count <= rows && count >= rows - cascadedRows;
        }

        @NotNull
        List<String> getUnsavedTables() {
            return unsavedTables;
        }

        boolean isFailureMayChange() {
            return failureMayChange;
        }

        /**
         * The statement may be sent from now on: without its outcome the script must stay.
         */
        void setStatementStarted() {
            statementStarted = true;
        }

        boolean isStatementStarted() {
            return statementStarted;
        }

        /**
         * Puts a line at the top of the script. When that fails the script stays as it is.
         */
        void addNote(@NotNull String note) {
            if (file == null) {
                return;
            }
            Path part = file.resolveSibling(file.getFileName() + TEMP_SUFFIX);
            try {
                try (Reader reader = Files.newBufferedReader(file, StandardCharsets.UTF_8);
                     Writer writer = Files.newBufferedWriter(part, StandardCharsets.UTF_8)) {
                    writer.write(SQLUndoScript.getCommentLine(note));
                    reader.transferTo(writer);
                }
                Files.move(part, file, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
            } catch (IOException | RuntimeException e) {
                log.warn("Can't write a note into an undo script: " + e.getMessage());
                UndoScripts.delete(part);
            }
        }
    }
}
