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
package com.seizia.chromite.ext.mysql.model;

import org.jkiss.code.NotNull;
import org.jkiss.code.Nullable;
import com.seizia.chromite.model.DBValueFormatting;
import com.seizia.chromite.model.data.DBDContent;
import com.seizia.chromite.model.data.DBDContentCached;
import com.seizia.chromite.model.exec.DBCException;
import org.jkiss.utils.CommonUtils;

import java.math.BigDecimal;
import java.math.BigInteger;
import java.math.RoundingMode;
import java.sql.Time;
import java.sql.Timestamp;
import java.time.LocalDate;
import java.time.YearMonth;
import java.util.Collection;
import java.util.Date;
import java.util.List;
import java.util.Locale;
import java.util.function.IntPredicate;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * What a column of MySQL and MariaDB can't hold, by the text of its type. Without the strict sql_mode, and for INSERT IGNORE in any
 * mode, the server stores something else and only warns.
 *
 * 설계: 어느 sql_mode에서도 그대로 저장되지 않는 값만 거절하고, 확실하지 않은 것은 서버에 맡긴다. 세션의 sql_mode에 달린 값은
 * {@link MySQLSessionValueCheck}가 본다. 그래서 strict 모드의
 * 서버가 받는 값은 거절하지 않는다. 길이와 허용 값은 형식의 글에서만 읽는다: 열의 형식을 고친 뒤 다시 읽기 전에는 모델의 다른 값이 옛것이다.
 *
 * 변경 이력:
 * - 2026-12-28 만듦 (작업 1081, docs/chromite/swing-data-transfer.md "MySQL·MariaDB가 바꿔 저장하는 값")
 * - 2026-12-28 sql_mode에 달린 날짜의 규칙을 더함({@link #isDateChanged}) (작업 1091, 같은 문서 "sql_mode에 달린 값")
 */
final class MySQLValueCheck {

    // MariaDB and MySQL list it even when it is turned off, other servers with MySQL's protocol don't
    static final String SERVER_ENGINE = "PERFORMANCE_SCHEMA"; //$NON-NLS-1$

    static final String MODE_NO_ZERO_IN_DATE = "NO_ZERO_IN_DATE"; //$NON-NLS-1$
    private static final String MODE_ALLOW_INVALID_DATES = "ALLOW_INVALID_DATES"; //$NON-NLS-1$

    static final Pattern TYPE = Pattern.compile("([a-z]+)(?:\\s*\\(\\s*(\\d+)\\s*(?:,\\s*(\\d+)\\s*)?\\))?.*", Pattern.DOTALL); //$NON-NLS-1$
    private static final Pattern DATE = Pattern.compile(
        "(\\d{4})-(\\d{1,2})-(\\d{1,2})(?:[ T](\\d{1,2}):(\\d{1,2}):(\\d{1,2})(?:\\.\\d*)?)?"); //$NON-NLS-1$
    private static final Pattern TIME = Pattern.compile("-?(\\d{1,9}):(\\d{1,2}):(\\d{1,2})(?:\\.\\d*)?"); //$NON-NLS-1$
    private static final Pattern INTEGER = Pattern.compile("-?\\d{1,18}"); //$NON-NLS-1$
    private static final int MAX_TIME_HOURS = 838;

    // Collations that make only the two cases of a letter equal, as long as the text has nothing but plain characters. Others
    // don't: Latin has I equal to J, euckr_korean_ci of MySQL has different Chinese characters equal
    private static final Pattern PLAIN_COLLATION = Pattern.compile(
        "(?:latin1_swedish|[a-z0-9]+_(?:general|unicode|unicode_520))(?:_nopad)?_ci" + //$NON-NLS-1$
        "|utf8mb4_0900_a[is]_c[is]|(?:[a-z0-9]+_)?uca1400(?:_nopad)?_a[is]_c[is]"); //$NON-NLS-1$

    // The characters of MySQL's latin1 between 0x80 and 0x9F: those of Windows, and the control characters of the five free codes
    private static final String LATIN1_CHARACTERS =
        "\u20AC\u201A\u0192\u201E\u2026\u2020\u2021\u02C6\u2030\u0160\u2039\u0152\u017D\u2018\u2019\u201C\u201D\u2022\u2013" +
        "\u2014\u02DC\u2122\u0161\u203A\u0153\u017E\u0178\u0081\u008D\u008F\u0090\u009D"; //$NON-NLS-1$

    private static final int MAX_ERROR_VALUE_LENGTH = 100;

    private final String typeText;
    private final String typeName;
    private final int length;
    private final int scale;
    private final boolean unsigned;
    // Of an ENUM or SET
    private final List<String> members;

    MySQLValueCheck(@NotNull String typeText) {
        this.typeText = typeText;
        String text = typeText.trim().toLowerCase(Locale.ENGLISH);
        Matcher matcher = TYPE.matcher(text);
        boolean matches = matcher.matches();
        this.typeName = matches ? matcher.group(1) : "";
        this.length = matches ? CommonUtils.toInt(matcher.group(2), -1) : -1;
        this.scale = matches ? CommonUtils.toInt(matcher.group(3), -1) : -1;
        boolean labels = typeName.equals("enum") || typeName.equals("set"); //$NON-NLS-1$ //$NON-NLS-2$
        this.unsigned = !labels && text.contains("unsigned"); //$NON-NLS-1$
        this.members = labels ? MySQLTableColumn.parseEnumValues(typeText) : List.of();
    }

    boolean isOf(@NotNull String typeText) {
        return this.typeText.equals(typeText);
    }

    /**
     * @return why the value isn't written, null when it fits or when that isn't certain
     */
    @Nullable
    DBCException getRefusal(@NotNull MySQLTableColumn column, @NotNull Object value) throws DBCException {
        DBCException refusal = checkType(column, value);
        // Whether another server keeps such a value is not known
        return refusal != null && column.getDataSource().getEngine(SERVER_ENGINE) != null ? refusal : null;
    }

    @Nullable
    private DBCException checkType(@NotNull MySQLTableColumn column, @NotNull Object value) throws DBCException {
        return switch (typeName) {
            case "char", "varchar" -> checkText(column, value, length < 0 ? Integer.MAX_VALUE : length, false); //$NON-NLS-1$ //$NON-NLS-2$
            case "tinytext" -> checkText(column, value, 0xFF, true); //$NON-NLS-1$
            case "text" -> checkText(column, value, 0xFFFF, true); //$NON-NLS-1$
            case "mediumtext" -> checkText(column, value, 0xFFFFFF, true); //$NON-NLS-1$
            case "longtext" -> checkText(column, value, Integer.MAX_VALUE, false); //$NON-NLS-1$
            case "binary", "varbinary" -> length < 0 ? null : checkBytes(column, value, length); //$NON-NLS-1$ //$NON-NLS-2$
            case "tinyblob" -> checkBytes(column, value, 0xFF); //$NON-NLS-1$
            case "blob" -> checkBytes(column, value, 0xFFFF); //$NON-NLS-1$
            case "mediumblob" -> checkBytes(column, value, 0xFFFFFF); //$NON-NLS-1$
            case "decimal" -> isDecimalOutOfRange(value) ? DBValueFormatting.getOutOfRangeError(value, column.getName(), column) : null; //$NON-NLS-1$
            case "float", "double" -> //$NON-NLS-1$ //$NON-NLS-2$
                isFloatOutOfRange(value) ? DBValueFormatting.getOutOfRangeError(value, column.getName(), column) : null;
            case "enum" -> isMissingInEnum(column, value) ? DBValueFormatting.getNotBoundError(value, column) : null; //$NON-NLS-1$
            case "set" -> isMissingInSet(column, value) ? DBValueFormatting.getNotBoundError(value, column) : null; //$NON-NLS-1$
            case "date", "datetime", "timestamp" -> checkDate(column, value); //$NON-NLS-1$ //$NON-NLS-2$ //$NON-NLS-3$
            case "time" -> checkTime(column, value); //$NON-NLS-1$
            case "year" -> checkYear(column, value); //$NON-NLS-1$
            default -> null;
        };
    }

    /**
     * Spaces at the end are left to the server, which cuts them in every mode: they can be the padding of a CHAR column.
     */
    @Nullable
    private static DBCException checkText(@NotNull MySQLTableColumn column, @NotNull Object value, int maxLength, boolean bytes) {
        Object content = value instanceof DBDContentCached cached ? cached.getCachedValue() : value;
        if (!(content instanceof String text)) {
            return null;
        }
        MySQLCollation collation = column.getCollation();
        String charset = collation == null ? "" : collation.getCharset().getName();
        int missing = findMissingCharacter(text, charset);
        if (missing >= 0) {
            return new DBCException("Value [" + (text.length() > MAX_ERROR_VALUE_LENGTH ? text.substring(0, MAX_ERROR_VALUE_LENGTH) + "..." : text) +
                "] has the character [" + Character.toString(text.codePointAt(missing)) + "], which the character set " + charset +
                " of column '" + column.getName() + "' (" + column.getFullTypeName() + ") does not have");
        }
        // No character has more than four bytes
        if (text.length() <= (bytes ? maxLength / 4 : maxLength)) {
            return null;
        }
        String stripped = stripSpaces(text);
        long size = bytes ? getByteCount(stripped, charset) : stripped.codePointCount(0, stripped.length());
        return size > maxLength ? DBValueFormatting.getTooLongError(text, column) : null;
    }

    /**
     * @return the index of the first character the server would store as a question mark, -1 for none or a character set whose
     *     characters the app doesn't know
     */
    private static int findMissingCharacter(@NotNull String text, @NotNull String charset) {
        IntPredicate missing = switch (charset) {
            case "ascii" -> c -> c >= 0x80; //$NON-NLS-1$
            case "latin1" -> c -> c >= 0x80 && (c < 0xA0 || c > 0xFF) && LATIN1_CHARACTERS.indexOf(c) < 0; //$NON-NLS-1$
            case "utf8", "utf8mb3" -> c -> Character.isHighSurrogate((char) c); //$NON-NLS-1$ //$NON-NLS-2$
            default -> null;
        };
        if (missing != null) {
            for (int i = 0; i < text.length(); i++) {
                if (missing.test(text.charAt(i))) {
                    return i;
                }
            }
        }
        return -1;
    }

    /**
     * @return the number of bytes in the character set, or the least it can be where the app doesn't know it
     */
    private static long getByteCount(@NotNull String text, @NotNull String charset) {
        return switch (charset) {
            case "utf8mb4", "utf8mb3", "utf8" -> text.codePoints() //$NON-NLS-1$ //$NON-NLS-2$ //$NON-NLS-3$
                .mapToLong(c -> c < 0x80 ? 1 : c < 0x800 ? 2 : c < 0x10000 ? 3 : 4).sum();
            case "utf16", "utf16le" -> 2L * text.length(); //$NON-NLS-1$ //$NON-NLS-2$
            default -> text.codePointCount(0, text.length());
        };
    }

    @Nullable
    private static DBCException checkBytes(@NotNull MySQLTableColumn column, @NotNull Object value, int maxLength) throws DBCException {
        long size = value instanceof byte[] bytes ? bytes.length : value instanceof DBDContent content ? content.getContentLength() : 0;
        return size <= maxLength ? null : new DBCException(
            "Binary value of " + size + " bytes is too long for column '" + column.getName() + "' (" + column.getFullTypeName() + ")");
    }

    /**
     * Every server rounds the digits after the scale, so they don't count unless the rounded number has one digit more.
     */
    private boolean isDecimalOutOfRange(@NotNull Object value) {
        if (!(value instanceof Number) || length < 0 || value instanceof Double d && !Double.isFinite(d) ||
            value instanceof Float f && !Float.isFinite(f)
        ) {
            return false;
        }
        BigDecimal number = value instanceof BigDecimal decimal ? decimal : new BigDecimal(value.toString());
        int maxScale = Math.max(scale, 0);
        if (unsigned && number.compareTo(BigDecimal.valueOf(-5, maxScale + 1)) <= 0) {
            return true;
        }
        long digits = getIntegerDigits(number);
        if (digits == length - maxScale && number.scale() > maxScale) {
            digits = getIntegerDigits(number.setScale(maxScale, RoundingMode.HALF_UP));
        }
        return digits > length - maxScale;
    }

    private static long getIntegerDigits(@NotNull BigDecimal number) {
        return number.signum() == 0 ? 0 : (long) number.precision() - number.scale();
    }

    private boolean isFloatOutOfRange(@NotNull Object value) {
        if (!(value instanceof Number number) || !Double.isFinite(number.doubleValue())) {
            return false;
        }
        double decimal = number.doubleValue();
        return unsigned && decimal < 0 ||
            typeName.equals("float") && Float.isInfinite((float) decimal) || //$NON-NLS-1$
            scale >= 0 && Math.abs(decimal) >= Math.pow(10, length - scale);
    }

    private boolean isMissingInEnum(@NotNull MySQLTableColumn column, @NotNull Object value) {
        if (value instanceof String text) {
            return isMissing(column, text) && !isIndex(text, BigInteger.valueOf(members.size()));
        }
        return isInteger(value) && !isIndex(value.toString(), BigInteger.valueOf(members.size()));
    }

    private boolean isMissingInSet(@NotNull MySQLTableColumn column, @NotNull Object value) {
        // One bit for each member
        BigInteger highest = BigInteger.ONE.shiftLeft(members.size()).subtract(BigInteger.ONE);
        if (value instanceof String text) {
            for (String label : text.split(",")) { //$NON-NLS-1$
                if (isMissing(column, label)) {
                    return !isIndex(text, highest);
                }
            }
            return false;
        }
        return isInteger(value) && !isIndex(value.toString(), highest);
    }

    private static boolean isInteger(@NotNull Object value) {
        return value instanceof Integer || value instanceof Long || value instanceof Short || value instanceof Byte || value instanceof BigInteger;
    }

    /**
     * The server takes a number, also as a text that is no label, for the position of a label, and 0 for the empty error value.
     */
    private static boolean isIndex(@NotNull String text, @NotNull BigInteger highest) {
        String number = text.trim();
        return INTEGER.matcher(number).matches() && !number.startsWith("-") && new BigInteger(number).compareTo(highest) <= 0; //$NON-NLS-1$
    }

    /**
     * Whether no label is certain to be equal to the text by the collation of the column. The empty text is the error value,
     * which a row can have already.
     */
    private boolean isMissing(@NotNull MySQLTableColumn column, @NotNull String text) {
        if (members.contains(text)) {
            return false;
        }
        String label = stripSpaces(text);
        String collation = column.getCollation() == null ? "" : column.getCollation().getName();
        boolean exact = collation.endsWith("_bin"); //$NON-NLS-1$
        if (label.isEmpty() || !exact && !(isPlain(label) && PLAIN_COLLATION.matcher(collation).matches())) {
            return false;
        }
        for (String member : members) {
            String other = stripSpaces(member);
            if (exact ? other.equals(label) : other.equalsIgnoreCase(label) || !isPlain(other)) {
                return false;
            }
        }
        return true;
    }

    /**
     * Whether the text has only printable ASCII, Hangul syllables and common Chinese characters: no accents, no ligatures and
     * nothing that a collation leaves out.
     */
    private static boolean isPlain(@NotNull String text) {
        return text.chars().allMatch(c -> c >= ' ' && c <= '~' || c >= 0xAC00 && c <= 0xD7A3 || c >= 0x4E00 && c <= 0x9FA5);
    }

    /**
     * The 31st of a shorter month and a zero month or day depend on the sql_mode: {@link #isDateChanged}.
     */
    @Nullable
    private DBCException checkDate(@NotNull MySQLTableColumn column, @NotNull Object value) {
        LocalDate date = null;
        if (value instanceof Date time && !(value instanceof Time)) {
            date = new Timestamp(time.getTime()).toLocalDateTime().toLocalDate();
        } else if (value instanceof String text) {
            Matcher matcher = DATE.matcher(text.trim());
            if (matcher.matches()) {
                int year = Integer.parseInt(matcher.group(1));
                int month = Integer.parseInt(matcher.group(2));
                int day = Integer.parseInt(matcher.group(3));
                if (month > 12 || day > 31 || isTimeInvalid(matcher)) {
                    return DBValueFormatting.getNotBoundError(value, column);
                }
                if (year > 0 && month > 0 && day > 0 && day <= YearMonth.of(year, month).lengthOfMonth()) {
                    date = LocalDate.of(year, month, day);
                }
            } else if (hasNoDigit(text)) {
                return DBValueFormatting.getNotBoundError(value, column);
            }
        }
        if (date == null || date.getYear() <= 9999 && !(typeName.equals("timestamp") && isTimestampOutOfRange(column, date))) { //$NON-NLS-1$
            return null;
        }
        return DBValueFormatting.getOutOfRangeError(value, column.getName(), column);
    }

    /**
     * Whether a server without the strict sql_mode stores another date than this one, which is no day of the calendar.
     *
     * @param modes the parts of the session's sql_mode
     */
    boolean isDateChanged(@NotNull Object value, @NotNull Collection<String> modes) {
        if (!typeName.equals("date") && !typeName.equals("datetime") && !typeName.equals("timestamp") || !(value instanceof String text)) { //$NON-NLS-1$ //$NON-NLS-2$ //$NON-NLS-3$
            return false;
        }
        Matcher matcher = DATE.matcher(text.trim());
        if (!matcher.matches()) {
            return false;
        }
        int year = Integer.parseInt(matcher.group(1));
        int month = Integer.parseInt(matcher.group(2));
        int day = Integer.parseInt(matcher.group(3));
        if (month > 12) {
            return false;
        }
        boolean zero = month == 0 || day == 0;
        // The year 0 has 29 days in February for Java only
        boolean wrongDay = month > 0 && day > (year == 0 && month == 2 ? 28 : YearMonth.of(year, month).lengthOfMonth());
        if (year == 0 && month == 0 && day == 0) {
            boolean midnight = matcher.group(4) == null ||
                Integer.parseInt(matcher.group(4)) + Integer.parseInt(matcher.group(5)) + Integer.parseInt(matcher.group(6)) == 0;
            // A DATE leaves out the time of every value
            return !midnight && !typeName.equals("date") && (typeName.equals("timestamp") || modes.contains(MODE_NO_ZERO_IN_DATE)); //$NON-NLS-1$ //$NON-NLS-2$
        }
        if (typeName.equals("timestamp")) { //$NON-NLS-1$
            return zero || wrongDay || year == 0;
        }
        return wrongDay ? !modes.contains(MODE_ALLOW_INVALID_DATES) : zero && modes.contains(MODE_NO_ZERO_IN_DATE);
    }

    /**
     * A TIMESTAMP holds the seconds since 1970 of the session's time zone, so two days around the limits are left to the server.
     */
    private static boolean isTimestampOutOfRange(@NotNull MySQLTableColumn column, @NotNull LocalDate date) {
        MySQLDataSource dataSource = column.getDataSource();
        boolean longer = dataSource.isMariaDBServer() && dataSource.isServerVersionAtLeast(11, 5);
        return date.isBefore(LocalDate.of(1969, 12, 30)) || date.isAfter(longer ? LocalDate.of(2106, 2, 9) : LocalDate.of(2038, 1, 21));
    }

    @Nullable
    private static DBCException checkTime(@NotNull MySQLTableColumn column, @NotNull Object value) {
        if (value instanceof String text) {
            Matcher matcher = TIME.matcher(text.trim());
            if (matcher.matches()) {
                if (Integer.parseInt(matcher.group(2)) > 59 || Integer.parseInt(matcher.group(3)) > 59) {
                    return DBValueFormatting.getNotBoundError(value, column);
                } else if (Integer.parseInt(matcher.group(1)) > MAX_TIME_HOURS) {
                    return DBValueFormatting.getOutOfRangeError(value, column.getName(), column);
                }
            } else if (hasNoDigit(text)) {
                return DBValueFormatting.getNotBoundError(value, column);
            }
        }
        return null;
    }

    private static boolean isTimeInvalid(@NotNull Matcher matcher) {
        return matcher.group(4) != null &&
            (Integer.parseInt(matcher.group(4)) > 23 || Integer.parseInt(matcher.group(5)) > 59 || Integer.parseInt(matcher.group(6)) > 59);
    }

    /**
     * The server reads 0 to 99 as a year of two digits.
     */
    @Nullable
    private static DBCException checkYear(@NotNull MySQLTableColumn column, @NotNull Object value) {
        long year;
        if (value instanceof Date date) {
            year = new Timestamp(date.getTime()).toLocalDateTime().getYear();
        } else if (value instanceof String text ? INTEGER.matcher(text.trim()).matches() : isInteger(value) && !(value instanceof BigInteger)) {
            year = Long.parseLong(value.toString().trim());
        } else {
            return value instanceof String text && hasNoDigit(text) ? DBValueFormatting.getNotBoundError(value, column) : null;
        }
        return year >= 0 && year <= 99 || year >= 1901 && year <= 2155
            ? null
            : DBValueFormatting.getOutOfRangeError(value, column.getName(), column);
    }

    private static boolean hasNoDigit(@NotNull String text) {
        return !text.isBlank() && text.chars().noneMatch(Character::isDigit);
    }

    @NotNull
    private static String stripSpaces(@NotNull String text) {
        int end = text.length();
        while (end > 0 && text.charAt(end - 1) == ' ') {
            end--;
        }
        return text.substring(0, end);
    }
}
