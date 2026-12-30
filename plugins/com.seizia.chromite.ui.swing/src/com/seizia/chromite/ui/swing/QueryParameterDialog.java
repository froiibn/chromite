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
import com.seizia.chromite.ui.swing.internal.ToolsMessages;
import org.eclipse.osgi.util.NLS;
import org.jkiss.code.NotNull;
import org.jkiss.code.Nullable;
import com.seizia.chromite.model.DBPDataSourceContainer;

import javax.swing.*;
import java.awt.*;
import java.awt.event.KeyEvent;
import java.util.List;
import java.util.Map;

/**
 * 실행할 때 매개변수 값을 묻는 대화상자. 쿼리 창의 모든 매개변수 입력이 이 대화상자 하나를 쓴다: Query Library 쿼리와 기록에서 다시 연
 * 바인딩 실행({@link #open}), 평범한 쿼리 창의 스크립트가 실행 중에 만난 매개변수({@link #openForScript}).
 *
 * 설계:
 * <ul>
 *     <li>입력 칸, 조회 목록, 검사와 틀린 칸 표시는 예약 대화상자와 함께 쓰는 {@link QueryParameterForm}이다. 이 대화상자는 그 위의 문장,
 *     안내, 오류 줄, 단추를 둔다.</li>
 *     <li>처음 값은 부르는 쪽이 정한다: 라이브러리 쿼리는 이 PC의 마지막 입력값({@link QueryLibraryState}), 없으면 정의의 기본값,
 *     평범한 쿼리 창은 DBeaver의 매개변수 기록({@code SQLQueryParameterRegistry}), 기록에서 연 실행은 기록된 값이다.</li>
 *     <li>실행 단추를 누르면 형식·필수 검사({@link QueryParameterForm#check})를 하고, 틀리면 닫지 않고 오류 줄에 보인다. 읽지 못한 조회 목록도
 *     그 줄에 보인다.</li>
 *     <li>스크립트 모드({@link #openForScript})는 엔진이 문장 하나에서 값을 물을 때라 그 문장을 위에 보이고, SWT와 같은 Ignore 단추
 *     (이 스크립트 끝까지 매개변수를 무시)를 둔다. 처음에는 쿼리 창에 별도 대화상자({@code SqlParameterDialog}, 이름·값 표)가 있었으나
 *     이 대화상자와 하나로 합쳤다: 입력 칸, 오류 표시, Enter = 실행이 모든 쿼리 창에서 같다.</li>
 * </ul>
 *
 * 변경 이력:
 * - 2026-11-06 Query Library: 최초 작성 (docs/chromite/swing-query-library.md "매개변수")
 * - 2026-11-06 화면 문구를 ToolsMessages로 옮김(OS 언어를 따름)
 * - 2026-11-07 오류 문구를 {@link ErrorText}로 만듦(클래스 이름이 화면에 나오지 않게, docs/chromite/swing-frontend.md "오류 문구")
 * - 2026-11-08 쿼리 창의 매개변수 대화상자({@code SqlParameterDialog})를 합침: 스크립트 모드(문장 미리 보기, Ignore), 줄마다 SQL 글자 여부와
 *   표식, 열 때 첫 입력 칸에 초점 (docs/chromite/swing-query-library.md "매개변수 대화상자와 바인딩 하나로")
 * - 2026-11-16 숫자 형식 매개 변수 칸이 숫자, 앞의 빼기 부호, 점 하나만 받음({@link NumberInputFilter}, 앱 변경 #142)
 * - 2026-12-11 읽기 전용 연결에서 데이터나 개체를 바꾸는 조회 쿼리는 보내지 않고 거절(앱 변경 277,
 *   docs/chromite/swing-sql-exec-safety.md "사용자가 쓴 SQL을 보내는 다른 길")
 * - 2026-12-12 세션을 읽기·쓰기로 바꾸는 조회 쿼리도 그 거절 글로 거절(같은 판단, 앱 변경 326,
 *   docs/chromite/swing-sql-exec-safety.md "읽기·쓰기 전환을 모든 경로에서 거절")
 * - 2026-12-26 입력 칸을 {@link QueryParameterForm}으로 옮겨 예약 대화상자와 함께 씀. 읽지 못한 조회 목록을 오류 줄에 보임
 *   (앱 변경 719, docs/chromite/swing-query-library.md "입력 폼")
 * - 2026-12-26 조회 목록을 실행할 DB/스키마에서 읽음(앱 변경 728, 같은 문서 "조회 목록 읽기")
 * - 2026-12-30 문장을 줄바꿈 {@code \n}으로 보임: 실행하는 문장이 파일의 줄바꿈을 가진다 (작업 1325,
 *   docs/chromite/swing-sql-editor-plus.md "줄바꿈")
 */
final class QueryParameterDialog extends JDialog {

    private static final int MAX_ROWS_WITHOUT_SCROLLING = 10;

    enum Action {
        RUN, IGNORE, CANCEL
    }

    /**
     * @param values values by parameter name (empty unless {@link Action#RUN})
     */
    record Answer(@NotNull Action action, @NotNull Map<String, String> values) {
    }

    private final QueryParameterForm form;
    private final JLabel errorLabel = new JLabel(" ");
    private Action action = Action.CANCEL;
    @Nullable
    private Map<String, String> result;

    /**
     * @param runText   text of the button that runs with the values
     * @param statement the statement the values are for, shown above the fields (script mode), or null
     * @param footer    a line below the fields, or null
     * @param ignorable whether there is an Ignore button (script mode)
     */
    private QueryParameterDialog(
        @NotNull Window owner,
        @NotNull String title,
        @NotNull String runText,
        @NotNull List<QueryParameterForm.Field> fields,
        @NotNull Map<String, String> initialValues,
        @Nullable DBPDataSourceContainer container,
        @Nullable SqlEditorPanel.DefaultObjectNames defaults,
        @Nullable String statement,
        @Nullable String footer,
        boolean ignorable
    ) {
        super(owner, title, ModalityType.APPLICATION_MODAL);
        setDefaultCloseOperation(DISPOSE_ON_CLOSE);

        QueryParameterForm.LookupTarget lookupTarget = new QueryParameterForm.LookupTarget(container,
            container != null ? null : ToolsMessages.library_not_connected, defaults);
        form = new QueryParameterForm(fields, initialValues, () -> lookupTarget, false, this::showMessage);
        errorLabel.putClientProperty(FlatClientProperties.STYLE, "foreground: $Chromite.status.error"); //$NON-NLS-1$

        JButton runButton = new JButton(runText);
        runButton.addActionListener(e -> accept());
        JButton cancelButton = new JButton(ToolsMessages.button_cancel);
        cancelButton.addActionListener(e -> dispose());
        JPanel buttons = new JPanel(new FlowLayout(FlowLayout.RIGHT, 6, 0));
        buttons.add(runButton);
        if (ignorable) {
            JButton ignoreButton = new JButton(EditorMessages.editor_param_ignore);
            ignoreButton.setToolTipText(EditorMessages.editor_param_ignore_tip);
            ignoreButton.addActionListener(e -> {
                action = Action.IGNORE;
                dispose();
            });
            buttons.add(ignoreButton);
        }
        buttons.add(cancelButton);
        JPanel south = new JPanel(new BorderLayout(0, 10));
        south.add(errorLabel, BorderLayout.NORTH);
        south.add(buttons, BorderLayout.SOUTH);

        JPanel center = new JPanel(new BorderLayout(0, 6));
        if (fields.size() > MAX_ROWS_WITHOUT_SCROLLING) {
            JScrollPane scrollPane = new JScrollPane(form);
            scrollPane.setBorder(BorderFactory.createEmptyBorder());
            scrollPane.setPreferredSize(new Dimension(form.getPreferredSize().width + 24, 420));
            center.add(scrollPane, BorderLayout.CENTER);
        } else {
            center.add(form, BorderLayout.CENTER);
        }
        if (footer != null) {
            JLabel footerLabel = new JLabel(footer);
            footerLabel.putClientProperty(FlatClientProperties.STYLE, "foreground: $Chromite.secondaryForeground"); //$NON-NLS-1$
            center.add(footerLabel, BorderLayout.SOUTH);
        }

        JPanel content = new JPanel(new BorderLayout(0, 6));
        content.setBorder(BorderFactory.createEmptyBorder(10, 12, 10, 12));
        if (statement != null) {
            SqlEditorPanel.SqlTextArea statementText = new SqlEditorPanel.SqlTextArea();
            statementText.setText(SqlFileContent.toEditorText(statement));
            statementText.setEditable(false);
            statementText.setCaretPosition(0);
            JScrollPane statementScroll = new JScrollPane(statementText);
            statementText.applyTheme();
            statementScroll.setPreferredSize(new Dimension(480, 110));
            JPanel north = new JPanel(new BorderLayout());
            north.setBorder(BorderFactory.createEmptyBorder(0, 0, 6, 0));
            north.add(statementScroll, BorderLayout.CENTER);
            content.add(north, BorderLayout.NORTH);
        }
        content.add(center, BorderLayout.CENTER);
        content.add(south, BorderLayout.SOUTH);
        setContentPane(content);
        getRootPane().setDefaultButton(runButton);
        getRootPane().registerKeyboardAction(e -> dispose(),
            KeyStroke.getKeyStroke(KeyEvent.VK_ESCAPE, 0), JComponent.WHEN_IN_FOCUSED_WINDOW);
        pack();
        setSize(Math.max(getWidth(), 460), getHeight());
        setLocationRelativeTo(owner);
        // The first value, not the statement above it (script mode)
        SwingUtilities.invokeLater(form::focusFirstField);
    }

    /**
     * Asks for the values of the parameters of a query before it runs (Query Library, a bound run reopened from the
     * query history).
     *
     * @param kinds     parameter name -> true if bound, false if inserted as SQL text ({@link QueryParameterBinder#detect})
     * @param container connection for lookup queries, or null
     * @param defaults  the database/schema of the run, for lookup queries too, or null
     * @return values by parameter name, or null if canceled
     */
    @Nullable
    static Map<String, String> open(
        @NotNull Component parent,
        @NotNull String queryName,
        @NotNull List<QueryLibraryParameter> parameters,
        @NotNull Map<String, Boolean> kinds,
        @NotNull Map<String, String> initialValues,
        @Nullable DBPDataSourceContainer container,
        @Nullable SqlEditorPanel.DefaultObjectNames defaults
    ) {
        Window owner = SwingUtilities.getWindowAncestor(parent);
        QueryParameterDialog dialog = new QueryParameterDialog(owner != null ? owner : JOptionPane.getRootFrame(),
            NLS.bind(ToolsMessages.param_dialog_title, queryName), ToolsMessages.library_action_run,
            QueryParameterForm.createFields(parameters, kinds), initialValues, container, defaults, null, null, false);
        dialog.setVisible(true);
        return dialog.result;
    }

    /**
     * Asks for the values of the parameters of one statement while a query window's script runs (the engine found
     * parameters without a value): the statement is shown, the values go into its text as SQL, and Ignore runs the rest
     * of the script without parameters.
     *
     * @param parent        the query window, or null
     * @param fields        the statement's parameters
     * @param initialValues values by parameter name
     */
    @NotNull
    static Answer openForScript(
        @Nullable Component parent,
        @NotNull String statement,
        @NotNull List<QueryParameterForm.Field> fields,
        @NotNull Map<String, String> initialValues
    ) {
        Window owner = parent == null ? null : SwingUtilities.getWindowAncestor(parent);
        QueryParameterDialog dialog = new QueryParameterDialog(owner != null ? owner : JOptionPane.getRootFrame(),
            EditorMessages.editor_param_title, EditorMessages.editor_common_execute, fields, initialValues, null, null,
            statement, EditorMessages.editor_param_hint, true);
        dialog.setVisible(true);
        return new Answer(dialog.action, dialog.result != null ? dialog.result : Map.of());
    }

    private void showMessage() {
        String message = form.getMessage();
        errorLabel.setText(message != null ? message : " ");
        // A server's error may be longer than the line
        errorLabel.setToolTipText(message);
    }

    private void accept() {
        boolean valid = form.check();
        showMessage();
        if (valid) {
            result = form.getValues();
            action = Action.RUN;
            dispose();
        }
    }
}
