# SQL Server 스키마 DDL

## 목적

SQL Server 스키마의 DDL(DDL 탭, Generate SQL ▸ DDL)에 스키마의 모든 개체를 넣고, 빈 데이터베이스에서 쿼리 창의 스크립트 실행(F5)으로 그대로
실행하면 같은 스키마가 만들어지게 한다. PostgreSQL 스키마 DDL([postgresql-schema-ddl.md](postgresql-schema-ddl.md))과 같은 목표다.
전에는 `CREATE SCHEMA`와 테이블·뷰만 썼다.

- 루틴, 트리거, 시퀀스, 시노님, 사용자 정의 형식(별칭 형식, 테이블 형식)과 스키마 소유자를 쓰지 않았다. 그래서 같은 스키마의 별칭 형식을 쓰는
  테이블(2715 "Cannot find data type"), 시노님을 읽는 뷰, 함수를 부르는 뷰가 빈 DB에서 실패했다.
- 개체 사이에 `GO`가 없어 DDL 전체가 한 배치였다. 쿼리 창의 스크립트 실행은 `GO` 사이를 한 배치로 보내므로, 뷰가 있는 스키마는
  `CREATE VIEW`가 111("must be the first statement in a query batch")로, 다른 스키마는 `CREATE SCHEMA` 뒤의 `CREATE TABLE`이 156으로 실패해
  아무것도 만들어지지 않았다.

## 구조

| 번들 | 클래스 | 역할 |
|---|---|---|
| `ext.mssql` | `SQLServerSchema.getObjectDefinitionText` | 스키마 DDL. 아래 "순서"대로 개체마다 한 배치를 쓰고, 배치 사이에 방언의 배치 구분자(`GO`) 줄을 둔다 |
| `ext.mssql` | `SQLServerSchema.readOwnerName` | 스키마 소유자(`sys.schemas.principal_id`의 `sys.database_principals` 이름). DDL을 쓸 때마다 서버에서 읽는다 |
| `ext.mssql` | `SQLServerSchema.getViewsAndRoutinesInCreateOrder` | 뷰와 루틴의 순서. `sys.sql_expression_dependencies`에서 이 스키마의 뷰·루틴 사이 의존(개체가 개체를 쓰는 행, class 1)을 읽어 쓰이는 쪽을 먼저 둔다 |
| `ext.mssql` | `SQLServerSequence.getObjectDefinitionText`, `getDataType`, `SQLServerSchema.SequenceCache` | 시퀀스의 DDL `CREATE SEQUENCE …;`: 형식(`getDataType`: 별칭 형식은 `스키마.형식`, decimal·numeric은 정밀도), 시작 값, 증가, 최솟값·최댓값, 순환, 캐시. 형식 이름과 그 스키마, 설명(확장 속성 `MS_Description`)은 시퀀스 목록을 읽을 때 `sys.types`·`sys.schemas`·`sys.extended_properties`에서 함께 읽는다. 글을 쓰는 정적 메서드(`getDataTypeText`, `getCreateStatement`)는 일반 SQL Server 모델의 시퀀스도 쓴다([model-fixes.md](model-fixes.md) "일반 SQL Server 모델의 시퀀스") |
| `ext.mssql` | `SQLServerSynonym.getObjectDefinitionText` | 시노님의 DDL `CREATE SYNONYM 스키마.이름 FOR 대상;`. 대상은 서버가 둔 이름(`base_object_name`) 그대로다 |
| `ext.mssql` | `SQLServerConstants.DBO_USER_NAME` | `AUTHORIZATION`을 쓰지 않는 소유자 `dbo` |
| `ext.mssql` | `SQLServerUtils.getLevelCommentStatement`, `getCommentStatement`, `getTableCommentStatements`, `appendCommentBatch`, `appendCommentStatements` | 설명(`MS_Description`) 문장 `EXEC DB.sys.sp_addextendedproperty 'MS_Description', N'설명', 'schema', N's', '종류', N'이름'[, '종류', N'이름']`. 수준(종류와 이름의 쌍)은 개체마다 다르다(`getLevelCommentStatement`, 아래 "설명"). 테이블·뷰와 그 열의 문장 목록, 정의 뒤에 그 문장들을 한 배치로(`appendCommentBatch`) 또는 같은 배치에(`appendCommentStatements`) 붙이는 글. 테이블 관리자와 열 관리자의 설명 저장 문장도 같은 메서드로 쓴다(글은 같다) |
| `ext.mssql` | `SQLServerBaseTableManager.addObjectExtraActions` | 테이블 DDL의 설명: 테이블·열, `CREATE TABLE` 안에 선언한 기본값 제약 조건·기본 키·고유 키(와 그 인덱스)·외래 키(아래 "설명") |
| `ext.mssql` | `SQLServerTableColumnManager.isDefaultConstraintNamedInDDL` | 저장된 테이블 DDL의 열 선언에 기본값 제약 조건 이름(`CONSTRAINT 이름 DEFAULT …`)을 쓸지 |
| `ext.mssql` | `SQLServerIndexManager`·`SQLServerCheckConstraintManager`·`SQLServerForeignKeyManager` | 따로 선 `CREATE INDEX`·`ALTER TABLE … ADD CONSTRAINT … CHECK`·`ALTER TABLE … ADD … FOREIGN KEY` 뒤의 설명 |
| `ext.mssql` | `SQLServerView`·`SQLServerProcedure`·`SQLServerTriggerBase`·`SQLServerSequence`·`SQLServerSynonym`·`SQLServerDataType`·`SQLServerTableIndex`·`SQLServerSchema.getObjectDefinitionText` | 뷰·루틴(과 매개 변수)·트리거·시퀀스·시노님·형식(과 테이블 형식의 열)·인덱스·스키마 DDL의 설명 |
| `ext.mssql` | `SQLServerView.getObjectDefinitionText`·`appendIndexBatches`, `SQLServerTableIndex.readIndexDefinition` | 인덱스된 뷰의 DDL: 뷰 다음에 그 인덱스를 인덱스마다 한 배치로 쓴다(아래 "인덱스된 뷰"). 인덱스 정의는 `sys.objects`와 이어 읽어 뷰의 인덱스도 정의가 있다 |
| `ext.mssql` | `SQLServerTableIndex.readIndexDefinition` | 인덱스 정의의 `ON`: 파일 그룹 `[fg]`, 또는 파티션 구성표와 분할 열 `[ps]([열])`(아래 "파티션") |
| `ext.mssql` | `SQLServerUtils.changeCreateToAlterDDL`·`changeCreateToCreateOrReplace`·`findCreateKeyword` | 수정(Modify, Script as ▸ ALTER To)과 Schema Compare의 뷰 바꾸기가 쓰는 `ALTER` 글: 서버가 기록한 정의에서 문장의 `CREATE`만 바꾼다(아래 "CREATE를 ALTER로") |
| `ext.mssql` | `SQLServerTable.getDataSpaces`·`getTableDataSpace` | 테이블의 힙·인덱스가 놓인 곳(`sys.indexes.data_space_id`의 `sys.data_spaces`, 구성표면 분할 열)을 인덱스 id별로 한 번 읽는다. 새로 고치면 다시 읽는다 |
| `ext.mssql` | `SQLServerTableManager.appendTableModifiers`, `SQLServerUniqueKeyManager.getNestedDeclaration` | 파티션된 테이블의 `CREATE TABLE … ) ON [ps]([열])`과, 테이블과 다른 곳에 둔 키의 `CONSTRAINT … ON …`. Schema Compare가 다른 테이블처럼 만드는 새 테이블은 그 테이블이 놓인 곳(파일 그룹도)과 `TEXTIMAGE_ON`(`SQLServerTable.getLobDataSpace`, 아래 "파티션") |
| `ext.mssql` | `SQLServerUniqueKeyManager.getAddConstraintTypeClause`, `SQLServerTableUniqueKey.isClustered`·`getKeyIndex` | 키의 인덱스가 기본과 다른 키의 `PRIMARY KEY NONCLUSTERED`·`UNIQUE CLUSTERED`(아래 "키의 클러스터형"), 키 Properties의 Clustered, Schema Compare가 읽는 키의 인덱스(모델 훅 `DBSTableConstraint.getKeyIndex`) |
| `ext.mssql` | `SQLServerTableManager.getNestedOrderedCommands` | 테이블 DDL의 따로 선 `CREATE INDEX` 순서: 클러스터형 인덱스 먼저, 보조 XML 인덱스는 맨 뒤, 나머지는 이름 순(아래 "인덱스의 순서") |
| `ext.mssql` | `SQLServerTableIndex.readXmlIndexDefinition`·`readSpatialIndexDefinition`·`readColumnstoreIndexDefinition`, `SQLServerSchema.IndexCache`(`using_xml_index_id`) | XML·공간·columnstore 인덱스의 정의를 그 종류의 문법으로 카탈로그에서 쓴다(아래 "XML·공간·columnstore 인덱스"). 보조 XML 인덱스는 모델 훅 `DBSTableIndex.getBaseIndex`로 기본 XML 인덱스를 알린다(`SQLServerTableIndex.getBaseIndex`) |
| `ext.mssql` | `SQLServerSchema.IndexCache` | 인덱스의 열 목록에서 서버가 덧붙인 분할 열(키 순서 0, 포함 열 아님)을 뺀다 |
| `ext.mssql` | `SQLServerSchema`의 `TriggerCache`·`ProcedureCache`(매개 변수)·`SynonymCache`·`IndexCache`·`UniqueConstraintCache`·`ForeignKeyCache`·`TableCache`(테이블 형식의 열), `SQLServerTable.CheckConstraintCache`, `SQLServerDatabase`의 `TriggerCache`·`DataTypeCache` | 목록을 읽는 질의에 `sys.extended_properties`를 붙여(`LEFT OUTER JOIN`) 설명을 함께 읽는다. 개체마다 따로 묻지 않는다 |

모든 개체의 글은 그 개체의 DDL(`getObjectDefinitionText`, 그 개체 DDL 탭의 글)을 그대로 쓴다.

## 시퀀스·시노님의 DDL

시퀀스와 시노님은 스크립트 개체(`DBPScriptObject`)다. 그래서 다른 개체처럼 아래가 그 DDL을 쓴다. 따로 고친 화면은 없다.

- Object Details의 DDL 탭, 탐색기의 View DDL·Script as ▸ CREATE, Generate SQL ▸ DDL(`ObjectScripts.canScriptCreate`, 생성기 `tableDDL`의
  대상 `DBPScriptObject`). 쿼리 창으로 여는 글은 다른 개체처럼 앞에 `USE`와 `GO`가 붙는다.
- Schema Compare: 한쪽에만 있는 시퀀스의 DDL 창, 동기화 스크립트의 `CREATE SEQUENCE`(`SchemaComparer.readDefinition`). 전에는 DDL 창이
  "(not in this schema)"를, 스크립트가 "the source has no definition to copy" 주석을 썼다. 시노님은 Schema Compare가 비교하지 않는다.
- Agent의 DDL 도구(`MetadataTools`)는 스크립트 개체의 글을 쓴다. 이름으로 찾는 길(`DBUtils.getObjectByPath`)은 스키마의 테이블·뷰만
  찾으므로(`SQLServerSchema.getChild`) 시퀀스·시노님은 Object Explorer가 스키마 아래 폴더에 보이는 개체에서 찾는다([ai-agent.md](ai-agent.md) "`getObjectDdl`").

- **글은 스키마 DDL과 같다.** 스키마 DDL이 시퀀스·시노님마다 그 DDL을 부르므로 두 글이 늘 같다. 문장은 `;`로 끝난다(본문이 배치 끝까지인
  루틴·트리거와 달리 끝에 `;`가 있어도 된다).
- **시퀀스의 값은 읽어 둔 값이다.** Properties 창과 같은 값을 쓰고, DDL 생성기가 새로 읽기를 청해도 서버에서 다시 읽지 않는다. 스키마를 새로
  고치면 다시 읽는다. `START WITH`는 `sys.sequences.start_value`(처음 시작 값, `RESTART WITH`로 바뀐 값)이고 현재 값이 아니다.
- **형식은 Properties에도 보인다**(Data Type, 읽기 전용). DDL의 `AS` 뒤 글과 같다.

## DDL의 이름과 실행하는 DB

DB 이름을 앞에 받지 않는 문장이 있다. `CREATE`·`ALTER`·`DROP SEQUENCE`(Msg 166), `CREATE`·`DROP TYPE`(117, 형식 이름은 접두사 하나만),
`CREATE`·`DROP SYNONYM`, `CREATE`·`ALTER`·`DROP VIEW`·`PROCEDURE`·`FUNCTION`·`TRIGGER`. 이 개체들은 DDL 문맥의 이름
(`getFullyQualifiedName(DBPEvaluationContext.DDL)`)이 `스키마.이름`이고, 문장은 개체의 DB에서 실행한다.

| 길 | 개체의 DB에서 실행하는 방법 |
|---|---|
| 관리자의 문장(Properties 창의 ALTER, Object Explorer의 Delete, Schema Compare의 지우기·시퀀스 바꾸기) | 연결의 기본 DB가 개체의 DB와 다르면 앞에 `USE <개체 DB>`, 뒤에 `USE <기본 DB>`(`SQLServerObjectManager.addDatabaseSwitchAction1`·`2`). Schema Compare 글은 뒤의 `USE`를 쓰지 않는다([schema-compare.md](schema-compare.md) "SQL Server: 지우기 뒤의 USE") |
| 쿼리 창으로 여는 글(DDL 탭, Generate SQL ▸ DDL, New Sequence 틀, Schema Compare 스크립트) | 글이 `USE <개체 DB>`로 시작하고 창도 그 DB에서 열린다 |

DB 이름은 UI와 DML 문맥에만 붙는다(`NEXT VALUE FOR`, `SELECT`는 다른 DB의 개체를 DB 이름으로 가리킬 수 있다). 테이블은 DDL에도 DB 이름이
붙는다(`CREATE`·`ALTER`·`DROP TABLE`, `CREATE INDEX … ON`은 받는다).

- **시퀀스의 DDL 이름.** `SQLServerSequence.getFullyQualifiedName`은 DDL 문맥에서도 DB 이름을 붙였다. 그래서 관리자와 `CREATE SEQUENCE` 글은
  따로 둔 스키마 이름 메서드를 썼고, DDL 이름을 쓰는 길은 Msg 166으로 실패했다. Schema Compare가 시퀀스 옵션을 관리자로 맞추기 전(결함 559 전)의
  `ALTER SEQUENCE chr_560.t560.seq_big INCREMENT BY 1`이 그것이다. 지금 그 길(`SchemaScriptGenerator.alterSequence`의 표준 절)은 관리자가 바꾸지 못하는
  드라이버에만 쓰이고, 전용 SQL Server 시퀀스는 관리자가 늘 바꾸므로 닿지 않는다. 이제 DDL 이름이 `스키마.이름`이고 관리자와 `CREATE` 글도 그 이름을 쓴다.
- **형식 지우기의 `USE`.** `SQLServerDataTypeManager`(별칭·테이블·CLR 형식의 `DROP TYPE`)에만 `USE` 쌍이 없었다. 연결의 기본 DB가 형식의 DB와
  다르면 `DROP TYPE`이 기본 DB에서 돌아 218("Could not find the type")로 실패했고, 기본 DB에 같은 이름의 형식이 있으면 그것을 지울 수 있었다.
  이제 다른 관리자처럼 `SQLServerObjectManager`를 이어받아 `USE` 쌍을 둔다.
- 이름 바꾸기는 시퀀스·시노님·형식에 없다(관리자가 `DBEObjectRenamer`가 아니라 Object Explorer에 Rename이 나오지 않는다). 시퀀스에는 확장 속성(설명)을
  바꾸는 길이 없다(Description은 읽기 전용이다). 모델은 설명을 읽어 Properties에 보이고, 주석을 쓰는 DDL에 쓴다(아래 "설명").

## 설명

SQL Server의 설명은 확장 속성 `MS_Description`이다. DDL이 주석을 쓰라고 하면(`DBPScriptObject.OPTION_INCLUDE_COMMENTS`) 개체와 열의 설명을
`sp_addextendedproperty` 문으로 쓴다. 다른 드라이버의 테이블 DDL이 주석(PostgreSQL `COMMENT ON`, MySQL 열의 `COMMENT`)을 이 옵션으로 쓰는 것과
같다. 이 옵션은 DDL 탭, 탐색기의 View DDL·Script as ▸ CREATE, Generate SQL ▸ DDL(Comments 체크, 기본 켜짐), Agent의 DDL 도구에서 켜진다.
전에는 테이블 설명을 딸린 개체 옵션(`OPTION_INCLUDE_NESTED_OBJECTS`, Generate SQL의 Full DDL, 기본 꺼짐)의 확장 속성 묶음에서만 썼고, 뷰·루틴·
스키마·시퀀스의 설명은 쓰지 않았다. 그래서 기본 설정의 DDL을 실행한 DB에는 설명이 없었다.

| 개체 | 쓰는 곳 |
|---|---|
| 테이블과 열 | `CREATE TABLE` 바로 뒤(외래 키 앞), 같은 배치. 테이블 설명, 그다음 열 순서 |
| 기본값 제약 조건(`DEFAULT`) | 테이블·열의 설명 다음, 같은 배치. 수준 `'table', N't', 'constraint', N'DF'`. 열 선언이 이름을 붙인 제약 조건만(아래 "기본값 제약 조건의 이름") |
| 기본 키·고유 키, 테이블 DDL 안의 외래 키 | 기본값 제약 조건의 설명 다음, 같은 배치. `CREATE TABLE` 안에 선언하므로 그 뒤에만 쓸 수 있다. 수준 `'table', N't', 'constraint', N'키'`. 키가 만든 인덱스의 설명은 그 키의 설명 바로 다음(아래 "키의 설명과 그 인덱스의 설명") |
| 검사 제약 조건 | 그 `ALTER TABLE … WITH NOCHECK ADD CONSTRAINT … CHECK` 바로 뒤, 같은 배치 |
| 따로 쓴 외래 키(스키마 DDL, 여러 테이블의 DDL) | 그 `ALTER TABLE … ADD … FOREIGN KEY` 바로 뒤, 같은 배치 |
| 인덱스 | 그 `CREATE INDEX` 바로 뒤, 같은 배치. 수준 `'table'`(또는 `'view'`)`, N't', 'index', N'인덱스'`. 인덱스 DDL 탭도 같다 |
| 뷰와 열, 프로시저·함수와 매개 변수 | 정의 뒤의 배치(`GO` 줄 다음). `CREATE VIEW`·`PROCEDURE`·`FUNCTION`은 배치의 유일한 문이어야 하고 본문이 배치 끝까지이기 때문이다. 매개 변수는 루틴 설명 다음, 매개 변수 순서. 수준 `'procedure'`(또는 `'function'`)`, N'p', 'parameter', N'@x'` |
| 테이블·뷰의 트리거 | 정의 뒤의 배치. 수준 `'table'`(또는 `'view'`)`, N't', 'trigger', N'tr'` |
| 데이터베이스 트리거 | 정의 뒤의 배치. 수준은 `'trigger', N'tr'` 하나(스키마가 없다) |
| 시퀀스 | `CREATE SEQUENCE …;` 뒤, 같은 배치 |
| 시노님 | `CREATE SYNONYM …;` 뒤, 같은 배치. 수준 `'synonym', N's'` |
| 사용자 정의 형식(별칭·테이블 형식) | `CREATE TYPE` 뒤, 같은 배치. 수준 `'type', N't'`. 테이블 형식의 열은 그다음 `'type', N't', 'column', N'c'`(형식 열의 확장 속성, class 8) |
| 스키마 | 스키마 DDL의 `CREATE SCHEMA` 배치 뒤의 배치. 모든 DB에 있는 스키마(`CREATE SCHEMA`를 쓰지 않음)도 설명이 있으면 쓴다 |

- **문장은 개체의 DB에서 돈다.** 프로시저 이름에 개체의 DB를 붙인다(`chr.sys.sp_addextendedproperty`). 이름과 설명은 `N'…'`로 쓰고 `'`는 두 번
  쓴다. 문장은 `;`로 끝난다(본문이 아니므로 붙여도 된다).
- **Full DDL과 함께 켜면 두 번 쓰지 않는다.** 딸린 개체 옵션의 확장 속성 묶음(`-- Extended properties`)에서 `MS_Description`을 빼고 나머지
  확장 속성만 쓴다. 주석을 끄고 Full DDL을 켜면 전처럼 그 묶음에 `MS_Description`까지 모두 쓴다.
- **저장한 개체에만.** 테이블 디자이너·새 테이블 저장처럼 명령에 설명 속성이 있는 길(데이터 옮기기의 새 대상 테이블 포함)은 전처럼 그 속성에서
  설명 문장을 쓰고, 이 길은 쓰지 않는다. 테이블 형식에는 쓰지 않는다(전과 같다).
- **뷰·루틴의 설명은 돌려주는 글에만 붙는다.** 수정(Modify)이 고치는 글(`SQLServerView.getDDL`, 루틴 본문)은 서버가 기록한 정의 그대로다.
  정의를 읽을 수 없는(암호화, CLR) 뷰·루틴은 주석 한 줄만 나오므로 설명도 쓰지 않는다(만들어지지 않는 개체에 붙일 수 없다).
- **설명만 쓴다.** 그 밖의 확장 속성은 전처럼 Full DDL에서만 쓴다.
- **트리거·인덱스·형식·시노님의 설명도 돌려주는 글에만 붙는다.** 수정(Modify)이 고치는 트리거 본문, 인덱스 관리자가 쓰는 인덱스 정의는
  서버가 기록한 글 그대로다. Schema Compare가 읽는 정의(`SchemaComparer.readDefinition`)도 주석을 청하지 않으므로 전과 같다.
- **설명은 목록과 함께 읽는다.** 개체 목록을 읽는 질의가 `sys.extended_properties`를 붙인다(트리거·키·검사 제약 조건·외래 키·시노님·DB 트리거는
  class 1, 매개 변수 class 2, 형식 class 6, 인덱스 class 7, 테이블 형식의 열 class 8). Properties의 Description에 보인다. 주석을 쓰는 스키마
  DDL은 모든 루틴의 매개 변수를 한 번에 읽는다(`ProcedureCache.loadChildren`). Babelfish의 확장 속성은 class 1만 있어 나머지는 비어 있다.
  기본값 제약 조건의 설명(class 1, 제약 조건의 id)은 열 목록이 제약 조건 이름과 함께 읽는다(`SQLServerTableColumn.getDefaultConstraintDescription`).
  기본값 제약 조건은 모델에 따로 된 개체가 없어 Properties에는 보이지 않고 DDL에만 쓴다.
- **기본값 제약 조건의 이름.** 저장된 테이블의 DDL(`OPTION_DDL_SOURCE`)은 열 선언에 이름을 가진 기본값 제약 조건을 `qty int CONSTRAINT df_qty
  DEFAULT 1 NOT NULL`처럼 쓴다(`SQLServerTableColumnManager.isDefaultConstraintNamedInDDL`). 전에는 이름 없이 `DEFAULT 1`만 써서 실행한 DB에서는
  서버가 지은 이름(`DF__t__qty__…`)이 되었고, 설명을 붙일 이름이 없었다. 서버가 지은 이름(`sys.default_constraints.is_system_named`)은 쓰지 않는다:
  실행한 DB에서 서버가 다른 이름을 짓는다. 그래서 그 제약 조건의 설명은 쓰지 않는다. `DDL_SOURCE`가 없는 글(Schema Compare가 읽는 정의 등)은 전처럼
  기본값을 쓰지 않으므로 그 설명도 쓰지 않는다.
- **키의 설명과 그 인덱스의 설명.** 기본 키·고유 키의 설명(제약 조건의 것, class 1)과 키가 만든 인덱스의 설명(인덱스의 것, class 7)은 서버에서
  따로 둘 수 있는 두 확장 속성이고, 모델도 따로 보인다(키는 Unique Keys, 인덱스는 Indexes의 Description). 그래서 둘 다 쓴다. 그 인덱스는 테이블
  DDL에 `CREATE INDEX`가 없으므로(`SQLServerTableManager.isIncludeIndexInDDL`) 인덱스 관리자가 쓰지 않고, 키의 설명 다음에 쓴다. 테이블 DDL이
  인덱스를 따로 쓰는 경우(인덱스 관리자가 정의 뒤에 그 설명을 쓴다)에는 키와 함께 쓰지 않아 두 번 나오지 않는다. 키 설명이 없고 인덱스 설명만
  있어도 쓴다.

일반 SQL Server 모델(`model/generic`, 다른 드라이버 설정으로 연 SQL Server)도 트리거·시노님·시퀀스·루틴·매개 변수·인덱스·기본 키·고유 키·
외래 키·기본값 제약 조건의 설명을 개체의 DB에서 읽고, 주석을 쓰는 DDL에 같은 순서로 쓴다(사용자가 이름을 붙인 기본값의 `CONSTRAINT 이름
DEFAULT …`와 그 설명, 키가 만든 인덱스의 설명 포함). 그 모델은 뷰·열의 설명을 읽지 않아 쓰지 않고, 형식 목록에 사용자 정의 형식이 없다
([model-fixes.md](model-fixes.md) "일반 SQL Server 모델의 설명"). Schema Compare는 설명을 비교하지도 맞추지도 않는다(설명만 다른 개체는 같다고 나오고 스크립트에도 없다).

## 열의 성질

테이블 DDL, 새 테이블, 새 열은 형식 말고도 열의 성질을 쓴다. 26.5.1까지는 말없이 빠져, 가린 값(`MASKED`)이 새 테이블에서는 그대로 보였다.

| 성질 | DDL 탭 | 스키마 비교의 새 테이블·새 열 | 데이터 전송의 새 테이블 |
|---|---|---|---|
| `MASKED WITH (FUNCTION = '…')` | 씀 | 씀 | 씀 |
| `SPARSE`, `ROWGUIDCOL` | 씀 | 씀 | 씀 |
| `xml`의 스키마 컬렉션과 `DOCUMENT` | 씀 | 대상에 있으면 씀, 없으면 주석 | 대상에 있으면 씀, 없으면 주석 |
| `COLUMN_SET FOR ALL_SPARSE_COLUMNS` | 씀 | 씀 | 쓰지 않음([swing-data-transfer.md](swing-data-transfer.md) "SQL Server 열의 성질") |

- **순서.** 형식(컬렉션), `COLLATE`, `COLUMN_SET` 또는 `SPARSE`, `MASKED`, `IDENTITY`, `ROWGUIDCOL`, `DEFAULT`, `NULL`이다. `IDENTITY`나 `ROWGUIDCOL` 뒤의 `MASKED`, `SPARSE` 앞의 `MASKED`는 문법 오류다.
- **구조.** `SQLServerTableColumn`이 열 목록의 조회에서 깃발을 읽고, 가림 함수와 컬렉션의 이름은 쓸 때 읽는다. 스키마 비교가 보도록 숨은 속성(`sparse`, `columnSet`, `rowGuidCol`, `maskingFunction`, `xmlSchema`)으로 내놓는다.
  새 열은 `copyAttributes`로 원본 열(`SQLTableColumnManager.OPTION_SOURCE_COLUMN`)의 것을 받는다. 데이터 전송에서 형식을 바꿔 고르면 가림은 모든 형식이 받는 `default()`로 하고, `SPARSE`와 `ROWGUIDCOL`은 쓰지 않는다.
- **읽지 못한 가림.** 가린 열인데 함수를 읽지 못하면 "가림 없음"으로 보지 않는다. DDL과 스크립트는 만들지 않고 오류를 보인다.
- **읽지 못한 컬렉션.** 서버는 테이블만 읽을 수 있는 사용자에게 열은 보이고 컬렉션은 보이지 않는다(`sys.xml_schema_collections`는 권한이 있는 것만 보임). 컬렉션이 없어도 가려진 값이 보이지는 않으므로 DDL 탭과 새 테이블은
  `xml`로 쓰고 열마다 주석을 단다. 끊긴 연결과 취소는 오류로 멈춘다(`SQLServerTableColumn.isXmlSchemaUnread`). 있는 열을 바꾸는 `ALTER COLUMN`은 컬렉션을 지우므로 만들지 않는다.
- **보여 주지 않는 기본값과 식.** 로그인에 `VIEW DEFINITION`이 없으면 서버가 식을 주지 않는다. 기본값은 빼고 주석을 달고, 계산 열은 실행하면 거절되는 문장으로 쓴다([schema-compare.md](schema-compare.md) "SQL Server의 숨은 기본값과 식").
- **쓰지 않는 것.** 원장(ledger) 테이블의 `GENERATED ALWAYS` 열은 DDL에 나오지 않는다. 행의 시작과 끝을 담는 열은 아래 "시스템 버전 관리 테이블", `ENCRYPTED`와 `FILESTREAM`은 "암호화한 열"이다.

## 암호화한 열

클라이언트가 값을 암호화하는 열(Always Encrypted, `ENCRYPTED WITH (…)`)과 값을 서버의 파일에 두는 열(`FILESTREAM`)이다. 26.5.1까지 DDL 탭과 새 테이블에서 말없이 보통 열이 되었고, 두 열이 이것만 다르면 같다고 나왔다.

| 곳 | `ENCRYPTED` | `FILESTREAM` |
|---|---|---|
| DDL 탭 | 키, 종류(`DETERMINISTIC`·`RANDOMIZED`), 알고리즘을 씀 | 씀 |
| 스키마 비교의 새 테이블·새 열 | 같은 이름의 열 암호화 키가 대상 데이터베이스에 있으면 씀. 없으면 만들지 않고 주석 | 쓰지 않고 주석 |
| 스키마 비교의 있는 열 | 차이는 보이고 주석만 씀 | 같음 |
| 다른 제품과의 스키마 비교 | 보통 열과 주석 | 보통 열 |
| 데이터 전송의 새 SQL Server 테이블 | 보통 열과 주석 | 보통 열과 주석 |
| 열 바꾸기(`ALTER COLUMN`) | 다시 씀 | 쓰지 않음 |

- **키가 없을 때.** 암호화하지 않은 열로 만들면 값이 그대로 저장된다. 그래서 테이블이나 열을 만들지 않는다. 키의 이름을 읽지 못해도 같고, DDL은 오류로 멈춘다.
- **키는 이름으로만 본다.** 두 데이터베이스의 같은 이름이 다른 키일 수 있다. 스크립트는 키와 마스터 키를 만들지 않는다.
- **`ALTER COLUMN`.** `ENCRYPTED`를 쓰지 않으면 서버는 열의 암호를 풀려 한다. 보안 enclave를 쓰는 키가 아니면 오류이므로, 26.5.1까지 속성에서 암호화한 열의 길이나 NULL 허용을 바꿀 수 없었다. 문장은 서버에서 새로 읽은 암호화를 다시 쓴다(`SQLServerTableColumn.readRepeatedAttributes`).
- **전송.** 새 테이블의 열은 원본의 형식을 받고 암호화하지 않는다. 다른 제품으로 보낼 때는 알리지 않는다.
- 확인: SQL Server 2022에서 서버에 정의만 있는 키(실제 키 없음)로 테이블의 정의만 보았다. **암호화한 값의 읽기, 쓰기, 전송은 시험하지 않았다.**
  `FILESTREAM`은 켠 서버가 없어 확인하지 못했다: 서버가 문법은 받는 것(파일 그룹이 없다는 오류)과, 모델의 값을 바꾸어 만든 글만 보았다. 있는 `FILESTREAM` 열에 `ALTER COLUMN`을 하면 어떻게 되는지도 모른다. 테이블의 `FILESTREAM_ON`은 쓰지 않는다.

## 시스템 버전 관리 테이블

행의 옛 버전을 이력 테이블에 남기는 테이블(temporal table, SQL Server 2016부터)이다. 26.5.1까지 DDL 탭과 새 테이블에서 말없이 보통 테이블이 되었고, 숨은(`HIDDEN`) 기간 열은 아예 빠졌으며, 다시 비교하면 같다고 나왔다.

| 곳 | 만드는 것 |
|---|---|
| DDL 탭 | 기간 열(`GENERATED ALWAYS AS ROW START`·`ROW END`, 숨었으면 `HIDDEN`), `PERIOD FOR SYSTEM_TIME`, `WITH (SYSTEM_VERSIONING = ON (HISTORY_TABLE = …, HISTORY_RETENTION_PERIOD = …))` |
| 스키마 DDL | 이력 테이블을 먼저 쓴다. 뒤에 오는 테이블이 그것을 인덱스와 함께 그대로 받는다 |
| 스키마 비교의 새 테이블 | 기간까지 `CREATE TABLE`에, 버전 관리는 키와 외래 키 뒤에 `ALTER TABLE … SET (SYSTEM_VERSIONING = ON …)`으로 |
| 스키마 비교의 있는 테이블 | 차이는 보이고 문장은 쓰지 않는다. 주석만 쓴다 |
| 데이터 전송의 새 테이블 | 보통 테이블. 숨은 기간 열은 전송하지 않고 보이는 기간 열은 `datetime2`가 된다 |

- **이력 테이블.** 서버가 테이블과 함께 만들고, 바꾸고, 지운다. 그래서 한쪽에만 있는 이력 테이블은 그 테이블도 비교하면 따로 나오지 않는다. 양쪽에 다 있으면 전처럼 비교한다.
- **이력 테이블의 이름.** 서버가 지은 이름(`MSSQL_TemporalHistoryFor_…`)은 쓰지 않는다. 실행한 곳에서 서버가 새로 짓고, 비교에서도 이름의 차이로 보지 않는다.
- **이력 테이블의 인덱스.** 스크립트로 만든 이력 테이블에는 서버가 만드는 클러스터형 인덱스만 있다. 원본에 다른 인덱스가 있으면 주석이 그 이름을 쓰고, 다시 비교하면 이력 테이블의 차이로 나온다.
- **만들지 않는 것.** 이력 테이블이 다른 스키마에 있거나, 그 이름을 대상의 다른 객체가 쓰면 주석만 쓰고 테이블을 만들지 않는다. 보통 테이블로 만들면 이력이 남지 않는다. 비교하는 스키마에 이력 테이블만 있어도 만들지 않는다.
- **읽기.** 종류, 이력 테이블, 보존 기간은 테이블 목록의 조회에서(`SQLServerTable.getSystemVersioning`), 기간 열은 열 목록의 조회에서(`SQLServerTableColumn.getPeriodClause`) 읽는다. 서버가 이 열을 아는지는 버전 번호가 아니라 카탈로그에 묻는다: Azure는 다른 번호를 말한다.
  이력 테이블이 보이지 않아도 보통 테이블로 보지 않는다. 테이블만 읽을 수 있는 사용자에게는 이력 테이블이 보이지 않는다. DDL 탭과 스키마 DDL은 이력 테이블의 이름 없이 `SYSTEM_VERSIONING = ON`(보존 기간은 앎)으로 쓰고 주석을 단다. 스키마 비교는 새 테이블을 만들지 않고 있는 테이블의 차이를 알 수 없다고 한다.
- **공통 코드.** `SQLTableManager.getTableElement`는 `CREATE TABLE`의 괄호 안에 있지만 객체가 아닌 것(기간), `isIncludeColumnInDDL`은 숨었어도 정의에 드는 열이다.
- **서버가 거부하는 것(전과 같음).** 대상의 시스템 버전 관리 테이블을 지우는 `DROP TABLE`은 테이블도 이력 테이블도 거부한다(버전 관리를 먼저 꺼야 함). 양쪽에 있는 테이블에 열을 더하면 서버가 이력 테이블에도 더하므로, 이력 테이블에 같은 열을 더하는 문장은 거부된다.
- **한계.** 이력 테이블을 읽지 못한 DDL을 실행하면 서버가 이력 테이블의 이름을 새로 짓는다. 객체 여럿을 골라 만드는 DDL에서는 이력 테이블이 뒤에 오면 이미 있다는 오류가 난다. 원장 테이블은 전처럼 보통 테이블이 된다.
- 확인: SQL Server 2022에서 이름을 준 이력 테이블과 보존 기간, 서버가 지은 이름, 버전 관리가 없는 기간, 기본값이 있는 숨은 기간 열, 가리키는 외래 키. 만든 테이블의 카탈로그가 원본과 같고 다시 비교하면 이력 테이블의 인덱스만 남는다. 이력 테이블이 보이지 않는 사용자(테이블의 `SELECT`만 있음)로 DDL 탭, 스키마 DDL, 스키마 비교를 보았고, 이름 없이 보존 기간만 쓴 문장도 서버가 받는다. 2016, 2017, Azure는 확인하지 못했다.

## 순서

1. 스키마: `-- DROP SCHEMA`, `CREATE SCHEMA 이름`, 소유자가 `dbo`가 아니면 ` AUTHORIZATION 소유자`. 모든 DB에 있는 스키마(dbo, guest,
   INFORMATION_SCHEMA, sys, 고정 데이터베이스 역할의 스키마)에는 이 배치가 없다(아래). 주석을 쓰면 스키마 설명이 다음 배치다("설명").
2. 사용자 정의 형식: 별칭 형식(과 CLR 형식) 먼저, 그다음 테이블 형식. 테이블 형식의 열이 별칭 형식을 쓸 수 있다.
3. 시퀀스. 테이블의 열 기본값(`DEFAULT NEXT VALUE FOR`)이 쓴다.
4. 시노님. 서버는 시노님을 만들 때 대상을 확인하지 않으므로 대상보다 앞에 와도 된다. 뷰·루틴이 시노님을 읽을 수 있어 그 앞에 둔다.
5. 테이블: 테이블마다 한 배치. 외래 키 순서와 순환 참조 처리는 전과 같다(`DBStructUtils.generateTableListDDL`이 목록의 개체 사이에 `GO`를 씀,
   [table-list-ddl.md](table-list-ddl.md) "배치 구분자"). 테이블의 인덱스는 클러스터형 인덱스가 먼저다(아래 "인덱스의 순서").
6. 뷰와 루틴(함수·프로시저): 서버가 기록한 의존 순서. 의존이 없으면 뷰 먼저, 그다음 루틴이며 각각 탐색기 순서다. 뷰는 전처럼
   `generateTableListDDL`로 하나씩 쓴다. 뷰 앞에 이름 주석(`-- s.v source`)은 없다: 서버가 배치 앞의 주석까지 뷰 정의로 저장하기 때문이다
   ([swing-explorer-object-actions.md](swing-explorer-object-actions.md) "이름 줄을 쓰지 않는 서버"). 테이블 배치의 이름 주석(`… definition`)은 둔다.
   인덱스된 뷰는 뷰 바로 다음에 그 인덱스가 클러스터형 인덱스, 나머지 순서로 온다(아래 "인덱스된 뷰"). 그 뷰를 `WITH (NOEXPAND)`로 읽는 뷰는
   의존 순서상 뒤에 오므로 인덱스가 먼저 만들어진다.
7. 테이블·뷰의 DML 트리거.

## 설계 결정과 이유

- **개체마다 배치 하나.** `CREATE SCHEMA`·`VIEW`·`PROCEDURE`·`FUNCTION`·`TRIGGER`는 배치의 첫 문이어야 하고, 루틴·트리거 본문은 배치 끝까지다.
  그래서 SSMS의 스크립트 생성처럼 개체마다 `GO` 줄로 배치를 나눈다. 구분자는 방언의 배치 구분자(`SQLDialect.getBatchDelimiters`)에서 읽는다.
  테이블은 배치 첫 문일 필요가 없지만, 테이블 목록을 쓰는 공용 경로가 배치 구분자가 있는 방언에서 개체마다 배치를 나누므로 테이블도 하나씩이다.
- **개체의 글에 구분자를 붙이지 않는다.** 루틴·트리거 본문은 배치 끝까지라, 뒤에 `;`를 붙이면 서버가 그 `;`까지 본문으로 저장한다. 시퀀스와
  시노님 문만 `;`로 끝낸다.
- **글 끝에 `GO`가 없다.** Generate SQL ▸ DDL은 여러 개체(스키마 여럿)를 이을 때 그 사이에 `GO`를 쓰고, 글 뒤에 `;`를 붙이지 않는다
  ([table-list-ddl.md](table-list-ddl.md) "배치 구분자"). 쿼리 창으로 여는 SQL Server DDL은 앞에 `USE`와 `GO`, 뒤에 `GO`가 붙는다
  ([swing-query-commands.md](swing-query-commands.md)).
- **뷰와 루틴을 한 목록으로 정렬.** 뷰가 함수를 부르고(`v_fn`), 함수가 뷰를 읽고, 프로시저가 프로시저를 부른다. 이 스키마의 뷰·루틴 사이 의존만
  읽어(다른 스키마 개체의 행, 형식을 쓰는 행 class 6은 뺌) 깊이 우선으로 쓰이는 쪽을 먼저 둔다. 의존을 읽지 못하면 탐색기 순서로 쓰고, 그
  순서로는 실행되지 않을 수 있으므로 뷰·루틴 앞에 읽기 오류 한 줄 주석(부분 이름 `Dependencies`)을 둔다. 순환(개체를 바꾼 뒤에만 생김)은 닫히는 곳에서 끊어 개체마다 한 번 쓴다. 프로시저가 부르는 프로시저는 서버가 이름 해석을 미루므로
  순서가 없어도 만들어지지만, 같은 순서로 쓴다.
- **트리거는 맨 뒤.** 트리거는 다른 개체(프로시저 등)를 쓸 수 있고, 다른 개체는 트리거를 쓰지 않는다. SQL Server 테이블 DDL에는 트리거가 없으므로
  딸린 개체 옵션(`OPTION_DDL_SKIP_ATTACHED_OBJECTS`·`_ONLY_`)을 쓸 일이 없다. 옵션은 받은 그대로 각 개체의 DDL에 넘긴다.
- **소유자는 `dbo`가 아닐 때만.** db_owner가 `AUTHORIZATION` 없이 만든 스키마의 소유자가 `dbo`다. 소유자 사용자가 없는 DB에서는 `CREATE SCHEMA`가
  15151로 실패하므로, 실행할 DB에 그 사용자가 있어야 한다.
- **시퀀스의 형식은 시퀀스와 함께 읽는다.** DB의 형식 목록은 스키마·DB를 새로 고칠 때 다시 읽는다. 그 목록에서 형식을 찾으면, 목록보다 나중에
  만든 별칭 형식의 시퀀스는 형식 id가 이름인 형식(`SQLServerDataSource.getSystemDataType`)이 되어 `AS 260`처럼 나왔다.
- **읽지 못한 개체는 한 줄 주석.** 개체 하나(또는 시퀀스 목록 같은 한 갈래)를 읽지 못하면 그 자리에 읽기 오류 한 줄 주석
  (`SQLDatabasePersistActionComment.makeReadErrorComment`)을 쓰고 나머지를 계속 쓴다([table-ddl-read-errors.md](table-ddl-read-errors.md)).
  소유자를 읽지 못하면 `AUTHORIZATION` 없이 쓰고 그 아래에 주석을 둔다.
- **모든 DB에 있는 스키마.** dbo, guest, INFORMATION_SCHEMA, sys와 고정 데이터베이스 역할의 스키마는 SQL Server가 DB마다 만드는 스키마라 빈 DB에서도
  `CREATE SCHEMA`가 실패한다(dbo 2760, guest·db_owner 2714). `sys.schemas`의 예약된 id(1~4, 16384~16393)로 가려 `CREATE SCHEMA`와
  `-- DROP SCHEMA`를 쓰지 않고 형식부터 시작한다. Babelfish는 스키마 id가 PostgreSQL 개체 id라 같은 범위에 들 수 있어 늘 쓴다.

## 인덱스된 뷰

SQL Server의 인덱스된 뷰는 `WITH SCHEMABINDING` 뷰에 고유 클러스터형 인덱스(와 그 뒤의 비클러스터형 인덱스)를 둔 것이다. 뷰의 DDL은 SSMS의
스크립트 생성처럼 뷰 다음에 인덱스를 인덱스마다 한 배치로 쓴다:

```
CREATE VIEW s.v WITH SCHEMABINDING AS …
GO
EXEC db.sys.sp_addextendedproperty 'MS_Description', N'…', 'schema', N's', 'view', N'v';
GO
CREATE UNIQUE CLUSTERED INDEX ucx ON s.v (  [a] ASC  ) WITH ( … ) ON [PRIMARY];
EXEC db.sys.sp_addextendedproperty 'MS_Description', N'…', 'schema', N's', 'view', N'v', 'index', N'ucx';
GO
CREATE NONCLUSTERED INDEX ix ON s.v (  [b] DESC  ) WITH ( … ) ON [fg];
```

- **어디에 쓰나.** DDL 원본(`OPTION_DDL_SOURCE`)인 글에만: 뷰의 DDL 탭, View DDL·Script as ▸ CREATE, Generate SQL ▸ DDL(뷰 하나, 여러 개체,
  스키마), 스키마 DDL, Agent의 DDL 도구. 스키마 DDL과 여러 개체의 DDL은 뷰를 `generateTableListDDL`로 쓰므로 같은 글이 들어간다.
  `OPTION_SKIP_INDEXES`(Agent가 대화에 넣는 개체 DDL)와 Schema Compare가 비교하는 정의(옵션 없음)에는 붙지 않는다. Schema Compare 스크립트가
  바꾸거나 새로 만드는 뷰는 이 글로 쓴다: 뷰가 `OPTION_SKIP_INDEXES`를 받는다고 알린다(`supportsObjectDefinitionOption`, [schema-compare.md](schema-compare.md)
  "인덱스된 뷰").
- **수정이 고치는 글은 뷰 정의 그대로다.** 수정이 고치는 글(`SQLServerView.getDDL`)에는 인덱스·설명이 붙지 않는다(돌려주는 글에만 붙는다).
  수정의 `ALTER VIEW`는 인덱스를 지우므로 수정 글이 그 뒤에 인덱스를 따로 쓴다(아래 "인덱스된 뷰의 수정").
- **순서.** 클러스터형 인덱스가 먼저다(`sys.indexes.type` 1). 비클러스터형 인덱스와 `NOEXPAND`로 읽는 뷰는 그것이 있어야 만들어진다. 나머지는 인덱스 id 순서다.
- **인덱스의 글은 그 인덱스의 DDL이다.** 인덱스 DDL 탭과 같은 `CREATE … INDEX`(파일 그룹 포함)와, 주석을 쓰라고 하면 그 설명 문장(수준 `'view'`).
  전에는 인덱스 정의가 `sys.tables`와 이어 읽어 뷰의 인덱스는 정의가 비어 있었다. 이제 `sys.objects`와 잇는다.
- **SET 옵션은 쓰지 않는다.** 인덱스된 뷰는 `ANSI_NULLS`·`QUOTED_IDENTIFIER`가 켜진 채 만든 뷰여야 하고, 인덱스를 만드는 세션에는 `ANSI_PADDING`·
  `ANSI_WARNINGS`·`CONCAT_NULL_YIELDS_NULL`·`ARITHABORT`가 켜지고 `NUMERIC_ROUNDABORT`가 꺼져 있어야 한다. JDBC 드라이버의 세션 기본값이 그렇다
  (호환성 수준 90 이상에서 `ANSI_WARNINGS`가 켜지면 `ARITHABORT`도 켜진 것으로 본다). 그래서 Chromite 쿼리 창에서 그대로 실행된다. 다른 도구에서
  실행하면 그 도구의 SET을 맞춰야 한다. 예: `sqlcmd`는 `-I` 없이 `QUOTED_IDENTIFIER`가 꺼져 있어 인덱스가 1934로 실패한다.
- **읽지 못한 인덱스는 한 줄 주석.** 인덱스 정의를 읽지 못하면 그 배치에 읽기 오류 한 줄 주석(부분 이름 `Index 이름`)을 쓰고 다음 인덱스를 쓴다.
  정의를 읽을 수 없는(암호화한) 뷰는 주석 한 줄만 나오므로 인덱스도 쓰지 않는다.
- **새로 고침.** 뷰를 새로 고치면 그 뷰의 인덱스도 다시 읽는다(테이블과 같다). 탐색기의 뷰 노드에는 전처럼 Indexes 폴더가 없다
  (`SQLServerView.getIndexes`는 비어 있다). 뷰의 인덱스는 스키마의 인덱스 캐시에서 읽는다.

## 인덱스된 뷰의 수정

`ALTER VIEW`는 인덱스된 뷰의 인덱스를 모두 지우고, 인덱스의 설명(확장 속성)도 함께 지운다. 뷰와 뷰 열의 설명은 남는다(SQL Server 2022에서 확인).
그 뷰를 `WITH (NOEXPAND)`로 읽는 뷰는 그 뒤 8171로 실패한다. 그래서 수정(Modify, Script as ▸ ALTER To)의 글(`SQLServerViewManager`)이 실행하기 전에
보이는 그대로 인덱스를 다시 만든다:

```
USE db
GO

ALTER VIEW s.v WITH SCHEMABINDING AS …
GO

-- ALTER VIEW drops the view's indexes: they are created again below
GO

CREATE UNIQUE CLUSTERED INDEX ucx ON s.v (  [a] ASC  ) WITH ( … ) ON [PRIMARY];
EXEC db.sys.sp_addextendedproperty 'MS_Description', N'…', 'schema', N's', 'view', N'v', 'index', N'ucx';
GO

CREATE NONCLUSTERED INDEX ix ON s.v (  [b] DESC  ) WITH ( … ) ON [fg];
GO
```

- **인덱스의 글은 뷰의 DDL과 같다.** `SQLServerView.getIndexActions`가 인덱스마다 한 동작을 만들고, 뷰의 DDL("인덱스된 뷰")과 수정 글이 함께 쓴다.
  인덱스 목록은 `SQLServerView.getViewIndexes`(스키마의 인덱스 캐시)이고 Schema Compare도 그것으로 뷰의 인덱스를 비교한다([schema-compare.md](schema-compare.md) "뷰의 인덱스").
  클러스터형 인덱스가 먼저이고, 인덱스의 설명은 늘 쓴다(`ALTER VIEW`가 함께 지우므로). 읽지 못한 인덱스는 그 자리에 읽기 오류 한 줄 주석이다.
  쿼리 창 글에서는 인덱스마다 한 배치다.
- **지금 서버의 인덱스.** 글을 만들 때 뷰의 인덱스를 서버에서 다시 읽는다. 목록을 읽은 뒤 다른 곳에서 더한 인덱스도 `ALTER VIEW`가 지우기 때문이다.
- **스키마 바인딩이 없는 새 정의.** 인덱스는 `WITH SCHEMABINDING` 뷰에만 둘 수 있다(1939). 관리자가 받은 정의의 머리(`VIEW`와 쿼리 앞 `AS` 사이,
  주석·따옴표 이름·문자열·열 목록 밖)에 `WITH … SCHEMABINDING`이 없으면 인덱스를 쓰지 않고, `ALTER VIEW` 앞에 경고 주석을 쓴다:
  `-- WARNING: the view's 3 indexes will be dropped: ALTER VIEW drops them, and without WITH SCHEMABINDING they can't be created again`.
  Swing의 수정 글은 서버의 지금 정의로 만들므로 인덱스된 뷰라면 늘 스키마 바인딩이다. 이 경고는 관리자에 고친 정의를 넘기는 길(SWT 소스 탭과 같은
  `objectDefinitionText` 속성 변경)에서 나온다. 쿼리 창에서 사용자가 `WITH SCHEMABINDING`을 지우고 실행하면 `ALTER VIEW` 뒤의 인덱스 배치가 1939로
  실패한다(글의 주석이 인덱스가 지워진다고 알린다).
- **인덱스가 없는 뷰의 수정 글은 전과 같다**(바이트 단위). 트랜잭션은 건드리지 않는다: 글은 쿼리 창이 다른 글처럼 실행한다.
- **일반 SQL Server 모델(jTDS)은 경고만 쓴다.** 그 모델의 인덱스는 JDBC 메타데이터(`getIndexInfo`, `sp_statistics`)로 읽어 포함 열·필터·파일 그룹·옵션이
  없으므로, 같은 방법으로 다시 만들면 다른 인덱스가 된다. 그래서 그 모델의 수정(`SQLServerGenericViewManager`)은 인덱스를 다시 만들지 않고, 뷰에 인덱스가
  있으면 `ALTER VIEW` 앞(`USE` 다음)에 경고 주석을 쓴다:
  `-- WARNING: the view's 3 indexes will be dropped: ALTER VIEW drops them, and they must be created again after it`.
  인덱스는 글을 만들 때 그 모델의 인덱스 목록(뷰의 인덱스 캐시를 비우고 다시 읽음)으로 센다. 읽지 못하면 그 자리에 읽기 오류 한 줄 주석(`Indexes`)이다.
  인덱스가 없는 뷰의 글은 전과 같다. Sybase(ASE)의 뷰에는 인덱스가 없어 읽지 않는다.

## 파티션

파티션된 테이블과 인덱스는 파일 그룹이 아니라 파티션 구성표(`sys.data_spaces.type` PS)에 놓인다. 그 DDL은 `CREATE TABLE`·`CREATE INDEX`처럼
구성표와 분할 열을 `ON`에 쓴다:

```
CREATE TABLE db.s.orders (
	id int NOT NULL,
	order_date date NOT NULL,
	customer int NOT NULL,
	CONSTRAINT pk_orders PRIMARY KEY (id,order_date),
	CONSTRAINT uq_orders_cust UNIQUE (customer,id) ON [PRIMARY]
) ON [ps]([order_date]);
 CREATE NONCLUSTERED INDEX ix_orders_customer ON db.s.orders (  [customer] ASC  ) … ON [ps]([order_date]) ;
```

- **분할 열.** `sys.index_columns.partition_ordinal` 1인 열이다. 테이블의 `ON`은 힙(인덱스 id 0)이나 클러스터형 인덱스(1)의 것을, 인덱스의
  `ON`은 그 인덱스의 것을 쓴다. 이름은 구성표와 열 모두 `QUOTENAME`으로 쓴다(`]`가 든 이름).
- **서버가 덧붙인 분할 열.** 분할 열이 키에 없는 파티션된 인덱스에는 서버가 그 열을 덧붙이고 `sys.index_columns`에 키 순서 0, 포함 열 아님으로 둔다.
  파티션된 힙에도 그 열 한 행이 있다. 이 열은 인덱스의 열이 아니므로 인덱스 목록(`IndexCache`)과 인덱스 정의의 키 열에서 뺀다. 전에는 그 열이
  첫 키 열로 보였고(Properties의 Column, Index columns 탭, 모델로 쓰는 `CREATE INDEX`), 파티션된 힙은 이름 없는 인덱스(`테이블_#DBOBJ`)로 보였다.
  columnstore 인덱스의 열은 포함 열이므로 그대로다(클러스터형 columnstore는 분할 열도 포함 열이다).
- **키.** `CREATE TABLE` 안의 키 선언은 `ON`이 없으면 테이블이 놓인 곳에 만들어진다. 그래서 테이블이나 키의 인덱스가 구성표에 있고 둘이 다른 곳에
  있을 때만 키의 `ON`을 쓴다. 분할 열이 키에 없는 고유 키는 구성표에 둘 수 없어(1908) 파일 그룹에 있고, `ON`이 없으면 1908로 실패한다.
  파일 그룹에만 있는 테이블과 키의 글은 전과 같다(`ON`을 쓰지 않는다).
- **파일 그룹의 테이블.** 테이블의 `ON [fg]`는 전처럼 쓰지 않는다. 실행한 DB의 기본 파일 그룹에 만들어진다. 인덱스 정의의 `ON [fg]`는 전과 같다.
- **읽지 못하면.** 놓인 곳을 읽지 못하면 테이블 DDL은 열을 읽지 못할 때처럼 오류로 멈춘다(`ColumnsReadException`). `ON`이 없는 글은 완전해
  보이지만 파티션되지 않은 테이블을 만든다.
- **Babelfish·Synapse.** 놓인 곳을 읽지 않고 쓰지 않는다.
- **Schema Compare.** 인덱스 정의를 비교하지 않고 열을 비교한다. 이제 분할 열이 빠져 같은 인덱스가 같게 보이고, 스크립트의 `CREATE INDEX`는 원본의
  정의(`ON [ps]([열])` 포함)를 쓴다. 놓인 곳의 차이는 비교하지 않는다.
- **Schema Compare의 새 테이블 (2026-12-20, 결함 614).** 같은 종류 DB에서 원본에만 있는 테이블은 대상 테이블 관리자가 새 테이블로 쓰고, 비교가 원본
  테이블을 관리자 옵션(`SQLTableManager.OPTION_STORAGE_SOURCE`)으로 넘긴다. 테이블 관리자는 그 원본이 놓인 곳을 `ON`에 쓴다: 파티션 구성표와 분할 열,
  또는 파일 그룹(기본 파일 그룹 `[PRIMARY]`도. 대상 DB의 기본 파일 그룹은 다를 수 있다). 파일 그룹의 테이블은 큰 값(max 형식, xml)이 다른 파일 그룹에
  있으면 `TEXTIMAGE_ON`도 쓴다(`SQLServerTable.getLobDataSpace`, `sys.tables.lob_data_space_id`). 파티션된 테이블의 큰 값은 구성표를 따르므로 쓰지 않는다.
  전에는 `ON`이 없어 파티션되지 않은 테이블이 기본 파일 그룹에 만들어지고, 파티션 정렬된 클러스터형 columnstore 인덱스가 35316("must be
  partition-aligned")으로 실패했으며, `ON` 없는 키·인덱스가 `[PRIMARY]`에 놓였다. 저장된 테이블의 DDL(DDL 탭, 스키마 DDL)은 그대로다(위 "파일 그룹의
  테이블"). 파티션 함수·구성표·파일 그룹은 만들지 않는다. 대상 DB에 없으면 서버가 그 이름으로 거부한다(1921,
  [schema-compare.md](schema-compare.md) "새 테이블이 놓이는 곳").

## 키의 클러스터형

기본 키와 고유 키는 같은 이름의 인덱스로 서버에 있고, 그 인덱스가 클러스터형인지는 선언이 정한다. 선언이 말하지 않으면 기본 키는 클러스터형,
고유 키는 비클러스터형이다(같은 `CREATE TABLE`에 `UNIQUE CLUSTERED`가 있으면 기본 키는 비클러스터형). 키 선언은 키의 인덱스가 이 기본과 다를 때만
그것을 쓴다:

```
CREATE TABLE db.s.cuq (
	id int NOT NULL,
	code nvarchar(20) NOT NULL,
	note nvarchar(40) NULL,
	CONSTRAINT pk_cuq PRIMARY KEY NONCLUSTERED (id),
	CONSTRAINT uq_cuq_code UNIQUE CLUSTERED (code DESC),
	CONSTRAINT uq_cuq_note UNIQUE (note,id)
);
```

- **왜.** 전에는 키 선언이 `CLUSTERED`·`NONCLUSTERED`를 쓰지 않았다. 비클러스터형 기본 키는 클러스터형으로 만들어져, 같은 테이블의 클러스터형 인덱스가
  1902("Cannot create more than one clustered index")로 실패했다(파티션과 관계없음). 클러스터형 고유 키는 비클러스터형으로, 클러스터형 인덱스가 없는
  테이블(힙)의 비클러스터형 기본 키는 클러스터형으로 오류 없이 다르게 만들어졌다.
- **기본과 같으면 쓰지 않는다.** 클러스터형 기본 키와 비클러스터형 고유 키만 있는 테이블의 글은 전과 바이트 단위로 같다. 늘 쓰면 모든 테이블의 글이
  바뀌고, 기본과 같은 키에는 쓸 것이 없다.
- **쓰는 곳.** 키의 형식 글(`getAddConstraintTypeClause`) 하나다. 그래서 `CREATE TABLE` 안의 선언(테이블·스키마 DDL, Generate SQL ▸ DDL, 여러 테이블),
  키 관리자의 `ALTER TABLE … ADD CONSTRAINT`, 테이블 형식의 키(`PRIMARY KEY NONCLUSTERED (id)`)가 같은 글을 쓴다. 파티션된 테이블의 키 `ON`("파티션")은
  그 뒤에 붙는다.
- **인덱스를 모르는 키.** 디자이너나 New로 새로 만든 키는 인덱스가 없어 서버의 기본을 따른다. 클러스터형 인덱스가 이미 있는 테이블에 더한 기본 키는
  서버가 비클러스터형으로 만든다. 저장한 뒤에는 읽은 인덱스대로 쓴다.
- **다시 만드는 키.** 테이블 디자이너의 PK 확인란은 저장된 기본 키를 지우고 새 열 목록으로 다시 만든다. 그 새 키는 옛 키를 키 관리자의 복사 원본으로
  받아(`SQLServerUniqueKeyManager.createDatabaseObject`) 옛 키의 인덱스를 든다. 그래서 선언이 옛 키의 클러스터형, 놓인 곳(위 "파티션"의 `ON`, 저장된 키와
  같은 조건), 남은 열의 방향(`DESC`, `SQLServerTableUniqueKey.addAttributeReference`)을 쓴다. 새로 더한 열은 오름차순이다. 디자이너의 Keys 표도
  저장 전부터 옛 키의 Clustered를 보인다. 전에는 빈 새 키로 만들어 서버의 기본을 따랐다: 힙의 비클러스터형 기본 키가 클러스터형이 되고,
  내림차순 열이 오름차순이 되고, 파티션된 테이블에서 다른 곳에 있던 기본 키는 `ON`이 없어 1908로 실패해 키 없이 남았다.
- **다시 만들어도 남지 않는 것.** 키 선언은 채우기 비율(`FILLFACTOR`) 같은 인덱스 옵션과, 파티션과 관계없는 파일 그룹(테이블과 다른 파일 그룹의 키)을
  쓰지 않는다(테이블 DDL과 같음). 그래서 다시 만든 키는 테이블의 파일 그룹에 서버의 기본 옵션으로 만들어진다.
- **클러스터형 인덱스의 자리.** 키가 아닌 인덱스는 전처럼 `CREATE TABLE` 다음의 `CREATE INDEX`로 같은 배치에 나온다. 키가 비클러스터형으로 만들어지므로
  클러스터형 인덱스가 그 뒤에, 다른 인덱스보다 먼저 만들어진다(아래 "인덱스의 순서").
- **Properties.** 키의 Properties와 테이블의 Unique Keys 목록에 Clustered(클러스터형)를 보인다. 인덱스를 모르는 키는 비어 있다.
- **메모리 최적화 테이블.** 해시 인덱스로 지키는 키는 `NONCLUSTERED HASH`와 버킷 수를 쓴다(아래 "메모리 최적화 테이블").

## 인덱스와 키의 옵션

2026-12-29 작업 1064. 26.5.1까지는 인덱스의 DDL이 옵션 가운데 채움 비율, 잠금, `IGNORE_DUP_KEY`, 통계 갱신만 썼고, 키와 테이블의 DDL은 옵션을 쓰지 않았다. 스키마 비교는 옵션이 달라도
같다고 했다. 고유 키에서 빠진 `IGNORE_DUP_KEY`가 가장 해롭다: 원본은 겹치는 행을 버리고 계속하는데, 만든 테이블은 그 행에서 넣기를 멈춘다.

`SQLServerIndexOptions`가 테이블의 인덱스와 힙의 옵션을 한 번에 읽는다. 스키마 비교나 스키마 DDL처럼 여러 테이블(10개 넘게)의 것을 물으면 스키마의 것을 한 번에
읽는다(`SQLServerSchema.readIndexOptions`): 테이블마다 물으면 테이블 150개의 비교가 11~24% 느려졌다. 서버의 기본과 다른 것만 가진다. 채움 비율 0과 100은 같은 뜻이라 기본으로 본다.

| 놓이는 곳 | 쓰는 것 |
|---|---|
| 인덱스 | 전부터 쓰던 옵션에 더해 `DATA_COMPRESSION`, `XML_COMPRESSION`(파티션마다 다르면 `ON PARTITIONS`), `OPTIMIZE_FOR_SEQUENTIAL_KEY`, `STATISTICS_INCREMENTAL`, `IGNORE_DUP_KEY = ON ( SUPPRESS_MESSAGES = ON )`, columnstore의 `COLUMNSTORE_ARCHIVE` |
| 꺼진 인덱스 | `CREATE` 뒤에 `ALTER INDEX … DISABLE`. 클러스터형이면 주석으로만 쓴다: 끄면 서버가 그 테이블의 다른 문장을 모두 거절한다 |
| 기본 키, 고유 키 | 기본과 다른 옵션이 있을 때만 `WITH (…)` |
| 클러스터형 인덱스가 없는 테이블 | `CREATE TABLE … WITH (DATA_COMPRESSION = …)`. 있으면 그 인덱스의 옵션이다 |

**스키마 비교**는 이 목록을 옵션의 차이로 알린다.

- 새 테이블, 새 인덱스, 새 키, 다시 만드는 인덱스에는 원본의 옵션을 쓴다.
- 옵션만 다른 인덱스는 지우지 않는다. `ALTER INDEX … SET`이 받는 것(`ALLOW_ROW_LOCKS`, `ALLOW_PAGE_LOCKS`, `STATISTICS_NORECOMPUTE`, `IGNORE_DUP_KEY`, `OPTIMIZE_FOR_SEQUENTIAL_KEY`)은
  그 문장으로 바꾼다.
- 나머지(압축, 채움 비율, 꺼진 상태)와 키, 테이블의 옵션은 주석으로만 알린다. 인덱스를 다시 만들어야 해서 큰 테이블을 오래 잠글 수 있고, 언제 할지는 사용자가 정한다.
- 대상 서버의 버전이 모르는 옵션은 빼고 만들며 주석으로 알린다(`DBPScriptObject.OPTION_DDL_TARGET`). 처음 받는 버전은 Microsoft 문서를 따랐다: `STATISTICS_INCREMENTAL` 2014,
  `OPTIMIZE_FOR_SEQUENTIAL_KEY` 2019, `XML_COMPRESSION` 2022. `SUPPRESS_MESSAGES`는 `CREATE INDEX` 문서에 없고 `sys.indexes`의 열이 2017부터라고 되어 있어 2017로 본다. Azure SQL
  Database는 모두 안다고 본다.
- 형식을 바꾸는 열의 인덱스를 지웠다가 다시 만들 때 이 옵션들은 더는 걸림돌이 아니다(schema-compare.md "인덱스가 있는 열 바꾸기"). 꺼진 고유 인덱스는 그대로 걸림돌이다: 겹치는 행이 있을 수
  있어 다시 만들지 못할 수 있다.

알려진 한계: 꺼진 키의 상태는 DDL에 쓰지 않는다. 비교는 차이로 알린다. 메모리 최적화 테이블에는 버킷 수와 columnstore의 압축 지연만 쓴다
(아래 "메모리 최적화 테이블"). Babelfish, Synapse에서는 옵션을 쓰지 않는다. 대상 서버가 모르는 옵션은 빼고 만든 뒤에도 비교에 차이로 나온다. 꺼진 비클러스터형 인덱스는 서버가
압축을 잊는다(`sys.partitions`에 행이 없고, 원본에서 다시 만들어도 압축이 없다). 그래서 DDL에도 없다. Azure SQL Managed Instance는 옛 버전 번호를 알려 주므로, 보통 드라이버로
연결한 대상이면 아는 옵션도 모르는 것으로 보고 뺄 수 있다(코드로만 확인함).

확인(SQL Server 2022): 압축(행, 페이지, 파티션마다 다름, columnstore, XML), 순차 키, `IGNORE_DUP_KEY`, 꺼진 인덱스가 있는 테이블을 DDL 탭의 글과 스키마 비교의 스크립트로 만들어 카탈로그의
옵션이 원본과 같고, 다시 비교하면 차이가 없었다. 키의 `IGNORE_DUP_KEY`는 서버가 `ALTER INDEX`로 바꾸기를 거절한다(1979). 옛 버전의 대상은 버전 값만 바꾸어 글을 확인했고 옛
서버에서 실행하지는 않았다.

## 메모리 최적화 테이블

2026-12-29 작업 1270. 26.5.1까지는 메모리 최적화 테이블의 DDL이 아무 말 없이 디스크에 놓는 보통 테이블을 만드는 글이었다. 행을 남기지 않는 `SCHEMA_ONLY` 테이블도 행을 남기는 테이블이 되었다.

```
CREATE TABLE db.dbo.t (
	id int NOT NULL,
	b int NOT NULL,
	CONSTRAINT pk_t PRIMARY KEY NONCLUSTERED HASH (id) WITH (BUCKET_COUNT = 1024),
	INDEX ix NONCLUSTERED (b DESC)
) WITH (MEMORY_OPTIMIZED = ON, DURABILITY = SCHEMA_ONLY);
```

- **인덱스는 `CREATE TABLE` 안에 쓴다.** 서버는 이런 테이블에 `CREATE INDEX`를 받지 않고, 인덱스나 키가 하나도 없는 테이블은 만들지 않는다. 있는 테이블에 더하는 글(인덱스의 DDL)은
  `ALTER TABLE … ADD INDEX …`이다.
- **버킷 수**는 `sys.hash_indexes`의 값이다. 서버가 2의 거듭제곱으로 올린 값이라 만들 때 적은 수와 다를 수 있다.
- **읽는 법.** 메모리에 있는지와 `DURABILITY`는 테이블 목록과 함께, 버킷 수는 인덱스 옵션과 함께 읽는다. 테이블마다 더 묻는 것은 없다. 서버에 그 열이 있는지는 시스템 버전 관리 열이 있는지 묻던 질의
  하나로 함께 묻고 연결마다 한 번이다(`SQLServerDataSource.getTableDetailColumns`). 없으면 전과 같은 DDL을 쓴다.
- **버킷 수를 읽지 못하면** DDL은 버킷 수 없이 쓰고, 빠진 것을 주석으로 알린다.
- **설명.** 서버는 메모리 최적화 테이블과 그 열, 인덱스에 설명을 받지 않는다. 키와 검사 제약 조건에는 받는다.
- **새로 만드는 테이블**(데이터 전송, 테이블 디자이너)은 보통 테이블이다.
- **테이블 디자이너로는 바꿀 수 없다.** 서버가 디자이너의 저장을 모두 거절한다(트랜잭션 안의 DDL, `CREATE INDEX`, 설명). 잃는 것은 없고, 바꾸려면 SQL로 한다.
- **스키마 비교**는 schema-compare.md "메모리 최적화 테이블".

확인(SQL Server 2022): 해시 키, 고유 해시 인덱스, 내림차순, columnstore, 외래 키, 검사 제약 조건, `SCHEMA_ONLY`, 시스템 버전 관리 테이블을 DDL로 다시 만들어 카탈로그가 원본과 같았고, 인덱스를 지우고
인덱스의 DDL로 다시 만들어도 같았다. 2014 전 버전, Azure SQL, Fabric, Babelfish, Synapse, jTDS 연결에서는 실행하지 않았다.

## 인덱스의 순서

테이블 DDL(DDL 탭, Generate SQL ▸ DDL, 여러 테이블, 스키마 DDL)은 키가 아닌 인덱스를 `CREATE TABLE` 다음에 `CREATE INDEX`로 하나씩 쓴다. 클러스터형
인덱스가 먼저이고, 나머지는 전처럼 이름 순이다. SSMS의 스크립트 생성도 클러스터형 인덱스를 먼저 쓴다:

```
CREATE TABLE db.dbo.t_order ( … );
 CREATE CLUSTERED INDEX zz_clustered ON db.dbo.t_order (  [b] DESC  , [id] ASC  ) WITH ( … ) ON [PRIMARY] ;
EXEC db.sys.sp_addextendedproperty 'MS_Description', N'…', 'schema', N'dbo', 'table', N't_order', 'index', N'zz_clustered';
 CREATE NONCLUSTERED INDEX ix_a ON db.dbo.t_order (  [a] ASC  ) WITH ( … ) ON [PRIMARY] ;
```

- **왜.** 전에는 인덱스가 모두 이름 순(인덱스 캐시의 순서)이라 이름이 앞서는 비클러스터형 인덱스가 먼저 나왔다. 그 인덱스는 힙에 만들어지고, 뒤의
  클러스터형 인덱스를 만들 때 서버가 다시 만든다(행 위치가 클러스터형 키로 바뀐다). 데이터가 있으면 느리다. 결과 개체는 순서와 관계없이 같다.
- **어디서 정하나.** 테이블 관리자의 하위 명령 순서(`SQLServerTableManager.getNestedOrderedCommands`)다. 공용 순서(열, 키, 검사 제약 조건, 외래 키,
  인덱스)를 그대로 두고 인덱스 가운데 클러스터형(`sys.indexes.type` 1, 5)만 첫 인덱스 자리로 옮긴다. 인덱스의 설명은 그 인덱스 바로 뒤에 그대로 따라간다.
  SQL Server 테이블에만 있는 메서드라 다른 DB의 테이블 DDL은 바이트 단위로 같다. 같은 명령 순서를 쓰는 테이블 디자이너의 새 테이블 저장 글도 같은
  순서를 따른다(코드로만 확인).
- **키.** 기본 키와 고유 키는 `CREATE TABLE` 안에 선언되므로 어떤 인덱스보다 먼저다. 키의 인덱스는 따로 쓰지 않는다(`isIncludeIndexInDDL`). 그래서
  클러스터형 키가 있는 테이블의 글은 전과 같고, 비클러스터형 기본 키와 다른 클러스터형 인덱스가 있는 테이블은 키, 클러스터형 인덱스, 나머지 순서다.
- **보조 XML 인덱스.** 보조 XML 인덱스(`USING XML INDEX 기본 FOR …`)는 그 테이블의 다른 인덱스 뒤로 옮긴다. 기본 XML 인덱스 위에 만들어지므로 이름이
  앞서도 기본 XML 인덱스보다 먼저 나오면 6333("Could not find PRIMARY XML index")으로 실패한다. 보조 인덱스끼리는 이름 순이다. 기본 XML 인덱스와 공간
  인덱스가 필요로 하는 클러스터형 기본 키는 `CREATE TABLE` 안에 있어 늘 먼저다.
- **인덱스된 뷰.** 뷰의 인덱스는 뷰의 DDL이 따로 쓰고 이미 클러스터형 인덱스가 먼저다(위 "인덱스된 뷰"). 바뀌지 않았다.
- **Schema Compare.** 스크립트도 테이블의 클러스터형 인덱스를 다른 인덱스보다 먼저, 보조 XML 인덱스를 다른 인덱스 뒤에 만들고, 보조 XML 인덱스를
  기본 XML 인덱스보다 먼저 지운다(모델 훅 `DBSTableIndex.getBaseIndex`, [schema-compare.md](schema-compare.md) "인덱스의 순서").
- **일반 SQL Server 모델.** 다른 드라이버 설정으로 연 SQL Server(jTDS)의 테이블 DDL도 클러스터형 인덱스를 먼저 쓰고, 클러스터형 인덱스에 `CLUSTERED`,
  비클러스터형 기본 키에 `NONCLUSTERED`를 쓴다([model-fixes.md](model-fixes.md) "일반 SQL Server 모델의 클러스터형 인덱스").

## XML·공간·columnstore 인덱스

인덱스 정의(`readIndexDefinition`, 인덱스 DDL 탭과 테이블·스키마 DDL, Schema Compare가 같은 DB 종류에서 쓰는 글)는 `sys.indexes.type`에 따라 그 종류의
문법으로 쓴다. 일반 인덱스(rowstore, 1·2)의 질의와 글은 바뀌지 않았다(바이트 단위로 같음).

```
 CREATE PRIMARY XML INDEX px_doc ON db.dbo.t_doc ( [doc] ) 
	 WITH ( PAD_INDEX = OFF , ALLOW_ROW_LOCKS = ON , ALLOW_PAGE_LOCKS = ON ) ;
 CREATE XML INDEX sx_path ON db.dbo.t_doc ( [doc] ) 
	 USING XML INDEX px_doc FOR PATH 
	 WITH ( PAD_INDEX = OFF , ALLOW_ROW_LOCKS = ON , ALLOW_PAGE_LOCKS = ON ) ;
 CREATE SPATIAL INDEX sp_shape ON db.dbo.t_doc ( [shape] ) 
	 USING GEOMETRY_GRID 
	 WITH ( BOUNDING_BOX = ( 0, 0, 500, 200 ) , GRIDS = ( LEVEL_1 = LOW, LEVEL_2 = MEDIUM, LEVEL_3 = HIGH, LEVEL_4 = MEDIUM ) , CELLS_PER_OBJECT = 32 , … ) 
	 ON [PRIMARY] ;
 CREATE NONCLUSTERED COLUMNSTORE INDEX ncci ON db.dbo.t ( [amount] , [flag] ) 
	 WHERE  ([flag]=(1))
	 WITH ( COMPRESSION_DELAY = 10 ) 
	 ON [fg] ;
 CREATE CLUSTERED COLUMNSTORE INDEX occi ON db.dbo.t_occi 
	 ORDER ( [b] , [a] ) 
	 WITH ( COMPRESSION_DELAY = 0 ) 
	 ON [PRIMARY] ;
```

- **왜.** 일반 인덱스의 정의 질의는 `sys.stats`·`sysindexes`와 내부 조인하고 키 열을 읽는다. XML·공간 인덱스는 그 행이 없어 정의가 비었고, 인덱스
  관리자가 모델로 `CREATE INDEX px_doc ON t (doc);`를 써서 실행하면 1977("Only XML Index can be created on XML column")로 실패했다. columnstore 인덱스는
  키 열이 없어(열이 모두 포함 열) 정의가 비었고, 모델 글에는 필터·옵션·놓인 곳이 없었다. 세 종류 모두 인덱스 DDL 탭이 비어 있었다. Schema Compare는
  정의가 없으면 표준 `CREATE INDEX 이름 ON 테이블 (열)`을 써서, columnstore 인덱스가 일반 비클러스터형 인덱스로 만들어지고 XML·공간 인덱스는 1977로 실패했다.
- **XML(3).** `sys.xml_indexes`에서 기본(`xml_index_type` 0)과 보조(1)를 가린다. 보조는 `using_xml_index_id`의 기본 인덱스 이름과 `secondary_type_desc`
  (VALUE·PATH·PROPERTY)로 `USING XML INDEX … FOR …`를 쓴다. XML 인덱스에는 열 방향과 `ON`이 없다(테이블의 클러스터형 인덱스를 따른다).
  선택적 XML 인덱스(2·3)는 쓰지 않고 정의를 읽을 수 없다는 오류가 된다(인덱스 관리자는 그 주석 한 줄을 쓴다).
- **공간(4).** `sys.spatial_index_tessellations`의 격자 방식(`USING GEOMETRY_GRID` 등), 경계 상자, 수준별 격자, 개체당 셀 수를 쓴다. 방식마다 받는 옵션이
  다르다: `GEOMETRY_GRID`는 경계 상자·격자·셀, `GEOMETRY_AUTO_GRID`는 경계 상자·셀, `GEOGRAPHY_GRID`는 격자·셀, `GEOGRAPHY_AUTO_GRID`는 셀만.
  `ON`은 파일 그룹일 때만 쓴다.
- **columnstore(5·6).** 비클러스터형은 열 목록(포함 열 순서), 필터(`WHERE`), 압축 지연(`COMPRESSION_DELAY`, 2016부터), `ON`(파일 그룹 또는 구성표와 분할 열,
  위 "파티션")을 쓴다. 클러스터형은 열 목록이 없고, 정렬 열(`ORDER`, `column_store_order_ordinal`, 2022부터)이 있으면 쓴다.
- **저장된 옵션만.** XML·공간 인덱스의 `WITH`에는 `PAD_INDEX`, 0이 아닌 `FILLFACTOR`, `ALLOW_ROW_LOCKS`, `ALLOW_PAGE_LOCKS`를 서버에 기록된 값으로 쓴다.
  만들 때만 쓰는 옵션(`SORT_IN_TEMPDB`, `ONLINE` 등)은 쓰지 않는다.
- **인덱스 목록.** 목록 질의(`IndexCache`)가 `sys.xml_indexes.using_xml_index_id`를 함께 읽어 보조 XML 인덱스를 안다(위 "인덱스의 순서").
  보조 XML 인덱스의 `getBaseIndex`(모델 훅)는 그 id의 기본 XML 인덱스를 돌려준다.
  Babelfish·Synapse에서는 읽지 않는다.
- **인덱스 수정.** 인덱스 관리자는 정의를 그대로 쓰므로 XML·공간·columnstore 인덱스를 지우고 다시 만드는 글도 이 문법이다.

## 이 순서로 풀리지 않는 것

- 이 스키마의 함수를 쓰는 열 기본값·검사 제약·계산 열: 테이블이 함수보다 앞에 온다.
- 이 스키마의 뷰·루틴을 가리키는 시노님을 읽는 뷰·함수: 서버는 의존을 시노님까지만 기록하므로(`sys.sql_expression_dependencies`), 그 뷰·함수가
  시노님의 대상보다 먼저 나올 수 있다(실행해 확인하지 않음).
- 암호화한(`WITH ENCRYPTION`) 루틴·트리거와 CLR 루틴은 정의를 읽을 수 없어, 그 DDL 탭처럼 정의를 읽을 수 없다는 주석 한 줄만 나오고 만들어지지 않는다.
- CLR 형식은 별칭 형식처럼 `CREATE TYPE … FROM`으로 나온다(형식 DDL 자체의 한계).
- 사용하지 않게 한(DISABLE) 트리거도 트리거 정의(`sys.sql_modules`)만 쓰므로 사용하는 상태로 만들어진다(실행해 확인하지 않음).
- 서버가 이름을 지은 기본값 제약 조건의 설명은 쓰지 않는다(위 "기본값 제약 조건의 이름").
- 파티션 함수와 파티션 구성표는 스키마가 아니라 데이터베이스의 개체라 스키마 DDL에 없다. 파티션된 테이블의 DDL은 그것들이 있는 DB에서만 실행된다.
- 선택적 XML 인덱스는 이 문법으로 쓰지 않는다(위 "XML·공간·columnstore 인덱스").

## CREATE를 ALTER로

SQL Server는 뷰·프로시저·함수·트리거의 정의(`sys.sql_modules.definition`)를 배치의 처음부터 기록하므로, 문장 앞의 주석도 정의의 일부다.
수정(Modify, Script as ▸ ALTER To: 전용 모델의 `SQLServerViewManager`·`SQLServerProcedureManager`·`SQLServerTableTriggerManager`, 일반 SQL Server
모델의 `SQLServerGenericViewManager`·`SQLServerGenericTriggerManager`)과 Schema Compare의 뷰 바꾸기(`SQLServerView`의 `OPTION_OBJECT_ALTER`)는 그 정의의
`CREATE`를 `ALTER`(또는 `CREATE OR ALTER`)로 바꾼 글을 쓴다.

- **문장의 낱말만 바꾼다.** `findCreateKeyword`가 글의 처음부터 공백과 주석(방언의 주석 표시: `/* */`, `--`, Sybase는 `//`도)을 한 번 지나 처음 나오는
  낱말을 찾고, 그것이 `CREATE`(대소문자 무관)일 때만 그 자리를 바꾼다. 앞의 주석은 바이트 그대로 남는다. 주석 안의 `CREATE`, `created` 같은 낱말은 바꾸지
  않는다. 문장의 첫 낱말만 보므로 문자열과 따옴표 이름은 지날 일이 없다.
- **블록 주석은 겹칠 수 있다.** T-SQL은 `/* … /* … */ … */`를 한 주석으로 본다(SQL Server 2022에서 확인). 바깥 주석이 닫힐 때까지 지난다.
- **정규식을 쓰지 않는다.** 긴 주석에서 되돌아가며 찾지 않도록 한 번 지나는 스캐너로 찾는다.
- **이미 `CREATE OR ALTER`면 그대로 둔다.** `CREATE`와 `OR`, `ALTER` 사이에 주석이 있어도 같다. SQL Server 2022는 `CREATE OR ALTER`로 만든 모듈을
  `CREATE   VIEW`처럼 `OR ALTER` 자리를 공백으로 바꿔 기록하므로, 서버에서 읽은 정의는 보통 `CREATE`로 시작한다.
- **Sybase.** 일반 모델의 Sybase 뷰 수정은 같은 방법으로 `create`를 `create or replace`로 바꾸고, 이미 `create or replace`면 그대로 둔다.
- 문장이 `CREATE`로 시작하지 않는 정의(예: 앞에 `SET` 문장이 있는 글)는 전처럼 바꾸지 않는다.

## upstream 대비 변경점

upstream의 SQL Server 스키마 DDL은 `CREATE SCHEMA`(모든 DB에 있는 스키마에도)와 테이블·뷰를 배치 구분 없이 썼고, 뷰는 고른 순서였다.
형식·시퀀스·시노님·루틴·트리거·소유자는 쓰지 않았다. 시퀀스는 형식을 읽지 않았다. 시퀀스와 시노님은 스크립트 개체가 아니어서 DDL이 없었다.
upstream의 테이블 DDL은 설명을 딸린 개체 옵션에서만 썼고, 뷰·루틴·스키마 DDL은 설명을 쓰지 않았다. 트리거·매개 변수·형식·인덱스·키·
외래 키·검사 제약 조건·시노님·기본값 제약 조건의 설명은 읽지도 않았고, 테이블 DDL은 기본값 제약 조건의 이름을 쓰지 않았다. upstream의 뷰 DDL과 스키마
DDL에는 인덱스된 뷰의 인덱스가 없었고, 인덱스 정의는 `sys.tables`와 이어 읽어 뷰의 인덱스 DDL이 비어 있었다. upstream의 뷰 수정은 `ALTER VIEW`만
써서, 인덱스된 뷰의 인덱스와 그 설명을 알리지 않고 잃었다. upstream의 인덱스 정의는
`sys.filegroups`와 내부 조인해 파티션 구성표에 둔 인덱스의 정의가 비어 있었고, 테이블 DDL은 `ON`을 쓰지 않아 파티션된 테이블이 파티션되지 않은 테이블로
만들어졌다. 인덱스 목록은 서버가 덧붙인 분할 열을 인덱스의 열로 읽었다. upstream의 키 선언은 `CLUSTERED`·`NONCLUSTERED`를 쓰지 않았다.
upstream의 XML·공간·columnstore 인덱스는 정의가 비어, 모델의 `CREATE INDEX` 글로 나왔다.
upstream의 `CREATE`→`ALTER` 바꾸기는 정의 전체에서 처음 나오는 `CREATE`(대소문자 그대로)를 바꿔, 문장 앞 주석에 그 낱말이 있으면 주석이 바뀌고
문장은 `CREATE` 그대로였다. 소문자 `create or alter`는 `ALTER or alter`가 되었다.

## 변경 이력

- 2026-12-20 스키마 DDL이 스키마의 모든 개체를 씀: 소유자(`AUTHORIZATION`), 별칭·테이블 형식, 시퀀스(형식을 읽음), 시노님, 테이블, 뷰와 루틴
  (`sys.sql_expression_dependencies` 의존 순서), 트리거. 개체마다 `GO`로 배치를 나눔, 읽지 못한 개체는 한 줄 주석(결함 552).
  [table-list-ddl.md](table-list-ddl.md)의 "SQL Server 스키마 DDL" 단락(결함 527·533·536·539)을 이 문서로 옮김
- 2026-12-20 뷰·루틴의 의존을 읽지 못하면 뷰·루틴 앞에 읽기 오류 한 줄 주석(`Dependencies`)을 씀. 전에는 로그만 남겼다(결함 552 리뷰)
- 2026-12-20 시퀀스·시노님을 스크립트 개체로 함: DDL 탭, Generate SQL ▸ DDL, Schema Compare의 DDL 창·스크립트가 그 DDL을 씀. 스키마 DDL은
  그 DDL을 불러 같은 글을 씀. 시퀀스의 형식을 Properties에 보임(결함 560)
- 2026-12-20 "DDL의 이름과 실행하는 DB": 시퀀스의 DDL 이름을 `스키마.이름`으로(따로 둔 `getSchemaQualifiedName`을 지움), 형식 지우기에 `USE` 쌍(결함 565).
  확인: SQL Server 2022, 연결 기본 DB `master`, 개체는 다른 DB. 시퀀스 Properties(증가·캐시·순환·최솟값·최댓값·시작 값), 시퀀스·시노님·별칭 형식·
  테이블 형식 지우기, New Sequence 틀 실행, 같은 DB·다른 DB 대상의 Schema Compare 스크립트 실행 뒤 다시 비교 "No differences", 다시 연결한 뒤
  형식 지우기·Properties. 고치기 전 형식 지우기는 218로 실패했다. 회귀 테스트는 실행하지 않았다
- 2026-12-20 시퀀스의 설명을 확장 속성 `MS_Description`에서 읽음(`SequenceCache`). 생성자가 설명을 자기에게 대입해 Properties의 Description이
  늘 비어 있었다. 형식 글과 `CREATE SEQUENCE` 글을 정적 메서드로 옮겨 일반 SQL Server 모델의 시퀀스와 함께 씀(글은 같다)(결함 569).
  확인: SQL Server 2022, 설명이 있는 시퀀스는 Properties에 그 설명이 보이고 없는 시퀀스는 비어 있음, DDL 탭(`USE`·`GO`, 형식·시작 값·캐시)과 Delete 미리 보기(`USE` 쌍)의 모양은 결함 565 때와 같음.
  회귀 테스트는 실행하지 않았다
- 2026-12-20 "설명": 주석을 쓰는 DDL이 테이블·열·뷰·뷰 열·프로시저·함수·시퀀스·스키마의 설명(`MS_Description`)을 씀. 전에는 테이블 설명만 Full DDL에서
  썼다. Full DDL과 함께 켜면 확장 속성 묶음에서 `MS_Description`을 빼 두 번 쓰지 않음. 설명 문장을 `SQLServerUtils`의 한 메서드로 모음(결함 574).
  확인: SQL Server 2022, 연결 기본 DB `master`, 개체는 다른 DB. 따옴표·한글 설명과 따옴표 이름의 테이블, 설명 없는 개체. DDL 탭, View DDL,
  Generate SQL ▸ DDL(Comments 켜고 끔 × Full DDL 켜고 끔), 스키마 DDL, Agent의 DDL 도구, 새로 고친 뒤·다시 연결한 뒤. 스키마 DDL 글을 빈 DB에서
  실행해 오류 0, 설명이 원본과 같음(Full DDL을 켜면 다른 확장 속성까지 같음). 뷰·프로시저 수정 글과 테이블 디자이너의 설명 저장 글은 전과 같음.
  회귀 테스트는 실행하지 않았다
- 2026-12-20 "시퀀스·시노님의 DDL"의 Agent DDL 도구 줄을 고치고 "이 순서로 풀리지 않는 것"에서 그 한계를 뺌: 결함 564부터 도구가 Object Explorer의
  폴더에서 시퀀스·시노님을 찾는다(결함 579, 문서만)
- 2026-12-20 "설명": 트리거(테이블·뷰·데이터베이스), 루틴의 매개 변수, 사용자 정의 형식(별칭·테이블 형식과 그 열), 인덱스, 기본 키·고유 키,
  외래 키, 검사 제약 조건, 시노님의 설명을 목록과 함께 읽어 Properties에 보이고, 주석을 쓰는 DDL에 씀(결함 580). 설명 문장의 수준을
  `SQLServerUtils.getLevelCommentStatement`로 모음. 정의 뒤 같은 배치에 붙일 때 정의에 `;`가 없으면 붙임(별칭 형식·인덱스).
  확인: SQL Server 2022, 연결 기본 DB `master`, 개체는 다른 DB. 한글·따옴표 설명과 따옴표 이름의 인덱스·외래 키, 설명 없는 개체. Properties와
  목록 탭의 Description, DDL 탭, View DDL, Generate SQL ▸ DDL(Comments 켜고 끔 × Full DDL 켜고 끔), 여러 테이블, 스키마 DDL, Agent의 DDL 도구,
  새로 고친 뒤·다시 연결한 뒤. 스키마 DDL 글(데이터베이스 트리거 DDL을 더한 글 포함)과 외래 키를 따로 쓰는 테이블 DDL 글을 빈 DB에서 실행해
  오류 0, 설명이 원본과 같음. 주석을 끈 글에는 설명이 없음. 트리거·프로시저의 수정 글은 전과 같음. 회귀 테스트는 실행하지 않았다
- 2026-12-20 뷰 앞의 이름 주석을 쓰지 않음: "순서" 6을 고치고 "이 순서로 풀리지 않는 것"에서 그 한계를 뺌(작업 586,
  [swing-explorer-object-actions.md](swing-explorer-object-actions.md) "이름 줄을 쓰지 않는 서버")
- 2026-12-20 "설명": 기본값 제약 조건의 설명을 열 목록과 함께 읽고, 저장된 테이블의 DDL이 이름을 가진 기본값 제약 조건을 `CONSTRAINT 이름
  DEFAULT …`로 써서 그 설명을 키 설명 앞에 씀. 키가 만든 인덱스의 설명(class 7)을 키의 설명 다음에 씀(그 인덱스는 테이블 DDL에 따로 없다).
  `SQLServerDatabaseTrigger`의 클래스 Javadoc 이름을 고침(결함 589). 뷰의 열·계산 열의 설명은 이미 읽고 씀을 확인.
  확인: SQL Server 2022, 연결 기본 DB `master`. 이름을 가진 기본값(설명 있음·없음, 따옴표 이름), 서버가 지은 이름의 기본값(설명 있음·없음),
  키 설명과 인덱스 설명이 둘 다·하나만 있는 기본 키·고유 키, 필터가 있는 고유 인덱스, 계산 열, 인덱싱된 뷰. DDL 탭, View DDL,
  Generate SQL ▸ DDL(Comments 켜고 끔 × Full DDL 켜고 끔), 여러 테이블, 스키마 DDL, 인덱스 DDL 탭, 새로 고친 뒤·다시 연결한 뒤. 스키마 DDL 글을
  빈 DB에서 실행해 오류 0, 확장 속성이 원본과 같음(다른 것은 인덱싱된 뷰의 인덱스 설명과 서버가 지은 이름의 기본값 설명 둘). 주석을 끈 글에는
  설명이 없음. 회귀 테스트는 실행하지 않았다
- 2026-12-20 "설명": 일반 SQL Server 모델도 트리거·시노님·시퀀스·루틴·매개 변수·인덱스·키·외래 키·기본값 제약 조건의 설명을 읽고 DDL에 씀,
  사용자가 이름을 붙인 기본값을 `CONSTRAINT 이름 DEFAULT …`로 씀(결함 588, [model-fixes.md](model-fixes.md) "일반 SQL Server 모델의 설명")
- 2026-12-20 테이블마다 배치를 나눔("순서" 5): 테이블 목록의 공용 경로가 개체 사이에 `GO`를 씀. 스키마 여럿의 Generate SQL ▸ DDL도 스키마 사이에 `GO`,
  글 뒤에 `;` 없음("글 끝에 `GO`가 없다", "이 순서로 풀리지 않는 것"에서 그 한계를 뺌)(작업 590, [table-list-ddl.md](table-list-ddl.md) "배치 구분자")
- 2026-12-20 "인덱스된 뷰": 뷰의 DDL 원본이 뷰 다음에 그 인덱스를 인덱스마다 한 배치로 씀(클러스터형 먼저, 주석을 쓰면 인덱스 설명 포함). 인덱스 정의를
  `sys.objects`와 이어 읽음(뷰의 인덱스 정의가 비어 있었다). 뷰를 새로 고치면 그 인덱스도 다시 읽음. 수정(Modify)의 글은 그대로(작업 593).
  확인: SQL Server 2022, 고유 클러스터형·비클러스터형(다른 파일 그룹, `'`·`]`가 든 이름) 인덱스와 설명이 있는 인덱스된 뷰, `NOEXPAND`로 읽는 뷰.
  전에는 스키마 DDL을 빈 DB에서 실행하면 8171(`NOEXPAND` 힌트가 잘못됨)로 실패했고 인덱스 4개와 그 설명이 없었다. 이제 스키마 DDL(s593, dbo)과
  여러 개체의 Generate SQL ▸ DDL을 빈 DB에서 실행하면 오류 0, `sys.indexes`·`sys.extended_properties`·`sys.sql_modules`가 원본과 같다(차이 0).
  주석을 끈 Generate SQL은 인덱스만, Schema Compare가 읽는 정의와 `OPTION_SKIP_INDEXES`는 뷰만. 수정의 글은 고치기 전과 같다. 회귀 테스트는 실행하지 않았다
- 2026-12-20 "인덱스된 뷰의 수정": 수정(Modify, Script as ▸ ALTER To)의 `ALTER VIEW` 뒤에 뷰의 인덱스를 뷰 DDL과 같은 글로 인덱스마다 한 배치로
  다시 만들고(클러스터형 먼저, 설명 포함, 그렇다고 알리는 주석), 새 정의가 스키마 바인딩이 아니면 인덱스 대신 `ALTER VIEW` 앞에 경고 주석을 씀. 인덱스는
  글을 만들 때 서버에서 다시 읽음. 인덱스마다의 글을 `SQLServerView.getIndexActions`로 모음(결함 596).
  확인: SQL Server 2022, 연결 기본 DB `master`, 고유 클러스터형·비클러스터형(다른 파일 그룹, `'`·`]`가 든 이름) 인덱스와 설명이 있는 인덱스된 뷰,
  `NOEXPAND`로 읽는 뷰. 고치기 전에는 수정 글을 실행하면 경고 없이 인덱스 3개와 인덱스 설명 2개가 사라지고 `NOEXPAND` 뷰가 8171로 실패했다.
  이제 수정 글을 실행한 뒤 `sys.indexes`·`sys.extended_properties`·`sys.sql_modules`가 원본과 같고(차이 0) `NOEXPAND` 뷰가 읽힌다. 고친 정의에서
  `WITH SCHEMABINDING`을 빼면 경고 주석이 나오고 `CREATE INDEX`가 없다(실행 오류 0). 주석 안의 `WITH SCHEMABINDING`은 바인딩으로 보지 않고,
  `WITH VIEW_METADATA, SCHEMABINDING`은 바인딩으로 본다. 목록을 읽은 뒤 다른 연결에서 더한 인덱스도 글에 들어가고, 다시 연결한 뒤에도 같다.
  인덱스가 없는 뷰의 수정 글(창·클립보드)은 고치기 전과 바이트 단위로 같다. 회귀 테스트는 실행하지 않았다
- 2026-12-20 "파티션": 파티션 구성표에 둔 인덱스의 정의를 읽음(`sys.filegroups`와의 내부 조인을 뺌), 그 `ON`은 구성표와 분할 열
  (`sys.index_columns.partition_ordinal`). 파티션된 테이블의 DDL이 `ON [구성표]([열])`을, 테이블과 다른 곳의 키가 자기 `ON`을 씀. 서버가 덧붙인
  분할 열을 인덱스의 열에서 뺌(작업 597). 확인: SQL Server 2022, 날짜·정수 파티션 함수와 구성표(`]`가 든 이름), 클러스터형 기본 키로 파티션된 테이블
  (정렬된 비클러스터형·내림차순 인덱스, 파일 그룹의 고유 인덱스·고유 키), 파티션된 힙, 분할 열이 키에 없는 클러스터형 인덱스, columnstore(비클러스터형·
  클러스터형), 구성표에 둔 인덱스된 뷰, 파티션되지 않은 테이블. 전에는 스키마 DDL을 빈 DB(함수·구성표만 있음)에서 실행하면 오류 0이지만 모든 테이블이
  파일 그룹에 만들어지고 이름 없는 인덱스가 생기고 키 열이 달라 `sys.indexes`·`sys.index_columns`·`sys.partitions`가 86줄 달랐다. 이제 스키마 DDL과
  여러 테이블의 Generate SQL ▸ DDL을 실행하면 차이 0. 인덱스 DDL 탭이 채워지고, Schema Compare가 같은 스키마를 같다고 보고 지운 인덱스의
  스크립트가 `ON [구성표]([열])`을 씀. 새로 고친 뒤·다시 연결한 뒤 같음. 파티션되지 않은 테이블의 DDL 글은 바이트 단위로 전과 같다.
  회귀 테스트는 실행하지 않았다
- 2026-12-20 "인덱스된 뷰": 뷰가 `OPTION_SKIP_INDEXES`를 받는다고 알림(`SQLServerView.supportsObjectDefinitionOption`). Schema Compare 스크립트가 바꾸거나
  새로 만드는 인덱스된 뷰를 DDL 원본으로 써서 원본의 인덱스가 뷰 뒤에 온다(결함 599, [schema-compare.md](schema-compare.md) "인덱스된 뷰")
- 2026-12-20 "키의 클러스터형": 키의 인덱스가 기본과 다르면 `PRIMARY KEY NONCLUSTERED`, `UNIQUE CLUSTERED`로 씀. 키 Properties에 Clustered를 보임
  (결함 600). 확인: SQL Server 2022, 비클러스터형 기본 키와 다른 클러스터형 인덱스, 클러스터형 고유 키와 비클러스터형 기본 키, 힙의 비클러스터형 기본 키,
  클러스터형 기본 키만 있는 테이블, 파티션된 테이블 둘(클러스터형 기본 키, 비클러스터형 기본 키와 구성표의 클러스터형 인덱스), 테이블 형식.
  전에는 스키마 DDL과 여러 테이블의 Generate SQL ▸ DDL을 빈 DB에서 실행하면 1902로 멈췄다. 이제 둘 다 오류 0, `sys.indexes`·`sys.index_columns`·
  `sys.key_constraints`·`sys.partitions`가 원본과 같다(차이 0, 여러 테이블은 고르지 않은 테이블 형식만 없음). 클러스터형 기본 키만 있는 테이블과 파티션된
  테이블의 DDL 글은 바이트 단위로 전과 같다. 다시 연결한 뒤·새로 고친 뒤 같음. 디자이너가 클러스터형 인덱스가 있는 테이블에 더한 기본 키는 서버가
  비클러스터형으로 만들고, 저장 뒤 DDL이 `NONCLUSTERED`를 씀. Schema Compare는 같은 스키마를 같다고 보지만, 키 스크립트는 고치지 않았다(위
  "이 순서로 풀리지 않는 것"). 회귀 테스트는 실행하지 않았다
- 2026-12-20 뷰가 `OPTION_OBJECT_ALTER`를 받는다고 알리고 그 옵션이면 수정과 같은 `ALTER VIEW` 글(`changeCreateToAlterDDL`)을 줌. Schema Compare가 바뀐 뷰를
  지우지 않고 그 글로 바꿔 트리거·권한·설명이 남는다(결함 601, [schema-compare.md](schema-compare.md) "뷰 바꾸기")
- 2026-12-20 "CREATE를 ALTER로": 수정(Modify)·Script as ▸ ALTER To·Schema Compare의 뷰 바꾸기가 정의 앞 주석이 아니라 문장의 `CREATE`를
  바꿈(`findCreateKeyword`, 결함 602). 전에는 주석에 `CREATE`가 있는 뷰·프로시저·함수·트리거의 글이 주석만 바뀌거나(`/* ALTER helper …`,
  `-- ALTERd by …`) 아무것도 바뀌지 않아(주석의 `CREATED`를 첫 낱말로 읽음) 2714(이미 있음)로 실패했다. Sybase 뷰의 `create or replace`도 같은 방법.
  확인: SQL Server 2022, 전용 모델(뷰·프로시저·함수·트리거)과 일반 모델(뷰·트리거), 앞에 블록 주석(겹친 주석 포함)과 `--` 주석이 있는 개체와 주석 없는
  개체. 수정 글을 F5로 실행해 오류 0, `sys.sql_modules`의 주석은 바이트 그대로 남음. 주석 없는 개체의 수정 글은 전과 바이트 단위로 같다. Schema Compare
  스크립트도 오류 0. 다시 연결한 뒤·새로 고친 뒤 같음. Sybase는 서버가 없어 확인하지 않았다. 회귀 테스트는 실행하지 않았다
- 2026-12-20 "인덱스된 뷰의 수정": 일반 SQL Server 모델(jTDS)의 뷰 수정(Modify, Script as ▸ ALTER To)이 뷰에 인덱스가 있으면 `ALTER VIEW` 앞에
  몇 개가 지워지고 다시 만들어야 한다는 경고 주석을 씀(인덱스는 다시 만들지 않음, 사용자 결정). 인덱스는 그 모델의 인덱스 목록(`sp_statistics`)을 글을
  만들 때 다시 읽어 셈(결함 605). 확인: SQL Server 2022, Microsoft JDBC 드라이버에 jTDS 항목의 매개변수를 넣은 일반 공급자 항목, 연결 기본 DB `master`,
  개체는 다른 DB. 인덱스 3개(고유 클러스터형·비클러스터형 둘, `'`·`]`가 든 이름)와 1개인 인덱스된 뷰, 인덱스 없는 일반 뷰와 스키마 바인딩 뷰.
  고치기 전에는 수정 글에 아무 말이 없었고 실행하면 인덱스 3개가 사라졌다. 이제 Modify 창과 ALTER To 글에 경고가 있고(3개·1개), 목록을 읽은 뒤 다른
  연결에서 더한 인덱스도 세며, 다시 연결한 뒤·새로 고친 뒤에도 같다. 경고가 든 글은 오류 없이 실행된다. 인덱스가 없는 두 뷰의 Modify·ALTER To 글은
  고치기 전과 바이트 단위로 같다. 회귀 테스트는 실행하지 않았다
- 2026-12-20 작업 606: `SQLServerView.getViewIndexes`(모델 `DBSView.getViewIndexes`의 구현)가 뷰의 인덱스를 알려 Schema Compare가 인덱스된 뷰의 인덱스를
  비교한다([schema-compare.md](schema-compare.md) "뷰의 인덱스"). `getIndexActions`도 그 목록을 써 DDL·수정 글은 같다. `getIndexes`는 그대로 `null`
- 2026-12-20 "키의 클러스터형"의 "다시 만드는 키": 디자이너의 PK 확인란이 저장된 기본 키를 다시 만들 때 옛 키를 복사 원본으로 넘기고, 새 키가 옛 키의
  인덱스를 들어 클러스터형·놓인 곳·열 방향을 씀(결함 609). 확인: SQL Server 2022, 힙의 비클러스터형 기본 키, 다른 클러스터형 인덱스가 있는 비클러스터형
  기본 키(채우기 비율 80), 클러스터형 고유 키와 비클러스터형 기본 키, 내림차순 열의 클러스터형 기본 키, 파티션된 테이블에서 `PRIMARY`에 있는 비클러스터형
  기본 키. 열을 더하고 빼고 저장한 뒤 `sys.indexes`·`sys.index_columns`에서 클러스터형·방향·놓인 곳이 옛 키와 같다. 고치기 전에는 힙의 키가 클러스터형이
  되고 `DESC`가 사라지고 파티션된 테이블은 1908로 실패해 키 없이 남았다. 기본 키가 없는 테이블에 더한 새 키는 전과 같이 서버의 기본(클러스터형).
  채우기 비율은 고치기 전후 모두 남지 않는다. 다시 연결한 뒤 같음. 회귀 테스트는 실행하지 않았다
- 2026-12-20 "인덱스의 순서": SQL Server 테이블 DDL이 클러스터형 인덱스를 다른 `CREATE INDEX`보다 먼저 씀(`SQLServerTableManager.getNestedOrderedCommands`),
  나머지는 이름 순. "이 순서로 풀리지 않는 것"에서 그 한계를 뺌. Schema Compare 스크립트도 같은 순서(결함 610). 확인: SQL Server 2022, 연결 기본 DB `master`.
  이름이 앞서는 비클러스터형 인덱스와 클러스터형 인덱스(설명 있음), 비클러스터형 기본 키와 클러스터형 인덱스, 클러스터형 고유 인덱스, 클러스터형 고유 키,
  클러스터형 기본 키만 있는 테이블. 고치기 전에는 DDL 탭, Generate SQL ▸ DDL(여러 테이블), 스키마 DDL에서 비클러스터형 인덱스가 먼저였다. 이제 클러스터형
  인덱스가 먼저이고(설명은 그 뒤), 글은 줄의 순서만 다르다. 클러스터형 키·기본 키의 테이블 글과 PostgreSQL·MariaDB 테이블 DDL은 바이트 단위로 같다.
  Generate SQL ▸ DDL과 스키마 DDL 글을 빈 DB에서 실행해 오류 0, `sys.indexes`(열·포함 열·필터·놓인 곳·설명)가 원본과 같다(차이 0). 다시 연결한 뒤·새로
  고친 뒤 같음. 인덱스된 뷰의 DDL은 전처럼 클러스터형 인덱스가 먼저. 회귀 테스트는 실행하지 않았다
- 2026-12-20 "XML·공간·columnstore 인덱스": XML·공간·columnstore 인덱스의 정의를 그 종류의 문법으로 카탈로그(`sys.xml_indexes`,
  `sys.spatial_index_tessellations`, `sys.indexes`)에서 씀. 보조 XML 인덱스는 테이블 DDL의 맨 뒤(결함 611). 고치기 전에는 XML·공간 인덱스가
  `CREATE INDEX px_doc ON … (doc);`로 나와 스키마 DDL 실행이 1977로 멈췄고, columnstore 인덱스는 필터·옵션·놓인 곳이 없었고, 세 종류의 인덱스 DDL 탭이
  비어 있었다. Schema Compare는 columnstore 인덱스를 일반 비클러스터형 인덱스로 만들었다. 확인: SQL Server 2022. 기본 XML(채우기 비율 포함)과 그 앞 이름의
  보조 VALUE·PATH·PROPERTY, 네 격자 방식의 공간 인덱스(파일 그룹 포함), 필터·압축 지연·파일 그룹의 비클러스터형 columnstore, 클러스터형 columnstore
  (파일 그룹, 파티션 구성표, 정렬 열), 일반 인덱스. 일반 인덱스의 글은 바이트 단위로 같다. 스키마 DDL과 Generate SQL ▸ DDL 글을 빈 DB에서 실행해 오류 0,
  카탈로그(종류, 열, 필터, 놓인 곳, XML·공간 설정, 옵션, 설명)가 원본과 같다. 다른 것은 일반 인덱스의 채우기 비율 0이 100으로 쓰이는 것뿐(전과 같음).
  Schema Compare: 스크립트의 문법이 맞고, 보조 XML 인덱스의 테이블과 파티션된 테이블을 빼면 실행 오류 0, 카탈로그가 같다. 두 테이블은 위 한계대로
  6333·35316으로 실패한다. 다시 연결한 뒤·새로 고친 뒤 같음. 회귀 테스트는 실행하지 않았다
- 2026-12-20 "인덱스의 순서": 일반 SQL Server 모델(jTDS)의 테이블 DDL도 클러스터형 인덱스를 먼저 쓰고 `CLUSTERED`·`NONCLUSTERED`를 씀(결함 612,
  [model-fixes.md](model-fixes.md) "일반 SQL Server 모델의 클러스터형 인덱스")
- 2026-12-20 "이 순서로 풀리지 않는 것"에서 Schema Compare 키 스크립트의 한계를 뺌: Schema Compare가 같은 종류 DB에서 키를 이 드라이버의 키 선언
  (`CLUSTERED`/`NONCLUSTERED`, `DESC`, `ON`)으로 쓰고 키의 클러스터형과 열 방향을 비교한다(결함 613, [schema-compare.md](schema-compare.md) "키의 클러스터형")
- 2026-12-20 "이 순서로 풀리지 않는 것"에서 Schema Compare의 두 한계를 뺌: 같은 종류 DB의 새 테이블을 원본이 놓인 곳(파티션 구성표와 분할 열, 파일 그룹,
  `TEXTIMAGE_ON`)에 쓰고(`SQLServerTableManager.appendTableModifiers`, `SQLServerTable.getLobDataSpace`, 위 "파티션"), 보조 XML 인덱스가 기본 XML
  인덱스를 알려 비교 스크립트가 그 뒤에 만들고 그 앞에 지운다(`SQLServerTableIndex.getBaseIndex`) (결함 614, [schema-compare.md](schema-compare.md)
  "새 테이블이 놓이는 곳", "인덱스의 순서")
- 2026-12-29 작업 1212(`chromite/task-1212-encrypted-columns`): `ENCRYPTED`와 `FILESTREAM`을 읽고 쓰고 비교함(위 "암호화한 열"). 회귀 테스트는 실행하지 않았다.
  영향받을 수 있는 기능: SQL Server의 DDL 탭, 스키마 비교, 데이터 전송의 새 테이블, 속성에서 열 바꾸기.
- 2026-12-29 작업 1212(`chromite/task-1212-temporal-tables`): 시스템 버전 관리 테이블을 DDL과 새 테이블에 쓰고 비교함(위 "시스템 버전 관리 테이블"). 회귀 테스트는 실행하지 않았다.
  영향받을 수 있는 기능: SQL Server의 테이블 목록 읽기, DDL 탭, 스키마 DDL, 스키마 비교.
- 2026-12-29 작업 1076(`chromite/task-1076-column-attributes`): 열의 `MASKED`, `SPARSE`, `ROWGUIDCOL`, `COLUMN_SET`, XML 스키마 컬렉션을 테이블 DDL과 새 열에 씀(위 "열의 성질"). 회귀 테스트는 실행하지 않았다.
  영향받을 수 있는 기능: SQL Server의 DDL 탭, 스키마 비교, 데이터 전송의 새 테이블, 속성에서 열 바꾸기.
- 2026-12-29 작업 1064(`chromite/task-1064-index-options`): 인덱스, 키, 테이블의 옵션을 DDL에 쓰고 비교함(위 "인덱스와 키의 옵션"). 회귀 테스트는 실행하지 않았다.
  영향받을 수 있는 기능: SQL Server의 DDL 탭, 스키마 DDL, 스키마 비교, 테이블 디자이너에서 키 바꾸기.
- 2026-12-29 작업 1270(`chromite/task-1270-memory-tables`): 메모리 최적화 테이블의 DDL을 메모리 최적화 테이블로 씀(위 "메모리 최적화 테이블"). 회귀 테스트는 실행하지 않았다.
  영향받을 수 있는 기능: SQL Server의 테이블 목록 읽기, DDL 탭, 스키마 DDL, 인덱스 옵션 읽기, 스키마 비교.
- 2026-12-30 작업 1368(`chromite/task-1368-hidden-defaults`): 로그인이 볼 수 없는 기본값과 계산 열의 식을 DDL에서 말없이 빼지 않음(위 "열의 성질"). 회귀 테스트는 실행하지 않았다.
  영향받을 수 있는 기능: SQL Server의 DDL 탭, 스키마 비교, 속성에서 열 바꾸기.
