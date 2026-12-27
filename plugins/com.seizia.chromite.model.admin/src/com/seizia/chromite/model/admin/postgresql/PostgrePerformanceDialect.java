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
package com.seizia.chromite.model.admin.postgresql;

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

/**
 * PostgreSQL의 성능 보고.
 *
 * 설계:
 * <ul>
 *     <li>문장 통계는 확장 {@code pg_stat_statements}에만 있다. 서버 설정({@code shared_preload_libraries})과 다시 시작이 필요해 켜는 명령을 두지 않고
 *     무엇이 없는지만 알린다. 확장이 {@code search_path} 밖의 스키마에 있어도 읽도록 스키마를 붙인다.</li>
 *     <li>열 이름은 확장 판에 따라 다르다({@code total_time}이 1.8에서 {@code total_exec_time}이 됨). 서버를 올리고 확장을 올리지 않으면 옛 열이 남으므로
 *     서버 버전이 아니라 뷰의 열로 정한다.</li>
 *     <li>걸린 시간에 잠금 대기가 들어 있고 서버가 나누어 세지 않는다. CPU 시간도 없다.</li>
 *     <li>다른 사용자의 문장은 권한이 없으면 글이 가려진다. 행은 남기고 몇 개인지 알린다.</li>
 * </ul>
 *
 * 변경 이력:
 * - 2026-12-27 최초 작성 (작업 898, docs/chromite/performance-report.md)
 */
public class PostgrePerformanceDialect extends PerformanceDialect {

    private static final String INSUFFICIENT_PRIVILEGE = "42501"; //$NON-NLS-1$
    // object_not_in_prerequisite_state: the library was not loaded when the server started
    private static final String NOT_LOADED = "55000"; //$NON-NLS-1$
    private static final String HIDDEN_TEXT = "<insufficient privilege>"; //$NON-NLS-1$

    private static final String EXTENSION_SQL = "SELECT pg_catalog.current_database(), pg_catalog.quote_ident(n.nspname), " //$NON-NLS-1$
        + "(SELECT count(*) FROM pg_catalog.pg_attribute a JOIN pg_catalog.pg_class c ON c.oid = a.attrelid " //$NON-NLS-1$
        + "WHERE c.relnamespace = n.oid AND c.relname = 'pg_stat_statements' AND a.attname = 'total_exec_time'), " //$NON-NLS-1$
        + "(SELECT count(*) FROM pg_catalog.pg_class c WHERE c.relnamespace = n.oid AND c.relname = 'pg_stat_statements_info'), " //$NON-NLS-1$
        + "pg_catalog.current_setting('pg_stat_statements.track', true) " //$NON-NLS-1$
        + "FROM (SELECT 1) one LEFT JOIN pg_catalog.pg_extension e ON e.extname = 'pg_stat_statements' " //$NON-NLS-1$
        + "LEFT JOIN pg_catalog.pg_namespace n ON n.oid = e.extnamespace"; //$NON-NLS-1$

    private static final String STATEMENTS_SQL = "SELECT s.runs, s.elapsed, s.reads, s.returned, d.datname, s.query " //$NON-NLS-1$
        + "FROM (SELECT dbid, sum(calls) AS runs, sum(%s) AS elapsed, sum(shared_blks_hit + shared_blks_read) AS reads, sum(rows) AS returned, " //$NON-NLS-1$
        + "min(query) AS query FROM %s.pg_stat_statements GROUP BY dbid, queryid, CASE WHEN queryid IS NULL THEN userid END) s " //$NON-NLS-1$
        + "LEFT JOIN pg_catalog.pg_database d ON d.oid = s.dbid ORDER BY %s DESC LIMIT ?"; //$NON-NLS-1$

    @NotNull
    @Override
    public List<StatementOrder> getOrders() {
        return List.of(StatementOrder.TOTAL_TIME, StatementOrder.AVERAGE_TIME, StatementOrder.READS, StatementOrder.RUNS);
    }

    @NotNull
    @Override
    protected String getOwnMark() {
        return ".pg_stat_statements"; //$NON-NLS-1$
    }

    @Nullable
    @Override
    protected String getMissingRight(@NotNull SQLException error) {
        return INSUFFICIENT_PRIVILEGE.equals(error.getSQLState()) ? "pg_read_all_stats" : null; //$NON-NLS-1$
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
        String[] extension = queryRow(session, EXTENSION_SQL);
        if (extension == null || extension[1] == null) {
            findings.setNotChecked(NLS.bind(PerformanceMessages.perf_pg_not_installed, extension == null ? "" : extension[0])); //$NON-NLS-1$
            return;
        }
        String schema = extension[1];
        if ("none".equals(extension[4])) { //$NON-NLS-1$
            findings.setNotChecked(PerformanceMessages.perf_pg_track_none);
            return;
        }
        findings.setColumns(List.of(
            SpaceColumn.text(PerformanceMessages.perf_col_statement),
            SpaceColumn.text(PerformanceMessages.perf_col_database),
            SpaceColumn.count(PerformanceMessages.perf_col_runs),
            SpaceColumn.decimal(PerformanceMessages.perf_col_total),
            SpaceColumn.decimal(PerformanceMessages.perf_col_average),
            new SpaceColumn(PerformanceMessages.perf_col_page_reads, SpaceColumn.Kind.COUNT, PerformanceMessages.perf_col_page_reads_tip),
            SpaceColumn.count(PerformanceMessages.perf_col_rows)));
        findings.setSource("pg_stat_statements"); //$NON-NLS-1$
        int[] hidden = {0};
        try {
            if (!"0".equals(extension[3])) { //$NON-NLS-1$
                String[] info = queryRow(session, "SELECT pg_catalog.to_char(stats_reset, 'YYYY-MM-DD HH24:MI:SS'), dealloc FROM " //$NON-NLS-1$
                    + schema + ".pg_stat_statements_info"); //$NON-NLS-1$
                findings.setSince(info == null ? null : info[0]);
                if (info != null && info[1] != null && !"0".equals(info[1])) { //$NON-NLS-1$
                    findings.addNote(NLS.bind(PerformanceMessages.perf_pg_dealloc, info[1]));
                }
            }
            String time = "0".equals(extension[2]) ? "total_time" : "total_exec_time"; //$NON-NLS-1$ //$NON-NLS-2$ //$NON-NLS-3$
            String order = switch (request.order()) {
                case AVERAGE_TIME -> "s.elapsed / NULLIF(s.runs, 0)"; //$NON-NLS-1$
                case READS -> "s.reads"; //$NON-NLS-1$
                case RUNS -> "s.runs"; //$NON-NLS-1$
                default -> "s.elapsed"; //$NON-NLS-1$
            };
            query(session, String.format(STATEMENTS_SQL, time, schema, order), rs -> {
                long runs = rs.getLong(1);
                double elapsed = rs.getDouble(2);
                String text = rs.getString(6);
                if (HIDDEN_TEXT.equals(text)) {
                    hidden[0]++;
                    text = null;
                }
                String database = rs.getString(5);
                addStatement(findings, request.limit(), database, text, null, database, runs, elapsed, runs == 0 ? null : elapsed / runs,
                    AdminSql.getLong(rs, 3), AdminSql.getLong(rs, 4));
            }, request.limit() + OWN_STATEMENTS);
        } catch (SQLException e) {
            if (NOT_LOADED.equals(e.getSQLState())) {
                findings.setNotChecked(PerformanceMessages.perf_pg_not_loaded);
                return;
            }
            throw e;
        }
        findings.addNote(PerformanceMessages.perf_pg_time_note);
        if (hidden[0] > 0) {
            findings.addNote(NLS.bind(PerformanceMessages.perf_pg_hidden, hidden[0]));
        }
    }
}
