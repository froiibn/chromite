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
import com.seizia.chromite.model.app.DBPDataSourceRegistry;
import com.seizia.chromite.ui.swing.internal.ConnectionMessages;
import com.seizia.chromite.ui.swing.internal.ConnectionTransferMessages;
import org.eclipse.osgi.util.NLS;
import org.jkiss.code.NotNull;
import org.jkiss.code.Nullable;

import javax.swing.*;
import java.awt.*;
import java.awt.event.KeyEvent;
import java.util.List;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * Test Connections: the registered servers to test and the result of each of them in the same list.
 *
 * 설계: 고르기와 결과를 한 목록({@link ServerCheckList})에 둔다. 결과를 보고 체크를 바꾸어 다시 테스트할 수 있고 창이 하나 더 필요하지 않다.
 * 테스트는 {@link ConnectionTestRun}이 하고, 사용자가 "테스트"를 누를 때만 시작한다. 창을 닫으면 남은 테스트를 그만둔다.
 *
 * 변경 이력:
 * - 2026-12-29 최초 작성(작업 1164, docs/chromite/connection-transfer.md "연결 테스트")
 */
final class ConnectionTestDialog extends JDialog {

    private final ServerCheckList list;
    private final JButton selectAllButton = new JButton(ConnectionTransferMessages.transfer_export_select_all);
    private final JButton selectNoneButton = new JButton(ConnectionTransferMessages.transfer_export_select_none);
    private final JButton testButton = new JButton(ConnectionMessages.test_servers_button);
    private final JButton stopButton = new JButton(ConnectionMessages.test_servers_stop);
    private final JButton closeButton = new JButton(ConnectionMessages.test_servers_close);
    private final JLabel summaryLabel = new JLabel(" "); //$NON-NLS-1$
    private final AtomicBoolean updateQueued = new AtomicBoolean();
    @Nullable
    private ConnectionTestRun run;

    private ConnectionTestDialog(@Nullable Window owner, @NotNull DBPDataSourceRegistry registry, @Nullable Object preselect) {
        super(owner, ConnectionMessages.test_servers_title, ModalityType.APPLICATION_MODAL);
        list = new ServerCheckList(registry, true,
            new ServerCheckList.ResultColumn(ConnectionMessages.test_servers_result, this::getResultText));
        list.preselect(preselect);
        JScrollPane scrollPane = new JScrollPane(list);
        scrollPane.setPreferredSize(new Dimension(UIScale.scale(860), UIScale.scale(360)));
        selectAllButton.addActionListener(e -> list.setAllChecked(true));
        selectNoneButton.addActionListener(e -> list.setAllChecked(false));
        JPanel selectButtons = new JPanel(new FlowLayout(FlowLayout.LEFT, 6, 0));
        selectButtons.add(selectAllButton);
        selectButtons.add(selectNoneButton);
        JPanel belowList = new JPanel(new BorderLayout());
        belowList.add(selectButtons, BorderLayout.WEST);
        belowList.add(summaryLabel, BorderLayout.EAST);

        testButton.addActionListener(e -> test());
        stopButton.addActionListener(e -> stop());
        closeButton.addActionListener(e -> dispose());
        JPanel buttons = new JPanel(new FlowLayout(FlowLayout.RIGHT, 6, 0));
        buttons.add(testButton);
        buttons.add(stopButton);
        buttons.add(closeButton);

        JPanel listPanel = new JPanel(new BorderLayout(0, 6));
        listPanel.add(new JLabel(ConnectionMessages.test_servers_choose), BorderLayout.NORTH);
        listPanel.add(scrollPane, BorderLayout.CENTER);
        listPanel.add(belowList, BorderLayout.SOUTH);
        JPanel content = new JPanel(new BorderLayout(0, 16));
        // Dialog insets of docs/chromite/design-spec.md "11. 대화상자" (10, 12)
        content.setBorder(BorderFactory.createEmptyBorder(10, 12, 10, 12));
        content.add(listPanel, BorderLayout.CENTER);
        content.add(buttons, BorderLayout.SOUTH);
        setContentPane(content);
        getRootPane().setDefaultButton(testButton);
        getRootPane().registerKeyboardAction(e -> dispose(),
            KeyStroke.getKeyStroke(KeyEvent.VK_ESCAPE, 0), JComponent.WHEN_IN_FOCUSED_WINDOW);
        list.getModel().addTableModelListener(e -> updateButtons());
        updateButtons();
        pack();
        setLocationRelativeTo(owner);
        list.showFirstChecked();
    }

    /**
     * @param preselect a group to check alone; null checks every server
     */
    static void open(@NotNull Component parent, @NotNull DBPDataSourceRegistry registry, @Nullable Object preselect) {
        new ConnectionTestDialog(SwingUtilities.getWindowAncestor(parent), registry, preselect).setVisible(true);
    }

    /**
     * Closing the window ends its test: nobody sees the results anymore.
     */
    @Override
    public void dispose() {
        if (isTesting()) {
            stop();
        }
        super.dispose();
    }

    private void test() {
        List<DBPDataSourceContainer> servers = list.getConnections();
        if (servers.isEmpty() || isTesting()) {
            return;
        }
        run = new ConnectionTestRun(servers, this::queueUpdate);
        run.start();
        update();
        // Enter does nothing while the test runs
        getRootPane().setDefaultButton(null);
        stopButton.requestFocusInWindow();
    }

    private void stop() {
        if (run != null) {
            run.stop();
        }
    }

    /**
     * Enter closes the window now: the same servers are tested again only on purpose.
     */
    private void testEnded() {
        getRootPane().setDefaultButton(closeButton);
        closeButton.requestFocusInWindow();
    }

    private boolean isTesting() {
        return run != null && !run.isDone();
    }

    @NotNull
    private String getResultText(@NotNull DBPDataSourceContainer server) {
        ConnectionTestRun.Result result = run == null ? null : run.getResult(server);
        return result == null ? "" : result.text(); //$NON-NLS-1$
    }

    /**
     * Results come from the threads of the test, many at once: one repaint shows them.
     */
    private void queueUpdate() {
        if (updateQueued.compareAndSet(false, true)) {
            SwingUtilities.invokeLater(() -> {
                updateQueued.set(false);
                boolean wasTesting = stopButton.isEnabled();
                update();
                if (wasTesting && !isTesting()) {
                    testEnded();
                }
            });
        }
    }

    private void update() {
        list.repaintRows();
        updateButtons();
        if (run != null) {
            summaryLabel.setText(NLS.bind(ConnectionMessages.test_servers_summary, new Object[] {
                run.count(ConnectionTestRun.State.CONNECTED),
                run.count(ConnectionTestRun.State.FAILED),
                run.count(ConnectionTestRun.State.NOT_TESTED)}));
        }
    }

    private void updateButtons() {
        boolean testing = isTesting();
        list.setEnabled(!testing);
        selectAllButton.setEnabled(!testing);
        selectNoneButton.setEnabled(!testing);
        testButton.setEnabled(!testing && !list.getConnections().isEmpty());
        stopButton.setEnabled(testing);
    }
}
