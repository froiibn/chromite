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
package com.seizia.chromite.ext.postgresql.model.jdbc;

import com.seizia.chromite.Log;
import com.seizia.chromite.ext.postgresql.model.PostgreDataSource;
import com.seizia.chromite.model.DBUtils;
import com.seizia.chromite.model.exec.DBCException;
import com.seizia.chromite.model.exec.DBCSession;
import com.seizia.chromite.model.exec.DBCTransactionManager;
import com.seizia.chromite.model.exec.SessionSavepoints;
import com.seizia.chromite.model.exec.jdbc.JDBCTransactionStart;
import com.seizia.chromite.model.impl.data.formatters.DateTimeDataFormatter;
import com.seizia.chromite.model.runtime.DBRBlockingObject;
import com.seizia.chromite.model.runtime.DBRProgressMonitor;
import org.jkiss.code.NotNull;
import org.jkiss.code.Nullable;
import org.jkiss.dbeaver.DBException;
import org.jkiss.utils.CommonUtils;

import java.sql.Connection;
import java.sql.ParameterMetaData;
import java.sql.PreparedStatement;
import java.sql.SQLException;
import java.sql.Statement;
import java.sql.Types;
import java.time.temporal.Temporal;
import java.util.Arrays;
import java.util.List;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Types of the bound parameters of a PostgreSQL statement, where the server can't work with the driver's.
 *
 * 설계:
 * <ul>
 *     <li>PostgreSQL은 {@code ?}마다 형식을 알아야 한다. 드라이버는 글자를 varchar로, 날짜를 형식 없이 보낸다. 그래서 {@code id = :id}에 글자(선택
 *     목록·조회 목록·정의 없는 매개변수)를 주면 "integer = character varying"으로, {@code :d IS NULL}이나 {@code :ts + interval '1 day'}처럼
 *     옆에서 형식을 알 수 없는 날짜는 "could not determine data type"이나 다른 형식으로 읽혀 실패했다.</li>
 *     <li>모든 글자를 형식 없이, 모든 날짜를 형식과 함께 보내는 고정 규칙은 쓰지 않는다. 지금 되는 것이 깨진다: 형식 없는 글자는
 *     {@code concat(:x)}와 {@code :x IS NULL}을, 형식 있는 날짜는 {@code to_date(:d, '…')}와 time 열 비교를 못 하게 하고, date 열과 비교한 날짜와
 *     시각의 결과를 바꾼다.</li>
 *     <li>그래서 드라이버의 바인딩 그대로 서버에 문장을 해석시켜 보고(Describe, 실행하지 않음), 거절할 때만 바꿔 다시 물어본다: 글자는 형식 없이
 *     (따옴표 친 리터럴과 같음), 날짜는 date·timestamp로. 서버가 받는 첫 조합으로 실행하고, 없으면 드라이버의 바인딩으로 두어 서버의 오류가 그대로
 *     보인다. 받아들인 문장도 날짜 자리를 날짜가 아닌 형식(interval, integer)으로 읽었으면 날짜에 형식을 준다.</li>
 *     <li>열린 트랜잭션에서는 거절된 해석이 트랜잭션을 못 쓰게 만들므로 세이브포인트 안에서 묻고 되돌린다. 이미 못 쓰게 된 트랜잭션과,
 *     저장점이 없는 서버(Materialize, RisingWave)의 열린 트랜잭션에서는 묻지 않는다.
 *     트랜잭션이 없으면 묻는 것이 트랜잭션을 시작하지 않는다. 상태는 pgjdbc만 말해 주므로 다른 드라이버(Redshift 등)는 전처럼 둔다.</li>
 *     <li>해석은 테이블 잠금을 기다릴 수 있어 실행처럼 취소된다.</li>
 *     <li>쿼리 창과 에이전트의 Query Library 도구가 같은 규칙을 쓰도록 PostgreSQL 모델 번들에 둔다. 매개변수 형식은 화면의 형식이 아니라 규칙에
 *     필요한 {@link Kind}로 받고, 드라이버의 바인딩은 부르는 쪽의 것({@link DriverBinding})을 그대로 쓴다.</li>
 * </ul>
 *
 * 변경 이력:
 * - 2026-12-26 최초 작성(앱 변경 728, docs/chromite/swing-query-library.md "PostgreSQL의 매개변수 형식")
 * - 2026-12-26 Swing 번들에서 옮김: 에이전트의 runLibraryQuery가 앱에서 도는 쿼리를 "integer = character varying"으로 거절당했다
 *   (작업 743, docs/chromite/ai-agent.md "Query Library 매개변수")
 * - 2026-12-27 저장점이 없는 서버의 열린 트랜잭션에서는 묻지 않음. 저장점 문장의 실패가 트랜잭션을 중단시켰다
 *   (작업 764, docs/chromite/transactions.md "저장점이 없는 서버")
 * - 2026-12-27 묻는 동안 연결을 쥠. 거절된 해석을 되돌리면 그 사이 같은 세션에서 실행된 사용자의 문장도 말없이 되돌아갔다
 *   (작업 799, docs/chromite/transactions.md "앱의 저장점과 그 사이의 문장")
 * - 2026-12-28 {@code java.util.Date}에 없는 날짜와 시각도 받음({@link #bindDate}) (작업 1008, docs/chromite/missing-times.md)
 * - 2026-12-28 형식을 붙여 다시 묶는 기원전 날짜가 서기 날짜가 되지 않음 (작업 1035, docs/chromite/bc-dates.md "쿼리 매개변수")
 * - 2026-12-28 {@link #bindDate}가 9999년 뒤의 연도를 서버가 읽는 글로 보냄 (작업 1042, docs/chromite/bc-dates.md "9999년 뒤의 연도")
 * - 2026-12-29 묻기 전에 {@link JDBCTransactionStart}를 지움: 문장의 층을 거치지 않고 서버가 글을 해석함 (작업 1139,
 *   docs/chromite/transactions.md "첫 질의 전의 트랜잭션")
 */
public final class PostgreParameterTypes {

    /**
     * What the rule needs to know of a parameter's type.
     */
    public enum Kind {
        TEXT,
        DATE,
        DATETIME,
        /** Bound with a type the server can work with: never changed. */
        OTHER
    }

    /**
     * Binds a value as the caller did before {@link #adjust}.
     */
    @FunctionalInterface
    public interface DriverBinding {
        /**
         * @param index index of the parameter, from 0
         */
        void bind(@NotNull PreparedStatement statement, int index) throws SQLException;
    }

    private static final Log log = Log.getLog(PostgreParameterTypes.class);

    private static final String STATE_INDETERMINATE_TYPE = "42P18"; //$NON-NLS-1$
    private static final String STATE_CANCELED = "57014"; //$NON-NLS-1$
    // No such operator or function, ambiguous function, different types, no cast
    private static final Set<String> STATES_WRONG_TYPE = Set.of("42883", "42725", "42804", "42846"); //$NON-NLS-1$ //$NON-NLS-2$ //$NON-NLS-3$ //$NON-NLS-4$
    // What a date sent without a type can be read as
    private static final Set<String> DATE_TYPES = Set.of(
        "date", "timestamp", "timestamptz", "time", "timetz", "text", "varchar", "bpchar", "name"); //$NON-NLS-1$ //$NON-NLS-2$ //$NON-NLS-3$ //$NON-NLS-4$ //$NON-NLS-5$ //$NON-NLS-6$ //$NON-NLS-7$ //$NON-NLS-8$ //$NON-NLS-9$
    private static final Pattern PARAMETER_NUMBER = Pattern.compile("\\$(\\d+)"); //$NON-NLS-1$
    private static final String SAVEPOINT = "chromite_parameter_types"; //$NON-NLS-1$

    private enum Binding {
        /** As the driver binds the value: text as varchar, a date without a type. */
        DRIVER,
        /** Text without a type: the server finds it, as for a quoted literal. */
        UNTYPED,
        /** A date as date or timestamp. */
        TYPED,
        /** Text whose type the server can't find: varchar again. */
        VARCHAR
    }

    private final PreparedStatement statement;
    private final List<Object> values;
    private final List<Kind> kinds;
    private final DriverBinding driverBinding;
    private final Binding[] bindings;
    private final boolean inTransaction;

    private PostgreParameterTypes(
        @NotNull PreparedStatement statement,
        @NotNull List<Object> values,
        @NotNull List<Kind> kinds,
        @NotNull DriverBinding driverBinding,
        boolean inTransaction
    ) {
        this.statement = statement;
        this.values = values;
        this.kinds = kinds;
        this.driverBinding = driverBinding;
        this.inTransaction = inTransaction;
        this.bindings = new Binding[values.size()];
        Arrays.fill(bindings, Binding.DRIVER);
    }

    /**
     * Binds the values of a PostgreSQL statement again where the server does not accept the driver's types. Other
     * statements stay as they are. Job thread.
     *
     * @param session       the session the statement runs in
     * @param statement     the driver's statement with the values bound
     * @param values        the bound values; dates as {@link java.sql.Date} or {@link java.sql.Timestamp}, or as a LocalDate or
     *                      LocalDateTime where java.util.Date does not have them ({@link #bindDate})
     * @param driverBinding binds a value again as it is bound now
     * @throws SQLException the user canceled
     */
    public static void adjust(
        @NotNull DBCSession session,
        @NotNull PreparedStatement statement,
        @NotNull List<Object> values,
        @NotNull List<Kind> kinds,
        @NotNull DriverBinding driverBinding
    ) throws SQLException {
        DBCTransactionManager txnManager = DBUtils.getTransactionManager(session.getExecutionContext());
        if (kinds.stream().allMatch(kind -> kind == Kind.OTHER) || !(session.getDataSource() instanceof PostgreDataSource)
            || txnManager == null) {
            return;
        }
        try (DBCTransactionManager.ConnectionHold hold = txnManager.holdConnection(session)) {
            adjustHeld(session, statement, values, kinds, driverBinding);
        } catch (DBCException e) {
            throw new SQLException(e.getMessage(), e);
        }
    }

    /**
     * Binds a LocalDate or a LocalDateTime without a type, as the driver binds the java.sql values.
     *
     * @param index index of the parameter, from 0
     */
    public static void bindDate(@NotNull PreparedStatement statement, int index, @NotNull Temporal value) throws SQLException {
        String text = value.toString();
        // The server takes the plus of a year after 9999 for the start of an offset
        statement.setObject(index + 1, text.startsWith("+") ? text.substring(1) : text, Types.OTHER); //$NON-NLS-1$
    }

    private static void adjustHeld(
        @NotNull DBCSession session,
        @NotNull PreparedStatement statement,
        @NotNull List<Object> values,
        @NotNull List<Kind> kinds,
        @NotNull DriverBinding driverBinding
    ) throws SQLException {
        Connection connection = statement.getConnection();
        String state;
        try {
            state = CommonUtils.toString(connection.getClass().getMethod("getTransactionState").invoke(connection)); //$NON-NLS-1$
        } catch (ReflectiveOperationException | RuntimeException e) {
            log.debug("Not pgjdbc: parameters stay as the driver binds them"); //$NON-NLS-1$
            return;
        }
        boolean inTransaction = "OPEN".equals(state); //$NON-NLS-1$
        if ("FAILED".equals(state) || inTransaction && !SessionSavepoints.isSupported(session.getDataSource())) { //$NON-NLS-1$
            return;
        }
        DBRProgressMonitor monitor = session.getProgressMonitor();
        monitor.startBlock(new CancelQuery(connection), null);
        try {
            // The server takes the transaction's snapshot to read the statement
            JDBCTransactionStart.forget(connection);
            new PostgreParameterTypes(statement, values, kinds, driverBinding, inTransaction).choose();
        } finally {
            monitor.endBlock();
        }
    }

    private void choose() throws SQLException {
        boolean textOpened = false;
        boolean datesTyped = false;
        // Every round changes a parameter that no later round changes back to what it was: it ends
        while (true) {
            SQLException error = describe();
            if (error == null) {
                return;
            }
            String state = CommonUtils.notEmpty(error.getSQLState());
            if (state.equals(STATE_CANCELED)) {
                throw error;
            }
            if (state.equals(STATE_INDETERMINATE_TYPE) && typeParameter(error)) {
                continue;
            }
            if (STATES_WRONG_TYPE.contains(state)) {
                if (!textOpened) {
                    textOpened = true;
                    if (changeAll(true)) {
                        continue;
                    }
                }
                if (!datesTyped) {
                    datesTyped = true;
                    if (changeAll(false)) {
                        continue;
                    }
                }
            }
            // The statement itself is wrong: it runs as the driver binds it and fails with the server's error
            for (int i = 0; i < bindings.length; i++) {
                change(i, Binding.DRIVER);
            }
            return;
        }
    }

    /**
     * Asks the server for the parameter types.
     *
     * @return the server's error, or null if the statement can run
     */
    @Nullable
    private SQLException describe() throws SQLException {
        while (true) {
            boolean changed = false;
            if (inTransaction) {
                execute("SAVEPOINT " + SAVEPOINT); //$NON-NLS-1$
            }
            try {
                ParameterMetaData metaData = statement.getParameterMetaData();
                for (int i = 0; i < bindings.length; i++) {
                    if (bindings[i] == Binding.DRIVER && isDate(kinds.get(i)) && !DATE_TYPES.contains(metaData.getParameterTypeName(i + 1))) {
                        // "? + interval", "? + 1": read as another interval or number, and the date's text is not one
                        change(i, Binding.TYPED);
                        changed = true;
                    }
                }
            } catch (SQLException e) {
                if (inTransaction) {
                    execute("ROLLBACK TO SAVEPOINT " + SAVEPOINT); //$NON-NLS-1$
                    execute("RELEASE SAVEPOINT " + SAVEPOINT); //$NON-NLS-1$
                }
                return e;
            }
            if (inTransaction) {
                execute("RELEASE SAVEPOINT " + SAVEPOINT); //$NON-NLS-1$
            }
            if (!changed) {
                return null;
            }
        }
    }

    /**
     * Gives the parameter that the server found no type for its own one.
     *
     * @return false if it has it already
     */
    private boolean typeParameter(@NotNull SQLException error) throws SQLException {
        Matcher matcher = PARAMETER_NUMBER.matcher(CommonUtils.notEmpty(error.getMessage()));
        int index = matcher.find() ? CommonUtils.toInt(matcher.group(1)) - 1 : -1;
        if (index < 0 || index >= bindings.length) {
            return false;
        }
        if (isDate(kinds.get(index)) && bindings[index] == Binding.DRIVER) {
            change(index, Binding.TYPED);
            return true;
        }
        if (bindings[index] == Binding.UNTYPED) {
            change(index, Binding.VARCHAR);
            return true;
        }
        return false;
    }

    /**
     * Sends all text without a type, or all dates with theirs.
     *
     * @return false if there was nothing to change
     */
    private boolean changeAll(boolean text) throws SQLException {
        boolean changed = false;
        for (int i = 0; i < bindings.length; i++) {
            if (bindings[i] == Binding.DRIVER && (text ? kinds.get(i) == Kind.TEXT : isDate(kinds.get(i)))) {
                change(i, text ? Binding.UNTYPED : Binding.TYPED);
                changed = true;
            }
        }
        return changed;
    }

    private void change(int index, @NotNull Binding binding) throws SQLException {
        if (bindings[index] == binding) {
            return;
        }
        bindings[index] = binding;
        Object value = values.get(index);
        switch (binding) {
            case DRIVER, VARCHAR -> driverBinding.bind(statement, index);
            case UNTYPED -> {
                // For a null too: pgjdbc keeps the type a parameter has when it gets a null without a type
                statement.setObject(index + 1, CommonUtils.notNull(value, ""), Types.OTHER); //$NON-NLS-1$
                if (value == null) {
                    statement.setNull(index + 1, Types.OTHER);
                }
            }
            case TYPED -> {
                // The java.time values are the ones that pgjdbc sends with a type
                if (value == null) {
                    boolean date = kinds.get(index) == Kind.DATE;
                    statement.setNull(index + 1, date ? Types.DATE : Types.TIMESTAMP, date ? "date" : "timestamp"); //$NON-NLS-1$ //$NON-NLS-2$
                } else {
                    statement.setObject(index + 1, switch (value) {
                        case java.sql.Timestamp timestamp -> DateTimeDataFormatter.toLocalDateTime(timestamp);
                        case java.sql.Date date -> DateTimeDataFormatter.toLocalDateTime(date).toLocalDate();
                        default -> value;
                    });
                }
            }
        }
    }

    private void execute(@NotNull String sql) throws SQLException {
        try (Statement control = statement.getConnection().createStatement()) {
            control.execute(sql);
        }
    }

    private static boolean isDate(@NotNull Kind kind) {
        return kind == Kind.DATE || kind == Kind.DATETIME;
    }

    /**
     * Cancels the question to the server: the statement's own cancel works only while it executes.
     */
    private record CancelQuery(@NotNull Connection connection) implements DBRBlockingObject {
        @Override
        public void cancelBlock(@NotNull DBRProgressMonitor monitor, @Nullable Thread blockThread) throws DBException {
            try {
                connection.getClass().getMethod("cancelQuery").invoke(connection); //$NON-NLS-1$
            } catch (ReflectiveOperationException e) {
                throw new DBException("Can't cancel the query", e); //$NON-NLS-1$
            }
        }
    }
}
