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
import com.google.gson.JsonParser;
import org.jkiss.code.NotNull;
import org.jkiss.code.Nullable;
import org.jkiss.dbeaver.DBException;
import com.seizia.chromite.model.DBPDataSource;
import com.seizia.chromite.model.DBPDataSourceContainer;
import com.seizia.chromite.model.ai.AIFunctionDescriptor;
import com.seizia.chromite.model.ai.AITextUtils;
import com.seizia.chromite.model.ai.agent.AIPendingTransaction;
import com.seizia.chromite.model.ai.agent.AISecretMask;
import com.seizia.chromite.model.ai.agent.AIToolAccess;
import com.seizia.chromite.model.ai.agent.AIToolAccessClassifier;
import com.seizia.chromite.model.ai.agent.AIToolArgumentException;
import com.seizia.chromite.model.ai.agent.AIToolCallContext;
import com.seizia.chromite.model.ai.agent.AIToolConfirmationAnswer;
import com.seizia.chromite.model.ai.agent.AIToolExecutor;
import com.seizia.chromite.model.ai.agent.AIToolPreviewProvider;
import com.seizia.chromite.model.ai.agent.AIToolRowChange;
import com.seizia.chromite.model.ai.agent.AIToolTransactionGuard;
import com.seizia.chromite.model.ai.agent.AIToolTransactionRisk;
import com.seizia.chromite.model.exec.DBCExecutionContext;
import com.seizia.chromite.model.exec.DBExecUtils;
import com.seizia.chromite.model.impl.sql.BasicSQLDialect;
import com.seizia.chromite.model.qm.QMUtils;
import com.seizia.chromite.model.runtime.DBRProgressMonitor;
import com.seizia.chromite.model.sql.SQLControlCommand;
import com.seizia.chromite.model.sql.SQLQuery;
import com.seizia.chromite.model.sql.SQLQueryType;
import com.seizia.chromite.model.sql.SQLScriptElement;
import com.seizia.chromite.model.sql.SQLUtils;
import com.seizia.chromite.model.sql.exec.SQLScriptBatches;
import com.seizia.chromite.model.sql.parser.SQLScriptParser;
import com.seizia.chromite.utils.GeneralUtils;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.regex.Pattern;

/**
 * Query tools: read-only SQL (with paging), any SQL and scripts (WRITE), cancel, validate, the query windows' history.
 *
 * 설계:
 * <ul>
 *     <li>{@code runReadOnlySql}은 READ다(26.1.0에서 {@code runSelect}를 합침: {@code offset}을 주면 한 페이지). {@link AgentSqlClassifier}가 읽기라고 증명하지 못한 문장은 거부하고 {@code runSql}을 쓰라고
 *     알린다. 실행은 읽기 전용 보호 안에서 한다({@link AgentSql.Mode#READ_ONLY}). "단일 연결" 연결에서는 그 보호가 없어 실행하지 않고
 *     거절한다({@link AgentSql#sharedSessionReadRefusal}). {@code validateSql}은 그 연결에서 서버 검사를 하지 않고 파서의 답만 준다.</li>
 *     <li>{@code runSql}·{@code runScript}는 WRITE다. 문장에 따라 DANGEROUS로 올린다({@link AIToolAccessClassifier}). 확인 요청에 문장 전체를 보인다
 *     ({@link AIToolPreviewProvider}). 연결의 커밋 방식 그대로 실행하고({@link AgentSql.Mode#NATIVE}), 수동 커밋 연결이면 트랜잭션이 열려 있다고 알린다.
 *     MySQL/MariaDB·Oracle은 DDL과 몇 가지 문장({@link AgentSqlClassifier#implicitCommit})에서 열린 트랜잭션을 암묵적으로 커밋하므로, 에이전트 트랜잭션이
 *     열려 있으면 실행기가 Commit / Roll back / Cancel을 묻는다.</li>
 *     <li>{@code runScript}는 쿼리 창이 실행하는 단위({@link SQLScriptBatches#extractQueries})로 보낸다: SQL Server처럼 배치 구분자({@code GO})가 있는
 *     방언은 배치 하나를 한 번에, 아니면 문장 하나씩. 쿼리 창의 명령({@code DELIMITER}, {@code @set} 등)은 서버로 보내지 않고 건너뛴 것으로 알린다.</li>
 *     <li>{@code getEditorHistory}는 Swing 쿼리 창 기록 파일({@code .metadata/chromite-query-history.jsonl}, Swing {@code QueryHistory})을 읽기만 한다.
 *     최근 항목을 {@code limit}개까지, 결과가 쓰인 그대로 도구 결과 한도({@link AIToolExecutor#MAX_TOOL_RESULT_CHARS}) 안에 드는 만큼 통째로 돌려준다.
 *     실행기가 목록을 자르면 {@code count}와 항목 수가 다르고 마지막 문장이 잘린 채로 남기 때문이다.</li>
 * </ul>
 *
 * 변경 이력:
 * - 2026-11-07 최초 작성
 * - 2026-11-07 확인 대화상자의 열린 트랜잭션 설명을 AgentSql.pendingAgentTransaction으로 만듦(화면 언어를 따름)
 * - 2026-11-08 {@code transactionNote}: 열린 트랜잭션은 수동 커밋만이 아님(자동 커밋 문맥의 BEGIN TRAN) (docs/chromite/ai-agent.md "트랜잭션 안전")
 * - 2026-11-12 {@code runScript}: 실패한 문장이 있으면 호출을 오류로 끝내되 문장마다 한 일을 모두 돌려줌(전에는 실패가 있어도 성공으로 감사되고
 *   채팅 카드도 완료였다). 실패한 GO 배치 안의 결과·뒤 문장도 담음 (docs/chromite/ai-agent.md "배치의 부분 실패")
 * - 2026-11-12 {@code transactionOpen}: "단일 연결" 연결의 공유 세션에 남은 트랜잭션도 열림으로 알림(전에는 수동 커밋에서 INSERT가 커밋 안 된 채
 *   {@code transactionOpen: false}) (docs/chromite/ai-agent.md "배치의 부분 실패" 공유 세션)
 * - 2026-11-12 {@code validateSql}: "단일 연결" 연결에서는 문장이 여럿인 글을 서버에서 검사하지 않음(앱 변경 #91). EXPLAIN 뒤의 문장이
 *   공유 세션에서 실제로 실행됐다(PostgreSQL {@code SELECT 1; INSERT …}) (docs/chromite/ai-agent.md "공유 세션에서 롤백에 기대는 호출")
 * - 2026-11-12 {@code runSql}: 끝의 {@code ;}를 쿼리 창의 파서 판단대로 남김({@link AgentSqlClassifier#trimTrailingDelimiter}, 앱 변경 #87)
 *   (docs/chromite/ai-agent.md "문장 끝의 구분자")
 * - 2026-11-12 {@code runScript}: GO 배치를 한 번에 보내고 쿼리 창의 명령은 보내지 않음(앱 변경 #88). 배치를 문장으로 쪼개 보내서 배치 안의
 *   변수가 다음 문장에서 사라졌고, MariaDB {@code DELIMITER}가 서버 구문 오류였다 (docs/chromite/ai-agent.md "runScript의 실행 단위")
 * - 2026-11-12 {@code validateSql}: 한 문장에 속할 수 없는 단어(COMMIT, SET NOEXEC OFF, 덧붙인 두 번째 DML 등)가 있으면 서버 검사를 하지 않음(앱 변경 #93).
 *   SQL Server는 {@code SET NOEXEC OFF}를 배치를 해석할 때 적용해 뒤 문장이 실행된다 (docs/chromite/ai-agent.md "읽기 판정의 토큰 검사")
 * - 2026-11-15 도구 정리(docs/chromite/ai-agent.md "별칭"): getQueryHistory → getEditorHistory, runSelect를 runReadOnlySql로 합침, formatSql을 지움(모델이 직접 정리한다),
 *   MCP 힌트용 가장 높은 분류(runSql·runScript는 DANGEROUS까지)
 * - 2026-12-04 runReadOnlySql 주석에서 runSelect 호출이 여기로 온다는 말을 지움(26.2.0에서 별칭이 없어짐)
 * - 2026-12-14 {@code runSql}·{@code runScript}의 분류가 데이터 소스를 {@link AIToolCallContext#getDataSource}로 받음(앱 변경 339): 연결하지 않은
 *   연결에서 방언 없이 WRITE로 정한 글({@code SELECT E'\'' AS a; DELETE FROM t --'})을 실행기가 연결한 뒤 DANGEROUS로 다시 정한다
 *   (docs/chromite/ai-agent.md "권한 분류를 정하는 때")
 * - 2026-12-15 {@code validateSql}: MariaDB·MySQL이 읽기 전용 트랜잭션에서 계획하지 않는 문장({@link PlanTools#plannedRolledBack})은 서버에서
 *   검사하지 않고 {@code serverNote}로 이유와 explainQuery를 알림(앱 변경 348). 전에는 올바른 DML을 "Cannot execute statement in a READ ONLY
 *   transaction"과 함께 {@code serverValid: false}로 답했다 (docs/chromite/ai-agent.md "MariaDB·MySQL 데이터 변경의 예상 계획")
 * - 2026-12-21 {@code runScript} 항목의 문장 300자와 {@code getEditorHistory}의 문장을 칸 한도에서 자를 때 두 반쪽 문자를 가르지 않음
 *   ({@link AITextUtils#characterEnd}) (결함 653, docs/chromite/ai-agent.md "두 반쪽 문자를 가르지 않는 자르기")
 * - 2026-12-21 {@code getEditorHistory}가 쓰인 그대로 도구 결과 한도 안에 드는 최근 항목만 통째로 돌려주고, 들지 못한 옛 항목은 {@code note}로
 *   알림. 전에는 크기를 재지 않아 1 MB를 넘으면 실행기가 목록을 잘라 {@code count} 1000에 항목 280개, 마지막 문장이 잘린 채였다
 *   (결함 653, docs/chromite/ai-agent.md "쿼리 창 기록의 크기")
 * - 2026-12-21 {@code runReadOnlySql}이 {@code offset} 없이도 {@code rowFormat=arrays}를 따름. 전에는 쪽일 때만 따르고 표 전체는 늘 행 객체였다
 *   (결함 653, docs/chromite/ai-agent.md "runReadOnlySql의 행 모양")
 * - 2026-12-22 "단일 연결" 연결에서 {@code runReadOnlySql}을 거절하고 {@code validateSql}의 서버 검사를 하지 않음(작업 692, 사용자 결정).
 *   {@code SELECT f()}가 읽기로 실행되어 쓰는 함수가 사용자 세션에서 썼다. 공유 세션의 여러 문장을 막던 서버 검사 조건과 안내 글의 공유 세션
 *   부분을 지움 (docs/chromite/ai-agent.md "단일 연결 연결의 읽기 도구")
 * - 2026-12-24 {@code runScript} 항목의 오류 글에서도 연결 문자열의 비밀번호를 가림({@link AISecretMask})
 *   (작업 703, docs/chromite/ai-agent.md "저장된 비밀번호 가리기")
 * - 2026-12-27 드라이버가 글 없이 던진 오류도 결과에 말로 적음({@link AIToolExecutor#getMessage}). {@code validateSql}은 그런 오류를 오류 없음으로
 *   읽었다 (작업 773)
 * - 2026-12-27 UPDATE나 DELETE 하나를 실행하는 {@code runSql}·{@code runScript}의 확인 질문에 바뀔 행과 되돌리기 스크립트({@link #getRowChange})
 *   (작업 767, docs/chromite/undo-script.md "Chromite Agent")
 * - 2026-12-27 {@code runSql}의 {@code expectedRows}: 모델이 예상한 행 수가 센 수나 바뀐 수와 다르면 질문과 결과가 알림
 *   (작업 807, docs/chromite/ai-agent.md "데이터 변경")
 * - 2026-12-27 {@code getEditorHistory}가 이름이 비밀인 매개변수에 넣은 값을 보내지 않음 (결함 811, docs/chromite/ai-agent.md
 *   "문장에 적힌 비밀번호 가리기")
 * - 2026-12-27 암묵적 커밋을 문장의 첫 글자가 아니라 서버가 읽는 첫 낱말로 앎({@link #implicitCommitRisk}). 주석 뒤의 DDL과 DDL이 아닌 문장
 *   (MySQL/MariaDB의 START TRANSACTION, ANALYZE TABLE 등, Oracle의 COMMENT)이 에이전트의 앞 변경을 묻지 않고 커밋했다 (작업 817,
 *   docs/chromite/ai-agent.md "암묵적 커밋 앞의 질문")
 * - 2026-12-27 {@code runScript}가 열린 트랜잭션이 오류와 함께 끝나면 {@code stopOnError=false}여도 거기서 멈추고 실행하지 않은 문장을 말함
 *   ({@link ScriptTransaction}). 전에는 그 트랜잭션에 들어갈 뒤의 문장을 계속 실행해 하나씩 커밋하거나 새 트랜잭션에 넣었다 (작업 830,
 *   docs/chromite/ai-agent.md "배치의 부분 실패")
 * - 2026-12-27 취소된 {@code runScript}는 {@code stopOnError=false}여도 거기서 끝나고, 어느 문장에서 취소됐고 무엇을 실행하지 않았는지 말함.
 *   {@code cancelQuery}는 문장만 멈춰 스크립트가 다음 문장으로 갔고, 문장 사이의 취소는 성공으로 답했다 (작업 910,
 *   docs/chromite/ai-agent.md "취소된 스크립트")
 * - 2026-12-28 "단일 연결" 연결에서 {@code runSql}·{@code runScript}가 사용자의 열린 트랜잭션을 끝낼 호출을 묻기 전에 거절함({@link SharedSessionRules}) (작업 1010,
 *   docs/chromite/ai-agent.md "공유 세션의 트랜잭션을 끝내는 글")
 * - 2026-12-28 {@link #getSentTexts} (작업 1010, docs/chromite/ai-agent.md "공유 세션에서 실패한 문장")
 * - 2026-12-28 {@code runSql}이 여러 문장이 든 글을 SQLite와 H2에서 묻기 전에 거절함({@link AgentSql#refuseSeveralStatements}). SQLite는 첫 문장만
 *   실행하고 "SUCCESS"로 답했다 (작업 1109, docs/chromite/ai-agent.md
 *   "한 글에 든 여러 문장")
 * - 2026-12-28 {@code validateSql}이 PostgreSQL·MySQL·MariaDB에서 여러 문장이 든 글을 거절하고 {@code EXPLAIN} 대신 {@code PREPARE}로 확인함({@link #serverCheck}): PostgreSQL에서
 *   둘째 문장부터 실행했고, {@code END}가 있으면 읽기 전용 트랜잭션 밖에서 쓰고 커밋했다 (작업 1114, docs/chromite/ai-agent.md "validateSql이 실행하던 문장")
 * - 2026-12-28 runSql·runScript의 확인 요청이 조회를 묻는 까닭을 첫 줄에 적음({@link AgentSqlClassifier#askedBecause})
 *   (작업 1121, docs/chromite/ai-agent.md "읽기에서 부를 수 있는 함수")
 * - 2026-12-28 서버가 달리 읽을 수 있는 글에 숨은 문장도 봄 (작업 1129, docs/chromite/ai-agent.md "숨은 문장")
 * - 2026-12-28 {@code getEditorHistory}: 깨진 바이트는 그 줄에서만 잃음. 전에는 글자 하나가 깨지면 호출이 실패했다
 *   (작업 1133, docs/chromite/swing-sql-editor-plus.md "쿼리 기록")
 * - 2026-12-28 다섯 서버의 조회가 부르는 함수도 봄 (작업 1121, docs/chromite/ai-agent.md "다섯 서버의 함수")
 * - 2026-12-29 {@code transactionOpen}은 그 호출이 쓴 세션의 트랜잭션이고, 다른 세션에 열린 것은 따로 말함. 전에는 바로 커밋된 쓰기도
 *   커밋되지 않았다고 답했다 (작업 1158, docs/chromite/ai-agent.md "호출이 쓰는 세션")
 * - 2026-12-29 암묵적 커밋 앞의 질문이 호출이 쓰는 세션의 트랜잭션만 끝냄 (작업 1175, docs/chromite/ai-agent.md "암묵적 커밋 앞의 질문")
 * - 2026-12-29 {@link #transactionRisk}: 프로시저, 동적 SQL, PL/SQL 블록이 묻지 않고 열린 트랜잭션을 커밋했다 (작업 1208,
 *   docs/chromite/ai-agent.md "열린 트랜잭션을 커밋할 수 있는 호출")
 * - 2026-12-29 확인 요청이 데이터베이스를 보임 (작업 1231,
 *   docs/chromite/ai-agent.md "질문의 데이터베이스")
 */
public class QueryTools extends AgentTool
    implements AIToolAccessClassifier, AIToolPreviewProvider, AIToolTransactionGuard, AIToolRowChange.Provider {

    private static final String HISTORY_FILE = "chromite-query-history.jsonl"; //$NON-NLS-1$
    private static final Pattern NOEXEC_SETTING = Pattern.compile("(?i)NOEXEC|PARSEONLY"); //$NON-NLS-1$
    private static final String EXPECTED_ROWS = "expectedRows"; //$NON-NLS-1$
    private static final int SCRIPT_RESULT_ROWS = 20;
    private static final String HISTORY_SIZE_NOTE =
        "Older entries did not fit in one tool result and were left out; give contains to find an older statement"; //$NON-NLS-1$

    @NotNull
    @Override
    protected JsonElement call(
        @NotNull AIToolCallContext context,
        @NotNull String toolId,
        @NotNull Map<String, Object> args
    ) throws DBException {
        return switch (toolId) {
            case "runReadOnlySql" -> runReadOnlySql(context, args);
            case "runSql" -> runSql(context, args);
            case "runScript" -> runScript(context, args);
            case "cancelQuery" -> cancel(context);
            case "validateSql" -> validate(context, args);
            case "getEditorHistory" -> history(context, args);
            default -> throw unknownTool(toolId);
        };
    }

    // ------------------------------------------------------------------ read

    /**
     * One read-only statement: every result set and message, or with {@code offset} one page of rows (what runSelect returned
     * before 26.1.0).
     */
    @NotNull
    private static JsonElement runReadOnlySql(@NotNull AIToolCallContext context, @NotNull Map<String, Object> args) throws DBException {
        DBPDataSourceContainer container = requireConnection(context);
        DBPDataSource dataSource = AgentSql.connect(context.getMonitor(), container);
        String sql = AgentSqlClassifier.stripTrailingDelimiter(dataSource, AgentArgs.require(args, "sql"));
        String database = AgentArgs.getString(args, "database");
        requireReadOnly(dataSource, sql, "runReadOnlySql", AgentSql.catalog(context.getMonitor(), container, database));
        AgentLimits limits = AgentLimits.of(args);
        boolean objects = !"arrays".equalsIgnoreCase(AgentArgs.getString(args, "rowFormat"));
        if (AgentArgs.getString(args, "offset") != null) {
            int offset = Math.max(0, AgentArgs.getInt(args, "offset", 0));
            return AgentSql.run(context.getMonitor(), container, database, AgentSql.Mode.READ_ONLY,
                (connection, runner) -> runner.queryPage(connection, sql, offset, limits, objects));
        }
        return AgentSql.run(context.getMonitor(), container, database, AgentSql.Mode.READ_ONLY,
            (connection, runner) -> runner.execute(connection, sql, null, limits, objects));
    }

    static void requireReadOnly(
        @Nullable DBPDataSource dataSource,
        @NotNull String sql,
        @NotNull String tool,
        @Nullable BareCalls.Catalog catalog
    ) throws DBException {
        requireReadOnly(AgentSqlClassifier.classify(dataSource, sql, catalog), tool);
    }

    static void requireReadOnly(@NotNull AgentSqlClassifier.Verdict verdict, @NotNull String tool) throws AIToolArgumentException {
        if (!verdict.readOnly()) {
            throw new AIToolArgumentException(tool + " runs only statements that are provably read-only, and " + verdict.reason() +
                (verdict.unlisted() ? ". Leave that out" : ". Rewrite it as a single SELECT") +
                ", or use runSql (WRITE: the user confirms it).");
        }
    }

    // ------------------------------------------------------------------ write

    @NotNull
    private static JsonElement runSql(@NotNull AIToolCallContext context, @NotNull Map<String, Object> args) throws DBException {
        DBPDataSourceContainer container = requireConnection(context);
        DBPDataSource dataSource = AgentSql.connect(context.getMonitor(), container);
        String sql = AgentSqlClassifier.trimTrailingDelimiter(dataSource, AgentArgs.require(args, "sql"));
        AgentLimits limits = AgentLimits.of(args);
        Long expectedRows = AgentArgs.getCount(args, EXPECTED_ROWS);
        JsonObject result = AgentSql.runChange(context, container, AgentArgs.getString(args, "database"),
            (connection, runner) -> {
                runner.refuseInSharedSession(List.of(sql));
                return runner.execute(connection, sql, null, limits, true);
            });
        addExpectedRows(result, expectedRows);
        addTransactionState(context.getMonitor(), container, AgentArgs.getString(args, "database"), result);
        return result;
    }

    // Of several counts (triggers, a batch) none can be told to be the statement's own
    private static void addExpectedRows(@NotNull JsonObject result, @Nullable Long expectedRows) {
        if (expectedRows != null && result.get("updateCounts") instanceof JsonArray counts && counts.size() == 1
            && counts.get(0).getAsLong() != expectedRows) {
            result.addProperty("rowsNote", "Expected " + expectedRows + ", changed " + counts.get(0).getAsLong());
        }
    }

    @NotNull
    private static JsonElement runScript(@NotNull AIToolCallContext context, @NotNull Map<String, Object> args) throws DBException {
        DBPDataSourceContainer container = requireConnection(context);
        DBPDataSource dataSource = AgentSql.connect(context.getMonitor(), container);
        List<SQLScriptElement> units = scriptUnits(dataSource, AgentArgs.require(args, "script"));
        List<String> statements = units.stream().map(element -> element.getText().strip()).toList();
        boolean stopOnError = AgentArgs.getBoolean(args, "stopOnError", true);
        AgentLimits limits = AgentLimits.of(args, SCRIPT_RESULT_ROWS);
        JsonObject result = AgentSql.runScript(context, container, AgentArgs.getString(args, "database"),
            (connection, runner) -> {
                runner.refuseInSharedSession(sentTexts(units));
                JsonArray list = new JsonArray();
                int failed = 0;
                int skipped = 0;
                // Units sent to the server after the first failed one
                int ranAfter = 0;
                SQLException firstError = null;
                int firstFailed = 0;
                ScriptTransaction transaction = new ScriptTransaction(dataSource, DbFamily.of(container), connection);
                // The statement at whose error the open transaction ended
                int endedAt = 0;
                // A cancel kept the next statement from running, or ended the statement canceledAt with its error
                boolean canceled = false;
                int canceledAt = 0;
                SQLException cancelError = null;
                for (int i = 0; i < statements.size(); i++) {
                    if (runner.isCanceled()) {
                        canceled = true;
                        break;
                    }
                    JsonObject item = new JsonObject();
                    item.addProperty("index", i + 1);
                    String statement = statements.get(i);
                    item.addProperty("sql", statement.length() > 300 ? statement.substring(0, AITextUtils.characterEnd(statement, 300)) + "..." : statement);
                    if (units.get(i) instanceof SQLControlCommand) {
                        // DELIMITER, @set, @include...: the query window handles them itself and never sends them
                        item.addProperty("skipped", "A command of the query window, not SQL: not sent to the server");
                        skipped++;
                        list.add(item);
                        continue;
                    }
                    if (firstError != null) {
                        ranAfter++;
                    }
                    try {
                        JsonObject r = runner.execute(connection, statements.get(i), null, limits, true);
                        r.entrySet().forEach(e -> item.add(e.getKey(), e.getValue()));
                    } catch (SQLException e) {
                        if (runner.isEndedByCancel()) {
                            // Not a failure to ignore: the script ends here
                            canceledAt = i + 1;
                            cancelError = e;
                            item.addProperty("canceled", true);
                        } else {
                            failed++;
                        }
                        if (firstError == null && canceledAt == 0) {
                            firstError = e;
                            firstFailed = i + 1;
                        }
                        item.addProperty("error", AISecretMask.maskNullable(AIToolExecutor.getMessage(e)));
                        // A statement (a GO batch) that failed after it had returned something, or went on after its error
                        if (e instanceof AgentSql.PartialResultException partial) {
                            partial.getResult().entrySet().forEach(x -> item.add(x.getKey(), x.getValue()));
                        }
                        list.add(item);
                        if (transaction.endedAtError(statement, item)) {
                            endedAt = i + 1;
                        }
                        if (stopOnError || endedAt > 0 || canceledAt > 0) {
                            break;
                        }
                        continue;
                    }
                    list.add(item);
                    transaction.ran(statement, item);
                }
                JsonObject json = new JsonObject();
                json.addProperty("statements", statements.size());
                json.addProperty("executed", list.size() - skipped);
                if (skipped > 0) {
                    json.addProperty("skipped", skipped);
                }
                json.addProperty("failed", failed);
                json.add("results", list);
                if (ranAfter > 0) {
                    json.addProperty("ranAfterError", ranAfter + " statement(s) after the first failed one ran. " +
                        "The error did not undo them; transactionNote says whether they are committed.");
                }
                if (canceled || canceledAt > 0) {
                    throw canceled(json, statements.size(), statements.size() - list.size(), canceledAt, cancelError, failed, firstFailed, firstError, endedAt);
                }
                if (firstError != null) {
                    // A script with a failed statement is a failed call, whose result still lists what every statement did
                    String message = failed + " of " + statements.size() + " statements failed; statement " + firstFailed + ": " + AIToolExecutor.getMessage(firstError);
                    if (ranAfter > 0) {
                        message += " (" + ranAfter + " statement(s) after it ran)";
                    } else if (list.size() < statements.size() && endedAt == 0) {
                        message += " (the script stopped there)";
                    }
                    if (endedAt > 0) {
                        json.addProperty(AgentSql.TRANSACTION_ENDED_AT, endedAt);
                        if (endedAt < statements.size()) {
                            json.addProperty("notRun", (endedAt + 1 == statements.size()
                                ? "Statement " + statements.size() + " was"
                                : "Statements " + (endedAt + 1) + " to " + statements.size() + " were") +
                                " not run: meant for the transaction that ended at statement " + endedAt + " (transactionNote), " +
                                (transaction.isAutoCommit() ? "each statement would have been committed by itself."
                                    : "what follows would have begun a new transaction without the changes before it."));
                            message += " (the script stopped at statement " + endedAt + ": its open transaction had ended)";
                        }
                    }
                    throw new AgentSql.PartialResultException(message, firstError, json, false);
                }
                return json;
            });
        addTransactionState(context.getMonitor(), container, AgentArgs.getString(args, "database"), result);
        return result;
    }

    /**
     * The end of a canceled script: which statement the cancel ended, or after which it came, and what was not run.
     *
     * @param notRun      the statements after the last one that ran
     * @param canceledAt  the statement that the cancel ended, or 0 when it came between two or one ended without its error
     * @param firstFailed the first statement that failed before the cancel, with {@code firstError}
     * @param endedAt     the statement at whose error the open transaction ended, or 0
     */
    @NotNull
    private static AgentSql.PartialResultException canceled(
        @NotNull JsonObject json,
        int statements,
        int notRun,
        int canceledAt,
        @Nullable SQLException cancelError,
        int failed,
        int firstFailed,
        @Nullable SQLException firstError,
        int endedAt
    ) {
        int last = statements - notRun;
        String message = "The script was canceled " +
            (last == 0 ? "before its first statement" : (canceledAt > 0 ? "at" : "after") + " statement " + last + " of " + statements);
        if (canceledAt > 0) {
            json.addProperty("canceledAt", canceledAt);
        }
        if (endedAt > 0) {
            json.addProperty(AgentSql.TRANSACTION_ENDED_AT, endedAt);
        }
        if (notRun > 0) {
            String what = notRun == 1 ? "Statement " + statements + " was not run" : "Statements " + (last + 1) + " to " + statements + " were not run";
            json.addProperty("notRun", what + ": the script was canceled.");
            message += ". " + what;
        }
        if (firstError != null) {
            message += ". " + failed + " failed before the cancel (statement " + firstFailed + ": " + AIToolExecutor.getMessage(firstError) + ")";
        }
        if (cancelError != null) {
            message += ". Statement " + canceledAt + ": " + AIToolExecutor.getMessage(cancelError);
        }
        SQLException error = cancelError != null ? cancelError : firstError;
        return error == null
            ? new AgentSql.PartialResultException(message, null, json)
            : new AgentSql.PartialResultException(message, error, json, false);
    }

    /**
     * Says whether the call's own session holds the agent's open transaction now, and whether another one does.
     *
     * @param database the database argument the call ran with
     */
    static void addTransactionState(
        @NotNull DBRProgressMonitor monitor,
        @NotNull DBPDataSourceContainer container,
        @Nullable String database,
        @NotNull JsonObject result
    ) {
        boolean open = AgentSql.isCallTransactionOpen(container);
        // A "single connection" connection: the work is in the shared session's transaction, not in one of the agent's own
        boolean shared = !open && AgentSql.isSharedSessionTransactionOpen(monitor, container, database);
        result.addProperty("transactionOpen", open || shared);
        if (open) {
            result.addProperty(AgentSql.TRANSACTION_NOTE, "The agent's transaction is open: its changes or locks are not committed. " +
                "Ask the user, then call commitTransaction or rollbackTransaction (both ask the user to confirm).");
        } else if (shared) {
            result.addProperty(AgentSql.TRANSACTION_NOTE, AgentSql.SHARED_SESSION_NOTE);
        } else if (AgentSql.hasPendingTransaction(container)) {
            String note = "This call ran outside the agent's open transaction (" + //$NON-NLS-1$
                String.join(", ", AgentSql.getPendingTransactions(container)) + "), in another session: rollbackTransaction does " + //$NON-NLS-1$ //$NON-NLS-2$
                "not undo what it changed. That transaction is still open and not committed: ask the user, then call " + //$NON-NLS-1$
                "commitTransaction or rollbackTransaction (both ask the user to confirm)."; //$NON-NLS-1$
            result.addProperty(AgentSql.TRANSACTION_NOTE, result.has(AgentSql.TRANSACTION_NOTE)
                ? result.get(AgentSql.TRANSACTION_NOTE).getAsString() + " " + note : note); //$NON-NLS-1$
        }
    }

    @NotNull
    static List<String> splitScript(@NotNull DBPDataSource dataSource, @NotNull String script) {
        List<String> statements = new ArrayList<>();
        for (SQLScriptElement element : SQLScriptParser.parseScript(dataSource, script)) {
            String text = element.getText().strip();
            if (!text.isEmpty()) {
                statements.add(text);
            }
        }
        return statements;
    }

    /**
     * The statements of {@link #splitScript} without the comments that some dialects split off after the last delimiter.
     */
    @NotNull
    static List<String> findStatements(@NotNull DBPDataSource dataSource, @NotNull String text) {
        return splitScript(dataSource, text).stream()
            .filter(statement -> !SQLUtils.stripComments(dataSource.getSQLDialect(), statement).isBlank())
            .toList();
    }

    /**
     * What runScript sends, unit by unit: the elements the query window executes ({@link SQLScriptBatches#extractQueries}).
     * For a dialect with a batch delimiter (SQL Server, Sybase: {@code GO}) a unit is the whole batch between delimiters, so
     * its variables, temporary objects, SET options and error handling stay together as on the server; otherwise one statement.
     * Not {@link #splitScript}, which splits a batch into its statements: the tools that must find a second statement (the plan
     * tools, the classifier) keep using that one.
     */
    @NotNull
    private static List<SQLScriptElement> scriptUnits(@NotNull DBPDataSource dataSource, @NotNull String script) {
        List<SQLScriptElement> units = new ArrayList<>();
        for (SQLScriptElement element : SQLScriptBatches.extractQueries(dataSource, script, 0, script.length())) {
            if (!element.getText().isBlank()) {
                units.add(element);
            }
        }
        return units;
    }

    @NotNull
    @Override
    protected List<String> getSentTexts(@NotNull AIToolCallContext context, @NotNull Map<String, Object> arguments) {
        boolean script = context.getTool().getId().equals("runScript");
        String text = AgentArgs.getString(arguments, script ? "script" : "sql");
        DBPDataSource dataSource = context.getDataSource();
        if (text == null || dataSource == null) {
            return List.of();
        }
        return script ? sentTexts(scriptUnits(dataSource, text)) : List.of(text);
    }

    // Without the query window's own commands, which are not sent
    @NotNull
    private static List<String> sentTexts(@NotNull List<SQLScriptElement> units) {
        return units.stream().filter(element -> !(element instanceof SQLControlCommand)).map(SQLScriptElement::getText).toList();
    }

    @NotNull
    private static JsonElement cancel(@NotNull AIToolCallContext context) throws DBException {
        JsonObject json = new JsonObject();
        json.addProperty("canceled", AgentSql.cancelRunning(requireConnection(context)));
        return json;
    }

    // ------------------------------------------------------------------ validate, format, history

    @NotNull
    private static JsonElement validate(@NotNull AIToolCallContext context, @NotNull Map<String, Object> args) throws DBException {
        DBPDataSourceContainer container = requireConnection(context);
        DBPDataSource dataSource = AgentSql.connect(context.getMonitor(), container);
        String sql = AgentSqlClassifier.stripTrailingDelimiter(dataSource, AgentArgs.require(args, "sql"));
        DbFamily family = DbFamily.of(container);
        int statements = findStatements(dataSource, sql).size();
        // This tool never asks the user, and PREPARE covers one statement: the PostgreSQL driver runs what follows it. SQL
        // Server compiles the whole text as one batch, and the other databases are sent nothing
        if (statements > 1 && (family == DbFamily.POSTGRESQL || family == DbFamily.MYSQL || family == DbFamily.MARIADB)) {
            throw new AIToolArgumentException("validateSql checks one statement, and the text holds " + statements +
                ". Nothing was sent to the server: validate them one at a time");
        }
        SQLQuery query = new SQLQuery(dataSource, sql);
        JsonObject json = new JsonObject();
        SQLQueryType type = query.getType();
        json.addProperty("type", type.name());
        Throwable parseError = query.getParseError();
        json.addProperty("parsed", parseError == null && type != SQLQueryType.UNKNOWN);
        if (parseError != null) {
            json.addProperty("parseError", AIToolExecutor.getMessage(parseError));
        }
        if (statements > 1) {
            json.addProperty("note", "The text holds " + statements + " statements: type and parsed are those of the first one");
        }
        BareCalls.Catalog catalog = AgentSql.catalog(context.getMonitor(), container, AgentArgs.getString(args, "database"));
        AgentSqlClassifier.Verdict verdict = AgentSqlClassifier.classify(dataSource, sql, catalog);
        json.addProperty("readOnly", verdict.readOnly());
        json.addProperty("access", AgentSqlClassifier.access(dataSource, sql, catalog).name());
        // Server-side check without running the statement
        String check = switch (family) {
            case SQLSERVER -> "NOEXEC";
            case POSTGRESQL, MYSQL, MARIADB -> type == SQLQueryType.SELECT || type == SQLQueryType.INSERT ||
                type == SQLQueryType.UPDATE || type == SQLQueryType.DELETE ? "PREPARE" : null;
            default -> null;
        };
        // SQL Server applies SET NOEXEC OFF while it parses the batch, so the statements after it would run, and a COMMIT would
        // keep them even in the read-only call's transaction (app change #93)
        boolean unsafe = check != null && (AgentSqlClassifier.foreignStatementWord(dataSource, sql) != null
            || AgentSqlClassifier.hiddenStatement(dataSource, sql) != null);
        if (unsafe) {
            json.addProperty("serverNote", "Not checked on the server: the text holds a second statement or a word (COMMIT, " +
                "ROLLBACK, BEGIN, SAVE, EXEC, NOEXEC, PARSEONLY) with which the check itself could run or keep statements. " +
                "Validate one plain statement at a time.");
        }
        if (check != null && !unsafe && mayHoldAnother(family, sql)) {
            unsafe = true;
            json.addProperty("serverNote", "Not checked on the server: the text holds " +
                (family == DbFamily.SQLSERVER ? "NOEXEC or PARSEONLY" : "a semicolon") + " in a string, a name or a comment. If the " +
                "server read it otherwise, the check could run a statement.");
        }
        // The check runs only in the read-only transaction, where these servers refuse to prepare the statement: its refusal
        // would say nothing about the statement
        boolean server = check != null && !unsafe && AgentArgs.getBoolean(args, "server", true);
        if (server && AgentSql.isSharedSession(container)) {
            // The check is a read of the agent's (AgentSql.sharedSessionReadRefusal): the parser's answer stays
            server = false;
            json.addProperty("serverNote", "Not checked on the server: this connection uses one shared session (its \"single " +
                "connection\" setting) that the user's query windows also use, and the agent's read tools send no SQL there. " +
                "The fields above come from Chromite's own parser.");
        }
        if (server && PlanTools.plannedRolledBack(family, dataSource, sql)) {
            server = false;
            json.addProperty("serverNote", "Not checked on the server: " + family.getDisplayName() + " plans this statement only " +
                "outside a read-only transaction, and this check runs only in one. explainQuery plans it in a transaction that is " +
                "rolled back, after the user confirms.");
        }
        if (server) {
            JsonObject result = AgentSql.run(context.getMonitor(), container, AgentArgs.getString(args, "database"),
                AgentSql.Mode.READ_ONLY, (connection, runner) -> serverCheck(connection, runner, dataSource, check, sql));
            result.entrySet().forEach(e -> json.add(e.getKey(), e.getValue()));
        }
        return json;
    }

    /**
     * Whether the text could hold a second statement for a server that reads its strings and comments otherwise than the
     * dialect does. The PostgreSQL driver runs whatever follows a semicolon; MySQL and MariaDB prepare one statement only.
     */
    private static boolean mayHoldAnother(@NotNull DbFamily family, @NotNull String sql) {
        return switch (family) {
            case POSTGRESQL -> sql.indexOf(';') >= 0;
            case SQLSERVER -> NOEXEC_SETTING.matcher(sql).find();
            default -> false;
        };
    }

    /**
     * Compiles the text and resolves its names without running anything of it: SQL Server under NOEXEC, the others with
     * PREPARE. Not EXPLAIN: to plan a statement, PostgreSQL runs its IMMUTABLE functions, and MySQL and MariaDB run derived
     * tables.
     */
    @NotNull
    private static JsonObject serverCheck(
        @NotNull Connection connection,
        @NotNull AgentSql.Runner runner,
        @NotNull DBPDataSource dataSource,
        @NotNull String check,
        @NotNull String sql
    ) throws SQLException {
        JsonObject json = new JsonObject();
        DbFamily family = DbFamily.of(dataSource.getContainer());
        if (family != DbFamily.SQLSERVER) {
            try {
                prepare(connection, runner, family, "SELECT 1"); //$NON-NLS-1$
            } catch (SQLException e) {
                if (DBExecUtils.isExecutionCanceled(dataSource, e)) {
                    throw e;
                }
                // A server of the family without PREPARE, or a transaction that an error has ended
                json.addProperty("serverNote", "Not checked on the server: it prepares no statement now (" +
                    AIToolExecutor.getMessage(e) + ")");
                return json;
            }
        }
        json.addProperty("serverChecked", check);
        String error = null;
        try {
            if (family == DbFamily.SQLSERVER) {
                compile(connection, runner, sql);
            } else {
                prepare(connection, runner, family, sql);
            }
        } catch (SQLException e) {
            if (DBExecUtils.isExecutionCanceled(dataSource, e)) {
                throw e;
            }
            error = AIToolExecutor.getMessage(e);
        }
        json.addProperty("serverValid", error == null);
        if (error != null) {
            json.addProperty("serverError", error);
        }
        return json;
    }

    private static void compile(@NotNull Connection connection, @NotNull AgentSql.Runner runner, @NotNull String sql) throws SQLException {
        try (Statement setting = connection.createStatement()) {
            setting.execute("SET NOEXEC ON"); //$NON-NLS-1$
            try {
                executeTracked(connection, runner, sql);
            } finally {
                // Not tracked, so that no cancel reaches it: the session would compile the agent's next statements only
                setting.execute("SET NOEXEC OFF"); //$NON-NLS-1$
            }
        }
    }

    // Prepares the statement in the session and forgets it again
    private static void prepare(
        @NotNull Connection connection,
        @NotNull AgentSql.Runner runner,
        @NotNull DbFamily family,
        @NotNull String sql
    ) throws SQLException {
        try (Statement statement = connection.createStatement()) {
            if (family == DbFamily.POSTGRESQL) {
                executeTracked(connection, runner, "PREPARE chromite_check AS " + sql); //$NON-NLS-1$
                statement.execute("DEALLOCATE chromite_check"); //$NON-NLS-1$
                return;
            }
            // The text goes as a value, so no driver splits it
            try (PreparedStatement variable = connection.prepareStatement("SET @chromite_check = ?")) { //$NON-NLS-1$
                variable.setString(1, sql);
                variable.execute();
            }
            try {
                executeTracked(connection, runner, "PREPARE chromite_check FROM @chromite_check"); //$NON-NLS-1$
                statement.execute("DEALLOCATE PREPARE chromite_check"); //$NON-NLS-1$
            } finally {
                statement.execute("SET @chromite_check = NULL"); //$NON-NLS-1$
            }
        }
    }

    private static void executeTracked(@NotNull Connection connection, @NotNull AgentSql.Runner runner, @NotNull String sql) throws SQLException {
        try (Statement statement = connection.createStatement()) {
            runner.track(statement, true);
            try {
                statement.execute(sql);
            } finally {
                runner.track(statement, false);
            }
        }
    }

    /**
     * The newest entries of the query windows' history: at most {@code limit}, and only as many whole entries as keep the result
     * within {@link AIToolExecutor#MAX_TOOL_RESULT_CHARS} as written (quotes and escapes counted). The executor then never cuts
     * the list, so {@code count} is the number of entries and each statement is whole or cut at {@code maxCellChars} only.
     */
    @NotNull
    private static JsonElement history(@NotNull AIToolCallContext context, @NotNull Map<String, Object> args) throws DBException {
        Path file = GeneralUtils.getMetadataFolder().resolve(HISTORY_FILE);
        DBPDataSourceContainer container = context.getConnection();
        String contains = AgentArgs.getString(args, "contains");
        AgentLimits limits = AgentLimits.of(args, 50);
        JsonArray entries = new JsonArray();
        boolean full = false;
        if (Files.exists(file)) {
            List<String> lines = new ArrayList<>();
            // Not Files.readAllLines: it fails for a damaged byte, which spoils only its own line here
            try (BufferedReader reader = new BufferedReader(new InputStreamReader(Files.newInputStream(file), StandardCharsets.UTF_8))) {
                for (String line = reader.readLine(); line != null; line = reader.readLine()) {
                    lines.add(line);
                }
            } catch (IOException e) {
                throw new DBException("Can't read the query history", e);
            }
            // The entries' room: the limit less the result without them, its count at the most digits and with the note
            int room = AIToolExecutor.MAX_TOOL_RESULT_CHARS - AgentJson.toText(historyResult(new JsonArray(), limits.maxRows(), true)).length();
            int used = 0;
            for (int i = lines.size() - 1; i >= 0 && entries.size() < limits.maxRows(); i--) {
                JsonObject entry;
                try {
                    entry = JsonParser.parseString(lines.get(i)).getAsJsonObject();
                } catch (RuntimeException e) {
                    continue;
                }
                if (container != null && !container.getId().equals(string(entry, "connectionId"))) {
                    continue;
                }
                String query = string(entry, "query");
                if (contains != null && (query == null || !query.toLowerCase(Locale.ROOT).contains(contains.toLowerCase(Locale.ROOT)))) {
                    continue;
                }
                if (query != null && query.length() > limits.maxCellChars()) {
                    entry.addProperty("query", query.substring(0, AITextUtils.characterEnd(query, limits.maxCellChars())) + "...");
                }
                if (entry.get("parameters") instanceof JsonArray parameters) {
                    // The value bound to :password of ALTER USER ... IDENTIFIED BY :password
                    for (JsonElement parameter : parameters) {
                        String name = parameter.isJsonObject() ? string(parameter.getAsJsonObject(), "name") : null;
                        if (name != null && AISecretMask.isSecretName(name)) {
                            parameter.getAsJsonObject().addProperty("value", "***");
                        }
                    }
                }
                if (entry.has("time")) {
                    entry.addProperty("time", java.time.Instant.ofEpochMilli(entry.get("time").getAsLong()).toString());
                }
                // An entry and the comma before it, as written; the entries stay the newest ones in order, so the first that
                // does not fit ends the list
                int length = AgentJson.toText(entry).length() + (entries.isEmpty() ? 0 : 1);
                if (used + length > room) {
                    full = true;
                    break;
                }
                used += length;
                entries.add(entry);
            }
        }
        return historyResult(entries, entries.size(), full);
    }

    @NotNull
    private static JsonObject historyResult(@NotNull JsonArray entries, int count, boolean full) {
        JsonObject json = new JsonObject();
        json.add("entries", entries);
        json.addProperty("count", count);
        if (full) {
            json.addProperty("note", HISTORY_SIZE_NOTE);
        }
        return json;
    }

    @Nullable
    private static String string(@NotNull JsonObject json, @NotNull String name) {
        JsonElement value = json.get(name);
        return value == null || value.isJsonNull() ? null : value.getAsString();
    }

    // ------------------------------------------------------------------ policy hooks

    // runSql and runScript can be DANGEROUS (DROP, TRUNCATE, DELETE without WHERE); the other tools keep their class
    @NotNull
    @Override
    public AIToolAccess getHighestAccess(@NotNull AIFunctionDescriptor tool) {
        return tool.getId().equals("runSql") || tool.getId().equals("runScript") ? AIToolAccess.DANGEROUS : tool.getAccess();
    }

    @NotNull
    @Override
    public AIToolAccess classify(@NotNull AIToolCallContext context, @NotNull Map<String, Object> arguments) throws DBException {
        String toolId = context.getTool().getId();
        DBPDataSourceContainer container = context.getConnection();
        if (toolId.equals("runReadOnlySql") && container != null) {
            // Refused before a question that a policy rule may ask, as AgentSql.run would refuse it after the answer
            AgentSql.refuseSharedSessionRead(context, container);
        }
        if (!toolId.equals("runSql") && !toolId.equals("runScript")) {
            return context.getTool().getAccess();
        }
        if (toolId.equals("runSql")) {
            // A wrong value is refused before the question
            AgentArgs.getCount(arguments, EXPECTED_ROWS);
        }
        DBPDataSource dataSource = context.getDataSource();
        String sql = toolId.equals("runSql") ? AgentArgs.getString(arguments, "sql") : null;
        if (sql != null) {
            AgentSql.refuseSeveralStatements(context.getMonitor(), dataSource, sql);
        }
        if (container != null) {
            SharedSessionRules.refuse(context.getMonitor(), container, AgentArgs.getString(arguments, "database"),
                getSentTexts(context, arguments));
        }
        AIToolAccess access = AIToolAccess.WRITE;
        for (String statement : statements(context, arguments, dataSource)) {
            // No catalog: a read counts as a write here as well
            access = access.max(AgentSqlClassifier.access(dataSource, statement, null));
        }
        return access;
    }

    @Nullable
    @Override
    public String getPreview(@NotNull AIToolCallContext context, @NotNull Map<String, Object> arguments) throws DBException {
        Object sql = arguments.containsKey("script") ? arguments.get("script") : arguments.get("sql");
        DBPDataSource dataSource = dataSourceOrNull(context);
        return sql == null ? null
            : AgentSqlClassifier.askedBecause(dataSource, statements(context, arguments, dataSource), catalog(context, arguments))
                + AgentNames.describeDatabase(context, arguments) + sql;
    }

    @Nullable
    private static BareCalls.Catalog catalog(@NotNull AIToolCallContext context, @NotNull Map<String, Object> arguments) {
        DBPDataSourceContainer container = context.getConnection();
        return container == null ? null : AgentSql.catalog(context.getMonitor(), container, AgentArgs.getString(arguments, "database"));
    }

    /**
     * Of runSql and of a runScript that sends one statement.
     */
    @Nullable
    @Override
    public AIToolRowChange getRowChange(@NotNull AIToolCallContext context, @NotNull Map<String, Object> arguments)
        throws AIToolArgumentException {
        DBPDataSourceContainer container = context.getConnection();
        boolean script = context.getTool().getId().equals("runScript");
        String sql = AgentArgs.getString(arguments, script ? "script" : "sql");
        if (container == null || sql == null || !script && !context.getTool().getId().equals("runSql")) {
            return null;
        }
        String database = AgentArgs.getString(arguments, "database");
        Long expectedRows = script ? null : AgentArgs.getCount(arguments, EXPECTED_ROWS);
        DBPDataSource dataSource = container.getDataSource();
        if (dataSource == null) {
            // The question says why there are no rows. Whether a script is one statement can't be told without its dialect
            String word = script ? null : SQLUtils.getFirstKeyword(BasicSQLDialect.INSTANCE, sql);
            boolean delete = SQLQueryType.DELETE.name().equalsIgnoreCase(word);
            return delete || SQLQueryType.UPDATE.name().equalsIgnoreCase(word)
                ? new AgentSql.RowChange(container, database, null, delete, expectedRows) : null;
        }
        if (script) {
            List<SQLScriptElement> units = scriptUnits(dataSource, sql);
            if (units.size() != 1 || units.getFirst() instanceof SQLControlCommand) {
                return null;
            }
            return AgentSql.createRowChange(container, dataSource, database, units.getFirst().getText().strip(), null);
        }
        return AgentSql.createRowChange(
            container, dataSource, database, AgentSqlClassifier.trimTrailingDelimiter(dataSource, sql), expectedRows);
    }

    @NotNull
    @Override
    public List<AIPendingTransaction> findPendingTransactions(
        @NotNull AIToolCallContext context,
        @NotNull Map<String, Object> arguments
    ) throws DBException {
        return implicitCommitRisk(
            context, statements(context, arguments, dataSourceOrNull(context)), AgentArgs.getString(arguments, "database"), null);
    }

    @Override
    public void resolvePendingTransactions(
        @NotNull AIToolCallContext context,
        @NotNull Map<String, Object> arguments,
        @NotNull AIToolConfirmationAnswer answer
    ) throws DBException {
        AgentSql.endCallTransaction(context.getMonitor(), requireConnection(context),
            AgentArgs.getString(arguments, "database"), null, answer == AIToolConfirmationAnswer.COMMIT);
    }

    /**
     * MySQL/MariaDB and Oracle commit the open transaction at a DDL statement and some others
     * ({@link AgentSqlClassifier#implicitCommit}): with an open agent transaction that is an implicit commit the user must
     * decide on first. A transaction in another session of the agent (another database or schema) stays open whatever the call
     * sends, so it is not named; {@link AgentSql#endCallTransaction} ends the named ones. A script that changes the database
     * stays in the session it began in.
     *
     * @param statements what the call sends; each is split again, since the server may run several statements from one text
     * @param database   the call's database argument
     * @param schema     the schema a saved query names, or null
     */
    @NotNull
    static List<AIPendingTransaction> implicitCommitRisk(
        @NotNull AIToolCallContext context,
        @NotNull List<String> statements,
        @Nullable String database,
        @Nullable String schema
    ) throws DBException {
        DBPDataSourceContainer container = context.getConnection();
        List<AIPendingTransaction> result = new ArrayList<>();
        DBPDataSource dataSource = container == null ? null : container.getDataSource();
        if (dataSource == null || !AgentSql.hasPendingTransaction(container)) {
            return result;
        }
        DbFamily family = DbFamily.of(container);
        if (family != DbFamily.MYSQL && family != DbFamily.MARIADB && family != DbFamily.ORACLE) {
            return result;
        }
        AgentSqlClassifier.ImplicitCommit commit = AgentSqlClassifier.ImplicitCommit.NONE;
        for (String text : statements) {
            for (List<String> reading : AgentSqlClassifier.readings(dataSource, text)) {
                for (String statement : reading) {
                    AgentSqlClassifier.ImplicitCommit found = AgentSqlClassifier.implicitCommit(dataSource, family, statement);
                    if (found.compareTo(commit) > 0) {
                        commit = found;
                    }
                }
            }
        }
        if (commit != AgentSqlClassifier.ImplicitCommit.NONE) {
            // The question names DDL as the reason, so only when one of the statements is DDL
            String ddlCommitBy = commit == AgentSqlClassifier.ImplicitCommit.DDL ? family.getDisplayName() : null;
            for (String open : AgentSql.getCallTransactionDatabases(context.getMonitor(), container, database, schema)) {
                result.add(AgentSql.pendingAgentTransaction(open, ddlCommitBy));
            }
        }
        return result;
    }

    /**
     * How the call can end the transaction that is open in the session it runs in, where its text does not show that. The
     * agent's own session was asked by its last call; the shared one is asked now, and only for a call that can end one.
     *
     * @param database the call's database argument
     * @param schema   the schema a saved query names, or null
     * @param texts    what the call sends, as {@link SharedSessionRules#find} takes it
     */
    @Nullable
    static AIToolTransactionRisk.Risk transactionRisk(
        @NotNull DBRProgressMonitor monitor,
        @NotNull DBPDataSourceContainer container,
        @Nullable String database,
        @Nullable String schema,
        @NotNull List<String> texts
    ) throws DBException {
        DBPDataSource dataSource = container.getDataSource();
        boolean shared = AgentSql.isSharedSession(container);
        if (dataSource == null || !shared && !AgentSql.hasPendingTransaction(container)) {
            return null;
        }
        DbFamily family = DbFamily.of(container);
        boolean commits = texts.stream().anyMatch(text -> AgentSqlClassifier.runsUnseenCode(dataSource, family, text));
        if (!shared) {
            return commits && !AgentSql.getCallTransactionDatabases(monitor, container, database, schema).isEmpty()
                ? AIToolTransactionRisk.Risk.COMMIT : null;
        }
        DBCExecutionContext context = AgentSql.findSharedContext(monitor, container, dataSource, database);
        boolean lost = context != null && SharedSessionRules.isTransactionLostByError(context, family, texts);
        if (context == null || !commits && !lost || !QMUtils.refreshTransactionState(context).isOpen()) {
            return null;
        }
        return !lost ? AIToolTransactionRisk.Risk.COMMIT
            : commits ? AIToolTransactionRisk.Risk.COMMIT_OR_LOSS : AIToolTransactionRisk.Risk.LOSS;
    }

    @NotNull
    private static List<String> statements(
        @NotNull AIToolCallContext context,
        @NotNull Map<String, Object> arguments,
        @Nullable DBPDataSource dataSource
    ) {
        String toolId = context.getTool().getId();
        if (toolId.equals("runScript")) {
            String script = AgentArgs.getString(arguments, "script");
            if (script == null) {
                return List.of();
            }
            return dataSource == null ? List.of(script) : splitScript(dataSource, script);
        }
        String sql = AgentArgs.getString(arguments, "sql");
        return sql == null ? List.of() : List.of(sql);
    }

    // For the transaction check, not the class: it must not mark the call as decided without the data source (a closed
    // connection has no agent transaction to end)
    @Nullable
    private static DBPDataSource dataSourceOrNull(@NotNull AIToolCallContext context) {
        DBPDataSourceContainer container = context.getConnection();
        return container == null ? null : container.getDataSource();
    }
}
