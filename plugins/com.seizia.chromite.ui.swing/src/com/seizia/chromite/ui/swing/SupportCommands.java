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

import com.formdev.flatlaf.util.UIScale;
import com.seizia.chromite.Log;
import com.seizia.chromite.runtime.DBInterruptedException;
import com.seizia.chromite.runtime.DBWorkbench;
import com.seizia.chromite.ui.swing.internal.CoreMessages;
import com.seizia.chromite.ui.swing.internal.SupportMessages;
import org.eclipse.osgi.util.NLS;
import org.jkiss.code.NotNull;
import org.jkiss.code.Nullable;
import org.jkiss.dbeaver.DBException;

import javax.swing.*;
import javax.swing.filechooser.FileNameExtensionFilter;
import java.awt.BorderLayout;
import java.awt.Component;
import java.awt.Dimension;
import java.awt.GridLayout;
import java.io.File;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.ExecutionException;

/**
 * Help menu support tools: Collect Diagnostic Information, Clear History, Reset Settings.
 *
 * 설계:
 * <ul>
 *     <li>진단 정보(결정 D16): 담길 파일 목록과 빼는 것을 먼저 보이고(저장 / 취소, 취소가 기본), 사용자가 고른 zip 파일 하나에만 쓴다.
 *     모으기는 진행 대화상자의 작업에서 하고({@link DiagnosticBundle}) 취소할 수 있다. 끝나면 저장한 곳을 보이고 폴더 열기를 고를 수 있다.</li>
 *     <li>기록 지우기(결정 D18): 쿼리 기록, 최근 파일, 연결 기록을 한 대화상자에서 고른다(지우기 / 취소, 취소가 기본). 각 항목에 지금 수를
 *     보이고, 빈 기록은 고를 수 없다. 지우는 것은 저장된 기록뿐이다. 실행 중인 문장, 열린 트랜잭션, 세션, 쿼리 관리자 창의 목록과
 *     트랜잭션 로그는 건드리지 않는다(쿼리 관리자의 지우기와 달리 실행 중이거나 열린 트랜잭션의 행을 숨기는 일이 없다). 지운 뒤 끝나는 문장은
 *     평소처럼 쿼리 기록에 새로 남는다.</li>
 *     <li>설정 초기화(결정 D17): 무엇을 되돌리고 백업이 어디로 가는지, 무엇을 그대로 두는지 말하는 확인(다음 시작 때 초기화 / 취소,
 *     취소가 기본) 뒤 다음 시작에 하도록 정한다({@link SettingsReset}). 이미 정해져 있으면 초기화하지 않기를 고를 수 있다.</li>
 * </ul>
 *
 * 변경 이력:
 * - 2026-12-15 최초 작성 (앱 변경 388, docs/chromite/support-tools.md)
 * - 2026-12-26 기록 지우기에 되돌리기 스크립트 (docs/chromite/undo-script.md)
 */
final class SupportCommands {

    private static final Log log = Log.getLog(SupportCommands.class);

    private static final DateTimeFormatter FILE_TIME = DateTimeFormatter.ofPattern("yyyyMMdd-HHmmss"); //$NON-NLS-1$
    private static final String ZIP = "zip"; //$NON-NLS-1$
    // Width of the notes in the diagnostics dialog (logical pixels)
    private static final int NOTE_WIDTH = 480;

    private SupportCommands() {
    }

    /**
     * Help &gt; Collect Diagnostic Information: the list of files, the target file, then the collection.
     */
    static void collectDiagnostics(@NotNull Component parent) {
        List<DiagnosticBundle.Entry> entries = DiagnosticBundle.plan();
        StringBuilder list = new StringBuilder();
        for (DiagnosticBundle.Entry entry : entries) {
            if (!list.isEmpty()) {
                list.append('\n');
            }
            list.append(entry.name()).append(" — ").append(entry.description()); //$NON-NLS-1$
        }
        // Long lines wrap at the notes' width; a long list scrolls
        JTextArea files = new JTextArea(list.toString(), Math.min(entries.size() + 2, 12), 0);
        files.setEditable(false);
        files.setLineWrap(true);
        files.setWrapStyleWord(true);
        files.setCaretPosition(0);
        JScrollPane filesPane = new JScrollPane(files, ScrollPaneConstants.VERTICAL_SCROLLBAR_AS_NEEDED,
            ScrollPaneConstants.HORIZONTAL_SCROLLBAR_NEVER);
        filesPane.setPreferredSize(new Dimension(UIScale.scale(NOTE_WIDTH), filesPane.getPreferredSize().height));
        JPanel message = new JPanel(new BorderLayout(0, 8));
        message.add(new WrappingNote(SupportMessages.support_diag_contents, UIScale.scale(NOTE_WIDTH)), BorderLayout.NORTH);
        message.add(filesPane, BorderLayout.CENTER);
        message.add(new WrappingNote(SupportMessages.support_diag_left_out, UIScale.scale(NOTE_WIDTH)), BorderLayout.SOUTH);
        if (!SwingPlatformUI.confirmChange(parent, message, SupportMessages.support_diag_title, SupportMessages.support_diag_save,
            JOptionPane.INFORMATION_MESSAGE)) {
            return;
        }
        Path file = chooseZipFile(parent);
        if (file == null) {
            return;
        }
        try {
            ProgressDialog.runTask(SupportMessages.support_diag_progress, monitor -> {
                DiagnosticBundle.write(monitor, entries, file);
                return null;
            });
        } catch (DBInterruptedException e) {
            return;
        } catch (DBException e) {
            DBWorkbench.getPlatformUI().showError(SupportMessages.support_diag_title, SupportMessages.support_diag_failed, e);
            return;
        }
        Object[] options = {SupportMessages.support_diag_open_folder, SupportMessages.support_close};
        int choice = JOptionPane.showOptionDialog(parent, NLS.bind(SupportMessages.support_diag_done, file), SupportMessages.support_diag_title,
            JOptionPane.DEFAULT_OPTION, JOptionPane.INFORMATION_MESSAGE, null, options, options[1]);
        if (choice == 0) {
            DBWorkbench.getPlatformUI().showInSystemExplorer(file.toString());
        }
    }

    @Nullable
    private static Path chooseZipFile(@NotNull Component parent) {
        JFileChooser chooser = new JFileChooser();
        chooser.setDialogTitle(SupportMessages.support_diag_save_title);
        FileNameExtensionFilter filter = new FileNameExtensionFilter(SupportMessages.support_diag_file_filter, ZIP);
        chooser.addChoosableFileFilter(filter);
        chooser.setFileFilter(filter);
        chooser.setSelectedFile(new File("chromite-diagnostics-" + LocalDateTime.now().format(FILE_TIME) + "." + ZIP)); //$NON-NLS-1$ //$NON-NLS-2$
        while (chooser.showSaveDialog(parent) == JFileChooser.APPROVE_OPTION) {
            File selected = chooser.getSelectedFile();
            if (!selected.getName().toLowerCase(Locale.ROOT).endsWith("." + ZIP)) { //$NON-NLS-1$
                selected = new File(selected.getParentFile(), selected.getName() + "." + ZIP); //$NON-NLS-1$
            }
            Path file = selected.toPath();
            if (!Files.exists(file) || SwingPlatformUI.confirmChange(parent, NLS.bind(SupportMessages.support_diag_overwrite, file.getFileName()),
                SupportMessages.support_diag_title, CoreMessages.common_replace, JOptionPane.WARNING_MESSAGE)) {
                return file;
            }
        }
        return null;
    }

    /**
     * Help &gt; Clear History: query history, recent files, connection history and undo scripts, chosen in one dialog.
     */
    static void clearHistory(@NotNull Component parent) {
        // The first read of the query history reads its file
        new SwingWorker<Integer, Void>() {
            @Override
            protected Integer doInBackground() {
                return QueryHistory.getEntries().size();
            }

            @Override
            protected void done() {
                try {
                    clearHistory(parent, get());
                } catch (InterruptedException | ExecutionException e) {
                    log.warn("Can't read the query history", e);
                }
            }
        }.execute();
    }

    private static void clearHistory(@NotNull Component parent, int queryCount) {
        JCheckBox queries = createBox(SupportMessages.support_clear_queries, queryCount);
        JCheckBox files = createBox(SupportMessages.support_clear_files, RecentFiles.get().size());
        JCheckBox connections = createBox(SupportMessages.support_clear_connections, ConnectionHistory.count());
        JCheckBox undoScripts = createBox(SupportMessages.support_clear_undo_scripts, UndoScripts.count());
        JPanel message = new JPanel(new GridLayout(0, 1, 0, 4));
        message.add(new JLabel(SupportMessages.support_clear_choose));
        message.add(queries);
        message.add(files);
        message.add(connections);
        message.add(undoScripts);
        if (!SwingPlatformUI.confirmChange(parent, message, SupportMessages.support_clear_title, SupportMessages.support_clear_button,
            JOptionPane.WARNING_MESSAGE)) {
            return;
        }
        List<String> cleared = new ArrayList<>();
        if (queries.isSelected()) {
            QueryHistory.clear();
            cleared.add(queries.getText());
        }
        if (files.isSelected()) {
            RecentFiles.clear();
            cleared.add(files.getText());
        }
        if (connections.isSelected()) {
            ConnectionHistory.clear();
            cleared.add(connections.getText());
        }
        if (undoScripts.isSelected()) {
            UndoScripts.deleteAll();
            cleared.add(undoScripts.getText());
        }
        if (!cleared.isEmpty()) {
            DBWorkbench.getPlatformUI().showNotification(SupportMessages.support_clear_title,
                NLS.bind(SupportMessages.support_clear_done, String.join(", ", cleared)), false, null); //$NON-NLS-1$
        }
    }

    @NotNull
    private static JCheckBox createBox(@NotNull String pattern, int count) {
        // An empty history has nothing to clear
        JCheckBox box = new JCheckBox(NLS.bind(pattern, count), count > 0);
        box.setEnabled(count > 0);
        return box;
    }

    /**
     * Help &gt; Reset Settings: schedules the reset of the options and the window layout for the next start, or takes a scheduled
     * one back.
     */
    static void resetSettings(@NotNull Component parent) {
        String backup = SettingsReset.getBackupRoot().toString();
        try {
            if (SettingsReset.isScheduled()) {
                Object[] options = {SupportMessages.support_reset_undo, SupportMessages.support_close};
                int choice = JOptionPane.showOptionDialog(parent, NLS.bind(SupportMessages.support_reset_pending, backup),
                    SupportMessages.support_reset_title, JOptionPane.DEFAULT_OPTION, JOptionPane.INFORMATION_MESSAGE, null, options, options[1]);
                if (choice == 0) {
                    SettingsReset.unschedule();
                }
                return;
            }
            if (SwingPlatformUI.confirmChange(parent, NLS.bind(SupportMessages.support_reset_confirm, backup), SupportMessages.support_reset_title,
                SupportMessages.support_reset_button, JOptionPane.WARNING_MESSAGE)) {
                SettingsReset.schedule();
                DBWorkbench.getPlatformUI().showNotification(SupportMessages.support_reset_title, SupportMessages.support_reset_scheduled, false, null);
            }
        } catch (IOException e) {
            DBWorkbench.getPlatformUI().showError(SupportMessages.support_reset_title, null, e);
        }
    }

    /**
     * Tells the outcome of a reset done at this start. Call in the EDT once the main window is shown.
     */
    static void showResetResult(@NotNull SettingsReset.Result result) {
        String message;
        if (result.error() == null) {
            message = NLS.bind(SupportMessages.support_reset_done, result.backup());
        } else if (result.backup() == null) {
            message = NLS.bind(SupportMessages.support_reset_failed, result.error());
        } else {
            message = NLS.bind(SupportMessages.support_reset_partly, result.error(), result.backup());
        }
        DBWorkbench.getPlatformUI().showNotification(SupportMessages.support_reset_title, message, result.error() != null, null);
    }
}
