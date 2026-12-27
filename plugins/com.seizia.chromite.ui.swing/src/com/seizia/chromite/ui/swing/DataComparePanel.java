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
import com.seizia.chromite.model.navigator.DBNNode;
import com.seizia.chromite.model.runtime.AbstractJob;
import com.seizia.chromite.model.runtime.DBRProgressMonitor;
import com.seizia.chromite.model.sql.exec.SQLDataCompare;
import com.seizia.chromite.model.sql.exec.SQLDataCompare.Cell;
import com.seizia.chromite.model.sql.exec.SQLDataCompare.Comparison;
import com.seizia.chromite.model.struct.DBSEntity;
import com.seizia.chromite.model.struct.DBSObject;
import com.seizia.chromite.model.struct.DBSObjectContainer;
import com.seizia.chromite.model.struct.DBSWrapper;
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

import javax.swing.*;
import javax.swing.table.AbstractTableModel;
import javax.swing.table.DefaultTableCellRenderer;
import javax.swing.tree.DefaultMutableTreeNode;
import javax.swing.tree.DefaultTreeCellRenderer;
import javax.swing.tree.DefaultTreeModel;
import javax.swing.tree.TreePath;
import javax.swing.tree.TreeSelectionModel;
import java.awt.*;
import java.text.NumberFormat;
import java.util.ArrayList;
import java.util.List;

/**
 * Data Compare 문서 탭: 두 테이블의 행을 키로 맞추어 비교하고 차이를 보인다.
 *
 * 설계:
 * <ul>
 *     <li>흐름과 배치는 {@link SchemaComparePanel}과 같다: 위에 원본·대상({@link CompareSidePicker}), 가운데 갈래마다 행이 있는 트리, 아래에 고른 행의
 *     값. 값은 글이 아니라 열마다 한 줄인 표이고, 다른 열을 키 바로 아래에 모은다: 열이 많은 테이블에서도 차이가 먼저 보인다.</li>
 *     <li>비교는 {@link SQLDataCompare}가 제 연결에서 한다. 오래 걸리므로 모달 대화상자가 아니라 이 탭의 작업으로 돌고, 비교 단추가 그동안
 *     중지 단추가 된다({@link DataSearchPanel}과 같다). 고른 것이 바뀌거나 탭을 닫으면 멈춘다.</li>
 *     <li>거절과 오류는 상태 줄 한 줄로 알린다. 비교하지 않은 열과 결과에 관한 알림은 그 위의 한 줄이고, 전체는 도구 설명에 있다.</li>
 *     <li>빈칸과 줄 바꿈만 다른 두 값이 같아 보이지 않도록 값 끝의 빈칸과 제어 문자는 기호로 보인다.</li>
 * </ul>
 *
 * 변경 이력:
 * - 2026-12-27 최초 작성 (작업 833, docs/chromite/data-compare.md)
 */
final class DataComparePanel extends JPanel implements ToolDocument {

    /**
     * Characters of a value and of a row that the tree shows.
     */
    private static final int MAX_TREE_VALUE = 60;
    private static final int MAX_TREE_ROW = 400;
    private static final int TOOL_TIP_LINE = 100;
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

    private record Group(@NotNull Kind kind, @NotNull SQLDataCompare.Group rows) {
    }

    private final CompareSidePicker sourcePicker = new CompareSidePicker(true, this::clearResult, this::showError);
    private final CompareSidePicker targetPicker = new CompareSidePicker(true, this::clearResult, this::showError);
    private final JButton compareButton = new JButton(CompareMessages.compare_button);
    private final JLabel statusLabel = new JLabel(CompareMessages.compare_data_hint);
    private final JLabel noteLabel = new JLabel();
    private final DefaultMutableTreeNode treeRoot = new DefaultMutableTreeNode();
    private final DefaultTreeModel treeModel = new DefaultTreeModel(treeRoot);
    private final JTree tree = new JTree(treeModel) {
        @Override
        public void updateUI() {
            super.updateUI();
            // The renderer is not in the component tree: a new one takes the colors of the new theme
            setCellRenderer(new RowRenderer());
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
    @Nullable
    private SQLDataCompare.Result result;
    @Nullable
    private AbstractJob job;
    private int serial;

    /**
     * Opens a new Data Compare tab.
     *
     * @param selectedNode node selected in Object Explorer: its table, or its database or schema, is the first source
     */
    static void open(@NotNull ObjectExplorerPanel.QueryWindows host, @Nullable DBNNode selectedNode) {
        DBSObject object = selectedNode instanceof DBSWrapper wrapper ? wrapper.getObject() : null;
        String table = CompareSidePicker.isTable(object) ? object.getName() : null;
        DBSObjectContainer initial = SchemaComparePanel.findContainer(selectedNode);
        host.openToolDocument("dataCompare#" + (++documentCounter), () -> new DataComparePanel(initial, table)); //$NON-NLS-1$
    }

    private DataComparePanel(@Nullable DBSObjectContainer initial, @Nullable String table) {
        super(new BorderLayout());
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
        sourcePicker.addRow(form, 0, CompareMessages.compare_label_source);
        targetPicker.addRow(form, 1, CompareMessages.compare_label_target);
        // Below, unlike the schema compare: beside four combo boxes there is no room for them
        JPanel buttons = new JPanel(new FlowLayout(FlowLayout.LEFT, 0, 0));
        buttons.setOpaque(false);
        buttons.add(compareButton);
        buttons.add(Box.createHorizontalStrut(UIScale.scale(6)));
        buttons.add(swapButton);
        GridBagConstraints buttonConstraints = new GridBagConstraints();
        buttonConstraints.gridx = 1;
        buttonConstraints.gridy = 2;
        buttonConstraints.gridwidth = GridBagConstraints.REMAINDER;
        buttonConstraints.anchor = GridBagConstraints.WEST;
        buttonConstraints.insets = new Insets(UIScale.scale(4), 0, 0, 0);
        form.add(buttons, buttonConstraints);

        tree.setRootVisible(false);
        tree.setShowsRootHandles(true);
        // Thousands of rows: only those on screen are measured
        tree.setLargeModel(true);
        tree.setRowHeight(tree.getFontMetrics(tree.getFont()).getHeight() + UIScale.scale(4));
        tree.getSelectionModel().setSelectionMode(TreeSelectionModel.SINGLE_TREE_SELECTION);
        tree.addTreeSelectionListener(e -> showValues());
        JScrollPane treeScroll = new JScrollPane(tree);
        treeScroll.setBorder(BorderFactory.createEmptyBorder());
        treeScroll.setPreferredSize(new Dimension(UIScale.scale(600), UIScale.scale(260)));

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

        for (JLabel label : List.of(noteLabel, statusLabel)) {
            label.putClientProperty("html.disable", Boolean.TRUE); //$NON-NLS-1$
        }
        noteLabel.setVisible(false);
        noteLabel.setIcon(UiIcons.get("info")); //$NON-NLS-1$
        noteLabel.setBorder(BorderFactory.createEmptyBorder(0, 0, UIScale.scale(4), 0));
        JPanel statusBar = new JPanel(new BorderLayout());
        statusBar.setBorder(BorderFactory.createEmptyBorder(UIScale.scale(4), UIScale.scale(12), UIScale.scale(6), UIScale.scale(12)));
        statusBar.add(noteLabel, BorderLayout.NORTH);
        statusBar.add(statusLabel, BorderLayout.CENTER);

        add(form, BorderLayout.NORTH);
        add(split, BorderLayout.CENTER);
        add(statusBar, BorderLayout.SOUTH);
        setStatus(CompareMessages.compare_data_hint, false);

        if (initial != null) {
            SwingUtilities.invokeLater(() -> sourcePicker.select(initial, table));
        }
    }

    private void swap() {
        DBSObjectContainer source = sourcePicker.getContainer();
        DBSObjectContainer target = targetPicker.getContainer();
        String sourceTable = sourcePicker.getTable() == null ? null : sourcePicker.getTable().getName();
        String targetTable = targetPicker.getTable() == null ? null : targetPicker.getTable().getName();
        if (target != null) {
            sourcePicker.select(target, targetTable);
        }
        if (source != null) {
            targetPicker.select(source, sourceTable);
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
        result = null;
        treeRoot.removeAllChildren();
        treeModel.reload();
        valueModel.set(List.of());
        setHeaders(CompareMessages.compare_data_source, CompareMessages.compare_data_target);
        noteLabel.setVisible(false);
        setStatus(CompareMessages.compare_data_hint, false);
    }

    private void compare() {
        sourcePicker.refresh();
        targetPicker.refresh();
        DBSEntity source = sourcePicker.getTable();
        DBSEntity target = targetPicker.getTable();
        if (source == null || target == null) {
            setStatus(CompareMessages.compare_data_choose_both, false);
            return;
        }
        clearResult();
        int current = serial;
        setStatus(CompareMessages.compare_data_connecting, false);
        compareButton.setText(CompareMessages.compare_data_stop);
        job = new AbstractJob("Compare data") { //$NON-NLS-1$
            @NotNull
            @Override
            protected IStatus run(@NotNull DBRProgressMonitor monitor) {
                SQLDataCompare.Result compared = null;
                String failure = null;
                try {
                    compared = SQLDataCompare.compare(monitor, source, target, (sourceRows, targetRows) -> SwingUtilities.invokeLater(() -> {
                        if (current == serial && !isCanceled()) {
                            setStatus(NLS.bind(CompareMessages.compare_data_reading, format(sourceRows), format(targetRows)), false);
                        }
                    }));
                } catch (Throwable e) {
                    // Not logged: an error of a driver may name a value
                    failure = monitor.isCanceled() ? null : ErrorText.describeLine(e);
                }
                SQLDataCompare.Result finished = compared;
                String error = failure;
                SwingUtilities.invokeLater(() -> {
                    if (current == serial) {
                        jobEnded();
                        if (finished != null) {
                            showResult(finished, source, target);
                        } else {
                            setStatus(error != null ? error : CompareMessages.compare_data_stopped, error != null);
                        }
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

    private void showResult(@NotNull SQLDataCompare.Result compared, @NotNull DBSEntity source, @NotNull DBSEntity target) {
        result = compared;
        List<TreePath> groups = new ArrayList<>();
        for (Group group : List.of(new Group(Kind.ONLY_SOURCE, compared.onlySource()), new Group(Kind.ONLY_TARGET, compared.onlyTarget()),
            new Group(Kind.DIFFERENT, compared.different()), new Group(Kind.NOT_COMPARED, compared.notCompared()))) {
            if (group.rows().count() == 0) {
                continue;
            }
            DefaultMutableTreeNode groupNode = new DefaultMutableTreeNode(group);
            group.rows().rows().forEach(row -> groupNode.add(new DefaultMutableTreeNode(row, false)));
            treeRoot.add(groupNode);
            groups.add(new TreePath(groupNode.getPath()));
        }
        treeModel.reload();
        groups.forEach(tree::expandPath);
        setHeaders(NLS.bind(CompareMessages.compare_ddl_source, describe(source)), NLS.bind(CompareMessages.compare_ddl_target, describe(target)));

        List<String> notes = new ArrayList<>(compared.notes());
        if (!compared.skippedColumns().isEmpty()) {
            notes.add(NLS.bind(CompareMessages.compare_data_skipped,
                String.join(", ", compared.skippedColumns().stream().map(column -> column.name() + " (" + column.reason() + ")").toList()))); //$NON-NLS-1$ //$NON-NLS-2$ //$NON-NLS-3$
        }
        noteLabel.setText(String.join("  ", notes)); //$NON-NLS-1$
        noteLabel.setToolTipText(getNoteToolTip(compared));
        noteLabel.setVisible(!notes.isEmpty());

        long differences = compared.onlySource().count() + compared.onlyTarget().count() + compared.different().count();
        long notCompared = compared.notCompared().count();
        String summary = differences == 0 && notCompared == 0
            ? NLS.bind(CompareMessages.compare_data_no_differences, format(compared.equalCount()))
            : NLS.bind(CompareMessages.compare_data_summary, format(differences), format(compared.equalCount()));
        setStatus(notCompared == 0 ? summary : NLS.bind(CompareMessages.compare_data_summary_not_compared, summary, format(notCompared)), false);
        if (!groups.isEmpty()) {
            tree.setSelectionRow(1);
        }
    }

    private void setHeaders(@NotNull String source, @NotNull String target) {
        valueTable.getColumnModel().getColumn(1).setHeaderValue(source);
        valueTable.getColumnModel().getColumn(2).setHeaderValue(target);
        valueTable.getTableHeader().repaint();
    }

    // One column to a line; the whole list of a wide table would not fit on the screen
    @NotNull
    private static String getNoteToolTip(@NotNull SQLDataCompare.Result compared) {
        int shown = 30;
        List<String> lines = new ArrayList<>(compared.notes());
        compared.skippedColumns().stream().limit(shown).forEach(column -> lines.add(column.name() + ": " + column.reason())); //$NON-NLS-1$
        if (compared.skippedColumns().size() > shown) {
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

    private void showValues() {
        TreePath path = tree.getSelectionPath();
        SQLDataCompare.Result compared = result;
        if (path == null || compared == null
            || !(((DefaultMutableTreeNode) path.getLastPathComponent()).getUserObject() instanceof SQLDataCompare.Row row)) {
            valueModel.set(List.of());
            return;
        }
        boolean source = row.cells().isEmpty() || row.cells().getFirst().source() != null;
        boolean target = row.cells().isEmpty() || row.cells().getFirst().target() != null;
        List<ValueRow> rows = new ArrayList<>();
        for (int i = 0; i < row.key().size(); i++) {
            SQLDataCompare.Text text = new SQLDataCompare.Text(row.key().get(i));
            rows.add(new ValueRow(compared.keyColumns().get(i), true, new Cell(source ? text : null, target ? text : null, Comparison.EQUAL)));
        }
        for (Comparison comparison : List.of(Comparison.DIFFERENT, Comparison.UNKNOWN, Comparison.EQUAL)) {
            for (int i = 0; i < row.cells().size(); i++) {
                if (row.cells().get(i).comparison() == comparison) {
                    rows.add(new ValueRow(compared.columns().get(i), false, row.cells().get(i)));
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
    private static String getRowText(@NotNull SQLDataCompare.Result compared, @NotNull SQLDataCompare.Row row) {
        StringBuilder text = new StringBuilder();
        for (int i = 0; i < row.key().size(); i++) {
            text.append(i == 0 ? "" : ", ").append(compared.keyColumns().get(i)).append(' ') //$NON-NLS-1$ //$NON-NLS-2$
                .append(getTreeText(new SQLDataCompare.Text(row.key().get(i))));
        }
        String separator = " \u2014 "; //$NON-NLS-1$
        for (int i = 0; i < row.cells().size() && text.length() < MAX_TREE_ROW; i++) {
            Cell cell = row.cells().get(i);
            String column = compared.columns().get(i);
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
    private String getNodeText(@Nullable Object value) {
        Object item = value instanceof DefaultMutableTreeNode node ? node.getUserObject() : null;
        if (item instanceof Group group) {
            String count = format(group.rows().count());
            return NLS.bind(switch (group.kind()) {
                case ONLY_SOURCE -> CompareMessages.compare_group_only_source;
                case ONLY_TARGET -> CompareMessages.compare_group_only_target;
                case DIFFERENT -> CompareMessages.compare_group_different;
                case NOT_COMPARED -> CompareMessages.compare_data_group_not_compared;
            }, group.rows().rows().size() == group.rows().count() ? count
                : NLS.bind(CompareMessages.compare_data_group_first, count, format(group.rows().rows().size())));
        }
        return item instanceof SQLDataCompare.Row row && result != null ? getRowText(result, row) : ""; //$NON-NLS-1$
    }

    private static final class RowRenderer extends DefaultTreeCellRenderer {

        RowRenderer() {
            putClientProperty("html.disable", Boolean.TRUE); //$NON-NLS-1$
        }

        @Override
        public Component getTreeCellRendererComponent(JTree tree, Object value, boolean selected, boolean expanded, boolean leaf, int row, boolean hasFocus) {
            super.getTreeCellRendererComponent(tree, value, selected, expanded, leaf, row, false);
            setIcon(null);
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

        ValueRenderer() {
            putClientProperty("html.disable", Boolean.TRUE); //$NON-NLS-1$
        }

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
