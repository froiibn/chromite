/*
 * DBeaver - Universal Database Manager
 * Copyright (C) 2010-2026 DBeaver Corp and others
 * Modifications Copyright (C) 2026 Chromite contributors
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
package com.seizia.chromite.model.impl.data;

import org.jkiss.code.NotNull;
import org.jkiss.code.Nullable;
import org.jkiss.dbeaver.DBException;
import com.seizia.chromite.model.DBUtils;
import com.seizia.chromite.model.data.DBDAttributeBinding;
import com.seizia.chromite.model.data.DBDDataReceiver;
import com.seizia.chromite.model.data.DBDValueHandler;
import com.seizia.chromite.model.edit.DBEPersistAction;
import com.seizia.chromite.model.exec.*;
import com.seizia.chromite.model.struct.DBSAttributeBase;
import com.seizia.chromite.model.struct.DBSDataManipulator;
import com.seizia.chromite.model.struct.DBSEntityAttribute;
import com.seizia.chromite.model.struct.rdb.DBSTable;
import org.jkiss.utils.CommonUtils;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.Map;

/**
 * Inserts the rows with multi-row INSERT statements ({@code INSERT ... VALUES (...), (...)}).
 *
 * 변경 이력:
 * - 2026-11-12 Chromite: 실패해도 행을 버리지 않고 실패한 범위를 남김({@code ExecuteBatchImpl.finishExecution}). 전에는 실패한
 *   실행의 행을 모두 남긴 채 처음부터 다시 실행해, 자동 커밋이면 이미 실행한 문장의 행이 다시 시도·복구 때 두 번 들어갔고, 건너뛰기가
 *   아무 행도 빼지 못해 다시 시도와 같았다 (docs/chromite/swing-data-transfer.md "연결이 끊긴 넣기")
 * - 2026-12-19 Chromite: 문장의 행 수를 그 문장의 첫 행부터 셈. 전에는 행 번호가 문장당 행 수의 배수일 때 끊고 마지막 행을 앞 문장에
 *   붙여, 실행의 마지막 행 번호가 배수이면 마지막 문장이 한 행 더 실었다(문장당 2행에 5행이면 2, 3). 서버의 매개 변수 한도
 *   (SQL Server 2100)를 넘을 수 있었다 (docs/chromite/swing-data-transfer.md "여러 행 INSERT의 문장당 행 수")
 * - 2026-12-27 Chromite: 문장이 실은 행 수를 넘겨 INSERT 변형이 넣지 않은 행을 셈 (작업 919,
 *   docs/chromite/swing-data-transfer.md "INSERT 변형이 넣지 않은 행")
 * - 2026-12-27 Chromite: 실패한 실행의 통계를 남김 (작업 921, docs/chromite/swing-data-transfer.md "넣은 행의 수")
 * - 2026-12-27 Chromite: 서버가 말없이 다른 값으로 저장할 값을 실행하기 전에 거절함 (작업 937,
 *   docs/chromite/swing-data-transfer.md "정수 열에 들어가지 않는 수")
 * - 2026-12-28 Chromite: 답을 끝까지 읽는 문장({@link DBCStatement#isEveryAnswerRead})은 일괄 처리로 보내지 않고 바로 실행함. SQL Server 드라이버의
 *   일괄 처리는 트리거의 결과 뒤에 온 오류를 알리지 않아, 트리거가 거절한 행이 없는데도 성공으로 끝났고 행 수도 트리거의 것이었다 (작업 959,
 *   docs/chromite/swing-data-transfer.md "트리거가 결과를 내는 테이블")
 * - 2026-12-29 Chromite: NOT NULL 열과 데이터베이스가 값을 만드는 열의 NULL은 한 행 INSERT처럼 열을 뺌. 빼는 열이 달라지면 새 문장을 시작함. 전에는 NULL을 보내
 *   기본값이 있는데도 서버가 거절했다 (작업 1228, docs/chromite/swing-data-transfer.md "여러 행 INSERT와 NULL")
 * - 2026-12-29 Chromite: 넣을 열이 없는 행도 기본값의 행을 넣음. "/ by zero"로 멈췄다 (작업 1269, 같은 문서 "모든 열을 건너뛴 테이블")
 */
public class ExecuteBatchWithMultipleInsert extends ExecuteInsertBatchImpl {

    private final DBCExecutionSource source;
    private DBSTable table;

    /**
     * Constructs new batch
     *
     * @param attributes     array of attributes used in batch
     * @param keysReceiver   keys receiver (or null)
     * @param reuseStatement true if engine should reuse single prepared statement for each execution.
     */
    public ExecuteBatchWithMultipleInsert(@NotNull DBSAttributeBase[] attributes, @Nullable DBDDataReceiver keysReceiver, boolean reuseStatement, @NotNull DBCSession session, @NotNull final DBCExecutionSource source, @NotNull DBSTable table) {
        super(attributes, keysReceiver, reuseStatement, session, source, table, false);
        this.source = source;
        this.table = table;
    }

    /**
     * The rows of a statement have the same columns, so a NULL is sent unless the column surely refuses it or the database
     * makes the value: each column more that may be left out makes the statements shorter.
     */
    @Override
    boolean isNullWritten(@NotNull DBSAttributeBase attribute, boolean writeNulls) {
        DBSAttributeBase column = getColumn(attribute);
        return column == null || !isMadeByDatabase(column)
            && !(column instanceof DBSEntityAttribute entityAttribute && entityAttribute.isNullabilityKnown() && entityAttribute.isRequired());
    }

    @Override
    protected void bindStatement(@NotNull DBDValueHandler[] handlers, @NotNull DBCStatement statement, Object[] attributeValues) throws DBCException {
        int paramIndex = 0;
        for (int from = 0; from < attributeValues.length; from += attributes.length) {
            paramIndex = bindRow(handlers, statement, Arrays.copyOfRange(attributeValues, from, from + attributes.length), paramIndex);
        }
    }

    @NotNull
    @Override
    protected DBCStatement prepareStatement(@NotNull DBCSession session, DBDValueHandler[] handlers, Object[] attributeValues, Map<String, Object> options) throws DBCException {
        StringBuilder queryForStatement = prepareQueryForStatement(session, handlers, attributeValues, attributes, table, options);
        // Execute
        DBCStatement dbStat = session.prepareStatement(DBCStatementType.QUERY, queryForStatement.toString(), false, false, keysReceiver != null);
        dbStat.setStatementSource(source);
        return dbStat;
    }

    @NotNull
    @Override
    public DBCStatistics processBatch(@NotNull DBCSession session, @Nullable List<DBEPersistAction> actions, Map<String, Object> options) throws
            DBException {
        int attributesLength = attributes.length;
        DBDValueHandler[] handlers = new DBDValueHandler[attributesLength];
        for (int i = 0; i < attributesLength; i++) {
            if (attributes[i] instanceof DBDAttributeBinding) {
                handlers[i] = ((DBDAttributeBinding) attributes[i]).getValueHandler();
            } else {
                handlers[i] = DBUtils.findValueHandler(session, attributes[i]);
            }
        }

        DBCStatistics statistics = new DBCStatistics();

        // At least one row: a size below 1 (only from a hand-edited task) would leave the statements unbounded
        int multiRowInsertBatchSize = Math.max(1, CommonUtils.toInt(options.get(DBSDataManipulator.OPTION_MULTI_INSERT_BATCH_SIZE), 100));
        boolean skipBindValues = CommonUtils.toBoolean(options.get(DBSDataManipulator.OPTION_SKIP_BIND_VALUES));

        int rowsCount = values.size();
        // The statements a failed execution already executed are not run again; each statement carries the rows from
        // applied up to the size limit or the last row
        int applied = getAppliedRowCount();
        int failFrom = applied;
        int failTo = applied;
        boolean completed = false;
        List<Object> multiRowInsertBatchValuesList = new ArrayList<>();
        try {
            for (int i = applied; i < rowsCount; i++) {
                if (session.getProgressMonitor().isCanceled()) {
                    break;
                }
                failFrom = i;
                failTo = i + 1;
                checkWrittenValues(values.get(i));
                Collections.addAll(multiRowInsertBatchValuesList, values.get(i));
                // The size is counted from the statement's first row, not from the row index: a statement never holds more
                // rows than the size, which bounds its parameter count (servers limit it, e.g. SQL Server to 2100)
                if (i + 1 - applied == multiRowInsertBatchSize || i == rowsCount - 1 || !isSameInsert(values.get(i), values.get(i + 1))) {
                    Object[] allMultiInsertValues = multiRowInsertBatchValuesList.toArray(new Object[0]);
                    failFrom = applied;
                    failTo = i + 1;
                    try (DBCStatement statement = prepareStatement(session, handlers, allMultiInsertValues, options)) {
                        bindAndFlushStatement(handlers, statistics, statement, allMultiInsertValues, skipBindValues);
                        multiRowInsertBatchValuesList.clear();
                        applied = i + 1;
                    }
                }
            }
            values.clear();
            completed = true;
        } finally {
            finishExecution(completed, statistics, applied, failFrom, failTo);
        }
        return statistics;
    }

    /**
     * Whether one statement can insert both rows: it has one list of columns, and a NOT NULL column gets its default only by
     * not being in it. A row without any value has a form of its own (DEFAULT VALUES).
     */
    private boolean isSameInsert(@NotNull Object[] row, @NotNull Object[] nextRow) {
        boolean empty = true;
        for (int i = 0; i < attributes.length; i++) {
            boolean leftOut = isLeftOut(i, row[i]);
            if (leftOut != isLeftOut(i, nextRow[i])) {
                return false;
            }
            empty &= leftOut;
        }
        return !empty;
    }

    private void bindAndFlushStatement(DBDValueHandler[] handlers, DBCStatistics statistics, DBCStatement batchStatement, Object[] allMultiInsertValues, boolean skipBindValues) throws DBCException {
        statistics.setQueryText(batchStatement.getQueryString());
        statistics.addStatementsCount();
        if (!skipBindValues) {
            bindStatement(handlers, batchStatement, allMultiInsertValues);
        }
        int rows = getRowCount(allMultiInsertValues);
        if (batchStatement.isEveryAnswerRead()) {
            // As a batch of one, the driver would leave out an error behind a trigger's result
            long startTime = System.currentTimeMillis();
            executeStatement(statistics, batchStatement);
            long updatedRows = batchStatement.readOwnUpdateCount(batchStatement.getUpdateRowCount());
            statistics.addExecuteTime(System.currentTimeMillis() - startTime);
            countRows(statistics, rows, updatedRows);
            return;
        }
        batchStatement.addToBatch();
        flushBatch(statistics, batchStatement, rows);
    }
}
