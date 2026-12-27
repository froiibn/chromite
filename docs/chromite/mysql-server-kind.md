# MySQL 계열: 드라이버와 서버를 따로 묻기

## 목적

MariaDB 드라이버는 MySQL 서버에도 연결한다. 앱에는 MariaDB 드라이버만 들어 있어([drivers.md](drivers.md)) MySQL 8에 그 드라이버로 연결하는 사용자가 있다.
그런데 `MySQLDataSource.isMariaDB()`는 드라이버의 클래스만 보고, 코드는 그 답을 두 가지 물음에 함께 썼다.

- 드라이버에 대한 물음: 어떤 속성을 넘기나, 결과를 어떻게 읽나, 어떤 URL을 쓰나.
- 서버에 대한 물음: 어떤 뷰와 문장이 있나.

둘째 물음에 드라이버로 답해서, MariaDB 드라이버로 연결한 MySQL 8이 MariaDB의 문장을 받았다.

## 구조

| 메서드 (`MySQLDataSource`) | 묻는 것 |
|---|---|
| `isMariaDB()` | 드라이버가 MariaDB의 것인가. 드라이버 속성(`zeroDateTimeBehavior`, SSL, 키 저장소), 연결을 연 뒤의 암호 만료 확인, 결과 읽기 방식, SQLSTATE 08의 뜻 |
| `isMariaDBServer()` | 서버가 MariaDB인가. 그 밖의 모두 |

새 코드에서 "이 뷰나 문장이 있나"는 `isMariaDBServer()`로 묻는다. Agent의 `DbFamily`도 연결한 뒤에는 이 답을 쓴다([ai-agent.md](ai-agent.md)).

### 서버를 알아보는 방법

| 서버 | MariaDB 드라이버 | MySQL 드라이버와 다른 회사의 드라이버 |
|---|---|---|
| MariaDB | MariaDB. 버전 글에 `MariaDB`가 있음 | MariaDB. 버전 글에 `MariaDB`가 있음(고치기 전에는 MySQL로 봄) |
| MySQL, Percona Server, Aurora MySQL | MySQL. `information_schema.ENGINES`에 `PERFORMANCE_SCHEMA`가 있음 | MySQL |
| TiDB, Doris, StarRocks처럼 프로토콜만 맞춘 서버 | MariaDB로 봄(전과 같음). 그 엔진이 없음 | MySQL로 봄(전과 같음) |
| 아직 모르거나 읽지 못함 | MariaDB로 봄(전과 같음) | MySQL로 봄(전과 같음) |

- 엔진은 연결할 때 한 번(`readServerKind`), MariaDB 드라이버이고 버전 글에 `MariaDB`가 없을 때만 읽는다. MariaDB와 MySQL 드라이버의 연결에는 문장이 늘지 않는다.
- 연결하기 전에는 버전을 모르므로 드라이버가 답한다. 버전이나 엔진을 읽지 못해도 연결은 되고 드라이버가 답한다.

## 설계 결정

- **이름이나 버전이 아니라 엔진으로 정한다.** 드라이버가 주는 제품 이름은 MariaDB가 아니면 모두 `MySQL`이고, 프로토콜만 맞춘 서버도 5.7이나 8.0이라는 버전을 준다.
  `PERFORMANCE_SCHEMA` 엔진은 MySQL의 코드에 들어 있고 성능 스키마를 꺼도 목록에 남는다. TiDB는 문서에서 InnoDB 하나만, Doris는 문서에서 늘 빈 표라고 한다. StarRocks는
  공개된 소스에 표의 열만 있고 채우는 코드가 보이지 않는다.
- **프로토콜만 맞춘 서버는 답을 바꾸지 않는다.** MySQL로 보면 `EXPLAIN FORMAT=JSON` 같은 문장을 새로 받는데, 그런 서버가 없어 확인할 수 없다.
- **Percona Server와 Aurora MySQL은 MySQL로 본다**(2026-12-27 결정). MySQL의 코드라 MySQL 8과 같은 잘못이 있다. 서버가 없어 시험하지 않았다.
- **암호 만료는 두 코드를 모두 받는다.** 서버는 설정과 드라이버의 기능 표시에 따라 로그인을 거절하거나(1862), 들인 뒤 첫 문장을 거절한다(1820). 전에는 MariaDB 드라이버에서
  1820만, 그 밖에서 1862만 봐서, 기본 설정의 MySQL에 MariaDB 드라이버로 연결하면 암호를 바꾸라고 묻지 않았다.
- **만료된 암호를 바꾸는 문장은 버전만 보고 정한다.** 그 세션은 암호를 바꾸는 문장만 받아 엔진을 읽을 수 없다. MySQL 8부터 `PASSWORD()`가 없으므로 `SET PASSWORD = … REPLACE …`를
  쓴다. TiDB는 8.0이라는 버전을 주지만 문서에 `REPLACE`가 없어 전의 문장을 그대로 쓴다. 문장을 차례로 시도하지 않는 까닭은 거절된 문장에 새 암호가 그대로 들어 있기 때문이다.

## 달라진 것 (MariaDB 드라이버로 연결한 MySQL 8.4)

| 곳 | 전 | 후 |
|---|---|---|
| Activity Monitor의 잠금, 차단된 세션 알림 | 오류 1109(`INNODB_LOCK_WAITS` 없음) | 대기와 세션의 잠금이 보임 |
| 복제 상태 | 오류 1064(`SHOW ALL SLAVES STATUS`) | 읽음 |
| 서버 로그 | 오류 로그를 쓸 수 없다고 함 | `performance_schema.error_log`를 읽음 |
| 실행 계획 | 오류 1064(`EXPLAIN EXTENDED`) | JSON 계획 |
| CHECK 제약 | 보이지 않음 | 보임 |
| VIRTUAL 생성 열 바꾸기 | 식을 읽지 않아 `MODIFY COLUMN v int NULL COMMENT '…'`를 보내고 서버가 거절(3106) | `MODIFY COLUMN v int GENERATED ALWAYS AS ((`a` * 2)) VIRTUAL NULL COMMENT '…'`, 저장됨 |
| 자료형 목록 | `json` 없음 | 있음 |
| 데이터베이스의 폴더 | Packages가 보임 | 없음 |
| 사용자의 암호 바꾸기 | `SET PASSWORD … = PASSWORD(…)`(MySQL 8에 없음) | `ALTER USER … IDENTIFIED BY …` |
| 열의 SRID, 뷰가 읽는 뷰, `mysqldump`의 열 통계 옵션 | MariaDB로 봄 | MySQL 8로 봄 |

MariaDB 11.8에서는 위의 모든 답이 전과 같다.

## 확인한 것 (2026-12-27, 이 브랜치 빌드와 고치기 전 빌드, MySQL 8.4와 MariaDB 11.8, MariaDB Connector/J 3.5.10)

- 위 표의 앞 일곱 줄을 두 빌드에서 실행해 견줌. 데이터베이스의 폴더는 이 브랜치 빌드에서만 봄. 마지막 두 줄은 어느 쪽으로 답하는지만 보고 문장은 실행하지 않음.
  시험용 테이블은 지웠다.
- MySQL 8.4의 차단된 세션 알림이 뜨고, "잠금 보기"로 연 표에 막은 세션과 기다리는 세션이 보임.
- Agent의 읽기 도구를 앞뒤 빌드에서 실행(AI 제공자에는 연결하지 않음). MySQL 8.4에서 `getBlockingChain`, `listLocks`, 실제 계획(`getActualPlan`)이 실패하다가 답하고,
  `getErrorLog`는 파일 이름 대신 로그를 읽음. `listSequences`는 빈 목록 대신 MySQL에는 없다고 함. 연결하기 전의 `TABLE t`를 MariaDB라며 거절하지 않음. MariaDB 11.8의 답은 전과 같음.

## 확인하지 못한 것

- Percona Server, Aurora MySQL, TiDB, Doris, StarRocks(시험 환경에 없음). 알아보는 방법은 문서와 공개된 소스로 정했다.
- MySQL 드라이버로 연결한 MariaDB(드라이버가 없음). 코드로만 확인: MariaDB 11부터는 전에 MySQL 8의 문장을 받던 것이 MariaDB의 문장으로 바뀐다. 그 전 버전은 버전을
  `5.5.5-10.x`로 주어 오래된 서버로 보이는 것이 전과 같다.
- 만료된 암호(시험 서버에 계정을 만들지 않는다). 코드 1862와 1820은 MySQL 문서와 드라이버의 코드로 확인했다.

## 남은 문제 (이 작업의 범위 밖)

- STORED 생성 열은 어떤 드라이버로도 바꿀 수 없다: 식 없이 `STORED GENERATED`를 써서 서버가 거절한다(1064).
- MariaDB에서는 생성 열의 식을 읽지 않아 VIRTUAL 열도 바꿀 수 없다: 서버가 거절한다(1907). 둘 다 열의 정의는 그대로 남는다.

## 변경 이력

- 2026-12-27 처음 작성. `isMariaDBServer()`를 만들고 서버에 대한 물음을 옮김. 암호 만료를 두 코드로 알아봄(작업 824, `chromite/task-824-mysql-server-kind`). 회귀 테스트는 실행하지 않았다.
- 2026-12-27 Agent의 `DbFamily`도 서버로 정함(작업 824, `chromite/task-824-agent-db-family`). 회귀 테스트는 실행하지 않았다.
