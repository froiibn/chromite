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
import com.seizia.chromite.model.admin.indexes.IndexDefinition;
import com.seizia.chromite.model.admin.performance.IndexFindings;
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
import com.seizia.chromite.utils.GeneralUtils;
import org.eclipse.osgi.util.NLS;
import org.jkiss.code.NotNull;
import org.jkiss.code.Nullable;

import java.sql.SQLException;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;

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
 *     <li>제안 인덱스에는 같은 열로 시작하는 기존 인덱스를 함께 보인다. 서버는 있는 인덱스와 비교하지 않고 제안한다. 스크립트는 열기만 한다.</li>
 *     <li>인덱스 목록은 고른 데이터베이스의 {@code sp_executesql}로 읽는다. 세션의 데이터베이스는 옮기지 않는다.</li>
 * </ul>
 *
 * 변경 이력:
 * - 2026-12-27 최초 작성 (작업 898, docs/chromite/performance-report.md)
 * - 2026-12-27 인덱스, 문장 앞의 매개 변수 목록을 열에서 뺌 (작업 898)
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

    private static final String SERVER_START_SQL = "SELECT CONVERT(varchar(19), sqlserver_start_time, 120) FROM sys.dm_os_sys_info"; //$NON-NLS-1$

    // Names come from the catalog, not from OBJECT_NAME, and the wait for the schema change of another session ends
    private static final String SUGGESTIONS_SQL = "SET LOCK_TIMEOUT 3000; SELECT g.index_group_handle, s.name, o.name, u.user_seeks + u.user_scans, " //$NON-NLS-1$
        + "u.avg_total_user_cost, u.avg_user_impact, CONVERT(varchar(19), CASE WHEN u.last_user_scan IS NULL OR u.last_user_seek > u.last_user_scan " //$NON-NLS-1$
        + "THEN u.last_user_seek ELSE u.last_user_scan END, 120), c.column_name, c.column_usage " //$NON-NLS-1$
        + "FROM sys.dm_db_missing_index_details d JOIN sys.dm_db_missing_index_groups g ON g.index_handle = d.index_handle " //$NON-NLS-1$
        + "JOIN sys.dm_db_missing_index_group_stats u ON u.group_handle = g.index_group_handle " //$NON-NLS-1$
        + "JOIN sys.objects o WITH (NOLOCK) ON o.object_id = d.object_id AND o.type = 'U' " //$NON-NLS-1$
        + "JOIN sys.schemas s WITH (NOLOCK) ON s.schema_id = o.schema_id " //$NON-NLS-1$
        + "CROSS APPLY sys.dm_db_missing_index_columns(d.index_handle) c WHERE d.database_id = DB_ID() " //$NON-NLS-1$
        + "ORDER BY u.avg_total_user_cost * u.avg_user_impact * (u.user_seeks + u.user_scans) DESC, g.index_group_handle, c.column_id"; //$NON-NLS-1$

    // Length of an identifier
    private static final int MAX_NAME = 128;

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
    protected List<String> getOwnMarks() {
        return List.of(
            "sys.dm_exec_query_stats", //$NON-NLS-1$
            "sqlserver_start_time, 120) FROM sys.dm_os_sys_info", //$NON-NLS-1$
            "source_database_id IS NULL AND HAS_DBACCESS(name)", //$NON-NLS-1$
            "sys.query_store_", //$NON-NLS-1$
            "sys.database_query_store_options", //$NON-NLS-1$
            "sys.dm_db_missing_index_", //$NON-NLS-1$
            "sys.dm_db_index_usage_stats", //$NON-NLS-1$
            "sys.dm_db_partition_stats GROUP BY", //$NON-NLS-1$
            "sys.indexes i WITH (NOLOCK)", //$NON-NLS-1$
            "sys.foreign_keys fk WITH (NOLOCK)", //$NON-NLS-1$
            "filter_definition FROM sys.indexes WITH (NOLOCK)"); //$NON-NLS-1$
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
        IndexFindings[] indexes = new IndexFindings[1];
        List<PerformanceFindings> checks = new ArrayList<>();
        checks.add(checkBlockedSessions(monitor, session, profile));
        checks.add(check(monitor, session, PerformanceCheck.STATEMENTS, PerformanceMessages.perf_statements_none, findings -> {
            findDatabase(session, databases, database);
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
        checks.add(checkIndexes(monitor, session, PerformanceCheck.SUGGESTED_INDEXES, PerformanceMessages.perf_idx_none_suggested,
            indexes, databases, database, (list, findings) -> {
                readServerStart(session, "sys.dm_db_missing_index_group_stats", database[0], findings); //$NON-NLS-1$
                readSuggestions(session, request, database[0], list, findings);
            }));
        checks.add(checkIndexes(monitor, session, PerformanceCheck.DUPLICATE_INDEXES, PerformanceMessages.perf_idx_none_duplicate,
            indexes, databases, database, (list, findings) ->
                list.readDuplicates(findings, request.limit(), PerformanceMessages.perf_idx_clustered_key)));
        checks.add(checkIndexes(monitor, session, PerformanceCheck.UNUSED_INDEXES, PerformanceMessages.perf_idx_none_unused,
            indexes, databases, database, (list, findings) -> {
                readServerStart(session, "sys.dm_db_index_usage_stats", database[0], findings); //$NON-NLS-1$
                list.readUnused(findings, request.limit());
            }));
        return new PerformanceReport(createGrids(checks), databases, database[0], supportsQueryStore() ? source[0] : null);
    }

    /**
     * Settles which database is looked into: the choice of the user, or that of the session, or the first one.
     */
    private static void findDatabase(@NotNull JDBCSession session, @NotNull List<String> databases, @NotNull String[] database) throws SQLException {
        if (databases.isEmpty()) {
            databases.addAll(AdminSql.queryStrings(session, DATABASES_SQL));
            if (database[0] == null || !databases.contains(database[0])) {
                String current = AdminSql.queryString(session, "SELECT DB_NAME()"); //$NON-NLS-1$
                database[0] = databases.contains(current) ? current : databases.isEmpty() ? null : databases.get(0);
            }
        }
    }

    /**
     * Fills a list from the indexes of the chosen database.
     */
    @FunctionalInterface
    private interface IndexReading {
        void read(@NotNull IndexFindings indexes, @NotNull PerformanceFindings findings) throws SQLException;
    }

    /**
     * @param indexes the definitions of the first list that could read them serve the others
     */
    @NotNull
    private PerformanceFindings checkIndexes(
        @NotNull DBRProgressMonitor monitor,
        @NotNull JDBCSession session,
        @NotNull PerformanceCheck check,
        @NotNull String emptyText,
        @NotNull IndexFindings[] indexes,
        @NotNull List<String> databases,
        @NotNull String[] database,
        @NotNull IndexReading reading
    ) {
        return check(monitor, session, check, emptyText, findings -> {
            findDatabase(session, databases, database);
            if (database[0] == null) {
                findings.setNotChecked(PerformanceMessages.perf_ms_no_database);
                return;
            }
            if (indexes[0] == null) {
                indexes[0] = createIndexFindings(session, sql -> inDatabase(database[0], sql), null, database[0]);
            }
            reading.read(indexes[0], findings);
        });
    }

    private static void readServerStart(
        @NotNull JDBCSession session,
        @NotNull String view,
        @NotNull String database,
        @NotNull PerformanceFindings findings
    ) throws SQLException {
        findings.setSource(view + " (" + database + ")"); //$NON-NLS-1$ //$NON-NLS-2$
        String[] start = queryRow(session, SERVER_START_SQL);
        findings.setSince(start == null ? null : start[0]);
    }

    private static final class Suggestion {
        private final List<String> equality = new ArrayList<>();
        private final List<String> inequality = new ArrayList<>();
        private final List<String> included = new ArrayList<>();
        private String schema;
        private String table;
        private long uses;
        private double cost;
        private double impact;
        private String lastUse;
    }

    /**
     * What the optimizer would have used, the largest saving first, each with the indexes the table already has for one of its columns. The
     * server compares with none of them.
     */
    private void readSuggestions(
        @NotNull JDBCSession session,
        @NotNull PerformanceReport.Request request,
        @NotNull String database,
        @NotNull IndexFindings indexes,
        @NotNull PerformanceFindings findings
    ) throws SQLException {
        Map<Long, Suggestion> suggestions = new LinkedHashMap<>();
        query(session, inDatabase(database, SUGGESTIONS_SQL), rs -> {
            Suggestion suggestion = suggestions.computeIfAbsent(rs.getLong(1), id -> new Suggestion());
            suggestion.schema = rs.getString(2);
            suggestion.table = rs.getString(3);
            suggestion.uses = rs.getLong(4);
            suggestion.cost = rs.getDouble(5);
            suggestion.impact = rs.getDouble(6);
            suggestion.lastUse = rs.getString(7);
            List<String> columns = switch (rs.getString(9)) {
                case "EQUALITY" -> suggestion.equality; //$NON-NLS-1$
                case "INEQUALITY" -> suggestion.inequality; //$NON-NLS-1$
                default -> suggestion.included;
            };
            columns.add(rs.getString(8));
        });
        Map<List<String>, List<IndexDefinition>> tables = indexes.getDefinitions().stream()
            .collect(Collectors.groupingBy(index -> List.of(index.schema(), index.tableName())));
        List<PerformanceFindings.Row> rows = new ArrayList<>();
        for (Suggestion suggestion : suggestions.values()) {
            List<IndexDefinition> existing = tables.getOrDefault(List.of(suggestion.schema, suggestion.table), List.of());
            // Without an equality the range on one column decides which index helps
            List<String> first = suggestion.equality.isEmpty() ? suggestion.inequality : suggestion.equality;
            List<IndexDefinition> similar = existing.stream()
                .filter(index -> !index.keys().isEmpty() && first.contains(index.keys().get(0).text()))
                .toList();
            String script = createScript(suggestion, existing, similar);
            rows.add(new PerformanceFindings.Row(new PerformanceReport.Statement(database, script), script,
                suggestion.schema + "." + suggestion.table, //$NON-NLS-1$
                join(suggestion.equality),
                join(suggestion.inequality),
                join(suggestion.included),
                similar.isEmpty() ? PerformanceMessages.perf_idx_similar_none
                    : similar.stream().map(IndexDefinition::name).collect(Collectors.joining(", ")), //$NON-NLS-1$
                suggestion.uses,
                suggestion.cost,
                suggestion.impact,
                suggestion.lastUse));
        }
        if (!rows.isEmpty()) {
            findings.addNote(PerformanceMessages.perf_ms_suggested_note);
        }
        findings.setRows(List.of(
            SpaceColumn.text(PerformanceMessages.perf_col_table),
            SpaceColumn.text(PerformanceMessages.perf_col_equality),
            SpaceColumn.text(PerformanceMessages.perf_col_inequality),
            SpaceColumn.text(PerformanceMessages.perf_col_included),
            new SpaceColumn(PerformanceMessages.perf_col_similar, SpaceColumn.Kind.TEXT, PerformanceMessages.perf_col_similar_tip),
            new SpaceColumn(PerformanceMessages.perf_col_uses, SpaceColumn.Kind.COUNT, PerformanceMessages.perf_col_uses_tip),
            new SpaceColumn(PerformanceMessages.perf_col_cost, SpaceColumn.Kind.DECIMAL, PerformanceMessages.perf_col_cost_tip),
            new SpaceColumn(PerformanceMessages.perf_col_impact, SpaceColumn.Kind.PERCENT, PerformanceMessages.perf_col_impact_tip),
            SpaceColumn.text(PerformanceMessages.perf_col_last_use)), rows, request.limit());
    }

    @Nullable
    private static String join(@NotNull List<String> names) {
        return names.isEmpty() ? null : String.join(", ", names); //$NON-NLS-1$
    }

    /**
     * The statement that creates a suggested index. It is only opened, never run.
     */
    @NotNull
    private static String createScript(
        @NotNull Suggestion suggestion,
        @NotNull List<IndexDefinition> existing,
        @NotNull List<IndexDefinition> similar
    ) {
        List<String> keys = new ArrayList<>(suggestion.equality);
        keys.addAll(suggestion.inequality);
        StringBuilder script = new StringBuilder(comment(PerformanceMessages.perf_ms_script_source));
        for (IndexDefinition index : similar) {
            script.append(comment(NLS.bind(PerformanceMessages.perf_ms_script_similar, IndexFindings.describe(index))));
        }
        script.append("CREATE NONCLUSTERED INDEX ").append(quote(createName(suggestion.table, keys, existing))) //$NON-NLS-1$
            .append("\nON ").append(quote(suggestion.schema)).append('.').append(quote(suggestion.table)) //$NON-NLS-1$
            .append(" (").append(quoteAll(keys)).append(')'); //$NON-NLS-1$
        if (!suggestion.included.isEmpty()) {
            script.append("\nINCLUDE (").append(quoteAll(suggestion.included)).append(')'); //$NON-NLS-1$
        }
        return script.append(";\n").toString(); //$NON-NLS-1$
    }

    // A name or a filter may contain a line break, and what follows it would be a statement of the script
    @NotNull
    private static String comment(@NotNull String text) {
        StringBuilder line = new StringBuilder("-- "); //$NON-NLS-1$
        text.codePoints().forEach(c -> line.appendCodePoint(Character.isISOControl(c) || c == 0x2028 || c == 0x2029 ? ' ' : c));
        return line.append('\n').toString();
    }

    @NotNull
    private static String quoteAll(@NotNull List<String> names) {
        return names.stream().map(SQLServerPerformanceDialect::quote).collect(Collectors.joining(", ")); //$NON-NLS-1$
    }

    @NotNull
    private static String createName(@NotNull String table, @NotNull List<String> keys, @NotNull List<IndexDefinition> existing) {
        String full = "IX_" + table + "_" + String.join("_", keys); //$NON-NLS-1$ //$NON-NLS-2$ //$NON-NLS-3$
        String name = GeneralUtils.truncateText(full, MAX_NAME);
        for (int i = 2; isTaken(name, existing); i++) {
            String suffix = "_" + i; //$NON-NLS-1$
            name = GeneralUtils.truncateText(full, MAX_NAME - suffix.length()) + suffix;
        }
        return name;
    }

    private static boolean isTaken(@NotNull String name, @NotNull List<IndexDefinition> indexes) {
        return indexes.stream().anyMatch(index -> index.name().equalsIgnoreCase(name));
    }

    /**
     * Query Store puts the parameters of a parameterized statement in front of it: {@code (@P0 int,@P1 nvarchar(4000))SELECT …}.
     */
    @NotNull
    @Override
    protected String getStatement(@NotNull String text) {
        int start = skipSpaces(text, 0);
        if (start >= text.length() || text.charAt(start) != '(') {
            return text;
        }
        int name = skipSpaces(text, start + 1);
        if (name >= text.length() || text.charAt(name) != '@') {
            return text;
        }
        int depth = 0;
        char quote = 0;
        for (int i = start; i < text.length(); i++) {
            char c = text.charAt(i);
            if (quote != 0) {
                // A doubled quote ends the text and starts it again
                if (c == quote) {
                    quote = 0;
                }
            } else if (c == '\'' || c == '"') {
                quote = c;
            } else if (c == '[') {
                quote = ']';
            } else if (c == '(') {
                depth++;
            } else if (c == ')' && --depth == 0) {
                String statement = text.substring(i + 1).strip();
                return statement.isEmpty() ? text : statement;
            }
        }
        return text;
    }

    private static int skipSpaces(@NotNull String text, int position) {
        while (position < text.length() && Character.isWhitespace(text.charAt(position))) {
            position++;
        }
        return position;
    }

    private void readPlanCache(@NotNull JDBCSession session, @NotNull PerformanceReport.Request request, @NotNull PerformanceFindings findings)
        throws SQLException {
        String[] start = queryRow(session, SERVER_START_SQL);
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
