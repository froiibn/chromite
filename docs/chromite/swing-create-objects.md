# Swing 새 개체 만들기 (Object Explorer "New &lt;종류&gt;…", 새 데이터베이스, 틀, Oracle 디자이너)

## 목적

SWT 전수 조사 4순위 B7 "개체 만들기"를 옮긴다. 줄은 [swt-parity/C-navigator-tools.md](swt-parity/C-navigator-tools.md) 14,
[swt-parity/D-db-specific.md](swt-parity/D-db-specific.md) P13·P14·P15·S9·M6·M9·M11·O17·O18,
[swt-parity/B-editors.md](swt-parity/B-editors.md) E9다.

- **C-14:** 개체 탐색기의 모든 폴더에서 그 폴더가 담는 종류의 "New &lt;종류&gt;…"(SWT 탐색기의 "Create New …").
- **P13·S9·M6:** 새 데이터베이스 대화상자(PostgreSQL 소유자·템플릿·인코딩·LC_COLLATE·LC_CTYPE·테이블스페이스,
  SQL Server 소유자·정렬 규칙·복구 모델, MySQL/MariaDB 문자 집합·정렬 규칙).
- **P14:** PostgreSQL 새 스키마(소유자)·테이블스페이스(소유자·위치·옵션)·확장(설치할 수 있는 확장 목록, 스키마). 확장 제거는 이미 있는
  탐색기 Delete(`DROP EXTENSION … CASCADE`, swing-explorer-object-actions.md)다.
- **P15·M9·M11·O17:** 시퀀스·트리거·패키지·형식(그리고 PostgreSQL 이벤트 트리거·행 보안 정책, SQL Server DDL 트리거, Oracle 스키마 트리거·큐)의
  CREATE 틀을 쿼리 창에 연다(New View와 같은 길).
- **O18:** 테이블 디자이너의 Oracle 인덱스·외래 키·CHECK(전에는 열만 됨).
- **B-E9:** 개체 만들기 대화상자. 시퀀스는 위 틀로, 열·제약·외래 키·인덱스는 테이블 디자이너로 된다. 사전(가상 모델 설명 열)은 남겼다("남긴 것").

이 기능은 개체 탐색기의 폴더와 객체 관리자가 있는 모든 드라이버에서 "이름만" 대화상자로 동작한다(100개가 넘는 JDBC 데이터베이스 중
객체 관리자가 있는 것). 데이터베이스·스키마 대화상자와 틀은 PostgreSQL, SQL Server, MySQL/MariaDB, Oracle 네 방언에 있고,
Altibase 계열([altibase.md](altibase.md))은 프로시저·함수·타입세트·시퀀스 틀이 있다(아래 "Altibase 계열 틀").

## 화면

| 폴더 | 메뉴 항목(예) | 하는 일 |
|---|---|---|
| 연결의 Databases (PostgreSQL, SQL Server, MySQL/MariaDB) | **New Database…** | 대화상자 → 스크립트 미리 보기 → 실행 |
| PostgreSQL 데이터베이스의 Schemas, Tablespaces, Extensions | **New Schema… / New Tablespace… / New Extension…** | 대화상자 → 미리 보기 → 실행 |
| Altibase 계열(Altibase, ShardSphere) Storage > Tablespaces, 디스크 데이터·임시 테이블스페이스의 Data Files | **New Tablespace… / New Data File…** | 대화상자(종류, 데이터 파일, 크기·자동 확장 MB) → 미리 보기 → 실행([altibase.md](altibase.md) "테이블스페이스 관리") |
| Oracle Storage > Tablespaces, 스몰파일 테이블스페이스의 Files(SYSTEM·SYSAUX·기본·활성 언두 제외) | **New Tablespace… / New Data File…** | 대화상자(종류 영구·임시·언두, 빅파일, 데이터 파일, 크기·자동 확장 MB) → 미리 보기 → 실행([oracle-storage.md](oracle-storage.md)) |
| SQL Server 데이터베이스의 Storage > Filegroups, 파일 그룹의 Files, Storage > Log Files | **New Filegroup… / New File… / New Log File…** | 이름 대화상자 / 대화상자(이름, 파일, 크기·자동 증가·증가 MB/%·최대 크기 MB) → 미리 보기 → 실행([mssql-storage.md](mssql-storage.md)) |
| 시퀀스 폴더 (네 방언, MariaDB, Altibase 계열) | **New Sequence…** | CREATE 틀을 새 쿼리 창에 |
| Altibase 계열 스키마의 Procedures, Functions | **New Procedure… / New Function…** | CREATE 틀을 새 쿼리 창에(다른 방언의 루틴 폴더와 같은 항목, [swing-source-editor.md](swing-source-editor.md)) |
| Altibase 계열 스키마의 Typesets | **New Typeset…** | 틀(레코드 형식과 그 표 형식) |
| 테이블의 Triggers, 스키마의 모든 트리거 폴더 | **New Trigger…** | 틀(테이블 폴더는 그 테이블, 스키마 폴더는 고칠 자리 표시 이름) |
| SQL Server 데이터베이스 트리거, Oracle 스키마 트리거 | **New Database Trigger… / New Schema Trigger…**(드라이버의 종류 이름) | DDL 트리거 틀 |
| PostgreSQL 이벤트 트리거, 테이블의 Policies | **New Event Trigger… / New Policy…** | 틀 |
| PostgreSQL 데이터베이스의 System Info ▸ Foreign data wrappers | **New Foreign data wrapper…** | 틀(확장, 외부 서버, 현재 사용자의 사용자 매핑, 아래 "PostgreSQL 외부 데이터 래퍼 틀") |
| Oracle·MariaDB Packages | **New Package…** | 명세와 본문 틀 |
| PostgreSQL·SQL Server·Oracle Types | **New Type…** | 틀(복합 형식, 별칭 형식, OBJECT 형식) |
| Oracle Queues | **New Queue…** | `DBMS_AQADM` 틀(큐 테이블, 큐, 시작) |
| Altibase 계열(Altibase, ShardSphere) Global metadata ▸ Jobs | **New Job…** | 대화상자(이름, 프로시저, 시작, 끝, 주기 수·단위, 사용, 주석) → 미리 보기 → 실행([altibase.md](altibase.md) "작업 만들기·바꾸기·삭제") |
| Altibase 계열 스키마의 Queues(큐 테이블) | **New Queue…** | 대화상자(이름, 메시지 크기 바이트) → 미리 보기 → 실행([altibase.md](altibase.md) "큐") |
| ShardSphere 스키마 ▸ 스트림의 Stream Tables / Continuous Tables / Continuous Queries, System Info ▸ ShardSphere ▸ Stream Functions | **New Stream Table… / New Continuous Table…·New Continuous Stream Table… / New Continuous Query… / New Stream Function…** | CREATE 틀을 새 쿼리 창에(서버 확장의 틀, [shardsphere.md](shardsphere.md) "스트림 명령", [altibase.md](altibase.md) "확장 객체의 명령 자리") |
| 테이블의 Columns, Constraints/Keys, Foreign Keys, Indexes | **New Column… / New Index…** 등 | 테이블 디자이너를 연다 |
| 그 밖에 객체 관리자가 있는 폴더 | **New &lt;종류&gt;…** | 이름 대화상자 → 미리 보기 → 실행 |

- 메뉴 항목은 하나이고 이름이 폴더의 종류를 따른다(종류 이름은 드라이버 번들의 탐색기 이름이라 한국어 화면에서는 "새 시퀀스").
  New View…/New Procedure… 바로 아래에 있고, 맞는 폴더에서만 보인다(SQL Server 에이전트 항목과 같은 방식).
- New Table·New View·New Procedure·New Function·보안 주체(New Login/User/Role)·MySQL 이벤트(New Event)처럼 따로 항목이 있는 폴더에는
  나오지 않는다.
- New Table은 테이블 디자이너다. ShardSphere 일반 서버의 새 테이블은 Table 탭에서 TTL도 함께 준다
  ([swing-table-designer.md](swing-table-designer.md) "새 테이블의 TTL").
- 대화상자의 "(기본값)"이나 빈 칸은 문장에 넣지 않는다(서버나 템플릿의 값). 대화상자 아래에 그렇게 적었다.
- 대화상자의 OK 다음은 언제나 스크립트 미리 보기다(복사, 쿼리 창에서 열기, 실행, **취소가 기본 단추**). DDL을 바로 커밋하는 DB
  (MySQL·MariaDB·Oracle)는 머리글에 "롤백할 수 없습니다" 줄이 붙는다. 실행을 고르면 그 연결에 커밋하지 않은 트랜잭션이 있을 때
  커밋 / 롤백 / 취소를 먼저 묻는다.
- 틀은 실행하지 않고 쿼리 창에 열린다. 실행(F5)이 끝날 때마다 그 폴더를 다시 읽어 새 개체가 트리에 나타난다(New View와 같음).
- 화면 문구는 `CreateObjectMessages`(영어 기본, `_ko` 한국어)다.

## 구조

| 클래스 | 역할 |
|---|---|
| `NewObjectCommands` (새) | 메뉴 항목 하나, 폴더 → 길(틀·디자이너·대화상자) 판단, 실행. 탐색기에는 항목 넣기와 `update`만 |
| `NewObjectDialogs` (새) | 데이터베이스·스키마·테이블스페이스·확장·이름 대화상자, 목록 읽기, 새 모델 객체에 값 넣기(`Configurer`), SQL Server 추가 문장 명령 |
| `SourceScripts` (고침) | `getTemplateKind`와 틀 문장(`getObjectTemplate`). `NewObjectKind`에 SEQUENCE·TRIGGER·DATABASE_TRIGGER·EVENT_TRIGGER·POLICY·PACKAGE·TYPE·QUEUE·TYPESET. 방언 `ALTIBASE`와 그 틀 종류(`ALTIBASE_KINDS`, `isOffered`) |
| `AltibaseSequenceManager` (모델, 고침) | `canCreateObject`: Altibase 계열 스키마에서 만들 수 있음(부모 `GenericSequenceManager`는 거절) |
| `ExplorerObjectCommands` (고침) | 미리 보기·트랜잭션 질문·실행 경로(`runChange`)와 `Change`·`ChangeBuilder`·`createCommandContext`를 패키지 안에 엶 |
| `DesignerDialogs` (고침) | 폼 도우미(`addRow`, `showDialog`, `error`)를 패키지 안에 엶. `showDialog`는 폼 최소 너비 480, 주인 창 가운데(2026-11-16, 아래 "대화상자 크기와 위치") |
| `NumberInputFilter` (새, 2026-11-16) | 저장소 대화상자와 앱의 다른 숫자 칸의 문서 필터(아래 "숫자 칸") |
| `design.OracleTableDesignerDriver` (새) | Oracle 인덱스·외래 키·CHECK의 드라이버 부분. `plugin.xml`에 `OracleTableBase` 어댑터 |
| `TableDesignerPanel` (고침) | 저장 전 열린 트랜잭션 질문 |
| `TableDesignSession` (고침) | 키·인덱스·외래 키 채우기가 실패하면 만든 객체를 거둠(`discardNew`) |
| `internal.CreateObjectMessages` (새) | 화면 문구(`.properties`, `_ko.properties`) |
| `ObjectExplorerPanel` (연결 지점) | `NewObjectCommands`를 만들고 메뉴에 넣고 선택이 바뀌면 `update` |
| `PostgreDatabase`·`PostgreDatabaseManager` (모델, 고침) | `setCollate`/`setCtype`, CREATE DATABASE의 `LC_COLLATE`·`LC_CTYPE` |
| `SQLServerDatabase` (모델, 고침) | `getCollationNames`: 정렬 규칙 목록(`sys.fn_helpcollations()`, 이미 읽던 목록)을 공개 |

흐름(대화상자·이름 길): 탐색기 메뉴 → (EDT) 진행 대화상자에서 목록 읽기 → 대화상자 → `ExplorerObjectCommands.runChange`:
작업 스레드에서 원자적 명령 묶음(`AbstractCommandContext(context, true)`)에 객체 관리자 `createNewObject`(`OPTION_SKIP_CONFIGURATION`) →
`Configurer`가 값 넣기 → 실행 동작으로 스크립트 → 미리 보기 → 열린 트랜잭션 질문 → `saveChanges`. 저장 뒤 `CreateObjectReflector`가
모델 캐시에 넣고 객체 추가 이벤트를 보내 탐색기에 노드가 생긴다.

## SWT에서 옮긴 것 (근거, 커밋 `263b8ddb45`)

| SWT | Swing |
|---|---|
| `NavigatorHandlerObjectCreateNew`(폴더 자식 종류의 `DBEObjectMaker`가 있으면 "Create New") | `NewObjectCommands.getTarget`(같은 조건 + 길 나누기) |
| `PostgreDatabaseConfigurator`·`PostgreCreateDatabaseDialog`(이름, 소유자, 템플릿, 인코딩, 테이블스페이스) | `NewObjectDialogs.askPostgreDatabase`(같은 setter, LC_COLLATE·LC_CTYPE 더함) |
| `SQLServerDatabaseConfigurator`·`SQLServerCreateDatabaseDialog`(이름만) | `askSqlServerDatabase`(이름 + 소유자·정렬 규칙·복구 모델) |
| `MySQLCatalogConfigurator`·`MySQLCreateDatabaseDialog`(이름, 문자 집합, 정렬 규칙) | `askMySQLDatabase` |
| `PostgreSchemaConfigurator`·`PostgreCreateSchemaDialog`(이름, 소유자) | `askPostgreSchema` |
| `PostgreTablespaceConfigurator`·`PostgreCreateTablespaceDialog`(이름, 소유자, 위치, 옵션) | `askPostgreTablespace` |
| `PostgreExtensionConfigurator`·`PostgreCreateExtensionDialog`(설치할 확장 표, 스키마) | `askPostgreExtension`(이미 설치된 확장은 뺌) |
| `PostgreSequenceConfigurator`(`CreateSequencePage`), `MySQLSequenceConfigurator`, `OracleSequenceConfigurator` | SEQUENCE 틀 |
| `PostgreTriggerConfigurator`(`PostgreTriggerEditPage`: 이름, 트리거 함수), `MySQLTriggerConfigurator`, `OracleTableTriggerConfigurator` | TRIGGER 틀(PostgreSQL은 트리거 함수까지) |
| `PostgreEventTriggerConfigurator`(이름, 이벤트, 함수), `PropertyObjectConfigurator`(정책) | EVENT_TRIGGER·POLICY 틀 |
| `OraclePackageConfigurator`, `OracleDataTypeConfigurator`, `OracleQueueConfigurator` | PACKAGE·TYPE·QUEUE 틀 |
| `OracleIndexConfigurator`, `OracleForeignKeyConfigurator`, `OracleConstraintConfigurator` | `OracleTableDesignerDriver` |
| `AltibaseProcedureConfigurator`(`CreateProcedurePage`: 이름, 프로시저/함수), `AltibaseTypesetConfigurator`(`CreateTypesetPage`: 이름), `AltibaseSequenceConfigurator`(이름) | Altibase 계열 PROCEDURE·FUNCTION·TYPESET·SEQUENCE 틀. 시퀀스 구성기는 SWT에서도 메뉴에 나오지 않았다(관리자가 만들기를 거절) |

## 설계 결정과 이유

- **메뉴 항목 하나, 이름은 폴더의 종류.** 종류마다 항목을 두면 메뉴가 끝없이 길어진다. SWT도 "Create New &lt;종류&gt;"
  하나였다. 맞지 않는 폴더에서는 숨긴다(꺼진 항목을 늘 두면 다른 기능 항목과 섞여 길어짐). 같은 메뉴를 고치는 다른 작업(B8 탐색기)과
  겹치지 않게 탐색기에는 세 줄만 넣었다.
- **본문이 필요한 종류는 틀.** 트리거 함수, 패키지 본문, 형식의 속성은 어차피 사용자가 써야 한다. SWT 구성기는 이름만 받고 모델 기본값으로
  만든 뒤 개체 편집기를 열었다(Swing에는 그 편집기가 없음). 그래서 New View처럼 실행할 수 있는 틀을 쿼리 창에 연다. 틀은 습관처럼
  F5를 눌러도 해가 없게 만들었다:
  - `OR REPLACE`를 쓰지 않는다. 이름 확인은 그 폴더 안만 보므로(예: Oracle 트리거 이름은 스키마 전체에서 하나) 다른 개체를 덮어쓸 수 있다.
    PostgreSQL 트리거 함수(`<이름>_fn`)도 `CREATE FUNCTION`이라 같은 이름이 있으면 실패한다.
  - 트리거 본문은 아무것도 바꾸지 않는다(BEFORE … `RETURN NEW`, `NULL;`, 빈 `BEGIN END`, AFTER … `SET NOCOUNT ON`).
  - 뷰의 트리거는 틀을 주지 않는다. 뷰는 INSTEAD OF 트리거만 받는데, 빈 본문이면 INSERT한 행을 말없이 버린다.
  - 스키마 수준 트리거 폴더는 테이블을 고를 수 없어 자리 표시 이름(`table_name`, `TableName`, `TABLE_NAME`)을 쓴다. 고치지 않고 실행하면 실패한다.
  - 행 보안 정책은 `FOR SELECT … USING (true)`(행 보안이 켜진 테이블에서도 읽기만 허용).
  - PostgreSQL 10 이하는 `EXECUTE PROCEDURE`, 11 이상은 `EXECUTE FUNCTION`.
  - 이벤트 트리거 함수는 `public` 스키마에 둔다(이벤트 트리거는 데이터베이스 수준이라 폴더에 스키마가 없음).
- **테이블 자식 폴더는 테이블 디자이너.** 열·키·외래 키·인덱스·CHECK 관리자는 테이블을 컨테이너로 받고 열 구성이 필요하다.
  디자이너가 이미 그 대화상자와 저장 흐름을 가지고 있으므로 연다(SSMS의 New Column…도 디자이너). 디자이너 안에서 추가 단추를 누른다.
  스키마의 "모든 인덱스" 같은 폴더(컨테이너가 스키마)는 관리자가 받지 못하므로 항목을 보이지 않는다.
- **대화상자 길은 모델 객체 관리자.** 문장은 드라이버 관리자가 만들어 SWT와 같다(예: `PostgreSchemaManager`가 현재 사용자와 다른 소유자만
  `AUTHORIZATION`을 쓴다). 원자적 명령 묶음이라 미리 보기에서 취소하면 모델에 아무것도 남지 않고, 실행 경로는 삭제·이름 바꾸기와 같아
  미리 보기·트랜잭션 질문·연결이 끊겼을 때 다시 시도가 같다.
- **이름만 길에서 빼는 종류.** 뷰·루틴·테이블·트리거·패키지·형식·별칭(SQL Server 시노님은 대상이 필요)은 이름만으로 맞는
  문장이 나오지 않는다(예: `CREATE SYNONYM x FOR null`). MySQL 이벤트는 작업 스케줄러가, Oracle 스키마는 사용자(보안)가 만든다
  (모델은 암호 없는 `CREATE USER`를 만든다). 틀이 없는 드라이버의 시퀀스는 관리자 기본값으로 `CREATE SEQUENCE`가 되므로 이름만 길에
  남겼다(관리자가 만들 수 있다고 할 때만, `canCreateObject`. Generic 시퀀스 관리자는 아니라고 해서 항목이 없다).
  모델이 이름 대화상자가 묻지 않는 필수 값(`@Property(required = true)`, 이름과 필수 암호 말고)을 선언한 종류도 뺀다
  (`NewObjectDialogs.hasUnaskedRequiredValue`, 2026-11-08: Exasol CONNECTION의 연결 문자열, [password-handling.md](password-handling.md)).
  모델 클래스가 이름을 받지 못하는 종류(`DBPNamedObject2`가 아닌 것)도 뺀다(`NewObjectDialogs.canSetName`, 아래 "이름을 받지 못하는 종류").
- **PostgreSQL 스키마 소유자.** `PostgreSchemaManager`가 현재 연결 사용자와 같은 소유자는 `AUTHORIZATION`을 빼는데,
  연결 대화상자에서 입력한 사용자 이름은 연결 설정에 저장되지 않아(비밀번호를 저장하지 않는 연결) 같은 사용자여도 `AUTHORIZATION`이 붙는다.
  결과는 같다.
- **"(기본값)"은 문장에서 뺀다.** SWT는 소유자·인코딩·테이블스페이스를 현재 DB 값으로 미리 골라 늘 문장에 넣었다. 빼도 결과가 같고
  스크립트에 사용자가 바꾼 값만 보인다. 예외: PostgreSQL 테이블스페이스는 모델 문장이 `OWNER`를 늘 쓰므로 SWT처럼 현재 DB 소유자를 미리 고른다.
- **SQL Server 새 데이터베이스.** 모델은 `CREATE DATABASE [이름];`만 쓴다. SSMS 새 데이터베이스의 일반 페이지처럼 소유자·정렬 규칙·
  복구 모델을 받아 같은 객체의 추가 명령이 `ALTER DATABASE … COLLATE`, `ALTER AUTHORIZATION ON DATABASE::… TO …`,
  `ALTER DATABASE … SET RECOVERY …`를 잇는다. `CREATE DATABASE`는 사용자 트랜잭션 안에서 실행할 수 없으므로(Msg 226) 추가 명령이
  `OPTION_AVOID_TRANSACTIONS`로 저장을 자동 커밋으로 한다(추가 문장이 없어도 넣음). 정렬 규칙은 목록에 있는 이름만 받는다(식별자 글자만).
- **PostgreSQL LC_COLLATE·LC_CTYPE.** SWT 대화상자에는 없었다. 모델에 이미 읽기용 필드(`datcollate`, `datctype`)가 있어 setter만 더하고
  관리자가 새 DB의 CREATE에 쓴다. 목록은 `pg_collation`의 로캘이고 직접 쓸 수도 있다. 템플릿과 다른 로캘은 서버가 template0을 요구한다
  (오류 메시지가 알려 줌).
- **트랜잭션(사용자 규칙 "트랜잭션 안전").** 대화상자 길은 `ExplorerObjectCommands`의 질문을 그대로 쓴다. 테이블 디자이너 저장은 전에
  묻지 않았다: 저장 경로(`AbstractCommandContext.saveChanges`)는 명령마다 커밋하고 MySQL·Oracle DDL은 암묵 커밋이므로, 수동 커밋 연결의
  열린 트랜잭션이 함께 커밋될 수 있었다. 미리 보기에서 실행을 고른 뒤 같은 질문(`ExitTransactionCheck.confirmObjectChange`)을 하게 했다.
  틀은 실행하지 않고 쿼리 창에 여므로 이 질문이 없다. 쿼리 창에서 실행하는 DDL은 사용자가 쓴 다른 문장과 같다("남긴 것").
- **Oracle 외래 키 규칙.** Oracle은 `ON DELETE CASCADE`·`SET NULL`만 받고 `ON UPDATE`가 없다(`OracleTableForeignKey.setUpdateRule`은 무시).
  SWT 설정기는 다섯 규칙을 보여 RESTRICT·SET DEFAULT를 고르면 서버가 거절했다. 공통 대화상자는 그대로 두고 드라이버가 추가할 때 이유와
  함께 거절한다. 디자이너는 관리자가 새 객체를 명령 묶음과 캐시에 넣은 뒤 드라이버가 채우므로, 채우기가 실패하면 그 객체를 지우는 명령으로
  거둔다(`TableDesignSession.discardNew`, 만들기와 지우기 명령이 합쳐져 아무것도 저장되지 않음). 키·인덱스·외래 키 모두 같다.

## upstream 대비 변경점

- 모델 `PostgreDatabase`: `setCollate`, `setCtype` 추가. `PostgreDatabaseManager`: 새 DB의 `LC_COLLATE`·`LC_CTYPE`.
- 모델 `SQLServerDatabase`: `getCollationNames` 추가(이미 있던 비공개 목록을 복사해 돌려줌).
- 모델 `PostgreSchemaManager`: 소유자 ID가 0(고르지 않음)이면 `AUTHORIZATION`을 쓰지 않음(전에는 `AUTHORIZATION public`).
- `ext.mysql` `plugin.xml`: MariaDB 시퀀스 항목 이름을 단수 키 `tree.sequence.node.name`(영어 "Sequence", 한국어 "시퀀스", 다른 언어는 영어로
  보임)으로. upstream은 폴더 이름 키(복수)를 썼다.
- SWT 구성기 대화상자 대신 Swing 대화상자·틀. 위 설계 결정.
- 모델 `ExasolUserManager`: 새 사용자의 고정 암호 `"password"`를 없앰. 빈 암호의 CREATE·ALTER는 거절. 암호 따옴표 처리, 쿼리 관리자 기록 끄기.
  `ExasolUser.getPassword`는 `password = true, required = true`(아래 "새 사용자의 암호").
- 모델 `MimerProgram`: 암호를 필수로 선언, 빈 암호의 `CREATE IDENT … AS PROGRAM`은 거절. `MimerProgramManager`: CREATE의 기록 끄기.
- 모델 `AltibaseSequenceManager`: `canCreateObject`가 Altibase 계열 스키마에서 참(upstream은 `GenericSequenceManager`의 거절을 이어받음).
- 모델 `DB2Schema`·`DB2Sequence`·`DamengSchema`·`HANASchema`·`CubridPrivilage`: `DBPNamedObject2`. `DB2Schema.setName`은 이름에 묶인 캐시를
  다시 만듦. `CubridPrivilage`의 이름 속성은 대문자 값 변환기(`UserNameTransformer`). 위 "되살린 이름만 New".
- 모델 `DamengSchema`·`CubridPrivilage`·`CubridServer`·`SQLServerExtendedProperty`: `DBPSaveableObject`. 위 "만든 뒤의 저장 상태".

## 확인 (2026-11-08)

빌드한 제품 한 벌을 시험 데이터 폴더(`CHROMITE_DATA`)와 작업 공간을 scratch에 두고 영어(`-nl en`)와 한국어로 실행했다. 입력은 앱 안의
드라이버(attach 에이전트)로만 보냈다. Docker 시험 DB에 이 작업의 DB·스키마(`chr_p4_create`, Oracle `CHR_P4C`)를 만들어 쓰고 끝에 지웠다.

| DB | 확인한 것 | 결과 |
|---|---|---|
| PostgreSQL 17 | New Database…(소유자 postgres, 템플릿 template0, UTF8, LC_COLLATE·LC_CTYPE `C`) | 미리 보기 `CREATE DATABASE … OWNER … TEMPLATE … ENCODING … LC_COLLATE = 'C' LC_CTYPE = 'C';`, 취소가 기본. 실행 뒤 pg_database의 소유자·인코딩·로캘이 맞고 트리에 노드가 생김 |
| PostgreSQL | New Schema…(소유자), New Tablespace…(위치 빈 칸이면 오류 문구, 옵션), New Extension…(pg_trgm, public) | 각 미리 보기 뒤 실행, pg_namespace·pg_tablespace(옵션 `seq_page_cost=1.0`, 위치)·pg_extension 확인. 확장 Delete → `DROP EXTENSION pg_trgm CASCADE;` 실행 |
| PostgreSQL | New Sequence…, New Data type…, 테이블 New Trigger…(트리거 함수 + `EXECUTE FUNCTION`), New Policy…, New Event Trigger… | 틀을 F5로 실행해 모두 만들어짐. 두 번째 New Sequence…는 `new_sequence1`. 스키마의 Indexes 폴더에는 항목이 없고 테이블의 Indexes 폴더 New Index…는 디자이너를 엶 |
| SQL Server 2022 | New Database…(소유자 sa, 정렬 규칙 Latin1_General_100_CI_AS, SIMPLE) | 미리 보기 `CREATE DATABASE`, `ALTER DATABASE … COLLATE`, `ALTER AUTHORIZATION`, `SET RECOVERY`. 실행 뒤 sys.databases의 값이 맞음 |
| SQL Server | New Sequence…, New Data Type…, 테이블 New Trigger…, Database triggers New Trigger…(DDL 트리거), 스키마의 Triggers(자리 표시 `dbo.TableName`) | 틀에 `USE`·`GO`, 실행 뒤 sys.sequences·sys.types·sys.triggers 확인. Synonyms 폴더에는 항목이 없음 |
| MariaDB 11.8 | 수동 커밋 연결, 쿼리 창에서 INSERT로 트랜잭션을 연 뒤 New Database…(utf8mb4, utf8mb4_unicode_ci) | 미리 보기 머리글에 DDL 바로 커밋 안내. 실행 → "커밋하지 않은 트랜잭션" 질문(취소가 기본). 취소하면 DB가 생기지 않음, 롤백을 고르면 만들어지고 INSERT는 없어짐 |
| MariaDB | New Sequence…, New Package…(명세·본문, `DELIMITER $$`), 테이블 New Trigger… | 실행 뒤 information_schema에 시퀀스, PACKAGE·PACKAGE BODY, 트리거. Events 폴더에는 작업 스케줄러의 New Event…만 |
| Oracle Free 23ai | New Sequence…, New Queue…(`DBMS_AQADM`), New Type…, New Package…, Schema Triggers New Trigger…(`AFTER DDL ON CHR_P4C.SCHEMA`), 테이블 New Trigger… | 실행 뒤 ALL_OBJECTS에 모두 VALID, ALL_QUEUES에 큐(사용). Schemas 폴더에는 항목이 없음 |
| Oracle | 수동 커밋 연결. 디자이너에서 인덱스(REF_ID), CHECK, 외래 키(먼저 RESTRICT → "Oracle supports ON DELETE CASCADE or SET NULL only" 거절, 다시 CASCADE). 쿼리 창에서 INSERT로 트랜잭션을 연 뒤 저장 | 미리 보기에 세 문장만(거절된 외래 키가 남지 않음), 실행 → 트랜잭션 질문 → 롤백. ALL_CONSTRAINTS·ALL_INDEXES에 세 객체, CHR_P4C 세션에 열린 트랜잭션 없음 |

한국어 화면: 메뉴 "새 데이터베이스…", "새 시퀀스…", 대화상자 문구와 오류("이름을 입력하십시오."), 미리 보기, 트랜잭션 질문을 확인했다.
이름만 대화상자 길은 실행해 보지 못했다: 시험 DB 다섯(Altibase 포함)에서 그 길로 가는 폴더가 없다(남는 관리자는 pgAgent 작업뿐이고 시험
컨테이너에 pgAgent가 없음, Altibase 시퀀스 관리자는 만들 수 없다고 함). 대화상자 길과 다른 점은 이름 입력과 `setName`뿐이다.
시험 중 찾아 고친 것: 디자이너에서 드라이버가 외래 키 규칙을 거절하면 이름 없는 외래 키가 명령 묶음에 남아 다음 저장 스크립트가
"Empty foreign key name"으로 실패했다(`TableDesignSession.discardNew`). MariaDB 시퀀스 폴더의 항목 이름이 복수형이라 "New Sequences…"로
보였다(ext.mysql `plugin.xml`의 항목 이름을 단수 `tree.sequence.node.name`으로). PostgreSQL New Schema…에서 소유자를 "(기본값)"으로 두면
`AUTHORIZATION public`이 나가 "role "public" does not exist"로 실패했다: 소유자 ID 0을 역할 캐시가 PUBLIC 의사 역할로 읽는다. SWT도
연결 설정에 사용자 이름이 없으면 같은 문장이 나갔다. 모델 `PostgreSchemaManager`가 ID 0이면 `AUTHORIZATION`을 쓰지 않는다.

## 새 사용자의 암호 (2026-11-08)

`chromite/exasol-password-fix`(보안). 이름만 대화상자 길에서 고정 암호의 사용자가 만들어지던 것을 고쳤다.

- **증상:** Exasol 연결의 Users 폴더에서 New User…(이름만 대화상자 길, 이 문서 "구조")를 고르면 이름만 받고
  `CREATE USER "이름" IDENTIFIED BY "password"`를 만들었다. 실행하면 누구나 아는 암호의 계정이 생긴다.
  - `ExasolUserManager.createDatabaseObject`(고치기 전 `:69`)가 새 사용자를 암호 `"password"`로 만들었다.
  - `addObjectCreateActions`(`:81`)가 그 값을 따옴표 처리 없이 문장에 넣었다.
- **근본 원인:** SWT에서는 드라이버 UI 구성기(`263b8ddb45`의 `ExasolUserConfigurator`·`ExasolUserDialog`)가 암호를 가려서 받아(LOCAL이면 필수)
  setter로 덮어썼다. Swing의 이름만 길은 구성기를 건너뛰므로(`OPTION_SKIP_CONFIGURATION`) 관리자의 자리 표시 기본값이 그대로 문장이 되었다.
  관리자가 필수 비밀값을 지어내는 곳이면 어디서나 같은 일이 생긴다.
- **전수 조사:** `plugins/`의 `*UserManager`·`*RoleManager`·`*LoginManager`·`*SchemaManager`, 사용자형 객체(`objectType`이 User·Role·Login·Ident·
  Program·Privilege)의 관리자, `IDENTIFIED BY`·`PASSWORD`·`USING` 문자열을 모두 찾아 읽었다.

| 위치 | 새 객체의 암호 | 판단 |
|---|---|---|
| `ext.exasol` `ExasolUserManager` | 고정 `"password"`, 따옴표 처리 없음 | **고침** |
| `ext.mimer` `MimerProgram.buildCreateDDL`(`MimerProgramManager`) | 없으면 빈 암호 `USING ''`. 문서상 필수(클래스 Javadoc) | **고침**: 지어낸(빈) 암호와 같은 원인 |
| `ext.mimer` `MimerUserManager` | 선택 사항, 비면 `USING`을 쓰지 않음(OS 로그인만) | 해당 없음 |
| `ext.cubrid` `CubridUserManager` | 속성에 암호가 있을 때만 `PASSWORD` | 해당 없음 |
| `ext.postgresql` `PostgreRoleManager`, `ext.mssql` `SQLServerLoginManager` | 객체 값, 비면 문장에서 뺌. Swing에서는 보안 편집기가 만듦(swing-security.md) | 해당 없음 |
| `ext.oracle` `OracleSchemaManager` | 객체 값, 비면 뺌. 이름만 길에서 빠진 종류(`OracleSchema`) | 해당 없음 |
| `ext.db2` `DB2RoleManager`, `ext.exasol` `ExasolRoleManager` | 암호 없음 | 해당 없음 |
| `ext.exasol` `ExasolConnectionManager`(CONNECTION 개체) | 사용자와 암호가 둘 다 있을 때만 `USER … IDENTIFIED BY` | 해당 없음 |
| `ext.altibase` `AltibaseSQLDialect.getCreateSchemaQuery` | 암호 = 사용자 이름 | 남김: 부르는 곳이 `InternalDB.createSchemaIfNotExists`뿐이고 `InternalDB`의 하위 클래스가 없다(서버 제품용) |
| `ext.oracle` `OracleSQLDialect.getCreateSchemaQuery` | 임의 암호(`SecurityUtils.generatePassword`) | 남김: 같은 이유 |
| `ext.exasol` `ExasolUtils.getConnectionDdl` | `'<password>'` 자리 표시(CONNECTION의 DDL 보기) | 해당 없음(사용자 DDL이 아님) |

- **고친 것:**
  - **모델(Exasol):** `ExasolUserManager`는 암호를 지어내지 않는다(빈 값). LOCAL 사용자의 CREATE와 암호를 바꾸는 ALTER는 암호가 비면
    `DBException`("A password is required for the local user …")으로 문장을 만들지 않는다. 그래서 대화상자가 없는 경로(다른 호출자)도
    고정 암호의 사용자를 만들 수 없다.
    - 암호는 `"…"`로 감싸고 안의 `"`를 두 번 쓴다. `DBUtils.getQuotedIdentifier`는 이미 따옴표로 싸인 글을 그대로 두므로 쓰지 않았다.
    - 암호가 든 명령은 쿼리 관리자 기록을 끈다(`setDisableSessionLogging`, PostgreSQL 역할·SQL Server 로그인 관리자와 같음).
    - `ExasolUser.getPassword`를 `@Property(password = true, required = true)`로 선언했다.
  - **모델(Mimer):** `MimerProgram.getPassword`를 필수로 선언했다. `buildCreateDDL`은 빈 암호를 거절하고, `MimerProgramManager`는 CREATE의 기록을 끈다.
  - **Swing(`NewObjectDialogs`):** 이름 대화상자가 그 종류의 필수 암호 속성(`password = true, required = true`, 편집 가능)을 보면
    암호와 암호 확인을 `JPasswordField`로 받는다. 비었거나 서로 다르면 OK가 오류 줄을 보인다("Enter a password." / "The passwords do not match.").
    - 드라이버마다 대화상자를 두지 않고 모델의 선언을 본다. ui.swing이 ext.exasol에 의존하지 않고, 같은 선언을 한 다른 드라이버에도 적용된다.
    - 선택 사항인 암호(Mimer 사용자, Exasol CONNECTION 등)는 묻지 않는다. 관리자가 문장에서 빼므로 지어낸 값이 나가지 않는다.
    - 값은 속성 설명자(`ObjectPropertyDescriptor.writeValue`)로 넣는다.
  - **미리 보기에서 가리기(`ExplorerObjectCommands.Secrets`):** 스크립트를 만드는 동안 새 객체에는 `********`가 들어간다. 그래서 미리 보기·
    복사·쿼리 창으로 열기에는 실제 암호가 나가지 않는다(보안 편집기의 `SecurityStatement#displaySql`과 같은 방식). 실행을 고르면 저장 직전에
    실제 암호를 넣고(`reveal`), 저장이 끝나면 성공·실패와 관계없이 지운다(`clear`). 저장 경로는 실행 동작을 객체에서 다시 만들기 때문에 이렇게 할 수 있다.
- **확인 (2026-11-08):** Exasol 서버가 없다. 빌드한 제품 한 벌을 `CHROMITE_DATA`와 작업 공간을 scratch에 두고 영어(`-nl en`)와 한국어(`-nl ko`)로
  실행했고, 입력은 앱 안의 드라이버(attach 에이전트)로만 보냈다.
  - 시험 방법: 에이전트가 연결하지 않은 Exasol 데이터 소스를 만들었다(드라이버의 데이터 소스 설명자 + 연결 없는 `ExasolDataSource`, 등록하지 않음).
    그 위에서 실제 `NewObjectCommands.create`(이름 대화상자 → 객체 관리자 → 스크립트 미리 보기)를 실행했다.
  - 실제 관리자·대화상자 메서드를 직접 부르는 확인도 했다. 시험 암호는 실행할 때마다 임의로 만들었고 `"`를 하나 넣었다.

| 확인한 것 | 결과 |
|---|---|
| 대화상자 | 이름·암호·암호 확인(가림). 암호 없이 OK → "Enter a password." / "암호를 입력하십시오.". 다르게 입력 → "The passwords do not match." / "두 암호가 다릅니다." |
| 미리 보기 | `CREATE USER chr_g2_user IDENTIFIED  BY "********";`, 기본 단추 Cancel / 취소. 취소하면 아무것도 남지 않음 |
| 저장 때의 문장(`reveal`) | 임의 암호가 `"`를 두 번 쓴 형태로 들어감. 명령의 `isDisableSessionLogging` = true. 저장 뒤(`clear`) 객체의 암호는 빈 값 |
| 대화상자 없이 관리자로 만든 사용자 | `A password is required for the local user CHR_G2_NOASK`로 거절(문장 없음) |
| Mimer 프로그램 | 빈 암호 → `A password is required for the program ident CHR_G2_PROG`로 거절. 암호가 있으면 `CREATE IDENT "CHR_G2_PROG" AS PROGRAM USING '…'` |
| 필수 암호 속성 찾기 | ExasolUser·MimerProgram은 찾음. MimerUser·ExasolConnection(선택 사항)은 없음(이름만) |

  - 실제 Exasol·Mimer 서버에서 실행해 보지는 못했다.
  - 연결 없는 데이터 소스라 미리 보기 전에 드라이버 파일 다운로드 질문이 떴고 Cancel을 눌렀다. DDL 커밋 여부를 읽으려고 세션을 여는 단계다.
    서버가 있는 실제 연결에서는 나오지 않는다.

## 대화상자 크기와 위치 (2026-11-16, 앱 변경 #132)

사용자 요청(26.1.1 테이블스페이스 관리를 써 보고, 오류가 아니라 개선): "팝업은 크기를 좀더 키워서 화면 중앙에 나타나게 한다".

- **원인(코드):** `DesignerDialogs.showDialog`가 대화상자를 내용 크기로 `pack`하고 넘겨받은 컴포넌트 가운데에 놓았다(`setLocationRelativeTo(owner)`).
  Object Explorer 명령은 탐색기 패널을 넘기므로 창 왼쪽, 탐색기 위에 떴다. Altibase·Oracle 저장소 대화상자는 28칸 글 칸에 맞춰 폭이 463(150%에서 약 695 px)이었다.
- **고친 곳:** `showDialog` 한 곳. 폼 최소 너비 480(배율 1, [design-spec.md](design-spec.md) "폼 대화상자의 최소 너비와 위치")과 주인 창 가운데
  (`setLocationRelativeTo(dialog.getOwner())`). 크기 조절 가능 여부는 그대로(JDialog 기본, 조절 가능), 칸은 전처럼 가로로 늘어난다.
- **같은 흐름의 다른 창(코드와 측정, 150%, 메인 창 1280×800 가운데 640,296):**

| 창 | 전 | 지금 |
|---|---|---|
| 새 개체·이름(New Filegroup… 등)·설정 대화상자(`showDialog`) | 탐색기 패널 가운데 | 창 가운데(고침) |
| 스크립트 미리 보기(`ScriptPreviewDialog.confirmChange`, `ExplorerObjectCommands.runChange`·`ObjectMaintenanceCommands`) | 탐색기 패널 가운데(760×480이 창 왼쪽 밖으로 나감) | 창 가운데(고침: 창을 넘김) |
| 열린 트랜잭션 질문(`ExitTransactionCheck.confirmObjectChange`, `JOptionPane`) | 탐색기 패널 가운데 | 창 가운데(고침: 창을 넘김) |
| 이름 바꾸기 입력(F2), 삭제 확인, "실행할 문장 없음" 알림, 읽기 전용 알림, TRUNCATE·복제 확인 | 창 가운데(`getWindowAncestor`) | 그대로 |
| 오류 창(`SwingPlatformUI.showError`), 진행 대화상자 | 활성 창 가운데 | 그대로 |

  `ScriptPreviewDialog`는 주인으로 창을 받으면 그 창이 주인이다(전에는 창의 주인 창). 그래서 대화상자에서 여는 미리 보기(`AgentObjectDialog`,
  `SchedulerScriptDialog`)는 이제 그 대화상자가 주인이다(자리는 전과 같이 그 대화상자 가운데). 다른 미리 보기 호출(테이블 디자이너 저장, 결과 그리드 저장,
  SQL 만들기, 보안 편집기, 에이전트·스케줄러 명령)은 바꾸지 않았다.
- **크기와 자리가 바뀌는 `showDialog` 대화상자(모든 호출):** 저장소 대화상자 10개(Altibase 새 테이블스페이스·새 데이터 파일·데이터 파일 설정·자동 확장 설정,
  Oracle 새 테이블스페이스·새 데이터 파일·데이터 파일 설정, SQL Server 새 파일·새 로그 파일·파일 설정), 이름 대화상자(New Filegroup… 등 이름만 받는 New,
  필수 암호가 있으면 암호 칸 포함), PostgreSQL 새 데이터베이스·스키마·테이블스페이스·확장, SQL Server·MySQL/MariaDB 새 데이터베이스, 테이블 디자이너의 키·인덱스·외래 키
  추가, 결과 그리드의 가상 외래 키. 폭이 480보다 좁던 것만 넓어지고, 모두 창 가운데로 옮겼다. 측정(150 %, 폼 너비 전 → 지금, 영어 / 한국어):
  Altibase 새 테이블스페이스·새 데이터 파일·데이터 파일 설정 425 / 419 → 480, 자동 확장 설정 249 / 243 → 480, Oracle 새 테이블스페이스·새 데이터 파일·데이터
  파일 설정 425 / 419 → 480, New Filegroup(이름) 372 → 480, SQL Server 새 파일·파일 설정 513 / 507(그대로), PostgreSQL 새 데이터베이스 487 / 477 → 487 / 480,
  키 추가 480(그대로). 그래서 한 DB의 저장소 대화상자는 너비가 같다(Altibase 넷·Oracle 셋 518, SQL Server 둘 551 논리 px). 테이블 디자이너·결과 그리드의
  대화상자는 전에 디자이너·결과 패널 가운데였다.
- **여러 화면·화면 밖 창:** `Window.setLocationRelativeTo`가 대화상자를 주인 창이 있는 화면의 경계 안으로 옮긴다(위·아래·왼쪽·오른쪽 가장자리). 그래서 따로
  코드를 두지 않았다. 창이 화면 오른쪽 밖으로 나가 있으면 대화상자는 화면 오른쪽 가장자리에 붙는다(측정: 창 중심과 309 차이, 화면 안).

## 숫자 칸 (2026-11-16, 앱 변경 #133)

사용자 보고(버그): "숫자만 입력할 수 있는 부분에 문자가 입력되는 문제가 있다".

- **원인(코드):** 저장소 대화상자의 크기·증가·최대 칸이 보통 `JTextField`라 무엇이든 들어가고, 확인을 누를 때만 검사했다("크기를 MB로 입력하십시오").
- **고친 곳:** 공용 문서 필터 `NumberInputFilter` 하나를 세 클래스의 숫자 칸 모두에 단다. Altibase·Oracle 크기·증가 크기·최대 크기(MB, 소수 받음:
  숫자와 마침표 하나), SQL Server 크기·증가·최대 크기(정수 MB·%: 숫자만). 부호, 공백, 문자, 지수, 쉼표, 전각 숫자는 들어가지 않는다.
  걸린 입력은 아무것도 하지 않고 Look and Feel 오류 신호(소리)를 낸다(결과 그리드 비트 문자열 칸과 같음). 붙여넣기·끌어 놓기도 같은 문서 길이라 같다
  ("12abc"·"1,024"는 통째로 거절). 지우기·선택 바꾸기는 그대로다. 이 칸들에는 전에도 실행 취소(Ctrl+Z)가 없었다(바꾸지 않음).
- **확인할 때의 검사**(빈 칸, 0, KB로 나누어떨어지지 않는 크기)는 그대로다.
- **채운 값:** SQL Server 파일 설정의 지금 크기·증가는 MB에 소수가 있을 수 있다(예: 4.5). 필터를 거치지 않고 그대로 보이고(`NumberInputFilter.setText`),
  그대로 두면 문장이 되지 않는다. 지울 수는 있고, 소수점을 다시 넣을 수는 없다. Altibase·Oracle 설정의 값(예: 2.5)은 필터가 받는 모양이다.
- **입력기(한글):** 숫자 칸은 입력기를 끈다(`enableInputMethods(false)`, 암호 칸과 같음). 한글 모드에서도 조합 없이 글자가 와서 필터가 거절한다.
  조합 중인 글이 그래도 오면 필터는 통과시킨다: `JTextComponent.replaceInputMethodText`는 조합 글을 넣은 뒤 그 길이만큼 앞을 조합 위치로 기억하므로,
  거절하면 다음 입력기 사건에서 이미 있던 숫자를 지운다. 조합이 확정되면 그 글은 보통 입력으로 다시 들어와 거절되고 조합 글은 지워져, 칸에 남지 않는다.
- **앱의 다른 숫자 칸(2026-11-16, 앱 변경 #142, 사용자 "둘 다 고친다"):** 칸마다 값을 읽는 코드가 받는 값을 보고, 받는 값이 모두 숫자인 칸에만
  같은 필터를 단다. 걸린 입력·붙여넣기·끌어 놓기·입력기는 저장소 대화상자와 같다. 설정이나 서버에서 읽은 값은 필터가 받지 않는 모양이어도
  그대로 보이고(`NumberInputFilter.setText`, 또는 값을 넣은 뒤 필터를 닮), 확인할 때의 검사는 그대로다. 필터에 더한 것은 음수가 맞는 칸의
  맨 앞 빼기 부호 하나다(`install(field, fraction, negative)`). 지수(1e3)·더하기 부호·천 단위 쉼표는 어느 칸도 받지 않는다: 같은 값을 숫자로 쓸 수 있다.

  | 칸 | 읽는 코드가 받는 값 | 필터 |
  |---|---|---|
  | Chromite Agent 옵션 Ollama·vLLM 컨텍스트 크기 | 0보다 큰 int, 비우면 없음(`AiOptionsPage.parseContextSize`) | 숫자만. 쉼표를 지우던 읽기는 없앰 |
  | SAP HANA 연결 인스턴스 번호 | 0-99, 비워도 됨(`ConnectionDriverFields.HanaFields.validate`, `getPort`) | 숫자만 |
  | 로그인·사용자 속성 자원 제한(MySQL/MariaDB) | 0 이상 정수, 또는 읽은 값 그대로(MariaDB -1)(`PrincipalPropertiesDialog.parseLimit`) | 숫자만(읽은 -1은 그대로) |
  | 결과 그리드 행으로 가기(Ctrl+G) | 정수, 1-행 수로 맞춤(`ResultSetColumnLayout.goToRow`) | 숫자만. 입력 대화상자를 `JOptionPane`으로 직접 만들어 그 칸에 닮(모양 같음). 쉼표를 지우던 읽기는 없앰 |
  | Properties 창 숫자 속성 | 속성 형식의 `valueOf`/`BigDecimal`, 음수 맞음(시퀀스 증가값·최솟값)(`ObjectPropertyEdits.parse`) | 정수 형식: 숫자와 앞의 빼기, 소수 형식: 점 하나 더. 지금 값은 지수 모양이어도 그대로 보임 |
  | 쿼리 라이브러리 NUMBER 매개 변수 | `BigDecimal`(부호·소수)(`QueryLibraryParameter.toJdbcValue`) | 숫자, 앞의 빼기, 점 하나 |
  | 프로시저 디버거 시작의 프로세스 ID(9곳 밖에서 찾음) | 정수 PID(`DebugStartDialog.accept`, 모델 `PostgreDebugSession`의 `toInt`) | 숫자만 |

- **막지 않고 둔 칸(숫자가 아닌 입력이 맞음):**
  - 결과 그리드 셀 편집(숫자 열)과 배열 항목 편집기: 값은 열의 값 처리기가 만든다(`JDBCNumberValueHandler` →
    `DBValueFormatting.convertStringToNumber`). Java 숫자로 읽지 못하면 사용자의 데이터 형식(로캘의 천 단위·소수 구분자, 예: `1.234,5`)으로
    읽고, 지수(`1E10`), `NaN`·`Infinity`(PostgreSQL float의 실제 값)도 맞는 값이다. 빈 칸은 NULL이다. 편집 칸 하나를 모든 형식의 열이 함께 쓴다.
  - 결과 그리드 열 필터의 값 칸: 연산자는 콤보로 고르지만 값은 셀과 같은 값 처리기로 읽어(`ResultSetColumnFilterPopup.parseValue`) 위와 같은
    모양이 맞다. 값 목록의 찾기 칸은 보이는 글(천 단위 쉼표 포함)을 찾는다.
  - 쿼리 라이브러리 매개 변수 정의의 기본값 열: 모든 형식이 함께 쓰는 열이고 같은 줄에서 형식을 바꿀 수 있다. 실행할 때 형식대로 검사한다.
  - 예약 실행 조건 값(`QueryScheduleDialog`): `first` 조건은 숫자가 아니면 글로 비교한다(`QueryLibrarySchedule.Condition.matches`).
  - 쿼리 라이브러리 임계값의 warn·critical: `> 90` 같은 조건식이다.
  - MySQL 이벤트의 간격 값: `'1:30'`(HOUR_MINUTE)처럼 숫자가 아닌 간격도 맞다.
  - 드라이버 편집기의 기본 포트: 글로 저장하고 앱이 숫자로 읽지 않는다. 스피너인 칸(MCP 포트, 내보내기 파일 크기 등)은 처음부터 숫자만 받는다.

## Altibase 계열 틀 (2026-12-15, 앱 변경 357)

### 목적

SWT의 Altibase 구성기(`AltibaseProcedureConfigurator`, `AltibaseTypesetConfigurator`, `AltibaseSequenceConfigurator`)가 하던 만들기를
다른 방언과 같은 흐름으로 옮긴다: 스키마의 폴더에서 "New …"를 고르면 CREATE 틀이 그 연결의 새 쿼리 창에 열리고, 사용자가 실행하기 전에는
아무것도 보내지 않는다. 실행이 끝나면 창이 그 폴더를 다시 읽는다.

| 폴더 | 항목 | 틀 |
|---|---|---|
| Procedures | New Procedure… | `CREATE PROCEDURE <스키마>.NEW_PROCEDURE(P_PARAM1 IN INTEGER) AS BEGIN NULL; END;` |
| Functions | New Function… | `CREATE FUNCTION <스키마>.NEW_FUNCTION(P_PARAM1 IN INTEGER) RETURN INTEGER AS BEGIN RETURN P_PARAM1; END;` |
| Typesets | New Typeset… | `CREATE TYPESET <스키마>.NEW_TYPESET AS` 레코드 형식 `T_RECORD`와 그 표 형식 `T_TABLE` `END;` |
| Sequences | New Sequence… | `CREATE SEQUENCE <스키마>.NEW_SEQUENCE START WITH 1 INCREMENT BY 1 NOCACHE NOCYCLE;` |

### 설계 결정과 이유

- **방언:** `SourceScripts.getDialect`가 `AltibaseDataSource`를 `ALTIBASE`로 읽는다. 이 계열의 연결은 모두 이 클래스라 같은 항목이 나온다.
  이름은 Oracle처럼 대문자로 접힌 모양이다(`NEW_PROCEDURE`).
- **틀이 있는 종류만:** `ALTIBASE_KINDS`(프로시저·함수·타입세트·시퀀스)에 없는 종류는 틀을 주지 않는다. 그래서 Views·Packages·Materialized Views·
  Synonyms·Table Triggers 폴더에는 전처럼 New 항목이 없다(SWT에도 이 계열의 그 구성기가 없었다).
- **모델이 허락할 때만:** 틀은 폴더의 객체 관리자가 `canCreateObject`로 만들 수 있다고 할 때만 준다(`SourceScripts.isOffered`). 모델이 거절하는
  종류에 쿼리 창을 열지 않기 위해서다. 프로시저·함수(`AltibaseProcedureManager`)와 타입세트(`AltibaseTypesetManager`)는 처음부터 허락했다.
- **시퀀스:** `AltibaseSequenceManager`는 만들기 문장을 다 가지고 있는데(`AltibaseSequence.buildStatement`) 부모 `GenericSequenceManager`의
  거절을 이어받고 있었다. 그래서 SWT에서도 New Sequence 구성기가 메뉴에 나오지 않았다. 이 계열 스키마에서 만들 수 있다고 답하게 고쳤다.
- **`OR REPLACE`를 쓰지 않음:** 다른 방언의 틀과 같다(위 "설계 결정과 이유"의 틀 규칙: 이름 확인은 그 폴더만 본다). SWT 구성기는 `CREATE OR REPLACE`였다.
  이 계열의 프로시저와 함수는 이름 공간 하나를 함께 쓴다. Altibase 7.3에서 함수 `CHR_357_N`을 만든 뒤 같은 이름으로 실행한 결과:
  `CREATE PROCEDURE …`는 "Duplicate procedure or function name", `CREATE OR REPLACE PROCEDURE …`는 "The name is already used by an
  existing object."로 거절했고 함수는 그대로 남았다. 타입세트와의 이름 겹침은 확인하지 않았다.
- **타입세트 폴더:** 타입세트는 모델에서 프로시저(`DBSProcedure`)라, 루틴 폴더의 New Procedure…·New Function…에서 뺐다. 이 폴더는 New Typeset…만 있다.
- **문장 나누기:** 틀은 문장마다 `;`로 끝난다. 쿼리 창의 Altibase 나누기 규칙(블록 머리, 줄 하나의 `/`)은 바꾸지 않았다.
- **서버 확장 폴더:** 종류(type)가 없는 폴더라 이 틀과 관계없다([altibase.md](altibase.md) "확장 객체의 명령 자리").

### 확인 (Altibase 7.3)

빌드한 제품 한 벌을 scratch 작업 공간·설정·`CHROMITE_DATA`로 영어(`-nl en`)로 실행하고 앱 안의 드라이버(attach 에이전트)로만 조작했다.
이 작업의 객체(`CHR_357_` 접두어)만 만들고 끝에 지웠다.

| 확인한 것 | 결과 |
|---|---|
| 스키마 폴더의 오른쪽 클릭 메뉴(New 항목) | Procedures: New Query, New Procedure… / Functions: New Function… / Typesets: New Typeset… / Sequences: New Sequence… / Views·Packages·Synonyms·Materialized Views: New Query만 / Queues: New Queue…, Tables: New Table…(전과 같음) |
| 네 틀을 이름만 바꿔 F5 | 넷 다 "Query executed successfully."(자동 커밋). 카탈로그 `SYS_PROCEDURES_`의 OBJECT_TYPE 0·1·3, STATUS 0, `SYS_TABLES_`의 시퀀스 `S`. 실행 뒤 각 폴더에 새 노드 |
| 연결 새로 고침, 다시 연결 | 네 노드가 그대로 있고, 다시 연결한 뒤에도 메뉴가 같음 |
| 지운 뒤 | 카탈로그에 `CHR_357_` 객체 0개, 새로 고친 폴더에 노드 없음 |

한국어 화면은 실행하지 않았다. 항목 이름은 기존 문구(새 프로시저, 새 함수, 폴더 항목 이름의 "새 &lt;종류&gt;…")라 새 문구는 없다.

## PostgreSQL 외부 데이터 래퍼 틀 (2026-12-15, 앱 변경 380)

사용자 결정(2026-12-15, D55): SWT의 FDW 구성 마법사(`PostgreFDWConfigWizard`, 데이터베이스에서 여는 명령)를 스크립트 틀로 옮긴다.
데이터베이스의 System Info ▸ Foreign data wrappers 폴더에서 New Foreign data wrapper…를 고르면 아래 틀이 그 데이터베이스의 새 쿼리 창에 열린다.
아무것도 실행하지 않는다.

```sql
CREATE EXTENSION IF NOT EXISTS postgres_fdw;

CREATE SERVER new_server
    FOREIGN DATA WRAPPER postgres_fdw
    OPTIONS (host 'host_name', port '5432', dbname 'database_name');

CREATE USER MAPPING FOR CURRENT_USER
    SERVER new_server
    OPTIONS (user 'user_name', password 'password');
```

- **문장:** SWT 마법사가 실행하던 것과 같은 세 단계다(래퍼의 확장, `CREATE SERVER … FOREIGN DATA WRAPPER … OPTIONS(…)`,
  `CREATE USER MAPPING FOR CURRENT_USER SERVER …`). 마법사는 확장을 주석으로만 적었는데, 틀은 고치지 않고 실행해도 되도록 `IF NOT EXISTS`로 둔다.
  래퍼는 처리기·검사기 함수를 가진 확장으로 오므로 `CREATE FOREIGN DATA WRAPPER`를 직접 쓰지 않는다. 마법사의 원격 테이블 고르기
  (`CREATE FOREIGN TABLE`)는 틀에 없다(`IMPORT FOREIGN SCHEMA` 등 사용자가 쓴다).
- **이름:** 새 이름은 외부 서버의 이름이라 폴더(래퍼 목록)와 데이터베이스의 외부 서버 이름 모두와 겹치지 않게 고른다(`new_server`, `new_server1`…).
- **비밀 값 없음:** 옵션 값은 모두 자리 표시다. 암호는 사용자가 쿼리 창에서 바꿔 쓴다.
- 폴더는 서버 종류가 외부 서버를 지원할 때만 보인다(모델 `supportsForeignServers`). Foreign servers 폴더에는 틀이 없다.
- **확인 (2026-12-15, 이 브랜치 빌드, 사설 작업 공간, 앱 안 테스트 에이전트, PostgreSQL 17, 시험용 데이터베이스 `chr_380`):** 폴더를 고르면 메뉴에
  New Foreign data wrapper…(한국어 "새 외부 데이터 래퍼")가 보이고, 고르면 위 글이 `chr_380`의 새 쿼리 창에 열린다. 실행하지 않았다.

## 이름을 받지 못하는 종류 (2026-12-21, 결함 679)

결함 678(Mimer, [model-fixes.md](model-fixes.md) "Mimer의 이름만 받는 New …")의 검토에서 찾은 것(`chromite/defect-679-name-only-new-unnamed-kinds`).

- 증상: 이름만 길의 New …를 고르고 이름을 넣으면 늘 "The name of a new … cannot be set"으로 실패하는 종류가 있었다.
- 근본 원인: `NewObjectCommands.getTarget`은 이름만 길을 정할 때 본문이 필요한 인터페이스(`needsMoreThanName`), 묻지 않는 필수 값
  (`hasUnaskedRequiredValue`), 관리자의 `canCreateObject`만 보았다. 이름 대화상자의 구성기(`NewObjectDialogs.setName`)는 새 객체가
  `DBPNamedObject2`여야 이름을 넣는데, 그것은 보지 않았다. `canCreateObject`는 권한과 컨테이너만 보므로 이름을 받지 못하는 종류도 통과했다.
  SWT에서는 드라이버 UI 번들의 구성기가 이 종류들의 값을 받았다(지운 SWT UI).
- 고친 것(ui.swing): `NewObjectDialogs.canSetName`(폴더 항목 클래스가 `DBPNamedObject2`인지)을 이름만 길의 조건에 더했다. 드라이버마다
  나누지 않고 모델 클래스로 정한다. 표 설계기 길, 틀 길, 자기 대화상자가 있는 종류(`hasDialog`), 이름을 받는 종류(필수 암호를 묻는 종류,
  `DBPNamedObject2`인 Mimer 프로그램·문장·형식·시스템 권한 포함)는 그대로다. `setName`의 검사는 다른 길(Altibase 큐 대화상자)을 위해 남는다.
- 이 조건에 걸린 폴더(관리자의 `canCreateObject`가 참인 것, 모두 전에는 `setName`에서 실패): DB2 Schemas·스키마의 Sequences, Dameng Schemas,
  HANA Schemas, CUBRID Users(사용자, 클래스 `CubridPrivilage`), GaussDB 스키마의 Package. GaussDB 패키지 말고는 모델이 이름을 받게 해
  New를 되살렸다(아래 "되살린 이름만 New"). GaussDB 패키지는 쿼리 창에서 SQL로 만든다(SWT 구성기는 사용자가 쓰지 않은 자리표시 본문을
  만들었고, 이 제품은 자리표시 객체를 만들지 않는다). 관리자가 이미 만들기를 거절해 New가 나오지 않던 종류(DB2 버퍼 풀·테이블스페이스 등의 지우기 전용 관리자, Exasol 파티션 열·보안 정책,
  CUBRID 샤드, 결함 678로 끈 Mimer 종류)도 이 조건에 걸린다(관리자가 바뀌어도 New가 나오지 않음).
- 확인(빌드한 제품의 번들, 서버·앱 실행 없음): 모든 번들의 `plugin.xml`에서 관리자 등록 257개로 실제 `ObjectManagerRegistry`를 만들고,
  데이터 소스 제공자 52개의 탐색 트리를 `DataSourceProviderDescriptor`처럼 지었다(부모 트리 복사, `treeInjection`과 `datasourcePatch`).
  형식이 있는 폴더 1375곳마다 탐색기가 주는 값 객체의 모의 객체로 실제 `getTarget`을 부르고, 이름만 길이면 관리자의 `createDatabaseObject`,
  `setName`, `addObjectCreateActions`를 실행했다. 고치기 전은 같은 빌드에 `origin/command`의 `NewObjectCommands`·`NewObjectDialogs`를 앞에 두었다.
  - 관리자의 `canCreateObject`대로: 이름만 길 51곳 → 45곳. 없어진 6곳은 위 목록이고 모두 전에는 `setName`에서 실패했다. 남은 45곳은 모두
    이름을 받는 클래스이고, 만들어진 객체의 클래스와 폴더 항목 클래스가 `DBPNamedObject2`인지가 어긋난 곳은 없다. 틀·표 설계기·자기 대화상자
    길(66·249·33곳)은 같다.
  - `canCreateObject`를 늘 참으로 두고(모의 컨테이너가 관리자의 검사에 맞게 답하는지와 상관없이): 128곳 → 83곳. 없어진 45곳은 전에 모두
    실패했다(`setName` 31곳, 관리자가 객체를 만들지 않음 11곳, `createDatabaseObject`가 실패 3곳).
- 확인하지 못한 것: 위 드라이버의 서버가 없어 앱에서 폴더 메뉴를 열어 보지 못했다. 폴더가 보이는지(`visibleIf`)는 따지지 않았다. 일반
  드라이버를 잇는 제공자의 카탈로그·스키마는 일반 모델 클래스의 모의 객체로 두었다.

### 되살린 이름만 New (2026-12-21, 작업 681)

SWT 제품은 이 종류들을 이름만 묻는 드라이버 구성기로 만들었다(DB2 스키마·시퀀스, Dameng·HANA 스키마. CUBRID 사용자는 사용자 편집기).
Swing에서는 모델 클래스가 `DBPNamedObject2`라서 이름 대화상자(`NewObjectDialogs.setName`)가 이름을 넣는다. ui.swing은 바꾸지 않았다.

| 폴더 | 모델 | 이름만으로 쓰는 문장 | 설명서 |
|---|---|---|---|
| DB2 Schemas | `DB2Schema` | `CREATE SCHEMA <이름>` | Db2 11.5 CREATE SCHEMA: `AUTHORIZATION`이 없으면 실행한 ID가 소유자 |
| DB2 스키마의 Sequences | `DB2Sequence` | `CREATE SEQUENCE <스키마>.<이름> AS INTEGER INCREMENT BY 1 NO CYCLE CACHE 20 NO ORDER` | Db2 11.5 CREATE SEQUENCE: 모두 기본값과 같고 `START WITH`는 생략 가능(오름차순은 MINVALUE부터) |
| Dameng Schemas | `DamengSchema` | `CREATE SCHEMA <이름>` | DM8 SQL 언어 매뉴얼 3.3.1 스키마 정의 문(模式定义语句): `AUTHORIZATION`과 DDL 절은 생략 가능 |
| HANA Schemas | `HANASchema` | `CREATE SCHEMA <이름>` | HANA `CREATE SCHEMA <schema_name> [OWNED BY <user_name>]` |
| CUBRID Users | `CubridPrivilage` | `CREATE USER "<이름>"` | CUBRID 11.4 사용자 관리: `PASSWORD`·`GROUPS`·`COMMENT`는 생략 가능 |

- 이름의 대소문자: 식별자 이름은 그 DB가 따옴표 없는 이름을 저장하는 대소문자로 넣는다(DB2·Dameng·HANA는 대문자). CUBRID 사용자는 예외로,
  서버가 따옴표가 있어도 사용자 이름을 늘 대문자로 저장한다(엔진의 `au_make_user`). CUBRID JDBC 드라이버는 따옴표 없는 이름을 소문자로
  저장한다고 알리므로, 그 규칙대로면 새 객체의 이름이 서버의 사용자와 달라진다. 그래서 `CubridPrivilage`의 이름 속성이 값 변환기
  `UserNameTransformer`(따옴표를 벗기고 대문자)를 선언한다("식별자가 아닌 이름"의 길). SWT 사용자 편집기도 관리자가 이름을 대문자로 썼다.
  암호 없이 만든 사용자의 암호·그룹은 쿼리 창의 `ALTER USER`로 정한다.
- DB2 스키마: 시퀀스·패키지·XML 스키마·모듈·사용자 정의 형식 캐시는 만들 때 스키마 이름을 쿼리 매개변수로 묶는다. 관리자는 새 스키마를
  `NEW_SCHEMA`로 만들고 대화상자가 나중에 이름을 넣으므로, `DB2Schema.setName`이 그 캐시를 새 이름으로 다시 만든다. 그러지 않으면 새
  스키마의 그 폴더가 `NEW_SCHEMA`의 객체를 읽었다(SWT 구성기도 같은 결함이 있었다).
- HANA 스키마의 이름 바꾸기: 관리자(`HANASchemaManager`)는 전부터 `RENAME SCHEMA`를 쓰는 이름 바꾸기를 했지만, 명령의 반영기는
  `DBPNamedObject2`인 객체의 이름과 캐시만 바꾸므로 서버에서 바뀐 뒤에도 탐색기의 객체는 옛 이름이었다. 이제 반영기가 새 이름과 캐시를
  바꾼다. 다른 세 종류의 관리자는 이름 바꾸기를 하지 않으므로 Rename이 생기지 않는다(Swing의 Rename은 관리자의 `DBEObjectRenamer`를 본다).
  속성의 이름 칸은 네 종류 모두 편집할 수 없다.
- `DamengSchemaManager`·`HANASchemaManager`의 `createDatabaseObject`는 이제 `setNewObjectName`으로 겹치지 않는 처음 이름(`NEW_SCHEMA`,
  `NEW_SCHEMA_1` …)을 찾는다. 연결의 스키마 목록을 보므로 목록이 아직 없으면 New의 작업(진행 대화상자) 안에서 읽는다. 그 이름은 대화상자의
  이름으로 바로 바뀐다.
- 확인(빌드한 제품의 번들, 서버·앱 실행 없음): 위 결함 679의 하네스(모든 제공자의 탐색 트리, 실제 `ObjectManagerRegistry`,
  `NewObjectCommands.getTarget`, `NewObjectDialogs.setName`, 관리자의 `createDatabaseObject`·`addObjectCreateActions`). 이 네 드라이버는
  드라이버의 방언 클래스를 쓰고 따옴표 없는 이름의 대소문자를 드라이버가 알리는 값으로 두었다(CUBRID는 드라이버 소스의 소문자, 나머지는
  대문자로 가정). 고치기 전은 같은 빌드에 `origin/command`의 모델 클래스 다섯을 앞에 두었다.
  - 이름만 길: 관리자의 `canCreateObject`대로 45곳 → 50곳, 늘 참으로 두면 83곳 → 88곳. 바뀐 폴더는 두 경우 모두 위 표의 다섯이고
    (없음 → 이름만), GaussDB 패키지와 다른 폴더의 길은 같다. 문장이 달라진 다른 폴더도 없다(pgAgent 일정의 현재 시각만 다름).
  - 입력 `chr_681_new`의 문장: `CREATE SCHEMA CHR_681_NEW`(DB2·Dameng·HANA), `CREATE SEQUENCE <스키마>.CHR_681_NEW AS INTEGER …`,
    `CREATE USER "CHR_681_NEW"`. `Chr681Mixed`는 대문자로, `"Chr681Quoted"`와 `chr 681 space`는 따옴표 붙은 그대로
    (CUBRID는 대문자 `"CHR681QUOTED"`, `"CHR 681 SPACE"`).
  - DB2 새 스키마를 `chr_681_s`로 이름 지은 뒤 다섯 캐시의 매개변수: 고치기 전 `NEW_SCHEMA`, 고친 뒤 `CHR_681_S`.
  - HANA 스키마 `CHR_681_A`를 `CHR_681_B`로 이름 바꾸기(관리자의 명령과 반영기): 문장은 둘 다 `RENAME SCHEMA CHR_681_A TO CHR_681_B`,
    모델의 이름은 고치기 전 `CHR_681_A`, 고친 뒤 `CHR_681_B`.
- 확인하지 못한 것: 네 드라이버의 서버와 드라이버가 없어 문장을 서버에서 실행하지 못했고 앱에서 폴더 메뉴를 열어 보지 못했다. DB2·Dameng·HANA
  드라이버가 알리는 대소문자 값은 가정이다(대문자로 저장하는 DB).
- 남은 것: 이름을 따옴표로 싸서 입력하면(`"Chr681Quoted"`) DB2·Dameng·HANA의 새 객체 이름에 따옴표가 남는다(모든 드라이버의 공통 이름 변환
  규칙). 만든 Dameng 스키마와 CUBRID 사용자의 저장 상태는 아래 "만든 뒤의 저장 상태".

## 식별자가 아닌 이름 (2026-12-21, 결함 680)

결함 678(Mimer)의 검토(#869)에서 찾은 것(`chromite/defect-680-new-name-case`).

- 증상: 이름만 받는 New … 대화상자가 입력한 이름을 늘 데이터베이스가 따옴표 없는 이름을 저장하는 대소문자로 바꿨다. 이름이 식별자가 아니라
  문장의 문자열 리터럴인 종류에서는 값이 바뀐다. Mimer 데이터뱅크의 New File…은 `datafile2`를 `ALTER DATABANK "DB1" ADD FILE 'DATAFILE2'`로,
  사용자의 New Authorization…은 `jsmith`를 `ADD OS_USER 'JSMITH'`로(다른 파일, 다른 OS 사용자), pgAgent 작업·단계·일정은 `NightlyBackup`을
  `pga_job`의 `'nightlybackup'`으로 만들었다. 따옴표가 있어야 하는 글(`/data/Db1_2.dbf`, `Nightly Backup`)은 그대로 두는 규칙이라 걸리지 않았다.
- 근본 원인: `NewObjectDialogs.setName`이 종류를 보지 않고 `DBObjectNameCaseTransformer`를 불렀다. 그 규칙은 식별자에만 맞다. 탐색기의
  이름 바꾸기와 표 설계기는 입력한 그대로(표 설계기는 이름 속성의 값 변환기가 있으면 그것)를 넣어, 같은 개체의 새로 만들기와 이름 바꾸기가
  달랐다.
- 고친 것: 모델의 이름 속성이 값 변환기(`@Property(valueTransformer = ...)`, 이미 있는 속성 정의)를 선언하면 `setName`이 그것을 따르고, 없으면
  전처럼 식별자의 대소문자로 바꾼다. 이름이 문자열 리터럴인 종류는 입력한 그대로 두는 변환기를 선언한다: Mimer `MimerDatabankFile`·
  `MimerUserAuthorization`(`MimerLiteralNameTransformer`), PostgreSQL `PostgreJob`·`PostgreJobStep`·`PostgreJobSchedule`
  (`PostgreJobNameTransformer`). 종류 목록을 ui.swing에 두지 않아 ui.swing이 드라이버에 의존하지 않는다. 지금 이름 속성에 선언된 값 변환기는
  모두 `DBObjectNameCaseTransformer`이므로 다른 종류의 결과는 같다. 변환기는 번들마다 하나다(공통 모델 번들에 두면 이 작업의 범위를 넘음).
- 같은 원인을 찾은 범위: 이름만 길이 닿는 모든 드라이버의 종류(관리자 등록 257개에서 32종류)의 CREATE 문장을 읽었다. 이름을 문자열 리터럴로
  쓰는 것은 위 다섯과 SQL Server 확장 속성(`sp_addextendedproperty @name = N'...'`)이다. SQL Server는 드라이버가 대소문자를 섞어 저장한다고
  알려(`storesMixedCaseIdentifiers`) 바꾸지 않으므로 그대로 두었다. 그 밖(시퀀스, 그룹, 역할, 스키마, 권한의 받는 이, CUBRID 서버 등)은 식별자다.
  자기 대화상자가 있는 데이터 파일(Oracle·Altibase 계열 데이터 파일, SQL Server 데이터·로그 파일, PostgreSQL 테이블스페이스 위치)은 파일 경로를
  입력한 그대로 넣는다(Oracle·Altibase 계열 대화상자가 대소문자를 바꾸는 것은 테이블스페이스 이름뿐).
- 확인(빌드한 제품의 번들, 서버·앱 실행 없음): 관리자 등록으로 실제 `ObjectManagerRegistry`를 만들고, 실제 방언(PostgreSQL 소문자, Mimer는
  드라이버가 대문자라고 알릴 때처럼 대문자)을 쓰는 모의 데이터 소스 위에서 관리자가 만든 새 개체에 실제 `setName`을 부르고 만들기 명령의
  문장을 뽑았다. 고치기 전은 같은 빌드에 `origin/command`의 바뀐 클래스를 앞에 두었다.
  - 고치기 전: `datafile2`→`'DATAFILE2'`, `Extra`→`'EXTRA'`, `jsmith`→`'JSMITH'`, `NightlyBackup`→`'nightlybackup'`, `VacuumAll`→`'vacuumall'`,
    `EveryMonday`→`'everymonday'`.
  - 고친 뒤: 모두 입력한 그대로. 식별자인 Mimer 데이터뱅크·그룹·시퀀스는 전후가 같다(`chr_680_db`→`"CHR_680_DB"`, 따옴표로 쓴
    `"chr_680_Q"`→`"CHR_680_Q"`, 따옴표가 필요한 `chr 680`은 그대로).
- 확인하지 못한 것: Mimer 서버·드라이버가 없고 시험 PostgreSQL에 pgAgent가 없어 앱에서 만들어 보지 못했다. Mimer 방언이 대문자인 것은
  드라이버의 메타데이터에서 정해지는데(Mimer 방언은 덮어쓰지 않음) 드라이버가 없어 확인하지 못했다.

## 만든 뒤의 저장 상태 (2026-12-21, 결함 682·683)

작업 681의 검토(#872)에서 찾은 것(`chromite/defect-682-new-object-persisted`). SQL Server 확장 속성은 결함 683
(`chromite/defect-683-mssql-extended-property-persisted`).

- 증상: New로 만든 Dameng 스키마, CUBRID 사용자, CUBRID 서버, SQL Server 확장 속성(테이블·열·뷰의 Extended Properties 폴더)이 만든 뒤에도
  저장되지 않은 객체로 남았다. 탐색기는 저장된 객체에만 Delete·Rename을 주므로(`ExplorerObjectCommands.getEditableObject`가 `isPersisted`를
  봄) 폴더를 새로 고치기 전에는 새 객체를 지울 수 없었다.
- 저장 상태의 길: New는 관리자의 `createNewObject`가 만든 만들기 명령(`SQLObjectEditor.ObjectCreateCommand`)을 명령 문맥의 `saveChanges`로
  실행한다. 문맥은 문장을 실행한 명령에만 `updateModel`을 부르고(`AbstractCommandContext.executeCommands`, 실패한 명령은 그 목록에 들지 않음),
  만들기 명령의 `updateModel`은 새 객체가 `DBPSaveableObject`일 때만 `setPersisted(true)`를 부른다.
- 근본 원인: 네 클래스는 저장 상태를 자기 필드로 두고(새 객체는 `false`) `isPersisted`로 돌려주지만 `DBPSaveableObject`가 아니어서 명령이
  바꿀 수 없었다. 되는 종류(DB2 시퀀스, 일반 시퀀스, PostgreSQL·Mimer 스키마 등)는 같은 필드를 `DBPSaveableObject`로 연다.
- 고친 것(ext.dameng, ext.cubrid, ext.mssql): `DamengSchema`·`CubridPrivilage`·`CubridServer`·`SQLServerExtendedProperty`가
  `DBPSaveableObject`다. 공용 번들은 바꾸지 않았다. 성공한 만들기만 저장됨이 되고, 실패한 만들기는 명령이 반영하지 않아 저장되지 않은 채다.
  CUBRID 서버는 관리자가 이름 바꾸기를 하므로 Rename도 생긴다. Dameng 스키마, CUBRID 사용자, SQL Server 확장 속성의 관리자는 이름 바꾸기를
  하지 않아 Rename이 없다.
- 같은 원인을 찾은 범위: 관리자로 만드는 모든 폴더(이름만, 자기 대화상자, 표 설계기 길)에서 실제 `createNewObject`와 만들기 명령의
  `updateModel` 뒤의 `isPersisted`를 보았다(아래 확인). 하네스가 만들지 못한 종류는 클래스로 보았다(모두 `DBPSaveableObject`이고
  `isPersisted`·`setPersisted`가 같은 클래스, PostgreSQL 데이터베이스만 늘 저장됨).
  - 거꾸로 새 객체가 만들기 전부터 저장됨인 종류: DB2 스키마(관리자가 쓰는 생성자가 저장됨으로 둠), HANA 스키마(`GenericSchema`가 늘 저장됨),
    PostgreSQL 계열 데이터베이스(`PostgreDatabase`가 늘 저장됨). 만들기가 실패하면 탐색기가 명령을 되돌려 객체가 목록에서 빠진다.
  - CUBRID 트리거(`CubridTrigger`)도 같은 필드가 있지만 탐색기의 New가 없다.
  - SQL Server(ext.mssql)에서 같은 필드가 있고 `DBPSaveableObject`가 아닌 나머지 클래스는 New의 만들기 명령에 닿지 않는다. 시노님·형식·시퀀스는
    관리자의 `canCreateObject`가 거짓이고, 테이블·데이터베이스 트리거(`SQLServerTriggerBase`)의 New는 스크립트 틀을 연다. CHECK 제약 조건은
    거꾸로 늘 저장됨이다(`AbstractTableConstraint`, 표 설계기 길).
- 확인(빌드한 제품의 번들, 서버·앱 실행 없음): 결함 679의 하네스(모든 제공자의 탐색 트리, 실제 `ObjectManagerRegistry`)에 더해, 실제
  `createNewObject`가 명령 문맥에 넣은 만들기 명령의 `updateModel`을 불렀다. 그리고 위 종류와 비교할 종류(DB2 스키마·시퀀스, HANA 스키마)는
  `NewObjectCommands.create`의 순서대로 `createNewObject`(구성기 없이), 이름 대화상자의 `setName`(`chr_682_new`), `AbstractCommandContext`의
  `saveChanges`를 실행했다. 실행 문맥은 모의 객체로, 문장을 받기만 하거나(성공) 서버 오류를 던진다(실패). 그 뒤 새 객체의 탐색기 항목에
  `ExplorerObjectCommands`의 `canDelete`·`appliesRename`·`canRename`을 불렀다. 고치기 전은 같은 빌드에 `origin/command`의 세 클래스를 앞에 둔
  것과 고치기 전 빌드 둘 다(결과 같음).
  - 만들기 명령의 `updateModel` 뒤에 저장되지 않은 폴더: 고치기 전 5곳(Dameng Schemas, CUBRID Users, SQL Server 확장 속성 3곳), 결함 682를
    고친 뒤 SQL Server 확장 속성 3곳(아래 결함 683에서 고침). CUBRID Servers는 하네스의 모의 컨테이너가 만들지 못해 아래 실행으로 보았다.
  - 성공한 만들기 뒤(`isPersisted`/`canDelete`/`canRename`): Dameng 스키마 `CREATE SCHEMA CHR_682_NEW`, CUBRID 사용자 `CREATE USER "CHR_682_NEW"`는
    고치기 전 false/false/false, 고친 뒤 true/true/false. CUBRID 서버 `CREATE SERVER "OWNER".chr_682_new (…)`는 고치기 전 false/false/false, 고친 뒤
    true/true/true.
  - 실패한 만들기 뒤: 세 종류 모두 전후 false/false/false. 비교한 DB2 시퀀스는 `isPersisted`·`canDelete`가 성공 뒤 true, 실패 뒤 false로 전후 같다. DB2·HANA 스키마는
    만들기 전과 실패 뒤에도 true(위 "거꾸로"), 전후 같다.
- SQL Server 확장 속성의 확인(결함 683, 같은 하네스, 같은 방법): 고치기 전은 같은 빌드에 `origin/command`의 `SQLServerExtendedProperty`를 앞에 두었다.
  끝에서 끝까지의 실행은 세 Extended Properties 폴더에서 소유 개체의 실제 수준(스키마·테이블·열)으로 문장을 만든다.
  - 만들기 명령의 `updateModel` 뒤에 저장되지 않은 폴더: 고치기 전 SQL Server 확장 속성 3곳, 고친 뒤 없음(모든 제공자).
  - 성공한 만들기 뒤(`isPersisted`/`canDelete`/`canRename`): 테이블·열·뷰의 `EXEC … sp_addextendedproperty @name='chr_683_new', …`가 고치기 전
    false/false/false, 고친 뒤 true/true/false. 실패한 만들기 뒤는 전후 false/false/false. 비교한 DB2 시퀀스와 CUBRID 서버는 전후 같다.
- 확인하지 못한 것: Dameng·CUBRID 서버와 드라이버가 없어 서버에서 만들어 보지 못했고, 앱의 탐색기에서 메뉴를 열어 보지 못했다. SQL Server 확장
  속성도 서버에서 만들어 보거나 앱의 메뉴를 열어 보지 않았다(하네스만).

## 남긴 것

- **사전(B-E9 "사전", SWT `EditDictionaryPage`):** 가상 모델의 "설명 열"을 고르는 페이지다. Swing 결과 표에는 이를 쓰는 곳(외래 키 값
  옆에 설명 열 보여 주기)이 아직 없어 페이지만 만들면 효과가 없다. 그 기능과 함께 만든다.
- 테이블 자식 폴더의 New Index… 등은 디자이너를 열기만 한다. 디자이너의 추가 대화상자를 바로 띄우지는 않는다.
- 쿼리 창에서 실행하는 DDL(틀 포함)은 수동 커밋 세션의 열린 트랜잭션을 묻지 않는다. 사용자가 직접 쓴 DDL과 같은 실행이라 이 작업에서
  바꾸지 않았다. 쿼리 창 실행 전체의 규칙으로 따로 정한다.
- 공통 외래 키 대화상자의 규칙 목록을 드라이버별로 줄이기(지금은 Oracle이 받지 않는 규칙을 고르면 추가할 때 알림).
- PostgreSQL 데이터베이스의 `CONNECTION LIMIT`, `IS_TEMPLATE`, `ALLOW_CONNECTIONS` 등 SWT에도 없던 옵션.
- SQL Server 데이터베이스 파일(크기, 증가, 경로)과 파일 그룹(SSMS 새 데이터베이스의 파일 페이지).
- 새 사용자의 암호(위 "새 사용자의 암호")에서 범위 밖으로 남긴 것.
  - 암호 바꾸기의 따옴표(Exasol·Oracle·YashanDB·HANA), Mimer의 쿼리 관리자 기록, Exasol LDAP의 작은따옴표, Exasol New Connection…의
    NullPointerException, Swing 속성 표의 암호 가리기는 2026-11-08 고쳤다([password-handling.md](password-handling.md)).
    New Connection…은 연결 문자열이 필수라 이름만 길에서 뺐다(모델이 `required = true`로 선언).
  - "드라이버 파일 다운로드" 질문의 기본 단추가 Download다.

## 변경 이력

- 2026-11-08 최초 작성: 폴더의 New &lt;종류&gt;…, 새 데이터베이스(PostgreSQL·SQL Server·MySQL/MariaDB), PostgreSQL 스키마·테이블스페이스·확장,
  시퀀스·트리거·DDL 트리거·이벤트 트리거·정책·패키지·형식·큐 틀, Oracle 디자이너 인덱스·외래 키·CHECK, 디자이너 저장 전 트랜잭션 질문
  (`chromite/p4-create-objects`). 확인 중 고침: 디자이너에서 거절된 외래 키가 남던 것, MariaDB "New Sequences…" 이름, 틀이 없는
  드라이버의 시퀀스를 이름만 길에 둠, 소유자를 고르지 않은 PostgreSQL 새 스키마의 `AUTHORIZATION public`.
- 2026-11-08 새 사용자의 암호(`chromite/exasol-password-fix`): Exasol 새 사용자의 고정 암호 `"password"`를 없애고, 이름 대화상자가 모델의
  필수 암호 속성을 가려서 받음(미리 보기는 `********`, 실제 암호는 저장하는 동안만). 빈 암호의 Exasol 사용자·Mimer 프로그램 CREATE는 거절.
- 2026-11-08 묻지 않는 필수 값이 있는 종류를 이름만 길에서 뺌(Exasol New Connection…), "남긴 것"의 암호 항목을 고쳤다고 적음
  (`chromite/password-handling-fixes`, [password-handling.md](password-handling.md)).
- 2026-11-15 Altibase 계열 New Tablespace…·New Data File… 대화상자(`AltibaseTablespaceDialogs`, 앱 변경 #126, [altibase.md](altibase.md) "테이블스페이스 관리").
  `NewObjectDialogs.load`를 패키지 안에 엶. 검토 뒤 두 대화상자의 "(기본값)" 안내 줄을 뺌(설명 문구 없음 규칙).
- 2026-11-15 Oracle New Tablespace…·New Data File… 대화상자(`OracleStorageDialogs`, 앱 변경 #127, [oracle-storage.md](oracle-storage.md)).
- 2026-11-15 SQL Server New Filegroup…(이름 대화상자)·New File…·New Log File… 대화상자(`SQLServerStorageDialogs`, 앱 변경 #128, [mssql-storage.md](mssql-storage.md)).
- 2026-11-16 "대화상자 크기와 위치"(앱 변경 #132)와 "숫자 칸"(앱 변경 #133) 추가(`chromite/storage-dialog-fixes`): `showDialog`의 폼 최소 너비 480과
  창 가운데 위치, Object Explorer 개체 변경의 미리 보기·트랜잭션 질문도 창 가운데, 저장소 대화상자 숫자 칸의 `NumberInputFilter`.
- 2026-11-21 Altibase 계열 New Job…(`AltibaseJobDialogs`)·New Queue…(`NewObjectDialogs`의 이름·메시지 크기 대화상자, 숫자 칸은 `NumberInputFilter`)
  (앱 변경 #154, `chromite/altibase-family-jobs-queues`, [altibase.md](altibase.md) "작업 만들기·바꾸기·삭제", "큐").
- 2026-11-16 "숫자 칸"에 앱의 다른 숫자 칸(앱 변경 #142, `chromite/numeric-fields`): 컨텍스트 크기, HANA 인스턴스 번호, 자원 제한, 행으로 가기,
  숫자 속성, NUMBER 매개 변수, 디버거 프로세스 ID에 필터. 필터에 음수 칸의 앞 빼기 부호. 그리드 셀·열 필터·배열 등 둔 칸과 이유.
- 2026-11-22 ShardSphere 스트림 폴더의 틀 다섯(스트림 테이블, 연속 테이블, 연속 스트림 테이블, 연속 쿼리, 스트림 함수): 서버 확장이 주는 틀을 폴더의
  항목 속성 이름으로 묻고 틀마다 "New &lt;종류&gt;…" 항목(`NewObjectCommands`, 앱 변경 #156, [shardsphere.md](shardsphere.md) "스트림 명령").
- 2026-11-21 New Table(테이블 디자이너)의 새 테이블 TTL을 "화면"에 적음(앱 변경 #155, [swing-table-designer.md](swing-table-designer.md) "새 테이블의 TTL").
- 2026-12-15 "Altibase 계열 틀": New Procedure…·New Function…·New Typeset…·New Sequence…(`SourceScripts`의 `ALTIBASE` 방언), 모델 `AltibaseSequenceManager.canCreateObject`(앱 변경 357,
  `chromite/port-altibase-new-objects`). 회귀 테스트는 실행하지 않았다. 영향받을 수 있는 기능: 모든 방언의 폴더 New 항목(`getNewKinds`·`getTemplateKind`가 고쳐짐), Altibase 계열 시퀀스 만들기를 묻는 다른 화면.
- 2026-12-15 "PostgreSQL 외부 데이터 래퍼 틀": New Foreign data wrapper…(`SourceScripts`의 `FOREIGN_DATA_WRAPPER`, 앱 변경 380,
  `chromite/port-postgresql-command-options`). 회귀 테스트는 실행하지 않았다. 영향받을 수 있는 기능: PostgreSQL 폴더의 New 항목.
- 2026-12-21 "이름을 받지 못하는 종류"(결함 679, `chromite/defect-679-name-only-new-unnamed-kinds`): 이름만 길이 `DBPNamedObject2`가 아닌
  종류를 뺀다(`NewObjectDialogs.canSetName`). DB2 스키마·시퀀스, Dameng·HANA 스키마, CUBRID 사용자, GaussDB 패키지의 늘 실패하던 New가
  없어짐. 회귀 테스트는 실행하지 않았다. 영향받을 수 있는 기능: 모든 드라이버 폴더의 이름만 받는 New 항목.
- 2026-12-21 "식별자가 아닌 이름"(결함 680, `chromite/defect-680-new-name-case`): 이름 대화상자가 이름 속성의 값 변환기를 따른다. Mimer 데이터뱅크
  파일·OS 사용자 인가와 pgAgent 작업·단계·일정의 이름을 입력한 그대로 둔다. 회귀 테스트는 실행하지 않았다. 영향받을 수 있는 기능: 모든
  드라이버 폴더의 이름만 받는 New 항목, Altibase 계열 New Queue…의 이름, 위 다섯 종류의 표 설계기·속성 편집(변환기는 값을 바꾸지 않음).
- 2026-12-21 "되살린 이름만 New"(작업 681, `chromite/task-681-restore-name-only-new`): DB2 스키마·시퀀스, Dameng·HANA 스키마, CUBRID 사용자의
  모델이 이름을 받아 New Schema…·New Sequence…·New User…가 다시 나옴. DB2 새 스키마의 이름에 묶인 캐시, CUBRID 사용자 이름의 대문자,
  HANA 스키마 이름 바꾸기의 모델 반영. GaussDB 패키지는 그대로 숨김. 회귀 테스트는 실행하지 않았다. 영향받을 수 있는 기능: 이 다섯 폴더의
  New, HANA 스키마의 Rename, DB2 스키마의 시퀀스·패키지·XML 스키마·모듈·형식 목록, CUBRID 사용자 목록.
- 2026-12-21 "만든 뒤의 저장 상태"(결함 682, `chromite/defect-682-new-object-persisted`): `DamengSchema`·`CubridPrivilage`·`CubridServer`가
  `DBPSaveableObject`라 New로 만든 Dameng 스키마, CUBRID 사용자·서버가 만든 뒤 저장됨이 되어 탐색기에 Delete(서버는 Rename도)가 나온다.
  "되살린 이름만 New"의 남은 것에서 이 항목을 지움. 회귀 테스트는 실행하지 않았다. 영향받을 수 있는 기능: 이 세 폴더의 New와 만든 뒤의
  Delete·Rename·속성, 스키마 비교의 새 객체 표시(`SchemaScriptGenerator`가 `DBPSaveableObject`를 잠시 저장됨으로 둠).
- 2026-12-21 "만든 뒤의 저장 상태"(결함 683, `chromite/defect-683-mssql-extended-property-persisted`): `SQLServerExtendedProperty`가
  `DBPSaveableObject`라 테이블·열·뷰의 Extended Properties 폴더에서 New로 만든 확장 속성이 만든 뒤 저장됨이 되어 탐색기에 Delete가 나온다.
  결함 682의 "범위 밖이라 고치지 않음" 항목을 지움. 회귀 테스트는 실행하지 않았다. 영향받을 수 있는 기능: 세 폴더의 New와 만든 뒤의 Delete·속성
  편집(값·형식 바꾸기가 `sp_updateextendedproperty`로 감), 스키마 비교의 새 객체 표시.
