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
import com.seizia.chromite.model.DBPDataKind;
import com.seizia.chromite.model.DBPDataSource;
import com.seizia.chromite.model.DBPDataSourceContainer;
import com.seizia.chromite.model.data.DBDAttributeBinding;
import com.seizia.chromite.model.data.DBDAttributeBindingMeta;
import com.seizia.chromite.model.data.DBDAttributeFilter;
import com.seizia.chromite.model.data.DBDContent;
import com.seizia.chromite.model.data.DBDDataFilter;
import com.seizia.chromite.model.data.DBDDataReceiver;
import com.seizia.chromite.model.data.DBDValue;
import com.seizia.chromite.model.exec.DBCExecutionContext;
import com.seizia.chromite.model.exec.DBCExecutionSource;
import com.seizia.chromite.model.exec.DBCSession;
import com.seizia.chromite.model.exec.DBCStatistics;
import com.seizia.chromite.model.impl.data.DBDValueError;
import com.seizia.chromite.model.impl.jdbc.data.JDBCContentBytes;
import com.seizia.chromite.model.impl.local.LocalResultSet;
import com.seizia.chromite.model.impl.local.LocalResultSetColumn;
import com.seizia.chromite.model.impl.local.LocalStatement;
import com.seizia.chromite.model.sql.SQLQueryContainer;
import com.seizia.chromite.model.sql.SQLScriptContext;
import com.seizia.chromite.model.sql.SQLScriptElement;
import com.seizia.chromite.model.struct.DBSDataContainer;
import com.seizia.chromite.model.struct.DBSObject;
import com.seizia.chromite.tools.transfer.stream.UnreadValue;
import org.jkiss.code.NotNull;
import org.jkiss.code.Nullable;
import org.jkiss.dbeaver.DBException;

import java.io.IOException;
import java.util.List;
import java.util.Map;

/**
 * The rows a result grid has fetched, as the source of Export Data… with "Export the fetched rows": the export reads them
 * from the grid instead of running the query again, all of them or only the selected rows and columns
 * (SWT {@code ResultSetDataContainer}).
 *
 * 설계:
 * <ul>
 *     <li>모델의 원본({@code DatabaseTransferProducer})은 가져온 행만 내보내는 설정({@code FetchedRowsPolicy})이면 읽기 플래그
 *     {@link DBSDataContainer#FLAG_USE_FETCHED_ROWS}(와 선택 행·열 플래그)를 붙이고 새 연결을 열지 않는다. 그 플래그를 읽는 데이터 컨테이너가
 *     이 클래스다. 플래그가 있으면 DB에 문장을 보내지 않고 표의 행을 로컬 결과 집합({@link LocalResultSet})으로 넘긴다. 플래그가 없으면
 *     쿼리 컨테이너가 쿼리를 다시 실행한다(마법사는 이 경우에 이 클래스를 쓰지 않는다).</li>
 *     <li>값: NULL은 null, LOB 칸이 값의 일부만 보이면 DB 없이 얻을 수 있는 전문({@link ResultSetCellContent#readFullText}, CSV 내보내기와 같음),
 *     앱이 다 가진 이진 값(PostgreSQL bytea, SQL Server varbinary, 값 패널이 읽은 BLOB)은 그 바이트({@link ResultSetCellContent#toCopyValue}),
 *     DB만 가진 LOB(읽지 않았거나 앞부분만 읽음)는 {@link UnreadValue}, 그 밖에는 칸의 값 객체({@link ResultSetGrid.Host#getCellValue}: 드라이버가
 *     읽은 값이나 표에서 고친 값, 배열 그대로)다. 값 객체가 없는 칸은 표가 따로
 *     남기는 숫자·불리언·날짜({@link ResultSetGrid.Data#values()}), 그것도 없으면 표의 표시 글자다. 이진 값을 표시 글자로 내보내면
 *     SQL INSERT가 깨지고 CSV·XLSX의 값도 달라져 바이트를 먼저 쓴다. 날짜·시각은 표가 읽은 값 객체라, 서버 글자를 그대로 쓰는 SQL 형식의
 *     "원래 날짜 형식"과는 다르다(소수 자리, 시간대; 문서의 "값" 한계).</li>
 *     <li>열은 결과 집합의 열 바인딩을 형식으로 쓴다. 그래서 내보내기의 값 처리기가 원래 열 형식으로 정해진다.</li>
 *     <li>내보내기가 만든 열 바인딩에 표가 아는 테이블 열을 다시 붙인다({@link #filterAttributeBindings}). 로컬 결과 집합에는 테이블이 없어 모델이
 *     스스로 붙이지 못한다. SQL 형식은 이것으로 서버가 받지 않는 열(가상 열, 생성 열)을 INSERT에서 뺀다.</li>
 *     <li>행·열은 내보내기를 연 때의 표 내용이다(편집 중인 값 포함, {@link ResultSetGrid#getCurrentData}). 표가 그 뒤에 바뀌어도 이 사본을 쓴다.</li>
 *     <li>나머지(이름, 쿼리, 실행 문맥)는 쿼리 컨테이너를 따른다. 파일 이름의 {@code ${table}}과 진행 페이지의 원본 이름이 쿼리를 다시 실행할 때와 같다.</li>
 * </ul>
 *
 * 변경 이력:
 * - 2026-12-15 최초 작성: 마법사에서 가져온 행·선택한 행·열만 내보내기 (앱 변경 411, docs/chromite/swing-data-transfer.md "가져온 행 내보내기")
 * - 2026-12-15 칸의 값 객체와 이진 칸의 바이트를 먼저 씀: 숫자·불리언·날짜 밖의 값이 표시 글자로 나가 bytea·varbinary가 SQL INSERT에서
 *   깨진 글자가 됐다(앱 변경 411 검토, PostgreSQL·SQL Server에서 다시 실행한 내보내기와 비교)
 * - 2026-12-28 오류를 보이는 칸을 그 글이 아니라 오류로 넘김 (작업 1026, docs/chromite/swing-saved-filters-virtual-columns.md "식의 결과")
 * - 2026-12-29 표가 아는 테이블 열·가상 열을 내보내기의 열에 다시 붙임({@link #filterAttributeBindings}): SQL 형식이 가상 열과 서버가 만드는 열을
 *   INSERT에 써서 서버가 거절했다 (작업 1085, docs/chromite/swing-data-transfer.md "가져온 행 내보내기")
 * - 2026-12-29 읽지 않은 LOB를 화면의 글이 아니라 {@link UnreadValue}로 넘기고, 표에서 고친 LOB는 그 값으로 넘김: 서버가 {@code [XML]}이라는 글을
 *   값으로 저장했다 (작업 1190, docs/chromite/swing-data-transfer.md "읽지 않은 값")
 * - 2026-12-29 읽지 않은 LOB가 든 배열·구조체도 {@link UnreadValue}로, 표에서 넣은 이진 값은 그 바이트로 넘김 (작업 1209, 같은 문서 "잘린 글")
 */
final class ResultSetFetchedRows implements DBDAttributeFilter, SQLQueryContainer {

    private static final Log log = Log.getLog(ResultSetFetchedRows.class);

    private final DBSDataContainer query;
    private final SQLQueryContainer queryContainer;
    private final ResultSetGrid.Data data;
    /**
     * The value objects of the cells ({@link ResultSetGrid.Host#getCellValue}), by row of {@link #data}.
     */
    private final List<Object[]> cellValues;
    /**
     * The cells whose text is not their whole value ({@link ResultSetGrid#getExportContents}), by {@link ResultSetGrid#cellKey}.
     */
    private final Map<Long, ResultSetCellContent> partialContents;
    private final int[] selectedRows;
    private final int[] selectedColumns;

    /**
     * @param query           the grid's query (also a {@link SQLQueryContainer})
     * @param cellValues      the value objects of the cells, by row of the data
     * @param selectedRows    the selected rows of the data, in order
     * @param selectedColumns the selected columns of the data, in order
     */
    ResultSetFetchedRows(
        @NotNull SQLQueryContainer query,
        @NotNull ResultSetGrid.Data data,
        @NotNull List<Object[]> cellValues,
        @NotNull Map<Long, ResultSetCellContent> partialContents,
        @NotNull int[] selectedRows,
        @NotNull int[] selectedColumns
    ) {
        this.query = (DBSDataContainer) query;
        this.queryContainer = query;
        this.data = data;
        this.cellValues = cellValues;
        this.partialContents = partialContents;
        this.selectedRows = selectedRows;
        this.selectedColumns = selectedColumns;
    }

    /**
     * The grid's query, which the wizard lists as the source.
     */
    @NotNull
    DBSDataContainer getQueryContainer() {
        return query;
    }

    int getRowCount() {
        return data.rows().size();
    }

    /**
     * Whether some cells are selected (the selected rows and columns may be exported).
     */
    boolean hasSelection() {
        return selectedRows.length > 0 && selectedColumns.length > 0;
    }

    int getSelectedRowCount() {
        return selectedRows.length;
    }

    int getSelectedColumnCount() {
        return selectedColumns.length;
    }

    @Nullable
    @Override
    public DBPDataSource getDataSource() {
        return query.getDataSource();
    }

    @NotNull
    @Override
    public String[] getSupportedFeatures() {
        return new String[]{FEATURE_DATA_SELECT, FEATURE_DATA_COUNT, FEATURE_DATA_READ_FETCHED};
    }

    @NotNull
    @Override
    public DBCStatistics readData(
        @Nullable DBCExecutionSource source,
        @NotNull DBCSession session,
        @NotNull DBDDataReceiver dataReceiver,
        @Nullable DBDDataFilter dataFilter,
        long firstRow,
        long maxRows,
        long flags,
        int fetchSize
    ) throws DBException {
        if ((flags & FLAG_USE_FETCHED_ROWS) == 0) {
            return query.readData(source, session, dataReceiver, dataFilter, firstRow, maxRows, flags, fetchSize);
        }
        int[] rows = (flags & FLAG_USE_SELECTED_ROWS) != 0 ? selectedRows : sequence(data.rows().size());
        int[] columns = (flags & FLAG_USE_SELECTED_COLUMNS) != 0 ? selectedColumns : sequence(data.columns().length);
        DBCStatistics statistics = new DBCStatistics();
        long startTime = System.currentTimeMillis();
        // An empty text: the statement is local, it is not a query of the database (SWT ResultSetDataContainer)
        LocalStatement statement = new LocalStatement(session, ""); //$NON-NLS-1$
        FetchedResultSet resultSet = new FetchedResultSet(session, statement);
        try {
            DBDAttributeBinding[] bindings = data.bindings();
            for (int column : columns) {
                String label = data.columns()[column];
                if (column < bindings.length) {
                    resultSet.addGridColumn(label, bindings[column]);
                } else {
                    resultSet.addColumn(label, DBPDataKind.STRING);
                }
            }
            for (int row : rows) {
                Object[] values = new Object[columns.length];
                for (int i = 0; i < columns.length; i++) {
                    values[i] = getValue(session.getExecutionContext(), row, columns[i]);
                }
                resultSet.addRow(values);
            }
            DBDDataReceiver.startFetchWorkflow(dataReceiver, session, resultSet, firstRow, maxRows);
            DBDDataReceiver.fetchRowsWithStatistics(dataReceiver, session, resultSet, statistics);
        } finally {
            // Ends the fetch of the receiver (bound to the statement by startFetchWorkflow)
            statement.close();
            resultSet.close();
        }
        statistics.setExecuteTime(System.currentTimeMillis() - startTime);
        return statistics;
    }

    /**
     * Gives the columns of the export the table columns, virtual columns and pseudo columns of the grid's.
     */
    @NotNull
    @Override
    public DBDAttributeBinding[] filterAttributeBindings(@NotNull DBDAttributeBinding[] attributes) {
        for (DBDAttributeBinding attribute : attributes) {
            if (attribute.getTopParent() instanceof DBDAttributeBindingMeta binding
                && binding.getMetaAttribute() instanceof FetchedColumn column
            ) {
                // The value handler stays: it is of the grid's column already
                binding.setEntityAttribute(column.binding.getEntityAttribute(), false);
                if (column.binding instanceof DBDAttributeBindingMeta source) {
                    binding.setPseudoAttribute(source.getPseudoAttribute());
                }
            }
        }
        return attributes;
    }

    @Override
    public long countData(@NotNull DBCExecutionSource source, @NotNull DBCSession session, @Nullable DBDDataFilter dataFilter, long flags)
        throws DBException {
        if ((flags & FLAG_USE_FETCHED_ROWS) == 0) {
            return query.countData(source, session, dataFilter, flags);
        }
        return (flags & FLAG_USE_SELECTED_ROWS) != 0 ? selectedRows.length : data.rows().size();
    }

    /**
     * The value of a cell as the export reads it (see the class comment).
     */
    @Nullable
    private Object getValue(@NotNull DBCExecutionContext context, int row, int column) {
        Object display = data.rows().get(row)[column];
        if (display == ResultSetGrid.NULL_VALUE) {
            return null;
        }
        if (display instanceof ResultSetGrid.ErrorCell cell) {
            // The export writes NULL and says so in its result
            return new DBDValueError(new DBException(cell.error()));
        }
        Object value = cellValues.get(row)[column];
        ResultSetCellContent content = partialContents.get(ResultSetGrid.cellKey(row, column));
        if (content != null && !content.isValueWhole() && !(value instanceof DBDContent)) {
            try {
                String text = content.readFullText();
                if (text != null) {
                    return text;
                }
            } catch (IOException e) {
                log.debug("Can't read the whole text of a cell", e);
            }
            byte[] bytes = content.getBytesInMemory();
            return bytes != null ? new JDBCContentBytes(context, bytes) : new UnreadValue(display.toString());
        }
        if (value instanceof ResultSetCellContent cell) {
            String text = cell.getCompleteText(display.toString());
            if (text != null) {
                return text;
            }
            DBDContent read = cell.toCopyValue(context, null);
            return read != null ? read : new UnreadValue(display.toString());
        }
        // A LOB set in the grid is content too; the export doesn't release the values of a local result set
        if (value != null && (value instanceof DBDContent || !(value instanceof DBDValue) || ResultSetGridReceiver.isComplexValue(value))) {
            return value;
        }
        Object[] kept = data.values().get(row);
        if (kept != null && kept[column] != null) {
            return kept[column];
        }
        return display;
    }

    @NotNull
    private static int[] sequence(int count) {
        int[] indexes = new int[count];
        for (int i = 0; i < count; i++) {
            indexes[i] = i;
        }
        return indexes;
    }

    @NotNull
    @Override
    public String getName() {
        return query.getName();
    }

    @Nullable
    @Override
    public String getDescription() {
        return query.getDescription();
    }

    @Nullable
    @Override
    public DBSObject getParentObject() {
        return query.getParentObject();
    }

    @Override
    public boolean isPersisted() {
        return false;
    }

    @Nullable
    @Override
    public SQLScriptContext getScriptContext() {
        return queryContainer.getScriptContext();
    }

    @Override
    public SQLScriptElement getQuery() {
        return queryContainer.getQuery();
    }

    @Override
    public Map<String, Object> getQueryParameters() {
        return queryContainer.getQueryParameters();
    }

    @Nullable
    @Override
    public DBPDataSourceContainer getDataSourceContainer() {
        return queryContainer.getDataSourceContainer();
    }

    @Nullable
    @Override
    public DBCExecutionContext getExecutionContext() {
        return queryContainer.getExecutionContext();
    }

    private static final class FetchedResultSet extends LocalResultSet<LocalStatement> {
        FetchedResultSet(@NotNull DBCSession session, @NotNull LocalStatement statement) {
            super(session, statement);
        }

        void addGridColumn(@NotNull String label, @NotNull DBDAttributeBinding binding) {
            addColumn(new FetchedColumn(this, getColumnCount(), label, binding));
        }
    }

    /**
     * A column of the export that knows its column in the grid.
     */
    private static final class FetchedColumn extends LocalResultSetColumn {
        private final DBDAttributeBinding binding;

        FetchedColumn(@NotNull FetchedResultSet resultSet, int index, @NotNull String label, @NotNull DBDAttributeBinding binding) {
            super(resultSet, index, label, binding);
            this.binding = binding;
        }

        @Override
        public boolean isAutoGenerated() {
            return binding.isAutoGenerated();
        }
    }
}
