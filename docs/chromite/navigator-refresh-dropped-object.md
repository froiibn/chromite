# 노드 새로 고침과 서버에서 지워진 개체

## 목적

다른 연결(다른 도구, 다른 사람, 쿼리 창이 아닌 길)이 테이블·뷰·트리거·루틴 같은 개체를 지운 뒤, 개체 탐색기나 개체 세부 정보에서 그 노드만
새로 고치면 노드가 트리에서 빠지게 한다. 서버에 있는 개체의 노드는 새로 고쳐도 남는다(파티션처럼 테이블 캐시에 없는 개체도). 같은 개체를 보이는 다른 폴더(스키마의 가상 Indexes·Triggers 폴더 등)의 노드와 그 개체에 딸린
개체(지운 테이블의 인덱스·트리거)의 노드도 함께 빠진다. 지우고 다시 만든 개체는 전처럼 같은 노드가 새 정의로 남는다. 모든 드라이버에 해당한다.

## 구조

| 번들 | 클래스 | 역할 |
|---|---|---|
| `model` | `DBPRefreshableObject.refreshObject` | 약속: 다시 읽은 자기 자신이나 같은 종류의 새 객체를 준다. null은 개체가 없어졌다는 뜻 |
| `model.jdbc` | `JDBCObjectLookupCache.refreshObject`, `JDBCStructLookupCache.refreshObject` | 그 개체 하나를 다시 읽어(`reloadObject`) 캐시의 객체에 복사한다(`deepCopyCachedObject`). 서버에 없으면 캐시에서 빼고 null을 준다. 목록이 다 읽히지 않았고 그 개체도 캐시에 없으면(캐시를 비우기 전에 얻은 개체) 목록을 읽고 캐시 키(고유 이름)로 찾은 것(없으면 null)을 준다 |
| `model` | `DBNDatabaseNode.refreshNode` | 개체의 `refreshObject`가 null이면 `DBNModel.removeObjectNodes`로 그 개체와 딸린 개체의 노드를 모두 빼고 null을 준다 |
| `model` | `DBNModel.removeObjectNodes` | 그 개체를 보이는 노드 전부와, 부모를 따라 올라가면 그 개체가 나오는 개체의 노드를 각자의 부모에서 뺀다(노드마다 제거 사건). 아무것도 읽지 않는다 |
| `model` | `DBNDatabaseNode.removeMissingNodes` | 위 노드나 폴더의 새로 고침에서, 다시 읽은 목록에 없는 개체의 노드를 버린다(제거 사건). 목록이 비어도 같다 |
| `ui.swing` | `ObjectExplorerPanel` | 제거 사건에 행을 뺀다(`databaseNodeRemoved`). 트리의 Refresh가 새로 고친 노드가 null이면 그 행도 뺀다(`loadChildren` → `removeNode`) |
| `ext.oracle` | `OracleSchema.JavaCache`, `OracleSchema.SchedulerJobCache` | 한 개체를 읽는 캐시(`JDBCObjectLookupCache`). Java 클래스와 스케줄러 작업의 `refreshObject`가 이 캐시의 `refreshObject`를 부른다 |
| `ext.oracle` | `OracleTablePartition.refreshObject`, `OracleTablePhysical.refreshPartition` | 파티션은 테이블의 파티션 캐시로 다시 읽는다. 하위 파티션은 파티션의 하위 파티션 목록을 다시 읽어 같은 이름의 것(없으면 null)을 준다 |
| `model.jdbc` | `JDBCStructLookupCache.reloadObject` | 한 개체를 읽을 때 이름이 같은 행을 고른다. 방언이 대소문자 무시 찾기면 이름이 대소문자만 다른 행도 받는다. 그 밖의 행은 받지 않는다 |
| `ext.mysql` | `MySQLPartition.refreshObject`, `MySQLTable.refreshPartition` | 파티션·하위 파티션은 테이블의 파티션 캐시를 다시 읽어 같은 이름의 새 객체(없으면 null)를 준다 |
| `ext.mysql` | `MySQLPackage.refreshObject` | MariaDB 패키지는 카탈로그의 패키지 캐시(한 개체를 읽는 캐시)로 자기 행을 다시 읽는다 |
| `ext.hana`, `ext.cubrid` | `HANAPartition.refreshObject`, `HANATable.refreshPartition`, `CubridPartition.refreshObject`, `CubridTable.refreshPartition` | 파티션은 테이블의 파티션 캐시를 다시 읽어 같은 이름의 새 객체(없으면 null)를 준다 |
| `ext.kingbase`, `ext.gaussdb` | `KingbaseProcedure`·`KingbaseFunction`·`GaussDBProcedure`·`GaussDBFunction`의 `refreshObject` | 루틴은 목록을 읽은 그 드라이버의 캐시(스키마의 프로시저·함수 캐시, GaussDB 패키지 루틴은 패키지의 캐시)로 OID로 다시 읽는다 |
| `ext.mssql` | `SQLServerExtendedPropertyCache.prepareLookupStatement` | 한 확장 속성을 다시 읽을 때 이름으로 거른다 |

새로 고침이 드라이버 캐시까지 가는 길: 개체 탐색기의 Refresh(펼친 노드, `ObjectExplorerPanel.loadChildren`), 개체 세부 정보의 Refresh
(`ObjectDetailsPanel.loadGroups`), 그것이 그리기만 하는 노드의 Refresh(`refreshOutsideNode`), 쿼리 창 DDL 뒤의 노드 다시 읽기
(`SqlMetadataRefresh`), 데이터 전송·스키마 비교·저장 뒤의 노드 다시 읽기 → `DBNDatabaseNode.refreshNode` → 개체의 `refreshObject`
(테이블·뷰는 `getTableCache().refreshObject`, 트리거는 트리거 캐시 등) → 위의 일반 캐시.

## 설계 결정과 이유

- **null은 일반 캐시가 준다.** `DBPRefreshableObject.refreshObject`의 약속이 "null은 지워졌다는 뜻"이고 `DBNDatabaseNode.refreshNode`도
  null일 때만 노드를 뺀다. 일반 캐시는 서버에서 개체를 찾지 못하면 캐시에서 빼고도 옛 객체를 돌려주어 약속을 어겼다. 그래서 모든 드라이버의
  테이블·뷰·트리거·루틴 등에서 노드가 남았고, 남은 노드는 모델의 캐시에 없는 개체를 보였다. 드라이버마다 감싸지 않고 일반 캐시에서 고쳤다.
  PostgreSQL 루틴 캐시에 있던 같은 목적의 덮어쓰기(결함 509)는 필요 없어져 지웠다.
- **노드는 모두 뺀다.** 전에는 새로 고친 노드의 부모 폴더에서 같은 객체를 보이는 첫 자식 하나만 뺐다. 한 개체를 여러 폴더가 보이고(MySQL·MariaDB의
  데이터베이스 Triggers 폴더와 테이블의 Triggers 폴더), 지운 테이블의 인덱스는 스키마의 가상 Indexes 폴더에 남는다. 삭제 명령의 제거 사건과
  같은 `DBNModel.removeObjectNodes`를 써서 같은 결과가 되게 했다(앱 변경 386).
- **목록이 다 읽히지 않았어도 그 개체를 다시 읽는다(작업 982).** 테이블 하나만 이름으로 읽은 캐시(쿼리 창의 결과, Agent, 저장된 작업)에서는
  일반 캐시가 목록을 읽었는데, 목록 병합(`mergeCache`)은 같은 이름의 옛 객체를 그대로 둔다. 그래서 첫 새로 고침이 열, 주석, 형식을 바꾸지 않았고
  두 번째에야 바뀌었다. 이제 캐시에 있는 개체는 목록과 관계없이 그 개체만 다시 읽는다. 목록 전체를 읽지 않으므로 큰 스키마에서 더 빠르다.
  병합이 옛 객체에 새 상태를 복사하게 하는 방법은 쓰지 않았다: 새로 고침이 아닌 첫 목록 읽기가 열린 편집기의 객체를 바꾼다.
- **PostgreSQL 스키마 하나는 이름 그대로 찾는다(작업 982).** 전에는 개체 필터와 같은 길로 찾아 이름의 `_`가 LIKE의 아무 글자였고, 일반 캐시는
  첫 행을 받는다. 그래서 `app21`이 있는 데이터베이스에서 스키마 `app_1`을 새로 고치면 그 노드의 이름과 OID가 `app21`의 것이 되었고, 그 뒤의
  명령은 다른 스키마에 갔다. 목록을 다 읽은 뒤에는 전에도 그랬고, 위의 변경으로 다 읽지 않은 때에도 그렇게 될 것이어서 함께 고쳤다.
- **캐시를 비우기 전에 얻은 개체는 캐시 키로 찾는다(작업 986).** 캐시 키는 고유 이름(`DBPUniqueObject`: PostgreSQL 루틴의 `f(int4)`, SQL Server
  확장 속성의 `이름:번호:번호`)인데 이름으로 찾아, 서버에 있는 개체에 null을 주었다(탐색기에서는 노드가 빠지는 답이다).
- **드라이버의 덮어쓰기도 같은 약속을 지킨다.** Oracle 패키지 캐시는 위의 문제를 피하려고 일반 캐시를 덮어써 늘 행 하나를 다시 읽었고, 이
  덮어쓰기가 서버에 없는 패키지에도 옛 객체를 주어 노드가 남았다(결함 515). 작업 982 뒤로는 일반 캐시가 같은 일을 하므로 지웠다.
  Java 클래스와 스케줄러 작업은 캐시를 비우거나 캐시에서 빼기만 하고 자기 자신을 주어, 지운 개체의 노드가 남고 다시 만든 작업은 옛 정의를
  보였다. 두 캐시를 한 개체를 읽는 캐시로 바꿔 일반 캐시의 새로 고침을 쓰게 했다. Java 클래스의 행에서 읽는 필드는 `final`을 뗐다(복사가
  `final` 필드를 건너뛰어 다시 만든 클래스의 속성이 옛 값으로 남기 때문이다).
- **파티션은 테이블 캐시로 새로 고치지 않는다.** Oracle 파티션 클래스는 테이블 클래스를 물려받아 새로 고침이 스키마의 테이블 캐시까지 갔다. 그
  캐시에는 파티션이 없어 결함 512 뒤로는 있는 파티션·하위 파티션도 "지워짐"(null)이 되어 노드가 빠졌다. 파티션은 테이블의 파티션 캐시로 새로
  고친다. 하위 파티션은 캐시가 없어 파티션의 목록을 다시 읽고 같은 이름의 새 객체를 준다(노드가 새 객체로 바뀐다. 같은 파티션의 다른 하위
  파티션 노드는 자기를 새로 고칠 때까지 옛 객체를 보인다).
- **다른 드라이버의 파티션도 같다(결함 518).** MySQL·MariaDB, HANA, CUBRID 파티션도 테이블 클래스를 물려받아 테이블 캐시로 새로 고쳤고 결함
  512 뒤로 있는 파티션의 노드가 빠졌다. 세 드라이버의 파티션 캐시는 한 행을 읽지 못하는 목록 캐시라, 테이블의 파티션 캐시를 비우고 다시 읽어 같은
  이름의 새 객체를 준다. 노드는 새 객체로 바뀌고(하위 파티션 노드도), 같은 테이블의 다른 파티션 노드는 자기를 새로 고칠 때까지 옛 객체를 보인다.
- **루틴은 목록을 읽은 캐시로 새로 고친다(결함 518).** Kingbase·GaussDB 루틴은 PostgreSQL 루틴 객체를 물려받아 PostgreSQL 스키마의 루틴 캐시로
  새로 고쳤다. 그 캐시는 두 드라이버에서 읽히지 않고 키가 서명(`f(int4)`)이라 다시 읽은 목록에서 이름(`f`)으로 찾지 못해 있는 루틴도 null이었다.
  탐색기 목록을 만든 드라이버 캐시로 새로 고친다. 그 캐시는 OID로 행을 찾으므로 다른 연결이 지우고 같은 이름·서명으로 다시 만든 루틴은 OID가
  바뀌어 노드가 빠진다(폴더를 새로 고치면 새 루틴이 나온다). 이름과 서명으로 찾는 것은 PostgreSQL 루틴 캐시의 다시 읽기(`ProceduresCache.reloadObject`)를
  두 드라이버의 시스템 표(`sys_proc` 등)에 맞춰 옮겨야 해 하지 않았다.
- **다시 읽기는 이름으로 거른다(결함 518).** 일반 캐시(`JDBCObjectLookupCache.reloadObject`)는 조회문의 첫 행을 그 개체로 받는다. SQL Server 확장
  속성의 조회문은 소유 개체의 속성을 모두 읽어, 새로 고친 속성이 첫 속성의 이름·값으로 바뀌고 지운 속성도 남았다. 조회문을 이름으로 거른다.
  `JDBCStructLookupCache.reloadObject`의 대소문자 무시 대안은 이름이 다른 아무 행이나 받던 것을 대소문자만 다른 행으로 좁혔다(MySQL 클라이언트 쪽
  거르기의 LIKE처럼 다른 이름이 걸리는 조회에서 다른 개체가 복사되지 않게).
- **캐시 객체는 그대로 둔다.** 다시 읽은 개체는 전처럼 캐시에 있던 객체에 복사한다. 다른 객체와 노드가 그 객체를 잡고 있기 때문이다.
- **목록 필드는 복사하지 않는다(그대로 둠).** `AbstractObjectCache.deepCopyCachedObject`는 목록(`Collection`) 필드와 `final` 필드를 건너뛴다.
  목록의 원소가 다시 읽은 새 객체를 부모로 잡고 있어(예: 루틴 매개변수의 루틴) 그대로 옮기면 캐시의 객체가 버려질 객체의 자식을 갖게 된다.
  목록 필드는 대부분 처음 쓸 때 읽는 캐시이고, 개체의 `refreshObject`가 비운다(PostgreSQL 테이블의 상속 목록, MySQL 테이블의 참조 목록,
  PostgreSQL 스키마의 기본 권한). 행을 읽을 때 채우는 목록은 PostgreSQL 계열 루틴의 매개변수뿐이라 루틴 캐시가 새 루틴 것을 자기 것으로 만들어
  받는다(`PostgreSchema.ProceduresCache.deepCopyCachedObject` → `PostgreProcedure.setParametersFrom`, 결함 509). 일반 복사에서 부모를 바꿔 끼울
  방법이 없어 일반 복사는 바꾸지 않았다.

### 스키마와 데이터베이스

작업 1084(2027-01-02). 26.6.0까지 다른 연결이 지운 스키마와 데이터베이스는 그 노드를 새로 고쳐도 남았다. 스키마는 빈 스키마로 보였고(SQL Server, H2), 데이터베이스는 열면 오류였다(MySQL과
MariaDB의 1049, SQL Server의 208). SQL Server에서 지우고 다시 만든 스키마는 새로 고쳐도 비어 있었다. PostgreSQL의 스키마만 전부터 맞았다.

`refreshObject`가 하위 캐시를 비우는 것에 더해 서버에 아직 있는지를 확인하고, 없으면 목록에서 빼고 null을 준다.

| 대상 | 확인 | 있다고 보는 때 |
|---|---|---|
| `SQLServerSchema` | `sys.schemas`를 이름으로 | 읽지 못했을 때, Babelfish |
| `SQLServerDatabase` | `sys.databases`를 이름으로 | 로그인에 `ALTER ANY DATABASE`가 없을 때, 읽지 못했을 때 |
| `MySQLCatalog`(OceanBase, TiDB도) | `SHOW CREATE DATABASE` | 오류가 1049가 아닌 모든 때 |
| `OracleSchema`(YashanDB도) | `ALL_USERS`를 이름으로 | `PUBLIC`, 읽지 못했을 때 |
| `GenericSchema`(H2, Altibase, 일반 드라이버의 스키마) | 스키마 목록을 다시 읽음 | 필터가 있을 때, 목록이 비었거나 읽지 못했을 때, 남은 스키마가 하나뿐일 때 |

- **있는 스키마는 노드를 잃지 않는다.** 연결의 스키마 목록으로 판정하지 않는다. 그 목록에는 필터가 가린 것과 "빈 스키마 숨기기"가 뺀 것이 없다. 그래서 이름 하나를 묻는다. 물을 공통 방법이 없는
  일반 드라이버만 목록을 읽고, 목록이 온전할 때만 믿는다. 빈 스키마를 숨기는 일반 SQL Server·Sybase 연결에서는 판정하지 않는다(`SQLServerGenericSchema.isDropped`).
- **권한이 없어 보이지 않는 것은 지워진 것이 아니다.** `sys.schemas`는 모든 사용자에게 모든 행을 보인다(Microsoft 문서 "Metadata visibility configuration"). `sys.databases`는 `VIEW ANY
  DATABASE`가 없으면 행을 감추고, 오프라인 데이터베이스의 행은 `ALTER ANY DATABASE`가 없으면 감춘다(문서 "sys.databases"). 그래서 행이 없을 때 그 권한도 묻고, 없으면 전처럼 둔다. MySQL은
  `information_schema.SCHEMATA`로는 가릴 수 없지만, `SHOW CREATE DATABASE`는 없는 데이터베이스(1049)와 볼 수 없는 데이터베이스(1044)에 다른 오류를 준다. `ALL_USERS`의 정의에는 권한
  조건이 없다. 권한이 적은 로그인은 만들지 않았으므로 이 항목은 문서와 정의로만 확인했다.
- **일반 드라이버의 한계.** 로그인이 볼 수 있는 스키마만 알려 주는 드라이버에서는 그사이 권한을 잃은 스키마도 빠진다. 연결을 새로 고쳐도 같은 결과다.
- **SQL Server의 스키마는 id로 읽는다.** 객체 목록을 `schema_id`로 읽으므로 새로 고칠 때 id를 받아 같은 객체에 둔다. 새 객체를 만들지 않으므로 열린 창과 기본값 표시가 그대로 이어진다. 서버는 지운
  스키마의 id를 다른 스키마에 다시 쓴다. 그래서 테이블, 뷰, 루틴, 트리거를 혼자 새로 고칠 때도 먼저 스키마의 id를 읽는다(`SQLServerSchema.refreshForObject`, 쿼리 하나). 그러지 않으면 다른
  스키마에 있는 같은 이름의 테이블이 되었다.
- **세션은 건드리지 않는다.** 확인은 목록을 읽는 메타데이터 세션에서 한다. 지운 스키마가 쿼리 창의 기본 스키마나 데이터베이스였으면 그 세션은 그대로 있고(MySQL의 `DATABASE()`도 그 이름), 열린 트랜잭션도
  그대로다. 창의 기본값 표시만 빈다.
- **열린 디자이너의 변경은 남는다.** 지운 스키마의 테이블이면 "더 이상 없습니다", 다시 만든 테이블이면 다시 열라는 알림이 나온다. 지운 테이블과 같은 길이다.
- **스키마 비교.** 고른 뒤에 지운 스키마는 "찾지 못했습니다"로 거절된다. 전에는 H2에서 빈 스키마와 비교했고 MariaDB에서는 서버 오류가 나왔다.

### PostgreSQL의 데이터베이스

작업 1432(2027-01-02). "모든 데이터베이스 표시"를 켠 연결에서 다른 연결이 지운 데이터베이스는 그 노드를 새로 고쳐도 남았다(26.6.0까지). Chromite의 세션이 있었으면 3D000 오류가 나왔고, 없었으면 아무 말이
없었다. 이제 `PostgreDatabase.refreshObject`가 `pg_database`의 자기 행을 먼저 읽고, 없으면 목록에서 빼고 null을 준다.
`KingbaseDatabase`는 그 답을 그대로 준다(전에는 버리고 자신을 줌). 코드로만 확인했다.

- **기본 데이터베이스의 메타데이터 세션에서 묻는다.** 그 데이터베이스의 세션은 지웠으면 열 수 없고, 세션이 없는 데이터베이스는 묻기만 하려고 세션을 열게 된다. 기본 데이터베이스 자신은 묻지 않는다. 연결이 그 안에서
  일하므로, 지웠으면 전처럼 서버의 오류가 나온다. 빼면 연결이 말없이 다른 데이터베이스를 기본으로 삼는다.
- **있다고 보는 때.** 읽지 못했을 때, 답에 기본 데이터베이스의 행도 없을 때(행을 가리는 서버), 같은 OID의 행이 있을 때. 서버는 이름을 세션이 있는 데이터베이스의 인코딩으로 주므로, 인코딩이 다른 데이터베이스에서 읽은
  이름은 다를 수 있다. 그래서 다른 연결이 이름을 바꾼 데이터베이스도 연결을 새로 고칠 때까지 옛 이름으로 남는다.
- **세션은 닫지도 옮기지도 않는다.** PostgreSQL은 세션이 있는 데이터베이스를 `WITH (FORCE)`로만 지우고, 그때 그 세션을 서버가 끝낸다. 그 안의 쿼리 창은 실행하면 서버의 오류를 받고, 다른 데이터베이스로 가지 않는다.
  데이터베이스는 세션이 남아 있는 동안 목록 밖의 인스턴스로 남는다(`PostgreDataSource.removeDatabase`, `getAvailableInstances`). 그래서 연결을 끊을 때 그 세션도 함께 묻고 닫는다.
- **다시 만든 데이터베이스.** 지운 사이에 새로 고치지 않았으면 같은 객체가 새 OID를 받고 캐시를 비운다. Chromite의 세션은 전처럼 실행 복구가 다시 연다. 사이에 새로 고쳐 노드가 빠졌으면 연결을 새로 고칠 때 같은
  객체가 목록에 돌아온다. 쿼리 창은 그 전에도 실행하면 새 데이터베이스에 다시 연결된다.

### 한 종류의 마지막 개체

작업 1443(2027-01-02). 스키마나 폴더를 새로 고칠 때 다시 읽은 목록이 비면 `DBNDatabaseNode.loadTreeItems`가 옛 자식을 버리는 곳까지 가지 않았다(26.6.0까지). 한 종류의 마지막 개체(스키마의 하나뿐인 테이블, 뷰,
루틴, 시퀀스)를 다른 연결이 지우면 노드는 트리에서 빠졌지만 버려지지 않았고 제거 사건도 없었다. 열린 세부 정보는 옛 내용을 그대로 보였고, 그 창의 Refresh도 소용없었다. 부모의 목록에 없는 노드는 `removeChildNode`가 건너뛰었기
때문이다. 테이블 디자이너도 알리지 않았다. 같은 종류의 개체가 하나라도 남으면 맞게 돌았다. 드라이버와 관계없는 공통 코드다.

- **빈 목록도 옛 자식을 버린다**(`removeMissingNodes`). 열린 세부 정보는 그 개체가 더 이상 없다고 보이고, 디자이너는 같은 말을 알리며 저장하지 않은 변경을 둔다.
- **취소된 읽기의 빈 목록은 믿지 않는다.** 캐시는 취소되면 읽지 않고 빈 목록을 준다. 그때는 아무것도 버리지 않고 옛 목록을 둔다.
- **아직 저장하지 않은 새 개체의 노드는 빈 목록에서도 남는다.** 전에는 이때 목록에서 빠졌다.
- **필터가 가린 개체.** 창을 연 뒤 필터로 가리면 노드는 목록에만 없고 창은 계속 쓸 수 있다. 그 개체를 다른 연결이 지우면 창의 Refresh가 노드를 버린다(`removeChildNode`).

## upstream 대비 변경점

- 스키마와 데이터베이스의 새로 고침이 서버에 있는지 확인한다(upstream은 자기 자신을 줌).
- 다시 읽은 목록이 비어도 옛 자식을 버린다(upstream은 트리에서만 뺌).
- `JDBCObjectLookupCache.refreshObject`, `JDBCStructLookupCache.refreshObject`: 서버에 없는 개체에 null을 준다(upstream은 옛 객체).
  목록이 다 읽히지 않았어도 그 개체를 다시 읽는다(upstream은 목록을 읽고 옛 객체를 그대로 둔다).
- PostgreSQL: 스키마 하나를 이름 그대로 찾는다(upstream은 LIKE).
- `DBNDatabaseNode.refreshNode`: null이면 `DBNModel.removeObjectNodes`(Chromite에서 만든 것)로 노드를 모두 뺀다. upstream의
  `removeChildItem`(부모의 첫 자식 하나)은 지웠다.
- Oracle: 패키지 캐시가 일반 캐시의 새로 고침을 쓴다(upstream은 덮어씀). Java·스케줄러 작업 캐시가 한 개체를 읽는 캐시이고 두
  개체의 새로 고침이 그 캐시를 거친다(upstream은 자기 자신을 줌). 파티션의 새로 고침이 파티션 캐시·하위 파티션 목록을 읽는다(upstream은 테이블 캐시).
- MySQL·MariaDB, HANA, CUBRID: 파티션의 새로 고침이 테이블의 파티션 캐시를 읽는다(upstream은 테이블 캐시). MariaDB 패키지의 새로 고침이 패키지
  캐시를 거친다(upstream은 자기 자신을 줌).
- Kingbase·GaussDB: 루틴의 새로 고침이 드라이버의 루틴 캐시를 거친다(upstream은 PostgreSQL 루틴 캐시).
- SQL Server: 확장 속성 조회가 이름으로 거른다(upstream은 소유 개체의 속성 모두).
- `JDBCStructLookupCache.reloadObject`: 대소문자 무시 대안이 대소문자만 다른 행만 받는다(upstream은 이름이 다른 아무 행).

## 새로 고침 감사 (2026-12-20, 결함 518)

결함 512 뒤로 개체의 `refreshObject`가 null을 주면 그 개체의 노드가 모두 빠진다. 모든 번들의 `refreshObject` 덮어쓰기(154개)와 캐시의
`refreshObject`를 부르는 곳을 읽고 두 가지를 판정했다: 서버에 있는 개체가 null을 받는가(노드가 빠짐), 서버에서 지운 개체가 옛 객체를 받는가(노드가 남음).
코드 판정이고, 시험 서버가 있는 PostgreSQL 17, MariaDB 11, MySQL 8.4, SQL Server는 앱에서도 확인했다(아래 "확인 (결함 518)"). 결함 518에서
고친 것은 판정에 "고침"을 적었다(판정은 고친 뒤의 동작).

일반 캐시의 동작(판정의 근거):

- `JDBCObjectLookupCache.refreshObject`(`model.jdbc`): 캐시가 다 읽혔으면 `reloadObject`가 조회문(`prepareLookupStatement`)의 **첫 행을 이름 확인 없이**
  가져와 캐시의 객체에 복사한다. 조회문이 이름으로 거르지 않으면 다른 개체의 행이 복사된다. 다 읽히지 않았으면 목록을 다시 읽고
  `getCachedObject(getName())`으로 찾는다(작업 982 뒤로는 캐시에 없는 개체만, 작업 986 뒤로는 이름이 아니라 캐시 키인 고유 이름 `DBPUniqueObject.getUniqueName()`으로).
- `JDBCStructLookupCache.reloadObject`(`model.jdbc`): 행 가운데 이름이 같은 것을 고른다. 없으면 방언이 대소문자 무시 찾기
  (`useCaseInsensitiveNameLookup`, MySQL·MariaDB의 `lower_case_table_names`≠0)일 때 이름이 대소문자만 다른 첫 행을 준다(고침: 전에는 이름이
  다른 아무 행, `JDBCStructLookupCache.java:157`).
- 결함 512가 바꾼 것은 "다 읽힌 캐시에서 다시 읽기가 행을 못 찾으면 옛 객체 대신 null"뿐이다. 그래서 새 회귀는 "다시 읽기가 있는 개체를 찾지
  못하는 캐시"(개체 종류를 담지 않는 캐시로 새로 고치는 것)에서만 생긴다.

판정: **빠짐** = 서버에 있는 개체의 노드가 빠짐(출시 차단). **다른 행** = 다른 개체의 행이 복사됨. **남음** = 지운 개체의 노드가 남음.
**ID** = OID 같은 내부 번호로 찾음(있는 개체는 남고 지운 개체는 빠짐, 지우고 다시 만든 개체도 빠짐). 맞음 = 있으면 남고 지우면 빠짐. 연결 = 데이터 소스 노드(연결 전체를 다시 읽음, 판정 밖).

| 덮어쓰기 | 번들 | 쓰는 캐시 | 판정 | 근거 |
|---|---|---|---|---|
| `MySQLPartition.refreshObject` → `MySQLTable.refreshPartition` | `ext.mysql` | 테이블의 파티션 캐시(목록을 다시 읽음) | 맞음(**고침**, 전에는 빠짐: 파티션·하위 파티션) | `MySQLPartition.java:168`, `MySQLTable.java:422`, 파티션 캐시 `MySQLTable.java:756`. 전에는 `MySQLTableBase.java:139`의 테이블 캐시(`MySQLCatalog.java:588`)에 파티션이 없어 null. 앱: MariaDB·MySQL에서 있는 `p_keep`·`s_keep`이 남음 |
| `MySQLTable.refreshObject` | `ext.mysql` | 테이블 캐시 | 맞음 | `MySQLTable.java:822` → `MySQLTableBase.java:139`. 파티션 캐시(`MySQLTable.java:756`)는 비우지 않음(아래 "남은 것") |
| `MySQLTableBase.refreshObject` | `ext.mysql` | 테이블 캐시(`JDBCStructLookupCache`) | 맞음 | `MySQLTableBase.java:139`, 조회 `MySQLCatalog.java:588`(서버 쪽 거르기 기본 `=`) |
| `MySQLProcedure.refreshObject` | `ext.mysql` | 루틴 캐시 | 맞음 | `MySQLProcedure.java:234` |
| `MySQLTrigger.refreshObject` | `ext.mysql` | 카탈로그 트리거 캐시 | 맞음 | `MySQLTrigger.java:208` |
| `MySQLPackage.refreshObject` | `ext.mysql` | 카탈로그 패키지 캐시(한 개체를 읽는 캐시, 이름으로 거름) | 맞음(**고침**, 전에는 남음: `return this`) | `MySQLPackage.java:270`, `MySQLCatalog.java:331`, 조회 `MySQLCatalog.java:1065`. 앱: MariaDB에서 지운 `pkg_drop`이 빠짐 |
| `MySQLCatalog` | `ext.mysql` | 카탈로그 캐시에서 뺌 | 맞음(**고침**, 작업 1084) | `SHOW CREATE DATABASE`의 1049 |
| `MySQLUser` | `ext.mysql` | 없음(`return this`) | 남음 | `MySQLUser.java:307` |
| `MySQLDataSource` | `ext.mysql` | — | 연결 | `MySQLDataSource.java:482` |
| `OceanbaseMySQLCatalog` | `ext.oceanbase` | `super` → `MySQLCatalog` | 맞음(**고침**, 작업 1084, 코드로만) | `OceanbaseMySQLCatalog.java:78` |
| `PostgreTableBase.refreshObject` | `ext.postgresql` | 개체 자신의 스키마의 테이블 캐시 | 맞음(선언 파티션, 하위 파티션, 다른 스키마의 파티션, 상속 자식) | `PostgreTableBase.java:262`, 조회 `PostgreSchema.java:899`(`relkind not in ('i','I','c') AND relname=?`). 파티션·자식은 자기 스키마의 테이블 캐시에서 온 객체(`PostgreTable.java:464`, `:489`). 앱: 있는 것은 남고 지운 것은 빠짐 |
| `PostgreTable`, `PostgreTableReal`, `PostgreViewBase`, `PostgreSequence`, `RedshiftTable` | `ext.postgresql` | `super` → 테이블 캐시 | 맞음 | `PostgreTable.java:525`, `PostgreTableReal.java:213`, `PostgreViewBase.java:204`, `PostgreSequence.java:433`, `RedshiftTable.java:75` |
| `PostgreProcedure.refreshObject` | `ext.postgresql` | 스키마 루틴 캐시 | 맞음 | `PostgreProcedure.java:979`, `ProceduresCache.reloadObject`가 이름과 서명으로 찾음(`PostgreSchema.java:1362`) |
| `PostgreTrigger.refreshObject` | `ext.postgresql` | 테이블 트리거 캐시 | 맞음 | `PostgreTrigger.java:370`, 조회 `PostgreTableReal.java:258`(`tgrelid`, `tgname`) |
| `PostgreEventTrigger.refreshObject` | `ext.postgresql` | 데이터베이스 이벤트 트리거 캐시 | 맞음 | `PostgreEventTrigger.java:250` |
| `PostgreDataType.refreshObject` | `ext.postgresql` | 데이터 형식 캐시(자체 `refreshObject`) | 맞음 | `PostgreDataType.java:727`, `PostgreDataTypeCache.java:241` |
| `PostgreSchema.refreshObject` | `ext.postgresql` | 데이터베이스 스키마 캐시 | 맞음(**고침**, 작업 982, 전에는 이름에 `_`가 있으면 다른 행) | `PostgreSchema.java:519`, 조회 `PostgreDatabase.java:1408` |
| `RedshiftExternalTable.refreshObject` | `ext.postgresql` | 외부 테이블 캐시 | 맞음 | `RedshiftExternalTable.java:241` |
| `PostgreJob`, `PostgreJobStep`, `PostgreJobSchedule` | `ext.postgresql` | pgAgent 캐시 | ID | `PostgreJob.java:229`, `PostgreJobStep.java:197`, `PostgreJobSchedule.java:187` |
| `PostgreDatabase` | `ext.postgresql` | 데이터베이스 목록에서 뺌 | 맞음(**고침**, 작업 1432) | `pg_database`. 앱 확인 |
| `PostgreRole`, `PostgreCronScheduler` | `ext.postgresql` | 없음(`return this`) | 남음 | `PostgreRole.java:842`, `PostgreCronScheduler.java:289` |
| `PostgreDataSource` | `ext.postgresql` | — | 연결 | `PostgreDataSource.java:570` |
| `KingbaseProcedure.refreshObject`, `KingbaseFunction.refreshObject` | `ext.kingbase` | 스키마의 Kingbase 프로시저·함수 캐시(탐색기 목록과 같은 캐시) | ID(**고침**, 전에는 빠짐, 결함 512 전부터) | `KingbaseProcedure.java:110`, `KingbaseFunction.java:52`, 캐시 `KingbaseSchema.java:90`, `:133`(OID로 거름). 전에는 읽힌 적 없는 PostgreSQL 루틴 캐시 → 다 읽히지 않은 길 → 키 `f(int4)`와 이름 `f` 불일치 → null. 코드로만(서버 없음) |
| `KingbaseDatabase` | `ext.kingbase` | `PostgreDatabase`의 답 | 맞음(**고침**, 작업 1432) | 전에는 부모의 답을 버리고 `return this`. 코드로만(서버 없음) |
| `GaussDBProcedure.refreshObject`, `GaussDBFunction.refreshObject` | `ext.gaussdb` | 패키지 루틴은 패키지의 루틴 캐시, 그 밖은 스키마의 GaussDB 프로시저·함수 캐시 | ID(**고침**, 전에는 빠짐, 결함 512 전부터) | `GaussDBProcedure.java:86`, `GaussDBFunction.java:52`, 캐시 `GaussDBSchema.java:123`, `:156`, `GaussDBPackage.java:202`(OID로 거름). 패키지 루틴은 스키마가 읽어 둔 패키지 가운데 `propackageid`가 같은 것의 캐시. 코드로만(서버 없음) |
| Greenplum 함수(`GreenplumSchema` 캐시) | `ext.greenplum` | 스키마 함수 캐시 | ID | 조회 `GreenplumSchema.java:166`(OID) |
| `SQLServerTableBase.refreshObject`(테이블, 뷰) | `ext.mssql` | 스키마 테이블 캐시 | 맞음 | `SQLServerTableBase.java:302`, 조회 `SQLServerSchema.java:419`(`o.type IN ('U','S','V','TT') AND o.name = ...`). 앱 확인 |
| `SQLServerTable`, `SQLServerView` | `ext.mssql` | `super` | 맞음 | `SQLServerTable.java:183`, `SQLServerView.java:164` |
| `SQLServerProcedure.refreshObject` | `ext.mssql` | 스키마 루틴 캐시 | 맞음 | `SQLServerProcedure.java:170`, 조회 `SQLServerSchema.java:980`. 앱 확인 |
| `SQLServerTableTrigger.refreshObject` | `ext.mssql` | 스키마 트리거 캐시 | 맞음 | `SQLServerTableTrigger.java:66`, 조회 `SQLServerSchema.java:1041`. 앱 확인 |
| `SQLServerDatabaseTrigger.refreshObject` | `ext.mssql` | 데이터베이스 트리거 캐시 | 맞음 | `SQLServerDatabaseTrigger.java:77`, 조회 `SQLServerDatabase.java:683` |
| `SQLServerExtendedProperty.refreshObject` | `ext.mssql` | 소유 개체의 확장 속성 캐시(이름으로 거름) | 맞음(**고침**, 전에는 다른 행) | `SQLServerExtendedProperty.java:158`, 조회 `SQLServerExtendedPropertyCache.java:46`. 전에는 개체·이름을 쓰지 않고 소유 개체의 속성을 모두 읽어 첫 행(`chr_a`)이 복사됨. 앱: 있는 `chr_b`는 `chr_b`로 남고 지운 `chr_c`는 빠짐 |
| `SQLServerDatabaseFile`, `SQLServerFilegroup` | `ext.mssql` | 자기 행 다시 읽기 | 맞음 | `SQLServerDatabaseFile.java:334`, `SQLServerFilegroup.java:228`(없으면 null) |
| `SQLServerDatabase`, `SQLServerSchema` | `ext.mssql` | 데이터베이스 캐시, 스키마 캐시에서 뺌 | 맞음(**고침**, 작업 1084) | `sys.databases`, `sys.schemas`. 앱 확인 |
| `SQLServerTableColumn`, `SQLServerAgent` | `ext.mssql` | 없음(`return this`) | 남음 | `SQLServerTableColumn.java:373`, `SQLServerAgent.java:242` |
| `SQLServerDataSource` | `ext.mssql` | — | 연결 | `SQLServerDataSource.java:649` |
| Oracle 파티션·하위 파티션, 패키지, Java 클래스, 스케줄러 작업 | `ext.oracle` | 결함 515에서 고침 | 맞음 | `OracleTablePartition.java:509`, `OracleTablePhysical.java:339`, `OraclePackage.java:206`, `OracleJavaClass.java:223`, `OracleSchedulerJob.java:825` |
| `OracleTableBase`, `OracleTable`, `OracleView`, `OracleMaterializedView`, `OracleProcedureStandalone` | `ext.oracle` | 스키마 테이블·루틴 캐시 | 맞음 | `OracleTableBase.java:272`, `OracleTable.java:363`, `OracleView.java:260`, `OracleMaterializedView.java:327`, `OracleProcedureStandalone.java:152` |
| `OracleSchema` | `ext.oracle` | 스키마 캐시에서 뺌 | 맞음(**고침**, 작업 1084) | `ALL_USERS`. 지운 사용자로는 확인하지 못함 |
| `OracleGrantee`, `OracleRole`, `OracleUser` | `ext.oracle` | 없음(`return this`) | 남음 | `OracleGrantee.java:76`(결함 515 "남은 것") |
| `OracleTablespace` | `ext.oracle` | 자기 행 다시 읽기 | 맞음 | `OracleTablespace.java:480` |
| `OracleDataSource` | `ext.oracle` | — | 연결 | `OracleDataSource.java:687` |
| `GenericTableBase.refreshObject` | `ext.generic` | 컨테이너 테이블 캐시(`JDBCStructLookupCache`) | 맞음(메타 모델이 이름으로 거를 때) | `GenericTableBase.java:317`, `GenericMetaModel.java:573`(`getTables`에 이름) |
| `GenericView`, `ClickhouseTable`, `DatabricksTable`, `DatabricksView`, `HiveTable`, `MimerTable`, `MimerView`, `VerticaTable` | 여러 번들 | `super` → `GenericTableBase` | 맞음 | `GenericView.java:79`, `ClickhouseTable.java:209`, `DatabricksTable.java:168`, `DatabricksView.java:153`, `HiveTable.java:72`, `MimerTable.java:224`, `MimerView.java:85`, `VerticaTable.java:136` |
| `HANAPartition.refreshObject` → `HANATable.refreshPartition` | `ext.hana` | 테이블의 파티션 캐시(목록을 다시 읽음) | 맞음(**고침**, 전에는 빠짐) | `HANAPartition.java:170`, `HANATable.java:148`. 전에는 `HANATable.java:130` → `GenericTableBase.java:317`의 테이블 캐시에 그 이름(파티션 번호 `"1"`)의 행이 없어 null. 코드로만(서버 없음) |
| `CubridPartition.refreshObject` → `CubridTable.refreshPartition` | `ext.cubrid` | 테이블의 파티션 캐시(목록을 다시 읽음) | 맞음(**고침**, 전에는 빠짐) | `CubridPartition.java:81`, `CubridTable.java:134`. 전에는 `CubridTable.java:233`의 테이블 캐시 조회(`CubridMetaModel.java:104`)가 파티션 클래스를 빼 null. 코드로만(서버 없음) |
| `CubridTable.refreshObject` | `ext.cubrid` | 일반 테이블 캐시 | 맞음 | 조회가 이름을 거르지 않지만 `JDBCStructLookupCache`가 행 가운데 같은 이름을 고름 |
| Doris·StarRocks 테이블 | `ext.doris`, `ext.starrocks` | 일반 테이블 캐시 | 맞음 | 조회 `DorisMetaModel.java:131`, `StarRocksMetaModel.java:133`이 이름을 거르지 않지만 방언이 대소문자 구분(`DorisDialect.java:39`, `StarRocksDialect.java:59`)이라 같은 이름 행만 고름 |
| `GenericSchema`(`H2Schema`, `SQLServerGenericSchema`, `AltibaseSchema`, `ClickhouseSchema`, `DatabricksSchema`, `HANASchema`, `VerticaSchema`, `MimerSchema` 등) | 여러 번들 | 연결이나 카탈로그의 스키마 목록에서 뺌 | 맞음(**고침**, 작업 1084) | 스키마 목록을 다시 읽음. H2는 앱 확인, 그 밖은 코드로만 |
| `GenericProcedure`, `GenericObjectContainer`(`GenericPackage`, `GenericCatalog`, `ClickhouseCatalog`), `MimerProcedure`, `MimerModuleRoutine`, `MimerUdtMethod`, `VerticaSequence` | 여러 번들 | 없음(`return this`) | 남음 | `GenericProcedure.java:337`, `GenericObjectContainer.java:431`, `VerticaSequence.java:181` |
| `GenericDataSource`, `CubridDataSource`, `DenodoDataSource`, `CloudflareD1Catalog`, `IoTDBDataSource`, `MimerDataSource`, `DamengDataSource`, `DB2DataSource`, `ExasolDataSource`, `AltibaseDataSource`, `JDBCDataSource`, `DataSourceDescriptor` | 여러 번들 | — | 연결 | 각 `refreshObject`가 하위 캐시를 비우고 자기 자신 |
| `AltibaseTable` | `ext.altibase` | `super` → 일반 테이블 캐시 | 맞음 | `AltibaseTable.java:208`, 조회 `AltibaseMetaModel.java:181`(이름) |
| `AltibaseDbLink`, `AltibaseDirectory`, `AltibaseJob`, `AltibaseLibrary`, `AltibaseReplication` | `ext.altibase` | 각자의 한 개체 캐시 | 맞음 | `AltibaseDbLink.java:134`, `AltibaseDirectory.java:90`, `AltibaseJob.java:313`, `AltibaseLibrary.java:97`, `AltibaseReplication.java:248`(조회가 이름으로 거름) |
| `AltibaseTablespace` | `ext.altibase` | 자기 행 다시 읽기 | 맞음 | `AltibaseTablespace.java:532`(없으면 null) |
| `AltibaseGrantee`, `AltibaseRole`, `AltibaseUser`, `AltibasePackage`, `AltibaseProcedureBase` | `ext.altibase` | 없음(`return this`) | 남음 | `AltibaseGrantee.java:78`, `AltibasePackage.java:153`, `AltibaseProcedureBase.java:167` |
| `DB2Table`, `DB2View`, `DB2MaterializedQueryTable`, `DB2Nickname` | `ext.db2` | 스키마의 테이블·뷰·MQT·닉네임 캐시 | 맞음 | `DB2Table.java:203`, `DB2View.java:70`, `DB2MaterializedQueryTable.java:71`, `DB2Nickname.java:124`(조회가 `TABNAME`으로 거름) |
| `DB2TableBase`, `DB2ViewBase`, `DB2Package`, `DB2Routine`, `DB2Schema`, `DB2Sequence`, `DB2Tablespace`, `DB2Trigger`, `DB2XMLSchema`, `DB2RemoteServer`, `DB2Wrapper`, `DB2Module`, `DB2Grantee`, `DB2Role` | `ext.db2` | 없음(`return this`) | 남음 | 각 파일의 `refreshObject`(`DB2Routine.java:180`, `DB2Trigger.java:172` 등) |
| `ExasolFunction`, `ExasolScript` | `ext.exasol` | 목록 다시 읽기 | 맞음 | `ExasolFunction.java:71`, `ExasolScript.java:80` |
| `ExasolGrantee` | `ext.exasol` | 자기 행 다시 읽기 | 지운 개체에 예외(노드 남음, 오류) | `ExasolGrantee.java:97` |
| `ExasolTable`, `ExasolView`, `ExasolTableBase`, `ExasolSchema`, `ExasolConnection`, `ExasolConsumerGroup`, `ExasolPriority`, `ExasolPriorityGroup`, `ExasolSecurityPolicy` | `ext.exasol` | 없음(`return this`) | 남음 | `ExasolTableBase.java:107`, `ExasolSchema.java:276` 등 |
| `DamengRole`, `DamengSequence`, `DamengTablespace` | `ext.dameng` | 없음(`return this`) | 남음 | `DamengRole.java:131`, `DamengSequence.java:138`, `DamengTablespace.java:142` |
| `MimerDatabank`, `MimerGroup`, `MimerProgram`, `MimerStatement`, `MimerUser`, `MimerUserDefinedType` | `ext.mimer` | 없음(`return this`) | 남음 | `MimerDatabank.java:393`, `MimerStatement.java:213` 등 |
| `IoTDBAbstractUser` | `ext.iotdb` | 없음(`return this`) | 남음 | `IoTDBAbstractUser.java:182` |
| `ContinuousObject` | `ext.shardsphere` | 자기 행 다시 읽기 | 맞음 | `ContinuousObject.java:333`(없으면 null) |
| `ShardObject`, `ShardSphereServer`, `StreamSchema` | `ext.shardsphere` | 없음(`return this`) | 남음 | `ShardObject.java:245`, `ShardSphereServer.java:307`, `StreamSchema.java:220` |

캐시의 `refreshObject`를 직접 부르는 곳(노드를 거치지 않음):

| 부르는 곳 | 번들 | 판정 | 근거 |
|---|---|---|---|
| `DBNDatabaseNode.refreshNode` | `model` | null이면 노드를 모두 뺌(위 판정이 그대로 화면에 나옴) | `DBNDatabaseNode.java:366-398` |
| `DBUtils` 두 곳 | `model` | 돌려받은 값을 쓰지 않음(노드 없음) | `DBUtils.java:750`, `DBUtils.java:774` |
| `SqlMetadataRefresh` | `ui.swing` | 노드가 없을 때만 부르고 값을 쓰지 않음 | `SqlMetadataRefresh.java:183` |
| `DatabaseTransferConsumer` 두 곳, `DatabaseTransferUtils`, `DatabaseMappingAttribute` | `data.transfer` | 값을 쓰지 않음 | `DatabaseTransferConsumer.java:1222`, `:1250`, `DatabaseTransferUtils.java:89`, `DatabaseMappingAttribute.java:181` |
| `MetadataTools` | `model.ai` | 노드 없는 컨테이너·개체, 값을 쓰지 않음 | `MetadataTools.java:505` |

## 남은 것

- 열린 개체 세부 정보 문서는 그 개체의 노드가 빠지면 닫히지 않고 그 개체가 더 이상 없다고 보이며 Refresh를 끈다(결함 585, `DocumentNodeBinding`). 그 뒤 같은 이름으로 다시 만들어도 문서는 그대로다. 다시 연결하면 그 자리를
  다시 찾는다.
- 지우고 바로 다시 만든 개체는 같은 노드로 남는다. 위 노드를 새로 고치면 열린 문서의 속성과 목록 탭은 옛 개체의 것이고, 문서의 Refresh가 새 개체를 읽는다. 위 노드의 새로 고침이 DDL 탭만 다시 읽게 한 것은 정한 동작이다
  ([swing-explorer-productivity.md](swing-explorer-productivity.md) "Object Details").
- Oracle 사용자·역할(`OracleGrantee.refreshObject`)은 자기 행을 다시 읽지 않고 하위 캐시만 비운 뒤 자기 자신을 준다. 다른 연결이 지운
  사용자·역할의 노드는 새로 고쳐도 남는다. 이들의 캐시(`OracleDataSource`의 `UserCache`, `RoleCache`)는 한 개체를 읽지 못한다. 시험 서버에서
  로그인·역할을 바꾸지 않는 규칙 때문에 확인할 수도 없어 결함 515에서 고치지 않았다.
- DB2와 Exasol의 스키마, 일반 드라이버의 카탈로그는 남는다.
- GaussDB·Kingbase 루틴 캐시(`ext.gaussdb`, `ext.kingbase`)는 PostgreSQL 루틴 객체를 물려받지만 자기 캐시라 매개변수 받기(`setParametersFrom`)가
  없어, 새로 고친 루틴의 매개변수가 처음 읽은 것으로 남는다(코드로만 확인, 서버 없음). 범위 밖으로 보고했다.
- 감사 표에서 "남음"인 개체(자기 자신을 주는 사용자·역할, DB2·Exasol·Altibase·Generic·Vertica·Mimer·Dameng의 루틴 등)는
  다른 연결이 지운 뒤 새로 고쳐도 노드가 남는다. 대부분 한 개체를 읽는 캐시가 없어 캐시를 새로 만들어야 하고 시험 서버가 없어 결함 518에서 고치지
  않았다. ExasolGrantee는 지운 개체에 null 대신 오류를 낸다.
- "ID"인 캐시(pgAgent 작업·단계·일정, Greenplum 함수, Kingbase·GaussDB 루틴)는 다른 연결이 지우고 다시 만든 개체의 노드를 뺀다(폴더를 새로
  고치면 다시 나온다).
- MySQL·MariaDB 테이블의 새로 고침은 파티션 캐시를 비우지 않는다. 테이블만 새로 고친 뒤 Partitions 폴더는 그 캐시를 그대로 보인다(앱에서는 폴더를
  다시 펼칠 때 서버와 같은 목록이었다, 결함 518 확인).

## 확인 (2026-12-19, 결함 512)

전 = 결함 509 브랜치(`43b3202281`) 빌드, 후 = 이 브랜치 빌드. 사설 작업 공간·설정·데이터 폴더, 앱 안 테스트 에이전트, 영어, 150 %.
PostgreSQL 17과 MariaDB 11.8(MariaDB 드라이버. 개발 빌드에는 드라이버 파일이 없어 제품에 싣는 것과 같은 3.5.10 jar를 시험 작업 공간의 드라이버에
지정)에 시험용 데이터베이스 `chr_512`를 두고 테이블 `t_drop`(기본 키, 인덱스), `t_keep`과 그 트리거 `trg_drop`, 뷰 `v_drop`, 테이블 `t_recreate`를
만들었다. 앱에서 `t_drop`·`v_drop`·`t_recreate`를 펼치고 `t_keep`의 Triggers 폴더와 스키마(데이터베이스)의 Indexes 폴더(MariaDB는 Triggers 폴더도)를
펼친 뒤 `t_drop`과 `trg_drop`의 개체 세부 정보를 열었다. 두 번째 연결(컨테이너의 psql, mariadb)에서 `t_drop`·`v_drop`·`trg_drop`을 지우고 `t_recreate`를
지운 뒤 열 하나를 더해 다시 만들었다. 그다음 노드 하나씩만 새로 고쳤다: 테이블·뷰는 개체 탐색기의 Refresh, 트리거는 그 개체 세부 정보 문서의 Refresh.

| 경우 | 전 | 후 |
|---|---|---|
| `t_drop` Refresh | 행과 자식 폴더가 남음, 스키마 Indexes 폴더에 `t_drop`의 인덱스 둘이 남음, 세부 정보 문서는 옛 속성 | 행이 빠짐, 스키마 Indexes 폴더의 `t_drop` 인덱스도 빠짐, 트리 선택 없음 |
| `v_drop` Refresh | 행이 남음 | 행이 빠짐 |
| `trg_drop` 세부 정보 Refresh | 트리거 행이 남음, 문서는 옛 속성(PostgreSQL 10행, MariaDB 7행)과 DDL 탭 | 트리거 행이 빠짐(MariaDB는 데이터베이스 Triggers 폴더의 `t_keep.trg_drop`과 테이블 Triggers 폴더의 `trg_drop` 둘 다), 문서는 Properties 탭 하나에 "No properties" |
| `t_recreate`(지우고 다시 만듦) Refresh | 같은 노드, 열 `id`, `added` | 같음 |

- PostgreSQL 루틴(결함 509 덮어쓰기를 지운 뒤): `f_drop(int4)`를 지우고 `f_keep(int4)`를 인자 이름과 본문을 바꿔 다시 만든 뒤 두 세부 정보 문서를 새로
  고쳤다. `f_drop(int4)`는 트리에서 빠지고, `f_keep(int4)`는 남아 모델이 새 OID와 새 매개변수 이름(`c`)이었다.
- 연결을 끊고 다시 연결한 뒤 두 서버에서 새 테이블을 펼치고 다른 연결에서 지운 뒤 Refresh: 행이 빠짐. 두 연결의 Refresh 뒤 목록은 서버와 같았다.
- 앱 로그에 오류가 없었다.
- MySQL 8.4는 개발 빌드에 MySQL 드라이버 파일이 없어(내려받기 질문, 내려받지 않음) 확인하지 못했다. MySQL과 MariaDB는 같은 모델(`ext.mysql`)과 캐시를 쓴다.

## 확인 (2026-12-20, 결함 515)

전 = `origin/command`(`f40ae06bb1`) 빌드, 후 = 이 브랜치 빌드. 사설 작업 공간·설정·데이터 폴더, 앱 안 테스트 에이전트, 영어, 150 %. Oracle 26ai Free
(`FREEPDB1`. 개발 빌드에 드라이버 파일이 없어 로컬 ojdbc11 jar를 시험 작업 공간의 드라이버에 지정)에 시험용 스키마 `CHR_515`(로그인 없는 사용자)를
만들고 패키지 `PKG_DROP`·`PKG_KEEP`(명세와 본문), 범위 파티션 테이블 `T_PART`(P1–P3), 범위-목록 하위 파티션 테이블 `T_SUB`, 스케줄러 작업
`J_DROP`·`J_KEEP`, Java 소스 `JDrop`·`JKeep`을 두었다. 앱에서 펼치고 두 패키지의 개체 세부 정보를 연 뒤, 두 번째 세션(컨테이너의 sqlplus)에서
`PKG_DROP`·P2·`SP1_B`·`J_DROP`·`JDrop`을 지우고, `PKG_KEEP`(본문 변경, 프로시저 하나 추가)·`J_KEEP`(동작 변경)·`JKeep`(소스 변경)을 지우고 다시 만든
뒤 노드 하나씩 개체 탐색기의 Refresh를 눌렀다(`PKG_KEEP`은 세부 정보 문서의 Refresh도).

| 경우 | 전 | 후 |
|---|---|---|
| `PKG_DROP` Refresh | 행과 자식(P1, Dependencies)이 남음 | 행이 빠짐, 트리 선택 없음 |
| `PKG_KEEP`(다시 만듦) 세부 정보 Refresh와 트리 Refresh | 새 본문(DDL 탭)·새 DDL 시각·프로시저 `P_NEW` | 같음 |
| 파티션 P1(있음) Refresh | 행이 빠짐 | 행이 남음, 같은 객체(경계값 100) |
| 파티션 P2(지움) Refresh | 행이 빠짐 | 행이 빠짐 |
| 하위 파티션 `SP1_A`(있음), 파티션 `SP2`(있음) Refresh | 행이 빠짐 | 행이 남음 |
| 하위 파티션 `SP1_B`(지움) Refresh | 행이 빠짐 | 행이 빠짐 |
| `J_DROP` Refresh | 행이 남음 | 행이 빠짐 |
| `J_KEEP`(다시 만듦) Refresh | 행이 남음, 모델은 옛 동작 | 행이 남음, 새 동작 |
| `JDrop` Refresh | 행이 남음 | 행이 빠짐 |
| `JKeep`(다시 만듦) Refresh | 새 소스 | 같음 |

- 테이블 `T_PART` Refresh와 Packages 폴더 Refresh는 전처럼 서버와 같은 목록을 보였다.
- 연결을 끊고 다시 연결한 뒤 새 패키지를 펼치고 다른 세션에서 지운 뒤 Refresh: 행이 빠짐. 파티션 P3 Refresh: 행이 남음.
- 연결을 끊고 다시 연결한 뒤 파티션을 새로 고치면 앱 로그에 경고 `Object 'USERS' not found`가 한 줄 남는다(화면의 Tablespace 속성은 `USERS`).
  테이블 Refresh에서는 남지 않는다. 그 밖의 오류는 없었다.

## 확인 (2026-12-20, 결함 518)

전 = 결함 515 브랜치(`08d69595a2`) 빌드, 후 = 이 브랜치 빌드. 사설 작업 공간·설정·데이터 폴더, 앱 안 테스트 에이전트, 영어, 150 %. PostgreSQL 17,
MariaDB 11.8, MySQL 8.4(개발 빌드에 MySQL 드라이버 파일이 없어 MariaDB 드라이버 3.5.10 jar를 시험 작업 공간의 MySQL 드라이버에 지정), SQL Server
2022에 시험용 데이터베이스 `chr_518`을 두었다.

- PostgreSQL: 범위 파티션 테이블 `p_range`와 파티션 `p_keep`·`p_drop`, 목록으로 다시 나눈 파티션 `p_sub`(`p_sub_keep`·`p_sub_drop`), 다른 스키마
  `chr_518_other`의 파티션 `p_other`, 상속 부모 `inh_parent`와 자식 `inh_keep`·`inh_drop`.
- MariaDB·MySQL: 범위 파티션 테이블 `t_part`(`p_keep`·`p_drop`·`p_max`), 범위-해시 하위 파티션 테이블 `t_sub`(`s_keep`·`s_drop`, 각 하위 파티션 둘).
  MariaDB에는 패키지 `pkg_keep`·`pkg_drop`(Oracle 모드, 명세와 본문)도 두었다.
- SQL Server: 테이블 `t_keep`·`t_drop`, 뷰 `v_drop`, 프로시저 `pr_keep`·`pr_drop`, `t_keep`의 트리거 `trg_keep`·`trg_drop`과 확장 속성 `chr_a`·`chr_b`·`chr_c`.

앱에서 폴더를 펼친 뒤 두 번째 연결(컨테이너의 psql, mariadb, mysql, sqlcmd)에서 `_drop` 개체와 `chr_c`를 지우고(MariaDB·MySQL은
`ALTER TABLE ... DROP PARTITION`), 노드 하나씩 개체 탐색기의 Refresh를 눌렀다. 전과 후는 같은 절차(`chr_518`을 다시 만듦)다.

| 경우 | 전 | 후 |
|---|---|---|
| PostgreSQL 파티션 `p_keep`, 하위 파티션 `p_sub_keep`, 다른 스키마 파티션 `p_other`, 상속 자식 `chr_518.inh_keep`(있음) | 행이 남음, 같은 객체 | 같음 |
| PostgreSQL `p_drop`, `p_sub_drop`, `chr_518.inh_drop`(지움) | 행이 빠짐 | 같음 |
| MariaDB·MySQL 파티션 `p_keep`, 하위 파티션이 있는 파티션 `s_keep`(있음) | 행이 빠짐(하위 파티션도) | 행이 남음(하위 파티션 `s_keepsp0`·`s_keepsp1`도), 새 객체 |
| MariaDB 하위 파티션 `s_keepsp0`(있음) | (파티션과 같은 길) | 행이 남음, 새 객체 |
| MariaDB·MySQL `p_drop`, `s_drop`(지움) | 행이 빠짐 | 같음 |
| MariaDB·MySQL 테이블 `t_part` Refresh 뒤 Partitions 폴더 | `p_keep`, `p_max` | 같음 |
| MariaDB 패키지 `pkg_drop`(지움) | 행이 남음 | 행이 빠짐 |
| MariaDB 패키지 `pkg_keep`(있음) | 행이 남음 | 같음 |
| SQL Server `t_drop`, `v_drop`, `pr_drop`, `trg_drop`(지움) | 행이 빠짐 | 같음 |
| SQL Server `pr_keep`, `trg_keep`(있음) | 행이 남음 | 같음 |
| SQL Server 확장 속성 `chr_b`(있음) | 이름이 `chr_a`로 바뀜 | `chr_b`로 남음 |
| SQL Server 확장 속성 `chr_c`(지움) | 남고 이름이 `chr_a`로 바뀜(폴더에 `chr_a`가 셋) | 행이 빠짐(폴더에 `chr_a`, `chr_b`) |

- 전후 모두 앱 로그에는 SQL Server 행 수 읽기 취소(`HY008`, "Can't fetch row count") 한 줄 말고 오류가 없었다.
- HANA, CUBRID, Kingbase, GaussDB는 시험 서버가 없어 코드로만 확인했다(파티션·루틴의 새로 고침이 목록을 읽은 캐시를 거치는 것).
- `JDBCStructLookupCache`의 대소문자 무시 대안은 `lower_case_table_names`≠0 서버가 없어 앱에서 확인하지 못했다(시험 서버는 0).

## 확인 (2027-01-02, 작업 1443)

개체 탐색기의 Refresh와 문서의 Refresh로 확인했다. 개체는 다른 연결이 지웠다. 고치기 전 빌드에서는 PostgreSQL 17에서 재현했다: 스키마의 하나뿐인 테이블, 뷰, 함수, 시퀀스의 문서가 모두 옛 내용으로 남고 디자이너는 알리지 않았다.
같은 종류가 하나씩 더 있으면 넷 모두 더 이상 없다고 보였다.

| 경우 | 고친 뒤 |
|---|---|
| 지운 뒤 스키마를 새로 고침: PostgreSQL 17, MariaDB, MySQL 8.4, SQL Server, Oracle, H2 | 테이블·뷰·루틴·시퀀스(있는 제품)의 문서가 더 이상 없다고 보임. 디자이너는 알리고 변경을 둠 |
| 지운 뒤 폴더나 연결을 새로 고침, 문서의 Refresh만 누름, 필터로 가린 뒤 문서의 Refresh(PostgreSQL 17) | 같음 |
| 지우고 다시 만든 뒤 스키마를 새로 고침(여섯 제품) | 같은 노드가 남음. 문서의 Refresh 뒤 새 번호(PostgreSQL, SQL Server). 디자이너는 다시 열라고 알리고 변경을 둠 |
| 지우고 새로 고친 뒤 다시 만듦(여섯 제품) | 문서는 더 이상 없다고 보이는 채로 남음 |

- H2의 루틴은 확인하지 않았다. 취소된 읽기와 저장하지 않은 새 개체는 코드로만 확인했다.

## 변경 이력

- 2026-12-19 최초 작성: 노드 새로 고침이 서버에 없는 개체에서 일반 캐시의 null을 받아 그 개체와 딸린 개체의 노드를 모두 뺌, PostgreSQL 루틴 캐시의
  같은 목적 덮어쓰기 지움, 목록 필드를 복사하지 않는 이유 (결함 512, `chromite/defect-512-refresh-dropped-object`). 회귀 테스트는 실행하지 않았다.
  영향받을 수 있는 기능: 모든 드라이버의 노드 새로 고침(개체 탐색기 Refresh, 개체 세부 정보 Refresh, 쿼리 창 DDL 뒤 노드 다시 읽기, 데이터 전송·
  스키마 비교·테이블 디자이너 저장 뒤 노드 다시 읽기), 서버에 없는 개체를 새로 고친 뒤의 열린 개체 세부 정보 문서
- 2026-12-20 Oracle 패키지 캐시의 새로 고침이 서버에 없는 패키지에 null을 줌, Java·스케줄러 작업이 캐시로 자기 행을 다시 읽음, 파티션이 테이블 캐시
  대신 파티션 캐시·하위 파티션 목록으로 새로 고침(결함 512 뒤 있는 파티션의 노드도 빠지던 것) (결함 515, `chromite/defect-515-oracle-package-refresh`).
  회귀 테스트는 실행하지 않았다. 영향받을 수 있는 기능: Oracle과 같은 캐시를 물려받는 YashanDB의 패키지·Java 클래스·스케줄러 작업·파티션 노드
  새로 고침, Java 클래스와 스케줄러 작업 목록 읽기, 이름으로 Java 클래스 찾기(`OracleObjectType.JAVA_CLASS`)
- 2026-12-20 모든 번들의 `refreshObject` 덮어쓰기와 캐시 새로 고침 호출을 감사해 표로 남김. MySQL·MariaDB·HANA·CUBRID 파티션이 테이블의
  파티션 캐시로, Kingbase·GaussDB 루틴이 드라이버의 루틴 캐시로 새로 고침(있는 개체의 노드가 빠지던 것), MariaDB 패키지가 패키지 캐시로 새로
  고침(지운 패키지가 남던 것), SQL Server 확장 속성 조회가 이름으로 거름(다른 속성의 행이 복사되던 것), `JDBCStructLookupCache`의 대소문자 무시
  대안이 대소문자만 다른 행만 받음 (결함 518, `chromite/defect-518-refresh-null-audit`). 회귀 테스트는 실행하지 않았다. 영향받을 수 있는 기능:
  MySQL·MariaDB·HANA·CUBRID 파티션 노드와 세부 정보의 새로 고침, MariaDB 패키지 새로 고침, Kingbase·GaussDB 루틴 새로 고침, SQL Server 확장 속성
  새로 고침과 이름으로 한 속성 찾기, MySQL·MariaDB(`lower_case_table_names`≠0)와 데이터 전송 스트림 모델의 이름으로 한 개체 읽기
- 2026-12-21 감사 표에서 지운 `VerticaUDF`를 뺌(쓰는 곳이 없어 지움, 작업 667, `chromite/cleanup-667-dead-code-found-in-passing`,
  [model-fixes.md](model-fixes.md) "작업 중 찾은 죽은 코드와 틀린 주석")
- 2026-12-28 작업 982(`chromite/task-982-refresh-one-object`): 목록을 다 읽지 않은 캐시에서 한 개체의 새로 고침이 처음에는 아무것도 바꾸지 않던 것을
  고침. `JDBCObjectLookupCache`, `JDBCStructLookupCache`, `JDBCObjectCache.isCached`. Oracle 패키지 캐시의 덮어쓰기를 지움.
  이름에 `_`가 있는 PostgreSQL 스키마의 새로 고침이 다른 스키마를 가져오던 것을 고침(`PostgreDatabase.SchemaCache`). 회귀 테스트는 실행하지
  않았다. 영향받을 수 있는 기능: 모든 드라이버에서 테이블·뷰·루틴·트리거·스키마 하나의 새로 고침, Oracle 패키지 새로 고침
- 2026-12-28 작업 986(`chromite/task-986-exact-object-name`): 개체 하나를 이름 그대로 찾음.
  - 캐시를 비우기 전에 얻은 PostgreSQL 루틴과 SQL Server 확장 속성의 새로 고침이 있는 개체에 null을 주던 것을 고침(두 일반 캐시).
  - 기본 데이터베이스만 보이는 MySQL·MariaDB 연결이 LIKE로 찾아 `app_1`에 `app21`도 보이던 것을 고침(`MySQLDataSource.CatalogCache`).
  - 쓰는 곳이 없던 `GaussDBDatabase.SchemaCache`를 지움. 이름을 거르지 않아 다시 쓰면 다른 스키마를 줄 캐시였다. GaussDB의 스키마는
    `PostgreDatabase.SchemaCache`를 물려받은 `GaussDBSchemaCache`가 읽는다.
  - 회귀 테스트는 실행하지 않았다. 영향받을 수 있는 기능: 루틴과 확장 속성의 새로 고침, MySQL·MariaDB의 데이터베이스 목록
- 2027-01-02 작업 1084(`chromite/task-1084-dropped-schema`): 서버에서 지운 스키마와 데이터베이스의 노드를 새로 고치면 빠진다. SQL Server에서 지우고 다시 만든 스키마를 새로 고치면 새 객체가 보인다("스키마와
  데이터베이스"). 회귀 테스트는 실행하지 않았다.
  영향받을 수 있는 기능: 스키마와 데이터베이스의 새로 고침(SQL Server, MySQL·MariaDB, Oracle, 일반 드라이버), SQL Server의 테이블·루틴·트리거의 새로 고침, 쿼리 창 DDL 뒤의 다시 읽기, 스키마 비교
- 2027-01-02 작업 1432(`chromite/task-1432-dropped-pg-database`): 서버에서 지운 PostgreSQL 데이터베이스의 노드를 새로 고치면 빠진다("PostgreSQL의 데이터베이스"). 회귀 테스트는 실행하지 않았다.
  영향받을 수 있는 기능: PostgreSQL과 이를 잇는 제품에서 데이터베이스와 연결의 새로 고침, 연결 끊기와 그때의 트랜잭션 질문, 지운 데이터베이스의 쿼리 창
- 2027-01-02 작업 1443(`chromite/task-1443-last-child-dropped`): 한 종류의 마지막 개체를 다른 연결이 지운 뒤 새로 고치면 그 노드도 버려진다("한 종류의 마지막 개체"). 회귀 테스트는 실행하지 않았다.
  영향받을 수 있는 기능: 모든 드라이버에서 노드와 폴더의 새로 고침, 열린 개체 세부 정보·테이블 디자이너·ER 다이어그램, 필터로 가린 개체의 새로 고침
