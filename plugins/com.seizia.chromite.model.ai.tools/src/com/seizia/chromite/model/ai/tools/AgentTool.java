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

import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import org.jkiss.code.NotNull;
import org.jkiss.code.Nullable;
import org.jkiss.dbeaver.DBException;
import com.seizia.chromite.model.DBPDataSource;
import com.seizia.chromite.model.DBPDataSourceContainer;
import com.seizia.chromite.model.ai.AIFunction;
import com.seizia.chromite.model.ai.AIFunctionContext;
import com.seizia.chromite.model.ai.AIFunctionDescriptor;
import com.seizia.chromite.model.ai.AIFunctionResult;
import com.seizia.chromite.model.ai.AIFunctionType;
import com.seizia.chromite.model.ai.agent.AIToolArgumentException;
import com.seizia.chromite.model.ai.agent.AIToolCallContext;
import com.seizia.chromite.model.ai.agent.AIToolTransactionRisk;
import com.seizia.chromite.model.ai.agent.AIToolWrites;

import java.util.List;
import java.util.Map;

/**
 * Base class of agent tools: one class serves a group of tool IDs and dispatches on the called tool's ID.
 *
 * 설계: 확장점은 함수마다 {@code class}를 만들지만(설명자마다 인스턴스 하나), 도구 80여 개를 클래스 80여 개로 나누면 같은 도움 코드가 흩어진다.
 * 그래서 묶음(연결, 메타데이터, 쿼리 등)마다 클래스 하나가 {@link AIToolCallContext#getTool()}의 ID로 갈라 실행한다.
 * 도구는 실행기({@code AIToolExecutor})를 거쳐야만 정책·감사가 적용되므로, 실행기가 만든 {@link AIToolCallContext}가 아니면 거부한다.
 * 어느 DB 종류에서 쓸 수 있는지({@link #supports})는 도구 클래스가 안다(진단 SQL 도구는 SQL 자원의 DB 종류 블록). 채팅 요청에 보낼 도구를
 * 연결의 DB 종류로 고를 때 쓴다(docs/chromite/ai-agent.md "요청 크기"). plugin.xml 속성으로 따로 적으면 SQL 자원과 어긋날 수 있어 코드에 둔다.
 * 무언가 한 뒤에 실패한 호출({@link AgentSql.PartialResultException})은 예외 대신 오류 결과로 돌려주고 그 값에 호출이 한 일 전부를 담는다.
 * 실행기는 이 결과를 오류로 감사하고 오류 JSON에 그 내용을 붙인다. 어느 도구든 같은 실행 경로를 쓰므로 여기 한 곳에서 처리한다.
 *
 * 변경 이력:
 * - 2026-11-07 최초 작성 (docs/chromite/ai-agent.md)
 * - 2026-11-08 {@link #supports}: 도구가 쓸 수 있는 DB 종류(요청 크기를 줄이는 도구 고르기)
 * - 2026-11-12 부분 실패의 결과를 오류 결과로 넘김 (docs/chromite/ai-agent.md "배치의 부분 실패")
 * - 2026-11-15 {@link #writes}: DB 종류에 따라 쓰는 대상이 다른 합친 도구(backupDatabase) (도구 정리, docs/chromite/ai-agent.md "별칭")
 * - 2026-12-20 호출의 시작과 끝을 {@link AgentModelLookup}에 알림: 모델에 없는 이름을 찾을 때의 새로 고침은 호출 하나에 연결마다 한 번
 *   (결함 575, docs/chromite/ai-agent.md "모델에서 이름 찾기")
 * - 2026-12-26 {@link #getWrites}: 채팅의 도구 고르기에 있던 것을 권한 정책 표와 getAgentToolPolicy도 씀 (작업 762, docs/chromite/ai-agent.md "설정과 판정 순서")
 * - 2026-12-28 {@link #findTransactionRisk}: 공유 세션에서 실패하면 사용자의 트랜잭션이 취소될 수 있는 호출은 허용 규칙이어도 물음 (작업 1010,
 *   docs/chromite/ai-agent.md "공유 세션에서 실패한 문장")
 * - 2026-12-29 읽기 중에 에이전트의 열린 트랜잭션이 없어졌으면 어느 도구의 답이든 말하고, 다음 쓰기를 묻기 전에 거절함 (작업 1116,
 *   docs/chromite/ai-agent.md "열린 트랜잭션 안의 읽기")
 * - 2026-12-29 {@link #findTransactionRisk}가 부른 코드의 커밋도 봄 (작업 1208,
 *   docs/chromite/ai-agent.md "열린 트랜잭션을 커밋할 수 있는 호출")
 */
public abstract class AgentTool implements AIFunction, AIToolTransactionRisk {

    @NotNull
    @Override
    public final AIFunctionResult callFunction(
        @NotNull AIFunctionContext context,
        @NotNull Map<String, Object> parameters
    ) throws DBException {
        if (!(context instanceof AIToolCallContext toolContext)) {
            throw new DBException("Agent tools run only through the agent tool executor");
        }
        AIFunctionType type = toolContext.getTool().getType() == null ? AIFunctionType.INFORMATION : toolContext.getTool().getType();
        JsonElement result;
        // The model is read again at most once per call and connection when a name is not in it
        AgentModelLookup.beginCall();
        AgentSql.beginCall(toolContext::reportProgress);
        try {
            result = call(toolContext, toolContext.getTool().getId(), parameters);
            addTransactionNote(result);
        } catch (DBException e) {
            // A failure after the call had done something: an error result that still shows everything it did
            JsonObject partial = AgentSql.getPartialResult(e);
            JsonObject json = partial == null ? new JsonObject() : partial;
            if (!addTransactionNote(json) && partial == null) {
                throw e;
            }
            return new AIFunctionResult(type, AgentJson.toText(json), null, e);
        } finally {
            AgentModelLookup.endCall();
            AgentSql.endCall();
        }
        return new AIFunctionResult(type, AgentJson.toText(result));
    }

    // A read whose own answer does not say that the agent's open transaction ended during it
    private static boolean addTransactionNote(@NotNull JsonElement result) {
        String note = AgentSql.takeTransactionNote();
        if (note == null || !(result instanceof JsonObject json) || json.has(AgentSql.TRANSACTION_NOTE)) {
            return false;
        }
        json.addProperty("transactionOpen", false);
        json.addProperty(AgentSql.TRANSACTION_NOTE, note);
        return true;
    }

    /**
     * Runs the tool.
     */
    @NotNull
    protected abstract JsonElement call(
        @NotNull AIToolCallContext context,
        @NotNull String toolId,
        @NotNull Map<String, Object> args
    ) throws DBException;

    @Nullable
    @Override
    public Risk findTransactionRisk(@NotNull AIToolCallContext context, @NotNull Map<String, Object> arguments) throws DBException {
        DBPDataSourceContainer connection = context.getConnection();
        if (connection == null) {
            return null;
        }
        String database = AgentArgs.getString(arguments, "database");
        // Here because the executor asks this of every write before its question
        AgentSql.refuseAfterLostTransaction(context.getMonitor(), connection, database, null);
        return QueryTools.transactionRisk(context.getMonitor(), connection, database, null, getSentTexts(context, arguments));
    }

    /**
     * The caller's SQL that the call sends, as {@link SharedSessionRules#find} takes it; empty for a tool that writes its own.
     */
    @NotNull
    protected List<String> getSentTexts(@NotNull AIToolCallContext context, @NotNull Map<String, Object> arguments) throws DBException {
        return List.of();
    }

    /**
     * Whether the tool works on connections of this database family. Tools that work on any connection (the model layer or
     * the driver's planner) keep the default.
     */
    public boolean supports(@NotNull AIFunctionDescriptor tool, @NotNull DbFamily family) {
        return true;
    }

    /**
     * What the tool changes on connections of this database family, for telling the permission of a tool before any call
     * (the executor asks {@code AIToolWritesClassifier} per call); the static value unless a merged tool differs by family.
     */
    @NotNull
    public AIToolWrites writes(@NotNull AIFunctionDescriptor tool, @NotNull DbFamily family) {
        return tool.getWrites();
    }

    /**
     * {@link #writes} of any tool on a connection; the static value without a connection.
     */
    @NotNull
    public static AIToolWrites getWrites(@NotNull AIFunctionDescriptor tool, @Nullable DBPDataSourceContainer connection) {
        try {
            return connection != null && tool.getInstance() instanceof AgentTool agentTool
                ? agentTool.writes(tool, DbFamily.of(connection)) : tool.getWrites();
        } catch (Exception e) {
            return tool.getWrites();
        }
    }

    @NotNull
    protected static DBPDataSourceContainer requireConnection(@NotNull AIToolCallContext context) throws AIToolArgumentException {
        DBPDataSourceContainer connection = context.getConnection();
        if (connection == null) {
            throw new AIToolArgumentException("Argument 'connection' is required (connection ID or name, see listConnections)");
        }
        return connection;
    }

    /**
     * The connected data source of the call's connection.
     */
    @NotNull
    protected static DBPDataSource requireDataSource(@NotNull AIToolCallContext context) throws DBException {
        return AgentSql.connect(context.getMonitor(), requireConnection(context));
    }

    @NotNull
    protected static DBException unknownTool(@NotNull String toolId) {
        return new DBException("Tool '" + toolId + "' is not implemented by this class");
    }
}
