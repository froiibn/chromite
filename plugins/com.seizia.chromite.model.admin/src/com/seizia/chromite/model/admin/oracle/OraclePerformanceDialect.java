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
package com.seizia.chromite.model.admin.oracle;

import com.seizia.chromite.ext.oracle.model.OracleDataSource;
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
import java.util.List;
import java.util.function.UnaryOperator;

/**
 * Oracle의 성능 보고.
 *
 * 설계:
 * <ul>
 *     <li>{@code V$SQLAREA}와 {@code V$SQLSTATS}(공유 풀의 커서)만 읽는다. {@code DBA_HIST_*}, {@code V$ACTIVE_SESSION_HISTORY}, {@code V$SQL_MONITOR}는
 *     Diagnostics·Tuning Pack이 필요해 읽지 않는다.</li>
 *     <li>SYS가 실행한 문장(사전 관리)은 뺀다. 사용자가 고칠 수 없는 문장이 목록을 채운다.</li>
 *     <li>전체 읽기는 거르는 조건이 있는 것만 싣는다. 조건이 없으면 인덱스가 도울 일이 없다.</li>
 *     <li>잠금 대기는 {@code APPLICATION_WAIT_TIME}이다(대기 분류 Application, 대부분 행·테이블 잠금).</li>
 * </ul>
 *
 * 변경 이력:
 * - 2026-12-27 최초 작성 (작업 898, docs/chromite/performance-report.md)
 * - 2026-12-27 인덱스와 전체 읽기 (작업 898)
 */
public class OraclePerformanceDialect extends PerformanceDialect {

    // Table or view does not exist, insufficient privileges
    private static final int TABLE_NOT_FOUND = 942;
    private static final int INSUFFICIENT_PRIVILEGES = 1031;

    private static final String STATEMENTS_SQL = "SELECT q.runs, q.elapsed / 1000, q.cpu / 1000, q.lock_wait / 1000, q.reads, q.returned, " //$NON-NLS-1$
        + "TO_CHAR(q.last_run, 'YYYY-MM-DD HH24:MI:SS'), q.schema_name, s.sql_fulltext " //$NON-NLS-1$
        + "FROM (SELECT g.*, ROWNUM AS position FROM (SELECT MAX(sql_id) KEEP (DENSE_RANK LAST ORDER BY elapsed_time, sql_id) AS sql_id, " //$NON-NLS-1$
        + "MAX(parsing_schema_name) KEEP (DENSE_RANK LAST ORDER BY elapsed_time, sql_id) AS schema_name, SUM(executions) AS runs, " //$NON-NLS-1$
        + "SUM(elapsed_time) AS elapsed, SUM(cpu_time) AS cpu, SUM(application_wait_time) AS lock_wait, SUM(buffer_gets) AS reads, " //$NON-NLS-1$
        + "SUM(rows_processed) AS returned, MAX(last_active_time) AS last_run FROM v$sqlarea WHERE parsing_schema_name <> 'SYS' " //$NON-NLS-1$
        // PL/SQL blocks have no signature
        + "GROUP BY DECODE(force_matching_signature, 0, sql_id, TO_CHAR(force_matching_signature)) ORDER BY %s DESC NULLS LAST) g WHERE ROWNUM <= ?) q " //$NON-NLS-1$
        + "LEFT JOIN v$sqlstats s ON s.sql_id = q.sql_id ORDER BY q.position"; //$NON-NLS-1$

    private static final String INSTANCE_START_SQL = "SELECT TO_CHAR(startup_time, 'YYYY-MM-DD HH24:MI:SS') FROM v$instance"; //$NON-NLS-1$

    // One row per table, with the statement that read the most pages. A plan may scan a table twice: its runs count once
    private static final String FULL_SCANS_SQL = "SELECT g.object_name, g.runs, g.reads, g.num_rows, g.predicates, g.schema_name, s.sql_fulltext " //$NON-NLS-1$
        + "FROM (SELECT c.object_name, MAX(t.num_rows) AS num_rows, SUM(c.executions) AS runs, SUM(c.buffer_gets) AS reads, " //$NON-NLS-1$
        + "MAX(c.sql_id) KEEP (DENSE_RANK LAST ORDER BY c.buffer_gets, c.sql_id, c.child_number) AS sql_id, " //$NON-NLS-1$
        + "MAX(c.parsing_schema_name) KEEP (DENSE_RANK LAST ORDER BY c.buffer_gets, c.sql_id, c.child_number) AS schema_name, " //$NON-NLS-1$
        + "MAX(c.predicates) KEEP (DENSE_RANK LAST ORDER BY c.buffer_gets, c.sql_id, c.child_number) AS predicates " //$NON-NLS-1$
        + "FROM (SELECT p.object_name, p.sql_id, p.child_number, q.executions, q.buffer_gets, q.parsing_schema_name, " //$NON-NLS-1$
        + "MAX(SUBSTR(p.filter_predicates, 1, 1000)) AS predicates FROM v$sql_plan p " //$NON-NLS-1$
        + "JOIN v$sql q ON q.sql_id = p.sql_id AND q.child_number = p.child_number " //$NON-NLS-1$
        + "WHERE p.operation = 'TABLE ACCESS' AND p.options LIKE '%FULL' AND p.filter_predicates IS NOT NULL AND p.object_owner = ? " //$NON-NLS-1$
        + "AND q.parsing_schema_name <> 'SYS' " //$NON-NLS-1$
        + "GROUP BY p.object_name, p.sql_id, p.child_number, q.executions, q.buffer_gets, q.parsing_schema_name) c " //$NON-NLS-1$
        + "LEFT JOIN all_tables t ON t.owner = ? AND t.table_name = c.object_name " //$NON-NLS-1$
        + "WHERE t.num_rows > ? OR t.num_rows IS NULL GROUP BY c.object_name) g " //$NON-NLS-1$
        + "LEFT JOIN v$sqlstats s ON s.sql_id = g.sql_id ORDER BY g.reads DESC"; //$NON-NLS-1$

    @NotNull
    private final OracleDataSource dataSource;

    public OraclePerformanceDialect(@NotNull OracleDataSource dataSource) {
        this.dataSource = dataSource;
    }

    @NotNull
    @Override
    public String getScopeLabel() {
        return PerformanceMessages.perf_col_schema;
    }

    @NotNull
    @Override
    public List<StatementOrder> getOrders() {
        return List.of(StatementOrder.values());
    }

    @NotNull
    @Override
    protected List<String> getOwnMarks() {
        return List.of(
            "v$sqlarea", //$NON-NLS-1$
            "v$sql_plan", //$NON-NLS-1$
            "v$index_usage_info", //$NON-NLS-1$
            "all_ind_expressions WHERE table_owner", //$NON-NLS-1$
            "all_ind_columns WHERE table_owner", //$NON-NLS-1$
            "all_indexes WHERE table_owner", //$NON-NLS-1$
            "all_constraints WHERE owner", //$NON-NLS-1$
            "all_cons_columns cc ON cc.owner", //$NON-NLS-1$
            "dba_segments WHERE segment_type"); //$NON-NLS-1$
    }

    @Nullable
    @Override
    protected String getMissingRight(@NotNull SQLException error) {
        return error.getErrorCode() == TABLE_NOT_FOUND || error.getErrorCode() == INSUFFICIENT_PRIVILEGES
            ? "SELECT_CATALOG_ROLE" : null; //$NON-NLS-1$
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
        List<String> schemas = new ArrayList<>();
        String[] schema = {request.database()};
        IndexFindings[] indexes = new IndexFindings[1];
        PerformanceFindings duplicates = check(monitor, session, PerformanceCheck.DUPLICATE_INDEXES, PerformanceMessages.perf_idx_none_duplicate,
            findings -> getIndexes(session, indexes, schemas, schema).readDuplicates(findings, request.limit(), null));
        PerformanceFindings unused = check(monitor, session, PerformanceCheck.UNUSED_INDEXES, PerformanceMessages.perf_idx_none_unused, findings -> {
            if (!dataSource.isServerVersionAtLeast(12, 2)) {
                findings.setNotChecked(PerformanceMessages.perf_ora_index_version);
                return;
            }
            if ("0".equals(AdminSql.queryString(session, "SELECT index_stats_enabled FROM v$index_usage_info"))) { //$NON-NLS-1$ //$NON-NLS-2$
                findings.setNotChecked(PerformanceMessages.perf_ora_index_off);
                return;
            }
            IndexFindings list = getIndexes(session, indexes, schemas, schema);
            findings.setSource("DBA_INDEX_USAGE (" + schema[0] + ")"); //$NON-NLS-1$ //$NON-NLS-2$
            findings.addNote(PerformanceMessages.perf_ora_index_note);
            list.readUnused(findings, request.limit());
        });
        PerformanceFindings scans = check(monitor, session, PerformanceCheck.FULL_SCANS, PerformanceMessages.perf_scan_none, findings -> {
            findSchema(session, schemas, schema);
            readFullScans(session, request, schema[0], findings);
        });
        return new PerformanceReport(createGrids(List.of(blocked, statements, duplicates, unused, scans)), schemas, schema[0], null);
    }

    /**
     * Settles whose indexes are read: the choice of the user, or the current schema of the session.
     */
    private void findSchema(@NotNull JDBCSession session, @NotNull List<String> schemas, @NotNull String[] schema) throws SQLException {
        if (schemas.isEmpty()) {
            schemas.addAll(AdminSql.queryStrings(session, "SELECT username FROM all_users WHERE " //$NON-NLS-1$
                + new OracleMaintenanceDialect(dataSource).userSchemas("username") //$NON-NLS-1$
                + " OR username = SYS_CONTEXT('USERENV', 'CURRENT_SCHEMA') ORDER BY username")); //$NON-NLS-1$
            if (!schemas.contains(schema[0])) {
                schema[0] = AdminSql.queryString(session, "SELECT SYS_CONTEXT('USERENV', 'CURRENT_SCHEMA') FROM dual"); //$NON-NLS-1$
            }
        }
    }

    // The definitions of the first list that could read them serve the other
    @NotNull
    private IndexFindings getIndexes(
        @NotNull JDBCSession session,
        @NotNull IndexFindings[] indexes,
        @NotNull List<String> schemas,
        @NotNull String[] schema
    ) throws DBException, SQLException {
        if (indexes[0] == null) {
            findSchema(session, schemas, schema);
            indexes[0] = createIndexFindings(session, UnaryOperator.identity(), schema[0], schema[0]);
        }
        return indexes[0];
    }

    private void readFullScans(
        @NotNull JDBCSession session,
        @NotNull PerformanceReport.Request request,
        @NotNull String schema,
        @NotNull PerformanceFindings findings
    ) throws SQLException {
        findings.setSource("V$SQL_PLAN (" + schema + ")"); //$NON-NLS-1$ //$NON-NLS-2$
        String[] start = queryRow(session, INSTANCE_START_SQL);
        findings.setSince(start == null ? null : start[0]);
        findings.addNote(PerformanceMessages.perf_ora_scan_note);
        findings.addNote(NLS.bind(PerformanceMessages.perf_ora_scan_rows, LARGE_TABLE_ROWS));
        List<PerformanceFindings.Row> rows = new ArrayList<>();
        query(session, FULL_SCANS_SQL, rs -> {
            String text = rs.getString(7);
            rows.add(new PerformanceFindings.Row(text == null ? null : new PerformanceReport.Statement(rs.getString(6), text), text,
                schema + "." + rs.getString(1), rs.getLong(2), rs.getLong(3), AdminSql.getLong(rs, 4), rs.getString(5), //$NON-NLS-1$
                text == null ? PerformanceMessages.perf_no_text : text));
        }, schema, schema, LARGE_TABLE_ROWS);
        findings.setRows(List.of(
            SpaceColumn.text(PerformanceMessages.perf_col_table),
            SpaceColumn.count(PerformanceMessages.perf_col_runs),
            new SpaceColumn(PerformanceMessages.perf_col_page_reads, SpaceColumn.Kind.COUNT, PerformanceMessages.perf_col_page_reads_tip),
            SpaceColumn.count(PerformanceMessages.perf_col_table_rows),
            SpaceColumn.text(PerformanceMessages.perf_col_filter_predicate),
            SpaceColumn.text(PerformanceMessages.perf_col_statement)), rows, request.limit());
    }

    private void readStatements(@NotNull JDBCSession session, @NotNull PerformanceReport.Request request, @NotNull PerformanceFindings findings)
        throws SQLException {
        findings.setColumns(List.of(
            SpaceColumn.text(PerformanceMessages.perf_col_statement),
            SpaceColumn.text(PerformanceMessages.perf_col_schema),
            SpaceColumn.count(PerformanceMessages.perf_col_runs),
            SpaceColumn.decimal(PerformanceMessages.perf_col_total),
            SpaceColumn.decimal(PerformanceMessages.perf_col_average),
            SpaceColumn.decimal(PerformanceMessages.perf_col_cpu),
            SpaceColumn.decimal(PerformanceMessages.perf_col_lock_wait),
            new SpaceColumn(PerformanceMessages.perf_col_page_reads, SpaceColumn.Kind.COUNT, PerformanceMessages.perf_col_page_reads_tip),
            SpaceColumn.count(PerformanceMessages.perf_col_rows),
            SpaceColumn.text(PerformanceMessages.perf_col_last_run)));
        findings.setSource("V$SQLAREA"); //$NON-NLS-1$
        String[] start = queryRow(session, INSTANCE_START_SQL);
        findings.setSince(start == null ? null : start[0]);
        findings.addNote(PerformanceMessages.perf_ora_note);
        String order = switch (request.order()) {
            case TOTAL_TIME -> "SUM(elapsed_time)"; //$NON-NLS-1$
            case AVERAGE_TIME -> "SUM(elapsed_time) / NULLIF(SUM(executions), 0)"; //$NON-NLS-1$
            case CPU_TIME -> "SUM(cpu_time)"; //$NON-NLS-1$
            case READS -> "SUM(buffer_gets)"; //$NON-NLS-1$
            case RUNS -> "SUM(executions)"; //$NON-NLS-1$
        };
        query(session, String.format(STATEMENTS_SQL, order), rs -> {
            long runs = rs.getLong(1);
            double elapsed = rs.getDouble(2);
            String schema = rs.getString(8);
            addStatement(findings, request.limit(), schema, rs.getString(9), null, schema, runs, elapsed, runs == 0 ? null : elapsed / runs,
                rs.getDouble(3), rs.getDouble(4), AdminSql.getLong(rs, 5), AdminSql.getLong(rs, 6), rs.getString(7));
        }, request.limit() + OWN_STATEMENTS);
    }
}
