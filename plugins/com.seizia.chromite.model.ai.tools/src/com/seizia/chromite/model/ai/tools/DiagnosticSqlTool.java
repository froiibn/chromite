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
import org.jkiss.code.NotNull;
import org.jkiss.code.Nullable;
import org.jkiss.dbeaver.DBException;
import com.seizia.chromite.model.DBPDataSource;
import com.seizia.chromite.model.DBPDataSourceContainer;
import com.seizia.chromite.model.admin.indexes.IndexCatalog;
import com.seizia.chromite.model.ai.AIFunctionDescriptor;
import com.seizia.chromite.model.ai.AIFunctionParameter;
import com.seizia.chromite.model.ai.agent.AIToolArgumentException;
import com.seizia.chromite.model.ai.agent.AIToolCallContext;
import com.seizia.chromite.model.ai.agent.AIToolExecutor;
import com.seizia.chromite.model.exec.SessionSavepoints;
import org.jkiss.utils.CommonUtils;

import java.sql.Connection;
import java.sql.SQLException;
import java.sql.Savepoint;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;

/**
 * Tools whose work is diagnostic SQL ({@link DiagnosticScript}): health, performance, lock, routine and permission views.
 *
 * 설계:
 * <ul>
 *     <li>문장은 모두 읽기 전용 보호 안에서 실행한다({@link AgentSql.Mode#READ_ONLY}).</li>
 *     <li>한 도구의 문장이 여럿이면 하나가 실패해도(권한 없음, 확장 없음, 버전 차이) 나머지는 실행하고, 실패한 문장 자리에 오류와 필요 권한을 넣는다.
 *     "권한이 되는 검사만 하고 안 되는 것은 이유를 말한다"는 시나리오 요구(docs/chromite/ai-agent.md "플레이북")를 도구 수준에서 지키기 위해서다.
 *     PostgreSQL은 트랜잭션 안의 오류가 트랜잭션 전체를 멈추므로 문장마다 저장점을 두고 실패하면 저장점으로 되돌린다. 저장점이
 *     없는 서버(Redshift 등)에서는 저장점 없이 읽어, 처음 실패한 뒤의 문장도 오류로 나온다. 그래서 거기서는 원천 확인을 보내지 않고
 *     확인하지 않았다고 적는다. 확인이 실패하면 확인이 없을 때 답하던 문장까지 실패한다.</li>
 *     <li>답한 문장이 하나도 없고 실패한 문장이 있으면 오류로 끝낸다(감사 기록에 ERROR로 남게).</li>
 *     <li>빈 행은 "없다"는 뜻일 때만 준다. 원천이 꺼졌거나 이 로그인에 숨기면 서버는 오류 없이 빈 행을 주므로, 문장 전에 원천을 확인한다
 *     ({@code diag/sourceChecks.sql}, 스크립트의 {@code source}). 확인에서 막힌 문장은 돌리지 않고, 일부만 보이면 돌리되, 둘 다 이유를
 *     {@link DiagnosticReport}에 적는다. 실패한 문장도 거기에 적는다. 확인 자체가 실패하면(권한 없음) 행이 다가 아닐 수 있다고 적는다.</li>
 *     <li>서버가 모아 둔 문장의 값은 해석하기 전에 가린다({@link StatementLiterals}). 소견의 글이 문장을 다시 인용하기 때문이다.</li>
 *     <li>해석이 필요한 결과(블로킹 트리, 교착 상태 XML, 계획 XML, 줄 번호)는 {@link DiagnosticPostProcessor}가 다듬는다.</li>
 *     <li>SQL 자원은 도구 ID의 파일이다. 합친 도구는 인수로 자원을 고른다: {@code getTopQueries}의 {@code source=queryStore}는
 *     {@code getQueryStoreTopQueries.sql}(26.1.0 전에는 따로 있던 도구). SQL Server 에이전트 작업 기록은 {@code getAgentJobHistory}가 맡아
 *     {@code getJobHistory.sql}에는 SQL Server 블록이 없다(26.2.0에서 지움).</li>
 * </ul>
 *
 * 변경 이력:
 * - 2026-11-07 최초 작성
 * - 2026-11-08 쓸 수 있는 DB 종류 = SQL 자원에 블록이 있는 종류({@link #supports}, 요청 크기를 줄이는 도구 고르기)
 * - 2026-11-15 getQueryStoreTopQueries를 getTopQueries(source=queryStore)에 합침, getJobHistory의 SQL Server 부분은 getAgentJobHistory로,
 *   listLocks의 session은 killSession과 같은 글 형식(Oracle sid,serial#도 받음, {@link #normalizeSession})
 *   (도구 정리, docs/chromite/ai-agent.md "별칭")
 * - 2026-12-04 {@code getJobHistory}의 SQL Server 블록과 그것을 채팅에서 빼던 {@link #supports} 예외를 지움(26.2.0): SQL Server에서
 *   부르면 다른 지원하지 않는 DB와 같은 오류다 (docs/chromite/ai-agent.md "별칭")
 * - 2026-12-27 저장점이 없는 서버에 저장점을 보내지 않음. 그 실패로 도구의 문장이 모두 실패했다
 *   (작업 764, docs/chromite/transactions.md "저장점이 없는 서버")
 * - 2026-12-27 드라이버가 글 없이 던진 오류도 결과에 말로 적음({@link AIToolExecutor#getMessage}) (작업 773)
 * - 2026-12-27 원천이 꺼졌거나 안 보이면 빈 행 대신 "확인하지 못했다"와 이유 (작업 893, docs/chromite/ai-agent.md "확인하지 못한 것을 말하기")
 * - 2026-12-27 SQL 대신 모델이 행을 만드는 문장({@link IndexFindingRows}, getUnusedIndexes) (작업 897, docs/chromite/index-advice.md)
 * - 2026-12-27 다른 세션의 DDL 잠금을 끝없이 기다리지 않음({@link LockWaitLimit}) (작업 900, docs/chromite/swing-admin-tools.md
 *   "DDL 잠금 뒤의 읽기")
 * - 2026-12-27 서버가 모아 둔 문장의 값을 가림 (작업 899, docs/chromite/ai-agent.md "서버가 모아 둔 문장의 값 가리기")
 */
public class DiagnosticSqlTool extends AgentTool {

    public static final String PARAM_DATABASE = "database"; //$NON-NLS-1$
    private static final String TOP_QUERIES = "getTopQueries"; //$NON-NLS-1$
    private static final String QUERY_STORE_TOP_QUERIES = "getQueryStoreTopQueries"; //$NON-NLS-1$
    private static final String SOURCE_CACHE = "cache"; //$NON-NLS-1$
    private static final String SOURCE_QUERY_STORE = "queryStore"; //$NON-NLS-1$
    private static final String PARAM_SESSION = "session"; //$NON-NLS-1$
    private static final String PARAM_SCHEMA = "schema"; //$NON-NLS-1$
    private static final String SOURCE_CHECKS = "sourceChecks"; //$NON-NLS-1$
    private static final AgentLimits CHECK_LIMITS = new AgentLimits(20, 1000, AgentLimits.DEFAULT_BYTES);
    private static final AgentLimits GRANT_LIMITS = new AgentLimits(1000, AgentLimits.DEFAULT_CELL_CHARS, AgentLimits.DEFAULT_BYTES);
    private static final SourceProblem SOURCES_NOT_CHECKED = new SourceProblem(false, "These rows may be incomplete: whether their " +
        "sources are on and visible to this login was not checked. This server has no savepoints, so a check that fails would end the transaction");

    /**
     * What a source check found.
     *
     * @param blocking the statement can't answer: it is not run
     */
    private record SourceProblem(boolean blocking, @NotNull String reason) {
    }

    @FunctionalInterface
    private interface Query {
        @NotNull
        JsonObject run() throws SQLException;
    }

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
        String scriptName = scriptName(toolId, args);
        DiagnosticScript script = DiagnosticScript.load(scriptName);
        if (script == null) {
            throw unknownTool(toolId);
        }
        DiagnosticScript.Block block = script.getBlock(family);
        if (block == null) {
            String name = scriptName.equals(toolId) ? toolId : toolId + " with source=" + SOURCE_QUERY_STORE;
            throw new DBException(name + " is not available for " + family.getDisplayName() + " (supported: " +
                script.getFamilies().stream().map(DbFamily::getDisplayName).collect(Collectors.joining(", ")) +
                "). Query the server's system views with runReadOnlySql instead.");
        }
        normalizeSession(family, args);
        AgentLimits limits = AgentLimits.of(args);
        String database = AgentArgs.getString(args, PARAM_DATABASE);
        DiagnosticReport report = new DiagnosticReport();
        StatementLiterals literals = new StatementLiterals(dataSource, family);
        JsonObject result = AgentSql.run(context.getMonitor(), container, database, AgentSql.Mode.READ_ONLY,
            (connection, runner) -> {
                try (LockWaitLimit ignored = LockWaitLimit.set(connection, family)) {
                    JsonObject json = runBlock(connection, runner, context.getTool(), block, args, limits, report);
                    DiagnosticPostProcessor.processInSession(scriptName, connection, runner, this, context, block, args, limits, json, report);
                    return json;
                }
            });
        JsonObject output = new JsonObject();
        output.addProperty("connection", container.getName());
        output.addProperty("family", family.getId());
        report.addTo(output);
        for (Map.Entry<String, JsonElement> e : result.entrySet()) {
            output.add(e.getKey(), e.getValue());
        }
        DiagnosticPostProcessor.process(scriptName, family, args, output, report, literals);
        JsonArray notes = new JsonArray();
        block.notes().forEach(notes::add);
        if (literals.isReplaced()) {
            notes.add(StatementLiterals.NOTE);
        }
        if (!notes.isEmpty()) {
            output.add("notes", notes);
        }
        report.finish(output);
        return output;
    }

    /**
     * The session filter of listLocks: one format with killSession (a string, Oracle {@code sid,serial#}); the lock views key
     * Oracle sessions by sid alone.
     */
    private static void normalizeSession(@NotNull DbFamily family, @NotNull Map<String, Object> args) throws AIToolArgumentException {
        String session = AgentArgs.getString(args, PARAM_SESSION);
        if (session == null) {
            return;
        }
        String id = session.trim();
        if (family == DbFamily.ORACLE && id.contains(",")) {
            id = id.substring(0, id.indexOf(',')).trim();
        }
        if (!id.matches("\\d{1,10}")) { //$NON-NLS-1$
            throw new AIToolArgumentException("Argument 'session' must be a session id from listSessions" +
                (family == DbFamily.ORACLE ? " (Oracle: sid or sid,serial#)" : ""));
        }
        args.put(PARAM_SESSION, id);
    }

    /**
     * The SQL resource of a call: the tool's own, or the one its arguments pick (getTopQueries source=queryStore).
     */
    @NotNull
    private static String scriptName(@NotNull String toolId, @NotNull Map<String, Object> args) throws AIToolArgumentException {
        if (!toolId.equals(TOP_QUERIES)) {
            return toolId;
        }
        String source = AgentArgs.getString(args, "source");
        if (source == null || source.trim().equalsIgnoreCase(SOURCE_CACHE)) {
            return toolId;
        }
        if (source.trim().equalsIgnoreCase(SOURCE_QUERY_STORE)) {
            return QUERY_STORE_TOP_QUERIES;
        }
        throw new AIToolArgumentException("Argument 'source' must be " + SOURCE_CACHE + " or " + SOURCE_QUERY_STORE);
    }

    // The families with a block in the tool's SQL resource: the same rule call() applies
    @Override
    public boolean supports(@NotNull AIFunctionDescriptor tool, @NotNull DbFamily family) {
        try {
            DiagnosticScript script = DiagnosticScript.load(tool.getId());
            return script != null && script.getBlock(family) != null;
        } catch (DBException e) {
            return true;
        }
    }

    /**
     * Runs every statement of a block whose sources can answer; a failed statement becomes {@code {"error":..., "requires":[...]}}.
     *
     * @param report collects what the answer does not cover; null = the sources were already checked (follow-up queries)
     * @throws DBException when no statement answered and one failed
     */
    @NotNull
    JsonObject runBlock(
        @NotNull Connection connection,
        @NotNull AgentSql.Runner runner,
        @NotNull AIFunctionDescriptor tool,
        @NotNull DiagnosticScript.Block block,
        @NotNull Map<String, Object> args,
        @NotNull AgentLimits limits,
        @Nullable DiagnosticReport report
    ) throws DBException {
        JsonObject result = new JsonObject();
        List<String> errors = new ArrayList<>();
        Map<String, List<SourceProblem>> checked = new HashMap<>();
        boolean answered = false;
        // Failed for another reason than a lock, so that a missing right may be the cause
        boolean refused = false;
        boolean savepoints = block.family() == DbFamily.POSTGRESQL && SessionSavepoints.isSupported(runner.getSession().getDataSource());
        IndexFindingRows indexFindings = null;
        for (DiagnosticScript.Statement statement : block.statements()) {
            if (runner.getMonitor().isCanceled()) {
                throw new DBException("Canceled");
            }
            List<SourceProblem> problems = report == null
                ? List.of()
                : checkSources(connection, runner, tool, block, statement, args, savepoints, checked);
            if (problems.stream().anyMatch(SourceProblem::blocking)) {
                problems.stream().filter(SourceProblem::blocking).forEach(p -> report.addNotChecked(statement.name(), p.reason()));
                result.add(statement.name(), DiagnosticReport.notCheckedPart());
                continue;
            }
            AgentLimits statementLimits = new AgentLimits(
                statement.limit() != null && args.get(AgentLimits.PARAM_LIMIT) == null ? statement.limit() : limits.maxRows(),
                statement.maxCellChars() != null ? Math.max(statement.maxCellChars(), limits.maxCellChars()) : limits.maxCellChars(),
                limits.maxBytes()
            );
            if (IndexFindingRows.MODEL.equals(statement.model()) && indexFindings == null) {
                indexFindings = openIndexFindings(connection, runner, args);
            }
            IndexFindingRows findings = indexFindings;
            List<Object> values = bind(tool, statement.parameters(), args, statementLimits);
            try {
                result.add(statement.name(), statement.model() == null
                    ? query(connection, runner, block.family(), statement.sql(), values, statementLimits, savepoints)
                    : inSavepoint(connection, savepoints, () -> findings.table(statement.name(), statementLimits)));
                answered = true;
                problems.forEach(p -> report.addIncomplete(statement.name(), p.reason()));
            } catch (SQLException e) {
                boolean locked = LockWaitLimit.isExceeded(e);
                String message = locked ? LockWaitLimit.REASON : AIToolExecutor.getMessage(e);
                errors.add(statement.name() + ": " + message);
                refused |= !locked;
                JsonObject error = AgentJson.error(message, null);
                if (!locked && !block.requires().isEmpty()) {
                    JsonArray requires = new JsonArray();
                    block.requires().forEach(requires::add);
                    error.add("requires", requires);
                }
                result.add(statement.name(), error);
                if (report != null) {
                    report.addNotChecked(statement.name(), message);
                }
            }
        }
        if (!errors.isEmpty() && !answered) {
            throw new DBException(String.join("; ", errors) +
                (!refused || block.requires().isEmpty() ? "" : " (requires: " + String.join(", ", block.requires()) + ")"));
        }
        return result;
    }

    @NotNull
    private static IndexFindingRows openIndexFindings(
        @NotNull Connection connection,
        @NotNull AgentSql.Runner runner,
        @NotNull Map<String, Object> args
    ) throws DBException {
        IndexCatalog catalog = IndexCatalog.forDataSource(runner.getSession().getDataSource());
        if (catalog == null) {
            throw new DBException("The indexes of this server can't be compared: its catalog is not one of those known here");
        }
        return new IndexFindingRows(connection, runner, catalog, AgentArgs.getString(args, PARAM_SCHEMA));
    }

    @NotNull
    private static JsonObject query(
        @NotNull Connection connection,
        @NotNull AgentSql.Runner runner,
        @NotNull DbFamily family,
        @NotNull String sql,
        @NotNull List<Object> values,
        @NotNull AgentLimits limits,
        boolean savepoints
    ) throws SQLException {
        return inSavepoint(connection, savepoints, () -> {
            JsonObject table = runner.query(connection, sql, values, limits, true);
            if (family == DbFamily.ORACLE) {
                // Oracle upper-cases unquoted aliases; the post-processors and the other families use lower case
                AgentJson.lowerCaseColumns(table);
            }
            return table;
        });
    }

    // One statement. On PostgreSQL an error ends the whole transaction, so each statement has its own savepoint to go back to
    @NotNull
    private static JsonObject inSavepoint(@NotNull Connection connection, boolean savepoints, @NotNull Query query) throws SQLException {
        Savepoint savepoint = savepoints && !connection.getAutoCommit() ? connection.setSavepoint() : null;
        try {
            JsonObject table = query.run();
            if (savepoint != null) {
                connection.releaseSavepoint(savepoint);
            }
            return table;
        } catch (SQLException e) {
            if (savepoint != null) {
                try {
                    connection.rollback(savepoint);
                } catch (SQLException ignore) {
                    // the transaction is gone; the next statements report their own errors
                }
            }
            throw e;
        }
    }

    /**
     * Runs the source checks of a statement in their order, up to the first one that says the statement can't answer.
     *
     * @param checked what the checks of this call found so far: the statements of a block share checks
     */
    @NotNull
    private static List<SourceProblem> checkSources(
        @NotNull Connection connection,
        @NotNull AgentSql.Runner runner,
        @NotNull AIFunctionDescriptor tool,
        @NotNull DiagnosticScript.Block block,
        @NotNull DiagnosticScript.Statement statement,
        @NotNull Map<String, Object> args,
        boolean savepoints,
        @NotNull Map<String, List<SourceProblem>> checked
    ) throws DBException {
        if (block.family() == DbFamily.POSTGRESQL && !savepoints && !statement.sources().isEmpty() && !isAutoCommit(connection)) {
            return List.of(SOURCES_NOT_CHECKED);
        }
        List<SourceProblem> problems = new ArrayList<>();
        for (String source : statement.sources()) {
            List<SourceProblem> found = checked.get(source);
            if (found == null) {
                found = checkSource(connection, runner, tool, block, source, args, savepoints);
                checked.put(source, found);
            }
            problems.addAll(found);
            if (found.stream().anyMatch(SourceProblem::blocking)) {
                break;
            }
        }
        return problems;
    }

    @NotNull
    private static List<SourceProblem> checkSource(
        @NotNull Connection connection,
        @NotNull AgentSql.Runner runner,
        @NotNull AIFunctionDescriptor tool,
        @NotNull DiagnosticScript.Block block,
        @NotNull String source,
        @NotNull Map<String, Object> args,
        boolean savepoints
    ) throws DBException {
        DiagnosticScript script = DiagnosticScript.load(SOURCE_CHECKS);
        DiagnosticScript.Block checks = script == null ? null : script.getBlock(block.family());
        DiagnosticScript.Statement check = checks == null ? null : checks.statements().stream()
            .filter(s -> s.name().equals(source))
            .findFirst()
            .orElse(null);
        if (check == null) {
            throw new DBException("No source check '" + source + "' for " + block.family().getDisplayName());
        }
        try {
            JsonArray rows = DiagnosticPostProcessor.rows(query(connection, runner, block.family(), check.sql(),
                bind(tool, check.parameters(), args, CHECK_LIMITS), CHECK_LIMITS, savepoints));
            List<SourceProblem> found = new ArrayList<>();
            if (rows != null) {
                for (JsonElement r : rows) {
                    JsonObject row = r.getAsJsonObject();
                    String privilege = DiagnosticPostProcessor.str(row, "unless_granted");
                    if (privilege != null && isGranted(connection, runner, privilege, DiagnosticPostProcessor.str(row, "granted_on"))) {
                        continue;
                    }
                    found.add(new SourceProblem(DiagnosticReport.NOT_CHECKED.equals(DiagnosticPostProcessor.str(row, "result")),
                        CommonUtils.notEmpty(DiagnosticPostProcessor.str(row, "reason"))));
                }
            }
            return found;
        } catch (SQLException e) {
            if (LockWaitLimit.isExceeded(e)) {
                // The statement would wait for the same lock
                return List.of(new SourceProblem(true, LockWaitLimit.REASON));
            }
            return List.of(new SourceProblem(false, "These rows may be incomplete: " + AIToolExecutor.getMessage(e) +
                (block.requires().isEmpty() ? "" : " (requires: " + String.join(", ", block.requires()) + ")")));
        }
    }

    private static boolean isAutoCommit(@NotNull Connection connection) throws DBException {
        try {
            return connection.getAutoCommit();
        } catch (SQLException e) {
            throw new DBException("Can't read the commit mode", e);
        }
    }

    /**
     * MySQL and MariaDB: whether the login, itself or through an active role, has a privilege on every database, or on the
     * given one. {@code SHOW GRANTS} without a name lists the grants of the active roles too, also of the roles granted to them.
     *
     * @param database null = on every database; a privilege revoked or denied on some then does not count
     */
    private static boolean isGranted(
        @NotNull Connection connection,
        @NotNull AgentSql.Runner runner,
        @NotNull String privilege,
        @Nullable String database
    ) throws SQLException {
        JsonArray rows = DiagnosticPostProcessor.rows(runner.query(connection, "SHOW GRANTS", List.of(), GRANT_LIMITS, true));
        boolean granted = false;
        if (rows != null) {
            for (JsonElement r : rows) {
                for (Map.Entry<String, JsonElement> column : r.getAsJsonObject().entrySet()) {
                    // GRANT SELECT, INSERT ON *.* TO ..., REVOKE SELECT ON `db`.* FROM ... (MySQL), DENY ... (MariaDB)
                    String grant = column.getValue().isJsonNull() ? "" : column.getValue().getAsString();
                    int verbEnd = grant.indexOf(' ');
                    int listEnd = grant.indexOf(" ON ");
                    int placeEnd = grant.indexOf(".* ", Math.max(listEnd, 0));
                    if (verbEnd < 0 || listEnd < verbEnd || placeEnd < 0 || !names(grant.substring(verbEnd + 1, listEnd), privilege)) {
                        continue;
                    }
                    String place = grant.substring(listEnd + 4, placeEnd).replace("`", "").replace("\"", "");
                    boolean concerned = place.equals("*") || place.equals(database);
                    if (!grant.startsWith("GRANT ")) {
                        if (concerned || database == null) {
                            return false;
                        }
                    } else if (concerned) {
                        granted = true;
                    }
                }
            }
        }
        return granted;
    }

    private static boolean names(@NotNull String privileges, @NotNull String privilege) {
        for (String name : privileges.split(",")) {
            if (name.trim().equals(privilege) || name.trim().equals("ALL PRIVILEGES")) {
                return true;
            }
        }
        return false;
    }

    @NotNull
    static List<Object> bind(
        @NotNull AIFunctionDescriptor tool,
        @NotNull List<String> names,
        @NotNull Map<String, Object> args,
        @NotNull AgentLimits limits
    ) {
        List<Object> values = new ArrayList<>(names.size());
        for (String name : names) {
            if (name.equals(AgentLimits.PARAM_LIMIT)) {
                values.add((long) limits.maxRows());
                continue;
            }
            AIFunctionParameter parameter = tool.getParameter(name);
            Object raw = args.get(name);
            if ((raw == null || raw.toString().isBlank()) && parameter != null) {
                raw = parameter.getDefaultValue();
            }
            if (raw == null || raw.toString().isBlank()) {
                boolean numeric = parameter != null && (parameter.getType().equals("integer") || parameter.getType().equals("number")
                    || parameter.getType().equals("boolean"));
                values.add(numeric ? new AgentSql.NullValue(java.sql.Types.BIGINT) : null);
            } else if (parameter != null && (parameter.getType().equals("integer") || parameter.getType().equals("number"))) {
                try {
                    values.add((long) Double.parseDouble(raw.toString().trim()));
                } catch (NumberFormatException e) {
                    values.add(null);
                }
            } else if (parameter != null && parameter.getType().equals("boolean")) {
                values.add(Boolean.parseBoolean(raw.toString().trim()) ? 1L : 0L);
            } else {
                values.add(raw.toString().trim());
            }
        }
        return values;
    }

    @Nullable
    static String firstString(@NotNull JsonObject row, @NotNull String... names) {
        for (String name : names) {
            JsonElement value = row.get(name);
            if (value != null && !value.isJsonNull()) {
                return value.getAsString();
            }
        }
        return null;
    }
}
