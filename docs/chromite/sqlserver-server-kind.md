# SQL Server 계열: 드라이버와 서버를 따로 묻기

## 목적

같은 Microsoft 드라이버로 SQL Server, Azure SQL Database, Microsoft Fabric, Babelfish(T-SQL을 받는 PostgreSQL)에 연결할 수 있다. 전에는 서버의 종류를 드라이버 ID에 든 글자(`babelfish`, `azure`, `fabric`)로만 알아봤다. 그래서

- 드라이버를 복사하면 ID가 달라져 Babelfish와 Azure를 SQL Server로 봤다.
- 보통의 SQL Server 드라이버로 Babelfish에 연결하면 SQL Server로 봤다. 역슬래시 뒤에 줄바꿈이 오는 글이 다르게 저장되고, 없는 뷰를 읽었다.
- `fabric`이 든 드라이버는 없어서 Fabric 확인은 한 번도 맞지 않았다.

## 구조

| 메서드 | 묻는 것 |
|---|---|
| `SQLServerDataSource.isBabelfish` | 서버가 Babelfish인가. `SERVERPROPERTY('BabelfishVersion')`이 NULL이 아니거나 Babelfish 드라이버 |
| `SQLServerDataSource.isAzureDatabase` | Azure SQL Database(엔진 에디션 5)나 Fabric의 SQL database(12)인가, 또는 Azure 드라이버 |
| `SQLServerDataSource.isAzureDatabaseServer` | 같은 물음에서 드라이버를 뺀 것. Azure 드라이버로 연결한 Azure SQL Managed Instance에는 있고 Azure SQL Database에는 없는 것(Agent, 오류 로그, `sys.master_files`, 서버 범위 이벤트 세션)에 |
| `SQLServerDataSource.isServerlessOrFabric` | Fabric의 Warehouse·SQL analytics endpoint나 Synapse serverless인가(모두 11) |
| `SQLServerDataSource.isSynapseDatabase` | Synapse(6, 11) |
| `SQLServerDataSource.supportsBackup` | `BACKUP DATABASE`가 있는가. 위의 것이 모두 아닐 때 |
| `SQLServerUtils.isBabelfish` | 데이터 소스의 종류를 모르는 곳에서 묻는 같은 답 |
| `SQLServerUtils.isDriverAzure`, `isDriverBabelfish` | 드라이버와 그 복사본([driver-copies.md](driver-copies.md)). 연결하기 전이나 연결 설정에 대한 물음에만 |

`SQLServerDataSource.readServerProperties`가 첫 세션에서 맨 먼저 버전, 엔진 에디션, Babelfish 버전을 쿼리 하나로 읽는다. 버전과 에디션을 따로 읽던 쿼리 둘을 대신하므로 연결의 쿼리는 하나 줄었다. 첫 세션은 데이터 소스의 상위 생성자 안에서 열린다. 그래서 답을
담는 필드에는 초기값을 쓰지 않는다. 쓰면 생성자가 읽은 답을 지운다.

## 결정

- **읽지 못했거나 NULL이면 SQL Server로 본다.** 드라이버가 Babelfish나 Azure의 것이면 전처럼 드라이버를 따른다.
- **서버가 답해도 드라이버로 정하는 것**
  - 데이터베이스 목록의 기본값(모두 또는 연결한 것만): 연결 설정의 기본값이다. SQL Server 드라이버로 Azure에 연결한 사용자의 목록이 줄지 않는다.
  - 세션이 데이터베이스를 옮길 수 있는가(`supportsCatalogChange`): Azure SQL Database에는 다른 데이터베이스로 가는 `USE`가 없다. 옮길 수 있다고 두면 다른 데이터베이스의 쿼리 창을 서버가 거절하고, 없다고 하면
    알리는 것 없이 지금 데이터베이스에 남을 수 있다. SQL Server 드라이버의 연결은 거절을 받는 쪽으로 둔다.
  - `nvarchar` 길이의 단위, 모듈 정의를 읽는 함수, 로그인 이름을 읽는 식: 드라이버를 따르는 까닭을 확인할 Azure 서버가 없다.
- **URL의 `;encrypt=true`**는 연결하기 전에 정하므로 드라이버를 본다. Azure 드라이버의 복사본에도 붙는다.
- **실제 실행 계획**은 연결하기 전에는 드라이버로, 연결한 뒤에는 서버의 답으로도 정한다.

## 달라진 것

| 연결 | 전 | 후 |
|---|---|---|
| Babelfish, SQL Server 드라이버나 복사한 드라이버 | SQL Server로 봄 | Babelfish 드라이버와 같음 |
| Azure SQL Database, SQL Server 드라이버 | 없는 `sys.master_files`로 크기를 읽음. Back Up…이 보임 | 읽지 않음. 보이지 않음 |
| Fabric의 Warehouse | 트랜잭션과 세션 번호를 SQL Server의 문장으로 물음 | 묻지 않음([idle-transactions.md](idle-transactions.md)) |
| Fabric의 SQL database | 없는 `sys.master_files`로 크기를 읽음. Back Up…이 보임 | 읽지 않음. 보이지 않음 |
| Fabric의 SQL database(작업 1038) | SQL Server Agent 노드가 보임. Disk Usage와 Server Logs가 없는 뷰와 프로시저를 읽음. 실행 추적이 서버 범위 이벤트 세션을 만들려 함 | 노드가 없음. 두 화면은 이 에디션에 없다고 알림. 추적은 실행하기 전에 거절 |
| Babelfish와 Fabric의 Warehouse, 연결의 첫 세션(작업 1038) | 서버의 종류를 알기 전에 `SELECT @@SPID`로 번호를 읽음 | 다른 세션처럼 읽지 않음 |
| 복사한 Azure 드라이버 | SQL Server 드라이버와 같음 | Azure 드라이버와 같음 |
| SQL Server | | 같음 |

## 확인

- SQL Server 2022에서 연결하고, 데이터베이스와 테이블 14개의 정의, 인덱스, 트리거를 읽었다. 보낸 문장은 위 쿼리 하나로 합친 것 말고 모두 같고, 정의도 같았다.
- Babelfish, Azure, Fabric 서버는 없다. SQL Server로 가는 쿼리의 두 속성만 다른 값으로 바꾸어 앱의 판단을 확인했다. 그 서버들에서 실제로 되는지는 확인하지 못했다. 근거는 문서다: Babelfish의 속성은 AWS의 "Identifying your version of
  Babelfish", 엔진 에디션, `BACKUP`, `sys.master_files`, `USE`는 Microsoft Learn.
- Fabric의 SQL database에 없는 것(작업 1038)도 서버 없이 Microsoft Learn으로만 정했다. SQL Server Agent: "Limitations for SQL database"의 기능 표에 "No". `sys.master_files`: SQL Server와 Azure SQL Managed Instance에만 있음. 오류 로그: `sp_readerrorlog`가 SQL Server에만 있음. 이벤트 세션: `CREATE EVENT SESSION`이 `ON DATABASE`만 받음.

## 한계

- 실행 추적 명령은 Azure SQL Database와 Fabric의 SQL database에서도 보이고, 실행할 때 거절한다.

## 변경 이력

- 2026-12-28: Fabric의 SQL database에 없는 Agent, 파일 크기, 오류 로그, 서버 범위 이벤트 세션을 묻지 않음. 첫 세션도 서버의 종류를 먼저 앎(작업 1038). 회귀 테스트는 실행하지 않았다. 영향받을 수 있는 기능: SQL Server의 연결 열기, 탭의 세션 번호, Agent 노드, Disk Usage, Server Logs, 실행 추적.
- 2026-12-28: 처음 작성. 서버의 종류를 서버에 물음, 복사한 드라이버를 알아봄, 맞지 않던 Fabric 확인을 에디션으로 대신함(작업 954). 회귀 테스트는 실행하지 않았다. 영향받을 수 있는 기능: SQL Server 계열의 모든 연결(탐색기, DDL, 실행 계획, 백업, Agent,
  트랜잭션 확인).
