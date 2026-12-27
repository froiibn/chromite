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
package com.seizia.chromite.model.admin.mysql;

import com.seizia.chromite.ext.mysql.model.MySQLDataSource;
import com.seizia.chromite.model.admin.AdminSql;
import com.seizia.chromite.model.admin.ServerAdminProfile;
import com.seizia.chromite.model.admin.performance.IndexFindings;
import com.seizia.chromite.model.admin.performance.PerformanceCheck;
import com.seizia.chromite.model.admin.performance.PerformanceDialect;
import com.seizia.chromite.model.admin.performance.PerformanceFindings;
import com.seizia.chromite.model.admin.performance.PerformanceMessages;
import com.seizia.chromite.model.admin.performance.PerformanceReport;
import com.seizia.chromite.model.admin.performance.StatementOrder;
import com.seizia.chromite.model.admin.space.SpaceColumn;
import com.seizia.chromite.model.exec.jdbc.JDBCSession;
import com.seizia.chromite.model.runtime.DBRProgressMonitor;
import org.eclipse.osgi.util.NLS;
import org.jkiss.code.NotNull;
import org.jkiss.code.Nullable;
import org.jkiss.dbeaver.DBException;

import java.sql.SQLException;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.UnaryOperator;

/**
 * MySQL·MariaDB의 성능 보고.
 *
 * 설계:
 * <ul>
 *     <li>원천은 {@code performance_schema}다. MariaDB는 기본으로 꺼져 있고, 꺼져 있으면 표가 오류 없이 비어 "느린 문장이 없다"로 읽히므로 먼저 묻는다.</li>
 *     <li>걸린 시간에 잠금 대기가 들어 있어 따로 보인다. 다른 세션을 기다린 문장이 맨 위에 오르는 일이 흔하다. 행 잠금을 기다린 시간을 따로 세지 않는
 *     서버(MariaDB, 8.0.28 전 MySQL)에서는 그 열을 두지 않고 시간에 들어 있다고 적는다. 0에 가까운 값은 "기다리지 않았다"로 읽힌다. CPU 시간은
 *     서버가 문장별로 세지 않는다.</li>
 *     <li>표에는 값을 지운 글({@code DIGEST_TEXT})을 두고, 쿼리 창에는 서버가 남긴 실제 문장 하나(MySQL 8 {@code QUERY_SAMPLE_TEXT})를 연다.
 *     값을 지운 글은 실행할 수 없다. 서버가 뒤를 자른 문장("..."로 끝남)은 열지 않고 값을 지운 글을 연다. 주석 가운데서 잘리면 WHERE가 없는 문장이
 *     그대로 실행된다.</li>
 *     <li>인덱스와 전체 읽기는 데이터베이스 하나만 본다. {@code information_schema}를 서버 전체로 읽으면 테이블이 많은 서버에서 오래 걸린다.</li>
 *     <li>이 보고만 쓰는 질의에는 별칭({@link #OWN_ALIAS})을 붙여 목록에서 뺀다. 서버가 값을 지운 글에는 주석이 남지 않고, 시스템 뷰의 이름으로
 *     가리면 같은 뷰를 읽는 다른 도구의 문장도 빠진다.</li>
 *     <li>계측이 꺼진 종류의 문장은 오류 없이 빠지고, 시간을 재지 않는 종류는 0ms로 보인다. 그래서 몇 종류인지 적는다. {@code setup_objects}가 뺀
 *     데이터베이스의 카운터도 0이라, 그 인덱스가 안 쓰이는 것으로 보이지 않게 확인하지 못했다고 한다.</li>
 * </ul>
 *
 * 변경 이력:
 * - 2026-12-27 최초 작성 (작업 898, docs/chromite/performance-report.md)
 * - 2026-12-27 인덱스와 전체 읽기 (작업 898)
 * - 2026-12-27 행 잠금 대기를 세지 않는 서버에서 "잠금 대기" 열을 뺌, 보고가 보낸 작은 질의도 목록에서 뺌 (작업 938)
 * - 2026-12-27 꺼진 문장 계측을 적고, {@code setup_objects}가 뺀 데이터베이스의 읽기를 0으로 보이지 않음 (작업 940)
 * - 2026-12-27 {@code setup_objects}가 뺀 데이터베이스를 "꺼짐"이 아니라 빠졌다고 적음 (작업 943)
 */
public class MySQLPerformanceDialect extends PerformanceDialect {

    // Access denied: to the database, the table, the column, and a missing global privilege
    private static final Set<Integer> PERMISSION_ERRORS = Set.of(1044, 1142, 1143, 1227);

    private static final String STATEMENTS_SQL = "SELECT COUNT_STAR, SUM_TIMER_WAIT / 1000000000, AVG_TIMER_WAIT / 1000000000, " //$NON-NLS-1$
        + "SUM_LOCK_TIME / 1000000000, SUM_ROWS_EXAMINED, SUM_ROWS_SENT, DATE_FORMAT(LAST_SEEN, '%%Y-%%m-%%d %%H:%%i:%%s'), SCHEMA_NAME, DIGEST_TEXT, %s " //$NON-NLS-1$
        + "FROM performance_schema.events_statements_summary_by_digest WHERE COUNT_STAR > 0 AND DIGEST IS NOT NULL ORDER BY %s DESC LIMIT ?"; //$NON-NLS-1$

    // Marks a query of this report in the text the server keeps
    private static final String OWN_ALIAS = "chromite_report"; //$NON-NLS-1$

    // The row without an index counts the rows read by scanning the table
    private static final String FULL_SCANS_SQL = "SELECT OBJECT_NAME, SUM(CASE WHEN INDEX_NAME IS NULL THEN COUNT_READ ELSE 0 END) AS scanned, " //$NON-NLS-1$
        + "SUM(CASE WHEN INDEX_NAME IS NOT NULL THEN COUNT_READ ELSE 0 END) " //$NON-NLS-1$
        + "FROM performance_schema.table_io_waits_summary_by_index_usage WHERE OBJECT_SCHEMA = ? " //$NON-NLS-1$
        + "GROUP BY OBJECT_NAME HAVING scanned > 0 ORDER BY scanned DESC"; //$NON-NLS-1$

    @NotNull
    private final MySQLDataSource dataSource;

    public MySQLPerformanceDialect(@NotNull MySQLDataSource dataSource) {
        this.dataSource = dataSource;
    }

    @NotNull
    @Override
    public List<StatementOrder> getOrders() {
        return List.of(StatementOrder.TOTAL_TIME, StatementOrder.AVERAGE_TIME, StatementOrder.READS, StatementOrder.RUNS);
    }

    @NotNull
    @Override
    protected List<String> getOwnMarks() {
        return List.of(
            OWN_ALIAS,
            "`waiting_pid` AS `wait_id`", // the blocked sessions of the Locks tab //$NON-NLS-1$
            "events_statements_summary_by_digest", //$NON-NLS-1$
            "table_io_waits_summary_by_index_usage", //$NON-NLS-1$
            "`information_schema` . `KEY_COLUMN_USAGE`", //$NON-NLS-1$
            "`information_schema` . `STATISTICS`"); //$NON-NLS-1$
    }

    @Nullable
    @Override
    protected String getMissingRight(@NotNull SQLException error) {
        return PERMISSION_ERRORS.contains(error.getErrorCode()) ? "SELECT (performance_schema)" : null; //$NON-NLS-1$
    }

    @NotNull
    @Override
    public PerformanceReport read(
        @NotNull DBRProgressMonitor monitor,
        @NotNull JDBCSession session,
        @NotNull ServerAdminProfile profile,
        @NotNull PerformanceReport.Request request
    ) {
        PerformanceFindings blocked = checkBlockedSessions(monitor, session, profile);
        PerformanceFindings statements = check(monitor, session, PerformanceCheck.STATEMENTS, PerformanceMessages.perf_statements_none,
            findings -> readStatements(session, request, findings));
        List<String> databases = new ArrayList<>();
        String[] database = {request.database()};
        IndexFindings[] indexes = new IndexFindings[1];
        PerformanceFindings duplicates = check(monitor, session, PerformanceCheck.DUPLICATE_INDEXES, PerformanceMessages.perf_idx_none_duplicate,
            findings -> {
                if (findDatabase(session, databases, database, findings)) {
                    getIndexes(session, indexes, database[0]).readDuplicates(findings, request.limit(), PerformanceMessages.perf_idx_primary_key);
                }
            });
        PerformanceFindings unused = check(monitor, session, PerformanceCheck.UNUSED_INDEXES, PerformanceMessages.perf_idx_none_unused, findings -> {
            if (findDatabase(session, databases, database, findings) && readCounters(session, database[0], findings)) {
                getIndexes(session, indexes, database[0]).readUnused(findings, request.limit());
            }
        });
        PerformanceFindings scans = check(monitor, session, PerformanceCheck.FULL_SCANS, PerformanceMessages.perf_scan_none, findings -> {
            if (findDatabase(session, databases, database, findings) && readCounters(session, database[0], findings)) {
                readFullScans(session, request, database[0], findings);
            }
        });
        return new PerformanceReport(createGrids(List.of(blocked, statements, duplicates, unused, scans)), databases, database[0], null);
    }

    /**
     * Settles whose indexes are read: the choice of the user, or the database of the session, or the first one.
     */
    private static boolean findDatabase(
        @NotNull JDBCSession session,
        @NotNull List<String> databases,
        @NotNull String[] database,
        @NotNull PerformanceFindings findings
    ) throws SQLException {
        if (databases.isEmpty()) {
            databases.addAll(AdminSql.queryStrings(session, "SELECT SCHEMA_NAME AS " + OWN_ALIAS //$NON-NLS-1$
                + " FROM information_schema.SCHEMATA WHERE SCHEMA_NAME NOT IN " //$NON-NLS-1$
                + MySQLMaintenanceDialect.SYSTEM_SCHEMAS + " ORDER BY SCHEMA_NAME")); //$NON-NLS-1$
            if (!databases.contains(database[0])) {
                String current = AdminSql.queryString(session, "SELECT DATABASE()"); //$NON-NLS-1$
                database[0] = databases.contains(current) ? current : databases.isEmpty() ? null : databases.get(0);
            }
        }
        if (database[0] == null) {
            findings.setNotChecked(PerformanceMessages.perf_my_no_database);
        }
        return database[0] != null;
    }

    // The definitions of the first list that could read them serve the other
    @NotNull
    private static IndexFindings getIndexes(@NotNull JDBCSession session, @NotNull IndexFindings[] indexes, @NotNull String database)
        throws DBException {
        if (indexes[0] == null) {
            indexes[0] = createIndexFindings(session, UnaryOperator.identity(), database, database);
        }
        return indexes[0];
    }

    /**
     * Tells since when the server counts the reads of tables and indexes.
     *
     * @return false if it does not count
     */
    private static boolean readCounters(@NotNull JDBCSession session, @NotNull String database, @NotNull PerformanceFindings findings)
        throws SQLException {
        String[] enabled = queryRow(session, "SELECT @@performance_schema AS " + OWN_ALIAS); //$NON-NLS-1$
        if (enabled == null || !"1".equals(enabled[0])) { //$NON-NLS-1$
            findings.setNotChecked(PerformanceMessages.perf_my_index_schema_off);
            return false;
        }
        String[] off = queryRow(session, "SELECT NAME AS " + OWN_ALIAS //$NON-NLS-1$
            + " FROM performance_schema.setup_consumers WHERE NAME = 'global_instrumentation' " //$NON-NLS-1$
            + "AND ENABLED = 'NO' UNION ALL SELECT NAME FROM performance_schema.setup_instruments " //$NON-NLS-1$
            + "WHERE NAME = 'wait/io/table/sql/handler' AND ENABLED = 'NO'"); //$NON-NLS-1$
        if (off != null) {
            findings.setNotChecked(NLS.bind(PerformanceMessages.perf_my_index_off, off[0]));
            return false;
        }
        String[] counted = queryRow(session, "SELECT ENABLED AS " + OWN_ALIAS + " FROM performance_schema.setup_objects " //$NON-NLS-1$ //$NON-NLS-2$
            + "WHERE OBJECT_TYPE = 'TABLE' AND OBJECT_NAME = '%' AND OBJECT_SCHEMA IN (?, '%') ORDER BY OBJECT_SCHEMA = '%' LIMIT 1", database); //$NON-NLS-1$
        if (counted == null || !"YES".equals(counted[0])) { //$NON-NLS-1$
            findings.setNotChecked(NLS.bind(PerformanceMessages.perf_my_index_left_out, database));
            return false;
        }
        findings.setSource("table_io_waits_summary_by_index_usage (" + database + ")"); //$NON-NLS-1$ //$NON-NLS-2$
        String[] uptime = queryRow(session, "SHOW GLOBAL STATUS LIKE 'Uptime'"); //$NON-NLS-1$
        if (uptime != null) {
            findings.setSince(AdminSql.queryString(session, "SELECT DATE_FORMAT(NOW() - INTERVAL ? SECOND, '%Y-%m-%d %H:%i:%s') AS " + OWN_ALIAS, //$NON-NLS-1$
                Long.parseLong(uptime[1])));
        }
        return true;
    }

    private void readFullScans(
        @NotNull JDBCSession session,
        @NotNull PerformanceReport.Request request,
        @NotNull String database,
        @NotNull PerformanceFindings findings
    ) throws SQLException {
        findings.addNote(NLS.bind(PerformanceMessages.perf_scan_note, LARGE_TABLE_ROWS));
        // Joined here: the names of the two schemas may have different collations
        Map<String, Long[]> tables = new HashMap<>();
        query(session, "SELECT TABLE_NAME AS " + OWN_ALIAS //$NON-NLS-1$
                + ", TABLE_ROWS, DATA_LENGTH FROM information_schema.TABLES WHERE TABLE_SCHEMA = ?", //$NON-NLS-1$
            rs -> tables.put(rs.getString(1), new Long[] {AdminSql.getLong(rs, 2), AdminSql.getLong(rs, 3)}), database);
        List<PerformanceFindings.Row> rows = new ArrayList<>();
        query(session, FULL_SCANS_SQL, rs -> {
            Long[] table = tables.getOrDefault(rs.getString(1), new Long[2]);
            if (table[0] != null && table[0] > LARGE_TABLE_ROWS) {
                rows.add(new PerformanceFindings.Row(null, null, database + "." + rs.getString(1), rs.getLong(2), rs.getLong(3), table[0], table[1])); //$NON-NLS-1$
            }
        }, database);
        findings.setRows(List.of(
            SpaceColumn.text(PerformanceMessages.perf_col_table),
            new SpaceColumn(PerformanceMessages.perf_col_rows_read, SpaceColumn.Kind.COUNT, PerformanceMessages.perf_my_scan_rows_tip),
            new SpaceColumn(PerformanceMessages.perf_my_col_index_rows, SpaceColumn.Kind.COUNT, PerformanceMessages.perf_my_col_index_rows_tip),
            SpaceColumn.count(PerformanceMessages.perf_col_table_rows),
            SpaceColumn.bytes(PerformanceMessages.perf_col_size)), rows, request.limit());
    }

    private void readStatements(@NotNull JDBCSession session, @NotNull PerformanceReport.Request request, @NotNull PerformanceFindings findings)
        throws SQLException {
        String[] enabled = queryRow(session, "SELECT @@performance_schema AS " + OWN_ALIAS); //$NON-NLS-1$
        if (enabled == null || !"1".equals(enabled[0])) { //$NON-NLS-1$
            findings.setNotChecked(PerformanceMessages.perf_my_schema_off);
            return;
        }
        String[] off = queryRow(session, "SELECT NAME AS " + OWN_ALIAS + " FROM performance_schema.setup_consumers " //$NON-NLS-1$ //$NON-NLS-2$
            + "WHERE NAME IN ('global_instrumentation', 'statements_digest') AND ENABLED = 'NO'"); //$NON-NLS-1$
        if (off != null) {
            findings.setNotChecked(NLS.bind(PerformanceMessages.perf_my_digest_off, off[0]));
            return;
        }
        boolean lockWaits = dataSource.countsRowLockWaits();
        List<SpaceColumn> columns = new ArrayList<>(List.of(
            SpaceColumn.text(PerformanceMessages.perf_col_statement),
            SpaceColumn.text(PerformanceMessages.perf_col_database),
            SpaceColumn.count(PerformanceMessages.perf_col_runs),
            SpaceColumn.decimal(PerformanceMessages.perf_col_total),
            SpaceColumn.decimal(PerformanceMessages.perf_col_average)));
        if (lockWaits) {
            columns.add(SpaceColumn.decimal(PerformanceMessages.perf_col_lock_wait));
        }
        columns.addAll(List.of(
            SpaceColumn.count(PerformanceMessages.perf_col_rows_read),
            SpaceColumn.count(PerformanceMessages.perf_col_rows),
            SpaceColumn.text(PerformanceMessages.perf_col_last_run)));
        findings.setColumns(columns);
        findings.setSource("performance_schema"); //$NON-NLS-1$
        // The row without a digest counts the statements that found no place in the table
        String[] since = queryRow(session, "SELECT DATE_FORMAT(MIN(FIRST_SEEN), '%Y-%m-%d %H:%i:%s'), " //$NON-NLS-1$
            + "SUM(CASE WHEN DIGEST IS NULL THEN COUNT_STAR ELSE 0 END) FROM performance_schema.events_statements_summary_by_digest"); //$NON-NLS-1$
        findings.setSince(since == null ? null : since[0]);
        if (since != null && since[1] != null && !"0".equals(since[1])) { //$NON-NLS-1$
            findings.addNote(NLS.bind(PerformanceMessages.perf_my_digests_full, since[1]));
        }
        // MySQL leaves the other parts of a routine (SET, IF, ...) off by default: they are no statements of their own
        String[] instruments = queryRow(session, "SELECT COUNT(*) AS " + OWN_ALIAS + " FROM performance_schema.setup_instruments " //$NON-NLS-1$ //$NON-NLS-2$
            + "WHERE NAME LIKE 'statement/%' AND (NAME NOT LIKE 'statement/sp/%' OR NAME = 'statement/sp/stmt') " //$NON-NLS-1$
            + "AND (ENABLED = 'NO' OR TIMED = 'NO')"); //$NON-NLS-1$
        if (instruments != null && !"0".equals(instruments[0])) { //$NON-NLS-1$
            findings.addNote(NLS.bind(PerformanceMessages.perf_my_instruments_off, instruments[0]));
        }
        findings.addNote(lockWaits ? PerformanceMessages.perf_my_lock_note : PerformanceMessages.perf_time_note);
        String order = switch (request.order()) {
            case AVERAGE_TIME -> "AVG_TIMER_WAIT"; //$NON-NLS-1$
            case READS -> "SUM_ROWS_EXAMINED"; //$NON-NLS-1$
            case RUNS -> "COUNT_STAR"; //$NON-NLS-1$
            default -> "SUM_TIMER_WAIT"; //$NON-NLS-1$
        };
        String sample = !dataSource.isMariaDBServer() && dataSource.isServerVersionAtLeast(8, 0)
            ? "CASE WHEN QUERY_SAMPLE_TEXT NOT LIKE '%...' THEN QUERY_SAMPLE_TEXT END" : "NULL"; //$NON-NLS-1$ //$NON-NLS-2$
        query(session, String.format(STATEMENTS_SQL, sample, order), rs -> {
            String database = rs.getString(8);
            List<Object> values = new ArrayList<>(Arrays.asList(database, rs.getLong(1), rs.getDouble(2), rs.getDouble(3)));
            if (lockWaits) {
                values.add(rs.getDouble(4));
            }
            values.addAll(Arrays.asList(AdminSql.getLong(rs, 5), AdminSql.getLong(rs, 6), rs.getString(7)));
            addStatement(findings, request.limit(), database, rs.getString(9), rs.getString(10), values.toArray());
        }, request.limit() + OWN_STATEMENTS);
    }
}
