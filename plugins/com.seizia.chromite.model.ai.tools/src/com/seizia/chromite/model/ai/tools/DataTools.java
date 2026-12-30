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
import com.seizia.chromite.ext.mssql.SQLServerUtils;
import com.seizia.chromite.ext.postgresql.model.PostgreDataSource;
import com.seizia.chromite.model.DBPDataSource;
import com.seizia.chromite.model.DBPDataSourceContainer;
import com.seizia.chromite.model.DBUtils;
import com.seizia.chromite.model.ai.agent.AIToolArgumentException;
import com.seizia.chromite.model.ai.agent.AIToolCallContext;
import com.seizia.chromite.model.ai.agent.AIToolConnections;
import com.seizia.chromite.model.ai.agent.AIToolExecutor;
import com.seizia.chromite.model.ai.agent.AIToolOtherConnections;
import com.seizia.chromite.model.ai.agent.AIToolPreviewProvider;
import com.seizia.chromite.model.data.DBDAttributeValue;
import com.seizia.chromite.model.data.DBDUncertainTime;
import com.seizia.chromite.model.data.resultset.StoredRowKey;
import com.seizia.chromite.model.exec.DBCExecutionContext;
import com.seizia.chromite.model.exec.SessionSavepoints;
import com.seizia.chromite.model.sql.parser.SQLScriptParser;
import com.seizia.chromite.model.struct.DBSEntity;
import com.seizia.chromite.model.struct.DBSEntityAttribute;
import com.seizia.chromite.model.struct.DBSObjectContainer;

import java.math.BigDecimal;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Savepoint;
import java.sql.Types;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;

/**
 * Data tools: sample, count, column profile, result comparison (READ); insert, update, delete rows by key (WRITE).
 *
 * 설계:
 * <ul>
 *     <li>읽기 도구가 만드는 SELECT에 모델의 {@code where}·{@code orderBy}가 들어가므로, 완성된 문장 전체를 분류기로 다시 검사한다
 *     ({@link QueryTools#requireReadOnly}). 식별자는 방언으로 따옴표를 붙인다.</li>
 *     <li>{@code updateRows}·{@code deleteRows}는 키가 기본 키나 고유 인덱스의 열을 모두 덮어야 한다. 키가 고유하지 않으면 한 번에 여러 행이 바뀌는 사고가
 *     나므로 실행 전에 거부한다. 덮어도 여러 행이 맞을 수 있으므로(부분 인덱스, NULL, 지키지 않는 기본 키 등) 키마다 문장 앞에서 행을
 *     세어 둘 이상이면 거부한다. 갱신 수로 판단하지 않는 까닭: SQL Server는 트리거가 바꾼 행의 수를 답할 수 있다.
 *     쓰기는 {@link AgentSql.Mode#ATOMIC}(자동 커밋 연결: 한 호출 = 한 트랜잭션, 수동 커밋 연결: 열어 둠).</li>
 *     <li>{@code profileColumns}는 열마다 집계 쿼리를 따로 돌린다. 형식 때문에 MIN/MAX가 안 되는 열(긴 텍스트, XML)은 그 값만 빠지고
 *     PostgreSQL은 저장점으로 나머지 열을 계속한다. 저장점이 없는 서버(Redshift 등)에서는 저장점 없이 읽어, 처음 실패한 뒤의 값은 오류로 나온다.</li>
 * </ul>
 *
 * 변경 이력:
 * - 2026-11-07 최초 작성
 * - 2026-11-15 도구 정리(docs/chromite/ai-agent.md "별칭"): sampleRows의 format → rowFormat, compareQueryResults의 maxRows → limit
 * - 2026-12-21 sampleRows의 {@code table} 멤버를 쪽과 함께 재도록 {@link AgentSql.Runner#queryPage}에 넘김. 전에는 잰 뒤에 붙였다
 *   (결함 651, docs/chromite/ai-agent.md "결과 자르기")
 * - 2026-12-26 compareQueryResults의 상대 연결에도 회사 정책의 상한을 적용 (작업 739, docs/chromite/company-policy.md "도구 권한의 상한")
 * - 2026-12-27 profileColumns가 저장점이 없는 서버에 저장점을 보내지 않음. 그 실패로 도구 전체가 실패했다
 *   (작업 764, docs/chromite/transactions.md "저장점이 없는 서버")
 * - 2026-12-27 드라이버가 글 없이 던진 오류도 결과에 말로 적음({@link AIToolExecutor#getMessage}) (작업 773)
 * - 2026-12-27 updateRows·deleteRows의 키 하나가 여러 행을 바꾸지 않음. NULL이 든 키, 부분 고유 인덱스, 상속한 테이블의 같은 키 등에서 여러
 *   행을 바꾸고 커밋했다 (작업 822, docs/chromite/ai-agent.md "키 하나는 한 행")
 * - 2026-12-27 {@code sampleRows}·{@code countRows}의 {@code where}에서 CR로 끝낸 줄 주석이 뒤의 조건을 삼키지 않게 함
 *   (작업 860, docs/chromite/model-fixes.md "원문을 보내는 길의 홀로 있는 CR")
 * - 2026-12-28 SQL Server에서 트리거가 낸 답을 끝까지 읽음({@link #executeRowChange}). 트리거가 {@code SELECT}하면 도구가 실패했고, 행을 고친 뒤
 *   {@code SELECT}하고 오류를 내면 서버가 롤백한 변경을 성공이라고 답했다 (작업 942, docs/chromite/ai-agent.md "트리거가 있는 테이블의 행 도구")
 * - 2026-12-28 updateRows·deleteRows가 MySQL·MariaDB의 FLOAT 키를 저장된 값으로 바꿔 행을 찾음({@link #findStoredKey}). 결과에 보인 값으로 찾으면
 *   똑같이 보이는 다른 행을 고치거나 지웠다 (작업 956, docs/chromite/ai-agent.md "FLOAT 키로 찾는 행")
 * - 2026-12-28 updateRows·deleteRows가 SQLite의 키를 읽은 값 그대로 찾음: 앱이 쓴 날짜 키가 언제나 0행이었다 (작업 969,
 *   docs/chromite/sqlite-date-text.md)
 * - 2026-12-28 어느 FLOAT 열이 반올림되는지 그리드와 같은 곳({@link StoredRowKey})에서 묻게 함 (작업 966, 같은 문서 같은 절)
 * - 2026-12-28 SQLite의 이진 열에 글로 저장된 {@code 0x00ff}도 키로 찾음({@link AgentValues#toGivenKey}) (작업 989,
 *   docs/chromite/ai-agent.md "이진 열에 주는 글")
 * - 2026-12-28 SQLite의 키 {@code 0x00ff}를 바이트와 글로 함께 찾고, 두 행이 모두 맞으면 거절함({@link AgentValues#getShownBytes}). 이진 열이
 *   아니면 바이트를 찾지 못했고, 둘 다 있으면 다른 행을 고칠 수 있었다 (작업 1006, docs/chromite/ai-agent.md "SQLite의 섞인 열")
 * - 2026-12-28 compareQueryResults가 같은 키의 행을 모두 비교하고, 다 비교하지 못했으면 같다고 답하지 않음({@link #compare}). 키마다 마지막 행만
 *   비교해서, 없어진 행이 있어도 {@code equal: true}였다 (작업 962, docs/chromite/ai-agent.md "결과 비교")
 * - 2026-12-28 드라이버가 정확히 말하지 못하는 시각을 키로 받으면 거절함({@link #checkKeyTimes}): 다른 행의 시각일 수 있다
 *   (작업 983, docs/chromite/missing-times.md). SQL Server {@code datetimeoffset}의 1582년 10월도 거절함
 *   (작업 1028, docs/chromite/offset-seconds.md)
 * - 2026-12-28 insertRows·updateRows가 서버가 말없이 바꿔 저장한 값을 거절함({@link MySQLWriteCheck}, {@link AgentValues#checkText}): strict가
 *   아닌 MySQL·MariaDB에서 잘린 글과 999.99가 된 수를 성공이라고 답했다 (작업 1067, docs/chromite/ai-agent.md "서버가 바꿔 저장한 값")
 * - 2026-12-28 {@code insertRows}, {@code updateRows}, {@code deleteRows}가 형식이 틀린 인자를 묻기 전에 거절함({@link #getPreview}) (작업 1110, docs/chromite/ai-agent.md
 *   "묻기 전에 거절하는 인자")
 * - 2026-12-28 profileColumns도 테이블 이름이 파일로 읽히는지 봄
 *   (작업 1121, docs/chromite/ai-agent.md "읽기에서 부를 수 있는 함수")
 * - 2026-12-28 다섯 서버의 조회와 조건이 부르는 함수도 봄 (작업 1121, docs/chromite/ai-agent.md "다섯 서버의 함수")
 * - 2026-12-29 확인 요청의 값을 실제로 읽는 JSON으로 한 줄에 보이고, 테이블 이름에 줄 바꿈이 있으면 거절함 (작업 1124, docs/chromite/ai-agent.md "확인 요청의 줄")
 * - 2026-12-29 확인 요청의 테이블을 문장이 쓸 이름으로, DB와 함께 보임({@link AgentNames#describeTarget})
 *   (작업 1216, docs/chromite/ai-agent.md "호출의 DB와 드라이버")
 * - 2026-12-29 {@code compareQueryResults}의 {@code connectionB}에도 그 연결의 규칙을 적용 (작업 1231,
 *   docs/chromite/ai-agent.md "둘째 연결의 규칙")
 * - 2026-12-29 열 이름을 서버의 이름으로 씀. 이름이 따옴표째 {@code "v"}인 열의 값이 열 {@code v}로 갔다 (작업 979, docs/chromite/ai-agent.md
 *   "이름이 따옴표째인 열")
 * - 2026-12-29 insertRows·updateRows가 DECIMAL(10,0) 열에 넣는 소수를 거절함({@link AgentValues#checkWholeNumber}) (작업 1299)
 * - 2026-12-29 insertRows의 답이 넣은 번호보다 뒤처진 카운터를 알림({@link WrittenNumbers}) (작업 1298)
 * - 2026-12-29 insertRows와 updateRows가 한 열을 뜻하는 두 이름을 거절함 (작업 1282)
 * - 2026-12-30 insertRows와 updateRows가 SQLite에서 다른 수로 저장될 수를 거절함({@link AgentValues#checkSQLiteNumber}) (작업 1353)
 */
public class DataTools extends AgentTool implements AIToolOtherConnections, AIToolPreviewProvider {

    private static final int MAX_PROFILE_COLUMNS = 30;
    private static final int COMPARE_SAMPLES = 20;
    // Whole values would need gigabytes at the most rows of both results
    private static final int COMPARE_CELL_CHARS = 2000;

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
        String database = AgentArgs.getString(args, "database");
        return switch (toolId) {
            case "sampleRows" -> sample(context, container, dataSource, family, database, args);
            case "countRows" -> count(context, container, dataSource, family, database, args);
            case "profileColumns" -> profile(context, container, dataSource, family, database, args);
            case "compareQueryResults" -> compare(context, container, dataSource, args);
            case "insertRows" -> insert(context, container, dataSource, family, database, args);
            case "updateRows", "deleteRows" -> updateOrDelete(context, container, dataSource, family, database, args, toolId.equals("deleteRows"));
            default -> throw unknownTool(toolId);
        };
    }

    // ------------------------------------------------------------------ read

    @NotNull
    private static JsonElement sample(
        @NotNull AIToolCallContext context,
        @NotNull DBPDataSourceContainer container,
        @NotNull DBPDataSource dataSource,
        @NotNull DbFamily family,
        @Nullable String database,
        @NotNull Map<String, Object> args
    ) throws DBException {
        String table = AgentArgs.require(args, "table");
        AgentLimits limits = AgentLimits.of(args, 20);
        boolean objects = !"arrays".equalsIgnoreCase(AgentArgs.getString(args, "rowFormat"));
        return AgentSql.run(context.getMonitor(), container, database, AgentSql.Mode.READ_ONLY, (connection, runner) -> {
            AgentNames.QName name = AgentNames.resolve(connection, family, table);
            String sql = SQLScriptParser.fixLineFeeds(
                dataSource, "SELECT * FROM " + name.quoted(dataSource) + where(args) + orderBy(args));
            QueryTools.requireReadOnly(dataSource, sql, "sampleRows", BareCalls.Catalog.of(connection, runner));
            JsonObject members = new JsonObject();
            members.addProperty("table", name.display());
            return runner.queryPage(connection, sql, Math.max(0, AgentArgs.getInt(args, "offset", 0)), limits, objects, members);
        });
    }

    @NotNull
    private static JsonElement count(
        @NotNull AIToolCallContext context,
        @NotNull DBPDataSourceContainer container,
        @NotNull DBPDataSource dataSource,
        @NotNull DbFamily family,
        @Nullable String database,
        @NotNull Map<String, Object> args
    ) throws DBException {
        String table = AgentArgs.require(args, "table");
        return AgentSql.run(context.getMonitor(), container, database, AgentSql.Mode.READ_ONLY, (connection, runner) -> {
            AgentNames.QName name = AgentNames.resolve(connection, family, table);
            String sql = SQLScriptParser.fixLineFeeds(dataSource, "SELECT COUNT(*) FROM " + name.quoted(dataSource) + where(args));
            QueryTools.requireReadOnly(dataSource, sql, "countRows", BareCalls.Catalog.of(connection, runner));
            JsonObject rows = runner.query(connection, sql, null, new AgentLimits(1, 100, AgentLimits.DEFAULT_BYTES), false);
            JsonObject json = new JsonObject();
            json.addProperty("table", name.display());
            json.add("count", rows.getAsJsonArray("rows").get(0).getAsJsonArray().get(0));
            return json;
        });
    }

    @NotNull
    private static JsonElement profile(
        @NotNull AIToolCallContext context,
        @NotNull DBPDataSourceContainer container,
        @NotNull DBPDataSource dataSource,
        @NotNull DbFamily family,
        @Nullable String database,
        @NotNull Map<String, Object> args
    ) throws DBException {
        String table = AgentArgs.require(args, "table");
        int topN = Math.max(0, Math.min(50, AgentArgs.getInt(args, "topN", 5)));
        List<String> wanted = AgentArgs.getList(args, "columns");
        return AgentSql.run(context.getMonitor(), container, database, AgentSql.Mode.READ_ONLY, (connection, runner) -> {
            AgentNames.QName name = AgentNames.resolve(connection, family, table);
            String from = name.quoted(dataSource);
            // Some databases read a file for a table name that they don't know
            QueryTools.requireReadOnly(dataSource, "SELECT * FROM " + from, "profileColumns", BareCalls.Catalog.of(connection, runner));
            AgentValues.TableColumns columns = AgentValues.columns(connection, dataSource, name);
            List<String> selected = new ArrayList<>();
            if (wanted.isEmpty()) {
                selected.addAll(columns.types().keySet());
            } else {
                for (String w : wanted) {
                    selected.add(columns.column(w));
                }
            }
            if (selected.size() > MAX_PROFILE_COLUMNS) {
                selected = selected.subList(0, MAX_PROFILE_COLUMNS);
            }
            JsonArray result = new JsonArray();
            AgentLimits one = new AgentLimits(1, 200, AgentLimits.DEFAULT_BYTES);
            for (String column : selected) {
                if (runner.getMonitor().isCanceled()) {
                    break;
                }
                String q = dataSource.getSQLDialect().getQuotedObjectName(column);
                JsonObject profile = new JsonObject();
                profile.addProperty("column", column);
                String refusal = columns.getRefusal(column);
                if (refusal != null) {
                    profile.addProperty("error", refusal);
                    result.add(profile);
                    continue;
                }
                profile.add("counts", tryQuery(connection, runner, family,
                    "SELECT COUNT(*) AS total_rows, COUNT(" + q + ") AS non_null, COUNT(DISTINCT " + q + ") AS distinct_values FROM " + from, one));
                profile.add("range", tryQuery(connection, runner, family,
                    "SELECT MIN(" + q + ") AS min_value, MAX(" + q + ") AS max_value FROM " + from, one));
                if (topN > 0) {
                    profile.add("topValues", tryQuery(connection, runner, family,
                        "SELECT " + q + " AS value_, COUNT(*) AS rows_ FROM " + from + " GROUP BY " + q + " ORDER BY COUNT(*) DESC",
                        new AgentLimits(topN, 200, AgentLimits.DEFAULT_BYTES)));
                }
                result.add(profile);
            }
            JsonObject json = new JsonObject();
            json.addProperty("table", name.display());
            json.add("columns", result);
            return json;
        });
    }

    @NotNull
    private static JsonElement tryQuery(
        @NotNull Connection connection,
        @NotNull AgentSql.Runner runner,
        @NotNull DbFamily family,
        @NotNull String sql,
        @NotNull AgentLimits limits
    ) throws SQLException {
        Savepoint savepoint = family == DbFamily.POSTGRESQL && !connection.getAutoCommit()
            && SessionSavepoints.isSupported(runner.getSession().getDataSource()) ? connection.setSavepoint() : null;
        try {
            JsonObject table = runner.queryPage(connection, sql, 0, limits, true);
            JsonArray rows = table.getAsJsonArray("rows");
            return limits.maxRows() == 1 && rows.size() == 1 ? rows.get(0) : rows;
        } catch (SQLException e) {
            if (savepoint != null) {
                connection.rollback(savepoint);
            }
            return AgentJson.error(AIToolExecutor.getMessage(e), null);
        }
    }

    @NotNull
    @Override
    public List<DBPDataSourceContainer> getOtherConnections(@NotNull AIToolCallContext context, @NotNull Map<String, Object> arguments)
        throws DBException {
        String otherName = context.getTool().getId().equals("compareQueryResults") ? AgentArgs.getString(arguments, "connectionB") : null;
        return otherName == null ? List.of() : List.of(AIToolConnections.find(otherName));
    }

    @NotNull
    private static JsonElement compare(
        @NotNull AIToolCallContext context,
        @NotNull DBPDataSourceContainer container,
        @NotNull DBPDataSource dataSource,
        @NotNull Map<String, Object> args
    ) throws DBException {
        String sqlA = AgentSqlClassifier.stripTrailingDelimiter(dataSource, AgentArgs.require(args, "sqlA"));
        String rawB = AgentArgs.require(args, "sqlB");
        String otherName = AgentArgs.getString(args, "connectionB");
        DBPDataSourceContainer other = otherName == null ? container : AIToolConnections.find(otherName);
        DBPDataSource otherSource = AgentSql.connect(context.getMonitor(), other);
        String sqlB = AgentSqlClassifier.stripTrailingDelimiter(otherSource, rawB);
        String database = AgentArgs.getString(args, "database");
        String databaseB = AgentArgs.getString(args, "databaseB");
        QueryTools.requireReadOnly(dataSource, sqlA, "compareQueryResults", AgentSql.catalog(context.getMonitor(), container, database));
        QueryTools.requireReadOnly(otherSource, sqlB, "compareQueryResults", AgentSql.catalog(context.getMonitor(), other, databaseB));
        int maxRows = Math.max(1, Math.min(100_000, AgentArgs.getInt(args, AgentLimits.PARAM_LIMIT, 10_000)));
        AgentLimits limits = new AgentLimits(maxRows, COMPARE_CELL_CHARS, Integer.MAX_VALUE);
        JsonObject a = AgentSql.run(context.getMonitor(), container, database, AgentSql.Mode.READ_ONLY,
            (connection, runner) -> runner.queryPage(connection, sqlA, 0, limits, true));
        JsonObject b = AgentSql.run(context.getMonitor(), other, databaseB, AgentSql.Mode.READ_ONLY,
            (connection, runner) -> runner.queryPage(connection, sqlB, 0, limits, true));
        List<String> keyColumns = AgentArgs.getList(args, "keyColumns");
        JsonObject json = new JsonObject();
        json.addProperty("rowsA", a.get("rowCount").getAsInt());
        json.addProperty("rowsB", b.get("rowCount").getAsInt());
        json.addProperty("truncated", a.get("hasMore").getAsBoolean() || b.get("hasMore").getAsBoolean());
        JsonArray onlyA = new JsonArray();
        JsonArray onlyB = new JsonArray();
        JsonArray different = new JsonArray();
        int countOnlyA = 0;
        int countOnlyB = 0;
        int countDifferent = 0;
        int countDifferentUnique = 0;
        int repeatedKeys = 0;
        if (keyColumns.isEmpty()) {
            // Multiset comparison of whole rows
            Map<String, Integer> remaining = new HashMap<>();
            for (JsonElement row : a.getAsJsonArray("rows")) {
                remaining.merge(normalize(row), 1, Integer::sum);
            }
            for (JsonElement row : b.getAsJsonArray("rows")) {
                String key = normalize(row);
                Integer n = remaining.get(key);
                if (n == null || n == 0) {
                    countOnlyB++;
                    if (onlyB.size() < COMPARE_SAMPLES) {
                        onlyB.add(row);
                    }
                } else {
                    remaining.put(key, n - 1);
                }
            }
            for (JsonElement row : a.getAsJsonArray("rows")) {
                String key = normalize(row);
                Integer n = remaining.get(key);
                if (n != null && n > 0) {
                    remaining.put(key, n - 1);
                    countOnlyA++;
                    if (onlyA.size() < COMPARE_SAMPLES) {
                        onlyA.add(row);
                    }
                }
            }
        } else {
            Map<String, List<JsonObject>> mapA = byKey(a.getAsJsonArray("rows"), keyColumns);
            Map<String, List<JsonObject>> mapB = byKey(b.getAsJsonArray("rows"), keyColumns);
            for (Map.Entry<String, List<JsonObject>> e : mapA.entrySet()) {
                List<JsonObject> rowsB = mapB.getOrDefault(e.getKey(), List.of());
                boolean repeated = e.getValue().size() > 1 || rowsB.size() > 1;
                if (repeated) {
                    repeatedKeys++;
                }
                List<JsonObject> restA = without(e.getValue(), rowsB);
                List<JsonObject> restB = without(rowsB, e.getValue());
                int pairs = Math.min(restA.size(), restB.size());
                for (int i = 0; i < pairs && different.size() < COMPARE_SAMPLES; i++) {
                    JsonObject diff = new JsonObject();
                    diff.add("a", restA.get(i));
                    diff.add("b", restB.get(i));
                    different.add(diff);
                }
                countDifferent += pairs;
                if (!repeated) {
                    countDifferentUnique += pairs;
                }
                countOnlyA += addSamples(onlyA, restA.subList(pairs, restA.size()));
                countOnlyB += addSamples(onlyB, restB.subList(pairs, restB.size()));
            }
            for (Map.Entry<String, List<JsonObject>> e : mapB.entrySet()) {
                if (!mapA.containsKey(e.getKey())) {
                    if (e.getValue().size() > 1) {
                        repeatedKeys++;
                    }
                    countOnlyB += addSamples(onlyB, e.getValue());
                }
            }
        }
        boolean moreA = a.get("hasMore").getAsBoolean();
        boolean moreB = b.get("hasMore").getAsBoolean();
        JsonArray notCompared = new JsonArray();
        if (moreA && moreB) {
            notCompared.add("Rows of both queries after the first " + maxRows + ": a row only in A or only in B may have its partner there");
        } else if (moreA || moreB) {
            notCompared.add("Rows of " + (moreA ? "A after the first " + maxRows + "; B" : "B after the first " + maxRows + "; A") + " has no more rows");
        }
        int cutValues = cutValues(a) + cutValues(b);
        if (cutValues > 0) {
            notCompared.add(cutValues + " value(s) longer than " + COMPARE_CELL_CHARS + " characters, compared only up to there");
        }
        // Behind the limit of both there may be the partner of a row, or another row of a repeated key; not of a key that is unique
        boolean differenceSeen = moreA != moreB
            || (moreA ? countDifferentUnique : countOnlyA + countOnlyB + countDifferent) > 0;
        if (differenceSeen || notCompared.isEmpty()) {
            json.addProperty("equal", !differenceSeen);
        }
        if (!notCompared.isEmpty()) {
            json.add("notCompared", notCompared);
        }
        json.addProperty("onlyInACount", countOnlyA);
        json.addProperty("onlyInBCount", countOnlyB);
        json.addProperty("differentCount", countDifferent);
        if (repeatedKeys > 0) {
            json.addProperty("repeatedKeys", repeatedKeys);
        }
        json.add("onlyInA", onlyA);
        json.add("onlyInB", onlyB);
        if (!keyColumns.isEmpty()) {
            json.add("different", different);
        }
        return json;
    }

    // Column names compared case-insensitively, values as JSON text
    @NotNull
    private static String normalize(@NotNull JsonElement row) {
        if (!row.isJsonObject()) {
            return row.toString();
        }
        Map<String, String> sorted = new TreeMap<>();
        for (Map.Entry<String, JsonElement> e : new TreeMap<>(row.getAsJsonObject().asMap()).entrySet()) {
            String name = e.getKey().toLowerCase(Locale.ROOT);
            // Two columns whose names differ only in case stay two values
            sorted.put(sorted.containsKey(name) ? name + '\u0001' + e.getKey() : name, normalizeValue(e.getValue()));
        }
        return sorted.toString();
    }

    // A number without the zeros at its end; a text stays quoted, so it never equals a number
    @NotNull
    private static String normalizeValue(@NotNull JsonElement value) {
        return value.isJsonPrimitive() && value.getAsJsonPrimitive().isNumber()
            ? new BigDecimal(value.getAsString()).stripTrailingZeros().toPlainString() : value.toString();
    }

    /**
     * The rows that remain when each row of {@code others} takes away one row equal to it.
     */
    @NotNull
    private static List<JsonObject> without(@NotNull List<JsonObject> rows, @NotNull List<JsonObject> others) {
        Map<String, Integer> counts = new HashMap<>();
        for (JsonObject other : others) {
            counts.merge(normalize(other), 1, Integer::sum);
        }
        List<JsonObject> rest = new ArrayList<>();
        for (JsonObject row : rows) {
            Integer left = counts.computeIfPresent(normalize(row), (text, count) -> count - 1);
            if (left == null || left < 0) {
                rest.add(row);
            }
        }
        return rest;
    }

    // Returns the number of rows, of which only the first become samples
    private static int addSamples(@NotNull JsonArray samples, @NotNull List<JsonObject> rows) {
        for (int i = 0; i < rows.size() && samples.size() < COMPARE_SAMPLES; i++) {
            samples.add(rows.get(i));
        }
        return rows.size();
    }

    private static int cutValues(@NotNull JsonObject page) {
        return page.has("truncated") ? page.getAsJsonObject("truncated").get("cells").getAsInt() : 0;
    }

    @NotNull
    private static Map<String, List<JsonObject>> byKey(@NotNull JsonArray rows, @NotNull List<String> keyColumns)
        throws AIToolArgumentException {
        Map<String, List<JsonObject>> result = new LinkedHashMap<>();
        for (JsonElement r : rows) {
            JsonObject row = r.getAsJsonObject();
            StringBuilder key = new StringBuilder();
            for (String column : keyColumns) {
                JsonElement value = row.get(column);
                for (Map.Entry<String, JsonElement> e : row.entrySet()) {
                    if (value == null && e.getKey().equalsIgnoreCase(column)) {
                        value = e.getValue();
                    }
                }
                if (value == null) {
                    throw new AIToolArgumentException("Key column '" + column + "' is not in the result");
                }
                key.append(normalizeValue(value)).append('\u0001');
            }
            result.computeIfAbsent(key.toString(), k -> new ArrayList<>()).add(row);
        }
        return result;
    }

    @NotNull
    private static String where(@NotNull Map<String, Object> args) {
        String where = AgentArgs.getString(args, "where");
        return where == null ? "" : " WHERE " + where;
    }

    @NotNull
    private static String orderBy(@NotNull Map<String, Object> args) {
        String orderBy = AgentArgs.getString(args, "orderBy");
        return orderBy == null ? "" : " ORDER BY " + orderBy;
    }

    // ------------------------------------------------------------------ write

    @NotNull
    private static JsonElement insert(
        @NotNull AIToolCallContext context,
        @NotNull DBPDataSourceContainer container,
        @NotNull DBPDataSource dataSource,
        @NotNull DbFamily family,
        @Nullable String database,
        @NotNull Map<String, Object> args
    ) throws DBException {
        String table = AgentArgs.require(args, "table");
        JsonArray rows = rowsArgument(args);
        WrittenNumbers numbers = new WrittenNumbers(family);
        AgentNames.QName[] target = new AgentNames.QName[1];
        int inserted = AgentSql.run(context.getMonitor(), container, database, AgentSql.Mode.ATOMIC, (connection, runner) -> {
            AgentNames.QName name = AgentNames.resolve(connection, family, table);
            target[0] = name;
            String quoted = name.quoted(dataSource);
            AgentValues.TableColumns columns = AgentValues.columns(connection, dataSource, name);
            int rowNumber = 0;
            for (JsonElement r : rows) {
                rowNumber++;
                checkValues(dataSource, r.getAsJsonObject(), columns, rowNumber);
                for (Map.Entry<String, JsonElement> e : r.getAsJsonObject().entrySet()) {
                    String column = columns.column(e.getKey());
                    numbers.add(column, columns.type(column), e.getValue());
                }
            }
            int count = 0;
            rowNumber = 0;
            try (MySQLWriteCheck check = MySQLWriteCheck.begin(connection, runner, dataSource, name, columns, 0)) {
                for (JsonElement r : rows) {
                    count += insertRow(connection, runner, dataSource, quoted, columns, r.getAsJsonObject(), check, ++rowNumber);
                }
            }
            return count;
        });
        JsonObject json = new JsonObject();
        json.addProperty("inserted", inserted);
        numbers.addNote(context.getMonitor(), container, database, target[0], json);
        QueryTools.addTransactionState(context.getMonitor(), container, database, json);
        return json;
    }

    private static void checkValues(
        @NotNull DBPDataSource dataSource,
        @NotNull JsonObject row,
        @NotNull AgentValues.TableColumns columns,
        int rowNumber
    ) throws AIToolArgumentException {
        columns.columns(row.keySet());
        for (Map.Entry<String, JsonElement> e : row.entrySet()) {
            String column = columns.column(e.getKey());
            AgentValues.checkText(e.getValue(), column, columns.type(column), rowNumber, false);
            AgentValues.checkWholeNumber(e.getValue(), columns.type(column));
            AgentValues.checkSQLiteNumber(dataSource, e.getValue(), column, columns.type(column), rowNumber);
        }
    }

    private static int insertRow(
        @NotNull Connection connection,
        @NotNull AgentSql.Runner runner,
        @NotNull DBPDataSource dataSource,
        @NotNull String quotedTable,
        @NotNull AgentValues.TableColumns columns,
        @NotNull JsonObject row,
        @Nullable MySQLWriteCheck check,
        int rowNumber
    ) throws SQLException, AIToolArgumentException {
        List<String> names = new ArrayList<>();
        List<Object> values = new ArrayList<>();
        for (Map.Entry<String, JsonElement> e : row.entrySet()) {
            names.add(columns.column(e.getKey()));
            values.add(e.getValue());
        }
        StringBuilder sql = new StringBuilder("INSERT INTO ").append(quotedTable).append(" (");
        for (int i = 0; i < names.size(); i++) {
            sql.append(i > 0 ? ", " : "").append(dataSource.getSQLDialect().getQuotedObjectName(names.get(i)));
        }
        sql.append(") VALUES (").append("?, ".repeat(Math.max(0, names.size() - 1))).append(names.isEmpty() ? "" : "?").append(')');
        try (PreparedStatement statement = connection.prepareStatement(sql.toString())) {
            for (int i = 0; i < names.size(); i++) {
                AgentValues.bind(statement, i + 1, values.get(i), columns.type(names.get(i)));
            }
            runner.track(statement, true);
            try {
                int count = executeRowChange(dataSource, statement).count();
                if (check != null) {
                    check.check(rowNumber, rowNumber);
                }
                return count;
            } finally {
                runner.track(statement, false);
            }
        }
    }

    /**
     * What an INSERT, UPDATE or DELETE answered.
     *
     * @param count     the statement's own row count, without the counts of triggers
     * @param resultSet whether a trigger returned a result set
     */
    record RowChange(int count, boolean resultSet) {
    }

    /**
     * Executes an INSERT, UPDATE or DELETE that the caller tracks, and reads all its answers on SQL Server: the counts, results
     * and errors of triggers come before the statement's own count. {@code executeUpdate} fails at a trigger's result set, or
     * stops at a trigger's count and never reads the error that follows.
     */
    @NotNull
    static RowChange executeRowChange(@NotNull DBPDataSource dataSource, @NotNull PreparedStatement statement) throws SQLException {
        if (!SQLServerUtils.isDriverSqlServer(dataSource.getContainer().getDriver())) {
            return new RowChange(statement.executeUpdate(), false);
        }
        int count = 0;
        boolean anyResultSet = false;
        boolean resultSet = statement.execute();
        while (true) {
            if (resultSet) {
                anyResultSet = true;
            } else {
                int next = statement.getUpdateCount();
                if (next == -1) {
                    return new RowChange(count, anyResultSet);
                }
                count = next;
            }
            resultSet = statement.getMoreResults();
        }
    }

    @NotNull
    private static JsonElement updateOrDelete(
        @NotNull AIToolCallContext context,
        @NotNull DBPDataSourceContainer container,
        @NotNull DBPDataSource dataSource,
        @NotNull DbFamily family,
        @Nullable String database,
        @NotNull Map<String, Object> args,
        boolean delete
    ) throws DBException {
        String table = AgentArgs.require(args, "table");
        JsonArray keys = keysArgument(args);
        JsonElement valuesArg = delete ? null : valuesArgument(args);
        int changed = AgentSql.run(context.getMonitor(), container, database, AgentSql.Mode.ATOMIC, (connection, runner) -> {
            AgentNames.QName name = AgentNames.resolve(connection, family, table);
            String quoted = name.quoted(dataSource);
            AgentValues.TableColumns columns = AgentValues.columns(connection, dataSource, name);
            List<Set<String>> uniqueKeys = AgentValues.uniqueKeys(connection, dataSource, name);
            int count = 0;
            int keyNumber = 0;
            StoredRowKey storedRowKey = new StoredRowKey();
            if (!delete) {
                checkValues(dataSource, valuesArg.getAsJsonObject(), columns, 1);
            }
            for (JsonElement k : keys) {
                // All keys before the first row is changed
                AgentValues.keyColumns(k.getAsJsonObject(), columns);
            }
            try (MySQLWriteCheck check = delete ? null : MySQLWriteCheck.begin(connection, runner, dataSource, name, columns, 0)) {
                for (JsonElement k : keys) {
                    keyNumber++;
                    Map<String, JsonElement> key = AgentValues.keyColumns(k.getAsJsonObject(), columns);
                    Set<String> keyNames = new java.util.HashSet<>();
                    key.keySet().forEach(c -> keyNames.add(c.toLowerCase(Locale.ROOT)));
                    if (uniqueKeys.stream().noneMatch(keyNames::containsAll)) {
                        throw new AIToolArgumentException("The key " + key.keySet() + " does not cover a primary key or unique index of " +
                            name.display() + " (unique keys: " + uniqueKeys + "); refusing to change possibly many rows");
                    }
                    Map<String, Object> storedKey = findStoredKey(connection, runner, dataSource, storedRowKey, name, key, columns);
                    if (storedKey == null) {
                        // No row shows the key. The statement must not run: the number of the key may be the stored one of another row
                        continue;
                    }
                    StringBuilder sql = new StringBuilder(delete ? "DELETE FROM " : "UPDATE ").append(quoted);
                    List<Object> values = new ArrayList<>();
                    List<AgentValues.ColumnType> types = new ArrayList<>();
                    if (!delete) {
                        sql.append(" SET ");
                        boolean first = true;
                        for (Map.Entry<String, JsonElement> e : valuesArg.getAsJsonObject().entrySet()) {
                            String column = columns.column(e.getKey());
                            sql.append(first ? "" : ", ").append(dataSource.getSQLDialect().getQuotedObjectName(column)).append(" = ?");
                            values.add(e.getValue());
                            types.add(columns.type(column));
                            first = false;
                        }
                    }
                    StringBuilder where = new StringBuilder(" WHERE ");
                    int firstKeyValue = values.size();
                    boolean first = true;
                    // The columns whose value is looked for as bytes and as the text that shows them
                    Map<String, String> bytesOrText = new LinkedHashMap<>();
                    for (Map.Entry<String, Object> e : storedKey.entrySet()) {
                        where.append(first ? "" : " AND ").append(dataSource.getSQLDialect().getQuotedObjectName(e.getKey()));
                        byte[] shownBytes = AgentValues.getShownBytes(e.getValue(), columns.type(e.getKey()));
                        if (e.getValue() instanceof JsonElement json && json.isJsonNull()) {
                            where.append(" IS NULL");
                        } else if (shownBytes != null) {
                            String text = ((JsonElement) e.getValue()).getAsString();
                            where.append(" IN (?, ?)");
                            values.add(shownBytes);
                            values.add(text);
                            types.add(columns.type(e.getKey()).withShown(true));
                            types.add(columns.type(e.getKey()).withShown(true));
                            bytesOrText.put(e.getKey(), text);
                        } else {
                            where.append(" = ?");
                            values.add(e.getValue());
                            types.add(columns.type(e.getKey()).withShown(true));
                        }
                        first = false;
                    }
                    List<Object> keyValues = values.subList(firstKeyValue, values.size());
                    List<AgentValues.ColumnType> keyTypes = types.subList(firstKeyValue, types.size());
                    long rows = countRows(connection, runner, quoted + where, keyValues, keyTypes);
                    if (rows == 0 && keyTypes.stream().anyMatch(AgentValues.ColumnType::shown)) {
                        AgentValues.toGivenKey(keyValues, keyTypes);
                        rows = countRows(connection, runner, quoted + where, keyValues, keyTypes);
                    }
                    if (rows > 1) {
                        for (Map.Entry<String, String> e : bytesOrText.entrySet()) {
                            String isBytes = " AND typeof(" + dataSource.getSQLDialect().getQuotedObjectName(e.getKey()) + ") = 'blob'";
                            long rowsOfBytes = countRows(connection, runner, quoted + where + isBytes, keyValues, keyTypes);
                            if (rowsOfBytes > 0 && rowsOfBytes < rows) {
                                throw new AgentSql.PartialResultException("The key " + key.keySet() +
                                    (keys.size() > 1 ? " (" + keyNumber + " of " + keys.size() + ")" : "") + " matches " + rows + " rows of " +
                                    name.display() + ": " + e.getKey() + " holds the bytes " + e.getValue() + " in one and the text '" +
                                    e.getValue() + "' in another, and both are shown alike; refusing to choose. Use another unique key, or" +
                                    " runSql with typeof(" + e.getKey() + ") = 'blob' or 'text' in the condition.", null, new JsonObject());
                            }
                        }
                        Set<String> primaryKey = AgentValues.primaryKey(connection, dataSource, name);
                        String advice = "Add columns to the key that tell the rows apart; if none does, ask the user.";
                        if (!primaryKey.isEmpty() && !keyNames.containsAll(primaryKey)) {
                            advice = "Use the primary key " + primaryKey + ".";
                        } else if (dataSource instanceof PostgreDataSource postgres && postgres.getServerType().supportsInheritance()
                            && countRows(connection, runner, "ONLY " + quoted + where, keyValues, keyTypes) == 1) {
                            advice = "The others are in tables that inherit from it: runSql with " +
                                (delete ? "DELETE FROM ONLY" : "UPDATE ONLY") + " leaves them out.";
                        }
                        // With the state of the transaction: an earlier key of the call may have changed its row
                        throw new AgentSql.PartialResultException("The key " + key.keySet() +
                            (keys.size() > 1 ? " (" + keyNumber + " of " + keys.size() + ")" : "") + " matches " + rows + " rows of " +
                            name.display() + ", not one; refusing to change several rows. " + advice, null, new JsonObject());
                    }
                    if (rows == 1) {
                        checkKeyTimes(connection, runner, dataSource, quoted + where, storedKey, columns, keyValues, keyTypes);
                    }
                    try (PreparedStatement statement = connection.prepareStatement(sql.append(where).toString())) {
                        for (int i = 0; i < values.size(); i++) {
                            AgentValues.bind(statement, i + 1, values.get(i), types.get(i));
                        }
                        runner.track(statement, true);
                        try {
                            count += executeRowChange(dataSource, statement).count();
                            if (check != null) {
                                check.check(keyNumber, keyNumber);
                            }
                        } finally {
                            runner.track(statement, false);
                        }
                    }
                }
            }
            return count;
        });
        JsonObject json = new JsonObject();
        json.addProperty(delete ? "deleted" : "updated", changed);
        QueryTools.addTransactionState(context.getMonitor(), container, database, json);
        return json;
    }

    /**
     * Replaces the values of the FLOAT columns of a MySQL or MariaDB key with the stored ones. The model knows them from a result,
     * where the server rounds them to six digits, and so the value may find no row or another one ({@link StoredRowKey}).
     * FLOAT(M,D) comes with all it stores and keeps its value.
     *
     * @return the key's values by column, or null when no row shows the key
     */
    @Nullable
    private static Map<String, Object> findStoredKey(
        @NotNull Connection connection,
        @NotNull AgentSql.Runner runner,
        @NotNull DBPDataSource dataSource,
        @NotNull StoredRowKey storedRowKey,
        @NotNull AgentNames.QName name,
        @NotNull Map<String, JsonElement> key,
        @NotNull AgentValues.TableColumns columns
    ) throws DBException, SQLException {
        Map<String, Object> result = new LinkedHashMap<>(key);
        if (key.keySet().stream().noneMatch(column -> isMySQLFloat(columns.type(column)))) {
            return result;
        }
        DBSEntity table = findTable(connection, runner, dataSource, name, key.keySet(), columns);
        List<DBDAttributeValue> values = new ArrayList<>();
        for (Map.Entry<String, JsonElement> e : key.entrySet()) {
            DBSEntityAttribute attribute = table.getAttribute(runner.getMonitor(), e.getKey());
            if (isMySQLFloat(columns.type(e.getKey())) && !e.getValue().isJsonNull()) {
                try {
                    values.add(new DBDAttributeValue(attribute, Double.parseDouble(e.getValue().getAsString().trim())));
                } catch (NumberFormatException | IllegalStateException | UnsupportedOperationException ex) {
                    throw new AIToolArgumentException("The key's value of the FLOAT column " + e.getKey() + " must be a number");
                }
            } else if (e.getValue().isJsonNull()) {
                values.add(new DBDAttributeValue(attribute, null));
            } else if (isPlainValue(columns.type(e.getKey())) && e.getValue().isJsonPrimitive()) {
                values.add(new DBDAttributeValue(attribute, e.getValue().getAsString()));
            }
            // Another column is left out: a wrong literal would find no row, and without the column at worst the key is refused
        }
        StoredRowKey.Result stored = storedRowKey.find(runner.getSession(), table, values);
        if (stored.match() == StoredRowKey.Match.SEVERAL) {
            // With the state of the transaction: an earlier key of the call may have changed its row
            throw new AgentSql.PartialResultException("Several rows of " + name.display() + " show the key's value in the FLOAT column " +
                String.join(", ", stored.columns()) + ": the server rounds FLOAT to six digits in results, so the key does not tell " +
                "which row is meant. Nothing was changed for this key. Use another unique key of the table. If there is none, read the exact " +
                "values with SELECT " + stored.columns().getFirst() + " + 0e0 and use runSql with the exact value in WHERE.",
                null, new JsonObject());
        }
        if (stored.match() == StoredRowKey.Match.NONE) {
            return null;
        }
        for (DBDAttributeValue value : stored.key()) {
            String column = value.getAttribute().getName();
            if (stored.columns().contains(column)) {
                result.put(column, value.getValue());
            }
        }
        return result;
    }

    /**
     * The table in the connection's model, read again when the model does not have the key's columns, or a FLOAT one
     * as another type.
     */
    @NotNull
    private static DBSEntity findTable(
        @NotNull Connection connection,
        @NotNull AgentSql.Runner runner,
        @NotNull DBPDataSource dataSource,
        @NotNull AgentNames.QName name,
        @NotNull Set<String> keyColumns,
        @NotNull AgentValues.TableColumns columns
    ) throws DBException, SQLException {
        DBSObjectContainer root = DBUtils.getAdapter(DBSObjectContainer.class, dataSource);
        DBCExecutionContext context = runner.getSession().getExecutionContext();
        String catalog = name.catalog();
        DBSEntity table = root == null ? null : AgentModelLookup.find(runner.getMonitor(), dataSource, catalog, null, () -> {
            if (!(DBUtils.getObjectByPath(runner.getMonitor(), context, root, catalog, null, name.name()) instanceof DBSEntity entity)) {
                return null;
            }
            for (String column : keyColumns) {
                DBSEntityAttribute attribute = entity.getAttribute(runner.getMonitor(), column);
                if (attribute == null || !attribute.getName().equals(column)
                    || isMySQLFloat(columns.type(column)) && !StoredRowKey.isApproximate(attribute)) {
                    return null;
                }
            }
            return entity;
        });
        if (table == null) {
            throw new DBException("Can't read the columns of " + name.display() + " to find the stored values of its FLOAT key");
        }
        return table;
    }

    /**
     * Refuses a key with a time of which the driver can't tell whether the row has it ({@link DBDUncertainTime}): the model may
     * have read 03:30 from the row of 02:30. Only the driver knows, so the key of the row is read again. It never knows a
     * datetimeoffset of October 1582.
     */
    private static void checkKeyTimes(
        @NotNull Connection connection,
        @NotNull AgentSql.Runner runner,
        @NotNull DBPDataSource dataSource,
        @NotNull String from,
        @NotNull Map<String, Object> key,
        @NotNull AgentValues.TableColumns columns,
        @NotNull List<Object> keyValues,
        @NotNull List<AgentValues.ColumnType> keyTypes
    ) throws SQLException {
        for (Map.Entry<String, Object> e : key.entrySet()) {
            AgentValues.ColumnType type = columns.type(e.getKey());
            if (!AgentValues.mayBeMoved(e.getValue(), type)) {
                continue;
            }
            String sql = "SELECT " + dataSource.getSQLDialect().getQuotedObjectName(e.getKey()) + " FROM " + from;
            try (PreparedStatement statement = connection.prepareStatement(sql)) {
                for (int i = 0; i < keyValues.size(); i++) {
                    AgentValues.bind(statement, i + 1, keyValues.get(i), keyTypes.get(i));
                }
                runner.track(statement, true);
                try (ResultSet rs = statement.executeQuery()) {
                    if (rs.next() && (type.jdbcType() == AgentJson.SQL_SERVER_DATETIMEOFFSET
                        || AgentJson.readObject(rs, 1, rs.getMetaData().getColumnType(1)) instanceof DBDUncertainTime)) {
                        // With the state of the transaction: an earlier key of the call may have changed its row
                        throw new AgentSql.PartialResultException("The key's value of the column " + e.getKey() +
                            " may be of another row: this driver gives it also for " + (type.jdbcType() == AgentJson.SQL_SERVER_DATETIMEOFFSET
                                ? "the date ten days earlier. " : "a time that the app's time zone skips. ") +
                            "Nothing was changed for this key. Use another unique key of the table. If there is none, " +
                            "compare the column as text in SQL and use runSql.",
                            null, new JsonObject());
                    }
                } finally {
                    runner.track(statement, false);
                }
            }
        }
    }

    private static boolean isMySQLFloat(@NotNull AgentValues.ColumnType type) {
        return type.mysqlType() != null && type.mysqlType().toLowerCase(Locale.ROOT).startsWith("float");
    }

    // Written in a statement as the model gives it
    private static boolean isPlainValue(@NotNull AgentValues.ColumnType type) {
        return switch (type.jdbcType()) {
            case Types.TINYINT, Types.SMALLINT, Types.INTEGER, Types.BIGINT, Types.DECIMAL, Types.CHAR, Types.VARCHAR -> true;
            default -> false;
        };
    }

    private static long countRows(
        @NotNull Connection connection,
        @NotNull AgentSql.Runner runner,
        @NotNull String from,
        @NotNull List<Object> values,
        @NotNull List<AgentValues.ColumnType> types
    ) throws SQLException {
        try (PreparedStatement statement = connection.prepareStatement("SELECT COUNT(*) FROM " + from)) {
            for (int i = 0; i < values.size(); i++) {
                AgentValues.bind(statement, i + 1, values.get(i), types.get(i));
            }
            return runner.count(statement);
        }
    }

    @NotNull
    private static JsonArray rowsArgument(@NotNull Map<String, Object> args) throws AIToolArgumentException {
        JsonElement rows = AgentArgs.getJson(args, "rows");
        if (rows == null) {
            throw new AIToolArgumentException("Argument 'rows' is required: a JSON array of objects");
        }
        if (rows.isJsonObject()) {
            JsonArray one = new JsonArray();
            one.add(rows);
            return one;
        }
        if (!rows.isJsonArray() || rows.getAsJsonArray().isEmpty()) {
            throw new AIToolArgumentException("Argument 'rows' must be a non-empty JSON array of objects");
        }
        if (rows.getAsJsonArray().size() > 10_000) {
            throw new AIToolArgumentException("At most 10000 rows per call; use importCsv for more");
        }
        for (JsonElement row : rows.getAsJsonArray()) {
            if (!row.isJsonObject()) {
                throw new AIToolArgumentException("Each row must be a JSON object of column: value");
            }
        }
        return rows.getAsJsonArray();
    }

    @NotNull
    private static JsonElement valuesArgument(@NotNull Map<String, Object> args) throws AIToolArgumentException {
        JsonElement values = AgentArgs.getJson(args, "values");
        if (values == null || !values.isJsonObject() || values.getAsJsonObject().isEmpty()) {
            throw new AIToolArgumentException("Argument 'values' must be a JSON object of column: new value");
        }
        return values;
    }

    @NotNull
    private static JsonArray keysArgument(@NotNull Map<String, Object> args) throws AIToolArgumentException {
        JsonElement key = AgentArgs.getJson(args, "key");
        if (key == null) {
            throw new AIToolArgumentException("Argument 'key' is required: a JSON object (or array of objects) of key column: value");
        }
        JsonArray keys = new JsonArray();
        if (key.isJsonObject()) {
            keys.add(key);
        } else if (key.isJsonArray()) {
            for (JsonElement k : key.getAsJsonArray()) {
                if (!k.isJsonObject()) {
                    throw new AIToolArgumentException("Each key must be a JSON object");
                }
                keys.add(k);
            }
        } else {
            throw new AIToolArgumentException("Argument 'key' must be a JSON object or an array of objects");
        }
        return keys;
    }

    @Nullable
    @Override
    public String getPreview(@NotNull AIToolCallContext context, @NotNull Map<String, Object> arguments) throws DBException {
        String toolId = context.getTool().getId();
        // Arguments that the call would refuse are refused before the question
        return switch (toolId) {
            case "insertRows" -> {
                String rows = line(rowsArgument(arguments));
                yield "INSERT INTO " + tableLine(context, arguments) + " rows: " + rows;
            }
            case "updateRows" -> {
                String change = " SET " + line(valuesArgument(arguments)) + " WHERE key = " + keyLine(arguments);
                yield "UPDATE " + tableLine(context, arguments) + change;
            }
            case "deleteRows" -> {
                String condition = " WHERE key = " + keyLine(arguments);
                yield "DELETE FROM " + tableLine(context, arguments) + condition;
            }
            default -> null;
        };
    }

    @NotNull
    private static String tableLine(@NotNull AIToolCallContext context, @NotNull Map<String, Object> arguments) throws DBException {
        return AgentNames.describeTarget(context, AgentArgs.getString(arguments, "database"), AgentArgs.requireLine(arguments, "table"));
    }

    @NotNull
    private static String keyLine(@NotNull Map<String, Object> arguments) throws AIToolArgumentException {
        JsonArray keys = keysArgument(arguments);
        return line(keys.size() == 1 ? keys.get(0) : keys);
    }

    // What the call reads, not the text the model wrote: that may have line breaks between the values
    @NotNull
    private static String line(@NotNull JsonElement json) {
        return AgentArgs.toLine(json.toString());
    }
}
