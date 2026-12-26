# Generic 연결의 새로 고침과 모델 읽기 (2026-12-26, 작업 749)

## 목적

연결을 새로 고치는 동안 모델을 읽는 다른 스레드가 새로 고치기 전의 구조나 뒤의 구조를 받게 한다. 없는 구조나 반쯤 읽은 구조는 받지 않는다.

## 증상과 원인

`GenericDataSource.refreshObject`는 카탈로그·스키마·테이블 목록(`catalogs`, `schemas`, `structureContainer`)을 먼저 비우고 서버를 읽어 다시 채웠다. 그 사이에 읽는 쪽은 다음을 만났다.

| 읽는 쪽 | 받은 것 | 보이는 결과 |
|---|---|---|
| `getTableCache`·`getIndexCache`·`getConstraintKeysCache`·`getForeignKeysCache`·`getTableTriggerCache`·`getSequenceCache`·`getSynonymCache` | `NullPointerException` | 카탈로그도 스키마도 없는 DB(SQLite 등)의 테이블이 쓰는 길: `GenericTableBase`의 열·키·인덱스·외래 키·트리거 읽기, 테이블·열·키·인덱스·외래 키·트리거·뷰·시퀀스 관리자(스키마 비교 스크립트, 테이블 디자이너, 탐색기의 Delete·Rename) |
| `GenericTableBase.getReferences` | `NullPointerException` | References 폴더, ER 다이어그램 |
| `getTables`·`getTable`·`getChildren`·`getChild`·`getCatalogs`·`getSchemas` | `null` | 스키마 비교, 자동 완성, 탐색기가 객체가 없다고 봄 |
| `findTable`(외래 키를 읽을 때) | `null` | 외래 키가 목록에서 빠짐 |

## 구조

- 세 목록을 레코드 `GenericDataSource.Structure` 하나에 담아 `volatile` 필드에 둔다. `initialize`는 지역 변수에 읽고, 끝난 뒤 필드를 한 번 바꾼다. `refreshObject`는 비우지 않는다.
- 두 번 이상 보는 메서드(`findTable`, `getChildren`, `getChild`)는 먼저 지역 변수로 받아 한 구조만 본다.

## 설계 결정

| 결정 | 이유 |
|---|---|
| 잠그지 않고 바꿔 끼움 | 읽는 쪽이 서버를 기다리지 않는다. 화면 스레드도 이 메서드를 부른다 |
| 새로 고침이 실패하거나 취소되면 옛 구조를 남김 | 전에는 빈 연결이 남아 다시 연결해야 했다. 취소는 목록 읽기를 가운데서 멈추므로 그 결과를 쓰지 않는다. 처음 연결할 때는 전과 같다 |
| 세 필드가 아니라 한 레코드 | 필드마다 바꾸면 새 카탈로그와 옛 스키마를 함께 보는 틈이 남는다 |

## 다른 데이터 소스

같은 시험(연결을 새로 고치는 동안 다른 스레드가 데이터베이스·스키마·테이블·키를 계속 읽음)의 결과.

| 데이터 소스 | 틈 |
|---|---|
| MySQL·MariaDB | 있음. `refreshObject`가 `catalogCache`를 비우고 `initialize` 끝에서 다시 읽는다. 그동안 `getCatalogs`는 빈 목록, `getCatalog(이름)`은 `null`이다. 오류는 나지 않고 데이터베이스가 없는 것처럼 보인다. 고치지 않았다 |
| SQL Server | 없음. 캐시가 비면 읽는 쪽이 서버에서 다시 읽는다(`getAllObjects`·`getObject`). 새로 고침 40번 동안 읽은 횟수가 49번뿐이라 주로 코드로 판단했다 |
| Oracle | 없음. SQL Server와 같은 방법 |
| PostgreSQL | 없음. 데이터베이스 목록을 다 읽은 뒤 한 번에 바꾼다(`reloadDatabases`). 다만 새로 고치기 전에 받은 테이블 객체의 References는 그 뒤로 빈 목록이다: `PostgreTable.getReferences`가 외래 키의 참조 테이블을 같은 객체인지(`==`)로 비교했다. 작업 750에서 고쳤다([postgresql-references-after-refresh.md](postgresql-references-after-refresh.md)) |

## 확인

- 스크립트를 만드는 동안 대상을 새로 고치는 비교 60번(SQLite → SQLite): 고치기 전 `NullPointerException` 네 번, 고친 뒤 두 번 돌려 120번에 0번.
- 새로 고침 60번 동안의 읽기: SQLite는 다른 답이 31,803번에서 0번, H2(스키마가 있는 DB)는 45,220번에서 0번이 되었다.
- 취소한 새로 고침: SQLite와 H2에서 같은 객체들이 그대로 남고, 그다음 새로 고침이 새로 읽는다.
- 확인하지 못한 것: 카탈로그가 있는 Generic 드라이버(서버가 없음)는 같은 코드라 코드로만 판단했다. 새로 고침의 실패는 실제로 일으켜 보지 않았다.

## 남은 것

- 새로 고침으로 스키마가 없던 연결에 스키마가 생기면, 그 전에 받은 테이블의 `getTableCache` 등은 전처럼 `NullPointerException`이다(그 테이블이 속한 목록이 새 구조에 없다).
- 하위 드라이버가 따로 가진 캐시(Altibase의 테이블스페이스·사용자 등)는 전처럼 비우고 다시 읽는다.

## 변경 이력

- 2026-12-26 작업 749(`chromite/task-749-generic-refresh-npe`): 처음 만듦. 회귀 테스트는 실행하지 않았다. 영향받을 수 있는 기능: Generic 모델을 쓰는 모든 드라이버의 연결과 새로 고침,
  탐색기, 스키마 비교, 자동 완성
