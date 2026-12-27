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
import com.seizia.chromite.Log;
import com.seizia.chromite.model.DBPDataSourceContainer;
import com.seizia.chromite.model.exec.DBCExecutionContext;
import com.seizia.chromite.model.exec.DBCResultSet;
import com.seizia.chromite.model.exec.DBCSession;
import com.seizia.chromite.model.runtime.DBRProgressMonitor;
import com.seizia.chromite.model.runtime.ProxyProgressMonitor;
import com.seizia.chromite.model.sql.SQLQuery;
import com.seizia.chromite.model.sql.exec.SQLAffectedRowsPreview;
import com.seizia.chromite.model.sql.exec.SQLAffectedRowsQuery;
import com.seizia.chromite.model.sql.exec.SQLUndoRefusedException;
import com.seizia.chromite.model.sql.exec.SQLUndoScript;
import com.seizia.chromite.runtime.DBWorkbench;
import com.seizia.chromite.ui.swing.internal.EditorMessages;
import org.eclipse.osgi.util.NLS;
import org.fife.ui.rtextarea.RTextScrollPane;
import org.jkiss.code.NotNull;
import org.jkiss.code.Nullable;
import org.jkiss.dbeaver.DBException;
import org.jkiss.utils.ByteNumberFormat;
import org.jkiss.utils.CommonUtils;

import javax.swing.*;
import java.awt.*;
import java.awt.event.KeyEvent;
import java.io.IOException;
import java.lang.reflect.InvocationTargetException;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Objects;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.Consumer;
import java.util.function.Function;

/**
 * 실행하기 전에 실행할 SQL을 읽기 전용으로 보여 주고 Execute/Cancel을 묻는 대화상자.
 *
 * 설계: 쿼리 창의 위험한 문 확인({@link SqlExecutionSafety})과 {@code @ai} 명령이 만든 SQL의 실행 확인({@link SwingSqlService})이 함께 쓴다.
 * 두 경우 모두 사용자가 무엇을 승인하는지 볼 수 있어야 하므로 문구만 보이는 {@link JOptionPane} 대신 SQL 편집기와 같은 읽기 전용 글 상자를 둔다.
 * {@link ScriptPreviewDialog}는 고정된 머리말과 "쿼리 창으로 열기" 단추가 있는 스크립트 미리 보기라 질문 문구와 경고 아이콘을 넣을 수 없어 따로 만들었다.
 * 데이터를 잃을 수 있는 질문이므로 기본 단추와 Esc는 Cancel이다(SWT {@code ConfirmationDialog}, {@code UIServiceSQLImpl}의 기본 응답 No와 같다).
 * 호출 스레드는 대개 실행 준비 Job이나 실행 엔진 Job이라 {@link #confirm}은 EDT에서 대화상자를 띄우고 기다린다.
 * 기다리다 끊기거나 대화상자가 실패하면 실행하지 않는다(안전 쪽 실패).
 *
 * 변경 이력:
 * - 2026-11-07 최초 작성 (docs/chromite/swing-sql-exec-safety.md)
 * - 2026-12-02 확인할 SQL의 줄바꿈을 {@code \n}으로 바꿔 넣음({@link SqlFileContent#toEditorText}, 앱 변경 #223): CRLF가 문서에
 *   CR로 남아 End가 CR 뒤에 섰다 (docs/chromite/swing-sql-editor-plus.md "대화상자와 패널의 줄바꿈")
 * - 2026-12-25 {@link #confirmWithRows}: UPDATE·DELETE가 바꿀 행의 수와 처음 몇 행을 SQL 아래에 보임. 세는 동안에도 답할 수 있도록 대화상자를
 *   먼저 열고 부른 Job 스레드에서 세며, 답하면 세기를 취소하고 세션이 빈 뒤에 답을 돌려줌
 *   (docs/chromite/swing-sql-exec-safety.md "바뀔 행 미리 보기")
 * - 2026-12-26 {@link #confirmWithRows}에 되돌리기 스크립트의 확인란과 모두 실행 단추를 더함. 저장하는 동안 대화상자를 열어 두고, 저장하지 못하면
 *   문장을 보내지 않고 이유를 보인 뒤 다시 묻는다. 저장도 부른 Job 스레드에서 한다 (docs/chromite/undo-script.md)
 * - 2026-12-26 단추 위에 연결 이름을 입력하는 줄({@link ConnectionNameRow}): 이름이 맞아야 실행 단추가 켜지고, 처음 포커스는 입력 칸
 *   (작업 721, docs/chromite/production-protection.md)
 * - 2026-12-26 {@link #confirmWithRows}: 서버가 뺀 큰 값은 크기로 보이고, 행을 보이지 못하면 표 자리에 이유 한 줄을 둠
 * - 2026-12-27 파서가 읽지 못하는 DELETE({@code DELETE FROM a FROM …})도 "지워질 행"으로 보임. 조인한 문장도 행을 센다 (docs/chromite/undo-script.md)
 * - 2026-12-27 확인란 아래의 이유를 한 줄로 자르지 않고 줄을 바꿔 다 보임({@link WrappingNote}): 영어 문구가 기본 폭에서 잘렸다
 * - 2026-12-27 그 줄의 600자 자르기가 두 반쪽 문자를 가르지 않음({@code GeneralUtils.characterEnd}, 작업 774)
 * - 2026-12-27 되돌리기 스크립트의 확인란과 이유 줄을 {@link UndoScriptRow}로 옮김: 결과 표의 저장 확인도 씀 (작업 766)
 * - 2026-12-27 행을 세고 스크립트를 저장하며 답을 기다리는 부분({@link #askWithRows})과 {@link AffectedRowsPanel}을 Agent의 확인
 *   ({@link AiConfirmationDialog})도 씀. 세션은 읽을 때마다 받는다 (작업 767, docs/chromite/undo-script.md "Chromite Agent")
 * - 2026-12-27 높이가 모자라면 행 표가 먼저 줄고 SQL은 다섯 줄까지 남으며({@link QuestionBody}) 화면보다 커지지 않음
 *   (작업 808, docs/chromite/swing-sql-exec-safety.md "확인 대화상자의 크기")
 * - 2026-12-27 {@link AffectedRowsPanel}이 센 수와 다른 예상 행 수를 경고색으로 함께 보임: Agent의 질문만 예상 수를 준다
 *   (작업 807, docs/chromite/ai-agent.md "데이터 변경")
 * - 2026-12-27 외래 키로 함께 지워지거나 바뀔 행과, 스크립트가 되돌리지 못할 테이블을 보임. 저장하면서 그런 테이블을 새로 알게 되면 문장을 보내지
 *   않고 이름을 보인 뒤 다시 묻는다 (작업 768, docs/chromite/undo-script.md "함께 지워지는 행")
 */
final class SqlConfirmDialog extends JDialog implements AffectedRowsDialog {

    private static final Log log = Log.getLog(SqlConfirmDialog.class);

    private static final int ANSWER_POLL_MS = 200;
    private static final int DIALOG_WIDTH = 760;

    enum Choice {
        CANCEL,
        EXECUTE,
        /** Execute this one and ask no more in this run. */
        EXECUTE_ALL
    }

    /**
     * @param undoScript what was saved before the statement, null when the user did not ask for it
     * @param notSent    {@link Choice#CANCEL} although the user chose to execute: a cancel of the reading can still reach the
     *                   session. The user was told
     */
    record Answer(@NotNull Choice choice, @Nullable UndoScripts.File undoScript, boolean notSent) {
        static final Answer CANCEL = new Answer(Choice.CANCEL, null, false);
        static final Answer EXECUTE = new Answer(Choice.EXECUTE, null, false);
    }

    private final Consumer<Choice> listener;
    @Nullable
    private final AffectedRowsPanel rowsPanel;
    private final JButton executeButton;
    private final JButton executeAllButton;
    private final JButton cancelButton;
    @Nullable
    private final ConnectionNameRow nameRow;

    /**
     * @param typeNameOf the connection whose name the user types to execute, or null
     * @param listener takes the user's choices in the EDT. When the panel saves an undo script first the dialog stays open and
     *                 another choice may follow; closing it any other way is {@link Choice#CANCEL}
     */
    private SqlConfirmDialog(
        @Nullable Window owner,
        @NotNull String title,
        @NotNull String message,
        @NotNull String sql,
        boolean warning,
        @Nullable AffectedRowsPanel rowsPanel,
        boolean executeAll,
        @Nullable DBPDataSourceContainer typeNameOf,
        @NotNull Consumer<Choice> listener
    ) {
        super(owner, title, ModalityType.APPLICATION_MODAL);
        this.listener = listener;
        this.rowsPanel = rowsPanel;
        setIconImages(ChromiteIcons.getWindowIcons());
        setDefaultCloseOperation(DISPOSE_ON_CLOSE);

        SqlEditorPanel.SqlTextArea textArea = new SqlEditorPanel.SqlTextArea();
        // The text may come with CRLF line breaks (an included file); the document holds "\n" only
        textArea.setText(SqlFileContent.toEditorText(sql));
        textArea.setCaretPosition(0);
        textArea.setEditable(false);
        textArea.discardAllEdits();
        RTextScrollPane scrollPane = new RTextScrollPane(textArea, true);
        textArea.applyTheme();
        QuestionBody.setSqlSize(scrollPane, DIALOG_WIDTH);

        JPanel header = new JPanel(new BorderLayout(12, 0));
        header.setBorder(BorderFactory.createEmptyBorder(0, 0, 10, 0));
        Icon icon = UIManager.getIcon(warning ? "OptionPane.warningIcon" : "OptionPane.questionIcon"); //$NON-NLS-1$ //$NON-NLS-2$
        if (icon != null) {
            header.add(new JLabel(icon), BorderLayout.WEST);
        }
        header.add(SwingPlatformUI.createMessageComponent(message), BorderLayout.CENTER);

        executeButton = new JButton(EditorMessages.editor_common_execute);
        executeButton.addActionListener(e -> execute(Choice.EXECUTE));
        executeAllButton = new JButton(EditorMessages.editor_sql_confirm_execute_all);
        executeAllButton.setToolTipText(EditorMessages.editor_sql_confirm_execute_all_tip);
        executeAllButton.addActionListener(e -> execute(Choice.EXECUTE_ALL));
        cancelButton = new JButton(EditorMessages.editor_common_cancel);
        cancelButton.addActionListener(e -> cancel());
        JPanel buttons = new JPanel(new FlowLayout(FlowLayout.RIGHT, 6, 0));
        buttons.setBorder(BorderFactory.createEmptyBorder(10, 0, 0, 0));
        buttons.add(executeButton);
        if (executeAll) {
            buttons.add(executeAllButton);
        }
        buttons.add(cancelButton);
        nameRow = typeNameOf == null ? null : new ConnectionNameRow(List.of(typeNameOf), executeButton, executeAllButton);
        if (nameRow != null) {
            nameRow.setBorder(BorderFactory.createEmptyBorder(10, 0, 0, 0));
        }

        JPanel content = new JPanel(new BorderLayout());
        content.setBorder(BorderFactory.createEmptyBorder(12, 12, 12, 12));
        QuestionBody body = new QuestionBody(0);
        body.add(header);
        body.add(scrollPane);
        if (rowsPanel == null) {
            body.setPriorities(scrollPane, List.of(scrollPane));
        } else {
            body.add(rowsPanel);
            body.setPriorities(scrollPane, List.of(rowsPanel, scrollPane));
        }
        content.add(body.createScrollPane(), BorderLayout.CENTER);
        if (nameRow == null) {
            content.add(buttons, BorderLayout.SOUTH);
        } else {
            JPanel bottom = new JPanel(new BorderLayout());
            bottom.add(nameRow, BorderLayout.CENTER);
            bottom.add(buttons, BorderLayout.SOUTH);
            content.add(bottom, BorderLayout.SOUTH);
        }
        setContentPane(content);
        getRootPane().setDefaultButton(cancelButton);
        getRootPane().registerKeyboardAction(e -> cancel(),
            KeyStroke.getKeyStroke(KeyEvent.VK_ESCAPE, 0), JComponent.WHEN_IN_FOCUSED_WINDOW);
        // Room for the rows under the SQL
        QuestionBody.setBounds(this, new Dimension(DIALOG_WIDTH, rowsPanel == null ? 480 : 640));
        SwingUtilities.invokeLater(nameRow == null ? cancelButton::requestFocusInWindow : nameRow::requestFocusInField);
    }

    private void execute(@NotNull Choice choice) {
        if (rowsPanel != null && rowsPanel.isUndoSelected()) {
            setExecuteEnabled(false);
            rowsPanel.showSaving();
            cancelButton.requestFocusInWindow();
            listener.accept(choice);
        } else {
            listener.accept(choice);
            dispose();
        }
    }

    private void cancel() {
        listener.accept(Choice.CANCEL);
        dispose();
    }

    private void setExecuteEnabled(boolean enabled) {
        if (nameRow != null) {
            nameRow.setWriteEnabled(enabled);
            return;
        }
        executeButton.setEnabled(enabled);
        executeAllButton.setEnabled(enabled);
    }

    @NotNull
    @Override
    public AffectedRowsPanel getRowsPanel() {
        return Objects.requireNonNull(rowsPanel);
    }

    @Override
    public void open() {
        setVisible(true);
    }

    @Override
    public void showNotSaved(@NotNull String reason) {
        if (rowsPanel != null) {
            rowsPanel.showNotSaved(reason);
        }
        setExecuteEnabled(true);
    }

    /**
     * Shows the SQL and waits for the answer. Can be called from any thread.
     *
     * @param parent  a component of the window to stay on top of, or {@code null} for the focused window
     * @param warning warning icon (the statements may lose data) instead of the question icon
     * @return {@code true} only if the user chose Execute
     */
    static boolean confirm(
        @Nullable Component parent,
        @NotNull String title,
        @NotNull String message,
        @NotNull String sql,
        boolean warning
    ) {
        return confirm(parent, title, message, sql, warning, false, null) == Choice.EXECUTE;
    }

    /**
     * @param executeAll offer to execute the rest of the run without asking
     * @param typeNameOf the connection whose name the user types to execute, or null
     */
    @NotNull
    static Choice confirm(
        @Nullable Component parent,
        @NotNull String title,
        @NotNull String message,
        @NotNull String sql,
        boolean warning,
        boolean executeAll,
        @Nullable DBPDataSourceContainer typeNameOf
    ) {
        AtomicReference<Choice> result = new AtomicReference<>(Choice.CANCEL);
        Runnable show = () -> new SqlConfirmDialog(getOwnerWindow(parent), title, message, sql, warning, null, executeAll,
            typeNameOf, result::set).setVisible(true);
        if (SwingUtilities.isEventDispatchThread()) {
            show.run();
            return result.get();
        }
        try {
            SwingUtilities.invokeAndWait(show);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            log.debug("Interrupted while waiting for the execution confirmation");
            return Choice.CANCEL;
        } catch (InvocationTargetException e) {
            log.error("Execution confirmation failed", e.getTargetException());
            return Choice.CANCEL;
        }
        return result.get();
    }

    /**
     * Shows the SQL with the rows that its UPDATE or DELETE will hit and waits for the answer. The dialog opens at once;
     * the rows are counted meanwhile in the calling thread, and an answer stops the count. Returns only when the session is
     * free again. Never call in the EDT.
     *
     * @param context the session that will run the query
     * @param monitor the calling job's monitor: canceling it closes the dialog
     * @param query      the statement as it will be sent
     * @param executeAll offer to execute the rest of the run without asking
     * @param offerUndo  offer to save an undo script ({@link SQLUndoScript}). The user's choice to execute is then returned
     *                   only when the script is written
     * @param typeNameOf the connection whose name the user types to execute, or null
     * @return {@link Choice#CANCEL} also when a cancel of the reading can still reach the session
     */
    @NotNull
    static Answer confirmWithRows(
        @Nullable Component parent,
        @NotNull String title,
        @NotNull String message,
        @NotNull String sql,
        @NotNull DBCExecutionContext context,
        @NotNull DBRProgressMonitor monitor,
        @NotNull SQLQuery query,
        boolean executeAll,
        boolean offerUndo,
        @Nullable DBPDataSourceContainer typeNameOf
    ) {
        boolean isDelete = SQLAffectedRowsQuery.isDelete(context.getDataSource(), query);
        return askWithRows(title, monitor, readingMonitor -> new SQLAffectedRowsPreview(context, query), offerUndo,
            listener -> new SqlConfirmDialog(getOwnerWindow(parent), title, message, sql, true,
                new AffectedRowsPanel(isDelete, null, ResultSetDisplayOptions.read(context), offerUndo), executeAll, typeNameOf, listener));
    }

    /**
     * Opens a dialog and reads the rows of its statement meanwhile in the calling thread, as {@link #confirmWithRows} says.
     *
     * @param source the session that will run the statement: it stays taken only when the answer has an undo script
     * @param create makes the dialog in the EDT; the listener takes its choices
     */
    @NotNull
    static Answer askWithRows(
        @NotNull String title,
        @NotNull DBRProgressMonitor monitor,
        @NotNull SQLAffectedRowsPreview.Source source,
        boolean offerUndo,
        @NotNull Function<Consumer<Choice>, AffectedRowsDialog> create
    ) {
        Answer answer = Answer.CANCEL;
        try {
            answer = readAndAsk(title, monitor, source, offerUndo && UndoScripts.isSaving(), create);
        } finally {
            if (answer.undoScript() == null) {
                source.release();
            }
        }
        return answer;
    }

    @NotNull
    private static Answer readAndAsk(
        @NotNull String title,
        @NotNull DBRProgressMonitor monitor,
        @NotNull SQLAffectedRowsPreview.Source source,
        boolean checkUndo,
        @NotNull Function<Consumer<Choice>, AffectedRowsDialog> create
    ) {
        Question question = new Question();
        // Set and read in the EDT
        AffectedRowsDialog[] shown = new AffectedRowsDialog[1];
        SwingUtilities.invokeLater(() -> {
            try {
                shown[0] = create.apply(choice -> question.choose(choice, shown[0].getRowsPanel().isSaving(),
                    shown[0].getRowsPanel().getUnsavedTables()));
                shown[0].open();
            } catch (Throwable e) {
                log.error("Execution confirmation failed", e);
            } finally {
                // Closed by its title bar or by a failure; a choice made before stays the first one
                question.choose(Choice.CANCEL, false, List.of());
            }
        });
        // Canceled also by an answer: taking the session may have to wait
        DBRProgressMonitor openMonitor = new ProxyProgressMonitor(monitor) {
            @Override
            public boolean isCanceled() {
                return super.isCanceled() || question.isStopped();
            }
        };
        SQLAffectedRowsPreview.Result result = read(source, openMonitor, question, preview -> preview.run(monitor, new SQLAffectedRowsPreview.Receiver() {
            @Override
            public void rowsCounted(long count) {
                update(shown, rowsPanel -> rowsPanel.showCount(count));
            }

            @Override
            public void readRows(@NotNull DBCSession session, @NotNull DBCResultSet resultSet, @NotNull List<Integer> sizedColumns)
                throws DBException {
                ResultSetCursorView.Snapshot rows = showSizes(
                    ResultSetCursorView.readRows(session, resultSet, "", SQLAffectedRowsPreview.MAX_ROWS), sizedColumns); //$NON-NLS-1$
                update(shown, rowsPanel -> rowsPanel.showRows(rows));
            }

            @Override
            public void rowsNotShown(@NotNull String reason) {
                update(shown, rowsPanel -> rowsPanel.showNoRows(reason));
            }

            @Override
            public void childRowsFound(@NotNull SQLUndoScript.ChildRows childRows) {
                update(shown, rowsPanel -> rowsPanel.showChildRows(childRows));
            }

            @Override
            public void undoChecked(@Nullable String refusal) {
                update(shown, rowsPanel -> rowsPanel.showUndoRefusal(refusal));
            }
        }, checkUndo), error -> new SQLAffectedRowsPreview.Result(getOpenFailure(openMonitor), error));
        // Not kept while the user thinks
        source.release();
        if (result.status() == SQLAffectedRowsPreview.Status.SESSION_NOT_FREE) {
            // Only after an answer or a canceled monitor. A late cancel could stop the statement halfway
            return reportNotSent(title, question, shown);
        }
        update(shown, rowsPanel -> rowsPanel.showResult(result));
        try {
            while (true) {
                Question.Reply reply = question.poll();
                if (monitor.isCanceled()) {
                    close(shown);
                    return Answer.CANCEL;
                }
                if (reply == null) {
                    continue;
                }
                if (reply.choice() == Choice.CANCEL || !reply.save()) {
                    return new Answer(reply.choice(), null, false);
                }
                UndoScripts.File undoScript = new UndoScripts.File();
                SQLAffectedRowsPreview.SaveResult saved = read(source, openMonitor, question,
                    saving -> saving.save(monitor, undoScript, reply.knownUnsaved()),
                    error -> new SQLAffectedRowsPreview.SaveResult(getOpenFailure(openMonitor), error));
                Throwable error = saved.error();
                if (saved.status() == SQLAffectedRowsPreview.Status.DONE) {
                    try {
                        undoScript.keep(saved.rows(), saved.failureMayChange());
                        undoScript.setChildRows(saved.cascadedRows(), saved.unsavedTables());
                        if (question.finish() && !monitor.isCanceled()) {
                            close(shown);
                            return new Answer(reply.choice(), undoScript, false);
                        }
                    } catch (IOException e) {
                        error = e;
                    }
                }
                undoScript.delete();
                source.release();
                if (saved.status() == SQLAffectedRowsPreview.Status.SESSION_NOT_FREE) {
                    return reportNotSent(title, question, shown);
                }
                if (question.isCanceled() || monitor.isCanceled()) {
                    close(shown);
                    return Answer.CANCEL;
                }
                boolean unsavedTables = saved.status() == SQLAffectedRowsPreview.Status.TABLES_NOT_SAVED;
                String reason = unsavedTables ? describeUnsavedTables(saved.unsavedTables()) : describeNotSaved(saved.status(), error);
                SwingUtilities.invokeLater(() -> {
                    if (shown[0] != null) {
                        shown[0].showNotSaved(reason);
                        if (unsavedTables) {
                            shown[0].getRowsPanel().offerWithoutTables(saved.unsavedTables());
                        }
                    }
                });
            }
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            close(shown);
            return Answer.CANCEL;
        }
    }

    // Takes the session and reads in it; the user's answer reaches the reading
    @NotNull
    private static <T> T read(
        @NotNull SQLAffectedRowsPreview.Source source,
        @NotNull DBRProgressMonitor openMonitor,
        @NotNull Question question,
        @NotNull Function<SQLAffectedRowsPreview, T> reading,
        @NotNull Function<DBException, T> failed
    ) {
        SQLAffectedRowsPreview preview;
        try {
            preview = source.open(openMonitor);
        } catch (DBException e) {
            return failed.apply(e);
        }
        question.setReading(preview);
        return reading.apply(preview);
    }

    @NotNull
    private static SQLAffectedRowsPreview.Status getOpenFailure(@NotNull DBRProgressMonitor openMonitor) {
        return openMonitor.isCanceled() ? SQLAffectedRowsPreview.Status.CANCELED : SQLAffectedRowsPreview.Status.FAILED;
    }

    // The sizes come in columns after those of the table: they are shown in place of the values that were left out
    @NotNull
    private static ResultSetCursorView.Snapshot showSizes(@NotNull ResultSetCursorView.Snapshot rows, @NotNull List<Integer> sizedColumns) {
        int count = rows.columns().length - sizedColumns.size();
        ByteNumberFormat format = new ByteNumberFormat(ByteNumberFormat.BinaryPrefix.ISO);
        for (String[] row : rows.rows()) {
            for (int i = 0; i < sizedColumns.size(); i++) {
                if (row[count + i] != null) {
                    long size = CommonUtils.toLong(row[count + i].replaceAll("\\D", "")); //$NON-NLS-1$ //$NON-NLS-2$
                    row[sizedColumns.get(i)] = size == 0 ? EditorMessages.editor_sql_affected_value_not_read
                        : NLS.bind(EditorMessages.editor_sql_affected_value_large, format.format(size));
                }
            }
        }
        return new ResultSetCursorView.Snapshot(rows.display(), Arrays.copyOf(rows.columns(), count),
            rows.rows().stream().map(row -> Arrays.copyOf(row, count)).toList(), rows.truncated(), rows.error(), rows.statement());
    }

    // The message only for a user who chose to execute
    @NotNull
    private static Answer reportNotSent(@NotNull String title, @NotNull Question question, @NotNull AffectedRowsDialog[] shown) {
        boolean execute = question.isExecuteChosen();
        close(shown);
        if (execute) {
            DBWorkbench.getPlatformUI().showError(title, EditorMessages.editor_sql_affected_not_sent);
        }
        return new Answer(Choice.CANCEL, null, execute);
    }

    @NotNull
    private static String describeNotSaved(@NotNull SQLAffectedRowsPreview.Status status, @Nullable Throwable error) {
        if (error instanceof SQLUndoRefusedException) {
            return error.getMessage();
        }
        return error == null ? describeNotCounted(status, null)
            : NLS.bind(EditorMessages.editor_sql_undo_not_saved, ErrorText.describeLine(error));
    }

    @NotNull
    static String describeUnsavedTables(@NotNull List<String> tables) {
        return NLS.bind(EditorMessages.editor_sql_undo_unsaved_tables, String.join(", ", tables)); //$NON-NLS-1$
    }

    /**
     * The rows of other tables that go along with the deleted ones, null when there are none.
     */
    @Nullable
    static String describeChildRows(@NotNull SQLUndoScript.ChildRows childRows) {
        List<String> texts = new ArrayList<>();
        if (!childRows.deleted().isEmpty()) {
            texts.add(NLS.bind(EditorMessages.editor_sql_affected_child_deleted, join(childRows.deleted())));
        }
        if (!childRows.changed().isEmpty()) {
            texts.add(NLS.bind(EditorMessages.editor_sql_affected_child_changed, join(childRows.changed())));
        }
        return texts.isEmpty() ? null : String.join(" · ", texts); //$NON-NLS-1$
    }

    @NotNull
    private static String join(@NotNull List<SQLUndoScript.TableRows> tables) {
        return String.join(", ", tables.stream().map(SQLUndoScript.TableRows::toString).toList()); //$NON-NLS-1$
    }

    @NotNull
    private static String describeNotCounted(@NotNull SQLAffectedRowsPreview.Status status, @Nullable Throwable error) {
        return switch (status) {
            case OPEN_TRANSACTION -> EditorMessages.editor_sql_affected_open_transaction;
            case NEXT_TRANSACTION -> EditorMessages.editor_sql_affected_next_transaction;
            case SHARED_TRANSACTION -> EditorMessages.editor_sql_affected_shared_transaction;
            case SERVER_AUTO_COMMIT_OFF -> EditorMessages.editor_sql_affected_server_auto_commit_off;
            case FAILED -> error == null ? EditorMessages.editor_sql_affected_not_countable
                : NLS.bind(EditorMessages.editor_sql_affected_failed, ErrorText.describeLine(error));
            default -> EditorMessages.editor_sql_affected_not_countable;
        };
    }

    /**
     * What the user chose, between the dialog and the thread that reads the rows.
     */
    private static final class Question {
        /**
         * @param knownUnsaved the tables that the dialog has said the undo script leaves out
         */
        record Reply(@NotNull Choice choice, boolean save, @NotNull List<String> knownUnsaved) {
        }

        private final BlockingQueue<Reply> replies = new LinkedBlockingQueue<>();
        // Guarded by this
        @Nullable
        private SQLAffectedRowsPreview reading;
        private boolean executeChosen;
        private boolean canceled;
        private boolean finished;

        synchronized void setReading(@NotNull SQLAffectedRowsPreview preview) {
            reading = preview;
            if (isStopped()) {
                preview.cancel();
            }
        }

        // An answer waits: what is being read is of no use
        synchronized boolean isStopped() {
            return canceled || !replies.isEmpty();
        }

        // Any choice stops what is being read
        synchronized void choose(@NotNull Choice choice, boolean save, @NotNull List<String> knownUnsaved) {
            if (finished || canceled) {
                return;
            }
            if (choice == Choice.CANCEL) {
                canceled = true;
            } else {
                executeChosen = true;
                finished = !save;
            }
            if (reading != null) {
                reading.cancel();
            }
            replies.add(new Reply(choice, save, knownUnsaved));
        }

        /**
         * The script is saved: a cancel comes too late now.
         *
         * @return false when the user canceled before
         */
        synchronized boolean finish() {
            finished = !canceled;
            return finished;
        }

        synchronized boolean isCanceled() {
            return canceled;
        }

        synchronized boolean isExecuteChosen() {
            return executeChosen && !canceled;
        }

        @Nullable
        Reply poll() throws InterruptedException {
            return replies.poll(ANSWER_POLL_MS, TimeUnit.MILLISECONDS);
        }
    }

    private static void update(@NotNull AffectedRowsDialog[] shown, @NotNull Consumer<AffectedRowsPanel> change) {
        SwingUtilities.invokeLater(() -> {
            if (shown[0] != null) {
                change.accept(shown[0].getRowsPanel());
            }
        });
    }

    private static void close(@NotNull AffectedRowsDialog[] shown) {
        SwingUtilities.invokeLater(() -> {
            if (shown[0] != null) {
                shown[0].dispose();
            }
        });
    }

    /**
     * The number of the rows and the first of them, under the SQL, and the choice of the undo script.
     */
    static final class AffectedRowsPanel extends JPanel {
        // Rows that a dialog has room for when it opens, and that stay when the height is short; the others scroll
        private static final int OPENING_ROWS = 7;
        private static final int KEPT_ROWS = 3;

        private final boolean delete;
        @Nullable
        private final Long expectedRows;
        private final ResultSetDisplayOptions displayOptions;
        private final JLabel spinner = SpinnerIcon.createLabel();
        private final JLabel line = new JLabel(EditorMessages.editor_sql_affected_counting);
        // The rows of other tables that go along with those of a DELETE
        private final JLabel childLine = new JLabel();
        private final UndoScriptRow undoRow = new UndoScriptRow(this::showUnsavedTables);
        private List<String> unsavedTables = List.of();
        private boolean counted;
        private boolean saving;
        // What the line said before the script was being saved
        private String countLine = EditorMessages.editor_sql_affected_not_countable;
        private Color countColor = line.getForeground();

        /**
         * @param expectedRows the number that whoever wrote the statement gave, shown when the count differs; null when none was given
         */
        AffectedRowsPanel(
            boolean delete,
            @Nullable Long expectedRows,
            @NotNull ResultSetDisplayOptions displayOptions,
            boolean offerUndo
        ) {
            super(new BorderLayout(0, 6));
            this.delete = delete;
            this.expectedRows = expectedRows;
            this.displayOptions = displayOptions;
            setBorder(BorderFactory.createEmptyBorder(10, 0, 0, 0));
            // The label takes the width that is left: a long error is cut there and is whole in the tooltip
            JPanel status = new JPanel(new BorderLayout(6, 0));
            status.add(spinner, BorderLayout.WEST);
            status.add(line, BorderLayout.CENTER);
            childLine.setVisible(false);
            status.add(childLine, BorderLayout.SOUTH);
            add(status, BorderLayout.NORTH);
            if (offerUndo) {
                add(undoRow, BorderLayout.SOUTH);
            }
        }

        /**
         * The height that a dialog keeps for the rows, which come after it is open.
         */
        static int getRowsHeight() {
            return (OPENING_ROWS + 1) * UIScale.scale(UIManager.getInt("Table.rowHeight")); //$NON-NLS-1$
        }

        boolean isUndoSelected() {
            return undoRow.isUndoSelected();
        }

        boolean isSaving() {
            return saving;
        }

        void showSaving() {
            saving = true;
            undoRow.setBox(false, true);
            undoRow.showLine(null, false);
            if (counted) {
                countLine = line.getText();
                countColor = line.getForeground();
            }
            line.setForeground(UIManager.getColor("Label.foreground")); //$NON-NLS-1$
            line.setText(EditorMessages.editor_sql_undo_saving);
            line.setToolTipText(null);
            spinner.setVisible(true);
        }

        void showNotSaved(@NotNull String reason) {
            saving = false;
            spinner.setVisible(false);
            line.setText(counted ? countLine : " "); //$NON-NLS-1$
            line.setForeground(countColor);
            undoRow.setBox(true, false);
            undoRow.showLine(NLS.bind(EditorMessages.editor_sql_undo_not_sent, reason), true);
        }

        /**
         * The tables whose rows the undo script does not bring back, as far as the dialog says so.
         */
        @NotNull
        List<String> getUnsavedTables() {
            return unsavedTables;
        }

        void showChildRows(@NotNull SQLUndoScript.ChildRows childRows) {
            if (saving) {
                return;
            }
            String text = describeChildRows(childRows);
            if (text != null) {
                childLine.setText(text);
                childLine.setToolTipText(text);
                childLine.setVisible(true);
            }
            unsavedTables = childRows.unsaved();
            showUnsavedTables();
            validateWindow();
        }

        private void showUnsavedTables() {
            if (!unsavedTables.isEmpty() && undoRow.isUndoSelected()) {
                undoRow.showLine(describeUnsavedTables(unsavedTables), true);
            }
        }

        /**
         * After {@link #showNotSaved}: executing again saves a script without these tables.
         */
        void offerWithoutTables(@NotNull List<String> tables) {
            unsavedTables = tables;
            undoRow.setBox(true, true);
        }

        void showUndoRefusal(@Nullable String refusal) {
            if (refusal != null && !saving) {
                undoRow.setBox(false, false);
                undoRow.showLine(refusal, false);
            }
        }

        private void validateWindow() {
            Window window = SwingUtilities.getWindowAncestor(this);
            if (window != null) {
                window.validate();
            }
        }

        void showCount(long count) {
            if (saving) {
                return;
            }
            counted = true;
            if (expectedRows == null || expectedRows == count) {
                line.setText(NLS.bind(delete ? EditorMessages.editor_sql_affected_delete : EditorMessages.editor_sql_affected_update,
                    formatCount(count)));
            } else {
                line.setText(NLS.bind(
                    delete ? EditorMessages.editor_sql_affected_delete_expected : EditorMessages.editor_sql_affected_update_expected,
                    formatCount(count), formatCount(expectedRows)));
                line.setForeground(UIManager.getColor("Chromite.status.warningForeground")); //$NON-NLS-1$
            }
            // The rows are read next; without rows there is nothing to wait for
            spinner.setVisible(count > 0);
        }

        @NotNull
        private static String formatCount(long count) {
            return String.format("%,d", count); //$NON-NLS-1$
        }

        void showRows(@NotNull ResultSetCursorView.Snapshot rows) {
            JTable table = ResultSetCursorView.createTable(rows, displayOptions);
            table.setFocusable(false);
            JScrollPane scrollPane = new JScrollPane(table);
            int height = table.getTableHeader().getPreferredSize().height + rows.rows().size() * table.getRowHeight()
                + scrollPane.getHorizontalScrollBar().getPreferredSize().height + scrollPane.getInsets().top + scrollPane.getInsets().bottom;
            scrollPane.setPreferredSize(new Dimension(0, height));
            scrollPane.setMinimumSize(new Dimension(0, height - Math.max(0, rows.rows().size() - KEPT_ROWS) * table.getRowHeight()));
            add(scrollPane, BorderLayout.CENTER);
            validateWindow();
        }

        // The count stays; the line stands where the table would
        void showNoRows(@NotNull String reason) {
            JLabel label = new JLabel(reason.strip().replaceAll("\\s+", " ")); //$NON-NLS-1$ //$NON-NLS-2$
            label.setForeground(UIManager.getColor("Label.disabledForeground")); //$NON-NLS-1$
            label.setToolTipText(label.getText());
            add(label, BorderLayout.CENTER);
            validateWindow();
        }

        void showResult(@NotNull SQLAffectedRowsPreview.Result result) {
            if (saving) {
                // Execute stopped the count; the line tells about the script now
                return;
            }
            spinner.setVisible(false);
            if (counted) {
                if (result.status() == SQLAffectedRowsPreview.Status.FAILED && result.error() != null) {
                    showNoRows(NLS.bind(EditorMessages.editor_sql_affected_rows_failed, ErrorText.describeLine(result.error())));
                }
                return;
            }
            String text = describeNotCounted(result.status(), result.error());
            line.setText(text);
            line.setToolTipText(result.error() == null ? null : text);
            // The line above is the reason
            undoRow.setBox(false, false);
        }
    }

    @Nullable
    private static Window getOwnerWindow(@Nullable Component parent) {
        if (parent instanceof Window window) {
            return window;
        }
        if (parent != null) {
            Window window = SwingUtilities.getWindowAncestor(parent);
            if (window != null) {
                return window;
            }
        }
        Window activeWindow = KeyboardFocusManager.getCurrentKeyboardFocusManager().getActiveWindow();
        if (activeWindow != null) {
            return activeWindow;
        }
        for (Frame frame : Frame.getFrames()) {
            if (frame.isVisible()) {
                return frame;
            }
        }
        return null;
    }
}
