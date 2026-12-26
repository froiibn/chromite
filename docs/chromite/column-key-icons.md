# 열 목록의 열쇠 아이콘

## 목적

개체 탐색기에서 테이블의 Columns를 처음 펼칠 때부터 키의 열에 열쇠 아이콘을 보인다. PostgreSQL 계열과 Generic 드라이버(SQLite, H2 등)는 키를 읽는 다른 일(Constraints 폴더, 인덱스,
다이어그램)이 있기 전에는 열쇠가 없었고, 테이블을 새로 고치면 다시 없어졌다.

열쇠는 "기본 키의 열"을 뜻한다. 고유 키의 열에도 보이던 드라이버(MySQL, MariaDB, Generic)는 그대로 둔다.

## 원인

열 아이콘(`JDBCAttribute.getObjectImage`)은 그릴 때 EDT에서 `JDBCColumnKeyType.isInUniqueKey`를 부른다. 서버에서 읽으면 안 되므로 두 드라이버는 캐시에 있는 제약 조건만 본다. 열 목록을
읽을 때 그 캐시를 채우는 곳이 없었다.

드라이버마다 더 있던 원인: SQL Server는 키가 아니라 IDENTITY를 보았고, Oracle과 Db2의 열은 키를 알리지 않았고(`getKeyType` 없음), Exasol은 그릴 때 서버에서 키를 읽었고,
CUBRID는 늘 키가 아니라고 답했다.

## 구조

| 번들 | 클래스 | 역할 |
|---|---|---|
| `model` | `DBSAttributeKeyReader` | 열만으로는 키인지 모르는 테이블이 구현한다. `readAttributeKeys`는 그 테이블 하나의 키를 읽는다 |
| `model` | `DBNDatabaseNode.readAttributeKeys` | 열 목록을 읽은 뒤, 노드를 만들기 전에 백그라운드에서 부른다. 실패하면 로그만 남기고 열을 보인다 |
| `ext.generic` | `GenericTableBase` | 제약 조건 캐시로 그 테이블의 키를 읽는다. 뷰는 읽지 않는다 |
| `ext.generic` | `GenericTableColumn.isInUniqueKey` | 기본 키와 고유 키만 센다. H2처럼 CHECK도 같은 캐시에 두는 드라이버는 CHECK의 열에도 열쇠를 보였다 |
| `ext.postgresql` | `PostgreTable`, `PostgreTableColumn` | `pg_constraint`에서 기본 키의 열 번호(`conkey`)만 읽어 둔다. 제약 조건 캐시가 있으면 그것을 먼저 쓴다 |
| `ext.mssql` | `SQLServerTableBase`, `SQLServerTableColumn` | `sys.indexes`·`sys.index_columns`에서 기본 키의 열 번호만 읽어 둔다. 키 캐시가 있으면 그것을 먼저 쓴다. 뷰는 읽지 않는다 |
| `ext.mssql` | `SQLServerDataType` | 테이블 형식의 열은 데이터 형식 노드 아래에 있어, 읽기를 그 `SQLServerTableType`에 넘긴다 |
| `ext.oracle` | `OracleTableBase`, `OracleTableColumn` | `ALL_CONSTRAINTS`·`ALL_CONS_COLUMNS`(설정에 따라 `DBA_`)에서 기본 키의 열 이름만 읽어 둔다. 제약 조건 캐시가 있으면 그것을 먼저 쓴다. 뷰와 구체화된 뷰도 제약 조건을 가질 수 있어 읽는다 |
| `ext.db2` | `DB2TableColumn` | 열과 함께 읽는 `SYSCAT.COLUMNS.KEYSEQ`(기본 키 안의 자리)를 쓴다. 질의가 늘지 않는다. 키 캐시가 있으면 그것을 먼저 쓴다 |
| `ext.exasol` | `ExasolTable`, `ExasolTableColumn` | 열 목록과 함께 키 캐시를 채우고, 아이콘은 캐시만 본다 |
| `ext.cubrid` | `CubridTableColumn` | Generic 테이블이 읽어 둔 캐시에서 기본 키만 본다 |

## 설계 결정과 이유

- **내비게이터에서 읽는다.** `getAttributes`는 자동 완성, 스키마 전체의 열 읽기, 비교, 내보내기도 쓴다. 그 안에서 키를 읽으면 열쇠를 보이지 않는 일까지 느려진다.
- **열 질의에 붙이지 않는다.** PostgreSQL은 열 질의에 `pg_constraint`를 붙이면 왕복이 늘지 않지만, 서버가 그 카탈로그를 거절하면 열도 읽지 못한다. PostgreSQL 계열 서버는 카탈로그가 서로 다르다.
- **PostgreSQL은 제약 조건 캐시를 채우지 않는다.** 그 캐시는 외래 키마다 참조 테이블의 열까지 읽는다.
- **SQL Server와 Oracle도 캐시를 채우지 않는다.** SQL Server의 키 캐시는 테이블의 인덱스까지, Oracle의 제약 조건 캐시는 NOT NULL을 포함한 모든 제약 조건과 CHECK의 글자까지 읽는다.
- **캐시가 있으면 캐시가 먼저다.** 앱에서 키를 지우거나 만들면 캐시가 바로 바뀌고, 읽어 둔 열은 새로 고칠 때 바뀐다.
- **SQL Server의 IDENTITY 열에는 열쇠가 없다.** SSMS와 같다. 열의 `getKeyType`은 아이콘만 쓰므로 다른 기능은 IDENTITY를 여기서 얻지 않는다.
- 새로 고침은 읽어 둔 것을 버리고, 노드가 다시 읽히면서 키도 다시 읽는다.

## 드라이버별 상태

| 드라이버 | 처음 펼칠 때 | 비고 |
|---|---|---|
| PostgreSQL 계열 | 보임(고침) | 기본 키만. 고유 키의 열은 전과 같이 표시하지 않는다 |
| Generic, SQLite, H2 | 보임(고침) | 드라이버가 고유 키도 읽으면 고유 키의 열도 |
| MySQL, MariaDB | 보임 | 열과 함께 읽는 `COLUMN_KEY`를 쓴다 |
| SQL Server | 보임(고침) | 기본 키만. 테이블 형식도 같다. 뷰(인덱싱된 뷰 포함)에는 없다 |
| Oracle | 보임(고침) | 기본 키만. 꺼진(DISABLE) 키, 뷰에 선언한 키, 구체화된 뷰의 키도 보인다 |
| YashanDB | 보임(고침, 코드로만 확인) | Oracle 클래스를 물려받고, 제약 조건 캐시도 Oracle과 같은 카탈로그 뷰를 읽는다 |
| Db2 | 보임(고침, 코드로만 확인) | 기본 키만. 뷰, 별명(nickname)은 `KEYSEQ`가 비어 있으면 없다 |
| Exasol | 보임(고침, 코드로만 확인) | 기본 키만. 그릴 때 서버를 부르지 않는다 |
| CUBRID | 보임(고침, 코드로만 확인) | 기본 키만 |
| Altibase, ShardSphere | 보임(755에서 고침, 코드로만 확인) | 자기 열 클래스가 키를 다시 정하지 않는 Generic 테이블이다. 고유 키의 열도. ShardSphere의 스트림 테이블에는 없다 |
| Mimer | 보임(코드로만 확인) | 기본 키만. Generic 테이블이 읽어 둔 캐시만 본다 |
| HANA, Vertica, ClickHouse 등 나머지 | 보임(755에서 고침, 코드로만 확인) | 키를 다시 정하는 열 클래스가 없다. Generic과 같다 |

## 남은 것

- 원격 서버에서는 Columns를 펼칠 때 키 조회 한 번만큼 늦게 보인다. 키 메타데이터가 느린 드라이버도 같다.
- Oracle은 서버가 키 질의를 처음 받을 때 구문 분석에 300 ms쯤 더 든다. 바인드 변수를 써서 그 뒤에는 모든 테이블과 접속이 같은 계획을 쓴다.
- PostgreSQL에서 메타데이터를 쿼리와 같은 세션으로 읽게 설정하고 트랜잭션이 열려 있을 때 서버가 키 조회를 거절하면, 다른 메타데이터 조회의 실패와 같이 그 트랜잭션은 오류 상태가 된다.

## 확인 (2026-12-26)

작업 755에서 본 것. 테스트 서버의 `chr_755` 개체(끝에 지움)와 로컬 H2·SQLite 파일. 표의 열은 `id`(기본 키), `code`(고유), `note`.

| 처음 펼칠 때 열쇠가 있는 열 | 전 | 뒤 |
|---|---|---|
| PostgreSQL 17 | 없음 | `id` |
| SQLite | 없음 | `id` |
| H2 | 없음(키를 읽은 뒤에는 CHECK의 열도) | `id`, `code` |
| MariaDB, MySQL 8.4 | `id`, `code` | 같음 |
| SQL Server | IDENTITY 열 | 같음 |
| Oracle | 없음 | 같음 |

- 테이블을 새로 고친 뒤, 탐색기의 Delete로 기본 키를 지운 뒤, 쿼리 창에서 기본 키를 더한 뒤에 열쇠가 서버와 같다.
- 키 조회가 거절되면(H2 모델에 오류를 넣어 흉내) 열은 모두 보이고 열쇠만 없다. PostgreSQL의 거절은 서버 권한을 바꾸지 않아 확인하지 않았다.
- PostgreSQL 시간: 테이블 하나의 Columns(50개의 가운데 값)는 12.4 ms에서 20.3 ms로 늘었다. 테이블 3000개의 열을 한 번에 읽는 시간은 전 430~495 ms, 뒤 390~550 ms로 차이가 없다.

### SQL Server, Oracle (작업 757)

테스트 서버의 `chr_757` 개체(끝에 지움).

| 처음 펼칠 때 열쇠가 있는 열 | 전 | 뒤 |
|---|---|---|
| SQL Server: `id` 기본 키, `code` 고유, `seq` IDENTITY | `seq` | `id` |
| SQL Server: IDENTITY인 기본 키 | 그 열 | 같음 |
| SQL Server: 기본 키 `(b, a)`(비클러스터형) | 없음 | `a`, `b` |
| SQL Server: IDENTITY만 있고 키 없음 | IDENTITY 열 | 없음 |
| SQL Server: 인덱싱된 뷰 | 없음 | 없음 |
| SQL Server: 테이블 형식의 기본 키 `id`, `seq` IDENTITY | `seq` | `id` |
| Oracle: 기본 키 하나, 둘 | 없음 | 키의 열 |
| Oracle: 꺼진 기본 키, 키를 선언한 뷰, 구체화된 뷰 | 없음 | 키의 열 |
| Oracle: 키 없는 테이블, 뷰 | 없음 | 없음 |

"전"의 `seq`와 Oracle 테이블은 작업 755에서 앱으로 보았고, 나머지 "전"은 코드로 정했다.

- 탐색기의 Delete로 기본 키를 지우면 새로 고치지 않아도 열쇠가 없어진다. SQL로 다른 열에 기본 키를 만들고 테이블을 새로 고치면 그 열에 보인다(SQL Server, Oracle). 구체화된 뷰도 새로
  고치면 서버와 같다.
- SQL Server의 키 조회가 오류(208, 읽는 동안 모델의 데이터베이스 이름을 틀리게 바꿔 흉내)이면 열은 모두 보이고 열쇠만 없다. 새로 고치면 다시 보인다. Oracle의 거절은 흉내 내지 못했다. 오류를 잡는 곳은 같다.
- 테이블 하나의 키 조회 시간(테스트 서버, 가운데 값): Oracle은 처음 25 ms, 다시 읽을 때 9 ms(테이블 60개씩, 테이블이 2000개가 넘는 `CHR_757`과 `SYS` 스키마에서 같다. 같은 테이블의 열
  조회는 22~26 ms). SQL Server는 8 ms(열 조회 9 ms). Oracle은 관리자 계정으로만 쟀다.
- Altibase는 테스트 서버에 접속되지 않아 앱에서 확인하지 못했다. Db2, Exasol, CUBRID, YashanDB, ShardSphere는 서버가 없다.

## 변경 이력

- 2026-12-26 작업 758(`chromite/task-758-mimer-key-icon`): Mimer의 아이콘이 그릴 때 서버에서 키를 읽지 않음. 전에는 키 조회가 거절되면 그릴 때마다 EDT에서 다시 물었다. 서버가 없어 코드로만 확인했다. 회귀 테스트는 실행하지 않았다. 영향받을 수 있는 기능: Mimer의 열 목록
- 2026-12-26 작업 757(`chromite/task-757-key-icons-drivers`): SQL Server(테이블 형식 포함), Oracle, Db2, Exasol, CUBRID. 회귀 테스트는 실행하지 않았다. 영향받을 수 있는 기능: 그 드라이버와 YashanDB의 열 목록(개체 탐색기, 개체 세부 정보)
- 2026-12-26 작업 755(`chromite/task-755-key-icons`): 처음 만듦. 회귀 테스트는 실행하지 않았다. 영향받을 수 있는 기능: PostgreSQL 계열과 Generic 드라이버의 열 목록(개체 탐색기, 개체 세부 정보)
