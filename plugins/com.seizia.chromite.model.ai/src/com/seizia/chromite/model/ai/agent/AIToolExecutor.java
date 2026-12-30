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
package com.seizia.chromite.model.ai.agent;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.google.gson.JsonPrimitive;
import com.google.gson.Strictness;
import com.google.gson.stream.JsonReader;
import com.google.gson.stream.JsonToken;
import org.jkiss.code.NotNull;
import org.jkiss.code.Nullable;
import org.jkiss.dbeaver.DBException;
import com.seizia.chromite.Log;
import com.seizia.chromite.LoggedError;
import com.seizia.chromite.model.DBPDataSourceContainer;
import com.seizia.chromite.model.ai.AIFunction;
import com.seizia.chromite.model.ai.AIFunctionContext;
import com.seizia.chromite.model.ai.AIFunctionDescriptor;
import com.seizia.chromite.model.ai.AIFunctionParameter;
import com.seizia.chromite.model.ai.AIFunctionResult;
import com.seizia.chromite.model.ai.AITextUtils;
import com.seizia.chromite.model.ai.engine.AIDatabaseContext;
import com.seizia.chromite.model.connection.DBPCompanyPolicy;
import com.seizia.chromite.model.connection.DBPWriteHours;
import com.seizia.chromite.model.runtime.DBRProgressMonitor;
import org.jkiss.utils.CommonUtils;

import java.io.IOException;
import java.io.PrintWriter;
import java.io.StringReader;
import java.io.StringWriter;
import java.sql.SQLException;
import java.sql.SQLFeatureNotSupportedException;
import java.time.LocalTime;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.function.Consumer;

/**
 * The single entry point that runs an agent tool for the chat or the MCP server.
 *
 * 설계: 정책·확인·감사를 한 곳에 둬야 채팅과 MCP가 같은 규칙을 지킨다(docs/chromite/ai-agent.md "구조"). 순서:
 * <ol>
 *     <li>도구와 연결 찾기(없거나 모호하면 INVALID). {@code connection}이 비어 있으면 채팅의 현재 연결.</li>
 *     <li>필수 인수 검사.</li>
 *     <li>실제 분류 = 정적 분류와 {@link AIToolAccessClassifier} 결과 중 높은 것.</li>
 *     <li>읽기 전용 연결이거나 연결 유형의 쓰기 허용 시간 밖 + DB를 바꾸는 도구 → READ_ONLY. 정책으로 바꿀 수 없게 정책보다 먼저 본다.</li>
 *     <li>{@link AIToolPolicy#resolve}: BLOCKED면 끝, CONFIRM이면 미리 보기를 만들어 확인 처리기에 묻는다. 처리기가 없으면 거부.</li>
 *     <li>분류가 연결의 데이터 소스 없이 정해졌으면({@link AIToolCallContext#isDecidedWithoutDataSource}: 연결이 열리지 않아 방언과 읽기 전용
 *     판단을 묻지 못함) 정책이 실행을 허락한 뒤 연결하고 다시 분류한다. 올라갔으면 실행하지 않고 위의 읽기 전용 연결 검사·정책·확인을 새 분류로
 *     다시 지나고, 같거나 낮으면 처음 판정대로 실행한다. 그래서 호출은 정책이 정한 분류보다 높게 실행되지 않고, 연결하지 않은 연결의 진짜 읽기는
 *     새 질문 없이 실행된다. 도구마다가 아니라 여기서 한 번 한다(docs/chromite/ai-agent.md "권한 분류를 정하는 때").</li>
 *     <li>트랜잭션 안전(사용자 규칙 2026-11-07): {@link AIToolTransactionGuard}가 이 호출로 끝날 커밋 안 된 트랜잭션을 찾으면, AUTO여도
 *     Commit / Roll back / Cancel을 묻고 답대로 처리한 뒤에만 실행한다. 처리한 내용은 결과 JSON의
 *     {@value #RESULT_TRANSACTIONS_BEFORE_CALL}로 덧붙인다. 도구는 답과 상관없이 실행되므로(1단계 계약) 이것이 없으면 모델과 채팅 카드가
 *     커밋인지 롤백인지 알 수 없다.</li>
 *     <li>물어서 허락받은 호출은 실행 직전에 미리 보기를 다시 만들어 보인 것과 비교하고, 다르면 실행하지 않는다. DDL, 복원 명령, 쿼리 창 고치기처럼
 *     도구가 실행할 때 다시 만드는 것이 묻는 동안 바뀔 수 있기 때문이다(docs/chromite/ai-agent.md "물은 것과 실행하는 것").</li>
 *     <li>실행, 결과를 엄격한 JSON으로({@link #toStrictJson}), 결과 크기 한도, 감사 기록. 거부·막힘도 기록한다.</li>
 * </ol>
 * 실패는 예외가 아니라 {@link AIToolCallResult}의 오류 JSON으로 돌려준다. 모델이 오류를 읽고 다른 방법을 고를 수 있어야 하기 때문이다.
 * 도구가 예외를 담은 결과를 돌려주면(무언가 한 뒤의 실패, 예: 배치 중간의 SQL 오류) 그 예외가 오류이고 결과 값은 도구가 한 일이다.
 * 감사 기록의 {@code error}, 오류 JSON의 {@code error}(채팅 카드가 보이는 글)는 같은 요약이고, 오류 JSON에 도구가 한 일을 붙인다.
 *
 * 변경 이력:
 * - 2026-11-07 최초 작성
 * - 2026-11-07 트랜잭션 질문의 Commit/Roll back 답을 결과에 남김({@value #RESULT_TRANSACTIONS_BEFORE_CALL}): 롤백으로 답한
 *   {@code commitTransaction}이 커밋과 같은 "완료"로만 보이던 것(docs/chromite/ai-agent.md "트랜잭션 안전")
 * - 2026-11-08 도구의 진행 상황을 받을 수신자를 넘기는 {@code execute}(채팅 카드에 백업·복원 진행 표시)
 * - 2026-11-08 트랜잭션 질문의 Commit/Roll back 답을 감사 기록에도 남김(docs/chromite/ai-agent.md "실제 API 확인")
 * - 2026-11-08 확인 요청에 미리 보기 종류를 넣음(쿼리 창 글 고치기, docs/chromite/ai-agent.md "편집기 도구")
 * - 2026-11-12 예외를 담은 도구 결과: 오류는 예외의 글, 결과 값(도구가 한 일)은 오류 JSON에 붙임. 전에는 결과 값 전체를 오류 글로 썼다
 *   (docs/chromite/ai-agent.md "배치의 부분 실패")
 * - 2026-11-12 그 오류 JSON이 너무 길면 큰 멤버(행 데이터)만 줄임. 글 전체를 자르면 뒤에 있는 ranAfterError·트랜잭션 상태가 사라졌다
 *   (docs/chromite/ai-agent.md "배치의 부분 실패" 자르기)
 * - 2026-11-15 옛 도구 ID·인수 이름을 맨 먼저 지금 도구·인수로 바꿈({@code AIToolCatalog.resolveCall}). 분류·정책·확인·감사는 지금 도구로 하고,
 *   감사 기록에 부른 옛 ID({@code calledAs})와 합친 도구의 작업({@code operation})을 남김 (docs/chromite/ai-agent.md "별칭")
 * - 2026-11-15 읽기 전용 연결 검사가 호출마다 쓰는 대상({@link AIToolWritesClassifier})을 봄: 합친 백업 도구의 덤프는 이 컴퓨터의 파일만 쓴다
 * - 2026-12-04 옛 도구 ID·인수 이름 바꾸기와 감사 기록의 {@code calledAs}를 지움(26.2.0): 옛 ID는 "Unknown tool"(INVALID), 옛 인수 이름은
 *   도구의 인수가 아니다 (docs/chromite/ai-agent.md "별칭")
 * - 2026-12-14 연결하지 않은 연결에서 데이터 소스 없이 정한 분류를 연결한 뒤 다시 정하고, 올라가면 정책·확인을 다시 지남(앱 변경 339).
 *   {@code runLibraryQuery}·{@code getActualPlan}이 READ(자동 실행)로 판정된 뒤 도구 안에서 연결해 시퀀스를 진행하는 문장을 묻지 않고
 *   실행했다 (docs/chromite/ai-agent.md "권한 분류를 정하는 때")
 * - 2026-12-15 정한 분류를 결과({@link AIToolCallResult#access})에 담고, 분류를 정하기 전에 거절된 호출(모르는 도구·연결, 빠진 인수,
 *   분류기의 거절, 연결한 뒤 다시 분류하다 거절된 호출 포함)은 결과와 감사 기록에 분류가 없다. 전에는 도구의 정적 분류(모르는 도구는
 *   READ)나 데이터 소스 없이 정한 분류를 기록했다 (앱 변경 345, docs/chromite/ai-agent.md "분류 배지")
 * - 2026-12-21 도구 결과를 엄격한 JSON으로({@link #toStrictJson}): 계획 노드의 NaN 비용·행 수가 맨 {@code NaN}으로 나가 결과가 JSON이 아니었다.
 *   {@link #describe}가 JVM이 만든 프로그래밍 오류의 글("Cannot invoke … because … is null")과 원인의 {@code toString()}뿐인 감싼 예외의 글을
 *   뺌 (결함 648, docs/chromite/ai-agent.md "도구 결과의 JSON과 오류 글")
 * - 2026-12-21 실행기가 만들거나 다시 쓰는 결과 글(오류 결과와 그에 붙인 도구의 결과, Commit/Roll back 답을 붙인 결과, 잘라 낸 결과)을 도구와
 *   같은 설정의 Gson 하나({@code RESULT_GSON})로 씀. 기본 Gson이 null 멤버(행의 null 값 포함)를 빼고 {@code ' < > & =}를 유니코드
 *   이스케이프로 바꿨다 (결함 649, docs/chromite/ai-agent.md "도구 결과의 JSON과 오류 글")
 * - 2026-12-21 1 MB를 넘는 결과의 자르기({@link #fit})가 값을 바꾸지 않음: 남는 값은 그대로이고 글은 문자 경계에서 잘라 몇 자를 남겼는지
 *   적고, 목록은 앞 항목을 남기고 나머지를 통째로 빼고, 표의 {@code columns}는 줄이지 않는다. 성공 결과와 Commit/Roll back 답을 붙인 결과도
 *   같은 규칙으로 자른다. 전에는 잘린 값이 JSON 글의 앞부분을 담은 문자열이 되어 null이 {@code "n"}, 수가 {@code ""}가 됐고 {@code columns}가
 *   행보다 짧아졌으며, 성공 결과는 1 MB를 넘는 {@code truncatedText} 조각이었다 (결함 650, docs/chromite/ai-agent.md "결과 자르기")
 * - 2026-12-21 도구 자신의 결과 한도({@link #MAX_TOOL_RESULT_CHARS}): 실행기가 덧붙이는 트랜잭션 답의 자리를 뺀 크기다. 행을 크기로 나누는
 *   도구의 한 쪽이 이 안에 들어가 실행기의 자르기에 닿지 않는다 (결함 651, docs/chromite/ai-agent.md "결과 자르기")
 * - 2026-12-21 글을 자르는 곳을 {@link AITextUtils#characterEnd}로 정함(같은 규칙을 모든 도구가 씀) (결함 653,
 *   docs/chromite/ai-agent.md "두 반쪽 문자를 가르지 않는 자르기")
 * - 2026-12-24 오류 글의 비밀번호를 가림({@link AISecretMask}): 연결 실패의 글이 연결 URL을 그대로 담아, URL에 적은 비밀번호가 AI 제공자와 감사
 *   기록으로 갔다 (작업 703, docs/chromite/ai-agent.md "저장된 비밀번호 가리기")
 * - 2026-12-26 쓰기 전에 연결 이름을 입력하게 하는 연결 유형의 DB 쓰기는 확인 요청이 이름을 입력하게 함. 한 호출에 한 번
 *   (작업 721, docs/chromite/ai-agent.md "운영 연결")
 * - 2026-12-26 연결 유형의 쓰기 허용 시간 밖이면 DB를 바꾸는 도구를 읽기 전용 연결처럼 정책보다 먼저 거절({@link #getWriteHoursRefusal}), 질문이 열려 있는
 *   동안 시간이 끝났으면 답을 받은 뒤에도 거절. 커밋·롤백만 하는 도구는 막지 않음 (작업 722,
 *   docs/chromite/production-protection.md "쓰기 허용 시간")
 * - 2026-12-26 묻는 동안 미리 보기가 달라졌으면 실행하지 않음, 판단에 쓴 바깥 자료({@link AIToolCallContext#getJudgedSource})를 연결한 뒤의 문맥에
 *   넘김. {@code DROP TABLE public.t}를 묻고 {@code s1.t}를 지울 수 있었다 (작업 743, docs/chromite/ai-agent.md "물은 것과 실행하는 것")
 * - 2026-12-26 회사 정책으로 읽기 전용인 연결은 정책을 말하는 글로 거절 (작업 738, docs/chromite/company-policy.md)
 * - 2026-12-26 호출이 연결 인수 밖에서 정하는 연결({@link AIToolOtherConnections})에도 회사 정책의 상한을 적용 (작업 739,
 *   docs/chromite/company-policy.md "도구 권한의 상한")
 * - 2026-12-27 글이 없는 오류를 말로 적음({@link #describe}, {@link #getMessage}): 드라이버가 글 없이 던진 오류가 모델에 클래스 이름("DBException")만
 *   갔다 (작업 773, docs/chromite/ai-agent.md "드라이버가 구현하지 않은 메타데이터")
 * - 2026-12-27 UPDATE·DELETE 하나를 실행하는 호출({@link AIToolRowChange.Provider})의 질문에 바뀔 행과 되돌리기 스크립트를 넘기고, 저장한
 *   파일의 이름과 행 수를 결과와 감사 기록에 담음. 실행하지 않은 호출의 스크립트는 지움 (작업 767, docs/chromite/undo-script.md "Chromite Agent")
 * - 2026-12-27 결과와 오류에 든 문장의 비밀번호를 여기서 한 번 가림: 쿼리 기록·쿼리 창·세션·루틴의 문장이 그대로 AI 제공자로 갔다. 가린 글을 받은
 *   모델이 {@code ***}를 비밀번호로 적은 쓰기 호출은 거절함 (결함 811, docs/chromite/ai-agent.md "문장에 적힌 비밀번호 가리기")
 * - 2026-12-27 앱의 디버그 로그에 적는 도구의 오류도 가림: 서버가 문장의 비밀번호를 인용하면 그대로 남았다 (결함 813)
 * - 2026-12-27 {@link #isRunning}: 쿼리 기록이 도구가 실행한 문장을 감사 기록과 두 번 남기지 않게 (작업 810,
 *   docs/chromite/swing-sql-editor-plus.md "쿼리 창 밖의 변경")
 * - 2026-12-28 실패하면 사용자의 열린 트랜잭션이 취소될 수 있는 호출({@link AIToolTransactionRisk})은 허용 규칙이어도 물음 (작업 1010,
 *   docs/chromite/ai-agent.md "공유 세션에서 실패한 문장")
 * - 2026-12-29 부른 코드가 열린 트랜잭션을 커밋할 수 있는 호출은 허용 규칙이어도 묻고, 답할 화면이 없으면 먼저 끝내라고 말함 (작업 1208,
 *   docs/chromite/ai-agent.md "열린 트랜잭션을 커밋할 수 있는 호출")
 * - 2026-12-29 호출이 읽는 다른 연결의 규칙도 봄 (작업 1231,
 *   docs/chromite/ai-agent.md "둘째 연결의 규칙")
 * - 2026-12-29 질문에 호출이 데이터베이스를 바꾸는지를 넘김 (작업 1265,
 *   docs/chromite/ai-agent.md "질문의 제목")
 * - 2026-12-29 디버그 로그에 적는 도구의 오류에 드라이버가 넣은 문장이 없음 (작업 1317,
 *   docs/chromite/support-tools.md "오류에 실린 문장")
 * - 2026-12-29 도구에 없는 인수를 거절함({@link #checkArguments}). 무시하면 기본값으로 실행된다 (작업 1080,
 *   docs/chromite/ai-agent.md "모르는 인수")
 */
public final class AIToolExecutor {

    private static final ThreadLocal<Boolean> running = new ThreadLocal<>();
    private static final Log log = Log.getLog(AIToolExecutor.class);
    // Writes every result text the executor makes or writes again (a strict-JSON rewrite, an error result, a result with the
    // transaction answer, a cut result, and the sizes the cut measures) as the tools write theirs (AgentJson): no HTML
    // escaping, null members kept. Another writer here changed the tools' texts and dropped their null members.
    private static final Gson RESULT_GSON = new GsonBuilder().disableHtmlEscaping().serializeNulls().create();

    /**
     * Upper bound of a result text; tools cap their own output earlier and report what they cut.
     */
    public static final int MAX_RESULT_CHARS = 1024 * 1024;
    /**
     * Upper bound of a tool's own result text: {@link #MAX_RESULT_CHARS} less the room of what the executor adds to it, the
     * Commit / Roll back answer ({@link #withResolution}, at most 234 characters) and the undo script ({@link #addUndoScript},
     * at most 160 characters). A result within it is never cut ({@link #fit}), so a tool that pages its rows by size keeps
     * every row and value it counts.
     */
    public static final int MAX_TOOL_RESULT_CHARS = MAX_RESULT_CHARS - 512;
    // Smallest room in which the first item of a list that does not fit (a statement's entry, a result set, a row) is still
    // worth keeping shortened
    private static final int MIN_SHORTENED_PART = 200;
    // Room of a cut result kept for its note about the cut
    private static final int CUT_NOTE_ROOM = 2000;
    // Member of a cut result that names every part shortened or left out
    private static final String RESULT_CUT = "cut"; //$NON-NLS-1$
    // A table's members (AgentJson): the column list stays whole while rows are shortened
    private static final String TABLE_COLUMNS = "columns"; //$NON-NLS-1$
    private static final String TABLE_ROWS = "rows"; //$NON-NLS-1$

    /**
     * Result member describing a Commit / Roll back answer carried out before the tool ran:
     * {@code {"action": "COMMITTED"|"ROLLED_BACK", "count": n, "note": "..."}}.
     */
    public static final String RESULT_TRANSACTIONS_BEFORE_CALL = "transactionsBeforeCall"; //$NON-NLS-1$

    // Member of a result and an audit record: {"saved": true, "file": "...", "rows": n}
    private static final String UNDO_SCRIPT = "undoScript"; //$NON-NLS-1$

    private AIToolExecutor() {
    }

    /**
     * Runs a tool through the policy.
     *
     * @param toolId      function ID or full ID ({@code db_<id>})
     * @param arguments   tool arguments as decoded from JSON
     * @param chatContext the chat's function context (current connection, prompt), or null for MCP
     */
    @NotNull
    public static AIToolCallResult execute(
        @NotNull DBRProgressMonitor monitor,
        @NotNull AIToolClient client,
        @NotNull String toolId,
        @NotNull Map<String, Object> arguments,
        @Nullable AIFunctionContext chatContext
    ) {
        return execute(monitor, client, toolId, arguments, chatContext, null);
    }

    /**
     * Runs a tool through the policy and passes the tool's progress texts to a listener.
     *
     * @param progressListener receives {@link AIToolCallContext#reportProgress} texts, also from another thread than the tool's
     *                         and just after the call ended, or null
     */
    @NotNull
    public static AIToolCallResult execute(
        @NotNull DBRProgressMonitor monitor,
        @NotNull AIToolClient client,
        @NotNull String toolId,
        @NotNull Map<String, Object> arguments,
        @Nullable AIFunctionContext chatContext,
        @Nullable Consumer<String> progressListener
    ) {
        boolean nested = isRunning();
        running.set(Boolean.TRUE);
        try {
            return run(monitor, client, toolId, arguments, chatContext, progressListener);
        } finally {
            if (!nested) {
                running.remove();
            }
        }
    }

    /**
     * Whether an agent tool runs on this thread: what it does is in the audit log.
     */
    public static boolean isRunning() {
        return running.get() != null;
    }

    @NotNull
    private static AIToolCallResult run(
        @NotNull DBRProgressMonitor monitor,
        @NotNull AIToolClient client,
        @NotNull String toolId,
        @NotNull Map<String, Object> arguments,
        @Nullable AIFunctionContext chatContext,
        @Nullable Consumer<String> progressListener
    ) {
        long start = System.currentTimeMillis();
        Map<String, Object> args = new LinkedHashMap<>(arguments);
        // A removed tool and a former id of a renamed or merged one (accepted until 26.1.x) are unknown tools alike
        AIFunctionDescriptor tool = AIToolCatalog.getTool(toolId);
        if (tool == null) {
            return finish(Audit.of(client, toolId, null), null, null, args, null, AIToolOutcome.INVALID, start,
                "Unknown tool '" + toolId + "'", null, null);
        }
        Audit audit = Audit.of(client, tool.getId(), operationOf(tool, args));
        DBPDataSourceContainer connection = null;
        // The decided class; null when the call is refused before its classifier decided (connection, arguments, the
        // classifier's own refusal, also when it decides again after connecting), so that no class is reported for it
        AIToolAccess access = null;
        AIToolDecision decision = null;
        AIToolWrites writes = AIToolWrites.NONE;
        // What the user's answer to a transaction question did before the call (null when there was no such question)
        Resolution resolution = null;
        // The user typed the connection's name for this call: a second question of the call does not ask for it again
        boolean nameTyped = false;
        AIToolCallContext context = null;
        try {
            connection = resolveConnection(tool, args, chatContext);
            checkArguments(tool, args);
            context = new AIToolCallContext(monitor, chatContext, tool, client, connection, progressListener);
            AIFunction instance = tool.getInstance();
            // The class the policy decided without the connection's data source; the call never runs above it
            AIToolAccess decidedWithout = null;
            // What the user allowed in the last question; null when the call was not asked about or has no preview
            String allowedPreview = null;
            while (true) {
                AIToolAccess callAccess = tool.getAccess();
                if (instance instanceof AIToolAccessClassifier classifier) {
                    try {
                        callAccess = callAccess.max(classifier.classify(context, args));
                    } catch (Exception e) {
                        if (decidedWithout != null) {
                            // The class decided without the data source was provisional; the one the call would run under
                            // ended in this refusal, so the call has no decided class, as with a refusal on the first pass
                            access = null;
                        }
                        throw e;
                    }
                }
                if (decidedWithout != null && callAccess.ordinal() <= decidedWithout.ordinal()) {
                    // Decided again with the data source and not higher: the decision stands, the user is not asked again
                    break;
                }
                access = callAccess;
                if (access.isWrite() && args.values().stream().anyMatch(
                    value -> value instanceof String text && AISecretMask.hasPlaceholder(text))) {
                    throw new AIToolArgumentException("The text has *** in the place of a password or key that Chromite hides from you. " +
                        "Nothing was run or changed: *** would replace the real one. Leave that statement to the user, or open it with " +
                        "openInEditor so that the user fills in the password");
                }
                writes = instance instanceof AIToolWritesClassifier writesClassifier
                    ? writesClassifier.classifyWrites(context, args)
                    : tool.getWrites();
                if (access.isWrite() && writes == AIToolWrites.DATABASE &&
                    connection != null && connection.isConnectionReadOnly()
                ) {
                    String policyRefusal = DBPCompanyPolicy.getReadOnlyRefusal(connection);
                    return finish(audit, access, connection, args, null, AIToolOutcome.READ_ONLY, start, policyRefusal != null ? policyRefusal
                        : "Connection '" + connection.getName() + "' is read-only; this tool changes the database", null);
                }
                String hoursRefusal = getWriteHoursRefusal(connection, tool, access, writes);
                if (hoursRefusal != null) {
                    return finish(audit, access, connection, args, null, AIToolOutcome.READ_ONLY, start, hoursRefusal, null, resolution);
                }
                decision = AIToolPolicy.getInstance().resolve(connection, tool, access, writes);
                if (instance instanceof AIToolOtherConnections others) {
                    for (DBPDataSourceContainer other : others.getOtherConnections(context, args)) {
                        if (other != connection) {
                            decision = AIToolPolicy.limitByCompany(
                                AIToolPolicy.getInstance().limitByOther(decision, other, tool), other, tool.getId(), access);
                        }
                    }
                }
                if (decision.permission() == AIToolPermission.BLOCKED) {
                    return finish(audit, access, connection, args, decision, AIToolOutcome.BLOCKED, start,
                        "Blocked by the tool policy: " + decision.reason(), null);
                }
                // Transaction safety (user rule): a call that would end an uncommitted transaction always asks
                List<AIPendingTransaction> pending = instance instanceof AIToolTransactionGuard guard
                    ? guard.findPendingTransactions(context, args)
                    : List.of();
                // Every time, also after "always allow": an open transaction is not the rule's to risk
                AIToolTransactionRisk.Risk transactionRisk = pending.isEmpty() && access.isWrite() && writes == AIToolWrites.DATABASE
                    && instance instanceof AIToolTransactionRisk risk ? risk.findTransactionRisk(context, args) : null;
                if (!pending.isEmpty() || transactionRisk != null || decision.permission() == AIToolPermission.CONFIRM) {
                    boolean typeName = !nameTyped && AIToolPolicy.isConnectionNameRequired(connection, tool, access, writes);
                    Confirmation confirmation = confirm(monitor, context, tool, access, writes, connection, args, decision, instance,
                        pending, transactionRisk, typeName);
                    if (confirmation.denial() != null) {
                        return finish(audit, access, connection, args, decision, AIToolOutcome.DENIED, start,
                            confirmation.denial(), null, resolution);
                    }
                    nameTyped |= typeName;
                    allowedPreview = confirmation.preview();
                    if (confirmation.resolved() != null) {
                        resolution = new Resolution(confirmation.resolved(), pending.size());
                    }
                }
                if (!context.isDecidedWithoutDataSource() || monitor.isCanceled()) {
                    break;
                }
                // The classifier decided without the data source (the connection was not connected), where the SQL dialect and
                // the read-only check could not be asked: connect, as the tool would first, and decide again before it runs
                decidedWithout = access;
                connect(monitor, connection);
                Object judgedSource = context.getJudgedSource();
                context = new AIToolCallContext(monitor, chatContext, tool, client, connection, progressListener);
                context.setJudgedSource(judgedSource);
            }
            if (monitor.isCanceled()) {
                return finish(audit, access, connection, args, decision, AIToolOutcome.CANCELED,
                    start, "Canceled", null, resolution);
            }
            // The hours may have ended while the user was asked
            String hoursRefusal = getWriteHoursRefusal(connection, tool, access, writes);
            if (hoursRefusal != null) {
                return finish(audit, access, connection, args, decision, AIToolOutcome.READ_ONLY, start, hoursRefusal, null, resolution);
            }
            // Tools that generate what they run from the database or a query window do it again when they run. Not for a call
            // shown before its connection was connected: those previews are the arguments, and gain comments with the dialect
            if (allowedPreview != null && decidedWithout == null && instance instanceof AIToolPreviewProvider provider
                && !allowedPreview.equals(provider.getPreview(context, args))) {
                throw new AIToolArgumentException("What this call would do changed while the user was asked: it is no longer what " +
                    "the user allowed, so nothing was run. Call the tool again to show the user the current one");
            }
            AIFunctionResult result = instance.callFunction(context, args);
            String text = toStrictJson(String.valueOf(result.getValue()));
            if (result.getException() != null) {
                // A failure after the tool had done something: the exception is the error, the value what the tool did
                return finish(audit, access, connection, args, decision, AIToolOutcome.ERROR,
                    start, describe(result.getException()), text, resolution, getUndoScript(context));
            }
            return finish(audit, access, connection, args, decision, AIToolOutcome.SUCCESS,
                start, null, text, resolution, getUndoScript(context));
        } catch (AIToolArgumentException e) {
            return finish(audit, access, connection, args, decision, AIToolOutcome.INVALID,
                start, e.getMessage(), null, resolution, getUndoScript(context));
        } catch (Throwable e) {
            if (monitor.isCanceled()) {
                return finish(audit, access, connection, args, decision, AIToolOutcome.CANCELED,
                    start, "Canceled", null, resolution, getUndoScript(context));
            }
            log.debug("AI tool " + tool.getId() + " failed\n" + AISecretMask.maskError(getStackTrace(e), getTexts(args)));
            return finish(audit, access, connection, args, decision, AIToolOutcome.ERROR,
                start, describe(e), null, resolution, getUndoScript(context));
        } finally {
            if (context != null && context.getRowChange() != null) {
                context.getRowChange().end();
            }
        }
    }

    @Nullable
    private static AIToolRowChange.Outcome getUndoScript(@Nullable AIToolCallContext context) {
        return context == null || context.getRowChange() == null ? null : context.getRowChange().getOutcome();
    }

    /**
     * Adds that a script was saved, its file name and the number of its rows: all that the model and the audit log get of it.
     */
    static void addUndoScript(@NotNull JsonObject json, @Nullable AIToolRowChange.Outcome undoScript) {
        if (undoScript == null || undoScript.file() == null) {
            return;
        }
        JsonObject script = new JsonObject();
        script.addProperty("saved", true);
        script.addProperty("file", undoScript.file());
        script.addProperty("rows", undoScript.rows());
        json.add(UNDO_SCRIPT, script);
    }

    @NotNull
    private static AIToolCallResult withUndoScript(@NotNull AIToolCallResult result) {
        if (result.undoScript() == null || result.undoScript().file() == null) {
            return result;
        }
        JsonObject json = asObject(result.text());
        addUndoScript(json, result.undoScript());
        return new AIToolCallResult(result.outcome(), result.access(), RESULT_GSON.toJson(json), result.undoScript());
    }

    /**
     * What tells the model that a call would write to the database outside the write hours of the connection's type, or null.
     * Never for the tools that only commit or roll back.
     */
    @Nullable
    private static String getWriteHoursRefusal(
        @Nullable DBPDataSourceContainer connection,
        @NotNull AIFunctionDescriptor tool,
        @NotNull AIToolAccess access,
        @NotNull AIToolWrites writes
    ) {
        if (connection == null || !access.isWrite() || writes != AIToolWrites.DATABASE || tool.isAlwaysConfirmed()) {
            return null;
        }
        DBPWriteHours hours = DBPWriteHours.getClosed(connection);
        return hours == null ? null : "Connection '" + connection.getName() + "' allows writes only between " + hours.start() + " and " +
            hours.end() + " (local time of the user's computer, now " + LocalTime.now().truncatedTo(ChronoUnit.MINUTES) +
            "); this tool changes the database";
    }

    /**
     * The user's answer to a transaction question, already carried out before the tool ran.
     *
     * @param answer {@link AIToolConfirmationAnswer#COMMIT} or {@link AIToolConfirmationAnswer#ROLLBACK}
     * @param count  number of uncommitted transactions the answer ended
     */
    private record Resolution(@NotNull AIToolConfirmationAnswer answer, int count) {
        /** {@code COMMITTED} or {@code ROLLED_BACK}, as the result and the audit log name it. */
        @NotNull
        String action() {
            return answer == AIToolConfirmationAnswer.COMMIT ? "COMMITTED" : "ROLLED_BACK"; //$NON-NLS-1$ //$NON-NLS-2$
        }
    }

    /**
     * Adds what happened to the uncommitted transactions before the call to the result
     * ({@value #RESULT_TRANSACTIONS_BEFORE_CALL}). The tool runs after a Commit or Roll back answer (phase 1 contract), so
     * without this a "Roll back" answer to {@code commitTransaction} returned the same status as a commit: the model could
     * report a commit and the chat card only said "done".
     */
    @NotNull
    private static AIToolCallResult withResolution(@NotNull AIToolCallResult result, @Nullable Resolution resolution) {
        if (resolution == null) {
            return result;
        }
        JsonObject note = new JsonObject();
        boolean commit = resolution.answer() == AIToolConfirmationAnswer.COMMIT;
        note.addProperty("action", resolution.action());
        note.addProperty("count", resolution.count());
        note.addProperty("note", "Before this call the user chose " + (commit ? "Commit" : "Roll back") + ": " +
            resolution.count() + " uncommitted transaction(s) were " + (commit ? "committed" : "rolled back") +
            ". The rest of this result is what the tool did afterwards.");
        JsonObject json = asObject(result.text());
        json.add(RESULT_TRANSACTIONS_BEFORE_CALL, note);
        return new AIToolCallResult(result.outcome(), result.access(), RESULT_GSON.toJson(json), result.undoScript());
    }

    // A result text as a JSON object to add members to: a text that is not a JSON object becomes its member "result"
    @NotNull
    private static JsonObject asObject(@NotNull String text) {
        JsonObject json;
        try {
            JsonElement parsed = JsonParser.parseString(text);
            if (parsed.isJsonObject()) {
                json = parsed.getAsJsonObject();
            } else {
                json = new JsonObject();
                json.add("result", parsed);
            }
        } catch (RuntimeException e) {
            json = new JsonObject();
            json.addProperty("result", text);
        }
        return json;
    }

    /**
     * A tool's result text as strict JSON (RFC 8259), whatever the tool wrote. The tools build their results as Gson trees,
     * and Gson writes a tree leniently: a number that is not finite (a plan node's NaN cost or row count, a NaN computed
     * from the database's figures) comes out as a bare {@code NaN}, {@code Infinity} or {@code -Infinity}, which is not
     * JSON, and the model, an MCP client or anything that parses the result reads a broken text. Such a text is read
     * leniently, which reads those bare words as the strings {@code "NaN"}, {@code "Infinity"}, {@code "-Infinity"} (the
     * form the tools already give a NaN or infinite database value, {@code AgentJson}), and written again; nothing else
     * changes value. A text that is strict JSON already is returned as it is, byte for byte, and so is a text that is not
     * a JSON object or array (plain text; the paths after the call treat it as text).
     */
    @NotNull
    static String toStrictJson(@NotNull String text) {
        if (isStrictJson(text)) {
            return text;
        }
        JsonElement parsed;
        try {
            parsed = JsonParser.parseString(text);
        } catch (RuntimeException e) {
            return text;
        }
        return parsed.isJsonObject() || parsed.isJsonArray() ? RESULT_GSON.toJson(parsed) : text;
    }

    private static boolean isStrictJson(@NotNull String text) {
        try (JsonReader reader = new JsonReader(new StringReader(text))) {
            reader.setStrictness(Strictness.STRICT);
            reader.skipValue();
            return reader.peek() == JsonToken.END_DOCUMENT;
        } catch (IOException | RuntimeException e) {
            return false;
        }
    }

    /**
     * Error text of an exception chain: the messages, outermost first, joined with {@code " | "}. The model reads it, and
     * the chat card and the audit log show it, so it holds no JVM internals, as the app's error windows (ui.swing
     * {@code ErrorText}):
     * <ul>
     *     <li>The message of a programming error ({@link #isInternalError}) is the JVM's description of code ("Cannot
     *     invoke "java.util.Map.get(Object)" because "this.attributes" is null"), not of the problem: it is left out, and
     *     the messages around it stay (a plan error says "The execution plan has a node that can't be read").</li>
     *     <li>A wrapper whose message is its cause's {@code toString()} ({@code Throwable(Throwable)}) adds only the cause's
     *     class name: it is left out, and the cause's own message is read.</li>
     *     <li>Without any message left: "Unexpected internal error" when a programming error is in the chain, otherwise what
     *     the innermost error is ({@link #describeKind}): drivers throw errors without a message, and the wrapper's class name
     *     alone ("DBException") told the model nothing.</li>
     * </ul>
     */
    @NotNull
    public static String describe(@NotNull Throwable error) {
        StringBuilder text = new StringBuilder();
        boolean internal = false;
        Throwable innermost = error;
        for (Throwable e = error; e != null && text.length() < 4000; e = e.getCause() == e ? null : e.getCause()) {
            innermost = e;
            if (isInternalError(e)) {
                internal = true;
                continue;
            }
            String message = e.getMessage();
            if (CommonUtils.isEmpty(message) || text.indexOf(message) >= 0 ||
                e.getCause() != null && message.equals(e.getCause().toString())
            ) {
                continue;
            }
            if (!text.isEmpty()) {
                text.append(" | ");
            }
            text.append(message);
        }
        if (!text.isEmpty()) {
            return text.toString();
        }
        return internal ? "Unexpected internal error" : describeKind(innermost);
    }

    /**
     * An error without a message in words: a call the driver does not implement (a driver older than the JDBC method throws
     * {@code AbstractMethodError}), otherwise its class and, for a driver's error, its SQL state and code.
     */
    @NotNull
    private static String describeKind(@NotNull Throwable error) {
        if (error instanceof SQLFeatureNotSupportedException || error instanceof AbstractMethodError) {
            return "The database driver does not support this operation";
        }
        String text = error.getClass().getSimpleName() + " without a message";
        return error instanceof SQLException e
            ? text + " (SQL state " + e.getSQLState() + ", error code " + e.getErrorCode() + ")" : text;
    }

    /**
     * The error's own message, or {@link #describe} when it has none: for a result that names the error of one statement.
     */
    @NotNull
    public static String getMessage(@NotNull Throwable error) {
        return CommonUtils.isEmpty(error.getMessage()) ? describe(error) : error.getMessage();
    }

    /**
     * Programming errors whose JVM-made messages describe code, not the problem (the same kinds as ui.swing
     * {@code ErrorText}).
     */
    private static boolean isInternalError(@NotNull Throwable error) {
        return error instanceof NullPointerException || error instanceof ClassCastException
            || error instanceof IndexOutOfBoundsException || error instanceof ArrayStoreException;
    }

    @Nullable
    private static DBPDataSourceContainer resolveConnection(
        @NotNull AIFunctionDescriptor tool,
        @NotNull Map<String, Object> args,
        @Nullable AIFunctionContext chatContext
    ) throws AIToolArgumentException {
        if (tool.getParameter(AIToolConnections.PARAM_CONNECTION) == null) {
            return null;
        }
        String name = CommonUtils.toString(args.get(AIToolConnections.PARAM_CONNECTION), null);
        if (CommonUtils.isEmptyTrimmed(name)) {
            AIDatabaseContext databaseContext = chatContext == null ? null : chatContext.getContext();
            if (databaseContext != null) {
                DBPDataSourceContainer container = databaseContext.getExecutionContext().getDataSource().getContainer();
                args.put(AIToolConnections.PARAM_CONNECTION, container.getId());
                return container;
            }
            AIFunctionParameter parameter = tool.getParameter(AIToolConnections.PARAM_CONNECTION);
            if (parameter != null && parameter.isRequired()) {
                throw new AIToolArgumentException("Argument 'connection' is required (connection ID or name, see listConnections)");
            }
            return null;
        }
        return AIToolConnections.find(name);
    }

    /**
     * Connects the call's connection as the tools do before their work: a connection the call names (or the chat's current
     * one), whose classifier needed its data source.
     */
    private static void connect(@NotNull DBRProgressMonitor monitor, @NotNull DBPDataSourceContainer connection) throws DBException {
        if (!connection.isConnected()) {
            connection.connect(monitor, true, true);
        }
        if (connection.getDataSource() == null) {
            throw new DBException("Connection '" + connection.getName() + "' is not available");
        }
    }

    /**
     * An argument that the tool does not have is refused, not ignored: the call would run with a default in its place.
     */
    private static void checkArguments(@NotNull AIFunctionDescriptor tool, @NotNull Map<String, Object> args)
        throws AIToolArgumentException {
        for (Map.Entry<String, Object> argument : args.entrySet()) {
            if (argument.getValue() != null && tool.getParameter(argument.getKey()) == null) {
                List<String> names = Arrays.stream(tool.getParameters()).map(AIFunctionParameter::getName).toList();
                String name = argument.getKey().toLowerCase(Locale.ROOT);
                String similar = name.isEmpty() ? null : names.stream()
                    .filter(n -> n.toLowerCase(Locale.ROOT).contains(name) || name.contains(n.toLowerCase(Locale.ROOT)))
                    .findFirst().orElse(null);
                throw new AIToolArgumentException("Tool '" + tool.getId() + "' has no argument '" + argument.getKey() + "'" +
                    (similar == null ? "." : ". Did you mean '" + similar + "'?") +
                    (names.isEmpty() ? " It takes none" : " Its arguments: " + String.join(", ", names)));
            }
        }
        for (AIFunctionParameter parameter : tool.getParameters()) {
            if (parameter.isRequired() && CommonUtils.isEmptyTrimmed(CommonUtils.toString(args.get(parameter.getName()), null))) {
                throw new AIToolArgumentException("Argument '" + parameter.getName() + "' is required");
            }
        }
    }

    /**
     * Answer of {@link #confirm}.
     *
     * @param denial   why the call does not run, or null when it runs
     * @param resolved COMMIT or ROLLBACK when the pending transactions were ended as the user answered, otherwise null
     * @param preview  what the user was shown, or null
     */
    private record Confirmation(@Nullable String denial, @Nullable AIToolConfirmationAnswer resolved, @Nullable String preview) {
    }

    @NotNull
    private static Confirmation confirm(
        @NotNull DBRProgressMonitor monitor,
        @NotNull AIToolCallContext context,
        @NotNull AIFunctionDescriptor tool,
        @NotNull AIToolAccess access,
        @NotNull AIToolWrites writes,
        @Nullable DBPDataSourceContainer connection,
        @NotNull Map<String, Object> args,
        @NotNull AIToolDecision decision,
        @NotNull AIFunction instance,
        @NotNull List<AIPendingTransaction> pending,
        @Nullable AIToolTransactionRisk.Risk transactionRisk,
        boolean typeName
    ) throws DBException {
        boolean onlyRiskAsks = pending.isEmpty() && transactionRisk != null && decision.permission() != AIToolPermission.CONFIRM;
        String reason = !pending.isEmpty()
            ? "the call would end " + pending.size() + " uncommitted transaction(s): commit, roll back or cancel"
            : onlyRiskAsks ? transactionRisk.getReason()
            : decision.reason();
        AIToolConfirmationHandler handler = AIAgentServices.getConfirmationHandler();
        if (handler == null) {
            return new Confirmation("Denied: this call needs the user's confirmation (" + reason +
                ") and no confirmation UI is available" + (onlyRiskAsks
                ? ". It runs without a question while no transaction is open: commit or roll back the open one first" : ""), null, null);
        }
        String preview = null;
        AIToolPreviewProvider.Kind previewKind = AIToolPreviewProvider.Kind.RUN;
        if (instance instanceof AIToolPreviewProvider provider) {
            preview = provider.getPreview(context, args);
            previewKind = provider.getPreviewKind(context);
        }
        AIToolRowChange rowChange = pending.isEmpty() && instance instanceof AIToolRowChange.Provider provider
            ? provider.getRowChange(context, args) : null;
        context.setRowChange(rowChange);
        AIToolConfirmationRequest request = new AIToolConfirmationRequest(
            context.getClient(),
            tool.getId(),
            tool.getName(),
            access,
            access.isWrite() && writes == AIToolWrites.DATABASE,
            connection,
            AIToolAuditLog.maskSecrets(args),
            preview,
            previewKind,
            reason,
            List.copyOf(pending),
            typeName,
            transactionRisk,
            rowChange,
            decision.other()
        );
        AIToolConfirmationAnswer answer = handler.confirm(monitor, request);
        if (pending.isEmpty()) {
            String denial = answer == AIToolConfirmationAnswer.ALLOW ? null
                : rowChange != null && rowChange.isNotSent() ? "Not run: the user allowed the call, but the database did not answer " +
                    "the cancel of the row count for the question, so the statement was not sent"
                : "Denied by the user";
            return new Confirmation(denial, null, preview);
        }
        boolean canCommit = pending.stream().allMatch(AIPendingTransaction::canCommit);
        if (answer == AIToolConfirmationAnswer.ROLLBACK || answer == AIToolConfirmationAnswer.COMMIT && canCommit) {
            ((AIToolTransactionGuard) instance).resolvePendingTransactions(context, args, answer);
            return new Confirmation(null, answer, preview);
        }
        // ALLOW is not an answer to a transaction question: never commit or roll back silently
        return new Confirmation("Canceled by the user (uncommitted transaction left as it is)", null, null);
    }

    /**
     * Who called which tool, as the audit log records it.
     *
     * @param tool      the tool id
     * @param operation the operation of a merged tool's call ({@link AIFunctionDescriptor#getOperationParameter()}), or null
     */
    private record Audit(@NotNull AIToolClient client, @NotNull String tool, @Nullable String operation) {
        @NotNull
        static Audit of(@NotNull AIToolClient client, @NotNull String tool, @Nullable String operation) {
            return new Audit(client, tool, operation);
        }
    }

    @Nullable
    private static String operationOf(@NotNull AIFunctionDescriptor tool, @NotNull Map<String, Object> args) {
        String parameter = tool.getOperationParameter();
        Object value = parameter == null ? null : args.get(parameter);
        return value == null || String.valueOf(value).isBlank() ? null : String.valueOf(value).trim();
    }

    @NotNull
    private static AIToolCallResult finish(
        @NotNull Audit audit,
        @Nullable AIToolAccess access,
        @Nullable DBPDataSourceContainer connection,
        @NotNull Map<String, Object> args,
        @Nullable AIToolDecision decision,
        @NotNull AIToolOutcome outcome,
        long start,
        @Nullable String error,
        @Nullable String text
    ) {
        return finish(audit, access, connection, args, decision, outcome, start, error, text, null);
    }

    @NotNull
    private static AIToolCallResult finish(
        @NotNull Audit audit,
        @Nullable AIToolAccess access,
        @Nullable DBPDataSourceContainer connection,
        @NotNull Map<String, Object> args,
        @Nullable AIToolDecision decision,
        @NotNull AIToolOutcome outcome,
        long start,
        @Nullable String error,
        @Nullable String text,
        @Nullable Resolution resolution
    ) {
        return finish(audit, access, connection, args, decision, outcome, start, error, text, resolution, null);
    }

    /**
     * Audits the call and builds its result. A Commit / Roll back answer carried out before the call goes into both
     * ({@link #withResolution}): the audit log records the user's decision, not only the policy's. So does the undo script.
     *
     * @param access the decided class, or null when the call was refused before it was decided
     */
    @NotNull
    private static AIToolCallResult finish(
        @NotNull Audit audit,
        @Nullable AIToolAccess access,
        @Nullable DBPDataSourceContainer connection,
        @NotNull Map<String, Object> args,
        @Nullable AIToolDecision decision,
        @NotNull AIToolOutcome outcome,
        long start,
        @Nullable String error,
        @Nullable String text,
        @Nullable Resolution resolution,
        @Nullable AIToolRowChange.Outcome undoScript
    ) {
        long duration = System.currentTimeMillis() - start;
        String toolId = audit.tool();
        // A failed connect names the connection URL, which may hold a password the user typed into it, and a server quotes
        // the statement near the error
        String message = error == null ? null : AISecretMask.maskError(error, getTexts(args));
        String result = text == null ? null : maskResult(text);
        AIToolAuditLog.getInstance().append(AIToolAuditLog.newEntry(
            audit.client(), toolId, audit.operation(), access, connection, args, decision, outcome, duration, message,
            resolution == null ? null : resolution.action(), resolution == null ? 0 : resolution.count(), undoScript));
        if (outcome == AIToolOutcome.SUCCESS && result != null) {
            return fit(withResolution(withUndoScript(new AIToolCallResult(outcome, access, result, undoScript)), resolution));
        }
        JsonObject json = new JsonObject();
        json.addProperty("error", message == null ? outcome.name() : message);
        json.addProperty("outcome", outcome.name());
        json.addProperty("tool", toolId);
        if (decision != null) {
            json.addProperty("policy", decision.permission().name());
            json.addProperty("policyReason", decision.reason());
        }
        if (result != null) {
            addPartialResult(json, result);
        }
        return fit(withResolution(withUndoScript(new AIToolCallResult(outcome, access, RESULT_GSON.toJson(json), undoScript)), resolution));
    }

    @NotNull
    private static List<String> getTexts(@NotNull Map<String, Object> args) {
        return args.values().stream().filter(String.class::isInstance).map(String.class::cast).toList();
    }

    // As the log writes an exception, with the next ones of a SQLException: as text, so that it can be masked
    @NotNull
    private static String getStackTrace(@NotNull Throwable error) {
        StringWriter text = new StringWriter();
        PrintWriter writer = new PrintWriter(text);
        LoggedError.of(error).printStackTrace(writer);
        for (Throwable e = error; e != null; e = e.getCause() == e ? null : e.getCause()) {
            if (e instanceof SQLException sqlError) {
                for (SQLException next = sqlError.getNextException(); next != null; next = next.getNextException()) {
                    writer.println("Next: " + next.getMessage());
                }
            }
        }
        return text.toString();
    }

    /**
     * The result text with the credentials masked that the statements in it hold: every tool's result goes to the AI provider
     * or the MCP client through here. A result without one stays as the tool wrote it.
     */
    @NotNull
    private static String maskResult(@NotNull String text) {
        JsonElement parsed;
        try {
            parsed = JsonParser.parseString(text);
        } catch (RuntimeException e) {
            return AISecretMask.maskStatements(text);
        }
        String before = RESULT_GSON.toJson(parsed);
        String masked = RESULT_GSON.toJson(AISecretMask.maskJson(parsed));
        return masked.equals(before) ? text : masked;
    }

    /**
     * Adds what a failed tool did before or after its error (a JSON object: results, update counts, errors in order) to the
     * error result, so that the model and the chat card see the error and everything that ran with it.
     */
    private static void addPartialResult(@NotNull JsonObject json, @NotNull String text) {
        JsonElement parsed;
        try {
            parsed = JsonParser.parseString(text);
        } catch (RuntimeException e) {
            json.addProperty("result", text);
            return;
        }
        if (parsed.isJsonObject()) {
            for (Map.Entry<String, JsonElement> e : parsed.getAsJsonObject().entrySet()) {
                if (!json.has(e.getKey())) {
                    json.add(e.getKey(), e.getValue());
                }
            }
        } else {
            json.add("result", parsed);
        }
    }

    /**
     * Keeps a result within {@link #MAX_RESULT_CHARS}, a success or an error, with or without the transaction answer. A longer
     * result is read as JSON (a text that is not a JSON object becomes its member {@code result}) and its biggest members are
     * shortened ({@link #shorten}), so that the small members the model needs most (the error, the order of steps, what ran
     * after the error, the transaction state and answer) stay whole; {@code cut} names every part that was shortened
     * or left out. Cutting the text itself lost those members and turned the last values into others: a null became
     * {@code "n"}, a number a string, and a table's {@code columns} lost names its rows still had.
     */
    @NotNull
    private static AIToolCallResult fit(@NotNull AIToolCallResult result) {
        if (result.text().length() <= MAX_RESULT_CHARS) {
            return result;
        }
        JsonObject json = asObject(result.text());
        List<String> cut = new ArrayList<>();
        int budget = MAX_RESULT_CHARS - CUT_NOTE_ROOM;
        shortenMembers(json, budget, cut, "");
        // What can't be shortened (numbers, a table's columns) and still does not fit is left out whole, the biggest first
        while (length(json) > budget && !json.entrySet().isEmpty()) {
            String biggest = json.entrySet().stream()
                .max(Comparator.comparingInt((Map.Entry<String, JsonElement> e) -> length(e.getValue())))
                .orElseThrow().getKey();
            json.remove(biggest);
            cut.add(biggest + ": left out");
        }
        json.addProperty(RESULT_CUT, cutNote(cut));
        return new AIToolCallResult(result.outcome(), result.access(), RESULT_GSON.toJson(json), result.undoScript());
    }

    /**
     * The note about a cut, within {@link #CUT_NOTE_ROOM}: the parts are named until the room is used, then counted.
     */
    @NotNull
    private static String cutNote(@NotNull List<String> cut) {
        String head = "The result was longer than " + MAX_RESULT_CHARS + " characters, so it was shortened: ";
        String tail = ". A list keeps its first items and leaves out the rest whole; a cut text keeps its first characters. " +
            "Everything not named here is whole. Ask for fewer rows or columns to see the rest.";
        StringBuilder parts = new StringBuilder();
        int named = 0;
        for (String part : cut) {
            String next = (named == 0 ? "" : "; ") + part;
            String rest = named + 1 < cut.size() ? "; " + (cut.size() - named - 1) + " more parts shortened or left out" : "";
            // The member's name, quotes and separator are inside the room too
            if (length(new JsonPrimitive(head + parts + next + rest + tail)) > CUT_NOTE_ROOM - RESULT_CUT.length() - 4) {
                break;
            }
            parts.append(next);
            named++;
        }
        if (named < cut.size()) {
            parts.append(named == 0 ? "" : "; ").append(cut.size() - named).append(" more parts shortened or left out");
        }
        return head + parts + tail;
    }

    // Shortens the biggest members first until the object fits. Every member stays (a row keeps each of its columns), and the
    // column list of a table stays whole: its rows are shortened instead, and the table is left out whole if they can't be.
    private static void shortenMembers(@NotNull JsonObject object, int budget, @NotNull List<String> cut, @NotNull String path) {
        boolean table = object.has(TABLE_COLUMNS) && object.has(TABLE_ROWS);
        List<Map.Entry<String, JsonElement>> members = new ArrayList<>(object.entrySet());
        members.sort(Comparator.comparingInt((Map.Entry<String, JsonElement> e) -> length(e.getValue())).reversed());
        for (Map.Entry<String, JsonElement> member : members) {
            int size = length(object);
            if (size <= budget) {
                return;
            }
            if (table && member.getKey().equals(TABLE_COLUMNS)) {
                continue;
            }
            JsonElement value = member.getValue();
            int room = budget - (size - length(value));
            object.add(member.getKey(), shorten(value, room, cut, path + member.getKey()));
        }
    }

    /**
     * A value shortened to {@code budget} characters of JSON, without changing any value that stays:
     * <ul>
     *     <li>A text keeps its first characters (a character is not split) and {@code cut} says how many of how many.</li>
     *     <li>A number, a boolean and null never change.</li>
     *     <li>An object keeps every member and shortens the biggest ones ({@link #shortenMembers}).</li>
     *     <li>An array keeps its first items whole and leaves out the rest whole; the first item that does not fit is kept
     *     shortened only if it is an object (a statement's entry, a result set, a row of named values). A row of values
     *     ({@code rowFormat=arrays}) is never shortened: its values must stay in the places of their columns.</li>
     * </ul>
     * The value can stay over the budget when what it holds can't be shortened; the caller then leaves it out whole.
     */
    @NotNull
    private static JsonElement shorten(@NotNull JsonElement value, int budget, @NotNull List<String> cut, @NotNull String path) {
        if (length(value) <= budget) {
            return value;
        }
        if (value.isJsonObject()) {
            JsonObject copy = value.getAsJsonObject().deepCopy();
            shortenMembers(copy, budget, cut, path + ".");
            return copy;
        }
        if (value.isJsonArray()) {
            JsonArray source = value.getAsJsonArray();
            JsonArray kept = new JsonArray();
            // The list's own line comes before the lines of its shortened item
            int line = cut.size();
            int used = 2;
            for (JsonElement item : source) {
                int itemLength = length(item) + 1;
                if (used + itemLength <= budget) {
                    kept.add(item);
                    used += itemLength;
                    continue;
                }
                int rest = budget - used - 1;
                if (rest >= MIN_SHORTENED_PART && item.isJsonObject()) {
                    int mark = cut.size();
                    JsonElement shortened = shorten(item, rest, cut, path + "[" + kept.size() + "]");
                    if (length(shortened) <= rest) {
                        kept.add(shortened);
                    } else {
                        cut.subList(mark, cut.size()).clear();
                    }
                }
                break;
            }
            if (kept.size() < source.size()) {
                cut.add(line, path + ": first " + kept.size() + " of " + source.size() + " items kept");
            }
            return kept;
        }
        if (value.isJsonPrimitive() && value.getAsJsonPrimitive().isString()) {
            return cutText(value.getAsString(), budget, cut, path);
        }
        return value;
    }

    // The longest start of a text whose JSON (quotes and escapes included) fits the budget
    @NotNull
    private static JsonPrimitive cutText(@NotNull String text, int budget, @NotNull List<String> cut, @NotNull String path) {
        int low = 0;
        int high = text.length();
        while (low < high) {
            int middle = (low + high + 1) >>> 1;
            if (length(new JsonPrimitive(text.substring(0, middle))) <= budget) {
                low = middle;
            } else {
                high = middle - 1;
            }
        }
        low = AITextUtils.characterEnd(text, low);
        cut.add(path + ": text cut to " + low + " of " + text.length() + " characters");
        return new JsonPrimitive(text.substring(0, low));
    }

    private static int length(@NotNull JsonElement value) {
        return RESULT_GSON.toJson(value).length();
    }
}
