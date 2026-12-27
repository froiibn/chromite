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
package com.seizia.chromite.model.admin.performance;

import com.seizia.chromite.Log;
import com.seizia.chromite.ext.mssql.model.SQLServerDataSource;
import com.seizia.chromite.ext.mysql.model.MySQLDataSource;
import com.seizia.chromite.ext.oracle.model.OracleDataSource;
import com.seizia.chromite.ext.postgresql.model.PostgreDataSource;
import com.seizia.chromite.ext.postgresql.model.impls.PostgreServerPostgreSQL;
import com.seizia.chromite.model.DBPDataSource;
import com.seizia.chromite.model.admin.AdminGrid;
import com.seizia.chromite.model.admin.AdminSql;
import com.seizia.chromite.model.admin.ServerAdminProfile;
import com.seizia.chromite.model.admin.indexes.IndexCatalog;
import com.seizia.chromite.model.admin.locks.DBAServerLock;
import com.seizia.chromite.model.admin.mssql.SQLServerPerformanceDialect;
import com.seizia.chromite.model.admin.mysql.MySQLPerformanceDialect;
import com.seizia.chromite.model.admin.oracle.OraclePerformanceDialect;
import com.seizia.chromite.model.admin.postgresql.PostgrePerformanceDialect;
import com.seizia.chromite.model.admin.space.SpaceColumn;
import com.seizia.chromite.model.exec.SessionStatementGuard;
import com.seizia.chromite.model.exec.jdbc.JDBCPreparedStatement;
import com.seizia.chromite.model.exec.jdbc.JDBCResultSet;
import com.seizia.chromite.model.exec.jdbc.JDBCSession;
import com.seizia.chromite.model.runtime.DBRProgressMonitor;
import com.seizia.chromite.utils.GeneralUtils;
import org.eclipse.osgi.util.NLS;
import org.jkiss.code.NotNull;
import org.jkiss.code.Nullable;
import org.jkiss.dbeaver.DBException;

import java.sql.SQLException;
import java.util.ArrayList;
import java.util.List;
import java.util.function.UnaryOperator;

/**
 * The performance report of a server, one subclass per database.
 *
 * 설계:
 * <ul>
 *     <li>읽기 전용이고 확인마다 따로 실패한다. 하나를 읽지 못해도 나머지는 보이고, 읽지 못한 것은 "확인하지 못함"과 이유로 남는다.</li>
 *     <li>확인마다 {@link SessionStatementGuard}로 지킨다. 사용자의 세션에서 읽는 연결("단일 연결")의 PostgreSQL에서는 실패한 확인 하나가 트랜잭션 전체와
 *     나머지 확인을 못 쓰게 만든다.</li>
 *     <li>질의마다 {@link #QUERY_SECONDS}초에 끊는다. 느린 서버를 보려고 연 화면이 그 서버에 오래 걸리는 질의를 더하지 않게 한다.</li>
 *     <li>Oracle은 Diagnostics·Tuning Pack이 필요한 뷰(AWR, ASH, SQL Monitor)를 읽지 않는다.</li>
 *     <li>값만 다른 문장은 하나로 묶는다. PostgreSQL과 MySQL은 서버가 그렇게 세고, SQL Server는 {@code query_hash}, Oracle은
 *     {@code FORCE_MATCHING_SIGNATURE}로 묶는다. 묶지 않으면 값을 글에 넣어 수천 번 보낸 싼 문장이 목록에 나타나지 않는다.</li>
 *     <li>이 화면이 보낸 질의는 문장에 든 시스템 뷰의 이름({@link #getOwnMarks})으로 뺀다. 인덱스가 많은 데이터베이스에서는 그것이 목록의 맨 위에 온다.</li>
 *     <li>인덱스 목록은 어느 서버나 {@link IndexFindings}가 만든다. 방언은 카운터의 원천이 켜져 있는지와 언제부터 센 것인지만 안다.</li>
 * </ul>
 *
 * 변경 이력:
 * - 2026-12-27 최초 작성 (작업 898, docs/chromite/performance-report.md)
 * - 2026-12-27 인덱스와 전체 읽기, 문장 앞의 매개 변수 목록을 열에서 뺌 (작업 898)
 */
public abstract class PerformanceDialect {

    private static final Log log = Log.getLog(PerformanceDialect.class);

    protected static final int QUERY_SECONDS = 10;
    /**
     * Rows read above the limit, for the statements of this report that are left out.
     */
    protected static final int OWN_STATEMENTS = 50;
    /**
     * A longer text is cut, and then can't be opened as a script.
     */
    protected static final int MAX_TEXT = 100_000;
    /**
     * Full scans of smaller tables cost little, and an index would not change that.
     */
    protected static final int LARGE_TABLE_ROWS = 10_000;

    /**
     * Part of a check that may fail.
     */
    @FunctionalInterface
    protected interface Reading {
        void read(@NotNull PerformanceFindings findings) throws DBException, SQLException;
    }

    /**
     * @return null if the database is not supported
     */
    @Nullable
    public static PerformanceDialect forDataSource(@NotNull DBPDataSource dataSource) {
        if (dataSource instanceof SQLServerDataSource sqlServer && sqlServer.supportsDatabaseFiles()) {
            // Not Azure SQL Database and the like: other rights for the same views
            return new SQLServerPerformanceDialect(sqlServer);
        }
        if (dataSource instanceof PostgreDataSource postgre && postgre.getServerType() instanceof PostgreServerPostgreSQL
            && postgre.isServerVersionAtLeast(9, 6)) {
            return new PostgrePerformanceDialect();
        }
        if (dataSource instanceof MySQLDataSource mysql) {
            return new MySQLPerformanceDialect(mysql);
        }
        if (dataSource instanceof OracleDataSource oracle && oracle.isAtLeastV10()) {
            return new OraclePerformanceDialect(oracle);
        }
        return null;
    }

    @NotNull
    public abstract List<StatementOrder> getOrders();

    /**
     * What {@link PerformanceReport#databases} are, for the label of the choice.
     */
    @NotNull
    public String getScopeLabel() {
        return PerformanceMessages.perf_col_database;
    }

    @NotNull
    public abstract PerformanceReport read(
        @NotNull DBRProgressMonitor monitor,
        @NotNull JDBCSession session,
        @NotNull ServerAdminProfile profile,
        @NotNull PerformanceReport.Request request
    ) throws DBException;

    /**
     * The right a failed read needed, or null when it failed for another reason.
     */
    @Nullable
    protected abstract String getMissingRight(@NotNull SQLException error);

    /**
     * Parts of the texts of this report's own queries, as the server keeps them.
     */
    @NotNull
    protected abstract List<String> getOwnMarks();

    /**
     * The statement itself in a text of the server, for the column of a list. The details and the script keep the whole text.
     */
    @NotNull
    protected String getStatement(@NotNull String text) {
        return text;
    }

    /**
     * Runs one check. It never fails: an error becomes the reason why it was not checked.
     */
    @NotNull
    protected final PerformanceFindings check(
        @NotNull DBRProgressMonitor monitor,
        @NotNull JDBCSession session,
        @NotNull PerformanceCheck check,
        @NotNull String emptyText,
        @NotNull Reading reading
    ) {
        PerformanceFindings findings = new PerformanceFindings(check);
        long start = System.nanoTime();
        monitor.subTask(check.getTitle());
        try {
            if (!monitor.isCanceled()) {
                // Never "succeeded": a check has nothing to keep, and it may itself have caught an error that aborted the transaction
                try (SessionStatementGuard guard = SessionStatementGuard.begin(session)) {
                    reading.read(findings);
                }
            }
        } catch (DBException | SQLException e) {
            log.debug("Error checking " + check, e); //$NON-NLS-1$
            SQLException error = e instanceof SQLException sql ? sql : e.getCause() instanceof SQLException cause ? cause : null;
            String right = error == null ? null : getMissingRight(error);
            boolean timedOut = System.nanoTime() - start >= QUERY_SECONDS * 1_000_000_000L;
            findings.setNotChecked(right != null ? NLS.bind(PerformanceMessages.perf_missing_right, right)
                : timedOut ? NLS.bind(PerformanceMessages.perf_timed_out, QUERY_SECONDS)
                : NLS.bind(PerformanceMessages.perf_error, e.getMessage()));
        }
        if (monitor.isCanceled()) {
            findings.setNotChecked(PerformanceMessages.perf_canceled);
        }
        findings.complete(emptyText);
        return findings;
    }

    /**
     * How many sessions wait for a lock now. The Locks tab shows them, with the same reader.
     */
    @NotNull
    protected final PerformanceFindings checkBlockedSessions(
        @NotNull DBRProgressMonitor monitor,
        @NotNull JDBCSession session,
        @NotNull ServerAdminProfile profile
    ) {
        return check(monitor, session, PerformanceCheck.BLOCKED_SESSIONS, "", findings -> { //$NON-NLS-1$
            findings.setSince(PerformanceMessages.perf_since_now);
            String notice = profile.getAccess().notice();
            if (profile.getLockManager() == null || !profile.getAccess().canReadLocks()) {
                findings.setNotChecked(notice == null ? PerformanceMessages.perf_locks_not_supported : notice);
                return;
            }
            if (notice != null) {
                findings.addNote(notice);
            }
            int waiting = 0;
            for (DBAServerLock lock : profile.getLockManager().getLocks(session, null).values()) {
                if (lock.getHoldID() != null) {
                    waiting++;
                }
            }
            findings.setCount(waiting);
        });
    }

    /**
     * The summary, and the lists of the checks that have one.
     */
    @NotNull
    protected static List<AdminGrid> createGrids(@NotNull List<PerformanceFindings> checks) {
        AdminGrid summary = new AdminGrid("summary", PerformanceMessages.perf_grid_summary, //$NON-NLS-1$
            SpaceColumn.text(PerformanceMessages.perf_col_check),
            SpaceColumn.text(PerformanceMessages.perf_col_result),
            SpaceColumn.text(PerformanceMessages.perf_col_since),
            SpaceColumn.text(PerformanceMessages.perf_col_details));
        List<AdminGrid> grids = new ArrayList<>();
        grids.add(summary);
        for (PerformanceFindings findings : checks) {
            PerformanceCheck check = PerformanceCheck.valueOf(findings.getGrid().getId());
            String reason = findings.getNotCheckedReason();
            String result = reason != null ? PerformanceMessages.perf_result_not_checked
                : findings.getCount() == 0 ? PerformanceMessages.perf_result_none
                : NLS.bind(check == PerformanceCheck.STATEMENTS ? PerformanceMessages.perf_result_listed : PerformanceMessages.perf_result_found,
                    findings.getCount());
            String details = reason != null ? reason : findings.getNotes();
            summary.addTaggedRow(check, details, check.getTitle(), result, reason != null ? null : findings.getSince(), details);
            if (check != PerformanceCheck.BLOCKED_SESSIONS) {
                grids.add(findings.getGrid());
            }
        }
        return grids;
    }

    /**
     * Runs a query with the time limit and gives every row to the reader.
     */
    protected static void query(@NotNull JDBCSession session, @NotNull String sql, @NotNull AdminSql.RowReader reader, @NotNull Object... parameters)
        throws SQLException {
        try (JDBCPreparedStatement statement = session.prepareStatement(sql)) {
            statement.setQueryTimeout(QUERY_SECONDS);
            for (int i = 0; i < parameters.length; i++) {
                statement.setObject(i + 1, parameters[i]);
            }
            try (JDBCResultSet resultSet = statement.executeQuery()) {
                while (resultSet.next()) {
                    reader.read(resultSet);
                }
            }
        }
    }

    /**
     * The index lists of a database or schema, read with the time limit of the report.
     *
     * @param wrap what a query is sent as (to run it in another database)
     */
    @NotNull
    protected static IndexFindings createIndexFindings(
        @NotNull JDBCSession session,
        @NotNull UnaryOperator<String> wrap,
        @Nullable String schema,
        @NotNull String place
    ) throws DBException {
        IndexCatalog catalog = IndexCatalog.forDataSource(session.getDataSource());
        if (catalog == null) {
            throw new DBException("Indexes of this database cannot be read"); //$NON-NLS-1$
        }
        return new IndexFindings(catalog, (sql, reader, parameters) -> query(session, wrap.apply(sql), reader::read, parameters), schema, place);
    }

    /**
     * The first row as texts, or null.
     */
    @Nullable
    protected static String[] queryRow(@NotNull JDBCSession session, @NotNull String sql, @NotNull Object... parameters) throws SQLException {
        List<String[]> rows = new ArrayList<>();
        query(session, sql, rs -> {
            String[] row = new String[rs.getMetaData().getColumnCount()];
            for (int i = 0; i < row.length; i++) {
                row[i] = rs.getString(i + 1);
            }
            rows.add(row);
        }, parameters);
        return rows.isEmpty() ? null : rows.get(0);
    }

    /**
     * Adds a statement, unless it is one of this report or the list is full.
     *
     * @param text   the statement, or null when the server does not show it
     * @param values the columns after the statement
     */
    protected final void addStatement(
        @NotNull PerformanceFindings findings,
        int limit,
        @Nullable String database,
        @Nullable String text,
        @Nullable String script,
        @NotNull Object... values
    ) {
        if (findings.getCount() >= limit || text != null && getOwnMarks().stream().anyMatch(text::contains)) {
            return;
        }
        boolean cut = text != null && text.length() > MAX_TEXT;
        String detail = cut ? text.substring(0, GeneralUtils.characterEnd(text, MAX_TEXT)) + "…" : text; //$NON-NLS-1$
        String runnable = script == null ? text : script;
        Object[] row = new Object[values.length + 1];
        row[0] = detail == null ? PerformanceMessages.perf_no_text : getStatement(detail);
        System.arraycopy(values, 0, row, 1, values.length);
        findings.addRow(runnable == null || cut ? null : new PerformanceReport.Statement(database, runnable), detail, row);
    }

    /**
     * A number with decimals, or null.
     */
    @Nullable
    protected static Double getDouble(@NotNull JDBCResultSet resultSet, int column) throws SQLException {
        double value = resultSet.getDouble(column);
        return resultSet.wasNull() ? null : value;
    }
}
