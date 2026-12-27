# Swing 작업 스케줄러 (Oracle DBMS_SCHEDULER, PostgreSQL pg_cron, MySQL/MariaDB 이벤트)

## 목적

DB 관리 기능 공통 축 1번(작업 스케줄러)을 SQL Server 에이전트 다음으로 Oracle, PostgreSQL, MySQL/MariaDB에 넣는다
(SQL Server 에이전트는 [swing-sqlserver-agent.md](swing-sqlserver-agent.md)). 구조는 SQL Server 에이전트를 따른다: 각 ext 드라이버의
모델 패키지(탐색기 노드가 데이터 원본 트리에 붙음), Swing 창(실행 전 스크립트 미리 보기), 알림이 뜨는 빠른 명령, 기록·실행 중 작업 문서 탭,
권한·중지 상태 분류.

| DB | 탐색기 위치 | 할 수 있는 일 |
|---|---|---|
| Oracle | 스키마 > 스케줄러(DBeaver 폴더) > 작업 · 프로그램 · **일정** · **작업 실행 기록** · **실행 중인 작업** | 새 작업, 속성(고치기), 사용 / 사용 안 함, 지금 실행(기다리기 선택), 작업 중지(강제 중지는 실행 중인 작업 탭), 삭제, 기록, 실행 중인 작업. 스케줄러 폴더에 스케줄러 상태 |
| PostgreSQL | 데이터베이스 > **pg_cron** > 작업 · 작업 실행 기록 | pg_cron이 설치된 데이터베이스에서 새 작업(cron.schedule), 속성(cron.alter_job), 사용 / 사용 안 함, 삭제(cron.unschedule), 기록. 설치되지 않았으면 노드가 "설치되지 않음"이고 명령이 꺼진다 |
| MySQL / MariaDB | 데이터베이스 > 이벤트(DBeaver 폴더) | 새 이벤트, 속성(ALTER EVENT), 사용 / 사용 안 함, 삭제, 이벤트 스케줄러 상태(켜는 명령을 보여 주기만 함). 이벤트 폴더에 event_scheduler 상태 |

굵은 글씨는 이번에 더한 트리 항목이다.

## 화면

| 노드 / 창 | 명령·구성 |
|---|---|
| Oracle 스케줄러 폴더 | 새 작업, 기록 보기(스키마 전체), 실행 중인 작업 보기. 보조 글자 = 스케줄러 상태(실행 중 / 중지됨(job_queue_processes = 0) / 사용 안 함(SCHEDULER_DISABLED)), 폴더 아이콘 상태 점 |
| Oracle 작업 폴더 / 작업 | 새 작업, 지금 실행, 작업 중지, 사용, 사용 안 함, 기록 보기, 실행 중인 작업 보기, 삭제, 속성(두 번 클릭). 작업 보조 글자 = 사용 안 함 / 실행 중 |
| Oracle 작업 실행 기록 / 실행 중인 작업(잎) | 두 번 클릭으로 문서 탭 |
| 새 작업 / 작업 속성 (Oracle) | 일반(이름, 스키마, 작업 유형 PL/SQL 블록·저장 프로시저, 주석, 사용, 완료되면 작업 삭제, 동작), 일정(시작 날짜, 반복 간격 + 만들기…, 종료 날짜, 다음 실행 날짜) |
| 지금 실행 | "작업이 끝날 때까지 기다림" 선택(기다리면 이 도구의 연결에서 실행하고 작업의 오류를 바로 보임). 스케줄러가 작업을 실행하지 않으면 기다리기만 된다 |
| pg_cron 노드 | 새 작업, 기록 보기. 보조 글자 = "pg_cron 1.6" / 설치되지 않음 / 권한 없음 (+ ", 스케줄러 중지됨"), 아이콘 상태 점 |
| pg_cron 작업 | 새 작업, 사용, 사용 안 함, 기록 보기, 삭제, 속성(두 번 클릭). 보조 글자 = cron 일정(사용 안 함이면 앞에 표시) |
| 새 pg_cron 작업 / pg_cron 작업 속성 | 이름, 일정 + 만들기…, 데이터베이스, 사용, 명령 |
| MySQL 이벤트 폴더 | 새 이벤트, 이벤트 스케줄러 상태. 보조 글자 = 이벤트 스케줄러 ON / OFF / DISABLED, 폴더 아이콘 상태 점 |
| MySQL 이벤트 | 새 이벤트, 사용, 사용 안 함, 이벤트 스케줄러 상태, 삭제, 속성(두 번 클릭). 보조 글자 = 사용 안 함 |
| 새 이벤트 / 이벤트 속성 | 일반(OFF 경고와 켜는 명령, 이름, 데이터베이스, 상태(사용 / 사용 안 함 / 복제본에서 사용 안 함), 주석, 완료된 뒤에도 유지, 마지막 실행, "실행 기록 없음" 안내, 본문), 일정(되풀이: 간격·단위·시작·종료 / 한 번: 시각, 시간대 안내) |
| 이벤트 스케줄러 상태 | 상태 설명, 실행 기록이 없다는 안내, OFF면 `SET GLOBAL event_scheduler = ON;`과 쿼리 창에서 열기 / 명령 복사 / 닫기 |
| 일정 도우미 | 빈도(N분마다, N시간마다, 매일, 매주(요일), 매월(날짜)), 간격, 시각, 결과 식. Oracle 달력 식과 cron 식을 만든다 |
| 문서 탭 | 작업 실행 기록 - 스키마(.작업) / 데이터베이스(.작업), 실행 중인 작업 - 스키마(자동 새로 고침, 작업 중지·강제 중지) |

바꾸는 창(작업·이벤트 속성)과 삭제는 SQL Server 에이전트처럼 확인을 누르면 실행할 스크립트를 먼저 보여 주고(실행 / 쿼리 창으로 열기 / 복사 / 취소),
"스크립트" 단추는 실행 없이 같은 스크립트를 새 쿼리 창이나 클립보드에 낸다. 지금 실행·중지·사용·사용 안 함은 바로 실행하고 알림으로 결과를 알린다.

## 구조

| 위치 | 클래스 | 역할 |
|---|---|---|
| `com.seizia.chromite.ext.oracle` (`model.scheduler`, 새로 내보냄) | `OracleSchemaScheduler` | 스키마마다 하나. 일정 목록(캐시), 작업 실행 기록·실행 중인 작업 잎 |
| | `OracleSchedulerSchedule`, `OracleSchedulerMonitor` | 탐색기 항목(일정, 잎 두 개) |
| | `OracleSchedulerRunDetail`, `OracleSchedulerRunningJob` | 문서 탭 표의 행(`@Property` 열) |
| | `OracleSchedulerJobDefinition` | 작업 편집 상태와 `CREATE_JOB` / `SET_ATTRIBUTE` 블록 |
| | `OracleSchedulerManager` | 뷰 고르기(DBA_ / ALL_), 권한·스케줄러 상태, 목록·기록 읽기, 달력 식 계산, 문 만들기, 실행(격리된 연결) |
| | `OracleSchedulerException`, `OracleSchedulerMessages`(+ `_ko`) | 권한·스케줄러 중지 오류 분류, 모델 문구 |
| | `OracleSchema#getScheduler` | DBeaver 원본에 게터 하나와 새로 고침 한 줄 |
| `com.seizia.chromite.ext.postgresql` (`model.cron`, 새로 내보냄) | `PostgreCronScheduler` | pg_cron 노드: 설치 여부·권한·버전별 기능·런처 상태, 작업 목록(캐시), 기록 잎 |
| | `PostgreCronJob`, `PostgreCronHistory`, `PostgreCronRunDetail` | 작업, 기록 잎, 기록 행 |
| | `PostgreCronJobDefinition`, `PostgreCronManager` | 작업 편집 상태와 `cron.schedule` / `cron.alter_job` 문, 읽기·실행(격리된 연결, 한 트랜잭션) |
| | `PostgreCronException`, `PostgreCronMessages`(+ `_ko`) | SQLSTATE로 권한·미설치 분류, 모델 문구 |
| | `PostgreDatabase#getCronScheduler` | DBeaver 원본에 게터 하나와 새로 고침 한 줄 |
| `com.seizia.chromite.ext.mysql` (`model.scheduler`, 새로 내보냄) | `MySQLEventScheduler` | event_scheduler 상태, EVENT 권한, 사용·삭제 문, 실행(격리된 연결) |
| | `MySQLEventDefinition` | 이벤트 편집 상태와 CREATE EVENT / ALTER EVENT |
| | `MySQLEventSchedulerException`, `MySQLEventSchedulerMessages`(+ `_ko`) | 권한 오류 분류, 상태 문구 |
| 세 ext의 `plugin.xml`, `OSGI-INF/l10n/bundle(_ko).properties`, `MANIFEST.MF` | | Oracle 스케줄러 폴더 항목 세 개, PostgreSQL 데이터베이스 아래 pg_cron 항목, 속성 이름, 패키지 내보내기 |
| `com.seizia.chromite.ui.swing` | `SchedulerCommands` | 탐색기 명령(세 DB), 켜기·끄기와 도구 설명, Delete·속성·두 번 클릭, 보조 글자·아이콘, 권한·상태 캐시, DB별 실행 방식(`Backend`) |
| | `SchedulerScriptDialog` | 세 DB 창의 공통 부분: 권한 확인 → 스크립트 미리 보기 → 실행 → 노드 다시 읽기 |
| | `OracleJobDialog`, `PgCronJobDialog`, `MySQLEventDialog` | 새로 만들기 / 속성 창 |
| | `ScheduleBuilderDialog` | 일정 도우미(Oracle 달력 식, cron 식) |
| | `SchedulerTablePanel` | 문서 탭: 표 + 고른 행의 상세 글 + 새로 고침(·자동) + 행 명령 |
| | `internal/SchedulerMessages`(+ `_ko`) | 화면 문구 |
| 고친 파일 | `ObjectExplorerPanel` | 메뉴 줄, Properties·Delete 갈래, 두 번 클릭, 보조 글자(SQL Server 에이전트 갈래 옆에 한 줄씩) |
| | `NodeIcons` | 스케줄러 노드 아이콘 갈래 한 줄 |

## 설계 결정과 이유

- **모델은 각 ext 번들에 둔다.** SQL Server 에이전트와 같은 이유다: 탐색기 트리는 데이터 원본의 `plugin.xml`에서 만들어지고, `model.admin`은 ext 번들에
  의존하므로 반대 방향은 순환이다. 세 번들에 공통 기반 클래스를 두려면 core 번들을 고쳐야 해서, 실행기·예외는 DB마다 작게 따로 두었다.
- **DBeaver에 이미 있는 폴더는 넓힌다.** Oracle의 스키마 > 스케줄러(작업, 프로그램)와 MySQL의 이벤트 폴더가 이미 있어서 새 트리를 만들지 않았다.
  Oracle은 `plugin.xml`의 점 경로(`scheduler.schedules`)로 `OracleSchemaScheduler`의 목록을 읽어 `OracleSchema`에는 게터 하나만 더했다.
  pg_cron은 DBeaver에 없어 데이터베이스 아래 항목 하나를 새로 두었다(관리 폴더의 pgAgent "작업"과는 다른 것).
- **pg_cron 노드는 늘 보인다.** pg_cron은 `cron.database_name` 데이터베이스 한 곳에만 설치되고, 설치는 `shared_preload_libraries`와 서버 재시작이
  필요하다(확장을 설치하지 않는다). 노드는 모든 데이터베이스에 두고 보조 글자로 "설치되지 않음" / "권한 없음" / 버전을 알리며, 설치되지 않았으면
  아래 폴더를 숨기고(`visibleIf="object.installed"`) 명령을 도구 설명과 함께 끈다.
- **pgAgent가 없는 데이터베이스.** 관리 폴더의 pgAgent "작업"(DBeaver 폴더)은 `pgagent.pga_job`을 바로 읽어서, pgAgent가 없는 데이터베이스에서는
  42P01(`relation "pgagent.pga_job" does not exist`)로 실패하고 쿼리 관리자에 ERROR를 남기며 "Error accessing pgAgent jobs" 대화상자를 띄웠다.
  폴더를 한 번 연 뒤에는 연결·데이터베이스를 새로 고칠 때마다(스키마 비교 뒤의 새로 고침 포함) 사용자가 폴더를 건드리지 않아도 다시 떴다.
  이제 `PostgreDatabase.JobCache`가 목록을 읽기 전에 카탈로그(`pg_class`·`pg_namespace`)에서 `pgagent.pga_job`이 있는지 보고, 없으면 읽지 않고
  빈 목록을 둔다(폴더는 그대로 보이고 비어 있다). pg_cron처럼 확장 목록(`pg_extension`)을 보지 않는 것은 pgAgent가 확장이 아닌 설치 스크립트로
  들어간 데이터베이스도 있어서다. 카탈로그 확인은 pgagent 스키마 권한이 필요 없어서, 표는 있는데 권한이 없거나 표가 망가진 경우는 전처럼 표를 읽고
  서버 오류를 알린다(아래 "pgAgent 작업 이름 조회"의 셋째 항목: 알리는 것은 탐색기다). 새로 고치면 다시 확인하므로 나중에 설치한 pgAgent도 보인다.
- **pgAgent 작업 이름 조회.** 앱 변경 255를 하며 코드에서 본 것을 앱 변경 264에서 재현하고 고쳤다.
  - 이름으로 찾기: `PostgreDatabase.JobCache`, `PostgreJob.StepCache`·`ScheduleCache`의 조회 문이 이름을 조건에 넣지 않아 `getJob`·`getStep`·`getSchedule`이
    목록의 첫 행을 돌려줬다. "새 작업"·"새 단계"·"새 일정"은 이 조회로 "Job1", "Job2"…가 쓰였는지 보며 이름을 고르는데(`DBUtils.makeNewObjectName`),
    폴더를 펼치기 전(목록을 읽기 전)에는 늘 "있음"이라 끝나지 않았다. 작업이 있는 데이터베이스에서 20초에 `SELECT * FROM pgagent.pga_job`이 360번 넘게
    실행됐고, 진행 창의 취소를 눌러도 반복은 계속됐다. 이제 다른 PostgreSQL 조회 캐시(함수 목록 등)처럼 번호(`jobid`·`jstid`·`jscid`)나 이름
    (`jobname`·`jstname`·`jscname`)을 매개변수로 묶는다.
  - "새 작업"을 보이는 곳: 메뉴는 객체 관리자의 `canCreateObject`로 정하는데 `PostgreJobManager`는 늘 만들 수 있다고 답해, pgAgent가 없는 데이터베이스에서도
    "새 작업"이 보였고 고르면 42P01(`pgagent.pga_jobclass`)로 실패했다. 이제 작업 목록을 읽을 때 작업 표를 찾았으면 기억해 두고(`JobCache.isJobTableFound`,
    캐시를 비우면 함께 지움) 그때만 "새 작업"을 보인다. 메뉴는 UI 스레드에서 묻기 때문에 질의하지 않고 기억한 값으로 답한다. 그래서 작업 폴더를 한 번
    펼친(목록을 읽은) 뒤에 보인다.
  - 읽기 오류: `JobCache`가 오류를 받으면 모델 코드에서 영어 대화상자("Error accessing pgAgent jobs")를 띄우고 빈 목록을 뒀다. 대화상자는 UI 스레드를
    기다리는 호출이라(`SwingPlatformUI.runOnEdt`) 닫을 때까지 목록을 읽던 작업이 멈췄다(탐색기 행은 "로드하는 중"). 이 처리를 지워 오류는 다른 캐시처럼
    호출한 쪽으로 간다. 탐색기는 그 오류를 자기 대화상자("'작업'의 내용을 읽을 수 없습니다."와 서버 오류)로 알리고 폴더를 접는다. 읽던 작업은 이미
    끝났고, 폴더를 다시 펼치면 다시 읽는다. 연결을 새로 고칠 때는 펼친 적 없는(읽지 못한) 폴더를 읽지 않으므로 오류가 다시 뜨지 않는다. 모델의 영어 문구는
    함께 없어져 묶음으로 옮길 문구가 남지 않았다.
  - 작업 이름 넣기: 위 셋을 고친 뒤 "새 작업"이 이름 대화상자 다음에 "The name of a new PostgreJob cannot be set"으로 늘 실패했다. 이름 대화상자
    (`NewObjectDialogs.setName`)와 이름 바꾸기의 반영(`SQLObjectEditor.RenameObjectReflector`)은 개체가 `DBPNamedObject2`일 때만 이름을 넣는데, `PostgreJob`은
    `setName`이 있으면서 그 인터페이스를 선언하지 않았다(단계·일정은 처음부터 선언, upstream `#6077`부터 그대로). upstream SWT에서는 `FEATURE_EDITOR_ON_CREATE`로
    "Job1" 이름의 개체 편집기가 열리고 속성 칸(`@Property(editable)`)이 반영으로 `setName`을 불러 이 차이가 드러나지 않았다. 그래서 이름 바꾸기도 서버의 행만
    바꾸고 탐색기와 캐시의 이름은 새로 고칠 때까지 옛 이름이었다. 이제 `PostgreJob`이 단계·일정처럼 `DBPNamedObject2`를 선언한다.
  - 확인(같은 날, 임시 데이터베이스의 pgAgent 표 대역): 새 작업 → 이름 → 스크립트 미리 보기(`INSERT ... RETURNING jobid`) → 실행 → 트리와 `pga_job`에 그 이름,
    그 아래 새 단계·새 일정도 끝까지, 이름 바꾸기(`UPDATE ... SET jobname`, 트리와 캐시도 새 이름), 삭제(`DELETE`, 단계·일정은 FK `ON DELETE CASCADE`로 함께).
    모두 연결의 기본 실행 문맥에서 자동 커밋으로 실행됐고 끝난 뒤 열린 트랜잭션이 없었다. 대역에는 실제 pgAgent의 트리거(다음 실행 시각 계산 등)가 없어
    그 동작은 확인하지 못했다.
  - 확인(2026-12-06, PostgreSQL 17): pgAgent를 설치할 수 없어(`pg_available_extensions`에 없음, 컨테이너는 바꾸지 않음) 앱 변경 255처럼 임시
    데이터베이스에 pgAgent 표(`pga_jobclass`·`pga_job`·`pga_jobstep`·`pga_schedule`)의 대역을 만들어 확인했고, 끝난 뒤 데이터베이스와 역할을 지웠다.
- **pg_cron 버전 차이는 카탈로그에서 읽는다.** 작업 이름(1.3), `cron.alter_job`·`cron.job_run_details`·`active` 열·`cron.schedule_in_database`(1.4)가 실제로
  있는지 `pg_proc`·`pg_attribute`로 확인해 칸과 명령을 켜고 끈다. 사용 안 함으로 새 작업을 만들 때는 `cron.alter_job(job_id := cron.schedule(...), active := false)`
  한 문으로 만든다(새 작업 번호를 따로 읽지 않으려고). 같은 이름으로 `cron.schedule`을 부르면 pg_cron이 그 작업을 덮어써서 창이 이름이 겹치는지 먼저 막는다.
- **권한 먼저.** Oracle은 `SESSION_PRIVS`(역할 포함)의 CREATE JOB·CREATE ANY JOB·MANAGE SCHEDULER, MySQL은 `information_schema`의 EVENT 권한(전역·데이터베이스,
  이름 패턴 포함), pg_cron은 cron 스키마 USAGE(슈퍼유저는 모두)를 읽는다. 모자라면 메뉴를 끄고 도구 설명에 필요한 권한을 적는다. 창에서 확인을 눌러도
  같은 문구로 막는다. 읽지 못했거나(권한 뷰를 못 읽음) MySQL 역할처럼 확실히 알 수 없으면 막지 않고 서버의 오류를 분류해 보인다
  (Oracle ORA-01031·27486·27399, PostgreSQL 42501, MySQL 1044·1142·1227).
- **Oracle·MySQL의 권한·상태는 Swing 쪽에 잠시 담아 둔다.** 그 폴더는 DBeaver 폴더라 상태를 들 모델 객체가 없다. 처음 그릴 때 Job으로 읽고(EDT에서 DB를
  부르지 않음) 60초 동안 쓰며, 바꾼 뒤에는 다시 읽는다. 읽은 뒤에는 탐색기 행을 다시 재어(보조 글자가 늘면 행 너비를 다시 계산해야 보인다) 메뉴를 다시 맞춘다.
- **뷰는 권한에 맞춰 고른다.** `DBA_` 뷰를 읽을 수 있으면 그것을, 아니면 `ALL_` 뷰를 쓴다. 스키마 노드 아래 기능이라 늘 `OWNER = 스키마`로 거르므로 `USER_`
  뷰는 `ALL_` 뷰와 결과가 같아 따로 쓰지 않는다. 작업 목록은 DBeaver 코드(연결 설정 "항상 DBA 뷰 사용")를 그대로 둔다.
- **Oracle 라이선스 가드.** AWR·ASH(`DBA_HIST_*`, `V$ACTIVE_SESSION_HISTORY`)·SQL Monitor 뷰는 읽지 않는다. 스케줄러 뷰, `SESSION_PRIVS`,
  `ALL_SCHEDULER_GLOBAL_ATTRIBUTE`, `V$PARAMETER`(job_queue_processes)만 읽는다.
- **트랜잭션 안전.** 바꾸는 문은 모두 격리된 실행 문맥(새 연결)에서 실행하고 닫는다. DBMS_SCHEDULER 호출과 CREATE/ALTER/DROP EVENT는 스스로 커밋해서,
  사용자 편집기 세션에서 실행하면 그 세션의 진행 중인 트랜잭션까지 커밋된다. pg_cron 문은 그 연결에서 자동 커밋을 끄고 한 트랜잭션으로 실행한다(실패하면 모두 롤백).
  끝난 뒤 자동 커밋으로 되돌리지 않고 닫는다. 롤백이 실패한 뒤 되돌리면 드라이버가 남은 변경을 커밋한다(작업 814). 커밋의 답이 오지 않으면 저장되었는지 알 수 없다고 알린다
  ([transactions.md](transactions.md) "답이 오지 않은 커밋").
  Oracle·MySQL은 한 트랜잭션으로 되돌릴 수 없어 실패한 문을 알리고 앞의 문은 적용된 채 둔다(취소는 아래 "실행 중 취소").
  읽기는 탐색기와 같은 메타 세션에서 한다(SELECT만).
- **지금 실행.** 기본은 `RUN_JOB(use_current_session => FALSE)`(스케줄러 작업 세션, 바로 돌아옴)이고, "끝날 때까지 기다림"을 고르면 `TRUE`로 이 도구의 격리된
  연결에서 실행해 작업의 오류를 바로 보인다. job_queue_processes가 0이면 스케줄러가 작업을 시작하지 않으므로 기다리기만 고를 수 있다.
- **Oracle 날짜는 TZR 형식 글자.** `YYYY-MM-DD HH24:MI:SS TZR`로 읽고 `TO_TIMESTAMP_TZ`로 넘겨 지역 시간대 이름(Asia/Seoul, 일광 절약 시간)을 잃지 않는다.
  속성 창은 바뀐 속성만 `SET_ATTRIBUTE`(비우면 `SET_ATTRIBUTE_NULL`)로 고친다. 프로그램이나 이름 있는 일정을 쓰는 작업은 그 칸을 읽기 전용으로 둔다.
  "다음 실행 날짜"는 `DBMS_SCHEDULER.EVALUATE_CALENDAR_STRING`(아무것도 바꾸지 않음)으로 서버가 계산한 날짜다.
- **MySQL 이벤트 시간대.** CREATE/ALTER EVENT는 날짜를 세션 시간대로 읽고 일정을 바꾸면 이벤트의 시간대도 세션 시간대가 된다. 기존 이벤트의 일정을 바꿀 때는
  세션의 시간대를 사용자 변수에 담고(`SET @chromite_saved_time_zone = @@session.time_zone`) `SET time_zone = '<이벤트 시간대>'`, `ALTER EVENT …`, 끝에
  `SET time_zone = @chromite_saved_time_zone`으로 되돌린다(미리 보기에도 보인다). 실행은 격리된 연결이라 되돌리기가 필요 없지만, 같은 글을 "쿼리 창으로
  열기"나 "스크립트"로 연 창은 자기 세션에서 실행하므로 되돌리지 않으면 그 세션에 이벤트의 시간대가 남았다(결함 554). 문장 하나로 시간대를 그 문장에만
  거는 MariaDB의 `SET STATEMENT time_zone = … FOR ALTER EVENT …`는 MySQL 8.4에 없고(1064), 쿼리 창이 본문(`DO BEGIN … END`)을 한 문장으로 두는 것은
  `ALTER EVENT`로 시작하는 문장뿐이라 쓰지 않았다. `ALTER EVENT`가 실패해 창의 스크립트가 멈추면(오류 처리 기본값) 되돌리는 문장은 실행되지 않고 창에
  남는다. 이벤트의 시간대(`information_schema.EVENTS.TIME_ZONE`)는 전처럼 이벤트의 시간대다.
- **MySQL 이벤트 상태와 간격 값.** 상태 칸은 이벤트의 상태를 그대로 고른다. "복제본에서 사용 안 함"은 서버가 준 이름을 갖는다(MySQL 8.4
  `REPLICA_SIDE_DISABLED`, MariaDB `SLAVESIDE_DISABLED`, 새로 고르면 `SLAVESIDE_DISABLED`). 그 밖의 상태는 서버의 글 그대로 항목이 되고, 그대로 두면
  상태 절을 쓰지 않는다. 바뀐 상태의 절과 간격 값은 Properties 창의 변경과 같은 규칙으로 쓴다(`MySQLEvent.getStatusClause`·`toIntervalValue`):
  알려진 상태만 절이 되고(`ENABLE`·`DISABLE`·`DISABLE ON SLAVE`), 서버가 따옴표를 붙여 준 겹친 단위의 값(`'1:30'`)은 그대로, 따옴표 없이 넣은 값은
  따옴표를 붙여 쓴다. 전에는 MySQL 8.4의 복제본에서 사용 안 한 이벤트가 Enabled로 보여 다른 값만 바꿔도 `ENABLE`이 실행됐고, 겹친 단위의 값에
  따옴표를 또 붙였다(`'''1:30'''`, 두 서버가 너그럽게 읽어 값은 같았다)(결함 550, [table-ddl-read-errors.md](table-ddl-read-errors.md)
  "MySQL·MariaDB 이벤트 속성 대화상자").
- **event_scheduler는 바꾸지 않는다.** 서버 설정(SUPER/SYSTEM_VARIABLES_ADMIN, DISABLED면 설정 파일과 재시작)이라 상태 창과 이벤트 창에 명령을 보여 주고
  쿼리 창으로 열거나 복사만 한다. MySQL·MariaDB는 이벤트 실행 기록을 남기지 않아(마지막 실행 시각만) 기록 탭이 없고 그렇다고 적는다.
- **공통 Swing 부품은 세 DB 사이에서만 나눴다.** 스크립트 미리 보기 창(`SchedulerScriptDialog`), 기록·실행 중 작업 탭(`SchedulerTablePanel`), 일정 도우미
  (`ScheduleBuilderDialog`). SQL Server 에이전트의 `AgentObjectDialog`·`AgentJobHistoryPanel`은 그 모델(실행·단계 묶음)에 맞춘 것이고 PR #83이 막 들어가는
  중이라 고치지 않았다. 일정 도우미는 Oracle 달력 식과 cron 식이 같은 선택지(N분·N시간마다, 매일·매주·매월)를 쓰므로 하나로 만들었다. MySQL은 `EVERY n 단위`라 쓰지 않는다.
- **같은 모델을 물려받은 다른 DB에는 명령을 두지 않는다.** YashanDB(Oracle 모델), TiDB·OceanBase(MySQL 모델)는 스케줄러 동작이 달라 데이터 원본 클래스가 정확히
  Oracle·MySQL일 때만 명령을 보인다(트리 항목은 Oracle `plugin.xml`에만 더했다).
- **화면 문구.** 기능 묶음 `SchedulerMessages`(영어 기본 + `_ko`), 모델 값은 각 ext의 `*Messages`. 한국어 용어는 기존 번역(스케줄러, 작업, 프로그램, 일정, 이벤트,
  간격, 완료 시)과 SQL Server 에이전트 화면(사용, 사용 안 함, 기록 보기, 작업 중지)에 맞췄다. 서버 값(SUCCEEDED, FAILED, ENABLED…)은 그대로 보인다.

## 실행 중 취소 (2026-12-27, 작업 838)

바꾸는 문의 실행(`PostgreCronManager`·`SQLServerAgentManager`·`OracleSchedulerManager`·`MySQLEventScheduler`의 `execute`)은 취소하면 다음 문 앞에서 멈추고 정상으로 돌아갔다.
그래서 pg_cron과 SQL Server 에이전트에서 롤백한 뒤에도 메뉴는 "사용으로 바꿨습니다"라고 알리고, Chromite Agent의 작업 도구는 `completed: true`를 돌려줬다.

| DB | 취소하면 | 화면 |
|---|---|---|
| pg_cron, SQL Server 에이전트 | 롤백하고 `DBInterruptedException` | 메뉴는 알림 없이 끝난다. 창은 "취소됨"으로 열린 채 남는다. Agent 도구는 취소 오류를 돌려준다 |
| Oracle, 앞의 문이 있음 | 앞의 문은 남는다(호출마다 커밋). `CanceledChangesException` | 창이 "변경 중 일부를 적용한 뒤 취소했습니다."와 적용한 문·적용하지 않은 문을 보이고(`ScriptPreviewDialog.showCanceled`) 노드를 다시 읽는다 |
| Oracle, MySQL, 적용한 문이 없음 | `DBInterruptedException` | 위 첫 줄과 같음 |
| 모든 문이 끝난 뒤, 또는 커밋하는 중 | 성공 | 창이 닫히고 노드를 다시 읽는다. 전에는 적용했는데도 "취소됨"이었다([작업 창의 끝](swing-backup-restore.md)) |

- **Oracle 작업 속성은 호출마다 블록 하나다.** 전에는 `SET_ATTRIBUTE`들을 한 블록에 모았다. 호출마다 커밋하므로 둘째 호출이 실패하면 첫 호출은 남는데, 창은 블록 전체를 "실패한 문"으로
  보였다. 이제 실패한 호출만 보이고, 취소하면 적용한 호출과 하지 않은 호출을 가를 수 있다. 다시 실행해도 `SET_ATTRIBUTE`는 같은 값을 다시 넣을 뿐이다.
- **MySQL 이벤트의 `SET`은 변경으로 세지 않는다.** 일정이 바뀌면 `ALTER EVENT` 앞뒤에 시간대를 바꾸고 되돌리는 `SET`이 붙는데, 닫을 연결에만 닿는다. `ALTER EVENT` 앞에서 멈추면
  적용한 것이 없고, 뒤에서 멈추면 다 적용한 것이다.
- 문이 도는 중의 취소는 드라이버가 오류로 끝낸다. Oracle·MySQL에서 앞의 문이 있으면 위와 같이 알린다. 드라이버가 취소라고 한 오류일 때만 그렇다(연결이 끊긴 문은 됐는지 알 수 없다).
- `CanceledChangesException`은 `model.admin`에서 `model`의 `model.exec`로 옮겼다. 드라이버 번들이 `model.admin`에 의존할 수 없다.
- **실패해도 앞에 적용된 문을 알린다(작업 847).** `OracleSchedulerException.getAppliedCount`가 남은 문의 수를 말하고, 창은 "변경 중 일부를 적용한 뒤 실패했습니다."와 적용한 문·실패한 문을
  보이고 노드를 다시 읽는다. MySQL은 바꾸는 문이 하나뿐이라 일부만 남을 수 없다. 이벤트를 바꾼 뒤 세션을 되돌리는 `SET`이 실패한 것은 실패가 아니다: 닫을 연결의 일이고 이벤트는 바뀌었다.
- **열려 있는 창은 적용한 문을 다시 보내지 않는다(작업 847).** 보안 창과 같은 규칙이다(`ScriptPreviewDialog.withoutApplied`, [swing-security.md](swing-security.md) "일부만 적용된 뒤").
  적용된 값을 창에서 되돌리면 전에는 되돌리는 문 없이 창이 닫혀 되돌린 것처럼 보였다. 이제 보내지 않고 창을 닫고 다시 열라고 알린다. 스크립트 단추도 나머지만 보인다.

## DB별 지원

| 항목 | Oracle | PostgreSQL pg_cron | MySQL / MariaDB |
|---|---|---|---|
| 목록 | 작업·프로그램(DBeaver), 일정 | 작업 | 이벤트(DBeaver) |
| 새로 만들기 / 고치기 | PL/SQL 블록·저장 프로시저 작업 | 이름·일정·명령·데이터베이스·사용 | AT / EVERY, STARTS·ENDS, 상태, ON COMPLETION, 주석, 본문, 이름 바꾸기 |
| 사용 / 사용 안 함 | ENABLE / DISABLE | `cron.alter_job(active)` (1.4+) | ALTER EVENT ENABLE / DISABLE |
| 지금 실행 | RUN_JOB(비동기 / 기다림) | 없음(pg_cron에 기능 없음) | 없음 |
| 중지 | STOP_JOB(강제: MANAGE SCHEDULER) | 없음 | 없음 |
| 삭제 | DROP_JOB | `cron.unschedule` | DROP EVENT |
| 실행 기록 | `*_SCHEDULER_JOB_RUN_DETAILS`(오류·출력) | `cron.job_run_details`(1.4+) | 없음(LAST_EXECUTED만) |
| 실행 중 | `*_SCHEDULER_RUNNING_JOBS` 탭 | 없음 | 없음 |
| 스케줄러 상태 | job_queue_processes, SCHEDULER_DISABLED | "pg_cron launcher" 작업자 | event_scheduler ON/OFF/DISABLED |
| 권한 확인 | SESSION_PRIVS | cron 스키마 USAGE | EVENT 권한 |

## upstream 대비 변경점

- 새 파일: `ext.oracle/.../model/scheduler/*`(Java 9 + 문구 2), `ext.postgresql/.../model/cron/*`(Java 8 + 문구 2), `ext.mysql/.../model/scheduler/*`(Java 4 + 문구 2),
  Swing 번들 `Scheduler*.java` 3개·`ScheduleBuilderDialog`·`OracleJobDialog`·`PgCronJobDialog`·`MySQLEventDialog`, `internal/SchedulerMessages`(+ properties 2).
- 고친 파일(DBeaver 원본): `OracleSchema`(게터·새로 고침), `PostgreDatabase`(게터·새로 고침, pgAgent 작업 표 확인, 작업 이름 조회, 읽기 오류 대화상자 지움),
  `PostgreJob`(단계·일정 이름 조회, `DBPNamedObject2`), `PostgreJobManager`(새 작업을 보이는 곳), Oracle·PostgreSQL `plugin.xml`(트리), 세 ext의 `MANIFEST.MF`(패키지 내보내기),
  Oracle·PostgreSQL `OSGI-INF/l10n/bundle(_ko).properties`.
- 고친 파일(Chromite): `ObjectExplorerPanel`, `NodeIcons`.

## 확인 (2026-11-07)

빌드한 Swing 제품(개인 작업 공간, EDT 테스트 에이전트로 조작)에서 테스트 컨테이너로 했고, 결과를 `docker exec`의 sqlplus·mariadb·psql로 확인했다.

- **Oracle Free 23ai** (`chromite-test-oracle`, 테스트 사용자 `CHR_SCHED`·`CHR_SCHED_RO`, 표 `CHR_SCHED_LOG`, 프로시저 `CHR_SCHED_PROC`·`CHR_SCHED_FAIL`):
  - 새 작업(저장 프로시저, 일정 도우미 → `FREQ=HOURLY;INTERVAL=1`, 다음 실행 날짜 5개) → 스크립트(`CREATE_JOB`) → 실행. `DBA_SCHEDULER_JOBS`에서 확인.
  - 지금 실행(비동기) → 작업 실행 기록 탭에 SUCCEEDED 행.
  - 실패하는 작업(`BEGIN chr_sched.chr_sched_fail; END;`): 지금 실행 + 기다림 → 오류 창에 ORA-20001, 비동기 실행 → 기록에 FAILED / 오류 번호 20001, 상세 칸에 ERRORS·ADDITIONAL_INFO.
  - 사용 안 함 → 보조 글자·알림·`STATE = DISABLED`, 사용 → 다시 SCHEDULED.
  - 속성: 주석과 반복 간격을 바꾸면 `SET_ATTRIBUTE` 두 줄의 블록. 시작 날짜는 `ASIA/SEOUL` 지역 이름으로 되돌아왔다(TZR).
  - 실행 중인 작업: `DBMS_SESSION.SLEEP(90)` 작업을 실행 → 탭에 행 → 작업 중지 → 행이 사라짐. 삭제(확인 → `DROP_JOB` 스크립트 → 실행).
  - 권한: CREATE SESSION만 있는 `CHR_SCHED_RO`로 연결 → 새 작업…이 꺼지고 도구 설명에 CREATE JOB 안내. 스케줄러 상태는 V$PARAMETER를 못 읽어 표시 없음.
- **MariaDB 11.8** (`chromite-test-maria`, 데이터베이스 `chr_job_schedulers`, 표 `chr_sched_log`):
  - event_scheduler OFF: 이벤트 폴더 빨간 점·"이벤트 스케줄러 OFF", 상태 창(명령, 쿼리 창에서 열기 / 복사), 새 이벤트 창 위 경고.
  - 새 이벤트(`EVERY 5 SECOND`, INSERT) → 스크립트(CREATE EVENT) → 실행. OFF 동안 행 0개.
  - 테스트하는 사람이 `docker exec`로 `SET GLOBAL event_scheduler = ON` (Chromite는 실행하지 않음) → 12초 뒤 행 2개, LAST_EXECUTED 기록, 폴더 초록 점·"ON".
  - 사용 안 함 / 사용(알림, 보조 글자), 속성에서 간격 10초 → `SET time_zone = 'SYSTEM'` + `ALTER EVENT ... ON SCHEDULE EVERY 10 SECOND STARTS ...` 확인.
- **PostgreSQL 17** (`chromite-test-pg`): 이미지에 pg_cron이 없다(`pg_available_extensions`에 없음, `shared_preload_libraries` 비어 있음). 컨테이너를 바꾸지 않고
  "설치되지 않음" 경로를 확인했다: 노드 보조 글자 "설치되지 않음", 하위 폴더 없음, 새 작업…·기록 보기가 꺼지고 도구 설명이 이유를 알림.
  pg_cron 문은 별도 데이터베이스 `chr_sched_cron_stub`에 pg_cron 1.6과 같은 시그니처의 대역(`cron.job`, `cron.job_run_details`, `cron.schedule` 두 가지,
  `schedule_in_database`, `alter_job`, `unschedule`)을 만들어 Chromite가 만드는 문(이름 있는·없는 새 작업, 사용 안 함으로 새 작업, 다른 데이터베이스, 고치기, 사용,
  삭제)과 상태·기록 읽기 문이 그 시그니처에 맞게 실행되는지 psql로 확인했다(실제 pg_cron 동작은 확인하지 못했다).
- **화면:** 한국어(OS 기본)·영어(`-nl en`), 라이트·다크에서 트리, 메뉴, 창, 미리 보기, 문서 탭을 창 단위로 찍어 확인했다.

## 남긴 것

- Oracle: 일정·프로그램 만들기/고치기, 체인, 인수가 있는 작업(작업 인수 편집), 작업 클래스·창, EXECUTABLE·SQL_SCRIPT 등 다른 작업 유형 편집,
  이름 있는 일정을 쓰는 작업의 일정 바꾸기, 스케줄러 상태 바꾸기(job_queue_processes는 시스템 설정).
- pg_cron: 실제 pg_cron이 있는 서버에서의 확인, `cron.timezone` 표시, `cron.job_run_details` 정리, 다른 사용자 작업 표시(슈퍼유저만 보임).
- MySQL: 이벤트 실행 기록(서버에 없음), 이벤트 정의자(DEFINER) 바꾸기.
- 쿼리 창으로 연 pg_cron 스크립트는 연결의 기본 데이터베이스에서 열린다(pg_cron이 다른 데이터베이스에 있으면 쿼리 창에서 데이터베이스를 바꿔야 한다).
- SQL Server 에이전트 창과의 공통화(`AgentObjectDialog` → `SchedulerScriptDialog`)는 PR #83이 들어간 뒤 따로.

## 변경 이력

- 2026-11-07 최초 작성: Oracle 스케줄러(일정, 작업 실행 기록, 실행 중인 작업, 작업 창·명령), pg_cron 노드와 작업, MySQL/MariaDB 이벤트 창·명령·이벤트 스케줄러 상태.
- 2026-12-05 pgAgent가 없는 데이터베이스의 관리 > 작업은 빈 목록: 표가 있는지 카탈로그에서 먼저 보고 없으면 읽지 않는다. 작업 폴더를 연 채 새로 고칠
  때마다 42P01 오류 대화상자가 뜨던 것(앱 변경 255, "설계 결정과 이유"의 "pgAgent가 없는 데이터베이스").
- 2026-12-06 pgAgent 작업·단계·일정을 이름으로 찾을 때 이름으로 거름(새 이름 고르기가 끝나지 않던 것), "새 작업"은 작업 표를 찾은 데이터베이스에서만,
  읽기 오류는 모델의 대화상자 대신 탐색기가 알림(앱 변경 264, "설계 결정과 이유"의 "pgAgent 작업 이름 조회").
- 2026-12-06 `PostgreJob`이 `DBPNamedObject2`를 선언: "새 작업"이 이름을 넣지 못해 늘 실패하던 것, 이름 바꾸기 뒤 탐색기에 옛 이름이 남던 것
  (앱 변경 264, 같은 항목의 "작업 이름 넣기").
- 2026-12-20 MySQL 이벤트 창의 상태 칸이 서버의 상태를 그대로 고르고 모르는 상태를 절로 바꾸지 않음, 간격 값에 따옴표를 한 번만 붙임
  (결함 550, `chromite/defect-550-mysql-event-dialog`, "설계 결정과 이유"의 "MySQL 이벤트 상태와 간격 값"). 회귀 테스트는 실행하지 않았다.
  영향받을 수 있는 기능: MySQL·MariaDB 새 이벤트·이벤트 속성 창의 상태 칸과 만든 문장(일정 절, 상태 절).
- 2026-12-20 이벤트 속성 창의 일정 변경 글이 세션의 시간대를 사용자 변수에 담고 `ALTER EVENT` 뒤에 되돌림(결함 554,
  `chromite/defect-554-mysql-sequence-use-time-zone`, "설계 결정과 이유"의 "MySQL 이벤트 시간대"). 회귀 테스트는 실행하지 않았다. 영향받을 수 있는 기능:
  MySQL·MariaDB 이벤트 속성 창에서 일정을 바꾼 미리 보기·실행·쿼리 창으로 열기·스크립트의 글(문장 둘이 더해짐).
- 2026-12-21 pgAgent 작업·단계·일정의 이름 속성이 `PostgreJobNameTransformer`를 선언: "새 작업" 등의 이름 대화상자가 이름(`pga_job` 등의 글 값)을
  소문자로 바꾸던 것(결함 680, [swing-create-objects.md](swing-create-objects.md) "식별자가 아닌 이름"). 회귀 테스트는 실행하지 않았다. 영향받을 수
  있는 기능: pgAgent 작업·단계·일정의 New와 속성 편집.
- 2026-12-27 pg_cron 문의 실행이 자동 커밋으로 되돌리지 않음(작업 814, `chromite/task-814-cron-rollback`): 취소의 롤백이 실패하면 이미 실행한 문이 커밋되던 것. 답이 오지 않은 커밋도 그렇게
  알린다. 회귀 테스트는 실행하지 않았다. 영향받을 수 있는 기능: pg_cron 작업의 만들기·바꾸기·사용·사용 안 함·삭제.
- 2026-12-27 취소한 실행이 정상으로 돌아가 "사용으로 바꿨습니다"·`completed: true`라고 하던 것, Oracle 작업 속성을 호출마다 한 블록으로(작업 838, `chromite/task-838-job-cancel`), 위 "실행 중 취소".
  회귀 테스트는 실행하지 않았다. 영향받을 수 있는 기능: 작업·이벤트·경고·운영자의 저장, 사용·사용 안 함·실행·중지·삭제, Chromite Agent의 작업 도구, 백업·복원 창의 끝 표시.
- 2026-12-27 실패가 앞에 적용된 문을 알리고, 열려 있는 창이 적용한 문을 다시 보내지 않음(작업 847, `chromite/task-847-task-window-end`), 위 "실행 중 취소". 회귀 테스트는 실행하지 않았다.
  영향받을 수 있는 기능: Oracle 작업·MySQL 이벤트·pg_cron 작업 창의 확인과 스크립트 단추.
