# 호출문의 OUT 매개 변수 자리

## 목적

쿼리 창에서 `{ CALL db.p(5, ?) }`처럼 IN 자리에 값(글자)을 쓰고 OUT 자리에 `?`를 둔 호출문이 MariaDB에서도 실행되고, OUT 값이
MySQL에서처럼 결과 표 한 행으로 보이게 한다(앱 변경 236, 브랜치 `chromite/mariadb-out-param-call`). SQL 생성 ▸ CALL이 MySQL·MariaDB
프로시저에 만드는 글(`{ CALL db.p(:a, ?) }`)은 `:a`에 값을 넣으면 이 모양이 된다. 쿼리 창의 매개 변수 값은 SQL 글자로 들어간다
(`QueryParameterBinder`).

SQL Server에서 손으로 쓴 괄호 없는 호출(`EXEC db.dbo.p 5, ?`, `EXECUTE p ?, ?`)도 같은 `{ call }` 글처럼 OUT 값을 돌려주게 한다
(앱 변경 238, 브랜치 `chromite/exec-out-markers`, 아래 "괄호 없는 호출").

쿼리 창은 호출문(첫 낱말이 방언의 실행 키워드: SQL Server `CALL`·`EXEC`·`EXECUTE`, PostgreSQL·MySQL `CALL`) 안의 `?`를 매개 변수로 묻지
않는다(`DefaultSQLQueryParameterParser.isAnonymousParameterIgnored`). 이런 `?`는 OUT 자리로 쓰이며, `?`가 있는 호출문은
`JDBCConnectionImpl.prepareStatement`가 `prepareCall`로 준비한다(`JDBCUtils.queryHasOutputParameters`).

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
  PostgreSQL `CALL p(5, ?)`와 `{ CALL p(5, ?) }`는 전과 후 모두 22023 "매개 변수 1 에 대해 지정된 값이 없습니다"다. 2026-12-03 앱 변경 238에서
  확인한 원인: 글의 이름이 스키마를 붙인 `chr_236_a.chr_236_in_out`이라 프로시저를 찾지 못해서다(아래 "괄호 없는 호출"의 "PostgreSQL"). 이 길과 다른 문제다.
- SQL Server의 결과 열 이름은 전과 같이 `?` 자리 번호(`1`, `2`)다. 번호 이름은 프로시저 메타데이터의 OUT 목록이 없을 때(`procedure`를
  찾지 못했거나 매개 변수를 읽지 못함) 드라이버 메타데이터로 열을 만드는 갈래에서만 쓴다. 이번 변경과 관계없다.
- INOUT `?`의 값 0은 NULL이었다. 그때는 NULL인 정수 OUT이 0으로 보였고, 2026-12-03 앱 변경 237(`JDBCResultSetCallable.wasNull()`,
  docs/chromite/model-fixes.md "호출 문 OUT 매개변수의 NULL")부터 NULL로 보인다.

## 괄호 없는 호출 (앱 변경 238)

### 문제

SQL Server에서 손으로 쓴 `EXEC`·`EXECUTE` 호출은 같은 프로시저의 `{ call …(…) }` 글이 실행될 때도 실패했다.

- 창이 다른 데이터베이스(예: `master`)일 때 `EXEC chr_238.dbo.p ?, ?`: OUT만 있는 프로시저도 "매개 변수 번호 1에 값이 설정되지
  않았습니다". 같은 창에서 `{ call chr_238.dbo.p(?, ?) }`는 실행된다(앱 변경 237에서 본 오류와 같다).
- 창이 프로시저의 데이터베이스일 때 `EXEC dbo.p 5, ?`(IN 글자 + OUT `?`): "출력 매개 변수의 인덱스 2이(가) 잘못되었습니다"(S1093).
  `{ call dbo.p(5, ?) }`는 #429 뒤로 실행된다.

### 근본 원인

`JDBCCallableStatementImpl`은 호출 글에서 프로시저 이름과 인수 목록을 `이름(인수…)` 모양으로만 읽었다. T-SQL의 `EXEC 이름 인수, …`처럼
괄호 없이 인수가 이름 뒤에 바로 오는 모양은 읽지 못했다.

- 인수 목록(`mapParametersToMarkers`): 첫 최상위 괄호만 인수 목록으로 보았다. 괄호가 없으면 `null`이 되어 메타데이터 번호를 그대로 `?`
  자리 번호로 썼다. mssql-jdbc는 `EXEC` 글에도 `{ call }`처럼 선언된 매개 변수 전부를 메타데이터로 주므로(아래 표) `EXEC p 5, ?`는 없는
  2번 자리를 OUT으로 등록했다. #429가 `{ call }`에서 고친 것과 같은 원인이다.
- 프로시저 찾기(`findProcedure`의 `EXEC_PATTERN`): 이름 뒤에 `(`가 있어야 이름을 찾았다. 드라이버가 매개 변수를 알려 주지 못할 때
  (mssql-jdbc는 다른 데이터베이스의 프로시저에 `getParameterMetaData`가 "The database name component of the object qualifier must be the
  name of the current database"로 실패한다) OUT 등록은 프로시저 메타데이터(`bindProcedureFromMeta`)로 대신하는데, `EXEC` 글은 프로시저를
  찾지 못해 아무 `?`도 OUT으로 등록되지 않았다. `{ call db.dbo.p(…) }`는 이름을 찾아 실행됐다.

드라이버가 `EXEC` 글에 주는 것(앱 밖의 JDBC 프로그램, mssql-jdbc 13.4.0 → SQL Server 2022, 메타데이터 번호대로 등록):

| 글 | 메타데이터 | 결과 |
|---|---|---|
| `EXEC dbo.chr_238_out ?` (창 데이터베이스 chr_238) | 1: OUT | 42 |
| `EXEC dbo.chr_238_in_out 5, ?` | 2: IN, OUT | "인덱스 2이(가) 범위를 벗어났습니다" |
| `EXEC dbo.chr_238_in_out ?, ?` | 2: IN, OUT | "매개 변수 번호 1에 값이 설정되지 않았습니다"(1번 `?`가 IN) |
| `EXEC dbo.chr_238_out ? OUTPUT` | 1: OUT | "Incorrect syntax near 'OUTOUTPUT'"(드라이버가 OUT을 덧붙임) |
| `EXEC chr_238.dbo.chr_238_out ?` (창 데이터베이스 master) | `getParameterMetaData` 실패 | - |

### 고침

`JDBCCallableStatementImpl`이 괄호 없는 호출도 읽는다. 판별은 `BARE_CALL_PATTERN`(첫 낱말 뒤의 이름 다음에 `(`가 오지 않음) 하나로 하고,
드라이버 ID나 방언으로 가르지 않는다.

- 인수 목록(`scanArguments`): 먼저 전과 같이 첫 최상위 괄호를 인수 목록으로 읽는다. 괄호 목록이 없을 때만 이름 바로 뒤부터 글 끝(또는
  최상위 `;`)까지를 최상위 쉼표로 나눈 인수 목록으로 읽는다. 괄호가 있는 글의 결과는 바뀌지 않는다.
- 프로시저 찾기(`findProcedure`): `EXEC_PATTERN`이 찾지 못할 때만 `BARE_CALL_PATTERN`의 이름으로 찾는다.

`?`를 매개 변수로 묻지 않는 쿼리 창의 설계, `{ call }` 글, 괄호가 있는 `CALL` 글(MySQL·MariaDB·PostgreSQL·Oracle)은 바뀌지 않는다.

### 확인 (2026-12-03, 한국어 150%, 이 브랜치 빌드와 고치기 전 빌드)

쿼리 창에 글을 넣고 F5와 Ctrl+Enter(두 결과는 모든 경우에 같았다). 임시 객체: SQL Server 데이터베이스 `chr_238`, PostgreSQL 데이터베이스
`chr_238`(스키마 `public`)의 프로시저 `chr_238_out(OUT o)`=42, `chr_238_in_out(IN a, OUT o)`=a×2, `chr_238_inout(INOUT x)`=x+1,
`chr_238_in_out_inout(IN a, OUT o, INOUT x)`=a+1, x+100, `chr_238_two_out(OUT o1 int, OUT o2 varchar)`=7, seven, `chr_238_in(IN a)`.

SQL Server(창 데이터베이스 `chr_238`, 마지막 묶음만 `master`):

| 글 | 전 | 후 |
|---|---|---|
| `EXEC dbo.chr_238_out ?` | 42 | 42 |
| `EXEC dbo.chr_238_two_out ?, ?`, `EXECUTE …` | 7, seven | 7, seven |
| `EXEC dbo.chr_238_in_out 5, ?`, `EXECUTE …` | S1093 인덱스 2 잘못됨 | 10 |
| `EXEC dbo.chr_238_in_out_inout 5, ?, ?` (끝에 ` ;`를 붙여도) | S1093 인덱스 3 잘못됨 | 6, 100 |
| `EXEC dbo.chr_238_inout ?` | 1 | 1 |
| `EXEC chr_238_in_out 5, ?` (이름만) | 실행 안 함 | 10 (열 이름 `@o`) |
| `EXEC dbo.chr_238_in_out ?, ?` (IN 자리에 `?`) | 매개 변수 1 값 없음 | 같음(한계) |
| `EXEC dbo.chr_238_in_out @a = 5, @o = ?` (`OUTPUT` 붙여도) | S1093 인덱스 2 잘못됨 | 매개 변수 1 값 없음(한계) |
| `{ call dbo.chr_238_in_out(5, ?) }`, `{ call dbo.chr_238_two_out(?, ?) }` | 10 / 7, seven | 같음 |
| `EXEC dbo.chr_238_in 4` (`?` 없음) | r = 12 | 12 |
| `master` 창: `EXEC chr_238.dbo.chr_238_two_out ?, ?` | 매개 변수 1 값 없음 | 7, seven (열 `@o1`, `@o2`) |
| `master` 창: `EXEC chr_238.dbo.chr_238_in_out 5, ?` | 매개 변수 1 값 없음 | 10 |
| `master` 창: `EXEC chr_238.dbo.chr_238_out ?` | 매개 변수 1 값 없음 | 42 |
| `master` 창: `{ call chr_238.dbo.chr_238_two_out(?, ?) }` | 7, seven | 같음 |

- 후 빌드에서 연결 새로 고침 뒤(`master` 창 `EXEC chr_238.dbo.chr_238_in_out 5, ?` = 10)와 다시 연결한 뒤(`master` 창 two_out = 7, seven,
  `chr_238` 창 `EXEC dbo.chr_238_in_out 5, ?` = 10)도 같다.
- 결과 열 이름: 프로시저를 찾으면(이름만, 또는 `데이터베이스.스키마.이름`) 매개 변수 이름(`@o`)이고, 못 찾으면(`dbo.이름`) 전과 같이
  `?` 자리 번호다. 같은 이름의 `{ call }` 글과 같다. 값은 바뀌지 않는다.
- 인수 목록 해석은 빌드한 클래스를 앱 밖에서 불러 따로 확인했다(SQL Server·PostgreSQL·MySQL·기본 방언, 괄호 있는 글 15개는 전과 결과가
  같고 괄호 없는 글만 달라짐: 문자열 안 `?`·`,`, `N'it''s'`, `/* */`, `-- `, `[my p]`, `[d?b]`, 끝 `;`, 이름 붙인 인수, `? OUTPUT`,
  `@v`, 개수가 다른 메타데이터).

PostgreSQL(창 스키마 `public`): 괄호가 있는 글이라 이번 변경이 닿지 않는다. `CALL chr_238_two_out(?, ?)`, `CALL public.chr_238_in_out(5, ?)`,
`CALL chr_238_in_out(?, ?)`는 후 빌드에서만 실행했고, 나머지는 전과 후가 같다.

| 글 | 전 = 후 |
|---|---|
| `CALL chr_238_out(?)`, `CALL chr_238_in_out(5, ?)`, `CALL chr_238_inout(?)`, `CALL chr_238_in_out_inout(5, ?, ?)`, `CALL chr_238_two_out(?, ?)` | 42 / 10 / 1 / 6, 100 / 7, seven |
| `{ call chr_238_in_out(5, ?) }`, `CALL chr_238_in_out(5, NULL)` | 10 |
| `CALL public.chr_238_two_out(?, ?)`, `CALL public.chr_238_in_out(5, ?)`, `CALL public.chr_238_in_out(?, ?)` | 22023 매개 변수 1 값 없음 |
| `CALL chr_238_in_out(?, ?)` (IN 자리에 `?`) | 22023 매개 변수 2 값 없음 |

PostgreSQL의 22023은 SQL Server의 원인과 다르다. PgJDBC는 `CALL`의 `?`를 모두 IN으로 알리므로(메타데이터 OUT 0개) OUT 등록은 늘
프로시저 메타데이터(`bindProcedureFromMeta`)로 한다. 이름만 쓴 호출은 창의 기본 스키마에서 프로시저를 찾아 실행되지만,
`public.p`처럼 스키마를 붙인 이름은 `findProcedureByNames`가 데이터 소스 바로 아래(PostgreSQL에서는 데이터베이스)에서 `public`을
찾다가 실패해 아무 `?`도 OUT으로 등록되지 않는다. SQL Server의 `dbo.p`도 같은 이유로 프로시저를 찾지 못한다(드라이버 메타데이터가 있어
실행은 된다). 이 이름 찾기를 고치면 SQL Server `{ call dbo.p(…) }`의 결과 열 이름도 바뀌므로 이번에 고치지 않았다.

## 한계

- 인수 목록을 맞출 수 없는 호출(메타데이터 개수와 인수 개수가 다름)은 전과 같이 메타데이터 번호로 등록한다.
- `?`가 식 안에 있는 인수(`? + 1`)는 IN이므로 등록하지 않는다. 이런 인수와 OUT `?`가 섞이고 `?` 개수가 메타데이터 개수와 우연히 같으면
  전과 같이 메타데이터 번호로 등록한다.
- `{ CALL }`로 부르는 SQL 생성 ▸ CALL 글은 INOUT을 `?`로 만들어 넣을 값을 받을 자리가 없다. 고치지 않았다.
- 호출문의 `?`는 OUT 자리다. IN 자리에 쓴 `?`(`EXEC p ?, ?`의 1번, PostgreSQL `CALL p(?, ?)`)는 값을 받을 길이 없어 "값 없음"으로
  실패한다. 묻게 할지, NULL로 넣을지는 정하지 않았다(앱 변경 238).
- 이름 붙인 인수(`EXEC p @a = 5, @o = ?`)는 자리로 맞추지 않는다(이름 순서가 선언 순서와 다를 수 있다). `? OUTPUT`은 mssql-jdbc가 OUT을
  덧붙여 문법 오류가 되므로 OUTPUT 없이 쓴다.
- 스키마를 붙인 이름(PostgreSQL `public.p`, SQL Server `dbo.p`)은 프로시저를 찾지 못한다. 드라이버가 OUT을 알려 주지 않는 PostgreSQL에서는
  이런 `CALL`의 `?`가 등록되지 않아 22023으로 실패한다(앱 변경 238에서 확인, 고치지 않음).

## upstream 대비 변경점

upstream `JDBCCallableStatementImpl`은 메타데이터 번호를 그대로 `?` 자리 번호로 쓰고, 프로시저 이름은 `이름(`에서만 읽는다. Chromite는 위
조건에서 인수 위치로 자리를 맞추고, 괄호 없는 호출(`EXEC p 5, ?`)의 인수와 이름도 읽는다.

## 변경 이력

- 2026-12-03 최초 작성: 메타데이터가 선언된 매개 변수를 설명하는 드라이버(MariaDB, SQL Server)에서 OUT 자리를 인수 위치로 맞춤
  (`chromite/mariadb-out-param-call`, 앱 변경 236). 회귀 테스트는 실행하지 않았다.
- 2026-12-03 괄호 없는 호출(T-SQL `EXEC`·`EXECUTE`)의 인수 목록과 프로시저 이름을 읽음. PostgreSQL 22023의 원인(스키마를 붙인 이름)을
  확인해 적음(`chromite/exec-out-markers`, 앱 변경 238). 회귀 테스트는 실행하지 않았다.
- 2026-12-03 NULL인 정수 OUT이 0으로 보인다는 한계를 지움. 앱 변경 237(`JDBCResultSetCallable.wasNull()`이 문장의 `wasNull()`을 돌려줌,
  docs/chromite/model-fixes.md)이 고쳤다. INOUT `?`의 0에 대한 설명도 그에 맞춤(`chromite/exec-out-markers`).
