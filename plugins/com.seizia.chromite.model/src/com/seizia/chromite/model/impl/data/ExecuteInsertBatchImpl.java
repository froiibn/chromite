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

import org.eclipse.core.runtime.Assert;
import org.jkiss.code.NotNull;
import org.jkiss.code.Nullable;
import org.jkiss.dbeaver.DBException;
import com.seizia.chromite.model.DBPDataSource;
import com.seizia.chromite.model.DBUtils;
import com.seizia.chromite.model.data.*;
import com.seizia.chromite.model.edit.DBEPersistAction;
import com.seizia.chromite.model.exec.*;
import com.seizia.chromite.model.impl.sql.BaseInsertMethod;
import com.seizia.chromite.model.sql.SQLConstants;
import com.seizia.chromite.model.sql.SQLUtils;
import com.seizia.chromite.model.struct.DBSAttributeBase;
import com.seizia.chromite.model.struct.DBSAttributeValueGuard;
import com.seizia.chromite.model.struct.DBSDataManipulator;
import com.seizia.chromite.model.struct.DBSEntityAttribute;
import com.seizia.chromite.model.struct.DBStructUtils;
import com.seizia.chromite.model.struct.rdb.DBSTable;
import org.jkiss.utils.CommonUtils;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.StringJoiner;

/**
 * Inserts the rows one statement per row (in JDBC batches), with the insert replace method of the destination.
 *
 * 설계: 한 행씩 넣을 때 값이 NULL인 열은 INSERT 열 목록에서 빼서 데이터베이스가 기본값을 쓰게 한다. {@link DBSDataManipulator#OPTION_WRITE_NULLS}로
 * 넣는 행(데이터 옮기기, NULL을 준 그리드의 새 행)의 NULL은 값이므로 보내고, 보내면 문장이 실패하거나 실패할지 모르는 열만 뺀다({@link #isNullWritable}). 중복 키일 때의 갱신 절
 * ({@link DBDInsertReplaceMethod#getTrailingClause})에는 그렇게 뺀 열 가운데 데이터베이스가 값을 만드는 열(identity, serial·AUTO_INCREMENT,
 * 생성 열)을 넘기지 않는다. 갱신 절에서 그 열의 값({@code EXCLUDED}, {@code VALUES()})은 새 행에 만든 값이라 충돌한 행의 번호를 바꾸고,
 * 생성 열은 갱신을 거절한다. 뺀 다른 열은 넘긴다: 충돌한 행도 새 행과 같은 값(기본값, 없으면 NULL)이 된다.
 * 여러 행 INSERT({@link ExecuteBatchWithMultipleInsert})의 문장 하나에는 빼는 열이 같은 행만 들어가므로 같은 규칙이 문장의 모든 행에 맞는다.
 *
 * 변경 이력:
 * - 2026-12-19 Chromite: 갱신 절에서 INSERT가 뺀 identity·serial·AUTO_INCREMENT·생성 열을 뺌. 충돌한 행의 값이 새 시퀀스 값으로 바뀌고,
 *   ALWAYS identity·생성 열이 있으면 모든 행이 428C9·3105로 실패했다 (결함 477, docs/chromite/swing-data-transfer.md "중복 키일 때 갱신")
 * - 2026-12-19 Chromite: 여러 행 INSERT에서도 문장의 어느 행이든 NULL을 보내는 그런 열을 갱신 절에서 뺌. MySQL에서 충돌한 행의 번호가 새
 *   AUTO_INCREMENT 값으로 바뀌었다(id 1→3) (결함 482, 같은 문서 "중복 키일 때 갱신")
 * - 2026-12-27 Chromite: 행을 오류 없이 빼는 변형(INSERT IGNORE 등)이 넣지 않은 행을 셈({@link #isLeavingRowsOut}) (작업 919,
 *   docs/chromite/swing-data-transfer.md "INSERT 변형이 넣지 않은 행")
 * - 2026-12-28 Chromite: 한 행의 값을 넘기는 부분을 {@link #bindRow}로 나눔. {@link ExecuteBatchWithInsertRequests}가 요청 하나에 여러 행을 넣는다
 *   (작업 959, 같은 문서 "트리거가 결과를 내는 테이블")
 * - 2026-12-29 Chromite: {@link DBSDataManipulator#OPTION_WRITE_NULLS}이면 NULL을 보냄. 옮긴 행의 NULL 대신 대상 열의 기본값이 저장되고 성공으로
 *   끝났다 (작업 1191, 같은 문서 "기본값이 있는 열의 NULL")
 * - 2026-12-29 Chromite: 여러 행 INSERT도 열을 빼므로 문장 만들기를 한 행과 같게 함. {@link #beforeInsert}
 *   (작업 1228, 같은 문서 "여러 행 INSERT와 NULL")
 * - 2026-12-29 Chromite: 매개 변수의 글은 {@link ExecuteBatchImpl#getParameterText}가 만듦. 값을 글로 쓰는 문장에 매개 변수가 남던 것도 고침
 *   (작업 1100, docs/chromite/swing-data-transfer.md "SQL Server의 기하 열")
 * - 2026-12-29 Chromite: 넣을 열이 없는 행도 기본값의 행을 넣음. "/ by zero"로 멈췄다 (작업 1269,
 *   docs/chromite/swing-data-transfer.md "모든 열을 건너뛴 테이블")
 * - 2026-12-30 Chromite: 변형이 테이블을 거절하면 그 이유로 실패함 (작업 1342, 같은 문서 "INSERT 변형이 넣지 않은 행")
 */
public class ExecuteInsertBatchImpl extends ExecuteBatchImpl {

    private DBCSession session;
    private final DBCExecutionSource source;
    private DBSTable table;
    private boolean useUpsert;
    private boolean allNulls;
    private boolean allColumnsDefault;
    private boolean leavingRowsOut;
    // By column, whether the present execution sends a NULL. Otherwise the INSERT is without the column
    private final boolean[] nullsWritten;

    /**
     * Constructs new batch
     *
     * @param attributes     array of attributes used in batch
     * @param keysReceiver   keys receiver (or null)
     * @param reuseStatement true if engine should reuse single prepared statement for each execution.
     */
    public ExecuteInsertBatchImpl(@NotNull DBSAttributeBase[] attributes, @Nullable DBDDataReceiver keysReceiver, boolean reuseStatement, @NotNull DBCSession session, @NotNull final DBCExecutionSource source, @NotNull DBSTable table, boolean useUpsert) {
        super(attributes, keysReceiver, reuseStatement);
        this.session = session;
        this.source = source;
        this.table = table;
        this.useUpsert = useUpsert;
        this.nullsWritten = new boolean[attributes.length];
    }

    @NotNull
    @Override
    public DBCStatistics execute(@NotNull DBCSession session, @NotNull Map<String, Object> options) throws DBException {
        readNullOption(session, options);
        return super.execute(session, options);
    }

    @Override
    public void generatePersistActions(
        @NotNull DBCSession session,
        @NotNull List<DBEPersistAction> actions,
        @NotNull Map<String, Object> options
    ) throws DBException {
        readNullOption(session, options);
        super.generatePersistActions(session, actions, options);
    }

    private void readNullOption(@NotNull DBCSession session, @NotNull Map<String, Object> options) {
        boolean writeNulls = CommonUtils.toBoolean(options.get(DBSDataManipulator.OPTION_WRITE_NULLS));
        boolean skipBindValues = CommonUtils.toBoolean(options.get(DBSDataManipulator.OPTION_SKIP_BIND_VALUES));
        for (int i = 0; i < attributes.length; i++) {
            nullsWritten[i] = isNullWritten(attributes[i], writeNulls) && (skipBindValues || isNullBindable(session, attributes[i]));
        }
    }

    /**
     * Whether a NULL of the column is sent. Otherwise the INSERT is without the column.
     *
     * @param writeNulls {@link DBSDataManipulator#OPTION_WRITE_NULLS}
     */
    boolean isNullWritten(@NotNull DBSAttributeBase attribute, boolean writeNulls) {
        return writeNulls && isNullWritable(attribute);
    }

    /**
     * The handler of a type the driver bundle doesn't know binds nothing, not even NULL.
     */
    private static boolean isNullBindable(@NotNull DBCSession session, @NotNull DBSAttributeBase attribute) {
        DBDValueHandler handler = attribute instanceof DBDAttributeBinding binding
            ? binding.getValueHandler()
            : DBUtils.findValueHandler(session, attribute);
        return !(handler instanceof DefaultValueHandler);
    }

    /**
     * Whether the column surely accepts NULL as a value. A view doesn't tell it of the columns under it, and a column whose
     * value the database makes would lose that value.
     */
    private boolean isNullWritable(@NotNull DBSAttributeBase attribute) {
        DBSAttributeBase column = getColumn(attribute);
        return column instanceof DBSEntityAttribute entityAttribute
            && entityAttribute.isNullabilityKnown()
            && !entityAttribute.isRequired()
            && !isMadeByDatabase(entityAttribute)
            && !table.isView();
    }

    @Nullable
    static DBSAttributeBase getColumn(@NotNull DBSAttributeBase attribute) {
        return attribute instanceof DBDAttributeBinding binding ? binding.getEntityAttribute() : attribute;
    }

    /**
     * Whether the INSERT of a row is without the column because of its value.
     */
    protected final boolean isLeftOut(int attributeIndex, @Nullable Object value) {
        return DBUtils.isNullValue(value) && !nullsWritten[attributeIndex];
    }

    protected int getNextUsedParamIndex(Object[] attributeValues, int paramIndex) {
        paramIndex++;
        DBSAttributeBase attribute = attributes[paramIndex];
        while (DBUtils.isPseudoAttribute(attribute) || (!allNulls && isLeftOut(paramIndex, attributeValues[paramIndex]))) {
            paramIndex++;
        }
        return paramIndex;
    }

    @NotNull
    @Override
    protected DBCStatement prepareStatement(@NotNull DBCSession session, DBDValueHandler[] handlers, Object[] attributeValues, Map<String, Object> options) throws DBCException {
        StringBuilder queryForStatement = prepareQueryForStatement(session, handlers, attributeValues, attributes, table, options);
        // Execute. USe plain statement if binding was disabled
        boolean skipBindValues = CommonUtils.toBoolean(options.get(DBSDataManipulator.OPTION_SKIP_BIND_VALUES));
        DBCStatement dbStat = session.prepareStatement(
            skipBindValues ? DBCStatementType.SCRIPT : DBCStatementType.QUERY,
            queryForStatement.toString(),
            false,
            false,
            keysReceiver != null);
        dbStat.setStatementSource(source);
        return dbStat;
    }

    @Override
    protected void bindStatement(@NotNull DBDValueHandler[] handlers, @NotNull DBCStatement statement, Object[] attributeValues) throws DBCException {
        bindRow(handlers, statement, attributeValues, 0);
    }

    /**
     * Binds a row whose columns left out are those of the row the statement was prepared for.
     *
     * @param paramIndex the row's first parameter in the statement
     * @return the first parameter of the next row
     */
    int bindRow(
        @NotNull DBDValueHandler[] handlers,
        @NotNull DBCStatement statement,
        @NotNull Object[] attributeValues,
        int paramIndex
    ) throws DBCException {
        if (allColumnsDefault) {
            // There is nothing to bind in this statement
            return paramIndex;
        }
        for (int k = 0; k < handlers.length; k++) {
            DBSAttributeBase attribute = attributes[k];
            if (DBUtils.isPseudoAttribute(attribute) || (!allNulls && isLeftOut(k, attributeValues[k]))) {
                continue;
            }
            if (allNulls && attributeHasDefaultValue(attribute)) {
                continue;
            }
            handlers[k].bindValueObject(statement.getSession(), statement, attribute, paramIndex++, attributeValues[k]);
            if (session.getProgressMonitor().isCanceled()) {
                break;
            }
        }
        return paramIndex;
    }

    @Override
    protected boolean isPreparedForNull(int attributeIndex) {
        return !nullsWritten[attributeIndex];
    }

    @NotNull
    @Override
    protected DBSAttributeValueGuard.NullUse getNullUse(int attributeIndex) {
        return nullsWritten[attributeIndex] ? DBSAttributeValueGuard.NullUse.INSERTED : DBSAttributeValueGuard.NullUse.LEFT_OUT;
    }

    @Override
    protected boolean isLeavingRowsOut() {
        return leavingRowsOut;
    }

    /**
     * How many rows the values of a statement are. A row without columns has a statement of its own.
     */
    final int getRowCount(@NotNull Object[] attributeValues) {
        return attributes.length == 0 ? 1 : attributeValues.length / attributes.length;
    }

    /**
     * Called before an INSERT of other columns than the last one is prepared.
     *
     * @param firstRow values of the statement's first row; all its rows are without the same columns
     */
    protected void beforeInsert(@NotNull DBCSession session, @NotNull Object[] firstRow) throws DBCException {
    }

    StringBuilder prepareQueryForStatement(
        @NotNull DBCSession session,
        DBDValueHandler[] handlers,
        Object[] attributeValues,
        DBSAttributeBase[] attributes,
        DBSTable table,
        Map<String, Object> options) throws DBCException {

        allColumnsDefault = false;
        
        Assert.isLegal(attributes.length == handlers.length);
        // One row, or several rows of the same columns one after another. A row without columns gets the defaults
        Assert.isLegal(attributes.length == 0 || attributeValues.length % attributes.length == 0);

        // Make query
        String tableName = DBUtils.getEntityScriptName(table, options);
        StringBuilder query = new StringBuilder(200);

        DBDInsertReplaceMethod method = (DBDInsertReplaceMethod) options.get(DBSDataManipulator.OPTION_INSERT_REPLACE_METHOD);
        if (method == null) {
            method = new BaseInsertMethod();
        }

        leavingRowsOut = !useUpsert && method.isLeavingRowsOut();
        if (useUpsert) {
            query.append(SQLConstants.KEYWORD_UPSERT).append(" INTO");
        } else {
            try {
                query.append(method.getOpeningClause(session.getProgressMonitor(), table));
            } catch (DBException e) {
                throw new DBCException(e.getMessage(), e);
            }
        }
        query.append(" ").append(tableName).append(" ("); //$NON-NLS-1$ //$NON-NLS-2$


        // Of the columns that would be left out: an INSERT needs at least one column
        allNulls = true;
        for (int i = 0; i < attributes.length; i++) {
            if (!isLeftOut(i, attributeValues[i])) {
                allNulls = false;
                break;
            }
        }
        beforeInsert(session, attributeValues);
        DBPDataSource dataSource = session.getDataSource();
        if (allNulls && method instanceof BaseInsertMethod && !useUpsert && dataSource.getSQLDialect().supportsInsertAllDefaultValuesStatement()) {
            allColumnsDefault = true;
            query.setLength(0);
            query.append("INSERT INTO ").append(tableName).append(" DEFAULT VALUES");
            return query;
        }
        boolean hasKey = false;
        List<Integer> usedAttributes = new ArrayList<Integer>();
        // The columns the replace method's update part sets (ON CONFLICT DO UPDATE SET, ON DUPLICATE KEY UPDATE). A column left
        // out of the INSERT gets the value the database makes for the new row there (EXCLUDED, VALUES()): the next identity or
        // sequence value would renumber the existing row, and a generated column refuses the update. Other left-out columns
        // stay: they get what the INSERT writes for a new row (the default, else NULL).
        List<DBSAttributeBase> updatedAttributes = new ArrayList<>(attributes.length);
        for (int i = 0; i < attributes.length; i++) {
            DBSAttributeBase attribute = attributes[i];
            boolean leftOut = !allNulls && isLeftOut(i, attributeValues[i]);
            if (!leftOut || !isMadeByDatabase(attribute)) {
                updatedAttributes.add(attribute);
            }
            if (DBUtils.isPseudoAttribute(attribute) || leftOut) {
                continue;
            }
            if (hasKey) query.append(","); //$NON-NLS-1$
            hasKey = true;
            String attributeName = DBStructUtils.getAttributeName(attribute);
            query.append(attributeName);
            usedAttributes.add(i);
        }
        query.append(")\n\tVALUES "); //$NON-NLS-1$
        
        int usedAttributesArr[] = usedAttributes.stream().mapToInt(Integer::intValue).toArray();

        StringJoiner valuesPart = new StringJoiner(",");
        boolean skipBindValues = CommonUtils.toBoolean(options.get(DBSDataManipulator.OPTION_SKIP_BIND_VALUES));
        for (int i = 0; i < getRowCount(attributeValues); i++) {
            StringJoiner rowValuesPart = new StringJoiner(",", "(", ")");
            for (int j : usedAttributesArr) {
                DBSAttributeBase attribute = attributes[j];
                DBDValueHandler valueHandler = handlers[j];
                int k = i * attributes.length + j;
                if (skipBindValues) {
                    rowValuesPart.add(makeParameterLiteral(session, attribute, valueHandler, attributeValues[k]));
                } else if (allNulls && attributeHasDefaultValue(attribute)) {
                    rowValuesPart.add("DEFAULT");
                } else {
                    rowValuesPart.add(getParameterText(attribute, valueHandler, attributeValues[k]));
                }
            }
            valuesPart.add(rowValuesPart.toString());
        }

        query.append(valuesPart);
        
        String trailingClause = method.getTrailingClause(session.getProgressMonitor(), table, updatedAttributes.toArray(new DBSAttributeBase[0]));
        if (trailingClause != null) {
            query.append(trailingClause);
        }

        return query;
    }

    /**
     * A column whose value the database makes when the INSERT leaves it out: an identity, a sequence default (serial,
     * AUTO_INCREMENT) or a generated column.
     */
    static boolean isMadeByDatabase(@NotNull DBSAttributeBase attribute) {
        return attribute.isAutoGenerated() || DBExecUtils.isGeneratedAlways(attribute);
    }

    private boolean attributeHasDefaultValue(@NotNull DBSAttributeBase attribute) {
        if (DBUtils.isPseudoAttribute(attribute) || DBUtils.isHiddenObject(attribute)) {
            return false;
        }
        if (attribute instanceof DBDAttributeBinding) {
            DBSEntityAttribute entityAttribute = ((DBDAttributeBinding) attribute).getEntityAttribute();
            return entityAttribute != null && (CommonUtils.isNotEmpty(entityAttribute.getDefaultValue()));
        }
        return false;
    }
}
