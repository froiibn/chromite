# Java에 없는 시각

## 목적

`java.sql.Timestamp`와 `java.sql.Date`는 JVM 시간대의 시각이라서, 서머타임이 시작할 때 건너뛴 한 시간과 1582년 10월 5일부터 14일까지를 담지 못한다. 서버의 시간대 없는 열(`timestamp`, `datetime`, `date`)에는
그런 시각이 있을 수 있다. 드라이버는 그것을 한 시간이나 열흘 뒤의 시각으로 주었고, 그 시각은 옆 행의 진짜 시각과 같았다.

| JVM 시간대 | 서버의 시각 | 드라이버가 준 시각 |
|---|---|---|
| America/New_York | `2026-03-08 02:30` | `2026-03-08 03:30` |
| Asia/Seoul(1948~1960년, 1987년, 1988년에 서머타임이 있었다) | `1987-05-10 02:30`, `1955-05-05 00:00` | `1987-05-10 03:30`, `1955-05-05 01:00` |
| 모든 시간대 | `1582-10-10` | `1582-10-20` |

그래서 시각이 키인 표에서 02:30 행을 고치거나 지우면 **03:30 행이 바뀌거나 지워졌다.** 이제 그런 시각은 옮기지 않고 그대로 보이고, 그 행을 찾고, 그대로 복사한다.

## 구조

- **값의 형식:** Java에 없는 시각만 `java.time.LocalDateTime`(날짜 열은 `LocalDate`)이고, 나머지는 전처럼 `Timestamp`와 `java.sql.Date`다. `DateTimeDataFormatter.isInJavaCalendar`가 둘을 가른다.
- **읽기:** `JDBCDateTimeValueHandler.readMovedTime`. 드라이버가 준 값이 건너뛴 시간의 바로 뒤이거나 1582년 10월 15~24일이면(`isMovedTime`) 같은 행, 같은 칸을 `getObject(열, LocalDateTime.class)`로 다시 읽는다. 질의를 다시 보내지 않는다.
- **드라이버가 `LocalDateTime`을 주지 못하면** 같은 칸의 글(`getString`)을 읽는다. 아래 "글이 증거가 되는 때"를 만족하지 않으면 값은 드라이버의 것 그대로이고, 모른다는 표시(`DBDUncertainTime`)가 붙는다.
- **행을 찾기:** `DBDUncertainTime.checkKeyValue`가 표시가 붙은 값을 키로 쓰는 문장을 이유와 함께 거절한다. 거치는 곳은 `StoredRowKey.find`(저장, 딸린 행까지 삭제, 저장한 행 다시 읽기),
  `ExecuteBatchImpl.checkWrittenValues`(실행하는 문장과 스크립트, 되돌리기 스크립트), `SQLGeneratorResultSet.appendKeyValue`(SQL 생성)다.
- **보내기:** `JDBCDateTimeValueHandler.bindMissingTime`. 기본은 `setObject(LocalDateTime)`이고, 다른 두 서버는 드라이버가 틀려서 따로 보낸다.
  - Oracle(`OracleTimestampValueHandler`): UTC 달력의 `setTimestamp`. 드라이버는 `LocalDateTime`을 0인 소수 초와 함께 보내고, 서버는 그것을 소수 초가 없는 같은 시각과 다르게 보아 키로 찾지 못한다.
  - SQL Server(`SQLServerDateTimeValueHandler`): 1582년 10월은 글로. 드라이버가 `LocalDateTime`에서도 옮긴다.
- **PostgreSQL**(`PostgreDateTimeValueHandler`): 배열과 복합 형식의 요소, bulk load의 글도 그대로 쓰고 읽는다.
- **보이는 글과 정렬:** 같은 형식의 글로 보이고, `DBUtils.compareDataValues`가 `Timestamp`와 시각으로 비교한다. 글 열에 복사하면 다른 행과 같은 모양이다(`DateTimeDataFormatter.toText`).

- **파일 읽기:** `StreamTransferResultSet`가 날짜 형식으로 읽은 CSV의 시각도 Java에 없으면 `LocalDateTime`으로 넘긴다. 그 뒤는 복사와 같다.
- **파일 쓰기:** 내보내기들은 날짜를 `instanceof Date`로 알아본다. 그 밖의 시각은 `StreamExporterAbstract.isMissingTime`이 알아본다.
  결과 표에 받아 둔 행으로 만드는 XLSX도 같다. 그 행에 이 시각을 남기는 곳은 `ResultSetGridReceiver.isKeptValue`다.
- **Agent 도구:** `AgentJson.readObject`가 칸을 그리드와 같은 `JDBCDateTimeValueHandler.readMovedTime`으로 읽고, 같은 열의 다른 시각과 같은 모양의 글로 준다. 조회, 내보내기, `copyTable`이 모두 이것을 거친다.
  SQL Server로 보낼 때도 그리드와 같은 `SQLServerDateTimeValueHandler.bindWallTime`을 쓴다. MySQL의 드라이버는 `date`가 이런 날이면 실패하므로 `LocalDate`로 읽는다.
- **Query Library의 날짜 매개변수:** 앱(`QueryLibraryParameter.toJdbcValue`)은 이런 날짜만 `LocalDateTime`과 `LocalDate`로 두고, 그리드와 같은 값 처리기로 보낸다(`QueryParameterBinder.bindMissingDate`).
  Agent의 `runLibraryQuery`는 `AgentValues.bindDate`로 보낸다. PostgreSQL에는 둘 다 다른 날짜처럼 형식 없는 글로 보낸다(`PostgreParameterTypes.bindDate`).

## 글이 증거가 되는 때

드라이버의 글은 두 가지다. 서버가 보낸 글을 그대로 주는 드라이버와, 스스로 `Timestamp`를 만든 뒤 그 글을 주는 드라이버다. 뒤의 것은 이미 옮긴 시각이다.

| 드라이버 | 02:30의 `getString` | `1582-10-10`의 `getString` |
|---|---|---|
| PostgreSQL, MySQL, Oracle `TIMESTAMP` | 02:30 | 10-10(Oracle은 서버가 10-15로 저장) |
| MariaDB | 03:30 | 10-10 |
| SQL Server, Oracle `DATE` | 03:30 | 10-20 |

글이 `Timestamp`와 **다르고** 그 차이가 건너뛴 시간이나 열흘로 설명될 때만 믿는다. 값을 옮긴 드라이버가 옮기지 않은 시각의 글을 지어낼 수는 없기 때문이다. 글이 `Timestamp`와 **같으면** 진짜 03:30인지 옮긴 글인지 가를 수
없으므로 모르는 것으로 본다.

연결 설정 "데이터베이스 고유 날짜 형식"을 켜면 칸의 값은 드라이버의 글이다. 그 글도 `LocalDateTime`과 비교해, 옮긴 글이면 고쳐서 보인다. 이 설정에서도 글이 그 자신의 증거가 되지는 않는다.

위 서버 다섯은 모두 `LocalDateTime`을 주므로 글을 증거로 쓸 일이 없다.

## 다른 서버로 복사

| 대상 열 | 02:30 | `1582-10-10` |
|---|---|---|
| 시간대 없는 열(PostgreSQL, MariaDB, MySQL, SQL Server) | 그대로 | 그대로 |
| Oracle `DATE`, `TIMESTAMP` | 그대로 | 거절([bc-dates.md](bc-dates.md) "다른 달력의 날짜") |
| MySQL, MariaDB `TIMESTAMP` | 그대로. 세션의 시간대에도 없는 시각이면 서버가 거절 | 서버가 거절(1970년 전) |
| 순간을 담는 열(PostgreSQL `timestamptz`, SQL Server `datetimeoffset`, Oracle 시간대가 있는 `TIMESTAMP`) | 거절 | 거절 |
| 글 열 | 그대로 | 그대로 |

거절한 행은 가져오기와 복사가 건너뛸지 묻는다. 순간을 담는 열은 앱의 시간대로 순간을 정하는데 그 시간대에 그런 시각이 없다. 사용자가 그런 열의 칸에 `02:30`을 입력해도 거절한다([date-input.md](date-input.md) "순간을 담는 열").

SQLite는 날짜를 글로 담으므로 모든 시각이 그대로 간다. CSV에서 가져올 때도 이 표와 같다.

## Agent 도구

모델은 값이 옮겨진 것을 볼 수 없으므로 옮기지 않고 거절한다.

| 하는 일 | 02:30 | `1582-10-10` |
|---|---|---|
| 조회와 `exportData` | 그대로 | 그대로 |
| 시간대 없는 열에 넣기와 고치기, 키(`insertRows`, `updateRows`, `deleteRows`, `importCsv`, `copyTable`) | 그대로 | 그대로, Oracle은 거절 |
| 오프셋 없는 글을 PostgreSQL `timestamptz`, Oracle 시간대가 있는 `TIMESTAMP`에 | 거절하고 오프셋을 달라고 함 | 거절 |
| 오프셋이 있는 글을 같은 열에 | 그 순간 | 그 순간, Oracle은 거절 |

- `copyTable`과 `importCsv`는 거절할 행이 하나라도 있으면 아무 행도 넣지 않는다.
- SQL Server `datetimeoffset`에 오프셋 없는 글을 주면 서버가 `+00:00`으로 읽는다. 앱의 시간대를 쓰지 않으므로 02:30이 옮겨지지 않고, 거절하지도 않는다.
- 드라이버가 모르는 시각(`DBDUncertainTime`)을 `updateRows`와 `deleteRows`의 키로 주면 거절한다(`DataTools.checkKeyTimes`). 모델은 글만 돌려주므로 그 행의 키 열을 다시 읽어야 알 수 있다.
  키가 건너뛴 시간의 바로 뒤이거나 1582년 10월 15~24일일 때만 읽는다.

## 차트

선 차트의 가로축은 시각을 epoch 밀리초로 놓는데, 02:30은 순간이 아니라서 자리가 없다. 가로축 열에 이런 시각이 하나라도 있으면 축 전체를 시계의 시각으로 놓고 눈금도 그렇게 쓴다(`ResultSetChartView.toWallTime`).
02:30은 02:00과 03:00의 한가운데, `1582-10-10`은 10-04와 10-15 사이다. 이런 시각이 없는 축은 전처럼 순간으로 놓으므로 01:30과 03:30의 간격은 한 시간이다.

## Query Library의 날짜 매개변수

쿼리 창의 대화상자, 예약 실행, 기록에서 다시 실행, `runLibraryQuery`, `runMonitoringChecks`가 같다. 저장한 내보내기 작업에는 같은 날짜가 SQL 리터럴로 들어간다.

| 비교하는 열 | 02:30 | `1582-10-10` |
|---|---|---|
| 시간대 없는 열 | 그대로 | 그대로, Oracle은 거절 |
| PostgreSQL `timestamptz` | 서버가 세션의 시간대로 읽음(03:30의 순간) | 서버가 읽음 |
| SQL Server `datetimeoffset` | 서버가 `+00:00`으로 읽음 | 서버가 읽음 |
| Oracle 시간대가 있는 `TIMESTAMP` | 서버가 거절(ORA-01878) | 거절 |

- SQL Server에는 1582년 10월을 글로 보내므로, 그 값을 `DATEADD`에 바로 넣거나 `datetime` 열과 비교하면 서버가 오류를 낸다. `CAST(:ts AS datetime2)`로 쓰면 된다.
- SQLite에는 글로 보내므로 그대로다. 드라이버 속성 `date_class`를 정한 연결에서는 03:30과 `10-20`이 된다([sqlite-date-text.md](sqlite-date-text.md)).
- Oracle 드라이버는 `LocalDate`를 그날 정오로 보내고, `LocalDateTime`은 소수 초가 없어도 같은 시각과 다르게 비교되는 값으로 보낸다. 그래서 Agent는 Oracle에 `setDate`와 UTC 달력의 `setTimestamp`를 쓴다.

## 파일로 내보내기

| 형식 | Java에 없는 시각 |
|---|---|
| CSV | 같은 열의 다른 시각처럼 따옴표 없이 |
| XLSX | 날짜와 시각 칸. 엑셀의 날짜에는 시간대가 없어 02:30을 담는다. 1582년은 다른 1900년 전 날짜처럼 글 |
| JSON, 소스 코드의 ISO 형식 | `2026-03-08T02:30:00.123`. 밀리초보다 작은 자리는 있을 때만 붙는다. 날짜가 있는 다른 시각은 UTC 순간이라 끝에 `Z`가 있지만, 이 시각은 순간이 아니라서 없다 |
| DbUnit | 다른 시각과 같은 글 |
| SQL, TXT, HTML, XML, Markdown | 화면의 글 |

## 결정

- **Java에 없는 시각만 다른 형식으로 읽는다.** 모든 값을 `LocalDateTime`으로 바꾸면 차트, 달력 단추, 내보내기, 정렬이 모두 바뀌고, 그런 시각은 한 해에 한 시간뿐이다.
- **다시 읽는 것은 건너뛴 시간의 바로 뒤 시각뿐이다.** 다른 행은 24시간 전의 오프셋을 비교하는 것만 더한다.
- **모르는 시각은 보이고 내보내지만 행을 찾지 않는다.** 대부분 진짜 03:30이라 예약한 내보내기가 멈추면 안 되고, 저장과 삭제는 다른 행을 바꾸느니 멈추는 것이 낫다. 값의 형식이 `Timestamp`를 상속해서 다른 코드는 이것을 몰라도 된다.
- **데이터 비교는 고칠 것이 없다.** 값을 서버의 글로 읽어 비교하고 스크립트에 쓴다([data-compare.md](data-compare.md)).

## 확인

키가 시각인 표에 02:30과 03:30, `1582-10-10`과 `10-20`의 행을 두고 America/New_York에서, 1987년과 1988년 5월, 1955년 5월 5일의 행을 두고 Asia/Seoul에서, 저장한 뒤 서버에서 두 행을 읽었다. 서버는
PostgreSQL, MariaDB, MySQL, SQL Server, Oracle이다(Oracle에는 `1582-10-10`이 없다).

| 하는 일 | 전 | 후 |
|---|---|---|
| 02:30 행의 칸을 고쳐 저장 | 03:30 행이 바뀜 | 02:30 행이 바뀜 |
| 02:30 행을 딸린 행과 함께 삭제 | 03:30 행과 그 딸린 행이 지워짐 | 02:30 행과 그 딸린 행이 지워짐 |
| 저장한 뒤 다시 읽은 행 | 03:30 행 | 02:30 행 |
| 저장 미리 보기, 되돌리기 스크립트 | `03:30` | `02:30` |
| SQL 생성(UPDATE, DELETE), IN 목록 | 두 행 모두 `03:30` | 행마다 자기 시각 |
| 칸의 값으로 필터 | 03:30 행 | 02:30 행 |
| `02:45`를 입력 | `03:45` 저장 | `02:45` 저장 |
| 데이터 비교와 그 스크립트 | 맞음 | 같음 |
| 서버 다섯 사이의 복사(기본, 한 행씩, 여러 행, 값 바인딩을 건너뛰는 넣기, bulk load) | `03:30`, `10-20` | 그대로 |
| 복사: 순간을 담는 열로 | `03:30`, `10-20` | 거절 |
| 데이터베이스 고유 날짜 형식을 켜고 MariaDB, SQL Server의 02:30 행을 저장 | 0행(`03:30`으로 보임) | 그 행 |
| Agent의 조회와 `exportData`(PostgreSQL, MariaDB, SQL Server) | 02:30 행도 `03:30` | `02:30` |
| Agent의 `updateRows`, `deleteRows`에 키 `1582-10-10`(SQL Server) | `10-20` 행이 바뀌고 지워짐 | 그 행 |
| 같은 키를 Oracle에 | `10-20` 행이 바뀌고 지워짐 | 거절 |
| Agent의 `copyTable`(서버 다섯과 SQLite) | `03:30`, `10-20` | 그대로 |
| Agent로 `02:30`을 `timestamptz`, Oracle 시간대가 있는 `TIMESTAMP`에 | `03:30`의 순간 | 거절 |
| 쿼리 창의 매개변수 02:30(서버 다섯), `1582-10-10`(Oracle 말고 넷) | `03:30`, `10-20`의 행 | 그 행 |
| `runLibraryQuery`의 매개변수: PostgreSQL 02:30과 `1582-10-10`, SQL Server `1582-10-10` | `03:30`, `10-20`의 행 | 그 행 |
| `runLibraryQuery`의 보통 날짜와 시각을 Oracle의 열과 `=`, `BETWEEN`으로 비교 | 0행 | 그 행 |

`LocalDateTime`을 주지 않고 글도 옮기는 드라이버는 PostgreSQL 드라이버의 두 메서드를 바꿔 끼워 확인했다: 저장, 삭제, SQL 생성이 거절되고 서버의 두 행은 그대로다.
Agent의 키 확인도 같은 방법으로 `checkKeyTimes`를 직접 불러 확인했다: `03:30`과 `10-20`은 거절, 다른 시각은 통과.

20만 행의 시각 열을 읽는 시간(밀리초, 되풀이해서 잰 값)은 PostgreSQL `timestamp` 80~91에서 70~92, `date` 53~70에서 65~78, SQL Server `datetime2` 86~98에서 96~119다.

## 한계

- 가을에 두 번 오는 시각(`2026-11-01 01:30`)과 순간을 담는 열(`timestamptz`, `datetimeoffset`)은 바뀌지 않았다. 시간대 없는 열의 01:30은 그 시각 그대로 보이고 저장되고, `timestamptz`는 순간이라 두 01:30이 같은 글로 보이지만
  다른 값이다. `timestamptz` 열에 `01:30`을 입력하면 앞의 것(서머타임)이 된다([date-input.md](date-input.md) "순간을 담는 열").
- 위 서버 다섯이 아닌 DB의 드라이버가 `LocalDateTime`도 서버의 글도 주지 않으면 건너뛴 시간의 바로 뒤 한 시간(03:00~03:59)과 1582년 10월 15~24일의 시각이 키인 행은 저장하고 지울 수 없고, 02:30은 03:30으로 보이고 내보내진다. 실제로 그런 드라이버는
  아직 확인하지 못했다.
- 그런 드라이버에서 "데이터베이스 고유 날짜 형식"을 켜면 이 시각들은 드라이버의 글이 아니라 앱의 형식으로 보인다.
- 이 시각의 칸에는 달력 단추가 없다.
- CSV를 가져올 때 파일의 시간대를 고르면 글을 먼저 앱의 시간대의 시각으로 읽으므로, 앱의 시간대에 없는 02:30은 03:30에서 바뀐다.
- Agent 도구가 읽는 PostgreSQL 배열의 요소는 드라이버의 `Timestamp`라서 02:30이 03:30으로 보인다.
- 매개변수 대화상자의 달력은 02:30을 고를 수 없어 03:30을 칸에 쓴다. 칸에는 02:30을 입력할 수 있다.
- 드라이버가 모르는 시각을 Agent 도구는 표시 없이 드라이버의 글로 보인다. 키로 줄 때만 거절한다.

## 변경 이력

- 2026-12-28: 순간을 담는 열의 칸, 값 편집기, 필터에 입력한 없는 시각을 거절하고 두 번 있는 시각은 앞의 순간으로 읽음(작업 977, [date-input.md](date-input.md) "순간을 담는 열"). 회귀 테스트는 실행하지 않았다. 영향받을 수 있는 기능: 시간대가 있는 열의 칸 편집, 값 편집기, 필터.
- 2026-12-28: 결과 표의 선 차트가 이 시각을 시계의 자리에 놓음(작업 1015). 전에는 이런 시각 하나가 있으면 점을 행 순서로 같은 간격에 놓았다. 회귀 테스트는 실행하지 않았다. 영향받을 수 있는 기능: 가로축이 날짜와 시각인 결과 표의 선 차트.
- 2026-12-28: Query Library의 날짜 매개변수가 이 시각을 옮기지 않고, `runLibraryQuery`의 날짜 매개변수가 Oracle에서 행을 찾음(작업 1008). 회귀 테스트는 실행하지 않았다. 영향받을 수 있는 기능: 날짜 매개변수가 있는 Query Library 쿼리의 실행, 예약, 기록에서 다시 실행, 저장한 내보내기 작업, `runLibraryQuery`, `runMonitoringChecks`.
- 2026-12-28: 결과 표에 받아 둔 행으로 만드는 XLSX에서도 이 시각이 날짜 칸이 됨(작업 983). 회귀 테스트는 실행하지 않았다. 영향받을 수 있는 기능: 결과 표의 "Excel(XLSX)로 내보내기"와 "Excel에서 열기", 읽기 전용 결과의 열 정렬.
- 2026-12-28: Agent 도구가 이 시각을 옮기지 않고 읽고 넣고, 모르는 키와 오프셋 없는 순간을 거절함(작업 983). 회귀 테스트는 실행하지 않았다. 영향받을 수 있는 기능: 날짜와 시각 열을 읽고 쓰는 Agent 도구(`runSql`, `sampleRows`, `insertRows`, `updateRows`, `deleteRows`, `importCsv`, `exportData`, `copyTable`, `runLibraryQuery`의 결과).
- 2026-12-28: CSV에서 읽은 시각도 그대로 두고, 내보내기가 이 시각을 날짜로 다룸(작업 983). 회귀 테스트는 실행하지 않았다. 영향받을 수 있는 기능: 날짜 형식을 정한 CSV 가져오기, CSV·XLSX·JSON·소스 코드·DbUnit 내보내기의 날짜 열.
- 2026-12-28: 처음 작성(작업 983). 회귀 테스트는 실행하지 않았다. 영향받을 수 있는 기능: 시각 열이 있는 결과의 표, 편집과 저장, 필터, 정렬, SQL 생성, 내보내기, 데이터베이스 사이의 복사, 실행 기록에 적히는 값.
