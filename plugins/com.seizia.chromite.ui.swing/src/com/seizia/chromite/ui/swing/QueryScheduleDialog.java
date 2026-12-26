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
import com.seizia.chromite.ui.swing.internal.ToolsMessages;
import org.eclipse.osgi.util.NLS;
import org.jkiss.code.NotNull;
import org.jkiss.code.Nullable;
import com.seizia.chromite.model.DBPDataSourceContainer;

import javax.swing.*;
import java.awt.*;
import java.awt.event.KeyEvent;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Objects;

/**
 * 쿼리의 "Schedule…": 예약 실행 정의(언제, 어느 서버, 매개변수 값, 알림 조건, 사용 여부)와 이 PC에서 돌릴지를 정한다.
 *
 * 설계: cron 문법 없이 세 가지 형태(N분/N시간마다, 매일 HH:mm, 평일 HH:mm)만 고른다. 서버는 여러 개를 고를 수 있다(같은 쿼리를 서버마다 실행).
 * 매개변수 값은 SQL에서 찾은 매개변수마다 하나이고, 비우면 정의의 기본값이다. 입력 칸과 검사는 실행할 때의 대화상자와 같은
 * {@link QueryParameterForm}이다. 조회 목록은 펼칠 때 첫 번째로 고른 서버에서 읽는다(대화상자를 여는 것만으로 연결하지 않음). 사용자가 바꾸지 않은
 * 값은 파일에 있던 대로 둔다: 파일에 없던 값(실행할 때의 기본값)을 새로 쓰지 않고, 지금 SQL에 없어 칸이 없는 매개변수의 값도 지우지 않는다.
 * 정의는 파일에, "Active on this computer"는 이 PC의 설정에 저장한다
 * (docs/chromite/swing-query-library.md "예약 실행").
 *
 * 변경 이력:
 * - 2026-11-06 Query Library ③: 최초 작성 (docs/chromite/swing-query-library.md "예약 실행")
 * - 2026-11-06 Connections·Parameters 목록이 한 줄로 줄고 빈 띠가 생기던 문제: 창이 선호 크기보다 1px만 작아도(화면 배율 반올림)
 *   GridBagLayout이 모든 칸을 최소 크기로 놓는데 스크롤 창의 최소 높이가 한 줄이었다. 두 목록에 최소 높이와 세로 가중치를 줌
 *   (docs/chromite/swing-query-library.md "예약 실행")
 * - 2026-11-06 화면 문구를 ToolsMessages로 옮김(OS 언어를 따름)
 * - 2026-11-12 Parameters 목록의 두 열을 머리글과 값의 폭으로: 표가 폭을 반씩 나눠 영어 머리글이
 *   "Value for scheduled r…"로 잘렸다(앱 변경 #81, docs/chromite/swing-query-library.md "예약 실행")
 * - 2026-11-12 When 칸을 {@link ScheduleWhenPanel}로 떼어 저장된 작업의 예약 대화상자와 함께 씀(앱 변경 #104, docs/chromite/task-scheduling.md)
 * - 2026-12-26 Parameters 표를 {@link QueryParameterForm}으로 바꿈(표시 이름, 형식별 입력, 확인할 때 검사), 바꾸지 않은 값과 칸이 없는 값을 그대로 둠
 *   (앱 변경 719, docs/chromite/swing-query-library.md "입력 폼")
 * - 2026-12-26 읽을 수 없는 일정이면 열 때 그 값을 오류 줄에 보임(결함 725)
 * - 2026-12-26 값의 이름은 대소문자를 가리지 않음(SQL이 {@code :Min}이면 {@code param.min}). 조회 목록을 쿼리의 DB/스키마에서 읽음
 *   (앱 변경 728, 같은 문서 "예약 실행", "조회 목록 읽기")
 */
final class QueryScheduleDialog extends JDialog {

    // Room around the parameter fields inside their scroll pane
    private static final int PARAMETERS_PADDING = 6;
    // About four rows; more parameters scroll
    private static final int MAX_PARAMETERS_HEIGHT = 150;

    /**
     * Condition choices: label and the subject/operator of the file's condition text.
     */
    private record ConditionChoice(@NotNull String label, @Nullable String subject, @Nullable String operator) {
        @Override
        public String toString() {
            return label;
        }
    }

    private static final ConditionChoice[] CONDITIONS = {
        new ConditionChoice(ToolsMessages.schedule_condition_always, null, null),
        new ConditionChoice(NLS.bind(ToolsMessages.schedule_choice_rows, ">"), "rows", ">"), //$NON-NLS-1$ //$NON-NLS-2$ //$NON-NLS-3$
        new ConditionChoice(NLS.bind(ToolsMessages.schedule_choice_rows, ">="), "rows", ">="), //$NON-NLS-1$ //$NON-NLS-2$ //$NON-NLS-3$
        new ConditionChoice(NLS.bind(ToolsMessages.schedule_choice_rows, "="), "rows", "="), //$NON-NLS-1$ //$NON-NLS-2$ //$NON-NLS-3$
        new ConditionChoice(NLS.bind(ToolsMessages.schedule_choice_first, ">"), "first", ">"), //$NON-NLS-1$ //$NON-NLS-2$ //$NON-NLS-3$
        new ConditionChoice(NLS.bind(ToolsMessages.schedule_choice_first, ">="), "first", ">="), //$NON-NLS-1$ //$NON-NLS-2$ //$NON-NLS-3$
        new ConditionChoice(NLS.bind(ToolsMessages.schedule_choice_first, "<"), "first", "<"), //$NON-NLS-1$ //$NON-NLS-2$ //$NON-NLS-3$
        new ConditionChoice(NLS.bind(ToolsMessages.schedule_choice_first, "<="), "first", "<="), //$NON-NLS-1$ //$NON-NLS-2$ //$NON-NLS-3$
        new ConditionChoice(NLS.bind(ToolsMessages.schedule_choice_first, "="), "first", "="), //$NON-NLS-1$ //$NON-NLS-2$ //$NON-NLS-3$
        new ConditionChoice(NLS.bind(ToolsMessages.schedule_choice_first, "!="), "first", "!="), //$NON-NLS-1$ //$NON-NLS-2$ //$NON-NLS-3$
    };

    /**
     * A connection that can be checked: one of this computer, or a target of another computer that was not found.
     */
    private record TargetChoice(@NotNull QueryLibrarySchedule.Target target, @Nullable DBPDataSourceContainer container) {
        @Override
        public String toString() {
            return container != null ? container.getName() : NLS.bind(ToolsMessages.library_connection_not_found, target.name());
        }
    }

    private final JCheckBox enabledBox = new JCheckBox(ToolsMessages.schedule_enabled);
    private final ScheduleWhenPanel when;
    private final List<JCheckBox> targetBoxes = new ArrayList<>();
    private final List<TargetChoice> targetChoices = new ArrayList<>();
    private final QueryParameterForm parametersForm;
    // The query's database/schema, for the lookup lists
    private final SqlEditorPanel.DefaultObjectNames defaults;
    // The values as the fields showed them first: what was not changed is not written
    private final Map<String, String> openedValues;
    // Null for a query without a schedule
    @Nullable
    private final QueryLibrarySchedule savedSchedule;
    private final boolean readOnly;
    private final JComboBox<ConditionChoice> conditionCombo = new JComboBox<>(CONDITIONS);
    private final JTextField conditionValueField = new JTextField(8);
    private final JCheckBox activeBox = new JCheckBox(ToolsMessages.schedule_active);
    private final JLabel errorLabel = new JLabel(" ");
    @Nullable
    private QueryLibrarySchedule result;
    private boolean removed;

    private QueryScheduleDialog(@NotNull Window owner, @NotNull QueryLibraryItem item, boolean active, boolean readOnly) {
        super(owner, NLS.bind(ToolsMessages.schedule_title, item.getName()), ModalityType.APPLICATION_MODAL);
        setDefaultCloseOperation(DISPOSE_ON_CLOSE);
        this.readOnly = readOnly;
        savedSchedule = item.getSchedule();
        QueryLibrarySchedule schedule = item.getSchedule() != null ? item.getSchedule() : new QueryLibrarySchedule();

        when = new ScheduleWhenPanel(schedule);
        enabledBox.setSelected(item.getSchedule() == null || schedule.isEnabled());
        activeBox.setSelected(active || item.getSchedule() == null);
        activeBox.setToolTipText(ToolsMessages.schedule_active_tip);

        // Connections: those of this computer, plus targets of another computer that are not found here
        JPanel targetsPanel = new JPanel();
        targetsPanel.setLayout(new BoxLayout(targetsPanel, BoxLayout.Y_AXIS));
        List<QueryLibrarySchedule.Target> targets = new ArrayList<>(schedule.getTargets());
        if (item.getSchedule() == null && item.getTargetMode() == QueryLibraryItem.TargetMode.CONNECTION && item.getTargetName() != null) {
            targets.add(new QueryLibrarySchedule.Target(item.getTargetId(), item.getTargetName()));
        }
        List<DBPDataSourceContainer> connections = QueryLibraryEditor.getConnections();
        for (DBPDataSourceContainer container : connections) {
            boolean checked = false;
            for (QueryLibrarySchedule.Target target : targets) {
                if (container == QueryLibraryEditor.findConnection(target.id(), target.name())) {
                    checked = true;
                }
            }
            addTarget(targetsPanel, new TargetChoice(new QueryLibrarySchedule.Target(container.getId(), container.getName()), container), checked);
        }
        for (QueryLibrarySchedule.Target target : targets) {
            if (QueryLibraryEditor.findConnection(target.id(), target.name()) == null) {
                addTarget(targetsPanel, new TargetChoice(target, null), true);
            }
        }
        JScrollPane targetsScroll = new JScrollPane(targetsPanel);
        targetsScroll.setPreferredSize(new Dimension(260, 110));
        // GridBagLayout lays every cell out at its minimum size as soon as the form is a little smaller than preferred,
        // and a scroll pane's minimum is one line: keep a few rows
        targetsScroll.setMinimumSize(new Dimension(160, 80));

        defaults = new SqlEditorPanel.DefaultObjectNames(item.getDatabase(), item.getSchema());
        Map<String, Boolean> kinds = QueryParameterBinder.detect(targets.stream()
            .map(target -> QueryLibraryEditor.findConnection(target.id(), target.name()))
            .filter(Objects::nonNull).findFirst().orElse(null), item.getSql());
        parametersForm = new QueryParameterForm(
            QueryParameterForm.createFields(QueryParameterDefinitionsDialog.merge(item.getParameters(), kinds), kinds),
            schedule.getParameterValues(), this::getLookupTarget, true, this::showParametersMessage);
        openedValues = parametersForm.getValues();
        JScrollPane parametersScroll = createParametersScroll(parametersForm);

        QueryLibrarySchedule.Condition condition = schedule.getCondition();
        if (condition != null) {
            for (ConditionChoice choice : CONDITIONS) {
                if (condition.subject().equals(choice.subject()) && condition.operator().equals(choice.operator())) {
                    conditionCombo.setSelectedItem(choice);
                }
            }
            conditionValueField.setText(condition.value());
        } else {
            conditionValueField.setText("0"); //$NON-NLS-1$
        }
        conditionCombo.addActionListener(e -> updateEnabled());
        conditionCombo.setToolTipText(ToolsMessages.schedule_condition_tip);

        JPanel conditionPanel = new JPanel(new FlowLayout(FlowLayout.LEFT, 6, 0));
        conditionPanel.add(conditionCombo);
        conditionPanel.add(conditionValueField);

        JPanel form = new JPanel(new GridBagLayout());
        int row = 0;
        addRow(form, row++, null, enabledBox, 0);
        // In a wide dialog the panel alone would be placed in the middle of its cell
        JPanel whenPanel = new JPanel(new BorderLayout());
        whenPanel.add(when, BorderLayout.WEST);
        addRow(form, row++, ToolsMessages.schedule_when, whenPanel, 0);
        // The two lists take the extra height of a larger dialog; the other rows keep theirs
        addRow(form, row++, ToolsMessages.schedule_connections, targetsScroll, 1);
        if (!kinds.isEmpty()) {
            addRow(form, row++, ToolsMessages.schedule_parameters, parametersScroll, 1);
        }
        addRow(form, row++, ToolsMessages.schedule_alert_when, conditionPanel, 0);
        addRow(form, row, null, activeBox, 0);

        errorLabel.putClientProperty(FlatClientProperties.STYLE, "foreground: $Chromite.status.error"); //$NON-NLS-1$
        JButton okButton = new JButton(ToolsMessages.button_ok);
        okButton.addActionListener(e -> accept());
        JButton removeButton = new JButton(ToolsMessages.schedule_remove);
        removeButton.setEnabled(item.getSchedule() != null);
        removeButton.addActionListener(e -> {
            result = null;
            removed = true;
            dispose();
        });
        JButton cancelButton = new JButton(ToolsMessages.button_cancel);
        cancelButton.addActionListener(e -> dispose());
        JPanel buttons = new JPanel(new FlowLayout(FlowLayout.RIGHT, 6, 0));
        buttons.add(okButton);
        buttons.add(cancelButton);
        JPanel south = new JPanel(new BorderLayout(0, 8));
        south.add(errorLabel, BorderLayout.NORTH);
        south.add(removeButton, BorderLayout.WEST);
        south.add(buttons, BorderLayout.EAST);

        JPanel content = new JPanel(new BorderLayout(0, 10));
        content.setBorder(BorderFactory.createEmptyBorder(10, 12, 10, 12));
        content.add(form, BorderLayout.CENTER);
        content.add(south, BorderLayout.SOUTH);
        setContentPane(content);
        getRootPane().setDefaultButton(okButton);
        getRootPane().registerKeyboardAction(e -> dispose(),
            KeyStroke.getKeyStroke(KeyEvent.VK_ESCAPE, 0), JComponent.WHEN_IN_FOCUSED_WINDOW);
        updateEnabled();
        if (savedSchedule != null && savedSchedule.getProblem() != null) {
            // The fields show defaults for what can't be read: OK replaces it
            showError(savedSchedule.getProblem());
        }
        pack();
        setLocationRelativeTo(owner);
    }

    /**
     * The edited schedule.
     *
     * @param schedule the new schedule, or null if it was removed
     * @param active   whether it runs on this computer
     */
    record Result(@Nullable QueryLibrarySchedule schedule, boolean active) {
    }

    /**
     * @param active   whether the query's schedule runs on this computer now
     * @param readOnly the query's file can't be changed: only whether the schedule runs on this computer is kept
     * @return the result, or null if canceled
     */
    @Nullable
    static Result open(@NotNull Component parent, @NotNull QueryLibraryItem item, boolean active, boolean readOnly) {
        Window owner = SwingUtilities.getWindowAncestor(parent);
        QueryScheduleDialog dialog = new QueryScheduleDialog(owner != null ? owner : JOptionPane.getRootFrame(), item, active, readOnly);
        dialog.setVisible(true);
        if (dialog.removed) {
            return new Result(null, false);
        }
        return dialog.result != null ? new Result(dialog.result, dialog.activeBox.isSelected()) : null;
    }

    /**
     * The parameter fields as wide as the scroll pane, so that they scroll only down.
     */
    @NotNull
    private static JScrollPane createParametersScroll(@NotNull QueryParameterForm form) {
        JPanel top = new JPanel(new BorderLayout());
        top.setBorder(BorderFactory.createEmptyBorder(PARAMETERS_PADDING, PARAMETERS_PADDING, 0, 0));
        top.add(form, BorderLayout.NORTH);
        JScrollPane scroll = new JScrollPane(new OptionsDialog.PageView(top));
        Insets insets = scroll.getInsets();
        Dimension size = top.getPreferredSize();
        scroll.setPreferredSize(new Dimension(
            size.width + insets.left + insets.right + UIManager.getInt("ScrollBar.width"), //$NON-NLS-1$
            Math.min(size.height + insets.top + insets.bottom, MAX_PARAMETERS_HEIGHT)));
        scroll.setMinimumSize(new Dimension(160, 70));
        return scroll;
    }

    /**
     * The connection that lookup lists are read from: the first one that is checked.
     */
    @NotNull
    private QueryParameterForm.LookupTarget getLookupTarget() {
        for (int i = 0; i < targetBoxes.size(); i++) {
            if (targetBoxes.get(i).isSelected()) {
                TargetChoice choice = targetChoices.get(i);
                return new QueryParameterForm.LookupTarget(choice.container(), choice.container() != null ? null : choice.toString(), defaults);
            }
        }
        return new QueryParameterForm.LookupTarget(null, ToolsMessages.schedule_error_connections, null);
    }

    private void showParametersMessage() {
        showError(parametersForm.getMessage());
    }

    private void showError(@Nullable String message) {
        errorLabel.setText(message != null ? message : " ");
        // A server's error may be longer than the line
        errorLabel.setToolTipText(message);
    }

    private void addTarget(@NotNull JPanel panel, @NotNull TargetChoice choice, boolean checked) {
        JCheckBox box = new JCheckBox(choice.toString(), checked);
        targetBoxes.add(box);
        targetChoices.add(choice);
        panel.add(box);
    }

    private void updateEnabled() {
        ConditionChoice choice = (ConditionChoice) conditionCombo.getSelectedItem();
        conditionValueField.setEnabled(choice != null && choice.subject() != null);
    }

    /**
     * @param weighty share of the extra height; a control that gets some fills its cell in both directions
     */
    private static void addRow(@NotNull JPanel form, int row, @Nullable String label, @NotNull JComponent control, double weighty) {
        GridBagConstraints c = new GridBagConstraints();
        c.gridy = row;
        c.anchor = GridBagConstraints.NORTHWEST;
        c.insets = new Insets(0, 0, 8, 10);
        if (label != null) {
            c.gridx = 0;
            form.add(new JLabel(label), c);
        }
        c.gridx = 1;
        c.fill = weighty > 0 ? GridBagConstraints.BOTH : GridBagConstraints.HORIZONTAL;
        c.weightx = 1;
        c.weighty = weighty;
        form.add(control, c);
    }

    private void accept() {
        QueryLibrarySchedule schedule = new QueryLibrarySchedule();
        schedule.setEnabled(enabledBox.isSelected());
        if (!when.apply(schedule)) {
            showError(ToolsMessages.schedule_error_time);
            return;
        }
        for (int i = 0; i < targetBoxes.size(); i++) {
            if (targetBoxes.get(i).isSelected()) {
                schedule.getTargets().add(targetChoices.get(i).target());
            }
        }
        if (schedule.getTargets().isEmpty()) {
            showError(ToolsMessages.schedule_error_connections);
            return;
        }
        // Nothing is saved for a file that can't be changed, so its values must not keep the user from OK
        if (!readOnly && !parametersForm.check()) {
            showParametersMessage();
            return;
        }
        applyParameterValues(schedule.getParameterValues());
        ConditionChoice choice = (ConditionChoice) conditionCombo.getSelectedItem();
        if (choice != null && choice.subject() != null) {
            String value = conditionValueField.getText().trim();
            if (value.isEmpty()) {
                showError(ToolsMessages.schedule_error_condition);
                return;
            }
            schedule.setCondition(new QueryLibrarySchedule.Condition(choice.subject(), choice.operator(), value));
        }
        result = schedule;
        dispose();
    }

    /**
     * The saved values with the user's changes. A value that was not changed stays as the file has it, also the missing
     * one that runs with the default, and so does the value of a parameter that the SQL no longer has. A cleared value is
     * removed: the run then uses the default ({@link QueryScheduler}).
     */
    private void applyParameterValues(@NotNull Map<String, String> values) {
        if (savedSchedule != null) {
            values.putAll(savedSchedule.getParameterValues());
        }
        parametersForm.getValues().forEach((name, value) -> {
            if (savedSchedule != null && value.equals(openedValues.get(name))) {
                return;
            }
            QueryLibraryParameter.putValue(values, name, value);
            if (value.isEmpty()) {
                values.remove(name);
            }
        });
    }
}
