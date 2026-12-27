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
import com.google.gson.JsonObject;
import com.google.gson.JsonPrimitive;
import org.jkiss.code.NotNull;
import org.jkiss.code.Nullable;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.TreeMap;
import java.util.regex.Pattern;

/**
 * Turns the raw permission probe ({@code diag/checkDiagnosticAccess.sql}) into checks and the tools each one enables.
 *
 * 설계: 시나리오 2 "권한이 있는 것만 점검하고, 없는 것은 이유를 말한다"(docs/chromite/ai-agent.md)를 위해 모델이 처음에 한 번 불러
 * 어떤 도구가 안 될지 미리 알게 한다. 권한 이름과 도구의 짝은 각 진단 SQL의 {@code @requires}와 같다.
 *
 * 변경 이력:
 * - 2026-11-07 최초 작성
 * - 2026-11-08 1b단계 도구: SQL Server 에이전트 작업 프로시저, Query Store(VIEW DATABASE STATE), Oracle V$ 도구와 경고 로그 권한
 * - 2026-11-15 도구 정리(docs/chromite/ai-agent.md "별칭"): SQL 자원 이름 checkDiagnosticAccess, Query Store 상위 쿼리는 getTopQueries
 * - 2026-12-04 SQL Server의 {@code msdb_jobs} 검사를 지움: 그것이 열던 {@code getJobHistory}의 SQL Server 블록이 26.2.0에서 없어졌다.
 *   에이전트 작업 기록 권한은 {@code msdb_agent}가 본다
 * - 2026-12-27 권한과 도구의 짝을 도구가 읽는 뷰에 맞춤: 인덱스 사용 통계는 서버 권한(SQL Server), PROCESS와 performance_schema는 서버에 직접
 *   물어봄({@code SHOW GRANTS}의 행을 풀지 않고 뷰가 답하는지를 봄), PostgreSQL 로그 파일은 함수 실행 권한 (작업 893)
 * - 2026-12-27 MariaDB의 {@code SHOW GRANTS}가 주는 암호 해시({@code IDENTIFIED BY PASSWORD})를 답에서 뺌 (작업 846)
 */
final class PermissionProbe {

    private record Check(@NotNull String name, @NotNull String description, @NotNull List<String> tools) {
    }

    // The authentication clause of a grant, up to the clause after it (REQUIRE, WITH). A cut answer can end inside the hash
    private static final Pattern IDENTIFIED = Pattern.compile(
        "\\s+IDENTIFIED\\s+(?:BY|VIA)\\b(?:'(?:[^'\\\\]|\\\\.|'')*+(?:'|$)|(?!\\s(?:REQUIRE|WITH)\\s)[^'])*+",
        Pattern.CASE_INSENSITIVE | Pattern.DOTALL);

    private PermissionProbe() {
    }

    static void summarize(@NotNull JsonObject result, @NotNull DbFamily family) {
        Map<String, Boolean> facts = new LinkedHashMap<>();
        for (Map.Entry<String, JsonElement> e : result.entrySet()) {
            JsonArray rows = DiagnosticPostProcessor.rows(e.getValue());
            if (rows == null) {
                if (e.getValue().isJsonObject() && e.getValue().getAsJsonObject().has("error")) {
                    // A probe statement that failed means "not available" for its check
                    facts.put(e.getKey(), false);
                }
                continue;
            }
            if (e.getKey().equals("grants")) {
                mysqlGrants(rows, facts);
            } else if (e.getKey().equals("privileges")) {
                for (JsonElement r : rows) {
                    String privilege = DiagnosticPostProcessor.str(r.getAsJsonObject(), "PRIVILEGE", "privilege");
                    if (privilege != null) {
                        facts.put("priv:" + privilege.toUpperCase(Locale.ROOT), true);
                    }
                }
            } else if (e.getKey().equals("roles")) {
                for (JsonElement r : rows) {
                    String role = DiagnosticPostProcessor.str(r.getAsJsonObject(), "ROLE", "role");
                    if (role != null) {
                        facts.put("role:" + role.toUpperCase(Locale.ROOT), true);
                    }
                }
            } else if (!rows.isEmpty()) {
                for (Map.Entry<String, JsonElement> column : rows.get(0).getAsJsonObject().entrySet()) {
                    Boolean value = toBoolean(column.getValue());
                    if (value != null) {
                        facts.put(column.getKey(), value);
                    }
                }
                if (e.getKey().equals("vdollar")) {
                    facts.put("vdollar", true);
                }
            }
        }
        List<Check> checks = checks(family, facts);
        JsonArray checkJson = new JsonArray();
        Map<String, String> unavailable = new TreeMap<>();
        for (Check check : checks) {
            boolean available = isAvailable(check.name(), family, facts);
            JsonObject c = new JsonObject();
            c.addProperty("check", check.name());
            c.addProperty("available", available);
            c.addProperty("description", check.description());
            JsonArray tools = new JsonArray();
            check.tools().forEach(tools::add);
            c.add("tools", tools);
            checkJson.add(c);
            if (!available) {
                for (String tool : check.tools()) {
                    unavailable.merge(tool, check.name(), (a, b) -> a + ", " + b);
                }
            }
        }
        JsonObject toolJson = new JsonObject();
        unavailable.forEach((tool, missing) -> toolJson.addProperty(tool, "limited or unavailable: missing " + missing));
        result.add("checks", checkJson);
        result.add("unavailableTools", toolJson);
    }

    @NotNull
    private static List<Check> checks(@NotNull DbFamily family, @NotNull Map<String, Boolean> facts) {
        List<Check> checks = new ArrayList<>();
        switch (family) {
            case SQLSERVER -> {
                checks.add(new Check("view_server_state", "VIEW SERVER STATE (VIEW SERVER PERFORMANCE STATE on SQL Server 2022): server-wide DMVs " +
                    "(sessions, requests, waits, plan cache, index usage, XE)",
                    List.of("listSessions", "getBlockingChain", "listLocks", "listOpenTransactions", "getLongRunningQueries",
                        "getWaitStats", "getTopQueries", "getCachedPlans", "getRoutineStats", "getMissingIndexes", "getIndexUsage", "getUnusedIndexes",
                        "getDeadlocks", "getSpaceUsage", "killSession")));
                checks.add(new Check("view_database_state", "VIEW DATABASE STATE: physical stats, table sizes, Query Store",
                    List.of("getIndexFragmentation", "getTableStatistics", "getTopQueries with source=queryStore", "getQueryStoreRegressions",
                        "getQueryStoreForcedPlans")));
                checks.add(new Check("showplan", "SHOWPLAN: estimated and actual plans",
                    List.of("explainQuery", "getActualPlan", "comparePlans")));
                checks.add(new Check("view_definition", "VIEW DEFINITION: routine source and dependencies of objects you do not own",
                    List.of("getRoutineSource", "getObjectDependencies", "getObjectDdl")));
                checks.add(new Check("alter_any_connection", "ALTER ANY CONNECTION: end other sessions", List.of("killSession")));
                checks.add(new Check("msdb_backupset", "SELECT on msdb.dbo.backupset", List.of("getBackupHistory")));
                checks.add(new Check("msdb_agent", "EXECUTE on the msdb job procedures (SQLAgentUserRole: own jobs, SQLAgentReaderRole: read all, " +
                    "SQLAgentOperatorRole: start, stop, enable all)",
                    List.of("listAgentJobs", "getAgentJob", "getAgentJobHistory", "startAgentJob", "stopAgentJob", "setAgentJobEnabled")));
                checks.add(new Check("error_log", "securityadmin or sysadmin: read the error log", List.of("getErrorLog")));
            }
            case POSTGRESQL -> {
                checks.add(new Check("pg_read_all_stats", "pg_monitor / pg_read_all_stats: query text and state of other users' sessions",
                    List.of("listSessions", "getBlockingChain", "listOpenTransactions", "getLongRunningQueries", "getWaitStats")));
                checks.add(new Check("ext_pg_stat_statements", "pg_stat_statements extension installed in this database",
                    List.of("getTopQueries", "getRoutineStats")));
                checks.add(new Check("pg_signal_backend", "pg_signal_backend or superuser: end other users' sessions", List.of("killSession")));
                checks.add(new Check("read_server_log", "superuser, or EXECUTE on pg_current_logfile, pg_stat_file and pg_read_file, and " +
                    "logging_collector on: read the server log",
                    List.of("getErrorLog")));
                checks.add(new Check("ext_pgstattuple", "pgstattuple extension: exact bloat/fragmentation", List.of("getIndexFragmentation")));
                checks.add(new Check("ext_hypopg", "hypopg extension: hypothetical indexes", List.of("whatIfIndex")));
                checks.add(new Check("ext_pg_cron", "pg_cron extension: job history", List.of("getJobHistory")));
                checks.add(new Check("track_functions", "track_functions = pl or all: per-function statistics", List.of("getRoutineStats")));
            }
            case MYSQL, MARIADB -> {
                checks.add(new Check("PROCESS", "PROCESS: all sessions, InnoDB transactions and locks, InnoDB status",
                    List.of("listSessions", "getBlockingChain", "listLocks", "listOpenTransactions", "getLongRunningQueries", "getDeadlocks")));
                checks.add(new Check("performance_schema", "performance_schema enabled (MariaDB: off by default)",
                    List.of("getTopQueries", "getWaitStats", "getRoutineStats", "getIndexUsage", "getUnusedIndexes")));
                checks.add(new Check("performance_schema_select", "SELECT on performance_schema",
                    family == DbFamily.MARIADB
                        ? List.of("getTopQueries", "getWaitStats", "getRoutineStats", "getIndexUsage", "getUnusedIndexes")
                        : List.of("getTopQueries", "getWaitStats", "getRoutineStats", "getIndexUsage", "getUnusedIndexes", "listLocks",
                            "getBlockingChain", "getErrorLog")));
                checks.add(new Check("CONNECTION_ADMIN", "SUPER or CONNECTION_ADMIN: end other users' sessions", List.of("killSession")));
            }
            case ORACLE -> {
                checks.add(new Check("vdollar", "SELECT on V$ views (SELECT_CATALOG_ROLE or SELECT ANY DICTIONARY)",
                    List.of("listSessions", "getBlockingChain", "listLocks", "listOpenTransactions", "getLongRunningQueries",
                        "getWaitStats", "getTopQueries", "getServerConfig", "getActualPlan", "getRoutineStats", "getMissingIndexes",
                        "getUnusedIndexes", "getDeadlocks")));
                checks.add(new Check("alert_log", "SELECT on V$DIAG_ALERT_EXT, which SELECT_CATALOG_ROLE does not include " +
                    "(as SYS: GRANT SELECT ON SYS.V_$DIAG_ALERT_EXT TO <user>)", List.of("getErrorLog", "getDeadlocks")));
                checks.add(new Check("ALTER SYSTEM", "ALTER SYSTEM: end sessions", List.of("killSession")));
                checks.add(new Check("dba_views", "DBA_* views (SELECT_CATALOG_ROLE or SELECT ANY DICTIONARY): tablespaces, segments, index usage, roles",
                    List.of("getSpaceUsage", "getDatabaseSizes", "getUnusedIndexes", "listPrincipals")));
            }
            default -> {
            }
        }
        return checks;
    }

    private static boolean isAvailable(@NotNull String check, @NotNull DbFamily family, @NotNull Map<String, Boolean> facts) {
        switch (family) {
            case SQLSERVER -> {
                boolean sysadmin = is(facts, "is_sysadmin");
                return switch (check) {
                    case "error_log" -> sysadmin || is(facts, "is_securityadmin");
                    default -> sysadmin || is(facts, check);
                };
            }
            case POSTGRESQL -> {
                boolean superuser = is(facts, "is_superuser");
                return switch (check) {
                    case "pg_read_all_stats" -> superuser || is(facts, "pg_read_all_stats") || is(facts, "pg_monitor");
                    case "pg_signal_backend" -> superuser || is(facts, "pg_signal_backend");
                    case "read_server_log" -> (superuser || is(facts, check)) && is(facts, "logging_collector");
                    default -> is(facts, check);
                };
            }
            case MYSQL, MARIADB -> {
                boolean all = is(facts, "grant:ALL PRIVILEGES");
                return switch (check) {
                    case "CONNECTION_ADMIN" -> all || is(facts, "grant:SUPER") || is(facts, "grant:CONNECTION_ADMIN");
                    default -> is(facts, check);
                };
            }
            case ORACLE -> {
                return switch (check) {
                    case "vdollar" -> is(facts, "vdollar");
                    case "alert_log" -> is(facts, "alert_log");
                    case "ALTER SYSTEM" -> is(facts, "priv:ALTER SYSTEM");
                    case "dba_views" -> is(facts, "role:DBA") || is(facts, "role:SELECT_CATALOG_ROLE") || is(facts, "priv:SELECT ANY DICTIONARY");
                    default -> false;
                };
            }
            default -> {
                return false;
            }
        }
    }

    // "GRANT PROCESS, SELECT ON *.* TO `u`@`%`" → grant:PROCESS, grant:SELECT.
    // MariaDB adds IDENTIFIED BY PASSWORD with the hash of the password: it is taken out of the answer
    private static void mysqlGrants(@NotNull JsonArray rows, @NotNull Map<String, Boolean> facts) {
        for (JsonElement r : rows) {
            for (Map.Entry<String, JsonElement> column : r.getAsJsonObject().entrySet()) {
                String grant = column.getValue().isJsonNull() ? "" : IDENTIFIED.matcher(column.getValue().getAsString()).replaceAll("");
                column.setValue(new JsonPrimitive(grant));
                if (!grant.toUpperCase(Locale.ROOT).startsWith("GRANT ") || !grant.contains(" ON *.*")) {
                    continue;
                }
                String privileges = grant.substring(6, grant.indexOf(" ON *.*"));
                for (String privilege : privileges.split(",")) {
                    facts.put("grant:" + privilege.trim().toUpperCase(Locale.ROOT), true);
                }
            }
        }
    }

    private static boolean is(@NotNull Map<String, Boolean> facts, @NotNull String name) {
        return Boolean.TRUE.equals(facts.get(name));
    }

    @Nullable
    private static Boolean toBoolean(@NotNull JsonElement value) {
        if (value.isJsonNull() || !value.isJsonPrimitive()) {
            return null;
        }
        if (value.getAsJsonPrimitive().isBoolean()) {
            return value.getAsBoolean();
        }
        if (value.getAsJsonPrimitive().isNumber()) {
            return value.getAsDouble() > 0;
        }
        String text = value.getAsString().trim().toLowerCase(Locale.ROOT);
        return switch (text) {
            case "on", "true", "yes", "1", "t", "pl", "all" -> true;
            case "off", "false", "no", "0", "f", "none" -> false;
            default -> null;
        };
    }
}
