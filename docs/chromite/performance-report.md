# 성능 보고

## 목적

"서버가 느리다"에서 시작해 무엇을 볼지 한 화면에서 정한다. 지금 막힌 세션이 있는지, 서버가 무엇에 시간을 썼는지를 보이고, 확인하지 못한 것은 비어 있는 목록 대신
이유를 보인다. 읽기 전용이고 서버 설정을 바꾸는 명령이 없다.

## 구조

| 부분 | 자리 |
|---|---|
| DB별 읽기 | `com.seizia.chromite.model.admin.performance`의 `PerformanceDialect`와 `SQLServerPerformanceDialect`, `PostgrePerformanceDialect`, `MySQLPerformanceDialect`(MariaDB 포함), `OraclePerformanceDialect` |
| 결과 | `PerformanceReport`: 제목이 있는 표(`AdminGrid`)의 목록. 첫 표가 요약이고 확인(`PerformanceCheck`)마다 한 줄이다. 화면을 모르므로 다른 곳에도 그대로 쓸 수 있다 |
| 화면 | `PerformancePanel`: Activity Monitor의 여덟 번째 탭(`ActivityMonitorPanel.PERFORMANCE_TAB`). Tools와 Object Explorer 메뉴의 Performance로도 연다 |
| 문구 | 표와 이유는 `PerformanceMessages`(`perf_`), 도구 막대는 `PerformanceViewMessages`(`perfview_`) |

## 확인하는 것

| 확인 | 내용 | 두 번 누르면 |
|---|---|---|
| 막힌 세션 | 지금 잠금을 기다리는 수. Locks 탭과 같은 읽기(`DBAServerLockManager`) | 새로 읽은 Locks 탭 |
| 느린 쿼리 | 합계 시간, 평균 시간, CPU 시간, 읽기, 실행 횟수 가운데 고른 기준으로 25~500개(기본 50) | 문장을 쿼리 창에 연다. 실행하지 않는다 |

요약의 결과는 "없음", "n개 찾음"(느린 쿼리는 "n개 표시"), "확인하지 못함" 가운데 하나다. 언제부터 센 값인지와 빠진 것을 늘 함께 적는다.

### 느린 쿼리의 원천

| 서버 | 원천 | 필요한 권한 | 센 기간의 시작 | 확인하지 못하는 경우 |
|---|---|---|---|---|
| SQL Server | 계획 캐시 `sys.dm_exec_query_stats` | VIEW SERVER STATE(2022부터 VIEW SERVER PERFORMANCE STATE) | 서버를 켠 때. 캐시에서 나간 문장은 빠진다 | 권한이 없으면 Query Store로 |
| SQL Server 2016+ | 고른 데이터베이스의 Query Store, 지난 24시간 | VIEW DATABASE STATE(2022부터 VIEW DATABASE PERFORMANCE STATE) | 읽은 첫 구간의 시작 | Query Store가 꺼짐·오류, 권한 없음 |
| PostgreSQL 9.6+ | 확장 `pg_stat_statements` | 다른 사용자의 글은 pg_read_all_stats | 통계를 지운 때(확장 1.9부터, 그 전은 "알 수 없음") | 확장이 없음, 서버가 켜질 때 올리지 않음, `track`이 none |
| MySQL·MariaDB | `performance_schema`의 문장 요약 | `performance_schema`의 SELECT | 남은 문장을 처음 센 때 | `performance_schema`가 꺼짐(MariaDB 기본값), `statements_digest`가 꺼짐 |
| Oracle 10g+ | `V$SQLAREA`, `V$SQLSTATS` | SELECT_CATALOG_ROLE | 인스턴스를 켠 때. 공유 풀에서 나간 문장과 SYS의 문장은 빠진다 | 권한 없음 |

Oracle의 AWR, ASH, SQL Monitor(`DBA_HIST_*`, `V$ACTIVE_SESSION_HISTORY`, `V$SQL_MONITOR`)는 Diagnostics·Tuning Pack이 필요해 읽지 않는다. Azure SQL Database와 다른
PostgreSQL 계열은 지원하지 않는다고 알린다.

## 설계 결정과 이유

- **계획 캐시가 먼저다.** 서버 전체를 보이고 켜 둘 것이 없다. 로그인에 서버 권한이 없을 때만 저절로 Query Store로 가고, 그랬다고 적는다. 도구 막대에서 직접 고르면
  다른 원천으로 넘어가지 않는다.
- **실행 시간과 잠금 대기를 나눈다.** 다른 세션을 기다린 `UPDATE`가 "가장 느린 쿼리"로 보이면 문장을 고치려 하게 된다. MySQL·MariaDB, Oracle, Query Store(2017+)는 잠금
  대기를 따로 센다. 계획 캐시는 까닭을 나누지 않아 "대기"(합계 − CPU)로, PostgreSQL은 나눌 수 없어 설명으로 알린다.
- **값만 다른 문장은 한 줄이다.** SQL Server는 `query_hash`, Oracle은 `FORCE_MATCHING_SIGNATURE`로 묶는다(다른 서버는 스스로 묶는다). 데이터베이스 여러 곳에서 실행한 같은
  문장도 SQL Server에서는 한 줄이고, 시간이 가장 많이 든 것의 글과 데이터베이스를 보인다.
- **보고가 보낸 질의는 뺀다.** 문장에 든 통계 뷰의 이름으로 가린다. 같은 뷰를 읽는 사용자의 문장도 함께 빠진다.
- **MySQL은 서버가 남긴 실제 문장을 연다.** 표의 글은 값이 `?`라 실행할 수 없다. 서버가 뒤를 자른 문장(`performance_schema_max_sql_text_length`, `...`로 끝남)은 열지 않고 값이
  `?`인 글을 연다. `--` 주석 가운데서 잘리면 WHERE가 없는 문장이 오류 없이 실행된다.
- **문장은 그 데이터베이스의 쿼리 창에 연다.** 창의 세션이 그곳을 쓰고, 이미 있는 세션은 옮기지 않는다.
- **질의마다 10초에 끊는다.** 자동 새로 고침이 없고, 중지 단추가 도는 질의를 멈춘다. 막힌 세션 읽기는 Locks 탭의 것이라 이 한도가 없다.
- **사용자의 트랜잭션을 남기지도 끝내지도 않는다.** 연결이 "단일 연결"이면 다른 탭과 같은 규칙으로 읽는다([swing-admin-tools.md](swing-admin-tools.md) "단일 연결의 읽기").
  확인마다 저장점이 따로 있어, PostgreSQL의 트랜잭션 안에서 `pg_stat_statements`를 읽지 못해도 나머지 확인과 사용자의 트랜잭션은 그대로다.

## 확인하지 못한 것

- `pg_stat_statements`를 서버가 올린 PostgreSQL. 확장이 없을 때와 올리지 않았을 때는 실제로 보았고, 목록은 같은 열을 가진 표로만 확인했다.
- `performance_schema`를 켠 MariaDB, `statements_digest`를 끈 MySQL.
- SQL Server 2022가 아닌 판, 읽기 전용·오류 상태의 Query Store, Oracle RAC(인스턴스 하나의 문장만 읽는다).

## 변경 이력

- 2026-12-27 최초 작성: 요약, 막힌 세션, 느린 쿼리(작업 898, `chromite/task-898-performance-tab`). 회귀 테스트는 실행하지 않았다(영향받을 수 있는 기능: Activity Monitor의
  다른 탭. `AdminConnection.run`이 작업을 돌려준다).
- 2026-12-27 "단일 연결"의 수동 커밋에서도 읽음(작업 924, `chromite/task-924-monitor-leaves-transaction`). 회귀 테스트는 실행하지 않았다.
