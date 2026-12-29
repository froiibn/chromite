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
package com.seizia.chromite.model.impl.jdbc.data.handlers;

import org.jkiss.code.NotNull;
import org.jkiss.code.Nullable;
import com.seizia.chromite.model.DBValueFormatting;
import com.seizia.chromite.model.data.DBDCollection;
import com.seizia.chromite.model.data.DBDComplexValue;
import com.seizia.chromite.model.data.DBDComposite;
import com.seizia.chromite.model.data.DBDValue;
import com.seizia.chromite.model.exec.DBCException;
import com.seizia.chromite.model.exec.DBCResultSet;
import com.seizia.chromite.model.exec.DBCSession;
import com.seizia.chromite.model.exec.DBCStatement;
import com.seizia.chromite.model.exec.jdbc.JDBCPreparedStatement;
import com.seizia.chromite.model.exec.jdbc.JDBCResultSet;
import com.seizia.chromite.model.exec.jdbc.JDBCSession;
import com.seizia.chromite.model.impl.data.BaseValueHandler;
import com.seizia.chromite.model.impl.data.formatters.DateTimeDataFormatter;
import com.seizia.chromite.model.impl.jdbc.JDBCDataSource;
import com.seizia.chromite.model.messages.ModelMessages;
import com.seizia.chromite.model.struct.DBSDataType;
import com.seizia.chromite.model.struct.DBSTypedObject;

import java.math.BigDecimal;
import java.sql.SQLException;

/**
 * Base JDBC value handler
 *
 * 변경 이력:
 * - 2026-12-28 Chromite: 글자로 저장할 값의 글자를 정하는 {@link #getTextForm}. 글자로 나타낼 수 없는 값은 Java 객체 이름이 저장되었다
 *   (작업 980, docs/chromite/swing-data-transfer.md "기하 값")
 * - 2026-12-28 Chromite: 소수의 글자에 지수를 쓰지 않음(1E+10) (작업 992, 같은 문서 "이진 열과 CLOB에 넣는 수")
 * - 2026-12-29 Chromite: 배열과 복합 값은 원본 DB의 글({@link JDBCDataSource#getServerText}). 앱의 글 {@code {'a','b'}}가 저장되었다
 *   (작업 1199, 같은 문서 "글자 열에 넣는 배열과 복합 값")
 * - 2026-12-29 Chromite: {@link #checkValueToBind}: 다른 DB에서 온 값을 처리기마다 바인딩하기 전에 거절할 자리
 *   (작업 1260, docs/chromite/array-text.md)
 */
public abstract class JDBCAbstractValueHandler extends BaseValueHandler {

    @Override
    public final Object fetchValueObject(
        @NotNull DBCSession session,
        @NotNull DBCResultSet resultSet,
        @NotNull DBSTypedObject type,
        int index
    ) throws DBCException {
        try {
            if (resultSet instanceof JDBCResultSet) {
                // JDBC uses 1-based indexes
                return fetchColumnValue(session, (JDBCResultSet) resultSet, type, index + 1);
            } else {
                return resultSet.getAttributeValue(index);
            }
        }
        catch (SQLException e) {
            throw new DBCException(e, session.getExecutionContext());
        }
    }

    @Override
    public final void bindValueObject(
        @NotNull DBCSession session,
        @NotNull DBCStatement statement,
        @NotNull DBSTypedObject columnMetaData,
        int index,
        @Nullable Object value
    ) throws DBCException {
        try {
            checkValueToBind(value);
            // JDBC uses 1-based indexes
            this.bindParameter((JDBCSession) session, (JDBCPreparedStatement) statement, columnMetaData, index + 1, value);
        }
        catch (SQLException e) {
            throw new DBCException(ModelMessages.model_jdbc_exception_could_not_bind_statement_parameter, e);
        }
    }

    /**
     * The text of a value for a text column. A value of a type that has no text form is refused: {@code toString()} would
     * give the name of its Java class.
     */
    @NotNull
    protected static String getTextForm(@NotNull Object value, @NotNull DBSTypedObject type) throws DBCException {
        if (value instanceof DBDComplexValue complex) {
            // Of the database the value comes from, which may be another one than the column's
            DBSDataType valueType = complex instanceof DBDCollection collection ? collection.getComponentType()
                : complex instanceof DBDComposite composite ? composite.getDataType() : null;
            if (valueType != null && valueType.getDataSource() instanceof JDBCDataSource dataSource) {
                String serverText = dataSource.getServerText(complex);
                if (serverText != null) {
                    return serverText;
                }
            }
        }
        // A decimal as its digits, without an exponent
        String text = value instanceof BigDecimal number ? number.toPlainString() : DateTimeDataFormatter.toText(value);
        Object rawValue = value instanceof DBDValue wrapped ? wrapped.getRawValue() : null;
        if (text.equals(getObjectName(value)) || rawValue != null && text.equals(getObjectName(rawValue))) {
            throw DBValueFormatting.getNotBoundError(value, type);
        }
        return text;
    }

    @NotNull
    private static String getObjectName(@NotNull Object value) {
        // As Object.toString() writes it
        return value.getClass().getName() + "@" + Integer.toHexString(value.hashCode());
    }

    /**
     * Refuses a value that this handler can't store as it is. Before {@link #bindParameter}, which subclasses replace.
     */
    protected void checkValueToBind(@Nullable Object value) throws DBCException {
    }

    @Nullable
    protected abstract Object fetchColumnValue(
        @NotNull DBCSession session,
        @NotNull JDBCResultSet resultSet,
        @NotNull DBSTypedObject type,
        int index
    ) throws DBCException, SQLException;

    /**
     * Binds parameter value
     * @param session       session
     * @param statement     statement
     * @param paramType     parameter type
     * @param paramIndex    parameter index (1-based)
     * @param value         parameter value
     */
    protected abstract void bindParameter(
        @NotNull JDBCSession session,
        @NotNull JDBCPreparedStatement statement,
        @NotNull DBSTypedObject paramType,
        int paramIndex,
        @Nullable Object value
    ) throws DBCException, SQLException;

}