# SQLite 외래 키와 인덱스 읽기 (2026-12-26, 작업 744)

## 목적

SQLite 테이블의 외래 키와 인덱스를 파일에 적힌 대로 보여 준다. 전에는 다음이 틀렸다.

| 파일의 정의 | 전에 읽은 것 | 지금 |
|---|---|---|
| UNIQUE 열·고유 인덱스를 가리키는 외래 키 `uxref(v) → comp(v)` | 열이 없는 외래 키가 기본 키를 가리킴. 비교 스크립트가 `FOREIGN KEY () REFERENCES comp ()`를 씀 | `v → v`, 고유 인덱스 `ux_comp` |
| 이름이 있는 외래 키 여러 개 | 이름이 다른 외래 키에 붙거나 `FK_<테이블>_<참조 테이블>` | 정의의 이름 |
| 이름 없는 두 열 외래 키 `(b, a) → p(b, a)` | 한 열짜리 외래 키 둘 | 두 열 외래 키 하나 |
| `CREATE INDEX ix ON ch (c DESC, i)` | `(c, i)`. 비교할 때마다 인덱스를 지우고 다시 만듦 | `(c DESC, i)` |

## 원인

- SQLite 드라이버(sqlite-jdbc 3.54.1.0)의 `getImportedKeys`는 `PK_NAME`에 가리키는 키가 무엇이든 참조 테이블의 기본 키 이름을 준다. `ForeignKeysCache`는 그 이름의
  키를 찾아 쓰고, 그 키에 없는 열은 버렸다.
- 같은 메서드는 외래 키의 이름을 선언 순서로 맞추지 못하고, 이름 없는 복합 외래 키의 열을 따로 이름 짓는다.
- `getIndexInfo`는 `ASC_OR_DESC`를 언제나 NULL로 준다.

## 구조

| 자리 | 하는 일 |
|---|---|
| `SQLiteMetaModel.prepareIndexesLoadStatement` | `pragma_index_list`와 `pragma_index_xinfo`로 읽음(`desc` 열). 식 인덱스의 식은 전처럼 열로 나오지 않음 |
| `SQLiteMetaModel.prepareForeignKeysLoadStatement` | `pragma_foreign_key_list`로 읽음. 참조 테이블과 열은 저장된 이름으로 바꿈(`REFERENCES P(ID)`처럼 대소문자가 달라도 찾음), 열을 적지 않은 `REFERENCES p`는 기본 키의 열 |
| `SQLiteMetaModel.readForeignKeyNames` | pragma에는 이름이 없어 저장된 `CREATE TABLE`에서 읽음(`SQLiteTableDefinition.getForeignKeys`). 수·참조 테이블·열이 맞을 때만 쓰고, 아니면 전과 같은 `FK_<테이블>_<참조 테이블>` |
| `ForeignKeysCache`(ext.generic) | 외래 키의 열은 찾은 키에 없어도 참조 테이블에서 읽고, 참조 열과 정확히 같은 열의 고유 키·고유 인덱스가 있으면 그것을 참조 키로 씀(`setReferencedKey`) |

외래 키를 쓰는 화면은 모두 이 모델을 읽는다: 탐색기의 Foreign Keys·References·Indexes, 스키마 비교, ER 다이어그램의 관계선, SQL 자동 완성의 JOIN 제안.
DDL은 저장된 글이라 전에도 맞았다. 테이블 복사는 새 테이블에 외래 키와 고유 인덱스를 만들지 않는다(전과 같음).

## 설계 결정

| 결정 | 이유 |
|---|---|
| 드라이버의 결과를 고치지 않고 pragma를 직접 읽음 | 드라이버의 행에는 어느 외래 키의 행인지와 DESC가 없어 뒤에서 되살릴 수 없다. 조회의 열 이름을 JDBC와 같게 해 Generic 캐시는 그대로다 |
| `PK_NAME`을 비움 | 어느 키인지는 참조 열로만 정해진다. 틀린 이름을 주지 않으면 `ForeignKeysCache`가 열로 찾는다 |
| 한 테이블을 읽을 때만. 카탈로그가 있는 연결(Cloudflare D1)은 드라이버로 | 모든 테이블을 한 번에 읽는 호출에는 드라이버가 답하지 않아 전부터 테이블마다 읽는다. D1은 그 드라이버가 HTTP로 읽는다 |
| `ForeignKeysCache`의 변경은 모든 Generic 드라이버에 적용 | 찾은 키가 참조 열과 맞으면 전과 같다. 맞지 않을 때만 달라지고, 그때 전에는 열을 잃었다 |

## 확인

- 앱의 모델을 고치기 전과 뒤에 읽어 파일의 `PRAGMA foreign_key_list`·`index_xinfo`와 맞춤: 복합·자기 참조·서로 참조·열 없는 `REFERENCES`·대소문자가 다른 이름·없는 테이블을
  가리키는 외래 키, `DESC`와 `COLLATE`가 섞인 인덱스, 이름에 `'` `"` `` ` `` `]` `.`이 든 테이블.
- 스키마 비교: SQLite·PostgreSQL·Oracle 원본의 스크립트를 SQLite 파일에 실행하고 다시 비교하면 외래 키와 `DESC`가 다르다고 나오지 않는다(만들 수 없어 주석이 된 키는 남음).
- ER 다이어그램: 고유 인덱스를 가리키는 관계선이 그 열에서 시작하고 끝난다.
- 확인하지 못한 것: Cloudflare D1, LibSQL(서버가 없음).

## 남은 것

- 고유 키가 없는 열을 가리키는 외래 키에는 전처럼 `ForeignKeysCache`가 가짜 기본 키를 만든다(이름이 비어 있던 것이 `primary_key`가 됨).
- `DEFERRABLE`은 드라이버처럼 모든 외래 키에 INITIALLY DEFERRED로 나온다. 식 인덱스의 식은 모델에 없다.

## 변경 이력

- 2026-12-26 작업 744(`chromite/task-744-sqlite-reads`): 처음 만듦. 회귀 테스트는 실행하지 않았다. 영향받을 수 있는 기능: SQLite·LibSQL의 탐색기 키·인덱스 폴더, 스키마 비교, ER
  다이어그램, JOIN 제안, 외래 키 지우기(테이블 다시 만들기), 그리고 Generic 드라이버 전체의 외래 키 읽기
