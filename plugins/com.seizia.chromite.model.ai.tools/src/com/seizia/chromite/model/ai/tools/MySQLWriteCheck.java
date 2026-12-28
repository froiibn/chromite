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
package com.seizia.chromite.model.ai.tools;

import org.jkiss.code.NotNull;
import org.jkiss.code.Nullable;
import org.jkiss.dbeaver.DBException;
import com.seizia.chromite.Log;
import com.seizia.chromite.model.DBPDataSource;
import com.seizia.chromite.model.DBUtils;
import com.seizia.chromite.model.exec.DBCSavepoint;
import com.seizia.chromite.model.exec.DBCTransactionManager;
import com.seizia.chromite.model.exec.SessionSavepoints;
import com.seizia.chromite.model.runtime.VoidProgressMonitor;
import org.jkiss.utils.CommonUtils;

import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Finds the values that MySQL and MariaDB stored otherwise than the row tools gave them, and takes the call's rows back.
 *
 * 설계: strict가 아닌 sql_mode에서 서버는 들어가지 않는 값을 자르거나 가까운 값으로 바꿔 저장하고 성공이라고 답한다. 바꾼 것은 경고로만 알 수 있으므로
 * 문장마다 {@code SHOW WARNINGS}를 읽는다. 사용자의 sql_mode는 바꾸지 않는다. JDBC의 {@code getWarnings()}를 쓰지 않는 까닭: 경고의 단계가 없어
 * 소수 자리의 반올림(Note)과 잃은 값(Warning)의 번호가 같다. 배치에서는 MySQL이 마지막 행의 경고만 보이므로 여러 행을 한 INSERT로 보낸다: 한
 * 행씩 보내면 왕복이 행마다 든다. strict 모드라도 STRICT_TRANS_TABLES뿐이면 트랜잭션이 없는 엔진은 둘째 행부터 값을 바꾸므로 엔진도 본다.
 * 서버가 행을 이미 저장한 뒤에 아는 것이라, 열린 트랜잭션에서는 호출의 저장점까지 롤백한다. 그 사이 사용자의 문장이 함께 되돌아가지 않게 연결을 쥔다.
 *
 * 변경 이력:
 * - 2026-12-28 최초 작성 (작업 1067, docs/chromite/ai-agent.md "서버가 바꿔 저장한 값")
 */
final class MySQLWriteCheck implements AutoCloseable {

    private static final Log log = Log.getLog(MySQLWriteCheck.class);

    private static final int MAX_ROWS = 100;
    private static final int MAX_STATEMENT_SIZE = 4_000_000;
    // The number of parameters in the protocol of a statement prepared by the server has two bytes
    private static final int MAX_PARAMETERS = 0xFFFF;
    private static final int MAX_NAMED = 5;
    private static final String LEVEL_NOTE = "Note";
    // NULL for a NOT NULL column (1048, 1263), out of range (1264), truncated (1265, 1406), incorrect value (1292, 1366, 1411).
    // Not 1364, a column that was not given: that is no value of the call
    private static final Set<Integer> CHANGED_VALUE = Set.of(1048, 1263, 1264, 1265, 1292, 1366, 1406, 1411);
    // The message is in the language of the server (lc_messages)
    private static final Pattern ROW = Pattern.compile(" at row (\\d+)$");

    private final Connection connection;
    private final AgentSql.Runner runner;
    private final String table;
    private final String modeName;
    private final int maxErrorCount;
    private final int rowsPerStatement;
    private final long maxStatementSize;
    @Nullable
    private final String engine;
    // null: the server does not tell it, as for a view and a temporary table
    @Nullable
    private final Boolean transactional;
    @Nullable
    private DBCTransactionManager.ConnectionHold hold;
    @Nullable
    private DBCSavepoint savepoint;

    private MySQLWriteCheck(
        @NotNull Connection connection,
        @NotNull AgentSql.Runner runner,
        @NotNull String table,
        @NotNull String mode,
        int maxErrorCount,
        int noteColumns,
        long maxPacketSize,
        @Nullable String engine,
        @Nullable Boolean transactional
    ) {
        this.connection = connection;
        this.runner = runner;
        this.table = table;
        this.modeName = mode;
        this.maxErrorCount = maxErrorCount;
        // The server keeps the first warnings only: the notes of a statement must not hide a lost value
        this.rowsPerStatement = noteColumns == 0 ? MAX_ROWS : Math.clamp(maxErrorCount / noteColumns, 1, MAX_ROWS);
        this.maxStatementSize = Math.min(maxPacketSize / 2, MAX_STATEMENT_SIZE);
        this.engine = engine;
        this.transactional = transactional;
    }

    /**
     * Before the first statement that writes values of the call.
     *
     * @param noteColumns the columns for which the server may give a note for each row: it rounds decimals to the scale
     * @return null where the server refuses every value that does not fit
     */
    @Nullable
    static MySQLWriteCheck begin(
        @NotNull Connection connection,
        @NotNull AgentSql.Runner runner,
        @NotNull DBPDataSource dataSource,
        @NotNull AgentNames.QName table,
        @NotNull AgentValues.TableColumns columns,
        int noteColumns
    ) throws SQLException {
        if (columns.types().values().stream().allMatch(type -> type.mysqlType() == null)) {
            return null;
        }
        MySQLWriteCheck check;
        try (PreparedStatement statement = connection.prepareStatement(
            "SELECT @@sql_mode, @@max_error_count, t.ENGINE, e.TRANSACTIONS, @@max_allowed_packet FROM (SELECT 1 AS one) o " +
                "LEFT JOIN information_schema.TABLES t ON t.TABLE_SCHEMA = ? AND t.TABLE_NAME = ? " +
                "LEFT JOIN information_schema.ENGINES e ON e.ENGINE = t.ENGINE")
        ) {
            statement.setString(1, table.catalog() != null ? table.catalog() : connection.getCatalog());
            statement.setString(2, table.name());
            try (ResultSet rs = statement.executeQuery()) {
                rs.next();
                String mode = CommonUtils.notEmpty(rs.getString(1));
                String transactions = rs.getString(4);
                Boolean transactional = transactions == null ? null : (Boolean) transactions.equalsIgnoreCase("YES");
                List<String> modes = List.of(mode.toUpperCase(Locale.ROOT).split(","));
                if (modes.contains("STRICT_ALL_TABLES") ||
                    modes.contains("STRICT_TRANS_TABLES") && Boolean.TRUE.equals(transactional)
                ) {
                    return null;
                }
                check = new MySQLWriteCheck(
                    connection, runner, table.display(), mode, rs.getInt(2), noteColumns, rs.getLong(5), rs.getString(3), transactional);
            }
        } catch (SQLException e) {
            // A server that only speaks the protocol of MySQL
            log.debug("Can't read how the server stores values that do not fit", e);
            return null;
        }
        if (!connection.getAutoCommit() || AgentSql.isTransactionOpen(dataSource, connection)) {
            check.setSavepoint();
        }
        return check;
    }

    int getRowsPerStatement(int columnCount) {
        return Math.clamp(MAX_PARAMETERS / columnCount, 1, rowsPerStatement);
    }

    /**
     * @return bytes that several rows of one statement may take together, half of what the server accepts
     */
    long getMaxStatementSize() {
        return maxStatementSize;
    }

    private void setSavepoint() throws SQLException {
        DBCTransactionManager txnManager = DBUtils.getTransactionManager(runner.getSession().getExecutionContext());
        if (txnManager == null) {
            return;
        }
        try {
            hold = txnManager.holdConnection(runner.getSession());
        } catch (DBException e) {
            throw new SQLException(e.getMessage(), e);
        }
        try {
            savepoint = SessionSavepoints.set(new VoidProgressMonitor(), runner.getSession().getExecutionContext());
        } catch (DBException e) {
            log.debug("Can't set a savepoint before the rows of an agent call", e);
            hold.close();
            hold = null;
        }
    }

    /**
     * After each statement, before another one of the session: the server forgets the warnings then.
     *
     * @param firstRow number of the statement's first row in the call, from 1
     * @param lastRow  number of its last row
     * @throws AgentSql.PartialResultException the server stored another value than the given one; the rows are taken back if they can be
     */
    void check(int firstRow, int lastRow) throws SQLException {
        List<String> changes = new ArrayList<>();
        int changeCount = 0;
        int shown = 0;
        long count = 0;
        try (Statement statement = connection.createStatement()) {
            try (ResultSet rs = statement.executeQuery("SHOW WARNINGS")) {
                while (rs.next()) {
                    shown++;
                    if (!LEVEL_NOTE.equalsIgnoreCase(rs.getString(1)) && CHANGED_VALUE.contains(rs.getInt(2)) &&
                        changeCount++ < MAX_NAMED
                    ) {
                        changes.add(describe(rs.getString(3), firstRow, lastRow));
                    }
                }
            }
            if (changeCount == 0 && shown >= maxErrorCount) {
                try (ResultSet rs = statement.executeQuery("SELECT @@warning_count")) {
                    rs.next();
                    count = rs.getLong(1);
                }
            }
        }
        String message;
        if (changeCount > 0) {
            message = "The server changed values that do not fit their columns, and gave only warnings, because its sql_mode ('" + modeName +
                "') does not refuse them for this table. " + String.join("; ", changes) +
                (changeCount > MAX_NAMED ? "; and " + (changeCount - MAX_NAMED) + " more" : "") + ".";
        } else if (count > shown) {
            message = "The server gave " + count + " warnings for " + rows(firstRow, lastRow) + " and shows only " + shown +
                " of them (max_error_count), so it is not known whether it stored the values as given.";
        } else {
            return;
        }
        boolean undone = undo();
        throw new AgentSql.PartialResultException(message, new SQLException(message),
            new AgentSql.WrittenRows(table, rows(1, lastRow), engine, transactional, undone));
    }

    // A trigger's statement counts its own rows, so the server's words stay beside the number of the call's row
    @NotNull
    private static String describe(@Nullable String text, int firstRow, int lastRow) {
        String warning = CommonUtils.notEmpty(text);
        Matcher matcher = ROW.matcher(warning);
        int row = firstRow == lastRow ? firstRow : matcher.find() ? firstRow - 1 + CommonUtils.toInt(matcher.group(1)) : 0;
        if (row < firstRow || row > lastRow) {
            return "In " + rows(firstRow, lastRow) + ": " + warning;
        }
        return "Row " + row + ": " + warning + (firstRow == 1 || firstRow == lastRow ? "" : " of the statement that began with row " + firstRow);
    }

    @NotNull
    private static String rows(int first, int last) {
        return first == last ? "row " + first : "rows " + first + " to " + last;
    }

    private boolean undo() {
        if (savepoint == null) {
            return false;
        }
        try {
            SessionSavepoints.rollback(runner.getSession(), savepoint);
            return true;
        } catch (DBException e) {
            log.debug("Can't take back the rows of an agent call", e);
            return false;
        }
    }

    @Override
    public void close() {
        if (savepoint != null) {
            try {
                SessionSavepoints.release(new VoidProgressMonitor(), savepoint);
            } catch (DBException e) {
                // The transaction may have ended with an error
                log.debug("Can't release the savepoint of an agent call: " + e.getMessage());
            }
        }
        if (hold != null) {
            hold.close();
        }
    }
}
