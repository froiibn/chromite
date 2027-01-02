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
import com.seizia.chromite.Log;
import com.seizia.chromite.model.DBPNamedObject;
import com.seizia.chromite.model.DBUtils;
import com.seizia.chromite.model.DBValueFormatting;
import com.seizia.chromite.model.data.*;
import com.seizia.chromite.model.exec.DBCException;
import com.seizia.chromite.model.exec.DBCSession;
import com.seizia.chromite.model.exec.jdbc.JDBCPreparedStatement;
import com.seizia.chromite.model.exec.jdbc.JDBCResultSet;
import com.seizia.chromite.model.exec.jdbc.JDBCSession;
import com.seizia.chromite.model.impl.data.formatters.DefaultDataFormatter;
import com.seizia.chromite.model.struct.DBSTypedObject;
import org.jkiss.utils.CommonUtils;

import java.math.BigDecimal;
import java.math.BigInteger;
import java.math.RoundingMode;
import java.sql.SQLException;
import java.sql.Types;
import java.util.Date;

/**
 * JDBC number value handler
 *
 * 설계: 글자를 숫자로 바꿀 때 DECIMAL·NUMERIC은 자리를 하나도 잃지 않는 BigDecimal로, 데이터베이스도 어림값으로 저장하는
 * FLOAT·REAL·DOUBLE은 Float·Double로 바꾼다({@link #getNumberType}). 이진 실수 열에 BigDecimal을 보내면 서버가 십진수로 먼저 읽어
 * 아주 크거나 작은 수가 달라진다. 소수 자리를 알려 주지 않는 FLOAT만 BigDecimal이다: 십진수인 데이터베이스가 있을 수 있다. 표의 칸 편집, 붙여 넣기, CSV 가져오기, 데이터 전송이 모두 이 길을 지난다.
 * BIT(n)은 비트 글자("0101")로 읽으므로 그 열에 쓰는 글자도 비트로 읽는다({@link #isBitString}).
 *
 * 변경 이력:
 * - 2026-12-27 소수 자리가 있는 DECIMAL을 Double 대신 BigDecimal로 바꿈: 칸에 친 922337203685477.5807이 MySQL·MariaDB·SQL Server에
 *   어림값으로 저장되던 문제 (작업 916, docs/chromite/swing-grid-editing.md "소수 칸에 친 값")
 * - 2026-12-27 FLOAT은 4바이트 실수로 알려진 열만 Float, 나머지는 Double로 바꿈: 7자리로 잘렸다. 십진수인 Oracle FLOAT은 ext.oracle의
 *   OracleFloatValueHandler가 맡는다 (작업 917)
 * - 2026-12-27 DOUBLE은 늘 Double, REAL은 늘 Float(JDBC의 4바이트 실수)으로 바꾸고, 그 열에 보내는 BigDecimal도 그렇게 바꿈: MySQL
 *   DOUBLE에 친 1.2e300이 1e65로 저장되었다 (작업 922, 같은 문서 "실수 칸의 아주 크거나 작은 수")
 * - 2026-12-27 BIT(n)의 글자를 십진수가 아니라 비트로 읽고, 맨 위 비트가 있는 BIT(64)를 음수로 보이지 않게 함: 테이블 복사가 b'101'을
 *   101(0x65)로 저장했다 (작업 932, 같은 문서 "비트 칸에 친 값")
 * - 2026-12-27 정수 열의 형식에 들어가지 않는 수를 Java가 자르지 않게 하고 그 수 그대로 보냄({@link #bindWholeNumber}): NUMERIC
 *   5000000000이 INT에 705032704로 저장되었다. 거절은 서버가 한다 (작업 937, docs/chromite/swing-data-transfer.md "정수 열에 들어가지 않는 수")
 * - 2026-12-28 숫자로 바꿀 수 없는 것(배열, UUID, 시각, 이진 값)을 거절함. 전에는 로그만 남기고 NULL로 저장했다 (작업 949,
 *   docs/chromite/swing-data-transfer.md "값이 될 수 없는 것")
 * - 2026-12-28 감싼 NULL도 NULL로 둠: 거절했다 (작업 980, 같은 문서 "기하 값")
 * - 2027-01-02 FLOAT 열에 보내는 정수를 그 열이 담는 수로 바꿈({@link #toFloatColumn}): 늘 Float이어서 다른 DB의 BIGINT 123456789가
 *   Oracle FLOAT에 123456790, SQL Server float에 123456792로 저장되었다 (작업 1404, 같은 문서 "FLOAT 열로 옮기는 정수")
 * - 2027-01-02 DECIMAL·NUMERIC 열에 보내는 실수를 십진수로 바꿈({@link #toShortestDecimal}): PostgreSQL은 실수를 15자리, 4바이트 실수를
 *   6자리로 줄여 저장했다 (작업 1413, 같은 문서 "십진수 열로 옮기는 실수")
 */
public class JDBCNumberValueHandler extends JDBCAbstractValueHandler implements DBDValueHandlerConfigurable, DBDValueDefaultGenerator {

    private static final Log log = Log.getLog(JDBCNumberValueHandler.class);

    private static final int FLOAT_DECIMAL_DIGITS = 7;
    // A long has 19 digits at most
    private static final int MAX_LONG_DIGITS = 19;
    // More than any integer of a server. The digits of 1e999999999 would fill the memory
    private static final int MAX_INTEGER_DIGITS = 100;

    private final DBDFormatSettings formatSettings;
    private int useScientificNotation = -1;
    private DBDDataFormatter formatter;

    public JDBCNumberValueHandler(DBSTypedObject type, DBDFormatSettings formatSettings) {
        this.formatSettings = formatSettings;
    }

    @Override
    public void refreshValueHandlerConfiguration(@NotNull DBSTypedObject type) {
        this.formatter = null;
        this.useScientificNotation = -1;
    }

    /**
     * NumberFormat is not thread safe thus this method is synchronized.
     */
    @NotNull
    @Override
    public synchronized String getValueDisplayString(@NotNull DBSTypedObject column, @Nullable Object value, @NotNull DBDDisplayFormat format) {
        if (value == null) {
            return DBValueFormatting.getDefaultValueDisplayString(null, format);
        }
        if (value instanceof String) {
            // Binary string
            return (String)value;
        }
        if (value instanceof Number && (format == DBDDisplayFormat.NATIVE || format == DBDDisplayFormat.EDIT)) {
            if (useScientificNotation < 0) {
                this.useScientificNotation =
                    formatSettings.isUseScientificNumericFormat() ? 1 : 0;
            }

            return DBValueFormatting.convertNumberToNativeString((Number) value, useScientificNotation > 0);
        }
        return getFormatter(column).formatValue(value);
    }

    private DBDDataFormatter getFormatter(@NotNull DBSTypedObject column) {
        if (formatter == null) {
            try {
                formatter = formatSettings.getDataFormatterProfile().createFormatter(DBDDataFormatter.TYPE_NAME_NUMBER, column);
            } catch (Exception e) {
                log.error("Can't create formatter for number value handler", e); //$NON-NLS-1$
                formatter = DefaultDataFormatter.INSTANCE;
            }
        }
        return formatter;
    }

    @Nullable
    @Override
    protected Object fetchColumnValue(
        @NotNull DBCSession session,
        @NotNull JDBCResultSet resultSet,
        @NotNull DBSTypedObject type,
        int index)
        throws DBCException, SQLException
    {
        Object value;
        switch (type.getTypeID()) {
            case Types.INTEGER:
                try {
                    // Read value with maximum precision. Some drivers reports INTEGER but means long [JDBC:SQLite]
                    value = resultSet.getLong(index);
                } catch (SQLException | ClassCastException | NumberFormatException e) {
                    value = resultSet.getObject(index);
                }
                break;
            case Types.SMALLINT:
                try {
                    // Read int in case of unsigned shorts
                    value = resultSet.getInt(index);
                } catch (SQLException | ClassCastException | NumberFormatException e) {
                    value = resultSet.getObject(index);
                }
                break;
            case Types.TINYINT:
                try {
                    // Read short in case of unsigned byte
                    value = resultSet.getShort(index);
                } catch (SQLException | ClassCastException | NumberFormatException e) {
                    value = resultSet.getObject(index);
                }
                break;
            case Types.BIT:
                if (CommonUtils.toInt(type.getPrecision()) <= 1) {
                    try {
                        // single bit
                        value = resultSet.getByte(index);
                    } catch (NumberFormatException e) {
                        // Maybe it is boolean? (#1604)
                        try {
                            boolean bValue = resultSet.getBoolean(index);
                            value = bValue ? (byte)1 : (byte)0;
                        } catch (Throwable e1) {
                            // No, it is not - rethrow original error
                            throw e;
                        }
                    }
                } else {
                    // bit string
                    String bitString = DBValueFormatting.formatBitString(resultSet.getLong(index), CommonUtils.toInt(type.getPrecision()));
                    if (resultSet.wasNull()) {
                        return null;
                    } else {
                        return bitString;
                    }
                }
                break;
            case Types.DOUBLE:
            case Types.REAL:
            case Types.FLOAT:
                if (isReadDecimalsAsDouble()) {
                    try {
                        // Always read as double to avoid precision loose (#7214)
                        value = resultSet.getDouble(index);
                    } catch (SQLException | ClassCastException | NumberFormatException e) {
                        value = resultSet.getObject(index);
                    }
                    break;
                }
            default:
                // Here may be any numeric value. float, double, BigDecimal or BigInteger for example
                boolean gotValue = false;
                value = null;
                try {
                    Object objectValue = resultSet.getObject(index);
                    if (objectValue == null || objectValue instanceof Number) {
                        value = objectValue;
                        gotValue = true;
                    }
                } catch (SQLException e) {
                    log.debug(e);
                }
                if (value == null && !gotValue) {
                    try {
                        if (CommonUtils.toInt(type.getScale()) > 0) {
                            value = resultSet.getDouble(index);
                        } else {
                            try {
                                value = resultSet.getLong(index);
                            } catch (NumberFormatException e) {
                                // Something went wrong. E.g. #5147
                                value = resultSet.getDouble(index);
                            }
                        }
                    } catch (SQLException | NumberFormatException e) {
                        // Last chance - get it as string. Sometimes columns marked as numbers are actually not numbers
                        return resultSet.getString(index);
                    }
                }

                break;
        }
        if (resultSet.wasNull()) {
            return null;
        } else {
            return value;
        }
    }

    protected boolean isReadDecimalsAsDouble() {
        return false;
    }

    @Override
    protected void bindParameter(
        @NotNull JDBCSession session, @NotNull JDBCPreparedStatement statement, @NotNull DBSTypedObject paramType,
        int paramIndex, Object value) throws SQLException, DBCException {
        if (value instanceof String && !((String) value).isEmpty() && isBitString(paramType)) {
            long bits = DBValueFormatting.parseBitString((String) value, CommonUtils.toInt(paramType.getPrecision()));
            if (bits < 0) {
                // The highest of 64 bits is no sign: MySQL finds no row when it compares the bits with a negative number
                statement.setBigDecimal(paramIndex, new BigDecimal(Long.toUnsignedString(bits)));
            } else {
                statement.setLong(paramIndex, bits);
            }
            return;
        }
        if (value instanceof String) {
            String strValue = (String) value;
            // Some number. Actually we shouldn't be here
            Object number = DBValueFormatting.convertStringToNumber(strValue, getNumberType(paramType), getFormatter(paramType), paramType, true);
            if (number != null) {
                value = number;
            } else if (!strValue.isEmpty()) {
                // String wasn't empty, but it can't be p[arsed as number
                // Let's save as string then
                statement.setString(paramIndex, strValue);
                return;
            } else {
                statement.setNull(paramIndex, paramType.getTypeID());
                return;
            }
        }
        if (value == null) {
            statement.setNull(paramIndex, paramType.getTypeID());
        } else if (value instanceof Number) {
            Number number = (Number) value;
            switch (paramType.getTypeID()) {
                case Types.BIGINT:
                    if (number instanceof BigInteger) {
                        statement.setBigDecimal(paramIndex, new BigDecimal((BigInteger) number));
                    } else if (isCut(number, Long.MIN_VALUE, Long.MAX_VALUE)) {
                        bindWholeNumber(statement, paramIndex, number, paramType);
                    } else {
                        statement.setLong(paramIndex, number.longValue());
                    }
                    break;
                case Types.FLOAT:
                    number = toFloatColumn(number, paramType);
                    if (number instanceof BigDecimal) {
                        statement.setBigDecimal(paramIndex, (BigDecimal) number);
                    } else if (number instanceof Double) {
                        statement.setDouble(paramIndex, number.doubleValue());
                    } else {
                        statement.setFloat(paramIndex, number.floatValue());
                    }
                    break;
                case Types.DOUBLE:
                case Types.REAL:
                    number = roundToColumn(number, paramType);
                    if (number instanceof BigDecimal) {
                        statement.setBigDecimal(paramIndex, (BigDecimal) number);
                    } else if (number instanceof Float) {
                        statement.setFloat(paramIndex, number.floatValue());
                    } else {
                        statement.setDouble(paramIndex, number.doubleValue());
                    }
                    break;
                case Types.INTEGER:
                    if (number instanceof Long) {
                        statement.setLong(paramIndex, number.longValue());
                    } else if (isCut(number, Integer.MIN_VALUE, Integer.MAX_VALUE)) {
                        bindWholeNumber(statement, paramIndex, number, paramType);
                    } else {
                        statement.setInt(paramIndex, number.intValue());
                    }
                    break;
                case Types.SMALLINT:
                case Types.TINYINT:
                    if (number instanceof Integer) {
                        statement.setInt(paramIndex, number.intValue());
                    } else if (number instanceof Long) {
                        statement.setLong(paramIndex, number.longValue());
                    } else if (isCut(number, Short.MIN_VALUE, Short.MAX_VALUE)) {
                        bindWholeNumber(statement, paramIndex, number, paramType);
                    } else {
                        statement.setShort(paramIndex, number.shortValue());
                    }
                    break;
                case Types.BIT:
                    if (CommonUtils.toInt(paramType.getPrecision()) <= 1) {
                        if (isCut(number, Byte.MIN_VALUE, Byte.MAX_VALUE)) {
                            bindWholeNumber(statement, paramIndex, number, paramType);
                        } else if (number.byteValue() == 0 && number.doubleValue() != 0) {
                            // A fraction is not zero: the bit of SQL Server is 1 for it
                            statement.setDouble(paramIndex, number.doubleValue());
                        } else {
                            statement.setByte(paramIndex, number.byteValue());
                        }
                    } else if (isCut(number, Long.MIN_VALUE, Long.MAX_VALUE)) {
                        bindWholeNumber(statement, paramIndex, number, paramType);
                    } else {
                        statement.setLong(paramIndex, number.longValue());
                    }
                    break;
                case Types.NUMERIC:
                case Types.DECIMAL:
                    number = toShortestDecimal(number);
                    if (number instanceof Long) {
                        statement.setLong(paramIndex, number.longValue());
                    } else if (number instanceof Integer) {
                        statement.setInt(paramIndex, number.intValue());
                    } else if (number instanceof Short) {
                        statement.setShort(paramIndex, number.shortValue());
                    } else if (number instanceof Byte) {
                        statement.setByte(paramIndex, number.byteValue());
                    } else if (number instanceof Float) {
                        statement.setFloat(paramIndex, number.floatValue());
                    } else if (number instanceof BigDecimal) {
                        statement.setBigDecimal(paramIndex, (BigDecimal) number);
                    } else if (number instanceof BigInteger) {
                        statement.setBigDecimal(paramIndex, new BigDecimal((BigInteger) number));
                    } else {
                        statement.setDouble(paramIndex, number.doubleValue());
                    }
                    break;
                default:
                    if (CommonUtils.toInt(paramType.getScale()) > 0) {
                        statement.setDouble(paramIndex, number.doubleValue());
                    } else if (isCut(number, Long.MIN_VALUE, Long.MAX_VALUE)) {
                        bindWholeNumber(statement, paramIndex, number, paramType);
                    } else {
                        statement.setLong(paramIndex, number.longValue());
                    }
                    break;
            }
        } else {
            throw new SQLException("Numeric value type '" + value.getClass().getName() + "' is not supported");
        }
    }

    /**
     * Whether Java makes another number of it when it is converted to a whole number of the range. A fraction alone doesn't count.
     */
    private static boolean isCut(@NotNull Number number, long min, long max) {
        if (number instanceof Long || number instanceof Integer || number instanceof Short || number instanceof Byte) {
            return number.longValue() < min || number.longValue() > max;
        }
        BigDecimal decimal = toBigDecimal(number);
        if (decimal == null || getIntegerDigits(decimal) > MAX_LONG_DIGITS) {
            return true;
        }
        BigInteger whole = getIntegerDigits(decimal) <= 0 ? BigInteger.ZERO : decimal.toBigInteger();
        return whole.bitLength() >= Long.SIZE || whole.longValue() < min || whole.longValue() > max;
    }

    /**
     * Sends a number that the type of the column can't carry as it is, so that the server decides: an unsigned column can hold
     * it, another one refuses it.
     */
    private static void bindWholeNumber(
        @NotNull JDBCPreparedStatement statement,
        int paramIndex,
        @NotNull Number number,
        @NotNull DBSTypedObject type
    ) throws SQLException, DBCException {
        BigDecimal decimal = toBigDecimal(number);
        if (decimal == null || getIntegerDigits(decimal) > MAX_INTEGER_DIGITS) {
            throw DBValueFormatting.getOutOfRangeError(number, type instanceof DBPNamedObject named ? named.getName() : null, type);
        }
        if (isCut(number, Long.MIN_VALUE, Long.MAX_VALUE)) {
            statement.setBigDecimal(paramIndex, decimal.setScale(0, RoundingMode.DOWN));
        } else {
            statement.setLong(paramIndex, decimal.longValue());
        }
    }

    /**
     * @return null for NaN and Infinity
     */
    @Nullable
    private static BigDecimal toBigDecimal(@NotNull Number number) {
        if (number instanceof BigDecimal decimal) {
            return decimal;
        } else if (number instanceof BigInteger integer) {
            return new BigDecimal(integer);
        } else if (number instanceof Double || number instanceof Float) {
            return Double.isFinite(number.doubleValue()) ? new BigDecimal(number.doubleValue()) : null;
        }
        return new BigDecimal(number.toString());
    }

    /**
     * The shortest decimal number that is this binary number and no other one, as its text shows it. The servers convert a binary
     * number themselves, each in its own way: to fewer digits, or to digits that nobody wrote.
     *
     * @return the number itself if it isn't a binary one, and for NaN and Infinity
     */
    @NotNull
    protected static Number toShortestDecimal(@NotNull Number number) {
        if (!(number instanceof Double || number instanceof Float) || !Double.isFinite(number.doubleValue())) {
            return number;
        }
        // The text of 5 is 5.0, and a column without digits of its own would keep that zero
        BigDecimal decimal = new BigDecimal(number.toString());
        return decimal.scale() > 0 ? decimal.setScale(Math.max(decimal.stripTrailingZeros().scale(), 0)) : decimal;
    }

    private static long getIntegerDigits(@NotNull BigDecimal number) {
        return (long) number.precision() - number.scale();
    }

    @NotNull
    @Override
    public Class<? extends Number> getValueObjectType(@NotNull DBSTypedObject attribute)
    {
        return getNumberType(attribute);
    }

    @Nullable
    @Override
    public Object getValueFromObject(@NotNull DBCSession session, @NotNull DBSTypedObject type, @Nullable Object object, boolean copy, boolean validateValue) throws DBCException
    {
        if (DBUtils.isNullValue(object)) {
            return null;
        } else if (object instanceof Number) {
            return object;
        } else if (object instanceof String) {
            String strValue = (String) object;
            if (strValue.isEmpty()) {
                // Empty string means NULL value
                return null;
            }
            if (isBitString(type)) {
                int bitCount = CommonUtils.toInt(type.getPrecision());
                try {
                    return DBValueFormatting.formatBitString(DBValueFormatting.parseBitString(strValue, bitCount), bitCount);
                } catch (DBCException e) {
                    if (validateValue) {
                        throw e;
                    }
                    log.debug(e.getMessage());
                    return strValue;
                }
            }
            return DBValueFormatting.convertStringToNumber(strValue, getNumberType(type), getFormatter(type), type, validateValue);
        } else if (object instanceof Boolean) {
            return (Boolean) object ? 1 : 0;
        } else if (object instanceof Date) {
            return DBValueFormatting.convertDateToNumber(((Date) object), getNumberType(type), getFormatter(type), validateValue);
        } else {
            throw DBValueFormatting.getNotBoundError(object, type);
        }
    }

    public Class<? extends Number> getNumberType(DBSTypedObject type) {
        switch (type.getTypeID()) {
            case Types.BIGINT:
                return Long.class;
            case Types.DOUBLE:
                return Double.class;
            case Types.REAL:
                // Not a Double: 0.1 as one is another number than the 0.1 of a 4-byte column
                return Float.class;
            case Types.FLOAT:
                if (CommonUtils.toInt(type.getScale()) > 0) {
                    return isSinglePrecision(type) ? Float.class : Double.class;
                }
                return BigDecimal.class;
            //Workaround for MySQL Unsigned INTEGER #8786
            case Types.INTEGER:
                return Long.class;
            case Types.SMALLINT:
            //Workaround for MySQL Unsigned SMALLINT #10239
                return Integer.class;
            case Types.TINYINT:
                return Short.class;
            case Types.BIT:
                if (CommonUtils.toInt(type.getPrecision()) <= 1) {
                    return Byte.class;
                } else {
                    // bit string (hopefully long is enough)
                    return Long.class;
                }
            case Types.DECIMAL:
            case Types.NUMERIC:
                // Exact in the database: a double keeps about 16 digits only
                return BigDecimal.class;
            default:
                if (CommonUtils.toInt(type.getScale()) > 0) {
                    return Double.class;
                } else {
                    return Long.class;
                }
        }
    }

    /**
     * A column of several bits. Its values are read as text of 0 and 1, so text written to it is bits as well, never a decimal
     * number: 101 is five.
     */
    private static boolean isBitString(@NotNull DBSTypedObject type) {
        return type.getTypeID() == Types.BIT && CommonUtils.toInt(type.getPrecision()) > 1;
    }

    @NotNull
    private Number roundToColumn(@NotNull Number number, @NotNull DBSTypedObject type) throws DBCException {
        if (number instanceof BigDecimal) {
            Class<? extends Number> numberType = getNumberType(type);
            if (numberType == Float.class || numberType == Double.class) {
                return DBValueFormatting.convertNumberToBinary(number, numberType);
            }
        }
        return number;
    }

    /**
     * The name FLOAT doesn't tell what a column holds: 4 or 8 bytes, or decimal digits. A whole number is sent as the kind that a
     * text typed into the column becomes.
     */
    @NotNull
    private Number toFloatColumn(@NotNull Number number, @NotNull DBSTypedObject type) throws DBCException {
        if (number instanceof BigDecimal || number instanceof Double || number instanceof Float) {
            return roundToColumn(number, type);
        }
        Class<? extends Number> numberType = getNumberType(type);
        return numberType == BigDecimal.class ? new BigDecimal(number.toString()) :
            DBValueFormatting.convertNumberToBinary(number, numberType);
    }

    /**
     * JDBC FLOAT is a double by its definition, but PostgreSQL reports its 4-byte float4 with it (precision 6). Such a column
     * needs a Float: a Double 0.1 is another number than the stored one, and a WHERE on the column would not find it.
     */
    private static boolean isSinglePrecision(@NotNull DBSTypedObject type) {
        int precision = CommonUtils.toInt(type.getPrecision());
        return precision > 0 && precision <= FLOAT_DECIMAL_DIGITS;
    }

    @NotNull
    @Override
    public String getDefaultValueLabel() {
        return "Zero";
    }

    @NotNull
    @Override
    public Object generateDefaultValue(@NotNull DBCSession session, @NotNull DBSTypedObject type) {
        switch (type.getTypeID()) {
            case Types.BIGINT:
                return 0L;
            case Types.DOUBLE:
                return 0D;
            case Types.REAL:
                return 0F;
            case Types.FLOAT:
                if (CommonUtils.toInt(type.getScale()) > 0) {
                    return isSinglePrecision(type) ? (Number) 0F : (Number) 0D;
                }
                return new BigDecimal(0);
            case Types.INTEGER:
                return 0;
            case Types.SMALLINT:
            case Types.TINYINT:
                return (short)0;
            case Types.BIT:
                if (CommonUtils.toInt(type.getPrecision()) <= 1) {
                    return (byte)0;
                } else {
                    // bit string (hopefully long is enough)
                    return (long)0;
                }
            case Types.DECIMAL:
            case Types.NUMERIC:
                return new BigDecimal(0);
            default:
                if (CommonUtils.toInt(type.getScale()) > 0) {
                    return 0D;
                } else {
                    return 0L;
                }
        }
    }
}
