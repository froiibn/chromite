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
import java.util.ArrayList;
import java.util.Collection;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.Set;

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
 * </ul>
 *
 * 변경 이력:
 * - 2026-12-27 최초 작성 (docs/chromite/data-compare.md)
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
     */
    record Type(
        @NotNull String name,
        @NotNull Kind kind,
        @NotNull String group,
        @Nullable String storage,
        int width,
        boolean masked
    ) {
        boolean isComparable(@NotNull Type other) {
            return kind == other.kind && (kind != Kind.SAME_TYPE || group.equals(other.group));
        }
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
     * What is run in the session before anything is read.
     */
    @NotNull
    List<String> getSessionSettings() {
        return List.of();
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
     * @return the columns whose values were masked
     */
    @NotNull
    List<Column> findMasked(@NotNull Reader reader, @NotNull List<Column> columns) throws DBException {
        return List.of();
    }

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
