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
package com.seizia.chromite.model.admin.mssql;

import com.seizia.chromite.ext.mssql.SQLServerUtils;
import com.seizia.chromite.ext.mssql.model.SQLServerDataSource;
import com.seizia.chromite.model.admin.AdminSql;
import com.seizia.chromite.model.admin.ServerAdminProfile;
import com.seizia.chromite.model.admin.performance.PerformanceCheck;
import com.seizia.chromite.model.admin.performance.PerformanceDialect;
import com.seizia.chromite.model.admin.performance.PerformanceFindings;
import com.seizia.chromite.model.admin.performance.PerformanceMessages;
import com.seizia.chromite.model.admin.performance.PerformanceReport;
import com.seizia.chromite.model.admin.performance.StatementOrder;
import com.seizia.chromite.model.admin.performance.StatementSource;
import com.seizia.chromite.model.admin.space.SpaceColumn;
import com.seizia.chromite.model.exec.jdbc.JDBCSession;
import com.seizia.chromite.model.runtime.DBRProgressMonitor;
import org.eclipse.osgi.util.NLS;
import org.jkiss.code.NotNull;
import org.jkiss.code.Nullable;

import java.sql.SQLException;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;

/**
 * SQL Server의 성능 보고.
 *
 * 설계:
 * <ul>
 *     <li>느린 문장은 계획 캐시({@code sys.dm_exec_query_stats})에서 먼저 읽는다. 서버 전체를 보이고 켜 둘 것이 없다. 서버 권한이 없는 로그인은
 *     Query Store로 넘어간다(데이터베이스 권한이면 된다). 어느 쪽인지는 늘 밝힌다.</li>
 *     <li>계획 캐시는 기다린 까닭을 나누지 않는다. "대기"는 걸린 시간에서 CPU 시간을 뺀 것이다. Query Store는 2017부터 잠금 대기를 따로 센다.</li>
 *     <li>프로시저 이름을 싣지 않는다. {@code OBJECT_NAME}은 다른 세션의 DDL 뒤에서 멈춘다(docs/chromite/swing-admin-tools.md "DDL 잠금 뒤의 읽기").</li>
 *     <li>Query Store는 지난 {@link #QUERY_STORE_HOURS}시간만 더한다. 보관 기간(기본 30일) 전체를 더하면 시간 한도를 넘기 쉽다.</li>
 * </ul>
 *
 * 변경 이력:
 * - 2026-12-27 최초 작성 (작업 898, docs/chromite/performance-report.md)
 */
public class SQLServerPerformanceDialect extends PerformanceDialect {

    private static final int QUERY_STORE_HOURS = 24;

    // User does not have permission: the server, the database, the object, and to open the database
    private static final Set<Integer> PERMISSION_ERRORS = Set.of(300, 297, 262, 229, 916);

    private static final String DATABASES_SQL = "SELECT name FROM sys.databases WHERE database_id > 4 AND state = 0 " //$NON-NLS-1$
        + "AND source_database_id IS NULL AND HAS_DBACCESS(name) = 1 ORDER BY name"; //$NON-NLS-1$

    private static final String PLAN_CACHE_SQL = "SELECT TOP (?) qs.runs, qs.elapsed / 1000.0, qs.worker / 1000.0, qs.reads, qs.returned, " //$NON-NLS-1$
        + "CONVERT(varchar(19), qs.last_run, 120), DB_NAME(pa.dbid), SUBSTRING(st.text, qs.statement_start_offset / 2 + 1, " //$NON-NLS-1$
        + "(CASE WHEN qs.statement_end_offset = -1 THEN DATALENGTH(st.text) ELSE qs.statement_end_offset END - qs.statement_start_offset) / 2 + 1) " //$NON-NLS-1$
        + "FROM (SELECT sql_handle, plan_handle, statement_start_offset, statement_end_offset, " //$NON-NLS-1$
        + "SUM(execution_count) OVER (PARTITION BY query_hash, unhashed) AS runs, SUM(total_elapsed_time) OVER (PARTITION BY query_hash, unhashed) AS elapsed, " //$NON-NLS-1$
        + "SUM(total_worker_time) OVER (PARTITION BY query_hash, unhashed) AS worker, SUM(total_logical_reads) OVER (PARTITION BY query_hash, unhashed) AS reads, " //$NON-NLS-1$
        + "SUM(total_rows) OVER (PARTITION BY query_hash, unhashed) AS returned, MAX(last_execution_time) OVER (PARTITION BY query_hash, unhashed) AS last_run, " //$NON-NLS-1$
        + "ROW_NUMBER() OVER (PARTITION BY query_hash, unhashed ORDER BY total_elapsed_time DESC) AS position " //$NON-NLS-1$
        // Statements without a hash are not alike
        + "FROM (SELECT *, CASE WHEN query_hash = 0x0 THEN sql_handle END AS unhashed FROM sys.dm_exec_query_stats) h) qs " //$NON-NLS-1$
        + "OUTER APPLY sys.dm_exec_sql_text(qs.sql_handle) st " //$NON-NLS-1$
        + "OUTER APPLY (SELECT CAST(value AS int) AS dbid FROM sys.dm_exec_plan_attributes(qs.plan_handle) WHERE attribute = 'dbid') pa " //$NON-NLS-1$
        + "WHERE qs.position = 1 ORDER BY %s DESC"; //$NON-NLS-1$

    private static final String QUERY_STORE_RIGHT_SQL = "SELECT CASE WHEN HAS_PERMS_BY_NAME(QUOTENAME(DB_NAME()), 'DATABASE', 'VIEW DATABASE STATE') = 1 " //$NON-NLS-1$
        + "OR HAS_PERMS_BY_NAME(QUOTENAME(DB_NAME()), 'DATABASE', 'VIEW DATABASE PERFORMANCE STATE') = 1 THEN 1 ELSE 0 END"; //$NON-NLS-1$

    private static final String QUERY_STORE_WINDOW = "FROM sys.query_store_runtime_stats_interval i " //$NON-NLS-1$
        + "WHERE i.end_time >= DATEADD(HOUR, -" + QUERY_STORE_HOURS + ", SYSDATETIMEOFFSET())"; //$NON-NLS-1$ //$NON-NLS-2$

    private static final String QUERY_STORE_SQL = "SELECT TOP (@n) r.runs, r.elapsed / 1000.0, r.worker / 1000.0, r.reads, r.returned, " //$NON-NLS-1$
        + "CONVERT(varchar(19), SWITCHOFFSET(r.last_run, DATENAME(tz, SYSDATETIMEOFFSET())), 120), %s, t.query_sql_text " //$NON-NLS-1$
        + "FROM (SELECT q.query_hash, MAX(q.query_text_id) AS text_id, SUM(rs.count_executions) AS runs, " //$NON-NLS-1$
        + "SUM(rs.avg_duration * rs.count_executions) AS elapsed, SUM(rs.avg_cpu_time * rs.count_executions) AS worker, " //$NON-NLS-1$
        + "SUM(rs.avg_logical_io_reads * rs.count_executions) AS reads, SUM(rs.avg_rowcount * rs.count_executions) AS returned, " //$NON-NLS-1$
        + "MAX(rs.last_execution_time) AS last_run FROM sys.query_store_runtime_stats rs " //$NON-NLS-1$
        + "JOIN sys.query_store_plan p ON p.plan_id = rs.plan_id JOIN sys.query_store_query q ON q.query_id = p.query_id " //$NON-NLS-1$
        + "WHERE q.is_internal_query = 0 AND rs.runtime_stats_interval_id IN (SELECT i.runtime_stats_interval_id " + QUERY_STORE_WINDOW + ") " //$NON-NLS-1$ //$NON-NLS-2$
        + "GROUP BY q.query_hash) r JOIN sys.query_store_query_text t ON t.query_text_id = r.text_id %s ORDER BY %s DESC"; //$NON-NLS-1$

    // SQL Server 2017+
    private static final String QUERY_STORE_LOCKS = "LEFT JOIN (SELECT q.query_hash, SUM(ws.total_query_wait_time_ms) AS waited " //$NON-NLS-1$
        + "FROM sys.query_store_wait_stats ws JOIN sys.query_store_plan p ON p.plan_id = ws.plan_id " //$NON-NLS-1$
        + "JOIN sys.query_store_query q ON q.query_id = p.query_id WHERE ws.wait_category_desc = 'Lock' " //$NON-NLS-1$
        + "AND ws.runtime_stats_interval_id IN (SELECT i.runtime_stats_interval_id " + QUERY_STORE_WINDOW + ") " //$NON-NLS-1$ //$NON-NLS-2$
        + "GROUP BY q.query_hash) l ON l.query_hash = r.query_hash"; //$NON-NLS-1$

    @NotNull
    private final SQLServerDataSource dataSource;

    public SQLServerPerformanceDialect(@NotNull SQLServerDataSource dataSource) {
        this.dataSource = dataSource;
    }

    private boolean supportsQueryStore() {
        return dataSource.isServerVersionAtLeast(13, 0);
    }

    @NotNull
    @Override
    public List<StatementOrder> getOrders() {
        return List.of(StatementOrder.values());
    }

    @NotNull
    @Override
    protected String getOwnMark() {
        return "sys.dm_exec_query_stats"; //$NON-NLS-1$
    }

    @Nullable
    @Override
    protected String getMissingRight(@NotNull SQLException error) {
        return PERMISSION_ERRORS.contains(error.getErrorCode()) ? getServerRight() : null;
    }

    @NotNull
    private String getServerRight() {
        return dataSource.isServerVersionAtLeast(16, 0) ? "VIEW SERVER PERFORMANCE STATE" : "VIEW SERVER STATE"; //$NON-NLS-1$ //$NON-NLS-2$
    }

    @NotNull
    private String getDatabaseRight() {
        return dataSource.isServerVersionAtLeast(16, 0) ? "VIEW DATABASE PERFORMANCE STATE" : "VIEW DATABASE STATE"; //$NON-NLS-1$ //$NON-NLS-2$
    }

    @NotNull
    @Override
    public PerformanceReport read(
        @NotNull DBRProgressMonitor monitor,
        @NotNull JDBCSession session,
        @NotNull ServerAdminProfile profile,
        @NotNull PerformanceReport.Request request
    ) {
        List<String> databases = new ArrayList<>();
        String[] database = {request.database()};
        StatementSource[] source = {request.source()};
        List<PerformanceFindings> checks = new ArrayList<>();
        checks.add(checkBlockedSessions(monitor, session, profile));
        checks.add(check(monitor, session, PerformanceCheck.STATEMENTS, PerformanceMessages.perf_statements_none, findings -> {
            databases.addAll(AdminSql.queryStrings(session, DATABASES_SQL));
            if (database[0] == null || !databases.contains(database[0])) {
                String current = AdminSql.queryString(session, "SELECT DB_NAME()"); //$NON-NLS-1$
                database[0] = databases.contains(current) ? current : databases.isEmpty() ? null : databases.get(0);
            }
            if (source[0] != StatementSource.QUERY_STORE) {
                try {
                    readPlanCache(session, request, findings);
                    source[0] = StatementSource.PLAN_CACHE;
                    return;
                } catch (SQLException e) {
                    if (source[0] != null || !supportsQueryStore() || !PERMISSION_ERRORS.contains(e.getErrorCode())) {
                        source[0] = StatementSource.PLAN_CACHE;
                        throw e;
                    }
                    findings.addNote(NLS.bind(PerformanceMessages.perf_ms_no_plan_cache, getServerRight()));
                }
            }
            source[0] = StatementSource.QUERY_STORE;
            readQueryStore(session, request, database[0], findings);
        }));
        return new PerformanceReport(createGrids(checks), databases, database[0], supportsQueryStore() ? source[0] : null);
    }

    private void readPlanCache(@NotNull JDBCSession session, @NotNull PerformanceReport.Request request, @NotNull PerformanceFindings findings)
        throws SQLException {
        String[] start = queryRow(session, "SELECT CONVERT(varchar(19), sqlserver_start_time, 120) FROM sys.dm_os_sys_info"); //$NON-NLS-1$
        findings.setColumns(createColumns(new SpaceColumn(PerformanceMessages.perf_col_wait, SpaceColumn.Kind.DECIMAL,
            PerformanceMessages.perf_col_wait_tip)));
        findings.setSource(StatementSource.PLAN_CACHE + " (sys.dm_exec_query_stats)"); //$NON-NLS-1$
        findings.setSince(start == null ? null : start[0]);
        query(session, String.format(PLAN_CACHE_SQL, getOrder(request.order(), "qs")), rs -> { //$NON-NLS-1$
            long runs = rs.getLong(1);
            double elapsed = rs.getDouble(2);
            double worker = rs.getDouble(3);
            String database = rs.getString(7);
            addStatement(findings, request.limit(), database, rs.getString(8), null, database, runs, elapsed, runs == 0 ? null : elapsed / runs,
                worker, Math.max(0, elapsed - worker), rs.getLong(4), AdminSql.getLong(rs, 5), rs.getString(6));
        }, request.limit() + OWN_STATEMENTS);
        findings.addNote(PerformanceMessages.perf_ms_plan_cache_note);
    }

    private void readQueryStore(
        @NotNull JDBCSession session,
        @NotNull PerformanceReport.Request request,
        @Nullable String database,
        @NotNull PerformanceFindings findings
    ) throws SQLException {
        if (database == null) {
            findings.setNotChecked(PerformanceMessages.perf_ms_no_database);
            return;
        }
        String[] right = queryRow(session, inDatabase(database, QUERY_STORE_RIGHT_SQL));
        if (right == null || !"1".equals(right[0])) { //$NON-NLS-1$
            findings.setNotChecked(NLS.bind(PerformanceMessages.perf_missing_right, getDatabaseRight() + " (" + database + ")")); //$NON-NLS-1$ //$NON-NLS-2$
            return;
        }
        boolean waits = dataSource.isServerVersionAtLeast(14, 0);
        String[] state = queryRow(session, inDatabase(database, "SELECT actual_state_desc, query_capture_mode_desc" //$NON-NLS-1$
            + (waits ? ", wait_stats_capture_mode_desc" : "") + " FROM sys.database_query_store_options")); //$NON-NLS-1$ //$NON-NLS-2$ //$NON-NLS-3$
        if (state == null || "OFF".equals(state[0]) || "ERROR".equals(state[0])) { //$NON-NLS-1$ //$NON-NLS-2$
            findings.setNotChecked(NLS.bind(PerformanceMessages.perf_ms_query_store_off, database, state == null ? "OFF" : state[0])); //$NON-NLS-1$
            return;
        }
        if (!"READ_WRITE".equals(state[0])) { //$NON-NLS-1$
            findings.addNote(NLS.bind(PerformanceMessages.perf_ms_query_store_state, state[0]));
        }
        if (!"ALL".equals(state[1])) { //$NON-NLS-1$
            findings.addNote(NLS.bind(PerformanceMessages.perf_ms_query_store_capture, state[1]));
        }
        waits = waits && "ON".equals(state[2]); //$NON-NLS-1$
        String[] start = queryRow(session, inDatabase(database, "SELECT CONVERT(varchar(19), SWITCHOFFSET(MIN(i.start_time), " //$NON-NLS-1$
            + "DATENAME(tz, SYSDATETIMEOFFSET())), 120) " + QUERY_STORE_WINDOW)); //$NON-NLS-1$
        findings.setColumns(createColumns(new SpaceColumn(PerformanceMessages.perf_col_lock_wait, SpaceColumn.Kind.DECIMAL, null)));
        findings.setSource(StatementSource.QUERY_STORE + " (" + database + ")"); //$NON-NLS-1$ //$NON-NLS-2$
        findings.setSince(start == null ? null : start[0]);
        String sql = String.format(QUERY_STORE_SQL, waits ? "ISNULL(l.waited, 0)" : "NULL", waits ? QUERY_STORE_LOCKS : "", //$NON-NLS-1$ //$NON-NLS-2$ //$NON-NLS-3$
            getOrder(request.order(), "r")); //$NON-NLS-1$
        query(session, inDatabase(database, sql) + ", N'@n int', @n = ?", rs -> { //$NON-NLS-1$
            long runs = rs.getLong(1);
            double elapsed = rs.getDouble(2);
            addStatement(findings, request.limit(), database, rs.getString(8), null, database, runs, elapsed, runs == 0 ? null : elapsed / runs,
                rs.getDouble(3), getDouble(rs, 7), rs.getLong(4), AdminSql.getLong(rs, 5), rs.getString(6));
        }, request.limit() + OWN_STATEMENTS);
    }

    @NotNull
    private static List<SpaceColumn> createColumns(@NotNull SpaceColumn waitColumn) {
        return List.of(
            SpaceColumn.text(PerformanceMessages.perf_col_statement),
            SpaceColumn.text(PerformanceMessages.perf_col_database),
            SpaceColumn.count(PerformanceMessages.perf_col_runs),
            SpaceColumn.decimal(PerformanceMessages.perf_col_total),
            SpaceColumn.decimal(PerformanceMessages.perf_col_average),
            SpaceColumn.decimal(PerformanceMessages.perf_col_cpu),
            waitColumn,
            new SpaceColumn(PerformanceMessages.perf_col_page_reads, SpaceColumn.Kind.COUNT, PerformanceMessages.perf_col_page_reads_tip),
            SpaceColumn.count(PerformanceMessages.perf_col_rows),
            SpaceColumn.text(PerformanceMessages.perf_col_last_run));
    }

    @NotNull
    private static String getOrder(@NotNull StatementOrder order, @NotNull String table) {
        return switch (order) {
            case TOTAL_TIME -> table + ".elapsed"; //$NON-NLS-1$
            case AVERAGE_TIME -> table + ".elapsed * 1.0 / NULLIF(" + table + ".runs, 0)"; //$NON-NLS-1$ //$NON-NLS-2$
            case CPU_TIME -> table + ".worker"; //$NON-NLS-1$
            case READS -> table + ".reads"; //$NON-NLS-1$
            case RUNS -> table + ".runs"; //$NON-NLS-1$
        };
    }

    @NotNull
    private static String inDatabase(@NotNull String database, @NotNull String sql) {
        return "EXEC " + quote(database) + ".sys.sp_executesql N'" + SQLServerUtils.escapeLiteral(sql) + "'"; //$NON-NLS-1$ //$NON-NLS-2$ //$NON-NLS-3$
    }

    @NotNull
    private static String quote(@NotNull String name) {
        return "[" + name.replace("]", "]]") + "]"; //$NON-NLS-1$ //$NON-NLS-2$ //$NON-NLS-3$ //$NON-NLS-4$
    }
}
