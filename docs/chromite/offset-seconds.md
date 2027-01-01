# 오프셋의 초

## 목적

표준시를 정하기 전의 시간대 오프셋에는 초가 있다. 서울은 1908년 4월 전에 +08:27:52다. 날짜 형식의 글자 `Z`는 초를 쓰지 않으므로 `+0827`이 되고, 그 글을 다시 읽으면 52초 다른 시각이 된다. CSV로 내보낸 값을
다시 가져오거나 칸의 글을 그대로 다시 넣으면 알림 없이 바뀌었다. 그래서 초가 있는 오프셋은 초까지 쓰고 읽는다: `1907-06-01 08:27:52.000 +08:27:52`.

초가 없는 오프셋의 글은 전과 같다(`+0900`).

## 구조

- **보이고 입력하는 글:** `model`의 `DateTimePattern`이 형식의 `Z`를 초가 있을 때만 `+HH:MM:SS`로 쓴다. `DateTimeDataFormatter`(결과 표, 칸 편집, 내보내기)와 CSV 가져오기(`data.transfer`의
  `StreamImporterAbstract`, `StreamTransferResultSet`)가 같은 클래스를 쓴다. 가져오기가 내보낸 글을 읽는다.
- **달력:** `java.util.Date`는 1582년 전을 율리우스력으로, java.time은 그레고리력으로 센다. 둘 사이의 변환은 `DateTimeDataFormatter`의 `toOffsetDateTime`과 `toTimestamp` 한 쌍이 하고 벽시계의 날짜를 지킨다.
  CSV 가져오기, Oracle의 시간대가 있는 형식(`TemporalAccessorValueHandler`), SQL Server의 `datetimeoffset`(읽기와 넣기), 오프셋이 있는 값을 `Timestamp`로 묶는 곳(`JDBCDateTimeValueHandler`)이 이 쌍을 쓴다.
- **서버로 보내는 글:** PostgreSQL은 초가 있는 오프셋을 받는다. Oracle의 리터럴과 SQL Server의 `datetimeoffset`은 받지 않으므로 `toWholeMinuteOffset`이 같은 순간을 분 단위 오프셋으로 쓴다
  (`OracleTimestampConverter.toLiteralValue`, `SQLServerDateTimeOffsetHandler.toServerText`). 초가 없는 오프셋의 글은 그대로 간다.

## 결정

- **초가 있을 때만 다르게 쓴다.** 거의 모든 값의 글과 사용자가 정한 형식이 그대로다.
- **형식을 두 번 읽는다.** 먼저 형식 그대로, 안 되면 초가 있는 오프셋으로 읽는다. 한 형식에 초를 선택으로 넣으면 다른 오프셋이 읽히는 범위도 달라진다.
- **사용자가 `Z` 대신 쓴 글자는 그대로 둔다.** 초를 버리는 글자: `X`, `XX`, `XXX`, `x`, `z`, `O`. 초까지 쓰는 글자: `XXXXX`. `ZZZZ`와 `ZZZZZ`도 `Z`로 다룬다.
- **SQL Server와 Oracle은 순간을 지킨다.** 열이 순간으로 비교하기 때문이다. 오프셋을 27분으로 자르므로 나중에 보이는 벽시계 시각은 52초 이르다: `08:27:52 +08:27:52`를 넣으면 `08:27:00 +08:27`이 보인다.

## 서버가 `1907-06-01 08:27:52 +08:27:52`를 글로 받을 때

| 서버 | 결과 |
|---|---|
| PostgreSQL `timestamptz` | 맞는 순간 |
| Oracle `TIMESTAMP WITH TIME ZONE`, SQL Server `datetimeoffset` | 거절 |
| MariaDB `DATETIME` | 오프셋을 무시하고 벽시계 시각을 저장(`+0827`도 같다) |
| MySQL `DATETIME` | 거절(`+0900`처럼 콜론이 없는 오프셋도 거절) |

## 확인

시각 11개(2026년, 1950년, 1911년, 1907년, 1900년, 1899년, 1582년 10월 15일과 4일, 1500년, 서기 44년, PostgreSQL과 Oracle은 기원전 44년)와 NULL을 옮기고 서버의 질의로 원래 값과 비교했다. 앱의 시간대는 Asia/Seoul이고
숫자는 틀린 값의 수다. PostgreSQL, Oracle, SQL Server의 CSV 왕복과 복사는 America/New_York과 UTC에서도 확인했다. 전에 맞던 값은 모두 그대로 맞다.

| 하는 일 | 전 | 후 |
|---|---|---|
| PostgreSQL CSV 왕복, 가져오기 형식에 `Z` | 5 | 0 |
| PostgreSQL CSV 왕복, 가져오기 형식 없음 | 2 | 0 |
| Oracle CSV 왕복, 두 형식 | 0 | 0 |
| MariaDB CSV 왕복, 형식에 `Z` | 5 | 0 |
| MariaDB(형식 없음), MySQL, SQLite CSV 왕복 | 0 | 0 |
| PostgreSQL → Oracle 테이블 복사 | 4 | 0 |
| MariaDB → Oracle | 3 | 0 |
| PostgreSQL, MariaDB → SQL Server | 거절 | 0 |
| 표에 `+08:27:52`를 입력: Oracle, SQL Server, MariaDB | 거절 | 맞는 순간 |

### SQL Server와 Oracle의 1582년 전 값

SQL Server의 값 17개와 Oracle의 값 8개를 다섯 서버로 옮기고 서버의 질의로 비교했다.

| 값과 하는 일 | 전 | 후 |
|---|---|---|
| SQL Server의 `1582-10-04 21:00 +09:00`을 표에서 보기 | 1582-10-14 | 1582-10-04 |
| 그 값을 SQL Server, Oracle로 복사 | 1582-10-14 | 1582-10-04 |
| `1582-10-05 08:00 +09:00`(UTC로 10월 4일)을 표에서 보기, SQL Server로 복사 | 1582-10-15 | 1582-10-05 |
| `1500-02-28 23:30 -01:00`을 표에서 보기 | 1500-03-01 00:30 +00:00 | 1500-02-28 23:30 -01:00 |
| Oracle의 서기 1년 1월 5일을 PostgreSQL, MariaDB, MySQL로 복사 | 1월 7일 | 1월 5일 |
| Oracle의 기원전 44년 3월 15일을 PostgreSQL로 복사 | 3월 17일 | 3월 15일 |

SQL Server의 값을 PostgreSQL, MariaDB, MySQL로 복사한 것은 두 오류가 서로 지워 전에도 맞았고 지금도 맞다. `datetimeoffset`이 기본 키인 표에서 1582년 전의 행을 고쳐 저장하면 그 행이 바뀐다. CSV로 내보내고 다시 가져온
값은 아래 한계의 날짜 말고는 원래 값과 같다.

## Oracle의 지방 평균시 (작업 1356)

Oracle `TIMESTAMP WITH LOCAL TIME ZONE`의 1890년 값은 26.6.0까지 다른 데이터베이스로 복사하면 32분, Oracle 안에서 복사하면 52초 달라졌다. 그 열이 키이면 행을 찾지 못해 고친 값이 저장되지 않았다.
같은 시각 `08:27:52`를 세 곳이 다른 오프셋으로 세기 때문이다.

| 누가 | 1890년 서울의 오프셋 | 1908년 3월 |
|---|---|---|
| java.time | `+08:27:52` | `+08:27:52` |
| `java.util.Date` | `+09:00` | `+08:27:52` |
| 확인한 Oracle 서버의 `Asia/Seoul` | `+08:27` | `+08:27` |

- 앱은 java.time의 시각을 시간대가 없는 `Timestamp`로 읽었다. 이제 세 오프셋이 다를 수 있는 값은 `ZonedDateTime`으로 읽는다(`OracleTimestampConverter.isToldByTimestamp`). 서머타임이 끝날 때 두 번 오는 시각이 전부터 이 길로 간다.
  표에 보이는 글은 그대로다.
- SQL 내보내기는 드라이버의 글(`TIMESTAMP'1890-01-01 09:00:00.0 Asia/Seoul'`)을 썼고, 서버는 33분 뒤로 읽었다. 이런 값만 `TIMESTAMP'1890-01-01 08:27:00.000000000 +08:27'`로 쓴다.
- **`TIMESTAMP WITH TIME ZONE`은 전부터 맞다.** PostgreSQL의 `1890-01-01 00:00:00+00`을 복사하면 서버가 `08:27:00 Asia/Seoul`로 보이는데, 서버의 오프셋이 `+08:27`이라 UTC로 같은 순간이다.

1890년 둘, 1908년 3월 31일과 4월 1일, 1950년, 2026년의 값 여섯 개를 서버의 UTC로 비교했다. 숫자는 틀린 값의 수다.

| 하는 일 | 전 | 후 |
|---|---|---|
| Oracle → Oracle, 매개변수와 글자 | 3 | 0 |
| Oracle → PostgreSQL, H2 | 2 | 0 |
| Oracle → SQL Server | 2 | 0 |
| 키가 이 열인 행 고치기(찾지 못한 행) | 3 | 0 |

America/New_York의 1880년과 1883년 11월 18일 값도 키로 찾고 SQL과 CSV로 바르게 쓴다.

**다른 데이터베이스에서 이 형식으로** 들어오는 순간(작업 1356, 2027-01-02)도 같은 까닭으로 달라졌다. PostgreSQL `timestamptz`의 1890년 값이 33분, 1908년 3월 값이 52초 늦게 저장되었다: 드라이버는 `Timestamp`를 `java.util.Date`의 오프셋으로 보낸다.
H2와 SQL Server의 값은 오프셋과 함께 읽히므로 맞았다.

- `Timestamp`만으로는 순간인지(`timestamptz`) 적힌 시각인지(MySQL `DATETIME`) 알 수 없다. 전송이 원본 열을 대상의 값 처리기에 알려 주고, `OracleTimestampValueHandler.getCopiedValue`가 순간이면 오프셋과 함께 보낸다
  ([swing-data-transfer.md](swing-data-transfer.md) "원본 열의 형식을 아는 값").
- 적힌 시각(`DATETIME`, `timestamp`)은 전처럼 앱의 시간대의 시각으로 읽는다.

**남은 것:** 드라이버가 다른 날로 보내는 순간(1582년 10월의 건너뛴 날, 율리우스력에만 있는 윤일의 둘레)은 오프셋과 함께 보낼 수 없어 전처럼 보낸다. 값이 33분 달라질 수 있다.

## 한계

- 오프셋의 초를 버리는 글자를 쓴 형식과 26.4.1까지 내보낸 파일(`+0827`)에는 52초가 없다. 다시 읽어도 52초 다른 시각이 되고, 앱이 되살릴 수 없다.
- SQL Server `datetimeoffset`의 1582년 10월 5일부터 14일까지(UTC)는 10일 뒤로 보인다. 드라이버가 그렇게 주고, 그 값은 10일 뒤의 진짜 값과 같아서 구별할 수 없다.
  `getString`, `getObject(열, OffsetDateTime.class)`, `getObject(열, LocalDateTime.class)`도 같은 값을 준다.
  오프셋을 더한 날짜가 아니라 UTC의 날짜로 정해진다: `1582-10-04 23:30 -01:00`(UTC로 10월 5일)은 `1582-10-14 23:30 -01:00`으로 보인다.
  그래서 키가 이 열인 행은 값의 UTC 날짜가 1582년 10월 15일부터 24일까지면 고치거나 지우지 못한다: 10일 앞의 행일 수 있다. 저장, 행으로 만드는 SQL, Agent의 `updateRows`와 `deleteRows`가 이유와 함께 거절한다
  (`DBDUncertainTime.checkKeyValue`, `DataTools.checkKeyTimes`). 진짜 그 날짜의 행도 마찬가지이므로 다른 키를 쓰거나 열을 글로 바꿔 비교하는 SQL을 쓴다. 복사와 내보내기는 보이는 날짜로 나간다.
- Oracle의 같은 날짜는 SQL Server로는 그대로 가고, PostgreSQL, MariaDB, MySQL로는 10일 뒤가 된다. Oracle로는 거절한다([bc-dates.md](bc-dates.md)).
- 율리우스력에만 있는 윤일(1500-02-29)이 되는 시각은 가까운 다른 오프셋으로 보인다(Oracle의 `1500-02-29 05:00 +09:00`은 `1500-02-28 23:00 +03:00`). 같은 순간이다. 앱의 시간대에서 그 윤일이면 PostgreSQL, MariaDB,
  MySQL이 거절한다.

## 변경 이력

- 2027-01-02 작업 1356(`chromite/task-1356b-local-zone-target`): 다른 DB의 순간을 Oracle `TIMESTAMP WITH LOCAL TIME ZONE`에 오프셋과 함께 넣음. "Oracle의 지방 평균시" 절. 새 회귀 테스트는 쓰지 않았고 기존 테스트는 전체를 실행했다.
  영향받을 수 있는 기능: 이 형식의 열로 가는 데이터 전송.
- 2026-12-30 작업 1356(`chromite/task-1356-local-zone-old`): Oracle `TIMESTAMP WITH LOCAL TIME ZONE`의 지방 평균시를 순간으로 읽고 SQL로 내보냄. "Oracle의 지방 평균시" 절. 회귀 테스트는 실행하지 않았다.
  영향받을 수 있는 기능: 1908년 전(시간대마다 다름) 이 형식의 표, 저장과 삭제, 복사, 내보내기, SQL 생성, 데이터 비교.
- 2026-12-28: `datetimeoffset` 키의 값이 다른 행의 것일 수 있으면 저장을 거절함. 1582-10-10의 행을 고치면 10-20의 행이 바뀌었다. 드라이버의 글을 그대로 보이는 설정과 Agent의 도구도 1582년 전 값을 서버의 날짜로 읽음
  (작업 1028). 회귀 테스트는 실행하지 않았다. 영향받을 수 있는 기능: `datetimeoffset`이 키인 표의 저장과 삭제, Agent의 행 도구, `copyTable`, 결과 내보내기.
- 2026-12-28: SQL Server `datetimeoffset`에서 UTC의 날짜와 오프셋을 더한 날짜가 1582년 10월의 건너뛴 날이나 율리우스력의 윤일을 사이에 둔 값을 바르게 읽고, `1582-10-14 12:00 -14:00`처럼 UTC의 날짜가 있는 값을 오프셋 없는 열로 복사해도 같은 순간을 지킴(작업 1028). 회귀 테스트는 실행하지 않았다. 영향받을 수 있는
  기능: 1582년 전 `datetimeoffset` 값의 표, 편집, 내보내기, 복사.
- 2026-12-28: SQL Server `datetimeoffset`의 1582년 전 값이 며칠 다른 날짜로 보이고 저장되던 것과, Oracle의 그런 값을 PostgreSQL, MariaDB, MySQL로 복사하면 밀리던 것을 고침(작업 948). 회귀 테스트는 실행하지 않았다. 영향받을 수
  있는 기능: `datetimeoffset` 열의 표, 편집, 내보내기, 복사, 시간대가 있는 값을 시간대가 없는 열로 복사.
- 2026-12-28: CSV 가져오기도 ` BC`를 읽음(작업 941, [date-input.md](date-input.md)).
- 2026-12-28: 처음 작성. 초가 있는 오프셋이 다른 시각이 되던 것과, CSV 가져오기와 Oracle·SQL Server에 넣기에서 1582년 전 날짜가 밀리던 것을 고침(작업 939). 회귀 테스트는 실행하지 않았다.
