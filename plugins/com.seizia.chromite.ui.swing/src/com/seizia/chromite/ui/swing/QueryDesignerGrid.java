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
import com.seizia.chromite.ui.swing.internal.GridFilterMessages;
import com.seizia.chromite.ui.swing.internal.QueryDesignerMessages;
import org.jkiss.code.NotNull;
import org.jkiss.code.Nullable;
import com.seizia.chromite.model.sql.builder.SQLSelectBuilder;

import javax.swing.*;
import javax.swing.table.AbstractTableModel;
import javax.swing.table.DefaultTableCellRenderer;
import javax.swing.table.TableCellEditor;
import javax.swing.table.TableCellRenderer;
import java.awt.*;
import java.awt.event.ActionEvent;
import java.awt.event.KeyEvent;
import java.awt.event.MouseEvent;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

/**
 * The column grid of the query designer: a line for each column with its alias, output, sort, group and condition.
 *
 * 설계:
 * <ul>
 *     <li>모양과 편집은 테이블 디자이너의 표({@link DesignerTable})와 같다: 치는 것으로는 편집이 시작되지 않고 F2나 두 번 누르기로 시작한다.</li>
 *     <li>내용은 {@link QueryDesignerModel}에만 있다. 그룹 칸은 고른 것이 아니라 SQL에 쓰인 것을 보인다. 다른 줄의 함수 때문에 GROUP BY에 들어간 열이
 *     그룹을 나누는 것을 볼 수 있어야 한다.</li>
 *     <li>쓸 수 없는 값은 칸에 그대로 두고 오류 색으로 보인다. 까닭은 도구 설명에 있다.</li>
 * </ul>
 *
 * 변경 이력:
 * - 2026-12-29 최초 작성 (docs/chromite/query-designer.md "열 표")
 * - 2026-12-29 읽은 문장의 식과 조건 줄: 통째로 보이고 고치지 않음 (docs/chromite/query-designer.md "쿼리 창의 문장")
 */
final class QueryDesignerGrid extends JTable {

    private static final int ROW_HEIGHT = 24;

    /**
     * The widths show all columns with the tool windows open at the window's first size, in both languages.
     */
    private enum Column {
        NAME(QueryDesignerMessages.qd_column, 96),
        LABEL(QueryDesignerMessages.qd_label, 54),
        OUTPUT(QueryDesignerMessages.qd_output, 58),
        SORT(QueryDesignerMessages.qd_sort, 72),
        SORT_POSITION(QueryDesignerMessages.qd_sort_position, 52),
        GROUP(QueryDesignerMessages.qd_group, 118),
        OPERATOR(GridFilterMessages.gridfilter_condition, 74),
        VALUE(GridFilterMessages.gridfilter_value_hint, 70),
        END_VALUE(QueryDesignerMessages.qd_end_value, 52);

        private final String title;
        private final int width;

        Column(@NotNull String title, int width) {
            this.title = title;
            this.width = width;
        }
    }

    /**
     * What the grid tells the designer.
     */
    interface Listener {
        /**
         * The user changed a line.
         */
        void queryChanged();

        /**
         * The tool tip of a condition that drops the rows an outer join kept.
         */
        @NotNull
        String getLostRowsToolTip(@NotNull List<SQLSelectBuilder.LostRows> lostRows);
    }

    private final Listener listener;
    @Nullable
    private QueryDesignerModel model;

    QueryDesignerGrid(@NotNull Listener listener) {
        this.listener = listener;
        setModel(new LineModel());
        setRowHeight(UIScale.scale(ROW_HEIGHT));
        setShowVerticalLines(true);
        setShowHorizontalLines(false);
        setIntercellSpacing(new Dimension(1, 0));
        setFillsViewportHeight(true);
        setAutoResizeMode(AUTO_RESIZE_OFF);
        getTableHeader().setReorderingAllowed(false);
        if (getTableHeader().getDefaultRenderer() instanceof JLabel headerRenderer) {
            headerRenderer.setHorizontalAlignment(SwingConstants.LEFT);
        }
        for (Column column : Column.values()) {
            getColumnModel().getColumn(column.ordinal()).setPreferredWidth(UIScale.scale(column.width));
        }
        putClientProperty("JTable.autoStartsEdit", Boolean.FALSE); //$NON-NLS-1$
        putClientProperty("terminateEditOnFocusLost", Boolean.TRUE); //$NON-NLS-1$

        Action removeAction = new AbstractAction(QueryDesignerMessages.qd_remove) {
            @Override
            public void actionPerformed(ActionEvent e) {
                change(() -> getSelectedLines().forEach(model::remove));
            }
        };
        removeAction.putValue(Action.ACCELERATOR_KEY, KeyStroke.getKeyStroke(KeyEvent.VK_DELETE, 0));
        getInputMap().put(KeyStroke.getKeyStroke(KeyEvent.VK_DELETE, 0), "remove"); //$NON-NLS-1$
        getActionMap().put("remove", removeAction); //$NON-NLS-1$
        Action addAgainAction = new AbstractAction(QueryDesignerMessages.qd_add_again) {
            @Override
            public void actionPerformed(ActionEvent e) {
                change(() -> getSelectedLines().forEach(model::addAgain));
            }
        };
        JPopupMenu menu = new JPopupMenu() {
            @Override
            public void show(Component invoker, int x, int y) {
                if (getSelectedRowCount() > 0) {
                    addAgainAction.setEnabled(getSelectedLines().stream().noneMatch(QueryDesignerModel.Line::isExpression));
                    super.show(invoker, x, y);
                }
            }
        };
        menu.add(addAgainAction);
        menu.add(removeAction);
        setComponentPopupMenu(menu);
    }

    /**
     * The right-clicked row is the menu's, as in the other lists.
     */
    @Override
    public Point getPopupLocation(@Nullable MouseEvent event) {
        if (event != null) {
            int row = rowAtPoint(event.getPoint());
            if (row < 0) {
                clearSelection();
            } else if (!isRowSelected(row)) {
                setRowSelectionInterval(row, row);
            }
        }
        return super.getPopupLocation(event);
    }

    void setQuery(@NotNull QueryDesignerModel model) {
        this.model = model;
        refresh();
    }

    /**
     * Shows the lines as they are now.
     */
    void refresh() {
        LineModel lines = (LineModel) getModel();
        if (lines.shownRows != lines.getRowCount()) {
            if (isEditing()) {
                getCellEditor().cancelCellEditing();
            }
            lines.shownRows = lines.getRowCount();
            lines.fireTableDataChanged();
        } else {
            // The selection stays
            lines.fireTableRowsUpdated(0, Math.max(0, lines.shownRows - 1));
        }
    }

    /**
     * Takes the text of a cell being edited: a tool bar button does not take the focus.
     */
    void finishEditing() {
        if (isEditing()) {
            getCellEditor().stopCellEditing();
        }
    }

    @NotNull
    private List<QueryDesignerModel.Line> getSelectedLines() {
        List<QueryDesignerModel.Line> lines = new ArrayList<>();
        for (int row : getSelectedRows()) {
            lines.add(model.getLines().get(row));
        }
        return lines;
    }

    private void change(@NotNull Runnable command) {
        finishEditing();
        command.run();
        listener.queryChanged();
    }

    @Override
    protected void paintComponent(Graphics g) {
        super.paintComponent(g);
        Color color = UIManager.getColor("Chromite.Table.horizontalLineColor"); //$NON-NLS-1$
        if (color == null) {
            return;
        }
        g.setColor(color);
        for (int row = 0; row < getRowCount(); row++) {
            Rectangle cell = getCellRect(row, 0, true);
            int y = cell.y + cell.height - 1;
            g.drawLine(0, y, getWidth(), y);
        }
    }

    @Override
    public TableCellRenderer getCellRenderer(int row, int column) {
        return column == Column.OUTPUT.ordinal() && !model.getLines().get(row).isCondition()
            ? getDefaultRenderer(Boolean.class) : new TextRenderer();
    }

    @Override
    public TableCellEditor getCellEditor(int row, int column) {
        QueryDesignerModel.Line line = model.getLines().get(row);
        return switch (Column.values()[column]) {
            case OUTPUT -> getDefaultEditor(Boolean.class);
            case SORT -> createComboEditor(Arrays.asList(null, SQLSelectBuilder.Sort.ASCENDING, SQLSelectBuilder.Sort.DESCENDING));
            case SORT_POSITION -> {
                List<Object> positions = new ArrayList<>();
                for (int i = 1; i <= model.getSortCount(); i++) {
                    positions.add(i);
                }
                yield createComboEditor(positions);
            }
            case GROUP -> createComboEditor(model.getGroups(line));
            case OPERATOR -> {
                List<Object> operators = new ArrayList<>();
                operators.add(null);
                operators.addAll(model.getOperators(line));
                yield createComboEditor(operators);
            }
            default -> {
                DefaultCellEditor editor = new DefaultCellEditor(new JTextField());
                editor.setClickCountToStart(2);
                yield editor;
            }
        };
    }

    @NotNull
    private static TableCellEditor createComboEditor(@NotNull List<?> values) {
        JComboBox<Object> combo = new JComboBox<>(values.toArray());
        combo.setMaximumRowCount(20);
        combo.setRenderer(new DefaultListCellRenderer() {
            @Override
            public Component getListCellRendererComponent(JList<?> list, Object value, int index, boolean isSelected, boolean cellHasFocus) {
                return super.getListCellRendererComponent(list, value == null ? " " : toText(value), index, isSelected, cellHasFocus); //$NON-NLS-1$
            }
        });
        DefaultCellEditor editor = new DefaultCellEditor(combo);
        editor.setClickCountToStart(2);
        return editor;
    }

    @NotNull
    private static String toText(@Nullable Object value) {
        return switch (value) {
            case null -> ""; //$NON-NLS-1$
            case SQLSelectBuilder.Sort sort -> sort == SQLSelectBuilder.Sort.ASCENDING
                ? QueryDesignerMessages.qd_sort_ascending : QueryDesignerMessages.qd_sort_descending;
            case SQLSelectBuilder.Group group -> group.getText();
            default -> value.toString();
        };
    }

    private final class LineModel extends AbstractTableModel {
        private int shownRows;

        @Override
        public int getRowCount() {
            return model != null ? model.getLines().size() : 0;
        }

        @Override
        public int getColumnCount() {
            return Column.values().length;
        }

        @Override
        public String getColumnName(int column) {
            return Column.values()[column].title;
        }

        @Nullable
        @Override
        public Object getValueAt(int row, int column) {
            QueryDesignerModel.Line line = model.getLines().get(row);
            return switch (Column.values()[column]) {
                case NAME -> model.getName(line);
                case LABEL -> line.getLabel();
                case OUTPUT -> line.isCondition() ? null : line.isOutput();
                case SORT -> line.getSort();
                case SORT_POSITION -> line.getSort() != null ? model.getSortPosition(line) : null;
                case GROUP -> model.getGroup(line);
                case OPERATOR -> line.isCondition() ? model.getClause(line) : line.getOperator();
                case VALUE -> getArguments(line) > 0 ? line.getValue() : ""; //$NON-NLS-1$
                case END_VALUE -> getArguments(line) > 1 ? line.getEndValue() : ""; //$NON-NLS-1$
            };
        }

        @Override
        public boolean isCellEditable(int row, int column) {
            QueryDesignerModel.Line line = model.getLines().get(row);
            return switch (Column.values()[column]) {
                case NAME -> false;
                case LABEL -> line.isOutput();
                case OUTPUT, SORT -> !line.isCondition();
                case SORT_POSITION -> line.getSort() != null;
                case GROUP, OPERATOR -> !line.isExpression();
                case VALUE -> getArguments(line) > 0;
                case END_VALUE -> getArguments(line) > 1;
            };
        }

        @Override
        public void setValueAt(@Nullable Object value, int row, int column) {
            QueryDesignerModel.Line line = model.getLines().get(row);
            switch (Column.values()[column]) {
                case LABEL -> model.setLabel(line, (String) value);
                case OUTPUT -> model.setOutput(line, (Boolean) value);
                case SORT -> model.setSort(line, (SQLSelectBuilder.Sort) value);
                case SORT_POSITION -> model.setSortPosition(line, (Integer) value);
                case GROUP -> model.setGroup(line, (SQLSelectBuilder.Group) value);
                case OPERATOR -> model.setCondition(line, (ColumnCondition.Op) value, line.getValue(), line.getEndValue());
                case VALUE -> model.setCondition(line, line.getOperator(), (String) value, line.getEndValue());
                case END_VALUE -> model.setCondition(line, line.getOperator(), line.getValue(), (String) value);
                case NAME -> throw new IllegalArgumentException("Not editable: " + column);
            }
            listener.queryChanged();
        }

        private static int getArguments(@NotNull QueryDesignerModel.Line line) {
            return line.getOperator() != null ? line.getOperator().arguments : 0;
        }
    }

    private final class TextRenderer extends DefaultTableCellRenderer {
        @Override
        public Component getTableCellRendererComponent(JTable table, Object value, boolean isSelected, boolean hasFocus, int row, int column) {
            super.getTableCellRendererComponent(table, toText(value), isSelected, hasFocus, row, column);
            QueryDesignerModel.Line line = model.getLines().get(row);
            String color = null;
            String toolTip = getText();
            if (column == Column.NAME.ordinal() && line.isExpression() && line.getError() != null) {
                color = "Chromite.status.error"; //$NON-NLS-1$
                toolTip = line.getError();
            } else if (column >= Column.OPERATOR.ordinal() && line.getOperator() != null && isCellEditable(row, column)) {
                List<SQLSelectBuilder.LostRows> lostRows = model.getLostRows(line);
                if (line.getError() != null) {
                    color = "Chromite.status.error"; //$NON-NLS-1$
                    toolTip = line.getError();
                } else if (!lostRows.isEmpty()) {
                    color = "Chromite.status.warningForeground"; //$NON-NLS-1$
                    toolTip = listener.getLostRowsToolTip(lostRows);
                }
            }
            if (!isSelected) {
                setForeground(color != null ? UIManager.getColor(color) : table.getForeground());
            }
            setToolTipText(toolTip.isEmpty() ? null : toolTip);
            return this;
        }
    }
}
