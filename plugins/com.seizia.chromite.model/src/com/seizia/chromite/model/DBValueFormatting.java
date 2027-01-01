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
package com.seizia.chromite.model;

import org.jkiss.code.NotNull;
import org.jkiss.code.NotNullWhen;
import org.jkiss.code.Nullable;
import com.seizia.chromite.Log;
import com.seizia.chromite.ModelPreferences;
import com.seizia.chromite.model.data.DBDBinaryFormatter;
import com.seizia.chromite.model.data.DBDCollection;
import com.seizia.chromite.model.data.DBDComposite;
import com.seizia.chromite.model.data.DBDContent;
import com.seizia.chromite.model.data.DBDDataFormatter;
import com.seizia.chromite.model.data.DBDDisplayFormat;
import com.seizia.chromite.model.data.DBDExactTime;
import com.seizia.chromite.model.data.DBDInstantValueHandler;
import com.seizia.chromite.model.data.DBDValueRenderer;
import com.seizia.chromite.model.exec.DBCException;
import com.seizia.chromite.model.impl.data.formatters.DateTimeDataFormatter;
import com.seizia.chromite.model.preferences.DBPPreferenceStore;
import com.seizia.chromite.model.struct.*;
import com.seizia.chromite.model.struct.rdb.*;
import com.seizia.chromite.utils.ContentUtils;
import com.seizia.chromite.utils.GeneralUtils;
import org.jkiss.utils.CommonUtils;

import java.lang.reflect.Array;
import java.math.BigDecimal;
import java.math.BigInteger;
import java.sql.Time;
import java.sql.Timestamp;
import java.text.DecimalFormat;
import java.text.DecimalFormatSymbols;
import java.text.ParseException;
import java.time.LocalTime;
import java.time.OffsetDateTime;
import java.time.format.DateTimeFormatter;
import java.time.format.DateTimeFormatterBuilder;
import java.time.temporal.ChronoField;
import java.time.temporal.TemporalAccessor;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Date;
import java.util.List;
import java.util.Locale;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * DB value formatting utilities
 *
 * 변경 이력:
 * - 2026-11-07 UI 형식에서 제약 조건 유형을 지역화된 이름으로 보여 줌(docs/chromite/swing-l10n.md "남은 한국어 문구 정리")
 * - 2026-11-07 Float·Double의 원래 형식(NATIVE·EDIT)이 값을 반올림하게 되면 지수 표기를 둠: -2.5E-300이 -0으로 보이고
 *   그 글자가 편집 값·생성한 SQL에 쓰이던 문제 (docs/chromite/swing-result-viewer.md)
 * - 2026-12-17 Float·Double의 원래 형식은 정수 자리가 38자리를 넘으면 지수 표기를 둠: 1.5E300이 301자리 글자가 되어
 *   MySQL이 1E65로 넣던 문제 (결함 431, docs/chromite/swing-result-generate-sql.md "결과 칸의 SQL 값")
 * - 2026-12-27 BigDecimal로 바꾸는 글자의 앞뒤 공백을 Float·Double처럼 받음 (작업 916, docs/chromite/swing-grid-editing.md "소수 칸에 친 값")
 * - 2026-12-27 Float·Double의 범위를 벗어난 수를 거절함: Java는 1e40의 Float을 Infinity로, 1e-50을 0으로 만들고 그 값이 저장되었다
 *   (작업 922, 같은 문서 "실수 칸의 아주 크거나 작은 수")
 * - 2026-12-27 비트 글자를 읽고 쓰는 {@link #parseBitString}·{@link #formatBitString}을 둠 (작업 932, 같은 문서 "비트 칸에 친 값")
 * - 2026-12-27 열에 들어가지 않는 값을 거절하는 글을 한 곳에 둠({@link #getOutOfRangeError}) (작업 937, docs/chromite/swing-data-transfer.md "정수 열에 들어가지 않는 수")
 * - 2026-12-28 참거짓을 나타내는 글자를 읽는 {@link #parseBoolean}과 다른 글자를 거절하는 글({@link #getNotBooleanError})을 둠 (작업 946,
 *   docs/chromite/swing-data-transfer.md "참거짓 열에 넣는 글자")
 * - 2026-12-28 처리기가 바인딩하지 못하는 값을 거절하는 글({@link #getNotBoundError})을 둠 (작업 947, 같은 문서
 *   "읽지 못한 값이 앞 행의 값이 되던 것")
 * - 2026-12-28 그 글이 배열과 이진 값도 값으로 보임 (작업 949, 같은 문서 "값이 될 수 없는 것")
 * - 2026-12-28 숫자가 아닌 글자도 그 글로 거절함: 열을 말하지 않았다 (작업 952, 같은 문서 "숫자 뒤에 남는 글자")
 * - 2026-12-28 데이터베이스의 달력에 없는 날짜를 거절하는 글({@link #getOtherCalendarError})을 둠 (작업 968,
 *   docs/chromite/bc-dates.md "다른 달력의 날짜")
 * - 2026-12-29 소수 열도 Infinity를 실수 열처럼 읽음: H2의 DECFLOAT과 PostgreSQL의 numeric이 담는 값인데 거절했다 (작업 914,
 *   docs/chromite/swing-data-transfer.md "소수 열의 Infinity")
 * - 2026-12-29 처리기가 따로 없는 이진 값(SQL Server {@code sql_variant}, H2 {@code JSON})은 화면에 보이는 글만 2,000바이트에서 자름:
 *   SQL에는 전부 쓰고, 파일에는 {@link #getWholeDisplayString}(배열과 구조체 안의 값도). 잘린 글이 값으로 쓰였다 (작업 1209,
 *   docs/chromite/swing-data-transfer.md "잘린 글")
 * - 2026-12-29 파일에 쓸 시각의 글에 기본 형식이 줄인 소수 초를 채움({@link #getExactDisplayString}). CSV와 XML 파일에는 밀리초나 초까지만
 *   있었다 (작업 1184, docs/chromite/exact-times.md "CSV와 XML")
 * - 2026-12-30 그 글이 순간인데 기본 형식에 오프셋이 없으면 오프셋도 씀 (작업 1362, docs/chromite/exact-times.md "파일로 내보내는 순간")
 * - 2027-01-02 그 글의 시간대 없는 시각을 옵션의 시간대로 옮기지 않음 (작업 1373, docs/chromite/exact-times.md "표 메뉴의 파일")
 */
public final class DBValueFormatting {

    public static final DecimalFormat NATIVE_FLOAT_FORMATTER = new DecimalFormat("#.########", DecimalFormatSymbols.getInstance(Locale.ENGLISH));
    public static final DecimalFormat NATIVE_DOUBLE_FORMATTER = new DecimalFormat("#.################", DecimalFormatSymbols.getInstance(Locale.ENGLISH));
    // The widest exact numeric of most databases (SQL Server DECIMAL, Oracle NUMBER): beyond it a plain literal's digits
    // are only zeros padding the double, and a database may cut or reject it
    private static final int MAX_NATIVE_INTEGER_DIGITS = 38;
    private static final int MAX_ERROR_VALUE_LENGTH = 100;
    /**
     * The bytes of a binary value in its text ({@link #isDisplayedInPart}).
     */
    public static final int MAX_DISPLAYED_BYTES = 2000;

    // 101, b'101' or 0b101
    private static final Pattern BIT_STRING = Pattern.compile("(?:0b)?([01]+)|b'([01]+)'", Pattern.CASE_INSENSITIVE);

    // Nothing when there is no fraction
    private static final DateTimeFormatter FRACTION = new DateTimeFormatterBuilder()
        .appendFraction(ChronoField.NANO_OF_SECOND, 0, 9, true)
        .toFormatter();
    // The end of a time in the default format without an offset
    private static final Pattern NO_OFFSET = Pattern.compile(":\\d\\d\\.\\d+( BC)?$");
    // The fraction in the text of a time, or the place for it
    private static final Pattern TEXT_FRACTION = Pattern.compile("(?<=\\d:\\d\\d:\\d\\d)(\\.\\d+)?(?!\\d)");

    private static final Log log = Log.getLog(DBValueFormatting.class);

    static {
        //NATIVE_FLOAT_FORMATTER.setMaximumFractionDigits(NumberDataFormatter.MAX_FLOAT_FRACTION_DIGITS);
        NATIVE_FLOAT_FORMATTER.setDecimalSeparatorAlwaysShown(false);
        //NATIVE_FLOAT_FORMATTER.setRoundingMode(RoundingMode.UNNECESSARY);

        //NATIVE_DOUBLE_FORMATTER.setMaximumFractionDigits(340);
        NATIVE_DOUBLE_FORMATTER.setDecimalSeparatorAlwaysShown(false);
        //NATIVE_DOUBLE_FORMATTER.setRoundingMode(RoundingMode.UNNECESSARY);
    }

    @NotNull
    public static DBPImage getTypeImage(@NotNull DBSTypedObject typedObject)
    {
        if (typedObject instanceof DBSTypedObjectEx) {
            DBSDataType dataType = ((DBSTypedObjectEx) typedObject).getDataType();
            if (dataType instanceof DBPImageProvider) {
                DBPImage image = ((DBPImageProvider) dataType).getObjectImage();
                if (image != null) {
                    return image;
                }
            }
        }
        return getDefaultTypeImage(typedObject);
    }

    @NotNull
    public static DBPImage getDefaultTypeImage(DBSTypedObject typedObject) {
        String typeName = typedObject.getTypeName();
        return switch (typedObject.getDataKind()) {
            case BOOLEAN -> DBIcon.TYPE_BOOLEAN;
            case STRING -> DBIcon.TYPE_STRING;
            case NUMERIC -> DBIcon.TYPE_NUMBER;
            case DATETIME -> DBIcon.TYPE_DATETIME;
            case BINARY -> DBIcon.TYPE_BINARY;
            case CONTENT -> {
                if (typeNameContains(typeName, DBConstants.TYPE_NAME_XML, DBConstants.TYPE_NAME_XML2)) {
                    yield DBIcon.TYPE_XML;
                } else if (typeNameContains(typeName, DBConstants.TYPE_NAME_CHAR, DBConstants.TYPE_NAME_CHAR2)) {
                    yield DBIcon.TYPE_TEXT;
                }
                yield DBIcon.TYPE_LOB;
            }
            case ARRAY -> DBIcon.TYPE_ARRAY;
            case STRUCT -> DBIcon.TYPE_STRUCT;
            case DOCUMENT -> DBIcon.TYPE_DOCUMENT;
            case REFERENCE -> DBIcon.TYPE_REFERENCE;
            case ROWID -> DBIcon.TYPE_ROWID;
            case OBJECT -> {
                if (typeNameContains(typeName, DBConstants.TYPE_NAME_UUID, DBConstants.TYPE_NAME_UUID2)) {
                    yield DBIcon.TYPE_UUID;
                } else if (typeNameContains(typeName, DBConstants.TYPE_NAME_JSON, DBConstants.TYPE_NAME_JSON2)) {
                    yield DBIcon.TYPE_JSON;
                }
                yield DBIcon.TYPE_OBJECT;
            }
            case ANY -> DBIcon.TYPE_ANY;
            default -> DBIcon.TYPE_UNKNOWN;
        };
    }

    private static boolean typeNameContains(String typeName, String patternLC, String patternUC) {
        return typeName != null &&
                (typeName.contains(patternLC) || typeName.contains(patternUC));
    }

    @NotNull
    public static DBPImage getObjectImage(@Nullable DBPObject object) {
        return getObjectImage(object, true);
    }

    @NotNullWhen("useDefault")
    public static DBPImage getObjectImage(@Nullable DBPObject object, boolean useDefault) {
        return getObjectImage(object, useDefault, true);
    }

    @NotNullWhen("useDefault")
    public static DBPImage getObjectImage(@Nullable DBPObject object, boolean useDefault, boolean includeModifiers) {
        DBPImage image = null;
        if (object instanceof DBPImageProvider provider) {
            image = provider.getObjectImage(includeModifiers);
        }
        if (image == null) {
            if (object instanceof DBSTypedObject typedObject) {
                image = getTypeImage(typedObject);
            }
            if (image == null && useDefault) {
                image = switch (object) {
                    case DBSEntity entity -> DBUtils.isView(entity) ? DBIcon.TREE_VIEW : DBIcon.TREE_TABLE;
                    case DBSEntityAssociation ignored -> DBIcon.TREE_ASSOCIATION;
                    case DBSProcedure ignored -> DBIcon.TREE_PROCEDURE;
                    case DBSPackage ignored -> DBIcon.TREE_PACKAGE;
                    case DBSTrigger ignored -> DBIcon.TREE_TRIGGER;
                    case DBSSchema s -> s instanceof DBPSystemObject so && so.isSystem() ? DBIcon.TREE_SCHEMA_SYSTEM : DBIcon.TREE_SCHEMA;
                    case DBSCatalog ignored -> DBIcon.TREE_DATABASE;
                    case null, default -> DBIcon.TYPE_OBJECT;
                };
            }
        }
        return image;
    }

    @NotNull
    public static DBDBinaryFormatter getBinaryPresentation(@NotNull DBPDataSource dataSource)
    {
        String id = dataSource.getContainer().getPreferenceStore().getString(ModelPreferences.RESULT_SET_BINARY_PRESENTATION);
        if (id != null) {
            DBDBinaryFormatter formatter = getBinaryPresentation(id);
            if (formatter != null) {
                return formatter;
            }
        }
        return DBConstants.BINARY_FORMATS[0];
    }

    @Nullable
    public static DBDBinaryFormatter getBinaryPresentation(String id)
    {
        for (DBDBinaryFormatter formatter : DBConstants.BINARY_FORMATS) {
            if (formatter.getId().equals(id)) {
                return formatter;
            }
        }
        return null;
    }

    public static String getDefaultBinaryFileEncoding(@NotNull DBPDataSource dataSource)
    {
        DBPPreferenceStore preferenceStore = dataSource.getContainer().getPreferenceStore();
        String fileEncoding = preferenceStore.getString(ModelPreferences.CONTENT_HEX_ENCODING);
        if (CommonUtils.isEmpty(fileEncoding)) {
            fileEncoding = GeneralUtils.getDefaultFileEncoding();
        }
        return fileEncoding;
    }

    @Nullable
    public static Object convertStringToNumber(
        @Nullable String text,
        @NotNull Class<?> hintType,
        @NotNull DBDDataFormatter formatter,
        @NotNull DBSTypedObject type,
        boolean validateValue
    ) throws DBCException {
        if (text == null || text.isEmpty()) {
            return null;
        }
        Object number = parseNumber(text, hintType, formatter, type, validateValue);
        if (isOutOfRange(text, number)) {
            if (validateValue) {
                throw new DBCException("Number [" + text + "] is out of the range of a " + number.getClass().getSimpleName().toLowerCase(Locale.ENGLISH));
            }
            log.debug("Number [" + text + "] is out of the range of " + number.getClass().getSimpleName());
            return text;
        }
        return number;
    }

    /**
     * Rounds a number to the binary number of a column. A number the column can't hold is refused, Java would make it
     * Infinity or 0.
     *
     * @param type Float or Double
     */
    @NotNull
    public static Number convertNumberToBinary(@NotNull Number number, @NotNull Class<? extends Number> type) throws DBCException {
        Number result = type == Float.class ? (Number) number.floatValue() : (Number) number.doubleValue();
        // Infinity, NaN and zero themselves have no digit but 0 in their text
        if (isOutOfRange(number.toString(), result)) {
            throw new DBCException("Number [" + number + "] is out of the range of a " + type.getSimpleName().toLowerCase(Locale.ENGLISH));
        }
        return result;
    }

    /**
     * Reads the text of a value of several bits. Such a value is shown as its bits, so a text without them is refused and not
     * taken for a decimal number: 10 would be two and 5 five.
     *
     * @param bitCount length of the column. Zeros on the left don't count, anything longer is refused
     * @return the bits, the first of 64 is the sign of the long
     */
    public static long parseBitString(@NotNull String text, int bitCount) throws DBCException {
        Matcher matcher = BIT_STRING.matcher(text.trim());
        if (matcher.matches()) {
            String bits = CommonUtils.notNull(matcher.group(1), matcher.group(2)).replaceFirst("^0+(?=.)", "");
            if (bits.length() <= Math.min(bitCount, Long.SIZE)) {
                return Long.parseUnsignedLong(bits, 2);
            }
        }
        throw new DBCException("Can't convert value '" + text + "' into bit string: up to " + bitCount +
            " digits 0 and 1 are expected, as in 101 or b'101'");
    }

    /**
     * @param bitCount length of the column, a shorter value gets zeros on the left
     */
    @NotNull
    public static String formatBitString(long bits, int bitCount) {
        String text = Long.toBinaryString(bits);
        return "0".repeat(Math.max(0, bitCount - text.length())) + text;
    }

    /**
     * The refusal of a value that its column can't hold.
     *
     * @param columnName null when the value is no column's, as the parameter of a query
     */
    @NotNull
    public static DBCException getOutOfRangeError(@NotNull Object value, @Nullable String columnName, @NotNull DBSTypedObject type) {
        return new DBCException("Value [" + cutErrorValue(value) + "] is out of the range of " + describeColumn(columnName, type));
    }

    /**
     * Reads the text of a truth value as PostgreSQL does: true, false, yes, no, on, off, 1, 0 and their unique beginnings, in
     * any case and with blanks around. Oracle takes the same words and of the beginnings one letter only.
     *
     * @return null for any other text, also for an empty one and for 2: the servers refuse it as a text, though the number 2 is true
     */
    @Nullable
    public static Boolean parseBoolean(@NotNull String text) {
        String word = text.trim().toLowerCase(Locale.ENGLISH);
        if (word.isEmpty()) {
            return null;
        } else if ("true".startsWith(word) || "yes".startsWith(word) || word.equals("on") || word.equals("1")) {
            return true;
        } else if ("false".startsWith(word) || "no".startsWith(word) || word.equals("off") || word.equals("of") || word.equals("0")) {
            return false;
        }
        return null;
    }

    /**
     * The refusal of a value that is neither true nor false.
     *
     * @param columnName null when the value is no column's, as the item of an array
     */
    @NotNull
    public static DBCException getNotBooleanError(@NotNull Object value, @Nullable String columnName, @NotNull DBSTypedObject type) {
        return new DBCException("Value [" + cutErrorValue(value) + "] is neither true nor false for " + describeColumn(columnName, type));
    }

    /**
     * The refusal of a value that the handler of a column can't read or bind, as an array for a number. A handler that only
     * leaves the parameter out makes a batch store the value of the row before.
     *
     * @param type the column, or the type alone when the value is no column's
     */
    @NotNull
    public static DBCException getNotBoundError(@NotNull Object value, @NotNull DBSTypedObject type) {
        String columnName = type instanceof DBSAttributeBase attribute ? attribute.getName() : null;
        // Binary data can be shown as its text, and then [5] looks as if it fitted
        boolean binary = value instanceof byte[] || value instanceof DBDContent content && !ContentUtils.isTextContent(content);
        return new DBCException((binary ? "Binary value [" : "Value [") + cutErrorValue(getDefaultValueDisplayString(value, DBDDisplayFormat.UI)) +
            "] can't be read as a value of " + describeColumn(columnName, type));
    }

    /**
     * The refusal of a date that the calendar of the database does not have or has as another day.
     */
    @NotNull
    public static DBCException getOtherCalendarError(@NotNull Object value, @NotNull DBSAttributeBase column) {
        String text = value.toString();
        if (DateTimeDataFormatter.isBC(value)) {
            // java.sql leaves the era out, java.time writes 44 BC as the year -43
            text = (value instanceof TemporalAccessor temporal
                ? String.format("%04d", temporal.get(ChronoField.YEAR_OF_ERA)) + text.replaceFirst("^-?\\d+", "")
                : text) + DateTimeDataFormatter.BC_SUFFIX;
        }
        return new DBCException("Date [" + text + "] can't be stored in " + describeColumn(column.getName(), column) +
            ": the calendar of the database does not have it or counts it as another day");
    }

    /**
     * The refusal of a text that the server would cut, or refuse with a message of its own.
     */
    @NotNull
    public static DBCException getTooLongError(@NotNull String text, @NotNull DBSAttributeBase column) {
        return new DBCException("Value [" + cutErrorValue(text) + "] of " + text.codePointCount(0, text.length()) +
            " characters is too long for " + describeColumn(column.getName(), column));
    }

    @NotNull
    private static String cutErrorValue(@NotNull Object value) {
        String text = value.toString();
        return text.length() > MAX_ERROR_VALUE_LENGTH ? text.substring(0, MAX_ERROR_VALUE_LENGTH) + "..." : text;
    }

    @NotNull
    private static String describeColumn(@Nullable String columnName, @NotNull DBSTypedObject type) {
        return columnName == null ? type.getFullTypeName() : "column '" + columnName + "' (" + type.getFullTypeName() + ")";
    }

    /**
     * Whether Java made Infinity or 0 of a text with another number. The text can be in the user's number format, so only its
     * digits are looked at: the word or sign of infinity has none, and a zero has no other digit before its exponent.
     */
    private static boolean isOutOfRange(@NotNull String text, @Nullable Object number) {
        if (!(number instanceof Float) && !(number instanceof Double)) {
            return false;
        }
        double value = ((Number) number).doubleValue();
        if (Double.isInfinite(value)) {
            return text.chars().anyMatch(Character::isDigit);
        }
        return value == 0 && text.chars().takeWhile(c -> c != 'e' && c != 'E').anyMatch(c -> Character.digit(c, 10) > 0);
    }

    @Nullable
    private static Object parseNumber(
        @NotNull String text,
        @NotNull Class<?> hintType,
        @NotNull DBDDataFormatter formatter,
        @NotNull DBSTypedObject type,
        boolean validateValue
    ) throws DBCException {
        try {
            if (hintType == Long.class) {
                try {
                    return Long.valueOf(text);
                } catch (NumberFormatException e) {
                    return new BigInteger(text);
                }
            } else if (hintType == Integer.class) {
                return Integer.valueOf(text);
            } else if (hintType == Short.class) {
                return Short.valueOf(text);
            } else if (hintType == Byte.class) {
                return Byte.valueOf(text);
            } else if (hintType == Float.class) {
                return Float.valueOf(text);
            } else if (hintType == Double.class) {
                return Double.valueOf(text);
            } else if (hintType == BigInteger.class) {
                return new BigInteger(text);
            } else {
                // Spaces around the number are allowed, as Float and Double allow them ("a, 12.5" of a CSV file)
                String number = text.trim();
                // PostgreSQL's numeric and DECFLOAT can be infinite, a BigDecimal can't. The formatter reads NaN
                return number.endsWith("Infinity") ? (Object) Double.valueOf(number) : new BigDecimal(number);
            }
        } catch (NumberFormatException e) {
            try {
                return formatter.parseValue(text, hintType);
            } catch (ParseException e1) {
                if (validateValue) {
                    throw getNotBoundError(text, type);
                }
                log.debug("Can't parse numeric value [" + text + "] using formatter: " + e.getMessage());
                return text;
            }
        }
    }

    public static String convertNumberToNativeString(Number value, boolean scientificNotation) {
        try {
            if (value instanceof BigDecimal) {
                return scientificNotation ?
                    value.toString() :
                    ((BigDecimal) value).toPlainString();
            } else {
                String strValue = value.toString();
                if (scientificNotation || strValue.indexOf('E') == -1) {
                    return strValue;
                }
                // We don't want exponential view, unless the plain form would round the value: -2.5E-300 became -0,
                // which the value editor and generated SQL then used as the value. Then the exponent form is kept.
                // So is it when the plain form would have more integer digits than an exact numeric holds: 1.5E300 became
                // 301 digits, which MySQL reads as a decimal cut to 65 digits (1E65)
                BigDecimal decimal = new BigDecimal(strValue);
                if (decimal.precision() - decimal.scale() > MAX_NATIVE_INTEGER_DIGITS) {
                    return strValue;
                }
                int fractionDigits = decimal.scale();
                if (value instanceof Float && fractionDigits <= NATIVE_FLOAT_FORMATTER.getMaximumFractionDigits()) {
                    return NATIVE_FLOAT_FORMATTER.format(value);
                } else if (value instanceof Double && fractionDigits <= NATIVE_DOUBLE_FORMATTER.getMaximumFractionDigits()) {
                    return NATIVE_DOUBLE_FORMATTER.format(value);
                }
            }
        } catch (Exception e) {
            log.debug("Error converting number to string: " + e.getMessage());
        }
        return value.toString();
    }

    @Nullable
    public static Object convertDateToNumber(Date date, Class<?> hintType, @NotNull DBDDataFormatter formatter, boolean validateValue) throws DBCException
    {
        if (date == null) {
            return null;
        }
        try {
            if (hintType == Long.class) {
                try {
                    return date.getTime();
                } catch (NumberFormatException e) {
                    return (int) (date.getTime()/1000);
                }
            } else if (hintType == Integer.class) {
                return (int) (date.getTime()/1000);
            } else if (hintType == Float.class) {
                return Long.valueOf(date.getTime()).floatValue();
            } else if (hintType == Double.class) {
                return Long.valueOf(date.getTime()).doubleValue();
            } else {
                return new BigDecimal(date.getTime());
            }
        } catch (NumberFormatException e) {
            try {
                return formatter.parseValue(date.toString(), hintType);
            } catch (ParseException e1) {
                if (validateValue) {
                    throw new DBCException("Can't parse numeric value [" + date + "] using formatter", e);
                }
                log.debug("Can't parse numeric value [" + date + "] using formatter: " + e.getMessage());
                return date;
            }
        }
    }

    public static String formatBinaryString(@NotNull DBPDataSource dataSource, @NotNull byte[] data, @NotNull DBDDisplayFormat format) {
        return formatBinaryString(dataSource, data, format, false);
    }

    public static String formatBinaryString(@NotNull DBPDataSource dataSource, @NotNull byte[] data, @NotNull DBDDisplayFormat format, boolean forceLimit) {
        DBDBinaryFormatter formatter;
        if (format == DBDDisplayFormat.NATIVE) {
            formatter = dataSource.getSQLDialect().getNativeBinaryFormatter();
        } else {
            formatter = getBinaryPresentation(dataSource);
        }
        // Convert bytes to string
        int length = data.length;
        if (format == DBDDisplayFormat.UI || forceLimit) {
            int maxLength = dataSource.getContainer().getPreferenceStore().getInt(ModelPreferences.RESULT_SET_BINARY_STRING_MAX_LEN);
            if (length > maxLength) {
                length = maxLength;
            }
        }
        String string = formatter.toString(data, 0, length);
        if (format == DBDDisplayFormat.NATIVE || length == data.length) {
            // Do not append ... for native formatter - it may contain expressions
            return string;
        }
        return string + "...";
    }

    /**
     * Whether the text of a value, or of a value in an array or a structure, has only its first bytes: a screen paints and
     * measures the whole text of a cell each time.
     */
    public static boolean isDisplayedInPart(@Nullable Object value) {
        return !getBytesDisplayedInPart(value).isEmpty();
    }

    /**
     * The binary values with a cut text, in the order of the text.
     */
    @NotNull
    private static List<byte[]> getBytesDisplayedInPart(@Nullable Object value) {
        if (value instanceof byte[] bytes) {
            return bytes.length > MAX_DISPLAYED_BYTES ? List.of(bytes) : List.of();
        }
        if (!(value instanceof DBDCollection || value instanceof DBDComposite) || DBUtils.isNullValue(value)) {
            return List.of();
        }
        List<byte[]> result = new ArrayList<>();
        if (value instanceof DBDCollection collection) {
            for (int i = 0; i < collection.getItemCount(); i++) {
                result.addAll(getBytesDisplayedInPart(collection.getItem(i)));
            }
        } else if (value instanceof DBDComposite composite) {
            try {
                for (DBSAttributeBase attribute : composite.getAttributes()) {
                    result.addAll(getBytesDisplayedInPart(composite.getAttributeValue(attribute)));
                }
            } catch (DBCException e) {
                log.debug("Can't read the attributes of a structure", e);
            }
        }
        return result;
    }

    /**
     * The text of a value for a file, where a part of it would look like a value.
     *
     * @param text the text that the value handler of the column gives
     */
    @NotNull
    public static String getWholeDisplayString(@Nullable Object value, @NotNull String text) {
        StringBuilder whole = new StringBuilder();
        int end = 0;
        for (byte[] bytes : getBytesDisplayedInPart(value)) {
            String part = getDefaultValueDisplayString(bytes, DBDDisplayFormat.UI);
            int start = text.indexOf(part, end);
            // A handler with a text of its own is not changed
            if (start >= 0) {
                whole.append(text, end, start).append(CommonUtils.toHexString(bytes));
                end = start + part.length();
            }
        }
        return end == 0 ? text : whole.append(text, end, text.length()).toString();
    }

    /**
     * The text of a time, or of the times in an array or a structure, for a file: with the digits of the fraction that the default display format
     * leaves out, and with the offset of an instant that it shows as a wall time. A format that the user has set tells what to write, so
     * its text is not changed. Only its zone is left out for a column without one: nothing in the file would name it.
     *
     * @param text the text that the renderer gives
     */
    @NotNull
    public static String getExactDisplayString(
        @NotNull DBDValueRenderer renderer,
        @NotNull DBSTypedObject type,
        @Nullable Object value,
        @NotNull String text
    ) {
        if (value instanceof DBDCollection || value instanceof DBDComposite) {
            if (!TEXT_FRACTION.matcher(text).find()) {
                return text;
            }
            StringBuilder exact = new StringBuilder();
            try {
                int end = appendExactPart(exact, text, 0, renderer, type, value);
                return end < 0 ? text : exact.append(text, end, text.length()).toString();
            } catch (DBCException e) {
                log.debug("Can't read the attributes of a structure", e);
                return text;
            }
        }
        if (value == null || !(renderer instanceof DBDInstantValueHandler timeHandler)) {
            return text;
        }
        text = CommonUtils.notNull(timeHandler.getWallTimeText(type, value), text);
        if (!timeHandler.isDefaultFormat(type)) {
            return text;
        }
        String exact = addFraction(text, value);
        OffsetDateTime instant = NO_OFFSET.matcher(exact).find() ? timeHandler.getInstant(type, value) : null;
        return instant == null ? exact : DateTimeDataFormatter.toZonedText(instant);
    }

    /**
     * Appends the text of an array or a structure up to the end of a value in it, with the digits of {@link #getExactDisplayString}.
     *
     * @param start the end of the value before it
     * @return the end of the value in the text, or -1 when the text has another form of it, such as the SQL one with all digits
     */
    private static int appendExactPart(
        @NotNull StringBuilder exact,
        @NotNull String text,
        int start,
        @NotNull DBDValueRenderer renderer,
        @NotNull DBSTypedObject type,
        @Nullable Object value
    ) throws DBCException {
        if (DBUtils.isNullValue(value)) {
            return start;
        }
        int end = start;
        if (value instanceof DBDCollection collection) {
            for (int i = 0; i < collection.getItemCount() && end >= 0; i++) {
                end = appendExactPart(
                    exact, text, end, collection.getComponentValueHandler(), collection.getComponentType(), collection.getItem(i));
            }
            return end;
        }
        if (value instanceof DBDComposite composite) {
            DBPDataSource dataSource = composite.getDataType().getDataSource();
            for (DBSAttributeBase attribute : composite.getAttributes()) {
                if (end >= 0) {
                    end = appendExactPart(exact, text, end, DBUtils.findValueHandler(dataSource, attribute), attribute,
                        composite.getAttributeValue(attribute));
                }
            }
            return end;
        }
        // The format of elements (JDBCComplexValueHandler)
        String part = renderer.getValueDisplayString(type, value, DBDDisplayFormat.EDIT);
        int position = text.indexOf(part, start);
        end = position + part.length();
        if (position < 0 || end < text.length() && (Character.isDigit(text.charAt(end)) || text.charAt(end) == '.')) {
            return -1;
        }
        exact.append(text, start, position).append(getExactDisplayString(renderer, type, value, part));
        return end;
    }

    /**
     * The text of a time with the digits of its fraction that the text does not have. A text without seconds is not changed.
     */
    @NotNull
    public static String addFraction(@NotNull String text, @NotNull Object time) {
        String fraction = getFraction(time);
        Matcher matcher = TEXT_FRACTION.matcher(text);
        if (fraction.isEmpty() || !matcher.find() || matcher.end() - matcher.start() >= fraction.length()) {
            return text;
        }
        return text.substring(0, matcher.start()) + fraction + text.substring(matcher.end());
    }

    @NotNull
    private static String getFraction(@NotNull Object time) {
        TemporalAccessor value;
        if (time instanceof Timestamp timestamp) {
            value = LocalTime.MIDNIGHT.withNano(timestamp.getNanos());
        } else if (time instanceof Time timeOfDay) {
            value = DBDExactTime.toLocalTime(timeOfDay);
        } else if (time instanceof TemporalAccessor temporal) {
            value = temporal;
        } else {
            return "";
        }
        return value.isSupported(ChronoField.NANO_OF_SECOND) ? FRACTION.format(value) : "";
    }

    @NotNull
    public static String getDefaultValueDisplayString(@Nullable Object value, @NotNull DBDDisplayFormat format)
    {
        if (DBUtils.isNullValue(value)) {
            if (format == DBDDisplayFormat.UI) {
                return DBConstants.NULL_VALUE_LABEL;
            } else {
                return "";
            }
        } else if (value instanceof CharSequence) {
            return value.toString();
        } else if (value.getClass().isArray()) {
            if (value.getClass().getComponentType() == Byte.TYPE) {
                byte[] bytes = (byte[]) value;
                return format == DBDDisplayFormat.NATIVE || bytes.length <= MAX_DISPLAYED_BYTES ? CommonUtils.toHexString(bytes)
                    : CommonUtils.toHexString(bytes, 0, MAX_DISPLAYED_BYTES) + "...";
            } else {
                StringBuilder str = new StringBuilder("[");
                int length = Array.getLength(value);
                for (int i = 0; i < length; i++) {
                    if (i > 0) str.append(", ");
                    str.append(getDefaultValueDisplayString(Array.get(value, i), format));
                }
                str.append("]");
                return str.toString();
            }
        } else if (value instanceof DBDComposite composite) {
            DBSAttributeBase[] attributes = composite.getAttributes();
            StringBuilder str = new StringBuilder("{");
            try {
                boolean first = true;
                for (DBSAttributeBase item : attributes) {
                    if (!first) str.append(", ");
                    first = false;
                    str.append(item.getName()).append(":");
                    Object attributeValue = composite.getAttributeValue(item);
                    str.append(getDefaultValueDisplayString(attributeValue, format));
                }
            } catch (DBCException e) {
                str.append(e.getMessage());
            }
            str.append("}");
            return str.toString();
        } else if (value instanceof Collection) {
            StringBuilder str = new StringBuilder("[");
            boolean first = true;
            for (Object item : (Collection<?>)value) {
                if (!first) str.append(", ");
                first = false;
                str.append(getDefaultValueDisplayString(item, format));
            }
            str.append("]");
            return str.toString();
        } else if (value instanceof DBPNamedObject) {
            return ((DBPNamedObject) value).getName();
        } else if (value instanceof DBSEntityConstraintType constraintType && format == DBDDisplayFormat.UI) {
            // getName() is the SQL keyword (FOREIGN KEY); the UI shows the translated type name
            return constraintType.getLocalizedName();
        }

        String className = value.getClass().getName();
        if (className.startsWith("java.lang") || className.startsWith("java.util")) {
            // Standard types just use toString
            return value.toString();
        }
        // Unknown types print their class name
        boolean hasToString;
        try {
            hasToString = value.getClass().getMethod("toString").getDeclaringClass() != Object.class;
        } catch (Throwable e) {
            log.debug(e);
            hasToString = false;
        }
        if (hasToString) {
            return value.toString();
        } else {
            return "[" + value.getClass().getSimpleName() + "]";
        }
    }
}
