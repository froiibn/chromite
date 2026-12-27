# SQLite의 날짜와 시각 (2026-12-28, 작업 969)

## 목적

SQLite에는 날짜 형식이 없다. 열은 받은 글이나 수를 그대로 두고, 날짜를 글자로 비교하고 늘어놓는다. 그래서 앱이 쓰는 꼴이 하나여야 한다.

앱은 `2026-12-28 10:20:30`으로 쓴다. `CURRENT_TIMESTAMP`와 `datetime()`이 주는 꼴이다. 소수와 시차는 값에 있을 때만 붙는다(`2026-12-28 10:20:30.5+09:00`, UTC는 `+00:00`). 날짜만 있으면 `2026-12-28`, 시각만
있으면 `10:20:30`이다. 기원전은 앱이 보이는 대로 `0044-03-15 BC`다.

## 전에는

| 길 | 저장한 것 |
|---|---|
| 데이터 전송·테이블 복사(다른 DB → SQLite) | 1970년부터의 밀리초 `1709169630123`. 드라이버가 그렇게 쓴다. 그리드에 수로 보이고 `date()`가 읽지 못한다. SQL Server `datetimeoffset`은 `T`가 든 글 |
| Agent `insertRows`·`updateRows`·`importCsv`·`copyTable` | `2024-02-29T10:20:30`, 0초면 `2024-02-29T00:00` |
| Agent의 `TIME` 열과 형식 없는 열 | 글을 모두 거절. 드라이버가 두 열을 NUMERIC이라고 한다 |
| Agent의 날짜 키 | `T`가 든 값만 찾았다. 그리드와 `CURRENT_TIMESTAMP`가 쓴 행은 0행이었다 |
| 그리드 편집, 앱의 CSV 가져오기, 되돌리기 스크립트, 데이터 비교의 스크립트 | 적힌 글 그대로. 지금도 같다 |

## 규칙

1. **새 테이블, 빈 열, 글만 든 열에는 글을 쓴다.**
2. **수가 든 열에는 전처럼 밀리초를 쓴다.** Java 프로그램이나 전의 앱이 만든 열이다. 글을 섞으면 정렬, `BETWEEN`, 고유 키가 알리지 않고 틀린다. 글과 수가 이미 섞인 열도 드라이버가
   쓰던 대로 밀리초다. 율리우스 날짜(실수)나 초(정수)가 든 열도 전처럼 밀리초가 된다. 앱은 수의 뜻을 알 수 없다.
3. 드라이버 속성 `date_class`를 정했으면 그대로 드라이버에 맡긴다. 연결, 드라이버, URL 가운데 어디에 적었어도 같고, 드라이버의 기본값과 같은 값이어도 정한 것이다.
4. SQLite에서 SQLite로 복사하면 값의 형식과 글을 바꾸지 않는다.
5. 이미 저장된 값은 고치지 않는다.

열에 든 것은 열마다 전송 한 번에 한 번 묻는다(`SQLiteUtils.isDateLeftToDriver`). 처음 100,000행만 본다: NULL이 대부분인 열 때문에 큰 테이블을 다 읽지 않기 위해서다. 그 안에 NULL만 있으면 글을 쓴다.

## 구조

| 자리 | 하는 일 |
|---|---|
| `SQLiteUtils.getStoredDate` | 날짜나 시각을 글로, 또는 드라이버가 밀리초로 쓸 값으로 바꿈 |
| `SQLiteValueHandler.toStoredValue` | 데이터 전송의 값. INTEGER·NUMERIC처럼 수의 열에는 전처럼 드라이버에 맡긴다 |
| `AgentValues.bindSQLite` | Agent의 값. 새 값은 위 규칙대로 쓰고, 키는 결과에 보인 값 그대로 찾는다 |

## Agent의 도구

- 키는 읽은 값 그대로 받는다: 글, 밀리초, `29/02/2024`, 빈 글. 그런 행이 없으면 새 값처럼 바꿔 한 번 더 찾는다. 그래서 `insertRows`에 준 `2024-02-29T10:20:30`으로 그 행을 다시 찾는다.
- 시차가 있는 글은 시차와 함께 저장한다. 지역 이름(`Asia/Seoul`)은 SQLite가 몰라 그때의 시차로 바꾼다.
- `DATE` 열은 시각도 받는다. SQLite는 받은 대로 두고 그리드도 그렇게 쓴다.
- 날짜가 아닌 글을 `DATE`·`DATETIME`·`TIMESTAMP`·`TIME` 열에 새로 넣는 것은 거절한다. 밀리초가 든 열은 수도 받는다.
- 형식 없는 열과 SQLite가 모르는 이름의 형식(`JSON`, `UUID`)은 글과 수를 준 대로 받는다. `copyTable`이 이런 열과 `TEXT` 열에 옮기는 시각은 `2026-12-28 10:20:30`이고, 소수 초가 있으면 `2026-12-28 10:20:30.5`다(작업 972).

## 쿼리의 날짜 매개변수

Query Library의 `date`와 `datetime` 매개변수는 어느 열과 비교되는지 알 수 없다. 그래서 열을 보지 않고 늘 SQLite의 함수가 쓰는 글을 보낸다: `2026-06-01`, `2026-06-01 10:20:30`, 소수 초는 값에 있을 때만.
쿼리 창, 예약 실행, 기록에서 다시 실행, `runLibraryQuery`, `runMonitoringChecks`가 같다(`SQLiteUtils.getParameterValue`).

- 전에는 앱이 밀리초를, Agent가 `2026-06-01T10:20:30`을 보냈다. 앱은 글로 담긴 날짜를 `=`, `BETWEEN`, `date(:p)` 어느 것으로도 찾지 못했고, Agent는 빈칸이 든 시각을 `=`로 찾지 못했다.
- `date_class`를 정했으면 드라이버가 쓰는 값이다: `INTEGER`는 밀리초(`date_precision`이 `SECONDS`면 초), `REAL`은 UTC의 율리우스 날짜, `TEXT`는 `date_string_format`의 글.
- 저장한 내보내기 작업에는 같은 값이 SQL 글자로 들어간다(`SQLiteUtils.getDateLiteral`). 이미 저장한 작업은 저장할 때의 값을 그대로 쓴다: 밀리초를 저장한 작업은 계속 밀리초로 비교한다.
- 02:30과 `1582-10-10`도 그 글로 간다. `date_class`를 정했으면 드라이버가 `java.util.Date`를 쓰므로 03:30과 `10-20`이 된다.

다른 꼴로 담긴 열은 쿼리에서 바꿔 비교한다. `date_class`를 정하지 않은 연결에서 `:p`가 날짜일 때:

| 열에 든 것 | 하루 | 한 시각 |
|---|---|---|
| 글(빈칸) | `c >= :p AND c < date(:p, '+1 day')` | `c = :p` |
| 글(`T`) | `date(c) = :p` | `datetime(c) = :p` |
| 밀리초 | `c >= unixepoch(:p, 'utc') * 1000 AND c < unixepoch(:p, '+1 day', 'utc') * 1000` | `c = unixepoch(:p, 'utc') * 1000` |
| 초 | `c >= unixepoch(:p, 'utc') AND c < unixepoch(:p, '+1 day', 'utc')` | `c = unixepoch(:p, 'utc')` |
| 율리우스 날짜 | `c >= julianday(:p) AND c < julianday(:p, '+1 day')` | `datetime(c) = :p` |

`'utc'`는 컴퓨터의 시간대로 센다. 밀리초로 담긴 열이 많으면 연결에 `date_class=INTEGER`를 정해 전처럼 `=`와 `BETWEEN`으로 비교할 수 있다.

앱의 대화상자는 `24:00`을 다음 날 0시로 받고 Agent는 거절한다.

## 앱이 읽는 것

- 그리드, 필터, 정렬, 데이터 비교는 저장된 글을 그대로 쓴다. 시차가 다른 글은 글자 순서로 늘어선다. SQLite 자신도 그렇다.
- 이 글을 원본으로 PostgreSQL, SQL Server, MySQL의 날짜 열에 옮기면 시각과 시차가 그대로다. 다만 SQL Server와 MySQL에는 시각이 밀리초까지, `time` 열에는 초까지만 들어간다(글을 날짜로 읽는 공통 코드 때문이고 원본이
  다른 DB의 글자 열일 때도 같다). MySQL은 다른 프로그램이 쓴 `Z`가 붙은 글을 거절한다.
- PostgreSQL `timestamptz`와 MySQL `TIMESTAMP`는 드라이버가 시차 없이 주므로 앱의 시간대로 적힌다. 그리드가 보이는 시각이다.

## 확인

- PostgreSQL, SQL Server, MySQL, Oracle에서 새 테이블로, PostgreSQL에서 이미 있는 테이블로(빈 열, 글, 밀리초, 둘 다, 실수, NULL) 실제로 옮기고 `quote()`로 읽었다. 기원전, `infinity`, 다섯 자리 연도도 옮겼다.
- Agent 도구로 넣기, 고치기, 지우기, 가져오기, 복사. 열일곱 가지 글과 수를 `DATE`·`DATETIME`·`TIMESTAMP`·`TEXT`·형식 없는 키로 읽어 그대로 돌려주면 모두 그 행을 고친다.
- 매개변수: 글(빈칸, `T`), 날짜만, 밀리초, 초, 율리우스 날짜의 열을 `=`, `BETWEEN`, 하루의 범위, `date()`, `datetime()`, `strftime()`으로 비교. 앱과 Agent가 모두 같은 행을 찾았다.
  `date_class`의 세 값에서 묶은 값과 저장한 작업의 SQL 글자가 같은 값이고, `date_string_format`은 드라이버가 받는 모든 글자를 견주었다.
- 확인하지 못한 것: LibSQL과 Cloudflare D1(같은 코드를 쓴다).

## 변경 이력

- 2026-12-28 작업 969(`chromite/task-969-sqlite-date-text`): 처음 만듦. `ext.sqlite`·`model.ai.tools`. 회귀 테스트는 실행하지 않았다. 영향받을 수 있는 기능: SQLite·LibSQL·Cloudflare D1로 보내는
  데이터 전송과 테이블 복사, 이 DB들에 쓰는 Agent의 행 도구와 `profileColumns`
- 2026-12-28 작업 1017(`chromite/task-1017-sqlite-date-parameters`): 쿼리의 날짜 매개변수를 글로 보냄. `date_class`를 드라이버의 속성과 URL에서도 읽음. 회귀 테스트는 실행하지 않았다. 영향받을 수 있는 기능:
  SQLite·LibSQL·Cloudflare D1에서 날짜 매개변수를 쓰는 쿼리와 예약, 새로 저장하는 내보내기 작업. 밀리초로 담긴 열을 `:p`와 바로 비교하던 쿼리는 행을 찾지 못한다
