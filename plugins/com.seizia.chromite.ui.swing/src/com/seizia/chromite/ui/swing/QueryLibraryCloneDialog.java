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

import com.formdev.flatlaf.FlatClientProperties;
import com.seizia.chromite.ui.swing.internal.ToolsMessages;
import org.jkiss.code.NotNull;
import org.jkiss.code.Nullable;

import java.awt.*;
import java.awt.event.KeyEvent;
import java.awt.event.WindowAdapter;
import java.awt.event.WindowEvent;
import java.io.IOException;
import java.nio.file.InvalidPathException;
import java.nio.file.Path;
import javax.swing.*;
import javax.swing.event.DocumentEvent;
import javax.swing.event.DocumentListener;

/**
 * Library Roots의 "Clone…": Git 저장소의 주소와 폴더를 받아 {@code git clone}을 실행하고, 그 폴더를 새 루트로 돌려준다.
 *
 * 설계:
 * <ul>
 *     <li>복제는 대화상자 안에서 돈다. 끝나기 전에는 루트로 더할 폴더가 없고, 오래 걸릴 수 있어 취소할 수 있어야 한다. Cancel은 작업 스레드를 중단시키고,
 *     {@link QueryLibraryGit#cloneRepository}가 git을 끝내고 받다 만 폴더를 지운다.</li>
 *     <li>주소에 비밀번호가 있으면 받지 않는다. Git이 주소를 {@code .git/config}에 그대로 적기 때문이다. 로그인은 사용자의 자격 증명 도우미가 묻는다.</li>
 *     <li>폴더는 주소의 저장소 이름으로 미리 채우고, 사용자가 고치면 더는 바꾸지 않는다. 비어 있지 않은 폴더는 git이 거절한다.</li>
 * </ul>
 *
 * 변경 이력:
 * - 2027-01-02 처음 만듦 (작업 1448, docs/chromite/swing-query-library.md "복제와 저장소 만들기")
 */
final class QueryLibraryCloneDialog extends JDialog {

    private final JTextField addressField = new JTextField(45);
    private final JTextField folderField = new JTextField(45);
    private final JButton browseButton = new JButton(ToolsMessages.button_browse);
    private final JButton cloneButton = new JButton(ToolsMessages.library_clone_button);
    private final JButton cancelButton = new JButton(ToolsMessages.button_cancel);
    private final JProgressBar progress = new JProgressBar();
    // The folder the repository's folder is suggested in. Not the documents folder: it is often synchronized (OneDrive), which a
    // repository does not stand
    private Path parent = Path.of(System.getProperty("user.home")); //$NON-NLS-1$
    @Nullable
    private String suggestedFolder;
    // Runs while git does
    @Nullable
    private Thread worker;
    @Nullable
    private QueryLibrary.Root result;

    private QueryLibraryCloneDialog(@NotNull Window owner) {
        super(owner, ToolsMessages.library_clone_title, ModalityType.APPLICATION_MODAL);
        setDefaultCloseOperation(DO_NOTHING_ON_CLOSE);
        addWindowListener(new WindowAdapter() {
            @Override
            public void windowClosing(WindowEvent e) {
                cancel();
            }
        });
        addressField.getDocument().addDocumentListener(new DocumentListener() {
            @Override
            public void insertUpdate(DocumentEvent e) {
                suggestFolder();
            }

            @Override
            public void removeUpdate(DocumentEvent e) {
                suggestFolder();
            }

            @Override
            public void changedUpdate(DocumentEvent e) {
                suggestFolder();
            }
        });
        browseButton.addActionListener(e -> browse());
        cloneButton.addActionListener(e -> start());
        cancelButton.addActionListener(e -> cancel());
        progress.setIndeterminate(true);
        progress.setStringPainted(true);
        progress.setString(ToolsMessages.library_clone_running);
        progress.setVisible(false);

        JPanel form = new JPanel(new GridBagLayout());
        addRow(form, 0, ToolsMessages.library_clone_address, addressField);
        addRow(form, 1, ToolsMessages.library_field_folder, folderField);
        GridBagConstraints gbc = new GridBagConstraints();
        gbc.gridx = 2;
        gbc.gridy = 1;
        gbc.insets = new Insets(3, 6, 3, 0);
        form.add(browseButton, gbc);
        gbc = new GridBagConstraints();
        gbc.gridx = 1;
        gbc.gridy = 2;
        gbc.gridwidth = 2;
        gbc.anchor = GridBagConstraints.LINE_START;
        gbc.insets = new Insets(3, 0, 3, 0);
        JLabel hint = new JLabel(ToolsMessages.library_git_credentials_hint);
        hint.putClientProperty(FlatClientProperties.STYLE, "foreground: $Chromite.secondaryForeground"); //$NON-NLS-1$
        form.add(hint, gbc);

        JPanel buttons = new JPanel(new FlowLayout(FlowLayout.RIGHT, 6, 0));
        buttons.add(cloneButton);
        buttons.add(cancelButton);
        JPanel south = new JPanel(new BorderLayout(12, 0));
        south.add(progress, BorderLayout.CENTER);
        south.add(buttons, BorderLayout.EAST);
        JPanel content = new JPanel(new BorderLayout(0, 10));
        content.setBorder(BorderFactory.createEmptyBorder(10, 12, 10, 12));
        content.add(form, BorderLayout.CENTER);
        content.add(south, BorderLayout.SOUTH);
        setContentPane(content);
        getRootPane().setDefaultButton(cloneButton);
        getRootPane().registerKeyboardAction(e -> cancel(),
            KeyStroke.getKeyStroke(KeyEvent.VK_ESCAPE, 0), JComponent.WHEN_IN_FOCUSED_WINDOW);
        update();
        pack();
        setLocationRelativeTo(owner);
    }

    /**
     * @return the root of the cloned repository, or null if there is none
     */
    @Nullable
    static QueryLibrary.Root open(@NotNull Window owner) {
        QueryLibraryCloneDialog dialog = new QueryLibraryCloneDialog(owner);
        dialog.setVisible(true);
        return dialog.result;
    }

    private static void addRow(@NotNull JPanel form, int row, @NotNull String text, @NotNull JTextField field) {
        GridBagConstraints gbc = new GridBagConstraints();
        gbc.gridy = row;
        gbc.anchor = GridBagConstraints.LINE_START;
        gbc.insets = new Insets(3, 0, 3, 8);
        JLabel label = new JLabel(text);
        label.setLabelFor(field);
        form.add(label, gbc);
        gbc.gridx = 1;
        gbc.weightx = 1;
        gbc.fill = GridBagConstraints.HORIZONTAL;
        gbc.insets = new Insets(3, 0, 3, 0);
        form.add(field, gbc);
    }

    private void update() {
        boolean running = worker != null;
        addressField.setEnabled(!running);
        folderField.setEnabled(!running);
        browseButton.setEnabled(!running);
        cloneButton.setEnabled(!running && !addressField.getText().isBlank());
        progress.setVisible(running);
    }

    private void suggestFolder() {
        if (folderField.getText().equals(suggestedFolder == null ? "" : suggestedFolder)) { //$NON-NLS-1$
            suggestedFolder = resolve(parent, QueryLibraryGit.getRepositoryName(addressField.getText()));
            folderField.setText(suggestedFolder);
        }
        update();
    }

    /**
     * The folder as text: while an address is typed, its last part may not be a file name.
     */
    @NotNull
    private static String resolve(@NotNull Path parent, @NotNull String name) {
        try {
            return name.isEmpty() ? "" : parent.resolve(name).toString(); //$NON-NLS-1$
        } catch (InvalidPathException e) {
            return ""; //$NON-NLS-1$
        }
    }

    private void browse() {
        JFileChooser chooser = new JFileChooser(parent.toFile());
        chooser.setDialogTitle(ToolsMessages.library_roots_choose_title);
        chooser.setFileSelectionMode(JFileChooser.DIRECTORIES_ONLY);
        if (chooser.showOpenDialog(this) == JFileChooser.APPROVE_OPTION) {
            parent = chooser.getSelectedFile().toPath();
            String folder = resolve(parent, QueryLibraryGit.getRepositoryName(addressField.getText()));
            suggestedFolder = folder.isEmpty() ? parent.toString() : folder;
            folderField.setText(suggestedFolder);
        }
    }

    private void start() {
        String address = addressField.getText().strip();
        if (QueryLibraryGit.hasPassword(address)) {
            showError(ToolsMessages.library_git_address_password);
            return;
        }
        Path folder;
        try {
            folder = Path.of(folderField.getText().strip());
        } catch (InvalidPathException e) {
            showError(e.getMessage());
            return;
        }
        // The drive itself has no name for the root
        if (!folder.isAbsolute() || folder.getFileName() == null) {
            showError(ToolsMessages.library_clone_folder);
            return;
        }
        worker = new Thread(() -> {
            QueryLibraryGit.Result cloned = null;
            String problem = null;
            try {
                cloned = QueryLibraryGit.cloneRepository(address, folder);
            } catch (IOException e) {
                problem = QueryLibraryGit.checkAvailable() ? e.getMessage() : ToolsMessages.library_git_missing;
            }
            QueryLibraryGit.Result ended = cloned;
            String reason = problem;
            SwingUtilities.invokeLater(() -> finish(folder, ended, reason));
        }, "Query Library clone"); //$NON-NLS-1$
        worker.setDaemon(true);
        worker.start();
        update();
    }

    private void finish(@NotNull Path folder, @Nullable QueryLibraryGit.Result cloned, @Nullable String problem) {
        worker = null;
        cancelButton.setEnabled(true);
        update();
        if (problem != null) {
            showError(problem);
        } else if (cloned == null) {
            dispose();
        } else if (!cloned.ok()) {
            QueryLibraryPanel.showOutput(this, ToolsMessages.library_clone_title, ToolsMessages.library_clone_failed, cloned.output(),
                JOptionPane.ERROR_MESSAGE);
        } else {
            result = new QueryLibrary.Root(folder.getFileName().toString(), folder, false);
            dispose();
        }
    }

    private void cancel() {
        if (worker == null) {
            dispose();
            return;
        }
        // finish() closes the dialog once the folder is cleaned up
        cancelButton.setEnabled(false);
        worker.interrupt();
    }

    private void showError(@NotNull String message) {
        JOptionPane.showMessageDialog(this, message, ToolsMessages.library_clone_title, JOptionPane.WARNING_MESSAGE);
    }
}
