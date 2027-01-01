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
package com.seizia.chromite.model.impl.jdbc.data.handlers;

import org.jkiss.code.NotNull;
import org.jkiss.code.Nullable;
import com.seizia.chromite.model.DBConstants;
import com.seizia.chromite.model.DBUtils;
import com.seizia.chromite.model.DBValueFormatting;
import com.seizia.chromite.model.data.*;
import com.seizia.chromite.model.exec.DBCException;
import com.seizia.chromite.model.exec.DBCResultSet;
import com.seizia.chromite.model.exec.DBCSession;
import com.seizia.chromite.model.exec.DBCStatement;
import com.seizia.chromite.model.exec.jdbc.JDBCPreparedStatement;
import com.seizia.chromite.model.exec.jdbc.JDBCResultSet;
import com.seizia.chromite.model.impl.data.DateTimeCustomValueHandler;
import com.seizia.chromite.model.impl.data.formatters.DateTimeDataFormatter;
import com.seizia.chromite.model.messages.ModelMessages;
import com.seizia.chromite.model.sql.SQLState;
import com.seizia.chromite.model.sql.SQLUtils;
import com.seizia.chromite.model.struct.DBSTypedObject;
import org.jkiss.utils.CommonUtils;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.sql.Types;
import java.text.DateFormat;
import java.text.Format;
import java.text.ParseException;
import java.text.SimpleDateFormat;
import java.time.*;
import java.time.format.DateTimeFormatter;
import java.time.format.DateTimeFormatterBuilder;
import java.time.format.DateTimeParseException;
import java.time.temporal.ChronoField;
import java.time.temporal.Temporal;
import java.util.Date;
import java.util.GregorianCalendar;
import java.util.Locale;
import java.util.TimeZone;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * JDBC date/time value handler
 *
 * 설계: values of other Java date/time types are converted to the JDBC type of the column before binding. An
 * OffsetDateTime or ZonedDateTime is an instant, so it becomes the Timestamp of the same instant.
 *
 * 변경 이력:
 * - 2026-11-07 Chromite: OffsetDateTime keeps its instant (its wall time was read in the JVM time zone, which moved
 *   SQL Server datetimeoffset values copied to PostgreSQL timestamptz or MySQL DATETIME by the offset difference),
 *   ZonedDateTime is accepted (Oracle TIMESTAMP WITH TIME ZONE values failed with "Timestamp format must be ...");
 *   class comment said "string value handler".
 * - 2026-11-07 Chromite: a time of day given as text goes into a TIMESTAMP column on 1970-01-01 (MariaDB TIME into
 *   Oracle failed with ORA-01843).
 * - 2026-12-17 Chromite: the NATIVE text (SQL literal) of an OffsetTime keeps its offset and fraction
 *   ('10:11:12.5+09:00'); it was made a java.sql.Time, so Generate SQL wrote a PostgreSQL timetz without them
 *   (defect 431, docs/chromite/swing-result-generate-sql.md).
 * - 2026-12-27 Chromite: no special zero date value any more. It was bound as 1970-01-01 in every database but MySQL; MySQL
 *   gives such a date as text (task 906, docs/chromite/mysql-zero-dates.md).
 * - 2026-12-28 Chromite: the refusal of a value that is no date names the value and the column. It was the text of a Java
 *   exception, often "null" (task 949, docs/chromite/swing-data-transfer.md "값이 될 수 없는 것").
 * - 2026-12-28 Chromite: a typed time of day no longer goes into a TIMESTAMP column on 1970-01-01, it is refused. A text
 *   with a zone becomes a Timestamp in every database, not only in PostgreSQL (task 941, docs/chromite/date-input.md).
 * - 2026-12-28 Chromite: a value with an offset before 1582 keeps its date when it is bound as a Timestamp. The instant moved
 *   it by the difference of the calendars (task 948, docs/chromite/offset-seconds.md).
 * - 2026-12-28 Chromite: a wall time that java.util.Date does not have (02:30 when daylight saving time starts, 10 October
 *   1582) stays a LocalDateTime or LocalDate, read, shown, bound and in SQL. It became 03:30, and a save by such a key changed
 *   the row of 03:30 (task 983, docs/chromite/missing-times.md).
 * - 2026-12-28 Chromite: a wrapped NULL is NULL, it was refused (task 980, docs/chromite/swing-data-transfer.md "기하 값").
 * - 2026-12-28 Chromite: a time of day made of another value keeps its fraction, a LocalTime of PostgreSQL lost it
 *   (task 1001, docs/chromite/exact-times.md).
 * - 2026-12-28 Chromite: 24:00:00 of PostgreSQL is refused for a column of times unless the handler of the database binds it.
 *   It was stored as 23:59:59 (task 1018, docs/chromite/exact-times.md).
 * - 2026-12-28 Chromite: a time that the JVM's zone skips is refused in a column of instants also when typed. It was stored an
 *   hour later (task 977, docs/chromite/date-input.md "순간을 담는 열").
 * - 2026-12-28 Chromite: the SQL literal of an instant has all digits and its offset as +09:00. It was the display text, cut to
 *   milliseconds and refused by H2. One before 1582 is bound as it is: H2 stored another day (task 977, the same section).
 * - 2026-12-28 Chromite: every value with an offset that goes into a TIMESTAMP column becomes the Timestamp of its instant, not
 *   only a typed one: a bulk load wrote the display text, without microseconds. A value that is read stays as the driver gives it
 *   (task 977, docs/chromite/date-input.md "파일과 글 열의 글").
 * - 2027-01-02 Chromite: a time of day with an offset goes into a column without a zone as it is written, also with the values in the
 *   statement. The literal had the offset: H2 stored another time, MySQL and MariaDB refused it (task 1411,
 *   docs/chromite/exact-times.md "오프셋이 있는 시각").
 */
public class JDBCDateTimeValueHandler extends DateTimeCustomValueHandler {

    public static final ThreadLocal<SimpleDateFormat> DEFAULT_DATETIME_FORMAT = ThreadLocal.withInitial(() -> new SimpleDateFormat("''" + DBConstants.DEFAULT_TIMESTAMP_FORMAT + "''"));
    public static final ThreadLocal<SimpleDateFormat> DEFAULT_DATETIME_TZ_FORMAT = ThreadLocal.withInitial(() -> new SimpleDateFormat("''" + DBConstants.DEFAULT_TIMESTAMP_TZ_FORMAT + "''"));
    public static final ThreadLocal<SimpleDateFormat> DEFAULT_DATE_FORMAT = ThreadLocal.withInitial(() -> new SimpleDateFormat("''" + DBConstants.DEFAULT_DATE_FORMAT + "''"));
    public static final ThreadLocal<SimpleDateFormat> DEFAULT_TIME_FORMAT = ThreadLocal.withInitial(() -> new SimpleDateFormat("''" + DBConstants.DEFAULT_TIME_FORMAT + "''"));
    public static final ThreadLocal<SimpleDateFormat> DEFAULT_TIME_TZ_FORMAT = ThreadLocal.withInitial(() -> new SimpleDateFormat("''" + DBConstants.DEFAULT_TIME_TZ_FORMAT + "''"));
    // A time with its offset as SQL writes it: fraction only when there is one, offset always as +hh:mm (not "Z")
    private static final DateTimeFormatter NATIVE_OFFSET_TIME_FORMAT = new DateTimeFormatterBuilder()
        .appendPattern("HH:mm:ss")
        .appendFraction(ChronoField.NANO_OF_SECOND, 0, 9, true)
        .appendOffset("+HH:MM", "+00:00")
        .toFormatter();
    private static final DateTimeFormatter EXACT_TIME_FORMAT = new DateTimeFormatterBuilder()
        .appendPattern("HH:mm:ss")
        .appendFraction(ChronoField.NANO_OF_SECOND, 0, 9, true)
        .toFormatter();
    private static final DateTimeFormatter EXACT_TIMESTAMP_FORMAT = new DateTimeFormatterBuilder()
        .appendPattern("uuuu-MM-dd ")
        .append(EXACT_TIME_FORMAT)
        .toFormatter();
    private static final DateTimeFormatter EXACT_OFFSET_TIMESTAMP_FORMAT = new DateTimeFormatterBuilder()
        .append(EXACT_TIMESTAMP_FORMAT)
        .appendOffset("+HH:MM", "+00:00")
        .toFormatter();
    private static final int NANOS_IN_MILLI = 1_000_000;

    // How a server and its driver write a time, without the fraction
    private static final DateTimeFormatter SERVER_TEXT_FORMAT = DateTimeFormatter.ofPattern("uuuu-MM-dd HH:mm:ss");
    private static final Pattern TEXT_FRACTION = Pattern.compile("(?<=^.{19})\\.(\\d{1,9})");
    private static final int DATE_LENGTH = 10;
    private static final int DATE_TIME_LENGTH = 19;

    public JDBCDateTimeValueHandler(DBDFormatSettings formatSettings) {
        super(formatSettings);
    }

    @Override
    public Object getValueFromObject(@NotNull DBCSession session, @NotNull DBSTypedObject type, @Nullable Object object, boolean copy, boolean validateValue) throws DBCException {
        Object value = super.getValueFromObject(session, type, DBUtils.isNullValue(object) ? null : object, copy, validateValue);
        if (value instanceof Date || value instanceof LocalDate || value instanceof LocalDateTime) {
            LocalDateTime wallTime = getMissingTime(value);
            if (wallTime != null) {
                return getMissingTimeValue(type, wallTime);
            }
            return switch (type.getTypeID()) {
                case Types.TIME, Types.TIME_WITH_TIMEZONE -> getTimeValue(value);
                case Types.DATE -> getDateValue(value);
                default -> getTimestampValue(value);
            };
        }
        if (value instanceof OffsetTime && isTimeWithoutZone(type)) {
            return getTimeValue(value);
        }
        if (hasOffset(value) && type.getTypeID() == Types.TIMESTAMP) {
            // The column has the value of the driver, not an offset
            return getTimestampValue(value);
        }
        if (!validateValue && value instanceof String text && type.getTypeID() == Types.TIMESTAMP) {
            // A time of day that the source keeps as text (MariaDB TIME, which may exceed 24 hours) going to a
            // timestamp column (Oracle has no TIME type): the text was bound as is and failed with ORA-01843.
            // It goes on 1970-01-01 like a java.sql.Time value.
            try {
                return getTimestampValue(LocalDate.EPOCH.atTime(LocalTime.parse(text.trim())));
            } catch (DateTimeParseException e) {
                // Not a time of day: keep the text
            }
        }
        return value;
    }

    @Override
    public Object fetchValueObject(@NotNull DBCSession session, @NotNull DBCResultSet resultSet, @NotNull DBSTypedObject type, int index) throws DBCException {
        try {
            if (resultSet instanceof JDBCResultSet dbResults) {

                // check for native format
                if (formatSettings.isUseNativeDateTimeFormat()) {
                    try {
                        return readNativeText(dbResults, type, index + 1);
                    } catch (SQLException e) {
                        log.debug("Can't read date/time value as string: " + e.getMessage());
                    }
                }

                // It seems that some drivers doesn't support reading date/time values with explicit calendar
                // So let's use simple version
                return switch (type.getTypeID()) {
                    case Types.TIME, Types.TIME_WITH_TIMEZONE -> dbResults.getTime(index + 1);
                    case Types.DATE -> {
                        if (isReadDateAsObject()) {
                            Object value = getValueFromObject(session, type, dbResults.getObject(index + 1), false, false);
                            yield readMovedTime(dbResults, type, index + 1, value);
                        }
                        yield readMovedTime(dbResults, type, index + 1, dbResults.getDate(index + 1));
                    }
                    default -> {
                        Object object = dbResults.getObject(index + 1);
                        // The cell shows the offset, also in a column that the driver calls a TIMESTAMP
                        Object value = hasOffset(object) ? object : getValueFromObject(session, type, object, false, false);
                        yield readMovedTime(dbResults, type, index + 1, value);
                    }
                };
            } else {
                return resultSet.getAttributeValue(index);
            }
        } catch (SQLException e) {
            try {
                if (e.getCause() instanceof ParseException ||
                    e.getCause() instanceof UnsupportedOperationException) {
                    // [SQLite] workaround.
                    Object objectValue = ((JDBCResultSet) resultSet).getObject(index + 1);
                    if (objectValue instanceof Date) {
                        return objectValue;
                    } else if (objectValue instanceof String) {
                        // Do not convert to Date object because table column has STRING type
                        // and it will be converted in string at late binding stage making incorrect string value: Date.toString()
                        return objectValue;
                    } else if (objectValue != null) {
                        // Perhaps some database-specific timestamp representation. E.lg. H2 TimestampWithTimezone
                        return objectValue.toString();
                    } else {
                        return null;
                    }
                } else if (
                    SQLState.SQL_42000.getCode().equals(e.getSQLState()) ||
                        SQLState.SQL_S1009.getCode().equals(e.getSQLState()) ||
                        SQLState.SQL_HY000.getCode().equals(e.getSQLState())) {
                    // [MySQL, Netezza] workaround. Time value may be interval (should be read as string)
                    return ((JDBCResultSet) resultSet).getString(index + 1);
                }
            } catch (SQLException e1) {
                // Ignore
                log.debug("Can't retrieve datetime object", e1);
                return null;
            }
            throw new DBCException(e, session.getExecutionContext());
        }
    }

    /**
     * Whether a time of day with an offset loses the offset in the column. Without a date it is no instant, so no other time of
     * day is right for it.
     */
    protected boolean isTimeWithoutZone(@NotNull DBSTypedObject type) {
        String typeName = CommonUtils.notEmpty(type.getTypeName()).toUpperCase(Locale.ENGLISH);
        return type.getTypeID() == Types.TIME && !typeName.contains("ZONE") && !typeName.contains("TIMETZ"); //$NON-NLS-1$ //$NON-NLS-2$
    }

    private static boolean hasOffset(@Nullable Object value) {
        return value instanceof OffsetDateTime || value instanceof ZonedDateTime;
    }

    /**
     * Whether a column has wall times, not instants, and so may have one that java.util.Date does not have.
     */
    protected boolean isWallTime(@NotNull DBSTypedObject type) {
        return type.getTypeID() == Types.TIMESTAMP || type.getTypeID() == Types.DATE;
    }

    @Nullable
    private Object readMovedTime(@NotNull JDBCResultSet resultSet, @NotNull DBSTypedObject type, int column, @Nullable Object value) {
        return value instanceof Date date && isWallTime(type) ? readMovedTime(resultSet, column, date) : value;
    }

    /**
     * The value of a cell with a wall time if the driver made another time of it: the same cell is read again, as the types of
     * java.time.
     *
     * @param value what the driver gave, returned if it is right. A {@link DBDUncertainTime} if the driver can't tell.
     */
    @NotNull
    public static Object readMovedTime(@NotNull ResultSet resultSet, int column, @NotNull Date value) {
        if (!DateTimeDataFormatter.isMovedTime(value)) {
            return value;
        }
        try {
            if (value instanceof java.sql.Date) {
                LocalDate day = resultSet.getObject(column, LocalDate.class);
                if (day != null) {
                    return DateTimeDataFormatter.isInJavaCalendar(day) ? value : day;
                }
            } else {
                LocalDateTime dateTime = resultSet.getObject(column, LocalDateTime.class);
                if (dateTime != null) {
                    // Another time of the java calendar is one in the zone of the server, of which the driver made this instant
                    return isMadeOf(value, dateTime) ? dateTime : value;
                }
            }
        } catch (SQLException | RuntimeException | LinkageError e) {
            log.debug("Can't read a date/time value as a java.time object: " + e.getMessage());
        }
        try {
            // Only another text than the one of the value is a proof: a driver may write the text of the value it made
            LocalDateTime dateTime = parseText(resultSet.getString(column));
            if (dateTime != null && isMadeOf(value, dateTime)) {
                return value instanceof java.sql.Date ? dateTime.toLocalDate() : dateTime.withNano(getTimestampValue(value).getNanos());
            }
        } catch (SQLException e) {
            log.debug("Can't read a date/time value as a string: " + e.getMessage());
        }
        return value instanceof java.sql.Date day ? new DBDUncertainTime.UncertainDate(day)
            : new DBDUncertainTime.UncertainTimestamp(getTimestampValue(value));
    }

    /**
     * Whether a value is the one that java.util.Date has for a wall time which it does not have. The texts that are compared
     * have no fraction.
     */
    private static boolean isMadeOf(@NotNull Date value, @NotNull LocalDateTime dateTime) {
        return !DateTimeDataFormatter.isInJavaCalendar(dateTime)
            && Timestamp.valueOf(dateTime).toInstant().getEpochSecond() == Instant.ofEpochMilli(value.getTime()).getEpochSecond();
    }

    /**
     * The text of the driver. Some drivers write it from a value of java.util.Date, so it may name another time too.
     */
    @Nullable
    private Object readNativeText(@NotNull JDBCResultSet resultSet, @NotNull DBSTypedObject type, int column) throws SQLException {
        String text = resultSet.getString(column);
        LocalDateTime dateTime = isWallTime(type) ? parseText(text) : null;
        if (dateTime == null || !DateTimeDataFormatter.isInJavaCalendar(dateTime)) {
            return text;
        }
        Matcher fraction = TEXT_FRACTION.matcher(text);
        if (fraction.find()) {
            dateTime = dateTime.withNano(Integer.parseInt((fraction.group(1) + "00000000").substring(0, 9)));
        }
        Date shown = type.getTypeID() == Types.DATE ? getDateValue(dateTime) : getTimestampValue(dateTime);
        Object value = readMovedTime(resultSet, type, column, shown);
        if (value == shown) {
            return text;
        }
        if (value instanceof DBDUncertainTime) {
            return value;
        }
        String exact = value instanceof LocalDateTime wallTime ? SERVER_TEXT_FORMAT.format(wallTime) : value.toString();
        // A text without seconds is shorter
        return text.length() > exact.length() ? exact + text.substring(exact.length()) : exact;
    }

    /**
     * The wall time that the text of a server begins with (2026-03-08 02:30:00.0000), to the second.
     */
    @Nullable
    private static LocalDateTime parseText(@Nullable String text) {
        if (text == null || text.length() < DATE_LENGTH) {
            return null;
        }
        try {
            return text.length() < DATE_TIME_LENGTH ? LocalDate.parse(text.substring(0, DATE_LENGTH)).atStartOfDay()
                : LocalDateTime.parse(text.substring(0, DATE_TIME_LENGTH).replace(' ', 'T'));
        } catch (DateTimeParseException e) {
            return null;
        }
    }

    /**
     * The wall time that a value stands for if java.util.Date does not have it, otherwise null.
     */
    @Nullable
    private static LocalDateTime getMissingTime(@NotNull Object value) {
        LocalDateTime dateTime = switch (value) {
            case LocalDateTime time -> time;
            case LocalDate date -> date.atStartOfDay();
            // The first hour of the day is skipped: the date has the next one
            case java.sql.Date date when DateTimeDataFormatter.isMovedTime(date) ->
                DateTimeDataFormatter.toLocalDateTime(date).toLocalDate().atStartOfDay();
            default -> null;
        };
        return dateTime == null || DateTimeDataFormatter.isInJavaCalendar(dateTime) ? null : dateTime;
    }

    /**
     * The value of a column for a wall time that java.util.Date does not have. A column of instants has no such time in the zone
     * of the JVM either.
     */
    @NotNull
    protected Object getMissingTimeValue(@NotNull DBSTypedObject type, @NotNull LocalDateTime dateTime) {
        return switch (type.getTypeID()) {
            case Types.TIME, Types.TIME_WITH_TIMEZONE -> getTimeValue(dateTime);
            case Types.DATE -> DateTimeDataFormatter.isInJavaCalendar(dateTime.toLocalDate()) ? getDateValue(dateTime) : dateTime.toLocalDate();
            default -> isWallTime(type) ? dateTime : new RefusedText(SERVER_TEXT_FORMAT.format(dateTime));
        };
    }

    /**
     * Binds a wall time that java.util.Date does not have.
     *
     * @param value a LocalDateTime, or a LocalDate for a column of dates
     */
    protected void bindMissingTime(@NotNull JDBCPreparedStatement statement, @NotNull DBSTypedObject type, int parameter, @NotNull Temporal value)
        throws SQLException, DBCException {
        statement.setObject(parameter, value);
    }

    /**
     * Binds a time of day.
     */
    protected void bindTime(@NotNull DBCSession session, @NotNull JDBCPreparedStatement statement, int parameter, @NotNull java.sql.Time value)
        throws SQLException {
        statement.setTime(parameter, value);
    }

    /**
     * Cuts the digits that a server doesn't read. They are never rounded: 23:59:59.9999999 would become 24:00:00.
     */
    @NotNull
    private static Temporal cutFraction(@NotNull Temporal time, int digits) {
        int nanos = time.get(ChronoField.NANO_OF_SECOND);
        return time.with(ChronoField.NANO_OF_SECOND, nanos - nanos % (int) Math.pow(10, 9 - digits));
    }

    /**
     * The text of a time of day as a server reads it.
     *
     * @param digits the most digits of the fraction that the server reads
     */
    @NotNull
    protected static String getExactTimeText(@NotNull java.sql.Time value, int digits) {
        return EXACT_TIME_FORMAT.format(cutFraction(DBDExactTime.toLocalTime(value), digits));
    }

    /**
     * The SQL literal of a time of day with a fraction, or of a timestamp with more than milliseconds.
     *
     * @param digits the most digits of the fraction that the server reads
     * @return null if the default formats write the whole value
     */
    @Nullable
    protected static String getExactLiteral(@NotNull DBSTypedObject type, @Nullable Object value, int digits) {
        if (type.getTypeID() == Types.TIME && (value instanceof Date || value instanceof LocalTime)) {
            java.sql.Time time = getTimeValue(value);
            return DBDExactTime.toLocalTime(time).getNano() == 0 ? null : "'" + getExactTimeText(time, digits) + "'";
        }
        if (type.getTypeID() == Types.TIMESTAMP && (value instanceof Timestamp || value instanceof LocalDateTime)) {
            LocalDateTime time = value instanceof LocalDateTime dateTime ? dateTime : DateTimeDataFormatter.toLocalDateTime((Date) value);
            if (time.getNano() % NANOS_IN_MILLI != 0) {
                return "'" + EXACT_TIMESTAMP_FORMAT.format(cutFraction(time, digits)) + "'";
            }
        }
        return null;
    }

    /**
     * Allow to read datatime from LocalTime object
     */
    protected boolean isReadDateAsObject() {
        return false;
    }

    @Override
    public void bindValueObject(@NotNull DBCSession session, @NotNull DBCStatement statement, @NotNull DBSTypedObject type, int index, @Nullable Object value) throws DBCException {
        try {
            JDBCPreparedStatement dbStat = (JDBCPreparedStatement) statement;
            // JDBC uses 1-based indexes
            if (value == null) {
                dbStat.setNull(index + 1, type.getTypeID());
            } else if (value instanceof String) {
                // Some custom value format.
                dbStat.setString(index + 1, (String) value);
            } else if (value instanceof RefusedText) {
                // Its text may name a date, which Timestamp.valueOf would move
                throw DBValueFormatting.getNotBoundError(value, type);
            } else if (value instanceof LocalDateTime dateTime && type.getTypeID() == Types.TIMESTAMP
                && !DateTimeDataFormatter.isInJavaCalendar(dateTime)
            ) {
                bindMissingTime(dbStat, type, index + 1, dateTime);
            } else if (value instanceof LocalDate date && type.getTypeID() == Types.DATE && !DateTimeDataFormatter.isInJavaCalendar(date)) {
                bindMissingTime(dbStat, type, index + 1, date);
            } else {
                switch (type.getTypeID()) {
                    case Types.TIME:
                    case Types.TIME_WITH_TIMEZONE:
                        bindTime(session, dbStat, index + 1, getTimeValue(value));
                        break;
                    case Types.DATE:
                        dbStat.setDate(index + 1, getDateValue(value));
                        break;
                    default:
                        Timestamp timestamp = getTimestampValue(value);
                        if (type.getTypeID() == Types.TIMESTAMP_WITH_TIMEZONE && value instanceof OffsetDateTime dateTime
                            && !dateTime.toInstant().equals(timestamp.toInstant())
                        ) {
                            // Before 1582 a Timestamp has the date but not the instant, and H2 takes its instant
                            dbStat.setObject(index + 1, dateTime);
                        } else {
                            dbStat.setTimestamp(index + 1, timestamp);
                        }
                        break;
                }
            }
        } catch (IllegalArgumentException e) {
            // From the valueOf methods of java.sql, which read the text of an unknown object
            throw DBValueFormatting.getNotBoundError(value, type);
        } catch (SQLException e) {
            throw new DBCException(ModelMessages.model_jdbc_exception_could_not_bind_statement_parameter, e);
        }
    }

    @NotNull
    @Override
    public String getValueDisplayString(@NotNull DBSTypedObject column, Object value, @NotNull DBDDisplayFormat format) {
        if (format == DBDDisplayFormat.NATIVE) {
            // // Looks like it should have been like this, but this is not for hotfix, because touches everything
            // value = switch (column.getTypeID()) {
            //     case Types.TIMESTAMP, Types.TIMESTAMP_WITH_TIMEZONE -> getTimestampValue(value);
            //     case Types.TIME, Types.TIME_WITH_TIMEZONE -> getTimeValue(value);
            //     case Types.DATE -> getDateValue(value);
            //     default -> value;
            // };
            if (value instanceof LocalDate || value instanceof LocalDateTime) {
                LocalDateTime wallTime = value instanceof LocalDate date ? date.atStartOfDay() : (LocalDateTime) value;
                if (DateTimeDataFormatter.isInJavaCalendar(wallTime)) {
                    value = value instanceof LocalDate ? getDateValue(value) : getTimestampValue(value);
                } else if (getNativeValueFormat(column) instanceof DateFormat nativeFormat) {
                    return formatMissingTime(nativeFormat, wallTime);
                }
            } else if (value instanceof LocalTime localTime) {
                value = getTimeValue(localTime);
            } else if (value instanceof OffsetTime offsetTime) {
                // A java.sql.Time has neither the offset nor the fraction: '10:11:12.5+09:00' keeps the value
                return SQLUtils.quoteString(column, NATIVE_OFFSET_TIME_FORMAT.format(offsetTime));
            } else if (value instanceof OffsetDateTime dateTime && isInstant(column)) {
                // The display format has milliseconds and an offset like +0900, which H2 refuses
                return SQLUtils.quoteString(
                    column, EXACT_OFFSET_TIMESTAMP_FORMAT.format(DateTimeDataFormatter.toWholeMinuteOffset(dateTime)));
            }
            if (value instanceof Date) {
                Format nativeFormat = getNativeValueFormat(column);
                if (nativeFormat != null) {
                    try {
                        return nativeFormat.format(value);
                    } catch (Exception e) {
                        log.error("Error formatting date", e);
                    }
                }
            }
        }
        if (format != DBDDisplayFormat.NATIVE && value instanceof LocalDateTime dateTime
            && getFormatter(column) instanceof DateTimeDataFormatter formatter && formatter.getZone() != null) {
            // The time in another zone is the one of an instant
            value = getTimestampValue(dateTime);
        }
        String strValue = super.getValueDisplayString(column, value, format);
        // Native formatters return SQL expressions; fallback formatters return display text.
        if (format == DBDDisplayFormat.NATIVE && !DBUtils.isNullValue(value)
            && (strValue.length() < 2 || !strValue.startsWith("'") || !strValue.endsWith("'"))) {
            strValue = SQLUtils.quoteString(column, strValue);
        }
        return strValue;
    }

    /**
     * Writes a wall time in a format of java.text: its calendar gets the one without gaps.
     */
    @NotNull
    private static String formatMissingTime(@NotNull DateFormat format, @NotNull LocalDateTime dateTime) {
        GregorianCalendar calendar = new GregorianCalendar(TimeZone.getTimeZone(ZoneOffset.UTC));
        calendar.setGregorianChange(new Date(Long.MIN_VALUE));
        DateFormat exactFormat = (DateFormat) format.clone();
        exactFormat.setCalendar(calendar);
        return exactFormat.format(Timestamp.from(dateTime.toInstant(ZoneOffset.UTC)));
    }

    @Nullable
    protected Format getNativeValueFormat(DBSTypedObject type) {
        return switch (type.getTypeID()) {
            case Types.TIMESTAMP -> DEFAULT_DATETIME_FORMAT.get();
            case Types.TIMESTAMP_WITH_TIMEZONE -> DEFAULT_DATETIME_TZ_FORMAT.get();
            case Types.TIME -> DEFAULT_TIME_FORMAT.get();
            case Types.TIME_WITH_TIMEZONE -> DEFAULT_TIME_TZ_FORMAT.get();
            case Types.DATE -> DEFAULT_DATE_FORMAT.get();
            default -> null;
        };
    }

    @NotNull
    protected String getFormatterId(DBSTypedObject column) {
        return switch (column.getTypeID()) {
            case Types.TIME -> DBDDataFormatter.TYPE_NAME_TIME;
            case Types.DATE -> DBDDataFormatter.TYPE_NAME_DATE;
            case Types.TIME_WITH_TIMEZONE -> DBDDataFormatter.TYPE_NAME_TIME_TZ;
            case Types.TIMESTAMP_WITH_TIMEZONE -> DBDDataFormatter.TYPE_NAME_TIMESTAMP_TZ;
            default -> DBDDataFormatter.TYPE_NAME_TIMESTAMP;
        };
    }

    @Nullable
    protected static java.sql.Time getTimeValue(Object value) {
        if (value instanceof java.sql.Time time) {
            return time;
        } else if (value instanceof Timestamp timestamp && timestamp.getNanos() % NANOS_IN_MILLI != 0) {
            return new DBDExactTime(DateTimeDataFormatter.toLocalDateTime(timestamp).toLocalTime());
        } else if (value instanceof Date date) {
            return new java.sql.Time(date.getTime());
        } else if (value instanceof LocalDate localDate) {
            return java.sql.Time.valueOf(localDate.atStartOfDay().toLocalTime());
        } else if (value instanceof LocalDateTime localDateTime) {
            return new DBDExactTime(localDateTime.toLocalTime());
        } else if (value instanceof LocalTime localTime) {
            return new DBDExactTime(localTime);
        } else if (value instanceof OffsetTime offsetTime) {
            return new DBDExactTime(offsetTime.toLocalTime());
        } else if (value instanceof DBDEndOfDayValue) {
            // java.sql.Time has no 24:00:00: valueOf makes 00:00:00 of its text, and 23:59:59 is another time too
            throw new IllegalArgumentException("java.sql.Time can't hold " + value);
        } else if (value != null) {
            return java.sql.Time.valueOf(value.toString());
        } else {
            return null;
        }
    }

    @Nullable
    protected static java.sql.Date getDateValue(Object value) {
        if (value instanceof java.sql.Date date) {
            return date;
        } else if (value instanceof Date date) {
            return new java.sql.Date(date.getTime());
        } else if (value instanceof LocalDate localDate) {
            return java.sql.Date.valueOf(localDate);
        } else if (value instanceof LocalDateTime localDateTime) {
            return java.sql.Date.valueOf(localDateTime.toLocalDate());
        } else if (value != null) {
            return java.sql.Date.valueOf(value.toString());
        } else {
            return null;
        }
    }

    @Nullable
    protected static java.sql.Timestamp getTimestampValue(Object value) {
        if (value instanceof Timestamp timestamp) {
            return timestamp;
        } else if (value instanceof DBDExactTime time) {
            return Timestamp.valueOf(time.toLocalTime().atDate(LocalDate.EPOCH));
        } else if (value instanceof Date date) {
            return new Timestamp(date.getTime());
        } else if (value instanceof LocalDate localDate) {
            return Timestamp.valueOf(localDate.atStartOfDay());
        } else if (value instanceof LocalDateTime localDateTime) {
            return Timestamp.valueOf(localDateTime);
        } else if (value instanceof OffsetDateTime offsetDateTime) {
            return DateTimeDataFormatter.toTimestamp(offsetDateTime);
        } else if (value instanceof ZonedDateTime zonedDateTime) {
            return DateTimeDataFormatter.toTimestamp(zonedDateTime.toOffsetDateTime());
        } else if (value instanceof LocalTime localTime) {
            return Timestamp.valueOf(localTime.atDate(LocalDate.EPOCH));
        } else if (value instanceof OffsetTime offsetTime) {
            return Timestamp.valueOf(offsetTime.toLocalTime().atDate(LocalDate.EPOCH));
        } else if (value instanceof DBDEndOfDayValue) {
            return DBDEndOfDayValue.TIMESTAMP;
        } else if (value != null) {
            return Timestamp.valueOf(value.toString());
        } else {
            return null;
        }
    }

    protected static String getTwoDigitValue(int value) {
        if (value < 10) {
            return "0" + value;
        } else {
            return String.valueOf(value);
        }
    }

}
