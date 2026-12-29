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
package com.seizia.chromite.ext.h2.data;

import com.seizia.chromite.ext.generic.data.GenericTimestampValueHandler;
import com.seizia.chromite.ext.generic.model.GenericDataSource;
import com.seizia.chromite.ext.h2.model.H2DataSource;
import com.seizia.chromite.model.data.DBDDisplayFormat;
import com.seizia.chromite.model.data.DBDExactTime;
import com.seizia.chromite.model.data.DBDFormatSettings;
import com.seizia.chromite.model.exec.DBCException;
import com.seizia.chromite.model.exec.DBCResultSet;
import com.seizia.chromite.model.exec.DBCSession;
import com.seizia.chromite.model.exec.DBCStatement;
import com.seizia.chromite.model.exec.jdbc.JDBCPreparedStatement;
import com.seizia.chromite.model.exec.jdbc.JDBCResultSet;
import com.seizia.chromite.model.exec.jdbc.JDBCSession;
import com.seizia.chromite.model.impl.data.formatters.DateTimeDataFormatter;
import com.seizia.chromite.model.messages.ModelMessages;
import com.seizia.chromite.model.struct.DBSTypedObject;
import org.jkiss.code.NotNull;
import org.jkiss.code.Nullable;

import java.sql.SQLException;
import java.sql.Time;
import java.sql.Timestamp;
import java.sql.Types;
import java.time.DateTimeException;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.LocalTime;
import java.time.OffsetDateTime;
import java.time.OffsetTime;
import java.time.ZoneOffset;
import java.time.ZonedDateTime;
import java.time.format.DateTimeFormatter;
import java.time.format.DateTimeFormatterBuilder;
import java.time.temporal.ChronoField;
import java.util.Date;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Dates and times of H2.
 *
 * 설계: H2의 드라이버가 만드는 java.sql의 값은 순간이 같을 뿐이다. java.sql은 1582년 전을 율리우스력으로, 옛 시각을 다른 오프셋으로 세므로 저장된
 * 1500-01-01이 1499-12-23 00:32:08로 보였다. java.time으로 읽어 같은 벽시계 시각의 값으로 바꾼다. 다른 데이터베이스의 값도 그렇다. java.time의 값은
 * 시각의 아홉 자리와 {@code TIME WITH TIME ZONE}의 오프셋도 지킨다. 보내는 값은 {@code H2PreparedStatementImpl}이 바꾼다.
 *
 * 변경 이력:
 * - 2026-12-29 최초 작성 (작업 1214, docs/chromite/bc-dates.md "H2")
 * - 2026-12-29 {@link #parseLiteralText}: 배열의 글에 있는 요소를 그대로 다시 읽음 (작업 1244, docs/chromite/swing-value-editors.md "H2 배열의 글")
 */
public class H2DateTimeValueHandler extends GenericTimestampValueHandler {

    private static final int FRACTION_DIGITS = 9;
    // A year BC is the one of ISO 8601 with its sign: -0043 is 44 BC
    private static final DateTimeFormatter ISO_DATE_FORMAT = DateTimeFormatter.ofPattern("''uuuu-MM-dd''");
    private static final DateTimeFormatter ISO_TIMESTAMP_FORMAT = new DateTimeFormatterBuilder()
        .appendPattern("''uuuu-MM-dd HH:mm:ss")
        .appendFraction(ChronoField.NANO_OF_SECOND, 0, FRACTION_DIGITS, true)
        .appendLiteral('\'')
        .toFormatter();
    private static final Pattern OFFSET_TIME = Pattern.compile("\\s*(\\d\\d:\\d\\d(?::\\d\\d(?:\\.\\d{1,9})?)?)\\s*(Z|[+-]\\d\\d(?::?\\d\\d)?)\\s*");

    // Without the quotes, what getLiteral and the common code write: groups date, time, offset
    private static final Pattern LITERAL_TEXT = Pattern.compile(
        "(?:([+-]?\\d{4,9})-(\\d\\d)-(\\d\\d))?\\s*(\\d\\d:\\d\\d(?::\\d\\d(?:\\.\\d{1,9})?)?)?\\s*(Z|[+-]\\d\\d(?::?\\d\\d)?)?");

    public H2DateTimeValueHandler(@NotNull GenericDataSource dataSource, @NotNull DBDFormatSettings formatSettings) {
        super(dataSource, formatSettings);
    }

    /**
     * The same wall time as a java.time value. The value itself if it is no java.sql value, a day that only the Julian calendar
     * has (1500-02-29) or if the driver is too old for java.time.
     */
    @Nullable
    public static Object toJavaTime(@NotNull JDBCSession session, @Nullable Object value) {
        if (!isJavaTimeSupported(session)) {
            return value;
        }
        try {
            return switch (value) {
                case java.sql.Date date -> DateTimeDataFormatter.toLocalDateTime(date).toLocalDate();
                case Time time -> DBDExactTime.toLocalTime(time);
                case Timestamp timestamp -> DateTimeDataFormatter.toLocalDateTime(timestamp);
                case null, default -> value;
            };
        } catch (DateTimeException e) {
            return value;
        }
    }

    private static boolean isJavaTimeSupported(@NotNull DBCSession session) {
        return session instanceof JDBCSession jdbcSession && session.getDataSource() instanceof H2DataSource dataSource
            && dataSource.isJavaTimeSupported(jdbcSession);
    }

    @Nullable
    @Override
    public Object fetchValueObject(@NotNull DBCSession session, @NotNull DBCResultSet resultSet, @NotNull DBSTypedObject type, int index)
        throws DBCException {
        Class<?> valueType = switch (type.getTypeID()) {
            case Types.DATE -> LocalDate.class;
            case Types.TIME -> LocalTime.class;
            case Types.TIME_WITH_TIMEZONE -> OffsetTime.class;
            case Types.TIMESTAMP -> LocalDateTime.class;
            default -> null;
        };
        if (valueType != null && resultSet instanceof JDBCResultSet dbResults && !formatSettings.isUseNativeDateTimeFormat()) {
            try {
                return getValueFromObject(session, type, dbResults.getObject(index + 1, valueType), false, false);
            } catch (SQLException | RuntimeException | LinkageError e) {
                log.debug("Can't read a date/time value as a java.time object: " + e.getMessage());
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
        boolean withOffset = type.getTypeID() == Types.TIME_WITH_TIMEZONE;
        if (withOffset && object instanceof String text) {
            // The display format makes a java.sql.Time of it, which has no offset
            OffsetTime time = parseOffsetTime(text);
            if (time != null) {
                return time;
            }
        }
        Object value = super.getValueFromObject(session, type, object, copy, validateValue);
        // One form for all values of a column
        LocalTime time = switch (value) {
            case DBDExactTime exact when !withOffset -> null;
            case Time sqlTime -> DBDExactTime.toLocalTime(sqlTime);
            case LocalTime localTime -> localTime;
            case null, default -> null;
        };
        if (time == null) {
            return value;
        }
        // The server gives a time without an offset the one of the session, now
        return withOffset ? time.atOffset(OffsetDateTime.now().getOffset()) : new DBDExactTime(time);
    }

    @Nullable
    private static OffsetTime parseOffsetTime(@NotNull String text) {
        Matcher matcher = OFFSET_TIME.matcher(text);
        try {
            return matcher.matches() ? LocalTime.parse(matcher.group(1)).atOffset(ZoneOffset.of(matcher.group(2))) : null;
        } catch (DateTimeException e) {
            return null;
        }
    }

    /**
     * The value of a text as {@link #getValueDisplayString} writes it in the SQL format, without the quotes. In an array the
     * edit format is the same, and the display format doesn't read a year BC, all digits of a second and every offset.
     *
     * @return null if the text has another form
     */
    @Nullable
    static Object parseLiteralText(@NotNull DBSTypedObject type, @NotNull String text) {
        Matcher matcher = LITERAL_TEXT.matcher(text.trim());
        if (!matcher.matches()) {
            return null;
        }
        try {
            LocalDate date = matcher.group(1) == null ? null : LocalDate.of(
                Integer.parseInt(matcher.group(1)), Integer.parseInt(matcher.group(2)), Integer.parseInt(matcher.group(3)));
            LocalTime time = matcher.group(4) == null ? null : LocalTime.parse(matcher.group(4));
            ZoneOffset offset = matcher.group(5) == null ? null : ZoneOffset.of(matcher.group(5));
            return switch (type.getTypeID()) {
                case Types.DATE -> time == null && offset == null ? date : null;
                case Types.TIME -> date == null && offset == null ? time : null;
                case Types.TIMESTAMP -> date != null && time != null && offset == null ? date.atTime(time) : null;
                case Types.TIMESTAMP_WITH_TIMEZONE -> date != null && time != null && offset != null ? date.atTime(time).atOffset(offset) : null;
                default -> null;
            };
        } catch (DateTimeException e) {
            return null;
        }
    }

    @Override
    public void bindValueObject(
        @NotNull DBCSession session,
        @NotNull DBCStatement statement,
        @NotNull DBSTypedObject type,
        int index,
        @Nullable Object value
    ) throws DBCException {
        Object exact = switch (type.getTypeID()) {
            case Types.TIME_WITH_TIMEZONE -> value instanceof OffsetTime ? value : null;
            case Types.TIMESTAMP_WITH_TIMEZONE -> switch (value) {
                case OffsetDateTime dateTime -> dateTime;
                case ZonedDateTime dateTime -> dateTime.toOffsetDateTime();
                case Timestamp timestamp -> DateTimeDataFormatter.toOffsetDateTime(timestamp);
                case null, default -> null;
            };
            default -> null;
        };
        if (exact == null || !isJavaTimeSupported(session)) {
            super.bindValueObject(session, statement, type, index, value);
            return;
        }
        try {
            ((JDBCPreparedStatement) statement).setObject(index + 1, exact);
        } catch (SQLException e) {
            throw new DBCException(ModelMessages.model_jdbc_exception_could_not_bind_statement_parameter, e);
        }
    }

    @NotNull
    @Override
    public String getValueDisplayString(@NotNull DBSTypedObject column, @Nullable Object value, @NotNull DBDDisplayFormat format) {
        String literal = format == DBDDisplayFormat.NATIVE ? getLiteral(column, value) : null;
        return literal != null ? literal : super.getValueDisplayString(column, value, format);
    }

    /**
     * @return null if the default formats write the whole value
     */
    @Nullable
    private static String getLiteral(@NotNull DBSTypedObject column, @Nullable Object value) {
        if (DateTimeDataFormatter.isBC(value)) {
            try {
                LocalDateTime dateTime = switch (value) {
                    case Date date -> DateTimeDataFormatter.toLocalDateTime(date);
                    case LocalDate date -> date.atStartOfDay();
                    case LocalDateTime time -> time;
                    default -> null;
                };
                if (dateTime != null) {
                    return (column.getTypeID() == Types.DATE ? ISO_DATE_FORMAT : ISO_TIMESTAMP_FORMAT).format(dateTime);
                }
            } catch (DateTimeException e) {
                log.debug("No H2 date for " + value, e);
            }
        }
        return getExactLiteral(column, value, FRACTION_DIGITS);
    }
}
