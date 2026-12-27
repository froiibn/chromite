# Swing 보안 편집기 (로그인·사용자·역할·사용 권한)

## 목적

Object Explorer에서 로그인·사용자·역할을 SSMS의 보안 화면처럼 다룬다.

- 로그인·사용자·역할의 **속성** 창: 일반(이름, 암호 바꾸기, 기본 데이터베이스, 로그인 사용/계정 잠금, 만료 시각, 역할 옵션),
  역할 멤버 자격(확인란 목록), SQL Server **사용자 매핑**(데이터베이스별 사용자·기본 스키마·데이터베이스 역할),
  **사용 권한**(보안 개체 목록 + 개체별 허용/권한 부여/거부, "개체 추가").
- Logins·Roles·Users 폴더의 **새 로그인 / 새 역할 / 새 사용자**(같은 창, 빈 값으로 시작).
- 로그인·사용자·역할의 **삭제**(Delete 키 또는 메뉴, 확인(삭제 / 취소) 후 스크립트).
- 테이블·뷰·시퀀스·함수·프로시저(Oracle은 패키지·형식도)와 열의 **사용 권한**: 사용자·역할별 권한 허용/취소/거부.

모든 변경은 OK를 누르면 테이블 디자이너처럼 스크립트를 먼저 보여 주고(Execute / Open in Query Window / Copy / Cancel, 기본 단추는 Cancel)
Execute를 고르면 실행한다. "스크립트" 단추는 실행 없이 스크립트만 보여 준다.

지원: SQL Server, PostgreSQL, MySQL/MariaDB, Oracle(2026-11-08, 아래 "Oracle").

## 화면

| 창 | 탭·구성 | 보이는 조건 |
|---|---|---|
| 로그인 속성 / 사용자 속성 / 역할 속성, 로그인 - 신규 / 역할 - 신규 / 사용자 - 신규 | 일반 | 항상. 칸은 DB가 지원하는 것만 |
| | 서버 역할(SQL Server) / 멤버 자격(PostgreSQL) / 역할(MariaDB) | 고를 역할이 있을 때 |
| | 사용자 매핑 | SQL Server 로그인 |
| | 사용 권한 | SQL Server 로그인(서버 역할 제외), PostgreSQL 역할, MySQL/MariaDB 계정·역할 |
| 사용 권한 - `<개체>` | 위: 사용자 또는 역할 목록(+ 사용자 또는 역할 추가…, 제거), 아래: 고른 사용자의 권한 | 테이블·뷰·시퀀스·함수·프로시저, PostgreSQL·Oracle 열, Oracle 패키지·형식 |

- **일반 탭의 칸:** 이름(SQL Server 로그인 이름 / 사용자 이름 / 역할 이름), MySQL 호스트(`%` = 모든 호스트), 암호·암호 확인
  (기존 주체는 비워 두면 그대로), SQL Server 기본 데이터베이스와 "암호 정책 강제 적용"·"암호 만료 강제 적용",
  "로그인 사용"(SQL Server) / "로그인 가능"(PostgreSQL LOGIN) / "계정 잠김"(MySQL 5.7.6+·MariaDB 10.4+),
  PostgreSQL 만료 시각(VALID UNTIL)과 역할 옵션(슈퍼유저, 데이터베이스 만들기, 역할 만들기, 상속, 복제, 행 수준 보안 무시 — 서버가 지원하는 것만).
- **사용 권한 표:** 위 목록에서 보안 개체(또는 사용자·역할)를 고르면 아래 표에 그 개체 종류의 권한이 한 줄씩 나온다.
  열은 사용 권한 | 허용 | 권한 부여 | 거부(SQL Server만). 확인란 규칙은 SSMS와 같다: 권한 부여를 켜면 허용도 켜지고, 허용을 끄면 권한 부여도 꺼지고,
  거부를 켜면 둘 다 꺼진다. 목록에서 "제거"는 그 행의 권한을 모두 취소한다.
  SQL Server 로그인은 "데이터베이스:" 콤보에서 매핑된 데이터베이스를 골라 그 데이터베이스 사용자의 권한을 본다.
- **개체 추가 / 사용자 또는 역할 추가:** 한 번에 읽은 목록을 이름 필터로 좁혀 여러 개 고른다(이미 있는 항목은 빠짐).
- **스크립트의 암호:** 미리 보기·복사·쿼리 창으로 열기에는 `'********'`로 보이고, 실행할 때만 실제 값이 들어간다.
  암호가 든 문은 쿼리 관리자 기록을 끄고 실행한다.

## 구조

| 위치 | 클래스 | 역할 |
|---|---|---|
| `com.seizia.chromite.model.admin` (`security` 패키지, 새로 내보냄) | `SecurityDialect` | DB별 부분의 기반: 읽기 도우미, 권한 차이 → GRANT/REVOKE/DENY, 스크립트 글, 격리 연결에서 실행 |
| | `PostgreSecurityDialect`, `SQLServerSecurityDialect`, `MySQLSecurityDialect` | DB별 읽기(시스템 카탈로그)와 문 만들기 |
| | `SecurityPrincipal`, `PermissionGrid`, `Securable`, `SecurityStatement` | 편집 상태(원본·편집본), 권한 표, 보안 개체 이름, 실행할 문/보여 줄 문 |
| `com.seizia.chromite.ui.swing` | `SecurityCommands` | 탐색기 명령의 판단·실행(속성, 새로 만들기, 삭제, 개체 사용 권한), 스크립트 미리 보기 → 실행 → 노드 새로 읽기 |
| | `PrincipalPropertiesDialog` | 로그인·사용자·역할 속성 / 새로 만들기 창 |
| | `ObjectPermissionsDialog` | 개체의 사용 권한 창 |
| | `PermissionEditorPanel` | 두 창이 함께 쓰는 권한 편집 부품(위 목록 + 아래 허용/권한 부여/거부 표) |
| | `SecurityPickerDialog` | 개체 추가 / 사용자 또는 역할 추가 |
| | `SecurityLabels`, `internal/SecurityMessages`(+ `_ko`) | 화면 문구 |

- 진입점: `ObjectExplorerPanel` 오른쪽 클릭 메뉴 — 새 로그인/역할/사용자(폴더에 따라 이름이 바뀜), 사용 권한, 속성(맨 아래),
  기존 Delete(연결 노드 외에 로그인·사용자·역할에서도). 탐색기 파일은 메뉴 항목·활성화 줄과 새로 고침 메서드 하나(`refreshNavigatorNode`)만 더했다.
- 실행 뒤 Logins·Roles·Users 폴더를 다시 읽어 새 주체·이름 변경·삭제가 트리에 보인다. 트리가 그 폴더를 보여 주고 있으면 Object Explorer의
  새로 고침(F5와 같은 경로, `ObjectExplorerPanel.refreshNavigatorNode`)으로, 아니면 탐색기 모델 노드만 `FORCE_REFRESH`로 다시 읽는다.
  폴더 노드의 새로 고침은 폴더의 부모 객체(SQL Server·MySQL은 데이터 원본)를 다시 읽어 트리 노드가 새로 만들어지므로, 모델 이벤트만으로는
  SQL Server Logins 폴더에 새 로그인이 나타나지 않았다(확인 중 발견).
- MANIFEST: `com.seizia.chromite.model.admin`이 `...security` 패키지를 내보낸다. Swing 번들은 이미 그 번들과 세 드라이버 번들에 의존하므로 바꾸지 않았다.

## SWT에서 옮긴 것 (근거)

| 동작 | SWT·모델 위치 | Swing |
|---|---|---|
| PostgreSQL 역할 만들기·옵션 | `PostgreRoleManager.addRoleOptions`(ext.postgresql `PostgreRoleManager.java:138-182`): 서버 확장이 지원하는 옵션만, 만들 때 PASSWORD(기록 끔)·VALID UNTIL | `PostgreSecurityDialect.generateScript`(바꿀 때는 바뀐 옵션만) |
| PostgreSQL 이름 바꾸기·지우기 | `PostgreRoleManager.java:116-130` `ALTER ROLE … RENAME TO`, `DROP ROLE` | 같은 문 |
| PostgreSQL 암호 | `PostgresUserPasswordManager.changeUserPassword`(`ALTER USER … WITH PASSWORD`, 기록 끔) | `ALTER ROLE … WITH PASSWORD`, 기록 끔 |
| PostgreSQL 역할 멤버 | `PostgreRole.getObjectDefinitionText` 479–488행 `GRANT <role> TO <member>` | 같은 문과 `REVOKE <role> FROM <member>` |
| PostgreSQL 권한 문 | `PostgreCommandGrantPrivilege.getPersistActions` 146행 `GRANT … ON <TABLE|SEQUENCE|FUNCTION|SCHEMA|DATABASE> … TO`, 233행 PUBLIC은 따옴표 없이 | `PostgreSecurityDialect.formatTarget/formatGrantee` |
| PostgreSQL 권한 종류 | `RolePermissionsEditor.getSupportedPrivilegeTypes`(ext.postgresql.ui): `getSupportedPrivilegeTypes()`를 `isValid`·`supportsType(객체 클래스)`로 거름 | 같은 거르기(종류별 대표 클래스) |
| PostgreSQL 권한 편집 화면 | `PostgresPermissionsEditor`(ext.postgresql.ui): 객체 트리 + 권한 확인란 표 + With Grant | `PermissionEditorPanel` |
| SQL Server 로그인 | `SQLServerLoginManager`(ext.mssql): `CREATE LOGIN … WITH PASSWORD =` 59–61행(기록 끔), `ENABLE|DISABLE` 74행, `DROP LOGIN` 82행, `WITH NAME =` 104행 | 같은 문 + 기본 데이터베이스·암호 정책 `ALTER LOGIN … WITH` |
| SQL Server 로그인 만들기 대화상자 | `SQLServerLoginConfigurator`(ext.mssql.ui, 이름·암호만) | 로그인 - 신규 창 |
| MySQL 사용자 만들기·암호 | `MySQLCommandChangeUser`(ext.mysql.ui) `CREATE USER 'u'@'h' IDENTIFIED BY`, `isAlterUSerSupported`면 `ALTER USER … IDENTIFIED BY`, 아니면 `SET PASSWORD … PASSWORD()` | `MySQLSecurityDialect.generateScript` |
| MySQL 이름 바꾸기·지우기 | `MySQLUserManager.CommandRenameUser`·`CommandDropUser`(ext.mysql.ui) `RENAME USER`, `DROP USER` | 같은 문 |
| MySQL 권한 문 | `MySQLCommandGrantPrivilege`(ext.mysql.ui) `GRANT <PRIV> ON `db`.`tbl` TO 'u'@'h' [WITH GRANT OPTION]`, 권한 이름은 `getFixedPrivilegeName()` 대문자 | 같은 모양, 권한 종류는 `MySQLDataSource.getPrivileges`(`SHOW PRIVILEGES`)의 Context로 거름 |
| MySQL 사용자 편집 화면 | `MySQLUserEditorGeneral`·`MySQLUserEditorPrivileges`(ext.mysql.ui) | `PrincipalPropertiesDialog`의 일반·사용 권한 탭 |
| 공통 ACL 편집기 | `ui.editors.acl`(`ObjectACLManager`, `ACLCommandChangePrivilege`) — 어느 드라이버도 쓰지 않음(검색 결과 참조 없음) | 옮기지 않음 |

## 설계 결정과 이유

- **모델 명령 묶음(`DBECommandContext`) 대신 "원본 → 편집본" 차이를 SQL 문 목록으로.** `AbstractCommandContext`는 명령 대상 객체마다
  객체 관리자를 찾는데(`AbstractCommandContext.java:600-603`, 없으면 예외), MySQL 사용자 관리자는 SWT 플러그인(ext.mysql.ui)에만 있고
  SQL Server 데이터베이스 사용자·역할·권한은 모델 클래스 자체가 없다. SSMS 속성 창도 OK에서 한 번에 적용하므로, 편집 상태 두 벌의 차이를
  DB별 문으로 만들고 문 모양은 위 표의 DBeaver 클래스와 같게 했다. 모델 쪽 재사용은 객체 식별(탐색기 객체), 권한 종류 목록
  (`PostgrePrivilegeType`, `MySQLPrivilege`), 서버 기능 판단(`PostgreServerExtension`, `MySQLUtils.isAlterUSerSupported`), 실행 문맥이다.
- **읽기는 시스템 카탈로그를 직접.** 모델 캐시는 이 창이 바꾼 뒤 낡고, 모델의 권한 읽기는 빠진 정보가 있다:
  PostgreSQL `PostgreRole.getPrivileges`는 스키마·시퀀스 권한의 WITH GRANT OPTION을 버리고(`PostgreRole.java:629-636`에서 `grantable=false`로 만듦),
  MySQL `MySQLUser.getGrants`는 `SHOW GRANTS` 줄을 통째로 대문자로 바꿔(`MySQLUser.java:185`) 대소문자를 가리는 서버에서 객체 이름이 틀린다.
  그래서 PostgreSQL은 ACL 열을 `aclexplode`로, SQL Server는 `[db].sys.database_permissions`·`sys.server_principals`로,
  MySQL/MariaDB는 `information_schema.SCHEMA_PRIVILEGES`·`TABLE_PRIVILEGES`와 `mysql.procs_priv`로 읽는다.
  객체 소유자의 암묵적 권한은 고칠 대상이 아니라 PostgreSQL에서 뺐다(`grantee <> owner`).
- **격리 연결에서 실행.** `DBSInstance.openIsolatedContext`로 새 연결을 열어 문을 차례로 실행하고 닫는다. SQL Server의 데이터베이스 안 문
  (사용자, 역할, 권한)은 `USE [db]`가 필요한데, 사용자 쿼리 창이나 탐색기 연결의 현재 데이터베이스를 바꾸지 않기 위해서다.
  스크립트에도 같은 `USE`가 보이므로 쿼리 창으로 열어 실행해도 결과가 같다. 연결이 수동 커밋이면 끝에 커밋하고, 실패하거나 취소하면 되돌린다(아래 "실행 중 취소").
  쿼리 창으로 연 스크립트는 주 세션을 함께 쓰는 창이어도 그 `USE`로 공유 세션을 옮기지 않는다: 대화상자 개체의 DB가 아닌 `USE`가 있으면 자기 세션에서,
  그 DB뿐이면 그 DB에서 돈다(2026-12-01, 앱 변경 #202, [swing-sql-editor-session-ui.md](swing-sql-editor-session-ui.md) "여러 곳으로 옮겨 가는 글: 미리 보기·보안·복원 창").
  DDL이 트랜잭션에 묶이지 않는 DB(MySQL, SQL Server 로그인)는 실패한 문 앞까지 적용되므로, 실패 뒤에도 폴더를 다시 읽고
  실패한 문을 오류 창에 보여 준다.
- **SQL Server는 로그인 하나에서 모두.** 탐색기에 데이터베이스 사용자·역할 폴더가 없어(ext.mssql `plugin.xml`의 Security 폴더는 Logins뿐)
  SSMS 로그인 속성의 "사용자 매핑"으로 데이터베이스별 사용자·기본 스키마·데이터베이스 역할을, "사용 권한"으로 그 사용자의 권한을 편집한다.
  트리에 폴더를 더하려면 새 모델 클래스와 `ext.mssql/plugin.xml` 수정이 필요해 이번에는 하지 않았다(같은 파일을 다른 작업이 고치는 중).
  개체의 사용 권한 창은 그 데이터베이스의 사용자·역할(고정 역할, dbo, sys, INFORMATION_SCHEMA 제외 — GRANT 대상이 될 수 없음)을 고른다.
- **MySQL의 GRANT OPTION은 객체마다 하나.** MySQL은 권한마다가 아니라 (계정, 객체)마다 GRANT OPTION을 둔다. 그래서 MySQL 문 만들기는 한 객체의
  권한 부여 확인란 중 하나라도 켜져 있으면 그 객체의 모든 권한을 `WITH GRANT OPTION`으로 주고, 모두 꺼지면 `REVOKE GRANT OPTION ON`을 쓴다.
  MariaDB 역할은 호스트 없이(`'role'`) 쓰고, `information_schema`의 `'role'@''`도 같은 이름으로 맞춘다.
- **권한 종류 목록.** PostgreSQL·MySQL은 모델(위 표)에서, SQL Server는 모델에 없어 SSMS 보안 개체 페이지가 보여 주는 객체 종류별 목록
  (Microsoft 문서 "Permissions (Database Engine)")을 쓴다. 목록에 없는 권한이 이미 있으면 표에 더해 보여 준다(취소할 수 있게).
- **새 주체의 기본값.** SSMS 새 로그인처럼 SQL Server는 기본 데이터베이스 master, 암호 정책 켬·만료 끔, 로그인 사용.
  PostgreSQL 새 역할은 로그인 가능·상속 켬(그 밖의 옵션 끔), MySQL 새 사용자는 호스트 `%`.
- **기본 단추는 취소(2026-11-08, 모든 DB).** 삭제 확인(삭제 / 취소)과 스크립트 미리 보기(`ScriptPreviewDialog.confirmChange`)는 Enter가 취소다.
  전에는 삭제 확인이 예/아니요(기본 예), 미리 보기가 Execute 기본이라 Enter 두 번으로 DROP·GRANT·REVOKE가 실행됐다.
  Object Explorer 삭제(#119)·테이블 잘라내기와 같은 규칙이다. 실행하려면 실행 단추를 누른다.
- **암호는 화면 밖으로 나가지 않는다.** 스크립트 미리 보기·복사·쿼리 창으로 열기는 가린 글(`SecurityStatement.displaySql`)만 쓰고,
  실행할 때는 쿼리 관리자 기록을 끈다. 창은 실행 뒤 편집본의 암호를 지우고, 암호 칸의 글자 배열은 읽은 뒤 0으로 채운다.
- **화면 문구.** 기능 전용 묶음 `SecurityMessages`(영어 기본 + `_ko`)이고, 한국어 용어는 SSMS 한국어판 보안 화면을 따랐다
  (사용 권한, 허용, 권한 부여, 거부, 보안 개체, 사용자 매핑, 멤버 자격). 권한 이름(SELECT 등)은 SQL 토큰이라 옮기지 않는다.
  화면 문구에는 다른 제품 이름을 쓰지 않는다(2026-11-06 사용자 규칙).

## upstream 대비 변경점

- 새 파일: 모델 번들 `com.seizia.chromite.model.admin/.../security/*`(8개, 2026-11-08 `OracleSecurityDialect`로 9개), Swing 번들 `SecurityCommands`, `PrincipalPropertiesDialog`,
  `ObjectPermissionsDialog`, `PermissionEditorPanel`, `SecurityPickerDialog`, `SecurityLabels`, `internal/SecurityMessages`(+ properties 2개).
- 고친 파일: `ObjectExplorerPanel`(메뉴 항목 3개, Delete가 주체도 지움, `refreshNavigatorNode`), `com.seizia.chromite.model.admin/META-INF/MANIFEST.MF`(패키지 내보내기).
- DBeaver 원본(모델·드라이버·SWT) 파일은 고치지 않았다.

## 확인 (2026-11-06)

빌드한 Swing 제품(개인 작업 공간)에서 화면으로 하고, 결과를 `docker exec`로 DB에서 확인했다(테스트 DB `chr_security_editor`, 테스트 암호는 그때 만든 값).

- **PostgreSQL 17:** Roles 폴더 → 새 역할…(`chr_sec_app`, 로그인 가능, `chr_sec_readers` 멤버, `orders` SELECT·DELETE WITH GRANT OPTION) → 스크립트 → Execute.
  `pg_authid`(로그인·상속·암호 있음), `role_table_grants`, `pg_auth_members`로 확인하고 그 암호로 접속해 `orders`를 읽었다.
  속성에서 DELETE 취소·멤버 해제·만료 시각 → `ALTER ROLE … VALID UNTIL`, `REVOKE DELETE`, `REVOKE chr_sec_readers` 확인.
  `customer`의 사용 권한…에서 사용자 추가(INSERT·UPDATE)와 기존 역할 제거(REVOKE) 확인.
  권한이 남은 역할 삭제 → 실패한 문(`DROP ROLE`)과 DB 오류가 오류 창에 나오고, 권한을 모두 제거한 뒤 삭제하면 트리에서 사라졌다.
- **SQL Server 2022:** 새 로그인…(기본 데이터베이스, `chr_security_editor` 매핑·`chr_sec_readers` 역할, `orders` SELECT 허용·INSERT 권한 부여·DELETE 거부) →
  스크립트(`CREATE LOGIN …`, `USE`, `CREATE USER … FOR LOGIN`, `ALTER ROLE … ADD MEMBER`, `GRANT`/`DENY`) → Execute.
  `sys.server_principals`·`sys.database_principals`·`sys.database_role_members`·`sys.database_permissions`와
  `EXECUTE AS LOGIN` + `fn_my_permissions`(orders: SELECT·INSERT, customer: 역할에서 받은 SELECT)로 유효 권한을 확인하고, 그 로그인으로 접속했다.
  속성에서 로그인 사용 끔(`ALTER LOGIN … DISABLE`), 개체 사용 권한에서 `REVOKE GRANT OPTION FOR … CASCADE`·`REVOKE`·`DENY`·역할에 GRANT,
  매핑 해제(`DROP USER`), 삭제(`DROP LOGIN`) 확인.
- **MariaDB 11.8:** 새 사용자…(`chr_sec_user`@`%`) → 역할 `chr_sec_reader`, 데이터베이스 SHOW VIEW, `orders` SELECT·INSERT WITH GRANT OPTION, 프로시저 EXECUTE →
  `SHOW GRANTS`와 그 계정으로 접속(`SET ROLE`, 읽기, `CALL`) 확인. 계정 잠금(`ACCOUNT LOCK`, `mysql.global_priv` 확인), 테이블 권한 제거
  (`REVOKE …`, `REVOKE GRANT OPTION ON …`), `customer` 사용 권한, 삭제(`DROP USER`) 확인.
  처음 실행에서 `GRANT chr_sec_reader TO …`가 "Access denied"로 실패했다: 역할을 `root@localhost`가 만들어 연결 계정 `root@%`에 ADMIN OPTION이 없었다
  (DB 권한 문제, 오류 창에 실패한 문과 함께 보임). 테스트 준비에서 ADMIN OPTION을 준 뒤 성공했다.
- **화면:** 한국어(OS 기본)·영어(`-nl en`), 라이트·다크에서 속성 창·사용 권한 창·개체 추가·스크립트 미리 보기를 확인했다(글자 잘림 없음).
  OK·스크립트의 입력 검사가 다른 탭의 칸을 가리키면 그 탭으로 옮긴다.
- **확인 중 고친 것:** 새 로그인의 데이터베이스 역할이 현재 로그인(sa)의 것으로 채워지던 문제(`SUSER_SID('')`가 현재 로그인의 SID),
  표 열 수가 필드 초기화 순서 때문에 거부 열 없이 만들어지던 문제, 실행 뒤 SQL Server Logins 폴더에 새 로그인이 안 보이던 문제(Object Explorer 새로 고침 경로로 바꿈),
  스키마 이름 앞에 데이터베이스가 붙던 표시, 미리 보기 창 제목이 속성 창과 같아 구별되지 않던 것("스크립트 - …").
- **알려진 동작:** SQL Server·MySQL에서 Logins/Users 폴더를 새로 고치면 폴더의 부모(데이터 원본)를 다시 읽으므로 F5와 같이 보안 폴더가 접힌다.

## Oracle (2026-11-08)

SWT 감사 3순위 "Oracle 사용자·역할·권한 관리"(D-db-specific O16). 같은 창(`PrincipalPropertiesDialog`, `ObjectPermissionsDialog`)과 같은 흐름(OK → 스크립트 미리 보기 →
실행, 삭제는 확인 → 미리 보기 → 실행)을 쓴다. DB별 부분은 새 `OracleSecurityDialect`(`model.admin` `security` 패키지)이고 `SecurityDialect.forObject`에 한 줄을 더했다.
Swing 번들에는 패키지·형식 종류의 이름(`SecurityLabels`, `SecurityMessages`)만 더했다.

| 항목 | 동작 | 문 |
|---|---|---|
| Security ▸ Users / Roles 폴더 | 새 사용자 / 새 역할 | `CREATE USER u IDENTIFIED BY "…"`(미리 보기는 가림, 암호를 비우면 `NO AUTHENTICATION`), 계정 잠김이면 `ACCOUNT LOCK` / `CREATE ROLE r` |
| 사용자·역할 속성 | 일반(암호, 계정 잠김), 역할(소속), 사용 권한 | `ALTER USER … IDENTIFIED BY`, `ALTER USER … ACCOUNT LOCK/UNLOCK`, `GRANT/REVOKE <role> TO/FROM` |
| 사용 권한 탭의 데이터베이스 행(현재 PDB 이름) | 시스템 권한(`SYSTEM_PRIVILEGE_MAP`), "권한 부여" = ADMIN OPTION | `GRANT CREATE SESSION TO u [WITH ADMIN OPTION]`, `REVOKE … FROM u` |
| 사용 권한 탭의 객체 행, 테이블·뷰·시퀀스·함수·프로시저·패키지·형식의 사용 권한… | 객체 권한(`DBA_TAB_PRIVS`), "권한 부여" = GRANT OPTION. 패키지 EXECUTE·DEBUG, 형식 EXECUTE·DEBUG·UNDER | `GRANT SELECT ON s.t TO u [WITH GRANT OPTION]`, `REVOKE … ON s.t FROM u` |
| 사용 권한 탭의 열 행(이름 `스키마.테이블.열`), 테이블·뷰 열 노드의 사용 권한… | 열 권한(`DBA_COL_PRIVS`) INSERT·UPDATE·REFERENCES. 개체 추가 목록에 테이블·뷰의 열(`DBA_TAB_COLUMNS`)도 나온다 | `GRANT UPDATE ("C") ON s.t TO u`, 거둘 때 `REVOKE UPDATE ON s.t FROM u` 뒤 남는 곳에 다시 GRANT |
| 삭제(Delete 키·메뉴) | 확인 → 미리 보기 | `DROP USER u` / `DROP ROLE r` |

설계 결정:

- **모델 객체 관리자가 없다.** ext.oracle `plugin.xml`의 objectManager에 사용자·역할이 없고, 사용자 만들기·지우기는 스키마 관리자
  (`OracleSchemaManager`: `CREATE USER … IDENTIFIED BY`, `DROP USER … CASCADE`)뿐이다. SWT의 권한 탭도 범용 편집기의 읽기 표였다.
  그래서 다른 DB와 같이 "읽은 상태 → 고친 상태" 차이로 문을 만든다(위 "설계 결정과 이유" 첫 항목).
- **시스템 권한은 데이터베이스 행.** SQL Server 데이터베이스 권한처럼 `ON` 없는 GRANT라 `Securable.Kind.DATABASE`(이름 = `SYS_CONTEXT('USERENV', 'CON_NAME')`)로
  둔다. 새 사용자·역할 창에도 처음부터 이 행이 있어 CREATE SESSION을 바로 고를 수 있다.
- **패키지·형식은 새 보안 개체 종류.** `Securable.Kind`에 `PACKAGE`·`TYPE`을 더했다(줄 수 있는 권한이 프로시저와 다르다: 형식의 UNDER).
  패키지 안의 프로시저·함수는 패키지로 권한을 받으므로 사용 권한… 메뉴가 없다. 형식은 스키마의 형식만(NUMBER 같은 내장 형식은 아님).
- **ADMIN OPTION과 GRANT OPTION.** 시스템 권한의 "권한 부여"는 `WITH ADMIN OPTION`, 객체 권한은 `WITH GRANT OPTION`이다. 객체 권한 REVOKE는
  Oracle이 연쇄로 거두므로 `CASCADE`를 붙이지 않는다.
- **거두기는 객체 단위.** Oracle에는 `REVOKE GRANT OPTION FOR`가 없고, REVOKE에는 열 목록이 없다(열 권한 하나만 거둘 수 없다. Oracle Security Guide
  "Revoking Column-Selective Object Privileges": 그 권한을 테이블 전체에서 거둔 뒤 남길 열에 다시 준다). 그래서 문을 만들 때 한 대상(객체와 그 열들)의 행을
  묶는다(`OracleSecurityDialect.diffObjects`): 어느 행에서든 거두거나 "권한 부여"만 끄는 권한은 그 대상에서 `REVOKE` 한 번, 그다음 그 권한이 남아야 하는
  곳(테이블, 다른 열, 권한 부여를 끈 행)에 `GRANT`, 열 권한은 `GRANT UPDATE ("A", "B") ON …`처럼 열 목록으로 준다. 테이블 권한과 열 권한은 다른 GRANT 문이다.
  테이블이나 열 하나의 사용 권한 창은 그 행만 편집하므로, 창을 열 때 같은 테이블의 테이블 권한·열 권한을 함께 읽어 두고 다시 줄 몫에 쓴다
  (테이블의 UPDATE를 거두면 그 사용자의 열 UPDATE도 다시 준다).
- **DROP USER에 CASCADE를 붙이지 않는다.** 모델의 스키마 관리자와 다르다. 객체가 있으면 서버가 ORA-01922로 거부하고 오류 창에 실패한 문이 보인다.
  객체까지 지우려면 미리 보기를 쿼리 창으로 열어 CASCADE를 붙인다(되돌릴 수 없는 일을 기본으로 하지 않기 위해).
- **새 이름.** 따옴표 없는 식별자로 쓸 수 있는 이름은 Oracle 규칙대로 대문자로 바꾼다(`chr_p3_user` → `CHR_P3_USER`). 이름 바꾸기는 Oracle에 없어 막는다.
- **목록.** 역할 소속에는 `DBA_ROLES` 전부(CONNECT, RESOURCE 같은 Oracle 역할 포함). 권한 받을 대상·객체 추가 목록에서는 Oracle이 관리하는
  사용자·역할(`ORACLE_MAINTAINED = 'Y'`, 12c+)을 뺀다. 읽기는 DBA 뷰라 SELECT_CATALOG_ROLE 등이 없으면 서버 오류가 그대로 보인다.
- **ORACLE LICENSE GUARD:** `DBA_USERS`, `DBA_ROLES`, `DBA_ROLE_PRIVS`, `DBA_SYS_PRIVS`, `DBA_TAB_PRIVS`, `DBA_COL_PRIVS`, `DBA_OBJECTS`, `DBA_TAB_COLUMNS`,
  `SYSTEM_PRIVILEGE_MAP`만 쓴다(팩 필요 없음).
- 디렉터리 권한, 23ai 스키마 권한, 기본 테이블스페이스·할당량·프로필은 다루지 않는다(표에 나오지 않고 바꾸지도 않는다).
- **기본·임시 테이블스페이스, 할당량, 프로필을 바꾸는 칸이 없는 이유.** SWT에도 없었다(SWT 감사 D58, 커밋 `263b8ddb45`에서 확인). SWT 새 사용자 창
  (`OracleSchemaConfigurator.NewUserDialog`)은 이름·암호만 받았고, 모델이 만드는 문은 `CREATE USER … IDENTIFIED BY`뿐이며 사용자를 ALTER하는 관리자가 없었다.
  기본·임시 테이블스페이스와 프로필은 `OracleUser`의 읽기 전용 `@Property`(`editable` 없음, 연결의 "DBA 뷰 항상 사용"이 켜져 있을 때만 보임)였고,
  할당량은 사용자 DDL(`DBMS_METADATA.GET_GRANTED_DDL`의 TABLESPACE_QUOTA)에만 나왔다. Swing도 같은 모델을 속성 패널(`PropertyCollector`)과 DDL로 보여 준다.

### 확인 (2026-11-08, Oracle Free 23ai FREEPDB1, system 계정)

Swing 제품을 개인 작업 공간으로 한 번 띄우고 EDT 시험 에이전트로 확인했다. 결과는 `sqlplus`로 DBA 뷰를 읽어 확인했다.

| 단계 | 미리 보기 | DB 결과 |
|---|---|---|
| Roles ▸ 새 역할… `chr_p3_role`, 데이터베이스 행 CREATE SESSION·CREATE VIEW | `CREATE ROLE CHR_P3_ROLE; GRANT CREATE SESSION, CREATE VIEW TO CHR_P3_ROLE;` | `DBA_SYS_PRIVS` 2행 |
| Users ▸ 새 사용자… `chr_p3_user`(암호), 역할 CHR_P3_ROLE, CREATE SEQUENCE, CREATE TABLE(권한 부여) | `CREATE USER CHR_P3_USER IDENTIFIED BY '********'; GRANT CHR_P3_ROLE TO …; GRANT CREATE SEQUENCE TO …; GRANT CREATE TABLE TO … WITH ADMIN OPTION;` | 사용자 OPEN, ADMIN_OPTION YES, 그 암호로 `sqlplus` 접속됨 |
| 테이블 `CHR_P3_OBJ.CHR_TRUNC` ▸ 사용 권한… ▸ 사용자 추가, SELECT(권한 부여)·INSERT | `GRANT INSERT ON … TO CHR_P3_USER; GRANT SELECT ON … TO CHR_P3_USER WITH GRANT OPTION;` | `DBA_TAB_PRIVS` SELECT YES, INSERT NO |
| 사용자 속성: 계정 잠김, 역할 해제, CREATE TABLE·SELECT의 권한 부여만 끔, INSERT 끔 | `ALTER USER … ACCOUNT LOCK; REVOKE CHR_P3_ROLE FROM …; REVOKE CREATE TABLE FROM …; GRANT CREATE TABLE TO …; REVOKE SELECT ON …; REVOKE INSERT ON …; GRANT SELECT ON …;` | LOCKED, 역할 없음, CREATE TABLE NO, SELECT NO만 남음 |
| 사용자·역할 삭제(확인 → 미리 보기 → 실행) | `DROP USER CHR_P3_USER;` / `DROP ROLE CHR_P3_ROLE;` | 둘 다 없어짐, 트리에서도 빠짐 |

### 확인 (2026-12-15, 앱 변경 362, Oracle AI Database 26ai Free 23.26 FREEPDB1)

빌드한 Swing 제품을 스크래치 작업 공간·`CHROMITE_DATA`로 띄우고 프로세스 안 시험 에이전트(OS 입력 없음)로 Object Explorer 메뉴와 창을 조작했다. 영어와 한국어.
시험 서버 규칙(기존 계정의 로그인·역할·권한을 바꾸지 않음, 허용된 받는 사람 없음)에 따라 **Execute는 누르지 않았다**: 스크립트 미리 보기까지 확인하고 취소했다.
시험 개체는 관리 계정 스키마의 `CHR_362_TAB`(열 A, B)·`CHR_362_PKG`·`CHR_362_TYPE`(NOT FINAL)이고 끝나고 지웠다(카탈로그에서 0건 확인).

| 단계 | 결과 |
|---|---|
| 패키지·형식·열 노드의 오른쪽 클릭 메뉴 | "사용 권한…"이 있음. 패키지 안 프로시저 노드에는 없음 |
| `CHR_362_PKG` 사용 권한… ▸ PUBLIC, EXECUTE, DEBUG(권한 부여) | `GRANT EXECUTE ON SYSTEM.CHR_362_PKG TO PUBLIC;` `GRANT DEBUG ON … WITH GRANT OPTION;` |
| `CHR_362_TYPE` 사용 권한… ▸ PUBLIC, EXECUTE, UNDER | `GRANT EXECUTE, UNDER ON SYSTEM.CHR_362_TYPE TO PUBLIC;` (창 머리글 "형식: …") |
| 열 `CHR_362_TAB.A` 사용 권한… ▸ PUBLIC, INSERT, UPDATE(권한 부여) | `GRANT INSERT (A) ON SYSTEM.CHR_362_TAB TO PUBLIC;` `GRANT UPDATE (A) ON … WITH GRANT OPTION;` |
| 기존 열 권한(Oracle이 둔 `SYS.KET$_CLIENT_CONFIG` FIELD_1~3의 IMP_FULL_DATABASE UPDATE): FIELD_1 사용 권한… | IMP_FULL_DATABASE UPDATE가 읽힘. UPDATE를 끄면 `REVOKE UPDATE ON SYS."KET$_CLIENT_CONFIG" FROM IMP_FULL_DATABASE;` `GRANT UPDATE (FIELD_2, FIELD_3) ON … TO IMP_FULL_DATABASE;` |
| 같은 테이블의 사용 권한… | 테이블 SELECT를 끄면 `REVOKE SELECT …` 한 줄(열 UPDATE는 건드리지 않음). 테이블 UPDATE가 있다고 꾸민 뒤 끄면 `REVOKE UPDATE …;` `GRANT UPDATE (FIELD_1, FIELD_2, FIELD_3) …;` |
| IMP_FULL_DATABASE 역할 속성 ▸ 사용 권한 | 패키지 행(종류 "패키지")·열 행 3개가 읽힘. FIELD_1 UPDATE 끔, FIELD_2 권한 부여 켬 → `REVOKE UPDATE …;` `GRANT UPDATE (FIELD_3) …;` `GRANT UPDATE (FIELD_2) … WITH GRANT OPTION;`. 개체 추가 목록에 열(종류 "열")이 나옴 |
| 문 모양(관리 계정이 자기에게 주는 문으로 서버 구문 검사, 권한은 기록되지 않음) | 패키지·형식·열 목록 GRANT는 받아들여짐. `REVOKE UPDATE ("A") ON …`는 ORA-01750(열 단위 REVOKE 불가), `GRANT UPDATE, UPDATE ("A") …`는 ORA-01711(그래서 테이블 권한과 열 권한을 다른 문으로 쓴다), `GRANT SELECT ("A") …`는 ORA-00969 |

확인하지 못한 것: 다른 받는 사람에게 실제로 GRANT·REVOKE를 실행한 결과(서버의 열 권한 REVOKE가 테이블과 모든 열에서 거둔다는 것은 Oracle 문서와 ORA-01750으로만 확인).

## 열 권한과 기본 권한 (PostgreSQL, 2026-11-08)

SWT 감사 D-P10의 남은 부분(SWT `PostgresPermissionsEditor`의 열 권한, 모델 `PostgreRole.getPermissions`가 읽는 기본 권한). 같은 창과 같은 흐름(OK → 스크립트 미리
보기(취소 기본) → 열린 트랜잭션 질문 → 격리 연결에서 실행)이다.

| 위치 | 동작 | 문 |
|---|---|---|
| 역할 속성 ▸ 사용 권한 | 열 행(종류 "열", 이름 `스키마.테이블.열`). 개체 추가 목록에 테이블·뷰·구체화된 뷰·외부 테이블의 열도 나온다. 권한은 SELECT·INSERT·UPDATE·REFERENCES | `GRANT UPDATE (id) ON TABLE app.orders TO chr_g14_reader` |
| Object Explorer 열 노드 ▸ 사용 권한 | 그 열의 사용자·역할별 권한(테이블과 같은 창) | `GRANT SELECT (amount) ON TABLE app.orders TO chr_g14_reader` |
| 역할 속성 ▸ 기본 권한(새 탭) | 이 역할이 받을 기본 권한. "기본 권한 추가"에서 개체를 만드는 역할(FOR ROLE), 스키마((모든 스키마) 또는 하나), 개체 종류(테이블, 시퀀스, 함수, 형식 9.2+, 스키마 10+)를 고른다 | `ALTER DEFAULT PRIVILEGES FOR ROLE chr_g14_owner IN SCHEMA app GRANT INSERT ON TABLES TO chr_g14_reader` |

- **같은 권한 표, 두 탭.** 기본 권한 행은 `Securable.Kind`의 `DEFAULT_TABLES`·`DEFAULT_SEQUENCES`·`DEFAULT_FUNCTIONS`·`DEFAULT_TYPES`·`DEFAULT_SCHEMAS`이고
  사용 권한 탭과 같은 `SecurityPrincipal.getPermissions()`에 들어 있다. 두 탭은 행 거르기만 다르다. 스크립트를 만드는 차이 계산(`generateScript`)이 행 종류와 상관없이
  한 번에 하므로 표를 나누지 않았다. 종류별로 나눈 것은 줄 수 있는 권한이 다르기 때문이다(테이블 SELECT·INSERT…, 시퀀스 SELECT·UPDATE·USAGE, 함수 EXECUTE, 형식 USAGE, 스키마 CREATE·USAGE).
- **기본 권한 행의 이름은 SQL 절(`FOR ROLE o [IN SCHEMA s]`).** 언어와 상관없이 같은 글이고 실행할 문의 앞부분과 같다. 종류 칸이 "테이블(기본 권한)"처럼 무엇인지 말한다.
- **읽기.** `pg_default_acl`을 `aclexplode`로 펼쳐 이 역할이 받은 항목만 읽는다. 모든 스키마 항목(`defaclnamespace = 0`)은 IN SCHEMA 없이 쓴다(모델은 이 항목을 읽지 않는다).
  모든 스키마 항목의 ACL에는 만드는 역할 자신의 권한도 들어 있는데(`chr_g14_owner=rwU/…`), 소유자의 암묵적 권한이라 객체와 같이 뺀다(`grantee <> defaclrole`).
- **열 권한 종류.** PostgreSQL 문서의 열 권한 네 가지만 둔다. 모델 `PostgrePrivilegeType.DELETE`의 대상에 `PostgreTableColumn`이 들어 있지만 서버는 열 DELETE를 거부한다(모델 쪽 문제, 고치지 않음).
- **"개체 추가"의 열.** 개체 추가 목록은 한 번에 읽어 이름 필터로 좁히므로 열이 많은 데이터베이스에서는 목록이 길어진다(`orders.` 처럼 걸러 고른다). 열 권한이 8.4+라 그 전 서버에는 열 행이 없다.
- **문 모양.** 열은 `PostgreCommandGrantPrivilege`처럼 권한 이름 뒤에 열 목록(`SELECT (c)`), 기본 권한은 모든 GRANT·REVOKE 앞에 `ALTER DEFAULT PRIVILEGES FOR ROLE … [IN SCHEMA …]`를 붙인다.
  "권한 부여"만 끄면 `REVOKE GRANT OPTION FOR … CASCADE`(기본 권한도 같은 문법).
- `ALTER DEFAULT PRIVILEGES FOR ROLE o`는 실행하는 계정이 o의 구성원(또는 슈퍼유저)이어야 한다. 아니면 서버 오류가 실패한 문과 함께 보인다.

## MySQL/MariaDB 자원 제한 (2026-11-08)

SWT 감사 D-M5. SWT 사용자 편집기 일반 탭(`MySQLUserEditorGeneral`)의 네 값을 사용자 속성·새 사용자 창 일반 탭의 "자원 제한" 칸으로 옮겼다(역할에는 없다).

| 칸 | 키워드 | `mysql.user` 열 |
|---|---|---|
| 시간당 쿼리 수 | MAX_QUERIES_PER_HOUR | max_questions |
| 시간당 업데이트 수 | MAX_UPDATES_PER_HOUR | max_updates |
| 시간당 연결 수 | MAX_CONNECTIONS_PER_HOUR | max_connections |
| 동시 연결 수 | MAX_USER_CONNECTIONS | max_user_connections |

- 0은 제한 없음이다. 0 이상의 정수만 받는다(읽은 값이 음수면 그 값은 그대로 둘 수 있다: MariaDB는 일부 제한에 -1을 쓴다). 틀리면 그 칸으로 옮기고 알린다.
- 문: 바뀐 값만 `ALTER USER 'u'@'h' WITH MAX_UPDATES_PER_HOUR 50 …`(`MySQLCommandChangeUser.generateAlterScript`와 같음). 새 사용자는 0이 아닌 값을 `CREATE USER … WITH …` 안에 쓴다.
  ALTER USER가 없는 서버(MySQL 5.7 전, MariaDB 10.2 전)에서 SWT는 `UPDATE mysql.user`를 썼는데 FLUSH PRIVILEGES 없이는 적용되지 않아, 그 서버 문서의 `GRANT USAGE ON *.* TO … WITH …`를 쓴다.
- 모델 클래스: `SecurityPrincipal.getLimits()`(수치 제한, 켜고 끄는 `getOptions()`와 따로), `MySQLSecurityDialect`, 화면 `PrincipalPropertiesDialog`, 문구 `SecurityLabels.getLimitLabel`.

## 열린 트랜잭션 질문 (2026-11-08)

미리 보기에서 실행을 고르면 그 연결의 열린 트랜잭션을 묻는다(`ExitTransactionCheck.confirmObjectChange`, 커밋 / 롤백 / 취소, 취소가 기본). 실행은 격리 연결이라
사용자 세션의 트랜잭션을 함께 커밋하지는 않지만, GRANT·REVOKE·DROP이 그 트랜잭션의 잠금을 기다릴 수 있다(Object Explorer 유지 관리 명령과 같은 흐름). 모든 DB의 보안 변경에 적용된다.
취소하면 아무것도 실행하지 않고 속성 창이 열린 채로 남는다.

## 실행 중 취소 (2026-12-27, 작업 836)

여러 문장을 실행하는 중에 진행 창의 취소를 누르면 `SecurityDialect.execute`는 다음 문장 앞에서 멈춘다. 전에는 멈춘 뒤에도 수동 커밋 연결에서 앞의 문장을
커밋하고 정상으로 끝나, 창이 다 적용한 것처럼 닫혔다. 자동 커밋 연결도 일부만 적용한 채 같은 식으로 닫혔다.

| 연결 | 취소하면 | 화면 |
|---|---|---|
| 수동 커밋(PostgreSQL, SQL Server) | 롤백. 남는 것이 없다 | 알림 없이 속성 창이 열린 채로 남는다(다른 취소와 같음) |
| 자동 커밋, 또는 DDL을 스스로 커밋하는 DB(MySQL, MariaDB, Oracle) | 앞의 문장이 남는다 | "변경 중 일부를 적용한 뒤 취소했습니다."와 적용한 문장·적용하지 않은 문장을 보이고, 속성 창은 열린 채로 남는다. 폴더를 다시 읽는다 |
| 마지막 문장 뒤에 취소가 옴 | 수동 커밋이면 롤백. 그 밖에는 모두 적용됐으므로 성공으로 끝난다 | 위와 같음 / 창이 닫힌다 |

- 문장이 도는 중에 취소하면 드라이버가 그 문장을 오류로 끝낸다. 오류가 그 취소이면 문장 사이에서 취소한 것과 같이 알린다(작업 844, `DBExecUtils.isCanceledByUser`). 다른 오류는 실패한 문장이다.
- 취소된 문장이 적용되었는지 알 수 없으면(SQL Server의 자동 커밋 연결) 그렇게 알리고, 적용한 문장이 없어도 알린다(작업 894, [transactions.md](transactions.md) "드라이버가 만든 취소").
- DDL을 스스로 커밋하는지는 드라이버의 `dataDefinitionCausesTransactionCommit`으로 안다(유지 관리 명령의 미리 보기와 같은 판단, `ObjectMaintenanceActions.isDdlCommitting`).
- 롤백이 실패해도 커밋되지 않는다: 격리 연결을 닫을 때 끝난다([transactions.md](transactions.md)).
- `CanceledChangesException`(`model.exec`)은 적용된 문장의 수만 담는다. 보이는 글은 미리 보기와 같은 `formatScript`가 만들어 암호가 가려진다.
- 취소 여부는 커밋 직전에 한 번만 읽는다. 커밋하는 중에 온 취소는 되돌리지 않고 성공으로 끝난다.
- 개체 탐색기의 유지 관리 명령(`ObjectMaintenanceActions.execute`)도 같은 코드였고 같이 고쳤다. PostgreSQL에서 여러 데이터베이스의 개체를 함께 골랐으면
  데이터베이스마다 트랜잭션이 따로이므로, 이미 끝난 데이터베이스의 문장은 적용한 문장으로 알린다.
- 일부가 적용된 뒤 열려 있는 창은 아래 "일부만 적용된 뒤"를 따른다.

## 일부만 적용된 뒤 (2026-12-27, 작업 839)

실패나 취소로 앞의 문장만 적용되면 속성 창과 사용 권한 창은 열린 채 남는다. 전에는 다음 확인이 적용한 문장까지 처음부터 다시 보냈다. 새 사용자는 `CREATE USER`가
"이미 있음"으로 실패해 그 창에서는 끝낼 수 없었다. 적용된 부분을 창에서 바꾸면(예: 이미 준 권한의 확인란을 끔) 그것을 되돌리는 문장 없이 "변경 내용이 없음"이거나 성공으로 끝났다.

- 창은 적용된 문장을 기억한다(`applied`). 스크립트는 늘 "읽은 상태 → 고친 상태"의 전체다. 그 앞부분이 적용된 문장과 같으면 나머지만 보내면 정확히 고친 상태가 된다
  (`ScriptPreviewDialog.withoutApplied`, 작업 창도 쓴다: [swing-job-schedulers.md](swing-job-schedulers.md) "실행 중 취소"). 미리 보기와 스크립트 단추도 나머지만 보인다.
- 앞부분이 다르면 적용된 것을 바꾼 것이다. 보내지 않고 창을 닫고 개체를 다시 열라고 알린다.
- 실패하면 앞에 적용된 문장도 알린다(`script_failed_partial`). 몇 개가 남았는지는 `ExecutionException.getAppliedCount`가 말한다: 수동 커밋이고 DDL이 되돌려지는 DB는 0이다.
  DDL을 스스로 커밋하는지는 문장을 보내기 전에 읽는다. 도중에 끊긴 연결은 답하지 않는다.
- **주체를 다시 읽지 않는 이유.** 새 주체에는 아직 모델 개체가 없고, 이름이 바뀐 주체의 개체는 옛 이름을 가진다. 창의 편집본은 새 주체인지에 따라 다른 문장을 만들므로
  원본만 바꿔서는 맞지 않는다. 다시 읽은 원본에 편집본을 맞추려면 DB 네 종류의 문장 만들기를 모두 고쳐야 한다.
- 적용된 암호 문장은 창이 닫힐 때까지 창 안에 남는다. 암호 칸도 그때까지 글자를 가지고 있다.

### 확인 (2026-11-08, `chromite/privileges-replication`)

빌드한 Swing 제품을 개인 작업 공간·`CHROMITE_DATA`(스크래치)로 한 번 띄우고 프로세스 안 EDT 시험 에이전트(OS 입력 없음)로 조작했다. 영어(`-nl en`)와 한국어(OS 기본).
시험 개체는 이 작업이 만든 것만 썼고 끝나고 지웠다(PostgreSQL DB `chr_g14`·역할 `chr_g14_owner`/`chr_g14_reader`, MariaDB DB `chr_g14`·`'chr_g14_user'@'%'`).

| DB | 단계 | 미리 보기 | DB 결과 |
|---|---|---|---|
| PostgreSQL 17 | `chr_g14_reader` 속성: 사용 권한 탭에 기존 열 권한 `app.orders.id`(SELECT), 기본 권한 탭에 `FOR ROLE chr_g14_owner IN SCHEMA app`(테이블, SELECT)가 읽힘. 열 id UPDATE, 테이블 기본 권한 INSERT, 기본 권한 추가(chr_g14_owner, 모든 스키마, 시퀀스) USAGE 권한 부여 | `GRANT UPDATE (id) ON TABLE app.orders TO chr_g14_reader;` `ALTER DEFAULT PRIVILEGES FOR ROLE chr_g14_owner IN SCHEMA app GRANT INSERT ON TABLES TO chr_g14_reader;` `ALTER DEFAULT PRIVILEGES FOR ROLE chr_g14_owner GRANT USAGE ON SEQUENCES TO chr_g14_reader WITH GRANT OPTION;` | `attacl` `chr_g14_reader=rw`, `pg_default_acl` app/r `ar`, 전체/S `U*` |
| | 열 노드 `amount` ▸ 사용 권한… ▸ 사용자 추가, SELECT | `GRANT SELECT (amount) ON TABLE app.orders TO chr_g14_reader;` | `amount` `chr_g14_reader=r` |
| | 다시 연 속성: 테이블 기본 권한 행 제거, 시퀀스 권한 부여 끔, 열 id UPDATE 끔 | `REVOKE UPDATE (id) …;` `ALTER DEFAULT PRIVILEGES … IN SCHEMA app REVOKE INSERT, SELECT ON TABLES FROM …;` `ALTER DEFAULT PRIVILEGES … REVOKE GRANT OPTION FOR USAGE ON SEQUENCES FROM … CASCADE;` | app/r 항목 없어짐, 시퀀스 `U`, id `r` |
| MariaDB 11 | `chr_g14_user`(시간당 쿼리 100, 동시 연결 3으로 만듦) 속성: 네 값이 읽힘. "abc" → 경고 후 그 칸으로. 0/50/5로 바꿈 | `ALTER USER 'chr_g14_user'@'%' WITH MAX_QUERIES_PER_HOUR 0 MAX_UPDATES_PER_HOUR 50 MAX_USER_CONNECTIONS 5;` | `mysql.user` 0, 50, 0, 5 |
| | 수동 커밋 연결에서 쿼리 창 INSERT로 트랜잭션을 연 채 시간당 연결 수 10 → 실행 | `ALTER USER … WITH MAX_CONNECTIONS_PER_HOUR 10;` | "커밋하지 않은 트랜잭션"(취소 기본): 취소 → 바뀌지 않음, 속성 창 남음. 다시 실행 → 롤백 → 적용(max_connections 10, INSERT한 행 없음) |

## 남긴 것

- **Oracle:** 디렉터리 등 그 밖의 객체 권한, 23ai 스키마 권한, 기본 테이블스페이스·할당량·프로필 편집(SWT에도 없음), DROP USER CASCADE 선택 칸(위 "Oracle").
- **SQL Server 데이터베이스 사용자·역할 폴더와 새 데이터베이스 역할:** 탐색기에 폴더가 없다(위 설계 결정). 서버 역할 만들기, 서버 수준 권한(보안 개체의 서버 종류),
  열 단위 권한, 인증서·비대칭 키 로그인도 하지 않았다.
- **MySQL 8 역할**(`mysql.role_edges`)과 MariaDB 새 역할 만들기(`CREATE ROLE`): 기존 MariaDB 역할의 편집·멤버 자격·사용 권한은 된다.
  계정 만료(`PASSWORD EXPIRE`)도 아직 없다. 자원 제한은 2026-11-08에 넣었다(위). MariaDB의 MAX_STATEMENT_TIME은 SWT에 없던 값이라 넣지 않았다.
- **PostgreSQL 연결 수 제한(CONNECTION LIMIT), 역할 설명(COMMENT).** 열 권한·기본 권한은 2026-11-08에 넣었다(위). 기본 권한은 받는 역할 쪽에서만 편집한다(스키마의 사용 권한 창은 없다).
  MySQL/MariaDB·SQL Server의 열 단위 권한은 아직 없다(Oracle은 위 "Oracle").
- **유효 권한 보기**(역할을 통해 받은 권한까지 합친 SSMS "유효" 탭).
- SQL Server 로그인 속성을 열 때 접근 가능한 모든 데이터베이스를 차례로 읽는다(데이터베이스가 아주 많으면 느릴 수 있음).

## 변경 이력

- 2026-11-06 최초 작성: 로그인·사용자·역할 속성과 새로 만들기, 삭제, 개체 사용 권한(SQL Server, PostgreSQL, MySQL/MariaDB).
- 2026-11-08 Oracle 사용자·역할·시스템 권한·객체 권한(`OracleSecurityDialect`), Oracle Free 23ai에서 만들기·부여·회수·삭제 확인.
- 2026-11-08 삭제 확인과 스크립트 미리 보기의 기본 단추를 취소로 바꿈(모든 DB, 공용 동작 변경): Enter 두 번으로 DROP·GRANT가 실행되지 않게. 삭제 확인 단추는 예/아니요 → 삭제/취소.
- 2026-11-08 PostgreSQL 열 권한·기본 권한(D-P10), MySQL/MariaDB 자원 제한(D-M5), 실행 전 열린 트랜잭션 질문(모든 DB). PostgreSQL 17·MariaDB 11에서 확인(위 "확인 (2026-11-08, `chromite/privileges-replication`)").
- 2026-12-01 "쿼리 창에서 열기"의 창: SQL Server 스크립트의 `USE`가 대화상자 개체의 DB 밖으로도 가면 자기 세션에서, 그 DB뿐이면 그 DB에서 돎
  (`SecurityCommands.openInQueryWindow`, `chromite/preview-scripts-own-session`, 앱 변경 #202, [swing-sql-editor-session-ui.md](swing-sql-editor-session-ui.md) "여러 곳으로 옮겨 가는 글: 미리 보기·보안·복원 창").
  전에는 주 세션을 함께 쓰는 창에서 성공해도 공유 세션이 마지막 `USE`의 DB에 남았다. 회귀 테스트는 실행하지 않았다.
- 2026-12-15 Oracle 패키지·형식·열 권한(`Securable.Kind.PACKAGE`·`TYPE`, `DBA_COL_PRIVS`), 한 객체의 행을 묶어 거두고 다시 주기(`OracleSecurityDialect.diffObjects`)
  (`chromite/port-oracle-object-privileges`, 앱 변경 362, SWT 감사 B-O3·D-O16). 위 "확인 (2026-12-15, 앱 변경 362, …)". 회귀 테스트는 실행하지 않았다.
- 2026-12-15 Oracle 사용자의 기본·임시 테이블스페이스·할당량·프로필: SWT도 편집하지 않았음을 확인해 위 "Oracle"에 근거를 적음(코드 변경 없음,
  `chromite/port-oracle-user-tablespace-quota-profile`, 앱 변경 391, SWT 감사 D-O16, 결정 D58).
- 2026-12-27 수동 커밋 연결에서 문장이 실패하고 롤백도 실패하면 롤백의 오류가 처음 오류를 가리던 것(작업 814, `chromite/task-814-cron-rollback`). 회귀 테스트는 실행하지 않았다. 영향받을 수 있는 기능:
  보안 창의 실행 오류.
- 2026-12-27 문장 사이에서 취소하면 수동 커밋은 롤백하고, 되돌릴 수 없는 문장은 적용한 것과 적용하지 않은 것을 알림(작업 836, `chromite/task-836-security-cancel`, 위 "실행 중 취소").
  회귀 테스트는 실행하지 않았다. 영향받을 수 있는 기능: 보안 창의 적용과 삭제, 개체 탐색기의 유지 관리 명령(잘라내기, 트리거, 새로 고침, 컴파일, 저장소).
- 2026-12-27 일부만 적용된 뒤 열려 있는 창이 적용한 문장을 다시 보내지 않고, 실패하면 적용된 문장도 알림(작업 839, `chromite/task-839-security-retry`, 위 "일부만 적용된 뒤").
  회귀 테스트는 실행하지 않았다. 영향받을 수 있는 기능: 로그인·사용자·역할의 속성과 새로 만들기, 개체의 사용 권한, 보안 창의 스크립트 단추, 보안 개체 삭제.
- 2026-12-27 `withoutApplied`를 작업 창과 함께 쓰도록 `ScriptPreviewDialog`로 옮김. 동작은 같다(작업 847, `chromite/task-847-task-window-end`). 회귀 테스트는 실행하지 않았다.
  영향받을 수 있는 기능: 로그인·사용자·역할의 속성, 개체의 사용 권한.
- 2026-12-27 실행 중인 문장의 취소를 실패로 알리지 않음(작업 844, `chromite/task-844-explorer-partial`), 위 "실행 중 취소". 회귀 테스트는 실행하지 않았다.
