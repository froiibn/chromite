# Swing 개체 정의 편집 (Modify, Script as ALTER, New View/Procedure/Function)

## 목적

SSMS를 매일 쓰는 사용자가 가장 먼저 찾는 기능인 **Modify**(저장 프로시저·함수·뷰·트리거를 고치기)를 Swing 프런트엔드에 넣는다.
Object Explorer에서 개체를 오른쪽 클릭해 **Modify**를 고르면 그 개체의 정의가 **실행할 수 있는 변경 스크립트**(SQL Server `ALTER …`,
PostgreSQL·Oracle `CREATE OR REPLACE …`, MySQL/MariaDB `DROP … IF EXISTS` + `CREATE …`)로 새 쿼리 창에 열린다.
고친 뒤 F5로 실행하면 DB에 적용되고 Object Explorer의 그 개체를 다시 읽는다.
뷰·프로시저·함수 폴더의 **New View… / New Procedure… / New Function…**은 방언에 맞는 CREATE 템플릿을 같은 방식으로 연다.

SWT 버전에서는 개체 편집기의 소스 탭(`SQLSourceViewer` 계열)에서 고치고 Ctrl+S로 저장한다. Swing에서는 SSMS처럼 스크립트를 쿼리 창에서
실행하는 흐름으로 바꾸되, 스크립트를 만드는 부분은 SWT 저장과 같은 모델 API를 쓴다.

## 화면

| 위치 | 항목 | 대상 |
|---|---|---|
| Object Explorer 오른쪽 클릭 | **Modify** | 저장된 프로시저·함수·뷰(PostgreSQL 구체화된 뷰 포함)·트리거·패키지(Oracle, MariaDB) 중 드라이버가 정의를 고칠 수 있는 것 |
| Object Explorer 오른쪽 클릭 | Script as ▸ **ALTER To** ▸ New Query Editor Window / Clipboard | Modify와 같음. New Query Editor Window는 Modify와 같은 창을 연다 |
| Object Explorer 오른쪽 클릭 | **New View…** | 뷰 폴더(PostgreSQL 구체화된 뷰 폴더 제외) |
| Object Explorer 오른쪽 클릭 | **New Procedure…** / **New Function…** | 스키마·DB 아래 루틴 폴더. 프로시저와 함수를 한 목록에 두는 드라이버(SQL Server·PostgreSQL·MySQL)는 둘 다, Oracle과 Altibase 계열은 Procedures 폴더에 New Procedure…, Functions 폴더에 New Function… |

- 메뉴 순서는 SSMS처럼 New Table… 아래에 New View… / New Procedure… / New Function…, Design 아래에 Modify, Script as 안에서 CREATE To 다음에 ALTER To다.
  다른 탐색기 메뉴 항목처럼 늘 보이고 맞지 않는 노드에서는 꺼진다.
- 열리는 창은 보통 쿼리 창(`SQLQueryN.sql - 연결`)이다. 만든 직후에는 고침 표시가 없고, 고치면 `*`가 붙으며, 닫을 때·끝낼 때 저장 확인과
  File > Save / Save As가 다른 쿼리 창과 같다(SSMS의 Modify 창도 보통 쿼리 창이다).
- 실행(F5)이 끝날 때마다(오류·취소 포함) Modify 창은 그 개체 노드를, New 창은 그 폴더 노드를 DB에서 다시 읽는다.
  만든 개체가 트리에 나타나고, 고친 개체의 DDL 보기·Script as가 새 정의를 쓴다.
- 화면 문구는 `SourceEditMessages`(영어 기본, `_ko` 한국어)다. 메뉴: 수정, ALTER 대상, 새 뷰, 새 프로시저, 새 함수, 진행 제목 ALTER로 스크립팅.

## 구조

| 클래스 | 역할 |
|---|---|
| `SourceScripts` (새) | UI 없는 부분. Modify 대상 판단, ALTER 스크립트 만들기, 실행 문맥의 DB/스키마 맞추기, 템플릿 만들기, 실행 뒤 노드 다시 읽기 |
| `SourceEditCommands` (새) | 메뉴 동작(Modify, ALTER To, New View/Procedure/Function)과 켜고 끄기. 진행 대화상자에서 스크립트를 만들고 메인 창에 창을 열어 달라고 한다 |
| `internal.SourceEditMessages` (새) | 화면 문구 묶음(`.properties`, `_ko.properties`) |
| `ObjectExplorerPanel` (연결 지점) | `SourceEditCommands`를 만들어 오른쪽 클릭 메뉴와 Script as 메뉴에 넣고 선택이 바뀌면 `update`. `QueryWindows.openSourceScript` 추가 |
| `MainFrame` (연결 지점) | `openSourceScript`: 새 쿼리 창에 스크립트를 넣고 실행 끝 알림에 노드 다시 읽기를 건다 |
| `SqlEditorPanel` (연결 지점) | `setExecutionFinishedListener`: 실행이 끝날 때(EDT) 부르는 알림 하나 |

- 새 번들 의존은 없다. `ext.mssql`·`ext.postgresql`·`ext.mysql`·`ext.oracle`은 이미 `Require-Bundle`에 있다(고급 연결 설정). SWT·JFace 번들은 쓰지 않는다.

## SWT에서 옮긴 것 (근거)

### ALTER 스크립트 = SWT 소스 탭의 저장

SWT 소스 탭은 고친 글을 속성 `objectDefinitionText`로 객체 편집기의 명령 묶음에 넣고, 저장할 때 드라이버의 객체 관리자가 실행 동작을 만든다.

| 단계 | SWT 위치 | Swing (`SourceScripts.generateAlter`) |
|---|---|---|
| 보여 줄 정의 읽기 | `SQLSourceViewer.getSourceText`(ui.editors.sql, 95행)·`getSourceOptions`(108행): `getObjectDefinitionText(monitor, {OPTION_DDL_SOURCE: true})` | 같은 호출에 새로 읽기(`OPTION_REFRESH`, DDL 생성기와 같음)를 더한다. 관리자가 문장을 만들 때 쓰는 본문이 이때 서버에서 읽힌다. 모델이 처음 읽어 둔 글은 그 뒤 테이블·스키마 이름이 바뀌면 옛 이름을 담는다([postgresql-ddl-after-rename.md](postgresql-ddl-after-rename.md)) |
| 고친 글을 명령으로 | `SQLServerSourceViewEditor.setSourceText`(ext.mssql.ui, 49행), `PostgreSourceViewEditor`(ext.postgresql.ui, 99행), `MySQLSourceViewEditor`(ext.mysql.ui, 42행), `OracleSourceDeclarationEditor`(ext.oracle.ui, 50–53행): `setPropertyValue(monitor, "objectDefinitionText", text)` → `PropertySourceEditable.setPropertyValue`(model, 92–127행)가 `makePropertyHandler`로 `DBECommandProperty`를 만든다 | `DBECommandProperty(object, editor.makePropertyHandler(object, property), source, source)`를 바로 명령 묶음(`AbstractCommandContext`)에 넣는다. `setPropertyValue`는 값이 같으면 명령을 만들지 않아(`updatePropertyValue` 202–204행) 쓸 수 없고, 객체에 값을 쓰지도 않는다 |
| 실행 동작 | `EntityEditor.showChanges`/`saveCommandContext`(ui.navigator): `getFinalCommands` → `validateCommand` → `getPersistActions(OPTION_OBJECT_SAVE)` → `SQLObjectEditor.ObjectChangeCommand.getPersistActions`(model, 401–406행) → 드라이버의 `addObjectModifyActions` | 같은 순서. 명령 묶음은 저장하지 않고 버린다 |
| 스크립트 글 | `SQLUtils.generateScript`(model, 1119행) | 같은 규칙(빈 동작 건너뛰기, 주석, 구분자)에 쿼리 창 실행용 구분자 규칙을 더함(아래) |

속성 설명자는 클래스의 `@Property` 주석에서 `DBConstants.PARAM_OBJECT_DEFINITION_TEXT`(`objectDefinitionText`, 편집 가능)를 찾는다
(`ObjectAttributeDescriptor.extractAnnotations`, 클래스마다 한 번). 이 속성과 객체 편집기(`DBEObjectEditor`)가 있고 `canEditObject`가 참인
프로시저·뷰·트리거·패키지만 Modify를 켠다. 그래서 드라이버를 이름으로 나누지 않는다.

### 방언별 결과 (드라이버 관리자가 정함)

| DB | 만드는 동작 (SWT 관리자) | 스크립트 모양 |
|---|---|---|
| SQL Server | `SQLServerProcedureManager.createOrReplaceProcedureQuery`(111행), `SQLServerViewManager.createOrReplaceViewQuery`, `SQLServerTableTriggerManager.createOrReplaceTriggerQuery`(71행): `SQLServerUtils.changeCreateToAlterDDL` | `USE <db>` / `GO` / `ALTER PROCEDURE·FUNCTION·VIEW·TRIGGER …` / `GO` |
| PostgreSQL | `PostgreProcedureManager.createOrReplaceProcedureQuery`(116행, `pg_get_functiondef`), `PostgreViewManager.createOrReplaceViewQuery`(140행), `PostgreTriggerManager.createOrReplaceTriggerQuery`, `PostgreEventTriggerManager.createOrReplaceTriggerQuery` | `CREATE OR REPLACE FUNCTION·PROCEDURE·VIEW …;`, 트리거는 아래 "PostgreSQL 트리거·이벤트 트리거" |
| MySQL/MariaDB | `MySQLProcedureManager.createOrReplaceProcedureQuery`(101행), `MySQLViewManager.createOrReplaceViewQuery` | `DROP PROCEDURE·FUNCTION IF EXISTS …;` + `DELIMITER $$` / `CREATE DEFINER=… BEGIN … END$$` / `DELIMITER ;`, 뷰는 `SHOW CREATE VIEW`의 `CREATE OR REPLACE … VIEW …;` |
| Oracle | `OracleProcedureManager.createOrReplaceProcedureQuery`(96행), `OraclePackageManager`(헤더 + 본문), `OracleViewManager`, `OracleUtils.addSchemaChangeActions`(464행) | `ALTER SESSION SET CURRENT_SCHEMA=<스키마>;` + `CREATE OR REPLACE …` |

### 쿼리 창에서 실행할 수 있게 한 것

- **구분자:** 배치 구분자가 있는 방언(SQL Server `GO`, `SQLDialect.getBatchDelimiters`)은 동작마다 `GO` 줄을 둔다. 쿼리 창은 `GO` 사이를 한 배치로 보내고
  ([swing-frontend.md](swing-frontend.md) "GO 배치"), `CREATE/ALTER PROCEDURE`는 배치의 첫 문장이어야 하기 때문이다(`generateScript`의 `;`로는 실패한다).
  그 밖의 방언은 `generateScript`처럼 기본 구분자(`;`)를 붙이고, 복합 동작(관리자가 `complex`로 표시한 루틴 본문)은 구분자를 바꾸는 방언(MySQL)에서
  `DELIMITER $$` … `$$` / `DELIMITER ;` 사이에 둔다. MySQL 방언에는 `BEGIN … END` 블록이 없어(`MySQLDialect.getBlockBoundStrings`가 null, 312행)
  쿼리 창의 구문 분석기가 본문 안의 `;`에서 문장을 나누기 때문이다(처음에 `DELIMITER` 없이 만들었다가 MariaDB에서 `CREATE PROCEDURE`가 1064 오류로
  잘려 보내지는 것을 확인하고 바꿨다). 2026-11-25부터 MySQL 방언이 저장 프로그램 본문을 한 문장으로 두어(`MySQLDialect.makeDialectSkipTokenPredicatesImpl`,
  [swing-query-commands.md](swing-query-commands.md) "저장 루틴 DDL 글을 그대로 실행") 쿼리 창에는 `DELIMITER`가 없어도 되지만, 클립보드로 mysql 클라이언트
  등에 붙여도 실행되도록 그대로 둔다. 쿼리 창은 `DELIMITER` 줄을 처리한다(실행 엔진의 구문 분석기가 구분자를 바꿈). `generateScript`와 달리
  `DELIMITER $$` 뒤의 빈 `$$` 문장은 넣지 않고, 줄 끝은 편집기와 같은 LF다. 주석으로 끝나는 문장(서버가 주석과 함께 둔 정의)은 `;`·`$$`를 주석
  안에 쓰지 않는다: 주석 앞이 이미 구분자로 끝나면 붙이지 않고, 아니면 주석 다음 줄에 둔다(`SQLUtils.getStatementEnd`,
  [table-ddl-read-errors.md](table-ddl-read-errors.md) "끝의 구분자").
- **DB/스키마 맞추기:** 2026-11-29부터 스크립트를 만들기 전에 주 문맥을 옮기지 않는다(아래 "창이 도는 DB/스키마"). 그래서 주 문맥의 기본 DB/스키마가
  개체의 것과 다르면 관리자가 DB·스키마 전환 문장(`USE`, `ALTER SESSION`)을 앞에 넣고 끝에 되돌리는 문장을 붙인다. 쿼리 창 글은 되돌리는 문장을 뺀다
  (`OPTION_SKIP_DEFAULTS_RESTORE`). 창의 기본 DB/스키마 콤보와 상태 줄은 개체의 DB/스키마를 보인다(SSMS에서 Modify 창이 `USE`로 그 DB에 있는 것과 같음).
- **SQL Server `USE`:** SSMS의 Modify처럼 맨 앞에 `USE <db>` 배치를 늘 넣는다(문장은 `SQLServerObjectManager.addDatabaseSwitchAction1`과 같다).
  창을 연 뒤 기본 DB를 바꿔도 개체의 DB에서 실행되게 하기 위해서다. 다른 방언은 관리자의 문장이 스키마(MySQL은 DB)까지 붙인 이름을 쓴다.
  개체의 DB로 가는 문장은 이 맨 앞 배치가 맡는다(`SourceScripts.renderScript`): 관리자가 같은 `USE <db>`를 넣었으면 글로 옮길 때 뺀다. 관리자의 문장은
  탐색기의 삭제·이름 바꾸기·새 개체처럼 주 문맥에서 바로 실행하는 길에 필요하므로 관리자에 둔다. 빼는 것은 다른 `USE`(클립보드 글 끝의 기본 DB로 돌아가기)가
  나오기 전까지다. 2026-11-29부터 12-05까지는 주 문맥의 기본 DB(보통 `master`)가 개체의 DB와 다르면 Modify·ALTER 대상(창·클립보드) 글이
  `USE <db>` / `GO`를 두 번, Schema Compare 글은 맨 앞과 개체마다 한 번 더 가졌다(앱 변경 #229). 실행 결과는 같았다.
- **Oracle 형식 머리의 CREATE OR REPLACE (앱 변경 #256):** `OracleDataTypeManager`가 형식 머리에 `CREATE OR REPLACE`를 붙일 때
  `OracleUtils.insertCreateReplace`를 쓴다(이미 있으면 그대로). 읽은 선언(`OracleDataType.getObjectDefinitionText`, `getSource(…, insertCreateReplace=true)`)은
  이미 `CREATE OR REPLACE TYPE …`이라 전에는 `CREATE OR REPLACE CREATE OR REPLACE TYPE …`가 되었다. 지금 화면에서는 이 길에 닿지 않는다:
  Modify는 프로시저·뷰·트리거·패키지만(`appliesModify`), 새 형식은 틀(`generateNew`), 이름만 만들기는 형식을 빼고, 속성 창은 숨은 정의 속성을 보이지 않으며,
  Schema Compare는 형식을 비교하지 않는다. 다른 Oracle 관리자(프로시저·패키지·뷰·트리거·구체화된 뷰)는 읽은 정의를 그대로 쓰거나 `CREATE`가 없을 때만 붙여 같은 겹침이 없다.
- **Oracle 테이블 트리거의 CREATE OR REPLACE (앱 변경 265):** `OracleTableTriggerManager`는 글이 공백·주석 뒤에 `CREATE`로 시작하지 않을 때 붙인다.
  전에는 글 어디에든 `CREATE `가 있으면 붙이지 않아, 이름이 한글로 시작해 `insertCreateReplace`가 붙이지 못한 트리거의 본문에 `CREATE `(주석 등)가 있으면
  수정 글이 `TRIGGER …`로 시작해 ORA-00900이었다([model-fixes.md](model-fixes.md) "코드에서 본 작은 결함 세 가지").
- **Oracle 원본 글의 이름 (앱 변경 283):** 읽은 정의(ALL_SOURCE, `PROCEDURE 이름 …`)에 `CREATE OR REPLACE`를 붙이는 `OracleUtils.insertCreateReplace`는 이름을
  Oracle 규칙대로 알아본다(`OracleUtils.SOURCE_IDENTIFIER`). 2026-12-06 전에는 ASCII만 알아봐 이름이 한글로 시작하는 프로시저·함수·패키지의 Modify 글에
  `CREATE OR REPLACE`가 없어 F5가 ORA-00900이었고, 스크립트를 만들 때 본문 주석·중첩 루틴의 이름으로 탐색기의 개체 이름이 바뀌었다
  ([model-fixes.md](model-fixes.md) "Oracle 원본 글의 이름 (앱 변경 283)").
- **Oracle 뷰의 Modify와 주석 (결함 604):** Oracle의 `CREATE OR REPLACE VIEW`는 권한을 두지만 뷰의 `INSTEAD OF` 트리거와 뷰·열 주석을 지운다(23.26에서 확인).
  Modify 글은 뷰의 DDL 글을 문장으로 나눈 것이라 그것을 다시 쓴다: `CREATE OR REPLACE FORCE … VIEW` 다음에 뷰의 트리거(`CREATE OR REPLACE TRIGGER`,
  `ALTER TRIGGER … ENABLE`), DDL 형식이 FULL이면 권한, COMPACT가 아니면 `COMMENT ON TABLE/COLUMN`. 글에 `COMMENT ON` 문장이 없으면(형식 COMPACT, 문장 하나뿐인
  글) `OracleViewManager`가 모델의 뷰·열 주석을 글 뒤에 더하고, 있으면 더하지 않아 주석을 두 번 쓰지 않는다. 뷰 주석 값의 따옴표는 겹쳐 쓴다(`'mc''s'`).
  `DBMS_METADATA`가 거절해 `ALL_VIEWS`로 만든 정의(다른 스키마의 뷰, `SELECT_CATALOG_ROLE` 없음)에는 트리거가 없어, 그런 뷰의 Modify 글은 트리거를 다시
  만들지 않는다(그 계정은 트리거의 정의도 읽지 못한다).

### PostgreSQL 트리거·이벤트 트리거

수정 글을 실행해도 트리거, 그 설명, 발동 상태(`tgenabled`·`evtenabled`: `O` 기본, `D` 사용 안 함, `R` 복제, `A` 항상)를 잃지 않게 만든다.
`CREATE [EVENT] TRIGGER`는 늘 기본 상태로 만들고, 지운 트리거의 설명은 함께 지워지기 때문이다.

| 개체 | 글 |
|---|---|
| 트리거, 서버 14 이상, 제약 트리거 아님 | `CREATE OR REPLACE TRIGGER …;` + 설명이 있으면 `COMMENT ON TRIGGER … IS '…';` + 기본 상태가 아니면 `ALTER TABLE … DISABLE TRIGGER …;`(`ENABLE REPLICA`·`ENABLE ALWAYS`) |
| 제약 트리거, 서버 14 미만 | `DO $chr$` 블록 한 문장: `BEGIN` / `DROP TRIGGER IF EXISTS …;` + `CREATE [CONSTRAINT] TRIGGER …;` + 같은 설명·상태 문장 / `END` / `$chr$;` |
| 이벤트 트리거 | `DO $chr$` 블록 한 문장: `BEGIN` / `DROP EVENT TRIGGER IF EXISTS …;` + `CREATE EVENT TRIGGER …;` + 설명이 있으면 `COMMENT ON EVENT TRIGGER … IS '…';` + 기본 상태가 아니면 `ALTER EVENT TRIGGER … DISABLE;`(`ENABLE REPLICA`·`ENABLE ALWAYS`) / `END` / `$chr$;` |

- **`CREATE OR REPLACE TRIGGER`(PostgreSQL 14):** 서버는 같은 이름의 트리거를 제자리에서 바꾼다. OID와 설명이 남고, 글에 오류가 있으면 문장이 실패해도
  옛 트리거가 그대로다. 그래서 고친 글이 실패해도 트리거를 잃지 않고, 쿼리 창의 DROP 확인도 뜨지 않는다. 발동 상태는 서버가 기본으로 되돌리므로
  (PostgreSQL 17에서 확인) 상태 문장은 이 길에도 붙인다. 설명은 남지만 글이 그 트리거의 모습을 다 보이도록 붙인다.
- **고르는 법:** 서버 버전(`isServerVersionAtLeast(14, 0)`, 계열 서버는 바탕이 된 PostgreSQL 버전을 알림)과 정의 글이다. `pg_get_triggerdef`는 제약 트리거를
  `CREATE CONSTRAINT TRIGGER`로 쓰고 제약 트리거는 `OR REPLACE`가 없어(서버 오류 "is a constraint trigger") 글이 `CREATE TRIGGER`로 시작할 때만 바꾼다.
  서식기가 바꾼 낱말의 대소문자는 따른다(`create or replace trigger`).
- **설명·상태는 서버의 지금 값:** 수정은 정의를 새로 읽기(`OPTION_REFRESH`)로 읽는다. 그때 트리거는 `pg_get_triggerdef`와 함께 `tgenabled`·설명을, 이벤트 트리거는
  `evtenabled`·설명을 다시 읽는다. 목록을 읽은 뒤 다른 세션이 상태나 설명을 바꿨어도 수정 글이 옛 값으로 되돌리지 않는다.
- **DDL 탭:** 같은 정의를 쓴다. 기본 상태가 아니면 DDL 탭, SQL 생성 ▸ DDL, 테이블 DDL의 트리거 글 끝에 상태 문장이 붙는다(`OPTION_DDL_SOURCE`, 설명은 전처럼
  `OPTION_INCLUDE_COMMENTS`). 정의 본문(`body`)은 `CREATE` 문장 하나로 남고, 수정 글은 관리자가 본문에 설명·상태를 붙여 만든다. 스키마 비교는 옵션 없이
  읽으므로 비교 글은 바뀌지 않는다.
- **다른 곳에서 지우거나 다시 만든 트리거(결함 503):** 정의와 상태·설명은 모델이 둔 OID로 읽는다. 그 OID가 서버에 없으면 DDL 탭은 "서버에 … 개체가
  없습니다. 새로 고치십시오(…)"를 보이고 수정·ALTER 대상은 스크립트를 만들지 않고 같은 오류 창을 띄운다. 전에는 DDL 탭이 `null;`이었고 수정 글은
  `DROP TRIGGER IF EXISTS`만 담아 실행하면 다시 만든 트리거를 지웠다([postgresql-ddl-after-rename.md](postgresql-ddl-after-rename.md)
  "다른 곳에서 지우거나 다시 만든 개체").
- **지우고 다시 만드는 길은 `DO` 블록 하나(결함 499, 사용자 결정 2026-12-19):** 제약 트리거, 14 미만 서버의 트리거, 이벤트 트리거는 지우는 문장, 만드는 문장,
  설명·상태 문장을 PL/pgSQL 익명 블록 하나(`DO $chr$ BEGIN … END $chr$`)에 넣는다(`PostgreTriggerManager.makeAtomicAction`). 서버는 문장 하나를 모두 하거나
  하나도 하지 않으므로, 고친 `CREATE`나 뒤의 설명·상태 문장이 실패하면 `DROP`도 되돌아가 트리거가 고치기 전 그대로 남는다. 문장을 따로 실행하던 때는
  자동 커밋에서 `DROP`만 실행되어 트리거가 없어졌다.
  - 트랜잭션: 블록은 트랜잭션을 열거나 끝내지 않는다(PL/pgSQL `BEGIN`은 블록의 시작이다). 자동 커밋 세션에서는 한 문장으로 커밋되고, 수동 커밋 세션에서는
    열린 트랜잭션의 한 문장이며 커밋·롤백은 사용자가 한다. 실패하면 다른 실패한 문장처럼 그 트랜잭션은 오류 상태가 된다. 스크립트에 `BEGIN` … `COMMIT`을
    넣지 않은 까닭은 그 `COMMIT`이 수동 커밋 세션의 열린 트랜잭션을 묻지 않고 커밋하기 때문이다(트랜잭션 안전 규칙).
  - 따옴표 꼬리표: `$chr$`. 블록 안의 문장에 그 글이 있으면 `$chr1$`, `$chr2$`…처럼 어느 문장에도 없는 것을 쓴다. 문장 글은 고치지 않고(들여쓰지도 않음:
    여러 줄 문자열 값이 바뀌지 않게) 끝에 `;`만 붙인다.
  - 보이는 글: 쿼리 창과 ALTER 대상 글은 실행하는 블록 그대로다. 블록은 한 문장이라 쿼리 창의 DROP 확인은 뜨지 않는다(`DROP`만 실행되고 남는 일이 없다).
    읽기 전용 연결에서는 쿼리 창이 `DO` 블록을 서버로 보내고(`SQLReadOnlyCheck`, 결정 2026-12-02) 서버가 읽기 전용 트랜잭션(`readOnlyMode=always`)이라
    거절한다. DDL 탭·SQL 생성 ▸ DDL·테이블 DDL은 정의(`CREATE`와 설명·상태 문장)라 블록이 아니다. 스키마 비교는 지우기와 만들기를 스크립트의 다른 단계에 두어
    이 길을 쓰지 않는다.

### 템플릿 (New View/Procedure/Function)

SWT의 "새 개체"는 객체를 모델에 먼저 만들고(`DBEObjectMaker.createNewObject`) 구성 대화상자(`ext.*.ui/config`의 `*ProcedureConfigurator`)로 이름을 받아
편집기를 연다. 그러면 저장하기 전에도 탐색기에 새 노드가 생긴다. Swing에서는 SSMS처럼 실행할 수 있는 CREATE 문만 열고, 실행한 뒤 폴더를 다시 읽어
DB에 생긴 개체를 보여 준다. 본문은 모델·SWT 구성기에 있는 기본 본문을 따랐다.

| DB | 뷰 | 프로시저 | 함수 | 근거 |
|---|---|---|---|---|
| SQL Server | `CREATE VIEW dbo.NewView AS SELECT 1 AS Column1` | `CREATE PROCEDURE … @Param1 int = 0 AS BEGIN SET NOCOUNT ON; … END` | 스칼라 함수 `RETURNS int … RETURN @Param1` | SSMS 템플릿 구성(문구는 새로 씀), 앞에 `USE <db>` / `GO`, 끝에 `GO` |
| PostgreSQL | `CREATE OR REPLACE VIEW … AS SELECT 1 AS column1;` | `CREATE OR REPLACE PROCEDURE …(param1 integer) LANGUAGE plpgsql AS $procedure$ … $procedure$;` | `… RETURNS integer LANGUAGE plpgsql AS $function$ … $function$;` | `PostgreProcedureConfigurator`(ext.postgresql.ui, 74–81행) |
| MySQL/MariaDB | `CREATE VIEW … AS SELECT 1 AS column1;` | `DELIMITER $$` / `CREATE PROCEDURE …(IN param1 INT) BEGIN … END$$` / `DELIMITER ;` | `… RETURNS INT DETERMINISTIC BEGIN RETURN param1; END$$`(같은 `DELIMITER` 줄) | `MySQLProcedure.getDeclaration`(ext.mysql, 119–130행, 새 객체 본문) |
| Oracle | `CREATE OR REPLACE VIEW … AS SELECT 1 AS COLUMN1 FROM DUAL;` | `CREATE OR REPLACE PROCEDURE …(P_PARAM1 IN NUMBER) IS BEGIN NULL; END NEW_PROCEDURE;` | `… RETURN NUMBER IS BEGIN RETURN P_PARAM1; END NEW_FUNCTION;` | `OracleProcedureConfigurator`(ext.oracle.ui, 53–59행) |

- 이름은 폴더에 없는 기본 이름이다(`NewView`, `NewView1`, …; PostgreSQL·MySQL은 `new_view`, Oracle은 `NEW_VIEW`). 스키마(MySQL은 DB)를 붙여 쓰고,
  따옴표는 방언이 필요할 때만 붙인다(`DBUtils.getQuotedIdentifier`).
- 폴더 구분: 자식 클래스가 `DBSView`이면 뷰(PostgreSQL 구체화된 뷰 제외), `DBSProcedure`이면 루틴 폴더다. 루틴 폴더는 탐색기 정의(`plugin.xml`)의
  항목 속성 이름(`DBXTreeItem.getPropertyName`)으로 나눈다: `proceduresOnly`는 프로시저만, `functionsOnly`(또는 `function`을 포함하고 `procedure`가 없는 이름)는
  함수만, 그 밖(`procedures`)은 둘 다. Oracle 패키지 아래의 프로시저·함수 폴더(부모가 스키마·DB가 아님)는 제외한다.
- 템플릿이 있는 방언은 데이터 소스 클래스(`SQLServerDataSource`, `PostgreDataSource`, `MySQLDataSource`, `OracleDataSource`)로 고른다.
  그 밖의 드라이버는 New 항목이 꺼진다(Modify는 드라이버와 상관없이 위 조건으로 켠다).

### MariaDB 패키지

MariaDB의 패키지(`CREATE PACKAGE` / `CREATE PACKAGE BODY`)는 Oracle 모드(`sql_mode=ORACLE`)에서 만든다. 패키지 폴더는 MariaDB 연결에만 있다
(ext.mysql `plugin.xml`, `visibleIf="object.dataSource.mariaDB"`).

| 기능 | 동작 |
|---|---|
| DDL 보기, CREATE 대상, 선택하여 복사 | 명세(`SHOW CREATE PACKAGE`)와 본문(`SHOW CREATE PACKAGE BODY`, 없으면 명세만)을 한 스크립트로 보인다: `SET @chromite_sql_mode = IFNULL(@chromite_sql_mode, @@sql_mode);` / `SET sql_mode = '<만든 모드>';` / `DELIMITER $$` / 단위마다 `CREATE … PACKAGE [BODY] "db"."이름" … END$$` / `DELIMITER ;` / `SET sql_mode = @chromite_sql_mode, @chromite_sql_mode = NULL;` |
| 수정(Modify), ALTER 대상 | 같은 부분으로 만든 스크립트에 `DROP PACKAGE IF EXISTS db.이름;`을 모드 전환 뒤에 넣는다(`MySQLPackageManager`). 쿼리 창의 DROP 확인을 거쳐 실행된다 |
| 삭제 | `DROP PACKAGE db.이름;`, 다른 개체와 같은 미리 보기·실행 확인 |
| 새 패키지… | 기존 틀 그대로([swing-create-objects.md](swing-create-objects.md)). 관리자는 개체를 만들지 않는다(`canCreateObject` 거짓) |
| 패키지 아래 노드 | 없다 |

- **만든 `sql_mode`로 감싸기:** 서버는 패키지 글을 만든 모드의 따옴표 규칙(`ANSI_QUOTES`면 `"이름"`)으로 돌려주고, Oracle 모드 문법이라 기본 모드에서는
  1064 오류다. 그래서 단위마다 `SHOW CREATE`가 함께 주는 `sql_mode`로 바꾸고 끝에 세션의 모드를 되돌린다(mysqldump와 같은 방식).
  `SET STATEMENT sql_mode=… FOR CREATE PACKAGE`는 문장을 옛 모드로 구문 분석해 1064라 쓰지 않았다. 저장 변수는 앞 실행이 중간에 멈춰 되돌리지 못했으면
  덮어쓰지 않고(`IFNULL`) 되돌린 뒤 비운다. 그래서 실패한 실행 뒤에 다시 실행해도 처음 모드로 돌아간다.
- **`DELIMITER $$`:** MySQL 방언은 프로시저·함수·트리거·이벤트 본문을 한 문장으로 두지만 패키지는 아니다(`MySQLDialect.makeDialectSkipTokenPredicatesImpl`).
  쿼리 창과 mysql 클라이언트 모두에서 본문 안의 `;`에서 나뉘지 않게 둔다.
- **DB를 붙인 이름:** `CREATE … PACKAGE` 뒤의 이름에 DB를 붙여(`"db"."이름"`) 창의 기본 DB와 상관없이 그 DB에 만든다. 다른 DB에 만들려면 이 DB 이름만 고친다.
- **삭제는 모드를 바꾸지 않음:** `DROP PACKAGE`는 연결의 주 세션에서 바로 실행되므로 그 세션의 모드를 건드리지 않는다. MariaDB 11.8에서 기본 모드로 실행된다.
- **패키지 아래 노드 없음:** SWT 탐색기에도 없었다. MariaDB 카탈로그(`information_schema.ROUTINES`, `mysql.proc`)에는 `PACKAGE`와 `PACKAGE BODY` 행만 있고
  구성 프로시저·함수가 없으며, `SHOW PACKAGE BODY CODE`는 디버그 빌드 서버에서만 된다. 원본 글을 정규식으로 나누지 않는다.
- SWT는 명세(Source 탭)와 본문(Package Body 탭)을 보였지만 패키지의 객체 관리자가 없어 저장하지 못했다.

## 설계 결정과 이유

- **소스 탭 대신 쿼리 창:** SSMS 사용자의 흐름(Modify → 고치기 → F5)을 그대로 따른다. 실행 결과·오류 위치·PRINT/NOTICE가 쿼리 창의 Messages에 나오고,
  저장(파일)·닫을 때 확인이 기존 쿼리 창과 같아 새 문서 종류를 만들지 않았다.
- **스크립트는 드라이버 관리자가 만든다:** 정의 글에서 `CREATE`를 `ALTER`로 바꾸는 식의 방언별 처리를 다시 쓰지 않고 SWT 저장과 같은 실행 동작을 쓴다.
  SWT에서 저장되는 개체라면 같은 문장이 나오고, 드라이버가 나중에 고쳐져도 따라간다.
- **창이 도는 DB/스키마(세션은 옮기지 않음):** 쿼리 창은 기본으로 창마다 자기 세션을 연다("쿼리 창마다 별도 연결", `QueryWindowContext.isSeparate`). 그 설정을 끈
  연결과 "단일 연결" 연결·내장 DB 드라이버의 창은 연결의 주 세션을 함께 쓴다. Modify·New 창은 개체에서 연 다른 창과 같은 길(`openSourceScript(연결, 개체, …)` →
  `MainFrame.runWhereObjectIs`)로 개체(New는 폴더의 개체)의 DB/스키마에서 열린다: 자기 세션은 그 DB/스키마로 열고, 주 세션을 함께 쓰는 PostgreSQL 창은 그 DB의
  주 세션을 함께 쓴다. 어느 세션의 기본값도 바꾸지 않는다(사용자 결정 2026-11-28). 스크립트는 개체의 DB 인스턴스 주 문맥을 그대로 써서 만든다. 그 문맥의 기본
  DB/스키마가 개체의 것과 다르면 드라이버 관리자가 개체의 곳으로 갔다 돌아오는 문장을 더한다(SQL Server `USE` 쌍, Oracle 끝의 `ALTER SESSION SET
  CURRENT_SCHEMA`). MySQL·MariaDB 트리거는 이름에 DB가 붙어 이런 문장이 없다(결함 554, [table-ddl-read-errors.md](table-ddl-read-errors.md)
  "MySQL·MariaDB 관리자의 USE 쌍"). 쿼리 창의 실행은 늘 개체의 곳에서 돌고 그곳에 남아야 하므로 돌아오는 문장을 빼고(`DBPScriptObject.OPTION_SKIP_DEFAULTS_RESTORE`),
  ALTER 대상 ▸ 클립보드 글은 둔다(붙여 실행한 세션이 제자리로 돌아옴). 주 세션을 함께 쓰는 SQL Server·MySQL/MariaDB·Oracle 창은 개체의 곳이 공유 세션의 곳과 다르면
  그곳으로 연 자기 세션에서 돈다(`MainFrame.runWhereScriptGoes` → `SqlEditorPanel.setScriptPlace`, 2026-11-30). 그 전에는 공유 창의 글이 돌아오는 문장을 두어 공유 세션을
  옮겼다 돌려놓았고, 가운데 문장이 실패해 스크립트가 멈추면 공유 세션이 개체의 곳에 남았다
  ([swing-sql-editor-session-ui.md](swing-sql-editor-session-ui.md) "개체의 곳으로 옮겨 가는 글: 주 세션을 함께 쓰는 창"). SQL Server 개체의 CREATE 글(DDL 보기와 같은
  `USE <db>` 배치로 시작)을 연 창(CREATE 대상, SQL 생성 ▸ DDL의 객체 하나)도 2026-12-01부터 같은 길이다(`QueryWindows.openPlacedScript`, 앱 변경 #199). 2026-11-28까지는 스크립트를 만들기 전에 주 세션을 개체의 곳으로 옮겨 주 세션을 함께 쓰는 창이 모두 따라갔다
  ([swing-sql-editor-session-ui.md](swing-sql-editor-session-ui.md) "주 세션을 옮기던 명령: 개체의 DB/스키마에서 여는 창").
- **실행 뒤 다시 읽기:** 실행이 끝날 때마다(성공 여부와 상관없이) 다시 읽는다. MySQL처럼 `DROP` 뒤 `CREATE`가 실패하면 개체가 사라지므로 트리가 그 상태를 보여야 한다.
  Modify는 개체 노드만 다시 읽어 가볍다. 개체가 없어졌으면 모델이 노드를 지운다. New는 폴더를 다시 읽는데, 모델은 폴더의 부모(스키마)를 다시 읽는다
  (Object Explorer의 새로 고침과 같음).
- **새 노드를 미리 만들지 않음:** 테이블 디자이너와 달리 템플릿은 실행 전까지 DB에 아무것도 없으므로 모델에 저장 안 된 객체를 만들지 않는다.
- **SSMS와 다른 점:** `SET ANSI_NULLS ON` / `SET QUOTED_IDENTIFIER ON` 배치와 `/****** Object: … ******/` 머리말을 넣지 않는다(드라이버가 만들지 않음.
  JDBC 연결의 기본값이 둘 다 ON이라 실행 결과는 같다). SSMS 템플릿의 `<매개 변수, 형식, 값>` 자리표시자(Ctrl+Shift+M)는 없고 바로 실행되는 이름·본문을 넣었다.
- **취소와 권한 오류(2026-11-22, 앱 변경 #159):** 정의 읽기를 취소하면 모델은 읽은 데까지 돌려주므로 `SourceScripts.generateAlter`는 취소된 모니터면
  스크립트를 만들지 않는다. 권한 오류면 오류 창 첫 줄이 "권한이 없어 개체 정의를 읽을 수 없습니다."다([swing-routines.md](swing-routines.md) "DDL 권한과 취소").
- **줄바꿈(2026-12-30, 작업 1325):** 글은 서버가 준 정의의 줄바꿈 그대로다. 고치지 않고 실행하면 같은 정의가 저장된다. 앱이 더하는 줄과 창에 입력하는 줄은 정의의 줄바꿈을 따른다
  ([swing-sql-editor-plus.md](swing-sql-editor-plus.md) "줄바꿈"). 전에는 CRLF 정의가 LF로 저장됐다. New… 템플릿은 앱이 쓴 글이라 LF다.
- **읽을 수 없는 정의(2026-12-11, 앱 변경 322):** 서버가 정의를 주지 않으면(SQL Server `WITH ENCRYPTION` 모듈, VIEW DEFINITION 권한 없음) 드라이버는 정의 자리에
  까닭을 적은 주석 한 줄을 둔다(`-- <개체>의 원본을 읽을 수 없습니다(암호화되었습니다).`, 지운 개체는 오류, [schema-compare.md](schema-compare.md) "읽을 수 없는 정의").
  DDL 보기와 SQL 생성 ▸ DDL은 이 주석을 보여 준다. 수정·ALTER 대상은 읽은 정의가 비었거나 주석뿐이면 스크립트를 만들지 않고 오류 창
  "스크립트를 생성할 수 없습니다. / <개체>의 정의를 읽을 수 없습니다."를 띄운다. 그 정의로 만든 글은 개체를 아무것도 아닌 것으로 바꾸려 하기 때문이다
  (SQL Server는 `ALTER` 자리에 주석, 먼저 지우는 관리자는 지우기만). 전에는 JDBC의 NULL이 글 `null`로 이어져 수정 창에 `null` 문장이 열렸다.

## upstream 대비 변경점

- Swing 번들(`com.seizia.chromite.ui.swing`)에 추가했다. 드라이버 번들은 MariaDB 패키지만 고쳤다(ext.mysql `MySQLPackage`의 정의 글,
  새 `MySQLPackageManager`, `MySQLCatalog.getPackageCache`, `plugin.xml`의 관리자 등록, 쓰지 않게 된 `extendedDefinitionText` 속성 이름 문구).

## 확인 (2026-11-06)

빌드 `-Pproduct-chromite-swt,product-chromite-swing` BUILD SUCCESS. Windows에서 in-process JVM(`-vm …\bin\server\jvm.dll`), 별도 작업 영역으로
Swing 제품을 띄우고 EDT 테스트 에이전트로 조작했다(한국어 OS 기본, `-nl en`, 라이트·다크). 테스트 DB는 각 서버의 `chr_source_editor`
(Oracle은 `CHR_SOURCE_EDITOR` 스키마, `system`으로 연결)에 표·뷰·프로시저·함수·트리거(Oracle 패키지, PostgreSQL 구체화된 뷰)를 만들어 썼다.

| DB | 확인한 것 | 결과 |
|---|---|---|
| SQL Server 2022 (기본 DB `master`) | Modify: 프로시저·함수·뷰·테이블 트리거, 프로시저 본문을 고쳐 F5 | `USE chr_source_editor` / `GO` / `ALTER …` / `GO`, `OBJECT_DEFINITION`에 고친 본문. 다시 Modify하면 새 본문(노드 다시 읽기) |
| | New View… / New Procedure… / New Function…(저장 프로시저 폴더에 둘 다) → F5 | `NewView`·`NewProcedure`·`NewFunction`이 DB와 트리에 생김. 다시 고르면 `NewProcedure1`처럼 없는 이름 |
| PostgreSQL 17 (기본 DB `postgres`, 다른 DB 보기) | Modify: 함수·프로시저·뷰·구체화된 뷰(`DROP` + `CREATE MATERIALIZED VIEW`)·트리거(`DROP TRIGGER IF EXISTS` + `CREATE TRIGGER`), 뷰와 함수를 고쳐 F5 | 다른 DB(`chr_source_editor`)의 개체가 그 DB에서 바뀜(`postgres` DB에는 없음). 뷰 본문의 스키마 없는 `orders`도 기본 스키마를 맞춰 실행됨 |
| | 함수 폴더의 New View… / New Function… / New Procedure… → F5 | `new_view`·`new_function`·`new_procedure` 생성, 트리에 나타남 |
| MariaDB 11 | Modify: 프로시저(`DROP` + `DELIMITER $$` 본문)·함수·뷰·트리거, 프로시저를 고쳐 F5 | `routine_definition`에 고친 본문. 처음 빌드(구분자 없음)에서는 1064 오류로 `DROP`만 실행되어 개체가 사라졌고, `DELIMITER`를 넣은 뒤 정상 |
| | New View… / New Procedure… / New Function…(프로시저 폴더에 둘 다) → F5 | 셋 다 생성, 트리에 나타남 |
| Oracle 23ai | Modify: 프로시저·함수·패키지(헤더 + 본문 두 단위)·뷰·테이블 트리거, 패키지에 함수를 더해 F5 | `ALTER SESSION SET CURRENT_SCHEMA` + `CREATE OR REPLACE …`, 두 단위가 나뉘어 실행되고 `ALL_OBJECTS`가 모두 VALID |
| | New Procedure…(프로시저 폴더만)·New Function…(함수 폴더만)·New View… → F5 | `NEW_PROCEDURE`·`NEW_FUNCTION`·`NEW_VIEW` 생성 |

- Script as ▸ ALTER To ▸ Clipboard: PostgreSQL 프로시저의 `CREATE OR REPLACE PROCEDURE …`가 클립보드에 들어감.
- 저장 확인: 고친 Modify 창이 있는 채로 File ▸ 끝내기 → "다음 항목의 변경 내용을 저장하시겠습니까?"에 그 창이 나옴(다른 쿼리 창과 같음).
- 메뉴: 프로시저 노드에서 Modify·Script as ▸ ALTER To가 켜지고 New …은 꺼짐, 폴더에서는 반대. 한국어(수정, ALTER 대상, 새 뷰…, 새 프로시저…, 새 함수…)와 영어 모두 잘리지 않음.
- 확인하지 못한 것: macOS, SQL Server 데이터베이스 트리거(DB 수준). PostgreSQL 이벤트 트리거는 2026-12-19에 확인했다(아래 "확인 (2026-12-19, 결함 478)").
- 범위 밖에서 본 것(고치지 않음): SQL Server에서 스키마를 새로 고치면(Object Explorer의 새로 고침도 같음) 테이블 아래 트리거 폴더가 빈다(연결을 다시 열면 보임).
  뷰 폴더에서 New Table…이 켜진다(`TableDesignSession.canCreateTable`이 뷰 클래스도 `DBSTable`로 봄).

## 확인 (2026-12-19, 결함 478)

PostgreSQL 17, 시험용 데이터베이스에 트리거(보통, 사용 안 함, 설명이 있는 것(따옴표 포함), `WHEN`이 있고 `ENABLE ALWAYS`인 것, 사용 안 함·설명이 있는
제약 트리거, 전이 테이블(`REFERENCING NEW TABLE`)이 있고 `ENABLE REPLICA`·설명이 있는 문장 트리거)와 이벤트 트리거(사용 안 함, `ENABLE REPLICA`·설명,
설명·`WHEN TAG`)를 두었다. 개체 탐색기의 Modify로 연 쿼리 창을 F5로 실행하고(DROP 확인 창은 실행), 두 번째 연결의 `pg_trigger`·`pg_event_trigger`·
`obj_description`과 견주었다. PostgreSQL 14 미만 서버는 시험 VM에 없어 지우고 다시 만드는 길은 제약 트리거와 이벤트 트리거로만 확인했다.

- 고치기 전: 함수 이름을 고친 수정 글을 실행하자 모든 트리거·이벤트 트리거의 설명이 지워지고 상태가 `O`가 되었다(사용 안 함·복제·항상 모두). 본문에 없는 함수를
  쓴 글은 `DROP`만 실행되어 트리거가 없어졌다. DDL 탭에 상태 문장이 없었다.
- 고친 뒤: 트리거 다섯은 `create or replace trigger`(OID 그대로), 제약 트리거와 이벤트 트리거는 지우고 만든 뒤 설명·상태 문장이 붙었다. 고친 글을 실행한 뒤
  설명·상태·`evttags`가 모두 실행 전과 같고 고친 함수·태그가 들어갔다. 본문에 없는 함수를 쓴 글은 `create or replace`에서 실패하고 트리거(상태, OID 포함)가
  그대로였다. 두 번째 연결에서 상태·설명을 바꾼 뒤 새로 고침 없이 연 수정 글과 DDL 탭이 바뀐 값을 썼다. 연결을 끊고 다시 연결한 뒤에도 같았다. DDL 탭의 글
  (트리거 둘, 이벤트 트리거 하나)을 두 번째 연결에서 개체를 지운 뒤 실행하자(롤백) 상태와 설명까지 같게 만들어졌다.
- ~~남은 것: 제약 트리거와 이벤트 트리거의 글에 오류가 있으면 `DROP`이 실행된 뒤 `CREATE`가 실패해 개체가 없어진다.~~ 2026-12-19 결함 499가 고침(위
  "지우고 다시 만드는 길은 `DO` 블록 하나", 아래 "확인 (2026-12-19, 결함 499)").

## 확인 (2026-12-19, 결함 499)

PostgreSQL 17, 시험용 데이터베이스에 사용 안 함·설명이 있는 제약 트리거, `ENABLE REPLICA`·설명·`WHEN TAG`가 있는 이벤트 트리거, 설명이 있는 보통 트리거를 두고
자동 커밋 연결과 수동 커밋 연결에서 개체 탐색기의 Modify로 연 쿼리 창을 고쳐 F5로 실행했다. 결과는 두 번째 연결의 `pg_trigger`·`pg_event_trigger`·
`obj_description`(OID 포함)과 견주었다.

- 고치기 전(자동 커밋): 없는 함수를 쓰게 고친 글은 `DROP`이 실행된 뒤 `CREATE`가 실패해 제약 트리거와 이벤트 트리거가 없어졌다. 수동 커밋에서는 실패한
  `CREATE`가 트랜잭션을 오류 상태로 만들어 사용자가 롤백하면 그대로 남았다.
- 고친 뒤(자동 커밋): 글은 `DO $chr$` 블록 하나이고 쿼리 창이 한 문장으로 실행했다(DROP 확인 없음). 없는 함수를 쓴 글, 설명 문장의 테이블 이름을 틀리게 고친 글은
  실패하고 두 트리거가 OID·정의·설명·상태까지 그대로였다. 바른 고침(`INSERT OR UPDATE`, 태그 하나 더)은 적용되고 설명·상태·`evttags`가 남았다. 보통 트리거는
  전처럼 `create or replace trigger`(OID 그대로)였다.
- 고친 뒤(수동 커밋): 실패한 블록 뒤 트랜잭션은 열린 채 오류 상태로 남고 앱은 커밋·롤백하지 않았다. 사용자의 롤백 뒤 트리거는 그대로였다(커밋은 앱이 "중단된
  트랜잭션"이라 보내지 않음). 바른 고침은 사용자가 커밋하기 전에는 두 번째 연결에 보이지 않았고, 커밋한 뒤 설명·상태와 함께 적용되었다.
- 읽기 전용 연결: 블록이 서버로 가고 서버가 "cannot execute DROP TRIGGER in a read-only transaction"으로 거절해 트리거가 그대로였다.
- `WHEN` 조건의 문자열에 `$chr$`가 있는 제약 트리거는 `$chr1$` 블록이 되었고, 고친 글이 적용된 뒤 문자열이 그대로였다.
- 14 미만 서버는 시험 VM에 없어 보통 트리거의 지우고 만드는 길은 확인하지 못했다(같은 `makeAtomicAction`을 쓴다).

## 확인 (2026-12-20, 결함 604)

Oracle 23.26, 시험용 스키마에 `INSTEAD OF` 트리거·권한·뷰 주석·열 주석이 있고 다른 뷰가 읽는 뷰(`MV`)와, 트리거 없이 권한·주석이 있는 뷰(`MC`)를 두었다.
개체 탐색기의 Modify로 연 쿼리 창을 F5로 실행하고, 컨테이너 안의 별도 세션으로 `DBA_TAB_PRIVS`·`ALL_TAB_COMMENTS`·`ALL_COL_COMMENTS`·`ALL_TRIGGERS`·
`ALL_OBJECTS`(상태, `LAST_DDL_TIME`)를 읽었다. DDL 형식은 View DDL의 형식 고르기로 바꿨다.

| 경우 | 고치기 전 | 고친 뒤 |
|---|---|---|
| FULL, `MV` | 글: 뷰 + 트리거 + 권한 + 주석 둘. 실행 뒤 모두 남음(`MV`·`TR_MV`의 `LAST_DDL_TIME`이 바뀜) | 글이 바이트 단위로 같음, 결과 같음 |
| COMPACT, `MV` | 글: 뷰 + 트리거뿐. 실행 뒤 뷰·열 주석이 없어짐 | 글: 뷰 + 트리거 + 주석 둘. 실행 뒤 모두 남음 |
| COMPACT, `MC`(주석에 따옴표) | 글 `IS 'mc's view 604'`: 실패 1, 뷰·열 주석이 없어짐 | 글 `IS 'mc''s view 604'`: 실패 0, 주석 남음 |

연결을 끊고 다시 연결한 뒤의 FULL 글도 바이트 단위로 같다. 권한은 어느 경우에도 남았고 읽는 뷰는 VALID였다.

## 남긴 것

- View Dependencies, Script as DROP / DROP And CREATE. Execute Stored Procedure…는 2026-11-08에 더했다([swing-routines.md](swing-routines.md)).
- SSMS 템플릿 매개 변수 바꾸기(Ctrl+Shift+M), 템플릿 탐색기.
- ~~Oracle 컴파일 오류 표시~~ 2026-11-08: Oracle 쿼리 창이 CREATE 뒤 `ALL_ERRORS`를 읽어 오류 줄을 Messages와 편집기에 보인다([swing-routines.md](swing-routines.md) "쿼리 창의 컴파일 오류 줄").
- 편집기별 연결(위 "기본 문맥을 바꾸는 부작용"의 원인).

## 변경 이력

- 2026-11-06 최초 작성: Modify, Script as ▸ ALTER To, New View… / New Procedure… / New Function…, 실행 뒤 노드 다시 읽기.
  MySQL 루틴은 `DELIMITER $$` 사이에 둠(MariaDB 확인에서 구분자 없는 본문이 잘려 실행되는 것을 찾음).
- 2026-11-08 "남긴 것"의 Execute Stored Procedure…·Oracle 컴파일 오류 표시를 [swing-routines.md](swing-routines.md)로 옮김(완료). 열 때 보일 위치(`openSourceScript`의 위치 인수)를 더함.
- 2026-11-08 같은 틀 경로(`SourceScripts.generateNew`)에 시퀀스·트리거·DDL 트리거·이벤트 트리거·정책·패키지·형식·큐 틀을 더함. 메뉴는 폴더의
  "New &lt;종류&gt;…" 하나([swing-create-objects.md](swing-create-objects.md)).
- 2026-11-22 수정·ALTER 대상: 취소하면 스크립트를 열지 않음, 권한 오류의 첫 줄(앱 변경 #159).
- 2026-11-25 MySQL `DELIMITER`를 남기는 이유를 바로잡음(쿼리 창은 이제 본문을 나누지 않음), DDL 보기·CREATE 대상도 같은 SQL Server `USE` 배치를 씀(`SourceScripts.inObjectDatabase`,
  `chromite/ddl-text-runs-as-pasted`, [swing-query-commands.md](swing-query-commands.md) "저장 루틴 DDL 글을 그대로 실행"). Modify 스크립트는 바뀌지 않았다.
- 2026-11-28 수정·ALTER 대상·새 뷰/프로시저/함수: 주 세션을 다른 PostgreSQL DB로 옮기기 전에 열린 트랜잭션을 물음(`SourceScripts.confirmBindDefaultContext`,
  `chromite/bind-default-context-transaction`, [swing-sql-editor-session-ui.md](swing-sql-editor-session-ui.md)). 회귀 테스트는 실행하지 않았다.
- 2026-11-29 "기본 문맥을 바꾸는 부작용"의 낡은 문장(쿼리 창이 아직 기본 문맥 하나를 함께 씀)을 지금 동작으로 고침: 창마다 자기 세션이 기본이고
  설정을 끈 연결 등의 창만 주 세션을 함께 씀(`chromite/query-library-shared-session`, 문서만).
- 2026-11-29 수정·ALTER 대상·새 뷰/프로시저/함수가 주 세션을 옮기지 않음: 창이 개체의 DB/스키마에서 열리고(`openSourceScript`가 개체를 받음), 위 질문과
  `SourceScripts.bindDefaultContext`를 지움. "창이 도는 DB/스키마"로 고쳐 씀(`chromite/commands-keep-main-session`). 회귀 테스트는 실행하지 않았다.
- 2026-11-29 같은 브랜치 둘째 커밋: 자기 세션 창의 수정 글은 끝의 돌아가기 문장을 뺌, 클립보드 글은 그대로. 회귀 테스트는 실행하지 않았다.
- 2026-11-30 수정·새 개체 틀 창은 글이 옮겨 가는 개체의 곳에서 실행한다: 주 세션을 함께 쓰는 SQL Server·MySQL/MariaDB·Oracle 창은 그곳으로 연 자기 세션에서 돌고,
  쿼리 창의 수정 글은 늘 돌아가기 문장을 뺀다(`chromite/shared-modify-own-session`, 앱 변경 #197, [swing-sql-editor-session-ui.md](swing-sql-editor-session-ui.md)).
  "창이 도는 DB/스키마"를 고쳐 씀. 회귀 테스트는 실행하지 않았다.
- 2026-12-01 SQL Server 개체의 CREATE 글(`SourceScripts.inObjectDatabase`, 맨 앞 `USE <db>`)을 연 쿼리 창(스크립팅 ▸ CREATE 대상 ▸ 새 쿼리 편집기 창,
  SQL 생성 ▸ DDL의 객체 하나)도 수정 창과 같이 개체의 DB에서 돈다(`SourceScripts.switchesToObjectDatabase` → `QueryWindows.openPlacedScript`). "창이 도는 DB/스키마"에
  한 줄 더함(`chromite/scripting-create-own-session`, 앱 변경 #199, [swing-sql-editor-session-ui.md](swing-sql-editor-session-ui.md)
  "개체의 곳으로 옮겨 가는 글: 주 세션을 함께 쓰는 창"). 회귀 테스트는 실행하지 않았다.
- 2026-12-05 SQL Server 스크립트의 겹친 `USE <db>` / `GO`를 없앰(`SourceScripts.renderScript`가 맨 앞 배치와 같은 관리자의 `USE`를 뺌),
  Oracle 형식 머리의 겹친 `CREATE OR REPLACE`를 없앰(`OracleDataTypeManager`). "DB/스키마 맞추기"를 2026-11-29 뒤의 동작으로 고쳐 씀
  (`chromite/duplicate-script-prefix`, 앱 변경 #229·#256). 회귀 테스트는 실행하지 않았다.
- 2026-12-06 Oracle 테이블 트리거의 수정 글: 관리자가 글의 첫 낱말로 `CREATE OR REPLACE`를 정함(`chromite/small-code-findings-265`, 앱 변경 265).
  회귀 테스트는 실행하지 않았다.
- 2026-12-06 Oracle 원본 글의 이름: 이름이 한글로 시작하는 루틴·패키지의 Modify 글에 `CREATE OR REPLACE`가 붙음, 스크립트를 만들 때 개체 이름이 바뀌지 않음
  (`chromite/oracle-create-replace-names`, 앱 변경 283). 회귀 테스트는 실행하지 않았다.
- 2026-12-11 읽을 수 없는 정의: SQL Server 암호화된 뷰·프로시저·함수·트리거의 DDL 보기가 읽을 수 없다는 주석을 보이고, 수정·ALTER 대상은 오류 창을 띄움
  (`chromite/mssql-encrypted-module-null`, 앱 변경 322, 위 "설계 결정과 이유"). 고치기 전과 고친 빌드에서 화면으로 확인했다(암호화하지 않은 뷰·프로시저의 글은 같음).
  회귀 테스트는 실행하지 않았다. 영향받을 수 있는 기능: 모든 드라이버의 수정·ALTER 대상(정의가 주석뿐인 개체, 예: MySQL "-- Trigger definition not found in catalog"),
  SQL Server DDL 보기·SQL 생성 ▸ DDL·스키마 비교.
- 2026-12-15 Altibase 계열의 New Procedure…·New Function… 틀(`chromite/port-altibase-new-objects`, 앱 변경 357,
  [swing-create-objects.md](swing-create-objects.md) "Altibase 계열 틀").
- 2026-12-15 MariaDB 패키지: DDL 보기·CREATE 대상이 명세와 본문을 그대로 실행되는 스크립트로 보이고, 수정·ALTER 대상·삭제가 켜짐(`MySQLPackageManager`,
  `chromite/port-mariadb-packages`, 앱 변경 396, 위 "MariaDB 패키지"). MariaDB 11.8에서 영어·한국어로 확인했다(DDL 글을 다른 DB에서 실행, 수정 왕복, 삭제).
  회귀 테스트는 실행하지 않았다. 영향받을 수 있는 기능: MariaDB 패키지의 DDL 보기·SQL 생성 ▸ DDL·선택하여 복사·개체 세부 정보 DDL.
- 2026-12-19 수정·ALTER 대상: 정의를 새로 읽기(`OPTION_REFRESH`)로 읽음. PostgreSQL에서 테이블·스키마 이름을 바꾼 뒤 연 수정 글이 모델이 둔 옛 이름을 써서,
  트리거는 지운 뒤 옛 테이블에 만들다 실패했다(결함 476, `chromite/defect-476-pg-rename-leftovers`, [postgresql-ddl-after-rename.md](postgresql-ddl-after-rename.md)).
  회귀 테스트는 실행하지 않았다. 영향받을 수 있는 기능: 모든 DB의 수정·ALTER 대상·Go to Source·Go to Error(정의를 한 번 더 읽음; 새로 읽기를 따르는 모델은
  PostgreSQL 루틴·트리거·이벤트 트리거·뷰, SQL Server 뷰, 일반 드라이버 뷰).
- 2026-12-19 PostgreSQL 트리거·이벤트 트리거의 수정 글: 서버 14 이상의 보통 트리거는 `CREATE OR REPLACE TRIGGER`, 모든 트리거·이벤트 트리거는 만든 뒤 설명과
  발동 상태 문장을 붙이고, 정의를 새로 읽을 때 상태·설명도 다시 읽음. DDL 탭에도 상태 문장(위 "PostgreSQL 트리거·이벤트 트리거", 결함 478,
  `chromite/defect-478-pg-trigger-modify`). 회귀 테스트는 실행하지 않았다. 영향받을 수 있는 기능: PostgreSQL 계열 트리거·이벤트 트리거의 수정·ALTER 대상,
  DDL 탭·SQL 생성 ▸ DDL·테이블 DDL, 트리거 설명 바꾸기(속성).
- 2026-12-19 PostgreSQL 제약 트리거·14 미만 서버의 트리거·이벤트 트리거의 수정 글: 지우기, 만들기, 설명·상태 문장을 `DO` 블록 하나로 실행해 실패하면 트리거가
  그대로 남음(위 "지우고 다시 만드는 길은 `DO` 블록 하나", 결함 499, `chromite/defect-499-trigger-atomic`). 회귀 테스트는 실행하지 않았다. 영향받을 수 있는
  기능: PostgreSQL 계열 제약 트리거·이벤트 트리거(14 미만 서버는 모든 트리거)의 수정·ALTER 대상, 트리거 속성 저장.
- 2026-12-19 PostgreSQL 트리거·이벤트 트리거를 다른 곳에서 지우거나 다시 만든 뒤의 DDL 탭·수정: 새로 고치라는 오류(위 "다른 곳에서 지우거나 다시 만든
  트리거", 결함 503, `chromite/defect-503-trigger-ddl-null`). 회귀 테스트는 실행하지 않았다. 영향받을 수 있는 기능: PostgreSQL 계열 개체의 DDL 탭·
  수정·ALTER 대상·테이블 DDL.
- 2026-12-20 스크립트 글의 문장 뒤 구분자를 `SQLUtils.getStatementEnd`로: 주석으로 끝나는 정의(Schema Compare의 정의 글 등)의 `;`·`$$`가 주석 안에
  들어가지 않음(위 "구분자", 결함 517, `chromite/defect-517-generate-sql-comment-delimiter`). 회귀 테스트는 실행하지 않았다. 영향받을 수 있는 기능:
  Modify·ALTER 대상·Schema Compare 스크립트·새 개체 틀의 쿼리 창 글(SQL Server 외 방언).
- 2026-12-20 MySQL·MariaDB 트리거의 Modify·ALTER 대상 글에 `USE` 쌍이 없음(트리거 이름에 DB가 붙음): 클립보드 글을 다른 DB의 창에 붙여 실행해도 창의
  세션이 옮겨지지 않음(결함 554, `chromite/defect-554-mysql-sequence-use-time-zone`). 회귀 테스트는 실행하지 않았다. 영향받을 수 있는 기능: MySQL·MariaDB
  트리거의 Modify·ALTER 대상 ▸ 새 쿼리 창·클립보드 글.
- 2026-12-20 Oracle 뷰의 Modify 글: 글에 `COMMENT ON` 문장이 없으면 모델의 뷰·열 주석을 더함. DDL 형식 COMPACT에서 트리거가 있는 뷰의 Modify가 뷰·열
  주석을 알리지 않고 잃었다. 뷰 주석 값의 따옴표를 겹쳐 씀(위 "Oracle 뷰의 Modify와 주석", 결함 604, `chromite/defect-604-oracle-view-replace-followups`).
  회귀 테스트는 실행하지 않았다. 영향받을 수 있는 기능: Oracle·YashanDB 뷰의 Modify·ALTER 대상 글, 속성 창에서 Oracle 뷰의 설명 바꾸기.
- 2026-12-30 수정과 ALTER 대상이 정의의 줄바꿈을 지킴(작업 1325, `chromite/task-1325c-line-ends-modify`), "설계 결정과 이유"의 줄바꿈. 회귀 테스트는 실행하지 않았다. 영향받을 수 있는 기능: 수정, ALTER 대상, New… 템플릿,
  스키마 비교의 스크립트.
