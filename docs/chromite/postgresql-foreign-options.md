# PostgreSQL 계열 외부 개체의 DDL

## 목적

외부 데이터 래퍼, 외부 서버, 사용자 매핑, 외부 테이블과 그 열의 DDL을 그대로 실행하면 카탈로그에 같은 행이 만들어지게 한다. 이름과
`OPTIONS (이름 '값', …)`에 따옴표가 필요한 글이 들어 있어도 같다.

## 구조

| 번들 | 클래스 | 역할 |
|---|---|---|
| `ext.postgresql` | `PostgreUtils.getOptionsString(dataSource, options)` | 카탈로그의 옵션 배열을 `(이름 '값', …)`으로 씀: 이름은 `DBUtils.getQuotedIdentifier`, 값은 `SQLUtils.quoteString` |
| `ext.postgresql` | `PostgreForeignDataWrapper` | `CREATE FOREIGN DATA WRAPPER`: `HANDLER`, `VALIDATOR`, `OPTIONS`(`fdwoptions`) |
| `ext.postgresql` | `PostgreForeignServer` | `CREATE SERVER`: `TYPE`, `VERSION`, `FOREIGN DATA WRAPPER`, `OPTIONS`(`srvoptions`) |
| `ext.postgresql` | `PostgreUserMapping` | `CREATE USER MAPPING`: 역할 이름이나 `PUBLIC`, `SERVER`, `OPTIONS`(`umoptions`) |
| `ext.postgresql` | `PostgreDatabase.ForeignDataWrapperCache` | 래퍼와 함께 처리기·검증 함수의 이름과 스키마를 읽음 |
| `ext.postgresql` | `PostgreForeignServer.UserMappingCache` | `pg_user_mappings`에서 매핑을 읽음 |
| `ext.postgresql` | `PostgreServerExtensionBase.getTableModifiers`, `PostgreTableColumnManager` | 외부 테이블(`ftoptions`)과 그 열(`attfdwoptions`)의 OPTIONS |

## 설계 결정과 이유

- **카탈로그의 옵션은 SQL이 아니라 `이름=값` 글이다.** 그래서 쓸 때 두 쪽 모두 방언의 규칙으로 따옴표를 붙인다. 값의 `'`를 겹쳐 쓰지 않으면
  문법 오류가 나거나, 값이 `p', user 'q`이면 오류 없이 다른 옵션이 만들어진다. 이름은 공백·쉼표·`-`·대문자가 있으면 따옴표가 필요하고,
  예약어(`"user"`, `"password"`)에도 방언이 따옴표를 붙인다. `pg_dump`도 예약어인 옵션 이름에 따옴표를 붙인다.
- **첫 `=`에서 이름과 값을 나눈다.** 이름에는 `=`가 올 수 없고, 값의 `=`는 값에 남는다.
- **읽기는 JDBC 배열로 한다**(`PostgreUtils.safeGetStringArray`). 쉼표·따옴표·역슬래시·줄바꿈이 든 값도 배열의 한 칸으로 그대로 온다.
- **`WITH (…)`(`reloptions`)는 카탈로그의 글을 그대로 쓴다.** 테이블·뷰·구체화된 뷰의 저장 옵션은 수·참거짓·정해진 이름뿐이고 서버가 그 밖의 값을
  거절하므로(PostgreSQL 17에서 확인) 따옴표가 필요한 값이 없다. 테이블스페이스의 `WITH`도 수만 받는다.

- **옵션이 없으면 `OPTIONS`를 쓰지 않는다.** `OPTIONS ()`는 문법 오류다.
- **처리기와 검증 함수는 스키마를 붙여 쓴다.** 두 함수는 서로 다른 스키마에 있을 수 있고, 스키마가 검색 경로에 없으면 이름만으로는 찾지 못한다.
  이름은 모델의 함수 개체가 아니라 래퍼를 읽는 쿼리에서 얻는다. 연결의 스키마 필터가 그 스키마를 숨기면 모델에 함수가 없어 절이 말없이 빠진다.
- **사용자 매핑은 `pg_user_mappings`만 읽는다.** 이 뷰에 역할 이름(`usename`)이 있다. `pg_authid`는 슈퍼유저만 읽을 수 있어, 그것을 붙여 읽으면 다른
  사용자는 매핑 목록이 오류였다. `umuser`가 0이면 모든 사용자의 매핑이라 `PUBLIC`으로 쓴다. `CURRENT_USER`로 만든 매핑은 카탈로그에 역할로 남으므로 그
  역할의 이름으로 쓴다.
- **서버는 매핑의 옵션을 볼 권한이 없는 사용자에게 `umoptions`를 비워서 준다.** 옵션이 없는 매핑과 구별할 수 없어 DDL에도 `OPTIONS`가 없다.
- **머리 주석의 이름은 한 줄로 쓴다**(`CommonUtils.getSingleLineString`). 이름에 줄바꿈이 있으면 그 뒤가 주석을 벗어나 문장으로 실행된다.
- 소유자, 권한, 주석(`COMMENT ON`)은 외부 데이터 래퍼·외부 서버의 DDL에 없다.

## upstream 대비 변경점

- 옵션의 이름과 값에 따옴표 규칙을 적용한다(upstream은 값의 앞뒤에 `'`만 붙인다).
- 래퍼·서버·역할 이름에 따옴표 규칙을 적용하고, 서버의 `TYPE`과 `VERSION`, 처리기와 검증 함수의 스키마를 쓰고, 빈 `OPTIONS`를 쓰지 않는다.
- 검증 함수(`getValidator`)를 처리기의 스키마가 아니라 자기 스키마에서 찾는다.
- 사용자 매핑을 `pg_authid` 없이 읽고, 매핑의 `oid`(`umid`)를 채운다.

## 확인

PostgreSQL 17에서 옵션 20개(값: `'`, `', user '`, `');`, `=`, 쉼표·큰따옴표·중괄호, 빈 값, 앞뒤 공백, 역슬래시, 줄바꿈, 한글. 이름: 예약어, 공백, 대문자,
쉼표, `"`, `'`, `-`, 숫자로 시작)를 래퍼·서버·사용자 매핑 둘·외부 테이블·열에 두고, 앱이 만든 DDL을 빈 데이터베이스에서 실행해 카탈로그 배열이 모두
같은 것을 보았다. 고치기 전의 글은 20개 중 12개가 실패하거나 다른 옵션을 만들었다.

PostgreSQL 17에서 이름 18개(보통 이름, 대문자, 공백, `"`, `'`, `-`, `;`, 줄바꿈, `\`, 한글, 숫자로 시작, `select`·`user`·`table`·`name`·`text`,
`OPTIONS (password 'x')`)로 래퍼 18개, 서버 18개, 사용자 매핑 37개(`PUBLIC`, `CURRENT_USER`, 역할), 외부 테이블 12개(열 24개)를 만들었다. 처리기, 검증 함수,
`TYPE`, `VERSION`, 옵션이 있는 것과 없는 것이 섞여 있다. 앱의 DDL 85개를 빈 데이터베이스(처리기와 검증 함수만 있음)에서 실행하니 모두 성공하고 카탈로그의
행이 모두 같았다. 전의 글은 래퍼 18개 중 0개, 서버 18개 중 0개, 매핑 37개 중 5개만 같은 행을 만들었다. 스키마 필터로 함수의 스키마를 숨긴 연결에서도
래퍼의 DDL은 같다. 따옴표가 필요한 역할은 시험 서버에 만들지 않아, 그런 이름의 매핑은 서버가 이름을 바르게 읽는 것(`role "My "Role" x" does not exist`)까지만
보았다.

## 변경 이력

- 2026-12-25 옵션의 이름과 값에 따옴표 규칙을 적용함(결함 704, `chromite/defect-704-postgres-options-quoting`). 회귀 테스트는 실행하지 않았다(영향받을 수
  있는 기능: 외부 개체의 DDL 탭·Script as·스키마 DDL, 에이전트의 `getObjectDdl`).
- 2026-12-25 외부 데이터 래퍼·외부 서버·사용자 매핑의 DDL이 실행되고 같은 행을 만듦: 이름의 따옴표, `TYPE`·`VERSION`, 함수의 스키마, `PUBLIC`, 빈 `OPTIONS`
  빼기. 슈퍼유저가 아닌 사용자도 사용자 매핑 목록을 읽음(결함 713, `chromite/defect-713-postgres-foreign-ddl`). 에이전트에 보내는 글의 비밀번호 가리기도 새
  글로 다시 확인하고 보강했다([ai-agent.md](ai-agent.md) "저장된 비밀번호 가리기"). 회귀 테스트는 실행하지 않았다(영향받을 수 있는 기능: 외부 개체의 DDL
  탭·Script as, Object Explorer의 외부 데이터 래퍼·외부 서버·사용자 매핑 목록과 속성, 에이전트의 `getObjectDdl`과 `getTableDetails`).
