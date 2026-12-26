# 새로 고친 뒤 PostgreSQL 테이블의 References (2026-12-26, 작업 750)

## 증상과 원인

`PostgreTable.getReferences`는 외래 키의 참조 테이블이 이 테이블과 같은 객체인지(`==`) 비교했다. 연결이나 스키마를 새로 고치면 테이블은 새 객체가 되므로
서버의 같은 테이블이 서로 다른 객체 둘이 된다.

| 새로 고침 | 참조가 빠진 테이블 |
|---|---|
| 연결 | 새로 고치기 전에 받은 테이블(열려 있는 결과 창과 편집기): 모든 외래 키 |
| 스키마 | 새로 받은 테이블도 **다른 스키마의 외래 키**가 빠짐. 그 스키마의 외래 키는 새로 읽지 않아 옛 테이블을 가리킨다. 전에 받은 테이블은 같은 스키마의 외래 키가 빠짐 |
| 테이블 하나 | 없음(같은 객체에 다시 읽는다) |

References를 쓰는 곳: 탐색기의 References, 결과 창에서 행을 지울 때 딸린 행을 찾기(`DeleteCascadePlanner`)와 외래 키 오류의 안내(`ResultSetEditPersister`), 스키마 비교가
바꿀 테이블을 가리키는 외래 키를 먼저 지우기(`SchemaScriptGenerator.getReferencingKeys`).

## 설계 결정

- 서버에서 테이블을 정하는 값, 곧 테이블의 OID와 데이터베이스의 OID로 비교한다(`PostgreTableBase.isSameTable`). 아직 저장하지 않은 테이블은 OID가 없어 같은 객체일 때만 같다.
- 새로 고칠 때 다른 스키마의 외래 키까지 비우는 방법은 쓰지 않았다. 스키마 하나를 새로 고칠 때마다 모든 스키마를 다시 읽어야 하고, 이미 받은 테이블은 고쳐지지 않는다.
- Greenplum·GaussDB·Kingbase·Redshift·Timescale 테이블도 이 메서드를 이어받는다(서버가 없어 코드로만 확인).

## 열의 열쇠 아이콘 (작업 752)

`PostgreTableColumn.isInUniqueKey`도 기본 키의 열이 이 열과 같은 객체인지 비교했다. 테이블을 새로 고치면 열은 새 객체가 되므로, 전에 받은 열은 키를 다시 읽어도 열쇠 아이콘이
없다. 새로 고친 노드는 새 열을 받지만, 상속한 테이블은 탐색기의 두 자리(자기 스키마의 Tables, 상위 테이블의 Child tables)에 있어서 한쪽을 새로 고치면 다른 쪽의 열이 옛 객체로 남는다.

- 키의 열을 열 번호(`attnum`)로 비교한다. 아직 저장하지 않은 열은 같은 객체일 때만 같다.
- 하위 테이블의 스키마를 새로 고치면 상위 테이블 아래에는 테이블도 옛 객체로 남는다. 이때 키는 새 테이블 객체에 딸려 있으므로, 이름으로 지금 테이블을 찾아 `isSameTable`이면
  그 키를 쓴다. 스키마의 모든 키를 훑지 않는다. 아이콘을 그릴 때마다 부르는 메서드다.
- 이 메서드는 열 아이콘(`JDBCAttribute.getObjectImage`)에만 쓰인다. 편집, SQL 만들기, 테이블 디자이너의 기본 키 표시는 제약 조건을 직접 읽는다.
- 이 메서드는 이미 읽은 키만 본다. 키는 탐색기가 열 목록을 읽을 때 함께 읽는다([column-key-icons.md](column-key-icons.md), 작업 755).

## 같은 비교를 하는 다른 곳

보이는 결과가 같은 곳은 없었다. 고치지 않은 곳:

| 자리 | 두 번 읽은 객체를 비교할 때 |
|---|---|
| `PostgreDataBoundTypeAttribute`의 이름 만들기 | 테이블이 다른 객체면 이름 앞에 테이블 이름이 한 번 더 붙는다. 실제로 일어나는 길은 찾지 못했다 |
| `PostgreDatabaseBackupSelection`·`PostgreDatabaseBackupSettings` | 백업 창이 열린 동안 새로 고치면 고른 스키마·테이블을 못 알아본다 |
| `PostgreRole.isReferencedWith` | 데이터베이스 객체를 비교한다. 세션이 있는 데이터베이스는 새로 고쳐도 같은 객체라 문제가 없다 |
| `PostgreExecutionContext`, `PostgreDataSource`, `PostgreStructureAssistant`, `PostgreUtils`의 데이터베이스 비교 | 위와 같다 |

## 확인

기본 키와 UNIQUE 키를 가리키는 같은 스키마의 외래 키 둘, 다른 스키마의 외래 키 하나, 상속한 테이블 하나가 있는 테이블.

| 새로 고침 | 테이블 | 전 | 뒤 |
|---|---|---|---|
| 연결 | 전에 받은 것 | 1 | 4 |
| 스키마 | 전에 받은 것 | 2 | 4 |
| 스키마 | 새로 받은 것 | 3 | 4 |

작업 752, 탐색기에서 `Child tables` 아래에 펼쳐 둔 하위 테이블의 기본 키 열(키를 다시 읽은 뒤):

| 새로 고침 | 전 | 뒤 |
|---|---|---|
| `Tables` 아래의 같은 테이블(F5) | 열쇠 없음 | 열쇠 |
| 하위 테이블이 있는 다른 스키마 | 열쇠 없음 | 열쇠 |

## 변경 이력

- 2026-12-26 작업 752(`chromite/task-752-postgres-column-key`): "열의 열쇠 아이콘". `isSameTable`을 `PostgreTableBase`로 옮겼다. 회귀 테스트는 실행하지 않았다.
  영향받을 수 있는 기능: PostgreSQL 계열 테이블의 열 아이콘, References
- 2026-12-26 작업 750(`chromite/task-750-postgres-references`): 처음 만듦. 회귀 테스트는 실행하지 않았다. 영향받을 수 있는 기능: PostgreSQL 계열 테이블의 References,
  딸린 행 지우기, 스키마 비교
