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

import com.formdev.flatlaf.FlatClientProperties;
import com.formdev.flatlaf.util.UIScale;
import com.seizia.chromite.Log;
import com.seizia.chromite.model.DBPDataSource;
import com.seizia.chromite.model.admin.performance.PerformanceCheck;
import com.seizia.chromite.model.admin.performance.PerformanceDialect;
import com.seizia.chromite.model.admin.performance.PerformanceReport;
import com.seizia.chromite.model.admin.performance.StatementOrder;
import com.seizia.chromite.model.admin.performance.StatementSource;
import com.seizia.chromite.model.exec.jdbc.JDBCSession;
import com.seizia.chromite.model.runtime.AbstractJob;
import com.seizia.chromite.model.struct.DBSObject;
import com.seizia.chromite.model.struct.DBSObjectContainer;
import com.seizia.chromite.ui.swing.internal.ConnectionMessages;
import com.seizia.chromite.ui.swing.internal.MaintenanceViewMessages;
import com.seizia.chromite.ui.swing.internal.PerformanceViewMessages;
import org.eclipse.osgi.util.NLS;
import org.jkiss.code.NotNull;
import org.jkiss.code.Nullable;

import javax.swing.*;
import java.awt.*;
import java.awt.event.ActionEvent;
import java.text.DateFormat;
import java.util.Date;
import java.util.List;

/**
 * Activity Monitor의 Performance(성능) 탭: 확인마다 한 줄인 요약과 느린 쿼리 목록.
 *
 * 설계: 유지 관리 탭({@link MaintenancePanel})과 같은 모양이다(도구 막대, 안내 줄, 표마다 하위 탭, 상태 줄).
 * <ul>
 *     <li>서버별 질의와 "확인하지 못함"의 이유는 모델의 {@link PerformanceDialect}가 만든다. 화면은 그대로 보인다.</li>
 *     <li>요약 행을 두 번 누르면 그 확인의 목록을 연다. 막힌 세션의 목록은 Locks 탭이다(같은 것을 두 곳에 그리지 않는다).</li>
 *     <li>문장을 두 번 누르면 그 데이터베이스의 쿼리 창에 연다. 실행하지 않는다.</li>
 *     <li>자동 새로 고침이 없다. 통계를 더하는 질의가 느린 서버에 짐이 되고, 누적 값이라 자주 바뀌지 않는다.</li>
 * </ul>
 *
 * 변경 이력:
 * - 2026-12-27 최초 작성 (작업 898, docs/chromite/performance-report.md)
 * - 2026-12-27 인덱스를 읽을 데이터베이스를 늘 고를 수 있음 (작업 898)
 */
final class PerformancePanel extends JPanel {

    private static final Log log = Log.getLog(PerformancePanel.class);
    private static final Integer[] LIMITS = {25, 50, 100, 250, 500};
    private static final int DEFAULT_LIMIT = 50;

    private final AdminConnection connection;
    private final ObjectExplorerPanel.QueryWindows queryWindows;
    private final Runnable openLocks;
    private final JComboBox<StatementSource> sourceCombo = new JComboBox<>(StatementSource.values());
    private final JLabel databaseLabel = createLabel(""); //$NON-NLS-1$
    private final JComboBox<String> databaseCombo = new JComboBox<>();
    private final JComboBox<StatementOrder> orderCombo = new JComboBox<>(StatementOrder.values());
    private final JComboBox<Integer> limitCombo = new JComboBox<>(LIMITS);
    private final AccessNoticeBar noticeBar = new AccessNoticeBar();
    private final AdminGridTabs gridTabs = new AdminGridTabs();
    private final JLabel statusLabel = new JLabel(" "); //$NON-NLS-1$
    private final Action refreshAction;
    private final Action stopAction;
    private final Action openAction;
    // The running read, or null
    @Nullable
    private AbstractJob job;
    private boolean updating;
    // Null until the user picks one: the report then takes what the login may read
    @Nullable
    private StatementSource source;
    @Nullable
    private String database;

    /**
     * @param openLocks shows the Locks tab with the locks of now
     */
    PerformancePanel(@NotNull AdminConnection connection, @NotNull ObjectExplorerPanel.QueryWindows queryWindows, @NotNull Runnable openLocks) {
        super(new BorderLayout());
        this.connection = connection;
        this.queryWindows = queryWindows;
        this.openLocks = openLocks;

        JToolBar toolBar = new JToolBar();
        toolBar.setFloatable(false);
        // Four boxes do not fit in a narrow window
        toolBar.setLayout(new WrapFlowLayout(0));
        toolBar.setOpaque(false);
        toolBar.setBorder(UiSizes.createPadding(UiSizes.TOOL_WINDOW_TOOL_BAR_PADDING));
        refreshAction = createAction(ConnectionMessages.common_refresh, this::refresh);
        toolBar.add(UiIcons.createActionButton(refreshAction, "refresh")); //$NON-NLS-1$
        stopAction = createAction(PerformanceViewMessages.perfview_stop, () -> {
            if (job != null) {
                job.cancel();
            }
        });
        stopAction.setEnabled(false);
        toolBar.add(UiIcons.createActionButton(stopAction, "stop")); //$NON-NLS-1$
        toolBar.addSeparator();
        addCombo(toolBar, createLabel(PerformanceViewMessages.perfview_source_label), sourceCombo,
            PerformanceViewMessages.perfview_source_tip, () -> source = (StatementSource) sourceCombo.getSelectedItem());
        databaseCombo.setPrototypeDisplayValue("XXXXXXXXXXXXXXXX"); //$NON-NLS-1$
        addCombo(toolBar, databaseLabel, databaseCombo,
            PerformanceViewMessages.perfview_database_tip, () -> database = (String) databaseCombo.getSelectedItem());
        addCombo(toolBar, createLabel(PerformanceViewMessages.perfview_order_label), orderCombo,
            PerformanceViewMessages.perfview_order_tip, () -> { });
        limitCombo.setSelectedItem(DEFAULT_LIMIT);
        addCombo(toolBar, createLabel(MaintenanceViewMessages.maintview_limit_label), limitCombo,
            MaintenanceViewMessages.maintview_limit_tip, () -> { });
        toolBar.addSeparator();
        openAction = createAction(PerformanceViewMessages.perfview_open, () -> openRow(gridTabs.getSelectedTag()));
        openAction.setEnabled(false);
        toolBar.add(UiIcons.createActionButton(openAction, "new-query")); //$NON-NLS-1$
        showSources(false, false);

        gridTabs.setRowAction(this::openRow);
        gridTabs.addSelectionListener(() -> openAction.setEnabled(gridTabs.getSelectedTag() instanceof PerformanceReport.Statement));

        statusLabel.setBorder(BorderFactory.createEmptyBorder(UIScale.scale(4), UIScale.scale(10), UIScale.scale(4), UIScale.scale(10)));
        statusLabel.putClientProperty(FlatClientProperties.STYLE, "foreground: $Label.disabledForeground"); //$NON-NLS-1$

        JPanel north = new JPanel(new BorderLayout());
        north.setOpaque(false);
        north.add(toolBar, BorderLayout.NORTH);
        north.add(noticeBar, BorderLayout.SOUTH);
        add(north, BorderLayout.NORTH);
        add(gridTabs, BorderLayout.CENTER);
        add(statusLabel, BorderLayout.SOUTH);
    }

    @NotNull
    private static JLabel createLabel(@NotNull String text) {
        JLabel label = new JLabel(text);
        label.setBorder(BorderFactory.createEmptyBorder(0, UIScale.scale(8), 0, UIScale.scale(4)));
        return label;
    }

    @NotNull
    private static Action createAction(@NotNull String name, @NotNull Runnable task) {
        return new AbstractAction(name) {
            @Override
            public void actionPerformed(ActionEvent e) {
                task.run();
            }
        };
    }

    /**
     * Adds a box with its label as one component: a narrow tool bar never puts them on different lines.
     *
     * @param onChange takes the choice of the user, before the report is read again
     */
    private void addCombo(
        @NotNull JToolBar toolBar,
        @NotNull JLabel label,
        @NotNull JComboBox<?> combo,
        @NotNull String toolTip,
        @NotNull Runnable onChange
    ) {
        combo.setToolTipText(toolTip);
        combo.setMaximumSize(combo.getPreferredSize());
        combo.addActionListener(e -> {
            if (!updating) {
                onChange.run();
                refresh();
            }
        });
        JPanel field = new JPanel(new BorderLayout());
        field.setOpaque(false);
        field.add(label, BorderLayout.WEST);
        field.add(combo, BorderLayout.CENTER);
        toolBar.add(field);
    }

    private void showSources(boolean sources, boolean databases) {
        sourceCombo.getParent().setVisible(sources);
        databaseCombo.getParent().setVisible(databases);
    }

    private void setLoading(@Nullable AbstractJob newJob) {
        job = newJob;
        refreshAction.setEnabled(newJob == null);
        stopAction.setEnabled(newJob != null);
        for (JComboBox<?> combo : List.of(sourceCombo, databaseCombo, orderCombo, limitCombo)) {
            combo.setEnabled(newJob == null);
        }
    }

    /**
     * Reads the report (connecting first if needed).
     */
    void refresh() {
        if (job != null) {
            return;
        }
        noticeBar.setNotice(null);
        statusLabel.setText(connection.getContainer().isConnected() ? PerformanceViewMessages.perfview_reading : ConnectionMessages.common_connecting);
        statusLabel.setToolTipText(null);
        StatementOrder order = orderCombo.getSelectedItem() instanceof StatementOrder value ? value : StatementOrder.TOTAL_TIME;
        int limit = limitCombo.getSelectedItem() instanceof Integer value ? value : DEFAULT_LIMIT;
        PerformanceReport.Request request = new PerformanceReport.Request(database, source, order, limit);
        setLoading(connection.run("Read performance", (monitor, session, profile) -> { //$NON-NLS-1$
            PerformanceDialect dialect = PerformanceDialect.forDataSource(session.getDataSource());
            if (dialect == null || !(session instanceof JDBCSession jdbcSession)) {
                return null;
            }
            return new Result(dialect.getOrders(), dialect.getScopeLabel(), dialect.read(monitor, jdbcSession, profile, request));
        }, this::showReport, error -> {
            setLoading(null);
            statusLabel.setText(NLS.bind(ConnectionMessages.common_status_error, ErrorText.describeLine(error)));
            statusLabel.setToolTipText(ErrorText.describeLine(error));
            log.debug("Error reading performance", error); //$NON-NLS-1$
        }));
    }

    private record Result(@NotNull List<StatementOrder> orders, @NotNull String scopeLabel, @NotNull PerformanceReport report) {
    }

    private void showReport(@Nullable Result result) {
        setLoading(null);
        if (result == null) {
            refreshAction.setEnabled(false);
            orderCombo.setEnabled(false);
            limitCombo.setEnabled(false);
            noticeBar.setNotice(NLS.bind(PerformanceViewMessages.perfview_not_supported, connection.getContainer().getDriver().getName()));
            statusLabel.setText(" "); //$NON-NLS-1$
            return;
        }
        PerformanceReport report = result.report();
        updating = true;
        try {
            Object order = orderCombo.getSelectedItem();
            orderCombo.setModel(new DefaultComboBoxModel<>(result.orders().toArray(StatementOrder[]::new)));
            orderCombo.setSelectedItem(order);
            databaseCombo.setModel(new DefaultComboBoxModel<>(report.databases().toArray(String[]::new)));
            databaseCombo.setSelectedItem(report.database());
            if (report.source() != null) {
                sourceCombo.setSelectedItem(report.source());
            }
            databaseLabel.setText(result.scopeLabel() + ":"); //$NON-NLS-1$
            showSources(report.source() != null, !report.databases().isEmpty());
        } finally {
            updating = false;
        }
        gridTabs.showGrids(report.grids());
        statusLabel.setText(NLS.bind(ConnectionMessages.common_status_updated,
            NLS.bind(MaintenanceViewMessages.maintview_status_lists, report.grids().size()),
            DateFormat.getTimeInstance(DateFormat.MEDIUM).format(new Date())));
        statusLabel.setToolTipText(null);
    }

    private void openRow(@Nullable Object tag) {
        if (tag == PerformanceCheck.BLOCKED_SESSIONS) {
            openLocks.run();
        } else if (tag instanceof PerformanceCheck check) {
            gridTabs.selectGrid(check.getGridId());
        } else if (tag instanceof PerformanceReport.Statement statement) {
            openStatement(statement);
        }
    }

    /**
     * Opens a statement, not run, in a window whose session is in the database of the statement.
     */
    private void openStatement(@NotNull PerformanceReport.Statement statement) {
        if (statement.database() == null) {
            queryWindows.openScript(connection.getContainer(), statement.text(), 0, false);
            return;
        }
        connection.run("Find database", (monitor, session, profile) -> { //$NON-NLS-1$
            DBPDataSource dataSource = session.getDataSource();
            return dataSource instanceof DBSObjectContainer objects ? objects.getChild(monitor, statement.database()) : null;
        }, (DBSObject place) -> queryWindows.openScript(connection.getContainer(), place, statement.text(), 0, false), error -> {
            // The database is gone or closed to the login: the statement can still be read
            log.debug("Error finding the database of a statement", error); //$NON-NLS-1$
            queryWindows.openScript(connection.getContainer(), statement.text(), 0, false);
        });
    }
}
