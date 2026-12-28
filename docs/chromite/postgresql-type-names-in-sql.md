# PostgreSQL 계열의 SQL에 쓰는 형식 이름

## 목적

앱이 만드는 SQL(테이블 DDL, ALTER COLUMN … TYPE, 복합 형식 DDL, Generate SQL ▸ CALL의 "cast params")은 형식 이름을 쓴다. 그 글자가
화면에 보이는 이름 그대로이면 따옴표가 필요한 이름(`"chr_470,d"`, `"Chr470Enum"`, 공백이 든 이름)에서 문법 오류가 나고, 다른 스키마의
형식은 찾지 못하며, 카탈로그 형식 중 이름을 그대로 쓰면 다른 형식이 되는 것(`"char"`, `bit`)은 다른 열이나 다른 값을 만든다. 앱이 쓰는
형식 이름이 언제나 그 형식을 가리키게 한다.

## 구조

| 번들 | 클래스 | 역할 |
|---|---|---|
| `ext.postgresql` | `PostgreDataType.getFullyQualifiedName` | 형식 이름: `pg_catalog` 형식은 이름 그대로, 다만 `"char"`와 `"any"`는 따옴표(`CATALOG_TYPES_QUOTED_IN_SQL`). 다른 형식은 `스키마.이름`을 방언의 따옴표 규칙으로 |
| `ext.postgresql` | `PostgreDataType.getTypeNameInSQL(typeMod)` | 형식과 형식 수식자(`(10)`, `(10, 2)`): 열, 복합 형식 멤버, 캐스트가 쓰는 글자. 수식자 없는 `bit`는 `"bit"`, 수식자가 있는 배열은 요소 형식과 수식자 뒤에 `[]`(`varchar(5)[]`) |
| `ext.postgresql` | `PostgreDataType.getArrayElementType` | 배열 형식의 요소 형식(배열 위의 도메인은 제외): 배열 열의 형식 수식자는 요소의 것 |
| `ext.postgresql` | `PostgreAttribute.getFullTypeName` | 열 형식(Object Details·속성의 Data type, ALTER COLUMN … TYPE): `getTypeNameInSQL` |
| `ext.postgresql` | `PostgreAttribute.setFullTypeName` | 속성에서 고친 열 형식 읽기: 배열(`varchar(8)[]`)은 요소 형식을 찾아 그 배열 형식으로 두고, 수식자는 요소 형식의 규칙으로 읽음 |
| `ext.postgresql` | `PostgreTableColumnManager` | 테이블 DDL과 ADD COLUMN의 열 형식: `getTypeNameInSQL` |
| `ext.postgresql` | `PostgreDataType` (복합 형식 DDL) | 멤버 형식: 멤버의 형식 수식자로 `getTypeNameInSQL` (테이블 열과 같은 규칙) |
| `ext.postgresql` | `PostgreDialect.generateStoredProcedureCall` | Generate SQL ▸ CALL의 `cast(:a as 형식)`: `getTypeNameInSQL(-1)` (인수에는 수식자가 없다) |
| `ext.postgresql` | `PostgreDialect.mustBeQuoted` | 이름에 따옴표가 필요한지: 서버에서 읽은 형식 이름 때문에 달라지지 않음(아래 "이름의 따옴표") |
| `ext.postgresql` | `PostgreUtils.resolveTypeFullName` | 글자에서 형식 찾기: 스키마 없이 따옴표로 싼 이름(`"char"`, `"bit"`)도 그 이름의 형식으로 찾음 |
| `ext.kingbase` | `KingbaseProcedure` | 서버 정의가 없을 때 앱이 쓰는 머리글의 매개 변수 이름과 TABLE 열 이름에 따옴표(PostgreSQL 루틴과 같은 규칙) |

GaussDB, Greenplum 등 다른 PostgreSQL 계열 서버 형식은 같은 클래스를 그대로 쓴다.

## 설계 결정과 이유

- **글자는 PostgreSQL의 `format_type`처럼 쓴다.** 서버가 형식을 글자로 쓸 때와 같은 결과를 내야 그 글자가 같은 형식으로 읽힌다.
  PostgreSQL 17에서 `pg_catalog` 형식 220개마다 이름 그대로를 `to_regtype`·`to_regtypemod`로 읽어 본 결과 다른 것은 셋이었다.
  - `char`: 그대로 쓰면 `character(1)`(bpchar)이다. 1바이트 형식 `"char"`는 따옴표로 쓴다.
  - `any`: 예약어라 그대로 쓰면 문법 오류다. `"any"`로 쓴다.
  - `bit`: 그대로 쓰면 `bit(1)`이다. 길이가 붙을 때(`bit(3)`)는 그대로 쓰고, 길이가 없을 때만 `"bit"`로 쓴다. 비트 리터럴로 만든 열
    (`CREATE TABLE … AS SELECT B'101'`)과 `bit` 인수가 길이 없는 bit다. `format_type`도 이때 `"bit"`로 쓴다.
  - 그 밖에 키워드인 이름(`varchar`, `numeric`, `time`, `timestamp`, `interval`, `json`)은 그대로 써도 같은 형식이므로 그대로 둔다.
    그래서 보통 형식의 글자(`int4`, `varchar(10)`, `numeric(10, 2)`, `timestamptz`, 배열 `_text`, `bit(3)`)는 바뀌지 않는다.
- **열 형식은 화면과 SQL이 같은 글자다.** `PostgreAttribute.getFullTypeName`은 Object Details의 Data type에도 보이고 ALTER COLUMN … TYPE에도
  들어간다. 그래서 `"char"` 열은 psql의 `\d`처럼 `"char"`로 보인다. 이 글자를 형식 칸에 다시 넣어도 같은 형식으로 찾도록
  `resolveTypeFullName`이 스키마 없는 따옴표 이름을 받는다.
- **CALL 캐스트는 형식 모델의 글자를 쓴다.** 예전에는 표시 이름(`getFullTypeName`)을 써서 `cast(:a as chr_470,d)`, `cast(:c as Other D)`처럼
  따옴표와 스키마가 빠졌다. 이제 `cast(:a as public."chr_470,d")`, `cast(:c as chr_470_other."Other D")`, `cast(:a as "char")`,
  `cast(:c as "bit")`로 쓴다. `"bit"` 캐스트가 아니면 `B'101'`이 `1`로 잘린다.
- **복합 형식 멤버는 테이블 열과 같은 글자다.** 멤버의 형식은 멤버의 형식 수식자(`atttypmod`)로 `getTypeNameInSQL`이 쓴다. 일반 방언의
  수식자 규칙(`SQLUtils.getColumnTypeModifiers`)은 문자·숫자 종류의 길이만 알아서 `bit(3)`, `varbit(5)`, `timestamp(3)`, `timetz(2)`,
  `interval day to second(1)`의 수식자를 빠뜨렸고, 길이 없는 bit 멤버를 `bit`(곧 `bit(1)`)로 썼다. 형식 처리기의 글자이므로
  `numeric(10,2)`는 테이블 DDL처럼 `numeric(10, 2)`, `numeric(12,0)`은 `numeric(12)`로 써진다(같은 형식). 형식 모델이 없는 멤버만 예전
  규칙으로 쓴다.
- **수식자가 있는 배열은 요소 형식으로 쓴다.** PostgreSQL은 배열 열에 요소의 형식 수식자를 둔다(`varchar(5)[]` 열은 `_varchar`에
  `atttypmod` 9). 배열 이름에는 수식자를 붙일 수 없어 `_varchar`로만 쓰면 길이를 잃으므로, 수식자가 있으면 요소 형식의 글자(그 형식 처리기의
  수식자 규칙)에 `[]`를 붙인다: `varchar(5)[]`, `bit(2)[]`, `numeric(10, 2)[]`, `timestamp(3)[]`, `interval day to second(1)[]`.
  `format_type`도 이렇게 쓴다. 수식자가 없는 배열은 이름 그대로 둔다(`_text`, `_varchar`, `_bit`): `varchar[]`는 같은 형식이지만 `bit[]`는
  `bit(1)[]`이다. 다차원 배열도 서버에는 같은 배열 형식이라 `varchar(5)[]`로 쓴다(`format_type`과 같음). 배열 위의 도메인은 수식자를
  갖지 않으므로 도메인 이름으로 쓴다.
- **고친 열 형식도 배열로 읽는다.** 속성의 Data type에 `varchar(8)[]`를 넣으면 예전에는 일반 규칙(`AbstractAttribute.setFullTypeName`)이
  괄호 앞 이름(`varchar`)만 남겨 배열 열을 `ALTER COLUMN a TYPE varchar(5) USING a::varchar(5)`로 요소 형식 열로 바꿨다(데이터가 사라짐,
  `bit(3)[]`은 42846으로 실패). 이제 배열 이름이면 수식자를 요소 형식의 처리기로 읽고 열 형식은 배열로 둔다. interval의 필드처럼 처리기가
  이름에서 읽는 것은 `[]`를 뗀 요소 이름(`interval day to second`)으로 읽는다. `[]`가 붙은 이름은 요소 형식을 먼저 찾아 그 배열 형식으로
  둔다: 요소 이름이 여러 낱말이면(`interval day to second`, `character varying`) 그 이름의 배열 형식(`_interval day to second`)이 없어서,
  화면에 보이는 `interval day to second(1)[]`을 다시 넣으면 형식을 찾지 못했다.
- **일반 방언(`AbstractSQLDialect`)의 캐스트는 바꾸지 않았다.** 일반 DDL도 열 형식을 형식 이름 그대로 쓰므로(`SQLTableColumnManager`) 일반
  방언에는 따옴표·스키마를 붙일 형식 모델이 없다. 이 경로를 쓰는 Oracle의 인수는 형식 객체를 내주지 않는다(`OracleProcedureArgument`).

## 이름의 따옴표 (2026-12-25, 결함 709)

같은 테이블의 DDL이 한 세션에서 열 이름을 `name`으로 쓰다가 뒤에는 `"name"`으로 썼다.

- 원인: 방언은 편집기나 SQL 미리 보기가 처음 열릴 때 서버의 형식 이름을 읽어(`JDBCSQLDialect.getDataTypes`) 형식 키워드로 더한다(색칠과 자동완성용).
  공통 규칙(`AbstractSQLDialect.mustBeQuoted`)은 형식 키워드인 이름에 따옴표를 붙인다. 그래서 쿼리 창을 한 번 열면 `name`, `text`, `uuid`, `json`,
  `money`, `oid`, `int4`와 사용자 형식 이름(도메인 `phone`)의 글이 바뀌었다. `pg_get_keywords`를 나중에 읽거나 방언을 두 번 초기화한 것이 아니다.
- 고친 것: 연결할 때의 형식 키워드(`initialTypeWords`)에 없던 형식 이름은 보통 이름처럼 대소문자와 글자만 본다. PostgreSQL은 형식 이름을 예약하지
  않으므로 따옴표가 필요 없다. 글은 연결 직후의 것 그대로이고, 연결할 때 이미 키워드인 이름(`date`, `timestamp`, `user`, `order`)은 전처럼 따옴표가 붙는다.
- 함께 고친 것: 예약어(`pg_get_keywords`의 R)인 `current_date`, `current_role`, `current_time`, `current_timestamp`, `current_user`, `localtime`,
  `localtimestamp`는 방언에 함수로 있거나 없어서 따옴표 없이 써졌고, 그 이름의 열이 있는 테이블 DDL은 문법 오류였다. 이제 따옴표를 붙인다.
- 공통 방언은 바꾸지 않았다. 다른 JDBC 방언(일반 SQL Server 모델 등)에는 같은 일이 남아 있다.

## upstream 대비 변경점

- upstream은 `pg_catalog` 형식을 늘 이름 그대로 썼고(`"char"`, `"any"`도), 열 형식은 형식 이름 뒤에 수식자를 붙이기만 했다(길이 없는 `bit`도
  `bit`). CALL 캐스트와 복합 형식 DDL의 멤버 형식은 표시 이름을 썼다. KingbaseES 머리글은 매개 변수 이름을 따옴표 없이 썼다.

## 확인 (2026-12-19, 결함 470)

PostgreSQL 17, 시험용 데이터베이스에 따옴표가 필요한 이름의 도메인, 대소문자가 섞인 열거형, 다른 스키마의 도메인·열거형, 그 배열,
`"char"`·`bit`·보통 형식 인수의 함수·프로시저와 `"char"`·`bit(3)`·길이 없는 bit 열의 테이블, 복합 형식을 두고 앱에서 확인했다.

- 고치기 전: CALL 캐스트 8개 중 7개가 실패했다(문법 오류, `function public.chr_470_char(character, character, bit, bit varying) does not exist`,
  `type "chr470enum" does not exist`). 테이블 DDL을 실행하면 `"char"` 열이 `character(1)`, 길이 없는 bit 열이 `bit(1)`이 됐다. 복합 형식 DDL은
  문법 오류였다.
- 고친 뒤: 같은 문장이 모두 실행되고(각각 되돌림, 다른 스키마만 둔 search_path에서도), 다시 만든 테이블의 열 형식이 원래와 같다.
  복합 형식은 멤버 형식이 이름대로 만들어진다. `bit` 인수에 `B'101'`을 넘기면 `101` 그대로 간다. 연결을 새로 고친 뒤와 끊고 다시 연결한 뒤에도 같다. 속성에서 열 형식을 `"char"`,
  `"bit"`로 바꾸면 ALTER COLUMN … TYPE이 그 형식으로 실행된다. 보통 형식의 글자는 전후 같다.
- KingbaseES는 시험 서버가 없어 실행하지 못했다(PostgreSQL 루틴과 같은 규칙으로 바꿈).

## 확인 (2026-12-19, 결함 471)

PostgreSQL 17에 `bit(3)`, 길이 없는 bit, `varbit(5)`, `numeric(10,2)`, `numeric(12)`, `char(4)`, `"char"`, `timestamp(3)`, `timestamptz(0)`,
`timetz(2)`, `interval day to second(1)`, 배열, 다른 스키마 도메인 등 멤버 25개의 복합 형식을 두고, 앱의 DDL 탭과 Generate SQL ▸ DDL의
글자를 두 번째 연결에서 `DROP TYPE … CASCADE` 뒤에 실행해 다시 만든 멤버 형식을 `format_type`으로 읽었다(되돌림).

- 고치기 전: `bit(3)`과 길이 없는 bit 멤버가 `bit(1)`, `varbit(5)`가 `bit varying`, `timestamp(3)`·`timestamptz(0)`·`timetz(2)`가 정밀도 없이,
  `interval day to second(1)`이 `interval`로 만들어졌다.
- 고친 뒤: 배열 멤버를 뺀 모든 멤버가 원래 형식 그대로 만들어진다. 연결을 새로 고친 뒤와 끊고 다시 연결한 뒤에도 같은 글자다.
- 배열 멤버(`varchar(5)[]`, `bit(2)[]`)는 전후 모두 요소의 수식자를 잃었다(`_varchar`, `_bit`). 테이블 열의 배열도 같았다(형식 처리기가 배열
  형식을 다루지 않음). 결함 475에서 고쳤다(아래).

## 확인 (2026-12-19, 결함 475)

PostgreSQL 17 시험용 데이터베이스에 `varchar(5)[]`, `bit(2)[]`, `numeric(10,2)[]`, `timestamp(3)[]`, `char(4)[]`, `interval day to second(1)[]`,
`varbit(5)[]`, `time(2)[]`, 다차원 `varchar(5)[][]`, `bit(1)[]`, `timestamptz(0)[]`와 수식자 없는 `varchar[]`·`text[]`·`"bit"[]`·`int4[]`·`"char"[]`·enum·도메인
배열 열의 테이블, 배열 멤버가 있는 복합 형식을 두고 앱에서 확인했다. DDL 글은 두 번째 연결에서 `DROP` 뒤에 실행해 `format_type`으로 읽었다(되돌림).

- 고치기 전: 테이블·복합 형식 DDL이 `_varchar`, `_bit`, `_numeric`, `_timestamp`, `_bpchar`, `_interval`로 써서 다시 만든 열이 수식자를 잃었다(`character
  varying[]`, `"bit"[]` 등). 속성에서 `a`(`varchar(5)[]`)의 Data type을 `varchar(8)[]`로 바꾸면 `ALTER COLUMN a TYPE varchar(5) USING a::varchar(5)`가
  실행되어 배열 열이 `varchar(5)` 열이 됐고, `bit(3)[]`은 42846("cannot cast type bit[] to bit")으로 실패했다.
- 고친 뒤: Object Details의 Columns·DDL 탭, Generate SQL ▸ DDL, 복합 형식 DDL이 `varchar(5)[]`, `bit(2)[]`, `numeric(10, 2)[]`, `timestamp(3)[]`, `bpchar(4)[]`,
  `interval day to second(1)[]`, `varbit(5)[]`, `time(2)[]`, `timestamptz(0)[]`로 쓰고, 다시 만든 모든 열이 원래 형식 그대로다. 수식자 없는 배열은 전과 같은
  글자(`_varchar`, `_text`, `_bit`, `_int4`, `_char`, `public._chr_475_mood`)다. 속성에서 `varchar(8)[]`, `character varying(10)[]`, `bit(3)[]`, `bit(4)[]`, `varbit(8)[]`,
  `varchar(20)[]`, `_varchar`, `interval day to second(2)[]`로 바꾼 ALTER가 그 배열 형식으로 실행되고 값이 남는다(`{abc,de}`, bit는 캐스트대로 `{1000,0100}`).
  스칼라 interval 열(`interval day to second(3)`)도 전처럼 바뀐다. 연결을 새로 고친 뒤와 끊고 다시 연결한 뒤에도 같은 글자다.

## 변경 이력

- 2026-12-19 최초 작성: 카탈로그 형식 `"char"`·`"any"`와 길이 없는 `"bit"`를 따옴표로 씀, CALL 캐스트·복합 형식 멤버를 형식 모델의 글자로,
  KingbaseES 머리글의 매개 변수 이름에 따옴표 (결함 470, `chromite/defect-470-type-name-quoting`).
- 2026-12-19 복합 형식 DDL의 멤버 형식을 멤버의 형식 수식자로 `getTypeNameInSQL`이 씀. `bit(3)`, `varbit(5)`, 시간 정밀도, interval 필드를
  잃고 길이 없는 bit를 `bit`로 쓰던 문제 (결함 471, `chromite/defect-471-pg-ddl-type-text`).
- 2026-12-19 수식자가 있는 배열을 요소 형식과 수식자 뒤에 `[]`로 씀(테이블 DDL, 복합 형식 DDL, ALTER COLUMN … TYPE, Data type), 속성에서 고친
  배열 열 형식을 배열로 읽음. `_varchar`·`_bit`로 써서 길이를 잃고, 형식을 고치면 배열 열이 요소 형식 열이 되던 문제 (결함 475,
  `chromite/defect-475-pg-template-conflict`).
- 2026-12-25 서버의 형식 이름을 읽은 뒤에도 이름의 따옴표가 그대로임, 함수로 등록된 예약어에 따옴표 (결함 709,
  `chromite/defect-709-postgres-ddl-identifier-quoting`, 위 "이름의 따옴표"). PostgreSQL 17에서 고치기 전과 고친 빌드로 확인했다: 키워드 491개와 형식 이름을
  더한 603개 이름의 따옴표가 쿼리 창을 연 뒤, 연결을 새로 고친 뒤, 다시 연결한 뒤에도 같고, 고치기 전의 연결 직후와는 위 예약어 일곱 개만 다르다. 예약어
  (R, T)는 모두 따옴표가 붙는다. 그 603개를 열로 둔 테이블의 DDL을 실행하면 같은 열의 테이블이 된다. 회귀 테스트는 실행하지 않았다. 영향받을 수 있는
  기능: PostgreSQL 계열(GaussDB, KingbaseES, Greenplum, Redshift 포함)의 DDL, SQL 생성, 자동완성, Schema Compare 스크립트의 이름
- 2026-12-28 속성에 친 `char`와 `char(5)`를 `character`로 읽고, ALTER COLUMN … TYPE의 USING에 길이를 쓰지 않음(작업 1070, [postgresql-column-type-change.md](postgresql-column-type-change.md)).
