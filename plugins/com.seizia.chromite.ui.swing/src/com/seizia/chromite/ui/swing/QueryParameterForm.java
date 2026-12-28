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
import com.seizia.chromite.model.DBPDataSourceContainer;
import com.seizia.chromite.model.sql.RelativeDate;
import com.seizia.chromite.ui.swing.internal.GridEditMessages;
import com.seizia.chromite.ui.swing.internal.ToolsMessages;
import org.eclipse.osgi.util.NLS;
import org.jkiss.code.NotNull;
import org.jkiss.code.Nullable;
import org.jkiss.utils.CommonUtils;

import javax.swing.*;
import javax.swing.event.DocumentEvent;
import javax.swing.event.DocumentListener;
import javax.swing.event.PopupMenuEvent;
import javax.swing.event.PopupMenuListener;
import javax.swing.plaf.basic.BasicGraphicsUtils;
import javax.swing.text.JTextComponent;
import java.awt.*;
import java.awt.event.ActionEvent;
import java.awt.event.FocusAdapter;
import java.awt.event.FocusEvent;
import java.awt.event.InputEvent;
import java.awt.event.KeyEvent;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Date;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.function.Supplier;

/**
 * 매개변수 값 입력 폼: 매개변수마다 한 줄(표시 이름, 형식에 맞는 입력, 형식 힌트). 실행할 때 묻는 대화상자({@link QueryParameterDialog})와
 * 예약 실행 대화상자({@link QueryScheduleDialog})가 함께 쓴다.
 *
 * 설계:
 * <ul>
 *     <li>필수면 이름 뒤에 {@code *}. 글자·숫자·날짜는 입력란, 참/거짓·선택 목록은 콤보, 조회 쿼리는 편집할 수 있는 콤보. 값이 바인딩되지 않고
 *     SQL에 그대로 들어가는 줄({@link Field#sqlText})은 "SQL text"로 표시한다. 이름의 도구 설명은 SQL에 쓴 표식이다.</li>
 *     <li>날짜 칸은 결과 표의 날짜 칸처럼 칸 안의 달력 단추와 Alt+↓로 {@link ResultSetDateTimePicker}를 연다. 고른 값은 입력하는 글자와 같은
 *     형식({@link QueryLibraryParameter#formatDate})으로 칸에 쓴다. 값은 언제나 칸의 글자 하나라서 직접 입력과 검사, 기억이 같다.</li>
 *     <li>날짜 칸의 목록은 상대 날짜({@link RelativeDate})다. 칸에는 말이 남고, 그 말이 오늘 뜻하는 날짜가 칸 옆에 보인다.</li>
 *     <li>콤보에 있는 값만 고를 수 있는 형식(참/거짓, 선택 목록)도 처음 값이 목록에 없으면 목록에 더한다. 저장된 값이 보이지 않은 채
 *     빈 값으로 바뀌지 않게 하기 위해서다.</li>
 *     <li>조회 쿼리의 첫 열은 값, 둘째 열은 있으면 그 값의 이름이다. 이름은 목록과 칸 옆에 보이기만 하고 입력, 바인딩, 저장은 언제나 첫 열의
 *     글자다. 목록이 온 뒤 이름 때문에 폼의 배치가 바뀌지 않게 콤보의 폭을 내용과 상관없이 정하고, 이름은 그 칸의 절반까지만 쓴다.</li>
 *     <li>목록의 값은 앞뒤 빈칸까지 그대로 쓴다. 입력한 글자는 앞뒤 빈칸을 빼되, 빈칸만 다른 항목이 있으면 그 항목이다(옆에 그 이름이 보인다).
 *     CHAR 열은 값을 빈칸으로 채우고 Oracle은 채운 값만 맞는다.</li>
 *     <li>조회 목록은 대상 연결에서 작업 스레드로 읽는다({@link QueryParameterLookup}, 필요하면 연결한다). 실행할 때는 폼을 열면서, 예약은 목록을
 *     펼칠 때 읽는다(예약 대화상자를 여는 것만으로 연결하지 않는다). 읽는 동안에도 값을 입력할 수 있고, 온 목록은 입력한 글자를 바꾸지 않는다.
 *     대화상자가 닫히면 읽기를 취소한다({@link #removeNotify}).</li>
 *     <li>틀린 칸은 모두 오류 테두리로 표시하고 첫 칸으로 간다. 표시는 그 칸을 고치면 없어진다. 대화상자의 오류 줄에 보일 글은
 *     {@link #getMessage}다: 첫 틀린 칸의 오류, 없으면 읽지 못한 조회 목록(경고 테두리). 읽지 못해도 값은 입력할 수 있다.</li>
 *     <li>예약({@code scheduled})에서 빈 값은 정의의 기본값을 뜻한다({@link QueryScheduler}). 그래서 검사는 기본값으로 하고, 값이 없는 필수
 *     선택 목록도 첫 항목을 고른 것처럼 보이지 않게 빈 항목을 둔다.</li>
 * </ul>
 * 모든 메서드는 EDT에서 불린다.
 *
 * 변경 이력:
 * - 2026-12-26 최초 작성: {@link QueryParameterDialog}의 입력 칸을 떼어 예약 대화상자와 함께 씀. 달력 단추, 조회 목록의 이름, 칸마다 오류 표시,
 *   읽지 못한 조회 목록을 오류 줄에 보임(앱 변경 719, docs/chromite/swing-query-library.md "입력 폼")
 * - 2026-12-26 쓰기 전에 연결 이름을 입력하게 하는 연결 유형이면 쓰는 조회 쿼리도 보내기 전에 물음 (작업 721, docs/chromite/production-protection.md)
 * - 2026-12-26 조회 목록 읽기를 {@link QueryParameterLookup}으로 옮김(자기 세션, 행 수 제한, 닫으면 취소). 목록 항목의 값은 빈칸까지 그대로 쓰고,
 *   처음 값은 이름의 대소문자를 가리지 않고 찾음(앱 변경 728, 같은 문서 "조회 목록 읽기", "입력 폼")
 * - 2026-12-26 콤보 글 칸의 리스너를 테마를 바꿀 때 다시 붙이지 않음: 칸이 그대로 남는다({@link ChromiteComboBoxUI}, 작업 734)
 * - 2026-12-28 날짜 칸에 상대 날짜의 목록 (로드맵 8, docs/chromite/swing-query-library.md "상대 날짜")
 */
final class QueryParameterForm extends JPanel {

    private static final int LOOKUP_WIDTH = 200;
    private static final int LOOKUP_MIN_WIDTH = 80;
    // The longest relative date, the calendar button and the date beside the field
    private static final int DATE_WIDTH = 300;
    private static final String PICK_DATE = "chromite.pickDate"; //$NON-NLS-1$

    /**
     * One parameter to ask for.
     *
     * @param marker  how the parameter is written in the SQL ({@code :name}, {@code ${name}}, {@code ?}), the label's tool tip
     * @param sqlText the value goes into the SQL text as it is instead of being bound
     */
    record Field(@NotNull QueryLibraryParameter parameter, @NotNull String marker, boolean sqlText) {
    }

    /**
     * Where the lookup lists are read from.
     *
     * @param container the connection, or null if there is none
     * @param problem   why there is no connection, else null
     * @param defaults  the database/schema the query runs in, or null for the connection's
     */
    record LookupTarget(
        @Nullable DBPDataSourceContainer container,
        @Nullable String problem,
        @Nullable SqlEditorPanel.DefaultObjectNames defaults
    ) {
    }

    private static final class Row {
        private final QueryLibraryParameter parameter;
        private final JComponent input;
        private final String initial;
        // What is wrong with the value that was checked, until the value changes
        @Nullable
        private String error;
        private String checkedValue;
        @Nullable
        private String lookupError;
        // The connection the lookup list was read from or is being read from; a newer read replaces older ones
        @Nullable
        private DBPDataSourceContainer lookupSource;
        private int lookupSerial;
        @Nullable
        private QueryParameterLookup lookup;

        Row(@NotNull QueryLibraryParameter parameter, @NotNull JComponent input, @NotNull String initial) {
            this.parameter = parameter;
            this.input = input;
            this.initial = initial;
        }

        /**
         * The value: an item of a lookup list and a value that was not changed as they are, typed text without the blanks
         * around it. A CHAR column pads its values, and Oracle finds only the padded one.
         */
        @NotNull
        String getValue() {
            if (input instanceof JComboBox<?> combo && !combo.isEditable()) {
                return CommonUtils.toString(combo.getSelectedItem()).trim();
            }
            String text = getText();
            QueryParameterLookup.Value item = input instanceof LookupCombo combo ? combo.findItem(text) : null;
            return item != null ? item.getValue() : text.equals(initial) ? text : text.trim();
        }

        /**
         * The text of a text field or an editable combo box as typed.
         */
        @NotNull
        private String getText() {
            return ((JTextComponent) getFocusComponent()).getText();
        }

        @NotNull
        JComponent getFocusComponent() {
            return input instanceof JComboBox<?> combo && combo.isEditable() ? (JComponent) combo.getEditor().getEditorComponent() : input;
        }
    }

    private final List<Row> rows = new ArrayList<>();
    private final Supplier<LookupTarget> lookupTarget;
    private final boolean scheduled;
    private final Runnable messageListener;

    /**
     * @param initialValues   values by parameter name; a parameter without one starts with its default
     * @param lookupTarget    asked whenever a lookup list is read
     * @param scheduled       the values are kept for scheduled runs instead of a run now: a lookup list is read when the
     *                        user opens it, and an empty value stands for the default
     * @param messageListener called when {@link #getMessage} may have changed without {@link #check}
     */
    QueryParameterForm(
        @NotNull List<Field> fields,
        @NotNull Map<String, String> initialValues,
        @NotNull Supplier<LookupTarget> lookupTarget,
        boolean scheduled,
        @NotNull Runnable messageListener
    ) {
        super(new GridBagLayout());
        this.lookupTarget = lookupTarget;
        this.scheduled = scheduled;
        this.messageListener = messageListener;
        for (Field field : fields) {
            QueryLibraryParameter parameter = field.parameter();
            String value = QueryLibraryParameter.findValue(initialValues, parameter.getName());
            addRow(field, value != null ? value : CommonUtils.notEmpty(parameter.getDefaultValue()));
        }
    }

    /**
     * The fields of a query's parameters.
     *
     * @param kinds parameter name -> true if bound, false if inserted as SQL text ({@link QueryParameterBinder#detect})
     */
    @NotNull
    static List<Field> createFields(@NotNull List<QueryLibraryParameter> parameters, @NotNull Map<String, Boolean> kinds) {
        List<Field> fields = new ArrayList<>();
        for (QueryLibraryParameter parameter : parameters) {
            boolean sqlText = Boolean.FALSE.equals(kinds.get(parameter.getName()));
            fields.add(new Field(parameter, sqlText ? "${" + parameter.getName() + "}" : ":" + parameter.getName(), sqlText)); //$NON-NLS-1$ //$NON-NLS-2$ //$NON-NLS-3$
        }
        return fields;
    }

    /**
     * The values of the fields, by parameter name.
     */
    @NotNull
    Map<String, String> getValues() {
        Map<String, String> values = new LinkedHashMap<>();
        for (Row row : rows) {
            values.put(row.parameter.getName(), row.getValue());
        }
        return values;
    }

    /**
     * Checks the values, marks every wrong field and moves to the first one.
     *
     * @return false if a value is wrong ({@link #getMessage} says what)
     */
    boolean check() {
        Row first = null;
        for (Row row : rows) {
            String value = row.getValue();
            row.error = row.parameter.validate(scheduled && value.isEmpty() ? row.parameter.getDefaultValue() : value);
            row.checkedValue = value;
            updateOutline(row);
            if (row.error != null && first == null) {
                first = row;
            }
        }
        if (first != null) {
            first.getFocusComponent().requestFocusInWindow();
        }
        return first == null;
    }

    /**
     * The text for the dialog's error line: the error of the first wrong field, else the first lookup list that could not
     * be read, else null.
     */
    @Nullable
    String getMessage() {
        for (Row row : rows) {
            if (row.error != null) {
                return row.error;
            }
        }
        for (Row row : rows) {
            if (row.lookupError != null) {
                return row.parameter.getDisplayLabel() + ": " + row.lookupError;
            }
        }
        return null;
    }

    void focusFirstField() {
        if (!rows.isEmpty()) {
            rows.getFirst().getFocusComponent().requestFocusInWindow();
        }
    }

    //////////////////////////////////////////////////////////
    // Fields

    private void addRow(@NotNull Field field, @NotNull String initial) {
        QueryLibraryParameter parameter = field.parameter();
        boolean lookup = parameter.getType() == QueryLibraryParameter.Type.LOOKUP;
        Row row = new Row(parameter, lookup ? new LookupCombo(initial) : createInput(parameter, initial), initial);

        GridBagConstraints c = new GridBagConstraints();
        c.gridy = rows.size();
        c.gridx = 0;
        c.anchor = GridBagConstraints.WEST;
        c.insets = new Insets(0, 0, 6, 8);
        JLabel label = new JLabel(parameter.getDisplayLabel() + (parameter.isRequired() ? " *" : ""));
        label.setToolTipText(field.marker());
        label.setLabelFor(row.input);
        add(label, c);
        c.gridx = 1;
        c.fill = GridBagConstraints.HORIZONTAL;
        c.weightx = 1;
        add(row.input instanceof LookupCombo combo ? combo.cell : row.input, c);
        String hint = getHint(parameter, field.sqlText());
        if (hint != null) {
            JLabel hintLabel = new JLabel(hint);
            hintLabel.putClientProperty(FlatClientProperties.STYLE, "foreground: $Chromite.secondaryForeground"); //$NON-NLS-1$
            if (field.sqlText()) {
                hintLabel.setToolTipText(ToolsMessages.param_dialog_text_tip);
            }
            c.gridx = 2;
            c.fill = GridBagConstraints.NONE;
            c.weightx = 0;
            add(hintLabel, c);
        }
        rows.add(row);
        listenToInput(row);
        if (lookup && row.input instanceof LookupCombo combo && parameter.getLookupSql() != null) {
            combo.addPopupMenuListener(new LookupPopupListener(row, combo));
            if (!scheduled) {
                readLookup(row, combo);
            }
        }
    }

    @NotNull
    private JComponent createInput(@NotNull QueryLibraryParameter parameter, @NotNull String initial) {
        switch (parameter.getType()) {
            case BOOLEAN -> {
                return createCombo(List.of("", "true", "false"), initial.toLowerCase(Locale.ROOT)); //$NON-NLS-1$ //$NON-NLS-2$ //$NON-NLS-3$
            }
            case CHOICE -> {
                List<String> items = new ArrayList<>();
                // A required choice that a schedule has no value for must not look like the first one
                if (!parameter.isRequired() || scheduled && initial.isEmpty()) {
                    items.add(""); //$NON-NLS-1$
                }
                items.addAll(parameter.getChoices());
                return createCombo(items, initial);
            }
            case DATE -> {
                return createDateCombo(parameter, initial, "yyyy-mm-dd", ResultSetDateTimePicker.Kind.DATE); //$NON-NLS-1$
            }
            case DATETIME -> {
                return createDateCombo(parameter, initial, "yyyy-mm-dd hh:mm:ss", ResultSetDateTimePicker.Kind.TIMESTAMP); //$NON-NLS-1$
            }
            default -> {
                JTextField field = new JTextField(initial, 24);
                if (parameter.getType() == QueryLibraryParameter.Type.NUMBER) {
                    // A decimal with its sign, written plainly (toJdbcValue reads it); the initial value stays as it is
                    NumberInputFilter.install(field, true, true);
                }
                return field;
            }
        }
    }

    @NotNull
    private static JComboBox<String> createCombo(@NotNull List<String> items, @NotNull String initial) {
        JComboBox<String> combo = new JComboBox<>(items.toArray(new String[0]));
        if (!initial.isEmpty() && !items.contains(initial)) {
            combo.addItem(initial);
        }
        combo.setSelectedItem(initial);
        return combo;
    }

    @NotNull
    private static JComponent createDateCombo(
        @NotNull QueryLibraryParameter parameter,
        @NotNull String initial,
        @NotNull String placeholder,
        @NotNull ResultSetDateTimePicker.Kind kind
    ) {
        DateCombo combo = new DateCombo(initial);
        combo.putClientProperty(FlatClientProperties.PLACEHOLDER_TEXT, placeholder);
        installDatePicker((JTextField) combo.getEditor().getEditorComponent(), parameter, kind);
        return combo;
    }

    /**
     * The calendar button in the field and Alt+Down, as in the date cells of the result grid.
     */
    private static void installDatePicker(
        @NotNull JTextField field,
        @NotNull QueryLibraryParameter parameter,
        @NotNull ResultSetDateTimePicker.Kind kind
    ) {
        Action action = new AbstractAction(GridEditMessages.gridedit_pick_date) {
            @Override
            public void actionPerformed(ActionEvent e) {
                pickDate(field, parameter, kind);
            }
        };
        KeyStroke key = KeyStroke.getKeyStroke(KeyEvent.VK_DOWN, InputEvent.ALT_DOWN_MASK);
        action.putValue(Action.ACCELERATOR_KEY, key);
        JButton button = UiIcons.createActionButton(action, "schedule"); //$NON-NLS-1$
        button.setFocusable(false);
        button.setMargin(new Insets(0, 2, 0, 2));
        field.putClientProperty(FlatClientProperties.TEXT_FIELD_TRAILING_COMPONENT, button);
        field.getInputMap().put(key, PICK_DATE);
        field.getActionMap().put(PICK_DATE, action);
    }

    private static void pickDate(
        @NotNull JTextField field,
        @NotNull QueryLibraryParameter parameter,
        @NotNull ResultSetDateTimePicker.Kind kind
    ) {
        Date start = null;
        try {
            Object value = parameter.toJdbcValue(field.getText().trim());
            start = value == null ? null : QueryParameterBinder.toSqlDate(value);
        } catch (IllegalArgumentException e) {
            // Not a date: the picker starts at the current date and time
        }
        Date picked = ResultSetDateTimePicker.pick(field, kind, start);
        if (picked != null) {
            field.setText(QueryLibraryParameter.formatDate(picked));
        }
        field.requestFocusInWindow();
    }

    @Nullable
    private static String getHint(@NotNull QueryLibraryParameter parameter, boolean textSubstitution) {
        if (textSubstitution) {
            return ToolsMessages.param_dialog_hint_text;
        }
        return switch (parameter.getType()) {
            case NUMBER -> ToolsMessages.param_dialog_hint_number;
            case DATE -> ToolsMessages.param_dialog_hint_date;
            case DATETIME -> ToolsMessages.param_dialog_hint_datetime;
            default -> null;
        };
    }

    private void listenToInput(@NotNull Row row) {
        if (row.input instanceof JComboBox<?> combo) {
            // Also two lookup rows with the same value: the text stays, the name changes
            combo.addItemListener(e -> valueChanged(row));
        }
        listenToFocusComponent(row);
    }

    private void listenToFocusComponent(@NotNull Row row) {
        JComponent component = row.getFocusComponent();
        if (component instanceof JTextComponent text) {
            text.getDocument().addDocumentListener(new DocumentListener() {
                @Override
                public void insertUpdate(DocumentEvent e) {
                    valueChanged(row);
                }

                @Override
                public void removeUpdate(DocumentEvent e) {
                    valueChanged(row);
                }

                @Override
                public void changedUpdate(DocumentEvent e) {
                }
            });
        }
        component.addFocusListener(new FocusAdapter() {
            @Override
            public void focusGained(FocusEvent e) {
                // In a form that scrolls, Tab and the first wrong field can lead to a hidden row
                scrollRectToVisible(SwingUtilities.convertRectangle(row.input.getParent(), row.input.getBounds(), QueryParameterForm.this));
            }
        });
    }

    private void valueChanged(@NotNull Row row) {
        if (row.input instanceof LookupCombo combo) {
            combo.showName(row.getText());
        }
        // The combo also reports the item that a new lookup list has for the same value
        if (row.error != null && !row.getValue().equals(row.checkedValue)) {
            row.error = null;
            updateOutline(row);
            messageListener.run();
        }
    }

    private static void updateOutline(@NotNull Row row) {
        row.input.putClientProperty(FlatClientProperties.OUTLINE, row.error != null ? FlatClientProperties.OUTLINE_ERROR
            : row.lookupError != null ? FlatClientProperties.OUTLINE_WARNING : null);
    }

    //////////////////////////////////////////////////////////
    // Lookup lists

    /**
     * Reads the list of a lookup query in a job (connects if needed), unless it was read from the same connection already.
     */
    private void readLookup(@NotNull Row row, @NotNull LookupCombo combo) {
        LookupTarget target = lookupTarget.get();
        DBPDataSourceContainer container = target.container();
        if (container != null && container == row.lookupSource) {
            return;
        }
        int serial = ++row.lookupSerial;
        cancelLookup(row);
        row.lookupSource = container;
        if (container == null) {
            // Later: the list that is about to open is closed again
            SwingUtilities.invokeLater(() -> lookupRead(row, combo, serial, List.of(), CommonUtils.notEmpty(target.problem())));
            return;
        }
        combo.setToolTipText(ToolsMessages.param_dialog_loading);
        row.lookup = new QueryParameterLookup(this, container, target.defaults(), CommonUtils.notEmpty(row.parameter.getLookupSql()),
            (values, error) -> lookupRead(row, combo, serial, values, error));
        row.lookup.schedule();
    }

    private static void cancelLookup(@NotNull Row row) {
        if (row.lookup != null) {
            row.lookup.cancel();
            row.lookup = null;
        }
    }

    /**
     * The dialog was closed: nobody waits for the lists any more.
     */
    @Override
    public void removeNotify() {
        rows.forEach(QueryParameterForm::cancelLookup);
        super.removeNotify();
    }

    private void lookupRead(
        @NotNull Row row,
        @NotNull LookupCombo combo,
        int serial,
        @NotNull List<QueryParameterLookup.Value> values,
        @Nullable String error
    ) {
        if (serial != row.lookupSerial || !isDisplayable()) {
            // A newer read, or the dialog was closed
            return;
        }
        if (error != null) {
            // Opening the list reads it again
            row.lookupSource = null;
        }
        row.lookupError = error != null ? NLS.bind(ToolsMessages.param_dialog_error_values, error) : null;
        combo.setToolTipText(error != null ? row.lookupError : NLS.bind(ToolsMessages.param_dialog_values, values.size()));
        // A new list closes the popup, which was sized for the old one
        boolean open = combo.isPopupVisible();
        combo.setValues(error != null ? List.of() : values, row.getText());
        combo.showName(row.getText());
        updateOutline(row);
        messageListener.run();
        if (open && error == null) {
            combo.showPopup();
        }
    }

    /**
     * Before the list opens: selects the item of the typed text, and for a schedule reads the list.
     */
    private final class LookupPopupListener implements PopupMenuListener {
        private final Row row;
        private final LookupCombo combo;

        LookupPopupListener(@NotNull Row row, @NotNull LookupCombo combo) {
            this.row = row;
            this.combo = combo;
        }

        @Override
        public void popupMenuWillBecomeVisible(PopupMenuEvent e) {
            combo.selectText(row.getText());
            if (scheduled) {
                readLookup(row, combo);
            }
        }

        @Override
        public void popupMenuWillBecomeInvisible(PopupMenuEvent e) {
        }

        @Override
        public void popupMenuCanceled(PopupMenuEvent e) {
        }
    }

    /**
     * The field of a lookup parameter: any value can be typed, the list shows the values with their names. Its width does
     * not follow the list, so the form keeps its layout when the list arrives.
     */
    private static class LookupCombo extends JComboBox<Object> {
        private final LookupRenderer nameRenderer = new LookupRenderer();
        // Beside the field, in the field's place of the form
        final NameLabel nameLabel = new NameLabel();
        private final JPanel cell = new JPanel(new BorderLayout(UIScale.scale(6), 0)) {
            @Override
            public Dimension getPreferredSize() {
                return LookupCombo.this.getPreferredSize();
            }

            @Override
            public Dimension getMinimumSize() {
                return LookupCombo.this.getMinimumSize();
            }
        };
        private List<QueryParameterLookup.Value> values = List.of();

        LookupCombo(@NotNull String initial) {
            setEditable(true);
            setSelectedItem(initial);
            setRenderer(nameRenderer);
            nameLabel.setVisible(false);
            cell.add(this, BorderLayout.CENTER);
            cell.add(nameLabel, BorderLayout.EAST);
        }

        @Override
        public Dimension getPreferredSize() {
            return new Dimension(UIScale.scale(LOOKUP_WIDTH), super.getPreferredSize().height);
        }

        @Override
        public Dimension getMinimumSize() {
            return new Dimension(UIScale.scale(LOOKUP_MIN_WIDTH), super.getMinimumSize().height);
        }

        /**
         * Replaces the list, keeping the text of the field.
         */
        void setValues(@NotNull List<QueryParameterLookup.Value> newValues, @NotNull String text) {
            values = newValues;
            nameRenderer.setValues(this, values);
            nameLabel.setNames(values);
            QueryParameterLookup.Value selected = find(text);
            DefaultComboBoxModel<Object> model = new DefaultComboBoxModel<>(values.toArray());
            // The same text as in the field, so the combo leaves the field (and its caret) alone
            model.setSelectedItem(selected != null ? selected : text);
            setModel(model);
        }

        /**
         * Selects the item of a typed text, so that the list opens at it.
         */
        void selectText(@NotNull String text) {
            QueryParameterLookup.Value item = getSelectedItem() instanceof QueryParameterLookup.Value selected && selected.getValue().equals(text) ? null : find(text);
            if (item != null) {
                getModel().setSelectedItem(item);
            }
        }

        @Nullable
        private QueryParameterLookup.Value find(@NotNull String text) {
            for (QueryParameterLookup.Value value : values) {
                if (value.getValue().equals(text)) {
                    return value;
                }
            }
            return null;
        }

        /**
         * The item that a text means: the chosen item's, else the first item with that value, else the first one with it
         * but for the blanks around it (a CHAR column pads its values). Null for a value that is not in the list.
         */
        @Nullable
        QueryParameterLookup.Value findItem(@NotNull String text) {
            String shown = text.trim();
            // The field shows a line break of the value as a blank
            if (getSelectedItem() instanceof QueryParameterLookup.Value selected && selected.getValue().replace('\n', ' ').trim().equals(shown)) {
                return selected;
            }
            QueryParameterLookup.Value exact = find(text);
            if (exact != null) {
                return exact;
            }
            for (QueryParameterLookup.Value value : values) {
                if (value.getValue().trim().equals(shown)) {
                    return value;
                }
            }
            return null;
        }

        /**
         * Shows the name of the item that the text of the field means.
         */
        void showName(@NotNull String text) {
            QueryParameterLookup.Value item = findItem(text);
            String name = item != null ? item.getName() : null;
            nameLabel.setText(name);
            nameLabel.setToolTipText(name);
        }
    }

    /**
     * The field of a date parameter: a date or a relative one, which the list offers. The date it stands for today is
     * beside the field.
     */
    private static final class DateCombo extends LookupCombo {
        DateCombo(@NotNull String initial) {
            super(initial);
            setMaximumRowCount(RelativeDate.COMMON_DAYS.size());
            setValues(RelativeDate.COMMON_DAYS.stream().map(day -> new QueryParameterLookup.Value(day, describe(day))).toList(), initial);
            nameLabel.setNames(List.of(new QueryParameterLookup.Value("", LocalDate.now().toString()))); //$NON-NLS-1$
            showName(initial);
        }

        @Override
        public Dimension getPreferredSize() {
            return new Dimension(UIScale.scale(DATE_WIDTH), super.getPreferredSize().height);
        }

        @Override
        void showName(@NotNull String text) {
            boolean relative = RelativeDate.isRelative(text);
            nameLabel.setText(relative ? RelativeDate.resolve(RelativeDate.getDay(text)) : null);
            nameLabel.setVisible(relative);
        }

        /**
         * The day in the language of the user interface, if it is not the one of the day itself, and its date.
         */
        @NotNull
        private static String describe(@NotNull String day) {
            String name = switch (day) {
                case "today" -> ToolsMessages.param_day_today; //$NON-NLS-1$
                case "yesterday" -> ToolsMessages.param_day_yesterday; //$NON-NLS-1$
                case "first day of this month" -> ToolsMessages.param_day_this_month_first; //$NON-NLS-1$
                case "first day of last month" -> ToolsMessages.param_day_last_month_first; //$NON-NLS-1$
                case "last day of last month" -> ToolsMessages.param_day_last_month_last; //$NON-NLS-1$
                case "first day of this year" -> ToolsMessages.param_day_this_year_first; //$NON-NLS-1$
                default -> NLS.bind(ToolsMessages.param_day_days_ago, day.substring(0, day.indexOf(' ')));
            };
            String date = RelativeDate.resolve(day);
            return name.equals(day) ? date : name + ", " + date; //$NON-NLS-1$
        }
    }

    /**
     * The name of the current value. Its width is that of the longest name, up to half of the field's place.
     */
    private static final class NameLabel extends JLabel {
        private int widestName;

        NameLabel() {
            putClientProperty(FlatClientProperties.STYLE, "foreground: $Chromite.secondaryForeground"); //$NON-NLS-1$
            disableHtml(this);
        }

        void setNames(@NotNull List<QueryParameterLookup.Value> values) {
            widestName = getWidestText(this, values.stream().map(value -> CommonUtils.notEmpty(value.getName())).toList());
            setVisible(widestName > 0);
        }

        @Override
        public Dimension getPreferredSize() {
            return new Dimension(Math.min(widestName, getParent().getWidth() / 2), super.getPreferredSize().height);
        }
    }

    /**
     * A value of the list with its name behind it, the names in one column.
     */
    private static final class LookupRenderer extends DefaultListCellRenderer {
        private static final int GAP = 12;
        private static final int MAX_ALIGNED_VALUE_WIDTH = 160;
        private static final int MAX_NAME_WIDTH = 320;

        private int valueWidth;
        @Nullable
        private String name;
        private boolean selected;

        LookupRenderer() {
            disableHtml(this);
        }

        void setValues(@NotNull JComponent combo, @NotNull List<QueryParameterLookup.Value> values) {
            valueWidth = Math.min(getWidestText(combo, values.stream().map(QueryParameterLookup.Value::toString).toList()), UIScale.scale(MAX_ALIGNED_VALUE_WIDTH));
        }

        @Override
        public Component getListCellRendererComponent(JList<?> list, Object value, int index, boolean isSelected, boolean cellHasFocus) {
            super.getListCellRendererComponent(list, value, index, isSelected, cellHasFocus);
            name = value instanceof QueryParameterLookup.Value lookupValue ? lookupValue.getName() : null;
            selected = isSelected;
            return this;
        }

        @Override
        public Dimension getPreferredSize() {
            Dimension size = super.getPreferredSize();
            if (name != null) {
                FontMetrics metrics = getFontMetrics(getFont());
                Insets insets = getInsets();
                size.width = getNameX(metrics) + Math.min(metrics.stringWidth(name), UIScale.scale(MAX_NAME_WIDTH)) + insets.right;
                // An empty value has no line of its own
                size.height = Math.max(size.height, metrics.getHeight() + insets.top + insets.bottom);
            }
            return size;
        }

        @Override
        protected void paintComponent(Graphics g) {
            super.paintComponent(g);
            if (name == null) {
                return;
            }
            FontMetrics metrics = getFontMetrics(getFont());
            Insets insets = getInsets();
            int x = getNameX(metrics);
            int y = insets.top + (getHeight() - insets.top - insets.bottom - metrics.getHeight()) / 2 + metrics.getAscent();
            Color secondary = UIManager.getColor("Chromite.secondaryForeground"); //$NON-NLS-1$
            g.setColor(selected || secondary == null ? getForeground() : secondary);
            BasicGraphicsUtils.drawString(this, (Graphics2D) g,
                BasicGraphicsUtils.getClippedString(this, metrics, name, getWidth() - insets.right - x), x, y);
        }

        private int getNameX(@NotNull FontMetrics metrics) {
            return getInsets().left + Math.max(valueWidth, metrics.stringWidth(CommonUtils.notEmpty(getText()))) + UIScale.scale(GAP);
        }
    }

    private static int getWidestText(@NotNull JComponent component, @NotNull List<String> texts) {
        FontMetrics metrics = component.getFontMetrics(component.getFont());
        return texts.stream().mapToInt(metrics::stringWidth).max().orElse(0);
    }

    /**
     * Values and names come from a database: one that starts with an html tag is shown as it is.
     */
    private static void disableHtml(@NotNull JLabel label) {
        label.putClientProperty("html.disable", Boolean.TRUE); //$NON-NLS-1$
    }
}
