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
package com.seizia.chromite.ext.mysql.data;

import org.jkiss.code.NotNull;
import org.jkiss.code.Nullable;
import com.seizia.chromite.ext.mysql.MySQLConstants;
import com.seizia.chromite.ext.mysql.MySQLUtils;
import com.seizia.chromite.model.data.DBDDisplayFormat;
import com.seizia.chromite.model.data.DBDEndOfDayValue;
import com.seizia.chromite.model.data.DBDExactTime;
import com.seizia.chromite.model.data.DBDFormatSettings;
import com.seizia.chromite.model.exec.DBCException;
import com.seizia.chromite.model.exec.DBCResultSet;
import com.seizia.chromite.model.exec.DBCSession;
import com.seizia.chromite.model.exec.DBCStatement;
import com.seizia.chromite.model.exec.jdbc.JDBCPreparedStatement;
import com.seizia.chromite.model.exec.jdbc.JDBCResultSet;
import com.seizia.chromite.model.impl.data.formatters.DateTimeDataFormatter;
import com.seizia.chromite.model.impl.jdbc.data.handlers.JDBCDateTimeValueHandler;
import com.seizia.chromite.model.messages.ModelMessages;
import com.seizia.chromite.model.struct.DBSTypedObject;
import com.seizia.chromite.utils.ContentUtils;

import java.nio.charset.StandardCharsets;
import java.sql.SQLException;
import java.sql.Time;
import java.sql.Types;
import java.time.ZoneId;
import java.util.Calendar;
import java.util.Date;

/**
 * MySQL datetime handler
 *
 * 설계: MySQL의 날짜는 연·월·일이 0이거나({@code 0000-00-00}, {@code 2026-00-10}) 그 달에 없는 날일 수 있고({@code 2026-02-31}) Java의 날짜 형식은
 * 그런 값을 담지 못한다. 드라이버는 다른 날짜로 바꾸거나 NULL로 주거나 실패하므로, 그런 날짜({@link MySQLUtils#isNoCalendarDate})는 서버가 준 글자
 * 그대로 읽고 그 글자 그대로 바인딩한다. 원래 날짜 형식 설정을 켠 연결은 모든 날짜를 글자로 읽어 이미 그랬다.
 *
 * 변경 이력:
 * - 2026-12-27 월이나 일만 0인 날짜와 0000년의 날짜를 글자로. MariaDB 드라이버가 {@code 2026-00-10}을 2025-12-10으로 바꿨다. 모두 0인 날짜도
 *   글자로: 따로 만든 표식 값은 다른 DB에 1970-01-01로 들어갔고, DATETIME(6)에서는 NULL이 됐다. Connector/J도 형식 설정과 상관없이 같은 글자를
 *   준다(작업 906, docs/chromite/mysql-zero-dates.md).
 * - 2026-12-28 다른 DB에서 온 시각과 SQL 글에 밀리초보다 작은 자리도 씀. 시각의 SQL 글에는 소수 초가 아예 없었다(작업 1001,
 *   docs/chromite/exact-times.md).
 * - 2026-12-28 PostgreSQL의 24:00:00을 그대로 저장. 23:59:59로 저장됐다(작업 1018, docs/chromite/exact-times.md).
 * - 2026-12-28 그 달에 없는 날({@code ALLOW_INVALID_DATES}의 {@code 2026-02-31})도 글자로. 2026-03-03으로 보이고 복사됐다(작업 1113,
 *   docs/chromite/mysql-zero-dates.md).
 * - 2026-12-28 옵션에 타임스탬프의 시간대가 있으면 TIMESTAMP에 입력한 {@code 2026-06-01T10:20:30}도 그 시간대의 시각으로 읽음
 *   ({@link #getTypedZone}, 작업 977, docs/chromite/date-input.md "순간을 담는 열").
 * - 2026-12-28 파일과 글 열의 글도 그렇게 읽음({@link #getTextZone}, 같은 작업). 그 시간대로 내보낸 파일이 다른 시각으로 들어갔다.
 * - 2027-01-02 파일과 글 열의 글은 적힌 시각 그대로 넣음. 내보내기가 TIMESTAMP를 그렇게 쓴다 (작업 1373, docs/chromite/date-input.md
 *   "파일과 글 열의 글").
 */
public class MySQLDateTimeValueHandler extends JDBCDateTimeValueHandler {

    private static final String ZERO_DATE_STRING = "0000-00-00";
    // The most digits of a fraction. MySQL rounds a longer text, MariaDB cuts it
    private static final int TIME_DIGITS = 6;

    public MySQLDateTimeValueHandler(DBDFormatSettings formatSettings)
    {
        super(formatSettings);
    }

    @Override
    public Object fetchValueObject(@NotNull DBCSession session, @NotNull DBCResultSet resultSet, @NotNull DBSTypedObject type, int index) throws DBCException {
        if (resultSet instanceof JDBCResultSet dbResults) {
            boolean isMariaDB = MySQLUtils.isMariaDB(session.getDataSource().getContainer().getDriver());
            try {
                if (MySQLConstants.TYPE_YEAR.equalsIgnoreCase(type.getTypeName())) {
                    int year = dbResults.getInt(index + 1);
                    if (dbResults.wasNull()) {
                        return null;
                    }
                    return year;
                }
                /*
                  We want to handle time as a String for MariaDB due to it silently cutting the values
                  after 24H. We only want this by default for Maria because MySQL5 will
                  fail regardless of used method for value bigger than 24h. And MySQL8 will
                  try to getTime(). If it fails, we will get value via getString()
                 */
                if (isMariaDB && type.getTypeID() == Types.TIME) {
                    return dbResults.getString(index + 1);
                }
                if (isDateOrTimestamp(type) && !formatSettings.isUseNativeDateTimeFormat()) {
                    String text = dbResults.getString(index + 1);
                    if (MySQLUtils.isNoCalendarDate(text) && !(text.startsWith(ZERO_DATE_STRING) && isZeroDateLeftToDriver(session, isMariaDB))) {
                        return text;
                    }
                }
            } catch (SQLException e) {
                log.debug("Exception caught when fetching date/time value", e);
            }
            // In MySQL driver, negative dates aren't returned when using #getString.
            // Weirdly enough, the expected value is returned when using #getBytes().
            if (!isMariaDB && type.getTypeID() == Types.TIME && formatSettings.isUseNativeDateTimeFormat()) {
                byte[] bytes = null;
                try {
                    bytes = dbResults.getBytes(index + 1);
                } catch (SQLException e) {
                    // ignored
                }
                if (ContentUtils.isAsciiText(bytes)) {
                    // We want to be extra sure about bytes containing actual text and not binary data
                    return new String(bytes, StandardCharsets.ISO_8859_1);
                }
            }
        }

        return super.fetchValueObject(session, resultSet, type, index);
    }

    @Override
    public void bindValueObject(@NotNull DBCSession session, @NotNull DBCStatement statement, @NotNull DBSTypedObject type, int index, @Nullable Object value) throws DBCException {
        if (MySQLConstants.TYPE_YEAR.equalsIgnoreCase(type.getTypeName())) {
            try {
                JDBCPreparedStatement dbStat = (JDBCPreparedStatement)statement;
                if (value instanceof Number) {
                    dbStat.setInt(index + 1, ((Number) value).intValue());
                } else if (value instanceof Date) {
                    Calendar cal = Calendar.getInstance();
                    cal.setTime((Date) value);
                    dbStat.setInt(index + 1, cal.get(Calendar.YEAR));
                } else if (value instanceof String) {
                    dbStat.setString(index + 1, (String) value);
                } else {
                    dbStat.setObject(index + 1, value);
                }
            }
            catch (SQLException e) {
                throw new DBCException(ModelMessages.model_jdbc_exception_could_not_bind_statement_parameter, e);
            }
        } else if (value instanceof DBDEndOfDayValue && type.getTypeID() == Types.TIME) {
            // TIME has 24:00:00, but no zone
            super.bindValueObject(session, statement, type, index, DBDEndOfDayValue.withoutOffset().toString());
        } else {
            super.bindValueObject(session, statement, type, index, value);
        }
    }

    @Override
    public Object getValueFromObject(@NotNull DBCSession session, @NotNull DBSTypedObject type, @Nullable Object object, boolean copy, boolean validateValue) throws DBCException {
        if (object instanceof String text && isDateOrTimestamp(type) && MySQLUtils.isNoCalendarDate(text)) {
            return text;
        }
        return super.getValueFromObject(session, type, object, copy, validateValue);
    }

    /**
     * The driver and the server exchange a TIMESTAMP as a wall time of the session's zone, and it is shown as that. Only a zone of
     * the options makes another time of it.
     */
    @Nullable
    @Override
    protected ZoneId getTypedZone(@NotNull DBSTypedObject type) {
        return MySQLConstants.TYPE_TIMESTAMP.equalsIgnoreCase(type.getTypeName())
            && getFormatter(type) instanceof DateTimeDataFormatter formatter ? formatter.getZone() : null;
    }

    /**
     * An exported TIMESTAMP is the wall time of the session, so only the zone of the file makes another time of it.
     */
    @Nullable
    @Override
    public ZoneId getTextZone(@NotNull DBSTypedObject type, @Nullable ZoneId fileZone) {
        return MySQLConstants.TYPE_TIMESTAMP.equalsIgnoreCase(type.getTypeName()) ? fileZone : null;
    }

    @Override
    protected void bindTime(@NotNull DBCSession session, @NotNull JDBCPreparedStatement statement, int parameter, @NotNull Time value)
        throws SQLException {
        if (value instanceof DBDExactTime) {
            // The drivers send the milliseconds of a java.sql.Time
            statement.setString(parameter, getExactTimeText(value, TIME_DIGITS));
        } else {
            super.bindTime(session, statement, parameter, value);
        }
    }

    @NotNull
    @Override
    public String getValueDisplayString(@NotNull DBSTypedObject column, @Nullable Object value, @NotNull DBDDisplayFormat format) {
        String literal = format == DBDDisplayFormat.NATIVE ? getExactLiteral(column, value, TIME_DIGITS) : null;
        return literal != null ? literal : super.getValueDisplayString(column, value, format);
    }

    /**
     * Whether the user chose in the driver properties of the connection what Connector/J makes of 0000-00-00.
     */
    private static boolean isZeroDateLeftToDriver(@NotNull DBCSession session, boolean isMariaDB) {
        return !isMariaDB && session.getDataSource().getContainer().getActualConnectionConfiguration()
            .getProperty(MySQLConstants.PROP_ZERO_DATETIME_BEHAVIOR) != null;
    }

    private static boolean isDateOrTimestamp(@NotNull DBSTypedObject type) {
        return switch (type.getTypeID()) {
            case Types.DATE, Types.TIMESTAMP, Types.TIMESTAMP_WITH_TIMEZONE -> true;
            default -> false;
        };
    }
}
