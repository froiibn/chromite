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
import org.eclipse.osgi.util.NLS;
import org.jkiss.code.NotNull;
import org.jkiss.code.Nullable;

import java.nio.file.Path;
import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * The company policy of this computer: limits an administrator gives in a file, which the user can't change.
 *
 * 설계: 정책은 사용자의 설정을 고치지 않고 설정을 읽을 때 겹쳐진다. 그래서 사용자 파일에는 사용자가 정한 값만 있고, 정책 파일을 지우면 그 값이
 * 돌아온다. 겹치는 곳은 두 군데다: 연결 유형의 옵션은 {@link DBPConnectionType}의 getter가, 연결에 강제되는 유형과 읽기 전용은 연결이
 * {@link #judge}에 묻는다. 사용자의 값이 필요한 저장·내보내기만 {@link DBPConnectionType#withoutPolicy()}와
 * {@link DBPConnectionConfiguration#getOwnConnectionType()}을 쓴다. 새로 쓰는 코드가 평소의 getter를 부르면 정책이 걸리는 쪽이 되게 한 것이다.
 * 판정은 저장하지 않고 물을 때마다 한다: 연결 파일을 고치거나 가져와도 다음 물음부터 규칙이 맞는다.
 * 파일이 있는데 쓸 수 없으면 {@link #getError()}가 있고, 모든 연결이 쓰기를 거절한다.
 *
 * 변경 이력:
 * - 2026-12-26 최초 작성 (작업 738, docs/chromite/company-policy.md)
 */
public final class DBPCompanyPolicy {

    private static final Log log = Log.getLog(DBPCompanyPolicy.class);

    private static final DBPCompanyPolicy NONE = new DBPCompanyPolicy(null, null, null, List.of(), List.of());

    private static volatile DBPCompanyPolicy current = NONE;

    /**
     * What the policy forces on one connection.
     *
     * @param typeId   the ID of the forced connection type, null when the user's type stays
     * @param readOnly whether the connection is read-only whatever the user set
     */
    public record Verdict(@Nullable String typeId, boolean readOnly) {

        public static final Verdict NONE = new Verdict(null, false);

        /**
         * Both verdicts together; this one's type wins.
         */
        @NotNull
        public Verdict and(@NotNull Verdict other) {
            return new Verdict(typeId != null ? typeId : other.typeId, readOnly || other.readOnly);
        }
    }

    /**
     * The options the policy sets on a connection type. An option that is not set (false, null, empty) stays the user's.
     *
     * @param name          the name of a type the company adds, null for a built-in one
     * @param autocommitOff whether the type's connections start in manual commit mode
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
        @NotNull Set<DBPDataSourcePermission> restrictions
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

    @Nullable
    private final Path file;
    @Nullable
    private final String name;
    @Nullable
    private final String error;
    private final Map<String, TypeOptions> types;
    private final List<DBPCompanyPolicyRule> rules;

    DBPCompanyPolicy(
        @Nullable Path file,
        @Nullable String name,
        @Nullable String error,
        @NotNull List<TypeOptions> types,
        @NotNull List<DBPCompanyPolicyRule> rules
    ) {
        this.file = file;
        this.name = name;
        this.error = error;
        this.types = new LinkedHashMap<>();
        for (TypeOptions type : types) {
            this.types.put(type.id(), type);
        }
        this.rules = rules;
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
            log.info("Company policy " + file + ": " + policy.types.size() + " connection types, " + policy.rules.size() + " connection rules");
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
     * Whether {@link #judge} can force anything on a connection.
     */
    public boolean isJudging() {
        return error != null || !rules.isEmpty();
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
            return new Verdict(null, true);
        }
        if (rules.isEmpty()) {
            return Verdict.NONE;
        }
        DBPCompanyPolicyRule.Target target = DBPCompanyPolicyRule.Target.of(container, driver, configuration);
        String typeId = null;
        boolean readOnly = false;
        for (DBPCompanyPolicyRule rule : rules) {
            if (rule.matches(target)) {
                // The later rule wins: a file reads from the general rule to the exception
                typeId = rule.typeId() != null ? rule.typeId() : typeId;
                readOnly |= rule.readOnly();
            }
        }
        return new Verdict(typeId, readOnly);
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
