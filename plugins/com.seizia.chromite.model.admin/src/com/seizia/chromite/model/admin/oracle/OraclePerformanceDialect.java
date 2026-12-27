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

import com.seizia.chromite.model.admin.AdminSql;
import com.seizia.chromite.model.admin.ServerAdminProfile;
import com.seizia.chromite.model.admin.performance.PerformanceCheck;
import com.seizia.chromite.model.admin.performance.PerformanceDialect;
import com.seizia.chromite.model.admin.performance.PerformanceFindings;
import com.seizia.chromite.model.admin.performance.PerformanceMessages;
import com.seizia.chromite.model.admin.performance.PerformanceReport;
import com.seizia.chromite.model.admin.performance.StatementOrder;
import com.seizia.chromite.model.admin.space.SpaceColumn;
import com.seizia.chromite.model.exec.jdbc.JDBCSession;
import com.seizia.chromite.model.runtime.DBRProgressMonitor;
import org.jkiss.code.NotNull;
import org.jkiss.code.Nullable;

import java.sql.SQLException;
import java.util.List;

/**
 * Oracle의 성능 보고.
 *
 * 설계:
 * <ul>
 *     <li>{@code V$SQLAREA}와 {@code V$SQLSTATS}(공유 풀의 커서)만 읽는다. {@code DBA_HIST_*}, {@code V$ACTIVE_SESSION_HISTORY}, {@code V$SQL_MONITOR}는
 *     Diagnostics·Tuning Pack이 필요해 읽지 않는다.</li>
 *     <li>SYS가 실행한 문장(사전 관리)은 뺀다. 사용자가 고칠 수 없는 문장이 목록을 채운다.</li>
 *     <li>잠금 대기는 {@code APPLICATION_WAIT_TIME}이다(대기 분류 Application, 대부분 행·테이블 잠금).</li>
 * </ul>
 *
 * 변경 이력:
 * - 2026-12-27 최초 작성 (작업 898, docs/chromite/performance-report.md)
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

    @NotNull
    @Override
    public List<StatementOrder> getOrders() {
        return List.of(StatementOrder.values());
    }

    @NotNull
    @Override
    protected String getOwnMark() {
        return "v$sqlarea"; //$NON-NLS-1$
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
        return new PerformanceReport(createGrids(List.of(blocked, statements)), List.of(), null, null);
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
        String[] start = queryRow(session, "SELECT TO_CHAR(startup_time, 'YYYY-MM-DD HH24:MI:SS') FROM v$instance"); //$NON-NLS-1$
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
