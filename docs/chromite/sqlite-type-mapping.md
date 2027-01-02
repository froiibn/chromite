# 다른 DB의 형식을 SQLite 열로 (2026-12-28, 작업 971)

## 목적

SQLite는 아무 이름이나 형식으로 받고, 이름에 든 글자로 열이 값을 바꾸는 방식(affinity)을 정한다. 원본의 형식 이름을 그대로 쓰면 뜻이 달라진다: `enum`은 숫자 열이라 `'007'`이 7이 된다.
새 열은 원본의 열이 담는 것에 맞는 이름으로 만든다.

## 전에는

| 원본 | 만든 열 | 결과 |
|---|---|---|
| MySQL·MariaDB `ENUM`, PostgreSQL enum·`name`·글 위의 도메인, SQL Server `sysname` | 원본의 이름 | `'007'`→7, `'1.50'`→1.5, `'1e3'`→1000 |
| PostgreSQL `bit(4)`, `varbit` | `REAL` | `0110`→6.0. 길이를 잃음 |
| Oracle `CLOB`·`NCLOB`·`XMLTYPE`·`JSON`, SQL Server `xml`, PostgreSQL `json`·`jsonb`·`xml` | `BLOB` | 글이 바이트로 저장됨 |
| 정밀도가 없는 `numeric`(PostgreSQL), `NUMBER`(Oracle), 숫자 위의 도메인 | `REAL` | 9007199254740993→9007199254740992.0 |
| MySQL·MariaDB `BIT(64)` | `NUMERIC` | 2^63 이상이 가까운 실수가 됨 |
| MySQL·MariaDB `SET`, SQL Server 별칭 형식(`dbo.phone`) | 원본의 이름 | 문법 오류로 테이블을 만들지 못함 |
| PostgreSQL `money` | `INTEGER` | `$1,234.56`을 읽지 못해 전송이 멈춤 |

작업 903에서 고친 것(26.5.1까지). 값은 들어갔지만 형식이 틀렸다.

| 원본 | 만든 열 | 결과 |
|---|---|---|
| 배열, 행 형식, PostgreSQL `uuid`·`inet`·범위·기하 형식·`tsvector`, MySQL `JSON`, MariaDB `INET4`·`INET6`, SQL Server `sql_variant`, Oracle `VECTOR`·`SDO_GEOMETRY`, H2 `JSON`·`INTERVAL`·`ENUM` | `VARCHAR(100)` | SQLite는 길이를 보지 않아 긴 값도 담지만, 그 테이블을 다른 DB로 다시 옮기면 100자 열이 되어 긴 값이 거절됨 |
| H2 `UUID` | `BLOB` | 36자의 글이 든 이진 열 |
| MySQL·MariaDB `YEAR` | `DATE` | 수 2024가 든 날짜 열 |
| MySQL·MariaDB `GEOMETRY`, `POINT` 등 | `BLOB`, `VARCHAR(100)` | 글(WKT)만 남고 좌표계 번호(SRID)를 잃음 |

이미 있는 `TEXT` 열로 보낼 때도 Oracle `CLOB`은 `[CLOB]`, PostgreSQL `xml`은 `[XML]`이라는 글이 값 대신 저장되었다.

## 규칙

`SQLiteSQLDialect.convertExternalDataType`이 정한다. 형식 이름의 목록은 없다. 원본 열의 종류(`DBPDataKind`), JDBC 형식, 원본의 값 처리기가 주는 값의 클래스를 본다.

| 원본의 열 | 새 열 |
|---|---|
| 글이고, 그 이름이 SQLite에서도 글 열이며 따옴표 없이 쓸 수 있음(`varchar(5)`, `nvarchar`, `longtext`) | 원본의 이름 |
| 그 밖의 글, 행 주소, 이진이 아닌 긴 값(CLOB, XML, JSON) | `TEXT` |
| 종류는 수나 날짜인데 값이 글이고 소수 자릿수가 없음(비트열, `money`, `interval`) | `TEXT` |
| 날짜, 시각, 날짜와 시각 | `DATE`, `TIME`, `TIMESTAMP`. 저장되는 글은 [sqlite-date-text.md](sqlite-date-text.md) |
| 정밀도가 없는 십진수(H2 `DECFLOAT`도) | `NUMERIC` |
| 값이 글인 십진수(SQL Server `money`) | `NUMERIC(19,4)` |
| MySQL·MariaDB `BIT(n)` | `INTEGER`. 앱의 그리드가 이 열을 수로 보이고, 다시 읽어도 같은 수다. 2^63 이상은 전송이 거절한다 |
| MySQL·MariaDB `YEAR` | `INTEGER` |
| 값이 기하(`DBGeometry`)인 열 | `GEOMETRY`. 값은 SRID를 담는 GeoPackage 값으로 저장된다([swing-data-transfer.md](swing-data-transfer.md) "기하 값") |
| 배열, 행 형식, `inet`, `uuid`, JSON 등 원본에만 있는 형식 | `TEXT`. 길이는 쓰지 않는다 |
| 나머지(정수, 실수, 참거짓, 이진) | 전과 같음 |

- 스키마 비교가 다른 DB의 테이블을 SQLite에 만들 때도 이 규칙을 쓴다.
- 이미 있는 테이블의 열과 매핑에서 사용자가 고른 형식은 바꾸지 않는다.
- `TEXT`·`DATE`·`TIME`·`TIMESTAMP`·`GEOMETRY`에는 길이를 쓰지 않는다. SQLite에서 뜻이 없고, 원본의 길이는 다른 것의 길이일 수 있다(`uniqueidentifier`는 16바이트, 글은 36자).

긴 글은 `SQLiteValueHandler`가 글로 읽어 저장한다. 읽은 뒤 `DatabaseTransferConsumer`가 원본의 값을 놓는다: 큰 값은 임시 파일에 있다.

## 열다섯 자리가 넘는 십진수

SQLite에는 정확한 십진수가 없다. `NUMERIC` 열은 정수가 아닌 십진수와 2^63 이상의 정수를 실수로 저장해 앞의 15~17자리만 남는다. 앱은 정수 부분의 자리가 바뀌는 값을 거절한다(아래 "SQLite가
담지 못하는 수"). 모든 자리가 필요하면 매핑에서 그 열의 형식을 `TEXT`로 고른다. 그러면 값은 그대로지만 정렬과 비교는 글자 순서이고 `SUM`은 다시 실수로 계산한다.
기본값이 `NUMERIC`인 까닭은 대부분의 십진수가 15자리 안이고, 글 열에서는 정렬과 크기 비교가 틀리기 때문이다.

## NaN과 값이 없는 기하 (2026-12-30, 작업 1354)

- 증상(26.6.0까지): SQLite로 옮긴 값이 말없이 달라졌다.
  - MySQL, MariaDB, SQLite의 기하 열의 NULL이 `com.seizia.chromite.model.gis.DBGeometry@…`라는 글로 저장되었다. 글자 열만이 아니라 `BLOB`과 기하 열이 아닌 모든 열이 그랬다.
  - PostgreSQL과 Oracle의 `NaN`이 어느 열에서나 NULL이 되었다.
- 원인: 이 DB들의 기하 처리기는 NULL을 값이 없는 `DBGeometry`로 준다. SQLite 처리기만 그것을 NULL로 보지 않고 드라이버에 넘겼다. `NaN`은 SQLite에 없는 수라서 드라이버가 오류 없이 NULL을 저장한다.
- NULL은 어느 열에서나 NULL이다.
- `NaN`은 글자 열, 날짜 열, 형식 없는 열, `BLOB` 열에 글 `NaN`으로 저장한다. SQLite의 날짜 열에는 글이 들어간다. 수와 참거짓 열에는 거절한다.
  - 전송과 가져오기는 묶기 전에 열에 물어 행과 열을 말한다(`DBSLimitedDecimal.isStoredAsAnother`). 그리드와 Agent는 묶는 자리에서 거절한다(`SQLiteValueHandler.checkNaN`).
- 무한대는 SQLite에 있는 수라서 전처럼 저장한다. 글자 열에서는 `Inf`, `-Inf`가 된다.
- SQLite의 `REAL` 열에 글로 든 `nan`은 `NaN`으로 읽는다. 그래서 다른 SQLite의 수 열로 옮기면 거절한다.
- 다른 대상(PostgreSQL, SQL Server, MySQL, MariaDB, Oracle)과 파일 내보내기에는 같은 문제가 없다.
- 이미 잘못 저장된 행은 앱이 고치지 않는다. 기하는 글 `com.seizia.chromite.model.gis.DBGeometry@`로 시작하는 값을 찾으면 되고, NULL이 된 `NaN`은 원본에서 `NaN`인 행의 키로 찾아야 한다.

## SQLite가 담지 못하는 수 (2026-12-30, 작업 1360)

- 증상(26.6.0까지): 다른 DB의 30자리 정수나 2^64 근처의 정수를 `NUMERIC`, `DECIMAL`로 선언한 열에 넣으면 가까운 실수가 저장되었다. 작업은 "성공"으로 끝났다. 원본 형식의 정밀도를 모르는 새 열과 정수 열만
  거절했다.
- 원인: SQLite의 수 열에는 64비트 정수와 실수만 있다. 그보다 긴 수는 오류 없이 실수가 된다. 열의 검사(`SQLiteTableColumn.checkWrittenValue`)는 이름에 INT가 든 열만 보았다.
- 규칙: 새 테이블에 쓰던 규칙을 이미 있는 열에도 쓴다(`DBStructUtils.isNumberKept`). 정수 부분의 자리가 하나라도 바뀌면 거절한다. 소수는 유효 숫자 15자리가 남으면 전처럼 저장한다.
  - SQLite는 선언한 자릿수를 지키지 않으므로 보지 않는다. `DECIMAL(10,2)`에 12.345를 넣으면 12.345다.
  - 어느 열이 글을 수로 바꾸는지는 SQLite의 규칙으로 정한다(`getStorageAffinity`). `BOOLEAN`, `DATE`, `MONEY`, `ANY`로 선언한 열도 그렇다. STRICT 테이블의 `ANY`는 아니다.
  - 수로 읽히는 글도 같다. 글자 열의 숫자 30자리를 수 열로 옮기거나 그리드와 CSV로 넣을 때다.
  - 전송과 가져오기는 행과 열을 말하고, 행을 건너뛰는 선택은 다른 거절과 같다. 그리드는 열을 말한다.
- 그대로인 것: `REAL`, `FLOAT`, `DOUBLE` 열에는 전처럼 가까운 실수가 들어간다. 형식이 실수라고 말하기 때문이다. 글자 열과 형식 없는 열에는 모든 자리가 글로 남는다.
- 새 열의 기본 형식은 `NUMERIC` 그대로다(위 "열다섯 자리가 넘는 십진수"). 거절되면 매핑에서 `TEXT`를 고른다.
- 2^63(9223372036854775808)은 실수로 정확하지만 `NUMERIC` 열에서 거절한다. Agent와 새 테이블의 규칙이 그렇다. 이름에 INT가 든 열은 실수가 같은 수이면 받는다.
- 다른 DB의 `numeric`은 `BLOB` 열에 숫자 글로 들어간다([sqlite-untyped-columns.md](sqlite-untyped-columns.md) "남은 것").

## SQLite의 정수 열 (2027-01-02, 작업 1402)

다른 쪽 방향이다. SQLite의 열을 다른 DB의 새 열로 만들 때의 규칙이다.

- 증상(26.6.0까지): `BIGINT`, `SMALLINT`, `TINYINT`, `MEDIUMINT`, `UNSIGNED BIG INT`로 선언한 열이 새 PostgreSQL 테이블에서 `double precision`, 새 Oracle 테이블에서 `DOUBLE PRECISION`이 되었다. 데이터
  옮기기는 9007199254740993을 말없이 바꿔 저장했다(PostgreSQL 9007199254740992, Oracle 9007199000000000). MySQL·MariaDB의 `DECIMAL(65,30)`과 SQL Server의 `decimal(38,18)`에서는 값이 맞았다.
- 원인: `SQLiteDataSource.getLocalDataType`이 `INT`로 시작하는 이름만 정수로 보고, 이름 가운데에 INT가 든 형식은 `NUMERIC`으로 보았다.
- 규칙: 이름이 정수 형식이면 64비트 정수다(`SQLiteTableColumn.isIntegerType`). 새 열은 `INT`로 선언한 열과 같다: `bigint`, Oracle `INTEGER`. 값의 검사(작업 952)와 같은 판정이다. SQLite의 규칙으로는 `POINT`도 정수이지만 값이
  글자이므로 넣지 않는다.
- 정수 열에 든 소수(SQLite는 `BIGINT` 열에도 1.5를 저장한다)는 `INT` 열처럼 거절하고 알린다. 전에는 실수 열에 들어갔다. 필요하면 매핑에서 형식을 고른다.
- 이미 있는 대상의 `double precision` 열은 스키마 비교에서 차이로 나온다.
- SQLite에 쓰는 것은 그대로다. SQLite의 값 처리기는 열의 형식과 상관없이 값을 보낸다.
- Agent의 `copyTable`은 값으로 형식을 정해서 전부터 `bigint`다.

## 이름에 INT가 든 글자 열 (2027-01-02, 작업 1408)

이것도 SQLite의 열을 다른 DB의 새 열로 만들 때의 규칙이다.

- 증상(26.6.0까지): `POINT`와 `MULTIPOINT`로 선언한 열이 새 MySQL·MariaDB 테이블에서 `decimal(65,30)`, 새 H2 테이블에서 `DECFLOAT`이 되어 모든 행이 거절되었다. 다른 기하 이름(`LINESTRING`, `GEOMETRY` 등)은 글 열이 되어 옮겨졌다.
- 원인: SQLite는 이름에 INT가 든 형식을 모두 정수로 보고(`POINT`에도 INT가 있다), `SQLiteDataSource.getLocalDataType`이 그 규칙으로 열의 종류를 정했다. SQLite 안에서는 글도 그대로 저장되어 해가 없지만, 다른 DB의 수 열은 글을 받지 않는다.
- 같은 원인이던 이름. 대상이 어느 DB이든 모든 행이 거절되었다.

| 선언한 형식 | 전에 만든 열 | 지금 |
|---|---|---|
| `POINT`, `MULTIPOINT` | MySQL·MariaDB `decimal(65,30)`, H2 `DECFLOAT`. PostgreSQL, SQL Server, Oracle은 기하의 규칙이 먼저라 맞았다 | 글 열. PostgreSQL, SQL Server, Oracle은 그대로 |
| `POINTZ`, `POINT Z`, `POINTZM`, `MULTIPOINTZ` | 십진수나 실수 열 | 글 열 |
| `INT[]`, `BIGINT[3]`, `INT ARRAY`, `NUMERIC[]`, `REAL[]`, `BOOLEAN[]` | 정수, 십진수, 실수 열 | 글 열 |
| `INT4RANGE`, `INT8MULTIRANGE` | `bigint` | 글 열 |
| `PRINT`, `HINT`, `INTERNAL`처럼 낱말의 일부가 INT인 이름 | 십진수나 `bigint` | 글 열 |

- 규칙: INT가 낱말로 있을 때만 수다. 앞에 글자가 없거나 크기나 부호를 말하는 낱말이 있고, 뒤에 부호 말고는 글자가 없어야 한다. `INT64`, `INT_ID`, `INT UNSIGNED`와 아래 이름은 전과 같은 수 열이다. 이름이 `[]`, `[3]`, `ARRAY`로 끝나거나
  `ARRAY`로 시작하면 배열이므로 글이다.

| 낱말 | 그런 정수 형식을 가진 DB |
|---|---|
| `TINY`, `SMALL`, `MEDIUM`, `BIG`, `SHORT`, `LONG` | 여러 DB |
| `MIDDLE` | MySQL(`MEDIUMINT`의 다른 이름) |
| `BYTE` | Teradata, Netezza, Snowflake |
| `LARGE` | Doris, StarRocks |
| `HUGE`, `VAR` | DuckDB. `VARINT`는 Cassandra에도 있다 |
| 앞의 `U` | ClickHouse, DuckDB(`UINT64`, `UBIGINT`, `UHUGEINT`) |
| 앞이나 뒤에 붙여 쓴 `SIGNED`, `UNSIGNED` | 없음. `BIGINTUNSIGNED`처럼 붙여 쓴 선언 |

- `INTERVAL` 열은 전부터 100자의 글 열이었고 그대로다. 종류가 글로 바뀌어 Oracle의 간격 길이(13자나 29자)를 받게 되므로 `DBStructUtils.getForeignTextLength`가 그 길이는 Oracle의 형식 이름(`INTERVAL … TO …`, `INTERVALDS`, `INTERVALYM`)에만 준다.
- 모르는 이름을 글로 보는 까닭은 글 열이 어떤 값도 거절하지 않기 때문이다. 수 열은 글이 한 행만 있어도 전송을 멈춘다. `ENUM`처럼 INT가 없는 모르는 이름은 전부터 글이었다.
- 달라지는 점: 이름이 낱말이 아닌 INT로 된 열(`POINT`, `INTID`)에 수를 담고 있었다면 새 열은 글 열이고 값은 그 수의 글이다. 수 열이 필요하면 매핑에서 고른다.
- 정수 배열로 선언한 SQLite 열(`INT[]`)에 `{1,2}`를 넣는 것도 거절하지 않는다. 정수 열의 값 검사(작업 952)가 이 열을 정수 열로 보았다.
- 그대로인 것: `BOOLEAN` 열의 글 `'true'`와 `'yes'`는 전처럼 거절된다. SQLite의 `BOOLEAN`에는 보통 0과 1이 들어 있고, 그 값은 옮겨진다. `REAL`, `FLOA`, `DOUB`로 시작하는 이름은 전처럼 실수다.

## Agent의 copyTable

- SQLite 사이의 새 테이블은 원본에 선언된 형식을 그대로 쓴다. 전에는 형식 없는 열이 첫 행의 값의 형식이 되었다. STRICT 테이블의 `ANY`는 형식 없는 열로 만든다([sqlite-untyped-columns.md](sqlite-untyped-columns.md)).
- Oracle `BINARY_FLOAT`과 `BINARY_DOUBLE`은 실수 열이 된다. 전에는 글 열이었다. SQLite가 아닌 대상도 같다.

## 확인

- PostgreSQL 44개, SQL Server 25개, MySQL 24개, MariaDB 27개, Oracle 24개 형식을 실제로 옮겨 `typeof`와 값을 읽었다. 글을 받는 형식에는 `'007'`, `'1.50'`, `'1e3'`을 넣었다.
- 같은 값을 만든 테이블에 다시 보내도 같다. 매핑이 보이는 형식, DDL 탭의 문장, 만든 테이블이 서로 같다(MySQL `INT UNSIGNED`은 대소문자만 다르다).
- 매핑에서 `TEXT`나 `VARCHAR(50)`을 고른 십진수는 38자리와 소수점 아래 0까지 그대로다. enum에 `NUMERIC`을 고르면 고른 대로 만들고 `'007'`은 7이 된다.
- 빈칸이 든 긴 글(CLOB 12,000자, `json`·`xml`·`nvarchar(max)` 36,000자)이 그대로다.
- 확인하지 못한 것: LibSQL과 Cloudflare D1(같은 방언을 쓴다).
- 작업 903: MySQL(MariaDB 드라이버와 Connector/J 8.2), MariaDB, SQL Server, PostgreSQL, Oracle, H2의 형식 50여 개를 테이블과 쿼리 결과로 옮겨 만든 열과 `typeof`, 값을 전과 비교했다. 바뀐 값은 기하뿐이다. 스키마
  비교로 만든 테이블은 다시 비교하면 차이가 없다. MySQL의 기하와 PostgreSQL의 `uuid`·`inet`·범위는 SQLite에서 새 테이블로 되돌려 보내도 글이 같다. PostGIS와 H2GIS는 서버가 없어 확인하지 못했다.

## 남은 것

- **달라지는 점**: 새 기하 열은 결과 그리드에서 다른 기하 열처럼 읽기 전용이다. 전에는 `POINT` 등이 글자 열이라 글로 고칠 수 있었다. 글로 두려면 매핑에서 `TEXT`를 고른다(SRID는 `SRID=4326;`처럼 글 앞에 적힌다).
- 전에 만든 테이블은 바뀌지 않는다. 스키마 비교는 `TEXT | VARCHAR(100)`처럼 다르다고 보인다.
- H2 `JSON`과 `ROW`의 값은 2026-12-29(작업 909)부터 글로 저장된다. 26.5.1까지 `JSON`은 UTF-8 바이트(blob), `ROW`는 Java 객체 이름이었다([swing-data-transfer.md](swing-data-transfer.md) "H2의 JSON과 ROW").

## 변경 이력

- 2027-01-02 작업 1408(`chromite/task-1408-sqlite-declared-types`): `POINT`, `INT4RANGE`, `INT[]`처럼 이름에 INT가 든 글자 열이 다른 DB에서 글 열이 됨(위 "이름에 INT가 든 글자 열"). `ext.sqlite`의 `SQLiteDataSource`, `SQLiteTableColumn`, `model`의 `DBStructUtils`. 새 회귀 테스트는 쓰지 않았고 기존
  테스트는 전체를 실행했다. 영향받을 수 있는 기능: SQLite·LibSQL·Cloudflare D1을 원본으로 하는 데이터 전송과 스키마 비교, 이 DB들의 그리드에서 그런 열의 정렬과 필터, 정수 배열로 선언한 열에 넣는 값
- 2027-01-02 작업 1402(`chromite/task-1402-sqlite-integers`): `BIGINT` 등의 열이 다른 DB에서 정수 열이 됨(위 "SQLite의 정수 열"). `ext.sqlite`. 회귀 테스트는 실행하지 않았다. 영향받을 수 있는 기능: SQLite·LibSQL·Cloudflare D1을
  원본으로 하는 데이터 전송과 스키마 비교, 이 DB들의 열 속성
- 2026-12-30 작업 1360(`chromite/task-1360-sqlite-numbers`): 수 열이 담지 못하는 수를 이미 있는 열에서도 거절(위 "SQLite가 담지 못하는 수"). `ext.sqlite`·`data.transfer`·`model`. 회귀 테스트는 실행하지 않았다. 영향받을 수
  있는 기능: SQLite·LibSQL·Cloudflare D1로 가는 데이터 전송과 가져오기, 이 DB들의 그리드 저장. 지금까지 끝까지 가던 저장된 작업이 이런 값에서 멈출 수 있다
- 2026-12-30 작업 1354(`chromite/task-1354-sqlite-text`): 값이 없는 기하는 NULL로, `NaN`은 글로 저장하거나 거절(위 "NaN과 값이 없는 기하"). `ext.sqlite`·`data.transfer`·`model`. 회귀 테스트는 실행하지 않았다. 영향받을 수 있는 기능: SQLite·LibSQL·Cloudflare D1로
  가는 데이터 전송과 가져오기, 이 DB들의 그리드 저장, Agent의 `copyTable`·`insertRows`·`updateRows`
- 2026-12-29 작업 903(`chromite/task-903-4-sqlite`): 원본에만 있는 형식은 `TEXT`, `YEAR`는 `INTEGER`, 기하는 `GEOMETRY`. `ext.sqlite`. 회귀 테스트는 실행하지 않았다. 영향받을 수 있는 기능: 다른 DB에서
  SQLite·LibSQL·Cloudflare D1로 새 테이블을 만드는 데이터 전송과 스키마 비교. Agent의 `copyTable`은 자기 표를 써서 그대로다(작업 904)
- 2026-12-28 작업 971(`chromite/task-971-sqlite-affinity`): 처음 만듦. `ext.sqlite`·`data.transfer`·`model.ai.tools`. 회귀 테스트는 실행하지 않았다. 영향받을 수 있는 기능: 다른 DB에서 SQLite·LibSQL·Cloudflare D1로
  보내는 데이터 전송과 스키마 비교, 이 DB들에 저장하는 CLOB·XML, Agent의 `copyTable`
