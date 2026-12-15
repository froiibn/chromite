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

import com.seizia.chromite.ui.swing.internal.DatabaseTasksMessages;
import org.eclipse.osgi.util.NLS;
import org.jkiss.code.NotNull;
import org.jkiss.code.Nullable;
import org.jkiss.dbeaver.DBException;
import com.seizia.chromite.model.task.DBTTask;
import com.seizia.chromite.model.task.DBTaskUtils;
import org.jkiss.utils.CommonUtils;

import javax.swing.*;
import javax.swing.table.AbstractTableModel;
import java.awt.*;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;

/**
 * 저장된 작업의 작업 변수(이름과 값) 표. SQL 스크립트 작업 대화상자에 한 줄로 들어가고, 데이터 내보내기 작업을 고치는 마법사는 작은 대화상자로 연다.
 *
 * 설계: SWT의 작업 변수 대화상자({@code EditTaskVariablesDialog}: 변수 더하기·지우기, 이름과 값 고치기)를 옮겼다. 값은 모델의
 * {@link DBTaskUtils#getVariables}·{@link DBTaskUtils#setVariables}로 작업 속성({@code taskVariables})에 읽고 쓴다. SQL 스크립트의 {@code ${이름}}과
 * 내보내기 쿼리의 변수가 실행 때 이 값을 받는다. "실행 전에 변수 묻기"(SWT의 {@code promptTaskVariables} 칸)는 두지 않았다: 사용자 결정
 * (2026-12-15, D45)대로 실행은 묻지 않고, 저장된 값을 썼다고 실행 로그에 적는다({@link DatabaseTasksPanel#logStoredVariables}).
 * 고치지 않은 값은 읽은 객체 그대로 돌려준다: SWT가 숫자로 저장한 값이 저장할 때마다 글로 바뀌지 않게.
 *
 * 변경 이력:
 * - 2026-12-15 최초 작성(앱 변경 385, P46, docs/chromite/swing-database-tasks.md "작업 변수")
 */
final class TaskVariablesPanel extends JPanel {

    private final VariablesModel model = new VariablesModel();
    private final JTable table = new JTable(model);

    TaskVariablesPanel(@NotNull Map<String, Object> variables) {
        super(new BorderLayout(6, 0));
        variables.forEach((name, value) -> model.rows.add(new Variable(name, CommonUtils.toString(value), value)));
        table.setSelectionMode(ListSelectionModel.SINGLE_SELECTION);
        table.putClientProperty("terminateEditOnFocusLost", Boolean.TRUE); //$NON-NLS-1$
        table.setFillsViewportHeight(true);
        table.setPreferredScrollableViewportSize(new Dimension(360, table.getRowHeight() * 4));
        JScrollPane scroll = new JScrollPane(table);
        // Keeps its rows when the form is short of height (a form shrinks its rows to their minimum size then)
        scroll.setMinimumSize(scroll.getPreferredSize());

        JButton add = new JButton(DatabaseTasksMessages.variables_add);
        add.addActionListener(e -> addVariable());
        JButton remove = new JButton(DatabaseTasksMessages.script_remove);
        remove.addActionListener(e -> removeSelected());
        JPanel column = new JPanel(new GridLayout(0, 1, 0, 4));
        column.add(add);
        column.add(remove);
        JPanel buttons = new JPanel(new BorderLayout());
        buttons.add(column, BorderLayout.NORTH);
        add(scroll, BorderLayout.CENTER);
        add(buttons, BorderLayout.EAST);
    }

    /**
     * Opens the variables of a task in a small dialog (OK / Cancel).
     *
     * @return the variables as changed, or null when canceled
     */
    @Nullable
    static Map<String, Object> edit(@NotNull Component owner, @NotNull String taskName, @NotNull Map<String, Object> variables) {
        TaskVariablesPanel panel = new TaskVariablesPanel(variables);
        String title = NLS.bind(DatabaseTasksMessages.variables_title, taskName);
        for (;;) {
            if (JOptionPane.showConfirmDialog(owner, panel, title, JOptionPane.OK_CANCEL_OPTION, JOptionPane.PLAIN_MESSAGE)
                != JOptionPane.OK_OPTION) {
                return null;
            }
            String problem = panel.validateInput();
            if (problem == null) {
                return panel.getVariables();
            }
            JOptionPane.showMessageDialog(owner, problem, title, JOptionPane.WARNING_MESSAGE);
        }
    }

    /**
     * Writes the variables into the saved task when they differ from its own (no write otherwise).
     */
    static void store(@NotNull DBTTask task, @NotNull Map<String, Object> variables) throws DBException {
        if (DBTaskUtils.getVariables(task).equals(variables)) {
            return;
        }
        DBTaskUtils.setVariables(task, variables.isEmpty() ? null : new LinkedHashMap<>(variables));
        task.getProject().getTaskManager().updateTaskConfiguration(task);
    }

    /**
     * Why the variables can't be saved (a variable without a name, a name twice), or null.
     */
    @Nullable
    String validateInput() {
        stopEditing();
        Set<String> names = new HashSet<>();
        for (Variable variable : model.rows) {
            String name = variable.name.strip();
            if (name.isEmpty()) {
                return DatabaseTasksMessages.variables_error_name;
            }
            if (!names.add(name)) {
                return NLS.bind(DatabaseTasksMessages.variables_error_duplicate, name);
            }
        }
        return null;
    }

    /**
     * The variables in table order; a value that was not changed is the object that was read.
     */
    @NotNull
    Map<String, Object> getVariables() {
        stopEditing();
        Map<String, Object> variables = new LinkedHashMap<>();
        for (Variable variable : model.rows) {
            boolean unchanged = variable.original != null && variable.value.equals(CommonUtils.toString(variable.original));
            variables.put(variable.name.strip(), unchanged ? variable.original : variable.value);
        }
        return variables;
    }

    private void stopEditing() {
        if (table.isEditing() && table.getCellEditor() != null) {
            table.getCellEditor().stopCellEditing();
        }
    }

    private void addVariable() {
        stopEditing();
        model.rows.add(new Variable("", "", null)); //$NON-NLS-1$ //$NON-NLS-2$
        int row = model.rows.size() - 1;
        model.fireTableRowsInserted(row, row);
        table.getSelectionModel().setSelectionInterval(row, row);
        table.editCellAt(row, 0);
        if (table.getEditorComponent() != null) {
            table.getEditorComponent().requestFocusInWindow();
        }
    }

    private void removeSelected() {
        stopEditing();
        int row = table.getSelectedRow();
        if (row < 0) {
            return;
        }
        model.rows.remove(row);
        model.fireTableRowsDeleted(row, row);
        if (!model.rows.isEmpty()) {
            int next = Math.min(row, model.rows.size() - 1);
            table.getSelectionModel().setSelectionInterval(next, next);
        }
    }

    private static final class Variable {
        String name;
        String value;
        @Nullable
        final Object original;

        Variable(@NotNull String name, @NotNull String value, @Nullable Object original) {
            this.name = name;
            this.value = value;
            this.original = original;
        }
    }

    private static final class VariablesModel extends AbstractTableModel {
        private final List<Variable> rows = new ArrayList<>();

        @Override
        public int getRowCount() {
            return rows.size();
        }

        @Override
        public int getColumnCount() {
            return 2;
        }

        @Override
        public String getColumnName(int column) {
            return column == 0 ? DatabaseTasksMessages.variables_column_name : DatabaseTasksMessages.variables_column_value;
        }

        @Override
        public boolean isCellEditable(int row, int column) {
            return true;
        }

        @Override
        public Object getValueAt(int row, int column) {
            Variable variable = rows.get(row);
            return column == 0 ? variable.name : variable.value;
        }

        @Override
        public void setValueAt(Object value, int row, int column) {
            Variable variable = rows.get(row);
            String text = Objects.toString(value, ""); //$NON-NLS-1$
            if (column == 0) {
                variable.name = text;
            } else {
                variable.value = text;
            }
            fireTableCellUpdated(row, column);
        }
    }
}
