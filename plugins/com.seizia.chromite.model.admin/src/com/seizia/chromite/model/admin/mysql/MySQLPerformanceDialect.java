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

import java.sql.SQLException;
import java.util.List;
import java.util.Set;

/**
 * MySQL·MariaDB의 성능 보고.
 *
 * 설계:
 * <ul>
 *     <li>원천은 {@code performance_schema}다. MariaDB는 기본으로 꺼져 있고, 꺼져 있으면 표가 오류 없이 비어 "느린 문장이 없다"로 읽히므로 먼저 묻는다.</li>
 *     <li>걸린 시간에 잠금 대기가 들어 있어 따로 보인다. 다른 세션을 기다린 문장이 맨 위에 오르는 일이 흔하다. CPU 시간은 서버가 문장별로 세지 않는다.</li>
 *     <li>표에는 값을 지운 글({@code DIGEST_TEXT})을 두고, 쿼리 창에는 서버가 남긴 실제 문장 하나(MySQL 8 {@code QUERY_SAMPLE_TEXT})를 연다.
 *     값을 지운 글은 실행할 수 없다. 서버가 뒤를 자른 문장("..."로 끝남)은 열지 않고 값을 지운 글을 연다. 주석 가운데서 잘리면 WHERE가 없는 문장이
 *     그대로 실행된다.</li>
 * </ul>
 *
 * 변경 이력:
 * - 2026-12-27 최초 작성 (작업 898, docs/chromite/performance-report.md)
 */
public class MySQLPerformanceDialect extends PerformanceDialect {

    // Access denied: to the database, the table, the column, and a missing global privilege
    private static final Set<Integer> PERMISSION_ERRORS = Set.of(1044, 1142, 1143, 1227);

    private static final String STATEMENTS_SQL = "SELECT COUNT_STAR, SUM_TIMER_WAIT / 1000000000, AVG_TIMER_WAIT / 1000000000, " //$NON-NLS-1$
        + "SUM_LOCK_TIME / 1000000000, SUM_ROWS_EXAMINED, SUM_ROWS_SENT, DATE_FORMAT(LAST_SEEN, '%%Y-%%m-%%d %%H:%%i:%%s'), SCHEMA_NAME, DIGEST_TEXT, %s " //$NON-NLS-1$
        + "FROM performance_schema.events_statements_summary_by_digest WHERE COUNT_STAR > 0 AND DIGEST IS NOT NULL ORDER BY %s DESC LIMIT ?"; //$NON-NLS-1$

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
    protected String getOwnMark() {
        return "events_statements_summary_by_digest"; //$NON-NLS-1$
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
        return new PerformanceReport(createGrids(List.of(blocked, statements)), List.of(), null, null);
    }

    private void readStatements(@NotNull JDBCSession session, @NotNull PerformanceReport.Request request, @NotNull PerformanceFindings findings)
        throws SQLException {
        String[] enabled = queryRow(session, "SELECT @@performance_schema"); //$NON-NLS-1$
        if (enabled == null || !"1".equals(enabled[0])) { //$NON-NLS-1$
            findings.setNotChecked(PerformanceMessages.perf_my_schema_off);
            return;
        }
        String[] consumer = queryRow(session,
            "SELECT ENABLED FROM performance_schema.setup_consumers WHERE NAME = 'statements_digest'"); //$NON-NLS-1$
        if (consumer != null && !"YES".equals(consumer[0])) { //$NON-NLS-1$
            findings.setNotChecked(PerformanceMessages.perf_my_digest_off);
            return;
        }
        findings.setColumns(List.of(
            SpaceColumn.text(PerformanceMessages.perf_col_statement),
            SpaceColumn.text(PerformanceMessages.perf_col_database),
            SpaceColumn.count(PerformanceMessages.perf_col_runs),
            SpaceColumn.decimal(PerformanceMessages.perf_col_total),
            SpaceColumn.decimal(PerformanceMessages.perf_col_average),
            SpaceColumn.decimal(PerformanceMessages.perf_col_lock_wait),
            SpaceColumn.count(PerformanceMessages.perf_col_rows_read),
            SpaceColumn.count(PerformanceMessages.perf_col_rows),
            SpaceColumn.text(PerformanceMessages.perf_col_last_run)));
        findings.setSource("performance_schema"); //$NON-NLS-1$
        // The row without a digest counts the statements that found no place in the table
        String[] since = queryRow(session, "SELECT DATE_FORMAT(MIN(FIRST_SEEN), '%Y-%m-%d %H:%i:%s'), " //$NON-NLS-1$
            + "SUM(CASE WHEN DIGEST IS NULL THEN COUNT_STAR ELSE 0 END) FROM performance_schema.events_statements_summary_by_digest"); //$NON-NLS-1$
        findings.setSince(since == null ? null : since[0]);
        if (since != null && since[1] != null && !"0".equals(since[1])) { //$NON-NLS-1$
            findings.addNote(NLS.bind(PerformanceMessages.perf_my_digests_full, since[1]));
        }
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
            addStatement(findings, request.limit(), database, rs.getString(9), rs.getString(10), database, rs.getLong(1), rs.getDouble(2),
                rs.getDouble(3), rs.getDouble(4), AdminSql.getLong(rs, 5), AdminSql.getLong(rs, 6), rs.getString(7));
        }, request.limit() + OWN_STATEMENTS);
    }
}
