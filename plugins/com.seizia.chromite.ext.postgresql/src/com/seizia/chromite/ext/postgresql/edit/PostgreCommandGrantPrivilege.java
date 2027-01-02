/*
 * DBeaver - Universal Database Manager
 * Copyright (C) 2010-2026 DBeaver Corp and others
 * Modifications Copyright (C) 2026-2027 Chromite contributors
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
package com.seizia.chromite.ext.postgresql.edit;

import org.jkiss.code.NotNull;
import org.jkiss.code.Nullable;
import com.seizia.chromite.ext.postgresql.PostgreConstants;
import com.seizia.chromite.ext.postgresql.PostgreUtils;
import com.seizia.chromite.ext.postgresql.model.*;
import com.seizia.chromite.model.DBPEvaluationContext;
import com.seizia.chromite.model.DBUtils;
import com.seizia.chromite.model.edit.DBECommand;
import com.seizia.chromite.model.edit.DBEPersistAction;
import com.seizia.chromite.model.exec.DBCExecutionContext;
import com.seizia.chromite.model.impl.edit.DBECommandAbstract;
import com.seizia.chromite.model.impl.edit.SQLDatabasePersistAction;
import com.seizia.chromite.model.navigator.DBNDatabaseFolder;
import com.seizia.chromite.model.runtime.DBRProgressMonitor;
import com.seizia.chromite.model.struct.DBSObject;
import org.jkiss.utils.CommonUtils;

import java.util.*;
import java.util.stream.Collectors;

/**
 * Grant/Revoke privilege command
 *
 * 변경 이력:
 * - 2026-12-29 Chromite: 서버의 이름은 따옴표로 싸인 것처럼 보여도 다시 쌈. 다른 객체를 가리켰다 (작업 869 PR 2,
 *   docs/chromite/model-fixes.md "따옴표로 싸인 것처럼 보이는 이름")
 * - 2027-01-02 Chromite: GRANT OPTION이 있는 권한과 없는 권한을 다른 문장으로 쓰고, 열 권한은 권한마다 열을 쓰며, "PUBLIC"이라는 역할과 모두를
 *   구별함. 원본보다 많거나 적은 권한을 주었다 (작업 1460, docs/chromite/postgresql-ddl-permissions.md)
 */
public class PostgreCommandGrantPrivilege extends DBECommandAbstract<PostgrePrivilegeOwner> {
    private final boolean grant;
    private final PostgrePrivilege privilege;
    private final Set<PostgrePrivilegeType> privilegeTypes;
    private final DBSObject privilegeOwner;

    public PostgreCommandGrantPrivilege(@NotNull PostgrePrivilegeOwner user, boolean grant, @NotNull DBSObject privilegeOwner, @NotNull PostgrePrivilege privilege, @Nullable PostgrePrivilegeType[] privilegeTypes) {
        super(user, grant ? "Grant" : "Revoke");
        this.grant = grant;
        this.privilege = privilege;
        this.privilegeTypes = new HashSet<>();
        this.privilegeOwner = privilegeOwner;

        if (privilegeTypes != null) {
            this.privilegeTypes.addAll(Arrays.asList(privilegeTypes));
        } else {
            // Expand PostgrePrivilegeType.ALL to simplify command merging later
            for (PostgrePrivilegeType type : getObject().getDataSource().getSupportedPrivilegeTypes()) {
                if (type.supportsType(privilegeOwner.getClass())) {
                    this.privilegeTypes.add(type);
                }
            }
        }
    }

    @Nullable
    @Override
    public DBEPersistAction[] getPersistActions(@NotNull DBRProgressMonitor monitor, @NotNull DBCExecutionContext executionContext, @NotNull Map<String, Object> options) {
        if (privilegeTypes.isEmpty()) {
            return new DBEPersistAction[0];
        }

        // WITH GRANT OPTION belongs to a whole statement
        Set<PostgrePrivilegeType> plain = new LinkedHashSet<>(privilegeTypes);
        Set<PostgrePrivilegeType> grantable = new LinkedHashSet<>();
        if (grant) {
            plain.removeIf(type -> CommonUtils.isBitSet(privilege.getPermission(type), PostgrePrivilege.WITH_GRANT_OPTION) && grantable.add(type));
        }
        List<DBEPersistAction> actions = new ArrayList<>();
        if (!plain.isEmpty()) {
            actions.add(makeAction(plain, false, options));
        }
        if (!grantable.isEmpty()) {
            actions.add(makeAction(grantable, true, options));
        }
        return actions.toArray(new DBEPersistAction[0]);
    }

    @NotNull
    private DBEPersistAction makeAction(
        @NotNull Set<PostgrePrivilegeType> types,
        boolean withGrantOption,
        @NotNull Map<String, Object> options
    ) {
        PostgrePrivilegeOwner object = getObject();
        String objectName = "", roleName;
        String roleType = null;
        if (object instanceof PostgreRole role) {
            roleName = role.isPersisted() ? getGranteeName(object, role.getName()) : DBUtils.getQuotedIdentifier(role);
            if (privilegeOwner instanceof PostgreProcedure) {
                objectName = ((PostgreProcedure) privilegeOwner).getFullQualifiedSignature();
            } else if (privilege instanceof PostgreRolePrivilege) {
                objectName = ((PostgreRolePrivilege) privilege).getFullObjectName();
            }
            roleType = role.getSpecificRoleType();
        } else {
            PostgreObjectPrivilege permission = (PostgreObjectPrivilege) this.privilege;
            if (permission.getGrantee() != null) {
                roleName = getGranteeName(object, permission.getGrantee().getRoleName());
                roleType = permission.getGrantee().getRoleType();
            } else {
                roleName = "";
            }
            objectName = PostgreUtils.getObjectUniqueName(object, options);
        }

        String objectType;
        if (privilege instanceof PostgreRolePrivilege) {
            if (privilegeOwner instanceof PostgreProcedure) {
                if (((PostgreProcedure) privilegeOwner).getKind() == PostgreProcedureKind.p) {
                    ((PostgreRolePrivilege) privilege).setKind(PostgrePrivilegeGrant.Kind.PROCEDURE);
                }
            }
            objectType = ((PostgreRolePrivilege) privilege).getKind().name();
        } else {
            objectType = PostgreUtils.getObjectTypeName(object);
        }

        String grantedCols = "", grantedTypedObject;
        if (object instanceof PostgreTableColumn) {
            // Without it the privilege is for the whole table
            grantedCols = "(" + DBUtils.getQuotedIdentifier(object) + ")";
            grantedTypedObject = ((PostgreTableColumn) object).getTable().getFullyQualifiedName(DBPEvaluationContext.DDL);
        } else if (privilege instanceof PostgreDefaultPrivilege) {
            PostgrePrivilegeGrant.Kind underKind = ((PostgreDefaultPrivilege) privilege).getUnderKind();
            if (underKind == PostgrePrivilegeGrant.Kind.TYPE) {
                grantedTypedObject = "TYPES";
            } else if (underKind == PostgrePrivilegeGrant.Kind.SEQUENCE) {
                grantedTypedObject = "SEQUENCES";
            } else if (underKind == PostgrePrivilegeGrant.Kind.FUNCTION) {
                grantedTypedObject = "FUNCTIONS";
            } else {
                grantedTypedObject = "TABLES";
            }
        } else {
            grantedTypedObject = objectType + " " + objectName;
        }

        StringBuilder ddl = new StringBuilder();
        if (privilege instanceof PostgreDefaultPrivilege dp) {
            ddl.append("ALTER DEFAULT PRIVILEGES");
            if (dp.getGrantor() != null) {
                ddl.append(" FOR ROLE ").append(dp.getDataSource().getSQLDialect().getQuotedObjectName(dp.getGrantor().getRoleName()));
            }
            ddl.append(" IN SCHEMA ").append(DBUtils.getQuotedIdentifier(privilege.getOwner())).append(" ");
        }
        ddl.append(grant ? "GRANT " : "REVOKE ");
        if (isAllPrivileges(types)) {
            ddl.append(PostgrePrivilegeType.ALL.name()).append(grantedCols);
        } else {
            ddl.append(types.stream().map(Enum::name).collect(Collectors.joining(grantedCols + ", ", "", grantedCols)));
        }
        ddl.append(" ON ").append(grantedTypedObject);
        ddl.append(grant ? " TO" : " FROM");
        if (roleType != null) {
            ddl.append(" ").append(roleType.toUpperCase());
        }
        ddl.append(" ").append(roleName);
        if (withGrantOption) {
            ddl.append(" WITH GRANT OPTION");
        }
        return new SQLDatabasePersistAction(grant ? "Grant" : "Revoke", ddl.toString());
    }

    @Nullable
    @Override
    public DBECommand<?> merge(@Nullable DBECommand<?> prevCommand, @NotNull Map<Object, Object> userParams) {
        // In order to properly merge grant/revoke commands, we need to capture
        // the first one which grants and one which revokes and merge privileges
        // from other commands into them. Other commands are consumed later in process.

        final String grantCommandId = makeUniqueName("grant");
        final String revokeCommandId = makeUniqueName("revoke");
        final String mergedCommandId = makeUniqueName("merged") + "#" + hashCode();

        userParams.putIfAbsent(grant ? grantCommandId : revokeCommandId, this);

        final PostgreCommandGrantPrivilege grantCommand = (PostgreCommandGrantPrivilege) userParams.get(grantCommandId);
        final PostgreCommandGrantPrivilege revokeCommand = (PostgreCommandGrantPrivilege) userParams.get(revokeCommandId);

        if (!userParams.containsKey(mergedCommandId)) {
            userParams.put(mergedCommandId, true);

            mergePrivilegeTypes(
                grantCommand != null ? grantCommand.privilegeTypes : Collections.emptySet(),
                revokeCommand != null ? revokeCommand.privilegeTypes : Collections.emptySet(),
                new ArrayList<>(privilegeTypes),
                grant
            );
        }

        return grant ? grantCommand : revokeCommand;
    }

    private void mergePrivilegeTypes(@NotNull Set<PostgrePrivilegeType> granted, @NotNull Set<PostgrePrivilegeType> revoked, @NotNull Collection<PostgrePrivilegeType> modified, boolean grant) {
        if (grant) {
            granted.removeAll(modified);
            modified.removeIf(revoked::remove);
            granted.addAll(modified);
        } else {
            revoked.removeAll(modified);
            modified.removeIf(granted::remove);
            revoked.addAll(modified);
        }
    }

    private boolean isAllPrivileges(@NotNull Set<PostgrePrivilegeType> types) {
        if (types.contains(PostgrePrivilegeType.ALL)) {
            return true;
        }
        Class<? extends DBSObject> ownerClass = null;
        if (privilegeOwner instanceof DBNDatabaseFolder) {
            ownerClass = ((DBNDatabaseFolder) privilegeOwner).getChildrenClass();
        }
        if (ownerClass == null) {
            ownerClass = privilegeOwner.getClass();
        }
        return !(privilege instanceof PostgreDefaultPrivilege) && types.containsAll(PostgreUtils.getAllPrivilegeTypes(getObject().getDataSource(), ownerClass));
    }

    @NotNull
    private String makeUniqueName(@NotNull String name) {
        return name + "#" + privilege.hashCode() + "#" + privilegeOwner.hashCode();
    }

    /**
     * Returns the grantee name for the generated DDL.
     * The PUBLIC pseudo-role is a PostgreSQL keyword and must never be quoted: {@code "PUBLIC"} is a role of that name. Only
     * the lower case name can't be one, the server reserves it.
     */
    @NotNull
    private static String getGranteeName(@NotNull PostgrePrivilegeOwner object, @NotNull String roleName) {
        if (PostgreConstants.PUBLIC_ROLE_NAME.equals(roleName)) {
            return PostgreConstants.PUBLIC_ROLE_NAME.toUpperCase();
        }
        return object.getDataSource().getSQLDialect().getQuotedObjectName(roleName);
    }
}
