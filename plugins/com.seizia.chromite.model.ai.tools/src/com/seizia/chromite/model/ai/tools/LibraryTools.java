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
import org.jkiss.dbeaver.DBException;
import com.seizia.chromite.model.DBPDataSource;
import com.seizia.chromite.model.DBPDataSourceContainer;
import com.seizia.chromite.model.ai.AIFunctionDescriptor;
import com.seizia.chromite.model.ai.agent.AIPendingTransaction;
import com.seizia.chromite.model.ai.agent.AISecretMask;
import com.seizia.chromite.model.ai.agent.AIToolAccess;
import com.seizia.chromite.model.ai.agent.AIToolAccessClassifier;
import com.seizia.chromite.model.ai.agent.AIToolArgumentException;
import com.seizia.chromite.model.ai.agent.AIToolCallContext;
import com.seizia.chromite.model.ai.agent.AIToolConfirmationAnswer;
import com.seizia.chromite.model.ai.agent.AIToolConnections;
import com.seizia.chromite.model.ai.agent.AIToolExecutor;
import com.seizia.chromite.model.ai.agent.AIToolOtherConnections;
import com.seizia.chromite.model.ai.agent.AIToolPolicy;
import com.seizia.chromite.model.ai.agent.AIToolPreviewProvider;
import com.seizia.chromite.model.ai.agent.AIToolTransactionGuard;
import com.seizia.chromite.model.impl.data.formatters.DateTimeDataFormatter;
import com.seizia.chromite.model.sql.RelativeDate;
import com.seizia.chromite.model.sql.SQLQuery;
import com.seizia.chromite.model.sql.SQLQueryParameter;
import com.seizia.chromite.model.sql.SQLScriptElement;
import com.seizia.chromite.model.sql.exec.SQLScriptBatches;
import org.jkiss.utils.CommonUtils;

import java.math.BigDecimal;
import java.sql.Types;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.format.DateTimeParseException;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.TreeMap;
import java.util.regex.Pattern;

/**
 * Query Library tools: list, read, run with parameters, and run a folder of monitoring queries against their thresholds.
 *
 * 설계:
 * <ul>
 *     <li>매개변수 {@code :name}은 {@code ?}로 바꿔 JDBC로 묶는다(값을 SQL에 붙이지 않음). 자리는 쿼리 창과 같은 엔진의 파서
 *     ({@link SQLScriptBatches#extractQueries})가 연결의 방언으로 찾는다: 앱에서 도는 쿼리와 도구가 다르게 읽으면 같은 쿼리가 한쪽에서만 실패한다.
 *     값이 SQL 글자가 되는 {@code ${name}}은 받지 않는다. 형식은 머리말 {@code @param}의 {@code type}(number, date, datetime, boolean, 그 밖은
 *     문자열)이고, 빈 값은 NULL이다.</li>
 *     <li>권한 분류, 읽기 판정, 보내는 글은 모두 {@link #bind}가 만든 같은 글을 본다. 확인 미리 보기는 이름이 남은 SQL과 묶을 값(기본값 포함)을
 *     보인다.</li>
 *     <li>실행 대상: {@code connection} 인수, 없으면 머리말의 {@code @target-id}, 그다음 {@code @target-name}. DB와 스키마는 머리말의
 *     {@code @database}·{@code @schema}이고, 앱처럼 그곳에서 실행할 수 없으면 거절한다({@link AgentSql#runInPlace}).</li>
 *     <li>한 호출은 처음 읽은 파일 하나로 분류하고 보이고 실행한다({@link #judgedItem}). 그 사이 파일이 바뀌었으면 실행하지 않는다.</li>
 *     <li>읽기라고 증명된 쿼리는 READ로 읽기 전용 보호 안에서, 아니면 WRITE로 올려 연결의 커밋 방식 그대로 실행한다.
 *     {@code runMonitoringChecks}는 읽기 쿼리만 실행하고 나머지는 건너뛴 이유를 적는다. "단일 연결" 연결에는 읽기 보호가 없어 읽기 쿼리를
 *     실행하지 않는다: {@code runLibraryQuery}는 거절하고({@link AgentSql#sharedSessionReadRefusal}), 점검은 그 쿼리를 건너뛴 이유로 적는다.
 *     쓰는 쿼리는 사용자가 확인하고 그대로 실행한다.</li>
 *     <li>기준값 판정은 {@link ThresholdEvaluator}(docs/chromite/ai-agent.md "Query Library 기준값").</li>
 * </ul>
 *
 * 변경 이력:
 * - 2026-11-07 최초 작성
 * - 2026-11-12 서버로 보내는 쿼리의 끝 {@code ;}를 쿼리 창의 파서 판단대로 남김(앱 변경 #87): Oracle PL/SQL 블록인 라이브러리 쿼리가
 *   {@code runSql}처럼 PLS-00103으로 실패했다 (docs/chromite/ai-agent.md "문장 끝의 구분자")
 * - 2026-11-15 MCP 힌트용 가장 높은 분류(runLibraryQuery는 DANGEROUS까지) (도구 정리, docs/chromite/ai-agent.md "로컬 MCP 서버")
 * - 2026-12-14 분류가 데이터 소스를 {@link AIToolCallContext#getDataSource}로 받음(앱 변경 339): 연결하지 않은 연결에서 READ로 정한 쿼리를
 *   실행기가 연결한 뒤 다시 정한다. 전에는 시퀀스를 진행하는 쿼리가 묻지 않고 실행됐다 (docs/chromite/ai-agent.md "권한 분류를 정하는 때")
 * - 2026-12-22 "단일 연결" 연결에서 읽기 쿼리를 실행하지 않음(작업 692, 사용자 결정). 쓰는 함수를 부르는 읽기 쿼리가 사용자 세션에서 썼다
 *   (docs/chromite/ai-agent.md "단일 연결 연결의 읽기 도구")
 * - 2026-12-24 점검마다 남기는 오류 글의 비밀번호를 가림({@link AISecretMask}): 연결하지 못하면 항목마다 연결 URL이 들어간다
 *   (작업 703, docs/chromite/ai-agent.md "저장된 비밀번호 가리기")
 * - 2026-12-26 매개변수를 자기 문자 검사 대신 엔진의 파서로 찾음, {@code ${name}}을 분명한 글로 거절, 정의도 값도 없는 매개변수를 NULL로 묶지 않고 거절,
 *   정수·불리언·빈 값·날짜만 적은 datetime을 앱과 같은 값으로 묶음, 미리 보기에 기본값 (작업 736, docs/chromite/ai-agent.md
 *   "Query Library 매개변수")
 * - 2026-12-26 묻는 동안 바뀐 라이브러리 파일을 실행하지 않음, 머리말의 {@code @schema}를 따름, PostgreSQL의 매개변수 형식을 앱처럼 맞춤, 바꾼 행 수와
 *   둘째부터의 결과를 돌려줌, SQL Server의 끝 {@code GO}를 빼고 배치가 여럿이면 거절 (작업 743, docs/chromite/ai-agent.md
 *   "Query Library 매개변수", "물은 것과 실행하는 것")
 * - 2026-12-26 연결을 대지 않은 라이브러리 쿼리의 대상 연결에도 회사 정책의 상한을 적용 (작업 739, docs/chromite/company-policy.md "도구 권한의 상한")
 * - 2026-12-27 글이 없는 오류를 결과에 말로 적음({@link AIToolExecutor#getMessage}): "null"이라고 적었다 (작업 777)
 * - 2026-12-27 {@code runLibraryQuery}의 DDL이 MySQL/MariaDB·Oracle에서 열린 에이전트 트랜잭션을 커밋하기 전에 물음
 *   ({@link #findPendingTransactions}) (작업 817, docs/chromite/ai-agent.md "암묵적 커밋 앞의 질문")
 * - 2026-12-28 날짜 매개변수가 {@code 0044-03-15 BC}를 받고 부호가 있는 연도와 0년을 거절함 (작업 1035, docs/chromite/bc-dates.md "쿼리 매개변수")
 * - 2026-12-28 날짜 매개변수가 {@code 12026-01-01}도 받음 (작업 1042, docs/chromite/bc-dates.md "9999년 뒤의 연도")
 * - 2026-12-28 "단일 연결" 연결에서 {@code runLibraryQuery}가 사용자의 열린 트랜잭션을 끝낼 호출을 묻기 전에 거절함({@link SharedSessionRules}) (작업 1010,
 *   docs/chromite/ai-agent.md "공유 세션의 트랜잭션을 끝내는 글")
 * - 2026-12-28 {@link #findTransactionRisk} (작업 1010, docs/chromite/ai-agent.md "공유 세션에서 실패한 문장")
 * - 2026-12-28 {@code runLibraryQuery}도 여러 문장이 든 쿼리를 SQLite와 H2에서 거절함 (작업 1109, docs/chromite/ai-agent.md
 *   "한 글에 든 여러 문장")
 * - 2026-12-28 runLibraryQuery의 확인 요청이 조회를 묻는 까닭을 첫 줄에 적음
 *   (작업 1121, docs/chromite/ai-agent.md "읽기에서 부를 수 있는 함수")
 * - 2026-12-28 다섯 서버의 조회가 부르는 함수도 봄 (작업 1121, docs/chromite/ai-agent.md "다섯 서버의 함수")
 * - 2026-12-29 확인 요청에서 머리말의 값과 매개변수를 한 줄로 보임 (작업 1124, docs/chromite/ai-agent.md "확인 요청의 줄")
 * - 2026-12-29 에이전트의 트랜잭션이 없어진 뒤의 첫 쓰기를 거절함 (작업 1116, docs/chromite/ai-agent.md "열린 트랜잭션 안의 읽기")
 * - 2026-12-29 날짜 매개변수가 앱처럼 {@code yesterday}, {@code first day of last month}도 받음: 정의의 기본값일 수 있다
 *   (로드맵 8, docs/chromite/swing-query-library.md "상대 날짜")
 * - 2026-12-29 암묵적 커밋 앞의 질문이 호출이 쓰는 세션의 트랜잭션만 끝냄 (작업 1175, docs/chromite/ai-agent.md "암묵적 커밋 앞의 질문")
 * - 2026-12-29 읽지 못한 파일을 목록과 점검에 까닭과 함께 보임 (작업 1079, docs/chromite/script-file-charset.md)
 * - 2026-12-29 라이브러리 쿼리가 부른 코드의 커밋도 물음 (작업 1208,
 *   docs/chromite/ai-agent.md "열린 트랜잭션을 커밋할 수 있는 호출")
 * - 2026-12-29 {@code runMonitoringChecks}가 규칙이 막거나 묻는 연결의 쿼리를 건너뜀 (작업 1231,
 *   docs/chromite/ai-agent.md "둘째 연결의 규칙")
 */
public class LibraryTools extends AgentTool
    implements AIToolAccessClassifier, AIToolOtherConnections, AIToolPreviewProvider, AIToolTransactionGuard {

    private static final String LIBRARY_PLACE = "the @database and @schema of the library query"; //$NON-NLS-1$

    private static final Pattern BATCH_END = Pattern.compile("[\\s;]*GO(\\s+\\d+)?[\\s;]*", Pattern.CASE_INSENSITIVE); //$NON-NLS-1$

    @NotNull
    @Override
    protected JsonElement call(
        @NotNull AIToolCallContext context,
        @NotNull String toolId,
        @NotNull Map<String, Object> args
    ) throws DBException {
        return switch (toolId) {
            case "listLibraryQueries" -> list(args);
            case "getLibraryQuery" -> describe(LibraryReader.find(AgentArgs.require(args, "id")), true);
            case "runLibraryQuery" -> run(context, judgedItem(context, args), args, false);
            case "runMonitoringChecks" -> monitoring(context, args);
            default -> throw unknownTool(toolId);
        };
    }

    @NotNull
    private static JsonElement list(@NotNull Map<String, Object> args) throws DBException {
        String folder = AgentArgs.getString(args, "folder");
        String contains = AgentArgs.getString(args, "contains");
        JsonArray list = new JsonArray();
        for (LibraryReader.Item item : LibraryReader.list()) {
            if (!matchesFolder(item, folder)) {
                continue;
            }
            if (item.error() == null && contains != null && !(item.name() + " " + item.description() + " " + item.sql()).toLowerCase(Locale.ROOT)
                .contains(contains.toLowerCase(Locale.ROOT))) {
                continue;
            }
            list.add(describe(item, false));
        }
        JsonObject json = new JsonObject();
        JsonArray roots = new JsonArray();
        for (LibraryReader.Root root : LibraryReader.roots()) {
            roots.add(root.name() + ": " + root.path());
        }
        json.add("roots", roots);
        json.add("queries", list);
        json.addProperty("count", list.size());
        return json;
    }

    private static boolean matchesFolder(@NotNull LibraryReader.Item item, @Nullable String folder) {
        if (folder == null) {
            return true;
        }
        String f = folder.toLowerCase(Locale.ROOT).replace('\\', '/');
        String itemFolder = item.folder().toLowerCase(Locale.ROOT);
        return itemFolder.equals(f) || itemFolder.startsWith(f + "/") || ("/" + itemFolder + "/").contains("/" + f + "/");
    }

    @NotNull
    private static JsonObject describe(@NotNull LibraryReader.Item item, boolean withSql) {
        JsonObject json = new JsonObject();
        json.addProperty("id", item.id());
        json.addProperty("name", item.name());
        if (item.description() != null) {
            json.addProperty("description", item.description());
        }
        json.addProperty("root", item.root());
        json.addProperty("folder", item.folder());
        if (item.error() != null) {
            json.addProperty("error", "Can't read the file: " + item.error());
            return json;
        }
        if (item.targetName() != null || item.targetId() != null) {
            json.addProperty("target", item.targetName() != null ? item.targetName() : item.targetId());
        }
        if (item.database() != null) {
            json.addProperty("database", item.database());
        }
        if (item.schema() != null) {
            json.addProperty("schema", item.schema());
        }
        JsonArray parameters = new JsonArray();
        for (LibraryReader.Parameter p : item.parameters()) {
            JsonObject param = new JsonObject();
            param.addProperty("name", p.name());
            if (p.label() != null) {
                param.addProperty("label", p.label());
            }
            param.addProperty("type", p.type() == null ? "text" : p.type());
            if (p.defaultValue() != null) {
                param.addProperty("default", p.defaultValue());
            }
            param.addProperty("required", p.required());
            if (!p.choices().isEmpty()) {
                JsonArray choices = new JsonArray();
                p.choices().forEach(choices::add);
                param.add("choices", choices);
            }
            parameters.add(param);
        }
        json.add("parameters", parameters);
        JsonArray thresholds = new JsonArray();
        for (LibraryReader.Threshold t : item.thresholds()) {
            JsonObject threshold = new JsonObject();
            threshold.addProperty("column", t.column());
            if (t.label() != null) {
                threshold.addProperty("label", t.label());
            }
            if (t.warn() != null) {
                threshold.addProperty("warn", t.warn());
            }
            if (t.critical() != null) {
                threshold.addProperty("critical", t.critical());
            }
            threshold.addProperty("scope", t.scope());
            thresholds.add(threshold);
        }
        json.add("thresholds", thresholds);
        if (withSql) {
            json.addProperty("sql", item.sql());
        }
        return json;
    }

    /**
     * The query of the call: the file as it was first read for this call. Every reading compares the file with that one: a
     * query that changed since it was classified and shown to the user is refused, not run.
     */
    @NotNull
    private static LibraryReader.Item judgedItem(@NotNull AIToolCallContext context, @NotNull Map<String, Object> args) throws DBException {
        String id = AgentArgs.require(args, "id");
        if (!(context.getJudgedSource() instanceof LibraryReader.Item judged)) {
            LibraryReader.Item item = LibraryReader.find(id);
            context.setJudgedSource(item);
            return item;
        }
        LibraryReader.Item now = null;
        try {
            now = LibraryReader.find(id);
        } catch (AIToolArgumentException e) {
            // Deleted or renamed meanwhile, or another file has the same name now
        }
        if (!judged.equals(now)) {
            throw new AIToolArgumentException("The library file of '" + judged.name() + "' was " + (now == null ? "deleted or renamed" : "changed") +
                " after this call was decided on, so nothing was run. Call the tool again to run the query as it is now");
        }
        return judged;
    }

    /**
     * Runs one library query; {@code monitoringOnly} skips queries that are not provably read-only.
     */
    @NotNull
    private static JsonObject run(
        @NotNull AIToolCallContext context,
        @NotNull LibraryReader.Item item,
        @NotNull Map<String, Object> args,
        boolean monitoringOnly
    ) throws DBException {
        DBPDataSourceContainer container = target(context, item);
        JsonObject json = new JsonObject();
        json.addProperty("query", item.name());
        json.addProperty("connection", container.getName());
        if (monitoringOnly && AIToolPolicy.getCompanyLimit(container, context.getTool().getId(), AIToolAccess.READ) != null
            && context.getConnection() == null) {
            // The policy judged this call without the query's connection, and the user was not asked about it
            json.addProperty("status", "SKIPPED");
            json.addProperty("reason", "the company policy limits this tool on the connection; pass 'connection' to run its checks");
            return json;
        }
        String refusal = monitoringOnly && context.getConnection() == null
            ? AIToolPolicy.getInstance().getReadRefusal(container, context.getTool()) : null;
        if (refusal != null) {
            json.addProperty("status", "SKIPPED");
            json.addProperty("reason", refusal + "; pass 'connection' to run its checks");
            return json;
        }
        DBPDataSource dataSource = AgentSql.connect(context.getMonitor(), container);
        Bound bound;
        try {
            bound = bind(container, item, AgentArgs.getJson(args, "parameters"));
        } catch (AIToolArgumentException e) {
            if (!monitoringOnly) {
                throw e;
            }
            // As a check with a required parameter: it needs a value from the caller, the server was not asked
            json.addProperty("status", "SKIPPED");
            json.addProperty("reason", e.getMessage());
            return json;
        }
        boolean readOnly = AgentSqlClassifier.classify(
            dataSource, AgentSqlClassifier.stripTrailingDelimiter(dataSource, bound.sql()), getCatalog(context, container, item)).readOnly();
        if (monitoringOnly && !readOnly) {
            json.addProperty("status", "SKIPPED");
            json.addProperty("reason", "the query is not provably read-only; run it with runLibraryQuery (asks the user)");
            return json;
        }
        if (monitoringOnly && AgentSql.isSharedSession(container)) {
            // Not run, like the query above: the check's target is the user's session, where the agent sends no reads
            json.addProperty("status", "SKIPPED");
            json.addProperty("reason", AgentSql.sharedSessionReadRefusal().getMessage());
            return json;
        }
        if (!readOnly && context.getConnection() == null) {
            // The policy judged this call without a connection: a write needs the connection named so its rules apply
            throw new AIToolArgumentException("This library query changes data; pass 'connection' explicitly");
        }
        AgentLimits limits = AgentLimits.of(args, 200);
        String sql = AgentSqlClassifier.trimTrailingDelimiter(dataSource, bound.sql());
        JsonObject answer = AgentSql.runInPlace(context.getMonitor(), container, item.database(), item.schema(),
            LIBRARY_PLACE, readOnly ? AgentSql.Mode.READ_ONLY : AgentSql.Mode.NATIVE, (connection, runner) -> {
                runner.refuseInSharedSession(List.of(sql));
                runner.matchParameterTypes();
                return runner.execute(connection, sql, bound.values(), limits, true);
            });
        // The thresholds judge the first result set; what else the query returned is not left out
        JsonObject result = AgentSql.Runner.firstTable(answer);
        if (answer.has("updateCounts")) {
            result.add("updateCounts", answer.get("updateCounts"));
        }
        JsonArray tables = answer.getAsJsonArray("results");
        if (tables.size() > 1) {
            JsonArray more = new JsonArray();
            for (int i = 1; i < tables.size(); i++) {
                more.add(tables.get(i));
            }
            result.add("moreResults", more);
        }
        json.add("result", result);
        json.add("evaluation", ThresholdEvaluator.evaluate(item.thresholds(), result.getAsJsonArray("rows")));
        json.addProperty("status", json.getAsJsonObject("evaluation").get("status").getAsString());
        if (answer.has(AgentSql.TRANSACTION_NOTE)) {
            json.add(AgentSql.TRANSACTION_NOTE, answer.get(AgentSql.TRANSACTION_NOTE));
        }
        if (!readOnly) {
            QueryTools.addTransactionState(context.getMonitor(), container, item.database(), json);
        }
        return json;
    }

    @NotNull
    private static JsonElement monitoring(@NotNull AIToolCallContext context, @NotNull Map<String, Object> args) throws DBException {
        String folder = AgentArgs.require(args, "folder");
        JsonArray checks = new JsonArray();
        int ok = 0, warn = 0, critical = 0, noThresholds = 0, skipped = 0, failed = 0;
        for (LibraryReader.Item item : LibraryReader.list()) {
            if (!matchesFolder(item, folder)) {
                continue;
            }
            if (context.getMonitor().isCanceled()) {
                break;
            }
            JsonObject check;
            if (item.error() != null) {
                check = new JsonObject();
                check.addProperty("query", item.name());
                check.addProperty("status", "ERROR");
                check.addProperty("error", "Can't read the library file: " + item.error());
            } else if (item.parameters().stream().anyMatch(p -> p.required() && p.defaultValue() == null)) {
                check = new JsonObject();
                check.addProperty("query", item.name());
                check.addProperty("status", "SKIPPED");
                check.addProperty("reason", "needs parameters without defaults; run it with runLibraryQuery");
            } else {
                try {
                    check = run(context, item, args, true);
                    // The table is in the result for the model; keep the summary lean
                    JsonObject result = check.getAsJsonObject("result");
                    if (result != null && result.getAsJsonArray("rows").size() > 20) {
                        JsonArray first = new JsonArray();
                        for (int i = 0; i < 20; i++) {
                            first.add(result.getAsJsonArray("rows").get(i));
                        }
                        result.add("rows", first);
                        result.addProperty("rowsShown", 20);
                    }
                } catch (DBException e) {
                    check = new JsonObject();
                    check.addProperty("query", item.name());
                    check.addProperty("status", "ERROR");
                    check.addProperty("error", AISecretMask.maskConnectionText(AIToolExecutor.getMessage(e)));
                }
            }
            switch (check.get("status").getAsString()) {
                case "OK" -> ok++;
                case "WARN" -> warn++;
                case "CRITICAL" -> critical++;
                case "NO_THRESHOLDS" -> noThresholds++;
                case "SKIPPED" -> skipped++;
                default -> failed++;
            }
            checks.add(check);
        }
        JsonObject summary = new JsonObject();
        summary.addProperty("ok", ok);
        summary.addProperty("warn", warn);
        summary.addProperty("critical", critical);
        summary.addProperty("noThresholds", noThresholds);
        summary.addProperty("skipped", skipped);
        summary.addProperty("error", failed);
        summary.addProperty("overall", critical > 0 ? "CRITICAL" : warn > 0 ? "WARN" : failed > 0 ? "ERROR" : checks.isEmpty() ? "NO_QUERIES" : "OK");
        JsonObject json = new JsonObject();
        json.addProperty("folder", folder);
        json.add("summary", summary);
        json.add("checks", checks);
        if (noThresholds > 0) {
            json.addProperty("note", noThresholds + " queries have no thresholds: report their values and flag only obvious problems");
        }
        return json;
    }

    @NotNull
    private static DBPDataSourceContainer target(@NotNull AIToolCallContext context, @NotNull LibraryReader.Item item) throws DBException {
        if (context.getConnection() != null) {
            return context.getConnection();
        }
        if (item.targetId() != null) {
            try {
                return AIToolConnections.find(item.targetId());
            } catch (AIToolArgumentException e) {
                // a colleague's file: the ID differs, try the name
            }
        }
        if (item.targetName() != null) {
            return AIToolConnections.find(item.targetName());
        }
        throw new AIToolArgumentException("Library query '" + item.name() + "' has no fixed target; pass 'connection'");
    }

    // Where the query will run (run)
    @NotNull
    private static BareCalls.Catalog getCatalog(
        @NotNull AIToolCallContext context,
        @NotNull DBPDataSourceContainer container,
        @NotNull LibraryReader.Item item
    ) {
        return query -> AgentSql.runInPlace(
            context.getMonitor(), container, item.database(), item.schema(), LIBRARY_PLACE, AgentSql.Mode.METADATA, query);
    }

    /**
     * A library query ready to send.
     *
     * @param sql        the text to classify and send, with {@code ?} for each bound value
     * @param values     the bound values in the order of the {@code ?}
     * @param parameters the bound values by parameter name, for the preview
     */
    record Bound(@NotNull String sql, @NotNull List<Object> values, @NotNull Map<String, Object> parameters) {
    }

    /**
     * Replaces the {@code :name} parameters with {@code ?}. The engine's parser finds them, as in the query window: with the
     * dialect of the connection, or of its driver while it is not connected. The rest of the text stays as it is saved.
     */
    @NotNull
    static Bound bind(@NotNull DBPDataSourceContainer container, @NotNull LibraryReader.Item item, @Nullable JsonElement given)
        throws AIToolArgumentException {
        JsonObject values = given != null && given.isJsonObject() ? given.getAsJsonObject() : new JsonObject();
        List<SQLScriptElement> elements = SQLScriptBatches.extractQueries(container, item.sql());
        String sql = withoutBatchDelimiter(container, item.sql(), elements);
        // By the place in the text
        Map<Integer, SQLQueryParameter> markers = new TreeMap<>();
        for (SQLScriptElement element : elements) {
            if (element instanceof SQLQuery query) {
                for (SQLQueryParameter parameter : CommonUtils.safeList(query.getParameters())) {
                    markers.put(query.getOffset() + parameter.getTokenOffset(), parameter);
                }
            }
        }
        StringBuilder out = new StringBuilder();
        List<Object> bound = new ArrayList<>();
        Map<String, Object> parameters = new LinkedHashMap<>();
        int position = 0;
        for (Map.Entry<Integer, SQLQueryParameter> entry : markers.entrySet()) {
            int start = entry.getKey();
            int end = start + entry.getValue().getTokenLength();
            if (start < position || end > sql.length()) {
                continue;
            }
            String marker = sql.substring(start, end);
            // By the text, not by the parameter's name: the parser gives a variable in a string or comment without its ${ }
            if (marker.startsWith("$") || marker.startsWith("{{")) {
                throw new AIToolArgumentException("The query has the variable " + marker + ": its value would become part of the SQL text, " +
                    "which this tool does not do. The user can run the query from the Query Library");
            }
            if (!entry.getValue().isNamed()) {
                throw new AIToolArgumentException("The query has the unnamed parameter '" + marker + "'; library parameters need a name (:name)");
            }
            String name = entry.getValue().getName();
            Object value = value(item, name, values);
            bound.add(value);
            parameters.putIfAbsent(name, value);
            out.append(sql, position, start).append('?');
            position = end;
        }
        out.append(sql, position, sql.length());
        return new Bound(out.toString(), bound, parameters);
    }

    /**
     * SQL Server: the text without the {@code GO} at its end, which is not SQL (the query window does not send it either).
     * Several batches are refused before the user is asked: the call sends one text, where the server would refuse GO.
     */
    @NotNull
    private static String withoutBatchDelimiter(
        @NotNull DBPDataSourceContainer container,
        @NotNull String sql,
        @NotNull List<SQLScriptElement> elements
    ) throws AIToolArgumentException {
        if (DbFamily.of(container) != DbFamily.SQLSERVER || elements.isEmpty()) {
            return sql;
        }
        if (elements.size() > 1) {
            throw new AIToolArgumentException("The query has " + elements.size() + " batches (GO), and this tool runs one. The user can run it " +
                "from the Query Library, or run its SQL (getLibraryQuery) with runScript");
        }
        SQLScriptElement batch = elements.getFirst();
        int end = batch.getOffset() + batch.getLength();
        return end <= sql.length() && BATCH_END.matcher(sql.substring(end)).matches() ? sql.substring(0, end) : sql;
    }

    /**
     * The value to bind: the given one, else the default. An empty value is NULL, as an empty field of the app's parameter
     * dialog. A parameter that is neither given nor defined is refused: bound as NULL, the query would run and find nothing.
     */
    @Nullable
    private static Object value(@NotNull LibraryReader.Item item, @NotNull String name, @NotNull JsonObject values)
        throws AIToolArgumentException {
        LibraryReader.Parameter parameter = item.parameters().stream().filter(p -> p.name().equalsIgnoreCase(name)).findFirst().orElse(null);
        JsonElement given = null;
        for (Map.Entry<String, JsonElement> e : values.entrySet()) {
            if (e.getKey().equalsIgnoreCase(name)) {
                given = e.getValue();
            }
        }
        if (given == null && parameter == null) {
            throw new AIToolArgumentException("Parameter '" + name + "' has no value; pass it in 'parameters' (null for SQL NULL)");
        }
        String text = given != null && !given.isJsonNull() ? given.getAsString() : parameter == null ? null : parameter.defaultValue();
        if (CommonUtils.isEmpty(text) && parameter != null && parameter.required()) {
            throw new AIToolArgumentException("Parameter '" + name + "' is required");
        }
        String type = parameter == null || parameter.type() == null ? "text" : parameter.type().toLowerCase(Locale.ROOT);
        if (CommonUtils.isEmpty(text)) {
            return switch (type) {
                case "number" -> new AgentSql.NullValue(Types.NUMERIC);
                case "date" -> new AgentSql.NullValue(Types.DATE);
                case "datetime" -> new AgentSql.NullValue(Types.TIMESTAMP);
                case "boolean" -> new AgentSql.NullValue(Types.BOOLEAN);
                default -> null;
            };
        }
        String trimmed = text.trim();
        if (type.equals("date") || type.equals("datetime")) {
            try {
                trimmed = DateTimeDataFormatter.toIsoText(RelativeDate.resolve(trimmed));
            } catch (DateTimeParseException e) {
                throw new AIToolArgumentException("Parameter '" + name + "': " + e.getMessage() + ", not " + text);
            }
        }
        try {
            return switch (type) {
                case "number" -> toNumber(new BigDecimal(trimmed));
                case "date" -> LocalDate.parse(trimmed);
                case "datetime" -> trimmed.indexOf(':') < 0
                    ? LocalDate.parse(trimmed).atStartOfDay()
                    : LocalDateTime.parse(trimmed.replace(' ', 'T'));
                case "boolean" -> switch (trimmed.toLowerCase(Locale.ROOT)) {
                    case "true", "1", "yes", "y" -> Boolean.TRUE;
                    case "false", "0", "no", "n" -> Boolean.FALSE;
                    default -> throw new IllegalArgumentException("Not a boolean");
                };
                default -> text;
            };
        } catch (RuntimeException e) {
            throw new AIToolArgumentException("Parameter '" + name + "' must be a " + type + ": " + text);
        }
    }

    /**
     * An integer as INTEGER or BIGINT: functions that take only an integer refuse a decimal. 10.0 stays a decimal, as in SQL.
     */
    @NotNull
    private static Object toNumber(@NotNull BigDecimal number) {
        if (number.scale() > 0) {
            return number;
        }
        try {
            long value = number.longValueExact();
            return value == (int) value ? (Object) (int) value : (Object) value;
        } catch (ArithmeticException e) {
            return number;
        }
    }

    // ------------------------------------------------------------------ policy hooks

    // A library query is any SQL the user saved: runLibraryQuery can be as dangerous as it
    @NotNull
    @Override
    public AIToolAccess getHighestAccess(@NotNull AIFunctionDescriptor tool) {
        return tool.getId().equals("runLibraryQuery") ? AIToolAccess.DANGEROUS : tool.getAccess();
    }

    @NotNull
    @Override
    public AIToolAccess classify(@NotNull AIToolCallContext context, @NotNull Map<String, Object> arguments) throws DBException {
        if (!context.getTool().getId().equals("runLibraryQuery")) {
            return AIToolAccess.READ;
        }
        LibraryReader.Item item = judgedItem(context, arguments);
        DBPDataSource dataSource = context.getDataSource();
        Bound bound = bind(target(context, item), item, AgentArgs.getJson(arguments, "parameters"));
        String sql = AgentSqlClassifier.stripTrailingDelimiter(dataSource, bound.sql());
        if (!AgentSqlClassifier.classify(dataSource, sql, getCatalog(context, target(context, item), item)).readOnly()) {
            AgentSql.refuseSeveralStatements(context.getMonitor(), dataSource, sql);
            SharedSessionRules.refuse(context.getMonitor(), target(context, item), item.database(), List.of(sql));
            return AgentSqlClassifier.access(dataSource, sql, null);
        }
        DBPDataSourceContainer container = context.getConnection();
        if (container != null) {
            // A read is refused before a question that a policy rule may ask, as AgentSql.run would refuse it after the answer
            AgentSql.refuseSharedSessionRead(context, container);
        }
        return AIToolAccess.READ;
    }

    @Nullable
    @Override
    public Risk findTransactionRisk(@NotNull AIToolCallContext context, @NotNull Map<String, Object> arguments) throws DBException {
        LibraryReader.Item item = judgedItem(context, arguments);
        DBPDataSourceContainer target = target(context, item);
        Bound bound = bind(target, item, AgentArgs.getJson(arguments, "parameters"));
        AgentSql.refuseAfterLostTransaction(context.getMonitor(), target, item.database(), item.schema());
        return QueryTools.transactionRisk(context.getMonitor(), target, item.database(), item.schema(), List.of(bound.sql()));
    }

    // runMonitoringChecks skips the queries of a limited connection one by one (run)
    @NotNull
    @Override
    public List<DBPDataSourceContainer> getOtherConnections(@NotNull AIToolCallContext context, @NotNull Map<String, Object> arguments)
        throws DBException {
        return context.getConnection() == null && context.getTool().getId().equals("runLibraryQuery")
            ? List.of(target(context, judgedItem(context, arguments))) : List.of();
    }

    @Nullable
    @Override
    public String getPreview(@NotNull AIToolCallContext context, @NotNull Map<String, Object> arguments) throws DBException {
        if (!context.getTool().getId().equals("runLibraryQuery")) {
            return null;
        }
        LibraryReader.Item item = judgedItem(context, arguments);
        DBPDataSourceContainer target = target(context, item);
        StringBuilder preview = new StringBuilder(
            AgentSqlClassifier.askedBecause(target.getDataSource(), List.of(item.sql()), getCatalog(context, target, item)))
            .append("-- ").append(AgentArgs.toLine(item.name())).append('\n');
        if (item.database() != null) {
            preview.append("-- database: ").append(AgentArgs.toLine(item.database())).append('\n');
        }
        if (item.schema() != null) {
            preview.append("-- schema: ").append(AgentArgs.toLine(item.schema())).append('\n');
        }
        preview.append(item.sql());
        Bound bound = bind(target, item, AgentArgs.getJson(arguments, "parameters"));
        // The values that are bound, also the defaults the call does not name; text in quotes on one line
        bound.parameters().forEach((name, value) -> preview.append("\n-- ").append(AgentArgs.toLine(name)).append(" = ").append(
            value == null || value instanceof AgentSql.NullValue ? "NULL"
                : value instanceof Number || value instanceof Boolean ? value
                : AgentArgs.toLine(new JsonPrimitive(value.toString()).toString())));
        return preview.toString();
    }

    @NotNull
    @Override
    public List<AIPendingTransaction> findPendingTransactions(
        @NotNull AIToolCallContext context,
        @NotNull Map<String, Object> arguments
    ) throws DBException {
        // runMonitoringChecks runs reads only
        return context.getTool().getId().equals("runLibraryQuery")
            ? implicitCommitRisk(context, judgedItem(context, arguments)) : List.of();
    }

    @NotNull
    private static List<AIPendingTransaction> implicitCommitRisk(@NotNull AIToolCallContext context, @NotNull LibraryReader.Item item)
        throws DBException {
        return context.getDataSource() == null ? List.of() : QueryTools.implicitCommitRisk(context, List.of(item.sql()),
            AgentSql.getNamedDatabase(context.getMonitor(), requireConnection(context), item.database()), item.schema());
    }

    @Override
    public void resolvePendingTransactions(
        @NotNull AIToolCallContext context,
        @NotNull Map<String, Object> arguments,
        @NotNull AIToolConfirmationAnswer answer
    ) throws DBException {
        LibraryReader.Item item = judgedItem(context, arguments);
        DBPDataSourceContainer container = requireConnection(context);
        AgentSql.endCallTransaction(context.getMonitor(), container,
            AgentSql.getNamedDatabase(context.getMonitor(), container, item.database()), item.schema(),
            answer == AIToolConfirmationAnswer.COMMIT);
    }
}
