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
import com.seizia.chromite.ext.mssql.model.data.SQLServerSQLVariantValueHandler;
import com.seizia.chromite.ext.oracle.model.OracleDataSource;
import com.seizia.chromite.ext.postgresql.model.data.PostgreStructValueHandler;
import com.seizia.chromite.ext.sqlite.model.data.SQLiteValueHandler;
import com.seizia.chromite.ui.swing.internal.EditorMessages;
import com.seizia.chromite.ui.swing.internal.ValueEditMessages;
import org.eclipse.osgi.util.NLS;
import org.jkiss.code.NotNull;
import org.jkiss.code.Nullable;
import org.jkiss.dbeaver.DBException;
import com.seizia.chromite.model.DBPDataKind;
import com.seizia.chromite.model.DBPDataSourceContainer;
import com.seizia.chromite.model.DBUtils;
import com.seizia.chromite.model.DBValueFormatting;
import com.seizia.chromite.model.data.DBDAttributeBinding;
import com.seizia.chromite.model.data.DBDCollection;
import com.seizia.chromite.model.data.DBDComplexValue;
import com.seizia.chromite.model.data.DBDContent;
import com.seizia.chromite.model.data.DBDContentCached;
import com.seizia.chromite.model.data.DBDDisplayFormat;
import com.seizia.chromite.model.data.DBDResultSetModel;
import com.seizia.chromite.model.data.DBDRowIdentifier;
import com.seizia.chromite.model.data.DBDValueDefaultGenerator;
import com.seizia.chromite.model.data.DBDValueRow;
import com.seizia.chromite.model.data.ResultSetValuePath;
import com.seizia.chromite.model.data.hints.DBDValueHintContext;
import com.seizia.chromite.model.exec.DBCException;
import com.seizia.chromite.model.exec.DBCExecutionContext;
import com.seizia.chromite.model.exec.DBCExecutionPurpose;
import com.seizia.chromite.model.exec.DBCSession;
import com.seizia.chromite.model.exec.DBExecUtils;
import com.seizia.chromite.model.gis.DBGeometry;
import com.seizia.chromite.model.impl.data.ResultSetHintContext;
import com.seizia.chromite.model.impl.jdbc.data.JDBCCollectionString;
import com.seizia.chromite.model.impl.jdbc.data.handlers.JDBCStructValueHandler;
import com.seizia.chromite.model.messages.ModelMessages;
import com.seizia.chromite.model.runtime.VoidProgressMonitor;
import com.seizia.chromite.model.struct.DBSDataContainer;
import com.seizia.chromite.model.struct.DBSDataManipulator;
import com.seizia.chromite.model.struct.DBSEntity;
import com.seizia.chromite.model.struct.DBSEntityAttribute;
import com.seizia.chromite.model.struct.DBSEntityConstraint;
import com.seizia.chromite.model.struct.DBSEntityReferrer;
import org.jkiss.utils.CommonUtils;

import java.sql.Types;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.BitSet;
import java.util.Collections;
import java.util.Deque;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Set;

/**
 * 편집할 수 있는 결과 집합 하나의 데이터와 바뀐 내용(SSMS "Edit Top 200 Rows", DataGrip 그리드 편집).
 *
 * 설계:
 * <ul>
 *     <li>모델 계층의 저장 엔진({@code DBDResultSetDataUpdater}, {@link ResultSetEditPersister})이 읽는 {@link DBDResultSetModel}을 구현한다.
 *     SWT의 {@code ResultSetModel}(UI 번들, SWT 색상 의존)을 옮기지 않고, 저장에 필요한 계약(열 바인딩, 행, 셀 값, 기본 행 식별자, 단일 원본 테이블)만
 *     같은 규칙으로 구현했다(swing-frontend.md "구현 현황 — G단계").</li>
 *     <li>행은 SWT {@code ResultSetRow}처럼 지금 값({@link Row#values}, 원래 값 객체)과 바뀐 셀의 처음 값({@link Row#originalValues})을 갖는다.
 *     저장 엔진은 UPDATE의 SET에 지금 값을, WHERE에 키 열의 처음 값을 쓴다. 화면은 표시 문자열({@link Row#display})만 그린다.</li>
 *     <li>편집할 수 있는지는 모델이 정한다({@link #getReadOnlyReason}): 연결 상태({@link DBExecUtils#getResultSetReadOnlyStatus}),
 *     단일 원본 테이블({@link DBExecUtils#detectSingleSourceTable}, 조인·식만 있는 결과는 없음), 완전한 기본 행 식별자(기본 키·고유 키),
 *     테이블의 데이터 변경 기능({@link DBSDataManipulator}). SWT의 {@code ResultSetViewer.isReadOnly}/{@code ResultSetModel.getReadOnlyStatus}와 같은 판단이며,
 *     SWT가 키가 없을 때 띄우는 가상 키 정의 대화상자({@code ValidateUniqueKeyUsageDialog}) 대신 읽기 전용으로 둔다.
 *     판단은 결과가 무엇인지(테이블, 키, 열, 데이터를 바꿀 수 있는 DB)와 연결이 지금 허락하는지(연결됨, 읽기 전용 아님, 데이터 편집 권한)
 *     두 부분이다. 오른쪽 클릭 메뉴는 앞의 것만으로 편집 명령을 보이므로({@link #appliesEditing}) 읽기 전용 연결에서 읽은 결과는 편집 명령이 꺼진 채 보인다.</li>
 *     <li>칸 안 편집은 글자(또는 불리언·ENUM 콤보, 날짜 선택)로 하므로 문자열·숫자·불리언·날짜 열과, SWT {@code StringValueManager}처럼
 *     글자로 고치는 {@code OBJECT} 열(PostgreSQL uuid·inet 등: 값 처리기가 글자로 값을 만듦)을 칸에서 편집한다({@link #isInlineEditable}).
 *     배열·구조체({@code ARRAY}·{@code STRUCT})는 수신기가 남긴 값 객체로 편집한다(글자는 값 처리기의 형식, 대화상자는
 *     {@link ResultSetValueDialogs}). 구조체는 PostgreSQL 복합 형식과 Oracle 객체 형식이다. 일반 JDBC 구조체 처리기는 읽어 온 구조체를 그대로
 *     바인딩해 바꾼 속성이 저장되지 않으므로, Oracle 객체 형식은 대화상자가 속성 값으로 새 구조체를 만들고 칸 글자로는 고치지 않는다
 *     ({@link #isDialogOnlyColumn}: 칸 편집기·붙여넣기·값 패널 글자는 막고, 편집하면 대화상자를 연다). Oracle 컬렉션(VARRAY, 중첩 테이블)도
 *     대화상자로만 고친다: 처리기가 글자로는 값을 만들지 않는다. 다른 일반 JDBC 구조체는 읽기 전용이다.
 *     그 밖의 값 객체({@code DBDValue})로 오는 열과 값을 읽지 못한 열은 읽기 전용이다.</li>
 *     <li>MySQL/MariaDB {@code SET} 열은 허용 값 여러 개를 확인란으로 고른다({@link #isMultiValueColumn}). ENUM 콤보와 같은 값 목록을 쓴다.</li>
 *     <li>LOB·이진 열(자료형 {@code CONTENT}: JSON, XML, CLOB, BLOB, {@code BINARY}: bytea 등, 그리고 드라이버가 LOB 값으로 준 문자열 열:
 *     MariaDB {@code LONGTEXT}·{@code JSON})은 값 전체를 바꾸는 방식으로만 편집한다(값 패널의 JSON·XML·글자 편집기, 파일에서 불러오기).
 *     수신기는 이 값 객체를 표시 문자열로 바꾸고 놓아 주므로 행에는 값이 없다(읽지 않은 값, {@link #hasValue}). 읽지 않은 칸은 원래 값을 모르므로
 *     "처음 값으로 돌아감" 판단을 하지 않고, 되돌리면 다시 읽지 않은 상태가 된다. 저장 엔진은 바뀐 열의 지금 값과 키 열만 쓰므로 읽지 않은 값이 문장에 들어가지 않는다.</li>
 *     <li>글자 → 값 변환은 열의 값 처리기({@code DBDValueHandler.getValueFromObject})로 한다(SWT {@code StringInlineEditor}와 같은 호출).</li>
 *     <li>편집 글자에 줄바꿈(LF, CR)이 있는 칸은 표와 레코드 보기의 칸 편집기가 아니라 값 패널에서 고친다({@link #hasLineBreak}). 칸 편집기는
 *     한 줄 {@code JTextField}이고, 그 문서는 LF를 공백으로 바꿔 받는다: 편집을 끝내면 아무것도 치지 않아도 바뀐 글자가 값이 되어 줄바꿈이
 *     공백으로 저장되었다. 값 패널의 글 칸은 줄바꿈을 그대로 둔다. 탭은 {@code JTextField}도 그대로 두므로 칸에서 고친다.</li>
 *     <li>실행 취소: SWT {@code ResultSetUndoRedoManager}처럼 칸 값 변경만 되돌린다(행 추가·삭제는 아님). 한 동작(붙여넣기, 위 행 값 복사 등)의 변경은
 *     한 묶음이다. 저장·취소하면 기록을 지운다.</li>
 *     <li>편집 메서드는 EDT에서 부른다. 저장 중({@link #isSaving})에는 화면이 편집을 막으므로 저장 Job이 행을 읽는 동안 바뀌지 않는다.</li>
 * </ul>
 *
 * 변경 이력:
 * - 2026-11-06 G단계: 최초 작성 (docs/chromite/swing-frontend.md "구현 현황 — G단계")
 * - 2026-11-06 화면 문구를 EditorMessages로 옮김(OS 언어를 따름)
 * - 2026-11-07 오류 문구를 {@link ErrorText}로 만듦(클래스 이름이 화면에 나오지 않게, docs/chromite/swing-frontend.md "오류 문구")
 * - 2026-11-08 LOB 열 편집(읽지 않은 값), ENUM 값, 실행 취소·다시 실행, 행 복제, 위·아래 행 값 복사, 칸 되돌리기, 기본값으로
 *   (docs/chromite/swing-grid-editing.md)
 * - 2026-11-08 {@code OBJECT}·배열·구조체 열 편집, SET 열(여러 값) (docs/chromite/swing-value-editors.md)
 * - 2026-11-16 편집할 수 있는지를 결과의 종류({@link #appliesEditing})와 연결의 지금 상태로 나눔, 결과 뷰어가 쓰는 열 판단
 *   ({@link #isWholeValueColumn}, {@link #isTextContentColumn(DBDAttributeBinding)}, {@link #isFeatureSupported})을 패키지에 엶
 *   (앱 변경 #137, docs/chromite/context-menus.md "결과 그리드")
 * - 2026-12-15 열을 고칠 수 있는지를 메타데이터 패널에 엶({@link #isColumnEditable}, 앱 변경 401, docs/chromite/swing-grid-navigation.md "메타데이터 패널")
 * - 2026-12-15 Oracle 객체 형식 열을 값 대화상자로만 편집({@link #isDialogOnlyColumn}, 앱 변경 414 P11, docs/chromite/swing-value-editors.md)
 * - 2026-12-17 Oracle 컬렉션 열도 값 대화상자로만 편집({@link #isOracleCollectionColumn}): 글자는 요소 하나짜리 문자열 컬렉션이 되어
 *   잘못된 값이 저장될 수 있었다 (결함 432, docs/chromite/swing-value-editors.md)
 * - 2026-12-19 {@link #hasLineBreak}: 줄바꿈이 있는 칸은 값 패널에서 고친다. 칸 편집기가 LF를 공백으로 바꿔 저장했다
 *   (결함 462, docs/chromite/swing-grid-editing.md "줄바꿈이 있는 값")
 * - 2026-12-26 테이블이 데이터 변경을 받는지를 고유 키보다 먼저 봄. 키가 없고 변경도 받지 않는 테이블(집계한 Oracle 구체화된 뷰)에
 *   가상 키를 정하라고 했다 (작업 760, docs/chromite/oracle-materialized-view-names.md)
 * - 2026-12-28 키는 있지만 그 열을 읽지 못해 읽기 전용이면 그 키의 이름을 까닭에 적음 (작업 964, docs/chromite/generic-keys.md)
 * - 2026-12-28 {@link #getReadOnlyReason}: 앱이 읽지 못한 쿼리의 결과는 읽기 전용인 이유를 그렇게 말함. "테이블 열 없음"이라고 했다
 *   (작업 1021, docs/chromite/swing-grid-editing.md "결과 열이 어느 테이블의 열인지")
 * - 2026-12-28 행 복제와 위·아래 행 값 복사가 메모리에 다 있는 LOB와 기하도 복사함({@link ReceivedValues}). 복사하지 못한 칸은 값을 넣을 때까지
 *   표시해 두고({@link Row#isNotCopied}) 저장할 때 알림. 그 칸이 말없이 값 없이 저장되었다 (작업 975, docs/chromite/swing-grid-editing.md
 *   "복사하지 못한 값")
 * - 2026-12-28 {@link #toDisplay}: 이진 값으로 읽은 열의 바이트를 저장하거나 복제한 뒤에도 처음 읽을 때처럼 보임. 형식 없는 SQLite 열의 0xFF가
 *   다른 글자로 바뀌어 보였다 (작업 1014, docs/chromite/sqlite-untyped-columns.md "격자의 이진 값 칸")
 * - 2026-12-28 행을 읽을 때 테이블에 있던 열을 기억함({@link #getTableColumns}) (작업 1127, docs/chromite/swing-grid-editing.md "읽은 뒤 바뀐 열")
 * - 2026-12-29 새 행의 NULL이 넣거나 복사한 값인지 아직 값이 없는 칸인지 나눔({@link Row#isGiven}) (작업 1194, 같은 문서 "새 행의 NULL")
 * - 2026-12-29 앞부분만 보이는 값은 글로 고치지 않음({@link #isInlineEditable}): 나머지를 잃었다
 *   (작업 1209, docs/chromite/swing-data-transfer.md "잘린 글")
 * - 2026-12-29 요소가 어디서 나뉘는지 확실하지 않은 배열의 글을 칠 때 바로 거절함({@link #parseObject}). 저장할 때에야 알았다.
 *   값이 없는 칸의 배열 대화상자는 빈 배열로 엶({@link #makeEmptyArray}) (작업 1260, docs/chromite/array-text.md)
 * - 2026-12-29 SQL이 다른 열로 읽을 이름의 열은 읽기 전용인 까닭을 말함({@link #getCellReadOnlyText})
 *   (작업 979, docs/chromite/generic-keys.md "이름이 따옴표째인 열")
 * - 2026-12-29 형식 없는 SQLite 열에서 숫자가 든 칸에 친 수는 숫자로 둠({@link #setTypedValue}): 글이 되었다 (작업 918,
 *   docs/chromite/sqlite-untyped-columns.md "친 글과 숫자")
 * - 2026-12-29 SQL Server sql_variant에서 이진 값이 든 칸에 넣은 {@code 0x…}는 이진 값으로, 수·날짜·시각·참거짓이 든 칸에 넣은 그 종류의 글은 그
 *   종류로 둠({@link #setTypedValue}): 말없이 nvarchar가 되었다 (작업 1254, docs/chromite/swing-data-transfer.md "sql_variant의 값")
 * - 2026-12-29 그 이진 값의 편집은 {@code 0x…}로 시작함({@link #getEditText}). 이진 값을 바이트로 비교해 같은 값을 넣으면 바뀐 칸이 되지 않음
 *   ({@link #setContent}): 같은 값의 UPDATE를 보냈다 (작업 1254, docs/chromite/swing-grid-editing.md "붙여넣기")
 */
final class ResultSetEditModel implements DBDResultSetModel {

    private static final Log log = Log.getLog(ResultSetEditModel.class);

    enum RowState {
        NORMAL,
        ADDED,
        REMOVED
    }

    /**
     * One row: its current values and display strings, and the first values of the cells changed since the last save.
     */
    static final class Row implements DBDValueRow {
        private final int rowNumber;
        @NotNull
        Object[] values;
        @NotNull
        Object[] display;
        @NotNull
        RowState state;
        /**
         * Column index to the value before the first change (existing rows), or to null for a cell set in a new row.
         */
        final Map<Integer, Object> originalValues = new LinkedHashMap<>();
        private final Map<Integer, Object> originalDisplay = new HashMap<>();
        /**
         * LOB and geometry cells whose value the row holds (set in the grid or copied, possibly saved since); the others
         * were not read.
         */
        private final BitSet knownContent = new BitSet();
        /**
         * Changed LOB cells whose value before the change was not read.
         */
        final BitSet unknownOriginal = new BitSet();
        /**
         * Cells of a copied row whose value could not be copied.
         */
        private final BitSet notCopied = new BitSet();
        /**
         * Cells of a copied row whose value is the NULL of the row it was copied from.
         */
        private final BitSet copiedNulls = new BitSet();

        Row(int rowNumber, @NotNull Object[] values, @NotNull Object[] display, @NotNull RowState state) {
            this.rowNumber = rowNumber;
            this.values = values;
            this.display = display;
            this.state = state;
        }

        @Override
        public int getRowNumber() {
            return rowNumber;
        }

        @NotNull
        @Override
        public Object[] getValues() {
            return values;
        }

        boolean isChanged() {
            return !originalValues.isEmpty();
        }

        boolean isCellChanged(int column) {
            return originalValues.containsKey(column);
        }

        /**
         * Whether the cell of a copied row still lacks the value it was copied from: a value set since, also NULL, ends it.
         */
        boolean isNotCopied(int column) {
            return notCopied.get(column) && !isCellChanged(column);
        }

        /**
         * Whether the cell of a new row has a value, which may be NULL: one was set or copied. The database fills the others.
         */
        boolean isGiven(int column) {
            return !DBUtils.isNullValue(values[column]) || isCellChanged(column) || copiedNulls.get(column);
        }

        /**
         * Restores the first values of the changed cells.
         */
        void revert() {
            for (Integer column : new ArrayList<>(originalValues.keySet())) {
                revertCell(column);
            }
        }

        /**
         * Restores the first value of a changed cell; a LOB cell that was not read is not read again.
         *
         * @return whether the cell was changed
         */
        boolean revertCell(int column) {
            if (!originalValues.containsKey(column)) {
                return false;
            }
            values[column] = originalValues.remove(column);
            display[column] = originalDisplay.remove(column);
            if (unknownOriginal.get(column)) {
                unknownOriginal.clear(column);
                knownContent.clear(column);
            }
            return true;
        }

        void clearChanges() {
            originalValues.clear();
            originalDisplay.clear();
            unknownOriginal.clear();
            notCopied.clear();
            copiedNulls.clear();
        }
    }

    /**
     * The values of cells the rows don't hold ({@link #hasValue}), as they were read for the result viewer.
     */
    @FunctionalInterface
    interface ReceivedValues {
        /**
         * The whole value of a cell, which the caller does not change, or null when only the database has all of it.
         */
        @Nullable
        Object getValue(int rowIndex, int column);
    }

    /**
     * One cell change for undo and redo: the cell's state before and after it.
     *
     * @param changedBefore whether the cell was changed before (otherwise undo restores the read value)
     * @param changedAfter  whether the cell is changed after (false: the change was a reset to the read value)
     */
    private record CellChange(
        @NotNull Row row,
        int column,
        boolean changedBefore,
        @Nullable Object before,
        boolean changedAfter,
        @Nullable Object after
    ) {
    }

    /**
     * Undo steps kept (SWT {@code ResultSetPreferences.DEFAULT_EDIT_UNDO_LEVEL}).
     */
    private static final int UNDO_LIMIT = 200;

    private final DBCExecutionContext executionContext;
    private final DBSDataContainer dataContainer;
    private final DBDAttributeBinding[] bindings;
    private final List<DBDAttributeBinding> visibleBindings;
    private final DBSEntity singleSource;
    private final List<DBSEntityAttribute> tableColumns;
    private final boolean[] editableColumns;
    private final boolean[] contentColumns;
    /**
     * Editable columns that take a value of their dialog only, not text ({@link #isDialogOnlyColumn}).
     */
    private final boolean[] dialogOnlyColumns;
    /**
     * Columns whose fetched values the rows don't hold (value objects such as LOBs, released by the receiver, or read
     * errors).
     */
    private final boolean[] unreadColumns;
    private final boolean[] lobColumns;
    private final String[][] enumValues;
    private final boolean[] multiValueColumns;
    private final boolean insertSupported;
    private final boolean deleteSupported;
    private final List<Row> rows = new ArrayList<>();
    private final ResultSetHintContext hintContext;
    private final Deque<List<CellChange>> undoSteps = new ArrayDeque<>();
    private final Deque<List<CellChange>> redoSteps = new ArrayDeque<>();
    @Nullable
    private List<CellChange> openStep;
    private boolean undoing;
    private int nextRowNumber;
    private volatile boolean saving;

    /**
     * @param unreadableColumns columns whose values are not kept: value objects (LOBs etc.) or read errors
     * @param values            original values of the fetched rows (null where the column is unreadable)
     * @param display           display strings of the fetched rows
     * @param lobColumns        columns whose fetched values were LOB value objects ({@code DBDContent}), even when the
     *                          column's table handler is a string handler (MySQL/MariaDB {@code TEXT}, {@code JSON})
     * @param enumValues        allowed values of ENUM columns, by column ({@link ResultSetEnumValues}), or null
     * @param tableColumns      all columns of the table when the rows were read ({@link #getTableColumns})
     */
    ResultSetEditModel(
        @NotNull DBCExecutionContext executionContext,
        @NotNull DBSDataContainer dataContainer,
        @NotNull DBDAttributeBinding[] bindings,
        @NotNull boolean[] unreadableColumns,
        @NotNull boolean[] lobColumns,
        @NotNull List<Object[]> values,
        @NotNull List<Object[]> display,
        @Nullable String[][] enumValues,
        @NotNull List<DBSEntityAttribute> tableColumns
    ) {
        this.executionContext = executionContext;
        this.dataContainer = dataContainer;
        this.bindings = bindings;
        this.visibleBindings = List.of(bindings);
        this.singleSource = DBExecUtils.detectSingleSourceTable(bindings);
        this.tableColumns = tableColumns;
        this.editableColumns = new boolean[bindings.length];
        this.contentColumns = new boolean[bindings.length];
        this.dialogOnlyColumns = new boolean[bindings.length];
        this.unreadColumns = new boolean[bindings.length];
        this.lobColumns = lobColumns.clone();
        this.enumValues = enumValues != null && enumValues.length == bindings.length ? enumValues : new String[bindings.length][];
        this.multiValueColumns = new boolean[bindings.length];
        for (int i = 0; i < bindings.length; i++) {
            multiValueColumns[i] = this.enumValues[i] != null && ResultSetEnumValues.isMultiple(bindings[i]);
            editableColumns[i] = isEditableColumn(bindings[i], singleSource, unreadableColumns[i], lobColumns[i]);
            contentColumns[i] = editableColumns[i] && isWholeValueColumn(bindings[i], lobColumns[i]);
            dialogOnlyColumns[i] = editableColumns[i] && !contentColumns[i] && (isRebuiltStructColumn(bindings[i]) || isOracleCollectionColumn(bindings[i]));
            unreadColumns[i] = unreadableColumns[i];
        }
        this.insertSupported = isFeatureSupported(singleSource, DBSDataManipulator.FEATURE_DATA_INSERT);
        this.deleteSupported = isFeatureSupported(singleSource, DBSDataManipulator.FEATURE_DATA_DELETE);
        for (int i = 0; i < values.size(); i++) {
            // Own copies: the fetched display rows stay as they were (the grid snapshot for read-only use)
            rows.add(new Row(nextRowNumber++, values.get(i).clone(), display.get(i).clone(), RowState.NORMAL));
        }
        this.hintContext = new ResultSetHintContext(() -> dataContainer, this::getSingleSource);
    }

    /**
     * Decides whether a fetched result can be edited, by the rules of the SWT result set viewer.
     *
     * @param lobColumns columns whose fetched values were LOB value objects
     * @param bindError  error of binding the columns to table metadata, if any
     * @return null if it can be edited, otherwise a short reason shown in the grid ("read-only: …")
     */
    @Nullable
    static String getReadOnlyReason(
        @NotNull DBCExecutionContext executionContext,
        @NotNull DBDAttributeBinding[] bindings,
        @NotNull boolean[] unreadableColumns,
        @NotNull boolean[] lobColumns,
        @Nullable Throwable bindError
    ) {
        DBPDataSourceContainer container = executionContext.getDataSource().getContainer();
        String containerStatus = DBExecUtils.getResultSetReadOnlyStatus(container);
        if (containerStatus != null) {
            return containerStatus;
        }
        if (DBExecUtils.isResultSetReadOnly(executionContext)) {
            return EditorMessages.editor_grid_reason_no_connection;
        }
        return getResultReadOnlyReason(bindings, unreadableColumns, lobColumns, bindError);
    }

    /**
     * Whether a result is editable by what it is (its table, key and columns, and a database whose data can be changed),
     * also when the connection did not allow edits when it was read (closed, read-only, data editing not permitted): its
     * grid shows the edit commands disabled then (docs/chromite/context-menus.md "결과 그리드").
     */
    static boolean appliesEditing(
        @NotNull DBCExecutionContext executionContext,
        @NotNull DBDAttributeBinding[] bindings,
        @NotNull boolean[] unreadableColumns,
        @NotNull boolean[] lobColumns,
        @Nullable Throwable bindError
    ) {
        return !executionContext.getDataSource().getInfo().isReadOnlyData()
            && getResultReadOnlyReason(bindings, unreadableColumns, lobColumns, bindError) == null;
    }

    /**
     * Why the columns of a result can't be edited whatever the connection allows, or null.
     */
    @Nullable
    private static String getResultReadOnlyReason(
        @NotNull DBDAttributeBinding[] bindings,
        @NotNull boolean[] unreadableColumns,
        @NotNull boolean[] lobColumns,
        @Nullable Throwable bindError
    ) {
        if (bindError != null) {
            return NLS.bind(EditorMessages.editor_grid_reason_metadata, ErrorText.describeLine(bindError));
        }
        DBSEntity source = DBExecUtils.detectSingleSourceTable(bindings);
        if (source == null) {
            for (DBDAttributeBinding binding : bindings) {
                if (binding.getRowIdentifier() != null) {
                    return EditorMessages.editor_grid_reason_several_tables;
                }
                if (ModelMessages.result_query_not_analyzed.equals(binding.getRowIdentifierStatus())) {
                    return ModelMessages.result_query_not_analyzed;
                }
            }
            return EditorMessages.editor_grid_reason_no_table_columns;
        }
        // Before the key: a virtual key would not make this table editable
        if (!isFeatureSupported(source, DBSDataManipulator.FEATURE_DATA_UPDATE)) {
            return EditorMessages.editor_grid_reason_no_data_changes;
        }
        DBDRowIdentifier identifier = findDefaultRowIdentifier(bindings);
        if (identifier == null || identifier.isIncomplete() || !identifier.isValidIdentifier()) {
            String unreadKey = findUnreadKey(source);
            return unreadKey == null
                ? EditorMessages.editor_grid_reason_no_unique_key
                : NLS.bind(EditorMessages.editor_grid_reason_key_columns, EditorMessages.editor_grid_reason_no_unique_key, unreadKey);
        }
        for (DBDAttributeBinding keyAttribute : identifier.getAttributes()) {
            int position = keyAttribute.getOrdinalPosition();
            if (position < 0 || position >= unreadableColumns.length || unreadableColumns[position]) {
                return EditorMessages.editor_grid_reason_key_unreadable;
            }
            // A key that the user chose
            String writeRefusal = DBExecUtils.getWriteRefusal(keyAttribute);
            if (writeRefusal != null) {
                return writeRefusal;
            }
        }
        for (int i = 0; i < bindings.length; i++) {
            if (isEditableColumn(bindings[i], source, unreadableColumns[i], lobColumns[i])) {
                return null;
            }
        }
        return EditorMessages.editor_grid_reason_no_editable_columns;
    }

    /**
     * Whether a read-only reason is that the table has no key to identify a row by, so that a virtual key would help.
     */
    static boolean isNoKeyReason(@Nullable String reason) {
        return reason != null && reason.startsWith(EditorMessages.editor_grid_reason_no_unique_key);
    }

    /**
     * The name of a key that the table has but whose columns were not read (a key read from the database has columns),
     * or null.
     */
    @Nullable
    private static String findUnreadKey(@NotNull DBSEntity source) {
        VoidProgressMonitor monitor = new VoidProgressMonitor();
        try {
            for (DBSEntityConstraint constraint : CommonUtils.safeCollection(source.getConstraints(monitor))) {
                if (constraint.isPersisted() && constraint.getConstraintType().isUnique() && constraint instanceof DBSEntityReferrer key
                    && CommonUtils.isEmpty(key.getAttributeReferences(monitor))) {
                    return constraint.getName();
                }
            }
        } catch (DBException e) {
            log.debug("Error reading table constraints", e);
        }
        return null;
    }

    /**
     * A column of the source table that the model can update ({@link DBExecUtils#isAttributeReadOnly}) and that is
     * edited as text (also {@code OBJECT} columns, as SWT's string editor, and arrays and composites whose values the
     * receiver kept), or a LOB or binary column, edited as a whole value (LOB values are not kept, so it may be
     * "unreadable").
     */
    private static boolean isEditableColumn(@NotNull DBDAttributeBinding binding, @Nullable DBSEntity source, boolean unreadable, boolean lob) {
        if (source == null || binding.isPseudoAttribute() || DBExecUtils.isAttributeReadOnly(binding, true)) {
            return false;
        }
        DBDRowIdentifier identifier = binding.getRowIdentifier();
        if (identifier == null || identifier.getEntity() != source) {
            return false;
        }
        if (isWholeValueColumn(binding, lob)) {
            return true;
        }
        DBPDataKind dataKind = binding.getDataKind();
        return !unreadable && switch (dataKind) {
            case STRING, NUMERIC, BOOLEAN, DATETIME, OBJECT, ARRAY -> true;
            // PostgreSQL's handler writes the attribute values; an Oracle object is written as a new structure made of
            // its attribute values in its dialog (isRebuiltStructColumn). Other generic JDBC composites bind the struct
            // they were fetched as (JDBCComposite.getStructValue), so changed attributes would not be saved
            case STRUCT -> isWrittenStructColumn(binding);
            default -> false;
        };
    }

    /**
     * A structure column whose changed attributes the grid can save: PostgreSQL composite types and Oracle object types.
     */
    static boolean isWrittenStructColumn(@NotNull DBDAttributeBinding binding) {
        return binding.getValueHandler() instanceof PostgreStructValueHandler || isRebuiltStructColumn(binding);
    }

    /**
     * An Oracle object type column: the generic JDBC structure handler binds a structure made of the attribute values
     * when the value holds no fetched structure ({@code JDBCComposite.getStructValue}, {@code Connection.createStruct}).
     * The value dialog makes such a value ({@link ResultSetValueDialogs}); text can't (the handler makes an unknown
     * composite of it). Only Oracle, where this path is checked; other generic structures stay read-only. Oracle object
     * columns get the Oracle handler, a generic structure handler that converts nested collections and objects.
     */
    private static boolean isRebuiltStructColumn(@NotNull DBDAttributeBinding binding) {
        return binding.getDataKind() == DBPDataKind.STRUCT && binding.getDataSource() instanceof OracleDataSource
            && binding.getValueHandler() instanceof JDBCStructValueHandler;
    }

    /**
     * An Oracle collection column (VARRAY, nested table): its handler makes no value of text, so it is edited in the
     * array dialog only.
     */
    private static boolean isOracleCollectionColumn(@NotNull DBDAttributeBinding binding) {
        return binding.getDataKind() == DBPDataKind.ARRAY && binding.getDataSource() instanceof OracleDataSource;
    }

    static boolean isFeatureSupported(@Nullable DBSEntity source, @NotNull String feature) {
        return source instanceof DBSDataManipulator manipulator && manipulator.isFeatureSupported(feature);
    }

    @Nullable
    private static DBDRowIdentifier findDefaultRowIdentifier(@NotNull DBDAttributeBinding[] bindings) {
        // The first identifier in column order, as ResultSetModel.getDefaultRowIdentifier
        for (DBDAttributeBinding binding : bindings) {
            DBDRowIdentifier identifier = binding.getRowIdentifier();
            if (identifier != null) {
                return identifier;
            }
        }
        return null;
    }

    //////////////////////////////////////////////////////////
    // DBDResultSetModel

    @NotNull
    @Override
    public DBDAttributeBinding[] getAttributes() {
        return bindings;
    }

    @NotNull
    @Override
    public List<DBDAttributeBinding> getVisibleAttributes() {
        return visibleBindings;
    }

    @NotNull
    @Override
    public List<Row> getAllRows() {
        return Collections.unmodifiableList(rows);
    }

    @Nullable
    @Override
    public DBDRowIdentifier getDefaultRowIdentifier() {
        return findDefaultRowIdentifier(bindings);
    }

    @Nullable
    @Override
    public Object getCellValue(
        @NotNull DBDAttributeBinding attribute,
        @NotNull DBDValueRow row,
        @Nullable int[] rowIndexes,
        @Nullable ResultSetValuePath valuePath,
        boolean retrieveDeepestCollectionElement
    ) {
        if (valuePath != null) {
            return DBUtils.getRowValueByPath(row, valuePath);
        }
        return DBUtils.getAttributeValue(attribute, bindings, row.getValues(), rowIndexes, retrieveDeepestCollectionElement);
    }

    @Nullable
    @Override
    public Object getCellValue(@NotNull DBDAttributeBinding attribute, @NotNull DBDValueRow row) {
        return getCellValue(attribute, row, null, null, false);
    }

    @NotNull
    @Override
    public DBDValueHintContext getHintContext() {
        return hintContext;
    }

    @Nullable
    @Override
    public String getReadOnlyStatus(@Nullable DBPDataSourceContainer dataSourceContainer) {
        if (saving) {
            return EditorMessages.editor_grid_update_in_progress;
        }
        return DBExecUtils.getResultSetReadOnlyStatus(dataSourceContainer);
    }

    @Nullable
    @Override
    public DBSEntity getSingleSource() {
        return singleSource;
    }

    /**
     * All columns that the single source had in the model when the rows were read, also those that are not in the result:
     * the save finds out with them whether a name is another column's now. Empty if they couldn't be read.
     */
    @NotNull
    List<DBSEntityAttribute> getTableColumns() {
        return tableColumns;
    }

    //////////////////////////////////////////////////////////
    // Grid access and editing (EDT)

    @NotNull
    DBCExecutionContext getExecutionContext() {
        return executionContext;
    }

    @NotNull
    DBSDataContainer getDataContainer() {
        return dataContainer;
    }

    int getRowCount() {
        return rows.size();
    }

    @NotNull
    Row getRow(int index) {
        return rows.get(index);
    }

    boolean isSaving() {
        return saving;
    }

    void setSaving(boolean saving) {
        this.saving = saving;
    }

    boolean isInsertSupported() {
        return insertSupported;
    }

    boolean isDeleteSupported() {
        return deleteSupported;
    }

    boolean isCellEditable(int rowIndex, int column) {
        return !saving && editableColumns[column] && rows.get(rowIndex).state != RowState.REMOVED;
    }

    /**
     * What to tell about a cell of the column that can't be edited.
     */
    @NotNull
    String getCellReadOnlyText(int column) {
        return CommonUtils.notNull(getWriteRefusal(column), EditorMessages.editor_grid_cell_read_only);
    }

    /**
     * Why the column can't be written whatever its table and key are ({@link DBExecUtils#getWriteRefusal}), or null.
     */
    @Nullable
    String getWriteRefusal(int column) {
        return DBExecUtils.getWriteRefusal(bindings[column]);
    }

    /**
     * Whether the grid edits the column at all (its cells, whatever their row), for the metadata panel.
     */
    boolean isColumnEditable(int column) {
        return editableColumns[column];
    }

    /**
     * LOBs ({@link DBPDataKind#CONTENT}: JSON, XML, CLOB, BLOB), binary values ({@link DBPDataKind#BINARY}: bytea,
     * varbinary) and string columns that the driver delivered as LOB values (MySQL/MariaDB {@code LONGTEXT}, which is
     * also MariaDB's {@code JSON}; after binding, the table column's handler may be a string handler): edited as a whole
     * value, not as text in the grid.
     *
     * @param lob the fetched values of the column were LOB value objects
     */
    static boolean isWholeValueColumn(@NotNull DBDAttributeBinding binding, boolean lob) {
        Class<?> valueType = getValueType(binding);
        if (DBGeometry.class.isAssignableFrom(valueType)) {
            // Geometries (some drivers report binary columns) stay read-only: the spatial view shows them
            return false;
        }
        DBPDataKind dataKind = binding.getDataKind();
        return lob || dataKind == DBPDataKind.CONTENT || dataKind == DBPDataKind.BINARY || DBDContent.class.isAssignableFrom(valueType);
    }

    /**
     * The class of the column's values, Object when the column (SQLite) or its handler takes values of any class.
     */
    @NotNull
    private static Class<?> getValueType(@NotNull DBDAttributeBinding binding) {
        try {
            return binding.getValueHandler().getValueObjectType(binding);
        } catch (Exception e) {
            return Object.class;
        }
    }

    /**
     * Whether the column takes text and bytes alike (a SQLite column without a type).
     */
    boolean isAnyValueColumn(int column) {
        return getValueType(bindings[column]) == Object.class;
    }

    /**
     * Whether each value of the column has a type of its own, which the server keeps (SQL Server sql_variant).
     */
    static boolean isVariantColumn(@NotNull DBDAttributeBinding binding) {
        return binding.getValueHandler() instanceof SQLServerSQLVariantValueHandler;
    }

    /**
     * An editable cell that is edited in the grid (text, boolean or ENUM combo, date picker); LOB cells are edited in
     * the value panel or from a file.
     */
    boolean isInlineEditable(int rowIndex, int column) {
        return isCellEditable(rowIndex, column) && !contentColumns[column] && !dialogOnlyColumns[column]
            // The rest of the value would be lost
            && !DBValueFormatting.isDisplayedInPart(rows.get(rowIndex).values[column]);
    }

    /**
     * An editable cell whose value dialog may change it: an inline editable cell, or one of a column edited in its
     * dialog only ({@link #isDialogOnlyColumn}).
     */
    boolean isDialogEditable(int rowIndex, int column) {
        return isCellEditable(rowIndex, column) && !contentColumns[column];
    }

    /**
     * A column whose values are made in the value dialog only (Oracle object and collection types): text is not a value
     * of it.
     */
    boolean isDialogOnlyColumn(int column) {
        return dialogOnlyColumns[column];
    }

    /**
     * An editable LOB or binary column ({@link #isWholeValueColumn}).
     */
    boolean isContentColumn(int column) {
        return contentColumns[column];
    }

    /**
     * Whether a LOB column holds text (JSON, XML, CLOB…) rather than bytes, by its type: values are made from strings
     * then, and files are read and written as text.
     */
    boolean isTextContentColumn(int column) {
        return isTextContentColumn(bindings[column]);
    }

    /**
     * {@link #isTextContentColumn(int)} of a column of any result (the result viewer's hex command, also without an edit
     * model).
     */
    static boolean isTextContentColumn(@NotNull DBDAttributeBinding binding) {
        switch (binding.getTypeID()) {
            case Types.CHAR, Types.NCHAR, Types.VARCHAR, Types.NVARCHAR, Types.LONGVARCHAR, Types.LONGNVARCHAR,
                 Types.CLOB, Types.NCLOB, Types.SQLXML -> {
                return true;
            }
            default -> {
                String typeName = CommonUtils.notEmpty(binding.getTypeName()).toLowerCase(Locale.ROOT);
                return typeName.contains("json") || typeName.contains("xml") || typeName.contains("text") //$NON-NLS-1$ //$NON-NLS-2$ //$NON-NLS-3$
                    || typeName.contains("clob"); //$NON-NLS-1$
            }
        }
    }

    /**
     * Whether the row holds the cell's value: false for a LOB cell that was not read and not set since (the result
     * viewer keeps its content for the value panel).
     */
    boolean hasValue(int rowIndex, int column) {
        return !isUnread(rows.get(rowIndex), column);
    }

    private boolean isUnread(@NotNull Row row, int column) {
        return unreadColumns[column] && row.state != RowState.ADDED && !row.knownContent.get(column);
    }

    /**
     * The allowed values of an ENUM column, or null.
     */
    @Nullable
    String[] getEnumValues(int column) {
        return enumValues[column];
    }

    @NotNull
    String[][] getEnumValues() {
        return enumValues;
    }

    /**
     * A column that holds several of its allowed values ({@link #getEnumValues}) at once: MySQL/MariaDB {@code SET}.
     */
    boolean isMultiValueColumn(int column) {
        return multiValueColumns[column];
    }

    @NotNull
    boolean[] getLobColumns() {
        return lobColumns.clone();
    }

    /**
     * Pending changes, counted as SWT counts them: one per new or deleted row, one per changed cell of other rows.
     */
    int getChangeCount() {
        int count = 0;
        for (Row row : rows) {
            if (row.state != RowState.NORMAL) {
                count++;
            } else {
                count += row.originalValues.size();
            }
        }
        return count;
    }

    boolean isDirty() {
        return getChangeCount() > 0;
    }

    /**
     * The text a cell editor starts with: the value in the editable format of its handler, empty for NULL. The bytes of a
     * sql_variant in the form that {@link #setTypedValue} reads as bytes: the digits alone are a text there.
     */
    @NotNull
    String getEditText(int rowIndex, int column) {
        Object value = rows.get(rowIndex).values[column];
        if (DBUtils.isNullValue(value)) {
            return "";
        }
        DBDAttributeBinding binding = bindings[column];
        if (value instanceof byte[] bytes && isVariantColumn(binding)) {
            return ResultSetExport.getBinaryText(bytes, bytes.length);
        }
        return binding.getValueHandler().getValueDisplayString(binding, value, DBDDisplayFormat.EDIT);
    }

    /**
     * Whether an edit text ({@link #getEditText}) holds a line break (LF or CR). The grid and the record view edit such a
     * value in the value panel: their one-line cell editor is a {@code JTextField}, whose document turns each line feed
     * into a space, so ending the edit would change the value even when nothing was typed.
     */
    static boolean hasLineBreak(@NotNull String text) {
        return text.indexOf('\n') >= 0 || text.indexOf('\r') >= 0;
    }

    /**
     * Converts the text of a cell editor to a value of the column ({@code DBDValueHandler.getValueFromObject}, as the
     * SWT inline text editor). The session is a utility session of the result's context, as in SWT.
     *
     * @throws DBCException the text is not a valid value of the column (e.g. not a number)
     */
    @Nullable
    Object parseValue(int column, @NotNull String text) throws DBCException {
        return parseObject(column, text);
    }

    /**
     * Converts an editor's value (text, a boolean, a date of the date picker, the bytes or text of a file) to a value
     * of the column with its handler.
     *
     * @throws DBCException not a valid value of the column
     */
    @Nullable
    Object parseObject(int column, @Nullable Object object) throws DBCException {
        DBDAttributeBinding binding = bindings[column];
        if (dialogOnlyColumns[column] && object != null && !(object instanceof DBDComplexValue)) {
            // Pasted or typed text would become a composite the database can't take, or a collection of one string
            throw new DBCException(binding.getDataKind() == DBPDataKind.ARRAY
                ? ValueEditMessages.valueedit_collection_dialog_only : ValueEditMessages.valueedit_struct_dialog_only);
        }
        Object value = makeValue(binding, object);
        if (object instanceof String && value instanceof JDBCCollectionString array && !array.isCertain()) {
            throw new DBCException(ValueEditMessages.valueedit_array_text_uncertain);
        }
        return value;
    }

    /**
     * An array without elements for the value editor of a cell that holds no value object.
     */
    @Nullable
    Object makeEmptyArray(int column) throws DBCException {
        Object value = makeValue(bindings[column], "{}"); //$NON-NLS-1$
        if (value instanceof JDBCCollectionString array) {
            // A handler that reads no array text takes it as one element
            DBDCollection empty = (DBDCollection) array.cloneValue(new VoidProgressMonitor());
            empty.setContents(new Object[0]);
            return empty;
        }
        return value;
    }

    @Nullable
    private Object makeValue(@NotNull DBDAttributeBinding binding, @Nullable Object object) throws DBCException {
        try (DBCSession session = executionContext.openSession(new VoidProgressMonitor(), DBCExecutionPurpose.UTIL, "Make cell value from editor")) {
            return binding.getValueHandler().getValueFromObject(session, binding, object, false, true);
        }
    }

    /**
     * {@link #setTypedValue} for a cell of any column, also a LOB or binary one. The bytes that the cell was read with are no
     * change, although the row does not hold them.
     *
     * @param read the value of the cell as the result viewer has it
     */
    void setContent(int rowIndex, int column, @Nullable Object value, @Nullable Object read) {
        if (isUnread(rows.get(rowIndex), column) && read instanceof ResultSetCellContent content
            && value instanceof DBDContentCached cached && cached.getCachedValue() instanceof byte[] bytes
            && Arrays.equals(bytes, content.getBytesInMemory())
        ) {
            return;
        }
        setTypedValue(rowIndex, column, value);
    }

    /**
     * Sets a cell from a text that was typed, pasted or replaced. A value copied from another cell keeps its kind and goes
     * to {@link #setValue} directly.
     */
    void setTypedValue(int rowIndex, int column, @Nullable Object value) {
        Row row = rows.get(rowIndex);
        Object read = row.originalValues.containsKey(column) ? row.originalValues.get(column) : row.values[column];
        if (value instanceof String text && read instanceof Number && bindings[column].getDataKind() != DBPDataKind.NUMERIC
            && bindings[column].getValueHandler() instanceof SQLiteValueHandler
        ) {
            // A SQLite column without a type keeps what it gets: a number would become its text
            value = text.equals(read.toString()) ? read : CommonUtils.notNull(SQLiteValueHandler.getWrittenNumber(text), value);
        } else if (value instanceof String text && read != null
            && bindings[column].getValueHandler() instanceof SQLServerSQLVariantValueHandler handler
        ) {
            // The server would store the text of the value, as nvarchar
            value = read instanceof byte[] ? CommonUtils.notNull(ResultSetExport.parseBinaryText(text), value)
                : handler.getValueOfKind(bindings[column], read, text);
        }
        setValue(rowIndex, column, value);
    }

    /**
     * Sets a cell value. The first value of the cell is kept until the change is saved or canceled; setting it back
     * removes the change. The change is an undo step, or part of the open one ({@link #beginStep}).
     */
    void setValue(int rowIndex, int column, @Nullable Object value) {
        Row row = rows.get(rowIndex);
        boolean changedBefore = row.isCellChanged(column);
        Object before = row.values[column];
        if (applyValue(row, column, value)) {
            record(new CellChange(row, column, changedBefore, before, row.isCellChanged(column), value));
        }
    }

    /**
     * @return whether the cell changed
     */
    private boolean applyValue(@NotNull Row row, int column, @Nullable Object value) {
        Object current = row.values[column];
        boolean unread = isUnread(row, column);
        if (!unread && Objects.deepEquals(current, value) && (row.state != RowState.ADDED || row.isCellChanged(column))) {
            return false;
        }
        if (!row.originalValues.containsKey(column)) {
            row.originalValues.put(column, current);
            row.originalDisplay.put(column, row.display[column]);
            if (unread) {
                row.unknownOriginal.set(column);
            }
        } else if (row.state != RowState.ADDED && !row.unknownOriginal.get(column) && Objects.deepEquals(row.originalValues.get(column), value)) {
            // Back to the value read from the database
            row.revertCell(column);
            return true;
        }
        if (contentColumns[column]) {
            row.knownContent.set(column);
        }
        row.values[column] = value;
        row.display[column] = toDisplay(column, value);
        return true;
    }

    /**
     * Restores the value read from the database (SWT "Reset cell value").
     */
    void resetCell(int rowIndex, int column) {
        Row row = rows.get(rowIndex);
        if (row.state == RowState.REMOVED) {
            return;
        }
        Object before = row.values[column];
        if (row.revertCell(column)) {
            record(new CellChange(row, column, true, before, false, row.values[column]));
        }
    }

    //////////////////////////////////////////////////////////
    // Undo and redo (cell values, as SWT ResultSetUndoRedoManager)

    /**
     * Starts an undo step for the changes of one action (paste, copy from the row above…); {@link #endStep} ends it.
     */
    void beginStep() {
        openStep = new ArrayList<>();
    }

    void endStep() {
        List<CellChange> step = openStep;
        openStep = null;
        if (step != null && !step.isEmpty()) {
            pushUndo(step);
        }
    }

    private void record(@NotNull CellChange change) {
        if (undoing) {
            return;
        }
        if (openStep != null) {
            openStep.add(change);
        } else {
            pushUndo(new ArrayList<>(List.of(change)));
        }
    }

    private void pushUndo(@NotNull List<CellChange> step) {
        undoSteps.push(step);
        while (undoSteps.size() > UNDO_LIMIT) {
            undoSteps.removeLast();
        }
        redoSteps.clear();
    }

    boolean canUndo() {
        return !undoSteps.isEmpty();
    }

    boolean canRedo() {
        return !redoSteps.isEmpty();
    }

    /**
     * Undoes the last step. Changes of rows that were deleted since are skipped.
     *
     * @return whether there was a step
     */
    boolean undo() {
        List<CellChange> step = undoSteps.poll();
        if (step == null) {
            return false;
        }
        undoing = true;
        try {
            for (int i = step.size() - 1; i >= 0; i--) {
                CellChange change = step.get(i);
                restore(change.row(), change.column(), change.changedBefore(), change.before());
            }
        } finally {
            undoing = false;
        }
        redoSteps.push(step);
        return true;
    }

    boolean redo() {
        List<CellChange> step = redoSteps.poll();
        if (step == null) {
            return false;
        }
        undoing = true;
        try {
            for (CellChange change : step) {
                restore(change.row(), change.column(), change.changedAfter(), change.after());
            }
        } finally {
            undoing = false;
        }
        undoSteps.push(step);
        return true;
    }

    private void restore(@NotNull Row row, int column, boolean changed, @Nullable Object value) {
        if (!rows.contains(row) || row.state == RowState.REMOVED) {
            return;
        }
        if (changed) {
            applyValue(row, column, value);
        } else {
            row.revertCell(column);
        }
    }

    private void clearUndo() {
        undoSteps.clear();
        redoSteps.clear();
        openStep = null;
    }

    /**
     * The text of a value set, copied or read again. Where the column was read as contents and its table column's handler gives
     * the bytes themselves (a SQLite column without a type), they show as the contents did: that handler would decode them.
     */
    @NotNull
    Object toDisplay(int column, @Nullable Object value) {
        if (DBUtils.isNullValue(value)) {
            return ResultSetGrid.NULL_VALUE;
        }
        DBDAttributeBinding binding = bindings[column];
        if (lobColumns[column] && value instanceof byte[] bytes) {
            return DBValueFormatting.formatBinaryString(binding.getDataSource(), bytes, DBDDisplayFormat.UI);
        }
        return binding.getValueRenderer().getValueDisplayString(binding, value, DBDDisplayFormat.UI);
    }

    /**
     * Adds an empty row (the values a new row starts with in SWT: {@code createNewValueObject}, except pseudo and
     * auto-generated columns, which the database fills).
     *
     * @return index of the new row
     */
    int addRow(int index) throws DBException {
        Object[] values = new Object[bindings.length];
        try (DBCSession session = executionContext.openSession(new VoidProgressMonitor(), DBCExecutionPurpose.UTIL, "Add new row")) {
            for (int i = 0; i < bindings.length; i++) {
                DBDAttributeBinding binding = bindings[i];
                if (!binding.isPseudoAttribute() && !binding.isAutoGenerated() && binding.getAttribute() != null) {
                    values[i] = binding.getValueHandler().createNewValueObject(session, binding.getAttribute());
                }
            }
        }
        Object[] display = new Object[bindings.length];
        for (int i = 0; i < bindings.length; i++) {
            display[i] = toDisplay(i, values[i]);
        }
        int position = Math.clamp(index, 0, rows.size());
        rows.add(position, new Row(nextRowNumber++, values, display, RowState.ADDED));
        return position;
    }

    /**
     * Adds copies of rows (SWT "Duplicate Row", {@code addNewRow} with copy): every value is copied through its handler
     * except pseudo and auto-generated columns, which get new-row values as in {@link #addRow}. A cell whose value was not
     * read whole can't be copied: it starts empty and is known as not copied until a value is set ({@link Row#isNotCopied}).
     *
     * @param sourceIndexes rows to copy, in order
     * @param index         where the copies go
     * @param received      values the rows don't hold
     * @return the number of cells left empty
     */
    int duplicateRows(@NotNull int[] sourceIndexes, int index, @NotNull ReceivedValues received) throws DBException {
        List<Row> copies = new ArrayList<>();
        int skipped = 0;
        try (DBCSession session = executionContext.openSession(new VoidProgressMonitor(), DBCExecutionPurpose.UTIL, "Duplicate rows")) {
            for (int sourceIndex : sourceIndexes) {
                Row source = rows.get(sourceIndex);
                Object[] values = new Object[bindings.length];
                BitSet notCopied = new BitSet();
                BitSet copiedNulls = new BitSet();
                for (int i = 0; i < bindings.length; i++) {
                    DBDAttributeBinding binding = bindings[i];
                    if (binding.isPseudoAttribute() || binding.isAutoGenerated() || binding.getAttribute() == null) {
                        continue;
                    }
                    Object value = getSourceValue(source, sourceIndex, i, received);
                    if (!DBUtils.isNullValue(value)) {
                        values[i] = binding.getValueHandler().getValueFromObject(session, binding.getAttribute(), value, true, false);
                    } else {
                        values[i] = isUnread(source, i) ? binding.getValueHandler().createNewValueObject(session, binding.getAttribute()) : value;
                        if (isNull(source, i)) {
                            copiedNulls.set(i, !isLeftToDatabase(source, i));
                        } else if (isWritten(binding)) {
                            notCopied.set(i);
                        }
                    }
                }
                skipped += notCopied.cardinality();
                Object[] display = new Object[bindings.length];
                for (int i = 0; i < bindings.length; i++) {
                    display[i] = toDisplay(i, values[i]);
                }
                Row copy = new Row(nextRowNumber++, values, display, RowState.ADDED);
                copy.notCopied.or(notCopied);
                copy.copiedNulls.or(copiedNulls);
                copies.add(copy);
            }
        }
        rows.addAll(Math.clamp(index, 0, rows.size()), copies);
        return skipped;
    }

    /**
     * The value of a cell to copy, or null for NULL ({@link #isNull}) and for a value the grid does not have whole.
     */
    @Nullable
    private Object getSourceValue(@NotNull Row source, int rowIndex, int column, @NotNull ReceivedValues received) {
        return isUnread(source, column) && !isNull(source, column) ? received.getValue(rowIndex, column) : source.values[column];
    }

    /**
     * Whether a cell without a value is NULL in the database too: not one that was not read, or not copied into its row.
     */
    private static boolean isNull(@NotNull Row row, int column) {
        return ResultSetGrid.NULL_VALUE.equals(row.display[column]) && !row.isNotCopied(column);
    }

    /**
     * Whether the cell belongs to a new row that has no value for it.
     */
    private static boolean isLeftToDatabase(@NotNull Row row, int column) {
        return row.state == RowState.ADDED && !row.isGiven(column);
    }

    /**
     * Whether the column's value comes from the user: not calculated by the application (a virtual column) nor made by the
     * database.
     */
    private static boolean isWritten(@NotNull DBDAttributeBinding binding) {
        return binding.getAttribute() != null && !binding.isCustom() && !binding.isPseudoAttribute() && !binding.isAutoGenerated()
            && !DBExecUtils.isGeneratedAlways(binding);
    }

    /**
     * The names of the columns that lack a value in copied rows ({@link Row#isNotCopied}): a save leaves
     * them out of the INSERT, so the database puts the column's default or NULL there.
     */
    @NotNull
    Set<String> getNotCopiedColumns(@NotNull List<Row> rows) {
        Set<String> names = new LinkedHashSet<>();
        for (int i = 0; i < bindings.length; i++) {
            for (Row row : rows) {
                if (row.isNotCopied(i)) {
                    names.add(bindings[i].getName());
                }
            }
        }
        return names;
    }

    /**
     * Copies the values of the given columns from the row above or below (SWT {@code copyRowValues}): a single
     * selected row takes the values of its neighbor; a block of selected rows takes the values of its first (above) or
     * last (below) row. Cells that can't be edited, and values that were not read whole, are skipped. Cells no save writes
     * ({@link #isWritten}) don't count: nothing is lost there.
     *
     * @param received values the rows don't hold
     * @return the number of skipped cells
     */
    int copyFromAdjacent(@NotNull int[] rowIndexes, @NotNull int[] columns, boolean fromAbove, @NotNull ReceivedValues received)
        throws DBException {
        int[] sorted = rowIndexes.clone();
        Arrays.sort(sorted);
        int skipped = 0;
        try (DBCSession session = executionContext.openSession(new VoidProgressMonitor(), DBCExecutionPurpose.UTIL, "Copy row values")) {
            int start = 0;
            while (start < sorted.length) {
                int end = start;
                while (end + 1 < sorted.length && sorted[end + 1] == sorted[end] + 1) {
                    end++;
                }
                int first = sorted[start];
                int last = sorted[end];
                int sourceIndex = first == last ? (fromAbove ? first - 1 : first + 1) : (fromAbove ? first : last);
                if (sourceIndex >= 0 && sourceIndex < rows.size()) {
                    Row source = rows.get(sourceIndex);
                    for (int target = first; target <= last; target++) {
                        if (target == sourceIndex) {
                            continue;
                        }
                        for (int column : columns) {
                            DBDAttributeBinding binding = bindings[column];
                            if (!isWritten(binding)) {
                                continue;
                            }
                            Object value = getSourceValue(source, sourceIndex, column, received);
                            if (!isCellEditable(target, column) || DBUtils.isNullValue(value) && !isNull(source, column)) {
                                skipped++;
                                continue;
                            }
                            if (isLeftToDatabase(source, column) && isLeftToDatabase(rows.get(target), column)) {
                                continue;
                            }
                            if (!DBUtils.isNullValue(value)) {
                                value = binding.getValueHandler().getValueFromObject(session, binding, value, true, false);
                            }
                            setValue(target, column, value);
                        }
                    }
                }
                start = end + 1;
            }
        }
        return skipped;
    }

    /**
     * Sets cells to their handler's default value (SWT "Set to default": {@link DBDValueDefaultGenerator}, e.g. the
     * current time of a date column). Columns whose handler has none are skipped.
     *
     * @return the number of cells set
     */
    int setDefaults(@NotNull int[] rowIndexes, @NotNull int[] columns) {
        int count = 0;
        try (DBCSession session = executionContext.openSession(new VoidProgressMonitor(), DBCExecutionPurpose.UTIL, "Generate default value")) {
            for (int row : rowIndexes) {
                for (int column : columns) {
                    DBDAttributeBinding binding = bindings[column];
                    if (isInlineEditable(row, column) && binding.getValueHandler() instanceof DBDValueDefaultGenerator generator) {
                        setValue(row, column, generator.generateDefaultValue(session, binding));
                        count++;
                    }
                }
            }
        }
        return count;
    }

    /**
     * Deletes rows: new rows go away, other rows are marked deleted. A deleted row gets its read values back, so
     * the DELETE finds it by its stored key.
     */
    void deleteRows(@NotNull int[] rowIndexes) {
        int[] sorted = rowIndexes.clone();
        Arrays.sort(sorted);
        for (int i = sorted.length - 1; i >= 0; i--) {
            Row row = rows.get(sorted[i]);
            if (row.state == RowState.ADDED) {
                rows.remove(sorted[i]);
            } else {
                row.revert();
                row.state = RowState.REMOVED;
            }
        }
    }

    /**
     * Cancel: drops new rows, restores deleted rows and changed cells.
     */
    void revertAll() {
        rows.removeIf(row -> row.state == RowState.ADDED);
        for (Row row : rows) {
            row.revert();
            row.state = RowState.NORMAL;
        }
        clearUndo();
    }

    /**
     * After a successful save: deleted rows are gone, the rest keep their values as the new read values (a saved
     * LOB value stays known, so the value panel shows it rather than the content read first; so does every value of a new
     * row, of which nothing was read).
     *
     * @param executedRows rows whose statements ran (others keep their changes)
     */
    void acceptSaved(@NotNull List<Row> executedRows) {
        for (Row row : executedRows) {
            if (row.state == RowState.REMOVED) {
                rows.remove(row);
            } else {
                if (row.state == RowState.ADDED) {
                    row.knownContent.set(0, bindings.length);
                }
                row.state = RowState.NORMAL;
                row.clearChanges();
            }
        }
        clearUndo();
    }

    /**
     * Replaces a row's values with values read again from the database (after a save). The refresh releases LOB and
     * geometry values; one the row knows is kept.
     */
    void replaceValues(@NotNull Row row, @NotNull Object[] values, @NotNull Object[] display) {
        if (rows.contains(row) && !row.isChanged() && row.state == RowState.NORMAL) {
            for (int i = 0; i < values.length && i < row.values.length; i++) {
                if ((contentColumns[i] || unreadColumns[i]) && row.knownContent.get(i)) {
                    values[i] = row.values[i];
                }
            }
            row.values = values;
            row.display = display;
        }
    }

    int indexOf(@NotNull Row row) {
        return rows.indexOf(row);
    }
}
