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
import org.eclipse.osgi.util.NLS;
import org.jkiss.code.NotNull;
import org.jkiss.code.Nullable;
import org.jkiss.dbeaver.DBException;
import com.seizia.chromite.model.DBPDataSource;
import com.seizia.chromite.model.DBPDataSourceContainer;
import com.seizia.chromite.model.DBPDataSourceFolder;
import com.seizia.chromite.model.DBUtils;
import com.seizia.chromite.model.ai.AIFunctionDescriptor;
import com.seizia.chromite.model.ai.AIFunctionPurpose;
import com.seizia.chromite.model.ai.agent.AIAgentServices;
import com.seizia.chromite.model.ai.agent.AIEditorBridge;
import com.seizia.chromite.model.ai.agent.AIPendingTransaction;
import com.seizia.chromite.model.ai.agent.AISecretMask;
import com.seizia.chromite.model.ai.agent.AIToolAccess;
import com.seizia.chromite.model.ai.agent.AIToolAccessClassifier;
import com.seizia.chromite.model.ai.agent.AIToolArgumentException;
import com.seizia.chromite.model.ai.agent.AIToolCallContext;
import com.seizia.chromite.model.ai.agent.AIToolCatalog;
import com.seizia.chromite.model.ai.agent.AIToolConfirmationAnswer;
import com.seizia.chromite.model.ai.agent.AIToolConnections;
import com.seizia.chromite.model.ai.agent.AIToolDecision;
import com.seizia.chromite.model.ai.agent.AIToolPolicy;
import com.seizia.chromite.model.ai.agent.AIToolTransactionGuard;
import com.seizia.chromite.model.ai.agent.AIToolWrites;
import com.seizia.chromite.model.ai.tools.internal.AIToolsMessages;
import com.seizia.chromite.model.connection.DBPConnectionConfiguration;
import com.seizia.chromite.model.exec.DBCExecutionContext;
import com.seizia.chromite.model.exec.DBCExecutionContextDefaults;
import com.seizia.chromite.model.exec.DBCExecutionPurpose;
import com.seizia.chromite.model.exec.DBCSession;
import com.seizia.chromite.model.exec.DBCUnansweredCommitException;
import com.seizia.chromite.model.net.DBWHandlerConfiguration;
import com.seizia.chromite.model.qm.QMTransactionState;
import com.seizia.chromite.model.qm.QMUtils;
import com.seizia.chromite.model.struct.DBSInstance;
import com.seizia.chromite.runtime.jobs.IdleTransactionMonitor;

import java.sql.DatabaseMetaData;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * Connection tools: list, details without secrets, test (connects), disconnect, current database, transactions, policy, editor.
 *
 * 설계:
 * <ul>
 *     <li>{@code getConnectionInfo}는 연결 설정 중 비밀이 아닌 칸만 고른다(허용 목록). 인증 속성·비밀번호·SSH 키·프록시 비밀번호는 넣지 않는다
 *     (docs/chromite/ai-agent.md "보안"). 네트워크 처리기는 종류와 켜짐 여부만 낸다.</li>
 *     <li>트랜잭션 안전(사용자 규칙): {@code disconnect}는 이 연결의 모든 실행 문맥(쿼리 창은 상태 줄과 같은 규칙
 *     {@link QMUtils#getTransactionState}, 에이전트 문맥은 {@link AgentSql}이 기록한 것)을, {@code setCurrentDatabase}·{@code commitTransaction}·
 *     {@code rollbackTransaction}은 에이전트의 열린 트랜잭션을 실행기에 알려 Commit / Roll back / Cancel을 묻게 한다({@link AIToolTransactionGuard}).</li>
 *     <li>"단일 연결" 연결에서는 에이전트가 자기 트랜잭션 없이 공유 세션(쿼리 창의 세션)에서 실행한다. 그 세션에 열린 트랜잭션이 있으면
 *     {@code commitTransaction}·{@code rollbackTransaction}은 그것을 끝내지 않고(사용자의 것) 실패로 끝나며, 아무것도 커밋·롤백하지 않았다는 것과
 *     사용자가 쿼리 창에서 끝내야 한다는 것을 알린다. 상태만 돌려주면 감사 기록·채팅 카드·모델이 모두 성공으로 보았다.</li>
 *     <li>같은 연결에서 {@code setCurrentDatabase}는 에이전트 기본값을 저장하지 않는다. 세션의 지금 값과 같으면 통과, 다르면 모든 호출과 같은
 *     규칙({@link AgentSql#run})으로 거절한다. {@code getCurrentDatabase}는 그 세션이 사용자의 것 하나라는 것을 알린다({@code sharedSession}, {@code note}).</li>
 * </ul>
 *
 * 변경 이력:
 * - 2026-11-07 최초 작성
 * - 2026-11-07 확인 대화상자의 열린 트랜잭션 소유자·설명을 AIToolsMessages로 옮김(화면 언어를 따름)
 * - 2026-11-08 쿼리 창 트랜잭션을 상태 줄과 같은 규칙(DB의 답)으로 봄, getTransactionStatus에 확인할 수 없는 트랜잭션
 *   ({@code otherUnverifiedTransactions}), 끝내기는 공용 경로 (docs/chromite/ai-agent.md "트랜잭션 안전")
 * - 2026-11-12 getToolPolicy가 늘 확인하는 도구에 {@code alwaysConfirmed}를 붙임(앱 변경 #71 g, docs/chromite/ai-agent.md "권한 정책")
 * - 2026-11-12 공유 세션에 열린 트랜잭션이 있을 때 commitTransaction/rollbackTransaction이 아무것도 끝내지 않고 SUCCESS를 돌려주던 것을
 *   실패와 그 이유로 바꿈(앱 변경 #92, docs/chromite/ai-agent.md "공유 세션의 commitTransaction·rollbackTransaction")
 * - 2026-11-13 공유 세션에서 setCurrentDatabase가 database를 저장만 하고 무시되던 것을, 바꿔야 하면 거절하고 아무것도 저장하지 않게 바꿈.
 *   getCurrentDatabase에 공유 세션 안내(앱 변경 #94, docs/chromite/ai-agent.md "공유 세션의 DB·스키마")
 * - 2026-11-15 getToolPolicy → getAgentToolPolicy, connect를 testConnection에 합침(옛 ID는 별칭), listConnections의 filter → contains (도구 정리, docs/chromite/ai-agent.md "별칭")
 * - 2026-11-16 getConnectionInfo의 host·port를 address 하나로: 공급자의 getConnectionAddress(화면과 같은 글). Oracle TNS 연결은 네트워크
 *   별칭이고, 저장된 호스트는 예전 연결 대화상자가 넣은 자리 값 localhost일 수 있다(앱 변경 #135, docs/chromite/swing-conn-advanced.md "Oracle TNS 연결")
 * - 2026-12-22 testConnection·getCurrentDatabase·공유 세션의 setCurrentDatabase가 {@link AgentSql.Mode#METADATA}로 실행됨(작업 692).
 *   "단일 연결" 연결의 공유 세션에서 거절되는 읽기({@link AgentSql.Mode#READ_ONLY})가 아니라 연결 값만 읽기 때문이다 (docs/chromite/ai-agent.md "단일 연결 연결의 읽기 도구")
 * - 2026-12-24 getConnectionInfo의 database·server에 적힌 URL 속성의 비밀번호를 가림({@link AISecretMask})
 *   (작업 703, docs/chromite/ai-agent.md "저장된 비밀번호 가리기")
 * - 2026-12-26 도구 정책이 쓰는 대상도 봄: 쓰기 전에 연결 이름을 입력하게 하는 연결 유형의 자동 실행은 물음으로 보고 (작업 721, docs/chromite/ai-agent.md "운영 연결")
 * - 2026-12-26 거절된 setCurrentDatabase가 앞의 값을 지우지 않고 되살림: 뒤 호출이 말없이 연결의 기본 DB로 옮겨 갔다
 *   (작업 747, docs/chromite/ai-agent.md "호출이 시작하는 DB와 스키마")
 * - 2026-12-26 getAgentToolPolicy가 도구의 정적 분류의 권한만 말하던 것에, 권한이 다른 쓰기·위험 호출을 {@code calls}로 더하고 쓰는 대상을 DB 종류로 봄
 *   (작업 762, docs/chromite/ai-agent.md "설정과 판정 순서")
 * - 2026-12-27 disconnect의 답으로 보낸 커밋의 답이 오지 않으면 모델에 저장되었는지 알 수 없다고 영어로 답함 (작업 806,
 *   docs/chromite/ai-agent.md "연결이 끊긴 호출")
 * - 2026-12-29 이미 없어진 트랜잭션을 commitTransaction은 거절하고 rollbackTransaction은 되돌릴 것이 없었다고 답함. getTransactionStatus는
 *   PostgreSQL이 중단한 트랜잭션과 없어진 트랜잭션을 말함 (작업 1116, docs/chromite/ai-agent.md "열린 트랜잭션 안의 읽기")
 * - 2026-12-29 getCurrentDatabase가 에이전트 세션의 DB를 {@link AgentNames#currentDatabase}로 물음
 *   (작업 1216, docs/chromite/ai-agent.md "호출의 DB와 드라이버")
 */
public class ConnectionTools extends AgentTool implements AIToolTransactionGuard {

    @NotNull
    @Override
    protected JsonElement call(
        @NotNull AIToolCallContext context,
        @NotNull String toolId,
        @NotNull Map<String, Object> args
    ) throws DBException {
        return switch (toolId) {
            case "listConnections" -> listConnections(args);
            case "getConnectionInfo" -> describe(requireConnection(context), true);
            case "disconnect" -> disconnect(context);
            case "testConnection" -> testConnection(context);
            case "getCurrentDatabase" -> currentDatabase(context);
            case "setCurrentDatabase" -> setCurrentDatabase(context, args);
            case "getTransactionStatus" -> transactionStatus(context);
            case "commitTransaction", "rollbackTransaction" -> endTransaction(context, toolId.equals("commitTransaction"));
            case "getAgentToolPolicy" -> toolPolicy(context);
            case "openInEditor" -> openInEditor(context, args);
            default -> throw unknownTool(toolId);
        };
    }

    @NotNull
    private static JsonElement listConnections(@NotNull Map<String, Object> args) {
        String filter = AgentArgs.getString(args, "contains");
        JsonArray list = new JsonArray();
        for (DBPDataSourceContainer container : AIToolConnections.getAll()) {
            if (filter != null) {
                String text = (container.getName() + " " + container.getDriver().getName() + " " +
                    (container.getFolder() == null ? "" : container.getFolder().getFolderPath())).toLowerCase(Locale.ROOT);
                if (!text.contains(filter.toLowerCase(Locale.ROOT))) {
                    continue;
                }
            }
            list.add(describe(container, false));
        }
        JsonObject result = new JsonObject();
        result.add("connections", list);
        result.addProperty("count", list.size());
        return result;
    }

    @NotNull
    static JsonObject describe(@NotNull DBPDataSourceContainer container, boolean details) {
        DBPConnectionConfiguration cfg = container.getConnectionConfiguration();
        JsonObject json = new JsonObject();
        json.addProperty("id", container.getId());
        json.addProperty("name", container.getName());
        DBPDataSourceFolder folder = container.getFolder();
        if (folder != null) {
            json.addProperty("folder", folder.getFolderPath());
        }
        json.addProperty("driver", container.getDriver().getName());
        json.addProperty("family", container.isConnected() ? DbFamily.of(container).getId() : container.getDriver().getProviderId());
        json.addProperty("connectionType", cfg.getConnectionType().getName());
        json.addProperty("production", AIToolPolicy.isProduction(container));
        json.addProperty("readOnly", container.isConnectionReadOnly());
        String color = cfg.getConnectionColor();
        if (color != null && !color.isBlank()) {
            json.addProperty("color", color);
        }
        json.addProperty("connected", container.isConnected());
        if (!details) {
            return json;
        }
        // The server as the UI shows it (host:port, or the network alias of an Oracle TNS connection, whose stored host may be
        // the old connection dialog's placeholder "localhost"): the raw host and port would name another server there
        json.addProperty("address", container.getDriver().getDataSourceProvider().getConnectionAddress(cfg));
        // Some drivers put the field into the URL as it is, so it may hold URL properties too (H2: path;USER=sa;PASSWORD=x)
        json.addProperty("database", AISecretMask.maskNullable(cfg.getDatabaseName()));
        json.addProperty("server", AISecretMask.maskNullable(cfg.getServerName()));
        json.addProperty("user", cfg.getUserName());
        json.addProperty("authModel", cfg.getAuthModelId());
        json.addProperty("defaultAutoCommit", container.isDefaultAutoCommit());
        if (container.getDescription() != null) {
            json.addProperty("description", container.getDescription());
        }
        JsonArray handlers = new JsonArray();
        for (DBWHandlerConfiguration handler : cfg.getHandlers()) {
            if (handler.isEnabled()) {
                handlers.add(handler.getId() + " (" + handler.getType().name().toLowerCase(Locale.ROOT) + ")");
            }
        }
        json.add("networkHandlers", handlers);
        DBPDataSource dataSource = container.getDataSource();
        if (dataSource != null) {
            json.addProperty("serverProduct", dataSource.getInfo().getDatabaseProductName());
            json.addProperty("serverVersion", dataSource.getInfo().getDatabaseProductVersion());
            json.addProperty("driverVersion", dataSource.getInfo().getDriverVersion());
        }
        return json;
    }

    @NotNull
    private static JsonElement disconnect(@NotNull AIToolCallContext context) throws DBException {
        DBPDataSourceContainer container = requireConnection(context);
        AgentSql.closeContexts(container);
        boolean done = !container.isConnected() || container.disconnect(context.getMonitor());
        JsonObject json = new JsonObject();
        json.addProperty("disconnected", done && !container.isConnected());
        return json;
    }

    @NotNull
    private static JsonElement testConnection(@NotNull AIToolCallContext context) throws DBException {
        DBPDataSourceContainer container = requireConnection(context);
        long start = System.currentTimeMillis();
        String version = AgentSql.run(context.getMonitor(), container, null, AgentSql.Mode.METADATA, (connection, runner) -> {
            DatabaseMetaData meta = connection.getMetaData();
            return meta.getDatabaseProductName() + " " + meta.getDatabaseProductVersion();
        });
        JsonObject json = new JsonObject();
        json.addProperty("ok", true);
        json.addProperty("roundTripMs", System.currentTimeMillis() - start);
        json.addProperty("server", version);
        return json;
    }

    @NotNull
    private static JsonElement currentDatabase(@NotNull AIToolCallContext context) throws DBException {
        DBPDataSourceContainer container = requireConnection(context);
        DBPDataSource dataSource = AgentSql.connect(context.getMonitor(), container);
        JsonObject json = new JsonObject();
        String[] agent = AgentSql.run(context.getMonitor(), container, null, AgentSql.Mode.METADATA, (connection, runner) ->
            new String[] {AgentNames.currentDatabase(connection, DbFamily.of(container)), safeSchema(connection)});
        json.addProperty("agentDatabase", agent[0]);
        json.addProperty("agentSchema", agent[1]);
        DBCExecutionContext main = DBUtils.getDefaultContext(dataSource.getDefaultInstance(), false);
        DBCExecutionContextDefaults<?, ?> defaults = main == null ? null : main.getContextDefaults();
        if (defaults != null) {
            json.addProperty("connectionDatabase", defaults.getDefaultCatalog() == null ? null : defaults.getDefaultCatalog().getName());
            json.addProperty("connectionSchema", defaults.getDefaultSchema() == null ? null : defaults.getDefaultSchema().getName());
        }
        if (AgentSql.isSharedSession(container)) {
            // One session, the user's: the agent's values are that session's, and they are never switched for the agent
            json.addProperty("sharedSession", true);
            json.addProperty("note", AgentSql.SHARED_SESSION_DEFAULTS_NOTE);
        }
        return json;
    }

    @Nullable
    private static String safeSchema(@NotNull java.sql.Connection connection) {
        try {
            return connection.getSchema();
        } catch (Throwable e) {
            return null;
        }
    }

    @NotNull
    private static JsonElement setCurrentDatabase(@NotNull AIToolCallContext context, @NotNull Map<String, Object> args) throws DBException {
        DBPDataSourceContainer container = requireConnection(context);
        String database = AgentArgs.getString(args, "database");
        String schema = AgentArgs.getString(args, "schema");
        if (AgentSql.isSharedSession(container)) {
            // Nothing is stored: the agent's calls run in the user's session as it is. Values the session already has pass,
            // others are refused by the rule every call goes through (AgentSql.run), not stored to be refused later
            AgentSql.setAgentDefaults(container, null, null);
            AgentSql.run(context.getMonitor(), container, database, schema, "setCurrentDatabase's arguments", //$NON-NLS-1$
                AgentSql.Mode.METADATA, (connection, runner) -> null);
            return currentDatabase(context);
        }
        String[] previous = AgentSql.getAgentDefaults(container);
        AgentSql.setAgentDefaults(container, database, schema);
        try {
            return currentDatabase(context);
        } catch (DBException e) {
            // Refused: the later calls go on where they ran before, not in the connection's default
            AgentSql.setAgentDefaults(container, previous == null ? null : previous[0], previous == null ? null : previous[1]);
            throw e;
        }
    }

    @NotNull
    private static JsonObject transactionStatus(@NotNull AIToolCallContext context) throws DBException {
        DBPDataSourceContainer container = requireConnection(context);
        JsonObject json = new JsonObject();
        List<String> agent = AgentSql.getPendingTransactions(container);
        json.addProperty("agentTransactionOpen", !agent.isEmpty());
        JsonArray agentList = new JsonArray();
        agent.forEach(agentList::add);
        json.add("agentTransactions", agentList);
        List<String> aborted = AgentSql.getAbortedTransactions(container);
        String lost = AgentSql.describeLostTransactions(container, false);
        if (!aborted.isEmpty()) {
            json.addProperty(AgentSql.TRANSACTION_NOTE, "PostgreSQL aborted the agent's transaction (" + String.join(", ", aborted) +
                ") at an error: every later call in it fails, and nothing in it can be committed any more. Ask the user, then call " +
                "rollbackTransaction (it asks the user to confirm)." + (lost == null ? "" : " Also, " + lost));
        } else if (lost != null) {
            json.addProperty(AgentSql.TRANSACTION_NOTE, "Lost: " + lost);
        }
        json.addProperty("defaultAutoCommit", container.isDefaultAutoCommit());
        // Same rule as the query window's status line: the database holds something for it or it was begun explicitly;
        // "unverified" when the database could not be asked (treated as open)
        JsonArray user = new JsonArray();
        JsonArray unverified = new JsonArray();
        for (DBCExecutionContext ctx : userContexts(container)) {
            QMTransactionState state = QMUtils.getTransactionState(ctx);
            if (state.isUnknown()) {
                unverified.add(ctx.getContextName());
            } else if (state.isOpen()) {
                user.add(ctx.getContextName());
            }
        }
        json.add("otherOpenTransactions", user);
        json.add("otherUnverifiedTransactions", unverified);
        return json;
    }

    /**
     * commitTransaction / rollbackTransaction after the executor ended the agent's open transactions (the user's answer to
     * the transaction question). On a "single connection" connection the agent has no transaction of its own: what it ran is
     * in the shared session's transaction, which belongs to the user's query windows as well and is never ended here. Then
     * the call is a failure that says nothing was committed or rolled back, instead of a status that reads like success.
     */
    @NotNull
    private static JsonElement endTransaction(@NotNull AIToolCallContext context, boolean commit) throws DBException {
        DBPDataSourceContainer container = requireConnection(context);
        String lost = AgentSql.describeLostTransactions(container, true);
        JsonObject status = transactionStatus(context);
        if (lost != null) {
            status.addProperty(AgentSql.TRANSACTION_NOTE, commit
                ? "There was nothing left to commit: " + lost
                : "There was nothing left to roll back: " + lost);
        }
        if (!status.get("agentTransactionOpen").getAsBoolean() && AgentSql.isSharedSession(container)) {
            // The status line's state of the shared session (the query manager's record, refreshed after every agent call)
            List<String> shared = new ArrayList<>();
            for (DBCExecutionContext ctx : userContexts(container)) {
                if (QMUtils.getTransactionState(ctx).isOpen()) {
                    shared.add(ctx.getContextName());
                }
            }
            if (!shared.isEmpty()) {
                throw new DBException("Nothing was " + (commit ? "committed" : "rolled back") + ": the agent has no transaction " +
                    "of its own on this connection. It uses one shared session (its \"single connection\" setting) that the user's " +
                    "query windows also use, and the open transaction in that session (" + String.join(", ", shared) + ") holds " +
                    "what ran there, the agent's statements included. " + (commit ? "commitTransaction" : "rollbackTransaction") +
                    " does not end it: ask the user to commit or roll it back in a query window (status bar or Query menu).");
            }
        }
        return status;
    }

    // The application's own execution contexts of a connection (query windows, navigator), not the agent's
    @NotNull
    private static List<DBCExecutionContext> userContexts(@NotNull DBPDataSourceContainer container) {
        List<DBCExecutionContext> result = new ArrayList<>();
        DBPDataSource dataSource = container.getDataSource();
        if (dataSource == null) {
            return result;
        }
        for (DBSInstance instance : dataSource.getAvailableInstances()) {
            for (DBCExecutionContext ctx : instance.getAllContexts()) {
                if (!AgentSql.isAgentContext(ctx)) {
                    result.add(ctx);
                }
            }
        }
        return result;
    }

    @NotNull
    private static JsonElement toolPolicy(@NotNull AIToolCallContext context) {
        DBPDataSourceContainer container = context.getConnection();
        JsonArray tools = new JsonArray();
        for (AIFunctionDescriptor tool : AIToolCatalog.getTools(AIFunctionPurpose.ALL)) {
            JsonObject t = new JsonObject();
            t.addProperty("tool", tool.getId());
            t.addProperty("access", tool.getAccess().name());
            addPermission(t, container, tool, tool.getAccess());
            if (tool.isAlwaysConfirmed()) {
                // The permission says AUTO for rollbackTransaction, but the user is asked whenever it has something to do
                t.addProperty("alwaysConfirmed", true);
            }
            // The executor judges a call by its own class: runSql may run while its DROP is asked about or blocked
            JsonObject calls = new JsonObject();
            for (AIToolAccess access : AIToolAccess.values()) {
                if (access.compareTo(tool.getAccess()) > 0 && access.compareTo(AIToolAccessClassifier.highestAccess(tool)) <= 0) {
                    JsonObject call = new JsonObject();
                    addPermission(call, container, tool, access);
                    if (!call.get("permission").equals(t.get("permission"))) {
                        calls.add(access.name(), call);
                    }
                }
            }
            if (!calls.isEmpty()) {
                t.add("calls", calls);
            }
            tools.add(t);
        }
        JsonObject json = new JsonObject();
        if (container != null) {
            json.addProperty("connection", container.getName());
            json.addProperty("production", AIToolPolicy.isProduction(container));
            json.addProperty("readOnly", container.isConnectionReadOnly());
        }
        json.addProperty("confirmationUiAvailable", AIAgentServices.getConfirmationHandler() != null);
        json.add("tools", tools);
        return json;
    }

    private static void addPermission(
        @NotNull JsonObject json,
        @Nullable DBPDataSourceContainer container,
        @NotNull AIFunctionDescriptor tool,
        @NotNull AIToolAccess access
    ) {
        AIToolWrites writes = getWrites(tool, container);
        if (container != null && access.isWrite() && container.isConnectionReadOnly() && writes == AIToolWrites.DATABASE) {
            json.addProperty("permission", "READ_ONLY");
            json.addProperty("reason", "connection is read-only");
        } else {
            AIToolDecision decision = AIToolPolicy.getInstance().resolve(container, tool, access, writes);
            json.addProperty("permission", decision.permission().name());
            json.addProperty("reason", decision.reason());
        }
    }

    @NotNull
    private static JsonElement openInEditor(@NotNull AIToolCallContext context, @NotNull Map<String, Object> args) throws DBException {
        AIEditorBridge bridge = AIAgentServices.getEditorBridge();
        if (bridge == null) {
            throw new DBException("No editor is available (the application runs without its user interface)");
        }
        bridge.openSqlEditor(context.getConnection(), AgentArgs.require(args, "sql"), AgentArgs.getString(args, "title"));
        JsonObject json = new JsonObject();
        json.addProperty("opened", true);
        return json;
    }

    // ------------------------------------------------------------------ transaction safety

    // Commit and rollback of the agent's own sessions: nothing runs in the shared one. Called when none has a transaction open
    @Nullable
    @Override
    public Risk findTransactionRisk(@NotNull AIToolCallContext context, @NotNull Map<String, Object> arguments) throws DBException {
        if (context.getTool().getId().equals("commitTransaction") && context.getConnection() != null) {
            String lost = AgentSql.describeLostTransactions(context.getConnection(), true);
            if (lost != null) {
                throw new AIToolArgumentException("This call committed nothing: " + lost + " Check the data and tell the user.");
            }
        }
        return null;
    }

    @NotNull
    @Override
    public List<AIPendingTransaction> findPendingTransactions(
        @NotNull AIToolCallContext context,
        @NotNull Map<String, Object> arguments
    ) {
        DBPDataSourceContainer container = context.getConnection();
        String toolId = context.getTool().getId();
        List<AIPendingTransaction> result = new ArrayList<>();
        if (container == null) {
            return result;
        }
        switch (toolId) {
            case "disconnect" -> {
                for (String database : AgentSql.getPendingTransactionDatabases(container)) {
                    result.add(AgentSql.pendingAgentTransaction(database, null));
                }
                for (DBCExecutionContext ctx : userContexts(container)) {
                    if (QMUtils.getTransactionState(ctx).isOpen()) {
                        result.add(new AIPendingTransaction(AIToolsMessages.pending_owner_query_window,
                            NLS.bind(AIToolsMessages.pending_query_window_work, ctx.getContextName()), true));
                    }
                }
            }
            case "setCurrentDatabase", "commitTransaction", "rollbackTransaction" -> {
                for (String database : AgentSql.getPendingTransactionDatabases(container)) {
                    result.add(AgentSql.pendingAgentTransaction(database, null));
                }
            }
            default -> {
            }
        }
        return result;
    }

    @Override
    public void resolvePendingTransactions(
        @NotNull AIToolCallContext context,
        @NotNull Map<String, Object> arguments,
        @NotNull AIToolConfirmationAnswer answer
    ) throws DBException {
        DBPDataSourceContainer container = requireConnection(context);
        boolean commit = answer == AIToolConfirmationAnswer.COMMIT;
        AgentSql.endTransaction(context.getMonitor(), container, commit);
        if (context.getTool().getId().equals("disconnect")) {
            for (DBCExecutionContext ctx : userContexts(container)) {
                if (!QMUtils.getTransactionState(ctx).isOpen()) {
                    continue;
                }
                try (DBCSession session = ctx.openSession(context.getMonitor(), DBCExecutionPurpose.UTIL, "End transaction")) {
                    IdleTransactionMonitor.commitOrRollback(session, commit);
                } catch (DBCUnansweredCommitException e) {
                    // Its own text is for the user, in the UI language
                    throw new AgentSql.CommitUnansweredException(e.getCause());
                }
            }
        }
    }
}
