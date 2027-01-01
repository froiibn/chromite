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
package com.seizia.chromite.ext.mssql.model.data;

import com.seizia.chromite.ext.mssql.SQLServerConstants;
import com.seizia.chromite.model.DBPDataSource;
import com.seizia.chromite.model.DBUtils;
import com.seizia.chromite.model.DBValueFormatting;
import com.seizia.chromite.model.data.DBDContent;
import com.seizia.chromite.model.data.DBDCopiedValueHandler;
import com.seizia.chromite.model.data.DBDDisplayFormat;
import com.seizia.chromite.model.data.DBDExactTime;
import com.seizia.chromite.model.data.DBDInstantValueHandler;
import com.seizia.chromite.model.data.DBDValueBinder;
import com.seizia.chromite.model.data.DBDValueHandler;
import com.seizia.chromite.model.exec.DBCException;
import com.seizia.chromite.model.exec.DBCSession;
import com.seizia.chromite.model.exec.jdbc.JDBCPreparedStatement;
import com.seizia.chromite.model.exec.jdbc.JDBCResultSet;
import com.seizia.chromite.model.exec.jdbc.JDBCSession;
import com.seizia.chromite.model.impl.data.InstantReader;
import com.seizia.chromite.model.impl.data.formatters.DateTimeDataFormatter;
import com.seizia.chromite.model.impl.jdbc.data.handlers.JDBCStringValueHandler;
import com.seizia.chromite.model.struct.DBSAttributeBase;
import com.seizia.chromite.model.struct.DBSTypedObject;
import com.seizia.chromite.utils.ContentUtils;
import org.jkiss.code.NotNull;
import org.jkiss.code.Nullable;
import org.jkiss.utils.CommonUtils;

import java.math.BigDecimal;
import java.math.BigInteger;
import java.sql.SQLException;
import java.sql.Time;
import java.sql.Timestamp;
import java.sql.Types;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.LocalTime;
import java.time.OffsetDateTime;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.time.ZonedDateTime;
import java.time.format.DateTimeFormatter;
import java.time.format.DateTimeFormatterBuilder;
import java.time.format.DateTimeParseException;
import java.time.format.ResolverStyle;
import java.time.temporal.ChronoField;
import java.time.temporal.Temporal;
import java.time.temporal.TemporalAccessor;
import java.util.Date;
import java.util.UUID;

/**
 * Handler of sql_variant, whose values have a type of their own.
 *
 * 설계: 서버는 값을 보낸 형식을 값과 함께 저장한다. 그래서 값을 글로 바꾸지 않고 드라이버가 준 Java 형식 그대로 보낸다. 드라이버는 저장된 형식의 이름을 알려
 * 주지 않으므로 Java 형식이 같은 것({@code money}와 {@code decimal}, {@code datetime}과 {@code datetime2}, {@code uniqueidentifier}와 글)은
 * 구별하지 못한다. 매개 변수와 리터럴을 {@code sql_variant}로 바꾸는 까닭은 여러 행의 VALUES에서 서버가 한 열의 값들을 한 형식으로 맞추기 때문이다.
 * 시각은 드라이버가 {@code datetime}으로 보내고, 1582년 전의 {@code datetimeoffset}은 다른 날로 보내므로 글로 묶고 문장에서 형식을 정한다.
 * Microsoft 드라이버에서만 쓴다.
 *
 * 변경 이력:
 * - 2026-12-29 값의 형식을 지킴. 쓰이지 않던 처리기라 모든 값이 nvarchar로 저장되었다 (작업 1259, docs/chromite/swing-data-transfer.md
 *   "sql_variant의 값")
 * - 2026-12-29 값이 든 칸에 친 글을 그 값의 종류로 읽음({@link #getValueOfKind}). 표에서 고친 값이 모두 nvarchar가 되었다. {@code time}의 소수 초를
 *   보임: 보이는 글을 복사하면 잘렸다 (작업 1254, 같은 문서)
 * - 2026-12-30 {@code datetimeoffset}을 드라이버의 객체가 아니라 OffsetDateTime으로 읽음: 데이터 전송에서 다른 열이 거절했다. 1582년 전의 값은 며칠
 *   옮겨져 저장되었고 Oracle의 시간대 있는 시각은 글이 되었다 (작업 1361, 같은 문서)
 * - 2027-01-02 비트 열의 값을 {@code bit}로, 시간대 없이 읽히는 순간을 {@code datetimeoffset}으로 저장함({@link #getCopiedValue}). {@code smallint}와
 *   {@code datetime2}가 되었다 (작업 1380, 같은 문서)
 */
public class SQLServerSQLVariantValueHandler extends JDBCStringValueHandler
    implements DBDValueBinder, DBDInstantValueHandler, DBDCopiedValueHandler {

    public static final SQLServerSQLVariantValueHandler INSTANCE = new SQLServerSQLVariantValueHandler();

    // Of decimal. The driver cuts off a longer fraction without an error
    private static final int MAX_DIGITS = 38;
    private static final int MAX_YEAR = 9999;
    private static final int MAX_OFFSET_HOURS = 14;

    private static final DateTimeFormatter TIME_FORMAT = new DateTimeFormatterBuilder()
        .appendPattern("HH:mm:ss")
        .appendFraction(ChronoField.NANO_OF_SECOND, 0, SQLServerConstants.TIME_DIGITS, true)
        .toFormatter()
        .withResolverStyle(ResolverStyle.STRICT);
    // The texts of the driver's values: a date, and one with a time and an offset
    private static final DateTimeFormatter DATE_FORMAT = new DateTimeFormatterBuilder()
        .appendValue(ChronoField.YEAR, 4)
        .appendPattern("-MM-dd[ ")
        .append(TIME_FORMAT)
        .appendPattern("[ xxx]]")
        .toFormatter()
        .withResolverStyle(ResolverStyle.STRICT);

    @Nullable
    @Override
    protected Object fetchColumnValue(@NotNull DBCSession session, @NotNull JDBCResultSet resultSet, @NotNull DBSTypedObject type, int index)
        throws SQLException {
        Object value = super.fetchColumnValue(session, resultSet, type, index);
        if (value instanceof Time) {
            // A java.sql.Time of the driver has no fraction
            LocalTime time = resultSet.getObject(index, LocalTime.class);
            return time == null ? value : new DBDExactTime(time);
        }
        // Other handlers and the exports don't know the driver's class
        OffsetDateTime dateTime = SQLServerDateTimeOffsetHandler.toOffsetDateTime(value);
        return dateTime != null ? dateTime : value;
    }

    /**
     * Null: the server keeps a text as the text that it is.
     */
    @Nullable
    @Override
    public ZoneId getTextZone(@NotNull DBSTypedObject type, @Nullable ZoneId fileZone) {
        return null;
    }

    @Nullable
    @Override
    public OffsetDateTime toInstant(@NotNull LocalDateTime wallTime, @NotNull ZoneId zone) {
        return InstantReader.toInstant(wallTime, zone);
    }

    /**
     * The column doesn't follow the formats of the options, so that no text of it is changed.
     */
    @Override
    public boolean isDefaultFormat(@NotNull DBSTypedObject type) {
        return false;
    }

    /**
     * As the grid shows it. SQL Server doesn't read the text of the Java value, which may have more digits than its types.
     */
    @Nullable
    @Override
    public String getInstantText(@NotNull DBSTypedObject type, @NotNull Object value) {
        return value instanceof OffsetDateTime ? getValueDisplayString(type, value, DBDDisplayFormat.EDIT) : null;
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
        if (DBUtils.isNullValue(object)) {
            return null;
        }
        if (object instanceof DBDContent content && !ContentUtils.isTextContent(content)) {
            return ContentUtils.getContentBinaryValue(session.getProgressMonitor(), content);
        }
        Object value = toTypedValue(object);
        return value != null ? value : super.getValueFromObject(session, type, object, copy, validateValue);
    }

    /**
     * A bit is read as a number, and an instant of PostgreSQL or of Oracle's WITH LOCAL TIME ZONE as a time without an offset.
     */
    @NotNull
    @Override
    public Object getCopiedValue(
        @NotNull DBSTypedObject type,
        @NotNull DBSTypedObject sourceType,
        @Nullable DBDValueHandler sourceHandler,
        @NotNull Object value
    ) {
        if (value instanceof Number number && sourceType.getTypeID() == Types.BIT && CommonUtils.toInt(sourceType.getPrecision()) <= 1
            && (number.longValue() == 0 || number.longValue() == 1)
        ) {
            return number.longValue() == 1;
        }
        OffsetDateTime instant = sourceHandler instanceof DBDInstantValueHandler instantHandler
            ? instantHandler.getInstant(sourceType, value) : null;
        return instant == null ? value : instant;
    }

    /**
     * With all digits of a time, and a value set in the grid as the driver's value that is read after it is saved.
     */
    @NotNull
    @Override
    public String getValueDisplayString(@NotNull DBSTypedObject column, @Nullable Object value, @NotNull DBDDisplayFormat format) {
        if (value instanceof LocalDateTime || value instanceof OffsetDateTime) {
            return DATE_FORMAT.format((Temporal) value);
        }
        String text = super.getValueDisplayString(column, value, format);
        return value instanceof Time time ? DBValueFormatting.addFraction(text, time) : text;
    }

    /**
     * Reads a text that was typed or pasted over a value as a value of the same kind: a number, a date, a time or a truth value.
     * The server would store the text as nvarchar, which is not equal to such a value. The column's texts do not follow the user's
     * formats, so only the form that the grid shows is read; any other text may mean something else.
     * <p>
     * The kind stays, the type follows the text: with the old type the server could refuse or round the value.
     *
     * @param value the value that the cell had
     * @return the text if it is not a value of that kind
     */
    @NotNull
    public Object getValueOfKind(@NotNull DBSTypedObject column, @NotNull Object value, @NotNull String text) {
        if (text.equals(getValueDisplayString(column, value, DBDDisplayFormat.EDIT))) {
            return value;
        }
        Object read = switch (value) {
            case Number number -> readNumber(number, text);
            case Boolean bool -> text.equals(Boolean.toString(!bool)) ? !bool : null;
            case Time time -> readTime(text);
            case Date date -> readDate(text);
            case Temporal date -> readDate(text);
            default -> SQLServerDateTimeOffsetHandler.toOffsetDateTime(value) == null ? null : readDate(text);
        };
        return CommonUtils.notNull(read, text);
    }

    /**
     * An integer in a cell of an integer is of the cell's type or the next one that holds it, any other number a decimal with the
     * digits of the text. Only a cell of a floating point number gets one, if it holds the number of the text.
     */
    @Nullable
    private static Number readNumber(@NotNull Number value, @NotNull String text) {
        if (text.length() > MAX_DIGITS + 3) {
            // More than the digits, a sign, a zero and a point: too many digits
            return null;
        }
        try {
            BigDecimal number = new BigDecimal(text);
            // 007, +5, 1e3 are other texts
            BigDecimal decimal = number.scale() >= 0 && number.scale() <= MAX_DIGITS && number.precision() <= MAX_DIGITS
                && (text.equals(number.toString()) || text.equals(number.toPlainString())) ? number : null;
            if (value instanceof Float && isTextOf(Float.valueOf(text), text, decimal)) {
                return Float.valueOf(text);
            }
            if ((value instanceof Float || value instanceof Double) && isTextOf(Double.valueOf(text), text, decimal)) {
                return Double.valueOf(text);
            }
            if (decimal == null || decimal.scale() > 0 || decimal.toBigInteger().bitLength() >= Long.SIZE) {
                return decimal;
            }
            long integer = decimal.longValue();
            return switch (value) {
                case Short number16 when integer == (short) integer -> (short) integer;
                case Short number16 when integer == (int) integer -> (int) integer;
                case Integer number32 when integer == (int) integer -> (int) integer;
                case Short number16 -> integer;
                case Integer number32 -> integer;
                case Long number64 -> integer;
                default -> decimal;
            };
        } catch (NumberFormatException e) {
            return null;
        }
    }

    /**
     * Whether a floating point number is the one of the text, not the nearest to it.
     */
    private static boolean isTextOf(@NotNull Number number, @NotNull String text, @Nullable BigDecimal decimal) {
        return text.equals(number.toString()) || decimal != null && new BigDecimal(number.toString()).compareTo(decimal) == 0;
    }

    @Nullable
    private static Time readTime(@NotNull String text) {
        try {
            return new DBDExactTime(LocalTime.parse(text, TIME_FORMAT));
        } catch (DateTimeParseException e) {
            return null;
        }
    }

    /**
     * A date, one with a time or one with an offset too, as the text has them.
     */
    @Nullable
    private static Temporal readDate(@NotNull String text) {
        try {
            TemporalAccessor date = DATE_FORMAT.parseBest(text, OffsetDateTime::from, LocalDateTime::from, LocalDate::from);
            // The server keeps the instant, whose year has to be one of its years too
            int year = date instanceof OffsetDateTime dateTime ? dateTime.withOffsetSameInstant(ZoneOffset.UTC).getYear() : date.get(ChronoField.YEAR);
            boolean known = year > 0 && year <= MAX_YEAR && date.get(ChronoField.YEAR) > 0
                && !(date instanceof OffsetDateTime dateTime && Math.abs(dateTime.getOffset().getTotalSeconds()) > MAX_OFFSET_HOURS * 3600);
            return known ? (Temporal) date : null;
        } catch (DateTimeParseException e) {
            return null;
        }
    }

    /**
     * The value as the driver sends it with its type.
     *
     * @return null if it is sent as text
     */
    @Nullable
    private static Object toTypedValue(@NotNull Object value) {
        return switch (value) {
            // The driver sends a Byte as tinyint, which has no negative numbers, and cuts a BigInteger to a bigint
            case Byte number -> number.shortValue();
            case BigInteger number -> toDecimal(new BigDecimal(number));
            case BigDecimal number -> toDecimal(number);
            case Double number -> Double.isFinite(number) ? number : null;
            case Float number -> Float.isFinite(number) ? number : null;
            case Short number -> number;
            case Integer number -> number;
            case Long number -> number;
            case Boolean bool -> bool;
            case byte[] bytes -> bytes;
            case Date date -> date;
            case LocalTime time -> new DBDExactTime(time);
            case LocalDate date -> date;
            case LocalDateTime dateTime -> dateTime;
            case OffsetDateTime dateTime -> dateTime;
            case ZonedDateTime dateTime -> dateTime.toOffsetDateTime();
            case UUID uuid -> uuid;
            default -> SQLServerDateTimeOffsetHandler.toOffsetDateTime(value);
        };
    }

    @Nullable
    private static BigDecimal toDecimal(@NotNull BigDecimal value) {
        BigDecimal decimal = value.scale() < 0 ? value.setScale(0) : value;
        return decimal.precision() <= MAX_DIGITS && decimal.scale() <= MAX_DIGITS ? decimal : null;
    }

    @Override
    public void bindParameter(
        @NotNull JDBCSession session,
        @NotNull JDBCPreparedStatement statement,
        @NotNull DBSTypedObject paramType,
        int paramIndex,
        @Nullable Object value
    ) throws SQLException {
        if (value == null) {
            // As the texts are: each change of the type inside a batch is a request of its own
            statement.setNull(paramIndex, Types.NVARCHAR);
            return;
        }
        Object typed = toTypedValue(value);
        if (typed == null) {
            super.bindParameter(session, statement, paramType, paramIndex, value);
        } else if (typed instanceof Time time) {
            statement.setString(paramIndex, SQLServerTimeValueHandler.toServerText(time));
        } else if (typed instanceof LocalDate || typed instanceof LocalDateTime) {
            SQLServerDateTimeValueHandler.bindWallTime(statement, paramIndex, (Temporal) typed);
        } else if (typed instanceof OffsetDateTime dateTime) {
            String text = toServerText(dateTime);
            if (SQLServerDateTimeOffsetHandler.isOtherDay(text)) {
                statement.setString(paramIndex, text);
            } else {
                // A condition has no cast, and there a text is not equal to the value
                statement.setObject(paramIndex, DateTimeDataFormatter.toWholeMinuteOffset(dateTime));
            }
        } else {
            statement.setObject(paramIndex, typed);
        }
    }

    @NotNull
    @Override
    public String makeQueryBind(@NotNull DBSAttributeBase attribute, @Nullable Object value) {
        return castToVariant(switch (value) {
            // The driver sends it as float
            case Float number -> cast("?", "real");
            // The values that may be bound as text
            case Time time -> cast("?", SQLServerConstants.TYPE_TIME);
            case LocalDate date -> cast("?", SQLServerConstants.TYPE_DATE);
            case LocalDateTime dateTime -> cast("?", SQLServerConstants.TYPE_DATETIME2);
            case OffsetDateTime dateTime -> cast("?", SQLServerConstants.TYPE_DATETIMEOFFSET);
            case null, default -> "?";
        });
    }

    @NotNull
    @Override
    public String makeNullBind(@NotNull DBSAttributeBase attribute) {
        return makeQueryBind(attribute, null);
    }

    @Nullable
    @Override
    public String getValueLiteral(@NotNull DBPDataSource dataSource, @NotNull DBSTypedObject type, @Nullable Object value) {
        if (value instanceof String text) {
            return castToVariant(dataSource.getSQLDialect().getQuotedString(text));
        }
        String literal = switch (value == null ? null : toTypedValue(value)) {
            case Short number -> cast(number.toString(), "smallint");
            case Integer number -> cast(number.toString(), "int");
            case Long number -> cast(number.toString(), "bigint");
            case BigDecimal number -> cast(number.toPlainString(), "decimal(" + MAX_DIGITS + ", " + number.scale() + ")");
            case Double number -> cast(toFloatLiteral(number.toString()), "float");
            case Float number -> cast(toFloatLiteral(number.toString()), "real");
            case Boolean bool -> cast(bool ? "1" : "0", "bit");
            case Time time -> cast("'" + SQLServerTimeValueHandler.toServerText(time) + "'", SQLServerConstants.TYPE_TIME);
            case java.sql.Date date -> cast("'" + date.toLocalDate() + "'", SQLServerConstants.TYPE_DATE);
            case LocalDate date -> cast("'" + date + "'", SQLServerConstants.TYPE_DATE);
            case Timestamp timestamp -> castDateTime(timestamp.toLocalDateTime());
            case Date date -> castDateTime(new Timestamp(date.getTime()).toLocalDateTime());
            case LocalDateTime dateTime -> castDateTime(dateTime);
            case OffsetDateTime dateTime -> cast("'" + toServerText(dateTime) + "'", SQLServerConstants.TYPE_DATETIMEOFFSET);
            case UUID uuid -> cast("'" + uuid + "'", "uniqueidentifier");
            // Bytes are the literal of the dialect
            case null, default -> null;
        };
        return literal == null ? null : castToVariant(literal);
    }

    /**
     * With the digits and the whole minutes of the offset that datetimeoffset has.
     */
    @NotNull
    private static String toServerText(@NotNull OffsetDateTime dateTime) {
        OffsetDateTime value = DateTimeDataFormatter.toWholeMinuteOffset(dateTime);
        return SQLServerDateTimeValueHandler.TEXT_FORMAT.format(value) + value.getOffset();
    }

    /**
     * Without an exponent the server reads a decimal, whose conversion may change the last digit.
     */
    @NotNull
    private static String toFloatLiteral(@NotNull String text) {
        return text.indexOf('E') < 0 ? text + "E0" : text;
    }

    @NotNull
    private static String castDateTime(@NotNull LocalDateTime dateTime) {
        return cast("'" + SQLServerDateTimeValueHandler.TEXT_FORMAT.format(dateTime) + "'", SQLServerConstants.TYPE_DATETIME2);
    }

    @NotNull
    private static String castToVariant(@NotNull String expression) {
        return cast(expression, SQLServerConstants.TYPE_SQL_VARIANT);
    }

    @NotNull
    private static String cast(@NotNull String expression, @NotNull String typeName) {
        return "CAST(" + expression + " AS " + typeName + ")";
    }
}
