# 호출문의 OUT 매개 변수 자리

## 목적

쿼리 창에서 `{ CALL db.p(5, ?) }`처럼 IN 자리에 값(글자)을 쓰고 OUT 자리에 `?`를 둔 호출문이 MariaDB에서도 실행되고, OUT 값이
MySQL에서처럼 결과 표 한 행으로 보이게 한다(앱 변경 236, 브랜치 `chromite/mariadb-out-param-call`). SQL 생성 ▸ CALL이 MySQL·MariaDB
프로시저에 만드는 글(`{ CALL db.p(:a, ?) }`)은 `:a`에 값을 넣으면 이 모양이 된다. 쿼리 창의 매개 변수 값은 SQL 글자로 들어간다
(`QueryParameterBinder`).

## 문제

MariaDB 11.8(번들 드라이버 MariaDB Connector/J 3.5.10)에서 IN 인수가 글자이고 OUT이 `?`인 호출은 혼자 실행해도
`SQL 오류 [07004]: Parameter at position 1 is not set`으로 실패했다. 같은 글이 MySQL 8.4(MySQL Connector/J 9.7.0)에서는 실행됐다.
OUT만 있는 호출, OUT이 앞에 있는 호출(`(?, 5)`), `?`만 있는 호출은 MariaDB에서도 실행됐다.

## 근본 원인

`model.jdbc` `JDBCCallableStatementImpl`은 문장을 만들 때 드라이버의 `ParameterMetaData`를 읽어 OUT·INOUT인 n번 매개 변수를
`registerOutParameter(n)`으로 등록하고(`bindProcedureFromJDBC`), 실행 뒤 같은 n번으로 값을 읽는다(`getOutputParametersFromJDBC` →
`JDBCResultSetCallable`). JDBC는 이 메타데이터가 문장의 `?` 자리를 차례로 설명한다고 정한다.

드라이버마다 실제로 돌려주는 것을 따로 확인했다(앱 밖의 JDBC 프로그램, `{ CALL chr_236_a.chr_236_in_out(5, ?) }`, 프로시저 `(IN a, OUT o)`):

| 드라이버 | 메타데이터 개수 | 모드 | 메타데이터 번호로 등록하면 |
|---|---|---|---|
| MariaDB Connector/J 3.5.10 → MariaDB 11.8 | 2 (선언된 매개 변수 전부) | 1 IN, 2 OUT | 07004 "Parameter at position 1 is not set" |
| MariaDB Connector/J 3.5.10 → MySQL 8.4 | 2 | 1 IN, 2 OUT | 07004 |
| MySQL Connector/J 9.7.0 → MySQL 8.4 | 1 (`?` 자리) | 1 OUT | 실행, o = 10 |
| mssql-jdbc 13.4.0 → SQL Server 2022 | 2 (선언된 매개 변수 전부) | 1 IN, 2 OUT | "인덱스 2이(가) 범위를 벗어났습니다" |
| PgJDBC 42.7.14 (`CALL p(5, ?)`) | 1 (`?` 자리) | 1 IN | 해당 없음(OUT 값은 결과 행으로 옴) |
| ojdbc11 23.2 | `getParameterMetaData`가 ORA-17023 | - | 해당 없음(프로시저 메타데이터로 등록) |

MariaDB와 SQL Server 드라이버는 호출문의 메타데이터로 프로시저에 선언된 매개 변수를 선언 순서로 돌려준다. 글자 인수가 OUT보다 앞에
있으면 메타데이터 번호(2)와 `?` 자리 번호(1)가 어긋나, 없는 자리를 등록하고 있는 자리는 비운다. OUT이 첫 인수이거나 모든 인수가 `?`이면
두 번호가 같아서 실행됐다.

## 고침

`JDBCCallableStatementImpl`이 메타데이터 번호와 `?` 자리 번호를 따로 다룬다.

- `mapParametersToMarkers(dialect, query, metaCount)`: 메타데이터 개수가 문장의 `?` 개수와 다르고 호출의 인수 개수(첫 최상위 괄호 안의
  최상위 쉼표로 나눈 수)와 같으면, 메타데이터 n번은 n번째 인수를 설명한다고 보고 그 인수가 `?` 하나일 때 그 `?`의 자리 번호를,
  아니면 0을 준다. 문자열·따옴표 이름·주석 안의 `?`, 괄호, 쉼표는 방언의 따옴표·주석·이스케이프 문자로 건너뛴다.
  개수가 같거나 인수 목록을 맞출 수 없으면 `null`(메타데이터 번호 = 자리 번호, 전과 같음).
- `bindProcedureFromJDBC`: OUT·INOUT을 `markerOf(n)` 자리로 등록한다. 자리가 0(글자·변수 인수)이면 등록하지 않지만 OUT 개수에는
  센다(메타데이터가 OUT을 설명했으므로 프로시저 메타데이터로 다시 추측하지 않는다).
- 결과 열(`procResults.addColumn`)은 같은 `markerOf(n)` 자리로 읽는다. 자리가 0인 OUT은 열을 만들지 않는다. 커서 판별과 형식은
  메타데이터 n번으로 본다.

드라이버 ID로 가르지 않았다. 같은 모양의 메타데이터를 주는 드라이버(위 표의 SQL Server)에도 같은 규칙이 맞고, `?` 자리를 설명하는
드라이버(MySQL Connector/J, PgJDBC)는 개수가 같아 바뀌지 않는다. 메타데이터를 주지 않는 드라이버(Oracle)는 이 길을 타지 않는다.

## 확인 (2026-12-03, 한국어 150%, 이 브랜치 빌드와 고치기 전 빌드)

쿼리 창에 글을 넣고 F5(MariaDB·MySQL은 Ctrl+Enter도). 임시 객체 `chr_236_a`(MariaDB·MySQL 데이터베이스, PostgreSQL 스키마,
SQL Server 데이터베이스)와 Oracle 1521 `SYSTEM`의 `CHR_236_*` 프로시저. `?` 개수가 메타데이터와 같은 경우의 인수 목록 해석은
빌드한 클래스를 앱 밖에서 불러 따로 확인했다(문자열 안 `?`·`,`·`)`, `''`, `\'`, `/* */`, `-- `, `#`, 백틱 이름, 식 인수, 빈 인수 목록, `{ ? = CALL f() }`).

| 경우(호출 글) | MariaDB 전 → 후 | MySQL 전 → 후 | SQL Server 전 → 후 |
|---|---|---|---|
| OUT만 `(?)` | 42 → 42 | 42 → 42 | 42 → 42 |
| IN + OUT `(5, ?)` | 07004 → o = 10 | 10 → 10 | 인덱스 2 잘못됨 → 10 |
| INOUT `(?)` | x = 0 → 0 | 0 → 0 | - |
| OUT 앞, IN 뒤 `(?, 5)` | 105 → 105 | 105 → 105 | 105 → 105 |
| OUT 둘 `(?, ?)` | 7, seven → 같음 | 같음 → 같음 | 같음 → 같음 |
| IN + OUT + INOUT `(5, ?, ?)` | 07004 → o = 6, x = 0 | 6, 0 → 같음 | 인덱스 3 잘못됨 → 6, 0 |
| 중괄호 없는 `CALL p(5, ?)` | 07004 → 10 | 10 → 10 | - |
| 식 인수 `(LEAST(3, 4), ?)` | 07004 → 6 | S1009 → S1009(드라이버) | - |
| 문자열 인수 `('7', ?)` | 07004 → 14 | 14 → 14 | - |
| SQL 생성 ▸ CALL 글에서 `:a`를 5로 | 07004(#427 확인) → 10 | - | - |

- MariaDB·MySQL은 Ctrl+Enter도 F5와 같은 결과다. MariaDB `(5, ?)`는 연결 새로 고침 뒤, 연결 끊고 다시 연결한 뒤에도 10이다.
- Oracle 1521 `{ CALL p(…) }` 다섯 경우(42, 10, 105, 7·seven, 6·NULL)와 PostgreSQL `CALL p(5, NULL)`(o = 10)은 전과 후가 같다.
  PostgreSQL `CALL p(5, ?)`와 `{ CALL p(5, ?) }`는 전과 후 모두 22023 "매개 변수 1 에 대해 지정된 값이 없습니다"다(PgJDBC는 `?`를 IN으로
  알리고 OUT 값을 결과 행으로 준다. 이 길과 다른 문제).
- SQL Server의 결과 열 이름은 전과 같이 `?` 자리 번호(`1`, `2`)다. 번호 이름은 프로시저 메타데이터의 OUT 목록이 없을 때(`procedure`를
  찾지 못했거나 매개 변수를 읽지 못함) 드라이버 메타데이터로 열을 만드는 갈래에서만 쓴다. 이번 변경과 관계없다.
- INOUT `?`의 값 0은 NULL이다(아래 한계).

## 한계

- 인수 목록을 맞출 수 없는 호출(메타데이터 개수와 인수 개수가 다름)은 전과 같이 메타데이터 번호로 등록한다.
- `?`가 식 안에 있는 인수(`? + 1`)는 IN이므로 등록하지 않는다. 이런 인수와 OUT `?`가 섞이고 `?` 개수가 메타데이터 개수와 우연히 같으면
  전과 같이 메타데이터 번호로 등록한다.
- 값이 NULL인 정수 OUT은 MariaDB·MySQL·SQL Server에서 0으로 보인다(INOUT `?`에 값을 넣지 않은 경우). OUT 값의 결과 집합
  `JDBCResultSetCallable.wasNull()`이 늘 `false`를 돌려주기 때문으로 보이며, 이번 변경 전에도 같았다(Oracle은 NULL로 보임). 고치지 않았다.
- `{ CALL }`로 부르는 SQL 생성 ▸ CALL 글은 INOUT을 `?`로 만들어 넣을 값을 받을 자리가 없다. 고치지 않았다.

## upstream 대비 변경점

upstream `JDBCCallableStatementImpl`은 메타데이터 번호를 그대로 `?` 자리 번호로 쓴다. Chromite는 위 조건에서 인수 위치로 자리를 맞춘다.

## 변경 이력

- 2026-12-03 최초 작성: 메타데이터가 선언된 매개 변수를 설명하는 드라이버(MariaDB, SQL Server)에서 OUT 자리를 인수 위치로 맞춤
  (`chromite/mariadb-out-param-call`, 앱 변경 236). 회귀 테스트는 실행하지 않았다.
