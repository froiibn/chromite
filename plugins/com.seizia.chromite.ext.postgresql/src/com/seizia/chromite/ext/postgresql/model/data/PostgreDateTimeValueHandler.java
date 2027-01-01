/*
 * DBeaver - Universal Database Manager
 * Copyright (C) 2010-2026 DBeaver Corp and others
 * Modifications Copyright (C) 2026-2027 Chromite contributors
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
package com.seizia.chromite.ext.postgresql.model.data;

import org.jkiss.code.NotNull;
import org.jkiss.code.Nullable;
import com.seizia.chromite.ext.postgresql.PostgreConstants;
import com.seizia.chromite.ext.postgresql.PostgreUtils;
import com.seizia.chromite.ext.postgresql.model.PostgreDataSource;
import com.seizia.chromite.model.data.*;
import com.seizia.chromite.model.exec.DBCException;
import com.seizia.chromite.model.exec.DBCResultSet;
import com.seizia.chromite.model.exec.DBCSession;
import com.seizia.chromite.model.exec.DBCStatement;
import com.seizia.chromite.model.exec.jdbc.JDBCPreparedStatement;
import com.seizia.chromite.model.exec.jdbc.JDBCResultSet;
import com.seizia.chromite.model.impl.data.InstantReader;
import com.seizia.chromite.model.impl.data.formatters.DateTimeDataFormatter;
import com.seizia.chromite.model.impl.jdbc.data.handlers.JDBCDateTimeValueHandler;
import com.seizia.chromite.model.messages.ModelMessages;
import com.seizia.chromite.model.struct.DBSTypedObject;

import java.sql.SQLException;
import java.sql.Timestamp;
import java.sql.Types;
import java.time.DateTimeException;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.LocalTime;
import java.time.OffsetDateTime;
import java.time.OffsetTime;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.time.chrono.IsoEra;
import java.time.format.DateTimeFormatter;
import java.time.format.DateTimeFormatterBuilder;
import java.time.format.ResolverStyle;
import java.time.format.SignStyle;
import java.time.temporal.ChronoField;
import java.time.temporal.ChronoUnit;
import java.time.temporal.TemporalAccessor;
import java.util.Date;

/**
 * PostgreDateTimeValueHandler.
 *
 * 설계: the driver reports timetz as Types.TIME, so a time column's text tells a timetz value by its offset and is read
 * as an OffsetTime (the offset kept), a plain time as a LocalTime. Text in the server's own form (a composite attribute,
 * an array element, a typed value) is read the same way with all its fraction digits: the display format parses only
 * what it shows (HH:mm:ss, milliseconds). A value with a finer fraction than that format is written as SQL and bound
 * with all its digits; a java.sql.Time (setTime) has none. The SQL text of a timestamptz carries its offset. Texts of a
 * timestamp are written and read in the calendar and with the offsets of java.util.Date ({@link DateTimeDataFormatter#toOffsetDateTime}), as the
 * driver binds it and the display format shows it: java.time differs before 1900 and before 1582. The server's
 * text of a value ({@link #getServerText}) is the edit text of array elements and composite members, which is read back
 * here to the same value.
 *
 * 변경 이력:
 * - 2026-12-17 Chromite: an offset west of UTC ('-05:30') is an offset too; such a value was read without it and
 *   shown and written in the JVM's offset (defect 431, docs/chromite/swing-result-generate-sql.md).
 * - 2026-12-19 Chromite: time and timestamp text in the server's form keeps its fraction ('23:59:59.5' was read as
 *   23:59:59, '…12.123456' as …12.123), the SQL text keeps sub-millisecond digits and a timestamptz offset, and a
 *   time is bound as text, not as a java.sql.Time; an edited composite holding such an attribute was saved without
 *   them (defect 434, docs/chromite/swing-value-editors.md).
 * - 2026-12-19 Chromite: {@link #getServerText} for the edit text of arrays and composites, and a date in the server's
 *   form ('2020-05-17') is read whatever the display format; an element in its display format lost its fraction digits
 *   when an array or composite was edited as text (defect 459, docs/chromite/swing-value-editors.md).
 * - 2026-12-27 Chromite: the texts of an old timestamp name the instant that the driver binds. The offset was written
 *   without its seconds (Asia/Seoul before 1908: +0827 for +08:27:52) and dates before 1582 were moved by the difference
 *   of the calendars; a bulk load stored other values (task 935, docs/chromite/swing-result-generate-sql.md).
 * - 2026-12-27 Chromite: the texts of a date before the year 1 end in ' BC' and are read so; they named the date of our era
 *   (task 912, docs/chromite/bc-dates.md).
 * - 2026-12-28 Chromite: a typed timestamp is one of the zone that the options show timestamps in (task 941,
 *   docs/chromite/date-input.md).
 * - 2026-12-28 Chromite: a wall time that java.util.Date does not have keeps its time, in arrays and texts too (task 983,
 *   docs/chromite/missing-times.md).
 * - 2026-12-28 Chromite: a time of another database keeps its fraction, bound and in SQL (task 1001,
 *   docs/chromite/exact-times.md).
 * - 2026-12-28 Chromite: 24:00:00 is bound as its text. It was stored as 23:59:59, and a change of its row was written to the
 *   row at 23:59:59 (task 1018, docs/chromite/exact-times.md).
 * - 2026-12-28 Chromite: the texts of a year after 9999 have no plus sign, which the server refuses, and a domain
 *   over timestamptz has the offset of its base type (task 1063,
 *   docs/chromite/swing-data-transfer.md "PostgreSQL 값의 글").
 * - 2026-12-28 Chromite: a typed text without an offset is an instant of the zone that the app names also in the form with a T
 *   (task 977, docs/chromite/date-input.md "순간을 담는 열").
 * - 2027-01-02 Chromite: the column itself drops the offset of a time ({@link #isTimeWithoutZone}, task 1411).
 */
public class PostgreDateTimeValueHandler extends JDBCDateTimeValueHandler {
    private static final String POSITIVE_INFINITY_STRING_REPRESENTATION = "infinity";
    private static final String NEGATIVE_INFINITY_STRING_REPRESENTATION = "-infinity";

    private static final String TIME_END_OF_DAY_STRING = "24:00:00";

    // https://jdbc.postgresql.org/documentation/publicapi/constant-values.html
    private static final long NEGATIVE_INFINITY = -9223372036832400000L;
    private static final long NEGATIVE_SMALLER_INFINITY = -185543533774800000L;
    private static final long POSITIVE_INFINITY = 9223372036825200000L;
    private static final long POSITIVE_SMALLER_INFINITY = 185543533774800000L;

    // The server's text of a time and a timestamp: the fraction only when there is one, with all its digits
    private static final DateTimeFormatter SERVER_TIME_FORMAT = new DateTimeFormatterBuilder()
        .appendPattern("HH:mm:ss")
        .appendFraction(ChronoField.NANO_OF_SECOND, 0, 9, true)
        .toFormatter();
    private static final DateTimeFormatter SERVER_OFFSET_TIME_FORMAT = new DateTimeFormatterBuilder()
        .append(SERVER_TIME_FORMAT)
        .appendOffset("+HH:MM:ss", "+00:00")
        .toFormatter();
    // The server's text of a date. The era of a year BC follows the whole text (withEra). "yyyy" writes +12026, which the server refuses
    private static final DateTimeFormatter SERVER_DATE_FORMAT = new DateTimeFormatterBuilder()
        .appendValue(ChronoField.YEAR_OF_ERA, 4, 19, SignStyle.NOT_NEGATIVE)
        .appendPattern("-MM-dd")
        .toFormatter();
    // The default SQL text of a timestamp ('yyyy-MM-dd HH:mm:ss.SSS[ Z]') with the digits past milliseconds
    private static final DateTimeFormatter NATIVE_TIMESTAMP_FORMAT = new DateTimeFormatterBuilder()
        .append(SERVER_DATE_FORMAT)
        .appendPattern(" HH:mm:ss")
        .appendFraction(ChronoField.NANO_OF_SECOND, 3, 9, true)
        .toFormatter();
    private static final DateTimeFormatter NATIVE_TIMESTAMP_TZ_FORMAT = new DateTimeFormatterBuilder()
        .append(NATIVE_TIMESTAMP_FORMAT)
        .appendLiteral(' ')
        .appendOffset("+HHMM", "+0000")
        .toFormatter();
    // PostgreSQL reads seconds of an offset only with colons
    private static final DateTimeFormatter NATIVE_TIMESTAMP_TZ_SECONDS_FORMAT = new DateTimeFormatterBuilder()
        .append(NATIVE_TIMESTAMP_FORMAT)
        .appendLiteral(' ')
        .appendOffset("+HH:MM:ss", "+0000")
        .toFormatter();
    // The server's text of a timestamp and its offset
    private static final DateTimeFormatter SERVER_BC_DATE_FORMAT = new DateTimeFormatterBuilder()
        .append(SERVER_DATE_FORMAT)
        .parseDefaulting(ChronoField.ERA, IsoEra.BCE.getValue())
        .toFormatter()
        .withResolverStyle(ResolverStyle.STRICT);
    private static final DateTimeFormatter SERVER_TIMESTAMP_FORMAT = new DateTimeFormatterBuilder()
        .append(SERVER_DATE_FORMAT)
        .appendLiteral(' ')
        .append(SERVER_TIME_FORMAT)
        .toFormatter();
    private static final DateTimeFormatter SERVER_OFFSET_FORMAT = new DateTimeFormatterBuilder()
        .appendOffset("+HH:MM:ss", "+00:00")
        .toFormatter();
    private static final DateTimeFormatter SERVER_TIMESTAMP_TZ_FORMAT = new DateTimeFormatterBuilder()
        .append(SERVER_TIMESTAMP_FORMAT)
        .append(SERVER_OFFSET_FORMAT)
        .toFormatter();

    public PostgreDateTimeValueHandler(DBDFormatSettings formatSettings) {
        super(formatSettings);
    }

    @Override
    public Object getValueFromObject(@NotNull DBCSession session, @NotNull DBSTypedObject type, @Nullable Object object, boolean copy, boolean validateValue) throws DBCException {
        if (object instanceof String text && (session == null || !session.isUseNativeDateTimeFormat())) {
            OffsetDateTime instant = validateValue ? readTypedInstant(type, text) : null;
            if (instant != null) {
                return DateTimeDataFormatter.toTimestamp(instant);
            }
            // An array element (not validated) is the server's text, the user types the text of the shown zone
            ZoneId zone = validateValue && getFormatter(type) instanceof DateTimeDataFormatter formatter ? formatter.getZone() : null;
            Object value = parseServerText(type, text.trim(), zone);
            if (value instanceof LocalDateTime dateTime) {
                return getMissingTimeValue(type, dateTime);
            }
            if (value != null) {
                return value;
            }
        }
        if (!(object instanceof Date date)) {
            return super.getValueFromObject(session, type, object, copy, validateValue);
        }
        final long time = date.getTime();
        if (time == NEGATIVE_INFINITY || time == NEGATIVE_SMALLER_INFINITY) {
            return NEGATIVE_INFINITY_STRING_REPRESENTATION;
        }
        if (time == POSITIVE_INFINITY || time == POSITIVE_SMALLER_INFINITY) {
            return POSITIVE_INFINITY_STRING_REPRESENTATION;
        }
        return super.getValueFromObject(session, type, object, copy, validateValue);
    }

    /**
     * The driver calls a timetz a TIME too, and the name of a domain doesn't tell. The server drops the offset for a time.
     */
    @Override
    protected boolean isTimeWithoutZone(@NotNull DBSTypedObject type) {
        return false;
    }

    /**
     * Reads a date, time or timestamp in the server's text form ('2020-05-17', '23:59:59.5', '10:11:12.123456-05:30',
     * '2020-05-17 10:11:12.123456', '2020-05-17 10:11:12.654321+09') as the driver reads such a column: a Date, a
     * LocalTime, an OffsetTime, or a Timestamp of the same wall time or instant. A date and a timestamp may end in ' BC'. A day
     * or wall time that java.util.Date does not have is a LocalDate or a LocalDateTime.
     * Other text (infinity, the display format) is left to the display format.
     *
     * @param zone the zone of a timestamp without an offset, null for the JVM's zone
     */
    @Nullable
    private static Object parseServerText(@NotNull DBSTypedObject type, @NotNull String text, @Nullable ZoneId zone) {
        try {
            switch (type.getTypeID()) {
                case Types.DATE -> {
                    // The display format may differ (dd.MM.yyyy): a date element of an array text would stay text
                    boolean bc = isBCText(text);
                    LocalDate date = parseServerDate(bc ? removeEra(text) : text, bc);
                    return DateTimeDataFormatter.isInJavaCalendar(date) ? java.sql.Date.valueOf(date) : date;
                }
                case Types.TIME, Types.TIME_WITH_TIMEZONE -> {
                    int offset = findOffset(text, 0);
                    String time = offset < 0 ? text : text.substring(0, offset).trim();
                    if (offset < 0) {
                        return TIME_END_OF_DAY_STRING.equals(time) ? DBDEndOfDayValue.withoutOffset() : LocalTime.parse(time);
                    }
                    ZoneOffset timeOffset = ZoneOffset.of(text.substring(offset));
                    return TIME_END_OF_DAY_STRING.equals(time) ?
                        DBDOffsetEndOfDayValue.withOffset(timeOffset) : OffsetTime.of(LocalTime.parse(time), timeOffset);
                }
                case Types.TIMESTAMP, Types.TIMESTAMP_WITH_TIMEZONE -> {
                    boolean bc = isBCText(text);
                    if (bc) {
                        text = removeEra(text);
                    }
                    int space = text.indexOf(' ');
                    if (space < 0) {
                        return null;
                    }
                    int offset = findOffset(text, space);
                    LocalDateTime local = LocalDateTime.of(
                        parseServerDate(text.substring(0, space), bc),
                        LocalTime.parse(text.substring(space + 1, offset < 0 ? text.length() : offset).trim()));
                    if (offset < 0 && zone == null) {
                        return DateTimeDataFormatter.isInJavaCalendar(local) ? Timestamp.valueOf(local) : local;
                    }
                    ZoneId textZone = offset < 0 ? zone : ZoneOffset.of(text.substring(offset));
                    return DateTimeDataFormatter.toTimestamp(local.atZone(textZone).toOffsetDateTime());
                }
                default -> {
                    return null;
                }
            }
        } catch (DateTimeException e) {
            // Not the server's form
            return null;
        }
    }

    private static boolean isBCText(@NotNull String text) {
        int length = DateTimeDataFormatter.BC_SUFFIX.length();
        return text.regionMatches(true, text.length() - length, DateTimeDataFormatter.BC_SUFFIX, 0, length);
    }

    @NotNull
    private static String removeEra(@NotNull String text) {
        return text.substring(0, text.length() - DateTimeDataFormatter.BC_SUFFIX.length()).trim();
    }

    @NotNull
    private static LocalDate parseServerDate(@NotNull String text, boolean bc) {
        return bc ? LocalDate.parse(text, SERVER_BC_DATE_FORMAT) : LocalDate.parse(text);
    }

    @NotNull
    private static String withEra(@NotNull String text, @NotNull Object value) {
        return DateTimeDataFormatter.isBC(value) ? text + DateTimeDataFormatter.BC_SUFFIX : text;
    }

    // A time of day has no sign: a '+' or '-' after the start (the date of a timestamp) starts the offset
    private static int findOffset(@NotNull String text, int start) {
        for (int i = text.length() - 1; i > start; i--) {
            char c = text.charAt(i);
            if (c == '+' || c == '-') {
                return i;
            }
        }
        return -1;
    }

    /**
     * The value in the server's text form, which {@link #getValueFromObject} reads back to the same value: every fraction
     * digit and the offset ('23:59:59.5', '10:11:12.5+09:00', '2020-05-17 10:11:12.123456', '2020-05-17 19:11:12.000001+09:00'
     * for a timestamptz, in the JVM's zone as its SQL text, '2020-05-17', '24:00:00'). The display format (the edit text of a
     * single value) shows only part of a time. Text (infinity, a value read in the native date/time format) is written as
     * it is.
     */
    @NotNull
    public String getServerText(@NotNull DBSTypedObject type, @NotNull Object value) {
        if (value instanceof DBDOffsetEndOfDayValue endOfDay) {
            return TIME_END_OF_DAY_STRING + SERVER_OFFSET_FORMAT.format(endOfDay.getOffset());
        } else if (value instanceof DBDEndOfDayValue) {
            return TIME_END_OF_DAY_STRING;
        } else if (value instanceof LocalTime localTime) {
            return SERVER_TIME_FORMAT.format(localTime);
        } else if (value instanceof OffsetTime offsetTime) {
            return SERVER_OFFSET_TIME_FORMAT.format(offsetTime);
        } else if (value instanceof Timestamp timestamp) {
            if (isTimestampWithTimeZone(type)) {
                OffsetDateTime dateTime = DateTimeDataFormatter.toOffsetDateTime(timestamp);
                return withEra(SERVER_TIMESTAMP_TZ_FORMAT.format(dateTime), dateTime);
            }
            try {
                return withEra(SERVER_TIMESTAMP_FORMAT.format(DateTimeDataFormatter.toLocalDateTime(timestamp)), timestamp);
            } catch (DateTimeException e) {
                // A leap day that only the Julian calendar has: the display format writes it
                log.debug("No PostgreSQL date for " + timestamp, e);
            }
        } else if (value instanceof LocalDateTime dateTime) {
            return withEra(SERVER_TIMESTAMP_FORMAT.format(dateTime), dateTime);
        } else if (value instanceof LocalDate date) {
            return withEra(SERVER_DATE_FORMAT.format(date), date);
        } else if (value instanceof java.sql.Date date) {
            try {
                return withEra(SERVER_DATE_FORMAT.format(DateTimeDataFormatter.toLocalDateTime(date)), date);
            } catch (DateTimeException e) {
                log.debug("No PostgreSQL date for " + date, e);
            }
        } else if (value instanceof java.sql.Time time) {
            return SERVER_TIME_FORMAT.format(toServerTime(time));
        } else if (value instanceof String text) {
            return text;
        }
        return getValueDisplayString(type, value, DBDDisplayFormat.EDIT);
    }

    /**
     * The server rounds a longer fraction, and makes 24:00:00 of 23:59:59.9999999.
     */
    @NotNull
    private static LocalTime toServerTime(@NotNull java.sql.Time time) {
        return DBDExactTime.toLocalTime(time).truncatedTo(ChronoUnit.MICROS);
    }

    // The driver reports timestamptz as Types.TIMESTAMP
    private static boolean isTimestampWithTimeZone(@NotNull DBSTypedObject type) {
        return type.getTypeID() == Types.TIMESTAMP_WITH_TIMEZONE
            || PostgreConstants.TYPE_TIMESTAMPTZ.equals(PostgreUtils.getValueTypeName(type));
    }

    @Override
    protected boolean isInstant(@NotNull DBSTypedObject type) {
        return isTimestampWithTimeZone(type);
    }

    /**
     * The column is shown with the offsets of java.util.Date, of which the driver makes its values.
     */
    @Nullable
    @Override
    public OffsetDateTime toInstant(@NotNull LocalDateTime wallTime, @NotNull ZoneId zone) {
        return InstantReader.toInstant(wallTime, zone);
    }

    @Override
    protected boolean isWallTime(@NotNull DBSTypedObject type) {
        return super.isWallTime(type) && !isTimestampWithTimeZone(type);
    }

    @Override
    protected boolean isReadDateAsObject() {
        return true;
    }

    @Override
    public Object fetchValueObject(
        @NotNull DBCSession session,
        @NotNull DBCResultSet resultSet,
        @NotNull DBSTypedObject type,
        int index
    ) throws DBCException {
        if (resultSet instanceof JDBCResultSet jdbc) {
            if (type.getTypeID() == Types.TIME && !formatSettings.isUseNativeDateTimeFormat()) {
                try {
                    //
                    // psql driver carries all the values in a byte arrays inside the PgResultSet::thisRow::data field,
                    // which is being parsed by get-methods without reloading, so it is ok to access one multiple times
                    // (previous approach WAS doing that always anyway)
                    String rawString = jdbc.getString(index + 1);
                    if (rawString == null) {
                        return null;
                    } else {
                        // org.postgresql.jdbc.TypeInfoCache has hardcoded Types.TIME for both TIMETZ and TIME, so it itself recognizes them
                        // but DOES NOT EXPOSE this information for us. While should have been returning Types.TIME_WITH_TIMEZONE for TIMETZ
                        // jdbc.getObject<OffsetTime> on a LocalTime value throws conversion exception and vice versa, we don't want that!
                        // A time of day has no sign: a '+' or '-' starts the offset of a timetz value (west of UTC too:
                        // '23:59:59-05:30' was read as a time without offset and shown in the JVM's offset)
                        if (rawString.indexOf('+') > 0 || rawString.indexOf('-') > 0) {
                            // psql driver does the same startsWith(..) then custom string parsing manually, see
                            // org.postgresql.jdbc.TimestampUtils::toOffsetTime called from PgResultSet::getOffsetTime
                            // let's do the same
                            if (rawString.startsWith(TIME_END_OF_DAY_STRING)) {
                                // but instead of OffsetTime.MAX which is '23:59:59.999999999-18:00', we want zone-specific END_OF_DAY
                                return DBDOffsetEndOfDayValue.withOffset(
                                    ZoneOffset.of(rawString.substring(TIME_END_OF_DAY_STRING.length()))
                                );
                            } else {
                                return jdbc.getObject(index + 1, OffsetTime.class);
                            }
                        } else {
                            // psql driver does literally the same, see
                            // org.postgresql.jdbc.TimestampUtils::toLocalTime called from PgResultSet::getLocalTime
                            // let's do the same as postgresql jdbc driver
                            if (TIME_END_OF_DAY_STRING.equals(rawString)) {
                                // but instead of LocalTime.MAX which is '23:59:59.999999999' in-the-day, we want zone-less END_OF_DAY
                                return DBDEndOfDayValue.withoutOffset();
                            } else {
                                return jdbc.getObject(index + 1, LocalTime.class);
                            }
                        }
                    }
                } catch (SQLException e) {
                    log.debug("Exception caught when fetching time value", e);
                }
            }
        }
        return super.fetchValueObject(session, resultSet, type, index);
    }

    @Override
    public void bindValueObject(@NotNull DBCSession session, @NotNull DBCStatement statement, @NotNull DBSTypedObject type, int index, Object value) throws DBCException {
        // setTime takes a java.sql.Time, which has neither the fraction nor the offset: the server reads the text exactly
        if (value instanceof LocalTime localTime) {
            value = SERVER_TIME_FORMAT.format(localTime);
        } else if (value instanceof DBDExactTime time) {
            value = SERVER_TIME_FORMAT.format(toServerTime(time));
        } else if (value instanceof OffsetTime offsetTime) {
            value = SERVER_OFFSET_TIME_FORMAT.format(offsetTime);
        } else if (value instanceof DBDEndOfDayValue
            && (type.getTypeID() == Types.TIME || type.getTypeID() == Types.TIME_WITH_TIMEZONE)) {
            // No type of Java has 24:00:00: setTime would store 23:59:59, or find that row
            value = getServerText(type, value);
        }
        if (value instanceof String) {
            try {
                ((JDBCPreparedStatement)statement).setObject(index + 1, value.toString(),
                    ((PostgreDataSource)session.getDataSource()).getServerType().getParameterBindType(type, value));
            }
            catch (SQLException e) {
                throw new DBCException(ModelMessages.model_jdbc_exception_could_not_bind_statement_parameter, e);
            }
            return;
        }
        super.bindValueObject(session, statement, type, index, value);
    }

    @NotNull
    @Override
    public String getValueDisplayString(@NotNull DBSTypedObject column, Object value, @NotNull DBDDisplayFormat format) {
        if (format == DBDDisplayFormat.NATIVE) {
            if (value instanceof java.sql.Time time) {
                value = toServerTime(time);
            }
            if (value instanceof DBDOffsetEndOfDayValue endOfDay) {
                return "'" + TIME_END_OF_DAY_STRING + endOfDay.getOffset() + "'";
            } else if (value instanceof DBDEndOfDayValue) {
                return "'" + TIME_END_OF_DAY_STRING + "'";
            } else if (value instanceof LocalTime localTime && localTime.getNano() != 0) {
                // The default form ('HH:mm:ss') has no fraction
                return "'" + SERVER_TIME_FORMAT.format(localTime) + "'";
            } else if (value instanceof LocalDateTime dateTime) {
                return "'" + withEra(NATIVE_TIMESTAMP_FORMAT.format(dateTime), dateTime) + "'";
            } else if (value instanceof Timestamp timestamp) {
                // The default form of a timestamptz had no offset, so the text named the instant only in a session of the
                // JVM's zone
                boolean zoned = isTimestampWithTimeZone(column);
                if (zoned || timestamp.getNanos() % 1_000_000 != 0) {
                    // The default form has milliseconds only; the same wall time in the JVM's zone, as that form writes it
                    try {
                        TemporalAccessor dateTime;
                        DateTimeFormatter nativeFormat;
                        if (zoned) {
                            OffsetDateTime zonedTime = DateTimeDataFormatter.toOffsetDateTime(timestamp);
                            dateTime = zonedTime;
                            nativeFormat = zonedTime.getOffset().getTotalSeconds() % 60 == 0 ?
                                NATIVE_TIMESTAMP_TZ_FORMAT : NATIVE_TIMESTAMP_TZ_SECONDS_FORMAT;
                        } else {
                            dateTime = DateTimeDataFormatter.toLocalDateTime(timestamp);
                            nativeFormat = NATIVE_TIMESTAMP_FORMAT;
                        }
                        return "'" + withEra(nativeFormat.format(dateTime), dateTime) + "'";
                    } catch (DateTimeException e) {
                        // The default form writes the leap day, which the server refuses, as it refuses it from the driver
                        log.debug("No PostgreSQL date for " + timestamp, e);
                    }
                }
            }
            if ((value instanceof Date || value instanceof LocalDate || value instanceof LocalDateTime) && DateTimeDataFormatter.isBC(value)) {
                String text = super.getValueDisplayString(column, value, format);
                return text.substring(0, text.length() - 1) + DateTimeDataFormatter.BC_SUFFIX + "'";
            }
        }
        return super.getValueDisplayString(column, value, format);
    }

    @NotNull
    @Override
    protected String getFormatterId(DBSTypedObject column) {
        switch (PostgreUtils.getValueTypeName(column)) {
            case PostgreConstants.TYPE_TIMETZ:
                return DBDDataFormatter.TYPE_NAME_TIME_TZ;
            case PostgreConstants.TYPE_TIMESTAMPTZ:
                return DBDDataFormatter.TYPE_NAME_TIMESTAMP_TZ;
        }
        return super.getFormatterId(column);
    }

}