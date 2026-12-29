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
package com.seizia.chromite.ext.mssql.model.data;

import com.seizia.chromite.ext.mssql.SQLServerConstants;
import com.seizia.chromite.ext.mssql.SQLServerUtils;
import com.seizia.chromite.model.data.DBDDisplayFormat;
import com.seizia.chromite.model.data.DBDExactTime;
import com.seizia.chromite.model.data.DBDFormatSettings;
import com.seizia.chromite.model.exec.DBCException;
import com.seizia.chromite.model.exec.DBCResultSet;
import com.seizia.chromite.model.exec.DBCSession;
import com.seizia.chromite.model.exec.DBCStatement;
import com.seizia.chromite.model.exec.jdbc.JDBCPreparedStatement;
import com.seizia.chromite.model.exec.jdbc.JDBCResultSet;
import com.seizia.chromite.model.impl.jdbc.data.handlers.JDBCDateTimeValueHandler;
import com.seizia.chromite.model.struct.DBSTypedObject;
import org.jkiss.code.NotNull;
import org.jkiss.code.Nullable;

import java.sql.SQLException;
import java.sql.Time;
import java.sql.Types;
import java.time.LocalTime;

/**
 * Handler of time.
 *
 * 설계: 드라이버는 어떤 형식으로 묶은 시각이든 {@code datetime}으로 보낸다(연결 속성 sendTimeAsDatetime의 기본값). 소수 초가 1/300초 단위로 바뀌고,
 * {@code WHERE 열 = ?}는 서버가 거절한다. 글은 모든 자리가 그대로 가고 행도 찾는다. 속성을 끄지 않는 까닭은 연결의 모든 문장이 달라지고
 * {@code datetime} 열과의 비교가 오류가 되기 때문이다. 사용자가 끈 연결에는 LocalTime으로 묶는다: Always Encrypted 열은 형식이 맞는 값만 받는다.
 *
 * 변경 이력:
 * - 2026-12-28 최초 작성 (작업 1001, docs/chromite/exact-times.md)
 * - 2026-12-29 NULL도 글로 묶음. 여러 행 INSERT에 NULL과 소수 초가 있는 시각이 함께 있으면 서버가 거절했다 (작업 1228,
 *   docs/chromite/swing-data-transfer.md "여러 행 INSERT와 NULL")
 */
public class SQLServerTimeValueHandler extends JDBCDateTimeValueHandler {

    public SQLServerTimeValueHandler(@NotNull DBDFormatSettings formatSettings) {
        super(formatSettings);
    }

    @Nullable
    @Override
    public Object fetchValueObject(@NotNull DBCSession session, @NotNull DBCResultSet resultSet, @NotNull DBSTypedObject type, int index)
        throws DBCException {
        if (resultSet instanceof JDBCResultSet dbResults && !formatSettings.isUseNativeDateTimeFormat()) {
            try {
                LocalTime time = dbResults.getObject(index + 1, LocalTime.class);
                return time == null ? null : new DBDExactTime(time);
            } catch (SQLException | RuntimeException | LinkageError e) {
                log.debug("Can't read a time as a LocalTime: " + e.getMessage());
            }
        }
        return super.fetchValueObject(session, resultSet, type, index);
    }

    @Nullable
    @Override
    public Object getValueFromObject(
        @NotNull DBCSession session,
        @NotNull DBSTypedObject type,
        @Nullable Object object,
        boolean copy,
        boolean validateValue
    ) throws DBCException {
        Object value = super.getValueFromObject(session, type, object, copy, validateValue);
        // One form for all values of a column: a java.sql.Time is equal to every time of the same millisecond
        return value instanceof Time time && !(time instanceof DBDExactTime) ? new DBDExactTime(DBDExactTime.toLocalTime(time)) : value;
    }

    @Override
    public void bindValueObject(
        @NotNull DBCSession session,
        @NotNull DBCStatement statement,
        @NotNull DBSTypedObject type,
        int index,
        @Nullable Object value
    ) throws DBCException {
        if (value == null
            && !isSentAsTime(session)
            && SQLServerUtils.isDriverMicrosoft(session.getDataSource().getContainer().getDriver())
        ) {
            // As text like the values. As a TIME the driver declares it datetime, and in an INSERT of several rows the server
            // then converts the texts of the other rows to datetime, which has fewer digits. Not known of other drivers
            try {
                ((JDBCPreparedStatement) statement).setNull(index + 1, Types.VARCHAR);
            } catch (SQLException e) {
                throw new DBCException(e, session.getExecutionContext());
            }
            return;
        }
        super.bindValueObject(session, statement, type, index, value);
    }

    @Override
    protected void bindTime(@NotNull DBCSession session, @NotNull JDBCPreparedStatement statement, int parameter, @NotNull Time value)
        throws SQLException {
        if (isSentAsTime(session)) {
            statement.setObject(parameter, DBDExactTime.toLocalTime(value));
        } else {
            statement.setString(parameter, toServerText(value));
        }
    }

    /**
     * With all digits that the server has.
     */
    @NotNull
    static String toServerText(@NotNull Time value) {
        return getExactTimeText(value, SQLServerConstants.TIME_DIGITS);
    }

    private static boolean isSentAsTime(@NotNull DBCSession session) {
        String asDateTime = session.getDataSource().getContainer().getActualConnectionConfiguration()
            .getProperty(SQLServerConstants.PROP_SEND_TIME_AS_DATETIME);
        return Boolean.FALSE.toString().equalsIgnoreCase(asDateTime);
    }

    @NotNull
    @Override
    public String getValueDisplayString(@NotNull DBSTypedObject column, @Nullable Object value, @NotNull DBDDisplayFormat format) {
        String literal = format == DBDDisplayFormat.NATIVE ? getExactLiteral(column, value, SQLServerConstants.TIME_DIGITS) : null;
        return literal != null ? literal : super.getValueDisplayString(column, value, format);
    }
}
