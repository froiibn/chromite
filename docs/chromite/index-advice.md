# 필요 없는 인덱스 찾기

## 목적

안 쓰이는 인덱스와 다른 인덱스가 대신할 수 있는 인덱스를 찾는다. 지운 뒤에 틀렸음을 알게 되는 조언(고유성이 깨짐, 외래 키가 막힘, 조회가 느려짐)을 하지
않는 것이 먼저다. 그래서 확실한 것만 "필요 없다"고 하고, 나머지는 무엇이 다른지를 말한다.

지우는 스크립트는 만들지 않는다. "안 쓰임"은 카운터가 시작된 뒤의 사실일 뿐이고, 월말 작업이나 복제본의 읽기는 거기에 없다.

## 구조

| 부분 | 자리 |
|---|---|
| 인덱스의 정의와 카운터 | `com.seizia.chromite.model.admin.indexes`의 `IndexDefinition`, `IndexUsage` |
| 카탈로그 읽기 | `IndexCatalog`와 `SQLServerIndexCatalog`, `PostgreIndexCatalog`, `MySQLIndexCatalog`(MariaDB 포함), `OracleIndexCatalog` |
| 비교 규칙 | `IndexComparison` |
| Activity Monitor의 Performance 탭 | `IndexFindings`(`com.seizia.chromite.model.admin.performance`, [performance-report.md](performance-report.md)) |
| Agent 도구 `getUnusedIndexes` | `IndexFindingRows`(`com.seizia.chromite.model.ai.tools`). `diag/getUnusedIndexes.sql`에는 SQL 대신 `-- @model: indexes`가 있고 원천 확인, 권한, 설명만 남는다 |

- 카탈로그는 이어 붙이기만 하는 짧은 질의로 읽고, 비교는 Java에서 테이블마다 한다. 질의를 돌리는 것은 부르는 쪽(`IndexCatalog.Queries`)이다.
- 정의와 카운터를 따로 읽는다. 카운터가 꺼졌거나 권한이 없어도 겹치는 인덱스는 찾는다.

## 규칙

### 안 쓰임 (`unused`)

읽기 카운터가 0인 인덱스에서 아래를 뺀다. 뺀 수는 이유별로 `notReadButNotListed`에 적는다.

| 뺀 것 | 이유 |
|---|---|
| 고유 인덱스, 기본 키·고유·제외 제약 조건의 인덱스, 외래 키가 가리키는 고유 인덱스, 복제 식별 인덱스(PostgreSQL) | 규칙을 지키는 일은 읽기로 세지 않는다 |
| 외래 키의 열로 시작하는 인덱스 | 부모 행을 지우거나 고칠 때 읽는다. MySQL·MariaDB는 양쪽에 인덱스가 있어야 외래 키를 둘 수 있다(없으면 지울 때 오류 1553) |
| 꺼진 인덱스(SQL Server `DISABLE`, Oracle `UNUSABLE`) | 쓰기 비용이 없다 |
| 서버가 읽기를 세지 않는 인덱스 | 0이 아니라 "모름"이다: SQL Server 메모리 최적화 테이블·공간·XML 인덱스, PostgreSQL 파티션 테이블의 부모 인덱스, MySQL 전문 검색 인덱스와 서버를 켠 뒤 연 적이 없는 테이블, Oracle 도메인 인덱스 |

보이지 않는 인덱스(`INVISIBLE`, MariaDB `IGNORED`)와 만들다 실패한 인덱스(PostgreSQL `INVALID`)는 쓰기 비용이 있으므로 `state`와 함께 싣는다.

### 필요 없음 (`duplicates`)

같은 테이블에 아래를 모두 지키는 다른 인덱스가 있을 때만이다.

- 키가 같거나, 이 인덱스의 키가 다른 인덱스의 앞부분이다(왼쪽 접두). 접두는 차례로 정렬된 B-트리끼리만 본다.
- 종류, 고유성, 조건(부분 인덱스), 포함 열, 정렬 방향과 NULL 자리, 콜레이션, 연산자 클래스, 접두 길이, 표시 여부, 파티션이 모두 같다.
- 이 인덱스가 제약 조건을 지키지 않고, 테이블 자체(클러스터형, IOT)가 아니다. 고유 인덱스는 키가 똑같은 고유 인덱스가 있을 때만이다.

키가 같은 둘 가운데서는 제약 조건의 것, 고유한 것, 외래 키를 받치는 것, 이름이 앞서는 것 순으로 남길 쪽을 정한다. 한 인덱스는 한 번만 나온다.

**왼쪽 접두의 예외.** InnoDB의 보조 인덱스는 자기 키 뒤에 기본 키를, 클러스터형 인덱스가 있는 SQL Server 테이블의 비클러스터형 인덱스는 클러스터 키를 지닌다. 그래서
`(a)`는 `a`, 기본 키 순으로도 읽히고, `WHERE a = ? ORDER BY 기본 키`를 정렬 없이 답한다. `(a, b)`는 그 순서가 아니라 정렬이 필요하다. 비교는 이런 `(a)`도 필요 없다고
하고, 그런 쿼리가 있는지 먼저 보라고 도구의 `notes`로 말한다. 정렬할 행은 `a` 값 하나의 것이라 대개 적지만, `LIMIT`이 있고 한 값에 행이 많으면 크게 느려질 수 있다.
PostgreSQL과 Oracle의 힙 테이블 인덱스에는 해당이 없다.

### 겹침 (`overlaps`)

키는 위와 같이 겹치는데 하나라도 다르면 `differs_in`에 다른 것을 적는다. 둘을 합칠지는 사람이 정한다.

| 짝(왼쪽이 이 인덱스) | SQL Server | PostgreSQL | MySQL·MariaDB | Oracle |
|---|---|---|---|---|
| `(a)` / `(a, b)` | 필요 없음 | 필요 없음 | 필요 없음 | 필요 없음 |
| `(a)` / `(a)` | 필요 없음 | 필요 없음 | 필요 없음 | 만들 수 없음 |
| 식 `f(s)` / `(f(s), a)` | – | 필요 없음 | 필요 없음(MySQL) | 필요 없음 |
| 식 `upper(s)` / `lower(s)` | – | 관계없음 | – | – |
| `(id)` / 기본 키 `(id)` | 종류, 고유성 | 고유성 | 고유성 | 만들 수 없음 |
| 고유 `(b)` / `(b, c)` | 고유성 | 고유성 | 고유성 | 고유성 |
| 고유 `(b)` `NULLS NOT DISTINCT` / 고유 `(b)` | – | 고유성 | – | – |
| `(c) WHERE d = 7` / `(c)` | 조건 | 조건 | – | – |
| `(d) INCLUDE (b)` / `(d)` | 포함 열 | 포함 열 | – | – |
| `(d DESC)` / `(d)` | 정렬 | 정렬 | 정렬 | 정렬 |
| `(s COLLATE "C")` / `(s)` | – | 콜레이션 | – | – |
| `(s text_pattern_ops)` / `(s)` | – | 연산자 클래스 | – | – |
| `(s(10))` / `(s, a)` | – | – | 접두 길이 | – |
| BRIN·해시 `(a)` / B-트리 `(a)`, 전문 검색 `(ft)` / `(ft)`, 역방향 키 | – | 종류 | 종류 | 종류 |
| 보이는 `(d)` / 보이지 않는 `(d, a)` | – | – | 표시 여부 | 표시 여부 |
| 파티션 `(axb)` / 파티션 아님 `(axb, id)` | 파티션 | – | – | – |
| `(a_b)` / `(axb, id)` | 관계없음 | 관계없음 | 관계없음 | 관계없음 |

## 설계 결정과 이유

- **SQL이 아니라 Java에서 비교한다.** 서버 네 곳의 SQL이 저마다 다른 규칙을 가졌고, 열 이름을 이어 붙인 글을 `LIKE`로 맞춰 `_`가 든 이름을 잘못 짝지었다. 조건을
  다 넣은 SQL은 인덱스가 4,500개일 때 SQL Server에서 수십 초가 걸렸다. 카탈로그를 그대로 읽어 비교하면 전체가 1초 안팎이다.
- **하나라도 다르면 "필요 없음"이 아니다.** 예를 들어 고유하지 않은 `(id)`는 기본 키가 대신할 때가 많지만, SQL Server에서는 좁은 인덱스가 클러스터형 인덱스보다 싼
  조회가 있다. 도구가 아니라 사람이 정할 일이라 겹침으로 보인다.
- **`information_schema.STATISTICS`의 열을 서버에 묻는다.** `EXPRESSION`은 MySQL 8.0.13에 생겼고, 데이터 소스는 버전의 셋째 자리를 모른다. TiDB는 8.0.11이라고 답하지만
  그 열이 있다.
- **DDL 잠금을 기다리지 않는다.** `OBJECT_NAME`(SQL Server)과 `pg_get_indexdef`·`pg_get_expr`(PostgreSQL)는 다른 세션이 테이블을 바꾸는 동안 멈춘다. 앞의 것은 카탈로그
  뷰를 `NOLOCK`으로 이어 피하고, 뒤의 것은 식이나 조건이 있는 인덱스에만, 그 테이블이 `ACCESS EXCLUSIVE`로 잠기지 않았을 때만 부른다. 못 읽은 식은 어떤 식과도 같지 않다.
  권한이 없어 가려진 필터 인덱스의 조건(SQL Server, VIEW DEFINITION)도 그렇다.
  그래도 기다리는 것이 둘 있어 3초 뒤 그만둔다(SQL Server): 필터 인덱스의 조건(모르는 조건으로 두고 비교를 이어 감)과 읽기 카운터
  (`sys.dm_db_index_usage_stats`, `unused`만 확인하지 못했다고 답함) ([swing-admin-tools.md](swing-admin-tools.md) "DDL 잠금 뒤의 읽기").
- **MySQL의 쓰기 수를 보이지 않는다.** 서버는 보조 인덱스를 고친 일을 그 인덱스에 세지 않아 늘 0에 가깝다.

## 확인하지 못한 것

- SQL Server 2014 전 판, 메모리 최적화 테이블, 읽기 가능한 보조 복제본.
- `performance_schema`를 켠 MariaDB의 `unused`.
- MySQL 8.0.13 전 판과 TiDB(`EXPRESSION` 열이 있고 없음).
- Oracle의 비트맵 인덱스가 `DBA_INDEX_USAGE`에 적히는지(공유 풀의 계획은 `in_cached_plan`으로 함께 보인다).

## 변경 이력

- 2026-12-27 최초 작성(작업 897, `chromite/task-897-index-comparison`): 비교를 모델 하나로 모으고 `getUnusedIndexes`가 그것을 쓴다. 전에는 기본 키를 "다른 인덱스의
  왼쪽 접두"라고 했고(SQL Server, MySQL), 고유 인덱스·조건·포함 열·정렬·콜레이션이 다른 인덱스와 전문 검색 인덱스를 중복이라고 했으며, 고유 인덱스와 외래 키를 받치는
  인덱스를 안 쓰인다고 했다. PostgreSQL의 왼쪽 접두와 식 인덱스는 찾지 못했다. 회귀 테스트는 실행하지 않았다.
- 2026-12-27 Performance 탭의 목록(작업 898, `chromite/task-898-index-findings`). 권한이 없어 읽지 못한 필터 인덱스의 조건을 "조건 없음"으로 보지 않고, 소문자가 든 이름의 Oracle
  스키마도 읽는다. 회귀 테스트는 실행하지 않았다.
