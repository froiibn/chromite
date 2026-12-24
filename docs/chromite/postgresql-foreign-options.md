# PostgreSQL 계열 외부 개체의 OPTIONS

## 목적

외부 데이터 래퍼, 외부 서버, 사용자 매핑, 외부 테이블과 그 열의 DDL에는 `OPTIONS (이름 '값', …)`이 들어간다. 그 글을 그대로 실행하면
카탈로그와 같은 옵션이 만들어지게 한다.

## 구조

| 번들 | 클래스 | 역할 |
|---|---|---|
| `ext.postgresql` | `PostgreUtils.getOptionsString(dataSource, options)` | 카탈로그의 옵션 배열을 `(이름 '값', …)`으로 씀: 이름은 `DBUtils.getQuotedIdentifier`, 값은 `SQLUtils.quoteString` |
| `ext.postgresql` | `PostgreForeignDataWrapper`, `PostgreForeignServer`, `PostgreUserMapping` | `fdwoptions`, `srvoptions`, `umoptions`를 읽고 DDL을 씀 |
| `ext.postgresql` | `PostgreServerExtensionBase.getTableModifiers`, `PostgreTableColumnManager` | 외부 테이블(`ftoptions`)과 그 열(`attfdwoptions`)의 OPTIONS |

## 설계 결정과 이유

- **카탈로그의 옵션은 SQL이 아니라 `이름=값` 글이다.** 그래서 쓸 때 두 쪽 모두 방언의 규칙으로 따옴표를 붙인다. 값의 `'`를 겹쳐 쓰지 않으면
  문법 오류가 나거나, 값이 `p', user 'q`이면 오류 없이 다른 옵션이 만들어진다. 이름은 공백·쉼표·`-`·대문자가 있으면 따옴표가 필요하고,
  예약어(`"user"`, `"password"`)에도 방언이 따옴표를 붙인다. `pg_dump`도 예약어인 옵션 이름에 따옴표를 붙인다.
- **첫 `=`에서 이름과 값을 나눈다.** 이름에는 `=`가 올 수 없고, 값의 `=`는 값에 남는다.
- **읽기는 JDBC 배열로 한다**(`PostgreUtils.safeGetStringArray`). 쉼표·따옴표·역슬래시·줄바꿈이 든 값도 배열의 한 칸으로 그대로 온다.
- **`WITH (…)`(`reloptions`)는 카탈로그의 글을 그대로 쓴다.** 테이블·뷰·구체화된 뷰의 저장 옵션은 수·참거짓·정해진 이름뿐이고 서버가 그 밖의 값을
  거절하므로(PostgreSQL 17에서 확인) 따옴표가 필요한 값이 없다. 테이블스페이스의 `WITH`도 수만 받는다.

## upstream 대비 변경점

- 옵션의 이름과 값에 따옴표 규칙을 적용한다(upstream은 값의 앞뒤에 `'`만 붙인다).

## 확인

PostgreSQL 17에서 옵션 20개(값: `'`, `', user '`, `');`, `=`, 쉼표·큰따옴표·중괄호, 빈 값, 앞뒤 공백, 역슬래시, 줄바꿈, 한글. 이름: 예약어, 공백, 대문자,
쉼표, `"`, `'`, `-`, 숫자로 시작)를 래퍼·서버·사용자 매핑 둘·외부 테이블·열에 두고, 앱이 만든 DDL을 빈 데이터베이스에서 실행해 카탈로그 배열이 모두
같은 것을 보았다. 고치기 전의 글은 20개 중 12개가 실패하거나 다른 옵션을 만들었다.

## 변경 이력

- 2026-12-25 옵션의 이름과 값에 따옴표 규칙을 적용함(결함 704, `chromite/defect-704-postgres-options-quoting`). 회귀 테스트는 실행하지 않았다(영향받을 수
  있는 기능: 외부 개체의 DDL 탭·Script as·스키마 DDL, 에이전트의 `getObjectDdl`).
