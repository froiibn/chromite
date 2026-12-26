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

- 서버에서 테이블을 정하는 값, 곧 테이블의 OID와 데이터베이스의 OID로 비교한다(`PostgreTable.isSameTable`). 아직 저장하지 않은 테이블은 OID가 없어 같은 객체일 때만 같다.
- 새로 고칠 때 다른 스키마의 외래 키까지 비우는 방법은 쓰지 않았다. 스키마 하나를 새로 고칠 때마다 모든 스키마를 다시 읽어야 하고, 이미 받은 테이블은 고쳐지지 않는다.
- Greenplum·GaussDB·Kingbase·Redshift·Timescale 테이블도 이 메서드를 이어받는다(서버가 없어 코드로만 확인).

## 같은 비교를 하는 다른 곳

보이는 결과가 같은 곳은 없었다. 고치지 않은 곳:

| 자리 | 두 번 읽은 객체를 비교할 때 |
|---|---|
| `PostgreTableColumn.isInUniqueKey` | 테이블을 새로 고치기 전에 받은 열은 기본 키 열로 표시되지 않는다(열 아이콘). 새로 받은 열은 맞다 |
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

## 변경 이력

- 2026-12-26 작업 750(`chromite/task-750-postgres-references`): 처음 만듦. 회귀 테스트는 실행하지 않았다. 영향받을 수 있는 기능: PostgreSQL 계열 테이블의 References,
  딸린 행 지우기, 스키마 비교
