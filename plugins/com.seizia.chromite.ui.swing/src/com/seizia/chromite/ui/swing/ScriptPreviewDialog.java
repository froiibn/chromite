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

import com.seizia.chromite.model.DBPDataSourceContainer;
import com.seizia.chromite.ui.swing.internal.ToolsMessages;
import org.eclipse.osgi.util.NLS;
import org.fife.ui.rtextarea.RTextScrollPane;
import org.jkiss.code.NotNull;
import org.jkiss.code.Nullable;
import com.seizia.chromite.runtime.DBWorkbench;
import org.jkiss.utils.CommonUtils;

import javax.swing.*;
import java.awt.*;
import java.awt.event.KeyEvent;
import java.util.List;
import java.util.function.Consumer;
import java.util.function.Function;
import java.util.function.Supplier;

/**
 * 테이블 디자이너의 변경 스크립트 미리 보기(SSMS "Generate Change Script"에 해당).
 *
 * 설계: SWT 객체 편집기의 저장 전 미리 보기({@code EntityEditor.showChanges}의 {@code ChangesPreviewer})와 같은 역할이다.
 * 스크립트는 디자이너가 명령 묶음에서 만들어 넘기고, 이 대화상자는 SQL 편집기와 같은 읽기 전용 글 상자로 보여 준 뒤
 * 사용자의 선택(실행, 쿼리 창으로 열기, 닫기)만 돌려준다. 저장 흐름과 Object Explorer의 개체 변경({@link #confirmChange})에서만 Execute 단추를 보여 준다.
 * 실행 단추가 있는 미리 보기는 모두 DDL·DML·작업 변경을 실행하므로, 어떤 호출이든 Cancel(실행 단추가 없으면 Close)을 기본 단추로 하고
 * 처음 포커스도 그 단추에 둔다. 습관처럼 누른 Enter로 스크립트가 실행되지 않게 하려는 것이다.
 * 결과 표 저장 확인({@link #confirmSave})은 SWT {@code SavePreviewDialog}에 해당한다. 바뀐 내용은 표에 남아 있으므로
 * 쿼리 창으로 열기는 두지 않는다.
 *
 * 변경 이력:
 * - 2026-11-06 테이블 디자이너: 최초 작성 (docs/chromite/swing-table-designer.md)
 * - 2026-11-06 화면 문구를 ToolsMessages로 옮김(OS 언어를 따름)
 * - 2026-11-07 결과 표 저장 확인({@link #confirmSave}): 머리글과 실행 단추 이름을 호출자가 정함 (docs/chromite/swing-frontend.md "저장 전 스크립트 미리 보기")
 * - 2026-11-07 Object Explorer 개체 변경 확인({@link #confirmChange}): 삭제·이름 바꾸기 스크립트, 쿼리 창으로 열기는 두고 Cancel이 기본 단추.
 *   "저장 확인" 한 플래그를 쿼리 창 단추와 기본 단추 두 플래그로 나눔, 줄바꿈이 있는 머리글은 여러 줄로 보임
 *   (docs/chromite/swing-explorer-object-actions.md)
 * - 2026-11-08 {@link #confirmChange}를 Object Explorer 유지 관리 명령과 보안 편집기도 씀(Cancel이 기본 단추) (docs/chromite/swing-security.md)
 * - 2026-11-08 {@link #show}의 실행 미리 보기(테이블 디자이너 저장, SQL Server 에이전트, 작업 스케줄러)도 Cancel이 기본 단추.
 *   기본 단추 플래그는 늘 참이 되어 지우고, Cancel에 처음 포커스를 둠 (docs/chromite/swing-frontend.md "실행 확인의 기본 단추")
 * - 2026-11-08 결과 행에서 SQL 만들기({@link #showGenerated}): 머리글을 호출자가 정하고 실행 단추 없이 복사·쿼리 창으로 열기·닫기만
 *   (docs/chromite/swing-result-generate-sql.md)
 * - 2026-11-16 주인으로 창을 넘기면 그 창이 대화상자의 주인이다(전에는 그 창의 주인 창). Object Explorer의 개체 변경이 탐색기 패널 대신
 *   메인 창을 넘겨 미리 보기가 창 가운데에 뜸(앱 변경 #132, docs/chromite/swing-create-objects.md "대화상자 크기와 위치")
 * - 2026-12-02 스크립트(SQLUtils.generateScript는 플랫폼 줄바꿈)의 줄바꿈을 {@code \n}으로 바꿔 넣음({@link SqlFileContent#toEditorText}, 앱 변경 #223): CRLF가 문서에
 *   CR로 남아 End가 CR 뒤에 섰다 (docs/chromite/swing-sql-editor-plus.md "대화상자와 패널의 줄바꿈")
 * - 2026-12-15 {@link #confirmChange}에 머리글과 스크립트 사이의 옵션(바뀌면 보이는 스크립트를 바꿈, 복사도 그 스크립트). 유지 관리 명령의
 *   TRUNCATE·구체화된 뷰 새로 고침 옵션이 씀(앱 변경 383, docs/chromite/swing-explorer-object-actions.md "유지 관리 명령")
 * - 2026-12-19 결과 표 저장 확인({@link #confirmSave})에도 같은 옵션 자리: "자식 행도 삭제" (P41, docs/chromite/swing-grid-editing.md
 *   "자식 행과 함께 지우기")
 * - 2026-12-26 실행하는 미리 보기는 스크립트가 실행될 연결을 받음({@link #show}의 실행 여부 플래그를 대신함): 쓰기 전에 연결 이름을 입력하게
 *   하는 연결 유형이면 단추 위에 그 줄({@link ConnectionNameRow})을 두고 처음 포커스를 줌 (작업 721, docs/chromite/production-protection.md)
 * - 2026-12-26 실행할 연결이 연결 유형의 쓰기 허용 시간 밖이면 열지 않고 거절하고, 열려 있는 동안 시간이 끝났으면 실행 단추가 거절하고 창은 그대로 둠
 *   ({@link SwingPlatformUI#checkWriteHours}) (작업 722,
 *   docs/chromite/production-protection.md "쓰기 허용 시간")
 * - 2026-12-27 결과 표 저장 확인의 스크립트와 단추 사이에 되돌리기 스크립트의 확인란({@link UndoScriptRow})을 둘 자리 (작업 766,
 *   docs/chromite/undo-script.md "결과 표의 저장")
 * - 2026-12-27 {@link #showCanceled}: 일부만 적용하고 취소된 스크립트의 알림 (작업 836, docs/chromite/swing-security.md "실행 중 취소")
 * - 2026-12-27 {@link #withoutApplied}: 이미 적용한 문장을 뺀 스크립트. 보안 창과 작업 창이 같은 규칙을 씀 (작업 847,
 *   docs/chromite/swing-security.md "일부만 적용된 뒤")
 * - 2026-12-27 {@link #showCanceled}: 취소된 문장이 적용되었는지 모를 때의 글
 *   (작업 894, docs/chromite/transactions.md "드라이버가 만든 취소")
 * - 2026-12-28 {@link #showCanceled}: 스크립트 아래에 덧붙이는 글 (작업 1127,
 *   docs/chromite/swing-table-designer.md "열·키·인덱스의 새 이름도 저장까지 디자이너에만")
 * - 2026-12-29 앱의 HTML 글을 {@link UiHtml#own}으로 표시: 표시하지 않은 글은 {@code <html>}로 시작해도 글자 그대로 보임 (작업 1157, docs/chromite/outside-text.md)
 */
final class ScriptPreviewDialog extends JDialog {

    enum Result {
        EXECUTE,
        OPEN_IN_EDITOR,
        CLOSE
    }

    private Result result = Result.CLOSE;
    private final SqlEditorPanel.SqlTextArea textArea = new SqlEditorPanel.SqlTextArea();
    /**
     * The script shown (Copy copies it); options above it may replace it.
     */
    @NotNull
    private String script;

    private ScriptPreviewDialog(@NotNull Component owner, @NotNull String title, @NotNull String script, @Nullable DBPDataSourceContainer container) {
        this(owner, title, script, container != null
            ? ToolsMessages.script_preview_execute_question
            : ToolsMessages.script_preview_header, container != null ? ToolsMessages.script_preview_execute : null, true, null, null, container);
    }

    /**
     * Cancel (Close without an execute button) is always the default button and has the initial focus, so that Enter
     * pressed by habit does not run the script.
     *
     * @param owner        the component the dialog is centred on; a window owns the dialog itself (else the
     *                     component's window does)
     * @param header       text above the script; a header with line breaks keeps them
     * @param executeLabel label of the button that runs the script, or null to only show the script
     * @param allowOpen    show "Open in Query Window" (not for a save confirmation: the changes stay in the grid)
     * @param options      makes the options shown between the header and the script, given what replaces the script
     *                     when they change; null for none
     * @param footer       shown between the script and the buttons; null for none
     * @param container    the connection the execute button runs the script on; null without the button
     */
    private ScriptPreviewDialog(
        @NotNull Component owner,
        @NotNull String title,
        @NotNull String script,
        @NotNull String header,
        @Nullable String executeLabel,
        boolean allowOpen,
        @Nullable Function<Consumer<String>, JComponent> options,
        @Nullable JComponent footer,
        @Nullable DBPDataSourceContainer container
    ) {
        super(owner instanceof Window window ? window : SwingUtilities.getWindowAncestor(owner), title, ModalityType.APPLICATION_MODAL);
        setIconImages(ChromiteIcons.getWindowIcons());

        this.script = script;
        showScript(script);
        textArea.setEditable(false);
        RTextScrollPane scrollPane = new RTextScrollPane(textArea, true);
        textArea.applyTheme();

        // Headers of several lines: the save confirmation (connection, row counts), Object Explorer changes (DDL commit note)
        JLabel headerLabel = new JLabel(header.indexOf('\n') >= 0
            ? UiHtml.own("<html>" + CommonUtils.escapeHtml(header) + "</html>") //$NON-NLS-1$ //$NON-NLS-2$
            : header);
        headerLabel.setBorder(BorderFactory.createEmptyBorder(0, 0, 8, 0));

        JButton executeButton = new JButton(CommonUtils.notEmpty(executeLabel));
        executeButton.addActionListener(e -> {
            // The hours may have ended while the dialog was open
            if (container == null || SwingPlatformUI.checkWriteHours(List.of(container), this, title)) {
                close(Result.EXECUTE);
            }
        });
        JButton openButton = new JButton(ToolsMessages.script_preview_open);
        openButton.setToolTipText(ToolsMessages.script_preview_open_tip);
        openButton.addActionListener(e -> close(Result.OPEN_IN_EDITOR));
        JButton copyButton = new JButton(ToolsMessages.script_preview_copy);
        copyButton.addActionListener(e -> DBWorkbench.getPlatformUI().copyTextToClipboard(this.script, false));
        JButton cancelButton = new JButton(executeLabel != null ? ToolsMessages.button_cancel : ToolsMessages.button_close);
        cancelButton.addActionListener(e -> close(Result.CLOSE));

        JPanel buttons = new JPanel(new FlowLayout(FlowLayout.RIGHT, 6, 0));
        buttons.setBorder(BorderFactory.createEmptyBorder(10, 0, 0, 0));
        buttons.add(copyButton);
        if (allowOpen) {
            buttons.add(openButton);
        }
        if (executeLabel != null) {
            buttons.add(executeButton);
        }
        buttons.add(cancelButton);

        JPanel content = new JPanel(new BorderLayout());
        content.setBorder(BorderFactory.createEmptyBorder(12, 12, 12, 12));
        if (options == null) {
            content.add(headerLabel, BorderLayout.NORTH);
        } else {
            // The options right above the script they change
            JComponent optionsComponent = options.apply(this::showScript);
            optionsComponent.setBorder(BorderFactory.createEmptyBorder(0, 0, 8, 0));
            JPanel top = new JPanel(new BorderLayout());
            top.add(headerLabel, BorderLayout.NORTH);
            top.add(optionsComponent, BorderLayout.SOUTH);
            content.add(top, BorderLayout.NORTH);
        }
        content.add(scrollPane, BorderLayout.CENTER);
        ConnectionNameRow nameRow = ConnectionNameRow.isRequired(container) ? new ConnectionNameRow(List.of(container), executeButton) : null;
        JPanel bottom = new JPanel(new BorderLayout());
        if (footer != null) {
            footer.setBorder(BorderFactory.createEmptyBorder(10, 0, 0, 0));
            bottom.add(footer, BorderLayout.NORTH);
        }
        if (nameRow != null) {
            nameRow.setBorder(BorderFactory.createEmptyBorder(10, 0, 0, 0));
            bottom.add(nameRow, BorderLayout.CENTER);
        }
        bottom.add(buttons, BorderLayout.SOUTH);
        content.add(bottom, BorderLayout.SOUTH);
        setContentPane(content);
        getRootPane().setDefaultButton(cancelButton);
        getRootPane().registerKeyboardAction(e -> close(Result.CLOSE),
            KeyStroke.getKeyStroke(KeyEvent.VK_ESCAPE, 0), JComponent.WHEN_IN_FOCUSED_WINDOW);
        setSize(760, 480);
        setLocationRelativeTo(owner);
        SwingUtilities.invokeLater(nameRow == null ? cancelButton::requestFocusInWindow : nameRow::requestFocusInField);
    }

    /**
     * Shows the script in place of the one shown.
     */
    private void showScript(@NotNull String script) {
        this.script = script;
        // Scripts of SQLUtils.generateScript have the platform line separator (CRLF on Windows); the document holds "\n" only
        textArea.setText(SqlFileContent.toEditorText(script));
        textArea.setCaretPosition(0);
        textArea.discardAllEdits();
    }

    private void close(@NotNull Result result) {
        this.result = result;
        dispose();
    }

    /**
     * Shows the dialog, or the refusal in its place when the connection it would run on takes no writes now.
     */
    @NotNull
    private static Result open(
        @NotNull Component owner,
        @NotNull String title,
        @Nullable DBPDataSourceContainer container,
        @NotNull Supplier<ScriptPreviewDialog> factory
    ) {
        if (container != null && !SwingPlatformUI.checkWriteHours(List.of(container), owner, title)) {
            return Result.CLOSE;
        }
        ScriptPreviewDialog dialog = factory.get();
        dialog.setVisible(true);
        return dialog.result;
    }

    /**
     * Shows the script and waits for the user's choice. Cancel (or Close) is the default button.
     *
     * @param container the connection the Execute button (Save) runs the script on, or null to only show the script
     *                  (Generate Script)
     */
    @NotNull
    static Result show(
        @NotNull Component owner,
        @NotNull String title,
        @NotNull String script,
        @Nullable DBPDataSourceContainer container
    ) {
        return open(owner, title, container, () -> new ScriptPreviewDialog(owner, title, script, container));
    }

    /**
     * Shows the script of a save that runs right after it and asks whether to save.
     *
     * @param container the connection the save writes to
     * @param header    what is saved where, above the script
     * @param saveLabel label of the button that saves
     * @return true if the user chose to save
     */
    static boolean confirmSave(
        @NotNull Component owner,
        @NotNull DBPDataSourceContainer container,
        @NotNull String title,
        @NotNull String header,
        @NotNull String script,
        @NotNull String saveLabel
    ) {
        return confirmSave(owner, container, title, header, script, saveLabel, null, null);
    }

    /**
     * {@link #confirmSave(Component, DBPDataSourceContainer, String, String, String, String)} with options of the save between the header and
     * the script (Delete child rows). The options replace the shown script when they change; the caller's save runs
     * with the options of the script shown.
     *
     * @param options makes the options' component, given what shows a new script (called on the event dispatch thread);
     *                null for none
     * @param footer  shown between the script and the buttons (the undo script of the save); null for none
     */
    static boolean confirmSave(
        @NotNull Component owner,
        @NotNull DBPDataSourceContainer container,
        @NotNull String title,
        @NotNull String header,
        @NotNull String script,
        @NotNull String saveLabel,
        @Nullable Function<Consumer<String>, JComponent> options,
        @Nullable JComponent footer
    ) {
        return open(owner, title, container,
            () -> new ScriptPreviewDialog(owner, title, script, header, saveLabel, false, options, footer, container)) == Result.EXECUTE;
    }

    /**
     * Shows statements made for the user (Generate SQL from result rows) with Copy, Open in Query Window and Close only:
     * nothing here runs them. Close is the default button.
     *
     * @param header    what the statements were made from, above them
     * @param allowOpen show "Open in Query Window" (the owner can open one)
     * @return {@link Result#OPEN_IN_EDITOR} or {@link Result#CLOSE}
     */
    @NotNull
    static Result showGenerated(
        @NotNull Component owner,
        @NotNull String title,
        @NotNull String header,
        @NotNull String script,
        boolean allowOpen
    ) {
        ScriptPreviewDialog dialog = new ScriptPreviewDialog(owner, title, script, header, null, allowOpen, null, null, null);
        dialog.setVisible(true);
        return dialog.result;
    }

    /**
     * Shows the script of a change to database objects (Object Explorer Delete, Rename and maintenance commands, the
     * security editors) and waits for the user's choice: execute it, open it in a query window, or close. Cancel is the
     * default button.
     *
     * @param container the connection the script runs on
     * @param header    what runs where, above the script (may have several lines)
     */
    @NotNull
    static Result confirmChange(
        @NotNull Component owner,
        @NotNull DBPDataSourceContainer container,
        @NotNull String title,
        @NotNull String header,
        @NotNull String script
    ) {
        return open(owner, title, container,
            () -> new ScriptPreviewDialog(owner, title, script, header, ToolsMessages.script_preview_execute, true, null, null, container));
    }

    /**
     * {@link #confirmChange(Component, DBPDataSourceContainer, String, String, String)} with options of the change between the header and the
     * script. The options replace the shown script when they change, so that what is shown is what runs; the caller keeps
     * the script of the last change and runs or opens that one.
     *
     * @param options makes the options' component, given what shows a new script (called on the event dispatch thread)
     */
    @NotNull
    static Result confirmChange(
        @NotNull Component owner,
        @NotNull DBPDataSourceContainer container,
        @NotNull String title,
        @NotNull String header,
        @NotNull String script,
        @NotNull Function<Consumer<String>, JComponent> options
    ) {
        return open(owner, title, container,
            () -> new ScriptPreviewDialog(owner, title, script, header, ToolsMessages.script_preview_execute, true, options, null, container));
    }

    /**
     * Tells that the user canceled a script after a part of it was applied, or may have been, and which part.
     *
     * @param appliedScript blank only when {@code unknown}
     * @param unknown       it is not known whether the first statement of {@code notAppliedScript} was applied
     */
    static void showCanceled(
        @NotNull Component owner,
        @NotNull String title,
        @NotNull String appliedScript,
        @NotNull String notAppliedScript,
        boolean unknown
    ) {
        showCanceled(owner, title, appliedScript, notAppliedScript, unknown, "");
    }

    /**
     * @param note shown below the scripts, or empty
     */
    static void showCanceled(
        @NotNull Component owner,
        @NotNull String title,
        @NotNull String appliedScript,
        @NotNull String notAppliedScript,
        boolean unknown,
        @NotNull String note
    ) {
        String message = appliedScript.isBlank()
            ? NLS.bind(ToolsMessages.script_canceled_lost, notAppliedScript.strip())
            : NLS.bind(unknown ? ToolsMessages.script_canceled_partial_lost : ToolsMessages.script_canceled_partial,
                appliedScript.strip(), notAppliedScript.strip());
        JOptionPane.showMessageDialog(owner, SwingPlatformUI.createMessageComponent(message + note), title, JOptionPane.WARNING_MESSAGE);
    }

    /**
     * The statements still to send from a window that stayed open after a part of its script was applied. The script is
     * always the way from the state the window read to the edited one: when it begins with the statements that stayed, the
     * rest of it leads on from there. When it does not (the user changed something that is already applied), no statement of
     * it would undo that, so the window has to be opened again.
     *
     * @return null (after telling the user) if the window has to be opened again
     */
    @Nullable
    static <T> List<T> withoutApplied(@NotNull Component owner, @NotNull String title, @NotNull List<T> script, @NotNull List<T> applied) {
        if (script.size() < applied.size() || !script.subList(0, applied.size()).equals(applied)) {
            JOptionPane.showMessageDialog(owner, ToolsMessages.script_already_applied, title, JOptionPane.WARNING_MESSAGE);
            return null;
        }
        return script.subList(applied.size(), script.size());
    }
}
