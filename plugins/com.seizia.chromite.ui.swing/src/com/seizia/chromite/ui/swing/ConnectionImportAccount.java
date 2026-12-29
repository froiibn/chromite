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
import com.seizia.chromite.registry.ConnectionTransfer.ImportEntry;
import com.seizia.chromite.registry.ConnectionTransfer.ImportFile;
import com.seizia.chromite.ui.swing.internal.ConnectionTransferMessages;
import com.seizia.chromite.utils.GeneralUtils;
import org.eclipse.osgi.util.NLS;
import org.jkiss.code.NotNull;
import org.jkiss.utils.CommonUtils;

import javax.swing.*;
import java.awt.*;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Set;
import java.util.TreeSet;
import java.util.stream.Collectors;

/**
 * Asks the account that selected connections of an import file get.
 *
 * 설계: 넘겨받은 파일의 계정은 넘긴 사람의 것이다. 사용자 이름과 비밀번호를 늘 함께 바꾼다(새 사용자 이름으로 남의 비밀번호를 시도하지 않게).
 * 덮어쓸 사용자 이름을 먼저 보인다. 사용자 이름과 비밀번호로 로그인하지 않는 연결은 바꿀 것이 없으므로 빼고 그 수를 알린다. SSH 터널의 계정은 서버의
 * 계정과 다른 것이라 건드리지 않는다. 비밀번호는 {@code char[]}로 넘기고, 가져오기가 끝나면 {@link ImportFile#clearAccounts}가 지운다.
 *
 * 변경 이력:
 * - 2026-12-29 최초 작성 (작업 1163, docs/chromite/connection-transfer.md "계정")
 */
final class ConnectionImportAccount {

    private static final int MAX_USER_NAMES = 8;

    private ConnectionImportAccount() {
    }

    /**
     * @return whether the account of a connection was set
     */
    static boolean ask(@NotNull Component parent, @NotNull ImportFile importFile, @NotNull List<ImportEntry> selected) {
        List<ImportEntry> connections = selected.stream().filter(ConnectionImportAccount::takesAccount).toList();
        if (connections.isEmpty()) {
            JOptionPane.showMessageDialog(parent, ConnectionTransferMessages.transfer_import_account_none,
                ConnectionTransferMessages.transfer_import_account, JOptionPane.INFORMATION_MESSAGE);
            return false;
        }
        Set<String> userNames = new TreeSet<>();
        for (ImportEntry entry : connections) {
            userNames.add(CommonUtils.notEmpty(entry.getAccountUserName() == null ? entry.getUserName() : entry.getAccountUserName()));
        }
        JTextField userField = new JTextField(userNames.size() == 1 ? userNames.iterator().next() : "", 24); //$NON-NLS-1$
        JPasswordField passwordField = new JPasswordField(24);
        userNames.remove(""); //$NON-NLS-1$

        DatabaseTaskDialog.FormPanel form = new DatabaseTaskDialog.FormPanel();
        List<String> lines = new ArrayList<>();
        lines.add(NLS.bind(ConnectionTransferMessages.transfer_import_account_servers, connections.size()));
        if (!userNames.isEmpty()) {
            lines.add(NLS.bind(ConnectionTransferMessages.transfer_import_account_users, getText(userNames)));
        }
        form.addFull(createNote(lines));
        form.addRow(ConnectionTransferMessages.transfer_import_account_user, userField);
        form.addRow(ConnectionTransferMessages.transfer_import_account_password, passwordField);
        lines.clear();
        lines.add(ConnectionTransferMessages.transfer_import_account_empty);
        if (connections.size() < selected.size()) {
            lines.add(NLS.bind(ConnectionTransferMessages.transfer_import_account_other, selected.size() - connections.size()));
        }
        if (connections.stream().anyMatch(ImportEntry::hasTunnel)) {
            lines.add(ConnectionTransferMessages.transfer_import_account_tunnels);
        }
        form.addFull(createNote(lines));
        SwingPlatformUI.focusWhenShown(userField);

        while (true) {
            int answer = JOptionPane.showConfirmDialog(parent, form, ConnectionTransferMessages.transfer_import_account,
                JOptionPane.OK_CANCEL_OPTION, JOptionPane.PLAIN_MESSAGE);
            char[] typed = answer == JOptionPane.OK_OPTION ? getPassword(passwordField) : new char[0];
            String userName = GeneralUtils.trimAllWhitespaces(userField.getText());
            if (answer == JOptionPane.OK_OPTION && userName.isEmpty() && typed.length > 0) {
                Arrays.fill(typed, '\0');
                JOptionPane.showMessageDialog(parent, ConnectionTransferMessages.transfer_import_account_user_missing,
                    ConnectionTransferMessages.transfer_import_account, JOptionPane.WARNING_MESSAGE);
                continue;
            }
            passwordField.setText(""); //$NON-NLS-1$
            if (answer != JOptionPane.OK_OPTION) {
                return false;
            }
            importFile.setAccount(connections, userName, typed);
            return true;
        }
    }

    /**
     * Without the spaces around it, as in the connection dialog.
     */
    @NotNull
    private static char[] getPassword(@NotNull JPasswordField field) {
        char[] password = field.getPassword();
        int start = 0;
        int end = password.length;
        while (start < end && GeneralUtils.isWhitespaceExt(password[start])) {
            start++;
        }
        while (start < end && GeneralUtils.isWhitespaceExt(password[end - 1])) {
            end--;
        }
        char[] result = Arrays.copyOfRange(password, start, end);
        Arrays.fill(password, '\0');
        return result;
    }

    /**
     * Whether the connection logs in with the user name and password it is given.
     */
    private static boolean takesAccount(@NotNull ImportEntry entry) {
        ConnectionAuthModels.Fields fields = ConnectionAuthModels.getFields(entry.getAuthModel());
        return fields.userLabel() != null && fields.passwordLabel() != null && !entry.isLoginInUrl();
    }

    @NotNull
    private static String getText(@NotNull Set<String> userNames) {
        String text = userNames.stream().limit(MAX_USER_NAMES).collect(Collectors.joining(", ")); //$NON-NLS-1$
        return userNames.size() > MAX_USER_NAMES ? text + " (+" + (userNames.size() - MAX_USER_NAMES) + ")" : text; //$NON-NLS-1$ //$NON-NLS-2$
    }

    @NotNull
    private static JComponent createNote(@NotNull List<String> lines) {
        return new WrappingNote(String.join("\n", lines), UIScale.scale(420)); //$NON-NLS-1$
    }
}
