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
package com.seizia.chromite.ext.mssql.model.data;

import org.jkiss.code.NotNull;
import org.jkiss.code.Nullable;
import com.seizia.chromite.Log;
import com.seizia.chromite.model.data.DBDDataFormatter;
import com.seizia.chromite.model.data.DBDDisplayFormat;
import com.seizia.chromite.model.data.DBDFormatSettings;
import com.seizia.chromite.model.data.DBDUncertainTime;
import com.seizia.chromite.model.exec.DBCException;
import com.seizia.chromite.model.exec.DBCResultSet;
import com.seizia.chromite.model.exec.DBCSession;
import com.seizia.chromite.model.exec.DBCStatement;
import com.seizia.chromite.model.exec.jdbc.JDBCResultSet;
import com.seizia.chromite.model.impl.data.InstantReader;
import com.seizia.chromite.model.impl.data.formatters.DateTimeDataFormatter;
import com.seizia.chromite.model.impl.jdbc.data.handlers.JDBCDateTimeValueHandler;
import com.seizia.chromite.model.impl.jdbc.data.handlers.JDBCStringValueHandler;
import com.seizia.chromite.model.sql.SQLUtils;
import com.seizia.chromite.model.struct.DBSTypedObject;
import org.jkiss.utils.BeanUtils;

import java.sql.SQLException;
import java.sql.Timestamp;
import java.text.ParseException;
import java.time.LocalDateTime;
import java.time.OffsetDateTime;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.time.ZonedDateTime;
import java.time.format.DateTimeFormatter;


/**
 * Value handler of SQL Server datetimeoffset.
 *
 * 설계: values are bound as ISO text with an offset. A ZonedDateTime keeps its offset; a java.sql.Timestamp (an
 * instant, read from timestamptz columns of other databases during data transfer) gets the JVM time zone offset: the
 * driver's setTimestamp stored its local wall time with offset +00:00, which moved the instant by the JVM offset.
 *
 * 변경 이력:
 * - 2026-11-07 Chromite: bind Timestamp values with the JVM offset and ZonedDateTime values with their offset
 *   (Copy Tables timestamptz -> datetimeoffset).
 * - 2026-11-07 Chromite: edited text is no longer turned into NULL when the client formatter can't parse it: native
 *   date/time text is kept as it is, other unparsable text is passed to the server
 *   (docs/chromite/swing-followup-fixes.md "날짜/시간 소수 초").
 * - 2026-12-28 Chromite: an offset with seconds is written in whole minutes, the same instant. The server refused it. A
 *   Timestamp before 1582 keeps its date: the other calendar moved it by days (task 939, docs/chromite/offset-seconds.md).
 * - 2026-12-28 Chromite: a typed day and month that the server may confuse is refused as in the other date columns (task 941,
 *   docs/chromite/date-input.md).
 * - 2026-12-28 Chromite: a value before 1582 is read with the date that the server has. It was shown days later, and a copy
 *   stored that (task 948, docs/chromite/offset-seconds.md).
 * - 2026-12-28 Chromite: the offset is added to the date that the server has, not in the calendar of java.util.Date:
 *   1582-10-05 08:00 +09:00 was shown and copied as 10-15 (task 1028, docs/chromite/offset-seconds.md).
 * - 2026-12-28 Chromite: the driver's own text of such a value is corrected too ({@link #toServerText(String, Object)}, task 1028).
 * - 2026-12-28 Chromite: a typed text without an offset is one of the zone that the app names, the server read it in UTC (task 977,
 *   docs/chromite/date-input.md "순간을 담는 열").
 */
public class SQLServerDateTimeOffsetHandler extends JDBCDateTimeValueHandler {
    private static final Log log = Log.getLog(JDBCStringValueHandler.class);

    private static final DateTimeFormatter SERVER_TEXT_FORMAT = DateTimeFormatter.ofPattern("uuuu-MM-dd HH:mm:ss");
    // The java.util.Date calendar has the server's days again, whatever the offset
    private static final String LAST_OTHER_DAY = "1582-10-26";

    public SQLServerDateTimeOffsetHandler(DBDFormatSettings formatSettings) {
        super(formatSettings);
    }

    /**
     * With the offsets of java.util.Date, which are whole minutes before 1900 too: the server has no others.
     */
    @Nullable
    @Override
    public OffsetDateTime toInstant(@NotNull LocalDateTime wallTime, @NotNull ZoneId zone) {
        return InstantReader.toInstant(wallTime, zone);
    }

    @Override
    public Object fetchValueObject(
        @NotNull DBCSession session,
        @NotNull DBCResultSet resultSet,
        @NotNull DBSTypedObject type,
        int index
    ) throws DBCException {
        Object value = super.fetchValueObject(session, resultSet, type, index);
        if (value instanceof String text && isOtherDay(text) && resultSet instanceof JDBCResultSet dbResults) {
            try {
                Object object = dbResults.getObject(index + 1);
                OffsetDateTime dateTime = toOffsetDateTime(object);
                // As a value, not as a text, so that it is refused as a key
                return dateTime != null && DBDUncertainTime.isUncertain(type.getTypeName(), dateTime) ? dateTime : toServerText(text, object);
            } catch (SQLException e) {
                log.debug("Can't read a datetimeoffset as an object", e);
            }
        }
        return value;
    }

    /**
     * The driver's text of a datetimeoffset with the date that the server has.
     *
     * @param value the driver's object of the same value
     */
    @NotNull
    public static String toServerText(@NotNull String text, @Nullable Object value) {
        OffsetDateTime dateTime = isOtherDay(text) ? toOffsetDateTime(value) : null;
        String exact = dateTime == null ? "" : SERVER_TEXT_FORMAT.format(dateTime);
        return exact + text.substring(exact.length());
    }

    /**
     * Whether the driver's text may name another day than the server has.
     */
    private static boolean isOtherDay(@NotNull String text) {
        return text.compareTo(LAST_OTHER_DAY) < 0;
    }

    /**
     * {@link <a href="https://learn.microsoft.com/en-us/sql/connect/jdbc/reference/datetimeoffset-members?view=sql-server-ver16">...</a>}
     * custom SQL Server type
     *
     * @return null if the value is not of this type
     */
    @Nullable
    private static OffsetDateTime toOffsetDateTime(@Nullable Object value) {
        if (value == null || !value.getClass().getName().equals("microsoft.sql.DateTimeOffset")) {
            return null;
        }
        try {
            Timestamp timestamp = (Timestamp) BeanUtils.invokeObjectMethod(value, "getTimestamp");
            int offset = (int) BeanUtils.invokeObjectMethod(value, "getMinutesOffset");
            // The driver gives the server's date in UTC to the calendar of java.util.Date, which has other days before and
            // after it than the server
            return DateTimeDataFormatter.toOffsetDateTime(timestamp, 0).withOffsetSameInstant(ZoneOffset.ofTotalSeconds(offset * 60));
        } catch (Throwable e) {
            log.debug("error extracting datetimeoffset timestamp", e);
            return null;
        }
    }

    @Override
    public Object getValueFromObject(
        @NotNull DBCSession session,
        @NotNull DBSTypedObject type,
        @Nullable Object object,
        boolean copy,
        boolean validateValue
    ) throws DBCException {
        OffsetDateTime dateTime = formatSettings.isUseNativeDateTimeFormat() ? null : toOffsetDateTime(object);
        if (dateTime != null) {
            return dateTime;
        }
        if (object instanceof String text) {
            if (text.isEmpty()) {
                return null;
            }
            if (session.isUseNativeDateTimeFormat()) {
                // The driver's text (all seven fractional digits) is bound as it is, as DateTimeCustomValueHandler does
                return text;
            }
            OffsetDateTime instant = validateValue ? readTypedInstant(type, text) : null;
            if (instant != null) {
                return instant;
            }
            DBDDataFormatter formatter = getFormatter(type);
            try {
                return formatter.parseValue(text, OffsetDateTime.class);
            } catch (ParseException e) {
                // The server reads more formats than the client formatter; an unreadable value fails there instead
                // of being silently saved as NULL
                log.debug("Error parsing offset datetime value", e);
                return getUnreadText(type, text, validateValue);
            }
        }
        return super.getValueFromObject(session, type, object, copy, validateValue);
    }

    @NotNull
    @Override
    public String getValueDisplayString(@NotNull DBSTypedObject column, @Nullable Object value, @NotNull DBDDisplayFormat format) {
        if (format == DBDDisplayFormat.NATIVE && value instanceof OffsetDateTime offsetDateTime) {
            return SQLUtils.quoteString(column, toServerText(offsetDateTime));
        }
        return super.getValueDisplayString(column, value, format);
    }

    @Override
    protected boolean hasDate(@NotNull DBSTypedObject type) {
        return true;
    }

    @NotNull
    @Override
    protected String getFormatterId(DBSTypedObject column) {
        return DBDDataFormatter.TYPE_NAME_TIMESTAMP_TZ;
    }

    @NotNull
    @Override
    protected DBDDataFormatter getFormatter(DBSTypedObject column) {
        return super.getFormatter(column);
    }

    @Override
    public void bindValueObject(
        @NotNull DBCSession session,
        @NotNull DBCStatement statement,
        @NotNull DBSTypedObject type,
        int index,
        @Nullable Object value
    ) throws DBCException {
        if (value instanceof ZonedDateTime zonedDateTime) {
            value = zonedDateTime.toOffsetDateTime();
        } else if (value instanceof Timestamp timestamp) {
            value = DateTimeDataFormatter.toOffsetDateTime(timestamp);
        }
        if (value instanceof OffsetDateTime) {
            super.bindValueObject(session, statement, type, index, toServerText((OffsetDateTime) value));
            return;
        }
        super.bindValueObject(session, statement, type, index, value);
    }

    /**
     * The offset of a datetimeoffset has no seconds, and the server refuses a text that has them.
     */
    @NotNull
    private static String toServerText(@NotNull OffsetDateTime dateTime) {
        return DateTimeFormatter.ISO_OFFSET_DATE_TIME.format(DateTimeDataFormatter.toWholeMinuteOffset(dateTime));
    }
}
