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
| `ext.postgresql` | `PostgreDataType.getTypeNameInSQL(typeMod)` | 형식과 형식 수식자(`(10)`, `(10, 2)`): 열과 캐스트가 쓰는 글자. 수식자 없는 `bit`는 `"bit"` |
| `ext.postgresql` | `PostgreAttribute.getFullTypeName` | 열 형식(Object Details·속성의 Data type, ALTER COLUMN … TYPE): `getTypeNameInSQL` |
| `ext.postgresql` | `PostgreTableColumnManager` | 테이블 DDL과 ADD COLUMN의 열 형식: `getTypeNameInSQL` |
| `ext.postgresql` | `PostgreDataType` (복합 형식 DDL) | 멤버 형식 이름: `getFullyQualifiedName` |
| `ext.postgresql` | `PostgreDialect.generateStoredProcedureCall` | Generate SQL ▸ CALL의 `cast(:a as 형식)`: `getTypeNameInSQL(-1)` (인수에는 수식자가 없다) |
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
- **복합 형식 DDL은 이름만 고쳤다.** 멤버의 형식 이름은 `getFullyQualifiedName`으로 쓴다. 멤버의 수식자는 예전 규칙(일반 방언의 수식자)을
  그대로 둬서 보통 형식의 글자(`numeric(10,2)`)가 바뀌지 않는다. 그 규칙이 `bit(3)` 멤버의 길이를 빠뜨리는 것은 따로 남은 문제다.
- **일반 방언(`AbstractSQLDialect`)의 캐스트는 바꾸지 않았다.** 일반 DDL도 열 형식을 형식 이름 그대로 쓰므로(`SQLTableColumnManager`) 일반
  방언에는 따옴표·스키마를 붙일 형식 모델이 없다. 이 경로를 쓰는 Oracle의 인수는 형식 객체를 내주지 않는다(`OracleProcedureArgument`).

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
  복합 형식은 멤버 형식이 이름대로 만들어지고, `bit` 멤버의 길이만 위에 적은 남은 문제로 `bit(1)`이 된다. `bit` 인수에 `B'101'`을 넘기면 `101` 그대로 간다. 연결을 새로 고친 뒤와 끊고 다시 연결한 뒤에도 같다. 속성에서 열 형식을 `"char"`,
  `"bit"`로 바꾸면 ALTER COLUMN … TYPE이 그 형식으로 실행된다. 보통 형식의 글자는 전후 같다.
- KingbaseES는 시험 서버가 없어 실행하지 못했다(PostgreSQL 루틴과 같은 규칙으로 바꿈).

## 변경 이력

- 2026-12-19 최초 작성: 카탈로그 형식 `"char"`·`"any"`와 길이 없는 `"bit"`를 따옴표로 씀, CALL 캐스트·복합 형식 멤버를 형식 모델의 글자로,
  KingbaseES 머리글의 매개 변수 이름에 따옴표 (결함 470, `chromite/defect-470-type-name-quoting`).
