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
package com.seizia.chromite.model.sql.exec;

import com.seizia.chromite.model.DBUtils;
import com.seizia.chromite.model.exec.DBCExecutionContext;
import com.seizia.chromite.model.exec.DBCSession;
import com.seizia.chromite.model.exec.DBCTransactionManager;
import com.seizia.chromite.model.sql.exec.SQLUndoTable.Codec;
import com.seizia.chromite.model.sql.exec.SQLUndoTable.Column;
import com.seizia.chromite.model.sql.exec.SQLUndoTable.Reader;
import com.seizia.chromite.model.sql.messages.ModelSQLMessages;
import org.eclipse.osgi.util.NLS;
import org.jkiss.code.NotNull;
import org.jkiss.code.Nullable;
import org.jkiss.dbeaver.DBException;

import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Predicate;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * What differs between the databases when a table is read for a comparison ({@link SQLDataCompare}).
 *
 * 설계:
 * <ul>
 *     <li>테이블과 열, 키, 값을 글로 읽는 식은 되돌리기 스크립트의 것({@link SQLUndoTable})을 그대로 쓴다. 증명한 형식만 받고, 못 읽는 열은
 *     비교하지 않는다. 비교에만 필요한 것(형식 이름, 키를 늘어놓을 식, 세션 설정, 행을 숨기는 정책)은 여기서 따로 읽는다.</li>
 *     <li>키의 순서는 서버가 정한 정렬 규칙을 믿지 않는다. 바이트나 코드 순서로 늘어놓는 식과 그 순서를 자바에서 똑같이 비교하는 것을 짝으로 두고
 *     ({@link KeyOrder}), 읽는 동안 앞 행과 비교해 어긋나면 멈춘다.</li>
 *     <li>세션 설정은 비교가 연 제 세션에서만 바꾼다.</li>
 *     <li>스크립트에 쓸 값은 대상 열이 그대로 받는다고 아는 것만 쓴다({@link Type#keeps}). 서버는 넘치는 값을 거절하기도 하지만 말없이 반올림하거나
 *     물음표로 바꾸기도 한다.</li>
 * </ul>
 *
 * 변경 이력:
 * - 2026-12-27 최초 작성 (docs/chromite/data-compare.md)
 * - 2026-12-27 스크립트({@link SQLDataCompareScript}): 열이 받는 값과 쓸 수 있는 열, 리터럴, 일부 행만의 가림 확인
 */
abstract class SQLDataCompareDialect {

    /**
     * Characters or bytes of a value that is read; larger ones are compared by their size only.
     */
    static final int MAX_VALUE = 1_000_000;
    /**
     * Characters that one fetch of the driver may hold.
     */
    private static final long FETCH_SIZE = 16_000_000;
    static final int FETCH_ROWS = 1000;

    /**
     * How two values are compared.
     */
    enum Kind {
        /**
         * Exact numbers, by value.
         */
        NUMBER,
        DOUBLE,
        FLOAT,
        /**
         * Character by character, whatever length the columns take.
         */
        TEXT,
        BINARY,
        /**
         * By the text of the value, only between the same types.
         */
        SAME_TYPE
    }

    /**
     * @param name    as the user knows it, with its length
     * @param group   equal for the types whose texts are the same for the same value ({@link Kind#SAME_TYPE})
     * @param storage equal when the same value has the same size in both columns, null when that is not known
     * @param width   characters that a value takes at most, 0 when there is no small limit
     * @param masked  the values that this login gets are not those of the table
     * @param rule    equal when the columns take the same values and keep them as they are
     * @param keeps   whether a column of another rule keeps the value with this text as it is; false when that is not known
     */
    record Type(
        @NotNull String name,
        @NotNull Kind kind,
        @NotNull String group,
        @Nullable String storage,
        int width,
        boolean masked,
        @NotNull String rule,
        @NotNull Predicate<String> keeps
    ) {
        boolean isComparable(@NotNull Type other) {
            return kind == other.kind && (kind != Kind.SAME_TYPE || group.equals(other.group));
        }
    }

    /**
     * What a column takes from a script.
     *
     * @param required an INSERT without it fails: it takes no NULL, and the server has no value for it
     * @param inserted an INSERT may name it
     * @param updated  an UPDATE may name it
     */
    record Writing(boolean required, boolean inserted, boolean updated) {
    }

    enum State {
        NULL,
        /**
         * The text stands for exactly this value.
         */
        EXACT,
        /**
         * The server could not turn it into a text without losing something.
         */
        INEXACT,
        /**
         * Larger than {@link #MAX_VALUE}.
         */
        NOT_READ
    }

    /**
     * @param text null for NULL and for values that were not read
     * @param type SQLite: the type of the value, which the column does not decide; else empty
     */
    record Value(@NotNull State state, @Nullable String text, @NotNull String type, long size) {
        static final Value NULL = new Value(State.NULL, null, "", 0);
    }

    /**
     * An order that the server and this class produce alike.
     *
     * @param name       equal when the rows of two tables are in the same order
     * @param expression with the alias {@code t} before the column
     */
    record KeyOrder(@NotNull String name, @NotNull String expression, @NotNull Comparator<Value> comparator) {
    }

    private static final Pattern FRACTION = Pattern.compile("\\.(\\d+)");
    private static final Pattern ARGUMENT = Pattern.compile("\\((\\d+)");

    static final Comparator<String> CODE_POINTS = SQLDataCompareDialect::compareCodePoints;

    // Set by read
    SQLUndoTable table;
    Map<String, Type> types;

    @NotNull
    static SQLDataCompareDialect create(@NotNull String dialectId) throws DBException {
        return switch (dialectId) {
            case "sqlserver" -> new SQLDataCompareSQLServer();
            case "postgresql" -> new SQLDataComparePostgreSQL();
            case "oracle" -> new SQLDataCompareOracle();
            case "mysql" -> new SQLDataCompareMySQL();
            case "sqlite" -> new SQLDataCompareSQLite();
            default -> throw new SQLDataCompareRefusedException(ModelSQLMessages.model_sql_data_compare_refused_database);
        };
    }

    /**
     * What is run once in the session before anything is read.
     */
    @NotNull
    List<String> getSessionSettings() {
        return List.of();
    }

    /**
     * Right before the definition of a table is read: undoes what {@link #begin} did for the rows of the table before.
     */
    void beginCatalog(@NotNull Reader reader) throws DBException {
    }

    /**
     * Reads the types of the columns after the table was read.
     *
     * @param label the table as messages name it
     * @param notes gets what the user has to know about the result
     */
    abstract void read(@NotNull Reader reader, @NotNull String label, @NotNull Collection<String> notes) throws DBException;

    /**
     * Right before the rows are read: the transaction and settings that the queries of the catalog could not run with.
     */
    void begin(@NotNull DBCSession session, @NotNull Reader reader) throws DBException {
    }

    /**
     * @return null when the column can't be put in an order that is known here
     */
    @Nullable
    abstract KeyOrder getKeyOrder(@NotNull Column column);

    /**
     * Whether what the login got is the truth, checked after all rows were read.
     *
     * @param condition the WHERE of the rows read, with a blank before it, or empty for all
     * @return the columns whose values were masked
     */
    @NotNull
    List<Column> findMasked(@NotNull Reader reader, @NotNull List<Column> columns, @NotNull String condition) throws DBException {
        return List.of();
    }

    /**
     * Before the rows are read that {@link #findMasked} is asked about.
     *
     * @param columns the number of columns read
     */
    void beginRows(int columns) {
    }

    /**
     * What a script can write into the columns, by their names. Those that the server computes are left out.
     */
    @NotNull
    abstract Map<String, Writing> readWritings(@NotNull Reader reader) throws DBException;

    /**
     * Whether only {@link #findMasked} will tell if the login gets the true values.
     */
    boolean isMaskUnknown() {
        return false;
    }

    /**
     * Whether it can be known that the login gets the true values of the column.
     */
    boolean isProvable(@NotNull Column column) {
        return true;
    }

    /**
     * Every text that the server gave for a value, before {@link #findMasked}.
     *
     * @param index of the column among those read
     */
    void textRead(int index, @NotNull Column column, @Nullable String text) {
    }

    int getFetchRows(@NotNull DBCSession session, @NotNull Reader reader, @NotNull List<Column> columns) throws DBException {
        return FETCH_ROWS;
    }

    int getMaxExpressions() {
        return Integer.MAX_VALUE;
    }

    static int getFetchRows(long rowWidth) {
        return (int) Math.clamp(FETCH_SIZE / Math.max(1, rowWidth), 10, FETCH_ROWS);
    }

    @NotNull
    final Type getType(@NotNull Column column) {
        return types.get(column.name());
    }

    //////////////////////////////////////////////////////////////
    // Values

    /**
     * The expressions of a value: first its size, NULL for NULL and negative when the text is not exact, then the text.
     */
    @NotNull
    List<String> getExpressions(@NotNull Column column) {
        Codec codec = column.codec();
        String size = codec.size() == null ? "0" : codec.size();
        String text = codec.expressions().getFirst();
        StringBuilder state = new StringBuilder("CASE WHEN ").append(column.quotedName()).append(" IS NULL THEN NULL");
        if (codec.size() != null) {
            state.append(" WHEN ").append(size).append(" > ").append(MAX_VALUE).append(" THEN ").append(size);
            text = "CASE WHEN " + size + " <= " + MAX_VALUE + " THEN " + text + " END";
        }
        if (codec.expressions().size() > 1) {
            state.append(" WHEN (").append(codec.expressions().get(1)).append(") = 1 THEN ").append(size)
                .append(" ELSE -1 - (").append(size).append(")");
        } else {
            state.append(" ELSE ").append(size);
        }
        return List.of(state.append(" END").toString(), text);
    }

    /**
     * @param texts what {@link #getExpressions} gave
     */
    @NotNull
    Value getValue(@NotNull Column column, @NotNull String[] texts) {
        Value value = getValue(texts[0], texts[1], "");
        Kind kind = getType(column).kind();
        if (value.state() != State.EXACT || kind != Kind.DOUBLE && kind != Kind.FLOAT) {
            return value;
        }
        try {
            // As short as it can be: some servers write all the digits that they keep
            String number = kind == Kind.DOUBLE ? Double.toString(Double.parseDouble(value.text()))
                : Float.toString(Float.parseFloat(value.text()));
            return new Value(value.state(), number, value.type(), value.size());
        } catch (NumberFormatException e) {
            return value;
        }
    }

    /**
     * The value in a statement that writes this column. The text may be that of a column of another type, but of the same kind:
     * how it is written depends on the column that takes it.
     *
     * @param text as the server gave it
     * @param type of the value ({@link Value#type})
     * @param key  the value is compared with the column
     * @return null when it can't be written exactly
     */
    @Nullable
    final String write(@NotNull Column column, @NotNull String text, @NotNull String type, boolean key) {
        return SQLUndoText.isReadable(text) ? column.codec().writer().write(getCodecTexts(column, text, type), key) : null;
    }

    /**
     * What the expressions of the codec would give for an exact value.
     */
    @NotNull
    String[] getCodecTexts(@NotNull Column column, @NotNull String text, @NotNull String type) {
        return new String[]{text, "1"};
    }

    /**
     * Whether the column of the other table keeps the value.
     */
    static boolean isKept(@NotNull String text, @NotNull Type type, @NotNull Type other) {
        return type.rule().equals(other.rule()) || other.keeps().test(text);
    }

    static final Predicate<String> KEEPS_ALL = text -> true;
    static final Predicate<String> KEEPS_UNKNOWN = text -> false;

    /**
     * Servers round to the scale, and some cut to the range, without a word.
     */
    @NotNull
    static Predicate<String> keepsNumbers(@NotNull BigDecimal min, @NotNull BigDecimal max, int scale) {
        return text -> {
            try {
                BigDecimal number = new BigDecimal(text.trim());
                return number.compareTo(min) >= 0 && number.compareTo(max) <= 0
                    && (number.signum() == 0 || number.stripTrailingZeros().scale() <= scale);
            } catch (NumberFormatException e) {
                return false;
            }
        };
    }

    @NotNull
    static Predicate<String> keepsIntegers(int bits) {
        BigDecimal limit = BigDecimal.TWO.pow(bits - 1);
        return keepsNumbers(limit.negate(), limit.subtract(BigDecimal.ONE), 0);
    }

    @NotNull
    static Predicate<String> keepsDecimals(int precision, int scale) {
        BigDecimal limit = BigDecimal.TEN.pow(precision).subtract(BigDecimal.ONE).scaleByPowerOfTen(-scale);
        return keepsNumbers(limit.negate(), limit, scale);
    }

    /**
     * @param length  0 or less when there is no limit
     * @param bytes   the length is in bytes
     * @param unicode the column takes any character, not only those of ASCII
     */
    @NotNull
    static Predicate<String> keepsTexts(long length, boolean bytes, boolean unicode) {
        return text -> (unicode || SQLUndoText.isAscii(text))
            && (length <= 0 || (bytes ? text.getBytes(StandardCharsets.UTF_8).length : text.length()) <= length);
    }

    /**
     * Texts that end with a number of digits after the second.
     */
    @NotNull
    static Predicate<String> keepsFractions(int digits) {
        return text -> {
            Matcher matcher = FRACTION.matcher(text);
            return !matcher.find() || matcher.group(1).replaceFirst("0+$", "").length() <= digits;
        };
    }

    /**
     * The number between the parentheses of a type's name, else the other one.
     */
    static int getArgument(@NotNull String name, int other) {
        Matcher matcher = ARGUMENT.matcher(name);
        return matcher.find() ? Integer.parseInt(matcher.group(1)) : other;
    }

    @NotNull
    static Value getValue(@Nullable String state, @Nullable String text, @NotNull String type) {
        if (state == null) {
            return Value.NULL;
        }
        long size = new BigDecimal(state.trim()).longValue();
        if (size > MAX_VALUE) {
            return new Value(State.NOT_READ, null, type, size);
        }
        return size < 0 ? new Value(State.INEXACT, text, type, -1 - size) : new Value(text == null ? State.INEXACT : State.EXACT, text, type, size);
    }

    /**
     * @return null when it can't be told
     */
    @Nullable
    static Boolean isEqual(@NotNull Value value, @NotNull Type type, @NotNull Value other, @NotNull Type otherType) {
        if (value.state() == State.NULL || other.state() == State.NULL) {
            return value.state() == other.state();
        }
        if (value.state() == State.EXACT && other.state() == State.EXACT) {
            return value.type().equals(other.type()) && isEqual(type.kind(), value.text(), other.text());
        }
        // The same column type gives the same size and text for the same value
        if (type.storage() != null && type.storage().equals(otherType.storage())) {
            if (value.state() != other.state() || value.size() != other.size() || !value.type().equals(other.type())
                || value.text() != null && other.text() != null && !value.text().equals(other.text())) {
                return false;
            }
        }
        return null;
    }

    private static boolean isEqual(@NotNull Kind kind, @NotNull String text, @NotNull String other) {
        if (text.equals(other)) {
            return true;
        }
        try {
            return switch (kind) {
                case NUMBER -> new BigDecimal(text.trim()).compareTo(new BigDecimal(other.trim())) == 0;
                // Versions of a server write the same number with more or fewer digits. 0 and -0 are equal, as they are in SQL
                case DOUBLE -> Double.parseDouble(text) == Double.parseDouble(other);
                case FLOAT -> Float.parseFloat(text) == Float.parseFloat(other);
                default -> false;
            };
        } catch (NumberFormatException e) {
            // NaN and infinity of an exact number
            return false;
        }
    }

    //////////////////////////////////////////////////////////////
    // Orders

    /**
     * @throws NumberFormatException for NaN and infinity: the caller refuses the table
     */
    static int compareNumbers(@NotNull Value value, @NotNull Value other) {
        String text = value.text();
        String otherText = other.text();
        return isShortInteger(text) && isShortInteger(otherText)
            ? Long.compare(Long.parseLong(text), Long.parseLong(otherText))
            : new BigDecimal(text.trim()).compareTo(new BigDecimal(otherText.trim()));
    }

    private static boolean isShortInteger(@NotNull String text) {
        if (text.isEmpty() || text.length() > 18) {
            return false;
        }
        for (int i = text.charAt(0) == '-' && text.length() > 1 ? 1 : 0; i < text.length(); i++) {
            if (text.charAt(i) < '0' || text.charAt(i) > '9') {
                return false;
            }
        }
        return true;
    }

    // The order of UTF-8 bytes: that of UTF-16 has the characters beyond U+FFFF before some others
    private static int compareCodePoints(@NotNull String text, @NotNull String other) {
        int length = Math.min(text.length(), other.length());
        for (int i = 0; i < length; i++) {
            char c = text.charAt(i);
            char d = other.charAt(i);
            if (c != d) {
                return Character.isSurrogate(c) == Character.isSurrogate(d) ? Character.compare(c, d) : Character.isSurrogate(c) ? 1 : -1;
            }
        }
        return Integer.compare(text.length(), other.length());
    }

    @NotNull
    static KeyOrder orderNumber(@NotNull Column column) {
        return new KeyOrder("number", "t." + column.quotedName(), SQLDataCompareDialect::compareNumbers);
    }

    /**
     * @param name       of the order
     * @param expression with {@code %s} for the column
     */
    @NotNull
    static KeyOrder orderText(@NotNull String name, @NotNull String expression, @NotNull Column column, @NotNull Comparator<String> comparator) {
        return new KeyOrder(name, expression.formatted("t." + column.quotedName()), Comparator.comparing(Value::text, comparator));
    }

    //////////////////////////////////////////////////////////////
    // Session

    static void setAutoCommit(@NotNull DBCSession session, boolean autoCommit) throws DBException {
        DBCExecutionContext context = session.getExecutionContext();
        DBCTransactionManager transactions = DBUtils.getTransactionManager(context);
        if (transactions != null && transactions.isAutoCommit() != autoCommit) {
            transactions.setAutoCommit(session.getProgressMonitor(), autoCommit);
        }
    }

    @NotNull
    static SQLDataCompareRefusedException refuse(@NotNull String message, @NotNull Object... values) {
        // Without values a quote in the message stands for itself
        return new SQLDataCompareRefusedException(values.length == 0 ? message : NLS.bind(message, values));
    }

    @NotNull
    static String getLength(@NotNull String type, @Nullable Object length) {
        return length == null ? type : type + "(" + length + ")";
    }

    static boolean isAny(@NotNull String type, @NotNull String... names) {
        return Set.of(names).contains(type);
    }

    @NotNull
    static <T> List<T> join(@NotNull List<T> first, @NotNull List<T> second) {
        List<T> all = new ArrayList<>(first);
        all.addAll(second);
        return all;
    }
}
