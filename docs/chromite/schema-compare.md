# 스키마 비교 (Schema Compare)

## 목적

두 스키마(또는 데이터베이스)를 같은 연결이나 다른 연결에서 비교하고, 고른 차이를 대상에 반영하는 마이그레이션 스크립트를 만든다.
SSMS·Visual Studio의 Schema Compare, DataGrip의 "Compare Content / Migrate"에 해당한다.

- 열기: **Tools > Compare Schemas…**, 또는 Object Explorer 오른쪽 클릭 **Compare Schemas…**(Find Objects 아래). 고른 노드의 연결·데이터베이스·스키마가
  처음 원본이 된다. 명령마다 새 문서 탭을 연다(비교 두 개를 나란히 둘 수 있다).
- 범위: 테이블, 열(형식·NULL 허용·기본값·자동 생성), 기본 키, UNIQUE 제약 조건, 외래 키, 인덱스, 뷰, 루틴(함수·프로시저, 정의 글), 트리거, PostgreSQL의 행 보안과 정책, SQL Server와 Oracle의 보안 정책(비교와 주석만), 시퀀스.
- 안전: 스크립트는 대상 연결의 새 쿼리 창에 **열기만 하고 실행하지 않는다.** 대상에서 무언가 지우는 항목(대상에만 있음)은 처음에 꺼져 있다.

## upstream 대비

- DBeaver CE에는 스키마 비교·마이그레이션이 없다. SWT 제품의 `cmp.simple.ui` "Compare/Migrate > Simple compare"(`CompareObjectsWizard`)는
  고른 객체들의 속성 값을 표로 비교해 HTML 보고서로 내보낼 뿐 스크립트를 만들지 않았다(기준 `263b8ddb45`의 `cmp.simple.ui/plugin.xml`).
  스키마 비교와 마이그레이션은 DBeaver 상용판(Liquibase 기반) 기능이다.
- 그래서 Chromite에서 새로 설계했다. 모델 번들은 이미 제품에 들어 있던 `com.seizia.chromite.cmp.simple`(쓰는 곳 없음)에 새 패키지
  `com.seizia.chromite.tools.compare.schema`로 넣었다. 새 번들·피처를 만들지 않아 빌드·피처 구성은 바뀌지 않는다.
- Simple compare의 속성 보고서는 옮기지 않았다(아래 "남은 것").

## 구조

| 위치 | 클래스 | 역할 |
|---|---|---|
| `cmp.simple` (모델, UI 없음) | `SchemaComparer` | 두 컨테이너를 새로 읽고 객체를 짝지어 비교, `SchemaCompareResult`를 만든다 |
| | `SchemaCompareItem` | 차이 하나: 종류(테이블·뷰·루틴·시퀀스, 테이블의 열·기본 키·UNIQUE·외래 키·인덱스·트리거·행 보안·정책), 상태(원본에만·대상에만·다름), 다른 속성(설명 포함), 선택(자기 차이의 선택 `isOwnSelected`) |
| | `SchemaCompareResult` | 결과: 항목, 같은 객체 수, 비교하지 않은 객체 수, 원본→대상 테이블 짝, 이름 바꾸기 |
| | `SchemaCompareSide` | 비교의 한쪽: 이름으로 다시 찾은 컨테이너, 그 객체, 탐색기 필터가 가린 이름(아래 "읽지 못한 것과 없는 것") |
| | `RowSecurity` | 테이블의 행 보안과 정책을 읽고 그 문장을 만든다(아래 "PostgreSQL의 행 보안") |
| | `SchemaNameMapper` | 원본 정의의 스키마·DB 이름을 대상 이름으로, 비교용으로 대상 한정자 걷어 내기(`unqualify`), 다른 종류 DB에서 새 객체의 이름 대소문자, 대상 컨테이너의 정규화된 이름 |
| | `SchemaScriptGenerator` | 고른 항목의 스크립트(실행 동작 목록)와 머리말 주석 |
| | `SchemaCompareMessages` | 스크립트 주석 문구(영어, `_ko` 한국어) |
| `ext.mssql` | `SQLServerTableColumnManager` | 기본값 제약 조건이 있는 열 바꾸기 순서(아래 "SQL Server 기본값 제약 조건"), IDENTITY 시작값·증가값을 읽은 그대로 씀 |
| | `SQLServerTableColumn` | IDENTITY 시작값·증가값을 숨은 속성(`seedValue`, `incrementValue`)으로 알려 주고 새 열에서 받음(아래 "SQL Server IDENTITY 시작값·증가값"). 스키마가 붙은 형식 이름을 표의 데이터베이스에서 찾고, datetime2·time·datetimeoffset의 괄호 값 하나를 소수 초 자릿수로 받음(아래 "사용자 정의 형식") |
| | `SQLServerView` | DDL 원본이 뒤에 인덱스를 쓴다고 알림(`supportsObjectDefinitionOption(OPTION_SKIP_INDEXES)`). 스크립트가 바꾸거나 새로 만드는 인덱스된 뷰를 그 글로 씀(아래 "인덱스된 뷰"). `OPTION_OBJECT_ALTER`면 수정과 같은 `ALTER VIEW` 글(아래 "뷰 바꾸기"). `getViewIndexes`로 뷰의 인덱스를 알려 비교가 그것을 비교함(아래 "뷰의 인덱스") |
| | `SQLServerTableManager.appendTableModifiers`, `SQLServerTable.getLobDataSpace` | 같은 종류 DB의 새 테이블을 원본이 놓인 곳(`ON [ps]([열])`, `ON [fg]`, `TEXTIMAGE_ON`)에 씀(아래 "새 테이블이 놓이는 곳") |
| | `SQLServerTableIndex.getBaseIndex` | 보조 XML 인덱스가 그 기본 XML 인덱스를 알림(아래 "인덱스의 순서") |
| `ext.postgresql` | `PostgreView` | `OPTION_OBJECT_ALTER`면 트리거 없는 `CREATE OR REPLACE VIEW` 글, 서버가 그 글을 주지 않는 뷰(Redshift late-binding, RisingWave)는 빈 글(아래 "뷰 바꾸기") |
| | `PostgreDialect` | `isViewReplaceKeepingColumns()` 참: 그 자리에서 바꾸는 뷰는 열이 같아야 한다 |
| | `PostgreForeignKeyManager` | 설명만 바뀐 외래 키는 지우고 다시 만들지 않고 `COMMENT ON CONSTRAINT`만 쓴다(아래 "설명") |
| `ext.mysql` | `MySQLTable` (외래 키 읽기) | 키가 아닌 인덱스를 가리키는 외래 키의 대신 만든 참조 키를 외래 키마다 따로, 그 외래 키가 참조하는 열을 모두 넣어 만든다(아래 "외래 키의 참조 열") |
| | `MySQLTableColumn` | 정렬 규칙의 이름을 주고(`utf8_`은 `utf8mb3_`로), 다른 서버의 이름을 받아 대상에 있는 것을 고른다(아래 "열의 문자 집합과 정렬 규칙") |
| `ext.postgresql`, `ext.sqlite` | `PostgreTableColumn`, `SQLiteTableColumn` | 정렬 규칙의 이름을 주고받는다(아래 "PostgreSQL과 SQLite의 열 정렬 규칙") |
| `ext.oracle` | `OracleView` | `OPTION_OBJECT_ALTER`면 DDL 글 그대로(`CREATE OR REPLACE VIEW`와 뷰의 트리거·권한·주석). `CREATE OR REPLACE`로 시작하지 않는 글은 빈 글(아래 "뷰 바꾸기") |
| | `OracleSchema.TableTriggerCache` | 스키마 전체를 읽을 때 뷰의 트리거도 읽어, 뷰의 DDL에 그 `INSTEAD OF` 트리거가 빠지지 않는다(아래 "뷰 바꾸기") |
| | `OracleSQLDialect` | `isTableChangeUnderViewAllowed()` 참: 스크립트가 읽는 테이블을 바꾸는 뷰도 지우지 않고 그 자리에서 바꾼다(아래 "뷰 바꾸기") |
| `model.sql` | `SQLSecurityPolicies` | 스키마에 있는 모든 테이블과 뷰의 보안 정책을 읽음(아래 "SQL Server와 Oracle의 보안 정책") |
| `model` | `DBNDatabaseNode.readItemObjects`, `createDetachedNode` | 탐색기 노드의 항목이 주는 객체를 필터가 가린 것까지 읽음, 트리에 없는 스키마의 노드(아래 "읽지 못한 것과 없는 것") |
| | `SQLDialect.isViewReplaceKeepingColumns()` | 방언의 뷰 바꾸기 문장이 열을 유지해야 하는지(기본 거짓) |
| | `SQLDialect.isTableChangeUnderViewAllowed()` | 뷰를 둔 채 그 뷰가 읽는 테이블을 바꿀 수 있는지(기본 거짓) |
| | `DBSView.getViewIndexes(monitor)` | 비교할 뷰의 인덱스(기본 빈 목록, SQL Server 인덱스된 뷰만 돌려줌, 아래 "뷰의 인덱스") |
| | `DBSTableIndex.getBaseIndex(monitor)` | 인덱스가 그 위에 만들어지는 같은 테이블의 인덱스(기본 null, SQL Server 보조 XML 인덱스만 돌려줌, 아래 "인덱스의 순서") |
| | `SQLTableManager.OPTION_STORAGE_SOURCE` | 새 테이블 만들기의 옵션: 새 테이블이 그곳에 놓일 저장된 테이블(아래 "새 테이블이 놓이는 곳") |
| `ui.swing` | `SchemaComparePanel` | 문서 탭(`ToolDocument`): 원본·대상 고르기, 비교, 결과 트리(확인란), 두 DDL 나란히 보기(`TextDiffView`, [text-compare.md](text-compare.md)), Generate Script |
| | `CompareSidePicker` | 연결·데이터베이스·스키마 고르기. [데이터 비교](data-compare.md)와 함께 쓴다 |
| | `SourceScripts.generateContainerScript` | 스크립트 글: Modify와 같은 구분자(SQL Server `GO`, MySQL `DELIMITER`)와 대상 DB 맞추기(`USE`, 기본 문맥), SQL Server에서 주석 줄을 따로 배치로(아래 "SQL Server: 주석과 모듈의 배치") |
| | `internal/CompareMessages` | 화면 문구(영어, `_ko` 한국어) |
| | `MainFrame`, `ObjectExplorerPanel` | Tools 메뉴와 Object Explorer 메뉴의 Compare Schemas… (`QueryWindows.openToolDocument`로 탭 열기) |

- `ui.swing/META-INF/MANIFEST.MF`: `Require-Bundle`에 `com.seizia.chromite.cmp.simple`을 더했다. `cmp.simple`은 `registry`(→`model`)만 요구하고
  `runtime.feature`에 들어 있다. `cmp.simple/META-INF/MANIFEST.MF`는 새 패키지를 내보낸다.

## 화면

- 위: 원본·대상 줄마다 연결 / 데이터베이스 / 스키마 콤보, 오른쪽에 Compare(비교)·Swap(바꾸기).
  - 콤보는 창에 맞추어 줄고 늘어난다. 잘린 이름은 도구 설명에 있다. 탭이 800픽셀보다 좁으면 스키마가 둘째 줄로, 단추가 그 아래로 간다(데이터 비교와 같은
    `CompareSidePicker.foldWhenNarrow`). 전에는 콤보가 가장 긴 이름보다 좁아지지 않아 양쪽 끝의 연결과 비교 단추가 잘렸다.
  - 단계는 모델 계층(`DBSObjectContainer.getPrimaryChildType`)으로 정한다. 카탈로그만 있는 DB(MySQL)는 스키마 콤보가, 스키마만 있는 DB(Oracle)는
    데이터베이스 콤보가, 둘 다 없는 DB(SQLite)는 둘 다 꺼진다. 시스템 스키마(`pg_catalog`, `sys` 등)는 목록에서 뺀다.
    다만 Object Explorer에서 고른 곳, 바꾸기로 옮긴 곳, 연결의 기본값이면 넣는다.
  - 연결을 고르면 연결되지 않은 연결은 연결하고(모달 진행 대화상자, 비밀번호 질문 가능) 목록을 읽는다. 처음 값은 연결의 기본 DB·스키마.
    기본값이 없으면 하나뿐일 때만 고르고, 고른 곳을 찾지 못하면 비워 두고 상태 줄이 알린다. 목록의 첫 번째를 대신 고르지 않는다([data-compare.md](data-compare.md) "화면").
  - Object Explorer에서 고른 노드의 데이터베이스·스키마가 원본이 된다. 그런 것이 위에 없으면(SQLite, 연결 노드) 열려 있는 그 연결의 기본값이다.
- 가운데: 결과 트리. "원본에만 있음 (n)", "대상에만 있음 (n)", "다름 (n)" 세 묶음. 다른 테이블 아래에 열·키·인덱스·트리거의 차이가 있고, 묶음과 다른 상태의 자식은
  "원본에만 있음"·"대상에만 있음"이라고 붙인다. 항목 글: `열 name — 형식: 원본 varchar(100), 대상 varchar(50); NULL 허용: 원본 NOT NULL, 대상 NULL`.
  - 확인란(누르기 또는 Space)으로 스크립트에 넣을 항목을 고른다. 테이블·묶음의 확인란은 아래 항목을 모두 켜거나 끈다.
  - 대상에만 있는 항목은 처음에 꺼져 있고, 도구 설명이 "체크하면 DROP 문이 들어가고 실행하면 데이터를 잃는다"고 알린다.
    대상의 행 보안을 끄는 항목도 꺼져 있다(아래 "PostgreSQL의 행 보안").
- 아래: 고른 항목의 원본·대상 DDL을 나란히 보인다(열·키·트리거는 그 테이블, 정책은 그 정책). 다른 줄을 칠하고(원본 초록, 대상 빨강, 반투명) 첫 다른 줄로 옮긴다.
  같은 종류 DB면 원본 DDL의 스키마 이름을 대상 이름으로 바꿔 보인다(머리글에 표시). 보기는 텍스트 비교와 함께 쓰는 `TextDiffView`다([text-compare.md](text-compare.md)):
  줄 앞뒤 공백을 무시한 Myers 줄 비교(EDT 밖), 좌우를 맞춘 빈 행, 바뀐 낱말의 진한 표시, 스크롤 맞춤, 오른쪽 개요 띠. 2026-11-12 전에는 줄 단위 최장 공통 부분열(LCS)이었고
  줄 수의 곱이 4백만을 넘으면 같은 위치끼리 비교했다.
- 아래 상태 줄: `차이 n개, 같은 객체 m개`(다른 종류 DB면 비교하지 않은 정의 수도, 필터나 "테이블과 뷰만 표시" 설정으로 뺀 것이 있으면 그것과 어느 쪽인지도). CHECK를 비교하지 않은 제품이 있거나 로그인에 보안 정책이 다 보이지 않으면 그 아래 한 줄이 더 있다(아래 "CHECK 제약 조건"·"SQL Server와 Oracle의 보안 정책"). 오른쪽 **Generate Script(스크립트 만들기)**.

## 비교 (`SchemaComparer`)

- 읽기 전에 두 컨테이너를 이름으로 다시 찾고 새로 고친다(Object Explorer의 F5와 같다, 아래 "읽지 못한 것과 없는 것"). 캐시된 옛 메타데이터와 비교하지 않기 위해서다.
- 객체 모으기: 컨테이너의 탐색기 노드 아래 폴더를 세 단계까지 내려가며 항목을 모으고 모델 인터페이스로 나눈다
  (`DBSSequence` → 시퀀스, `DBSView` 또는 `DBSTable.isView()` → 뷰, `DBSTable` → 테이블, `DBSProcedure` → 루틴). 시스템·숨은 객체는 뺀다.
  시퀀스를 먼저 본다. PostgreSQL 시퀀스는 테이블이기도 하다(`PostgreSequence extends PostgreTableBase`).
  - 이유: 시퀀스·루틴을 돌려주는 메서드는 드라이버마다 이름이 다르고 공통 인터페이스가 없다. 탐색기 구조는 모든 드라이버가 `plugin.xml`로 갖고 있어
    같은 코드로 100개가 넘는 드라이버를 다룬다. 탐색기 필터(연결의 객체 필터)는 양쪽의 이름에 함께 적용된다.
  - 테이블의 열·키·외래 키·인덱스·트리거는 모델 API(`getAttributes`, `getConstraints`, `getAssociations`, `getIndexes`, `getTriggers`)로 읽는다(테이블 디자이너와 같다).
- 짝짓기: 같은 이름, 남은 것끼리 대소문자 무시. 오버로드된 루틴은 인자 형식을 붙인 이름(`DBPOverloadedObject`, PostgreSQL `fn_total(int4)`).
  일반 모델의 루틴은 메타 모델이 겹쳐 쓴 이름을 말할 때(`supportsOverloadedProcedureNames`) 입력 인자 형식을 붙인 이름이다(`fn_total(integer)`,
  `SchemaComparer.readRoutineKeys`, 형식은 컨테이너마다 한 번 읽음, 일반 PostgreSQL은 질의 하나). 그 값을 말하는 메타 모델은 일반 PostgreSQL·
  Snowflake·Vertica·Db2 for i·Db2 for z/OS·Db2 for LUW (Old 8.x)·HSQLDB·Teradata·Informix·GBase 8s·Netezza·Mimer다. 다른 서버의 일반 루틴은 이름이다.
  원본 루틴 이름의 인자 형식은 정의처럼 원본 스키마를 대상 이름으로 바꿔 짝짓고(`f(s1.dom)` ↔ `f(s2.dom)`), 남은 것은 따옴표를 빼고 다시 짝짓는다(아래 "사용자 정의 형식").
  외래 키와 UNIQUE 제약 조건은 정의(`열 → 참조 테이블(열)`, 열 목록)로 먼저, 이름으로 다음에, 인덱스는 이름 다음에 정의(UNIQUE, 열)로 짝짓는다(자동 이름이 DB마다 다르다).
  외래 키의 참조 열은 외래 키 자신의 열마다의 참조 열이다(아래 "외래 키의 참조 열").
  기본 키는 이름을 보지 않고 열을 비교한다. 키의 열은 모델이 방향을 알 때(SQL Server) 내림차순 열에 `DESC`를 붙여 비교하고, 키가 서버의 인덱스인 DB(SQL Server)는
  클러스터형 여부도 비교한다(아래 "키의 클러스터형"). UNIQUE는 열 목록으로 짝지어진 것은 방향·클러스터형만, 이름으로 짝지어진 것은 열 목록도 "다름"이 된다. 제약 조건 목록에 인덱스 객체를 그대로 넣는 드라이버의 고유 인덱스는 인덱스 비교에 맡긴다.
- 열: 형식은 "원본 열로 대상에 만들 형식"(데이터 옮기기와 같은 `DBStructUtils.mapTargetDataType`, 아래 "대상에 없는 형식")과 대상 형식을 공백·대소문자 없이 비교한다. 따옴표 안은 그대로 본다(아래 "ENUM과 SET의 값").
  같은 종류 DB는 원본 형식 그대로다. `decimal`은 `numeric`으로 본다(SQL 표준의 같은 형식). 다른 종류 DB에서 이름이 달라도 두 이름을 대상의 형식 목록에서 찾아
  JDBC 형식과 데이터 종류가 같고 괄호 안(길이·정밀도)이 같으면 같게 본다. 바꾼 형식이 대상 형식의 다른 이름인 경우다
  (SQL Server `int` → PostgreSQL `int`와 대상 `int4`, 시퀀스 기본값이 붙은 `serial4`). 그 대신 같은 JDBC 형식으로 보고되는 형식(PostgreSQL `varchar`와 `text`)도 같게 본다.
  NULL 허용과 기본값도 비교한다. 기본값은 바깥 괄호(SQL Server `((0))`), PostgreSQL 형 변환(`::text`), `N'…'` 접두사, 공백·대소문자를 걷어 비교한다.
  다른 종류 DB에서는 식별 열·자동 생성 열의 기본값과, 원본 기본값이 리터럴(숫자, 문자열)이 아닌 식(`now()`)인 기본값은 비교하지 않는다. 시퀀스 기본값과 IDENTITY는 같은 뜻이고,
  원본의 식은 대상 DB로 옮길 수 없으므로(대상 `getdate()`를 지우는 스크립트가 되므로) 차이로 보이지 않는다.
  같은 종류 DB의 기본값은 정의처럼 대상 한정자를 걷어 비교한다(아래 "정의 비교의 한정자").
  같은 종류 DB에서 스키마에 속한 사용자 정의 형식은 글 대신 `스키마.형식`과 괄호 안으로 비교하고, 원본 형식의 스키마는 대상 이름으로 바꾼다(아래 "사용자 정의 형식").
- 정렬 규칙: 같은 종류 DB에서 드라이버가 알려 주는(`DBSAttributeCollation`: MySQL·MariaDB, SQL Server, PostgreSQL, SQLite) 문자 열의 것을 비교한다(아래 "열의 문자 집합과 정렬 규칙").
- 자동 생성(AUTO_INCREMENT, IDENTITY): 같은 종류 DB에서는 드라이버의 열 속성(`identity`, 없으면 `autoGenerated`) 값을 비교한다(PostgreSQL identity의 Always/By Default,
  serial은 `true`). 다른 종류 사이에서는 "DB가 값을 만드는가"(`isAutoGenerated`, 드라이버의 identity 속성이 거짓이라고 하면 아님: SQL Server 계산 열)만 비교한다.
  항목 글: `열 id — 자동 생성: 원본 true, 대상 false`. 같은 종류 DB에서 드라이버가 IDENTITY의 시작값·증가값을 알려 주면(SQL Server, 아래 "SQL Server IDENTITY 시작값·증가값")
  괄호에 붙여 함께 비교한다: `열 id — 자동 생성: 원본 true (5, 2), 대상 true (1, 1)`.
- 외래 키 규칙: `RESTRICT`와 `NO ACTION`(그리고 알 수 없음)은 같게 본다. DB마다 둘 중 하나로 보고한다.
- 설명(주석): 같은 종류 DB에서 테이블·열·뷰·루틴·키·인덱스·트리거의 설명을 비교한다(`설명: 원본 "새 글", 대상 "옛 글"`, 아래 "설명").
- 뷰의 인덱스: 뷰가 `DBSView.getViewIndexes`로 인덱스를 알려 주면(SQL Server 인덱스된 뷰) 정의가 같은 뷰에서 그 인덱스를 테이블의 인덱스처럼 비교한다(아래 "뷰의 인덱스").
- 인덱스: 기본 키 인덱스(`isPrimary`)와 이름이 테이블 제약 조건과 같은 인덱스(PK·UNIQUE 제약이 만든 인덱스)는 뺀다. UNIQUE 제약은 2026-12-06부터 따로 비교한다
  (전에는 여기서 빠져 아무 곳에서도 비교되지 않았다. MySQL 계열의 고유 인덱스도 카탈로그가 UNIQUE 제약으로 알려 주므로 UNIQUE로 비교된다. 다른 종류의 DB와 비교할 때는 아래
  "MySQL의 고유 키와 다른 종류의 고유 인덱스").
- 정의(뷰·루틴·트리거)와 시퀀스는 **같은 종류 DB일 때만** 비교한다.
  시퀀스: 증가값·최솟값·최댓값은 `DBSSequence`로 값과 함께(`증가값: 원본 2, 대상 1`), 그 밖의 옵션(캐시, 순환, 순서, Oracle `KEEP`·`SCALE`·`EXTEND`·`SESSION` 등)은
  드라이버의 시퀀스 속성으로 비교해 "정의가 다름" 하나로 알린다(어느 절인지는 아래 DDL 비교가 보인다, 아래 "시퀀스 옵션"). 현재 값과 시작값은 데이터라 비교하지 않는다.
  값의 형식(`AS <형식>`)은 값과 함께 "형식"으로 알린다(`형식: 원본 int, 대상 bigint`, 원본 별칭 형식의 스키마는 대상 이름으로 바꿔 비교, 아래 "시퀀스 형식").
  시퀀스 값은 정의를 먼저 읽어 불러온다. PostgreSQL은 값을 모니터를 받는 지연 읽기로만 채우고(`PostgreSequence.getAdditionalInfo`) `DBSSequence` 조회는 읽지 않은 0을 돌려준다.
  MariaDB도 같은 지연 읽기이고 2026-12-05부터 정의를 읽을 때 값도 읽는다(아래 "MariaDB 시퀀스"). 뷰·루틴·트리거는 원본 정의의 스키마 이름을 대상 이름으로 바꾸고
  양쪽 글에서 대상 스키마·DB 한정자를 걷어 낸 뒤(`SchemaNameMapper.unqualify`, 아래 "정의 비교의 한정자") 코드의 공백을 무시하고 비교한다(`DefinitionText`, 아래 "정의의 공백"). 다른 종류 DB 사이에는 문법이 달라 비교하지 않고 "비교하지 않은 객체" 수로 센다.
- "같은 종류"는 데이터 소스 클래스가 같은 것이다(`mapTargetDataType`과 같은 기준).
- **드라이버 속성 읽기:** 설명, 자동 생성, 숨은 속성처럼 모델에 메서드가 없는 값은 드라이버 클래스의 `@Property`를 이름으로 찾아 읽는다(`readProperty`, `readHiddenProperty`). 속성 목록은 클래스마다 한 번만 만든다
  (`CLASS_PROPERTIES`). 목록을 만들 때마다 클래스의 메서드를 모두 훑고 이름을 언어 파일에서 찾으므로, 열마다 만들면 비교 시간의 대부분이 된다. `readProperty`는 속성 보기에 보이는 속성만 읽는다(숨은 속성, 읽는 비용이 큰 속성,
  그 객체에서 보이지 않는 속성은 뺀다). 바꿀 수 있는지를 묻는 스크립트 쪽은 편집하는 객체가 필요해 목록을 따로 만든다.

## 스크립트 (`SchemaScriptGenerator`)

- 문장은 될 수 있는 대로 **대상 드라이버의 객체 관리자**가 만든다. 버려지는 명령 묶음(`AbstractCommandContext`)에 명령을 넣고 실행 동작을 글로 읽은 뒤
  `resetChanges(true)`로 바꾼 속성을 되돌린다. Object Explorer의 Delete·Rename(`ExplorerObjectCommands.prepare`/`discard`)과 테이블 디자이너가 쓰는 길이다.
  지우고 만드는 객체는 모델 캐시와 탐색기에 반영하지 않는다(아래 "모델을 바꾸지 않는 스크립트 만들기").
  그래서 DB마다 다른 문법을 드라이버가 정한다(SQL Server 기본값 제약 조건 다시 만들기, PostgreSQL `ALTER COLUMN … TYPE`, 인자가 붙는 `DROP FUNCTION`,
  SQL Server `DROP INDEX … ON`).
  - 지우기(모든 종류): 관리자의 `deleteObject`.
  - 새 테이블·열 더하기: 관리자의 `createNewObject`로 대상에 만들고 원본 열의 이름·형식·NOT NULL·기본값·자동 생성(같은 종류 DB에서는 IDENTITY 시작값·증가값도)을 넣는다(데이터 옮기기의 새 테이블과 같은 방법).
    같은 종류 DB의 새 테이블은 원본이 놓인 곳에 만든다(SQL Server 파티션 구성표·파일 그룹, 아래 "새 테이블이 놓이는 곳").
    새 테이블의 UNIQUE 제약 조건은 기본 키 다음에 만든다(아래 "자동 생성과 UNIQUE").
  - 열 바꾸기: 대상 열의 속성을 `PropertySourceEditable`로 바꿔 관리자의 변경 명령을 만든다(테이블 디자이너와 같다). 형식 속성은 드라이버마다 달라
    `fullTypeName`(PostgreSQL), `dataType`+`maxLength`·`precision`·`scale`(SQL Server), `typeName` 순서로 편집할 수 있는 것을 쓴다. `required`, `defaultValue`.
  - 사용자 정의 형식: 스키마를 대상 이름으로 바꾼 `스키마.형식`을 대상에서 찾아 쓰고, 없으면 열(새 테이블이면 테이블)을 빼고 주석을 남긴다(아래 "사용자 정의 형식").
    시퀀스의 형식과 루틴의 매개변수·반환 형식도 대상에서 찾아, 없으면 그 시퀀스·루틴을 빼고 주석을 남긴다.
- 관리자가 없는 것은 표준 SQL로 만든다: `ALTER TABLE … ADD [CONSTRAINT n] PRIMARY KEY (…)`, `… UNIQUE (…)`, `… FOREIGN KEY (…) REFERENCES … (…) [ON DELETE …] [ON UPDATE …]`,
  `CREATE [UNIQUE] INDEX n ON t (…)`(같은 종류 DB에서 원본 인덱스 정의가 있으면 그 정의). 같은 종류 DB에서 키가 서버의 인덱스인 키(SQL Server)는 원본 드라이버의
  키 선언으로 쓴다(`… ADD CONSTRAINT n PRIMARY KEY NONCLUSTERED (a DESC,b) ON [fg]`, 아래 "키의 클러스터형"). 시퀀스 바꾸기는 관리자가 하고(아래 "시퀀스 옵션"), 관리자가 바꾸지 못하는
  드라이버에서만 `ALTER SEQUENCE … INCREMENT BY/MINVALUE/MAXVALUE`를 쓰고 다른 옵션은 "직접 바꾸세요" 주석을 남긴다.
  시퀀스의 형식은 PostgreSQL에서만 `ALTER SEQUENCE … AS <형식> MINVALUE … MAXVALUE …`로 바꾸고, 다른 DB는 "그 자리에서 바꿀 수 없다" 주석을 남긴다(아래 "시퀀스 형식").
  제약 조건 이름은 같은 종류 DB에서만 옮긴다(SQL Server `PK__…` 같은 자동 이름은 다른 DB에서 뜻이 없다). 그것도 원본 테이블의 DDL이 그 이름으로 키를
  선언할 때만이다(아래 "키 이름", 2026-12-05).
- 뷰·루틴·트리거·시퀀스 만들기는 같은 종류 DB에서만 원본 정의(View DDL과 같은 `getObjectDefinitionText`)를 대상 이름으로 바꿔 쓴다. 다른 종류 DB로는
  "직접 만드세요" 주석을 남긴다. Oracle 시퀀스의 정의는 원본의 `LAST_NUMBER`를 `START WITH`로 쓰므로 새 시퀀스는 원본이 지금 있는 값에서 시작한다
  (`DBMS_METADATA`와 같음, [model-fixes.md](model-fixes.md) "Oracle 시퀀스 DDL의 START WITH"). 바꾸기: 루틴·트리거는 정의가 `CREATE OR REPLACE`/`CREATE OR ALTER`면 그것만, 아니면 지우고 다시 만든다.
  뷰는 드라이버가 그 자리에서 바꾸는 글을 주면 그 글로 바꾸고(SQL Server `ALTER VIEW`, PostgreSQL·Oracle `CREATE OR REPLACE VIEW`), 그럴 수 없으면 지우고 다시
  만들며 까닭을 주석으로 남긴다(아래 "뷰 바꾸기"). 그 글을 주지 않는 드라이버(MySQL·MariaDB 등)의 뷰는 지우고 다시 만든다.
  DDL이 뒤에 인덱스를 쓰는 뷰(SQL Server 인덱스된 뷰)는 그 DDL 원본으로 만들어 원본의 인덱스가 뷰 뒤에 온다(아래 "인덱스된 뷰").
  정의가 같고 인덱스만 다른 뷰는 뷰를 두고 고른 인덱스만 지우고 만든다(아래 "뷰의 인덱스").
- 순서: 지우기(외래 키 → 뷰·루틴·트리거 → 다른 인덱스 위의 인덱스 → 인덱스 → 기본 키·UNIQUE → 열 → 테이블 → 시퀀스) 다음 만들기(시퀀스 → 테이블 → 열 →
  테이블의 클러스터형 인덱스·키 → 기본 키·UNIQUE → 자동 생성 → 인덱스 → 다른 인덱스 위의 인덱스 → 외래 키 → 뷰·루틴·트리거 → 정책 → 설명, 아래 "인덱스의 순서"·
  "키의 클러스터형"·"설명").
  의존하는 것을 먼저 지우고 가리킬 것을 먼저 만든다. 스크립트가 지우거나 바꾸는 키·인덱스·테이블·열에 기대는 대상의 외래 키는 고르지 않았어도 첫 단계에서
  지우고 외래 키 단계에서 다시 만든다(아래 "참조되는 키의 외래 키").
- 다른 종류 DB의 기본값은 리터럴(숫자, 문자열)만 옮기고, 식(`now()` 등)은 "복사하지 않음" 주석을 남긴다. 이때 대상 열의 기본값은 그대로 둔다.

### SQL Server 기본값 제약 조건

SQL Server는 DEFAULT 제약 조건이 있는 열을 `ALTER COLUMN`으로 다른 형식으로 바꾸지 못한다(오류 5074 "The object 'DF__…' is dependent on column", 4922).
드라이버의 열 관리자(`ext.mssql` `SQLServerTableColumnManager.addObjectModifyActions`)가 스키마 비교 스크립트, 테이블 디자이너, 속성 화면의 문장을 함께 만든다.

| 바꾸는 것(SQL Server 2022에서 잰 것) | 제약 조건을 둔 채 |
|---|---|
| 같은 형식의 길이·자릿수, 정렬 규칙, NULL 허용(`max`인 열도) | 된다 |
| 다른 형식(`varchar` → `nvarchar`·`char`, `int` → `bigint`, `decimal` → `numeric`, `date` → `datetime2`) | 5074 |
| `varchar`·`nvarchar`·`varbinary`에서 `max`로, `max`에서 길이로 | 5074 |

- 제약 조건을 둔 채 되면 지우지 않는다. 기본값도 바뀌면 `ALTER COLUMN` 뒤에 지우고 다시 만든다. 26.5.1까지는 늘 먼저 지워서, NULL인 행이나 긴 값 때문에
  `ALTER COLUMN`이 실패하면 열이 기본값을 잃었다. 규칙은 `SQLServerTableColumn.isDefaultInTheWay`에 있고, 모델은 이미 새 형식을 가지므로 지금 형식은 서버에서 읽는다.
  사용자 형식과 그 바탕 형식 사이는 서버가 받지만 다른 형식으로 본다(아래 길로도 된다).
- 지워야 하면 지우기 → `ALTER COLUMN` → 다시 만들기다. 디자이너와 속성 화면의 저장은 트랜잭션이라 실패하면 모두 되돌아간다. 비교 스크립트는 문장마다 커밋되므로
  관리자가 옵션 `DBPScriptObject.OPTION_STATEMENTS_COMMIT`을 받으면 세 문장을 한 문장(`BEGIN TRY … END TRY BEGIN CATCH … END CATCH`)으로 쓴다. 실패하면
  `CATCH`가 원래 이름과 정의로 제약 조건을 되돌리고 `THROW`로 같은 오류를 낸다.
  - 자기 트랜잭션은 쓰지 않는다. 사용자가 연 트랜잭션에 끼어들지 않으려는 것이다. 열린 트랜잭션에서 `ALTER COLUMN`이 실패하면 서버가 트랜잭션을 커밋할 수 없게
    만들고(`XACT_STATE() = -1`) 배치 끝에 모두 되돌린다. 한 문장이 아니라 `ALTER COLUMN`만 있어도 같다. 그때는 제약 조건도 서버가 되돌리므로 `CATCH`가 손대지 않는다.
  - 오류는 배치의 뒤 결과로 온다. 쿼리 창과 SQL 스크립트 작업은 모든 결과를 읽으므로 보인다([sql-batch-errors.md](sql-batch-errors.md)). 저장은 첫 결과만 읽으므로
    이 한 문장을 쓰지 않는다.
  - `THROW`는 SQL Server 2012부터 있다. 그 전 서버에는 세 문장을 따로 쓰고, 앞에 되돌리는 문장을 적은 주석을 둔다. 여러 줄로 된 기본값이나 이름은
    줄마다 `--`를 붙이고 줄바꿈은 그대로 둔다.
- 이름: 같은 종류 DB는 원본 이름 그대로, 다른 종류 DB의 새 객체는 대상의 대소문자 규칙(`DBObjectNameCaseTransformer`, 데이터 옮기기와 같다).
  키·인덱스의 열과 외래 키의 참조 테이블은 짝지은 대상 객체의 이름을 쓴다.
- 머리말 주석: 원본, 대상, "실행 전에 검토하세요. 아직 아무것도 실행하지 않았습니다. 지우는 문장은 데이터를 잃을 수 있습니다."
- 쿼리 창: `SourceScripts.generateContainerScript`가 구분자를 정하고 SQL Server는 `USE <db>`로 시작한다. SQL Server 글은 주석 줄(머리말, "직접 하세요")이 끝나고
  문장이 오면 그 앞에 `GO` 줄을 둔다(아래 "SQL Server: 주석과 모듈의 배치"). 창은 개체에서 연 창과 같이 대상 DB·스키마에서
  열린다(`openPlacedScript(연결, 대상, 글)`, Modify와 같다). 글이 대상으로 옮겨 가므로(`USE`) 창의 실행도 늘 그곳에서 돈다: 주 세션을 함께 쓰는 SQL Server·MySQL/MariaDB·Oracle
  창은 그곳으로 연 자기 세션에서 돈다(2026-11-30, 앱 변경 #197). 어느 세션도 옮기지 않는다([swing-sql-editor-session-ui.md](swing-sql-editor-session-ui.md)
  "주 세션을 옮기던 명령: 개체의 DB/스키마에서 여는 창"). 문장은 `SchemaScriptGenerator`가 대상 개체의 DB 인스턴스 주 문맥을 그대로 써서 만든다(전과 같다).
  창은 열기만 하므로 실행은 사용자가 쿼리 창에서 한다. 쿼리 창의 실행 확인(DROP 확인 등)과 트랜잭션 규칙이 그대로 적용된다.

### SQL Server: 지우기 뒤의 USE (2026-12-02)

스크립트를 만드는 문맥(대상 연결의 주 문맥)의 기본 DB(A)가 대상 DB(B)와 다르면, SQL Server 관리자는 문장을 `USE [B]` … `USE [A]` 쌍으로 감싼다.
끝의 `USE [A]`는 그 문맥에서 실행해도 제자리로 돌아오게 하는 문장이다. 만들기·고치기는 2026-11-29부터 명령 옵션 `DBPScriptObject.OPTION_SKIP_DEFAULTS_RESTORE`가
있으면 이 문장을 빼지만, 프로시저·동의어·표 트리거의 **지우기**는 옵션을 보지 않았고 `SchemaScriptGenerator`도 옵션을 넘기지 않았다. 그래서 B의 프로시저와
트리거를 바꾸는(지우고 다시 만드는) 스크립트가 이렇게 되었다.

```
USE chr_204_b / GO / … / DROP TRIGGER dbo.chr_204_tr / GO / USE chr_204_a / GO / USE chr_204_b / GO / DROP PROCEDURE dbo.chr_204_p / GO /
USE chr_204_a / GO / … / CREATE TRIGGER dbo.chr_204_tr ON dbo.chr_204_t … / GO / CREATE PROCEDURE dbo.chr_204_p … / GO
```

원본 정의를 그대로 쓰는 만들기(`createFromDefinition`·`replaceDefinition`, DB 이름이 없음)가 A에서 돌았다. 실제로 실행하면 B의 트리거와 프로시저는 지워지고,
`CREATE TRIGGER`는 A에서 "dbo.chr_204_t가 없음"(8197)으로 실패해 스크립트가 멈췄다. 창의 세션도 A에 남았다. 표가 A에도 있었다면 트리거와 프로시저가 A에 만들어졌다.

- `SchemaScriptGenerator.render`가 관리자의 모든 동작(지우기, 새 테이블·열, 열 바꾸기)을 이 옵션으로 만든다. 글은 대상으로 옮겨 가는 문장으로 시작하고 창도 그곳에서
  돌므로, 글 가운데에서 돌아가는 문장은 늘 틀리다.
- `ext.mssql`: 프로시저·동의어 지우기(`SQLServerObjectManager.addDatabaseSwitchAction2`, 옵션을 받지 않는 같은 이름 메서드는 지움), 표 트리거 지우기
  (`SQLServerTableTriggerManager`), 일반 드라이버의 SQL Server 트리거 지우기(`SQLServerGenericTriggerManager`)가 옵션을 따른다. 뷰 지우기는 이미 따랐다.
- 옵션이 없는 길은 그대로 돌아간다: Object Explorer의 Delete와 그 미리 보기, 테이블 디자이너는 주 문맥에서 실행하므로 `USE [A]`가 남는다.
- 같은 원인을 본 다른 길: SQL Server 이름 바꾸기(`sp_rename`, DB를 붙인 시스템 프로시저 이름)와 다른 지우기는 `USE`를 넣지 않는다. MySQL/MariaDB·Oracle의 지우기·이름 바꾸기는
  DB/스키마를 옮기는 문장을 넣지 않는다(정규화한 이름). 같은 옵션을 보지 않는 만들기·고치기 길은 남아 있다: Oracle 형식(`OracleDataTypeManager.createOrReplaceProcedureQuery`). 이번 범위(지우기·이름 바꾸기) 밖이라
  고치지 않았다. MySQL 이벤트(`MySQLEventManager`)와 MariaDB 시퀀스 고치기(`MySQLSequenceManager.addObjectModifyActions`)의 `USE` 쌍은 이름에 DB가 붙어
  필요 없어 뺐다(결함 550, 결함 554).

확인(2026-12-02, 시험 VM SQL Server 2022, 연결 기본 DB `chr_204_a`, 원본 `chr_204_src.dbo`, 대상 `chr_204_b.dbo`, 앱 사본과 프로세스 안 시험 에이전트):

- 고치기 전: 위 글. 실행(F5, DROP 확인에서 실행)하면 B의 트리거·프로시저 둘이 지워지고 `CREATE TRIGGER`가 A에서 8197로 실패, 창의 세션과 상태 줄이 `chr_204_a`.
- 고친 뒤: 글에 `USE chr_204_a`가 없다(`USE chr_204_b` 다음 DROP 셋, 그다음 CREATE 둘). 실행하면 오류 없이 끝나고 B의 정의가 원본의 것(`SELECT 2`, `SET NOCOUNT ON`),
  A에는 아무것도 없고, 창의 세션과 상태 줄이 `chr_204_b`, 주 세션은 `chr_204_a` 그대로.
- 관리자가 만드는 지우기 글(옵션 없음 / 옵션 있음): 프로시저·동의어·표 트리거 모두 고치기 전에는 둘 다 `USE chr_204_b; DROP …; USE chr_204_a;`, 고친 뒤 옵션 있음은
  `USE chr_204_b; DROP …;`, 옵션 없음(Object Explorer Delete와 같은 길)은 그대로 `USE chr_204_a`로 끝난다. 뷰는 전후 같다(이미 옵션을 따름).
- 일반 드라이버의 SQL Server 트리거(`SQLServerGenericTriggerManager`)는 화면에서 확인하지 않았다(코드와 빌드만).

### 모델을 바꾸지 않는 스크립트 만들기 (2026-12-26, 작업 744)

- 증상: 비교 결과에 같은 테이블이 두 번 나오고 스크립트에 `DROP TABLE`이 두 번 있었다(한 번 관찰).
- 원인: 스크립트를 만드는 동안 지울 객체를 탐색기와 함께 쓰는 모델 캐시에서 빼고, 만든 객체를 넣었다가 끝에 되돌렸다. 그 사이에 탐색기나 다른 창이 연결을
  새로 고치면 캐시는 서버의 객체를 새 인스턴스로 다시 읽는데, 되돌리기가 옛 인스턴스를 한 번 더 넣었다(`AbstractObjectCache.cacheObject`는 같은 객체가 있는지
  보지 않는다). 새 테이블은 캐시에서는 빠져도 탐색기 노드로 남아, 다음 비교가 대상에 없는 테이블을 있다고 읽고 `CREATE TABLE` 대신 `ALTER TABLE`을 썼다.
  새로 고침이 없으면 일어나지 않는다: 한 비교로 스크립트를 두 번, 비교를 잇달아 세 번 해도 중복이 없었다.
- 고친 것 두 곳:
  - `SchemaScriptGenerator.newContext`: 객체를 지우고 만드는 명령의 모델 반영(`AbstractObjectManager.AbstractObjectReflector`)을 실행하지 않는다. 속성 변경은 전처럼
    넣고 되돌린다. 관리자가 바뀐 값으로 문장을 쓰고, 그것은 객체 목록을 바꾸지 않는다.
  - `AbstractObjectManager.DeleteObjectReflector`: 지우기를 되돌릴 때 캐시가 그 사이 비워졌거나 같은 이름의 새 인스턴스가 있으면 옛 객체를 넣지 않는다. 탐색기의
    Delete·Rename 미리 보기와 테이블 디자이너의 취소도 같은 자리다. 이름이 같은 오버로드 루틴은 지울 때 이미 있던 인스턴스와 비교해 구별한다.
- 같은 원인의 다른 결과: 열을 지우는 명령을 되돌리기 전에 테이블을 새로 고치면 테이블에 그 열 하나만 보였다. `JDBCStructCache.getChildrenCache`가 아직 읽지 않은 저장된
  객체에도 "읽었고 비었다"는 캐시를 만들었기 때문이다. 이제 저장된 객체의 빈 캐시는 읽은 것으로 치지 않아 다음에 부르는 곳이 서버에서 읽는다.
- 확인: 스크립트를 만드는 동안 다른 스레드가 대상을 계속 새로 고치게 하고 60번 비교했다(SQLite → 일부만 채운 SQLite). 중복이 나온 회차가 53에서 0이 되었다. 열 지우기 →
  새로 고침 → 되돌리기는 SQLite·PostgreSQL·SQL Server·MariaDB·Oracle에서 테이블의 모든 열이 한 번씩 보인다. 다섯 종류 DB를 서로 비교한 스크립트 50개는 이 변경으로 달라진 줄이
  없다(고치기 전의 중복이 탐색기에 남긴 `uxref` 테이블만 사라졌다).
- 연결 새로 고침 중에 Generic 드라이버의 데이터 소스가 잠깐 비어 있어 그 순간의 스크립트가 `NullPointerException`으로 끝나던 것은 작업 749에서 고쳤다
  ([generic-refresh.md](generic-refresh.md)).

### MariaDB 시퀀스 (2026-12-05, 앱 변경 #224·#225)

**보고:** MariaDB 시퀀스의 증가값 차이를 찾지 못함(#224, 앱 변경 210에서 재현), 만들기 글에 DB 이름이 없음(#225).

**고치기 전(`origin/command` `c41cf62ddf` 빌드, MariaDB 11.8, 원본 `chr_224_s`, 대상 `chr_224_b`, 연결 기본 DB `chr_224_a`, 앱 안 시험 에이전트):**
- 증가값 2/1, 최솟값 5/1, 최댓값 1000/기본인 시퀀스가 모두 "같은 객체"였다. 모델로 보면 정의를 읽은 뒤에도 `getIncrementBy()`·`getMinValue()`·`getMaxValue()`가 null이었다.
- Object Explorer에서 대상 쪽만 고른 시퀀스(`chr_224_cycle`, 선택이 속성을 읽어 값이 채워짐)는 "다름: 증가값 null → 1, 최솟값 null → 1, 최댓값 null → 100"으로 나왔고,
  스크립트에 절 없는 `ALTER SEQUENCE chr_224_b.chr_224_cycle;`이 들어가 실행하면 1064로 멈췄다(뒤의 표·뷰 만들기는 실행되지 않음).
- 원본에만 있는 시퀀스는 ``CREATE OR REPLACE SEQUENCE `chr_224_src` …``(DB 이름 없음)였다. 같은 스크립트의 시퀀스 지우기(`DROP SEQUENCE chr_224_b.…`),
  표(`CREATE TABLE chr_224_b.…`), 뷰(`` `chr_224_b`.`chr_224_v` ``)는 DB 이름이 붙는다. 그 글을 `chr_224_a` 창에 붙여 실행하면 시퀀스가 `chr_224_a`에 만들어졌다(카탈로그로 확인).

**근본 원인:** `MySQLSequence`의 값은 시퀀스 표를 읽는 `loadInfo`가 채우는데, 이것을 부르는 것은 모니터를 받는 속성 조회(`getIncrementBy(monitor)` 등)뿐이었다.
`DBSSequence` 조회(`MySQLSequence.java` 고치기 전 114-116, 127-129, 140-142)는 필드를 그대로 돌려주고, 비교기가 값을 불러오려고 먼저 읽는 정의(`getObjectDefinitionText`)는
`SHOW CREATE SEQUENCE`만 읽었다(`SchemaComparer.compareSequence`). 정의는 서버 글 그대로라 시퀀스 이름에 DB가 없었다(고치기 전 231).
같은 원인: `isCycle(monitor)`(고치기 전 168-171)도 값을 읽지 않아, 다른 속성보다 먼저 읽으면 `CYCLE` 시퀀스가 false였다(모델로 확인). 시작값·캐시는 모니터 조회가 읽는다.
다른 드라이버의 시퀀스(Oracle, PostgreSQL, SQL Server, Altibase, DB2, 일반 드라이버 등)는 목록을 읽을 때 값을 채우거나 PostgreSQL처럼 정의를 만들며 읽어 같은 문제가 없다(코드로 확인).

**고친 것(`ext.mysql` `MySQLSequence`만):** 정의를 읽을 때 값도 읽는다(PostgreSQL과 같은 약속). `isCycle(monitor)`도 값을 읽는다. 정의의 시퀀스 이름에 DB 이름이 없으면 붙인다
(트리거·프로시저·이벤트의 DDL 글과 같음). 비교기·스크립트 생성기는 바꾸지 않았다. 원본 DB 이름은 다른 정의처럼 `SchemaNameMapper`가 대상 이름으로 바꾼다.

**고친 뒤(같은 시험):**

| 경우 | 고치기 전 | 고친 뒤 |
|---|---|---|
| 증가값 2/1 | 같음 | 다름(증가값 2 → 1), `ALTER SEQUENCE chr_224_b.chr_224_inc INCREMENT BY 2` |
| 최솟값 5/1 | 같음 | 다름, `… MINVALUE 5` |
| 최댓값 1000/기본 | 같음 | 다름, `… MAXVALUE 1000` |
| 시작값·캐시·순환만 다름 | 같음(Object Explorer에서 본 쪽은 null 차이와 절 없는 ALTER) | 같음(비교 대상 아님, 위 "정의와 시퀀스") |
| 같은 시퀀스 | 같음 | 같음 |
| 원본에만 | `` CREATE OR REPLACE SEQUENCE `chr_224_src` … `` | `` CREATE OR REPLACE SEQUENCE chr_224_b.`chr_224_src` … `` |
| 대상에만 | `DROP SEQUENCE chr_224_b.chr_224_tgt` | 같음 |
| 스크립트를 `chr_224_a` 창에서 실행 | `chr_224_src`가 `chr_224_a`에, ALTER에서 1064 | 시퀀스 셋 바뀌고 `chr_224_src`는 `chr_224_b`에 |
| 스크립트를 대상 창에서 실행 | ALTER에서 1064 | 시퀀스는 모두 실행됨, 다시 비교하면 시퀀스 8개 같음 |

두 실행 모두 뒤의 ``ALTER TABLE … ADD CONSTRAINT `PRIMARY` PRIMARY KEY``가 1280으로 멈췄다. 이 고침과 다른 원인이고 고치기 전에는 그 앞의 ALTER에서 멈춰 드러나지 않았다
(아래 "키 이름"에서 고침). PostgreSQL 17(같은 시퀀스 짝)은 전후 같다: 증가값·최솟값·최댓값만 다름, `CREATE SEQUENCE chr_224_b.chr_224_src …`가 `public` 창에서도 대상 스키마에 만들어짐.
MySQL 8.4는 시퀀스 폴더가 없고 표 비교·스크립트가 전후 같다.

영향받을 수 있는 기능: MariaDB 시퀀스의 DDL 보기(이름에 DB가 붙고, 볼 때 시퀀스 표를 한 번 더 읽음), Object Explorer 시퀀스 속성(순환), Schema Compare의 MariaDB 시퀀스 비교·스크립트.

### 키 이름 (2026-12-05, 앱 변경 #254)

**보고:** MariaDB에서 원본에만 있는 표의 기본 키가 ``ALTER TABLE … ADD CONSTRAINT `PRIMARY` PRIMARY KEY (…)``로 나와 1280(Incorrect index name 'PRIMARY')으로
실패하고 스크립트가 멈춘다(뒤의 뷰가 만들어지지 않음, #224 시험에서 발견).

**고치기 전(`origin/command` `125e0e8012` 빌드, 앱 안 시험 에이전트, 원본에만 있는 표 4개(단일 키, 복합 키, AUTO_INCREMENT 키, 외래 키 둘), 키가 없는 표,
키 열이 다른 표, 뷰 하나):**
- MariaDB 11.8: 기본 키 여섯이 모두 ``ADD CONSTRAINT `PRIMARY` PRIMARY KEY``. 대상 창에서 실행하면 앞의 ``DROP PRIMARY KEY``와 `CREATE TABLE` 넷은 실행되고
  첫 ``ADD CONSTRAINT `PRIMARY` ``에서 1280으로 멈췄다. 표는 키 없이 남고(키를 지운 표 포함) 외래 키·인덱스·뷰는 만들어지지 않았다. 다시 비교하면 표 여섯이 다름, 뷰는 원본에만.
- MySQL 8.4: 같은 글이 끝까지 돈다. MySQL은 기본 키에 준 이름을 버리고 늘 `PRIMARY`로 둔다(`ADD CONSTRAINT chr_254_mypk PRIMARY KEY`도 `PRIMARY`가 됨, 확인함).
- PostgreSQL 17, SQL Server 2022(같은 DB의 두 스키마): 키 이름(`chr_254_d_pkey`, 사용자 이름 `chr_254_c_pk`, SQL Server 자동 이름 `PK__chr_254___…`)을 옮긴 글이 끝까지 돌고
  다시 비교하면 같은 객체 6개.

**근본 원인:** 스크립트 생성기가 같은 종류 DB면 카탈로그가 알려 준 제약 조건 이름을 그대로 `CONSTRAINT <이름>`으로 썼다
(`SchemaScriptGenerator.appendConstraintName`, 고치기 전 680-688). 그러나 카탈로그의 이름이 늘 DB가 되돌려 받는 이름은 아니다.
- MySQL 계열: 기본 키에는 이름이 없다. 카탈로그(`information_schema`, `SHOW INDEX`)는 모든 기본 키를 `PRIMARY`로 알려 주고(`MySQLCatalog`의 키 읽기도 이 이름으로
  기본 키를 알아본다), MariaDB는 그 이름을 거절하고(1280) MySQL은 받은 이름을 버린다. 서버의 표 DDL(`SHOW CREATE TABLE`)은 `PRIMARY KEY (…)`로 이름을 쓰지 않는다.
- Oracle: 이름 없이 만든 제약 조건은 `SYS_C…`가 된다. 옮기면 대상에서 사용자 이름이 되고, 다른 DB로 옮기면 그곳의 다른 제약 조건과 이름이 겹칠 수 있다(ORA-02264).
  `DBMS_METADATA`(View DDL과 같은 길)는 자동 이름 키를 `PRIMARY KEY ("ID")`로, 사용자 이름 키를 `CONSTRAINT "MES_AREA_PK" PRIMARY KEY`로 쓴다(시험 VM에서 읽기만 해서 확인).
- PostgreSQL `…_pkey`, SQL Server `PK__…`: 옮겨도 된다(이름은 스키마 안에서만 겹치면 안 되고, 대상 표의 키는 먼저 지운다). Chromite가 만드는 두 DB의 표 DDL은 키를 이름으로 선언한다.

**고친 것(`cmp.simple` `SchemaScriptGenerator`만):** 같은 종류 DB에서 키(기본 키·외래 키) 이름은 **원본 테이블의 DDL**(View DDL과 같은 `getObjectDefinitionText`)이
`CONSTRAINT <이름>`(그대로 또는 방언의 식별자 따옴표 안)으로 선언할 때만 쓴다. 아니면 이름 없이 써서 대상 DB가 이름 없는 키처럼 이름을 붙인다.
DB마다 예약된 이름(`PRIMARY`, `SYS_C…`)을 코드에 적지 않고 DB(드라이버)의 DDL이 하는 대로 따른다. 표마다 DDL을 한 번 읽는다(키를 만드는 표만).
DDL을 읽지 못하거나 없는 드라이버는 전처럼 이름을 옮긴다. 다른 종류 DB는 전처럼 이름을 옮기지 않는다.

**고친 뒤(같은 시험):**

| DB | 기본 키 글(고치기 전 → 고친 뒤) | 외래 키 | 대상 창에서 실행 | 다시 비교 |
|---|---|---|---|---|
| MariaDB 11.8 | ``ADD CONSTRAINT `PRIMARY` PRIMARY KEY (id)`` → `ADD PRIMARY KEY (id)`(여섯 모두, 복합 키 `(a, b)` 포함) | `chr_254_f_fk`, `chr_254_f_ibfk_1` 이름 그대로(전후 같음) | 1280에서 멈춤 → 끝까지 돎 | 표 6개 다름·뷰 원본에만 → 표 6개 같음 |
| MySQL 8.4 | 같음 | 같음 | 전후 모두 끝까지 돎 | 전후 표 6개 같음 |
| PostgreSQL 17 | `ADD CONSTRAINT chr_254_d_pkey …`, `chr_254_c_pk` 그대로(전후 글이 같음) | 그대로 | 끝까지 돎 | 같은 객체 6개 |
| SQL Server 2022 | `ADD CONSTRAINT PK__chr_254___3213E83FA51C6E6D …`, `chr_254_c_pk` 그대로(전후 글이 같음, 대상 쪽 지우는 키 이름만 다시 만든 표라 다름) | 그대로 | 끝까지 돎 | 같은 객체 6개 |

- MariaDB·MySQL에서 다시 비교하면 뷰 `chr_254_v`가 "다름"으로 남는다(전후 같음, 서버의 `SHOW CREATE VIEW`는 DB 이름 말고 같음). 이 고침과 다른 원인이고 살펴보지 않았다(2026-12-06 고침, 아래 "정의 비교의 한정자").
- Oracle은 앱에서 확인하지 않았다(시험 VM의 Oracle 1521에서 `DBMS_METADATA` 글만 읽어 확인). 고친 뒤에는 자동 이름 키를 이름 없이, 사용자 이름 키를 이름과 함께 만든다.
  외래 키는 2026-12-20(결함 555)부터 그렇다: 그 전에는 옵션 없이 읽은 Oracle 테이블 DDL에 외래 키가 없어 사용자 이름 외래 키도 이름 없이 만들어졌다
  ([model-fixes.md](model-fixes.md) "Oracle 테이블 DDL의 외래 키 옵션 기본값").
- 영향받을 수 있는 기능: Schema Compare 스크립트의 기본 키·외래 키 이름(같은 종류 DB). 키를 만드는 원본 표마다 DDL을 한 번 더 읽는다.

### 자동 생성과 UNIQUE (2026-12-06, 앱 변경 #259·#260)

**보고:** 스크립트로 만든 표에서 AUTO_INCREMENT·IDENTITY(#259)와 UNIQUE 제약 조건(#260)이 빠지고, 다시 비교해도 차이로 나오지 않는다.

**근본 원인:**
- 비교: 열은 형식·NULL 허용·기본값만 비교했다(`SchemaComparer.compareColumns`, 고치기 전 464-504). 자동 생성은 다른 종류 DB에서 기본값을 건너뛰는 조건으로만 쓰였다.
  UNIQUE 제약 조건은 읽는 곳이 없었다. 기본 키는 `getPrimaryKey`, 외래 키는 `getAssociations`로 읽고, 인덱스 목록(`getIndexes`, 고치기 전 758-773)은 제약 조건과 이름이 같은 인덱스를 뺐으므로
  UNIQUE 제약(그리고 MySQL 계열의 고유 인덱스, 카탈로그가 UNIQUE 제약으로 알려 줌)은 어디에서도 비교되지 않았다.
- 스크립트: 새 열에 이름·형식·NOT NULL·기본값만 넣었고(`SchemaScriptGenerator.defineColumn`, 고치기 전 471-502) 새 표에는 기본 키·인덱스·외래 키만 더했다(`createTable` 433-447).

**고친 것(`cmp.simple`과 화면 이름의 `ui.swing`):**
- `SchemaCompareItem`: 종류 `UNIQUE_KEY`, 속성 `AUTO_GENERATED`. `SchemaComparePanel`의 이름(`고유 키`, `자동 생성`)·아이콘.
- 비교: 위 "비교"의 자동 생성·UNIQUE 줄.
- 스크립트:
  - UNIQUE: 새 표는 기본 키 다음에 `ALTER TABLE … ADD [CONSTRAINT n] UNIQUE (…)`, 원본에만 있으면 더하고, 대상에만 있으면 관리자의 `deleteObject`(MySQL `DROP KEY`,
    다른 DB `DROP CONSTRAINT`), 다르면 지우고 더한다. 이름은 기본 키와 같은 규칙(위 "키 이름")이고, MySQL DDL의 `UNIQUE KEY <이름>`도 선언으로 본다
    (MySQL은 이름 없는 UNIQUE에도 첫 열 이름을 붙여 DDL에 쓰므로 이름이 옮겨진다). 다른 종류 DB는 이름 없이 만든다.
  - 자동 생성: 드라이버의 열 속성(`identity`, 없으면 `autoGenerated`)을 `PropertySourceEditable`로 넣는다. 같은 종류면 원본 값, 다른 종류면 참/거짓 속성은 `isIdentity`,
    종류 속성(PostgreSQL `PostgreAttributeIdentity`)은 이름에 `DEFAULT`가 든 값(`GENERATED BY DEFAULT`, MySQL AUTO_INCREMENT처럼 값을 직접 넣을 수 있다).
    - 저장된 열에서도 바꿀 수 있는 속성(MySQL `autoGenerated`)은 키를 더한 뒤 따로 쓴다(새 단계 "자동 생성"). MySQL은 키가 아닌 열의 AUTO_INCREMENT를 거절하고(MariaDB 1075 확인)
      이 스크립트는 키를 `CREATE TABLE` 뒤에 더하기 때문이다. 새 표·열은 그동안만 저장된 것으로 표시해 관리자가 열 변경(`ALTER TABLE … MODIFY COLUMN … auto_increment`)을 쓰게 한다.
    - 새 열에서만 정할 수 있는 속성(SQL Server `identity`, PostgreSQL `identity`)은 `CREATE TABLE`에 넣는다. 이미 있는 열은 바꾸지 못하므로 열 주석
      `script_auto_generated_not_set`("직접 설정하세요")을 남기고, 다시 비교하면 그 차이가 남는다.
    - 그 주석은 열의 다른 주석과 함께 열 단계에 둔다. SQL Server에서 주석이 뒤의 `CREATE VIEW`와 한 배치가 되던 문제는 스크립트 글이 주석을 따로 배치로 나누어 풀었다
      (아래 "SQL Server: 주석과 모듈의 배치").

**정의 비교의 한정자(#261):** 스크립트를 돌린 뒤 다시 비교해도 MariaDB·MySQL 뷰가 "정의 다름"으로 남았다(스크립트를 돌리기 전에도 같은 정의의 뷰가 다름).
- 근본 원인: 비교는 원본 정의의 스키마 이름만 대상 이름으로 바꾸고 글을 그대로 견줬다(`compareDefinition`, 고치기 전 372-388). MySQL의 `SHOW CREATE VIEW`는 **읽는 세션의 현재 DB**
  이름을 빼고 다른 DB 이름은 붙인다. 연결의 기본 DB가 대상(`chr_259_b`)이라 대상 글은 `` VIEW `chr_259_vb` … from `chr_259_both` ``, 원본 글은
  `` `chr_259_s`.`chr_259_vb` … `chr_259_s`.`chr_259_both` ``였고 이름을 바꿔도 한정자 있음·없음이 달랐다. Oracle은 사용자가 쓴 대소문자를 뷰 본문에 그대로 두어
  (`chr_259_b.chr_259_both`) 바꾼 이름(`CHR_259_B.`)과 대소문자가 달랐다. PostgreSQL `pg_get_viewdef`도 search_path에 따라 한정자를 쓴다(이 시험에서는 둘 다 붙음).
  항목 글의 "정의"(`DEFINITION null -> null`)는 값을 싣지 않는 설계다(두 글은 아래 DDL 보기로 본다).
- 고친 것: `SchemaNameMapper.unqualify`가 대상 DB·스키마 이름과 뒤의 구분자를 걷어 낸다(따옴표 있는 이름은 그대로, 없는 이름은 대소문자 무시). 같은 종류 DB에서 원본(이름 바꾼 뒤)과 대상 글에
  똑같이 적용한다. 두 연결의 스키마 이름이 같아도 만든다(세션에 따라 한쪽만 한정자가 있을 수 있다). 기본값 비교에도 적용한다(`nextval('b.seq')` ↔ `nextval('seq')`).
  스크립트의 글은 바꾸지 않는다. 대상 스키마와 이름이 같은 별칭(`b.col`)의 한정자도 걷히지만 양쪽에 같이 걷히므로 비교에만 영향이 있다.

**시험(앱 안 시험 에이전트, 같은 시나리오를 고치기 전 `415c4c57ac` 빌드와 고친 빌드에서, 원본 `s`·대상 `b`, 스크립트는 패널의 Generate Script가 연 대상 창에서 실행):**
원본에 AUTO_INCREMENT/IDENTITY/serial/identity 키 표 `chr_259_ai`(UNIQUE `chr_259_ai_uq`), 이름 없는 2열 UNIQUE 표 `chr_259_u2`, 양쪽에 있는 `chr_259_both`(원본 자동 생성+UNIQUE(a),
대상 일반 키+UNIQUE(b)), 뷰 `chr_259_v`(원본에만)와 `chr_259_vb`(양쪽 같은 정의). PostgreSQL은 `chr_259_id`(GENERATED BY DEFAULT)도.

| DB | 처음 비교(고치기 전 → 고친 뒤) | 만들어진 대상(고치기 전 → 고친 뒤) | 다시 비교(고치기 전 → 고친 뒤) |
|---|---|---|---|
| MariaDB 11.8.9 | `chr_259_both` 같음, 뷰 `chr_259_vb` 다름 → `chr_259_both`의 `id` 자동 생성 true/false, UNIQUE `chr_259_both_a` 원본에만, `chr_259_both_b` 대상에만, 뷰 같음 | AUTO_INCREMENT·UNIQUE 없음 → `ADD PRIMARY KEY`, `ADD CONSTRAINT chr_259_ai_uq UNIQUE (code)`, `ADD CONSTRAINT a UNIQUE (a, b)` 다음 `MODIFY COLUMN id int(11) auto_increment NOT NULL`(`chr_259_ai`, `chr_259_both`), `DROP KEY chr_259_both_b` | 뷰 둘 다름, 같은 객체 3 → 차이 없음, 같은 객체 5 |
| MySQL 8.4 | MariaDB와 같음 | MariaDB와 같음(`int`) | 뷰 둘 다름 → 차이 없음, 같은 객체 5 |
| PostgreSQL 17 | `chr_259_both` 같음 → `id` 자동 생성 Always/false, UNIQUE 원본에만·대상에만 | serial만 남고 identity·UNIQUE 없음 → `chr_259_id`는 `GENERATED BY DEFAULT AS IDENTITY`, UNIQUE 셋 더함(`chr_259_u2_a_b_key` 이름 그대로), `chr_259_both.id`는 주석 | `chr_259_ai.id` 기본값 `…_seq1`, 시퀀스 `chr_259_ai_id_seq1` 대상에만 → 같은 둘(한계 "PostgreSQL 소유 시퀀스") + `chr_259_id_id_seq1` 대상에만 + `chr_259_both.id` 자동 생성 Always/false(주석의 차이) |
| SQL Server 2022 | `chr_259_both` 같음 → `id` 자동 생성 true/false, UNIQUE 원본에만·대상에만 | IDENTITY·UNIQUE 없음 → `id int IDENTITY(1,1)`, UNIQUE 셋(`UQ__…` 이름도 DDL이 선언하므로 그대로), `chr_259_both.id`는 주석 | 차이 없음, 같은 객체 5 → `chr_259_both.id` 자동 생성 true/false(주석의 차이)만, 같은 객체 4 |
| Oracle 26ai Free (23.26) | `CHR_259_BOTH.ID` 기본값 `ISEQ$$…`, `ISEQ$$` 시퀀스 원본에만, 뷰 다름 → 뷰 같음, UNIQUE 원본에만·대상에만 | IDENTITY가 시퀀스+기본값으로 바뀜(전후 같음, 한계 "Oracle IDENTITY"), UNIQUE 없음 → UNIQUE 셋(`CHR_259_U2`는 이름 없이, 대상이 `SYS_C…`를 붙임) | 같은 객체 7(전후), 고친 뒤 UNIQUE 포함 |
| MySQL → PostgreSQL | 표 셋·뷰 둘 원본에만(전후) | 키만 → `id int GENERATED BY DEFAULT AS IDENTITY`, UNIQUE 셋(이름 없이) | 뷰 원본에만(다른 종류라 옮기지 않음) + 고친 뒤 identity 시퀀스 둘 대상에만(한계 "PostgreSQL 소유 시퀀스") |
| SQL Server → PostgreSQL | 위와 같음 | 위와 같음 | 위와 같음 |

- SQL Server IDENTITY의 시작값·증가값은 2026-12-11부터 비교하고 새 열에 옮긴다(아래 "SQL Server IDENTITY 시작값·증가값"). 위 표의 SQL Server 줄은 그 전의 결과다.
- 영향받을 수 있는 기능: Schema Compare의 열·키 비교(자동 생성·UNIQUE 차이가 새로 나옴, MySQL 고유 인덱스는 인덱스가 아니라 UNIQUE로 나옴), 스크립트의 새 표·열과 단계 순서,
  같은 종류 DB의 뷰·루틴·트리거 정의와 기본값 비교.

### Oracle IDENTITY와 PostgreSQL 소유 시퀀스 (2026-12-06, 앱 변경 #285)

문제: Oracle 드라이버가 IDENTITY 열을 읽지 않아(`isAutoGenerated`가 늘 거짓) 열은 `"OWNER"."ISEQ$$_n".nextval` 기본값으로, 시스템 시퀀스 `ISEQ$$_n`은
보통 시퀀스로 비교되었다. 스크립트는 대상의 `ISEQ$$`를 지우려다 첫 문장에서 멈췄다(ORA-32794 "시스템 생성 시퀀스를 삭제할 수 없음"). PostgreSQL에서는 identity·serial 열의
시퀀스가 따로 만들어진 뒤 열이 둘째 시퀀스(`…_seq1`)를 만들어, 다시 비교하면 기본값 차이와 대상에만 있는 `…_seq1`이 남았다.

원인과 고친 곳(모두 드라이버가 사실을 알려 주게 하고, 비교는 드라이버 속성으로만 판단):

- `ext.oracle`: `OracleTableColumn`이 `IDENTITY_COLUMN`, `DEFAULT_ON_NULL`과 `ALL_TAB_IDENTITY_COLS.GENERATION_TYPE`(열 쿼리에 LEFT JOIN)을 읽어
  `identity` 속성(`OracleTableColumnIdentity`: Always / By Default / By Default On Null)과 `isAutoGenerated`를 알려 준다. 시스템 시퀀스의 nextval 기본값은 IDENTITY 절의
  일부라 기본값으로 내놓지 않는다. `OracleTableColumnManager`가 형식 뒤에 `GENERATED … AS IDENTITY`를 적고, 열 복사가 IDENTITY를 옮긴다. 새 열에서만 정할 수 있다
  (있는 열은 ORA-30673). `OracleSequence.identityOf`는 시스템 시퀀스의 `테이블.열`(시퀀스 쿼리에 `ALL_TAB_IDENTITY_COLS` LEFT JOIN).
- `ext.postgresql`: `PostgreSequence.identityOf`(지연 속성, `pg_depend`)는 identity(`i`) 열, 또는 시퀀스를 소유(`a`)하고 그 시퀀스로 serial로 읽히는 열의
  `테이블.열`. serial이 아닌 열(이름이 다르거나 옵션을 바꾼 시퀀스의 `int4 DEFAULT nextval`, [postgresql-schema-ddl.md](postgresql-schema-ddl.md)
  "serial로 읽는 열")은 다시 만들어도 시퀀스를 만들지 않으므로 null. `PostgreAttribute.identity`는 정수 형식(smallint, integer,
  bigint)의 열에서만 편집할 수 있다. 다른 형식이면 CREATE가 실패하므로("identity column type must be smallint, integer, or bigint") 비교 스크립트가 문장 대신 주석을 남긴다.
- `cmp.simple`: `identityOf`가 있는 시퀀스는 비교 대상에서 뺀다(열과 함께 만들어지고 지워진다). 새 열의 자동 생성 값이 "없음"이면 속성을 정할 수 있는지 보기 전에 끝낸다
  (serial 열에 "직접 설정하세요" 주석이 붙지 않게).
- 탐색기에서 시퀀스를 숨기지 않으려고 `DBPSystemObject`(시스템 객체 표시 설정에 따라 숨음) 대신 속성을 썼다. 모델 번들(`model`)은 바꾸지 않았다.

확인: PostgreSQL 17.11과 Oracle 26ai Free(23.26, 1521)의 `chr_285` 시험 객체. 원본 `s`/`CHR_285_S`: serial(`chr_285_ser`), identity BY DEFAULT(`chr_285_idd`), ALWAYS(`chr_285_ida`, 대상에도 같은 표),
테이블 이름을 바꾼 serial(`chr_285_ren`, 시퀀스 `chr_285_old_id_seq`), 따로 만든 시퀀스(`chr_285_free_seq`, INCREMENT BY 5), Oracle BY DEFAULT ON NULL(`CHR_285_IDN`).
병합된 빌드(d7db9e2ce5)와 고친 빌드에서 각각 스크립트를 쿼리 창에서 끝까지 돌리고 다시 비교했다.

| 경우 | 고치기 전 | 고친 뒤 |
|---|---|---|
| PostgreSQL → PostgreSQL | 시퀀스 넷(소유 셋 포함) 원본에만, 스크립트가 `CREATE SEQUENCE …_idd_id_seq`·`…_ser_id_seq`를 따로 만듦 → 다시 비교: `chr_285_ser.id` 기본값 `…_seq1`, `…_idd_id_seq1`·`…_ser_id_seq1` 대상에만, 주인 없는 시퀀스 둘이 대상에 남음 | 시퀀스는 `free_seq`·`old_id_seq`만 비교, 표는 `serial4`·`GENERATED BY DEFAULT AS IDENTITY`로 만들어 열마다 소유 시퀀스 하나(`pg_depend` a/i) → 다시 비교: 차이 없음, 같은 객체 6 |
| Oracle → Oracle | `ISEQ$$` 넷 원본에만·대상에만, `CHR_285_IDA.ID` 기본값 다름 → 스크립트가 첫 문장 `DROP SEQUENCE CHR_285_B."ISEQ$$_…"`에서 ORA-32794로 멈춤, 아무것도 바뀌지 않음 | `ISEQ$$`는 나오지 않고 `CHR_285_IDA`는 같음 → `ID NUMBER GENERATED BY DEFAULT AS IDENTITY`, `ID NUMBER(10,0) GENERATED BY DEFAULT ON NULL AS IDENTITY`, `CHR_285_FREE_SEQ` → 다시 비교: 차이 없음, 같은 객체 4 |
| Oracle → PostgreSQL | `ISEQ$$` 셋 원본에만, 열은 `numeric` + "기본값 `ISEQ$$…nextval` 복사 안 함" 주석 → 다시 비교: `ISEQ$$` 원본에만 남음, 자동 생성 차이 없음(Oracle이 거짓이라) | `ISEQ$$` 없음, 열은 `numeric` + "자동 생성을 설정할 수 없음" 주석(PostgreSQL은 numeric identity를 받지 않음) → 다시 비교: 자동 생성 true/false 차이가 남음(한계) |
| PostgreSQL → Oracle | 소유 시퀀스 넷 원본에만, 열은 `INTEGER` + "설정할 수 없음" 주석 → 다시 비교: 자동 생성 true/false 차이 넷 | 열은 `INTEGER GENERATED BY DEFAULT AS IDENTITY`(serial·이름 바꾼 serial 포함) → 다시 비교: 자동 생성 차이 없음 |

- 두 다른 종류 경우에 남는 형식 차이(`NUMBER(10,0) → numeric(10,0)` / `numeric(10)`, `INTEGER` / `NUMBER(38,0)`)는 이 변경 전에도 있던 형식 비교의 차이다(이 변경 범위 밖).
- Oracle 표 디자이너의 IDENTITY 열 바꾸기 문장(`MODIFY ID NUMBER(12,0) GENERATED ALWAYS AS IDENTITY NOT NULL`)은 SQL로만 확인했다(전에 나오던 `DEFAULT "…"."ISEQ$$_n".nextval`는 ORA-30674).
- 영향받을 수 있는 기능(드라이버가 알려 주는 값이 바뀜): Oracle 열 속성 화면과 테이블 디자이너, Oracle 열 복사, Oracle 결과 집합 편집, SQL 생성, SQL 내보내기, 데이터 옮기기,
  Oracle·PostgreSQL 시퀀스 속성 화면(새 "ID 열" 속성), PostgreSQL 테이블 디자이너(정수가 아닌 형식의 열에서 identity를 고를 수 없음). Oracle 쪽은 아래에서 화면으로 확인했다.

#### Oracle 화면 확인 (고치기 전 d7db9e2ce5 빌드와 고친 빌드)

시험 사용자 `CHR_285_S`: `CHR_285_RA (ID NUMBER GENERATED ALWAYS AS IDENTITY PRIMARY KEY, V VARCHAR2(20))`, `CHR_285_RD`(같은 꼴, BY DEFAULT), 각 행 하나.
쿼리 관리자에 남은 문장으로 확인했다.

- **결과 집합 편집: 두 빌드에서 같다.** 바뀐 것은 바인딩뿐이다(ID 열의 `isAutoGenerated` 거짓 → 참, 기본값 `ISEQ$$…nextval` → 없음).
  - ID를 비운 새 행: `INSERT INTO CHR_285_S.CHR_285_RA (V) VALUES ('ra-empty')`(RD도 같음). DB가 ID를 매김.
  - RD에 ID를 적은 새 행: `INSERT INTO CHR_285_S.CHR_285_RD (ID,V) VALUES (100,'rd-typed')`. 적은 값이 그대로 감.
  - ID가 아닌 칸 고치기: `UPDATE CHR_285_S.CHR_285_RA x SET x.V='ra-edit' WHERE x.ID=1`(RD도 같음).
  - 두 빌드 모두 ID를 비운 새 행을 저장한 뒤 그 행의 ID 칸에 ROWID가 보이고 다시 읽기가 ORA-00904로 실패한다. 이 변경 전부터 있던 결함이라 따로 기록했다(앱 변경 #288).
- **테이블 디자이너**: 고치기 전에는 ID 열의 기본값 칸에 `"CHR_285_S"."ISEQ$$_…".nextval`가 보이고 IDENTITY 속성이 없었다. 고친 뒤에는 "ID 열" = By Default(저장된 열은 고칠 수 없음),
  기본값 칸은 비어 있다. 새 표의 IDENTITY 열은 아래 "디자이너의 새 IDENTITY 열".
- **SQL 생성(결과 집합 메뉴)**: INSERT(`INSERT INTO CHR_285_S.CHR_285_RD (ID, V) VALUES(1, 'rd-edit');`, RA도 ID 포함)와 UPDATE는 두 빌드에서 같다. MERGE는 "알아 둘 동작 변경".
- **SQL 내보내기(기본 설정)**: "알아 둘 동작 변경".
- **데이터 옮기기**: 코드로만 확인했다. "자동 생성 열 옮기기"(`DatabaseConsumerSettings.transferAutoGeneratedColumns`)는 기본이 켜짐이라 IDENTITY 열 값이 그대로 옮겨진다.
  끄면 이제 Oracle IDENTITY 열이 빠진다(전에는 Oracle에서 자동 생성 열이 없어 끄든 켜든 같았다). 새로 만드는 대상 표의 열은 원본을 복사하지 않고 만들므로(`DatabaseTransferUtils`,
  `createNewObject`의 `copyFrom` null) IDENTITY가 되지 않는다(전과 같음). 옵션을 끄면 작업 1395부터 번호 열이 된다([swing-data-transfer.md](swing-data-transfer.md) "번호를 옮기지 않는 새 테이블").

#### 알아 둘 동작 변경

Oracle IDENTITY 열이 이제 자동 생성 열로 알려지므로, 자동 생성 열을 빼는 기능에서 IDENTITY 열이 빠진다. 다른 DB의 AUTO_INCREMENT·IDENTITY 열이 이미 받던 처리와 같아서 그대로 둔다.

- **SQL 생성 → MERGE**: INSERT 가지에서 ID가 빠진다(`SQLGeneratorMergeFromData`가 자동 생성 열을 늘 뺌).
  - 고치기 전: `… WHEN NOT MATCHED THEN INSERT (ID, V) VALUES (src.ID, src.V);`
  - 고친 뒤(BY DEFAULT 표): `… WHEN NOT MATCHED THEN INSERT (V) VALUES (src.V);`
  - 고친 뒤 ALWAYS 표(만들기만 하고 실행하지 않음):
    ```sql
    MERGE INTO CHR_285_S.CHR_285_RA tgt
    USING (SELECT 1 AS ID, 'seed' AS V FROM DUAL) src
    ON (tgt.ID = src.ID)
    WHEN MATCHED THEN UPDATE SET tgt.V = src.V
    WHEN NOT MATCHED THEN INSERT (V)
    VALUES (src.V);
    ```
    ALWAYS 열에는 값을 넣을 수 없으므로(ORA-32795) 전의 `INSERT (ID, V)`는 실행하면 실패하던 문장이다.
- **SQL 내보내기(기본 설정, SQL 형식)**: ID가 빠진다. "자동 생성 열 포함"(`includeAutoGenerated`, 기본 꺼짐)을 켜면 다시 들어간다.
  - 고치기 전: `INSERT INTO CHR_285_S.CHR_285_RD (ID,V) VALUES (1,'rd-edit'), (2,'rd-empty'), (100,'rd-typed');`
  - 고친 뒤: `INSERT INTO CHR_285_S.CHR_285_RD (V) VALUES ('rd-edit'), ('rd-empty'), ('rd-typed');`
  - 다른 곳에 다시 넣을 때 ID 값이 새로 매겨진다. 같은 ID가 필요하면 그 속성을 켠다.

#### 디자이너의 새 IDENTITY 열

고친 첫 빌드에서는 NOT NULL을 체크하지 않은 새 IDENTITY 열이 `ID NUMBER(38,0) GENERATED … AS IDENTITY NULL`로 적혔다. Oracle은 IDENTITY 열에 NULL 절을 받지 않아 실행하면 실패했다
(ALWAYS·BY DEFAULT ORA-30670, BY DEFAULT ON NULL ORA-30665). 고치기 전에는 IDENTITY 속성이 없어 `ID NUMBER(38,0) NULL`이었다.

- 고친 곳: `OracleTableColumnManager.OracleNullNotNullModifier`. 새 IDENTITY 열은 NOT NULL 체크와 관계없이 `NOT NULL`을 적는다. CREATE TABLE의 열과 ALTER TABLE ADD가 같은
  열 선언(`getNestedDeclaration`)을 쓰므로 한 곳에서 정해진다. 저장된 IDENTITY 열의 MODIFY에는 NULL 절을 적지 않는다(이미 NOT NULL이고, 다시 적으면 ORA-01442).
  IDENTITY가 아닌 열은 전과 같다(`NullNotNullModifierConditional`, 아래 V 열 `VARCHAR2(100) NULL`).
- 확인(고친 빌드, NOT NULL 체크하지 않음, 저장 대화상자의 글을 실행):

  | 표 | 저장할 때 보인 DDL | 카탈로그(NULLABLE / IDENTITY_COLUMN / DEFAULT_ON_NULL / GENERATION_TYPE) | 저장 뒤 디자이너 |
  |---|---|---|---|
  | `CHR_285_NA` | `ID NUMBER(38,0) GENERATED ALWAYS AS IDENTITY NOT NULL, V VARCHAR2(100) NULL` | N / YES / NO / ALWAYS | NOT NULL 체크됨, ID 열 Always |
  | `CHR_285_NB` | `ID NUMBER(38,0) GENERATED BY DEFAULT AS IDENTITY NOT NULL, V VARCHAR2(100) NULL` | N / YES / NO / BY DEFAULT | NOT NULL 체크됨, ID 열 By Default |
  | `CHR_285_NC` | `ID NUMBER(38,0) GENERATED BY DEFAULT ON NULL AS IDENTITY NOT NULL, V VARCHAR2(100) NULL` | N / YES / YES / BY DEFAULT | NOT NULL 체크됨, ID 열 By Default On Null |
  | `CHR_285_PL`(있는 표에 열 더하기) | `ALTER TABLE CHR_285_S.CHR_285_PL ADD ID NUMBER(38,0) GENERATED BY DEFAULT AS IDENTITY NOT NULL` | N / YES / NO / BY DEFAULT | NOT NULL 체크됨, ID 열 By Default |

  V 열은 모두 NULLABLE Y. 네 문장 모두 오류 없이 실행되었다(쿼리 관리자 `META_DDL OK`).
- 고친 뒤 Oracle → Oracle 비교를 다시 돌렸다. 스크립트(`CREATE SEQUENCE … CHR_285_FREE_SEQ`, `CHR_285_IDD`·`CHR_285_IDN` 만들기, 기본 키 둘)가 끝까지 돌고, 다시 비교하면 차이 없음, 같은 객체 4.

#### 12c보다 오래된 Oracle (코드로 확인)

`ALL_TAB_IDENTITY_COLS`가 없는 서버에서는 `OracleDataSource.isViewAvailable`의 `SELECT 1 FROM "SYS"."ALL_TAB_IDENTITY_COLS" WHERE 1<>1`이 실패해 거짓을 돌려주고 기억한다.
그러면 열 쿼리와 시퀀스 쿼리에 그 뷰를 붙이지 않는다. 열 쿼리에 `IDENTITY_COLUMN`이 없으면 `JDBCUtils.safeGetBoolean`이 거짓을 돌려주고(디버그 로그 한 번), 열은 IDENTITY 없음·자동 생성 아님·
기본값 그대로로 읽힌다. 시퀀스의 `identityOf`는 null이라 비교에서 빠지는 시퀀스도 없다. 곧 이 변경 전과 같다. 그 서버에는 IDENTITY 열도 없다.
다만 뷰 확인이 다른 까닭(잠깐의 연결 오류 등)으로 실패해도 거짓을 기억한다(전부터 있던 도우미의 동작).

### SQL Server: 주석과 모듈의 배치 (2026-12-11, 앱 변경 #281)

SQL Server는 뷰·프로시저·함수·트리거의 글(`sys.sql_modules.definition`)을 배치의 처음부터 저장한다. 스크립트 글(`SourceScripts.renderScript`)은 문장마다 `GO`를 두지만
주석 동작 뒤에는 두지 않아서, 머리말과 "직접 하세요" 주석이 바로 뒤의 `CREATE VIEW`와 한 배치로 실행되었다. 쿼리 창(`SQLScriptBatches`)은 `GO` 사이를 한 번에 보내므로
그 주석이 뷰 정의의 첫 줄이 되었고, 다시 비교하면 뷰가 `DIFFERENT`로 나왔다.

- 배치 구분자가 있는 방언(SQL Server 계열, `getBatchDelimiters`가 `GO`)에서는 이어진 주석 줄이 끝나고 문장이 오면 그 앞에 `GO` 줄을 둔다. 주석은 자기만의 배치가 되고 모듈은
  늘 배치의 첫 문장이 된다. 어느 단계의 주석이 어느 객체 앞에 오든 같은 규칙이라, 주석을 놓는 자리를 옮길 필요가 없다.
- 주석만의 배치는 쿼리 창에서 오류 없이 지나간다(쿼리 관리자에 문장으로 남지 않음).
- 다른 DB는 글을 바꾸지 않는다. MariaDB·MySQL(`SHOW CREATE`, `information_schema`), PostgreSQL(`pg_get_viewdef`, `pg_get_functiondef`, `pg_get_triggerdef`),
  Oracle(`ALL_VIEWS.TEXT`, `ALL_SOURCE`, `DBMS_METADATA`)은 문장 앞 주석을 정의에 넣지 않음을 확인했다(SQL Server만 넣음).
- 확인(SQL Server → SQL Server, 고친 빌드): 스크립트는 `USE` / 머리말 세 줄과 `chr_281_t.id` 주석 / `GO` / `CREATE VIEW` / `GO` / `CREATE PROCEDURE` / `GO` / `CREATE FUNCTION` / `GO`.
  쿼리 창에서 끝까지 돌고, 세 객체의 `definition`은 `CREATE …`로 시작한다. 다시 비교하면 같은 객체 3, 남은 차이는 스크립트로 쓸 수 없는 `id`의 자동 생성뿐.
  고치기 전에는 뷰의 `definition`이 주석 네 줄로 시작했고 다시 비교하면 뷰가 `DIFFERENT`였다. 다른 네 DB의 스크립트 글(MariaDB, MySQL, PostgreSQL 둘, Oracle 둘)은 고치기 전과 바이트까지 같다.

### SQL Server IDENTITY 시작값·증가값 (2026-12-11, 앱 변경 #281)

`SQLServerTableColumn.IdentityInfo`의 시작값·증가값은 속성이 아니었고, 새 열은 DB에서 읽을 것이 없어 0, 0이었다. 열 관리자(`IdentityModifier`)는 0 이하를 1로 바꿔 적었다.
그래서 새 표는 원본 `IDENTITY(5,2)`도 `IDENTITY(1,1)`로 만들어졌고, DDL 보기도 `IDENTITY(0,1)`을 `IDENTITY(1,1)`로, `IDENTITY(100,-1)`을 `IDENTITY(100,1)`로 보였다.
비교는 IDENTITY 여부만 봐서 시작값·증가값만 다른 열을 같다고 했다.

- `IdentityInfo`의 `seedValue`·`incrementValue`를 숨은 속성(`@Property(hidden = true, editable = true)`)으로 내놓는다. 속성 창·디자이너 목록은 숨은 속성을 보이지 않으므로 화면은 그대로다.
  새 열은 SQL Server의 기본값(1, 1)에서 시작하고, 저장되지 않은 열은 DB를 읽지 않는다. 카탈로그 값(`sql_variant`)이 NULL이면 기본값을 둔다(SQL Server가 받지 않는 `IDENTITY(0,0)`이 되지 않게).
  관리자는 값을 읽은 그대로 쓴다(0과 음수 증가값도 맞는 값이다).
- `SchemaComparer.AUTO_GENERATION_OPTION_PROPERTIES`(`seedValue`, `incrementValue`): 같은 종류 DB에서 IDENTITY 열이면 값을 괄호에 붙여 비교한다(`true (5, 2)`).
  `PropertyCollector`는 숨은 속성을 찾는 목록에 넣지 않으므로(`PropertySourceAbstract.addProperty`) 열 클래스의 주석에서 바로 찾는다(`findAutoGenerationOption`).
- 새 열(`SchemaScriptGenerator.defineAutoGeneration`): 같은 종류 DB에서 원본의 값을 새 열에 넣어 `CREATE TABLE`에 `IDENTITY(seed,increment)`로 적힌다.
- 이미 있는 열은 SQL Server가 IDENTITY를 바꾸지 못한다. 시작값·증가값만 달라도 전과 같은 주석(`script_auto_generated_not_set`, "대상에서 직접 설정하세요")을 남기고, 다시 비교해도 차이로 남는다.
- 확인(고친 빌드, 원본 `id01` 0/1, `id52` 5/2, `idneg` 100/-1, 대상에 이미 있는 `idb` 1/1과 원본 5/2): 스크립트는 `IDENTITY(0,1)`, `IDENTITY(5,2)`, `IDENTITY(100,-1)`로
  표를 만들고 `idb.id`에 주석 하나. 실행 뒤 `sys.identity_columns`가 원본과 같고, 다시 비교하면 같은 객체 3, `idb`만 `자동 생성: 원본 true (5, 2), 대상 true (1, 1)`.
  고치기 전에는 세 표 모두 `IDENTITY(1,1)`이었고 `idb`를 포함해 같은 객체 4였다.

### 읽을 수 없는 정의 (2026-12-11, 앱 변경 322)

SQL Server는 `WITH ENCRYPTION`으로 만든 뷰·프로시저·함수·트리거의 정의를 주지 않는다(`sys.sql_modules.definition`, `OBJECT_DEFINITION`이 NULL).
VIEW DEFINITION 권한이 없을 때도 같다. 지운 개체는 행이 없다.

- 드라이버(`SQLServerUtils.extractSource`)는 NULL 행을 잇지 않고, 정의가 비면 카탈로그로 까닭을 가린다(2026-12-25, 결함 707,
  `explainMissingDefinition`). 객체 ID로 `sys.all_objects`(DB 트리거는 `sys.triggers`)와 `sys.all_sql_modules`, `HAS_PERMS_BY_NAME(…, 'VIEW DEFINITION')`을 한 번에 읽는다.

  | 카탈로그의 답 | DDL |
  |---|---|
  | 그 ID의 개체가 없음 | 오류 `<개체> not found: it was dropped or created again, or this login has no permission to see it. Refresh the object list.` |
  | 정의가 NULL, VIEW DEFINITION 권한 있음 | `-- <개체>의 원본을 읽을 수 없습니다(암호화되었습니다).` |
  | 정의가 NULL, 권한 없음 | `-- <개체>의 원본을 읽을 수 없습니다(VIEW DEFINITION 권한이 없습니다).` |
  | CLR 모듈, 확장 프로시저 | `-- <개체>에는 Transact-SQL 원본이 없습니다(<종류>).` |
  | 시스템 모듈(`sys.sp_help`, `sys.objects`) | 그 정의(`sys.sql_modules`에는 없고 `sys.all_sql_modules`에 있음) |
  | 카탈로그가 답하지 못함 | 예전 문구 `…(암호화되었거나 VIEW DEFINITION 권한이 없습니다).`(실행 추적의 문구와 같음) |

  서버는 아무 권한이 없는 개체를 카탈로그에서 숨기므로 행이 없다는 것만으로 "지워졌다"고 하지 않는다. 지운 뒤 다시 만든 개체는 ID가 달라 목록을
  새로 고쳐야 찾는다. `OBJECTPROPERTY(…, 'IsEncrypted')`는 세션의 현재 DB만 보아(다른 DB의 개체는 NULL) 쓰지 않는다.
  프로시저·함수·트리거도 뷰처럼 새로 읽기 옵션(`OPTION_REFRESH`)이면 서버에서 다시 읽는다(편집기가 넣은 글은 그대로). 한 번 읽은 뒤 지워진 것도 오류가 된다.
  정의 자리의 주석은 다른 드라이버가 정의 자리에 두는 `-- View definition not available` 같은 주석과 같은 길이다. DDL 보기와 SQL 생성 ▸ DDL은 이 주석을 보여 준다.
  전에는 JDBC의 NULL이 글 `null`로 이어져 DDL 보기에 `null;`, 스크립트에 `null` 문장이 들어갔다.
- 비교(`SchemaComparer.readDefinition`)는 주석뿐인 글을 정의가 없는 것으로 본다(그 객체 DB의 방언으로 주석을 걷어 내고 남는 글이 없으면).
  - 정의 비교: 양쪽 중 하나라도 정의가 없으면 같다고도 다르다고도 하지 않고 "비교하지 않은 객체"로 센다. 전에는 암호화된 두 모듈이 본문이 달라도 `null` = `null`로 같게 나왔다.
  - 스크립트: 문장을 쓰지 않고 `-- <개체>: 원본에 복사할 정의가 없습니다.` 주석을 남긴다(정의가 빈 객체와 같은 주석). 대상의 객체는 지우지 않는다.
    전에는 `null` / `GO`가 들어가 실행이 156 오류("Incorrect syntax near the keyword 'null'")로 멈췄다.
  - 주석뿐인 정의를 돌려주는 다른 드라이버의 객체도 같이 다룬다(전에는 주석이 "정의"로 비교되고 스크립트에 주석만 남은 만들기가 들어갔다).

### 사용자 정의 형식 (2026-12-20, 결함 548)

결함 547에서 찾은 세 가지(`chromite/defect-548-schema-compare-type-names`).

- 비교: 열 형식을 `getFullTypeName`의 글로만 비교했다. SQL Server는 열의 별칭 형식을 스키마 없이(`phone`) 내놓아 `sales.phone` 열과 `dbo.phone` 열이 같다고 나왔다.
  PostgreSQL은 형식 글에 스키마가 있어(`s1.phone`) 스키마를 옮기는 비교(`s1` → `s2`)에서 각 스키마의 같은 도메인·enum이 다르다고 나왔고, 스크립트는 `s2`의 열을 `s1`의 형식으로 바꾸었다.
  - 고침: 같은 종류 DB에서 열의 형식이 스키마에 속하면(`SchemaComparer.getSchemaTypeName`: 형식의 DDL 이름 `getFullyQualifiedName`이 `스키마.이름`인 것)
    `스키마.이름`과 괄호 안을 비교한다. 원본 이름의 스키마는 정의처럼 대상 이름으로 바꾼다(`SchemaNameMapper.remap`). 그래서 `sales` → `sales2` 비교에서 `sales2.phone`을 쓰는 열은 같다.
  - 이름의 따옴표는 보지 않는다(`isSameSchemaType`). 방언이 읽은 형식 이름을 키워드로 더해 따옴표를 붙이면, 같은 형식이 한 연결에서는 `s1."only_src"`,
    다른 연결에서는 `s1.only_src`로 쓰일 수 있다(PostgreSQL은 결함 709에서 고침, 공통 방언은 그대로).
  - 시스템 형식(이름에 스키마가 없는 것)은 전처럼 글만 비교하고, 다른 종류 DB 사이도 그대로다.
  - 항목 글: 형식 글이 같고 스키마만 다르면 스키마가 붙은 이름을 보인다(`형식: 원본 sales.phone, 대상 dbo.phone`). 속성 창과 디자이너의 형식 이름은 바꾸지 않았다.
- 스크립트: 이미 있는 열은 형식을 데이터 원본 전체에서 이름으로 찾았고(`DBUtils.resolveDataType`), 새 열은 형식 글(`setFullTypeName`)을 넣었다. SQL Server 데이터 원본은
  시스템 형식만 알아, 형식을 찾지 못한 새 열은 관리자가 처음 주는 형식(varchar)에 원본의 길이가 붙었다(`dbo.code`(nvarchar(10)) → `varchar(10)`, `sales.amount`(decimal(12,3)) → `varchar(9)`).
  대상에 없는 형식도 그렇게 바뀌어 들어갔다. 이미 있는 열은 "형식을 바꿀 수 없다" 주석이 되었다. PostgreSQL은 대상에 없는 형식에서 스크립트 만들기가 오류로 멈췄다.
  - 고침: 사용자 정의 형식은 스키마를 대상 이름으로 바꾼 `스키마.형식`을 새 열에 넣고, 열이 그 형식을 갖게 되었는지 확인한다. 드라이버마다 찾지 못하면 형식을 그대로 두거나,
    오류를 내거나, 이름으로 형식을 지어내므로 열이 갖게 된 형식을 본다. 이미 있는 열은 대상 테이블에 새 열을 하나 만들어(다른 변경과 함께 되돌린다) 같은 방법으로 형식을 찾고
    그 형식으로 바꾼다(SQL Server의 `dataType` 속성은 형식 객체를 받는다).
  - 찾지 못하면 다른 형식으로 쓰지 않고 그 열을(새 테이블이면 테이블을) 빼고 주석을 남긴다:
    `-- contact.z: type sales.only_src isn't in the target, so the script leaves this column out. Create the type there and compare again.`,
    `-- contact3: type sales.only_src of column z isn't in the target, so the script leaves this table out. …`(`script_type_not_found`, `script_type_not_found_table`).
  - `SQLServerTableColumn.setTypeName`: 스키마가 붙은 이름(따옴표가 있든 없든)은 표의 데이터베이스 형식에서 찾는다. 전에는 데이터 원본(시스템 형식)에서만 찾아 열의 형식이 그대로 남았다.
    데이터 옮기기가 새 테이블의 열에 형식을 넣을 때(`DatabaseTransferUtils`)도 같은 메서드를 쓴다.
- `datetime2(3)`이 `datetime2(0)`으로: SQL Server 방언은 datetime2·time·datetimeoffset의 소수 초 자릿수를 scale로 쓴다(`SQLServerDialectBase.getColumnTypeModifiers`).
  새 열에 형식 글을 넣는 `AbstractAttribute.setFullTypeName`은 괄호 값 하나를 길이·정밀도에만 넣어 새 열의 scale이 0이었다. `SQLServerTableColumn.setFullTypeName`이 이 세 형식의
  괄호 값 하나를 scale로도 받는다. 모델 번들은 바꾸지 않았다(다른 드라이버는 괄호 값 하나를 길이·정밀도로 쓴다). 데이터 옮기기가 SQL Server에 새 테이블을 만들 때도 같은 길이다.
- 확인(SQL Server 2022, PostgreSQL 17, 사설 작업 공간의 앱 사본에서 앱 안 시험 에이전트가 비교·스크립트를 만들고 Schema Compare 화면을 찍음, 고치기 전 빌드와 고친 빌드):
  - SQL Server `sales` → 다른 DB의 `sales`: 고치기 전 `phone`(`sales.phone` ↔ `dbo.phone`) 차이 없음, `ADD c varchar(10)`, 대상에 없는 형식의 `ADD z varchar(5)`, 새 테이블의
    `phone varchar(20)`·`home varchar(8)`·`amt varchar(9)`·`c varchar(10)`, `datetime2(0)`·`time(0)`·`datetimeoffset(0)`. 고친 뒤 `phone` 차이와 `ALTER COLUMN phone sales.phone`,
    `ADD c dbo.code`, `z`와 `contact3`은 주석, 새 테이블은 `sales.phone`·`dbo.phone`·`sales.amount`·`dbo.code`, `datetime2(3)`·`time(4)`·`datetimeoffset(2)`.
  - `sales` → `sales2`: 새 테이블이 `sales2.phone`·`sales2.amount`·`dbo.phone`·`dbo.code`(고치기 전 varchar). `sales2`의 같은 이름 형식을 쓰는 열은 같다.
  - PostgreSQL `s1` → `s2`(같은 DB): 고치기 전 도메인·enum 열이 다르고 새 테이블과 `ALTER … TYPE`이 `s1`의 형식을 썼다. 고친 뒤 같고 새 테이블은 `s2`의 형식.
    다른 DB의 `s1`: 고치기 전 스크립트 만들기 오류(대상에 없는 `s1.only_src`), 고친 뒤 주석.
  - 고친 스크립트를 대상에서 돌림: 실패 0. 카탈로그(`sys.columns`·`sys.types`, `pg_attribute`)의 형식이 원본과 같고 datetime2 scale 3, time 4, datetimeoffset 2.
    다시 비교하면 남는 차이는 대상에 형식이 없는 `z`와 `contact3`뿐이다.
  - 따옴표: 스크립트를 돌린 연결은 형식 글이 `s1."phone"`, 새로 연 연결은 `s1.phone`이었고, 두 연결의 비교에서 이 열들은 같다고 나왔다(고친 빌드).
  - 사용자 정의 형식이 없는 객체(`plain`의 형식 바꾸기, `sys_only` 새 테이블)의 비교와 스크립트는 고치기 전과 바이트까지 같다.

#### 시퀀스·루틴이 쓰는 형식 (2026-12-20, 결함 570)

결함 560·565에서 찾은 것(`chromite/defect-570-schema-compare-type-schema`). SQL Server `s` → `t` 비교의 스크립트에 `CREATE SEQUENCE t.seq_c AS t.only_src`가 들어가
대상에 없는 형식 때문에 243("Type t.only_src is not a defined system type")으로 멈췄다.

- 근본 원인: 결함 548은 열(새 열, 새 테이블, 형식 바꾸기)의 형식만 대상에서 찾았다. 시퀀스·루틴은 원본 정의 글을 스키마 이름만 바꿔 그대로 썼으므로
  (`createFromDefinition`, `replaceDefinition`) 정의가 가리키는 형식이 대상에 있는지 보지 않았다.
- 스키마 바꾸기 규칙은 맞다: 바뀌는 것은 원본 스키마(와 원본 DB) 이름뿐이고, 다른 스키마의 형식은 이름 그대로다. 고치기 전 빌드에서도 `dbo.d_id`를 쓰는
  시퀀스·열·매개변수는 `dbo.d_id`, PostgreSQL의 `shared.sdom`은 `shared.sdom`으로 쓰였다. 실패는 원본 스키마의 형식이 대상 스키마에 없을 때(`s.only_src` →
  `t.only_src`)와 다른 스키마의 형식이 대상 DB에 없을 때(다른 DB의 `dbo.d_only`)였다.
- 고침: 정의를 쓰기 전에 모델이 아는 형식을 모은다(`SchemaComparer.getDefinitionTypeNames`). 시퀀스는 드라이버의 형식 속성(`dataType`, 정의의 `AS <형식>`과
  같은 글이며 스키마가 붙은 것만), 루틴은 매개변수 형식(SQL Server는 테이블 형식 매개변수와 함수의 반환 값도 매개변수다)과 반환 형식(`DBSProcedure.getReturnType`,
  PostgreSQL)이다. 정의 글과 같은 바꾸기(`SchemaNameMapper.remap`)를 거친 이름을, 대상에 새로 만든 테이블 하나의 새 열에 넣어 대상에서 찾는다(열과 같은 방법,
  다른 변경과 함께 되돌린다). 없으면 그 객체를 쓰지 않고 주석을 남긴다:
  `-- seq_c: type t.only_src isn't in the target, so the script leaves this object out. Create the type there and compare again.`(`script_type_not_found_object`).
  바꾸는 루틴(다름)은 대상의 것을 지우지 않는다. 전에는 `DROP PROCEDURE t.p_c`가 먼저 돌고 새 정의는 만들지 못해 대상의 프로시저가 없어졌다.
  드라이버가 대상에 테이블·열을 만들 수 없으면 찾지 못하므로 전처럼 정의를 쓴다.
- 짝짓기: PostgreSQL 루틴의 이름에는 인자 형식이 스키마까지 붙는다(`f_a(s1.dom)`). 스크립트가 `s2`에 만든 `f_a(s2.dom)`이 다시 비교하면 원본과 짝이 되지 않아
  "원본에만"·"대상에만"으로 남았다. 원본 루틴의 이름은 정의처럼 원본 스키마를 대상 이름으로 바꿔 짝짓고(`SchemaComparer.getMatchKey`), 남은 것은 대상 방언의
  따옴표를 뺀 이름으로 다시 짝짓는다. PostgreSQL 연결은 형식을 읽은 뒤 그 이름에 따옴표를 붙이므로(`s2."dom"`) 두 연결의 이름이 따옴표만 다를 수 있다.
- 확인(SQL Server 2022, PostgreSQL 17, 사설 작업 공간의 앱 사본, 앱 안 시험 에이전트가 비교·스크립트를 만들고 Generate Script로 연 쿼리 창의 Execute로 실행,
  카탈로그는 컨테이너 안의 별도 세션으로 읽음):
  - SQL Server 원본 `s`: 시퀀스·새 테이블·더할 열·프로시저 매개변수가 (a) `s`의 형식(`s.big_id`, 대상에 `t.big_id`가 있음), (b) `dbo`의 형식(`dbo.d_id`는 두 DB에,
    `dbo.d_only`는 원본 DB에만), (c) 대상에 없는 형식(`s.only_src`, 테이블 형식 `s.tt_only`)을 쓴다. 함수 `f_c`는 `s.only_src`를 돌려주고, 대상의 `p_c`는 원본과 다르다.
  - 고치기 전, 같은 DB `s` → `t`: 스크립트가 `DROP PROCEDURE t.p_c`를 돌린 뒤 `CREATE SEQUENCE t.seq_c AS t.only_src`에서 243으로 멈춤(`t.p_c`가 없어짐).
    스크립트에는 `CREATE PROCEDURE t.p_c @z t.only_src`, `t.p_tt_only @t t.tt_only`, `t.f_c … RETURNS t.only_src`도 있었다.
    PostgreSQL `s1` → `s2` 스크립트에는 `s2.f_c(p s2.only_src)`·`s2.f_r(…) RETURNS s2.only_src`, 다른 DB로는 `s2.f_b(p shared.sdom)`이 있었다(대상에 없는 형식).
  - 고친 뒤, 같은 DB: `seq_c`·`p_c`·`p_tt_only`·`f_c`는 주석, `seq_a AS t.big_id`, `seq_b AS dbo.d_id`, `p_tt @t t.tt`. 실행 실패 0, `t.p_c`는 그대로.
    다시 비교하면 남는 것은 뺀 것뿐이다(`seq_c`, `tab_c`, `shared_t.c`, `p_c`, `p_tt_only`, `f_c`). 대상에 `t.only_src`·`t.tt_only`를 만들고 다시 비교하면
    스크립트에 `seq_c`·`tab_c`·`p_c`·`p_tt_only`·`f_c`가 들어간다.
  - 고친 뒤, 다른 DB `chr_570.s` → `chr_570b.t`: 위에 더해 `dbo.d_only`를 쓰는 `seq_b2`·`tab_b2`·`shared_t.b2`·`f_b2`도 주석. 실행 실패 0, 다시 비교하면 뺀 것뿐이다.
  - PostgreSQL `s1` → `s2`(같은 DB)와 다른 DB의 `s2`: `f_c`·`f_r`(다른 DB는 `shared.sdom`의 `f_b`도)는 주석, 실행 실패 0, 다시 비교하면 뺀 것뿐이다
    (`f_a`는 짝이 되어 같다).

### 시퀀스 옵션 (2026-12-20, 결함 559)

결함 557에서 찾은 것. 같은 종류 DB의 시퀀스 비교가 증가값·최솟값·최댓값(`DBSSequence`)만 보아, 캐시·순환·순서와 Oracle `KEEP`·`SCALE`·`EXTEND`·`SESSION`만 다른 시퀀스가
"같은 객체"로 나왔고 스크립트(표준 `ALTER SEQUENCE … INCREMENT BY/MINVALUE/MAXVALUE`)도 그 옵션을 그대로 두었다.

- 근본 원인: `SchemaComparer.compareSequence`가 `DBSSequence`의 세 값만 비교했다. 시퀀스의 다른 옵션에는 공통 인터페이스가 없고 드라이버 속성(`@Property`)에만 있다.
  스크립트의 `alterSequence`도 같은 세 값의 절만 썼다.
- 비교: 증가값·최솟값·최댓값은 전처럼 값과 함께 보인다. 그 밖의 옵션은 드라이버가 저장된 시퀀스에서 바꿀 수 있게 한 속성(`updatable`, Properties 화면에서 바꿀 수 있는 것)을
  원본·대상에서 읽어 비교하고(`SchemaComparer.getChangedSequenceOptions`), 하나라도 다르면 "정의가 다름"을 더한다. 아래 DDL 비교가 어느 절인지 보인다.
  - 빼는 속성: 이름, 주석, 숨은 속성(MariaDB의 정의 글), 현재 값과 시작값(`lastValue`·`startValue`). 현재 값·시작값은 데이터이고, Oracle DDL의 `START WITH`는 `LAST_NUMBER`이며,
    바꾸면 시퀀스가 다시 시작한다(PostgreSQL 관리자는 `RESTART`, SQL Server는 `RESTART WITH`를 쓴다). 양쪽 모두에서 보이지 않는 속성(Oracle `SCALE` 없는 `EXTEND`,
    서버에 없는 Oracle 플래그)도 뺀다.
  - 정의 글을 비교하지 않은 이유: 글에는 현재 값이 들어가고(Oracle), 스크립트는 바뀐 절만 다시 써야 하는데(Oracle ORA-04007) 글에서 절을 골라내려면 DB마다 문법을 풀어야 한다.
    속성은 드라이버가 이미 갖고 있고, 그 관리자가 바뀐 절만 쓰는 `ALTER SEQUENCE`를 만든다. 열의 IDENTITY 시작값·증가값도 같은 방법(드라이버 속성)으로 비교한다.
- 스크립트: 대상 시퀀스에 다른 옵션을 `PropertySourceEditable`로 넣어 대상 드라이버의 관리자가 `ALTER SEQUENCE`를 만든다(열 바꾸기, Properties 화면과 같은 길, 모델은 되돌린다).
  Oracle `ALTER SEQUENCE CHR_559_B.S_SCALE SCALE EXTEND`, PostgreSQL `ALTER SEQUENCE tgt.s_cache CACHE 10`, SQL Server `ALTER SEQUENCE tgt.s_nocache NO CACHE`,
  MariaDB `ALTER SEQUENCE chr_559_b.s_cycle CYCLE`. 현재 값·시작값은 넣지 않으므로 `RESTART`가 나오지 않는다. 관리자가 바꾸지 못하는 드라이버는 세 값만 표준 절로 쓰고
  다른 옵션은 `script_cannot_change_sequence` 주석을 남긴다. 전에는 원본 값이 null이면 절 없는 `ALTER SEQUENCE …`가 나왔지만, 이제 절이 없으면 문장을 쓰지 않는다.
- 화면 글은 그대로다(`정의가 다름`, `증가값: 원본 2, 대상 1`). 새 화면 요소는 없다. UI 번들은 바꾸지 않았다.
- 확인(사설 작업 공간의 앱 사본, 앱 안 시험 에이전트가 비교·스크립트를 만들고 Schema Compare 화면을 찍음, 스크립트는 같은 앱의 연결에서 실행, 상태는 컨테이너 안의 별도 세션으로 읽음):

| DB | 원본·대상(옵션 하나씩만 다름, 대상은 값을 7까지 씀) | 고치기 전 | 고친 뒤 | 스크립트 실행 뒤 다시 비교 | 대상의 다음 값 |
|---|---|---|---|---|---|
| Oracle 23.26 | 캐시 50/20, NOCACHE, CYCLE, ORDER, KEEP, SCALE EXTEND/NOSCALE, SCALE NOEXTEND/SCALE EXTEND, SESSION/GLOBAL, 증가값 2/1, 같음, 시작값만 다름 | 증가값만 다름, 같은 객체 10 | 9개 다름(옵션 8개 "정의가 다름"), 같음 2(같은 것, 시작값만 다른 것). 스크립트는 바뀐 절만 9문장 | 차이 없음, 같은 객체 11 | 8(증가값 2는 9), `SCALE`은 접두사 뒤 …8 |
| PostgreSQL 17 | 캐시 10/1, CYCLE, 증가값, 최댓값, 같음, 시작값만 다름 | 증가값·최댓값만 다름 | 4개 다름, 같음 2 | 차이 없음, 같은 객체 6 | 8(증가값 2는 9), `last_value` 7 그대로 |
| SQL Server 2022 | 캐시 50/10, NO CACHE, CYCLE, 증가값, 같음, 시작값만 다름 | 증가값만 다름 | 4개 다름, 같음 2 | 차이 없음, 같은 객체 6 | 8(증가값 2는 9), `current_value` 7 그대로 |
| MariaDB 11 | 캐시 50/1000, CYCLE, 증가값, 같음, 시작값만 다름 | (확인하지 않음, 코드로는 증가값만) | 3개 다름, 같음 2 | 차이 없음, 같은 객체 5 | 아래 참고 |

  - 반대 방향 Oracle `NOSCALE`(대상 `SCALE EXTEND`)은 `ALTER SEQUENCE … NOSCALE`, 원본에만 있는 시퀀스는 전처럼 원본 정의로 `CREATE`(Oracle은 `KEEP NOSCALE GLOBAL`까지),
    대상에만 있는 시퀀스는 `DROP`. 스크립트를 만든 뒤 대상 시퀀스의 모델 값은 그대로다(`SCALE`·`EXTEND` 참).
  - MariaDB는 `ALTER SEQUENCE`가 캐시해 둔 값을 버리고 다음 값이 `next_not_cached_value`(1001)가 된다. 그래서 `CACHE 1000`·`MAXVALUE 1000`이던 시퀀스에 `CYCLE`을 넣으면 다음 값이
    최솟값(1)으로 돈다. 스크립트에는 `RESTART`가 없고, Properties 화면에서 같은 옵션을 바꿀 때와 같은 문장이다.
  - SQL Server 시퀀스의 아래 DDL 칸은 이 확인 때 "(not in this schema)"였다. 결함 560·569부터 전용·일반 SQL Server 모델의 시퀀스가 `DBPScriptObject`라 그 `CREATE SEQUENCE`가 보인다([mssql-schema-ddl.md](mssql-schema-ddl.md) "시퀀스·시노님의 DDL"). Oracle DDL은 한 줄이라
    바뀐 절을 보려면 가로로 움직여야 한다.

### 시퀀스 형식 (2026-12-20, 결함 573)

결함 561·570에서 찾은 것. 같은 종류 DB의 시퀀스 비교가 값의 형식(`AS <형식>`)을 보지 않아, 형식만 다른 두 시퀀스가 "같은 객체"로 나왔다.

- 근본 원인: 결함 559는 드라이버가 저장된 시퀀스에서 바꿀 수 있게 한 속성만 비교한다(`getChangedSequenceOptions`, `isEditable`). 형식 속성(`dataType`)은
  PostgreSQL·SQL Server에서 읽기 전용이라 빠졌다. SQL Server는 `ALTER SEQUENCE`로 형식을 바꿀 수 없고, PostgreSQL 10+는 `ALTER SEQUENCE … AS <형식>`으로 바꿀 수 있지만
  관리자(`PostgreSequenceManager`)는 그 절을 쓰지 않는다.
  - 같은 원인의 다른 결과(PostgreSQL): 형식이 다르면 형식의 기본 최솟값·최댓값도 달라 그 차이만 보였고, 스크립트의 `ALTER SEQUENCE s2.seq_def_big MAXVALUE 9223372036854775807`이
    대상의 smallint 범위를 넘어 실패해 스크립트가 멈췄다("MAXVALUE … is out of range for sequence data type smallint").
- 비교(`SchemaComparer.compareSequence`): 드라이버의 형식 속성(`SEQUENCE_TYPE_PROPERTIES`, 결함 570과 같은 속성)을 양쪽에서 읽어, 원본 형식의 스키마를 정의처럼 대상 이름으로 바꾼 뒤
  공백·대소문자 없이, 스키마에 속한 형식은 따옴표 없이(`isSameSchemaType`) 비교한다. 다르면 "형식" 차이를 값과 함께 더한다(`형식: 원본 s.big_id, 대상 int`).
  `s` → `t` 비교에서 `s.big_id`와 `t.big_id`는 같고, `dbo.d_id` 같은 다른 스키마의 형식은 이름 그대로 비교한다. 한쪽이라도 형식을 알려 주지 않으면(PostgreSQL 10 미만) 비교하지 않는다.
  형식을 바꿀 수 있게 한 드라이버가 있어도 그 속성은 "정의가 다름"이 아니라 "형식"으로만 알린다.
- 스크립트(`SchemaScriptGenerator.alterSequence`): 드라이버의 관리자가 형식을 바꿀 수 있으면 다른 옵션처럼 관리자가 쓴다(지금 그런 드라이버는 없다). 아니면
  - PostgreSQL(대상 방언 `postgresql`, 형식을 읽는 10 이상): `ALTER SEQUENCE s2.seq_def_big AS bigint MINVALUE 1 MAXVALUE 9223372036854775807`. 원본의 최솟값·최댓값을 같은 문장에 쓴다.
    서버는 대상의 한계가 옛 형식의 기본값일 때만 새 형식의 기본값으로 바꾸고 아니면 그대로 두며, 새 형식에 들어가지 않는 한계는 거부한다(대상 bigint `MAXVALUE 5000000000`에
    `AS integer`만 쓰면 실패). 같은 문장에 쓴 최솟값·최댓값은 관리자의 `ALTER SEQUENCE`에서 다시 쓰지 않는다. 이 문장은 관리자의 다른 옵션 문장보다 앞에 온다.
    현재 값은 그대로다(서버에서 확인: `last_value` 7, 다음 값 8). 시작값·현재 값은 넣지 않으므로 `RESTART`가 없다.
  - 그 밖의 DB(SQL Server 등): 주석만 남긴다(`script_cannot_change_sequence_type`):
    `-- chr_573.t.seq_only_type: the type can't be changed in place here (source int, target bigint). Dropping and creating the sequence would restart it, so the script leaves the type. Change it by hand if needed.`
    다른 옵션은 전처럼 관리자가 바꾼다.
- DROP + CREATE를 쓰지 않은 이유: SQL Server에서 형식을 맞추는 유일한 길은 원본 정의로 시퀀스를 지우고 다시 만드는 것인데, 그러면 시퀀스가 시작값에서 다시 시작해
  이미 나간 값이 다시 나온다(키 충돌). 결함 559가 현재 값·시작값을 비교하지도 쓰지도 않는 것과 같은 이유로, 형식 차이는 보이고 바꾸기는 사용자에게 맡긴다.
  PostgreSQL에 문장을 직접 쓴 이유: 범위가 cmp.simple 번들이고, `AS`는 SQL 표준이 아닌 PostgreSQL 확장이라 다른 DB에 같은 문장을 쓸 수 없다.
  관리자가 형식을 쓰게 바꾸는 것(`ext.postgresql`)은 Properties 화면에서도 형식을 바꿀 수 있게 하는 새 기능이라 하지 않았다.
- PostgreSQL 시퀀스의 형식은 smallint·integer·bigint뿐이다(도메인으로 만들면 "sequence type must be smallint, integer, or bigint"). 그래서 별칭 형식은 SQL Server에서만 확인했다.
- 확인(SQL Server 2022, PostgreSQL 17, 사설 작업 공간의 앱 사본, 앱 안 시험 에이전트가 비교·스크립트를 만들고 Schema Compare 화면을 찍음, Generate Script로 연 쿼리 창의 Execute로 실행,
  카탈로그는 컨테이너 안의 별도 세션으로 읽음, 대상 시퀀스는 값을 7까지 씀):

| DB | 원본·대상 | 고치기 전 | 고친 뒤 | 스크립트 실행 뒤 다시 비교 | 대상의 현재 값 |
|---|---|---|---|---|---|
| SQL Server 2022 (`s` → `t`) | 형식만 다름(int/bigint, `s.big_id`/int, `s.big_id`/`t.int_id`, `dbo.d_id`/bigint), 형식+기본 한계, 형식+옵션, 같음(int, `s.big_id`/`t.big_id`) | 형식만 다른 4개가 같은 객체(같은 객체 6), 차이 2 | 차이 6(모두 "형식" 차이가 있음), 같은 객체 2. 스크립트는 형식 주석 6개와 한계·옵션 `ALTER` 2개, 실행 실패 0 | "형식" 차이 6개만 남음 | 7 그대로(다음 값 8, 증가값 2는 9) |
| PostgreSQL 17 (`s1` → `s2`) | 형식만 다름(integer/bigint), 기본 한계(integer/bigint, bigint/smallint), 내림차순, 대상 한계가 원본 형식 밖(bigint `MAXVALUE 5000000000`), 형식+옵션, 같음 | 형식만 다른 것이 같은 객체, 나머지는 한계 차이만. 스크립트가 `MAXVALUE 9223372036854775807`(smallint)에서 실패 | 차이 6(형식과 한계), 같은 객체 1. `AS … MINVALUE … MAXVALUE …` 6문장과 옵션 1문장, 실행 실패 0 | 차이 없음, 같은 객체 7 | 7 그대로(다음 값 8, 내림차순 -8) |

  - 연결을 끊고 다시 연결한 뒤 비교해도 같다.
  - PostgreSQL에서 대상의 현재 값이 원본 형식·한계 밖이면(bigint 시퀀스가 30억까지 썼는데 원본이 integer) 서버가 `AS integer … MAXVALUE 2147483647`을 거부한다
    ("RESTART value … cannot be greater than MAXVALUE"). 스크립트는 값을 바꾸지 않으므로 그 문장은 실패한다(아래 "알려진 한계").

### 인덱스된 뷰 (2026-12-20, 결함 599)

SQL Server의 인덱스된 뷰(`WITH SCHEMABINDING` 뷰와 그 고유 클러스터형·비클러스터형 인덱스)를 바꾸거나 새로 만드는 스크립트는 뷰 다음에 원본 뷰의
인덱스를 인덱스마다 한 배치로 쓴다. 뷰를 바꾸거나(`ALTER VIEW`, 아래 "뷰 바꾸기") 지우면(`DROP VIEW`) 서버가 그 인덱스도 지우기 때문이다.

```
ALTER VIEW dbo.v_totals WITH SCHEMABINDING AS …;
GO
CREATE UNIQUE CLUSTERED INDEX ucx_totals ON dbo.v_totals (  [customer] ASC  , [region] ASC  )  WITH ( … ) ON [PRIMARY];
GO
CREATE NONCLUSTERED INDEX ix_totals_total ON dbo.v_totals (  [total] DESC  )  WITH ( … ) ON [PRIMARY];
GO
```

- **글은 뷰의 DDL 원본이다.** 뷰 DDL 탭의 글과 같다([mssql-schema-ddl.md](mssql-schema-ddl.md) "인덱스된 뷰"): 클러스터형 인덱스가 먼저이고,
  인덱스 글은 인덱스 DDL(포함 열·파일 그룹·옵션)이다. 원본 스키마 이름은 다른 정의처럼 대상 이름으로 바뀐다(`ON s1.v_items` → `ON s2.v_items`).
  그 뷰를 `WITH (NOEXPAND)`로 읽는 대상의 뷰는 스크립트를 돌린 뒤에도 읽힌다.
- **DB마다의 코드 없이 드라이버가 알린다.** `cmp.simple`은 드라이버 번들을 모른다. 뷰가 `DBPScriptObjectExt2.supportsObjectDefinitionOption(OPTION_SKIP_INDEXES)`로
  "DDL 원본이 뒤에 인덱스를 쓴다(이 옵션이 뺀다)"고 알리면(`SQLServerView`), 스크립트(`SchemaScriptGenerator.readScriptDefinition`)가 그 뷰를 DDL 원본
  (`OPTION_DDL_SOURCE`)으로 만든다. 그렇게 알리는 다른 드라이버의 뷰는 없어서 다른 DB의 스크립트 글은 바이트 단위로 같다. PostgreSQL 구체화된 뷰는 정의 글에
  이미 인덱스가 들어 있다(`-- View indexes:`).
- **정의 비교는 그대로다.** 뷰의 정의 비교와 아래 DDL 나란히 보기는 전처럼 뷰의 정의(옵션 없음)만 본다.
  - 정의가 같은 뷰는 2026-12-20(작업 606)부터 인덱스를 따로 비교하고 고른 인덱스만 바꾼다(아래 "뷰의 인덱스").
  - 정의가 다른 뷰를 고르면 대상의 뷰는 원본의 인덱스를 갖게 된다. 대상에만 있던 인덱스는 뷰와 함께 지워지고 다시 만들어지지 않는다.
- **설명.** 2026-12-20(작업 607)부터 설명(`MS_Description`)을 비교한다(아래 "설명"). `ALTER VIEW`로 바꾼 대상 뷰에는 뷰와 이름이 남은 열의 설명이 남고,
  뷰의 설명이 다르면 스크립트가 대상 관리자의 문장으로 따로 바꾼다. 다시 만들어진 인덱스에는 설명이 없다(SQL Server 인덱스의 설명은 스크립트가 바꾸지 못해
  다시 비교하면 차이로 나온다). 설명은 원본 글에서 옮기지 않는다. SQL Server의 설명 문장은 스키마 이름을 문자열(`'schema', N's1'`)로 받아 스키마 이름 바꾸기가
  닿지 않는다(다른 스키마로 옮기면 원본 개체에 설명을 다는 문장이 된다).
- 확인(SQL Server 2022, PostgreSQL 17, 사설 작업 공간의 앱 사본, 앱 안 시험 에이전트가 비교하고 Generate Script로 연 쿼리 창의 Execute로 실행, 카탈로그는
  컨테이너 안의 별도 세션으로 읽음). `chr_599a.dbo` → `chr_599b.dbo`(연결 기본 DB `master`): 본문이 바뀐 인덱스된 뷰(양쪽에 같은 인덱스 둘·설명),
  그 뷰를 `NOEXPAND`로 읽는 뷰, 원본에만 인덱스가 있는 같은 뷰와 바뀐 뷰, 대상에만 인덱스가 있는 바뀐 뷰, 원본에만 있는 인덱스된 뷰(포함 열),
  인덱스 없는 바뀐 뷰. `chr_599a.s1` → `chr_599a.s2`: 바뀐 인덱스된 뷰.

| 항목 | 고치기 전 | 고친 뒤 |
|---|---|---|
| 스크립트 | 뷰만 다시 만듦 | 원본에 인덱스가 있는 뷰 셋(`dbo`)과 하나(`s2`) 뒤에 인덱스 배치. 인덱스 없는 뷰의 글과 PostgreSQL(`s1` → `s2`, 뷰·구체화된 뷰) 글은 바이트 단위로 같음 |
| 실행 뒤 대상의 뷰 인덱스(`sys.indexes`) | 0개(`chr_599b`), `s2.v_items`도 0개 | 원본과 같음(`v_totals` 2, `v_new` 2, `v_srcidx` 1, `s2.v_items` 2), `v_tgtidx`는 원본처럼 0 |
| `NOEXPAND`로 읽는 뷰 | 8171로 실패 | 읽힘 |
| 다시 비교 | 차이 없음(인덱스를 비교하지 않음) | 차이 없음 |

  실행 실패 0. 연결을 끊고 다시 연결한 뒤의 스크립트 글도 같다. 원본에만 인덱스가 있고 정의가 같은 뷰(`v_same`)는 전후 모두 차이로 나오지 않는다.

### 뷰 바꾸기 (2026-12-20, 결함 601)

정의가 다른 뷰는 그 자리에서 바꾼다. 뷰를 지우면(`DROP VIEW`) 대상이 그 뷰에 둔 것(권한, 트리거, 설명·주석, 규칙)이 함께 지워지고 스키마 비교는 그것을
다시 만들지 않는다. PostgreSQL에서는 그 뷰를 읽는 다른 뷰가 있으면 `DROP VIEW`가 실패한다(2BP01).

```
ALTER VIEW dbo.v_trig AS SELECT id, a, b FROM dbo.t;          -- SQL Server
CREATE OR REPLACE VIEW s2.v_base AS SELECT id, a, b FROM s2.t; -- PostgreSQL
```

- **드라이버가 글을 준다.** 뷰가 `supportsObjectDefinitionOption(OPTION_OBJECT_ALTER)`로 알리면 스크립트가 그 옵션으로 읽은 정의를 바꾸기 글로 쓴다
  (`SchemaScriptGenerator.replaceViewInPlace`). `cmp.simple`에 DB 이름 분기는 없다.
  - SQL Server(`SQLServerView`): 서버의 `CREATE VIEW`를 수정(Modify)과 같은 `changeCreateToAlterDDL`로 바꾼 글. 네이티브 드라이버는 `ALTER VIEW`, 그 밖의
    드라이버는 서버 16 이상에서 `CREATE OR ALTER VIEW`. `ALTER VIEW`는 트리거·권한·뷰와 남은 열의 설명을 두고 인덱스를 지운다. 그래서 인덱스된 뷰는 DDL 원본으로
    읽어 원본의 인덱스 배치가 뒤에 온다(위 "인덱스된 뷰").
  - PostgreSQL(`PostgreView`): `CREATE OR REPLACE VIEW` 글에서 트리거를 뺀 것(`OPTION_DDL_SKIP_ATTACHED_OBJECTS`). 권한, 주석, 규칙, 트리거, 그 뷰를 읽는 뷰가
    그대로 남는다. 트리거는 원본과 대상의 트리거 글(`OPTION_DDL_ONLY_ATTACHED_OBJECTS`, 스키마 이름 바꾸고 한정자 걷어 낸 뒤)이 다를 때만 대상의 뷰 트리거를
    지우고 원본의 트리거를 뷰 다음에 만든다. 서버가 `CREATE OR REPLACE`가 아닌 글을 주는 뷰(Redshift late-binding, RisingWave)는 빈 글이라 지우고 다시 만든다.
  - Oracle(`OracleView`): 뷰의 DDL 글 그대로(`DBMS_METADATA`의 `CREATE OR REPLACE FORCE … VIEW`, 뒤에 뷰의 트리거, DDL 형식이 FULL이면 권한, COMPACT가
    아니면 뷰·열 주석). Oracle의 `CREATE OR REPLACE VIEW`는 권한과 그 뷰를 읽는 뷰를 그대로 두지만(읽는 뷰는 VALID로 남음), 뷰의 `INSTEAD OF` 트리거와 뷰·열
    주석을 지운다(Oracle 23.26에서 확인). 그래서 원본의 트리거와 주석은 글 안에서 한 번씩 다시 만들어지고, 대상의 트리거·주석이 따로 남아 겹치는 일은 없다.
    Oracle은 열 이름·개수·형식이 바뀌어도 그 자리에서 바꾸므로 `isViewReplaceKeepingColumns()`는 기본(거짓) 그대로다(열 이름을 바꾸고 열을 더한 뷰로 확인).
    편집기가 넣은 글처럼 `CREATE OR REPLACE`로 시작하지 않는 글은 빈 글이라 지우고 다시 만든다.
  - Oracle 뷰의 트리거: 스키마 전체의 테이블 트리거 읽기(Table triggers 폴더, 스키마 비교가 객체를 모을 때)는 테이블의 트리거만 읽고 모든 테이블·뷰에
    목록을 주었다. 그 뒤 뷰의 트리거 목록이 비어 뷰의 DDL에 `INSTEAD OF` 트리거가 없었고, 비교는 트리거만 다른 뷰를 같다고 보았으며, 지우고 다시 만든 대상 뷰는
    트리거를 알리지 않고 잃었다. 이제 그 읽기가 뷰의 트리거도 읽는다(`OracleSchema.TableTriggerCache`). Table triggers 폴더는 전처럼 테이블의 트리거만 보인다.
- **열이 맞지 않으면 지우고 다시 만들고 알린다.** PostgreSQL `CREATE OR REPLACE VIEW`는 열 이름·형식·순서가 같고 뒤에 열을 더할 때만 된다
  (`SQLDialect.isViewReplaceKeepingColumns()`, `PostgreDialect`만 참). 대상 뷰의 열마다 원본의 같은 자리 열과 이름, 형식(스키마 이름 바꾼 뒤 정규화), 사용자 정의
  형식이면 그 스키마까지 같아야 한다. 아니면 전처럼 `DROP VIEW` + `CREATE`를 쓰고 `DROP` 앞에 주석을 둔다: 대상이 그 뷰에 둔 것은 사라지고, 그 뷰를 읽는 뷰가
  있으면 `DROP`이 실패할 수 있다. `CASCADE`는 붙이지 않는다(그 뷰를 읽는 뷰를 말없이 지운다). 그런 뷰가 있으면 스크립트는 `DROP`에서 2BP01로 멈추고 사용자가 고른다.
- **스크립트가 뷰가 읽는 테이블을 바꾸면 지우고 다시 만들고 알린다.** 남아 있는 뷰는 그 테이블의 바꾸기를 막는다: PostgreSQL은 뷰가 읽는 열의
  `ALTER COLUMN … TYPE`·`DROP COLUMN`, SQL Server는 `WITH SCHEMABINDING` 뷰가 읽는 열의 `ALTER COLUMN`·`DROP COLUMN`(5074). 그래서 스크립트가 지우는 테이블, 열을
  지우거나 형식·NULL 허용을 바꾸는 테이블, 기본 키를 바꾸는 테이블의 이름이 대상 뷰의 정의에 낱말로 나오면(대소문자 무시) 그 뷰는 전처럼 먼저 지우고 테이블
  다음에 만든다. `DROP` 앞 주석이 그 테이블을 적는다. 글로 찾으므로 그 테이블을 읽지 않는 뷰도(이름이 주석·문자열에 있거나 다른 스키마의 같은 이름) 지우고
  다시 만들 수 있고, `SCHEMABINDING` 없는 SQL Server 뷰도 그렇게 한다.
  Oracle은 예외다(`SQLDialect.isTableChangeUnderViewAllowed()`, `OracleSQLDialect`와 `MySQLDialect`가 참): 뷰가 있어도 그 테이블을 지우거나 열을 지우거나 형식을 바꿀 수 있고,
  뷰는 INVALID가 되며 테이블 변경 뒤에 오는 `CREATE OR REPLACE VIEW`가 다시 VALID로 만든다(23.26에서 확인). MySQL·MariaDB도 그렇다. 그래서 Oracle 뷰는 테이블 때문에 지우지 않고
  주석도 쓰지 않으며, 대상에만 있던 권한이 남는다. `OracleSQLDialect`를 물려받는 YashanDB 방언도 참이다(YashanDB 서버에서는 확인하지 않음).
  - MySQL·MariaDB(`MySQLView`, 작업 1452): 뷰의 DDL 글 그대로(`CREATE OR REPLACE`). 이 글에는 정의자가 있어 접속한 계정에 그 권한이 없으면 서버가 거절하는데,
    먼저 지우면 대상의 뷰가 사라진다. 열이 달라져도 그 자리에서 바뀌고, 뷰가 읽는 테이블을 바꾸거나 지울 수 있어(`MySQLDialect.isTableChangeUnderViewAllowed()`가
    참, MariaDB 11.8과 MySQL 8.4에서 확인) 테이블 때문에 지우지도 않는다.
- **다른 DB.** jTDS·일반 드라이버의 SQL Server 뷰(`SQLServerGenericView`)는 이 옵션을 알리지 않아 지우고 다시 만든다(아래 "알려진 한계").
- 확인(SQL Server 2022, PostgreSQL 17, MariaDB 11.8, 사설 작업 공간의 앱 사본, 앱 안 시험 에이전트가 비교하고 Generate Script로 연 쿼리 창의 Execute로 실행,
  카탈로그는 컨테이너 안의 별도 세션으로 읽음). SQL Server `chr_601a.dbo` → `chr_601b.dbo`: INSTEAD OF 트리거·`GRANT SELECT`·설명이 있는 바뀐 뷰, 인덱스 둘과
  `GRANT`가 있는 바뀐 인덱스된 뷰, 열 형식이 바뀌는 테이블을 읽는 `SCHEMABINDING` 뷰. PostgreSQL `chr_601`의 `s1` → `s2`: 끝에 열이 더해지고 다른 뷰가 읽으며
  `GRANT`·`COMMENT`·규칙·같은 INSTEAD OF 트리거가 있는 뷰, 트리거가 다른 뷰, 열 이름이 바뀌는 뷰, 열 형식이 바뀌는 테이블을 읽는 뷰. `s3` → `s4`: 다른 뷰가 읽고
  열 이름이 바뀌는 뷰. MariaDB `chr_601a` → `chr_601b`: 바뀐 뷰.

| 항목 | 고치기 전 | 고친 뒤 |
|---|---|---|
| SQL Server 스크립트 | 뷰 셋 모두 `DROP VIEW` + `CREATE VIEW` | 트리거 뷰·인덱스된 뷰는 `ALTER VIEW`(인덱스된 뷰 뒤에 인덱스 배치 둘), `SCHEMABINDING` 뷰는 테이블 주석과 `DROP` + `CREATE` |
| SQL Server 실행 뒤(`chr_601b`) | 트리거 0, 권한 0, 설명 0, 인덱스 2 | 트리거 1, 권한 2(트리거 뷰·인덱스된 뷰), 설명 1, 인덱스 2. 주석을 단 `SCHEMABINDING` 뷰의 권한은 사라짐 |
| PostgreSQL 스크립트(`s2`) | 뷰 넷 모두 `DROP VIEW`, 같은 트리거도 다시 만듦 | 열이 맞는 뷰는 `CREATE OR REPLACE`만, 트리거가 다른 뷰는 `DROP TRIGGER tr_old` + 원본 트리거, 열이 바뀌는 뷰와 테이블을 읽는 뷰는 주석과 `DROP` + `CREATE` |
| PostgreSQL 실행 | 첫 `DROP VIEW`에서 2BP01로 멈춤(읽는 뷰). 읽는 뷰를 뺀 같은 시험에서는 돌지만 `s2`의 `GRANT`·`COMMENT`·규칙이 모두 사라짐 | 실패 0. `GRANT`·`COMMENT`·규칙·트리거·읽는 뷰가 남음, 주석을 단 두 뷰의 `GRANT`만 사라짐 |
| PostgreSQL `s3` → `s4` | `DROP VIEW`가 2BP01로 실패(알림 없음) | 같은 실패, 그 앞에 주석. `CASCADE` 없음, 읽는 뷰 남음 |
| 다시 비교 | — | SQL Server·PostgreSQL `s2` 차이 없음, `s4`는 뷰 다름(돌지 않았음) |
| MariaDB 스크립트 | `DROP VIEW` + `CREATE OR REPLACE` | 바이트 단위로 같음 |

  연결을 끊고 다시 연결한 뒤의 스크립트 글도 같다. 한국어 화면에서는 주석이 한국어다.

  Oracle(23.26, 결함 603, 같은 방법, 카탈로그는 컨테이너 안의 별도 세션으로 읽음): `CHR_603A` → `CHR_603B`(연결 하나). `V`는 열 이름이
  바뀌고 열이 더해지며 양쪽에 같은 `GRANT SELECT`(`CHR_603G`), 뷰·열 주석, `INSTEAD OF` 트리거 `TR_V`, `V`를 읽는 뷰 `V_DEP`가 있다. `W`는 대상에만 `GRANT SELECT`
  (`CHR_603A`)가 있다. 두 테이블에 같은 테이블 트리거가 있다.

| 항목 | 고치기 전 | 고친 뒤 |
|---|---|---|
| Oracle 스크립트 | `DROP VIEW` 둘 + 원본 정의(뷰, 권한, 주석). `TR_V`는 정의에 없음 | `DROP` 없음. `V`는 `CREATE OR REPLACE` + `TR_V`(`CREATE OR REPLACE TRIGGER`, `ALTER TRIGGER … ENABLE`) + 권한 + 주석, `W`는 `CREATE OR REPLACE` |
| Oracle 실행 뒤(`CHR_603B`) | 실패 0. `TR_V` 없음, `W`의 권한 없음, 권한 1·주석 2 | 실패 0. `TR_V` 있음, 권한 2(`W`의 권한 남음), 주석 2(원본 글), `V_DEP` VALID |
| 다시 비교 | 차이 없음(트리거를 보지 않음) | `V` 같음, `W`만 다름(대상에만 있는 권한, 아래 "알려진 한계") |
| Table triggers 폴더 | 테이블 트리거만(질의 글로 확인) | 테이블 트리거만(`TR_T`). 뷰의 트리거는 그 읽기 뒤에도 뷰의 목록에 있음 |

  연결을 끊고 다시 연결한 뒤의 스크립트 글도 바이트 단위로 같다. 다른 DB의 스크립트 글은 바뀌지 않는다(`cmp.simple`과 다른 드라이버의 코드를 바꾸지 않음).

  Oracle의 테이블을 바꾸는 뷰(23.26, 결함 604, 같은 방법): `CHR_604A` → `CHR_604B`. 대상 `T`는 열 `B`의 형식이 바뀌고 열 `C`가 지워진다. `V`는 `T`를 읽고
  정의가 바뀌며 양쪽에 같은 `GRANT SELECT`(`CHR_604G`), 뷰·열 주석, `INSTEAD OF` 트리거 `TR_V`, `V`를 읽는 뷰 `V_DEP`가 있고, 대상에만 `GRANT SELECT`(`CHR_604H`)가
  있다. 대상 `V2`는 대상에만 있는 테이블 `T_OLD`(스크립트가 지움)를 읽고 대상에만 `GRANT SELECT`(`CHR_604H`)가 있다.

| 항목 | 고치기 전 | 고친 뒤 |
|---|---|---|
| Oracle 스크립트 | `V`·`V2` 앞에 테이블 주석과 `DROP VIEW`, 테이블 변경, 원본 정의 | `DROP VIEW`·주석 없음. 테이블 변경(`DROP COLUMN`, `DROP TABLE`, `MODIFY`) 다음 `V`(`CREATE OR REPLACE` + `TR_V` + 권한 + 주석)·`V2` |
| Oracle 실행 뒤(`CHR_604B`) | 실패 0. 권한 1(`V`의 `CHR_604G`), `CHR_604H` 권한 둘 없음 | 실패 0. 권한 3(`CHR_604H` 둘 남음), 주석 2, `TR_V` 있음, `V`·`V2`·`V_DEP` VALID |
| 다시 비교 | — | 테이블 같음, `V`·`V2`는 대상에만 있는 권한 때문에 다름(아래 "알려진 한계") |
| SQL Server(`chr_604a` → `chr_604b`)·PostgreSQL(`chr_604`의 `s1` → `s2`) 스크립트 | 결함 601의 같은 객체 | 비교 글과 Generate Script 창 글 모두 바이트 단위로 같음 |

### 뷰의 인덱스 (2026-12-20, 작업 606)

SQL Server 인덱스된 뷰의 인덱스를 비교한다. 전에는 정의가 같고 인덱스만 다른 뷰가 같다고 나와 스크립트에 들어가지 않았다. 정의가 같은 뷰의 인덱스는
테이블의 인덱스와 같은 항목(종류 "인덱스", 같은 속성)으로 뷰 아래에 나온다.

- **무엇을 비교하나.** 이름(같은 이름, 남은 것끼리 대소문자 무시), UNIQUE, 열과 순서(ASC/DESC), 클러스터형 여부(유형: `유형: 원본 Clustered, 대상 Non clustered`).
  테이블과 달리 정의(UNIQUE, 열)로는 짝짓지 않는다. 뷰의 인덱스는 늘 이름을 붙여 만든다(제약 조건이 만든 자동 이름이 없다). 이름이 바뀐 인덱스는
  원본에만·대상에만 있는 둘로 나온다. 유형 전체는 뷰에서만 비교한다(테이블 인덱스는 클러스터형 여부만, 아래 "키의 클러스터형").
- **정의가 다른 뷰는 전과 같다.** "정의가 다름" 하나로 나오고 인덱스 항목은 없다. 스크립트는 전처럼 `ALTER VIEW`와 원본 인덱스 배치를 모두 쓴다(위 "인덱스된 뷰").
  인덱스를 두 번 쓰지 않는다. 그 뷰에 인덱스 항목을 두면 뷰의 선택이 항목을 따라가(`SchemaCompareItem.isSelected`), 인덱스를 모두 끄면 정의 변경도 빠진다.
- **모델 훅.** `DBSView.getViewIndexes(monitor)`(기본 빈 목록)를 `SQLServerView`가 스키마의 인덱스 캐시로 돌려준다. `cmp.simple`은 드라이버를 모른다.
  `SQLServerView.getIndexes`는 그대로 `null`이다. Object Explorer와 결과 편집기의 키 찾기가 그것을 읽어서 바꾸지 않았다.
  다른 드라이버의 뷰는 빈 목록이라 비교·스크립트가 바이트 단위로 같다. PostgreSQL 구체화된 뷰의 인덱스는 전처럼 정의 글(`-- View indexes:`)로 비교된다.
- **스크립트는 고른 인덱스만 바꾼다.** 뷰는 두고, 지우기는 대상 드라이버의 `DROP INDEX … ON`(지우기의 인덱스 단계), 만들기는 원본 인덱스 정의를 대상 이름으로 바꾼
  글(만들기의 인덱스 단계)이다. SQL Server 규칙을 따른다.
  - 클러스터형 고유 인덱스가 먼저 있어야 다른 인덱스를 만들 수 있다(1940). 클러스터형 인덱스를 먼저 만든다.
  - 클러스터형 인덱스를 지우면 뷰의 다른 인덱스도 지워진다. 대상의 클러스터형 인덱스를 지우거나 바꾸면 남을 인덱스를 먼저 지우고, 클러스터형 인덱스를
    마지막에 지우고, 새 클러스터형 인덱스 다음에 대상 자신의 정의로 다시 만든다. 앞에 주석을 단다.
  - 뷰의 클러스터형 인덱스는 하나다. 원본의 클러스터형 인덱스를 만들면 대상의 클러스터형 인덱스는 그 항목을 끄더라도 지운다.
  - 스크립트 뒤에 클러스터형 인덱스가 없으면(대상에만 있는 클러스터형 인덱스만 골라 지울 때, 원본의 클러스터형 인덱스를 끄고 다른 인덱스만 고를 때)
    다른 인덱스는 만들지 않고 주석을 남긴다.

```
-- chr_606b.dbo.v_clu: dropping the clustered index ucx_clu drops the view's other indexes too, so the script drops them first and creates them again after it.
DROP INDEX ix_clu_b ON dbo.v_clu
DROP INDEX ucx_clu ON dbo.v_clu
CREATE UNIQUE CLUSTERED INDEX ucx_clu ON dbo.v_clu (  [id] ASC  , [a] DESC  ) WITH ( … ) ON [PRIMARY]
CREATE NONCLUSTERED INDEX ix_clu_b ON dbo.v_clu (  [b] ASC  ) WITH ( … ) ON [PRIMARY]
```

```
DROP INDEX ix_drop_a ON dbo.v_drop
DROP INDEX ucx_drop ON dbo.v_drop
-- chr_606b.dbo.v_drop: index ix_drop_a isn't created: the view has no clustered index after this script, and its other indexes need one.
```

- 확인(SQL Server 2022, PostgreSQL 17, 사설 작업 공간의 앱 사본, 앱 안 시험 에이전트가 비교하고 Generate Script로 연 쿼리 창의 Execute로 실행, 카탈로그는
  컨테이너 안의 별도 세션으로 읽음). `chr_606a.dbo` → `chr_606b.dbo`(연결 기본 DB `master`), 경우마다 그 뷰만 골라 실행하고 다시 비교했다.

| 경우 | 비교 | 스크립트 | 실행 뒤 |
|---|---|---|---|
| 원본에만 비클러스터형 인덱스 하나(`v_extra`) | 인덱스 `ix_extra_b` 원본에만 | `CREATE NONCLUSTERED INDEX` 하나 | 실패 0, 다시 비교에서 빠짐 |
| 클러스터형 인덱스의 열이 다름, 같은 비클러스터형 인덱스(`v_clu`) | `ucx_clu` 열: 원본 `id, a DESC`, 대상 `id` | 위 첫 예시 | 실패 0, `sys.indexes`가 원본과 같음, 다시 비교에서 빠짐 |
| 대상에 인덱스가 없음(`v_missing`) | 인덱스 둘 원본에만 | 클러스터형 다음 비클러스터형 | 실패 0, 다시 비교에서 빠짐 |
| 정의와 인덱스가 다름(`v_both`) | 정의가 다름만, 인덱스 항목 없음 | `ALTER VIEW` + 원본 인덱스 배치 둘(고치기 전 빌드와 바이트 단위로 같음) | 실패 0, 대상에만 있던 인덱스는 `ALTER VIEW`와 함께 지워짐, 다시 비교에서 빠짐 |
| 클러스터형이 서로 바뀜(`v_kind`) | `ix_k2` UNIQUE·유형, `ux_k1` 유형 | 비클러스터형(대상) 다음 클러스터형 지우기, 클러스터형 먼저 만들기 | 실패 0, 다시 비교에서 빠짐 |
| 대상에만 있는 클러스터형만 고름(`v_drop`) | 인덱스 둘 대상에만(처음에 꺼짐) | 위 둘째 예시 | 실패 0, 다시 비교에서 빠짐 |
| 대상에만 있는 비클러스터형(`v_tonly`) | 인덱스 대상에만(처음에 꺼짐) | `DROP INDEX` 하나 | 실패 0, 다시 비교 차이 없음(같은 객체 9) |

  고치기 전 빌드(1bc3626d3c)의 같은 비교는 정의가 다른 `v_both` 하나만 차이로 냈다(같은 객체 8). PostgreSQL `chr_606`의 `s1` → `s2`(테이블 인덱스,
  같은 뷰, 다른 뷰, 원본에만 있는 뷰, 인덱스가 다른 구체화된 뷰)는 고치기 전과 고친 빌드에서 결과 항목과 스크립트 글, Generate Script 창 글이 바이트 단위로 같다.
  한국어 화면에서는 주석이 한국어다.

### 인덱스의 순서 (2026-12-20, 결함 610)

스크립트는 테이블의 클러스터형 인덱스를 다른 인덱스보다 먼저 만든다. 전에는 인덱스가 비교 항목의 순서(이름 순)였다. SQL Server는 비클러스터형 인덱스가
있는 테이블에 클러스터형 인덱스를 만들면 그 비클러스터형 인덱스를 다시 만들므로, 데이터가 있는 대상에서 느렸다. 결과 개체는 순서와 관계없이 같다.

- **어디나 같은 단계.** 새 테이블의 인덱스, 있는 테이블에 더하는 인덱스(원본에만), 바꾸는 인덱스(지우고 만들기)의 만들기가 모두 같은
  `SchemaScriptGenerator.addTableIndex`를 지난다. 클러스터형 인덱스(`DBSIndexType.CLUSTERED`)는 인덱스 단계 바로 앞의 단계에 쓰고, 나머지 인덱스의 순서는 그대로다.
  지우기의 순서는 바뀌지 않았다. 다른 테이블의 비클러스터형 인덱스보다도 앞에 오지만, 테이블마다 따로라 결과는 같다.
- **DB 코드 없음.** 드라이버가 인덱스 유형을 클러스터형이라고 알리는 DB(SQL Server, 일반 드라이버의 SQL Server·Sybase 등)만 바뀐다. PostgreSQL·MySQL·
  MariaDB·Oracle의 인덱스는 클러스터형으로 알려지지 않아 스크립트가 바이트 단위로 같다.
- **뷰의 인덱스는 그대로.** 정의가 같은 인덱스된 뷰의 인덱스 바꾸기(위 "뷰의 인덱스")는 이미 클러스터형 먼저이고 이 단계를 쓰지 않는다.
- **키도 같은 규칙.** 클러스터형 키는 이 단계에 쓰고, 비클러스터형 키는 그 뒤 키 단계에 쓴다(아래 "키의 클러스터형").
- **다른 인덱스 위의 인덱스는 맨 뒤에 만들고 맨 앞에 지운다 (2026-12-20, 결함 614).** SQL Server의 XML·공간·columnstore 인덱스는 원본의 정의를
  그대로 쓴다([mssql-schema-ddl.md](mssql-schema-ddl.md) "XML·공간·columnstore 인덱스"). 보조 XML 인덱스는 기본 XML 인덱스 위에 만들어진다.
  전에는 이 단계가 그것을 몰라 이름 순이었고, 이름이 기본 XML 인덱스보다 앞서는 보조 XML 인덱스가 6333("Could not find PRIMARY XML index")으로 실패했다.
  대상에만 있는 기본·보조 XML 인덱스를 함께 지울 때도 이름 순이라, 기본 XML 인덱스를 지우면 서버가 보조 XML 인덱스를 함께 지워 뒤의 `DROP INDEX`가
  3701("does not exist")로 실패했다.
  - **모델 훅.** `DBSTableIndex.getBaseIndex(monitor)`(기본 null)가 인덱스가 그 위에 만들어지는 같은 테이블의 인덱스를 알린다. `SQLServerTableIndex`는
    보조 XML 인덱스의 기본 XML 인덱스(`sys.xml_indexes.using_xml_index_id`, 결함 611이 목록과 함께 읽음)를 돌려준다. 비교 번들은 드라이버를 모른다.
  - **스크립트.** 그런 인덱스는 다른 인덱스 단계 뒤의 단계에 만들고, 지우기의 인덱스 단계 앞의 단계에 지운다. 새 테이블, 있는 테이블에 더하는 인덱스,
    바꾸는 인덱스가 모두 같다. 클러스터형 인덱스·키가 먼저인 규칙(위, 아래 "키의 클러스터형")은 그대로다. 기본 XML 인덱스가 필요로 하는 클러스터형
    기본 키는 그 앞 단계다. 그런 인덱스가 없는 DB(PostgreSQL·MySQL·MariaDB·Oracle)는 두 단계가 비어 스크립트가 바이트 단위로 같다.
    지울 인덱스 중 어느 것이 다른 인덱스 위에 있는지는 무엇을 지우기 전에 한 번에 찾는다: 지운 인덱스는 끝날 때까지 모델의 테이블 인덱스 목록에서
    빠져, 기본을 먼저 처리하면 그 뒤의 보조 인덱스가 기본을 찾지 못한다(처음 빌드에서 확인된 일).
  - **기본만 지울 때.** 대상에만 있는 기본 XML 인덱스만 골라 지우면 서버가 그 보조 XML 인덱스도 지운다(스크립트는 따로 쓰지 않는다). 지운 기본 위에
    있던 것이라 남길 수 없다. 다시 비교하면 그 보조 인덱스는 나오지 않는다.
  - 확인은 아래 "새 테이블이 놓이는 곳"의 표(`t_xml`, `t_xml2`, `t_xml3`).
- 확인(SQL Server 2022, 사설 작업 공간의 앱 사본, 앱 안 시험 에이전트가 비교하고 Generate Script로 연 쿼리 창의 Execute로 실행, 카탈로그는 컨테이너 안의
  별도 세션으로 읽음). `chr_610.dbo` → `chr_610_cmp.dbo`(연결 기본 DB `master`): 대상에 인덱스 없이 있는 테이블(원본에 `ix_a`, `ux_c`, `zz_clustered`),
  대상에 없는 테이블 셋(`ix_z`와 클러스터형 고유 인덱스 `ux_k`, 클러스터형 기본 키와 `ix_v`, 비클러스터형 기본 키·클러스터형 고유 키와 `a_n`).
  고치기 전에는 `ix_a`, `ux_c` 뒤에 `zz_clustered`, `ix_z` 뒤에 `ux_k`였다. 이제 `zz_clustered`, `ux_k` 다음에 나머지가 이름 순이다. 실행 실패 0,
  세 테이블의 `sys.indexes`가 원본과 같고, 다시 비교하면 고르지 않은 테이블 하나만 남는다(키의 클러스터형은 결함 613 전이라 달랐다).

### 설명 (2026-12-20, 작업 607)

설명(SQL Server `MS_Description`, PostgreSQL·Oracle `COMMENT ON`, MySQL·MariaDB `COMMENT` 절)을 비교한다. 전에는 설명만 다른 개체가 같다고 나오고
스크립트가 설명을 옮기지 않았다.

- **무엇을 비교하나.** 같은 종류 DB에서만, 비교가 보이는 개체의 설명: 테이블, 열, 뷰, 루틴, 그리고 모델이 설명을 알려 주는 기본 키·UNIQUE·외래 키·인덱스·트리거.
  시퀀스는 비교하지 않는다. 차이는 "설명" 속성 하나다: `테이블 t_chg — 설명: 원본 "New text", 대상 "Old text"`, 없으면 `(없음)`.
  화면은 값을 따옴표 안에 한 줄로 보인다(줄바꿈은 공백, 80자 넘으면 잘라 `…`).
- **어떻게 읽나.** 드라이버의 설명 속성을 `PropertyCollector`로 읽는다(`description`, 없으면 Oracle·MySQL 열의 `comment`, 둘 다 없으면 `getDescription()`).
  지연 읽기 속성(Oracle 주석)도 모니터로 읽는다. 빈 글은 없음으로 본다. `cmp.simple`은 드라이버를 모른다.
- **정의 비교와 따로.** 정의(뷰·루틴·트리거)는 전처럼 설명 없이 비교한다(PostgreSQL·SQL Server의 정의 글에는 설명이 없다). 정의와 설명이 함께 다르면 항목 하나에
  둘 다 나온다(`정의가 다름; 설명: …`). 양쪽 정의 글에 각자의 설명이 들어 있으면(MySQL·MariaDB 루틴의 `COMMENT`, Oracle 트리거의 `getDescription`은 트리거 머리글)
  설명 차이를 따로 내지 않는다. 정의 차이가 그것을 덮는다.
- **스크립트는 설명만 바꾼다.** 설명이 유일한 차이면 개체를 다시 만들지 않고 대상 관리자에 설명 속성을 넣어 그 DB의 문장을 얻는다(Properties 패널에서 설명을
  바꿀 때와 같은 길, 맨 마지막 단계 `descriptions`):
  - SQL Server: `sp_addextendedproperty` / `sp_updateextendedproperty` / `sp_dropextendedproperty`(테이블, 열, 뷰, 프로시저).
  - PostgreSQL: `COMMENT ON TABLE|COLUMN|VIEW|FUNCTION|CONSTRAINT … IS '…'`(지울 때는 `''`).
  - MySQL·MariaDB: 테이블은 `ALTER TABLE … COMMENT='…'`. 열은 같은 열의 다른 변경과 한 문장 `ALTER TABLE … MODIFY COLUMN <열 전체 선언> COMMENT '…'`
    (형식·기본값·NULL을 대상 그대로 다시 적는다).
  - Oracle: `COMMENT ON TABLE|COLUMN … IS '…'`(관리자가 `comment` 속성으로 씀, 서버에서는 확인하지 않음).
- **두 번 쓰지 않는다.** 그 자리에서 바꾸는 정의 글(뷰 `ALTER VIEW`/`CREATE OR REPLACE`, 루틴·트리거)에 원본의 설명이 이미 들어 있으면 따로 쓰지 않고, 없으면
  정의 다음에 설명 문장을 쓴다.
- **쓰지 못하는 곳은 주석.** 관리자가 설명을 바꾸지 못하는 개체(SQL Server 인덱스·트리거·키, PostgreSQL 인덱스)는
  `-- <개체>: the driver can't change the description here. Change it by hand if needed.`.
  스크립트가 지우고 다시 만드는 뷰·루틴(키·CHECK·외래 키·인덱스는 아래 "다시 만드는 개체의 설명")은 원본의 설명이 있으면
  `-- <개체>: it is made without the source's description, which the script doesn't set here. Set it by hand if needed.`.
- **선택.** 테이블의 설명은 테이블 자신의 차이다. 테이블의 확인란은 전처럼 자신과 아래 항목을 모두 켜고 끄며, 체크 표시는 자신이나 아래 항목 하나라도
  골라져 있으면 켜진다(`SchemaCompareItem.isOwnSelected`, `isSelected`). 테이블을 끈 뒤 열만 켜면 열만 바뀌고 테이블의 설명은 바뀌지 않는다.
- **PostgreSQL 외래 키.** `PostgreForeignKeyManager`는 속성이 하나라도 바뀌면 외래 키를 지우고 다시 만들었다. 설명만 바뀐 외래 키는 이제
  `COMMENT ON CONSTRAINT`만 쓴다(Properties 패널에서 설명만 바꿀 때도 같다). 다른 속성이 함께 바뀌면 전처럼 지우고 다시 만든다.
- **설명이 같으면 그대로다.** 설명이 같은 개체의 결과 항목과 스크립트 글은 고치기 전과 바이트 단위로 같다.
- 확인(SQL Server 2022, PostgreSQL 17, MariaDB, 사설 작업 공간의 앱 사본, 앱 안 시험 에이전트가 비교하고 Generate Script로 연 쿼리 창의 Execute로 실행,
  카탈로그는 컨테이너 안의 별도 세션으로 읽음). 원본 → 대상(SQL Server `chr_607a.dbo` → `chr_607b.dbo`, PostgreSQL `chr_607`의 `s_a` → `s_b`,
  MariaDB `chr_607a` → `chr_607b`): 설명이 생긴·바뀐·없어진 테이블·열·뷰, 따옴표가 든 설명(`It's a column`, `View's text`), 형식과 설명이 함께 다른 열,
  정의와 설명이 함께 다른 뷰, 설명이 다른 루틴, PostgreSQL 설명이 다른 외래 키.

| DB | 비교 | 스크립트 | 실행 뒤 |
|---|---|---|---|
| SQL Server | 차이 9(설명 차이 13개, 열 `x`는 형식+설명, 뷰 `v_mix`는 정의+설명), 같은 객체 2 | `sp_add/update/dropextendedproperty` 13개, `ALTER COLUMN`, `ALTER VIEW` 다음 뷰 설명 | 실패 0, `sys.extended_properties`가 원본과 같음, 다시 비교 차이 없음(같은 객체 11) |
| PostgreSQL | 차이 10(외래 키 `fk_ref` 설명 포함), 같은 객체 2 | `COMMENT ON` 14개, `ALTER COLUMN … TYPE`, `CREATE OR REPLACE VIEW` 다음 뷰 주석, 외래 키는 `COMMENT ON CONSTRAINT`만 | 실패 0, `obj_description`·`col_description`이 원본과 같음, 외래 키는 그대로, 다시 비교 차이 없음(같은 객체 12) |
| MariaDB | 차이 5, 같은 객체 1(뷰는 설명이 없음, 루틴 `COMMENT`는 정의 차이) | `MODIFY COLUMN … COMMENT` 5개(`c2 int(11) DEFAULT 5 NOT NULL` 그대로), `ALTER TABLE … COMMENT=` 3개, 루틴 다시 만들기 | 실패 0, `information_schema`가 원본과 같음, 다시 비교 차이 없음(같은 객체 6) |

  설명만 다른 SQL Server 인덱스와 PostgreSQL 인덱스는 "바꿀 수 없다" 주석이, 스크립트가 바꾸는 테이블을 읽어 지우고 다시 만드는 SQL Server 뷰는
  "원본의 설명 없이 다시 만들어진다" 주석이 나왔다. 설명이 같고 다른 것이 다른 비교(테이블 열 형식, 원본에만 있는 인덱스,
  뷰 정의, 루틴 본문: SQL Server `chr_607c` → `chr_607d`, PostgreSQL `s_c` → `s_d`, MariaDB `chr_607c` → `chr_607d`)는 고치기 전 빌드(b3c58ca905)의 비교 코드와
  고친 빌드에서 결과 항목과 스크립트 글이 바이트 단위로 같다(SHA-256 같음).

### 키의 클러스터형 (2026-12-20, 결함 613)

SQL Server 키의 클러스터형 여부(`CLUSTERED`/`NONCLUSTERED`), 열 방향(`DESC`), 놓인 곳(`ON`)을 비교하고 스크립트에 쓴다. 전에는 키를 표준 SQL
(`ALTER TABLE … ADD CONSTRAINT … PRIMARY KEY (열)`)로 써서 셋을 잃었다. 비클러스터형 기본 키와 다른 클러스터형 인덱스가 있는 테이블은 기본 키가 클러스터형으로
만들어져 클러스터형 인덱스가 1902로 실패했고, 클러스터형 UNIQUE는 비클러스터형으로, 힙의 비클러스터형 기본 키는 클러스터형으로 만들어졌다. 파티션된 테이블에
따로 둔 UNIQUE(`ON [PRIMARY]`)는 테이블의 파티션 구성표에 놓이려다 1908로 실패했다. 비교도 이 셋을 보지 않아 그것만 다른 키와 테이블 인덱스의 클러스터형이
같다고 나왔다.

- **모델 훅.** `DBSTableConstraint.getKeyIndex()`(기본 null)가 키가 서버에 둔 같은 이름의 인덱스를 알린다. `SQLServerTableUniqueKey`만 그 인덱스를 돌려준다.
  키의 클러스터형·열 방향·놓인 곳은 그 인덱스가 정하고, 드라이버의 키 선언(`SQLServerUniqueKeyManager`, [mssql-schema-ddl.md](mssql-schema-ddl.md) "키의 클러스터형",
  "파티션")이 이미 그 인덱스에서 쓴다. 비교 번들에 SQL Server 코드를 두지 않는다.
- **비교.** 키의 열은 열 참조가 방향을 알면(`DBSTableIndexOrdering`: SQL Server 키의 열은 그 인덱스의 열) 내림차순 열에 `DESC`를 붙여 비교한다
  (`열: 원본 a DESC, b, 대상 a, b`). 양쪽 키에 인덱스가 있으면 클러스터형 여부가 다를 때 형식 차이(`형식: 원본 Non clustered, 대상 Clustered`)다.
  테이블 인덱스도 클러스터형 여부를 형식 차이로 비교한다. 인덱스의 다른 종류(XML, 공간, columnstore)는 스크립트가 원본에서 쓰는 인덱스 정의에 들어 있어
  비교하지 않는다(뷰의 인덱스는 전처럼 종류 전체). UNIQUE의 짝짓기(열 이름 목록)와 스크립트의 열 목록·외래 키 정의는 방향 없이 그대로다.
- **스크립트.** 같은 종류 DB에서 인덱스가 있는 키는 원본 드라이버의 관리자가 쓰는 선언(`SQLObjectEditor.makeCreateCommand(원본 키).getNestedDeclaration`)을
  `ALTER TABLE <대상 테이블> ADD ` 뒤에 쓴다. 원본 테이블 DDL의 키 줄과 같다: `CONSTRAINT pk PRIMARY KEY NONCLUSTERED (id)`, `UNIQUE CLUSTERED (code)`,
  `PRIMARY KEY (a DESC,b)`, 파티션된 테이블의 `UNIQUE (customer,id) ON [PRIMARY]`. 놓인 곳은 데이터베이스의 파일 그룹·파티션 구성표 이름이라 대상 DB에 같은
  이름이 있어야 한다(스키마 이름처럼 바꾸지 않는다). 인덱스 정의를 원본에서 쓰는 것(`createIndex`)과 같은 길이다. 다른 키와 다른 종류 DB 사이는 전처럼 표준 SQL이다.
- **순서.** 클러스터형 키는 테이블의 클러스터형 인덱스와 같은 단계에 쓰고, 그 단계가 다른 키보다 앞이다(위 "인덱스의 순서"의 규칙을 키로 넓힘). 1902 경우는
  `CREATE CLUSTERED INDEX` 다음 `PRIMARY KEY NONCLUSTERED`다. 클러스터형이 없는 DB(PostgreSQL·MySQL·MariaDB·Oracle)는 그 단계가 비어 순서가 그대로다.
- **대상의 클러스터형은 지우지 않는다.** 원본의 클러스터형 키·인덱스를 만들 때 대상에 남는 다른 클러스터형 인덱스를 스크립트가 따로 지우지 않는다(그 항목이
  비교에 나오므로 사용자가 고른다). 고르지 않으면 1902로 멈춘다. 외래 키가 가리키는 기본 키를 바꾸는 스크립트는 그 외래 키를 먼저 지우지 않았다(이 결함 전과 같았다. 결함 616부터 지우고 다시 만든다, 아래 "참조되는 키의 외래 키").
- 확인(SQL Server 2022, 사설 작업 공간의 앱 사본, 화면 배율 150%, 앱 안 시험 에이전트가 비교하고 Generate Script로 연 쿼리 창의 Execute로 실행, 카탈로그
  `sys.indexes`는 컨테이너 안의 별도 세션으로 읽음). `chr_613a.dbo` → `chr_613b.dbo`(연결 기본 DB `master`), 파티션 구성표는 양쪽에 같은 이름:

| 경우 | 고치기 전(비교 코드 origin/command) | 고친 빌드 |
|---|---|---|
| 비클러스터형 기본 키와 다른 클러스터형 인덱스(새 테이블 `t_nc`, 있는 힙 `t_nc2`) | 키 `PRIMARY KEY (id)` 다음 클러스터형 인덱스가 1902 둘 | 클러스터형 인덱스 다음 `PRIMARY KEY NONCLUSTERED (id)` |
| 클러스터형 UNIQUE(새 테이블 `t_cuq`, 있는 테이블 `t_cuq2`) | 비클러스터형으로 만들어짐 | `UNIQUE CLUSTERED (code)` |
| `DESC` 열의 기본 키(새 테이블 `t_desc`, 방향만 다른 `t_desc2`) | `t_desc`는 오름차순, `t_desc2`는 같다고 나옴 | `PRIMARY KEY (a DESC,b)`, `t_desc2`는 열 차이 |
| 클러스터형만 다른 키(`t_kclu` 기본 키, `t_uclu` UNIQUE) | 같다고 나옴 | 형식 차이, 지우고 선언대로 다시 만듦 |
| 클러스터형만 다른 테이블 인덱스(`t_iclu`) | 같다고 나옴 | 형식 차이, 지우고 원본 정의로 만듦 |
| 파티션된 테이블에 따로 둔 UNIQUE(`t_part`) | 1908 | `UNIQUE (customer,id) ON [PRIMARY]` |

  고친 빌드의 스크립트는 실행 실패 0, 대상 `sys.indexes`(종류, 키 표시, 놓인 곳, 열과 방향)가 원본과 같고, 연결 노드를 새로 고친 뒤 다시 비교하면 차이 없음
  (같은 객체 11). 다시 연결한 뒤에도 같다. 픽스처를 다시 만들어 다시 연결한 뒤 비교하면 결과와 스크립트가 첫 비교와 같다. 반대 방향(`chr_613b` → `chr_613a`:
  클러스터형 기본 키, 비클러스터형 UNIQUE·인덱스로 돌아감)도 실행 실패 0, 다시 비교 차이 없음(같은 객체 8). PostgreSQL 17(`s1` → `s2`)과 MariaDB
  (`chr_613a` → `chr_613b`)의 새 테이블, 열이 다른 기본 키·UNIQUE, `DESC` 인덱스 비교는 고치기 전 비교 코드와 고친 빌드에서 결과 항목과 스크립트 글이 바이트
  단위로 같다(SHA-256 같음).

### 새 테이블이 놓이는 곳 (2026-12-20, 결함 614)

같은 종류 DB에서 원본에만 있는 테이블을 원본 테이블이 놓인 곳에 만든다. SQL Server에서는 파티션 구성표와 분할 열, 또는 파일 그룹과 큰 값의 파일 그룹이다.
전에는 새 테이블의 `CREATE TABLE`에 `ON`이 없어 대상 DB의 기본 파일 그룹에 파티션 없이 만들어졌다. 그래서 파티션 정렬된 클러스터형 columnstore
인덱스가 35316("must be partition-aligned")으로 실패하고, `ON` 없이 쓰는 키·인덱스(파티션 정렬된 기본 키와 UNIQUE)가 파티션 없이 `[PRIMARY]`에 놓였다.
파일 그룹에 둔 테이블과 그 클러스터형 키도 `[PRIMARY]`로 갔다. 원본 정의를 쓰는 인덱스(`ON [ps]([열])`, `ON [fg]`)만 원본과 같은 곳이었다.

- **원인.** 새 테이블은 대상 드라이버의 테이블 관리자가 쓴다(위 "스크립트"). SQL Server 테이블 관리자는 저장된 테이블의 놓인 곳만 읽어 썼고
  (`SQLServerTableManager.appendTableModifiers`, [mssql-schema-ddl.md](mssql-schema-ddl.md) "파티션"), 비교가 만드는 새 테이블은 저장되지 않은 빈 테이블이라
  읽을 곳이 없었다.
- **훅.** 비교가 원본 테이블을 관리자 옵션 `SQLTableManager.OPTION_STORAGE_SOURCE`(모델)로 넘긴다. 같은 종류 DB에서만 넘긴다(데이터 공간 이름은 그
  DB의 것이다). SQL Server 테이블 관리자는 그 테이블이 놓인 곳을 `ON`에 쓴다: 구성표면 `ON [ps]([열])`, 파일 그룹이면 `[PRIMARY]`라도 `ON [fg]`(대상 DB의
  기본 파일 그룹이 다를 수 있다). 파일 그룹의 테이블은 큰 값(max 형식, xml)이 다른 파일 그룹에 있으면 `TEXTIMAGE_ON [fg]`도 쓴다(`SQLServerTable.getLobDataSpace`).
  다른 드라이버는 옵션을 읽지 않아 글이 그대로다. 저장된 테이블의 DDL(DDL 탭, 스키마 DDL)도 그대로다.
- **키와 인덱스는 따라온다.** 테이블이 원본이 놓인 곳에 있으면 `ON` 없이 쓰는 키(결함 613의 키 선언은 테이블과 같은 곳의 키에 `ON`을 쓰지 않는다)가
  원본처럼 테이블을 따라 구성표나 파일 그룹에 놓인다. 다른 곳에 둔 키(`UNIQUE … ON [PRIMARY]`)와 원본 정의의 인덱스는 전처럼 그 `ON`을 쓴다.
- **만들지 않는 것.** 파티션 함수·구성표·파일 그룹은 스키마의 개체가 아니라 비교하지 않고 만들지 않는다. 대상 DB에 없으면 그 테이블의 `CREATE TABLE`이
  1921("Invalid partition scheme 'ps' specified", 파일 그룹은 "Invalid filegroup")로 실패한다. 주석을 미리 달지 않는다: 서버의 오류가 없는 이름을 말하고,
  쿼리 창의 실행은 그 문장에서 멈춰 그 뒤를 실행하지 않는다(아래 확인). 대상에 무엇이 있는지 보려면 비교 번들이 드라이버의 카탈로그를 알아야 한다.
- **쓰지 않는 것.** `FILESTREAM_ON`, 테이블과 다른 파일 그룹에 둔 키(파티션과 관계없을 때, 결함 613과 같다: 테이블의
  파일 그룹에 만들어진다). 메모리 최적화 테이블은 카탈로그에 놓인 곳이 없어(`data_space_id` 0) `ON`을 쓰지 않는다. 있는 테이블(다름)의 놓인 곳은 비교하지
  않는다(아래 "알려진 한계").
- 확인(SQL Server 2022, 사설 작업 공간의 앱 사본, 앱 안 시험 에이전트가 비교하고 Generate Script로 연 쿼리 창의 Execute로 실행, 카탈로그 `sys.indexes`·
  `sys.index_columns`·`sys.tables.lob_data_space_id`·`sys.xml_indexes`는 컨테이너 안의 별도 세션으로 읽음, 연결 기본 DB `master`). `chr_614a.dbo` →
  `chr_614b.dbo`. 두 DB에 같은 파티션 함수·구성표(`date`, 세 파티션, 파일 그룹 둘에 나눔)와 파일 그룹 둘. 원본: 구성표에 둔 테이블과 정렬된 클러스터형
  columnstore·비클러스터형 인덱스(`t_cci`), 정렬된 클러스터형 기본 키·`[PRIMARY]`의 UNIQUE·정렬된 인덱스·파일 그룹의 인덱스(`t_part`), 구성표의 힙과 정렬된
  UNIQUE·인덱스(`t_heap_part`), 파일 그룹의 테이블과 다른 파일 그룹의 큰 값(`t_fg`, `TEXTIMAGE_ON`), 파일 그룹의 힙(`t_fg_heap`), 기본 파일 그룹의 테이블
  (`t_plain`), 기본 XML 인덱스와 이름이 앞서는 보조 XML 인덱스 VALUE·PATH·PROPERTY(새 테이블 `t_xml`, 대상에 인덱스 없이 있는 `t_xml2`), 대상에만 기본 XML
  인덱스(이름이 앞섬)와 보조 XML 인덱스 둘(`t_xml3`).

| 경우 | 고치기 전(비교 코드 origin/command, 같은 스크립트를 `sqlcmd`로 문장마다 실행) | 고친 빌드 |
|---|---|---|
| 구성표의 클러스터형 columnstore(`t_cci`) | 35316, 테이블은 `[PRIMARY]`의 힙(파티션 1) | `) ON [ps_614]([d])`, 원본처럼 파티션 3 |
| 구성표의 기본 키·힙·UNIQUE(`t_part`, `t_heap_part`) | 테이블·기본 키·정렬된 UNIQUE가 `[PRIMARY]`(파티션 1) | 구성표에(파티션 3), `[PRIMARY]`의 UNIQUE는 그대로 `[PRIMARY]` |
| 파일 그룹의 테이블·힙(`t_fg`, `t_fg_heap`) | 기본 키·힙·큰 값이 `[PRIMARY]` | `) ON [fg_614] TEXTIMAGE_ON [fg_614lob]`, `) ON [fg_614]` |
| 보조 XML 인덱스(`t_xml`, `t_xml2`) | 6333 다섯 | 기본 XML 인덱스 다음 보조 셋·둘 |
| 대상에만 있는 XML 인덱스(`t_xml3`) | 기본을 먼저 지워 3701 둘 | 보조 둘 다음 기본 |

  고친 빌드의 스크립트는 쿼리 창에서 실행 실패 0("Query executed successfully"). 대상 카탈로그(인덱스 종류, 키 표시, 놓인 곳과 분할 열, 큰 값의 파일 그룹,
  파티션 수, 보조 XML 인덱스의 종류와 기본)가 원본과 한 줄도 다르지 않다. 연결 노드를 새로 고친 뒤 다시 비교하면 차이 없음(같은 객체 9), 다시 연결한 뒤에도
  같다. 구성표·파일 그룹이 없는 빈 대상(`chr_614c`)으로 만든 스크립트는 첫 `CREATE TABLE … ON [ps_614]([d])`에서 1921 "Invalid partition scheme 'ps_614'
  specified."로 멈추고 아무 테이블도 만들어지지 않는다. PostgreSQL 17(`s1` → `s2`)과 MariaDB(`chr_614a` → `chr_614b`)의 새 테이블·키·인덱스 비교는 고치기 전
  비교 코드와 고친 빌드에서 결과 항목이 같고 스크립트 글이 바이트 단위로 같다(SHA-256 같음).

### 참조되는 키의 외래 키 (2026-12-20, 결함 616)

대상의 기본 키·UNIQUE를 바꾸거나(지우고 다시 만듦) 지우는 스크립트가 그 키를 가리키는 외래 키를 다루지 않았다. 외래 키는 그 외래 키 항목을 골랐을 때만
지워졌으므로, 다른 테이블(또는 같은 테이블)의 외래 키가 남은 채 키 지우기에서 멈췄다: SQL Server 3725("The constraint 'pk_p1' is being referenced by …"),
PostgreSQL "cannot drop constraint … because other objects depend on it", MariaDB 1553·errno 150. 같은 까닭으로 참조되는 테이블 지우기(SQL Server 3726,
PostgreSQL 같은 오류, MariaDB 1451), 참조되는 UNIQUE 인덱스 지우기(SQL Server 3723), 외래 키 양쪽 열의 형식 바꾸기(MariaDB 1832·1833)도 실패했다.
멈춘 뒤의 문장은 이미 있는 키 때문에 다시 실패했다(1779·1068, "multiple primary keys").

- **원인.** `SchemaScriptGenerator`는 고른 항목의 지우기만 썼고, 대상에서 그 키·테이블·열에 기대는 외래 키를 찾지 않았다. 외래 키 지우기는 외래 키 항목에서만 나왔다.
- **고친 것.** `generate`가 항목을 돌기 전에(지우기가 모델을 바꾸기 전에) `addDependentForeignKeys`가 대상의 외래 키 가운데 이 스크립트가 지우거나 바꾸는 것에
  기대는 것을 찾는다(`DBSEntity.getReferences`, 모델 변경 없음).
  - 기대는 것: 스크립트가 지우거나 다시 만드는 기본 키·UNIQUE·인덱스를 가리키는 외래 키(드라이버가 알려 주는 참조 키가 그 키이거나, 참조 열이 그 키의 열과 같거나,
    키의 앞 열만 가리키는 외래 키의 참조 열로 그 키가 시작함. 아래 "외래 키의 참조 열"),
    스크립트가 지우는 테이블을 가리키는 외래 키(그 테이블 자신의 외래 키는 빼고), 스크립트가 지우거나 형식을 바꾸는 열을 참조하거나 가진 외래 키.
    설명만 다른 키·인덱스(설명만 바꿈)와 NULL 허용·기본값만 바뀌는 열은 넣지 않는다: 세 서버 모두 외래 키를 둔 채 그것을 바꾼다(아래 확인).
  - 그 외래 키를 외래 키 단계의 맨 앞에서 지우고(`CASCADE` 없음), 키를 만든 뒤 외래 키 단계에서 다시 만든다. 원본에 짝이 있는 외래 키는 원본 정의로, 아니면 대상
    자신의 정의(이름, 열, 참조 테이블·열, `ON DELETE`·`ON UPDATE`)로 만든다. 대상 정의는 지우기 전에 읽는다.
  - 외래 키 항목을 골랐으면 그 항목이 지우고 만든다(한 번만 나온다). 외래 키의 테이블이 지워지면 지우기만 한다. 지워지는 테이블이나 원본에 없는 키를 가리켜 다시
    만들 수 없는 외래 키(예: 원본에 없는 테이블을 가리키는 대상에만 있는 외래 키를 고르지 않음)는 주석(`script_foreign_key_not_remade`)과 함께 지우기만 한다.
  - 비교하는 스키마 밖의 외래 키(다른 스키마·DB의 테이블이 비교하는 테이블을 가리킴)도 지우고 대상 자신의 정의로 다시 만든다. 그대로 두면 키 지우기가 같은
    오류로 멈추고, PostgreSQL `CASCADE`처럼 말없이 지우는 것은 데이터 무결성을 잃는다. 그 외래 키는 비교 항목이 아니라 화면에는 나오지 않고 스크립트에만 나온다.
  - 고르지 않았고 기대지도 않는 외래 키는 건드리지 않는다. 기대는 것이 없는 비교의 스크립트는 바이트 단위로 그대로다.
- **MariaDB 기본 키.** MariaDB 11.8은 `ALTER TABLE p DROP PRIMARY KEY`를 외래 키가 있어도 받는다(같은 문장에 `ADD PRIMARY KEY`가 있으면, 또는 외래 키가 쓸 수 있는
  다른 인덱스가 남으면). 따로 지우는 스크립트의 문장은 errno 150으로 실패하므로 같은 규칙을 쓴다.
- 확인(SQL Server 2022, PostgreSQL 17, MariaDB 11.8, 사설 작업 공간의 앱 사본, 앱 안 시험 에이전트가 비교하고 Generate Script로 연 쿼리 창의 Execute로 실행,
  카탈로그는 컨테이너 안의 별도 세션으로 읽음). SQL Server `chr_616a.dbo` → `chr_616b.dbo`(밖의 스키마 `ext`), PostgreSQL `chr_616`의 `s1` → `s2`(밖의 스키마 `s3`),
  MariaDB `chr_616a` → `chr_616b`(밖의 DB `chr_616c`). 고치기 전은 같은 앱에서 origin/command(`f094b12f58`)의 비교 코드로 만든 스크립트를 서버의 클라이언트
  (`sqlcmd`, `psql`, `mariadb --force`)로 문장마다 실행했다. 외래 키 `fk_c5_p5`(규칙이 다름)와 `fk_c6_p6`(대상에만)은 고르지 않았다.

| 경우 | 고치기 전 | 고친 빌드 |
|---|---|---|
| 기본 키 열이 바뀌고 다른 테이블의 외래 키가 가리킴(`p1`/`c1`, 밖의 `x1`) | 3725 / "other objects depend on it"(`fk_c1_p1`, `s3.x1.fk_x1_p1`) / errno 150, 다음 `ADD PRIMARY KEY`가 1779·"multiple primary keys"·1068 | `fk_c1_p1`·`fk_x1_p1`을 먼저 지우고 새 키·`uq_p1_a` 뒤에 다시 만듦(원본 정의, 밖의 것은 대상 정의) |
| 외래 키가 가리키는 UNIQUE(`p2`/`c2`) | 3725 / 같은 오류 / 1553 | `fk_c2_p2` 지우고 `ux_p2_u`(MariaDB `ix_p2_u`) 뒤에 다시 만듦 |
| 키와 외래 키가 함께 바뀜(`p3`/`c3`, 외래 키 항목 고름) | 실행됨 | 같음, `fk_c3_p3`은 한 번만(항목의 지우기·만들기) |
| 자기 참조 외래 키(`t4`) | 3725 / 같은 오류 / errno 150 | `fk_t4_parent` 지우고 `uq_t4_id` 뒤에 다시 만듦 |
| 고르지 않은 테이블 항목의 외래 키(`c5`, 규칙 SET NULL/NO ACTION) | 3725 / 같은 오류 / errno 150 | 지우고 원본 정의(`ON DELETE SET NULL`)로 다시 만듦 |
| 대상에만 있는 테이블(`p6`)과 고르지 않은 외래 키(`c6.fk_c6_p6`) | 3726 / "cannot drop table" / 1451 | 주석과 `fk_c6_p6` 지우기, 다시 만들지 않음 |
| 참조되는 열과 외래 키 열의 형식(`p7.id`/`c7.pid`, PostgreSQL·MariaDB) | PostgreSQL 실행됨 / MariaDB 1832·1833 | `fk_c7_p7` 지우고 형식 바꾼 뒤 다시 만듦 |

  고친 빌드의 스크립트는 세 서버 모두 쿼리 창에서 실행 실패 0("Query executed successfully"). 대상 카탈로그(키·인덱스와 열, 외래 키의 열·참조 테이블·열·
  규칙, 열 형식)가 원본과 한 줄도 다르지 않고(SQL Server는 밖의 `ext.x1.fk_x1_p1` 한 줄 더, PostgreSQL `s3.x1`·MariaDB `chr_616c.x1`의 외래 키도 다시 있음),
  다시 연결한 뒤 다시 비교하면 차이 없음(같은 객체 10·12·12). 기대는 키가 없는 비교(SQL Server `nr` → `nr`, PostgreSQL `n1` → `n2`, MariaDB `chr_616n1` →
  `chr_616n2`: 열 형식·열 더하기, 원본에만 있는 외래 키·인덱스·UNIQUE, 기본 키 열 바뀜, 대상에만 있는 테이블)는 고치기 전 비교 코드와 고친 빌드의 스크립트가
  바이트 단위로 같다(SHA-256 같음).
- **한계.** 대상 정의로 다시 만드는 외래 키는 표준 `FOREIGN KEY … REFERENCES … ON DELETE … ON UPDATE`로 쓴다. SQL Server `NOT FOR REPLICATION`·`NOCHECK`,
  PostgreSQL `DEFERRABLE`·`MATCH FULL`은 잃는다. 다시 만든 외래 키의 설명은 쓰지 않는다(위 "설명"의 한계와 같다).

### 외래 키의 참조 열 (2026-12-20, 결함 618)

MySQL·MariaDB의 외래 키는 키나 인덱스의 앞 열만 가리킬 수 있다: 기본 키 `p1(a, b)`의 `a`(`c1(a) → p1(a)`), UNIQUE가 아닌 인덱스 `ix_p2_xy(x, y)`의 `x`.
비교와 스크립트는 외래 키의 참조 열을 드라이버가 알려 주는 참조 키(`getReferencedConstraint`)의 열로 읽었는데, 그 키는 외래 키가 가리키는 열이 아니다.

- **원인.** 서버는 그런 외래 키에 키를 알려 주지 않거나(MySQL `REFERENTIAL_CONSTRAINTS.UNIQUE_CONSTRAINT_NAME`이 NULL) 인덱스 이름을 알려 준다(MariaDB).
  MySQL 모델(`MySQLTable` 외래 키 읽기)은 참조 열을 가진 UNIQUE 키(없으면 그 이름의 키, 없으면 대신 만든 키)를 참조 키로 둔다. 그래서 `c1(a) → p1(a)`의
  참조 키는 기본 키 `(a, b)`이고, `p5(b, a)` 인덱스를 거쳐 `b`를 가리키는 외래 키도 기본 키 `(a, b)`다. 키가 아닌 인덱스를 가리키는 외래 키의 대신 만든 키는
  첫 열만 가졌다(`c3(x, y) → p3(x, y)`의 참조 키 `(x)`). 열마다의 참조 열(`DBSTableForeignKeyColumn.getReferencedColumn`)은 카탈로그(`KEY_COLUMN_USAGE.
  REFERENCED_COLUMN_NAME`) 그대로다. PostgreSQL도 기본 키 `(a, b)`의 열을 다른 순서로 가리키는 외래 키(`REFERENCES p9 (b, a)`)는 모델이 알려 주는 참조 키의 열이 비어 있었다.
- **틀린 것.** 정의(`열 → 참조 테이블(열)`)가 `a->p1(a,b)`, `x,y->p3(x)`로 나와 `k → p5(a)`와 `k → p5(b)`가 같다고 나왔다(차이 없음). 원본의 외래 키를 만드는 글이
  `FOREIGN KEY (a) REFERENCES p1 (a, b)`, `FOREIGN KEY (x, y) REFERENCES p3 (x)`여서 MariaDB·MySQL이 1239로 거부했고, PostgreSQL은 `REFERENCES p9 ()`(구문 오류)를 써
  대상의 외래 키를 지운 채 다시 만들지 못했다. 위 "참조되는 키의 외래 키"는 참조 열이 키의 열과 같을 때만 찾아, UNIQUE가 아닌 인덱스 `ix_p6(x, w)`를 바꾸는
  스크립트가 그 인덱스의 앞 열을 가리키는 외래 키를 두고 인덱스를 지우다 1553("needed in a foreign key constraint")으로 멈췄다.
- **고친 것.**
  - `SchemaComparer.getReferencedColumnNames`: 외래 키의 열마다의 참조 열(드라이버가 열마다 알려 주지 않으면 전처럼 참조 키의 열). 비교의 정의, 원본 정의로
    만드는 외래 키, 대상 정의로 다시 만드는 외래 키, 외래 키가 기대는 것 찾기가 모두 이것을 쓴다.
  - 키의 앞 열만 가리키는 외래 키(참조 열이 참조 테이블의 어느 기본 키·UNIQUE·고유 인덱스의 열과도 같지 않음, `SchemaScriptGenerator.isPartialReference`)는
    그 참조 열로 시작하는 키·인덱스를 지우거나 다시 만들 때도 기댄다: 서버가 참조 열로 시작하는 인덱스를 요구한다. 키 전체를 가리키는 외래 키(PostgreSQL·
    SQL Server의 모든 외래 키)는 전과 같아, 그 외래 키의 열로 시작하는 다른 인덱스가 바뀌어도 건드리지 않는다.
  - `MySQLTable`: 대신 만드는 참조 키를 외래 키마다 따로 두고 외래 키가 참조하는 열을 모두 넣는다. 전에는 첫 열만 넣었고, 키 이름이 없는 MySQL
    Connector/J에서는 같은 테이블을 가리키는 외래 키들이 대신 만든 키 하나를 나눠 가졌다. 기본 키의 앞 열을 가리키는 외래 키의 참조 키는 전처럼 그 기본 키다
    (서버가 알려 주는 키, MySQL·MariaDB `UNIQUE_CONSTRAINT_NAME` = `PRIMARY`).
- **MySQL 8.4.** 서버 기본값 `restrict_fk_on_non_standard_key = ON`은 키의 앞 열이나 UNIQUE가 아닌 인덱스를 가리키는 외래 키를 만들지 않는다(6125).
  스크립트는 원본의 정의를 그대로 쓰므로 그 서버에서는 이 변수를 끈 세션에서 실행해야 한다. 스크립트는 서버 설정을 바꾸지 않는다.
- 확인(MariaDB 11.8, MySQL 8.4(MySQL Connector/J 9.7.0), PostgreSQL 17, SQL Server 2022, 사설 작업 공간의 앱 사본, 앱 안 시험 에이전트). MariaDB·MySQL
  `chr_618a` → `chr_618b`: 기본 키의 앞 열(`c1(a) → p1(a)`), UNIQUE가 아닌 인덱스의 앞 열(`c2(x) → p2(x)`, 두 열 `c3(x, y) → p3(x, y)`), 보통 외래 키
  (`c4(u) → p4(u)`, UNIQUE `uq_p4_u`)는 대상에 없음. `c5(k)`는 원본 `p5(a)`, 대상 `p5(b)`(인덱스 `ix_p5_ba(b, a)`). `p6`의 인덱스 `ix_p6`이 원본 `(x, y)`,
  대상 `(x, w)`이고 양쪽의 `c6(x) → p6(x)`가 그 앞 열을 가리킴. PostgreSQL `chr_618`의 `r1` → `r2`: `c9(x, y) → p9(b, a)`가 대상에서 `p9(a, b)`.
  고치기 전은 같은 앱에서 origin/command(`8913ad7cc1`)의 비교 코드로 만든 스크립트를 서버의 클라이언트(`mariadb --force`, `mysql --force`, `psql`)로 문장마다
  실행했다. MySQL은 두 스크립트 모두 `restrict_fk_on_non_standard_key`를 끈 세션에서 실행했다(위).

| 경우 | 고치기 전 | 고친 빌드 |
|---|---|---|
| 기본 키의 앞 열 `fk_c1_p1` | 원본에만, `REFERENCES p1 (a, b)` 1239 | 원본에만, `REFERENCES p1 (a)` |
| UNIQUE가 아닌 인덱스의 앞 열 `fk_c2_p2`·`fk_c3_p3` | 원본에만, `fk_c3_p3`은 `REFERENCES p3 (x)` 1239 | 원본에만, `REFERENCES p3 (x, y)` |
| 보통 외래 키 `fk_c4_p4` | 원본에만, 실행됨 | 같은 글 |
| 같은 키의 다른 열 `fk_c5_p5` | 차이 없음(둘 다 `k->p5(a,b)`), 대상은 `p5(b)` 그대로 | 다름 `k->p5(a)` / `k->p5(b)`, 지우고 `REFERENCES p5 (a)` |
| 외래 키가 기대는 인덱스 `ix_p6` | 인덱스 지우기 1553, 만들기 1061 | `fk_c6_p6`을 먼저 지우고 인덱스 뒤에 다시 만듦 |
| PostgreSQL 다른 순서 `fk_c9_p9` | `REFERENCES p9 ()` 구문 오류, 외래 키를 잃음 | `REFERENCES p9 (b, a)` |

  고친 빌드의 스크립트는 쿼리 창에서 실행 실패 0, 대상 `KEY_COLUMN_USAGE`의 외래 키 열·참조 열(PostgreSQL `pg_get_constraintdef`)이 원본과 같고, 다시 연결한
  뒤 다시 비교하면 차이 없음. 고치기 전 스크립트로는 다시 비교해도 `fk_c1_p1`·`fk_c3_p3`·`ix_p6`이 남았다. 보통 외래 키의 비교(PostgreSQL `n1` → `n2`,
  SQL Server `chr_618a.dbo` → `chr_618b.dbo`: 원본에만 있는 외래 키, 규칙이 다른 외래 키, 참조 열이 다른 외래 키, 참조 열로 시작하는 인덱스가 바뀜)는 고치기 전
  비교 코드와 고친 빌드의 스크립트가 바이트 단위로 같다(SHA-256 같음).
- **한계.** 키의 앞 열만 가리키는 외래 키는 그 열로 시작하는 키·인덱스가 바뀌면 다른 인덱스가 남아 서버가 받아 줄 때도 지우고 다시 만든다. 그 키·인덱스를
  아주 지우는 스크립트에서 원본에 없는 그 외래 키는 위 "참조되는 키의 외래 키"처럼 주석과 함께 지우기만 한다.

### ALTER TABLE이 없는 대상의 키 (2026-12-26, 결함 731)

- 증상: 대상이 SQLite면 스크립트가 기본 키·UNIQUE·외래 키를 `ALTER TABLE … ADD …`로 써서 SQLite가 구문 오류로 거절했다. SQLite가 키로 만든 인덱스
  (`sqlite_autoindex_…`)도 일반 인덱스로 읽어, SQLite가 거절하는 `CREATE/DROP INDEX sqlite_autoindex_…`를 썼다.
- 원인: `SchemaScriptGenerator.addKey`·`addForeignKey`·`addOwnForeignKey`가 대상을 보지 않고 표준 문장을 썼다. 방언은 이미 답을 갖고 있다
  (`SQLDialect.supportsAlterTableStatement`).
- 고친 것: 방언이 `ALTER TABLE`을 지원하지 않는 대상(SQLite·LibSQL·D1, Hive, Databricks, CUBRID 샤드)만 다른 길로 간다. 판단과 키 만들기는 테이블 복사(결함 729)와 함께
  쓰는 `SQLCreateTableKeys`에 있다. 다른 대상의 스크립트는 한 글자도 바뀌지 않는다.

| 대상의 객체 | 스크립트 |
|---|---|
| 새 테이블의 기본 키·UNIQUE | 대상의 키 관리자로 같은 명령 컨텍스트에 만들어 `CREATE TABLE` 안에 |
| 새 테이블의 외래 키 | 새 테이블을 모두 만든 뒤 외래 키 관리자로 넣고, 참조되는 테이블부터 씀. 서로 참조하면 SQLite는 뒤에 만드는 테이블도 참조하고, 다른 대상은 주석 |
| 참조 테이블·열이 대상에 없거나, 있는 참조 테이블의 그 열에 고유 키가 없거나, 관리자가 만들 수 없는 키(Hive의 외래 키) | 주석 `script_cannot_create`. 고유 키가 없는 열을 가리키면 SQLite는 만들기는 받지만 외래 키를 검사하는 연결에서 두 테이블의 변경을 거절한다 |
| 있는 테이블에 원본에만 있는 키 / 대상에만 있는 기본 키·UNIQUE / 다른 키 | 주석(`script_cannot_create` / `script_cannot_drop` / `script_cannot_change_key`). 대상의 키는 그대로 |
| 대상에만 있는 외래 키 | 전처럼 SQLite 관리자의 테이블 다시 만들기. 한 테이블의 외래 키는 한 번에 지움(따로 지우면 뒤의 문장이 앞에서 지운 키를 되살렸다). 관리자가 거절하면 주석과 그 까닭 |
| 기본 키·UNIQUE의 열 지우기, 기본값 없는 NOT NULL 열 더하기(SQLite) | 주석 |
| 드라이버가 문장을 쓰지 않는 NOT NULL·DEFAULT 변경 | 주석 `script_cannot_change_column`(전에는 말없이 빠짐) |

- 키 이름: 관리자는 언제나 이름을 쓴다. 같은 종류 DB에서 정의가 선언한 이름은 그대로, 나머지는 `<테이블>_pk`, `_uk`, `_fk`(둘째부터 번호)다.
- SQLite의 UNIQUE 읽기: 드라이버는 UNIQUE 제약을 `sqlite_autoindex_…` 인덱스로만 알려 준다. 비교기는 그 인덱스를 UNIQUE로 읽는다
  (`GenericMetaModel.isKeyIndex`, 아래 "SQLite가 키로 만든 인덱스").
- 하지 않은 것: 있는 테이블을 새로 만들어 키를 더하기(만들기·복사·이름 바꾸기)는 새 기능이다.
- 확인: PostgreSQL·SQL Server·MariaDB·Oracle·SQLite 원본(기본 키, 복합 키, UNIQUE, 고유 인덱스, 외래 키와 그 규칙, 자기 참조, 서로 참조, identity)을 빈 SQLite 파일과 일부만
  채운 파일에 비교해 10개 스크립트를 만들고 쿼리 창에서 실행했다. 고치기 전에는 SQLite가 문장의 44~70 %를 거절했고(예: PostgreSQL → 빈 파일 32개 중 20개) 이제 거절이 없다.
  키는 다른 연결에서 `PRAGMA table_info`·`index_list`·`foreign_key_list`·`foreign_key_check`로 읽어 원본과 맞춰 보았고, 있던 행은 그대로다. 다른 대상(PostgreSQL·
  SQL Server·MariaDB·Oracle, 원본 다섯 가지, 빈 대상과 일부 대상, 40쌍)의 스크립트는 고치기 전과 바이트까지 같다.
- 다시 비교하면 남는 것: 위의 주석 항목, 그리고 SQLite가 형식의 일부로 다루지 않는 문자열 형식의 길이(`varchar(10)`). 인덱스 열의 `DESC`와 UNIQUE 열·고유 인덱스를 가리키는 외래 키도
  남았는데 읽기를 고쳤다(작업 744, [sqlite-metadata.md](sqlite-metadata.md)).
- 확인하지 못한 것: Hive, Databricks, CUBRID 샤드는 서버가 없어 관리자 코드로만 판단했다.

### 열의 문자 집합과 정렬 규칙 (2026-12-27, 작업 881)

- 증상: 새 테이블과 더한 열의 문자 열이 알리지 않고 대상의 기본 정렬 규칙으로 만들어졌다. 다시 비교해도 같다고 나왔다.
  - SQL Server: `Korean_Wansung_CI_AS`인 `varchar`가 라틴 데이터베이스에서 그 기본값이 되어 `가`가 오류 없이 `?`로 저장되었다.
  - MySQL·MariaDB: `utf8mb4` 열이 `latin1` 데이터베이스에서 `latin1`이 되어 엄격 모드에서 `가`를 넣으면 거부되었다(1366). 참조되는 열이 원본과 같으면
    외래 키도 만들어지지 않았다(MySQL 3780, MariaDB errno 150).
- 원인: `defineColumn`이 이름·형식·NOT NULL·기본값·자동 생성만 옮겼다.
- 새 열(같은 종류 DB): 원본의 정렬 규칙을 넣는다(`defineCollation`).
  - MySQL·MariaDB는 늘 `CHARACTER SET … COLLATE …`를 쓴다. 스크립트를 실행하기 전에 대상의 기본값이 바뀌어도 맞다. 생성 열도 같다.
  - SQL Server는 대상 데이터베이스의 기본값과 다를 때만 `COLLATE`를 쓴다. 대소문자나 악센트 구분만 달라도 쓴다.
  - 문자가 아닌 열이 문자 열이 되는 형식 변경에도 넣는다.
- 대상에 없는 정렬 규칙: 주석을 남긴다. MySQL과 MariaDB는 서로 없는 것이 있다. 그때 같은 문자 집합의 기본 정렬 규칙을 쓰고, 문자 집합도 없으면
  (`gb18030`은 MariaDB에 없다) 대상의 기본값을 쓴다. `utf8_…`와 `utf8mb3_…`은 같은 것으로 본다. 두 서버 모두 `utf8_general_ci`를 받아 `utf8mb3_general_ci`로
  저장한다. 앱이 읽어 둔 목록으로 판단하므로 더 묻는 것은 없다.

  | 원본의 정렬 규칙 | 대상 | 결과 |
  |---|---|---|
  | `utf8mb4_uca1400_*`, `*_nopad_*` | MySQL 8.4 | 없음 |
  | `utf8mb4_0900_ai_ci`, `_as_cs`, `_bin` | MariaDB 11.8 | 같은 이름으로 있음 |
  | `utf8mb4_ja_0900_*`, `utf8mb4_zh_0900_*`, `gb18030_*` | MariaDB 11.8 | 없음 |

- 이미 있는 열: "정렬 규칙" 차이로 나온다. 대상에 없는 이름이라 바꿀 수 없는 차이는 스크립트를 실행한 뒤에도 남는다.
  - MySQL·MariaDB: `MODIFY COLUMN`으로 바꾼다. 길이를 줄이는 형식 변경처럼 문장을 그대로 쓰고, 문자 집합이 바뀌면 주석을 더한다.
    - 새 문자 집합에 없는 문자가 있으면 엄격 모드는 거부하고(1366), 아니면 `?`가 된다.
    - 인덱스가 3072바이트를 넘게 되면 MySQL은 거부한다(1071). MariaDB는 고유하지 않은 인덱스를 알리지 않고 앞 768자로 줄인다.
    - 외래 키가 걸린 열은 양쪽 끝 모두 거부되므로(MySQL 3780, MariaDB 1832·1833) 형식을 바꿀 때처럼 외래 키를 먼저 지우고 다시 만든다.
  - SQL Server: 문장 없이 주석만 남긴다. 열에 인덱스가 있으면 서버가 거부한다(5074).
- 다른 종류 DB: 정렬 규칙의 이름이 통하지 않아 대상의 기본값을 쓰고, 문자 열이 있는 테이블마다 주석 하나를 남긴다.
- 남은 것: 새 테이블의 기본 문자 집합은 대상 데이터베이스의 것이라 나중에 더하는 열에 쓰인다.
- 확인: MySQL 8.4와 MariaDB 11.8의 네 방향, SQL Server 2022 안의 두 스키마에서 스크립트를 실행하고 열의 정렬 규칙을 서버에서 읽었다. 바뀐 열의 `é`는 그대로이고,
  새 열에 넣은 `가`도 그대로 읽힌다. 다시 비교하면 서버가 거부한 문장, 대상에 없는 이름, SQL Server의 이미 있는 열만 남는다. SQL Server가 모르는 정렬 규칙은
  서버가 하나뿐이라 앱이 읽어 둔 목록을 줄여 확인했다. PostgreSQL과 MySQL 사이의 주석은 양쪽 방향에서 확인했다. 옛 서버(`utf8_…`로 알려 주는)는 시험하지 못했다.

### PostgreSQL과 SQLite의 열 정렬 규칙 (2026-12-28, 작업 884)

- 증상: 원본의 `COLLATE "C"`(PostgreSQL)와 `COLLATE NOCASE`(SQLite)가 새 테이블과 더한 열에서 알리지 않고 빠졌다. 저장되는 글은 같지만 정렬과 비교가 달라지고,
  SQLite에서는 UNIQUE가 받는 값도 달라진다. 이미 있는 열의 차이도 나오지 않았다. PostgreSQL은 `varchar(10) COLLATE "C"`를 `varchar(30)`으로 바꾸는 문장이
  정렬 규칙을 기본값으로 되돌렸다(디자이너와 속성 창에서도 같다).
- 원인: 두 열은 정렬 규칙을 알려 주지 않았다(`DBSAttributeCollation`). SQLite의 모델은 그것을 읽지도 않았다.
- 새 열과 이미 있는 열은 위 "열의 문자 집합과 정렬 규칙"의 규칙을 따른다. 다른 점:

  | | PostgreSQL | SQLite |
  |---|---|---|
  | 새 열 | 형식의 정렬 규칙과 다를 때 `COLLATE`를 쓴다 | `BINARY`가 아닐 때 `COLLATE`를 쓴다 |
  | 이미 있는 열 | `ALTER COLUMN … TYPE … COLLATE …`. 형식을 바꾸는 문장도 `COLLATE`를 쓴다 | 바꾸는 문장이 없어 주석만 남긴다 |
  | 대상에 없는 이름 | `default`를 쓰고 주석을 남긴다 | `BINARY`를 쓰고 주석을 남긴다 |

- PostgreSQL
  - 이름은 `pg_catalog`, 열의 스키마, 다른 스키마의 순서로 찾는다. 다른 인코딩의 것은 건너뛴다. `pg_catalog` 밖의 것은 스키마와 함께 쓴다. 전에는 이름만 써서
    `search_path`에 없는 스키마의 것은 실행할 수 없었다.
  - 도메인의 정렬 규칙처럼 형식이 주는 것은 쓰지 않는다. 형식과 다르면 `default`도 쓴다(형식만 바꾸는 문장에는 쓰지 않는다).
  - 속성 창에서도 있는 열의 정렬 규칙을 바꿀 수 있다.
  - 형식을 바꿀 때처럼 서버가 인덱스를 다시 만들고, 그 열을 쓰는 뷰가 있으면 거부한다.
- SQLite
  - pragma에 없어서 저장된 CREATE TABLE 글에서 읽는다(`SQLiteTableDefinition.getCollations`). 기본값이나 CHECK 식 안의 `COLLATE`는 열의 것이 아니다. 여럿이면 마지막 것이다.
  - 이름을 묻는 때에만 테이블마다 한 번 읽는다. 탐색기와 디자이너는 더 읽지 않는다.
  - 앱이 등록한 정렬 규칙(`BINARY`, `NOCASE`, `RTRIM` 밖의 것)은 연결이 몰라서 열을 만들 수 없으므로 대상에 없는 이름으로 본다.
- 데이터 전송이 만드는 새 테이블도 원본의 것을 갖는다([swing-data-transfer.md](swing-data-transfer.md) "새 열의 문자 집합과 정렬 규칙").
- Oracle: 열의 정렬 규칙은 `MAX_STRING_SIZE=EXTENDED`에서만 정할 수 있다. 시험 서버는 `STANDARD`라 열을 만들 수 없어(ORA-43929) 옮기는 것을 만들지 않았다. 그런 서버에서는
  여전히 알리지 않고 잃는다.
- 확인: PostgreSQL 17의 두 스키마와 두 데이터베이스, SQLite 파일 둘에서 스크립트를 실행하고 정렬 규칙을 서버에서 읽었다. `C`, `POSIX`, ICU, 사용자가 만든 것, 배열, 도메인,
  UNIQUE, 인덱스가 있는 열을 넣었다. 다시 비교하면 대상에 없는 이름과 SQLite의 이미 있는 열만 남는다. 속성 창은 눌러 보지 않았다. 파티션과 외부 테이블은 시험하지 못했다.

### SQLite의 저장된 정의 (2026-12-28, 작업 960)

- 증상: 두 SQLite 파일을 비교해 새 테이블을 만들면 형식의 길이, CHECK, 생성 열, AUTOINCREMENT, STRICT, WITHOUT ROWID, `ON CONFLICT`, `DEFERRABLE`이 빠졌다. AUTOINCREMENT와 생성 열에만
  "드라이버가 자동 생성을 여기서 설정할 수 없습니다" 주석이 있었고, 나머지는 알리지 않았다.
- 원인: pragma에 없는 것이라 모델이 모른다. 스크립트는 모델로 CREATE TABLE을 만들었다.
- 고침: SQLite가 저장한 원본의 글(`sqlite_master.sql`)로 만든다. 주석, 따옴표, 제약 조건의 이름도 원본 그대로다.

| 대상 | 스크립트 |
|---|---|
| 새 테이블 | 원본의 글. 이름은 그대로 두고, 스키마가 필요한 대상에서만 바꾼다. SQLite는 `IF NOT EXISTS`, `TEMP`, 스키마를 글에 저장하지 않고, 바꾼 이름은 저장한다 |
| 대상에 만들 수 없는 외래 키, 대상이 모르는 정렬 규칙 | 글에서 그 절만 빼고 전처럼 주석을 남긴다 |
| 원본에도 참조 테이블이 없는 외래 키 | 그대로 둔다. SQLite가 받는다 |
| 있는 테이블에 더하는 열 | 원본의 글에서 그 열의 정의. 키(PRIMARY KEY, UNIQUE, REFERENCES)는 빼고 전처럼 주석을 남긴다 |
| 더하는 STORED 생성 열 | 주석. SQLite는 VIRTUAL 생성 열만 더한다 |
| 가상 테이블(fts5, rtree 등) | 원본의 문장을 주석으로. 대상 연결에 모듈이 없을 수 있다 |
| 가상 테이블의 내부 테이블 | 비교하지 않는다(아래 "SQLite 가상 테이블의 내부 테이블") |
| 글을 읽을 수 없는 테이블·열 | 모델로 만들고 "저장된 정의를 읽을 수 없습니다" 주석 |

- 구조: `SchemaScriptGenerator`가 원본을 `SQLTableManager.OPTION_STORAGE_SOURCE`(테이블)와 `SQLTableColumnManager.OPTION_SOURCE_COLUMN`(열)으로 준다. 글을 읽고 고치는 것은
  `SQLiteTableManager`·`SQLiteTableColumnManager`와 `SQLiteTableDefinition`이다.
- `sqlite_sequence`의 행은 시퀀스로 비교하지 않는다. AUTOINCREMENT 열의 값이고 테이블과 함께 생기고 없어진다. 전에는 스크립트가 SQLite에 없는 `DROP SEQUENCE`를 썼다.
- 데이터 전송이 만드는 테이블은 모델로 만든다. 열을 빼거나 형식을 바꿀 수 있어서 원본의 글을 쓸 수 없다. 위의 것들은 전송에서 빠진다.
- 남은 것
  - 더하는 열의 CHECK나 식이 뒤에 더하는 열을 쓰면 SQLite가 거부한다.
- 확인: SQLite 3.54.1의 두 파일. 새 테이블 15개와 더하는 열 11개의 스크립트를 실행해 저장된 글을 원본과 맞추고, 넣은 값이 CHECK·STRICT·AUTOINCREMENT·생성 열을 따르는지 봤다. 빈칸·예약어·한글
  이름, 이름을 바꾼 테이블, `CREATE TABLE … AS`, 서로 참조하는 테이블, 정렬 규칙 `KOREAN`, fts5와 rtree를 넣었다. SQLite와 PostgreSQL 사이의 스크립트는 저장된 글을 쓰지 않는다.
  Cloudflare D1은 서버가 없어 보지 못했다.

### SQLite에서 알리기만 하는 차이 (2026-12-28, 작업 960)

- 증상: 두 SQLite 파일에 있는 같은 이름의 테이블이 아래 것만 다르면 같다고 나왔다.
- 원인: 모델에 없는 것이다. 형식은 길이 없이 읽고(`DECIMAL(10,2)` → `DECIMAL`. 글자 열의 길이는 작업 1060부터 읽는다), 생성 열은 식 없이 "자동 생성"으로만 안다.
- 고침: 저장된 글에서 읽어 비교하고, 스크립트에는 주석만 쓴다.

| 다른 것 | 결과의 이름 | 비교하는 방법 |
|---|---|---|
| 형식의 길이와 소수 자릿수, 형식 없는 열과 `ANY` 열 | 형식 | 선언한 형식의 글. 공백과 대소문자는 보지 않는다 |
| 생성 열의 식, STORED와 VIRTUAL | 생성 식 | 식의 글을 아래처럼 |
| CHECK | CHECK | 테이블의 CHECK와 열의 CHECK를 함께 모아 짝짓고, 짝이 없는 식만 보인다. 이름은 보지 않는다. 한쪽에만 있는 열의 CHECK는 그 열과 함께 옮긴다 |
| STRICT, WITHOUT ROWID | 옵션 | 순서는 보지 않는다 |

- 식은 공백, 주석, 따옴표 밖의 대소문자, 바깥 괄호를 걷고 비교한다. 뜻이 같아도 다르게 쓴 식(`a > 0`과 `0 < a`)은 다르다고 나온다.
- 주석만 쓰는 이유: 길이, 생성 식, 옵션은 SQLite에서 테이블을 다시 만들어야 바뀐다. CHECK는 `ALTER TABLE`로 바꿀 수 있는 버전도 있지만, 있는 행이 어기면 실패하고 버전마다 달라 사용자에게 맡긴다.
- 두 SQLite 사이에서만 비교한다. 다른 종류와 비교할 때는 전과 같다.
- 구조: `SQLiteTable`과 `SQLiteTableColumn`의 숨은 속성(`tableOptions`, `checkConditions`, `declaredType`, `generationExpression`, `generationStored`)을 `SchemaComparer`가 이름으로 읽는다.
  속성이 없는 드라이버에는 이 차이가 없다. 테이블마다 글을 한 번 읽는다.
- 글을 읽지 못하면 비교가 그 이유로 실패한다. 읽지 못한 테이블을 같다고 하지 않는다.
- 한쪽만 글을 풀 수 있으면(가상 테이블이거나 모르는 문장) "정의가 다름"으로 나온다. 모르는 문장은 로그에도 경고를 남긴다. 양쪽 다 풀 수 없으면 비교하지 않는다.
- 남은 것: `ON CONFLICT`, `DEFERRABLE`, 기본 키의 `DESC`, 가상 테이블의 인자만 다른 것은 나오지 않는다.
- 확인: SQLite 3.54.1의 두 파일. 위의 것이 다른 테이블 9개가 모두 나오고, 쓴 모양만 다른 테이블 7개(따옴표 안의 괄호와 공백, 이름만 다른 CHECK, 열과 테이블로 자리만 다른 CHECK, 한글 이름)는 같다고
  나온다. PostgreSQL과 SQLite의 비교에는 이 차이가 없다.

### SQLite 가상 테이블의 내부 테이블 (2026-12-28, 작업 1031)

- 증상: 원본의 fts5 테이블이 `content = '…'`로 만들어져 `fx_content`가 없으면, 대상의 `fx_content`가 "대상에만 있음"으로 나왔다. 그것을 골라 스크립트를 실행하면 남아 있는 가상 테이블
  `fx`를 읽을 수 없게 되고 그 데이터가 사라졌다.
- 고침: 가상 테이블의 내부 테이블을 비교하지 않는다. SQLite가 가상 테이블과 함께 만들고 지우는 것이라 따로 옮길 것이 없다. 다른 종류의 DB와 비교할 때도 같다.
- 내부 테이블인지는 SQLite가 답한다: `pragma_table_list`의 종류가 `shadow`다. 테이블 목록을 읽는 질의에서 함께 읽는다(`SQLiteTable.isShadowTable`). 이름만 비슷한 보통 테이블은 `shadow`가 아니므로 비교한다.
- 모르는 경우: SQLite 3.37보다 앞의 버전에는 이 pragma가 없고, 가상 테이블의 모듈이 없는 연결은 `table`이라고 답한다. 그때는 내부 테이블도 보통 테이블처럼 나온다.
- 탐색기에서 지울 때는 `DROP TABLE IF EXISTS`를 쓴다. 가상 테이블과 함께 골라 지우면 가상 테이블이 먼저 지워지며 함께 없어지기 때문이다.
- 한쪽의 내부 테이블과 이름이 같은 보통 테이블이 다른 쪽에 있으면 그 테이블은 한쪽에만 있는 것으로 나온다. 원본에만 있으면 대상에서 그 이름을 쓸 수 없으므로 만들지 않고 주석을 쓴다.
- 확인: SQLite 3.54.1의 두 파일. 원본의 `fx`가 `content = 'src'`이고 대상의 `fx`는 아닐 때 내부 테이블이 나오지 않고, 나온 스크립트를 실행한 뒤에도 `fx`가 읽힌다. fts5와 rtree의 내부 테이블이
  나오지 않고, 이름이 `my_content`·`my_data`·`my_docsize`인 보통 테이블은 나온다. 모듈이 없는 가상 테이블 `v`의 `v_content`는 보통 테이블로 나온다. 가상 테이블과 내부 테이블을 함께 지우는
  문장이 모두 실행된다. 3.37보다 앞의 버전은 실행해 보지 못했다(번들 드라이버의 SQLite가 3.54.1이다).

### 인덱스의 조건 (2026-12-28, 작업 1029)

부분 인덱스(PostgreSQL·SQLite의 `WHERE`, SQL Server의 필터된 인덱스)와 SQLite의 식 인덱스다.

- 증상: 조건만 다른 인덱스가 "같음"이었다. 스크립트는 SQLite끼리와 다른 종류의 DB 사이에서 인덱스를 조건 없이 만들었고, 고유 인덱스면 원본에 있는 행을 대상이 거부했다. SQLite의 식은 빠져
  `(a, lower(b))`가 `(a)`로, `(lower(b))`가 `()`로 나갔다. PostgreSQL끼리와 SQL Server끼리의 스크립트는 서버의 글을 써서 맞았다.
- 비교: 두 서버가 저장한 글을 견준다. 공백과 바깥 괄호만 다르면 같다. 차이는 "조건"으로 나온다. SQL Server는 조건을 자기 모양(`([a]>(1))`)으로 바꿔 저장하므로 친 모양이 달라도 같다.
  다른 종류의 DB 사이에서는 글을 견줄 수 없어, 한쪽에만 조건이 있을 때 다르다고 한다.
- 이름이 다른 인덱스를 정의로 짝지을 때도 같은 종류의 DB면 조건을 본다.
- SQLite 인덱스의 열은 저장된 글에서 읽어 식, 정렬 규칙, 방향까지 견준다. 다른 종류의 DB와 비교할 때는 모델에 없는 식이 있을 때만 글을 쓴다.
  공백과 바깥 괄호는 식에서만 뺀다. 열 이름은 대소문자만 빼고 그대로 견준다: `a - b`라는 이름의 열과 식 `a-b`는 다른 인덱스다.

| 스크립트 | 문장 |
|---|---|
| 같은 종류의 DB | 원본의 `CREATE INDEX` 글 |
| 다른 종류의 DB, 조건이 있는 인덱스 | 인덱스와 조건을 알리는 주석. 고유 인덱스면 조건 없이 만들 때 원본의 행을 거부할 수 있다고 쓴다 |
| 다른 종류의 DB, 식이 있는 인덱스 | 만들 수 없다는 주석 |
| 대상에 이미 있는 인덱스를 위의 주석으로 바꿀 때 | 대상의 인덱스를 지우지 않는다 |

- 구조: 조건은 드라이버 속성 `predicateExpression`을 이름으로 읽는다. PostgreSQL에는 전부터 있고(`PostgreIndex`), SQL Server는 목록을 읽는 질의에 이미 있는 `filter_definition`을,
  SQLite는 저장된 글에서 읽은 조건을 숨은 속성으로 내놓는다. SQLite의 열과 식은 `keyParts`이고, 어느 것이 식인지는 `keyExpressions`다(`SQLiteTableIndex`, `SQLiteTableDefinition.parseIndex`).
- SQLite 인덱스에 글이 생겨 탐색기에서 인덱스의 CREATE 문을 만들 수 있다. 키 때문에 SQLite가 만든 인덱스에는 글이 없어 그렇다는 주석이 나온다.
- 확인: PostgreSQL, SQL Server, SQLite의 스키마 둘씩. 조건만 다른 인덱스 4개가 나오고, 모양만 다르게 친 인덱스는 나오지 않고, 스크립트를 실행하면 같아진다. 부분 고유 인덱스가 있는 새 테이블이 원본이 받는
  행을 모두 받는다. PostgreSQL → SQLite·MySQL, SQL Server → SQLite, SQLite → PostgreSQL·SQL Server에서 조건이 있는 인덱스는 만들지 않고 주석이 나오며 대상의 인덱스가 남는다.

### 생성 열과 다른 종류의 DB (2026-12-28, 작업 1030)

- 증상: SQLite와 PostgreSQL의 생성 열(`g int AS (a * b)`)이 다른 종류의 DB로 가는 스크립트에서 IDENTITY나 AUTO_INCREMENT가 되었다. SQL Server·MySQL·Oracle은 한 테이블에 그런 열을 하나만 받아
  새 테이블이 만들어지지 않았고, PostgreSQL에서는 식의 값 대신 번호가 들어갔다. MySQL·SQL Server의 생성 열은 말없이 보통 열이 되었고, Oracle의 것은 식을 기본값으로 알렸다.
- 원인: 두 드라이버의 `isAutoGenerated`는 identity와 생성 열에 모두 참이고, 생성 열이라고 따로 알려 주는 속성을 비교가 보지 않았다.
- 고침: 다른 종류의 DB에는 보통 열로 만들고, 원본의 식을 주석으로 쓴다. 식은 원본의 SQL이라 옮기지 않는다.
- 비교: 다른 종류의 DB와는 생성 열을 identity가 아닌 열로 보고, 식의 차이는 알리지 않는다. 한쪽만 생성 열이어도 차이로 나오지 않는다: 스크립트로 없앨 수 없어 비교할 때마다 남는다.
- 구조: 식은 `DBSAttributeGenerated.getGenerationExpression`으로 읽는다. Firebird의 식만 드라이버 속성 `computedDefinition`을 이름으로 읽는다. 같은 제품끼리는 아래 "같은 제품의 생성 열"이다.
- 데이터 전송이 만드는 테이블은 자동 생성을 옮기지 않으므로 전부터 보통 열이다.
- 남은 것: 이 속성이 없는 드라이버의 생성 열은 전과 같다.
- 확인: SQLite·PostgreSQL·MySQL·SQL Server·Oracle을 원본으로, 이 다섯을 대상으로(Oracle 대상은 SQLite에서 오는 것만) 새 테이블의 스크립트를 실행하고 다시 비교했다. 더하는 열과 이미 있는 보통 열은 SQLite → PostgreSQL로 봤다.

### rowversion과 다른 종류의 DB (2027-01-02, 작업 1046)

- 증상(26.6.0까지): SQL Server의 `rowversion` 열(서버와 드라이버가 부르는 이름은 `timestamp`)이 다른 제품에서 말없이 보통 열이 되었다: PostgreSQL `bytea`, MySQL·MariaDB `BINARY(8)`, Oracle·SQLite `BLOB`.
  원본에서는 서버가 행이 바뀔 때마다 새 값을 쓰지만 대상에서는 아무도 쓰지 않는다. 이 열로 바뀐 행을 찾거나 동시 수정을 막는 프로그램은 대상에서 오류 없이 잘못 움직인다.
- 고침: 형식은 그대로 두고, 새 테이블과 새 열에 생성 열처럼 주석을 쓴다. 무엇이 그런 형식인지는 원본의 방언이 안다(`SQLDataTypeConverter.getCopiedType`).
- `NOT NULL`도 그대로 옮긴다. 행을 넣는 쪽이 값을 주어야 한다.
- SQL Server 사이에서는 전과 같이 `timestamp`로 만들고 주석이 없다. 대상이 SQL Server이고 그 열이 `timestamp`이면 열을 바꾸지 않는다는 주석이 전과 같이 나온다.

### 같은 제품의 생성 열 (2026-12-29, 작업 853)

- 증상(26.5.1까지): 같은 제품끼리도 생성 열이 말없이 바뀌거나 문장이 거절되었고, 식이나 종류가 다른 두 열을 같다고 했다.

  | 제품 | 새 테이블과 새 열 | 식이나 종류의 차이 |
  |---|---|---|
  | SQL Server 계산 열(`PERSISTED`도) | 보통 열. 알림 없음 | 알리지 않음 |
  | PostgreSQL 생성 열 | 보통 열. 알림 없음 | 알리지 않음 |
  | Oracle 가상 열 | `DEFAULT "ID"*2`가 거절됨(ORA-00904). 상수 식은 말없이 `DEFAULT 5` | 기본값의 차이로 나오고 그 문장은 거절됨(ORA-54025) |
  | MySQL, MariaDB | 식과 종류를 옮김(작업 845) | 알리지 않음 |
  | SQLite | 원본의 글을 씀 | 알림(작업 960) |

- 지금: 다섯 제품 모두 새 테이블과 새 열에 식과 종류를 옮기고, 있는 열의 차이는 `식` 항목으로 보인다(`(a*2) STORED | (a*2)`). 한쪽만 생성 열이어도 나온다.
- **있는 열의 식과 종류는 바꾸지 않고 두 정의를 적은 주석만 쓴다.** 바꾸는 문장이 없는 서버가 많고(SQL Server, SQLite, PostgreSQL의 종류), 되는 서버에서도 저장된 값을 모두 다시 쓰거나(STORED) 보통 열의 값을
  버린다. 그 열의 다른 차이도 쓰지 않는다.
- 식은 서버가 적어 준 글로 견준다. 스키마 이름은 다른 이름처럼 대상의 것으로 바꾸어 보고, 공백과 바깥 괄호는 무시한다. MySQL과 MariaDB는 같은 식을 다르게 적으므로 서로는 종류만 견준다.
- 새 생성 열은 다른 열을 더하고 바꾼 뒤에 더한다. 식이 그 열을 읽을 수 있다.
- STORED 열을 있는 테이블에 더하면 서버가 모든 행에 값을 써서 오래 걸릴 수 있다는 주석을 쓴다. SQLite는 그런 열을 받지 않는다(전부터 있던 주석).
- 식은 같고 형식만 다르면: PostgreSQL, MySQL, MariaDB, Oracle은 형식을 바꾸고, SQL Server는 형식과 NULL 허용을 식에서 정하므로 주석을 쓴다.
- MariaDB는 생성 열에 NOT NULL을 받지 않으므로 MySQL에서 갈 때 빼고 주석을 쓴다. 두 제품 사이에서 생성 열의 NULL 허용은 견주지 않는다.
- 테이블 디자이너와 속성 탭도 같은 코드로 문장을 쓴다.

  | 제품 | 바꾸는 것 | 26.5.1까지 | 지금 |
  |---|---|---|---|
  | Oracle 가상 열 | 형식 | `MODIFY G NUMBER(12) DEFAULT "A"*2`: 거절(ORA-54025) | `MODIFY G NUMBER(12)` |
  | | NOT NULL | `… DEFAULT "A"*2 NOT NULL`: 거절 | `MODIFY G NUMBER(9) NOT NULL` |
  | | 식(기본값) | `… DEFAULT "A"*3`: 거절 | `… GENERATED ALWAYS AS ("A"*3) VIRTUAL` |
  | | 식과 NOT NULL을 함께 | 거절 | 거절(ORA-54048). 따로 저장해야 한다 |
  | SQL Server 계산 열 | 형식, NOT NULL, 식 | 서버의 문법 오류 | 지우고 다시 만들라는 이유로 거절 |
  | PostgreSQL 생성 열 | 형식 | `… TYPE bigint USING g::bigint`: 거절 | `… TYPE bigint` |

- SQLite의 생성 열도 `isGeneratedAlways`가 참이 되어 결과 그리드에서 읽기 전용이다([swing-grid-editing.md](swing-grid-editing.md) "데이터베이스가 만드는 열").
- 구조: 모델의 `DBSAttributeGenerated`에 `getGenerationExpression`, `isGenerationStored`, `setGeneration`을 두고 다섯 드라이버의 열이 구현한다. 비교는 `SchemaComparer`의 `Generation`, 스크립트는
  `SchemaScriptGenerator.keepGeneratedColumns`와 `defineColumn`이다.
- 알려진 한계:
  - 생성 열이 읽는 열의 형식을 바꾸는 문장을 PostgreSQL과 Oracle은 거절한다(ORA-54031). SQL Server에서는 문장 대신 주석을 쓴다.
  - 식이 부르는 함수는 테이블보다 뒤에 만들어진다. 대상에 함수가 없으면 서버가 테이블을 거절한다.
  - MySQL이 `_utf8mb4'it\'s'`처럼 적어 주는, 따옴표가 든 문자열의 식은 MariaDB 11.8이 거절한다(1064). `_utf8mb4`가 없으면 받는다. 오류가 나고 다른 열이 만들어지지는 않는다.
  - PostgreSQL 18의 VIRTUAL은 서버가 없어 보지 못했다.
- 확인: PostgreSQL, SQL Server, Oracle, MySQL, MariaDB, SQLite를 자기 자신과, MySQL과 MariaDB를 서로. 새 테이블, 새 열, 식·종류·한쪽만 생성 열인 차이, 형식만 다른 열, 스키마의 함수를 부르는 식(PostgreSQL)의
  스크립트를 실행하고, 계산된 값과 두 번째 비교를 보았다.

### 길이 없는 문자 형식 (2026-12-28, 작업 1054)

- 증상: SQL Server의 `varchar(MAX)`가 PostgreSQL에서 `varchar(100)`이 되었다(테이블 복사와 스키마 비교 모두). 100자가 넘는 값은 서버가 거절해(22001) 복사가 멈췄다. 끝의 공백만 넘치는 값은 PostgreSQL이
  말없이 자른다. `nvarchar(MAX)`는 길이 없는 `varchar`가 되어 문제가 없었다.
- 원인: 대상에 같은 이름의 `varchar`가 있고 원본의 길이를 모르면 `DBStructUtils.mapTargetDataType`이 정해 둔 길이 100을 붙였다. 다른 방언은 그 전에 긴 글 형식을 고르는데(`JDBCSQLDialect.convertExternalDataType`)
  PostgreSQL 방언은 그 규칙을 부르지 않는다. 같은 이름의 `character`는 길이 없이 쓰여 한 글자 열이 되었다.
- 고침: 길이가 없는 문자 열은 길이가 있어야 하는 형식 대신 대상의 긴 글 형식(`text`, 없으면 `CLOB` 같은 이름)이 된다. 그런 형식이 없으면 길이를 붙이지 않는다.
- 달라지는 것:

  | 원본 | 대상 | 전 | 지금 |
  |---|---|---|---|
  | SQL Server `varchar(MAX)`, SQLite `VARCHAR` | PostgreSQL | `varchar(100)` | `text` |
  | SQLite `CHARACTER` | PostgreSQL | `character`(한 글자) | `text` |
  | H2 `VARCHAR_IGNORECASE` | PostgreSQL | `varchar(100)` | `text` |
  | 길이 없는 문자 열 | H2 | `CHARACTER`(한 글자) | `CHARACTER LARGE OBJECT` |

  MySQL, MariaDB, SQL Server, Oracle, SQLite 대상은 전부터 길이를 지어내지 않았다(`LONGTEXT`, `nvarchar(MAX)`, `CLOB`, `TEXT`).
- 이미 `varchar(100)`으로 만든 테이블을 원본과 다시 비교하면 이제 형식의 차이로 나온다.
- 남은 것: Redshift의 `text`는 서버가 `varchar(256)`으로 만든다.

### SQLite가 키로 만든 인덱스 (2026-12-28, 작업 1039)

- 증상: SQLite에서 다른 종류의 DB로 가는 스크립트가 기본 키와 따로 `CREATE UNIQUE INDEX sqlite_autoindex_…`를 만들었고, 원본의 UNIQUE 제약은 그 인덱스로만 나왔다. 정의 글이 없는 이 인덱스 때문에
  스크립트 전체가 "definition not found" 오류로 끝나기도 했다.
- 원인: 비교기는 대상이 SQLite일 때만 이 인덱스를 키로 읽었다.
- 고침: 대상과 상관없이 키로 읽는다(`SchemaComparer.getUniqueKeys`, `getIndexes`). UNIQUE 제약은 대상에서 이름 없는 `UNIQUE (…)`가 되고, 기본 키의 인덱스는 나오지 않는다.
- 확인: SQLite에서 PostgreSQL·SQL Server·MySQL·Oracle로(기본 키, 여러 열의 기본 키가 있는 WITHOUT ROWID, UNIQUE 둘, 인덱스, 외래 키) 스크립트를 실행하고 다시 비교했다. PostgreSQL은 차이가 남지 않는다.
  나머지 셋은 길이가 없는 문자 열(`nvarchar(MAX)`, `LONGTEXT`, `CLOB`)에 UNIQUE와 인덱스를 만들지 못한다. 다른 원본과 SQLite끼리의 결과는 고치기 전과 같다.

### H2가 제약 조건으로 만든 인덱스 (2026-12-29, 작업 1097)

- 증상(26.4.4까지): H2가 대상이면 기본 키, UNIQUE, 외래 키마다 `PRIMARY_KEY_5`, `UA_INDEX_5` 같은 인덱스가 "대상에만 있음"으로 끝까지 남았다. H2가 원본이면 그 인덱스를 대상에 따로 만들었다.
  기본 키 하나에 고유 인덱스가 둘이 되고, H2에서 H2로는 이미 있는 이름이라 서버가 거절했다.
- 원인: H2는 제약 조건마다 인덱스를 만들고 이름을 제 방식으로 붙인다. 비교기는 이름이 제약 조건과 같은 인덱스만 키의 것으로 알았다.
- 고침: `GenericMetaModel.getConstraintIndexNames`가 DB가 만든 인덱스의 이름을 준다. H2는 `INFORMATION_SCHEMA.INDEXES.IS_GENERATED`로 답하고(DDL 탭이 쓰던 것과 같은 값), 다른 드라이버는 빈 목록이다.
  - 기본 키와 UNIQUE의 인덱스는 비교에 나오지 않는다. 제약 조건 자체는 전처럼 나온다.
  - 외래 키의 인덱스는 H2끼리는 나오지 않는다. 원본이 H2이고 대상이 다른 DB면 만든다. PostgreSQL처럼 외래 키에 인덱스를 만들지 않는 DB가 있어서다. 대상이 H2면 원본의 인덱스와 짝이 되고, 짝이 없으면 나오지 않는다.
- 비용: H2 테이블마다 비교 중 작은 조회가 한두 번 는다.
- 여러 열의 키는 H2의 열 순서를 읽어 비교한다(작업 1153, [generic-keys.md](generic-keys.md) "키 열의 순서").
- 남는 차이: 고유 인덱스는 MySQL과 MariaDB에서 UNIQUE 키로 읽혀 H2의 고유 인덱스와 짝이 되지 않는다.
- 확인: H2 2.2.220(메모리)로 MariaDB와 PostgreSQL에서 H2로, H2에서 그 둘과 H2로 새 테이블과 있는 테이블을 비교하고, 스크립트를 실행한 뒤 다시 비교했다. H2 1.x는 확인하지 않았다.

### SQLite의 NULL을 받는 키 열 (2026-12-28, 작업 1044)

- 증상: SQLite의 `id INTEGER PRIMARY KEY`(NOT NULL을 쓰지 않음)가 다른 종류의 DB로 가는 스크립트에서 NULL 열이 되었다. PostgreSQL과 SQL Server는 NULL인 IDENTITY 열을 거절해 테이블이 만들어지지 않았고,
  MySQL은 AUTO_INCREMENT를 붙이지 못했다. 이미 있는 테이블과 비교하면 키 열의 NOT NULL을 없애는 문장이 나왔다.
- 원인: SQLite는 NOT NULL을 쓰지 않은 키 열을 NULL이라고 알려 준다. 다른 DB의 키 열은 늘 NOT NULL이다.
- 고침: 다른 종류의 DB와는 기본 키의 모든 열을 NOT NULL로 비교하고 쓴다(`SchemaComparer.isPrimaryKeyColumn`).
- 주석: SQLite는 rowid가 아닌 키(`code TEXT PRIMARY KEY`, 여러 열의 키)에 실제로 NULL을 받는다. 대상은 그런 행을 거부하므로 열마다 주석을 쓴다(`isNullInKey`). rowid인 키는 NULL을 담지 않고
  따로 인덱스가 없어, 키의 인덱스가 있는지로 가른다.
- 남은 것: `id INTEGER PRIMARY KEY UNIQUE`처럼 rowid인 키에 UNIQUE를 또 쓰면 인덱스가 생겨, NULL을 담지 않는데도 주석이 나온다. SQLite끼리의 비교는 전과 같다.
- 확인: SQLite에서 PostgreSQL·SQL Server·MySQL·Oracle로 rowid인 키, rowid가 아닌 키, 두 열의 키를 새 테이블, 키가 있는 테이블, 키가 없는 테이블에 비교해 스크립트를 실행했다. 거절된 문장이 없고, 새 테이블은
  다시 비교해도 NULL 차이가 없다. 거꾸로 이 넷에서 SQLite로는, NULL을 받는 키만 차이로 남는다.

### 대상에 없는 외래 키 규칙 (2026-12-28, 작업 1048)

- 증상: 다른 종류의 DB로 가는 스크립트가 외래 키의 규칙을 원본대로 써서 대상이 거절했고, 외래 키가 만들어지지 않았다. MySQL은 규칙이 없는 키도 RESTRICT로 알려 주므로 SQL Server와 Oracle로는
  외래 키가 하나도 만들어지지 않았다.
- 고침: 대상이 쓰지 못하는 규칙은 NO ACTION으로 만든다(`SchemaComparer.getTargetRule`). 대상이 참조되는 행의 변경을 거부할 뿐 데이터를 잃지 않는다.

| 대상 | 쓰지 못하는 규칙 |
| --- | --- |
| SQL Server | `RESTRICT`, 자기 테이블을 참조하는 키의 모든 규칙(1785) |
| Oracle | `ON UPDATE` 전부, `ON DELETE RESTRICT`·`NO ACTION`(안 쓰면 같은 뜻)·`SET DEFAULT` |
| MySQL·MariaDB | `SET DEFAULT`. 문장은 받지만 InnoDB는 기본값을 넣지 않고 변경을 거부한다 |

- 주석: 뜻이 달라지는 규칙(`CASCADE`, `SET NULL`, `SET DEFAULT`)만 알린다. RESTRICT와 NO ACTION은 검사를 미루지 않는 한 같아서 알리지 않는다.
- 비교: 대상이 가질 수 없는 규칙은 대상이 NO ACTION이면 같다고 본다. 아니면 비교할 때마다 외래 키를 지우고 다시 만든다.
- 남은 것: SQL Server는 한 테이블에 CASCADE 같은 규칙이 두 길로 닿으면 거절하고(1785), NOT NULL 열의 SET NULL도 거절한다(1761). 스크립트는 이를 미리 알지 못한다. 다른 드라이버의 DB는 전과 같다.
- 확인: SQLite·PostgreSQL·MySQL·SQL Server·Oracle 사이의 모든 쌍에서 두 방향(DELETE, UPDATE)의 다섯 규칙(원본이 받는 것만)과 자기 테이블을 참조하는 키를 만들어 스크립트를 실행하고 다시 비교했다.
  SQL Server가 거절하는 1785(한 테이블에 CASCADE가 여러 길)만 남는다. 규칙이 다른 외래 키가 이미 있는 경우는 PostgreSQL에서 MySQL·Oracle로 봤다.

### 인덱스의 포함 열 (2026-12-28, 작업 1053)

- 증상: 다른 종류의 DB로 가는 스크립트가 인덱스의 포함 열(SQL Server, PostgreSQL의 `INCLUDE`)을 키 열로 썼다. `UNIQUE (id) INCLUDE (b)`가 `UNIQUE (id, b)`가 되어, 원본이 거절하는 중복 `id`를
  대상이 받았고 다음 비교는 두 인덱스가 같다고 했다.
- 읽기: 포함 열인지는 인덱스 열의 `included` 속성으로 안다(`SchemaComparer.getIncludedColumns`). SQL Server는 전부터 있었고, PostgreSQL은 `pg_index.indnkeyatts`(11 이상)로 채운다
  (`PostgreIndexColumn.isIncluded`, 화면에는 보이지 않음). 전에는 포함 열이 있으면 키 열의 `DESC`도 잃었다. 포함 열만 있는 인덱스(SQL Server columnstore)는 그 열이 곧 인덱스의 열이라 전과 같다.
- 쓰기: SQL Server와 PostgreSQL 11 이상에는 `INCLUDE (…)`를 쓴다. 다른 대상에는 포함 열을 빼고 만들고 인덱스마다 주석 한 줄을 쓴다. 유일성과 결과는 같고 테이블을 더 읽을 수 있다.
- 비교: 포함 열을 키 열과 따로 비교한다(`a DESC, INCLUDE (b, c)`). 포함 열을 가질 수 없는 대상과는 키 열만 비교한다. 같은 제품에서도 한쪽에서는 키, 다른 쪽에서는 포함 열인 차이가 이제 보인다.
- 전 스크립트가 만든 대상: 포함 열이 키가 된 인덱스는 다르다고 나오고 다시 만들어진다. 대상에 겹치는 값이 있으면 DROP 뒤의 `CREATE UNIQUE INDEX`가 거부되어 인덱스 없이 남으므로, DROP 앞의 주석이 확인할 열을 알린다.
- 남은 것: 포함 열이 있는 다른 DB(DB2 등)는 드라이버가 구별해 주지 않아 전과 같다.
- 남은 것: MySQL은 유니크 인덱스를 키로 읽어 주므로, 전 스크립트가 만든 유니크 인덱스는 비교할 때마다 `DROP KEY`와 `CREATE UNIQUE INDEX`로 다시 만들어지고 위의 DROP 앞 주석이 붙지 않는다.
- 확인: PostgreSQL과 SQL Server에서 서로와 MySQL·Oracle·SQLite로, 새 테이블, 전 스크립트가 만든 인덱스가 있는 대상, 거기에 `id`가 겹치는 행까지 있는 대상을 실행하고 다시 비교했다. 겹치는 행이 있으면
  모든 대상에서 유니크 인덱스만 원본에만 있는 것으로 남는다. 만든 유니크 인덱스는 겹치는 `id`를 거부한다(SQLite에는 넣어 보지 않았다). PostgreSQL끼리, SQL Server끼리의 스크립트는 전과 같다.

### 인덱스를 만들 수 없는 형식 (2026-12-28, 작업 1040)

- 증상: 길이가 없는 `text`나 `VARCHAR`는 다른 종류의 DB에서 `nvarchar(MAX)`·`LONGTEXT`·`CLOB`이 된다. 그 열의 키와 인덱스는 서버가 거부해 스크립트가 거기서 멈췄다.
- 고침: 거부될 키, 인덱스, 외래 키는 만들지 않고 주석으로 이름, 열, 대상 형식을 알린다. SQLite의 `VARCHAR(10)`은 길이를 지키므로 여기에 들지 않는다([sqlite-text-length.md](sqlite-text-length.md)). 비교할 때마다 원본에만 있는 것으로 남는다. 길이나 앞부분 길이를 지어내지 않는다.
  잘못 고른 길이는 값을 거부하거나, 유니크 키가 다른 값을 같다고 보게 한다.
  - 기본 키를 빼면 테이블에 기본 키가 없다고 같은 주석이 알린다.
  - 외래 키는 자기 열이나 참조하는 열이 그런 형식이면 뺀다. 참조할 키가 없기 때문이다.
  - 대상에 있던 키나 인덱스를 바꾸려던 것이면 대상의 것을 지우지 않고 그대로 둔다.
  - MySQL과 MariaDB는 키의 첫 열에만 `AUTO_INCREMENT`를 받는다. 그 키를 뺐으면 `AUTO_INCREMENT`도 빼고 알린다.
- 형식은 스크립트를 실행한 뒤 대상 열의 형식으로 본다. 대상 열이 이미 `nvarchar(100)`이고 형식을 바꾸지 않으면 전처럼 만든다. 서버가 거부해 형식을 바꾸지 않는 열도(아래 "언제나 거부되는 형식 변경")
  지금 형식으로 본다. 인덱스의 포함 열은 보지 않는다. SQL Server는 `nvarchar(MAX)`도 포함 열로 받는다.
- 같은 종류의 DB 사이에는 적용하지 않는다. 원본에 있는 것은 대상도 받는다.

| 대상 | 키와 인덱스를 만들지 않는 형식 (서버에서 확인) |
|---|---|
| SQL Server | `(MAX)` 형식, `text`, `ntext`, `image`, `xml`, `geography`, `geometry` |
| MySQL | `text`와 `blob` 계열, `json` |
| MariaDB | MySQL과 같지만 기본 키와 외래 키만. 인덱스와 유니크 키는 서버가 만든다 |
| Oracle | `CLOB`, `NCLOB`, `BLOB`, `BFILE`, `LONG`, `LONG RAW`, `JSON`, `XMLTYPE`, `SDO_GEOMETRY` |
| PostgreSQL | `json`, `xml`, `point`, `line`, `lseg`, `box`, `path`, `polygon`, `circle`, `xid`, `jsonpath` |

- 남은 것: 키의 길이 제한은 보지 않는다. 서버의 오류가 그대로 나온다. MySQL과 MariaDB는 3072바이트이고, MariaDB에서 `LONGTEXT`를 다른 열과 함께 쓰는 인덱스가 여기에 걸린다.
- 확인: SQLite, PostgreSQL, MySQL, SQL Server, Oracle에서 서로와 MariaDB로 새 테이블을 만들고 다시 비교했다. SQLite 원본으로는 짧은 형식의 열이 이미 있는 대상, 그 형식을 바꾸는 경우,
  키 열이 다른 경우, 외래 키의 규칙만 다른 경우도 실행했다. SQL Server의 `json`과 `vector`는 확인하지 못했다(서버에 그 형식이 없다).

### 언제나 거부되는 형식 변경 (2026-12-29, 작업 1057)

- 증상: Oracle 열을 `CLOB`으로, 인덱스가 있는 MySQL 열을 `LONGTEXT`로 바꾸는 문장이 26.5.1까지 스크립트에 나왔다. 서버가 언제나 거부하므로 스크립트가 거기서 멈췄다.
- 고침: 이런 변경은 문장 대신 열, 새 형식, 이유를 쓴 주석 한 줄(`script_column_change_refused`)을 쓰고 열의 형식과 NULL 여부를 그대로 둔다(`RefusedTypeChange`, `SchemaScriptGenerator.keepRefusedType`). 같은 종류의 DB
  사이에도 적용한다. 비교할 때마다 다른 것으로 남는다.
- MySQL과 MariaDB는 스크립트를 실행한 뒤에도 남는 인덱스만 본다. 스크립트가 지우는 인덱스는 열을 바꾸기 전에 지워지므로 이유가 되지 않는다.

| 대상 | 문장을 쓰지 않는 변경 (서버에서 확인) |
|---|---|
| Oracle | `CLOB`, `NCLOB`, `BLOB`, `BFILE`, `JSON`, `XMLTYPE`, `SDO_GEOMETRY`로 바꾸거나 이 형식을 다른 것으로 바꾸는 것(ORA-22858, 22859). `LONG`을 `CLOB`·`NCLOB`으로, `LONG RAW`를 `BLOB`으로 바꾸는 것은 받는다 |
| MySQL | 열 전체를 쓰는 인덱스나 키가 있을 때 `text`와 `blob` 계열, `json`, 공간 형식으로 바꾸는 것. 앞부분만 쓰는 인덱스는 `json`과 공간 형식만 거부한다. 식 인덱스는 막지 않는다 |
| MariaDB | 기본 키는 MySQL과 같다. 유니크 키와 열 하나인 인덱스는 막지 않는다. 여러 열의 보통 인덱스는 `tinytext`·`tinyblob`만 받는다 |
| MySQL, MariaDB | `FULLTEXT` 인덱스는 글자 형식(MariaDB는 `json`도), `SPATIAL` 인덱스는 공간 형식으로만 바꿀 수 있다 |

- 저장된 값에 달린 거부(짧은 길이, 숫자가 아닌 글)와 가장 긴 키(3072바이트)는 보지 않는다. 서버의 오류가 그대로 나온다.
- 확인: Oracle의 13개 형식 사이의 변경은 규칙과 서버의 답이 모두 같다. MySQL과 MariaDB는 인덱스가 다른 열 10개를 `longtext`, `json`(MariaDB는 `tinytext`도)으로 바꾸는 스크립트가 오류 없이 끝나고, 다시 비교하면 주석으로 남긴 열만 다르다. 인덱스를 지우기로 고르면 열이 바뀐다. PostgreSQL의 `text` 열을 Oracle의 `VARCHAR2` 열과 비교한 스크립트도 끝까지 실행된다.

### 인덱스가 있는 열 바꾸기 (2026-12-28, 작업 1040)

- 증상: SQL Server는 인덱스가 쓰는 열의 `ALTER COLUMN`을 거부한다("The index … is dependent on column", 5074). 스크립트가 거기서 멈췄다. PostgreSQL, MySQL, MariaDB, Oracle은 인덱스가 있어도 받는다.
- 고침: 대상이 SQL Server이면 보통 인덱스(비클러스터형. 유니크, 포함 열, 필터도)를 지우고, 열을 바꾸고, 대상 인덱스의 정의로 다시 만든다.
  - 테이블마다 `DROP INDEX`, 그 테이블의 모든 열 변경, `CREATE INDEX`를 이어서 쓴다. 스크립트가 멈춰도 인덱스가 없는 테이블이 하나뿐이다. 두 열이 바뀌어도 인덱스는 한 번만 다시 만든다.
  - 앞의 주석이 인덱스 이름, 오래 걸릴 수 있다는 것, ALTER가 실패해도 `CREATE INDEX`를 실행해야 한다는 것을 알린다.
  - 스크립트가 다른 이유로 지우거나 바꾸는 인덱스와 키는 이미 없으므로 여기서 다시 만들지 않는다.
  - 다시 만드는 유니크 인덱스를 참조하는 외래 키는 지웠다가 다시 만든다. 외래 키가 있으면 `DROP INDEX`가 거부된다.
- 인덱스를 잃는 것이 열을 바꾸지 않는 것보다 나쁘다. 그래서 다음은 열을 바꾸지 않고 주석으로 막는 것의 이름과 이유를 알린다. 형식과 NULL 허용만 그대로 두고 기본값과 설명은 바꾼다.
  - 정의로 다시 만들면 달라지는 인덱스: 기본 키, `UNIQUE` 제약 조건, 클러스터형, columnstore, XML, 공간 인덱스와, 정의가 담지 못하는 것이 있는 인덱스. 드라이버가 숨은 속성
    `SQLServerTableIndex.getRemakeObstacles`로 답한다. 꺼진 고유 인덱스, `PERSIST_SAMPLE_PERCENT`, 확장 속성(설명도), 전체 텍스트 인덱스의 키, 메모리 최적화 테이블, 자동으로 만든 인덱스다.
  - 새 형식으로 만들지 못할 수 있는 인덱스(`SQLServerColumnChange.canBeRemade`): 키가 될 수 없는 형식, 1700바이트를 넘을 수 있게 길어진 키, 다른 값이 같아질 수 있는 변환의 유니크 인덱스
    (`decimal(9,2)` → `decimal(9,1)`), 조건이 쓰는 열이 다른 종류의 형식이 되는 필터 인덱스, 사용자 정의 형식.
- 서버가 다른 이유로 거부할 변경도 미리 알면 열을 바꾸지 않고 인덱스를 남긴 채 이유를 주석으로 알린다. 인덱스를 지운 뒤 ALTER가 거부되면 인덱스를 잃는다. 인덱스가 없는 열도 같다.
  - 열을 쓰는 것은 드라이버가 숨은 속성 `SQLServerTableColumn.getAlterObstacles`로 카탈로그에서 읽어 답하고, 변경마다 거부되는지는 `SQLServerColumnChange.isRefusedBy`가 정한다(아래 표).
  - 스크립트가 열을 바꾸기 전에 지우는 것(외래 키, 대상에만 있는 계산 열, 지우거나 다시 만드는 뷰와 함수)은 세지 않는다. 카탈로그를 읽지 못하면 그 오류를 이유로 열을 바꾸지 않는다.
  - 변환이 없는 형식(`int` → `date` 등)은 `SQLServerColumnChange.isConversionRefused`가 답한다.
  - 외래 키의 두 열 가운데 하나를 바꾸지 않으면 다른 열도 바꾸지 않는다. 형식이 달라져 외래 키를 다시 만들 수 없다.
- `IDENTITY` 열의 `ALTER COLUMN`에는 `IDENTITY(1,1)`을 쓰지 않는다. 문법 오류로 늘 거부되었다. 열은 IDENTITY로 남는다.

| 열을 쓰는 것, 열의 성질 (`getAlterObstacles`의 이름) | 서버가 받는 변경 (서버에서 확인) |
|---|---|
| 통계(`CREATE STATISTICS`), 파티션 열, 이력 테이블의 인덱스 | 인덱스의 키와 같음 |
| `CHECK`, `sp_bindefault`로 연결한 기본값 | NULL 허용, 같은 형식의 길이와 자릿수(`(MAX)`로 바꾸는 것은 아님) |
| 외래 키의 양쪽 열 | NULL 허용 |
| 필터 통계의 조건, 계산 열, `SCHEMABINDING` 뷰와 함수, 보안 정책 | 없음 |
| `ROWGUIDCOL`, `rowversion`, 기간 열(`GENERATED ALWAYS`), 이력 테이블, 열 집합, 암호화된 열 | 없음 |
| `IDENTITY` | 정수 형식과 소수 자릿수가 0인 `numeric`. NULL 허용은 안 됨 |
| 원장(ledger) 테이블 | NULL 허용, `varchar`·`nvarchar`·`varbinary`의 길이 |
| `SPARSE`, 가림 함수(`MASKED`) | 아래 "SQL Server 열이 지키는 성질" |

  기본값 제약 조건은 필요하면 열을 바꾸는 문장이 지웠다가 다시 만들고, 자동으로 만든 통계, 트리거, 프로시저, `SCHEMABINDING`이 없는 뷰, 규칙(`sp_bindrule`)은 막지 않는다. 시스템 버전 테이블은 변경이 이력 테이블에도
  적용되므로 이력 테이블에서 열을 쓰는 것도 본다.

| 인덱스가 열을 쓰는 곳 | 서버가 인덱스를 둔 채 받는 변경 (서버에서 확인) |
|---|---|
| 키, 포함 열 | `varchar`·`nvarchar`·`varbinary`의 길이 늘리기(`(MAX)`는 아님), `NOT NULL` → `NULL` |
| 필터 조건 | 없음 |
| 클러스터형 columnstore | `int` → `bigint`, 길이 늘리기 |

- ALTER가 데이터 때문에 실패하면(값이 새 길이보다 길 때): 쿼리 창은 기본 설정에서 그 문장에서 멈추고 뒤의 `CREATE INDEX`를 실행하지 않는다. 옵션이 "건너뛰고 계속"이면 끝까지 실행되어 인덱스가 다시 생긴다.
  멈춘 뒤 다시 비교하면 원본에도 있는 인덱스는 "원본에만 있음"으로 나와 스크립트가 만들지만, 대상에만 있던 인덱스는 나오지 않는다. 그래서 주석이 `CREATE INDEX`를 실행하라고 한다.
- 다시 만든 인덱스는 `sys.indexes`와 `sys.index_columns`에서 전과 같다. `fill_factor`만 0(지정 안 함)이 100이 되고, 서버는 둘을 같게 다룬다.
- 확인: SQL Server 2022에서 테이블 11개의 인덱스로 필터, 포함 열, 내림차순, 채우기 비율, `IGNORE_DUP_KEY`, 파일 그룹, 파티션 구성표, 잠금 옵션, 특수 문자 이름, 외래 키가 참조하는 인덱스를 다시 만들고 카탈로그를
  전후로 비교했다. PostgreSQL을 원본으로도 실행했다. 표의 이유마다 열을 바꾸는
  문장을 실행하고, 스크립트가 열과 인덱스를 남기는 것을 확인했다. 전체 텍스트 인덱스와 `FILESTREAM` 열은 시험 서버에 없어 늘 거부된다고 본다. 메모리 최적화 테이블과 사용자 정의 형식은 실행하지 않았다.

### SQL Server 열이 지키는 성질 (2026-12-28, 작업 1072)

- 증상: 속성이나 스키마 비교에서 열의 형식, 길이, NULL 허용을 바꾸면 열의 동적 데이터 가림(`MASKED`)과 `SPARSE`가 말없이 없어졌다. 가림이 없어지면 보면 안 되는 사용자에게 실제 값이 보인다.
- 원인: `ALTER COLUMN`은 문장에 쓰지 않은 성질을 지우고 오류나 경고를 내지 않는다. 문장은 형식, 정렬 규칙, NULL 허용만 썼다.

| 열의 성질 | 쓰지 않은 `ALTER COLUMN` 뒤 (서버에서 확인) | 앱 |
|---|---|---|
| `ENCRYPTED` | 서버가 암호를 풀려 하고 오류(보안 enclave의 키가 아니면) | 다시 씀(작업 1212) |
| `MASKED`, `SPARSE` | 없어짐. 시스템 버전 테이블이면 이력 테이블에서도 없어짐 | 다시 씀 |
| `xml`의 스키마 컬렉션과 `DOCUMENT` | 없어짐 | 새 형식도 `xml`이면 다시 씀 |
| 정렬 규칙 | 데이터베이스의 것으로 바뀜 | 전부터 씀 |
| `NOT NULL` | NULL 허용이 됨 | 전부터 씀 |
| `IDENTITY`와 `NOT FOR REPLICATION`, 규칙과 기본값(`sp_bindrule`, `sp_bindefault`), 확장 속성, 민감도 분류, 테이블의 압축 | 그대로 | |
| `ROWGUIDCOL`, 계산 열(`PERSISTED`), 암호화된 열 | 서버가 변경을 거부함 | 스키마 비교는 주석, 속성은 서버의 오류 |

- 구조: `SQLServerTableColumn.readRepeatedAttributes`가 문장을 만들 때마다 서버에서 읽는다. 모델에 둔 옛 값으로 쓰면 그 사이에 바뀐 가림을 되돌린다. 열은 이름이
  아니라 번호(`column_id`)로 찾는다. 이름을 함께 바꾸는 저장에서는 모델의 열이 서버가 아직 모르거나 다른 열이 쓰던 새 이름을 이미 갖는다. `SQLServerTableColumnManager`의 `XmlSchemaModifier`와 `AttributesModifier`가
  `ALTER COLUMN`에만 쓴다. 순서는 형식, `COLLATE`, `SPARSE`, `MASKED`, `NULL`이고 다른 순서는 문법 오류다.
- 가림 함수는 `sys.masked_columns`의 글을 그대로 쓴다. 서버가 작은따옴표를 둘로 쓴 채 두므로 다시 둘로 쓰면 가림의 글이 달라진다.
- 열에 가림이 있는데 함수를 읽지 못하면 문장을 만들지 않는다. 속성은 오류를 보이고, 스키마 비교는 이유를 주석으로 쓴다.
- 새 형식이나 `NOT NULL`이 성질을 받지 않으면 서버가 문장을 거부하므로 잃는 것은 없다. 스키마 비교는 인덱스를 지우기 전에 알아야 하므로 `getAlterObstacles`가 두 성질을 알리고 `SQLServerColumnChange`가 답한다.

| 성질 | 새 형식 (서버에서 확인) |
|---|---|
| `default()` | 모든 형식 |
| `email()`, `partial(…)` | 문자 형식만 |
| `random(a, b)` | 두 끝이 드는 숫자 형식만. 정수 형식은 소수점이 없을 때만 |
| `datetime("Y")` | 날짜 형식. `Y`, `M`, `D`는 `time`이, `h`, `m`, `s`는 `date`가 받지 않음 |
| `SPARSE` | `text`, `ntext`, `image`, `geography`, `geometry`, `rowversion`과 `NOT NULL`은 안 됨 |

  사용자 정의 형식은 기본 형식을 모르므로 `default()`가 아니면 안 된다고 본다.
- 확인: SQL Server 2022에서 표의 성질마다 스크립트와 속성의 저장을 실행하고 `sys.columns`와 `sys.masked_columns`를 전후로 비교했다. 받지 않는 변경은 열과 인덱스가 그대로였다. 이름과 길이를 한 번에
  바꾸는 저장과 다른 열이 쓰던 이름으로 바꾸는 저장도 실행했다. 함수를 읽지 못하는 계정은 시험하지 않았다.

### SQL Server 열의 성질 (2026-12-29, 작업 1076)

- 증상: 새 테이블과 새 열에 `MASKED`, `SPARSE`, `ROWGUIDCOL`, `COLUMN_SET`, XML 스키마 컬렉션이 말없이 빠졌고, 두 열이 이것만 다르면 같다고 나왔다. 가린 값이 대상에서는 그대로 보였다. 26.5.1까지 그랬다.
- 비교: SQL Server끼리만 한다. 컬렉션은 형식의 차이(`xml(DOCUMENT [s].[x])`), 나머지는 "성질" 차이 하나로 나온다(`SchemaCompareItem.Property.ATTRIBUTES`).
- 새 테이블과 새 열: 원본의 성질을 쓴다([mssql-schema-ddl.md](mssql-schema-ddl.md) "열의 성질"). 열 집합은 희소 열이 있는 테이블에 더할 수 없어 새 열 가운데 맨 먼저 더한다.
- 있는 열: 성질마다 문장이 따로 있다(`ADD MASKED`, `ADD|DROP SPARSE`, `ADD|DROP ROWGUIDCOL`). 형식도 바뀌면 가림은 그 문장에 함께 쓴다.
- 대상만 가린 열은 그대로 두고 주석을 쓴다. 스크립트가 가린 값을 보이게 하지 않는다. 다음 비교에도 차이로 남는다.
- 다른 종류의 DB: 가림이 없으므로 가린 열마다 값이 그대로 보인다는 주석을 쓴다. 함수를 읽지 못했으면 그 오류를 쓴다.

| 서버가 거절하는 것 (서버에서 확인) | 스크립트 |
|---|---|
| `ADD SPARSE`: `NOT NULL`, 기본값, `IDENTITY`, `ROWGUIDCOL`, 받지 않는 형식, 행·페이지 압축, 클러스터형 columnstore, 그 열의 인덱스·통계·계산 열·스키마에 묶인 뷰 | 주석 |
| `DROP SPARSE`: 그 열의 인덱스·통계·계산 열·스키마에 묶인 뷰 | 주석 |
| `ADD MASKED`: 그 열의 계산 열, 그 열이 조건에 있는 인덱스·통계, 스키마에 묶인 뷰, 함수와 맞지 않는 형식 | 주석 |
| 열 집합이 있는 테이블의, 가린 희소 열 | 새 열은 `SPARSE`를 뺌, 있는 열은 주석 |
| 압축한 테이블에 더하는 희소 열 | `SPARSE`를 뺀 열과 주석 |
| 둘째 `ROWGUIDCOL` | 성질을 뺀 열과 주석. 다른 열의 것을 지우는 스크립트면 다음 비교에서 더함 |
| 있는 열의 `COLUMN_SET` | 주석 |

- 서버는 컬렉션이 있는 `xml` 열의 `MASKED`를 오류 없이 받고 버린다. 그래서 가린 `xml` 열에 컬렉션을 붙이지 않고 주석을 쓴다.
- 대상에 없는 컬렉션: 새 열은 컬렉션 없이 만들고 주석을 쓴다. 있는 열은 바꾸지 않는다. 대상의 컬렉션이 하던 검사까지 없어지기 때문이다.
- 가림이나 컬렉션을 읽지 못하면: 있는 테이블은 "읽지 못함"으로 나온다. 가림을 읽지 못한 새 테이블과 새 열은 만들지 않고 이유를 주석으로 쓴다: 가림 없이 만들면 값이 보인다. 컬렉션을 읽지 못한 것은 `xml`로 만들고 주석을 쓴다.
- 구조: 거절되는 까닭은 `SQLServerColumnChange.isSparseRefusedBy`·`isMaskRefusedBy`가 `alterObstacles`의 이름으로 답한다. 모르는 이름은 거절된다고 본다. 문장은 `SchemaScriptGenerator.changeAttributes`가 고른다.
- 확인: SQL Server 2022에서 새 테이블, 새 열, 있는 열의 스크립트를 실행하고 카탈로그가 원본과 같은지, 다시 비교하면 남는 것이 없는지 보았다. 위 표에서는 인덱스, 통계, 기본값, `NOT NULL`, 페이지 압축, 열 집합, 둘째 `ROWGUIDCOL`,
  없는 컬렉션을 스크립트로 실행했고 나머지는 서버의 답만 재었다. DDL 탭의 글을 다른 스키마에서 실행해 같은 테이블을 얻었다. PostgreSQL로 가는 스크립트의 주석을 보았다.
  읽지 못한 가림과 컬렉션은 모델의 값을 바꿔 흉내 냈다. 정의를 볼 권한이 없는 계정은 시험하지 않았다.

### 메모리 최적화 테이블 (2026-12-29, 작업 1270)

26.5.1까지는 SQL Server의 메모리 최적화 테이블을 비교하면 아무 말 없이 디스크에 놓는 보통 테이블을 만드는 문장이 나왔다. 행을 남기지 않는 `SCHEMA_ONLY` 테이블도 행을 남기는 테이블이 되었다.
한쪽만 메모리 최적화 테이블이어도 그 말이 없었고, 비교할 때마다 기본 키를 지웠다가 다시 만드는 문장이 나왔다.

SQL Server 사이:

- **새 테이블**은 원본의 `CREATE TABLE`(mssql-schema-ddl.md "메모리 최적화 테이블")을 스키마 이름만 바꿔 쓴다. 키, 인덱스, 시스템 버전 관리가 모두 그 문장 안에 있다. 외래 키는 전처럼 마지막에 더한다.
  CHECK 제약 조건은 다른 테이블처럼 만들지 않고 주석으로 알린다.
- **대상 DB에 메모리 최적화 파일 그룹이 없으면** 서버가 그 문장을 거절한다. 한 문장이라 만들다 만 테이블이 남지 않는다. 쿼리 창의 실행은 거기서 멈춘다.
- **한쪽만 메모리 최적화 테이블이거나 `DURABILITY`가 다르면** 옵션의 차이로 보이고 주석만 쓴다. 서버가 있는 테이블을 바꾸지 못한다. 그 테이블의 키와 인덱스는 만들거나 지우거나 바꾸지 않고, 열은 지우지 않는다.
  저마다 주석을 쓴다. 두 형태가 서로 갖지 못하는 키가 있어(메모리 최적화 테이블에는 클러스터형 키가 없다), 지우기만 되고 만들기는 거절될 수 있다. 새 열과 열의 변경은 전처럼 쓴다.
- **둘 다 같은 메모리 최적화 테이블이면** 새 키와 새 인덱스는 만들고, 달라졌거나 대상에만 있는 키와 인덱스는 주석으로만 알린다. 버킷 수는 서버가 올린 값(`sys.hash_indexes`)끼리 견주고, 다르면 주석이다.
- **외래 키.** 서버는 메모리 최적화 테이블과 보통 테이블 사이의 외래 키, `SCHEMA_AND_DATA` 테이블에서 `SCHEMA_ONLY` 테이블로 가는 외래 키를 받지 않는다. 스크립트가 끝난 뒤 두 테이블이 그런 사이면 문장 대신 주석을 쓴다.

다른 종류의 DB로는 보통 테이블을 만들고, 원본이 메모리 최적화 테이블이라는 주석을 한 줄 쓴다. `SCHEMA_ONLY`이면 행이 남는다는 것도 쓴다.

메모리 최적화 테이블인지는 테이블 목록과 함께 읽으므로 비교가 더 묻는 것은 없다. 스크립트가 테이블을 지웠다가 다시 만드는 일은 없다.

- 서버는 이런 테이블과 그 열, 인덱스에 설명을 받지 않고 키에는 받는다. 원본의 키에 설명이 있으면 설명 없이 만들어진다고 주석을 쓴다.
- 데이터 전송에서 "다시 만들기"를 고르면 대상 테이블을 지우고 원본의 열로 보통 테이블을 만든다. 대상이 메모리 최적화 테이블이었어도 그렇다.

확인(SQL Server 2022): 스크립트를 실행하고 다시 비교했다. 새 테이블은 CHECK를 빼고 카탈로그가 원본과 같고 차이가 없었다. 한쪽만 메모리 최적화 테이블인 경우와 둘 다인 경우에 서버가 거절한 문장이 없었고 테이블의
종류가 바뀌지 않았다. 파일 그룹이 없는 DB에는 테이블이 남지 않았다. 다른 버전, Azure SQL, 메모리 최적화 테이블의 트리거는 실행하지 않았다.

### 다른 종류의 DB의 인덱스 이름 (2026-12-29, 작업 1059)

MySQL, MariaDB, SQL Server에서는 인덱스 이름이 테이블 안에서만 하나면 된다. PostgreSQL, Oracle, SQLite에서는 스키마에서 하나여야 하고, Oracle이 아니면 테이블·뷰·시퀀스와도 이름을 나눠 쓴다.
그래서 여러 테이블에 `idx`가 있는 스키마를 옮기면 첫 번째만 만들어지고 나머지는 서버가 거절했으며, 비교할 때마다 다시 나왔다(26.5.1까지).

대상이 MySQL, MariaDB, SQL Server가 아닌 다른 종류의 DB이면 새 인덱스의 이름을 `SchemaIndexNames`가 정한다.

| 원본의 이름 | 새 인덱스의 이름 |
|---|---|
| 원본 스키마에서 하나이고 테이블·뷰·시퀀스와도 다름 | 그대로 |
| 다른 테이블에도 있음. 대상이 대소문자를 합치면 합친 이름으로 견줌 | 겹치는 인덱스 모두 `<테이블>_<인덱스>`. 첫 번째도 그렇다 |
| 원본의 테이블·뷰·시퀀스와 같거나, PostgreSQL이 새 테이블의 키에 붙일 이름(`<테이블>_pkey`, `<테이블>_<열>_key`)과 같음 | `<테이블>_<인덱스>`. Oracle은 이름을 나눠 쓰지 않으므로 그대로 |
| 대상에 이미 있음(다른 테이블의 인덱스, 키의 인덱스, 테이블, 뷰, 시퀀스) | `<테이블>_<인덱스>` |
| 서버의 한도보다 김 | `<테이블>_<인덱스>`를 자르고 `_`와 해시 8자를 붙임 |
| 그 이름도 쓰이고 있음 | 해시를 붙인 이름, 그것도 있으면 뒤에 번호 |

- **고른 항목과 순서에 따라 달라지지 않는다.** 이름은 원본 스키마의 모든 테이블(고르지 않은 것, 필터로 숨긴 것도)과 대상에 있는 이름으로만 정한다. 첫 번째 인덱스에 원래 이름을 주면 무엇을 먼저 만들었는지에
  따라 이름이 달라진다. 스크립트가 지울 인덱스의 이름도 쓰이는 것으로 본다. 지우는 항목을 고르지 않을 수 있기 때문이다.
- **길이.** 한도는 드라이버가 알리는 테이블 이름의 한도다(JDBC에는 인덱스 이름의 한도가 없다). 잰 값은 PostgreSQL 63바이트, Oracle 128바이트, SQLite 한도 없음. PostgreSQL은 긴 이름을 말없이 자르므로
  앞부분이 같은 두 이름이 겹치고, Oracle은 거절한다(ORA-00972). 글자 중간에서 자르지 않는다. 해시는 원본의 테이블·인덱스 이름의 CRC-32라서 언제 만들어도 같다.
- **다시 비교할 때**는 이름, 대소문자만 다른 이름, 위의 이름들, 정의(UNIQUE, 열) 순으로 짝짓는다. 이름이 정의보다 먼저이므로 열이 같은 두 인덱스가 서로 바뀌지 않고, 원본에서 나중에 바뀐 인덱스도 새것과 지울 것으로 나뉘지 않는다.
  이름만 다른 것은 차이가 아니다.
- **이미 있는 인덱스는 이름을 지킨다.** 26.5.1로 만든 대상의 `idx`는 그대로 `idx`이고, 원본이 바뀌어 다시 만들 때도 대상의 이름을 쓴다.
- **한계.** Oracle은 열이 같은 인덱스를 한 테이블에 두 개 만들지 않는다(ORA-01408). 연결이 테이블과 뷰만 읽으면 대상의 시퀀스 이름은 알 수 없다.
- 같은 제품 사이에서는 원본의 정의를 그대로 쓴다.

### MySQL의 고유 키와 다른 종류의 고유 인덱스 (2026-12-29, 작업 1041)

MySQL과 MariaDB에서는 고유 키와 고유 인덱스가 같은 것이고, 드라이버는 둘 다 고유 키로 알린다. 그래서 다른 종류의 DB의 고유 인덱스를 옮긴 뒤 다시 비교하면 같은 것이 "대상에만 있는 고유 키"와
"원본에만 있는 인덱스"로 끝없이 나왔다(26.5.1까지). 다른 종류의 DB와 비교할 때, 짝이 없는 MySQL의 고유 키를 상대의 고유 인덱스와 견준다(`SchemaComparer.pairIndexKeys`).

| 경우 | 결과 |
|---|---|
| 열과 순서, 방향이 같음. 상대의 인덱스에 조건이나 포함 열이 없음 | 같은 것으로 보고 알리지 않음. MySQL에서는 둘을 가려낼 수 없다 |
| 이름이 같고 열이 다름 | 인덱스 항목 하나. 전에는 두 항목이어서 고른 것에 따라 이름이 겹치거나 고유성이 사라졌다 |
| 이름이 같고 열이 다르지만, MySQL의 키를 외래 키가 참조함 | 전처럼 두 항목. 키를 지우고 인덱스로 만드는 일은 하지 않는다 |
| MySQL에서 Oracle로, 외래 키가 참조하는 키 | 전처럼 고유 키 항목. Oracle의 외래 키는 고유 인덱스가 아니라 키를 참조해야 한다(ORA-02270) |

인덱스 항목을 바꾸는 스크립트는 지우기 전에, 대상에 값이 겹치는 행이 있으면 새 고유 인덱스를 만들지 못한다고 알린다(`script_unique_index_keys`).

**외래 키의 인덱스:** MySQL과 MariaDB는 외래 키의 열로 시작하는 인덱스가 없으면 스스로 만들고, 그 인덱스를 지우지 못하게 한다(1553). 다른 종류의 원본에는 이 인덱스가 없으므로
"대상에만 있음"으로 나와, 스크립트가 거절되는 `DROP INDEX`를 썼다. 두 쪽에 있는 외래 키에 필요한 인덱스는 이제 알리지 않는다(`getForeignKeyIndexNames`). 외래 키의 열로 시작하는
인덱스가 또 있으면 하나만 남기고 나머지는 전처럼 알린다. 사용자가 일부러 만든 인덱스도 앞 열이 외래 키와 같으면 가려낼 수 없어 함께 숨는다. 고유 인덱스는 숨기지 않는다.
MySQL이 원본이면 이 인덱스를 전처럼 대상에 만든다. 다른 DB는 외래 키의 인덱스를 스스로 만들지 않는다.

### 읽지 못한 것과 없는 것 (2026-12-28, 작업 1073)

- 증상: 원본에 있는 객체가 "대상에만 있음"으로 나오고, 골라서 만든 스크립트가 대상의 것을 지웠다. 원본에서 읽지 못한 것을 없는 것으로 보았기 때문이다.

  | 경우 | 전 | 지금 |
  | --- | --- | --- |
  | 스키마를 고른 뒤 연결을 새로 고치거나 다시 연결함 | 테이블과 뷰만 읽었다. 한쪽만 낡으면 대상의 루틴과 시퀀스에 DROP | 이름으로 다시 찾아 모두 읽음 |
  | 한쪽의 탐색기 필터가 객체를 가림 | 대상의 같은 테이블에 DROP | 양쪽에서 비교하지 않고 상태 줄이 알림 |
  | 한쪽 연결이 "스키마, 테이블, 뷰만 표시" | 다른 쪽의 루틴과 시퀀스가 "대상에만 있음" | 루틴과 시퀀스를 비교하지 않고 상태 줄이 알림 |
  | 스키마가 서버에서 지워짐 | 빈 스키마로 보아 대상의 모든 객체에 DROP | 오류(찾지 못함) |
  | 필터가 스키마 자체를 가림 | 가린 뒤 목록을 다시 읽었는지에 따라 다름 | 새로 읽은 목록에 없으면 필터가 가렸다는 오류 |
  | 목록을 읽지 못함, 취소 | 읽은 것만 비교 | 이유를 알리고 결과 없음 |

- 컨테이너 찾기(`SchemaCompareSide.open`): 연결의 데이터 소스에서 데이터베이스와 스키마를 이름으로 찾는다. 닫힌 연결은 고를 때와 같은 방법으로 연결한다(비밀번호 질문 가능).
  세션의 기본 데이터베이스나 스키마는 바꾸지 않는다.
  - 비교하는 컨테이너만 새로 고친다. 데이터베이스까지 새로 고치면 다른 스키마의 테이블 객체도 바뀌어, 저장하지 않은 변경이 있는 테이블 디자이너가 테이블을 다시
    열라고 한다(데이터베이스에서 F5를 누른 것과 같다).
  - 이름이 목록에 없으면 필터가 가렸는지 보고, 아니면 서버의 목록(JDBC `getCatalogs`, `getSchemas`)에 있을 때만 위의 노드를 새로 고쳐 한 번 더 찾는다. 스키마가 생기기 전이나
    필터가 가릴 때 읽은 목록일 수 있다. 탐색기의 트리가 모델보다 낡아 노드가 없을 때도 위의 노드를 새로 고친다.
  - SQL Server는 스키마의 번호를 서버에 묻는다(`isReplaced`). 객체를 번호로 읽고 스키마의 새로 고침이 번호를 확인하지 않아서, 지우고 같은 이름으로 다시 만든 스키마가 비어 보인다.
  - 원본에서 아무 객체도 읽히지 않으면 서버의 목록에 이름이 있는지 본다(`checkExists`). Oracle은 지워진 스키마를 빈 스키마로 읽는다. 대상에는 묻지 않는다. 빈 대상은 새 스키마를
    채우는 흔한 경우이고, 드라이버의 목록이 모델과 다른 이름을 줄 수 있다. 지워진 대상이면 서버가 CREATE를 거절한다.
  - 드라이버가 목록을 주지 않거나 지원하지 않으면(`SQLFeatureNotSupportedException`) 이름이 있는 것으로 본다.
  - 모든 스키마의 테이블을 합쳐 보이는 연결("스키마 합치기")에는 스키마의 노드가 없다. 그 스키마의 노드를 트리 밖에 만들어 같은 항목을 읽고, 비교가 끝나면 버린다
    (`DBNDatabaseNode.createDetachedNode`). 탐색기에는 보이지 않는다.
- 필터(`SchemaCompareSide.hides`): 한쪽 필터가 가리는 이름은 양쪽에서 나오지 않고, 만들지도 지우지도 않는다. 두 DB의 이름은 대소문자 없이 짝짓기도 하므로 필터에도 대소문자 없이 묻는다.
  - MySQL, MariaDB와 일반 모델의 드라이버(SQLite 등)는 테이블 필터를 서버에 보내는 문장에 넣을 수 있고, 그 문장이 뷰도 읽는다. 그래서 이 DB들에서는 테이블 필터가 뷰에도 적용된다.
  - 가려진 테이블을 참조하는 외래 키: 양쪽에 그 테이블이 있는 것을 알면 그대로 비교하고 만든다. 모르면 대상의 키는 지우지 않고, 원본의 키는 만들지 않는다는 주석이 된다.
- 결과를 얻은 뒤 연결을 닫거나 다시 연결하면 스크립트 만들기가 오류로 끝난다. 새로 고친 뒤에는 같은 스크립트가 나온다.
- 확인: PostgreSQL, SQL Server, MySQL, MariaDB, SQLite에서 표의 경우를 전후로 비교했다. Oracle은 다시 연결, 필터, 지워진 스키마를 확인했다. 지워진 Oracle 스키마는 서버에 없는 이름을
  모델의 목록에 넣어 흉내 냈다. 스키마 합치기는 PostgreSQL에 일반 드라이버로 연결해 확인했다. PostgreSQL, SQL Server, MySQL에서 다른 스키마의 테이블 디자이너에 저장하지 않은
  변경을 두고 비교한 뒤 저장했다.
- 남은 것: 비교하는 동안 다른 세션이 서버를 바꾸면 읽은 때가 다른 객체들을 비교한다.
- 남은 것: 가려진 테이블을 읽는 원본의 뷰는 그대로 만든다. 대상에 그 테이블이 없으면 서버가 거절한다.
- 남은 것: MySQL과 MariaDB는 외래 키의 인덱스가 "대상에만 있음"으로 나온다. 골라도 외래 키가 남아 있으면 서버가 `DROP INDEX`를 거절한다.
- 남은 것: 연결이 모든 스키마를 표시하지 않으면 SQL Server의 빈 스키마는 모델의 목록에 없어 고를 수 없다. 고른 뒤 비워지고 데이터베이스를 새로 고친 스키마도 찾지 못한다.
- 남은 것: 비교하는 스키마의 테이블을 연 테이블 디자이너는 저장하지 않은 변경을 저장하지 못한다. 그 스키마에서 F5를 누른 것과 같다.
- 남은 것: 드라이버가 스스로 오류를 삼키면 비교는 알지 못한다. PostgreSQL의 열 한 행(`PostgreSchema`), 일반 모델의 함수 목록(`GenericMetaModel.loadProcedures`)이 그렇다.

### MySQL과 MariaDB의 기본값 (2026-12-28, 작업 1138)

두 서버는 같은 종류의 DB로 보아 식 기본값도 옮긴다. 그런데 기본값을 적는 방식이 다르다.

- MySQL은 식을 괄호 안에서만 받는다. MariaDB는 함수에 괄호를 쓰지 않는다(`uuid()`). 그대로 옮긴 `DEFAULT uuid()`는 MySQL이 거절했고(1064), 새 테이블이면 `CREATE TABLE` 전체가 실패했다.
- 고침: 대상이 MySQL이면 `SchemaScriptGenerator.getMySQLDefault`가 식을 괄호로 감싼다. 새 테이블, 새 열, 바꾸는 열이 모두 이 길로 온다.
  - 함수 이름을 모은 목록이 아니라 리터럴인지로 정한다. `NULL`, 숫자, 글자(`'…'`), `b'…'`, `x'…'`, `0x…`, `0b…`는 그대로 쓰고 나머지는 감싼다. 글자의 내용(`'uuid()'`)은 보지 않는다.
  - `CURRENT_TIMESTAMP`는 `DATETIME`과 `TIMESTAMP` 열에서만 그대로 쓴다. `DATE`나 글자 열에서는 MySQL이 괄호가 있어야 받는다(없으면 1067).
  - `TEXT`, `BLOB`, `JSON` 열에는 MySQL이 리터럴 기본값을 받지 않는다(1101). 이때는 리터럴도 감싼다: `DEFAULT ('abc')`.
- 다시 비교하면 같다고 나온다. 바깥 괄호는 전부터 걷었고, 서버가 저장하면서 바꾸는 글도 `SchemaComparer.unifyMySQLDefault`가 맞춘다. 따옴표 안의 글은 건드리지 않는다.

  | MySQL | MariaDB |
  |---|---|
  | `_utf8mb4'a'` | `'a'` |
  | `CURRENT_TIMESTAMP`, 식 안의 `now()` | `current_timestamp()` |
  | `0x4E55` | `x'4e55'` |

- 확인: MariaDB 11.8과 MySQL 8.4 사이의 네 방향에서 기본값 45가지를 새 테이블과 바꾸는 열로 실행하고 다시 비교했다.
- 남은 것
  - 서버가 식을 다른 모양으로 저장하면 다시 비교할 때 차이로 남는다: `lower(…)`(MariaDB `lcase(…)`), `(case when 1 = 1 …)`(MySQL `(1 = 1)`), `(!1)`(MySQL `(0 = 1)`), MySQL `DATETIME(3) DEFAULT (now())`(MariaDB `current_timestamp(3)`).
  - 대상에 없는 함수는 서버가 거절한다.
  - MySQL의 식에 역슬래시가 든 글자가 있으면(`_utf8mb4'it\'s'`) MariaDB 11.8이 거절한다(1064).

### MySQL과 MariaDB의 ON UPDATE (2026-12-28, 작업 1140)

- 증상(26.4.4까지): 열의 `ON UPDATE CURRENT_TIMESTAMP`를 비교하지 않았다. 새 테이블과 새 열에서는 말없이 빠졌고, 다시 비교하면 같다고 나왔다. 행을 고쳐도 시각이 바뀌지 않는데 알 수 없었다.
- 고침
  - 비교: 열의 차이 "갱신 시"로 보인다(`SchemaCompareItem.Property.ON_UPDATE`). 드라이버의 열 속성 `extraInfo`에서 읽고, 서버마다 다른 글(`CURRENT_TIMESTAMP`, `current_timestamp()`)을 하나로 맞춘다.
  - 스크립트: 새 테이블, 새 열, 바꾸는 열에 원본과 같이 쓴다. 원본에 없으면 대상에서 뺀다. 형식의 자릿수가 바뀌면 함께 바꾼다. 전에는 자릿수가 맞지 않아 MySQL이 거절했다(1294).
  - 다른 성질만 바꾸는 열에는 대상의 `ON UPDATE`를 그대로 다시 쓴다(전과 같다).
  - 다른 종류의 DB로 가면 새 열에 주석을 쓴다: "t.c: ON UPDATE CURRENT_TIMESTAMP은(는) 복사하지 않았습니다(대상의 열에는 이 옵션이 없습니다). 필요하면 트리거를 쓰세요." 트리거를 대신 만들지는 않는다.
    이미 있는 열은 견줄 것이 없어 차이로 보이지 않는다.
- MariaDB는 열의 속성을 쉼표로 나눠 알려 준다(`on update current_timestamp(), INVISIBLE`). 이 글을 그대로 문장에 써서 그런 열은 무엇을 바꿔도 거절되었다(1064). 열 관리자가 쉼표를 빼고 쓴다.
- 확인: MariaDB 11.8과 MySQL 8.4 사이의 네 방향에서 새 테이블 7개, 새 열 7개, 바꾸는 열 10개를 실행하고 다시 비교했다. PostgreSQL과는 두 방향으로 확인했다.
- 남은 것
  - 다른 종류의 DB에서 와서 대상 열의 형식을 바꿀 때 `ON UPDATE`의 자릿수는 따라 바뀌지 않는다. 자릿수가 맞지 않으면 서버가 문장을 거절하고(1294) 열은 그대로 남는다.

### MySQL의 JSON 열을 MariaDB로 (2026-12-28, 작업 1141)

- 증상(26.4.4까지): MariaDB에 있는 열을 `JSON`으로 바꾸는 문장을 MariaDB가 거절했다(1064): `MODIFY COLUMN c json CHARACTER SET latin1 COLLATE …`.
- 원인: 열의 형식을 바꿔도 모델에는 옛 형식의 문자 집합과 정렬 규칙이 남고, 열 관리자가 글자 형식이면 언제나 썼다. MariaDB 드라이버는 `JSON`, `INET4`, `INET6`도 글자로 본다.
- 고침: `MySQLTableColumnManager`가 문자 집합을 받지 않는 형식(`JSON`, `UUID`, `INET4`, `INET6`)에는 둘 다 쓰지 않는다. 테이블 디자이너에서 바꿀 때도 같다.
- `NCHAR`, `NATIONAL VARCHAR`, `CHAR BYTE`로 바꾸면 전처럼 서버가 거절한다. 문자 집합까지 정하는 형식이라 열의 것과 어긋난다. 디자이너에서 `VARCHAR`와 문자 집합을 고르면 된다.
- 확인: MySQL 8.4 → MariaDB 11.8과 MySQL 8.4끼리 `JSON` 열 세 가지(NULL, 식 기본값, `NOT NULL`)를 `LONGTEXT`와 `VARCHAR` 열에, 두 서버의 디자이너에서 형식 19가지를 실행했다.
- MariaDB의 `JSON`은 `LONGTEXT`와 `CHECK (json_valid(…))`이다. 두 형식을 견주는 방법은 아래 "MariaDB의 JSON 열"에 있다.

### MariaDB의 JSON 열 (2026-12-29, 작업 1147)

- 증상(26.4.4까지): MariaDB의 JSON 열이 MySQL에서 `longtext`가 되었고, 이미 `json`인 MySQL의 열도 `longtext`로 바꾸려 했다. MySQL의 `json`을 MariaDB로 옮기면 스크립트를 실행한 뒤에도 형식이 다르다고 나왔다.
- 원인: MariaDB에는 JSON 형식이 없다. `JSON`이라고 쓰면 `LONGTEXT`(utf8mb4_bin)와 `CHECK (json_valid(열))`을 만들고 형식을 `longtext`라고 알려 준다.
- 고침: MariaDB의 `LONGTEXT` 열이 utf8mb4_bin이고 그 열을 읽는 CHECK가 모두 `json_valid(열)`이면 `json`으로 본다(`SchemaComparer.isMariaDBJson`). 비교, 새 테이블, 새 열, 바꾸는 열이 같다. MariaDB끼리도 새 JSON 열이 JSON으로 간다.
  - 다른 CHECK가 하나라도 그 열을 읽으면 `longtext`로 둔다.
  - MySQL의 `LONGTEXT`는 같은 CHECK가 있어도 `longtext`다. MySQL에는 `json` 형식이 따로 있다.
  - 대상의 JSON 열을 다른 형식으로 바꾸면 문장에서 `json_valid`를 뺀다(`SchemaScriptGenerator.dropJsonCheck`). 열 관리자는 열의 CHECK를 다시 쓴다([mariadb-column-check.md](mariadb-column-check.md)). 남기면 열이 계속 JSON이다.
- CHECK는 비교가 키를 읽을 때 드라이버가 함께 읽은 것을 쓴다. 질의가 늘지 않는다. 제약 조건의 이름으로는 열을 찾지 않는다: MariaDB는 열의 이름을 바꾼 뒤에도 옛 이름을 알려 준다.
- 확인: MariaDB 11.8과 MySQL 8.4 사이의 네 방향에서 새 테이블, 새 열, 바꾸는 열을 실행하고 다시 비교했다. JSON의 차이가 남지 않는다. 이름을 바꾼 JSON 열, 역따옴표와 한글이 든 이름, 다른 열의 CHECK에 열 이름이 글자로만 든 경우를 포함한다.
- 남은 것
  - 대상의 `LONGTEXT` 열에 다른 CHECK가 있으면 JSON으로 바꿔도 차이가 남는다. 열 자신의 CHECK이면 서버가 `json_valid`를 더하지도 않는다. 그 CHECK를 지우고 다시 비교하면 된다.
  - 다른 CHECK도 있는 MariaDB의 JSON 열은 `LONGTEXT`로 옮긴다. MariaDB끼리는 그 CHECK도 옮기고, MySQL로는 옮기지 않고 알린다.
  - 다른 종류의 DB와는 전과 같다. PostgreSQL의 `json`은 MariaDB에서 `LONGTEXT`가 된다.

### CHECK 제약 조건 (2026-12-29, 작업 1154)

- 증상(26.4.4까지): 새 테이블과 새 열이 원본의 CHECK 없이 만들어졌고, 두 쪽에 있는 테이블의 CHECK가 달라도 같다고 나왔다. 그 말이 어디에도 없었다. SQLite 파일끼리만 비교하고 옮겼다.
- 같은 종류의 DB끼리(PostgreSQL, MySQL, MariaDB, Oracle, H2, SQL Server)는 CHECK를 키나 인덱스처럼 테이블 아래의 항목으로 비교하고 스크립트가 만들고 바꾸고 지운다. MySQL과 MariaDB는 다른 종류다. 아래 "스크립트가 쓰는 CHECK"를 본다.
- 스크립트가 쓰지 못하는 CHECK는 알리기만 한다. 다른 종류의 DB 사이, SQLite, 상태를 읽을 수 없는 CHECK가 그렇다.
  - **새 테이블과 새 열:** 스크립트에 주석을 하나씩 쓴다. "orders.qty: CHECK를 복사하지 않았습니다: ck_qty (qty > 0). 필요하면 직접 더하세요." 새 열의 주석에는 그 열을 읽는 CHECK가 든다. 모든 DB 사이에서 같다.
  - **두 쪽에 있는 테이블:** 결과의 테이블에 차이 "CHECK"가 보이고, 고르면 스크립트에 주석이 들어간다. 이름은 비교하지 않는다. 한쪽에만 있는 열을 읽는 CHECK는 그 열의 것으로 본다.

| 두 쪽의 DB | 두 쪽에 있는 테이블의 CHECK |
|---|---|
| PostgreSQL끼리, MySQL끼리, MariaDB끼리, Oracle끼리, H2끼리, SQL Server끼리 | 서버가 알려 주는 식과 상태를 비교한다 |
| 이 DB들 사이(MySQL과 MariaDB 포함) | 한쪽에만 CHECK가 있을 때 알린다. 같은 식을 서버마다 다르게 적어서 식은 비교하지 않는다 |
| SQLite끼리 | 저장된 정의의 식을 비교한다 |
| 한쪽이라도 드라이버가 CHECK를 읽지 않음(SQLite와 다른 DB, Db2 LUW, DuckDB처럼 읽지 않는 일반 드라이버) | 비교하지 않는다. 결과의 요약 아래 한 줄이 그 드라이버를 말한다: "CHECK 제약 조건은 비교하지 않음: SQLite" |

- 이 줄은 두 쪽에 있는 테이블을 하나라도 비교했을 때만 나온다(`SchemaCompareResult.LeftOut.productsWithoutChecks`). CHECK가 없는 옛 MySQL과 MariaDB끼리는 비교할 것이
  없으므로 나오지 않는다. 다른 드라이버는 서버에 CHECK가 있는지 알 수 없어서, CHECK가 없는 제품이어도 나온다.

- 원본의 CHECK는 비교가 키를 읽을 때 함께 읽은 것이다. 질의가 늘지 않는다. SQL Server에서는 스키마마다 질의 하나가 늘어난다(`SQLServerTable.getSchemaCheckConstraints`).
- 데이터베이스가 스스로 만든 CHECK는 비교하지 않는다: Oracle의 `"C" IS NOT NULL`, MariaDB JSON 열의 `json_valid`(위 "MariaDB의 JSON 열"). PostgreSQL 도메인의 CHECK는 테이블의 것이 아니라 도메인의 것이다.
- 주석은 한 줄이다. 식의 줄바꿈은 빈칸이 되고 200자가 넘으면 줄인다(`SchemaComparer.Check.describe`). 그래서 식의 어떤 부분도 문장이 되지 않는다.
- PostgreSQL은 `varchar` 열의 `IN ('a', 'b')`를 두 가지로 적는다. 처음 만든 것은 `ANY ((ARRAY['a'::character varying, …])::text[])`이고, 그 글로 다시 만들면(덤프를 복원하면) `ANY (ARRAY[('a'::character varying)::text, …])`이다.
  같은 식으로 본다(`SchemaComparer.unifyTextList`). 인덱스의 조건과 식, 생성 열의 식을 비교할 때도 같다.
- MySQL의 카탈로그는 식의 따옴표 앞에 역슬래시를 붙여 둔다(`_utf8mb4\'x\'`). 풀어서 보인다.
- 확인: PostgreSQL 17, SQL Server, MariaDB 11.8, MySQL 8.4의 같은 종류끼리와 다른 종류 사이, Oracle과 SQLite에서 PostgreSQL로, PostgreSQL에서 SQLite로. 줄바꿈, `;`, `--`, `/*`가 든 식에서도 스크립트의 문장 수가 그대로다.
  대상 스키마의 함수나 형식을 쓰는 식은 스키마 이름만 달라서 같다고 나온다. `NOT VALID`인 PostgreSQL 제약 조건은 다르다고 나온다.

#### 스크립트가 쓰는 CHECK

- **짝짓기:** 식과 상태, 식, 이름의 순서로 짝을 짓는다(`SchemaComparer.compareCheckItems`). 이름만 다르면 같다고 본다. 이름 없이 만든 CHECK의 이름은 서버가 정하기 때문이다.
- **대상에만 있는 CHECK**는 대상에만 있는 키, 인덱스와 같은 옵션을 따른다.
- **상태:** 꺼진 CHECK를 켜거나 켜진 것을 끄지 않도록, 식 뒤에 붙는 말을 함께 비교하고 그대로 쓴다. 드라이버가 목록을 읽을 때 같이 읽으므로 질의가 늘지 않는다.

| DB | 상태 | 읽는 곳 |
|---|---|---|
| PostgreSQL | `NO INHERIT`, `NOT VALID`, `NOT ENFORCED` | `pg_get_constraintdef`의 끝. 18보다 낮은 대상에는 `NOT ENFORCED`를 쓸 수 없어서 주석으로 남긴다 |
| MySQL | `NOT ENFORCED` | `TABLE_CONSTRAINTS.ENFORCED` (`MySQLTableConstraint.getCheckState`) |
| Oracle | `DEFERRABLE`, `INITIALLY DEFERRED`, `RELY`, `DISABLE`, `VALIDATE`, `NOVALIDATE` | `ALL_CONSTRAINTS` (`OracleTableConstraint.getCheckState`) |
| SQL Server | `NOT FOR REPLICATION`, `NOCHECK CONSTRAINT`, `WITH NOCHECK` | `sys.check_constraints` (`SQLServerTableCheckConstraint.getCheckState`) |
| MariaDB, H2 | 없음 | |

- **`NO_BACKSLASH_ESCAPES`인 세션(MySQL, MariaDB):** 두 서버는 식을 늘 역슬래시 이스케이프로 알려 주지만 읽을 때는 세션의 `sql_mode`를 따른다. 그래서 `x <> 'a\\b'`가 말없이 다른 조건으로 만들어지고, `\'`가 있으면 스크립트가 멈춘다. 대상 세션이 이 모드면 역슬래시가 든 CHECK는 쓰지 않고 주석을 남긴다. 테이블과 열은 만들고, 있던 CHECK는 그대로 둔다. 역슬래시가 있을 때만 `sql_mode`를 한 번 읽는다. 스크립트를 모드가 다른 다른 세션에서 실행하는 경우는 알 수 없다.
- **식이나 상태가 바뀐 CHECK:** 새 CHECK가 거절돼도(맞지 않는 행이 있으면) 이전 CHECK가 남아야 한다.
  - PostgreSQL, MySQL, MariaDB 테이블의 CHECK: `ALTER TABLE t DROP …, ADD …` 한 문장이다. ADD가 거절되면 DROP도 되지 않는다.
  - Oracle, H2, SQL Server: 한 문장에 둘을 쓸 수 없다. 임시 이름(`CHROMITE_CHECK_1`)으로 새 CHECK를 더하고, 이전 것을 지우고, 이름을 바꾼다(SQL Server는 `sp_rename`). 임시 이름의 ADD가 거절되면 스크립트가 거기서 멈춰서(기본값) 이전 CHECK가 남는다. 설정에서 오류가 나도 계속 실행하도록 바꿨으면 이전 CHECK가 지워진다.
  - 스크립트가 지우는 열을 이전 CHECK가 읽으면 먼저 지울 수밖에 없다. 새 CHECK가 거절되면 CHECK가 남지 않는다는 주석을 쓴다.
- **이미 쓰는 이름:** 이름이 겹치면 스크립트가 중간에 멈춘다. 겹치면 이름 없이 만들고 주석으로 알린다(`getFreeCheckName`).
  이름이 겹치는 범위는 PostgreSQL과 MariaDB가 테이블, MySQL이 스키마의 CHECK, Oracle과 H2가 스키마의 모든 제약 조건, SQL Server가 스키마의 모든 객체다. SQL Server에서는 제약 조건, 테이블, 뷰의 이름만 확인하므로 프로시저나 기본값 제약 조건과 이름이 같으면 서버가 거절한다.
- **상속(PostgreSQL):** 부모에게서 받은 CHECK는 부모 테이블의 항목이다. 자식 테이블을 보통 테이블로 만들면 그 CHECK가 없으므로 알린다.
- H2는 식을 고쳐 적는다(`NOT (A = 7 OR A = 8)` → `("A" <> 7) AND ("A" <> 8)`). 그 글로 다시 만든 CHECK는 같은 글로 읽힌다.

#### SQL Server의 CHECK

- **꺼진 CHECK(`NOCHECK CONSTRAINT`)** 는 켜진 것과 다르다. `WITH NOCHECK`로 만들고 바로 끈다. 만드는 문장에는 끄는 말이 없다. 끄려면 이름이 있어야 하므로 이름이 겹치면 만들지 않고 주석으로 남긴다.
- **신뢰하지 않는 CHECK(`is_not_trusted`)** 만의 차이는 차이가 아니다. 서버가 이전 행을 확인하지 않았다는 표시일 뿐이다. 만들 때는 원본처럼 `WITH NOCHECK`를 쓴다. `NOT FOR REPLICATION`은 언제나 신뢰하지 않는 것이 된다.
- **서버가 지은 이름(`is_system_named`)** 은 쓰지 않는다. 짝은 식으로 짓고, 새 CHECK는 이름 없이 만든다. 꺼진 것만 이름을 옮긴다.
- **식을 볼 수 없는 CHECK:** 서버가 식 대신 NULL을 주면 차이로 보지 않고 읽지 못했다고 알리며, 그 테이블의 다른 CHECK도 바꾸지 않는다. 식을 모르는 것이 그중 하나일 수 있기 때문이다. NULL은 앱 안에서 흉내 내어 확인했다.
- **CHECK를 볼 수 없는 테이블:** 테이블의 정의를 볼 권한이 없는 로그인에게는 서버가 CHECK를 목록에서 빼거나 식을 주지 않는다. 빠진 것은 없는 것과 구별되지 않고, 원본에서 빠지면 대상의 CHECK를 지우는 문장이 나올 수 있다. 그래서 CHECK를 읽는 질의에서 테이블마다 `HAS_PERMS_BY_NAME(…, 'OBJECT', 'VIEW DEFINITION')`을 함께 묻는다(`SQLServerTable.isCheckConstraintsHidden`).
  - 답이 1이 아니면 그 테이블의 CHECK는 비교하지 않고 "읽지 못함"에 `CHECK`라고 쓴다. 만들거나 바꾸거나 지우지 않는다. 그런 원본으로 새 테이블을 만들면 주석을 쓴다.
  - 이름은 DB까지 세 부분을 `QUOTENAME`으로 쓴다. 두 부분만 쓰면 서버가 세션의 DB에서 찾아 소유자에게도 0을 준다.
  - 서버가 질의를 거절하면(이 함수를 모르는 서버) 스키마의 모든 테이블을 읽지 못한 것으로 본다. 비교는 끝까지 간다.
  - 개체 탐색기의 CHECK 폴더는 전처럼 테이블마다 읽는다.
  - 권한이 없는 실제 로그인으로는 확인하지 못했다. 답이 1이 아닌 경우는 앱 안에서 흉내 냈다.
- **함수나 다른 객체를 쓰는 CHECK**는 만들지 않고 주석으로 남긴다. 대상에 그 함수가 없거나 다른 함수일 수 있다. 열의 메서드(`[g].[STIsValid]()`)는 함수로 보지 않는다.
- **메모리 최적화 테이블의 CHECK**는 바꾸지 않고 알린다(위 "메모리 최적화 테이블").
- Sybase ASE처럼 SQL Server의 방언만 쓰는 DB의 CHECK는 드라이버가 읽지 않아서 비교하지 않는다.

#### MariaDB의 열에 붙은 CHECK

`a int CHECK (a > 0)`의 CHECK는 열의 정의에 들어 있고 이름이 열의 이름과 같다. `ALTER TABLE`에 이것만 만들거나 지우는 말이 없다.

- **새 테이블**은 열의 정의에 CHECK를 쓴다. 뒤에 오는 열을 읽어도 된다.
- **있는 테이블**은 `MODIFY COLUMN`으로 열의 정의를 모두 다시 쓴다(`SchemaScriptGenerator.setColumnCheck`). 한 문장이라 거절되면 이전 CHECK가 남는다. 형식도 바뀌는 열은 형식을 바꾸는 문장이 이전 CHECK를 지키고, 뒤의 문장이 CHECK를 바꾼다.
- **`ALGORITHM=COPY`:** 이 말이 없으면 서버가 이미 있는 행을 확인하지 않고 CHECK를 받는다. 테이블의 CHECK와 같게 하려고 붙인다. 테이블을 복사하므로 큰 테이블에서는 오래 걸린다. CHECK를 지울 때는 붙이지 않는다.
- **어느 열의 것인지:** 서버의 목록은 `RENAME COLUMN` 뒤에도 옛 열 이름으로 알려 준다. 그래서 이름이 같은 열이 있고 식이 그 열을 읽을 때만 그 열의 것으로 본다(`SchemaComparer.getCheckColumn`). 아니면 바꾸지 않고 알린다. `b int CHECK (a > 0)`처럼 자기 열을 읽지 않는 CHECK도 그렇다.
- **비교에 나오지 않은 CHECK를 지우지 않게:** 스크립트를 만들 때 바꿀 열의 정의를 서버에서 읽어, 알고 있는 CHECK와 다르면 문장 대신 주석을 쓴다(`isColumnCheck`). 바꿀 열마다 질의가 하나 늘고, 비교할 때는 늘지 않는다.
- 같은 식이 한쪽은 열에, 다른 쪽은 테이블에 붙어 있으면 같다고 본다. 이름만 같고 식이 다르면 바꾸지 않고 알린다.
- 열과 이름이 같은 제약 조건이 대상 테이블에 있으면 서버가 거절하므로 만들지 않고 주석으로 남긴다. 대상의 JSON 열도 그렇다(`json_valid`가 그 이름을 쓴다).
- 상태를 알려 주지 않는 MariaDB 10.5.10보다 낮은 서버에서는 모든 CHECK를 알리기만 한다.
- 남은 것
  - MariaDB는 이름을 바꾼 열의 CHECK를 옛 열 이름으로 알려 준다. 주석의 이름도 그렇다. 식은 맞다.
  - SQLite와 다른 종류의 DB 사이에서는 두 쪽에 있는 테이블의 CHECK를 알리지 않는다.

### PostgreSQL의 행 보안 (2027-01-02, 작업 1399)

두 쪽이 PostgreSQL 10 이상이면 테이블의 행 보안(`ENABLE`, `FORCE`)과 정책을 비교하고 스크립트가 쓴다.

- **행 보안:** 테이블마다 항목 하나다. `행 보안 orders — 옵션: 원본 ENABLE, FORCE, 대상 (없음)`.
- **정책:** 이름으로 짝짓는다. 종류·명령·역할은 "옵션"으로, `USING`과 `WITH CHECK`의 식은 "조건"으로 알린다. 식은 CHECK처럼 스키마 이름을 맞추고 쓴 모양의 차이를 걷어 비교한다.
  아래 DDL 보기는 그 정책의 `CREATE POLICY`를 보인다.
- **처음 선택:** 대상의 보호를 빼는 것은 꺼져 있다. `DISABLE`, `NO FORCE`, 대상에만 있는 정책의 `DROP POLICY`가 그렇다. 더하거나 바꾸는 것은 켜져 있다.
  대상에 `FORCE`만 있고 원본에 `ENABLE`이 있으면 켜져 있다. `FORCE`는 `ENABLE` 없이는 아무 행도 숨기지 않아서, `NO FORCE`가 함께 들어가도 보호가 늘기만 한다.

스크립트의 순서는 중간에 멈춰도 원본이 숨기는 행이 대상에서 보이지 않게 정했다.

| 순서 | 문장 |
|---|---|
| 지우기 단계 | 대상에만 있는 `PERMISSIVE` 정책의 `DROP POLICY` |
| 새 테이블의 `CREATE TABLE` 바로 다음, 있는 테이블은 같은 단계 | `ALTER TABLE … ENABLE ROW LEVEL SECURITY, FORCE ROW LEVEL SECURITY`. 정책이 아직 없으면 서버가 모든 행을 숨긴다 |
| 뷰와 루틴 다음(정책의 식이 쓸 수 있다) | `RESTRICTIVE` 정책, 그다음 `PERMISSIVE` 정책 |
| 그 뒤 | `DISABLE`, `NO FORCE`, 대상에만 있는 `RESTRICTIVE` 정책의 `DROP POLICY` |

- **바뀐 정책:** 역할이 바뀌거나 조건이 바뀌거나 더해지면 `ALTER POLICY`다. 명령이나 종류가 바뀌거나 조건이 없어지면 `ALTER POLICY`로 할 수 없어서 지우고 다시 만든다.
  두 문장 사이에 정책이 없는 때가 생기지 않도록 `DO` 블록 하나로 쓴다. 실행 전 질문은 블록 안의 `DROP POLICY`도 정책 이름과 함께 보인다.
- **대상에 없는 역할:** 그 정책은 쓰지 않고 주석으로 알린다. 그것이 `RESTRICTIVE`이면 스크립트에 넣을 그 테이블의 `PERMISSIVE` 정책도 쓰지 않는다. 좁히는 정책 없이 넓히는 정책만 생기기 때문이다.
  역할 이름은 스크립트를 만들 때 대상 서버에서 읽는다.
- **읽지 못한 정책**(역할, 종류, 명령 중 하나라도 알 수 없음): 두 쪽에 있는 테이블은 "읽지 못함"이 되고 스크립트가 바꾸지 않는다. 새 테이블은 행 보안을 켜고 정책은 하나도 쓰지 않으며 주석으로 알린다.
- **행 보안을 쓰지 않는 대상**(다른 제품, 드라이버가 행 보안을 읽지 않는 PostgreSQL 계열): 원본에서 행 보안이 켜져 있으면 주석으로 알린다.
  "orders: 원본에 행 보안이 있습니다. 이 데이터베이스에는 쓰지 않습니다. 대상에서 누가 테이블을 읽을 수 있는지 확인하세요." 두 쪽에 있는 테이블에는 항목으로도 보인다.
- **질의:** 정책은 스키마의 모든 테이블 것을 질의 하나로 읽는다(`PostgreTable.getSchemaPolicies`). `ENABLE`과 `FORCE`는 테이블 목록에 이미 있다. 역할 이름은 정책을 쓸 때만 읽는다(`PostgreSchema.getRoleNames`).
  다른 드라이버에는 이 숨은 속성이 없어서 질의가 늘지 않는다.
- **한계**
  - 정책의 설명(`COMMENT ON POLICY`)은 비교하지 않는다.
  - 대상의 정책이 쓰는 열이나 함수를 지우거나 그 열의 형식을 바꾸는 문장은 서버가 거절한다. 정책을 먼저 직접 지우거나 바꾸고 다시 비교한다.
  - 정책이 바뀌어서 보이는 행이 늘어나는지는 판단하지 않는다. 바뀐 정책은 늘 켜진 채 나온다.

확인(PostgreSQL 17.12): 새 테이블, 켜고 끄기, 역할·조건·명령·종류의 변경, 대상에만 있는 정책, 꺼진 테이블의 정책, 공백과 `;`가 든 이름을 모두 골라 실행하고 다시 비교했다. 차이가 없고 두 스키마의 `pg_policies`와 `pg_class`가 같았다.
`DO` 블록은 쿼리 창과 저장한 SQL 스크립트 작업에서 한 문장으로 서버에 갔다. 대상이 H2와 SQLite일 때는 주석만 나왔다. 없는 역할과 읽지 못한 정책은 읽은 값을 바꿔 넣어 확인했다.

### SQL Server와 Oracle의 보안 정책 (2027-01-02, 작업 1400)

SQL Server의 보안 정책(`CREATE SECURITY POLICY`)과 Oracle의 VPD 정책(`DBMS_RLS`)을 비교하고 차이를 알린다. 스크립트는 정책을 만들거나 바꾸거나 지우지 않고 주석만 쓴다.
정책 하나가 여러 테이블에 걸치고 그 함수와 함께 만들어야 해서, 테이블 하나의 차이로는 옳은 문장을 정할 수 없다.

- **항목:** 테이블이나 뷰마다 "행 보안" 하나다. `행 보안 orders — 옵션: 원본 sec.p: FILTER PREDICATE ([sec].[fn]([tenant])), 대상 (없음)`. 꺼진 정책은 이름 뒤에 `(OFF)`가 붙는다.
- **비교:** 정책이 하는 일(조건 함수, 막는 문장, 열, 켜짐)만 본다. 이름은 보이기만 한다. 같은 데이터베이스의 두 스키마는 같은 이름의 정책을 가질 수 없다. 함수의 스키마 이름은 정의처럼 대상 이름으로 바꿔 비교한다.
- **스크립트의 주석:** 새 테이블이나 뷰의 원본에 켜진 정책이 있을 때, 그리고 고른 항목마다. 문장을 쓰지 않는 항목이라 대상에만 정책이 있어도 처음에 켜져 있다.
- **정의도 다른 뷰:** 뷰의 확인란은 뷰 자신의 차이(정의, 설명)를 가리키고 정책은 아래 항목이 따로 가리킨다. 정책만 고르면 스크립트에는 주석만 들어가고 뷰는 그대로다.
- **다른 제품이 대상일 때:** 원본에 켜진 정책이 있으면 PostgreSQL의 행 보안과 같은 주석을 쓴다.
- **로그인에 보이지 않는 정책:** SQL Server는 데이터베이스에 `VIEW DEFINITION`이나 `ALTER ANY SECURITY POLICY` 권한이 있는 로그인에게만 정책을 모두 보인다. 그 권한이 없거나 서버가 질의를 거절하면 정책을 비교하지 않고,
  결과 아래 한 줄과 스크립트 머리말이 그렇다고 알린다. 테이블의 다른 비교는 그대로다.
- **질의:** `SQLSecurityPolicies.read`가 한쪽에 작은 질의 둘을 보낸다. 첫째는 서버에 그 뷰가 있는지(Oracle은 로그인이 `DBA_POLICIES`를 볼 수 있는지), 둘째는 스키마의 모든 정책이다. 다른 제품에는 질의가 없다.
- **한계:** SQL Server의 `NOT FOR REPLICATION`, Oracle의 정책 형식(`STATIC` 등)과 동의어의 정책은 비교하지 않는다.

확인: SQL Server에서 `FILTER`와 `BLOCK` 정책의 같음·한쪽에만 있음·다름·꺼짐, 새 테이블, `]`가 든 이름을, Oracle에서 문장·열·`update_check`의 차이, 새 테이블과 뷰, 정책만 다른 뷰를 비교하고 스크립트를 실행했다.
대상이 PostgreSQL일 때의 주석도 확인했다. 정책이 보이지 않는 로그인과 질의 거절은 읽기 클래스를 바꿔 넣어 확인했다: 비교는 끝까지 돌고 "읽지 못함"이 되는 테이블이 없다.

### SQL Server의 숨은 기본값과 식 (2026-12-30, 작업 1368)

- 증상(26.6.0까지): 원본의 로그인에 테이블의 `VIEW DEFINITION` 권한이 없으면(`db_datareader`만 있는 로그인이 그렇다) 원본의 `DEFAULT`가 모두 없는 것으로 보였다. 열이 "다름"으로 나와 처음부터 골라져 있고, 스크립트가 대상의 기본값을 지웠다.
- 원인: 서버는 기본값 제약 조건과 계산 열이 있다는 것은 알려 주고 그 식은 NULL로 준다(`sys.default_constraints.definition`, `sys.computed_columns.definition`). 드라이버가 NULL을 "없음"으로 읽었다.
- 드라이버는 이름이 있고 식이 없는 기본값, `is_computed`인데 식이 없는 열을 따로 안다(`SQLServerTableColumn.getHiddenDefinition`: `DEFAULT` 또는 `AS`). 질의는 늘지 않는다.

| 어디 | 숨은 `DEFAULT` | 식을 볼 수 없는 계산 열 |
|---|---|---|
| 두 쪽에 있는 열(어느 쪽이 숨어도) | 기본값은 비교하지 않는다. 테이블의 "읽지 못함"에 `qty DEFAULT`라고 쓴다. 다른 차이는 그대로 비교한다 | 열을 비교하지 않는다. "읽지 못함"에 `total AS`라고 쓴다 |
| 새 테이블, 새 열 | 기본값 없이 만들고 주석을 쓴다 | 같은 종류의 DB에는 만들지 않고 주석을 쓴다. 다른 종류의 DB에는 전처럼 보통 열로 만들고 주석을 쓴다 |
| 대상의 숨은 기본값이 있는 열의 형식 바꾸기 | 바꾸지 않고 주석을 쓴다. 형식을 바꾸려면 대개 기본값을 지우고 다시 만들어야 한다 | 비교하지 않는다 |
| DDL 탭 | 기본값을 빼고 주석을 쓴다 | `AS /* the expression could not be read */`. 서버가 그 자리에서 거절하므로 보통 열이 되지 않는다 |
| 속성에서 형식 바꾸기 | 기본값을 지우고 다시 만들어야 하면 오류로 멈춘다 | 전처럼 거절한다 |

- 계산 열은 식을 몰라도 데이터베이스가 값을 만드는 열이다. 결과 표에서 고칠 수 없고 INSERT에 쓰지 않는다.
- 데이터 전송의 새 테이블은 기본값을 옮기지 않으므로 달라지지 않는다.
- 값을 하나도 넣지 않은 새 행에는 숨은 기본값도 들어간다. SQL Server에는 `INSERT … DEFAULT VALUES`를 보내므로 기본값의 글을 보지 않는다(작업 1371에서 확인).
- 권한이 없는 실제 로그인으로는 확인하지 못했다. 서버가 식 대신 NULL을 주는 것은 앱 안에서 흉내 냈다.

#### 로그인이 볼 수 없는 것의 한계

- **목록에 없는 테이블:** 로그인에 아무 권한도 없는 테이블은 서버가 목록에 넣지 않는다(PostgreSQL은 넣는다). 비교는 그 테이블이 없는 것과 구별할 수 없어서 "대상에만 있음"이라고 한다. 대상에만 있는 것은 처음에 골라져 있지 않다.
- **Oracle의 데이터 권한(data grant):** 데이터 권한으로만 보이는 테이블은 열만 보이고 키, 인덱스, CHECK는 목록에 없다. 그것들이 "대상에만 있음"으로 나온다. 객체 권한이 하나라도 있으면 모두 보인다.

### H2가 지은 이름 (2026-12-29, 작업 1300)

- 증상(26.5.1까지, H2끼리): 이름 없이 만든 키, 외래 키, 인덱스를 서버가 지은 이름(`CONSTRAINT_8`, `INDEX_4`)으로 만들었다. 대상 스키마의 다른 테이블이 그 이름을 쓰고 있으면 스크립트가 중간에 멈췄다(90045).
- 원인: 서버가 지은 이름인지 알려 주는 곳이 H2에 없어서 사용자가 지은 이름으로 보았다.
- 고침: H2가 이름을 짓는 형식(`CONSTRAINT_` 또는 `INDEX_`, 테이블 이름의 해시 16진수, `_번호`)이면 이름 없이 만든다(`SchemaComparer.isMadeName`). 이런 인덱스는 이름보다 열로 먼저 짝을 짓는다. 만든 뒤의 이름이 원본과 다르고, 인덱스끼리 엇갈릴 수 있기 때문이다.
- 사용자가 같은 형식으로 지은 이름(`CONSTRAINT_1`)도 옮기지 않는다.
- 스크립트가 잠시 지웠다가 다시 만드는 대상 자신의 외래 키도 지어진 이름이면 이름 없이 만든다. 이 경우는 실행해 보지 않았다.
- 다른 종류의 DB로 새로 만드는 키와 인덱스의 이름은 전과 같다.
- 확인: H2 2.2.220(메모리)에서 이름이 겹치는 스키마에 스크립트를 실행하고 다시 비교했다.

### 기본값의 글자 (2026-12-29, 작업 1142)

- 증상(26.4.4까지): 기본값 `'Y'`와 `'y'`, `'a  b'`와 `'a b'`, `'a::b'`와 `'a::c'`가 같다고 나왔다. 또 `'a::b'`를 다른 종류의 DB로 옮기면 `'a'`가 됐다.
- 원인: 서버마다 다른 표기를 맞추느라 기본값 전체를 소문자로 바꾸고, 공백을 줄이고, PostgreSQL의 형 변환(`::형식`)을 지웠다. 따옴표 안의 글까지 바뀌었다.
- 고침: `SchemaComparer.simplifyDefault`가 따옴표 안의 글과 이름을 먼저 떼어 두고 나머지만 고친 뒤 되돌린다. 비교(`normalizeDefault`)와 다른 DB로 옮기는 상수(`toLiteral`)가 함께 쓴다.
  MySQL과 MariaDB가 `\'`로 쓰는 따옴표는 비교하기 전에 `''`로 바꾼다.
- 따옴표 밖은 전처럼 대소문자를 가리지 않는다: `getdate()`와 `GETDATE()`, `((1))`과 `1`, `N'Y'`와 `'Y'`는 같다.
- 확인: PostgreSQL 17, SQL Server 2022, MariaDB 11.8, MySQL 8.4, Oracle에서 표기만 다른 기본값 58개는 같고, 글이 다른 기본값 30개는 모두 다르다고 나왔다.
- 남은 것
  - 따옴표 안의 대소문자가 뜻을 바꾸지 않는 식도 다르다고 나온다: Oracle의 `HEXTORAW('4E')`와 `HEXTORAW('4e')`, 날짜 서식 `'YYYY'`와 `'yyyy'`.
  - 괄호 안의 빈칸(`lower('A')`와 `LOWER( 'A' )`)과 같은 뜻의 다른 함수(MariaDB `current_timestamp()`와 `localtimestamp()`)는 전처럼 다르다고 나온다.
  - Oracle의 `q'[…]'` 글에 따옴표가 들어 있으면 그 뒤의 글자는 전처럼 소문자로 비교한다.

### 정의의 공백 (2026-12-30, 작업 1345)

- 증상(26.5.1까지): 문자열 안의 공백만 다른 루틴, 뷰, 트리거가 같다고 나왔다. `RETURN 'a  b'`와 `RETURN 'a b'`, `SELECT "a  b"`와 `SELECT "a b"`가 그렇다. 줄 주석이 어디서 끝나는지도
  보지 않아, `-- note` 다음 줄의 `RETURN 1;`과 주석 안의 `-- note RETURN 1;`이 같다고 나왔다. 같다고 센 객체라 화면에도 스크립트에도 나오지 않았다.
- 원인: 글 전체의 공백을 하나로 모아 견주었다(`SchemaComparer.normalizeDefinition`).
- 고침: `DefinitionText`가 정의를 스크립트 파서의 규칙(`SQLRuleManager`, 방언의 `TPRuleProvider`)으로 나누어 읽는다. `E'..'`, `q'[..]'`, `\'`, 겹친 블록 주석처럼 방언마다 다른 것을 여기서 다시 정하지 않는다.

| 곳 | 비교 |
|---|---|
| 코드, 블록 주석 | 공백의 수와 줄바꿈은 무시한다(전과 같음). 공백이 있고 없고(`f(a)`와 `f( a )`)는 전처럼 다르다 |
| 줄 주석 | 안의 공백은 무시하고, 끝나는 자리는 본다 |
| 문자열, 따옴표로 싼 이름 | 그대로. CRLF와 LF만 같게 본다 |
| 달러 따옴표: `AS` 뒤에 오는 SQL이나 PL/pgSQL 루틴의 본문 | 코드로 읽는다. 그 안의 문자열, 이름, 줄 주석, 안쪽 달러 따옴표는 위와 같다 |
| 달러 따옴표: 그 밖의 글, 다른 언어의 본문, 언어를 알 수 없는 본문 | 그대로. CRLF와 LF만 같게 본다 |

- 본문을 코드로 읽는 까닭: PostgreSQL은 모든 본문을 `$function$…$function$`로 싸서 준다. 글자대로 견주면 들여쓰기만 바꾼 루틴이 모두 다르다고 나온다. 다른 서버에서는 본문이 처음부터 코드라 같다고
  나온다. 다른 언어에서는 공백이 코드다(PL/Python의 들여쓰기).
- CRLF와 LF를 같게 보는 까닭: 어느 것이 들어가는지는 저장한 도구와 운영 체제가 정하고 사용자가 고른 것이 아니다. 다르다고 하면 한쪽을 다른 도구로 저장했을 때 여러 줄 문자열이 든 루틴이 모두 다르다고
  나온다. 대신 문자열 안의 줄 끝만 일부러 다르게 만든 정의도 같다고 나온다.
- 속도: 규칙으로 읽는 것은 줄 끝 말고 공백이 다른 두 글뿐이다. 나머지는 글자를 견주거나 정규식 한 번으로 갈린다.
- 확인: PostgreSQL 17, SQL Server 2022, MySQL 8.4, MariaDB 11.8, Oracle의 두 스키마에 하나씩만 다른 루틴, 뷰, 트리거를 만들어 비교했다. 문자열, 이름, 줄 주석의 끝이 다른 것은 모두 나오고, 들여쓰기,
  주석 안의 공백, 줄 끝만 다른 것은 나오지 않는다. PostgreSQL과 SQL Server에서는 스크립트를 실행하고 다시 비교하면 차이가 없다.
- 남은 것
  - 아래 DDL 나란히 보기는 줄 앞뒤의 공백을 무시한다. 여러 줄 문자열에서 줄의 앞뒤 공백만 다르면 "정의가 다름"이라고 나오지만 칠해지는 줄이 없다.
  - 줄 주석이 홀로 있는 CR에서도 끝난다고 읽는다.
  - `]]`가 든 SQL Server 이름은 `]]` 뒤를 코드로 읽는다.

### 줄바꿈 (2026-12-30, 작업 1357)

- 증상(26.6.0까지): 스크립트가 CRLF를 모두 LF로 썼다. 다른 까닭으로 다르다고 나온 루틴, 뷰, 트리거를 옮기면 그 안의 문자열 값도 LF가 되고, 비교는 줄 끝만 다른 정의를 같게 보므로 알 수 없었다.
  테이블의 기본값, CHECK, 설명의 CRLF도 LF가 되었다. 이 셋은 값대로 비교하므로 스크립트를 실행해도 차이가 그대로 남았다.
- 원인: 스크립트를 글로 만들 때(`SourceScripts.renderScript`) 모든 문장의 CRLF를 LF로 바꾸었다. 드라이버가 만든 `CREATE TABLE`에 플랫폼의 줄바꿈이 들어 있어서다.
- 고침:
  - 문장은 가진 줄바꿈 그대로다. 줄바꿈이 섞인 정의도 그렇다. 앱이 붙이는 줄(`GO`, `DELIMITER`, 빈 줄)은 그 문장에 CRLF가 있으면 CRLF, 없으면 LF다. 나머지 줄은 LF다.
  - 드라이버가 만든 문장(`CREATE TABLE`, `ALTER TABLE …`)은 문자열과 따옴표로 싼 이름 밖의 CRLF만 LF로 쓴다(`DefinitionText.withLineFeeds`). 그러지 않으면 Windows에서 저장한 스크립트의 줄바꿈이 섞인다.
    루틴, 뷰, 트리거의 정의에는 하지 않는다. 서버가 코드의 줄바꿈도 저장한다.
  - Oracle은 `DBMS_METADATA`가 CRLF를 LF로 바꾸어 준다. 뷰, 딸린 트리거, 식 인덱스(작업 1365)의 줄바꿈을 사전의 글로 되돌린다([swing-sql-editor-plus.md](swing-sql-editor-plus.md) "줄바꿈").
- 줄 끝만 다른 정의는 전처럼 같다고 나오고 스크립트에 없다.
- 확인: PostgreSQL 17, SQL Server, MySQL 8.4, MariaDB 11.8의 두 스키마에서 CRLF, LF, 둘이 섞인 루틴, 뷰, 트리거와 기본값, CHECK, 설명을 옮겼다. 저장된 글이 원본과 같고(SQL Server는 정의의 끝 말고), 다시
  비교하면 차이가 없다. Oracle은 만든 스크립트의 글을 보았고 실행하지 않았다.
- 남은 것
  - MySQL과 MariaDB의 뷰는 드라이버가 서식한 글이라 Windows에서는 원본과 관계없이 CRLF다. 서버가 뷰의 줄바꿈을 저장하지 않고 문자열 안의 것은 `\r\n`으로 주므로 값은 같다.
  - 정의의 맨 앞과 맨 뒤의 빈 줄은 없어진다. SQL Server에는 정의의 끝에 줄바꿈이 하나 붙는다. 전과 같다.

### ENUM과 SET의 값 (2026-12-30, 작업 1349)

- 증상(26.5.1까지): `enum('a b','c')`와 `enum('ab','c')`, `enum('Y','n')`과 `enum('y','n')`이 같은 형식이라고 나왔다. MySQL, MariaDB의 `ENUM`과 `SET`, H2의 `ENUM`이 그랬고, SQL Server의
  `xml([dbo].[X  a])`와 `xml([dbo].[X a])`도 그랬다.
- 원인: 형식의 글 전체에서 공백을 지우고 소문자로 바꾸어 견주었다(`SchemaComparer.normalizeType`).
- 고침: 따옴표 안(`'…'`, `"…"`, `` `…` ``, `[…]`)은 그대로 둔다. 값의 `\'`와 `''`는 값의 일부로 읽는다. 배열의 `[]`, `[3]`은 따옴표가 아니다. 따옴표 밖은 전처럼 공백과 대소문자를 보지 않는다.
- 스키마에 속한 형식(PostgreSQL `s."T a"`, SQL Server 별칭 형식)은 전부터 이름을 그대로 견주었다(`isSameSchemaType`).
- MySQL과 MariaDB의 스크립트가 저장된 값에 하는 일(MySQL 8.4, MariaDB 11.8에서 잼):

| 바뀐 목록 | 있던 행 |
|---|---|
| 순서만 다름 | 값이 그대로다 |
| 대소문자만 다름, 대소문자를 가리지 않는 정렬 규칙 | 같은 값이다. 새 목록의 글자로 읽힌다(`Y` → `y`) |
| 값이 빠지거나 이름이 바뀜, `_bin` 정렬 규칙에서 대소문자가 다름 | 그 값을 쓰는 행이 있으면 서버가 문장을 거절하고(1265) 행은 그대로다. `sql_mode`가 strict가 아니면 `ENUM`은 빈 글자가 되고 `SET`은 그 값만 잃는다 |

- 마지막 줄은 문장 앞의 "sql_mode가 strict가 아니면 …" 주석이 알린다. MySQL 드라이버가 쓰는 주석이다([mysql-narrowed-columns.md](mysql-narrowed-columns.md) "스크립트의 주석"). 값을 잃지 않는, 순서나 대소문자만
  바뀐 목록에도 나온다.
- H2의 열 형식은 드라이버가 바꾸지 못해 차이와 "직접 바꾸세요" 주석만 나온다.
- 확인: MySQL과 MariaDB에서 스크립트를 실행하고 다시 비교하면, 서버가 거절한 열 말고는 차이가 없다. MySQL과 MariaDB의 같은 목록(`'it''s'` 포함)은 서로 같다고 나온다. H2와 SQL Server에서는 차이가 나오는 것을 보았다.
  ClickHouse `Enum8`과 DuckDB `ENUM`은 서버가 없어 형식의 글로만 확인했다.
- 남은 것: 역슬래시가 이스케이프가 아닌 DB(DuckDB, H2)에서 값이 역슬래시로 끝나면 그 뒤의 값은 전처럼 공백과 대소문자를 보지 않는다.

### 기본값 NULL (2026-12-29, 작업 1144)

- 증상(26.4.4까지, MariaDB에서 다른 종류의 DB로): 기본값이 없는 열마다 "기본값 NULL은(는) 복사하지 않았습니다"라는 주석이 나왔다. 대상에만 있는 기본값은 차이로 나오지 않고 스크립트에도 없었다.
- 원인: MariaDB는 기본값이 없고 NULL을 받는 열의 기본값을 `NULL`로 알린다. 이것을 옮길 수 없는 식으로 보았다. 다른 DB에서 `DEFAULT NULL`을 직접 쓴 열도 같다.
- 고침: 다른 종류의 DB끼리는 원본의 기본값 `NULL`을 기본값이 없는 것으로 본다. 주석을 쓰지 않고, 대상에만 있는 기본값은 차이로 나오며 스크립트가 지운다.
- 확인: MariaDB, MySQL, SQL Server에서 PostgreSQL로, PostgreSQL에서 MariaDB로 스크립트를 실행하고 다시 비교했다.

### 새 개체의 설명 (2026-12-29, 작업 1145)

- 증상(26.4.4까지): 원본에만 있는 테이블과 열을 만드는 스크립트가 설명을 말없이 빠뜨렸다. 다시 비교해야 차이로 나왔다.
- 고침(같은 종류의 DB): 새 테이블과 새 열에 원본의 설명을 쓴다. 문장은 있는 개체의 설명을 바꿀 때와 같고(`SchemaScriptGenerator.describeNew`) 스크립트의 맨 끝에 온다.
  MySQL과 MariaDB의 열은 `CREATE TABLE`과 `ADD` 안에 `COMMENT`로 쓴다.
- 새 키, 외래 키, 인덱스, 뷰, 트리거, 루틴은 스크립트가 문장만 만들고 대상의 개체가 없어서 설명을 쓰지 못한다(MySQL과 MariaDB의 키와 인덱스는 아래 "다시 만드는 개체의 설명"). 원본에 설명이 있으면 개체마다
  `-- <개체>: it is made without the source's description, …` 주석을 쓴다. MySQL 루틴처럼 정의에 설명이 들어 있으면 쓰지 않는다.
- 다른 종류의 DB로는 전처럼 설명을 옮기지 않는다. 새 개체의 원본에 설명이 하나라도 있으면 스크립트 끝에 주석을 한 줄만 쓴다.
- 확인: PostgreSQL 17, SQL Server 2022, MariaDB 11.8, MySQL 8.4에서 스크립트를 실행하고 다시 비교했다. 새 테이블과 새 열의 설명은 차이로 나오지 않았다.
  따옴표, 줄바꿈, `--`, `;`, `\`가 든 설명도 그대로 옮겨졌고, 스크립트가 문장으로 바르게 나뉘었다. Oracle은 확인하지 않았다.

### 다시 만드는 개체의 설명 (2027-01-02, 작업 1484)

- 증상(26.6.0까지): 스크립트가 지우고 다시 만드는 키, CHECK, 외래 키, 인덱스가 설명을 잃었다. 양쪽의 설명이 다르면 주석이 나왔지만, 같으면 아무 말이 없었다.
- 고침(같은 종류의 DB): 다시 만든 뒤 원본의 설명을 쓴다(`SchemaScriptGenerator.describeRemade`). 문장은 지운 개체의 드라이버가 준다(`DBSDescriptionStatement`: PostgreSQL `COMMENT ON CONSTRAINT|INDEX`,
  SQL Server `sp_addextendedproperty`). 새 개체는 아직 모델에 없어서 속성을 고치는 길로는 쓸 수 없다.
- MySQL과 MariaDB는 설명이 선언의 절이라 `CREATE INDEX`와 `ADD PRIMARY KEY|UNIQUE` 안에 `COMMENT`로 쓴다. 새 인덱스와 새 키도 같다. 키의 설명은 같은 이름의 인덱스에 있다.
- PostgreSQL과 SQL Server는 키와 그 인덱스의 설명이 따로이므로 둘 다 쓴다.
- 항목이 아니라 다른 변경 때문에 다시 만드는 것도 제 설명을 지킨다: 바뀌는 키를 가리키는 외래 키, 클러스터형 인덱스가 바뀌는 뷰의 다른 인덱스.
- 다른 종류의 DB에서는 설명을 비교하지 않으므로 대상의 설명을 지킨다. 원본의 설명은 쓰지 않으므로 대상이 받는 길이(MySQL 인덱스 1024자)를 넘지 않는다.
- 드라이버에 문장이 없거나 새 이름을 서버가 지으면 `-- <개체>: it is made without the source's description, …` 주석을 쓴다. 대상의 설명을 잃을 때는
  `-- <개체>: it is made again without its description. …`이다.

### MySQL과 MariaDB의 INVISIBLE 열 (2026-12-29, 작업 1145)

- 증상(26.4.4까지): `SELECT *`에 나오지 않는 `INVISIBLE` 열이 복사하면 보이는 열이 됐고, 다시 비교해도 같다고 나왔다. 생성 열은 새로 만들 때만 옮겨졌다.
- 고침: "표시 여부" 차이로 비교하고(`INVISIBLE`, `VISIBLE`), 새 테이블, 새 열, 바꾸는 열에 쓴다. 드라이버의 `extraInfo`에서 읽고 쓰며, 그 안의 다른 속성은 그대로 둔다.
- 다른 종류의 DB로 가는 새 열에는 `-- <열>: INVISIBLE not copied. SELECT * returns the column in the target.` 주석을 쓴다.
- 확인: MariaDB 11.8과 MySQL 8.4의 네 방향으로 새 테이블, 새 열, 바꾸는 열(생성 열과 `ON UPDATE`가 있는 열 포함)을 실행하고 다시 비교했다.
- 남은 것: MariaDB는 기본값이 없는 `NOT NULL` 열의 `INVISIBLE`을 거절한다("Invisible column must have a default value"). MySQL은 받으므로, MySQL에서 오는 그런 열은 문장이 거절된다.

### 다른 스키마의 테이블을 가리키는 외래 키 (2026-12-29, 작업 1146)

- 증상(26.4.4까지): 원본과 대상에 똑같이 있는 외래 키가 차이로 나오고, 스크립트가 대상의 키를 지웠다.
  - 다른 스키마를 이미 읽은 연결에서, 그 뒤에 만든 테이블을 가리키는 키가 그랬다. 비교는 고른 스키마만 새로 고치므로 다른 스키마의 목록은 낡은 채였다.
  - SQL Server는 참조 테이블도 열도 없는 키가 "다름"으로 나왔다. 처음부터 켜져 있는 항목이라 `DROP CONSTRAINT`와 "만들 수 없습니다" 주석이 나왔다.
  - MySQL, MariaDB, Oracle은 키의 제 열은 있지만 참조 테이블이 없어 역시 "다름"이 된다(26.4.4에서는 실행하지 않고 코드로 확인).
  - PostgreSQL은 그 키를 모델에서 뺐다. 대상의 키가 "대상에만 있음"으로 나왔고, 켜면 `DROP CONSTRAINT`가 나왔다. DDL과 키 목록에서도 말없이 빠졌다.
- 읽기(`PostgreSchema.findTable`, `SQLServerSchema.findTable`, `MySQLDataSource.findTable`, `OracleTableBase.findTable`): 참조 테이블이 목록에 없으면 그 이름 하나를 서버에서 읽어 목록에 넣는다([swing-grid-editing.md](swing-grid-editing.md)
  "다른 연결이 만든 테이블의 결과"의 길). 이미 있는 테이블 객체는 바꾸지 않는다. 읽지 못한 이름은 그 스키마를 새로 고칠 때까지
  다시 묻지 않는다(`TableCache.readReferencedTable`). 볼 권한이 없는 테이블의 키마다, 비교할 때마다 질의가 나가지 않게 하려는 것이다. 같은 세션에 열린 트랜잭션이 있어 묻지 못한 이름도 그렇다.
  - 그 이름의 다른 테이블이 목록에 있으면(지우고 다시 만든 테이블) 읽지 못한 것으로 둔다. 목록의 객체를 바꾸면 그것을 쓰는 디자이너나 결과 표가 다른 테이블에 저장할 수 있다.
  - SQL Server, MySQL, MariaDB에서 필터가 가린 테이블은 묻지 않는다.
- **볼 권한이 없는 참조 테이블(SQL Server, 2026-12-30, 작업 1369):** 서버는 그 외래 키를 알려 주지만 `sys.tables`에는 참조 테이블을 넣지 않는다. 26.6.0까지는 키를 읽는 질의가 두 목록을 안쪽 조인으로 묶어서
  키가 말없이 빠졌고, 비교에 "대상에만 있음"으로 나왔다. 이제 키를 참조 테이블 없이 읽어(`ForeignKeyCache`의 `LEFT OUTER JOIN`) 아래처럼 비교하지 않는다. 개체 탐색기의 키 목록에도 보인다.
  그런 키가 있는 테이블의 DDL은 키를 빼지 않고 오류로 멈춘다([table-ddl-read-errors.md](table-ddl-read-errors.md)). 서버의 답은 앱 안에서 흉내 냈고 권한이 없는 실제 로그인으로는 확인하지 못했다.
- PostgreSQL도 참조 테이블을 읽지 못한 키를 SQL Server처럼 열 없이 둔다. 키 목록에 보이고, DDL은 빠뜨리지 않고 오류로 알린다.
- 비교(`SchemaCompareItem.isUnread`): 참조 테이블이 없는 키는 읽지 못한 것이다. 그 키의 짝, 그리고 짝이 없으면 다른 쪽의 짝 없는 외래 키(이름만 다를 수 있다)는 모두 골라도
  지우거나 만들지 않고 주석이 된다: "t.fr: 바꾸지 않습니다. 한쪽에서 외래 키가 참조하는 테이블을 읽지 못해 비교할 수 없습니다. 두 연결을 새로 고친 뒤 다시 비교하거나 직접 확인하세요."
  - 드라이버와 상관없는 규칙이다. 참조 테이블 없이 키를 주는 Oracle의 모델에도 적용된다.
  - 같은 테이블의 다른 변경이 그 키를 지워야 하면(열의 형식) 대상의 키를 지웠다가 대상의 정의로 다시 만든다. 읽지 못한 쪽이 대상이면 다시 만들 수 없으므로 키를 그대로 두고 그 이유를 주석 하나로 쓴다. 그 열의 변경은 서버가 거부할 수 있다.
- 확인(SQL Server 2022, PostgreSQL 17, MySQL 8.4, MariaDB 11.8. 두 연결은 같은 서버의 두 데이터베이스, MySQL과 MariaDB는 서로를 비교함):
  - 다른 스키마를 읽은 뒤 만든 참조 테이블: 원본이 낡아도 대상이 낡아도 SQL Server와 PostgreSQL은 "같음"이고, MySQL과 MariaDB는 외래 키 차이가 없다. 목록에 있던 테이블 객체는 그대로다.
    고치기 전에 대상이 낡았으면 PostgreSQL은 이미 있는 키의 `ADD CONSTRAINT`(서버가 거부), SQL Server는 같은 키의 `DROP`과 `ADD`였다.
  - 같은 연결의 두 스키마: 네 DB 모두 "같음".
  - 지우고 다시 만든 참조 테이블(SQL Server, PostgreSQL), 이름만 다른 키: 주석만 나온다. 연결을 새로 고치면 "같음"이다.
  - 서버에 없는 테이블을 가리키는 MySQL의 키(`FOREIGN_KEY_CHECKS=0`): 첫 비교에서 한 번 묻고, 1분 뒤의 비교 두 번에서는 묻지 않는다.
  - SQL Server, MySQL, MariaDB의 테이블 필터는 전과 같다.
- Oracle은 한 스키마에서 확인했다: 목록을 읽은 뒤 다른 연결이 만든 테이블을 가리키는 키가 그 테이블을 찾는다(작업 1083). 다른 스키마의 테이블은 두 번째 사용자가 필요해 확인하지 못했다. 코드로는 같은 길이다.
- 확인하지 못한 것: 볼 권한이 없는 테이블과 GaussDB의 키.
  GaussDB는 제약 조건을 따로 읽어 참조 테이블의 이름을 모르므로 이름으로 읽지 않는다.
- 남은 것: 비교하는 연결이 모르는 새 스키마의 테이블을 가리키는 키는 읽지 못한 키로 나온다. 연결을 새로 고치면 맞다.

### Oracle의 스키마에 속한 형식 (2026-12-29, 작업 1152)

- 증상: `XMLTYPE`, `ANYDATA`, `SDO_GEOMETRY`나 사용자가 만든 객체 형식의 열이 있는 테이블은 Oracle끼리 비교해도 스크립트에서 빠졌다("형식이 대상에 없어"). 형식은 대상에
  있었다. 테이블 복사는 `SYS.XMLTYPE(2000)`을 써서 거절되었고(ORA-03060), 테이블 디자이너가 그런 열을 바꾸는 문장도 같았다.
- 원인은 둘이다.
  - 새 열에 형식의 이름만 적히고 형식 개체는 비어 있었다. 공통 코드(`JDBCTableColumn.setTypeName`)는 Oracle이 처음부터 가진 형식만 찾는다. 스키마 비교는 형식 개체로 "대상에
    있음"을 안다. 이제 `OracleTableColumn.setTypeName`이 스키마에 속한 형식도 찾는다.
  - 카탈로그는 이런 열의 길이로 저장된 값의 크기(2000, 3752)를 말한다. 형식의 길이가 아니므로 `OracleSQLDialect.getColumnTypeModifiers`가 스키마 이름이 붙은 형식에는
    길이를 쓰지 않는다.
- 이름을 따옴표로 감싸야 하는 형식(`"o1152q"`)은 `OracleDataSource.resolveDataType`이 찾지 못해 "Bad data type name"으로 멈췄다. 이제 따옴표를 떼고 찾는다.
- Oracle은 이런 형식과 `CLOB`, `NCLOB`, `BLOB`, `BFILE`의 열을 바꿀 때 문장에 열의 형식이 있으면 거절한다(ORA-22859, ORA-22296). NOT NULL이나 기본값만 바꿔도 같다. 형식을
  바꾸지 않은 `MODIFY`에는 이 형식들을 적지 않는다(`OracleTableColumnManager`). 디자이너와 스키마 비교가 이 문장을 함께 쓴다.
- 사용자가 만든 형식은 다른 스키마에 있으면 전처럼 대상 스키마의 같은 이름으로 바꿔 쓴다. 대상에 없으면 전처럼 테이블을 빼고 알린다.

### Oracle의 중첩 테이블 (2026-12-30, 작업 1066)

중첩 테이블(`CREATE TYPE … AS TABLE OF …`)인 열의 값은 Oracle이 만든 저장 테이블에 있다. 그 테이블을 부모와 잇는 숨은 열 `SYS_NC…$`와 그 열의 고유 키도 Oracle이 만든다.

- 증상(26.6.0까지): 저장 테이블이 따로 된 테이블로 나왔다. 원본에만 있으면 스크립트에 열이 없는 `CREATE TABLE … ( )`(ORA-00931)과 숨은 열의 `ADD UNIQUE`가 있었다. 저장 테이블이 없는
  `CREATE TABLE`은 Oracle이 거절했다(ORA-22913). 대상에만 있으면 부모와 저장 테이블을 모두 지우는 문장이 나와 뒤의 것이 실패했다.
- 고침
  - Oracle이 다른 테이블의 부분으로 만든 테이블은 비교하지 않는다(`OracleTable.isShadowTable`, 위 "SQLite 가상 테이블의 내부 테이블"과 같은 길). 중첩 테이블의 저장 테이블, 도메인 인덱스의 테이블
    (`SECONDARY`), 인덱스 구성 테이블의 넘침과 매핑 테이블이다. 탐색기에는 전처럼 나온다.
  - Oracle이 만든 숨은 열의 고유 키는 숨은 개체다(`OracleTableConstraint.isHidden`). 탐색기에서도 그 열처럼 나오지 않는다. 사용자가 INVISIBLE로 만든 열의 키는 전과 같다.
  - 새 테이블과 새 열의 문장에 `NESTED TABLE 열 STORE AS 테이블_열`을 쓴다(`OracleTableColumnManager.getNestedTableStorage`). Oracle은 이 이름을 스스로 정하지 않는다. 128바이트(12.2보다 앞은 30)를
    넘으면 자르고, 대상 스키마에 같은 이름의 테이블이 있으면 번호를 붙인다. 테이블 디자이너와 데이터 옮기기의 새 테이블도 같은 문장이다.
- 저장 테이블의 이름이 두 쪽에서 달라도 차이가 아니다. `VARRAY` 열에는 저장 테이블이 없다.
- 중첩 테이블 안의 중첩 테이블은 만들지 못한다. 안쪽 열의 이름도 적어야 하므로 Oracle이 거절한다.

### Oracle의 DEFAULT ON NULL (2027-01-02, 작업 1385)

`DEFAULT ON NULL 값`(12c부터)인 열은 `NULL`을 넣어도 기본값을 받는다. 23ai의 `DEFAULT ON NULL FOR INSERT AND UPDATE`는 고칠 때도 그렇다. Oracle은 이런 열을 NOT NULL로 두고, 기본값을 `ON NULL`
없이 다시 적으면 NOT NULL도 함께 없앤다.

- 증상(26.6.0까지): 모델이 `ON NULL`을 몰랐다.
  - 새 테이블과 새 열이 보통 `DEFAULT`로 만들어졌다. `ON NULL`만 다른 열은 같다고 나왔다.
  - `MODIFY`는 바뀌지 않은 기본값도 적으므로, 그런 열의 형식이나 기본값만 바꿔도 열이 말없이 NULL을 받게 되었다. 테이블 디자이너도 같았다.
  - 대상에만 있는 기본값은 차이로 나왔지만 스크립트가 지우지 않았다. `MODIFY`에 `DEFAULT`를 적지 않으면 Oracle은 기본값을 그대로 둔다. Oracle의 모든 열이 그랬다.
- 고침
  - `OracleTableColumn.getDefaultOnNull`이 `DEFAULT_ON_NULL`(12.1부터)과 `DEFAULT_ON_NULL_UPD`(23ai부터)를 `ON NULL`, `ON NULL FOR INSERT AND UPDATE`로 읽는다. 기본값과 따로 둔 것은 다른 종류의 DB와 비교하거나
    복사할 때 기본값만 쓰기 때문이다. 화면에 나오지 않는 속성이고, NULL을 받는 열에는 없다.
  - 비교는 두 쪽이 모두 Oracle일 때 이것을 기본값의 차이로 보인다(`ON NULL 5 | 5`).
  - `OracleTableColumnManager`가 `CREATE TABLE`, `ADD`, `MODIFY`에 적는다. 디자이너와 스키마 비교가 이 문장을 함께 쓴다.
  - `ON NULL`을 없애고 NOT NULL은 남기는 변경은 문장이 둘이다. 첫 문장에서는 열이 아직 NOT NULL이라 함께 적을 수 없다(ORA-01442).
  - 23ai에서 고칠 때의 기본값을 없애려면 `ON NULL FOR INSERT ONLY`로 적어야 한다. `ON NULL`만 적으면 전의 것이 남는다.
  - 지운 기본값은 `DEFAULT NULL`로 적는다. Oracle에는 기본값만 없애는 문장이 없다.
- 디자이너에서 이런 열의 NOT NULL을 끄면 `ON NULL`도 없어진다. Oracle은 둘을 따로 두지 못한다(ORA-30665).
- 대상이 받지 못하는 것은 쓰지 않고 열마다 주석으로 알린다(2027-01-02, 작업 1398, `SchemaScriptGenerator.resolveDefaultOnNull`). 26.6.0까지는 말없이 빠졌고, 작업 1385 뒤에는
  23ai 이전의 Oracle이 거절하는 문장이 나왔다.
  - 다른 종류의 DB에는 기본값만 옮긴다. `T.C: DEFAULT ON NULL은(는) 복사하지 않았습니다…`. 새 테이블, 새 열, 기본값을 바꾸는 열이 그렇다. 기본값이 두 쪽에서 같은 열은 `ON UPDATE`처럼 비교하지도
    알리지도 않는다. 대상에서는 `NULL`을 넣으면 거절된다. `BEFORE INSERT` 트리거로 같은 일을 할 수 있다(PostgreSQL, MySQL, MariaDB에서 확인).
  - 23ai 이전의 Oracle에는 `ON NULL`을 쓰고 `T.C: FOR INSERT AND UPDATE은(는) 복사하지 않았습니다…`로 알린다. 12.1 이전에는 기본값만 쓴다.
  - 그것만 다른 열에는 문장을 쓰지 않는다. 비교에서는 차이로 남는다.
  - 버전은 `OracleTableColumn`만 안다. `setDefaultOnNull`이 서버가 모르는 부분을 두지 않고, 비교는 대상의 새 열에 넣어 본 뒤 다시 읽는다.
  - 23ai 이전의 Oracle 대상은 23ai 서버의 연결 하나를 앱이 19와 11로 알게 해서 확인했다. 진짜 19c와 11g에서는 확인하지 못했다.

### Oracle의 기본 키와 NOT NULL (2027-01-02, 작업 1441)

- 증상: 대상에만 기본 키가 있으면 스크립트가 키를 지운 뒤 `MODIFY … NULL`을 쓰는데, 키 때문에만 NOT NULL이던 열에서는 Oracle이 거절한다(ORA-01451). 스크립트는 거기서 멈추고,
  앞에서 지운 키는 다시 만들어지지 않은 채로 남는다. 여러 테이블을 고르면 모든 테이블의 키가 없는 상태로 멈췄다. 26.6.0까지.
- 원인: `ALL_TAB_COLUMNS.NULLABLE`은 스스로 NOT NULL인 열과 기본 키에 들어서 NOT NULL인 열을 똑같이 `N`으로 알린다. 그러나 스스로 NOT NULL인 열만 CHECK 제약 조건(`"A" IS NOT NULL`)이 있고,
  키를 지우면 그것만 NOT NULL로 남는다. 나머지는 키와 함께 NULL 허용이 된다.
- 같은 원인의 다른 결과: 원본의 열이 키 없이 NOT NULL이면 두 열이 모두 NOT NULL로 보여 차이가 없다고 했지만, 키를 지우면 대상의 열이 NULL 허용이 되어 다시 비교할 때 차이가 나왔다.
- 고침
  - 대상이 Oracle이면 키 때문에만 NOT NULL인 열(`SchemaComparer.isRequiredByKey`)은 NULL 허용의 차이로 보지 않는다. 차이는 키에 있고, 키를 바꾸면 함께 없어진다.
    원본의 키에만 들어 NOT NULL인 열도 같다: 키를 만들면 NOT NULL이 된다(전에는 `MODIFY … NOT NULL`을 먼저 써서 원본에 없는 제약 조건이 남았다).
  - 키를 지우거나 바꿀 때, 키에서 빠지는 열이 원본에서 스스로 NOT NULL이면 키를 지운 뒤 `MODIFY … NOT NULL`을 쓴다(`SchemaScriptGenerator.restoreNotNull`). 키가 있는 동안에는 Oracle이 이 문장을
    거절하므로(ORA-01442) 열이 아니라 키의 변경에 속한다. 키를 고르지 않으면 쓰지 않는다.
  - 꺼진 NOT NULL(`NOT NULL DISABLE`)이 있는 열은 NULL 허용인데도 새 NOT NULL을 받지 않는다(ORA-01442). 꺼진 제약 조건을 먼저 지운다(`dropDisabledNotNull`).
- 서버에서 확인한 것: 키에 든 열이라도 스스로 NOT NULL이면 `MODIFY … NULL`이 된다. IDENTITY 열과 `DEFAULT ON NULL` 열은 자기 CHECK가 있어 키를 지워도 NOT NULL이다. `DEFERRABLE`이거나 꺼진 기본 키는
  열을 NOT NULL로 만들지 않는다.
- 남은 것: 사용자가 직접 쓴 `CHECK ("A" IS NOT NULL)`은 이름을 준 NOT NULL과 카탈로그에서 구별되지 않는다. 기본 키에 든 열에 그런 CHECK만 있으면 전처럼 `MODIFY … NULL`을 쓰고 거절된다.
- 확인(Oracle, 빈 표 13쌍): 키가 대상에만·원본에만 있음, 두 열의 키, 키 `(A, B)` → `(A)`와 `(A)` → `(B)`, IDENTITY, `DEFAULT ON NULL`, 스스로 NOT NULL인 키 열, 꺼진 NOT NULL, 형식·기본값도 다른 열. 고치기 전에는 첫
  `MODIFY … NULL`에서 멈췄고, 고친 뒤에는 모두 실행되고 다시 비교하면 차이가 없다. 키를 고르지 않으면 열의 문장만 나온다. PostgreSQL에서 Oracle로도 같다.
- 다른 제품: PostgreSQL 17, SQL Server, MySQL, MariaDB는 키를 지워도 열이 NOT NULL로 남으므로 전부터 맞다. 네 서버에서 같은 네 경우를 실행하고 다시 비교해 차이가 없음을 확인했다. SQLite는 있는 테이블의 키를
  바꾸지 못해 주석을 쓴다(코드로 확인).

### 드라이버가 바꾸지 못하는 NOT NULL과 기본값 (2027-01-02, 작업 1465)

- 증상: 대상이 H2이면 열의 NULL 허용이나 기본값이 달라도 스크립트에 문장도 주석도 없었다. 키에 새로 드는 열이 NULL 허용이면 뒤의 `ADD PRIMARY KEY`가 거절되어("Column must not be nullable") 이전 키만
  지워진 채 멈췄다. 26.6.0까지.
- 원인: 스크립트는 드라이버의 열 관리자가 쓰는 문장을 모은다. 공통(Generic) 드라이버는 저장된 열의 이 두 속성을 바꿀 수 없는데, 그 답을 버렸다. 주석은 SQLite에만 있었다.
- 고침(`SchemaScriptGenerator.changeClause`): 드라이버가 속성을 바꾸지 못하면
  - H2는 `ALTER TABLE … ALTER COLUMN … SET/DROP NOT NULL`, `SET DEFAULT …/DROP DEFAULT`를 쓴다. 다른 열 변경처럼 키를 지운 뒤, 새 키를 만들기 전이다. H2는 키를 지워도 열이 NOT NULL로 남고, 키에 든 열의
    `DROP NOT NULL`과 NULL 허용인 열의 `ADD PRIMARY KEY`를 거절하므로 이 순서여야 한다.
  - H2의 IDENTITY 열과 계산 열은 주석을 쓴다. H2는 IDENTITY 열의 `DROP NOT NULL`을 거절하고, 둘의 `SET DEFAULT`는 오류 없이 무시한다.
  - 다른 대상은 "드라이버가 열의 NOT NULL을 여기서 바꿀 수 없습니다" 주석을 쓴다.
- 대상별(NOT NULL): 문장을 쓰는 드라이버는 PostgreSQL, SQL Server, MySQL, MariaDB, Oracle(서버에서 확인), DB2, Exasol, Vertica(코드로 확인)이다. SQLite는 전부터 주석을 썼다. 전에는 아무것도 없다가 이제 주석이 나오는 것은
  그 밖의 공통 드라이버다: Altibase, CUBRID, Dameng, Firebird, GBase 8s, Hive, Mimer, SAP HANA, Timeplus와 자기 열 관리자가 없는 드라이버(DuckDB, HSQLDB, Derby 등). Firebird의 기본값은 드라이버가 바꾼다.
- 확인: H2 2.2.220(메모리)에서 H2끼리 아홉 테이블(키가 대상에만 있음, 바뀐 키, IDENTITY, 계산 열, 기본값, 뷰가 읽는 테이블, 따옴표가 필요한 이름)과 PostgreSQL에서 H2로 세 테이블을 비교해 스크립트를 실행했다. 거절된 문장이
  없고, 다시 비교하면 주석을 쓴 것만 남는다. SQLite는 주석만 나온다. PostgreSQL 17, SQL Server, MariaDB, MySQL의 스크립트는 전과 같다. 나머지 드라이버는 서버가 없어 코드로만 확인했다.
- 남은 것: H2의 열 형식은 전처럼 주석만 쓰며, 그 주석에는 테이블 이름이 없다.

### 대상이 모르는 IDENTITY (2027-01-02, 작업 1428·1429)

Oracle의 IDENTITY는 12.1부터 있다. `BY DEFAULT ON NULL`은 `NULL`을 넣어도 번호를 준다.

- 증상(26.6.0까지): 12.1 이전의 Oracle 대상에도 `GENERATED … AS IDENTITY`를 적어 `CREATE TABLE`과 `ADD`가 그 서버에서 실패할 문장이었다. 다른 제품에는 `ON NULL`이 말없이 빠졌다.
- 고침
  - 12.1 이전의 서버에서는 `OracleTableColumn.identity` 속성이 보이지 않고, `setIdentity`도 값을 두지 않는다. 버전은 `ON NULL`처럼 이 클래스만 안다. 그래서 스키마 비교, 테이블 디자이너, 열 복사가 함께
    맞는다. 디자이너에는 ID 열 칸이 없다.
  - 스키마 비교는 보통 열을 만들고 `T.C: IDENTITY은(는) 복사하지 않았습니다…`로 알린다. `ON NULL`이면 `GENERATED BY DEFAULT ON NULL AS IDENTITY`로 적는다(`SchemaScriptGenerator.noteNotGenerated`).
    "대상에서 직접 설정하세요"는 그 서버에서 할 수 없는 일이라 쓰지 않는다. 시퀀스와 트리거는 만들지 않는다.
  - 다른 제품에는 IDENTITY를 만들고 `T.C: ON NULL은(는) 복사하지 않았습니다…`로 알린다. PostgreSQL과 SQL Server는 `NULL`을 거절한다(확인함). MySQL과 MariaDB의 `AUTO_INCREMENT`는 `NULL`을 넣으면
    스스로 번호를 주므로(확인함) 알리지 않는다. 자동 생성을 아예 옮기지 못하는 대상(H2 등)은 전처럼 그 사실만 알린다.
- 데이터 전송이 새로 만드는 테이블에는 전부터 IDENTITY를 적지 않는다.
- 12.1 이전의 Oracle은 23ai 서버의 연결 하나를 앱이 11로 알게 해서 확인했다. 진짜 11g에서는 확인하지 못했다.

### 서버가 바꿔 저장하는 형식 이름 (2026-12-29, 작업 1134)

- 증상: 26.5.1까지는 스크립트를 실행한 뒤 다시 비교해도 같은 형식 차이가 나왔다. MySQL의 테이블을 Oracle과 비교하면 정수와 소수 열이 모두 `INTEGER | NUMBER(38,0)`처럼 나왔고,
  스크립트는 같은 문장을 끝없이 다시 썼다. MariaDB와 MySQL 사이는 `int(11) | int`가 정수 열마다 나왔다.
- 원인: 서버는 받은 형식을 자기 이름으로 바꿔 저장하는데 비교는 글을 본다. 이름만 다르면 형식 목록에서 찾아 같게 보았지만, 괄호 안이 다르면 다른 형식이었다.
- 고침: `StoredTypeNames`가 대상 서버의 이름으로 바꿔 비교한다. 어느 방향으로든 값을 잃지 않는 쌍만 같게 본다.

| 대상 | 같게 보는 것 |
|---|---|
| Oracle | `INTEGER`, `SMALLINT` = `NUMBER(38,0)`. `DOUBLE PRECISION` = `FLOAT`. `DECIMAL(p,s)` = `NUMBER(p,s)`. `NUMBER(p)` = `NUMBER(p,0)` |
| PostgreSQL | `numeric(p,0)` = `numeric(p)` |
| MySQL, MariaDB, TiDB | `BOOLEAN` = `tinyint(1)`, `BIT` = `bit(1)`, `INTEGER` = `int`. 표시 너비가 한쪽에만 있는 정수(`int` = `int(11)`)와 `year` = `year(4)` |
| SQLite | `NUMERIC(p,s)` = `NUMERIC`. `TINYTEXT(255)` = `TINYTEXT`처럼 길이가 한쪽에만 있는 형식. SQLite는 자릿수와 길이로 값을 제한하지 않는다 |
| SQL Server | `datetime2`, `datetimeoffset`, `time`에서 한쪽에만 자릿수가 있고, 대상의 자릿수가 원본 열의 것 이상일 때 |

- 너비는 클라이언트가 수를 채워 보이는 폭이고 담는 값과 관계없다. MySQL 8은 저장하지 않는다. 같은 종류 DB 사이(MySQL과 MariaDB)에도 이 줄은 적용된다. 그대로 다르게 보는 것:
  - `tinyint(1)`과 `tinyint`: 드라이버가 앞의 것만 참·거짓으로 읽는다.
  - `ZEROFILL`이 있는 열, 너비가 양쪽에 있고 서로 다른 열(`int(4) | int(11)`).
  - MariaDB의 `tinyint(1) unsigned`: MySQL 8은 이 너비를 저장하지 않아 차이가 계속 나온다.
- 정밀도 없이 소수 자릿수만 아는 수는 새 열에 자릿수를 주지 않는다(`DBStructUtils.copyDigits`, 2027-01-02, 작업 1045). SQLite의 드라이버는 `NUMERIC` 열의 소수 자릿수를 10이라고 말한다. 26.6.0까지는 비교와 데이터
  옮기기가 Oracle에 `NUMBER(38,10)`을 만들어 소수가 더 긴 값이 반올림될 수 있었다. 이제 `NUMBER`를 만든다.
- SQL Server에서 대상의 자릿수가 원본보다 적거나, 원본의 자릿수를 모르면 전처럼 다르다고 한다.
- 알려진 한계: MySQL과 MariaDB는 외래 키를 만들 때 그 열의 인덱스를 스스로 만든다. 다른 종류의 원본에는 없으므로 다시 비교하면 `INDEX P`가 "대상에만 있음"으로 나온다. 서버가
  외래 키에 쓰는 것이라 그대로 둔다. 대상에만 있는 것은 고르지 않는 한 스크립트에 들어가지 않는다.

### 소수 형식의 식별 열 (2026-12-29, 작업 1210)

- 증상: Oracle `NUMBER(10)`, SQL Server `decimal(18,0)`의 식별 열, 시퀀스가 기본값인 PostgreSQL `numeric(10,0)` 열을 MySQL이나 MariaDB에 만들면 테이블과 키는 만들어지고
  `AUTO_INCREMENT`를 거는 마지막 문장이 거절되었다(1063). 두 서버는 소수 형식의 자동 증가를 받지 않는다.
- 고침: 이런 열은 `BIGINT`로 만든다(`SchemaComparer.mapType`). `NUMBER(3)`도 `BIGINT`다.
  - 자동 증가가 실제로 걸리는 열만이다. 그 열로 시작하는 기본 키나 UNIQUE가 없으면 전처럼 소수 형식이고, 자동 증가를 걸지 못했다는 주석이 나온다.
  - 그 열을 외래 키로 참조하는 열도 `BIGINT`가 된다. 여러 테이블을 거쳐 참조해도 같다. 형식이 다르면 서버가 외래 키를 거절한다.
  - 다음 비교는 같은 규칙으로 형식을 정하므로 만든 `BIGINT` 열을 다르다고 하지 않는다.
  - 참조하는 테이블을 서버가 읽지 못하게 하면(다른 스키마에 권한이 없음) 그 열은 전처럼 소수 형식이다. 그 때문에 테이블을 보류하거나 스크립트를 멈추지 않는다. 연결 끊김과 취소는 전처럼 비교를 끝낸다.
- 이미 있는 소수 형식의 대상 열은 `BIGINT | decimal(38,0)`으로 나오고, 스크립트가 바꾼다. `BIGINT`보다 큰 값이 있으면 서버가 그 문장을 거절하고 값은 그대로다. `sql_mode`가
  strict가 아니면 서버가 값을 바꾸므로 스크립트가 전부터 하던 대로 주석으로 알린다.
- 테이블 복사는 이런 열을 전처럼 소수 형식으로 만들고 자동 증가를 걸지 않는다. 그 테이블을 비교하면 위의 차이가 나온다. 자동 생성 열의 값을 옮기지 않는 복사만 같은 규칙으로 정수 형식의 번호 열을 만든다(2027-01-02, 작업 1435,
  [swing-data-transfer.md](swing-data-transfer.md) "번호를 옮기지 않는 새 테이블").
- 자릿수 없는 소수 형식(Oracle `NUMBER`, PostgreSQL `numeric`)의 식별 열도 `BIGINT`다(2026-12-29, 작업 914). 시퀀스는 정수만 만들지만 Oracle은 이 열에 손으로 1.5를 넣게 해 준다. 그런 소수는 데이터를
  옮길 때 잘린다(1.5가 1). 지금의 모든 정수 열과 같다([swing-data-transfer.md](swing-data-transfer.md) "정수 열에 들어가지 않는 수").
- 2026-12-29 작업 1058: 다른 대상에도 같은 규칙을 쓴다(`DBStructUtils.getNumberingType`). 자릿수가 없는지는 원본의 형식으로 본다: 대상의 형식은 `decimal(38,10)`처럼 자릿수가 있다.

  | 대상 | 원본의 식별 열 | 26.5.1까지 | 지금 |
  |---|---|---|---|
  | PostgreSQL | 소수 형식(`NUMBER(9)`, `decimal(38,0)`, `NUMBER`) | `numeric`, 자동 증가 없이 주석만. 번호 없이 넣으면 실패 | `bigint GENERATED BY DEFAULT AS IDENTITY` |
  | MySQL, MariaDB | 자릿수 없는 소수 형식(Oracle `NUMBER`, PostgreSQL `numeric`) | `DOUBLE`. MySQL 8.4는 자동 증가를 거절 | `BIGINT` |
  | SQL Server | 자릿수 없는 소수 형식 | `float`. 서버가 `CREATE TABLE`을 거절(2749) | `bigint` |

  - SQL Server의 `numeric(9,0)`과 Oracle의 `NUMBER`는 서버가 식별 열로 받으므로 그대로다. PostgreSQL과 SQL Server는 키가 아닌 열에도 식별을 두므로 키가 없어도 `BIGINT`가 된다.
  - 원본 형식이 19자리 이상이거나 자릿수가 없으면 `BIGINT`에 담지 못하는 값이 있을 수 있다는 주석을 쓴다.
- 알려진 한계:
  - SQLite 대상은 전처럼 `NUMERIC`이고 자동 증가를 걸지 못했다는 주석이 나온다. SQLite는 `INTEGER PRIMARY KEY`에만 번호를 매긴다.
  - 새 테이블의 번호는 1부터다. 그 테이블로 행을 옮기면 SQL Server와 MySQL은 가장 큰 번호 다음부터 잇는데, PostgreSQL은 1부터라 다음 INSERT가 키에 겹친다. 원본이 정수 형식이어도 같다
    (`setval`로 맞춰야 한다).

### 대상에 없는 형식 (2026-12-27, 작업 887)

- 증상: 다른 종류 DB로 만드는 스크립트에서 대상이 이름을 모르는 형식이 엉뚱한 형식이 되었다. MySQL `char(5)`·`ENUM`·`SET`·`varbinary`가 PostgreSQL `oidvector(n)`,
  `datetime`이 Oracle `TIME WITH TZ`, SQL Server `nvarchar(20)`이 MySQL `LONG VARCHAR(20)`이 되었다. 대개 서버가 CREATE를 거부했지만, 길이가 붙지 않는
  `longblob`·`varbinary(MAX)`·`image`는 `oidvector` 열로, `year`와 `interval`은 날짜·시각 열로 그대로 만들어졌다.
- 원인: `DBStructUtils.mapTargetDataType`이 이름을 못 찾으면 대상의 기본 형식을 쓰는데, 그것을 받은 컨테이너에게 물었다. 데이터 옮기기는 데이터 소스를 주지만 스키마 비교는
  스키마를 주고, 스키마는 형식 제공자(`DBPDataTypeProvider`)가 아니라 `?`를 답한다. 그러면 대상 형식 목록의 첫 형식을 골랐다.
- 고침: 앞에서 찾은 형식 제공자에게 기본 형식을 묻는다. 이제 스키마 비교와 데이터 옮기기가 같은 형식을 만든다.
- 목록의 첫 형식은 더 고르지 않는다. 기본 형식(`varchar`)이 같은 종류의 형식이 아닌 `inet`·`cidr`·`macaddr`·범위·`tsvector`·`inet6`·`sql_variant`·`VECTOR`가 이 길로
  SQL Server `geometry`, PostgreSQL `int4multirange`, MariaDB `UUID`, Oracle `TABLE`이 되었다. 데이터 옮기기도 같았다. 이제 `varchar(100)`이다. 값은 글로 담기고,
  100자가 넘는 값은 서버가 거부한다. 원본의 이름을 그대로 쓰지 않은 이유: SQL Server가 거부되지 않고 `varchar`(한 글자)로 만들어졌다.
- 원본보다 좁거나 뜻이 바뀌는 기본 형식: 위의 형식과 배열·Oracle 객체는 `varchar(100)`, 이진 형식은 PostgreSQL에서 길이 없는 `bytea`, MySQL의 공간 형식도 PostGIS가 없으면 `bytea`(SQL Server는 `varbinary`).
- 남은 것 (데이터 옮기기는 전부터 같다. 형식을 정하는 곳이 DB별 방언이라 따로 다룬다)
  - 알리지 않고 값이 달라지던 형식(`RAW`, 배열, `ROWID` 등)은 작업 903에서 고쳤다([swing-data-transfer.md](swing-data-transfer.md) "원본에만 있는 형식"). 배열과 Oracle 객체는
    이제 긴 글이다. 전에 만든 테이블은 형식이 다르다고 나온다.
  - 만들어지지만 값을 받지 않던 형식(`year`, `interval`)과 거부되던 `hierarchyid`, 글 100자가 되던 `inet`·범위·`sql_variant` 등도 작업 903에서 고쳤다(같은 문서 "대상이 거절하던 형식").
    MySQL 공간 형식 → `bytea`·`varbinary`는 아직 값을 받지 않는다(옮길 때 오류).
- 확인: MySQL 8.4, MariaDB 11.8, SQL Server 2022, PostgreSQL, Oracle 26ai의 18방향에서 형식마다 두 길의 답이 같다(571개). 첫 네 DB에서 만든 테이블을 14방향으로
  비교해 스크립트를 실행하면 거부되는 문장이 없다. 달라진 형식의 값을 같은 형식의 열로 옮겨 읽었고, 위에 적은 것 말고는 원본과 같다. `cid`·`xid`·`tid`는 값을 옮겨 보지 않았다.

### 바꾸는 열의 크기 (2026-12-28, 작업 903)

- 증상: 다른 종류의 DB와 비교하면 목록과 스크립트의 `ALTER COLUMN`이 다른 크기를 말했다. MySQL `JSON`은 목록에서 `nvarchar(MAX)`인데 스크립트는 `nvarchar`(한 글자),
  Oracle `NCLOB`은 `nvarchar(4000)`, 글자 열을 바꾸는 `time(6)`은 `time(0)`이었다. 자릿수가 줄어든 열은 소수 초를 말없이 잃었고, 다음 비교에 같은 차이가 또 나왔다.
- 원인: `SchemaScriptGenerator.setColumnType`이 형식의 괄호를 원본 열의 종류로 읽어, 글이나 이진이 아닌 원본에서는 원본 열의 길이가 남았다. `(MAX)`와 `datetime2(3)`의 3은
  읽지 못했다. SQL Server의 카탈로그는 자릿수가 없는 형식에도 자릿수 0을 준다. 속성은 그 0을 빈칸으로 보여 "빈칸으로 바꾸기"가 바뀐 것 없음으로 건너뛰어지고, 새 형식이
  0을 물려받았다.
- 고침
  - 새 열과 같은 방법으로 드라이버가 형식의 글에서 크기를 읽는다(`setFullTypeName`). 어느 숫자가 길이이고 어느 숫자가 소수 자릿수인지는 드라이버만 안다.
    괄호가 없는 형식에는 원본 열의 자릿수를 넣지 않는다.
  - `SQLServerTableColumn.setDataType`이 자릿수가 없는 옛 형식의 0을 버린다. `decimal(10,0)`과 `datetime2(0)`의 0, 사용자가 넣은 0은 그대로다.
- 테이블 디자이너도 같은 속성으로 형식을 바꾼다. `varchar` 열을 `datetime2`로 바꾸면 이제 `datetime2(0)`이 아니라 `datetime2`다. 자릿수를 비운 채 글자 열을
  `decimal`로 바꾸면 전과 같이 `decimal(38,0)`이고, 서버가 `1.5`를 말없이 2로 만든다. 자릿수를 함께 넣어야 한다.
- 대상의 `varchar(MAX)` 열이 목록의 `varchar(100)`보다 긴 값을 가지면 서버가 `ALTER COLUMN`을 거절하고(2628) 값은 그대로다. 목록은 두 형식을 나란히 보일 뿐
  줄어든다고 따로 알리지 않는다.
- 다른 드라이버: MySQL, MariaDB, PostgreSQL, Oracle은 형식의 글을 통째로 바꾸고, H2의 열 형식은 드라이버가 바꾸지 못해 주석만 쓴다. DB2, Exasol, CUBRID, Dameng, Firebird,
  GBase 8s, Vertica는 코드로는 같은 길을 쓸 수 있으나 서버가 없어 확인하지 못했다. 같은 종류 DB 사이의 비교는 크기를 원본에서 읽는 것이 그대로다.
- 확인: MySQL, MariaDB, PostgreSQL, Oracle, H2의 열 133개를 SQL Server의 있는 열과 비교해 스크립트를 실행하고 다시 비교했다. 목록에 다시 나오는 것은 SQL Server가 거절하는
  MySQL `bit(8)`, `bit(64)`와 PostgreSQL 도메인 셋이고, 둘 다 형식의 매핑이 원인이라 작업 903의 다음 변경에서 다룬다.

### 저장된 값이 바뀌는 열 (2026-12-28, 작업 903)

- 증상: 다른 종류의 DB와 비교해 열을 글로 바꾸는 `ALTER`가 저장된 값을 오류 없이 바꾸었다. SQL Server는 실수 `123456789`를 `1.23457e+008`로 썼다.
- 고침: 서버가 저장된 값을 말없이 바꾸는 형식이면 `ALTER`를 쓰지 않고 주석을 쓴다(`SchemaScriptGenerator.keepStoredValues`). 새 열이나 새 테이블에 다시 옮기라고 알린다. 서버가 값을
  그대로 두거나 거절하는 형식은 전과 같이 `ALTER`를 쓴다. 차이 목록은 그대로다. 열의 형식과 함께 NULL 허용도 바꾸지 않고, 그 열 때문에 인덱스나 외래 키를 지우지 않는다.

| 대상 | 바꾸지 않는 열의 형식 | 서버가 하는 일 |
|---|---|---|
| SQL Server | `float`, `real` | 여섯 자리로 줄임 |
| | `datetime`, `smalldatetime` | `Feb 29 2024  1:14PM`: 초를 버림 |
| | `money`, `smallmoney` | 소수 둘째 자리까지 |
| | `binary`, `varbinary` | 바이트를 글자로 읽음 |
| MySQL·MariaDB | `float` | 여섯 자리로 줄임(`1234567.8` → `1234570`) |
| | `bit`, 공간 형식, `vector` | 바이트를 글자로 읽음 |
| | `binary`, `varbinary`, `blob` 종류. 테이블의 문자 집합이 UTF-8이 아닐 때만 | `latin1`에서 `가`가 `ê°€`로 읽힘 |
| PostgreSQL | `bytea` | `\x3132`라는 글 |
| | `money` | `$1,234.50`: 서버 지역의 꼴 |
| SQL Server, MySQL·MariaDB | 원본이 PostgreSQL 비트열인 숫자 열. 한 비트는 뺌 | `129`가 남는다. 새로 옮긴 행은 `10000001` |

- 값을 그대로 두어 `ALTER`를 쓰는 형식(측정함): SQL Server `date`, `time`, `datetime2`, `datetimeoffset`, 정수, `decimal`, `uniqueidentifier`, `bit`, `xml`(`nvarchar`로).
  MySQL·MariaDB `double`, `decimal`, 정수, `year`, `time(6)`, `datetime(6)`, `date`, `enum`, `json`, MariaDB `uuid`·`inet4`·`inet6`. PostgreSQL의 다른 형식.
- 서버가 거절하는 형식: SQL Server `sql_variant`, `hierarchyid`, `image`, `rowversion`, `geometry`. MySQL·MariaDB의 UTF-8 테이블에서 UTF-8이 아닌 바이트(1366). Oracle은 값이 있는 열.
- 빈 테이블도 같다. 값이 있는지 묻지 않으므로 주석이 나온다. H2의 열 형식은 드라이버가 바꾸지 못한다. DB2 등 다른 드라이버는 서버가 없어 재지 못했고 전과 같다.
- 글이 아닌 형식으로 바꾸는 열과 같은 종류 DB 사이의 비교는 다루지 않는다.

## 설계 결정

| 결정 | 이유 |
|---|---|
| 모델 코드를 `cmp.simple` 번들의 새 패키지에 | 이미 제품에 있는 비교 번들이고 쓰는 곳이 없었다. 새 번들은 피처·빌드 모듈을 바꿔야 한다 |
| 객체 모으기는 탐색기 노드, 테이블 부품은 모델 API | 시퀀스·루틴에 공통 API가 없다. 탐색기 구조는 모든 드라이버에 있다 |
| ALTER는 드라이버의 객체 관리자, 키·인덱스는 표준 SQL | 열 바꾸기 문법은 DB마다 크게 다르고 드라이버에 이미 있다. 키·인덱스 더하기는 SQL 표준이고 관리자로 만들려면 드라이버별 설정(구성 대화상자)이 필요하다 |
| 같은 종류 DB에서 인덱스가 있는 키는 원본 드라이버의 키 선언(모델 훅 `DBSTableConstraint.getKeyIndex`) | 표준 SQL은 SQL Server 키의 클러스터형·방향·놓인 곳을 잃는다. 원본 키의 선언은 원본 테이블 DDL과 같은 글이고 새 객체를 만들지 않는다. 대상 관리자로 새 키를 만들면 원본 키가 다른 테이블의 것이라 놓인 곳과 열 방향을 읽지 못한다 |
| 같은 종류 DB의 새 테이블은 원본 테이블을 관리자 옵션(`SQLTableManager.OPTION_STORAGE_SOURCE`)으로 넘겨 원본이 놓인 곳에 만듦. 파티션 함수·구성표·파일 그룹은 만들지 않고, 없으면 서버 오류(1921)로 멈춤 | 놓인 곳의 문법(`ON`, `TEXTIMAGE_ON`)은 드라이버의 테이블 DDL이 이미 쓴다. 구성표는 스키마의 개체가 아니라 비교 범위 밖이고, 서버의 오류가 없는 이름을 말한다 |
| 스크립트가 지우거나 바꾸는 키·인덱스·테이블·열에 기대는 대상의 외래 키는 고르지 않았어도 지우고 다시 만듦(원본에 짝이 있으면 원본 정의, 아니면 대상 정의). 비교하는 스키마 밖의 외래 키도 같다. `CASCADE`는 쓰지 않음 | 그대로 두면 키·테이블 지우기가 서버 오류로 멈춘다. 외래 키는 데이터 무결성이라 말없이 잃으면 안 되고, 다시 만들 수 없을 때만 주석과 함께 지운다 |
| 외래 키의 참조 열은 열마다의 참조 열(`DBSTableForeignKeyColumn.getReferencedColumn`)로 읽고, 참조 키(`getReferencedConstraint`)는 그것을 알려 주지 않는 드라이버에서만 씀 | MySQL·MariaDB는 키의 앞 열이나 UNIQUE가 아닌 인덱스를 가리키는 외래 키를 받고, PostgreSQL은 키의 열을 다른 순서로 가리킬 수 있다. 그때 참조 키의 열은 외래 키의 정의가 아니다. 열마다의 참조 열은 카탈로그 그대로다 |
| 다른 인덱스 위의 인덱스는 모델 훅(`DBSTableIndex.getBaseIndex`)으로 알고 뒤에 만들고 앞에 지움 | 비교 번들은 드라이버를 모른다. 기본 XML 인덱스가 먼저 있어야 하고, 그것을 지우면 보조 인덱스도 지워진다 |
| 바꾸는 속성만 모델 객체에 잠깐 넣고 되돌림(`resetChanges`), 객체 목록은 바꾸지 않음 | 관리자는 바뀐 객체에서 문장을 만든다. 목록까지 바꾸면 그 사이의 새로 고침과 겹쳐 객체가 두 번 남는다 |
| 시퀀스 옵션은 드라이버의 바꿀 수 있는 속성으로 비교하고 관리자의 ALTER로 맞춤 | 정의 글에는 현재 값이 들어가고, 바뀐 절만 써야 한다(Oracle ORA-04007). 현재 값·시작값은 데이터라 비교하지 않는다 |
| 시퀀스 형식은 비교하되 그 자리에서 바꿀 수 있는 PostgreSQL에서만 바꾸고, 다른 DB는 주석(DROP + CREATE 안 함) | 다시 만들면 시퀀스가 처음부터 다시 시작해 이미 나간 값이 다시 나온다 |
| 정의는 같은 종류 DB에서만 비교·복사 | 다른 종류 DB의 정의 변환(T-SQL ↔ PL/pgSQL)은 이 기능 범위 밖이다 |
| DROP 항목은 처음에 꺼 둠, 스크립트는 실행하지 않음 | 사용자 요구(브리프 "Safety"). 데이터를 잃는 문장은 사용자가 일부러 골라야 한다 |
| 뷰의 인덱스는 모델 훅(`DBSView.getViewIndexes`)으로 읽고 정의가 같은 뷰에서만 비교 | `getIndexes`를 바꾸면 Object Explorer와 결과 편집기의 키 찾기가 바뀐다. 정의가 다른 뷰는 `ALTER VIEW`가 인덱스를 모두 지우므로 인덱스를 따로 고를 수 없다 |
| 뷰는 드라이버가 주는 글로 그 자리에서 바꾸고, 안 되면 주석과 DROP + CREATE(`CASCADE` 없음) | 지우면 대상 뷰의 권한·트리거·설명·주석·규칙이 사라지고 읽는 뷰가 있으면 실패한다. PostgreSQL `CREATE OR REPLACE VIEW`는 열이 줄거나 이름·형식이 바뀌면 실패하고, `CASCADE`는 읽는 뷰를 말없이 지운다 |
| 설명은 같은 종류 DB에서 대상 관리자의 설명 속성으로 바꿈(개체를 다시 만들지 않음) | 설명 문장은 DB마다 다르고(확장 속성, `COMMENT ON`, `COMMENT` 절) 관리자가 이미 쓴다. 설명 하나 때문에 다시 만들면 대상의 다른 것(권한, 데이터)을 잃는다 |
| 결과는 탭마다(명령마다 새 탭) | 여러 비교를 나란히 둔다. 같은 원본·대상을 다시 비교하려면 Compare를 다시 누른다 |

## 알려진 한계

- 스키마 이름 바꾸기는 이름 뒤에 `.`이 오는 곳을 글자로 바꾼다. 문자열 안이나 스키마와 이름이 같은 별칭(`app_v1.col`)도 바뀔 수 있다. 스크립트는 검토용이다.
- 뷰의 인덱스는 SQL Server에서만 비교한다(위 "뷰의 인덱스"). 정의가 다른 뷰는 인덱스 항목 없이 원본의 인덱스를 모두 쓰고, 대상에만 있던 인덱스는 알림 없이
  사라진다. 인덱스 항목을 골라도 아래 DDL 나란히 보기는 뷰의 정의(인덱스 없음)를 보인다.
- 지우고 다시 만드는 뷰(위 "뷰 바꾸기": 열이 맞지 않는 PostgreSQL 뷰, 스크립트가 바꾸는 테이블을 읽는 뷰, 그 글을 주지 않는 드라이버의 뷰)는 대상의 권한·트리거·
  설명·주석·규칙을 잃고 다시 만들지 않는다. 일반 드라이버의 SQL Server 뷰도 아직 지우고 다시 만든다(주석 없음). Oracle은 정의에 원본의 트리거·권한·주석이
  들어 있어 그것은 다시 만들지만 대상에만 있던 권한은 잃는다. 스크립트가 읽는 테이블을 바꾸는 Oracle 뷰는 지우지 않는다(위 "뷰 바꾸기").
- Oracle 뷰를 그 자리에서 바꾸면 대상에만 있는 권한이 남는다. 스크립트는 권한을 거두지 않는다. Oracle 뷰의 정의 글(DDL 형식 FULL)에는 권한이 들어 있어 다시
  비교하면 그 뷰가 다르다고 나온다. DDL 형식이 COMPACT면 정의에 주석이 없어, 바꾼 뷰의 주석은 다시 만들어지지 않는다(Oracle이 지운다).
- 비교하지 않는 것: Oracle의 열 정렬 규칙(위 "PostgreSQL과 SQLite의 열 정렬 규칙"), 테이블의 기본 문자 집합, 테이블 저장 옵션(테이블스페이스, 파티션. 같은 종류 SQL Server의 새 테이블은 원본이 놓인 곳에
  만든다, 위 "새 테이블이 놓이는 곳"), 권한, 열 순서, 동의어·패키지·사용자 정의 형식 객체
  (열이 쓰는 형식은 스키마까지 비교한다). 대상에 없는 사용자 정의 형식은 만들지 않고, 그 형식을 쓰는 열·새 테이블·시퀀스·루틴을 스크립트에서 빼고 주석을 남긴다.
  루틴은 매개변수·반환 형식만 본다. 본문에서만 쓰는 형식(변수, 형 변환)과 Oracle 인자의 형식(드라이버가 형식 객체로 알려 주지 않는다)은 찾지 않아 실행할 때 실패할 수 있다.
  IDENTITY의 시작값·증가값은 같은 종류 SQL Server 사이에서만 비교·복사한다(다른 종류 DB 사이, PostgreSQL·Oracle identity의 START WITH·INCREMENT BY는 아님).
- 다른 종류 DB 사이에는 뷰·루틴·트리거·시퀀스의 정의를 비교·복사하지 않는다(있고 없음만 본다).
- 설명(위 "설명"): 다른 종류 DB 사이와 시퀀스는 비교하지 않는다. 새로 만드는 개체(원본에만 있는 테이블·열 등)의 설명은 쓰지 않는다(정의 글에 들어 있는 것만 들어간다).
  다음 비교에 설명 차이로 나오고 그 스크립트가 넣는다. 지우고 다시 만드는 키·인덱스·뷰·루틴과 관리자가 설명을 바꾸지 못하는 개체(SQL Server 인덱스·트리거·키,
  PostgreSQL 인덱스)는 주석만 남고 다시 비교해도 차이로 남는다. 설명이 같아도 다시 만들어진 개체는 대상의 설명을 잃는다(다시 비교하면 보인다).
  양쪽 정의 글에 각자의 설명이 들어 있으면 설명 차이를 따로 내지 않으므로, 짧은 설명이 우연히 정의 글에 들어 있으면 설명 차이를 놓칠 수 있다.
  MySQL·MariaDB 뷰는 설명이 없다. Oracle은 서버에서 확인하지 않았다.
- 스크립트가 다시 만드는 대상의 외래 키(위 "참조되는 키의 외래 키")는 표준 문법이라 SQL Server `NOT FOR REPLICATION`·`NOCHECK`, PostgreSQL `DEFERRABLE`·`MATCH`를
  잃고 설명도 잃는다. 고르지 않은 다른 외래 키 항목이 기대는 것 때문에 다시 만들어지면 원본 정의로 만들어진다.
- 새 테이블의 NOT NULL 열을 데이터가 있는 기존 테이블에 더하면(기본값 없이) DB가 거부할 수 있다. 형식 바꾸기가 데이터를 자를 수 있는지는 검사하지 않는다.
- PostgreSQL처럼 서버가 정의를 정규화해 돌려주는 DB는 서버 버전이 다르면 같은 뷰도 다르게 보일 수 있다.
- 드라이버에 객체 관리자가 없거나 관리자가 그 종류를 만들거나 지우지 못하면 "직접 하세요" 주석을 남긴다.
- 키 이름을 옮길지는 원본 표 DDL의 글에서 `CONSTRAINT <이름>`을 찾아 정한다(위 "키 이름"). 이름 안에 따옴표가 겹쳐 들어간 이름(`"a""b"`)은 찾지 못해
  대상 DB가 이름을 붙인다.
- 스크립트로 쓰지 못하는 자동 생성(다시 비교해도 남는 차이): 이미 있는 열의 SQL Server IDENTITY(시작값·증가값만 다른 것 포함)와 PostgreSQL·Oracle identity(드라이버가 새 열에서만 정한다,
  스크립트에 "직접 설정하세요" 주석. Oracle은 있는 열을 IDENTITY로 바꾸지 못한다, ORA-30673).
- Oracle IDENTITY → PostgreSQL: Oracle `NUMBER`·`NUMBER(p)`는 `numeric`으로 옮겨지고 PostgreSQL은 정수 형식에만 identity를 받으므로 주석이 남고,
  다시 비교하면 자동 생성 true/false 차이가 남는다(위 "Oracle IDENTITY와 PostgreSQL 소유 시퀀스").
- 이름이 `<테이블>_<열>_seq`가 아니거나(테이블 이름을 바꾼 뒤) 옵션을 바꾼 serial 시퀀스: 열은 `int4 DEFAULT nextval(…)`로 읽혀 시퀀스를 따로 만들므로, 대상의 시퀀스는 열에 소유되지 않는다(`OWNED BY` 없음).
  다른 종류 DB로는 옮기지 않는다는 주석이 남는다.
- 열이 만드는 시퀀스의 옵션(시작값, 증가값, 캐시)은 비교하지 않는다. 그 시퀀스는 열과 함께 기본 옵션으로 만들어진다.
- Oracle IDENTITY에 대해 돌려 보지 못한 것(위 "Oracle 화면 확인"): 데이터 옮기기는 코드로만 확인했고, ALWAYS 표의 MERGE는 만들기만 하고 실행하지 않았다.
  12c보다 오래된 Oracle은 서버가 없어 코드로만 확인했다.
- 시퀀스에서 비교하지 않는 것: 현재 값과 시작값(데이터이고, 바꾸면 시퀀스가 다시 시작한다), 드라이버가 속성으로 알려 주지 않거나 저장된 시퀀스에서 바꾸지 못하게 한 것
  (주석. 값의 형식은 예외로 비교한다). 관리자가 시퀀스를 바꾸지 못하는 드라이버에서는 증가값·최솟값·최댓값만 표준 절로 쓰고 다른 옵션은 주석을 남긴다.
- 시퀀스의 형식은 PostgreSQL에서만 스크립트로 바꾼다. SQL Server와 다른 DB에서는 다시 비교해도 "형식" 차이가 남는다(주석, 위 "시퀀스 형식"). PostgreSQL에서도 대상의 현재 값이
  원본의 형식·한계 밖이면 서버가 그 문장을 거부한다.

## 확인 (2026-11-08)

빌드한 Swing 제품(`-vm` JBR 25, 시험 작업 공간·`CHROMITE_DATA`는 작업 폴더)에 같은 프로세스 안에서 도는 시험 코드를 붙여 모델과 화면을 불렀다
(화면 좌표·전면 창 입력 없음, Swing API로 단추·트리·콤보만 다룸). DB: PostgreSQL 17(`chr_schema_compare` DB의 `cmp_src`, `cmp_tgt` 스키마),
SQL Server 2022(`chr_schema_compare` DB의 `cmp_ms` 스키마). 화면 문구는 OS 언어(한국어)로 나왔다.

- **PostgreSQL → PostgreSQL** (원본 `cmp_src`, 대상 `cmp_tgt`, 알고 넣은 차이): 결과 트리
  원본에만(테이블 `products`), 대상에만(테이블 `old_logs`, 뷰 `v_old`), 다름 5개: `customers`(열 `name` 형식 `varchar(100)`/`varchar(50)`·NULL 허용,
  열 `status` 기본값 `'active'`/`'new'`, 열 `legacy_code` 대상에만), `orders`(열 `amount` `numeric(12, 2)`/`numeric(10, 2)`, 외래 키 삭제 시 계단식/작업 안 함,
  인덱스 `ix_orders_customer` 원본에만, `ix_orders_amount` 대상에만, 트리거 `trg_orders_note` 원본에만), 뷰 `v_customer_orders` 정의, 루틴 `fn_total(int4)` 정의,
  시퀀스 `order_seq` 증가값 1/5. 상태 줄 "차이 8개, 같은 객체 2개". DROP 항목 3개는 꺼져 있고 도구 설명이 나온다.
  - `legacy_code`를 체크하고 스크립트 만들기 → 대상 연결(`PG compare`, 기본 스키마 `cmp_tgt`)의 새 쿼리 창에 열리고 실행되지 않았다(결과 탭 비어 있음).
    스크립트: FK 지우기 → 뷰 지우기 → `DROP COLUMN legacy_code` → `ALTER SEQUENCE … INCREMENT BY 1` → `CREATE TABLE products` → `ALTER COLUMN … TYPE`/`SET NOT NULL`/`SET DEFAULT`
    → PK·인덱스·FK(`ON DELETE CASCADE`) → 트리거 → 뷰 → 함수(`CREATE OR REPLACE`). 스키마 이름은 모두 `cmp_tgt`.
  - 그 스크립트를 psql로 대상에 실행(오류 없음)한 뒤 다시 비교: 남은 차이는 체크하지 않은 DROP 3개(`old_logs`, `v_old`, `ix_orders_amount`)뿐, 같은 객체 8개.
  - "대상에만"을 모두 체크한 스크립트에는 `DROP VIEW v_old`, `DROP INDEX cmp_tgt.ix_orders_amount`, `DROP COLUMN legacy_code`, `DROP TABLE old_logs`가 이 순서로 들어간다(뷰가 테이블보다 먼저).
  - DDL 나란히 보기: `v_customer_orders`를 고르면 원본 1줄(`o.amount`), 대상 2줄(`o.amount,`, `o.id`)이 칠해진다.
- **PostgreSQL → SQL Server** (테이블·열): 열 `email`·`status`의 형식(`varchar(200)` → 바꾼 형식 `nvarchar(200)`, 대상 `varchar(200)`), 열 `note`·인덱스·외래 키 원본에만,
  `extra_ms`·`ms_only` 대상에만, 테이블 `products` 원본에만. 뷰·루틴·트리거·시퀀스는 원본에만으로 나오고 스크립트에는 "직접 만드세요" 주석만 들어간다.
  `created_at`(원본 `now()`, 대상 `getdate()`)은 차이로 나오지 않는다. 스크립트는 `USE chr_schema_compare` + `GO` 배치로 쿼리 창에 열리고,
  `status`는 `DROP CONSTRAINT DF__…` → `ALTER COLUMN status nvarchar(20)` → `ADD DEFAULT 'active' FOR status`. sqlcmd로 실행(오류 없음) 뒤 다시 비교하면
  테이블·열·키·인덱스 차이는 없고 남은 것은 다른 종류 DB로 옮기지 않는 정의 객체와 체크하지 않은 DROP뿐이다.
- **SQL Server → PostgreSQL**(Swap 단추로 바꿈): 고치기 전에는 `int`/`int4`, `int`/`serial4`가 형식 차이로 나왔다. 고친 뒤 차이는 `extra_ms`, `ms_only`(원본에만)와 PostgreSQL에만 있는 정의 객체뿐이다.
- Tools > 스키마 비교…와 Object Explorer 메뉴 항목(도움말 글 포함)이 새 탭을 연다. Swap은 원본·대상의 연결·DB·스키마를 서로 바꾼다.
- 회귀 테스트는 실행하지 않았다(CLAUDE.md 7번). 영향받을 수 있는 기능: SQL Server 테이블 디자이너의 열 바꾸기(기본값 있는 열), Modify 스크립트(`SourceScripts`),
  Tools 메뉴·Object Explorer 메뉴.

## 남은 것

- SWT Simple compare(여러 객체의 속성 비교 보고서, HTML 파일 출력)는 옮기지 않았다. 구조 비교와 스크립트는 이 기능이 덮는다.
- 다른 종류의 DB 사이의 CHECK를 만들고 바꾸는 스크립트(위 "CHECK 제약 조건").
- 비교 결과 저장·다시 열기, 비교 설정(무시할 종류·이름 규칙).

## 변경 이력

- 2026-11-08 최초 작성 (`chromite/schema-compare`). SQL Server 열 관리자의 기본값 제약 조건 순서 고침(위 "SQL Server 기본값 제약 조건").
- 2026-11-12 DDL 나란히 보기를 텍스트 비교와 함께 쓰는 `TextDiffView`로(앱 변경 #105, `chromite/text-compare`): LCS를 지우고 모델의 Myers `Diff`, 색·줄 앞뒤 공백 무시·첫 차이로 이동은 그대로,
  좌우 맞춤 빈 행·낱말 표시·스크롤 맞춤·개요 띠가 더해짐([text-compare.md](text-compare.md) "스키마 비교와 함께 쓰기").
- 2026-11-28 스크립트 만들기 전 대상 주 세션의 열린 트랜잭션 질문(다른 PostgreSQL DB로 옮길 때만, `chromite/bind-default-context-transaction`,
  [swing-sql-editor-session-ui.md](swing-sql-editor-session-ui.md)). 스키마 비교 화면에서는 확인하지 않았다(같은 확인 코드). 회귀 테스트는 실행하지 않았다.
- 2026-11-29 스크립트가 주 세션을 옮기지 않음: 창이 대상 DB·스키마에서 열리고 위 질문은 지움(`chromite/commands-keep-main-session`,
  [swing-sql-editor-session-ui.md](swing-sql-editor-session-ui.md)). 회귀 테스트는 실행하지 않았다.
- 2026-11-30 스크립트 창을 `openPlacedScript`로 엶: 주 세션을 함께 쓰는 창에서 글의 `USE`가 그 세션을 대상 DB로 옮기던 것을 그 창의 자기 세션에서 돌게 함
  (`chromite/shared-modify-own-session`, [swing-sql-editor-session-ui.md](swing-sql-editor-session-ui.md) "개체의 곳으로 옮겨 가는 글"). 화면에서 비교를 돌려 확인하지 않았다(코드 읽기와 빌드).
  회귀 테스트는 실행하지 않았다.
- 2026-12-02 SQL Server 스크립트 가운데의 `USE <주 문맥의 DB>`를 없앰: 관리자의 동작을 `OPTION_SKIP_DEFAULTS_RESTORE`로 만들고, SQL Server 지우기 관리자가 그 옵션을 따름
  (앱 변경 #204, `chromite/mssql-delete-restore-tooltips`, 위 "SQL Server: 지우기 뒤의 USE"). 회귀 테스트는 실행하지 않았다. 영향받을 수 있는 기능: Schema Compare 스크립트(모든 드라이버의
  관리자 동작에 옵션이 붙음), SQL Server 프로시저·동의어·트리거 지우기.
- 2026-12-05 MariaDB 시퀀스의 증가값·최솟값·최댓값 비교와 만들기 글의 DB 이름(앱 변경 #224·#225, `chromite/schema-compare-sequences`, 위 "MariaDB 시퀀스"): `MySQLSequence`가
  정의를 읽을 때 값을 읽고 이름에 DB를 붙임. 알려진 한계에 MariaDB 기본 키 이름(1280)과 절 없는 ALTER SEQUENCE. 회귀 테스트는 실행하지 않았다.
- 2026-12-05 키 이름은 원본 테이블의 DDL이 선언할 때만 옮김(앱 변경 #254, `chromite/schema-compare-primary-key`, 위 "키 이름"): MariaDB의
  ``ADD CONSTRAINT `PRIMARY` PRIMARY KEY``(1280)가 `ADD PRIMARY KEY`가 되어 스크립트가 끝까지 돎, Oracle 자동 이름(`SYS_C…`)도 옮기지 않음. 알려진 한계의
  MariaDB 기본 키 줄을 지움. 회귀 테스트는 실행하지 않았다.
- 2026-12-05 SQL Server 스크립트의 겹친 `USE <대상 DB>` / `GO`를 없앰(앱 변경 #229, PR #453, `chromite/duplicate-script-prefix`): `SourceScripts.renderScript`가
  맨 앞 `USE` 배치와 같은 관리자의 `USE`를 뺀다. 2026-11-29부터 주 문맥의 기본 DB가 대상 DB와 다르면 관리자 동작 앞에 같은 `USE`가 다시 들어갔다.
  관리자 동작에는 돌아가는 `USE`가 없으므로(`OPTION_SKIP_DEFAULTS_RESTORE`, 위 "SQL Server: 지우기 뒤의 USE") 글 끝까지 뺀다
  ([swing-source-editor.md](swing-source-editor.md) "쿼리 창에서 실행할 수 있게 한 것"의 "SQL Server `USE`"). 화면에서 비교를 돌려 확인하지 않았다(코드 읽기). 회귀 테스트는 실행하지 않았다.
- 2026-12-06 자동 생성(AUTO_INCREMENT, IDENTITY)과 UNIQUE 제약 조건의 비교·스크립트, 정의·기본값 비교에서 대상 한정자 걷어 내기(앱 변경 #259·#260·#261,
  `chromite/schema-compare-identity-unique-view`, 위 "자동 생성과 UNIQUE"). 알려진 한계에 Oracle IDENTITY, PostgreSQL 소유 시퀀스, 이미 있는 열의 IDENTITY, SQL Server 시작값·증가값.
  회귀 테스트는 실행하지 않았다.
- 2026-12-06 Oracle IDENTITY를 읽고 만들고, 열이 만드는 시퀀스(Oracle `ISEQ$$`, PostgreSQL identity·serial)를 비교하지 않음(앱 변경 #285,
  `chromite/schema-compare-identity-oracle-postgresql`, 위 "Oracle IDENTITY와 PostgreSQL 소유 시퀀스"). `ext.oracle`·`ext.postgresql`·`cmp.simple`. 알려진 한계의 두 줄을
  Oracle → PostgreSQL numeric, 이름이 다른 serial 시퀀스, 열 시퀀스 옵션으로 바꿈. 회귀 테스트는 실행하지 않았다.
- 2026-12-06 #285 검토 뒤 이어서: Oracle 결과 집합 편집·디자이너·SQL 생성·SQL 내보내기를 두 빌드에서 화면으로 확인하고 "알아 둘 동작 변경"(MERGE, SQL 내보내기에서 IDENTITY 열이 빠짐)과
  12c보다 오래된 Oracle을 적음. 디자이너의 새 IDENTITY 열이 `… AS IDENTITY NULL`로 적혀 실패하던 것을 고침(`OracleTableColumnManager`, 위 "디자이너의 새 IDENTITY 열").
  ID를 비운 새 행의 ROWID·ORA-00904는 전부터 있던 결함으로 따로 기록(#288). 회귀 테스트는 실행하지 않았다.
- 2026-12-11 #281: SQL Server 스크립트 글에서 주석 줄을 따로 배치로 나눔(`SourceScripts.renderScript`, 머리말과 "직접 하세요" 주석이 뒤의 `CREATE VIEW`의 정의로 저장되었다).
  SQL Server IDENTITY 시작값·증가값을 비교하고 새 열에 옮김(`ext.mssql` `SQLServerTableColumn`·`SQLServerTableColumnManager`, `cmp.simple`). 위 "SQL Server: 주석과 모듈의 배치",
  "SQL Server IDENTITY 시작값·증가값". 알려진 한계의 IDENTITY 줄을 고침. 회귀 테스트는 실행하지 않았다. 영향을 받을 수 있는 기능: SQL Server의 Schema Compare 스크립트 글,
  SQL Server 열의 DDL 보기·테이블 디자이너의 새 IDENTITY 열 DDL(시작값·증가값을 읽은 그대로 씀), 같은 종류 DB 비교의 자동 생성 차이.
- 2026-12-11 SQL Server 암호화된 모듈의 정의가 글 `null`로 비교·복사되던 것을 고침(앱 변경 322, `chromite/mssql-encrypted-module-null`, 위 "읽을 수 없는 정의"):
  드라이버가 정의 자리에 읽을 수 없다는 주석을 두고, 비교는 주석뿐인 정의를 정의 없음으로 본다. `ext.mssql`·`cmp.simple`·`ui.swing`.
  고치기 전과 고친 빌드에서 화면으로 확인했다(암호화된 뷰·프로시저·함수·트리거, 대조로 암호화하지 않은 뷰·프로시저와 MariaDB 비교 스크립트는 같음).
  회귀 테스트는 실행하지 않았다. 영향받을 수 있는 기능: 모든 드라이버의 정의 비교와 정의 객체 만들기·바꾸기(주석뿐인 정의), SQL Server 정의 읽기
  (DDL 보기, SQL 생성 ▸ DDL, Modify, 일반 메타 모델의 프로시저·트리거 소스).
- 2026-12-20 결함 548(`chromite/defect-548-schema-compare-type-names`, 위 "사용자 정의 형식"): 같은 종류 DB에서 열의 사용자 정의 형식을 스키마까지 비교(원본 스키마는 대상 이름으로,
  따옴표 무시), 스크립트가 대상의 형식을 찾아 스키마를 붙여 쓰고 없으면 열·테이블을 빼고 주석, SQL Server 새 열의 `datetime2(n)`·`time(n)`·`datetimeoffset(n)` 소수 초 자릿수.
  `cmp.simple`·`ext.mssql`. 고치기 전과 고친 빌드에서 SQL Server·PostgreSQL로 확인했다. 회귀 테스트는 실행하지 않았다. 영향받을 수 있는 기능: 같은 종류 DB 비교에서
  사용자 정의 형식을 쓰는 열의 형식 차이, Schema Compare 스크립트의 새 열·새 테이블·형식 바꾸기, 데이터 옮기기가 SQL Server에 만드는 새 테이블(datetime2·time·datetimeoffset 열,
  스키마가 붙은 형식 이름, `DatabaseTransferUtils`).
- 2026-12-20 결함 555(`chromite/defect-555-oracle-sequence-start-fk-option`, `ext.oracle`만): Oracle 새 시퀀스가 원본의 `LAST_NUMBER`에서 시작(`START WITH`),
  Oracle 외래 키를 원본 이름으로 만들고 DDL 창의 Oracle 테이블 DDL에 외래 키가 나옴. 비교 모듈은 바꾸지 않았다. 회귀 테스트는 실행하지 않았다.
- 2026-12-20 결함 559(`chromite/defect-559-schema-compare-sequence-options`, `cmp.simple`만, 위 "시퀀스 옵션"): 시퀀스의 증가값·최솟값·최댓값 밖의 옵션(캐시, 순환, 순서,
  Oracle `KEEP`·`SCALE`·`EXTEND`·`SESSION` 등 드라이버가 바꿀 수 있는 속성)을 비교해 "정의가 다름"으로 알리고, 스크립트는 대상 드라이버의 관리자가 바뀐 절만 쓰는 `ALTER SEQUENCE`로 맞춘다.
  현재 값·시작값은 비교하지 않는다. Oracle 23.26, PostgreSQL 17, SQL Server 2022, MariaDB 11에서 확인했다. 회귀 테스트는 실행하지 않았다. 영향받을 수 있는 기능: 같은 종류 DB
  비교의 시퀀스 결과(새로 "정의가 다름"이 나옴)와 스크립트의 시퀀스 바꾸기.
- 2026-12-20 결함 567(`ext.postgresql`만, [postgresql-schema-ddl.md](postgresql-schema-ddl.md) "serial로 읽는 열"): PostgreSQL 서버 형식의 열은 serial로 다시 만들어 같은 열과 시퀀스가 될 때만(NOT NULL, 소유, 기본값 그대로, 이름, serial의 옵션) serial로 읽혀 그 시퀀스가 비교에서 빠진다. 옵션을 바꾼 serial의 시퀀스는 이제 보통 시퀀스로 비교된다. 회귀 테스트는 실행하지 않았다.
- 2026-12-20 결함 570(`chromite/defect-570-schema-compare-type-schema`, `cmp.simple`만, 위 "시퀀스·루틴이 쓰는 형식"): 시퀀스의 형식과 루틴의 매개변수·반환 형식이
  대상에 없으면 그 시퀀스·루틴을 빼고 주석(바꾸는 루틴은 대상의 것을 지우지 않음), 루틴을 짝짓는 이름의 인자 형식 스키마를 대상 이름으로 바꾸고 따옴표 없이도 짝지음.
  스키마 바꾸기 규칙(원본 스키마만 바뀜)은 맞았다. SQL Server 2022, PostgreSQL 17에서 고치기 전과 고친 빌드로 확인했다. 회귀 테스트는 실행하지 않았다.
  영향받을 수 있는 기능: 같은 종류 DB 비교의 루틴 짝짓기(오버로드된 루틴), Schema Compare 스크립트의 시퀀스·루틴 만들기와 바꾸기.
- 2026-12-20 결함 573(`chromite/defect-573-schema-compare-sequence-type`, `cmp.simple`만, 위 "시퀀스 형식"): 같은 종류 DB 시퀀스의 값 형식(`AS <형식>`)을 비교해 "형식" 차이로 알림(원본 별칭 형식의
  스키마는 대상 이름으로). 스크립트는 PostgreSQL에서 `ALTER SEQUENCE … AS <형식> MINVALUE … MAXVALUE …`(현재 값 그대로), SQL Server 등은 형식을 그 자리에서 바꿀 수 없다는 주석(DROP + CREATE 안 함).
  SQL Server 2022, PostgreSQL 17에서 고치기 전과 고친 빌드로 확인했다. 회귀 테스트는 실행하지 않았다. 영향받을 수 있는 기능: 같은 종류 DB 비교의 시퀀스 결과(새로 "형식" 차이가 나옴)와
  스크립트의 시퀀스 바꾸기(PostgreSQL에서 형식이 다르면 최솟값·최댓값이 형식 문장으로 옮겨 감).
- 2026-12-20 결함 579(`chromite/defect-579-schema-compare-doc-stale`, 문서만): "시퀀스 옵션"의 SQL Server 시퀀스 DDL 칸 줄을 고침. 결함 560·569부터
  그 칸에 시퀀스의 `CREATE SEQUENCE`가 보인다.
- 2026-12-20 결함 599: SQL Server 인덱스된 뷰를 바꾸거나 새로 만드는 스크립트가 뷰 다음에 원본의 인덱스를 씀(뷰의 DDL 원본, "인덱스된 뷰").
  전에는 바꾸는 뷰를 지우고 인덱스 없이 만들어 대상의 인덱스를 알리지 않고 잃었고, `NOEXPAND`로 읽는 뷰가 8171로 실패했다. 뷰가
  `supportsObjectDefinitionOption(OPTION_SKIP_INDEXES)`로 알린다(DB마다의 코드 없음). SQL Server 2022, PostgreSQL 17에서 고치기 전과 고친 빌드로
  확인했다. 회귀 테스트는 실행하지 않았다. 영향받을 수 있는 기능: 같은 종류 SQL Server 비교 스크립트의 뷰 만들기·바꾸기
- 2026-12-20 결함 601(`chromite/defect-601-compare-view-replace`, 위 "뷰 바꾸기"): 정의가 다른 뷰를 그 자리에서 바꿈(SQL Server `ALTER VIEW`, PostgreSQL
  열이 맞으면 `CREATE OR REPLACE VIEW`, 다른 트리거만 다시 만듦). 열이 맞지 않거나 스크립트가 뷰가 읽는 테이블을 바꾸면 전처럼 지우고 다시 만들되 `DROP` 앞에
  주석. 전에는 늘 지우고 다시 만들어 대상의 트리거·권한·설명·주석·규칙을 알리지 않고 잃었고, PostgreSQL은 읽는 뷰가 있으면 `DROP`에서 멈췄다.
  `OPTION_OBJECT_ALTER`(`SQLServerView`, `PostgreView`)와 `SQLDialect.isViewReplaceKeepingColumns()`(`PostgreDialect`). SQL Server 2022, PostgreSQL 17, MariaDB 11.8에서
  고치기 전과 고친 빌드로 확인했다. 회귀 테스트는 실행하지 않았다. 영향받을 수 있는 기능: 같은 종류 SQL Server·PostgreSQL 비교 스크립트의 뷰 바꾸기,
  PostgreSQL 뷰 속성의 정의 글(`objectDefinitionText`)
- 2026-12-20 결함 603(`chromite/defect-603-oracle-compare-view-replace`, 위 "뷰 바꾸기"): Oracle 뷰도 `OPTION_OBJECT_ALTER`를 받아 그 DDL 글
  (`CREATE OR REPLACE VIEW`와 트리거·권한·주석)로 그 자리에서 바꿈. 전에는 지우고 다시 만들어 대상에만 있던 권한을 알리지 않고 잃었다. 스키마 전체의 테이블 트리거
  읽기가 뷰의 트리거도 읽음: 전에는 그 뒤 뷰의 DDL에 `INSTEAD OF` 트리거가 없어 비교가 트리거를 보지 않았고 스크립트를 돌리면 대상 뷰의 트리거가 사라졌다.
  `isViewReplaceKeepingColumns()`는 Oracle에서 기본(거짓) 그대로(Oracle은 열이 바뀌어도 바꾼다). Oracle 23.26에서 고치기 전과 고친 빌드로 확인했다.
  회귀 테스트는 실행하지 않았다. 영향받을 수 있는 기능: 같은 종류 Oracle 비교의 뷰 비교와 스크립트, Oracle 뷰의 DDL 탭·SQL 생성(이제 뷰의 트리거가 늘 들어감),
  Oracle 뷰의 트리거 목록, 스키마의 Table triggers 폴더
- 2026-12-20 결함 604(`chromite/defect-604-oracle-view-replace-followups`, 위 "뷰 바꾸기"): 방언 훅 `SQLDialect.isTableChangeUnderViewAllowed()`(기본 거짓,
  `OracleSQLDialect` 참). Oracle에서는 스크립트가 읽는 테이블을 지우거나 바꾸는 뷰도 지우지 않고 테이블 변경 뒤에 그 자리에서 바꿈. 전에는 지우고 다시 만들어
  대상에만 있던 권한을 알리지 않고 잃었다. SQL Server·PostgreSQL 스크립트 글은 바이트 단위로 같다. Oracle 23.26에서 고치기 전과 고친 빌드로 확인했다.
  회귀 테스트는 실행하지 않았다. 영향받을 수 있는 기능: 같은 종류 Oracle·YashanDB 비교 스크립트의 뷰 바꾸기
- 2026-12-20 작업 606(`chromite/task-606-compare-mssql-view-indexes`, 위 "뷰의 인덱스"): SQL Server 인덱스된 뷰의 인덱스를 비교한다(이름, UNIQUE,
  열과 순서, 클러스터형). 정의가 같은 뷰는 고른 인덱스만 지우고·만들고·다시 만든다(클러스터형 먼저, 클러스터형을 지우면 남는 인덱스를 다시 만듦).
  모델 훅 `DBSView.getViewIndexes`(기본 빈 목록)와 `SQLServerView`의 구현, 스크립트 주석 둘(영어·한국어). 정의가 다른 뷰와 다른 DB의 결과·스크립트는 그대로다
  (SQL Server 2022, PostgreSQL 17에서 고치기 전과 고친 빌드로 확인). 회귀 테스트는 실행하지 않았다. 영향받을 수 있는 기능: SQL Server 같은 종류 비교의 뷰
  결과와 스크립트, `SQLServerView`의 인덱스 배치(DDL 탭·수정 글)
- 2026-12-20 결함 610(`chromite/defect-610-mssql-table-ddl-index-order`, 위 "인덱스의 순서"): 스크립트가 테이블의 클러스터형 인덱스를 다른 인덱스보다
  먼저 만든다(새 테이블, 더하는 인덱스, 바꾸는 인덱스). 전에는 이름 순이라 이름이 앞서는 비클러스터형 인덱스가 먼저 만들어지고 클러스터형 인덱스를 만들 때
  다시 만들어졌다. 클러스터형 인덱스가 없는 DB의 스크립트는 그대로다. SQL Server 2022에서 고치기 전과 고친 빌드로 확인. 회귀 테스트는 실행하지 않았다.
  영향받을 수 있는 기능: SQL Server(일반 드라이버 포함) 같은 종류 비교 스크립트의 인덱스 순서
- 2026-12-20 작업 607(`chromite/task-607-compare-descriptions`, 위 "설명"): 같은 종류 DB에서 테이블·열·뷰·루틴·키·인덱스·트리거의 설명을 비교하고, 설명만 다르면
  대상 관리자의 설명 문장만 씀(그 자리에서 바꾸는 정의 글에 이미 있으면 쓰지 않음, 바꾸지 못하거나 다시 만드는 개체는 주석 둘, 영어·한국어). 화면의 "설명" 속성과
  테이블 자신의 차이 선택(`isOwnSelected`). `PostgreForeignKeyManager`가 설명만 바뀐 외래 키를 지우고 다시 만들던 것을 `COMMENT ON CONSTRAINT`만 쓰게 고침.
  설명이 같은 비교의 결과·스크립트는 그대로다(SQL Server 2022, PostgreSQL 17, MariaDB에서 고치기 전과 고친 빌드로 확인). 회귀 테스트는 실행하지 않았다.
  영향받을 수 있는 기능: 같은 종류 DB 비교의 결과와 스크립트, 결과 트리의 확인란, PostgreSQL 외래 키의 Properties 편집(설명만 바꿀 때)
- 2026-12-20 SQL Server의 XML·공간·columnstore 인덱스가 원본 정의로 만들어짐(드라이버의 인덱스 정의가 비어 있지 않게 됨, 결함 611,
  [mssql-schema-ddl.md](mssql-schema-ddl.md) "XML·공간·columnstore 인덱스"). 전에는 표준 `CREATE INDEX 이름 ON 테이블 (열)`이라 columnstore 인덱스가
  일반 비클러스터형 인덱스로 만들어지고 XML·공간 인덱스는 1977로 실패했다. 비교 번들은 바꾸지 않았다. 보조 XML 인덱스의 순서는 위 "인덱스의 순서"의
  한계. SQL Server 2022에서 확인. 회귀 테스트는 실행하지 않았다
- 2026-12-20 결함 613(`chromite/defect-613-compare-key-clustering`, 위 "키의 클러스터형"): 키의 클러스터형 여부와 열 방향, 테이블 인덱스의 클러스터형 여부를
  비교하고, 같은 종류 DB에서 SQL Server 키를 원본 드라이버의 선언(`CLUSTERED`/`NONCLUSTERED`, `DESC`, `ON`)으로 쓰며, 클러스터형 키를 클러스터형 인덱스와 함께
  다른 키보다 먼저 만듦. 모델 훅 `DBSTableConstraint.getKeyIndex`(`SQLServerTableUniqueKey`가 키의 인덱스를 돌려줌). PostgreSQL·MariaDB의 결과와 스크립트는
  그대로다(SQL Server 2022, PostgreSQL 17, MariaDB에서 고치기 전과 고친 빌드로 확인). 회귀 테스트는 실행하지 않았다.
  영향받을 수 있는 기능: SQL Server(일반 드라이버 포함) 같은 종류 비교의 키·인덱스 결과와 스크립트의 키 문장·순서
- 2026-12-20 결함 614(`chromite/defect-614-compare-mssql-partition-xml-order`, 위 "새 테이블이 놓이는 곳", "인덱스의 순서"): 같은 종류 DB의 새 테이블을 원본이
  놓인 곳(SQL Server 파티션 구성표와 분할 열, 파일 그룹, `TEXTIMAGE_ON`)에 만들고(모델 옵션 `SQLTableManager.OPTION_STORAGE_SOURCE`), 다른 인덱스 위의 인덱스
  (SQL Server 보조 XML 인덱스, 모델 훅 `DBSTableIndex.getBaseIndex`)를 그 인덱스 뒤에 만들고 앞에 지움. 두 한계를 "인덱스의 순서"와
  [mssql-schema-ddl.md](mssql-schema-ddl.md)에서 뺌. PostgreSQL·MariaDB의 결과와 스크립트는 그대로다(SQL Server 2022, PostgreSQL 17, MariaDB에서 고치기 전과
  고친 빌드로 확인). 회귀 테스트는 실행하지 않았다. 영향받을 수 있는 기능: SQL Server 같은 종류 비교의 새 테이블 문장(`ON`, `TEXTIMAGE_ON`)과 인덱스
  지우기·만들기 순서
- 2026-12-20 결함 616(`chromite/defect-616-compare-referenced-key-fks`, 위 "참조되는 키의 외래 키"): 스크립트가 지우거나 바꾸는 키·인덱스·테이블·열에 기대는
  대상의 외래 키(비교하는 스키마 밖의 것 포함)를 먼저 지우고 키 뒤에 다시 만듦(`SchemaScriptGenerator.addDependentForeignKeys`, 메시지
  `script_foreign_key_not_remade`). 전에는 SQL Server 3725, PostgreSQL "other objects depend on it", MariaDB 1553·errno 150으로 키 지우기에서 멈췄다.
  SQL Server 2022, PostgreSQL 17, MariaDB 11.8에서 고치기 전과 고친 빌드로 확인. 회귀 테스트는 실행하지 않았다.
  영향받을 수 있는 기능: 같은 종류·다른 종류 비교 스크립트의 외래 키 지우기·만들기(키·인덱스·테이블·열 형식을 바꾸는 비교)
- 2026-12-20 결함 618(`chromite/defect-618-compare-fk-referenced-columns`, 위 "외래 키의 참조 열"): 외래 키의 정의와 스크립트의 참조 열을 외래 키 자신의
  열마다의 참조 열로 읽음(`SchemaComparer.getReferencedColumnNames`). 키의 앞 열만 가리키는 외래 키가 그 열로 시작하는 키·인덱스에 기댐
  (`SchemaScriptGenerator.isPartialReference`). MySQL 모델의 대신 만든 참조 키를 외래 키마다, 참조하는 열을 모두 넣어 만듦(`MySQLTable`). 전에는 MySQL·MariaDB의
  `REFERENCES p1 (a, b)`가 1239로 실패하고 같은 키의 다른 열을 가리키는 외래 키가 같다고 나왔으며, PostgreSQL은 다른 순서로 가리키는 외래 키를 `REFERENCES p9 ()`로
  써 잃었다. "참조되는 키의 외래 키"의 한계(참조 열이 인덱스 열과 같을 때만 찾음)를 뺌. MariaDB 11.8, MySQL 8.4, PostgreSQL 17, SQL Server 2022에서 고치기 전과
  고친 빌드로 확인. 회귀 테스트는 실행하지 않았다. 영향받을 수 있는 기능: 외래 키 비교와 스크립트(모든 DB), MySQL·MariaDB 외래 키의 참조 키(키가 아닌
  인덱스를 가리킬 때, 외래 키 속성의 참조 키 열)
- 2026-12-21 일반 모델 루틴의 짝짓기(결함 634, `chromite/defect-634-compare-generic-overloads`): 겹쳐 쓴 이름을 말하는 일반 메타 모델의 루틴을
  이름과 입력 인자 형식으로 짝지음. 전에는 이름으로만 짝지어 일반 PostgreSQL에서 다른 오버로드끼리 비교하고 동기화 글이 원본에도 있는 오버로드를
  지웠다. 자세한 것은 model-fixes.md "일반 모델 루틴의 Schema Compare 짝짓기". 회귀 테스트는 실행하지 않았다. 영향받을 수 있는 기능: 일반
  PostgreSQL·EDB·Redshift·Snowflake·Vertica 항목의 루틴 비교와 동기화 글
- 2026-12-21 짝짓기: Db2 for i·Db2 for z/OS·HSQLDB·Teradata·Informix·GBase 8s·Netezza의 일반 메타 모델도 겹쳐 쓴 이름을 말해 그 루틴을 이름과 입력 인자
  형식(읽은 매개변수)으로 짝지음(결함 657, model-fixes.md "다른 서버의 일반 모델 루틴 지우기"). 회귀 테스트는 실행하지 않았다. 영향받을 수 있는 기능:
  그 서버들의 루틴 비교(매개변수 읽기 오류가 비교를 멈춤)와 동기화 글의 루틴 지우기
- 2026-12-21 짝짓기: ext.generic "Db2 for LUW (Old 8.x)" 항목의 새 메타 모델과 Mimer 메타 모델도 겹쳐 쓴 이름을 말해 그 루틴을 이름과 입력
  인자 형식으로 짝지음(결함 661, model-fixes.md "다른 서버의 일반 모델 루틴 읽기"). 회귀 테스트는 실행하지 않았다. 영향받을 수 있는 기능: 그 두
  서버의 루틴 비교(매개변수 읽기 오류가 비교를 멈춤)와 동기화 글의 루틴 지우기
- 2026-12-25 SQL Server 모듈의 정의가 없는 까닭을 가림(결함 707, `chromite/defect-707-mssql-dropped-module-ddl`, 위 "읽을 수 없는 정의"): 지운 뷰·프로시저·
  함수·트리거의 DDL이 "암호화되었거나 VIEW DEFINITION 권한이 없습니다" 주석이었다. 이제 오류이고, 암호화·권한 없음·T-SQL 원본 없음은 저마다의 주석,
  시스템 모듈은 그 정의다. SQL Server 2022에서 고치기 전과 고친 빌드로 확인했다(뷰·프로시저·함수·테이블 트리거·DB 트리거마다 보통·암호화·지움, 지우고 다시
  만든 프로시저, 한 번 읽은 뒤 지운 프로시저·트리거, 권한 없는 `guest` 세션, 데이터 정렬이 다른 DB의 `]`·따옴표·한글 이름). 보통 모듈의 DDL은 고치기 전과
  같다. CLR 모듈은 시험하지 않았다. 일반 SQL Server 모델(`SQLServerMetaModel`)은 전처럼 빈 글이다. 회귀 테스트는 실행하지 않았다. 영향받을 수 있는 기능:
  SQL Server 뷰·루틴·트리거의 DDL 탭·DDL 보기·SQL 생성·Modify, 스키마 DDL, Schema Compare
- 2026-12-26 결함 731(`chromite/task-731-compare-without-alter-table`): `ALTER TABLE`이 없는 대상(SQLite 등)의 새 테이블은 키와 외래 키를 `CREATE TABLE` 안에
  넣고, 있는 테이블에서 할 수 없는 변경은 주석으로 씀(위 "ALTER TABLE이 없는 대상의 키"). 회귀 테스트는 실행하지 않았다. 영향받을 수 있는 기능: SQLite·Hive·
  Databricks·CUBRID 샤드가 대상인 Schema Compare, 그 대상으로의 테이블 복사(키 규칙을 공통 클래스로 옮김)
- 2026-12-26 작업 744(`chromite/task-744-compare-doubles`): 스크립트를 만들 때 지우고 만드는 객체를 모델 캐시와 탐색기에 반영하지 않고, 지우기 명령의 되돌리기는
  그 사이 다시 읽은 캐시에 옛 객체를 넣지 않음(위 "모델을 바꾸지 않는 스크립트 만들기"). `cmp.simple`·`model`·`model.jdbc`. 회귀 테스트는 실행하지 않았다. 영향받을
  수 있는 기능: Schema Compare 스크립트, 탐색기의 Delete·Rename 미리 보기, 테이블 디자이너의 열·키·인덱스 지우기와 취소, 모든 JDBC 드라이버의 열 목록 캐시
- 2026-12-27 고르기를 `CompareSidePicker`로 옮겨 데이터 비교와 함께 씀(`chromite/task-833-data-compare`). 동작은 그대로다.
- 2026-12-27 작업 845(`chromite/task-845-generated-column-change`): MySQL·MariaDB의 생성 열을 새로 만들 때 종류와 식을 옮김. 전에는 보통 열로 만들었다
  ([mysql-generated-columns.md](mysql-generated-columns.md)). `cmp.simple`·`ext.mysql`. 회귀 테스트는 실행하지 않았다.
- 2026-12-27 작업 875(`chromite/task-875-compare-system-schema`): 시스템 데이터베이스나 스키마에서 열면 목록의 첫 번째 것이 말없이 원본이 되던 것을 고침(위 "화면").
  회귀 테스트는 실행하지 않았다.
- 2026-12-27 작업 874(`chromite/task-874-schema-compare-narrow`): 좁은 창에서 고르는 칸을 두 줄로 두고 단추를 그 아래로 옮김(위 "화면"). 접는 일은 데이터 비교에서
  `CompareSidePicker`로 옮겨 함께 쓴다. 회귀 테스트는 실행하지 않았다.
- 2026-12-27 작업 881(`chromite/task-881-compare-column-charset`): 열의 문자 집합과 정렬 규칙을 옮기고 비교함(위 "열의 문자 집합과 정렬 규칙"). `cmp.simple`·`ext.mysql`·`ui.swing`.
  회귀 테스트는 실행하지 않았다. 영향받을 수 있는 기능: MySQL·MariaDB·SQL Server의 스키마 비교, 정렬 규칙이 다른 열을 바꾸는 스크립트.
- 2026-12-27 작업 833(`chromite/task-833c-data-compare-tables`): SQLite의 노드나 연결 노드에서 열면 원본이 비어 있던 것을 고침(위 "화면"). 데이터 비교도 같은 코드로
  시작할 곳을 찾는다. 회귀 테스트는 실행하지 않았다.
- 2026-12-27 작업 887(`chromite/task-887-postgres-type-mapping`): 대상이 모르는 형식에 목록의 첫 형식 대신 대상의 기본 형식을 씀(위 "대상에 없는 형식"). `com.seizia.chromite.model`.
  회귀 테스트는 실행하지 않았다. 영향받을 수 있는 기능: 다른 종류 DB 사이의 스키마 비교, 데이터 옮기기·테이블 복사·새 테이블로 가져오기의 대상 형식.
- 2026-12-28 작업 884(`chromite/task-884-compare-column-collation`): PostgreSQL과 SQLite 열의 정렬 규칙을 옮기고 비교함(위 "PostgreSQL과 SQLite의 열 정렬 규칙").
  `ext.postgresql`·`ext.sqlite`. 회귀 테스트는 실행하지 않았다. 영향받을 수 있는 기능: 두 DB의 스키마 비교, 데이터 전송이 만드는 테이블, PostgreSQL 열의 형식 변경과 테이블 DDL.
- 2026-12-28 작업 960(`chromite/task-960a-sqlite-untyped`): SQLite의 형식 없는 열을 형식 없이 만듦([sqlite-untyped-columns.md](sqlite-untyped-columns.md)). 회귀 테스트는 실행하지 않았다.
- 2026-12-28 작업 960(`chromite/task-960b-sqlite-stored-ddl`): SQLite 사이의 새 테이블과 열을 원본의 저장된 글로 만들고, `sqlite_sequence`의 행을 시퀀스로 비교하지 않음(위 "SQLite의 저장된 정의").
  `ext.sqlite`·`cmp.simple`. 회귀 테스트는 실행하지 않았다. 영향받을 수 있는 기능: SQLite·Cloudflare D1의 스키마 비교, SQLite 가상 테이블의 내부 테이블 지우기.
- 2026-12-28 작업 960(`chromite/task-960c-sqlite-compare-notes`): 두 SQLite 테이블의 형식 길이, 생성 식, CHECK, STRICT·WITHOUT ROWID 차이를 보이고 주석으로 알림
  (위 "SQLite에서 알리기만 하는 차이"). `ext.sqlite`·`cmp.simple`·`ui.swing`. 회귀 테스트는 실행하지 않았다. 영향받을 수 있는 기능: SQLite·Cloudflare D1의 스키마 비교.
- 2026-12-28 작업 1031(`chromite/task-1031-sqlite-internal-tables`): SQLite 가상 테이블의 내부 테이블을 비교하지 않음(위 "SQLite 가상 테이블의 내부 테이블"). `ext.sqlite`·`cmp.simple`.
  회귀 테스트는 실행하지 않았다. 영향받을 수 있는 기능: SQLite·Cloudflare D1의 스키마 비교.
- 2026-12-28 작업 1029(`chromite/task-1029-sqlite-index-conditions`): 부분 인덱스의 조건과 SQLite 인덱스의 식을 비교하고, 다른 종류의 DB에 조건 없이 만들지 않음(위 "인덱스의 조건").
  `ext.sqlite`·`ext.mssql`·`cmp.simple`·`ui.swing`. 회귀 테스트는 실행하지 않았다. 영향받을 수 있는 기능: 인덱스가 있는 테이블의 스키마 비교(모든 DB), SQLite 인덱스 만들기·지우기와 CREATE 문.
- 2026-12-28 작업 1030(`chromite/task-1030-generated-columns`): 다른 종류의 DB에 생성 열을 자동 생성 없이 만들고 식을 주석으로 씀(위 "생성 열과 다른 종류의 DB"). `cmp.simple`·`ext.oracle`.
  회귀 테스트는 실행하지 않았다. 영향받을 수 있는 기능: 다른 종류의 DB 사이의 스키마 비교(자동 생성 열, 기본값).
- 2026-12-28 작업 1039(`chromite/task-1039-key-indexes`): SQLite가 키로 만든 인덱스를 대상과 상관없이 키로 읽음(위 "SQLite가 키로 만든 인덱스"). `cmp.simple`.
  회귀 테스트는 실행하지 않았다. 영향받을 수 있는 기능: SQLite와 다른 종류의 DB 사이의 스키마 비교.
- 2026-12-28 작업 1044(`chromite/task-1044-key-not-null`): 다른 종류의 DB와는 기본 키 열을 NOT NULL로 비교하고 씀(위 "SQLite의 NULL을 받는 키 열"). `cmp.simple`.
  회귀 테스트는 실행하지 않았다. 영향받을 수 있는 기능: 다른 종류의 DB 사이의 스키마 비교(기본 키가 있는 테이블).
- 2026-12-28 작업 1048(`chromite/task-1048-foreign-key-rules`): 다른 종류의 DB가 쓰지 못하는 외래 키 규칙을 NO ACTION으로 만들고 비교함(위 "대상에 없는 외래 키 규칙"). `cmp.simple`.
  회귀 테스트는 실행하지 않았다. 영향받을 수 있는 기능: 다른 종류의 DB 사이의 스키마 비교(외래 키).
- 2026-12-28 작업 1053(`chromite/task-1053-include-columns`): 인덱스의 포함 열을 키 열로 쓰지 않고 따로 쓰고 비교함(위 "인덱스의 포함 열"). `cmp.simple`, `ext.postgresql`.
  회귀 테스트는 실행하지 않았다. 영향받을 수 있는 기능: 스키마 비교(인덱스).
- 2026-12-28 작업 1040(`chromite/task-1040-unindexable-keys`): 다른 종류의 DB가 키나 인덱스로 받지 않는 형식의 열이면 키와 인덱스를 만들지 않고 알림(위 "인덱스를 만들 수 없는 형식"). `cmp.simple`.
  회귀 테스트는 실행하지 않았다. 영향받을 수 있는 기능: 다른 종류의 DB 사이의 스키마 비교(키, 인덱스, 외래 키).
- 2026-12-28 길이 없는 문자 열(SQL Server `varchar(MAX)`)을 PostgreSQL `varchar(100)`으로 만들지 않음(작업 1054, `chromite/task-1054-invented-length`, 위 "길이 없는 문자 형식").
  `DBStructUtils`. 회귀 테스트는 실행하지 않았다. 영향받을 수 있는 기능: 다른 종류의 DB와의 스키마 비교, 다른 종류의 DB로 새 테이블이나 열을 만드는 데이터 옮기기
- 2026-12-28 작업 1040(`chromite/task-1040-remake-indexes`): SQL Server에서 인덱스가 쓰는 열은 인덱스를 지우고 바꾼 뒤 다시 만들고, 그럴 수 없으면 열을 바꾸지 않고 알림(위 "인덱스가 있는 열 바꾸기"). `cmp.simple`, `ext.mssql`.
  회귀 테스트는 실행하지 않았다. 영향받을 수 있는 기능: 대상이 SQL Server인 스키마 비교(열, 인덱스, 외래 키).
- 2026-12-28 작업 1072(`chromite/task-1072-keep-column-attributes`): SQL Server 열을 바꾸는 문장이 `MASKED`, `SPARSE`, XML 스키마 컬렉션을 지킴(위 "SQL Server 열이 지키는 성질"). `ext.mssql`, `cmp.simple`.
  회귀 테스트는 실행하지 않았다. 영향받을 수 있는 기능: SQL Server 열의 속성과 테이블 디자이너의 저장, 대상이 SQL Server인 스키마 비교.
- 2026-12-28 작업 1073(`chromite/task-1073-stale-container`): 원본에서 읽지 못했거나 가려진 객체를 없는 것으로 보지 않음(위 "읽지 못한 것과 없는 것"). `cmp.simple`, `ui.swing`, `model`.
  회귀 테스트는 실행하지 않았다. 영향받을 수 있는 기능: 스키마 비교의 모든 대상, 필터를 쓰는 연결의 스키마 비교.
- 2026-12-28 SQLite 글자 열이 선언한 길이를 지켜 다른 종류의 DB에 만들어지고, 그 열의 키와 인덱스도 만들어짐(작업 1060, `chromite/task-1060-sqlite-length`, [sqlite-text-length.md](sqlite-text-length.md)).
  전에 `text`나 `LONGTEXT`로 만든 테이블은 형식의 차이로 나온다. 회귀 테스트는 실행하지 않았다.
- 2026-12-28 작업 1138(`chromite/task-1138-mysql-expression-default`): MariaDB의 식 기본값을 MySQL에 괄호로 감싸 쓰고, 두 서버가 다르게 적은 같은 기본값을 같게 봄(위 "MySQL과 MariaDB의 기본값").
  `cmp.simple`, `ext.mysql`(`YEAR`의 기본값에 따옴표를 붙이지 않음). 회귀 테스트는 실행하지 않았다. 영향받을 수 있는 기능: MySQL·MariaDB의 스키마 비교, MySQL `YEAR` 열의 속성.
- 2026-12-28 다른 종류의 DB와 비교해 바꾸는 열이 목록과 같은 크기로 쓰임(작업 903, `chromite/task-903-0-compare-length`, 위 "바꾸는 열의 크기"). 회귀 테스트는 실행하지
  않았다. 영향받을 수 있는 기능: SQL Server가 대상인 스키마 비교, 테이블 디자이너의 SQL Server 열 형식 바꾸기.
- 2026-12-28 다른 종류의 DB에 만드는 열이 원본의 값을 모두 담는 형식이 됨(작업 903, `chromite/task-903-1-silent`, [swing-data-transfer.md](swing-data-transfer.md) "원본에만 있는
  형식"). 전에 만든 테이블은 형식의 차이로 나온다. 회귀 테스트는 실행하지 않았다.
- 2026-12-28 다른 종류의 DB와 비교해 글로 바꾸는 열의 저장된 값을 서버가 말없이 바꾸면 `ALTER` 대신 주석을 씀(작업 903, `chromite/task-903-1b-kept-values`, 위 "저장된 값이
  바뀌는 열"). 회귀 테스트는 실행하지 않았다. 영향받을 수 있는 기능: 다른 종류 DB 사이의 스키마 비교 스크립트.
- 2026-12-28 다른 종류의 DB에 만드는 열이 원본의 값을 거절하지 않는 형식이 됨. Oracle `JSON`에 길이를 쓰지 않음(작업 903, `chromite/task-903-2-refused`,
  [swing-data-transfer.md](swing-data-transfer.md) "대상이 거절하던 형식"). 전에 만든 테이블은 형식의 차이로 나온다. 회귀 테스트는 실행하지 않았다.
- 2026-12-28 작업 1140(`chromite/task-1140-on-update-timestamp`): MySQL·MariaDB 열의 `ON UPDATE CURRENT_TIMESTAMP`를 비교하고 옮김(위 "MySQL과 MariaDB의 ON UPDATE"). `cmp.simple`, `ui.swing`(차이의 이름), `ext.mysql`(열 문장의 쉼표).
  회귀 테스트는 실행하지 않았다. 영향받을 수 있는 기능: MySQL·MariaDB가 원본이나 대상인 스키마 비교, MariaDB의 열 저장.
- 2026-12-28 작업 1141(`chromite/task-1141-json-charset`): MariaDB의 열을 `JSON` 등으로 바꿀 때 문자 집합을 쓰지 않음(위 "MySQL의 JSON 열을 MariaDB로"). `ext.mysql`.
  회귀 테스트는 실행하지 않았다. 영향받을 수 있는 기능: MySQL·MariaDB의 열 만들기와 바꾸기.
- 2026-12-29 작업 1142(`chromite/task-1142-default-letters`): 기본값의 따옴표 안의 글을 그대로 비교하고 옮김(위 "기본값의 글자"). `cmp.simple`.
  회귀 테스트는 실행하지 않았다. 영향받을 수 있는 기능: 모든 DB의 스키마 비교에서 열의 기본값.
- 2026-12-29 작업 1144(`chromite/task-1144-default-null`): 다른 종류의 DB와 비교할 때 원본의 기본값 `NULL`을 기본값이 없는 것으로 봄(위 "기본값 NULL"). `cmp.simple`.
  회귀 테스트는 실행하지 않았다. 영향받을 수 있는 기능: 다른 종류의 DB끼리 하는 스키마 비교에서 열의 기본값.
- 2026-12-29 작업 1145(`chromite/task-1145-new-descriptions`): 새 테이블과 새 열에 원본의 설명을 쓰고, 그 밖의 새 개체에는 주석을 씀(위 "새 개체의 설명"). `cmp.simple`.
  회귀 테스트는 실행하지 않았다. 영향받을 수 있는 기능: 스키마 비교 스크립트가 만드는 모든 새 개체.
- 2026-12-29 Oracle `TIMESTAMP(n)`, `INTERVAL`의 자릿수 차이를 보고 스크립트에 씀(작업 1143, [swing-data-transfer.md](swing-data-transfer.md) "Oracle의 자릿수가 이름
  안에 있는 형식"). 전에는 새 테이블의 열이 `TIMESTAMP(6)`, `INTERVAL DAY TO SECOND(0)`이 되었다. 회귀 테스트는 실행하지 않았다.
- 2026-12-29 작업 1145(`chromite/task-1145-invisible-columns`): MySQL과 MariaDB의 `INVISIBLE` 열을 비교하고 옮김(위 "MySQL과 MariaDB의 INVISIBLE 열"). `cmp.simple`, `ui.swing`(차이의 이름).
  회귀 테스트는 실행하지 않았다. 영향받을 수 있는 기능: MySQL·MariaDB가 원본이나 대상인 스키마 비교.
- 2026-12-29 작업 1149(`chromite/task-1149-column-check`): 대상 MariaDB 열의 `MODIFY COLUMN`이 열의 CHECK를 지키게 함([mariadb-column-check.md](mariadb-column-check.md)). 회귀 테스트는 실행하지 않았다.
- 2026-12-29 작업 1147(`chromite/task-1147-mariadb-json`): MariaDB의 JSON 열을 `json`으로 비교하고 만듦(위 "MariaDB의 JSON 열"). 회귀 테스트는 실행하지 않았다.
  영향받을 수 있는 기능: MySQL과 MariaDB의 스키마 비교(형식의 차이, 새 테이블과 열, `MODIFY COLUMN`).
- 2026-12-29 작업 1146(`chromite/task-1146-other-schema-keys`): 다른 스키마의 새 테이블을 가리키는 외래 키를 읽고, 읽지 못한 키는 지우지 않음(위 "다른 스키마의 테이블을 가리키는 외래 키"). `cmp.simple`, `ext.postgresql`,
  `ext.mssql`, `ext.mysql`. 회귀 테스트는 실행하지 않았다. 영향받을 수 있는 기능: 스키마 비교, 네 DB의 외래 키 목록, PostgreSQL 테이블의 DDL.
- 2026-12-29 작업 1154(`chromite/task-1154-check-notes`): 새 테이블과 새 열이 받지 않는 CHECK를 주석으로, 두 쪽에 있는 테이블의 CHECK 차이를 결과에 알림(위 "CHECK 제약 조건").
  회귀 테스트는 실행하지 않았다. 영향받을 수 있는 기능: 모든 DB의 스키마 비교 결과(CHECK가 다른 테이블이 이제 "다름"이다)와 스크립트의 주석.
- 2026-12-29 작업 1097(`chromite/task-1097-h2-key-index`): H2가 제약 조건으로 만든 인덱스를 인덱스로 비교하거나 만들지 않음(위 "H2가 제약 조건으로 만든 인덱스"). 회귀 테스트는 실행하지 않았다.
  영향받을 수 있는 기능: H2가 원본이나 대상인 스키마 비교, H2 테이블의 DDL 탭(인덱스를 거르는 조회).
- 2026-12-29 작업 1153(`chromite/task-1153-h2-key-order`): H2의 여러 열 키가 적힌 순서로 비교되고 만들어짐. 26.4.4까지는 대상에 순서가 다른 키를 만들었다. 회귀 테스트는 실행하지 않았다.
  영향받을 수 있는 기능: H2가 원본이나 대상인 스키마 비교.
- 2026-12-29 Oracle의 스키마에 속한 형식(`XMLTYPE`, `ANYDATA`, `SDO_GEOMETRY`, 객체 형식)이 있는 테이블도 만들고, 그 형식에 길이를 쓰지 않음(작업 1152,
  `chromite/task-1152-oracle-schema-types`, 위 "Oracle의 스키마에 속한 형식"). 회귀 테스트는 실행하지 않았다. 영향받을 수 있는 기능: Oracle 열의 형식 표시, Oracle이 대상인
  테이블 복사와 스키마 비교, Oracle 테이블 디자이너. 같은 코드를 쓰는 YashanDB는 서버가 없어서 확인하지 못했다.
- 2026-12-29 작업 1083(`chromite/task-1083-unread-parts`): 한쪽이 읽지 못한 열·키·외래 키·인덱스를 없는 것으로 보지 않고 문장 대신 주석을 씀. 테이블의 목록을 모두 읽은 뒤에
  비교함([unread-table-parts.md](unread-table-parts.md)). 회귀 테스트는 실행하지 않았다. 영향받을 수 있는 기능: 스키마 비교의 결과와 스크립트.
- 2026-12-29 작업 1083(`chromite/task-1083-unread-parts-3`): 속성이나 키의 열을 읽다 난 오류를 "없음"으로 보지 않음. 연결 오류는 비교를 멈추고, 서버가 읽지 못하게 한 객체는 보류함([unread-table-parts.md](unread-table-parts.md) "비교하다 난 읽기 오류").
- 2026-12-29 작업 1187(`chromite/task-1187-unlisted-column-types`): 매개변수 형식을 읽지 못한 루틴과 이름이 같은 루틴은 문장 대신 주석을 씀([postgresql-unlisted-types.md](postgresql-unlisted-types.md)).
  회귀 테스트는 실행하지 않았다. 영향받을 수 있는 기능: 스키마 비교의 루틴.
- 2026-12-29 작업 1057(`chromite/task-1057-refused-type-changes`): Oracle, MySQL, MariaDB가 언제나 거부하는 형식 변경에 문장 대신 주석을 씀(위 "언제나 거부되는 형식 변경"). 회귀 테스트는 실행하지 않았다.
  영향받을 수 있는 기능: Oracle, MySQL, MariaDB가 대상인 스키마 비교의 열 변경, 그 열의 키와 인덱스.
- 2026-12-29 작업 1134(`chromite/task-1134-type-names`): 서버가 다른 이름으로 저장하는 형식을 같게 봄(위 "서버가 바꿔 저장하는 형식 이름"). 회귀 테스트는 실행하지 않았다.
  영향받을 수 있는 기능: 스키마 비교의 열 형식 차이.
- 2026-12-29 작업 1210(`chromite/task-1210-auto-increment-type`): MySQL과 MariaDB에서 자동 증가가 걸리는 소수 형식의 열과 그것을 참조하는 열을 `BIGINT`로 만듦(위 "소수 형식의 식별 열").
  회귀 테스트는 실행하지 않았다. 영향받을 수 있는 기능: Oracle, SQL Server, PostgreSQL에서 MySQL과 MariaDB로 가는 스키마 비교.
- 2026-12-29 작업 1212(`chromite/task-1212-encrypted-columns`): SQL Server의 `ENCRYPTED`와 `FILESTREAM`을 비교하고, 암호화한 열은 대상에 키가 있을 때만 만듦([mssql-schema-ddl.md](mssql-schema-ddl.md) "암호화한 열"). 회귀 테스트는 실행하지 않았다.
- 2026-12-29 작업 1212(`chromite/task-1212-temporal-tables`): SQL Server의 시스템 버전 관리 테이블을 이력까지 만들고 비교함([mssql-schema-ddl.md](mssql-schema-ddl.md) "시스템 버전 관리 테이블"). 회귀 테스트는 실행하지 않았다.
- 2026-12-29 작업 1076(`chromite/task-1076-column-attributes`): SQL Server 열의 `MASKED`, `SPARSE`, `ROWGUIDCOL`, `COLUMN_SET`, XML 스키마 컬렉션을 비교하고 씀(위 "SQL Server 열의 성질"). 회귀 테스트는 실행하지 않았다.
  영향받을 수 있는 기능: SQL Server가 원본이거나 대상인 스키마 비교.
- 2026-12-29 정밀도 없는 Oracle `NUMBER` 식별 열과 그 열로 이어지는 외래 키의 열을 MySQL과 MariaDB에서 `BIGINT`로 만듦(작업 914, `chromite/task-914-decimal-limits`, 위 "소수 형식의 식별 열"). 회귀 테스트는
  실행하지 않았다. 영향받을 수 있는 기능: 원본이 Oracle, 대상이 MySQL이나 MariaDB인 스키마 비교.
- 2026-12-29 작업 1041(`chromite/task-1041-mysql-unique-index`): MySQL과 MariaDB의 고유 키를 다른 종류의 DB의 고유 인덱스와 견주고, 외래 키에 필요한 인덱스를 알리지 않음(위
  "MySQL의 고유 키와 다른 종류의 고유 인덱스"). 회귀 테스트는 실행하지 않았다. 영향받을 수 있는 기능: MySQL이나 MariaDB와 다른 종류의 DB 사이의 스키마 비교(고유 키, 인덱스).
- 2026-12-29 작업 1064(`chromite/task-1064-index-options`): SQL Server 인덱스, 키, 테이블의 옵션을 비교함(mssql-schema-ddl.md "인덱스와 키의 옵션"). 회귀 테스트는 실행하지 않았다.
  영향받을 수 있는 기능: SQL Server 사이의 스키마 비교.
- 2026-12-29 작업 1058(`chromite/task-1058-identity-integers`): 소수 형식의 식별 열을 PostgreSQL에서도 BIGINT로 만들고, 자릿수 없는 것은 SQL Server에서도 그렇게 함(위
  "소수 형식의 식별 열"). 회귀 테스트는 실행하지 않았다. 영향받을 수 있는 기능: 다른 종류의 DB 사이의 스키마 비교(식별 열과 그것을 참조하는 열).
- 2026-12-29 작업 853(`chromite/task-853-compare-generated`): 같은 제품의 생성 열을 식과 종류까지 만들고 견줌(위 "같은 제품의 생성 열"). Oracle 가상 열, SQL Server 계산 열, PostgreSQL 생성 열을 바꾸는 문장도 고침.
  회귀 테스트는 실행하지 않았다. 영향받을 수 있는 기능: 생성 열이 있는 테이블의 스키마 비교, 테이블 디자이너와 속성 탭의 생성 열, SQLite 생성 열의 결과 편집과 SQL 생성.
- 2026-12-29 작업 1059(`chromite/task-1059-index-names`): 인덱스 이름이 스키마에서 하나여야 하는 다른 종류의 DB로 옮길 때 겹치는 이름에 테이블 이름을 붙임(위 "다른 종류의 DB의 인덱스 이름").
  회귀 테스트는 실행하지 않았다. 영향받을 수 있는 기능: 다른 종류의 DB 사이의 스키마 비교(인덱스).
- 2026-12-29 작업 1270(`chromite/task-1270-memory-compare`): SQL Server의 메모리 최적화 테이블을 메모리 최적화 테이블로 만들고 견줌(위 "메모리 최적화 테이블").
  회귀 테스트는 실행하지 않았다. 영향받을 수 있는 기능: SQL Server의 스키마 비교(새 테이블, 키, 인덱스, 외래 키), SQL Server에서 다른 종류의 DB로의 비교.
- 2026-12-29 작업 1289(`chromite/task-1289-names`): 메모리 최적화 테이블의 키 설명이 옮겨지지 않는다는 주석을 더하고, 스크립트의 주석에서 인덱스를 테이블과 함께 적음(`스키마.테이블.인덱스`). 이름이 같은 두 인덱스의 주석이 같아 보였다.
  회귀 테스트는 실행하지 않았다. 영향받을 수 있는 기능: 모든 DB의 스키마 비교 스크립트에서 인덱스에 관한 주석.
- 2026-12-29 작업 1154(`chromite/task-1154-check-items`): 같은 종류의 DB끼리(PostgreSQL, MySQL, MariaDB, Oracle, H2) CHECK를 테이블 아래의 항목으로 비교하고 스크립트가 만들고 바꾸고 지운다("CHECK 제약 조건"). 26.5.1까지는 주석만 썼다. 회귀 테스트는 실행하지 않았다. 영향받을 수 있는 기능: 스키마 비교와 동기화 스크립트, MySQL·Oracle의 제약 조건 목록.
- 2026-12-29 작업 1154(`chromite/task-1154-mssql-checks`): SQL Server끼리도 CHECK를 항목으로 비교하고 스크립트가 만들고 바꾸고 지운다("SQL Server의 CHECK"). SQL Server와 다른 종류의 DB 사이에서는 한쪽에만 CHECK가 있으면 알린다. 회귀 테스트는 실행하지 않았다. 영향받을 수 있는 기능: SQL Server의 스키마 비교와 동기화 스크립트, 테이블의 CHECK 목록.
- 2026-12-29 작업 1154(`chromite/task-1154-mariadb-checks`): MariaDB끼리 열에 붙은 CHECK도 항목으로 비교하고 스크립트가 열의 정의로 만들고 바꾸고 지운다("MariaDB의 열에 붙은 CHECK"). 회귀 테스트는 실행하지 않았다. 영향받을 수 있는 기능: MariaDB의 스키마 비교와 동기화 스크립트, MySQL·MariaDB의 열을 만들고 바꾸는 문장.
- 2026-12-29 작업 1154(`chromite/task-1154-check-rights`): 로그인이 정의를 볼 수 없는 SQL Server 테이블의 CHECK를 없는 것으로 보지 않는다("SQL Server의 CHECK"). 회귀 테스트는 실행하지 않았다. 영향받을 수 있는 기능: SQL Server의 스키마 비교와 동기화 스크립트.
- 2026-12-29 작업 1300(`chromite/task-1300-h2-key-names`): H2끼리 서버가 지은 이름의 키와 인덱스를 이름 없이 만든다("H2가 지은 이름"). 회귀 테스트는 실행하지 않았다. 영향받을 수 있는 기능: H2의 스키마 비교와 동기화 스크립트.
- 2026-12-29 작업 1307(`chromite/task-1307-check-backslash`): 대상 세션이 `NO_BACKSLASH_ESCAPES`면 역슬래시가 든 CHECK를 쓰지 않고 알린다. 회귀 테스트는 실행하지 않았다. 영향받을 수 있는 기능: MySQL과 MariaDB의 스키마 비교와 동기화 스크립트.
- 2026-12-29 작업 1074(`chromite/task-1074-keep-default`): SQL Server에서 열을 바꾸는 문장이 실패해도 열이 기본값을 잃지 않는다("SQL Server 기본값 제약 조건"). 회귀 테스트는 실행하지 않았다. 영향받을 수 있는 기능: SQL Server의 스키마 비교와 동기화 스크립트, 테이블 디자이너와 속성 화면의 열 바꾸기.
- 2026-12-30 작업 1291(`chromite/task-1291-checks-not-compared`): CHECK를 읽지 않는 드라이버가 있으면 비교 결과가 CHECK를 비교하지 않았다고 알린다("CHECK 제약 조건"). 회귀 테스트는 실행하지 않았다. 영향받을 수 있는 기능: 스키마 비교 결과 화면.
- 2026-12-30 작업 1345(`chromite/task-1345-compare-literals`): 같은 종류 DB의 뷰, 루틴, 트리거를 비교할 때 문자열과 이름 안의 공백, 줄 주석의 끝을 본다("정의의 공백"). 회귀 테스트는 실행하지 않았다. 영향받을 수 있는 기능: 스키마 비교 결과와 스크립트.
- 2026-12-30 작업 1349(`chromite/task-1349-enum-values`): 형식을 비교할 때 따옴표 안의 공백과 대소문자를 본다("ENUM과 SET의 값"). 회귀 테스트는 실행하지 않았다. 영향받을 수 있는 기능: 스키마 비교의 열 형식.
- 2026-12-30 작업 1357(`chromite/task-1357-compare-line-ends`): 스크립트가 정의와 값의 줄바꿈을 원본 그대로 쓴다("줄바꿈"). 회귀 테스트는 실행하지 않았다. 영향받을 수 있는 기능: 스키마 비교의 스크립트, Oracle 뷰와 구체화된 뷰, 트리거가 있는 테이블의 DDL.
- 2027-01-02 작업 1371(`chromite/task-1371-hidden-default-insert`): 코드는 바꾸지 않음. 숨은 기본값이 있는 테이블에 값 없는 새 행을 저장하면 NULL이 들어간다는 글이 틀려서 고침. 기본값을 숨긴 채 저장해 보니 서버의 기본값이 들어갔다.
- 2026-12-30 작업 1368(`chromite/task-1368-hidden-defaults`): SQL Server가 로그인에게 보여 주지 않는 기본값과 계산 열의 식을 없는 것으로 보지 않는다("SQL Server의 숨은 기본값과 식"). 회귀 테스트는 실행하지 않았다. 영향받을 수 있는 기능: SQL Server의 스키마 비교와 스크립트, DDL 탭, 속성에서 열 바꾸기, 결과 표의 계산 열.
- 2026-12-30 작업 1369(`chromite/task-1369-hidden-references`): SQL Server에서 로그인이 볼 수 없는 테이블을 참조하는 외래 키를 없는 것으로 보지 않는다("다른 스키마의 테이블을 가리키는 외래 키"). 회귀 테스트는 실행하지 않았다. 영향받을 수 있는 기능: SQL Server의 외래 키 목록, DDL 탭, 스키마 비교, ER 다이어그램.
- 2026-12-30 작업 1066(`chromite/task-1066-nested-tables`): Oracle이 중첩 테이블과 도메인 인덱스에 만든 테이블을 비교하지 않고, 중첩 테이블인 열을 만든다("Oracle의 중첩 테이블"). `ext.oracle`. 회귀 테스트는 실행하지 않았다. 영향받을 수 있는 기능: Oracle의
  스키마 비교, 테이블 디자이너의 새 테이블과 새 열, Oracle로 새 테이블을 만드는 데이터 옮기기, 탐색기의 제약 조건
- 2027-01-02 Oracle 식 인덱스의 CRLF를 스크립트가 지킴(작업 1365, `chromite/task-1365-oracle-ddl-line-ends`), "줄바꿈". 회귀 테스트는 실행하지 않았다.
- 2027-01-02 작업 1037(`chromite/task-1037-compare-properties`): 드라이버 속성의 목록을 열마다가 아니라 클래스마다 한 번만 만든다("비교"의 "드라이버 속성 읽기"). 결과와 스크립트는 그대로다. 회귀 테스트는 실행하지 않았다.
  영향받을 수 있는 기능: 모든 데이터베이스의 스키마 비교
- 2027-01-02 작업 1385(`chromite/task-1385-default-on-null`): Oracle의 `DEFAULT ON NULL`을 읽고 비교하고 쓴다. Oracle 열의 기본값을 지우는 변경이 실제로 지운다("Oracle의 DEFAULT ON NULL"). 회귀 테스트는 실행하지 않았다.
  영향받을 수 있는 기능: Oracle의 스키마 비교, 테이블 디자이너, 테이블 복사, 같은 코드를 쓰는 YashanDB(서버가 없어서 확인하지 못했다)
- 2027-01-02 작업 1045(`chromite/task-1045-same-types`): SQLite와 Oracle, MySQL·MariaDB와 SQLite 사이에서 스크립트를 실행한 뒤에도 나오던 형식 차이가 나오지 않는다. 정밀도 없는 수의 새 열에 자릿수를 주지 않는다("서버가 바꿔 저장하는
  형식 이름"). 회귀 테스트는 실행하지 않았다. 영향받을 수 있는 기능: 다른 종류의 DB와의 스키마 비교, 데이터 옮기기가 만드는 새 테이블의 숫자 열
- 2027-01-02 작업 1399(`chromite/task-1399c-compare-row-security`): PostgreSQL 테이블의 행 보안과 정책을 비교하고 스크립트로 쓴다("PostgreSQL의 행 보안"). 회귀 테스트는 실행하지 않았다.
  영향받을 수 있는 기능: PostgreSQL의 스키마 비교, 테이블의 정책 목록
- 2027-01-02 작업 1400(`chromite/task-1400-compare-security-policies`): SQL Server와 Oracle의 보안 정책을 비교하고 주석으로 알린다("SQL Server와 Oracle의 보안 정책"). 회귀 테스트는 실행하지 않았다.
  영향받을 수 있는 기능: SQL Server와 Oracle의 스키마 비교, 이 두 제품이 원본인 다른 제품과의 비교
- 2027-01-02 작업 1398(`chromite/task-1398-default-on-null`): 대상이 받지 못하는 `DEFAULT ON NULL`을 주석으로 알리고, 23ai 이전의 Oracle에 `FOR INSERT AND UPDATE`를 쓰지 않는다("Oracle의 DEFAULT ON NULL"). 회귀 테스트는 실행하지 않았다.
  영향받을 수 있는 기능: Oracle이 원본인 스키마 비교, 23ai 이전 Oracle의 테이블 디자이너
- 2027-01-02 작업 1046(`chromite/task-1046-rowversion-note`): SQL Server의 `rowversion` 열이 다른 제품에서 보통 열이 된다고 주석으로 알린다("rowversion과 다른 종류의 DB"). 회귀 테스트는 실행하지 않았다.
  영향받을 수 있는 기능: SQL Server가 원본인 다른 제품과의 스키마 비교 스크립트
- 2027-01-02 작업 1428·1429(`chromite/task-1428-identity-old-oracle`): 12.1 이전의 Oracle에 IDENTITY를 쓰지 않고, 옮기지 못한 IDENTITY와 `ON NULL`을 주석으로 알린다("대상이 모르는 IDENTITY"). 회귀 테스트는 실행하지 않았다.
  영향받을 수 있는 기능: 대상이나 원본이 Oracle인 스키마 비교, Oracle 테이블 디자이너의 ID 열
- 2027-01-02 작업 1441(`chromite/task-1441-oracle-null-after-key`): Oracle에서 기본 키 때문에만 NOT NULL인 열에 `MODIFY … NULL`을 쓰지 않고, 키를 지우면 잃는 NOT NULL을 다시 건다("Oracle의 기본 키와 NOT NULL").
  회귀 테스트는 실행하지 않았다. 영향받을 수 있는 기능: 대상이 Oracle인 스키마 비교의 열·기본 키 차이와 스크립트
- 2027-01-02 작업 1465(`chromite/task-1465-h2-not-null`): 드라이버가 바꾸지 못하는 NOT NULL과 기본값을 H2에서는 문장으로, 다른 대상에서는 주석으로 쓴다("드라이버가 바꾸지 못하는 NOT NULL과 기본값").
  회귀 테스트는 실행하지 않았다. 영향받을 수 있는 기능: 대상이 H2, SQLite와 공통 드라이버인 스키마 비교의 스크립트
- 2027-01-02 MySQL·MariaDB의 바뀐 뷰를 지우지 않고 그 자리에서 바꿈. 정의자와 보안 방식만 다른 뷰도 다르다고 함(작업 1452, `chromite/task-1452-view-definer`,
  위 "뷰 바꾸기", [table-ddl-read-errors.md](table-ddl-read-errors.md) "MySQL·MariaDB 뷰의 정의자와 보안 방식"). 회귀 테스트는 실행하지 않았다.
- 2027-01-02 작업 1484(`chromite/task-1484b-compare-comments`): 지우고 다시 만드는 키, CHECK, 외래 키, 인덱스에 설명을 씀("다시 만드는 개체의 설명"). 회귀 테스트는 실행하지 않았다.
  영향받을 수 있는 기능: 스키마 비교의 스크립트, PostgreSQL 제약 조건과 인덱스의 설명 문장.
