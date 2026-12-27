# 소수 초를 지키는 시각

## 목적

`java.sql.Time`은 밀리초까지만 담고, SQL Server 드라이버는 시각을 `datetime`(1/300초)으로 보낸다. 그래서 `time(7)` 열의 값이 말없이 바뀌었다.

| 하던 일 | 전 | 지금 |
|---|---|---|
| `23:59:58.1234568`을 다른 표로 복사 | `23:59:58.1233333` | 그대로 |
| 값을 글자로 쓰는 전송, SQL 생성, Copy As SQL, 저장 미리보기 | `'23:59:58'` | `'23:59:58.1234568'` |
| `23:59:59.9999999`를 읽기 | `00:00:00` | `23:59:59`로 보이고 값은 그대로 |
| 그 행의 SQL 생성 | `DELETE … WHERE k='00:00:00'`(자정인 행을 지움) | `WHERE k='23:59:59.9999999'` |
| `time` 열이 키인 표에서 저장과 삭제 | 오류 402, 저장되지 않음 | 저장됨 |
| `datetime2(7)`의 SQL 글자 | 밀리초까지 | 모든 자리 |

## 구조

- **값의 형식:** `DBDExactTime`(model). `java.sql.Time`이면서 `LocalTime`을 함께 갖는다. SQL Server의 `time` 열은 모든 값이 이 형식이다.
- **읽기와 보내기:** `SQLServerTimeValueHandler`. `getObject(열, LocalTime.class)`로 읽고 7자리 글로 묶는다.
- **다른 데이터베이스로 복사:** `JDBCDateTimeValueHandler.getTimeValue`가 `LocalTime`(PostgreSQL의 값), `Timestamp`에서도 `DBDExactTime`을 만든다. 데이터베이스마다 `bindTime`이 보내는 방법을 정하고, 기본은 전처럼 `setTime`이다.
- **MySQL, MariaDB, PostgreSQL:** 6자리 글로 묶는다(`MySQLDateTimeValueHandler`, `PostgreDateTimeValueHandler`). 두 서버의 `datetime(6)`도 SQL 글자에 모든 자리를 쓴다.
- **SQL 글자:** `JDBCDateTimeValueHandler.getExactLiteral`. 기본 형식이 값을 다 쓰지 못할 때만 쓴다. 저장 미리보기, SQL 생성, Copy As SQL, 값으로 거는 필터, 글자로 넣는 전송이 모두 이 길이다.
- **비교:** `DBUtils.compareDataValues`.

## 설계 결정

- **`LocalTime`으로 바꾸지 않은 까닭:** 시각 고르기, CSV의 따옴표, XLSX의 시각 칸, DbUnit, JSON이 값을 `Date`나 `Time`으로 알아본다.
- **연결 속성 `sendTimeAsDatetime`을 끄지 않은 까닭:** 연결의 모든 문장이 달라지고 `datetime` 열과의 비교가 오류가 된다. 사용자가 끈 연결에서는 `LocalTime`으로 묶는다.
- **자리는 자르고 반올림하지 않는다.** 대상이 6자리까지일 때 `23:59:59.9999999`를 반올림하면 `24:00:00`이나 `00:00:00`이 된다.
  SQL Server 안에서 짧은 열(`time(0)`~`time(5)`)에 넣을 때는 서버가 반올림하고, 결과는 `CAST(값 AS time(n))`과 같다.
- **같음:** 100나노초만 다른 두 시각은 다르다. `DBDExactTime`끼리는 `equals`, `compareTo`, `hashCode`가 그렇게 답한다.
  보통의 `java.sql.Time`이 왼쪽에 오는 `equals`는 밀리초만 보며 바꿀 수 없다. 그래서 한 열의 값은 모두 같은 형식이고, 형식이 섞이는 비교는 `compareDataValues`를 거친다.
- **보이는 글은 그대로다.** 형식에 소수 초가 없으면 표, CSV, XML, Markdown, DbUnit에 전처럼 나오지 않는다. 형식에 소수 초를 넣으면 모든 자리가 나온다.
- 소수 초를 보이지 않는 칸에 보이는 글을 그대로 다시 넣으면 바뀐 것이 없는 것으로 본다.
- `datetime`과 `smalldatetime`의 반올림은 서버의 것이라 그대로다. `datetimeoffset`은 전에도 정확했다.

## 값의 길마다 하는 일

| 길 | 하는 일 |
|---|---|
| 행 복제, 위 칸에서 복사 | 같은 값 객체라 그대로 |
| 되돌리기 스크립트, 데이터 비교 스크립트, 기본 설정의 SQL 내보내기, Agent 도구 | 서버의 글을 쓴다. 전에도 정확했다 |
| 데이터 비교의 키 | `time` 키는 순서를 정할 수 없다고 거절한다. 전과 같다 |
| XLSX | 하루의 비율인 수. 밀리초까지 |
| JSON, 소스 코드 | 아래 "JSON과 소스 코드" |

## JSON과 소스 코드 (작업 1009)

ISO 형식 옵션(기본으로 켜짐)이 하루 중 시각을 UTC의 순간으로 바꿔 썼다. 서울에서 `23:59:58`이 `14:59:58.123Z`가 되었다. 하루 중 시각에는 바꿀 시간대가 없으므로 그 시각을 모든 자리로, `Z` 없이 쓴다.
`JSONUtils.formatDate`를 쓰는 곳은 이 두 내보내기뿐이고, 앱은 이 글을 다시 읽지 않는다.

| 값 | 전 | 지금 |
|---|---|---|
| SQL Server `time(7)` | `14:59:58.123Z` | `23:59:58.1234567` |
| PostgreSQL `time(6)` | `23:59:58` | `23:59:58.123456` |
| PostgreSQL `timetz(6)` | `23:59:58 +0900` | 같음. 소수 초는 없다 |
| PostgreSQL `24:00:00`, MySQL·MariaDB의 모든 시각(`100:20:30.250000`, `-01:02:03.500000`) | 그대로의 글 | 같음 |
| 옵션을 끔 | 화면의 글 | 같음 |

## PostgreSQL의 24:00:00 (작업 1018)

PostgreSQL의 `time`과 `timetz`에는 하루의 끝 `24:00:00`이 있고 `23:59:59`와 다른 값이다. Java의 시각 형식에는 없어서 `DBDEndOfDayValue`로 읽는다.
매개 변수로 보낼 때 이 값이 `java.sql.Time`의 `23:59:59`가 되었다. 키이면 `23:59:59`인 **다른 행**을 고쳤고, 저장 미리보기는 `WHERE k='24:00:00'`으로 바르게 보였다.
지금은 `PostgreDateTimeValueHandler`가 서버의 글(`24:00:00`, `24:00:00+09:00`)로 묶는다.

| 하던 일 | 전 | 지금 |
|---|---|---|
| 키가 `24:00:00`인 행 고치기, 지우기 | `23:59:59`인 행을 고침. 그런 행이 없으면 저장되지 않음 | 그 행만 |
| PostgreSQL끼리 복사(일괄, 한 행씩, 여러 행), MySQL의 `24:00:00`을 PostgreSQL로 복사 | `23:59:59` | `24:00:00` |
| CSV 가져오기, 칸에 침 | `23:59:59` | `24:00:00` |
| SQL 글자, 배열, 데이터 비교 스크립트 | `24:00:00` | 같음 |

PostgreSQL에서 다른 데이터베이스로 복사할 때도 `23:59:59`가 되었다. 하루의 끝을 담지 못하는 열에 다른 시각을 말없이 넣지 않는다.

| 대상 열 | 전 | 지금 |
|---|---|---|
| MySQL·MariaDB `time` | `23:59:59` | `24:00:00`(`MySQLDateTimeValueHandler`). `timetz`의 오프셋은 다른 시각처럼 빠진다 |
| SQL Server `time`, 공통 처리기를 쓰는 다른 데이터베이스의 `time` | `23:59:59` | 오류: `Value [24:00:00] can't be read as a value of column 't' (time)`. 건너뛰면 그 행이, 여러 행 INSERT에서는 그 문장의 행이 빠진다 |
| 날짜와 시각이 함께 있는 열(Oracle의 `DATE`와 `TIMESTAMP` 포함) | `1970-01-02 00:00:00` | 같음. 하루 중 시각은 1970-01-01에 놓이고, 그날의 끝은 다음 날 0시다 |
| SQLite, 글 열 | `24:00:00` | 같음 |

값을 글자로 넣는 전송은 전부터 `'24:00:00'`을 보낸다. MySQL과 MariaDB의 `time`은 받고, SQL Server는 오류를 낸다.

## 한계

- JSON과 소스 코드의 날짜와 시각(`datetime2(7)`, `timestamp(6)`, `datetime(6)`)은 밀리초까지다. 시간대 없는 열도 UTC의 순간으로 쓴다. 바꾸면 지금까지 내보낸 모든 파일의 모양이 달라져 그대로 두었다.
- Always Encrypted 열에서는 확인하지 못했다.
- 다른 데이터베이스(H2, DB2 등)의 `time`은 전처럼 밀리초까지다.
- 하루를 벗어난 MySQL의 시각(`100:20:30`, `-01:02:03`)은 전과 같다.
- `datetime2(7)`을 PostgreSQL에 넣으면 서버가 6자리로 반올림한다. `23:59:59.9999999`는 다음 날 0시가 된다.
- 시각 고르기 창은 시각의 소수 초를 버린다.
- DB2의 `time`은 `24:00:00`을 담을 수 있지만 매개 변수로는 거절한다. DB2에서 확인하지 못했다.
- 드라이버가 `LocalTime`을 주지 못하면 전처럼 `java.sql.Time`으로 읽는다. jTDS에서는 확인하지 못했다.

## 확인 (2026-12-28, `chromite/task-1001-exact-times`)

저장된 값은 두 번째 연결로 읽었다.

- SQL Server 안에서 7행(열은 `time(0)`, `time(3)`, `time(6)`, `time(7)`, `datetime2(7)`, `datetimeoffset(7)`, `datetime`)을 다섯 방법(일괄, 여러 행, 한 행씩, 글자, 여러 행의 글자)으로 복사: 다른 값 0개. 전에는 6행 가운데 매개 변수로 `time(7)` 5개, `time(6)` 3개, 글자로 `time(3)` 3개, `time(6)` 3개, `time(7)` 5개, `datetime2(7)` 4개가 달랐다.
- `time(0)`~`time(7)` 여덟 열에 7자리 값 9개를 매개 변수와 글자로 넣고 `CAST`와 비교: 다른 값 0개.
- SQL Server, PostgreSQL, MySQL, MariaDB 사이의 열두 방향, 매개 변수와 글자로 6자리 값 5개씩: 모두 그대로다. 전에는 SQL Server에서 밀리초만, PostgreSQL에서 초만 남았다.
- 키가 `time(3)`, `time(7)`, 가상 키인 표에서 고치기와 지우기, 키를 100나노초 바꾸기: 그 행만 바뀐다. SQL 생성의 `WHERE`가 찾는 행: 0개 → 1개.
- 100,000행 읽기: 28~81ms → 61~115ms(7번씩). 처음 한 번을 빼면 61~80ms다.

## 변경 이력

- 2026-12-28: PostgreSQL의 `24:00:00`을 MySQL·MariaDB에는 그대로 넣고, 담지 못하는 `time` 열에는 거절함(작업 1018). 회귀 테스트는 실행하지 않았다. 영향받을 수 있는 기능: PostgreSQL의 `time`·`timetz` 열을 다른 데이터베이스로 복사.
- 2026-12-28: PostgreSQL의 `24:00:00`을 그대로 묶음(작업 1018). 회귀 테스트는 실행하지 않았다. 영향받을 수 있는 기능: PostgreSQL 계열의 `time`·`timetz` 열을 고치기, 지우기, 가져오기, 복사.
- 2026-12-28: JSON과 소스 코드 내보내기가 하루 중 시각을 그대로 씀(작업 1009). 회귀 테스트는 실행하지 않았다. 영향받을 수 있는 기능: SQL Server·PostgreSQL `time` 열의 JSON·소스 코드 내보내기, 같은 형식을 쓰는 Agent의 `exportData`.
- 2026-12-28: 처음 작성(작업 1001). 회귀 테스트는 실행하지 않았다. 영향받을 수 있는 기능: SQL Server `time`·`datetime2` 열의 표, 편집과 저장, 정렬, 필터, SQL 생성, Copy As SQL, 내보내기, 데이터 전송. 다른 데이터베이스에서 `time` 열로 가는 데이터 전송. MySQL·MariaDB·PostgreSQL의 `time` 열로 가는 전송, MySQL·MariaDB `datetime(6)`의 SQL 글자.
