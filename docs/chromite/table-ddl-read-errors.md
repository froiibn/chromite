# 테이블 DDL의 읽지 못한 부분

## 목적

테이블 DDL을 만들 때 서버에서 읽지 못한 부분(제약, 검사 제약, 외래 키, 인덱스)이 말없이 빠지지 않게 한다. 읽지 못한 부분은 그 자리에
`-- 부분 이름: 이유` 한 줄 주석을 쓰고 나머지 DDL을 이어 쓴다. 전에는 오류를 디버그 로그에만 남기고 그 묶음을 통째로(목록을 읽지 못하면), 또는
실패한 개체 뒤의 개체를 빠뜨려, DDL 탭이 오류 없이 끝나 완전해 보였다.

키·외래 키의 선언을 쓰다 그 열을 읽지 못하면 빈 열 목록(`PRIMARY KEY ()`)을 쓰지 않고 DDL을 오류로 멈춘다. 인덱스는 그 문 대신
`-- Index 이름: 이유` 한 줄 주석을 쓰고 나머지 DDL을 이어 쓴다. DDL을 보이는 곳(DDL 탭, DDL 보기, Generate SQL ▸ DDL)의 오류는 첫 줄과 서버의
글·오류 번호·SQLSTATE까지 잘리지 않고 보인다.

MySQL·MariaDB 트리거·시퀀스·루틴, Oracle 구체화된 뷰·뷰·Java 클래스·테이블스페이스·패키지 안 루틴, H2 뷰·루틴, SQL Server 테이블 형식, SQLite 표·뷰·트리거, CUBRID 뷰처럼 개체 하나의 정의를 읽지 못하면 오류 글이나
자리 글을 정의로 두거나 돌려주지 않고 오류를 올린다. 다음 읽기는 서버에서 다시 읽는다. 원본이 정말 없는 개체는 카탈로그로 가려 그 답을 둔다.
Oracle 독립 루틴·트리거·형식·패키지도 목록을 읽은 뒤 지워졌으면 빈 정의 대신 "… not found" 오류다. Oracle 테이블 DDL의 의존 부분(인덱스·제약·외래 키·
트리거·권한·열 설명)과 사용자 DDL의 권한은 읽지 못하면 위와 같은 한 줄 주석이다.
이 정의들은 DDL 생성기와 Modify가 새로 읽기를 청하면 서버에서 다시 읽어, 다른 연결이 바꾸거나 지운 개체의 처음 읽은 정의가 남지 않는다.
Generic 모델을 쓰는 드라이버의 뷰·루틴·트리거와 H2 루틴(별칭), 목록 행으로 글을 만드는 MySQL·MariaDB 이벤트, Oracle 독립 루틴·트리거·형식·패키지와
패키지 안 루틴도 같다. Oracle 형식 본문은 패키지 본문처럼 스키마를 붙인 `CREATE OR REPLACE TYPE BODY` 문이고, Oracle 사용자 DDL은 할당량 블록의
`END;`로 끝난다(`/;` 아님).
MySQL·MariaDB 뷰의 정의는 뷰 이름과 질의가 읽는 표·뷰에 DB 이름을 붙여 쓴다. 어느 DB의 쿼리 창에서 실행해도 같은 개체를 가리킨다.
MySQL·MariaDB 뷰의 확인 옵션은 속성 창에 서버의 값(`NONE`·`CASCADED`·`LOCAL`)으로 보이고, Modify와 속성 변경의 글은 확인 옵션 절을 한 번만 쓴다.
H2 2.x 뷰의 정의는 질의만이 아니라 H2가 스스로 쓰는 꼴의 `CREATE FORCE VIEW` 문이라 그대로 실행할 수 있다. H2 뷰의 Modify 글은
`CREATE OR REPLACE`라 있는 뷰에서 실행된다. H2 표의 DDL은 키·외래 키 제약이 만드는 인덱스를 따로 쓰지 않아 빈 DB에서 그대로 실행된다.

## 구조

| 번들 | 클래스 | 역할 |
|---|---|---|
| `model` | `SQLTableManager.getTableDDL` | 모든 드라이버가 함께 쓰는 테이블 DDL 생성. 열 다음에 제약(`getConstraints`), 검사 제약(`getCheckConstraints`), 외래 키(`getAssociations`), 인덱스(`getIndexes`)를 묶음마다 서버에서 읽는다. 묶음마다 따로 잡고, 인덱스는 DDL에 넣을지 정하는 검사(`isIncludeIndexInDDL`, SQL Server는 키 제약을 읽음)를 인덱스마다 따로 잡는다. 외래 키만 쓰는 경우(`OPTION_DDL_ONLY_FOREIGN_KEYS`)는 목록과 외래 키 하나하나를 따로 잡는다 |
| `model` | `SQLDatabasePersistActionComment.makeReadErrorComment` | 위 한 줄 주석. 오류 문구의 줄바꿈은 공백 하나로 합친다(여러 줄 문구의 나머지 줄이 SQL로 남지 않게). PostgreSQL 테이블 DDL의 덧붙임 부분과 함수 DDL의 권한 부분도 같은 주석을 쓴다([postgresql-ddl-after-rename.md](postgresql-ddl-after-rename.md) "테이블 DDL의 덧붙임 부분"). 읽지 못한 PostgreSQL 집계 함수의 정의도 이 주석이고 뒤에 구분자를 붙이지 않는다(`getStatementEnd`, [postgresql-schema-ddl.md](postgresql-schema-ddl.md)) |
| `model` | `SQLObjectEditor.ColumnsReadException` | 키·외래 키(와 편집기의 새 인덱스)의 열을 읽지 못한 오류(`DBException`). 선언 메서드가 `throws`가 없어 `DBRuntimeException`에 담아 던지고(`carry`), 명령의 `getPersistActions`(`ObjectCreateCommand`, `ObjectChangeCommand`, `StructCreateCommand`)가 꺼내 그대로 던진다(`carried`). 다른 실행 시간 예외는 그대로 둔다 |
| `model` | `SQLConstraintManager.appendConstraintDefinition`, `SQLForeignKeyManager.getNestedDeclarationScript` | 열(외래 키는 참조하는 열도)을 읽다 오류가 나거나, DB에서 읽은 키·외래 키에 열이 하나도 없으면 `ColumnsReadException`을 던진다 |
| `model` | `SQLIndexManager.addObjectCreateActions` | DB에서 읽은 인덱스의 열을 읽다 오류가 나면 `makeReadErrorComment`(`-- Index 이름: 오류 글`), 열이 하나도 없으면 `-- Index 이름: no columns to write (an expression index, or columns not read yet; refresh the table)`를 그 인덱스의 문 대신 쓴다. 부분 이름은 `SQLTableManager.PART_INDEX`(결함 511의 인덱스 주석과 같음). 새 인덱스의 읽기 오류는 `ColumnsReadException` |
| `ui.swing` | `ObjectDetailsPanel.createMessage`, `DdlView.load` | 탭 자리의 안내(읽는 중, 항목 없음, 오류)는 가운데 맞춘 `WrappingNote`(값 패널의 안내와 같은 모양)라 줄을 바꾼다. DDL 탭의 오류는 DDL 보기 오류 창처럼 첫 줄 다음 줄에 `ErrorText.describe`(서버의 글과 오류 번호·SQLSTATE) |
| `model` | `SQLUtils.getStatementEnd` | 문장 글 뒤에 쓸 구분자를 정하는 규칙 하나(아래 "끝의 구분자"). 아래 네 곳이 함께 쓴다 |
| `model` | `DBStructUtils.addDDLLine` | 여러 테이블의 DDL(DDL 탭, Generate SQL ▸ DDL, 스키마 DDL, Agent의 스키마 글)을 이어 붙일 때 DDL 끝의 구분자 |
| `model` | `SQLUtils.generateScript` | 동작(테이블 DDL의 문, 저장 미리 보기 등)을 이을 때 주석이 아닌 동작 뒤의 구분자 |
| `model.sql` | `SQLGeneratorDDL.generateSQL` | 테이블이 아닌 개체(또는 섞어 고른 개체)의 정의 글 뒤 구분자: Generate SQL ▸ DDL, DDL 탭, DDL 보기, CREATE 대상, Copy Special ▸ DDL |
| `ui.swing` | `SourceScripts.renderScript` | Schema Compare 스크립트·Modify·새 개체 틀을 쿼리 창 글로 이을 때 문장 뒤의 `;`(MySQL 복합 동작은 `$$`). SQL Server는 `GO` 줄이라 해당 없음 |
| `ext.mssql` | `SQLServerIndexManager.addObjectCreateActions` | SQL Server 인덱스 문은 이 관리자가 스스로 쓴다(DB에서 읽은 인덱스는 서버의 정의 글, 정의 글이 없으면 모델로). DB에서 읽은 인덱스의 정의 글을 읽지 못하거나, 모델로 쓸 때 키 열이 없거나 열 캐시에 없는 열이 있으면 `SQLIndexManager`와 같은 꼴의 주석(`-- Index 이름: 이유`)을 쓴다. 이유는 서버 오류면 `SQL Error [번호] [SQLSTATE]: 글`, 열이 없으면 `no columns to write (columns not read yet; refresh the table)`. 인덱스 바꾸기(지우고 다시 만듦)는 같은 경우 지우기 전에 오류로 멈춘다 |
| `ext.mssql` | `SQLServerSchema.UniqueConstraintCache`, `ForeignKeyCache` | 키의 인덱스, 외래 키가 참조하는 스키마·테이블·키의 인덱스를 찾지 못해도 키·외래 키를 빼지 않는다. 키는 인덱스(열) 없이, 외래 키는 참조 키와 열 없이 두어 DDL이 `ColumnsReadException`으로 멈춘다 |
| `ext.postgresql` | `PostgreTableForeignKey` | 참조하는 테이블을 찾지 못해도 외래 키를 빼지 않는다. SQL Server처럼 열 없이 남아 DDL이 오류로 알린다([schema-compare.md](schema-compare.md) "다른 스키마의 테이블을 가리키는 외래 키"). |
| `ext.mssql` | `SQLServerTableColumnManager.IdentityModifier`, `SQLServerExternalTableManager.appendTableModifiers` | IDENTITY의 시작값·증가값, 외부 테이블의 `WITH (…)`을 읽지 못하면 `ColumnsReadException.carry`로 선언을 멈춘다(`Can't read the identity of 열 in 테이블`, `Can't read the external table options of 테이블 in 스키마`) |
| `ext.mssql` | `SQLServerDataType.getObjectDefinitionText` | 테이블 형식의 정의를 읽지 못하거나 그 개체를 스키마의 개체 목록에서 찾지 못하면 오류를 올린다(DDL 탭의 오류 글, DDL 보기·Generate SQL ▸ DDL의 오류 창). 아래 "SQL Server 테이블 형식" |
| `ext.mysql` | `MySQLTrigger`, `MySQLSequence`, `MySQLProcedure`, `MySQLView`, `MySQLCatalog`, `MySQLTableBase.getDDL` | MySQL·MariaDB 트리거·시퀀스·프로시저·함수·뷰·데이터베이스·표의 정의(`SHOW CREATE …`)를 읽지 못하거나 서버가 행을 주지 않으면 정의 필드를 비운 채(뷰는 읽기를 마친 표시 없이) 오류를 올린다. 다음 읽기는 서버에서 다시 읽는다(아래 "MySQL·MariaDB 개체의 정의") |
| `ext.mysql` | `MySQLTrigger`, `MySQLProcedure`, `MySQLView`, `MySQLSequence`, `MySQLPackage`의 `getObjectDefinitionText` | 새로 읽기 옵션(`DBPScriptObject.OPTION_REFRESH`)이면 읽어 둔 정의를 버리고 서버에서 다시 읽는다(아래 "새로 읽기") |
| `ext.mysql` | `MySQLEvent.getObjectDefinitionText`, `readInfo` | 이벤트의 글은 목록 행(`information_schema.EVENTS`)의 값으로 만든다. 새로 읽기 옵션이면 그 이벤트의 행을 다시 읽고, 행이 없으면 오류를 올린다(아래 "새로 읽기") |
| `ext.mysql` | `MySQLView.loadAdditionalInfo` | 뷰의 정의는 서버가 저장한 질의(`information_schema.VIEWS.VIEW_DEFINITION`)와 DB 이름을 붙인 뷰 이름으로 쓴다. 알고리즘, 정의자와 보안 방식, 확인 옵션 절은 `SHOW CREATE VIEW`의 글에서, 확인 옵션 속성(`MySQLView.CheckOption`)은 `VIEWS.CHECK_OPTION`에서(아래 "MySQL·MariaDB 뷰의 이름", "MySQL·MariaDB 뷰의 정의자와 보안 방식", "MySQL·MariaDB 뷰의 확인 옵션") |
| `ext.mysql` | `MySQLViewManager.createOrReplaceViewQuery` | 뷰의 `CREATE`·Modify·속성 변경 문. 정의 글 끝의 확인 옵션 절이 속성과 다를 때만 그 절을 속성의 절로 바꾼다(아래 "MySQL·MariaDB 뷰의 확인 옵션") |
| `ext.mysql` | `MySQLEventManager`, `MySQLEvent.STATUSES`·`getStatusClause`·`toIntervalValue`, `scheduler.MySQLEventDefinition` | 이벤트의 속성 변경·만들기·정의 글 변경 문(`USE` 없음)과 이벤트 속성 대화상자의 문. 상태 절과 간격 값은 한 규칙으로 쓴다(아래 "MySQL·MariaDB 이벤트의 속성 변경", "MySQL·MariaDB 이벤트 속성 대화상자") |
| `ui.swing` | `MySQLEventDialog`, `ObjectPropertyEdits.apply`, `ExplorerObjectCommands.runChange` | 이벤트 창의 상태 칸, 속성 저장이 성공한 뒤의 개체 변경 알림(열린 DDL 탭이 다시 읽음)(아래 "MySQL·MariaDB 이벤트 속성 대화상자") |
| `ext.generic` | `GenericView`, `GenericProcedure`, `GenericTrigger`의 `getObjectDefinitionText` | Generic 모델을 쓰는 드라이버의 뷰·루틴·트리거 정의. 메타 모델(`getViewDDL`, `getProcedureDDL`, `getTriggerDDL`)이 읽은 글을 개체에 두고, 새로 읽기 옵션이면 버리고 다시 읽는다(아래 "Generic 모델의 정의") |
| `ext.h2` | `H2MetaModel.getViewDDL` | 사용자 스키마 뷰의 정의 행이 없으면 오류를 올린다. H2 2.x는 질의와 열 이름으로 `CREATE FORCE VIEW` 문을 만든다(아래 "H2 뷰") |
| `ext.h2` | `H2View`, `H2ViewManager` | H2 뷰(`H2MetaModel.createTableOrViewImpl`가 만듦)의 객체 관리자. Modify 글은 정의 글 머리의 `CREATE`에 `OR REPLACE`를 붙인다(아래 "H2 뷰") |
| `ext.h2` | `H2TableManager.isIncludeIndexInDDL`, `H2MetaModel.isConstraintIndex` | 테이블 DDL에서 제약(기본 키·고유·외래 키)이 만든 인덱스를 뺀다(아래 "H2 표의 제약 인덱스") |
| `ext.h2` | `H2RoutineAlias.getObjectDefinitionText`, `H2MetaModel.prepareRoutinesStatement` | 새로 읽기 옵션이면 루틴 목록과 같은 보기에서 그 별칭의 행을 다시 읽고, 행이 없으면 오류를 올린다(아래 "H2 루틴") |
| `ext.sqlite` | `SQLiteUtils.readMasterDefinition` | 표·뷰·트리거·인덱스의 정의(`sqlite_master`의 글)를 읽지 못하면 오류를 올리고, 이름으로 찾은 개체의 행이 없으면 "definition not found" 오류다(아래 "SQLite 정의") |
| `ext.cubrid` | `CubridMetaModel.getViewDDL` | 뷰의 정의(`show create view`)를 읽지 못하면 오류를 올리고, 행이 없으면 "definition not found" 오류다(아래 "CUBRID 뷰") |
| `ext.oracle` | `OracleMaterializedView`, `OracleView`, `OracleJavaClass`, `OracleTablespace`, `OracleProcedurePackaged`, `OracleUtils.getDDL`·`getSource` | Oracle 구체화된 뷰·뷰·Java 클래스·테이블스페이스·패키지 안 루틴의 정의를 읽지 못하거나 서버가 글을 주지 않으면 오류 글·자리 글을 정의로 두거나 돌려주지 않고 오류를 올린다. 원본이 정말 없는 Java 클래스(클래스 파일에서 올린 것)는 카탈로그로 가려 그 답을 둔다(아래 "Oracle 개체의 정의") |
| `ext.oracle` | `OracleUtils.getSource`·`checkSourceObjectExists` | 원본 보기에 줄이 없으면 카탈로그(`ALL_OBJECTS`)로 가른다. 개체(패키지·형식은 명세)가 없으면 "… not found" 오류, 있으면 전처럼 null(본문 없는 패키지·형식)이다(아래 "Oracle 원본과 의존 DDL") |
| `ext.oracle` | `OracleUtils.getDDL`의 의존 DDL 읽기, `OracleUtils.makeReadErrorComment`, `OracleUser.addGrantedDDL`, `OracleView.loadAdditionalInfo` | 테이블의 인덱스·제약·외래 키·트리거·권한·열 설명과 사용자의 권한을 읽지 못하면 한 줄 주석(`ORA-31608`은 "없음"이라 빈 글), 사용자 DDL의 `CREATE USER`가 없으면 오류, 뷰의 `ALL_VIEWS` 대체 글과 추가 정보(형식·OID·상위 뷰)는 행이 없으면 비움(아래 "Oracle 원본과 의존 DDL"). 할당량 블록 끝의 `/` 줄은 뺌(아래 "Oracle 사용자 DDL의 끝") |
| `ext.oracle` | `OracleUtils.invokeDBMSMetadataGetOtherSchemaTriggerDDL` | 다른 스키마가 표에 만든 트리거를 표 주인의 트리거 다음에 트리거마다 `GET_DDL`로 쓴다. 읽지 못하면 `-- Triggers:` 한 줄 주석(아래 "Oracle 원본과 의존 DDL") |
| `ext.oracle` | `OracleProcedureStandalone`, `OracleTrigger`, `OracleDataType`, `OraclePackage`, `OracleProcedurePackaged`의 `getObjectDefinitionText` | 새로 읽기 옵션이면 원본 보기에서 읽은 정의(패키지·형식은 본문도, 패키지 안 루틴은 패키지 본문도)를 버리고 다시 읽는다. 편집기가 넣은 글은 둔다(아래 "새로 읽기") |
| `ext.oracle` | `OracleView`, `OracleMaterializedView`의 `getObjectDefinitionText` | 새로 읽기 옵션이면 `DBMS_METADATA`로 읽은 글을 버리고 다시 읽는다. 새 개체의 틀과 편집기가 넣은 글은 둔다(아래 "새로 읽기") |
| `ext.oracle` | `OracleDataType.getExtendedDefinitionText`, `OracleDataTypeManager.createOrReplaceProcedureQuery` | 형식 본문을 `CREATE OR REPLACE TYPE BODY 스키마.이름`으로 읽고, 관리자는 이미 `CREATE`로 시작하는 본문에 또 붙이지 않는다(아래 "Oracle 형식 본문") |

## 설계 결정

- **주석의 자리.** 제약·검사 제약·외래 키는 `CREATE TABLE` 문 안에 선언된다. 문 단위의 주석은 문 안에 둘 수 없고, 드라이버마다
  `CREATE TABLE`을 만드는 방식(`addStructObjectCreateActions` 재정의)이 달라 그 안에 넣으면 드라이버마다 고쳐야 한다. 그래서 읽지 못한 묶음의
  주석은 그 테이블의 문들 바로 앞(삭제 주석 다음, `CREATE TABLE` 앞)에 묶음 순서대로 둔다. DDL을 실행하기 전에 읽히는 자리다. 외래 키만 쓰는
  부분(순환 참조 테이블의 "foreign keys" 단락)은 그 단락 안의 제자리에 둔다.
- **이름.** `Constraints`, `Check constraints`, `Foreign keys`, `Indexes`. 개체 하나가 실패하면 `Index 이름`, `Foreign key 이름`.
- **오류를 DDL 탭 전체의 오류로 올리지 않는다.** 읽은 부분(열, 다른 묶음)까지 버리지 않기 위해서다. 열 목록을 읽지 못하는 것은 전처럼 오류가
  올라가 DDL 탭이 오류를 보인다(말없이 빠지는 것이 아니다).
- **키·외래 키의 열을 읽지 못하면 DDL을 멈춘다(결함 514, 사용자 결정 2026-12-19 "오류로 멈추는 방향").** 빈 열 목록은 빠진 것이 아니라 틀린
  문이다. 키·외래 키는 `CREATE TABLE` 문 안(또는 그 테이블의 `ALTER TABLE`)에 선언되어 주석을 둘 수 없고, 선언을 빼면 그 묶음을 말없이 줄인다.
  그래서 묶음을 읽지 못한 경우(위 주석)와 달리 DDL 전체가 오류다.
  - 열이 없다는 것만으로도 멈추는 경우: DB에서 읽은(`isPersisted`) 키(고유 종류)·외래 키. 번들된 드라이버는 키·인덱스의 열을 목록과 함께 읽어
    두므로(`getAttributeReferences`는 서버를 읽지 않음) 열 읽기 오류보다 이쪽이 실제로 생긴다: 열 목록을 읽어 둔 뒤 다른 연결이 새 열과 그 열의
    키·외래 키·인덱스를 더하면 새 열이 캐시에 없어 그 열이 건너뛰어진다. 외래 키의 참조 테이블을 모르면(`<?>`)도 같다. 편집기의 새 키는 열을 고르기
    전에 빈 목록일 수 있어 멈추지 않고, 검사 제약은 열 목록이 없어도 되는 종류다.
- **인덱스는 주석(사용자 결정 2026-12-19 "인덱스만 주석").** 인덱스는 `CREATE TABLE` 뒤의 따로 선 문이라 그 자리에 주석을 두어도 나머지 DDL이
  맞다. DB에서 읽은 인덱스의 열을 읽지 못하거나 열이 없으면 그 문 대신 결함 511과 같은 꼴의 주석(`-- Index 이름: 이유`)을 쓴다. 이유는 읽기
  오류면 그 글, 오류 없이 열이 없으면 읽기 실패라고 하지 않는 짧은 글(`no columns to write (an expression index, or columns not read yet; refresh
  the table)`)이다. 열이 없는 경우는 오래된 캐시 말고도, 모델에 식 열이 없는 드라이버의 식 인덱스(Generic 모델의 Firebird `COMPUTED BY`처럼
  `getIndexInfo`가 열 이름을 주지 않는 것, `IndexCache.fetchObjectRow`가 그 행을 버림)가 있다.
  - 주석은 `SQLIndexManager`가 쓴다. 테이블 DDL에서 인덱스 문은 `getTableDDL`의 묶음 잡기 밖(`command.getPersistActions`)에서 만들어지므로,
    인덱스 문을 만드는 곳에서 쓰면 테이블 DDL과 인덱스 하나의 DDL이 같은 결과가 된다. PostgreSQL 관리자는 서버 정의 글을 쓰지 못하면 `super`로
    와서 같은 주석을 받는다. SQL Server 관리자는 `super`로 가지 않고 인덱스 문을 스스로 쓰므로 같은 꼴의 주석을 스스로 쓴다(결함 516, 아래).
  - 인덱스 하나의 DDL: 이 관리자에서 나오는 곳(스크립트 개체가 아닌 인덱스에 대한 Agent의 DDL 도구, `DBStructUtils.generateObjectDDL`)은 같은
    주석이다. 무엇이 빠졌고 왜인지를 보이고, 테이블 DDL 안의 같은 인덱스와 글이 같다. 인덱스 노드의 DDL 보기와 Generate SQL ▸ DDL은 이 관리자를
    지나지 않고 인덱스 자신의 정의 글(`getObjectDefinitionText`, SQL Server·PostgreSQL·Oracle은 서버에서 읽음)을 쓰므로 `()`가 나오지 않고, 읽지
    못하면 서버 글·번호가 있는 오류 창이다. Generic 모델의 인덱스는 스크립트 개체가 아니라 DDL 보기가 없다.
  - 새 인덱스(편집기)는 주석으로 바꾸지 않는다. 저장은 주석 동작을 건너뛰므로 인덱스가 말없이 만들어지지 않는다. 읽기 오류는
    `ColumnsReadException`으로 멈추고, 열을 고르기 전의 빈 목록은 전처럼 쓴다.
  - **`DBRuntimeException`에 담는 이유.** `getNestedDeclaration`, `NestedObjectCommand.getNestedDeclaration`, 인덱스의 `addObjectCreateActions`는
    `throws DBException`이 없고 `ext.*`의 재정의·호출이 수십 곳이다. 검사 예외를 더하면 그 번들을 모두 고쳐야 한다. 선언은 모두 명령의
    `getPersistActions` 안에서 만들어지고 그 메서드는 `DBException`을 던지므로, 거기서 꺼내 원래 오류로 올린다. 오류 원인(`cause`)은 그대로라
    오류 창의 서버 글·오류 번호가 남는다.
  - **결함 511의 묶음 잡기와의 관계.** 테이블 DDL의 선언은 `getTableDDL`의 묶음 잡기 밖(`command.getPersistActions`)에서 만들어지므로 그 오류는
    잡히지 않고 올라간다. 외래 키만 쓰는 경우(`OPTION_DDL_ONLY_FOREIGN_KEYS`)만 외래 키 하나하나의 명령을 묶음 잡기 안에서 실행하므로, 그 두 잡기
    앞에서 `ColumnsReadException`을 다시 던진다. 그 밖의 `DBException`(목록을 읽지 못함)은 전처럼 주석이다. 스키마 비교의 스크립트 생성
    (`SchemaScriptGenerator.render`)도 `getPersistActions`의 오류를 올린다.
- **SQL Server 드라이버의 같은 꼴(결함 516, 같은 사용자 결정).**
  - **인덱스.** `SQLServerIndexManager`는 DB에서 읽은 인덱스의 정의 글을 읽지 못하면 로그만 남기고 모델로 썼다. 모델에는 필터(`WHERE`)와 옵션이
    없어 `x_v_fx (v)`처럼 필터가 빠진 문이 완전해 보였다. 정의 글이 없는 인덱스(비클러스터형 columnstore: 모든 열이 포함 열이라 정의 질의의 키
    열 조인이 비고, 인덱싱된 뷰)를 모델로 쓸 때 열 캐시에 없는 열이 있으면 내부 오류(NPE)로 DDL이 통째로 실패했다. 둘 다 그 문 대신 주석이다.
    이유는 정의 질의의 오류가 `Error reading index definition`만 담고 서버의 글과 번호는 원인(`SQLException`)에 있으므로 원인으로 만든 글
    (`SQL Error [1222] [S0051]: Lock request time out period exceeded.`)이다. 공통 관리자의 부분 이름(`SQLTableManager.PART_INDEX`)과 열 없음 글
    (`SQLIndexManager.NO_COLUMNS`)은 `ext.mssql`에서 보이지 않아 같은 글을 상수로 두었다. 열 없음 글은 식 인덱스가 SQL Server에 없어 그 말을
    뺐다. 키 열이 하나도 없는 DB의 인덱스(` ()`)는 서버 데이터로는 생기지 않는다(캐시에 없는 열도 인덱스 열 행으로 둠). 새 인덱스(편집기)는
    서버를 읽지 않아 읽기 오류가 없고 전처럼 쓴다. 인덱스 바꾸기는 지우는 문과 다시 만드는 문이라, 주석이 되면 저장이 주석을 건너뛰어 인덱스만
    지워진다. 그래서 다시 만드는 문을 먼저 만들고, 쓸 수 없으면 지우기 전에 오류로 멈춘다.
  - **빠지던 키·외래 키(근본 원인: 오래된 다른 캐시).** 키 목록(`UniqueConstraintCache`)은 `sys.key_constraints`를 새로 읽지만 키의 인덱스는
    테이블의 인덱스 캐시(`getIndex(id)`)에서 찾는다. 외래 키(`ForeignKeyCache`)는 참조하는 스키마·테이블·인덱스를 각 캐시에서 찾는다. 앞의 캐시를
    읽어 둔 뒤 다른 연결이 키나 참조 대상을 만들면 찾지 못하고, 캐시는 그 키·외래 키를 `null`로 돌려 목록에서 뺐다(디버그 로그
    `Index '2' not found in table …`, `Ref index 2 not found in table …`, `Ref table … not found in schema dbo`). 그래서 DDL과 Keys·Foreign Keys
    목록에서 말없이 없었다. 테이블 새로 고침은 세 캐시를 함께 비우므로 새로 고치면 맞다. 고친 것: 키는 인덱스 없이, 외래 키는 참조 키 없이
    둔다. 목록에 보이고, DDL은 결함 514의 규칙으로 멈춘다(`Can't read the columns of k_a_uk in chr_516.dbo.k`). 외래 키는 참조 테이블을 모르면 열
    행도 버린다(참조 열이 없는 열 행은 그 열로 조인하는 곳, 예: `SQLUtils`의 조인 글이 `null`을 다룬다는 보장이 없음). 그래서 외래 키의 오류는
    `referenced columns`가 아니라 `columns`라고 한다. 다른 캐시를 다시 읽는 방법은 쓰지 않았다: 키 목록을 읽을 때마다 인덱스 캐시를 비우면 이미
    보이는 인덱스 개체가 바뀌고, 오래된 열 캐시(결함 514)처럼 테이블 새로 고침이 맞는 해결이다.
  - **IDENTITY·외부 테이블.** 열 선언의 IDENTITY(시작값·증가값을 따로 읽음)와 외부 테이블의 `WITH (LOCATION, DATA_SOURCE, FILE_FORMAT)`은 읽지
    못하면 로그만 남기고 빠져 보통 열·보통 테이블처럼 보였다. `CREATE TABLE` 안이라 주석을 둘 수 없어 키의 열처럼 멈춘다. `ColumnsReadException`의
    `columns` 자리에 `identity`, `external table options`를 넣는다(그 Javadoc은 `COLUMNS`·`REFERENCED_COLUMNS`만 적고 있음).
  - **테이블 형식.** 테이블 형식(`CREATE TYPE … AS TABLE`)의 정의를 읽지 못하면 로그만 남기고 `-- DROP TYPE tt;`만 돌려주었다. 오류를 올린다.
  - **쓰이지 않던 `SQLServerTableManager.addExtraDDLCommands`.** 매개변수가 raw `StructCreateCommand`라 공통 메서드를 재정의하지 않았고(브리지
    메서드 없음, `javap`로 확인), 한 번도 불리지 않았다. 불렸더라도 공통 DDL의 검사 제약 묶음과 같은 개체를 더할 뿐이다. 지웠다(DDL은 같음).
- **MySQL·MariaDB 개체의 정의(결함 535).** 트리거(`MySQLTrigger`)와 MariaDB 시퀀스(`MySQLSequence`)는 정의(`SHOW CREATE TRIGGER`,
  `SHOW CREATE SEQUENCE`)를 읽다 오류가 나면 `-- ` + 서버 글을, 프로시저·함수(`MySQLProcedure`, `SHOW CREATE PROCEDURE/FUNCTION`)는 서버 글
  그대로를 정의 필드에 두고 오류를 올렸다. 처음 연 DDL 탭은 오류를 보였지만 새로 고치기 전의 다음 읽기(DDL 탭을 다시 열기, Generate SQL ▸ DDL,
  Modify)는 그 글을 개체의 정의로 썼고, 다른 연결이 개체를 다시 만든 뒤에도 그 글이 남았다. 루틴의 Modify는 `DROP PROCEDURE IF EXISTS` 뒤에 그
  글을 본문으로 둔 스크립트라, 실행하면 다시 만든 루틴을 지우고 만들기는 구문 오류로 실패한다. 오류 글이 여러 줄이면 둘째 줄부터는 주석 밖에 남는다.
  - 정의 필드를 비운 채 오류만 올린다. 같은 번들의 뷰(`MySQLView`: 읽기를 마친 표시를 하지 않음)와 MariaDB 패키지(`MySQLPackage`)가 하던 것이다.
    다음 읽기가 서버에서 다시 읽어, 개체가 없으면 같은 오류를, 다시 만들어졌으면 지금 정의를 보인다. DDL 탭은 탭 안의 오류 글, Generate SQL ▸
    DDL과 Modify는 오류 창이다.
  - 서버가 행을 주지 않는 경우도 그 자리에 둔 글(트리거·시퀀스의 `-- … definition not found in catalog`, 데이터베이스의
    `-- Database definition is not available`, 표·뷰의 `DDL is not available`)을 정의로 두지 않고 `… definition not found` 오류를 올린다(패키지의
    "not found" 오류와 같은 꼴). 표·뷰의 글은 주석도 아니어서 실행하면 구문 오류였다. MySQL 8.4·MariaDB 11.8은 없는 개체의 `SHOW CREATE`에 오류(1360,
    1146, 1305)를 주어 이 경우를 시험 서버에서 만들 수 없었다(코드로만 확인).
  - 테이블 DDL의 한 줄 주석(`makeReadErrorComment`)으로 바꾸지 않았다. 이 정의들은 개체 하나의 DDL이라 이어 쓸 나머지가 없고, 주석을 정의로 두면
    위처럼 Modify의 본문이 된다. MySQL 데이터베이스 DDL은 안의 개체를 쓰지 않는다(`OPTION_INCLUDE_NESTED_OBJECTS` 자리가 비어 있음).
  - 뷰(`MySQLView`, 결함 538)도 `SHOW CREATE VIEW`가 행을 주지 않으면 정의를 비운 채 읽기를 마친 것으로 두어, 다음 읽기부터 DDL 탭이 오류 없이 빈
    글을 보였다. 이제 읽기를 마친 표시 없이 `View … definition not found` 오류를 올린다(표의 `MySQLTableBase.getDDL`과 같은 글).
- **새로 읽기(결함 538).** DDL 생성기(DDL 탭, DDL 보기, Generate SQL ▸ DDL)와 Modify는 새로 읽기(`OPTION_REFRESH`)를 청한다
  ([postgresql-ddl-after-rename.md](postgresql-ddl-after-rename.md)). MySQL·MariaDB의 트리거·프로시저·함수·뷰·시퀀스·패키지는 이 옵션을 따르지 않고
  처음 읽은 정의를 개체에 두고 썼다. 그래서 다른 연결이 개체를 바꾸거나 지우거나 지우고 다시 만든 뒤에도 노드를 새로 고칠 때까지 처음 정의가 오류 없이
  보였고, Modify는 그 정의로 지우고 다시 만드는 스크립트를 만들었다(다시 만든 개체를 옛 정의로 되돌림). PostgreSQL 루틴·트리거(결함 473)처럼 저장된
  개체는 이 옵션이면 읽어 둔 정의를 버리고 서버에서 다시 읽는다. 지운 개체는 서버의 오류(1360, 1305, 1146 등)가 보이고, 다시 만든 개체는 지금 정의가
  보인다. 저장되지 않은 새 개체의 글(편집기의 틀)은 버리지 않는다. 시퀀스는 DDL 글만 다시 읽고 값(증가값 등)은 다시 읽지 않는다: 속성 창에서 고치고
  아직 저장하지 않은 값일 수 있다.
  - Oracle 독립 프로시저·함수(`OracleProcedureStandalone`), 트리거(`OracleTrigger`), 형식(`OracleDataType`), 패키지(`OraclePackage`)와 패키지 안
    루틴(`OracleProcedurePackaged`)도 원본 보기(`OracleUtils.getSource`)에서 읽은 글을 개체에 두고 이 옵션을 따르지 않았다(결함 546). 다른 세션이
    바꾸거나 지운 개체의 DDL 탭·Generate SQL ▸ DDL이 새로 고칠 때까지 처음 글이었고, 독립 루틴·트리거·패키지의 Modify는 그 글로 개체를 되돌리는
    스크립트를 만들었다. 이제 서버에서 읽은 글은 이 옵션이면 버리고 다시 읽는다. 지운 개체는 결함 544의 "… not found" 오류다. 버리는 것은 원본
    보기에서 읽은 글뿐이다(읽은 표시 `sourceRead`·`declarationRead`·`definitionRead`): 새 개체의 틀과 편집기가 넣은 글(`setObjectDefinitionText`,
    `setExtendedDefinitionText`)은 서버에서 다시 읽을 수 있는 글이 아니어서 두고, 서버에서 다시 읽은 뒤에야 버린다(Generic 모델 루틴의 결함 540과
    같은 규칙).
    - 본문을 읽는 `getExtendedDefinitionText`는 옵션을 받지 않는다. DDL 생성기와 Modify(`SourceScripts.generateAlter`, 패키지 관리자)는 명세를
      새로 읽기로 먼저 읽고 본문을 읽으므로, 패키지·형식은 명세를 새로 읽을 때 본문도 함께 버린다.
    - 패키지 안 루틴은 패키지 본문에서 잘라 낸 글이다. 새로 읽기 옵션이면 잘라 둔 글과 패키지가 읽어 둔 명세·본문(`OraclePackage.forgetReadSource`,
      편집기가 넣은 글은 둠)을 버리고 지금 본문에서 다시 자른다.
    - 새로 읽기마다 원본 보기를 한 번 더 읽는다(DDL 탭을 열 때마다, Generate SQL, Modify, 스키마 DDL의 루틴·트리거·형식).
    - 형식에는 Modify가 없다(`SourceScripts.appliesModify`는 루틴·뷰·트리거·패키지만). 형식 관리자의 저장 글은 편집기가 넣었거나 앞서 읽은 글이다.
  - Oracle 뷰(`OracleView`)와 구체화된 뷰(`OracleMaterializedView`)도 `DBMS_METADATA`로 읽은 DDL 글을 개체에 두고 이 옵션을 따르지 않았다(결함
    549). DDL 형식이 바뀔 때만 다시 읽었다. 그래서 다른 세션이 다시 만든 뷰의 DDL 탭·Generate SQL ▸ DDL이 노드를 새로 고칠 때까지 옛 질의와 옛 열
    목록이었고(`DBMS_METADATA` 글은 열 목록을 함께 쓴다), 이 글을 쓰는 뷰의 Modify 글도 옛 글이라 실행하면 다시 만든 뷰를 되돌렸다. 이제
    서버에서 읽은 글은 이 옵션이면 버리고 다시 읽는다(읽은 표시 `viewTextRead`·`queryRead`). 지운 뷰는 `DBMS_METADATA`의 오류(ORA-31603)다. 새
    개체의 틀(`setViewText`, 관리자의 `setObjectDefinitionText`)과 편집기가 넣은 글은 버리지 않는다. 바뀌지 않은 뷰는 같은 형식으로 다시 읽으므로
    글이 전과 같다.
  - 뷰의 열 목록(Columns 탭)과 `ALL_VIEWS` 대체 글(`DBMS_METADATA`가 거절하는 계정)의 열 목록은 열 캐시에서 오므로 다시 읽지 않는다. 대체 글의
    질의(`ALL_VIEWS.TEXT`)는 읽을 때마다 새로 읽어, 다른 세션이 열을 바꿔 다시 만든 뷰의 대체 글은 새로 고칠 때까지 새 질의에 옛 열 목록이다
    (`(ID,NAME)` 다음에 세 열의 질의, 실행하면 ORA-01730). 오래된 열 캐시는 노드 새로 고침으로 푼다는 결정(결함 514·516: 다른 캐시를 읽을 때마다
    비우면 이미 보이는 개체가 바뀜)을 따라 새로 읽기에서 열 캐시를 비우지 않았다. 아래 "남은 것".
  - 이벤트(`MySQLEvent`, 결함 543)는 서버의 글(`SHOW CREATE EVENT`)이 아니라 이벤트 목록 행(`information_schema.EVENTS`)의 값으로 글을 만든다.
    새로 읽기 옵션이면 목록과 같은 보기에서 그 이벤트의 행을 다시 읽어 값을 바꾼 뒤 글을 만든다(H2 별칭과 같은 방법). 행이 없으면(지운 이벤트)
    `Event … definition not found` 오류를 올리고 읽어 둔 값은 그대로 둔다. 글의 꼴은 전과 같다: 서버의 글로 바꾸면 바뀌지 않은 이벤트의 DDL도
    달라진다(`DEFINER`, DB 없는 이름). 값을 다시 읽으므로 속성 창의 값도 서버의 지금 값이 된다. 속성 창의 변경은 저장하거나 되돌리고 끝나
    (`ObjectPropertyEdits`) 저장하지 않은 값이 개체에 남지 않는다. 이벤트에는 Modify가 없다(`SourceScripts.appliesModify`는 루틴·뷰·트리거·패키지만).
- **MySQL·MariaDB 뷰의 이름(결함 538).** `SHOW CREATE VIEW`는 저장된 질의를 세션의 현재 DB에 맞춰 다시 쓴다. MySQL 8.4는 현재 DB의 이름을 모두 뺀다
  (다른 DB의 뷰라도: 현재 DB가 `chr_538`이면 `chr_538x.v_far`의 질의가 `from v_a`). MariaDB 11.8은 현재 DB가 뷰의 DB이면 그 DB의 이름과 뷰 이름의 DB를
  뺀다(`VIEW v_b AS … from v_a`). 현재 DB가 없는 세션에서는 둘 다 모든 이름에 DB를 붙인다. 앱은 이 글을 메타 세션에서 읽고, 그 세션의 현재 DB는
  연결의 기본 DB다. 그래서 연결의 기본 DB에 걸린 이름이 빠진 DDL이 나왔고, 그 글을 다른 DB의 쿼리 창에서 실행하면 이름을 그 DB에서 찾아 실패하거나
  (1146) 뷰가 그 DB에 만들어졌다(아래 "확인 (2026-12-20, 결함 538)").
  - 고친 것: 질의는 서버가 저장한 질의(`information_schema.VIEWS.VIEW_DEFINITION`, 같은 메서드가 이미 읽던 행)를 쓴다. 이 글은 세션의 현재 DB와
    관계없이 읽는 표·뷰를 모두 `` `DB`.`이름` ``으로 쓴다(MySQL은 열도 `` `DB`.`표`.`열` ``, 현재 DB 없는 `SHOW CREATE VIEW`와 같은 글). 뷰 이름은
    `` `DB`.`뷰` ``로 쓴다. 알고리즘과 확인 옵션(`WITH CASCADED|LOCAL CHECK OPTION`)은 저장된 질의에 없어 전처럼 `SHOW CREATE VIEW`의 글에서 가져온다.
    저장된 질의가 비면(읽을 권한이 없는 경우) 전처럼 `SHOW CREATE VIEW`의 글을 쓴다.
  - 메타 세션의 현재 DB를 바꾸거나 DB 없는 세션을 따로 여는 방법은 쓰지 않았다. 메타 세션은 다른 읽기와 함께 쓰이고, 현재 DB를 비우는 문은 없으며
    (`USE`는 DB 이름을 받음), 뷰마다 연결을 여는 것은 무겁다.
  - 연결의 기본 DB가 아닌 DB의 뷰는 MariaDB에서 글이 전과 같다. 연결의 기본 DB의 뷰(두 서버)와 MySQL의 다른 DB 뷰는 이름에 DB가 붙는다(의도한 변경).
    표의 DDL(`SHOW CREATE TABLE`)은 서버가 표 이름에 DB를 붙이지 않아 전처럼 그 표의 DB에서 실행하는 글이다.
- **MySQL·MariaDB 뷰의 정의자와 보안 방식(작업 1452).** 정의 글에 `DEFINER`와 `SQL SECURITY`가 없었다. 서버는 `CREATE OR REPLACE VIEW`에 이 절이 없으면
  접속한 계정을 정의자로, `SQL SECURITY DEFINER`를 보안 방식으로 정한다. 그래서 Modify로 질의만 고쳐 저장해도 부르는 사람의 권한으로 읽던
  뷰(`INVOKER`)가 저장한 계정의 권한으로 읽는 뷰가 되었다. 스키마 비교는 이 절만 다른 뷰를 같다고 했고, 대상에 없는 뷰를 접속한 계정의 것으로 만들었다.
  - 이제 `SHOW CREATE VIEW` 글의 두 절을 그대로 쓴다. 같은 글을 쓰는 DDL 탭, Generate SQL ▸ DDL, Modify, 스키마 비교, Agent의 DDL에 모두 나온다.
    프로시저·함수·트리거·이벤트의 글은 전부터 `DEFINER`를 담았다.
  - 그 정의자를 쓸 권한이 접속한 계정에 없으면 저장은 서버의 오류로 끝나고 뷰는 그대로다. 절을 빼고 다시 보내지 않는다. 자기를 정의자로 하려면
    Modify의 글에서 `DEFINER` 절을 지운다.
  - 스키마 비교는 정의자나 보안 방식만 다른 뷰도 다르다고 한다(전부터 프로시저가 그랬다). 계정 이름이 다른 두 서버를 비교하면 그런 뷰가 나온다.
  - 머리 글은 따옴표로 묶은 이름을 통째로 넘기며 찾는다. 정의자의 이름에 `` VIEW ` ``나 `SQL SECURITY`가 들어 있을 수 있다.
- **MySQL·MariaDB 뷰의 확인 옵션(결함 543).** 뷰의 확인 옵션 속성(`MySQLView.CheckOption`, 속성 창의 Check Option)은
  `information_schema.VIEWS.CHECK_OPTION`(`NONE`·`CASCADED`·`LOCAL`)을 `valueOf`로 읽는데, 상수 이름이 `CASCADE`라 `CASCADED`에서 실패했다(경고
  로그만 남음). 그래서 `WITH CASCADED CHECK OPTION` 뷰의 Check Option이 비었고, 새로 읽어도 앞의 값이 남아 `LOCAL` 뷰를 다른 연결이 `CASCADED`로
  다시 만들면 `LOCAL`로 보였다.
  - 상수 이름을 서버의 값과 같은 `CASCADED`로 바꿨다. 속성 창의 값과 고를 수 있는 값도 서버가 쓰는 말(`NONE`·`CASCADED`·`LOCAL`)이 된다. 코드에서
    이 상수를 이름으로 쓰는 곳은 이 클래스의 읽기와 관리자의 `NONE` 비교뿐이다.
  - 정의 글(`SHOW CREATE VIEW`에서 만든 글)은 끝에 서버의 확인 옵션 절을 가진다. 관리자(`MySQLViewManager.createOrReplaceViewQuery`)는 그 뒤에
    속성의 절을 또 붙여, `LOCAL` 뷰(와 다시 만든 뷰)의 Modify 글과 속성 창의 Check Option 변경 글이 절을 두 번 써서 1064 구문 오류였다. `NONE`으로
    바꾸면 붙이지 않을 뿐 글의 절이 남아 아무것도 바뀌지 않았다. `CASCADED` 뷰는 속성이 비어 우연히 한 번이었다(위 수정만 하면 두 번이 됨).
  - 이제 속성이 절을 정한다. 글 끝의 절이 속성과 같으면 글을 그대로 쓰고(Modify 글은 전과 같은 바이트), 다르면 그 절을 빼고 속성의 절을 붙인다
    (`NONE`이면 붙이지 않음). 속성 값이 없는 새 뷰는 전처럼 글을 그대로 쓴다. 글 끝 절의 꼴은 `MySQLView.CHECK_OPTION` 하나를 함께 쓴다.
  - 절을 정의 글에서 빼고 속성으로만 붙이는 방법은 쓰지 않았다. DDL 탭·Generate SQL ▸ DDL은 정의 글을 그대로 보이므로 그 글에도 절이 있어야 한다.
  - `CHECK_OPTION`이 NULL이면 `valueOf(null)`의 NullPointerException이 잡히지 않아 뷰의 속성 읽기(속성 창, DDL, Modify)가 깨졌다(결함 545). 이제
    NULL과 모르는 값은 모르는 확인 옵션(빈 값)으로 읽고 앞의 값을 남기지 않는다. 빈 값이면 관리자는 정의 글의 절을 그대로 쓴다(`NONE`으로 읽으면
    Modify가 글의 절을 뺄 수 있다). MySQL 8.4의 이 열은 NULL을 허락하지만(`information_schema.VIEWS`는 `mysql.tables.view_check_option`을 그대로 보임)
    뷰의 행에는 늘 값이 있고 권한과 관계없다(권한은 `VIEW_DEFINITION`만 비움). MariaDB 11.8은 `NOT NULL`이다. `sys` 뷰(MySQL 100개, MariaDB 101개)와
    기본 표가 지워진 뷰도 값이 있었다. 그러니 번들된 서버에서는 생기지 않고, MySQL 모델을 쓰는 다른 서버를 위한 막음이다.
- **MySQL·MariaDB 이벤트의 속성 변경(결함 545).** 속성 창(과 Object Details 속성 탭)의 이벤트 값 변경(`MySQLEventManager.addObjectModifyActions`)은
  개체의 모든 값으로 모든 절(일정, ON COMPLETION, 상태, 설명, 본문)을 쓰는 `ALTER EVENT`였다. 다른 연결이 일정·본문·상태를 바꾼 뒤 노드를 새로
  고치지 않고 설명 하나만 바꾸면, 그 글이 처음 읽은 일정·본문·상태로 되돌렸다(오류 없음). 이벤트의 Object Details(DDL 탭)가 열려 있으면 값을
  바꾼 알림에 DDL 탭이 행을 다시 읽어(결함 543의 새로 읽기) 개체의 값이 서버 값으로 돌아가, 미리 보기 뒤 실행 때 다시 만든 글은 바꾼 값이 아닌
  서버 값이었다. 미리 보기에는 바꾼 값이 보이고 실행은 오류 없이 끝나지만 아무것도 바뀌지 않았다.
  - 이제 바뀐 속성의 절만 쓴다(MariaDB 시퀀스 관리자와 같은 방법). 절의 값은 명령의 값(사용자가 넣은 값)이고 절의 순서는 서버의 문법 순서다(ON
    SCHEDULE, ON COMPLETION, ENABLE/DISABLE, COMMENT). 순서가 다르면 1064다. 설명은 `COMMENT '…'`(빈 값은 `COMMENT ''`로 지움), ON COMPLETION은
    `PRESERVE`·`NOT PRESERVE`, 상태는 목록 행의 값(`ENABLED`·`DISABLED`·`SLAVESIDE_DISABLED`·`REPLICA_SIDE_DISABLED`, 대소문자 무관)을 DDL 글과 같은
    `ENABLE`·`DISABLE`·`DISABLE ON SLAVE`로 쓴다. 그 밖의 값은 서버에 보내지 않고 오류다(전에는 모르는 상태가 모두 `DISABLE ON SLAVE`였다).
    `DISABLE ON SLAVE`는 MySQL 8.4에서 경고 1287(곧 없어짐)과 함께 받아들여지고 `DISABLE ON REPLICA`는 MariaDB 11.8도 받지만, 예전 서버를 위해 DDL
    글과 같은 꼴을 둔다.
  - 일정: 서버는 `ON SCHEDULE`을 받으면 일정 전체를 바꾼다. STARTS가 빠지면 지금 시각이 되고, ENDS가 빠지면 MySQL은 지우고 MariaDB는 둔다(두
    서버에서 확인). 그래서 간격 값(Interval Value)이나 단위(Interval Field) 하나만 바꿔도 `ON SCHEDULE EVERY 값 단위` 다음에 STARTS·ENDS를 쓰고, 사용자가
    바꾸지 않은 조각은 서버의 지금 값이다(`MySQLEvent.readCurrent`, 목록 행을 새로 읽어 새 개체로 만들고 개체의 값은 그대로 둠). 다른 연결이 STARTS를
    옮긴 뒤 간격 값만 바꿔도 STARTS가 되돌려지지 않는다. 값이나 단위가 없으면(한 번 실행하는 이벤트) 오류다. 한 번 실행과 되풀이 사이의 전환은 이벤트
    속성 대화상자(`MySQLEventDialog`)가 한다. 단위가 둘인 간격(`HOUR_MINUTE` 등)의 값은 서버가 따옴표를 붙여 주고(`'1:30'`) 그대로 쓴다. 따옴표 없이
    넣은 값(`3:45`)은 따옴표를 붙인다(전에는 1064).
  - Body 속성(`EVENT_BODY`)은 본문의 언어(늘 `SQL`)라 바꾸는 절이 없다. 고칠 수 있게 두면 값이 서버에 가지 않으므로 고칠 수 없는 속성으로 바꿨다(전에는
    고치면 모든 절을 다시 쓰는 글이 나왔다). 이름은 전처럼 고칠 수 없어(이름 바꾸기 명령 없음) `RENAME TO`는 나오지 않는다. 본문(`DO`)은 속성이 없다.
  - 일정 절과 상태 절은 DDL 글(`MySQLEvent.getObjectDefinitionText`)과 함께 쓴다(`appendSchedule`, `getStatusClause`). DDL 글은 바이트가 같다.
  - 정의 글(`objectDefinitionText`)의 변경은 전처럼 그 글을 `ALTER EVENT`로 바꿔 쓴다. 속성 변경의 글에는 `USE` 줄을 붙이지 않는다: 이벤트 이름에 DB가
    붙어 있고 다른 이름이 없다. 만들기와 정의 글 변경도 `USE` 없이 쓴다(아래 결함 550).
  - `ALTER EVENT`가 성공하면 같은 세션에서 이벤트의 행을 다시 읽는다(`MySQLEvent.readValues`, 시퀀스 관리자와 같음). 속성 창은 서버의 값(바꾼 값과
    다른 연결이 바꾼 값)을 보인다. 실패하면 읽지 않고, 변경은 전처럼 되돌려진다.
- **MySQL·MariaDB 이벤트 속성 대화상자(결함 550).** 이벤트 폴더의 새 이벤트와 이벤트 속성 창(`MySQLEventDialog`, 문은 `MySQLEventDefinition`)과
  이벤트 관리자의 만들기·정의 글 변경에 결함 545에서 본 것이 있었다.
  - 상태: 창의 상태 칸은 `ENABLED`·`DISABLED`·`SLAVESIDE_DISABLED`만 알았다. MySQL 8.4는 복제본에서 사용 안 한 이벤트를 `REPLICA_SIDE_DISABLED`로
    주므로 칸이 첫 항목(Enabled)에 머물렀고, 상태 절(`statusClause`)은 모르는 값을 `ENABLE`로 썼다. 그래서 그 이벤트의 설명만 바꿔도(바꾸지 않고
    확인만 눌러도) `ALTER EVENT … ENABLE`이 실행돼 이벤트가 켜졌다. 이제 "Disabled on replica" 항목은 서버가 준 이름(MySQL `REPLICA_SIDE_DISABLED`,
    MariaDB `SLAVESIDE_DISABLED`)을 갖고, 그 밖의 상태는 서버의 글 그대로 항목이 되어 골라진다(그대로 두면 상태 절이 없다). 상태 절은 Properties 창의
    변경과 같은 `MySQLEvent.getStatusClause`이고, 알려진 상태(`MySQLEvent.STATUSES`)가 아니면 절을 만들지 않고 멈춘다(`IllegalStateException`, 창이
    그런 값을 새로 고르게 하지 않아 나오지 않는다).
  - 간격 값: 서버는 겹친 단위의 값을 따옴표와 함께 주는데(`'1:30'`, `'2 3'`) 창은 숫자가 아니면 따옴표를 또 붙여 `EVERY '''1:30''' HOUR_MINUTE`를
    썼다. MySQL 8.4·MariaDB 11.8은 이 글을 너그럽게 읽어 저장된 값은 같았지만, 미리 보기와 쿼리 창으로 연 글이 틀린 꼴이었다. 이제 Properties
    창의 변경과 같은 `MySQLEvent.toIntervalValue`(관리자에서 옮김)로 쓴다: 숫자와 이미 따옴표가 있는 값은 그대로, 따옴표 없는 값(`3:45`)은 붙인다.
  - `USE` 쌍: 관리자의 만들기와 정의 글 변경(`makeEventActions`)은 실행 문맥의 기본 DB가 이벤트의 DB와 다르면 `USE <이벤트 DB>` … `USE <기본 DB>`로
    감쌌다. 가운데 문장이 실패하면 명령 묶음은 다음 동작을 실행하지 않아(`AbstractCommandContext.saveChanges`) 세션이 이벤트의 DB에 남았고, 모델의
    기본 DB(`MySQLExecutionContext.getDefaultCatalog`)는 옛 DB라 둘이 어긋났다("기존 세션은 건들지 않게 한다"에 어긋남). 문장은 `USE`가 필요 없다:
    글의 이벤트 이름에 DB가 붙어 있고(`MySQLEvent.getObjectDefinitionText`), 서버는 본문을 이벤트의 DB에서 실행한다(MySQL 8.4에서 다른 DB의
    세션으로 만든 이벤트의 본문 `UPDATE t …`가 이벤트 DB의 `t`를 바꿈). 이제 그 글 하나만 실행한다. Swing에는 이 길에 닿는 화면이 없다(새 이벤트는
    이벤트 창이, 정의 글은 Modify가 이벤트를 다루지 않음).
  - 저장 뒤 DDL 탭: 이벤트의 Object Details가 DDL 탭을 보인 채 속성 창에서 값을 바꾸면, DDL 탭은 값을 객체에 쓸 때의 알림으로 실행 전에 서버의
    행을 다시 읽어(바꾸기 전 값) 그 글을 Refresh까지 보였다. 저장이 성공한 뒤에는 알림이 없었다. 이제 속성 저장이 성공하면 개체의 변경 알림을 한 번
    더 내어(`ObjectPropertyEdits.apply`) 모든 개체의 열린 보기가 다시 읽는다([swing-object-properties.md](swing-object-properties.md) "저장 뒤 다른 보기").
- **MySQL·MariaDB 관리자의 USE 쌍(결함 554).** 결함 550이 이벤트 관리자에서 뺀 `USE <개체 DB>` … `USE <기본 DB>` 쌍이 MariaDB 시퀀스 관리자의 정의 글
  변경과 트리거 관리자의 만들기·고치기에도 있었다. 둘 다 뺐고, 문장은 이름의 DB로 개체의 DB에서 돈다. 어느 세션의 DB도 옮기지 않는다("기존 세션은
  건들지 않게 한다").
  - 시퀀스(`MySQLSequenceManager`): 정의 글(`CREATE OR REPLACE SEQUENCE`)의 변경은 그 글 하나다. 서버의 `SHOW CREATE SEQUENCE` 글에는 DB가 없고
    (`` CREATE SEQUENCE `s1` …``, MariaDB 11.8) 모델이 붙인다(`MySQLSequence.qualifySequenceName`). 관리자는 실행할 글도 이 메서드에 넘겨, 사용자가
    고친 글에 DB가 없어도 시퀀스의 DB에 만든다(DB가 있으면 그대로). 전에는 실행 문맥의 기본 DB가 다르면 쌍으로 감싸, 가운데 문장이 실패하면
    (`AbstractCommandContext.saveChanges`는 다음 동작을 실행하지 않음) 세션이 시퀀스의 DB에 남고 모델의 기본 DB와 어긋났다. Swing에는 이 길에 닿는
    화면이 없다: 정의 속성은 숨은 속성이라 Properties 창에 없고, Modify(`SourceScripts.appliesModify`)는 시퀀스를 다루지 않으며, 다른 Swing 코드는
    정의 속성의 명령을 만들지 않는다. 속성 변경은 `ALTER SEQUENCE`(쌍 없음)다.
  - 트리거(`MySQLTriggerManager`): 글은 `DROP TRIGGER IF EXISTS <db>.<트리거>`와 트리거의 정의 글이다. 정의 글의 트리거 이름에는 DB가 붙어 있고
    (`MySQLTrigger`, MySQL 8.4의 `SHOW CREATE TRIGGER` 글에는 없어 모델이 붙임), 서버는 `ON 표`를 트리거의 DB에서 찾고 본문도 그 DB에서 실행한다:
    다른 DB의 세션에서 `CREATE TRIGGER chr_554.trg … ON t … INSERT INTO lg VALUES (DATABASE())`를 만들면 두 서버 모두 표 `chr_554.t`에 붙고,
    본문은 `chr_554.lg`에 `chr_554`를 쓰며, `DATABASE_COLLATION`은 트리거 DB의 정렬 규칙이다. 그래서 `USE`가 필요 없다. 전에는 쌍이 있었고
    Modify의 쿼리 창 글은 돌아오는 `USE`만 뺐다(창은 트리거의 DB에서 열려 앞의 `USE`는 아무것도 바꾸지 않음). "ALTER 대상 ▸ 클립보드" 글은 쌍을
    그대로 두어, 다른 DB의 창에 붙여 실행하면 창의 세션이 글을 만든 문맥의 기본 DB로 가고, `CREATE TRIGGER`가 실패하면 트리거의 DB에 남았다. 이제 두
    글 모두 쌍이 없다. 돌아오는 `USE`를 빼라는 명령 옵션(`OPTION_SKIP_DEFAULTS_RESTORE`)도 볼 일이 없어 옵션을 받는 메서드를 지웠다.
  - 이벤트 창의 일정 변경 글이 쿼리 창 세션의 시간대를 바꾸던 것도 결함 554에서 고쳤다([swing-job-schedulers.md](swing-job-schedulers.md) "MySQL 이벤트
    시간대").
- **Oracle 개체의 정의(결함 537).** 같은 꼴이 `ext.oracle`에도 있었다. 모두 정의 필드를 그대로 둔 채(또는 아무것도 돌려주지 않고) 오류를
  올린다. 서버가 글을 주지 않은 경우는 MySQL과 같은 꼴의 "… definition not found"(또는 "… not found") 오류다.
  - 구체화된 뷰(`OracleMaterializedView`)는 `DBMS_METADATA`로 DDL을 읽다 오류가 나면 서버 글을 담은 블록 주석(`Error generating materialized
    view DDL: …`)을 정의 필드(`query`)에 두었다. 첫 DDL 탭부터 오류 없이 그 주석을 보였고, 새로 고치기 전에는 다시 만든 뒤에도 남았다.
  - 테이블스페이스(`OracleTablespace`)는 오류를 로그에만 남기고 `-- EMPTY DDL`을 DDL로 두었다(같은 꼴). `OracleUtils.getDDL`(테이블·뷰·구체화된
    뷰)도 `DBMS_METADATA`가 행을 주지 않으면 `-- EMPTY DDL`을 돌려주었다(뷰·구체화된 뷰는 그 글을 정의로 둠). `SELECT DBMS_METADATA.GET_DDL(…)
    FROM DUAL`은 늘 행을 주고 없는 개체는 ORA-31603이라 행이 없는 경우는 시험 서버에서 만들 수 없었다(코드로만 확인).
  - 뷰(`OracleView`)는 `DBMS_METADATA`가 거절하면(다른 스키마의 뷰를 `SELECT_CATALOG_ROLE` 없이 읽을 때 ORA-31603) `ALL_VIEWS`의 글로
    `CREATE OR REPLACE VIEW`를 만든다(그대로 둠). 둘 다 글을 주지 않으면(지워진 뷰) `-- Oracle view definition is not available`을 정의로
    돌려주었다. 이제 `DBMS_METADATA`의 오류를, 오류 없이 글이 없었으면 "definition not found" 오류를 올린다.
  - Java 클래스(`OracleJavaClass`)는 원본 보기(`DBA_SOURCE`·`ALL_SOURCE`)에 줄이 없으면 `-- No source code found for Java class 이름`을 원본
    필드에 두었다. 지운 클래스도 그 글이었고 다시 만든 뒤에도 남았다. 원본은 클래스 이름이 아니라 `ALL_JAVA_CLASSES.SOURCE`가 가리키는
    `JAVA SOURCE`의 글이다(`CREATE JAVA SOURCE NAMED "SrcY" AS public class JY`의 `SOURCE`는 `SrcY`). 전에는 클래스 이름으로 찾아 이름이 다른
    원본이 있어도 "없음"이었다. 줄이 없으면 카탈로그로 가른다.
    - 클래스 행이 없으면 "Java class … not found" 오류.
    - 그 `SOURCE`라는 `JAVA SOURCE`가 있는데 줄을 읽지 못했으면 "Source … of Java class … not found" 오류.
    - 없으면 클래스 파일에서 올린 클래스(`CREATE JAVA CLASS USING BLOB`, loadjava의 `.class`)라 원본이 정말 없다. 전과 같은 주석을 원본으로
      둔다. 시험 서버(23.26)에서 그런 클래스의 `SOURCE`는 디버그 정보가 없으면 `-`, 있으면 클래스 파일의 원본 파일 이름(`JBin2.java`)이었다.
  - 패키지 안 루틴(`OracleProcedurePackaged`)은 본문에서 루틴을 찾지 못하면 `-- no definition found`를 정의로 돌려주었고, 본문이 없으면(명세만
    있는 패키지, 지운 본문) 추출기가 null 본문에서 멈췄다(DDL 탭의 "Unexpected error (internal error)"). 본문이 없으면 "Body of package …
    not found", 찾지 못하면 "Definition of … not found in the package body" 오류다. 패키지 안 루틴의 정의는 본문에만 있어서, 본문이 없는 것을
    빈 정의로 두지 않았다.
  - `OracleUtils.getSource`가 원본 보기에 줄이 없는 종류(뷰·구체화된 뷰)에 돌려주던 `-- ???? CUSTOM SOURCE`는 오류로 바꿨다. 그 종류는 이
    메서드를 부르지 않는다(코드로만 확인).
  - 그대로 둔 것(원본이 정말 없음, 서버를 읽지 않은 답): 기본 제공 형식(`OracleDataType`, 카탈로그의 `PREDEFINED = 'YES'`)의
    `-- Source code not available`, `SOURCE`가 빈 Java 클래스의 `-- Source unavailable for …`.
- **Oracle 원본과 의존 DDL(결함 544).** 결함 537에서 찾은 같은 꼴의 나머지다.
  - 독립 프로시저·함수(`OracleProcedureStandalone`), 트리거(`OracleTrigger`), 형식(`OracleDataType`), 패키지(`OraclePackage`)의 정의는
    `OracleUtils.getSource`가 원본 보기(`DBA_SOURCE`·`ALL_SOURCE`)에서 읽는다. 줄이 없으면 null을 돌려주고 네 클래스는 그것을 정의로 돌려주어,
    목록을 읽은 뒤 다른 세션이 지운 개체의 DDL 탭이 두 번 다 오류 없이 비었고 Generate SQL ▸ DDL은 빈 쿼리 창을 열었다. 이제 줄이 없으면
    `getSource`가 카탈로그(`ALL_OBJECTS`, 연결 설정이 DBA 보기면 `DBA_OBJECTS`)에서 개체를 찾는다. 본문을 읽을 때도 명세(`PACKAGE`, `TYPE`)를
    찾는다. 없으면 `Procedure CHR_544.P_X not found`(`Function`, `Trigger`, `Type`, `Package`) 오류다. 오류는 정의 필드에 두지 않으므로 다시
    만든 뒤의 읽기는 새로 고치지 않아도 지금 정의다.
  - 개체가 있으면 전처럼 null이다. 패키지·형식의 본문은 정말 없을 수 있고(명세만 있는 패키지, 메서드 없는 형식, 다른 세션이 본문만 지움), 그
    답으로 DDL은 명세만 쓰고 패키지의 Modify는 본문 자리에 `DROP PACKAGE BODY`(선택 동작)를 둔다. 이 계정이 원본을 읽지 못하는 개체(목록에는
    있음)도 오류로 바꾸지 않았다: 실행 권한만 있는 패키지의 본문이 그 경우라 오류로 바꾸면 명세까지 보이던 DDL 탭이 오류가 된다. 카탈로그는 줄이
    없을 때만 읽으므로 정상 개체의 읽기는 전과 같다. 저장되지 않은 새 개체와 Java 클래스(제 카탈로그 검사가 있음, 결함 537)는 찾지 않는다.
  - 테이블 DDL(`OracleUtils.getDDL`)의 의존 부분은 `DBMS_METADATA.GET_DEPENDENT_DDL`(제약, 외래 키, 트리거, 권한)과 `ALL_INDEXES`의 인덱스마다
    `GET_DDL`로 읽고, 사용자 DDL(`OracleUser`)의 권한은 `GET_GRANTED_DDL`로 읽는다. 오류는 디버그 로그에만 남고 그 부분이 빈 글이었다. 다른
    스키마가 만든 인덱스가 있는 표를 `SELECT_CATALOG_ROLE` 없는 표 주인이 보면 그 인덱스의 `GET_DDL`이 ORA-31603으로 질의를 끝내, 자기 인덱스까지
    모든 인덱스가 오류 없이 빠졌다. 이제 결함 511의 규칙대로 그 자리에 `-- Indexes: SQL Error [31603] [99999]: ORA-31603: …` 한 줄 주석을 쓰고
    나머지를 잇는다. 부분 이름은 `Indexes`, `Constraints`, `Foreign keys`, `Triggers`, `Permissions`, `Column comments`(열 설명), 사용자는
    `System privileges`, `Role grants`, `Object privileges`, `Tablespace quotas`다. 이 문들은 `CREATE TABLE`·`CREATE USER` 뒤에 따로 서는
    문이라 주석을 둘 자리가 있고, 인덱스 하나만 실패해도 질의가 끝나 묶음 이름으로 쓴다. 이유는 서버 글의 첫 줄만 쓴다: Oracle 글은 뒤에
    `DBMS_METADATA`의 호출 줄(`ORA-06512`)과 도움말 주소가 이어진다(테이블 DDL을 대신 만들 때의 머리 주석과 같음).
  - 다른 스키마가 표에 만든 트리거(`CREATE TRIGGER 다른스키마.트리거 ON 주인.표`, 결함 549)는 표의 DDL에 없었다.
    `GET_DEPENDENT_DDL('TRIGGER', 표, 주인)`은 표 주인 스키마의 트리거만 주고 그런 트리거가 없으면 `ORA-31608`이다(DBA 계정에서도 같음). 표의
    트리거 목록(`TABLE_OWNER`로 읽음)에는 보여, 표에 트리거가 있으면 표 주인의 트리거 다음에 `ALL_TRIGGERS`(연결 설정이 DBA 보기면
    `DBA_TRIGGERS`)에서 `TABLE_OWNER`·`TABLE_NAME`이 같고 `OWNER`가 다른 트리거를 주인·이름 순으로 읽어 트리거마다 `GET_DDL('TRIGGER', 이름,
    주인)`으로 쓴다. 인덱스와 같은 방법이다. 글은 트리거의 스키마를 붙인 `CREATE OR REPLACE EDITIONABLE TRIGGER "주인"."이름" …`과 `ALTER TRIGGER
    … ENABLE|DISABLE;`이다(`EMIT_SCHEMA`는 나머지 DDL처럼 정규화된 이름 옵션을 따른다: 그 옵션을 끄면 스키마 없이 쓰여 실행한 스키마에 만들어진다).
    이 계정이 그 트리거를 읽지 못하면(`SELECT_CATALOG_ROLE` 없는 표 주인, ORA-31603) 질의가 끝나므로 그 자리에 `-- Triggers: SQL Error [31603] …`
    한 줄 주석을 쓴다. 다른 스키마의 트리거가 없는 표는 질의가 행을 주지 않아 DDL 글이 전과 같다(질의 하나가 더 간다).
  - `ORA-31608`(그 종류의 개체를 찾지 못함)은 빈 글로 둔다. `DBMS_METADATA`가 그 종류의 의존 개체·권한이 없을 때 주는 답이고, 권한은 표마다,
    외래 키는 제약이 있는 표마다 묻는다(권한 없는 표, 외래 키 없는 표가 보통이다). 이것을 주석으로 바꾸면 보통 표의 DDL이 바뀐다.
  - 사용자 권한의 주석은 `SQLUtils.addMultiStatementDDL`(줄마다 `;`를 붙임)을 지나지 않고 줄 하나로 붙인다(`OracleUser.addGrantedDDL`):
    주석 안에 `;`가 들어가지 않게.
  - 사용자 DDL은 `DBMS_METADATA`가 `CREATE USER`를 주지 않으면 그것 없이 권한만 썼다. 이제 `User … definition not found` 오류다(`getDDL`과 같은
    꼴). `SELECT … FROM DUAL`은 늘 행을 주어 시험 서버에서 만들 수 없었다(코드로만 확인).
  - 뷰(`OracleView`)의 `ALL_VIEWS` 대체 글은 행이 있을 때만 다시 만들고 행이 없으면 그대로 두었다. `DBMS_METADATA`가 거절하는 계정(다른
    스키마의 뷰, `SELECT_CATALOG_ROLE` 없음)이 그 글을 한 번 읽은 뒤 뷰가 지워지면, DDL 탭과 Generate SQL ▸ DDL이 새로 고칠 때까지 지운 뷰의
    글을 오류 없이 보였다. 이제 행이 없으면 그 글을 비워 `DBMS_METADATA`의 오류(ORA-31603)가 보인다.
  - 같은 행의 추가 정보(형식 글 `TYPE_TEXT`, OID 글 `OID_TEXT`, 형식 `VIEW_TYPE_OWNER`·`VIEW_TYPE`, 상위 뷰 `SUPERVIEW_NAME`)도 행이 없으면
    앞서 읽은 값으로 남았고, 상위 뷰는 행이 있어도 `SUPERVIEW_NAME`이 비면 앞서 읽은 뷰로 남았다(결함 546). 지운 개체 뷰와 `UNDER` 없이 다시
    만든 뷰의 속성 탭이 옛 형식·상위 뷰를 보였다. 이제 행이 없으면 모두 비우고, 상위 뷰 이름이 비면 상위 뷰를 비운다. 이 값은 DDL 글이 아니고
    `ALL_VIEWS` 행을 읽을 때(속성 탭을 처음 열 때, `DBMS_METADATA`가 거절해 대체 글을 만들 때) 다시 채워진다.
- **Oracle 형식 본문(결함 546).** 형식 본문(`OracleDataType.getExtendedDefinitionText`)은 원본 보기의 글을 그대로 썼다(`getSource`의
  `insertCreateReplace`가 `false`). 원본 보기는 `TYPE BODY         이름 AS …`(서버가 이름 앞을 공백으로 채움)부터 두므로, 형식의 DDL 탭·Generate
  SQL ▸ DDL의 본문은 `CREATE OR REPLACE`도 스키마도 없어 그대로 실행하면 그 문이 오류였다(`CREATE OR REPLACE`만 붙여도 실행한 세션의 스키마에
  만들어진다). 이제 패키지 본문처럼 `CREATE OR REPLACE TYPE BODY 스키마.이름 AS …`로 읽는다(`insertCreateReplace`가 이름을 알아보지 못하면 전처럼
  원본 글). 형식 관리자(`OracleDataTypeManager`)는 본문 앞에 `CREATE OR REPLACE `를 늘 붙였으므로, 머리(앱 변경 #256)처럼 글이 이미
  `CREATE`로 시작하면 그대로 쓴다. 본문 편집기의 글도 같은 머리로 보인다(패키지 본문과 같음).
- **Oracle 사용자 DDL의 끝(결함 546).** 사용자 DDL(`OracleUser`)의 테이블스페이스 할당량은 `DBMS_METADATA.GET_GRANTED_DDL`이 주는 PL/SQL 블록이다.
  메타 세션에 `SQLTERMINATOR`가 켜져 있으면(테이블 DDL을 읽을 때 `OracleUtils.getDDL`이 켜고 끄지 않음) 블록 뒤에 SQL*Plus의 `/` 줄이 붙고, 그
  뒤에 끝의 구분자(`addDDLLine`의 `getStatementEnd`)가 붙어 DDL 탭과 Generate SQL ▸ DDL이 `/;`로 끝났다. 그 글을 실행하면 `/`가 문 하나로
  나뉘어 ORA-00900이다. 연결한 뒤 테이블 DDL을 읽기 전에는 `/` 없이 `END;`로 끝나, 같은 사용자의 DDL이 세션이 앞서 읽은 것에 따라 달랐다.
  - 고친 것: 할당량 블록 끝의 `/` 줄을 뺀다(`OracleUser.addGrantedDDL`). 블록은 자기 `END;`로 끝나고 이 앱의 스크립트 나누기는 그것으로 블록을
    끝낸다. 세션 상태와 관계없이 같은 글이다.
  - `/` 줄을 두고 구분자만 빼는 방법은 쓰지 않았다. DDL 탭과 Generate SQL ▸ DDL은 정의 글이 `;`로 끝나지 않으면 `getStatementEnd`로 `;`를 붙이고
    (`SQLGeneratorDDL`, `model.sql`), 그 규칙은 모든 드라이버가 함께 쓴다. 사용자 DDL을 읽기 전에 `SQLTERMINATOR`를 켜고 끄는 방법도 메타
    세션을 함께 쓰는 다른 읽기에 영향을 주어 쓰지 않았다.
- **Generic 모델의 정의(결함 540).** Generic 모델의 뷰(`GenericView.ddl`), 루틴(`GenericProcedure.source`), 트리거(`GenericTrigger.source`)는
  메타 모델이 돌려준 글을 개체에 두고 쓴다. 뷰는 새로 읽기 옵션이면 그 글을 버렸지만 루틴·트리거는 따르지 않아, 다른 연결이 루틴·트리거를 지우거나
  다시 만든 뒤에도 노드를 새로 고칠 때까지 처음 읽은 정의가 DDL 탭·Generate SQL ▸ DDL에 오류 없이 보였다(SQLite 트리거, SQL Server Generic 모델의
  프로시저·트리거에서 확인). 메타 모델이 자리 글을 돌려주는 드라이버는 그 글도 새로 고칠 때까지 남았다.
  - 루틴·트리거도 메타 모델(`getProcedureDDL`, `getTriggerDDL`)로 읽은 글은 새로 읽기 옵션이면 버리고 다시 읽는다(MySQL의 결함 538과 같은 규칙).
    드라이버가 목록 행에서 넣은 글이나 편집기가 넣은 글(`setSource`)은 메타 모델로 다시 읽을 수 있는 글이 아니어서 버리지 않는다(Generic 모델의
    기본 `getProcedureDDL`은 `-- Source code not available`이라, 버리면 목록에서 글을 받는 드라이버의 정의가 그 글로 바뀐다). 그래서 정의 글은
    서버의 개체가 그대로면 전과 같다.
  - 메타 모델이 "개체가 없음"이나 읽기 오류를 자리 글로 돌려주는 것은 이 공통 클래스에서 가를 수 없다(자리 글과 정의를 가르는 표시가 없고, 기본
    메타 모델의 글처럼 원본이 정말 없다는 답도 있다). 그래서 공통 클래스는 다시 읽기만 맡고, 자리 글은 드라이버의 메타 모델이 오류로 바꾼다(H2 뷰,
    아래). 시험할 수 없는 드라이버의 메타 모델은 바꾸지 않았다(아래 "남은 것").
- **H2 뷰(결함 540).** `H2MetaModel.getViewDDL`은 `INFORMATION_SCHEMA.VIEWS`에 행이 없으면(목록을 읽은 뒤 다른 연결이 지운 뷰)
  `-- H2 view definition not found`를 정의로 돌려주었다. DDL 탭은 두 번 다, Generate SQL ▸ DDL도 그 글을 뷰의 정의처럼 오류 없이 보였다. 이제
  `View PUBLIC.V_X definition not found` 오류를 올린다. 시스템 스키마(`INFORMATION_SCHEMA`)의 뷰는 그 보기에 정의가 없어 전처럼 Generic의
  `-- View definition not available`이다(원본이 정말 없음, 질의를 보내지 않음).
  - H2 2.x(결함 541)의 `VIEW_DEFINITION`은 질의뿐이라(1.x는 `CREATE FORCE VIEW …` 문 전체) DDL 탭·Generate SQL ▸ DDL에 `CREATE VIEW`가 없어
    실행해도 뷰가 생기지 않았다. 열 이름을 준 뷰(`CREATE VIEW V(X, Y) AS SELECT ID, A …`)는 질의에 열 이름이 남지 않는다. 그래서 H2의
    `SCRIPT`가 쓰는 꼴로 `CREATE FORCE VIEW 스키마.이름 COMMENT '설명'(열, …) AS` 다음 줄에 질의를 쓴다. 열은 같은 세션에서
    `INFORMATION_SCHEMA.COLUMNS`로 읽고(이름은 앱의 따옴표 규칙), 설명은 `VIEWS.REMARKS`다. `FORCE`는 읽는 표가 아직 없어도 뷰를 만든다(H2의
    `SCRIPT`와 같음, 여러 개체의 DDL을 어떤 순서로 실행해도 됨). H2가 컴파일하지 못한 뷰(`STATUS = 'INVALID'`)는 열이 없어 열 목록을 쓰지 않는다
    (`SCRIPT`와 같음). `VIEW_DEFINITION`이 NULL이면 행이 없는 것과 같은 오류다. 1.x는 서버의 글을 그대로 둔다(1.x jar가 없어 확인하지 못함).
  - Modify(결함 542): Generic의 뷰 관리자(`GenericViewManager`)는 정의 글을 그대로 실행해, 정의가 `CREATE` 문인 H2 뷰(1.x는 서버의 글, 2.x는
    위 글)의 Modify·ALTER 대상 글이 있는 뷰에서 "View … already exists"(90038)로 실패했다. H2 뷰는 `H2View`이고 그 관리자 `H2ViewManager`가
    글 머리(공백·주석 뒤)의 `CREATE`에 H2의 `OR REPLACE`를 붙인다(`CREATE OR REPLACE FORCE VIEW …`). 열 목록·설명·`FORCE`·질의는 사용자가 고친
    그대로이고, 이미 `OR REPLACE`가 있거나 `CREATE`로 시작하지 않는 글은 고치지 않는다(H2가 그 글의 오류를 알린다). `DROP` 뒤 `CREATE`(SQLite
    관리자)와 달리 권한과 이 뷰를 읽는 뷰가 남는다. 새 뷰와 설명만 바꾸기(`COMMENT ON VIEW`)는 Generic 관리자 그대로다. 관리자는 객체 클래스로
    고르므로(`ObjectManagerRegistry`) 다른 Generic 드라이버의 Modify 글은 바뀌지 않는다(드라이버마다 `OR REPLACE`를 받는지가 다름).
    질의의 열 수를 바꾸면 정의 글의 열 목록(`V(ID, A)`)도 함께 고쳐야 한다(H2의 `SCRIPT` 꼴, 결함 541).
- **H2 표의 제약 인덱스(결함 542).** 기본 키·고유 제약·외래 키를 만들면 H2가 그 제약의 인덱스를 스스로 만든다(`PRIMARY_KEY_n`,
  `이름_INDEX_n`, 이름 없는 고유 제약은 `CONSTRAINT_INDEX_n`). JDBC `getIndexInfo`의 인덱스 목록에는 이 인덱스도 있어, 테이블 DDL(DDL 탭, DDL 보기,
  Generate SQL ▸ DDL)이 제약 다음에 `CREATE UNIQUE INDEX PRIMARY_KEY_5 …`처럼 따로 썼다. 빈 DB에서 실행하면 그 문이 "Index … already
  exists"(42111)로 실패하고, 고유 제약은 H2가 새 이름(`CONSTRAINT_54_INDEX_5`)을 주어 옛 이름의 문이 같은 열에 인덱스를 하나 더 만들었다. 이제
  `H2TableManager.isIncludeIndexInDDL`이 H2가 인덱스마다 두는 표시(`INFORMATION_SCHEMA.INDEXES.IS_GENERATED`, `H2MetaModel.isConstraintIndex`)로
  제약의 인덱스를 뺀다. H2의 `SCRIPT`도 같은 인덱스를 쓰지 않는다. 이름(Generic 관리자는 제약과 이름이 같은 인덱스만 뺀다)이나 열로는 사용자가 같은 열에
  만든 인덱스(`UX_BA`)와 가를 수 없다. 표시는 인덱스마다 한 번 읽는다(행이 없으면 제약의 인덱스가 아니라고 본다). 1.x에도 같은 열이 있지만 jar가
  없어 확인하지 못했다.
- **H2 루틴(결함 541).** H2 별칭(`H2RoutineAlias`)의 정의(원본 글, Java 클래스·메서드)는 루틴 목록 행(2.x `INFORMATION_SCHEMA.ROUTINES`, 1.x
  `FUNCTION_ALIASES`)에서 읽는다. 다른 연결이 별칭을 지우거나 다시 만든 뒤에도 목록을 새로 고칠 때까지 처음 읽은 글이 DDL 탭·Generate SQL ▸ DDL에
  오류 없이 보였다. 글이 서버에서 온 것이므로 Generic 모델의 루틴(결함 540)과 같은 규칙을 따른다: 새로 읽기 옵션이면 같은 보기에서 그 별칭의 행을
  다시 읽고(목록과 같은 문, `H2MetaModel.prepareRoutinesStatement`), 행이 없으면 `Alias PUBLIC.MY_X definition not found` 오류다. 매개변수 수가
  다른 Java 메서드의 별칭은 행이 여럿이지만 모두 같은 정의라 첫 행을 쓴다.
- **SQLite 정의(결함 541).** SQLite 표·뷰·트리거(와 표 DDL 뒤의 인덱스)의 정의는 `sqlite_master`·`sqlite_temp_master`의 `sql` 글이다
  (`SQLiteUtils.readMasterDefinition`). 읽기 오류는 디버그 로그에만 남기고 `null`을, 행이 없으면(목록을 읽은 뒤 다른 연결이 지운 개체) 빈 글을
  돌려주어 DDL 탭·Generate SQL ▸ DDL이 오류 없이 비었다. 이제 읽기 오류는 서버의 오류로 올리고(`DBDatabaseException`), 이름으로 찾은 개체의 행이
  없으면 `Trigger trg_x definition not found`(`View …`, `Table …`) 오류다. 정의가 정말 없는 경우는 `sqlite_master`의 사실로 가린다.
  - 행은 있는데 `sql`이 NULL인 것: `UNIQUE`·`PRIMARY KEY`로 SQLite가 만든 인덱스(`sqlite_autoindex_…`). 전처럼 건너뛴다.
  - 행이 없는 것: SQLite 자신의 스키마 표(`sqlite_schema`, `sqlite_temp_schema`와 옛 이름 `sqlite_master`, `sqlite_temp_master`). 시스템 개체를
    보이게 하면 목록에 있다. `sqlite_`로 시작하는 이름은 SQLite가 자기 개체에 남겨 두어(대소문자 무관) 사용자 개체는 그 이름을 가질 수 없으므로,
    그 이름은 전처럼 빈 정의다. `sqlite_sequence`·`sqlite_stat1`처럼 행이 있는 내부 표는 그 글이다.
  - 표의 인덱스는 이름 없이 그 표의 인덱스를 모두 읽으므로 행이 없는 것(인덱스 없음)이 정상이다.
- **CUBRID 뷰(결함 689).** CUBRID 뷰의 정의는 `show create view 이름`의 행들(`Create View`, 여러 질의를 `union all`로 이음)로 만든
  `create or replace view` 문이다(`CubridMetaModel.getViewDDL`). 읽기 오류는 오류 기록만 남기고, 행이 없으면 아무것도 남기지 않고
  `-- View definition not available`을 정의로 돌려주어, DDL 탭·DDL 보기·Generate SQL ▸ DDL이 오류 없이 그 글을 보이고 뷰의 정의 필드에 남았다.
  이제 읽기 오류는 서버의 오류로 올리고(`DBDatabaseException`), 행이 없으면 `View <뷰 이름> definition not found` 오류다. 저장되지 않은 새 뷰는
  전처럼 서버를 읽지 않는다(`GenericView`). 서버로는 확인하지 못했다([model-fixes.md](model-fixes.md) "CUBRID 읽기 실패의 나머지 넷").
- **SQL Server 테이블 형식(결함 540).** 테이블 형식(`CREATE TYPE … AS TABLE`)의 정의는 형식 목록(DB의 `sys.types`)의 형식이 가리키는 개체를 그
  개체의 스키마(`sys`)의 개체 목록에서 찾아 쓴다. 형식 하나의 DDL을 보면 그 목록을 읽어 두므로, 그 뒤 다른 연결이 만든 형식은 Data Types 폴더를
  새로 고쳐 형식 목록에 보여도 개체 목록에 없다. 이때 `-- Error generating table DDL`과 `-- Table type 번호 not found in system catalog (4)`를 정의로
  돌려주었다(DDL 탭, Generate SQL ▸ DDL, 오류 없음). 이제 `Table type dbo.tt_late definition not found (refresh the database)` 오류를 올린다.
  DB를 새로 고치면 두 목록을 다시 읽어 정의가 보인다. 다른 목록을 다시 읽는 방법은 쓰지 않았다(결함 516의 오래된 다른 캐시와 같은 판단).
- **DDL을 보이는 곳의 오류.** DDL 보기와 Generate SQL ▸ DDL은 앱의 오류 창(`showError`)이라 첫 줄 다음에 `SQL Error [1222] [S0051]: …`,
  `State 55P03`처럼 서버의 글과 번호가 줄마다 보인다. DDL 탭은 같은 글을 한 줄 라벨로 보여 보통 폭에서 뒤(서버의 글, SQLSTATE)가 잘렸다. 탭에
  오류 창을 띄우지 않고(탭을 볼 때마다 창이 뜸) 같은 줄을 탭 가운데에 줄을 바꿔 보인다. 스키마 비교의 DDL 보기는 오류를 스크롤되는 글 상자에
  `-- ` 한 줄로 보여 잘리지 않는다.
- **실행해도 같다.** 주석은 실행되지 않으므로 이 DDL을 실행하면 읽지 못한 부분만 빠진다. 새 테이블 저장은 `getTableDDL`을 지나지 않고, 명령 실행
  (`AbstractCommandContext`)은 주석 동작을 건너뛴다.
- **끝의 구분자(결함 511, 517).** 글 끝에 구분자를 붙이는 곳이 저마다 "글이 구분자로 끝나지 않으면 붙인다"였다. 글이 주석으로 끝나면 붙인 `;`는
  주석 안에 들어간다. 테이블 DDL의 마지막 부분을 읽지 못한 경우(PostgreSQL의 정책·권한 등, `-- 이유;`)는 앞의 문이 이미 끝나 있어 겉모양만
  틀리지만, 서버가 주석과 함께 둔 정의(SQL Server의 뷰·프로시저·함수·트리거는 배치의 글을 그대로 둔다: `… FROM p -- 메모`, `END` 다음 줄의
  `-- 메모`)는 문이 끝나지 않아 다음 문과 하나로 이어졌다(쿼리 창의 구문 분석기가 Generate SQL ▸ DDL의 뷰·프로시저 셋을 한 문장으로 나눴다).
  결함 511은 `addDDLLine`에만 "마지막 줄이 `--`로 시작하면 붙이지 않는다"를 두어, 같은 줄의 주석은 놓치고 주석 줄 앞의 끝나지 않은 문(SQL Server
  뷰)은 구분자 없이 두었다. 그래서 규칙 하나(`SQLUtils.getStatementEnd`)를 두고 구분자를 붙이는 곳이 모두 쓴다.
  - 글을 처음부터 읽어 끝의 주석(한 줄 주석, 블록 주석)과 공백을 뺀 앞부분을 본다. 방언의 주석 기호와 따옴표(문자열, 따옴표 친 이름)를 쓰므로
    문자열 안의 `--`는 주석이 아니다.
  - 앞부분이 구분자로 끝나거나 주석뿐이면 아무것도 붙이지 않는다(읽지 못한 부분의 주석으로 끝나는 DDL).
  - 아니면 구분자를 붙인다. 글이 한 줄 주석 안에서 끝나면 다음 줄에 붙인다(`-- 메모` 다음 줄의 `;`). 주석을 문 앞으로 옮기거나 지우지 않는 것은
    서버가 둔 정의 글을 그대로 보이기 위해서다.
  - 붙이는 구분자와 "이미 끝났는지" 비교하는 구분자는 자리마다 전과 같다(`generateScript`·`renderScript`는 방언의 줄 구분자, MySQL 복합 동작은
    `$$`, `addDDLLine`은 `;`, `generateSQL`은 방언의 구분자로 끝났는지 본 뒤 `;`). 그래서 주석으로 끝나지 않는 글의 결과는 전과 글자 하나까지 같다.
  - PostgreSQL의 `$$` 본문은 따옴표로 보지 않는다. 마지막 줄의 `$$` 안에 `--`가 있으면 주석으로 잘못 읽어 다음 줄에 `;`를 붙일 수 있지만, 그래도
    문은 끝난다(구분자를 빼는 쪽으로 틀리는 것은 그 줄이 `$$ … ; -- … $$`처럼 생긴 경우뿐이다).
  - 드라이버(결함 519)도 같은 규칙을 쓴다: Oracle 스키마·사용자 DDL(`OracleUtils.addDDLLine`), Oracle·GaussDB 패키지 관리자의 머리·본문
    (Modify 스크립트), Altibase 패키지 DDL의 머리(`AltibasePackage.terminated`)와 테이블·인덱스 DDL(`AltibaseMetaModel.terminated`),
    PostgreSQL 트리거·이벤트 트리거 DDL의 주석·상태 문 앞, 트리거를 다시 만드는 `DO` 블록 안의 문(`PostgreTriggerManager.makeAtomicAction`),
    쿼리 관리자의 열기·복사(`QueryManagerPanel.getSelectedScript`, 문장 연결의 방언). 붙이는 구분자는 모두 `;`다. Oracle PL/SQL 블록은 이 코드에서
    `END 이름;`의 `;`로 끝나고(방언의 `isDelimiterAfterBlock`, 구문 분석기의 블록 규칙) DDL 생성기는 `/`를 쓰지 않으므로 `;`를 그대로 둔다.
    Oracle 서버는 `END` 뒤의 주석을 원본 글(`DBA_SOURCE`)에 두고, 컴파일 오류로 저장된 루틴은 `END` 뒤에 `;`가 없을 수 있다.
  - 전 코드와 다른 점이 하나 더 있다: `OracleUtils.addDDLLine`은 글을 다듬지 않고 끝 글자만 보았으므로, `;` 뒤에 줄바꿈이 있는 글(스키마 DDL의
    테이블, `DBMS_METADATA` 글)에도 `;`를 붙여 `;`만 있는 줄(빈 문)이 생겼다. 이제 끝의 공백을 보지 않으므로 그 줄이 없다. 구문 분석기는 그 줄을
    문으로 세지 않았으므로 나뉘는 문은 같다.

- PostgreSQL 테이블의 `INHERITS`, `TABLESPACE`, 외부 테이블의 `SERVER`와 `OPTIONS`를 읽다 난 오류는 DDL을 오류로 멈춘다(`PostgreServerExtensionBase.getTableModifiers`). 이 절들은 `CREATE TABLE` 문의
  일부라 한 줄 주석으로 바꿀 수 없고, 빠지면 실행은 되지만 다른 테이블이 된다. 저장된 외부 테이블의 서버와, 파티션과 상속하는 테이블의 상위 테이블은 오류가 없어도 찾지 못했으면 멈춘다(`PARTITION OF` 뒤에
  이름이 없는 문장이 나왔다). 상위 테이블이 여럿이고 하나만 찾지 못해도 같다(`PostgreTable.isSuperTableMissing`). 테이블스페이스를 찾지 못하면(목록을 읽은 뒤에 만든 것) 그 자리에 주석을 쓴다. 테이블의 내용은 같기
  때문이다. 구체화된 뷰도 같다. 속성을 저장할 때도 문장을 만들다 난 오류를 로그에만 남기지 않는다.
- 상위 테이블의 스키마를 필터가 가렸거나 목록을 읽은 뒤에 만들었어도 상위 테이블을 읽는다(`PostgreDatabase.findSuperTable`,
  [postgresql-unlisted-types.md](postgresql-unlisted-types.md)와 같은 방법). 전에는 `INHERITS`가 말없이 빠져, 상속받은 열이 없는 테이블의 DDL이 나왔다.
- PostgreSQL 시퀀스의 값을 읽지 못하거나 시퀀스가 지워졌으면 오류다(`PostgreSequence.loadAdditionalInfo`). 전에는 로그만 남기고 0으로 두어, DDL과 Schema Compare의 스크립트가
  `MINVALUE 0 MAXVALUE 0`을 썼다. 시퀀스를 만드는 열을 읽지 못한 것도 오류다. 열의 시퀀스가 따로 만든 것으로 보여 DDL이 둘을 만들게 된다.

## 같은 꼴을 찾아본 곳

- `DBStructUtils.generateTableDDL`, `generateObjectDDL`, `getTableDDL`, `generateTableListDDL`: 오류를 잡지 않고 올린다(빠지는 것 없음).
  `sortTableList`는 외래 키 목록을 읽지 못한 테이블을 순환 참조 테이블로 두고 DDL은 쓴다(순서만 달라짐).
- 뷰·시퀀스·스키마 DDL은 `model`·`registry`에 공통 생성기가 없다(드라이버마다 `ext.*`). `SQLGeneratorDDL`(`model.sql`)은 오류를 올린다.
- `SQLConstraintManager.appendConstraintDefinition`, `SQLForeignKeyManager`의 선언, `SQLIndexManager.addObjectCreateActions`: 키·외래 키·인덱스의 열을
  읽지 못하면 빈 열 목록(`PRIMARY KEY ()`)을 썼다. 결함 514에서 키·외래 키는 오류로, 인덱스는 주석으로 바꿨다(위 설계 결정). 이 메서드를 부르는 드라이버의 재정의(Generic·MySQL·
  Oracle·PostgreSQL의 `appendConstraintDefinition`, H2·MySQL의 `getNestedDeclaration`, `GenericForeignKeyManager`, `PostgreForeignKeyManager`, 인덱스
  관리자들의 `super` 호출)는 그대로 이 동작을 받는다. 같은 꼴로 빈 열 목록을 쓰는 드라이버 코드는 아래 "남은 것"에 적었다.
- `ext.mssql`(결함 516)에서 DDL을 만드는 곳의 `catch`와 `return null`을 모두 보았다. 고친 것은 위 "SQL Server 드라이버의 같은 꼴". DDL 생성이
  아니거나 오류를 올려 그대로 둔 것: `SQLServerDatabaseFileManager`·`SQLServerFilegroupManager`·`SQLServerSequenceManager`(저장·변경 뒤의 다시
  읽기), `SQLServerUtils.isCommentSet`(설명 저장 때만 쓰임), `SQLServerTableColumn`의 데이터 형식 목록, `SQLServerTableBase`의 행 수,
  `SQLServerUtils.extractSource`와 뷰·프로시저·트리거의 정의(오류를 올림), `model.generic` 아래 SQL Server generic 모델(오류를 올림).
- `ext.mysql`(결함 535)에서 정의를 읽는 곳(`getObjectDefinitionText`, `SHOW CREATE`)을 모두 보았다. 고친 것은 위 "MySQL·MariaDB 개체의 정의".
  그대로 둔 것: 뷰(`MySQLView`, 오류를 올리고 다음에 다시 읽음, 행이 없는 경우는 결함 538에서 고침), MariaDB 패키지(`MySQLPackage`, 오류와 "not found"를 올림), 이벤트(`MySQLEvent`,
  목록 행으로 만든 글, 새로 읽기는 결함 543에서 고침), 이벤트 스케줄러의 이벤트 읽기(`MySQLEventDefinition`, 오류와 "not found"를 올림), 열·제약(`generateObjectDDL`)과
  파티션(표의 DDL). MariaDB도 같은 클래스를 쓴다(`ext.mysql` 안에 따로 된 MariaDB 하위 클래스 없음).
- `ext.oracle`(결함 537)에서 정의·원본·DDL을 읽는 곳(`getObjectDefinitionText`, `getExtendedDefinitionText`, `getDDL`, `getSource`, `fetchDDL`)과
  그 `catch`를 모두 보았다. 고친 것은 위 "Oracle 개체의 정의". 그대로 둔 것: 테이블(`DBMS_METADATA`가 거절하면 서버의 거절과 "빠질 수 있음"을
  머리 주석으로 밝힌 사전 뷰 DDL, 앱 변경 159의 설계), 인덱스(`OracleTableIndex`, 오류를 올림), 시퀀스·작업(모델 값으로 만든 글), 스케줄러
  작업(오류를 올림), 사용자·스키마 DDL(코드가 만든 머리 주석). YashanDB의 뷰·구체화된 뷰·테이블스페이스는 이 메서드를 재정의해 바뀌지 않는다.

## upstream 대비 변경점

- upstream은 `getTableDDL`의 묶음 하나를 읽지 못하면 디버그 로그에만 남기고 그 묶음(또는 실패한 인덱스 뒤의 인덱스)을 빠뜨렸다. Chromite는 주석을
  쓰고 나머지를 이어 쓴다.
- upstream은 주석으로 끝나는 DDL·정의 뒤에도 `;`를 붙였다(주석 안에 들어감). Chromite는 마지막 문의 끝에 둔다(`SQLUtils.getStatementEnd`).
- upstream의 MySQL·MariaDB 트리거·시퀀스·프로시저는 읽지 못한 정의 자리에 오류 글을 두었고, 트리거·시퀀스·데이터베이스·표는 서버가 행을 주지 않으면
  설명 글을 정의로 썼다. Chromite는 정의를 비운 채 오류를 올린다.
- upstream의 MySQL·MariaDB 트리거·프로시저·뷰·시퀀스·패키지는 새로 읽기 옵션을 따르지 않았고, 뷰는 행이 없으면 빈 정의를 읽은 것으로 두었으며, 뷰의
  정의를 `SHOW CREATE VIEW`의 글(메타 세션의 현재 DB에 걸린 이름이 빠짐)로 썼다. Chromite는 새로 읽기에서 다시 읽고, 행이 없으면 오류를 올리고, 뷰의
  질의를 저장된 질의로 써서 이름에 DB를 붙인다.
- upstream의 Oracle 구체화된 뷰·테이블스페이스는 읽지 못한 DDL 자리에 오류 글·`-- EMPTY DDL`을 두었고, 뷰·Java 클래스·패키지 안 루틴은 정의가
  없으면 설명 주석을 정의로 썼다(Java 클래스는 원본을 클래스 이름으로 찾았다). Chromite는 오류를 올리고, 원본이 정말 없는 Java 클래스만
  카탈로그로 가려 주석을 둔다.
- upstream의 Generic 모델 루틴·트리거는 새로 읽기 옵션을 따르지 않았고, H2 뷰와 SQL Server 테이블 형식은 정의를 찾지 못하면 설명 주석을 정의로
  돌려주었다. Chromite는 다시 읽고 오류를 올린다.
- upstream의 SQLite 정의 읽기는 오류를 디버그 로그에만 남기고 지운 개체에 빈 글을 돌려주었고, H2 2.x 뷰의 정의는 질의뿐이었으며, H2 별칭은 새로
  읽기 옵션을 따르지 않았다. Chromite는 오류와 "definition not found"를 올리고, H2 2.x 뷰는 `CREATE FORCE VIEW` 문으로 쓰고, 별칭은 다시 읽는다.
- upstream의 H2 뷰는 Generic 뷰 관리자를 써서 Modify가 정의 글을 그대로 실행했고, H2 표의 DDL은 제약이 만든 인덱스를 `CREATE INDEX`로 따로 썼다.
  Chromite는 H2 뷰의 Modify 글을 `CREATE OR REPLACE`로 쓰고, 표의 DDL에서 제약의 인덱스를 뺀다.
- upstream의 MySQL·MariaDB 뷰 확인 옵션 상수는 `CASCADE`라 `CASCADED` 뷰의 속성을 읽지 못했고, 뷰 관리자는 정의 글의 확인 옵션 절 뒤에 속성의
  절을 또 붙였으며, 이벤트는 새로 읽기 옵션을 따르지 않았다. Chromite는 상수를 `CASCADED`로, 절을 한 번만 쓰고, 이벤트의 행을 다시 읽는다.
- upstream의 Oracle 독립 루틴·트리거·형식·패키지는 원본 줄이 없으면 빈 정의를 돌려주었고, 테이블 DDL의 의존 부분과 사용자 DDL의 권한은 읽기
  오류를 디버그 로그에만 남겼으며, 사용자 DDL은 `CREATE USER` 없이도 썼고, 뷰의 `ALL_VIEWS` 대체 글은 행이 없어도 남았다. Chromite는 카탈로그에
  개체가 없으면 "… not found" 오류를 올리고, 읽지 못한 부분은 한 줄 주석으로 쓰고(`ORA-31608`은 빈 글), `CREATE USER`가 없으면 오류를 올리고,
  행이 없으면 대체 글을 비운다.
- upstream의 MySQL·MariaDB 이벤트 관리자는 만들기·정의 글 변경을 `USE` 쌍으로 감쌌다(실패하면 세션이 이벤트의 DB에 남음). Chromite는 `USE` 없이
  DB를 붙인 이름의 글 하나를 실행한다. 이벤트 창(`MySQLEventDefinition`·`MySQLEventDialog`)과 속성 저장 뒤의 알림은 Chromite Swing의 것이다.
- upstream의 Oracle 독립 루틴·트리거·형식·패키지와 패키지 안 루틴은 새로 읽기 옵션을 따르지 않았고, 형식 본문은 `TYPE BODY 이름`(원본 보기의
  글)으로, 사용자 DDL은 세션 상태에 따라 `/;`로 끝났으며, 뷰의 추가 정보는 행이 없어도 남았다. Chromite는 다시 읽고, 본문을 `CREATE OR REPLACE
  TYPE BODY 스키마.이름`으로 쓰고, 할당량 블록 끝의 `/` 줄을 빼고, 추가 정보를 비운다.
- upstream의 Oracle 테이블 DDL은 다른 스키마가 그 표에 만든 트리거를 쓰지 않았고, 뷰·구체화된 뷰는 `DBMS_METADATA`로 읽은 글을 새로 고칠 때까지
  썼다. Chromite는 그 트리거를 표 주인의 트리거 다음에 쓰고, 새로 읽기 옵션이면 뷰·구체화된 뷰의 글을 다시 읽는다.

## 남은 것

- 드라이버(`ext.*`)의 같은 꼴(결함 514는 `model`·`ui.swing`만, 결함 516은 `ext.mssql`만 고쳤다):
  - `PostgreConstraintManager.getNestedDeclaration`(`pg_get_constraintdef`), `PostgreIndexManager.addObjectCreateActions`(인덱스 정의 글)는 서버
    글을 읽지 못하면 경고 로그만 남기고 공통 선언으로 쓴다. `PostgreIndexManager.appendIndexColumnModifiers`는 연산자 클래스를 읽지 못하면 로그만
    남기고 뺀다.
- 열 하나의 속성이 비면(`getAttribute()`가 null) 공통 관리자는 그 열만 건너뛴다(외래 키는 `(,b)`처럼 쉼표가 남음). 번들된 드라이버의 캐시에서는
  열을 찾지 못한 행을 버리므로 생기지 않았다.
- 열 목록을 읽어 둔 뒤 다른 곳에서 더한 열은 새로 고치기 전에는 `CREATE TABLE`에도 없다(캐시가 오래된 것, 이 문서의 범위 밖). 그 열의 키·외래 키가
  있으면 위 오류로 멈추고, 인덱스면 위 주석이다.
- 글 끝에 `;`를 붙이는 같은 꼴 중 결함 519의 범위(`ext.oracle`·`ext.altibase`·`ext.gaussdb`·`ext.postgresql`·`ui.swing`) 밖에 남은 곳:
  - `SQLUtils.addMultiStatementDDL`(`model`, Oracle 사용자 DDL의 권한·역할 줄): 줄마다 방언의 구분자로 끝나지 않으면 붙인다. 주석 줄이면 `;`가
    주석 안에 들어간다(서버의 `DBMS_METADATA` 권한 글은 주석 줄이 없어 지금은 생기지 않음).
  - `SQLTableManager`(`model`)의 `DROP TABLE` 주석 동작: 코드가 만든 문이라 주석으로 끝나지 않는다.
- PostgreSQL 스키마 DDL(`PostgreSchema.addDDLLine`)은 개체 DDL 사이에 구분자를 붙이지 않는다. 함수 정의(`pg_get_functiondef`)는 `$function$`로
  끝나고 `;`가 없다. 같은 꼴(주석 안의 `;`)이 아니라 이 결함에서 고치지 않았고, 구문 분석기가 어떻게 나누는지는 확인하지 않았다.
- SQL Server(결함 516에서 본 것, `ext.mssql` 밖이거나 DDL이 아님):
  - `SQLIndexManager.NO_COLUMNS`(private)와 `SQLTableManager.PART_INDEX`(패키지 전용)를 `ext.mssql`에서 쓸 수 없어 `SQLServerIndexManager`가
    같은 글을 따로 둔다. 두 상수를 공개하면 한 곳에 둘 수 있다(`model` 변경).
  - `ColumnsReadException.carry`의 Javadoc은 `columns` 자리에 `COLUMNS`·`REFERENCED_COLUMNS`만 적고 있다. SQL Server는 `identity`,
    `external table options`를 넣는다. 이름도 열에만 맞다(`model` 변경).
  - 열 캐시에 없는 열의 키 열은 인덱스 캐시가 행으로 두어(열 속성만 비음) 공통 관리자가 그 열만 건너뛰고 나머지 열로 키를 쓴다. 열이 모두 캐시에
    없을 때만 멈춘다(결함 514의 "열 하나의 속성이 비면"과 같음).
  - `SQLServerUtils.isCommentSet`은 모든 예외를 잡고 `false`를 돌려준다(설명 저장 때 `sp_addextendedproperty`·`sp_updateextendedproperty` 고르기).
    DDL이 아니라 고치지 않았다.
  - 인덱스 바꾸기(`SQLServerIndexManager.addObjectModifyActions`)는 DB에서 읽은 인덱스의 서버 정의 글로 다시 만든다. 편집기에서 바꾼 속성은 그
    글에 없다(이 결함 전부터, 고치지 않음).
- MySQL·MariaDB의 저장된 테이블 DDL은 서버의 `SHOW CREATE TABLE`이고(`MySQLTableBase.getDDL`) `getTableDDL`은 저장 전 새 테이블에만 쓰인다. 그
  경로에서는 서버를 읽지 않아 이 실패가 생기지 않는다.
- MySQL·MariaDB(결함 535·538에서 본 것, 고치지 않음):
  - 프로시저·함수의 정의 행에 글이 NULL이거나 행이 없으면 빈 정의(`""`)를 두고 쓴다(`MySQLProcedure.getDeclaration`). 서버는 정의를 볼 권한이
    없으면(실행 권한만 있음) `Create Procedure`·`Create Function`을 NULL로 준다. 오류 글이 아니라 빈 글이고, 저장(관리자의 검사
    "Procedure body cannot be empty")과 Modify(앱 변경 322의 "정의를 읽을 수 없음")는 이미 멈춘다. DDL 탭이 빈 글을 보이는 것을 오류로 바꿀지는
    따로 정한다(앱에서 보이는 것: 아래 "확인 (2026-12-20, 결함 538)").
- Oracle(결함 537·544·546·549에서 본 것, 고치지 않음):
  - 원본 줄이 없는데 개체가 있는 경우(이 계정이 원본을 읽지 못함)는 전처럼 빈 정의다. 패키지의 Modify는 본문 자리에 `DROP PACKAGE BODY`를
    둔다(선택 동작). 본문이 정말 없는지 읽지 못하는지 가르려면 권한을 따로 읽어야 한다.
  - YashanDB의 형식·패키지·독립 루틴·표 트리거(`YashanDBDataType`, `YashanDBPackage`, `YashanDBProcedureStandalone`, `YashanDBTableTrigger`)는
    정의 읽기를 재정의해 결함 546의 새로 읽기를 따르지 않는다(Oracle에서 고치기 전과 같은 꼴). 형식 본문도 원본 보기의 글(`TYPE BODY …`)이다.
    YashanDB 시험 서버가 없어 고치지 않았다(`ext.yashandb`).
  - 뷰의 열 목록(Columns 탭)은 노드를 새로 고치기 전까지 앞서 읽은 열이다. `ALL_VIEWS` 대체 글은 그 열 목록으로 `CREATE OR REPLACE VIEW 이름
    (열, …)`을 만들어, 다른 세션이 열을 바꿔 다시 만든 뷰의 글은 새 질의에 옛 열(예: 개체 뷰였을 때의 `SYS_NC_OID$`)이 남는다(결함 546에서 봄,
    결함 549에서 앱으로 확인: 실행하면 ORA-01730). 오래된 열 캐시라 결함 514·516의 결정대로 새로 고침에 맡겼다. 대체 글만 맞추려면 그 글의 열
    이름을 `ALL_VIEWS`를 읽을 때 카탈로그(`ALL_TAB_COLS`)에서 함께 읽는 방법이 있다(열 캐시는 그대로, H2 2.x 뷰의 글과 같은 방법). 따로 정한다.
  - YashanDB 뷰·구체화된 뷰(`YashanDBView`, `YashanDBMaterializedView`)는 정의 읽기를 재정의해 결함 549의 새로 읽기를 따르지 않는다(Oracle에서
    고치기 전과 같은 꼴). YashanDB 시험 서버가 없어 고치지 않았다(`ext.yashandb`).
  - YashanDB 표(`YashanDBTable`)는 Oracle의 `getDDL`을 쓰므로 의존 부분 주석도 함께 바뀐다. YashanDB가 "의존 개체 없음"에 `ORA-31608`과 같은
    번호를 주는지 확인하지 못했다(시험 서버 없음). 다른 번호면 보통 표의 DDL에도 주석이 생긴다. 트리거가 있는 표는 다른 스키마의 트리거 질의
    (결함 549, `ALL_TRIGGERS`와 `DBMS_METADATA.GET_DDL`)도 간다. 트리거 목록이 같은 보기와 열을 읽으므로 그 질의가 실패하리라 보지 않지만
    확인하지 못했다(실패하면 `-- Triggers:` 주석이 생긴다).
- 다른 드라이버의 같은 꼴(결함 537에서 찾음, 고치지 않음). 메타 모델이 돌려준 글은 Generic 개체가 정의 필드에 두지만 새로 읽기에서 다시 읽는다
  (결함 540, 위 "Generic 모델의 정의"). 자리 글을 돌려주는 것은 드라이버마다 남았다. 결함 540은 이 PC와 시험 서버에서 확인할 수 있는 H2 뷰와 SQL
  Server 테이블 형식만 고쳤다. HSQLDB(2.x)와 DuckDB 드라이버는 이 PC에 없어(내려받지 않음) 고치지 않았다.
  - 읽기 오류를 자리 글로 바꿈: DuckDB 뷰(`DuckMetaModel.getObjectDDL`, 오류는 경고만 남기고
    `null`, 뷰는 그때도 `-- DuckDB view definition not found`, 테이블은 생성한 DDL로 대신함),
    Ocient 뷰(`OcientMetaModel.getViewDDL`, 오류면 Generic의 "not available"), Altibase(`AltibaseMetaModel`: `DBMS_METADATA` 오류를 삼키고 카탈로그로,
    글이 너무 길면 `-- DDL is too long to be fetched.`를 정의로 둠, 동의어의 대상을 읽지 못하면 대상 없는 `CREATE SYNONYM`), ShardSphere 스트림
    (`StreamTable`, `ContinuousObject`), IoTDB 표(`IoTDBTableMetaModel`, 열 정보를 읽지 못하면 `DROP TABLE`만 남은 DDL).
  - 행이 없으면 자리 글: DB2 i 뷰·루틴(`DB2IMetaModel`), DB2 z/OS 뷰(`DB2ZOSMetaModel`), Exasol 뷰(`ExasolView`, 행이 없으면 시스템 개체로 봄),
    HANA 뷰·루틴·트리거(`HANAMetaModel`), HSQLDB 뷰·루틴(`HSQLMetaModel.getViewDDL`·`getProcedureDDL`), Netezza 뷰·루틴(`NetezzaMetaModel`), Trino
    뷰(`TrinoMetaModel`), Mimer(`MimerUtils`의 `SOURCE_NOT_AVAILABLE`, 뷰는 `CREATE VIEW … AS` 머리 뒤에 붙음), SQL Server의 Generic 모델(Sybase·
    SQL Anywhere 루틴, `SQLServerMetaModel`), GizmoSQL 뷰(`GizmoSQLMetaModel`, 오류 글에 `Catalog Error`가 있으면 "지원하지 않음" 글).
  - 결함 540에서 더 찾은 것(고치지 않음, SQLite 정의와 H2 2.x 뷰·별칭은 결함 541에서 고침):
    - SQL Server Generic 모델의 SQL Server 경로(`SQLServerMetaModel.extractSource`): 행이 없으면 빈 글. 지운 프로시저·트리거의 DDL 탭이 빈 글이다.
      CLR 모듈처럼 `sys.sql_modules`에 행이 없는 개체도 있어 "없음"과 가르려면 카탈로그를 더 읽어야 한다. 이 드라이버(SQL Server (Deprecated))는
      전용 드라이버로 바뀌어(`replace`) 새 연결에서 고를 수 없다.
    - HSQLDB 뷰의 정의는 `CREATE VIEW AS 질의`로 뷰 이름이 없다(정상 출력, 실행하면 구문 오류로 보임). `VIEW_DEFINITION`이 NULL이면
      `CREATE VIEW AS null`이다. HSQLDB 루틴은 이름이 같은 루틴(오버로드)이 여럿이면 첫 행의 정의를 쓴다. HSQLDB 트리거(`HSQLTrigger`)는
      목록 행으로 정의를 만들어 새로 읽기에서도 목록을 다시 읽기 전의 글이다. HSQLDB 드라이버가 이 PC에 없어 결함 541에서도 고치지 않았다.
    - `GenericView`는 저장되지 않은 새 뷰라도 새로 읽기 옵션이면 편집기가 넣은 글을 버린다(MySQL은 저장된 개체만 다시 읽음).
  - Generic의 뷰 관리자(`GenericViewManager`)는 Modify에서 정의 글을 그대로 실행한다(결함 542에서 H2만 고침, 위 "H2 뷰"). 정의가 `OR REPLACE` 없는
    `CREATE VIEW` 문 전체인 드라이버는 있는 뷰에서 같은 "already exists"로 실패할 것으로 보인다(코드로만 봄: Derby의 `SYSVIEWS.VIEWDEFINITION`,
    DuckDB의 `duckdb_views().sql`, HSQLDB는 이름 없는 `CREATE VIEW AS …`). 드라이버가 이 PC에 없어 확인하지 못했다. Mimer·SQLite·ClickHouse·CUBRID·
    SQL Server Generic 모델은 자기 관리자가 있다.
  - 원본이 정말 없거나 지원하지 않음(같은 꼴이 아님): CUBRID Java 루틴·새 트리거, Altibase 패키지 안 루틴·본문 없는 패키지, Generic 메타 모델의
    기본값, YashanDB(`-- EMPTY DDL`, `-- ??? CUSTOM SOURCE`, 기본 제공 형식), DB2·Derby의 지원하지 않는 개체, PostgreSQL 새 이벤트 트리거.
  - PostgreSQL·KingbaseES 집계 함수의 읽기 오류 주석은 정의 필드에 둔다(결함 521의 설계, [postgresql-schema-ddl.md](postgresql-schema-ddl.md)).

## 확인 (2026-12-19, 결함 511)

SQL Server 2022와 MariaDB 11.8, 시험용 데이터베이스 `chr_511`에 기본 키·검사 제약·외래 키·인덱스를 가진 테이블을 두었다(SQL Server `t`와 `n`,
MariaDB `n`, 참조 대상 `p`). SQL Server 연결은 부트스트랩 질의 `SET LOCK_TIMEOUT 3000`을 썼다. 앱을 새로 띄워 `t`의 열만 읽어 둔 뒤, 두 번째
연결(컨테이너의 sqlcmd)이 `BEGIN TRAN; ALTER TABLE dbo.t NOCHECK CONSTRAINT t_p_fk`로 `t`의 스키마 수정 잠금을 쥔 동안 `t`의 DDL 탭을 열었다.
키·검사 제약·외래 키·인덱스 목록 질의가 잠금 시간 초과(1222)로 실패한다.

- 고치기 전: DDL 탭이 오류 없이 열만 있는 `CREATE TABLE`과 빈 "foreign keys" 단락을 보였다. 기본 키, 검사 제약, 인덱스, 외래 키가 말없이 없었다.
- 고친 뒤: `CREATE TABLE` 앞에 `-- Constraints: SQL Error [1222] …`, `-- Check constraints: …`, `-- Indexes: …`, "foreign keys" 단락에
  `-- Foreign keys: …`가 있고 그 뒤에 `;`가 없다.
- 잠금이 풀린 뒤 같은 세션에서, 그리고 연결을 끊고 다시 연결한 뒤 다시 연 `t`의 DDL은 모두 있었고 고치기 전의 같은 경우와 글자 하나까지 같았다.
- 잠금 없는 테이블(SQL Server `n`, MariaDB `n`)의 DDL은 고치기 전과 고친 뒤(다시 연결한 뒤 포함) 글자 하나까지 같았다.
- 인덱스 하나만 실패하는 경우와 외래 키 하나만 실패하는 경우는 코드로만 확인했다(목록 질의가 먼저 실패한다).

## 확인 (2026-12-20, 결함 514)

SQL Server 2022와 PostgreSQL 17, 시험용 데이터베이스 `chr_514`. 연결은 부트스트랩 질의로 잠금 시간 제한 3초(`SET LOCK_TIMEOUT 3000`,
`SET lock_timeout = 3000`)를 썼다. 앱 안 테스트 에이전트가 DDL 탭, DDL 보기, Generate SQL ▸ DDL을 열고 그 글이나 오류 창을 잡았다.

- 오래된 열 캐시: 앱을 새로 띄워 `t`의 열만 읽어 둔 뒤 두 번째 연결(컨테이너의 sqlcmd·psql)이 `t`에 새 열과 그 열의 고유 키·외래 키·인덱스를
  더했다.
  - 고치기 전: 세 곳 모두 SQL Server는 `CONSTRAINT t_c2_uk UNIQUE ()`와 `… FOREIGN KEY () REFERENCES chr_514.dbo.p(id)`, PostgreSQL은
    `… FOREIGN KEY () REFERENCES <?>()`를 오류 없이 보였다(PostgreSQL의 고유 키·인덱스는 서버의 정의 글이라 맞았다).
  - 고친 뒤: 세 곳 모두 `Can't read the columns of t_c3_uk in chr_514.dbo.t`(SQL Server), `Can't read the columns of t_c3_fk in public.t`
    (PostgreSQL)로 멈췄다. 오류 창은 첫 줄(`Can't generate the script`, `Could not generate SQL.`) 다음에 이 글을 보였다. 새로 고친 뒤의 DDL은 새 열과
    그 키·외래 키·인덱스를 모두 담았다.
- 인덱스(사용자 결정 "인덱스만 주석" 뒤, SQL Server): `t`의 열만 읽어 둔 뒤 두 번째 연결이 새 열 `c4`와 인덱스 `t_c4_ix (c4)`를 더하고 앱이 `t`의
  인덱스·키·외래 키를 읽었다. SQL Server와 PostgreSQL은 캐시에 없는 열도 인덱스 열 행으로 두고(열 속성만 비음) 저장된 인덱스는 서버의 정의 글을
  쓰므로, 이 경우 DDL은 멈추지 않고 `t_c4_ix (  [c4] ASC  )`를 썼다(잠금으로 정의 글을 다시 읽지 못하게 해도 읽어 둔 글을 씀). 열이 없는 인덱스는
  이 두 DB에서 만들 수 없어, 앱 안 테스트 에이전트가 `t_c4_ix` 개체의 읽어 둔 열과 정의 글을 비우고(시뮬레이션) `t`의 스키마 수정 잠금을 쥔 동안
  열었다: DDL 탭, DDL 보기, Generate SQL ▸ DDL 모두 `CREATE TABLE` 다음에 `-- Index t_c4_ix: no columns to write (an expression index, or columns not
  read yet; refresh the table)`(끝에 `;` 없음)를 쓰고 `t_v_ix`와 외래 키를 이어 썼다. 같은 때 인덱스 노드의 DDL 보기는 인덱스 자신의 정의 글을
  읽으므로 `Error reading index definition` / `Lock request time out period exceeded.` / `Msg 1222, State S0051` 오류 창이었다. Generic 모델의 식
  인덱스(Firebird `COMPUTED BY`)는 시험 서버가 없어 코드로만 확인했다.
- 서버 오류의 표시: 두 번째 연결이 SQL Server `u`의 스키마 수정 잠금, PostgreSQL 뷰 `w`의 `ACCESS EXCLUSIVE` 잠금을 쥔 동안 연 DDL. 창 폭 1000
  (DDL 탭 폭 약 380)에서 고치기 전 DDL 탭은 한 줄(`Can't generate the script Error reading view definition: ERROR: can…`)로 잘렸고, 고친 뒤에는
  `Can't generate the script` / `Error reading view definition: ERROR: canceling statement due to lock timeout`(줄을 바꿈) / `State 55P03`,
  `Can't generate the script` / `SQL Error [1222] [S0051]: Lock request time out period exceeded.`로 다 보였다. DDL 보기와 Generate SQL ▸ DDL의
  오류 창은 고치기 전과 같았다(첫 줄, 빈 줄, 서버의 글과 번호).
- 잠금 없는 테이블(`n`: 기본 키, 고유 키, 검사 제약, 외래 키, 두 열 인덱스)의 DDL은 세 곳 모두 고치기 전과 고친 뒤(인덱스를 주석으로 바꾼 뒤의
  빌드 포함, SQL Server) 글자 하나까지 같았다.
- 열을 읽는 중의 서버 오류(오류 번호가 있는 `ColumnsReadException`)는 만들 수 없었다. 번들된 드라이버는 키·인덱스의 열을 목록과 함께 읽어 두므로
  잠금은 목록 읽기를 실패시킨다(결함 511의 주석). 외래 키만 쓰는 경우의 다시 던지기는 코드로만 확인했다.
- 스키마 비교의 스크립트 생성은 같은 `getPersistActions`를 지나 오류를 올린다(코드로만 확인).

## 확인 (2026-12-20, 결함 517)

SQL Server 2022와 PostgreSQL 17, 시험용 데이터베이스 `chr_517`. 연결은 부트스트랩 질의로 잠금 시간 제한 3초를 썼다. 앱 안 테스트 에이전트가 DDL 탭,
DDL 보기, Generate SQL ▸ DDL을 열고 그 글을 저장했고, 같은 글을 모델의 스크립트 구문 분석기(`SQLScriptParser.parseScript`)로 나눴다. SQL Server에는
주석으로 끝나는 뷰 둘(`v1`: 다음 줄의 주석, `v2`: 같은 줄의 주석)과 프로시저 둘(`pr`: `END` 다음 줄의 주석, `pr2`: `;` 뒤 같은 줄의 주석)을 두었다.

- PostgreSQL, 두 번째 연결(컨테이너의 psql)이 `t`에 `ACCESS EXCLUSIVE` 잠금을 쥔 동안 `t`와 함수 `f`를 함께 고른 Generate SQL ▸ DDL: 고치기 전
  `-- Table Policies: SQL Error [55P03]: …;`, 고친 뒤 `;` 없음. `t`만의 DDL 탭·Generate SQL은 전후 같았다(결함 511 규칙으로 이미 맞음).
- SQL Server, 두 번째 연결이 `t`의 스키마 수정 잠금을 쥔 동안(열은 읽어 둠) `t`의 DDL은 전후 같았고(`-- Foreign keys: …`로 끝나며 `;` 없음), `t`와
  `pr2`를 고른 Generate SQL은 `pr2` 뒤의 `;`만 없어졌다.
- SQL Server의 주석으로 끝나는 정의(잠금 없음): 고치기 전 DDL 탭·DDL 보기·Generate SQL이 `-- v2 note after the query;`, `-- pr note on its own line;`,
  `-- pr2 note after the statement;`였고 `v1`은 구분자가 없었다. `v2`, `pr`, `pr2`를 함께 고른 Generate SQL을 구문 분석기가 한 문장으로 나눴다.
  고친 뒤 `v1`·`v2`·`pr`은 주석 다음 줄에 `;`, `pr2`는 붙이지 않았고, 같은 글을 세 문장으로 나눴다.
- Schema Compare 스크립트의 글(`SourceScripts.generateContainerScript`, PostgreSQL 방언, 동작 하나를 넣어 시험): 다음 줄 주석·같은 줄 주석은 주석
  안의 `;`에서 다음 줄의 `;`로, `;` 뒤의 주석은 붙이지 않음으로 바뀌었다. 주석이 없는 글, `;`로 끝나는 글, 문자열 안에 `--`가 있는 글은 전후 같았다.
- 주석으로 끝나지 않는 개체(SQL Server 테이블 `n`·뷰 `nv`·프로시저 `np`와 둘씩의 조합, PostgreSQL 테이블 `n`·함수 `f`와 그 조합)의 DDL 탭·DDL 보기·
  Generate SQL은 고치기 전과 고친 뒤, 연결을 끊고 다시 연결한 뒤 모두 글자 하나까지 같았다.
- Agent의 DDL 도구는 글 끝에 구분자를 붙이지 않고(`generateTableDDL`·정의 글을 그대로 줌), 데이터 전송의 대상 테이블 DDL은 코드가 만든 문만
  잇는다(`DROP TABLE`·`CREATE TABLE`). 코드로만 확인했다.

## 확인 (2026-12-20, 결함 516)

SQL Server 2022, 시험용 데이터베이스 `chr_516`. 연결은 부트스트랩 질의 `SET LOCK_TIMEOUT 3000`. 두 번째 연결(컨테이너의 sqlcmd)이 트랜잭션 안에서
스키마 수정 잠금을 쥐거나(`ALTER TABLE … ADD`, `DROP TYPE`) 앱이 목록을 읽어 둔 뒤 개체를 더했다. 앱 안 테스트 에이전트가 DDL 탭, DDL 보기,
Generate SQL ▸ DDL을 열고 그 글이나 오류 창을 잡았다. 고치기 전은 `command`의 같은 빌드, 고친 뒤는 이 변경의 빌드다.

- 잠금 없는 테이블 `n`(IDENTITY, 기본 키, 고유 키, 검사 제약, 외래 키, 포함 열 인덱스, 필터 인덱스, 비클러스터형 columnstore)과 테이블 형식
  `tt`: 세 곳의 글이 고치기 전과 고친 뒤(다시 연결한 뒤 포함) 글자 하나까지 같았다.
- 검사 제약(`addExtraDDLCommands`): 잠금 중 `c`의 DDL은 고치기 전과 고친 뒤 글자 하나까지 같았다(`-- Constraints`, `-- Check constraints`,
  `-- Indexes` 주석). 고치기 전에도 이 메서드는 불리지 않았다: 잠금 중 테이블 DDL 시간이 9.1초(읽기 세 번 × 3초)였고, 검사 제약 한 번 읽기가 3초다.
- 인덱스 정의 글을 읽지 못함(`x`의 부분을 읽어 둔 뒤 `x` 잠금): 고치기 전 세 곳 모두 `CREATE NONCLUSTERED INDEX x_v_fx ON chr_516.dbo.x (v);`
  (필터 `WHERE v > 0`이 빠짐). 고친 뒤 세 곳 모두 그 자리에 `-- Index x_v_fx: SQL Error [1222] [S0051]: Lock request time out period exceeded.`,
  뒤에 `;` 없음. 다시 연결한 뒤의 DDL은 필터를 담았다.
- 열 캐시에 없는 열의 columnstore 인덱스(`s`의 열을 읽어 둔 뒤 `c4`와 `s_cs (v, c4)`를 더함): 고치기 전 DDL 탭은 `Unexpected error (internal
  error)`, DDL 보기는 `Unexpected error` 오류 창(`SQLServerTableIndexColumn.getName`의 NPE). 고친 뒤 세 곳 모두 `-- Index s_cs: no columns to write
  (columns not read yet; refresh the table)`. 새로 고친 뒤 `c4`와 `s_cs (v, c4)`가 다 있었다.
- 키(`k`의 인덱스를 읽어 둔 뒤 `k_a_uk UNIQUE(a)`를 더함): 고치기 전 DDL에 기본 키만 있고 Keys에도 `k_a_uk`가 없었다(디버그 로그
  `Index '2' not found in table 'chr_516.dbo.k'`만). 고친 뒤 Keys에 `k_a_uk`(인덱스 없음)가 있고 세 곳 모두 `Can't read the columns of k_a_uk in
  chr_516.dbo.k`로 멈췄다. 같은 꼴로 `c`에 `c_v_uk`를 더한 뒤 테이블을 새로 고치면 `CONSTRAINT c_v_uk UNIQUE (v)`가 있었다.
- 외래 키: `q`의 인덱스를 읽어 둔 뒤 `q_b_uk`와 그것을 참조하는 `f_q_fk`를, 테이블 목록을 읽어 둔 뒤 새 테이블 `r`과 그것을 참조하는 `g_r_fk`를
  더했다. 고치기 전 두 외래 키가 DDL과 Foreign Keys에서 말없이 없었다(`Ref index 2 not found in table chr_516.dbo.q`, `Ref table … not found in
  schema dbo`). 고친 뒤 목록에 참조 키 없이 있고 DDL은 `Can't read the columns of f_q_fk in chr_516.dbo.f`, `… g_r_fk in chr_516.dbo.g`로 멈췄다.
  다시 연결한 뒤 두 외래 키가 DDL에 있었다.
- IDENTITY(`i`의 부분을 읽어 둔 뒤 `i` 잠금): 고치기 전 DDL 탭이 `id int NOT NULL`(IDENTITY(5,2) 없음)로 완전해 보였다. 고친 뒤 DDL 탭은
  `Can't generate the script` / `Can't read the identity of id in chr_516.dbo.i` / `SQL Error [1222] [S0056]: Lock request time out period exceeded.`,
  DDL 보기와 Generate SQL ▸ DDL은 같은 글의 오류 창이었다.
- 테이블 형식(다시 연결해 형식 목록만 읽은 뒤 `DROP TYPE dbo.tt`를 트랜잭션 안에서 쥠): 고치기 전 Generate SQL ▸ DDL이 `-- DROP TYPE tt;`만
  보였다. 고친 뒤 `Could not generate SQL.` / `SQL Error [1222] [S0051]: Lock request time out period exceeded.` 오류 창이었다. 형식 노드의 DDL 탭과
  DDL 보기는 테스트 에이전트가 형식 노드를 고르지 못해 보지 못했다(Generate SQL만).
- 외부 테이블의 `WITH (…)`은 시험 서버에 PolyBase가 없어 코드로만 확인했다. 인덱스 바꾸기에서 지우기 전에 멈추는 것도 코드로만 확인했다.

## 확인 (2026-12-20, 결함 519)

Oracle 23ai와 PostgreSQL 17. Oracle은 시험용 사용자 `CHR_519`에 패키지 셋(`PKG_NORMAL`; `PKG_CMT`: 머리는 `END PKG_CMT; -- 메모`, 본문은 `END`
다음 줄의 주석; `PKG_OPEN`: 머리가 `END PKG_OPEN -- 메모`로 `;` 없이 저장됨, INVALID), 프로시저 셋(`PR_NORMAL`, `PR_CMT`: `END PR_CMT; -- 메모`,
`PR_OPEN`: `END` 다음 줄의 주석, `;` 없음, INVALID), 테이블 `T_N`, 시퀀스 `SQ_N`을 두었다. PostgreSQL은 시험용 데이터베이스 `chr_519`에 끈 트리거
`t_trg`(설명 있음), 제약 트리거 `t_ctrg`, 보통 트리거 `n_trg`, 끈 이벤트 트리거(설명 있음), 본문 `$$` 안이 주석으로 끝나는 트리거 함수를 두었다.
앱 안 테스트 에이전트가 DDL 탭, DDL 보기, Generate SQL ▸ DDL, Modify 스크립트(`SourceScripts.generateAlter`)를 열고 그 글을 저장했고, 같은 글을 모델의
스크립트 구문 분석기(`SQLScriptParser.parseScript`)로 나눴다. 고치기 전은 `command`의 같은 빌드, 고친 뒤는 이 변경의 빌드다.

- Oracle 스키마 `CHR_519`의 DDL 탭·Generate SQL ▸ DDL: 고치기 전 `END PR_CMT; -- procedure note after END;`, `PR_OPEN`의 주석 줄 끝에 `;`가 붙어
  `PR_OPEN`과 `SQ_N`이 한 문장이었다(다섯 문장). 고친 뒤 `PR_CMT`에는 붙이지 않고 `PR_OPEN`은 주석 다음 줄에 `;`, 여섯 문장(사용자, 테이블,
  프로시저 셋, 시퀀스). 테이블 뒤의 `;`만 있는 줄이 없어졌다(위 "끝의 구분자"). 연결을 끊고 다시 연결한 뒤의 DDL 탭도 같았다.
- Oracle 패키지의 Modify 스크립트: `PKG_CMT`는 고치기 전 `-- spec note after END;`, `-- body note on its own line;`(`;`가 주석 안), 고친 뒤 붙이지
  않음. `PKG_OPEN`은 고치기 전 주석 안의 `;`와 다음 줄의 `;`(결함 517의 `renderScript`), 고친 뒤 다음 줄의 `;` 하나. 세 문장으로 나뉘는 것은 전후
  같다. 패키지의 DDL 탭·DDL 보기·Generate SQL ▸ DDL은 결함 517의 `SQLGeneratorDDL`을 지나 전후 같았다(`PKG_OPEN`의 머리는 주석 다음 줄의 `;`).
- 사용자 `CHR_519`의 Generate SQL ▸ DDL, 주석으로 끝나지 않는 개체(`PKG_NORMAL`, `PR_NORMAL`, PostgreSQL의 세 트리거·이벤트 트리거·두 함수)의
  DDL 탭·DDL 보기·Generate SQL ▸ DDL·Modify 스크립트는 고치기 전과 고친 뒤, 연결을 끊고 다시 연결한 뒤 모두 글자 하나까지 같았다.
- PostgreSQL 서버는 주석으로 끝나는 트리거 정의를 주지 않는다(`pg_get_triggerdef`, 이벤트 트리거는 모델이 쓰는 글). 그래서 앱 안 테스트 에이전트가
  읽어 둔 `t_trg` 정의를 주석으로 끝나는 글로 바꾸고(시뮬레이션, `setObjectDefinitionText`) 새로 고치지 않은 DDL을 읽었다. 같은 줄의 주석과 다음
  줄의 주석: 고치기 전 `;`가 주석 안에 들어가 `CREATE TRIGGER`와 `COMMENT ON`이 한 문장(두 문장), 고친 뒤 주석 다음 줄의 `;`로 세 문장. `;` 뒤의
  주석: 고치기 전 주석 끝에 `;`가 하나 더(세 문장, 겉모양만 틀림), 고친 뒤 붙이지 않음. 새로 고친 뒤의 DDL은 전후 같았다.
- `DO` 블록(`PostgreTriggerManager.makeAtomicAction`을 시험 글로 부름, 시뮬레이션): 주석으로 끝나는 문은 고치기 전 `-- note;`(블록 안에서 다음 문과
  이어짐), 고친 뒤 주석 다음 줄의 `;`. 주석이 없는 문의 블록은 전후 같았다.
- 쿼리 관리자의 열기(쿼리 창에 넣기만, 실행하지 않음): PostgreSQL 네 문장(`SELECT 1 AS a -- 메모`, `SELECT 2 AS b`, `SELECT 3 AS c; -- 메모`,
  `SELECT 4 AS d`)은 고치기 전 세 문장으로 나뉘었고 고친 뒤 네 문장, Oracle 두 문장은 한 문장에서 두 문장이 되었다. 복사는 같은 메서드의 글을
  클립보드에 넣는 것이라 실행하지 않았다(코드로만 확인).
- Altibase 계열(시험 서버 없음)과 GaussDB(시험 서버 없음)는 코드로만 확인했다.

## 확인 (2026-12-20, 결함 535)

MariaDB 11.8(앱에 번들된 드라이버)과 MySQL 8.4(이 PC에 이미 있던 MySQL Connector/J를 드라이버 파일로 지정, 내려받지 않음), 시험용
데이터베이스 `chr_535`에 표 `t`, 트리거 `trg_norm`·`trg_x`, 프로시저 `p_norm`·`p_x`, 함수 `f_norm`, MariaDB에는 시퀀스 `seq_norm`·`seq_x`를 두었다. 앱을 새로 띄워 개체 목록을 읽은 뒤(정의는 읽지 않음)
두 번째 연결이 `trg_x`·`seq_x`·`p_x`를 지웠다. 그다음 개체 세부 정보의 DDL 탭을 두 번(문서를 닫고 다시 염), Generate SQL ▸ DDL, Modify를
차례로 열고, 두 번째 연결이 세 개체를 다른 본문으로 다시 만든 뒤 같은 모델 개체(새로 고치지 않음)의 DDL 탭과 Modify를 다시 열었다.

- 고치기 전: 첫 DDL 탭은 오류(`SQL Error [1360] … Trigger does not exist`, 시퀀스 1146, 프로시저 1305)였고, 두 번째 DDL 탭부터는 오류 없이
  `-- (conn=…) Trigger does not exist`, `-- (conn=…) Table 'chr_535.seq_x' doesn't exist`, `(conn=…) PROCEDURE p_x does not exist;`(주석이 아닌
  글)를 정의로 보였다. Generate SQL ▸ DDL도 같은 글이었다. 프로시저의 Modify는 `DROP PROCEDURE IF EXISTS chr_535.p_x;` 뒤에
  `(conn=…) PROCEDURE p_x does not exist$$`를 만들 문으로 둔 스크립트였다. 다시 만든 뒤에도 DDL 탭·Modify는 같은 오류 글이었다(그 Modify를
  실행하면 다시 만든 프로시저를 지운다). 트리거의 Modify는 정의가 주석뿐이라 "정의를 읽을 수 없다"는 오류 창이었다. MySQL도 같았다.
- 고친 뒤: 두 번째 DDL 탭도 같은 서버 오류였고, Generate SQL ▸ DDL과 Modify는 서버 오류(번호, SQLSTATE, 글)를 보이는 오류 창이었다. 다시 만든
  뒤에는 새로 고치지 않아도 DDL 탭이 지금 정의(`… NEW.id + 3`, `START WITH 100`의 시퀀스, `SELECT 3`)를, Modify가 그 정의로 만든 스크립트를
  보였다. MySQL도 같았다.
- 지우지 않은 개체(`trg_norm`, `seq_norm`, `p_norm`, `f_norm`)의 DDL 탭, Generate SQL ▸ DDL, Modify 글은 고치기 전후 바이트까지 같았다(MariaDB·MySQL).
  데이터베이스 `chr_535`와 표 `t`의 DDL 탭은 고친 뒤 서버의 `SHOW CREATE DATABASE`·`SHOW CREATE TABLE` 글과 같았다. 데이터베이스를 새로 고친 뒤와
  다시 연결한 뒤에도 같았다.
- 여러 줄 오류 글과 서버가 행을 주지 않는 경우는 시험 서버에서 만들 수 없어 코드로만 확인했다.

## 확인 (2026-12-20, 결함 538)

MariaDB 11.8(번들 드라이버)과 MySQL 8.4(이 PC에 이미 있던 MySQL Connector/J, 해시 확인, 내려받지 않음). 시험용 데이터베이스 `chr_538`에 표 `t`, 뷰
`v_a`(`t`를 읽음)·`v_b`(`v_a`를 읽고 글자값 안에 `` `chr_538`.`v_a` ``가 있음)·`v_x`, 트리거·프로시저·함수, MariaDB에는 시퀀스·패키지를 두고,
`chr_538x`에 `chr_538`의 개체를 읽는 뷰 `v_near`·`v_far`(하위 질의, 별칭)와 확인 옵션 뷰 `v_chk`(`ALGORITHM=MERGE … WITH CASCADED CHECK OPTION`)·
`v_loc`(`WITH LOCAL CHECK OPTION`)를 두었다. 연결은 기본 DB가 `chr_538`인 것과 `chr_538x`인 것.

- 새로 읽기: `_x` 개체의 DDL 탭을 연 뒤 두 번째 연결이 정의를 바꾸고(트리거 `+5`, `SELECT 5`, 뷰에 열 `id5`, 시퀀스 `START WITH 50 INCREMENT BY 5`,
  패키지 본문 `RETURN 5`) DDL 탭과 Modify를 다시 열었다. 다음에 개체를 지우고 DDL 탭, Generate SQL ▸ DDL(트리거), Modify를 열었다. 다음에 다른 정의로
  다시 만들고(`+6` 등) DDL 탭을 열었다. 노드는 새로 고치지 않았다.
  - 고치기 전: 바꾼 뒤, 지운 뒤, 다시 만든 뒤 모두 처음 정의(`+2`, `SELECT 2`, 열 하나의 뷰, `start with 1`, `RETURN 2`)를 오류 없이 보였고, Modify도
    처음 정의로 지우고 다시 만드는 스크립트였다(두 서버).
  - 고친 뒤: 바꾼 뒤와 다시 만든 뒤에는 지금 정의를, 지운 뒤에는 서버 오류(트리거 1360, 프로시저·패키지 1305, 뷰·시퀀스 1146)를 DDL 탭과 Generate SQL·
    Modify의 오류 창에 보였다(두 서버).
- 뷰의 이름: 고치기 전 기본 DB `chr_538`인 연결에서 MySQL은 모든 뷰(`chr_538x`의 뷰 포함)의 질의에서 `chr_538`을 뺐고(`from v_a`), MariaDB는
  `chr_538`의 뷰에서 그 DB와 뷰 이름의 DB를 뺐다(`VIEW v_a AS … from t`). 고친 뒤 모든 이름에 DB가 붙었다. 확인 옵션은 전후 같았다.
  - 표 `t`와 뷰를 모두 지운 뒤(DB는 남김), 앱의 스크립트 나누기로 표의 DDL 탭 글을 `chr_538` 연결에서, 뷰 여섯의 DDL 탭 글을 `chr_538x` 연결에서
    차례로 실행했다. 고치기 전: MariaDB는 `v_a`·`v_b`·`v_far`가 1146(`chr_538x.t`·`chr_538x.v_a` 없음, `v_a`를 못 만들어 `v_far`도), MySQL은 여섯이
    모두 1146. 고친 뒤: 두 서버 모두 일곱 문장이 실행되어 각 개체가 제 DB에 만들어졌다(카탈로그로 확인). Generate SQL ▸ DDL로 일곱을 한 번에 만든 글은
    `chr_538` 창에서 전후 모두 실행됐다. 다시 만든 뷰의 저장된 질의와 확인 옵션은 원래 뷰와 같았다(`VIEW_DEFINITION`의 MD5, `CHECK_OPTION`).
- 바꾸지 않은 개체(표 `t`, 트리거·프로시저·함수, 시퀀스·패키지, MariaDB의 `chr_538x` 뷰 넷과 MySQL의 `v_loc`)의 DDL 탭, Generate SQL ▸ DDL, Modify
  글은 고치기 전후 바이트까지 같았다. 데이터베이스를 새로 고친 뒤와 다시 연결한 뒤에도 같았다. 그 밖의 뷰 글은 이름에 DB가 붙은 줄만 달랐다.
- 프로시저 정의를 볼 권한이 없는 사용자(시험용 사용자, `chr_538`에 `SELECT`·`EXECUTE`만, 끝에 지움): 두 서버 모두 프로시저·함수의 DDL 탭은 오류 없이 빈
  글이고, Modify는 "The definition of chr_538.p_norm cannot be read." 오류 창이었다(이 결함에서 바꾸지 않음, 위 "남은 것"). 뷰의 DDL 탭은 저장된 질의가
  비어 `SHOW CREATE VIEW`로 읽고, 서버 오류(1142 `SHOW VIEW command denied`)를 보였다.
- 뷰가 행 없이 읽히는 경우(서버는 없는 뷰에 1146 오류를 줌)는 만들 수 없어 코드로만 확인했다.

## 확인 (2026-12-20, 결함 537)

Oracle AI Database 26ai Free(23.26), 시험용 사용자(스키마) `CHR_537`(로그인 없음)에 표 `T`, 구체화된 뷰 `MV_NORM`·`MV_X`, 뷰 `V_NORM`·`V_X`,
`JAVA SOURCE` `JNorm`·`JX`·`SrcY`(클래스 `JY`)와 클래스 파일에서 올린 클래스 `JBin`(디버그 정보 없음)·`JBin2`(있음), 패키지 `PKG_X`·`PKG_Y`(본문
있음)·`PKG_NB`(명세만), 테이블스페이스 `CHR_537_TS`를 두었다. 앱을 새로 띄워 정상 개체의 DDL 탭과 Generate SQL ▸ DDL을 연 뒤 목록을 읽고(정의는
읽지 않음), 두 번째 세션이 `MV_X`·`V_X`·`JX`(원본)·`CHR_537_TS`·`PKG_Y` 본문을 지웠다. 그다음 DDL 탭을 두 번(문서를 닫고 다시 염), Generate
SQL ▸ DDL을 차례로 열고, 두 번째 세션이 다른 글로 다시 만든 뒤 같은 모델 개체(새로 고치지 않음)의 DDL 탭을 다시 열었다.

- 고치기 전: 구체화된 뷰는 첫 DDL 탭부터 오류 없이 `/* Error generating materialized view DDL: SQL Error [31603] … */`를, 테이블스페이스는
  `-- EMPTY DDL`을, Java 클래스는 `-- No source code found for Java class JX`를 DDL로 보였고 Generate SQL ▸ DDL도 같은 글이었다. 다시 만든 뒤에도
  셋 다 그 글이 남았다. 뷰는 `-- Oracle view definition is not available`(다시 만든 뒤에는 지금 정의), `PKG_Y`의 `P3`와 `PKG_NB`의 `P2`는
  "Unexpected error (internal error)"였다. `JY`는 원본(`SrcY`)이 있는데도 "No source code found"였다.
- 고친 뒤: DDL 탭은 두 번 다 서버 오류(ORA-31603, 구체화된 뷰·뷰·테이블스페이스), `Java class CHR_537.JX not found`, `Body of package
  CHR_537.PKG_Y not found`였고, Generate SQL ▸ DDL은 같은 오류 창이었다. 다시 만든 뒤에는 새로 고치지 않아도 지금 정의(`… WHERE ID > 0`의
  구체화된 뷰·뷰, `return 5`의 `JX`, `SIZE 9437184`의 테이블스페이스, 새 본문의 `P3`)를 보였다. `JY`는 `SrcY`의 글, `P2`는 `Body of package
  CHR_537.PKG_NB not found`였다.
- 정상 개체(`MV_NORM`, `V_NORM`, `T`, `JNorm`, `JBin`, `JBin2`, `USERS` 테이블스페이스, `PKG_X`의 `P1`)의 DDL 탭 글과 네 개체의 Generate SQL ▸
  DDL 글은 고치기 전후 바이트까지 같았다. `JBin`·`JBin2`는 전처럼 `-- No source code found for Java class …`(원본이 정말 없음)다.
  구체화된 뷰를 새로 고친 뒤, 연결을 끊고 다시 연결한 뒤에도 DDL 탭이 지금 정의였다.
- `DBMS_METADATA`가 행을 주지 않는 경우, Java 원본이 있는데 줄을 읽지 못하는 경우, 다른 스키마의 뷰를 `SELECT_CATALOG_ROLE` 없이 읽는 경우는
  시험하지 않았다(코드로만 확인).

## 확인 (2026-12-20, 결함 540)

H2 2.2.220(이 PC에 이미 있던 jar를 H2 Embedded V.2.1 드라이버 파일로 지정, 내려받지 않음), SQLite(번들 드라이버), SQL Server 2022(시험용
데이터베이스 `chr_540`, 전용 드라이버와 Generic 모델의 SQL Server (Deprecated) 드라이버를 번들 jar로)에서 확인했다. 같은 DB에 두 번째 연결을 두었다.
앱을 새로 띄워 목록을 읽고(H2 뷰는 정의를 읽지 않음, SQLite·Generic 모델의 트리거·프로시저는 DDL 탭으로 정의를 한 번 읽음) 두 번째 연결이
개체를 지운 뒤 DDL 탭을 두 번(문서를 닫고 다시 염), Generate SQL ▸ DDL을 열고, 두 번째 연결이 다른 본문으로 다시 만든 뒤 같은 모델 개체(새로
고치지 않음)의 DDL 탭을 다시 열었다.

- H2 뷰 `V_X`: 고치기 전에는 DDL 탭 두 번과 Generate SQL ▸ DDL이 오류 없이 `-- H2 view definition not found`를 정의로 보였다. 고친 뒤
  DDL 탭은 두 번 다 `Can't generate the script`와 `View PUBLIC.V_X definition not found`를, Generate SQL ▸ DDL은 같은 오류 창을 보인다. 다시
  만든 뒤에는 새로 고치지 않아도 새 정의다(고치기 전과 같음).
- SQLite 트리거 `trg_x`, SQL Server Generic 모델의 프로시저 `p_x`·트리거 `trg_x`: 고치기 전에는 지운 뒤에도, 다른 본문으로 다시 만든 뒤에도
  처음 읽은 정의(`'x2'`, `SELECT 2`)가 오류 없이 보였다. 고친 뒤 지운 뒤에는 서버가 돌려준 빈 글이고(SQLite는 결함 541에서 오류로 고침, SQL Server Generic
  모델은 위 "남은 것"), 다시 만든 뒤에는 새로 고치지 않아도 새 본문(`'x3'`, `SELECT 3`)이다.
- SQL Server 테이블 형식: `tt_norm`의 DDL 탭을 연 뒤 두 번째 연결이 `tt_late`를 만들고 Data Types 폴더를 새로 고쳤다. 고치기 전에는 `tt_late`의
  DDL 탭 두 번과 Generate SQL ▸ DDL이 `-- Error generating table DDL`, `-- Table type 번호 not found in system catalog (4)`를 오류 없이 보였다.
  고친 뒤 DDL 탭은 두 번 다 `Table type dbo.tt_late definition not found (refresh the database)`를, Generate SQL ▸ DDL은 같은 오류 창을 보인다.
  DB 노드를 새로 고치면 `CREATE TYPE dbo.tt_late AS TABLE` DDL이다.
- 정상 개체의 출력은 고치기 전과 바이트가 같다: H2 `V_NORM`, SQLite `trg_norm`, Generic 모델의 `p_norm`·`trg_norm`·`v_norm`(각 DDL 탭과
  Generate SQL ▸ DDL), 지우기 전의 `p_x`·`trg_x`·SQLite `trg_x`, 테이블 형식 `tt_norm`(DDL 탭, Generate SQL ▸ DDL), DB를 새로 고친 뒤의
  `tt_late`, 다시 만든 H2 `V_X`. 연결을 끊고 다시 연 뒤와 스키마를 새로 고친 뒤에도 같은 글이다.

## 확인 (2026-12-20, 결함 541)

SQLite 3.54.1(번들 드라이버)과 H2 2.2.220(이 PC에 이미 있던 jar를 H2 Embedded V.2 드라이버 파일로 지정, 내려받지 않음)의 시험용 파일 DB에서
확인했다. 같은 DB에 두 번째 연결을 두고, 고치기 전과 뒤에 같은 순서로 앱에서 DDL 탭을 두 번(문서를 닫고 다시 염), Generate SQL ▸ DDL을 열었다.

- SQLite: 트리거 `trg_x`·뷰 `v_x`·표 `t_x`의 DDL 탭을 한 번 연 뒤 두 번째 연결이 지웠다. 고치기 전에는 트리거의 DDL 탭이 오류 없이 비었고, 뷰는
  `-- Can't generate DDL: table editor not found for …SQLiteView`, 표는 `-- Constraints: SQL Error: Table not found: 't_x'`와 열 없는
  `CREATE TABLE t_x ( );`였다(빈 정의를 받은 뒤 모델로 만든 글). 고친 뒤 DDL 탭은 두 번 다 `Trigger trg_x`·`View v_x`·`Table t_x definition not
  found`, Generate SQL ▸ DDL은 같은 오류 창이다. 다른 글로 다시 만든 뒤에는 새로 고치지 않아도 새 정의다(고치기 전과 같음).
- SQLite 읽기 오류: 두 번째 연결이 `BEGIN EXCLUSIVE`를 둔 동안 고치기 전에는 뷰가 위 주석 글, 트리거가 빈 글이었다(표만 다른 읽기에서 오류).
  고친 뒤 셋 다 `SQL Error [5]: [SQLITE_BUSY] … (database is locked)`이고, `COMMIT` 뒤에는 전과 같은 정의다.
- SQLite 내부 표: 시스템 개체를 보이게 한 연결에서 `sqlite_schema`(행 없음, 전처럼 모델로 만든 `CREATE TABLE sqlite_schema (…)`)와
  `sqlite_sequence`(행의 글)는 고치기 전과 바이트가 같다. `sqlite_`로 시작하는 표·뷰·트리거·인덱스는 대소문자와 관계없이 "object name reserved for
  internal use"로 만들어지지 않았고, `sqlite_master`에 스키마 표 이름의 행은 0개였다.
- H2 뷰: 고치기 전 DDL 탭·Generate SQL ▸ DDL은 질의뿐이었고, `V_COLS(X, Y)`도 열 이름 없이 `SELECT "ID", "A" …`였다. 고친 뒤
  `CREATE FORCE VIEW PUBLIC.V_COLS COMMENT 'two columns'(X, Y) AS` 다음 줄에 질의다. 빈 H2 DB에 `V_COLS`의 Generate SQL ▸ DDL을 실행하면 고치기 전에는
  `Table "T" not found`, 고친 뒤 오류 0개로 뷰가 생긴다(`STATUS = INVALID`, 표가 없으므로). 표 `T`와 두 뷰의 Generate SQL ▸ DDL을 실행하면 두 뷰가
  `VALID`, 열 `X, Y`와 설명이 그대로 생긴다(고치기 전에는 뷰가 생기지 않음). 표 DDL의 인덱스 문 하나는 전과 같이 실패했다(결함 542에서 고침).
- H2 별칭 `MY_X`(`FOR "java.lang.Math.abs(long)"`): 두 번째 연결이 지운 뒤 고치기 전에는 DDL 탭 두 번과 Generate SQL ▸ DDL이 지운 별칭의 글을,
  `negateExact(int)`로 다시 만든 뒤에도 옛 글을 보였다. 고친 뒤에는 `Alias PUBLIC.MY_X definition not found`, 다시 만든 뒤에는 새 글이다. 앱이
  원본 글 별칭(`AS $$ … $$`)을 막아 두어(내장 H2의 허용 클래스 설정) Java 메서드 별칭만 시험했다.
- 정상 개체의 출력은 고치기 전과 바이트가 같다: SQLite `t`·`v_norm`·`trg_norm`(DDL 탭, Generate SQL ▸ DDL), 지우기 전·다시 만든 뒤의 `trg_x`·
  `v_x`·`t_x`, 내부 표 둘, SQLite 뷰의 Modify 글, H2 표 `T`, 별칭 `MY_ABS`(DDL 탭, Generate SQL ▸ DDL). 노드를 새로 고친 뒤와 연결을 끊고 다시 연
  뒤에도 같다. H2 1.x는 jar가 없어 확인하지 못했다(그 경로는 바뀌지 않음).

## 확인 (2026-12-20, 결함 542)

H2 2.2.220(이 PC에 이미 있던 jar를 H2 Embedded V.2.1 드라이버 파일로 지정, 내려받지 않음)의 시험용 파일 DB에 표 `P`(기본 키), `T`(이름 있는
기본 키 `PK_T`, 고유 제약 `UQ_A`, 이름 없는 고유 제약, `P`를 참조하는 외래 키 `FK_P`, 보통 인덱스 `IX_B`, 사용자 고유 인덱스 `UX_BA`), `N`(인덱스
`IX_N`만), 뷰 `V_MOD`, `V_COLS(X, Y)`(설명 있음)를 두고 두 번째 연결로 카탈로그를 읽었다. 고치기 전과 뒤에 같은 순서로 앱에서 확인했다.

- 뷰 Modify: 탐색기의 Modify가 연 쿼리 창에서 `V_MOD`의 질의에 열 `B`를 더하고(열 목록도 `(ID, A, B)`로) F5, `V_COLS`의 `WHERE "ID" > 1`을
  `> 2`로 고쳐 F5. 고치기 전에는 둘 다 `View "V_MOD" already exists`(90038)이고 카탈로그(`INFORMATION_SCHEMA.VIEWS`·`COLUMNS`)는 그대로였다.
  고친 뒤 창의 글은 `CREATE OR REPLACE FORCE VIEW PUBLIC.V_MOD(ID, A) AS …`, `CREATE OR REPLACE FORCE VIEW PUBLIC.V_COLS COMMENT 'two
  columns'(X, Y) AS …`로 열리고, 실행은 오류 없이 끝나며 카탈로그에 새 질의(열 `ID, A, B`, `WHERE "ID" > 2`와 설명 `two columns`)가 있다.
  노드를 새로 고친 DDL 탭은 새 질의의 `CREATE FORCE VIEW`이고, 다시 연 Modify 글을 고치지 않고 실행해도 오류가 없다.
- 표 DDL: 고치기 전 `T`의 DDL 탭은 보통 인덱스 둘 말고도 `CONSTRAINT_INDEX_5`, `FK_P_INDEX_5`, `PRIMARY_KEY_54`, `UQ_A_INDEX_5`를, `P`는
  `PRIMARY_KEY_5`를 `CREATE … INDEX`로 썼다. `P`·`T`·`N`·`V_COLS`의 Generate SQL ▸ DDL을 빈 H2 DB의 쿼리 창에서 F5로 실행하면 `Index
  "PRIMARY_KEY_5" already exists`(42111)에서 멈췄고, 문장마다 실행하면 12개 중 4개가 같은 오류였으며 `CONSTRAINT_INDEX_5`는 같은 열에 사용자
  인덱스를 하나 더 만들었다. 고친 뒤 그 다섯 줄이 없고, 같은 글은 F5로 오류 0개(문장마다 7개 모두 성공), `P`·`T`의 DDL 탭 글을 이어 실행해도
  오류 0개다. 만든 DB의 인덱스·제약은 원본과 같다(제약의 인덱스는 H2가 만든 것, `IX_B`·`UX_BA`·`IX_N`은 사용자 인덱스).
- 그 밖의 출력은 고치기 전과 바이트가 같다: 뷰 `V_MOD`·`V_COLS`와 표 `N`의 DDL 탭, `P`·`T`의 나머지 줄, Generate SQL ▸ DDL의 나머지 줄(`V_COLS`의
  질의는 위에서 고친 것만 다름). 스키마를 새로 고친 뒤와 연결을 끊고 다시 연 뒤에도 같다. H2 1.x는 jar가 없어 확인하지 못했다.

## 확인 (2026-12-20, 결함 543)

MySQL 8.4.13과 MariaDB 11.8.10의 시험용 DB에 표 `t`, 뷰 `v_casc`(`ALGORITHM=MERGE`, `WITH CASCADED CHECK OPTION`), `v_loc`(`v_casc`를 읽음,
`LOCAL`), `v_none`, `v_set`·`v_re`(`LOCAL`), 이벤트 `ev_norm`(되풀이, 설명), `ev_at`(한 번), `ev_x`를 두고, 앱의 연결 둘(바꾸는 쪽은 두 번째 연결)로
고치기 전과 뒤에 같은 순서로 확인했다. 두 서버의 결과는 같다.

- 확인 옵션 속성: 고치기 전 `v_casc`의 속성 창 Check Option이 비었고(`valueOf` 실패), 고를 수 있는 값은 `NONE, CASCADE, LOCAL`이었다. 고친 뒤
  `CASCADED`, `LOCAL`, `NONE`이 보이고 고를 수 있는 값은 `NONE, CASCADED, LOCAL`이다.
- Modify: 고치기 전 `v_loc`의 Modify 글은 `… WITH LOCAL CHECK OPTION` 다음 줄에 `WITH LOCAL CHECK OPTION;`을 또 써 실행하면 1064였다. 고친 뒤
  절이 한 번이고 실행된다. `v_casc`·`v_none`의 Modify 글은 고치기 전과 바이트가 같고 실행된다.
- 속성 변경: 고치기 전 `v_set`(`LOCAL`)의 Check Option을 `CASCADE`로 바꾸면 미리 보기 글이 두 절을 써 Execute가 1064 오류 창(`near 'WITH
  CASCADED CHECK OPTION' at line 9`)이고 카탈로그는 `LOCAL` 그대로였다. `NONE`으로 바꾸면 미리 보기 글이 `LOCAL` 절을 그대로 둬 바뀌는 것이
  없었다. 고친 뒤 `CASCADED`의 글은 `WITH CASCADED CHECK OPTION;` 한 번이고 Execute가 오류 없이 끝나 카탈로그(`information_schema.VIEWS.CHECK_OPTION`)가
  `CASCADED`다. `NONE`의 글은 절이 없다. (`NONE`과 첫 `CASCADED`는 미리 보기 창을 닫아 실행하지 않았다.)
- 다시 만든 뷰: 두 번째 연결이 `v_re`(`LOCAL`)를 지우고 `CASCADED`로 다시 만든 뒤 새로 고치지 않고 DDL 탭(두 번)·Generate SQL ▸ DDL은 고치기 전에도
  새 글이었다(결함 538). 고치기 전 속성 창은 `LOCAL`로 남고 Modify 글은 `… WITH CASCADED CHECK OPTION` 다음 줄에 `WITH LOCAL CHECK OPTION;`이라
  1064였다. 고친 뒤 속성 창은 `CASCADED`, Modify 글은 절이 한 번이고 실행된다.
- 이벤트: 두 번째 연결이 `ev_x`를 `ALTER EVENT`로 바꾼 뒤 고치기 전 DDL 탭(두 번)·Generate SQL ▸ DDL·속성 창은 처음 읽은 일정·설명·본문이었고, 설명
  하나만 바꾸는 속성 변경의 미리 보기 글도 옛 일정·본문의 `ALTER EVENT`였다. `DROP EVENT` 뒤에도, 다른 일정으로 다시 만든 뒤에도 옛 글이 오류 없이
  보였다. 고친 뒤 `ALTER` 뒤의 DDL 탭·Generate SQL ▸ DDL은 새 일정·설명·본문이고, DDL을 본 뒤 속성 창과 속성 변경의 글도 새 값이다. 지운 뒤 DDL
  탭(두 번)은 `Event chr_543.ev_x definition not found`, Generate SQL ▸ DDL은 같은 글의 오류 창이다. 다시 만든 뒤에는 새 이벤트의 글이다.
- 그 밖의 출력은 고치기 전과 바이트가 같다: 표 `t`, 뷰 `v_casc`·`v_loc`·`v_none`, 이벤트 `ev_norm`·`ev_at`의 DDL 탭, 뷰·이벤트 여러 개의
  Generate SQL ▸ DDL, 바뀌기 전 `ev_x`와 다시 만든 `v_re`의 DDL 탭·Generate SQL ▸ DDL. DB를 새로 고친 뒤와 연결을 끊고 다시 연 뒤에도 뷰·이벤트의
  DDL 탭과 Modify 글, Check Option이 같다.

## 확인 (2026-12-20, 결함 544)

Oracle AI Database 26ai Free(23.26), 시험용 사용자 `CHR_544`(로그인, `SELECT_CATALOG_ROLE` 없음)와 `CHR_544B`(로그인 없음)를 두었다. `CHR_544`에
표 `T`(트리거 `TRG_NORM`·`TRG_X`), `T_G`(인덱스, 열 설명, `CHR_544B`에 준 권한), `T2`(자기 인덱스 `IX_T2_OWN`, `CHR_544B`가 만든 인덱스 `IX_T2_B`와
트리거), 뷰 `V_NORM`, 프로시저 `P_NORM`·`P_X`, 함수 `F_NORM`·`F_X`, 형식 `TY_NORM`·`TY_X`(본문 있음)·`TY_NB`(본문 없음), 패키지
`PKG_NORM`·`PKG_X`·`PKG_B`(본문 있음)·`PKG_NB`(명세만), `CHR_544B`에 뷰 `V_B`(`CHR_544`에 `SELECT` 권한)를 두었다. 앱에 DBA 계정 연결과 `CHR_544`
연결을 두고 정상 개체의 DDL 탭·Generate SQL ▸ DDL과 사용자 `CHR_544`의 DDL을 연 뒤, `CHR_544` 연결로 `V_B`의 DDL 탭(`ALL_VIEWS` 대체 글)을 열었다.
두 번째 세션이 `P_X`·`F_X`·`TRG_X`·`TY_X`·`PKG_X`·`V_B`와 `PKG_B`의 본문을 지웠고, DDL 탭을 두 번(문서를 닫고 다시 염), Generate SQL ▸ DDL,
`P_X`의 Modify를 차례로 열었다. 그다음 다른 글로 다시 만들고 같은 모델 개체(새로 고치지 않음)의 DDL 탭을 다시 열었다.

- 고치기 전: 지운 루틴·트리거·형식·패키지의 DDL 탭은 두 번 다 오류 없이 비었고 Generate SQL ▸ DDL은 빈 쿼리 창을 열었다. `P_X`의 Modify만
  "The definition of CHR_544.P_X cannot be read."였다. `CHR_544` 연결의 `V_B`는 지운 뒤에도 DDL 탭 두 번과 Generate SQL ▸ DDL이 지운 뷰의
  `CREATE OR REPLACE VIEW CHR_544B.V_B … SELECT 1 AS A FROM DUAL;`이었다. `CHR_544` 연결의 `T2` DDL은 인덱스가 하나도 없었다(DBA 연결에서는
  `IX_T2_OWN`·`IX_T2_B`가 있음): `IX_T2_B`의 `GET_DDL`이 ORA-31603으로 질의를 끝내 자기 인덱스까지 말없이 빠졌다.
- 고친 뒤: DDL 탭은 두 번 다 "Can't generate the script / Procedure CHR_544.P_X not found"(`Function CHR_544.F_X`, `Trigger CHR_544.TRG_X`,
  `Type CHR_544.TY_X`, `Package CHR_544.PKG_X`), Generate SQL ▸ DDL은 같은 글의 "Could not generate SQL." 창, `P_X`의 Modify는 `Procedure
  CHR_544.P_X not found`였다. `V_B`는 DDL 탭 두 번과 Generate SQL ▸ DDL이 ORA-31603 오류다. `CHR_544` 연결의 `T2`는 `CREATE TABLE` 뒤에
  `-- Indexes: SQL Error [31603] [99999]: ORA-31603: object "IX_T2_B" of type INDEX not found in schema "CHR_544B"`를 쓴다(DDL 탭과 Generate
  SQL ▸ DDL). 본문만 지운 `PKG_B`는 고치기 전과 같이 명세만이다. 다시 만든 뒤에는 새로 고치지 않아도 지금 정의(새 글의 `P_X`·`F_X`·`TRG_X`·
  `TY_X`·`PKG_X`와 `SELECT 2 AS B`의 `V_B`)이고 고치기 전과 바이트까지 같다.
- 정상 개체의 DDL 탭 글(DBA 연결의 `T`·`T_G`·`T2`·`V_NORM`·`P_NORM`·`F_NORM`·`TRG_NORM`·`TY_NORM`·`TY_NB`·`PKG_NORM`·`PKG_NB`와 사용자
  `CHR_544`, `CHR_544` 연결의 `T`·`T_G`), 여러 개체와 사용자의 Generate SQL ▸ DDL 글, 연결을 끊고 다시 연 뒤의 글은 고치기 전후 바이트까지 같다.
  `CHR_544` 연결의 사용자 DDL은 전처럼 ORA-31603 오류다(`SELECT_CATALOG_ROLE`이 없으면 `DBMS_METADATA`가 자기 사용자도 거절함).
- `DBMS_METADATA`가 `CREATE USER` 행을 주지 않는 경우와 권한 읽기 오류(`ORA-31608` 밖)는 시험 서버에서 만들지 못했다(코드로만 확인).

## 확인 (2026-12-20, 결함 546)

Oracle AI Database 26ai Free(23.26), 시험용 사용자 `CHR_546`(로그인, `SELECT_CATALOG_ROLE` 없음, 할당량 10M)과 `CHR_546B`(로그인 없음)를 두었다.
`CHR_546`에 표 `T`(트리거 `TRG_NORM`·`TRG_X`)·`T2`, 뷰 `V_NORM`, 프로시저 `P_NORM`·`P_X`, 함수 `F_NORM`·`F_X`, 형식 `TY_NORM`·`TY_X`(본문
있음)·`TY_NB`(본문 없음), 패키지 `PKG_NORM`·`PKG_X`(본문 있음)·`PKG_NB`(명세만), `CHR_546B`에 개체 뷰 `V_B`(`OF TY_B`, OID `ID`)와 그 하위 뷰
`V_BSUB`(`UNDER V_B`), `CHR_546.T2`의 트리거 `TRG_B`를 두었다. 앱에 DBA 계정 연결과 `CHR_546` 연결을 두고 정상 개체의 DDL 탭·Generate SQL ▸ DDL·
Modify와 사용자 `CHR_546`의 DDL 탭·Generate SQL ▸ DDL을 연 뒤 `_x` 개체의 DDL 탭과 Modify를 열었다. `CHR_546` 연결로 `V_B`·`V_BSUB`의 DDL 탭
(`ALL_VIEWS` 대체 글)과 속성 탭을 열었다. 두 번째 세션이 `P_X`·`F_X`·`TRG_X`·`TY_X` 본문·`PKG_X`(명세와 본문)를 바꾸고, `V_B`를 지우고 `V_BSUB`를
`UNDER` 없는 뷰로 다시 만들었다. 새로 고치지 않고 DDL 탭 두 번(문서를 닫고 다시 염), Generate SQL ▸ DDL, Modify(`P_X`·`PKG_X`는 앱의 Modify
명령), 패키지 안 루틴 `PKG_X.P1`의 DDL 탭, 뷰의 DDL 탭·속성 탭을 차례로 열었다. 그다음 `P_X`·`TY_X`·`PKG_X`를 지우고, 다른 글로 다시 만든 뒤 다시
열었다. 마지막으로 연결을 끊고 다시 연 뒤 같은 것을 열었다.

- 고치기 전: 바꾼 개체의 DDL 탭 두 번, Generate SQL ▸ DDL, Modify가 모두 처음 읽은 글(`'x1'`, `RETURN 11`, `:NEW.A := 11`, `RETURN ID + 1`,
  `C2` 없는 명세)이었다. `P_X`·`PKG_X`의 Modify 글은 서버의 새 정의를 옛 정의로 되돌리는 스크립트였다. 패키지 안 루틴도 옛 본문이었다. 지운
  `P_X`·`TY_X`·`PKG_X`는 오류 없이 지우기 전의 글, 다시 만든 뒤에도 처음 글이었다. 형식의 본문은 `TYPE BODY         TY_X AS`였다. 사용자 DDL은
  테이블 DDL을 읽은 뒤에는 DDL 탭과 Generate SQL ▸ DDL 모두 `END;` 다음 줄이 `/;`였고, 연결을 다시 연 뒤 테이블 DDL 없이 읽으면 `END;`로 끝났다.
  `/;`로 끝나는 글을 사용자 이름만 바꿔 실행하면 `/`가 ORA-00900이었다. 지운 `V_B`의 속성 탭은 형식 `TY_B`·형식 글 `CHR_546B.TY_B`·OID `ID`,
  다시 만든 `V_BSUB`의 속성 탭은 상위 뷰 `V_B`였다.
- 고친 뒤: 바꾼 개체는 새로 고치지 않아도 DDL 탭 두 번, Generate SQL ▸ DDL, Modify, 패키지 안 루틴이 지금 정의(`'x2'`, `RETURN 22`,
  `:NEW.A := 22`, `RETURN ID + 2`, `C2`가 있는 명세)다. 지운 개체의 DDL 탭은 "Can't generate the script / Procedure CHR_546.P_X not found"(`Type
  CHR_546.TY_X`, `Package CHR_546.PKG_X`), 다시 만든 뒤에는 지금 정의(`'x3'`, `RETURN ID + 3`, `C3`)와 그 Modify 글이다. 형식 본문은
  `CREATE OR REPLACE TYPE BODY CHR_546.TY_X AS`이다. 형식 `TY_NORM`의 DDL 탭 글과 여러 개체의 Generate SQL ▸ DDL 글을 DBA 연결의 쿼리 창(현재
  스키마 `SYSTEM`)에서 실행하면 오류 없이 `CHR_546`의 개체로 만들어진다(`SYSTEM`에는 생기지 않음). 사용자 DDL은 테이블 DDL을 읽은 뒤와 연결을
  다시 연 뒤 모두 `END;`로 끝나고 서로 같다. Generate SQL ▸ DDL 글의 사용자 이름만 바꿔(`"CHR_546"` → `"CHR_546C"`) DBA 연결로 실행하면 12문이
  오류 없이 실행되어 사용자·시스템 권한 6개·개체 권한 4개·할당량 10M이 원래 사용자와 같다. 기본 역할이 있는 사용자(`CONNECT`를 준 뒤)는 블록 뒤에
  `ALTER USER … DEFAULT ROLE "CONNECT";`가 이어지고 14문이 오류 없이 실행된다. 지운 `V_B`의 속성 탭은 형식·형식 글·OID가 비고 DDL 탭은
  ORA-31603 오류, 다시 만든 `V_BSUB`의 속성 탭은 상위 뷰·형식이 빈다.
- 정상 개체의 DDL 탭 글(`T`·`T2`·`V_NORM`·`P_NORM`·`F_NORM`·`TRG_NORM`·`TY_NB`·`PKG_NORM`·`PKG_NB`·`PKG_NORM.P1`, `CHR_546` 연결의 `V_B`·
  `V_BSUB`), 정상 루틴·트리거·패키지의 Modify 글, 연결을 다시 연 뒤의 `PKG_NORM`과 사용자 DDL은 고치기 전후 바이트까지 같다. 다른 것은 의도한
  두 곳뿐이다: 본문 있는 형식(`TY_NORM`·`TY_X`)의 본문 첫 줄, 테이블 DDL을 읽은 뒤의 사용자 DDL 끝(`/;` 줄이 빠짐).
- 다른 스키마가 만든 `TRG_B`는 고친 뒤에도 `T2`의 DDL에 없다(결함 549에서 고침, 아래 "확인 (2026-12-20, 결함 549)").
- 편집기가 넣은 글(저장하지 않은 원본 편집)이 새로 읽기에서 버려지지 않는 것은 앱에서 확인하지 않았다(코드로만 확인: 세터가 읽은 표시를 끔).

## 확인 (2026-12-20, 결함 545)

MySQL 8.4.13과 MariaDB 11.8.10의 시험용 DB에 표 `t`, 뷰 `v_casc`·`v_loc`·`v_none`, 이벤트 11개(되풀이 `EVERY 1 DAY STARTS … ENDS …`,
한 번 `ev_at`, 겹친 단위 `ev_cpd`(`'1:30' HOUR_MINUTE`), 모두 `DISABLE`)를 두고, 앱의 연결 둘(다른 세션은 두 번째 연결)로 고치기 전과 뒤에 같은
순서로 확인했다. 두 서버의 결과는 같다(상태 `DISABLE ON SLAVE`는 MariaDB `SLAVESIDE_DISABLED`, MySQL `REPLICA_SIDE_DISABLED`로 읽힌다).

- 낡은 값의 되돌림: 두 번째 연결이 `ev_stale`의 일정·완료 뒤·상태·본문을 바꾼 뒤(`EVERY 7 HOUR STARTS '2031-06-01' ENDS '2034-01-01'`,
  `NOT PRESERVE`, `ENABLE`, 본문 `'b'`) 새로 고치지 않고 설명만 `c1`로 바꿨다. 고치기 전 미리 보기 글은 처음 읽은 일정·`PRESERVE`·`DISABLE`·본문의
  `ALTER EVENT`였고, 실행 뒤 카탈로그는 `EVERY 1 DAY`, 2031-01-01~2033-01-01, `DISABLED`, `PRESERVE`, 본문 `'a'`로 되돌아갔다(오류 없음). 고친 뒤
  글은 `ALTER EVENT chr_545.ev_stale COMMENT 'c1'` 하나이고 카탈로그는 두 번째 연결의 일정·상태·본문과 설명 `c1`이다. 속성 창도 그 값이다
  (고치기 전에는 되돌린 값).
- 간격 값만: 두 번째 연결이 `ev_val`의 STARTS를 2031-03-03으로 바꾼 뒤 간격 값을 3으로 바꿨다. 고치기 전 글은 처음 읽은 STARTS(2031-01-01)와
  모든 절을 써 STARTS를 되돌렸다. 고친 뒤 글은 `ON SCHEDULE EVERY 3 DAY STARTS '2031-03-03 …' ENDS '2033-01-01 …'`이고 STARTS가 남는다.
- Object Details가 열린 채: `ev_open`의 DDL 탭을 열어 둔 채 설명을 `o1`로 바꿨다. 고치기 전 미리 보기에는 `o1`이 보였지만 실행 뒤 카탈로그와
  모델은 `o0` 그대로였다(오류 없음). 고친 뒤 글은 `COMMENT 'o1'`이고 카탈로그와 모델이 `o1`이다. DDL 탭의 글은 둘 다 `o0`이다("남은 것").
- 속성 하나씩(고친 뒤, 모두 실행되고 카탈로그에 보임): 간격 단위 `HOUR`(일정 절 전체, STARTS·ENDS는 서버 값), 완료 뒤 `NOT PRESERVE`
  (`ON COMPLETION NOT PRESERVE`), 상태 `ENABLED`·`SLAVESIDE_DISABLED`·`DISABLED`(`ENABLE`, `DISABLE ON SLAVE`, `DISABLE`), 설명 `it's "q" \ x`
  (`COMMENT 'it''s "q" \\ x'`, 카탈로그에 그대로)와 빈 설명(`COMMENT ''`), 한 번 이벤트 `ev_at`의 설명(일정 절 없음), 겹친 단위의 간격 값
  `'2:15'`와 따옴표 없는 `3:45`(둘 다 `EVERY '…' HOUR_MINUTE`). 고치기 전에는 모두 모든 절의 글이었고, 따옴표 없는 `3:45`는 1064였다.
- 여러 속성을 한 번에(명령 묶음 하나): 간격 2, 단위 `HOUR`, `NOT PRESERVE`, `ENABLED`, 설명 `k1`의 글은 문법 순서의 절 다섯 줄이고 실행되어 카탈로그가
  그 값이다.
- 쓸 수 없는 값: 상태 `bogus`는 고치기 전 `DISABLE ON SLAVE`로 바뀐 글이었고, 고친 뒤 `Unknown event status 'bogus': …` 오류 창이며 실행하지 않는다.
  한 번 이벤트 `ev_at`의 간격 값 2는 고치기 전 `ON SCHEDULE AT …`의 글(값을 버림), 고친 뒤 `ON SCHEDULE EVERY of event chr_545.ev_at needs an
  interval value and an interval field` 오류 창이다.
- 고칠 수 없는 속성: Body는 고치기 전 속성 창에서 고칠 수 있었고(`ALTER EVENT` 전체 글), 고친 뒤 고칠 수 없다. 이름은 둘 다 고칠 수 없다.
- DB를 새로 고친 뒤와 연결을 끊고 다시 연 뒤에도 설명 변경의 글이 `COMMENT` 한 줄이고 실행된다.
- 뷰: 속성 창의 Check Option은 `CASCADED`, `LOCAL`, `NONE`으로 고치기 전과 같다. 앱 안에서 `CHECK_OPTION` 값 `null`을 읽으면 고치기 전
  `NullPointerException: Name is null`, 고친 뒤 값 없음(null)이고, `CASCADED`·`NONE`은 같은 값이다.
- 그 밖의 출력은 고치기 전과 바이트가 같다: 이벤트 `ev_norm`·`ev_at`·`ev_cpd`·`ev_open`과 바뀌기 전 `ev_stale`의 DDL 탭, 이벤트 여러 개의
  Generate SQL ▸ DDL.

## 확인 (2026-12-20, 결함 549)

Oracle AI Database 26ai Free(23.26), 시험용 사용자 `CHR_549`(로그인, `SELECT_CATALOG_ROLE` 없음)와 `CHR_549B`·`CHR_549C`(로그인 없음)를 두었다.
`CHR_549`에 표 `T_N`(기본 키, 인덱스, 열 설명, 자기 트리거), `T_NT`(트리거 없음), `T_F`(`CHR_549B.TRG_F`만), `T_M`(자기 `TRG_M_OWN`,
`CHR_549B.TRG_M_B`(사용 안 함), `CHR_549C.TRG_M_C`), 뷰 `V_C`, 구체화된 뷰 `MV_C`, `CHR_549B`에 뷰 `V_B`(`CHR_549`에 `SELECT` 권한)를 두었다.
`SYS`로도 `GET_DEPENDENT_DDL('TRIGGER', 'T_F', 'CHR_549')`는 ORA-31608이고 `T_M`은 `TRG_M_OWN`만 주었다. 앱에 DBA 계정 연결과 `CHR_549` 연결을
두고 표의 DDL 탭과 Generate SQL ▸ DDL, 뷰·구체화된 뷰의 DDL 탭·Generate SQL ▸ DDL·Columns 탭과 뷰의 Modify 글을 연 뒤, 두 번째 세션이 `V_C`·`V_B`를
열을 바꿔 다시 만들고(`SELECT ID, A AS A2, 7 AS X …`, `SELECT 2 AS ID2, 'b' AS NAME2, 3 AS Z …`) `MV_C`를 지우고 그렇게 다시 만들었다. 새로 고치지
않고 같은 것을 다시 연 뒤, 노드를 새로 고치고 다시 열었다.

- 고치기 전: 표의 트리거 목록에는 `T_M`의 세 트리거, `T_F`의 `TRG_F`가 있는데 DDL 탭과 Generate SQL ▸ DDL(두 연결 모두)의 `T_F`에는 트리거가
  없고 `T_M`에는 `TRG_M_OWN`만 있었다. DBA 연결의 `V_C`는 다시 만든 뒤에도 DDL 탭·Generate SQL ▸ DDL·Modify 글이 옛 글(`("ID", "A")`, `SELECT ID,
  A`)이었고 `MV_C`도 옛 글이었다. 노드를 새로 고쳐야 새 글이었다. `CHR_549` 연결의 `V_B`(`ALL_VIEWS` 대체 글)는 새 질의에 옛 열 목록 `(ID,NAME)`
  이었다. Columns 탭은 두 연결 모두 새로 고치기 전까지 옛 열이었다.
- 고친 뒤: DBA 연결의 `T_F`는 `CREATE TABLE` 다음에 `CREATE OR REPLACE EDITIONABLE TRIGGER "CHR_549B"."TRG_F" …`와 `ALTER TRIGGER
  "CHR_549B"."TRG_F" ENABLE;`, `T_M`은 `TRG_M_OWN` 다음에 `"CHR_549B"."TRG_M_B"`(`DISABLE`)와 `"CHR_549C"."TRG_M_C"`를 쓴다(DDL 탭과
  Generate SQL ▸ DDL). `CHR_549` 연결은 그 자리에 `-- Triggers: SQL Error [31603] [99999]: ORA-31603: object "TRG_F" of type TRIGGER not found
  in schema "CHR_549B"`(`T_M`은 `TRG_M_OWN` 다음에 같은 꼴의 한 줄)를 쓴다. DBA 연결의 `T_M` DDL 탭 글을 표 이름과 트리거 이름만 바꿔 DBA
  연결로 실행하면 7문이 오류 없이 실행되고, 카탈로그에서 복사본의 트리거 셋이 원본과 같은 주인·상태·사건(`CHR_549` `ENABLED` `INSERT`,
  `CHR_549B` `DISABLED` `DELETE`, `CHR_549C` `ENABLED` `UPDATE`)이다. DBA 연결의 `V_C`·`MV_C`는 새로 고치지 않아도 DDL 탭·Generate SQL ▸ DDL·`V_C`의
  Modify 글이 새 글(`("ID", "A2", "X")`)이다. 목록을 읽은 뒤 지운 뷰 `V_D`는 DDL 탭이 ORA-31603 오류, Generate SQL ▸ DDL이 같은 글의 오류 창이다.
  `V_B`의 대체 글과 Columns 탭은 고치기 전과 같다(새로 고치기 전까지 옛 열, 위 "남은 것").
- 정상 개체의 글(DBA 연결의 `T_N`·`T_NT`, `CHR_549` 연결의 `T_N`, 처음 읽은 `V_C`·`MV_C`·`V_B`와 `V_C`의 Modify 글, 새로 고친 뒤의 `V_C`·`V_B`)은
  고치기 전후 바이트까지 같다. 바뀐 `T_F`·`T_M`의 글은 고치기 전 글 뒤에 트리거(또는 주석)만 더해졌다. 연결을 끊고 다시 연 뒤의 `T_M`·`V_C` 글도
  같다.
- 정규화된 이름 옵션을 끈 Generate SQL(트리거가 스키마 없이 쓰임)과 편집기가 넣은 뷰 글이 새로 읽기에서 버려지지 않는 것은 앱에서 확인하지
  않았다(코드로만 확인).

## 확인 (2026-12-20, 결함 550)

이 브랜치 빌드(`BUILD SUCCESS`, 단위 테스트 191개 통과), 스크래치 작업 공간·설정·데이터 폴더, 앱 안 테스트 에이전트, 시험 서버 MySQL 8.4.13·MariaDB
11.8.10의 임시 DB `chr_550`·`chr_550_other`(연결의 기본 DB는 `chr_550_other`, 끝난 뒤 지움). 고치기 전 빌드로 같은 순서를 먼저 실행했다.

| 확인 | 고치기 전 | 고친 뒤 |
|---|---|---|
| MySQL, 복제본에서 사용 안 한 이벤트(`REPLICA_SIDE_DISABLED`)의 속성 창 | 상태 칸 Enabled. 바꾸지 않아도 `ALTER EVENT … ENABLE`, 설명만 바꾸면 `… ENABLE COMMENT 'r1'`이 실행돼 카탈로그 `ENABLED` | 상태 칸 "Disabled on replica". 바꾸지 않으면 문장 없음, 설명만 바꾸면 `ALTER EVENT chr_550.ev_rep COMMENT 'r1'`, 카탈로그 `REPLICA_SIDE_DISABLED` 그대로 |
| MariaDB, 같은 이벤트(`SLAVESIDE_DISABLED`) | 상태 칸 맞음, 설명 절만 | 같음 |
| 겹친 단위의 간격(`'1:30'` HOUR_MINUTE, `'2 3'` DAY_HOUR)에서 STARTS·ENDS 바꿈 | `EVERY '''1:30''' HOUR_MINUTE …`(두 서버가 너그럽게 읽어 값은 같음) | `EVERY '1:30' HOUR_MINUTE …`, `EVERY '2 3' DAY_HOUR …`, 카탈로그 값 같음. 칸에 `3:45`를 넣으면 `EVERY '3:45' HOUR_MINUTE` |
| 보통 이벤트의 설명 바꿈 | `ALTER EVENT chr_550.ev_norm COMMENT 'n1'` | 같음(글이 바이트까지 같음) |
| DDL 탭을 연 채 속성 창에서 설명 바꿈 | 저장 뒤에도 DDL 탭 `COMMENT 'o0'`(Refresh까지) | 저장 뒤 DDL 탭 `COMMENT 'o1'`. 저장 전 DDL 글은 같음 |
| 관리자의 정의 글 변경(화면에 길이 없어 에이전트가 관리자 명령을 불러 흉내 냄), 실패하는 STARTS | `USE chr_550` · `ALTER …` · `USE chr_550_other`, 오류 1525 뒤 세션 `DATABASE()` = `chr_550`(모델은 `chr_550_other`) | `ALTER EVENT` 하나, 오류 1525 뒤 세션 `chr_550_other` |
| 같은 흉내, 성공하는 글 | (위와 같은 `USE` 쌍) | `ALTER EVENT` 하나가 실행되고 세션 `chr_550_other` |

`USE` 없이 본문이 이벤트의 DB에서 도는지는 MySQL(event_scheduler ON)에서 다른 DB의 세션으로 `CREATE EVENT chr_550.… DO UPDATE t …`를 만들어
확인했다(`chr_550.t`가 바뀜, `chr_550_other.t`는 그대로). MariaDB는 event_scheduler가 OFF라 본문 실행은 확인하지 못했다(서버 설정은 바꾸지 않음).
모르는 상태 값이 절이 되지 않는 것(`statusClause`의 `IllegalStateException`)은 그런 값을 고를 화면이 없어 코드로만 확인했다.

## 확인 (2026-12-20, 결함 554)

이 브랜치 빌드(`BUILD SUCCESS`, 단위 테스트 191개 통과), 스크래치 작업 공간·설정·데이터 폴더, 앱 안 테스트 에이전트, 시험 서버 MySQL 8.4.13·MariaDB
11.8.10의 임시 DB `chr_554`(개체)·`chr_554_other`(연결의 기본 DB, 주 문맥)·`chr_554_third`(다른 창의 DB), 끝난 뒤 지움. 고치기 전 빌드
(`origin/command`)로 같은 순서를 먼저 실행했다. 세션의 DB와 시간대는 그 세션에서 `SELECT DATABASE(), @@session.time_zone`으로 읽었다.

| 확인 | 고치기 전 | 고친 뒤 |
|---|---|---|
| MariaDB 시퀀스 정의 글 변경(화면에 길이 없어 에이전트가 관리자 명령을 불러 흉내 냄), 실패하는 글(4085) | `USE chr_554` · `CREATE OR REPLACE …` · `USE chr_554_other`, 오류 뒤 주 세션 `chr_554`(모델은 `chr_554_other`) | 글 하나, 오류 뒤 주 세션 `chr_554_other` |
| 같은 흉내, 성공하는 글 | 같은 `USE` 쌍 | 글 하나, 시퀀스 `chr_554.s1`이 바뀌고 주 세션 `chr_554_other` |
| 같은 흉내, DB 없는 글(`CREATE OR REPLACE SEQUENCE s1 …`) | `USE` 쌍 안의 글이라 `chr_554`에 만들어짐 | `CREATE OR REPLACE SEQUENCE chr_554.s1 …`, `chr_554`에 만들어지고 다른 DB에 시퀀스 없음 |
| 트리거 Modify(쿼리 창이 `chr_554`에서 열림), 실행 | 글에 `USE chr_554;`, 실행 뒤 창 세션 `chr_554` | 글에 `USE` 없음, 실행 뒤 창 세션 `chr_554` |
| ALTER 대상 ▸ 클립보드 글(메뉴의 메서드로 만들기만 함)을 `chr_554_third`에서 연 쿼리 창에서 실행 | 글 끝 `USE chr_554_other;`, 실행 뒤 창 세션 `chr_554_other` | 글에 `USE` 없음, 창 세션 `chr_554_third` |
| 같은 글의 `CREATE TRIGGER`를 틀리게 고쳐 실행(1064에서 멈춤) | 창 세션 `chr_554` | 창 세션 `chr_554_third` |
| 이벤트 창(시간대 `+05:00`인 이벤트, 세션은 `SYSTEM`)의 STARTS를 바꾸고 "Open in Query Window", 실행 | 글 `SET time_zone = '+05:00'` · `ALTER EVENT …`, 실행 뒤 창 세션 `+05:00` | 앞에 `SET @chromite_saved_time_zone = @@session.time_zone`, 끝에 `SET time_zone = @chromite_saved_time_zone`. 실행 뒤 창 세션 `SYSTEM`, 이벤트 STARTS가 바뀌고 `TIME_ZONE` `+05:00` |
| 같은 창의 STARTS를 `'not a date'`로 고쳐 실행(`ALTER EVENT`에서 멈춤) | 창 세션 `+05:00` | 창 세션 `+05:00`(되돌리는 문장이 실행되지 않음, 창에 남음) |
| 이벤트 창의 Execute(격리된 연결) | `TIME_ZONE` `+05:00`, 주 세션 `chr_554_other`·`SYSTEM` | 같음 |

두 서버 모두 결과가 같다(MySQL은 시퀀스가 없어 시퀀스 줄은 MariaDB만). 고친 뒤 트리거는 다른 DB의 세션에서 `INSERT INTO chr_554.t`를 하면 본문이
`chr_554.lg`에 `fired in chr_554`를 쓴다. 연결을 끊고 다시 연 뒤에도 시퀀스 흉내(실패 뒤 주 세션 `chr_554_other`), 트리거의 클립보드 글(`USE` 없음),
이벤트 창의 글(되돌리기 문장 포함)이 같았다.

## 확인 (2026-12-29, 작업 1083)

PostgreSQL 17에서 앱을 띄워 확인했다.

- 필터가 가린 스키마와 목록을 읽은 뒤 만든 스키마에 상위 테이블을 두었다. 고치기 전에는 상속하는 테이블의 DDL에 `INHERITS`가 없었고 파티션은 `PARTITION OF FOR VALUES …`였다. 이제 가리지 않은
  연결의 DDL과 같다.
- 파티션과 상속하는 테이블의 상위 테이블, 외부 테이블의 서버를 찾지 못하게 하면 DDL이 그 테이블의 이름을 말하는 오류다. 전에는 상위 테이블 이름과 `INHERITS`, `SERVER` 절이 빠진 문장이 나왔다.
- 테이블스페이스를 찾지 못하게 하면 테이블과 구체화된 뷰의 DDL에 주석이 있고, 그 DDL이 실행된다.
- 목록을 읽은 뒤 다른 연결이 지운 시퀀스: DDL은 오류이고 속성은 값 대신 이유를 보인다.
- 테이블스페이스 읽기 오류와 CockroachDB는 실행하지 못했다. 회귀 테스트는 실행하지 않았다.

## 변경 이력

- 2026-12-19 최초 작성: 테이블 DDL의 묶음·개체를 따로 읽고 읽지 못한 것은 이유를 주석으로 씀, 주석 함수를 `model`로 옮겨 PostgreSQL과 함께 씀,
  주석 줄로 끝나는 DDL 뒤의 `;` (결함 511, `chromite/defect-511-table-ddl-silent-drop`). 회귀 테스트는 실행하지 않았다. 영향받을 수 있는 기능:
  모든 드라이버의 테이블 DDL 탭·DDL 보기·Generate SQL ▸ DDL·스키마 DDL·스키마 비교의 테이블 DDL·Agent의 테이블 DDL 도구, 여러 테이블 DDL의 끝 `;`
- 2026-12-20 키·외래 키의 열을 읽지 못하면 DDL을 오류로 멈춤(`ColumnsReadException`), 인덱스는 그 문 대신 주석(사용자 결정 "인덱스만 주석"),
  외래 키만 쓰는 경우의 묶음 잡기가 그 오류를 주석으로 바꾸지 않음, DDL 탭의 오류를 줄을 바꿔 다 보임(결함 514, `chromite/defect-514-ddl-column-read-error`). 회귀 테스트는 실행하지 않았다. 영향받을
  수 있는 기능: 모든 드라이버의 테이블·키·외래 키·인덱스 DDL(DDL 탭·DDL 보기·Generate SQL ▸ DDL·스키마 DDL·스키마 비교 스크립트·Agent의 DDL 도구),
  테이블 디자이너·속성 편집의 스크립트 미리 보기와 저장, 개체 세부 정보 탭의 안내 글
- 2026-12-20 글 끝의 구분자를 규칙 하나(`SQLUtils.getStatementEnd`)로: 주석으로 끝나는 DDL·정의는 구분자를 주석 안에 쓰지 않고 마지막 문의 끝에 둠.
  `DBStructUtils.addDDLLine`, `SQLUtils.generateScript`, `SQLGeneratorDDL.generateSQL`, `SourceScripts.renderScript`가 함께 씀(결함 517,
  `chromite/defect-517-generate-sql-comment-delimiter`). 회귀 테스트는 실행하지 않았다. 영향받을 수 있는 기능: 모든 드라이버의 DDL 탭·DDL 보기·
  Generate SQL ▸ DDL·CREATE 대상·Copy Special ▸ DDL·스키마 DDL, 저장 미리 보기 등 `generateScript`로 만든 스크립트, Modify·Schema Compare 스크립트·
  새 개체 틀의 쿼리 창 글, Agent의 테이블 DDL
- 2026-12-20 SQL Server 드라이버의 같은 꼴(결함 516, `chromite/defect-516-mssql-ddl-silent-drop`): 정의 글을 읽지 못하거나 쓸 열이 없는 인덱스는
  주석, 인덱스 캐시·참조 대상을 찾지 못한 키·외래 키를 빼지 않고 DDL을 멈춤, IDENTITY·외부 테이블 옵션을 읽지 못하면 멈춤, 테이블 형식의 정의 읽기
  오류를 올림, 쓰이지 않던 `addExtraDDLCommands`를 지움. 회귀 테스트는 실행하지 않았다. 영향받을 수 있는 기능: SQL Server의 테이블·인덱스·테이블
  형식 DDL(DDL 탭·DDL 보기·Generate SQL ▸ DDL·스키마 DDL·스키마 비교 스크립트·Agent의 DDL 도구), Keys·Foreign Keys 목록과 그것을 쓰는 곳(ER
  다이어그램, 참조 탐색, 결과의 외래 키 탐색), 인덱스 바꾸기 저장, 열 추가·변경 스크립트의 IDENTITY
- 2026-12-20 드라이버의 같은 꼴(결함 519, `chromite/defect-519-driver-ddl-delimiter`): Oracle 스키마·사용자 DDL, Oracle·GaussDB 패키지 관리자,
  Altibase 패키지·테이블·인덱스 DDL, PostgreSQL 트리거·이벤트 트리거 DDL과 `DO` 블록, 쿼리 관리자의 열기·복사가 `SQLUtils.getStatementEnd`를 씀.
  회귀 테스트는 실행하지 않았다. 영향받을 수 있는 기능: Oracle 스키마 DDL(DDL 탭·Generate SQL ▸ DDL·스키마 비교)과 사용자 DDL, Oracle·GaussDB
  패키지의 Modify·저장, Altibase 계열의 패키지·테이블·인덱스 DDL, PostgreSQL 트리거·이벤트 트리거의 DDL 탭·DDL 보기·Generate SQL ▸ DDL·Modify·
  다시 만들기, 쿼리 관리자의 쿼리 창에서 열기·문장 복사
- 2026-12-20 읽지 못한 PostgreSQL 집계 함수의 정의가 이 문서의 한 줄 주석이고 뒤에 `;`를 붙이지 않음(결함 521,
  [postgresql-schema-ddl.md](postgresql-schema-ddl.md)).
- 2026-12-20 MySQL·MariaDB 트리거·시퀀스·프로시저·함수가 읽지 못한 정의 자리에 오류 글을 두지 않고 오류만 올림, 트리거·시퀀스·데이터베이스·표·뷰의
  정의가 없으면(행 없음) 설명 글 대신 오류(결함 535, `chromite/defect-535-mysql-read-error-body`). 회귀 테스트는 실행하지 않았다. 영향받을 수
  있는 기능: MySQL·MariaDB(와 MySQL 모델을 쓰는 드라이버)의 트리거·시퀀스·프로시저·함수·데이터베이스·표·뷰의 DDL 탭·DDL 보기·Generate SQL ▸ DDL·
  Modify·스키마 비교·Agent의 DDL 도구, 프로시저 속성 저장(관리자의 `CREATE` 문)
- 2026-12-20 MySQL·MariaDB 트리거·프로시저·함수·뷰·시퀀스·패키지가 새로 읽기 옵션이면 정의를 서버에서 다시 읽음, 뷰가 행 없이 읽히면 오류, 뷰의
  질의를 저장된 질의로 쓰고 뷰 이름에 DB를 붙임(결함 538, `chromite/defect-538-mysql-view-trigger-refresh`). 회귀 테스트는 실행하지 않았다. 영향받을
  수 있는 기능: MySQL·MariaDB(와 MySQL 모델을 쓰는 드라이버)의 트리거·프로시저·함수·뷰·시퀀스·패키지의 DDL 탭·DDL 보기·Generate SQL ▸ DDL·Modify·
  여러 개체 DDL·스키마 비교·Agent의 DDL 도구, 뷰 편집기의 정의(`MySQLViewManager`가 읽는 정의 글), 트리거·프로시저 속성 저장
- 2026-12-20 Oracle 구체화된 뷰·테이블스페이스가 읽지 못한 DDL 자리에 오류 글·`-- EMPTY DDL`을 두지 않고 오류를 올림, 뷰·Java 클래스·패키지 안
  루틴이 정의가 없으면 설명 주석 대신 오류, Java 클래스의 원본을 `ALL_JAVA_CLASSES.SOURCE`의 이름으로 읽고 원본이 정말 없는 클래스는 카탈로그로
  가림(결함 537, `chromite/defect-537-oracle-read-error-cache`). 회귀 테스트는 실행하지 않았다. 영향받을 수 있는 기능: Oracle(과 Oracle 모델을
  쓰는 YashanDB의 패키지 안 루틴)의 구체화된 뷰·뷰·Java 클래스·테이블스페이스·패키지 안 루틴의 DDL 탭·DDL 보기·Generate SQL ▸ DDL·스키마
  비교·Agent의 DDL 도구, Oracle 스키마 DDL의 뷰
- 2026-12-20 Generic 모델의 루틴·트리거가 새로 읽기 옵션이면 메타 모델로 읽은 정의를 다시 읽음, H2 뷰의 정의 행이 없으면 자리 글 대신 오류, SQL
  Server 테이블 형식의 개체를 찾지 못하면 자리 글 대신 오류(결함 540, `chromite/defect-540-placeholder-definitions`). 회귀 테스트는 실행하지
  않았다. 영향받을 수 있는 기능: Generic 모델을 쓰는 모든 드라이버(SQLite, H2, HSQLDB, DuckDB, Firebird, Altibase, CUBRID, Mimer 등)의 루틴·트리거
  DDL 탭·DDL 보기·Generate SQL ▸ DDL·Modify·스키마 비교·Agent의 DDL 도구(새로 읽기마다 서버를 한 번 더 읽음), H2 뷰와 SQL Server 테이블 형식의
  DDL 탭·DDL 보기·Generate SQL ▸ DDL
- 2026-12-20 SQLite 표·뷰·트리거의 정의를 읽지 못하면 오류, 지운 개체는 "definition not found"(내부 스키마 표는 전과 같음), H2 2.x 뷰의 정의를
  H2의 `SCRIPT` 꼴 `CREATE FORCE VIEW` 문으로, H2 별칭이 새로 읽기 옵션이면 정의를 다시 읽고 행이 없으면 오류(결함 541,
  `chromite/defect-541-sqlite-h2-definitions`). 회귀 테스트는 실행하지 않았다. 영향받을 수 있는 기능: SQLite(와 같은 메타 모델의 libSQL)의 표·뷰·
  트리거 DDL 탭·DDL 보기·Generate SQL ▸ DDL·Modify·스키마 비교·Agent의 DDL 도구, H2 뷰의 같은 곳과 뷰 Modify 글, H2 별칭의 DDL 탭·Generate
  SQL ▸ DDL(새로 읽기마다 서버를 한 번 더 읽음)과 루틴 목록 읽기
- 2026-12-20 H2 뷰의 Modify 글을 `CREATE OR REPLACE`로(`H2View`, `H2ViewManager`), H2 표의 DDL에서 제약이 만든 인덱스를 뺌
  (`H2TableManager.isIncludeIndexInDDL`, `H2MetaModel.isConstraintIndex`)(결함 542, `chromite/defect-542-h2-view-modify-pk-index`). 회귀 테스트는
  실행하지 않았다. 영향받을 수 있는 기능: H2·H2GIS 뷰의 Modify·ALTER 대상 글과 뷰 개체를 클래스로 고르는 곳(객체 관리자), H2·H2GIS 표의 DDL 탭·
  DDL 보기·Generate SQL ▸ DDL·스키마 DDL·스키마 비교·Agent의 DDL 도구(인덱스마다 서버를 한 번 더 읽음)
- 2026-12-20 MySQL·MariaDB 뷰의 확인 옵션 상수를 `CASCADED`로, 뷰 관리자가 확인 옵션 절을 한 번만 씀(`MySQLView.CHECK_OPTION`,
  `MySQLViewManager.createOrReplaceViewQuery`), 이벤트가 새로 읽기 옵션이면 목록 행을 다시 읽고 행이 없으면 오류(`MySQLEvent`)(결함 543,
  `chromite/defect-543-mysql-check-option-event`). 회귀 테스트는 실행하지 않았다. 영향받을 수 있는 기능: MySQL·MariaDB(와 MySQL 모델을 쓰는
  드라이버)의 뷰 Modify·ALTER 대상 글, 뷰의 Check Option 속성 표시와 변경, 관리자로 만드는 새 뷰의 글, 이벤트의 DDL 탭·DDL 보기·Generate SQL ▸ DDL·
  스키마 비교·Agent의 DDL 도구(새로 읽기마다 서버를 한 번 더 읽음)와 DDL을 본 뒤의 이벤트 속성 값
- 2026-12-20 Oracle 독립 루틴·트리거·형식·패키지가 원본 줄이 없고 카탈로그에 개체가 없으면 빈 정의 대신 "… not found" 오류, 테이블 DDL의 의존
  부분(인덱스·제약·외래 키·트리거·권한·열 설명)과 사용자 DDL의 권한을 읽지 못하면 한 줄 주석(`ORA-31608`은 빈 글), 사용자 DDL에 `CREATE USER`가
  없으면 오류, 뷰의 `ALL_VIEWS` 대체 글을 행이 없으면 비움(결함 544, `chromite/defect-544-oracle-source-dependents`). 회귀 테스트는 실행하지
  않았다. 영향받을 수 있는 기능: Oracle(과 Oracle 모델을 쓰는 YashanDB 표)의 테이블 DDL, Oracle 독립 루틴·트리거·형식·패키지·뷰·사용자의 DDL 탭·
  DDL 보기·Generate SQL ▸ DDL·Modify·스키마 DDL·스키마 비교·Agent의 DDL 도구(원본 줄이 없을 때 카탈로그를 한 번 더 읽음)
- 2026-12-20 Oracle 독립 루틴·트리거·형식·패키지와 패키지 안 루틴이 새로 읽기 옵션이면 원본 보기에서 읽은 정의를 다시 읽음, 형식 본문을
  `CREATE OR REPLACE TYPE BODY 스키마.이름`으로 읽음, 사용자 DDL의 할당량 블록 끝의 `/` 줄을 뺌(`/;` 아님), 뷰의 `ALL_VIEWS` 행이 없으면 추가
  정보도 비우고 상위 뷰 이름이 비면 상위 뷰를 비움(결함 546, `chromite/defect-546-oracle-refresh-ddl-heads`). 회귀 테스트는 실행하지 않았다.
  영향받을 수 있는 기능: Oracle 독립 루틴·트리거·형식·패키지·패키지 안 루틴의 DDL 탭·DDL 보기·Generate SQL ▸ DDL·Modify·스키마 DDL·스키마 비교·
  Agent의 DDL 도구(새로 읽기마다 원본 보기를 한 번 더 읽음), 형식 본문의 편집기 글과 형식 저장(`OracleDataTypeManager`), 사용자 DDL, 뷰의 속성 탭
  (형식·OID·상위 뷰)
- 2026-12-20 MySQL·MariaDB 이벤트의 속성 변경은 바뀐 속성의 절만 적은 `ALTER EVENT`(일정은 서버의 지금 값과 합침), 실행 뒤 같은 세션에서 다시
  읽음, Body 속성을 고칠 수 없게 함(`MySQLEventManager`, `MySQLEvent`), 뷰의 확인 옵션이 NULL이거나 모르는 값이면 값 없음(`MySQLView`)(결함 545,
  `chromite/defect-545-mysql-event-edit`). 회귀 테스트는 실행하지 않았다. 영향받을 수 있는 기능: MySQL·MariaDB(와 MySQL 모델을 쓰는 드라이버)의
  이벤트 속성 변경(속성 창, Object Details)과 그 미리 보기 글, 이벤트의 DDL 탭·DDL 보기·Generate SQL ▸ DDL·스키마 비교(같은 글 만들기를 함께 씀),
  이벤트 정의 글의 변경, 뷰의 Check Option 읽기
- 2026-12-20 Oracle 테이블 DDL이 다른 스키마가 그 표에 만든 트리거를 표 주인의 트리거 다음에 씀(읽지 못하면 `-- Triggers:` 주석), 뷰·구체화된
  뷰가 새로 읽기 옵션이면 `DBMS_METADATA`로 읽은 글을 다시 읽음. 뷰의 열 캐시와 `ALL_VIEWS` 대체 글의 열 목록은 결함 514·516의 결정대로 새로
  고침에 맡김(결함 549, `chromite/defect-549-oracle-foreign-triggers-view-columns`). 회귀 테스트는 실행하지 않았다. 영향받을 수 있는 기능:
  Oracle·YashanDB 테이블·뷰의 DDL 탭·DDL 보기·Generate SQL ▸ DDL·스키마 DDL·스키마 비교·Agent의 DDL 도구(트리거가 있는 표마다 질의 하나 더),
  Oracle 뷰·구체화된 뷰의 DDL 탭·Generate SQL ▸ DDL·뷰의 Modify(새로 읽기마다 `DBMS_METADATA`를 한 번 더 읽음), 뷰 편집기의 저장
- 2026-12-20 MySQL·MariaDB 이벤트 속성 창이 서버의 상태를 그대로 고르고 모르는 상태를 `ENABLE`로 쓰지 않음, 간격 값에 따옴표를 한 번만 붙임,
  이벤트 관리자의 만들기·정의 글 변경에서 `USE` 쌍을 뺌, 속성 저장이 성공하면 개체의 변경 알림을 내어 열린 DDL 탭이 다시 읽음(`MySQLEvent`,
  `MySQLEventManager`, `MySQLEventDefinition`, `MySQLEventDialog`, `ObjectPropertyEdits`, `ExplorerObjectCommands`)(결함 550,
  `chromite/defect-550-mysql-event-dialog`). 회귀 테스트는 실행하지 않았다. 영향받을 수 있는 기능: MySQL·MariaDB(와 MySQL 모델을 쓰는 드라이버)의
  새 이벤트·이벤트 속성 창의 상태 칸과 문장, 이벤트 속성 변경의 간격 값, 이벤트 관리자로 만드는 글, 모든 개체의 속성 변경 뒤 탐색기·Properties·
  Object Details 다시 그리기
- 2026-12-20 MariaDB 시퀀스 관리자의 정의 글 변경과 MySQL·MariaDB 트리거 관리자의 만들기·고치기에서 `USE` 쌍을 뺌(시퀀스는 실행할 글의 이름에 DB를
  붙임), 이벤트 창의 일정 변경 글이 세션의 시간대를 되돌림(`MySQLSequenceManager`, `MySQLSequence`, `MySQLTriggerManager`, `MySQLEventDefinition`)
  (결함 554, `chromite/defect-554-mysql-sequence-use-time-zone`). 회귀 테스트는 실행하지 않았다. 영향받을 수 있는 기능: MariaDB 시퀀스의 정의 글 저장
  (화면 없음), MySQL·MariaDB(와 MySQL 모델을 쓰는 드라이버) 트리거의 Modify·ALTER 대상 글과 관리자로 만드는 트리거, 이벤트 속성 창의 일정 변경 글
- 2026-12-22 CUBRID 뷰의 정의 읽기 오류를 올리고 행이 없으면 "definition not found" 오류(`CubridMetaModel.getViewDDL`, 결함 689,
  `chromite/defect-689-cubrid-read-failures`). "남은 것"에서 그 항목을 뺌. 회귀 테스트는 실행하지 않았다. 영향받을 수 있는 기능: CUBRID 뷰의 DDL 탭·
  DDL 보기·Generate SQL ▸ DDL·Modify의 정의 글
- 2026-12-29 PostgreSQL 외래 키가 참조하는 테이블을 찾지 못해도 키를 빼지 않음(`PostgreTableForeignKey`, 작업 1146, `chromite/task-1146-other-schema-keys`).
  회귀 테스트는 실행하지 않았다. 영향받을 수 있는 기능: PostgreSQL 테이블의 키 목록과 DDL
- 2026-12-29 참조 키를 찾지 못한 PostgreSQL 외래 키도 참조 테이블과 열을 알면 DDL에 씀(`SQLForeignKeyManager`, 작업 1167, `chromite/task-1167-fk-referenced-columns`,
  [generic-keys.md](generic-keys.md) "외래 키의 참조 열"). 전에는 키와 다른 순서로 가리키는 외래 키가 있는 테이블의 DDL이 멈췄다. 회귀 테스트는 실행하지 않았다.
- 2026-12-29 테이블이 읽지 못한 열·키·외래 키·인덱스를 한 줄 주석으로 쓰고, 열 일부가 빠진 키와 인덱스의 문장은 쓰지 않음(`SQLTableManager.addUnreadParts`, 작업 1083,
  `chromite/task-1083-unread-parts`, [unread-table-parts.md](unread-table-parts.md)). 회귀 테스트는 실행하지 않았다. 영향받을 수 있는 기능: 테이블 DDL.
- 2026-12-29 PostgreSQL 테이블 DDL이 상위 테이블, 테이블스페이스, 외부 서버의, 시퀀스 DDL이 값의 읽기 오류로 멈추고, 가려진 스키마의 상위 테이블을 읽음(작업 1083,
  `chromite/task-1083-unread-parts-3`). 회귀 테스트는 실행하지 않았다. 영향받을 수 있는 기능: PostgreSQL 계열의 테이블·시퀀스 DDL과 속성, 상위 테이블 목록.
- 2027-01-02 MySQL·MariaDB 뷰의 정의 글이 `DEFINER`와 `SQL SECURITY`를 담음(작업 1452, `chromite/task-1452-view-definer`, 위 "MySQL·MariaDB 뷰의 정의자와 보안 방식").
  회귀 테스트는 실행하지 않았다. 영향받을 수 있는 기능: MySQL·MariaDB 뷰의 DDL 보기와 저장, 스키마 비교, Agent의 DDL.
