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

import com.seizia.chromite.ui.swing.internal.CoreMessages;
import com.seizia.chromite.ui.swing.internal.ObjectExplorerMessages;
import com.seizia.chromite.ui.swing.internal.QueryCommandMessages;
import com.seizia.chromite.ui.swing.internal.QueryDesignerMessages;
import org.eclipse.core.runtime.IStatus;
import org.eclipse.core.runtime.Status;
import org.eclipse.osgi.util.NLS;
import org.jkiss.code.NotNull;
import org.jkiss.code.Nullable;
import org.jkiss.dbeaver.DBException;
import com.seizia.chromite.Log;
import com.seizia.chromite.model.DBPDataSource;
import com.seizia.chromite.model.DBPDataSourceContainer;
import com.seizia.chromite.model.runtime.AbstractJob;
import com.seizia.chromite.model.runtime.DBRProgressMonitor;
import com.seizia.chromite.model.sql.SQLScriptElement;
import com.seizia.chromite.model.sql.exec.SQLSelectText;
import com.seizia.chromite.runtime.DBWorkbench;

import javax.swing.JOptionPane;
import javax.swing.SwingUtilities;
import javax.swing.text.BadLocationException;
import javax.swing.text.Position;
import java.awt.Cursor;
import java.util.function.Consumer;

/**
 * The statement of a query window that a query designer was opened from, and its place there.
 *
 * 설계:
 * <ul>
 *     <li>창은 디자이너가 열려 있는 동안에도 고치고 실행하고 닫을 수 있다. 잠그지 않고, 적용할 때마다 읽은 때와 같은지 본다({@link #getRefusal}). 글이
 *     바뀌었으면 합치지 않는다: 어느 쪽이 맞는지 알 수 없다.</li>
 *     <li>고른 글이나 문장의 앞뒤에 덧붙인 것(WITH, UNION)도 문장을 바꾼다. 그래서 자리의 글과 함께 그 자리가 든 문장 전체도 비교한다.</li>
 *     <li>스키마 없이 쓴 이름은 창의 기본 데이터베이스와 스키마에서 찾았다. 그것이 바뀌면 같은 글이 다른 테이블이므로 적용하지 않고, 새 쿼리 창은 읽은
 *     때의 자리로 연다.</li>
 * </ul>
 *
 * 변경 이력:
 * - 2026-12-29 최초 작성 (docs/chromite/query-designer.md "쿼리 창의 문장")
 */
final class QueryDesignerStatement {

    private static final Log log = Log.getLog(QueryDesignerStatement.class);

    private final SqlEditorPanel editor;
    private final DBPDataSourceContainer dataSource;
    /**
     * The default database/schema the names of the statement were looked up in, null when unknown.
     */
    @Nullable
    private SqlEditorPanel.DefaultObjectNames names;
    private final ObjectExplorerPanel.QueryWindows queryWindows;
    private final Consumer<SqlEditorPanel> showWindow;
    /**
     * After the first character of the text. A position at the beginning or the end of the text would not stay there when
     * something is typed exactly at it (at the beginning only when that is the beginning of the window).
     */
    private Position place;
    /**
     * What was opened: the SELECT and, around it, comments and the delimiter.
     */
    private String text;
    private int selectStart;
    private int selectEnd;
    /**
     * The whole statement the text is in, without the spaces around it, and where the text begins in it.
     */
    @Nullable
    private String surrounding;
    private int offset;

    private QueryDesignerStatement(@NotNull SqlEditorPanel editor, @NotNull DBPDataSourceContainer dataSource,
                                   @NotNull ObjectExplorerPanel.QueryWindows queryWindows, @NotNull Consumer<SqlEditorPanel> showWindow,
                                   int start, int end) {
        this.editor = editor;
        this.dataSource = dataSource;
        this.queryWindows = queryWindows;
        this.showWindow = showWindow;
        remember(start, end);
    }

    /**
     * Opens a query designer with the SELECT at the caret or the selected one, or tells what in it can't be shown. The text
     * and the window's session stay as they are.
     */
    static void open(@NotNull SqlEditorPanel editor, @NotNull ObjectExplorerPanel.QueryWindows queryWindows,
                     @NotNull Consumer<SqlEditorPanel> showWindow) {
        DBPDataSourceContainer container = editor.getDataSourceContainer();
        DBPDataSource dataSource = container != null && container.isConnected() ? container.getDataSource() : null;
        if (dataSource == null) {
            JOptionPane.showMessageDialog(editor, container == null ? CoreMessages.common_select_connection_first
                : NLS.bind(ObjectExplorerMessages.oe_details_not_connected, container.getName()),
                QueryDesignerMessages.qd_title, JOptionPane.INFORMATION_MESSAGE);
            return;
        }
        String text = editor.getTextArea().getText();
        SQLScriptElement element = SqlQueryCommands.getActiveStatement(container, editor.getTextArea());
        int from = element != null ? Math.max(0, element.getOffset()) : 0;
        String sql = element != null ? text.substring(from, Math.min(text.length(), from + element.getLength())) : ""; //$NON-NLS-1$
        if (sql.isBlank()) {
            JOptionPane.showMessageDialog(editor, QueryCommandMessages.query_no_statement, QueryDesignerMessages.qd_title,
                JOptionPane.INFORMATION_MESSAGE);
            return;
        }
        if (editor.isSessionBusy() || editor.isExplaining()) {
            // The names are looked up from the session's database and schema, and a read of them would wait for the run
            JOptionPane.showMessageDialog(editor, NLS.bind(QueryDesignerMessages.qd_apply_running, editor.getFileName()),
                QueryDesignerMessages.qd_title, JOptionPane.INFORMATION_MESSAGE);
            return;
        }
        // The place now: the text may change while the job reads
        QueryDesignerStatement statement = new QueryDesignerStatement(editor, container, queryWindows, showWindow,
            from, from + sql.length());
        editor.setCursor(Cursor.getPredefinedCursor(Cursor.WAIT_CURSOR));
        new AbstractJob("Read tables of the query designer") { //$NON-NLS-1$
            @NotNull
            @Override
            protected IStatus run(@NotNull DBRProgressMonitor monitor) {
                try {
                    // Here and not before the job: a long list of columns or values takes the parser a while
                    SQLSelectText select = SQLSelectText.read(dataSource, sql);
                    SqlEditorPanel.SessionPlace place = editor.readSessionPlace(monitor, dataSource);
                    QueryDesignerModel model = QueryDesignerModel.open(monitor, place.context(), select);
                    finish(() -> {
                        statement.selectStart = select.getStart();
                        statement.selectEnd = select.getEnd();
                        statement.names = place.names();
                        queryWindows.designStatement(statement, model);
                    });
                } catch (SQLSelectText.RefusedException e) {
                    finish(() -> showRefusal(editor, e));
                } catch (Throwable e) {
                    log.error("Error reading the tables of the query designer", e);
                    finish(() -> DBWorkbench.getPlatformUI().showError(QueryDesignerMessages.qd_title,
                        e instanceof DBException ? e.getMessage() : QueryDesignerMessages.qd_load_failed, e));
                }
                return Status.OK_STATUS;
            }

            private void finish(@NotNull Runnable command) {
                SwingUtilities.invokeLater(() -> {
                    editor.setCursor(null);
                    command.run();
                });
            }
        }.schedule();
    }

    private static void showRefusal(@NotNull SqlEditorPanel editor, @NotNull SQLSelectText.RefusedException refusal) {
        JOptionPane.showMessageDialog(editor, NLS.bind(QueryDesignerMessages.qd_refused, refusal.getMessage()),
            QueryDesignerMessages.qd_title, JOptionPane.INFORMATION_MESSAGE);
    }

    /**
     * Why the statement can't be replaced now, or null.
     */
    @Nullable
    String getRefusal() {
        String window = editor.getFileName();
        if (SwingUtilities.getWindowAncestor(editor) == null) {
            return NLS.bind(QueryDesignerMessages.qd_apply_closed, window);
        }
        DBPDataSourceContainer container = editor.getDataSourceContainer();
        if (container != dataSource) {
            return NLS.bind(QueryDesignerMessages.qd_apply_other_connection, window, container != null ? container.getName() : "-"); //$NON-NLS-1$
        }
        if (!container.isConnected()) {
            return NLS.bind(ObjectExplorerMessages.oe_details_not_connected, container.getName());
        }
        SqlEditorPanel.DefaultObjectNames current = editor.getDefaultObjectNames();
        // Null: not read since the window or the connection was opened
        if (current != null && !current.equals(names)) {
            return NLS.bind(QueryDesignerMessages.qd_apply_other_database, window);
        }
        if (editor.isExecuting()) {
            return NLS.bind(QueryDesignerMessages.qd_apply_running, window);
        }
        if (!editor.getTextArea().isEditable()) {
            return NLS.bind(QueryDesignerMessages.qd_apply_read_only, window);
        }
        return isChanged() ? NLS.bind(QueryDesignerMessages.qd_apply_changed, window) : null;
    }

    private boolean isChanged() {
        String current = editor.getTextArea().getText();
        int from = place.getOffset() - 1;
        if (!current.startsWith(text, from)) {
            return true;
        }
        SQLScriptElement element = SqlQueryCommands.getStatement(dataSource, current, from, 0);
        return element == null || from - element.getOffset() != offset || !element.getText().strip().equals(surrounding);
    }

    /**
     * Replaces the statement as one step of undo, and shows it. It is selected only when the window had a selection: with one,
     * Execute runs nothing else, so that a DECLARE or {@code @set} before the statement would be left out. Call when there is
     * no refusal.
     */
    void replace(@NotNull String sql) {
        SqlEditorPanel.SqlTextArea textArea = editor.getTextArea();
        int from = place.getOffset() - 1;
        int end = from + text.length() - (selectEnd - selectStart) + sql.length();
        boolean selected = textArea.getSelectionStart() != textArea.getSelectionEnd();
        textArea.beginAtomicEdit();
        try {
            textArea.replaceRange(sql, from + selectStart, from + selectEnd);
        } finally {
            textArea.endAtomicEdit();
        }
        selectEnd = selectStart + sql.length();
        remember(from, end);
        showWindow.accept(editor);
        textArea.select(from + selectStart, from + (selected ? selectEnd : selectStart));
    }

    /**
     * Opens the text in a new query window, where its names mean the same.
     */
    void openCopy(@NotNull String sql) {
        queryWindows.openScriptIn(dataSource, names, sql);
    }

    private void remember(int from, int to) {
        SqlEditorPanel.SqlTextArea textArea = editor.getTextArea();
        try {
            place = textArea.getDocument().createPosition(from + 1);
        } catch (BadLocationException e) {
            throw new IllegalStateException(e);
        }
        String current = textArea.getText();
        text = current.substring(from, to);
        SQLScriptElement element = SqlQueryCommands.getStatement(dataSource, current, from, 0);
        surrounding = element != null ? element.getText().strip() : null;
        offset = element != null ? from - element.getOffset() : 0;
    }
}
