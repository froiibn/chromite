# 서버 알림

## 목적

연결해 둔 서버에 문제가 생겨도 Activity Monitor를 열어 보지 않으면 알 수 없다(로드맵 11번). Chromite가 켜져 있고 그 서버에 연결되어 있는 동안 서버를
가끔 확인해, 문제가 있으면 알림으로 알리고 이미 있는 화면으로 이끈다.

- 모든 알림은 연결 유형의 옵션이고 **기본은 꺼짐**이다. 꺼져 있으면 아무 세션도 열지 않고 서버에 아무것도 묻지 않는다.
- 알림은 알리기만 한다. 세션이나 트랜잭션을 끝내지 않는다.
- 새 감시 화면은 만들지 않는다. 자세한 것은 Activity Monitor에 있다.

알림: 차단된 세션, 오래 열린 트랜잭션, 세션 수 한도, 디스크 공간([roadmap-post-1.0.md](roadmap-post-1.0.md) 11번).

## 구조

| 무엇 | 번들 | 클래스 |
|---|---|---|
| 옵션 값 | `com.seizia.chromite.model` | `DBPConnectionType`(`alertBlockedSessions`, `blockedSessionsSeconds`, `alertLongTransactions`, `longTransactionsMinutes`, `alertSessionLimit`, `sessionLimitPercent`, `alertDiskSpace`, `diskSpacePercent`) |
| 옵션 저장 | `com.seizia.chromite.registry` | `DataSourceProviderRegistry`(모델과 같은 이름), `DataSourceSerializerModern`(`alert-blocked-sessions`, `blocked-sessions-seconds`, `alert-long-transactions`, `long-transactions-minutes`, `alert-session-limit`, `session-limit-percent`, `alert-disk-space`, `disk-space-percent`) |
| 부르는 곳 | `com.seizia.chromite.model` | `DataSourceMonitorJob`(3초마다) → 서비스 `DBServiceServerAlerts` |
| 연결마다의 감시: 알림 세션, 시간 제한, 실패, 쉼 | `com.seizia.chromite.model.admin` | `alerts.ServerAlertsService`, `alerts.ServerAlertWatch` |
| 확인 하나의 틀(자기 간격을 가짐) | `com.seizia.chromite.model.admin` | `alerts.ServerAlertCheck` |
| 차단된 세션: 언제 알리는가 / 서버에서 읽기 | `com.seizia.chromite.model.admin` | `alerts.BlockedSessionsCheck` / `alerts.BlockedSessionsReader` |
| 오래 열린 트랜잭션: 언제 알리는가 / 서버에서 읽기 | `com.seizia.chromite.model.admin` | `alerts.LongTransactionsCheck` / `alerts.LongTransactionsReader` |
| 세션 수 한도: 언제 알리는가 / 서버에서 읽기 | `com.seizia.chromite.model.admin` | `alerts.SessionLimitCheck` / `alerts.SessionLimitReader` |
| 디스크 공간: 언제 알리는가 / 서버에서 읽기 | `com.seizia.chromite.model.admin` | `alerts.DiskSpaceCheck` / `alerts.DiskSpaceReader` |
| 화면이 구현하는 서비스 | `com.seizia.chromite.model.admin` | `alerts.UIServiceServerAlerts` |
| 알림 창 | `com.seizia.chromite.ui.swing` | `SwingServerAlertsService`, 문구 `ServerAlertMessages` |
| 옵션 화면 | `com.seizia.chromite.ui.swing` | `ConnectionTypesPage`(연결 절) |

두 서비스는 `com.seizia.chromite.service` 확장으로 등록한다. 화면 서비스가 없는 제품에서는 서버를 확인하지 않는다.

## 알림 세션

확인은 Chromite가 따로 여는 세션 하나에서 한다. 쿼리 창의 세션은 쓰지도 바꾸지도 않는다. 서버에는 다른 도구처럼 프로그램 이름이
"Chromite … - Alerts"로 보인다.

- **언제 여는가**: 옵션이 켜져 있고, 연결되어 있고, 이 DB에서 할 확인이 있을 때 한 번. 알림 때문에 연결하지 않는다. 단일 연결 모드와 내장 DB에서는 열지
  않는다(세션을 하나 더 열 수 없거나 다른 세션이 없다).
- **여는 동안**: 새 쿼리 창과 같은 길과 같은 연결 시간 제한을 쓴다. 여는 동안 그 인스턴스의 잠금을 쥐는 것도 같다. 그래서 바로 그때 새 창을 여는 사용자는
  길어야 연결 하나를 여는 시간만큼 기다린다. 연결마다 한 번이다.
- **트랜잭션**: 확인할 때마다 자동 커밋을 먼저 맞춘다. 트랜잭션을 열어 두지 않는다.
- **세션을 잃으면 쉰다**: 연결을 잃은 것으로 보이는 동안 다시 열지 않는다. 그 연결에 전에 없던 세션이 생기면, 곧 다른 누가 방금 서버에 닿았으면 다시 연다.
  알아내려고 서버에 묻지 않는다. 30초 뒤에도 쉬고 있으면 한 번 알린다.
- **복구를 부르지 않는다**: 보통 문장이 연결 오류로 실패하면 `DBExecUtils`의 복구가 그 연결의 모든 세션을 확인하고 다시 연다. 알림 때문에 사용자의
  세션이 다시 열리면 안 되므로 확인은 `DBExecUtils.executeWithoutRecovery` 안에서 돈다. 이 메서드는 이 세션만 쓴다.
- **느린 서버**: 연결마다 한 번에 하나만 돈다. 앞의 것이 끝나지 않았으면 건너뛴다. 5초가 넘은 문장은 취소한다. 실패하면 다음 확인까지의 시간을 두 배씩
  늘리고(최대 10분), 세 번 이어서 실패하면 한 번 알린다. 60초 동안 답이 없어도 알린다.
- **사용자 세션이 아니다**: 연결을 끊을 때의 물음, 열린 트랜잭션 목록, 종료 물음은 열린 트랜잭션이 있는 세션을 보므로 이 세션은 들어가지 않는다.

### 유휴 연결 닫기

"유휴 연결 닫기"는 연결의 어떤 세션이든 마지막으로 쓴 때를 본다. 알림 세션은 여기서 뺀다(`DataSourceMonitorJob`). 넣으면 15초마다 쓰는 세션 때문에 유휴
연결이 닫히지 않는다. 연결 유지(keep-alive)도 이 세션에는 보내지 않는다.

## 차단된 세션

옵션: Options > Connection Types > 연결 절의 "세션이 차단되면 알림"과 "차단 시간"(기본 30초, 최소 10초).

15초마다 서버 전체에서 다른 세션의 잠금을 기다리는 세션의 번호와 기다린 시간만 읽는다(가벼운 문장 하나). 차단 시간을 넘긴 것이 있을 때만 잠금 탭과 같은
문장으로 사슬을 읽는다. 그래서 알림과 잠금 탭이 같은 것을 말한다.

| DB | 기다리는 세션 | 권한 |
|---|---|---|
| SQL Server(Azure SQL Database 등은 제외) | `sys.dm_exec_requests`의 `LCK_M_*` | `VIEW SERVER STATE` |
| PostgreSQL 9.6 이상 | `pg_locks`의 받지 못한 잠금. 14부터 `waitstart`, 그 전은 Chromite가 처음 본 때부터 셈 | 없음 |
| Oracle 11g 이상 | `V$SESSION`(RAC는 `GV$SESSION`)의 `enq:%`, `library cache%` | `SELECT_CATALOG_ROLE` |
| MySQL, MariaDB | `information_schema.INNODB_TRX`(행 잠금만) | `PROCESS`와 `sys`, `performance_schema` 읽기 |

Oracle은 Diagnostics Pack이나 Tuning Pack이 필요한 뷰를 읽지 않는다. 표에 없는 DB에서는 옵션이 아무 일도 하지 않는다.

### 알리는 때

- 막는 세션마다가 아니라 연결마다 알림 하나다. 가장 많이 막는 세션을 말하고 나머지는 수로 적는다.
- 새로 막는 세션이 나타나면 알린다. 앞 확인의 사슬에 있던 세션이 이어서 막으면 같은 일이라 떠 있는 알림의 글만 바꾼다.
  기다리는 세션이 두 배로 늘었을 때도 글을 바꾼다. 세션 수는 그 뒤에서 기다리는 모든 세션이다(차단 시간을 아직 넘기지 않은 것도).
- 사용자가 닫은 알림은 문제가 남아 있으면 10분 뒤에 다시 알린다. 떠 있는 동안은 다시 알리지 않는다.
- 두 번 이어서 막힌 세션이 없으면 끝난 것이다. 알림이 떠 있었으면 그 알림을 닫고 풀렸다는 짧은 알림을 띄운다. 사용자가 이미 닫았으면 아무것도 띄우지 않는다.
- 같은 서버의 연결이 여럿이면 하나만 알린다. 서버는 연결 설정의 주소와 포트로 견준다. SSH 터널 같은 네트워크 처리기를 쓰는 연결은 주소로 서버를 알 수 없어
  견주지 않는다.
- 단추는 하나다. "잠금 보기"는 잠금 탭을 새로 읽어 연다. 막는 것이 이 Chromite의 쿼리 창이고 트랜잭션이 열려 있으면 "쿼리 창으로 이동"이다.
- 알림에는 문장의 글을 넣지 않는다.

## 오래 열린 트랜잭션

옵션: Options > Connection Types > 연결 절의 "다른 세션의 트랜잭션이 오래 열려 있으면 알림"과 "열려 있는 시간"(기본 30분, 최소 1분).

1분마다 서버 전체에서 이 시간을 넘긴 트랜잭션의 세션, 로그인, 시작 시각만 읽는다. 경과 시간은 서버가 센다.

| DB | 트랜잭션 | 권한 |
|---|---|---|
| SQL Server(Azure SQL Database 등은 제외) | `sys.dm_tran_session_transactions`와 `sys.dm_tran_database_transactions`. 데이터를 바꾼 것만, 처음 바꾼 때부터 셈(`#임시 테이블`도 듦) | `VIEW SERVER STATE`(2022는 `VIEW SERVER PERFORMANCE STATE`로도 됨) |
| PostgreSQL 10 이상 | `pg_stat_activity.xact_start`(클라이언트 세션만). 조회만 한 것도 VACUUM을 막으므로 봄 | `pg_read_all_stats` |
| Oracle 11g 이상 | `V$TRANSACTION.START_DATE`(RAC는 `GV$TRANSACTION`) | `SELECT_CATALOG_ROLE` |
| MySQL, MariaDB | `information_schema.INNODB_TRX.trx_started`(복제 스레드 제외). 조회만 한 것도 봄 | `PROCESS` |

MySQL과 MariaDB의 `trx_started`는 서버 운영 체제의 시간대로, `NOW()`는 세션의 `time_zone`으로 나온다. 둘이 다르면 `NOW()`로 뺀 값이 시간대만큼 틀리므로
`CONVERT_TZ(UTC_TIMESTAMP(), '+00:00', 'SYSTEM')`으로 뺀다. 차단된 세션의 `trx_wait_started`도 같다([swing-admin-tools.md](swing-admin-tools.md) "MySQL·MariaDB의 대기 시간").

### 알리는 때

- 트랜잭션마다 한 번만 알린다. 오래 도는 배치 작업은 잘못이 아니므로 다시 알리지 않는다. 다시 연결하면 처음부터 본다.
- 연결마다 알림 하나다. 새로 시간을 넘긴 트랜잭션을 말하고 나머지는 수로 적는다. 말한 트랜잭션이 끝나면 아직 열려 있는 다른 것으로 바꾸고, 없으면 말없이
  닫는다.
- 이 Chromite의 세션은 뺀다. 자기 트랜잭션은 유휴 트랜잭션 알림이 다룬다. Oracle RAC에서는 세션 번호가 인스턴스마다 겹쳐 자기 세션을 가려내지 못하므로
  빼지 않는다.
- 같은 서버의 연결이 여럿이면 하나만 알린다(견주는 방법은 차단된 세션과 같다).
- 단추 "프로세스 보기"는 Activity Monitor의 프로세스 탭을 새로 읽어 연다. 트랜잭션을 열어 둔 세션은 대개 쉬고 있는데 Oracle은 처음에 쉬는 세션을 숨기므로,
  쉬는 세션이 보이게 필터를 바꾸어 읽는다. 저장된 필터 값은 바꾸지 않는다.

## 세션 수 한도

옵션: Options > Connection Types > 연결 절의 "서버의 세션이 한도에 가까우면 알림"과 "한도의 비율"(기본 90%, 10~100%).

한도가 차면 아무도 새로 연결하지 못한다. 1분마다 쓰고 있는 수와 한도만 읽는다. 서버가 자기나 관리자를 위해 잡아 둔 자리는 한도에서 빼서, 보통 로그인이 쓸 수 있는
수를 말한다.

| DB | 쓰고 있는 수 | 한도 | 권한 |
|---|---|---|---|
| PostgreSQL 10 이상 | `pg_stat_activity`의 클라이언트 세션 | `max_connections` − `superuser_reserved_connections` − `reserved_connections`(16부터) | 없음 |
| Oracle 11g 이상 | `V$PROCESS`에서 백그라운드를 뺀 수와 `V$SESSION`의 사용자 세션 | `processes` − 백그라운드, `sessions`. 더 찬 쪽을 말함 | `SELECT_CATALOG_ROLE` |
| MySQL, MariaDB | `Threads_connected` | `max_connections` | 없음 |

- **PostgreSQL**: 다른 세션을 볼 권한이 없는 로그인에게는 `backend_type`이 비어 보인다. 그때는 데이터베이스와 사용자가 있는 세션을 센다. 병렬 작업이 잠깐
  섞일 수 있다.
- **Oracle**: `processes`는 인스턴스 전체의 한도인데 PDB에서는 다른 컨테이너의 프로세스가 보이지 않는다. 그래서 PDB에 연결하면 실제보다 적게 셀 수 있다(시험
  서버에서 100개 중 7개). 많게 세지는 않으므로 잘못 알리지는 않는다. `sessions`는 PDB마다 정할 수 있고 그 PDB의 세션을 모두 본다. `V$RESOURCE_LIMIT`은
  PDB에서 비어 있어 쓰지 않는다. RAC에서는 연결한 인스턴스만 본다.
- **SQL Server에는 두지 않는다**: 한도가 32767이라 거기에 닿기 전에 작업자 스레드나 메모리가 모자란다. 옵션을 켜도 아무 일도 하지 않는다.
- 사용자 수 제한(`max_user_connections`, 역할의 `CONNECTION LIMIT`, 프로파일의 `SESSIONS_PER_USER`)은 보지 않는다.

### 알리는 때

- 비율에 이르면 한 번 알린다. 비율보다 5포인트 아래로 내려가면 끝난 것으로 보고 알림을 말없이 닫으며, 그 뒤에 다시 이르면 다시 알린다. 비율 언저리에서
  오르내리는 서버가 알림을 되풀이하지 않게 하기 위해서다. 떠 있는 동안 글을 바꾸지 않으므로 글에 확인한 시각을 적는다.
- Chromite의 세션과 알림 세션도 센다. 서버의 자리를 똑같이 쓴다.
- 같은 서버의 연결이 여럿이면 하나만 알린다. 알린 연결을 끊으면 다음 확인에서 다른 연결이 알린다.
- 단추 "프로세스 보기"는 오래 열린 트랜잭션과 같다.

## 디스크 공간

옵션: Options > Connection Types > 연결 절의 "서버의 디스크 공간이 부족하면 알림"과 "찬 비율"(기본 90%, 10~100%).

공간이 없으면 서버가 더 쓰지 못한다. 천천히 차므로 5분마다 곳마다의 크기와 빈 공간만 읽는다.

| DB | 곳 | 읽는 뷰 | 권한 |
|---|---|---|---|
| SQL Server 2012 이상(Azure SQL Database 등은 제외) | 데이터베이스 파일이 있는 볼륨 | `sys.dm_io_virtual_file_stats`, `sys.dm_os_volume_stats` | `VIEW SERVER STATE`(2022는 `VIEW SERVER PERFORMANCE STATE`로도 됨) |
| Oracle 11g 이상 | 영구 테이블스페이스 | `DBA_TABLESPACE_USAGE_METRICS`, `DBA_TABLESPACES` | `SELECT_CATALOG_ROLE` |

- **SQL Server**: 볼륨 하나에 파일이 여럿이어도 한 곳이다. 읽기 전용 볼륨은 뺀다. Linux의 서버는 볼륨의 이름을 비워 주므로 전체 크기가 같으면 한 볼륨으로 보고 파일이 있는
  폴더로 부른다. 파일의 최대 크기(`max_size`)와 파일 안이 얼마나 찼는지는 보지 않는다. 데이터베이스마다 들어가 물어야 한다. 그래서
  자동 증가를 끈 파일이 차거나 Express의 데이터베이스 크기 한도(10GB)에 이르는 것은 알리지 않는다.
- **Oracle**: 지금 크기가 아니라 자동 확장으로 닿을 수 있는 최대와 견준다. 자동 확장을 끈 테이블스페이스는 지금 크기가 최대다. 서버가 셈한 최대
  (`TABLESPACE_SIZE`)를 쓰므로 디스크의 빈 공간이나 `MAX_PDB_STORAGE`가 먼저 다하면 거기까지다. 파일의 `MAXBYTES`만 더하면 bigfile의 최대 32TB와 견주게 되어
  200GB 디스크가 다 차도 알리지 못한다. 테이블스페이스마다 자기가 쓴 양으로 세므로, 작은 테이블스페이스만 있는 디스크는 거의 차도 비율에 이르지 않을 수 있다.
  지운 행의 자리는 쓴 양에 남고 휴지통에 있는 것은 빈 공간으로 센다. 공간 사용량 탭의 최대 대비 비율은 디스크를 보지 않고 자동 확장의 최대만으로 세므로 알림의 비율과 다를 수 있다.
  언두와 임시 테이블스페이스는 서버가 스스로 다시 쓰므로 빼고, 읽기 전용과 오프라인은 이 뷰에 나오지 않는다. 이 뷰는 Oracle의 라이선스 문서가 Diagnostics Pack에 드는
  것으로 적은 목록에 없다.
- **PostgreSQL, MySQL, MariaDB에는 두지 않는다**: 서버가 디스크의 빈 공간을 SQL로 알려 주지 않는다. 옵션을 켜도 아무 일도 하지 않는다.
- 볼륨과 테이블스페이스의 이름은 서버가 준 글이다. 알림에 그대로 보이기만 하고 문장에 넣지 않으므로 따옴표를 붙일 일이 없다.

### 알리는 때

- 곳마다 비율에 이를 때 한 번이다. 비율보다 5포인트 아래로 내려가면 끝난 것으로 보고, 그 뒤에 다시 이르면 다시 알린다.
- 연결마다 알림 하나다. 새로 비율에 이른 곳 가운데 가장 찬 곳을 말하고 나머지는 수로 적는다. 말한 곳에 공간이 생기면 아직 찬 다른 곳으로 바꾸고, 없으면 말없이 닫는다.
- 같은 서버의 연결이 여럿이면 한 곳을 하나만 알린다. 알린 연결을 끊으면 다음 확인에서 다른 연결이 알린다.
- 단추 "공간 사용량 보기"는 Activity Monitor의 공간 사용량 탭을 새로 읽어 연다.

## 권한이 없을 때

연결마다 처음 확인할 때 권한을 본다. SQL Server는 권한이 없으면 오류 없이 자기 세션만 보여 주므로 `HAS_PERMS_BY_NAME`으로 묻는다. 권한이 없으면 확인을
그만두고, DBA에게 줄 수 있는 `GRANT` 문을 한 번 알린다. 다시 연결하거나 옵션을 껐다 켜면 다시 본다.
켜진 알림 가운데 권한이 없는 것이 여럿이면 알림 하나에 모아 어느 것을 확인하지 않는지와 필요한 문을 적는다. 권한이 되는 알림은 그대로 확인한다.
PostgreSQL도 오류 없이 다른 세션의 시작 시각을 비워 보이므로 역할을 먼저 묻는다.
디스크 공간은 서버가 오류로 거절하므로 읽어 보고, 권한 때문에 거절했을 때만 필요한 문을 찾는다.
SQL Server와 MySQL/MariaDB의 확인은 Activity Monitor와 함께 쓴다(`SQLServerLockManager.findMissingGrant`, `MySQLLockManager.findMissingGrant`).

## 설계 결정과 이유

| 결정 | 이유 |
|---|---|
| 자기 세션을 따로 엶 | 쿼리 창 세션을 쓰면 사용자의 문장 뒤에서 기다리고, 사용자의 트랜잭션 안에서 읽게 된다 |
| 연결 유형의 옵션 | 운영은 켜고 개발은 끄는 식으로 쓴다. 유휴 트랜잭션, 유휴 연결 닫기와 같은 자리 |
| 문장 취소를 드라이버의 시간 제한이 아니라 감시 작업이 함 | 드라이버마다 문장 시간 제한의 동작이 다르고 연결 오류로 끝나는 것이 있다 |
| OS 서비스, 메일 없음 | Chromite는 데스크톱 앱이다. 늘 켜져 있는 감시는 서버의 도구가 한다 |

## 확인한 것 (2026-12-27, 작업 816, 이 브랜치 빌드, 앱 안 시험 에이전트, OS 입력 없음)

- SQL Server 2022, PostgreSQL 17, Oracle 26ai, MariaDB 11: 다른 프로그램의 세션끼리 막게 하고 알림, 세션 수, 풀림, 닫은 뒤 10분 다시 알림.
- 막는 것이 자기 쿼리 창일 때 창으로 이동(SQL Server, PostgreSQL). 같은 서버의 연결 셋 가운데 하나만 알림.
- 옵션 끔: 세션 없음. 켜고 끄기, 연결 끊기, 유휴 연결 닫기(45초로 줄여 실제로 닫힘), 단일 연결, 읽기 전용 연결.
- 프록시로 답을 막음: 약 70초 뒤 한 번 알리고, 그동안 사용자의 다시 연결(1.4초)과 연결 끊기(3초)가 막히지 않음. 연결을 끊고 거절함: 다시 열려고 하지 않고, 새 쿼리
  창이 열리면 이어서 확인함.
- 일반 로그인: SQL Server, Oracle, MariaDB, MySQL에서 권한 알림. PostgreSQL은 그대로 확인함.
- 오래 열린 트랜잭션(1분으로 줄여 확인): 위 서버와 MySQL 8.4에서 다른 프로그램의 트랜잭션 둘이 알림 하나로 나오고, 자기 쿼리 창의 트랜잭션과 SQL Server에서 조회만 한
  트랜잭션은 나오지 않음. 같은 서버의 연결 둘 가운데 하나만 알림. 닫으면 다시 나오지 않고, 새 트랜잭션은 나옴. 끝나면 남은 것으로 바뀌거나 닫힘. 옵션 끔, 연결 끊기.
  "프로세스 보기"가 Oracle에서 쉬는 세션까지 보임. 일반 로그인은 PostgreSQL까지 다섯 DB 모두 권한 알림.
- MySQL 8.4에 MariaDB 드라이버로 연결해 차단된 세션을 알림(작업 824).
- 차단된 세션의 확인만 실패할 때(작업 824 전의 MySQL 8에 MariaDB 드라이버) 오래 열린 트랜잭션은 이어서 확인하고, 실패 알림이 남아 있음.
- MariaDB와 MySQL에서 세션의 `time_zone`을 바꾸면 `NOW()`로 센 시간은 5시간 틀리고 위의 식은 맞음.
- 세션 수 한도(10%로 줄이고 쉬는 세션을 열어 확인): PostgreSQL 17, Oracle 26ai, MariaDB 11, MySQL 8.4에서 센 수가 맞음. 같은 서버의 연결 가운데 하나만 알리고, 끊으면 다른
  연결이 이어받음. 닫은 알림은 다시 나오지 않고, 세션이 줄면 떠 있는 알림이 닫히고, 다시 늘면 나옴. 옵션 끔과 켬, 저장, "프로세스 보기". SQL Server에서는 알림 세션도
  열지 않음. 일반 로그인: PostgreSQL과 MariaDB는 그대로 확인하고 Oracle은 권한 알림.
- Oracle의 `V$PROCESS` 수는 루트에서 `V$RESOURCE_LIMIT`의 `processes`와 같음(세 번 견줌).

디스크 공간(2026-12-28, 작업 816, 이 브랜치 빌드, 앱 안 시험 에이전트, OS 입력 없음):

- SQL Server 2022(Linux): 비율을 20%로 낮춰 볼륨 하나로 알림. Oracle 26ai: 시험용 테이블스페이스 셋(10MB 고정 둘, 최대 100MB까지 자동 확장 하나)에서 찬 둘만 알림 하나로
  나오고, 자동 확장으로 더 쓸 수 있는 것은 나오지 않음.
- 말한 테이블스페이스를 비우면 남은 찬 것으로 바뀌고, 그것도 비우면 닫히고, 다시 채우면 나옴. 닫은 알림은 다시 나오지 않음.
- 같은 서버의 연결 둘 가운데 하나만 알리고, 끊으면 5분 간격의 다음 확인에서 다른 연결이 이어받음.
- 옵션 끔(기본): 세션 없음. 켜고 끄기, 저장하고 다시 시작. PostgreSQL, MariaDB, MySQL: 켜도 세션을 열지 않음.
- 일반 로그인: SQL Server와 Oracle에서 켜진 알림의 이름을 모두 적은 권한 알림 하나.
- "공간 사용량 보기"가 그 서버의 공간 사용량 탭을 엶.
- Oracle에서 읽기 전용과 오프라인으로 바꾼 테이블스페이스가 뷰에 나오지 않음. 행을 지워도 쓴 양이 그대로이고, 테이블을 휴지통으로 보내면 줄어듦.

## 확인하지 못한 것

- MySQL 드라이버로 연결한 MySQL(시험 환경에 드라이버가 없음). 쓰는 문장 두 개는 MySQL 8.4에서 따로 실행해 확인했다.
- Azure SQL Managed Instance, Oracle RAC, PostgreSQL 13 이하.
- 오래 열린 트랜잭션에서 MySQL 복제 스레드를 빼는 조건(시험 서버에 복제가 없음).
- 세션 수 한도: 실제로 한도가 찬 서버, PostgreSQL 16 미만, Oracle 11g~23ai, 한도가 없는 MySQL 계열 서버(TiDB의 0).
- 디스크 공간: Windows의 SQL Server(볼륨 이름), 볼륨이 여럿인 서버, 읽기 전용 볼륨, `VIEW SERVER PERFORMANCE STATE`만 있는 로그인, Oracle 11g~23ai, `MAX_PDB_STORAGE`.
- MySQL과 Oracle의 `GRANT` 문을 실행한 뒤의 동작(시험 서버의 권한을 바꾸지 않았다).

## 변경 이력

- 2026-12-27 처음 작성. 공통 부분과 차단된 세션(작업 816, `chromite/task-816-alerts-blocking`). 회귀 테스트는 실행하지 않았다.
- 2026-12-27 권한 확인을 Activity Monitor의 잠금 관리자로 옮겨 함께 씀(작업 823).
- 2026-12-27 오래 열린 트랜잭션. 권한과 실패의 알림에 어느 알림인지 적고, 권한 알림을 하나로 모음(작업 816, `chromite/task-816-alerts-transactions`). 회귀 테스트는 실행하지 않았다.
- 2026-12-27 MySQL·MariaDB의 차단된 세션: 세션의 `time_zone`이 서버 운영 체제의 시간대보다 앞서면 모든 대기를 바로 알리고, 뒤지면 알리지 않던 문제(작업 834,
  `chromite/task-834-mysql-wait-time`). 회귀 테스트는 실행하지 않았다.
- 2026-12-27 세션 수 한도(작업 816, `chromite/task-816-alerts-sessions`). 회귀 테스트는 실행하지 않았다.
- 2026-12-27 MariaDB 드라이버로 연결한 MySQL 8의 차단된 세션을 읽음(작업 824, [mysql-server-kind.md](mysql-server-kind.md)).
- 2026-12-28 디스크 공간(작업 816, `chromite/task-816-disk-alerts`). 권한 알림의 문구가 모든 알림에 맞게 바뀜. 회귀 테스트는 실행하지 않았다.
