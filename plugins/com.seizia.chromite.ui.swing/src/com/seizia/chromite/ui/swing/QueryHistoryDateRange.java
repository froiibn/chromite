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
import com.seizia.chromite.ui.swing.internal.CoreMessages;
import com.seizia.chromite.ui.swing.internal.EditorMessages;
import com.seizia.chromite.ui.swing.internal.GridEditMessages;
import org.jkiss.code.NotNull;
import org.jkiss.code.Nullable;

import java.awt.*;
import java.awt.event.ActionEvent;
import java.awt.event.InputEvent;
import java.awt.event.KeyEvent;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.time.format.DateTimeParseException;
import java.util.Date;
import javax.swing.*;
import javax.swing.event.DocumentEvent;
import javax.swing.event.DocumentListener;

/**
 * The dates of "Choose dates…" in the period list of the Query History window.
 *
 * 설계: 결과 표와 쿼리 매개변수 폼처럼 날짜를 직접 쓰거나 칸 안의 달력 단추(Alt+Down)로 고른다({@link ResultSetDateTimePicker}). 두 날짜는 그날 전체를 포함한다.
 * 날짜가 아니거나 앞뒤가 바뀌면 확인 단추가 꺼진다.
 *
 * 변경 이력:
 * - 2026-12-27 최초 작성 (작업 810, docs/chromite/swing-sql-editor-plus.md "기록 내보내기")
 */
final class QueryHistoryDateRange extends JDialog {

    private static final String PICK_DATE = "chromite.pickDate"; //$NON-NLS-1$
    private static final int DATE_COLUMNS = 12;

    /**
     * Both days are included.
     */
    record Range(@NotNull LocalDate from, @NotNull LocalDate to) {
        long getStart() {
            return toMillis(from);
        }

        /**
         * The first moment after the range.
         */
        long getEnd() {
            return toMillis(to.plusDays(1));
        }

        private static long toMillis(@NotNull LocalDate date) {
            return date.atStartOfDay(ZoneId.systemDefault()).toInstant().toEpochMilli();
        }

        @NotNull
        @Override
        public String toString() {
            return from.equals(to) ? from.toString() : from + " – " + to; //$NON-NLS-1$
        }
    }

    private final JTextField fromField = createDateField();
    private final JTextField toField = createDateField();
    private final JButton okButton = new JButton(CoreMessages.common_ok);
    @Nullable
    private Range result;

    private QueryHistoryDateRange(@NotNull Window owner, @NotNull Range initial) {
        super(owner, EditorMessages.editor_history_dates_title, ModalityType.APPLICATION_MODAL);
        setDefaultCloseOperation(DISPOSE_ON_CLOSE);
        fromField.setText(initial.from().toString());
        toField.setText(initial.to().toString());
        DocumentListener listener = new DocumentListener() {
            @Override
            public void insertUpdate(DocumentEvent e) {
                okButton.setEnabled(getRange() != null);
            }

            @Override
            public void removeUpdate(DocumentEvent e) {
                okButton.setEnabled(getRange() != null);
            }

            @Override
            public void changedUpdate(DocumentEvent e) {
            }
        };
        fromField.getDocument().addDocumentListener(listener);
        toField.getDocument().addDocumentListener(listener);

        JPanel form = new JPanel(new GridBagLayout());
        addRow(form, 0, EditorMessages.editor_history_dates_from, fromField);
        addRow(form, 1, EditorMessages.editor_history_dates_to, toField);

        okButton.addActionListener(e -> {
            result = getRange();
            dispose();
        });
        JButton cancelButton = new JButton(CoreMessages.common_cancel);
        cancelButton.addActionListener(e -> dispose());
        JPanel buttons = new JPanel(new FlowLayout(FlowLayout.RIGHT, 6, 0));
        buttons.add(okButton);
        buttons.add(cancelButton);

        JPanel content = new JPanel(new BorderLayout(0, 12));
        content.setBorder(BorderFactory.createEmptyBorder(12, 12, 10, 12));
        content.add(form, BorderLayout.CENTER);
        content.add(buttons, BorderLayout.SOUTH);
        setContentPane(content);
        getRootPane().setDefaultButton(okButton);
        getRootPane().registerKeyboardAction(e -> dispose(), KeyStroke.getKeyStroke(KeyEvent.VK_ESCAPE, 0), JComponent.WHEN_IN_FOCUSED_WINDOW);
        pack();
        setResizable(false);
        setLocationRelativeTo(owner);
    }

    /**
     * Asks for the dates; null when canceled.
     */
    @Nullable
    static Range choose(@NotNull Window owner, @NotNull Range initial) {
        QueryHistoryDateRange dialog = new QueryHistoryDateRange(owner, initial);
        dialog.setVisible(true);
        return dialog.result;
    }

    private static void addRow(@NotNull JPanel form, int row, @NotNull String text, @NotNull JTextField field) {
        JLabel label = new JLabel(text);
        label.setLabelFor(field);
        GridBagConstraints constraints = new GridBagConstraints();
        constraints.gridy = row;
        constraints.insets = new Insets(3, 0, 3, 8);
        constraints.anchor = GridBagConstraints.WEST;
        form.add(label, constraints);
        constraints.insets = new Insets(3, 0, 3, 0);
        constraints.weightx = 1;
        constraints.fill = GridBagConstraints.HORIZONTAL;
        form.add(field, constraints);
    }

    @NotNull
    private static JTextField createDateField() {
        JTextField field = new JTextField(DATE_COLUMNS);
        Action action = new AbstractAction(GridEditMessages.gridedit_pick_date) {
            @Override
            public void actionPerformed(ActionEvent e) {
                pickDate(field);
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
        return field;
    }

    private static void pickDate(@NotNull JTextField field) {
        LocalDate date = parse(field.getText());
        Date picked = ResultSetDateTimePicker.pick(field, ResultSetDateTimePicker.Kind.DATE, date == null ? null : java.sql.Date.valueOf(date));
        if (picked != null) {
            field.setText(Instant.ofEpochMilli(picked.getTime()).atZone(ZoneId.systemDefault()).toLocalDate().toString());
        }
        field.requestFocusInWindow();
    }

    @Nullable
    private Range getRange() {
        LocalDate from = parse(fromField.getText());
        LocalDate to = parse(toField.getText());
        return from == null || to == null || to.isBefore(from) ? null : new Range(from, to);
    }

    @Nullable
    private static LocalDate parse(@NotNull String text) {
        try {
            return LocalDate.parse(text.trim());
        } catch (DateTimeParseException e) {
            return null;
        }
    }
}
