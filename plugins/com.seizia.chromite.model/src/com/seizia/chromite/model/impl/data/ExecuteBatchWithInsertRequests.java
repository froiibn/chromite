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
package com.seizia.chromite.model.impl.data;

import com.seizia.chromite.model.DBUtils;
import com.seizia.chromite.model.data.DBDAttributeBinding;
import com.seizia.chromite.model.data.DBDValueHandler;
import com.seizia.chromite.model.edit.DBEPersistAction;
import com.seizia.chromite.model.exec.DBCException;
import com.seizia.chromite.model.exec.DBCExecutionSource;
import com.seizia.chromite.model.exec.DBCSession;
import com.seizia.chromite.model.exec.DBCStatement;
import com.seizia.chromite.model.exec.DBCStatementType;
import com.seizia.chromite.model.exec.DBCStatistics;
import com.seizia.chromite.model.struct.DBSAttributeBase;
import com.seizia.chromite.model.struct.DBSDataManipulator;
import com.seizia.chromite.model.struct.rdb.DBSTable;
import org.jkiss.code.NotNull;
import org.jkiss.code.Nullable;
import org.jkiss.dbeaver.DBException;
import org.jkiss.utils.CommonUtils;

import java.util.Arrays;
import java.util.List;
import java.util.Map;

/**
 * Inserts the rows with requests of many single-row INSERT statements and reads every answer of a request.
 *
 * 설계: SQL Server 드라이버의 일괄 처리는 트리거의 결과 뒤에 온 오류를 알리지 않는다. 트리거가 {@code SELECT}한 뒤 행을 거절하면 그 행이 없는데도 넣기가
 * 성공으로 끝났다. 한 행씩 보내면 답을 모두 읽지만 행마다 서버를 다녀와서 큰 가져오기에 쓸 수 없다. 그래서 요청 하나에 한 행짜리 INSERT를 여러 개 싣고 답을
 * 끝까지 읽는다. 여러 행 INSERT 하나로 바꾸지 않은 이유: 트리거가 행마다 한 번이 아니라 문장마다 한 번 실행되어, 한 행만 다루는 트리거가 나머지 행을 빠뜨린다.
 *
 * 요청의 답에서 어느 행 수가 INSERT의 것이고 어느 것이 트리거의 것인지 알 수 없다. 오류가 없으면 보낸 행을 센다. 오류가 있으면 요청의 어느 행이 실패했는지도
 * 모르므로 요청 전체를 실패한 행으로 남긴다. 일괄 처리도 그렇다.
 *
 * 문장에서 뺄 NULL인 열은 한 행씩 넣을 때와 같다({@link ExecuteInsertBatchImpl}). 뺀 열이 같은 행만 한 요청에 싣는다. 요청의 행 수는 2의 거듭제곱이다. 서버가 요청의 글마다
 * 계획을 만들어 두므로, 넣는 행의 수가 다르다고 새 글이 생기지 않아야 한다.
 *
 * 변경 이력:
 * - 2026-12-28 최초 작성 (작업 959, docs/chromite/swing-data-transfer.md "트리거가 결과를 내는 테이블")
 * - 2026-12-29 보내는 NULL은 행을 나누지 않음 (작업 1191, 같은 문서 "기본값이 있는 열의 NULL")
 */
public abstract class ExecuteBatchWithInsertRequests extends ExecuteInsertBatchImpl {

    // More rows make the text of a request longer to compile without saving much of the way to the server
    private static final int MAX_ROWS = 64;

    private final DBCExecutionSource source;
    private final DBSTable table;
    private final int maxParameters;

    /**
     * @param maxParameters the parameters a request may have
     */
    protected ExecuteBatchWithInsertRequests(
        @NotNull DBSAttributeBase[] attributes,
        @NotNull DBCSession session,
        @NotNull DBCExecutionSource source,
        @NotNull DBSTable table,
        int maxParameters
    ) {
        super(attributes, null, true, session, source, table, false);
        this.source = source;
        this.table = table;
        this.maxParameters = maxParameters;
    }

    /**
     * Whether the driver's batch may leave out an error of these rows. Asked before each execution of several rows.
     */
    protected abstract boolean isBatchUnsafe(@NotNull DBCSession session);

    @NotNull
    @Override
    DBCStatistics processBatch(
        @NotNull DBCSession session,
        @Nullable List<DBEPersistAction> actions,
        @NotNull Map<String, Object> options
    ) throws DBException {
        if (actions != null
            || values.size() <= 1
            || CommonUtils.toBoolean(options.get(DBSDataManipulator.OPTION_DISABLE_BATCHES))
            || CommonUtils.toBoolean(options.get(DBSDataManipulator.OPTION_SKIP_BIND_VALUES))
            || !isBatchUnsafe(session)
        ) {
            return super.processBatch(session, actions, options);
        }
        DBDValueHandler[] handlers = new DBDValueHandler[attributes.length];
        for (int i = 0; i < attributes.length; i++) {
            handlers[i] = attributes[i] instanceof DBDAttributeBinding binding
                ? binding.getValueHandler()
                : DBUtils.findValueHandler(session, attributes[i]);
        }

        DBCStatistics statistics = new DBCStatistics();
        DBCStatement statement = null;
        int statementRows = 0;
        boolean[] statementNulls = null;
        int applied = getAppliedRowCount();
        int failFrom = applied;
        int failTo = applied;
        boolean completed = false;
        try {
            while (applied < values.size()) {
                if (session.getProgressMonitor().isCanceled()) {
                    break;
                }
                boolean[] nulls = getPreparedNulls(handlers, values.get(applied));
                int rows = getRequestRows(handlers, applied, nulls);
                for (int i = applied; i < applied + rows; i++) {
                    failFrom = i;
                    failTo = i + 1;
                    checkWrittenValues(values.get(i));
                }
                failFrom = applied;
                failTo = applied + rows;
                if (statement == null || rows != statementRows || !Arrays.equals(nulls, statementNulls)) {
                    DBUtils.closeSafely(statement);
                    statement = null;
                    statement = prepareRequest(session, handlers, values.get(applied), rows, options);
                    statementRows = rows;
                    statementNulls = nulls;
                    statistics.setQueryText(statement.getQueryString());
                }
                int paramIndex = 0;
                for (int i = failFrom; i < failTo; i++) {
                    paramIndex = bindRow(handlers, statement, values.get(i), paramIndex);
                }
                long startTime = System.currentTimeMillis();
                executeStatement(statistics, statement);
                statement.readOwnUpdateCount(statement.getUpdateRowCount());
                statistics.addExecuteTime(System.currentTimeMillis() - startTime);
                statistics.addStatementsCount();
                statistics.addRowsUpdated(rows);
                applied = failTo;
            }
            values.clear();
            completed = true;
        } finally {
            DBUtils.closeSafely(statement);
            finishExecution(completed, statistics, applied, failFrom, failTo);
        }
        return statistics;
    }

    @NotNull
    private DBCStatement prepareRequest(
        @NotNull DBCSession session,
        @NotNull DBDValueHandler[] handlers,
        @NotNull Object[] firstRow,
        int rows,
        @NotNull Map<String, Object> options
    ) throws DBCException {
        String insert = prepareQueryForStatement(session, handlers, firstRow, attributes, table, false, options).toString();
        DBCStatement statement = session.prepareStatement(
            DBCStatementType.QUERY, rows == 1 ? insert : (insert + ";\n").repeat(rows), false, false, false);
        statement.setStatementSource(source);
        return statement;
    }

    private int getRequestRows(@NotNull DBDValueHandler[] handlers, int from, @NotNull boolean[] nulls) {
        Object[] row = values.get(from);
        int parameters = 0;
        for (int i = 0; i < row.length; i++) {
            if (!isLeftOut(i, row[i])) {
                parameters++;
            }
        }
        int limit = Math.min(Math.min(MAX_ROWS, values.size() - from), Math.max(1, maxParameters / Math.max(1, parameters)));
        int rows = 1;
        while (rows < limit && Arrays.equals(nulls, getPreparedNulls(handlers, values.get(from + rows)))) {
            rows++;
        }
        return Integer.highestOneBit(rows);
    }

    @NotNull
    private boolean[] getPreparedNulls(@NotNull DBDValueHandler[] handlers, @NotNull Object[] row) {
        boolean[] nulls = new boolean[row.length];
        for (int i = 0; i < row.length; i++) {
            nulls[i] = DBUtils.isNullValue(row[i]) && isPreparedForNull(i, handlers[i]);
        }
        return nulls;
    }
}
