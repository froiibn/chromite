# 오프셋의 초

## 목적

표준시를 정하기 전의 시간대 오프셋에는 초가 있다. 서울은 1908년 4월 전에 +08:27:52다. 날짜 형식의 글자 `Z`는 초를 쓰지 않으므로 `+0827`이 되고, 그 글을 다시 읽으면 52초 다른 시각이 된다. CSV로 내보낸 값을
다시 가져오거나 칸의 글을 그대로 다시 넣으면 알림 없이 바뀌었다. 그래서 초가 있는 오프셋은 초까지 쓰고 읽는다: `1907-06-01 08:27:52.000 +08:27:52`.

초가 없는 오프셋의 글은 전과 같다(`+0900`).

## 구조

- **보이고 입력하는 글:** `model`의 `DateTimePattern`이 형식의 `Z`를 초가 있을 때만 `+HH:MM:SS`로 쓴다. `DateTimeDataFormatter`(결과 표, 칸 편집, 내보내기)와 CSV 가져오기(`data.transfer`의
  `StreamImporterAbstract`, `StreamTransferResultSet`)가 같은 클래스를 쓴다. 가져오기가 내보낸 글을 읽는다.
- **달력:** `java.util.Date`는 1582년 전을 율리우스력으로, java.time은 그레고리력으로 센다. 둘 사이의 변환은 `DateTimeDataFormatter`의 `toOffsetDateTime`과 `toTimestamp` 한 쌍이 하고 벽시계의 날짜를 지킨다.
  CSV 가져오기, Oracle의 시간대가 있는 형식(`TemporalAccessorValueHandler`), SQL Server의 `datetimeoffset`이 순간으로 바꾸어 넣던 것을 이 쌍으로 바꿨다.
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

## 한계

- 오프셋의 초를 버리는 글자를 쓴 형식과 26.4.1까지 내보낸 파일(`+0827`)에는 52초가 없다. 다시 읽어도 52초 다른 시각이 되고, 앱이 되살릴 수 없다.
- CSV 가져오기는 ` BC`를 읽지 않고 글을 그대로 서버에 보낸다. 기본이 아닌 형식으로 Oracle에 가져오면 기원전 44년이 서기 44년으로 저장된다. MariaDB도 같다.
- SQL Server `datetimeoffset`의 1582년 10월 15일 전 값은 표와 CSV에 며칠 다른 날짜로 보인다(1582-10-04가 1582-10-14로). SQL Server끼리 복사하거나, Oracle로 복사하거나, 그 CSV를 다시 가져오면 다른 날짜가
  저장된다.
- Oracle의 시간대가 있는 1582년 전 값을 PostgreSQL, MariaDB, MySQL로 복사하면 달력의 차이만큼 밀린다(서기 44년은 2일).
- 시간대 글자가 있는 형식으로 MariaDB `DATETIME`에 입력한 1582년 전의 날짜도 같은 만큼 밀린다.

## 변경 이력

- 2026-12-28: 처음 작성. 초가 있는 오프셋이 다른 시각이 되던 것과, CSV 가져오기와 Oracle·SQL Server에 넣기에서 1582년 전 날짜가 밀리던 것을 고침(작업 939). 회귀 테스트는 실행하지 않았다.
