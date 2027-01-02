# PostgreSQL 계열 DDL의 권한

## 목적

권한을 넣어 만든 DDL을 실행하면 새 객체의 권한이 원본과 같아야 한다. 많으면 원본이 막아 둔 것을 열고, 적으면 쓰던 사람이 쓰지 못한다.

## 구조

| 번들 | 클래스 | 역할 |
|---|---|---|
| `ext.postgresql` | `PostgreUtils.extractPermissionsFromACL` | 카탈로그의 ACL(`relacl`, `proacl`, `nspacl`, `attacl`, `defaclacl`)을 권한 목록으로 읽음. 읽지 못하면 `UNREAD_PERMISSIONS` |
| `ext.postgresql` | `PostgreUtils.getObjectGrantPermissionActions` | 객체 하나의 소유자, `REVOKE`, `GRANT` 문장 |
| `ext.postgresql` | `PostgreCommandGrantPrivilege` | 받는 사람 하나의 `GRANT`·`REVOKE` 문장 |
| `ext.postgresql` | `PostgreRole.getPrivileges` | 역할 DDL의 권한 |

- 쓰는 곳: SQL 생성의 DDL(권한 포함을 켰을 때), 객체의 DDL에서 같은 선택지를 켠 것, 역할의 DDL. 스키마 비교, 객체 복사, Agent의 `getObjectDdl`은 권한을 넣지 않으므로 이 글을 쓰지 않는다.
- GaussDB, Kingbase, Greenplum과 그 밖의 PostgreSQL 계열도 같은 메서드를 쓴다.

## 설계 결정과 이유

- **권한마다 자기 `WITH GRANT OPTION`.** `WITH GRANT OPTION`은 문장 전체에 걸린다. 그래서 그것이 있는 권한과 없는 권한을 두 문장으로 쓴다. 한 문장에 모든 권한이 있으면 `ALL`로 쓴다.
- **열 권한은 권한마다 열을 쓴다.** `GRANT SELECT, UPDATE (c)`의 `SELECT`는 테이블 전체의 권한이다. `GRANT SELECT (c), UPDATE (c)`로 쓴다.
- **없어진 기본 권한을 거둔다.** 새 객체는 소유자의 모든 권한을, 함수와 프로시저는 `PUBLIC`의 `EXECUTE`까지 가지고 생긴다. 원본의 ACL에 그것이 없으면 `GRANT` 앞에 `REVOKE ALL … FROM`을 쓴다(pg_dump와 같다). ACL이
  비어 있어도 같다: 아무도, 소유자도 권한이 없다는 뜻이다. ACL이 `NULL`이면 기본 권한 그대로라는 뜻이라 거두지 않는다.
- **읽지 못한 권한은 빈 권한이 아니다.** 드라이버가 배열을 주지 않거나 읽다가 실패하면 문장 대신 읽지 못했다는 주석을 쓴다. 빈 목록으로 보면 모든 권한을 거두는 문장이 된다.
- **모두(`PUBLIC`)와 `"PUBLIC"`이라는 역할은 다르다.** PostgreSQL은 소문자 `public`만 예약어로 막으므로 대소문자가 다른 이름의 역할이 있을 수 있다. ACL에서 받는 사람이 비어 있는 것만 모두이고, 모델에서는 `public`이다.
  역할이면 따옴표로 쓴다.
- CockroachDB는 준 권한만 알려 주고 소유자의 권한은 알려 주지 않으므로, 소유자에게서 거두지 않는다.

## 남긴 것

- 형식과 도메인의 권한(`typacl`)은 DDL에 쓰지 않는다. 모델이 형식의 권한을 읽지 않는다.
- 권한을 준 사람(grantor)은 옮기지 않는다. 문장을 실행한 사람이 준 것이 된다.
- 스키마 전체의 DDL은 기본 권한(`ALTER DEFAULT PRIVILEGES`)을 객체 뒤에 쓴다. 기본 권한이 있는 스키마에 객체를 나중에 따로 만들면 그 권한이 더해진다.

## upstream 대비 변경점

- upstream은 받는 사람마다 한 문장을 쓰고 하나라도 있으면 `WITH GRANT OPTION`을 붙였다. 모든 권한이면 `ALL`로 쓰면서 그것을 잃었고, 열 목록은 마지막 권한에만 붙였다.
- upstream은 ACL이 비어 있으면 아무것도 쓰지 않았고, 대소문자에 관계없이 `public`이면 모두로 보았다.
- 역할의 DDL은 스키마, 시퀀스, 구체화된 뷰의 `WITH GRANT OPTION`을 잃었다.

## 확인

- PostgreSQL 17에서 스키마 하나의 객체 35개(테이블, 열, 뷰, 구체화된 뷰, 시퀀스, 함수, 프로시저, 집계 함수, 형식, 스키마, 기본 권한)를 서로 다른 권한으로 만들고, 만든 DDL을 다른 스키마에서 실행해 `relacl`, `attacl`, `proacl`,
  `nspacl`, `defaclacl`, `typacl`을 원본과 견주었다. 형식 하나("남긴 것")를 뺀 34개가 같았다.
- `"PUBLIC"`이라는 역할은 서버에 만들지 않고 단위 테스트(`PostgreProcedurePermissionsDDLTest`)로만 확인했다.

## 변경 이력

- 2027-01-02 작업 1460(`chromite/task-1460-ddl-permissions`): 처음 씀. 만든 DDL의 권한을 원본과 같게 함. 회귀 테스트는 실행하지 않았다. 영향받을 수 있는 기능: PostgreSQL 계열에서 권한을 넣은 SQL 생성과 역할의 DDL.
