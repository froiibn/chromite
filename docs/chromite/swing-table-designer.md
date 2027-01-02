# Swing 테이블 디자이너

## 목적

Object Explorer에서 테이블을 오른쪽 클릭해 **Design**을 고르면(SSMS의 테이블 디자이너) 문서 탭에서 열·키·외래 키·인덱스를 고치고,
바뀐 내용을 스크립트로 확인한 뒤 DB에 적용한다. Tables 폴더의 **New Table…**은 같은 디자이너로 새 테이블을 만든다.
SWT 버전의 객체 편집기(`EntityEditor`)가 하는 일을 Swing 프런트엔드로 옮긴 것이다.

## 화면

- **문서 탭 제목:** `<테이블> [Design] - <연결>`(변경이 있으면 끝에 `*`). 쿼리 창(`<파일> - <연결>`)과 같은 형식이라 여러 연결에 같은 이름의
  테이블이 있어도 구별된다. 연결 이름이 바뀌면 `MainFrame`이 연결 변경 이벤트로 제목을 다시 쓴다. 탭 아이콘은 Object Explorer의 테이블 노드
  아이콘이다(노드가 없으면 테이블 아이콘). 다른 곳에서 테이블 이름을 바꾸면 탭과 이름 칸이 따른다(아래 "다른 곳에서 바꾼 이름").
- **도구 막대:** Save(Ctrl+S), Generate Script, Revert, 테이블 이름 칸, 상태 글자(새 테이블·변경 있음·읽기 전용).
- **탭:** Columns, Keys, Foreign Keys, Indexes, Table.
  - 앞의 네 탭은 위쪽 표와 아래쪽 속성 시트(SSMS "Column Properties")로 나뉜다. 표에서 행을 고르면 그 객체의 모든 속성이 시트에 보인다.
  - 표의 열은 그 객체 종류의 표시 속성(`@Property(viewable = true)`)이다. SWT 객체 목록(`ObjectListControl`)과 같은 규칙이라
    드라이버마다 열이 다르다(예: PostgreSQL은 Data type·Identity·Collation, SQL Server는 Data type·Length·Scale·Precision·Identity, MariaDB는 Data type·Auto increment).
  - Columns 표 맨 앞의 **PK** 확인란은 SSMS "Set Primary Key"에 해당한다.
  - Table 탭은 테이블 자체의 속성 시트(이름, 설명, 드라이버별 속성)다. 새 테이블이고 연결의 서버가 새 테이블에 TTL을 줄 때(지금은 ShardSphere 일반 서버)만
    그 아래에 TTL 칸이 있다(아래 "새 테이블의 TTL").
- **행 색:** 저장하지 않은 새 객체는 결과 표의 추가 색, 고친 객체는 변경 색이다. 편집할 수 없는 칸은 흐린 글자다.
- **편집:** 칸을 두 번 누르거나 F2/Enter. 불리언은 확인란, 값 목록이 있는 속성(데이터 형식, 열거형)은 콤보(입력 허용 속성은 입력 가능), 나머지는 글자 칸.
- **추가·삭제:** 각 탭 도구 막대의 New Column / Add Key… / Add Foreign Key… / Add Index…와 Delete(Delete 키).
  키·인덱스·외래 키는 대화상자에서 이름, 종류, 열(체크한 순서가 키 순서), 정렬, 참조 테이블·키·규칙을 고른다.
- **저장:** Save는 변경 스크립트를 먼저 보여 준다(Execute / Open in Query Window / Copy / Cancel). Execute를 고르면 적용하고 테이블을 DB에서 다시 읽는다.
  Generate Script는 스크립트만 보여 준다.
- **닫기:** 저장하지 않은 변경이 있으면 Save / Don't Save / Cancel을 묻는다. Don't Save면 변경을 되돌린다(저장하지 않은 새 테이블은 모델에서 사라진다).
  앱을 끝낼 때도 디자이너마다 묻는다.

## 구조

| 클래스 | 역할 |
|---|---|
| `TableDesignSession` | UI 없는 편집 세션. 명령 묶음(`DBECommandContext`), 목록 읽기, 속성 편집, 추가·삭제, PK 확인란, 스크립트 생성, 저장 |
| `TableDesignerPanel` | 문서 탭. 도구 막대, 탭, 표와 속성 시트, 진행 대화상자에서 읽기·편집·저장 |
| `DesignerTable` | 표와 속성 시트가 함께 쓰는 `JTable`(속성 설명자로 편집기 고르기, 행 색, 가로선) |
| `DesignerDialogs` | Add Key / Add Index / Add Foreign Key 대화상자 |
| `ScriptPreviewDialog` | 변경 스크립트 미리 보기 |
| `design.TableDesignerDriver` | 드라이버별 부분(인덱스·외래 키 열, CHECK 식) 인터페이스 |
| `AltibaseNewTableTtlPart` | 새 테이블의 TTL 칸(Table 탭 아래, 서버 확장이 새 테이블에 TTL을 줄 때만). 아래 "새 테이블의 TTL" |
| `design.PostgreTableDesignerDriver`, `SQLServerTableDesignerDriver`, `MySQLTableDesignerDriver` | 위 인터페이스의 드라이버 구현. 테이블 클래스의 어댑터로 등록(plugin.xml) |
| `design.GenericTableDesignerDriver` | Generic 계열(`ext.generic` 위에 만든 드라이버: SQLite, H2, DuckDB, Altibase 계열 등)의 인덱스·외래 키·CHECK. `GenericTableBase` 어댑터. 아래 "Generic 계열 인덱스·외래 키", "Generic 계열 CHECK 제약" |

- 진입점: `ObjectExplorerPanel`의 오른쪽 클릭 메뉴 Design(테이블, 뷰 제외)·New Table…(Tables 폴더) → `QueryWindows.designTable/newTable` → `MainFrame`이 탭을 연다.
  같은 테이블의 디자이너가 열려 있으면 그 탭을 보여 준다.
- 진입점(2026-12-09, 앱 변경 #310): 테이블의 개체 세부 정보 문서(F7, 쿼리 창의 테이블 이름 Ctrl+클릭) 도구 막대의 **디자인** 단추. 탐색기 Design과 같은
  글자·설명(`explorer_design`, `explorer_design_tip`)·조건(`TableDesignSession.canDesign`)이고 같은 `QueryWindows.designTable`을 부르므로 열린 디자이너는 그 탭을
  고른다. 아이콘은 디자이너 문서 탭의 테이블 아이콘이다. 디자이너로 열 수 없는 객체(뷰, 스키마, 열, 폴더)의 문서에는 단추가 없다([swing-object-properties.md](swing-object-properties.md) "목록 탭의 칸 편집").
- `MainFrame`: 디자이너 탭 닫기 확인, Ctrl+S(File > Save)를 활성 디자이너의 Save로, 끝낼 때 확인.
- MANIFEST: `com.seizia.chromite.model.jdbc`(외래 키 규칙 설정이 `JDBCTableForeignKey`에 있음)를 추가. 세 드라이버 번들(`ext.postgresql`, `ext.mssql`, `ext.mysql`)은
  처음에 선택 의존(`resolution:=optional`)으로 넣었으나, 고급 연결 설정([swing-conn-advanced.md](swing-conn-advanced.md))이 같은 번들을 필수 의존으로 넣어
  합칠 때 선택 의존 줄을 뺐다(한 번들은 `Require-Bundle`에 한 번만 적는다).
  `ext.generic`은 Generic 계열 어댑터가 쓰므로 필수 의존으로 적었다(전에는 `ext.sqlite`의 재수출로만 보였다).
  SWT·JFace 번들은 추가하지 않았다.

## SWT에서 옮긴 것 (근거)

| 동작 | SWT 위치 | Swing |
|---|---|---|
| 명령 묶음 | `DatabaseEditorInput`(ui.editors.base) 66–90행: `DBUtils.getDefaultContext(object, false)`, `SimpleCommandContext(context, false)` | `AbstractCommandContext`를 바로 씀. `SimpleCommandContext`는 SWT 명령 서비스 갱신만 더한 것 |
| 칸 편집 | `ItemListControl.CellEditingSupport`(ui.navigator) 343–418행, `NodeListControl.NodeListPropertySource` | 모델의 `PropertySourceEditable.setPropertyValue`(속성 처리기로 명령 생성, 연속 편집 합치기) |
| 표의 열 | `ObjectListControl` 440–510행: 클래스의 `@Property` 수집, 숨김 속성 제외, `isViewable`이면 보이기 | `TableDesignSession.getGridProperties` |
| 새 객체 | `NavigatorHandlerObjectCreateBase.createNewObject`(ui.navigator): 컨테이너 자식 먼저 읽기, `DBEObjectMaker.createNewObject` | `TableDesignSession.createTable`, `createChild`(설정 대화상자 대신 `OPTION_SKIP_CONFIGURATION`) |
| 열의 키 표시 | `EditAttributePage.createConstrainForColumn`(ui.editors.entity) 178–207행: 고유 키 객체를 만들고 `addAttributeReference` | `TableDesignSession.createKey`, `setPrimaryKeyColumn` |
| 키·인덱스·외래 키 설정 | `PostgreConstraintConfigurator`, `PostgreIndexConfigurator`, `PostgreForeignKeyConfigurator`, `SQLServerIndexConfigurator`, `SQLServerForeignKeyConfigurator`, `SQLServerCheckConstraintConfigurator`, `MySQLIndexConfigurator`, `MySQLForeignKeyConfigurator`, `MySQLConstraintConfigurator`(각 `ext.*.ui/config`) | 대화상자는 `DesignerDialogs`, 값 넣기는 `design.*TableDesignerDriver` |
| 스크립트 미리 보기 | `EntityEditor.showChanges`(ui.navigator) 511–571행: 명령 검사 → `getPersistActions(OPTION_OBJECT_SAVE)` → `SQLUtils.generateScript` | `TableDesignSession.generateScript`, `ScriptPreviewDialog` |
| 저장 | `EntityEditor.saveCommandContext` 369–448행: `tryExecuteRecover` 안의 `saveChanges`, 상태 객체 새로 고침, 노드를 `FORCE_REFRESH`(새 객체) / `UPDATE_ON_SAVE`로 새로 읽기 | `TableDesignSession.save` |
| 저장 전 미리 보기 | `EntityEditor.doSave` 276–291행(`NAVIGATOR_SHOW_SQL_PREVIEW`) | 항상 미리 보기(SSMS처럼 스크립트를 보고 실행) |

## 설계 결정과 이유

- **모델 계층만 쓴다.** 열·키 편집은 모델의 `PropertySourceEditable`과 객체 관리자가 명령을 만든다. 그래서 드라이버마다 다른 속성
  (PostgreSQL의 `fullTypeName`·`identity`, SQL Server의 `dataType`·`identity`, MySQL의 `fullTypeName`·`autoGenerated`·`comment`)을
  공통 코드로 편집하고, 생성되는 SQL은 SWT 편집기와 같다.
- **고정 열(SSMS의 Column Name / Data Type / Allow Nulls)이 아닌 속성 열.** 드라이버마다 같은 뜻의 속성 ID가 달라(위 예) 고정 열은
  드라이버별 매핑이 필요하고 빠지는 속성이 생긴다. SWT 목록과 같은 규칙(표시 속성)을 쓰고, 나머지 속성은 아래 속성 시트에서 고친다.
- **드라이버별 부분은 어댑터로.** 새 인덱스·외래 키에 열을 넣는 API가 모델에 공통으로 없다(`PostgreIndexColumn`, `SQLServerTableIndexColumn`,
  `MySQLTableIndexColumn` 생성자가 모두 다름). SWT에서는 이 일을 SWT 플러그인의 설정기가 하므로 Swing 제품에 넣을 수 없다.
  설정기의 UI 아닌 부분만 `TableDesignerDriver`로 옮기고, 테이블 클래스의 Eclipse 어댑터로 등록했다. 어댑터 관리자는 그 드라이버 테이블을
  어댑트할 때만 클래스를 읽는다(드라이버 번들 의존은 위 MANIFEST 항목). PK·UK는 공통 API(`AbstractTableConstraint.addAttributeReference`)가 있어
  어댑터가 없는 드라이버(DB2 등)에서도 된다. 인덱스·외래 키·CHECK는 어댑터가 있는 PostgreSQL·SQL Server·MySQL/MariaDB·Oracle·Generic 계열만 된다
  (Generic 계열의 CHECK는 메타 모델이 CHECK를 지원하는 드라이버만, 아래 "Generic 계열 CHECK 제약"). 나머지는 추가 단추가 꺼지고 "Not supported for this database yet"을 보여 준다.
  어댑터가 있어도 객체 관리자의 `canCreateObject`가 거절하면 같은 문구로 꺼지고, 키 대화상자의 종류 목록(CHECK 포함)도 같은 조건으로 고른다. Oracle(`OracleTableDesignerDriver`, 2026-11-08)은 외래 키 규칙 중
  ON DELETE CASCADE·SET NULL만 받는다(ON UPDATE 없음). 다른 규칙은 추가할 때 이유를 알린다([swing-create-objects.md](swing-create-objects.md)).
- **저장 전 열린 트랜잭션 질문(2026-11-08).** 저장은 명령마다 커밋하고 MySQL·Oracle DDL은 암묵 커밋이라, 미리 보기에서 실행을 고르면
  연결의 열린 트랜잭션을 먼저 묻는다(커밋 / 롤백 / 취소, 사용자 규칙 "트랜잭션 안전").
- **설정기가 대화상자 기본값으로 채우는 칸도 같은 값으로.** SWT 인덱스 대화상자(`EditIndexPage`, ui.editors.entity `EditIndexPage.java:100-106`)는
  넘겨받은 종류 목록의 첫 값을 고르고 설정기가 그 값을 넣는다(`MySQLIndexConfigurator.java:78`). MySQL·MariaDB는 그 목록이
  `MySQLDataSource.supportedIndexTypes()`(BTREE 먼저, `MySQLDataSource.java:1101-1105`)이고, 관리자는 인덱스를 `DBSIndexType.OTHER`로 만들고(`MySQLIndexManager.java:65`)
  FULLTEXT가 아니면 `USING <종류>`를 쓴다(`MySQLIndexManager.java:76-80`). 그래서 `MySQLTableDesignerDriver`가 첫 지원 종류를 넣는다
  (넣지 않으면 `USING OTHER`로 저장이 실패했다). PostgreSQL(대화상자 기본 OTHER, `PostgreIndexConfigurator.java:54`)과 SQL Server(기본
  `INDEX_TYPE_DEFAULT`, `SQLServerIndexConfigurator.java:50-53`)는 관리자 기본값 UNKNOWN과 DDL이 같으므로(`PostgreIndexManager.java:61-64`는 HASHED만
  `USING HASH`, `SQLServerIndexManager.java:96-110`은 CLUSTERED·NONCLUSTERED만 씀) 넣지 않았다. 외래 키 규칙은 대화상자에서 고른 값을 넣고,
  PostgreSQL의 `DEFERRABLE`·`INITIALLY DEFERRED`는 SWT 기본값(꺼짐)과 모델 기본값이 같다.
- **목록은 테이블 객체 API로 읽는다.** 탐색기 폴더 노드 대신 `getAttributes`·`getConstraints`·`getAssociations`·`getIndexes`를 쓴다.
  관리자가 새 객체를 모델 캐시에 넣고 지운 객체를 빼므로, 저장 전 새 테이블에서도 같은 경로로 보인다. SQL Server의 CHECK 제약은
  `getConstraints`에 없어 드라이버 구현이 더한다(`getExtraConstraints`).
- **이름을 정한 뒤 캐시를 다시 만든다.** 설정 대화상자 없이 만든 객체는 관리자가 기본 이름으로 캐시에 넣은 뒤 이름을 바꾸므로,
  `PropertySourceEditable`이 이름 변경 뒤에 하는 것처럼 캐시를 다시 만든다(`recache`).
- **PK 확인란.** 저장하지 않은 PK는 열 목록을 바로 고치고, 저장된 PK는 지우고 새 열 목록으로 다시 만든다(SSMS와 같음, 스크립트에 DROP·ADD가 보임).
  키에 들어가는 열은 NOT NULL로 바꾼다(`required` 속성). MySQL·MariaDB는 지우기와 만들기가 한 문장(`DROP PRIMARY KEY, ADD PRIMARY KEY (…)`)이다
  (아래 "MySQL·MariaDB 기본 키 바꾸기"). 다시 만드는 키는 옛 키를 키 관리자의 복사 원본으로 넘겨 만든다(아래 "저장된 기본 키의 열 바꾸기").
- **편집마다 다시 읽기.** 한 편집이 다른 칸을 바꿀 수 있고(PK → NOT NULL, 형식 → 길이), 값은 모델 캐시에서 읽으므로 DB 왕복이 없다.
  읽기는 진행 대화상자의 작업 스레드에서 하고(300ms 안에 끝나면 창이 뜨지 않음), 게으른 속성도 같은 작업에서 읽는다.
- **Object Explorer 갱신.** 디자이너는 SWT처럼 모델 노드를 새로 읽고, Object Explorer는 모델 이벤트로 반영한다:
  다른 곳에서 추가된 노드(`ADD`)는 부모의 자식을, 다른 곳에서 새로 읽은 노드(`UPDATE`/`REFRESH`)는 그 노드와 펼친 하위 노드의 자식을 모델에서 다시 읽는다
  (펼친 상태 유지). 그래서 저장하지 않은 새 테이블·열도 SWT처럼 트리에 보이고, Don't Save로 닫으면 사라진다.
- **화면 문구에는 다른 제품 이름을 쓰지 않는다**(2026-11-06 사용자 규칙). 주석과 이 문서에서만 비교 대상으로 적는다.

## upstream 대비 변경점

- 새 파일: `TableDesignSession`, `TableDesignerPanel`, `DesignerTable`, `DesignerDialogs`, `ScriptPreviewDialog`, `design/*`(Swing 번들).
- 고친 파일: `ObjectExplorerPanel`(메뉴 2개, 모델 `ADD`·`REFRESH` 반영), `MainFrame`(디자이너 탭), Swing 번들 `MANIFEST.MF`·`plugin.xml`.
- DBeaver 원본(모델·드라이버·SWT) 파일은 고치지 않았다. 다만 2026-11-07에 SQL Server 열 정의의 `COLLATE` 조건을 모델 `SQLServerTableColumnManager`에서 고쳤다(SWT에도 적용).
  2026-11-08(후속 29 d–f): 모델 `AbstractCommandContext`(실패 뒤 합쳐진 명령 지우기, 적용한 문장 기록), `SQLObjectEditor.ObjectRenameCommand.merge`(옛 이름),
  `SQLServerTableColumnManager`(`sp_rename` 새 이름, 기본값 제약 조건 이름). 모두 SWT에도 있던 결함이다.
  2026-11-09(후속 30 b): `SQLServerBaseTableManager`·`SQLServerProcedureManager`(`sp_rename` 옛 이름), `SQLServerTableIndex`(인덱스 DDL 질의의 이름),
  `SQLServerDatabase`(Babelfish 스키마 목록의 데이터베이스 이름). SWT에도 있던 결함이다.
  2026-12-06(앱 변경 #280): `MySQLConstraintManager`(기본 키 이름 없음, 바꾸기 한 문장, AUTO_INCREMENT 거절), `MySQLTableColumnManager`(헬퍼 인자).

## 확인 (2026-11-06)

PostgreSQL 17(`chr_table_designer`)에서 화면으로 확인했다(빌드한 Swing 제품, 개인 작업 공간).

- Design: `orders` 열기 → 새 열 추가·이름·형식(`varchar(50)`) → 인덱스 추가 → 외래 키(`customer_id` → `customer.id`, 열 자동 선택) →
  Generate Script → Save의 미리 보기 → Execute. DB에서 `status varchar(50)`, `orders_customer_id_idx`, `orders_customer_fk` 확인.
- New Table…: Tables 폴더 → 이름 `product`, 열 2개, PK 확인란(NOT NULL 자동) → `CREATE TABLE ... CONSTRAINT product_pk PRIMARY KEY (id)` 실행, DB 확인.
  저장 전 새 테이블·이름 변경이 Object Explorer에 바로 보였다.
- 저장된 열 삭제와 새 열 추가의 스크립트(`DROP COLUMN`, `ADD`), Open in Query Window, 닫을 때 Save / Don't Save / Cancel(Don't Save 뒤 DB 그대로).
- 확인 중 고친 것: PostgreSQL 새 외래 키가 표에 안 보이던 것(관리자가 다른 캐시에 넣음 → 명령 묶음의 새 객체를 함께 보여 줌),
  인덱스 표의 Table 열(소유 테이블 열 숨김).
- **확인하지 못한 것**(2026-11-08 아래에서 SQL Server·MariaDB·다크 테마·형식 바꾸기를 확인함)**:** SQL Server·MariaDB 화면 확인, 다크 테마 화면, 저장된 열의 형식 바꾸기(PostgreSQL에서 편집기가 열리지 않은 적이 있으나,
  같은 시간에 다른 에이전트의 자동 입력이 이 창에 들어왔다는 보고가 있어 원인을 확정하지 못함). Windows 방화벽 확인 창이 화면 앞을 막아 더 진행하지 못했다.

### 확인 (2026-11-08, SQL Server·MariaDB, 후속 "확인 작업")

`chromite/followups-4` 빌드의 앱 한 벌(개인 데이터 폴더·작업 공간, 한국어)에 붙인 시험 코드가 디자이너를 `MainFrame.designTable`로 열고, 표 모델에 값을 넣어
(칸 편집기가 커밋하는 것과 같은 `setValueAt`) 편집하고, 도구 막대 동작(스크립트 생성, 저장, 되돌리기)을 실행했다(화면 입력 없음). 공용 Docker DB의 `chr_followups4`.

- **MariaDB 11 `designer_t`:** 저장된 열 `title`의 형식 `varchar(50)` → `varchar(80)`과 NOT NULL, 새 열 → 스크립트
  `ALTER TABLE … MODIFY COLUMN title varchar(80) DEFAULT 'x' NOT NULL; ALTER TABLE … ADD Column1 varchar(100) NULL;` → 실행 → `SHOW CREATE TABLE`이 같음(기본값 유지).
  다크 테마 화면도 읽힘.
- **SQL Server 2022 `designer_t`(기본값 제약 조건 `df_designer_title`이 있는 열):** 저장된 열의 길이 50 → 80과 NOT NULL은 `DROP CONSTRAINT` → `ALTER COLUMN … NOT NULL` →
  `ADD DEFAULT … FOR title` 순서로 실행되어 성공했다(위 2026-11-08 오류 5074 수정이 화면에서도 맞음). 화면은 열 표·열 속성 시트·키·인덱스·테이블 탭이 열림.
- **찾은 결함(고치지 않음, 아래 "남긴 것"):**
  1. SQL Server에서 저장된 열의 이름을 표에서 바꾸면 `sp_rename`이 나오지 않고 새 이름으로 `ALTER COLUMN`만 나온다. 실행하면 오류 4924
     "column '…' does not exist". 이름 칸 편집이 모델 `PropertySourceEditable.setPropertyValue`의 속성 변경 명령으로만 가고, SQL Server 열 관리자의 `DBEObjectRenamer`(`sp_rename`)를 부르지 않는다.
  2. 저장 스크립트가 중간에 실패해도 앞 문장은 이미 실행·커밋되어 있다(SQL Server 자동 커밋). 위 경우 `title` 변경과 새 열은 DB에 들어갔는데 디자이너는 모든 변경을 보류 중으로 보이고,
     되돌리기 뒤에도 모델 캐시의 옛 정의(길이 50, 새 열)를 보인다.
  3. SQL Server 기본값을 다시 만들 때 이름을 넣지 않아(`ADD DEFAULT N'x' FOR title`) 원래 이름 `df_designer_title`이 시스템 이름 `DF__designer___title__…`로 바뀐다.
- 회귀 테스트는 실행하지 않았다(코드 변경 없음).

## 후속 29 d–f (2026-11-08, `chromite/followups-5`)

### 저장된 열 이름 바꾸기

- **근본 원인:** 저장된 열·키·테이블의 이름은 모델 속성이 `editable`일 뿐 `updatable`이 아니어서(`JDBCTableColumn.getName`, `JDBCTable.getName`) 디자이너 칸이 잠겨 있었다.
  이름 바꾸기는 객체 관리자의 `DBEObjectRenamer`(탐색기 Rename과 같음)가 하는데 디자이너는 속성 변경(`PropertySourceEditable.setPropertyValue`)만 썼다.
  그래서 칸을 고쳐도(후속 확인은 표 모델에 직접 값을 넣음) 이름 바꾸기 명령이 없고 SQL Server는 새 이름으로 `ALTER COLUMN`만 나가 오류 4924가 났다.
  같은 빈틈이 모든 드라이버(PostgreSQL·MySQL/MariaDB·Oracle 열 관리자도 `DBEObjectRenamer`)와 키·인덱스·테이블 이름에 있었다.
- **고친 것(`TableDesignSession`):** 저장된 객체의 이름 속성이고 관리자가 `DBEObjectRenamer`이며 `canRenameObject`이면 편집할 수 있고(`isEditable`),
  값은 `renameObject`로 같은 명령 묶음에 넣는다(`setValue`, 새 객체 이름과 같은 대소문자 변환기를 거침). 스크립트는 드라이버의 이름 바꾸기 문장이다:
  SQL Server `sp_rename … 'COLUMN'`/`'OBJECT'`, PostgreSQL과 MariaDB(10.5부터) `RENAME COLUMN`, MySQL `CHANGE`.
- **모델 결함 1(`SQLObjectEditor.ObjectRenameCommand.merge`):** 명령 대기열을 다시 만들 때 합친 이름 바꾸기 명령을 새로 만들면서 옛 이름을 객체에서 읽었는데,
  객체는 명령을 넣을 때 이미 새 이름으로 바뀌어 있어 옛 이름 = 새 이름이 되어 문장이 빠졌다(다른 칸을 고친 뒤의 스크립트·저장). 첫 명령의 옛 이름을 이어받게 고쳤다.
  탐색기 Rename처럼 바로 저장하는 경로는 대기열을 한 번만 만들어 드러나지 않았다.
- **모델 결함 2(`SQLServerTableColumnManager.addObjectRenameActions`):** `sp_rename`의 새 이름을 `getQuotedIdentifier`로 감싸, 따옴표가 필요한 이름이면
  대괄호가 이름의 일부가 됐다. 테이블 이름 바꾸기처럼 문자열(`N'…'`, 방언의 `getQuotedString`)로 넘긴다. 첫 인자도 같은 문자열 처리를 거친다.
- 이름을 바꾸고 형식을 고친 열은 옛 이름으로 `ALTER COLUMN`이 나간 뒤에 `sp_rename`이 나간다(아래 "열·키·인덱스의 새 이름도 저장까지 디자이너에만").

### 저장이 중간에 실패할 때

- **근본 원인(모델 `AbstractCommandContext.executeCommands`):** 저장은 명령마다 커밋한다(대부분 DB의 DDL은 트랜잭션이 안 됨). 실패하면 실행된 명령의 **합쳐진 결과**만
  명령 목록에서 지웠는데, 같은 객체의 속성 편집들은 합친 명령(복합 명령)에 들어가 원래 명령이 목록에 남았다. 그래서 디자이너는 이미 적용된 변경까지 모두 대기로 보이고,
  다음 저장은 그것을 다시 실행했으며(새 열 다시 추가 → 실패), 되돌리기는 DB에 이미 있는 변경을 모델에서만 되돌렸다.
- **고친 것:**
  - `AbstractCommandContext`: 실행된 명령과 그 명령으로 합쳐진 명령을 모두 지운다(`getMergeTarget`). 저장에서 적용된 문장을 기록한다(`getAppliedActions`: 커밋한 명령의 문장,
    트랜잭션 없이 실행되어 남은 문장. 트랜잭션 안에서 실패한 명령의 문장은 롤백되므로 빼고, 다 저장되거나 되돌리면 비움).
  - `TableDesignSession.save`: 실패했는데 적용된 문장이 없으면 전처럼 변경을 대기로 둔다(고쳐서 다시 저장). 적용된 문장이 있으면 적용하지 못한 변경의 스크립트를 만든 뒤
    남은 변경을 버리고(`resetChanges`) `PartialSaveException`을 던진다. 테이블은 알린 뒤에 DB에서 다시 읽는다(`readSaved`, `FORCE_REFRESH`).
  - `TableDesignerPanel.save`: 오류 창에 "'…'의 변경 중 일부를 적용한 뒤 저장이 실패했습니다 … 적용함: … 적용하지 못함: …"과 원래 오류를 보인다(`designer_error_save_partial`).
    저장하는 중에 연결이 끊겼거나, 롤백하지 못하는 저장이 답을 받지 못했으면(`AbstractCommandContext.isStoppedStatementUnknown`, 작업 894) 마지막에 보낸 문장이 적용되었는지 알 수 없으므로 나머지를 "적용하지 못했거나 적용되었는지 알 수 없음"으로 보인다(`designer_error_save_partial_lost`, 작업 803).
    커밋의 답이 오지 않은 경우에도 이 글을 보인다(`SwingPlatformUI.showPartialError`, 작업 844). 전에는 오류만 보여 앞에 적용한 문장을 알 수 없었다.
- 결정: 적용하지 못한 변경은 디자이너에 남기지 않는다. DB에서 다시 읽은 객체는 새 객체라 옛 객체에 걸린 명령을 그대로 둘 수 없다. 대신 그 문장을 창에 보여 다시 할 수 있게 한다.

### 저장을 취소할 때

(2026-12-27, 작업 837) 저장하는 중에 진행 창의 취소를 누르면 `AbstractCommandContext.executeCommands`는 다음 문장 앞에서 멈춘다. 전에는 멈춘 뒤에 반만 실행한 명령을
커밋하고, 실행하지 않은 명령을 목록에서 지우고, 오류 없이 돌아갔다. 그래서 디자이너는 저장할 것이 없다고 보였고, 탭을 닫으며 저장했으면 탭이 닫혔다.

- **취소는 그 자리에서 난 실패와 같은 길로 간다.** `DBInterruptedException`으로 끝나고, 실행하지 않은 명령은 목록에 남는다(`isDirty`가 참).
- **실행 중인 문장의 취소도 같다**(작업 844). 드라이버는 그 문장을 오류로 끝낸다. 사용자가 취소를 눌렀고 오류가 취소 자체이면(`DBExecUtils.isCanceledByUser`) 저장의 취소로 끝낸다. 전에는
  "저장이 실패했습니다"라고 했고, MariaDB는 드라이버가 취소를 시간 초과와 같은 예외로 알려 "연결이 끊겼습니다"라고 했다. 연결이 끊긴 오류와 답이 오지 않은 커밋은 취소를 눌렀어도 취소가 아니다.

| 취소한 때 | 트랜잭션으로 DDL을 되돌리는 DB(PostgreSQL, SQL Server) | DDL을 스스로 커밋하는 DB(MySQL, MariaDB, Oracle), 자동 커밋으로 도는 저장 |
|---|---|---|
| 명령과 명령 사이 | 앞의 명령은 이미 커밋되어 남는다 | 같음 |
| 한 명령의 문장 사이 | 그 명령의 문장은 롤백된다 | 실행한 문장이 남고 `getAppliedActions`가 알린다 |
| 마지막 문장 뒤 | 성공 | 성공 |

- **DDL을 스스로 커밋하는 DB의 반만 실행된 명령**은 실패했을 때도 `getAppliedActions`에 없었다. 저장이 수동 커밋으로 돌아서 롤백되는 줄 알았기 때문이다. 디자이너는 모두 대기로
  보였고 다음 저장이 이미 적용한 문장을 다시 보내 실패했다. 이제 `DBCTransactionManager.isDdlCommitting`(드라이버의 `dataDefinitionCausesTransactionCommit`)으로 안다.
  `getDDLTransactionBehavior`는 DDL이 다른 세션에 언제 보이는지를 답하므로 쓰지 않는다.
- **마무리 문장(`FINALIZER`)은 취소 뒤에도 실행한다.** 저장은 연결이 함께 쓰는 세션에서 돌므로, 건너뛰면 다음 문장이 다른 스키마나 DB에서 돈다(아래 "세션을 되돌리는 문장").
  준비 문장과 마무리 문장은 변경이 아니므로 반만 실행된 명령의 적용한 문장으로 세지 않는다.
- **화면:** 적용한 문장이 없으면 알림 없이 변경이 대기로 남는다. 있으면 "변경 중 일부를 적용한 뒤 취소했습니다."와 적용한 문장·적용하지 않은 문장을 보이고
  (`ScriptPreviewDialog.showCanceled`, [swing-security.md](swing-security.md) "실행 중 취소"와 같은 창), 그 뒤에 테이블을 다시 읽는다. 남은 변경을 버리는 까닭은 실패했을 때와 같다.
  취소된 문장이 적용되었는지 알 수 없으면 창이 그렇게 말하고, 적용한 문장이 없어도 보인다(작업 894, [transactions.md](transactions.md) "드라이버가 만든 취소").
- **알린 뒤에 새 진행 창으로 읽는다**(`TableDesignSession.readSaved`, 실패했을 때도 같음). 취소한 진행 창은 메타데이터 읽기를 1.5초만 기다리고 결과를 버리므로
  ([cancel-busy-connection.md](cancel-busy-connection.md)), 저장과 같은 작업에서 읽으면 읽기가 느린 연결에서 일부만 적용했다는 말도 버려질 수 있다. 다 저장한 뒤에 온 취소도
  취소된 모니터로 읽지 않고 새 진행 창으로 읽는다(`checkReadCanceled`). 도중에 끊긴 읽기는 지금 테이블이 아닐 수 있기 때문이다.
- **다음 저장:** 커밋된 명령은 목록에서 빠져 다시 실행하지 않는다. 되돌릴 수 없는 DB에서 반만 실행된 명령은 문맥에 통째로 남아, 그대로 다시 저장하면 앞의 문장도 다시 보낸다
  (실패했을 때와 같음). 앱의 호출자는 그렇게 하지 않는다: 디자이너와 개체 탐색기는 적용한 문장이 있으면 남은 명령을 버린다.
- **같은 코드를 쓰는 곳:** 개체 탐색기의 삭제·이름 바꾸기·이동·새 개체·속성([swing-explorer-object-actions.md](swing-explorer-object-actions.md) "실행 중 취소"),
  데이터 전송의 대상 테이블([swing-data-transfer.md](swing-data-transfer.md) "대상 테이블을 만들다 취소하면").

### 세션을 되돌리는 문장

(2026-12-27, 작업 842) 세션의 DB·스키마·설정을 바꿨다가 되돌리는 명령은 앞 문장을 `INITIALIZER`, 되돌리는 문장을 `FINALIZER`로 만든다. 실패하거나 취소하면 저장은 남은 문장을 건너뛰고
마무리 문장만 실행한다.

- **전의 잘못:** SQL Server의 `USE <개체의 DB>` … `USE <기본 DB>`는 모두 보통 문장이었다. 가운데가 실패하거나 취소되면 함께 쓰는 세션이 개체의 DB에 남았는데, 모델은 기본 DB에 있다고 알았다.
  그 뒤 기본 DB의 뷰를 지우면 `USE` 없이 `DROP VIEW dbo.v`만 보내므로 **앞서 간 DB의 같은 이름 뷰가 지워졌고**, 화면은 성공이라고 했다. 세션을 함께 쓰는 쿼리 창도 그 DB에서 돈다.
- **쓰는 곳:** SQL Server의 프로시저·함수·동의어(`SQLServerObjectManager`), 트리거, 뷰, 일반 모델의 `SQLServerGenericDatabaseSwitch`. Oracle 소스 개체의
  `ALTER SESSION SET CURRENT_SCHEMA`(`OracleUtils.addSchemaChangeActions`). MariaDB 패키지의 `sql_mode`(`MySQLPackageManager`, 지금은 글로만 쓰이고 저장하는 화면은 없다).
  MySQL 잘라내기의 `SET FOREIGN_KEY_CHECKS`는 자기 세션에서 돌고 그 세션을 닫는다.
- 명령의 문장을 하나도 보내지 않았으면 마무리 문장도 보내지 않는다. 되돌릴 것이 없고, 저장한 값이 없는 `SET sql_mode = @chromite_sql_mode`는 실패한다.
- **되돌리는 문장이 실패하면**(기본 DB가 없어짐, 권한을 잃음) 먼저 난 오류를 알리고, 그 실패는 로그에 남긴다. 먼저 난 오류가 없으면 그 실패가 저장의 오류다. 그리고 세션이 실제로 있는 곳을 서버에서
  다시 읽는다(`DBUtils.refreshContextDefaultsAndReflect`). 그래서 다음 명령이 알맞은 `USE`를 쓰고, 기본값으로 다시 고르면 세션이 움직인다. 전에는 뒤의 오류가 앞의 오류를 가렸다.

### 미리 보기와 저장의 옵션

(2026-12-27, 작업 841) 미리 보기와 저장은 같은 옵션(`TableDesignSession.createSaveOptions`: `OPTION_OBJECT_SAVE`)으로 문장을 만든다. 실행하는 것은 사용자가 본 것이어야 한다.

- **전의 잘못:** 미리 보기만 이 옵션을 넘겼다. PostgreSQL 관리자(`PostgreTableManagerBase`)는 새 테이블의 열·제약 조건 설명을 이 옵션이 있을 때만 쓰므로, 미리 보기에는
  `COMMENT ON COLUMN`이 있는데 저장은 실행하지 않았고 화면은 성공이라고 했다. 테이블 설명은 속성 변경으로도 쓰여 저장됐다.
- **같은 옵션을 읽는 곳:** GBase 8s의 열 설명(`GBase8sTableManager`)은 같은 원인으로 저장되지 않았고 같은 수정으로 실행된다(코드 읽기, 시험할 서버가 없음). Oracle 뷰·머티리얼라이즈드 뷰
  관리자도 읽지만 디자이너는 뷰를 저장하지 않는다. SQL Server, MariaDB, MySQL, Oracle의 새 테이블은 이 옵션 없이 설명을 쓰므로 전에도 저장됐다(서버에서 확인).
- 개체 탐색기의 개체 변경과 데이터 전송의 대상 테이블은 미리 보기와 실행이 원래 같은 옵션을 쓴다.

### 기본값 제약 조건 이름

- SQL Server에서 기본값이 있는 열을 고치면 제약 조건을 지우고 다시 만드는데(2026-11-08, 오류 5074), 다시 만들 때 이름을 붙이지 않아
  `df_designer_title`이 시스템 이름 `DF__designer___title__…`로 바뀌었다. `ADD CONSTRAINT <원래 이름> DEFAULT … FOR …`로 고쳤다(`SQLServerTableColumnManager.addObjectModifyActions`).
  원래 제약 조건이 없던 열에 기본값을 새로 넣을 때는 전처럼 이름 없이 만든다. PostgreSQL·MySQL·Oracle의 기본값은 이름 있는 제약 조건이 아니라 해당 없음.

### 확인 (2026-11-08)

이 브랜치 빌드의 앱 한 벌(개인 데이터 폴더·작업 공간, 한국어)에 붙인 시험 코드가 디자이너를 `MainFrame.designTable`로 열고 표 모델에 값을 넣고(편집 가능 여부는
`JTable.isCellEditable`로 따로 봄) 도구 막대 동작을 실행했다. 공용 Docker DB의 `chr_followups5`.

| 경우 | 결과 |
|---|---|
| SQL Server `designer_t`: 저장된 열 `title`의 이름 칸 | 편집 가능(`#` 칸은 그대로 불가) |
| `title` → `title2`, 길이 50 → 80, 스크립트 | `EXEC chr_followups5.sys.sp_rename N'chr_followups5.dbo.designer_t.title', N'title2', 'COLUMN';` → `DROP CONSTRAINT df_designer_title` → `ALTER COLUMN title2 nvarchar(80) …` → `ADD CONSTRAINT df_designer_title DEFAULT N'x' FOR title2` |
| 저장(실행) | `sys.columns`: `title2 nvarchar(80)`, `sys.default_constraints`: `df_designer_title (N'x') title2`. 고치기 전에는 첫 실행에서 `sp_rename`이 빠졌다(대기열을 다시 만든 스크립트) |
| `title2` 길이 100, 새 열 `Column1`, `qty` 기본값 `nosuchfunc()` → 저장 | 오류 창 "적용함: DROP/ALTER/ADD CONSTRAINT(title2), ADD Column1 / 적용하지 못함: ADD DEFAULT nosuchfunc() FOR qty / SQL 오류 [195]". 디자이너는 저장할 것 없음(제목에 `*` 없음), DB와 같은 `title2 100`, `Column1`, `qty` 기본값 없음 |
| PostgreSQL `designer_p` `title` → `title2` | `ALTER TABLE public.designer_p RENAME COLUMN title TO title2;`, 저장 뒤 열 `title2`(기본값 유지) |
| MariaDB `designer_m` `title` → `title2` | `ALTER TABLE chr_followups5.designer_m CHANGE title title2 varchar(50) DEFAULT 'x' NULL;`, 저장 뒤 `SHOW CREATE TABLE`이 같음 |
| SQL Server 테이블 탭의 이름 `designer_t` → `designer_t2` | `EXEC … sp_rename N'chr_followups5.dbo.designer_t', N'designer_t2', 'OBJECT';`, 저장 뒤 `sys.tables`에 `designer_t2`, 문서 탭 제목도 바뀜 |

- Oracle 열 이름 바꾸기는 실행해 보지 않았다(관리자가 `DBEObjectRenamer`라 같은 경로).
- 회귀 테스트는 실행하지 않았다(CLAUDE.md 7번). 영향받을 수 있는 기능: 명령 묶음으로 저장하는 모든 편집(디자이너, 탐색기 이름 바꾸기·지우기·만들기, Properties 창 편집)의
  실패 뒤 상태, 이름 바꾸기 명령을 여러 번 합치는 경로, SQL Server 열 이름 바꾸기·기본값 다시 만들기.

## sp_rename의 옛 이름 (2026-11-09, 후속 30 b)

- **원인:** SQL Server 테이블·프로시저 이름 바꾸기(`SQLServerBaseTableManager`, `SQLServerProcedureManager`)는 `sp_rename`의 첫 인자를
  `" N'" + 스키마 이름 + "." + 따옴표 붙인 옛 이름 + "'"`로 만들어 `'`를 두 번 쓰지 않았다. 이름(또는 데이터베이스·스키마 이름)에 `'`가 있으면 문장이 깨졌다
  ("Incorrect syntax near 'tab'"). 열 이름 바꾸기(`SQLServerTableColumnManager`)는 후속 29에서 이미 `SQLUtils.quoteString`을 썼다.
- **고친 것:** 두 관리자도 열처럼 이름 전체를 `SQLUtils.quoteString`으로 감싼다(`N'chr.dbo.[o''tab]'`).
- **SQL Server 플러그인의 같은 모양(이름을 문자열 상수에 넣는 곳) 점검:** `sp_rename` 호출은 위 세 곳뿐이다. 확장 속성(`sp_addextendedproperty` 등)은
  `quoteString`/`getQuotedString`을 쓴다. 고친 곳 두 군데 더:
  - `SQLServerTableIndex.readIndexDefinition`: 인덱스 DDL을 만드는 질의에 인덱스 이름을 이스케이프하지 않고 `'…'`에 넣어 `'`가 있으면 질의가 깨졌다
    ("Error reading index definition"). 테이블 이름처럼 이스케이프한 `N'…'`로.
  - `SQLServerDatabase` 스키마 목록(Babelfish만): 데이터베이스 이름을 식별자 따옴표(`getQuotedIdentifier`)로 문자열에 넣어, 따옴표가 필요한 이름은
    `[이름]`이 되어 맞지 않았고 `'`가 있으면 질의가 깨졌다. 이스케이프한 이름으로. Babelfish 서버가 없어 실행해 보지 않았다.
- **같은 확인에서 본 것(범위 밖, 고치지 않음):** 인덱스 DDL의 열 목록은 서버 질의가 열 이름을 따옴표 없이 이어 붙여 `c'ol ASC`처럼 나온다.
  2026-11-12 고침(아래 "인덱스 DDL의 열 이름").

### 확인 (2026-11-09, `chromite/followups-6`)

탐색기의 이름 바꾸기와 같은 경로(`DBEObjectRenamer.renameObject` → 명령 문맥 저장)를 시험 코드가 입력 대화상자 없이 불렀다. 공용 Docker SQL Server의 `chr_followups6`.
"고치기 전"은 `origin/devel`(918eec24f4)을 고치지 않고 빌드한 것이다.

| 경우 | 고치기 전 | 고친 뒤 |
|---|---|---|
| 테이블 `dbo.[o'tab]` → `o'tab2` | `EXEC chr_followups6.sys.sp_rename N'chr_followups6.dbo.[o'tab]', N'o''tab2', 'OBJECT'` → 오류 102 | `… sp_rename N'chr_followups6.dbo.[o''tab]', N'o''tab2', 'OBJECT'` → 저장, `sys.objects`에 `o'tab2` |
| 프로시저 `dbo.[p'proc]` → `p'proc2` | 오류 156 | `… sp_rename N'chr_followups6.dbo.[p''proc]', N'p''proc2'` → 저장, `p'proc2` |
| 인덱스 `[ixo'tab]`의 DDL | "Error reading index definition" | `CREATE NONCLUSTERED INDEX [ixo'tab] ON chr_followups6.dbo.[o'tab] (…)` |

- 회귀 테스트는 실행하지 않았다(CLAUDE.md 7번). 영향받을 수 있는 기능: SQL Server 테이블·뷰·프로시저 이름 바꾸기(탐색기, 디자이너 테이블 탭), 인덱스 DDL 보기,
  Babelfish 스키마 목록.

## 인덱스 DDL의 열 이름 (2026-11-12, B9, `chromite/small-fixes-r2`)

- **원인:** `SQLServerTableIndex.readIndexDefinition`은 SQL Server에서 인덱스 DDL을 글로 만드는 질의(MS TechNet 스크립트)다. 키 열과 포함 열은
  `' , ' + C.name`을 `FOR XML PATH('')`로 이어 붙이고, 파일 그룹은 `'ON [' + DS.name + ' ]'`로 붙였다. 그래서
  - 열 이름이 따옴표 없이 나왔다(`c'ol ASC`, `x]y`). 공백·예약어·특수 문자가 있는 이름은 DDL이 실행되지 않았다.
  - `FOR XML PATH('')`의 결과는 XML 글이라 `&`·`<`·`>`가 `&amp;`·`&lt;`·`&gt;`로 바뀌었다(같은 이어 붙이기의 다른 증상).
  - 파일 그룹은 `[PRIMARY ]`(닫는 괄호 앞 공백)이었고 이름에 `]`가 있으면 깨졌다.
- **고친 것:** 키 열·포함 열·파일 그룹 이름을 `QUOTENAME`으로 감싸고(`[c'ol]`, `[x]]y]`), 열 목록은 `FOR XML PATH(''), TYPE).value('.', 'NVARCHAR(MAX)')`로
  XML 값이 아니라 글로 읽는다. 인덱스·테이블 이름은 전처럼 모델의 따옴표 규칙(필요할 때만)을 따른다. 질의 안에서는 방언의 규칙을 쓸 수 없어 열은 늘 `[…]`다(SSMS 스크립트와 같음).
- XML `value()`는 세션의 `QUOTED_IDENTIFIER`가 ON이어야 한다. JDBC 드라이버(mssql-jdbc, jTDS)의 기본값이 ON이고, 메타데이터는 따로 연 세션(`openMetaSession`)에서 읽는다.
  사용자가 메타데이터 세션을 따로 쓰지 않게 하고 쿼리 창에서 `SET QUOTED_IDENTIFIER OFF`를 실행했다면 인덱스 DDL 읽기가 오류(1934)를 낸다(틀린 DDL 대신 오류).
- Babelfish는 전처럼 이 질의를 쓰지 않는다(`getObjectDefinitionText`).

### 확인 (2026-11-12)

클라우드 VM의 SQL Server(`chromite-test-mssql`)에 임시 DB `chromite_small_fixes_r2`를 만들고 `dbo.[t'ab]`에 `[i'x]`(키 `[c'ol] ASC`, `[a&b<c] DESC`, `[x]]y]`,
포함 `[inc&1]`, `plain`)를 만든 뒤, 고친 질의를 그대로(시스템 표 이름만 이 DB로) `sqlcmd -I`(JDBC처럼 QUOTED_IDENTIFIER ON)로 실행했다. 앱에서 View DDL로 보지는 않았다.

- 나온 DDL: `CREATE NONCLUSTERED INDEX [i'x] ON dbo.[t'ab] (  [c'ol] ASC  , [a&b<c] DESC  , [x]]y] ASC  ) INCLUDE ( [inc&1] , [plain] ) WITH (…) ON [PRIMARY]`.
- 인덱스를 지우고 그 DDL을 `EXEC`하면 같은 열·순서·DESC·포함 열로 다시 만들어진다. 임시 DB는 지웠다.
- `QUOTED_IDENTIFIER` OFF(`sqlcmd` 기본)에서는 오류 1934로 질의가 실패한다(위 설명).
- 회귀 테스트는 실행하지 않았다. 영향받을 수 있는 기능: SQL Server 인덱스의 DDL 글(`getObjectDefinitionText`)을 쓰는 곳(View DDL 등).

## 열 폭과 편집기 (2026-11-12, 앱 변경 #78, `chromite/small-fixes-r3`)

- **증상:** 데이터 형식 칸을 편집하면 `varchar(80)`이 한국어 150%에서 "char(80)", 영어 100%에서 "archar(80)"으로 보였다(앞부분이 가려짐).
  편집하지 않을 때도 `numeric(12…`, `timestampt…`처럼 값이 잘렸다.
- **근본 원인(두 가지):**
  - `TableDesignerPanel.sizeColumns`(고치기 전 794행)가 열 폭을 머리글 글자 수로 어림했다(`max(90, 글자 수 × 8 + 30)`). 값의 폭도, 편집 콤보의 화살표
    단추와 글자 여백도 보지 않았다. 한국어 150%에서 데이터 형식 열은 89, 편집 칸은 64였다(`varchar(80)`의 선호 폭 64보다 화살표 자리만큼 좁음).
  - 편집기에 값을 넣으면 캐럿이 글의 끝에 가고, 표가 폭을 주기 전에 글 칸이 캐럿 쪽으로 밀렸다. 그래서 글이 칸에 들어가는 영어 100%(칸 76, 글 66)에서도
    scrollOffset 7로 앞이 가려졌다(`DesignerTable.createComboEditor`·글 편집기).
- **고친 것:**
  - `DesignerTable.getContentWidth`: 머리글과 모든 값을 표의 렌더러로 재고, 목록에서 고르는 열(값 목록이 있거나 열거형인 속성, 고칠 수 있는 칸)은
    편집기와 같게 만든 콤보(`JComboBox.isTableCellEditor`)의 선호 폭에 4px을 더해 잰다. 150%처럼 글자 폭이 소수인 배율에서 마지막 글자가 칸 끝에 걸리던
    것을 막는다. 최소 90, 최대 300(넘는 값은 편집할 때 앞부분을 보임).
  - `DesignerTable.showStart`: 콤보와 글 편집기가 값을 넣은 뒤 캐럿을 처음에 두고 scrollOffset을 0으로. 긴 값(기본값 식 등)은 앞부분을 보인다.
- **같은 원인을 쓰는 곳:** 글자 수로 폭을 어림하는 규칙은 이 한 곳뿐이었다(`length() * 8` 검색). 속성 시트(값 열 320)는 같은 편집기를 쓰므로 앞부분 보이기가
  함께 적용된다. 다른 편집 표의 콤보 편집기(데이터 가져오기·복사 마법사의 형식 콤보, 연결 속성 표 등)는 다른 폭 규칙이라 이번에 바꾸지 않았다(보고만).
- **확인(이 브랜치 빌드, PostgreSQL 17 임시 DB의 `td_pg`):** 한국어 150% 어두운 테마에서 데이터 형식 열 130, 편집 칸 105, scrollOffset 0, 캐럿 0으로
  `varchar(80)`과 `timestamptz(6)`이 모두 보임. 밝은 테마·조밀(compact)에서 131/106, 영어 100%에서 133/108로 같음. 기본값 칸(글 편집기)도 처음부터 보임.
- 회귀 테스트는 실행하지 않았다. 영향받을 수 있는 기능: 디자이너 모든 탭(열·키·외래 키·인덱스) 표의 처음 열 폭, 디자이너 칸 편집 시작.

## 새 테이블의 TTL (2026-11-21, 앱 변경 #155, `chromite/shardsphere-ttl-create-table`)

연결의 서버 확장이 아직 없는 테이블에 TTL을 줄 때(`AltibaseTableTtl.forNewTable`, 지금은 ShardSphere 일반 서버) 새 테이블의 Table 탭 속성 시트 아래에 칸이 붙는다.
서버 쪽 사실과 고른 문장 모양은 [shardsphere.md](shardsphere.md) "새 테이블의 TTL", 자리는 [altibase.md](altibase.md) "테이블 TTL 자리" ▸ "새 테이블".

- **자리(고른 것):** 디자이너에서 테이블 단위 설정이 있는 곳은 Table 탭뿐이라 그 아래. 속성 시트의 줄로 넣으려면 테이블 클래스에 편집 속성(컬럼 목록이 바뀌는 콤보 포함)을
  더해야 해서 크다. 대안: 도구 막대 단추로 "TTL 설정" 대화상자를 여는 것(한 번 더 누름, 지금 값이 보이지 않음).
- **칸:** "TTL 사용", 기준 컬럼, 기간, 단위. "TTL 설정" 대화상자와 같은 문구(`ObjectMaintenanceMessages`), 숫자 칸(`NumberInputFilter`), 기본 단위(일). 설명 문구 없음.
  기준 컬럼은 디자이너에 지금 있는 컬럼 가운데 날짜 컬럼이고, 날짜 컬럼이 없으면 "TTL 사용"이 꺼져 있다.
- **흐름:** 값은 새 테이블 객체에 바로 들어가고(명령 없음, 새 테이블은 이미 "변경 있음") 스크립트를 만들 때마다 CREATE TABLE 끝의 절이 된다. 그래서 미리 보기, 실행,
  열린 트랜잭션 질문, 오류 창, 저장 뒤 다시 읽기는 전과 같다. 서버가 거절하면 표가 만들어지지 않고 입력이 남는다.
- **이름 바꾸기·지우기:** 표를 다시 읽을 때마다 컬럼 목록을 새로 만든다. 고른 컬럼의 이름을 바꾸면 새 이름이 보이고 문장도 새 이름이다. 고른 컬럼을 지우거나 날짜가 아닌 형식으로
  바꾸면 선택이 비워진다(다른 컬럼으로 옮기지 않음). 그대로 저장·스크립트 생성 → "날짜 컬럼을 고르십시오." 경고, 입력 그대로.
- **잘못된 기간:** 빈 칸, 0, int 범위 밖 → "1 이상의 정수를 입력하십시오."(저장·스크립트 생성 전, `TableDesignerPanel.checkTtl`). 테이블 관리자도 컬럼이 그 테이블의 것이 아니면
  문장을 만들지 않는다(막이 하나 더).
- **기존 테이블:** 칸이 없다. 저장해 기존 테이블이 되면 칸이 사라진다. 기존 테이블의 TTL은 Object Explorer의 "TTL 설정"으로 바꾼다(두 번째 길을 두지 않음).
- 그 밖의 연결(Altibase, 다른 DB, 메타 노드, 기능을 뺀 제품)에서는 Table 탭이 전과 같은 속성 시트 하나이고 스크립트도 같다(기준 빌드와 비교, shardsphere.md의 확인 표).

## MySQL·MariaDB 기본 키 바꾸기 (2026-12-06, 앱 변경 #280, `chromite/table-designer-mysql-primary-key`)

**보고:** 디자이너에서 MariaDB·MySQL 테이블의 저장된 기본 키를 바꾸면(PK 확인란) ``ADD CONSTRAINT `PRIMARY` PRIMARY KEY``가 나간다.
MariaDB는 앞의 DROP이 이미 실행된 뒤 1280으로 실패해 테이블에 키가 없이 남는다. AUTO_INCREMENT 키는 DROP이 빠져 MySQL이 1068로 실패한다.

**서버 규칙(MariaDB 11.8.9, MySQL 8.4.13에서 확인):**
- 기본 키에는 이름이 없다. 카탈로그는 모든 기본 키를 `PRIMARY`로 알려 주지만 MariaDB는 ALTER의 ``ADD CONSTRAINT `PRIMARY` ``를 1280으로 거절하고
  (CREATE TABLE 안에서는 받음), MySQL은 받은 이름을 버린다.
- `ALTER TABLE … DROP PRIMARY KEY, ADD PRIMARY KEY (…)` 한 문장은 원자적이다: 실패하면 옛 키가 그대로 남는다.
- AUTO_INCREMENT 열은 어떤 인덱스의 첫 열이어야 한다(1075). `(id,a)`는 되고 `(a,id)`·`(a)`·키 없음은 안 된다. 다른 인덱스가 `id`로 시작하면 된다.

**근본 원인(고치기 전 `415c4c57ac`):**
- 이름: `MySQLConstraintManager`가 모델 `SQLConstraintManager.getNestedDeclaration`을 그대로 써서(`SQLConstraintManager.java:105`, `CONSTRAINT <이름>`)
  디자이너가 다시 만드는 키의 옛 이름 `PRIMARY`(`TableDesignSession.java:836-839`)를 썼다. 새 키는 `<테이블>_pk`가 붙었다(MySQL은 버리고 MariaDB는 받음).
- DROP·ADD가 따로였다: 지우기 명령과 만들기 명령이 각각 `ALTER TABLE`을 내서 두 번째가 실패하면 첫 번째만 커밋된 채 남았다.
- AUTO_INCREMENT 건너뛰기: `tryGetColumnOfPrimaryKeyConstraintForAutoincrementColumn(…, checkPersisted)`(`MySQLConstraintManager.java:69-86`)이
  열 하나짜리 AUTO_INCREMENT 키면 저장된 키의 DROP(`:100`)과 새 키의 ADD(`:63`)를 모두 뺐다. 열 문장이 키를 선언하는 새 열(`MySQLTableColumnManager.getNestedDeclaration`)이나
  열과 함께 지워지는 키만 맞는 경우인데, 키만 바꿀 때도 빠져 DROP 없는 ADD(MySQL 1068, MariaDB 1280)나 아무 문장 없는 저장(키 그대로, 알림 없음)이 됐다.

**고친 것(`MySQLConstraintManager`, `MySQLTableColumnManager` 호출 한 줄):**
- 기본 키는 `getNestedDeclaration`에서 이름 없이 `PRIMARY KEY (…)`로 쓴다(ALTER, 디자이너의 CREATE TABLE 모두). 서버의 `SHOW CREATE TABLE`과 같다.
- 같은 명령 묶음에서 저장된 기본 키를 지우고 새 기본 키를 만들면(`findReplacement`) 먼저 오는 명령이 한 문장 `DROP PRIMARY KEY, ADD PRIMARY KEY (…)`를 내고
  다른 명령은 문장을 내지 않는다.
- 서버가 거절할 변경은 문장을 만들기 전에 거절한다(`checkPrimaryKeyChange`, 지우기·만들기 명령의 `getPersistActions`): AUTO_INCREMENT 열이 새 키의 첫 열이
  아니고 그 열로 시작하는 다른 인덱스도 없으면 1075를 설명하는 오류. 같은 저장에서 AUTO_INCREMENT 열을 바꾸면서 키도 바꾸면 열을 먼저 저장하라고 거절한다.
  `add*Actions`는 `DBException`을 던질 수 없어 명령의 `getPersistActions`에서 검사한다. 그래서 미리 보기, 저장, Object Explorer 지우기, Schema Compare가 같은 검사를 거친다.
- AUTO_INCREMENT 건너뛰기는 맞는 두 경우로 좁혔다: 열 문장이 키를 선언하는 새 키(그 열의 명령이 같은 묶음에 있을 때), 열과 함께 지워지는 저장된 키.
  헬퍼의 `checkPersisted` 인자를 없앴다(새 키만 봄).

**고치기 전 / 고친 뒤(디자이너 PK 확인란 → 저장 → 미리 보기 실행, Query Manager에 남은 문장, `SHOW CREATE TABLE`):**

| 경우 | DB | 고치기 전: 나간 것 → 결과 | 고친 뒤: 나간 것 → 결과 |
|---|---|---|---|
| `single (id)` +a | MariaDB | `DROP PRIMARY KEY` 성공, ``ADD CONSTRAINT `PRIMARY` PRIMARY KEY (id,a)`` 1280 → **키 없음** | `DROP PRIMARY KEY, ADD PRIMARY KEY (id,a)` → `(id,a)` |
| | MySQL | DROP·ADD 성공 → `(id,a)` | 같은 한 문장 → `(id,a)` |
| `comp (a,b)` −b | MariaDB | DROP 성공, ADD 1280 → **키 없음** | 한 문장 → `(a)` |
| | MySQL | 성공 → `(a)` | 한 문장 → `(a)` |
| `ai (id AI)` +a | MariaDB | DROP 빠짐, ADD 1280 → `(id)` | 한 문장 → `(id,a)` |
| | MySQL | DROP 빠짐, ADD 1068 → `(id)` | 한 문장 → `(id,a)` |
| `ai2 (id AI)` +a −id | MariaDB / MySQL | DROP 빠짐, ADD 1280 / 1068 → `(id)` | 스크립트를 만들 때 거절(1075 설명), 아무것도 안 나감 → `(id)` |
| `aic (id AI, a)` −a | MariaDB / MySQL | `DROP PRIMARY KEY`만, 1075 → `(id,a)` | 한 문장 → `(id)` |
| `nokey` +id | MariaDB / MySQL | `ADD CONSTRAINT chr_280_nokey_pk PRIMARY KEY (id)` → `(id)` | `ADD PRIMARY KEY (id)` → `(id)` |
| `rm (id)` −id | MariaDB / MySQL | `DROP PRIMARY KEY` → 키 없음 | 같음 |
| `airm (id AI)` −id | MariaDB / MySQL | 빈 스크립트, 키 그대로(알림 없음) | 거절(1075 설명) → `(id)` |
| `aiidx (id AI, 인덱스 (id,a))` −id | MariaDB / MySQL | (고친 뒤에만 시험) | `DROP PRIMARY KEY` → 키 없음, 인덱스 남음 |
| Object Explorer 지우기 `xd (id)` PRIMARY | MariaDB | `DROP PRIMARY KEY` → 키 없음 | 같음 |
| Object Explorer 지우기 `xdai (id AI)` PRIMARY | MariaDB | "SQL 문이 만들어지지 않아 아무것도 바꾸지 않았습니다" | 1075 설명 오류 창, 키 그대로 |
| 새 테이블 + PK 확인란(CREATE TABLE) | MariaDB | `CONSTRAINT NewTable_pk PRIMARY KEY (Column1)` | `PRIMARY KEY (Column1)` |

**다른 DB와 Schema Compare(전후 비교):**
- PostgreSQL 17 `single` +a: `DROP CONSTRAINT chr_280_single_pkey; … ADD CONSTRAINT chr_280_single_pkey PRIMARY KEY (id,a);`, `nokey` +id:
  `ADD CONSTRAINT chr_280_nokey_pk PRIMARY KEY (id);` — 전후 같음.
- SQL Server 2022 `single` +a: `DROP CONSTRAINT chr_280_single_pk; … ADD CONSTRAINT chr_280_single_pk PRIMARY KEY (id,a);`, `nokey`도 이름 있는 ADD — 전후 같음.
- Schema Compare MariaDB(원본에만 있는 단일·복합·AUTO_INCREMENT 키 표, 키 없는 표, 키 열이 다른 표): 스크립트가 전후 글자까지 같다
  (기본 키 지우기는 이 관리자의 `DROP PRIMARY KEY`, 더하기는 생성기의 표준 SQL `ADD PRIMARY KEY (…)`).
- 바뀐 것 하나: 대상의 AUTO_INCREMENT 키를 그 열이 첫 열이 아닌 키로 바꾸는 항목(`(id)` → `(a,id)`, 대상에 `id`로 시작하는 인덱스 없음). 전에는 DROP이 빠진 채
  `ADD PRIMARY KEY (a, id)`가 나가 실행하면 1068이었고, 이제는 스크립트 만들기가 1075 설명으로 거절한다(그 항목을 빼면 나머지는 전과 같음).

**같은 원인의 다른 경로:** 기본 키 문장은 모두 이 관리자를 거친다(디자이너, Object Explorer 지우기, Schema Compare의 지우기, 디자이너 CREATE TABLE).
데이터 전송의 새 테이블(`DatabaseTransferUtils`)과 Schema Compare의 키 더하기는 이미 이름 없는 표준 SQL이라 해당 없다.

**남긴 것:** 키 바꾸기와 AUTO_INCREMENT 열 바꾸기를 한 번에 저장하는 것은 거절한다(열을 먼저 저장). 다른 인덱스를 같은 저장에서 새로 만들어 1075를 피하는 것도
보지 않는다(인덱스를 먼저 저장). MySQL 계열 외 드라이버는 바꾸지 않았다.

- 회귀 테스트는 실행하지 않았다(CLAUDE.md 7번). 영향받을 수 있는 기능: MySQL·MariaDB의 디자이너 키 편집·새 테이블, Object Explorer 기본 키 지우기, Schema Compare의 MySQL 계열 키 변경.

## Generic 계열 인덱스·외래 키 (2026-12-15, 앱 변경 395, P07, `chromite/port-designer-generic-index-fk`)

**보고:** Generic 계열(SQLite, H2, DuckDB, Altibase 계열 등 `ext.generic` 위의 드라이버) 테이블에서 디자이너의 Add Index…·Add Foreign Key…가 꺼져 있었다.

**근본 원인:** 모델 쪽은 다 있다. `ext.generic` plugin.xml이 `GenericIndexManager`·`GenericForeignKeyManager`·`GenericPrimaryKeyManager`를 등록한다.
빠진 것은 SWT `ext.generic.ui`의 설정기(`GenericTableIndexConfigurator`, `GenericTableForeignKeyConfigurator`)가 하던 일이다. 이 일은 새 인덱스·외래 키에
열을 넣고 종류·규칙을 정한다. Swing에는 `GenericTableBase` 어댑터가 없어 `TableDesignSession.canCreate`가 인덱스·외래 키를 꺼 두었다.

**만든 것:**
- `GenericTableDesignerDriver`는 SWT 설정기의 UI 아닌 부분이다.
  - 인덱스: 종류는 `getTableIndexTypes()`의 첫 값(SWT `EditIndexPage`의 기본값)이다. 열은 `GenericTableIndexColumn`(위치, 오름차순)으로 넣는다.
    `supportUniqueIndexes()`가 거짓인 테이블에서 고유 인덱스를 고르면 거절한다.
  - 외래 키: 참조 키, ON DELETE/UPDATE, `NOT_DEFERRABLE`을 넣고 열 쌍은 `GenericTableForeignKeyColumnTable`로 넣는다.
  - Altibase 계열의 인덱스·고유 키·외래 키 클래스는 각각 `GenericTableIndex`·`GenericUniqueKey`·`GenericTableForeignKey`를 상속하거나 그대로 쓴다.
    그래서 같은 어댑터로 된다.
- 추가 단추와 키 종류는 관리자의 `canCreateObject`로 켜고 끈다(`TableDesignSession.canCreateChild`). 드라이버 이름으로 나누지 않는다.
  Generic 관리자는 테이블이 인덱스나 참조 무결성을 지원하는지, 인덱스를 만들고 지울 수 있는지, 저장된 테이블을 ALTER TABLE로 바꿀 수 있는지
  (`GenericUtils.canAlterTable` → `SQLDialect.supportsAlterTableStatement`)를 본다.
- 저장된 테이블을 ALTER TABLE로 바꿀 수 없는 DB(SQLite)에서는 다음을 끈다.
  - 키·외래 키의 추가 단추. 설명은 "이 데이터베이스에서는 새 테이블을 만들 때만 추가할 수 있습니다"이다(`designer_action_new_table_only`).
  - 키·외래 키의 삭제와 PK 확인란.
  - 판단은 `TableDesignerDriver.isNewTableOnly`가 하고 Generic 구현은 방언의 `supportsAlterTableStatement`를 본다. 인덱스는 CREATE/DROP INDEX라 해당하지 않는다.
  - 이유: SQLite 외래 키 관리자는 저장된 테이블에서 테이블을 다시 만들어 흉내 낸다(아래 "SQLite 테이블 다시 만들기").
    디자이너는 이 흉내를 쓰지 않는다. 키 추가와 PK 확인란은 실패할 `ALTER TABLE … ADD CONSTRAINT`를 만들었었다.
- 새 테이블을 저장하면 저장된 테이블이 되므로 추가 단추의 상태와 설명을 다시 읽을 때마다 다시 계산한다(`TableDesignerPanel.updateAddAction`).
- 스크립트는 전과 같은 미리 보기와 저장 경로를 거친다(열린 트랜잭션 질문 포함).

**확인(만든 앱, 영어·한국어, 로컬 파일 DB, 두 번째 연결로 카탈로그 조회):**

| DB | 새 테이블 인덱스 | 새 테이블 외래 키 | 저장된 테이블 인덱스 추가·삭제 | 저장된 테이블 외래 키 추가·삭제 |
|---|---|---|---|---|
| SQLite 3(번들 드라이버) | 됨: `CREATE INDEX` | 됨: CREATE TABLE 안의 `CONSTRAINT … FOREIGN KEY … ON DELETE CASCADE`(`pragma_foreign_key_list` 일치) | 됨: `CREATE UNIQUE INDEX … (name DESC,chr395p_id)`, `DROP INDEX`(`pragma_index_xinfo` 일치) | 꺼짐(새 테이블에서만 추가), 삭제도 꺼짐. 키 추가·PK 확인란도 꺼짐 |
| H2 2.2 | 됨 | 됨 | 됨: `CREATE UNIQUE INDEX`, `DROP INDEX`(`INFORMATION_SCHEMA.INDEX_COLUMNS` 일치) | 됨: `ALTER TABLE … ADD CONSTRAINT … FOREIGN KEY … ON DELETE CASCADE`, `DROP CONSTRAINT`(`REFERENTIAL_CONSTRAINTS` 일치) |
| DuckDB | 코드로만 확인(드라이버 없음) | 코드로만 확인 | 코드로만 확인 | 코드로만 확인. 방언이 ALTER TABLE을 지원한다고 알려 추가 단추가 켜진다 |
| Altibase 계열 | 코드로만 확인 | 코드로만 확인 | 코드로만 확인 | 코드로만 확인 |

- H2는 앱에 드라이버가 들어 있지 않다. 그래서 시험용 작업 공간에서만 로컬에 있던 H2 2.2 jar를 드라이버 라이브러리로 지정했다(내려받기 없음).

**남긴 것:**
- DuckDB의 저장된 테이블 외래 키 추가는 `ALTER TABLE … ADD CONSTRAINT … FOREIGN KEY`를 만든다. DuckDB 문서로는 이 문장과 ON DELETE CASCADE를 받지 않는다.
  끄려면 `ext.duckdb`에 그 능력을 알리는 값이 있어야 한다. 이 작업 범위 밖이라 따로 다룬다.
- Generic 계열의 CHECK 제약은 아래 "Generic 계열 CHECK 제약"에서 만들었다.

## Generic 계열 CHECK 제약 (2026-12-16, 작업 427, P07, `chromite/port-designer-generic-check`)

**SWT가 한 것:** `ext.generic.ui`의 `GenericTablePrimaryKeyConfigurator`는 키 대화상자(`EditConstraintPage`) 뒤에 키 객체가 `DBSTableCheckConstraint`이면
식을 넣었다. 대화상자의 종류 목록은 테이블의 `getSupportedConstraints`이고, `GenericTable`은 메타 모델의 `supportsCheckConstraints`가 참일 때만 CHECK를 넣는다.
CHECK 전용 설정기나 관리자는 없었다. 문장은 모델의 `GenericPrimaryKeyManager`가 쓴다.

**모델이 할 수 있는 것(코드와 실행으로 확인):**

| DB | 메타 모델 CHECK | 새 테이블(CREATE TABLE 안) | 저장된 테이블 추가·삭제 | 저장된 CHECK 읽기 | 디자이너 |
|---|---|---|---|---|---|
| H2 | 지원(`H2MetaModel`, 제약 클래스 `H2Constraint`) | 됨 | 됨(`ALTER TABLE … ADD/DROP CONSTRAINT`) | 됨(`INFORMATION_SCHEMA.CHECK_CONSTRAINTS`, 식은 H2가 다시 쓴 꼴 `"QTY" >= 0`) | CHECK를 내줌 |
| Altibase 계열 | 지원(`AltibaseMetaModel`, `AltibaseConstraint`) | 됨 | 됨 | 됨(`SYS_CONSTRAINTS_.CHECK_CONDITION`) | CHECK를 내줌 |
| SQLite | 없음(`SQLiteMetaModel`) | 모델에 식을 담을 객체가 없음 | SQLite에 `ADD CONSTRAINT`가 없음 | 읽지 않음(DDL 텍스트에만 있음) | CHECK를 내주지 않음 |
| DuckDB | 없음(`DuckMetaModel`) | 모델에 식을 담을 객체가 없음 | 같음 | 읽지 않음 | CHECK를 내주지 않음 |
| Dameng, DB2 for i, Mimer, Vertica | 지원(각 제약 클래스가 식을 받음) | 코드로만 확인 | 코드로만 확인 | 코드로만 확인 | CHECK를 내줌 |
| GBase 8s | 지원이라고 알림 | 관리자가 만드는 객체(`GBase8sUniqueKey`)가 식을 받지 못함 | 같음 | — | CHECK를 고르면 이유와 함께 거절(식을 버리지 않음) |

**만든 것:**
- `GenericTableDesignerDriver.getCheckConstraintClass`: 메타 모델이 CHECK를 지원하면 `GenericUniqueKey`를 돌려준다. 디자이너가 PK·UK를 만드는 클래스와 같아
  같은 관리자(`GenericPrimaryKeyManager`)가 문장을 쓴다. 새 테이블은 `CONSTRAINT 이름 CHECK(식)`을 CREATE TABLE 안에, 저장된 테이블은
  `ALTER TABLE … ADD CONSTRAINT 이름 CHECK (식)`을 쓴다. 지우기는 그 제약 클래스의 관리자(`ALTER TABLE … DROP CONSTRAINT`)다.
- `setCheckExpression`: 관리자가 메타 모델로 만든 키가 `DBSTableCheckConstraint`이면 종류를 CHECK로 바꾸고 식을 넣는다. 아니면 거절하고, 디자이너는 만든 키를 거둔다.
- `TableDesignSession.getKeyTypes`: CHECK도 고유 키와 같은 조건(관리자의 `canCreateObject`, `isNewTableOnly`)으로 내준다. 저장된 테이블을 ALTER TABLE로 바꿀 수 없는
  DB에 실패할 문장을 내지 않기 위해서다. PostgreSQL·SQL Server·MySQL/MariaDB·Oracle의 CHECK 관리자는 이 조건에서 전과 같이 내준다.
- 화면은 그대로다. 키 대화상자의 종류 목록에 CHECK가 더해지고, Keys 표와 속성 시트에 제약 클래스의 식 속성(H2·Altibase "Check clause")이 보인다.

**실행 규칙:** 저장은 이 디자이너의 기존 흐름이다. 스크립트 미리 보기에서 실행을 고르면 연결의 열린 트랜잭션을 먼저 묻고(커밋 / 롤백 / 취소), 명령마다 실행한다.
문장이 하나도 적용되지 않고 실패하면 아무것도 되돌리지 않고 변경을 그대로 둔다(고쳐서 다시 저장하거나 Don't Save로 버림). 앞 문장이 적용된 뒤 실패하면 적용한 것과 못 한 것을
알리고 테이블을 다시 읽는다(위 "저장이 중간에 실패할 때"). 사용자의 트랜잭션을 저절로 커밋하거나 롤백하지 않는다.

**확인(만든 앱, 영어·한국어, 두 번째 연결로 카탈로그 조회):**

| 확인 | SQLite 3(번들) | H2 2.2.220 | Altibase 7.3 시험 서버 |
|---|---|---|---|
| 키 대화상자의 종류 | 새 테이블: 기본 키만. 저장된 테이블: 추가 꺼짐(새 테이블에서만) | 기본 키, 고유 키, CHECK | 기본 키, 고유 키, CHECK |
| 새 테이블에 CHECK | 해당 없음 | 됨: `CONSTRAINT CHR427NEW_QTY_CHECK CHECK(QTY >= 0)`, 위반 INSERT 거부 | 됨: 같은 문장, 위반 INSERT 거부 |
| 다시 열어 읽기 | DDL로 만든 CHECK는 Keys 표에 없음(모델이 읽지 않음, 파일의 DDL에는 있음) | Keys 표에 이름과 식 | Keys 표에 이름과 식 |
| 저장된 테이블에 추가·삭제 | 해당 없음 | 됨(`ADD CONSTRAINT`, `DROP CONSTRAINT`) | 됨 |
| 실패하는 CHECK | 해당 없음 | 기존 행 위반(23513)·문법 오류(42001): 오류를 보이고 테이블은 그대로, 변경은 남음 | 기존 행 위반(201618): 같음 |

- DuckDB는 이 PC에 드라이버가 없어 실행하지 않았다. 모델이 CHECK를 지원하지 않아 디자이너가 내주지 않는 것은 코드로만 확인했다.
- PostgreSQL 새 테이블의 키 대화상자가 전처럼 CHECK를 내주고 만드는 것을 확인했다(저장하지 않음).

## SQLite 테이블 다시 만들기 (2026-12-16, 결함 430, `chromite/sqlite-rebuild-keeps-definition`)

**보고:** 저장된 SQLite 테이블에서 열을 지우면 앱이 테이블을 다시 만드는 스크립트(임시 테이블, DROP, CREATE, INSERT … SELECT)를 냈고,
그 스크립트가 테이블의 CHECK 제약을 빠뜨렸다.

**사실(고치기 전 빌드, 시험용 SQLite 파일, 실행 뒤 `sqlite_master`·행·`PRAGMA foreign_key_check`·`integrity_check` 비교):**

| 명령 | 다시 만들었나 | 잃은 것 |
|---|---|---|
| 디자이너 열 삭제 | 예 | CHECK(열·테이블), COLLATE, UNIQUE·ON CONFLICT, 생성 열(보통 열이 되어 값이 고정됨), DEFERRABLE, 모든 인덱스(부분·식 인덱스 포함), 트리거, AUTOINCREMENT 값(`sqlite_sequence`가 남은 최대 id로 내려감) |
| Object Explorer 열 삭제 | 예 | 위와 같음. 게다가 열이 지워지지 않았다(원자적 명령 묶음이라 모델에 열이 남아 CREATE TABLE에 다시 들어감) |
| Object Explorer 외래 키 삭제 | 예 | 위와 같음. 외래 키도 지워지지 않았다(같은 이유). WITHOUT ROWID 테이블은 rowid 테이블이 됨 |
| 외래 키 검사가 켜진 연결(`foreign_keys=true`)에서 위 명령 | 예 | 위에 더해, 이 테이블을 `ON DELETE CASCADE`로 참조하는 다른 테이블의 행이 모두 지워짐(DROP TABLE의 암묵적 DELETE) |
| 디자이너 열 이름 바꾸기 | 아니오(`ALTER TABLE … RENAME COLUMN`) | 없음 |
| 디자이너 열 형식·NOT NULL·기본값 | 문장 없음(저장된 열은 편집 불가, `GenericUtils.canAlterTable`) | 없음 |
| 디자이너 외래 키·키 추가·삭제 | 꺼짐(위 "Generic 계열 인덱스·외래 키") | 없음 |
| 스키마 비교의 SQLite 열·외래 키 삭제·외래 키 추가 | 같은 관리자(코드로 확인) | 위와 같음 |

- 인덱스가 빠진 까닭: 모델 DDL이 CREATE TABLE과 CREATE INDEX를 한 문장 동작에 넣었고, 드라이버는 첫 문장만 실행한다.
- 트랜잭션: 저장은 명령마다 수동 커밋 트랜잭션으로 실행하고(`AbstractCommandContext.saveChanges`), 실패하면 그 명령의 문장을 롤백한다.
  SQLite의 DDL은 트랜잭션에 들어가므로 실패한 다시 만들기는 파일을 바꾸지 않는다. 사용자의 열린 트랜잭션은 명령 전에 묻는 기존 흐름이 끝내게 한다.
  이 동작은 바꾸지 않았다.

**근본 원인:** `SQLiteTableManager.addTableRecreateActions`가 새 테이블을 Generic 메타 모델의 DDL(`DBStructUtils.generateTableDDL`)로 만들었다.
Generic 메타 모델은 CHECK, COLLATE, 생성 식, ON CONFLICT, DEFERRABLE, WITHOUT ROWID를 읽지 않으므로 모델로 만든 CREATE TABLE에는
이것들이 없다. 열 삭제까지 이 다시 만들기를 썼다. 다시 만들기 명령이 명령 집계기(`StructCreateCommand`)여서 삭제 명령을 감추고,
원자적 명령 묶음에서는 지울 열·외래 키가 아직 모델에 있었다.

**고친 것(명령마다 가는 길):**

| 명령 | 길 |
|---|---|
| 열 삭제(디자이너, Object Explorer, 스키마 비교) | SQLite의 `ALTER TABLE … DROP COLUMN`(3.35.0부터, 번들 드라이버는 3.54.1). 다시 만들지 않는다. 그 열을 인덱스·키·외래 키·CHECK·생성 열·트리거·뷰가 쓰면 SQLite가 이유와 함께 거절하고 파일은 그대로다. 3.35.0보다 낮으면 문장 없이 거절("Dropping column {0} needs SQLite 3.35 or later") |
| 열 이름 바꾸기 | 전과 같이 `ALTER TABLE … RENAME COLUMN` |
| 외래 키 삭제·추가(Object Explorer 삭제, 스키마 비교) | 저장된 CREATE TABLE 글(`sqlite_master.sql`)에서 그 외래 키 절만 빼거나(열 제약 `[CONSTRAINT 이름] REFERENCES …`, 테이블 제약 `… FOREIGN KEY …`) 테이블 제약을 더해 다시 만든다. 순서: 행을 임시 테이블에 복사(생성 열 뺌), AUTOINCREMENT 값 복사, DROP TABLE, 고친 CREATE TABLE, 행 되돌리기, `sqlite_sequence` 값 되돌리기, 임시 테이블 지우기, 저장된 글로 인덱스·트리거 다시 만들기. 뷰와 다른 테이블의 트리거는 이름으로 가리키므로 그대로다 |
| 위 다시 만들기의 거절 | 외래 키 검사가 켜져 있고 어떤 테이블(자기 자신 포함)이 이 테이블을 참조하면 거절("{0} cannot be rebuilt while foreign keys are enforced: {1} references it"): DROP TABLE이 참조하는 행에 ON DELETE 동작을 실행하고, 검사는 트랜잭션 안에서 끌 수 없다. 저장된 글에서 그 외래 키 절을 하나로 찾지 못하거나 글을 고칠 수 없을 때도 거절 |

- 한 테이블의 외래 키 변경은 한 다시 만들기 명령에 모은다(`SQLiteTableManager.addRecreateCommand`). 그 명령은 집계기가 아니다.
  외래 키 명령 자신은 저장된 테이블에서 문장을 내지 않는다.
- 글은 SQLite 토큰 규칙(문자열, `"…"`·`[…]`·`` `…` `` 식별자, 주석)으로 나누고 괄호 깊이를 센다(`SQLiteTableDefinition`). 외래 키 절의 끝은
  SQLite 문법(ON DELETE/UPDATE 동작, MATCH, [NOT] DEFERRABLE [INITIALLY …])대로 읽는다. 모델의 외래 키는 자기 열과 참조 테이블로 찾고,
  같은 것이 여럿이면 이름으로 고른다(드라이버는 열 제약의 이름을 알려 주지 않는다).
- 미리 보기는 저장 때와 같은 읽기로 만든 같은 문장이다.
- 메시지는 `SQLiteMessages`(영어·한국어).
- 다른 Generic 계열 DB(H2, DuckDB, Altibase 계열)는 이 코드를 쓰지 않는다(SQLite 번들만 고침). Cloudflare D1 테이블은 `SQLiteTable`을
  이어받아 같은 관리자를 쓴다.

**확인(만든 앱, 영어·한국어, 시험용 SQLite 파일: 열·테이블 CHECK, COLLATE NOCASE·RTRIM, DEFAULT 식, AUTOINCREMENT(지운 행으로 값이 최대 id보다 큼),
생성 열, UNIQUE … ON CONFLICT, 열·테이블 외래 키(DEFERRABLE), 인덱스·부분 인덱스·식 인덱스, 트리거, 뷰, 참조하는 자식 테이블, WITHOUT ROWID·STRICT 테이블, 행.
실행 전후를 앱 밖의 다른 SQLite 연결로 비교):**

| 명령 | 결과 |
|---|---|
| 디자이너 열 삭제 | `ALTER TABLE t430 DROP COLUMN drop_me;`. 달라진 것은 그 열과 그 값뿐 |
| Object Explorer 열 삭제 | `ALTER TABLE … DROP COLUMN`. 달라진 것은 그 열뿐 |
| Object Explorer 외래 키 삭제(테이블 제약, 열 제약, WITHOUT ROWID STRICT 테이블) | 다시 만들기. 달라진 것은 그 외래 키 절과 `pragma_foreign_key_list`의 그 줄뿐. 인덱스·트리거·`sqlite_sequence`·행·WITHOUT ROWID·STRICT 그대로, `integrity_check` ok, `foreign_key_check`는 전과 같음 |
| 외래 키 검사가 켜진 연결에서 참조되는 테이블의 외래 키 삭제 | 문장 없이 거절, 자식 행 3개 그대로 |
| 외래 키 검사가 켜진 연결에서 고아 행이 있는 테이블의 다른 외래 키 삭제 | INSERT가 실패(FOREIGN KEY constraint failed), 롤백, 파일 내용 그대로 |
| 인덱스가 쓰는 열 삭제 | SQLite가 거절(error in table t430 after drop column), 파일 내용 그대로 |
| 열 이름 바꾸기 | 전과 같이 `RENAME COLUMN` |

**남긴 것:**
- 디자이너는 저장된 SQLite 테이블의 외래 키 추가·삭제를 전처럼 꺼 둔다(위 "Generic 계열 인덱스·외래 키"). 켜는 것은 따로 정한다.
- rowid 별칭(INTEGER PRIMARY KEY)이 없는 rowid 테이블은 다시 만들면 rowid 값이 새로 매겨진다(SQLite의 VACUUM과 같다). `sqlite_stat1`의 통계도 지워진다.
- 외래 키 검사가 꺼진 연결에서 외래 키를 더하는 다시 만들기는 이미 어긋난 행을 막지 않는다(SQLite가 검사 없이 받아들이는 것과 같다).
- 스키마 비교와 Cloudflare D1, LibSQL 경로는 앱에서 돌려 보지 않았다.

## 다른 곳에서 바꾼 이름 (2026-12-20, 결함 584, `chromite/defect-584-table-designer-follows-rename`)

**보고(결함 581에서 찾음):** 디자이너를 연 채 Object Explorer에서 그 테이블 이름을 바꾸면(F2) 탭 제목과 이름 칸이 옛 이름으로 남는다.

**사실(고치기 전 빌드, PostgreSQL 17·SQL Server 2022):**
- F2로 이름을 바꾸면 모델의 같은 테이블 객체가 새 이름이 된다(`SQLObjectEditor.RenameObjectReflector`). 디자이너는 그 객체를 들고 있지만 노드의
  갱신 사건을 듣지 않아, 탭 제목·도구 설명·이름 칸·Table 탭의 이름이 다음 편집이나 저장 때까지 옛 이름이었다. 이름 칸의 옛 이름은 칸을 떠날 때
  (`renameTable`) 모델 이름과 달라 이름 바꾸기 명령으로 나갈 수 있었다.
- 변경이 있을 때 F2 뒤의 저장은 새 이름으로 나갔다(문장은 저장할 때 객체의 지금 이름으로 만든다).
- 그런데 Tables 폴더·스키마를 새로 고치면 모델은 새 객체를 읽고 노드가 그것을 가진다(`DBNDatabaseNode.reloadObject`). 그 뒤 F2는 새 객체의
  이름만 바꾸고 디자이너의 옛 객체는 옛 이름 그대로다. PostgreSQL에서 새로 고침 → F2(`t_a_r` → `t_a_q`) → 다른 테이블 `t_a_r` 만들기 →
  디자이너에서 열 형식 바꾸기·열 추가 → 저장하면 `ALTER TABLE chr_584.t_a_r …`가 그 다른 테이블로 나갔다(그 테이블에 같은 열이 없어 실패했을 뿐).

**근본 원인:** 디자이너가 열 때 받은 테이블 객체만 보고 모델(노드)의 변화를 따르지 않았다. 탭과 이름 칸은 편집·저장 때만 다시 읽고, 노드가 새 객체를
가지게 되어도 옛 객체로 저장했다.

**고친 것(`TableDesignerPanel`, `TableDesignSession`, `MainFrame`):**
- 디자이너가 내비게이터 리스너로 테이블 노드나 위 노드(스키마, 데이터베이스, 연결)의 갱신 사건을 듣고, 사건마다 `Host.designerChanged`로 탭의 제목·도구
  설명·아이콘을 다시 읽게 한다(개체 세부 정보의 `ToolDocument.TAB_PROPERTY`와 같은 일을 디자이너가 이미 가진 알림으로 한다. 고정한 탭은 핀을 그대로 둔다).
  리스너는 탭을 닫을 때 뗀다.
- 사건 뒤(`followModel`): 이름 칸은 사용자가 그 칸에 입력하는 중이 아니면 모델의 이름을 보인다. 이름 칸은 모델의 이름(디자이너 자신의 저장하지 않은
  이름 바꾸기 포함)을 보이는 칸이라 사용자의 편집을 지우지 않는다.
  - 변경이 없으면: 이름이 바뀌었거나 노드가 새 객체를 가지면 표를 다시 읽는다. 새 객체는 세션이 받는다(`TableDesignSession.followObject`, 저장 뒤
    다시 읽기와 같은 방식).
  - 변경이 있거나 칸을 편집하는 중이면: 그대로 둔다(대화상자도, 다시 읽기도 없음). 탭만 따른다. Table 탭의 이름 값은 다음에 표를 다시 읽을 때 바뀐다.
- 저장 전 검사(`TableDesignSession.checkSaveTarget`, 스크립트 전과 저장 작업 안에서): 저장된 테이블이면 그 테이블의 데이터 소스가 연결의 지금
  데이터 소스이고, 부모 컨테이너가 지금 이름으로 돌려주는 객체(`DBSObjectContainer.getChild`)가 디자이너의 객체여야 한다. 아니면(새로 고침이나 다시 연결로
  새 객체를 읽은 뒤의 변경, 지운 테이블) 문장 없이 거절하고 변경은 남긴다: "'{0}' was read again or dropped elsewhere after these changes were made.
  They are not saved, so that no other table is changed. Close the designer and open the table again."(한국어도). 같은 객체의 이름 바꾸기(F2, 디자이너)는
  캐시의 이름도 바꾸므로 통과한다. 새 테이블(아직 DB에 없음)은 검사하지 않는다. 스키마·데이터베이스가 새로 읽힌 때와 서버의 테이블은 아래
  "저장할 테이블을 서버에 묻기"가 본다.

**확인(이 브랜치 빌드, scratch 작업 공간·설정·데이터 폴더, 앱 안 테스트 에이전트, PostgreSQL 17·SQL Server 2022, scratch 객체 `chr_584`(끝에 지움)):**

| 경우 | 고치기 전 | 고친 뒤 |
|---|---|---|
| 변경 없이 F2(`t_a` → `t_a_r`) | 탭 `t_a [Design]`, 이름 칸·Table 탭 `t_a` | 탭 제목·도구 설명, 이름 칸, Table 탭이 `t_a_r`(PostgreSQL·SQL Server) |
| 다시 F2로 되돌리기(`t_a`) | 같음 | 모두 `t_a`. 고정한 탭은 핀이 남음 |
| 열 형식(PG)·설명(SQL Server) 변경과 새 열이 있을 때 F2, 옛 이름 `t_a`로 다른 테이블을 만든 뒤 저장 | 탭은 옛 이름, 저장은 새 이름으로 나감 | 탭 `t_a_r … *`, 변경 그대로(대화상자 없음). 저장 스크립트는 `ALTER TABLE chr_584.t_a_r …`, SQL Server는 `sp_addextendedproperty … N't_a_r'`·`ALTER TABLE chr_584.dbo.t_a_r ADD …`. 카탈로그에서 `t_a_r`에만 반영, 다른 `t_a`는 그대로 |
| 디자이너 자신의 이름 바꾸기와 저장 | 트리·탭 따름 | 같음(`ALTER TABLE … RENAME TO t_a_own`, `sp_rename … N't_a_own'`) |
| 변경 없이 Tables 폴더 새로 고침 뒤 F2 | 디자이너가 옛 객체를 들고 탭·이름 그대로 | 디자이너가 노드의 새 객체를 받고 F2 뒤 탭·이름이 따름 |
| 변경이 있을 때 새로 고침 → F2 → 옛 이름의 다른 테이블 → 저장 | `ALTER TABLE chr_584.t_a_r …`가 다른 테이블로 나감 | 스크립트 전에 거절, 변경 남음, 다른 테이블 그대로 |
| 변경이 있을 때 연결 끊기·연결 → 저장(SQL Server) | 확인하지 않음 | 거절, 변경 남음, DB 그대로 |
| 새 테이블 만들기·저장·F2 | — | 저장 뒤 노드를 따르고 F2 뒤 탭이 바뀜 |
| 디자이너를 닫은 뒤 F2 | — | 내비게이터 리스너가 하나 줄고(3 → 2), 닫은 뒤 F2 두 번에 로그 예외 없음 |

**남긴 것:**
- 변경이 있을 때 노드가 새 객체를 가지게 되면(새로 고침·다시 연결) 탭은 디자이너가 편집하는 옛 객체의 이름을 보인다(저장은 거절).
- 이름 칸이나 표의 칸에 입력하는 중의 다른 곳 이름 바꾸기는 앱에서 돌려 보지 않았다(포커스가 필요해서). 코드로만 확인했다.

## 연결을 끊었다 다시 연결하면 (2026-12-20, 결함 592, `chromite/defect-592-designer-er-after-reconnect`)

**보고:** 테이블 디자이너와 ER 다이어그램 문서는 연결을 끊었다 다시 연결해도 연 객체를 그대로 들고 있다(결함 585에서 개체 세부 정보만 고침).

**사실(고치기 전 빌드, PostgreSQL 17·SQL Server 2022, scratch 객체 `chr_592`):**
- 연결을 닫으면 모델은 데이터 소스를 버리고 그 아래 노드를 모두 버린다. 다시 연결하면 새 데이터 소스, 새 노드, 새 객체를 만든다. 디자이너는 닫힌 연결의
  옛 테이블 객체를 계속 들고, 끊긴 동안에도 표의 칸·이름 칸·추가 단추가 켜져 있었고 안내가 없었다.
- 변경 없이 다시 연결한 디자이너도 옛 객체를 들고 있어, 그 뒤 편집하고 저장하면 584의 "다시 읽었거나 지웠습니다" 거절이 났다(디자이너를 다시 열기
  전에는 쓸 수 없고, 거절 문구는 원인과 맞지 않음).
- 변경이 있는 디자이너의 스크립트 생성은 끊긴 동안에도 켜져 스크립트를 보였다.
- 닫힌 사이에 지운 테이블의 디자이너는 옛 테이블을 그대로 보였다.
- **저장하지 않은 새 테이블:** 다시 연결한 뒤 저장이 거절되지 않았다. 584의 검사가 새 테이블을 건너뛰어 미리 보기에
  `CREATE TABLE chr_592.newtable (column1 varchar NULL)`(SQL Server `CREATE TABLE chr_592.dbo.NewTable …`)의 실행 단추가 나왔다(확인에서는 취소함).
  저장은 닫힌 연결의 실행 문맥으로 문장을 보내려 했다.

**근본 원인:** 디자이너 세션(`TableDesignSession`)은 열 때 받은 테이블 객체와 그 연결의 실행 문맥·명령 문맥에 묶여 있고, 디자이너는 연결 노드의
닫힘·열림을 듣지 않았다. 결함 585가 개체 세부 정보 문서에 넣은 "노드의 자리로 다시 찾기"가 디자이너에는 없었다.

**고친 것(`DocumentNodeBinding`, `TableDesignerPanel`, `TableDesignSession`):**
- 디자이너가 테이블 노드의 자리(연결 ID와 연결 노드 아래의 노드 ID 경로)를 들고 있다(`DocumentNodeBinding`, 개체 세부 정보·ER 다이어그램과 같은 코드). 연결이 닫히면
  알림을 받고, 연결이 열리면 작업 스레드에서 그 자리를 따라 새 노드를 찾는다. 연결이 닫혀 있으면 찾지 않는다(연결 노드의 자식을 읽으면 연결하므로).
- 세션의 객체가 연결의 지금 데이터 소스의 것인지(`TableDesignSession.isCurrent`)를 편집 조건에 더했다: 아니면 칸·이름 칸 편집, 추가, 삭제, PK 확인란,
  키 종류가 모두 꺼진다. 스크립트 생성과 되돌리기도 꺼진다(옛 객체를 읽으면 연결이 다시 열린다). 저장 단추는 변경이 있으면 그대로 켜 두고, 누르면 문장
  없이 거절하며 이유를 보인다. 닫히는 순간 편집 중이던 칸은 취소하고, 그때 들어온 편집은 버린다.
- 도구 막대 아래 안내 줄(`AccessNoticeBar`): 변경이 없으면 "Not connected to pg."(개체 세부 정보와 같은 문구). 변경이 있으면 "The connection pg was closed
  after these changes to 't_b' were made. They can't be saved: close the designer and open the table again."(한국어 "이 변경을 한 뒤 pg 연결이 닫혔습니다.
  't_b'의 변경은 저장할 수 없습니다. 디자이너를 닫고 테이블을 다시 여십시오."). 다시 연결한 뒤 그 자리에 테이블이 없으면 "t_drop is no longer in pg.",
  찾기가 실패하면 그 오류. 584의 "다시 읽었거나 지웠습니다"는 연결된 채 노드가 새 객체를 가진 변경에도 안내 줄에 보인다.
- 다시 연결한 뒤 변경이 없으면 세션이 새 테이블 객체로 다시 열린다(`TableDesignSession.reopen`: 실행 문맥, 명령 문맥, 속성 원본, 필터, 드라이버 부분을
  `open`과 같이 새로 만듦). 표를 다시 읽고 안내 줄이 사라진다. 변경이 있으면 변경을 그대로 둔다(대화상자 없음).
- 저장 전 검사(`checkSaveTarget`)는 새 테이블을 포함한 모든 테이블에서 먼저 연결의 데이터 소스를 보고, 다르면 위 문구로 거절한다. 그 뒤 저장된 테이블만
  584의 이름 검사를 한다.
- 디자이너를 닫으면 자리 기억의 리스너도 뗀다.
- 개체 세부 정보(`ObjectDetailsPanel`, 결함 585)에 있던 같은 규칙을 `DocumentNodeBinding`으로 옮겨, 세 문서가 한 코드를 쓴다
  ([swing-explorer-productivity.md](swing-explorer-productivity.md) "연결을 다시 열면 문서가 새 노드를 따른다").

**확인(이 브랜치 빌드, scratch 작업 공간·설정·데이터 폴더, 앱 안 테스트 에이전트, PostgreSQL 17·SQL Server 2022, scratch 객체 `chr_592`(끝에 지움)):**

| 경우 | 고치기 전 | 고친 뒤 |
|---|---|---|
| 변경 없는 디자이너, 끊은 동안 | 옛 객체, 칸·추가 켜짐, 안내 없음 | 안내 "Not connected to pg."/"ms", 칸·이름 칸·추가·삭제 꺼짐, 그때의 편집은 버려짐 |
| 변경 없는 디자이너, 다시 연결 | 옛 객체(모델의 객체와 다름), 편집 뒤 저장은 584 문구로 거절 | 모델의 새 객체와 같은 객체, 안내 없음, 편집 켜짐. 설명 편집 → 저장 → `COMMENT ON COLUMN chr_592.t_a.name IS 'saved by 592'`·`sp_addextendedproperty … N't_a', 'column', N'name'`가 카탈로그에 반영 |
| 변경 있는 디자이너, 끊은 동안·다시 연결 뒤 | 스크립트 켜짐, 저장은 584 문구로 거절 | 변경 그대로, 안내 줄과 저장 거절이 "connection … was closed" 문구, 스크립트·되돌리기 꺼짐, 카탈로그 그대로 |
| 저장하지 않은 새 테이블, 다시 연결 뒤 저장 | 미리 보기에 `CREATE TABLE …` 실행 단추 | 문장 없이 거절, 같은 안내 |
| 닫힌 사이에 다른 연결로 지운 테이블 | 옛 테이블을 그대로 보임 | "t_drop is no longer in pg."(SQL Server "ms"), 편집 꺼짐 |
| 다이어그램의 Design(다시 연결 뒤) | 옛 객체로 디자이너가 열림 | 다이어그램이 새 객체를 들고 있어 새 객체로 열림 |
| 문서를 닫은 뒤 | 디자이너 리스너만 | 열린 동안 문서마다 `DocumentNodeBinding` 리스너 하나, 모두 닫으면 2개(탐색기·등록된 서버)로 돌아감 |
| 한국어 화면 | — | 안내 "pg에 연결되어 있지 않습니다.", 변경 있음 문구, 저장 거절 대화상자 |

작업 공간 로그의 예외는 위 저장 거절뿐이었다.

**남긴 것:**
- 연결이 닫힌 뒤의 변경은 옮겨 담지 않는다. 디자이너를 닫고 테이블을 다시 열어 다시 편집해야 한다.
- 변경이 없는 디자이너의 다시 열기는 연결이 열릴 때 한 번 읽는다. 표의 칸에 입력하는 중에 다시 연결된 경우는 앱에서 돌려 보지 않았다(포커스가 필요해서).

## 저장된 기본 키의 열 바꾸기 (2026-12-20, 결함 609, `chromite/defect-609-designer-pk-clustering`)

**보고(결함 600에서 찾음):** PK 확인란으로 저장된 기본 키의 열을 바꾸면 디자이너가 키를 지우고 다시 만드는데, 다시 만든 SQL Server 키가 서버의 기본
클러스터형을 따른다.

**사실(고치기 전 빌드, SQL Server 2022, scratch 객체 `chr_609`):** 다시 만드는 문장은 늘 `ADD CONSTRAINT … PRIMARY KEY (열)`이었다.
- 힙(클러스터형 인덱스 없음)의 비클러스터형 기본 키는 `sys.indexes`에서 클러스터형이 되었다(알림 없음).
- 다른 클러스터형 인덱스나 클러스터형 고유 키가 있는 테이블의 비클러스터형 기본 키는 서버 규칙(클러스터형이 이미 있으면 기본 키는 비클러스터형)으로
  비클러스터형으로 남았다. 클러스터형 고유 키도 그대로였다.
- 내림차순 열(`a DESC`)은 오름차순이 되었다.
- 파티션된 테이블에서 `PRIMARY`에 있던 비클러스터형 기본 키는 `ON`이 없어 테이블의 구성표에 만들려다 1908로 실패했다. 앞의 `DROP`은 실행되어 테이블에
  기본 키가 없이 남았다(부분 저장 알림).
- 채우기 비율 80은 0(서버 기본)이 되었다.

**근본 원인:** `TableDesignSession.setPrimaryKeyColumn`이 저장된 키를 지운 뒤 새 키를 빈 객체로 만들었다(`createChild`가 관리자에 복사 원본 없이
`createNewObject`). 새 SQL Server 키는 인덱스가 없어, 키의 형식 글(`getAddConstraintTypeClause`)·놓인 곳(`getNestedDeclaration`)·열 방향이 모두
"인덱스를 모르는 새 키"로 쓰였다. 고유 키의 열은 디자이너에서 바꿀 수 없어(지우고 새로 더함) 다시 만드는 길은 기본 키의 PK 확인란 하나다.

**고친 것:**
- 디자이너(`TableDesignSession`): 다시 만드는 키를 옛 키를 복사 원본(`copyFrom`)으로 넘겨 만든다. 키 대화상자와 키가 없던 테이블의 PK 확인란은 전처럼
  원본 없이 만든다.
- SQL Server 모델(`ext.mssql`): 같은 테이블의 저장된 키를 원본으로 받은 새 키가 그 키의 인덱스를 든다. 그 키의 선언은 옛 키의 클러스터형과 놓인 곳을
  쓰고, 디자이너가 더한 열은 옛 인덱스에서의 방향을 가진다
  ([mssql-schema-ddl.md](mssql-schema-ddl.md) "키의 클러스터형"의 "다시 만드는 키").
- PostgreSQL, MySQL, MariaDB의 키 관리자는 복사 원본에서 설명만 가져온다(아래 "다시 만드는 키의 설명"). 다른 DB의 키 관리자는 쓰지 않는다.

**확인(이 브랜치 빌드, scratch 작업 공간·설정·데이터 폴더, 앱 안 테스트 에이전트, SQL Server 2022·PostgreSQL 17·MariaDB 11, scratch 객체 `chr_609`(끝에 지움)).
PK 확인란 → 저장 → 미리 보기 실행, 다른 연결에서 `sys.indexes`·`sys.index_columns`:**

| 테이블 | 고치기 전 | 고친 뒤 |
|---|---|---|
| 힙, 비클러스터형 기본 키(`id`) + `v` | `PRIMARY KEY (id,v)` → CLUSTERED | `PRIMARY KEY NONCLUSTERED (id,v)` → NONCLUSTERED, 힙 그대로 |
| 다른 클러스터형 인덱스, 비클러스터형 기본 키(채우기 비율 80) + `w` | NONCLUSTERED, 채우기 비율 0 | `NONCLUSTERED` 명시, NONCLUSTERED, 채우기 비율 0 |
| 클러스터형 고유 키 `code DESC`, 비클러스터형 기본 키 + `k` | 둘 다 그대로 | 같음(`NONCLUSTERED` 명시) |
| 클러스터형 기본 키 `a DESC` + `b` | `(a,b)`: `DESC` 사라짐 | `PRIMARY KEY (a DESC,b)` → `a DESC,b` |
| 파티션된 테이블, `PRIMARY`의 비클러스터형 기본 키 + `customer` | 1908, 키 없이 남음 | `PRIMARY KEY NONCLUSTERED (id,customer) ON [PRIMARY]` → `PRIMARY`에 만들어짐 |
| 기본 키 없는 힙 + `id`(새 키) | — | `PRIMARY KEY (id)` → CLUSTERED(서버 기본, 전과 같음) |
| 다시 연결한 뒤 열 빼기(힙, 내림차순 키) | — | `PRIMARY KEY NONCLUSTERED (id)`, `PRIMARY KEY (a DESC)` |
| 저장 전에 두 번 바꾸기(열 더하고 빼기) | — | `PRIMARY KEY NONCLUSTERED (id,v)` |
| PostgreSQL·MariaDB 기본 키에 열 더하기 | 스크립트 | 바이트 단위로 같음 |

디자이너의 Keys 표는 다시 만든 키(저장 전)의 Clustered를 옛 키의 값으로 보인다(전에는 빈칸). 저장한 뒤의 트랜잭션은 열려 있지 않았다.

**남긴 것:**
- 채우기 비율 같은 인덱스 옵션과 파티션과 관계없는 키의 파일 그룹은 키 선언이 쓰지 않아 다시 만든 키에 남지 않는다(테이블 DDL과 같은 한계).
- 저장된 고유 키의 열 구성은 디자이너에서 바꿀 수 없다(아래 "남긴 것"). 지우고 새로 더한 고유 키는 새 키라 서버의 기본(비클러스터형)을 따른다.

## 저장할 테이블을 서버에 묻기 (작업 1087, 2026-12-28)

- 증상: 디자이너에 저장하지 않은 변경이 있는 동안 다른 곳에서 테이블의 이름을 바꾸고 옛 이름으로 다른 테이블을 만들면, 저장이 그 다른 테이블을 바꾸었다. 탐색기를 새로 고치지
  않았으면 모든 DB에서, 데이터베이스를 새로 고친 뒤에는 SQL Server와 PostgreSQL에서, 연결을 새로 고친 뒤에는 SQLite를 뺀 DB에서 그랬다.
- 원인: 저장 전 검사가 테이블의 옛 부모에게만 물었다. 새로 읽혀 바뀐 스키마는 옛 테이블을 그대로 갖고 있고, 아무도 새로 고치지 않았으면 모델은 바뀐 것을 모른다.
- 검사(`TableDesignSession.checkSaveTarget`, 스크립트 전과 저장 작업 안에서): 하나라도 아니면 문장 없이 거절하고 변경은 남긴다.
  1. 테이블이 부모의 지금 객체이고, 스키마·데이터베이스도 저마다 부모의 지금 객체다. 아니면 "다시 읽었거나 지웠습니다" 문구다.
  2. 서버에서 그 이름의 테이블을 읽어 같은 테이블인지 본다(`JDBCTable.isSameOnServer` → `JDBCStructLookupCache.isSameOnServer`). 읽은 것은 캐시에 넣지 않는다: 저장할 변경이
     캐시의 객체에 묶여 있다. 아니면 "이 변경을 한 테이블이 아닙니다" 문구다.
- 같은 테이블의 판단: 객체 번호가 있으면(SQL Server, PostgreSQL, Oracle) 번호로 본다. 없으면 디자이너가 읽은 열이 이름으로 모두 있어야 한다. 다른 곳에서 열을 더한 것은 막지 않고,
  열을 지운 것은 거절한다.
- 테이블과 열의 객체는 저장까지 서버의 이름을 지키므로, 저장하지 않은 새 이름은 이 검사에 영향이 없다.
- 데이터베이스나 연결을 새로 고치기만 해도 SQL Server와 PostgreSQL에서 저장을 거절한다. 다른 DB와 같고, 안내 줄이 이미 같은 말을 한다.
- 확인: SQL Server 2022, PostgreSQL, MySQL 8.4, MariaDB 11.8, Oracle, SQLite에서 새로 고침(없음, 스키마, 데이터베이스, 연결)마다 이름이 바뀐 테이블, 지우고 다시 만든 테이블, 디자이너와
  탐색기의 이름 바꾸기, 다른 곳에서 더하거나 지운 열로 저장하고 카탈로그를 봄.
- 남은 것: MySQL, MariaDB, SQLite에서 열 이름이 모두 같은 다른 테이블은 가려내지 못한다. 검사와 첫 문장 사이에 바뀐 것도 막지 못한다. 테이블을 하나씩 읽을 수 없는 DB는
  1만 본다. 이름으로 찾지 못하면 목록 전체에서 한 번 더 찾는다(작업 1093,
  [swing-explorer-object-actions.md](swing-explorer-object-actions.md) "바꿀 테이블을 서버에 묻기").

## 테이블의 새 이름은 저장까지 디자이너에만 (작업 1101, 2026-12-28)

- 증상: 디자이너에서 테이블의 이름만 바꾸고 저장하지 않으면 앱 전체가 새 이름을 썼다. 결과 표의 `SELECT`, 행 수, 새로 고침, DDL 탭, 내보내기, Object Explorer의 하위 항목이 없는 테이블을 찾아 실패했고,
  그 이름의 다른 테이블이 있으면 그 테이블을 읽었다. 이름을 바꾼 뒤 처음 읽는 메타데이터도 같아서, MySQL·MariaDB에서 외래 키를 더하는 것과 SQLite에서 외래 키를 함께 지우는 것이 문장 없이 실패했다.
- 원인: 테이블 객체는 앱 전체가 함께 쓰는데 디자이너가 그 이름을 저장 전에 바꾸었다.
- 구조
  - `DBEObjectRenamer.OPTION_RENAME_LAST`: 이 선택을 준 이름 바꾸기 명령(`DBECommandRename.isRunLast`)은 모델을 바꾸지 않고, 저장이 그 문장을 실행한 뒤에야
    (`ObjectRenameCommand.updateModel`) 이름·캐시·탐색기 노드를 바꾼다. 저장에서 다른 모든 명령 뒤에 나간다(`LastRenames`). 그래서 다른 문장은 모두 서버의 이름을 쓴다.
  - 화면(탭 제목, 이름 칸, Table 탭, 대화상자, 새 키와 인덱스의 제안 이름)은 새 이름을 보인다(`TableDesignSession.getName`).
  - 새 이름은 명령 문맥에서 읽으므로 되돌리기와 저장하지 않고 닫기가 아무것도 남기지 않는다. 같은 테이블을 연 다른 창은 서버의 이름을 보인다.
- 새 이름이 비었는지 저장의 첫 문장 전에 본다(`TableDesignSession.checkNewName`). 이름 바꾸기가 마지막이라, 보지 않으면 다른 문장이 모두 적용된 뒤에 거절된다.
  - 스키마 안의 이름을 서버에 묻는다(`DBSStructureAssistant`). 테이블과 이름을 나누는 개체의 종류는 드라이버가 정한다(`TableDesignerDriver.getTableNamespaceTypes`).
    Oracle은 뷰·시퀀스·시노님·저장 프로그램·형식, PostgreSQL은 뷰·구체화된 뷰·형식, 나머지는 테이블과 뷰(MariaDB는 시퀀스도)다.
  - 이름 찾기가 모르는 개체는 그 이름 하나를 서버에 바로 묻는다(`TableDesignerDriver.isTableNameUsedOnServer`, 작업 1122). PostgreSQL은 `pg_class` 전체(시퀀스와 인덱스도), SQL Server는 스키마의 모든
    개체(`sys.all_objects`: 뷰, 저장 프로그램, 시퀀스, 제약, 트리거), SQLite는 인덱스다.
  - 이미 읽어 둔 목록은 보지 않는다. 그 목록에는 그사이 지운 개체가 남아 있을 수 있다.
  - 대소문자만 바꾸는 이름은 자기 자신으로 본다. SQLite만 거절한다(서버가 받지 않는다). 같은 저장이 바꾸거나 지우는 키와 인덱스의 이름이면 묻지 않는다.
  - 답이 없거나 읽지 못하면 거절하지 않고 저장을 계속한다. 이름이 겹치면 서버가 마지막 문장을 거절한다.
- 저장이 중간에 실패하면 모델은 서버의 이름을 지키고, 새 이름은 저장하지 않은 변경으로 남는다(`KeptName`, `readSaved`). 다른 변경은 전처럼 버린다. 마지막 문장의 응답을 잃어 이름이 바뀌었는지 모르면 남기지 않는다.
- 이름을 정하지 않은 개체에는 서버가 옛 테이블 이름으로 이름을 짓는다. 이름 바꾸기가 뒤에 나가기 때문이다(PostgreSQL `serial` 열의 시퀀스 `t_c_seq`, SQL Server 기본값 제약 `DF__t__…`). 이미 있던 것과 같다: 서버는
  테이블의 이름을 바꿀 때 이 이름들을 바꾸지 않는다. 디자이너가 제안하는 키와 인덱스의 이름은 새 이름을 쓴다.
- 확인: SQL Server 2022, PostgreSQL, MySQL 8.4, MariaDB 11.8, Oracle, SQLite에서 새 이름의 테이블이 있을 때와 없을 때 이름을 바꾼 채 행 수, DDL, 탐색기, 새로 고침이 원래 테이블을 읽는지(결과 표의 거르기와 정렬, Generate SQL, 내보내기, Agent는 PostgreSQL과 MySQL),
  열·키·외래 키·인덱스의 변경과 함께 저장한 결과, 중간에 실패한 저장, 이미 쓰는 이름을 확인했다. 대소문자를 가리지 않게 설정한 MySQL 서버(`lower_case_table_names` 1, 2)에서는 확인하지 않았다.

## 열·키·인덱스의 새 이름도 저장까지 디자이너에만 (작업 1127·1080, 2026-12-28)

- 증상: 디자이너에서 두 열의 이름을 맞바꾸고 저장하지 않으면, 열려 있던 결과 표가 오류 없이 다른 열에 썼다. 키 열을 맞바꾸면 다른 행에 썼다. 두 이름을 맞바꾼 저장은 서버가 거절했다.
- 원인: 열 객체도 앱 전체가 함께 쓰는데 디자이너가 그 이름을 저장 전에 바꾸었다. 결과 표는 문장을 만들 때 열의 이름을 묻는다.
- 구조
  - 디자이너의 모든 이름 바꾸기가 `OPTION_RENAME_LAST`다. 모델은 저장까지 서버의 이름을 지키고, 화면은 명령 문맥의 새 이름을 보인다(`TableDesignSession.getName`). 표, 속성 시트, 키·인덱스·외래 키 대화상자,
    제안 이름이 모두 이것을 쓴다.
  - `LastRenames`가 저장의 끝을 정한다. 이름 바꾸기가 없으면 문장과 순서는 전과 같다.

| 순서 | 문장 |
|---|---|
| 1 | 다른 모든 변경. 열을 서버의 이름으로 쓴다 |
| 2 | 열·키·인덱스의 이름 바꾸기. 새 이름을 가진 개체가 그 이름을 내놓은 뒤에 온다(`b→x`, `c→b`) |
| 3 | 이름 바꾸기 뒤에야 되는 변경: 바뀐 열의 옛 이름을 받는 새 열, 그 새 열을 쓰는 키와 인덱스, 사용자가 적은 식이 새 이름을 쓰는 CHECK·생성 열·기본값 |
| 4 | 테이블의 이름 바꾸기 |

- **서로 이름을 맞바꾸면**(`a→b`, `b→a`, 셋 이상도) 한 열이 임시 이름을 거친다(`RenameCycleCommand`): `a→chromite_tmp_1`, `b→a`, `chromite_tmp_1→b`. 모든 DB에서 같고 미리 보기에 그대로 보인다.
  - 임시 이름은 테이블의 개체와 같은 저장의 새 이름에 없는 번호를 고른다. 미리 보기와 저장이 같은 이름을 쓰고, 저장할 때 그 이름이 쓰이고 있으면 다른 이름을 고르지 않고 거절한다. 14자라 모든 서버의 길이 제한 안이다.
  - 맞바꾸기는 명령 하나다. 저장은 명령마다 커밋하므로 저장 전체는 어느 DB에서도 한 단위가 아니지만, PostgreSQL·SQL Server·SQLite에서 맞바꾸기는 모두 되거나 하나도 되지 않는다. MySQL·MariaDB·Oracle은 DDL마다 커밋해서
    중간에 멈추면 임시 이름이 서버에 남을 수 있다.
- **저장이 중간에 멈추면** 남은 새 이름은 모두 저장하지 않은 변경으로 남는다(`KeptName`). 알림은 서버의 지금 이름과 새 이름을 적는다(`chromite_tmp_1 → b`). 그대로 다시 저장하면 이어진다. 마지막 문장의 답을 잃어
  이름이 바뀌었는지 모르면 남기지 않는다.
- **첫 문장 전에 거절하는 것** (`AbstractCommandContext.createValidateOptions`, `checkNewChildNames`)
  - 저장이 끝나면 두 개체의 이름이 같아지는 변경.
  - 사용자가 적은 식에 이름을 바꾼 열의 옛 이름이 있고, 저장 뒤에 그 이름의 열이 없을 때. 맞바꾸기처럼 옛 이름이 다른 열의 새 이름이기도 하면 화면에 보이는 열을 뜻한다.
  - 한 번에 되는 순서가 없는 변경: 이름을 바꾼 열과 그 옛 이름을 받는 새 열을 함께 쓰는 인덱스. 새 이름을 먼저 저장하라고 알린다.
- 식의 이름은 방언의 토큰으로 찾고(문자열과 주석은 뺌) 식을 고치지 않는다(`DesignerCommandContext`). 예약어, 함수, 한정자가 붙은 이름처럼 열인지 모르는 낱말로는 거절하지 않고 서버에 맡긴다.
- **서버가 거절하는 이름 바꾸기**: 다른 개체가 그 열을 식에 쓰면 두 DB가 거절한다. 이름 바꾸기가 뒤에 나가므로 다른 변경은 이미 적용된 뒤다. 미리 알지 못하고, 새 이름은 저장하지 않은 변경으로 남는다.

| 열을 쓰는 것 | MySQL | SQL Server | PostgreSQL·MariaDB·Oracle·SQLite |
|---|---|---|---|
| CHECK, 생성(계산) 열 | 거절 | 거절 | 됨(식도 바뀜) |
| 식 인덱스, 식 기본값 | 거절 | 해당 없음 | 됨 |
| 인덱스·통계의 필터 | 해당 없음 | 거절 | 됨 |
| 외래 키, 뷰, 트리거, `INCLUDE` 열 | 됨 | 됨 | 됨 |

- MySQL·MariaDB에서 이름과 형식을 함께 바꾸면 `MODIFY COLUMN 옛이름 …` 뒤에 `CHANGE 옛이름 새이름 …`이 나간다. 새 인덱스나 외래 키가 새 형식을 써야 할 수 있어 형식이 먼저다. 줄이는 열의 검사
  ([mysql-narrowed-columns.md](mysql-narrowed-columns.md))는 서버의 이름으로 센다.
- 열려 있는 결과 표는 저장한 뒤에도 같은 열과 행에 쓴다. 그사이 테이블을 새로 고쳤으면 저장을 거절한다([swing-grid-editing.md](swing-grid-editing.md) "읽은 뒤 바뀐 열").
- 이름 바꾸기를 하위 개체의 명령보다 앞에 두던 규칙(작업 1092)은 지웠다. 저장의 끝에서 바꾸지 않는 이름 바꾸기는 탐색기의 Rename뿐이고, 그 문맥에는 다른 개체의 명령이 없다.
- 알려진 한계: 결과 그리드의 저장과 보안 페이지는 서버에 같은 테이블인지 묻지 않는다(위 "저장할 테이블을 서버에 묻기"). 열어 둔 동안 다른 테이블이 그 이름을 받으면 그 테이블에 쓴다.
- 남은 것: MySQL·MariaDB에서 `AUTO_INCREMENT` 열에 새 기본 키를 만들면서 그 열의 이름과 다른 성질(설명, 형식)을 함께 바꾸면 두 문장이 모두 `PRIMARY KEY`를 써서 둘째 문장이 거절된다(1068). 첫 문장은 적용되고 새 이름은
  저장하지 않은 변경으로 남아, 다시 저장하면 끝난다.
- 확인: SQL Server 2022, PostgreSQL, MySQL 8.4, MariaDB 11.8, Oracle, SQLite에서 이름 바꾸기, 맞바꾸기, 사슬, 옛 이름을 받는 새 열, 열 지우기·키·인덱스·CHECK·기본값과 함께 한 저장, 중간에 멈춘 저장, 저장 전·뒤의 결과 표가
  맞는 열과 행에 쓰는지와 되돌리기 스크립트를 카탈로그와 행으로 확인했다. 표의 서버 거절도 여섯 서버에서 잰 것이다.

## 고친 열을 지우기 (작업 1103, 2026-12-28)

- 증상(26.4.4까지): 저장된 열이나 키, 인덱스의 이름이나 성질을 바꾼 뒤 저장하지 않고 그것을 지우면, 저장은 성공했다고 하고 아무 문장도 보내지 않았다. 열은 서버에 남았다.
- 원인: 한 개체의 명령을 합칠 때 삭제(`DBECommandDeleteObject.merge`)가 앞의 명령을 가리지 않고 함께 없앴다. 이번 저장에서 만든 개체에는 맞지만 서버에 있는 개체에는 아니다.
- 고침: 서버에 있는 개체의 삭제는 앞의 명령만 없애고 남는다(`AbstractCommandContext`의 합치기). 문장은 서버의 이름으로 쓴 삭제 하나다. 이번 저장에서 만든 개체를 지우면 전처럼 아무 문장도 나가지 않는다.
- 새 개체인지는 `isPersisted`와 앞의 생성 명령을 함께 보고 정한다. SQL Server의 CHECK는 만들기 전에도 저장된 개체라고 답한다.
- 삭제를 되돌리면 앞의 변경이 다시 나온다. 합치기는 명령 목록을 그대로 두고 저장할 문장을 정할 때마다 다시 한다.
- 고친 뒤 지우는 두 명령이 한 묶음에 들어가는 곳은 디자이너뿐이다. 탐색기의 삭제, Schema Compare, 데이터 전송은 개체마다 새 묶음에서 지운다.
- 삭제가 서버의 이름으로 나가는 것은 디자이너가 모델의 이름을 저장까지 바꾸지 않기 때문이다(`DBEObjectRenamer.OPTION_RENAME_LAST`). 이 옵션 없이 이름을 바꾸고 같은 묶음에서 지우면 새 이름으로 나가 서버가 거부한다. 그렇게 부르는 곳은 없다.
- 확인: SQL Server 2022, PostgreSQL 17, MySQL 8.4, MariaDB 11.8, Oracle, SQLite에서 디자이너로 이름, 형식, 주석을 바꾼 열과 새 개체를 지우고 저장해 서버를 봄. 이름을 바꾼 인덱스는 PostgreSQL, MySQL, MariaDB, 이름을 바꾼 키는
  PostgreSQL에서 확인함(다른 DB는 격자에서 그 이름을 바꿀 수 없다). 지운 이름을 새 열이 바로 받는 경우, 되돌리기와 다시 하기, 원자 묶음도 봄.

## Oracle의 NUMBER (작업 1168, 2026-12-29)

- 증상: 디자이너에서 새 열의 형식에 `NUMBER`를 적으면 `NUMBER(38,0)`이 되어, 나중에 넣는 소수가 오류 없이 반올림되었다. 26.4.4까지의 앱도 같은 코드다. 같은 원인으로
  - 저장된 `NUMBER(10,2)` 열에 `NUMBER`나 `NUMBER(10)`을 적어도 `NUMBER(10,2)`였다. 스키마 비교도 `NUMBER(10,2)`를 `NUMBER`로 바꾸지 못하고 매번 같은 차이를 냈다.
  - `NUMBER(5,-1)`은 `NUMBER(5)`가 되었다. 저장된 그런 열도 `NUMBER(5)`로 보였고, NOT NULL만 바꿔도 형식이 바뀌었다. 테이블 복사도 `NUMBER(5,0)`을 만들었다.
- 원인: 새 열의 정밀도와 소수 자릿수는 "모름"이 아니라 0이고, 적은 글에 자릿수가 없으면 열이 가진 값을 그대로 두었다. 공통 코드는 "모름"을 -1로 적어서 소수 자릿수 -1과 구별하지 못한다.
- 규칙: 적은 대로 만든다(`OracleTableColumn.setNumberType`).

| 적은 글 | 만드는 형식 |
|---|---|
| `NUMBER`, `NUMBER(*)` | `NUMBER`(소수를 모두 담음) |
| `NUMBER(10)` | `NUMBER(10,0)` |
| `NUMBER(*,2)` | `NUMBER(*,2)` |
| `NUMBER(5,-2)`, `NUMBER(5,-1)` | 적은 대로 |
| `DECIMAL` | `DECIMAL`(Oracle에서는 정수다) |
| `FLOAT(20)` | `FLOAT(20)` |

- 칸에 따로 적을 때: 형식이 `NUMBER`이고 정밀도에 10을 적으면 `NUMBER(10)`, 소수 자릿수에 0을 적으면 `NUMBER(38,0)`이다. 저장된 `NUMBER`는 소수 자릿수 칸이 127이다(카탈로그에 값이 없어서 형식의
  값이 보인다). 정밀도를 적으면 그 127을 지운다. 그대로 두면 `NUMBER(10,127)`이 되어 거의 아무 값도 담지 못한다.
- 그대로 둔 것
  - 저장된 `NUMBER(*,s)`와 `INTEGER`는 전처럼 `NUMBER(38,s)`로 보이고 그렇게 복사된다. Oracle은 `NUMBER(*,0)`에 38자리보다 큰 수도 담으므로, 그런 값은 복사할 때 ORA-01438로 거절된다.
- 저장된 `FLOAT(20)`(작업 1430, 2027-01-02): 카탈로그의 자릿수대로 `FLOAT(20)`으로 보이고, 스키마 비교와 Oracle로 옮기기가 그대로 만든다. `REAL`로 만든 열은 카탈로그에 `FLOAT(63)`으로 있어 그렇게 보인다.
  자릿수가 126이면 `FLOAT`다(`FLOAT`와 `DOUBLE PRECISION`이 그렇다). 26.6.0까지는 모두 `FLOAT`로 보여 복사한 열이 `FLOAT(126)`이 되고, 스키마 비교가 자릿수의 차이를 보지 못했고, 디자이너에서 NOT NULL이나
  기본값만 바꿔도 열이 `FLOAT(126)`이 되었다. 다른 종류의 DB로 옮길 때의 형식은 전과 같다.
- `FLOAT`의 정밀도 칸(작업 1471, 2027-01-02): 적은 자릿수가 형식의 자릿수가 된다. `FLOAT(20)`의 칸을 30으로 바꾸면 `FLOAT(30)`이고, 비우면 `FLOAT`다. 26.6.0까지는 적은 수가 말없이 버려지고 열이 `FLOAT(126)`이 되었다.
  복사한 열도 자릿수를 가져온다. 데이터 전송이 새 `FLOAT` 열에 주는 원본의 정밀도는 십진수이거나 다른 형식의 것이라 전처럼 쓰지 않는다.
- 다른 드라이버(26.4.4 뒤의 코드에서 디자이너의 문장만 봄): 자릿수 없는 `decimal`, `numeric`은 PostgreSQL, MySQL, MariaDB, H2, SQLite에서 적은 대로다. SQL Server는 `decimal(38,0)`이 된다. 서버의
  기본값도 정수(`decimal(18,0)`)라 소수를 잃는 것은 같고, 더 넓다.

## Oracle의 기본 키와 NOT NULL (작업 1469, 2027-01-02)

- 기본 키에 든 열은 모두 NOT NULL로 보이지만, 키를 지우면 스스로 NOT NULL인 열만 그대로 남고 나머지는 NULL 허용이 된다. 카탈로그에서 둘은 CHECK(`"A" IS NOT NULL`)가 있는지로만 갈린다
  ([schema-compare.md](schema-compare.md) "Oracle의 기본 키와 NOT NULL").
- 디자이너는 저장한 뒤 화면에 보이던 대로 남긴다.
  - 키를 지우거나 열을 키에서 빼고 NOT NULL 표시를 그대로 두면, 키를 지운 뒤 `MODIFY … NOT NULL`을 쓴다(`OracleConstraintManager.addObjectDeleteActions`). PostgreSQL, MySQL, MariaDB, SQL Server는 키를 지워도
    NOT NULL이 남으므로 이제 다섯 제품이 같다. 새 키에 든 열, 함께 지우는 열, 스스로 NOT NULL인 열에는 쓰지 않는다. 열의 NOT NULL이 꺼져 있으면 새로 걸 수 없으므로(ORA-01442) 그 제약 조건을 켠다.
  - 표시를 끄면 쓸 문장이 없다. 키와 함께 없어지기 때문이다. 스스로 NOT NULL인 열에는 전처럼 `MODIFY … NULL`을 쓴다.
- Oracle은 열이 이미 그런 `NULL`·`NOT NULL`을 거절하므로(ORA-01451, ORA-01442) `MODIFY`에 적지 않는다(`OracleTableColumnManager.isNullabilityKept`). 모델의 열은 이미 새 값을 가지고 있어서 서버에 묻는다.
  키와 열을 한 번에 저장하는 것은 디자이너뿐이라 디자이너에서만(`OPTION_OBJECT_SAVE`) 묻는다.
  키를 두고 표시만 끄면 전처럼 서버가 거절한다. 키에 든 열은 NULL 허용이 될 수 없다.
- 26.6.0까지는 키를 지우고 표시를 끄면 키를 지운 뒤 ORA-01451로 멈춰 나머지 변경이 저장되지 않았고, 표시를 그대로 두면 열이 말없이 NULL 허용이 되었다.
- 탐색기에서 키만 지우는 문장과 스키마 비교의 스크립트는 그대로다. 비교는 원본의 열에 맞춰 스스로 다시 건다.

## SQL Server 새 열의 소수 초 (작업 1476, 2027-01-02)

- 새 열의 소수 자릿수(scale) 칸은 비어 있다. 비어 있으면 `datetime2`, `time`, `datetimeoffset`을 자릿수 없이 쓰고, 서버는 7자리로 만든다. 0을 적으면 `(0)`이다.
- 26.6.0까지는 칸이 0으로 시작해서, 자릿수를 적지 않은 새 열이 모두 `(0)`이 되었다. 그 열에 넣은 시각은 서버가 초로 반올림한다.
- `decimal`과 `numeric`은 칸이 비어 있어도 0과 같아 `(38,0)`이다. 길이 칸은 전처럼 100으로 시작한다.
- 이 값은 디자이너에서 만든 새 열에만 쓰였다. 스키마 비교와 데이터 전송은 원본의 자릿수를 넣고, Agent는 받은 형식을 그대로 쓴다.

## 형식이 받지 않는 숫자 (작업 1474, 2027-01-02)

- 길이, 정밀도, 소수 자릿수 칸은 열의 형식이 그 숫자를 받을 때만 편집할 수 있다. 26.6.0까지는 `int`의 정밀도처럼 형식이 받지 않는 숫자도 적을 수 있었고, 저장하면 말없이 없어졌다.
- 이 칸이 있는 제품은 Oracle과 SQL Server(새 열과 저장된 열), H2, SQLite와 그 밖의 Generic 계열(새 열)이다. 칸을 따로 정한 CUBRID, Firebird, Vertica, Db2, Exasol은 시험할 서버가 없어 그대로다. PostgreSQL, MySQL, MariaDB는 숫자를 형식 칸에 함께 적는다.
- **무엇을 받는지는 제품의 방언이 정한다**(`TypeNumberProbe`). 숫자 하나만 다른 같은 형식을 방언(`SQLDialect.getColumnTypeModifiers`)에 두 번 쓰게 해서 글이 같으면 받지 않는 것이다. 형식 이름의 목록이 없어서 새 드라이버도
  자기 방언대로 된다. 모르는 형식이나 오류면 칸을 막지 않는다.
  - 견주는 값은 3과 4다. 기본값(`datetime2`의 7, `FLOAT`의 126, `TIMESTAMP`의 6, `INTERVAL DAY`의 2)은 방언이 글에서 빼기도 한다.
  - 방언 밖에서 쓰는 것은 열이 답한다: Oracle `FLOAT`의 정밀도, `TIMESTAMP`와 `INTERVAL`의 자릿수(`OracleTableColumn`), 서버가 거절하는 SQL Server `bit`의 정밀도(`SQLServerTableColumn`).
- 칸은 `@Property`의 `editableExpr`·`updatableExpr`로 막으므로 디자이너와 속성 탭이 같다.
- **형식을 바꾸면 새 형식이 받지 않는 숫자를 비운다**(`AbstractAttribute.clearUnusedNumbers`). 비운 숫자는 열이 기억했다가 다음에 바꿀 때 되돌린 뒤 다시 정한다. 그래서 `decimal(9,2)`를 `int`로 바꿨다가 되돌리면 9와 2가 돌아오고,
  만드는 문장은 비우지 않았을 때와 같다. 저장된 열의 처음 형식에서는 카탈로그가 준 숫자(`int`의 10)를 그대로 보여 준다.
- 비우는 것은 사용자가 칸을 바꿀 때뿐이다(`PropertySourceEditable`). Agent, 데이터 전송, 스키마 비교는 열의 숫자를 코드로 정하므로 달라지지 않는다.
- Oracle의 LOB 열은 `MODIFY`에 형식을 쓰지 않는다. 남는 것이 이름뿐이면 문장을 쓰지 않는다.
## 다시 만드는 키의 설명 (작업 1484, 2027-01-02)

- 증상(26.6.0까지): PK 확인란으로 저장된 기본 키의 열을 바꾸면 키의 설명이 말없이 없어졌다(PostgreSQL, SQL Server, MySQL, MariaDB).
- 고침: 디자이너가 넘기는 옛 키(복사 원본, 위 "저장된 기본 키의 열 바꾸기")에서 설명도 가져온다. PostgreSQL과 SQL Server는 새 키 뒤에 설명 문장을 쓰고,
  키의 인덱스에 따로 있는 설명도 쓴다. MySQL과 MariaDB는 키의 설명이 같은 이름의 인덱스에 있고 선언의 `COMMENT`로만 쓸 수 있다.
- 같은 저장에서 고친 설명이 있으면 그것을 쓴다.

## 남긴 것

- **New View…:** 뷰는 SQL 정의를 편집해야 해서 디자이너 표가 맞지 않는다. 다음에 "CREATE VIEW 틀을 쿼리 창으로 열기"로 만든다.
- 다른 객체(시퀀스, 프로시저 등)의 속성 편집: 같은 `PropertySourceEditable` 시트로 만들 수 있으나 이번에는 하지 않았다.
- 열 순서 바꾸기(SSMS 끌어 놓기), 실행 취소·다시 실행(Ctrl+Z), 저장된 키·인덱스의 열 구성 편집(지금은 지우고 다시 추가).
- 다른 스키마의 테이블을 참조하는 외래 키(대화상자는 같은 스키마·카탈로그의 테이블만 보여 줌).
- DB2 등 어댑터가 없는 드라이버의 인덱스·외래 키·CHECK.
- SQLite·DuckDB의 CHECK: 메타 모델이 CHECK를 읽지도 쓰지도 않는다. 만들려면 `ext.sqlite`·`ext.duckdb` 모델에 식을 담는 제약 클래스와 읽기가 있어야 한다.
- ~~(2026-11-08 확인에서 찾음) SQL Server 저장된 열 이름 바꾸기가 `sp_rename` 없이 `ALTER COLUMN`으로 나가는 것, 저장 스크립트가 중간에 실패할 때 앞 문장이 남는 것과
  디자이너가 보이는 상태, 다시 만든 기본값 제약 조건의 이름(위 "확인 (2026-11-08, SQL Server·MariaDB…)").~~ 2026-11-08 고침(위 "후속 29 d–f").
- ~~SQL Server 테이블·프로시저 이름 바꾸기(`SQLServerBaseTableManager`, `SQLServerProcedureManager`)의 `sp_rename` 첫 인자는 따옴표를 두 번 쓰지 않은 채
  `N'…'`에 넣는다. 이름에 `'`가 있으면 문장이 깨진다.~~ 2026-11-09 고침(위 "sp_rename의 옛 이름").

## 변경 이력

- 2026-11-06 최초 작성: 테이블 디자이너(Design), New Table…, 스크립트 미리 보기와 저장, PostgreSQL·SQL Server·MySQL/MariaDB 드라이버 구현.
- 2026-11-06 확인 중 수정: 명령 묶음의 새 객체·삭제 객체를 목록에 반영(PostgreSQL 외래 키), 소유 테이블 열 숨김. "확인" 절 추가.
- 2026-11-06 다른 Swing 기능과 합침: 드라이버 번들 선택 의존을 고급 연결 설정의 필수 의존으로 대신함, Object Explorer 메뉴·`QueryWindows`·`MainFrame` 탭 처리를 관리 도구·데이터 전송과 함께 둠.
- 2026-11-06 MySQL·MariaDB 새 인덱스에 SWT 대화상자의 기본 종류(BTREE)를 넣음: 관리자 기본값 OTHER 때문에 `CREATE INDEX … USING OTHER`가 나가 저장이 실패하던 것.
- 2026-11-06 탭 제목에 연결 이름(`<테이블> [Design] - <연결>`): 여러 연결의 같은 이름 테이블 탭이 구별되지 않던 것.
- 2026-11-06 통합 스모크 테스트에서 수정: Views·Materialized Views 폴더에서도 New Table…이 켜지던 것. 뷰 클래스
  (`SQLServerView`, `PostgreViewBase` 등)도 `DBSTable`이라 `TableDesignSession.canCreateTable`이 `DBSView`를 뺀다.
- 2026-11-07 SQL Server 열 형식을 varchar에서 int처럼 정렬 규칙이 없는 형식으로 바꾸면 변경 스크립트에 `COLLATE`가 남아 저장이 실패하던 것(오류 447).
  모델 `SQLServerTableColumnManager`에서 고침. [swing-followup-fixes.md](swing-followup-fixes.md) "SQL Server 열 정렬 규칙".
- 2026-11-08 SQL Server에서 기본값(DEFAULT 제약 조건)이 있는 열의 형식·NULL 허용을 바꾸는 변경 스크립트가 실패하던 것(오류 5074, 4922, 스키마 비교 시험에서 찾음, 디자이너 화면에서는 확인하지 않음). 모델 `SQLServerTableColumnManager`가
  제약 조건을 지우고 `ALTER COLUMN` 뒤에 다시 만든다. [schema-compare.md](schema-compare.md) "SQL Server 기본값 제약 조건".
- 2026-11-08 Oracle 인덱스·외래 키·CHECK(`OracleTableDesignerDriver`, `OracleTableBase` 어댑터), 저장 전 열린 트랜잭션 질문.
  Object Explorer 테이블 자식 폴더의 New Column…/New Index… 등이 디자이너를 연다. [swing-create-objects.md](swing-create-objects.md).
- 2026-11-08 외래 키 대화상자(`DesignerDialogs.editForeignKey`)를 결과 그리드의 가상 외래 키에도 씀: 가상 모드는 이름·ON DELETE/UPDATE를 숨기고
  참조 테이블의 가상 고유 키도 고른다. 디자이너의 동작은 그대로. [swing-grid-navigation.md](swing-grid-navigation.md) "가상 키".
- 2026-11-08 SQL Server·MariaDB 화면 확인과 다크 테마(`chromite/followups-4`): 저장된 열의 형식 바꾸기 성공, SQL Server 열 이름 바꾸기·중간 실패·기본값 이름 결함을 "남긴 것"에 적음.
- 2026-11-08 후속 29 d–f(`chromite/followups-5`): 저장된 객체의 이름을 관리자의 이름 바꾸기로(`TableDesignSession`, 모델 `ObjectRenameCommand.merge`·SQL Server `sp_rename` 새 이름),
  중간에 실패한 저장의 적용·미적용 알림과 다시 읽기(`AbstractCommandContext`, `PartialSaveException`), 다시 만든 SQL Server 기본값 제약 조건의 이름. 위 "후속 29 d–f".
- 2026-11-09 후속 30 b(`chromite/followups-6`): SQL Server 테이블·프로시저 `sp_rename`의 옛 이름, 인덱스 DDL 질의와 Babelfish 스키마 목록의 이름을 문자열로
  이스케이프. 위 "sp_rename의 옛 이름".
- 2026-11-12 B9(`chromite/small-fixes-r2`): SQL Server 인덱스 DDL의 키 열·포함 열·파일 그룹 이름을 `QUOTENAME`으로, 열 목록의 XML 엔터티를 없앰. 위 "인덱스 DDL의 열 이름".
- 2026-11-12 앱 변경 #78(`chromite/small-fixes-r3`): 표 열 폭을 머리글·값·편집 콤보의 실제 폭으로, 편집기가 값의 앞부분을 보임. 위 "열 폭과 편집기".
- 2026-11-21 앱 변경 #155(`chromite/shardsphere-ttl-create-table`): 새 테이블의 TTL 칸(Table 탭 아래, 서버 확장이 새 테이블에 TTL을 줄 때만, `AltibaseNewTableTtlPart`),
  저장·스크립트 생성 전 TTL 입력 검사. 위 "새 테이블의 TTL".
- 2026-12-06 앱 변경 #280(`chromite/table-designer-mysql-primary-key`): MySQL·MariaDB 기본 키를 이름 없이 쓰고, 저장된 키를 바꾸면 한 문장
  `DROP PRIMARY KEY, ADD PRIMARY KEY (…)`, 서버가 거절할 AUTO_INCREMENT 키 변경은 보내기 전에 거절. 위 "MySQL·MariaDB 기본 키 바꾸기".
- 2026-12-09 앱 변경 #310(`chromite/details-list-edit`): 개체 세부 정보 도구 막대의 디자인 단추를 진입점에 더함. 위 "구조"의 진입점.
- 2026-12-15 앱 변경 395, P07(`chromite/port-designer-generic-index-fk`): Generic 계열 인덱스·외래 키(`GenericTableDesignerDriver`), 추가 단추를 관리자의
  `canCreateObject`로 켜고 끔, 저장된 테이블에 ALTER TABLE을 쓸 수 없는 DB의 키·외래 키 추가·삭제와 PK 확인란을 끔. 위 "Generic 계열 인덱스·외래 키".
- 2026-12-16 작업 427, P07(`chromite/port-designer-generic-check`): 메타 모델이 CHECK를 지원하는 Generic 계열(H2, Altibase 계열 등)의 CHECK 제약,
  키 대화상자의 CHECK를 고유 키와 같은 조건으로 내줌. 위 "Generic 계열 CHECK 제약".
- 2026-12-16 결함 430(`chromite/sqlite-rebuild-keeps-definition`): SQLite 열 삭제를 `ALTER TABLE … DROP COLUMN`으로, 외래 키 변경의 테이블 다시 만들기를
  저장된 CREATE TABLE 글로 하고 인덱스·트리거·AUTOINCREMENT 값을 다시 만듦, 외래 키 검사가 켜져 있고 참조되면 거절. 위 "SQLite 테이블 다시 만들기".
- 2026-12-20 결함 584(`chromite/defect-584-table-designer-follows-rename`): 탭(제목·도구 설명·아이콘)과 이름 칸이 테이블 노드의 갱신 사건을 따르고,
  변경이 없으면 표를 다시 읽고 노드의 새 객체를 받으며, 저장 전에 테이블이 아직 모델의 객체인지 본다. 위 "다른 곳에서 바꾼 이름". 회귀 테스트는 실행하지 않았다.
- 2026-12-20 결함 592(`chromite/defect-592-designer-er-after-reconnect`): 연결이 닫히면 안내 줄과 편집·스크립트·되돌리기 끄기, 다시 연결하면 변경이 없을 때
  테이블 노드의 자리로 새 객체를 찾아 세션을 다시 엶, 변경이 있거나 새 테이블이면 저장을 문장 없이 거절, 지운 테이블은 그렇다고 보임. 위 "연결을 끊었다
  다시 연결하면". 회귀 테스트는 실행하지 않았다.
- 2026-12-20 결함 609(`chromite/defect-609-designer-pk-clustering`): PK 확인란이 저장된 기본 키를 다시 만들 때 옛 키를 관리자의 복사 원본으로 넘기고,
  SQL Server의 새 키가 옛 키의 클러스터형·놓인 곳·열 방향을 씀. 위 "저장된 기본 키의 열 바꾸기". 회귀 테스트는 실행하지 않았다.
- 2026-12-27 일부를 적용한 뒤 연결이 끊긴 저장이 나머지를 "적용하지 못함"이라고 단정하지 않음(작업 803, `chromite/task-803-unanswered-commit-model`). 회귀 테스트는 실행하지 않았다. 영향받을 수 있는 기능: 연결이 끊긴 디자이너 저장의 오류 창
- 2026-12-27 저장을 취소하면 반만 실행한 명령을 커밋하지 않고, 실행하지 않은 변경을 버리지 않으며, 다 저장한 것처럼 끝나지 않음(작업 837, `chromite/task-837-designer-cancel`),
  위 "저장을 취소할 때". 회귀 테스트는 실행하지 않았다. 영향받을 수 있는 기능: 디자이너 저장, 개체 탐색기의 삭제·이름 바꾸기·이동·새 개체·속성, 데이터 가져오기와 복사의 대상 테이블.
- 2026-12-27 실패하거나 취소한 명령이 세션을 다른 DB에 남기던 것(작업 842, `chromite/task-842-session-put-back`), 위 "세션을 되돌리는 문장". 회귀 테스트는 실행하지 않았다.
  영향받을 수 있는 기능: SQL Server의 프로시저·함수·뷰·트리거·동의어·시퀀스의 지우기와 바꾸기, Oracle 소스 개체의 저장, 데이터 전송의 대상 테이블, 모든 개체 저장의 실패와 취소.
- 2026-12-27 PostgreSQL 새 테이블의 열·제약 조건 설명이 미리 보기에만 있고 저장되지 않던 것(작업 841, `chromite/task-841-new-table-comments`), 위 "미리 보기와 저장의 옵션".
  회귀 테스트는 실행하지 않았다. 영향받을 수 있는 기능: 테이블 디자이너의 저장(특히 PostgreSQL과 PostgreSQL 계열, GBase 8s).
- 2026-12-27 실행 중인 문장을 취소하면 실패로 알리던 것과, 답이 오지 않은 커밋에서 적용한 문장이 빠지던 것(작업 844, `chromite/task-844-explorer-partial`), 위 "저장을 취소할 때"와
  "저장이 중간에 실패할 때". 회귀 테스트는 실행하지 않았다.
- 2026-12-28 작업 1087(`chromite/task-1087-designer-save-target`): 저장 전 검사가 테이블의 스키마·데이터베이스가 새로 읽혔는지도 보고, 서버에 같은 테이블인지 물음(위 "저장할 테이블을
  서버에 묻기"). 회귀 테스트는 실행하지 않았다. 영향받을 수 있는 기능: 테이블 디자이너의 저장.
- 2026-12-28 작업 1092(`chromite/task-1092-rename-order`): 개체의 이름 바꾸기가 하위 개체의 변경보다 먼저 나감(작업 1127에서 저장의 끝으로 옮기며 지운 규칙). 회귀 테스트는 실행하지 않았다.
  영향받을 수 있는 기능: 테이블 디자이너의 저장과 스크립트.
- 2026-12-28 작업 1101(`chromite/task-1101-pending-table-rename`): 테이블의 새 이름을 저장까지 디자이너에만 두고 저장의 마지막에 바꿈(위 "테이블의 새 이름은 저장까지 디자이너에만"). 회귀 테스트는 실행하지 않았다.
  영향받을 수 있는 기능: 테이블 디자이너의 저장과 스크립트, 탐색기의 Rename.
- 2026-12-28 MySQL·MariaDB에서 줄이는 열에 들어가지 않는 값이 있으면 저장을 첫 문장 전에 거절함(작업 1071, [mysql-narrowed-columns.md](mysql-narrowed-columns.md)). 회귀 테스트는 실행하지 않았다.
- 2026-12-28 SQL Server의 글자 열을 `datetime2`, `time`, `datetimeoffset`으로 바꿀 때 자릿수 0이 붙지 않음(작업 903, [schema-compare.md](schema-compare.md) "바꾸는 열의 크기").
  전에는 소수 초를 말없이 잃었다. 회귀 테스트는 실행하지 않았다.
- 2026-12-28 작업 1127·1080(`chromite/task-1127-pending-column-names`): 열·키·인덱스의 새 이름도 저장까지 디자이너에만 두고, 두 이름을 맞바꾸는 저장을 임시 이름으로 함(위 "열·키·인덱스의 새 이름도 저장까지
  디자이너에만"). 회귀 테스트는 실행하지 않았다. 영향받을 수 있는 기능: 테이블 디자이너의 저장과 스크립트, 탐색기의 Rename, 결과 표의 저장.
- 2026-12-29 Oracle `TIMESTAMP(n)` 열의 다른 속성을 바꿀 때 자릿수를 지킴(작업 1143, [swing-data-transfer.md](swing-data-transfer.md) "Oracle의 자릿수가 이름 안에 있는
  형식"). 회귀 테스트는 실행하지 않았다.
- 2026-12-29 MariaDB 열을 바꿀 때 열의 CHECK를 지킴(작업 1149, [mariadb-column-check.md](mariadb-column-check.md)). 회귀 테스트는 실행하지 않았다.
- 2026-12-28 작업 1103(`chromite/task-1103-edit-then-delete`): 고친 뒤 지운 저장된 개체의 삭제가 나감(위 "고친 열을 지우기"). 회귀 테스트는 실행하지 않았다. 영향받을 수 있는 기능: 테이블 디자이너의 저장과 스크립트.
- 2026-12-29 작업 1122(`chromite/task-1122-ask-for-name`): 테이블의 새 이름을 인덱스(PostgreSQL, SQLite)나 시퀀스(SQL Server)가 쓰고 있으면 저장 전에 알림(위 "테이블의 새 이름은 저장까지 디자이너에만").
  회귀 테스트는 실행하지 않았다. 영향받을 수 있는 기능: 테이블 디자이너에서 이름을 바꾼 저장.
- 2026-12-29 Oracle의 `NUMBER`, `DECIMAL`, `FLOAT`를 적은 대로 만듦(작업 1168, `chromite/task-1168-oracle-number`, 위 "Oracle의 NUMBER"). 회귀 테스트는 실행하지 않았다. 영향받을 수 있는
  기능: Oracle 테이블 디자이너, 스키마 비교와 데이터 전송이 만드는 Oracle 열, 같은 코드를 쓰는 YashanDB(서버가 없어서 확인하지 못했다).
- 2026-12-29 작업 1083(`chromite/task-1083-unread-parts`): 테이블에서 읽지 못한 열·키·외래 키·인덱스를 안내 줄에 보임([unread-table-parts.md](unread-table-parts.md)).
  회귀 테스트는 실행하지 않았다. 영향받을 수 있는 기능: 테이블 디자이너의 안내 줄.
- 2027-01-02 작업 1430(`chromite/task-1430-float-digits`): Oracle에 저장된 `FLOAT(20)`의 자릿수를 형식에 보이고 지킴(위 "Oracle의 NUMBER"). 회귀 테스트는 실행하지 않았다. 영향받을 수 있는
  기능: Oracle 테이블 디자이너, DDL 보기, Oracle끼리의 스키마 비교와 데이터 전송, 같은 코드를 쓰는 YashanDB(서버가 없어서 확인하지 못했다).
- 2027-01-02 작업 1471(`chromite/task-1471-float-precision`): Oracle `FLOAT` 열의 정밀도 칸에 적은 자릿수를 씀(위 "Oracle의 NUMBER"). 회귀 테스트는 실행하지 않았다. 영향받을 수 있는 기능: Oracle 테이블 디자이너와
  속성 탭의 정밀도, 열 복사, Oracle로 옮기는 데이터 전송의 새 테이블.
- 2027-01-02 작업 1469(`chromite/task-1469-oracle-key-not-null`): Oracle의 기본 키를 지울 때 열의 NOT NULL을 화면에 보이는 대로 저장함("Oracle의 기본 키와 NOT NULL"). 회귀 테스트는 실행하지 않았다.
  영향받을 수 있는 기능: Oracle 테이블 디자이너의 기본 키와 NOT NULL.
- 2027-01-02 작업 1476(`chromite/task-1476-new-column-fractions`): SQL Server의 새 `datetime2`·`time`·`datetimeoffset` 열이 소수 초를 지킴("SQL Server 새 열의 소수 초"). 회귀 테스트는 실행하지 않았다.
  영향받을 수 있는 기능: SQL Server 테이블 디자이너의 새 열, 스키마 비교와 데이터 전송이 만드는 새 열.
- 2027-01-02 작업 1474(`chromite/task-1474-unused-numbers`): 형식이 받지 않는 길이·정밀도·소수 자릿수 칸을 편집할 수 없게 하고, 형식을 바꾸면 비움("형식이 받지 않는 숫자"). 회귀 테스트는 실행하지 않았다.
  영향받을 수 있는 기능: Oracle, SQL Server, Generic 계열의 테이블 디자이너와 속성 탭에서 열의 형식과 숫자 칸.
- 2027-01-02 작업 1484(`chromite/task-1484c-designer-key-comments`): PK 확인란이 다시 만든 기본 키에 설명이 남음("다시 만드는 키의 설명"). 회귀 테스트는 실행하지 않았다.
  영향받을 수 있는 기능: PostgreSQL, SQL Server, MySQL, MariaDB의 새 키와 기본 키 바꾸기.
