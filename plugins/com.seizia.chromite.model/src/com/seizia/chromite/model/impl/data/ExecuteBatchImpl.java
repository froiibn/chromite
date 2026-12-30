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
import com.seizia.chromite.DBRuntimeException;
import com.seizia.chromite.Log;
import com.seizia.chromite.model.DBUtils;
import com.seizia.chromite.model.DBValueFormatting;
import com.seizia.chromite.model.data.*;
import com.seizia.chromite.model.edit.DBEPersistAction;
import com.seizia.chromite.model.exec.*;
import com.seizia.chromite.model.impl.edit.SQLDatabasePersistAction;
import com.seizia.chromite.model.sql.SQLDialect;
import com.seizia.chromite.model.sql.SQLUtils;
import com.seizia.chromite.model.struct.DBSAttributeBase;
import com.seizia.chromite.model.struct.DBSAttributeValueGuard;
import com.seizia.chromite.model.struct.DBSDataManipulator;
import org.jkiss.utils.ArrayUtils;
import org.jkiss.utils.CommonUtils;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Map;

/**
 * Execute batch.
 * Can be used in JDBC or any other underlying DB APIs
 *
 * 변경 이력:
 * - 2026-11-07 Chromite: NULL인 열이 앞 행과 다르면 일괄 처리가 아니어도(행마다 실행, 스크립트) 문장을 새로 준비함.
 *   일괄 처리를 끈 데이터 전송에서 앞 행의 값이 NULL 열에 들어가고 뒤 매개변수가 밀렸다 (docs/chromite/swing-data-transfer.md)
 * - 2026-11-08 Chromite: 실행이 실패해도 행을 버리지 않음. 일괄 처리를 쓰지 않을 때(한 행씩) 실패하면 값 목록을 비워서,
 *   다시 시도와 자동 복구가 빈 목록을 실행하고 실패한 행(과 그 뒤 행)이 조용히 빠졌다. 이제 이미 실행한 앞 행 수
 *   ({@link #appliedRows})와 실패한 행의 범위를 기억해, 다음 실행은 실패한 행부터 하고, 건너뛰기({@link #skipFailedRows})는 실패한 행만
 *   버리며, 롤백된 뒤({@link #restoreAppliedRows})에는 앞 행부터 다시 한다 (docs/chromite/swing-data-transfer.md "한 행씩 넣기의 다시 시도와 복구")
 * - 2026-11-12 Chromite: 실패한 실행의 행 범위를 호출자에게 알림({@link #getRowCount}, {@link #getAppliedRowCount},
 *   {@link #getFailedRowCount}). 자동 커밋 넣기는 연결이 끊긴 묶음의 어느 원본 행이 결과를 모르는지 알려야 한다. 여러 행 INSERT
 *   ({@code ExecuteBatchWithMultipleInsert})도 같은 기록을 남기도록 {@link #finishExecution}으로 뺌
 *   (docs/chromite/swing-data-transfer.md "연결이 끊긴 넣기")
 * - 2026-12-27 Chromite: 스크립트의 키 값을 방언의 {@code getRowKeyOperand}가 리터럴에 정한 글로 씀. SQL Server의 {@code varchar} 키가
 *   {@code CAST(N'ss' AS varchar(8000))} 대신 {@code 'ss'}로 보인다. 실행하는 문장은 그대로다 (작업 856,
 *   docs/chromite/swing-result-generate-sql.md "키 조건의 문자 값")
 * - 2026-12-27 Chromite: 문장마다 보낸 행 수와 드라이버가 답한 수로 INSERT 변형이 넣지 않은 행을 셈 (작업 919,
 *   docs/chromite/swing-data-transfer.md "INSERT 변형이 넣지 않은 행")
 * - 2026-12-27 Chromite: 바꾼 행의 수를 한 곳({@link #countRows})에서 셈. 드라이버가 답하지 않은 문장을 1행으로 세어, 빠진 행이 들어간
 *   것으로, 여러 행 INSERT가 1행으로 보였다. 실패한 실행에서 이미 실행한 행의 수도 넘겨줌({@link #takeAppliedStatistics}) (작업 921,
 *   docs/chromite/swing-data-transfer.md "넣은 행의 수")
 * - 2026-12-27 Chromite: 서버가 말없이 다른 값으로 저장할 값을 실행하기 전에 거절함({@link #checkWrittenValues}) (작업 937,
 *   docs/chromite/swing-data-transfer.md "정수 열에 들어가지 않는 수")
 * - 2026-12-27 Chromite: 한 행씩 실행할 때 문장 자신의 행 수를 문장에게 물음({@link DBCStatement#readOwnUpdateCount}). SQL Server는 트리거의 행 수를
 *   먼저 알려 그 수가 문장의 것으로 쓰였고, 그 뒤에 온 트리거의 오류는 아무도 읽지 않아 되돌려진 행이 저장된 것으로 보였다 (작업 930,
 *   docs/chromite/swing-grid-editing.md "행을 바꾸지 못한 저장")
 * - 2026-12-28 Chromite: 스크립트의 키 리터럴은 방언이 매개 변수를 그대로 둘 때도 방언에 물음. MySQL의 FLOAT 키는 리터럴만 바뀐다 (작업 931,
 *   docs/chromite/swing-grid-editing.md "FLOAT 키로 찾는 행")
 * - 2026-12-28 Chromite: 날짜 열이 거절한 글을 값 바인딩을 건너뛰는 넣기에서도 거절함. 바인딩만 거절해서 리터럴로 서버에 갔다 (작업 968,
 *   docs/chromite/date-input.md)
 * - 2026-12-28 Chromite: 행에 있는지 알 수 없는 시각({@link DBDUncertainTime})이 키인 문장을 거절함 (작업 983,
 *   docs/chromite/missing-times.md)
 * - 2026-12-28 Chromite: 대상 열보다 긴 글자를 거절함 (작업 1060, docs/chromite/sqlite-text-length.md)
 * - 2026-12-28 Chromite: 데이터 옮기기가 거절한 값({@link RefusedValue})의 오류를 냄: 긴 글자와 파일의 이진 값 (작업 1007,
 *   docs/chromite/swing-data-transfer.md "가져온 이진 값")
 * - 2026-12-28 Chromite: 값을 거절하는 열에 쓰는 세션과 문장의 꼴을 실행마다 알려 줌({@link DBSAttributeValueGuard#getSessionGuard}) (작업 1091,
 *   docs/chromite/swing-data-transfer.md "sql_mode에 달린 값")
 * - 2026-12-29 Chromite: 문장을 새로 준비할 NULL과 NULL의 쓰임을 열마다 물음({@link #isPreparedForNull}, {@link #getNullUse}). NULL을 보내는
 *   INSERT는 NULL인 열이 달라도 같은 문장이다 (작업 1191, 같은 문서 "기본값이 있는 열의 NULL")
 * - 2026-12-29 Chromite: 값을 문장에 글로 쓸 때({@link #makeLiteral}) 읽지 못한 큰 값은 열 이름을 말하는 오류. NULL로 저장되고 성공으로
 *   끝났다 (작업 1020, 같은 문서 "읽지 못한 큰 값")
 * - 2026-12-29 Chromite: 값마다 다른 매개 변수의 글({@link DBDValueBinder})이 달라져도 문장을 새로 준비함({@link #getStatementForm}). 앞 행의 SRID로
 *   기하를 넣을 수 있었다. 글로 쓸 때 그 글도 함께 바꿈 (작업 1100, docs/chromite/swing-data-transfer.md "SQL Server의 기하 열")
 * - 2026-12-29 Chromite: NULL의 매개 변수도 처리기의 글({@link DBDValueBinder#makeNullBind})로 씀 (작업 1259, 같은 문서 "sql_variant의 값")
 * - 2026-12-30 Chromite: 일괄 처리를 할 수 없는 INSERT 변형({@link DBDInsertReplaceMethod#isBatchSupported})은 한 행씩 실행함
 *   (작업 1342, 같은 문서 "INSERT 변형이 넣지 않은 행")
*/
public abstract class ExecuteBatchImpl implements DBSDataManipulator.ExecuteBatch {

    private static final Log log = Log.getLog(ExecuteBatchImpl.class);

    static final String PARAMETER = "?";

    protected final DBSAttributeBase[] attributes;
    protected final List<Object[]> values = new ArrayList<>();
    protected final DBDDataReceiver keysReceiver;
    protected final boolean reuseStatement;
    // After a failed execution: the leading rows of values it already executed (they are not run again), and the rows
    // that failed (the failing row, or the rows of the failing batch), as indexes into values
    private int appliedRows;
    private int failedFrom;
    private int failedTo;
    // What the failed execution counted for the rows it executed, null when it executed none
    private DBCStatistics appliedStatistics;
    // Of the written attributes, null for one whose server refuses by itself. Asked anew for each execution
    private DBSAttributeValueGuard[] guards;

    /**
     * Constructs new batch
     * @param attributes array of attributes used in batch
     * @param keysReceiver keys receiver (or null)
     * @param reuseStatement true if engine should reuse single prepared statement for each execution.
     */
    protected ExecuteBatchImpl(@NotNull DBSAttributeBase[] attributes, @Nullable DBDDataReceiver keysReceiver, boolean reuseStatement)
    {
        this.attributes = attributes;
        this.keysReceiver = keysReceiver;
        this.reuseStatement = reuseStatement;
    }

    @NotNull
    @Override
    public DBSDataManipulator.ExecuteBatch add(@NotNull Object[] attributeValues) throws DBCException {
        if (!ArrayUtils.isEmpty(attributes) && ArrayUtils.isEmpty(attributeValues)) {
            throw new DBCException("Bad attribute values: " + Arrays.toString(attributeValues));
        }
        values.add(attributeValues);
        return this;
    }

    @NotNull
    @Override
    public DBCStatistics execute(@NotNull DBCSession session, @NotNull Map<String, Object> options) throws DBException {
        guards = getGuards(session);
        return processBatch(session, null, options);
    }

    @NotNull
    @Override
    public void generatePersistActions(@NotNull DBCSession session, @NotNull List<DBEPersistAction> actions, @NotNull Map<String, Object> options) throws DBException {
        guards = getGuards(session);
        processBatch(session, actions, options);
    }

    @NotNull
    private DBSAttributeValueGuard[] getGuards(@NotNull DBCSession session) {
        DBSAttributeValueGuard[] result = new DBSAttributeValueGuard[attributes.length];
        for (int i = 0; i < getWrittenAttributeCount(); i++) {
            DBSAttributeBase attribute = attributes[i] instanceof DBDAttributeBinding binding ? binding.getEntityAttribute() : attributes[i];
            if (attribute instanceof DBSAttributeValueGuard guard) {
                result[i] = guard.getSessionGuard(session, getNullUse(i));
            }
        }
        return result;
    }

    @Override
    public void skipFailedRows() {
        // The rows executed before the failure are not run again either: the caller goes on (and commits) without them
        // The failed rows always follow the executed ones
        values.subList(failedFrom, failedTo).clear();
        values.subList(0, appliedRows).clear();
        appliedRows = 0;
        failedFrom = 0;
        failedTo = 0;
    }

    @Override
    public void restoreAppliedRows() {
        appliedRows = 0;
        appliedStatistics = null;
    }

    @Override
    public int getRowCount() {
        return values.size();
    }

    @Override
    public int getAppliedRowCount() {
        return appliedRows;
    }

    @Override
    public int getFailedRowCount() {
        return failedTo - failedFrom;
    }

    @NotNull
    @Override
    public DBCStatistics takeAppliedStatistics() {
        DBCStatistics statistics = appliedStatistics == null ? new DBCStatistics() : appliedStatistics;
        appliedStatistics = null;
        return statistics;
    }

    /**
     * Records how an execution ended, for the next one and for the caller: completed (the rows are done), or failed
     * after executing the first {@code applied} rows, on the rows from {@code failFrom} to {@code failTo} (exclusive).
     */
    protected void finishExecution(boolean completed, @NotNull DBCStatistics statistics, int applied, int failFrom, int failTo) {
        if (completed) {
            appliedRows = 0;
            failedFrom = 0;
            failedTo = 0;
            appliedStatistics = null;
        } else {
            // Kept for Retry and the recovery: they go on from the failed row
            appliedStatistics = applied > appliedRows ? statistics : null;
            appliedRows = applied;
            failedFrom = failFrom;
            failedTo = failTo;
        }
    }

    /**
     * Execute batch OR generate batch script.
     * @param session    session
     * @param actions    script actions. If not null then no execution will be done
     * @param options
     * @return execution statistics
     * @throws DBCException
     */
    @NotNull
    DBCStatistics processBatch(@NotNull DBCSession session, @Nullable List<DBEPersistAction> actions, Map<String, Object> options) throws DBException
    {
        //session.getProgressMonitor().subTask("Save batch (" + values.size() + ")");
        DBDValueHandler[] handlers = new DBDValueHandler[attributes.length];
        for (int i = 0; i < attributes.length; i++) {
            if (attributes[i] instanceof DBDAttributeBinding) {
                handlers[i] = ((DBDAttributeBinding)attributes[i]).getValueHandler();
            } else {
                handlers[i] = DBUtils.findValueHandler(session, attributes[i]);
            }
        }

        boolean useBatch = session.getDataSource().getInfo().supportsBatchUpdates() && reuseStatement && !CommonUtils.toBoolean(options.get(DBSDataManipulator.OPTION_DISABLE_BATCHES));
        if (values.size() <= 1) {
            useBatch = false;
        }
        boolean skipBindValues = CommonUtils.toBoolean(options.get(DBSDataManipulator.OPTION_SKIP_BIND_VALUES));
        if (skipBindValues) {
            useBatch = false;
        }
        if (options.get(DBSDataManipulator.OPTION_INSERT_REPLACE_METHOD) instanceof DBDInsertReplaceMethod method && !method.isBatchSupported()) {
            useBatch = false;
        }

        DBCStatistics statistics = new DBCStatistics();
        DBCStatement statement = null;
        // Rows executed so far (a failed execution's executed rows are not run again) and the rows the next step may fail on
        int applied = appliedRows;
        int failFrom = applied;
        int failTo = applied;
        boolean completed = false;

        try {
            // Here we'll try to reuse prepared statement.
            // It makes a great sense in case of data transfer where we need millions of inserts.
            // We must be aware of nulls and of values with an own parameter text (getStatementForm) because actual insert
            // statements may differ depending on them.
            // So if row form isn't the same as in previous row we need to prepare new statement and restart batch.
            // Quite complicated but works.
            String[] prevForm = null;
            int statementsInBatch = 0;

            for (int rowIndex = applied; rowIndex < values.size(); rowIndex++) {
                Object[] rowValues = values.get(rowIndex);
                if (session.getProgressMonitor().isCanceled()) {
                    break;
                }
                if (rowIndex > 0 && rowIndex % 100 == 0) {
                    //session.getProgressMonitor().subTask("Save batch (" + rowIndex + " of " + values.size() + ")");
                }

                boolean reuse = !skipBindValues && reuseStatement;
                if (reuse) {
                    String[] form = getStatementForm(handlers, rowValues);
                    // Checked against the prepared statement, not the batch: without batches (rows executed one by one,
                    // or a script) the statement of other NULL columns was reused, kept the previous row's value for the
                    // new NULL column and shifted the following parameters
                    if (!Arrays.equals(prevForm, form) && statement != null) {
                        reuse = false;
                    }
                    prevForm = form;
                    if (!reuse && statement != null) {
                        // Flush batch
                        if (actions == null && statementsInBatch > 0) {
                            failFrom = applied;
                            failTo = rowIndex;
                            flushBatch(statistics, statement, 1);
                            applied = rowIndex;
                        }
                        DBUtils.closeSafely(statement);
                        statement = null;
                        statementsInBatch = 0;
                        reuse = true;
                    }
                }
                failFrom = rowIndex;
                failTo = rowIndex + 1;
                checkWrittenValues(rowValues);
                if (statement == null || !reuse) {
                    statement = prepareStatement(session, handlers, rowValues, options);
                    statistics.setQueryText(statement.getQueryString());
                    statistics.addStatementsCount();
                }
                try {
                    if (!skipBindValues) {
                        bindStatement(handlers, statement, rowValues);
                    }
                    if (actions == null) {
                        if (useBatch) {
                            statement.addToBatch();
                            statementsInBatch++;
                        } else {
                            // Execute each row separately
                            long startTime = System.currentTimeMillis();
                            executeStatement(statistics, statement);
                            applied = rowIndex + 1;
                            statistics.addExecuteTime(System.currentTimeMillis() - startTime);

                            long updatedRows = statement.getUpdateRowCount();

                            // Read keys
                            if (keysReceiver != null) {
                                try {
                                    readKeys(statement.getSession(), statement, keysReceiver);
                                } catch (Exception e) {
                                    log.warn("Error reading auto-generated keys", e);
                                }
                            }

                            // An error met here (a trigger that failed after its first count) is one of this row
                            applied = rowIndex;
                            updatedRows = statement.readOwnUpdateCount(updatedRows);
                            applied = rowIndex + 1;
                            countRows(statistics, 1, updatedRows);
                        }
                    } else {
                        String queryString = formatQueryParameters(session, statement.getQueryString(), handlers, rowValues);
                        actions.add(
                            new SQLDatabasePersistAction(
                                "Execute statement",
                                queryString));
                    }
                } finally {
                    if (!reuse && !useBatch) {
                        DBUtils.closeSafely(statement);
                    }
                }
            }

            if (statementsInBatch > 0) {
                if (actions == null) {
                    failFrom = applied;
                    failTo = values.size();
                    flushBatch(statistics, statement, 1);
                }
                DBUtils.closeSafely(statement);
                statement = null;
            }
            values.clear();
            completed = true;
        } finally {
            if (reuseStatement && statement != null) {
                DBUtils.closeSafely(statement);
            }
            finishExecution(completed, statistics, applied, failFrom, failTo);
        }

        return statistics;
    }

    /**
     * @return number of the leading attributes that are written, the others are the criteria of the row
     */
    protected int getWrittenAttributeCount() {
        return attributes.length;
    }

    /**
     * @return true if the statement for a NULL in the column is another one than for a value
     */
    protected boolean isPreparedForNull(int attributeIndex) {
        return true;
    }

    /**
     * What the text of a row's statement depends on. A statement can be used again for a row of the same form only: it would
     * write the row's geometry with the SRID of the row it was prepared for.
     *
     * @return the text of the parameter of each attribute, null for a NULL that makes another statement
     */
    @NotNull
    final String[] getStatementForm(@NotNull DBDValueHandler[] handlers, @NotNull Object[] rowValues) throws DBCException {
        String[] form = new String[rowValues.length];
        for (int i = 0; i < form.length; i++) {
            if (DBUtils.isNullValue(rowValues[i])) {
                form[i] = isPreparedForNull(i) ? null : getParameterText(attributes[i], handlers[i], null);
            } else {
                form[i] = i < getWrittenAttributeCount() ? getParameterText(attributes[i], handlers[i], rowValues[i]) : PARAMETER;
            }
        }
        return form;
    }

    /**
     * The text of a value's parameter in the statement: a question mark, which a binder may put into an expression.
     */
    @NotNull
    static String getParameterText(@NotNull DBSAttributeBase attribute, @NotNull DBDValueHandler handler, @Nullable Object value)
        throws DBCException {
        if (!(handler instanceof DBDValueBinder binder)) {
            return PARAMETER;
        }
        return DBUtils.isNullValue(value) ? binder.makeNullBind(attribute) : binder.makeQueryBind(attribute, value);
    }

    @NotNull
    protected DBSAttributeValueGuard.NullUse getNullUse(int attributeIndex) {
        return DBSAttributeValueGuard.NullUse.UPDATED;
    }

    /**
     * Refuses a value the server would store as another one without an error, and a key that may name another row.
     */
    protected final void checkWrittenValues(@NotNull Object[] rowValues) throws DBCException {
        for (int i = 0; i < rowValues.length; i++) {
            if (rowValues[i] instanceof DateTimeCustomValueHandler.RefusedText refused) {
                // Binding refuses it too, but a statement with literals binds nothing
                throw DBValueFormatting.getNotBoundError(refused, attributes[i]);
            }
            if (rowValues[i] instanceof RefusedValue refused) {
                throw refused.error();
            }
            if (i >= getWrittenAttributeCount()) {
                DBDUncertainTime.checkKeyValue(attributes[i], rowValues[i]);
                continue;
            }
            if (guards[i] != null) {
                guards[i].checkWrittenValue(rowValues[i]);
            }
        }
    }

    protected int getNextUsedParamIndex(Object[] attributeValues, int paramIndex) {
        paramIndex++;
        // we need to skip all nullable values because they are already set in the statement
        while (paramIndex < attributeValues.length && attributeValues[paramIndex] instanceof DBDNull) {
            paramIndex++;
        }
        return paramIndex;
    }

    /**
     * @throws DBCException a large value can't be read: the statement must not get another value in its place
     */
    @NotNull
    static String makeLiteral(
        @NotNull DBCSession session,
        @NotNull DBSAttributeBase attribute,
        @NotNull DBDValueHandler handler,
        @Nullable Object value
    ) throws DBCException {
        try {
            return SQLUtils.convertValueToSQL(session.getDataSource(), attribute, handler, value, DBDDisplayFormat.NATIVE, false);
        } catch (DBRuntimeException e) {
            throw new DBCException("Can't write the value of column '" + attribute.getName() + "'", e);
        }
    }

    /**
     * A literal in place of the whole text of the value's parameter.
     */
    @NotNull
    static String makeParameterLiteral(
        @NotNull DBCSession session,
        @NotNull DBSAttributeBase attribute,
        @NotNull DBDValueHandler handler,
        @Nullable Object value
    ) throws DBCException {
        String literal = makeLiteral(session, attribute, handler, value);
        String parameter = getParameterText(attribute, handler, value);
        int position = parameter.indexOf(PARAMETER);
        // A handler's own literal is already the whole value
        return position < 0 || parameter.equals(PARAMETER) || handler.getValueLiteral(session.getDataSource(), attribute, value) != null
            ? literal
            : parameter.substring(0, position) + literal + parameter.substring(position + 1);
    }

    String formatQueryParameters(
        DBCSession session, String queryString, DBDValueHandler[] handlers, Object[] rowValues
    ) throws DBCException {
        if (handlers.length == 0) {
            return queryString;
        }
        if (CommonUtils.isEmpty(queryString)) {
            return queryString;
        }
        int length = queryString.length();
        StringBuilder formatted = new StringBuilder(length * 2);
        int paramIndex = -1;

        for (int i = 0; i < length; i++) {
            char c = queryString.charAt(i);
            switch (c) {
                case '?': {
                    paramIndex = getNextUsedParamIndex(rowValues, paramIndex);
                    if (paramIndex >= handlers.length) {
                        log.error("Parameter index out of range (" + paramIndex + " > " + handlers.length + ")");
                        continue;
                    }
                    if (paramIndex < getWrittenAttributeCount()) {
                        String parameter = getParameterText(attributes[paramIndex], handlers[paramIndex], rowValues[paramIndex]);
                        int prefix = parameter.indexOf(PARAMETER);
                        if (prefix > 0 && queryString.startsWith(parameter, i - prefix)) {
                            formatted.setLength(formatted.length() - prefix);
                            formatted.append(makeParameterLiteral(
                                session, attributes[paramIndex], handlers[paramIndex], rowValues[paramIndex]));
                            i += parameter.length() - prefix - 1;
                            continue;
                        }
                    }
                    String paramValue = makeLiteral(
                        session, attributes[paramIndex], handlers[paramIndex], rowValues[paramIndex]);
                    if (paramIndex >= getWrittenAttributeCount() && !DBUtils.isNullValue(rowValues[paramIndex])) {
                        // A key is compared by the rules of its column (CAST(? AS varchar(8000))). The dialect may have a
                        // shorter form for a literal
                        SQLDialect dialect = session.getDataSource().getSQLDialect();
                        String operand = dialect.getRowKeyOperand(attributes[paramIndex], "?", rowValues[paramIndex]);
                        int prefix = operand.indexOf('?');
                        if (prefix >= 0 && queryString.startsWith(operand, i - prefix)) {
                            formatted.setLength(formatted.length() - prefix);
                            paramValue = dialect.getRowKeyOperand(attributes[paramIndex], paramValue, rowValues[paramIndex]);
                            i += operand.length() - prefix - 1;
                        }
                    }
                    formatted.append(paramValue);
                    continue;
                }
                case ':': {
                    // FIXME: process named parameters
                    break;
                }
                case '\'':
                case '"': {
                    formatted.append(c);
                    for (int k = i + 1; k < length; k++) {
                        char c2 = queryString.charAt(k);
                        if (c2 == c && queryString.charAt(k - 1) != '\\') {
                            i = k;
                            c = c2;
                            break;
                        } else {
                            formatted.append(c2);
                        }
                    }
                    break;
                }
            }
            formatted.append(c);
        }

        return formatted.toString();
    }

    /**
     * Whether the prepared statement leaves rows out without an error (INSERT IGNORE): only the driver's answer tells how many.
     */
    protected boolean isLeavingRowsOut() {
        return false;
    }

    /**
     * Counts what the rows of an executed statement became.
     *
     * @param rowsSent      rows the statement carried
     * @param rowsAnswered  affected rows as the driver told them, below zero when it did not
     */
    void countRows(@NotNull DBCStatistics statistics, int rowsSent, long rowsAnswered) {
        if (isLeavingRowsOut()) {
            statistics.addRowsLeftOut(rowsAnswered < 0 ? -1 : Math.max(0, rowsSent - rowsAnswered));
        }
        if (rowsAnswered < 0) {
            statistics.setRowsUpdatedPartial(true);
        } else {
            statistics.addRowsUpdated(rowsAnswered);
        }
    }

    void flushBatch(DBCStatistics statistics, DBCStatement statement, int rowsPerStatement) throws DBCException {
        long startTime = System.currentTimeMillis();
        long[] updatedRows = statement.executeStatementBatch();
        statistics.addExecuteTime(System.currentTimeMillis() - startTime);
        if (!ArrayUtils.isEmpty(updatedRows)) {
            for (long rows : updatedRows) {
                if (rows < 0 && !ArrayUtils.isEmpty(attributes) && !isLeavingRowsOut()) {
                    // In some cases (e.g. JDBC API) negative means "unknown".
                    // "Statement.SUCCESS_NO_INFO — the command was processed successfully, but the number of rows affected is unknown"
                    // But we are quite sure that it has to be the rows sent (an INSERT that fails on a row it can't insert,
                    // or an UPDATE or a DELETE of a single row)
                    // The exceptions are bulk delete (without WHERE condition) and an INSERT that leaves rows out
                    rows = rowsPerStatement;
                }
                countRows(statistics, rowsPerStatement, rows);
            }
        } else {
            countRows(statistics, rowsPerStatement, -1);
        }
        saveExecuteWarnings(statistics, statement);
    }

    protected void executeStatement(DBCStatistics statistics, DBCStatement statement) throws DBCException {
        statement.executeStatement();
        saveExecuteWarnings(statistics, statement);
    }

    private void saveExecuteWarnings(DBCStatistics statistics, DBCStatement statement) throws DBCException {
        Throwable[] warnings = statement.getStatementWarnings();
        if (warnings != null) {
            for (Throwable w : warnings) {
                statistics.addWarning(w);
            }
        }
    }

    @Override
    public void close()
    {
    }

    private void readKeys(@NotNull DBCSession session, @NotNull DBCStatement dbStat, @NotNull DBDDataReceiver keysReceiver)
        throws DBException
    {
        DBCResultSet dbResult;
        try {
            dbResult = dbStat.openGeneratedKeysResultSet();
        }
        catch (Throwable e) {
            log.debug("Error obtaining generated keys", e); //$NON-NLS-1$
            return;
        }
        if (dbResult == null) {
            return;
        }
        try (dbResult) {
            DBDDataReceiver.startFetchWorkflow(keysReceiver, session, dbResult, -1, -1);
            while (dbResult.nextRow()) {
                keysReceiver.fetchRow(session, dbResult);
            }
        }
    }

    @NotNull
    protected abstract DBCStatement prepareStatement(@NotNull DBCSession session, DBDValueHandler[] handlers, Object[] attributeValues, Map<String, Object> options) throws DBCException;

    protected abstract void bindStatement(@NotNull DBDValueHandler[] handlers, @NotNull DBCStatement statement, Object[] attributeValues) throws DBCException;


}
