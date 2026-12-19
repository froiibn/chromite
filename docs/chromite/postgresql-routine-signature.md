# PostgreSQL 계열 루틴의 SQL 시그니처

## 목적

함수·프로시저를 가리키는 문장(`DROP FUNCTION`, `COMMENT ON FUNCTION`, `ALTER FUNCTION … OWNER TO`, `… RENAME TO`, `GRANT … ON FUNCTION`)은
루틴 이름 뒤에 인수 형식 목록을 쓴다. 이 목록이 인수 형식 이름을 그대로 쓰면 따옴표가 필요한 이름(`"a,b"`, `"My Type"`, 예약어 `"select"`,
대소문자가 섞인 이름)에서 문법 오류가 나거나 다른 형식으로 읽혀 루틴을 찾지 못한다. 앱이 쓰는 이 문장들이 형식 이름과 세션의 search_path에
상관없이 그 루틴을 가리키게 한다.

## 구조

| 번들 | 클래스 | 역할 |
|---|---|---|
| `ext.postgresql` | `PostgreProcedure.makeOverloadedName` | 루틴 이름과 인수 목록. `quote`가 참이면 SQL용(인수 형식은 `PostgreDataType.getFullyQualifiedName(DDL)`), 거짓이면 탐색기 표시용 |
| `ext.postgresql` | `PostgreProcedure.getFullQualifiedSignature` | `스키마.루틴(형식, …)`: DDL 탭의 `-- DROP` 줄과 `COMMENT ON`, 소유자 변경(`generateChangeOwnerQuery`), 루틴 DDL의 GRANT, 이벤트 트리거의 `EXECUTE FUNCTION` |
| `ext.postgresql` | `PostgreProcedureManager` | 삭제(`DROP`), 주석 저장(`COMMENT ON`), 이름 바꾸기(`ALTER … RENAME TO`, 옛 이름으로 `makeOverloadedName`) |
| `ext.postgresql` | `PostgreRole` (`changeRoutineFullName`) | 역할 DDL의 루틴 권한: 권한의 객체 이름을 SQL 시그니처로 둠(`PostgreRolePrivilege.getFullObjectName`이 스키마 뒤에 붙임) |
| `ext.kingbase` | `KingbaseProcedure.makeOverloadedName` | 같은 규칙(Kingbase는 이 메서드를 따로 가짐) |

- GaussDB(`GaussDBProcedure`, `GaussDBFunctionManager`, `GaussDBProcedureManager`), Greenplum(`GreenplumFunction`)과 다른 PostgreSQL 계열 서버
  형식은 `PostgreProcedure`의 메서드를 그대로 쓴다.
- 서버 정의를 읽지 못하는 서버 형식과 새 루틴에서 앱이 쓰는 `CREATE OR REPLACE` 머리글(`generateFunctionDeclaration`)도 같은 목록을 쓴다.
  그 머리글의 `RETURNS`(`SETOF`) 형식(`PostgreProcedure.getReturnTypeNameInSQL`)과 `RETURNS TABLE (…)`의 열 형식도 인수 형식과 같은
  `getFullyQualifiedName(DDL)`로 쓴다(PostgreSQL 루틴, `KingbaseProcedure`, `GaussDBProcedure`).

## 설계 결정과 이유

- **인수 형식은 데이터 형식 모델이 DDL에 쓰는 이름으로 쓴다.** `PostgreDataType.getFullyQualifiedName(DDL)`은 테이블 DDL의 열 형식에도
  쓰는 이름이다: `pg_catalog` 형식은 이름 그대로(`int4`, `varchar`, `timestamptz`, 배열 `_text`), 그 밖의 형식은 `스키마.이름`을 방언의
  따옴표 규칙으로(`public."chr_468,d"`, `public."Chr468Enum"`, `other."Other D"`, 배열은 서버의 배열 형식 이름 `public."_chr_468,d"`). 그래서
  보통 형식의 글자는 바뀌지 않는다.
- **public 형식도 스키마를 붙인다.** 예전에는 public과 `pg_catalog` 형식만 스키마 없이 썼다. 스키마 없는 이름은 세션의 search_path로
  찾으므로, 기본 스키마를 다른 스키마로 둔 쿼리 창에서는 public 형식을 찾지 못하고, `pg_catalog`가 늘 먼저 찾아지므로 같은 이름의 카탈로그
  형식이 있으면 다른 형식이 된다. 같은 화면의 테이블 DDL이 이미 `public.형식`으로 쓰므로 그것과도 맞다.
- **탐색기 이름은 바꾸지 않는다.** `quote`가 거짓인 이름(`getOverloadedName`: 트리, 고유 이름, 스키마 비교의 키)은 예전처럼 짧게 둔다.
  SQL에 들어가는 이름만 바꿨다.
- **머리글의 반환 형식도 같은 이름으로 쓴다.** 예전에는 반환 형식과 TABLE 열 형식을 표시 이름(`getFullTypeName`, `getTypeName`)으로 써서
  `RETURNS Other D`, `RETURNS SETOF chr_471,d`, `RETURNS _chr_471,d`는 문법 오류였고, `RETURNS char`는 `"char"`가 아닌 `character`
  루틴이라 기존 루틴에 `CREATE OR REPLACE`하면 반환 형식을 바꿀 수 없다고 실패했다. 반환 형식에는 서버가 형식 수식자를 두지 않으므로
  수식자 없이 쓴다(`bit`도 `pg_get_functiondef`처럼 `bit`).
- **역할 DDL의 루틴 권한도 SQL 시그니처를 쓴다.** 역할의 권한 목록은 루틴의 탐색기 이름을 객체 이름으로 두고 GRANT에 그대로 붙였다
  (루틴 이름도 따옴표 없이). 같은 원인이라 함께 고쳤다.

## upstream 대비 변경점

- upstream은 SQL용 시그니처에서도 public과 `pg_catalog` 형식의 이름을 따옴표 없이 썼다(`dataType.getName()`). 역할 DDL의 루틴 권한은 탐색기
  이름을 썼다.

## 확인 (2026-12-19, 결함 468)

PostgreSQL 17, 시험용 데이터베이스에 인수 형식이 `"a,b"` 꼴 도메인, 공백·대소문자가 섞인 복합 형식, 대소문자가 섞인 열거형, 예약어 이름
도메인(`"select"`), 다른 스키마(대소문자가 섞인 스키마 포함)의 도메인·열거형, 그 배열, 보통 형식(`integer`, `varchar(10)`, `timestamptz`,
`text[]`)인 함수·프로시저 9개를 두고 앱에서 열었다.

- 고치기 전: DDL 탭의 `-- DROP` 줄과 `COMMENT ON`이 `chr_468_quoted(chr_468,d, Chr_468 Mixed, Chr468Enum, select)`처럼 써졌다. 앱의 이름 바꾸기와
  주석 저장은 `syntax error at or near "select"`, 삭제는 `type "_chr_468" does not exist`로 실패했다. 생성된 문장을 실행하면 public 형식에
  따옴표가 필요한 루틴은 모두 실패했고, search_path에 public이 없는 세션에서는 `public.chr_468_plain(chr_468_plain, …)`도 실패했다.
- 고친 뒤: 같은 문장이 `public.chr_468_quoted(public."chr_468,d", public."Chr_468 Mixed", public."Chr468Enum", public."select")`로 써지고,
  DDL 탭·Generate SQL(권한 포함)·역할 DDL의 문장 67개가 기본 search_path와 다른 스키마만 둔 search_path에서 모두 실행됐다(각각 되돌림).
  이름 바꾸기 4개, 주석 저장 6개, 삭제 5개를 앱의 흐름(스크립트 미리 보기 → 실행)으로 실행했고 두 번째 연결에서 결과를 확인했다. 보통 형식의
  글자(`int4, varchar, timestamptz, _text`)와 탐색기 이름은 전후 같다. 연결을 끊고 다시 연결한 뒤에도 같다.
- Kingbase·GaussDB·Greenplum은 시험 서버가 없어 실행하지 못했다(같은 메서드이거나 같은 규칙).

## 확인 (2026-12-19, 결함 471)

시험 서버의 PostgreSQL 17은 함수 정의를 주므로 머리글은 앱 안에서 모델을 직접 불러 만들었다: 실제 루틴 객체에서 서버 형식의
`supportsFunctionDefRead`만 거짓으로 바꿔 DDL을 읽고, 같은 필드로 저장 전 `PostgreProcedure`와 `KingbaseProcedure`를 만들어 머리글을 썼다
(KingbaseES는 언어를 `sys_catalog`에서 읽으므로 머리글 메서드를 직접 부르고 `LANGUAGE sql`을 붙였다). 반환 형식이 `"char"`, 다른 스키마
도메인 `"Other D"`, `SETOF "chr_471,d"`, 그 배열, `bit`, `RETURNS TABLE (…)`(`"char"`, 다른 스키마 도메인, 공백이 든 복합 형식, 열거형,
`int4[]`), 보통 형식인 함수 9개의 머리글을 두 번째 연결에서 `CREATE OR REPLACE`로 실행했다(되돌림).

- 고치기 전: 9개 중 6개가 실패했다(`RETURNS Other D`, `SETOF chr_471,d`, `_chr_471,d`, `TABLE (… b Other D …)`의 문법 오류,
  `RETURNS char`의 "cannot change return type of existing function"). KingbaseES 머리글도 같은 글자였다.
- 고친 뒤: 모두 실행되고 `pg_get_function_result`가 원래 루틴과 같다. KingbaseES 머리글도 같다. 연결을 새로 고친 뒤와 끊고 다시 연결한
  뒤에도 같은 글자다. 보통 형식(`int4`, `TABLE (a int4, b text, c numeric)`)의 글자와 서버가 준 정의(DDL 탭)는 전후 같다.
- 실제 KingbaseES·Redshift 등 함수 정의를 주지 않는 서버에서는 실행하지 못했다.

## 확인 (2026-12-19, 결함 475)

GaussDB 시험 서버가 없어 PostgreSQL 17에서 모델을 직접 불러 확인했다: 실제 루틴의 필드로 `GaussDBProcedure`를 만들어 새 루틴의 머리글과,
서버 형식의 `supportsFunctionDefRead`만 거짓으로 둔 저장된 루틴의 머리글을 쓰고 두 번째 연결에서 `CREATE OR REPLACE`로 실행했다(되돌림).

- 고치기 전: `RETURNS char`(반환 형식을 바꿀 수 없음), `RETURNS Other D`, `RETURNS SETOF chr_475,d`, `RETURNS _chr_475,d`(문법 오류).
- 고친 뒤: `RETURNS "char"`, `chr_475_other."Other D"`, `SETOF public."chr_475,d"`, `public."_chr_475,d"`로 7개 루틴이 모두 실행되고 `pg_get_function_result`가
  원래 루틴과 같다. `bit`, `int4`, `RETURNS TABLE (…)`은 전과 같은 글자다. 실제 GaussDB 서버에서는 실행하지 못했다.

## 변경 이력

- 2026-12-19 최초 작성: SQL 시그니처의 인수 형식을 DDL처럼 따옴표·스키마와 함께 씀, 역할 DDL의 루틴 권한도 같은 시그니처 (결함 468,
  `chromite/defect-468-pg-signature-quoting`).
- 2026-12-19 앱이 쓰는 머리글의 `RETURNS`·`SETOF` 형식과 `RETURNS TABLE (…)` 열 형식을 DDL 이름으로 씀(PostgreSQL, KingbaseES) (결함 471,
  `chromite/defect-471-pg-ddl-type-text`).
- 2026-12-19 GaussDB 머리글의 `RETURNS` 형식도 `getReturnTypeNameInSQL`로 씀(결함 475, `chromite/defect-475-pg-template-conflict`).
