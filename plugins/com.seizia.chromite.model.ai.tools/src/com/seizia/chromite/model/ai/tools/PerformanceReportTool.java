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

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonNull;
import com.google.gson.JsonObject;
import com.seizia.chromite.model.DBPDataSource;
import com.seizia.chromite.model.DBPDataSourceContainer;
import com.seizia.chromite.model.admin.AdminGrid;
import com.seizia.chromite.model.admin.ServerAdminProfile;
import com.seizia.chromite.model.admin.performance.PerformanceCheck;
import com.seizia.chromite.model.admin.performance.PerformanceDialect;
import com.seizia.chromite.model.admin.performance.PerformanceReport;
import com.seizia.chromite.model.admin.performance.StatementOrder;
import com.seizia.chromite.model.admin.performance.StatementSource;
import com.seizia.chromite.model.admin.space.SpaceColumn;
import com.seizia.chromite.model.ai.AIFunctionDescriptor;
import com.seizia.chromite.model.ai.agent.AIToolArgumentException;
import com.seizia.chromite.model.ai.agent.AIToolCallContext;
import org.jkiss.code.NotNull;
import org.jkiss.code.Nullable;
import org.jkiss.dbeaver.DBException;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/**
 * getPerformanceReport: the report of Activity Monitor &gt; Performance for the model.
 *
 * 설계: 화면과 같은 {@link PerformanceDialect}를 부르고 답을 JSON으로 옮길 뿐이다. 도구가 따로 읽으면 화면과 Agent가 같은 인덱스를 두고 다른 말을 한다.
 * <ul>
 *     <li>열 이름과 이유는 화면의 글 그대로다(화면 언어). 모델의 답을 사용자가 화면에서 찾을 수 있다.</li>
 *     <li>서버가 모아 둔 문장의 값은 가린다({@link StatementLiterals}). 화면은 전체를 보인다.</li>
 *     <li>확인하지 못한 것은 다른 진단 도구처럼 {@link DiagnosticReport}에 적는다.</li>
 *     <li>SQL Server와 MySQL, Oracle의 {@code database}는 에이전트 세션을 옮기지 않고 보고서가 그 데이터베이스(스키마)를 읽게 한다. PostgreSQL은
 *     연결한 데이터베이스만 읽을 수 있어 그 데이터베이스의 에이전트 세션에서 읽는다.</li>
 * </ul>
 *
 * 변경 이력:
 * - 2026-12-27 최초 작성 (작업 899, docs/chromite/performance-report.md "Agent")
 */
public class PerformanceReportTool extends AgentTool {

    private static final int DEFAULT_ROWS = 20;

    @NotNull
    @Override
    protected JsonElement call(
        @NotNull AIToolCallContext context,
        @NotNull String toolId,
        @NotNull Map<String, Object> args
    ) throws DBException {
        DBPDataSourceContainer container = requireConnection(context);
        DBPDataSource dataSource = AgentSql.connect(context.getMonitor(), container);
        DbFamily family = DbFamily.of(container);
        PerformanceDialect dialect = PerformanceDialect.forDataSource(dataSource);
        if (dialect == null) {
            throw new DBException(toolId + " is not available for this server (supported: SQL Server, PostgreSQL 9.6+, MySQL, MariaDB, Oracle 10g+)." +
                " Query the server's system views with runReadOnlySql instead.");
        }
        AgentLimits limits = AgentLimits.of(args, DEFAULT_ROWS);
        String database = AgentArgs.getString(args, DiagnosticSqlTool.PARAM_DATABASE);
        PerformanceReport.Request request = new PerformanceReport.Request(
            family == DbFamily.POSTGRESQL ? null : database,
            getSource(args, family),
            getOrder(args, dialect),
            limits.maxRows());
        PerformanceReport report = AgentSql.run(context.getMonitor(), container, family == DbFamily.POSTGRESQL ? database : null,
            AgentSql.Mode.READ_ONLY, (connection, runner) -> {
                try (LockWaitLimit ignored = LockWaitLimit.set(connection, family)) {
                    ServerAdminProfile profile = ServerAdminProfile.forDataSource(dataSource);
                    profile.checkAccess(runner.getSession());
                    return dialect.read(context.getMonitor(), runner.getSession(), profile, request);
                }
            });
        if (context.getMonitor().isCanceled()) {
            throw new DBException("Canceled");
        }
        if (request.database() != null && !request.database().equalsIgnoreCase(report.database())) {
            throw new AIToolArgumentException("'" + request.database() + "' is not among what this report can read: " +
                String.join(", ", report.databases()));
        }
        JsonObject output = new JsonObject();
        output.addProperty("connection", container.getName());
        output.addProperty("family", family.getId());
        if (report.database() != null) {
            output.addProperty(family == DbFamily.ORACLE ? "schema" : "database", report.database());
        }
        if (report.source() != null) {
            output.addProperty("source", report.source() == StatementSource.QUERY_STORE ? "queryStore" : "planCache");
        }
        DiagnosticReport unknown = new DiagnosticReport();
        unknown.addTo(output);
        StatementLiterals literals = new StatementLiterals(dataSource, family);
        List<AdminGrid> lists = report.grids().subList(1, report.grids().size());
        output.add("checks", readChecks(report.grids().getFirst(), lists, unknown));
        for (AdminGrid list : lists) {
            if (list.getUnavailableReason() == null) {
                output.add(getKey(PerformanceCheck.valueOf(list.getId())), readList(list, literals, limits));
            }
        }
        unknown.finish(output);
        if (literals.isReplaced()) {
            JsonArray notes = new JsonArray();
            notes.add(StatementLiterals.NOTE);
            output.add("notes", notes);
        }
        return output;
    }

    @Override
    public boolean supports(@NotNull AIFunctionDescriptor tool, @NotNull DbFamily family) {
        return family != DbFamily.OTHER;
    }

    @Nullable
    private static StatementSource getSource(@NotNull Map<String, Object> args, @NotNull DbFamily family) throws AIToolArgumentException {
        String source = AgentArgs.getString(args, "source");
        if (source == null || source.isBlank()) {
            return null;
        }
        StatementSource value = switch (source.trim()) {
            case "planCache" -> StatementSource.PLAN_CACHE;
            case "queryStore" -> StatementSource.QUERY_STORE;
            default -> throw new AIToolArgumentException("Argument 'source' must be planCache or queryStore");
        };
        if (family != DbFamily.SQLSERVER) {
            throw new AIToolArgumentException("Argument 'source' is only for SQL Server: the other servers have one source");
        }
        return value;
    }

    @NotNull
    private static StatementOrder getOrder(@NotNull Map<String, Object> args, @NotNull PerformanceDialect dialect) throws AIToolArgumentException {
        String sortBy = AgentArgs.getString(args, "sortBy");
        if (sortBy == null || sortBy.isBlank()) {
            return StatementOrder.TOTAL_TIME;
        }
        StatementOrder order = switch (sortBy.trim()) {
            case "totalTime" -> StatementOrder.TOTAL_TIME;
            case "averageTime" -> StatementOrder.AVERAGE_TIME;
            case "cpuTime" -> StatementOrder.CPU_TIME;
            case "reads" -> StatementOrder.READS;
            case "runs" -> StatementOrder.RUNS;
            default -> throw new AIToolArgumentException("Argument 'sortBy' must be totalTime, averageTime, cpuTime, reads or runs");
        };
        if (!dialect.getOrders().contains(order)) {
            throw new AIToolArgumentException("This server does not count " + sortBy.trim() + ": use another 'sortBy'");
        }
        return order;
    }

    @NotNull
    private static String getKey(@NotNull PerformanceCheck check) {
        return switch (check) {
            case BLOCKED_SESSIONS -> "blockedSessions";
            case STATEMENTS -> "slowQueries";
            case SUGGESTED_INDEXES -> "suggestedIndexes";
            case DUPLICATE_INDEXES -> "duplicateIndexes";
            case UNUSED_INDEXES -> "unusedIndexes";
            case FULL_SCANS -> "fullScans";
        };
    }

    /**
     * The summary: check, result, start of the counting (none for a check that could not look), notes or the reason. The
     * description of a list names its source and has the same notes, so it stands here instead of them.
     */
    @NotNull
    private static JsonArray readChecks(
        @NotNull AdminGrid summary,
        @NotNull List<AdminGrid> lists,
        @NotNull DiagnosticReport unknown
    ) {
        JsonArray checks = new JsonArray();
        for (int i = 0; i < summary.getRows().size(); i++) {
            Object[] row = summary.getRows().get(i);
            PerformanceCheck id = (PerformanceCheck) summary.getRowTag(i);
            String key = getKey(id);
            String details = (String) row[3];
            for (AdminGrid list : lists) {
                if (list.getId().equals(id.name()) && list.getDescription() != null) {
                    details = list.getDescription();
                }
            }
            JsonObject check = new JsonObject();
            check.addProperty("check", key);
            check.addProperty("result", (String) row[1]);
            if (row[2] == null) {
                unknown.addNotChecked(key, details);
            } else {
                check.addProperty("countedSince", (String) row[2]);
                if (!details.isEmpty()) {
                    check.addProperty("note", details);
                }
            }
            checks.add(check);
        }
        return checks;
    }

    @NotNull
    private static JsonObject readList(@NotNull AdminGrid grid, @NotNull StatementLiterals literals, @NotNull AgentLimits limits) {
        List<SpaceColumn> columns = grid.getColumns();
        List<String> names = new ArrayList<>(columns.stream().map(PerformanceReportTool::getName).toList());
        // Where a row has its statement in a column, its details only repeat that
        boolean details = grid.hasDetails() && columns.stream().noneMatch(PerformanceReport::holdsRecordedSql);
        if (details) {
            names.add("details");
        }
        List<JsonObject> rows = new ArrayList<>();
        for (int i = 0; i < grid.getRows().size(); i++) {
            Object[] values = grid.getRows().get(i);
            JsonObject row = new JsonObject();
            for (int c = 0; c < columns.size(); c++) {
                String name = names.get(c);
                if (values[c] instanceof String text) {
                    row.addProperty(name, cut(PerformanceReport.holdsRecordedSql(columns.get(c)) ? literals.replace(text) : text, limits));
                } else if (values[c] instanceof Double number) {
                    row.addProperty(name, Math.round(number * 100) / 100.0);
                } else if (values[c] instanceof Number number) {
                    row.addProperty(name, number);
                } else {
                    row.add(name, JsonNull.INSTANCE);
                }
            }
            if (details) {
                String text = grid.getRowDetail(i);
                row.addProperty("details", text == null ? null : cut(text, limits));
            }
            rows.add(row);
        }
        JsonObject table = AgentJson.toTable(names, rows, limits);
        // The report itself stops at the limit: how many there are is the result of the check
        table.remove("hasMore");
        return table;
    }

    // The tab shows a size with its unit
    @NotNull
    private static String getName(@NotNull SpaceColumn column) {
        return column.kind() == SpaceColumn.Kind.BYTES ? column.label() + " (bytes)" : column.label();
    }

    @NotNull
    private static String cut(@NotNull String text, @NotNull AgentLimits limits) {
        return DiagnosticPostProcessor.truncate(text, limits.maxCellChars());
    }
}
