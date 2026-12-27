# 성능 보고

## 목적

"서버가 느리다"에서 시작해 무엇을 볼지 한 화면에서 정한다. 지금 막힌 세션이 있는지, 서버가 무엇에 시간을 썼는지를 보이고, 확인하지 못한 것은 비어 있는 목록 대신
이유를 보인다. 읽기 전용이고 서버 설정을 바꾸는 명령이 없다.

## 구조

| 부분 | 자리 |
|---|---|
| DB별 읽기 | `com.seizia.chromite.model.admin.performance`의 `PerformanceDialect`와 `SQLServerPerformanceDialect`, `PostgrePerformanceDialect`, `MySQLPerformanceDialect`(MariaDB 포함), `OraclePerformanceDialect` |
| 인덱스 목록 | `IndexFindings`: 네 서버가 함께 쓴다. 판단은 `IndexComparison`이 한다([index-advice.md](index-advice.md)) |
| 결과 | `PerformanceReport`: 제목이 있는 표(`AdminGrid`)의 목록. 첫 표가 요약이고 확인(`PerformanceCheck`)마다 한 줄이다. 화면을 모르므로 다른 곳에도 그대로 쓸 수 있다 |
| Agent | 도구 `getPerformanceReport`(`PerformanceReportTool`): 같은 보고를 JSON으로 옮긴다. 아래 "Agent" |
| 화면 | `PerformancePanel`: Activity Monitor의 여덟 번째 탭(`ActivityMonitorPanel.PERFORMANCE_TAB`). Tools와 Object Explorer 메뉴의 Performance로도 연다 |
| 문구 | 표와 이유는 `PerformanceMessages`(`perf_`), 도구 막대는 `PerformanceViewMessages`(`perfview_`) |

## 확인하는 것

| 확인 | 내용 | 두 번 누르면 |
|---|---|---|
| 막힌 세션 | 지금 잠금을 기다리는 수. Locks 탭과 같은 읽기(`DBAServerLockManager`) | 새로 읽은 Locks 탭 |
| 느린 쿼리 | 합계 시간, 평균 시간, CPU 시간, 읽기, 실행 횟수 가운데 고른 기준으로 25~500개(기본 50) | 문장을 쿼리 창에 연다. 실행하지 않는다 |
| 제안 인덱스(SQL Server) | 최적화기가 있었으면 썼을 인덱스와, 같은 열로 시작하는 기존 인덱스 | `CREATE INDEX` 스크립트를 쿼리 창에 연다. 실행하지 않는다 |
| 중복 인덱스 | 다른 인덱스가 대신할 수 있는 것("필요 없음")과, 겹치지만 다른 것("다름: …") | – (두 인덱스의 정의를 아래에 보인다) |
| 안 쓰는 인덱스 | 읽기 카운터가 0인 것, 큰 것부터 | – |
| 전체 읽기(PostgreSQL, MySQL·MariaDB, Oracle) | 10,000행이 넘는 테이블을 인덱스 없이 읽은 일 | Oracle: 그 테이블에서 가장 많이 읽은 문장을 쿼리 창에 연다 |

요약의 결과는 "없음", "n개 찾음"(느린 쿼리는 "n개 표시"), "확인하지 못함" 가운데 하나다. 언제부터 센 값인지와 빠진 것을 늘 함께 적는다. 목록은 고른 행 수만
보이고 요약은 전부 센다.

인덱스와 전체 읽기는 한 곳만 본다: SQL Server와 MySQL·MariaDB는 고른 데이터베이스, Oracle은 고른 스키마, PostgreSQL은 연결한 데이터베이스. 처음에는 세션의 것이고,
그것이 시스템 데이터베이스면(SQL Server, MySQL·MariaDB) 첫 번째 사용자 데이터베이스다. 세션은 옮기지 않는다.

### 느린 쿼리의 원천

| 서버 | 원천 | 필요한 권한 | 센 기간의 시작 | 확인하지 못하는 경우 |
|---|---|---|---|---|
| SQL Server | 계획 캐시 `sys.dm_exec_query_stats` | VIEW SERVER STATE(2022부터 VIEW SERVER PERFORMANCE STATE) | 서버를 켠 때. 캐시에서 나간 문장은 빠진다 | 권한이 없으면 Query Store로 |
| SQL Server 2016+ | 고른 데이터베이스의 Query Store, 지난 24시간 | VIEW DATABASE STATE(2022부터 VIEW DATABASE PERFORMANCE STATE) | 읽은 첫 구간의 시작 | Query Store가 꺼짐·오류, 권한 없음 |
| PostgreSQL 9.6+ | 확장 `pg_stat_statements` | 다른 사용자의 글은 pg_read_all_stats | 통계를 지운 때(확장 1.9부터, 그 전은 "알 수 없음") | 확장이 없음, 서버가 켜질 때 올리지 않음, `track`이 none |
| MySQL·MariaDB | `performance_schema`의 문장 요약 | `performance_schema`의 SELECT | 남은 문장을 처음 센 때 | `performance_schema`가 꺼짐(MariaDB 기본값), `global_instrumentation`이나 `statements_digest`가 꺼짐. 문장 계측 일부가 꺼졌거나 시간을 재지 않으면 몇 종류인지 적는다 |
| Oracle 10g+ | `V$SQLAREA`, `V$SQLSTATS` | SELECT_CATALOG_ROLE | 인스턴스를 켠 때. 공유 풀에서 나간 문장과 SYS의 문장은 빠진다 | 권한 없음 |

### 인덱스와 전체 읽기의 원천

무엇이 중복이고 안 쓰이는지는 [index-advice.md](index-advice.md)의 규칙이다. 중복은 카탈로그만 읽으므로 카운터가 꺼져 있어도 확인한다.

| 서버 | 원천 | 센 기간의 시작 | 확인하지 못하는 경우 |
|---|---|---|---|
| SQL Server | `sys.dm_db_missing_index_*`, `sys.dm_db_index_usage_stats`(VIEW SERVER STATE, 2022부터 VIEW SERVER PERFORMANCE STATE) | 서버를 켠 때 | 권한 없음 |
| PostgreSQL | `pg_stat_user_indexes`, `pg_stat_user_tables` | 통계를 지운 때. 지운 적이 없으면 "알 수 없음" | `track_counts`가 꺼짐 |
| MySQL·MariaDB | `performance_schema.table_io_waits_summary_by_index_usage` | 서버를 켠 때 | `performance_schema`, `global_instrumentation`, `wait/io/table/sql/handler` 가운데 하나가 꺼짐, `setup_objects`가 그 데이터베이스를 뺌 |
| Oracle | 안 쓰임: `DBA_INDEX_USAGE`(12.2+), `V$SQL_PLAN`. 전체 읽기: `V$SQL_PLAN`, `V$SQL`(SELECT_CATALOG_ROLE) | 안 쓰임은 "알 수 없음", 전체 읽기는 인스턴스를 켠 때 | 12.2 전, 사용 추적이 꺼짐, 권한 없음 |

- MySQL·MariaDB의 전체 읽기는 횟수가 아니라 읽은 행 수다. 서버가 횟수를 세지 않는다. 행 수를 볼 수 없는 테이블(권한 없음)은 빠진다.
- Oracle의 전체 읽기는 거르는 조건이 있는 것만이다. 조건이 없으면 인덱스가 도울 일이 없다. 통계가 없어 행 수를 모르는 테이블도 싣는다.
- 공유 풀의 계획이 쓰는 Oracle 인덱스는 카운터가 0이어도 안 쓰는 인덱스에서 뺀다. 카운터는 표본이고 15분마다 적힌다.

Oracle의 AWR, ASH, SQL Monitor(`DBA_HIST_*`, `V$ACTIVE_SESSION_HISTORY`, `V$SQL_MONITOR`)는 Diagnostics·Tuning Pack이 필요해 읽지 않는다. Azure SQL Database와 다른
PostgreSQL 계열은 지원하지 않는다고 알린다.

## Agent

채팅의 "성능 점검"과 MCP의 프롬프트 `performance-check`는 이 보고에서 시작해, 막힌 세션과 가장 느린 문장의 계획을 더 읽고 할 일을 순위로 답한다([ai-agent.md](ai-agent.md)
"시나리오 플레이북" 7).

- 도구는 탭과 같은 `PerformanceDialect`를 부른다. 원천을 고르는 규칙, 판단, 열 이름, 이유의 글이 같아 답을 화면에서 찾을 수 있다.
- **서버가 모아 둔 문장의 값은 가려서 보낸다**(ai-agent.md "서버가 모아 둔 문장의 값 가리기"). 탭은 전체를 보인다. 어느 열이 그런 글인지는 `PerformanceReport.holdsRecordedSql`이 정한다.
- 인덱스는 `CREATE INDEX`를 보여 주거나 쿼리 창에 열기만 한다. 지우는 스크립트는 만들지 않는다.
- 읽지 못하는 데이터베이스를 고르면 다른 것을 대신 읽지 않고, 고를 수 있는 이름을 적은 오류를 준다.

## 설계 결정과 이유

- **계획 캐시가 먼저다.** 서버 전체를 보이고 켜 둘 것이 없다. 로그인에 서버 권한이 없을 때만 저절로 Query Store로 가고, 그랬다고 적는다. 도구 막대에서 직접 고르면
  다른 원천으로 넘어가지 않는다.
- **실행 시간과 잠금 대기를 나눈다.** 다른 세션을 기다린 `UPDATE`가 "가장 느린 쿼리"로 보이면 문장을 고치려 하게 된다. MySQL 8.0.28+, Oracle, Query Store(2017+)는
  잠금 대기를 따로 센다. 계획 캐시는 까닭을 나누지 않아 "대기"(합계 − CPU)로, PostgreSQL과 MariaDB, 8.0.28 전 MySQL은 나눌 수 없어 "시간에 잠금 대기가 들어
  있습니다."로 알린다.
- **MariaDB에는 "잠금 대기" 열이 없다.** `SUM_LOCK_TIME`은 테이블을 잠글 때 정해져, 그 뒤 InnoDB의 행 잠금을 기다린 시간이 들지 않는다(아래 표). 0에 가까운 값은
  "기다리지 않았다"로 읽힌다. 문장별로 셀 다른 원천도 없다. 까닭은 "MariaDB의 행 잠금 대기"에 있다. 8.0.28 전 MySQL도 소스가 같은 방식이라 같이 다룬다
  (`MySQLDataSource.countsRowLockWaits`).
- **값만 다른 문장은 한 줄이다.** SQL Server는 `query_hash`, Oracle은 `FORCE_MATCHING_SIGNATURE`로 묶는다(다른 서버는 스스로 묶는다). 데이터베이스 여러 곳에서 실행한 같은
  문장도 SQL Server에서는 한 줄이고, 시간이 가장 많이 든 것의 글과 데이터베이스를 보인다.
- **보고가 보낸 질의는 뺀다.** 문장에 든 시스템 뷰의 이름으로 가린다(`getOwnMarks`). 같은 모양으로 그 뷰를 읽는 사용자의 문장도 함께 빠진다. MySQL·MariaDB의 이 보고만
  쓰는 질의에는 별칭 `chromite_report`를 붙여 그것으로 가린다. 서버가 값을 지운 글에는 주석이 남지 않고 별칭은 남는다. 별칭을 붙일 수 없거나 앱의 다른 곳도 보내는
  작은 문장(`SHOW GLOBAL STATUS LIKE ?`, `SELECT SCHEMA ( )`, `SELECT CONNECTION_ID ( )`, `INNODB_TRX`와 `COLUMNS` 읽기)은 목록에 남는다. 글이 사용자의 것과 같아,
  가리면 사용자의 문장이 사라진다.
- **문장 앞의 매개 변수 목록은 열에 보이지 않는다.** Query Store는 `(@P0 int,@P1 nvarchar(4000))SELECT …`처럼 적어 좁은 열에 매개 변수만 보인다. 괄호와 따옴표를
  세어 목록의 끝을 찾고, 상세와 쿼리 창에는 글 전체를 둔다.
- **제안 인덱스에 기존 인덱스를 함께 보인다.** 서버는 있는 인덱스와 비교하지 않고 제안하고, 제안끼리도 겹친다. 기존 인덱스에 열 하나를 더하면 되는 일이 많다.
  스크립트에도 비슷한 인덱스의 정의를 줄 주석으로 적는다. 이름과 조건의 줄 바꿈은 공백으로 바꾼다. 그대로 두면 주석 다음 줄이 문장이 된다.
- **중복의 수에는 "필요 없음"만 센다.** 겹치지만 다른 짝은 목록 뒤에 다른 점과 함께 싣고 몇 개인지 설명에 적는다.
- **지우는 스크립트는 없다.** 이유는 [index-advice.md](index-advice.md)에 있다.
- **이 로그인이 볼 수 있는 인덱스의 수를 적는다.** 카탈로그는 권한이 없는 테이블을 오류 없이 숨긴다. "없음"과 "볼 수 있는 것이 없음"을 가르는 것이 이 수다.
- **MySQL은 서버가 남긴 실제 문장을 연다.** 표의 글은 값이 `?`라 실행할 수 없다. 서버가 뒤를 자른 문장(`performance_schema_max_sql_text_length`, `...`로 끝남)은 열지 않고 값이
  `?`인 글을 연다. `--` 주석 가운데서 잘리면 WHERE가 없는 문장이 오류 없이 실행된다.
- **문장은 그 데이터베이스의 쿼리 창에 연다.** 창의 세션이 그곳을 쓰고, 이미 있는 세션은 옮기지 않는다.
- **질의마다 10초에 끊는다.** 인덱스의 정의는 한 번 읽어 목록들이 함께 쓴다. 자동 새로 고침이 없고, 중지 단추가 도는 질의를 멈춘다. 막힌 세션 읽기는 Locks 탭의 것이라 이 한도가 없다.
- **사용자의 트랜잭션을 남기지도 끝내지도 않는다.** 연결이 "단일 연결"이면 다른 탭과 같은 규칙으로 읽는다([swing-admin-tools.md](swing-admin-tools.md) "단일 연결의 읽기").
  확인마다 저장점이 따로 있어, PostgreSQL의 트랜잭션 안에서 `pg_stat_statements`를 읽지 못해도 나머지 확인과 사용자의 트랜잭션은 그대로다.

## MariaDB의 행 잠금 대기

한 세션이 잠근 것을 다른 세션이 3초 기다리게 하고 문장 요약(`events_statements_summary_by_digest`)을 읽은 값(ms):

| 기다린 것 | MariaDB 11.8 합계 | MariaDB 11.8 `SUM_LOCK_TIME` | MySQL 8.4 합계 | MySQL 8.4 `SUM_LOCK_TIME` |
|---|---|---|---|---|
| 행 잠금(`UPDATE`) | 3002.4 | 0.3 | 2921.1 | 2919.9 |
| 메타데이터 잠금(`ALTER TABLE`) | 2985.9 | 2979.6 | 2944.2 | 0.0 |

그래서 MySQL의 목록에는 "잠금 대기에는 메타데이터 잠금을 기다린 시간이 들지 않습니다."를 적는다. MySQL에서 기다린 문장이 프로시저 안에 있으면 `CALL`의 `SUM_LOCK_TIME`도 0이고,
안의 문장에만 들어간다.

MariaDB에서 살펴본 다른 원천:

| 원천 | 쓰지 못하는 까닭 |
|---|---|
| `events_statements_current`·`_history`의 `LOCK_TIME` | 요약과 같은 값이고, 소비자가 기본으로 꺼져 있다 |
| `events_waits_*` | InnoDB의 행 잠금을 기다리는 일을 재는 계측이 없다 |
| `information_schema.INNODB_TRX`, `sys.innodb_lock_waits` | 지금 기다리는 것만 있다. 끝난 대기는 남지 않는다(막힌 세션 목록이 이것을 읽는다) |
| `Innodb_row_lock_time` | 값은 맞지만 서버 전체의 합이고, 세션 상태로 물어도 같은 값이다 |
| 느린 쿼리 로그의 `Lock_time` | 행 잠금이 들어가는 유일한 값이지만 로그가 기본으로 꺼져 있고 파일에 적힌다. 기다린 시간은 `long_query_time`에서 빠져, 기다리기만 한 문장은 적히지 않는다 |
| `userstat`의 통계 | 문장별이 아니고, 잠금을 기다린 시간의 열이 없다 |

## 확인하지 못한 것

- 8.0.28 전 MySQL의 잠금 대기: 시험 서버가 없어 MySQL 5.7.44와 8.0.27의 공개된 소스로 정했다. MariaDB는 11.8에서 쟀고 10.6, 10.11, 11.4, 12.1은 소스로 같음을 보았다.

- 소비자·계측을 끈 MySQL과 MariaDB(조건을 뒤집은 질의로만 보았다), `pg_stat_statements` 1.11이 아닌 판.
- Oracle 12.2 전 판, 소문자가 든 이름의 Oracle 스키마.
- SQL Server 2022가 아닌 판, 읽기 전용·오류 상태의 Query Store, Oracle RAC(인스턴스 하나의 문장만 읽는다).

## 변경 이력

- 2026-12-27 최초 작성: 요약, 막힌 세션, 느린 쿼리(작업 898, `chromite/task-898-performance-tab`). 회귀 테스트는 실행하지 않았다(영향받을 수 있는 기능: Activity Monitor의
  다른 탭. `AdminConnection.run`이 작업을 돌려준다).
- 2026-12-27 "단일 연결"의 수동 커밋에서도 읽음(작업 924, `chromite/task-924-monitor-leaves-transaction`). 회귀 테스트는 실행하지 않았다.
- 2026-12-27 제안·중복·안 쓰는 인덱스와 전체 읽기, 데이터베이스·스키마 고르기, 문장 열에서 매개 변수 목록을 뺌(작업 898, `chromite/task-898-index-findings`). 회귀 테스트는
  실행하지 않았다(영향받을 수 있는 기능: `OracleIndexCatalog`와 `SQLServerIndexCatalog`를 함께 쓰는 Agent의 `getUnusedIndexes`).
- 2026-12-27 Agent가 같은 보고를 읽음: 도구 `getPerformanceReport`, "성능 점검"(작업 899, `chromite/task-899-agent-performance`). 회귀 테스트는 실행하지 않았다.
- 2026-12-27 MariaDB와 8.0.28 전 MySQL에서 "잠금 대기" 열을 빼고 시간에 들어 있다고 적음, MySQL·MariaDB에서 보고가 보낸 작은 질의를 목록에서 뺌(작업 938,
  `chromite/task-938-mariadb-lock-wait`). 회귀 테스트는 실행하지 않았다(영향받을 수 있는 기능: Agent의 `getTopQueries`·`getRoutineStats`, MySQL 8.0의 뷰 관리자).
- 2026-12-27 MySQL·MariaDB에서 꺼진 문장 계측을 적고, `setup_objects`가 뺀 데이터베이스는 확인하지 못했다고 함(작업 940, `chromite/task-940-mariadb-routine-zeros`,
  [ai-agent.md](ai-agent.md) "꺼진 소비자·계측과 0"). 회귀 테스트는 실행하지 않았다(영향받을 수 있는 기능: MySQL·MariaDB의 느린 쿼리·안 쓰는 인덱스·전체 읽기).
- 2026-12-27 `setup_objects`가 뺀 데이터베이스를 "꺼져 있다"가 아니라 빠져 있다고 적음(작업 943, `chromite/task-943-session-zeros`). 회귀 테스트는 실행하지 않았다.
