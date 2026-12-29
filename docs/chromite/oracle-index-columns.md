# Oracle 인덱스의 내림차순 열 (2026-12-26, 작업 744)

## 목적

`CREATE INDEX ix_child ON a_child (parent_id, code DESC)`로 만든 인덱스를 `(PARENT_ID, CODE DESC)`로 읽는다. 전에는 `(PARENT_ID, SYS_NC00005$ DESC)`로 읽어 스키마 비교가
다른 DB에도 `CREATE INDEX … ("SYS_NC00005$" DESC)`를 썼다. 그런 열은 대상에 없어 문장이 실패한다.

## 원인과 고친 것

Oracle은 내림차순 열을 식으로 저장한다. `ALL_IND_COLUMNS.COLUMN_NAME`은 숨은 열 `SYS_NC…$`이고, 진짜 열은 `ALL_IND_EXPRESSIONS.COLUMN_EXPRESSION`에 따옴표로 싼 이름(`"CODE"`)으로
있다. 인덱스 캐시는 이 식을 이미 함께 읽고 있어 조회는 그대로다.

- `OracleSchema.IndexCache.getDescendingColumnName`: 식이 따옴표로 싼 이름 하나이고 테이블에 그 열이 있으면 그 열로 읽고 식을 비운다. 그 열이 모델에 없으면 읽지 못한 것으로 적는다([unread-table-parts.md](unread-table-parts.md)).
- 다른 식(`UPPER("CODE")`)은 전과 같이 식 인덱스로 읽는다.

## 확인

- 모델과 비교 스크립트(Oracle 원본 → PostgreSQL·SQL Server·MariaDB·Oracle·SQLite): `SYS_NC00005$`가 `CODE`가 되었고 스크립트의 다른 줄은 같다. SQLite에 실행하고 다시 비교하면 인덱스가 같다.

## 남은 것

- `YashanDBSchema`에도 같은 인덱스 읽기 코드가 있다. 서버가 없어 확인하지 못해 고치지 않았다.

## 변경 이력

- 2026-12-26 작업 744(`chromite/task-744-oracle-desc-index`): 처음 만듦. 회귀 테스트는 실행하지 않았다. 영향받을 수 있는 기능: Oracle 인덱스의 열 목록(탐색기, 스키마 비교, 테이블 디자이너)
