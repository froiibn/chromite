# Swing 결과에서 SQL 만들기 (고른 행의 SELECT·INSERT·UPDATE·DELETE·MERGE·중복 키 INSERT, 결과를 담을 CREATE TABLE)

## 목적

SWT 결과 뷰어의 "Generate SQL"(고른 행에서 문장 만들기)과 "결과로 DDL 만들기"(`generate.ddl.by.resultSet`)를 Swing 결과 표로 옮긴다.
SWT 대조 B-S41([swt-parity/B-editors.md](swt-parity/B-editors.md))이고, 탐색기의 Generate SQL(C-17, [swing-explorer-object-actions.md](swing-explorer-object-actions.md))은
이미 있었다.

- 고른 행에서: SELECT … WHERE 키 = 값, SELECT … WHERE 키 IN (…), INSERT, UPDATE, DELETE, 그리고 데이터베이스에 있으면 MERGE와 중복 키 INSERT
  (PostgreSQL `ON CONFLICT`, MySQL·MariaDB `ON DUPLICATE KEY UPDATE`·`REPLACE INTO`·`INSERT IGNORE` 등).
- 결과에서: 그 결과의 열을 담을 수 있는 테이블의 CREATE TABLE.
- 만든 문장은 **실행하지 않는다.** 대화상자에서 복사하거나 새 쿼리 창으로 연다.

이 기능은 JDBC로 연결하는 모든 데이터베이스의 결과에서 동작한다. MERGE는 방언이 MERGE가 있다고 알리는 데이터베이스(지금은 SQL Server, Oracle)에서,
중복 키 INSERT는 방언이 데이터 전송용 중복 키 처리 방식을 등록한 데이터베이스(PostgreSQL 계열, MySQL·MariaDB, SQLite, Firebird, Oracle, YashanDB)에서만 보인다.
확인은 PostgreSQL, SQL Server, Oracle, MariaDB에서 했다(아래 "확인").

## 사용법

결과 표에서 행을 고르고 오른쪽 클릭 › **SQL 생성**(영어 UI: Generate SQL). 메뉴는 "다른 형식으로 복사"(Copy As) 바로 아래에 있다.

| 항목 | 만드는 것 | 켜지는 조건 |
|---|---|---|
| SELECT .. WHERE .. = | 행마다 SELECT, 키 열 조건(키가 없으면 모든 열) | 행을 골랐고 결과가 테이블 하나에서 옴 |
| SELECT .. WHERE .. IN | 고른 행 전체를 키 값 IN 목록으로 하나의 SELECT | 위 조건 + 결과에 그 테이블의 완전한 고유 키(가상 키 포함) |
| INSERT | 행마다 INSERT(결과의 모든 열) | 행을 골랐고 결과가 테이블 하나에서 옴 |
| UPDATE | 행마다 UPDATE … SET 키 아닌 열 … WHERE 키 | 위 조건 + 고유 키 |
| 고유 키로 DELETE | 행마다 DELETE … WHERE 키(키가 없으면 모든 열 값) | 행을 골랐고 결과가 테이블 하나에서 옴 |
| MERGE | 행마다 MERGE INTO … USING (그 행 값의 SELECT) ON 키 | 방언이 MERGE를 지원 + 고유 키 |
| 중복 키가 있을 때 INSERT › (방식) | 행마다 방언의 방식으로 INSERT | 방언에 방식이 등록됨 + 행을 골랐고 결과가 테이블 하나에서 옴 |
| 이 결과를 담을 CREATE TABLE | 결과의 열로 된 새 테이블 | 결과에 열이 있음(행 선택과 원본 테이블은 필요 없음) |

조건 가운데 결과가 무엇인지(테이블 하나에서 왔는지, 고유 키가 있는지, 열이 있는지)는 메뉴에 보일지를 정하고, 행을 골랐는지는 켜질지를 정한다
(앱의 오른쪽 클릭 메뉴 규칙, [context-menus.md](context-menus.md) "결과 그리드", 2026-11-16). 그래서 조인·집계 결과에는 CREATE TABLE만,
키 없는 테이블의 결과에는 키가 필요 없는 문장과 CREATE TABLE만 보인다. 꺼진 항목은 도구 설명에 이유("행을 하나 이상 고르세요")를 쓴다.
연결이 끊긴 결과는 메뉴 전체가 꺼진다.

행을 쓰는 문장은 결과의 테이블이 그 행을 받는다고 모델이 말할 때만 보인다(2026-11-22, 앱 변경 #157, `ResultSetGenerateSql.acceptsWrite`):
INSERT·중복 키 INSERT는 `FEATURE_DATA_INSERT`, UPDATE는 `FEATURE_DATA_UPDATE`, 고유 키로 DELETE는 `FEATURE_DATA_DELETE`, MERGE는 넣기와 바꾸기 둘 다.
Altibase 계열 큐는 넣기·바꾸기를 받지 않으므로(서버 201248, 200753 / 201854) 큐 결과에는 SELECT 둘, 고유 키로 DELETE, CREATE TABLE만 보인다
([altibase.md](altibase.md) "큐에 맞지 않는 데이터 명령"). 데이터 기능을 줄이는 모델이 큐뿐이라 다른 테이블의 결과는 전과 같다.

결과 대화상자(제목 "SQL 생성 - 항목")는 머리글(무엇에서 몇 행으로 만들었는지, "아무것도 실행하지 않았습니다"), SQL 글 상자(읽기 전용),
**복사 / 쿼리 창에서 열기 / 닫기**만 있다. 닫기가 기본 단추다. 쿼리 창에서 열기는 그 연결의 새 쿼리 창에 글만 넣는다(실행하지 않음).

## 구조

| 위치 | 새/변경 | 역할 |
|---|---|---|
| `ui.swing` `ResultSetGenerateSql` | 새 | 메뉴 채우기, 고른 행의 값으로 모델 생성기 실행, CREATE TABLE 만들기, 결과 대화상자·쿼리 창 열기 |
| `ui.swing` `ResultSetViewerPanel` | 변경 | 오른쪽 클릭 메뉴에 "SQL 생성"(Copy As 다음), `GenerateSqlSource`(열, 고른 행, 칸 값) |
| `ui.swing` `ResultSetCellContent` | 변경 | `toStatementValue`: LOB 칸을 문장 값(남긴 값 객체, 또는 받은 바이트·글자의 값 객체)으로 |
| `ui.swing` `ScriptPreviewDialog` | 변경 | `showGenerated`: 호출자가 정한 머리글, 실행 단추 없음 |
| `ui.swing` `ResultSetGrid.Host`, `QueryResultsView.Listener`, `SqlEditorPanel.Host` | 변경 | `openScript`: 결과가 만든 문장을 메인 창이 새 쿼리 창에 엶(실행하지 않음) |
| `ui.swing` `internal/GridSqlMessages` (+ `.properties`, `_ko.properties`) | 새 | 화면 문구(영어·한국어) |
| `model.sql` `SQLGeneratorMergeFromData` | 새 | 행마다 MERGE |
| `model.sql` `SQLGeneratorInsertReplaceFromData` | 새 | 방언의 중복 키 처리 방식(`DBDInsertReplaceMethod`)으로 INSERT |
| `model.sql` `SQLGeneratorResultSet` | 변경 | `isUniqueKeyRequired`, 결과 중 테이블 열만 고르는 `getTableColumns` |
| `model.sql` `SQLGeneratorUpdateFromData`, `SQLGeneratorSelectManyFromData` | 변경 | 고유 키가 꼭 필요하다고 알림. UPDATE의 SET에서 자동 생성 열(IDENTITY)을 뺌 |
| `model.sql` `SQLGeneratorDeleteFromData` | 변경 | 키 없는 결과에서 나던 `UnsupportedOperationException` 고침 |
| `model.sql` `plugin.xml`, `OSGI-INF/l10n/bundle*.properties`, `MANIFEST.MF` | 변경 | "DELETE by Unique Key" 레이블 번역 키, `generator.resultset` 패키지 내보내기 |
| `model` `SQLDialect` | 변경 | `supportsMergeStatement`(기본 false), `supportsTypeConstructor`(기본 false) |
| `ext.mssql` `SQLServerDialectMssql`, `ext.oracle` `OracleSQLDialect` | 변경 | MERGE 지원 알림. Oracle은 형식 생성자도 알림 |
| `model` `SQLUtils` | 변경 | `convertValueToSQL`: 생성자가 있는 방언에서 객체·컬렉션 값을 `스키마.형식(…)`로(아래 "구조체 값") |
| `ext.postgresql` `PostgreDialect` | 변경 | 정밀도 없는 numeric(정밀도 131089로 보고됨)에 새 열의 정밀도를 붙이지 않음 |
| `model` `DBExecUtils`, `model.sql` 행·테이블 생성기, `ext.postgresql` `SQLGeneratorInsertOnConflict`·`SQLGeneratorUpdateFrom`, `data.transfer` `DataExporterSQL` | 변경(2026-12-19) | 데이터베이스가 늘 값을 만드는 열을 INSERT·SET에 쓰지 않음(아래 "데이터베이스가 만드는 열") |

확장점: 고른 행의 생성기는 `com.seizia.chromite.sqlGenerator`에 결과용(`SQLGeneratorResultSet`의 하위 클래스)으로 등록된 것을 순서대로 쓴다.
중복 키 INSERT는 방언의 `insertMethods`(확장점 `com.seizia.chromite.sqlInsertMethod`)를 쓴다.

## 설계 결정과 이유

- **모델 생성기를 그대로 쓴다.** SWT와 같은 생성기(`SQLGeneratorSelectFromData` 등)에 SWT 결과 모델 대신 고른 행만 담은
  `DBDResultSetDataProvider`(`RowsProvider`)를 넘긴다. 값은 결과 뷰어가 가진 칸 값이다. 편집할 수 있는 결과는 저장하지 않은 변경을 포함한 지금 값이다
  (SWT 결과 모델과 같음, Copy As와도 같음). 쿼리를 다시 실행하지 않는다.
- **LOB 칸.** 수신기는 LOB 값 객체를 놓아 주고 내용만 남긴다. 문장을 만들 때 남긴 값 객체(메모리에 없는 LOB) 또는 받은 바이트·글자로 만든
  `JDBCContentBytes`·`JDBCContentChars`를 넘겨서, 모델이 방언의 이진 리터럴(PostgreSQL `decode('…','hex')`, SQL Server `0x…`)이나 문자열로 쓰게 했다.
- **키가 필요한 문장은 끈다.** SWT UPDATE는 키가 없으면 WHERE 없이 테이블 전체를 바꾸는 문장을, SELECT … IN은 `WHERE  IN (…)`을 만들었다.
  UPDATE는 자동 생성 열(SQL Server IDENTITY)을 SET에 넣지 않는다: 그 열은 바꿀 수 없고(SQL Server가 문장을 거부) 지금 값을 다시 넣는 것뿐이다.
  생성기가 `isUniqueKeyRequired`로 알리고 메뉴가 끈다. DELETE와 SELECT … =는 SWT처럼 키가 없으면 모든 열 값으로 찾는다.
  키는 결과의 첫 행 식별자가 완전할 때만 쓴다(일부 키 열만 있는 결과는 다른 행까지 맞을 수 있음).
- **MERGE는 방언이 알린다.** 키워드 목록은 모든 방언에 MERGE를 넣어서 근거가 되지 못한다. `SQLDialect.supportsMergeStatement`를 두고
  SQL Server와 Oracle만 켰다. PostgreSQL 15의 MERGE는 켜지 않았다: 버전마다 다르고, PostgreSQL의 upsert는 `ON CONFLICT`(중복 키 INSERT)로 이미 만든다.
  탐색기 "SQL 생성"의 MERGE 틀은 이 표시가 아니라 방언 확장의 "MERGE 없음" 속성(`mergeStatement=false`, MySQL·MariaDB·SQLite)으로 가린다
  ([swing-explorer-object-actions.md](swing-explorer-object-actions.md) "MERGE가 없는 DB의 MERGE 메뉴").
- **MERGE의 원본은 그 행 값의 SELECT다.** `USING (SELECT 1 AS id, 'a' AS name [FROM DUAL]) src`. `VALUES` 행 생성자보다 여러 DB에서 통하고,
  이중 테이블이 필요한 방언은 `getDualTableName`으로 붙인다. 테이블 별칭에 AS를 쓰지 않는다(Oracle). ON의 키 열은 UPDATE SET에서 뺀다(Oracle ORA-38104).
  자동 생성 열(SQL Server IDENTITY 등)은 UPDATE·INSERT에서 뺀다. 열은 결과 중 그 테이블의 열만 쓴다(식 열은 테이블에 없음).
- **중복 키 INSERT는 데이터 전송과 같은 방식 확장을 쓴다.** 방식의 앞·뒤 절이 데이터 전송이 실행하는 문장과 같아서 데이터베이스마다 코드를 두지 않았다.
  방식이 판단할 키를 못 찾아 일반 INSERT가 되는 경우(PostgreSQL ON CONFLICT DO UPDATE에 기본 키·고유 인덱스가 없음)는 오류로 알린다.
  PostgreSQL `ON CONFLICT … DO UPDATE SET`의 갱신 절은 열마다 `열=EXCLUDED.열`이다(아래 "한 열의 ON CONFLICT DO UPDATE").
- **CREATE TABLE은 데이터 전송의 대상 테이블 DDL을 쓴다.** 테이블 복사 미리 보기와 같은 `DatabaseCopyMappings.generateTableDdl`
  (`DatabaseTransferUtils.generateTargetTableDDL`, 열 형식 매핑과 방언의 열 관리자)로 만든다. 데이터 전송은 쿼리 결과의 열을 쿼리를 다시 실행해 읽으므로,
  결과의 열 메타데이터를 그대로 돌려주는 데이터 컨테이너(`ResultColumns`, 로컬 문장·결과 집합)를 원본으로 넘겼다. SWT도 결과 모델을 감싼 컨테이너를 썼다.
  - 테이블은 쿼리 창의 기본 스키마(없으면 기본 데이터베이스, 그것도 없으면 테이블을 담는 연결 자체)에 만든다. 정규화되지 않은 CREATE TABLE이 갈 곳과 같다.
  - 이름은 결과의 원본 테이블 이름(조인이면 첫 테이블, 없으면 `new_table`)이고, 그 스키마에 같은 이름이 있으면 `_1`, `_2` …를 붙인다. 그대로 실행해도 실패하지 않게 하려는 것이다.
  - 기본 키는 넣지 않는다(쿼리 결과에는 테이블의 키 정의가 없음, SWT와 같음).
- **결과 대화상자.** 기존 스크립트 미리 보기 대화상자를 실행 단추 없이 쓴다. 머리글에 "아무것도 실행하지 않았습니다"를 쓴다.
  쿼리 창이 아닌 곳(앞으로 생길 다른 결과 표)에서는 "쿼리 창에서 열기"를 숨기도록 `ResultSetGrid.Host.canOpenScript`를 두었다.
- **생성 옵션은 Options &gt; Editor &gt; Generate SQL이다**(2026-12-15, 앱 변경 412). SWT는 생성 대화상자에서 물었지만 Swing의 행 문장은 대화상자 없이
  미리 보기로 나오므로, 그 흐름을 두고 설정을 생성기에 넣는다(`SqlGeneratorOptions.apply`, 탐색기 Generate SQL과 같은 설정). 행 문장이 읽는 것은
  정규화된 이름, 간결한 SQL, 자동 생성 열 빼기(INSERT), 사용자 날짜·시간 형식이다. 기본값은 생성기 기본값(정규화된 이름 켬, 나머지 끔)이라
  설정을 건드리지 않으면 전과 같다. 결과를 담을 CREATE TABLE은 생성기가 아니라 데이터 전송의 DDL이라 이 설정을 읽지 않는다.

## 구조체 값 (2026-12-16, 결함 425)

데이터로 만든 문장의 값은 모두 `SQLUtils.convertValueToSQL` 하나로 만든다. 이 변환을 쓰는 곳은 결과의 SQL 생성(INSERT, UPDATE, DELETE·SELECT의
WHERE, MERGE, 중복 키 INSERT), 데이터 전송의 SQL 내보내기, 저장할 변경의 스크립트(저장 미리 보기, 여러 행 INSERT의 바인딩 없는 문장)다.
값 글자는 값 처리기의 NATIVE 글자인데, 일반 JDBC 구조체 처리기의 NATIVE 글자는 `[Seoul, 04524]`, 배열 처리기는 `{'a','b'}`다.
그래서 Oracle 객체·VARRAY 값이 그 글자 그대로 들어가 문장이 실행되지 않았다(`ORA-00936 missing expression`).

- **Oracle은 형식 생성자로 쓴다.** 방언이 `SQLDialect.supportsTypeConstructor`를 켜면(지금은 Oracle만) 객체는 `스키마.형식(속성, …)`,
  컬렉션은 `스키마.형식(원소, …)`가 된다. 속성·원소마다 같은 변환을 다시 하므로 문자열은 따옴표(`'St. John''s'`), 날짜는 방언의 리터럴
  (`TIMESTAMP '…'`), NULL 속성은 `NULL`, 안의 객체는 다시 생성자다. 형식 이름은 카탈로그 형식의 정규화된 이름(`SYSTEM.CHR_T`)이다.
  - 객체는 값이 가진 형식, 컬렉션은 열의 형식을 쓴다(컬렉션 값은 원소 형식만 안다). 테이블 속성이 없는 열(SQL 내보내기가 다시 읽은 결과)은
    열 형식 이름으로 카탈로그에서 찾는다. 값을 읽을 때 같은 이름으로 이미 찾았으므로 캐시에 있다.
  - NULL 객체는 `NULL`이고, 읽어 온 값의 속성이 모두 NULL이면 `형식(NULL, NULL)`이다(둘은 다른 값, [swing-value-editors.md](swing-value-editors.md)
    "NULL 구조체는 NULL이다"). 빈 VARRAY는 `형식()`이다.
- **처리기의 NATIVE 글자는 바꾸지 않았다.** 그 글자를 생성자로 바꾸면 고칠 곳이 한 곳이지만, 일반 배열·구조체 처리기의 NATIVE 글자
  (`JDBCCollection.makeArrayString`, `JDBCComposite.getStringRepresentation`)는 생성자를 켜지 않은 방언에도 쓰인다. 그래서 방언을 묻는 변환에 따로 두었다.
  그리드 글자는 NATIVE 글자가 아니다(원소의 편집 글자, [swing-value-editors.md](swing-value-editors.md) "배열·구조체").
- **방언이 켠다.** 일반 JDBC 구조체를 쓰는 다른 DB(ClickHouse, DuckDB 등)는 생성자 문법이 다르거나 없어서 확인하지 않고 켜지 않았다.
- **생성자로 쓸 수 없는 값은 주석이 된다.** 카탈로그가 이름을 모르는 형식의 값(형식을 찾지 못하고 읽은 구조체)은 `/* 형식 value without SQL form:
  표시 글자 */`가 된다. 정의를 만들 수 없는 객체의 DDL(`-- … not available`)처럼, 값처럼 보이는 글자를 쓰지 않고 그 자리에서 문장이 실패하게 했다.
- **PostgreSQL은 그대로다.** 복합 형식은 따옴표 친 복합 리터럴(`'(Seoul,04524,…)'`, 안의 복합은 `"(37.5,127)"`), 배열은 `'{a,"b c"}'`로 이미
  쓰고, INSERT·UPDATE·WHERE에서 서버가 열 형식으로 바꿔 읽는다. `ROW(…)::형식`은 형식 이름과 안의 형식마다 캐스트가 필요해 더 얻는 것이 없다.

확인(Oracle 26ai Free, PostgreSQL 17, 시험 형식·테이블 `chr_425*`는 끝난 뒤 지움):

- Oracle: 객체(날짜·소수 속성), NULL 객체, 속성이 모두 NULL인 객체, 작은따옴표 문자열, 안의 객체(NULL 속성 포함), VARRAY(NULL·따옴표 원소, 빈 배열)의
  INSERT·UPDATE를 수동 커밋 창에서 실행하고 명시적으로 커밋한 뒤 두 번째 연결에서 원본 표와 비교해 같았다(`IS NULL` 판단 포함).
  SQL 내보내기 파일도 실행해 같았다. 저장 미리 보기 스크립트(복제한 행의 INSERT)에도 생성자가 나오고 실행된다. 그리드 글자는 고치기 전과 같다.
- PostgreSQL: 만든 문장·내보내기 글자가 고치기 전과 한 글자도 다르지 않다.

## 결과 칸의 SQL 값 (2026-12-17, 결함 431)

결과 표의 "다른 형식으로 복사 › SQL INSERT"와 "SQL IN 목록"은 숫자·참거짓·날짜 밖의 값을 표시 글자의 문자열로 썼다. 표시 글자는 구조체·배열·이진·XML
값의 리터럴이 아니어서 Oracle 객체·VARRAY는 `'[St. John''s, …]'`(`ORA-00932`), 이진 값은 깨진 글자, LOB은 `'[BLOB]'`·`'[XML]'`이 값으로
들어갔다. 이제 복사도 SQL 생성과 같은 값을 같은 변환으로 쓴다.

- **값은 칸의 문장 값이다.** 복사는 SQL 생성이 읽는 칸 값(편집 모델의 저장하지 않은 값, 결과의 칸 값)을 `SQLUtils.convertValueToSQL`로 쓴다
  (`ResultSetCopyFormats.StatementValues`, `ResultSetViewerPanel.getCopyStatementValue`). IN 목록은 조건용 변환(`inCondition`)이다.
  NULL 칸은 `NULL`, 문장 값이 없는 칸(읽지 못한 값)은 전처럼 표시 글자의 문자열이다.
- **복사는 DB를 읽지 않는다.** 쿼리를 다시 실행하거나 사용자의 세션으로 문장을 보내지 않는다. LOB·이진 칸은 이미 읽은 글자·바이트(드라이버가 준
  값, 모델의 메모리, 값 패널이 읽은 내용)나 칸 전체를 보이는 글자로 값을 만든다(`ResultSetCellContent.toCopyValue`). DB만 가진 LOB(읽지 않은
  Oracle BLOB, 앞부분만 읽은 큰 LOB)는 `/* 형식 value not read: [BLOB] */` 주석이 되어 자리 표시를 값처럼 넣지 않고 그 자리에서 문장이 실패한다.
  주석에 드는 데이터의 글은 `/*`와 `*/`를 벌리고 줄바꿈을 빈칸으로 바꾼다(`UnreadValue.toSQLComment`, [swing-data-transfer.md](swing-data-transfer.md) "읽지 않은 값").
  SQL 생성은 백그라운드 작업에서 그런 LOB도 읽는다(전과 같음).
- **읽기 전용 결과도 배열 값을 남긴다.** 수신기는 배열·VARRAY·중첩 테이블 값을 편집할 수 있는 결과의 편집 모델에만 남겨, 키 없는 테이블의 결과에서는
  SQL 생성이 그 칸을 `NULL`로 썼다(데이터 손실). 구조체처럼 칸 값에도 남긴다. 편집할 수 있는 결과가 이미 같은 값을 가지므로 새로 드는 메모리는
  읽기 전용 결과의 배열 값만큼이다(아래 확인의 측정). 정렬은 전처럼 표시 문자열로 하고(`getSortValue`), 필터 메뉴는 전처럼 배열 값을 쓰지 않는다.
  값 패널과 가져온 행 내보내기는 편집할 수 있는 결과와 같이 배열 값을 받는다.
- **변환이 리터럴로 만들지 않던 값을 고쳤다**(SQL 생성·SQL 내보내기·저장 미리 보기에도 해당):
  - 드라이버가 글자로 준 다른 종류 열의 값(PostgreSQL money·varbit, MariaDB inet6)은 처리기가 리터럴로 만들지
    않으면(MySQL bit 처리기는 `b'…'`로 만든다) 문자열 리터럴로 쓴다. 숫자 열의 숫자 글자는 그대로다. 전에는 `$12.34`, `101`, `2001:db8::1`, `v`가
    그대로 들어가 실행되지 않거나 다른 값이 되었고, 빈 varbit은 값 자리가 비었다. PostgreSQL varbit는 숫자 종류의 열이라 숫자 글자(`101`)가
    정수로 들어가므로 방언이 bit처럼 따옴표를 붙인다(`PostgreDialect.escapeScriptValue`). SQL Server sql_variant의 값은 형식을 지키는 리터럴이다
    ([swing-data-transfer.md](swing-data-transfer.md) "sql_variant의 값", 작업 1259).
  - MySQL·MariaDB의 빈 이진 값은 `X''`이다(`MySQLDialect.getNativeBinaryFormatter`). 일반 형식의 `0x`는 리터럴이 아니라 1054(알 수 없는 열)였다.
  - Float·Double의 원래 형식은 정수 자리가 38자리를 넘으면 지수 표기다(`DBValueFormatting.convertNumberToNativeString`). 1.5E300이 301자리
    글자가 되어 MySQL은 1E65로 넣고 SQL Server는 거절했다(103).
  - 바이트 배열 값(SQL Server geometry)은 방언의 이진 리터럴(`0x…`)이다. 전에는 `0x` 없는 16진수였다.
  - 빈 글자 내용(빈 CLOB·XML)은 `''`이다. 전에는 값 자리가 비어(`, ,`) 문장이 실행되지 않았다.
  - PostgreSQL timetz는 오프셋과 소수 초를 지킨다(`'10:11:12.5+09:00'`, `JDBCDateTimeValueHandler`의 NATIVE 글자). 전에는 `java.sql.Time`으로
    바뀌어 `'10:11:12'`였다. UTC 서쪽 오프셋(`-05:30`)의 값은 오프셋 없이 읽혀 JVM 오프셋으로 보이던 것도 고쳤다(`PostgreDateTimeValueHandler`).
  - PostgreSQL time·timestamp·timestamptz는 소수 초를 다 쓴다(`'23:59:59.5'`, `'2020-05-17 10:11:12.123456'`). 밀리초까지인 값은 전과 같은
    글자(`'… 00:00:00.000'`)다. timestamptz는 오프셋을 붙인다(`'2020-05-17 19:11:12.000001 +0900'`): 드라이버가 timestamp와 같은 형식 번호로 알려
    오프셋 없이 JVM 시간대의 시각으로 썼고, 그 글자는 같은 시간대의 세션에서만 같은 순간이었다. 복합 형식 속성과 배열 요소도 같다
    ([swing-value-editors.md](swing-value-editors.md) "배열·구조체", 결함 434).
  - PostgreSQL 배열 요소에 탭·줄 바꿈이 있으면 빈칸처럼 큰따옴표로 묶는다(서버의 배열 글자와 같음). 전에는 묶지 않아 요소 끝의 탭·줄 바꿈을 서버가
    버렸다(`E'\tlead'` → `lead`, 결함 459, [swing-value-editors.md](swing-value-editors.md) "배열·구조체 안 요소의 글자").
- SQL Server의 문자열은 줄바꿈 앞 역슬래시를 지킨다(작업 857, [model-fixes.md](model-fixes.md) "SQL Server 문자열의 줄 이음").
- 그리드 글자, 정렬, 값으로 필터, 찾기, 일반 복사(Ctrl+C, 머리글 포함 복사, CSV·TSV·Markdown·JSON·XML·HTML·고급 복사)는 바뀌지 않는다.
  예외는 UTC 서쪽 오프셋의 timetz 칸으로, 이제 그 값의 오프셋으로 보인다.

## PostgreSQL의 옛 timestamp (2026-12-27, 작업 935)

`timestamptz`의 SQL 글과 밀리초보다 자세한 `timestamp`의 SQL 글(`PostgreDateTimeValueHandler`)이 옛 값에서 다른 시각이 되었다. bulk load(COPY)는 그 글을 저장하므로 오류 없이 다른 값이
들어갔고, SQL 생성·값으로 필터·저장 미리 보기·배열 요소도 같은 글을 쓴다.

- **원인:** 드라이버의 `Timestamp`는 java.util의 달력(1582년 전은 율리우스력)과 오프셋을 따르는데 글은 java.time으로 만들었다. java.time은 1582년 전도 그레고리력으로 세고, 1900년 전에는
  시간대의 지방 평균시를 쓴다. 또 오프셋의 초를 버렸다: 서울의 1908년 전 오프셋 +08:27:52가 `+0827`이 되어 52초가 밀렸다.
- **고침:** 글을 드라이버와 결과 표가 쓰는 벽시계 시각과 오프셋으로 쓴다. 초가 있는 오프셋만 콜론을 넣어 `+08:27:52`로 쓰고(PostgreSQL은 콜론 없는 초를 읽지 않는다) 나머지는 전과 같은 `+0900`이다.
  배열·복합 형식의 글을 읽을 때도 같은 달력을 쓴다. 전에는 `timestamptz[]`의 1500년 요소가 표에 10일 전으로 보였다.
- **초가 있는 오프셋을 읽지 못하는 서버:** pgjdbc도 값을 넣을 때 서버를 가리지 않고 같은 형태를 보낸다. 읽지 못하는 서버라면 다른 값을 넣지 않고 오류를 낸다. Greenplum과 Redshift에서는
  확인하지 못했다. 1908년 뒤의 서울처럼 오프셋에 초가 없는 값은 전과 같은 글자다.

확인: 1500년부터 2026년까지와 서기 44년의 시각 13개와 무한대 2개를 `timestamp`, `timestamptz`와 그 배열에 넣고, 글마다 서버에서 원래 값과 비교했다. 표는 56개 가운데 틀린 값의 수이고, SQL 글, bulk load, SQL 생성이 모두 같은 수다.

| 앱의 시간대 | 전 | 후 |
|---|---|---|
| Asia/Seoul | 20 | 0 |
| America/New_York | 16 | 0 |
| UTC | 6 | 0 |
| Africa/Monrovia(1972년까지 오프셋에 초가 있음) | 24 | 0 |

- 기본 INSERT와 여러 행 INSERT는 배열만 달라졌고 이제 같다. SQL 파일 내보내기와 되돌리기 스크립트는 서버의 글을 써서 전부터 맞았다. 전에 맞던 글은 한 글자도 바뀌지 않았다.
- **한계:**
  - 시간대가 있는 1582년 전의 값을 Oracle에서 PostgreSQL로 복사하면 달력의 차이만큼 밀린다(서기 44년은 2일, [offset-seconds.md](offset-seconds.md)).
  - Agent의 `copyTable`은 PostgreSQL `timestamptz`를 오프셋 없는 글로 옮겨, 1900년 전의 서울 시각이 32분 밀린다.

## SQLite의 이진 값 (2026-12-28, 작업 990)

SQLite의 이진 값을 SQL 글에 `0x0102`로 썼다. SQLite에서 `0x…`는 이진 값이 아니라 정수다. 내보낸 INSERT를 실행하면 8바이트까지는 오류 없이 정수가 저장되고
(`0x0102030405060708` → 72623859790382856), 9바이트부터와 빈 값(`0x`)은 오류였다. BLOB 조건은 맞는 행을 찾지 못했다.

- **원인:** `SQLiteSQLDialect`가 일반 형식(`BinaryFormatterHexNative`)을 물려받았다.
- **고침:** `SQLiteSQLDialect.getNativeBinaryFormatter`가 `BinaryFormatterHexString`(`x'0102'`, 빈 값은 `x''`)을 준다.
- **같은 글을 쓰는 곳:** SQL 내보내기, SQL 생성, Copy As SQL, 값으로 필터, 리터럴로 넣는 데이터 전송(여러 행 INSERT).
- **함께 바뀌는 글:** 내보내기의 이진 인코딩에서 "네이티브"를 고르면 CSV 등에도 `x'0102'`가 쓰인다. 전에는 `0x0102`였다. 기본값(이진)으로 내보낸 CSV와 JSON, 결과 표의 글은 그대로다.
- **되돌리기 스크립트**는 전부터 `X'…'`를 따로 써서 맞았다. 바꾸지 않았다.

확인: 1, 8, 9, 0바이트와 NULL을 담은 테이블을 앱에서 다루고, 저장된 값을 `typeof`와 `hex`로 읽었다.

| 경로 | 전 | 후 |
|---|---|---|
| 내보낸 SQL 실행 | 9바이트와 빈 값이 있으면 거절, 1·8바이트만 있으면 정수로 저장 | 다섯 행 모두 원본과 같음 |
| 리터럴로 넣는 데이터 전송 | 거절(9바이트) | 다섯 행 모두 원본과 같음 |
| BLOB 칸의 값으로 필터 | 1·8바이트 0행, 9바이트와 빈 값은 조건이 걸리지 않음 | 모두 그 행만 |
| BLOB 키의 `WHERE k=…` | 0행 | 맞는 행 |

기본 전송과 한 행씩 넣는 전송은 값을 바인드하므로 전부터 맞았다. LibSQL과 Cloudflare D1도 이 방언을 쓰지만 확인하지 못했다.

## H2의 이진 값 (2026-12-28, 작업 991)

H2도 `0x01`을 정수로 읽는다. 내보낸 INSERT를 실행하면 `VARBINARY`와 `BLOB` 열에 1바이트 값이 `00000001`(4바이트)로 오류 없이 저장되었다. 9바이트부터와 빈 값은 거절되었고,
이진 키의 `WHERE K=0x0102`는 오류(90110)였다. SQLite와 같은 방법으로 `H2SQLDialect`가 `x'01'`을 쓰게 했다.

확인(H2 2.2.220, 앱에서 1, 8, 9, 0바이트와 NULL): 내보낸 SQL의 실행과 리터럴로 넣는 전송은 저장된 바이트가 원본과 같다. 전에는 1바이트가 달라지거나 거절되었다.
이진 칸의 값으로 필터는 그 행만 찾는다(전에는 조건이 걸리지 않았다). 키 조건은 글을 읽고 `K=x'0102'`가 행을 찾음을 봤다. CSV는 그대로다. H2 1.4, 2.1, 2.4와 H2GIS는 실행하지 않았다.

**확인하지 못한 DB.** 일반 형식 `0x…`를 물려받은 드라이버다. 시험할 서버나 드라이버가 없어 바꾸지 않았다.

- 문서로는 틀린 것으로 보이는 것: ClickHouse(`0x…`는 수, `x'…'`가 이진 글자), DuckDB(`0x` 이진 리터럴이 없음. 2.0부터 `X'…'`가 BLOB이고 그 전에는 글자), Snowflake(문서에 `TO_BINARY('…')`만 있음).
- 문서에서 뚜렷한 답을 찾지 못한 것: Derby, HSQLDB, Vertica.
- 살펴보지 않은 것: Altibase, Athena, BigQuery, Cubrid, Dameng, Databend, Databricks, DB2 i, DB2 z/OS, Denodo, Doris, Exasol, GBase 8s, Greptime, Hive, Manticore, Mimer, Netezza, Ocient, Phoenix,
  Spanner, StarRocks, Teradata, TiDB Lake, Timeplus, 일반(generic) 드라이버.
- SQL Server도 이 형식을 물려받으며 `0x…`가 맞다.

## H2의 기하 값 (2026-12-29, 작업 1196)

SQL 내보내기와 SQL 생성이 H2의 `GEOMETRY` 값을 `POINT (1 2)`로, 따옴표 없이 썼다(26.5.1까지). H2는 함수로 읽고 거절했다(90022). 따옴표만 넣으면 실행되지만 값이 달라진다. 화면의 글에는 Z와 M,
SRID가 없었고, 형식에 SRID가 있는 열(`GEOMETRY(POINT, 4326)`)은 SRID가 없는 값을 거절한다.

- **고침:** `H2SQLDialect.escapeScriptValue`가 기하 값을 H2가 저장하는 형식(SRID, Z, M이 든 WKB)의 이진 값 `x'0020000001000010E6…'`로 쓴다. H2의 `SCRIPT`도 바이트로 쓴다. WKT 글은 좌표를 소수점 아래 16자리에서
  반올림하므로 쓰지 않았다.
- **같은 글을 쓰는 곳:** SQL 내보내기, SQL 생성, Copy As SQL, 리터럴로 넣는 데이터 전송. H2GIS는 이 방언을 쓰고, 따옴표는 있지만 SRID가 없는 글을 썼다. 이제 같은 이진 값이다.
- 결과 표와 CSV, JSON의 글에도 작업 1315부터 Z, M, SRID가 있다([swing-data-transfer.md](swing-data-transfer.md) "H2의 기하 열").

확인(H2 2.2.220): 점, SRID가 있는 다각형, Z, M, ZM, 모음, 빈 점, 소수점 아래 18자리 좌표를 내보내고 실행했다. 저장된 값이 모두 원본과 같다(전에는 모두 거절). H2 1.4, 2.1, 2.4와 H2GIS는 실행하지 않았다.

## H2의 배열 (2026-12-29, 작업 1204)

SQL 내보내기와 SQL 생성이 H2의 배열을 `{1,2}`로 썼다(26.5.1까지). H2에는 그런 글이 없어 거절했다. 이진 요소는 `[1, 2]`처럼 바이트의 수로 쓰였다.

- **고침:** `H2SQLDialect.escapeScriptValue`가 `ARRAY[1, 2]`로 쓴다. 요소는 같은 형식의 열과 같은 규칙으로 쓰고(`SQLUtils.convertValueToSQL`), 배열 안의 배열도 같다.
  빈 배열 `ARRAY[]`과 NULL만 있는 `ARRAY[NULL]`에는 CAST가 필요 없다. H2가 넣는 열의 형식으로 읽는다.
- **NaN과 무한대:** 배열이 아닌 열에도 `NaN`으로 써서 H2가 열 이름으로 읽었다. H2의 `SCRIPT`처럼 `CAST('NaN' AS DOUBLE PRECISION)`으로 쓴다. 따옴표만 넣은 글은 `ARRAY['NaN', 1.5]`에서
  거절된다(22018).
- **이진 요소:** `JDBCCollection`이 드라이버가 준 `byte[]` 요소를 안쪽 배열로 읽었다. 이제 요소 형식이 이진이나 기타 형식(H2 JSON)이면 값 하나다. 수 형식이면 1바이트 정수의 2차원 배열이므로 전과 같다.
  모든 드라이버가 함께 쓰는 코드라 Oracle의 `RAW` 컬렉션도 바뀐다. 전에는 `RAW('31', '32')`라는 글이 되었고, 테이블 복사와 칸 편집의 저장도 실패했다. PostgreSQL은 배열을 글로 읽어 이 코드를 지나지 않는다.
- **길이가 있는 형식의 2차원 배열:** `VARCHAR(20) ARRAY ARRAY`의 안쪽 형식 `VARCHAR(20) ARRAY`를 괄호부터 잘라 `VARCHAR`로 읽었다. 안쪽 배열이 `ar1: ARRAY […]`라는 글자가 되었다. 배열 형식의 이름은 자르지 않는다.
- **같은 글을 쓰는 곳:** SQL 내보내기, SQL 생성, Copy As SQL, 리터럴로 넣는 데이터 전송.
- 결과 표, CSV, JSON은 배열을 전처럼 `{1,2}`로 보인다. 이진 요소만 바이트의 수 `[1, 2]` 대신 그 DB의 이진 리터럴(`{x'0102'}`, Oracle `{'0102'}`)이다. 이진 열처럼 글자로 보이면 볼 수 없는
  바이트를 잃는다.
- **JSON 요소**는 `JSON '{"a":2}'`로 쓴다(작업 1244). 배열의 글도 바뀌었다([swing-value-editors.md](swing-value-editors.md) "H2 배열의 글").
- `ROW` 값은 작업 909부터 `ROW (1, 'a')`로 쓴다([swing-data-transfer.md](swing-data-transfer.md) "H2의 JSON과 ROW").
- **남은 것:** `TIMESTAMP(9)`는 배열이 아닌 열과 같이 밀리초까지만 쓴다.

확인(H2 2.2.220): 빈 배열, NULL, 문자(따옴표, `{a,b}`, 한글), 날짜와 시각, 이진, 기하, UUID, 소수, NaN과 무한대, 참·거짓, JSON, INTERVAL, ENUM, DECFLOAT, CLOB, BLOB, 2·3차원 배열이 든 22행을 내보내고
실행했다. 한 행씩, 여러 행씩, 받은 행의 내보내기 모두 원본과 같다(전에는 배열과 NaN이 있는 행이 모두 거절). H2 1.4, 2.1, 2.4는 실행하지 않았다.
H2의 `VARBINARY ARRAY`와 Oracle의 `RAW` VARRAY는 같은 DB의 테이블 복사와 요소 편집의 저장이 이제 된다(전에는 거절). PostgreSQL `bytea[]`는 결과 표, CSV, SQL, 복사, 편집이 전과 같다.

**확인하지 못한 DB.** 같은 배열 처리(`JDBCArrayValueHandler`)를 쓰고 방언에 배열 리터럴이 없어, 코드로 보면 `{1,2}`를 쓴다. 시험할 서버가 없어 바꾸지 않았다.
Trino, Presto, Athena, Vertica, HSQLDB, DuckDB, SAP HANA(벡터 포함), Databricks, Hive, Spark, BigQuery, Spanner, Phoenix, CrateDB와 배열을 `java.sql.Array`로 주는 그 밖의 일반(generic) 드라이버.
Oracle(생성자), PostgreSQL 계열(`'{1,2}'`), ClickHouse(`[1,2]`)는 자기 형태가 있다.

## MySQL의 기하 값과 좌표 순서 (2026-12-28, 작업 995)

MySQL 8은 WKT 글의 좌표를 좌표계가 정한 순서로 읽는다. 4326을 비롯한 지리 좌표계는 대부분 위도가 먼저다. 앱은 경도를 먼저 쓰므로 위도 37.5, 경도 12인 점을
`ST_GeomFromText('POINT (12 37.5)', 4326)`으로 내보냈고, 이 글을 실행하면 위도 12, 경도 37.5가 오류 없이 저장되었다. 경도가 90을 넘으면(한국은 124~132) 거절되었다(3617).

- **원인:** 서버가 주는 값과 묶어 보내는 값은 좌표계와 상관없이 x(경도), y(위도) 순서인데, 글을 읽는 함수만 순서가 다르다.
- **고침:** MySQL 8부터는 `ST_GeomFromText('POINT (12 37.5)', 4326, 'axis-order=long-lat')`로 쓴다(`MySQLGeometryValueHandler.getValueLiteral`, `MySQLUtils.isAxisOrderSupported`).
  서버의 종류는 드라이버가 아니라 서버로 정한다([mysql-server-kind.md](mysql-server-kind.md)). SRID가 없는 값은 전처럼 SRID 없이 쓴다.
- **좌표계별 결과**(MySQL 8.4에서 `HEX`로 읽음). 세 번째 인수는 어느 좌표계에서나 받으므로 SRID가 있으면 언제나 쓴다.

| SRID | 순서 | 세 번째 인수가 없으면 | 있으면 |
|---|---|---|---|
| 4326, 4737 | 위도가 먼저 | 뒤바뀜 | 맞음 |
| 7035 (경도가 먼저인 지리 좌표계 8개 중 하나) | 경도가 먼저 | 맞음 | 맞음 |
| 3857, 5186 (투영) | x가 먼저로 읽음 | 맞음 | 맞음 |
| 0 | 없음 | 맞음 | 맞음 |
| 표에 없는 번호 | – | 거절(3548) | 거절(3548) |

- **같은 글을 쓰는 곳:** SQL 내보내기, 리터럴로 넣는 데이터 전송, SQL 생성, Copy As SQL. 값으로 필터 메뉴는 기하 값에 항목을 주지 않는다.
- **해당하지 않는 곳:** 기본 전송과 그리드 저장은 바이트를 묶어 보낸다. 되돌리기 스크립트와 데이터 비교는 서버의 `HEX` 값을 `X'…'`로 따로 쓴다(`SQLUndoTableMySQL`, 코드로 확인).
- **내보낸 파일은 원본 제품에서 실행하는 글이다.** MariaDB는 세 번째 인수를 거절한다(1582). 전에는 MySQL 8에서 내보낸 기하가 MariaDB에서 맞게 들어갔다. MariaDB로 옮길 때는 데이터 전송을 쓴다.
- **WKT를 읽는 쪽:** CSV의 글은 x, y 순서로 읽는다. 앱이 내보낸 CSV는 그대로 돌아가지만, MySQL 8의 `ST_AsText`가 준 4326 글은 위도가 먼저라 뒤바뀐다. 바꾸지 않았다.
- **확인:** 위 좌표계의 점과 4326의 `GEOMETRYCOLLECTION`, `POLYGON`, 경도 127인 점을 앱에서 내보내고 실행해 `HEX`가 원본과 같음을 봤다. 리터럴 전송도 같다. MariaDB의 글과 CSV는 전과 같다.
- **확인하지 못한 것:** MySQL 5.7, Aurora MySQL, Percona Server.

## 데이터베이스가 만드는 열 (2026-12-19, 결함 463)

**증상:** SQL 생성(결과 행의 INSERT·UPDATE·MERGE·중복 키 INSERT, 탐색기 테이블의 INSERT·UPDATE·MERGE·INSERT ON CONFLICT·UPDATE FROM)과
SQL 내보내기가 데이터베이스가 늘 값을 만드는 열에 값을 썼다. 그 글을 실행하면 서버가 거절했다: PostgreSQL 428C9(`GENERATED ALWAYS` identity에 값,
생성 열을 SET), Oracle ORA-32795·ORA-54013·ORA-54017(ALWAYS identity, 가상 열), SQL Server 271(계산 열)과 timestamp 열 오류.
결과 그리드 편집에서 같은 열을 읽기 전용으로 만든 결함 460([swing-grid-editing.md](swing-grid-editing.md) "데이터베이스가 만드는 열")이 남긴 것이다.

**원인:** 생성기는 열을 뺄지 자동 생성 표시(`isAutoGenerated`: 결과 열은 JDBC 메타데이터의 자동 증가 표시, 테이블 열은 드라이버 모델)로만 정했다.
이 표시는 값을 받는 열(serial, BY DEFAULT identity, AUTO_INCREMENT)도 덮고, 메타데이터가 표시하지 않는 열(Oracle 가상 열, MySQL·MariaDB 생성 열)은
놓친다. 게다가 INSERT와 SQL 내보내기는 "자동 생성 열 빼기"·"생성된 열 포함" 옵션이 정할 때만 뺐다(기본은 넣음).

**고침:** SQL 생성기가 460의 판단(`DBExecUtils.isGeneratedAlways`)으로 그런 열을 옵션과 상관없이 늘 뺀다. SQL 내보내기는 "생성된 열 포함"이
꺼져 있을 때(기본) 자동 생성 열과 함께 그런 열도 빼고, 켜면 전처럼 모두 쓴다(아래). 결과 열(그 테이블 열이 정함)과 탐색기의
테이블 열을 모두 받는 형태(`isGeneratedAlways(DBSAttributeBase)`)를 모델에 더했다. 무엇이 그런 열인지는 460의 표와 같다(PostgreSQL 생성 열·ALWAYS
identity, MySQL·MariaDB 생성 열, SQL Server 계산 열·rowversion·IDENTITY, Oracle 가상 열·ALWAYS identity).

| 생성기 | 빼는 곳 |
|---|---|
| 결과 INSERT(`SQLGeneratorInsertFromData`), 탐색기 INSERT(`SQLGeneratorInsert`) | 열 목록과 값 |
| 결과 UPDATE(`SQLGeneratorUpdateFromData`), 탐색기 UPDATE(`SQLGeneratorUpdate`), PostgreSQL UPDATE FROM(`SQLGeneratorUpdateFrom`) | SET |
| 결과 MERGE(`SQLGeneratorMergeFromData`), 탐색기 MERGE(`SQLGeneratorMerge`) | UPDATE SET과 INSERT(ON의 키는 그대로 씀) |
| 결과 중복 키 INSERT(`SQLGeneratorInsertReplaceFromData`) | 열 목록과 값, 방식의 갱신 절(`ON CONFLICT … DO UPDATE SET`, `ON DUPLICATE KEY UPDATE`) |
| PostgreSQL INSERT ON CONFLICT(`SQLGeneratorInsertOnConflict`) | DO UPDATE SET(INSERT 열 목록은 전부터 자동 생성 열을 뺌. 결함 475부터 SET도 INSERT 열 목록처럼 자동 생성 열을 모두 뺌, [swing-explorer-object-actions.md](swing-explorer-object-actions.md) "SQL 생성 틀이 실행되도록") |
| SQL 내보내기(`DataExporterSQL`) | 열 목록과 값("생성된 열 포함"이 꺼져 있고 쿼리가 테이블 하나를 읽을 때만, [swing-data-transfer.md](swing-data-transfer.md) "SQL 내보내기가 빼는 열") |

- 다른 열은 전과 같다. 보통 열과 값을 받는 자동 생성 열(serial, BY DEFAULT identity, AUTO_INCREMENT)은 전처럼 쓰고, "자동 생성 열 빼기"
  (Options &gt; Editor &gt; Generate SQL)는 이제 그런 열에만 작용한다.
- SQL 생성은 실행할 글을 만들고 그쪽 옵션은 "빼기"라서 늘 뺀다. 같은 identity 값을 다시 넣는 글(PostgreSQL `OVERRIDING SYSTEM VALUE`,
  SQL Server `SET IDENTITY_INSERT`)은 만들지 않는다.
- SQL 내보내기의 "생성된 열 포함"은 사용자가 그 값을 달라고 고른 것이다(그 값을 넣는 이전 스크립트 등). 여기서 빼면 내보낸 파일에서 ALWAYS identity와
  SQL Server IDENTITY 값이 사라지므로, 켜면 고치기 전과 똑같이 모두 쓴다. 그 파일을 그대로 실행하면 서버가 거절할 수 있다.
  꺼져 있으면(기본) 결과 메타데이터가 자동 생성으로 알리지 않는 Oracle 가상 열까지 빠져 파일이 그대로 실행된다.
- 키가 ALWAYS identity인 테이블의 결과 `ON CONFLICT … DO UPDATE SET`은 키 값 없이 넣으므로 충돌이 나지 않고 새 행이 된다(키 값을 넣으면 서버가 거절).
- Firebird의 생성기(`UPDATE OR INSERT`, `EXECUTE BLOCK`)는 바꾸지 않았다. Firebird 열 모델은 그런 열을 알리지 않는다.

**확인**(PostgreSQL 17, Oracle 26ai Free, SQL Server 2022. 시험 객체는 PostgreSQL 스키마 `chr_463`(`t`: ALWAYS identity 기본 키, BY DEFAULT identity,
보통 열 셋, STORED 생성 열), Oracle `CHR_463_A`(ALWAYS identity, 가상 열)·`CHR_463_B`(BY DEFAULT identity, 가상 열), SQL Server DB `chr_463`
(IDENTITY, 계산 열, PERSISTED 계산 열, rowversion), 끝난 뒤 지우고 카탈로그로 확인). 앱은 한국어 150%, 실행 중인 앱 안의 시험용 에이전트가 메뉴 항목을 눌렀다.
만든 글은 "쿼리 창에서 열기"로 연 쿼리 창에서 그대로 실행했다(탐색기 템플릿의 `SOURCE_TABLE`만 시험 표 이름으로 바꿈).

- 고치기 전: PostgreSQL 결과 INSERT `(id, bd, "name", qty, price, total)`, 중복 키 INSERT 둘, 탐색기 INSERT가 428C9(id), 탐색기 UPDATE·INSERT ON CONFLICT·
  UPDATE FROM이 428C9(total). Oracle 결과 INSERT·INSERT IGNORE ROW INDEX가 ORA-32795(A)·ORA-54013(B), UPDATE·탐색기 UPDATE가 ORA-54017, MERGE가 ORA-54013,
  탐색기 INSERT는 가상 열의 식을 값으로 써 ORA-00984. SQL Server 결과 INSERT가 271과 timestamp 오류, 탐색기 INSERT·UPDATE는 rowversion 자리에 `?`.
  SQL 내보내기(기본 설정)의 Oracle 파일이 ORA-54013, PostgreSQL에서 "생성된 열 포함"을 켠 파일은 `(id,bd,"name",qty,price,total)`.
- 고친 뒤: 위의 모든 글이 실행됐다. PostgreSQL 결과 INSERT `(bd, "name", qty, price)`, UPDATE `SET "name", qty, price`(전과 같음),
  `ON CONFLICT (id) DO UPDATE SET (bd,"name",qty,price) = (EXCLUDED…)`, 탐색기 INSERT ON CONFLICT·UPDATE FROM의 SET에 `bd`가 남고 `total`이 빠짐.
  다른 연결로 읽은 표에는 새 id, 글의 bd 값, 서버가 계산한 total이 있었다. Oracle B(BY DEFAULT)의 INSERT는 `ID`를 그대로 쓰고(빈 복사 표에 넣어 실행),
  A는 `ID`·`TOTAL`이 빠짐. SQL Server는 `id`·`total`·`total_p`·`rv`가 빠짐.
- SQL 내보내기, "생성된 열 포함" 꺼짐(기본): PostgreSQL `(name,qty,price)`, Oracle A `(NAME,QTY,PRICE)`(고치기 전에는 `TOTAL`이 들어가 ORA-54013),
  SQL Server `(name,qty,price)`. 세 파일 모두 실행됐고 서버가 새 id와 계산 값을 매겼다.
  켬: PostgreSQL `(id,bd,name,qty,price,total)`, Oracle A `(ID,NAME,QTY,PRICE,TOTAL)`, SQL Server `(id,name,qty,price,total,total_p,rv)`로
  고치기 전과 같다.
- 옵션 "자동 생성 열 빼기"를 켜면 전처럼 BY DEFAULT 열도 빠진다(PostgreSQL `bd`, Oracle B `ID`).
- 이 결함과 다른 원인의 실패: 탐색기 MERGE의 PostgreSQL 42703(SET 대상에 별칭), Oracle ORA-38107(테이블 별칭의 AS). Oracle은 AS를 지운 글로 열 부분이
  실행되는 것을 확인했다. 두 실패는 결함 466에서 고쳤다([swing-explorer-object-actions.md](swing-explorer-object-actions.md) "SQL 생성 MERGE의 별칭").

## 한 열의 ON CONFLICT DO UPDATE (2026-12-19, 결함 469)

**증상:** PostgreSQL 결과에서 열 하나(예: 키만)를 골라 "SQL 생성 ▸ 중복 키가 있을 때 INSERT ▸ ON CONFLICT DO UPDATE SET"을 만들면
`ON CONFLICT (id) DO UPDATE SET (id) = (EXCLUDED.id)`가 되어 PostgreSQL 17이 0A000("source for a multiple-column UPDATE item must be a sub-SELECT or
ROW() expression")으로 거절했다. 열이 둘 이상이면 실행됐다.

**원인:** 방식(`ext.postgresql`의 `PostgreInsertReplaceMethod.getTrailingClause`)이 갱신 절을 늘 행 형태 `(a, b) = (EXCLUDED.a, EXCLUDED.b)`로 썼다.
PostgreSQL 10부터 괄호 안 열이 하나인 행 형태는 오른쪽이 부질의나 `ROW()`여야 한다. 같은 방식을 데이터 전송의 "중복 키 처리"(ON CONFLICT DO UPDATE SET)도
쓰므로 열 하나를 옮기는 전송도 같은 원인으로 실패한다.

**고친 것:** 갱신 절을 열마다 `열=EXCLUDED.열`로 쓴다(`SET id=EXCLUDED.id`, `SET id=EXCLUDED.id, a=EXCLUDED.a`). 열 수와 상관없이 ON CONFLICT가 있는
모든 PostgreSQL 판(9.5 이상)이 받는다.

**확인**(PostgreSQL 17, 시험 표 `chr_469.two`(키 `id`, 열 `a`), 끝난 뒤 지우고 카탈로그로 확인, 앱 한국어 150%, 앱 안 시험용 에이전트):
결과 `select id …`의 두 행으로 만든 글은 고치기 전 0A000, 고친 뒤 실행됨. `select * …`(두 열)의 글은 전에도 실행됐고 고친 뒤에도 실행됨.
데이터 전송 경로는 같은 방식 문자열을 쓰는 것을 코드로만 확인했다(`ExecuteInsertBatchImpl`).

## 키 조건의 문자 값 (2026-12-27, 작업 856)

**증상:** SQL Server에서 `SQL_…` 콜레이션의 `varchar` 키가 `ss`인 행으로 UPDATE·DELETE·MERGE를 만들어 실행하면 키가 `ß`인 행도 함께 바뀌거나 지워졌다.
SELECT와 Copy As SQL IN의 목록도 두 행을 찾았다.

**원인:** 문자 값의 리터럴은 `SQLUtils.convertValueToSQL`이 방언의 따옴표(`SQLServerDialectBase.getQuotedString`)로 쓰고, SQL Server에서는 늘 `N'…'`다.
저장할 값에는 맞지만 조건에서는 `varchar` 열이 `nvarchar`로 바뀌어 유니코드 규칙으로 비교된다. 저장의 문장은 이 문제를 `SQLDialect.getRowKeyOperand`로
풀었고([swing-grid-editing.md](swing-grid-editing.md) "한 행을 찾는 조건의 문자 값"), 글을 만드는 곳은 그것을 쓰지 않았다.

**고친 것:** 행을 찾는 값은 글에서도 `getRowKeyOperand`를 지난다. 리터럴이면 방언이 더 짧은 글을 고른다.

| `char`·`varchar` 열(`SQL_…` 콜레이션)의 값 | 글 |
|---|---|
| ASCII 문자만 | `k='ss'` |
| 열의 코드 페이지에 있는 다른 문자 | `k=CAST(N'ß' COLLATE <열의 콜레이션> AS varchar(8000))` |
| 코드 페이지에 없는 문자(저장하지 않은 편집) | `k=N'ж' COLLATE Latin1_General_BIN2` |

- ASCII가 아닌 값을 `'ß'`로 짧게 쓰지 않는다. 서버는 N 없는 리터럴을 열이 아니라 **지금 데이터베이스**의 코드 페이지로 읽는다. CP1252 데이터베이스에서 CP1251 열의
  `k='жж'`는 `'??'`가 되어 키가 `??`인 다른 행에 맞았다. 만든 글은 어느 데이터베이스의 창에서도 실행될 수 있으므로 지금 창의 콜레이션을 보고 정하지 않는다.
- 그 밖의 콜레이션과 `nvarchar`는 전처럼 `N'…'`다. 열의 콜레이션을 모르는 일반 모델은 ASCII 값은 `'…'`, 나머지는 `COLLATE Latin1_General_BIN`이다. 다른 DB의 글은 그대로다.
- 쓰는 곳: 결과 행의 SELECT 둘·UPDATE·DELETE의 WHERE(키 없는 테이블의 모든 열 조건 포함), MERGE의 원본 SELECT에 있는 키 값(`ON`이 그 값의 형식으로 비교함),
  Copy As SQL IN, 저장 미리 보기(`ExecuteBatchImpl.formatQueryParameters`). 저장이 실행하는 문장은 매개변수라 `CAST(? AS varchar(8000))` 그대로이고 기록에도 그렇게 남는다.
- SET과 INSERT의 값, Copy As SQL INSERT는 `N'…'`를 유지한다. MERGE는 원본의 키 값을 INSERT에도 쓰지만, 열의 형식과 코드 페이지로 쓴 값이라 같은 값이 들어간다.
- 되돌리기 스크립트는 자기 규칙(`SQLUndoTableSQLServer.writeKey`)으로 이미 같은 비교를 쓴다.
- 결과 표의 필터와 필터 줄의 글은 `k = N'ss'`이고 `ß` 행도 보인다. 데이터를 바꾸지 않으므로 그대로 두었다.

**확인**(SQL Server 2022, 데이터베이스 CP1252, 만든 글을 트랜잭션에서 실행하고 바뀐 행 수를 읽은 뒤 롤백): `varchar`·`char` 키의 `ss`, `ß`, `é`, `it's`, CP1251 키의 `жж`와 `??`,
두 열 키, 키 없는 테이블의 `varchar(max)`에서 문장마다 한 행. CP1252 열의 저장하지 않은 `ж`는 0행. 저장 미리 보기의 글과 저장 결과. Windows 콜레이션, `nvarchar`, PostgreSQL의 글은 전과 같다.
일반 모델은 Microsoft 드라이버를 붙여 확인했다(jTDS 드라이버는 확인하지 못함).

## 열의 이름 (2026-12-28, 작업 1021)

**증상:** `SELECT id, u AS i FROM t`의 결과로 만든 UPDATE·INSERT·SELECT가 열을 별칭 `i`로 썼다. 실행하면 `u`의 값이 다른 열 `i`에 들어갔다. Copy As SQL INSERT도 같았다.

**규칙:** 문장에는 결과가 이어진 테이블 열만 그 테이블의 이름으로 쓴다(`SQLGeneratorResultSet.selectTableColumns`, `getColumnName`, `ResultSetCopyFormats.insert`).
- 식, 다른 테이블의 열, 어느 열인지 증명되지 않은 열은 문장에서 뺀다. 결과에 두 번 나온 열은 한 번 쓴다.
- 결과에 원본 테이블이 없으면 SQL 생성은 전처럼 할 수 없고, Copy As SQL INSERT는 전처럼 `INSERT INTO table (화면의 이름)`이다.
- 화면의 이름을 쓰는 다른 복사 형식(CSV, JSON, XML, HTML, Markdown)은 그대로다.
- 열을 테이블에 잇는 규칙은 [swing-grid-editing.md](swing-grid-editing.md) "결과 열이 어느 테이블의 열인지"에 있다.

| `SELECT id, u AS i, i AS u, i+1 AS s FROM t` | 전 | 후 |
|---|---|---|
| UPDATE | `SET i=7, u=11, s=12` | `SET u=7, i=11` |
| INSERT, Copy As SQL INSERT | `(id, i, u, s)` | `(id, u, i)` |

**남은 것:** 결과를 SQL 파일로 내보내기(`DataExporterSQL`)는 드라이버가 준 결과 열의 이름을 쓴다(MySQL·MariaDB는 테이블 열의 이름, 나머지는 별칭). `data.transfer` 번들이라 이 변경에 넣지 않았다.

## Oracle의 긴 글과 XML (2026-12-28, 작업 1055)

Oracle의 글자 리터럴 하나는 4,000**바이트**까지다(ORA-01704). `XMLTYPE` 열은 짧은 글자 리터럴을 그대로 받지만 `TO_CLOB(…)`은 받지 않는다(ORA-00932).

| 글 | 전 | 후 |
|---|---|---|
| 긴 `CLOB`, SQL 생성과 Copy As SQL INSERT | 리터럴 하나, ORA-01704 | `TO_CLOB('…')\|\|TO_CLOB('…')` |
| 긴 `CLOB`, SQL 내보내기 | 2,000자씩 나눔. 한글은 6,000바이트가 되어 ORA-01704 | 4,000바이트씩 나눔 |
| 빈 `CLOB`, SQL 내보내기 | 값 자리가 비어 ORA-00936 | `EMPTY_CLOB()` |
| 긴 `XMLTYPE` | 열이 빠짐 | `XMLTYPE(TO_CLOB('…')\|\|TO_CLOB('…'))` |
| 4,000바이트까지의 글 | `'…'` | 같음(SQL 내보내기는 `TO_CLOB('…')`, `XMLTYPE(TO_CLOB('…'))`) |

- 바이트는 DB의 문자 집합으로 센다. 앱은 어느 문자 집합에서도 모자라지 않게 가장 큰 수로 센다(한글 3, 그림 문자 6). 두 단위로 된 글자를 조각 사이에서 자르지 않는다.
- 나누는 일은 `OracleCLOBValueHandler` 한 곳이 한다. SQL 생성과 복사는 `getValueLiteral`, 내보내기는 `writeStreamValue`로 온다.
- 여러 행의 `VALUES`는 Oracle 23ai부터 되지만, `XMLTYPE` 열이 있으면 26ai도 거절한다(ORA-01465, ORA-12899. `XMLTYPE(…)`, `XMLPARSE(…)`, 보통 글자 모두). 값을 다르게 써서 풀 수 없어서 SQL 내보내기는 Oracle에
  행마다 INSERT 하나를 쓴다(작업 1065, [swing-data-transfer.md](swing-data-transfer.md) "SQL 내보내기의 문장당 행 수").

## upstream 대비 변경점

- 모델: `SQLDialect.supportsMergeStatement`, `SQLGeneratorMergeFromData`·`SQLGeneratorInsertReplaceFromData`(새), `SQLGeneratorResultSet.isUniqueKeyRequired`·`getTableColumns`,
  `SQLGeneratorDeleteFromData`(키 없는 결과의 예외), `SQLGeneratorUpdateFromData`(자동 생성 열을 SET에서 뺌), `PostgreDialect.getColumnTypeModifiers`(정밀도 없는 numeric), "DELETE by Unique Key" 레이블 번역.
- 데이터베이스가 늘 값을 만드는 열을 SQL 생성(결과·탐색기)이 늘 빼고, SQL 내보내기는 "생성된 열 포함"이 꺼져 있을 때 뺌
  (`DBExecUtils.isGeneratedAlways(DBSAttributeBase)`). upstream은 자동 생성 표시와 옵션으로만 뺐다.
- `model.sql`이 `generator.resultset` 패키지를 내보낸다(SWT는 확장점으로만 만들었음).
- `SQLDialect.supportsTypeConstructor`(Oracle 켬)와 `SQLUtils.convertValueToSQL`의 형식 생성자: upstream은 Oracle 객체·VARRAY 값을 그리드 글자로 썼다.
- SWT와 다른 동작: 결과는 대화상자(복사·쿼리 창에서 열기)이고 생성 옵션은 Options의 설정이다. 키가 필요한 문장은 키가 없으면 꺼진다. MERGE·중복 키 INSERT·결과 DDL의
  스키마와 이름 정하기는 Chromite가 더한 것이다.

## 확인 (2026-11-08)

- 빌드: `mvn -B clean package -f product/aggregate/pom.xml -T1C -Pproduct-chromite-swing` → `BUILD SUCCESS`, `python tools/rename/gate.py` → `ALL GATES PASSED`.
- 실행: 빌드한 제품을 `CHROMITE_DATA`와 작업 공간을 시험 폴더에 두고 열었다. 화면 조작은 실행 중인 앱 안의
  시험용 Java 에이전트(제품에 들어가지 않음)가 Swing API로 했다(OS 입력·앞 창 없음). 시험 테이블(`p5_items`: 기본 키, 한글·작은따옴표 문자열, NULL,
  날짜, LOB·이진 값, SQL Server는 IDENTITY 열 `seq` / `p5_nokey`: 키 없음)은 공용 Docker DB에 만들고(PostgreSQL·SQL Server·MariaDB DB `chr_sqlgen`,
  Oracle `SYSTEM.CHR_SQLGEN_*`) 끝난 뒤 지웠다.
- 만든 문장이 맞는지는 앱 밖에서 `docker exec`(psql·sqlcmd·sqlplus·mariadb)로 **트랜잭션 안에서 실행한 뒤 롤백**해 확인했다(DDL이 자동 커밋되는
  Oracle·MariaDB는 만든 테이블을 바로 지움). 모든 문장이 오류 없이 실행됐고 롤백 뒤 데이터는 그대로였다.
- **PostgreSQL**(한국어): 메뉴 = SELECT .. WHERE .. =, SELECT .. WHERE .. IN, INSERT, UPDATE, 고유 키로 DELETE, 중복 키가 있을 때 INSERT ›
  (ON CONFLICT DO NOTHING, ON CONFLICT DO UPDATE SET), 이 결과를 담을 CREATE TABLE(MERGE 없음). INSERT 값 `'{"a": 1}'::jsonb`, `decode('0102','hex')`.
  CREATE TABLE → `public.p5_items_1`(같은 이름이 있어 번호). "고유 키로 DELETE" → 쿼리 창에서 열기 → 새 쿼리 창에 `DELETE … WHERE id=3;`, psql에서 행 수 3 그대로(실행 안 됨).
  `p5_nokey`: SELECT … IN·UPDATE가 꺼지고 도구 설명 "결과에 테이블의 고유 키가 없습니다", DELETE는 `WHERE a=2 AND b IS NULL`(고치기 전 예외 경로).
  조인 결과: 행 문장이 모두 꺼지고 "결과가 테이블 하나에서 온 것이 아닙니다", CREATE TABLE은 `doubled numeric NULL`(고치기 전 "Numeric precision 131089" 오류).
- **SQL Server**(한국어): 메뉴에 MERGE가 있고 중복 키 INSERT는 없음. 이름은 `chr_sqlgen.dbo.p5_items`. UPDATE의 SET에서 IDENTITY 열 `seq`가 빠짐
  (고치기 전 sqlcmd "Cannot update identity column 'seq'"). MERGE 원본은 `SELECT 1 AS id, N'Apple ''red''' AS name, … 0x0102 AS img`(seq 없음).
  CREATE TABLE은 쿼리 창의 기본 DB(master)에 `master.dbo.p5_items`로 만들고 머리글에 "master.dbo의 테이블"이라고 씀(실행은 롤백, master에 테이블 없음 확인).
  INSERT는 IDENTITY 열도 넣으므로 확인할 때 `SET IDENTITY_INSERT`를 켰다(아래 "남긴 것").
- **Oracle**(한국어): MERGE(`… FROM DUAL) src`, 별칭에 AS 없음), 중복 키 INSERT › INSERT IGNORE ROW INDEX, 날짜 `TIMESTAMP '…'`, BLOB `'0102'`(암시적 변환으로 실행됨),
  CREATE TABLE `SYSTEM.CHR_SQLGEN_ITEMS_1`(NUMBER(10,0), CLOB, BLOB).
- **MariaDB**(한국어): 중복 키 INSERT › INSERT IGNORE, REPLACE INTO, ON DUPLICATE KEY UPDATE, MERGE 없음. CREATE TABLE `chr_sqlgen.p5_items_1 … ENGINE=InnoDB`.
- **영어**(`-nl en`): 네 DB에서 메뉴 "Generate SQL"(SELECT …, DELETE by Unique Key, MERGE, INSERT on Duplicate Key ›, CREATE TABLE for This Result), 도구 설명
  "The result has no unique key of its table", 대화상자 제목 "Generate SQL - MERGE", 머리글 "MERGE for 1 selected row(s) of chr_sqlgen.dbo.p5_items. Nothing has been executed.",
  단추 Copy / Open in Query Window / Close(기본). SQL Server MERGE → Open in Query Window → 새 쿼리 창에 그 글.
- 확인하면서 고친 것: PostgreSQL 결과의 식 열(`price * 2`) CREATE TABLE 실패(`PostgreDialect`), SQL Server IDENTITY 열 UPDATE 실패(`SQLGeneratorUpdateFromData`),
  MERGE 원본에 쓰지 않는 자동 생성 열이 들어가던 것.
- 확인하지 못한 것: 저장하지 않은 편집이 있는 행에서 만들기(코드 경로만: 편집 모델의 지금 값), 메모리에 없는 큰 LOB(Oracle CLOB 1MB 넘음), 다른 DB(SQLite, Firebird 등의
  중복 키 방식), macOS, 다크 테마.
- 회귀 테스트는 실행하지 않았다(요청 없음). 영향받을 수 있는 기능: 결과 표 오른쪽 클릭 메뉴, 스크립트 미리 보기 대화상자(테이블 디자이너·탐색기 변경),
  데이터 전송·테이블 복사의 PostgreSQL 대상 numeric 열 형식, 결과 생성기(UPDATE의 SET에서 자동 생성 열 빠짐), 탐색기 Generate SQL의 "DELETE by Unique Key" 레이블.

## 남긴 것

- 같은 identity 값을 넣는 글(PostgreSQL `OVERRIDING SYSTEM VALUE`, SQL Server `SET IDENTITY_INSERT`)은 만들지 않는다(위 "데이터베이스가 만드는 열").
- PostgreSQL 15 이상의 MERGE, DB2·H2·Firebird 등 MERGE가 있는 다른 방언의 `supportsMergeStatement`(확인할 서버가 없어 켜지 않음).
- CREATE TABLE의 기본 키(결과의 고유 키로 만들기), 같은 이름의 열이 둘인 결과(조인의 `id`, `id`)는 열 이름이 겹친 문장이 된다.
- 구조체 값(결함 425):
  - Oracle 객체끼리의 같음 비교는 형식에 MAP·ORDER 메서드가 있어야 한다(`ORA-22950`). 키 없는 테이블의 DELETE·SELECT … =처럼 객체 열이 WHERE에 들어가는
    문장은 생성자로 써도 그런 형식에서는 실행되지 않는다.
- 결과 칸의 SQL 값(결함 431)에서 확인했지만 고치지 않은 것(같은 변환이라 SQL 생성도 같다):
  - Oracle BINARY_DOUBLE의 큰 값(1.5E300)은 NUMBER 리터럴의 범위를 넘어 `ORA-01426`이다(`1.5E300D`가 필요).
  - Oracle은 빈 문자열이 NULL이라 빈 CLOB·BLOB은 `''`로 써도 NULL이 된다(`EMPTY_CLOB()`·`EMPTY_BLOB()`가 필요). SQL 내보내기의 빈 CLOB은 작업 1055부터 `EMPTY_CLOB()`, 빈 BLOB은 작업 1181부터 `EMPTY_BLOB()`이다. SQL 생성과 SQL 복사의 빈 BLOB도 작업 909부터 같다.  - PostgreSQL xml, Oracle BLOB·XMLTYPE처럼 그리드가 내용을 갖지 않는 칸은 복사에서 주석이 된다(복사는 DB를 읽지 않음). SQL 생성은 읽어서 쓴다.

## 변경 이력

- 2026-11-08 최초 작성(`chromite/sql-from-results`): 결과 표의 "SQL 생성" 메뉴(고른 행의 SELECT·INSERT·UPDATE·DELETE, MERGE, 중복 키 INSERT, 결과를 담을 CREATE TABLE),
  키가 필요한 문장 끄기, DELETE의 키 없는 결과 예외 고침, UPDATE의 SET에서 자동 생성 열 빼기, PostgreSQL 정밀도 없는 numeric의 새 열 형식 고침.
- 2026-11-16 테이블 하나에서 오지 않았거나 키가 없는 결과의 행 문장은 끄는 대신 숨김, 그 도구 설명 문구(`gridsql_no_table`, `gridsql_no_key`,
  `gridsql_no_columns`) 삭제(앱 변경 #137, `chromite/result-grid-menu`, [context-menus.md](context-menus.md) "결과 그리드").
- 2026-11-22 행을 쓰는 문장은 테이블의 모델이 그 행을 받을 때만 보임(`acceptsWrite`, 앱 변경 #157, `chromite/queue-data-commands`): 큐 결과에 INSERT·UPDATE가
  나오지 않음. Altibase 7.3·ShardSphere 5.1.9의 큐에서 확인, 테이블(두 서버, SQL Server, PostgreSQL, MariaDB, Oracle)의 메뉴는 전과 같음.
- 2026-12-15 생성 옵션(정규화된 이름, 간결한 SQL, 자동 생성 열 빼기, 사용자 날짜·시간 형식)을 Options &gt; Editor &gt; Generate SQL에서 읽음
  (`SqlGeneratorOptions`, 앱 변경 412, P09, SWT 대조 B-S41, `chromite/port-editor-small-tools`, [swing-options.md](swing-options.md) "SQL 생성").
- 2026-12-16 Oracle 객체·VARRAY 값을 형식 생성자 `스키마.형식(…)`로 씀(`SQLDialect.supportsTypeConstructor`, `SQLUtils.convertValueToSQL`, 결함 425,
  `chromite/generate-sql-structure-values`): SQL 생성, SQL 내보내기, 저장 미리 보기 스크립트가 그리드 글자 대신 실행되는 값을 씀. 이름 없는 형식의 값은 주석.
- 2026-12-17 "결과 칸의 SQL 값"(결함 431, `chromite/copy-as-sql-structure-values`): Copy As SQL INSERT·SQL IN이 SQL 생성과 같은 칸 값과 변환을 씀(DB를 읽지
  않음, DB만 가진 LOB는 주석). 읽기 전용 결과의 배열 값을 칸 값에 남김(SQL 생성의 NULL 고침). 변환이 드라이버 글자(PostgreSQL money·varbit, MariaDB inet6,
  SQL Server sql_variant), 바이트 배열(SQL Server geometry), 빈 CLOB·XML, PostgreSQL timetz 오프셋, MySQL 빈 이진 값, 큰 Float·Double을
  리터럴로 씀.
- 2026-12-19 PostgreSQL 복합 형식의 numeric 속성(안의 복합·배열 포함)과 numeric 배열 열의 요소를 정확한 수로 읽어 `127.0`·`1.5`가 아니라 `127`·`1.50`을
  씀. 따옴표 친 속성 안의 백슬래시를 두 번 써 글자가 그대로 들어감. PostgreSQL time·timestamp·timestamptz(열, 복합 형식 속성, 배열 요소)의 소수 초를
  다 쓰고 timestamptz에 오프셋을 붙임("남긴 것"의 numeric 줄과 PostgreSQL 소수 초를 지움, 결함 434, `chromite/defect-434-pg-composite-values`,
  [swing-value-editors.md](swing-value-editors.md) "배열·구조체").
- 2026-12-19 "구조체 값"의 처리기 NATIVE 글자 설명: 배열·구조체의 그리드 글자가 원소의 편집 글자가 되어 NATIVE 글자와 다름. SQL 글자는 그대로
  (결함 457, `chromite/defect-457-collection-grid-text`, [swing-value-editors.md](swing-value-editors.md) "배열·구조체").
- 2026-12-19 PostgreSQL 배열 요소의 탭·줄 바꿈을 큰따옴표로 묶음. 다른 SQL 글자는 그대로(결함 459, `chromite/defect-459-pg-edit-text`,
  [swing-value-editors.md](swing-value-editors.md) "배열·구조체 안 요소의 글자").
- 2026-12-19 "데이터베이스가 만드는 열"(결함 463, `chromite/defect-463-sql-insert-generated`): SQL 생성(결과 행, 탐색기 테이블, PostgreSQL ON CONFLICT·
  UPDATE FROM)이 생성·계산 열, ALWAYS identity, SQL Server IDENTITY·rowversion, Oracle 가상 열을 INSERT·SET에 늘 쓰지 않음. SQL 내보내기는
  "생성된 열 포함"이 꺼져 있을 때(기본) 그런 열도 빼고, 켜면 전과 같음.
  "남긴 것"의 SQL Server IDENTITY 줄을 바꾸고 Copy As SQL INSERT와 탐색기 MERGE 줄을 더함. 회귀 테스트는 실행하지 않았다.
- 2026-12-19 결함 466(`chromite/defect-466-copy-sql-merge`): "남긴 것"의 Copy As SQL INSERT 줄과 탐색기 MERGE 줄을 지움. Copy As SQL INSERT는
  데이터베이스가 만드는 열을 빼고([swing-grid-editing.md](swing-grid-editing.md) "고급 복사와 복사 형식"), 탐색기 MERGE는 방언이 받는 별칭 형태로 쓴다
  ([swing-explorer-object-actions.md](swing-explorer-object-actions.md) "SQL 생성 MERGE의 별칭"). 회귀 테스트는 실행하지 않았다.
- 2026-12-19 "한 열의 ON CONFLICT DO UPDATE"(결함 469, `chromite/defect-469-sql-generator-text`): PostgreSQL 중복 키 INSERT의 갱신 절을 열마다
  `열=EXCLUDED.열`로 씀. 결과에 없는 테이블 열의 값 자리(결과 INSERT·UPDATE)는 탐색기 틀과 같은 자리표시자를 씀(날짜·이진·LOB 등은 `NULL`,
  [swing-explorer-object-actions.md](swing-explorer-object-actions.md) "SQL 생성 틀이 실행되도록"). 회귀 테스트는 실행하지 않았다.
- 2026-12-19 결과에 없는 테이블 열의 값 자리(결과 INSERT·UPDATE)에서 PostgreSQL enum·bit·varbit·reg* 열은 `NULL`, 탐색기 INSERT ON CONFLICT의 SET은
  INSERT 열 목록에 없는 자동 생성 열(BY DEFAULT identity, serial)도 뺌(결함 475, `chromite/defect-475-pg-template-conflict`,
  [swing-explorer-object-actions.md](swing-explorer-object-actions.md) "SQL 생성 틀이 실행되도록"). 회귀 테스트는 실행하지 않았다.
- 2026-12-19 탐색기 MERGE 틀을 가리는 방언 속성과 결과 행 MERGE의 `supportsMergeStatement`가 따로임을 적음(결함 498, `chromite/defect-498-merge-menu`). 결과 행 메뉴는 바뀌지 않았다.
- 2026-12-27 "키 조건의 문자 값"(작업 856, `chromite/task-856-generated-sql-key`): SQL Server의 `char`·`varchar` 키 조건을 열의 규칙으로 비교하는 글로 씀. Copy As SQL IN과
  저장 미리 보기도 같음. 회귀 테스트는 실행하지 않았다. 영향받을 수 있는 기능: SQL 생성(결과 행), Copy As SQL IN, 저장 미리 보기, SQL Server의 저장한 행 다시 읽기.
- 2026-12-27 Oracle TIMESTAMP WITH LOCAL TIME ZONE의 리터럴이 세션 시간대의 시각이 됨(작업 911, [model-fixes.md](model-fixes.md)). 알려진 제한에서 뺐다.
- 2026-12-27 "PostgreSQL의 옛 timestamp"(작업 935, `chromite/task-935-pg-old-timestamps`): 1908년·1582년 전 `timestamptz`의 SQL 글이 드라이버와 같은 시각이 됨. bulk load가 다른 값을 넣던 것이
  고쳐짐. 회귀 테스트는 실행하지 않았다.
- 2026-12-28 "SQLite의 이진 값"(작업 990, `chromite/task-990-sqlite-blob-literals`): SQLite의 이진 값을 정수로 읽히는 `0x…` 대신 `x'…'`로 씀. 회귀 테스트는 실행하지 않았다.
  영향받을 수 있는 기능: SQLite·LibSQL·Cloudflare D1의 SQL 내보내기, SQL 생성, Copy As SQL, 이진 값의 필터, 리터럴로 넣는 데이터 전송.
- 2026-12-28 "MySQL의 기하 값과 좌표 순서"(작업 995, `chromite/task-995-mysql-axis-order`): MySQL 8의 SQL 글에 좌표 순서를 써서 위도와 경도가 바뀌어 저장되지 않게 함. 회귀 테스트는 실행하지 않았다.
  영향받을 수 있는 기능: MySQL·MariaDB 기하 열의 SQL 내보내기, SQL 생성, Copy As SQL, 리터럴로 넣는 데이터 전송.
- 2026-12-28 "H2의 이진 값"(작업 991, `chromite/task-991-h2-binary-literals`): H2의 이진 값을 정수로 읽히는 `0x…` 대신 `x'…'`로 씀. 회귀 테스트는 실행하지 않았다.
  영향받을 수 있는 기능: H2·H2GIS의 SQL 내보내기, SQL 생성, Copy As SQL, 이진 값의 필터, 리터럴로 넣는 데이터 전송.
- 2026-12-28 SQL Server `time`과 `datetime2`, MySQL·MariaDB `datetime(6)`의 소수 초를 다 씀(작업 1001, [exact-times.md](exact-times.md)). `23:59:59.9999999`인 행의 문장이 `00:00:00`인 행을 가리켰다. 회귀 테스트는 실행하지 않았다.
  영향받을 수 있는 기능: SQL Server, MySQL, MariaDB의 SQL 생성, Copy As SQL, 저장 미리보기, 필터, 리터럴로 넣는 데이터 전송.
- 2026-12-28 SQLite의 형식 없는 열과 `BLOB` 열의 값을 저장 종류대로 씀. 이진 값이 글자 `'x''0102'''`로, 숫자가 `'7'`로 나왔다(작업 992,
  [sqlite-untyped-columns.md](sqlite-untyped-columns.md) "값의 저장 종류").
- 2026-12-28 결과로 만든 문장과 Copy As SQL INSERT가 별칭 대신 테이블 열의 이름을 씀(작업 1021, `chromite/task-1021-unproven-columns`, "열의 이름"). 회귀 테스트는 실행하지 않았다.
  영향받을 수 있는 기능: SQL 생성(결과 행), Copy As SQL INSERT
- 2026-12-28 Oracle의 긴 글을 4,000바이트씩 나누고 `XMLTYPE`을 씀(작업 1055, `chromite/task-1055-oracle-xmltype`, "Oracle의 긴 글과 XML"). 회귀 테스트는 실행하지 않았다.
  영향받을 수 있는 기능: Oracle의 SQL 생성, Copy As SQL INSERT, SQL 내보내기
- 2026-12-29 "H2의 기하 값"(작업 1196, `chromite/task-1196-h2-geometry-literals`): H2의 기하 값을 따옴표 없는 글 대신 SRID, Z, M이 든 이진 값으로 씀. 회귀 테스트는 실행하지 않았다.
  영향받을 수 있는 기능: H2·H2GIS의 기하 열의 SQL 내보내기, SQL 생성, Copy As SQL, 리터럴로 넣는 데이터 전송.
- 2026-12-29 "H2의 배열"(작업 1204, `chromite/task-1204-h2-array-literals`): H2의 배열을 `ARRAY[…]`로, NaN과 무한대를 CAST로 씀. 드라이버가 준 이진 요소를 값 하나로 읽음. 회귀 테스트는 실행하지 않았다.
  영향받을 수 있는 기능: H2의 SQL 내보내기, SQL 생성, Copy As SQL, 리터럴로 넣는 데이터 전송. 모든 JDBC 드라이버에서 배열 열의 결과 표, 내보내기, 복사, 편집.
