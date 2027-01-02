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
package com.seizia.chromite.ext.oracle.data;

import org.jkiss.code.NotNull;
import org.jkiss.code.Nullable;
import com.seizia.chromite.ext.oracle.model.OracleConstants;
import com.seizia.chromite.model.DBPDataSource;
import com.seizia.chromite.model.DBUtils;
import com.seizia.chromite.model.DBValueFormatting;
import com.seizia.chromite.model.data.DBDCopiedValueHandler;
import com.seizia.chromite.model.data.DBDDataFormatter;
import com.seizia.chromite.model.data.DBDDisplayFormat;
import com.seizia.chromite.model.data.DBDFormatSettings;
import com.seizia.chromite.model.data.DBDInstantValueHandler;
import com.seizia.chromite.model.data.DBDValueHandler;
import com.seizia.chromite.model.exec.DBCException;
import com.seizia.chromite.model.exec.DBCResultSet;
import com.seizia.chromite.model.exec.DBCSession;
import com.seizia.chromite.model.exec.DBCStatement;
import com.seizia.chromite.model.exec.jdbc.JDBCPreparedStatement;
import com.seizia.chromite.model.exec.jdbc.JDBCResultSet;
import com.seizia.chromite.model.exec.jdbc.JDBCSession;
import com.seizia.chromite.model.impl.data.formatters.DateTimeDataFormatter;
import com.seizia.chromite.model.impl.data.formatters.DateTimePattern;
import com.seizia.chromite.model.impl.jdbc.data.handlers.JDBCDateTimeValueHandler;
import com.seizia.chromite.model.messages.ModelMessages;
import com.seizia.chromite.model.struct.DBSTypedObject;
import com.seizia.chromite.model.struct.DBStructUtils;
import org.jkiss.utils.CommonUtils;
import org.jkiss.utils.time.ExtendedDateFormat;

import java.sql.SQLException;
import java.sql.Timestamp;
import java.sql.Types;
import java.text.Format;
import java.text.SimpleDateFormat;
import java.time.DateTimeException;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.LocalTime;
import java.time.OffsetDateTime;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.time.ZonedDateTime;
import java.time.format.DateTimeFormatter;
import java.time.format.DateTimeParseException;
import java.time.temporal.Temporal;
import java.time.temporal.TemporalAccessor;
import java.time.temporal.TemporalQueries;
import java.util.Calendar;
import java.util.Comparator;
import java.util.Locale;
import java.util.TimeZone;
import java.util.regex.Pattern;

/**
 * Object type support
 *
 * 변경 이력:
 * - 2026-12-27 시간대가 있는 값(TIMESTAMP WITH LOCAL TIME ZONE)은 그 시간대와 함께 넣고 리터럴로 씀. 시각만 보내면 서버가 세션 시간대로 읽는다.
 *   시간대가 있는 값과 없는 값이 섞인 열은 순간으로 정렬함
 *   (작업 911, docs/chromite/model-fixes.md "Oracle TIMESTAMP WITH LOCAL TIME ZONE")
 * - 2026-12-27 기원전 날짜의 리터럴과 드라이버의 글에 시대를 씀. 같은 해의 서기 날짜로 읽혔다 (작업 912, docs/chromite/bc-dates.md)
 * - 2026-12-28 JVM 시간대에 없는 시각(서머타임이 건너뛴 02:30)을 UTC 달력으로 묶음({@link #bindMissingTime}) (작업 983,
 *   docs/chromite/missing-times.md)
 * - 2026-12-28 드라이버가 다른 날로 보내는 시간대가 있는 값은 보내지 않음 (작업 1034, docs/chromite/bc-dates.md "드라이버가 읽지 못하는 날짜")
 * - 2026-12-28 리터럴에 소수 초 아홉 자리를 씀. TIMESTAMP(9)의 값이 여섯 자리로 잘렸다 (작업 974, docs/chromite/date-input.md)
 * - 2026-12-28 없는 날짜의 글을 서버에 보내 거절하게 함. java.sql의 valueOf는 2월 30일을 3월 2일로 읽는다 (작업 941, docs/chromite/date-input.md)
 * - 2026-12-28 서머타임이 건너뛴 시각을 WITH LOCAL TIME ZONE 열에 입력하면 거절함. 한 시간 뒤가 되었다 (작업 977, docs/chromite/date-input.md
 *   "순간을 담는 열")
 * - 2026-12-29 시간대가 있는 두 형식의 NULL을 TIMESTAMP로 보냄({@link OracleTimestampConverter#bindNull}, 작업 1202, docs/chromite/model-fixes.md
 *   "Oracle이 받지 않던 NULL")
 * - 2026-12-30 글자 열에 넣을 WITH LOCAL TIME ZONE의 글에 앱의 시간대의 오프셋을 씀({@link #getInstantText}). 그 글을 다시 WITH LOCAL TIME ZONE
 *   열에 넣을 때는 앱이 읽음({@link #readInstantText}) (작업 1327, docs/chromite/exact-times.md "글자 열로 복사하는 순간")
 * - 2026-12-30 파일에 쓸 WITH LOCAL TIME ZONE의 순간({@link #getInstant}). 파일의 오프셋(+0900)도 읽음: 서버가 거절해 가져오기가 멈췄다
 *   (작업 1362, 같은 문서 "파일로 내보내는 순간")
 * - 2026-12-30 SQL로 내보내는 WITH LOCAL TIME ZONE의 지방 평균시를 오프셋과 함께 씀 (작업 1356, docs/chromite/offset-seconds.md
 *   "Oracle의 지방 평균시")
 * - 2027-01-02 WITH LOCAL TIME ZONE에 다른 DB의 순간을 오프셋과 함께 넣음({@link #getCopiedValue}). 1908년 전의 순간이 33분이나 52초 늦었다
 *   (작업 1356, 같은 절)
 */
public class OracleTimestampValueHandler extends JDBCDateTimeValueHandler implements DBDCopiedValueHandler {

    private static final ThreadLocal<SimpleDateFormat> DEFAULT_DATETIME_FORMAT = ThreadLocal.withInitial(() -> new ExtendedDateFormat("'TIMESTAMP '''yyyy-MM-dd HH:mm:ss.fffffffff''"));
    private static final ThreadLocal<SimpleDateFormat> DEFAULT_DATE_FORMAT = ThreadLocal.withInitial(() -> new SimpleDateFormat("'DATE '''yyyy-MM-dd''"));
    private static final ThreadLocal<SimpleDateFormat> DEFAULT_TIME_FORMAT = ThreadLocal.withInitial(() -> new SimpleDateFormat("'TIME '''HH:mm:ss.SSS''"));

    // Oracle expects the offset as TZH:TZM, e.g. +03:00
    private static final DateTimeFormatter DEFAULT_DATETIME_TZ_FORMAT = DateTimeFormatter.ofPattern("'TIMESTAMP '''yyyy-MM-dd HH:mm:ss.SSSSSSSSS xxx''");

    // The texts that the valueOf methods of java.sql take, which also make a day of 30 February
    private static final DateTimePattern JDBC_TIMESTAMP_PATTERN = new DateTimePattern("yyyy-MM-dd HH:mm:ss.SSS", Locale.ENGLISH);
    private static final DateTimePattern JDBC_DATE_PATTERN = new DateTimePattern("yyyy-MM-dd", Locale.ENGLISH);

    // The offset at the end of a time in a file: +0900, +09:00 or +08:27:52
    private static final Pattern FILE_OFFSET = Pattern.compile("(?<=:\\d\\d(?:\\.\\d{1,9})?) ?([+-]\\d\\d):?(\\d\\d(?::\\d\\d)?)$");

    @NotNull
    private DBPDataSource dataSource;

    OracleTimestampValueHandler(DBDFormatSettings formatSettings, @NotNull DBPDataSource dataSource) {
        super(formatSettings);
        this.dataSource = dataSource;
    }

    @Override
    public Object fetchValueObject(
        @NotNull DBCSession session,
        @NotNull DBCResultSet resultSet,
        @NotNull DBSTypedObject type,
        int index
    ) throws DBCException {
        boolean showDateAsDate = CommonUtils.getBoolean(
            session.getDataSource().getContainer().getConnectionConfiguration().getProviderProperty(OracleConstants.PROP_SHOW_DATE_AS_DATE),
            false);
        if (resultSet instanceof JDBCResultSet) {
            if (showDateAsDate && OracleConstants.TYPE_NAME_DATE.equals(type.getTypeName())
                && !formatSettings.isUseNativeDateTimeFormat()) {
                try {
                    return ((JDBCResultSet) resultSet).getDate(index + 1);
                } catch (SQLException e) {
                    log.debug("Exception caught when fetching date value", e);
                }
            }
        }

        Object value = super.fetchValueObject(session, resultSet, type, index);
        if (value instanceof String text && resultSet instanceof JDBCResultSet dbResults) {
            try {
                if (isInstant(type) && getValueFromObject(session, type, dbResults.getObject(index + 1), false, false) instanceof ZonedDateTime zoned) {
                    text = OracleTimestampConverter.toLocalZoneText(text, zoned);
                }
                return OracleTimestampConverter.toServerText(text, dbResults, index + 1);
            } catch (SQLException e) {
                log.debug("Can't read the era of a date", e);
            }
        }
        return value;
    }

    @Override
    public Object getValueFromObject(@NotNull DBCSession session, @NotNull DBSTypedObject type, @Nullable Object object, boolean copy, boolean validateValue) throws DBCException {
        if (object != null && object.getClass().getName().startsWith(OracleConstants.TIMESTAMP_CLASS_NAME)) {
            try {
                return OracleTimestampConverter.toValue(object, ((JDBCSession) session).getOriginal());
            } catch (Exception e) {
                throw new DBCException("Error extracting Oracle TIMESTAMP value", e);
            }
        }
        Object value = super.getValueFromObject(session, type, object, copy, validateValue);
        if (object instanceof String && value instanceof OffsetDateTime dateTime && type.getTypeID() == Types.TIMESTAMP) {
            // Typed in a pattern with a zone
            return DateTimeDataFormatter.toTimestamp(dateTime);
        }
        return value;
    }

    @Override
    protected boolean isInstant(@NotNull DBSTypedObject type) {
        // The values of WITH LOCAL TIME ZONE are shown in the app's zone, not in the session's
        return DBStructUtils.isTimestampWithTimeZone(type);
    }

    /**
     * A TIMESTAMP WITH LOCAL TIME ZONE keeps no zone, so that of a value is the session's. A Timestamp has the wall time of
     * java.time ({@link OracleTimestampConverter}), which has other offsets before 1900 than java.util.Date.
     */
    @Nullable
    @Override
    public String getInstantText(@NotNull DBSTypedObject type, @NotNull Object value) {
        if (!isInstant(type)) {
            return null;
        }
        try {
            OffsetDateTime instant = toInstant(value);
            return instant == null ? null
                : DateTimeDataFormatter.toInstantText(instant.atZoneSameInstant(ZoneId.systemDefault()).toOffsetDateTime());
        } catch (DateTimeException e) {
            // A leap day that only the Julian calendar has
            return super.getInstantText(type, value);
        }
    }

    @Nullable
    @Override
    public OffsetDateTime getInstant(@NotNull DBSTypedObject type, @NotNull Object value) {
        if (!isInstant(type)) {
            return null;
        }
        try {
            OffsetDateTime instant = toInstant(value);
            return instant == null ? null : toShownZone(type, instant);
        } catch (DateTimeException e) {
            // A leap day that only the Julian calendar has
            return super.getInstant(type, value);
        }
    }

    /**
     * The driver sends a Timestamp with the offset that java.util.Date has for it, which is not the server's before 1908. A day that
     * it would change is sent as before: {@link OracleTimestampConverter#checkSentValue} refuses it with an offset.
     */
    @NotNull
    @Override
    public Object getCopiedValue(
        @NotNull DBSTypedObject type,
        @NotNull DBSTypedObject sourceType,
        @Nullable DBDValueHandler sourceHandler,
        @NotNull Object value
    ) {
        OffsetDateTime instant = type.getTypeID() == OracleConstants.DATA_TYPE_TIMESTAMP_WITH_LOCAL_TIMEZONE
            && sourceHandler instanceof DBDInstantValueHandler instantHandler ? instantHandler.getInstant(sourceType, value) : null;
        if (instant == null) {
            return value;
        }
        OffsetDateTime sent = DateTimeDataFormatter.toWholeMinuteOffset(instant);
        return OracleTimestampConverter.isOracleDate(sent, type.getTypeID()) ? sent : value;
    }

    @Nullable
    private static OffsetDateTime toInstant(@NotNull Object value) {
        return switch (value) {
            case ZonedDateTime dateTime -> dateTime.toOffsetDateTime();
            case OffsetDateTime dateTime -> dateTime;
            case Timestamp timestamp ->
                DateTimeDataFormatter.toLocalDateTime(timestamp).atZone(ZoneId.systemDefault()).toOffsetDateTime();
            default -> null;
        };
    }

    @NotNull
    @Override
    public String getValueDisplayString(@NotNull DBSTypedObject column, Object value, @NotNull DBDDisplayFormat format) {
        if (format == DBDDisplayFormat.NATIVE && (value instanceof ZonedDateTime || value instanceof OffsetDateTime)) {
            value = OracleTimestampConverter.toLiteralValue(value);
            return OracleTimestampConverter.toLiteral(DEFAULT_DATETIME_TZ_FORMAT.format((TemporalAccessor) value), value);
        }
        if (value instanceof OffsetDateTime dateTime) {
            // Not in the time zone of the session (OracleTimestampConverter)
            return super.getValueDisplayString(column, value, format) + " " + dateTime.getOffset();
        }
        if (format == DBDDisplayFormat.NATIVE && value instanceof String) {
            if (!((String) value).startsWith("TIMESTAMP")) {
                return "TIMESTAMP'" + value + "'";
            } else {
                return (String) value;
            }
        }
        if (format == DBDDisplayFormat.NATIVE && value != null) {
            return OracleTimestampConverter.toLiteral(super.getValueDisplayString(column, value, format), value);
        }
        return super.getValueDisplayString(column, value, format);
    }

    @Nullable
    @Override
    public Format getNativeValueFormat(DBSTypedObject type) {
        switch (type.getTypeID()) {
            case Types.TIMESTAMP:
                return DEFAULT_DATETIME_FORMAT.get();
            case Types.TIMESTAMP_WITH_TIMEZONE:
            case OracleConstants.DATA_TYPE_TIMESTAMP_WITH_TIMEZONE:
            case OracleConstants.DATA_TYPE_TIMESTAMP_WITH_LOCAL_TIMEZONE:
                return DEFAULT_DATETIME_FORMAT.get();
            case Types.TIME:
                return DEFAULT_TIME_FORMAT.get();
            case Types.TIME_WITH_TIMEZONE:
                return DEFAULT_TIME_FORMAT.get();
            case Types.DATE:
                return DEFAULT_DATE_FORMAT.get();
        }
        // Have to revert DATE format. I can't realize what is difference between TIMESTAMP and DATE without time part.
        // Column types and lengths are the same. Data type name is the same. Oh, Oracle...
/*
        if (type.getMaxLength() == OracleConstants.DATE_TYPE_LENGTH) {
            return DEFAULT_DATE_FORMAT;
        }
*/
        return super.getNativeValueFormat(type);
    }

    @Override
    public void bindValueObject(@NotNull DBCSession session, @NotNull DBCStatement statement, @NotNull DBSTypedObject type, int index, @Nullable Object value) throws DBCException {
        try {
            JDBCPreparedStatement dbStat = (JDBCPreparedStatement) statement;
            if (value == null) {
                OracleTimestampConverter.bindNull(dbStat, index + 1, type);
            } else if (value instanceof String) {
                // It can be date/timestamp column. Check it and try to set date/timestamp value. Oracle driver doesn't want to receive a string as an argument #11685
                int typeID = type.getTypeID();
                if (typeID == Types.DATE) {
                    try {
                        super.bindValueObject(session, statement, type, index, JDBC_DATE_PATTERN.parse((String) value, LocalDate::from));
                    } catch (DateTimeParseException e) {
                        dbStat.setString(index + 1, (String) value);
                    }
                } else if (typeID == Types.TIMESTAMP) {
                    try {
                        LocalDateTime dateTime = parseText((String) value);
                        super.bindValueObject(session, statement, type, index, dateTime);
                    } catch (DateTimeParseException e) {
                        dbStat.setString(index + 1, (String) value);
                    }
                } else {
                    OffsetDateTime instant = typeID == OracleConstants.DATA_TYPE_TIMESTAMP_WITH_LOCAL_TIMEZONE
                        ? readInstantText((String) value) : null;
                    if (instant != null) {
                        bindValueObject(session, statement, type, index, instant);
                    } else {
                        dbStat.setString(index + 1, (String) value);
                    }
                }
            } else if (type.getTypeID() == OracleConstants.DATA_TYPE_TIMESTAMP_WITH_LOCAL_TIMEZONE
                && (value instanceof ZonedDateTime || value instanceof OffsetDateTime)) {
                OracleTimestampConverter.checkSentValue(value, type);
                dbStat.setObject(index + 1, value);
            } else {
                super.bindValueObject(session, statement, type, index, value);
            }
        } catch (SQLException e) {
            throw new DBCException(ModelMessages.model_jdbc_exception_could_not_bind_statement_parameter, e);
        }
    }

    /**
     * The driver sends a LocalDateTime with a fraction of zero, which the server keeps apart from the same time without one. The
     * calendar in UTC skips no hour.
     */
    @Override
    protected void bindMissingTime(@NotNull JDBCPreparedStatement statement, @NotNull DBSTypedObject type, int parameter, @NotNull Temporal value)
        throws SQLException, DBCException {
        if (!OracleTimestampConverter.isOracleDate(value, type.getTypeID())) {
            // The driver would store it, and the server counts it as no day
            throw DBValueFormatting.getNotBoundError(value, type);
        }
        LocalDateTime dateTime = value instanceof LocalDate date ? date.atStartOfDay() : (LocalDateTime) value;
        statement.setTimestamp(
            parameter,
            DateTimeDataFormatter.toTimestamp(dateTime.atOffset(ZoneOffset.UTC)),
            Calendar.getInstance(TimeZone.getTimeZone(ZoneOffset.UTC)));
    }

    /**
     * A text of {@link #getInstantText}, or of a file with a space before the offset and no colon in it. The session's format for WITH LOCAL TIME ZONE is that of TIMESTAMP, which has no offset, so
     * the server refuses the text.
     */
    @Nullable
    private static OffsetDateTime readInstantText(@NotNull String text) {
        try {
            String isoText = FILE_OFFSET.matcher(DateTimeDataFormatter.toIsoText(text)).replaceFirst("$1:$2");
            return OffsetDateTime.parse(isoText.replace(' ', 'T'));
        } catch (DateTimeParseException e) {
            return null;
        }
    }

    @NotNull
    static LocalDateTime parseText(@NotNull String text) {
        return JDBC_TIMESTAMP_PATTERN.parse(text, OracleTimestampValueHandler::toDateTime);
    }

    @NotNull
    private static LocalDateTime toDateTime(@NotNull TemporalAccessor parsed) {
        LocalTime time = parsed.query(TemporalQueries.localTime());
        return LocalDate.from(parsed).atTime(time == null ? LocalTime.MIDNIGHT : time);
    }

    /**
     * A TIMESTAMP WITH LOCAL TIME ZONE column may hold values with and without a time zone: these are compared by their instant.
     */
    @NotNull
    @Override
    public Comparator<Object> getComparator() {
        return (value1, value2) -> value1 == null || value2 == null || value1.getClass() == value2.getClass()
            ? DBUtils.compareDataValues(value1, value2)
            : DBUtils.compareDataValues(withoutZone(value1), withoutZone(value2));
    }

    @NotNull
    private static Object withoutZone(@NotNull Object value) {
        return value instanceof ZonedDateTime || value instanceof OffsetDateTime
            ? Timestamp.from(Instant.from((TemporalAccessor) value)) : value;
    }

    @NotNull
    protected String getFormatterId(DBSTypedObject column) {
        boolean showDateAsDate = CommonUtils.getBoolean(
                dataSource.getContainer().getConnectionConfiguration().getProviderProperty(OracleConstants.PROP_SHOW_DATE_AS_DATE),
                false);
        if (showDateAsDate && OracleConstants.TYPE_NAME_DATE.equals(column.getTypeName())) {
            return DBDDataFormatter.TYPE_NAME_DATE;
        }

        return super.getFormatterId(column);
    }

}
