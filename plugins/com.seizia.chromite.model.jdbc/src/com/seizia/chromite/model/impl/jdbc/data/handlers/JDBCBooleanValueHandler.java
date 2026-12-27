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
import com.seizia.chromite.model.DBUtils;
import com.seizia.chromite.model.DBValueFormatting;
import com.seizia.chromite.model.data.DBDValueDefaultGenerator;
import com.seizia.chromite.model.exec.DBCException;
import com.seizia.chromite.model.exec.DBCSession;
import com.seizia.chromite.model.exec.jdbc.JDBCPreparedStatement;
import com.seizia.chromite.model.exec.jdbc.JDBCResultSet;
import com.seizia.chromite.model.exec.jdbc.JDBCSession;
import com.seizia.chromite.model.struct.DBSAttributeBase;
import com.seizia.chromite.model.struct.DBSTypedObject;

import java.sql.SQLException;

/**
 * JDBC boolean value handler
 *
 * 변경 이력:
 * - 2026-12-27 0이 아닌 수는 모두 참으로 저장함({@link #isTrue}). 전에는 수의 마지막 바이트만 보아 256과 5000000000이 거짓이 되었다
 *   (작업 937, docs/chromite/swing-data-transfer.md "정수 열에 들어가지 않는 수")
 * - 2026-12-28 글자를 서버처럼 읽고 다른 글자는 거절함({@link #readText}). 전에는 true가 아니면 모두 거짓이 되어 CSV의 1, t, yes가 거짓으로
 *   저장되었다 (작업 946, docs/chromite/swing-data-transfer.md "참거짓 열에 넣는 글자")
 * - 2026-12-28 빈 글자를 숫자 열처럼 NULL로 읽음: 거짓이 되었다. 참거짓으로 바꿀 수 없는 것(배열, UUID, 날짜, 이진 값)을 거절함: 로그만 남기고
 *   NULL로 저장했다. 긴 글자는 데이터 전송이 읽어 준다 (작업 949, docs/chromite/swing-data-transfer.md "값이 될 수 없는 것")
 * - 2026-12-28 감싼 NULL도 NULL로 둠: 거절했다 (작업 980, 같은 문서 "기하 값")
 */
public class JDBCBooleanValueHandler extends JDBCAbstractValueHandler implements DBDValueDefaultGenerator {

    public static final JDBCBooleanValueHandler INSTANCE = new JDBCBooleanValueHandler();

    @Override
    protected Object fetchColumnValue(@NotNull DBCSession session, @NotNull JDBCResultSet resultSet, @NotNull DBSTypedObject type, int index)
        throws SQLException
    {
        boolean value = resultSet.getBoolean(index);
        return resultSet.wasNull() ? null : value;
    }

    @Override
    protected void bindParameter(
        @NotNull JDBCSession session, @NotNull JDBCPreparedStatement statement, @NotNull DBSTypedObject paramType,
        int paramIndex, Object value) throws DBCException, SQLException
    {
        if (value == null) {
            statement.setNull(paramIndex, paramType.getTypeID());
        } else if (value instanceof Boolean) {
            statement.setBoolean(paramIndex, (Boolean)value);
        } else if (value instanceof Number) {
            statement.setBoolean(paramIndex, isTrue((Number) value));
        } else {
            Boolean bool = readText(value.toString(), paramType);
            if (bool == null) {
                statement.setNull(paramIndex, paramType.getTypeID());
            } else {
                statement.setBoolean(paramIndex, bool);
            }
        }
    }

    /**
     * As the servers do: PostgreSQL's cast and the bit of SQL Server are true for any number but zero.
     */
    private static boolean isTrue(@NotNull Number number) {
        return number.doubleValue() != 0;
    }

    @Nullable
    private static Boolean readText(@NotNull String text, @NotNull DBSTypedObject type) throws DBCException {
        if (text.isEmpty()) {
            // Empty string means NULL value, as for a number
            return null;
        }
        Boolean value = DBValueFormatting.parseBoolean(text);
        if (value == null) {
            throw DBValueFormatting.getNotBooleanError(text, type instanceof DBSAttributeBase attribute ? attribute.getName() : null, type);
        }
        return value;
    }

    @NotNull
    @Override
    public Class<Boolean> getValueObjectType(@NotNull DBSTypedObject attribute)
    {
        return Boolean.class;
    }

    @Override
    public Object getValueFromObject(@NotNull DBCSession session, @NotNull DBSTypedObject type, @Nullable Object object, boolean copy, boolean validateValue) throws DBCException
    {
        if (DBUtils.isNullValue(object)) {
            return null;
        } else if (object instanceof Boolean) {
            return object;
        } else if (object instanceof String) {
            return readText((String) object, type);
        } else if (object instanceof Number) {
            return isTrue((Number) object);
        } else {
            throw DBValueFormatting.getNotBoundError(object, type);
        }
    }

    @NotNull
    @Override
    public String getDefaultValueLabel() {
        return "False";
    }

    @NotNull
    @Override
    public Object generateDefaultValue(@NotNull DBCSession session, @NotNull DBSTypedObject type) {
        return false;
    }

}