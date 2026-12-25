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
import com.seizia.chromite.Log;
import com.seizia.chromite.ext.postgresql.model.data.PostgreRefCursor;
import com.seizia.chromite.model.DBUtils;
import com.seizia.chromite.model.data.DBDCursor;
import com.seizia.chromite.model.data.DBDDisplayFormat;
import com.seizia.chromite.model.data.DBDValueHandler;
import com.seizia.chromite.model.exec.DBCAttributeMetaData;
import com.seizia.chromite.model.exec.DBCResultSet;
import com.seizia.chromite.model.exec.DBCSavepoint;
import com.seizia.chromite.model.exec.DBCSession;
import com.seizia.chromite.model.exec.DBCTransactionManager;
import com.seizia.chromite.ui.swing.internal.ValueEditMessages;
import org.eclipse.osgi.util.NLS;
import org.jkiss.code.NotNull;
import org.jkiss.code.Nullable;
import org.jkiss.dbeaver.DBException;
import org.jkiss.utils.CommonUtils;

import javax.swing.*;
import javax.swing.table.AbstractTableModel;
import javax.swing.table.DefaultTableCellRenderer;
import java.awt.*;
import java.util.ArrayList;
import java.util.List;

/**
 * 커서 값(결과 집합이 든 칸: Oracle {@code SYS_REFCURSOR}·{@code CURSOR(...)}, PostgreSQL {@code refcursor})의 행을 읽기 전용 표로 보인다
 * (SWT {@code CursorViewDialog}·{@code CursorViewComposite}).
 *
 * 설계:
 * <ul>
 *     <li>커서는 그것을 돌려준 결과 집합·세션에 묶여 있고, 표가 행을 다 읽으면 놓아 준다({@link ResultSetGridReceiver}). 그래서 칸을 연 뒤에
 *     읽지 않고, 표가 그 행을 읽는 순간 같은 세션으로 커서의 행을 읽어 둔다({@link #read}). SWT는 "문장을 열어 둠" 설정으로 커서를 남겨 두었다가
 *     열 때 읽었지만, 그러면 사용자가 볼 수 없는 결과 집합·커서가 열린 채 남는다. 여기서는 읽은 뒤 바로 닫고 놓아 주므로 커서를 보아도 열린 것이
 *     남지 않는다. PostgreSQL에서는 커서를 놓아 줄 때 모델이 {@code CLOSE}를 보낸다.</li>
 *     <li>읽는 행 수는 결과 표가 한 번에 읽는 행 수까지다. 더 있으면 잘렸다고 쓴다. PostgreSQL {@code refcursor}는 그 수보다 한 행 더만 연다
 *     ({@code FETCH FORWARD}): {@code FETCH ALL}은 서버가 커서의 쿼리를 끝까지 실행한 뒤에야 첫 행을 돌려준다.
 *     값은 열의 값 처리기가 만든 표시 문자열로 남기고 값 객체는 놓아 준다(안에 든 커서·LOB도 표시 문자열만).</li>
 *     <li>읽지 못하면(PostgreSQL 자동 커밋: 트랜잭션이 끝나 커서가 이미 닫힘) 모델의 오류 문구를 남겨 대화상자가 보인다. 결과 표 읽기는
 *     계속한다.</li>
 *     <li>PostgreSQL {@code refcursor}는 읽기 앞에 저장점을 만들고, 읽기가 실패하거나 취소되면 그 저장점까지만 롤백한 뒤 저장점을 놓는다.
 *     커서 읽기는 앱이 정한 것이라, 실패한 {@code FETCH}가 사용자의 트랜잭션(저장하지 않은 변경을 쥔)을 중단시키면 안 된다. 커밋이나 전체
 *     롤백은 하지 않는다(docs/chromite/transactions.md, {@code DatabaseTransferProducer}와 같은 모양). 저장점은 읽기마다 둔다. 한 번의 결과 읽기에
 *     하나만 두면 그 뒤에 열린 커서(결과를 나눠 읽을 때 함수가 연 것)까지 롤백이 닫아, 놓아 줄 때의 {@code CLOSE}가 트랜잭션을 다시 중단시킨다.
 *     다른 커서는 저장점을 두지 않는다. Oracle은 실패한 읽기가 트랜잭션을 중단시키지 않고, {@code SAVEPOINT}가 트랜잭션을 시작해 조회만 한 창의
 *     상태 줄에 열린 트랜잭션이 보이며, 커서마다 왕복이 하나 는다.</li>
 *     <li>대화상자는 값 대화상자처럼 모달이고 닫기만 있다. 표의 Ctrl+C는 결과 표처럼 복사한다({@link ResultSetCopyFormats.TableCopyHandler}).
 *     값 패널은 같은 행을 탭으로 나눈 글자로 보인다({@link Snapshot#toText}).</li>
 *     <li>표의 칸은 결과 표의 칸과 같은 한 줄 글자로 보인다({@link ResultSetDisplayOptions#toCellText}, 결과 연결의 공백 문자 표시 설정을 따름).
 *     칸을 그리는 레이블은 줄바꿈을 그리지 않아 "a⏎b"가 "ab"인 값과 같아 보이기 때문이다. 복사되는 글자는 그대로다.</li>
 * </ul>
 *
 * 변경 이력:
 * - 2026-12-15 최초 작성: 커서 값 보기 (앱 변경 414 P11, docs/chromite/swing-value-editors.md "커서 보기")
 * - 2026-12-16 PostgreSQL {@code refcursor} 읽기 앞 저장점: 실패하거나 취소된 읽기가 사용자의 트랜잭션을 중단시켰다 (앱 변경 414 검토)
 * - 2026-12-16 PostgreSQL {@code refcursor}는 보일 행보다 한 행 더만 엶({@code PostgreRefCursor.openResultSet(session, maxRows)}): 큰 커서도 서버가
 *   끝까지 실행하지 않음 (앱 변경 414 검토)
 * - 2026-12-19 표의 칸이 결과 표처럼 한 줄로 보임({@link ResultSetDisplayOptions#toCellText}): 줄바꿈이 빠져 "a⏎b"가 "ab"로 보였다
 *   (결함 486, docs/chromite/swing-value-editors.md "커서 보기")
 * - 2026-12-25 행 읽기({@link #readRows})와 표({@link #createTable})를 메서드로 나눔: 실행 전 바뀔 행 미리 보기({@link SqlConfirmDialog})도 쓴다.
 *   커서 보기의 동작은 같다 (docs/chromite/swing-sql-exec-safety.md "바뀔 행 미리 보기")
 */
final class ResultSetCursorView {

    private static final Log log = Log.getLog(ResultSetCursorView.class);

    /**
     * Rows read from a cursor when the grid reads no limit.
     */
    static final int DEFAULT_MAX_ROWS = 200;

    /**
     * The rows of a cursor, read when the grid read its cell.
     *
     * @param display   the cell's display string
     * @param columns   column labels
     * @param rows      display strings by row; null for NULL
     * @param truncated the cursor had more rows than were read
     * @param error     why the rows could not be read, or null
     */
    record Snapshot(
        @NotNull String display,
        @NotNull String[] columns,
        @NotNull List<String[]> rows,
        boolean truncated,
        @Nullable String error
    ) {
        /**
         * Tab-separated lines: the column labels, then the rows (NULL for NULL); the error when there are no rows.
         */
        @NotNull
        String toText() {
            if (error != null) {
                return error;
            }
            StringBuilder text = new StringBuilder(String.join("\t", columns)); //$NON-NLS-1$
            for (String[] row : rows) {
                text.append('\n');
                for (int i = 0; i < row.length; i++) {
                    if (i > 0) {
                        text.append('\t');
                    }
                    text.append(row[i] == null ? "NULL" : row[i]); //$NON-NLS-1$
                }
            }
            return text.toString();
        }

        @NotNull
        String describeRows() {
            String count = String.format("%,d", rows.size()); //$NON-NLS-1$
            return truncated ? NLS.bind(ValueEditMessages.valueedit_cursor_rows_more, count) : NLS.bind(ValueEditMessages.valueedit_cursor_rows, count);
        }

        @Override
        public String toString() {
            return display;
        }
    }

    private ResultSetCursorView() {
    }

    /**
     * Reads the rows of a cursor through the session that returned it, while its result set is open (the fetch's job
     * thread). The cursor's result set is closed after reading; the caller releases the cursor as before. A failed read of a
     * PostgreSQL refcursor is rolled back to a savepoint taken before it, and nothing else.
     *
     * @param maxRows rows to read at most (0 or less: {@link #DEFAULT_MAX_ROWS})
     */
    @NotNull
    static Snapshot read(@NotNull DBCSession session, @NotNull DBDCursor cursor, @NotNull String display, long maxRows) {
        long limit = maxRows > 0 ? maxRows : DEFAULT_MAX_ROWS;
        // A failed FETCH aborts PostgreSQL's transaction; other databases keep it (and Oracle's SAVEPOINT would begin one)
        DBCSavepoint savepoint = cursor instanceof PostgreRefCursor ? setReadSavepoint(session) : null;
        boolean failed = true;
        // A PostgreSQL refcursor is fetched only as far as the rows shown (FETCH ALL would run its query to the end on the
        // server); one more row tells whether the cursor has more
        try (DBCResultSet resultSet = cursor instanceof PostgreRefCursor refCursor
            ? refCursor.openResultSet(session, limit + 1)
            : cursor.openResultSet(session)) {
            Snapshot snapshot = readRows(session, resultSet, display, limit);
            failed = false;
            return snapshot;
        } catch (Throwable e) {
            log.debug("Can't read the rows of cursor " + display, e);
            return new Snapshot(display, new String[0], List.of(), false, ErrorText.describeLine(e));
        } finally {
            if (savepoint != null) {
                endReadSavepoint(session, savepoint, failed);
            }
        }
    }

    /**
     * Reads the rows of an open result set as the grid's display strings (a LOB as its placeholder) and releases the values.
     *
     * @param limit rows to read at most; one row more is asked for to tell whether there are more
     */
    @NotNull
    static Snapshot readRows(@NotNull DBCSession session, @NotNull DBCResultSet resultSet, @NotNull String display, long limit)
        throws DBException {
        List<String[]> rows = new ArrayList<>();
        List<? extends DBCAttributeMetaData> attributes = resultSet.getMeta().getAttributes();
        int count = attributes.size();
        String[] columns = new String[count];
        DBDValueHandler[] handlers = new DBDValueHandler[count];
        for (int i = 0; i < count; i++) {
            DBCAttributeMetaData attribute = attributes.get(i);
            columns[i] = CommonUtils.isEmpty(attribute.getLabel()) ? attribute.getName() : attribute.getLabel();
            handlers[i] = DBUtils.findValueHandler(session, attribute);
        }
        while (resultSet.nextRow()) {
            if (rows.size() >= limit) {
                return new Snapshot(display, columns, rows, true, null);
            }
            String[] row = new String[count];
            for (int i = 0; i < count; i++) {
                DBCAttributeMetaData attribute = attributes.get(i);
                Object value = null;
                try {
                    value = handlers[i].fetchValueObject(session, resultSet, attribute, attribute.getOrdinalPosition());
                    row[i] = DBUtils.isNullValue(value) ? null : handlers[i].getValueDisplayString(attribute, value, DBDDisplayFormat.UI);
                } finally {
                    DBUtils.releaseValue(value);
                }
            }
            rows.add(row);
        }
        return new Snapshot(display, columns, rows, false, null);
    }

    /**
     * A savepoint before the read in a manual-commit session, or null in auto-commit or when the driver has none. The
     * driver is asked by trying: {@code supportsSavepoints()} of JDBC data sources is always false (upstream).
     */
    @Nullable
    private static DBCSavepoint setReadSavepoint(@NotNull DBCSession session) {
        DBCTransactionManager txnManager = DBUtils.getTransactionManager(session.getExecutionContext());
        try {
            if (txnManager == null || !txnManager.isSupportsTransactions() || txnManager.isAutoCommit()) {
                return null;
            }
            return txnManager.setSavepoint(session.getProgressMonitor(), null);
        } catch (Throwable e) {
            log.debug("Can't set a savepoint before the cursor read: " + e.getMessage());
            return null;
        }
    }

    /**
     * Undoes a failed read back to its savepoint (a failed statement leaves PostgreSQL's transaction aborted until then),
     * then releases the savepoint. Never a commit or a rollback of the whole transaction: it holds the user's work.
     */
    private static void endReadSavepoint(@NotNull DBCSession session, @NotNull DBCSavepoint savepoint, boolean failed) {
        DBCTransactionManager txnManager = DBUtils.getTransactionManager(session.getExecutionContext());
        if (txnManager == null) {
            return;
        }
        if (failed) {
            try {
                txnManager.rollback(session, savepoint);
            } catch (Throwable e) {
                log.warn("Error rolling back the cursor read to its savepoint", e);
            }
        }
        try {
            txnManager.releaseSavepoint(session.getProgressMonitor(), savepoint);
        } catch (Throwable e) {
            // Oracle and SQL Server have no release: their savepoint stays until the transaction ends
            log.debug("Can't release the savepoint of the cursor read: " + e.getMessage());
        }
    }
    /**
     * Shows the rows of a cursor (EDT, modal).
     *
     * @param displayOptions the display settings of the result's connection
     */
    static void show(@NotNull Component parent, @NotNull String columnName, @NotNull Snapshot snapshot, @NotNull ResultSetDisplayOptions displayOptions) {
        JScrollPane scroll = new JScrollPane(createTable(snapshot, displayOptions));
        scroll.setPreferredSize(new Dimension(620, 300));

        JLabel status = new JLabel(snapshot.error() != null ? snapshot.error() : snapshot.describeRows());
        status.setToolTipText(status.getText());
        status.putClientProperty(FlatClientProperties.STYLE, snapshot.error() != null
            ? "foreground: $Chromite.status.error" //$NON-NLS-1$
            : "foreground: $Chromite.secondaryForeground"); //$NON-NLS-1$
        JPanel content = new JPanel(new BorderLayout(0, 6));
        if (snapshot.error() == null) {
            content.add(scroll, BorderLayout.CENTER);
        }
        content.add(status, snapshot.error() == null ? BorderLayout.SOUTH : BorderLayout.CENTER);
        ResultSetValueDialogs.showView(parent, NLS.bind(ValueEditMessages.valueedit_cursor_title, columnName), content, null);
    }

    /**
     * A read-only table of the rows (EDT).
     */
    @NotNull
    static JTable createTable(@NotNull Snapshot snapshot, @NotNull ResultSetDisplayOptions displayOptions) {
        JTable table = new JTable(new AbstractTableModel() {
            @Override
            public int getRowCount() {
                return snapshot.rows().size();
            }

            @Override
            public int getColumnCount() {
                return snapshot.columns().length;
            }

            @Override
            public String getColumnName(int column) {
                return snapshot.columns()[column];
            }

            @Override
            public Object getValueAt(int rowIndex, int columnIndex) {
                String value = snapshot.rows().get(rowIndex)[columnIndex];
                return value == null ? ResultSetGrid.NULL_VALUE : value;
            }
        });
        table.setTransferHandler(new ResultSetCopyFormats.TableCopyHandler());
        table.setFillsViewportHeight(true);
        table.setAutoResizeMode(snapshot.columns().length > 6 ? JTable.AUTO_RESIZE_OFF : JTable.AUTO_RESIZE_SUBSEQUENT_COLUMNS);
        table.setCellSelectionEnabled(true);
        table.getTableHeader().setReorderingAllowed(false);
        table.setDefaultRenderer(Object.class, new DefaultTableCellRenderer() {
            @Override
            public Component getTableCellRendererComponent(JTable t, Object value, boolean isSelected, boolean hasFocus, int row, int column) {
                // One line, as the grid shows a cell: the label would draw "a<LF>b" as "ab"
                super.getTableCellRendererComponent(t, value instanceof String text ? displayOptions.toCellText(text) : value,
                    isSelected, hasFocus, row, column);
                if (!isSelected) {
                    setForeground(value == ResultSetGrid.NULL_VALUE ? UIManager.getColor("Chromite.secondaryForeground") : t.getForeground()); //$NON-NLS-1$
                }
                return this;
            }
        });
        for (int i = 0; i < snapshot.columns().length; i++) {
            table.getColumnModel().getColumn(i).setPreferredWidth(140);
        }
        return table;
    }
}
