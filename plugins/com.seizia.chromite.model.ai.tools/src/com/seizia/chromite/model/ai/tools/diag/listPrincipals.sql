-- listPrincipals: logins, users, roles and memberships
-- MariaDB (10.4+): mysql.user is a view without account_locked, which is in the JSON document of mysql.global_priv. That
-- document also holds the password hash: select single values of it, never the document.
-- MySQL keeps a role as an account like any other, so the users statement can't tell a role from a user: the accounts in the
-- role column of the memberships are the ones used as a role. A role there is an account name with a host (role_host).
-- In mysql.role_edges FROM is the role and TO the account that has it: the server's own view APPLICABLE_ROLES reads it so (the
-- manual's text says the opposite).
-- @family: sqlserver
-- @requires: VIEW ANY DEFINITION (to see other logins)
-- @statement: serverPrincipals
-- @source: server_principals
SELECT p.name, p.type_desc, p.is_disabled, p.default_database_name, p.create_date, p.modify_date,
       (SELECT STRING_AGG(r.name, ',') FROM sys.server_role_members m JOIN sys.server_principals r ON r.principal_id = m.role_principal_id
         WHERE m.member_principal_id = p.principal_id) AS server_roles
FROM sys.server_principals p
WHERE p.type IN ('S', 'U', 'G', 'R', 'E', 'X') AND p.name NOT LIKE '##%'
ORDER BY p.type_desc, p.name
-- @statement: databasePrincipals
-- @source: definition
SELECT p.name, p.type_desc, p.authentication_type_desc, p.default_schema_name, SUSER_SNAME(p.sid) AS login_name,
       p.create_date,
       (SELECT STRING_AGG(r.name, ',') FROM sys.database_role_members m JOIN sys.database_principals r ON r.principal_id = m.role_principal_id
         WHERE m.member_principal_id = p.principal_id) AS database_roles
FROM sys.database_principals p
WHERE p.type IN ('S', 'U', 'G', 'R', 'E', 'X', 'A') AND p.name NOT IN ('sys', 'INFORMATION_SCHEMA', 'guest') AND p.name NOT LIKE '##%'
ORDER BY p.type_desc, p.name

-- @family: postgresql
-- @note: The predefined roles (pg_...) are not listed; member_of names them.
SELECT r.rolname AS name, r.rolsuper AS is_superuser, r.rolcanlogin AS can_login, r.rolcreatedb, r.rolcreaterole,
       r.rolreplication, r.rolbypassrls, r.rolconnlimit, r.rolvaliduntil,
       ARRAY(SELECT b.rolname FROM pg_auth_members m JOIN pg_roles b ON b.oid = m.roleid WHERE m.member = r.oid ORDER BY 1)::text AS member_of
FROM pg_roles r
WHERE r.rolname NOT LIKE 'pg\_%'
ORDER BY r.rolcanlogin DESC, r.rolname

-- @family: mysql
-- @requires: SELECT on mysql.user (users statement), SELECT on mysql.role_edges (memberships statement, MySQL 8.0+)
-- @statement: users
SELECT User AS name, Host AS host, account_locked, password_expired, max_connections, plugin
FROM mysql.user
ORDER BY User, Host
-- @statement: memberships
SELECT TO_USER AS name, TO_HOST AS host, FROM_USER AS role, WITH_ADMIN_OPTION AS admin_option, FROM_HOST AS role_host
FROM mysql.role_edges
ORDER BY TO_USER, TO_HOST, FROM_USER, FROM_HOST
-- @statement: privileges
-- @source: grants
SELECT GRANTEE, PRIVILEGE_TYPE, IS_GRANTABLE FROM information_schema.USER_PRIVILEGES ORDER BY GRANTEE, PRIVILEGE_TYPE

-- @family: mariadb
-- @requires: SELECT on mysql.user and mysql.global_priv (users statement), SELECT on mysql.roles_mapping (memberships statement)
-- @statement: users
SELECT u.User AS name, u.Host AS host, u.is_role,
       (SELECT IF(JSON_VALUE(g.Priv, '$.account_locked'), 'Y', 'N') FROM mysql.global_priv g WHERE g.User = u.User AND g.Host = u.Host) AS account_locked,
       u.password_expired, u.max_connections, u.plugin, u.default_role
FROM mysql.user u
ORDER BY u.User, u.Host
-- @statement: memberships
SELECT User AS name, Host AS host, Role AS role, Admin_option AS admin_option FROM mysql.roles_mapping ORDER BY User, Host, Role
-- @statement: privileges
-- @source: grants
SELECT GRANTEE, PRIVILEGE_TYPE, IS_GRANTABLE FROM information_schema.USER_PRIVILEGES ORDER BY GRANTEE, PRIVILEGE_TYPE

-- @family: oracle
-- @requires: SELECT on DBA_ROLE_PRIVS (roles statement)
-- @note: Accounts that Oracle maintains (SYS, SYSTEM and others) are not listed.
-- @statement: users
SELECT username AS name, user_id, created, common, oracle_maintained FROM all_users WHERE oracle_maintained = 'N' ORDER BY username
-- @statement: roles
SELECT grantee, granted_role, admin_option, default_role FROM dba_role_privs
WHERE grantee IN (SELECT username FROM all_users WHERE oracle_maintained = 'N') ORDER BY grantee, granted_role
