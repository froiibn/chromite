# 노드 새로 고침과 서버에서 지워진 개체

## 목적

다른 연결(다른 도구, 다른 사람, 쿼리 창이 아닌 길)이 테이블·뷰·트리거·루틴 같은 개체를 지운 뒤, 개체 탐색기나 개체 세부 정보에서 그 노드만
새로 고치면 노드가 트리에서 빠지게 한다. 같은 개체를 보이는 다른 폴더(스키마의 가상 Indexes·Triggers 폴더 등)의 노드와 그 개체에 딸린
개체(지운 테이블의 인덱스·트리거)의 노드도 함께 빠진다. 지우고 다시 만든 개체는 전처럼 같은 노드가 새 정의로 남는다. 모든 드라이버에 해당한다.

## 구조

| 번들 | 클래스 | 역할 |
|---|---|---|
| `model` | `DBPRefreshableObject.refreshObject` | 약속: 다시 읽은 자기 자신이나 같은 종류의 새 객체를 준다. null은 개체가 없어졌다는 뜻 |
| `model.jdbc` | `JDBCObjectLookupCache.refreshObject`, `JDBCStructLookupCache.refreshObject` | 캐시가 다 읽힌 상태면 그 개체 하나를 다시 읽어(`reloadObject`) 캐시의 객체에 복사한다(`deepCopyCachedObject`). 서버에 없으면 캐시에서 빼고 null을 준다. 다 읽히지 않은 상태면 목록을 다시 읽고 이름으로 찾은 것(없으면 null)을 준다 |
| `model` | `DBNDatabaseNode.refreshNode` | 개체의 `refreshObject`가 null이면 `DBNModel.removeObjectNodes`로 그 개체와 딸린 개체의 노드를 모두 빼고 null을 준다 |
| `model` | `DBNModel.removeObjectNodes` | 그 개체를 보이는 노드 전부와, 부모를 따라 올라가면 그 개체가 나오는 개체의 노드를 각자의 부모에서 뺀다(노드마다 제거 사건). 아무것도 읽지 않는다 |
| `ui.swing` | `ObjectExplorerPanel` | 제거 사건에 행을 뺀다(`databaseNodeRemoved`). 트리의 Refresh가 새로 고친 노드가 null이면 그 행도 뺀다(`loadChildren` → `removeNode`) |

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
- **캐시 객체는 그대로 둔다.** 다시 읽은 개체는 전처럼 캐시에 있던 객체에 복사한다. 다른 객체와 노드가 그 객체를 잡고 있기 때문이다.
- **목록 필드는 복사하지 않는다(그대로 둠).** `AbstractObjectCache.deepCopyCachedObject`는 목록(`Collection`) 필드와 `final` 필드를 건너뛴다.
  목록의 원소가 다시 읽은 새 객체를 부모로 잡고 있어(예: 루틴 매개변수의 루틴) 그대로 옮기면 캐시의 객체가 버려질 객체의 자식을 갖게 된다.
  목록 필드는 대부분 처음 쓸 때 읽는 캐시이고, 개체의 `refreshObject`가 비운다(PostgreSQL 테이블의 상속 목록, MySQL 테이블의 참조 목록,
  PostgreSQL 스키마의 기본 권한). 행을 읽을 때 채우는 목록은 PostgreSQL 계열 루틴의 매개변수뿐이라 루틴 캐시가 새 루틴 것을 자기 것으로 만들어
  받는다(`PostgreSchema.ProceduresCache.deepCopyCachedObject` → `PostgreProcedure.setParametersFrom`, 결함 509). 일반 복사에서 부모를 바꿔 끼울
  방법이 없어 일반 복사는 바꾸지 않았다.

## upstream 대비 변경점

- `JDBCObjectLookupCache.refreshObject`, `JDBCStructLookupCache.refreshObject`: 서버에 없는 개체에 null을 준다(upstream은 옛 객체).
- `DBNDatabaseNode.refreshNode`: null이면 `DBNModel.removeObjectNodes`(Chromite에서 만든 것)로 노드를 모두 뺀다. upstream의
  `removeChildItem`(부모의 첫 자식 하나)은 지웠다.

## 남은 것

- 열린 개체 세부 정보 문서는 그 개체의 노드가 빠져도 닫히거나 바뀌지 않는다. 문서 안의 Refresh로 지운 개체를 새로 고치면 노드는 빠지고 문서는
  Properties 탭 하나에 "No properties"를 보인다(오류 없음). 전에는 지운 개체의 옛 속성과 DDL 탭을 그대로 보였다. 문서를 닫거나 지워졌다고
  알리는 것은 화면 동작의 결정이라 하지 않았다(`ObjectDetailsPanel`, `ui.swing`, 결함 512 범위 밖).
- Oracle 패키지 캐시(`ext.oracle` `OracleSchema.PackageCache.refreshObject`)는 일반 캐시를 덮어써 서버에 없는 패키지에도 옛 객체를 준다. 결함 512의
  범위(`model.jdbc`, `model`, `ext.postgresql`) 밖이라 고치지 않았다.
- GaussDB·Kingbase 루틴 캐시(`ext.gaussdb`, `ext.kingbase`)는 PostgreSQL 루틴 객체를 물려받지만 자기 캐시라 매개변수 받기(`setParametersFrom`)가
  없어, 새로 고친 루틴의 매개변수가 처음 읽은 것으로 남는다(코드로만 확인, 서버 없음). 범위 밖으로 보고했다.
- 일반 캐시가 다 읽히지 않은 상태의 새로 고침은 목록을 다시 읽은 뒤 `getCachedObject(이름)`으로 찾는다. 캐시 키가 고유 이름(`DBPUniqueObject`:
  PostgreSQL 계열 루틴의 `f(int4)`)인 개체는 이름만으로 찾지 못해 있는 개체도 null이 된다. 루틴 폴더를 펼친 뒤(다 읽힌 상태)의 새로
  고침에서는 일어나지 않는다. 범위 밖으로 보고했다.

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

## 변경 이력

- 2026-12-19 최초 작성: 노드 새로 고침이 서버에 없는 개체에서 일반 캐시의 null을 받아 그 개체와 딸린 개체의 노드를 모두 뺌, PostgreSQL 루틴 캐시의
  같은 목적 덮어쓰기 지움, 목록 필드를 복사하지 않는 이유 (결함 512, `chromite/defect-512-refresh-dropped-object`). 회귀 테스트는 실행하지 않았다.
  영향받을 수 있는 기능: 모든 드라이버의 노드 새로 고침(개체 탐색기 Refresh, 개체 세부 정보 Refresh, 쿼리 창 DDL 뒤 노드 다시 읽기, 데이터 전송·
  스키마 비교·테이블 디자이너 저장 뒤 노드 다시 읽기), 서버에 없는 개체를 새로 고친 뒤의 열린 개체 세부 정보 문서