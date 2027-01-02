# SQLite 기본 키, 외래 키와 인덱스 읽기 (2026-12-26, 작업 744)

## 목적

SQLite 테이블의 기본 키, 외래 키와 인덱스를 파일에 적힌 대로 보여 준다. 전에는 다음이 틀렸다.

| 파일의 정의 | 전에 읽은 것 | 지금 |
|---|---|---|
| UNIQUE 열·고유 인덱스를 가리키는 외래 키 `uxref(v) → comp(v)` | 열이 없는 외래 키가 기본 키를 가리킴. 비교 스크립트가 `FOREIGN KEY () REFERENCES comp ()`를 씀 | `v → v`, 고유 인덱스 `ux_comp` |
| 이름이 있는 외래 키 여러 개 | 이름이 다른 외래 키에 붙거나 `FK_<테이블>_<참조 테이블>` | 정의의 이름 |
| 이름 없는 두 열 외래 키 `(b, a) → p(b, a)` | 한 열짜리 외래 키 둘 | 두 열 외래 키 하나 |
| `CREATE INDEX ix ON ch (c DESC, i)` | `(c, i)`. 비교할 때마다 인덱스를 지우고 다시 만듦 | `(c DESC, i)` |
| `PRIMARY KEY (id, "a,b")` | `(id)`. 그리드에서 한 행을 고치면 `id`가 같은 다른 행도 말없이 바뀜 | `(id, "a,b")` |
| 이름이 `"v"`인 열(따옴표도 이름)의 기본 키 | 열 `v`가 있으면 `v`가 키. 고치면 `v`가 같은 다른 행도 바뀜 | `"v"` |
| `PRIMARY KEY ("a)b", id)` | 열이 없는 키. 결과가 읽기 전용 | `("a)b", id)` |

## 원인

- SQLite 드라이버(sqlite-jdbc 3.54.1.0)의 `getImportedKeys`는 `PK_NAME`에 가리키는 키가 무엇이든 참조 테이블의 기본 키 이름을 준다. `ForeignKeysCache`는 그 이름의
  키를 찾아 쓰고, 그 키에 없는 열은 버렸다.
- 같은 메서드는 외래 키의 이름을 선언 순서로 맞추지 못하고, 이름 없는 복합 외래 키의 열을 따로 이름 짓는다.
- `getIndexInfo`는 `ASC_OR_DESC`를 언제나 NULL로 준다.
- `getPrimaryKeys`는 저장된 `CREATE TABLE`의 글을 괄호와 쉼표에서 잘라 열을 만든다. 이름에 쉼표, 괄호, 따옴표나 앞뒤 공백이 있으면 열이 빠지거나 다른 이름이 된다. 게다가
  Generic 모델은 받은 열 이름의 따옴표와 대괄호를 벗겼다.

## 구조

| 자리 | 하는 일 |
|---|---|
| `SQLiteMetaModel.prepareIndexesLoadStatement` | `pragma_index_list`와 `pragma_index_xinfo`로 읽음(`desc` 열). 식 인덱스의 식은 전처럼 열로 나오지 않음 |
| `SQLiteMetaModel.prepareUniqueConstraintsLoadStatement` | 기본 키의 열과 순서를 `pragma_table_xinfo`로 읽음. 키의 이름은 pragma에 없어 전처럼 드라이버가 준 것 |
| `SQLiteMetaModel.createConstraintColumnsImpl` | 기본 키의 열 이름을 그대로 씀(따옴표를 벗기지 않음) |
| `SQLiteMetaModel.prepareForeignKeysLoadStatement` | `pragma_foreign_key_list`로 읽음. 참조 테이블과 열은 저장된 이름으로 바꿈(`REFERENCES P(ID)`처럼 대소문자가 달라도 찾음), 열을 적지 않은 `REFERENCES p`는 기본 키의 열 |
| `SQLiteMetaModel.readReferencedColumns` | 참조 열의 저장된 이름을 외래 키마다 따로 물음(아래 "읽지 못하는 것을 가리키는 외래 키") |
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

## 읽지 못하는 것을 가리키는 외래 키 (2027-01-02, 작업 1391)

- SQLite는 뷰나 가상 테이블을 가리키는 외래 키도 받는다. 뷰가 읽는 테이블을 지웠거나 가상 테이블의 모듈이 없으면 `pragma_table_xinfo`가 그 이름에 오류를 낸다. 외래 키의 pragma는 그래도 답한다.
- 26.6.0까지는 외래 키 목록의 조회 안에서 참조 열을 물어, 그런 키 하나가 목록 전체를 오류로 끝냈다. 참조 목록은 파일의 모든 테이블의 외래 키를 읽으므로 관계없는 테이블에서도 오류였다.
- 지금은 참조 열의 이름을 키마다 목록의 조회 밖에서 묻는다. 오류가 나면 키에 적힌 이름을 둔다. 읽지 못하는 까닭을 하나씩 가려내지 않아도 되고, 읽히는 테이블에는 전과 같은 것을 묻는다.
- 그다음 `ForeignKeysCache`가 참조하는 쪽의 열을 읽다 같은 오류를 만나면 그 키만 읽지 못한 것으로 적는다([unread-table-parts.md](unread-table-parts.md)). 나머지 키와 다른 테이블의 참조 목록은 보인다.
- ATTACH한 데이터베이스의 테이블은 목록에 나오지 않아 해당이 없다.

## 확인

- 앱의 모델을 고치기 전과 뒤에 읽어 파일의 `PRAGMA foreign_key_list`·`index_xinfo`와 맞춤: 복합·자기 참조·서로 참조·열 없는 `REFERENCES`·대소문자가 다른 이름·없는 테이블을
  가리키는 외래 키, `DESC`와 `COLLATE`가 섞인 인덱스, 이름에 `'` `"` `` ` `` `]` `.`이 든 테이블.
- 스키마 비교: SQLite·PostgreSQL·Oracle 원본의 스크립트를 SQLite 파일에 실행하고 다시 비교하면 외래 키와 `DESC`가 다르다고 나오지 않는다(만들 수 없어 주석이 된 키는 남음).
- ER 다이어그램: 고유 인덱스를 가리키는 관계선이 그 열에서 시작하고 끝난다.
- 확인하지 못한 것: Cloudflare D1, LibSQL(서버가 없음).

## 남은 것

- 고유 키가 없는 열을 가리키는 외래 키에는 `ForeignKeysCache`가 가리킬 키를 만든다. 이 키는 테이블의 키가 아니다([generic-keys.md](generic-keys.md)).
- 이름의 앞뒤에 공백이 있는 열(`" s "`)이 기본 키에 들면 결과가 읽기 전용이다. 결과의 열이 테이블의 열과 이어지지 않는다. 전에는 그 열이 빠진 키로 다른 행도 바뀌었다.
- `DEFERRABLE`은 드라이버처럼 모든 외래 키에 INITIALLY DEFERRED로 나온다. 식 인덱스의 식은 모델에 없다.

## 변경 이력

- 2026-12-26 작업 744(`chromite/task-744-sqlite-reads`): 처음 만듦. 회귀 테스트는 실행하지 않았다. 영향받을 수 있는 기능: SQLite·LibSQL의 탐색기 키·인덱스 폴더, 스키마 비교, ER
  다이어그램, JOIN 제안, 외래 키 지우기(테이블 다시 만들기), 그리고 Generic 드라이버 전체의 외래 키 읽기
- 2026-12-28 작업 964(`chromite/task-964-sqlite-key-columns`): 기본 키의 열을 pragma로 읽음. 쉼표, 괄호, 따옴표가 든 이름, `WITHOUT ROWID`, 이름 있는 키, 다른 대소문자, `INTEGER PRIMARY
  KEY`, NULL이 든 키, 키 없는 테이블, 뷰, 가상 테이블의 키를 읽고 그리드에서 한 행을 고쳐 확인했다. 회귀 테스트는 실행하지 않았다. 영향받을 수 있는 기능: SQLite·LibSQL의 그리드 편집, 데이터
  비교, 되돌리기 스크립트, 스키마 비교, 테이블 다시 만들기
- 2027-01-02 작업 1391(`chromite/task-1391-broken-view-reference`): 읽지 못하는 뷰나 가상 테이블을 가리키는 외래 키 하나가 목록 전체를 끝내지 않음. 회귀 테스트는 실행하지 않았다.
  영향받을 수 있는 기능: SQLite·LibSQL의 외래 키와 참조 목록, 스키마 비교, ER 다이어그램, JOIN 제안
