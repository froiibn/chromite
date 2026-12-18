# PostgreSQL 계열 루틴의 인수 기본값

## 목적

PostgreSQL 함수·프로시저의 인수 기본값을 매개 변수마다 서버가 정의한 그대로 보인다. 기본값은 Object Explorer의 Object Details
"Function parameters" 탭(Default 열)과 매개 변수 속성에 보이고, 서버가 함수 정의를 주지 않는 서버 형식(CockroachDB, Redshift 등
`supportsFunctionDefRead()`가 거짓인 것)에서는 앱이 쓰는 `CREATE OR REPLACE FUNCTION` 머리글의 `DEFAULT` 절이 된다.

## 구조

| 번들 | 클래스 | 역할 |
|---|---|---|
| `ext.postgresql` | `PostgreUtils.splitExpressionList` | 서버가 쓴 식 목록 글자를 식 하나씩으로 나눔 |
| `ext.postgresql` | `PostgreProcedure` (`loadInfo`) | 루틴 목록 쿼리의 `arg_defaults`(`pg_get_expr(p.proargdefaults, 0)`)를 나눠 마지막 입력 인수부터 채움 |
| `ext.kingbase` | `KingbaseProcedure` | 같은 방법(`sys_get_expr(p.proargdefaults, 0)`) |

- Greenplum, GaussDB 등 다른 서버 형식은 자기 쿼리로 같은 `arg_defaults` 열을 만들고 `PostgreProcedure`가 읽는다.
- 기본값은 OUT·TABLE 인수에는 없고, 기본값이 있는 입력 인수는 언제나 입력 인수의 끝에 모여 있다(서버 규칙). 그래서 나눈 목록의 마지막
  식부터 마지막 입력 인수(IN, INOUT, VARIADIC)에 붙인다.

## 설계 결정과 이유

- **식 목록으로 나눈다.** `pg_get_expr`은 기본값마다 식을 쓰고 `", "`로 잇는다(`'a,b'::text, COALESCE(1, 2), ARRAY[1, 2]`). 쉼표는 다음
  안에서는 나누지 않는다: 문자열 리터럴(`'…'`, 안의 `''`; `E'…'`는 백슬래시가 다음 글자를 묶음), 따옴표 식별자(`"…"`, 안의 `""`),
  달러 따옴표(`$$…$$`, `$tag$…$tag$`), 괄호와 대괄호. 리터럴 안 줄 바꿈은 그대로 둔다. 식마다 앞뒤 빈칸만 지운다.
- 서버는 `standard_conforming_strings`가 꺼져 있으면 백슬래시가 든 리터럴을 `E'…'`로 쓰므로, 백슬래시가 뜻을 갖는 리터럴은 늘 `E`가 붙어 있다.
  `E` 앞 글자가 식별자 글자이면 `E`는 이름의 끝이라 이스케이프 문자열로 보지 않는다. `$` 앞이 식별자 글자이거나 `$` 뒤가 태그가 아니면
  (`$1`) 달러 따옴표가 아니다.
- 따옴표나 괄호가 닫히지 않은 글자는 나누지 않고(`DBCException`) 기본값을 비워 둔다. 잘못 나눠 다른 매개 변수에 붙이는 것보다 낫다.
- **인수마다 묻는 함수를 쓰지 않는다.** `pg_get_function_arg_default(oid, n)`은 PostgreSQL 9.4부터 있고, 다른 서버 형식(Greenplum, GaussDB,
  Kingbase 등)은 자기 쿼리로 같은 열을 만든다. 루틴 목록 쿼리를 서버 형식마다 바꾸지 않고 같은 글자를 바르게 나누는 쪽을 골랐다.
- PostgreSQL에서 DDL 탭·View DDL은 `pg_get_functiondef`의 글자라 이 분리를 쓰지 않는다. Execute Procedure…와 호출 스크립트 생성은 기본값을
  쓰지 않는다.

## upstream 대비 변경점

- upstream은 이 글자를 CSV 한 줄로 읽었다(`PostgreValueParser.parseSingleObject`, 큰따옴표만 묶음, 첫 줄만 읽음). 그래서 리터럴·함수 호출·배열
  안의 쉼표에서 갈라지고 리터럴 안 줄 바꿈에서 끊겨, 기본값이 다른 매개 변수에 붙거나(`'a` / `b'::text`, `COALESCE(1` / `2)`) 앞의 매개 변수가
  기본값을 잃었다. 이 메서드는 지웠다(다른 쓰는 곳이 없었다).

## 확인 (2026-12-19, 결함 467)

PostgreSQL 17, 시험용 데이터베이스의 함수·프로시저 3개(기본값: `42`, `'a,b'`, `coalesce(1,2)`, `ARRAY[1,2]`, 줄 바꿈과 쉼표가 든 리터럴,
`E'x\'y,z'`, `'c:\dir,1'`, 이름에 쉼표가 든 도메인으로의 형 변환, `1.5`, `-3`; OUT 인수가 사이에 있는 함수; INOUT 프로시저)를 앱에서 열었다.

- 고치기 전: Object Details "Function parameters"의 Default가 한 칸씩 밀리고 갈라졌다(`p_plain`·`p_comma` 비어 있음, `p_call`=`42`,
  `p_arr`=`'a`, …, 줄 바꿈 뒤는 잃음). 서버 정의가 없을 때 쓰는 머리글도 같은 값으로 깨졌다.
- 고친 뒤: 매개 변수마다 서버가 인수마다 주는 기본값(`pg_get_function_arg_default`)·정의(`pg_get_functiondef`)와 같은 식이 보이고, 머리글의
  `DEFAULT` 절도 같다. 노드 새로 고침, 연결 끊고 다시 연결한 뒤에도 같다. DDL 탭은 전후 같다.
- Kingbase는 시험 서버가 없어 실행하지 못했다(같은 메서드를 부른다).

## 변경 이력

- 2026-12-19 최초 작성: 함수 인수 기본값을 CSV 한 줄 대신 SQL 따옴표·괄호 규칙으로 나눔(`PostgreUtils.splitExpressionList`), PostgreSQL과
  Kingbase 루틴 (결함 467, `chromite/defect-467-pg-arg-defaults`).
