# SQLite 글자 열의 길이 (2026-12-28, 작업 1060)

## 목적

SQLite의 `VARCHAR(5)`는 다른 DB로 갈 때 길이를 잃었다. 새 열이 PostgreSQL에서 `text`(작업 1054 전에는 `varchar(100)`), 다른 DB에서 `LONGTEXT`, `nvarchar(MAX)`, `CLOB`이 되었고, 그런 열의 키와
인덱스는 만들지 못해 주석만 남았다.

규칙: **선언한 길이를 따른다.** SQLite는 선언한 길이를 지키지 않으므로 더 긴 값이 있을 수 있다. 그런 값은 열 이름과 함께 거절하고, 말없이 자르지 않는다.

## 길이 읽기

`SQLiteMetaModel.hasDeclaredLength`. 드라이버는 `VARCHAR(5)`에서 `(5)`를 떼어 형식 이름으로, 5를 크기로 준다. 이름에 `CHAR`가 든 형식의 크기만 길이로 읽는다.

- `INT(5)`, `BLOB(4)`, `DATE(3)`의 수는 글자의 길이가 아니다. `TEXT(9)`는 길이로 읽지 않는다.
- 길이가 없거나 알 수 없으면(`VARCHAR`, `VARCHAR(-5)`) 드라이버는 2000000000을 준다. 길이 없는 열로 남는다.
- 함께 들어 있는 SQLite 드라이버일 때만이다. LibSQL과 Cloudflare D1의 드라이버가 무엇을 주는지는 확인하지 못해 전과 같다.

## 다른 DB의 열

| SQLite | PostgreSQL | MySQL·MariaDB | SQL Server | Oracle | H2 |
|---|---|---|---|---|---|
| `VARCHAR(5)`, `NVARCHAR(5)`, `CHAR(5)` | `varchar(5)` | `VARCHAR(5)` | `nvarchar(5)` | `VARCHAR2(5 CHAR)` | `CHARACTER VARYING(5)` |
| `VARCHAR(4000)` | `varchar(4000)` | `VARCHAR(4000)` | `nvarchar(4000)` | `CLOB` | `CHARACTER VARYING(4000)` |
| `VARCHAR(20000)` | `varchar(20000)` | `LONGTEXT` | `nvarchar(MAX)` | `CLOB` | `CHARACTER VARYING(20000)` |
| `VARCHAR(20000000)` | `text` | `LONGTEXT` | `nvarchar(MAX)` | `CLOB` | `CHARACTER LARGE OBJECT` |
| `VARCHAR` | `text` | `LONGTEXT` | `nvarchar(MAX)` | `CLOB` | `CHARACTER LARGE OBJECT` |

- `CHAR(5)`도 채우지 않는 형식이 된다. SQLite는 짧은 값을 공백으로 채우지 않는데 대상의 `CHAR(5)`는 채운다. H2는 이름 순서 때문에 `VARCHAR(5)`까지 `CHARACTER(5)`가 되었다(다른 원본도 같았다).
- Oracle의 `VARCHAR2(4000 CHAR)`는 4000바이트까지만 담는다. 한 글자가 4바이트일 수 있으므로 1000자까지만 `VARCHAR2`다(32767바이트로 늘린 서버는 8191자). 다른 원본의 열은 전과 같다.
- MySQL과 MariaDB는 한 행의 열을 모두 합해 65535바이트까지다. SQLite 테이블의 글자 열을 길이대로 만들어 이것을 넘으면 기본 키, UNIQUE, 외래 키, 인덱스의 열만 길이대로, 나머지는 `LONGTEXT`가 된다
  (`MySQLDialect.isLengthFittingRow`). `LONGTEXT`에는 키를 만들 수 없기 때문이다. 키의 열만으로도 넘으면 모두 `LONGTEXT`다. `VARCHAR(255)` 63개는 길이대로, 64개는 `LONGTEXT`다.
  - 넘치는 만큼 몇 열만 바꾸지 않은 까닭: 어느 열이 바뀌었는지 알기 어렵고, 열을 하나 더하면 다른 열의 형식이 달라진다.
  - 한 글자를 4바이트로 센다(`utf8mb4`의 `VARCHAR(255)`는 1020바이트). 대상의 문자 집합을 보지 않은 까닭: 형식이 원본에만 달려 있어야 데이터 옮기기와 스키마 비교가 같은 형식을 고르고, 옮긴 테이블이 다시 비교할 때
    같다고 나온다. 데이터 옮기기에서는 새 테이블의 문자 집합을 사용자가 바꿀 수 있고, 스키마 비교는 그것을 모른다. `latin1` 테이블은 더 담을 수 있는데도 `LONGTEXT`가 될 수 있다. 거절되는 일은 없다.
  - 데이터 옮기기 마법사는 형식을 화면 스레드에서 보여 준다. 그래서 새 열이 있으면 대응을 정하는 배경 작업(`DatabaseMappingContainer.readSourceKeys`)이 SQLite 원본 테이블의 키와 인덱스를 먼저 읽어 둔다. 읽은 것은 원본
    테이블이 갖고 있다. 읽지 못하면 대응은 그대로 두고 키를 모르는 채로 형식을 고른다(한도를 넘는 테이블의 글자 열은 `LONGTEXT`).
  - 이때 형식을 미리 구하지 않는 까닭: 저장된 작업을 되살릴 때 이름이 다른 열은 저장된 대응이 적용되기 전에 잠시 새 열이 된다. 형식을 구하다 오류가 나면 작업의 열 대응이 모두 사라진다. 그래서 저장된 대응을 적용한 뒤에 키만 읽는다.
  - 키를 읽지 못하면(다른 프로그램이 파일을 배타적으로 잠근 때) 그것을 대응이 기억하고, 형식을 보일 때 다시 읽지 않는다(`DatabaseMappingContainer.hasUnreadKeys`, 작업 1098). 전에는 화면 스레드가
    한도를 넘는 테이블의 글자 열마다 3초씩 기다렸다. 글자 열 21개에서 화면이 67초 멈췄고 지금은 멈추지 않는다. 다음에 대응을 정할 때 배경에서 다시 읽는다.
    - 모델이나 MySQL 방언에 두지 않은 까닭: 스키마 비교는 키를 읽어야 하고, 잠금이 풀린 뒤에도 못 읽은 것으로 남으면 안 된다. 그래서 대응이 원본 테이블 대신 키 읽기를 바로 거절하는 테이블을 준다
      (`MappedSourceColumn.withUnreadKeys`).

## 선언보다 긴 값

서버에 맡기면 말없이 잘리는 경우가 있다(각 서버에서 `VARCHAR(5)` 열에 넣어 확인).

| 값 | PostgreSQL | MySQL·MariaDB | strict 모드가 아닌 MySQL·MariaDB | SQL Server | Oracle |
|---|---|---|---|---|---|
| `abcdefgh` | 거절 | 거절 | **5자로 잘림** | 거절 | 거절 |
| `abcde` 뒤에 공백 3개 | **잘림** | **잘림** | **잘림** | **잘림** | 거절 |

- 데이터 옮기기(`DatabaseTransferConsumer.refuseTooLongText`, `RefusedValue`)가 먼저 거절한다: `Value [abcdefgh] of 8 characters is too long for column 'a' (varchar(5))`. 행을 넣을 때 거절하므로 건너뛸지 묻는다.
  PostgreSQL의 대량 적재(`COPY`)는 묻지 않고 거기서 끝나며, 이번 실행의 행은 남지 않는다.
- 원본 열이 선언한 길이와 대상 열의 길이를 둘 다 넘는 값만이다. 다른 DB는 자기 열보다 긴 값을 담지 않으므로 그 DB의 복사는 전과 같다. `CHAR(10)`이 채운 공백을 `VARCHAR(5)`에 넣는 것은 SQL 표준대로
  서버가 정한다.
- 대상 열이 길이를 갖는 글자 형식일 때만이다(`DBStructUtils.isTextWithLength`: `char`, `varchar`, `nvarchar`, `varchar2`, `bpchar` 등 이름으로 가린다). 모델이 다른 형식에 주는 길이는 글자 수가 아니다. SQL Server
  `uniqueidentifier`는 16, Oracle `INTERVAL DAY TO SECOND`는 11이라 서버가 받는 값도 거절하게 된다. 그 밖의 형식(`uuid`, `inet`, `interval`, ENUM, `TEXT`, 도메인)은 전과 같이 서버가 정한다.
- 바이트로 세는 길이(SQL Server `varchar(5)`, Oracle `VARCHAR2(5 BYTE)`)도 본다. 한 글자는 1바이트보다 작지 않으므로 그 수보다 글자가 많은 값은 들어가지 않는다. 글자 수는 맞고 바이트가 넘는 값은 서버가 정한다.
- 길이는 글자(코드 포인트)로 센다. 이모지 다섯은 SQL Server `nvarchar(5)`와 H2에 들어가지 않고(UTF-16 단위) 서버가 거절한다.
- SQLite에서 SQLite로는 거절하지 않는다. 대상도 긴 값을 그대로 담는다.
- 그리드에서 SQLite 셀에 선언보다 긴 글을 쓰는 것도 전과 같이 된다.

## 함께 달라지는 것

- 새 SQLite 테이블로 복사하면 `VARCHAR(5)`가 `VARCHAR`가 아니라 `VARCHAR(5)`로 만들어진다.
- 스키마 비교: `VARCHAR(10) UNIQUE`의 키와 인덱스가 만들어진다([schema-compare.md](schema-compare.md) "인덱스를 만들 수 없는 형식"은 길이가 없는 열에만 남는다). SQLite끼리는 저장된 글로 비교하므로 전과 같다.
- 전에 `text`나 `LONGTEXT`로 만든 대상 테이블과 비교하면 이제 형식의 차이로 나온다.

## 남은 것

- 전에 `LONGTEXT`로 만든 테이블에 스키마 비교의 스크립트를 실행하면 열이 짧아진다. 긴 값이 있으면 PostgreSQL, SQL Server, Oracle은 거절하고, strict 모드가 아닌 MySQL은 말없이 자른다(다른 원본도 같다).
- strict 모드가 아닌 MySQL과 MariaDB는 이미 있는 테이블의 열보다 긴 값도 말없이 잘랐다. 이제 원본이 무엇이든 데이터 전송과 Agent의 도구가 거절한다([swing-data-transfer.md](swing-data-transfer.md) "MySQL·MariaDB가 바꿔 저장하는 값", [ai-agent.md](ai-agent.md) "서버가 바꿔 저장한 값").
- 길이를 갖는 글자 형식이 아닌데 서버가 말없이 자르는 열: PostgreSQL `name`(63바이트)과 `"char"`(첫 글자).
- 키의 바이트 제한은 보지 않는다. `VARCHAR(1000) PRIMARY KEY`는 MySQL과 MariaDB가 거절한다(3072바이트).
- 행의 한도는 SQLite 원본만 본다. 다른 원본의 넓은 테이블은 전과 같이 서버가 거절한다.

## 변경 이력

- 2026-12-28 처음 만듦(작업 1060, `chromite/task-1060-sqlite-length`). `model`(`DBStructUtils`, `DBValueFormatting`, `ExecuteBatchImpl`, `RefusedValue`), `data.transfer`, `ext.sqlite`, `ext.mysql`, `ext.mssql`, `ext.oracle`.
  회귀 테스트는 실행하지 않았다. 영향받을 수 있는 기능: SQLite에서 다른 DB로 가는 데이터 옮기기와 스키마 비교, SQLite의 열 속성과 DDL, 다른 DB에서 H2로 만드는 글자 열
- 2026-12-28 읽지 못한 키를 형식마다 다시 읽지 않음(작업 1098, `chromite/task-1098-unread-keys`). `data.transfer`(`DatabaseMappingContainer`, `DatabaseMappingAttribute`, `MappedSourceColumn`).
  회귀 테스트는 실행하지 않았다. 영향받을 수 있는 기능: 잠긴 SQLite 파일에서 다른 DB의 새 테이블로 옮기기
