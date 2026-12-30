/*
 * DBeaver - Universal Database Manager
 * Copyright (C) 2010-2024 DBeaver Corp and others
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
package com.seizia.chromite.ext.oracle.data;

import org.jkiss.code.NotNull;
import org.jkiss.code.Nullable;
import org.jkiss.dbeaver.DBException;
import com.seizia.chromite.ext.oracle.model.OracleConstants;
import com.seizia.chromite.model.exec.DBCException;
import com.seizia.chromite.model.exec.jdbc.JDBCPreparedStatement;
import com.seizia.chromite.model.exec.jdbc.JDBCResultSet;
import com.seizia.chromite.model.impl.data.formatters.DateTimeDataFormatter;
import com.seizia.chromite.model.struct.DBSTypedObject;
import org.jkiss.utils.BeanUtils;

import java.sql.Connection;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.sql.Types;
import java.time.DateTimeException;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.OffsetDateTime;
import java.time.Year;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.time.ZonedDateTime;
import java.time.format.DateTimeFormatter;
import java.time.format.DateTimeParseException;
import java.time.temporal.ChronoField;
import java.time.temporal.TemporalAccessor;
import java.time.temporal.TemporalQueries;
import java.util.List;
import java.util.TimeZone;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * 설계: 드라이버의 시각 객체를 값으로 바꾼다. 드라이버는 이 번들의 의존성이 아니라 이름으로 부른다.
 * TIMESTAMP WITH LOCAL TIME ZONE은 데이터베이스 시간대로 저장되고, 서버는 세션 시간대의 시각으로 보이고 받는다. 그런데 드라이버의 읽기는 모두
 * JVM 시간대의 시각을 주고, {@code setTimestamp}로 넣은 시각은 서버가 세션 시간대로 읽는다. 세션 시간대의 시각이 두 시간대에서 같은 순간
 * 하나를 뜻하면 {@link Timestamp}, 아니면(ALTER SESSION SET TIME_ZONE, 서머타임이 끝날 때 두 번 오는 한 시간, 지방 평균시) 세션 시간대의
 * {@link ZonedDateTime}으로 준다: 서버와 같은 시각을 보이면서 다른 데이터베이스로 옮겨도 같은 순간이다. 세션의 시간대를 모르면(Java에 없는
 * 지역) JVM 시간대의 {@link OffsetDateTime}으로 준다: 세션의 시각이 아니므로 오프셋을 함께 보인다.
 * 기원전 날짜의 글은 리터럴이 읽는 형태(기원전 44년은 -0044)로 쓴다. 드라이버의 글은 DATE와 시간대가 있는 형식에서 시대를 잃고(0044),
 * TIMESTAMP에서는 ISO 연도(-43)라 서버가 다른 해로 읽는다.
 * 1582년 10월 15일 전의 시간대가 있는 값은 java.util의 달력으로 시간대를 더한다: 드라이버는 Oracle이 저장한 UTC의 날짜를 율리우스력의 윤일이 없는
 * java.time에 넣는다.
 *
 * 변경 이력:
 * - 2026-12-27 TIMESTAMP WITH LOCAL TIME ZONE을 데이터베이스 시간대에서 바꿈. 전에는 JVM 시간대로 저장된 값으로 읽어, 데이터베이스가 UTC이고
 *   PC가 서울이면 9시간 이르게 보이고 그대로 저장됐다 (작업 911, docs/chromite/model-fixes.md "Oracle TIMESTAMP WITH LOCAL TIME ZONE")
 * - 2026-12-27 기원전 날짜의 리터럴과 드라이버의 글 (작업 912, docs/chromite/bc-dates.md)
 * - 2026-12-28 Oracle의 달력에 없거나 다른 날이 되는 날짜를 가려냄({@link #isOracleDate}) (작업 968, docs/chromite/bc-dates.md "다른 달력의 날짜")
 * - 2026-12-28 1582년 10월 5일부터 14일까지를 시간대가 있는 형식과 없는 형식 모두에서 거절함 (작업 983, 같은 절)
 * - 2026-12-28 초가 있는 오프셋의 리터럴이 같은 순간을 가리킴 (작업 939, docs/chromite/offset-seconds.md)
 * - 2026-12-28 UTC로 1500-02-29인 시각을 읽음({@link #readZonedTime}): 드라이버의 오류로 칸이 비고 내보내기가 멈췄다. 시간대를 더해 그 날을
 *   넘은 값은 다른 날로 보였다 (작업 1034, docs/chromite/bc-dates.md "드라이버가 읽지 못하는 날짜").
 *   드라이버가 다른 날로 보내는 값은 키로도 거절함({@link #checkSentValue})
 * - 2026-12-29 시간대가 있는 두 형식의 NULL을 TIMESTAMP로 보냄({@link #bindNull}, 작업 1202, docs/chromite/model-fixes.md
 *   "Oracle이 받지 않던 NULL")
 * - 2026-12-30 지방 평균시(1908년 전의 서울)의 WITH LOCAL TIME ZONE을 순간으로 줌({@link #isToldByTimestamp}). java.util.Date와 서버의 오프셋이
 *   java.time과 달라, 복사하거나 SQL로 내보내면 32분이나 52초가 밀리고 키로 행을 찾지 못했다 (작업 1356, docs/chromite/offset-seconds.md "Oracle의 지방 평균시")
 */
public class OracleTimestampConverter {
    // See  https://docs.oracle.com/en/database/oracle/oracle-database/12.2/jajdb/oracle/sql/TIMESTAMP.html#timestampValue--
    private static final String TO_TIMESTAMP_METHOD_NAME = "timestampValue";
    private static final String TO_OFFSET_DATE_TIME_METHOD_NAME = "offsetDateTimeValue";
    private static final String TO_ZONED_DATE_TIME_METHOD_NAME = "zonedDateTimeValue";
    private static final String SESSION_TIME_ZONE_METHOD_NAME = "getSessionTimeZone";
    private static final String TO_BYTES_METHOD_NAME = "toBytes";
    // The month and the day in the bytes of a stored time, after the two of the year
    private static final int MONTH_BYTE = 2;
    private static final int DAY_BYTE = 3;
    // 4712 BC
    private static final int FIRST_YEAR = -4711;
    private static final LocalDate JULIAN_END = LocalDate.of(1582, 10, 5);
    private static final LocalDate GREGORIAN_START = LocalDate.of(1582, 10, 15);
    // From here on every zone has the same days in both calendars
    private static final Instant SAME_CALENDAR = Instant.parse("1582-10-16T00:00:00Z");
    private static final Pattern SKIPPED_DAY_TEXT = Pattern.compile("\\s*1582-10-(0[5-9]|1[0-4])");
    private static final Pattern YEAR = Pattern.compile("^(-?\\d+)(?=-)");
    private static final DateTimeFormatter OFFSET_TEXT = DateTimeFormatter.ofPattern("uuuu-MM-dd HH:mm:ss.SSSSSSSSS xxx");
    // The driver writes +09:00 as GMT+9:00 and -03:30 as GMT-3:0-30
    private static final Pattern OFFSET = Pattern.compile("(?:GMT)?([+-]?\\d{1,2}):0?([+-]?\\d{1,2})");

    private OracleTimestampConverter() {
    }

    /**
     * @return a Timestamp, or a ZonedDateTime or OffsetDateTime for a TIMESTAMP WITH LOCAL TIME ZONE that the time alone does not tell
     */
    @NotNull
    public static Object toValue(@NotNull Object object, @NotNull Connection connection) throws Exception {
        Class<?> aClass = object.getClass();
        return switch (aClass.getName()) {
        case OracleConstants.TIMESTAMP_CLASS_NAME ->
            invokeNativeMethod(object, TO_TIMESTAMP_METHOD_NAME, null, null);
        case OracleConstants.TIMESTAMPTZ_CLASS_NAME -> invokeNativeMethod(object, TO_TIMESTAMP_METHOD_NAME,
                new Class<?>[] { Connection.class }, new Object[] { connection });
        case OracleConstants.TIMESTAMPLTZ_CLASS_NAME -> toLocalZoneValue(object, connection);
        default -> throw new DBException("Unsupported Oracle TIMESTAMP type: " + aClass.getName());
        };
    }

    @NotNull
    private static Object toLocalZoneValue(@NotNull Object object, @NotNull Connection connection) throws Exception {
        Class<?>[] types = {Connection.class};
        Object[] args = {connection};
        Object dayBefore = getDayBeforeLeapDay(object);
        if (dayBefore != null) {
            object = dayBefore;
        }
        Instant instant;
        try {
            object.getClass().getMethod(TO_OFFSET_DATE_TIME_METHOD_NAME, types);
            // Not timestampValue: it keeps the time zone of the first database it met for all others
            instant = ((OffsetDateTime) invokeNativeMethod(object, TO_OFFSET_DATE_TIME_METHOD_NAME, types, args)).toInstant();
        } catch (NoSuchMethodException e) {
            // Drivers before JDBC 4.2
            instant = ((Timestamp) invokeNativeMethod(object, TO_TIMESTAMP_METHOD_NAME, types, args)).toInstant();
        }
        ZoneId localZone = ZoneId.systemDefault();
        ZoneId sessionZone = parseZone((String) invokeNativeMethod(connection, SESSION_TIME_ZONE_METHOD_NAME, null, null));
        if (sessionZone == null) {
            // Shown with its offset: it is not the time the session would show
            return toServerTime(instant.atZone(localZone), dayBefore != null).toOffsetDateTime();
        }
        ZonedDateTime value = instant.atZone(sessionZone);
        if (dayBefore != null || isOtherCalendar(value)) {
            // A Timestamp can have 29 February 1500, and no zone has a time twice so early
            Timestamp utc = toUtcTimestamp(value, dayBefore != null);
            long wallTime = utc.getTime() + value.getOffset().getTotalSeconds() * 1000L;
            Timestamp timestamp = new Timestamp(wallTime - TimeZone.getDefault().getOffset(wallTime));
            timestamp.setNanos(utc.getNanos());
            return timestamp;
        }
        LocalDateTime dateTime = value.toLocalDateTime();
        List<ZoneOffset> offset = List.of(value.getOffset());
        return offset.equals(sessionZone.getRules().getValidOffsets(dateTime)) && offset.equals(localZone.getRules().getValidOffsets(dateTime))
            && isToldByTimestamp(value) ? Timestamp.valueOf(dateTime) : value;
    }

    /**
     * Whether java.util.Date and the server take the wall time for the same instant as java.time. In a local mean time they don't:
     * java.util.Date has the later standard offset before 1900, and the offsets of the server have no seconds.
     */
    private static boolean isToldByTimestamp(@NotNull ZonedDateTime value) {
        return value.toInstant().isBefore(SAME_CALENDAR) || value.getOffset().getTotalSeconds() % 60 == 0
            && Timestamp.valueOf(value.toLocalDateTime()).toInstant().equals(value.toInstant());
    }

    /**
     * The driver's text of a TIMESTAMP WITH LOCAL TIME ZONE, for a literal. It is the time of java.util.Date with the name of the
     * zone, for which the server has another offset in a local mean time.
     */
    @NotNull
    static String toLocalZoneText(@NotNull String text, @NotNull ZonedDateTime value) {
        return !isToldByTimestamp(value)
            ? OFFSET_TEXT.format(DateTimeDataFormatter.toWholeMinuteOffset(value.toOffsetDateTime())) : text;
    }

    /**
     * A TIMESTAMP WITH TIME ZONE with the date that the server has. 29 February 1500 is told in the nearest offset where it is
     * another day ({@link DateTimeDataFormatter#toOffsetDateTime(Timestamp, int)}).
     */
    @Nullable
    static ZonedDateTime readZonedTime(@NotNull JDBCResultSet resultSet, int column) throws SQLException, DBException {
        try {
            ZonedDateTime value = resultSet.getObject(column, ZonedDateTime.class);
            return value == null ? null : toServerTime(value, false);
        } catch (SQLException e) {
            Object dayBefore = getDayBeforeLeapDay(resultSet.getObject(column));
            if (dayBefore == null) {
                throw e;
            }
            return toServerTime((ZonedDateTime) invokeNativeMethod(dayBefore, TO_ZONED_DATE_TIME_METHOD_NAME, null, null), true);
        }
    }

    /**
     * @return the driver's object of the same time on 28 February if this one is on 29 February in UTC of a year that has no
     *     such day in java.time, else null
     */
    @Nullable
    private static Object getDayBeforeLeapDay(@Nullable Object object) throws DBException {
        if (object == null) {
            return null;
        }
        byte[] bytes = (byte[]) invokeNativeMethod(object, TO_BYTES_METHOD_NAME, null, null);
        if (bytes[MONTH_BYTE] != 2 || bytes[DAY_BYTE] != 29 || Year.isLeap(getYear(bytes))) {
            return null;
        }
        bytes = bytes.clone();
        bytes[DAY_BYTE] = 28;
        try {
            return object.getClass().getConstructor(byte[].class).newInstance((Object) bytes);
        } catch (ReflectiveOperationException e) {
            throw new DBException("Cannot create " + object.getClass(), e);
        }
    }

    /**
     * The year in the bytes of a stored time: the century and the year in it, both with 100 added. A year BC is negative.
     */
    private static int getYear(@NotNull byte[] bytes) {
        int year = (Byte.toUnsignedInt(bytes[0]) - 100) * 100 + Byte.toUnsignedInt(bytes[1]) - 100;
        return year < 0 ? year + 1 : year;
    }

    /**
     * Whether the zone may have moved the value to a day that only one of the calendars of Oracle and java.time has. Not before
     * the year 1: java.util.Date has other leap years there than Oracle.
     */
    private static boolean isOtherCalendar(@NotNull ZonedDateTime value) {
        return value.getYear() > 0 && value.toInstant().isBefore(SAME_CALENDAR);
    }

    /**
     * @param dayBefore the value is of the day before ({@link #getDayBeforeLeapDay})
     */
    @NotNull
    private static ZonedDateTime toServerTime(@NotNull ZonedDateTime value, boolean dayBefore) {
        if (!dayBefore && !isOtherCalendar(value)) {
            return value;
        }
        ZoneOffset offset = value.getOffset();
        OffsetDateTime time = DateTimeDataFormatter.toOffsetDateTime(toUtcTimestamp(value, dayBefore), offset.getTotalSeconds() * 1000);
        return time.getOffset().equals(offset) ? time.atZoneSameInstant(value.getZone()) : time.toZonedDateTime();
    }

    @NotNull
    private static Timestamp toUtcTimestamp(@NotNull ZonedDateTime value, boolean dayBefore) {
        Timestamp utc = DateTimeDataFormatter.toTimestamp(value.toOffsetDateTime().withOffsetSameInstant(ZoneOffset.UTC));
        if (dayBefore) {
            utc = new Timestamp(utc.getTime() + Duration.ofDays(1).toMillis());
            utc.setNanos(value.getNano());
        }
        return utc;
    }

    /**
     * Reads what the driver says about the time zone of the session. Not {@link java.util.TimeZone#getTimeZone(String)}: that
     * takes GMT for what it can't read.
     *
     * @return null if the driver does not know it or Java does not have the region
     */
    @Nullable
    private static ZoneId parseZone(@Nullable String zone) {
        if (zone == null) {
            return null;
        }
        Matcher matcher = OFFSET.matcher(zone);
        try {
            if (matcher.matches()) {
                int minutes = Math.abs(Integer.parseInt(matcher.group(1))) * 60 + Math.abs(Integer.parseInt(matcher.group(2)));
                return ZoneOffset.ofTotalSeconds((zone.indexOf('-') < 0 ? minutes : -minutes) * 60);
            }
            return ZoneId.of(zone, ZoneId.SHORT_IDS);
        } catch (DateTimeException e) {
            return null;
        }
    }

    /**
     * Whether Oracle stores a value as the date it is. Oracle has the Julian calendar before 1582 as java.util.Date has, but
     * counts the years 4 BC, 8 BC as leap years, Java 5 BC and 9 BC. It has no date before 4712 BC, and none from 5 to 14 October
     * 1582: the driver stores such a one all the same, and the server makes 15 October of it in a literal.
     */
    public static boolean isOracleDate(@NotNull Object value, int typeID) {
        if (value instanceof String text) {
            try {
                value = OracleTimestampValueHandler.parseText(text);
            } catch (DateTimeParseException e) {
                // The server reads it, and makes 15 October of a skipped day
                return !SKIPPED_DAY_TEXT.matcher(text).lookingAt();
            }
        }
        if (value instanceof TemporalAccessor temporal && isSkippedDay(temporal.query(TemporalQueries.localDate()))) {
            return false;
        }
        boolean localZone = typeID == OracleConstants.DATA_TYPE_TIMESTAMP_WITH_LOCAL_TIMEZONE;
        if (localZone || typeID == OracleConstants.DATA_TYPE_TIMESTAMP_WITH_TIMEZONE) {
            if (toLiteralValue(value) instanceof OffsetDateTime dateTime) {
                return isOracleInstant(dateTime);
            }
            if (localZone && value instanceof Timestamp timestamp
                && DateTimeDataFormatter.toOffsetDateTime(timestamp, 0).getYear() < FIRST_YEAR
            ) {
                // Stored in the zone of the database
                return false;
            }
        }
        Object local = DateTimeDataFormatter.toLocalValue(value);
        return !DateTimeDataFormatter.isBC(local) || !DateTimeDataFormatter.isLeapDay(local);
    }

    /**
     * Refuses a value with a zone that the driver would send as another day ({@link #isOracleDate}): as a key it may find the
     * row of that day.
     */
    static void checkSentValue(@NotNull Object value, @NotNull DBSTypedObject type) throws DBCException {
        if (!isOracleDate(value, type.getTypeID())) {
            throw new DBCException("Time [" + value + "] can't be sent as " + type.getTypeName() +
                ": the Oracle driver makes another day of it, so it may find another row");
        }
    }

    /**
     * The numbers of the two types with a zone are the app's own ({@link OracleConstants}): 101 is BINARY_DOUBLE for the driver, and
     * it does not know 102. The server takes the NULL of a TIMESTAMP for both.
     */
    static void bindNull(@NotNull JDBCPreparedStatement statement, int parameter, @NotNull DBSTypedObject type) throws SQLException {
        int typeID = type.getTypeID();
        boolean zoned = typeID == OracleConstants.DATA_TYPE_TIMESTAMP_WITH_TIMEZONE
            || typeID == OracleConstants.DATA_TYPE_TIMESTAMP_WITH_LOCAL_TIMEZONE;
        statement.setNull(parameter, zoned ? Types.TIMESTAMP : typeID);
    }

    private static boolean isSkippedDay(@Nullable LocalDate day) {
        return day != null && !day.isBefore(JULIAN_END) && day.isBefore(GREGORIAN_START);
    }

    /**
     * The driver makes the UTC time of a value with an offset in the calendar of java.time and sends both. The server makes the
     * wall time of it in its own calendar, which is the same one only if both have the same day next to it.
     */
    private static boolean isOracleInstant(@NotNull OffsetDateTime dateTime) {
        LocalDate day = dateTime.toLocalDate();
        LocalDate utcDay = dateTime.withOffsetSameInstant(ZoneOffset.UTC).toLocalDate();
        LocalDate first = day.isBefore(utcDay) ? day : utcDay;
        LocalDate last = day.isBefore(utcDay) ? utcDay : day;
        if (first.getYear() < FIRST_YEAR || DateTimeDataFormatter.isBC(last) && DateTimeDataFormatter.isLeapDay(last)
            || DateTimeDataFormatter.isBC(first) && DateTimeDataFormatter.isLeapDay(first)
        ) {
            return false;
        }
        if (first.equals(last) || !first.isBefore(GREGORIAN_START)) {
            return true;
        }
        // From 28 February to 1 March in a leap year of Oracle, or in the days that October 1582 did not have
        boolean leapDayBetween = first.getMonthValue() == 2 && last.getMonthValue() == 3 && first.getDayOfMonth() == 28
            && first.get(ChronoField.YEAR_OF_ERA) % 4 == 0;
        return !leapDayBetween && last.isBefore(JULIAN_END);
    }

    /**
     * The SQL literal of a value, with the sign of a year BC. Oracle has no year 0: 44 BC is -0044.
     */
    @NotNull
    static String toLiteral(@NotNull String literal, @NotNull Object value) {
        return DateTimeDataFormatter.isBC(value) ? literal.replaceFirst("'", "'-") : literal;
    }

    /**
     * The value as a literal can tell it: the offset of an Oracle literal has no seconds. The driver stores a value with such
     * an offset the same way.
     */
    @NotNull
    static Object toLiteralValue(@NotNull Object value) {
        if (value instanceof ZonedDateTime zoned) {
            value = zoned.toOffsetDateTime();
        }
        return value instanceof OffsetDateTime dateTime ? DateTimeDataFormatter.toWholeMinuteOffset(dateTime) : value;
    }

    /**
     * The driver's text of a date or timestamp, a year BC as a literal has it.
     */
    @NotNull
    static String toServerText(@NotNull String text, @NotNull JDBCResultSet resultSet, int column) throws SQLException {
        Matcher matcher = YEAR.matcher(text);
        if (!matcher.find() || !DateTimeDataFormatter.isBC(resultSet.getTimestamp(column))) {
            return text;
        }
        int year = Integer.parseInt(matcher.group(1));
        return String.format("-%04d", year > 0 ? year : 1 - year) + text.substring(matcher.end());
    }

    private static Object invokeNativeMethod(Object object, String name, Class<?>[] classes, Object[] args) throws DBException {
        try {
            return BeanUtils.invokeObjectMethod(object, name, classes, args);
        } catch (Throwable e) {
            throw new DBException("Cannot invoke method " + name + " on " + object.getClass(), e);
        }
    }
}
