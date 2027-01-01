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
package com.seizia.chromite.tools.compare.schema;

import com.seizia.chromite.model.DBUtils;
import com.seizia.chromite.model.runtime.DBRProgressMonitor;
import com.seizia.chromite.model.struct.DBSEntity;
import com.seizia.chromite.model.struct.DBSObject;
import org.jkiss.code.NotNull;
import org.jkiss.code.Nullable;
import org.jkiss.dbeaver.DBException;
import org.jkiss.utils.CommonUtils;

import java.util.ArrayList;
import java.util.Collection;
import java.util.HashSet;
import java.util.List;
import java.util.Objects;
import java.util.Set;
import java.util.stream.Collectors;

/**
 * Row security of a table for the compare: what the driver's hidden properties say of it, and its statements (PostgreSQL).
 *
 * 설계: 드라이버 번들에 기대지 않으려고 숨은 속성으로 읽는다. 속성이 없는 드라이버에는 아무 질의도 가지 않는다.
 * 정책의 한 부분이라도 읽지 못했으면 오류다: 역할이 없는 CREATE POLICY는 모두에게 적용되고, 종류를 모르면 좁히는 정책인지 넓히는 정책인지 모른다.
 *
 * 변경 이력:
 * - 2027-01-02 최초 작성 (작업 1399, docs/chromite/schema-compare.md "PostgreSQL의 행 보안")
 */
final class RowSecurity {

    /**
     * Row security applies to the table.
     */
    static final String ENABLE = "ENABLE"; //$NON-NLS-1$
    /**
     * It applies to the table's owner too.
     */
    private static final String FORCE = "FORCE"; //$NON-NLS-1$

    private static final String PROP_ROW_SECURITY = "rowSecurity"; //$NON-NLS-1$
    private static final String PROP_POLICIES = "schemaPolicies"; //$NON-NLS-1$
    private static final String PROP_ROLE_NAMES = "roleNames"; //$NON-NLS-1$
    // Every login. The server takes no role of this name
    private static final String ROLE_PUBLIC = "public"; //$NON-NLS-1$
    private static final String TYPE_PERMISSIVE = "PERMISSIVE"; //$NON-NLS-1$

    private RowSecurity() {
    }

    /**
     * A policy as the server describes it.
     *
     * @param permissive whether it lets rows through; a restrictive one takes some of them away again
     * @param roles      quoted, in the order of their names
     */
    record Policy(
        @NotNull DBSObject object,
        boolean permissive,
        @NotNull String event,
        @NotNull Set<String> roleNames,
        @NotNull List<String> roles,
        @NotNull String using,
        @NotNull String check
    ) {
        @NotNull
        String getName() {
            return object.getName();
        }

        /**
         * What it is and whom it is for, all but its conditions.
         */
        @NotNull
        String getHead() {
            return "AS " + (permissive ? TYPE_PERMISSIVE : "RESTRICTIVE") + " FOR " + event + getRolesClause(); //$NON-NLS-1$ //$NON-NLS-2$ //$NON-NLS-3$
        }

        @NotNull
        String getConditions() {
            return (getUsingClause(using) + getCheckClause(check)).strip();
        }

        @NotNull
        private String getRolesClause() {
            return " TO " + String.join(", ", roles); //$NON-NLS-1$ //$NON-NLS-2$
        }

        /**
         * The roles that are not among these.
         */
        @NotNull
        List<String> getMissingRoles(@NotNull Set<String> names) {
            return roleNames.stream().filter(name -> !ROLE_PUBLIC.equals(name) && !names.contains(name)).sorted().toList();
        }

        /**
         * The same policy with its conditions as they are in the target.
         */
        @NotNull
        Policy remap(@NotNull SchemaNameMapper names) {
            return new Policy(object, permissive, event, roleNames, roles, names.remap(using), names.remap(check));
        }
    }

    @NotNull
    private static String getUsingClause(@NotNull String condition) {
        return condition.isEmpty() ? "" : " USING (" + condition + ")"; //$NON-NLS-1$ //$NON-NLS-2$ //$NON-NLS-3$
    }

    @NotNull
    private static String getCheckClause(@NotNull String condition) {
        return condition.isEmpty() ? "" : " WITH CHECK (" + condition + ")"; //$NON-NLS-1$ //$NON-NLS-2$ //$NON-NLS-3$
    }

    /**
     * {@link #ENABLE} and {@link #FORCE} as the table has them, null when the driver reads no row security from this server.
     */
    @Nullable
    static List<String> readClauses(@NotNull DBRProgressMonitor monitor, @NotNull DBSEntity table) throws DBException {
        return SchemaComparer.readHiddenProperty(monitor, table, PROP_ROW_SECURITY) instanceof Collection<?> clauses
            ? clauses.stream().map(String::valueOf).toList() : null;
    }

    /**
     * The policies of a table, which the driver reads with those of the whole schema.
     *
     * @throws DBException also when a part of one is unread
     */
    @NotNull
    static List<Policy> readPolicies(@NotNull DBRProgressMonitor monitor, @NotNull DBSEntity table) throws DBException {
        List<Policy> policies = new ArrayList<>();
        if (SchemaComparer.readHiddenProperty(monitor, table, PROP_POLICIES) instanceof Collection<?> objects) {
            for (Object object : objects) {
                policies.add(readPolicy(monitor, (DBSObject) object));
            }
        }
        return policies;
    }

    @NotNull
    static Policy readPolicy(@NotNull DBRProgressMonitor monitor, @NotNull DBSObject policy) throws DBException {
        Object type = SchemaComparer.readHiddenProperty(monitor, policy, "type"); //$NON-NLS-1$
        Object event = SchemaComparer.readHiddenProperty(monitor, policy, "event"); //$NON-NLS-1$
        List<DBSObject> roles = new ArrayList<>();
        if (SchemaComparer.readHiddenProperty(monitor, policy, "roles") instanceof Collection<?> objects) { //$NON-NLS-1$
            for (Object object : objects) {
                roles.add((DBSObject) object);
            }
        }
        if (type == null || event == null || roles.isEmpty()) {
            throw new DBException("Policy '" + policy.getName() + "' could not be read");
        }
        return new Policy(
            policy,
            TYPE_PERMISSIVE.equals(type.toString()),
            event.toString(),
            roles.stream().map(DBSObject::getName).collect(Collectors.toSet()),
            roles.stream().map(DBUtils::getQuotedIdentifier).sorted().toList(),
            CommonUtils.toString(SchemaComparer.readHiddenProperty(monitor, policy, "using")), //$NON-NLS-1$
            CommonUtils.toString(SchemaComparer.readHiddenProperty(monitor, policy, "check"))); //$NON-NLS-1$
    }

    /**
     * The names of the roles that the server of this schema has now.
     */
    @NotNull
    static Set<String> readRoleNames(@NotNull DBRProgressMonitor monitor, @NotNull DBSObject schema) throws DBException {
        Set<String> names = new HashSet<>();
        if (SchemaComparer.readHiddenProperty(monitor, schema, PROP_ROLE_NAMES) instanceof Collection<?> roles) {
            roles.forEach(name -> names.add(String.valueOf(name)));
        }
        return names;
    }

    /**
     * One {@code ALTER TABLE} that turns these clauses on or off.
     */
    @NotNull
    static String getAlterTable(@NotNull String tableName, @NotNull List<String> clauses, boolean on) {
        return "ALTER TABLE " + tableName + " " + clauses.stream() //$NON-NLS-1$ //$NON-NLS-2$
            .map(clause -> (on ? clause : FORCE.equals(clause) ? "NO FORCE" : "DISABLE") + " ROW LEVEL SECURITY") //$NON-NLS-1$ //$NON-NLS-2$ //$NON-NLS-3$
            .collect(Collectors.joining(", ")); //$NON-NLS-1$
    }

    @NotNull
    static String getCreatePolicy(@NotNull String tableName, @NotNull Policy policy) {
        return "CREATE POLICY " + getNameClause(tableName, policy.object()) + " " + policy.getHead() //$NON-NLS-1$ //$NON-NLS-2$
            + getUsingClause(policy.using()) + getCheckClause(policy.check());
    }

    @NotNull
    static String getDropPolicy(@NotNull String tableName, @NotNull DBSObject policy) {
        return "DROP POLICY " + getNameClause(tableName, policy); //$NON-NLS-1$
    }

    @NotNull
    private static String getNameClause(@NotNull String tableName, @NotNull DBSObject policy) {
        return DBUtils.getQuotedIdentifier(policy) + " ON " + tableName; //$NON-NLS-1$
    }

    /**
     * The statement that gives a policy of the target what the source has. {@code ALTER POLICY} can neither change its command and
     * whether it is permissive, nor take a condition away: the policy is made again then, in one statement, as the table would
     * be without it between two.
     */
    @NotNull
    static String getChangePolicy(@NotNull String tableName, @NotNull Policy source, @NotNull Policy target) {
        if (source.permissive() != target.permissive() || !source.event().equals(target.event())
            || source.using().isEmpty() && !target.using().isEmpty() || source.check().isEmpty() && !target.check().isEmpty()) {
            String body = "\nBEGIN\n" + getDropPolicy(tableName, target.object()) + ";\n" //$NON-NLS-1$ //$NON-NLS-2$
                + getCreatePolicy(tableName, source) + ";\nEND\n"; //$NON-NLS-1$
            String tag = "$policy$"; //$NON-NLS-1$
            for (int i = 1; body.contains(tag); i++) {
                tag = "$policy" + i + "$"; //$NON-NLS-1$ //$NON-NLS-2$
            }
            return "DO " + tag + body + tag; //$NON-NLS-1$
        }
        return "ALTER POLICY " + getNameClause(tableName, target.object()) //$NON-NLS-1$
            + (source.roleNames().equals(target.roleNames()) ? "" : source.getRolesClause()) //$NON-NLS-1$
            + (Objects.equals(source.using(), target.using()) ? "" : getUsingClause(source.using())) //$NON-NLS-1$
            + (Objects.equals(source.check(), target.check()) ? "" : getCheckClause(source.check())); //$NON-NLS-1$
    }
}
