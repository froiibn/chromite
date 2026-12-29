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
import org.eclipse.osgi.util.NLS;
import org.jkiss.code.NotNull;
import org.jkiss.code.Nullable;
import com.seizia.chromite.model.DBPDataKind;
import com.seizia.chromite.model.DBPDataSource;
import com.seizia.chromite.model.ai.agent.AISecretMask;
import com.seizia.chromite.model.data.DBDAttributeBinding;
import com.seizia.chromite.model.data.DBDRowIdentifier;
import com.seizia.chromite.model.exec.DBCAttributeMetaData;
import com.seizia.chromite.model.exec.DBCException;
import com.seizia.chromite.model.impl.data.DefaultValueHandler;
import com.seizia.chromite.model.runtime.DBRProgressMonitor;
import com.seizia.chromite.model.struct.DBSEntityAttribute;
import com.seizia.chromite.model.struct.DBSEntityReferrer;
import com.seizia.chromite.runtime.DBInterruptedException;
import com.seizia.chromite.utils.GeneralUtils;
import org.jkiss.utils.CommonUtils;

import java.awt.*;
import java.sql.Types;
import java.time.Instant;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import javax.swing.*;

/**
 * Export… of the Query History window: the listed entries as CSV or an Excel workbook ({@link ResultSetExport}).
 *
 * 설계:
 * <ul>
 *     <li>파일은 다른 사람에게 건네는 것이라 비밀번호를 가린다: 문장과 오류는 {@link AISecretMask}로, 이름이 비밀번호인 바인딩 값은 값 전체를 가린다. 기록 파일과
 *     창의 목록은 그대로다. 가리기는 문장마다 글자를 훑는 일이라 진행 대화상자의 작업 스레드에서 한다.</li>
 *     <li>시각은 이 컴퓨터의 시간대 차이를 붙여 글자로 쓴다. 다른 시간대에서 열어도 같은 때를 가리킨다.</li>
 *     <li>엑셀 칸은 {@value #XLSX_MAX_CELL_CHARACTERS}자까지다. 더 긴 글은 자르고 칸 끝에 전체 길이를 적는다. 잘린 문장을 전부로 읽지 않게 하기 위해서다. CSV는 자르지 않는다.</li>
 *     <li>기록에 없는 것을 저장 대화상자가 말한다: 쿼리 창 밖의 변경, 그것도 기록하면({@link QueryHistoryRecorder}) 거기서도 빠지는 것.</li>
 *     <li>로그인, OS 사용자, 컴퓨터는 기록할 때 남긴 값만 쓴다. 없는 기록을 내보내는 사람과 컴퓨터로 채우지 않는다.</li>
 * </ul>
 *
 * 변경 이력:
 * - 2026-12-27 최초 작성 (작업 810, docs/chromite/swing-sql-editor-plus.md "기록 내보내기")
 * - 2026-12-27 출처, 트랜잭션, 로그인, OS 사용자, 컴퓨터 (작업 810, docs/chromite/swing-sql-editor-plus.md "쿼리 창 밖의 변경")
 */
final class QueryHistoryExport {

    private static final DateTimeFormatter TIME_FORMAT = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss xxx"); //$NON-NLS-1$
    private static final String FILE_NAME = "Query History"; //$NON-NLS-1$
    private static final int XLSX_MAX_CELL_CHARACTERS = 32767;
    private static final int CANCEL_CHECK_STEP = 100;

    private static final String[] COLUMNS = {
        EditorMessages.editor_history_column_time,
        EditorMessages.editor_history_column_connection,
        EditorMessages.editor_history_column_database,
        EditorMessages.editor_history_column_source,
        EditorMessages.editor_history_column_statement,
        EditorMessages.editor_history_column_values,
        EditorMessages.editor_history_column_rows,
        EditorMessages.editor_history_column_status,
        EditorMessages.editor_history_column_error,
        EditorMessages.editor_history_column_transaction,
        EditorMessages.editor_history_column_login,
        EditorMessages.editor_history_column_os_user,
        EditorMessages.editor_history_column_computer
    };
    private static final int ROWS_COLUMN = 6;

    private QueryHistoryExport() {
    }

    static void exportCsv(@NotNull Component parent, @NotNull List<QueryHistory.Entry> entries) {
        ResultSetExport.exportCsv(parent, FILE_NAME, createNote(), monitor -> createData(monitor, entries, Integer.MAX_VALUE), Map.of(), List.of());
    }

    static void exportXlsx(@NotNull Component parent, @NotNull List<QueryHistory.Entry> entries) {
        ResultSetExport.exportXlsx(parent, FILE_NAME, createNote(), monitor -> createData(monitor, entries, XLSX_MAX_CELL_CHARACTERS), Map.of(), List.of());
    }

    @NotNull
    private static JComponent createNote() {
        return ResultSetExport.createNote(QueryHistory.isRecordingOutside()
            ? EditorMessages.editor_history_export_note_outside : EditorMessages.editor_history_export_note);
    }

    @NotNull
    private static ResultSetGrid.Data createData(
        @NotNull DBRProgressMonitor monitor,
        @NotNull List<QueryHistory.Entry> entries,
        int maxCharacters
    ) throws DBInterruptedException {
        boolean[] numeric = new boolean[COLUMNS.length];
        numeric[ROWS_COLUMN] = true;
        DBDAttributeBinding[] bindings = new DBDAttributeBinding[COLUMNS.length];
        for (int i = 0; i < COLUMNS.length; i++) {
            bindings[i] = new Column(COLUMNS[i], i, numeric[i]);
        }
        List<Object[]> rows = new ArrayList<>(entries.size());
        List<Object[]> values = new ArrayList<>(entries.size());
        for (QueryHistory.Entry entry : entries) {
            if (rows.size() % CANCEL_CHECK_STEP == 0 && monitor.isCanceled()) {
                throw new DBInterruptedException("Export canceled");
            }
            Object[] row = createRow(entry);
            Object[] kept = new Object[row.length];
            for (int i = 0; i < row.length; i++) {
                if (row[i] instanceof String text) {
                    row[i] = cut(text, maxCharacters);
                } else {
                    kept[i] = row[i];
                }
            }
            rows.add(row);
            values.add(kept);
        }
        return new ResultSetGrid.Data(COLUMNS, numeric, rows, values, bindings, false);
    }

    @NotNull
    private static Object[] createRow(@NotNull QueryHistory.Entry entry) {
        return new Object[]{
            TIME_FORMAT.format(Instant.ofEpochMilli(entry.time()).atZone(ZoneId.systemDefault())),
            entry.connectionName(),
            AISecretMask.maskNullable(entry.database()),
            CommonUtils.nullIfEmpty(QueryHistoryDialog.getSourceText(entry.source())),
            AISecretMask.maskStatements(entry.query()),
            getValues(entry),
            entry.rows() < 0 ? null : entry.rows(),
            QueryHistoryDialog.getStatusText(entry.status()),
            getError(entry),
            // As recorded: the person and the computer that export may be others
            CommonUtils.nullIfEmpty(QueryHistoryDialog.getTransactionText(entry.getOutcome())),
            entry.login(),
            entry.osUser(),
            entry.computer()
        };
    }

    /**
     * The bound values, one {@code name = value} per line.
     */
    @Nullable
    private static String getValues(@NotNull QueryHistory.Entry entry) {
        if (CommonUtils.isEmpty(entry.parameters())) {
            return null;
        }
        StringBuilder text = new StringBuilder();
        for (QueryHistory.Parameter parameter : entry.parameters()) {
            if (!text.isEmpty()) {
                text.append('\n');
            }
            text.append(parameter.name()).append(" = "); //$NON-NLS-1$
            if (CommonUtils.isEmpty(parameter.value())) {
                text.append("NULL"); //$NON-NLS-1$
            } else {
                text.append(isSecret(parameter) ? AISecretMask.MASK : AISecretMask.maskStatements(parameter.value()));
            }
        }
        return text.toString();
    }

    @Nullable
    private static String getError(@NotNull QueryHistory.Entry entry) {
        if (entry.error() == null) {
            return null;
        }
        String error = AISecretMask.maskError(entry.error(), List.of(entry.query()));
        if (entry.parameters() != null) {
            // A server quotes the value it refuses
            for (QueryHistory.Parameter parameter : entry.parameters()) {
                if (!CommonUtils.isEmpty(parameter.value()) && isSecret(parameter)) {
                    error = error.replace(parameter.value(), AISecretMask.MASK);
                }
            }
        }
        return error;
    }

    private static boolean isSecret(@NotNull QueryHistory.Parameter parameter) {
        return AISecretMask.isSecretName(parameter.name());
    }

    @NotNull
    private static String cut(@NotNull String text, int maxCharacters) {
        if (text.length() <= maxCharacters) {
            return text;
        }
        String mark = NLS.bind(EditorMessages.editor_history_export_cut, text.length());
        return GeneralUtils.truncateText(text, maxCharacters - mark.length()) + mark;
    }

    /**
     * A column of the file for the Excel exporter, which takes the label and the cell kind from an attribute binding.
     */
    private static final class Column extends DBDAttributeBinding {
        private final String label;
        private final int position;
        private final boolean numeric;

        Column(@NotNull String label, int position, boolean numeric) {
            super(DefaultValueHandler.INSTANCE);
            this.label = label;
            this.position = position;
            this.numeric = numeric;
        }

        @Nullable
        @Override
        public DBPDataSource getDataSource() {
            return null;
        }

        @Nullable
        @Override
        public DBDAttributeBinding getParentObject() {
            return null;
        }

        @Override
        public int getOrdinalPosition() {
            return position;
        }

        @NotNull
        @Override
        public String getLabel() {
            return label;
        }

        @NotNull
        @Override
        public String getName() {
            return label;
        }

        @Nullable
        @Override
        public DBCAttributeMetaData getMetaAttribute() {
            return null;
        }

        @Nullable
        @Override
        public DBSEntityAttribute getEntityAttribute() {
            return null;
        }

        @Nullable
        @Override
        public DBDRowIdentifier getRowIdentifier() {
            return null;
        }

        @Nullable
        @Override
        public String getRowIdentifierStatus() {
            return null;
        }

        @Nullable
        @Override
        public List<DBSEntityReferrer> getReferrers() {
            return null;
        }

        @Nullable
        @Override
        public Object extractNestedValue(@NotNull Object ownerValue, int itemIndex) throws DBCException {
            throw new DBCException("Query history columns have no nested values");
        }

        @Override
        public boolean isRequired() {
            return false;
        }

        @Override
        public boolean isAutoGenerated() {
            return false;
        }

        @NotNull
        @Override
        public String getTypeName() {
            return getDataKind().name();
        }

        @NotNull
        @Override
        public String getFullTypeName() {
            return getTypeName();
        }

        @Override
        public int getTypeID() {
            return numeric ? Types.BIGINT : Types.VARCHAR;
        }

        @NotNull
        @Override
        public DBPDataKind getDataKind() {
            return numeric ? DBPDataKind.NUMERIC : DBPDataKind.STRING;
        }

        @Nullable
        @Override
        public Integer getScale() {
            return null;
        }

        @Nullable
        @Override
        public Integer getPrecision() {
            return null;
        }

        @Override
        public long getMaxLength() {
            return 0;
        }

        @Override
        public long getTypeModifiers() {
            return 0;
        }
    }
}
