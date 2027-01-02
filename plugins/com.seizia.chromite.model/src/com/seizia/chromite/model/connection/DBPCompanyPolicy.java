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
package com.seizia.chromite.model.connection;

import com.seizia.chromite.Log;
import com.seizia.chromite.model.DBPDataSourceContainer;
import com.seizia.chromite.model.DBPDataSourcePermission;
import com.seizia.chromite.model.messages.ModelMessages;
import com.seizia.chromite.runtime.DBWorkbench;
import org.eclipse.osgi.util.NLS;
import org.jkiss.code.NotNull;
import org.jkiss.code.Nullable;

import java.nio.file.Path;
import java.util.Arrays;
import java.util.Collection;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.regex.Pattern;

/**
 * The company policy of this computer: limits an administrator gives in a file, which the user can't change.
 *
 * 설계: 정책은 사용자의 설정을 고치지 않고 설정을 읽을 때 겹쳐진다. 그래서 사용자 파일에는 사용자가 정한 값만 있고, 정책 파일을 지우면 그 값이
 * 돌아온다. 겹치는 곳은 두 군데다: 연결 유형의 옵션은 {@link DBPConnectionType}의 getter가, 연결에 강제되는 유형과 읽기 전용은 연결이
 * {@link #judge}에 묻는다. 사용자의 값이 필요한 저장·내보내기만 {@link DBPConnectionType#withoutPolicy()}와
 * {@link DBPConnectionConfiguration#getOwnConnectionType()}을 쓴다. 새로 쓰는 코드가 평소의 getter를 부르면 정책이 걸리는 쪽이 되게 한 것이다.
 * 판정은 저장하지 않고 물을 때마다 한다: 연결 파일을 고치거나 가져와도 다음 물음부터 규칙이 맞는다.
 * 파일이 있는데 쓸 수 없으면 {@link #getError()}가 있고, 모든 연결이 쓰기를 거절하고 Chromite Agent와 MCP 서버가 꺼진다.
 * Agent 도구의 상한({@link ToolLimit})은 어디에 적었든 가장 엄한 것이 이긴다: 규칙을 더해서 다른 규칙을 푸는 일이 없어야 하기 때문이다.
 *
 * 변경 이력:
 * - 2026-12-26 최초 작성 (작업 738, docs/chromite/company-policy.md)
 * - 2026-12-26 Chromite Agent와 MCP 서버의 제한, 도구 권한의 상한 (작업 739, docs/chromite/company-policy.md "Chromite Agent와 MCP 서버")
 * - 2026-12-26 회사가 주는 연결. 연결 규칙은 그 연결을 더 엄하게만 바꾼다 (작업 740, docs/chromite/company-policy.md "회사가 주는 연결")
 * - 2027-01-02 업데이트가 오는 폴더({@link #getUpdateFolder}) (작업 1444, docs/chromite/company-policy.md "updates")
 */
public final class DBPCompanyPolicy {

    private static final Log log = Log.getLog(DBPCompanyPolicy.class);

    private static final DBPCompanyPolicy NONE = new DBPCompanyPolicy(null, null, null, List.of(), List.of(), List.of(), AgentOptions.NONE,
        UpdateOptions.NONE);

    private static volatile DBPCompanyPolicy current = NONE;

    /**
     * The most the user may allow for a tool of Chromite Agent, from the milder to the stricter one. The values are those of
     * the user's own tool permissions.
     */
    public enum ToolLimit {
        CONFIRM,
        BLOCKED
    }

    /**
     * What the policy sets for Chromite Agent and the MCP server.
     *
     * @param off          whether both are off
     * @param mcpServerOff whether the MCP server is off
     * @param providers    IDs of the AI providers the user may use, null when it is not limited
     * @param hosts        hosts AI requests may go to, null when it is not limited
     * @param tools        limits of the tools on every connection and without one, by tool ID or class ({@code @WRITE})
     */
    record AgentOptions(
        boolean off,
        boolean mcpServerOff,
        @Nullable Set<String> providers,
        @Nullable List<Pattern> hosts,
        @NotNull Map<String, ToolLimit> tools
    ) {
        static final AgentOptions NONE = new AgentOptions(false, false, null, null, Map.of());
    }

    /**
     * What the policy sets for updates of Chromite.
     *
     * @param folder the folder new versions come from instead of the update site, null for the site
     */
    record UpdateOptions(@Nullable Path folder) {
        static final UpdateOptions NONE = new UpdateOptions(null);
    }

    /**
     * What the policy forces on one connection.
     *
     * @param typeId     the ID of the forced connection type, null when the user's type stays
     * @param readOnly   whether the connection is read-only whatever the user set
     * @param agentTools limits of the tools of Chromite Agent on this connection
     */
    public record Verdict(@Nullable String typeId, boolean readOnly, @NotNull Map<String, ToolLimit> agentTools) {

        public static final Verdict NONE = new Verdict(null, false, Map.of());

        /**
         * Both verdicts together; this one's type wins.
         */
        @NotNull
        public Verdict and(@NotNull Verdict other) {
            return new Verdict(typeId != null ? typeId : other.typeId, readOnly || other.readOnly, stricter(agentTools, other.agentTools));
        }
    }

    /**
     * The options the policy sets on a connection type. An option that is not set (false, null, empty) stays the user's.
     *
     * @param name          the name of a type the company adds, null for a built-in one
     * @param autocommitOff whether the type's connections start in manual commit mode
     * @param agentTools    limits of the tools of Chromite Agent on the type's connections
     */
    public record TypeOptions(
        @NotNull String id,
        @Nullable String name,
        @Nullable String color,
        @Nullable String colorDark,
        boolean autocommitOff,
        boolean confirmExecute,
        boolean confirmDataChange,
        boolean typeNameBeforeWrites,
        @Nullable DBPWriteHours writeHours,
        boolean newConnectionsReadOnly,
        @NotNull Set<DBPDataSourcePermission> restrictions,
        @NotNull Map<String, ToolLimit> agentTools
    ) {
        /**
         * The type a company adds, with the options the user may change at their defaults.
         */
        @NotNull
        DBPConnectionType createType() {
            DBPConnectionType type = new DBPConnectionType(DBPConnectionType.DEFAULT_TYPE);
            type.setId(id);
            type.setName(name);
            type.setDescription(null);
            type.setColorLight(color);
            type.setColorDark(colorDark);
            return type;
        }
    }

    /**
     * A connection the company gives to every user.
     *
     * @param id         the ID of the connection: that of the file with a prefix, so that no connection of the user has it
     * @param host       null with {@code url}, or when the database needs none (a file)
     * @param user       the user name before the user enters their own, null when the policy gives none
     * @param authModel  the ID of the authentication kind, null for the driver's own
     * @param typeId     the ID of the connection type, null for the default one
     * @param folder     the path of the server group, null for the top level
     */
    public record ConnectionOptions(
        @NotNull String id,
        @NotNull String name,
        @NotNull String providerId,
        @NotNull String driverId,
        @Nullable String host,
        @Nullable Integer port,
        @Nullable String database,
        @Nullable String url,
        @Nullable String user,
        @Nullable String authModel,
        @Nullable String typeId,
        boolean readOnly,
        @Nullable String folder
    ) {
    }

    @Nullable
    private final Path file;
    @Nullable
    private final String name;
    @Nullable
    private final String error;
    private final Map<String, TypeOptions> types;
    private final List<DBPCompanyPolicyRule> rules;
    private final Map<String, ConnectionOptions> connections;
    private final AgentOptions agent;
    @Nullable
    private final UpdateOptions updates;

    DBPCompanyPolicy(
        @Nullable Path file,
        @Nullable String name,
        @Nullable String error,
        @NotNull List<TypeOptions> types,
        @NotNull List<DBPCompanyPolicyRule> rules,
        @NotNull List<ConnectionOptions> connections,
        @NotNull AgentOptions agent,
        @Nullable UpdateOptions updates
    ) {
        this.file = file;
        this.name = name;
        this.error = error;
        this.types = new LinkedHashMap<>();
        for (TypeOptions type : types) {
            this.types.put(type.id(), type);
        }
        this.rules = rules;
        this.connections = new LinkedHashMap<>();
        for (ConnectionOptions connection : connections) {
            this.connections.put(connection.id(), connection);
        }
        this.agent = agent;
        this.updates = updates;
    }

    /**
     * Reads the policy of this run. Called once by the application at start, before connections and connection types are
     * read: a changed file counts from the next start.
     */
    public static void load(@NotNull Path file) {
        DBPCompanyPolicy policy = DBPCompanyPolicyReader.read(file);
        if (policy == null) {
            return;
        }
        if (policy.error != null) {
            log.error("Company policy " + file + " can't be used: " + policy.error);
        } else {
            log.info("Company policy " + file + ": " + policy.types.size() + " connection types, " + policy.rules.size() + " connection rules, "
                + policy.connections.size() + " connections");
        }
        current = policy;
    }

    @NotNull
    public static DBPCompanyPolicy getCurrent() {
        return current;
    }

    /**
     * The policy file, null when this computer has none.
     */
    @Nullable
    public Path getFile() {
        return file;
    }

    /**
     * The policy's name for the user: the name in the file, else the file name. Empty without a policy.
     */
    @NotNull
    public String getName() {
        return name != null ? name : file == null ? "" : file.getFileName().toString();
    }

    /**
     * Why the file can't be used, with the position in it; null when it can or there is none.
     */
    @Nullable
    public String getError() {
        return error;
    }

    /**
     * What tells the user that nothing is written because the file can't be used, or null.
     */
    @Nullable
    public String getUnusableText() {
        return error == null ? null : NLS.bind(ModelMessages.company_policy_unusable_refused, file);
    }

    /**
     * Whether it is known where new versions of Chromite come from: not when the file can't tell it. A file with an error
     * elsewhere still tells it.
     */
    public boolean isUpdateSourceKnown() {
        return updates != null;
    }

    /**
     * The folder new versions of Chromite come from instead of the update site, or null.
     */
    @Nullable
    public Path getUpdateFolder() {
        return updates == null ? null : updates.folder();
    }

    /**
     * What the policy sets on the connection type, or null when nothing.
     */
    @Nullable
    public TypeOptions getTypeOptions(@NotNull String typeId) {
        return types.get(typeId);
    }

    /**
     * Adds the types the company gives to the types of the user, unless the user's file has them already.
     */
    public void addTypes(@NotNull Map<String, DBPConnectionType> target) {
        for (TypeOptions type : types.values()) {
            if (type.name() != null) {
                target.computeIfAbsent(type.id(), id -> type.createType());
            }
        }
    }

    /**
     * The types as the user's file has them: without the policy's options, and without the company's types of which the user
     * changed nothing.
     */
    @NotNull
    public List<DBPConnectionType> getUserTypes(@NotNull Collection<DBPConnectionType> connectionTypes) {
        return connectionTypes.stream()
            .filter(type -> {
                TypeOptions options = types.get(type.getId());
                return options == null || options.name() == null || !options.createType().equals(type);
            })
            .map(DBPConnectionType::withoutPolicy)
            .toList();
    }

    /**
     * The connections the company gives, by their ID.
     */
    @NotNull
    public Map<String, ConnectionOptions> getConnections() {
        return connections;
    }

    /**
     * Whether the company gives the connection: the user changes only their login and how it is shown.
     */
    public static boolean isPolicyConnection(@NotNull DBPDataSourceContainer container) {
        return current.connections.containsKey(container.getId());
    }

    /**
     * Whether {@link #judge} can force anything on a connection.
     */
    public boolean isJudging() {
        return error != null || !rules.isEmpty() || !connections.isEmpty();
    }

    /**
     * Judges a connection by its configuration as the user entered it.
     *
     * @param container the connection, for the variables in the configuration
     */
    @NotNull
    public Verdict judge(
        @NotNull DBPDataSourceContainer container,
        @NotNull DBPDriver driver,
        @NotNull DBPConnectionConfiguration configuration
    ) {
        if (error != null) {
            return new Verdict(null, true, Map.of());
        }
        ConnectionOptions given = connections.get(container.getId());
        if (rules.isEmpty() && given == null) {
            return Verdict.NONE;
        }
        DBPCompanyPolicyRule.Target target = DBPCompanyPolicyRule.Target.of(container, driver, configuration);
        String typeId = null;
        boolean readOnly = false;
        Map<String, ToolLimit> agentTools = Map.of();
        for (DBPCompanyPolicyRule rule : rules) {
            if (rule.matches(target)) {
                // The later rule wins: a file reads from the general rule to the exception
                typeId = rule.typeId() != null ? rule.typeId() : typeId;
                readOnly |= rule.readOnly();
                agentTools = stricter(agentTools, rule.agentTools());
            }
        }
        if (given != null) {
            readOnly |= given.readOnly();
            if (given.typeId() != null && (typeId == null || !isAsStrict(typeId, given.typeId()))) {
                typeId = given.typeId();
            }
        }
        return new Verdict(typeId, readOnly, agentTools);
    }

    /**
     * Whether a connection type protects at least as much as another one in everything it protects: only then a rule changes
     * the type of a connection the company gives.
     */
    private boolean isAsStrict(@NotNull String typeId, @NotNull String otherId) {
        DBPDataSourceProviderRegistry registry = DBWorkbench.getPlatform().getDataSourceProviderRegistry();
        DBPConnectionType type = registry.getConnectionType(typeId, DBPConnectionType.DEFAULT_TYPE);
        DBPConnectionType other = registry.getConnectionType(otherId, DBPConnectionType.DEFAULT_TYPE);
        Map<String, ToolLimit> tools = getAgentTools(typeId);
        return (!type.isAutocommit() || other.isAutocommit())
            && (type.isConfirmExecute() || !other.isConfirmExecute())
            && (type.isConfirmDataChange() || !other.isConfirmDataChange())
            && (type.isTypeNameBeforeWrites() || !other.isTypeNameBeforeWrites())
            && (other.getWriteHours() == null || other.getWriteHours().equals(type.getWriteHours()))
            && Arrays.stream(DBPDataSourcePermission.values())
                .allMatch(permission -> !type.hasModifyPermission(permission) || other.hasModifyPermission(permission))
            && stricter(tools, getAgentTools(otherId)).equals(tools);
    }

    @NotNull
    private Map<String, ToolLimit> getAgentTools(@NotNull String typeId) {
        TypeOptions type = types.get(typeId);
        return type == null ? Map.of() : type.agentTools();
    }

    /**
     * What tells the user that the company policy turns Chromite Agent (with {@code @ai} and the MCP server) off, or null.
     */
    @Nullable
    public static String getAgentRefusal() {
        return current.error != null ? NLS.bind(ModelMessages.company_policy_unusable_agent, current.file)
            : current.agent.off() ? ModelMessages.company_policy_agent_off : null;
    }

    public static boolean isMcpServerOff() {
        return getAgentRefusal() != null || current.agent.mcpServerOff();
    }

    /**
     * Whether the user may use the AI provider.
     *
     * @param takesAddress whether the provider goes to an address of the user's settings, which {@link #isAgentHostAllowed}
     *                     judges. One that does not goes to its own service: when the policy limits the hosts, it has to be
     *                     among the providers by name
     */
    public static boolean isAgentProviderAllowed(@NotNull String providerId, boolean takesAddress) {
        Set<String> providers = current.agent.providers();
        return providers != null ? providers.contains(providerId) : takesAddress || current.agent.hosts() == null;
    }

    /**
     * Whether AI requests may go to the host.
     *
     * @param host null when the address has none, which no pattern allows
     */
    public static boolean isAgentHostAllowed(@Nullable String host) {
        List<Pattern> hosts = current.agent.hosts();
        return hosts == null || host != null
            && hosts.stream().anyMatch(pattern -> pattern.matcher(DBPCompanyPolicyRule.normalizeHost(host)).matches());
    }

    /**
     * The most the user may allow for calls of a tool of Chromite Agent, or null when the policy does not limit them: the
     * strictest of the limits of the tool and of its class, for all connections, the connection's type and the connection.
     *
     * @param container the connection of the calls, null for calls without one
     * @param classKey  the class of the calls as the policy names it ({@code @WRITE})
     */
    @Nullable
    public static ToolLimit getToolLimit(@Nullable DBPDataSourceContainer container, @NotNull String toolId, @NotNull String classKey) {
        Map<String, ToolLimit> limits = current.agent.tools();
        if (container != null) {
            DBPConnectionConfiguration configuration = container.getConnectionConfiguration();
            limits = stricter(limits, current.getAgentTools(configuration.getConnectionType().getId()));
            limits = stricter(limits, configuration.getPolicyVerdict().agentTools());
        }
        return stricter(limits.get(toolId), limits.get(classKey));
    }

    @NotNull
    private static Map<String, ToolLimit> stricter(@NotNull Map<String, ToolLimit> one, @NotNull Map<String, ToolLimit> other) {
        if (one.isEmpty() || other.isEmpty()) {
            return one.isEmpty() ? other : one;
        }
        Map<String, ToolLimit> result = new HashMap<>(one);
        other.forEach((key, limit) -> result.merge(key, limit, DBPCompanyPolicy::stricter));
        return result;
    }

    @Nullable
    private static ToolLimit stricter(@Nullable ToolLimit one, @Nullable ToolLimit other) {
        return one == null || other != null && other.compareTo(one) > 0 ? other : one;
    }

    /**
     * Whether the company policy makes the connection read-only, whatever the user set.
     */
    public static boolean isReadOnly(@NotNull DBPDataSourceContainer container) {
        return current.error != null || container.getConnectionConfiguration().getPolicyVerdict().readOnly();
    }

    /**
     * What tells the user that the company policy makes the connection read-only; null when it does not (the connection may
     * still be read-only by the user's setting). The policy is named also when the user set read-only too: turning that off
     * would not help.
     */
    @Nullable
    public static String getReadOnlyRefusal(@NotNull DBPDataSourceContainer container) {
        if (!isReadOnly(container)) {
            return null;
        }
        String unusableText = current.getUnusableText();
        return unusableText != null ? unusableText : NLS.bind(ModelMessages.company_policy_read_only_refused, container.getName());
    }
}
