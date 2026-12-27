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
import com.seizia.chromite.model.data.DBDDisplayFormat;
import com.seizia.chromite.model.data.DBDFormatSettings;
import com.seizia.chromite.model.exec.jdbc.JDBCPreparedStatement;
import com.seizia.chromite.model.impl.jdbc.data.handlers.JDBCDateTimeValueHandler;
import com.seizia.chromite.model.struct.DBSTypedObject;
import org.jkiss.code.NotNull;
import org.jkiss.code.Nullable;

import java.sql.PreparedStatement;
import java.sql.SQLException;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.time.format.DateTimeFormatterBuilder;
import java.time.temporal.ChronoField;
import java.time.temporal.Temporal;

/**
 * Handler of date, datetime, datetime2 and smalldatetime.
 *
 * 설계: 드라이버는 1582년 10월 5일부터 14일까지의 LocalDate와 LocalDateTime을 10일 뒤로 보낸다. 서버에는 이 날들이 있고 글로는 그대로 읽으므로 글로
 * 묶는다. 서머타임이 건너뛴 시각은 드라이버가 그대로 보내므로 글로 바꾸지 않는다: {@code datetime}은 소수 초가 셋째 자리를 넘는 글을 읽지 않는다.
 *
 * 변경 이력:
 * - 2026-12-28 최초 작성 (작업 983, docs/chromite/missing-times.md)
 * - 2026-12-28 {@code datetime2}의 SQL 글에 밀리초보다 작은 자리도 씀 (작업 1001, docs/chromite/exact-times.md)
 */
public class SQLServerDateTimeValueHandler extends JDBCDateTimeValueHandler {

    // The server refuses a text without seconds after a T, and one with more digits than datetime2 has
    private static final DateTimeFormatter TEXT_FORMAT = new DateTimeFormatterBuilder()
        .appendPattern("uuuu-MM-dd'T'HH:mm:ss")
        .appendFraction(ChronoField.NANO_OF_SECOND, 0, 7, true)
        .toFormatter();

    public SQLServerDateTimeValueHandler(@NotNull DBDFormatSettings formatSettings) {
        super(formatSettings);
    }

    @NotNull
    @Override
    public String getValueDisplayString(@NotNull DBSTypedObject column, @Nullable Object value, @NotNull DBDDisplayFormat format) {
        // Not for datetime and smalldatetime: the server refuses their texts with more than three digits
        String literal = format == DBDDisplayFormat.NATIVE && SQLServerConstants.TYPE_DATETIME2.equalsIgnoreCase(column.getTypeName())
            ? getExactLiteral(column, value, SQLServerConstants.TIME_DIGITS) : null;
        return literal != null ? literal : super.getValueDisplayString(column, value, format);
    }

    @Override
    protected void bindMissingTime(@NotNull JDBCPreparedStatement statement, @NotNull DBSTypedObject type, int parameter, @NotNull Temporal value)
        throws SQLException {
        bindWallTime(statement, parameter, value);
    }

    /**
     * Binds a LocalDate or a LocalDateTime as the date it is.
     */
    public static void bindWallTime(@NotNull PreparedStatement statement, int parameter, @NotNull Temporal value) throws SQLException {
        LocalDate day = value instanceof LocalDateTime dateTime ? dateTime.toLocalDate() : (LocalDate) value;
        if (day.getYear() == 1582) {
            statement.setString(parameter, value instanceof LocalDateTime dateTime ? TEXT_FORMAT.format(dateTime) : value.toString());
        } else {
            statement.setObject(parameter, value);
        }
    }
}
