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
- **보이는 글은 그대로다.** 형식에 소수 초가 없으면 표, Markdown, TXT, HTML, DbUnit에 전처럼 나오지 않는다. 형식에 소수 초를 넣으면 모든 자리가 나온다. CSV와 XML은 모든 자리를 쓴다(아래 "CSV와 XML").
- 소수 초를 보이지 않는 칸에 보이는 글을 그대로 다시 넣으면 바뀐 것이 없는 것으로 본다.
- `datetime`과 `smalldatetime`의 반올림은 서버의 것이라 그대로다. `datetimeoffset`은 전에도 정확했다.

## 값의 길마다 하는 일

| 길 | 하는 일 |
|---|---|
| 행 복제, 위 칸에서 복사 | 같은 값 객체라 그대로 |
| 되돌리기 스크립트, 데이터 비교 스크립트, 기본 설정의 SQL 내보내기, Agent 도구 | 서버의 글을 쓴다. 전에도 정확했다 |
| 시각 고르기 창 | 시·분·초를 바꾸지 않고 확인하면 바뀐 것이 없다. 바꾸면 소수 초는 0이다(날짜와 시각 열과 같음) |
| 데이터 비교의 키 | `time` 키는 순서를 정할 수 없다고 거절한다. 전과 같다 |
| XLSX | 하루의 비율인 수. 밀리초까지 |
| CSV, XML | 아래 "CSV와 XML" |
| JSON, 소스 코드 | 아래 "JSON과 소스 코드" |
| DbUnit | 날짜가 있는 시각은 모든 자리([swing-data-transfer.md](swing-data-transfer.md) "DbUnit 내보내기의 오프셋이 있는 날짜와 시각"). `time`은 시·분·초까지. DbUnit은 `TIME`을 `Time.valueOf`로 읽고, 이 함수는 소수 초가 있는 글을 거절한다. 소수 초를 쓰면 DbUnit이 그 값에서 오류를 낸다 |

## JSON과 소스 코드 (작업 1009)

ISO 형식 옵션(기본으로 켜짐)이 하루 중 시각을 UTC의 순간으로 바꿔 썼다. 서울에서 `23:59:58`이 `14:59:58.123Z`가 되었다. 하루 중 시각에는 바꿀 시간대가 없으므로 그 시각을 모든 자리로, `Z` 없이 쓴다.
`JSONUtils.formatDate`를 쓰는 곳은 이 두 내보내기뿐이고, 앱은 이 글을 다시 읽지 않는다.

| 값 | 전 | 지금 |
|---|---|---|
| SQL Server `time(7)` | `14:59:58.123Z` | `23:59:58.1234567` |
| PostgreSQL `time(6)` | `23:59:58` | `23:59:58.123456` |
| PostgreSQL `timetz(6)` | `23:59:58 +0900` | `23:59:58.123456 +0900`(작업 1025) |
| PostgreSQL `24:00:00`, MySQL·MariaDB의 모든 시각(`100:20:30.250000`, `-01:02:03.500000`) | 그대로의 글 | 같음 |
| 옵션을 끔 | 화면의 글 | 같음 |

날짜가 있는 시각도 밀리초까지만 나왔다(작업 1025). 값에 더 작은 자리가 있을 때만 그 자리를 붙인다. 밀리초까지인 값의 글은 한 글자도 다르지 않다.

| 값 | 전 | 지금 |
|---|---|---|
| `datetime2(7)`, `timestamp(6)`, `timestamptz`, `datetime(6)`, Oracle `TIMESTAMP(9)` | `2026-03-04T01:20:30.123Z` | `2026-03-04T01:20:30.1234567Z` |
| 밀리초까지인 값 | `2026-03-04T01:20:30.120Z` | 같음 |
| Java의 달력에 없는 시각([missing-times.md](missing-times.md)) | `1987-05-10T02:30:00.123` | `1987-05-10T02:30:00.123456` |
| SQL Server `datetimeoffset(7)`, Oracle `TIMESTAMP WITH TIME ZONE` | `2026-03-04 10:20:30.123 +0530` | `2026-03-04 10:20:30.1234567 +0530` |

오프셋이 있는 값은 ISO 형식이 아니라 화면 형식으로 쓰고 있었고, 그대로 둔다. 화면 형식이 줄인 자리만 초 뒤에 채운다(`StreamExporterAbstract.getExactDisplayString`). 형식에 초가 없으면 채우지 않는다.

## CSV와 XML (작업 1184)

26.5.1까지 두 파일에는 화면의 글이 쓰였다. 기본 형식은 `time`에 소수 초를, 날짜가 있는 시각에 밀리초보다 작은 자리를 보이지 않는다. 파일을 받은 사람은 자리가 빠진 것을 알 수 없고, 다시 가져오면 다른 값이 된다.
Markdown, TXT, HTML은 사람이 읽는 글이라 표에 보이는 대로 둔다(2026-12-29 사용자 결정).

| 값(기본 형식) | 전 | 지금 |
|---|---|---|
| `time` 01:02:03.45 | `01:02:03` | `01:02:03.45` |
| `timestamp(6)`, `datetime2(7)`, Oracle `TIMESTAMP(9)` | `2026-03-04 01:02:03.123` | `2026-03-04 01:02:03.123456`, `….1234567`, `….123456789` |
| `timetz`, `timestamptz`, `datetimeoffset` | `2026-03-04 04:32:03.123 +0900` | `2026-03-04 04:32:03.123456 +0900` |
| 화면이 모든 자리를 보이는 값 | `2026-03-04 01:02:03.450` | 같음 |

- 마법사의 CSV와 XML, 표 메뉴의 CSV가 그렇다. Agent의 `exportData`는 자기 코드로 쓰고, 전부터 모든 자리를 썼다. 시각이 든 배열과 구조체도 요소마다 같다.
- **사용자가 정한 형식은 그대로 쓴다.** 옵션이나 연결의 설정, 내보내기에서 고른 형식 프로필의 패턴이 기본값과 다르면 그 형식이 보이는 자리만 쓴다(`DBDInstantValueHandler.isDefaultFormat`). 다만 마법사의 CSV는 PostgreSQL과 H2의 배열을 전부터 SQL 형식으로 써서 형식과 관계없이 모든 자리를 쓴다. 시간대만 바꾼 형식은 패턴이 기본이라 자리를 채운다.
- 글에 있는 자리가 값의 자리보다 적을 때만 초 뒤를 채운다(`DBValueFormatting.getExactDisplayString`). 그 밖의 글은 한 글자도 다르지 않다.
- 표 메뉴의 CSV는 시작할 때의 값을 넘겨받아 파일을 쓰는 스레드에서 자리를 채운다(`ResultSetGrid.Host.getCellValues`). 칸이 많아도 창이 멈추지 않고, 글을 미리 만들어 두지 않는다.

## 파일에 쓰는 시간대 없는 시각 (작업 1373, 2027-01-02)

옵션 "데이터 형식 > 타임스탬프 > 표준 시간대"는 시간대 없는 시각을 앱의 시간대의 순간으로 보고 정한 시간대로 옮겨 보인다. 26.6.0까지는 파일에도 옮긴 시각이 쓰였다.
파일에는 어느 시간대로 옮겼는지가 적히지 않으므로, 이제 **시간대 없는 열은 열에 있는 시각 그대로 쓴다**(2027-01-02 사용자 결정).

아래는 앱이 `Asia/Seoul`, 옵션이 `America/New_York`일 때 `2026-07-01 10:20:30`이다.

| 내보내기 | 열 | 26.6.0까지 | 지금 |
|---|---|---|---|
| CSV, XML, HTML, Markdown, TXT | `timestamp`, `datetime`, `datetime2`, `smalldatetime`, MySQL·MariaDB `TIMESTAMP`, Oracle `TIMESTAMP`와 `DATE` | `2026-06-30 21:20:30` | `2026-07-01 10:20:30` |
| JSON, 소스 코드, DbUnit, Excel | PostgreSQL `timestamp[]`의 요소 | `2026-06-30 21:20:30` | `2026-07-01 10:20:30` |
| 모두 | `timestamptz`, `datetimeoffset`, `WITH TIME ZONE`, `WITH LOCAL TIME ZONE` | 아래 "파일로 내보내는 순간" | 같음 |

- **MySQL과 MariaDB의 `TIMESTAMP`** 는 순간을 담지만 서버가 세션 시간대의 시각으로 준다. 그 시각을 쓴다.
- **사용자가 정한 형식은 그대로다.** 옵션과 연결의 패턴, 내보내기에서 고른 형식 프로필의 패턴과 언어를 쓰고, 그 프로필의 시간대만 시간대 없는 열에 쓰지 않는다.
- **같은 길을 쓰는 곳:** 내보내기 마법사(클립보드로 내보낸 것도), 저장한 내보내기 작업, 스크립트의 내보내기 명령(`@export`). Agent의 `exportData`는 형식 옵션을 쓰지 않아 전부터 그랬다.
- **그대로인 것:** 표와 표에서 복사한 글은 보이는 대로다. 표 메뉴로 쓰는 파일은 아래 "표 메뉴의 파일"에 있다.
- **구조:** 내보내기의 세션에 형식 프로필을 `WallTimeFormatterProfile`로 싸서 준다(`StreamTransferConsumer.initExporter`). 열의 형식을 아는 곳은 형식을 만드는 `createFormatter`뿐이고, 배열과 구조체의 요소도 이곳을 지난다.
  내보내기 형식마다 고치면 요소가 빠지고, 값을 거꾸로 옮기면 서머타임으로 없는 시각이 달라진다.
- **가져오기:** 읽는 규칙과 26.6.0까지 쓴 파일은 [date-input.md](date-input.md) "파일과 글 열의 글"에 있다.

### 표 메뉴의 파일

표 메뉴의 "CSV로 내보내기", "Excel로 내보내기", "Excel에서 열기"도 시간대 없는 시각을 열에 있는 그대로 쓴다. 그 밖의 글은 표에 보이는 대로다. Excel의 날짜 칸은 전부터 그랬고, 글로 쓰는 칸(1900년 전의 시각, 배열)이 달라진다.

- 이 파일들은 표가 이미 만든 글로 쓴다. 그래서 형식 프로필을 바꿔 줄 세션이 없고, 소수 초를 채우는 곳(`DBValueFormatting.getExactDisplayString`)이 값의 처리기에 시간대를 뺀 글을 묻는다(`DBDInstantValueHandler.getWallTimeText`). 배열과 구조체의 요소도 이곳을 지난다.
- 클립보드로 복사한 글은 보이는 대로다.
- 한계: 초가 없는 형식을 정했으면 배열과 구조체의 요소는 보이는 대로 쓴다. 글에서 요소의 자리를 찾지 않는다.

## 파일로 내보내는 순간 (작업 1362)

Oracle `TIMESTAMP WITH LOCAL TIME ZONE`과 PostgreSQL `timestamptz`는 순간이다. 앱은 앱의 시간대 시각으로 읽고, 화면의 기본 형식은 Oracle 열에 오프셋을 보이지 않는다.
26.6.0까지 그 글이 CSV와 XML에 그대로 쓰였고, DbUnit에는 두 열 모두 오프셋이 없었다. 다른 시간대의 컴퓨터에서 읽으면 다른 순간이 된다.

아래는 아홉 내보내기를 잰 결과다(앱은 `Asia/Seoul`).

| 내보내기 | `timestamptz` | Oracle `WITH LOCAL TIME ZONE` | Oracle `WITH TIME ZONE`, `datetimeoffset`, H2 `WITH TIME ZONE` |
|---|---|---|---|
| CSV, XML | `+0900` | 없음 → `+0900` | 값의 오프셋 |
| DbUnit | 없음 → `+0900` | 없음 → `+0900` | 값의 오프셋 |
| JSON, 소스 코드 | UTC(`Z`) | UTC(`Z`). 1908년 전의 서울 시각이 32분 8초 달랐던 것을 고침 | 값의 오프셋 |
| SQL | `+09` | 지역 이름(`Asia/Seoul`) | 값의 오프셋 |
| HTML, Markdown, TXT | `+0900` | 없음(표에 보이는 대로, 2026-12-29 사용자 결정) | 값의 오프셋 |

- 순간인지는 열의 처리기가 답한다(`DBDInstantValueHandler.getInstant`). MySQL과 MariaDB의 `TIMESTAMP`는 답이 없어 전과 같은 글이다.
- CSV와 XML의 글은 `DBValueFormatting.getExactDisplayString`이 만든다. 표 메뉴의 CSV, Excel에 글로 쓰는 1900년 전의 시각도 같다. Excel의 날짜 칸에는 오프셋을 담을 수 없다.
- **사용자가 정한 형식은 그대로 쓴다.** 시간대만 바꾼 형식은 순간에 그 시간대의 시각과 오프셋을 쓴다(`2026-12-29 14:32:03.123456 -0500`).
- DbUnit의 오프셋은 화면의 시간대와 관계없이 이 컴퓨터의 것이다. 읽는 규칙은 [swing-data-transfer.md](swing-data-transfer.md) "DbUnit 내보내기의 오프셋이 있는 날짜와 시각"에 있다.
- **가져오기:** Oracle 서버는 `WITH LOCAL TIME ZONE` 열에서 오프셋이 있는 글을 거절한다(`ORA-01830`). 그래서 앱이 `+0900`, `+09:00`, `+08:27:52`를 읽어 순간으로 묶는다(`OracleTimestampValueHandler.readInstantText`).
- **시간대가 없는 열로 가져올 때:** 이제 `WITH LOCAL TIME ZONE`에서 나온 CSV도 `timestamptz`의 CSV와 같다. PostgreSQL `timestamp`와 MySQL `DATETIME`은 받고, Oracle `TIMESTAMP`, SQL Server `datetime2`, H2 `TIMESTAMP`는
  거절한다. 순간을 말없이 다른 시각으로 넣지 않는다.

확인(2026-12-30): 1890년, 7월, 12월의 값을 앱의 CSV로 내보내 두 번째 표로 가져온 뒤 서버에서 비교했다. Oracle(두 형식), PostgreSQL, SQL Server, H2에서 모두 같은 순간이다. DbUnit은 실행하지 않고 소스를 읽었다.

## Excel (작업 1285)

Excel에 날짜로 넣을 수 없는 시각은 글로 쓴다. 26.5.1까지 그 글은 CSV와 달리 화면의 글이었다. 이제 위의 CSV와 같은 규칙으로 자리를 채운다. 마법사와 표 메뉴, Excel에서 열기가 같다.
쿼리 기록의 Excel은 시각을 자기 형식으로 써서 잘리지 않았다.

| 칸 | 전 | 지금 |
|---|---|---|
| 글: `time`, `timetz`, `datetimeoffset`, Oracle `TIMESTAMP WITH TIME ZONE`, 1900년 전의 시각, 기원전, 배열 안의 시각 | `12:30:01`, `2020-01-02 03:04:05.123 +0900` | `12:30:01.5`, `2020-01-02 03:04:05.1234567 +0900` |
| Excel 날짜와 시각: `timestamp`, `datetime2`, `date`, 마법사의 SQL Server와 H2 `time` | 초까지 보임 | 같음 |

- **날짜 칸의 값에는 밀리초까지 있다.** 칸의 형식(`yyyy-mm-dd hh:mm:ss`)이 초까지만 보인다. Excel에서 형식을 `yyyy-mm-dd hh:mm:ss.000`으로 바꾸면 보인다. 밀리초보다 작은 자리는 Excel의 날짜에 없다. 모든 자리가 필요하면 CSV로 내보낸다.
- 26.5.1까지는 CSV도 같은 자리를 줄였다. 그 버전에서는 SQL에서 글로 바꿔(`CAST(t AS varchar(40))`) 내보내면 모든 자리가 남는다.
- 이미 있는 시트에 덧붙일 때도 칸의 글만 다르다. 칸의 서식은 전과 같다.

## 글자 열로 복사 (작업 1326)

26.5.1까지 테이블 복사가 SQL Server와 H2의 `time`을 글자 열(`VARCHAR`, `CLOB`, PostgreSQL `text` 등)에 넣으면 소수 초가 없었다. 알리지 않았다. `java.sql.Time`의 글에는 소수 초가 없고, 두 데이터베이스의 값이 그 형식이다.

| 원본 | 전 | 지금 |
|---|---|---|
| H2 `TIME(9)`, SQL Server `time(7)`, `sql_variant` 안의 `time` | `01:02:03` | `01:02:03.123456789`, `….1234567` |
| 소수 초가 없는 값 | `01:02:00` | 같음 |
| 이진 열로 갈 때 | `01:02:03`의 바이트 | 모든 자리의 바이트 |
| PostgreSQL, MySQL, MariaDB의 시각, 모든 데이터베이스의 날짜와 시각, `timetz`, 배열 | 모든 자리 | 같음. `timestamptz`와 `WITH LOCAL TIME ZONE`에는 오프셋이 붙는다(아래 작업 1327) |

- 짧은 글자 열(`VARCHAR(8)`)은 소수 초가 있는 시각을 너무 길다고 거절한다. 전에는 잘린 글이 들어갔다.
- 고친 곳은 글자 열에 넣을 값의 글을 만드는 함수 하나다(`DateTimeDataFormatter.toText`). `java.sql.Time`을 주는 다른 드라이버의 값도 밀리초까지 남는다.
- 글의 모양은 원본마다 다르다. PostgreSQL의 `time`은 `01:02:00`이 `01:02`, 0.5초가 `.500`이고, MySQL과 MariaDB는 `01:02:00.000000`이다. 값은 같으므로 그대로 두었다.

## 글자 열로 복사하는 순간 (작업 1327)

26.6.0까지 PostgreSQL의 `timestamptz`를 글자 열로 옮기면 이 PC의 시각만 남고 어느 시간대의 시각인지 없었다. 다른 시간대의 PC에서 옮긴 값과 섞이면 순간을 알 수 없다. 2026-12-30 사용자 결정: 앱의 시간대의 시각에 오프셋을 붙인다.

| 원본의 값(앱의 시간대가 서울일 때) | 26.6.0까지 | 지금 |
|---|---|---|
| PostgreSQL `timestamptz`, 그 도메인 `2026-12-29 19:32:03.123456Z` | `2026-12-30 04:32:03.123456` | `2026-12-30 04:32:03.123456+09:00` |
| 소수 초가 없을 때 | `2026-12-30 04:32:03.0` | `2026-12-30 04:32:03+09:00` |
| 기원전, 9999년 뒤 | `0044-03-15 10:02:03.000 BC`, `12026-01-01 09:00:00.0` | `0044-03-15 10:02:03+09:00 BC`, `12026-01-01 09:00:00+09:00` |
| `infinity` | `infinity` | 같음 |
| Oracle `TIMESTAMP WITH LOCAL TIME ZONE` | `2026-12-30 04:32:03.123456` | `2026-12-30 04:32:03.123456+09:00` |
| 같은 값을 Agent의 `copyTable`로 | PostgreSQL은 오프셋 없음, Oracle은 `… Asia/Seoul`(세션의 시간대) | 데이터 전송과 같음 |

- **그대로인 것:** MySQL과 MariaDB의 `TIMESTAMP`(순간을 담지만 서버가 세션 시간대의 시각으로 보인다. 사용자 결정. 순간을 담는 열로 옮길 때는 [swing-data-transfer.md](swing-data-transfer.md) "MySQL과 MariaDB의 TIMESTAMP"), 시간대가 없는 시각, 값이 제 오프셋을 갖는 형식(`datetimeoffset`, Oracle과 H2의 `WITH TIME ZONE`), 배열(전부터 오프셋이 있었다),
  시각 열로 옮기는 복사, 파일로 내보내기.
- **구조:** 드라이버가 `java.sql.Timestamp`로 주는 순간은 값만 보고 순간인지 알 수 없다. 원본 열의 처리기가 안다. `DBDInstantValueHandler.getInstantText`가 그 글을 답하고(`DateTimeCustomValueHandler`의 `isInstant`인 열),
  `DatabaseTransferConsumer.getDriverObjectText`가 글을 받는 대상 열에만 쓴다. 저장한 작업과 Agent의 `copyTable`(`CopiedObjects`)도 이 길이다. 순간을 `Timestamp`로 주는 다른 드라이버의 `TIMESTAMP WITH TIME ZONE`에도 붙는다.
- **글의 모양:** PostgreSQL이 쓰는 모양이다. PostgreSQL에 다시 넣으면 기원전과 9999년 뒤까지 같은 순간이다. 오프셋은 분까지, 지방 평균시처럼 초가 있으면 초까지 쓴다(Oracle의 1890년 값 `1890-01-01 08:27:52+08:27:52`).
- **짧은 열:** 소수 초 여섯 자리면 32자다. `VARCHAR(26)`처럼 전의 글만 들어가던 열은 이제 행을 거절한다. 글을 자르지 않는다. `copyTable`은 아무 행도 쓰지 않고, SQLite는 선언한 길이를 보지 않아 저장한다.
- **저장한 복사 작업:** 다음 실행부터 새 글을 쓴다. 전에 옮긴 행은 고치지 않으므로 한 열에 두 모양이 섞일 수 있다.
- **이진 열:** 글을 바이트로 넣는 열에는 전처럼 오프셋이 없는 글의 바이트가 들어간다.
- **옮긴 글을 다시 시각 열로 복사할 때:**

| 대상 열 | 전의 글 | 오프셋이 있는 글 |
|---|---|---|
| PostgreSQL `timestamptz`, SQL Server `datetimeoffset`, H2와 Oracle `WITH TIME ZONE` | 앱의 시간대로 읽음 | 글의 순간 |
| Oracle `WITH LOCAL TIME ZONE` | 앱의 시간대로 읽음 | 글의 순간. 세션의 형식에 오프셋이 없어 서버는 거절하므로 앱이 읽는다(`OracleTimestampValueHandler.readInstantText`) |
| PostgreSQL `timestamp`, SQL Server `datetime2`, H2 `TIMESTAMP` | 적힌 시각 | 적힌 시각. 오프셋은 버려진다 |
| MySQL `DATETIME`, `TIMESTAMP` | 적힌 시각 | 서버가 세션 시간대의 시각으로 바꾼다 |
| MariaDB `DATETIME`, Oracle `TIMESTAMP` | 적힌 시각 | 서버가 거절한다 |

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

## 오프셋이 있는 시각 (작업 1411)

`10:11:12.5+05:30`(PostgreSQL `timetz`, H2 `TIME WITH TIME ZONE`)을 시간대 없는 `TIME` 열에 옮기면 넣는 방법과 DB에 따라 달랐다. 앱의 시간대는 서울이다.

| 대상 | 매개 변수, 대량 적재 | 값을 SQL에 직접 쓰기(26.6.0까지) | 지금, 모든 방법 |
|---|---|---|---|
| H2 `TIME` | `10:11:12.5` | `13:41:12.5` | `10:11:12.5` |
| H2 `TIME ARRAY` | `13:41:12.5` | `13:41:12.5` | `10:11:12.5` |
| MySQL·MariaDB `time` | `10:11:12.5` | 서버가 거절 | `10:11:12.5` |
| PostgreSQL `time`과 `time[]`, SQL Server `time` | `10:11:12.5` | `10:11:12.5` | 같음 |

- **규칙**(결정 2027-01-02): 적힌 시각을 오프셋 없이 넣는다. 날짜가 없으므로 순간이 아니고, 다른 시간대의 시각으로 옮길 근거가 없다.
- 날짜와 오프셋이 함께 있는 값(`datetimeoffset`, `TIMESTAMP WITH TIME ZONE`)은 순간이므로 전처럼 앱의 시간대의 시각이 된다([date-input.md](date-input.md)).
- 원인: SQL에 오프셋이 있는 글자를 썼고, H2는 그것을 세션의 시간대로 옮겼다. H2의 배열은 드라이버가 같은 일을 했다.
- 구현: `JDBCDateTimeValueHandler.isTimeWithoutZone`인 열이면 값을 만들 때 오프셋을 뺀다. PostgreSQL은 드라이버가 `timetz`도 `TIME`이라고 하고 서버가 오프셋을 버리므로 거기서는 그대로 보낸다. 배열은 `H2ArrayValueHandler.convertElement`가 한다.
- `timetz`끼리, `TIME WITH TIME ZONE`끼리 옮기면 오프셋이 그대로 있다.
- Agent의 `copyTable`도 같은 규칙이다(작업 1420, `CopiedObjects.removeOffsets`). 26.6.0까지는 거절했다. `24:00:00+05:30`은 그 시각을 담는 PostgreSQL, MySQL, MariaDB에만 들어가고 H2와 SQL Server에는 거절한다.
- Agent의 `insertRows`, `updateRows`, `importCsv`는 `TIME` 열에 오프셋이 있는 글을 거절한다. 사용자나 모델이 적은 오프셋을 말없이 버리지 않는다.

## 한계

- JSON과 소스 코드는 시간대 없는 날짜와 시각(`datetime2(7)`, `timestamp(6)`, `datetime(6)`)도 UTC의 순간으로 쓴다. 바꾸면 지금까지 내보낸 모든 파일의 모양이 달라져 그대로 두었다.
- Always Encrypted 열에서는 확인하지 못했다.
- H2의 `TIME`은 아홉 자리를 지킨다([bc-dates.md](bc-dates.md) "H2"). 다른 데이터베이스(DB2 등)의 `time`은 전처럼 밀리초까지다.
- 하루를 벗어난 MySQL의 시각(`100:20:30`, `-01:02:03`)은 전과 같다.
- `datetime2(7)`을 PostgreSQL에 넣으면 서버가 6자리로 반올림한다. `23:59:59.9999999`는 다음 날 0시가 된다.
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

- 2027-01-02 작업 1420(`chromite/task-1420-copied-values`): Agent의 `copyTable`도 오프셋이 있는 시각을 시간대 없는 열에 적힌 그대로 넣음. "오프셋이 있는 시각" 절. 번들 `model.ai.tools`.
  회귀 테스트는 실행하지 않았다. 영향받을 수 있는 기능: `timetz`와 `TIME WITH TIME ZONE`이 원본인 `copyTable`.
- 2027-01-02 작업 1411(`chromite/task-1411-h2-written-values`): 오프셋이 있는 시각을 시간대 없는 열에 적힌 그대로 넣음. "오프셋이 있는 시각" 절. 번들 `model.jdbc`, `ext.h2`, `ext.postgresql`.
  회귀 테스트는 실행하지 않았다. 영향받을 수 있는 기능: `timetz`와 `TIME WITH TIME ZONE`을 `TIME` 열에 넣는 데이터 전송, 붙여넣기, 생성한 SQL.
- 2027-01-02 작업 1373(`chromite/task-1373b-grid-files`): 표 메뉴의 CSV와 Excel 파일도 시간대 없는 시각을 그대로 씀. "표 메뉴의 파일" 절. 번들 `model`. 회귀 테스트는 실행하지 않았다.
  영향받을 수 있는 기능: 옵션에 시간대를 정한 사용자의 표 메뉴 CSV와 Excel.
- 2027-01-02 작업 1373(`chromite/task-1373-file-times`): 파일로 내보낼 때 시간대 없는 시각을 옵션의 시간대로 옮기지 않음. "파일에 쓰는 시간대 없는 시각" 절. 번들 `model`, `data.transfer`, `ext.mysql`.
  회귀 테스트는 실행하지 않았다. 영향받을 수 있는 기능: 옵션에 타임스탬프의 시간대를 정한 사용자의 내보내기, 저장한 내보내기 작업, CSV 가져오기, 글 열을 시각 열로 복사.
- 2026-12-30 작업 1362(`chromite/task-1362-export-offset`): CSV와 XML에 Oracle `TIMESTAMP WITH LOCAL TIME ZONE`의 오프셋을, DbUnit에 PostgreSQL `timestamptz`와 이 형식의 오프셋을 씀. Oracle 가져오기가 그 글을 읽음. "파일로 내보내는 순간" 절.
  회귀 테스트는 실행하지 않았다. 영향받을 수 있는 기능: 마법사의 CSV, XML, Excel, JSON, 소스 코드, DbUnit 내보내기, 표 메뉴의 CSV와 Excel, Oracle `WITH LOCAL TIME ZONE` 열로 가져오기와 복사.
- 2026-12-30 작업 1327(`chromite/task-1327-instant-text`): PostgreSQL `timestamptz`와 Oracle `TIMESTAMP WITH LOCAL TIME ZONE`을 글자 열에 오프셋과 함께 씀. "글자 열로 복사하는 순간" 절.
  회귀 테스트는 실행하지 않았다. 영향받을 수 있는 기능: 글자 열로 옮기는 데이터 전송과 저장한 복사 작업, Agent의 `copyTable`, 오프셋이 있는 글을 Oracle `WITH LOCAL TIME ZONE` 열에 넣기.
- 2026-12-30 작업 1326(`chromite/task-1326-time-fractions`): 글자 열에 넣는 시각에 모든 자리를 씀. "글자 열로 복사" 절.
  회귀 테스트는 실행하지 않았다. 영향받을 수 있는 기능: SQL Server와 H2의 `time`, `java.sql.Time`을 주는 드라이버의 시각을 글자 열과 이진 열로 옮기는 데이터 전송.
- 2026-12-29 작업 1285(`chromite/task-1285-excel-fractions`): Excel에 글로 쓰는 시각에 소수 초를 채움. "Excel" 절.
  회귀 테스트는 실행하지 않았다. 영향받을 수 있는 기능: 마법사와 표 메뉴의 Excel 내보내기, Excel에서 열기, 쿼리 기록의 Excel, 표 메뉴의 CSV.
- 2026-12-29 작업 1184(`chromite/task-1184-export-fractions`): CSV와 XML 내보내기가 시각의 소수 초를 모든 자리로 씀. 회귀 테스트는 실행하지 않았다. 영향받을 수 있는 기능: 두 내보내기와 표 메뉴의 CSV에서 날짜와 시각 열과 그 배열, 쿼리 기록의 CSV(표 메뉴와 같은 코드), JSON과 소스 코드 내보내기의 오프셋이 있는 시각(자리를 채우는 코드를 옮김).
- 2026-12-29: H2의 `TIME`과 `TIME WITH TIME ZONE`이 아홉 자리를 지킴(작업 1214, [bc-dates.md](bc-dates.md) "H2").
- 2026-12-28: DbUnit 내보내기가 `time`의 소수 초를 쓰지 않는 까닭을 적음(작업 1050). 동작은 그대로다.
- 2026-12-28: JSON과 소스 코드 내보내기가 날짜와 시각의 밀리초보다 작은 자리와 `timetz`의 소수 초를 씀(작업 1025). 회귀 테스트는 실행하지 않았다. 영향받을 수 있는 기능: 두 내보내기의 날짜와 시각 열, 같은 형식을 쓰는 Agent의 `exportData`.
- 2026-12-28: 시각 고르기 창에서 바꾸지 않은 시각은 소수 초를 지킴(작업 1019). 확인만 눌러도 칸이 바뀐 것으로 되고 소수 초가 잘려 저장됐다. 시점을 담는 열(`timestamptz`)도 바꾸지 않으면 같은 시점이다: 시계를 되돌리는 날에 두 번 오는 시각은 확인만 눌러도 한 시간 다른 시점이 됐다. 회귀 테스트는 실행하지 않았다. 영향받을 수 있는 기능: 표의 날짜·시각 고르기, 쿼리 매개 변수와 기록 기간의 날짜 고르기.
- 2026-12-28: PostgreSQL의 `24:00:00`을 MySQL·MariaDB에는 그대로 넣고, 담지 못하는 `time` 열에는 거절함(작업 1018). 회귀 테스트는 실행하지 않았다. 영향받을 수 있는 기능: PostgreSQL의 `time`·`timetz` 열을 다른 데이터베이스로 복사.
- 2026-12-28: PostgreSQL의 `24:00:00`을 그대로 묶음(작업 1018). 회귀 테스트는 실행하지 않았다. 영향받을 수 있는 기능: PostgreSQL 계열의 `time`·`timetz` 열을 고치기, 지우기, 가져오기, 복사.
- 2026-12-28: JSON과 소스 코드 내보내기가 하루 중 시각을 그대로 씀(작업 1009). 회귀 테스트는 실행하지 않았다. 영향받을 수 있는 기능: SQL Server·PostgreSQL `time` 열의 JSON·소스 코드 내보내기, 같은 형식을 쓰는 Agent의 `exportData`.
- 2026-12-28: 처음 작성(작업 1001). 회귀 테스트는 실행하지 않았다. 영향받을 수 있는 기능: SQL Server `time`·`datetime2` 열의 표, 편집과 저장, 정렬, 필터, SQL 생성, Copy As SQL, 내보내기, 데이터 전송. 다른 데이터베이스에서 `time` 열로 가는 데이터 전송. MySQL·MariaDB·PostgreSQL의 `time` 열로 가는 전송, MySQL·MariaDB `datetime(6)`의 SQL 글자.
