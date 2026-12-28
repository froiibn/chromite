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

import com.seizia.chromite.ui.swing.internal.EditorMessages;
import org.jkiss.code.NotNull;
import org.jkiss.code.Nullable;
import org.jkiss.dbeaver.DBException;
import org.jkiss.utils.CommonUtils;
import com.seizia.chromite.Log;
import com.seizia.chromite.ext.postgresql.model.data.PostgreRefCursor;
import com.seizia.chromite.model.DBPDataKind;
import com.seizia.chromite.model.DBPDataSource;
import com.seizia.chromite.model.DBUtils;
import com.seizia.chromite.model.data.DBDAttributeBinding;
import com.seizia.chromite.model.data.DBDCollection;
import com.seizia.chromite.model.data.DBDComposite;
import com.seizia.chromite.model.data.DBDContent;
import com.seizia.chromite.model.data.DBDCursor;
import com.seizia.chromite.model.data.DBDDataReceiver;
import com.seizia.chromite.model.data.DBDDisplayFormat;
import com.seizia.chromite.model.data.DBDValue;
import com.seizia.chromite.model.data.DBDValueHandler;
import com.seizia.chromite.model.exec.DBCExecutionContext;
import com.seizia.chromite.model.exec.DBCResultSet;
import com.seizia.chromite.model.exec.DBCResultSetMetaData;
import com.seizia.chromite.model.exec.DBCSession;
import com.seizia.chromite.model.exec.DBExecUtils;
import com.seizia.chromite.model.gis.DBGeometry;
import com.seizia.chromite.model.impl.data.formatters.DateTimeDataFormatter;
import com.seizia.chromite.model.runtime.DBRProgressMonitor;
import com.seizia.chromite.model.sql.SQLQuery;
import com.seizia.chromite.model.sql.data.SQLBatchResultStatement;
import com.seizia.chromite.model.sql.data.SQLQueryDataContainer;
import com.seizia.chromite.model.struct.DBSAttributeBase;
import com.seizia.chromite.model.struct.DBSDataContainer;
import com.seizia.chromite.model.struct.DBSEntity;
import com.seizia.chromite.model.struct.DBSEntityAttribute;

import java.sql.Time;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.Date;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.function.Consumer;
import java.util.function.UnaryOperator;

/**
 * 결과 집합 하나를 받아 {@link ResultSetGrid.Data}로 만드는 수신기. 실행 엔진이 Job 스레드에서 부른다.
 *
 * 설계: SWT의 {@code ResultSetDataReceiver}와 같은 방식으로 열 정보({@link DBUtils#getAttributeBindings})와 값
 * ({@code DBDValueHandler.fetchValueObject})을 읽되, 값은 바로 표시 문자열({@link DBDDisplayFormat#UI})로 바꾸고 놓아 준다
 * ({@link DBUtils#releaseValue}). 그래서 LOB 같은 값도 결과 집합이 열려 있는 동안 읽히고, EDT는 문자열만 다룬다(조회 전용 그리드).
 * 행은 모아 두었다가 {@link #fetchEnd}에서 한 번에 넘긴다(swing-frontend.md "Swing 편집기가 호출할 API"). 넘기는 곳({@code consumer})은
 * EDT로 옮기는 일을 맡는다. 최대 행 수는 엔진이 {@code fetchStart}의 {@code maxRows}로 알려 주고 그만큼만 읽으므로,
 * 받은 행 수가 그 값에 닿으면 잘렸다고 표시한다.
 * 값 하나를 읽다 난 오류는 그 칸에 오류 문구를 넣고 열마다 한 번만 기록한다(SWT 수신기와 같음).
 * 숫자, 불리언, 날짜·시각 값은 표시 문자열과 함께 원래 값도 남긴다({@link #isKeptValue}). XLSX 내보내기가 숫자·날짜 칸을 그 형식으로 쓰기 위해서다
 * (표시 문자열은 지역 설정의 소수점과 최대 소수 자릿수로 바뀌어 다시 읽으면 값이 달라질 수 있다). 이 값들은 결과 집합·세션에 묶이지 않은 단순 값 객체라(수신기가 행마다 새로 받음)
 * 결과 집합을 닫은 뒤에도 안전하고, LOB 같은 값은 지금처럼 놓아 준다(XLSX용 값에는 배열·구조체도 넣지 않는다). 원래 값이 없는 행은 배열을 만들지 않는다.
 * 결과 편집(G단계): 값 객체({@code DBDValue})가 아닌 원래 값과 배열·구조체 값({@link #isComplexValue})은 모두 {@code fetchEnd}까지 남기고, {@code fetchEnd}에서 SWT 수신기처럼
 * {@link DBExecUtils#bindAttributes}로 열을 테이블 열·행 식별자(기본 키)에 묶는다. 묶으면서 값 처리기가 바뀐 열은 표시 문자열을 다시 만든다.
 * 여러 문장 배치의 쿼리 창 결과는 배치 글이 아니라 그 결과를 만든 문장의 글로 묶는다({@link #forQueryResult}): 배치 글은 첫 문장으로만
 * 해석된다. 문장 하나인 쿼리(CALL, EXEC)는 결과가 여럿이어도 전처럼 그 글로 묶는다.
 * 편집할 수 있는지는 {@link ResultSetEditModel#getReadOnlyReason}이 정하고, 편집할 수 있으면 원래 값을 {@link ResultSetEditModel}에 넘긴다.
 * 읽기 전용이면 원래 값은 위의 XLSX용 값만 남긴다. 값 객체(배열·구조체 제외)로 온 열과 값을 읽지 못한 열은 칸에서 편집하지 않는다(LOB 열은 값 패널이나
 * 파일로 값 전체를 바꾼다, {@link ResultSetEditModel#isContentColumn}).
 * 값 패널·정렬·필터·다음 페이지(결과 뷰어): 값 패널이 칸의 원래 값을 보여 주도록 행마다 칸 값을 함께 넘긴다({@link ResultSetSource#cellValues()}).
 * LOB({@link DBDContent})는 {@link ResultSetCellContent}로 바꿔 넘기고, 메모리에 없는 LOB는 패널이 나중에 읽도록 값 객체를 놓아 주지 않는다.
 * 모델이 로컬 임시 파일에 읽어 둔 LOB는 표시 문자열("[CLOB]") 대신 그 앞부분을 칸 글자로 쓴다({@link ResultSetCellContent#readPreview}).
 * 공간 값({@link DBGeometry}, {@code data.gis})은 결과 공간 보기가 그리도록 칸 값에 그대로 남긴다(DB 자원을 잡지 않는 값). 열은 지금처럼 편집하지 않는다.
 * 커서 값({@code DBDCursor})은 결과 집합·세션에 묶여 나중에 읽을 수 없으므로 그 행을 읽을 때 같은 세션으로 커서의 행을 읽어 칸 값에 남기고
 * ({@link ResultSetCursorView#read}) 커서는 전처럼 놓아 준다. 열린 커서·결과 집합이 남지 않는다. PostgreSQL {@code refcursor}는 사용자의 커서라
 * 읽지도 닫지도 않고 이름과 행을 읽는 문장만 남긴다({@link ResultSetCursorView#unread}).
 * 다음 페이지를 읽을 때는 첫 결과의 열 바인딩을 그대로 쓰는 수신기({@link #forNextSegment})를 만든다(SWT {@code ResultSetDataReceiver}의
 * {@code nextSegmentRead}처럼 열 정보를 다시 만들지 않는다). 이 수신기는 테이블 메타데이터에 다시 묶지 않고 편집 모델도 만들지 않는다
 * (첫 결과의 편집 모델에 행을 붙이는 일은 {@link ResultSetViewerPanel}이 한다).
 *
 * 변경 이력:
 * - 2026-11-06 C단계: 최초 작성 (docs/chromite/swing-frontend.md "구현 현황 — C단계")
 * - 2026-11-06 F단계: XLSX 내보내기용으로 숫자·불리언·날짜 원래 값과 열 바인딩을 함께 넘김 (docs/chromite/swing-frontend.md "구현 현황 — F단계")
 * - 2026-11-06 G단계: 열을 테이블 메타데이터에 묶고(bindAttributes) 편집 모델을 함께 넘김 (docs/chromite/swing-frontend.md "구현 현황 — G단계")
 * - 2026-11-06 결과 뷰어: 값 패널용 칸 값과 LOB 내용, 다시 읽기 정보({@link ResultSetSource}), 다음 페이지 수신기
 *   (docs/chromite/swing-result-viewer.md)
 * - 2026-11-06 Query Library와 합침: 쿼리로는 다시 읽을 수 있어 보여도 다시 읽으면 안 되는 결과(이번 실행에만 바인딩한 매개변수 값)의 이유를
 *   받는 생성자 (docs/chromite/swing-query-library.md "매개변수 바인딩")
 * - 2026-11-06 화면 문구를 EditorMessages로 옮김(OS 언어를 따름)
 * - 2026-11-07 오류 문구를 {@link ErrorText}로 만듦(클래스 이름이 화면에 나오지 않게, docs/chromite/swing-frontend.md "오류 문구")
 * - 2026-11-08 공간 값({@link DBGeometry})을 칸 값에 남김(결과 공간 보기, docs/chromite/swing-result-charts-spatial.md)
 * - 2026-11-08 다시 읽으면 안 되는 이유를 받는 생성자를 지움: 값을 바인딩한 결과도 바인딩의 데이터 컨테이너로 다시 읽음
 *   (docs/chromite/swing-query-library.md "매개변수 대화상자와 바인딩 하나로")
 * - 2026-11-08 편집할 수 있는 결과의 ENUM 열 값을 Job 스레드에서 읽어 편집 모델에 넘기고, LOB 값으로 받은 열을 알림(테이블 처리기가 문자열 처리기여도
 *   값 전체로 편집) (docs/chromite/swing-grid-editing.md)
 * - 2026-11-08 열 머리글을 열의 레이블(별칭)로: 이름({@code getColumnName})을 써서 MySQL·MariaDB처럼 드라이버가 원래 열 이름을 주는 곳에서
 *   {@code AS} 별칭이 보이지 않았다. SWT 표처럼 레이블, 없으면 이름. "레이블 대신 열 이름 표시" 설정({@code resultset.column.label.ignore})이
 *   레이블을 이름으로 바꾼다 (docs/chromite/swing-options.md "남은 키 (2026-11-08 오후)")
 * - 2026-11-08 배열·구조체 값({@link #isComplexValue})을 놓아 주지 않고 원래 값으로 남김: 읽을 때 요소가 단순 값으로 바뀌어 결과 집합에
 *   묶이지 않으므로, 편집 모델이 배열·구조체 편집기로 고칠 수 있다(값 패널 칸 값은 그대로 표시 문자열) (docs/chromite/swing-value-editors.md)
 * - 2026-11-08 가상(계산) 열: 결과 집합에 없는 열이라 읽지 않고, 행을 읽은 뒤 다른 열 값으로 계산한다({@link ResultSetVirtualColumns}).
 *   전에는 테이블 데이터 컨테이너가 붙인 가상 열(SWT에서 만든 것)을 결과 집합의 없는 열 번호로 읽어 칸마다 오류였다. 쿼리 결과는 열을
 *   테이블에 묶은 뒤 단일 원본 테이블의 가상 열을 붙이고, 다음 페이지는 결과 집합 열 수를 가상 열을 뺀 수와 비교한다
 *   (docs/chromite/swing-saved-filters-virtual-columns.md)
 * - 2026-11-16 결과가 종류로 편집할 수 있는지({@link ResultSetEditModel#appliesEditing})와 LOB 열을 함께 넘김: 오른쪽 클릭 메뉴가
 *   해당하지 않는 명령을 숨기고, 연결이 편집을 막은 결과는 편집 명령을 꺼진 채 보임 (앱 변경 #137, docs/chromite/context-menus.md "결과 그리드")
 * - 2026-11-22 로컬 임시 파일에 읽은 LOB(10,000자 이상 CLOB 등)는 "[CLOB]" 대신 앞부분을 칸 글자로 (앱 변경 #160,
 *   docs/chromite/swing-result-viewer.md "긴 LOB 칸")
 * - 2026-12-15 여러 문장 배치의 쿼리 창 결과({@link #forQueryResult})는 열을 그 결과를 만든 문장의 글로 묶는다(정하지 못하면 드라이버가
 *   알려 준 테이블로만). 문장 하나인 쿼리는 모든 결과를 전처럼 그 글로 묶는다(세미콜론 없는 T-SQL 문장들은
 *   파서가 읽지 못해 모든 결과가 읽기 전용). SQL Server 배치의 둘째 이후 결과가 첫 문장의 테이블과
 *   키에 묶여 편집이 그 테이블에 쓰였다 (앱 변경 408,
 *   docs/chromite/swing-frontend.md "결과 그리드의 테이블 묶기")
 * - 2026-12-15 커서 값({@code DBDCursor})의 행을 표가 그 행을 읽을 때 같은 세션으로 읽어 칸 값에 남기고({@link ResultSetCursorView#read})
 *   전처럼 놓아 줌. 구조체 값도 칸 값에 남김(읽기 전용 결과의 값 보기) (앱 변경 414 P11, docs/chromite/swing-value-editors.md "커서 보기")
 * - 2026-12-16 취소한 뒤에는 남은 커서를 읽지 않음(이름만, 전처럼) (앱 변경 414 검토)
 * - 2026-12-17 배열 값({@code DBDCollection})도 구조체처럼 칸 값에 남김: 읽기 전용 결과(키 없는 테이블)에서 SQL 만들기가 배열·VARRAY·
 *   중첩 테이블 칸을 NULL로 쓰고 Copy As SQL이 표시 글자를 썼다. 정렬은 전처럼 표시 문자열로 한다 (결함 431,
 *   docs/chromite/swing-result-generate-sql.md "결과 칸의 SQL 값")
 * - 2026-12-26 PostgreSQL {@code refcursor}의 행을 읽지 않음: 읽고 닫은 커서에 사용자가 보낸 {@code FETCH}가 실패해 트랜잭션이 중단되었다
 *   (작업 763, docs/chromite/swing-value-editors.md "PostgreSQL 커서")
 * - 2026-12-28 앱의 시간대에 없는 시각(서머타임이 건너뛴 02:30)도 원래 값을 남김({@link #isKeptValue}): XLSX에서 그 칸만 날짜가 아니라 글이었다
 *   (작업 983, docs/chromite/missing-times.md)
 * - 2026-12-28 만든 문장을 정하지 못한 배치 결과는 열을 묶지 않음({@code DBExecUtils.bindAttributes}가 드라이버의 테이블 이름만으로는
 *   묶지 않는다) (작업 1021, docs/chromite/swing-grid-editing.md "결과 열이 어느 테이블의 열인지")
 * - 2026-12-28 편집할 결과와 함께 테이블의 열 전체를 넘김: 저장할 때 열의 이름이 다른 열의 것이 되었는지 결과의 열만으로는 모른다
 *   (작업 1127, docs/chromite/swing-grid-editing.md "읽은 뒤 바뀐 열")
 * - 2026-12-28 읽지 못한 칸을 글이 아니라 {@link ResultSetGrid.ErrorCell}로 둠 (작업 1026, docs/chromite/swing-saved-filters-virtual-columns.md "식의 결과")
 */
final class ResultSetGridReceiver implements DBDDataReceiver {

    private static final Log log = Log.getLog(ResultSetGridReceiver.class);

    private final DBSDataContainer dataContainer;
    private final Consumer<ResultSetGrid.Fetched> consumer;
    private final List<Object[]> rows = new ArrayList<>();
    private final List<Object[]> rawValues = new ArrayList<>();
    private final List<Object[]> cellValues = new ArrayList<>();
    private final Set<Integer> failedColumns = new HashSet<>();
    @Nullable
    private final DBDAttributeBinding[] segmentBindings;
    // The query whose text describes this result set, from the query its statement ran (DBExecUtils.bindAttributes)
    private final UnaryOperator<SQLQuery> resultQuery;
    private DBDAttributeBinding[] bindings;
    private DBDValueHandler[] fetchHandlers;
    private boolean[] unreadableColumns;
    private boolean[] lobColumns;
    private long maxRows;
    private boolean delivered;

    /**
     * @param dataContainer data container of the query (column metadata context, row refresh after a save)
     * @param consumer      receives the fetched data in the job thread
     */
    ResultSetGridReceiver(@NotNull DBSDataContainer dataContainer, @NotNull Consumer<ResultSetGrid.Fetched> consumer) {
        this(dataContainer, null, UnaryOperator.identity(), consumer);
    }

    private ResultSetGridReceiver(
        @NotNull DBSDataContainer dataContainer,
        @Nullable DBDAttributeBinding[] segmentBindings,
        @NotNull UnaryOperator<SQLQuery> resultQuery,
        @NotNull Consumer<ResultSetGrid.Fetched> consumer
    ) {
        this.dataContainer = dataContainer;
        this.segmentBindings = segmentBindings;
        this.resultQuery = resultQuery;
        this.consumer = consumer;
    }

    /**
     * A receiver of the next rows of a result: it reads them with the result's bound columns and delivers them
     * without an edit model.
     */
    @NotNull
    static ResultSetGridReceiver forNextSegment(
        @NotNull DBSDataContainer dataContainer,
        @NotNull DBDAttributeBinding[] bindings,
        @NotNull Consumer<ResultSetGrid.Fetched> consumer
    ) {
        return new ResultSetGridReceiver(dataContainer, bindings, UnaryOperator.identity(), consumer);
    }

    /**
     * A receiver of a result set of {@code query} as the query window runs it, whose container is restricted to the
     * statement that produced the result set ({@link SQLQueryDataContainer#restrictToResultSet}). The columns are bound
     * by that statement's text instead of the query's: the text of a batch of several statements is parsed as its first
     * statement, which describes the first result set only. When the statement of a result of such a batch is not known
     * (a result after EXEC, SET or DECLARE in the batch), no column is bound: the table names the driver reports are no
     * proof. A query of one statement keeps its own text for all its result sets (the later results of CALL or EXEC
     * stay bound as before): its text describes no other statement. T-SQL statements written without semicolons are one
     * statement to the splitter too; their text gives no table because the parser can't read it past the first statement
     * (all their results are read-only on SQL Server, app change 408). If the parser started to read such a text as its
     * first statement, a later result would have to get null whenever the text gives a single source or select items.
     */
    @NotNull
    static ResultSetGridReceiver forQueryResult(
        @NotNull SQLQueryDataContainer dataContainer,
        @NotNull SQLQuery query,
        @NotNull Consumer<ResultSetGrid.Fetched> consumer
    ) {
        SQLQuery statement;
        if (!dataContainer.isWholeBatchOnly()) {
            statement = (SQLQuery) dataContainer.getQuery();
        } else {
            // One statement when the restriction finds the query itself as its first result's statement. Not
            // query.representsOneStatement(): a selection run as one statement (Ctrl+Enter) is not marked so even when it
            // is one statement
            DBPDataSource dataSource = query.getDataSource() != null ? query.getDataSource() : dataContainer.getDataSource();
            statement = dataSource != null && SQLBatchResultStatement.find(dataSource, query, 0) == query ? query : null;
        }
        return new ResultSetGridReceiver(dataContainer, null, executed -> executed == query ? statement : executed, consumer);
    }

    @Override
    public void fetchStart(@NotNull DBCSession session, @NotNull DBCResultSet resultSet, long offset, long maxRows) throws DBException {
        DBCResultSetMetaData metaData = resultSet.getMeta();
        if (metaData == null) {
            throw new DBException("Null result set metadata");
        }
        if (segmentBindings != null) {
            // The result's virtual columns are not in the result set
            if (metaData.getAttributes().size() != ResultSetVirtualColumns.getReadCount(segmentBindings)) {
                throw new DBException(EditorMessages.editor_grid_columns_changed);
            }
            this.bindings = segmentBindings;
        } else {
            this.bindings = DBUtils.getAttributeBindings(session, dataContainer, metaData);
        }
        this.fetchHandlers = new DBDValueHandler[bindings.length];
        for (int i = 0; i < bindings.length; i++) {
            fetchHandlers[i] = bindings[i].getValueHandler();
        }
        this.unreadableColumns = new boolean[bindings.length];
        this.lobColumns = new boolean[bindings.length];
        this.maxRows = maxRows;
        rows.clear();
        rawValues.clear();
        cellValues.clear();
    }

    @Override
    public void fetchRow(@NotNull DBCSession session, @NotNull DBCResultSet resultSet) {
        Object[] row = new Object[bindings.length];
        Object[] raw = new Object[bindings.length];
        Object[] cells = new Object[bindings.length];
        for (int i = 0; i < bindings.length; i++) {
            DBDAttributeBinding binding = bindings[i];
            if (binding.isCustom()) {
                // A virtual column (a table's data container adds them to the bindings): not in the result set, it is
                // calculated from the row in fetchEnd
                continue;
            }
            DBSAttributeBase attribute = binding.getAttribute();
            if (attribute == null) {
                row[i] = ResultSetGrid.NULL_VALUE;
                unreadableColumns[i] = true;
                continue;
            }
            Object value = null;
            boolean keepValue = false;
            try {
                value = binding.getValueHandler().fetchValueObject(session, resultSet, attribute, binding.getOrdinalPosition());
                boolean isNull = DBUtils.isNullValue(value);
                row[i] = isNull
                    ? ResultSetGrid.NULL_VALUE
                    : binding.getValueRenderer().getValueDisplayString(binding, value, DBDDisplayFormat.UI);
                if (isComplexValue(value)) {
                    // Arrays and composites hold their elements as plain values once fetched: kept for the edit model
                    // (array and structure editors), not released. Also cell values, so that a read-only result has
                    // them too: View Value of a structure, Generate SQL and Copy As SQL write the value, not NULL
                    raw[i] = value;
                    cells[i] = value;
                    keepValue = true;
                } else if (value instanceof PostgreRefCursor refCursor && !isNull) {
                    // The user's cursor: reading, moving or closing it would break the user's own FETCH
                    unreadableColumns[i] = true;
                    cells[i] = ResultSetCursorView.unread(String.valueOf(row[i]), refCursor.getFetchStatement());
                } else if (value instanceof DBDCursor cursor && !isNull && !session.getProgressMonitor().isCanceled()) {
                    // A cursor lives in this result set and session: its rows are read now through the session that
                    // returned it, then it is released as before. After a cancel the rest are not read: they keep their
                    // name only, as other values (below)
                    unreadableColumns[i] = true;
                    cells[i] = ResultSetCursorView.read(session, cursor, String.valueOf(row[i]), maxRows);
                } else if (value instanceof DBDValue) {
                    // Released below unless the value panel reads it later; the grid has its display string only
                    unreadableColumns[i] = true;
                    if (value instanceof DBDContent) {
                        lobColumns[i] = true;
                    }
                    if (value instanceof DBDContent content && !isNull) {
                        ResultSetCellContent cellContent = ResultSetCellContent.capture(content);
                        cells[i] = cellContent;
                        keepValue = cellContent.isLive();
                        // A LOB read into a local temporary file shows its beginning instead of its placeholder (no
                        // query); one not read keeps the placeholder
                        String preview = cellContent.readPreview();
                        if (preview != null) {
                            row[i] = preview;
                        }
                    } else if (value instanceof DBGeometry geometry && !isNull) {
                        // For the spatial view; a geometry is a plain value (its release does nothing), so it is kept as it is
                        cells[i] = geometry;
                        keepValue = true;
                    }
                } else {
                    raw[i] = value;
                    cells[i] = value;
                }
            } catch (Throwable e) {
                row[i] = new ResultSetGrid.ErrorCell(ErrorText.describeLine(e));
                unreadableColumns[i] = true;
                if (failedColumns.add(i)) {
                    log.warn("Can't read column '" + binding.getName() + "' value", e);
                }
            } finally {
                if (!keepValue) {
                    DBUtils.releaseValue(value);
                }
            }
        }
        rows.add(row);
        rawValues.add(raw);
        cellValues.add(cells);
    }

    /**
     * An array or a composite value ({@link DBDCollection}, {@link DBDComposite}, not a LOB): the driver's array or
     * structure is read into plain element values when it is fetched ({@code JDBCCollection}, {@code JDBCComposite}),
     * so the value does not hold the result set and can be kept and edited after the fetch.
     */
    static boolean isComplexValue(@Nullable Object value) {
        return (value instanceof DBDCollection || value instanceof DBDComposite) && !(value instanceof DBDContent);
    }

    /**
     * Values kept next to the display strings: plain value objects (fetched anew for each row), independent of the
     * result set and the session, and typed cells in a spreadsheet. Times of day ({@link java.sql.Time}) are not kept: as a date they would show 1970-01-01.
     * A {@link LocalDateTime} is kept only where it stands for a time that java.util.Date does not have among the dates of its column.
     */
    static boolean isKeptValue(@Nullable Object value) {
        if (value instanceof DBDValue) {
            // Released after reading; its content is in the display string
            return false;
        }
        return value instanceof Number || value instanceof Boolean || (value instanceof Date && !(value instanceof Time))
            || value instanceof LocalDateTime dateTime && !DateTimeDataFormatter.isInJavaCalendar(dateTime);
    }

    @Override
    public void fetchEnd(@NotNull DBCSession session, @NotNull DBCResultSet resultSet) {
        if (delivered || bindings == null) {
            return;
        }
        if (segmentBindings != null) {
            // The next rows of a result: its columns are bound already, and its viewer keeps the edit model
            computeVirtualColumns();
            deliver(session.getExecutionContext(), null, null, false, null, List.of());
            return;
        }
        Throwable bindError = null;
        try {
            // Table columns, unique keys and value handlers of table columns, as SWT ResultSetDataReceiver.fetchEnd
            DBExecUtils.bindAttributes(session, dataContainer instanceof DBSEntity entity ? entity : null, resultSet, bindings, rawValues,
                resultQuery);
        } catch (Throwable e) {
            bindError = e;
            log.debug("Can't bind result set columns to table metadata", e);
        }
        refreshDisplayOfRebound();
        if (bindError == null) {
            appendVirtualColumns(session);
        }
        computeVirtualColumns();
        DBCExecutionContext context = session.getExecutionContext();
        String readOnlyReason = ResultSetEditModel.getReadOnlyReason(context, bindings, unreadableColumns, lobColumns, bindError);
        boolean editingApplies = readOnlyReason == null
            || ResultSetEditModel.appliesEditing(context, bindings, unreadableColumns, lobColumns, bindError);
        // ENUM columns edit through a combo box; reading their values may query the type catalog, so here in the job
        String[][] enumValues = readOnlyReason == null ? ResultSetEnumValues.read(session.getProgressMonitor(), bindings) : null;
        List<DBSEntityAttribute> tableColumns = readOnlyReason == null ? readTableColumns(session.getProgressMonitor()) : List.of();
        deliver(context, readOnlyReason == null ? context : null, readOnlyReason, editingApplies, enumValues, tableColumns);
    }

    @NotNull
    private List<DBSEntityAttribute> readTableColumns(@NotNull DBRProgressMonitor monitor) {
        DBSEntity table = DBExecUtils.detectSingleSourceTable(bindings);
        try {
            List<? extends DBSEntityAttribute> columns = table == null ? null : table.getAttributes(monitor);
            return columns == null ? List.of() : List.copyOf(columns);
        } catch (DBException e) {
            log.debug("Can't read the columns of " + table.getName(), e);
            return List.of();
        }
    }

    @Override
    public void close() {
        // fetchEnd is not called when the statement fails after fetchStart; show what was fetched
        deliver(null, null, EditorMessages.editor_grid_fetch_incomplete, false, null, List.of());
    }

    /**
     * A query over one table gets that table's virtual columns once its columns are bound to the table (the model adds
     * them to a table's own data container only); every row grows by them.
     */
    private void appendVirtualColumns(@NotNull DBCSession session) {
        DBDAttributeBinding[] all = ResultSetVirtualColumns.appendTableColumns(session.getDataSource(), dataContainer, bindings);
        if (all == bindings) {
            return;
        }
        int count = all.length;
        fetchHandlers = Arrays.copyOf(fetchHandlers, count);
        for (int i = bindings.length; i < count; i++) {
            fetchHandlers[i] = all[i].getValueHandler();
        }
        unreadableColumns = Arrays.copyOf(unreadableColumns, count);
        lobColumns = Arrays.copyOf(lobColumns, count);
        rows.replaceAll(row -> Arrays.copyOf(row, count));
        rawValues.replaceAll(row -> Arrays.copyOf(row, count));
        cellValues.replaceAll(row -> Arrays.copyOf(row, count));
        bindings = all;
    }

    /**
     * The values and display strings of the virtual columns, from the other values of each row.
     */
    private void computeVirtualColumns() {
        if (ResultSetVirtualColumns.getReadCount(bindings) == bindings.length) {
            return;
        }
        for (int r = 0; r < rows.size(); r++) {
            ResultSetVirtualColumns.computeRow(bindings, rawValues.get(r), rows.get(r), cellValues.get(r));
        }
    }

    /**
     * Binding converts the values of a column whose table column has another value handler (e.g. strings that are
     * LOBs or enums); their display strings are made again with that handler.
     */
    private void refreshDisplayOfRebound() {
        for (int i = 0; i < bindings.length; i++) {
            DBDAttributeBinding binding = bindings[i];
            if (binding.getValueHandler() == fetchHandlers[i] || unreadableColumns[i]) {
                continue;
            }
            for (int r = 0; r < rows.size(); r++) {
                Object value = rawValues.get(r)[i];
                rows.get(r)[i] = DBUtils.isNullValue(value)
                    ? ResultSetGrid.NULL_VALUE
                    : binding.getValueRenderer().getValueDisplayString(binding, value, DBDDisplayFormat.UI);
            }
        }
    }

    /**
     * @param context        context of the fetch, or null if it did not complete
     * @param editContext    context of an editable result, or null
     * @param readOnlyReason why the result is read-only, or null if it is editable
     * @param editingApplies the result is editable by what it is ({@link ResultSetEditModel#appliesEditing})
     * @param enumValues     allowed values of the ENUM columns of an editable result, or null
     * @param tableColumns   all columns of the table of an editable result, or empty
     */
    private void deliver(
        @Nullable DBCExecutionContext context,
        @Nullable DBCExecutionContext editContext,
        @Nullable String readOnlyReason,
        boolean editingApplies,
        @Nullable String[][] enumValues,
        @NotNull List<DBSEntityAttribute> tableColumns
    ) {
        if (delivered || bindings == null) {
            return;
        }
        delivered = true;
        String[] columns = new String[bindings.length];
        boolean[] numeric = new boolean[bindings.length];
        for (int i = 0; i < bindings.length; i++) {
            // The label (alias) as the SWT grid shows it; resultset.column.label.ignore makes the label the column name
            columns[i] = CommonUtils.isEmpty(bindings[i].getLabel()) ? bindings[i].getName() : bindings[i].getLabel();
            numeric[i] = bindings[i].getDataKind() == DBPDataKind.NUMERIC;
        }
        List<Object[]> values = new ArrayList<>(rawValues.size());
        for (Object[] raw : rawValues) {
            values.add(keepValues(raw));
        }
        boolean truncated = maxRows > 0 && rows.size() >= maxRows;
        // List.copyOf rejects null elements; rows without kept values have none
        ResultSetGrid.Data data = new ResultSetGrid.Data(columns, numeric, List.copyOf(rows), Collections.unmodifiableList(values),
            bindings, truncated);
        ResultSetEditModel editModel = editContext == null ? null
            : new ResultSetEditModel(editContext, dataContainer, bindings, unreadableColumns, lobColumns, rawValues, rows, enumValues, tableColumns);
        rawValues.clear();
        // A fetch that did not complete can't be read again whatever the connection does
        ResultSetSource.Blocker blocker = context == null ? new ResultSetSource.Blocker(EditorMessages.editor_grid_fetch_incomplete, false)
            : ResultSetSource.getRequeryBlocker(dataContainer, context);
        ResultSetSource source = new ResultSetSource(dataContainer, context, Math.max(maxRows, 0), blocker == null ? null : blocker.reason(),
            blocker != null && blocker.connection(), unreadableColumns.clone(), lobColumns.clone(), List.copyOf(cellValues));
        cellValues.clear();
        consumer.accept(new ResultSetGrid.Fetched(data, editModel, readOnlyReason, editingApplies, source, null));
    }

    /**
     * The values of a row kept for the XLSX export ({@link #isKeptValue}), or null if it has none.
     */
    @Nullable
    static Object[] keepValues(@NotNull Object[] raw) {
        Object[] kept = null;
        for (int i = 0; i < raw.length; i++) {
            if (isKeptValue(raw[i])) {
                if (kept == null) {
                    kept = new Object[raw.length];
                }
                kept[i] = raw[i];
            }
        }
        return kept;
    }
}
