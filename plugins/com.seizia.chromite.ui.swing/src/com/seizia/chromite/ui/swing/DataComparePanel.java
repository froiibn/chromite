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
import com.seizia.chromite.model.DBPDataSource;
import com.seizia.chromite.model.DBPEvaluationContext;
import com.seizia.chromite.model.DBUtils;
import com.seizia.chromite.model.navigator.DBNDatabaseFolder;
import com.seizia.chromite.model.navigator.DBNNode;
import com.seizia.chromite.model.runtime.AbstractJob;
import com.seizia.chromite.model.runtime.DBRProgressMonitor;
import com.seizia.chromite.model.sql.exec.SQLDataCompare;
import com.seizia.chromite.model.sql.exec.SQLDataCompare.Cell;
import com.seizia.chromite.model.sql.exec.SQLDataCompare.Comparison;
import com.seizia.chromite.model.sql.exec.SQLDataCompareScript;
import com.seizia.chromite.model.sql.exec.SQLDataCompareTables;
import com.seizia.chromite.model.struct.DBSEntity;
import com.seizia.chromite.model.struct.DBSObject;
import com.seizia.chromite.model.struct.DBSObjectContainer;
import com.seizia.chromite.model.struct.rdb.DBSView;
import com.seizia.chromite.runtime.DBWorkbench;
import com.seizia.chromite.ui.swing.internal.CompareMessages;
import com.seizia.chromite.ui.swing.internal.CoreMessages;
import com.seizia.chromite.utils.GeneralUtils;
import org.eclipse.core.runtime.IStatus;
import org.eclipse.core.runtime.Status;
import org.eclipse.osgi.util.NLS;
import org.jkiss.code.NotNull;
import org.jkiss.code.Nullable;
import org.jkiss.dbeaver.DBException;
import org.jkiss.utils.CommonUtils;

import javax.swing.*;
import javax.swing.table.AbstractTableModel;
import javax.swing.table.DefaultTableCellRenderer;
import javax.swing.tree.DefaultMutableTreeNode;
import javax.swing.tree.DefaultTreeCellRenderer;
import javax.swing.tree.DefaultTreeModel;
import javax.swing.tree.TreeCellRenderer;
import javax.swing.tree.TreePath;
import javax.swing.tree.TreeSelectionModel;
import java.awt.*;
import java.awt.event.ActionEvent;
import java.awt.event.KeyEvent;
import java.awt.event.MouseAdapter;
import java.awt.event.MouseEvent;
import java.text.NumberFormat;
import java.util.ArrayList;
import java.util.EnumSet;
import java.util.List;
import java.util.Objects;
import java.util.Set;
import java.util.function.Consumer;
import java.util.stream.Collectors;

/**
 * Data Compare 문서 탭: 두 테이블, 또는 두 스키마의 이름이 같은 테이블들의 행을 키로 맞추어 비교하고 차이를 보인다.
 *
 * 설계:
 * <ul>
 *     <li>흐름과 배치는 {@link SchemaComparePanel}과 같다: 위에 원본·대상({@link CompareSidePicker}), 가운데 갈래마다 행이 있는 트리, 아래에 고른 행의
 *     값. 값은 글이 아니라 열마다 한 줄인 표이고, 다른 열을 키 바로 아래에 모은다: 열이 많은 테이블에서도 차이가 먼저 보인다.</li>
 *     <li>비교는 {@link SQLDataCompare}가 제 연결에서 한다. 오래 걸리므로 모달 대화상자가 아니라 이 탭의 작업으로 돌고, 비교 단추가 그동안
 *     중지 단추가 된다({@link DataSearchPanel}과 같다). 고른 것이 바뀌거나 탭을 닫으면 멈춘다.</li>
 *     <li>거절과 오류는 상태 줄 한 줄로 알린다. 비교하지 않은 열과 결과에 관한 알림은 그 위의 한 줄이고, 전체는 도구 설명에 있다.</li>
 *     <li>스크립트: 갈래마다 확인란이 있고 DELETE가 될 갈래(대상에만 있음)는 처음에 꺼져 있다. {@link SQLDataCompareScript}가 만든 글을 대상 연결의
 *     새 쿼리 창에 열기만 하고 실행하지 않는다. 보이는 행은 갈래의 처음 일부여서 행마다 고르게 하지 않는다.</li>
 *     <li>여러 테이블: 트리의 맨 위가 테이블의 상태(다름, 비교하지 못함, 한쪽에만 있음, 같음)이고 그 아래가 테이블, 그 아래가 한 테이블을 비교할 때와
 *     같은 갈래다. 짝이 없거나 거절된 테이블도 이유와 함께 있다. 중지하면 끝난 테이블은 남기고 나머지는 비교하지 못함에 둔다. 테이블이나 상태의 확인란은
 *     DELETE가 될 갈래를 켜지 않는다: 삭제는 테이블마다 켠다.</li>
 *     <li>빈칸과 줄 바꿈만 다른 두 값이 같아 보이지 않도록 값 끝의 빈칸과 제어 문자는 기호로 보인다.</li>
 * </ul>
 *
 * 변경 이력:
 * - 2026-12-27 최초 작성 (작업 833, docs/chromite/data-compare.md)
 * - 2026-12-27 스크립트 생성, 좁은 창에서 고르는 칸을 두 줄로 둠 (작업 833)
 * - 2026-12-27 스키마의 여러 테이블이나 모든 테이블을 한 번에 비교함 (작업 833)
 * - 2026-12-29 라벨마다 HTML을 끄던 줄을 지움: {@link ChromiteTextUI}가 앱 전체에서 끔 (작업 1157, docs/chromite/outside-text.md)
 * - 2026-12-29 값 표가 결과 표처럼 복사됨: 화면에 없는 내부 표현({@code Text[text=…, size=0, …]})이 복사되었다
 *   (작업 1253, docs/chromite/swing-result-viewer.md "표 밖의 복사")
 */
final class DataComparePanel extends JPanel implements ToolDocument {

    /**
     * Characters of a value and of a row that the tree shows.
     */
    private static final int MAX_TREE_VALUE = 60;
    private static final int MAX_TREE_ROW = 400;
    private static final int TOOL_TIP_LINE = 100;
    /**
     * Narrower, the names in four combo boxes beside each other can't be read any more.
     */
    private static final int MIN_WIDE_FORM = 900;
    // An empty text, told from NULL and from a row that is not there
    private static final String EMPTY_TEXT = "''"; //$NON-NLS-1$
    // As the two sides of the schema compare (TextDiffView)
    private static final Color SOURCE_COLOR = new Color(0x2E, 0xA0, 0x43, 0x48);
    private static final Color TARGET_COLOR = new Color(0xE5, 0x53, 0x4B, 0x48);

    private static int documentCounter;

    private enum Kind {
        ONLY_SOURCE,
        ONLY_TARGET,
        DIFFERENT,
        NOT_COMPARED
    }

    private static final class Group {
        private final Kind kind;
        private final SQLDataCompare.Group rows;
        // What the script does with the rows, null for those it can't be made for
        @Nullable
        private final SQLDataCompareScript.Change change;
        private boolean checked;

        Group(@NotNull Kind kind, @NotNull SQLDataCompare.Group rows, @Nullable SQLDataCompareScript.Change change) {
            this.kind = kind;
            this.rows = rows;
            this.change = change;
            this.checked = change != null && change != SQLDataCompareScript.Change.DELETE;
        }
    }

    private enum TableStatus {
        DIFFERENT,
        NOT_COMPARED,
        ONLY_SOURCE,
        ONLY_TARGET,
        IDENTICAL
    }

    /**
     * A table of the tree.
     *
     * @param source null when only the target has it
     * @param target null when only the source has it
     * @param result null when it was not compared
     * @param reason why not, else null
     */
    private record Table(
        @Nullable DBSEntity source,
        @Nullable DBSEntity target,
        @Nullable SQLDataCompare.Result result,
        @Nullable String reason
    ) {
        @NotNull
        String getName() {
            return (source == null ? Objects.requireNonNull(target) : source).getName();
        }

        long getDifferences() {
            return result == null ? 0 : result.onlySource().count() + result.onlyTarget().count() + result.different().count();
        }

        @NotNull
        TableStatus getStatus() {
            return source == null ? TableStatus.ONLY_TARGET : target == null ? TableStatus.ONLY_SOURCE
                : result == null || getDifferences() == 0 && result.notCompared().count() > 0 ? TableStatus.NOT_COMPARED
                : getDifferences() > 0 ? TableStatus.DIFFERENT : TableStatus.IDENTICAL;
        }
    }

    /**
     * The tables with the same status.
     */
    private record StatusGroup(@NotNull TableStatus status, int count) {
    }

    private final ObjectExplorerPanel.QueryWindows host;
    private final CompareSidePicker sourcePicker = new CompareSidePicker(true, this::clearResult, this::showError);
    private final CompareSidePicker targetPicker = new CompareSidePicker(true, this::clearResult, this::showError);
    private final JButton compareButton = new JButton(CompareMessages.compare_button);
    private final JButton generateButton = new JButton(CompareMessages.compare_generate);
    private final JLabel statusLabel = new JLabel(CompareMessages.compare_data_hint);
    private final JLabel noteLabel = new JLabel();
    private final DefaultMutableTreeNode treeRoot = new DefaultMutableTreeNode();
    private final DefaultTreeModel treeModel = new DefaultTreeModel(treeRoot);
    private RowRenderer rowRenderer;
    private final JTree tree = new JTree(treeModel) {
        @Override
        public void updateUI() {
            super.updateUI();
            // The renderer is not in the component tree: a new one takes the colors of the new theme
            rowRenderer = new RowRenderer();
            setCellRenderer(rowRenderer);
        }

        // Also what typing searches in
        @Override
        public String convertValueToText(Object value, boolean selected, boolean expanded, boolean leaf, int row, boolean hasFocus) {
            return getNodeText(value);
        }

        // Rows are wider than the tab. Choosing one must not move the beginning of all rows out of sight
        @Override
        public void scrollRectToVisible(Rectangle bounds) {
            super.scrollRectToVisible(new Rectangle(0, bounds.y, 1, bounds.height));
        }
    };
    private final ValueModel valueModel = new ValueModel();
    private final JTable valueTable = new JTable(valueModel) {
        @Override
        public void updateUI() {
            super.updateUI();
            setDefaultRenderer(Object.class, new ValueRenderer());
        }
    };
    // The table whose name, notes and values are shown
    @Nullable
    private Table shownTable;
    @Nullable
    private AbstractJob job;
    private int serial;

    /**
     * Opens a new Data Compare tab.
     *
     * @param selectedNodes nodes selected in Object Explorer: their tables, or their database or schema, are the first source
     */
    static void open(@NotNull ObjectExplorerPanel.QueryWindows host, @NotNull List<DBNNode> selectedNodes) {
        CompareSidePicker.Tables tables = findTables(selectedNodes);
        DBSObjectContainer initial = selectedNodes.isEmpty() ? null : SchemaComparePanel.findContainer(selectedNodes.getFirst());
        host.openToolDocument("dataCompare#" + (++documentCounter), () -> new DataComparePanel(host, initial, tables)); //$NON-NLS-1$
    }

    /**
     * The tables that the nodes stand for: tables of one parent, or all tables of a schema, a database or its folder of
     * tables. Null for other nodes.
     */
    @Nullable
    static CompareSidePicker.Tables findTables(@NotNull List<DBNNode> nodes) {
        DataSearchPanel.Scope scope = DataSearchPanel.findScope(nodes);
        if (scope == null) {
            return null;
        }
        if (scope.tables() != null) {
            return scope.tables().stream().allMatch(CompareSidePicker::isTable)
                ? new CompareSidePicker.Tables(scope.tables().stream().map(DBSObject::getName).collect(Collectors.toSet())) : null;
        }
        Class<?> children = scope.parent() instanceof DBNDatabaseFolder folder ? folder.getChildrenClass() : null;
        return children != null && DBSView.class.isAssignableFrom(children) ? null : CompareSidePicker.Tables.ALL;
    }

    private DataComparePanel(
        @NotNull ObjectExplorerPanel.QueryWindows host,
        @Nullable DBSObjectContainer initial,
        @Nullable CompareSidePicker.Tables tables
    ) {
        super(new BorderLayout());
        this.host = host;
        sourcePicker.setOtherSide(targetPicker);
        targetPicker.setOtherSide(sourcePicker);

        compareButton.addActionListener(e -> {
            if (job != null) {
                stop();
            } else {
                compare();
            }
        });
        JButton swapButton = new JButton(CompareMessages.compare_swap);
        swapButton.setToolTipText(CompareMessages.compare_swap_tip);
        swapButton.addActionListener(e -> swap());

        JPanel form = new JPanel(new GridBagLayout());
        form.setOpaque(false);
        form.setBorder(BorderFactory.createEmptyBorder(UIScale.scale(10), UIScale.scale(12), UIScale.scale(6), UIScale.scale(12)));
        // Below, unlike the schema compare: beside four combo boxes there is no room for them
        JPanel buttons = new JPanel(new FlowLayout(FlowLayout.LEFT, 0, 0));
        buttons.setOpaque(false);
        buttons.add(compareButton);
        buttons.add(Box.createHorizontalStrut(UIScale.scale(6)));
        buttons.add(swapButton);
        CompareSidePicker.foldWhenNarrow(this, MIN_WIDE_FORM, folded -> fillForm(form, buttons, folded));

        tree.setRootVisible(false);
        tree.setShowsRootHandles(true);
        // Thousands of rows: only those on screen are measured
        tree.setLargeModel(true);
        tree.setRowHeight(tree.getFontMetrics(tree.getFont()).getHeight() + UIScale.scale(4));
        tree.getSelectionModel().setSelectionMode(TreeSelectionModel.SINGLE_TREE_SELECTION);
        tree.addTreeSelectionListener(e -> showValues());
        tree.addMouseListener(new MouseAdapter() {
            @Override
            public void mousePressed(MouseEvent e) {
                TreePath path = tree.getPathForLocation(e.getX(), e.getY());
                Rectangle bounds = path == null ? null : tree.getPathBounds(path);
                if (bounds != null && SwingUtilities.isLeftMouseButton(e) && e.getX() < bounds.x + rowRenderer.getCheckWidth()) {
                    toggle(path);
                }
            }
        });
        tree.getInputMap(JComponent.WHEN_FOCUSED).put(KeyStroke.getKeyStroke(KeyEvent.VK_SPACE, 0), "chromite.toggle"); //$NON-NLS-1$
        tree.getActionMap().put("chromite.toggle", new AbstractAction() { //$NON-NLS-1$
            @Override
            public void actionPerformed(ActionEvent e) {
                toggle(tree.getSelectionPath());
            }
        });
        // The renderer's tool tip says what checking the rows of the target does
        ToolTipManager.sharedInstance().registerComponent(tree);
        JScrollPane treeScroll = new JScrollPane(tree);
        treeScroll.setBorder(BorderFactory.createEmptyBorder());
        treeScroll.setPreferredSize(new Dimension(UIScale.scale(600), UIScale.scale(260)));

        valueTable.setTransferHandler(new ResultSetCopyFormats.TableCopyHandler() {
            @Nullable
            @Override
            protected Object getCellValue(@NotNull JTable table, int row, int column) {
                Object value = super.getCellValue(table, row, column);
                return value instanceof SQLDataCompare.Text text ? getCopyText(text) : value;
            }
        });
        valueTable.setShowGrid(false);
        valueTable.setIntercellSpacing(new Dimension(0, 0));
        valueTable.setFillsViewportHeight(true);
        valueTable.getTableHeader().setReorderingAllowed(false);
        valueTable.getColumnModel().getColumn(0).setPreferredWidth(UIScale.scale(160));
        valueTable.getColumnModel().getColumn(1).setPreferredWidth(UIScale.scale(360));
        valueTable.getColumnModel().getColumn(2).setPreferredWidth(UIScale.scale(360));
        JScrollPane valueScroll = new JScrollPane(valueTable);
        valueScroll.setBorder(BorderFactory.createEmptyBorder());
        valueScroll.setPreferredSize(new Dimension(UIScale.scale(600), UIScale.scale(260)));

        JSplitPane split = new JSplitPane(JSplitPane.VERTICAL_SPLIT, treeScroll, valueScroll);
        split.setResizeWeight(0.55);
        split.setBorder(BorderFactory.createEmptyBorder());

        noteLabel.setVisible(false);
        noteLabel.setIcon(UiIcons.get("info")); //$NON-NLS-1$
        noteLabel.setBorder(BorderFactory.createEmptyBorder(0, 0, UIScale.scale(4), 0));
        generateButton.setToolTipText(CompareMessages.compare_generate_tip);
        generateButton.setEnabled(false);
        generateButton.addActionListener(e -> generateScript());
        JPanel statusBar = new JPanel(new BorderLayout(UIScale.scale(8), 0));
        statusBar.setBorder(BorderFactory.createEmptyBorder(UIScale.scale(4), UIScale.scale(12), UIScale.scale(6), UIScale.scale(12)));
        statusBar.add(noteLabel, BorderLayout.NORTH);
        statusBar.add(statusLabel, BorderLayout.CENTER);
        statusBar.add(generateButton, BorderLayout.EAST);

        add(form, BorderLayout.NORTH);
        add(split, BorderLayout.CENTER);
        add(statusBar, BorderLayout.SOUTH);
        setStatus(CompareMessages.compare_data_hint, false);

        if (initial != null) {
            SwingUtilities.invokeLater(() -> sourcePicker.select(initial, tables));
        }
    }

    private void fillForm(@NotNull JPanel form, @NotNull JPanel buttons, boolean folded) {
        form.removeAll();
        sourcePicker.addRow(form, 0, CompareMessages.compare_label_source, folded);
        targetPicker.addRow(form, 2, CompareMessages.compare_label_target, folded);
        GridBagConstraints constraints = new GridBagConstraints();
        constraints.gridx = 1;
        constraints.gridy = 4;
        constraints.gridwidth = GridBagConstraints.REMAINDER;
        constraints.anchor = GridBagConstraints.WEST;
        constraints.insets = new Insets(UIScale.scale(4), 0, 0, 0);
        form.add(buttons, constraints);
        form.revalidate();
        form.repaint();
    }

    private void swap() {
        DBSObjectContainer source = sourcePicker.getContainer();
        DBSObjectContainer target = targetPicker.getContainer();
        CompareSidePicker.Tables sourceTables = sourcePicker.getSelection();
        CompareSidePicker.Tables targetTables = targetPicker.getSelection();
        if (target != null) {
            sourcePicker.select(target, targetTables);
        }
        if (source != null) {
            targetPicker.select(source, sourceTables);
        }
    }

    //////////////////////////////////////////////////////////
    // Compare

    // Something else was chosen, or a new comparison starts
    private void clearResult() {
        serial++;
        if (job != null) {
            job.cancelUnneeded();
            jobEnded();
        }
        generateButton.setEnabled(false);
        treeRoot.removeAllChildren();
        treeRoot.setUserObject(null);
        treeModel.reload();
        valueModel.set(List.of());
        showTable(null);
        setHint(CompareMessages.compare_data_hint);
    }

    // What was asked for and not found comes first
    private void setHint(@NotNull String hint) {
        String missing = sourcePicker.getMissing() != null ? sourcePicker.getMissing() : targetPicker.getMissing();
        setStatus(missing != null ? missing : hint, missing != null);
    }

    private void compare() {
        sourcePicker.refresh();
        targetPicker.refresh();
        if (sourcePicker.getSelection() == null || targetPicker.getSelection() == null) {
            setHint(CompareMessages.compare_data_choose_both);
            return;
        }
        DBSEntity source = sourcePicker.getTable();
        DBSEntity target = targetPicker.getTable();
        boolean several = source == null || target == null;
        List<DBSEntity> sources = several ? sourcePicker.getTables() : List.of(source);
        List<DBSEntity> targets = several ? targetPicker.getTables() : List.of(target);
        clearResult();
        int current = serial;
        setStatus(CompareMessages.compare_data_connecting, false);
        compareButton.setText(CompareMessages.compare_data_stop);
        job = new AbstractJob("Compare data") { //$NON-NLS-1$
            @NotNull
            @Override
            protected IStatus run(@NotNull DBRProgressMonitor monitor) {
                List<SQLDataCompareTables.Compared> finished = new ArrayList<>();
                SQLDataCompareTables.Pairs tables = null;
                String failure = null;
                try {
                    tables = several ? SQLDataCompareTables.pair(monitor, sources, targets)
                        : new SQLDataCompareTables.Pairs(List.of(new SQLDataCompareTables.Pair(source, target)), List.of(), List.of());
                    List<SQLDataCompareTables.Pair> pairs = tables.pairs();
                    SQLDataCompareTables.compare(monitor, pairs, (index, sourceRows, targetRows) -> SwingUtilities.invokeLater(() -> {
                        if (current == serial && !isCanceled()) {
                            String rows = NLS.bind(CompareMessages.compare_data_reading, format(sourceRows), format(targetRows));
                            setStatus(!several ? rows : NLS.bind(CompareMessages.compare_data_reading_table,
                                new Object[]{format(index + 1), format(pairs.size()), pairs.get(index).source().getName(), rows}), false);
                        }
                    }), finished::add);
                } catch (Throwable e) {
                    // Not logged: an error of a driver may name a value
                    failure = monitor.isCanceled() ? CompareMessages.compare_data_stopped : ErrorText.describeLine(e);
                }
                SQLDataCompareTables.Pairs found = tables;
                String reason = failure;
                boolean canceled = reason != null && monitor.isCanceled();
                SwingUtilities.invokeLater(() -> {
                    if (current == serial) {
                        jobEnded();
                        showResult(several, found, finished, reason, canceled);
                    }
                });
                return Status.OK_STATUS;
            }
        };
        job.setCancelErrorHandler(e -> SwingUtilities.invokeLater(() -> {
            if (current == serial && job != null) {
                setStatus(NLS.bind(CoreMessages.progress_cancel_failed, ErrorText.describeLine(e)), true);
            }
        }));
        job.schedule();
    }

    private void jobEnded() {
        job = null;
        compareButton.setText(CompareMessages.compare_button);
    }

    private void stop() {
        if (job != null) {
            setStatus(CompareMessages.compare_data_stopping, false);
            job.cancelByUser();
        }
    }

    private void setStatus(@NotNull String text, boolean warning) {
        statusLabel.setText(text);
        statusLabel.setToolTipText(warning ? text : null);
        statusLabel.setIcon(warning ? UiIcons.get("warning") : null); //$NON-NLS-1$
        statusLabel.putClientProperty(FlatClientProperties.STYLE, warning ? null : "foreground: $Label.disabledForeground"); //$NON-NLS-1$
    }

    @NotNull
    private static String format(long number) {
        return NumberFormat.getIntegerInstance().format(number);
    }

    /**
     * @param pairs    null when they could not be found
     * @param reason   why the pairs that are not finished were not compared, else null
     * @param canceled by the user
     */
    private void showResult(
        boolean several,
        @Nullable SQLDataCompareTables.Pairs pairs,
        @NotNull List<SQLDataCompareTables.Compared> finished,
        @Nullable String reason,
        boolean canceled
    ) {
        if (pairs == null) {
            setStatus(CommonUtils.notEmpty(reason), !canceled);
            return;
        }
        List<Table> tables = new ArrayList<>();
        for (int i = 0; i < pairs.pairs().size(); i++) {
            SQLDataCompareTables.Pair pair = pairs.pairs().get(i);
            SQLDataCompareTables.Compared compared = i < finished.size() ? finished.get(i) : null;
            tables.add(new Table(pair.source(), pair.target(), compared == null ? null : compared.result(),
                compared == null ? reason : compared.error() == null ? null : ErrorText.describeLine(compared.error())));
        }
        if (!several) {
            Table table = tables.getFirst();
            if (table.result() == null) {
                setStatus(table.reason(), !canceled);
            } else {
                showOneTable(table);
            }
            return;
        }
        if (finished.isEmpty() && reason != null) {
            // Holds for all of them
            setStatus(reason, !canceled);
            return;
        }
        pairs.onlySource().forEach(table -> tables.add(new Table(table, null, null, null)));
        pairs.onlyTarget().forEach(table -> tables.add(new Table(null, table, null, null)));
        showTables(tables, canceled);
    }

    private void showOneTable(@NotNull Table table) {
        SQLDataCompare.Result result = Objects.requireNonNull(table.result());
        treeRoot.setUserObject(table);
        addGroups(treeRoot, result);
        treeModel.reload();
        for (int i = treeRoot.getChildCount() - 1; i >= 0; i--) {
            tree.expandRow(i);
        }
        showTable(table);

        long notCompared = result.notCompared().count();
        String summary = table.getDifferences() == 0 && notCompared == 0
            ? NLS.bind(CompareMessages.compare_data_no_differences, format(result.equalCount()))
            : NLS.bind(CompareMessages.compare_data_summary, format(table.getDifferences()), format(result.equalCount()));
        setStatus(notCompared == 0 ? summary : NLS.bind(CompareMessages.compare_data_summary_not_compared, summary, format(notCompared)), false);
        generateButton.setEnabled(table.getDifferences() > 0);
        if (treeRoot.getChildCount() > 0) {
            tree.setSelectionRow(1);
        }
    }

    private static void addGroups(@NotNull DefaultMutableTreeNode parent, @NotNull SQLDataCompare.Result result) {
        for (Group group : List.of(new Group(Kind.ONLY_SOURCE, result.onlySource(), SQLDataCompareScript.Change.INSERT),
            new Group(Kind.ONLY_TARGET, result.onlyTarget(), SQLDataCompareScript.Change.DELETE),
            new Group(Kind.DIFFERENT, result.different(), SQLDataCompareScript.Change.UPDATE),
            new Group(Kind.NOT_COMPARED, result.notCompared(), null))) {
            if (group.rows.count() > 0) {
                DefaultMutableTreeNode groupNode = new DefaultMutableTreeNode(group);
                group.rows.rows().forEach(row -> groupNode.add(new DefaultMutableTreeNode(row, false)));
                parent.add(groupNode);
            }
        }
    }

    private void showTables(@NotNull List<Table> tables, boolean stopped) {
        List<TreePath> open = new ArrayList<>();
        List<String> summary = new ArrayList<>();
        if (stopped) {
            summary.add(CompareMessages.compare_data_stopped);
        }
        boolean different = false;
        for (TableStatus status : TableStatus.values()) {
            List<Table> members = tables.stream().filter(table -> table.getStatus() == status).toList();
            if (members.isEmpty()) {
                continue;
            }
            StatusGroup group = new StatusGroup(status, members.size());
            DefaultMutableTreeNode statusNode = new DefaultMutableTreeNode(group);
            treeRoot.add(statusNode);
            summary.add(getStatusText(group));
            for (Table table : members) {
                DefaultMutableTreeNode tableNode = new DefaultMutableTreeNode(table);
                statusNode.add(tableNode);
                if (table.result() != null && status != TableStatus.IDENTICAL) {
                    addGroups(tableNode, table.result());
                    // So that every check box is seen. The rows of all tables would be too many lines
                    open.add(new TreePath(tableNode.getPath()));
                }
            }
            if (status == TableStatus.NOT_COMPARED || status == TableStatus.ONLY_SOURCE || status == TableStatus.ONLY_TARGET) {
                open.add(new TreePath(statusNode.getPath()));
            }
            different |= status == TableStatus.DIFFERENT;
        }
        treeModel.reload();
        open.forEach(tree::expandPath);
        setStatus(tables.isEmpty() ? CompareMessages.compare_data_no_tables : String.join("  ", summary), //$NON-NLS-1$
            tables.stream().anyMatch(table -> table.getStatus() == TableStatus.NOT_COMPARED));
        generateButton.setEnabled(different);
        tree.setSelectionRow(0);
    }

    @Nullable
    private static Object getItem(@Nullable Object node) {
        return node instanceof DefaultMutableTreeNode treeNode ? treeNode.getUserObject() : null;
    }

    /**
     * The changes that the check box of a node stands for: that of a group, else those below it that delete nothing. Rows
     * are deleted only where the user says so for the very table.
     */
    @NotNull
    private static List<Group> getChanges(@Nullable Object node) {
        Object item = getItem(node);
        if (item instanceof Group group) {
            return group.change == null ? List.of() : List.of(group);
        }
        List<Group> changes = new ArrayList<>();
        if (item instanceof Table || item instanceof StatusGroup) {
            forEachGroup((DefaultMutableTreeNode) node, group -> {
                if (group.change != null && group.change != SQLDataCompareScript.Change.DELETE) {
                    changes.add(group);
                }
            });
        }
        return changes;
    }

    private static void forEachGroup(@NotNull DefaultMutableTreeNode parent, @NotNull Consumer<Group> action) {
        for (int i = 0; i < parent.getChildCount(); i++) {
            DefaultMutableTreeNode child = (DefaultMutableTreeNode) parent.getChildAt(i);
            if (child.getUserObject() instanceof Group group) {
                action.accept(group);
            } else {
                forEachGroup(child, action);
            }
        }
    }

    private void toggle(@Nullable TreePath path) {
        List<Group> changes = path == null ? List.of() : getChanges(path.getLastPathComponent());
        boolean checked = changes.stream().anyMatch(group -> group.checked);
        changes.forEach(group -> group.checked = !checked);
        tree.repaint();
    }

    // The tables with a checked group
    private void addChecked(@NotNull DefaultMutableTreeNode node, @NotNull List<SQLDataCompareScript.Table> tables) {
        if (node.getUserObject() instanceof Table table) {
            Set<SQLDataCompareScript.Change> changes = EnumSet.noneOf(SQLDataCompareScript.Change.class);
            forEachGroup(node, group -> {
                if (group.checked) {
                    changes.add(group.change);
                }
            });
            if (!changes.isEmpty()) {
                tables.add(new SQLDataCompareScript.Table(table.source(), table.target(), table.result(), changes));
            }
            return;
        }
        for (int i = 0; i < node.getChildCount(); i++) {
            addChecked((DefaultMutableTreeNode) node.getChildAt(i), tables);
        }
    }

    private void generateScript() {
        List<SQLDataCompareScript.Table> tables = new ArrayList<>();
        addChecked(treeRoot, tables);
        if (tables.isEmpty()) {
            setStatus(CompareMessages.compare_nothing_checked, false);
            return;
        }
        SQLDataCompareScript.Script script;
        try {
            script = ProgressDialog.runTask(CompareMessages.compare_progress_script, monitor -> SQLDataCompareScript.create(monitor, tables));
        } catch (DBException e) {
            if (!ErrorText.isUserCancel(e)) {
                setStatus(ErrorText.describeLine(e), true);
            }
            return;
        }
        List<String> texts = new ArrayList<>();
        texts.add(script.text() == null ? CompareMessages.compare_data_script_empty : NLS.bind(CompareMessages.compare_data_script,
            new Object[]{format(script.inserts()), format(script.updates()), format(script.deletes())}));
        for (SQLDataCompareScript.LeftOut table : script.leftOut()) {
            texts.add(NLS.bind(CompareMessages.compare_data_script_left_out, table.target().getName(), ErrorText.describeLine(table.error())));
        }
        if (script.changed() > 0) {
            texts.add(NLS.bind(CompareMessages.compare_data_script_changed, format(script.changed())));
        }
        if (script.notExact() > 0) {
            texts.add(NLS.bind(CompareMessages.compare_data_script_not_exact, format(script.notExact())));
        }
        setStatus(String.join("  ", texts), script.text() == null || script.notExact() > 0 || !script.leftOut().isEmpty()); //$NON-NLS-1$
        if (script.text() != null) {
            DBSEntity target = tables.getFirst().target();
            DBPDataSource dataSource = Objects.requireNonNull(target.getDataSource());
            // Never run here: the user reviews the script in the query window and runs it there
            host.openScript(dataSource.getContainer(), target, script.text(), 0, false);
        }
    }

    /**
     * Shows which table the values are of, and what is to know about its result.
     */
    private void showTable(@Nullable Table table) {
        shownTable = table;
        setHeaders(table == null || table.source() == null ? CompareMessages.compare_data_source
                : NLS.bind(CompareMessages.compare_ddl_source, describe(table.source())),
            table == null || table.target() == null ? CompareMessages.compare_data_target
                : NLS.bind(CompareMessages.compare_ddl_target, describe(table.target())));
        List<String> notes = new ArrayList<>();
        SQLDataCompare.Result result = table == null ? null : table.result();
        if (result != null) {
            notes.addAll(result.notes());
            if (!result.skippedColumns().isEmpty()) {
                notes.add(NLS.bind(CompareMessages.compare_data_skipped,
                    String.join(", ", result.skippedColumns().stream().map(column -> column.name() + " (" + column.reason() + ")").toList()))); //$NON-NLS-1$ //$NON-NLS-2$ //$NON-NLS-3$
            }
        } else if (table != null && table.reason() != null) {
            notes.add(table.reason());
        }
        noteLabel.setText(String.join("  ", notes)); //$NON-NLS-1$
        noteLabel.setToolTipText(result == null ? noteLabel.getText() : getNoteToolTip(result));
        noteLabel.setVisible(!notes.isEmpty());
    }

    private void setHeaders(@NotNull String source, @NotNull String target) {
        valueTable.getColumnModel().getColumn(1).setHeaderValue(source);
        valueTable.getColumnModel().getColumn(2).setHeaderValue(target);
        valueTable.getTableHeader().repaint();
    }

    // One column to a line; the whole list of a wide table would not fit on the screen
    @NotNull
    private static String getNoteToolTip(@NotNull SQLDataCompare.Result result) {
        int shown = 30;
        List<String> lines = new ArrayList<>(result.notes());
        result.skippedColumns().stream().limit(shown).forEach(column -> lines.add(column.name() + ": " + column.reason())); //$NON-NLS-1$
        if (result.skippedColumns().size() > shown) {
            lines.add("\u2026"); //$NON-NLS-1$
        }
        return String.join("\n", lines); //$NON-NLS-1$
    }

    @NotNull
    private static String describe(@NotNull DBSEntity table) {
        DBPDataSource dataSource = table.getDataSource();
        return (dataSource == null ? "" : dataSource.getContainer().getName() + " / ") //$NON-NLS-1$ //$NON-NLS-2$
            + DBUtils.getObjectFullName(table, DBPEvaluationContext.UI);
    }

    private void showError(@NotNull String message, @NotNull DBException e) {
        // The user's own cancel shows nothing: showError leaves it out (ErrorText.isUserCancel)
        DBWorkbench.getPlatformUI().showError(CompareMessages.compare_data_title, message, e);
    }

    @Nullable
    private static Table findTable(@NotNull TreePath path) {
        for (TreePath parent = path; parent != null; parent = parent.getParentPath()) {
            if (getItem(parent.getLastPathComponent()) instanceof Table table) {
                return table;
            }
        }
        return null;
    }

    private void showValues() {
        TreePath path = tree.getSelectionPath();
        Table table = path == null ? null : findTable(path);
        if (table != shownTable) {
            showTable(table);
        }
        if (table == null || table.result() == null || !(getItem(path.getLastPathComponent()) instanceof SQLDataCompare.Row row)) {
            valueModel.set(List.of());
            return;
        }
        SQLDataCompare.Result result = table.result();
        boolean source = row.cells().isEmpty() || row.cells().getFirst().source() != null;
        boolean target = row.cells().isEmpty() || row.cells().getFirst().target() != null;
        List<ValueRow> rows = new ArrayList<>();
        for (int i = 0; i < row.key().size(); i++) {
            SQLDataCompare.Text text = new SQLDataCompare.Text(row.key().get(i));
            rows.add(new ValueRow(result.keyColumns().get(i), true, new Cell(source ? text : null, target ? text : null, Comparison.EQUAL)));
        }
        for (Comparison comparison : List.of(Comparison.DIFFERENT, Comparison.UNKNOWN, Comparison.EQUAL)) {
            for (int i = 0; i < row.cells().size(); i++) {
                if (row.cells().get(i).comparison() == comparison) {
                    rows.add(new ValueRow(result.columns().get(i), false, row.cells().get(i)));
                }
            }
        }
        valueModel.set(rows);
        valueTable.scrollRectToVisible(new Rectangle());
    }

    //////////////////////////////////////////////////////////
    // Texts

    /**
     * "id 5 — amount: source 1.50, target 2.50"
     */
    @NotNull
    private static String getRowText(@NotNull SQLDataCompare.Result result, @NotNull SQLDataCompare.Row row) {
        StringBuilder text = new StringBuilder();
        for (int i = 0; i < row.key().size(); i++) {
            text.append(i == 0 ? "" : ", ").append(result.keyColumns().get(i)).append(' ') //$NON-NLS-1$ //$NON-NLS-2$
                .append(getTreeText(new SQLDataCompare.Text(row.key().get(i))));
        }
        String separator = " \u2014 "; //$NON-NLS-1$
        for (int i = 0; i < row.cells().size() && text.length() < MAX_TREE_ROW; i++) {
            Cell cell = row.cells().get(i);
            String column = result.columns().get(i);
            if (cell.source() == null || cell.target() == null) {
                SQLDataCompare.Text value = cell.source() == null ? cell.target() : cell.source();
                if (!value.isNull()) {
                    text.append(separator).append(column).append(' ').append(getTreeText(value));
                    separator = ", "; //$NON-NLS-1$
                }
            } else if (cell.comparison() != Comparison.EQUAL) {
                text.append(separator).append(cell.comparison() == Comparison.UNKNOWN ? NLS.bind(CompareMessages.compare_data_unknown, column)
                    : NLS.bind(CompareMessages.compare_difference, new Object[]{column, getTreeText(cell.source()), getTreeText(cell.target())}));
                separator = "; "; //$NON-NLS-1$
            }
        }
        return text.toString();
    }

    @NotNull
    private static String getTreeText(@NotNull SQLDataCompare.Text value) {
        String text = getText(value);
        return (text.length() <= MAX_TREE_VALUE ? text : text.substring(0, GeneralUtils.characterEnd(text, MAX_TREE_VALUE)) + "\u2026") //$NON-NLS-1$
            + getType(value);
    }

    @NotNull
    private static String getValueText(@NotNull SQLDataCompare.Text value) {
        return getText(value) + getType(value);
    }

    @NotNull
    private static String getType(@NotNull SQLDataCompare.Text value) {
        return value.type().isEmpty() ? "" : " (" + value.type() + ")"; //$NON-NLS-1$ //$NON-NLS-2$ //$NON-NLS-3$
    }

    @NotNull
    private static String getText(@NotNull SQLDataCompare.Text value) {
        if (value.isNull()) {
            return ResultSetGrid.NULL_VALUE.toString();
        }
        if (value.text() == null) {
            return NLS.bind(CompareMessages.compare_data_not_read, format(value.size()));
        }
        if (value.text().isEmpty()) {
            return EMPTY_TEXT;
        }
        return (value.cutBefore() ? "\u2026" : "") + showSpaces(value.text(), !value.cutAfter()) + (value.cutAfter() ? "\u2026" : ""); //$NON-NLS-1$ //$NON-NLS-2$ //$NON-NLS-3$ //$NON-NLS-4$
    }

    // The value itself, without the signs that only the screen needs; those of a cut stay, as the rest is not kept
    @NotNull
    private static Object getCopyText(@NotNull SQLDataCompare.Text value) {
        return value.isNull() ? ResultSetGrid.NULL_VALUE
            : value.text() == null ? getText(value)
            : (value.cutBefore() ? "\u2026" : "") + value.text() + (value.cutAfter() ? "\u2026" : ""); //$NON-NLS-1$ //$NON-NLS-2$ //$NON-NLS-3$ //$NON-NLS-4$
    }

    // In one line, and so that spaces at the end and control characters can be told from nothing
    @NotNull
    private static String showSpaces(@NotNull String text, boolean end) {
        int textEnd = end ? text.stripTrailing().length() : text.length();
        StringBuilder shown = new StringBuilder(text.length());
        for (int i = 0; i < text.length(); i++) {
            char c = text.charAt(i);
            shown.append(switch (c) {
                case '\n' -> '\u21B5';
                case '\r' -> '\u240D';
                case '\t' -> '\u21E5';
                case ' ' -> i >= textEnd ? '\u00B7' : ' ';
                default -> c < ' ' ? (char) ('\u2400' + c) : c;
            });
        }
        return shown.toString();
    }

    //////////////////////////////////////////////////////////
    // ToolDocument

    @NotNull
    @Override
    public String getTitle() {
        return CompareMessages.compare_data_title;
    }

    @NotNull
    @Override
    public String getToolTip() {
        return CompareMessages.compare_data_tooltip;
    }

    @NotNull
    @Override
    public Icon getIcon() {
        return UiIcons.get("table"); //$NON-NLS-1$
    }

    @Override
    public void dispose() {
        serial++;
        if (job != null) {
            job.cancelUnneeded();
        }
    }

    //////////////////////////////////////////////////////////
    // Rendering

    @NotNull
    private static String getNodeText(@Nullable Object node) {
        Object item = getItem(node);
        if (item instanceof Group group) {
            return getGroupText(group.kind, group.rows, true);
        }
        if (item instanceof StatusGroup group) {
            return getStatusText(group);
        }
        if (item instanceof Table table) {
            return getTableText(table);
        }
        Table table = item instanceof SQLDataCompare.Row ? findTable(new TreePath(((DefaultMutableTreeNode) node).getPath())) : null;
        return table == null || table.result() == null ? "" : getRowText(table.result(), (SQLDataCompare.Row) item); //$NON-NLS-1$
    }

    @NotNull
    private static String getGroupText(@NotNull Kind kind, @NotNull SQLDataCompare.Group rows, boolean withRows) {
        String count = format(rows.count());
        return NLS.bind(switch (kind) {
            case ONLY_SOURCE -> CompareMessages.compare_group_only_source;
            case ONLY_TARGET -> CompareMessages.compare_group_only_target;
            case DIFFERENT -> CompareMessages.compare_group_different;
            case NOT_COMPARED -> CompareMessages.compare_data_group_not_compared;
        }, !withRows || rows.rows().size() == rows.count() ? count
            : NLS.bind(CompareMessages.compare_data_group_first, count, format(rows.rows().size())));
    }

    @NotNull
    private static String getStatusText(@NotNull StatusGroup group) {
        return NLS.bind(switch (group.status()) {
            case DIFFERENT -> CompareMessages.compare_data_tables_different;
            case NOT_COMPARED -> CompareMessages.compare_data_tables_not_compared;
            case ONLY_SOURCE -> CompareMessages.compare_data_tables_only_source;
            case ONLY_TARGET -> CompareMessages.compare_data_tables_only_target;
            case IDENTICAL -> CompareMessages.compare_data_tables_identical;
        }, format(group.count()));
    }

    /**
     * "orders — Only in source (3), Different (5)"
     */
    @NotNull
    private static String getTableText(@NotNull Table table) {
        SQLDataCompare.Result result = table.result();
        List<String> texts = new ArrayList<>();
        if (result != null) {
            List<SQLDataCompare.Group> groups = List.of(result.onlySource(), result.onlyTarget(), result.different(), result.notCompared());
            for (int i = 0; i < groups.size(); i++) {
                if (groups.get(i).count() > 0) {
                    texts.add(getGroupText(Kind.values()[i], groups.get(i), false));
                }
            }
            if (texts.isEmpty()) {
                texts.add(NLS.bind(CompareMessages.compare_data_table_identical, format(result.equalCount())));
            }
            if (!result.skippedColumns().isEmpty()) {
                texts.add(NLS.bind(CompareMessages.compare_data_table_skipped, format(result.skippedColumns().size())));
            }
        } else if (table.reason() != null) {
            texts.add(table.reason());
        }
        return texts.isEmpty() ? table.getName() : table.getName() + " \u2014 " + String.join(", ", texts); //$NON-NLS-1$ //$NON-NLS-2$
    }

    /**
     * A row, or a check box and the name of a group or a table.
     */
    private static final class RowRenderer extends JPanel implements TreeCellRenderer {
        private final JCheckBox check = new JCheckBox();
        private final DefaultTreeCellRenderer label = new DefaultTreeCellRenderer();

        RowRenderer() {
            super(new BorderLayout(0, 0));
            setOpaque(false);
            check.setOpaque(false);
            add(check, BorderLayout.WEST);
            add(label, BorderLayout.CENTER);
        }

        int getCheckWidth() {
            return check.getPreferredSize().width;
        }

        @Override
        public Component getTreeCellRendererComponent(JTree tree, Object value, boolean selected, boolean expanded, boolean leaf, int row, boolean hasFocus) {
            label.getTreeCellRendererComponent(tree, value, selected, expanded, leaf, row, false);
            label.setIcon(null);
            List<Group> changes = getChanges(value);
            check.setVisible(!changes.isEmpty());
            check.setSelected(changes.stream().anyMatch(group -> group.checked));
            setToolTipText(getItem(value) instanceof Group group && group.change == SQLDataCompareScript.Change.DELETE
                ? CompareMessages.compare_data_delete_tip : null);
            return this;
        }
    }

    private record ValueRow(@NotNull String column, boolean key, @NotNull Cell cell) {
    }

    private static final class ValueModel extends AbstractTableModel {
        private List<ValueRow> rows = List.of();

        void set(@NotNull List<ValueRow> rows) {
            this.rows = rows;
            fireTableDataChanged();
        }

        @NotNull
        ValueRow get(int row) {
            return rows.get(row);
        }

        @Override
        public int getRowCount() {
            return rows.size();
        }

        @Override
        public int getColumnCount() {
            return 3;
        }

        @Override
        public String getColumnName(int column) {
            return switch (column) {
                case 0 -> CompareMessages.compare_kind_column;
                case 1 -> CompareMessages.compare_data_source;
                default -> CompareMessages.compare_data_target;
            };
        }

        @Nullable
        @Override
        public Object getValueAt(int row, int column) {
            ValueRow value = rows.get(row);
            return switch (column) {
                case 0 -> value.column();
                case 1 -> value.cell().source();
                default -> value.cell().target();
            };
        }
    }

    private static final class ValueRenderer extends DefaultTableCellRenderer {

        @Override
        public Component getTableCellRendererComponent(JTable table, Object value, boolean selected, boolean focused, int row, int column) {
            SQLDataCompare.Text text = value instanceof SQLDataCompare.Text shown ? shown : null;
            String shownText = text != null ? getValueText(text) : value instanceof String name ? name : ""; //$NON-NLS-1$
            super.getTableCellRendererComponent(table, shownText, selected, false, row, column);
            ValueRow valueRow = ((ValueModel) table.getModel()).get(row);
            setIcon(column == 0 ? UiIcons.get(valueRow.key() ? "primary-key" : "column") : null); //$NON-NLS-1$ //$NON-NLS-2$
            if (!selected) {
                Cell cell = valueRow.cell();
                boolean different = column > 0 && cell.comparison() == Comparison.DIFFERENT && cell.source() != null && cell.target() != null;
                setBackground(different ? mix(table.getBackground(), column == 1 ? SOURCE_COLOR : TARGET_COLOR) : table.getBackground());
                setForeground(text != null && (text.text() == null || text.text().isEmpty()) ? UIManager.getColor("Chromite.secondaryForeground") : table.getForeground()); //$NON-NLS-1$
            }
            setToolTipText(shownText.isEmpty() ? null : wrap(shownText));
            return this;
        }

        // A long value in lines that fit on the screen
        @NotNull
        private static String wrap(@NotNull String text) {
            StringBuilder lines = new StringBuilder();
            for (int from = 0; from < text.length(); ) {
                int end = GeneralUtils.characterEnd(text, Math.min(from + TOOL_TIP_LINE, text.length()));
                lines.append(from == 0 ? "" : "\n").append(text, from, end); //$NON-NLS-1$ //$NON-NLS-2$
                from = end;
            }
            return lines.toString();
        }

        // The renderer paints its background opaque
        @NotNull
        private static Color mix(@NotNull Color background, @NotNull Color color) {
            int alpha = color.getAlpha();
            return new Color((background.getRed() * (255 - alpha) + color.getRed() * alpha) / 255,
                (background.getGreen() * (255 - alpha) + color.getGreen() * alpha) / 255,
                (background.getBlue() * (255 - alpha) + color.getBlue() * alpha) / 255);
        }
    }
}
