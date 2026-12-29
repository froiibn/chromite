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

import com.seizia.chromite.ui.swing.internal.ConnectionTransferMessages;
import org.jkiss.code.NotNull;
import org.jkiss.code.Nullable;

import javax.swing.*;
import java.nio.file.Files;
import java.nio.file.InvalidPathException;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ExecutionException;

/**
 * Whether the files that imported connections use (keys, certificates, database files) are on this computer.
 *
 * 설계: 경로는 다른 사람이 준 파일에서 온다. 다른 컴퓨터로 이어지는 경로는 보기만 해도 이 PC의 계정으로 그 컴퓨터에 로그인하므로 열어 보지 않고
 * "확인 안 함"으로 둔다({@link NetworkPaths}). 느린 드라이브에서 창이 멈추지 않도록 백그라운드에서 본다. 있는지만 보고 내용은 읽지 않는다.
 *
 * 변경 이력:
 * - 2026-12-29 최초 작성 (작업 1163, docs/chromite/connection-transfer.md "이 PC의 파일")
 */
final class ConnectionImportFiles {

    enum Presence {
        FOUND,
        UNCHECKED,
        MISSING;

        @NotNull
        private String getText() {
            return switch (this) {
                case FOUND -> ConnectionTransferMessages.transfer_import_yes;
                case UNCHECKED -> ConnectionTransferMessages.transfer_import_files_unchecked;
                case MISSING -> ConnectionTransferMessages.transfer_import_no;
            };
        }
    }

    /**
     * The files of one connection.
     *
     * @param state the worst of them; null while they are looked up, or without a file
     * @param tip   a line for each file
     */
    record Mark(@Nullable Presence state, @NotNull String tip) {
        @Override
        public String toString() {
            return state == null ? "" : state.getText(); //$NON-NLS-1$
        }
    }

    /**
     * H2 and HSQLDB name the database without the end of its file name.
     */
    private static final List<String> DATABASE_ENDS = List.of("", ".mv.db", ".h2.db", ".script"); //$NON-NLS-1$ //$NON-NLS-2$ //$NON-NLS-3$ //$NON-NLS-4$

    private final Map<String, Presence> states = new HashMap<>();
    private final SwingWorker<Map<String, Presence>, Void> worker;

    /**
     * Starts to look the files up.
     *
     * @param whenDone called on the event thread
     */
    ConnectionImportFiles(@NotNull Collection<String> files, @NotNull Runnable whenDone) {
        Set<String> paths = Set.copyOf(files);
        worker = new SwingWorker<>() {
            @Override
            protected Map<String, Presence> doInBackground() {
                Map<String, Presence> result = new HashMap<>();
                for (String path : paths) {
                    if (isCancelled()) {
                        break;
                    }
                    result.put(path, check(path));
                }
                return result;
            }

            @Override
            protected void done() {
                if (isCancelled()) {
                    return;
                }
                try {
                    states.putAll(get());
                } catch (InterruptedException | ExecutionException e) {
                    paths.forEach(path -> states.put(path, Presence.UNCHECKED));
                }
                whenDone.run();
            }
        };
        worker.execute();
    }

    void cancel() {
        worker.cancel(false);
    }

    @NotNull
    Mark getMark(@NotNull List<String> files) {
        Presence worst = null;
        List<String> lines = new ArrayList<>();
        for (String file : files) {
            Presence state = states.get(file);
            if (state == null) {
                return new Mark(null, ""); //$NON-NLS-1$
            }
            worst = worst == null || state.compareTo(worst) > 0 ? state : worst;
            lines.add(state.getText() + ": " + HiddenCharacters.escape(file)); //$NON-NLS-1$
        }
        return new Mark(worst, String.join("\n", lines)); //$NON-NLS-1$
    }

    @NotNull
    private static Presence check(@NotNull String file) {
        String text = file.strip();
        // Variables and the home folder have their value only when connecting
        if (NetworkPaths.isNetwork(text) || text.contains("${") || text.startsWith("~")) { //$NON-NLS-1$ //$NON-NLS-2$
            return Presence.UNCHECKED;
        }
        try {
            boolean missing = true;
            for (String end : DATABASE_ENDS) {
                Path path = Path.of(text + end);
                if (Files.exists(path)) {
                    return Presence.FOUND;
                }
                missing &= Files.notExists(path);
            }
            return missing ? Presence.MISSING : Presence.UNCHECKED;
        } catch (InvalidPathException e) {
            return Presence.MISSING;
        }
    }
}
