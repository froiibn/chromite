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
package com.seizia.chromite.utils;

import com.seizia.chromite.Log;
import com.seizia.chromite.model.messages.ModelMessages;
import com.seizia.chromite.model.runtime.AbstractJob;
import com.seizia.chromite.model.runtime.DBRProgressMonitor;
import com.seizia.chromite.runtime.DBServiceConnections;
import com.seizia.chromite.runtime.DBWorkbench;
import org.eclipse.core.runtime.IStatus;
import org.eclipse.core.runtime.Status;
import org.eclipse.osgi.util.NLS;
import org.jkiss.code.NotNull;
import org.jkiss.dbeaver.DBException;

import java.nio.file.Path;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * The settings files that could not be read in this run. Nothing may be written to them.
 *
 * 설계: 읽은 것만으로 파일을 통째로 새로 쓰는 곳이 많다. 곳마다 표시와 문구를 두지 않고 여기 하나에 둔다. 읽는 쪽이 실패를 적고, 쓰는 쪽이 쓰기
 * 전에(함께 저장하는 비밀이 있으면 그보다도 먼저) 묻는다. 한 번 적은 파일은 끌 때까지 남는다: 나중에 읽히더라도 메모리에는 그 파일의 내용이 없고
 * 그동안 바꾼 것이 섞여 있다. 없거나 빈 파일은 잃을 것이 없으므로 적지 않는다.
 *
 * 변경 이력:
 * - 2026-12-29 최초 작성 (작업 1281, docs/chromite/settings-files.md "읽지 못했을 때")
 * - 2026-12-29 알리는 부분({@link #showNotSaved})을 나눔: 저장하기 직전에 읽지 못한 파일은 여기 적지 않고 알리기만 한다. 메모리에 내용이 있어
 *   읽히는 대로 다시 저장한다 (작업 1286)
 */
public final class UnreadFiles {

    private static final Log log = Log.getLog(UnreadFiles.class);

    private static final Map<String, UnreadFile> FILES = new LinkedHashMap<>();

    private static final class UnreadFile {
        private final String description;
        private final Throwable error;
        private boolean told;

        private UnreadFile(@NotNull String description, @NotNull Throwable error) {
            this.description = description;
            this.error = error;
        }
    }

    private UnreadFiles() {
    }

    /**
     * Notes that a file is there but could not be read.
     *
     * @param file  the file's name for the files the application has once, its path for those of a project
     * @param title what the user calls the content
     */
    public static void add(@NotNull String file, @NotNull String title, @NotNull Throwable error) {
        log.error("Can't read " + file + ". Nothing is written to it until the next start", error);
        synchronized (FILES) {
            FILES.putIfAbsent(file, new UnreadFile(title + " (" + Path.of(file).getFileName() + ")", error)); //$NON-NLS-1$ //$NON-NLS-2$
        }
    }

    public static boolean contains(@NotNull String file) {
        synchronized (FILES) {
            return FILES.containsKey(file);
        }
    }

    /**
     * For a save that gives its error to the caller.
     *
     * @throws DBException if the file could not be read
     */
    public static void checkCanSave(@NotNull String file) throws DBException {
        synchronized (FILES) {
            UnreadFile unread = FILES.get(file);
            if (unread != null) {
                throw new DBException(NLS.bind(ModelMessages.settings_unread, unread.description), unread.error);
            }
        }
    }

    /**
     * For a save without a caller to tell: true if the file must not be written. The user is told once per file, by another
     * job, because the caller may hold locks and must not wait. A run without the user and the Agent only leave it in the log.
     */
    public static boolean refuseSave(@NotNull String file) {
        UnreadFile unread;
        synchronized (FILES) {
            unread = FILES.get(file);
            if (unread == null) {
                return false;
            }
            log.warn("Not saved, because it could not be read: " + file);
            DBServiceConnections service = DBWorkbench.findService(DBServiceConnections.class);
            if (unread.told || service != null && !service.isUserAction()) {
                return true;
            }
            unread.told = true;
        }
        showNotSaved(NLS.bind(ModelMessages.settings_unread, unread.description), unread.error);
        return true;
    }

    /**
     * Shows that settings were not saved, by another job: the caller may hold locks and must not wait.
     */
    public static void showNotSaved(@NotNull String message, @NotNull Throwable error) {
        AbstractJob job = new AbstractJob("Show that settings were not saved") {
            @NotNull
            @Override
            protected IStatus run(@NotNull DBRProgressMonitor monitor) {
                DBWorkbench.getPlatformUI().showError(ModelMessages.settings_unread_title, message, error);
                return Status.OK_STATUS;
            }
        };
        job.setSystem(true);
        job.schedule();
    }

    /**
     * The files, as shown to the user.
     */
    @NotNull
    public static List<String> getDescriptions() {
        synchronized (FILES) {
            return FILES.values().stream().map(file -> file.description).distinct().toList();
        }
    }
}
