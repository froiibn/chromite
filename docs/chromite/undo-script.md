# 되돌리기 스크립트

UPDATE·DELETE를 실행하기 직전에 바뀔 행의 원래 값을 읽어, 그 행을 되돌리는 스크립트를 파일로 남긴다([roadmap-post-1.0.md](roadmap-post-1.0.md) 2번).

## 목적

바뀔 행을 미리 보아도([swing-sql-exec-safety.md](swing-sql-exec-safety.md) "바뀔 행 미리 보기") 커밋한 뒤에 잘못을 알면 길이 없다. 그때 쓸 스크립트다.
틀린 스크립트는 없는 것보다 나쁘므로, 행을 그대로 되돌린다고 확인한 것만 만들고 나머지는 이유를 알리고 만들지 않는다.

## 흐름

1. "쿼리 실행 확인"(문장마다 묻는 연결 유형)과 "위험한 문 실행 확인"(WHERE 없는 UPDATE·DELETE 하나)에서 행 표 아래에 확인란
   **되돌리기 스크립트 저장**이 있다. 처음에는 켜져 있고(`UndoScripts.SAVE_DEFAULT`), 그 뒤에는 마지막으로 고른 값이다(앱 전체에 하나).
   만들 수 없으면 꺼진 채 막히고 이유 한 줄이 온다. 행 수를 세지 못했으면 그 줄이 이유다.
   위험한 문의 질문 뒤에 문장마다 묻는 질문이 또 나오는 연결에서는 뒤의 질문에만 확인란이 있다.
2. 켠 채 실행을 누르면 대화상자가 열린 채 "원래 값을 저장하는 중"이 보인다. 세던 것을 취소하고 바뀔 행을 모두 읽어 파일에 쓴 뒤에만 문장을 보낸다.
   그동안 실행은 막히고 취소는 듣는다. 취소하면 문장은 보내지 않고 파일도 없다.
3. 쓰지 못하면 문장을 보내지 않는다. "문장을 실행하지 않았습니다."와 이유가 보이고 확인란이 꺼지며, 그대로 실행하거나 취소할 수 있다.
   이때 꺼진 값은 기억하지 않는다.
4. 실행한 뒤 메시지 탭에 한 줄이 온다. 파일 이름이 링크이고, 누르면 같은 연결과 데이터베이스의 새 쿼리 창에 열린다. 저절로 실행되는 것은 없다.

| 문장의 결과 | 파일 | 메시지 |
|---|---|---|
| 바뀐 행 수가 저장한 행 수와 같음 | 남김 | 저장한 행 수 |
| 다름(그사이 다른 세션이 행을 바꿈) | 남기고 머리글에 적음 | 경고 |
| DB가 행 수를 알리지 않음(`SET NOCOUNT ON` 등) | 남기고 머리글에 적음 | 경고 |
| 실행 중 연결이 끊김, 실행 중 멈춤, 실패해도 일부 행이 바뀔 수 있는 테이블의 오류, 문장이 끝난 뒤의 오류, 데이터베이스가 아니라 앱이나 드라이버 안에서 난 오류 | 남기고 머리글에 적음 | "문장이 행을 바꿨는지 알 수 없습니다." |
| 문장이 시작했는데 결과를 받지 못함(실행 엔진의 끝 알림이 없음) | 남기고 머리글에 적음 | 위와 같음 |
| 데이터베이스가 문장을 거절한 그 밖의 오류, 0행, 보내기 전에 멈춤 | 지움 | 없음 |

실패해도 일부 행이 바뀔 수 있는 테이블: MariaDB·MySQL의 InnoDB가 아닌 엔진, 켜진 트리거가 있는 SQL Server 테이블, 트리거나 `ON CONFLICT`가 있는 SQLite 테이블.

쿼리 > 되돌리기 스크립트 열기는 저장 폴더에서 파일 열기 대화상자를 연다. 목록 창은 없다.

### 모두 실행

문장이 여럿인 실행에서 문장마다 묻는 질문에 **모두 실행** 단추가 있다. 이 실행의 남은 문장을 묻지 않고 실행한다. 누른 문장까지는 확인란대로 저장하고,
남은 문장에는 미리 보기도 되돌리기 스크립트도 없다(단추의 도움말에 적음). 기본 단추는 취소이고 다음 실행은 다시 묻는다.
되돌리기 스크립트 자체를 이런 연결에서 실행할 때 행마다 묻지 않게 하려는 것이기도 하다.

## 스크립트

머리글(저장한 때, 연결 이름, 데이터베이스, 행 수, 실행한 문장, 주의할 점)과 행마다 한 문장이다. COMMIT과 BEGIN은 없다. 호스트, 계정, 비밀번호, URL도 없다.

| 실행한 문장 | 되돌리는 문장 |
|---|---|
| UPDATE | `UPDATE 테이블 SET 사용자가 SET에 쓴 열 = 원래 값 WHERE 키 = 값` |
| DELETE | `INSERT INTO 테이블 (쓸 수 있는 모든 열) VALUES (…)` |

- **키.** 기본 키, 없으면 모든 열이 NOT NULL인 유니크 키. 조건이 있는 인덱스, 꺼진 키, 식의 인덱스는 쓰지 않는다. 모든 열로 만든 조건은 값이 같은 다른 행까지
  바꿀 수 있어 쓰지 않는다. DELETE에는 키가 필요 없다.
  조인한 문장의 DELETE에는 필요할 때가 있다(아래 "조인").
  UPDATE가 바꿀 수 있는 열이 든 키도 쓰지 않고 다음 유니크 키를 찾는다. SET의 열, 계산 열과 생성 열, 서버가 스스로 바꾸는 열,
  자기 참조의 `ON UPDATE CASCADE`를 따라 바뀌는 열이다. SET에 없는 식별 열은 쓸 수 있다.
- **열과 테이블.** 문장을 실행할 세션에서 카탈로그를 읽는다. 서버가 그 문장의 이름을 풀 때와 같게 풀리고, 이 트랜잭션이 바꾼 정의도 보인다.
  계산 열, 생성 열, `rowversion`은 뺀다. MariaDB·MySQL의 `ON UPDATE CURRENT_TIMESTAMP` 열은 서버가 스스로 바꾸므로 UPDATE에 더한다.
- **식별 열.** SQL Server는 `SET IDENTITY_INSERT`로 감싸고 실패해도 끈다. PostgreSQL은 `OVERRIDING SYSTEM VALUE`를 쓴다.
- **리터럴.** 서버가 글로 바꾼 값을 읽고, 그 글이 값을 잃을 수 있는 형식은 되돌린 값이 같은지 서버에서 확인한다. 리터럴은 세션의 날짜 형식, NLS, `sql_mode`,
  시간대에 따라 뜻이 달라지지 않는 것만 쓴다. 문자열의 줄바꿈, 제어 문자, 보이지 않는 문자는 문자 함수나 이스케이프로 쓰고,
  앱이 변수로 읽는 `${`는 나눠 쓴다. MariaDB·MySQL의 ASCII가 아닌 문자는 16진수로 쓴다.
- **자기 테이블을 참조하는 행**은 부모부터 넣는다. 서로 돌아가며 참조하면 순서를 정하지 못했다고 머리글에 적는다.
- **쿼리 창과의 일치.** 쓴 글을 쿼리 창의 파서로 다시 나눠, 문장이 그대로 나오고 매개변수가 없을 때만 내준다.

## 만들지 않는 것

| 거절 | 이유 |
|---|---|
| 셀 수 없는 문장(`TOP`·`LIMIT` 등, 아래 "조인"이 받지 않는 조인), 셀 수 없는 트랜잭션 | 어느 행이 바뀔지 확실하지 않다. "바뀔 행 미리 보기"의 규칙 그대로. SQL Server·MariaDB·MySQL의 열린 트랜잭션이 여기에 든다 |
| 키가 없는 테이블의 UPDATE | 행을 다시 찾을 수 없다 |
| 키가 모두 바뀔 수 있는 UPDATE(계산 열이 든 키 포함) | 저장한 키가 행을 찾지 못하거나 다른 행을 찾는다 |
| 키의 형식이 실수, `money`처럼 정확히 비교할 수 없는 것인 UPDATE | 키가 없는 것과 다른 문구로 알린다 |
| 뷰, 동의어, 임시 테이블, 외부 테이블, 규칙이나 상속이 있는 PostgreSQL 테이블 | 실제로 바뀌는 테이블이 다를 수 있다 |
| Oracle `ROW ARCHIVAL` 테이블 | 보관 상태는 숨긴 열이고, 스크립트를 실행하는 세션에는 보관한 행이 보이지 않는다 |
| `INSTEAD OF` 트리거, 행 보안 정책(PostgreSQL, Oracle) | 문장이 하는 일이나 보이는 행이 다르다 |
| 자기 참조가 `CASCADE`·`SET NULL`·`SET DEFAULT`인 테이블의 DELETE | 조건 밖의 행도 바뀐다 |
| 자기 참조가 `ON UPDATE SET NULL`·`SET DEFAULT`이고 참조된 열이 바뀔 수 있는 UPDATE | 위와 같다. `ON UPDATE CASCADE`는 만든다(아래 "설계 결정과 이유") |
| Oracle `GENERATED ALWAYS` 식별 열이 있는 테이블의 DELETE | 값을 넣을 수 없다 |
| 10,000행이나 50MB가 넘음 | 쿼리 창에서 실행할 수 있는 크기 |
| 읽는 값을 바꾸는 세션 설정 | 아래 "세션 설정" |
| SQL Server 2016, PostgreSQL 12, MariaDB 10.5, MySQL 8.0.19, SQLite 3.37보다 이전과 파생 제품, 그 밖의 데이터베이스 | 확인하지 않았다 |
| 값을 SQL로 쓸 수 없는 열(아래) | 그대로 되돌린다고 확인하지 못했다. DELETE는 모든 열, UPDATE는 SET의 열과 키만 본다 |

값을 쓸 수 없는 열:

| DB | 형식이나 값 |
|---|---|
| 모두 | NUL이나 깨진 문자가 든 문자열 |
| SQL Server | `sql_variant`, 스키마가 있는 `xml`, FILESTREAM, 암호화한 열, 가린 열(`UNMASK` 권한이 없을 때) |
| PostgreSQL | `money`, 복합 형식, 확장이 만든 형식, 고칠 수 없는 `GENERATED ALWAYS` 식별 열의 UPDATE |
| Oracle | `LONG`, `BFILE`, `XMLTYPE`, `JSON`, 개체 형식, 2,000바이트가 넘는 `BLOB`, 500,000자가 넘는 `CLOB` |
| MariaDB·MySQL | `FLOAT(M,D)`, 0이 든 날짜, `ENUM`의 잘못된 값, 자동 증가 열의 0 |

### 세션 설정

SELECT가 주는 값을 바꾸는 설정이다. "같음"은 그 설정으로 왕복해 차이가 없었다는 뜻이고, "거절"은 확인란이 막히거나 저장할 때 문장을 보내지 않고 이유를 보인다.

| DB | 거절 | 같음 |
|---|---|---|
| SQL Server | `TEXTSIZE`에 제한이 있음, `READ UNCOMMITTED`, `ROWCOUNT`(세지도 않음) | `LANGUAGE`, `DATEFORMAT`, `ANSI_PADDING`, `ANSI_WARNINGS`, `ANSI_NULLS`, `QUOTED_IDENTIFIER`, `CONCAT_NULL_YIELDS_NULL`, `NUMERIC_ROUNDABORT`, `ARITHABORT` |
| PostgreSQL | `IntervalStyle`이 기본이 아님. 값을 잃을 때만: `extra_float_digits`가 1보다 작음, `array_nulls = off`, `xmloption = document` | `bytea_output`, `TimeZone`, `search_path`, `row_security`(정책이 있는 테이블은 늘 거절), `standard_conforming_strings`, `quote_all_identifiers`, `lc_monetary`. `DateStyle`(ISO 말고), `client_encoding`은 드라이버가 연결을 끊는다 |
| Oracle | `NLS_COMP`·`NLS_SORT`의 언어별 비교, `ROW ARCHIVAL VISIBILITY`(테이블을 거절) | `NLS_NUMERIC_CHARACTERS`, `NLS_TERRITORY`, 날짜와 시각 형식, `NLS_LANGUAGE`, `NLS_CALENDAR`, `NLS_LENGTH_SEMANTICS`, `TIME_ZONE`, `CURSOR_SHARING`, `CURRENT_SCHEMA`, `ISOLATION_LEVEL`. VPD 정책이 있는 테이블은 늘 거절 |
| MariaDB·MySQL | `character_set_results`가 `utf8mb4`도 NULL도 아님, `sql_select_limit`, `READ UNCOMMITTED`, `sql_mode`의 `PAD_CHAR_TO_FULL_LENGTH`·`EMPTY_STRING_IS_NULL`, 기본 키가 없어 보이는 테이블에서 `show_gipk_in_create_table_and_information_schema = OFF`(숨긴 기본 키가 있을 수 있음) | `character_set_connection`, `character_set_client`, `collation_connection`, 그 밖의 `sql_mode`(`ANSI`, `NO_BACKSLASH_ESCAPES`, `ORACLE` 등), `time_zone`, `group_concat_max_len`, `sql_safe_updates` |
| SQLite | `read_uncommitted` | `reverse_unordered_selects`, `full_column_names`, `short_column_names`, `case_sensitive_like`, `empty_result_callbacks`, `count_changes`, `ignore_check_constraints` |

`max_allowed_packet`은 세션에서 바꿀 수 없고, 넘는 값은 서버가 오류로 알린다.

## 조인

다른 테이블과 이어 행을 고르는 UPDATE·DELETE, 그리고 읽기만 하는 `WITH`가 앞에 붙은 문장이다. 행 수 세기, 처음 10행, 스크립트가 모두 같은 SELECT를 쓴다.

| DB | 받는 형태 |
|---|---|
| SQL Server | `UPDATE a SET … FROM T a JOIN U u ON … [WHERE …]`, `UPDATE T SET … FROM T JOIN U …`, `UPDATE T SET … FROM U u WHERE …`, `DELETE [FROM] a FROM T a JOIN U u ON …` |
| PostgreSQL | `UPDATE T [[AS] a] SET … FROM U u [JOIN …] [WHERE …]`, `DELETE FROM T [[AS] a] USING U u [JOIN …] [WHERE …]` |
| Oracle(23ai부터 있는 문법) | `UPDATE T [a] SET … FROM U u …`, `DELETE [FROM] T [a] FROM U u …`, `DELETE [FROM] T [a] USING U u …` |
| MariaDB·MySQL | `UPDATE T a JOIN U u ON … SET a.x = … [WHERE …]`, `UPDATE T a, U u SET …`, `DELETE a FROM T a JOIN U u ON …`, `DELETE FROM a USING T a JOIN U u ON …` |
| SQLite | `UPDATE T [AS a] SET … FROM U u [JOIN …] [WHERE …]` |

- 다른 테이블 자리에는 테이블, 뷰, `(SELECT …) 별칭`, `(VALUES …) 별칭`, `WITH`의 이름이 온다. 조인은 쉼표, `[INNER]`, `LEFT`, `RIGHT`, `FULL [OUTER]`, `CROSS`이고
  조건은 `ON`이나 `USING (…)`이다.
- `WITH`는 위 형태와 조인 없는 형태 앞에 온다. Oracle은 이 문법이 없다. MariaDB 11.8도 없어서, 수는 보이지만 실행하면 서버가 문법 오류로 거절한다.
  T-SQL의 `;WITH`도 받는다.

### 바뀌는 테이블

서버가 정하는 대로 정하고, 확실하지 않으면 세지 않는다. 세지 못한 이유는 확인란 아래에 있고, 길면 줄을 바꾼다.

- **SQL Server.** 한 부분으로 된 이름은 FROM의 별칭이 먼저다. 별칭이 아니면 FROM에서 같은 테이블인 자리 하나를 찾는다. 스키마를 붙였는지, 별칭이 있는지는 상관없다.
  둘 이상이면 별칭 없는 하나이고, 그것도 없으면 서버가 모호하다고 거절하므로 세지 않는다. FROM에 없으면 조건에 맞는 모든 행이 바뀐다.
  이름과 테이블은 서버에 물어 견준다. 테이블은 `OBJECT_ID`와 `DB_ID`가 모두 같아야 같다. 개체 번호는 데이터베이스 안에서만 하나뿐이라, 복원한 사본이나 같은
  스크립트로 만든 데이터베이스의 테이블은 번호가 같다. 별칭은 현재 데이터베이스의 데이터 정렬로 견준다.
  FROM에 있는 것이 대상의 동의어나 뷰면 서버는 다른 것으로 본다. 대상이 FROM에 없는 문장이 되어 조건에 맞는 모든 행이 바뀌고, 그렇게 센다.
  이름의 마지막 부분이 대상과 같은 다른 테이블이 별칭 없이 FROM에 있으면 세지 않는다. 서버가 그것을 대상으로 삼는 때가 있다
  (`UPDATE T … FROM 다른DB.dbo.T`는 다른 데이터베이스의 테이블을 바꾼다).
- **PostgreSQL, Oracle, SQLite.** 맨 앞의 테이블이다. 같은 이름의 `WITH`나 FROM의 이름이 있으면 세지 않는다. `WITH t … UPDATE t`가 바꾸는 것은 진짜 테이블이지만 조건 안의 `t`는 그렇지 않다.
- **MariaDB·MySQL.** UPDATE는 SET의 열에 붙은 이름이 정한다. 붙은 것이 없으면 서버에 열을 물어(`SHOW COLUMNS`) 한 테이블에만 있을 때만 받는다. 별칭의 대소문자는
  `lower_case_table_names`를 따른다. 두 테이블을 바꾸는 문장은 세지 않는다. 별칭 없는 두 테이블의 마지막 이름이 같으면(`a.t JOIN b.t`) 세지 않는다.
- 바뀌는 것은 테이블 자체여야 한다. `WITH`의 이름, 파생 테이블, 뷰, 동의어면 세지 않는다.

### 행을 읽는 SELECT

```sql
-- 대상이 FROM 밖에 있을 때(PostgreSQL, Oracle, SQLite, FROM에 대상이 없는 SQL Server)
SELECT … FROM T a WHERE EXISTS (SELECT 1 FROM (사용자의 FROM) WHERE (사용자의 조건))
-- 대상이 FROM 안에 있을 때(SQL Server, MariaDB, MySQL)
SELECT … FROM T chr_rows WHERE EXISTS (SELECT 1 FROM (사용자의 FROM) WHERE (사용자의 조건) AND a.키 = chr_rows.키)
```

- 짝이 여럿인 행도 한 번만 바뀌고 한 번만 센다. 서버가 알리는 수도 여섯 DB 모두 바뀐 대상 행의 수라 실행 뒤의 비교가 맞는다(MySQL은 드라이버가 조건에 맞은 행의 수를
  받는다).
- **UPDATE에서 한 행에 짝이 여럿이면 어느 값이 들어갈지는 서버가 정한다.** 되돌리기에는 상관없다. 어느 값이 들어가든 원래 값은 하나이고, 스크립트는 원래 값만 쓴다.
  Oracle은 그런 문장을 오류(ORA-30926)로 거절한다.
- 외부 조인에서 대상 쪽이 비어 NULL로 채워진 행은 바뀌는 행이 아니다. 키를 견주면 빠진다.
- 안쪽과 바깥을 잇는 키는 NULL이 없는 유니크 키여야 한다. 그래서 대상이 FROM 안에 있으면 DELETE에도 키가 필요하다. UPDATE가 바꾸는 키여도 여기에는 쓸 수 있다. 실행 전에 읽기 때문이다.
  두 쪽이 같은 열이라 데이터 정렬, 끝의 공백, 이진 값의 비교가 유니크 인덱스가 같다고 보는 것과 같다.
  MySQL의 `TIMESTAMP`만 다르다. 세션의 시간대로 견주는 일이 있어 서머타임이 끝나는 한 시간의 두 값을 같다고 본다. 그 열이 든 키는 쓰지 않고 다음 유니크 키를 찾는다.
- 처음 10행과 스크립트에는 대상 테이블의 열만 있다. 바깥에 대상 하나만 있어서다.

### 받지 않는 것

- 다시 읽으면 다른 행이 나올 수 있는 것: `TOP`, `LIMIT`, `FETCH`, 창 함수, `TABLESAMPLE`, 난수 함수와 사용자 함수, 테이블 함수, `FOR UPDATE`,
  서버가 묶음의 행을 고르는 하위 쿼리([swing-sql-exec-safety.md](swing-sql-exec-safety.md) "묶음의 행을 고르는 하위 쿼리"). SET의 값에는 있어도 된다. 바뀌는 행과 원래 값은 그대로다
- `OUTPUT`, `RETURNING`, 힌트, 데이터를 바꾸는 `WITH`, 재귀 `WITH`
- `APPLY`, `LATERAL`, `NATURAL`, `STRAIGHT_JOIN`, 괄호로 묶은 조인(`T a JOIN (U u JOIN V v ON …) ON …`), 뒤에 모은 `ON`, `ONLY`, `PIVOT`, 옛 시점 읽기, DB 링크
- MariaDB·MySQL의 `DELETE t.*`, 별칭 없이 짧게 쓴 `DELETE t FROM db.t …`, `USING`으로 합친 열을 한정자 없이 SET에 쓴 문장, `SET db.t.x = …`
- 임시 테이블을 바꾸는 문장(조인의 다른 쪽에는 쓸 수 있다)
- JSQLParser가 읽지 못하는 문장(PostgreSQL `AS NOT MATERIALIZED` 등)

## 저장과 개인 정보

- 폴더: 작업 공간의 `.metadata/chromite-undo`. 이름은 `<저장한 때>_<테이블>_<UPDATE 또는 DELETE>.sql`, UTF-8. 임시 파일에 쓴 뒤 이름을 바꾸므로 `.sql`은 늘 완전하다.
- 테이블의 데이터가 들어 있다. 값과 스크립트의 글은 로그에 쓰지 않는다. 진단 정보는 `.metadata`의 로그만 이름으로 골라 하위 폴더를 읽지 않고,
  설정 옮기기와 연결 내보내기도 이 폴더를 읽지 않는다. 최근 파일에도 넣지 않는다.
- 앱이 시작할 때 고친 지 30일이 지난 파일을 지운다. 이 폴더 바로 아래에서 이름 형식이 맞는 보통 파일만 지우며, 하위 폴더에 들어가거나 링크를 따라가지 않는다.
- 도움말 > 기록 지우기의 "되돌리기 스크립트"가 모두 지운다([support-tools.md](support-tools.md)).

## 구조

| 파일 | 역할 |
|---|---|
| `model.sql/exec/SQLUndoScript.java` | 열과 키 고르기, 한도, 행 읽기와 순서, 머리글, 다시 나눠 보기 |
| `model.sql/exec/SQLUndoTable.java`와 `SQLUndoTableSQLServer`·`PostgreSQL`·`Oracle`·`MySQL`·`SQLite` | DB마다 카탈로그 읽기, 형식마다 읽는 식과 쓰는 리터럴 |
| `model.sql/exec/SQLUndoText.java`, `SQLUndoRefusedException.java` | 문자열 리터럴, 이유가 있는 거절 |
| `model.sql/exec/SQLAffectedRowsJoin.java` | 조인과 `WITH`가 있는 문장을 읽고, 실행할 세션에서 바뀌는 테이블을 찾아 SELECT를 만든다("조인") |
| `model.sql/exec/SQLAffectedRowsPreview.java`, `SQLAffectedRowsQuery.java` | 같은 세션과 트랜잭션 규칙으로 확인(`checkUndo`)하고 저장(`save`) |
| `ui.swing/UndoScripts.java` | 폴더, 파일, 기억한 선택, 30일 정리 |
| `ui.swing/SqlConfirmDialog.java`, `SqlExecutionSafety.java` | 확인란, 저장하는 중, 모두 실행 |
| `ui.swing/SqlEditorPanel.java`, `QueryResultsView.java`, `MainFrame.java` | 실행 뒤의 비교와 메시지, 링크, 열기 명령 |

## 설계 결정과 이유

- **문장을 실행할 세션에서 읽는다.** 다른 연결은 이 트랜잭션의 변경과 세션 설정을 모른다. 세기와 같은 규칙이라 사용자의 트랜잭션을 커밋하거나 롤백하지 않는다.
- **읽는 때와 실행하는 때 사이를 잠그지 않는다.** 잠금은 다른 세션을 막는다. 대신 행 수를 견줘 다르면 알린다. 수는 같고 값만 바뀐 경우는 알 수 없다.
- **보내지 않았거나 거절된 것을 알 때만 파일을 지운다.** 문장이 시작했다고 적은 뒤에는(`UndoScripts.File.setStatementStarted`) 결과 판단이 끝 알림의 다른 일
  (실제 계획, 스마트 커밋, 세션 기본값, 결과 메시지)보다 먼저다. 그 일이 실패해도 판단과 메시지는 그대로이고, 판단 자체가 실패하면 결과를 모르는 것으로 남긴다.
- **SET의 열만 되돌린다.** 다른 세션이 그사이 바꾼 다른 열을 지우지 않기 위해서다.
- **자기 참조의 `ON UPDATE CASCADE`는 거절하지 않는다.** 참조되는 값은 유니크라 새 값에서 옛 값으로 하나씩만 이어진다. 스크립트가 참조된 열을 되돌리면
  서버가 따라온 행을 같은 규칙으로 다시 바꾼다. `SET NULL`과 `SET DEFAULT`는 원래 값을 잃어 되돌아오지 않는다.
- **트리거가 키를 바꾸는지는 막지 않고 적는다.** 트리거의 일을 카탈로그로 알 수 없고, 트리거가 있는 테이블을 모두 거절하면 수정 시각만 적는 흔한 테이블까지 막힌다.
- **조인한 행이 아니라 대상 테이블을 읽는다.** 조인한 결과에서 DISTINCT를 쓰면 LOB처럼 견줄 수 없는 열에서 실패하고, 열 이름이 다른 테이블과 겹친다. 대상 테이블을 읽고
  조인을 `EXISTS`에 넣으면 열을 읽는 식, 형식 확인, 행의 순서가 조인 없는 문장과 같은 코드다.
- **조인도 규칙은 하나다.** ON, 하위 쿼리, `WITH`의 부분에 WHERE의 규칙을 그대로 쓴다. 방언의 토큰으로 읽은 것과 JSQLParser가 읽은 것이 같을 때만 받는다. 파서는
  `DELETE FROM a FROM …`을 읽지 못해, 사용자의 글 조각을 `SELECT 1 FROM … WHERE …`로 묶어 읽힌다.
- **조인의 대상은 센 뒤가 아니라 세기 전에 카탈로그에서 확인한다.** 뷰나 동의어를 대상으로 알면 다른 행을 세게 된다. 그래서 조인한 문장은 테이블이 거절되면 수도 없다.
  조인 없는 문장은 전처럼 수를 보이고 확인란만 막는다.
- **UI가 아니라 `model.sql`에 둔다.** 결과 표 저장과 Chromite Agent가 나중에 함께 쓸 수 있다.

## 한계

- 조인에 쓴 뷰 안의 난수나 `LIMIT`은 보지 않는다. 대소문자를 가리지 않는 정렬에서 `GROUP BY`·`DISTINCT`가 묶은 값의 대표를 다시 견주는 조건도 가리지 못한다.
- 결과 표 저장, Chromite Agent, `@ai`, 예약 실행, MERGE, INSERT, TRUNCATE, DROP에는 없다.
- 연쇄 동작이나 트리거가 바꾼 다른 행은 되돌리지 않는다. 다른 테이블의 행도, 다른 테이블을 거쳐 돌아온 같은 테이블의 행도 그렇다. 스크립트를 실행하면
  트리거가 다시 실행된다. 머리글에 적는다.
- UPDATE의 트리거가 키를 바꾸면 스크립트가 행을 찾지 못하거나 다른 행을 바꾼다. 트리거가 있는 테이블의 UPDATE 머리글에 적는다. PostgreSQL은 파티션에만 있는
  트리거도 본다.
- 유니크 키의 값을 서로 바꾼 UPDATE는 한 행씩 되돌리는 동안 중복으로 거절될 수 있다. 머리글에 적는다.
- SQL Server 말고는 행마다 서버를 한 번 오간다. 왕복이 50ms인 서버에서 10,000행은 8분쯤 걸린다.
- 아주 긴 값(한 줄에 수십만 자)은 편집기의 구문 강조 때문에 실행이 느리다.

## 확인

앱 안의 시험 에이전트로 실제 대화상자를 눌러 확인했다. SQL Server 2022, PostgreSQL 17, Oracle 26ai, MariaDB 11.8, MySQL 8.4, SQLite 3.

- 왕복: DB마다 지원하는 모든 형식의 22~24행 테이블에서 UPDATE와 DELETE를 자동 커밋과 수동 커밋으로 실행하고, 메시지의 링크로 연 스크립트를 앱에서 실행한 뒤
  서버에서 원래 사본과 비교했다. 모두 차이 0. 따옴표, `GO`, `@x`, `:y`, `${z}`, 주석 기호, 줄바꿈, 이모지가 든 문자열 포함.
- 10,000행 DELETE의 왕복(SQL Server, SQLite), 자기 참조 테이블, Oracle `CLOB` 500,000자, `BLOB` 2,000바이트 읽기.
- 거절: 위 표 가운데 키 없음, 키 변경, 형식, 뷰, 동의어, 트리거, 규칙, 자기 참조, 10,001행, 50MB.
- 계산 열이 든 키(다섯 DB)는 거절, 다음 유니크 키나 식별 열이 있으면 그것으로 왕복해 차이 0. `ON UPDATE CASCADE`의 자기 참조(PostgreSQL, SQLite)는 모든 행의
  값을 한꺼번에 옮긴 UPDATE까지 차이 0.
- "세션 설정" 표의 모든 설정.
- 저장 중 취소(여섯 DB, 자동·수동 커밋): 문장을 보내지 않고, 파일과 트랜잭션이 남지 않으며, 같은 창에서 다음 문장이 실행된다.
- 저장하고 실행하는 사이에 다른 세션이 행을 지움, `NOCOUNT`, 실행 중 연결 끊김과 멈춤, 일부만 바뀐 MyISAM 오류: 경고와 머리글. 실패한 문장은 파일 없음.
- 끝 알림을 처리하는 중에 `RuntimeException`을 넣음(결과 메시지, 판단, 끝 알림 전체): 파일과 메시지가 남음.
- 선택 기억(다시 시작한 뒤에도), 모두 실행, 30일 정리(이름이 다른 파일, 하위 폴더, 링크는 그대로), 진단 정보에 파일 없음.
- 조인(2026-12-27):
  - 만들어 낸 문장 1,500개(DB마다 250개. 조인 0~3개, 자기 조인, 외부 조인, 짝이 여럿인 행과 NULL 키, 파생 테이블, `WITH`)를 트랜잭션에서 실행해 센 수, 서버가
    알린 수, 바뀐 행을 견주고, 스크립트로 되돌려 원래와 견준 뒤 롤백했다. 틀린 수나 되돌아오지 않은 행은 없다. 서버가 실행한 것은 1,409개, 나머지는 서버가
    거절했고(Oracle의 한 행에 짝이 여럿인 UPDATE 등), 행이 맞은 것은 절반이 넘는다.
  - 받는 문장과 받지 않는 문장 300가지 남짓: 이름과 별칭이 겹침, 인용한 이름, 스키마를 붙인 이름, 사이의 주석, 복합 키, 뷰, 동의어, 위 "받지 않는 것".
  - 데이터베이스 둘에 걸친 문장(SQL Server): 같은 스크립트로 만들어 테이블의 개체 번호가 같은 두 데이터베이스에서, 만들어 낸 500개와 적어 둔 37개. 대상이 어느
    쪽에 있든, 이름을 어떻게 쓰든(데이터베이스 이름의 대소문자, `DB..T`), 동의어와 뷰가 있어도 수, 바뀐 행, 되돌린 결과가 맞다. MariaDB·MySQL은 16개.
  - 이진 값, 데이터 정렬, 끝의 공백, 실수, 시각이 든 키 28가지(SQL Server, MariaDB, MySQL).
  - 화면에서 왕복: DB마다 2~5문장, 자동 커밋과 수동 커밋(SQLite는 자동 커밋만), 차이 0, 경고 없음. SQL Server는 임시 테이블과의 조인도.
  - 조인이 없는 문장: 시험 문장 320개와 실행한 190개의 SELECT, 수, 행, 스크립트가 전과 글자까지 같다.
  - 10만 행 테이블 둘의 조인을 세는 시간: 0.1~3.4초.
- 거절 이유 전부를 한국어와 영어로 대화상자의 기본 크기에서 보았다. 잘리는 것이 없다.
- 확인하지 못한 것: Altibase와 그 밖의 DB(만들지 않음), Oracle 데이터 가리기, 유니코드가 아닌 Oracle, 표에 적은 가장 낮은 버전, macOS와 Linux.

## 변경 이력

- 2026-12-26 작업 718(`chromite/task-718-undo-script`) 최초 작성. 회귀 테스트는 실행하지 않았다.
  영향받을 수 있는 기능: 쿼리 창의 두 실행 확인 질문과 스크립트 실행, 메시지 탭, 기록 지우기
- 2026-12-26 검토에서 고침: 끝 알림을 처리하다 실패하면 행을 바꾼 문장의 파일이 말없이 지워졌다. 문장이 시작했는지 기억하고, 결과 판단을 먼저 한다
- 2026-12-26 작업 723(`chromite/task-723-undo-preview-defects`): 틀린 값을 되돌리는 경우를 막음. 계산 열이 든 키, `TEXTSIZE`, `character_set_results`,
  자기 참조의 `ON UPDATE SET NULL`, 행 보관 테이블. 거절 이유를 나누고(키의 형식, 숨긴 기본 키, `sql_select_limit`) 세션 설정의 표를 더함.
  함께 쓰는 세션의 트랜잭션에서는 저장하지 않음([swing-sql-exec-safety.md](swing-sql-exec-safety.md) "트랜잭션"). 회귀 테스트는 실행하지 않았다
- 2026-12-27 작업 765(`chromite/task-765-undo-joins`): 조인한 UPDATE·DELETE와 `WITH`가 앞에 붙은 문장도 세고 저장한다("조인"). 전에는 세지 못했다.
  조인이 없는 문장은 그대로다. 회귀 테스트는 실행하지 않았다. 영향받을 수 있는 기능: 쿼리 창의 두 실행 확인 질문
- 2026-12-27 작업 774(`chromite/task-774-undetermined-preview`): 다시 읽으면 다른 행이 나올 수 있는 조건을 조인이 없는 문장에서도 받지 않음. 전에는 저장한 행과 바뀐 행이 다를
  수 있었다. 확인란 아래의 이유를 600자에서 자를 때 두 반쪽 문자를 가르지 않음. 회귀 테스트는 실행하지 않았다
