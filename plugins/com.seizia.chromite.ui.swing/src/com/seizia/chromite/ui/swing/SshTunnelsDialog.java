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
import com.seizia.chromite.ModelPreferences;
import com.seizia.chromite.model.DBPDataSourceContainer;
import com.seizia.chromite.model.net.ssh.SSHSession;
import com.seizia.chromite.model.net.ssh.SSHSessionController;
import com.seizia.chromite.model.net.ssh.config.SSHHostConfiguration;
import com.seizia.chromite.model.net.ssh.config.SSHPortForwardConfiguration;
import com.seizia.chromite.model.net.ssh.registry.SSHSessionControllerDescriptor;
import com.seizia.chromite.model.net.ssh.registry.SSHSessionControllerRegistry;
import com.seizia.chromite.runtime.DBWorkbench;
import com.seizia.chromite.ui.swing.internal.ConnectionMessages;
import com.seizia.chromite.ui.swing.internal.EditorMessages;
import org.eclipse.core.runtime.jobs.Job;
import org.eclipse.osgi.util.NLS;
import org.jkiss.code.NotNull;
import org.jkiss.code.Nullable;
import org.jkiss.dbeaver.DBException;
import org.jkiss.utils.ArrayUtils;

import javax.swing.*;
import javax.swing.table.AbstractTableModel;
import java.awt.*;
import java.awt.event.KeyEvent;
import java.awt.event.MouseEvent;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;
import java.util.ConcurrentModificationException;
import java.util.List;
import java.util.Objects;
import java.util.stream.Collectors;

/**
 * Tools &gt; SSH Tunnels: the open shared SSH sessions (tunnels) with the connections that use them, closing one at a time.
 *
 * 설계 (SWT {@code SSHTunnelView}의 Swing판, 사용자 결정 D7: 도구 창이 아니라 Tools 메뉴의 대화상자):
 * <ul>
 *     <li>대상: SSH 구현(SSHJ, JSch)마다 세션 관리자({@link SSHSessionController#getSessions()})가 가진 공유 세션 전부. SWT는 활성 프로젝트의
 *     연결된 연결의 핸들러에서 관리자를 찾았지만, 그러면 연결된 연결 없이 남은 세션이 보이지 않는다(아래 닫기). 터널 공유를 끈 연결과 터널 테스트의
 *     세션은 관리자가 공유 목록에 두지 않아 SWT처럼 보이지 않는다.</li>
 *     <li>열: 서버(점프 서버 뒤의 서버도 서버의 이름, {@link SSHHostConfiguration#hostKeyHostname()}), 사용자, 점프 서버(로컬 포워드로 닿는 세션이면
 *     그 포워드를 연 세션의 서버), 로컬 포워딩(로컬 주소 → 원격 주소, 점프용 포워드 포함), 연결(연결 안 된 것은 그렇게 적음).
 *     SWT의 세 열(Destination, Used By, Port Forwards)과 같은 내용이다. 인증 방식·비밀번호·키 파일은 SWT처럼 보이지 않는다.</li>
 *     <li>모델 상태만 읽으므로(SSH 왕복 없음, 세션 잠금도 잡지 않음: 터널을 여는 동안 세션이 잠금을 오래 잡을 수 있다) SWT처럼 1초마다
 *     다시 읽고, 새로 고침 단추도 같은 길이다. 보이는 내용(행마다 세션과 다섯 칸의 글)이 같으면 표를 건드리지 않는다: 매초 표를 다시
 *     채우면 선택과 키보드 위치가 흔들리고 화면 낭독기가 표를 다시 읽을 수 있다. 바뀌면 바뀐 행만 알리고(고침·더함·뺌), 그 밖에는
 *     표 전체를 알린 뒤 같은 세션을 다시 고른다. 잘린 칸은 툴팁으로 전부 보인다.
 *     목록이 비면 목록 자리에 없다고 적는다.</li>
 *     <li>터널 닫기(SWT에는 없음): 연결된 연결이 쓰는 터널을 그대로 닫으면 그 연결의 DB 세션이 끊기고 열린 트랜잭션은 서버가 롤백한다. 그래서 한 번
 *     확인(취소가 기본)한 뒤 그 연결들을 앱의 연결 끊기 흐름으로 끊는다({@link ConnectionCommands#disconnect(Component, java.util.Collection)}:
 *     열린 트랜잭션을 한 질문으로 커밋 / 롤백 / 취소, 취소하면 아무것도 끊지 않음). 마지막 연결이 세션을 놓으면 관리자가 세션을 닫는다.
 *     결과 표의 저장하지 않은 편집은 창에 남는다(연결 끊기와 같음). 연결 중이거나 끊는 중인 연결이 있으면 닫지 않고 알린다.</li>
 *     <li>연결된 연결 없이 남은 세션(연결이 터널을 여는 도중 실패하면 앞서 연 세션이 남는다)은 확인 뒤 관리자가 바로 닫는다
 *     ({@link SSHSessionController#closeSession}). 확인 창이 열린 사이 그 연결이 연결되었거나 다시 연결하기 시작했으면 모델이 거절하고,
 *     닫지 못했다는 오류 창(원인 포함)을 보인다.</li>
 *     <li>모달 대화상자다: 가끔 여는 점검 화면이고 도킹 배치 저장을 늘리지 않는다(사용자 결정 D7).</li>
 * </ul>
 *
 * 변경 이력:
 * - 2026-12-16 최초 작성 (앱 변경 428, docs/chromite/swing-conn-advanced.md "SSH 터널 목록")
 * - 2026-12-16 검토 반영: 바뀐 것이 없으면 표·선택·접근성 이벤트를 내지 않음(가장 좁은 표 이벤트), 닫기 전 연결 목록 읽기도
 *   읽는 사이 바뀜을 견딤(readUsers)
 */
final class SshTunnelsDialog extends JDialog {

    private static final Log log = Log.getLog(SshTunnelsDialog.class);

    private record Entry(@NotNull SSHSessionController controller, @NotNull SSHSession session, @NotNull SSHHostConfiguration destination,
                         @NotNull SSHPortForwardConfiguration[] forwards, @NotNull DBPDataSourceContainer[] users) {
        @NotNull
        String server() {
            return destination.hostKeyHostname() + ":" + destination.hostKeyPort(); //$NON-NLS-1$
        }

        boolean isForwarded() {
            return !destination.hostname().equals(destination.hostKeyHostname()) || destination.port() != destination.hostKeyPort();
        }
    }

    private final EntriesModel model = new EntriesModel();
    private final JTable table = new JTable(model) {
        @Override
        protected void paintComponent(Graphics g) {
            super.paintComponent(g);
            if (getRowCount() == 0) {
                // In the list area, as SWT's view did
                String text = ConnectionMessages.tunnels_none;
                FontMetrics metrics = g.getFontMetrics();
                g.setColor(UIManager.getColor("Label.disabledForeground")); //$NON-NLS-1$
                g.drawString(text, (getWidth() - metrics.stringWidth(text)) / 2, UIScale.scale(24) + metrics.getAscent());
            }
        }

        @Override
        public String getToolTipText(@NotNull MouseEvent event) {
            // Several forwards or connections do not fit in a column
            int row = rowAtPoint(event.getPoint());
            int column = columnAtPoint(event.getPoint());
            Object value = row < 0 || column < 0 ? null : getValueAt(row, column);
            return value == null || value.toString().isEmpty() ? null : value.toString();
        }
    };
    private final JButton closeTunnelButton = new JButton(ConnectionMessages.tunnels_close);
    private final Timer timer = new Timer(1000, e -> reload());

    private SshTunnelsDialog(@NotNull Frame owner) {
        super(owner, ConnectionMessages.tunnels_title, ModalityType.APPLICATION_MODAL);
        setDefaultCloseOperation(DISPOSE_ON_CLOSE);

        table.setSelectionMode(ListSelectionModel.SINGLE_SELECTION);
        table.setFillsViewportHeight(true);
        table.setShowVerticalLines(false);
        table.getTableHeader().setReorderingAllowed(false);
        table.getAccessibleContext().setAccessibleName(ConnectionMessages.tunnels_title);
        int[] widths = {180, 90, 160, 280, 220};
        for (int i = 0; i < widths.length; i++) {
            table.getColumnModel().getColumn(i).setPreferredWidth(UIScale.scale(widths[i]));
        }
        table.getSelectionModel().addListSelectionListener(e -> {
            if (!e.getValueIsAdjusting()) {
                closeTunnelButton.setEnabled(getSelected() != null);
            }
        });

        closeTunnelButton.addActionListener(e -> closeSelected());
        JButton refreshButton = new JButton(ConnectionMessages.common_refresh, UiIcons.get("refresh")); //$NON-NLS-1$
        refreshButton.addActionListener(e -> reload());
        JButton closeButton = new JButton(EditorMessages.editor_common_close);
        closeButton.addActionListener(e -> dispose());
        JPanel buttons = new JPanel(new FlowLayout(FlowLayout.RIGHT, 6, 0));
        buttons.add(closeTunnelButton);
        buttons.add(refreshButton);
        buttons.add(closeButton);

        JPanel content = new JPanel(new BorderLayout(0, 10));
        content.setBorder(BorderFactory.createEmptyBorder(10, 12, 10, 12));
        content.add(new JScrollPane(table), BorderLayout.CENTER);
        content.add(buttons, BorderLayout.SOUTH);
        setContentPane(content);
        getRootPane().registerKeyboardAction(e -> dispose(),
            KeyStroke.getKeyStroke(KeyEvent.VK_ESCAPE, 0), JComponent.WHEN_IN_FOCUSED_WINDOW);

        // The state of the empty list; reload changes it only when the list changes
        closeTunnelButton.setEnabled(false);
        table.getAccessibleContext().setAccessibleDescription(ConnectionMessages.tunnels_none);
        reload();
        timer.start();
        setSize(UIScale.scale(980), UIScale.scale(320));
        setLocationRelativeTo(owner);
    }

    static void open(@NotNull Frame owner) {
        new SshTunnelsDialog(owner).setVisible(true);
    }

    @Override
    public void dispose() {
        timer.stop();
        super.dispose();
    }

    /**
     * Reads the sessions again. A list that shows the same as before changes nothing (no table, selection or accessibility
     * event): it is read every second, and a rebuilt table would move the keyboard lead and be announced again.
     */
    private void reload() {
        Entry selected = getSelected();
        int selectedRow = table.getSelectedRow();
        List<Entry> entries = new ArrayList<>();
        for (SSHSessionControllerDescriptor descriptor : SSHSessionControllerRegistry.getInstance().getDescriptors()) {
            SSHSessionController controller;
            try {
                controller = descriptor.getInstance();
            } catch (DBException e) {
                log.debug("SSH implementation " + descriptor.getId() + " is not available", e);
                continue;
            }
            for (SSHSession session : controller.getSessions()) {
                DBPDataSourceContainer[] users = readUsers(controller, session);
                if (users != null) {
                    entries.add(new Entry(controller, session, controller.getSessionDestination(session),
                        controller.getSessionPortForwards(session), users));
                }
            }
        }
        entries.sort(Comparator.comparing(Entry::server));
        if (!model.update(EntriesModel.describe(entries))) {
            return;
        }
        if (table.getSelectedRow() < 0 && model.getRowCount() > 0) {
            // A full change cleared the selection, or the selected tunnel went away: the same session, else the row in its place
            int index = Math.min(Math.max(selectedRow, 0), model.getRowCount() - 1);
            for (int i = 0; selected != null && i < model.getRowCount(); i++) {
                if (model.rows.get(i).entry().session() == selected.session()) {
                    index = i;
                }
            }
            table.getSelectionModel().setSelectionInterval(index, index);
        }
        String description = model.getRowCount() == 0 ? ConnectionMessages.tunnels_none : null;
        if (!Objects.equals(description, table.getAccessibleContext().getAccessibleDescription())) {
            table.getAccessibleContext().setAccessibleDescription(description);
        }
        closeTunnelButton.setEnabled(getSelected() != null);
    }

    /**
     * The connections that hold a session, or null when they changed while read: the list is read without the session's
     * lock (the session may hold it long while a tunnel opens).
     */
    @Nullable
    private static DBPDataSourceContainer[] readUsers(@NotNull SSHSessionController controller, @NotNull SSHSession session) {
        try {
            return controller.getDependentDataSources(session);
        } catch (ConcurrentModificationException e) {
            log.debug("SSH session changed while read: " + e.getMessage()); //$NON-NLS-1$
            return null;
        }
    }

    @Nullable
    private Entry getSelected() {
        int row = table.getSelectedRow();
        return row < 0 || row >= model.getRowCount() ? null : model.rows.get(row).entry();
    }

    /**
     * Disconnects the connections that use the selected tunnel (the last one closes it), or closes a tunnel no connected
     * connection uses.
     */
    private void closeSelected() {
        Entry entry = getSelected();
        if (entry == null) {
            return;
        }
        // Read again: the row may be up to a second old
        DBPDataSourceContainer[] holders = readUsers(entry.controller(), entry.session());
        if (holders == null) {
            reload();
            return;
        }
        List<DBPDataSourceContainer> users = List.of(holders);
        List<DBPDataSourceContainer> busy = users.stream()
            .filter(user -> user.isConnecting() || !ArrayUtils.isEmpty(Job.getJobManager().find(user))).toList();
        if (!busy.isEmpty()) {
            JOptionPane.showMessageDialog(this, NLS.bind(ConnectionMessages.tunnels_busy, names(busy)), ConnectionMessages.tunnels_title,
                JOptionPane.INFORMATION_MESSAGE);
            return;
        }
        List<DBPDataSourceContainer> connected = users.stream().filter(DBPDataSourceContainer::isConnected).toList();
        if (!connected.isEmpty()) {
            String list = connected.stream().map(DBPDataSourceContainer::getName).collect(Collectors.joining("\n")); //$NON-NLS-1$
            if (SwingPlatformUI.confirmChange(this, NLS.bind(ConnectionMessages.tunnels_close_confirm_used, entry.server(), list),
                ConnectionMessages.tunnels_title, ConnectionMessages.tunnels_close, JOptionPane.WARNING_MESSAGE)) {
                // Open transactions are asked about once (Commit / Roll back / Cancel); Cancel disconnects nothing
                ConnectionCommands.disconnect(this, connected);
            }
        } else if (SwingPlatformUI.confirmChange(this, NLS.bind(ConnectionMessages.tunnels_close_confirm_unused, entry.server()),
            ConnectionMessages.tunnels_title, ConnectionMessages.tunnels_close, JOptionPane.WARNING_MESSAGE)) {
            int timeout = DBWorkbench.getPlatform().getPreferenceStore().getInt(ModelPreferences.CONNECTION_VALIDATION_TIMEOUT);
            try {
                ProgressDialog.runTask(ConnectionMessages.ssh_test_close, monitor -> {
                    entry.controller().closeSession(monitor, entry.session(), timeout);
                    return null;
                });
            } catch (DBException e) {
                DBWorkbench.getPlatformUI().showError(ConnectionMessages.tunnels_title,
                    NLS.bind(ConnectionMessages.tunnels_close_error, entry.server()), e);
            }
        }
        reload();
    }

    @NotNull
    private static String names(@NotNull List<DBPDataSourceContainer> containers) {
        return containers.stream().map(DBPDataSourceContainer::getName).collect(Collectors.joining(", ")); //$NON-NLS-1$
    }

    /** A row: the session and the texts it shows. */
    private record Row(@NotNull Entry entry, @NotNull String[] cells) {
    }

    private static final class EntriesModel extends AbstractTableModel {
        private final String[] columns = {
            ConnectionMessages.tunnels_col_server, ConnectionMessages.tunnels_col_user, ConnectionMessages.tunnels_col_jump,
            ConnectionMessages.tunnels_col_forwards, ConnectionMessages.tunnels_col_connections};
        private List<Row> rows = new ArrayList<>();

        /**
         * Shows a new reading with the narrowest event: none when every row shows the same session and texts, rows
         * updated, inserted or deleted when the sessions only gained or lost a block, otherwise data changed (the
         * caller selects the same session again).
         *
         * @return whether anything changed
         */
        boolean update(@NotNull List<Row> fresh) {
            List<Row> old = rows;
            int prefix = 0;
            while (prefix < old.size() && prefix < fresh.size() && old.get(prefix).entry().session() == fresh.get(prefix).entry().session()) {
                prefix++;
            }
            int suffix = 0;
            while (suffix < old.size() - prefix && suffix < fresh.size() - prefix
                && old.get(old.size() - 1 - suffix).entry().session() == fresh.get(fresh.size() - 1 - suffix).entry().session()) {
                suffix++;
            }
            int removed = old.size() - prefix - suffix;
            int added = fresh.size() - prefix - suffix;
            if (removed > 0 && added > 0) {
                rows = fresh;
                fireTableDataChanged();
                return true;
            }
            List<Integer> updated = new ArrayList<>();
            for (int i = 0; i < prefix; i++) {
                if (!Arrays.equals(old.get(i).cells(), fresh.get(i).cells())) {
                    updated.add(i);
                }
            }
            for (int i = 1; i <= suffix; i++) {
                if (!Arrays.equals(old.get(old.size() - i).cells(), fresh.get(fresh.size() - i).cells())) {
                    updated.add(fresh.size() - i);
                }
            }
            if (removed == 0 && added == 0 && updated.isEmpty()) {
                return false;
            }
            rows = fresh;
            if (removed > 0) {
                fireTableRowsDeleted(prefix, prefix + removed - 1);
            }
            if (added > 0) {
                fireTableRowsInserted(prefix, prefix + added - 1);
            }
            for (int index : updated) {
                fireTableRowsUpdated(index, index);
            }
            return true;
        }

        @NotNull
        static List<Row> describe(@NotNull List<Entry> entries) {
            List<Row> rows = new ArrayList<>(entries.size());
            for (Entry entry : entries) {
                rows.add(new Row(entry, new String[]{
                    entry.server(), entry.destination().username(), describeJump(entry, entries),
                    describeForwards(entry.forwards()), describeUsers(entry.users())}));
            }
            return rows;
        }

        @Override
        public int getRowCount() {
            return rows.size();
        }

        @Override
        public int getColumnCount() {
            return columns.length;
        }

        @Override
        public String getColumnName(int column) {
            return columns[column];
        }

        @Override
        public Object getValueAt(int rowIndex, int columnIndex) {
            return rows.get(rowIndex).cells()[columnIndex];
        }

        /**
         * A server behind a jump server is reached through a local forward of the jump server's session: the server of the
         * session that holds that forward.
         */
        @NotNull
        private static String describeJump(@NotNull Entry entry, @NotNull List<Entry> entries) {
            if (!entry.isForwarded()) {
                return ""; //$NON-NLS-1$
            }
            SSHHostConfiguration destination = entry.destination();
            for (Entry other : entries) {
                for (SSHPortForwardConfiguration forward : other.forwards()) {
                    if (forward.localHost().equals(destination.hostname()) && forward.localPort() == destination.port()) {
                        return other.server();
                    }
                }
            }
            return destination.hostname() + ":" + destination.port(); //$NON-NLS-1$
        }

        @NotNull
        private static String describeForwards(@NotNull SSHPortForwardConfiguration[] forwards) {
            List<String> texts = new ArrayList<>();
            for (SSHPortForwardConfiguration forward : forwards) {
                texts.add(forward.localHost() + ":" + forward.localPort() + " → " + forward.remoteHost() + ":" + forward.remotePort()); //$NON-NLS-1$ //$NON-NLS-2$ //$NON-NLS-3$
            }
            texts.sort(null);
            return String.join(", ", texts); //$NON-NLS-1$
        }

        @NotNull
        private static String describeUsers(@NotNull DBPDataSourceContainer[] users) {
            List<String> texts = new ArrayList<>();
            for (DBPDataSourceContainer user : users) {
                texts.add(user.isConnected() ? user.getName() : NLS.bind(ConnectionMessages.tunnels_not_connected, user.getName()));
            }
            texts.sort(null);
            return String.join(", ", texts); //$NON-NLS-1$
        }
    }
}
