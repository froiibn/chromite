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
package com.seizia.chromite.ext.clickhouse.model.data;

import org.jkiss.code.NotNull;
import org.jkiss.code.Nullable;
import com.seizia.chromite.model.data.DBDDisplayFormat;
import com.seizia.chromite.model.data.DBDFormatSettings;
import com.seizia.chromite.model.exec.DBCException;
import com.seizia.chromite.model.exec.DBCSession;
import com.seizia.chromite.model.exec.DBCStatement;
import com.seizia.chromite.model.exec.jdbc.JDBCPreparedStatement;
import com.seizia.chromite.model.impl.jdbc.data.handlers.JDBCDateTimeValueHandler;
import com.seizia.chromite.model.messages.ModelMessages;
import com.seizia.chromite.model.struct.DBSTypedObject;

import java.sql.SQLException;
import java.sql.Timestamp;
import java.sql.Types;
import java.text.Format;
import java.text.SimpleDateFormat;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.time.format.DateTimeFormatterBuilder;
import java.time.temporal.ChronoField;
import java.util.Date;

/**
 * ClickHouse date/time value handler.
 *
 * 설계: the SQL text (NATIVE) of a DateTime or DateTime64 value has the fraction of a second only when there is one: a
 * DateTime column reads no fraction, a DateTime64 value without its fraction is another value.
 *
 * 변경 이력:
 * - 2026-12-19 Chromite: the SQL text of a DateTime64 value had no fraction ('2020-05-17 10:11:12' for 10:11:12.123), so a
 *   generated statement wrote another value (defect 474, docs/chromite/swing-value-editors.md).
 */
public class ClickHouseDateTimeValueHandler extends JDBCDateTimeValueHandler {
    public static final String CLICKHOUSE_TIMESTAMP_FORMAT = "yyyy-MM-dd HH:mm:ss";
    public static final ThreadLocal<SimpleDateFormat> DEFAULT_DATETIME_FORMAT = ThreadLocal.withInitial(() -> new SimpleDateFormat("''" + CLICKHOUSE_TIMESTAMP_FORMAT + "''"));
    private static final DateTimeFormatter NATIVE_TIMESTAMP_FORMAT = new DateTimeFormatterBuilder()
        .appendPattern(CLICKHOUSE_TIMESTAMP_FORMAT)
        .appendFraction(ChronoField.NANO_OF_SECOND, 0, 9, true)
        .toFormatter();

    public ClickHouseDateTimeValueHandler(DBDFormatSettings formatSettings) {
        super(formatSettings);
    }

    @NotNull
    @Override
    public String getValueDisplayString(@NotNull DBSTypedObject column, Object value, @NotNull DBDDisplayFormat format) {
        if (format == DBDDisplayFormat.NATIVE && column.getTypeID() == Types.TIMESTAMP) {
            final LocalDateTime dateTime = switch (value) {
                case Timestamp timestamp -> timestamp.toLocalDateTime();
                case LocalDateTime localDateTime -> localDateTime;
                case Date date -> new Timestamp(date.getTime()).toLocalDateTime();
                case null, default -> null;
            };
            if (dateTime != null) {
                return '\'' + NATIVE_TIMESTAMP_FORMAT.format(dateTime) + '\'';
            }
        }
        return super.getValueDisplayString(column, value, format);
    }

    @Nullable
    @Override
    protected Format getNativeValueFormat(DBSTypedObject type) {
        return switch (type.getTypeID()) {
            case Types.TIMESTAMP -> DEFAULT_DATETIME_FORMAT.get();
            case Types.TIME -> DEFAULT_TIME_FORMAT.get();
            case Types.DATE -> DEFAULT_DATE_FORMAT.get();
            default -> null;
        };
    }

    @Override
    public void bindValueObject(
        @NotNull DBCSession session,
        @NotNull DBCStatement statement,
        @NotNull DBSTypedObject type,
        int index,
        @Nullable Object value
    ) throws DBCException {

        if (value instanceof Timestamp timestamp) {
            // ClickHouse DateTime type has no NANOSECONDS part
            JDBCPreparedStatement dbStat = (JDBCPreparedStatement) statement;
            try {
                dbStat.setObject(index + 1, timestamp);
            } catch (SQLException e) {
                throw new DBCException(ModelMessages.model_jdbc_exception_could_not_bind_statement_parameter, e);            }
        } else {
            super.bindValueObject(session, statement, type, index, value);
        }
    }

}
