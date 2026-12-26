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
import com.seizia.chromite.debug.DBGConstants;
import com.seizia.chromite.model.DBPDataSourceContainer;
import com.seizia.chromite.model.struct.rdb.DBSProcedureParameter;
import com.seizia.chromite.ui.swing.internal.CoreMessages;
import com.seizia.chromite.ui.swing.internal.DebugMessages;
import org.eclipse.osgi.util.NLS;
import org.jkiss.code.NotNull;
import org.jkiss.code.Nullable;
import org.jkiss.utils.CommonUtils;

import javax.swing.*;
import java.awt.*;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * Start dialog of the procedure debugger: run the routine with arguments, or wait for another session's call.
 *
 * 설계: 쿼리 창의 매개 변수 대화상자({@link QueryParameterDialog})는 쿼리 글({@code SQLQuery})의 {@code :name} 매개 변수에 묶여 있어
 * 루틴 인수에 쓸 수 없다. 값을 SQL 식으로 받는 규칙(문자열은 따옴표, NULL)은 그 대화상자의 스크립트 모드와 SWT 디버거 구성 패널
 * ({@code PostgreDebugPanelFunction})과 같게 했다. 표는 SWT 패널처럼 이름·형식·방향·값이다. SWT 패널에서는 막아 두었던
 * attach(Global) 모드를 켰다: 모델이 지원하고 서버에서 확인했다(docs/chromite/procedure-debugger.md "pldbgapi 동작").
 * attach를 지원하지 않는 디버거(Oracle {@code DBMS_DEBUG})에서는 그 선택을 끄고 이유를 도움말로 보인다.
 *
 * 변경 이력:
 * - 2026-11-07 최초 작성 (docs/chromite/procedure-debugger.md)
 * - 2026-11-07 attach 지원 여부 인수(Oracle 디버거)
 * - 2026-11-08 인수 표를 {@link RoutineArgumentTable}로 옮겨 Execute Procedure 대화상자와 함께 씀 (docs/chromite/swing-routines.md)
 * - 2026-11-08 설계 설명의 쿼리 창 매개 변수 대화상자를 합친 대화상자({@link QueryParameterDialog})로 고침
 * - 2026-11-16 프로세스 ID 칸이 숫자만 받음({@link NumberInputFilter}, 앱 변경 #142)
 * - 2026-11-17 단추를 그룹에 먼저 넣고 이전 방식을 복원함: 복원한 attach 선택이 그룹에 들어갈 때 풀려 로컬로 열렸음(앱 변경 #144)
 * - 2026-12-26 쓰기 전에 연결 이름을 입력하게 하는 연결 유형이면 단추 위에 그 줄({@link ConnectionNameRow})을 두고 취소가 기본 단추
 *   (작업 721, docs/chromite/production-protection.md)
 * - 2026-12-26 로컬 시작은 연결 유형의 쓰기 허용 시간 밖이면 거절(attach는 다른 세션을 지켜볼 뿐이라 시작함) (작업 722,
 *   docs/chromite/production-protection.md "쓰기 허용 시간")
 */
final class DebugStartDialog extends JDialog {

    private final DBPDataSourceContainer connection;
    private final List<DBSProcedureParameter> parameters;
    private final List<String> values = new ArrayList<>();
    private final JRadioButton localButton = new JRadioButton(DebugMessages.debug_start_mode_local, true);
    private final JRadioButton attachButton = new JRadioButton(DebugMessages.debug_start_mode_attach);
    private final JTextField processField = new JTextField(8);
    private final RoutineArgumentTable table;
    @Nullable
    private Map<String, Object> result;

    private DebugStartDialog(
        @Nullable Window owner,
        @NotNull DBPDataSourceContainer connection,
        @NotNull String routineName,
        @NotNull List<DBSProcedureParameter> parameters,
        @Nullable Map<String, Object> previous,
        boolean attachSupported
    ) {
        super(owner, NLS.bind(DebugMessages.debug_start_title, routineName), ModalityType.APPLICATION_MODAL);
        setDefaultCloseOperation(DISPOSE_ON_CLOSE);
        this.connection = connection;
        this.parameters = parameters;
        Object previousValues = previous == null ? null : previous.get(DBGConstants.ATTR_PARAMETERS);
        for (int i = 0; i < parameters.size(); i++) {
            values.add(previousValues instanceof List<?> list && list.size() == parameters.size() ? CommonUtils.toString(list.get(i)) : ""); //$NON-NLS-1$
        }
        // Grouped before the previous mode is restored: a selected button that joins a group with a selected member is deselected
        ButtonGroup group = new ButtonGroup();
        group.add(localButton);
        group.add(attachButton);
        if (attachSupported && previous != null && DBGConstants.ATTACH_KIND_GLOBAL.equals(previous.get(DBGConstants.ATTR_ATTACH_KIND))) {
            attachButton.setSelected(true);
            processField.setText(CommonUtils.toString(previous.get(DBGConstants.ATTR_ATTACH_PROCESS)));
        }
        // A process ID: digits only (installed after the previous value, which stays as it was)
        NumberInputFilter.install(processField, false);
        if (!attachSupported) {
            attachButton.setEnabled(false);
            attachButton.setToolTipText(DebugMessages.debug_start_attach_unsupported);
        }

        table = new RoutineArgumentTable(parameters, values, parameter -> localButton.isSelected());

        JPanel modePanel = new JPanel(new GridBagLayout());
        GridBagConstraints gc = new GridBagConstraints();
        gc.gridx = 0;
        gc.gridy = 0;
        gc.gridwidth = 2;
        gc.anchor = GridBagConstraints.WEST;
        modePanel.add(localButton, gc);
        gc.gridy++;
        modePanel.add(attachButton, gc);
        gc.gridy++;
        gc.gridwidth = 1;
        gc.insets = new Insets(0, UIScale.scale(24), 0, UIScale.scale(6));
        modePanel.add(new JLabel(DebugMessages.debug_start_pid), gc);
        gc.gridx = 1;
        gc.insets = new Insets(0, 0, 0, 0);
        modePanel.add(processField, gc);

        JPanel parametersPanel = new JPanel(new BorderLayout(0, UIScale.scale(4)));
        parametersPanel.add(new JLabel(parameters.isEmpty() ? DebugMessages.debug_start_no_params : DebugMessages.debug_start_params),
            BorderLayout.NORTH);
        if (!parameters.isEmpty()) {
            JScrollPane scrollPane = new JScrollPane(table);
            scrollPane.setPreferredSize(new Dimension(UIScale.scale(560), UIScale.scale(160)));
            parametersPanel.add(scrollPane, BorderLayout.CENTER);
        }

        JButton startButton = new JButton(DebugMessages.debug_start_button);
        startButton.addActionListener(e -> accept());
        JButton cancelButton = new JButton(CoreMessages.common_cancel);
        cancelButton.addActionListener(e -> dispose());
        JPanel buttons = new JPanel(new FlowLayout(FlowLayout.RIGHT, UIScale.scale(6), 0));
        buttons.add(startButton);
        buttons.add(cancelButton);

        localButton.addActionListener(e -> updateEnablement());
        attachButton.addActionListener(e -> updateEnablement());
        updateEnablement();

        ConnectionNameRow nameRow = ConnectionNameRow.isRequired(connection) ? new ConnectionNameRow(List.of(connection), startButton) : null;
        JPanel bottom = new JPanel(new BorderLayout(0, UIScale.scale(10)));
        if (nameRow != null) {
            bottom.add(nameRow, BorderLayout.CENTER);
        }
        bottom.add(buttons, BorderLayout.SOUTH);

        JPanel content = new JPanel(new BorderLayout(0, UIScale.scale(10)));
        content.setBorder(BorderFactory.createEmptyBorder(UIScale.scale(12), UIScale.scale(12), UIScale.scale(12), UIScale.scale(12)));
        content.add(modePanel, BorderLayout.NORTH);
        content.add(parametersPanel, BorderLayout.CENTER);
        content.add(bottom, BorderLayout.SOUTH);
        setContentPane(content);
        getRootPane().setDefaultButton(nameRow == null ? startButton : cancelButton);
        getRootPane().registerKeyboardAction(e -> dispose(), KeyStroke.getKeyStroke("ESCAPE"), JComponent.WHEN_IN_FOCUSED_WINDOW); //$NON-NLS-1$
        pack();
        setLocationRelativeTo(owner);
        if (nameRow != null) {
            SwingUtilities.invokeLater(nameRow::requestFocusInField);
        }
    }

    /**
     * Shows the dialog.
     *
     * @param connection the connection the routine runs on
     * @param parameters the routine's input parameters, in order
     * @param previous   the configuration of the last start (its answers are offered again), or null
     * @param attachSupported the debugger can wait for another session's call
     * @return the debug configuration ({@link DBGConstants} keys), or null if canceled
     */
    @Nullable
    static Map<String, Object> show(
        @NotNull Component parent,
        @NotNull DBPDataSourceContainer connection,
        @NotNull String routineName,
        @NotNull List<DBSProcedureParameter> parameters,
        @Nullable Map<String, Object> previous,
        boolean attachSupported
    ) {
        DebugStartDialog dialog = new DebugStartDialog(SwingUtilities.getWindowAncestor(parent), connection, routineName, parameters, previous,
            attachSupported);
        dialog.setVisible(true);
        return dialog.result;
    }

    private void updateEnablement() {
        processField.setEnabled(attachButton.isSelected());
        if (table.isEditing()) {
            table.getCellEditor().stopCellEditing();
        }
        table.setEnabled(localButton.isSelected());
    }

    private void accept() {
        if (table.isEditing()) {
            table.getCellEditor().stopCellEditing();
        }
        Map<String, Object> configuration = new HashMap<>();
        if (attachButton.isSelected()) {
            String process = processField.getText().trim();
            if (!process.isEmpty() && !CommonUtils.isNumber(process)) {
                JOptionPane.showMessageDialog(this, DebugMessages.debug_start_pid_invalid, getTitle(), JOptionPane.WARNING_MESSAGE);
                return;
            }
            configuration.put(DBGConstants.ATTR_ATTACH_KIND, DBGConstants.ATTACH_KIND_GLOBAL);
            configuration.put(DBGConstants.ATTR_ATTACH_PROCESS, process);
        } else {
            for (int i = 0; i < parameters.size(); i++) {
                if (CommonUtils.isEmptyTrimmed(values.get(i))) {
                    JOptionPane.showMessageDialog(this, NLS.bind(DebugMessages.debug_start_value_missing, parameters.get(i).getName()),
                        getTitle(), JOptionPane.WARNING_MESSAGE);
                    table.changeSelection(i, 3, false, false);
                    return;
                }
            }
            if (!SwingPlatformUI.checkWriteHours(List.of(connection), this, getTitle())) {
                return;
            }
            configuration.put(DBGConstants.ATTR_ATTACH_KIND, DBGConstants.ATTACH_KIND_LOCAL);
        }
        // Kept in attach mode too, so the next start offers them again
        configuration.put(DBGConstants.ATTR_PARAMETERS, new ArrayList<>(values));
        result = configuration;
        dispose();
    }
}
