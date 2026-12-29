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
package com.seizia.chromite.model.sql.generator.resultset;

import org.jkiss.code.NotNull;
import org.jkiss.code.Nullable;
import org.jkiss.dbeaver.DBException;
import com.seizia.chromite.DBRuntimeException;
import com.seizia.chromite.model.DBPDataKind;
import com.seizia.chromite.model.DBPDataSource;
import com.seizia.chromite.model.DBPEvaluationContext;
import com.seizia.chromite.model.DBUtils;
import com.seizia.chromite.model.data.*;
import com.seizia.chromite.model.runtime.DBRProgressMonitor;
import com.seizia.chromite.model.sql.SQLUtils;
import com.seizia.chromite.model.sql.generator.SQLGeneratorBase;
import com.seizia.chromite.model.struct.DBSAttributeBase;
import com.seizia.chromite.model.struct.DBSEntity;
import com.seizia.chromite.model.struct.DBSEntityAttribute;
import org.jkiss.utils.ArrayUtils;

import java.util.ArrayList;
import java.util.Collection;
import java.util.Collections;
import java.util.List;

/**
 * Generators of statements from the selected rows of a result set (Generate SQL in the result grid).
 *
 * 설계: 문장을 만들 뿐 실행하지 않는다. 키가 없는 결과에서 쓸 수 없는 문장(WHERE 없는 UPDATE처럼 테이블 전체를 바꾸게 되는 문장)은
 * 생성기가 {@link #isUniqueKeyRequired}로 알리고 화면이 그 항목을 끈다.
 *
 * 변경 이력:
 * - 2026-11-08 Chromite: {@link #isUniqueKeyRequired}, 결과의 원본 테이블 열만 고르는 {@link #getTableColumns}
 *   (MERGE·INSERT 대체 방식 생성기용) (docs/chromite/swing-result-generate-sql.md)
 * - 2026-12-27 Chromite: 키 조건의 값을 방언의 {@code getRowKeyOperand}로 씀({@link #appendKeyValue}). SQL Server의 {@code varchar} 키에
 *   {@code N'ss'}로 써서 실행하면 {@code ss}와 {@code ß} 행이 함께 바뀌었다 (작업 856, docs/chromite/swing-result-generate-sql.md
 *   "키 조건의 문자 값")
 * - 2026-12-28 Chromite: 행에 있는지 알 수 없는 시각({@link DBDUncertainTime})이 키인 문장은 만들지 않음 (작업 983,
 *   docs/chromite/missing-times.md)
 * - 2026-12-28 Chromite: 문장에는 결과가 이어진 테이블 열만({@link #selectTableColumns}), 그 열의 이름으로 씀. {@code SELECT u AS i}의
 *   UPDATE·INSERT·SELECT가 별칭 {@code i}를 써서 실행하면 다른 열이 바뀌었다 (작업 1021, docs/chromite/swing-result-generate-sql.md "열의 이름")
 * - 2026-12-29 Chromite: 읽지 못한 큰 값이 있으면 문장을 만들지 않음. 전에는 NULL이나 화면의 글({@code [CLOB]})이 들어갔다 (작업 1020,
 *   docs/chromite/swing-data-transfer.md "읽지 못한 큰 값")
 */
public abstract class SQLGeneratorResultSet extends SQLGeneratorBase<DBDResultSetDataProvider> {

    @NotNull
    public DBDResultSetDataProvider getDataProvider() {
        return objects.getFirst();
    }

    /**
     * Whether the statement needs a unique key of the result's table ({@link DBDResultSetDataProvider#getDefaultRowIdentifier}):
     * without one it would change other rows than the selected ones, or would not be valid SQL.
     */
    public boolean isUniqueKeyRequired() {
        return false;
    }

    /**
     * The visible result columns that a statement can write to the table.
     */
    @NotNull
    protected List<DBDAttributeBinding> getTableColumns(@NotNull DBDResultSetDataProvider dataProvider, @NotNull DBSEntity table)
        throws DBException {
        List<DBDAttributeBinding> columns = selectTableColumns(dataProvider.getVisibleAttributes(), table);
        columns.removeIf(column -> DBUtils.isPseudoAttribute(column.getEntityAttribute()) || DBUtils.isHiddenObject(column.getEntityAttribute()));
        return columns;
    }

    /**
     * The result columns that are columns of the table: an expression or a column of another table has no place in a
     * statement on the table. A column that the result shows twice is taken once.
     */
    @NotNull
    static List<DBDAttributeBinding> selectTableColumns(@NotNull List<DBDAttributeBinding> bindings, @Nullable DBSEntity table) {
        List<DBDAttributeBinding> columns = new ArrayList<>();
        for (DBDAttributeBinding binding : bindings) {
            DBSEntityAttribute attribute = binding.getEntityAttribute();
            if (attribute != null && attribute.getParentObject() == table
                && columns.stream().noneMatch(column -> column.getEntityAttribute() == attribute)) {
                columns.add(binding);
            }
        }
        return columns;
    }

    /**
     * The name of the column in the table: the result may show it under an alias.
     */
    @NotNull
    static String getColumnName(@NotNull DBSAttributeBase attribute) {
        return DBUtils.getObjectFullName(
            attribute instanceof DBDAttributeBinding binding ? binding.getAttribute() : attribute, DBPEvaluationContext.DML);
    }

    protected abstract void generateSQL(
        @NotNull DBRProgressMonitor monitor,
        @NotNull StringBuilder sql,
        @NotNull DBDResultSetDataProvider dataProvider
    ) throws DBException;

    @NotNull
    protected Collection<? extends DBSAttributeBase> getAllAttributes(
        @NotNull DBRProgressMonitor monitor,
        @NotNull DBDResultSetDataProvider dataProvider
    ) throws DBException {
        return selectTableColumns(dataProvider.getVisibleAttributes(), dataProvider.getSingleSource());
    }

    void appendKeyConditions(
        @NotNull StringBuilder sql,
        @NotNull Collection<DBDAttributeBinding> keyAttributes,
        @NotNull DBDValueRow firstRow
    ) throws DBException {
        Object[] values = firstRow.getValues();
        if (!ArrayUtils.isEmpty(values)) {
            Object firstCellValue = values[0];
            if (firstCellValue instanceof DBDDocument document) {
                Object idName = document.getDocumentProperty(DBDDocument.PROP_ID_ATTRIBUTE_NAME);
                Object documentId = document.getDocumentId();
                if (idName != null && documentId != null) {
                    sql.append(idName).append(" = ").append(
                        SQLUtils.quoteString(getDataProvider().getSingleSource(), documentId.toString())
                    );
                    return;
                }
            }
        }
        boolean hasAttr = false;
        for (DBDAttributeBinding attr : keyAttributes) {
            if (hasAttr) {
                sql.append(" AND ");
            }
            appendValueCondition(getDataProvider(), sql, attr, firstRow);
            hasAttr = true;
        }
    }

    @Override
    protected List<DBDAttributeBinding> getKeyAttributes(
        @NotNull DBRProgressMonitor monitor,
        @NotNull DBDResultSetDataProvider dataProvider
    ) throws DBException {
        final DBDRowIdentifier rowIdentifier = dataProvider.getDefaultRowIdentifier();
        if (rowIdentifier == null) {
            return Collections.emptyList();
        }
        return rowIdentifier.getAttributes();
    }

    private void appendValueCondition(
        @NotNull DBDResultSetDataProvider dataProvider,
        @NotNull StringBuilder sql,
        @NotNull DBDAttributeBinding binding,
        @NotNull DBDValueRow firstRow
    ) throws DBException {
        Object value = dataProvider.getCellValue(binding, firstRow);
        sql.append(getColumnName(binding));
        if (DBUtils.isNullValue(value)) {
            sql.append(" IS NULL");
        } else {
            sql.append("=");
            appendKeyValue(dataProvider, sql, binding, firstRow, true);
        }
    }

    /**
     * The value of a column that the statement finds the row by. A value that the statement stores is written by
     * {@link #appendAttributeValue}.
     */
    protected void appendKeyValue(
        @NotNull DBDResultSetDataProvider dataProvider,
        @NotNull StringBuilder sql,
        @NotNull DBDAttributeBinding binding,
        @NotNull DBDValueRow row,
        boolean isInCondition
    ) throws DBException {
        Object value = dataProvider.getCellValue(binding, row);
        DBDUncertainTime.checkKeyValue(binding, value);
        StringBuilder literal = new StringBuilder();
        appendAttributeValue(dataProvider, literal, binding, row, isInCondition);
        sql.append(DBUtils.isNullValue(value) ? literal
            : binding.getDataSource().getSQLDialect().getRowKeyOperand(binding, literal.toString(), value));
    }

    protected void appendAttributeValue(
        @NotNull DBDResultSetDataProvider dataProvider,
        @NotNull StringBuilder sql,
        @NotNull DBDAttributeBinding binding,
        @NotNull DBDValueRow row,
        boolean isInCondition
    ) throws DBException {
        DBPDataSource dataSource = binding.getDataSource();
        Object value = dataProvider.getCellValue(binding, row);
        DBSAttributeBase attribute = binding.getAttribute();
        try {
            appendAttributeValue(sql, dataSource, attribute, value, isInCondition);
        } catch (DBRuntimeException e) {
            throw new DBException("Can't write the value of column '" + attribute.getName() + "'", e);
        }
    }

    private void appendAttributeValue(
        @NotNull StringBuilder sql,
        @NotNull DBPDataSource dataSource,
        @NotNull DBSAttributeBase attribute,
        @Nullable Object value,
        boolean isInCondition
    ) {
        if (attribute.getDataKind() == DBPDataKind.DATETIME && isUseCustomDataFormat()) {
            sql.append(SQLUtils.quoteString(
                dataSource,
                SQLUtils.convertValueToSQL(
                    dataSource,
                    attribute,
                    DBUtils.findValueHandler(dataSource, attribute),
                    value,
                    DBDDisplayFormat.UI,
                    isInCondition
                )
            ));
        } else {
            sql.append(
                SQLUtils.convertValueToSQL(dataSource, attribute, value));
        }
    }
}
