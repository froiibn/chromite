# MySQL·MariaDB 생성 열의 선언

## 목적

생성 열(`GENERATED ALWAYS AS (식) VIRTUAL` 또는 `STORED`)을 바꾸거나 이름을 바꾸거나 옮기는 문장은 열의 선언을 모두 다시 쓴다. 전에는 그 선언이 모자라 서버가
문장을 거절했다. 열의 정의가 바뀌지는 않았다.

| 열 | 전에 쓴 것 | 서버 |
|---|---|---|
| STORED (두 서버) | `int STORED GENERATED NULL` | 1064 |
| VIRTUAL (MariaDB) | `int(11) DEFAULT NULL NULL`. 식을 읽지 않았음 | 1907 |
| VIRTUAL이고 식에 문자열이 있음 (MySQL) | `concat(s,_utf8mb4\'x\')` | 1064 |
| INVISIBLE인 생성 열 | `VIRTUAL GENERATED INVISIBLE` | 1064 |

Schema Compare는 생성 열을 새로 만들 때 보통 열로 만들었다. 오류도 알림도 없었다.

## 구조

| 위치 | 하는 일 |
|---|---|
| `MySQLTableColumn.loadInfo` | 생성 열이면 `GENERATION_EXPRESSION`을 읽음. 두 서버 모두 |
| `MySQLGenerationExpression.restore` | MySQL이 바꿔 적은 식을 다시 실행할 수 있는 글로 되돌림 |
| `MySQLTableColumnManager` | 선언을 씀. 열 바꾸기, 이름 바꾸기, 옮기기, 새 테이블, 복사한 테이블이 모두 이 선언을 씀 |
| `SchemaScriptGenerator.defineColumn` | 같은 종류 DB 사이에서 새 열에 종류와 식을 옮김([schema-compare.md](schema-compare.md) "같은 제품의 생성 열") |

테이블의 DDL 보기는 서버의 `SHOW CREATE TABLE`이라 바뀌지 않는다. 데이터 옮기기가 만드는 새 테이블은 전처럼 보통 열을 만든다. 값을 그대로 넣기 때문이다.

## 선언

`형식 [CHARACTER SET …] [COLLATE …] GENERATED ALWAYS AS (식) VIRTUAL|STORED [INVISIBLE] [NULL|NOT NULL] [COMMENT …]`

- `DEFAULT`는 두 서버 모두 받지 않는다. MariaDB는 생성 열의 기본값을 `NULL`이라는 글로 알려 주므로 읽을 때 비운다.
- MariaDB는 생성 열에 `NULL`도 `NOT NULL`도 받지 않는다(1064). `NULL`은 MySQL에만 쓴다.
- 사용자가 생성 열에 기본값을 주거나 MariaDB에서 NOT NULL을 켜면 그 절을 쓴다. 서버가 거절하고 오류가 보인다. 빼고 쓰면 문장이 성공해, 저장되지 않은 변경이 저장된 것처럼
  보인다.
- 식을 모르면 `AS ()`로 쓴다. 서버가 거절하고 열은 그대로다. 절을 빼고 쓰면 STORED 열이 보통 열이 될 수 있다.
- 두 서버 모두 생성 열을 `FIRST`·`AFTER`로 옮기는 것을 받으므로, 개체 탐색기의 옮기기 명령을 막던 것을 없앴다.

## MySQL이 주는 식

MySQL 8.4의 `information_schema.COLUMNS.GENERATION_EXPRESSION`은 그대로 실행할 수 없다.

- 백슬래시와 작은따옴표 앞에 백슬래시가 하나 더 붙는다: `_utf8mb4\'x\'`.
- UTF-8 바이트를 한 글자씩 읽어 보인다: `가`가 세 글자가 된다. 열 이름도 그렇다.

`restore`가 둘을 되돌린다. 문자열이 utf8이 아닌 문자 집합이면 그 바이트를 글로 보낼 수 없어 `_euckr X'B0A1'`처럼 16진수로 쓴다. 서버가 저장하는 식은 같다.

- **`SHOW CREATE TABLE`에서 읽지 않는다.** utf8이 아닌 문자열을 `_euckr'??'`처럼 물음표로 바꿔 적어, 그대로 쓰면 열의 값이 바뀐다. 식을 골라내는 해석도 필요하다.
- 글을 그대로 주는 서버(TiDB 등)는 첫 따옴표 앞에 백슬래시가 없는 것으로 알아보고 손대지 않는다. 그런 서버가 없어 시험하지 않았다.

긴 문자열도 읽을 수 있게 정규식은 되돌아가지 않는(possessive) 수량자를 쓴다. 보통 수량자는 이스케이프마다 재귀해 `StackOverflowError`로 끝날 수 있다.
이스케이프 20,000개인 문자열로 확인했다.

MariaDB 11.8의 식은 그대로 실행할 수 있다. `_latin1 X'E9'` 같은 문자열을 `'xE9'`로 저장하는 것은 서버가 열을 만들 때 하는 일이다.

## NO_BACKSLASH_ESCAPES

두 서버 모두 세션의 `sql_mode`와 관계없이 식을 백슬래시로 적어 주고, 식을 읽을 때는 그 세션의 모드를 따른다. 그래서 이 모드인 세션에서 그 식을 실행하면 거절되거나(`\'`)
다른 값이 된다(`\\`, `\n`).

- 앱은 식에 백슬래시, NUL, LF, CR, 0x1A가 있으면(16진수로 적은 것 포함) 문장을 만들기 전에 그 문장을 실행할 세션의 `@@sql_mode`를 묻고, 이 모드이면 이유를 알리고
  거절한다(`MySQLTableColumnManager.checkBackslashEscapes`). 바꾸기, 이름 바꾸기, 옮기기, 새 열, 새 테이블과 복사한 테이블, Schema Compare의 스크립트가 모두 거친다.
  식에 그런 글자가 없으면 묻지 않는다.
- **모드와 관계없는 다른 표기를 쓰지 않는다.** MySQL은 `_utf8mb4 X'615C62'`를 받아도 `'a\\b'`로 적어 두고 이 모드에서 다시 읽어 값이 바뀐다. MariaDB는
  `_utf8mb4 X'…'`를 다른 글로 저장한다(백슬래시가 없어지거나 문법 오류).
- 만든 스크립트를 나중에 다른 세션에서 실행하면 앱이 그 모드를 알 수 없다. 이 모드인 세션이면 위와 같이 거절되거나 다른 값이 된다. 서버의 `SHOW CREATE TABLE`로 만든 스크립트도
  같다.
- 앱이 막을 수 없는 것: MySQL 8.4는 이 모드인 세션에서 표를 다시 만드는 문장(`MODIFY p BIGINT` 등 다른 열의 변경)만으로도 STORED 생성 열의 값을 바꾸어 저장하고, VIRTUAL
  생성 열은 그 세션에서 다른 값으로 읽힌다. 식에 작은따옴표가 있으면 그 표의 변경을 모두 거절한다(1064). MariaDB 11.8은 바뀌지 않는다.

## 확인 (2026-12-27, MySQL 8.4와 MariaDB 11.8, 둘 다 MariaDB 드라이버)

열마다 주석을 바꿔 저장하고, 이름을 바꾸고, 둘째 자리로 옮긴 뒤 서버의 형식·NULL·EXTRA·식·정렬과 저장된 값을 앞의 것과 비교했다. 문자열, 따옴표, 백슬래시, 줄 바꿈,
NUL, 한글, JSON, 한글 열 이름, 따옴표가 든 열 이름, INVISIBLE, NOT NULL을 VIRTUAL과 STORED로 시험했다.

| 테이블의 문자 집합 | MySQL | MariaDB |
|---|---|---|
| utf8mb4 | 51개 모두 같음 | 40개 모두 같음 |
| latin1 | 33 | 34 |
| euckr | 38 | 33(앞 빌드) |
| gbk, gb18030, big5, sjis, cp932 | 47, 53, 21, 22, 22(앞 빌드) | 시험하지 않음 |

- 서버가 만들 때부터 거절하는 조합과, 값이 그 표의 문자 집합에 없는 글자인 조합은 뺐다. "앞 빌드"는 정규식의 수량자와 세션 모드 확인을 더하기 전이다.
- Schema Compare: 빈 데이터베이스에 만든 표와 있는 표에 더한 열의 형식·EXTRA·식이 원본과 같다. 테이블 복사의 `CREATE TABLE`도 실행된다.
- NO_BACKSLASH_ESCAPES: 두 서버에서 `\\`, `\n`, `\'`, 16진수, 그대로 적은 줄 바꿈으로 주석 바꾸기, 이름 바꾸기, 옮기기, 새 열, 복사한 테이블, Schema Compare를 모드를 끄고
  켜고 해 보았다. 꺼짐이면 모두 같고, 켜짐이면 모두 이유와 함께 거절된다.
- 앱 화면: 속성 탭과 테이블 디자이너에서 두 서버의 열을 하나씩 바꾸었다. NOT NULL은 MySQL에서 저장되고 MariaDB에서 거절된다. 기본값은 두 서버에서 거절된다. 주석과 식은
  저장된다. 거절된 뒤 속성 탭은 서버의 값을 다시 보인다. 개체 탐색기의 옮기기 메뉴는 열어 보지 않았다. 관리자의 순번 범위와 문장으로 확인했다.

## 남은 것

- `GENERATION_EXPRESSION`이 없는 오래된 MariaDB는 전과 같다. 어느 버전부터 있는지는 MariaDB 문서에 없어 확인하지 못했다.
- MySQL 5.7은 서버가 없어 시험하지 않았다.

## 변경 이력

- 2026-12-27 처음 작성. 생성 열의 식을 두 서버에서 읽고 선언에 모두 씀. 옮기기를 허용하고 Schema Compare가 정의를 옮김
  (작업 845, `chromite/task-845-generated-column-change`). 회귀 테스트는 실행하지 않았다.
- 2026-12-29 작업 853(`chromite/task-853-compare-generated`): Schema Compare가 식과 종류의 차이를 알리고, 식과 종류를 `DBSAttributeGenerated`로 읽음([schema-compare.md](schema-compare.md) "같은 제품의 생성 열").
  회귀 테스트는 실행하지 않았다.
