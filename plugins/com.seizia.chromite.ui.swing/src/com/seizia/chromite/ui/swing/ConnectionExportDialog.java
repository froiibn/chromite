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
import com.seizia.chromite.model.DBPDataSourceContainer;
import com.seizia.chromite.model.DBPDataSourceFolder;
import com.seizia.chromite.model.app.DBPDataSourceRegistry;
import com.seizia.chromite.registry.ConnectionTransferFile;
import com.seizia.chromite.ui.swing.internal.ConnectionTransferMessages;
import com.seizia.chromite.ui.swing.internal.CoreMessages;
import org.eclipse.osgi.util.NLS;
import org.jkiss.code.NotNull;
import org.jkiss.code.Nullable;

import javax.swing.*;
import java.awt.*;
import java.awt.event.KeyEvent;
import java.util.Arrays;
import java.util.List;

/**
 * 연결 내보내기 대화상자: 내보낼 그룹·서버를 고르고, 비밀번호를 넣을지와 파일 암호를 정한다.
 *
 * 설계:
 * <ul>
 *     <li>목록은 {@link ServerCheckList}다. 체크한 그룹은 비어 있어도 파일에 남는다.</li>
 *     <li>"비밀번호 포함"은 기본으로 켠다(새 PC로 옮기는 것이 이 기능의 목적). 켜면 암호를 두 번 넣어야 하고
 *     {@link ConnectionTransferFile#MIN_PASSPHRASE_LENGTH}자 이상이어야 한다. 끄면 암호 칸을 끄고, 파일이 암호화되지 않는다는 것을 알린다.</li>
 *     <li>암호는 {@link JPasswordField#getPassword()}의 {@code char[]}로만 다루고, 쓰고 나면 지운다(문자열로 만들지 않는다).</li>
 * </ul>
 *
 * 변경 이력:
 * - 2026-11-07 최초 작성 (docs/chromite/connection-transfer.md)
 * - 2026-11-13 암호 안내를 HTML 라벨 대신 {@link WrappingNote}로: Swing 줄 바꿈이 한국어 낱말 가운데서 끊었다(앱 변경 #90,
 *   docs/chromite/swing-options.md "HTML 라벨 안내")
 * - 2026-11-16 서버 열을 {@link QueryStatusLine#describeAddress}로: Oracle TNS 연결은 저장된 호스트(localhost) 대신 네트워크 별칭
 *   (앱 변경 #135, docs/chromite/swing-conn-advanced.md "URL 방식 연결의 주소")
 * - 2026-12-26 회사가 주는 연결은 목록에 없음 (작업 740, docs/chromite/company-policy.md "회사가 주는 연결")
 * - 2026-12-29 목록을 {@link ServerCheckList}로 나눔: 연결 테스트가 같은 목록을 쓴다 (작업 1164)
 */
final class ConnectionExportDialog extends JDialog {

    private final ServerCheckList list;
    private final JCheckBox includePasswordsCheck = new JCheckBox(ConnectionTransferMessages.transfer_export_include_passwords, true);
    private final JPasswordField passphraseField = new JPasswordField(24);
    private final JPasswordField confirmField = new JPasswordField(24);
    private final JLabel passphraseLabel = new JLabel(ConnectionTransferMessages.transfer_export_passphrase);
    private final JLabel confirmLabel = new JLabel(ConnectionTransferMessages.transfer_export_passphrase_confirm);
    // Wraps at spaces only (an HTML label broke Korean words), at most as wide as the HTML label was (420 CSS px, which
    // Swing's HTML draws 1.3 times as wide)
    private final JTextArea hintNote = new WrappingNote("", UIScale.scale(546)); //$NON-NLS-1$
    private boolean accepted;

    private ConnectionExportDialog(@Nullable Window owner, @NotNull DBPDataSourceRegistry registry, @Nullable Object preselect) {
        super(owner, ConnectionTransferMessages.transfer_export_title, ModalityType.APPLICATION_MODAL);
        // The connections of the company policy are not the user's to export
        list = new ServerCheckList(registry, false, null);
        list.preselect(preselect);
        JScrollPane scrollPane = new JScrollPane(list);
        scrollPane.setPreferredSize(new Dimension(UIScale.scale(560), UIScale.scale(280)));

        JButton selectAllButton = new JButton(ConnectionTransferMessages.transfer_export_select_all);
        JButton selectNoneButton = new JButton(ConnectionTransferMessages.transfer_export_select_none);
        selectAllButton.addActionListener(e -> list.setAllChecked(true));
        selectNoneButton.addActionListener(e -> list.setAllChecked(false));
        JPanel selectButtons = new JPanel(new FlowLayout(FlowLayout.LEFT, 6, 0));
        selectButtons.add(selectAllButton);
        selectButtons.add(selectNoneButton);

        JPanel listPanel = new JPanel(new BorderLayout(0, 6));
        listPanel.add(new JLabel(ConnectionTransferMessages.transfer_export_choose), BorderLayout.NORTH);
        listPanel.add(scrollPane, BorderLayout.CENTER);
        listPanel.add(selectButtons, BorderLayout.SOUTH);

        JPanel passwordPanel = new JPanel(new GridBagLayout());
        GridBagConstraints gc = new GridBagConstraints();
        gc.anchor = GridBagConstraints.WEST;
        gc.insets = new Insets(4, 0, 0, 8);
        gc.gridx = 0;
        gc.gridy = 0;
        gc.gridwidth = 2;
        passwordPanel.add(includePasswordsCheck, gc);
        gc.gridwidth = 1;
        gc.gridy = 1;
        passwordPanel.add(passphraseLabel, gc);
        gc.gridx = 1;
        gc.fill = GridBagConstraints.HORIZONTAL;
        gc.weightx = 1;
        passwordPanel.add(passphraseField, gc);
        gc.gridx = 0;
        gc.gridy = 2;
        gc.fill = GridBagConstraints.NONE;
        gc.weightx = 0;
        passwordPanel.add(confirmLabel, gc);
        gc.gridx = 1;
        gc.fill = GridBagConstraints.HORIZONTAL;
        gc.weightx = 1;
        passwordPanel.add(confirmField, gc);
        gc.gridx = 0;
        gc.gridy = 3;
        gc.gridwidth = 2;
        passwordPanel.add(hintNote, gc);
        includePasswordsCheck.addActionListener(e -> updatePasswordFields());
        updatePasswordFields();

        JButton exportButton = new JButton(ConnectionTransferMessages.transfer_export_button);
        JButton cancelButton = new JButton(CoreMessages.common_cancel);
        exportButton.addActionListener(e -> {
            if (validateInput()) {
                accepted = true;
                setVisible(false);
            }
        });
        cancelButton.addActionListener(e -> dispose());
        JPanel buttons = new JPanel(new FlowLayout(FlowLayout.RIGHT, 6, 0));
        buttons.add(exportButton);
        buttons.add(cancelButton);
        buttons.setBorder(BorderFactory.createEmptyBorder(16, 0, 0, 0));

        JPanel south = new JPanel(new BorderLayout());
        south.add(passwordPanel, BorderLayout.CENTER);
        south.add(buttons, BorderLayout.SOUTH);

        JPanel content = new JPanel(new BorderLayout(0, 10));
        // Dialog insets of docs/chromite/design-spec.md "11. 대화상자" (10, 12)
        content.setBorder(BorderFactory.createEmptyBorder(10, 12, 10, 12));
        content.add(listPanel, BorderLayout.CENTER);
        content.add(south, BorderLayout.SOUTH);
        setContentPane(content);
        getRootPane().setDefaultButton(exportButton);
        getRootPane().registerKeyboardAction(e -> dispose(),
            KeyStroke.getKeyStroke(KeyEvent.VK_ESCAPE, 0), JComponent.WHEN_IN_FOCUSED_WINDOW);
        pack();
        setLocationRelativeTo(owner);
    }

    /**
     * Shows the dialog; null when canceled. The caller reads the choice, then calls {@link #clear()}.
     *
     * @param preselect a server or group to check alone; null checks everything
     */
    @Nullable
    static ConnectionExportDialog open(@NotNull Component parent, @NotNull DBPDataSourceRegistry registry, @Nullable Object preselect) {
        Window owner = parent instanceof Window window ? window : SwingUtilities.getWindowAncestor(parent);
        ConnectionExportDialog dialog = new ConnectionExportDialog(owner, registry, preselect);
        dialog.setVisible(true);
        if (!dialog.accepted) {
            dialog.clear();
            return null;
        }
        return dialog;
    }

    @NotNull
    List<DBPDataSourceContainer> getConnections() {
        return list.getConnections();
    }

    @NotNull
    List<DBPDataSourceFolder> getFolders() {
        return list.getFolders();
    }

    /**
     * The passphrase (a copy the caller clears), or null when passwords are not included.
     */
    @Nullable
    char[] getPassphrase() {
        return includePasswordsCheck.isSelected() ? passphraseField.getPassword() : null;
    }

    /**
     * Clears the passphrase fields and disposes the dialog.
     */
    void clear() {
        passphraseField.setText(""); //$NON-NLS-1$
        confirmField.setText(""); //$NON-NLS-1$
        dispose();
    }

    private void updatePasswordFields() {
        boolean include = includePasswordsCheck.isSelected();
        passphraseLabel.setEnabled(include);
        passphraseField.setEnabled(include);
        confirmLabel.setEnabled(include);
        confirmField.setEnabled(include);
        hintNote.setText(include
            ? NLS.bind(ConnectionTransferMessages.transfer_export_passphrase_hint, ConnectionTransferFile.MIN_PASSPHRASE_LENGTH)
            : ConnectionTransferMessages.transfer_export_plain_hint);
    }

    private boolean validateInput() {
        if (getConnections().isEmpty()) {
            showProblem(ConnectionTransferMessages.transfer_export_nothing_selected);
            return false;
        }
        if (!includePasswordsCheck.isSelected()) {
            return true;
        }
        char[] passphrase = passphraseField.getPassword();
        char[] confirm = confirmField.getPassword();
        try {
            if (passphrase.length < ConnectionTransferFile.MIN_PASSPHRASE_LENGTH) {
                showProblem(NLS.bind(ConnectionTransferMessages.transfer_export_passphrase_short, ConnectionTransferFile.MIN_PASSPHRASE_LENGTH));
                passphraseField.requestFocusInWindow();
                return false;
            }
            if (!Arrays.equals(passphrase, confirm)) {
                showProblem(ConnectionTransferMessages.transfer_export_passphrase_mismatch);
                confirmField.requestFocusInWindow();
                return false;
            }
            return true;
        } finally {
            Arrays.fill(passphrase, '\0');
            Arrays.fill(confirm, '\0');
        }
    }

    private void showProblem(@NotNull String message) {
        JOptionPane.showMessageDialog(this, message, ConnectionTransferMessages.transfer_export_title, JOptionPane.WARNING_MESSAGE);
    }
}
