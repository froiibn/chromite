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
import com.seizia.chromite.ui.swing.internal.EditorMessages;
import org.eclipse.osgi.util.NLS;
import org.jkiss.code.NotNull;
import org.jkiss.code.Nullable;
import com.seizia.chromite.model.data.DBDAttributeBinding;
import org.jkiss.utils.CommonUtils;

import javax.swing.*;
import javax.swing.border.Border;
import javax.swing.table.AbstractTableModel;
import javax.swing.table.DefaultTableCellRenderer;
import javax.swing.table.TableCellEditor;
import java.awt.*;
import java.awt.event.InputEvent;
import java.awt.event.KeyEvent;
import java.awt.event.MouseEvent;
import java.util.EventObject;
import java.util.Locale;

/**
 * 레코드 보기: 결과의 한 행을 "열 이름 | 자료형 | 값" 줄로 세워 보여 준다(SWT 결과 뷰어의 레코드 모드, {@code ResultSetViewer.toggleMode}).
 *
 * 설계: 행은 결과 표의 선택 행이다. 이전·다음 단추(Alt+←/→)는 표의 선택을 옮기므로 표로 돌아가도 같은 행에 있다.
 * 값은 표가 가진 표시 문자열이고, 편집할 수 있는 결과에서는 값 칸을 두 번 누르거나 F2로 고친다. 고친 글자는 표의 셀 편집기와 같이
 * 열의 값 처리기가 값으로 만든다({@link ResultSetGrid#setCellText}). 틀린 값이면 빨간 테두리로 편집을 계속한다. 그 이유 글은 편집기가 열려 있는
 * 동안만 보이고 편집이 끝나는 모든 길이 지나는 {@code JTable.removeEditor}에서 지운다. Ctrl+S는 표의 변경을 저장한다.
 * 편집 글자에 줄바꿈이 있는 값은 표처럼 칸에서 고치지 않고 F2·두 번 누르기가 값 패널을 연다: 칸 편집기는 한 줄이라 줄바꿈을 공백으로 바꿔 저장한다.
 * 값 칸의 글자는 표의 칸과 같은 한 줄 글자다({@link ResultSetDisplayOptions#toCellText}, 표가 만들어질 때 읽은 표시 설정): 같은 행을 세워 보이는
 * 것이라 공백 문자 표시도 표를 따른다(SWT 레코드 모드는 같은 표 그리기였다). 값의 정렬도 표의 판단({@link Source#isRightAligned})이라
 * 숫자·날짜 오른쪽 정렬 설정을 따른다.
 *
 * 변경 이력:
 * - 2026-11-06 최초 작성 (docs/chromite/swing-result-viewer.md "레코드 보기")
 * - 2026-11-06 화면 문구를 EditorMessages로 옮김(OS 언어를 따름)
 * - 2026-11-07 그리드처럼 고정폭 글꼴 대신 UI 글꼴 (docs/chromite/design-spec.md "적용 현황 — 그리드 글꼴 Pretendard")
 * - 2026-11-09 단축키를 플랫폼 명령 키로({@link UiKeys}: macOS Command, 앱 변경 #24) (docs/chromite/shortcuts.md)
 * - 2026-11-12 아이콘 단추의 도구 설명을 설명문 대신 기능 이름(동작·메뉴의 이름)과 단축키로 (앱 변경 #103, docs/chromite/swing-frontend.md "아이콘 단추의 도구 설명")
 * - 2026-11-28 Ctrl+C가 결과 표처럼 복사({@link ResultSetCopyFormats.TableCopyHandler}: 필요할 때 따옴표, 이스케이프한 HTML) (앱 변경 #189,
 *   docs/chromite/swing-grid-editing.md "엑셀로 붙여넣는 복사")
 * - 2026-12-15 긴 오류 글이 보이지 않던 것: 오류 글을 단추 줄의 남은 폭에 두고("…"로 줄임) 전체 글을 도구 설명으로. 흐름 배치에서는
 *   보이지 않는 둘째 줄로 넘어갔다 (결함 413, docs/chromite/swing-result-viewer.md "레코드 보기")
 * - 2026-12-15 ◀·▶ 단추의 화면 낭독기용 이름은 명령 이름(앱 변경 415, P27, docs/chromite/swing-frontend.md "아이콘 단추의 접근성 이름")
 * - 2026-12-16 잘못된 값의 글을 편집기가 없어질 때 지움: Esc나 포커스 이동으로 편집을 끝낸 뒤에도 남았다. 편집 시작과 맞는 값의 끝에서 지우던
 *   두 줄은 같은 곳으로 모여 지움 (결함 417, docs/chromite/swing-result-viewer.md "레코드 보기")
 * - 2026-12-19 줄바꿈이 있는 값의 F2·두 번 누르기는 값 패널을 엶({@link Source#editInValuePanel}): 한 줄 편집기가 줄바꿈을 공백으로 바꿔 저장했다
 *   (결함 462, docs/chromite/swing-grid-editing.md "줄바꿈이 있는 값")
 * - 2026-12-19 값 칸이 표의 공백 문자 표시 설정을 따름({@link Source#getDisplayOptions}): 줄바꿈만 공백으로 바꾸고 설정을 보지 않았다
 *   (결함 486, docs/chromite/swing-result-viewer.md "레코드 보기")
 * - 2026-12-19 값의 정렬이 표의 숫자·날짜 오른쪽 정렬 설정을 따름({@link Source#isRightAligned}): 숫자는 늘 오른쪽, 날짜는 늘 왼쪽이었다
 *   (결함 489, docs/chromite/swing-result-viewer.md "레코드 보기")
 * - 2026-12-27 ◀·▶ 단추를 아이콘 단추의 둥글기로 (작업 778, docs/chromite/design-spec.md "모서리 토큰")
 * - 2026-12-29 Ctrl+C가 이진 값과 긴 글을 표의 복사처럼 전부 씀({@link Source#getCopyValue}): 보이는 앞부분만 복사했다 (작업 1223,
 *   docs/chromite/swing-result-viewer.md "긴 LOB 칸")
 */
final class ResultSetRecordView extends JPanel {

    /**
     * The viewer side: the grid's rows and selection.
     */
    interface Source {
        int getRowCount();

        int getCurrentRow();

        void setCurrentRow(int row);

        @NotNull
        String[] getColumnNames();

        @NotNull
        DBDAttributeBinding[] getBindings();

        @Nullable
        Object getDisplayValue(int row, int column);

        /**
         * The display settings the grid shows its cells with.
         */
        @NotNull
        ResultSetDisplayOptions getDisplayOptions();

        /**
         * Whether the grid right-aligns the column's cells ({@link ResultSetGrid#isRightAligned}).
         */
        boolean isRightAligned(int column);

        /**
         * What the grid copies for the cell ({@link ResultSetGrid#getCopyValue}).
         */
        @Nullable
        Object getCopyValue(int row, int column);

        boolean isEditable(int row, int column);

        @NotNull
        String getEditText(int row, int column);

        /**
         * @return null if set, otherwise why not
         */
        @Nullable
        String setText(int row, int column, @NotNull String text);

        /**
         * Edit of a value with a line break: the value panel shows and edits the selected line's value.
         */
        void editInValuePanel();

        boolean isChanged(int row, int column);

        void save();

        void selectionChanged();
    }

    private static final int COLUMN_NAME = 0;
    private static final int COLUMN_TYPE = 1;
    private static final int COLUMN_VALUE = 2;

    private final Source source;
    private final RecordModel model = new RecordModel();
    private final JTable table;
    private final JLabel positionLabel = new JLabel();
    private final JLabel messageLabel = new JLabel();
    private final Action previousAction;
    private final Action nextAction;
    private int row = -1;

    ResultSetRecordView(@NotNull Source source) {
        super(new BorderLayout());
        this.source = source;
        table = new JTable(model) {
            /**
             * F2 and a double click start an edit here: a value with a line break goes to the value panel, as in the grid
             * (the one-line editor would save its line feeds as spaces, {@link ResultSetEditModel#hasLineBreak}).
             */
            @Override
            public boolean editCellAt(int line, int column, EventObject event) {
                if (line >= 0 && line < getRowCount() && column >= 0 && column < getColumnCount() && isCellEditable(line, column)
                    && getCellEditor(line, column).isCellEditable(event)
                    && ResultSetEditModel.hasLineBreak(source.getEditText(ResultSetRecordView.this.row, line))) {
                    // An open editor ends first, as super.editCellAt does
                    if (!isEditing() || getCellEditor().stopCellEditing()) {
                        source.editInValuePanel();
                    }
                    return false;
                }
                return super.editCellAt(line, column, event);
            }

            @Override
            public void removeEditor() {
                // The message is the open editor's reason: every way an edit ends passes here (Enter, Esc, focus moving away)
                super.removeEditor();
                setMessage("");
            }
        };
        table.setTransferHandler(new ResultSetCopyFormats.TableCopyHandler() {
            @Nullable
            @Override
            protected Object getCellValue(@NotNull JTable recordTable, int line, int column) {
                return column == COLUMN_VALUE ? source.getCopyValue(row, line) : super.getCellValue(recordTable, line, column);
            }
        });
        table.putClientProperty("JTable.autoStartsEdit", Boolean.FALSE); //$NON-NLS-1$
        table.putClientProperty("terminateEditOnFocusLost", Boolean.TRUE); //$NON-NLS-1$
        table.setSelectionMode(ListSelectionModel.SINGLE_SELECTION);
        table.setShowVerticalLines(true);
        table.setFillsViewportHeight(true);
        table.getTableHeader().setReorderingAllowed(false);
        table.setDefaultRenderer(Object.class, new RecordRenderer());
        table.setDefaultEditor(Object.class, new RecordEditor());
        table.getColumnModel().getColumn(COLUMN_NAME).setPreferredWidth(180);
        table.getColumnModel().getColumn(COLUMN_TYPE).setPreferredWidth(110);
        table.getColumnModel().getColumn(COLUMN_VALUE).setPreferredWidth(480);
        table.getSelectionModel().addListSelectionListener(e -> {
            if (!e.getValueIsAdjusting()) {
                source.selectionChanged();
            }
        });

        previousAction = ResultSetViewerPanel.createAction(EditorMessages.editor_record_previous,
            KeyStroke.getKeyStroke(KeyEvent.VK_LEFT, InputEvent.ALT_DOWN_MASK), () -> move(-1));
        nextAction = ResultSetViewerPanel.createAction(EditorMessages.editor_record_next,
            KeyStroke.getKeyStroke(KeyEvent.VK_RIGHT, InputEvent.ALT_DOWN_MASK), () -> move(1));
        // The arrows are the buttons' text: the tool tip is the name with the shortcut
        previousAction.putValue(Action.SHORT_DESCRIPTION, UiIcons.withShortcut(EditorMessages.editor_record_previous, (KeyStroke) previousAction.getValue(Action.ACCELERATOR_KEY)));
        nextAction.putValue(Action.SHORT_DESCRIPTION, UiIcons.withShortcut(EditorMessages.editor_record_next, (KeyStroke) nextAction.getValue(Action.ACCELERATOR_KEY)));
        Action saveAction = ResultSetViewerPanel.createAction(EditorMessages.editor_common_save, UiKeys.command(KeyEvent.VK_S), source::save);
        for (Action action : new Action[]{previousAction, nextAction, saveAction}) {
            KeyStroke key = (KeyStroke) action.getValue(Action.ACCELERATOR_KEY);
            getInputMap(WHEN_ANCESTOR_OF_FOCUSED_COMPONENT).put(key, action.getValue(Action.NAME));
            getActionMap().put(action.getValue(Action.NAME), action);
        }

        JPanel navigationButtons = new JPanel(new FlowLayout(FlowLayout.LEFT, 2, 0));
        navigationButtons.add(createNavButton(previousAction, "◀")); //$NON-NLS-1$
        navigationButtons.add(positionLabel);
        navigationButtons.add(createNavButton(nextAction, "▶")); //$NON-NLS-1$
        messageLabel.putClientProperty(FlatClientProperties.STYLE, "foreground: $Chromite.status.error"); //$NON-NLS-1$
        // The message takes the room that is left and is cut with "…" there (the full text is its tool tip): a flow row
        // would wrap a long error to a second line that its height does not show
        JPanel navigation = new JPanel(new BorderLayout());
        navigation.setBorder(BorderFactory.createEmptyBorder(1, 2, 1, 2));
        navigation.add(navigationButtons, BorderLayout.WEST);
        navigation.add(messageLabel, BorderLayout.CENTER);

        JScrollPane scrollPane = new JScrollPane(table);
        add(navigation, BorderLayout.NORTH);
        add(scrollPane, BorderLayout.CENTER);
    }

    @NotNull
    private static JButton createNavButton(@NotNull Action action, @NotNull String text) {
        JButton button = new JButton(action);
        button.setText(text);
        // A screen reader reads the command's name, not the arrow
        button.getAccessibleContext().setAccessibleName(UiIcons.getTipName(action));
        button.putClientProperty(FlatClientProperties.BUTTON_TYPE, FlatClientProperties.BUTTON_TYPE_TOOLBAR_BUTTON);
        button.putClientProperty(FlatClientProperties.STYLE, UiSizes.ICON_BUTTON_STYLE);
        button.setFocusable(false);
        return button;
    }

    private void setMessage(@NotNull String text) {
        messageLabel.setText(text);
        messageLabel.setToolTipText(text.isEmpty() ? null : text);
    }

    /**
     * Shows the grid's current row again (selection, data or columns changed).
     */
    void refresh() {
        int current = source.getCurrentRow();
        int count = source.getRowCount();
        if (current < 0 && count > 0) {
            current = 0;
        }
        boolean columnsChanged = model.getRowCount() != source.getColumnNames().length;
        if (current != row || columnsChanged || !table.isEditing()) {
            int selected = table.getSelectedRow();
            if (table.isEditing() && current != row) {
                table.getCellEditor().cancelCellEditing();
            }
            row = current;
            model.fireTableDataChanged();
            if (selected >= 0 && selected < model.getRowCount()) {
                table.setRowSelectionInterval(selected, selected);
            }
        }
        positionLabel.setText(count == 0 ? EditorMessages.editor_record_no_rows : NLS.bind(EditorMessages.editor_record_position, row + 1, count));
        previousAction.setEnabled(row > 0);
        nextAction.setEnabled(row >= 0 && row < count - 1);
    }

    /**
     * @param line the line to select (a grid column), or -1 to keep the selection
     */
    void focusTable(int line) {
        table.requestFocusInWindow();
        if (line >= 0 && line < model.getRowCount()) {
            table.setRowSelectionInterval(line, line);
        } else if (table.getSelectedRow() < 0 && model.getRowCount() > 0) {
            table.setRowSelectionInterval(0, 0);
        }
    }

    /**
     * The grid column of the selected record line, or -1.
     */
    int getSelectedColumn() {
        return isShowing() ? table.getSelectedRow() : -1;
    }

    private void move(int delta) {
        if (table.isEditing() && !table.getCellEditor().stopCellEditing()) {
            return;
        }
        int target = row + delta;
        if (target >= 0 && target < source.getRowCount()) {
            source.setCurrentRow(target);
            refresh();
        }
    }

    private final class RecordModel extends AbstractTableModel {
        @Override
        public int getRowCount() {
            return row < 0 ? 0 : source.getColumnNames().length;
        }

        @Override
        public int getColumnCount() {
            return 3;
        }

        @Override
        public String getColumnName(int column) {
            return switch (column) {
                case COLUMN_NAME -> EditorMessages.editor_common_column;
                case COLUMN_TYPE -> EditorMessages.editor_record_type;
                default -> EditorMessages.editor_common_value;
            };
        }

        @Override
        public Object getValueAt(int line, int column) {
            DBDAttributeBinding binding = source.getBindings()[line];
            return switch (column) {
                case COLUMN_NAME -> source.getColumnNames()[line];
                case COLUMN_TYPE -> CommonUtils.notEmpty(binding.getTypeName()).toLowerCase(Locale.ROOT);
                default -> source.getDisplayValue(row, line);
            };
        }

        @Override
        public boolean isCellEditable(int line, int column) {
            return column == COLUMN_VALUE && row >= 0 && source.isEditable(row, line);
        }

        @Override
        public void setValueAt(Object value, int line, int column) {
            // Set by the editor through the source
        }
    }

    private final class RecordRenderer extends DefaultTableCellRenderer {
        @Override
        public Component getTableCellRendererComponent(JTable recordTable, Object value, boolean isSelected, boolean hasFocus, int line, int column) {
            boolean isNull = value == ResultSetGrid.NULL_VALUE;
            String text = value == null ? "" : value.toString();
            // A value as the grid shows its cell (one line, whitespace signs by the grid's setting); names and types on one line
            text = column == COLUMN_VALUE && !isNull ? source.getDisplayOptions().toCellText(text) : text.replace('\r', ' ').replace('\n', ' ');
            super.getTableCellRendererComponent(recordTable, text, isSelected, hasFocus, line, column);
            setHorizontalAlignment(column == COLUMN_VALUE && source.isRightAligned(line) ? SwingConstants.RIGHT : SwingConstants.LEFT);
            if (!isSelected) {
                boolean secondary = isNull || column == COLUMN_TYPE;
                setForeground(secondary ? UIManager.getColor("Chromite.secondaryForeground") : recordTable.getForeground()); //$NON-NLS-1$
                Color changed = column == COLUMN_VALUE && row >= 0 && source.isChanged(row, line)
                    ? UIManager.getColor("Chromite.Table.changedBackground") : null; //$NON-NLS-1$
                setBackground(changed != null ? changed : recordTable.getBackground());
            }
            return this;
        }
    }

    /**
     * Text editor of a value line (as the grid's cell editor: the value handler makes the value).
     */
    private final class RecordEditor extends AbstractCellEditor implements TableCellEditor {
        private final JTextField field = new JTextField();
        private final Border normalBorder;
        private String initialText = "";
        private int line;

        RecordEditor() {
            normalBorder = field.getBorder();
            field.addActionListener(e -> stopCellEditing());
        }

        @Override
        public boolean isCellEditable(EventObject event) {
            return !(event instanceof MouseEvent mouseEvent) || mouseEvent.getClickCount() >= 2;
        }

        @Override
        public Component getTableCellEditorComponent(JTable recordTable, Object value, boolean isSelected, int editLine, int column) {
            line = editLine;
            initialText = source.getEditText(row, line);
            field.setText(initialText);
            field.setBorder(normalBorder);
            field.setFont(recordTable.getFont());
            SwingUtilities.invokeLater(field::selectAll);
            return field;
        }

        @Override
        public Object getCellEditorValue() {
            return null;
        }

        @Override
        public boolean stopCellEditing() {
            String text = field.getText();
            if (!text.equals(initialText)) {
                String error = source.setText(row, line, text);
                if (error != null) {
                    Color errorColor = UIManager.getColor("Component.error.focusedBorderColor"); //$NON-NLS-1$
                    field.setBorder(BorderFactory.createLineBorder(errorColor != null ? errorColor : Color.RED, 2));
                    setMessage(error);
                    UIManager.getLookAndFeel().provideErrorFeedback(field);
                    return false;
                }
            }
            return super.stopCellEditing();
        }
    }
}
