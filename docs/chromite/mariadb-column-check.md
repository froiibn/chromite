# MariaDB 열의 CHECK

## 목적

MariaDB는 CHECK를 열의 정의 안에 둔다(`a INT CHECK (a > 0)`). `MODIFY COLUMN`과 `CHANGE`는 열을 새로 정의하므로 문장이 CHECK를 다시 쓰지 않으면 서버가 말없이 지운다.
26.4.4까지는 앱이 쓰지 않아서, 열의 주석만 고쳐도 CHECK가 사라졌다. MariaDB의 `JSON`은 `LONGTEXT`와 `CHECK (json_valid(…))`라서 JSON 열은 JSON이 아닌 글도 받게 됐다.

지금은 MariaDB의 열을 바꾸는 문장이 그 열의 CHECK를 다시 쓴다.

```sql
ALTER TABLE shop.item MODIFY COLUMN price int(11) DEFAULT NULL NULL COMMENT 'KRW' CHECK (`price` > 0)
```

## 구조

| 곳 | 하는 일 |
|---|---|
| `MySQLColumnCheck` (ext.mysql) | `SHOW CREATE TABLE`의 글에서 열의 CHECK를 찾고, 새 열 이름으로 바꾼다 |
| `MySQLTableColumnManager` (ext.mysql) | 열 바꾸기(`MODIFY`), 옮기기(`CHANGE … AFTER`), 이름 바꾸기에 CHECK를 쓴다 |

열을 바꾸는 문장은 모두 이 관리자가 만든다: 테이블 디자이너, 개체 탐색기의 이름 바꾸기와 옮기기, 스키마 비교. Agent의 `alterColumnType`은 서버가 쓴 열의 정의를 그대로 다시 써서 전에도 CHECK가 남았다.

## 설계 결정

- **`information_schema.CHECK_CONSTRAINTS`에서 읽지 않는다.** 그 뷰는 열의 CHECK에 열 이름을 붙이는데, `RENAME COLUMN` 뒤에도 옛 이름이 남는다. 그 이름을 새 열이 받으면 같은 이름이 둘이 된다.
  `SHOW CREATE TABLE`에는 CHECK가 그 열의 정의 안에 있다.
- **읽는 문장에서만 세션 설정을 정한다**(`SET STATEMENT sql_mode='', sql_quote_show_create=1 FOR SHOW CREATE TABLE …`). 그러면 이름은 늘 역따옴표, 글자는 늘 작은따옴표 안에 있다. 세션의 설정은 바뀌지 않는다.
- **글을 낱말 단위로 읽는다.** 이름, 글자, 주석, 괄호를 나누므로 열의 `COMMENT`, `DEFAULT`, CHECK 안에 따옴표, 역슬래시, 괄호, 쉼표, `CHECK`라는 글자가 있어도 된다.
- **문장을 만들 때 서버에서 읽는다.** 열 목록을 읽을 때는 묻지 않는다. 다른 곳에서 CHECK를 바꿨어도 지금 것을 쓴다. 바꾸는 열마다 질의 하나가 늘고, 저장은 첫 문장 전에 한 번 더 읽는다.
- **읽지 못하면 그 문장을 만들지 않는다.** 저장은 첫 문장 전에 거절한다. 스크립트에는 문장 대신 이유를 적은 주석이 들어간다.
- **이름은 `RENAME COLUMN`으로 바꾼다**(MariaDB 10.5부터). 정의를 다시 쓰지 않으므로 잃을 것이 없고, 서버가 모든 CHECK 안의 이름도 바꾼다. 그 전 버전에는 `CHANGE`에 CHECK를 새 이름으로 쓴다. 옛 이름으로 쓰면
  서버가 거절한다. CHECK가 다른 열도 읽는데 같은 저장이 그 열들의 이름을 서로 바꾸면 저장 전에 거절한다: 문장을 미리 만들어서 그 순간의 이름을 알 수 없다.
- **`NO_BACKSLASH_ESCAPES`인 세션에서는 역슬래시가 든 CHECK를 쓰지 않는다.** 서버는 다르게 읽는다. 생성 열의 식과 같은 규칙이다([mysql-generated-columns.md](mysql-generated-columns.md)).
- **형식을 바꿔도 CHECK를 쓴다.** 새 형식과 맞지 않으면 서버가 거절한다. JSON 열을 다른 형식으로 바꾸면 `json_valid`도 남는다. 지우려면 SQL 편집기에서 CHECK 없이 `MODIFY`를 실행한다.
- **MySQL에는 쓰지 않는다.** MySQL 8은 열의 CHECK를 테이블의 CHECK로 바꿔 두고 `MODIFY` 뒤에도 지킨다. 다시 쓰면 하나가 더 생긴다. CHECK에 있는 열의 이름은 MySQL이 바꾸지 못하게 한다.

## 확인

- MariaDB 11.8: 주석, NOT NULL, 기본값, 형식, 문자 집합, 순서, 이름을 바꾼 뒤 `SHOW CREATE TABLE`에 CHECK가 그대로 있다. 생성 열, `INVISIBLE`, `ON UPDATE`가 있는 열, 이름이 `CHECK`이거나 역따옴표·괄호·한글이 든 열,
  글자 안에 따옴표·역슬래시·괄호·`CHECK (9)`가 든 열을 포함한다. 테이블의 CHECK도 남는다.
- 이름 맞바꾸기(a↔b)와 이어받기(b→y, c→b): CHECK가 다른 열을 읽어도 맞는 열을 가리킨다.
- 디자이너를 연 뒤 다른 곳에서 열이나 테이블이 없어지면 저장을 거절하고 아무 문장도 보내지 않는다.
- MySQL 8.4: 같은 변경 뒤에도 CHECK가 하나씩만 있다.
- MariaDB 10.5 전의 길은 11.8에서 앱이 10.4로 알게 해서 확인했다. 실제 10.4 서버에서는 확인하지 않았다.

## 남은 것

- 스키마 비교는 MariaDB끼리만 열의 CHECK를 만들고 바꾼다([schema-compare.md](schema-compare.md) "MariaDB의 열에 붙은 CHECK"). 다른 종류의 DB로는 스크립트의 주석으로 알린다.
- `RENAME COLUMN` 뒤에는 개체 탐색기의 제약 조건 폴더에 CHECK가 옛 열 이름으로 보인다. 서버가 그렇게 알려 준다.

## 변경 이력

- 2026-12-29 처음 만듦(작업 1149, `chromite/task-1149-column-check`). `ext.mysql`.
  회귀 테스트는 실행하지 않았다. 영향받을 수 있는 기능: MySQL·MariaDB의 테이블 디자이너와 개체 탐색기의 열 바꾸기·옮기기·이름 바꾸기, 스키마 비교의 `MODIFY COLUMN`.
- 2026-12-29 작업 1154(`chromite/task-1154-mariadb-checks`): 스키마 비교가 열의 새 CHECK를 정할 수 있게 함(`MySQLTableColumn.getCheckCondition`). 회귀 테스트는 실행하지 않았다. 영향받을 수 있는 기능: MariaDB의 열을 바꾸는 문장.
