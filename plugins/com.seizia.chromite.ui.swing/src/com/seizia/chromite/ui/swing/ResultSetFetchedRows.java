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
import com.seizia.chromite.model.data.DBDDataFilter;
import com.seizia.chromite.model.data.DBDDataReceiver;
import com.seizia.chromite.model.exec.DBCExecutionContext;
import com.seizia.chromite.model.exec.DBCExecutionSource;
import com.seizia.chromite.model.exec.DBCSession;
import com.seizia.chromite.model.exec.DBCStatistics;
import com.seizia.chromite.model.impl.local.LocalResultSet;
import com.seizia.chromite.model.impl.local.LocalStatement;
import com.seizia.chromite.model.sql.SQLQueryContainer;
import com.seizia.chromite.model.sql.SQLScriptContext;
import com.seizia.chromite.model.sql.SQLScriptElement;
import com.seizia.chromite.model.struct.DBSDataContainer;
import com.seizia.chromite.model.struct.DBSObject;
import org.jkiss.code.NotNull;
import org.jkiss.code.Nullable;
import org.jkiss.dbeaver.DBException;

import java.io.IOException;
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
 *     <li>값: 표가 원래 값으로 들고 있는 숫자·불리언·날짜는 그 값({@link ResultSetGrid.Data#values()}), NULL은 null, LOB 칸이 값의 일부만 보이면
 *     DB 없이 얻을 수 있는 전문({@link ResultSetCellContent#readFullText}, CSV 내보내기와 같음), 나머지는 표의 표시 글자다. 표는 다른 값 객체를
 *     결과 집합을 닫을 때 놓아 주므로(표 수신기 {@code ResultSetGridReceiver}) 그 값은 다시 얻을 수 없다.</li>
 *     <li>열은 결과 집합의 열 바인딩을 형식으로 쓴다. 그래서 내보내기의 값 처리기가 원래 열 형식으로 정해진다.</li>
 *     <li>행·열은 내보내기를 연 때의 표 내용이다(편집 중인 값 포함, {@link ResultSetGrid#getCurrentData}). 표가 그 뒤에 바뀌어도 이 사본을 쓴다.</li>
 *     <li>나머지(이름, 쿼리, 실행 문맥)는 쿼리 컨테이너를 따른다. 파일 이름의 {@code ${table}}과 진행 페이지의 원본 이름이 쿼리를 다시 실행할 때와 같다.</li>
 * </ul>
 *
 * 변경 이력:
 * - 2026-12-15 최초 작성: 마법사에서 가져온 행·선택한 행·열만 내보내기 (앱 변경 411, docs/chromite/swing-data-transfer.md "가져온 행 내보내기")
 */
final class ResultSetFetchedRows implements DBSDataContainer, SQLQueryContainer {

    private static final Log log = Log.getLog(ResultSetFetchedRows.class);

    private final DBSDataContainer query;
    private final SQLQueryContainer queryContainer;
    private final ResultSetGrid.Data data;
    /**
     * LOB cells that show only part of their value, by {@link ResultSetGrid#cellKey}.
     */
    private final Map<Long, ResultSetCellContent> partialContents;
    private final int[] selectedRows;
    private final int[] selectedColumns;

    /**
     * @param query           the grid's query (also a {@link SQLQueryContainer})
     * @param selectedRows    the selected rows of the data, in order
     * @param selectedColumns the selected columns of the data, in order
     */
    ResultSetFetchedRows(
        @NotNull SQLQueryContainer query,
        @NotNull ResultSetGrid.Data data,
        @NotNull Map<Long, ResultSetCellContent> partialContents,
        @NotNull int[] selectedRows,
        @NotNull int[] selectedColumns
    ) {
        this.query = (DBSDataContainer) query;
        this.queryContainer = query;
        this.data = data;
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
        LocalResultSet<LocalStatement> resultSet = new LocalResultSet<>(session, statement);
        try {
            DBDAttributeBinding[] bindings = data.bindings();
            for (int column : columns) {
                String label = data.columns()[column];
                if (column < bindings.length) {
                    resultSet.addColumn(label, bindings[column]);
                } else {
                    resultSet.addColumn(label, DBPDataKind.STRING);
                }
            }
            for (int row : rows) {
                Object[] values = new Object[columns.length];
                for (int i = 0; i < columns.length; i++) {
                    values[i] = getValue(row, columns[i]);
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
    private Object getValue(int row, int column) {
        Object[] kept = data.values().get(row);
        if (kept != null && kept[column] != null) {
            return kept[column];
        }
        Object display = data.rows().get(row)[column];
        if (display == ResultSetGrid.NULL_VALUE) {
            return null;
        }
        ResultSetCellContent content = partialContents.get(ResultSetGrid.cellKey(row, column));
        if (content != null) {
            try {
                String text = content.readFullText();
                if (text != null) {
                    return text;
                }
            } catch (IOException e) {
                log.debug("Can't read the whole text of a cell", e);
            }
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
}
