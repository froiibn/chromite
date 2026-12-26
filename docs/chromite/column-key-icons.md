# 열 목록의 열쇠 아이콘

## 목적

개체 탐색기에서 테이블의 Columns를 처음 펼칠 때부터 키의 열에 열쇠 아이콘을 보인다. PostgreSQL 계열과 Generic 드라이버(SQLite, H2 등)는 키를 읽는 다른 일(Constraints 폴더, 인덱스,
다이어그램)이 있기 전에는 열쇠가 없었고, 테이블을 새로 고치면 다시 없어졌다.

## 원인

열 아이콘(`JDBCAttribute.getObjectImage`)은 그릴 때 EDT에서 `JDBCColumnKeyType.isInUniqueKey`를 부른다. 서버에서 읽으면 안 되므로 두 드라이버는 캐시에 있는 제약 조건만 본다. 열 목록을
읽을 때 그 캐시를 채우는 곳이 없었다.

## 구조

| 번들 | 클래스 | 역할 |
|---|---|---|
| `model` | `DBSAttributeKeyReader` | 열만으로는 키인지 모르는 테이블이 구현한다. `readAttributeKeys`는 그 테이블 하나의 키를 읽는다 |
| `model` | `DBNDatabaseNode.readAttributeKeys` | 열 목록을 읽은 뒤, 노드를 만들기 전에 백그라운드에서 부른다. 실패하면 로그만 남기고 열을 보인다 |
| `ext.generic` | `GenericTableBase` | 제약 조건 캐시로 그 테이블의 키를 읽는다. 뷰는 읽지 않는다 |
| `ext.generic` | `GenericTableColumn.isInUniqueKey` | 기본 키와 고유 키만 센다. H2처럼 CHECK도 같은 캐시에 두는 드라이버는 CHECK의 열에도 열쇠를 보였다 |
| `ext.postgresql` | `PostgreTable`, `PostgreTableColumn` | `pg_constraint`에서 기본 키의 열 번호(`conkey`)만 읽어 둔다. 제약 조건 캐시가 있으면 그것을 먼저 쓴다 |

## 설계 결정과 이유

- **내비게이터에서 읽는다.** `getAttributes`는 자동 완성, 스키마 전체의 열 읽기, 비교, 내보내기도 쓴다. 그 안에서 키를 읽으면 열쇠를 보이지 않는 일까지 느려진다.
- **열 질의에 붙이지 않는다.** PostgreSQL은 열 질의에 `pg_constraint`를 붙이면 왕복이 늘지 않지만, 서버가 그 카탈로그를 거절하면 열도 읽지 못한다. PostgreSQL 계열 서버는 카탈로그가 서로 다르다.
- **PostgreSQL은 제약 조건 캐시를 채우지 않는다.** 그 캐시는 외래 키마다 참조 테이블의 열까지 읽는다.
- 새로 고침은 읽어 둔 것을 버리고, 노드가 다시 읽히면서 키도 다시 읽는다.

## 드라이버별 상태

| 드라이버 | 처음 펼칠 때 | 비고 |
|---|---|---|
| PostgreSQL 계열 | 보임(고침) | 기본 키만. 고유 키의 열은 전과 같이 표시하지 않는다 |
| Generic, SQLite, H2 | 보임(고침) | 드라이버가 고유 키도 읽으면 고유 키의 열도 |
| MySQL, MariaDB | 보임 | 열과 함께 읽는 `COLUMN_KEY`를 쓴다 |
| SQL Server | IDENTITY 열에 보임 | 키가 아니라 IDENTITY를 본다. IDENTITY가 아닌 기본 키 열에는 없다. 고치지 않았다 |
| Oracle, Db2 | 없음 | 열이 키를 알리지 않는다(`getKeyType` 없음). 고치지 않았다 |
| Exasol, Mimer | 코드로만 확인 | 그릴 때 `getConstraints`를 부른다. Mimer는 Generic 테이블이라 이제 미리 읽힌다. Exasol은 고치지 않았다 |
| CUBRID | 없음 | `isInUniqueKey`가 늘 false다 |

## 남은 것

- 원격 서버에서는 Columns를 펼칠 때 키 조회 한 번만큼 늦게 보인다. 키 메타데이터가 느린 드라이버도 같다.
- PostgreSQL에서 메타데이터를 쿼리와 같은 세션으로 읽게 설정하고 트랜잭션이 열려 있을 때 서버가 키 조회를 거절하면, 다른 메타데이터 조회의 실패와 같이 그 트랜잭션은 오류 상태가 된다.

## 확인 (2026-12-26)

테스트 서버의 `chr_755` 개체(끝에 지움)와 로컬 H2·SQLite 파일. 표의 열은 `id`(기본 키), `code`(고유), `note`.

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

## 변경 이력

- 2026-12-26 작업 755(`chromite/task-755-key-icons`): 처음 만듦. 회귀 테스트는 실행하지 않았다. 영향받을 수 있는 기능: PostgreSQL 계열과 Generic 드라이버의 열 목록(개체 탐색기, 개체 세부 정보)
