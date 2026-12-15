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
package com.seizia.chromite.model.admin.security;

import com.seizia.chromite.ext.oracle.model.OracleDataSource;
import com.seizia.chromite.ext.oracle.model.OracleDataType;
import com.seizia.chromite.ext.oracle.model.OraclePackage;
import com.seizia.chromite.ext.oracle.model.OracleProcedurePackaged;
import com.seizia.chromite.ext.oracle.model.OracleRole;
import com.seizia.chromite.ext.oracle.model.OracleTableBase;
import com.seizia.chromite.ext.oracle.model.OracleTableColumn;
import com.seizia.chromite.ext.oracle.model.OracleUser;
import com.seizia.chromite.model.runtime.DBRProgressMonitor;
import com.seizia.chromite.model.struct.DBSObject;
import org.jkiss.code.NotNull;
import org.jkiss.code.Nullable;
import org.jkiss.dbeaver.DBException;
import org.jkiss.utils.CommonUtils;

import java.util.ArrayList;
import java.util.EnumMap;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.regex.Pattern;

/**
 * Oracle users and roles, their roles, system privileges and object privileges.
 *
 * 설계: 모델에는 사용자·역할을 읽는 {@code OracleUser}·{@code OracleRole}·{@code OraclePrivSystem}·{@code OraclePrivTable}만 있고 만들기·바꾸기
 * 관리자가 없다(ext.oracle {@code plugin.xml}의 objectManager에 사용자·역할이 없음). 사용자 만들기·지우기는 스키마 관리자
 * {@code OracleSchemaManager}(스키마 노드에서 {@code CREATE USER … IDENTIFIED BY}, {@code DROP USER … CASCADE})가 맡는다. SWT의 권한 탭도
 * 범용 편집기의 읽기 표였다. 그래서 다른 DB처럼 {@link SecurityDialect}의 "읽은 상태 → 고친 상태" 차이로 문을 만든다(Swing 보안 편집기 #49를
 * 그대로 쓴다). 문 모양은 Oracle SQL 참조의 CREATE/ALTER/DROP USER, CREATE/DROP ROLE, GRANT/REVOKE를 따른다.
 * <ul>
 *     <li>사용자: 암호({@code IDENTIFIED BY "…"}, 미리 보기는 가림, 비우면 새 사용자는 {@code NO AUTHENTICATION}), 계정 잠금
 *     ({@code ACCOUNT LOCK / UNLOCK}, 화면의 "계정 잠김"). 이름 바꾸기는 Oracle에 없어 막는다.</li>
 *     <li>역할 소속: {@code GRANT <role> TO …} / {@code REVOKE <role> FROM …}. 목록은 {@code DBA_ROLES} 전부(CONNECT, RESOURCE 같은 Oracle 역할 포함).</li>
 *     <li>시스템 권한: 보안 개체 목록의 데이터베이스 행(이름 = 현재 컨테이너, {@code SYS_CONTEXT('USERENV', 'CON_NAME')})이다. SQL Server의
 *     데이터베이스 권한처럼 {@code ON} 없는 GRANT이고, "권한 부여"는 {@code WITH ADMIN OPTION}이다. 종류는 {@code SYSTEM_PRIVILEGE_MAP}.</li>
 *     <li>객체 권한: 테이블·뷰·시퀀스·독립 함수·프로시저·패키지·형식({@code DBA_TAB_PRIVS})과 테이블·뷰의 열({@code DBA_COL_PRIVS},
 *     INSERT·UPDATE·REFERENCES, {@code GRANT UPDATE ("C") ON s.t TO u}). "권한 부여"는 {@code WITH GRANT OPTION}이다. 패키지 안의
 *     프로시저·함수는 패키지로 권한을 받으므로 따로 다루지 않는다. 객체 권한 REVOKE는 Oracle이 다시 준 권한까지 연쇄로 거두므로
 *     {@code CASCADE}를 붙이지 않는다(문법에 없음).</li>
 *     <li>거두기: Oracle에는 {@code REVOKE GRANT OPTION FOR}가 없고, REVOKE에는 열 목록이 없어 열 권한 하나만 거둘 수 없다(REVOKE는 그 권한을
 *     테이블과 모든 열에서 거둔다, Oracle Security Guide "Revoking Column-Selective Object Privileges"). 그래서 한 객체의 행(객체 자체와 그 열들)을
 *     묶어({@link #diffObjects}), 권한 부여만 끄거나 어느 한 곳에서라도 거두는 권한은 그 객체에서 한 번 {@code REVOKE}하고, 남아야 하는 곳(테이블과
 *     다른 열)에 다시 {@code GRANT}한다. 개체의 사용 권한 창은 한 행(테이블 또는 열 하나)만 편집하므로, 같은 테이블의 테이블 권한·다른 열 권한을 함께
 *     읽어 두었다가({@link #loadObjectPermissions}) 다시 줄 몫을 계산한다.</li>
 *     <li>지우기: {@code DROP USER}(CASCADE 없음 — 모델의 스키마 관리자와 달리 객체가 있으면 서버가 거부하고 오류를 보인다. 객체까지 지우려면
 *     스크립트를 쿼리 창으로 열어 CASCADE를 붙인다), {@code DROP ROLE}.</li>
 *     <li>새 이름: Oracle 규칙처럼 따옴표 없는 식별자로 쓸 수 있는 이름은 대문자로 바꾼다({@code chr_user} → {@code CHR_USER}). 그 밖의 이름은
 *     따옴표로 감싸 그대로 쓴다.</li>
 *     <li>읽기는 DBA 뷰({@code DBA_USERS}, {@code DBA_ROLES}, {@code DBA_ROLE_PRIVS}, {@code DBA_SYS_PRIVS}, {@code DBA_TAB_PRIVS},
 *     {@code DBA_COL_PRIVS}, {@code DBA_OBJECTS}, {@code DBA_TAB_COLUMNS})다. 사용자 관리는 DBA 작업이고, 못 읽으면 서버 오류가 그대로 보인다. ORACLE LICENSE GUARD: 모두 팩이 필요 없는 뷰다.</li>
 *     <li>목록에서 Oracle이 관리하는 사용자·역할({@code ORACLE_MAINTAINED = 'Y'}, 12c+)은 권한 받을 대상과 객체 목록에서 뺀다. 역할 소속 목록에는 둔다.</li>
 * </ul>
 * 디렉터리 같은 그 밖의 객체 권한과 23ai의 스키마 권한은 다루지 않는다(표에 나오지 않고 바꾸지도 않는다).
 *
 * 변경 이력:
 * - 2026-11-08 최초 작성: Oracle 사용자·역할·권한 (docs/chromite/swing-security.md "Oracle")
 * - 2026-12-15 패키지·형식·열 권한, 한 객체의 행을 묶어 거두고 다시 주기({@link #diffObjects}) (앱 변경 362)
 */
final class OracleSecurityDialect extends SecurityDialect {

    /**
     * A name Oracle keeps in upper case when it is written without quotes.
     */
    private static final Pattern UNQUOTED_NAME = Pattern.compile("[A-Za-z][A-Za-z0-9_$#]*"); //$NON-NLS-1$
    private static final String STATE_YES = "YES"; //$NON-NLS-1$
    /**
     * {@code DBA_OBJECTS.OBJECT_TYPE} values of the objects that have object privileges here ({@link #toKind}).
     */
    private static final String OBJECT_TYPES = "('TABLE', 'VIEW', 'SEQUENCE', 'FUNCTION', 'PROCEDURE', 'PACKAGE', 'TYPE')"; //$NON-NLS-1$

    private static final Map<Securable.Kind, List<String>> OBJECT_PRIVILEGES = new EnumMap<>(Securable.Kind.class);

    static {
        // Oracle SQL Language Reference, GRANT, "Object Privileges"
        OBJECT_PRIVILEGES.put(Securable.Kind.TABLE, List.of("SELECT", "READ", "INSERT", "UPDATE", "DELETE", "ALTER", "INDEX", //$NON-NLS-1$ //$NON-NLS-2$ //$NON-NLS-3$ //$NON-NLS-4$ //$NON-NLS-5$ //$NON-NLS-6$ //$NON-NLS-7$
            "REFERENCES", "DEBUG", "FLASHBACK")); //$NON-NLS-1$ //$NON-NLS-2$ //$NON-NLS-3$
        OBJECT_PRIVILEGES.put(Securable.Kind.VIEW, List.of("SELECT", "READ", "INSERT", "UPDATE", "DELETE", "REFERENCES", "DEBUG", //$NON-NLS-1$ //$NON-NLS-2$ //$NON-NLS-3$ //$NON-NLS-4$ //$NON-NLS-5$ //$NON-NLS-6$ //$NON-NLS-7$
            "FLASHBACK", "MERGE VIEW")); //$NON-NLS-1$ //$NON-NLS-2$
        OBJECT_PRIVILEGES.put(Securable.Kind.SEQUENCE, List.of("SELECT", "ALTER")); //$NON-NLS-1$ //$NON-NLS-2$
        OBJECT_PRIVILEGES.put(Securable.Kind.FUNCTION, List.of("EXECUTE", "DEBUG")); //$NON-NLS-1$ //$NON-NLS-2$
        OBJECT_PRIVILEGES.put(Securable.Kind.PROCEDURE, List.of("EXECUTE", "DEBUG")); //$NON-NLS-1$ //$NON-NLS-2$
        OBJECT_PRIVILEGES.put(Securable.Kind.PACKAGE, List.of("EXECUTE", "DEBUG")); //$NON-NLS-1$ //$NON-NLS-2$
        OBJECT_PRIVILEGES.put(Securable.Kind.TYPE, List.of("EXECUTE", "DEBUG", "UNDER")); //$NON-NLS-1$ //$NON-NLS-2$ //$NON-NLS-3$
        // "You can specify columns only when granting the INSERT, REFERENCES, or UPDATE privilege"
        OBJECT_PRIVILEGES.put(Securable.Kind.COLUMN, List.of("INSERT", "UPDATE", "REFERENCES")); //$NON-NLS-1$ //$NON-NLS-2$ //$NON-NLS-3$
    }

    @NotNull
    private final OracleDataSource dataSource;
    /**
     * System privilege names ({@code SYSTEM_PRIVILEGE_MAP}), read with the principal (the privilege list is asked in the EDT).
     */
    @NotNull
    private List<String> systemPrivileges = List.of();
    /**
     * The securable that system privileges are granted on: the current container (PDB) or database.
     */
    @Nullable
    private Securable database;
    /**
     * The other privileges by grantee on the table of the object whose permissions dialog is open (the table row and the
     * other column rows; for a table: its column rows), read with the object permissions: a column REVOKE takes them away too.
     */
    @NotNull
    private Map<String, PermissionGrid<Securable>> tableGrants = Map.of();

    OracleSecurityDialect(@NotNull DBSObject context, @NotNull OracleDataSource dataSource) {
        super(context);
        this.dataSource = dataSource;
    }

    @Override
    public boolean isPrincipal(@NotNull DBSObject object) {
        return object instanceof OracleUser || object instanceof OracleRole;
    }

    @Nullable
    @Override
    public SecurityPrincipal.Kind getNewPrincipalKind(@NotNull Class<?> folderChildrenClass) {
        if (OracleUser.class.isAssignableFrom(folderChildrenClass)) {
            return SecurityPrincipal.Kind.USER;
        }
        return OracleRole.class.isAssignableFrom(folderChildrenClass) ? SecurityPrincipal.Kind.ROLE : null;
    }

    @NotNull
    @Override
    public SecurityPrincipal loadPrincipal(@NotNull DBRProgressMonitor monitor, @NotNull DBSObject object) throws DBException {
        boolean user = object instanceof OracleUser;
        String name = object.getName();
        SecurityPrincipal principal = new SecurityPrincipal(user ? SecurityPrincipal.Kind.USER : SecurityPrincipal.Kind.ROLE, false, object, name);
        boolean[] found = new boolean[1];
        if (user) {
            query(monitor, "SELECT ACCOUNT_STATUS FROM DBA_USERS WHERE USERNAME = ?", resultSet -> { //$NON-NLS-1$
                found[0] = true;
                // OPEN, LOCKED, EXPIRED & LOCKED, LOCKED(TIMED), ...
                principal.setEnabled(!CommonUtils.notEmpty(resultSet.getString(1)).contains("LOCKED")); //$NON-NLS-1$
            }, name);
        } else {
            query(monitor, "SELECT ROLE FROM DBA_ROLES WHERE ROLE = ?", resultSet -> found[0] = true, name); //$NON-NLS-1$
        }
        if (!found[0]) {
            throw new DBException((user ? "User " : "Role ") + name + " does not exist"); //$NON-NLS-1$ //$NON-NLS-2$ //$NON-NLS-3$
        }
        readLists(monitor);
        for (String role : listRoles(monitor, name)) {
            principal.getMemberships().put(role, false);
        }
        query(monitor, "SELECT GRANTED_ROLE FROM DBA_ROLE_PRIVS WHERE GRANTEE = ?", //$NON-NLS-1$
            resultSet -> principal.getMemberships().put(resultSet.getString(1), true), name);
        PermissionGrid<Securable> permissions = principal.getPermissions();
        Securable databaseRow = getDatabase();
        permissions.addRow(databaseRow);
        query(monitor, "SELECT PRIVILEGE, ADMIN_OPTION FROM DBA_SYS_PRIVS WHERE GRANTEE = ?", //$NON-NLS-1$
            resultSet -> permissions.set(databaseRow, resultSet.getString(1), readState(resultSet.getString(2))), name);
        query(monitor, "SELECT p.OWNER, p.TABLE_NAME, p.PRIVILEGE, p.GRANTABLE, " + //$NON-NLS-1$
                "(SELECT MIN(o.OBJECT_TYPE) FROM DBA_OBJECTS o WHERE o.OWNER = p.OWNER AND o.OBJECT_NAME = p.TABLE_NAME " + //$NON-NLS-1$
                "AND o.OBJECT_TYPE IN " + OBJECT_TYPES + ") AS OBJECT_TYPE " + //$NON-NLS-1$ //$NON-NLS-2$
                "FROM DBA_TAB_PRIVS p WHERE p.GRANTEE = ?", //$NON-NLS-1$
            resultSet -> {
                Securable.Kind kind = toKind(resultSet.getString("OBJECT_TYPE")); //$NON-NLS-1$
                if (kind != null) {
                    permissions.set(new Securable(kind, null, resultSet.getString("OWNER"), resultSet.getString("TABLE_NAME"), null), //$NON-NLS-1$ //$NON-NLS-2$
                        resultSet.getString("PRIVILEGE"), readState(resultSet.getString("GRANTABLE"))); //$NON-NLS-1$ //$NON-NLS-2$
                }
            }, name);
        query(monitor, "SELECT OWNER, TABLE_NAME, COLUMN_NAME, PRIVILEGE, GRANTABLE FROM DBA_COL_PRIVS WHERE GRANTEE = ?", //$NON-NLS-1$
            resultSet -> permissions.set(newColumn(resultSet.getString(1), resultSet.getString(2), resultSet.getString(3)),
                resultSet.getString(4), readState(resultSet.getString(5))), name);
        return principal;
    }

    @NotNull
    @Override
    public SecurityPrincipal newPrincipal(@NotNull DBRProgressMonitor monitor, @NotNull SecurityPrincipal.Kind kind) throws DBException {
        SecurityPrincipal principal = new SecurityPrincipal(kind, true, null, ""); //$NON-NLS-1$
        if (kind == SecurityPrincipal.Kind.USER) {
            // CREATE USER makes an open (unlocked) account
            principal.setEnabled(true);
        }
        readLists(monitor);
        for (String role : listRoles(monitor, null)) {
            principal.getMemberships().put(role, false);
        }
        // The system privileges row is there from the start (CREATE SESSION is what a new user needs first)
        principal.getPermissions().addRow(getDatabase());
        return principal;
    }

    @Override
    public boolean supportsPassword(@NotNull SecurityPrincipal principal) {
        return principal.getKind() == SecurityPrincipal.Kind.USER;
    }

    @Override
    public boolean supportsRename(@NotNull SecurityPrincipal principal) {
        // Oracle has no ALTER USER / ALTER ROLE ... RENAME
        return false;
    }

    @Nullable
    @Override
    public EnabledStyle getEnabledStyle(@NotNull SecurityPrincipal principal) {
        return principal.getKind() == SecurityPrincipal.Kind.USER ? EnabledStyle.NOT_LOCKED : null;
    }

    @NotNull
    @Override
    public MembershipStyle getMembershipStyle() {
        return MembershipStyle.ROLES;
    }

    @NotNull
    @Override
    public List<String> getPrivileges(@NotNull Securable.Kind kind) {
        return kind == Securable.Kind.DATABASE ? systemPrivileges : OBJECT_PRIVILEGES.getOrDefault(kind, List.of());
    }

    @NotNull
    @Override
    public List<Securable> listSecurables(@NotNull DBRProgressMonitor monitor, @Nullable String database) throws DBException {
        readLists(monitor);
        List<Securable> securables = new ArrayList<>();
        securables.add(getDatabase());
        query(monitor, "SELECT o.OWNER, o.OBJECT_NAME, o.OBJECT_TYPE FROM DBA_OBJECTS o " + //$NON-NLS-1$
                "WHERE o.OBJECT_TYPE IN " + OBJECT_TYPES + " AND o.GENERATED = 'N' AND o.SECONDARY = 'N' AND " + //$NON-NLS-1$ //$NON-NLS-2$
                getUserObjectFilter("o.OWNER"), //$NON-NLS-1$
            resultSet -> {
                Securable.Kind kind = toKind(resultSet.getString(3));
                if (kind != null) {
                    securables.add(new Securable(kind, null, resultSet.getString(1), resultSet.getString(2), null));
                }
            });
        query(monitor, "SELECT c.OWNER, c.TABLE_NAME, c.COLUMN_NAME FROM DBA_TAB_COLUMNS c WHERE EXISTS (SELECT 1 FROM DBA_OBJECTS o " + //$NON-NLS-1$
                "WHERE o.OWNER = c.OWNER AND o.OBJECT_NAME = c.TABLE_NAME AND o.OBJECT_TYPE IN ('TABLE', 'VIEW') " + //$NON-NLS-1$
                "AND o.GENERATED = 'N' AND o.SECONDARY = 'N') AND " + getUserObjectFilter("c.OWNER"), //$NON-NLS-1$ //$NON-NLS-2$
            resultSet -> securables.add(newColumn(resultSet.getString(1), resultSet.getString(2), resultSet.getString(3))));
        securables.sort(null);
        return securables;
    }

    @Nullable
    @Override
    public Securable toSecurable(@NotNull DBRProgressMonitor monitor, @NotNull DBSObject object) throws DBException {
        if (object instanceof OracleTableColumn column && getSecurableKind(column) != null) {
            OracleTableBase table = column.getTable();
            return newColumn(table.getSchema().getName(), table.getName(), column.getName());
        }
        return super.toSecurable(monitor, object);
    }

    @Nullable
    @Override
    protected Securable.Kind getSecurableKind(@NotNull DBSObject object) {
        if (object instanceof OraclePackage) {
            return Securable.Kind.PACKAGE;
        }
        if (object instanceof OracleDataType type) {
            // Built-in types (NUMBER, ...) belong to no schema
            return type.getSchema() == null ? null : Securable.Kind.TYPE;
        }
        if (object instanceof OracleTableColumn column) {
            Securable.Kind tableKind = getSecurableKind(column.getTable());
            return tableKind == Securable.Kind.TABLE || tableKind == Securable.Kind.VIEW ? Securable.Kind.COLUMN : null;
        }
        // Procedures and functions of a package are granted through the package
        return object instanceof OracleProcedurePackaged ? null : super.getSecurableKind(object);
    }

    @NotNull
    @Override
    public PermissionGrid<String> loadObjectPermissions(@NotNull DBRProgressMonitor monitor, @NotNull Securable securable) throws DBException {
        PermissionGrid<String> grid = new PermissionGrid<>();
        String owner = CommonUtils.notEmpty(securable.schema());
        Map<String, PermissionGrid<Securable>> related = new LinkedHashMap<>();
        if (securable.kind() == Securable.Kind.COLUMN) {
            String column = CommonUtils.notEmpty(securable.signature());
            query(monitor, "SELECT GRANTEE, COLUMN_NAME, PRIVILEGE, GRANTABLE FROM DBA_COL_PRIVS WHERE OWNER = ? AND TABLE_NAME = ?", //$NON-NLS-1$
                resultSet -> {
                    if (column.equals(resultSet.getString(2))) {
                        grid.set(resultSet.getString(1), resultSet.getString(3), readState(resultSet.getString(4)));
                    } else {
                        related.computeIfAbsent(resultSet.getString(1), grantee -> new PermissionGrid<>())
                            .set(newColumn(owner, securable.name(), resultSet.getString(2)), resultSet.getString(3), readState(resultSet.getString(4)));
                    }
                }, owner, securable.name());
            Securable table = new Securable(Securable.Kind.TABLE, null, owner, securable.name(), null);
            query(monitor, "SELECT GRANTEE, PRIVILEGE, GRANTABLE FROM DBA_TAB_PRIVS WHERE OWNER = ? AND TABLE_NAME = ?", //$NON-NLS-1$
                resultSet -> related.computeIfAbsent(resultSet.getString(1), grantee -> new PermissionGrid<>())
                    .set(table, resultSet.getString(2), readState(resultSet.getString(3))),
                owner, securable.name());
        } else {
            query(monitor, "SELECT GRANTEE, PRIVILEGE, GRANTABLE FROM DBA_TAB_PRIVS WHERE OWNER = ? AND TABLE_NAME = ?", //$NON-NLS-1$
                resultSet -> grid.set(resultSet.getString(1), resultSet.getString(2), readState(resultSet.getString(3))),
                owner, securable.name());
            if (securable.kind() == Securable.Kind.TABLE || securable.kind() == Securable.Kind.VIEW) {
                query(monitor, "SELECT GRANTEE, COLUMN_NAME, PRIVILEGE, GRANTABLE FROM DBA_COL_PRIVS WHERE OWNER = ? AND TABLE_NAME = ?", //$NON-NLS-1$
                    resultSet -> related.computeIfAbsent(resultSet.getString(1), grantee -> new PermissionGrid<>())
                        .set(newColumn(owner, securable.name(), resultSet.getString(2)), resultSet.getString(3), readState(resultSet.getString(4))),
                    owner, securable.name());
            }
        }
        tableGrants = related;
        return grid;
    }

    @NotNull
    @Override
    public List<String> listGrantees(@NotNull DBRProgressMonitor monitor, @NotNull Securable securable) throws DBException {
        List<String> grantees = new ArrayList<>();
        grantees.add("PUBLIC"); //$NON-NLS-1$
        grantees.addAll(queryStrings(monitor, "SELECT NAME FROM (" + //$NON-NLS-1$
            "SELECT USERNAME AS NAME FROM DBA_USERS WHERE " + getUserObjectFilter("USERNAME") + //$NON-NLS-1$ //$NON-NLS-2$
            " UNION SELECT ROLE FROM DBA_ROLES WHERE " + getMaintainedFilter() + //$NON-NLS-1$
            ") ORDER BY NAME")); //$NON-NLS-1$
        grantees.remove(securable.schema());
        return grantees;
    }

    @NotNull
    @Override
    public List<SecurityStatement> generateScript(@NotNull SecurityPrincipal original, @NotNull SecurityPrincipal edited) throws DBException {
        List<SecurityStatement> statements = new ArrayList<>();
        boolean user = edited.getKind() == SecurityPrincipal.Kind.USER;
        String password = edited.getPassword();
        if (password != null && password.indexOf('"') >= 0) {
            throw new DBException("An Oracle password cannot contain a double quote"); //$NON-NLS-1$
        }
        String name;
        if (edited.isNew()) {
            name = quote(normalizeNewName(edited.getName()));
            if (!user) {
                statements.add(SecurityStatement.of("CREATE ROLE " + name)); //$NON-NLS-1$
            } else if (CommonUtils.isEmpty(password)) {
                // A schema only account (Oracle 18c+): nobody can log in until a password is set
                statements.add(SecurityStatement.of("CREATE USER " + name + " NO AUTHENTICATION" + lockClause(edited))); //$NON-NLS-1$ //$NON-NLS-2$
            } else {
                statements.add(new SecurityStatement(
                    "CREATE USER " + name + " IDENTIFIED BY \"" + password + "\"" + lockClause(edited), //$NON-NLS-1$ //$NON-NLS-2$ //$NON-NLS-3$
                    "CREATE USER " + name + " IDENTIFIED BY " + MASKED_PASSWORD + lockClause(edited), //$NON-NLS-1$ //$NON-NLS-2$
                    null, true));
            }
        } else {
            name = quote(original.getName());
            if (user && !CommonUtils.isEmpty(password)) {
                statements.add(new SecurityStatement(
                    "ALTER USER " + name + " IDENTIFIED BY \"" + password + "\"", //$NON-NLS-1$ //$NON-NLS-2$ //$NON-NLS-3$
                    "ALTER USER " + name + " IDENTIFIED BY " + MASKED_PASSWORD, //$NON-NLS-1$ //$NON-NLS-2$
                    null, true));
            }
            if (user && !CommonUtils.equalObjects(original.getEnabled(), edited.getEnabled())) {
                statements.add(SecurityStatement.of("ALTER USER " + name + " ACCOUNT " //$NON-NLS-1$ //$NON-NLS-2$
                    + (Boolean.FALSE.equals(edited.getEnabled()) ? "LOCK" : "UNLOCK"))); //$NON-NLS-1$ //$NON-NLS-2$
            }
        }
        List<String> added = new ArrayList<>();
        List<String> removed = new ArrayList<>();
        diffFlags(original.getMemberships(), edited.getMemberships(), added, removed);
        for (String role : removed) {
            statements.add(SecurityStatement.of("REVOKE " + quote(role) + " FROM " + name)); //$NON-NLS-1$ //$NON-NLS-2$
        }
        for (String role : added) {
            statements.add(SecurityStatement.of("GRANT " + quote(role) + " TO " + name)); //$NON-NLS-1$ //$NON-NLS-2$
        }
        statements.addAll(diffObjects(name, original.getPermissions(), edited.getPermissions()));
        return statements;
    }

    /**
     * Statements of the permissions dialog of one object; the other privileges on its table read with it
     * ({@link #tableGrants}) are given again where a REVOKE takes them away.
     */
    @NotNull
    @Override
    public List<SecurityStatement> generateObjectScript(
        @NotNull Securable securable,
        @NotNull PermissionGrid<String> original,
        @NotNull PermissionGrid<String> edited
    ) {
        List<SecurityStatement> statements = new ArrayList<>();
        Set<String> grantees = new LinkedHashSet<>(original.getRows());
        grantees.addAll(edited.getRows());
        for (String grantee : grantees) {
            PermissionGrid<Securable> related = tableGrants.get(grantee);
            PermissionGrid<Securable> before = related == null ? new PermissionGrid<>() : related.copy();
            PermissionGrid<Securable> after = before.copy();
            before.addRow(securable);
            after.addRow(securable);
            original.getStates(grantee).forEach((privilege, state) -> before.set(securable, privilege, state));
            edited.getStates(grantee).forEach((privilege, state) -> after.set(securable, privilege, state));
            statements.addAll(diffObjects(formatGrantee(grantee), before, after));
        }
        return statements;
    }

    @NotNull
    @Override
    public List<SecurityStatement> generateDropScript(@NotNull SecurityPrincipal principal) {
        String keyword = principal.getKind() == SecurityPrincipal.Kind.USER ? "DROP USER " : "DROP ROLE "; //$NON-NLS-1$ //$NON-NLS-2$
        return List.of(SecurityStatement.of(keyword + quote(principal.getName())));
    }

    @NotNull
    @Override
    protected String formatGrantee(@NotNull String grantee) {
        // PUBLIC is a keyword; "PUBLIC" would be a user of that name
        return "PUBLIC".equals(grantee) ? grantee : quote(grantee); //$NON-NLS-1$
    }

    @NotNull
    @Override
    protected String formatTarget(@NotNull Securable securable) {
        if (securable.kind() == Securable.Kind.DATABASE) {
            // System privileges: GRANT <privilege> TO <grantee>
            return ""; //$NON-NLS-1$
        }
        // A column is granted on its table; the column list goes after the privilege names (diffObjects)
        return securable.schema() == null ? quote(securable.name()) : quote(securable.schema()) + "." + quote(securable.name()); //$NON-NLS-1$
    }

    /**
     * GRANT / REVOKE statements that turn the privileges of one grantee from {@code before} into {@code after}.
     * <p>
     * Oracle has no {@code REVOKE GRANT OPTION FOR}, and its REVOKE has no column list: it takes a privilege away from the
     * object and from all columns of a table at once. So the rows with the same target (an object and its columns) are
     * handled together: a privilege that is revoked anywhere there, or keeps only its grant (or admin) option switched
     * off, is revoked once from the object and granted again wherever it stays.
     */
    @NotNull
    private List<SecurityStatement> diffObjects(
        @NotNull String grantee,
        @NotNull PermissionGrid<Securable> before,
        @NotNull PermissionGrid<Securable> after
    ) {
        Map<String, List<Securable>> targets = new LinkedHashMap<>();
        Set<Securable> rows = new LinkedHashSet<>(before.getRows());
        rows.addAll(after.getRows());
        for (Securable row : rows) {
            targets.computeIfAbsent(formatTarget(row), target -> new ArrayList<>()).add(row);
        }
        List<SecurityStatement> statements = new ArrayList<>();
        for (Map.Entry<String, List<Securable>> entry : targets.entrySet()) {
            String target = entry.getKey();
            Set<String> revoked = new LinkedHashSet<>();
            for (Securable row : entry.getValue()) {
                Map<String, PermissionGrid.State> now = after.getStates(row);
                before.getStates(row).forEach((privilege, state) -> {
                    PermissionGrid.State newState = now.getOrDefault(privilege, PermissionGrid.State.NONE);
                    if (newState == PermissionGrid.State.NONE || state == PermissionGrid.State.GRANT_WITH && newState == PermissionGrid.State.GRANT) {
                        revoked.add(privilege);
                    }
                });
            }
            if (!revoked.isEmpty()) {
                statements.add(SecurityStatement.of(revokeSql(target, new ArrayList<>(revoked), grantee, false)));
            }
            // What is new, and what the REVOKE took away and stays; object and column grants in separate statements
            List<String> grant = new ArrayList<>();
            List<String> grantWith = new ArrayList<>();
            Map<String, List<String>> columnGrant = new LinkedHashMap<>();
            Map<String, List<String>> columnGrantWith = new LinkedHashMap<>();
            for (Securable row : entry.getValue()) {
                Map<String, PermissionGrid.State> was = before.getStates(row);
                after.getStates(row).forEach((privilege, state) -> {
                    PermissionGrid.State oldState = revoked.contains(privilege) ? PermissionGrid.State.NONE
                        : was.getOrDefault(privilege, PermissionGrid.State.NONE);
                    if (state == oldState) {
                        return;
                    }
                    boolean with = state == PermissionGrid.State.GRANT_WITH;
                    if (row.kind() == Securable.Kind.COLUMN) {
                        (with ? columnGrantWith : columnGrant).computeIfAbsent(privilege, key -> new ArrayList<>())
                            .add(quote(CommonUtils.notEmpty(row.signature())));
                    } else {
                        (with ? grantWith : grant).add(privilege);
                    }
                });
            }
            if (!grant.isEmpty()) {
                statements.add(SecurityStatement.of(grantSql(target, grant, grantee, false)));
            }
            if (!grantWith.isEmpty()) {
                statements.add(SecurityStatement.of(grantSql(target, grantWith, grantee, true)));
            }
            if (!columnGrant.isEmpty()) {
                statements.add(SecurityStatement.of(grantSql(target, withColumns(columnGrant), grantee, false)));
            }
            if (!columnGrantWith.isEmpty()) {
                statements.add(SecurityStatement.of(grantSql(target, withColumns(columnGrantWith), grantee, true)));
            }
        }
        return statements;
    }

    /**
     * Column privileges as GRANT writes them: {@code UPDATE ("A", "B")}.
     */
    @NotNull
    private static List<String> withColumns(@NotNull Map<String, List<String>> columns) {
        List<String> privileges = new ArrayList<>();
        columns.forEach((privilege, names) -> privileges.add(privilege + " (" + String.join(", ", names) + ")")); //$NON-NLS-1$ //$NON-NLS-2$ //$NON-NLS-3$
        return privileges;
    }

    @NotNull
    @Override
    protected String grantSql(@NotNull String target, @NotNull List<String> privileges, @NotNull String grantee, boolean withGrantOption) {
        if (target.isEmpty()) {
            // System privileges and roles have the admin option instead of the grant option
            return "GRANT " + String.join(", ", privileges) + " TO " + grantee + (withGrantOption ? " WITH ADMIN OPTION" : ""); //$NON-NLS-1$ //$NON-NLS-2$ //$NON-NLS-3$ //$NON-NLS-4$ //$NON-NLS-5$
        }
        return super.grantSql(target, privileges, grantee, withGrantOption);
    }

    @NotNull
    @Override
    protected String revokeSql(@NotNull String target, @NotNull List<String> privileges, @NotNull String grantee, boolean cascade) {
        // Oracle revokes object privileges granted on by the grantee itself; REVOKE has no CASCADE (only CASCADE CONSTRAINTS)
        return super.revokeSql(target, privileges, grantee, false);
    }

    @NotNull
    private Securable getDatabase() {
        Securable securable = database;
        if (securable == null) {
            throw new IllegalStateException("The current container was not read"); //$NON-NLS-1$
        }
        return securable;
    }

    /**
     * Reads the current container and the system privilege names once.
     */
    private void readLists(@NotNull DBRProgressMonitor monitor) throws DBException {
        if (database == null) {
            List<String> names = queryStrings(monitor, "SELECT SYS_CONTEXT('USERENV', 'CON_NAME') FROM DUAL"); //$NON-NLS-1$
            database = new Securable(Securable.Kind.DATABASE, null, null, names.isEmpty() ? dataSource.getName() : names.getFirst(), null);
        }
        if (systemPrivileges.isEmpty()) {
            systemPrivileges = queryStrings(monitor, "SELECT NAME FROM SYSTEM_PRIVILEGE_MAP ORDER BY NAME"); //$NON-NLS-1$
        }
    }

    @NotNull
    private List<String> listRoles(@NotNull DBRProgressMonitor monitor, @Nullable String exclude) throws DBException {
        List<String> roles = queryStrings(monitor, "SELECT ROLE FROM DBA_ROLES ORDER BY ROLE"); //$NON-NLS-1$
        roles.remove(exclude);
        return roles;
    }

    /**
     * SQL condition: the owner (or user) column is a user that Oracle does not maintain.
     */
    @NotNull
    private String getUserObjectFilter(@NotNull String userColumn) {
        if (dataSource.isAtLeastV12()) {
            return userColumn + " IN (SELECT USERNAME FROM DBA_USERS WHERE ORACLE_MAINTAINED = 'N')"; //$NON-NLS-1$
        }
        return userColumn + " NOT IN ('SYS', 'SYSTEM')"; //$NON-NLS-1$
    }

    @NotNull
    private String getMaintainedFilter() {
        return dataSource.isAtLeastV12() ? "ORACLE_MAINTAINED = 'N'" : "1 = 1"; //$NON-NLS-1$ //$NON-NLS-2$
    }

    @NotNull
    private static String normalizeNewName(@NotNull String name) {
        return UNQUOTED_NAME.matcher(name).matches() ? name.toUpperCase(Locale.ENGLISH) : name;
    }

    @NotNull
    private static String lockClause(@NotNull SecurityPrincipal principal) {
        return Boolean.FALSE.equals(principal.getEnabled()) ? " ACCOUNT LOCK" : ""; //$NON-NLS-1$ //$NON-NLS-2$
    }

    @Nullable
    private static Securable.Kind toKind(@Nullable String objectType) {
        if (objectType == null) {
            return null;
        }
        return switch (objectType) {
            case "TABLE" -> Securable.Kind.TABLE; //$NON-NLS-1$
            case "VIEW" -> Securable.Kind.VIEW; //$NON-NLS-1$
            case "SEQUENCE" -> Securable.Kind.SEQUENCE; //$NON-NLS-1$
            case "FUNCTION" -> Securable.Kind.FUNCTION; //$NON-NLS-1$
            case "PROCEDURE" -> Securable.Kind.PROCEDURE; //$NON-NLS-1$
            case "PACKAGE" -> Securable.Kind.PACKAGE; //$NON-NLS-1$
            case "TYPE" -> Securable.Kind.TYPE; //$NON-NLS-1$
            default -> null;
        };
    }

    @NotNull
    private static Securable newColumn(@NotNull String owner, @NotNull String table, @NotNull String column) {
        return new Securable(Securable.Kind.COLUMN, null, owner, table, column);
    }

    @NotNull
    private static PermissionGrid.State readState(@Nullable String grantable) {
        return STATE_YES.equals(grantable) ? PermissionGrid.State.GRANT_WITH : PermissionGrid.State.GRANT;
    }
}
