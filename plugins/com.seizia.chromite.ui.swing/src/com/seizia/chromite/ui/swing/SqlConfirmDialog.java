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

import com.seizia.chromite.Log;
import com.seizia.chromite.model.exec.DBCExecutionContext;
import com.seizia.chromite.model.exec.DBCResultSet;
import com.seizia.chromite.model.exec.DBCSession;
import com.seizia.chromite.model.runtime.DBRProgressMonitor;
import com.seizia.chromite.model.sql.SQLQuery;
import com.seizia.chromite.model.sql.SQLQueryType;
import com.seizia.chromite.model.sql.exec.SQLAffectedRowsPreview;
import com.seizia.chromite.runtime.DBWorkbench;
import com.seizia.chromite.ui.swing.internal.EditorMessages;
import org.eclipse.osgi.util.NLS;
import org.fife.ui.rtextarea.RTextScrollPane;
import org.jkiss.code.NotNull;
import org.jkiss.code.Nullable;
import org.jkiss.dbeaver.DBException;

import javax.swing.*;
import java.awt.*;
import java.awt.event.KeyEvent;
import java.lang.reflect.InvocationTargetException;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.Consumer;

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
 */
final class SqlConfirmDialog extends JDialog {

    private static final Log log = Log.getLog(SqlConfirmDialog.class);

    private static final int ANSWER_POLL_MS = 200;

    private boolean confirmed;

    private SqlConfirmDialog(
        @Nullable Window owner,
        @NotNull String title,
        @NotNull String message,
        @NotNull String sql,
        boolean warning,
        @Nullable AffectedRowsPanel rowsPanel
    ) {
        super(owner, title, ModalityType.APPLICATION_MODAL);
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

        JPanel header = new JPanel(new BorderLayout(12, 0));
        header.setBorder(BorderFactory.createEmptyBorder(0, 0, 10, 0));
        Icon icon = UIManager.getIcon(warning ? "OptionPane.warningIcon" : "OptionPane.questionIcon"); //$NON-NLS-1$ //$NON-NLS-2$
        if (icon != null) {
            header.add(new JLabel(icon), BorderLayout.WEST);
        }
        header.add(SwingPlatformUI.createMessageComponent(message), BorderLayout.CENTER);

        JButton executeButton = new JButton(EditorMessages.editor_common_execute);
        executeButton.addActionListener(e -> close(true));
        JButton cancelButton = new JButton(EditorMessages.editor_common_cancel);
        cancelButton.addActionListener(e -> close(false));
        JPanel buttons = new JPanel(new FlowLayout(FlowLayout.RIGHT, 6, 0));
        buttons.setBorder(BorderFactory.createEmptyBorder(10, 0, 0, 0));
        buttons.add(executeButton);
        buttons.add(cancelButton);

        JPanel content = new JPanel(new BorderLayout());
        content.setBorder(BorderFactory.createEmptyBorder(12, 12, 12, 12));
        content.add(header, BorderLayout.NORTH);
        content.add(scrollPane, BorderLayout.CENTER);
        if (rowsPanel == null) {
            content.add(buttons, BorderLayout.SOUTH);
        } else {
            JPanel bottom = new JPanel(new BorderLayout());
            bottom.add(rowsPanel, BorderLayout.CENTER);
            bottom.add(buttons, BorderLayout.SOUTH);
            content.add(bottom, BorderLayout.SOUTH);
        }
        setContentPane(content);
        getRootPane().setDefaultButton(cancelButton);
        getRootPane().registerKeyboardAction(e -> close(false),
            KeyStroke.getKeyStroke(KeyEvent.VK_ESCAPE, 0), JComponent.WHEN_IN_FOCUSED_WINDOW);
        // Room for the rows under the SQL
        setSize(760, rowsPanel == null ? 480 : 600);
        setLocationRelativeTo(owner);
        SwingUtilities.invokeLater(cancelButton::requestFocusInWindow);
    }

    private void close(boolean confirmed) {
        this.confirmed = confirmed;
        dispose();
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
        AtomicBoolean result = new AtomicBoolean();
        Runnable show = () -> {
            SqlConfirmDialog dialog = new SqlConfirmDialog(getOwnerWindow(parent), title, message, sql, warning, null);
            dialog.setVisible(true);
            result.set(dialog.confirmed);
        };
        if (SwingUtilities.isEventDispatchThread()) {
            show.run();
            return result.get();
        }
        try {
            SwingUtilities.invokeAndWait(show);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            log.debug("Interrupted while waiting for the execution confirmation");
            return false;
        } catch (InvocationTargetException e) {
            log.error("Execution confirmation failed", e.getTargetException());
            return false;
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
     * @param query   the statement as it will be sent
     * @return {@code true} only if the user chose Execute and no cancel of the count can still reach the session
     */
    static boolean confirmWithRows(
        @Nullable Component parent,
        @NotNull String title,
        @NotNull String message,
        @NotNull String sql,
        @NotNull DBCExecutionContext context,
        @NotNull DBRProgressMonitor monitor,
        @NotNull SQLQuery query
    ) {
        SQLAffectedRowsPreview preview = new SQLAffectedRowsPreview(context, query);
        CompletableFuture<Boolean> answer = new CompletableFuture<>();
        // Set and read in the EDT
        AffectedRowsPanel[] panel = new AffectedRowsPanel[1];
        SqlConfirmDialog[] shown = new SqlConfirmDialog[1];
        SwingUtilities.invokeLater(() -> {
            boolean execute = false;
            try {
                panel[0] = new AffectedRowsPanel(query.getType() == SQLQueryType.DELETE, ResultSetDisplayOptions.read(context));
                shown[0] = new SqlConfirmDialog(getOwnerWindow(parent), title, message, sql, true, panel[0]);
                shown[0].setVisible(true);
                execute = shown[0].confirmed;
            } catch (Throwable e) {
                log.error("Execution confirmation failed", e);
            } finally {
                preview.cancel();
                answer.complete(execute);
            }
        });
        SQLAffectedRowsPreview.Result result = preview.run(monitor, new SQLAffectedRowsPreview.Receiver() {
            @Override
            public void rowsCounted(long count) {
                update(panel, rowsPanel -> rowsPanel.showCount(count));
            }

            @Override
            public void readRows(@NotNull DBCSession session, @NotNull DBCResultSet resultSet) throws DBException {
                ResultSetCursorView.Snapshot rows = ResultSetCursorView.readRows(session, resultSet, "", SQLAffectedRowsPreview.MAX_ROWS); //$NON-NLS-1$
                update(panel, rowsPanel -> rowsPanel.showRows(rows));
            }
        });
        if (result.status() == SQLAffectedRowsPreview.Status.SESSION_NOT_FREE) {
            // Only after an answer or a canceled monitor. A late cancel could stop the statement halfway
            if (answer.getNow(false)) {
                DBWorkbench.getPlatformUI().showError(title, EditorMessages.editor_sql_affected_not_sent);
            }
            return false;
        }
        update(panel, rowsPanel -> rowsPanel.showResult(result));
        while (true) {
            try {
                return answer.get(ANSWER_POLL_MS, TimeUnit.MILLISECONDS) && !monitor.isCanceled();
            } catch (TimeoutException e) {
                if (monitor.isCanceled()) {
                    closeUnanswered(shown);
                    return false;
                }
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                closeUnanswered(shown);
                return false;
            } catch (ExecutionException e) {
                log.error("Execution confirmation failed", e.getCause());
                return false;
            }
        }
    }

    private static void update(@NotNull AffectedRowsPanel[] panel, @NotNull Consumer<AffectedRowsPanel> change) {
        SwingUtilities.invokeLater(() -> {
            if (panel[0] != null) {
                change.accept(panel[0]);
            }
        });
    }

    private static void closeUnanswered(@NotNull SqlConfirmDialog[] shown) {
        SwingUtilities.invokeLater(() -> {
            if (shown[0] != null) {
                shown[0].close(false);
            }
        });
    }

    /**
     * The number of the rows and the first of them, under the SQL.
     */
    private static final class AffectedRowsPanel extends JPanel {
        private final boolean delete;
        private final ResultSetDisplayOptions displayOptions;
        private final JLabel spinner = SpinnerIcon.createLabel();
        private final JLabel line = new JLabel(EditorMessages.editor_sql_affected_counting);
        private boolean counted;

        AffectedRowsPanel(boolean delete, @NotNull ResultSetDisplayOptions displayOptions) {
            super(new BorderLayout(0, 6));
            this.delete = delete;
            this.displayOptions = displayOptions;
            setBorder(BorderFactory.createEmptyBorder(10, 0, 0, 0));
            // The label takes the width that is left: a long error is cut there and is whole in the tooltip
            JPanel status = new JPanel(new BorderLayout(6, 0));
            status.add(spinner, BorderLayout.WEST);
            status.add(line, BorderLayout.CENTER);
            add(status, BorderLayout.NORTH);
        }

        void showCount(long count) {
            counted = true;
            line.setText(NLS.bind(delete ? EditorMessages.editor_sql_affected_delete : EditorMessages.editor_sql_affected_update,
                String.format("%,d", count))); //$NON-NLS-1$
            // The rows are read next; without rows there is nothing to wait for
            spinner.setVisible(count > 0);
        }

        void showRows(@NotNull ResultSetCursorView.Snapshot rows) {
            JTable table = ResultSetCursorView.createTable(rows, displayOptions);
            table.setFocusable(false);
            JScrollPane scrollPane = new JScrollPane(table);
            int height = table.getTableHeader().getPreferredSize().height + rows.rows().size() * table.getRowHeight()
                + scrollPane.getHorizontalScrollBar().getPreferredSize().height + scrollPane.getInsets().top + scrollPane.getInsets().bottom;
            scrollPane.setPreferredSize(new Dimension(0, height));
            add(scrollPane, BorderLayout.CENTER);
            Window window = SwingUtilities.getWindowAncestor(this);
            if (window != null) {
                window.validate();
            }
        }

        void showResult(@NotNull SQLAffectedRowsPreview.Result result) {
            spinner.setVisible(false);
            if (counted) {
                return;
            }
            String text = switch (result.status()) {
                case OPEN_TRANSACTION -> EditorMessages.editor_sql_affected_open_transaction;
                case NEXT_TRANSACTION -> EditorMessages.editor_sql_affected_next_transaction;
                case FAILED -> NLS.bind(EditorMessages.editor_sql_affected_failed, ErrorText.describeLine(result.error()));
                default -> EditorMessages.editor_sql_affected_not_countable;
            };
            line.setText(text);
            line.setToolTipText(result.error() == null ? null : text);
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
