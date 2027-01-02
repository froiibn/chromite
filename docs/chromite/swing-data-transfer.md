# Swing 데이터 가져오기·내보내기·테이블 복사 (Import and Export)

## 목적

DBeaver의 데이터 전송(`com.seizia.chromite.data.transfer` 모델 + `.ui` SWT 마법사)을 Swing 제품에 SSMS "SQL Server Import and Export Wizard" 모양으로 옮긴다.

1. **Export Data…** — Object Explorer(테이블·뷰 여러 개, 스키마·폴더)와 결과 표에서 모델이 등록한 모든 파일 형식으로 내보내기.
2. **Import Data…** — CSV 파일을 이미 있는 테이블에 넣기(열 매핑, 파일 설정, 넣기 설정).
3. **Copy Tables…** — 테이블·뷰를 다른 연결·데이터베이스(같은 서버의 다른 스키마 포함)로 복사(`DatabaseTransferConsumer`, SWT "Database → Database").
   Object Explorer Tasks ▸ Copy Tables…, 또는 Export Data…의 형식 목록에서 "Database". 아래 "테이블 복사".

세 명령은 테이블·뷰·스키마뿐 아니라 **데이터베이스 노드**(SQL Server·PostgreSQL·MariaDB 데이터베이스)와 데이터베이스가 하나인 연결 노드에서도 쓴다
(SSMS 데이터베이스 ▸ Tasks ▸ Import/Export Data). 아래 "데이터베이스 노드".

## 구조

| 클래스 (Swing 번들 `com.seizia.chromite.ui.swing`) | 역할 |
|---|---|
| `DataTransferWizard` (새) | 마법사 공통 틀: 왼쪽 단계 목록, 머리글, Back/Next/Finish/Cancel, 진행 페이지, 모델 실행(`DTTaskHandlerTransfer.executeWithSettings`) |
| `DataExportWizard` (새) | 내보내기 단계: 원본(테이블 목록 또는 결과 표의 쿼리) → 형식 → 형식 설정 → 출력 → 요약 |
| `DataImportWizard` (새) | 가져오기 단계: 파일·형식·파일 설정과 미리 보기 → 열 매핑 → 넣기 설정 → 요약 |
| `DataTransferObjects` (새) | 원본 객체 판단·읽기(테이블·뷰, 그 부모, 스키마를 담는 데이터베이스, 연결의 유일한 데이터베이스, 스키마별 읽기), Tasks 메뉴 도구 설명, 양식 줄, 안내 문구, 객체 칸 렌더러 |
| `DataImportTargetPage` (새) | 데이터베이스 노드에서 연 가져오기의 첫 단계: 스키마 + 기존 테이블 또는 새 테이블 이름 |
| `ObjectExplorerPanel` (변경) | 오른쪽 클릭 **Tasks ▸ Import Data… / Export Data… / Copy Tables…**, 내보내기 마법사에 쿼리 창 열기(`QueryWindows`)를 넘김, 세 명령의 대상 객체(`getTransferObject`)와 도구 설명 |
| `DatabaseCopyPages` (새) | 테이블 복사 단계: 대상(연결 → 데이터베이스 → 스키마) → 테이블·열 매핑과 대상 DDL 미리 보기 → 넣기 설정, 요약 줄, 실행 설정 |
| `DatabaseCopyMappings` (새) | SWT 매핑 페이지의 모델 호출을 화면과 떼어 옮김: 대상 컨테이너 단계, 매핑 만들기·대상 테이블/열 정하기, 형식 목록, 대상 DDL |
| `internal/DbCopyMessages` (새) | 테이블 복사 화면 문구(영어 기본 + `_ko`), 데이터베이스 노드 문구(`dbnode_`) |
| `ResultSetGrid` (변경) | 오른쪽 클릭 **Export Data…**, `Fetched.exportQuery`(다시 실행할 쿼리) |
| `SqlEditorPanel` (변경) | 쿼리의 첫 결과 표에 그 쿼리의 `SQLQueryDataContainer`를 넘김 |
| `ConnectionPropertiesTable` (변경, Javadoc만) | 처리기 속성 편집에도 쓴다는 설명 |
| `DataTransferExtractPage` (새, 2026-11-08) | 원본 읽기 설정 단계(별도 연결, 행 수 세기, 가져오기 크기, 구간으로 나눠 읽기). 파일 내보내기와 테이블 복사가 함께 씀. 아래 "고급 옵션" |
| `DataTransferOptionDialogs` (새, 2026-11-08) | 매핑 규칙, 열 값(NULL·상수·식), 내보낼 열 고르기 대화상자 |
| `internal/TransferOptionsMessages` (새, 2026-11-08) | 고급 옵션 화면 문구(영어 기본 + `_ko`) |
| `SqlExportPragma` (새, 2026-11-07) | 스크립트의 `@export` 명령 처리기(`plugin.xml`의 `com.seizia.chromite.sqlCommand` pragma `export`): 옵션 검사, 마법사 열기. 아래 "@export 명령" |

마법사를 위해 모델을 고치지는 않았다(새 테이블 형식 매핑의 모델·방언 수정은 아래 "새 테이블의 형식 매핑"). Swing 번들은 이미 `com.seizia.chromite.data.transfer`·`data.office`를 `Require-Bundle`로 쓰고 있었고(F단계), 새 번들 의존은 없다.

## SWT에서 옮긴 것 (근거)

| SWT | Swing | 내용 |
|---|---|---|
| `DataExportHandler.adaptTransferNode` | `DataExportWizard.prepareTransfer` | 원본마다 `new DatabaseTransferProducer(DBSDataContainer)` |
| `DataImportHandler.adaptTransferNode` | `DataImportWizard` 생성자 | 대상 `new DatabaseTransferConsumer(DBSDataManipulator)` |
| `DataTransferWizard.openWizard` | `DataTransferWizard.createSettings` | `new DataTransferSettings(producers, consumers, …, selectDefaultNodes=true, isExport, false, false)` |
| `DataTransferPagePipes` (형식 고르기) | `DataExportWizard.FormatPage` | `StreamTransferConsumer` 노드의 `getAvailableProcessors(원본)` → `selectConsumer(노드, 처리기, true)` |
| `StreamConsumerPageSettings.activatePage/deactivatePage` | `FormatSettingsPage` | `new PropertySourceCustom(processor.getProperties(), 기억한 값)` → `getPropertiesWithDefaults()` → `setProcessorProperties` |
| `StreamConsumerPageOutput` | `OutputPage` | `StreamConsumerSettings`의 폴더·패턴·문자 집합·BOM·하나의 파일·ZIP·클립보드, 이벤트 처리기 `showInExplorer`, `executeCommand`(아래 "끝나면 명령 실행") |
| `StreamProducerPageSettings.updateSingleConsumer` | `DataImportWizard.loadMapping` | `new StreamTransferProducer(new StreamEntityMapping(file), 처리기)`, `updateProducerSettingsFromStream`, `new DatabaseMappingContainer(settings, entityMapping)` + `setTarget(테이블)` |
| `DatabaseConsumerPageMapping.setMappingTargetContainer` | 같은 곳 | `refreshMappingType(monitor, existing, …)`(이름·순서 자동 매핑) |
| `DataTransferWizard.DataTransferWizardExecutor.runTask` | `DataTransferWizard.startTransfer` | 임시 작업(`createTemporaryTask`) + `DTTaskHandlerTransfer.executeWithSettings` |
| `DataTransferPagePipes` 쿼리 원본(:707-714) | `DataExportWizard.readContextDefaults` | 쿼리 producer에 편집기의 기본 카탈로그·스키마(`setDefaultCatalog/Schema`) |
| `DataTransferPagePipes`(:347-351, 소비자 노드 고르기) | `DatabaseCopyPages.prepareMappings` | 원본마다 `DatabaseTransferProducer`, `selectConsumer(DatabaseTransferConsumer 노드, null, true)`, 노드의 `DatabaseConsumerSettings` |
| `DatabaseConsumerPageMapping.setSelectedNode`(:276-306) | 같은 곳 | `settings.setContainer(컨테이너)` 후 매핑마다 `setMappingTarget(…, getTargetName(), true, true)` |
| `DatabaseConsumerPageMapping.loadAndUpdateColumnsModel`(:1653-1754), `autoAssignMappings`(:1387-1404) | `DatabaseCopyMappings.createMappings` | 원본 컨테이너 `cacheStructure(STRUCT_ATTRIBUTES)`, `new DatabaseMappingContainer(settings, 원본)`, `getAttributeMappings`, `addDataMappings`, 파이프 2개 이상이면 `sortDataPipes`(참조되는 테이블 먼저) |
| `DatabaseConsumerPageMapping.setMappingTarget`(:1228-1293), `setMappingTargetContainer`(:1295-1366), `transformTargetName`(:1471-1480) | `DatabaseCopyMappings.setTableTarget`, `setColumnTarget`, `transformTargetName` | 이름 공간(`DBSNamespaceContainer`)·자식에서 기존 테이블 찾기 → `existing`, 없으면 `create`, 다른 종류 객체가 이름을 쓰면 `unspecified` + 오류 |
| `DatabaseConsumerPageMapping.createMappingTypeEditor`(:1064-1094), `applyMappingSkip/Transfer`(:857-883), `toggleRecreateSelection`(:1022-1061) | `DatabaseCopyMappings.getTableMappingTypes`, `setTableMappingType`, `DatabaseCopyPages.TableMappingModel` | 기존/새로 만들기/삭제 후 다시 만들기/건너뛰기, 다시 만들기는 확인 |
| `DatabaseConsumerPageMapping.createTargetEditor`(:1097-1135) | `DatabaseCopyMappings.readTargetTableNames` | 대상 이름 목록 = 컨테이너의 `DBSDataManipulator` 자식 |
| `ColumnsMappingDialog` 대상 형식 편집(:256-317) | `DatabaseCopyMappings.getTargetTypes`, `DatabaseCopyPages.ColumnTypeEditor` | 방언 `getDataTypes` + `DBPDataTypeProvider.getLocalDataTypes` + 매핑된 형식, `setTargetType` |
| `ConfigureMetadataStructureDialog.generateTableActions`(:495-528), `composeDdlText`(:468-492) | `DatabaseCopyMappings.generateTableDdl` | `DatabaseTransferUtils.generateTargetTableDDL(…, getChangedPropertiesMap(), settings)` → `SQLUtils.generateScript` |
| `DatabaseConsumerPageLoadSettings.loadUISettingsForDisableReferentialIntegrityCheckbox`(:345-388), `activatePage`(:394-427) | `DatabaseCopyPages.LoadSettingsPage` | 기존 대상의 `DBPReferentialIntegrityController.supportsChangingReferentialIntegrity`와 문장(도구 설명), `DBSDataBulkLoader` 어댑터가 없으면 대량 로드 끔 |
| `DataImportPropertyTester.supportsImport`(:42-44) | `DatabaseCopyPages.DestinationPage.leave` | `FEATURE_DATA_IMPORT`가 false인 연결은 대상으로 받지 않음 |
| `DataImportHandler.adaptTransferNode`(:66-96), `isObjectContainerSupportsImport`(:132-142) | `DataImportWizard` 생성자 | 컨테이너에서 연 가져오기의 소비자 `new DatabaseTransferConsumer(컨테이너)` |
| `StreamProducerPageSettings.updateSingleConsumer`(:338-359), `generateTableName`(:474-502) | `DataImportWizard.loadMapping`, `getTableNameFromFile` | 대상 테이블이 없으면 `setTarget(null)` + `setTargetName(파일 이름에서 만든 이름)`(매핑 create) |

## 설계 결정과 이유

### 실행

- 모델의 `DTTaskHandlerTransfer.executeWithSettings`를 그대로 부른다. 파이프 초기화, 대상 테이블 DDL, 참조 무결성, `DataTransferJob`, 이벤트 처리기,
  Stop/Retry/Skip 오류 질문이 SWT와 같다. 임시 작업은 SWT처럼 만들되 직렬화하지 않아 결과 표의 쿼리 같은 저장할 수 없는 원본도 쓴다.
  임시 작업의 상태(`getProperties()`)는 처음에 `null`이고 SWT 마법사는 실행 전에 채운다. 비워 두면 `DatabaseTransferProducer` →
  `DBTaskUtils.initFromContext`에서 NPE가 나므로(첫 실행에서 확인) 빈 상태를 넣는다.
- EDT를 막지 않도록 `AbstractJob`에서 돌리고, 모델이 받는 `DBRRunnableContext`는 그 Job 모니터로 바로 실행하는 `MonitorRunnableContext`다.
  Cancel은 Job 취소 → `AbstractJob`이 실행 중인 문장을 취소하고, `DTTaskHandlerTransfer`의 대기 루프가 `DataTransferJob`을 취소한다.
- 진행 페이지는 파이프마다 한 행(Source, Destination, Status, Rows, Message)이다. 모델 Job이 `DataTransferSettings.acquireDataPipe`로 파이프를
  차례로 가져가므로 이 메서드만 재정의해 현재 파이프를 안다(설정 객체를 만드는 `createSettings`의 익명 하위 클래스). 다음 파이프를 가져가면 앞 파이프는 성공이다.
  모니터 작업 이름("N rows fetched", "Insert rows (N)")을 현재 행의 Message에 보이고, 끝나면 원본(`rowsFetched`)·대상(`rowsUpdated`) 통계로 행 수를 쓴다.
  오류는 `DBTTaskExecutionListener.taskFinished`의 오류로 받아 그 파이프를 Error로, 남은 파이프를 Not run으로 표시하고 오류 전문을 아래에 보인다.
- 노드 설정은 `DataTransferSettings.loadNodeSettings`(저장된 대화상자 설정 읽기)를 부르지 않는다. 빈 설정을 읽으면
  `DatabaseProducerSettings.loadSettings`가 `openNewConnections`·`queryRowCount`를 `false`로 만든다(`CommonUtils.toBoolean(null)`).
  그래서 설정 객체의 필드 기본값에서 시작해 화면 값을 직접 넣고, 원본은 SWT 필드 기본값대로 새 연결(격리 문맥)·행 수 세기를 켠다.

### 내보내기

- **여러 테이블:** Object Explorer 트리는 단일 선택이다(다른 기능이 선택 하나를 전제로 함). 트리를 바꾸지 않고, SSMS "Select Source Tables and Views"처럼
  마법사 첫 단계에 같은 스키마(또는 고른 스키마·카탈로그·"Tables"/"Views" 폴더)의 테이블·뷰를 체크 상자로 보여 준다. 테이블에서 열면 그 테이블만 체크되어 있다.
  메뉴를 켤지 판단은 형식만 본다(`DataTransferObjects.isDataContainerParent`: 폴더의 자식 클래스, 컨테이너의 `getPrimaryChildType(null)` — SWT `DataImportHandler`와 같은 방식).
- **전체 행:** 테이블은 `DatabaseTransferProducer`가 테이블을 다시 읽는다. 결과 표는 그 쿼리의 `SQLQueryDataContainer`로 쿼리를 다시 실행한다(SWT 결과 표 내보내기의 기본,
  `ResultSetDataContainer.readData`가 가져온 행만 쓰는 옵션이 없으면 원래 컨테이너의 `readData`).
- **결과 표의 필터와 정렬:** 결과 뷰어(`ResultSetViewerPanel`)가 서버에서 다시 읽은 조건과 정렬(`DBDDataFilter`: 필터 줄의 WHERE, Filter by Value,
  서버 정렬의 ORDER BY)을 `DatabaseTransferProducer(container, filter)`에 넘긴다(SWT `ResultSetHandlerMain.java:595`가 `rsv.getModel().getDataFilter()`를
  넘기는 것과 같음). 처음에는 필터 없이 원래 쿼리를 다시 실행해, 걸러 낸 표에서도 모든 행이 원래 순서로 나갔다. 표의 메뉴는 `ResultSetGrid.Host.exportData`로
  마법사를 열고 뷰어가 이 필터를 넣는다. 뷰어는 서버에서 읽은 필터를 따로 둔다(`serverFilter`): 모든 행을 이미 읽은 표나 서버 정렬이 꺼진 연결의 정렬은
  표 안에서만 하므로(`clientOrdered`) 내보내기가 따를 수 없고, 그때는 원본 페이지와 요약에 "내보낸 행은 쿼리가 돌려주는 순서"라고 적는다.
  필터는 늘 서버에서 다시 읽으므로 표 안에서만 거른 결과는 없다. 마법사의 원본 페이지와 요약은 적용되는 WHERE·ORDER BY를 보여 준다.
- **다시 실행해도 되는 결과만:** `Export Data…`는 (1) 결과를 만든 문장을 아는 결과이고 (2) 바꾸지 않는 SELECT(`SQLQuery.getType() == SELECT && !isModifying()` —
  `SELECT … INTO`, 데이터를 바꾸는 CTE, `FOR UPDATE` 제외)이면서 (3) 문장이 하나(`SQLScriptParser.parseScript`로 센다)일 때만 켜진다.
  `GO` 배치의 여러 문장은 쿼리 하나로 합쳐지고 그 형식은 첫 문장의 것이라, 셋째 조건이 없으면 `SELECT 1; DELETE …` 배치의 첫 결과 표에서도 켜졌다(SQL Server에서 확인 후 고침). `SQLQueryDataContainer`는 결과 집합을 하나만 읽고("Doesn't support multiple resulsets"),
  `GO` 배치는 여러 문장이 한 쿼리라 다시 실행하면 INSERT 등이 되풀이되기 때문이다. 2026-11-08부터 결과의 컨테이너는 그 결과를 만든 문장만 가진다
  ([sql-batch-reread.md](sql-batch-reread.md)): 배치의 결과는 그 SELECT만 내보내고(둘째 SELECT 결과 포함), 문장을 정하지 못한 결과는 꺼진다. 전에는 쿼리의
  첫 결과 집합만 내보낼 수 있었다. 셋째 조건은 다음 쿼리를 그대로 받는 `@export`를 위해 남았다.
  꺼진 메뉴의 도구 설명은 수신기가 아는 이유(`ResultSetSource.requeryBlocker`, 예: 연결이 끊김)가 있으면 그것을 보인다. 처음에는 늘 "SELECT 하나인 쿼리만" 문구라,
  SELECT 하나인 결과에서 이유를 잘못 알렸다. 2026-11-16부터 SELECT 하나가 아닌 결과에서는 메뉴가 보이지 않고(`DataExportWizard.appliesExportQuery`,
  [context-menus.md](context-menus.md) "결과 그리드"), 쿼리의 데이터 원본이 없어 문장을 셀 수 없을 때만 꺼진 채 "연결 안 됨" 이유를 보인다. "SELECT 하나인 쿼리만" 문구는 지웠다. Query Library가 값을 바인딩한 실행도 2026-11-08부터 같은 값을 바인딩해 내보낸다
  ([swing-query-library.md](swing-query-library.md) "매개변수 대화상자와 바인딩 하나로", 그 전에는 "parameter values bound for this run only"로 꺼짐).
- **읽기 전용 연결 (2026-12-06, 앱 변경 266):** 위 조건은 마법사를 여는 메뉴만 막는다. 저장된 내보내기 작업의 쿼리 원본(`DatabaseTransferProducer`의 `query`)은
  작업 파일에서 그대로 읽혀 이 조건을 거치지 않는다. 그래서 쿼리를 실제로 보내는 `SQLQueryDataContainer.readData`가 읽기 전용 연결이면 쿼리 창과 같은
  판단(`SQLReadOnlyCheck`)으로 바꾸는 문장을 보내지 않고 같은 글로 실패한다. 행 수 세기(`countData`)도 `readData`를 거친다.
  [swing-sql-exec-safety.md](swing-sql-exec-safety.md) "쿼리 원본 내보내기의 읽기 전용 연결".
- **기존 "Export to CSV… / Export to Excel (XLSX)…"는 남겼다.** 이 둘은 표에 보이는 행(편집 중인 값 포함, 다시 실행할 수 없는 결과 포함)을 바로 쓰는 기능이고,
  마법사는 쿼리를 다시 실행한다. 표는 값을 표시 문자열로만 들고 있어(C단계 설계) 모델의 스트림 내보내기(값 처리기로 결과 집합에서 다시 읽음)에 "가져온 행"을 넣을 수 없으므로
  마법사가 두 항목을 대신하지 못한다. 그래서 `ResultSetExport`는 지우지 않았다(CLAUDE.md 4번: 쓸모없어진 코드가 아님).
- **형식:** `StreamTransferConsumer` 노드의 처리기 전체(순서 `order`, 이름). Swing 제품 기준 CSV, DbUnit, HTML, JSON, Markdown, SQL, Source code, TXT, XML, XLSX(`data.office`).
- **설정 기억:** 폴더, 파일 이름 패턴, 문자 집합, BOM, 형식, 폴더 열기는 이 번들 설정 저장소(`dataTransfer.export.*`)에 저장한다. 형식별 속성은 실행 중에만 기억한다.
  끝나면 실행할 명령은 기억하지 않는다(아래 "끝나면 명령 실행").
- **같은 이름 파일:** 기본값은 Ask(모델이 `showUserChoice`로 묻는다). 모델의 `loadSettings` 기본값(PATCHNAME)이 아니라 필드 기본값(ASK)을 따랐다.

### 테이블 복사 (Database 대상)

- **진입점과 단계:** 내보내기 마법사(`DataExportWizard`)에 복사 단계를 넣었다. SWT도 같은 원본 목록에서 대상 노드(파일 또는 데이터베이스)를 고르게 한다.
  Export Data…의 형식 목록 맨 앞 "Database"를 고르면 형식 설정·출력 대신 대상·매핑·넣기 설정이 보이고(왼쪽 단계 목록도 바뀜, `DataTransferWizard.refreshSteps`),
  Tasks ▸ Copy Tables…는 같은 마법사를 형식 단계 없이 연다(제목 "Copy Tables"). 원본 체크 목록, 요약, 진행 페이지(테이블마다 한 행, 취소)를 그대로 쓴다.
  결과 표의 쿼리 원본에는 "Database"를 두지 않았다(아래 "남긴 것").
- **설정을 만드는 때:** 매핑(`DatabaseMappingContainer`)이 노드 설정 객체에 묶이므로 대상 단계를 떠날 때 `DataTransferSettings`를 만든다. 원본 체크가 바뀌면 다시 만들고,
  대상 컨테이너가 바뀌면 다시 매핑한다(SWT와 같이 처음은 `updateAttributesNames=false`, 바꿀 때는 `true`). 같은 대상으로 돌아오면 고친 매핑을 그대로 둔다.
- **대상 고르기:** SWT의 탐색기 트리 대화상자 대신 연결 → 데이터베이스 → 스키마 콤보(SSMS "Choose a Destination"). 단계는 모델의 주 자식 형식으로 정한다:
  `getPrimaryChildType`이 `DBSEntity`인 컨테이너에서 멈춘다(MariaDB·MySQL은 데이터베이스, PostgreSQL·SQL Server는 스키마, 단계가 없는 드라이버는 연결 자체).
  숨김·시스템 객체(`DBPSystemObject.isSystem`)는 목록에서 뺀다. 원본 연결을 미리 고르고, 스키마는 원본 스키마와 같은 이름 → 데이터베이스 기본 스키마(`getContextDefaults`) → 첫 항목 순으로 고른다.
- **매핑 단계:** 위 표는 원본 / 대상 이름(기존 테이블 목록 또는 입력) / 매핑(기존, 새로 만들기, 삭제 후 다시 만들기, 건너뛰기), 아래 탭은 고른 테이블의 열 매핑
  (대상 열 이름 또는 `[skip]`, 새 열의 대상 형식)과 대상 DDL 미리 보기다. DDL은 실행 때와 같은 `generateTargetTableDDL`로 만든다(PostgreSQL → SQL Server의 `CREATE TABLE`, 다시 만들기의 `DROP TABLE` + `CREATE TABLE`).
  기존 테이블에 새 열을 더하는 경우는 모델을 부르지 않고 더할 열만 보인다. 모델이 미리 보기에서도 새 열 객체를 실제 테이블의 열 캐시에 넣어(`generateStructTableDDL`의 `cacheObject`)
  다음 매핑에서 없는 열을 있는 것으로 보기 때문이다. "복사 전에 기존 대상 테이블 비우기(TRUNCATE)"는 이 단계에 두고 Finish 때 비울 테이블을 다시 확인한다.
- **매핑 표 갱신:** 셀 편집이 끝난 뒤(`invokeLater`) 행만 다시 그린다(`fireTableRowsUpdated`). 편집을 끝내는 도중에 표 전체를 바꾸면 고른 행이 풀리고,
  열 표의 편집을 끝내는 처리가 다시 불려 고른 테이블과 열 표가 어긋났다(첫 실행에서 확인 후 고침).
- **원본 = 대상 막기:** 같은 서버의 같은 스키마를 대상으로 고르면 모든 테이블이 자기 자신에 `existing`으로 매핑된다. 비우기·다시 만들기가 원본을 지우므로
  대상이 원본 테이블 자신인 매핑이 있으면 다음으로 가지 않는다(SWT에는 없는 검사). 이름 충돌 등 매핑 문제는 표 아래 빨간 글자로 테이블마다 한 줄씩 보인다.
- **건너뛴 테이블:** 실행 전에 그 파이프를 뺀다. 모델은 `skip` 매핑의 파이프도 원본을 읽고 대상 연결을 열기 때문이다.
- **넣기 설정:** 별도 연결, 트랜잭션·커밋 간격(일괄 처리 크기), 여러 행 INSERT, 하나씩 삽입, 자동 생성 열 값 복사, 참조 무결성 검사 끄기(기존 대상 테이블이
  지원할 때만 켜지고 도구 설명에 실행할 문장), 대량 로드(대상이 `DBSDataBulkLoader`일 때만), 끝나면 대상 테이블 열기. 모델의 `openTableOnFinish`(객체 편집기 열기)는
  Swing에 객체 편집기가 없어 끄고, 성공하면 대상 테이블마다(최대 5개) "상위 1000개 행 선택" 쿼리 창을 연다(`DataTransferWizard.transferSucceeded`).
- **형식 매핑은 모델에서:** 새 테이블의 열 형식은 모델의 `DBStructUtils.mapTargetDataType`(SWT와 같음)이 정하고 Swing은 결과를 고치지 않는다.
  잘못 매핑되던 형식(PostgreSQL `int4` → MariaDB `TINYINT`, 문자열 → SQL Server `varchar` 등)은 2026-11-07 모델과 방언에서 고쳤다(아래 "새 테이블의 형식 매핑").
  모델의 구조 DDL은 2026-11-07 밤부터 원본 테이블의 기본 키를 만든다(아래 "남은 매핑과 기본 키"). NOT NULL은 원본이 테이블일 때 옮긴다
  (아래 "새 테이블의 NOT NULL").
- **취소:** 진행 중 Cancel은 내보내기와 같다. 넣던 일괄 처리가 취소되면 모델이 Stop / Retry / Skip / Skip All을 묻고(`DatabaseTransferConsumer`의 일괄 삽입 오류 처리),
  Stop을 누르면 끝난다. 이미 커밋한 행(커밋 간격마다)은 대상에 남는다.

### 가져오기

- 원본 형식은 파일 producer 노드에 등록된 가져오기 처리기다. 모델에는 CSV(`DataImporterCSV`)만 있어 XLSX 가져오기는 없다.
- 파일 설정(문자 집합, 구분자, 머리글, 따옴표, NULL 문자열, 날짜 형식, 공백 자르기 등)은 처리기 속성 표, 그 아래에 파일 앞 20줄을 그 문자 집합으로 보여 준다.
- 파일 단계를 떠날 때 진행 대화상자에서 열을 읽고 매핑을 만든다(SWT `deactivatePage`와 같은 시점).
  모델 자동 매핑은 맞는 열이 없는 원본 열을 `create`(대상 테이블에 열 추가 = ALTER TABLE)로 둔다. 기존 테이블 구조를 바꾸지 않도록 이 열들은 `skip`으로 바꾼다.
  매핑 표에서 열마다 대상 열 또는 `[skip]`을 고른다. 같은 대상 열을 두 번 고르거나 하나도 고르지 않으면 다음으로 가지 않는다.
- 넣기 설정: 테이블 비우기(Finish 때 다시 확인), 새 연결, 트랜잭션과 커밋 간격(배치 크기), 여러 행 INSERT와 문장당 행 수, 한 행씩 넣기.
  오류 처리는 모델 그대로(넣기 오류마다 Stop / Retry / Skip / Skip All). 끝난 뒤 테이블 열기(`openTableOnFinish`)는 Swing에 객체 편집기가 없어 끈다.

### 데이터베이스 노드 (2026-11-06)

- **근본 원인:** 세 명령을 켜는 판단이 테이블·뷰, 또는 테이블을 바로 담은 부모만 받았다(이전 코드 `DataExportWizard.java:244-249` `canExport` →
  `DataTransferObjects.java:64-78` `isDataContainerParent`: 컨테이너의 `getPrimaryChildType(null)`이 `DBSDataContainer`인지, 가져오기는 `DataImportWizard.java:172-174`
  `canImport` = `DBSDataManipulator`인 테이블만). SQL Server·PostgreSQL 데이터베이스의 주 자식 형식은 스키마다(`SQLServerDatabase.java:572-574` → `SQLServerSchema`,
  `PostgreDatabase.java:858-860` → `PostgreSchema`). 그래서 데이터베이스 노드에서는 꺼져 있었다. MariaDB 데이터베이스는 주 자식이 테이블이라
  (`MySQLCatalog.java:419-423` → `MySQLTable`) 내보내기·복사는 이미 켜졌고 가져오기만 꺼져 있었다. 연결 노드는 `ObjectExplorerPanel.java:708-711`
  `getSelectedObject`가 `DBNDataSource`에 `null`을 돌려주므로 늘 꺼졌다.
- **판단:** `isSchemaContainer` = 주 자식 형식이 `DBSSchema`인 컨테이너(SQL Server·PostgreSQL 데이터베이스, 데이터베이스 단계가 없는 Oracle 연결).
  `isDatabase` = 그것 또는 테이블을 담은 `DBSCatalog`(MariaDB·MySQL). 스키마 노드는 데이터베이스가 아니므로 그대로다(가져오기 꺼짐, 내보내기·복사는 그 스키마의 목록).
  모두 형식만 보고 EDT에서 메타데이터를 읽지 않는다.
- **연결 노드:** 연결이 스키마를 바로 담으면(Oracle) 연결 자체, 아니면 Object Explorer가 **이미 읽은** 노드(연결 → "데이터베이스" 폴더 → 데이터베이스, 시스템·숨김 제외)에
  데이터베이스가 하나일 때 그 데이터베이스로 본다(`findConnectionDatabase`, 캐시만 쓰는 `LocalCacheProgressMonitor`). 데이터베이스가 여럿이면 어느 것인지 모르므로 끈다.
  PostgreSQL 연결은 기본으로 연결의 데이터베이스 하나만 보이므로 켜지고, 모든 데이터베이스를 보이는 SQL Server·MariaDB 연결은 꺼진다. 연결 노드를 펼치기 전에는
  꺼져 있다(메뉴를 열 때 다시 판단하므로 펼친 뒤에는 켜진다).
- **내보내기·복사 원본:** 데이터베이스의 스키마를 이름순으로 읽고(모델의 스키마 목록이라 연결의 탐색기 필터가 적용됨, 숨김 제외) 스키마마다 테이블·뷰를 읽는다(`readSchemaTables`,
  진행 대화상자에서, 취소 가능). 원본 표에는 스키마 머리 행(굵게, "n개 중 m개 선택") 아래에 그 스키마의 테이블·뷰를 들여 쓴다. 머리 행의 체크 상자가 그 스키마 전체를
  고르고 끈다("스키마 안 모두 선택"). 트리 대신 같은 표에 머리 행을 둔 것은 체크 상자, 모두 선택, 요약, 복사 단계가 같은 원본 목록(`sources`)을 그대로 쓰게 하기 위해서다.
  테이블·뷰가 없는 스키마(SQL Server의 `db_owner`·`guest` 등)는 보이지 않는다.
- **시스템 스키마:** `DBPSystemObject.isSystem`인 스키마(SQL Server `sys`·`INFORMATION_SCHEMA`, PostgreSQL `pg_catalog`·`information_schema`)는 기본으로 숨기고
  읽지도 않는다. "시스템 스키마 표시"를 켜면 그때 그 스키마들만 읽어 보이고, 끄면 숨기면서 체크를 푼다(숨은 원본이 내보내지지 않도록).
- **producer:** 스키마와 관계없이 체크한 원본마다 `DatabaseTransferProducer`를 만든다(기존 `prepareTransfer`, `DatabaseCopyPages.prepareMappings` 그대로).
  복사 매핑의 `cacheStructure`도 원본마다 부모 컨테이너를 모아 부르므로 여러 스키마에서 그대로 된다.
- **같은 이름 파일:** 기본 파일 이름 패턴 `${table}_${timestamp}`의 `${table}`은 스키마 없는 이름이라(`DTUtils.getTableName(…, true)`) 여러 스키마의 같은 이름 테이블은
  파일이 서로 덮어쓴다. 데이터베이스에서 연 마법사는 출력 단계에서 그런 테이블이 있고 패턴에 `${schema}`가 없으면 다음으로 가지 않고 넣으라고 알린다.
- **복사 대상은 하나:** 모델의 `DatabaseConsumerSettings`는 대상 컨테이너를 하나만 가지므로 여러 스키마의 테이블이 대상 스키마 하나로 간다(SWT와 같음).
  두 원본이 같은 대상 테이블로 가면(예: `dbo.orders`와 `sales.orders`) 매핑 단계 아래에 알리고 다음으로 가지 않는다. 대상 이름을 바꾸거나 건너뛰면 된다.
  둘째 테이블의 CREATE가 실패하거나, TRUNCATE가 첫 테이블의 행을 지우기 때문이다.
- **가져오기 대상 고르기:** 데이터베이스에서 연 가져오기는 첫 단계 "대상 테이블 선택"(`DataImportTargetPage`)이 붙는다. 데이터베이스(읽기 전용), 스키마(스키마 단계가
  있을 때), "기존 테이블"(그 스키마의 테이블, `DBSEntityType.TABLE`만) 또는 "새 테이블"(이름, 비우면 파일 이름). 스키마 목록은 복사 대상 단계와 같은
  `DatabaseCopyMappings.readChildContainers`(숨김·시스템 제외), 처음 고른 스키마는 연결의 기본 스키마(다른 데이터베이스면 같은 이름 dbo·public), 그 테이블은 마법사를 열기 전에
  읽고 다른 스키마의 테이블은 고를 때 읽는다. 테이블이 없는 스키마에서는 "새 테이블"만 고를 수 있다.
- **새 테이블로 가져오기:** 소비자는 SWT `DataImportHandler`가 컨테이너에 하듯 `new DatabaseTransferConsumer(데이터베이스)`이고, 파일의 열을 읽은 뒤 테이블 복사와 같은
  `DatabaseCopyMappings.setTableTarget`으로 매핑을 만든다(이름 대소문자 변환, 그 이름의 테이블이 있으면 그 테이블에 넣기(existing), 다른 종류 객체가 이름을 쓰면 오류).
  새 테이블이면 매핑이 `create`라 모델이 실행 때 테이블을 만든다(직접 DDL을 실행하지 않음). 열 단계는 "열" 탭에서 열 이름(`[skip]`으로 빼기)과 대상 형식
  (`DatabaseCopyMappings.getTargetTypes`)을 고치고 "대상 DDL" 탭에서 실행 때와 같은 `generateTargetTableDDL` 결과를 본다. 넣기 설정의 테이블 비우기는 새 테이블이면 끈다.
  기존 테이블을 고른 경우와 테이블 노드에서 연 경우는 전과 같다(맞는 열이 없는 원본 열은 건너뜀).
- **도구 설명:** 세 메뉴 항목에 지금 노드에서 무엇을 하는지(테이블·데이터베이스), 꺼져 있으면 어느 노드에서 쓰는지를 보인다(`updateTaskTooltips`).
  Tasks 하위 메뉴는 전과 같이 가져오기·내보내기·백업 중 하나라도 켜지면 켜진다(백업·복원과 같은 메뉴).

### 새 테이블의 형식 매핑 (2026-11-07)

Copy Tables와 새 테이블로 가져오기는 대상 열 형식을 모델이 정한다: `DatabaseMappingAttribute.getTargetType`(`DatabaseMappingAttribute.java:326-342`) →
`DBStructUtils.mapTargetDataType`(`DBStructUtils.java:334-514`, 고치기 전 줄 번호). 순서는 (1) 원본과 대상 데이터 소스 클래스가 같으면 원본 형식 그대로(:345-355),
(2) **대상** 방언의 `SQLDataTypeConverter.convertExternalDataType`(:357-372), (3) 대상 형식 목록에서 원본 형식 이름 찾기(:378-398), (4) 못 찾으면 이름 조각으로 추측(:399-489),
(5) 대상 방언의 `getColumnTypeModifiers`로 길이·정밀도 붙이기(:500-512). SWT도 같은 코드를 쓴다.

**근본 원인**

1. **정수·실수를 이름 조각으로 추측(:412-457).** PostgreSQL은 `int2`/`int4`/`int8`/`float4`/`float8`이라는 내부 이름을 쓰고 다른 DB는 이 이름을 모른다. (4)에서
   `typeNameLower.contains("int")`이면 대상 형식 목록에서 이름에 `int`가 든 **첫 형식**을 고른다(:449-456). MariaDB 드라이버의 `getTypeInfo` 순서는 `BIT, TINYINT, …`라
   `int2`·`int4`·`int8`이 모두 `TINYINT`(SHOW CREATE TABLE에서 `tinyint(4)`)가 되어 "Out of range value for column 'id'", SQL Server는 첫 형식이 `bigint`라 모두 `bigint`.
   `float8`은 `contains("float")`(:423-432)로 단정밀도 `FLOAT`. 원본 정밀도는 쓰이지 않는다(PostgreSQL 정수 열의 정밀도는 `null`, `PostgreAttribute.getPrecision`).
   같은 원인으로 MariaDB `DOUBLE` → SQL Server `int`(이름에 `double`이 든 형식이 없어 기본 형식 `int`, :478), Oracle `NUMBER(12,2)` → `float`
   (소수 자리 1~6이면 실수로 추측, :425), Oracle `NUMBER` → `int`, `BINARY_DOUBLE` → PostgreSQL `varbit`. 이름이 같아도 범위가 좁은 경우도 같은 원인이다
   (SQL Server `float`는 배정밀도, MariaDB `FLOAT`는 단정밀도, :380에서 이름으로 찾음).
2. **이름이 같으면 같은 형식으로 봄(:380).** SQL Server `varchar`/`char`/`text`는 열 데이터 정렬의 코드 페이지(기본 `SQL_Latin1_General_CP1_CI_AS`)로 저장되어
   한글이 `?`가 된다(확인: 고치기 전 PostgreSQL → SQL Server 복사에서 `한글 테스트 가나다` → `?? ??? ???`). 다른 DB의 문자열은 유니코드(PostgreSQL UTF8, MariaDB utf8mb4,
   Oracle AL32UTF8)라 SQL Server에서는 `nvarchar`/`nchar`여야 한다. SQL Server 방언에는 변환기가 없었고(`SQLServerDialectBase`는 `JDBCSQLDialect` 기본 변환기만 —
   길이 없는 `varchar`만 처리, `JDBCSQLDialect.java:452-475`) SSMS 가져오기·내보내기 마법사도 다른 DB의 문자열을 `nvarchar`(DT_WSTR)로 만든다.
   같은 원인: MariaDB `TIMESTAMP`는 1970~2038만 담는데 PostgreSQL `timestamp`·SQL Server `datetime2` → `TIMESTAMP`(1900-01-01 행이 깨짐), SQL Server `datetime`(1/300초,
   1753년부터)이 `timestamp`의 대상, MariaDB `TEXT`(64 KB)가 PostgreSQL `text`의 대상, Oracle `DATE`(시각 포함) → `date`.
3. **CONTENT·OBJECT 형식의 대체 선택.** 이름을 못 찾으면 데이터 종류를 받을 수 있는 첫 형식을 고른다(:403-407, :484-486. 2026-12-27부터 고르지 않음, 작업 887). PostgreSQL `uuid`(OBJECT) → SQL Server
   `geometry`, `json`/`jsonb`·Oracle `CLOB`(CONTENT) → `varbinary`/`LONGBLOB`/`bytea`, SQL Server `uniqueidentifier` → `varchar(16)`(이진 길이 16), Oracle에서는 `uuid` → `TABLE`.
4. **길이를 받지 않는 형식에 길이를 붙임.** `AbstractSQLDialect.getColumnTypeModifiers`(:819-842)는 괄호 없는 문자열·이진 형식에 원본 길이를 붙인다.
   PostgreSQL `text`·`bytea`는 길이가 없어 `text(10485760)`(SQL Server `ntext`, MariaDB `longtext`), `bytea(4000)`(Oracle `BLOB`)으로 CREATE TABLE이 실패했다.
   MariaDB는 길이가 없는 원본 이진 데이터(PostgreSQL `bytea`, SQL Server `varbinary(max)`)가 `BINARY`(= `BINARY(1)`)나 `VARBINARY`(문법 오류)가 되었다.
5. **값 바인딩(형식을 고친 뒤 드러남).** 시각대가 있는 값이 다른 DB로 갈 때 순간(instant)을 잃었다:
   `JDBCDateTimeValueHandler.getTimestampValue`(`:293`)가 `OffsetDateTime`의 벽시계 시각을 JVM 시각대로 읽고, `ZonedDateTime`은 처리하지 않아
   "Timestamp format must be …"; SQL Server `datetimeoffset` 처리기(`SQLServerDateTimeOffsetHandler.java:124`)는 `Timestamp`를 드라이버 `setTimestamp`로 넘겨
   JVM 벽시계 시각에 `+00:00`을 붙였다; `TemporalAccessorValueHandler`(`:84`)는 `java.util.Date`를 받지 않아 Oracle `TIMESTAMP WITH TIME ZONE`에 넣을 수 없었다;
   PostgreSQL `jsonb` 처리기는 다른 처리기의 내용 객체(Oracle JSON)를 문자 데이터로 묶어 PostgreSQL이 거부했다.

**고친 곳**

| 파일 | 내용 |
|---|---|
| `DBStructUtils` (model) | 숫자 원본은 JDBC 형식과 값 범위(TINYINT < SMALLINT < INTEGER < BIGINT, REAL < DOUBLE; `unsigned`는 한 단계 위; JDBC FLOAT는 이진 정밀도 24 이하면 REAL)로 대상 형식을 고른다(`getNumericRank`, `findNumericTargetType`). 대상이 이름을 모르거나 같은 이름이 더 좁으면 범위를 담는 가장 작은 형식(이름 후보 `smallint`, `integer`, `bigint`, `double precision` …, 후보의 실제 JDBC 형식으로 범위 확인). 정밀도가 있는 소수(`NUMBER(12,2)`)는 대상의 `numeric`/`decimal`, 정밀도 없는 소수(Oracle `NUMBER`)는 배정밀도. 방언 변환기용 `isTimestamp`, `isTimestampWithTimeZone`. |
| `SQLServerDialectMssql` (mssql) | 새 `convertExternalDataType`(다른 DB 원본만): 문자열 → `nvarchar(n)`/`nchar(n)`(n ≤ 4000) 또는 `nvarchar(MAX)`, `uuid` → `uniqueidentifier`, `json`/`jsonb`/CLOB → `nvarchar(MAX)`, BLOB → `varbinary(MAX)`, 날짜시각 → `datetime2`, 시각대 있는 것 → `datetimeoffset`, 부호 있는 TINYINT → `smallint`. |
| `MySQLDialect` (mysql) | 새 `convertExternalDataType`: 날짜시각 → `DATETIME(6)`, `uuid`/`uniqueidentifier` → `UUID`(없으면 `CHAR(36)`), `json`/`jsonb` → `JSON`(형식 목록에 없으면 `LONGTEXT` — MariaDB), 길이 없거나 16383자 넘는 문자열·CLOB → `LONGTEXT`, 길이 없거나 65535바이트 넘는 이진·BLOB → `LONGBLOB`, 다른 DB의 TINYINT → `SMALLINT`. |
| `PostgreDialect` (postgresql) | 변환기에 `uniqueidentifier` → `uuid`, `clob`/`nclob` → `text`, 날짜시각 → `timestamp`/`timestamptz`(Oracle `DATE`, SQL Server `datetimeoffset`). `getColumnTypeModifiers`: `text`·`bytea`에는 길이를 붙이지 않음. |
| `OracleSQLDialect` (oracle) | 변환기에 `uuid`/`uniqueidentifier` → `VARCHAR2(36)`, 시각대 → `TIMESTAMP WITH TIME ZONE`, 실수 → `BINARY_FLOAT`/`BINARY_DOUBLE`(Oracle `FLOAT`·`DOUBLE PRECISION`은 지수 125까지인 NUMBER), 시각(time) → `TIMESTAMP`(Oracle에 TIME이 없어 ORA-00902), 길이 없거나 4000 넘는 문자열 → `CLOB`. |
| `JDBCDateTimeValueHandler` (model.jdbc) | `OffsetDateTime`·`ZonedDateTime` → 같은 순간의 `Timestamp`. 클래스 주석이 "string value handler"이던 것도 고침. |
| `SQLServerDateTimeOffsetHandler` (mssql) | `Timestamp`는 JVM 시각대 오프셋, `ZonedDateTime`은 자기 오프셋으로 ISO 문자열 바인딩. |
| `TemporalAccessorValueHandler` (model) | `java.util.Date`(다른 DB에서 읽은 `Timestamp`)를 같은 순간의 `LocalDateTime`/`ZonedDateTime`으로. |
| `PostgreJSONValueHandler` (postgresql) | 다른 처리기의 내용 객체(Oracle JSON)를 `PostgreContentJSON`으로(`Types.OTHER`로 바인딩). |

**판단(손실 없는 쪽을 고름)**

- `jsonb` → MariaDB: `LONGTEXT`. MariaDB의 `JSON`은 `LONGTEXT` + `json_valid` CHECK의 별칭이고 형식 목록에 없다. 값은 같고, MySQL처럼 `JSON` 형식이 목록에 있으면 `JSON`을 쓴다.
- 시각대가 있는 값 → MariaDB `DATETIME(6)`: MariaDB에 시각대 형식이 없다. 순간은 JVM 시각대의 벽시계 시각으로 보존되고 원래 오프셋은 남지 않는다(PostgreSQL `timestamptz`도 오프셋을 저장하지 않음).
- Oracle `NUMBER`(정밀도 없음) → 배정밀도(SQL Server `float`, MariaDB `DOUBLE PRECISION`; PostgreSQL은 기존 변환기대로 `numeric`). 어떤 고정 소수 자리도 모든 값을 담지 못하고, 정수(이전)는 소수를 잘랐다. SQL Server Migration Assistant의 기본 매핑(`float(53)`)과 같다.
- Oracle `NUMBER(p,0)` → `numeric(p,0)`(이전 `int`/`INTEGER`): `NUMBER(10,0)`·`NUMBER(19,0)`의 값이 `int`를 넘을 수 있어(이전 SQL Server `NUMBER(19,0)` → `int`) 같은 자릿수의 소수 형식으로 둔다.
- 다른 DB의 TINYINT → SQL Server·MariaDB `smallint`: SQL Server `tinyint`는 0~255, MySQL·MariaDB는 -128~127이라 어느 쪽이 원본이든 넘칠 수 있다.
- 문자 길이: `nvarchar(n)`의 n은 원본 문자 수 그대로(4000 넘으면 `MAX`). MariaDB `VARCHAR`는 utf8mb4 16383자까지 두고 그보다 길면 `LONGTEXT`.

**Oracle 대상과 남은 매핑 (2026-11-07 오후)**

위 작업 뒤에도 Oracle로 가는 복사는 형식은 맞게 만들고 값 바인딩에서 실패했다(PostgreSQL → Oracle ORA-17004, MariaDB → Oracle ORA-01843).
실수 끝값(`1.2345678901234567e300`, `-2.5e-300`)을 줄이지 않고 다시 확인하니 SQL Server → Oracle도 "Underflow"로 실패했다(위 확인은 `±1e±100`으로 줄인 값).
원본에 열 두 개를 더해 확인했다: `c_korean_full`(한글 100자, 300바이트), PostgreSQL `c_numeric_free`(정밀도 없는 `numeric`, `12345678901234567890.123456789`, `-0.000000001`).
고치기 전 결과(이 작업 전 devel 빌드): 12쌍 중 PostgreSQL → Oracle "Overflow", MariaDB → Oracle·SQL Server → Oracle "Underflow", PostgreSQL → SQL Server
"Arithmetic overflow error converting numeric to data type numeric", PostgreSQL → MariaDB "Out of range value for column 'c_numeric_free'"(실수 오류가 먼저 나서 JSON·시각 오류는 가려짐).

근본 원인:

1. **다른 DB의 내용 객체가 자기 드라이버 방식으로 바인딩됨.** `DatabaseTransferConsumer.fetchRow`(`:364`)는 원본 값을 대상 처리기의 `getValueFromObject`로 넘기는데,
   `JDBCContentValueHandler.getValueFromObject`는 `DBDContent`를 그대로 돌려주고(`:239-243`, 고치기 전) 바인딩은 내용 객체의 `bindParameter`가 한다.
   PostgreSQL `json`의 `PostgreContentJSON`은 `setObject(…, Types.OTHER)`(`PostgreContentJSON.java:63`)라 Oracle 드라이버가 ORA-17004(부적합한 열 유형)를 냈다.
   드라이버 전용 바인딩을 가진 다른 내용 클래스(Oracle `OracleContentXML`·`OracleContentOpaque` 등)가 다른 DB로 갈 때도 같은 경로다(확인하지 않음).
2. **텍스트로 읽은 시각을 TIMESTAMP에 바인딩함.** MariaDB `TIME`은 24시간을 넘을 수 있어 문자열로 읽는다(`MySQLDateTimeValueHandler.java:75-77`). Oracle에는 TIME이 없어
   대상은 `TIMESTAMP`인데, timestamp 형식기가 `23:59:58`을 해석하지 못해 문자열이 남고(`DateTimeCustomValueHandler.java:67-81`), `OracleTimestampValueHandler.bindValueObject`는
   `Timestamp.valueOf`가 실패하면 `setString`으로 넘겨(`:155-157`) ORA-01843(부적합한 월). 같은 바인딩 경고에 보이던 "Cannot bind attribute 'c_uuid'"는
   원본 결과 집합의 메타데이터 연결 디버그 로그(`DBExecUtils.java:933`)로, 성공한 MariaDB → PostgreSQL·SQL Server 복사에도 같은 줄이 남아 오류와 관계없다.
3. **Oracle 드라이버의 `setDouble`은 NUMBER로 보냄.** `BINARY_DOUBLE` 열에도 일반 숫자 처리기가 `setDouble`/`setFloat`(`JDBCNumberValueHandler.bindParameter`)을 써서
   값이 NUMBER(지수 -130~125)로 바뀌어 |x| ≥ 1e126은 "Overflow", |x| < 1e-130은 "Underflow". 표 편집(UPDATE)도 같다.
4. **`VARCHAR2(n)`은 바이트 길이.** 시험 DB의 `NLS_LENGTH_SEMANTICS`는 기본값 `BYTE`(문자 집합 AL32UTF8)라 한글 100자(300바이트)가 `VARCHAR2(100)`에 들어가지 않는다(ORA-12899).
   다른 DB의 길이는 문자 수다. 또 Oracle 열 모델(`OracleTableColumn`)은 `CHAR_USED`로 문자 길이를 읽기만 하고 단위를 버려(`:81-82`, 고치기 전) `VARCHAR2(100 CHAR)` 열의
   DDL이 `VARCHAR2(100)`으로 나왔고(Oracle → Oracle 복사도 바이트 열이 됨), 새 열 형식으로 준 `VARCHAR2(50 CHAR)`은 숫자만 읽는 `AbstractAttribute.setFullTypeName`(`:137-159`)에서 길이를 잃었다.
5. **정밀도 없는 소수가 같은 이름의 형식을 받음.** PostgreSQL `numeric`(정밀도·소수 자리 없음)은 SQL Server·MariaDB 형식 목록에서 이름으로 찾아져(`DBStructUtils` 이름 찾기)
   정밀도 없는 소수 규칙(`findNumericTargetType`)에 닿지 않았다. 수식어 없는 SQL Server `numeric`은 방언 기본값 `numeric(18,0)`, MariaDB `NUMERIC`은 `DECIMAL(10,0)`이라
   소수가 잘리고 큰 값은 넘쳤다. Oracle은 변환기가 `NUMBER`를 주지만, 새 열에 원본의 정밀도·소수 자리(둘 다 없음)를 옮긴 뒤(`DatabaseTransferUtils.java:498-506`)
   `OracleSQLDialect.getColumnTypeModifiers`가 정밀도 0을 38로 바꿔 `NUMBER(38)`(정수)을 만들어 소수를 잃었다(매핑 표에는 `NUMBER`로 보여 실제 DDL에서만 드러남).
6. **MariaDB `uuid` → PostgreSQL `varchar(36)`.** MariaDB `uuid`는 문자열 종류(STRING)라 같은 이름의 PostgreSQL `uuid`(OBJECT)를 종류가 달라 버리고 문자열 기본 형식을 골랐다.
7. **Oracle 숨은 열 `SYS_IME_OSON_…`은 제품에서는 보이지 않는다.** 원본 열은 `DTUtils.getAttributes`(`:243-246`)와 결과 집합 연결, 대상 열은 `DatabaseMappingAttribute`(`:199`)와
   Swing `DatabaseCopyMappings.readTargetColumns`(`:380`)가 숨은 열을 뺀다. 마법사 열 탭(21열)과 개체 탐색기의 열 폴더에서 확인했다. 앞의 "남긴 것"에 적은 것은
   시험용 `TmProbe`가 `getAttributes`를 그대로 불러 보인 것이라 코드는 고치지 않았다.

| 파일 | 내용 |
|---|---|
| `JDBCContentValueHandler` (model.jdbc) | 다른 데이터 소스의 내용 객체는 대상 형식에 맞는 이 처리기의 빈 내용(`getValueFromObject(null)`: 문자 → `JDBCContentChars`, CLOB → `JDBCContentCLOB`, 이진 → `JDBCContentBytes`, BLOB → `JDBCContentBLOB`)에 `updateContents`로 옮긴다. LOB 대상은 원본 저장소를 넘겨받아 큰 값을 여기서 메모리로 읽지 않는다. |
| `JDBCDateTimeValueHandler` (model.jdbc) | `TIMESTAMP` 열에 시각 문자열(`HH:mm[:ss[.f]]`)이 오면 1970-01-01의 그 시각(`java.sql.Time` 값과 같은 규칙). |
| `OracleBinaryFloatValueHandler` (oracle, 새 파일), `OracleValueHandlerProvider`, `plugin.xml` | `BINARY_FLOAT`/`BINARY_DOUBLE` 열의 숫자를 드라이버 형식 코드 100/101(`OracleTypes.BINARY_FLOAT`/`BINARY_DOUBLE`)로 `setObject`해 IEEE 값 그대로 보낸다. 표 편집에도 쓰인다. |
| `OracleTableColumn` (oracle) | `CHAR_USED = 'C'`를 기억하고(`isCharLengthSemantics`), `setFullTypeName`이 `(n CHAR)`/`(n BYTE)`를 읽는다. |
| `OracleSQLDialect` (oracle) | 변환기: 길이 4000 이하인 다른 DB 문자열 → `VARCHAR2(n CHAR)`, 고정 길이(JDBC CHAR/NCHAR) → `CHAR(n CHAR)`(`VARCHAR`만 `VARCHAR2(n)`으로 바꾸던 분기는 이 규칙에 합침). `getColumnTypeModifiers`: 문자 길이 열이면 `(n CHAR)`, 정밀도·소수 자리가 모두 없는 `NUMBER`는 수식어 없이. |
| `DBStructUtils` (model) | 정밀도 없는 소수(`isDecimalWithoutPrecision`)는 같은 이름의 대상 형식을 쓰지 않고 정밀도 없는 소수 규칙(배정밀도)으로. |
| `PostgreDialect` (postgresql) | 변환기에 MariaDB `uuid` → `uuid`. |

판단:

- PostgreSQL `numeric`(정밀도 없음) → SQL Server `float`, MariaDB `DOUBLE PRECISION`(Oracle `NUMBER`와 같은 규칙). 두 DB에는 정밀도 없는 소수를 손실 없이 담는 형식이 없다
  (SQL Server `decimal`은 38자리, MariaDB `DECIMAL`은 65자리이고 소수 자리를 미리 정함). 고정 소수 자리(예: `numeric(38,10)`)는 더 작은 소수를 말없이 반올림하고 정수부가
  자리를 넘으면 실패하며, 이전 `numeric(18,0)`은 소수를 모두 잃었다. (2026-12-29부터 고정 소수 자리를 쓰고, 담지 못하는 값은 거절한다. 아래 "정밀도 없는 수".) 배정밀도는 유효 숫자 15~17자리까지 보존하고 ±1e308 안의 값은 모두 들어간다.
  정확한 소수가 필요하면 열 탭에서 대상 형식을 `numeric(p,s)`로 바꾼다. PostgreSQL ↔ Oracle은 `numeric` ↔ `NUMBER`(38자리)로 둔다.
- 문자 길이 단위는 `CHAR`(`VARCHAR2(n CHAR)`, `CHAR(n CHAR)`). `NVARCHAR2`/`NCHAR`는 쓰지 않는다: 데이터베이스 문자 집합(AL32UTF8, 23ai 기본)이 모든 문자를 담고,
  `NVARCHAR2`는 AL16UTF16에서 2000자까지이며 국가 문자 바인딩(`setNString`)과 `N'…'` 리터럴이 필요하다. 그래서 SQL Server `nchar(10)`도 이전 `NCHAR(10)` 대신 `CHAR(10 CHAR)`.
  바이트 한도는 그대로라(`MAX_STRING_SIZE = STANDARD`이면 4000바이트) `VARCHAR2(4000 CHAR)`에 한글 1334자 이상은 ORA-12899로 실패한다(말없이 잘리지 않음).
- MariaDB `TIME`(문자열) → Oracle `TIMESTAMP`는 1970-01-01의 그 시각(PostgreSQL·SQL Server `time`과 같음). 24시간을 넘는 값(`838:59:59`)은 시각으로 바꾸지 않아 Oracle이 거부한다.
- 다른 DB의 내용 객체는 대상 처리기가 늘 자기 내용으로 바꾼다(같은 데이터 소스 안의 복사는 전처럼 그대로). 대상이 LOB가 아니면(`varbinary(max)`, `bytea` 등) 값을 메모리로 읽는다.

**형식 매핑 표 (고치기 전 → 고친 뒤)** — 원본 열 형식, 대상별 매핑 결과. "=" 는 바뀌지 않음.
`TmProbe`(시험용, 저장소 밖)가 앱 안에서 각 원본 열에 `DBStructUtils.mapTargetDataType(대상 데이터 소스, 열, true)`를 불러 얻은 값이고, 실제 마법사의 "대상 DDL" 탭과 같다.
2026-11-07 오후 작업(위 "Oracle 대상과 남은 매핑")으로 바뀐 칸은 "고친 뒤"에 반영했고 `c_korean_full`, `c_numeric_free` 행을 더했다(이 두 행의 "고치기 전"은 그 작업 전 devel).

원본 **PostgreSQL**:

| 열 | 원본 형식 | → SQL Server | → MariaDB | → Oracle |
|---|---|---|---|---|
| id | `int4` | `bigint` → **`int`** | `TINYINT` → **`INTEGER`** | `INTEGER` = |
| c_smallint | `int2` | `bigint` → **`smallint`** | `TINYINT` → **`SMALLINT`** | `INTEGER` → **`SMALLINT`** |
| c_bigint | `int8` | `bigint` = | `TINYINT` → **`BIGINT`** | `INTEGER` = |
| c_numeric | `numeric(12, 2)` | `numeric(12,2)` = | `NUMERIC(12,2)` = | `NUMBER(12,2)` = |
| c_real | `float4` | `float` → **`real`** | `FLOAT` = | `REAL` → **`BINARY_FLOAT`** |
| c_double | `float8` | `float` = | `FLOAT` → **`DOUBLE PRECISION`** | `REAL` → **`BINARY_DOUBLE`** |
| c_bool | `bool` | `bit` = | `BOOL` = | `BOOLEAN` = |
| c_date | `date` | `date` = | `DATE` = | `DATE` = |
| c_time | `time` | `time` = | `TIME` = | `TIME` → **`TIMESTAMP`** |
| c_timestamp | `timestamp` | `datetime` → **`datetime2`** | `TIMESTAMP` → **`DATETIME(6)`** | `TIMESTAMP` = |
| c_timestamptz | `timestamptz` | `datetime` → **`datetimeoffset`** | `TIMESTAMP` → **`DATETIME(6)`** | `TIMESTAMP` → **`TIMESTAMP WITH TIME ZONE`** |
| c_varchar | `varchar(50)` | `varchar(50)` → **`nvarchar(50)`** | `VARCHAR(50)` = | `VARCHAR2(50)` → **`VARCHAR2(50 CHAR)`** |
| c_text | `text` | `text` → **`nvarchar(MAX)`** | `TEXT` → **`LONGTEXT`** | `VARCHAR2(100)` → **`CLOB`** |
| c_char | `bpchar(10)` | `varchar(10)` → **`nchar(10)`** | `VARCHAR(10)` = | `VARCHAR2(10)` → **`VARCHAR2(10 CHAR)`** |
| c_uuid | `uuid` | `geometry(100)` → **`uniqueidentifier`** | `UUID` = | `TABLE(100)` → **`VARCHAR2(36)`** |
| c_json | `json` | `varbinary` → **`nvarchar(MAX)`** | `LONGBLOB` → **`LONGTEXT`** | `JSON` = |
| c_jsonb | `jsonb` | `varbinary` → **`nvarchar(MAX)`** | `LONGBLOB` → **`LONGTEXT`** | `JSON` = |
| c_bytea | `bytea` | `varbinary(MAX)` = | `BINARY` → **`LONGBLOB`** | `BLOB` = |
| c_korean | `varchar(100)` | `varchar(100)` → **`nvarchar(100)`** | `VARCHAR(100)` = | `VARCHAR2(100)` → **`VARCHAR2(100 CHAR)`** |
| c_korean_full | `varchar(100)` | `nvarchar(100)` = | `VARCHAR(100)` = | `VARCHAR2(100)` → **`VARCHAR2(100 CHAR)`** |
| c_numeric_free | `numeric` | `numeric(18,0)` → **`float`** | `NUMERIC` → **`DOUBLE PRECISION`** | `NUMBER` = (새 열 DDL `NUMBER(38)` → **`NUMBER`**) |

원본 **SQL Server**:

| 열 | 원본 형식 | → PostgreSQL | → MariaDB | → Oracle |
|---|---|---|---|---|
| id | `int` | `int` = | `INT` = | `INTEGER` = |
| c_smallint | `smallint` | `smallint` = | `SMALLINT` = | `SMALLINT` = |
| c_bigint | `bigint` | `bigint` = | `BIGINT` = | `INTEGER` = |
| c_numeric | `numeric(12,2)` | `numeric(12,2)` = | `NUMERIC(12,2)` = | `NUMBER(12,2)` = |
| c_real | `real` | `real` = | `REAL` = | `REAL` → **`BINARY_FLOAT`** |
| c_double | `float` | `float8` → **`double precision`** | `FLOAT` → **`DOUBLE PRECISION`** | `FLOAT` → **`BINARY_DOUBLE`** |
| c_bool | `bit` | `bit` → **`boolean`**(2026-11-07 밤) | `BIT` = | `DECIMAL(1,0)` = |
| c_date | `date` | `date` = | `DATE` = | `DATE` = |
| c_time | `time` | `time` = | `TIME` = | `TIME` → **`TIMESTAMP`** |
| c_timestamp | `datetime2` | `timestamp` = | `TIMESTAMP` → **`DATETIME(6)`** | `TIMESTAMP` = |
| c_timestamptz | `datetimeoffset` | `timestamp` → **`timestamptz`** | `TIMESTAMP` → **`DATETIME(6)`** | `TIMESTAMP` → **`TIMESTAMP WITH TIME ZONE`** |
| c_varchar | `varchar(50)` | `varchar(50)` = | `VARCHAR(50)` = | `VARCHAR2(50)` → **`VARCHAR2(50 CHAR)`** |
| c_text | `nvarchar(MAX)` | `varchar` = | `TEXT` → **`LONGTEXT`** | `VARCHAR2(100)` → **`CLOB`** |
| c_char | `char(10)` | `varchar(10)` = | `CHAR(10)` → **`CHAR(10 CHAR)`** | `CHAR(10)` = |
| c_uuid | `uniqueidentifier` | `varchar(16)` → **`uuid`** | `VARCHAR(16)` → **`UUID`** | `VARCHAR2(16)` → **`VARCHAR2(36)`** |
| c_json | `nvarchar(MAX)` | `varchar` = | `TEXT` → **`LONGTEXT`** | `VARCHAR2(100)` → **`CLOB`** |
| c_nchar | `nchar(10)` | `varchar(10)` = | `VARCHAR(10)` = | `NCHAR(10)` → **`CHAR(10 CHAR)`** |
| c_bytea | `varbinary(MAX)` | `bytea` = | `VARBINARY` → **`LONGBLOB`** | `BLOB` = |
| c_korean | `nvarchar(100)` | `varchar(100)` = | `VARCHAR(100)` = | `VARCHAR2(100)` → **`VARCHAR2(100 CHAR)`** |
| c_ntext_old | `ntext` | `text(10485760)` → **`text`** | `TEXT(65535)` → **`LONGTEXT`** | `VARCHAR2(4000)` → **`CLOB`** |
| c_text_old | `text` | `text(10485760)` → **`text`** | `TEXT(65535)` → **`LONGTEXT`** | `VARCHAR2(4000)` → **`CLOB`** |
| c_korean_full | `nvarchar(100)` | `varchar(100)` = | `VARCHAR(100)` = | `VARCHAR2(100)` → **`VARCHAR2(100 CHAR)`** |

원본 **MariaDB**:

| 열 | 원본 형식 | → PostgreSQL | → SQL Server | → Oracle |
|---|---|---|---|---|
| id | `int(11)` | `int` = | `int` = | `INTEGER` = |
| c_smallint | `smallint(6)` | `smallint` = | `smallint` = | `SMALLINT` = |
| c_bigint | `bigint(20)` | `bigint` = | `bigint` = | `INTEGER` = |
| c_numeric | `decimal(12,2)` | `decimal(12,2)` = | `decimal(12,2)` = | `DECIMAL(12,2)` = |
| c_real | `float` | `float8` → **`float4`** | `float` = | `FLOAT` → **`BINARY_FLOAT`** |
| c_double | `double` | `double precision` = | `int` → **`float`** | `DOUBLE PRECISION` → **`BINARY_DOUBLE`** |
| c_bool | `tinyint(1)` | `int4` → **`smallint`** | `tinyint` → **`smallint`** | `INTEGER` → **`SMALLINT`** |
| c_date | `date` | `date` = | `date` = | `DATE` = |
| c_time | `time` | `time` = | `time` = | `TIME` → **`TIMESTAMP`** |
| c_timestamp | `datetime(6)` | `timestamp` = | `datetime` → **`datetime2`** | `TIMESTAMP` = |
| c_timestamptz | `timestamp(6)` | `timestamp` = | `datetime` → **`datetime2`** | `TIMESTAMP` = |
| c_varchar | `varchar(50)` | `varchar(50)` = | `varchar(50)` → **`nvarchar(50)`** | `VARCHAR2(50)` → **`VARCHAR2(50 CHAR)`** |
| c_text | `longtext` | `text(10485760)` → **`text`** | `text` → **`nvarchar(MAX)`** | `VARCHAR2(4000)` → **`CLOB`** |
| c_char | `char(10)` | `varchar(10)` = | `char(10)` → **`nchar(10)`** | `CHAR(10)` → **`CHAR(10 CHAR)`** |
| c_uuid | `uuid` | `varchar(36)` → **`uuid`** | `varchar(36)` → **`uniqueidentifier`** | `VARCHAR2(36)` = |
| c_json | `longtext` | `text(10485760)` → **`text`** | `text` → **`nvarchar(MAX)`** | `VARCHAR2(4000)` → **`CLOB`** |
| c_tinyint | `tinyint(4)` | `int4` → **`smallint`** | `tinyint` → **`smallint`** | `INTEGER` → **`SMALLINT`** |
| c_bytea | `longblob` | `bytea` = | `varbinary(MAX)` = | `BLOB` = |
| c_korean | `varchar(100)` | `varchar(100)` = | `varchar(100)` → **`nvarchar(100)`** | `VARCHAR2(100)` → **`VARCHAR2(100 CHAR)`** |
| c_mediumint | `mediumint(9)` | `int4` → **`integer`** | `bigint` → **`int`** | `INTEGER` = |
| c_int_unsigned | `int(10) unsigned` | `int` → **`bigint`** | `int` → **`bigint`** | `INTEGER` = |
| c_korean_full | `varchar(100)` | `varchar(100)` = | `nvarchar(100)` = | `VARCHAR2(100)` → **`VARCHAR2(100 CHAR)`** |

원본 **Oracle**:

| 열 | 원본 형식 | → PostgreSQL | → SQL Server | → MariaDB |
|---|---|---|---|---|
| ID | `NUMBER(10,0)` | `numeric(10,0)` = | `int` → **`numeric(10,0)`** | `INTEGER` → **`NUMERIC(10,0)`** |
| C_SMALLINT | `NUMBER(5,0)` | `numeric(5,0)` = | `int` → **`numeric(5,0)`** | `SMALLINT` → **`NUMERIC(5,0)`** |
| C_BIGINT | `NUMBER(19,0)` | `numeric(19,0)` = | `int` → **`numeric(19,0)`** | `BIGINT` → **`NUMERIC(19,0)`** |
| C_NUMERIC | `NUMBER(12,2)` | `numeric(12,2)` = | `float` → **`numeric(12,2)`** | `FLOAT` → **`NUMERIC(12,2)`** |
| C_REAL | `BINARY_FLOAT` | `float8` → **`double precision`** | `float` = | `FLOAT` → **`DOUBLE PRECISION`** |
| C_DOUBLE | `BINARY_DOUBLE` | `varbit` → **`double precision`** | `int` → **`float`** | `DOUBLE` → **`DOUBLE PRECISION`** |
| C_BOOL | `BOOLEAN` | `boolean` = | `bit` = | `BOOLEAN` = |
| C_DATE | `DATE` | `date` → **`timestamp`** | `date` → **`datetime2`** | `DATE` → **`DATETIME(6)`** |
| C_TIMESTAMP | `TIMESTAMP` | `timestamp` = | `datetime` → **`datetime2`** | `TIMESTAMP` → **`DATETIME(6)`** |
| C_TIMESTAMPTZ | `TIMESTAMP WITH TIME ZONE` | `timestamp with time zone` → **`timestamptz`** | `datetime` → **`datetimeoffset`** | `TIMESTAMP` → **`DATETIME(6)`** |
| C_VARCHAR | `VARCHAR2(50)` | `varchar(50)` = | `varchar(50)` → **`nvarchar(50)`** | `VARCHAR(50)` = |
| C_TEXT | `CLOB` | `bytea(4000)` → **`text`** | `varbinary(4000)` → **`nvarchar(MAX)`** | `LONGBLOB` → **`LONGTEXT`** |
| C_CHAR | `CHAR(10)` | `varchar(10)` = | `char(10)` → **`nchar(10)`** | `CHAR(10)` = |
| C_UUID | `RAW(16)` | `bytea(16)` → **`bytea`** | `varbinary(16)` = | `BINARY(16)` = |
| C_JSON | `JSON(8200)` | `jsonb` = | `varbinary(8200)` → **`nvarchar(MAX)`** | `LONGBLOB` → **`LONGTEXT`** |
| C_NCLOB | `NCLOB` | `bytea(4000)` → **`text`** | `varbinary(4000)` → **`nvarchar(MAX)`** | `LONGBLOB` → **`LONGTEXT`** |
| C_BYTEA | `BLOB` | `bytea(4000)` → **`bytea`** | `varbinary(4000)` → **`varbinary(MAX)`** | `BLOB` → **`LONGBLOB`** |
| C_KOREAN | `NVARCHAR2(100)` | `varchar(100)` = | `varchar(100)` → **`nvarchar(100)`** | `VARCHAR(100)` = |
| C_NUMBER | `NUMBER` | `numeric` = | `int` → **`float`** | `BIGINT` → **`DOUBLE PRECISION`** |
| C_FLOAT | `FLOAT` | `float8` → **`double precision`** | `float` = | `FLOAT` → **`DOUBLE PRECISION`** |
| C_KOREAN_FULL | `VARCHAR2(100 CHAR)`(고치기 전 표시 `VARCHAR2(100)`) | `varchar(100)` = | `nvarchar(100)` = | `VARCHAR(100)` = |

**데이터 확인** — 각 쌍을 Swing 제품의 Tasks ▸ Copy Tables…(새 테이블)로 복사하고, 시험용 비교기(`TmVerify`, 앱의 JDBC 연결로 두 테이블을 `ORDER BY` 첫 열로 읽어 열마다 비교:
정수·소수는 정확히, 실수는 상대 오차 1e-6, 날짜시각은 순간(1 µs 이내), 문자열·이진·UUID·JSON(공백 무시))로 원본과 비교했다. 원본 행: 최댓값·최솟값 행(int/smallint/bigint 끝값,
`9999999999.99`, `1.2345678901234567e300`, `-2.5e-300`, `1900-01-01`, 한글·일본어·악센트 문자열), 모두 NULL인 행, 5,000자 한글 `text`, 따옴표·쉼표 문자열, JSON 배열·객체.

| 원본 → 대상 | 결과 |
|---|---|
| PostgreSQL → SQL Server | 4/4행, 19열 모두 같음(한글 `nvarchar`, `timestamptz` → `datetimeoffset` 순간 같음, uuid, JSON, bytea). 고치기 전: `uuid` → `geometry`로 "binding not supported", 문자열만 복사하면 한글이 `?` |
| PostgreSQL → MariaDB | 4/4행, 모두 같음(int 끝값, `1.2345678901234567e300`, 1900-01-01, 5,000자 한글). 고치기 전: `id TINYINT` 등, `json` → `LONGBLOB`로 "Could not convert" |
| PostgreSQL → Oracle | 4/4행, 21열 모두 같음(2026-11-07 오후: `json`/`jsonb` → `JSON`, `float8` 1.23e300·-2.5e-300 → `BINARY_DOUBLE`, `time` → `TIMESTAMP` 1970-01-01, 한글 100자 → `VARCHAR2(100 CHAR)`, 정밀도 없는 `numeric` → `NUMBER`). 그 전: "Overflow"(그 뒤 ORA-17004) |
| SQL Server → PostgreSQL | 4/4행, 21열 모두 같음(`datetimeoffset` → `timestamptz`, `uniqueidentifier` → `uuid`, `ntext`/`text` → `text`) |
| SQL Server → MariaDB | 4/4행, 모두 같음(`float` → `DOUBLE PRECISION`, `varbinary(max)` → `LONGBLOB`, `uniqueidentifier` → `UUID`) |
| SQL Server → Oracle | 4/4행, 22열 모두 같음(`1900-01-01`은 Oracle에 `1900-01-01 00:00:00`으로 저장됨을 sqlplus로 확인). 2026-11-07 오후에 실수 끝값을 줄이지 않고 다시 확인: 그 전 "Underflow" |
| MariaDB → PostgreSQL | 4/4행, 모두 같음(`int unsigned` 4294967295 → `bigint`, `tinyint` -128 → `smallint`) |
| MariaDB → SQL Server | 4/4행, 모두 같음(`double` → `float`, `tinyint` -128 → `smallint`, 한글 `nvarchar`) |
| MariaDB → Oracle | 4/4행, 22열 모두 같음(2026-11-07 오후: `time` 문자열 → `TIMESTAMP` 1970-01-01, `uuid` → `VARCHAR2(36)`, `double` 끝값 → `BINARY_DOUBLE`). 그 전: "Underflow"(그 뒤 ORA-01843) |
| Oracle → PostgreSQL | 4/4행, 20열 모두 같음(`CLOB`/`NCLOB` → `text`, `JSON` → `jsonb`, `BINARY_DOUBLE` 1.23e300, `NUMBER` 123.456) |
| Oracle → SQL Server | 4/4행, 모두 같음(`NUMBER(19,0)` 끝값, `NUMBER` → `float` 123.456, `TIMESTAMP WITH TIME ZONE` → `datetimeoffset`) |
| Oracle → MariaDB | 4/4행, 모두 같음 |

2026-11-07 오후에 이 작업의 빌드로 12쌍을 모두 다시 복사했다(열 두 개를 더한 원본, 실수 끝값 그대로): 12쌍 모두 4/4행, 모든 열 같음(PostgreSQL·Oracle 원본 21열,
SQL Server·MariaDB 원본 22열). PostgreSQL → SQL Server·MariaDB의 `c_numeric_free`는 배정밀도라 비교기의 상대 오차(1e-6) 안에서 같고, 자릿수 17 넘는 부분은 남지 않는다(위 "판단").
비교기는 이때 시각대 없는 날짜시각을 JVM 시각대를 거치지 않는 벽시계 값(`LocalDateTime`)으로 비교하게 바꿨다(1900년 Asia/Seoul 지방시 오프셋 때문에 생기던 차이를 없앰).

### @export 명령 (2026-11-07)

쿼리 창 스크립트의 `@export` 명령은 오류 없이 무시되고 다음 쿼리가 쿼리 창에서 그냥 실행되었다(SWT 대조 B-S12).

- 원인: 모델의 `SQLCommandExport`(model.sql)는 명령을 읽어 스크립트 문맥에 pragma `export`를 두기만 한다. 실행 엔진은 다음 쿼리에서
  `com.seizia.chromite.sqlCommand` 확장점의 pragma 처리기를 찾는데(`SQLQueryExecuteJob.executeSingleQuery`), 처리기 `SQLPragmaExport`는 SWT 제거 때
  지운 `data.transfer.ui` 번들에 있었다. 처리기가 없으면 pragma를 건너뛰고 쿼리를 그대로 실행한다.
- 고친 것: Swing 번들이 같은 pragma 처리기 `SqlExportPragma`를 등록한다(`plugin.xml`). SWT처럼 다음 쿼리를 쿼리 창에서 실행하지 않고(쿼리 소비),
  명령의 형식·옵션을 채운 Export Data 마법사(`DataExportWizard.openForExportCommand`)를 연다. 내보내기는 데이터 전송 엔진이 한다.
  Messages 탭에 "@export: 다음 문장을 데이터 내보내기 마법사(CSV)로 보냈습니다. 쿼리 창에서는 실행하지 않았습니다." 줄을 쓴다.
  엔진은 소비한 쿼리 뒤에서 스크립트를 멈춘다(SWT와 같음, 뒤 문장은 실행하지 않음).
- 명령 형식(SWT와 같음): `@export {"type": "csv", "processor": {...}, "consumer": {...}, "producer": {...}}` 다음 줄에 내보낼 SELECT.
  - `type`: 처리기 `stream.<type>`(csv, json, xml, html, markdown.table, sql, txt, xlsx 등). `"searchSimilar": true`이면 AI 형식 이름·짧은 이름·파일 확장자도 찾는다.
  - `processor`: 형식 속성(예: CSV `delimiter`). 형식의 기본값 위에 덮어 형식 설정 단계에 보인다.
  - `consumer`: 형식 설정·출력 단계의 칸에 들어가는 것 — `outputFolder`, `outputFilePattern`, `outputEncoding`, `outputEncodingBOM`, `outputClipboard`, `compressResults`,
    `useSingleFile`, `openFolderOnFinish`, `deleteFileInCaseOfFail`(2026-12-27부터 효과 없음), `dataFileConflictBehavior`, `valueFormat`, `lobExtractType`, `lobEncoding`,
    `outputTimestampPattern`, `splitOutFiles`, `maxOutFileSize`(2026-11-08까지 마지막 셋은 칸 없이 설정에 넣었다).
  - `producer`: 원본 읽기 설정 단계의 칸에 들어가는 것 — `fetchSize`, `openNewConnections`, `queryRowCount`, `extractType`, `segmentSize`
    (기본: 새 연결, 행 수 세기, 모델 필드 기본값).
- 거절(오류로 멈춤, Messages에 이유와 받는 값 목록): `type` 없음, 모르는 형식, 모르는 형식 속성, 위 목록 밖의 `consumer`/`producer` 옵션(`includePipesConfiguration`,
  `formatterProfile`, 실행 명령(마법사의 칸이 있지만 SQL 문서의 글이 명령을 정하게 두지 않는다), 열 매핑, 결과 표 선택 옵션 등), 다음 문장이 데이터를 바꾸지 않는 SELECT 하나가 아님(`DataExportWizard.canExportQuery`).
  SWT는 모르는 형식 속성을 로그만 남기고 건너뛰었지만 그러면 사용자가 준 옵션이 조용히 무시된다. SELECT만 받는 것은 내보내기가 새 연결에서 쿼리를 실행하므로
  데이터를 바꾸는 문장이 쿼리 창의 수동 커밋 트랜잭션 밖에서 커밋되면 안 되기 때문이다.
- 명령으로 연 마법사는 폴더·패턴·형식·형식 속성을 기억하지 않는다. 스크립트의 옵션이 Export Data…의 기본값을 바꾸면 안 되기 때문이다.
- 경로는 `"D:\\exports"`(JSON)와 `"D:/exports"` 모두 된다. 2026-11-07에는 `"D:/exports"`를 데이터 전송 엔진이 URI(`D` 파일 시스템)로 읽어
  "File system schema 'D' not recognized"로 실패했다(`DBFFileSystemManager.getPathFromString`, 마법사에 직접 입력해도 같음). 2026-11-08에 고침
  ([model-fixes.md](model-fixes.md) "작은 모델·안전·라이선스 수정").

### 남은 매핑과 기본 키 (2026-11-07 밤)

후속 과제 #39(나머지), #51, #52, #53. 결정(사용자 규칙 "제품 기능은 묻지 않는다"에 따라 주 에이전트가 정함): 기본 키를 만들고, `bit` → `boolean`.

- **기본 키(#39):** 새 테이블(새로 만들기, 삭제 후 다시 만들기)에 원본 테이블의 기본 키를 만든다. SWT도 만들지 않았지만, 기본 키 없이 복사된 테이블은 흔히 놀라는 결과라 만든다.
  - 원인: 구조 DDL(`DatabaseTransferUtils.generateStructTableDDL`)은 테이블·열 관리자로 `CREATE TABLE`만 만든다. 기본 키를 만드는 코드는 구조 DDL이 실패했을 때 쓰는
    일반 SQL 경로(`generateTargetTableDDL`의 `PRIMARY KEY (…)`)에만 있었고, 구조 DDL은 늘 쓰인다(`USE_STRUCT_DDL = true`).
  - 고친 것: 원본이 테이블이고 선언된 기본 키가 있으면(`getConstraints`의 `PRIMARY_KEY`, 고유 키·고유 인덱스는 NULL을 허용할 수 있어 쓰지 않음) `CREATE TABLE` 뒤에
    `ALTER TABLE <대상> ADD PRIMARY KEY (<열>…)`를 더한다. 이름은 데이터베이스가 정한다(PostgreSQL `<테이블>_pkey`, SQL Server `PK__…`, Oracle `SYS_C…`).
    키 열은 NOT NULL로 만든다(SQL Server는 NULL 허용 열에 기본 키를 만들지 못한다).
    키 열 가운데 건너뛴 열이 있으면 만들지 않는다. 대상 DDL 탭에 같은 문장이 보인다. 고유 키·인덱스·외래 키는 옮기지 않는다(아래 "남긴 것").
    `ALTER TABLE … ADD PRIMARY KEY`는 PostgreSQL·SQL Server·MariaDB·Oracle이 같은 문법이라 드라이버별 제약 조건 관리자를 쓰지 않았다.
  - 나중에 키를 더할 수 없는 대상(결함 729, 2026-12-26): SQLite에는 `ALTER TABLE … ADD PRIMARY KEY`가 없어, 기본 키가 있는 테이블을 복사하면 `CREATE TABLE`
    다음 문장이 실패하고 빈 테이블만 남았다. 만드는 방법을 데이터베이스 이름이 아니라 대상 모델의 답으로 정한다.

    | 대상 모델의 답 | 기본 키 | 해당 |
    | --- | --- | --- |
    | 방언이 `ALTER TABLE`을 지원(`supportsAlterTableStatement`) | 위의 `ALTER TABLE` 문장 | PostgreSQL, SQL Server, MySQL·MariaDB, Oracle, H2 등(문장이 전과 같음) |
    | 지원하지 않음 | 키 관리자로 만든 키를 `CREATE TABLE` 안에 `CONSTRAINT <테이블>_pk PRIMARY KEY (…)`로 | SQLite(LibSQL·D1 포함), Hive, Databricks, CUBRID 샤드 |
    | 키 관리자가 없거나 키를 만들 수 없다고 답함(`canCreateObject`) | 만들지 않음 | PrestoDB, Calcite Avatica, Kylin, Manticore(`supports-table-constraints=false`), Timeplus |

    둘째 줄은 테이블 디자이너가 새 테이블을 만드는 길과 같다. 같은 명령 컨텍스트에서 만든 키를 `SQLTableManager`가 `CREATE TABLE`에 넣고, 이름도 디자이너가
    제안하는 이름이다. 대상 DDL 탭은 같은 메서드의 결과를 보인다. 데이터 가져오기와 결과 표의 CREATE TABLE 생성도 이 메서드를 쓰지만 원본에 기본 키가 없어 달라지지 않는다.
    셋째 줄과 Hive·Databricks·CUBRID 샤드는 시험 서버가 없어 실행해 보지 못했다.
- **Oracle 열 복사의 문자 길이 단위(#51):** 테이블 디자이너에서 기존 열을 복사·붙여넣으면(`OracleTableColumnManager.copyColumnProperties`) 길이 숫자만 옮겨
  `VARCHAR2(50 CHAR)` 열의 복사본이 `VARCHAR2(50)`(바이트)이 되었다. 단위(`OracleTableColumn.setCharLengthSemantics`)도 옮긴다.
- **`MAX_STRING_SIZE`(#52):** 다른 DB 문자열을 `VARCHAR2(n CHAR)`로 둘지 `CLOB`으로 둘지 정하는 한도가 4000으로 고정이었다(`OracleSQLDialect`).
  연결할 때(`initDriverSettings`) `V$PARAMETER`의 `max_string_size`를 읽어 `EXTENDED`면 32767, 아니면 4000. `V$PARAMETER`는 `SELECT_CATALOG_ROLE`이나
  권한이 있어야 읽히고(시험 사용자 `CHR_MFB`는 ORA-00942), 12c 전 서버에는 이 매개변수가 없다. 그때는 4000을 쓴다(더 긴 문자열은 모든 값을 담는 `CLOB`).
  읽기가 어떤 이유로 실패해도(문장·결과가 없는 세션, SQL이 아닌 예외) 4000으로 두고 디버그 로그만 남긴다. 방언 설정은 연결과 파싱에서 쓰이므로 이 조회가 그것을 깨면 안 된다.
  바이트 한도는 그대로라 `EXTENDED`에서도 32767바이트를 넘는 한글 문자열은 ORA-12899로 실패한다(말없이 잘리지 않음).
- **`bit` → PostgreSQL(#53):** SQL Server `bit`가 PostgreSQL `bit`(비트 문자열)가 되었다. 이름 찾기(`DBStructUtils`)가 같은 이름을 찾고, 두 형식 모두 JDBC `BIT`라
  데이터 종류도 같았다. PostgreSQL 방언 변환기가 다른 DB의 한 비트 `BIT`(JDBC `BIT`, 정밀도 1 이하: SQL Server `bit`, MySQL/MariaDB `BIT(1)`)를 `boolean`으로 둔다.
  여러 비트(`BIT(8)`)와 PostgreSQL 계열 원본은 그대로다.
- **Oracle `NUMBER(p,0)`(#53):** 이미 같은 자릿수의 `numeric(p,0)`이다(PostgreSQL 방언 변환기의 `number`, 2026-11-07 오후 표의 `ID`). 다시 확인만 했고 코드는 바꾸지 않았다.
  DDL에는 PostgreSQL이 같은 형식으로 보는 `numeric(10)`으로 나온다.
- **아주 작은 수(#53):** 표에 `-2.5E-300`이 `-0`으로 보이던 것은 [swing-result-viewer.md](swing-result-viewer.md) "아주 작은 수의 표시".
- **NULL 열이 바뀌는 행의 삽입(확인 중 찾음):** PostgreSQL → SQL Server 복사에서 `B` 행의 NULL `note`에 앞 행 값 `한글`이 들어가고, `C` 행은 SQL Server 오류 245
  ("Conversion failed when converting the nvarchar value 'x' to data type bit")로 멈췄다(기본 키 없는 원본으로도 같음 — 이 작업 전부터 있던 결함).
  삽입 문장은 NULL인 열을 빼고 만드는데(`ExecuteInsertBatchImpl`), 행의 NULL 열이 앞 행과 다를 때 새 문장을 준비하는 조건이 "일괄 처리에 쌓인 문장이 있을 때"
  (`ExecuteBatchImpl.processBatch`, `statementsInBatch > 0`)라, 행마다 실행하는 경로(일괄 처리를 쓰지 않을 때)에서는 앞 행의 문장을 그대로 썼다. 그래서 새로 NULL이 된
  열의 매개변수에 앞 행 값이 남고 뒤 매개변수가 한 칸씩 밀렸다. 조건을 "준비한 문장이 있을 때"로 바꿨다(일괄 처리면 전처럼 먼저 실행). 같은 경로를 쓰는 스크립트 생성(값을 넣은
  INSERT 미리 보기)도 같은 원인이었다. 이 복사가 왜 일괄 처리를 쓰지 않았는지(SQL Server `supportsBatchUpdates`는 참, "행을 하나씩 삽입"은 꺼짐)는 찾지 못했다.

### 고급 옵션 (2026-11-08)

SWT 대조 C-36(테이블 복사 고급), C-37(내보내기 고급). 브랜치 `chromite/transfer-advanced-options`.

- **작업 저장과의 관계:** 모든 값은 모델의 노드 설정(`DatabaseProducerSettings`, `DatabaseConsumerSettings`, `StreamConsumerSettings`)과
  매핑(`DatabaseMappingAttribute`의 변환기, `StreamMappingContainer`)에 넣는다. 그래서 작업으로 저장하면(작업으로 저장, [swing-database-tasks.md](swing-database-tasks.md)
  "데이터 전송 작업") 각 설정의 `saveSettings`로 함께 저장된다. 저장된 작업을 열면 칸에 다시 채운다: 파일 작업은 `@export`와 같은 길(원본 옵션, 시각 형식·나누기)에 더해
  데이터 형식 프로필과 내보낼 열, 복사 작업은 `DatabaseCopyPages.applyTask`가 중복 키 처리·고유 키 위반 건너뛰기·값 직접 쓰기·쿼리 관리자 기록과 원본 옵션까지.
  비우기·다시 만들기 확인은 Finish(실행) 때만 묻고 작업으로 저장할 때는 묻지 않는다(실행하지 않으므로). 매핑 규칙만 SWT처럼 연결·전역 설정에 둔다(작업이 아니라 대상 데이터베이스의 규칙).
- **원본 읽기 설정 단계(`DataTransferExtractPage`, SWT `DatabaseProducerPageExtractSettings`):** 형식 단계 뒤(Copy Tables…는 원본 단계 뒤)에 두고
  파일 내보내기와 테이블 복사가 함께 쓴다. 별도 연결, 먼저 행 수 세기, 가져오기 크기, 구간으로 나눠 읽기와 구간당 행 수. 기본값은 모델 필드 기본값이다
  (새 연결 켬, 행 수 세기 켬, 10000, 한 쿼리, 100000). 그 전에는 두 경로가 새 연결·행 수 세기를 코드에서 늘 켰다(같은 값). `@export`의 원본 옵션도 이 칸에 들어간다.
  - 별도 연결을 끄면 원본은 사용자의 세션에서 읽는다: 결과 표와 `@export`는 쿼리 창의 세션, 탐색기의 테이블·테이블 복사와 저장된 작업(테이블·쿼리)은 연결의 기본 세션(그 세션을
    함께 쓰는 쿼리 창과 Data 탭도 같은 세션). 수동 커밋이면 읽기는 사용자의 트랜잭션 안에서 돈다. 읽기는 그 트랜잭션을 끝내지 않고, 실패하거나 취소된 세기·읽기만
    읽기 앞에 잡은 저장점까지 되돌린다([transactions.md](transactions.md) "데이터 전송 원본의 트랜잭션", 앱 변경 291).
  - 쿼리 결과의 새 연결은 결과가 나온 DB/스키마에서 시작한다(2026-12-26, 작업 741). 별도 연결을 끄면 창의 세션이 그곳에 있을 때만 읽고, 아니면 거절한다
    ([swing-sql-editor-plus.md](swing-sql-editor-plus.md) "결과가 나온 DB에서만 다시 읽기").
  - 요약 줄(2026-12-07, 앱 변경 296): "별도 연결"을 끄면 요약에 "원본은 별도 연결 없이 읽습니다"(`summary_extract_no_new_connection`)를 적는다.
    전에는 "연결의 기본 세션으로 읽습니다"였는데 결과 표의 내보내기와 `@export`에서 틀렸다. 원본 읽기(`DatabaseTransferProducer.transferData`)는
    원본이 `DBPContextProvider`면 그 문맥을, 아니면 `DBUtils.getDefaultContext`(주 문맥)를 쓴다:

    | 진입 | 원본 세션("별도 연결" 끔) |
    |---|---|
    | 결과 표 Export Data…(`DataExportWizard.openForQuery`) | 그 쿼리 창의 문맥(`SqlEditorPanel.createGridReceiver`가 결과 쿼리에 창의 `context`를 줌) |
    | `@export`(`openForExportCommand`) | 그 쿼리 창의 문맥(`SQLQueryExecuteJob`이 실행 작업의 문맥을 줌) |
    | 탐색기 테이블, 데이터베이스 복사(`openForObject`, `openForCopy`) | 연결의 주 문맥(테이블은 `DBPContextProvider`가 아님) |
    | 저장된 작업 편집(`openForTask`) | 연결의 주 문맥(쿼리 원본은 `DataSourceContextProvider`, 테이블 원본은 `DBUtils.getDefaultContext`) |

    쿼리 창의 문맥은 창마다 별도 연결이면 주 문맥과 다르고, 별도 연결 NEVER면 같다. 이 페이지는 어느 진입인지 모르고, 쿼리 원본이라는 것만으로는
    가를 수 없어(저장된 쿼리 작업도 쿼리 원본) 어느 세션인지 말하지 않는 한 문장으로 했다. 체크 상자 문구("열린 쿼리 창의 세션을 쓰지 않음")는 켰을 때의 설명이라
    그대로 둔다. 확인: 고치기 전·뒤 PostgreSQL 결과 표와 탐색기 테이블의 요약(한국어·영어). 고치기 전 실행 중 앱에서 결과 쿼리의 문맥은
    `SQLEditor <…>`(주 문맥 아님), 테이블은 `Main <…>`(주 문맥)이었다.
  - 동시에 읽는 테이블 수와 결과 표의 가져온 행·선택한 행·열 내보내기는 2026-12-15에 더했다(아래 "데이터 전송 남은 이식").
- **내보내기 출력(`DataExportWizard` 출력 단계, SWT `StreamConsumerPageOutput`):** 시각 형식(`${timestamp}`에 쓰임, `SimpleDateFormat`으로 검사해 잘못된
  형식이면 다음으로 가지 않음), 출력을 여러 파일로 나누기와 최대 파일 크기(바이트). 모델은 텍스트 형식만 나누므로(`StreamTransferConsumer.fetchRow`)
  이진 형식(XLSX)에서는 꺼진다. 나눈 파일 이름은 모델이 정한다(`_1`, `_2`…). 이미 있던 문자 집합·BOM·ZIP·폴더·파일 이름 패턴은 그대로다.
- **내보내기 형식 설정(SWT `ConfigureColumnsDialog`, `StreamConsumerPageSettings`의 형식 프로필):**
  - 열 고르기: "열 선택"에서 체크한 원본마다 열을 체크한다. 원본마다 `StreamMappingContainer`를 만들어 모든 열을 내보내기/건너뛰기로 정한다.
    모델은 매핑이 완전할 때(모든 열이 정해지고 하나 이상 내보냄)만 열을 거르므로 둘 중 하나로만 둔다. 모든 열을 고르면 매핑을 두지 않는다.
    쿼리 원본은 열을 알기 위해 쿼리를 한 행만 실행한다(모델 `DTUtils.getAttributes`, 바꾸지 않는 SELECT만 받으므로 안전). 테이블 복사는 열 매핑 단계의 `[skip]`을 쓴다.
  - 데이터 형식 프로필: 원본 연결의 형식(기본, 모델이 프로필을 바꾸지 않음), 전역 형식, 이름 붙인 프로필(`DBPDataFormatterRegistry.getCustomProfiles`).
    작업으로 저장하면 모델이 프로필 이름으로 다시 찾으므로(`StreamConsumerSettings.loadSettings`의 `getCustomProfile`) 이름 붙인 프로필만 다시 읽히고
    전역 형식은 원본 연결의 형식으로 돌아간다. Swing에는 이름 붙인 프로필을 만드는 화면이 없다(전역·연결 프로필만 옵션에서 고침).
- **테이블 복사 넣기 설정(SWT `DatabaseConsumerPageLoadSettings`):** 조건은 SWT와 같다.
  - 중복 키일 때: 대상 방언의 INSERT 변형(`getSupportedInsertReplaceMethodsDescriptors`: MariaDB·MySQL `REPLACE INTO`/`INSERT IGNORE`/`ON DUPLICATE KEY UPDATE`,
    PostgreSQL `ON CONFLICT DO NOTHING`/`ON CONFLICT DO UPDATE SET`, Oracle `IGNORE_ROW_ON_DUPKEY_INDEX` 힌트 등). 변형이 없는 대상(SQL Server)은 꺼지고 도구 설명에 이유.
    대량 로드를 켜면 꺼진다. 행을 말없이 빼는 변형은 아래 "INSERT 변형이 넣지 않은 행".
  - 고유 키를 어기는 행 건너뛰기: 행을 하나씩 삽입할 때만(일괄 처리는 한꺼번에 실패), 대량 로드가 아닐 때만. 어떤 오류가 고유 키 위반인지는
    아래 "고유 키를 어기는 행만 건너뛰기".
  - 여러 행 INSERT에 값을 직접 쓰기(매개 변수 없음): 여러 행 INSERT를 켜고 대상 드라이버가 문장 바인딩을 쓸 때만(SWT도 다른 드라이버에서는 숨김).
  - INSERT 문을 쿼리 관리자에 기록(`enableQmLogging`).
- **매핑 규칙(매핑 단계 "매핑 규칙", SWT `MappingRulesDialog`):** 새 테이블·열 이름의 대소문자(기본/대문자/소문자), 이름의 공백(그대로/밑줄/카멜 표기),
  새 열의 최대 형식 길이(32767은 제한 없음, 아래 "최대 형식 길이"). 옵션 > 데이터 전송과 연결 설정의 같은 페이지(`DataTransferOptionsPage`)가 쓰는 세 키다.
  모델은 대상 연결 저장소에 키가 있으면 그 값을, 없으면 데이터 전송 번들 저장소를 읽는다. 그래서 대상 연결에 세 키를 모두 쓰고(연결 설정에서 그 페이지를 켠 것과 같음),
  "모든 연결의 기본값으로도 쓰기"를 고르면 전역에도 쓴다. 전역에만 쓰면 연결이 자기 값을 가질 때 적용되지 않기 때문이다.
  저장한 뒤 대상 컨테이너를 바꿀 때처럼 매핑을 다시 만든다. 새 테이블 이름은 SWT처럼 원본 이름에서 다시 만든다. 지금 이름은 대상 방언으로 이미 따옴표를 친 이름
  (공백이 있는 원본은 `[Order Lines]`)이라 그대로 바꾸면 따옴표 안만 바뀌기 때문이다(첫 확인에서 `[order_lines]`로 나와 고침). 직접 입력한 새 이름도 바뀐다(대화상자에 적음).
- **열 값(열 탭 "열 값", 값 열, SWT `AttributeTransformerSettingsDialog`):** 모델이 등록한 변환기 — NULL로 설정, 상수, 식(JEXL, 원본 행의 열을 이름으로 씀, "식이 읽는 원본 행").
  변환기 이름은 `plugin.xml`에 영어로만 있어 알려진 id(`null`, `constant`, `expression`)는 이 번들의 문구를 쓴다. 요약에 열마다 한 줄.
- **행을 지우는 작업(브리프: 미리 보기에 보이고 먼저 묻기):**
  - 대상 DDL 탭: 비우기를 켜면 기존 테이블에 `-- 복사하기 전에 … 모든 행을 삭제합니다(TRUNCATE TABLE, 지원하지 않으면 DELETE).` 줄. 다시 만들기는 전부터 `DROP TABLE` + `CREATE TABLE`.
  - 요약: 비울 테이블과 삭제하고 다시 만들 테이블의 목록(전에는 "기존 대상 테이블의 행을 먼저 모두 삭제합니다." 한 줄).
  - Finish: 비울 테이블과 다시 만들 테이블을 한 번에 묻는다(삭제하고 복사 / 취소, 취소가 기본). 전에는 비우기만 Finish에서 묻고 다시 만들기는 고를 때만 물었다.
    고를 때의 확인은 그대로 두고 Finish에서도 묻는 것은, 그 뒤에 바뀐 매핑이나 작업에서 불러온 설정도 실행 전에 확인하기 위해서다.
- **비우기 뒤 멈춤(확인 중 찾음, 모델 `DatabaseTransferConsumer`):** PostgreSQL → SQL Server에서 기존 테이블 비우기와 새 테이블을 함께 복사하면 진행이
  "Complete metadata load"에서 멈췄다. SQL Server 세션을 보면 메타데이터 세션(`Chromite - Metadata`)이 넣기 세션(`Data transfer consumer`, 열린 트랜잭션 1)을
  `LCK_M_SCH_S`로 기다렸다. 원인: 비우기(`TRUNCATE`)는 넣기 트랜잭션 안에서 실행되어 테이블에 Sch-M 잠금을 커밋까지 쥐는데, 넣기(`JDBCTable.insertData` →
  `readRequiredMeta`)가 열을 메타데이터 문맥(다른 세션)으로 다시 읽는다. 열 캐시는 새 테이블을 만든 뒤 스키마를 새로 고치며 비워진다. 고친 것: 비우기 전에
  대상 테이블의 열을 읽어 둔다(그 세션은 아직 잠금이 없다). SWT에도 같은 코드라 같은 결함이 있었다.
  - 그때 취소하면 작업은 끝나지만 넣기 세션이 열린 트랜잭션(비우기)을 쥔 채 남았다. 시험에서는 그 세션을 서버에서 끊어 되돌렸다.
    원인과 수정은 아래 "취소·실패 때 넣기 트랜잭션"(2026-11-08).

## 대상 테이블을 만들다 취소하면 (2026-12-27, 작업 837)

대상 테이블은 여러 문장으로 만든다(CREATE TABLE, 설명, 기본 키). 그 사이에 취소하면 `DatabaseTransferUtils.executeDDL`은 멈춘 뒤 커밋하고 다 만든 것처럼 돌아갔다. 결과는 "취소됨"이었지만
기본 키가 없는 테이블이 남는다는 말이 없었고, 다음 복사는 그 테이블을 있는 테이블로 보고 행을 넣었다.

- 세션이 수동 커밋이고 DB가 DDL을 되돌릴 수 있으면 롤백하고 취소로 끝난다. 이 트랜잭션에는 대상을 만드는 문장만 있다(사용자의 트랜잭션은 그 전에 질문으로 끝냄).
- 그 밖에는 실행한 문장이 남는다. 결과 표와 오류 칸에 "대상 테이블의 일부를 만들거나 바꾼 뒤 취소했습니다."와 적용한 문장·적용하지 않은 문장을 보인다(`database_transfer_consumer_target_canceled`).
- 동적 메타데이터 DB의 `createTargetDynamicTable`은 모델의 저장을 쓰므로 취소하면 만들었다고 돌아가지 않고 취소로 끝난다.
- 오류로 멈출 때도 같다(2026-12-28, 작업 1128). 전에는 `CREATE TABLE` 다음의 키를 서버가 거절하면 오류가 문장 전체를 보일 뿐, 빈 테이블이 남았다는 말이 없었다.
  - 적용한 문장과 적용하지 않은 문장을 보인다(`database_transfer_consumer_target_failed`). 적용하지 않은 첫 문장이 오류가 난 문장이다.
  - 롤백할 수 있는 수동 커밋 세션에서는 롤백하고, 남은 것이 없으므로 전과 같은 오류를 보인다. 전에는 트랜잭션이 열린 채 남았다.
  - 한 전송은 첫 행을 넣기 전에 대상 테이블을 모두 만든다. 그래서 뒤의 테이블에서 멈추면 앞의 테이블도 빈 채로 남는다. 오류의 첫 줄이 그 이름을 모두 적는다
    (`data_transfer_task_handler_empty_tables_left`). 취소도 같다. 저장된 작업은 이 글이 실행 기록에 남는다.
  - 앱은 남은 테이블을 지우지 않는다.

## 취소·실패 때 넣기 트랜잭션 (2026-11-08, 후속 36)

사용자 규칙 "트랜잭션 안전": 데이터 전송이 커밋하지 않은 트랜잭션을 숨긴 채 남기거나, 묻지도 알리지도 않고 끝내면 안 된다.

- **근본 원인(모델 `DBDDataReceiver.startFetchWorkflow`):** 수신기의 `close()`는 문장을 닫을 때 부르도록 `fetchStart`가 **성공한 뒤에** 문장에 걸렸다.
  그래서 `fetchStart` 안에서 실패하면 `close()`가 불리지 않았다. 인터페이스 Javadoc은 "`fetchStart`가 불리지 않았어도 `close`는 불린다"고 약속한다.
  넣기 소비자(`DatabaseTransferConsumer`)는 `fetchStart`에서 넣기 연결(새 연결)을 열고 자동 커밋을 끄고 비우기(TRUNCATE)를 한다.
  그 뒤에 실패하거나 취소되면(예: 비우기가 다른 세션의 잠금을 기다리는 중 취소, 예전의 메타데이터 읽기 멈춤 중 취소) 닫기가 불리지 않아
  넣기 연결이 커밋하지 않은 트랜잭션째 열린 채 남았다. 고친 것: `fetchStart`가 실패하면 `close()`를 부르고(그 오류는 원래 오류에 덧붙임) 원래 오류를 다시 던진다.
  같은 원인의 다른 경우: `startFetchWorkflow`를 쓰는 모든 수신기(쿼리 결과 표, 실행 계획, 생성 키, CSV 가져오기, 스트림 내보내기). 다른 수신기의
  `close()`는 비어 있거나(`SQLScriptDataReceiver`, `RowDataReceiver` 등) `fetchStart` 전 상태를 견딘다(`ResultSetGridReceiver`는 묶음이 없으면 아무것도 하지 않음).
- **조용한 롤백을 알림으로(`DatabaseTransferConsumer.closeExporter`):** 닫을 때 수동 커밋이면 롤백하는 것은 그대로다(넣기 트랜잭션의 커밋하지 않은 부분은 실패로 본다).
  이제 커밋하지 않은 것(비우기, 마지막 커밋 뒤의 행 수)을 세어 두었다가, 있으면 롤백한 뒤 경고 알림을 띄운다:
  "데이터 넣기 롤백 — chr_followups4.dbo.big(FU4-MS)에 넣기가 마지막 변경을 커밋하기 전에 끝나 그 변경을 롤백했습니다: 테이블 비우기(TRUNCATE를 바로 커밋하는 DB에서는
  비운 상태로 남음), 커밋하지 않은 행 400000개. 그 전에 커밋한 행은 테이블에 남아 있습니다." 롤백이 실패하면 오류 대화상자로 알린다(테이블과 도구 > 열린 트랜잭션을 확인하라고).
  커밋했거나(`insertBatch`의 커밋, 대량 로드의 `finishBulkLoad`) 롤백을 알린 뒤에는 센 값을 지운다. 묻지 않고 롤백하는 이유: 이 트랜잭션은 사용자 세션이 아니라 전송이 연 것이고,
  취소·실패한 넣기의 커밋하지 않은 부분을 커밋하면 비운 테이블이 그대로 커밋된다. 대신 숨기지 않고 무엇을 되돌렸는지 알린다(브리프의 "묻거나 분명히 알린다").
  MySQL·MariaDB·Oracle처럼 TRUNCATE를 바로 커밋하는 DB에서는 비우기가 되돌려지지 않으므로 문구에 그렇게 적었다.
- **새 연결을 쓰지 않을 때(`DatabaseTransferConsumer.endOpenTransaction`):** "대상에 별도 연결 사용"을 끄면 넣기가 연결의 기본 세션(쿼리 창이 함께 쓸 수 있음)에서 돈다.
  넣기는 그 세션의 커밋 방식을 바꾸고 커밋·롤백하므로, 사용자가 그 세션에 열어 둔 트랜잭션까지 커밋하거나 롤백했다. 이제 그 세션에 열린 트랜잭션이 있으면
  (`QMUtils.isTransactionActive` 또는 `QMTransactionState.isOpen`, 열린 트랜잭션 목록과 같은 기준) 넣기 전에 커밋 / 롤백 / 취소(기본 취소)를 묻는다.
  취소는 그 테이블을 넣지 않고 "Data load into … not started: the session of connection … has a transaction that is not committed" 오류로 끝낸다.
  문구는 SQL 스크립트 작업의 질문(`sql_script_task_txn_*`)의 제목·단추를 같이 쓴다.
- **새 테이블을 만드는 DDL(2026-12-07, 앱 변경 301):** 대상 테이블을 만드는 DDL은 넣기보다 먼저(`DTTaskHandlerTransfer.initializePipes` → `startTransfer`
  → `createTargetDatabaseObjects`) 메타데이터 세션에서 돌고, `DatabaseTransferUtils.executeDDL`이 끝에서 그 세션을 커밋한다.
  단일 연결(또는 내장 드라이버)에서는 메타데이터 세션이 곧 기본 세션이라, 사용자가 열어 둔 트랜잭션이 묻지 않고 커밋됐다(위 질문보다 먼저라 질문도 나오지 않음).
  이제 메타데이터 세션이 기본 세션이고 열린 트랜잭션이 있으면: "대상에 별도 연결 사용"이 켜져 있으면 DDL을 그 DDL만의 새 연결에서 실행하고 닫는다(묻지 않음,
  사용자 트랜잭션 그대로). 꺼져 있으면 위의 같은 질문을 DDL 전에 묻는다(취소면 테이블을 만들지 않음, 넣기 때 다시 묻지 않음).
  저장한 작업도 같은 경로다. 예약 실행처럼 물을 수 없으면 "A scheduled run can't ask…"로 실패하고 아무것도 커밋하지 않는다.
  [transactions.md](transactions.md) "데이터 전송 대상 DDL의 트랜잭션".
- 문구: `DTMessages`의 `database_transfer_consumer_txn_before`, `_rolled_back_title`, `_rolled_back`, `_rolled_back_truncate`, `_rolled_back_rows`, `_rollback_failed`(영어, 한국어).

### 확인 (2026-11-08, `chromite/followups-4`)

이 브랜치 빌드의 Swing 제품 한 벌을 개인 데이터 폴더(`CHROMITE_DATA`)·작업 공간으로 실행하고, 같은 프로세스에 붙인 시험 코드가 Swing 부품을 직접 눌렀다(화면 입력 없음).
공용 Docker DB에 만든 `chr_followups4`(PostgreSQL `public.big` 400,000행·`customers` 1,000행, SQL Server `dbo.big` 기존 1,000행·`customers` 기존 2행)를 썼고 끝나고 지웠다.

| 경우 | 결과 |
|---|---|
| 비우기 + 커밋 간격 1,000,000 + 넣는 중 취소(PostgreSQL `big` → SQL Server `big`) | 일괄 실행이 취소되어 모델의 중지/다시 시도/건너뛰기 질문 → 중지 → 경고 알림 "…롤백했습니다: 테이블 비우기(…), 커밋하지 않은 행 400000개…". `dbo.big` 1,000행(비우기 되돌림), "Data transfer consumer" 세션 없음 |
| 다른 세션이 `dbo.big`에 잠금(`TABLOCK, HOLDLOCK`)을 쥔 채 비우기가 기다리는 중 취소 | 비우기 문장이 취소되어 `fetchStart`가 실패(`DBDDataReceiver.java:80` 경로, `.log`의 스택), 이어서 넣기 문맥이 닫힘("Execution context closed (FU4-MS, 9)"). `sys.dm_exec_sessions`에 넣기 세션 없음, 1,000행 그대로. 되돌릴 것이 없어 알림 없음. 진행 표 "취소됨" |
| 별도 연결 끔 + 주 세션(수동 커밋)에 `INSERT`(6001)를 열어 둠 | "커밋하지 않은 트랜잭션" 질문(커밋 / 롤백 / 취소, 기본 취소) → 취소: 표에 "Data load into … not started …", 주 세션의 열린 트랜잭션 1개 그대로(6001 남음) |
| 같은 설정, 롤백 | 6001 롤백 뒤 넣기 실행, `customers` 1,000행(`이름 + ' (en)'`), 주 세션 열린 트랜잭션 0 |

- 브리프의 SQL Server "한 행씩 + 고유 키 위반 건너뛰기 + 식"에서 한 번 본 "The value is not set for the parameter number 2"는 같은 설정으로 두 번(별도 연결 끔·켬) 더 실행해
  모두 성공(1,000행)해 다시 만들지 못했다. 코드로 본 것: 행마다 문장을 새로 준비하고(`ExecuteBatchImpl.processBatch`, 한 행씩이면 값 목록이 1개), 준비(`ExecuteInsertBatchImpl.prepareQueryForStatement`)와
  바인딩(`bindStatement`)이 같은 NULL 판단(`DBUtils.isNullValue`)을 쓰며, SQL Server 문자열 처리기는 값이 있으면 늘 `setString`을 부른다. 매개변수 2(=`name`, 식 열)를
  건너뛸 경로는 `bindStatement`가 진행 모니터의 취소를 보고 멈추는 것뿐이다. 원인을 확정하지 못해 고치지 않았다(아래 "남긴 것").
- 같은 확인에서 본 것(범위 밖, 고치지 않음): 넣는 중 취소하면 모델이 취소된 일괄 실행을 오류로 보고 중지/다시 시도/건너뛰기를 묻는다(`DatabaseTransferConsumer.insertBatch`의 catch가 취소를 구별하지 않음).
  한 행씩 넣기에서 다시 시도·복구는 빈 값 목록을 다시 실행한다(`ExecuteBatchImpl.processBatch`가 실패해도 값 목록을 비움) — 실패한 행이 조용히 빠질 수 있다.
  (둘 다 2026-11-08 아래 "한 행씩 넣기의 다시 시도와 복구", "넣는 중 취소"에서 고침)
- 회귀 테스트는 실행하지 않았다(CLAUDE.md 7번). 영향받을 수 있는 기능: `startFetchWorkflow`를 쓰는 모든 읽기(쿼리 결과 표, 실행 계획, 생성 키, CSV 가져오기,
  내보내기)의 `fetchStart` 실패 경로, 모든 데이터베이스 넣기(테이블 복사·가져오기·데이터 전송 작업)의 닫기.

## 한 행씩 넣기의 다시 시도와 복구 (2026-11-08, 후속 29 b)

- **근본 원인(모델 `ExecuteBatchImpl.processBatch`):** 실행이 실패하면 `finally`가 JDBC 일괄 처리를 쓰지 않을 때(`!useBatch`) 값 목록을 비웠다.
  한 행씩 넣기(일괄 처리 끔)는 행마다 값 1개로 실행하므로, 그 행이 실패하면 목록이 비고 ① 오류 질문의 **다시 시도**가 빈 목록을 실행해 "성공"하고
  ② 자동 복구(`DBExecUtils.tryExecuteRecover`, 연결이 끊기면 세션을 다시 열고 다시 실행)도 빈 목록을 다시 실행했다. 실패한 행은 알림 없이 빠졌다.
  같은 원인의 다른 경우: 일괄 처리를 쓰지 않는 다른 넣기(드라이버가 일괄 갱신을 지원하지 않음, 값 바인딩 건너뛰기, 커밋 지점의 행이 1개)는 값 목록에 여러 행이
  있어 실패한 행과 **그 뒤의 행**까지 빠졌다. 일괄 처리를 쓸 때는 반대로 목록을 남겨, 중간에 비운(flush) 묶음이 다시 시도 때 또 들어가고,
  건너뛰기가 실패한 묶음을 다음 커밋 지점에 다시 실행했다.
- **고친 것:**
  - `ExecuteBatchImpl`: 실패해도 행을 버리지 않는다. 이미 실행한 앞 행 수(`appliedRows`)와 실패한 행의 범위(실패한 행, 또는 실패한 JDBC 일괄 묶음)를 기억해
    다음 실행은 실패한 행부터 한다. 다 실행하면 전처럼 목록을 비운다.
  - `DBSDataManipulator.ExecuteBatch`(인터페이스 기본 메서드 2개): `skipFailedRows()`는 실패한 행과 그 전에 실행한 행을 목록에서 빼고 아직 실행하지 않은 행은 남긴다
    (건너뛰기). `restoreAppliedRows()`는 롤백된 뒤 앞 행부터 다시 실행하게 한다.
  - `DatabaseTransferConsumer.insertBatch`: 건너뛰기·모두 건너뛰기·중복 키 건너뛰기에서 `skipFailedRows()`. 다시 시도는 그대로 다시 실행(이제 실패한 행부터).
    자동 복구가 다시 실행할 때(두 번째 시도부터) 넣기 세션이 수동 커밋이었으면 `restoreAppliedRows()`: 복구가 세션을 롤백하거나 다시 열어 그 실행이 넣은 행도 사라졌기 때문이다.
    자동 커밋이면 앞 행은 이미 커밋돼 있으므로 실패한 행부터 한다.
- **복구가 행을 지킬 수 없을 때:** 시도 전에 이미 커밋하지 않은 행이 있으면 복구는 하지 않고 멈춘다(`TransactionRecoveryGuard`, 사용자 규칙 "트랜잭션 안전").
  그러면 원래 오류가 중지/다시 시도/건너뛰기 질문으로 오고, 끊긴 격리 세션만 다시 연 경우 잃은 문장 수를 알림으로 보인다
  ("세션이 끊겨 다시 열었습니다 … 커밋하지 않은 문장 N개"), 중지하면 #204의 롤백 알림이 무엇을 되돌렸는지 알린다. 조용히 빠지는 행은 없다.

## 넣는 중 취소 (2026-11-08, 후속 29 c)

- **원인(모델 `DatabaseTransferConsumer.insertBatch`):** 사용자가 취소하면 진행 모니터가 실행 중인 문장을 취소하고(SQL Server "쿼리가 취소되었습니다", HY008),
  그 오류가 넣기 실패와 같은 catch로 가 중지/다시 시도/건너뛰기를 물었다.
- **고친 것:** catch에서 넣기 세션의 모니터가 취소됐으면 묻지 않고(디버그 기록만) 넣기를 끝낸다. 읽기 쪽도 같은 모니터의 취소를 보고 멈추고,
  `fetchEnd`는 취소면 넣지 않으며, 닫을 때 넣기 트랜잭션을 롤백하고 #204의 경고 알림("데이터 넣기 롤백 …")을 그대로 보인다. 진행 표는 "취소됨".

### 취소한 전송의 오류 (2026-12-27, 작업 883)

취소를 누른 뒤의 오류는 무엇이든 취소로 보아, 그 사이 연결이 끊기거나 커밋의 답이 오지 않아도 "취소됨"뿐이었다. 이제 작업과 같은 규칙이다([swing-database-tasks.md](swing-database-tasks.md)
"실행을 취소했을 때의 결과", `DBExecUtils.isCanceledByUser`).

- 삽입(`DatabaseTransferConsumer.insertBatch`)과 전송 작업(`DataTransferJob`)은 그 취소인 오류만 취소로 끝낸다. 다른 오류는 묻지 않고 그 오류로 끝난다.
- 마법사는 오류 없이 끝난 전송을 성공으로 보인다. 전에는 다 넣은 뒤에 온 취소도 "취소됨"이었다.

### 자동 커밋 넣기의 취소 (2026-12-27, 작업 908)

- 문제: "트랜잭션 사용"을 끈 넣기는 문장마다 커밋된다. 넣는 중에 취소하면 "취소됨"뿐이고, 마지막 문장의 행이 테이블에 있는지는 알리지 않았다. SQL Server의 드라이버는 서버가 끝낸 문장에도
  취소 오류를 낸다([transactions.md](transactions.md) "드라이버가 만든 취소").
- 연결이 끊긴 넣기와 같은 글을 알림으로 보인다(제목 "데이터 넣기 취소됨", 알림은 작업 기록에도 남는다): 확실히 쓴 행 수, 결과를 모르는 원본 행의 범위(`DatabaseTransferConsumer.describeInDoubt`).
  전송은 그대로 취소로 끝난다. 트랜잭션으로 넣었으면 롤백하고 전처럼 "데이터 넣기 롤백"을 알린다.
- 결과를 모르는 행의 규칙도 고쳤다. 전에는 끊긴 연결이 아니면 한 행짜리 문장의 행은 쓰이지 않은 것으로 보았다. 드라이버가 스스로 만든 오류(취소, 시간 초과)에는 서버의 답이 없으므로 그 행도
  결과를 모른다(`DBExecUtils.isStatementAnswerLost`). 그래서 SQL Server의 시간 초과(`queryTimeout`)도 다시 시도를 묻지 않고 멈춘다. 다시 시도하면 같은 행이 두 번 들어갈 수 있었다.
- 서버가 스스로 멈춘 한 행짜리 문장(MariaDB 등)은 쓰이지 않은 것이 확실하므로 알리지 않는다.

### 확인 (2026-11-08, `chromite/followups-5`)

이 브랜치 빌드의 Swing 제품 한 벌(개인 데이터 폴더·작업 공간, 한국어)에 붙인 시험 코드가 마법사 부품을 직접 눌렀다(화면 입력 없음). 공용 Docker DB의
`chr_followups5`(PostgreSQL `src20` 20행·`mid` 20,000행·`big` 400,000행, SQL Server `src20`·`mid`·`big`), 끝나고 지웠다.

| 경우 | 결과 |
|---|---|
| 한 행씩, 트랜잭션 끔, `src20`(1–20) → SQL Server `src20`(이미 id 10). 10번 행 기본 키 위반 → 다른 세션에서 id 10 삭제 → **다시 시도** | 20행, `10 source 10`(실패한 행이 들어감). 고치기 전에는 빈 목록이 실행되어 10번이 빠졌다 |
| 같은 설정, 트랜잭션 켬, 삭제를 하지 않고 다시 시도 | 같은 기본 키 위반으로 다시 질문(실패한 행을 다시 실행함). 중지 → 롤백 알림 "커밋하지 않은 행 10개", 표는 원래 1행 |
| 같은 설정, **건너뛰기** | 20행, `10 pre-existing`(그 행만 빠지고 11–20은 들어감) |
| 한 행씩, 트랜잭션 끔, `mid` 20,000행 → SQL Server `mid`, 2,395행째에 넣기 세션을 서버에서 `KILL` | 복구가 넣기 세션만 다시 열고("Session FU5-MS::Data transfer consumer was lost and reopened alone; uncommitted statements lost: 0") 이어서 넣음. 20,000행, 서로 다른 id 20,000개, 1–20,000 |
| `big` 400,000행 → SQL Server `big`(1,000행), 커밋 1,000,000행마다, 넣는 중(159,619행) **취소** | 질문 없음(기록 "Insert canceled: … 쿼리가 취소되었습니다"), 진행 표 "취소됨", 경고 알림 "데이터 넣기 롤백 … 커밋하지 않은 행 400000개 …", 표 1,000행, 넣기 세션 없음 |

- 일괄 처리(JDBC batch) 넣기의 복구는 시험에서 세션을 끊기 전에 넣기가 끝나 확인하지 못했다(코드는 위 "고친 것"). 2026-11-09에 느린 대상으로 확인했다
  (아래 "오류가 트랜잭션을 끝내는 DB의 건너뛰기"의 확인).
- 회귀 테스트는 실행하지 않았다(CLAUDE.md 7번). 영향받을 수 있는 기능: `ExecuteBatchImpl`을 쓰는 모든 넣기·고치기·지우기(결과 표 저장, 데이터 전송, 가져오기)의
  실패 뒤 동작(실패한 일괄 실행의 행을 다시 시도할 수 있게 남김), 데이터 전송의 취소.

## 오류가 트랜잭션을 끝내는 DB의 건너뛰기 (2026-11-09, 후속 30 a·c)

- **근본 원인(모델 `DatabaseTransferConsumer.insertBatch`):** 건너뛰기·모두 건너뛰기·중복 키 건너뛰기는 "실패한 문장은 자기만 되돌린다"고 보고
  실패한 행만 버린 뒤 이어서 넣고 커밋했다. 수동 커밋(트랜잭션 사용, 기본) 넣기에서 오류가 트랜잭션 전체를 끝내는 DB는 그렇지 않다.
  - PostgreSQL(같은 계열 포함): 오류 뒤 트랜잭션이 중단되어(25P02) 뒤 문장이 모두 실패하고, 커밋 지점의 `COMMIT`은 오류 없이 롤백이 된다(PgJDBC 기본).
    그 커밋 구간에서 앞서 넣은 행(한 행씩 넣기는 앞 행 전부, 일괄 처리는 앞서 실행한 JDBC 묶음)이 진행 표의 "성공" 아래 조용히 사라졌다.
  - SQL Server: 트리거 안의 오류(트리거에서는 `XACT_ABORT`가 켜짐), `XACT_ABORT ON`, 교착 상태 희생자는 트랜잭션 전체를 롤백한다. 드라이버는 다음
    문장에서 새 암시적 트랜잭션을 열어 뒤 행만 커밋했다. MySQL·MariaDB의 교착 상태, DB2의 -911도 같은 모양이다.
  - 같은 원인의 다른 경로: 일괄 처리에서 실패한 묶음 뒤에 남은 행은 다음 커밋 지점까지 미뤘는데, 그 실행이 마지막(읽기를 닫을 때)이면
    `executeBatch.close()`로 그냥 버려졌다(NULL인 열이 바뀌어 묶음이 여럿일 때).
  - 중지를 골라도 읽기를 닫을 때의 마지막 넣기(`fetchEnd` → `insertBatch(true)`)가 멈춘 행을 다시 실행해 같은 질문을 또 했고, 성공하면 커밋했다.
- **고친 것(`DatabaseTransferConsumer`):**
  - 수동 커밋 넣기는 실행마다 저장점을 둔다(`setInsertSavepoint`, 성공하면 해제). 새 연결 없는 넣기는 그동안 연결을 쥔다(`holdInsert`, [transactions.md](transactions.md) "앱의 저장점과 그 사이의 문장"). 실패하면 묻기 전에 그 저장점으로 되돌리고
    (`keepLoadTransaction`), 그 실행이 이미 넣은 행은 다시 넣는다(`ExecuteBatch.restoreAppliedRows`). 그래서 트랜잭션은 실행 전 상태 그대로이고,
    건너뛰기는 실패한 행만, 다시 시도는 PostgreSQL에서도 통한다(전에는 중단된 트랜잭션이라 다시 실패할 뿐이었다).
  - 저장점은 실제로 만들어 보고 정한다. JDBC 데이터 소스의 `supportsSavepoints()`는 업스트림부터 늘 거짓이고 건드리지 않았다(결과 표 저장과 전송 원본 읽기도
    저장점을 직접 만들어 본다. 열 값 목록 읽기(`SQLQueryColumnValues`)도 그 값을 묻지 않고, 트랜잭션이 잃을 것을 쥐었을 때만 저장점을 만들어 보며,
    쥐지 않았으면 저장점 없이 읽고 실패하면 트랜잭션 전체를 롤백한다). 드라이버가 저장점을 못 만들면(연결이 끊긴 경우는 빼고) 그 넣기에서는 다시 시도하지 않고,
    해제를 못 하면(SQL Server, Oracle 드라이버) 저장점은 커밋까지 남는다.
  - 저장점으로 되돌리기 전에 DB에 트랜잭션이 아직 있는지 묻는다(`DBCTransactionProbe`). SQL Server 드라이버는 트랜잭션이 없으면 저장점 롤백을
    건너뛰어(`IF @@TRANCOUNT > 0`) 성공한 것처럼 보이기 때문이다. 트랜잭션이 없거나 되돌리기가 실패하면 트랜잭션이 끝난 것이다.
    - 잃을 것이 있는 트랜잭션은 이 넣기가 행을 보냈거나 테이블을 비운 트랜잭션뿐이다(`executedUncommitted`, `truncateUncommitted`). MySQL과 MariaDB는 첫 문장이 트랜잭션을 열고, 앱이 거절한 행은 문장을 보내지 않는다.
      그래서 파일이나 커밋 구간의 처음에서 거절한 행을 건너뛸 때는 트랜잭션이 없어도 끝난 것이 아니다(작업 1123).
    - `TRUNCATE`는 MySQL, MariaDB, Oracle에서 스스로 커밋한다. 비운 뒤에 트랜잭션이 없으면 되돌릴 비우기가 아니다.
    - 그 트랜잭션에 이번 실행의 행만 있었으면(아직 값 목록에 있음) 롤백하고 다시 넣는다(연결이 끊겨 롤백하지 못해도 서버가 이미 끝냈다).
    - 앞 실행의 행이나 테이블 비우기가 있었으면 그것은 잃었으므로 묻지 않고 넣기를 멈춘다. 진행 표 오류에 원본 행 범위를 적고
      ("The database ended the load transaction of … (source rows 1-10) are not in the table. The load stopped."), 닫을 때의 롤백 알림도
      범위를 보인다("커밋하지 않은 행 10개(원본 1-10번째 행)", 모든 넣기 롤백 알림에 공통).
  - 트랜잭션이 없는 테이블(MyISAM, Aria, MEMORY, `DBSDataManipulator.canRollBackRows`)은 "트랜잭션 사용"을 끈 것처럼 자동 커밋으로 넣는다(작업 1123). 행이 저장점으로 되돌려지지 않는데 되돌린 것으로 보고
    다시 넣어, 묶음의 첫 실행이 실패하면 앞의 행이 두 번 들어갔다. MyISAM 테이블의 뷰는 그런지 알 수 없어 전과 같다.
  - 저장점이 없는 DB(만들기 실패)에서 오류가 "중단된 트랜잭션"(`ErrorType.TRANSACTION_ABORTED`)이면 위와 같이 처리하고, 아니면 전처럼 실패한
    문장만 되돌려졌다고 본다.
  - 건너뛴 뒤 남은 행은 곧바로 다시 실행한다(다시 시도와 같은 반복). 넣기가 멈추면(중지, 위의 멈춤, 헤드리스 오류) `fetchEnd`는 더 넣지 않는다.
- **비용:** 수동 커밋 넣기의 실행마다 저장점 문장이 1~2개 더 나간다. 일괄 처리(기본)는 커밋 구간마다 한 번이라 무시할 만하고, 한 행씩 넣기는 행마다다.
  PostgreSQL에서는 한 트랜잭션에 쓰기 하위 트랜잭션이 64개를 넘으면 다른 세션의 스냅샷 계산이 느려질 수 있다(커밋 간격만큼 쌓임). PgJDBC의
  `autosave=always`와 같은 비용이며, 건너뛰기가 행을 조용히 잃는 것보다 낫다고 보았다.
- **처음 행을 거절할 때의 건너뛰기 (2026-12-28, 작업 1123):** "모두 건너뛰기"를 고른 CSV 가져오기에 들어간 행. 파일 가: 1, 2번 행의 수가 열에 맞지 않고 3, 4번은 맞음. 나: 여덟 행을 두 행마다 커밋하고, 3, 4번 행의 수가 맞지 않고 7번 행이 고유 키를 어김. 다: 네 행 가운데 3번 행이 고유 키를 어김.

| 대상 | 파일과 방법 | 전 | 지금 |
|---|---|---|---|
| InnoDB(MySQL, MariaDB) | 가, 한 행씩 | 멈춤. 넣은 행 없음 | 3, 4 |
| | 나, 한 행씩 | 1, 2를 넣고 멈춤 | 1, 2, 5, 6, 8 |
| | 가, 테이블을 먼저 비움(한 행씩, 묶음) | 멈춤. 빈 테이블 | 3, 4 |
| MyISAM(MySQL, MariaDB) | 가, 나 | InnoDB와 같음 | InnoDB와 같음 |
| | 다, 한 행씩 | MariaDB는 1, 2를 넣고 "테이블에 없다"며 멈춤. MySQL은 1, 2, 4 | 1, 2, 4 |
| | 다, 묶음 | 1, 1, 2, 2, 4 | 1, 2, 4 |
| | 서버가 여러 행을 담은 문장 하나를 거절, 묶음 | 앞의 행이 두 번 들어갈 수 있음 | 모르는 행을 말하고 멈춤(자동 커밋 넣기의 규칙) |
| SQL Server, PostgreSQL, 트리거가 되돌리는 SQL Server 테이블 | 가, 나, 다 등 35가지 | | 같음 |

- **아직 못 막는 것:** 저장점을 못 만들고 오류를 "중단된 트랜잭션"으로 알리지도 않는 DB에서 오류가 트랜잭션을 끝내는 경우(예: Teradata 세션 모드).
  다음 문장이 실패하거나 커밋이 실패하면 넣기가 멈추고 롤백 알림이 범위를 알리지만, 오류 없이 롤백되는 커밋이면 알 수 없다.

### 확인 (2026-11-09, `chromite/followups-6`)

이 브랜치 빌드의 Swing 제품 한 벌(개인 데이터 폴더·작업 공간·구성 폴더, 한국어)에 붙인 시험 코드가 마법사 부품을 직접 눌렀다(화면 입력 없음). 공용 Docker DB의
`chr_followups6`(PostgreSQL `public.src20`·`srcnull`(6–10번 `v`가 NULL)·`mid` 20,000행과 대상 스키마 `tgt`, SQL Server, MariaDB), 끝나고 지웠다.
"고치기 전"은 같은 `origin/devel`(918eec24f4)을 고치지 않고 빌드한 것이다.

| 경우 | 고치기 전 | 고친 뒤 |
|---|---|---|
| PostgreSQL → PostgreSQL, 한 행씩, 트랜잭션 켬(10,000행마다 커밋), 대상에 id 10이 있음, **모두 건너뛰기** | 진행 표 "성공 rows=20", 테이블은 `10 pre-existing` 1행(19행 조용히 잃음, 로그에 25P02 10번) | 20행, `9 source 9`, `10 pre-existing`, `11 source 11` |
| 같은 원본 `srcnull`, 기본 설정(일괄 처리), id 8이 있음(둘째 묶음 6–10 실패), **건너뛰기** | "성공", 테이블 1행(앞 묶음 1–5와 뒤 묶음 11–20 잃음) | 16행: 1–5, `8 pre-existing`, 11–20(실패한 묶음 6–10만 빠짐, 질문이 "일괄 삽입" 오류라고 알림) |
| 같은 설정, 질문 중 다른 세션에서 id 10을 지우고 **다시 시도** | (중단된 트랜잭션이라 다시 실패) | 20행, `10 source 10` |
| PostgreSQL → SQL Server, 한 행씩, 트랜잭션 켬, 트리거가 id 10을 `THROW`(트랜잭션 롤백), **모두 건너뛰기** | "성공", 테이블 11–20 10행(1–9 조용히 잃음) | 질문 없이 멈춤: 진행 표 오류 "…(source rows 1-10) are not in the table. The load stopped…", 경고 알림 "…커밋하지 않은 행 10개(원본 1-10번째 행)…", 테이블 0행, 넣기 세션 없음 |
| PostgreSQL → MariaDB(문장만 되돌리는 DB), 한 행씩, 트랜잭션 켬, id 10 있음, 모두 건너뛰기 | — | 20행, `10 pre-existing`(전과 같은 결과) |

일괄 처리 넣기의 복구(후속 30 c). 대상 테이블에 행마다 약 4 ms 걸리는 트리거를 달아 10,000행 JDBC 묶음이 40초쯤 걸리게 하고, 묶음 도중 넣기 세션을 끊었다.

| 경우 | 결과 |
|---|---|
| PostgreSQL `public.mid` → `tgt.mid`, 기본 설정(트랜잭션 켬), 3,031번째 행 실행 중 `pg_terminate_backend` | 자동 복구가 넣기 세션만 다시 열고("Session FU6-PG::Data transfer consumer was lost and reopened alone; uncommitted statements lost: 0") 묶음을 처음부터 다시 넣음. 20,000행, 서로 다른 id 20,000개 |
| 같은 설정, **트랜잭션 끔**(자동 커밋), 3,016번째 행 실행 중 끊음 | 서버에는 이미 1–2,805가 커밋되어 있었고(PgJDBC가 묶음을 여러 번에 나눠 보냄) 복구가 묶음을 처음부터 다시 넣어 "duplicate key … (id)=(1)" 질문. 기본 키가 없으면 2,805행이 조용히 두 번 들어간다(아래 "남긴 것") |
| PostgreSQL → SQL Server `dbo.mid`, 기본 설정, `KILL` | 드라이버의 첫 오류가 596 "session is in the kill state"(SQLState S0001)라 연결 끊김으로 분류되지 않아 자동 복구가 없음 → 질문. 다시 시도는 08S01(연결 닫힘)이지만, 같은 읽기에서 한 번 실패한 복구는 그 읽기가 끝날 때까지 꺼져 있어(`DBExecUtils` 복구 상태의 `recoveryFailed`) 다시 연결하지 않고 같은 질문. 중지 → 알림 "커밋하지 않은 행 10000개(원본 1-10000번째 행)", 테이블 0행. 행을 조용히 잃지는 않음 |

- 회귀 테스트는 실행하지 않았다(CLAUDE.md 7번). 영향받을 수 있는 기능: 데이터베이스로 넣는 모든 경로(테이블 복사·가져오기·데이터 전송 작업)의 수동 커밋 넣기(저장점
  문장 추가), 오류 뒤 건너뛰기·다시 시도·중지, 넣기 롤백 알림 문구.

## 연결이 끊긴 넣기 (2026-11-12, 앱 변경 #75)

사용자 결정(2026-11-12, 추천안 "멈추고 알린다"를 고름): **결과를 모르는 문장은 Chromite가 스스로 다시 보내지 않는다.** 그 테이블의 넣기는 멈추고, 확실히 쓴
행 수와 결과를 모르는 원본 행 범위를 알리며, 다시 전송하기 전에 대상을 확인하라고 한다.

- **근본 원인:** "결과를 모름"과 "트랜잭션이 지켜 주지 않음"이 겹치는 곳에서 복구·다시 시도가 같은 행을 다시 보냈다. 한 모드의 문제가 아니라 세 곳에 있었다.
  1. `DatabaseTransferConsumer.insertBatch`가 자동 커밋(트랜잭션 끔) 넣기도 `DBExecUtils.tryExecuteRecover`로 감쌌다. 연결이 묶음 도중 끊기면 묶음의 앞 일부는
     이미 커밋돼 있는데(PgJDBC는 묶음을 나눠 보내고 SQL Server는 행마다 커밋), 복구가 다시 연결해 묶음을 처음부터 다시 넣었다. `ExecuteBatchImpl`은 실패를 묶음
     단위로만 알고 끊긴 연결은 행별 결과를 주지 않는다. 다시 시도도 같은 묶음을 다시 보냈다. 끊김이 아닌 오류라도 여러 행을 싣는 문장(JDBC 일괄 처리, 여러 행
     INSERT)이 실패하면 일부 행이 커밋돼 있을 수 있어 다시 시도가 같은 일을 했다. 여러 행 INSERT(`ExecuteBatchWithMultipleInsert`)는 실패한 범위를 아예 기록하지
     않아 다시 시도·복구가 이미 실행한 문장까지 처음부터 다시 실행했고, 건너뛰기는 아무 행도 빼지 못했다.
  2. 같은 함수가 수동 커밋 넣기에서는 트랜잭션에 앞 실행의 행(한 행씩 넣기)이나 비우기가 있어도 끊긴 세션을 다시 열고(`TransactionRecoveryGuard.reopenLostSession`)
     지금 실행만 다시 넣었다. 서버가 버린 앞 행이 알림("커밋하지 않은 문장 N개를 잃음")만 남기고 빠진 채 "성공"으로 끝났다.
  3. 원본 읽기(`DatabaseTransferProducer.transferData`) 전체가 `tryExecuteRecover` 안에 있어, 원본 연결이 읽는 중에 끊기면 다시 연결해 **처음 행부터** 다시 읽고
     같은 소비자에 다시 넘겼다. 이미 넣은 행이 모두 두 번 들어갔다.
- **규칙과 지키는 곳:**
  - 자동 커밋(또는 트랜잭션이 없는 DB) 넣기는 자동 복구를 하지 않는다. 실행이 실패하면 `DatabaseTransferConsumer.stopWhenOutcomeUnknown`이 결과를 모르는 행을
    정한다: 연결 끊김(`CONNECTION_LOST`)이나 드라이버가 만든 시간 초과·취소(작업 908)면 실패한 문장의 행, 여러 행 문장의 실패면 그 문장의 행. 있으면 묻지 않고(다시 시도·건너뛰기 없음) 그 테이블의 넣기를 멈춘다.
    DB가 한 행짜리 문장의 오류를 알린 경우(그 행은 쓰이지 않음)만 전처럼 중지/다시 시도/건너뛰기를 묻는다.
  - 행 범위는 `ExecuteBatch`가 알려 준다(`getRowCount`, `getAppliedRowCount`, `getFailedRowCount`, 2026-11-12 추가). 값 목록은 마지막으로 읽은 행들이고
    실패한 행은 이미 실행한 행 바로 뒤라, 원본 위치 = 읽은 행 수 − 남은 행 수 + 실행한 행 수 + 1. 확실히 쓴 행 수는 그 앞 위치에서 사용자가 건너뛴 행을 뺀 수다.
  - 커밋(수동 커밋 넣기)과 대량 로드(PostgreSQL `COPY`, 행을 한 번에 보내고 커밋)가 연결 끊김으로 실패하면 마지막 커밋 뒤의 행(과 커밋하지 않은 비우기)이 결과를
    모르는 행이다. 같은 문구로 멈추고, 닫을 때 그 행을 "롤백함"으로 알리지 않는다.
  - 수동 커밋 넣기는 트랜잭션에 이번 실행의 행만 있을 때(앞 실행의 행·비우기가 없을 때)만 자동 복구한다. 서버가 끊긴 세션의 트랜잭션을 버렸으므로 그 실행을 처음부터
    다시 넣으면 마지막 커밋 뒤의 행이 정확히 한 번 들어간다. 일괄 처리(기본)는 커밋 간격마다 실행이 하나라 늘 이 경우다. 그 밖(한 행씩 넣기의 두 번째 행부터,
    비우기 뒤 첫 구간)에는 복구하지 않고, 오류가 연결 끊김이면 `keepLoadTransaction`이 트랜잭션이 끝난 것으로 보고(전에는 중단된 트랜잭션만) 커밋하지 않은 행
    범위를 알리며 멈춘다(문구를 `DTMessages`로 옮김, 전에는 영어 예외 문구).
  - 원본 읽기는 소비자에게 한 행이라도 넘긴 뒤에는 복구로 되풀이하지 않는다(`DatabaseTransferProducer.DeliveryCounter`, `DBExecUtils.preventRecovery`).
    원본 쪽 실패면 넘긴 행 수와 함께 "처음부터 다시 읽지 않아 두 번 쓰지 않음, 원본의 나머지는 복사하지 않음"을 알린다. 넣기 쪽 오류는 그 문구 그대로 둔다.
  - 다시 시도: 같은 읽기에서 복구가 한 번 실패하면 그 읽기가 끝날 때까지 복구가 꺼져(`recoveryFailed`) 다시 시도도 다시 연결하지 않았다. 질문에서 다시 시도를 고르면
    `DBExecUtils.allowRecoveryAgain`으로 다시 켠다. 질문은 결과를 모르는 행이 없을 때만 나오므로 다시 시도는 늘 안전하다.
  - 멈춤 오류는 원래 오류를 원인(cause)이 아닌 suppressed로 둔다: 진행 표는 가장 깊은 원인의 문구를 보이고, 이 오류를 다시 연결 끊김으로 읽는 복구가 없어야 해서.
- **질문 대화상자:** 기존 질문(중지/다시 시도/건너뛰기/모두 건너뛰기)은 "다시 시도·건너뛰기 없음"을 나타낼 수 없어, 결과를 모를 때는 묻지 않고 멈춘다. 사용자는 진행
  표의 오류 칸과 아래 오류 영역에서 문구를 본다. "모두 건너뛰기"를 이미 골랐어도 결과를 모르는 행은 건너뛰지 않고 멈춘다.
- **SQL Server 596·Altibase 4163:** 끊긴 세션의 첫 오류를 연결 끊김으로 분류하는 것은 각 DB의 분류 자리에서 한다([connection-lifecycle.md](connection-lifecycle.md)
  "끊긴 세션의 오류 분류"). 데이터 전송에 따로 둔 예외는 없고, 분류된 뒤에는 위 규칙을 그대로 따른다(자동 커밋은 멈춤, 수동 커밋은 복구).
- 문구(`DTMessages`, 영어·한국어): `database_transfer_consumer_in_doubt`(본문), `_in_doubt_lost`, `_in_doubt_batch`(이유), `_in_doubt_truncate`,
  `database_transfer_consumer_txn_ended`, `database_transfer_producer_read_failed`.
- 트랜잭션 안전: 이 변경은 커밋·롤백을 더하지 않는다. 넣기 트랜잭션은 전송이 연 것이고, 닫을 때의 롤백과 알림(2026-11-08)은 그대로다.

### 확인 (2026-11-12, `chromite/transfer-lost-connection`)

시험 VM의 공용 DB에 만든 `chr_transfer_lost_connection`(PostgreSQL 데이터베이스와 SQL Server 데이터베이스)을 썼고 끝나고 지웠다. 원본 PostgreSQL `public.nopk20k`·`pk20k`
(20,000행), `nopk2k`(2,000행). 대상은 같은 이름의 키 없는 테이블과 기본 키 테이블이며, 행마다 약 2 ms 걸리는 트리거를 달아 묶음 도중에 끊기게 했다(커밋 간격 1,000 =
묶음 1,000행). 끊은 것은 내 전송이 연 세션 하나뿐이다(프로그램 이름 "Data transfer consumer/producer" + 내 데이터베이스, 하나일 때만 `KILL`/`pg_terminate_backend`).
행 수는 다른 세션에서 셌다. "고치기 전"은 같은 `origin/devel`(8b8eca369b)을 고치지 않고 빌드한 것.

| 경우(대상) | 고치기 전 | 고친 뒤(다른 세션에서 센 대상 행, 중복 id, 빠진 id) |
|---|---|---|
| 트랜잭션 끔 + 일괄 처리, PostgreSQL 키 없음(`pg_terminate_backend`) | 복구가 묶음을 처음부터 다시 넣음, 진행 표 "성공 rows=20000", **20,765행, 중복 id 765개(4001–4765)** (b2) | 질문 없이 멈춤: "확실히 쓴 행 4000개(원본 4001번째 행 앞), 결과를 모르는 행 원본 4001-5000(1000개)". 4,765행(1–4765), 중복 0, 빠짐 0 → 4000 ≤ 4765 ≤ 5000 (a3) |
| 같은 것, PostgreSQL 기본 키 | 복구 뒤 "duplicate key (id)=(4001)" 질문, 중지 → 4,765행 (b3) | 같은 멈춤·문구, 4,765행, 중복 0 (a4) |
| 트랜잭션 끔 + 일괄 처리, SQL Server 키 없음(`KILL`) | 596이라 복구 없음 → 질문, 다시 시도는 08S01로 다시 연결하지 않고 같은 질문, 중지 → 1,728행, 중복 0(어느 행이 결과를 모르는지 알리지 않음) (b1) | 멈춤: "확실히 쓴 1000개, 결과를 모르는 원본 1001-2000(1000개)" (596 분류 뒤에도 같음), 1,782행, 중복 0, 빠짐 0 (a1) |
| 같은 것, SQL Server 기본 키 | (b1과 같은 경로) | 같은 멈춤, 1,808행, 중복 0 (a2) |
| 트랜잭션 끔 + 한 행씩, PostgreSQL 키 없음 | 복구가 실행 중이던 행을 다시 넣고 계속, 2,000행, 중복 0(그 행이 커밋 전이었음. 커밋 뒤에 끊겼다면 두 번 들어감) (b8) | 멈춤: "확실히 쓴 157개, 결과를 모르는 원본 158-158(1개)", 157행, 중복 0 (a8) |
| 트랜잭션 끔 + 한 행씩, SQL Server 키 없음 | — | 멈춤: "확실히 쓴 785개, 결과를 모르는 786-786(1개)", 785행 (a9) |
| 트랜잭션 끔 + 여러 행 INSERT(문장당 500행), PostgreSQL 키 없음 | (실패 범위를 기록하지 않아 복구가 이미 실행한 문장부터 다시 넣음, 코드로 확인) | 멈춤: "확실히 쓴 4500개, 결과를 모르는 4501-5000(500개)", 4,500행, 중복 0 (a15) |
| 트랜잭션 끔 + 대량 로드(PostgreSQL `COPY`), `COPY` 중 끊음 | (`COPY` 실패가 원본 읽기의 복구로 이어져 처음부터 다시 읽을 수 있었음, 코드로 확인) | 멈춤: "확실히 쓴 0개, 결과를 모르는 원본 1-20000(20000개)", 0행(`COPY`는 한 문장이라 모두 아니면 없음) (a14) |
| 트랜잭션 켬(1,000행마다) + 일괄 처리, PostgreSQL 키 없음 | 복구, 20,000행, 중복 0, 빠짐 0 (b4) | 복구, 20,000행, 중복 0, 빠짐 0 (a5) |
| 트랜잭션 켬 + 일괄 처리, SQL Server 키 없음 | 596이라 복구 없음, 다시 시도도 다시 연결 못 함 → 중지, 2,000행(마지막 커밋) (b7) | 596을 연결 끊김으로 보고 넣기 세션만 다시 열어 그 묶음을 처음부터: 20,000행, 중복 0, 빠짐 0 (a6) |
| 같은 것, SQL Server 기본 키 | — | 20,000행, 중복 0 (a7) |
| 트랜잭션 켬(100·50행마다) + 한 행씩, PostgreSQL 키 없음 | 복구가 세션을 다시 열고 지금 행부터 계속, 마지막 커밋 뒤의 앞 행이 **조용히 빠짐**(1–60 없음, 진행 중 1,940행) (b5) | 멈춤: "트랜잭션이 끝나 커밋하지 않은 행(원본 51-58)은 테이블에 없음", 50행(=마지막 커밋), 중복 0. 닫을 때 "롤백하지 못함" 연결 끊김 창이 먼저 뜸(기존) (a10) |
| 같은 것, SQL Server | — | 멈춤: "커밋하지 않은 행(원본 551-565)은 테이블에 없음", 550행 (a11) |
| 복구가 실패한 뒤 다시 시도(트랜잭션 켬, PostgreSQL, 내 데이터베이스가 잠시 새 연결을 거부하게 한 뒤 끊음) | (SQL Server b7: 다시 시도가 다시 연결하지 않음) | 질문 → 연결 허용 → 다시 시도 → 다시 연결, 20,000행, 중복 0 (a16) |
| **원본** 세션 끊김, 트랜잭션 끔, PostgreSQL → PostgreSQL 키 없음 | 복구가 원본을 처음부터 다시 읽음, "성공 rows=30000", **30,000행, 중복 id 10,000개(1–10000)** (b6) | 멈춤: "public.nopk20k을(를) 읽다가 실패했습니다. 대상에 10000개 행을 넘긴 뒤…", 10,000행, 중복 0 (a12) |
| 원본 세션 끊김, 트랜잭션 켬, PostgreSQL → SQL Server | — | 같은 멈춤, 10,000행, 중복 0 (a13) |

- 각 줄의 기본 키 쪽은 키 위반이 질문으로 드러나는 것만 다르고 규칙은 같다.
- 원본 읽기 실패 문구의 오류가 원래 끊김(57P01)이 아니라 08003인 것은 원본 읽기의 `finally`가 끊긴 연결에서 롤백하다 난 오류가 원래 오류를 덮기 때문이다(기존 동작).
- 확인하지 못한 것: 커밋 문장 자체가 실행되는 도중의 끊김(시간 창이 짧아 맞추지 못함, 코드로만 확인), MariaDB·Oracle·Altibase 대상의 전송(분류만 시험 프로그램으로 확인).
- 회귀 테스트는 실행하지 않았다(CLAUDE.md 7번). 영향받을 수 있는 기능: 데이터베이스로 넣는 모든 경로(테이블 복사·가져오기·데이터 전송 작업)의 자동 커밋 넣기
  (자동 복구 없음, 여러 행 문장의 실패는 질문 대신 멈춤), 수동 커밋 넣기의 복구 조건, 모든 데이터 전송(내보내기 포함)의 원본 읽기 복구, `tryExecuteRecover`의 실패
  표시(다시 시도), 여러 행 INSERT의 실패 뒤 다시 시도·건너뛰기.

## 행을 받지 않는 객체 (2026-11-22, 앱 변경 #157)

- **문제:** 가져오기와 테이블 복사의 대상 판단이 형식만 보았다(`DataImportWizard.canImport`·`open`: `DBSDataManipulator`이면서 `DBSEntity`,
  `DataImportTargetPage.readTables`: 거기에 테이블 종류, `DatabaseCopyMappings.readTargetTableNames`·`setTableTarget`: `DBSDataManipulator`).
  모델에는 행을 받는지 답하는 자리(`DBSDataManipulator.FEATURE_DATA_INSERT`)가 있지만 묻지 않았다. 그래서 Altibase 계열 큐에서 Tasks ▸ Import Data…가 켜지고,
  데이터베이스 노드의 가져오기 대상 목록에 큐가 나오고, 새 테이블 이름에 큐 이름을 쓰면 그 큐에 넣는 매핑(existing)이 되어 서버가 거절하는 INSERT(201248)를 만들었다.
- **고침:** 판단 한 곳 `DataTransferObjects.acceptsRows`(모델의 `FEATURE_DATA_INSERT`)를 네 곳이 묻는다.
  - `canImport`·`open`: 행을 받지 않는 객체에는 가져오기가 해당하지 않는다(메뉴에서 숨음, [context-menus.md](context-menus.md) 규칙).
  - `readTables`: 가져오기 첫 단계의 기존 테이블 목록에서 뺀다.
  - `readTargetTableNames`: 테이블 복사의 대상 이름 목록에서 뺀다.
  - `setTableTarget`: 그 이름을 대상으로 고르면 뷰·시퀀스 이름처럼 기존 오류 줄 "The name {0} is already used by another object ({1})."이 되고 매핑은
    unspecified다(새 문구 없음).
- **다른 객체:** 데이터 기능에서 넣기를 빼는 모델은 지금 큐뿐이라 다른 테이블·뷰·구체화된 뷰의 판단은 전과 같다. 뷰는 전처럼 테이블 노드에서 고를 때만 가져오기
  대상이고 목록에는 없다(테이블 종류만). 갱신할 수 없는 뷰·구체화된 뷰에 넣으면 서버가 거절하는 것도 전과 같다([altibase.md](altibase.md) "큐에 맞지 않는 데이터 명령"의
  객체 표, "남긴 것").
- **남긴 것:** 저장된 가져오기·복사 작업을 읽을 때(`DatabaseMappingContainer.loadSettings`, 모델)는 이름으로 찾은 `DBSDataManipulator`를 그대로 대상으로 삼는다.
  큐를 대상으로 저장한 작업은 이 화면으로 만들 수 없게 되었지만, 전에 저장한 작업은 실행하면 서버가 거절한다.
- **확인 (이 브랜치 빌드):** Altibase 7.3과 ShardSphere 5.1.9의 큐 `CHR_QDC_Q`: `canImport` true → false, 메뉴의 Tasks ▸ Import Data… 보임 → 숨음(Export Data…,
  Copy Tables…는 그대로), 가져오기 대상 목록 `CHR_QDC_Q CHR_QDC_T` → `CHR_QDC_T`, 대상 이름 `CHR_QDC_Q` → existing에서 오류 줄과 unspecified로, 복사 대상 이름
  목록에서 빠짐. 같은 스키마의 테이블·새 이름은 전과 같음(existing·create). SQL Server·PostgreSQL·MariaDB·Oracle의 테이블·뷰·구체화된 뷰는 `canImport`와
  대상 목록이 전과 같음. 연결 새로 고침·다시 연결 뒤에도 같음.

## 구조를 바꿀 수 없는 대상 (2026-11-22, 앱 변경 #163)

- **문제:** 서버 확장이 스키마의 개체 목록에 더한 객체(ShardSphere의 스트림 테이블, [shardsphere.md](shardsphere.md) "자동 완성의 스트림 객체")는 행을 받지만
  (`FEATURE_DATA_INSERT`) 모델에 객체 관리자가 없다. 테이블 복사·가져오기는 기존 대상을 비우고(잘라내기, 아니면 지우기), 다시 만들고(DROP·CREATE), 맞는 열이 없는
  원본 열을 새 열로 더한다(ALTER). 다시 만들기·새 열은 스키마의 테이블 관리자(`DatabaseTransferUtils.generateStructTableDDL`)가 만드는데 그 관리자는 이 객체를
  모르고, 비우기는 서버가 거절한다(UPDATE·DELETE 201854, TRUNCATE 200753).
- **고침(모델의 답을 묻는다, 다른 DB의 대상은 전과 같음):**
  - `DataTransferObjects.isStructureEditable`: 대상 클래스에 객체 관리자가 있는지(`DBERegistry.getObjectManager`). 없으면 테이블 복사의 형식에 "다시 만들기"가 없고
    (`DatabaseCopyMappings.getTableMappingTypes`, `setTableMappingType`), 맞는 열이 없는 원본 열은 건너뛴다(`skipNewColumns`, 이름을 쳐도 `setColumnTarget`이
    건너뜀). 다른 대상으로 바꾸면 건너뛴 열을 다시 맞춘다(`setTableTarget`). 가져오기는 전부터 기존 테이블에 새 열을 더하지 않는다.
  - `DataTransferObjects.acceptsEmptying`: 모델이 잘라내기나 지우기를 받는지(`FEATURE_DATA_TRUNCATE`·`FEATURE_DATA_DELETE`). 아니면 가져오기의 "대상 비우기"가
    꺼지고(`DataImportWizard`의 불러오기 설정), 테이블 복사의 비울 테이블 확인·DDL 미리 보기에 그 대상이 없다(`DatabaseCopyPages`). 저장된 작업이 비우라고 해도
    객체가 지원하지 않는다고 답해 불러오기는 경고만 남기고 넣는다(`DatabaseTransferConsumer`의 기존 처리).
- **확인 (이 브랜치 빌드, 앱 안 테스트 에이전트, 쓰기 없이 판단만):** 일반 테이블 `CHR_SCP_SRC` → 스트림 테이블 `CHR_SCP_S`: 기존, 형식 [기존, 건너뛰기].
  `CHR_SCP_S` → 연속 스트림 테이블 `CHR_SCP_CY`: 열 `N` 건너뜀, 이어서 새 이름으로 바꾸면 네 열 모두 새 열. `CHR_SCP_S` → 일반 테이블 `CHR_SCP_T`: 형식
  [기존, 다시 만들기, 건너뛰기], 없는 열은 새 열(전과 같음). 가져오기 대상 목록에 스트림 테이블 둘(연속 스트림 테이블은 뷰 종류라 없음), `acceptsEmptying` false.
  실제 복사·가져오기는 실행하지 않았다.

## 끝나면 명령 실행 (2026-12-15, 앱 변경 #371)

- **목적:** SWT 출력 페이지의 "Execute process on finish"(이벤트 처리기 `executeCommand`, `ExecuteCommandEventProcessor`)를 Swing 내보내기 마법사에서
  켜고 고칠 수 있게 한다. 전에는 SWT에서 저장한 작업으로만 닿았다.
- **화면:** 출력 단계의 "Run a command when done" 체크 상자, "Command", "Working directory"(찾아보기). SWT 구성 대화상자의 칸과 같다(명령, 작업 폴더).
  파일로 내보낼 때만 켜지고(클립보드면 꺼짐, SWT `isApplicable`), 켜고 명령을 비우면 다음으로 넘어가지 않는다(SWT `isComplete`). 작업 폴더는 비우면 저장하지 않는다.
  요약에 "When done, runs (asks first): 명령"과 작업 폴더 줄. 출력 단계가 기본 창 크기보다 길어져 칸을 스크롤 창에 넣었다.
- **저장만 한다:** 마법사는 명령을 `eventProcessors.executeCommand`(`command`, `workingDirectory`)에 넣을 뿐 실행하지 않는다. 실행은 늘 모델 처리기가
  `UIServiceShellCommands.validate`(범위 없음)를 거쳐 `SwingShellCommandsService`의 확인을 받는다([shell-command-approval.md](shell-command-approval.md)).
  범위가 없어 "항상 허용"이 없고 Finish와 Database Tasks 실행마다 묻는다. 예약 실행은 예약을 켤 때 받은 동의로 실행되고, 명령이나 작업 폴더가 바뀌면
  예약이 멈춘다([task-scheduling.md](task-scheduling.md) "동의 지문과 한 번만 묻는 확인").
- **기억하지 않음:** 다른 출력 설정과 달리 명령은 설정 저장소에 남기지 않는다. 다음 내보내기가 사용자가 그때 정하지 않은 명령을 실행하지 않게 하기 위해서다.
  저장된 작업을 편집하면 그 작업의 명령이 칸에 들어간다(`DataExportWizard.applyTaskCommand`). 끄고 저장하면 작업에서 빠진다.
- **거절하면:** 처리기의 오류(`Shell command was not approved`)를 모델(`StreamTransferConsumer.finishTransfer`)이 "Transfer event processor" 오류로 보이고
  전송을 그 오류로 끝낸다(2026-12-27 전에는 "Failed to finish transfer"). 파일은 이미 다 쓰였으므로 남는다(아래 확인). 거절을 실패가 아닌 것으로 바꾸려면 모델
  수정이 필요해 이 변경에서는 하지 않았다.
- **확인 (이 브랜치 빌드, 앱 안 테스트 에이전트, SQLite 테이블 3행, 명령은 표시 파일에 한 줄을 더하는 것):**
  - Finish, 확인에서 Cancel: 명령 실행 안 됨(표시 파일 없음), CSV 4줄 남음, 진행 페이지 "The transfer failed", 오류 "Failed to finish transfer".
  - Finish, Run Once, 상대 경로 명령과 작업 폴더: 작업 폴더에 표시 한 줄, 전송 성공. 확인 대화상자에 작업 폴더와 `${table}`을 바꾼 명령이 보임
    (2026-12-29부터 저장된 명령과 함께).
  - 명령 없는 내보내기: 확인 없음, 저장된 이벤트 처리기에 `executeCommand` 없음. 클립보드를 켜면 체크 상자와 칸이 꺼지고 끄면 돌아옴. 빈 명령은
    "Enter the command to run when done."으로 멈춤. 폴더·패턴·시각 형식·BOM·같은 이름 파일 설정은 작업에 전과 같이 저장됨.
  - 작업으로 저장 → 편집: 체크·명령·작업 폴더가 칸에 들어옴, 명령을 바꿔 저장하면 작업 파일이 바뀜, 끄고 저장하면 `executeCommand`가 빠지고 다시 켜면 들어감.
  - Database Tasks 실행: 매번 확인. Cancel이면 실행 실패와 표시 없음, Run Once면 성공과 표시 한 줄.
  - 예약 실행(예약을 켠 뒤 스케줄러의 작업): 확인 없이 한 번 실행. 작업 폴더만 바꾸면 동의가 맞지 않아 실행하지 않고 "The task was changed after its schedule
    was turned on"으로 실패.
  - 한국어 화면: "완료되면 명령 실행", "명령", "작업 폴더", 요약 "완료되면 실행(먼저 물음)".

## 클립보드로 내보낸 HTML (2026-12-15, 앱 변경 406)

- **목적:** 출력 단계의 "클립보드로 복사"로 HTML 형식을 내보내면 스프레드시트·메일·문서에 표로 붙여 넣을 수 있게 한다. SWT `DesktopUI.copyTextToClipboard`는
  HTML 처리기(`plugin.xml`의 `html="true"`, 지금은 HTML 하나)의 출력을 `TextTransfer`와 `HTMLTransfer`에 같은 글로 넣었다. Swing은 일반 텍스트만 넣어
  붙여 넣으면 HTML 원문이 보였다.
- **구조:** 모델(`StreamTransferConsumer`)은 그대로 `copyTextToClipboard(글, isHTML)`을 부른다. `SwingPlatformUI.createClipboardContents`가 HTML이면
  `SqlTextTools.HtmlSelection`(결과 셀 복사와 "HTML로 복사"가 쓰는 것)에 같은 글을 두 형식으로 넣는다: `text/html`(표로 붙음)과 일반 텍스트(편집기에는
  전처럼 HTML 원문). HTML이 아닌 형식(CSV, JSON 등)은 전처럼 일반 텍스트 하나다.
- **일반 텍스트는 바꾸지 않음:** 일반 텍스트 형식은 전의 `StringSelection`과 같은 글(바이트까지 같음)이다. SWT도 두 형식에 같은 글을 넣었다.
- **확인 (이 브랜치 빌드, 앱 안 테스트 에이전트, 시스템 클립보드는 쓰지 않음):** SQLite에서 `select '<a&b>' as c1, 'x' || char(9) || 'y' as c2, 'l1' || char(10) || 'l2' as c3, NULL as c4`
  결과를 Export Data로 HTML, 클립보드로 복사(Finish). 모델이 넘긴 글(849자)을 플랫폼 UI 호출에서 가로채 같은 코드로 만든 내용을 별도 `Clipboard` 개체에 넣고 읽음.
  - 형식: `text/html; class=java.lang.String`, `application/x-java-serialized-object; class=java.lang.String`(일반 텍스트). 둘 다 넘긴 글과 같음, 일반 텍스트는
    같은 글의 `StringSelection`과 같음(UTF-8 849바이트).
  - 표: 머리글 `c1 c2 c3 c4`, 셀 `&lt;a&amp;b&gt;`, `x`(탭)`y`(탭은 그대로), `l1<br>l2`, NULL은 `&nbsp;`(HTML 내보내기의 출력, 이 변경에서 바꾸지 않음).
  - CSV 같은 일반 텍스트 복사(`htmlFormat=false`): 형식은 전처럼 일반 텍스트뿐.
  - 확인하지 못함: 실제 다른 프로그램(Excel, Outlook)에 붙여 넣기, Windows의 `CF_HTML` 변환 결과. 시스템 클립보드를 쓰지 않는 규칙 때문이다.

## 데이터 전송 남은 이식 (2026-12-15, 앱 변경 411)

SWT 대조 C-36·C-37·C-40의 남은 것(감사 P10). 브랜치 `chromite/port-data-transfer-leftovers`. 바꾼 번들은 `com.seizia.chromite.ui.swing`뿐이고
모델은 읽기만 한다.

### 새 테이블 속성

- **화면:** 테이블 복사 매핑 단계 아래 탭이 "열 / 테이블 속성 / 대상 DDL"이 되었다(SWT `ConfigureMetadataStructureDialog`의 "Table properties" 탭).
  새로 만들거나 다시 만드는 매핑만 속성이 보이고, 다른 매핑은 안내 한 줄("속성은 새로 만들거나 다시 만드는 테이블에 씁니다").
- **읽기(`DatabaseCopyMappings.readTableProperties`):** 탭을 보일 때 SWT처럼 모델이 DDL과 같은 길(`DatabaseTransferUtils.generateStructTableDDL`)로
  새 테이블 객체를 만들고, `PropertySourceEditable(null, 표, 표)`의 속성 가운데 새 객체에 정할 수 있는 것(`isEditPossible`)만 보인다. 이름은 빼고(매핑의
  대상 이름), 편집기와 값 글자는 속성 창과 같다(`ObjectPropertyEdits`, `PropertiesPanel.formatValue`). DB에는 아무것도 실행하지 않는다.
- **바꾸기(`DatabaseCopyMappings.setTableProperty`):** 바꾼 값은 매핑의 바뀐 속성(`DatabaseMappingContainer.setChangedPropertiesMap`)에 넣는다. 대상 DDL 탭,
  실행(`DatabaseTransferConsumer`가 같은 맵으로 표를 만듦), 작업 저장(`changedProperties`, 값은 글자로 저장)이 그 값을 쓴다. 저장된 작업에서 연 매핑은 id로만 된
  속성(`getRawChangedPropertiesMap`)을 먼저 이어받는다. 값을 비우면 그 속성을 맵에서 뺀다(모델이 값을 `toString`으로 저장해 null을 둘 수 없음).
- **요약:** 바뀐 속성이 있는 새 테이블마다 "… 의 속성: 이름 = 값" 줄. 저장된 작업에서 연 뒤 고치지 않은 속성은 작업에 저장된 속성 id로 보인다
  (모델이 작업에 id만 저장).
- **DDL 확인:** 새 테이블의 DDL은 전과 같이 Finish 때 대상 DDL 탭과 같은 문장으로 실행된다. 속성을 바꾸면 그 문장(`CREATE TABLE … TABLESPACE …` 등)이
  대상 DDL 탭에 보인다.
- **설명:** 테이블 속성의 설명(PostgreSQL "Comment", SQL Server "Object description (comment)", MariaDB "Description" 등 `description` 속성)은
  원본 테이블의 주석이 기본값이다(탭에 원본 주석이 보임). 모델(`DatabaseTransferUtils.generateStructTableDDL`)이 새 테이블에 원본 주석(`transferComment`)을
  먼저 넣고 매핑의 바뀐 속성을 그 뒤에 넣으므로, 적은 설명이 이긴다. 적지 않으면 원본 주석이 그대로 쓰인다. 적은 설명을 지워 비우면 주석 없는 테이블이 된다
  (탭에 보이는 값이 만들어지는 값). 탭, 대상 DDL 탭, 실행, 저장된 작업(`changedProperties`)이 모두 이 순서를 쓴다. 열 주석은 전과 같이 원본 열의 주석이다.
  처음에는 순서가 반대라 원본에 주석이 있으면 적은 설명이 원본 주석으로 덮였다(결함 419).

### 기존 테이블 고르기

- **화면:** 매핑 단계의 "테이블 고르기"(영어 "Choose Table…", 매핑 규칙 옆). SWT 매핑 페이지의 "[browse]"(대상 컨테이너를 뿌리로 한 객체 고르기)처럼
  대상 컨테이너에서 행을 받는 객체(`DataTransferObjects.acceptsRows`, 대상 이름 칸의 목록과 같은 기준)를 아이콘과 함께 거르는 목록
  (`ObjectChooserDialog`, 스키마 고르기와 같은 대화상자)으로 보인다. 고르면 그 이름을 대상 이름 칸에 적은 것과 같이 `DatabaseCopyMappings.setTableTarget`으로
  매핑한다(기존 테이블, 열 다시 매핑). 건너뛴 매핑에서는 꺼진다.

### 외래 키 옮기기 (만들지 않음)

- 모델에는 외래 키를 만드는 길이 없다. `DatabaseConsumerSettings`의 `hasExtraTargetStructure`, `hasPostTransferActions`가 늘 거짓이고
  `generatePostTransferDDL`은 빈 배열, `executePostTransferActions`는 거짓이며, 이 메서드들을 재정의하는 클래스가 저장소에 없다. SWT CE의
  `ConfigureMetadataStructureDialog`도 같은 빈 연결 고리를 불렀다. 외래 키를 옮기려면 모델을 바꿔야 해서 이 변경에서는 만들지 않았다(아래 "남긴 것").

### 가져온 행 내보내기

- **화면:** 결과 표의 Export Data…로 연 마법사의 원본 읽기 설정 맨 위에 "가져온 행 내보내기(쿼리를 다시 실행하지 않음)"(표의 행 수), "선택한 행만",
  "선택한 열만"(SWT `DatabaseProducerPageExtractSettings`의 "Use fetched rows"와 그 아래 두 칸). 선택한 행·열은 표에 선택이 있을 때만 켜진다.
  가져온 행을 고르면 DB를 읽는 칸(별도 연결, 행 수 세기, 가져오기 크기, 구간, 동시에 읽는 수)은 꺼지고 요약은 "쿼리를 다시 실행" 대신 행 수와 선택 줄을 적는다.
- **흐름:** 표는 Export Data…를 누른 순간의 행(편집 중인 값 포함), LOB 칸의 전문 출처, 선택한 행·열을 `ResultSetFetchedRows`로 넘긴다
  (`ResultSetGrid.Host.exportData`). 가져온 행을 고르면 producer의 원본이 이 객체가 되고, 마법사는 모델의 `FetchedRowsPolicy`를 넣는다. 모델
  (`DatabaseTransferProducer`)은 그때 새 연결을 열지 않고 읽기 플래그(`FLAG_USE_FETCHED_ROWS`와 선택 플래그)만 붙인다. `ResultSetFetchedRows`가 그 플래그를 읽어
  DB에 문장을 보내지 않고 표의 행을 로컬 결과 집합으로 넘긴다(SWT `ResultSetDataContainer`와 같은 자리). 필터는 넘기지 않는다(표가 이미 필터한 행).
- **값:** NULL은 NULL, 일부만 보이는 LOB 칸은 DB 없이 얻을 수 있는 전문(CSV 내보내기와 같음), 앱이 다 가진 이진 값(bytea, varbinary, 값 패널이 읽은 BLOB)은 그 바이트,
  DB만 가진 LOB는 아래 "읽지 않은 값", 그 밖에는 칸의 값 객체(`ResultSetGrid.Host.getCellValue`: 드라이버가 읽은 값, 표에서 고친 값)다. 값 객체가 없는 칸은 표가 따로 남기는 숫자·불리언·날짜,
  그것도 없으면 표의 표시 글자다. 열 형식은 결과 집합의 열 바인딩이라 값 처리기가 원래 형식으로 정해진다. 처음에는 숫자·불리언·날짜 밖의 값을 표시 글자로
  넘겨 이진 칸이 깨진 글자가 되었다(SQL INSERT에 따옴표 없는 글자, 빈 bytea는 빈 칸으로 문장이 깨짐). 검토에서 비교해 고쳤다(아래 "값 확인").
- **세션과 트랜잭션:** 모델은 가져온 행을 읽을 때도 그 쿼리 창의 실행 문맥으로 세션을 연다(새 연결을 열지 않음). 수동 커밋 세션에 잃을 것이 있으면 모델이
  전과 같이 읽기 앞에 저장점을 잡고 끝나면 놓는다(커밋·롤백하지 않음, [transactions.md](transactions.md) "데이터 전송 원본의 트랜잭션"). 읽기가 실패하거나
  취소되면 그 저장점까지만 되돌린다. 그 사이 사용자가 같은 세션에서 실행한 문장은 되돌리지 않는다([transactions.md](transactions.md) "앱의 저장점과 그 사이의 문장"). 데이터는 그 세션에서 읽지 않는다. 자동 커밋
  세션과 잃을 것이 없는 수동 커밋 세션에는 아무것도 하지 않는다.
- **트랜잭션 확인 (검토, PostgreSQL과 SQL Server, 이 브랜치 빌드):** 수동 커밋 연결의 쿼리 창에서 작업 행을 `UPDATE`(커밋 안 함)한 뒤 `SELECT`하고
  가져온 행(선택한 2행)을 CSV로 내보냈다.
  - 끝난 뒤: 창의 트랜잭션은 그대로 열려 있고(QM `isTransactionActive` 참, 서버 PostgreSQL `idle in transaction`, SQL Server `open_transaction_count` 1),
    그 세션에서는 바뀐 값, 두 번째 연결(자동 커밋, SQL Server는 작업 DB에 `READ_COMMITTED_SNAPSHOT`)에서는 원래 값이 보였다. 창에서 `ROLLBACK`하자
    두 연결 모두 원래 값이었다.
  - 실패·취소: 만들 수 없는 출력 폴더와 만들 수 없는 대체 폴더(대상 준비에서 실패, 원본은 손대지 않음), 그리고 큰 결과(1000행 × 50,000자)를 XLSX로
    내보내다 진행 중 Cancel(PostgreSQL 156행, SQL Server 141행에서 취소, 행은 "취소됨")에서도 같았다. 취소 때 서버에는 저장점까지 되돌리는 문장만 남았다
    (PostgreSQL 마지막 문장 `RELEASE SAVEPOINT JDBC_SAVEPOINT_3`, SQL Server `IF @@TRANCOUNT > 0 ROLLBACK TRAN [S10002]`).
  - 잃을 것이 없는 수동 커밋 창과 자동 커밋 창: 내보내기 앞뒤의 자동 커밋 여부와 QM 트랜잭션 상태가 같았다(자동 커밋 창은 켜진 채, 열린 트랜잭션 없음).
  - 행을 다시 읽지 않음: 내보내는 동안 QM 수신기(`QMUtils.registerMetaListener`)가 받은 사건은 그 창 문맥의 `UTIL` 세션 열기·닫기 한 쌍뿐이고 실행된 문장
    (`QMMStatementExecuteInfo`)은 없었다. 서버 쪽에서는 그 세션의 마지막 문장(PostgreSQL `pg_stat_activity.query`, SQL Server
    `sys.dm_exec_connections.most_recent_sql_handle`)이 저장점 문장이었다(PostgreSQL `RELEASE SAVEPOINT JDBC_SAVEPOINT_0`, SQL Server `… SAVE TRAN`).
- **값 확인 (검토):** 정수, 소수 자리 있는 숫자, 불리언(bit), 날짜, 시각, 시간대 있는 시각, 12,003자 글자(표의 LOB 한도 10,000자 넘음), 줄바꿈과 따옴표가 든
  짧은 글자, 이진(bytea·varbinary, 빈 값 포함), JSON(jsonb·nvarchar), NULL만 있는 행, 표에서 고치고 저장하지 않은 칸 하나를 둔 작업 테이블을 PostgreSQL과
  SQL Server에서 쿼리를 다시 실행해 내보낸 것과 가져온 행으로 내보낸 것을 비교했다.
  - CSV: 고친 칸(가져온 행은 고친 값, 의도) 말고는 같다. 다만 PostgreSQL의 NULL jsonb는 다시 실행하면 `""`, 가져온 행은 빈 칸이다(아래 "값" 한계).
  - XLSX(가져온 행): 숫자·불리언은 숫자·불리언 칸, 날짜·시각은 날짜 칸으로 다시 실행한 파일과 같다(고친 칸 말고 같음).
  - SQL INSERT: 숫자, 글자, 이진(`decode('00FF10AB','hex')`, `0x00FF10AB`), JSON, NULL은 같다. 날짜·시각은 다르다(아래 "값" 한계).
- **SQL 형식이 쓰지 않는 열 (2026-12-29, 작업 1085):** 26.4.4까지 가져온 행의 INSERT에는 표의 모든 열이 들어가 서버가 거절했다: 가상 열(PostgreSQL `column "v1" … does not exist`), 생성 열,
  `GENERATED ALWAYS` identity, SQL Server의 계산 열·`rowversion`. 로컬 결과 집합의 열에는 테이블이 없어, 내보내기가 무엇을 빼야 하는지 알 수 없었다. 이제 `ResultSetFetchedRows`가 표가 아는 테이블
  열을 내보내기의 열에 다시 붙인다(`DBDAttributeFilter`).
  - 가상 열은 언제나 뺀다. CSV 등 다른 형식에는 전처럼 나간다.
  - 자동 생성 열과 서버가 값을 만드는 열은 "생성된 열 포함"을 켜면 쓴다. 꺼져 있으면(기본) 뺀다. serial·`AUTO_INCREMENT` 키도 이제 빠진다. 쿼리를 다시 실행하는 내보내기와 같은 규칙이다.
  - 표가 테이블을 모르는 열(식, 어느 테이블의 열인지 확인되지 않은 열)은 전처럼 쓴다.
  - 여러 테이블을 읽는 쿼리에서는 빼지 않는다(아래 "SQL 내보내기가 빼는 열").
- **한계 (값):**
  - SQL 형식의 "원래 날짜 형식"(기본)은 다시 실행할 때 세션을 원래 날짜 형식으로 바꿔 서버 글자를 그대로 쓴다(`2026-12-15 10:20:30.123456+09`). 가져온 행은
    표가 읽은 값 객체를 값 처리기의 형식으로 쓴다. 값은 모든 자리가 같고 모양만 다르다: PostgreSQL `timestamptz`는 오프셋이 `+0900`, SQL Server
    `datetimeoffset`은 `N'2026-12-15T10:20:30.123456+09:00'`이다. 날짜 칸도 `N'…'` 대신 `'…'`이다. 표는 서버 글자를
    남기지 않으므로 DB 없이 같게 만들 수 없다.
  - PostgreSQL의 NULL jsonb: 다시 실행한 CSV는 `""`(모델이 NULL 내용 값을 빈 글자로 씀), 가져온 행은 빈 칸.
  - 값 객체가 없는 칸(지오메트리)은 표시 글자다.
  - 표에서 고치고 저장하지 않은 칸은 고친 값이다. 파일에 서버에 없는 값이 들어간다. 고친 LOB도 그렇다(26.5.1까지는 표시 글자였고, BLOB에 `0A0B`를 넣은 칸이 INSERT에 빈칸 두 개로 나갔다).
- **읽지 않은 값 (2026-12-29, 작업 1190):** 표는 큰 LOB를 읽지 않고 `[XML]` 같은 글을 보인다. 26.5.1까지 가져온 행의 내보내기는 그 글을 보통 값으로 썼고, 서버가 받는 곳에서는 INSERT가 성공해 그 글이 저장되었다.

  | 칸 | 26.5.1까지의 INSERT |
  |---|---|
  | PostgreSQL의 모든 `xml`(작업 1193부터 읽지 않은 값이 아님, 아래) | 성공. `[XML]`이 저장됨 |
  | H2의 모든 `BLOB` | 성공. 글자 `[BLOB]`의 6바이트가 저장됨 |
  | Oracle의 100만 자가 넘는 `CLOB` | 성공. `[CLOB]`이 저장됨 |
  | LOB 캐시 한도(`content.cache.maxsize`)를 올렸을 때 100만 자가 넘는 `CLOB` | 성공. 앞부분과 `...`이 저장됨 |
  | Oracle의 `BLOB`, `XMLTYPE` | 거절(ORA-01465, ORA-31011) |

  - 표(`ResultSetFetchedRows`)는 그런 칸을 글이 아니라 `UnreadValue`로 넘긴다. SQL 형식은 그 자리에 주석을 쓴다: `/* xml value not read: [XML] */`. 값이 비어 그 문장이 여섯 DB에서 모두 실패한다. 표의 "SQL INSERT로 복사"와 같은
    코드다(`UnreadValue.toSQLComment`). 주석에 드는 데이터의 글은 `/*`와 `*/`를 벌리고 줄바꿈을 빈칸으로 바꾼다. 주석을 끝내지 못하고, `GO`나 `/`만 있는 줄도 생기지 않는다.
  - 다른 형식(CSV, JSON, XML, XLSX, DbUnit 등)은 전처럼 화면의 글을 쓴다. 앞부분만 읽은 값은 진짜 값처럼 보이고 끝의 `...`만 다르다.
  - 마법사의 결과가 어느 형식이든 "읽지 않은 값: x (2)"라고 열과 수를 알린다(`DTUtils.describeLosses`). 가져온 행은 작업으로 저장할 수 없으므로 작업의 결과에는 나오지 않는다.
    표 메뉴의 CSV·Excel 내보내기와 Excel에서 열기도 화면의 글을 쓰고 끝난 뒤 같은 줄을 알린다(작업 1197, 26.5.1까지는 알리지 않음).
  - 읽지 않은 LOB가 든 구조체와 배열(Oracle 객체의 CLOB 속성은 화면에 `'[CLOB]'`)도 읽지 않은 값이다(작업 1209). 26.5.1까지는 그 글이 말없이 나갔다.
- **PostgreSQL의 `xml` (2026-12-30, 작업 1193):** 표가 글을 보이고, 복사와 모든 내보내기에 값 전부가 나간다. `xml` 도메인도 같다. 26.6.0까지는 위의 읽지 않은 값이어서 `[XML]`이나 주석이 나갔다.
  - 이유: PostgreSQL의 드라이버는 `xml`의 글을 행과 함께 받아 메모리에 둔다. 앱은 그 글을 서버의 LOB처럼 나중에 읽는 값(`JDBCContentXML`)으로 다뤄, 이미 가진 값을 쓰지 못했다. 이제 `json`처럼 글을 가진 값이다
    (`PostgreXMLValueHandler`, `PostgreContentXML`). 서버에 더 묻는 것은 없다.
  - 메모리: 같은 글을 전에도 들고 있었으므로 거의 같다. 5,000행의 결과가 차지한 힙은 787자 `xml`에서 6.8~7.0MB → 6.0MB, 72자에서 1.9~2.1MB → 2.4MB였다.
  - 값을 저장할 때는 글을 `xml` 형식의 매개변수로 넘긴다. 다른 DB로 보낼 때는 글로 넘긴다.
  - Oracle의 `XMLTYPE`은 전과 같이 읽지 않은 값이다.
- **잘린 글 (2026-12-29, 작업 1209):** 표가 앞부분만 보이는 값은 끝에 `...`이 붙은 진짜 값처럼 보인다. 값이 앱에 다 있으면 파일에 전부 쓴다.

  | 칸 | 26.5.1까지 | 이제 |
  |---|---|---|
  | 1만 자 이상인 `CLOB`·`NCLOB`: Excel로 내보내기, Excel에서 열기 | 앞 10,000자와 `...` | 글 전부. 엑셀 칸 한도 32,767자를 넘으면 자르고 "Excel 칸 잘림" 알림 |
  | 250자 이하의 JSON·XML 글: 위와 같음 | 빈칸을 하나로 줄인 글 | 원래 글 |
  | 이진 값: 표 메뉴의 CSV, Excel, Excel에서 열기 | `ab`, 32바이트를 넘으면 `abab…...`. SQL Server는 `6162` | `0x6162` 전부. 내보내기 마법사의 CSV와 같은 형식이고, Excel은 칸 한도까지와 알림 |
  | 처리기가 없는 이진 값(SQL Server `sql_variant`, 26.5.1까지의 H2 `JSON`)의 2,000바이트 뒤: 모든 내보내기 | 16진수 4,000자와 `...` | 16진수 전부 |
  | `content.cache.maxsize`를 올렸을 때 100만 자가 넘는 `CLOB`: 표 메뉴의 CSV | 앞부분과 `...`, 알림 없음 | 같은 글, 읽지 않은 값으로 알림 |

  - 이진 값은 짧아도, 표의 이진 형식이 무엇이든 `0x…`다. 글자로 쓰면 제어 문자가 빈칸이 되고, `ab`가 두 글자인지 두 바이트인지 파일만 보고 알 수 없고, 빈 값이 NULL과 같아진다(지금은 `0x`). CSV 가져오기는 `0x…`를 바이트로 읽는다("가져온 이진 값").
    화면의 글은 그대로다.
  - 이진 값은 한 칸씩 파일에 바로 쓰고, Excel에는 한 칸에 한도보다 한 글자 많은 글만 넘긴다. 값 전체의 글을 메모리에 두지 않는다. 임시 파일에만 있는 이진 값은 읽지 않은 값이다.
  - 처리기가 없는 이진 값은 표에서 전처럼 2,000바이트까지 보인다(`DBValueFormatting.isDisplayedInPart`). 칸의 글은 그릴 때마다 전부 재므로 5MB인 H2 `JSON` 한 칸이 있는 표를 한 번 그리는 데 4ms가
    아니라 83ms가 걸렸다. 파일에는 `getWholeDisplayString`이 전부 쓰고, 짧은 값처럼 `0x` 없이 쓴다.
    배열과 구조체 안의 값도 같다. 화면의 글을 만드는 값 처리기는 바꾸지 않는다.
  - 값 패널도 이런 값은 표의 글과 "처음 2,000바이트만 표시"를 보인다. 한 줄로 긴 글을 넣으면 줄을 나누느라 앱이 멈춘다. 잘린 글로 고치면 나머지를 잃으므로 칸, 값 패널, 외부 편집기, 배열·구조체 대화상자의
    그 항목은 읽기 전용이다. 전에는 고칠 수 있었고, H2 `JSON` 배열은 잘린 글이 저장됐다. 외부 편집기의 파일에는 전부 쓴다.
  - 읽지 않은 값은 파일에 쓰는 곳에서 센다(`ResultSetExport.Losses`). 값을 얻지 못해 화면의 글을 쓴 칸은 까닭과 상관없이 알림에 든다.
  - 쿼리 기록의 Excel은 자른 칸 끝에 전체 길이를 적는다. TXT의 최대 열 길이는 사용자가 정한다. 둘은 바꾸지 않았다.
  - 쿼리를 다시 실행하는 내보내기는 배열과 구조체 안의 LOB도 읽어 쓴다([oracle-new-types.md](oracle-new-types.md) "객체 안의 LOB").
  - 모두 내보내려면 쿼리를 다시 실행하는 내보내기를 쓴다. 가져온 행의 내보내기는 복사처럼 DB를 읽지 않는다: LOB를 읽으면 사용자의 세션을 쓰고, 읽은 내용이 표를 닫을 때까지 메모리나 임시 파일에 남는다.
    몇 행만 필요하면 SQL 생성을 쓴다. 고른 행의 LOB를 읽는다.
- **작업 저장:** 표의 행은 다시 얻을 수 없어 가져온 행을 고르면 작업 저장이 꺼지고 도구 설명이 그 이유다("결과 표의 가져온 행은 작업으로 저장할 수 없습니다.").
- **내보낼 열 고르기:** 쿼리에 고른 열은 가져온 행에도 쓴다(모델이 원본 객체로 열 매핑을 찾으므로 그 객체로 다시 넣음).

### 동시에 읽는 테이블 수

- **화면:** 원본 읽기 설정의 "동시에 읽는 테이블 수"(1~16, 영어 "Tables read at once", 안내 "테이블마다 따로 연결"). 모델의
  `DataTransferSettings.setMaxJobCount`다. 원본이 둘 이상이고 "별도 연결로 읽기"가 켜져 있을 때만 켜진다. 테이블 복사는 대상의 "별도 연결로 넣기"도 켜져 있어야
  실행 때 그 수를 쓴다(아니면 1). 별도 연결이 아니면 여러 Job이 연결의 한 실행 문맥을 동시에 쓰게 되기 때문이다. 요약에 2 이상일 때 한 줄.
- **여는 연결:** 모델(`DTTaskHandlerTransfer`)은 그 수만큼 `DataTransferJob`을 띄우고 Job마다 파이프(테이블 하나)를 가져간다. 원본은 테이블마다 격리 문맥
  (`openIsolatedContext`, "Data transfer producer")을 열고 그 테이블을 다 읽으면 닫는다. 테이블 복사의 대상도 테이블마다 격리 문맥("Data transfer consumer")을
  `fetchStart`에서 열고 끝나면 닫는다. 그래서 동시에 원본 연결이 최대 N개, 복사면 대상 연결도 최대 N개다. 새 테이블 DDL은 전과 같이 Job들이 시작하기 전에 차례로 만든다.
  사용자의 세션이나 열린 트랜잭션은 쓰지 않는다(별도 연결일 때만 켜지므로).
- **진행 페이지(`DataTransferWizard.ReportingSettings`):** 전에는 파이프를 가져갈 때마다 처리 중인 모든 행을 성공으로 표시했다(차례로 가져간다고 봄). 이제 스레드마다
  처리 중인 파이프를 기억해 그 스레드가 다음 파이프를 가져가거나 더 없을 때 그 행만 끝낸다. 실패한 Job의 행은 전처럼 끝에서 오류로 표시한다. 실패한 행의 메시지는
  그 행을 맡은 `DataTransferJob`의 결과(오류를 담은 상태)에서 얻는다(`collectPipeErrors`). 모델이 첫 오류 하나만 넘겨, 처음에는 두 테이블이 실패하면 둘 다 첫
  테이블의 오류를 보였다. 행 수는 대상에 넣은 수를 먼저 쓴다(전에는 읽은 수와 넣은 수 가운데 큰 것이라 Skip으로 건너뛴 행이 있어도 읽은 수를 보였다).
- **실패 확인 (검토, PostgreSQL → SQL Server, 이 브랜치 빌드):** 200,000행 테이블 넷을 셋씩 복사했다. 둘(p2, p3)은 `val`이 NOT NULL인 기존 대상 테이블이고 원본
  100,000번째 행의 `val`이 NULL이다.
  - 질문: 행을 넣다 난 오류마다 모델의 "Execution Error"(Stop / Retry / Skip / Skip All)가 뜬다. 두 Job이 거의 같이 실패하면 **두 질문이 겹쳐 뜬다**(모달 둘, 각각
    자기 테이블 이름). 다른 Job은 질문과 상관없이 계속한다(p1이 끝나고 그 Job이 p4를 가져감).
  - Stop(둘 다): p1·p4 성공 200,000, p2·p3 **오류**(각자 자기 테이블의 오류 글자), 대상 행 수 200,000 / 90,000 / 90,000 / 200,000(10,000행마다 커밋), 진행
    글자 "The transfer failed. 2 of 4 completed."
  - Skip(둘 다): 모두 성공, 행 수 200,000 / 199,999 / 199,999 / 200,000, 대상도 같다(실패한 행 하나만 건너뜀).
  - Cancel(질문이 뜨기 전): 처리 중이던 셋과 기다리던 p4가 모두 **취소됨**. Cancel 뒤에도 처리 중이던 묶음이 실패하면 모델이 같은 질문을 띄우고, 답할 때까지
    "취소하는 중"에 머문다. 질문이 떠 있을 때 Cancel하고 둘 다 Stop하면 넷 다 취소됨(넣은 행 110,000 / 90,000 / 90,000 / 0). 성공으로 끝난 행은 없었다.
  - 연결: 실행 중에는 PostgreSQL에 "Data transfer producer" 최대 3, SQL Server에 "Data transfer consumer" 최대 3. 매번 끝난 뒤 두 서버 모두 0이었다.
- **한계 (동시에 읽을 때):** 처리 중인 행의 메시지 칸은 바뀌지 않는다(모델이 Job마다 자기 모니터를 씀). 진행 글자는 모델의 영어 글자 "Performing data transfer in
  parallel"이다(`DTTaskHandlerTransfer`). 오류 질문은 테이블마다 따로 뜨고, Cancel은 떠 있는 질문을 닫지 않는다. 모델을 바꿔야 해서 고치지 않았다.
- **작업:** 모델이 `maxJobCount`로 저장한다. 저장된 작업을 열면 칸에 넣는다(`DataTransferExtractPage.setJobCount`).

### 대체 출력 폴더

- **화면:** 옵션 > 데이터 전송의 "출력 파일" 절 "대체 출력 폴더"(찾아보기, 안내 글자는 기본값인 임시 폴더). SWT `PrefPageDataTransfer`의 같은 칸이다.
  모델(`StreamTransferConsumer.makeOutputFile`)은 출력 폴더에 파일을 만들지 못하면(폴더는 있지만 쓸 수 없음) 이 폴더에 쓴다. 비우면 기본값으로 돌아간다.
  2026-12-27부터 직접 내보낼 때만 쓴다. 저장된 작업은 실패한다("실패한 내보내기는 다 된 것처럼 보이지 않음").
- 모델이 데이터 전송 번들 저장소(`DTActivator`)에서만 읽으므로 전역 페이지에만 둔다. 연결별 설정의 같은 페이지에는 없다(두면 효과가 없다).

## 좁은 마법사의 체크 상자 글 (2026-12-16, 결함 419)

- **증상:** 내보내기·테이블 복사 마법사의 원본 읽기 설정에서 "Read with a separate connection (not the session of the open query windows)"가 기본 크기에서도
  오른쪽 끝이 잘렸다. 최소 크기(720×480)에서는 같은 페이지의 가져온 행 줄, 보조 설명("rows per round trip to the server"), 로드 설정의 긴 체크 상자, 출력
  페이지(옆으로 스크롤됨)도 잘렸다. 한국어는 최소 크기에서 같았다.
- **원인:** 양식 줄(`DataTransferObjects.addRow`)의 체크 상자와 보조 설명은 한 줄 글이라 자기 글보다 좁아질 수 없다. 이름 없는 체크 상자는 이름 칸만큼
  들여 놓이므로 줄의 남은 폭이 글보다 좁으면 GridBag이 그 폭에 맞춰 글을 자른다. 출력 페이지는 스크롤 창의 내용이 보기 폭을 따르지 않아 양식이 한 줄 폭으로
  놓였다(줄을 바꾸는 안내도 한 줄로 늘어나 옆으로 스크롤).
- **고친 것:** 이름 없는 체크 상자는 상자와 글(`WrappingNote`, 공백에서만 줄 바꿈)로 놓는다(`DataTransferObjects.createCheckBoxRow`). 글은 상자의 글이
  있던 자리에서 시작하고, 자리가 모자라면 줄을 바꾼다. 글을 누르면 상자가 바뀌고, 상자를 끄면 글도 흐려지며, 상자의 도구 설명을 보이고, 상자는 그 글을
  접근성 이름으로 갖는다. 가져온 행 줄은 같은 줄에 행 수를 글 뒤에 둔다. 체크 상자·스피너 옆 보조 설명도 줄을 바꾼다(입력 칸·콤보 옆 설명은 그대로 한 줄,
  칸이 먼저 줄어듦). 출력 페이지의 스크롤 내용은 옵션 페이지처럼 보기 폭을 따른다(`OptionsDialog.PageView`). 테이블 복사의 로드 설정 페이지와
  가져온 행이 있는 원본 읽기 설정 페이지는 최소 크기에서 아래 체크 상자나 안내가 마법사 아래로 넘쳐 보이지 않았으므로(줄을 바꾸면 더 높아짐) 같은
  방법으로 스크롤한다.
- 테이블 매핑 단계의 비우기 체크 상자("Delete all rows of existing destination tables before copying")도 같은 원인으로 기본 크기에서 말줄임표로
  잘렸다(Choose Table…·Mapping Rules… 단추 옆). 이제 단추 위 자기 줄에 있다. 단추 옆에서 줄을 바꾸면 최소 크기에서 남은 폭이 좁아 네 줄이 되어
  자기 줄 하나보다 높았고, 자기 줄은 최소 크기에서도 영어·한국어 글이 한 줄로 들어간다. 그보다 좁으면 줄을 바꾼다(`createCheckBoxRow`).
- 같은 양식 줄을 쓰는 가져오기 마법사의 로드 설정과 매핑 규칙 대화상자의 체크 상자도 같은 방법으로 놓인다. 문구는 바꾸지 않았다.
- 매핑 규칙 대화상자는 크기가 560×330으로 정해져 있어 접힌 안내의 마지막 줄과 체크 상자 아래가 잘렸다(줄 바꿈 전에도 같음). 폭은 그대로 두고
  높이를 그 폭에서 놓은 줄들의 높이로 정한다(330보다 낮아지지 않음). `pack()`하는 다른 대화상자(열 값, 열 고르기, SQL 스크립트 작업)는 크기와
  줄 위치가 전과 같다.

## Excel에서 열기 (2026-12-19, 앱 변경 447)

결과 표 오른쪽 클릭 ▸ **Open in Excel**(한국어 "Excel에서 열기", Export to Excel (XLSX)… 다음). 결정 D29, P43([swt-parity-audit.md](swt-parity-audit.md)).
SWT Office 확장(`data.office.ui`의 `OpenSpreadsheetHandler`)의 명령이지만 그 확장은 SWT 제품 피처에 들어 있지 않았다.

- **쓰는 것:** Export to Excel (XLSX)…와 같은 쓰기(`ResultSetExport.writeXlsx`, 모델 XLSX 엔진 `DataExporterXLSX`)라 새 형식 코드는 없다.
  표가 가져온 행 전부(편집 중인 값 포함)이고 쿼리를 다시 실행하지 않는다. 최대 행 수에서 멈춘 결과는 가져온 행까지만 나간다. 선택은 보지 않는다
  (Export to Excel과 같음). 열 머리글을 넣고(엔진 기본값) 묻는 대화상자는 없다. 메뉴의 도구 설명이 "가져온 행"을 연다고 알린다.
- **파일:** 플랫폼 임시 폴더(`DBPPlatform.getTempFolder`: 시스템 임시 폴더 아래 `.chromite-temp\session-…`, 시스템 속성 `chromite.io.tmpdir`로 바꿈)의
  `office-files\Results-<yyyyMMdd-HHmmss>.xlsx`. 같은 초에 또 열면 `-2`, `-3`을 붙인다. 이름이 매번 다른 이유: 엑셀은 이름이 같은 통합 문서 둘을 함께 열지 못한다.
- **열기:** `Desktop.open`이 운영체제가 .xlsx에 연결한 앱(엑셀이 아니어도 됨)에 넘긴다. 앱이 뜨는 동안 화면이 멈추지 않도록 따로 스레드에서 부른다
  (외부 편집기와 같음). 파일을 여는 기능이 없는 플랫폼(`Desktop.Action.OPEN` 없음)에서는 항목이 숨는다(Open Containing Folder와 같은 규칙).
- **열지 못할 때:** .xlsx에 연결된 앱이 없거나 앱이 뜨지 않으면 파일을 바로 지우고 오류 창(제목 Open in Excel, "Can't open <파일 이름> with the default
  application for .xlsx files"와 운영체제의 이유)을 보인다. 쓰기에 실패하면 내보내기처럼 쓰다 만 파일을 지우고 오류 창을 보인다.
- **지우기:** 앱이 열고 있는 파일은 지울 수 없으므로 Chromite가 끝날 때 지운다. 세션 임시 폴더를 통째로 지우고(`BasePlatformImpl.dispose`, 파일에도
  `deleteOnExit`), 그때 앱이 아직 열고 있어 남은 폴더는 다음에 시작한 Chromite가 임시 폴더를 처음 쓸 때 지운다(`BasePlatformImpl.cleanupAbandonedTempFolders`,
  그때도 열려 있으면 그다음에).
- **SWT와 다른 것:** SWT는 쿼리를 다시 실행해 썼고(가져온 행 정책), 두 행 이상을 고르면 고른 행·열만 썼다. 파일 이름은 결과 이름과 시각이었다.
  여기서는 Export to Excel과 같은 가져온 행 규칙을 따른다.

### 확인 (2026-12-19, `chromite/port-open-results-in-excel`)

- 시험 도구가 `Desktop`의 플랫폼 연결 객체를 바꿔 `open` 호출을 받아 적었다. 그래서 실제 앱은 뜨지 않았다(이 PC는 .xlsx가 엑셀에 연결되어 있음).
- SQLite 파일의 결과(25행: 정수, 실수, 한글 글자, NULL, `=1+1` 글자)에서 메뉴로 열었다(한국어·영어). `open`은 임시 폴더 `office-files`의
  `Results-<시각>.xlsx`를 받았다. 통합 문서를 풀어 읽은 시트는 머리글 한 줄과 25행이고(숫자는 숫자 칸, NULL은 빈 칸, `=1+1`은 글자 칸),
  같은 결과를 Export to Excel (XLSX)…로 저장한 파일과 시트 내용이 같았다. 두 번 열면 두 파일이 생겼다.
- 연결된 앱 없음: 같은 도구가 Windows가 그때 주는 오류(`No application is associated with the specified file for this operation.`)를 돌려주게 했다.
  오류 창(위 문구와 운영체제의 이유)이 뜨고 파일은 지워졌다. `OPEN`이 없는 플랫폼으로 바꾸고 다시 실행하면 메뉴에 항목이 없었다.
- 지우기: 파일 하나를 다른 프로세스가 연 채로 Chromite를 끝내자 그 파일과 폴더만 남고 나머지는 지워졌다. 다음 시작 뒤 임시 폴더를 처음 쓸 때 남은 폴더가 지워졌다.
- 날짜 열이 날짜 칸이 되는 것은 이번에 보지 않았다(SQLite 날짜는 글자로 읽힘). 쓰기는 Export to Excel과 같은 코드다.

## 중복 키일 때 갱신 (2026-12-19, 결함 477)

로드 설정의 "중복 키일 때"가 PostgreSQL `ON CONFLICT DO UPDATE SET`이나 MySQL·MariaDB `ON DUPLICATE KEY UPDATE`인 경우. 여러 행 INSERT는 아래
"여러 행 INSERT(결함 482)".

- **증상:** 원본 값이 NULL인 serial·identity·AUTO_INCREMENT 열이 있으면 충돌한 기존 행의 그 열이 새 시퀀스 값으로 바뀌었다(PostgreSQL seq_no·rid 1→3,
  MySQL id 1→3). GENERATED ALWAYS identity나 생성 열이 있으면 충돌 없는 행까지 모든 행이 실패했다(PostgreSQL 428C9 "column … can only be updated to
  DEFAULT", MySQL 3105 "The value specified for generated column … is not allowed").
- **근본 원인:** `ExecuteInsertBatchImpl.prepareQueryForStatement`는 한 행씩 넣을 때 값이 NULL인 열을 INSERT 열 목록에서 빼서 데이터베이스가 기본값을 쓰게
  하면서, 갱신 절(`DBDInsertReplaceMethod.getTrailingClause`)에는 모든 열을 넘겼다. 갱신 절의 `EXCLUDED.col`·`VALUES(col)`은 목록에서 뺀 열이면 새 행에
  만든 값이다. 열 목록을 쓰는 방법은 `PostgreInsertReplaceMethod`(DO UPDATE)와 `MySQLInsertReplaceMethodUpdate`뿐이다(`REPLACE INTO`, `INSERT IGNORE`,
  `DO NOTHING`, Firebird·Altibase `UPDATE OR INSERT`, SQLite, Oracle 힌트는 열을 보지 않음). 그래서 모델 한 곳에서 고쳤다.
- **고친 것:** 갱신 절에 넘기는 열에서 INSERT가 뺀 열 가운데 데이터베이스가 값을 만드는 열(`isAutoGenerated` 또는 `DBExecUtils.isGeneratedAlways`:
  identity, serial·`nextval` 기본값, AUTO_INCREMENT, 생성 열)을 뺀다. 충돌한 행의 그 열은 그대로다.
- **고르지 않은 것:** 탐색기 틀(결함 475)처럼 INSERT 열 목록에 있는 열만 갱신하면 보통 열(원본 NULL)이 충돌한 행에서 바뀌지 않는다. 지금은 그 열이 새 행과 같은 값이
  되고(2026-12-29부터 NULL, 전에는 열의 기본값: 아래 "기본값이 있는 열의 NULL"), 여러 행 INSERT도 그 열을 덮어쓴다. 원본의 NULL이 기존 값을 지우지 않게 바꾸는 것은 이
  결함이 아닌 동작 변경이라 넣지 않았다.
- **바뀌지 않는 것:** 충돌이 없을 때 넣는 행(INSERT 열 목록은 그대로), 결과 표 "SQL 생성"의 중복 키 INSERT(`SQLGeneratorInsertReplaceFromData`, 다른 길).
- 한 행씩과 여러 행이 원본 NULL을 다르게 쓰던 것(기본값과 NULL)은 작업 1191에서 고쳤다. 아래 "기본값이 있는 열의 NULL".

### 확인 (2026-12-19, `chromite/defect-477-transfer-conflict-placeholder`)

전 = 바탕 `a72bc29ade` 빌드, 후 = 이 브랜치 빌드. 사설 작업 공간·설정·데이터 폴더, 앱 안 테스트 에이전트, 영어·150 %. PostgreSQL 17과 MySQL 시험용
데이터베이스에서 테이블 복사 마법사(한 행씩, 쿼리 관리자 기록)로 같은 DB의 원본을 넣고, 매번 두 번째 연결로 대상을 되돌린 뒤 행을 읽었다. 대상 `tgt`는
키 `code`, serial `seq_no`, 기본값 `note`, `val`, `memo`, identity `rid`(MySQL은 AUTO_INCREMENT `id`), 기존 행 A·B. 원본은 A(seq_no·note·memo·rid NULL),
B(모든 값), C(새 행). `tgt2`는 ALWAYS identity와 생성 열.

| 경우 | 전 | 후 |
|---|---|---|
| PostgreSQL `tgt` | A의 seq_no 1→3, rid 1→3, note→`dflt`, memo→NULL | A의 seq_no·rid 1 그대로, note `dflt`, memo NULL, val 10. B·C는 전과 같음 |
| PostgreSQL `tgt2` | 모든 행 428C9, 취소 | 성공: A val 10·g2 20, C 넣음 |
| PostgreSQL 여러 행 | `(code,seq_no,…,rid) VALUES (…),(…)`, A 5/NULL/10/NULL/6 | 같은 글과 행 |
| PostgreSQL `DO NOTHING` | — | A·B 그대로, C 넣음 |
| MySQL `tgt` | A의 id 1→3, note→`dflt`, memo→NULL | A의 id 1 그대로, note `dflt`, memo NULL. B id 77, C id 78 |
| MySQL `tgt2` | 모든 행 3105, 취소 | 성공: A val 10·g 20, C 넣음 |
| MySQL 여러 행 | `id=VALUES(id)`, A id 3, note NULL | 같은 글과 행(위 "남은 것") |

- 후의 한 행씩 글: PostgreSQL `INSERT INTO public.tgt (code,val) VALUES ('A',10) ON CONFLICT (code) DO UPDATE SET code=EXCLUDED.code, note=EXCLUDED.note,
  val=EXCLUDED.val, memo=EXCLUDED.memo`, MySQL `… ON DUPLICATE KEY UPDATE code=VALUES(code),note=VALUES(note),val=VALUES(val),memo=VALUES(memo)`. 모든 값이
  있는 B는 전처럼 모든 열을 갱신한다. 연결을 끊고 다시 연결한 뒤에도 같은 글과 행. 끝난 뒤 데이터베이스를 지우고 카탈로그로 확인했다.

### 여러 행 INSERT (2026-12-19, 결함 482)

- **증상:** MySQL·MariaDB에서 원본 값이 NULL인 AUTO_INCREMENT 열이 있으면 충돌한 기존 행의 번호가 새 값으로 바뀌었다(id 1→3). PostgreSQL에서는 원본 NULL인
  `nextval` 기본값 열(NULL 허용)이 충돌한 행에서 NULL로 바뀌었다(한 행씩은 그대로).
- **근본 원인:** 여러 행 INSERT(`ExecuteBatchWithMultipleInsert`)는 문장 하나에 열 목록 하나와 갱신 절 하나를 쓴다. 그래서 NULL인 열을 행마다 뺄 수 없어
  모든 열을 쓰고 NULL을 그대로 보내며, 위 고친 것(INSERT가 뺀 열)은 이 길에 해당하지 않았다. MySQL은 AUTO_INCREMENT 열에 온 NULL 대신 새 번호를 만들고
  `VALUES(id)`가 그 번호라 `id=VALUES(id)`가 충돌한 행의 번호를 바꾼다(두 번째 연결에서 같은 문장으로 확인).
- **고친 것:** `ExecuteInsertBatchImpl.prepareQueryForStatement`가 여러 행 문장이면 그 문장의 어느 행이든 NULL을 보내는 열 가운데 데이터베이스가 값을 만드는 열
  (위와 같은 판단)을 갱신 절에서 뺀다. 충돌한 행의 그 열은 그대로다.
- **고른 것:** NULL을 보낼 때만 뺀다(문장 단위). 언제나 빼면 원본이 값을 준 경우(B id 77)까지 충돌한 행의 번호를 원본 값으로 바꾸지 않게 되어 한 행씩·지금의
  여러 행과 달라진다. 갱신 절이 문장의 모든 행에 하나라서 행마다 다르게 할 수 없다: NULL인 행과 같은 문장에 든 값이 있는 행도 그 열을 바꾸지 않는다(B id 2
  그대로). 어느 행도 NULL을 보내지 않는 문장은 전과 같은 글이다.
- **바뀌지 않는 것:** INSERT 열 목록과 값, 충돌이 없을 때 넣는 행, NULL을 보내지 않는 문장, 한 행씩 넣기. 확장 플러그인(`MySQLInsertReplaceMethodUpdate`,
  `PostgreInsertReplaceMethod`)은 고치지 않았다.
- **그 뒤(2026-12-29, 작업 1228):** 문장 하나에는 빼는 열이 같은 행만 들어가고, 여러 행도 그런 열을 뺀다. 그래서 값이 있는 행(B)은 전처럼 번호를 바꾼다. 아래 "여러 행 INSERT와 NULL".
- **그때 남긴 것(작업 1228에서 고침):** 여러 행 INSERT는 원본 NULL을 모든 열에 그대로 썼다. 한 행씩은 NULL을 받지 않거나 데이터베이스가 값을 만드는 열만 뺀다("기본값이 있는 열의 NULL"). 그래서 여러
  행에서 PostgreSQL serial·identity에 NULL을 보내면 23502(NOT NULL)로, ALWAYS identity·생성 열에 값을 보내면 PostgreSQL 428C9·MySQL 3105로 문장 전체가 실패한다.
  NULL 대신 `DEFAULT`를 쓰면 충돌이 없을 때 넣는 행이 바뀌므로 이 결함에서 고치지 않았다.

#### 확인 (2026-12-19, `chromite/defect-482-transfer-multirow-conflict`)

전 = 바탕 `4d23bb84d4` 빌드, 후 = 이 브랜치 빌드. 사설 작업 공간·설정·데이터 폴더, 앱 안 테스트 에이전트, 영어·150 %. 위 결함 477 확인과 같은 방법(테이블
복사 마법사, 쿼리 관리자 기록, 매번 두 번째 연결로 대상을 되돌린 뒤 행을 읽음), 여러 행 INSERT(문장당 100행, `src4`만 2행). MySQL 8.4 `tgt`: AUTO_INCREMENT
`id`, 키 `code`, 기본값 `note`, 기존 행 A(id 1)·B(id 2). 원본 `src` A(id NULL)·B(id 77)·C(id NULL, 새 행), `srcv` B(77)·D(99), `src4` B·D·A·C.
PostgreSQL 17 `tgt`: 키 `code`, serial `seq_no`, 기본값 `note`, identity `rid`, NULL 허용 `nextval` 기본값 `nx`, 기존 행 A(nx 100)·B(nx 101). 원본 `src`는
seq_no·rid가 있고 A·C의 nx NULL, `srcn`은 A·C의 seq_no·rid·nx NULL. `tgt2`는 생성 열(PostgreSQL은 ALWAYS identity도).

| 경우 | 전 | 후 |
|---|---|---|
| MySQL `src` | `id=VALUES(id)` 포함, A id 1→3, B 77, C 4 | 갱신 절에 id 없음, A id 1 그대로, B id 2 그대로(같은 문장), C 3. 다른 열은 전과 같음 |
| MySQL `src4`, 문장당 2행 | 두 문장 모두 `id=VALUES(id)`, B 77, D 99, A 1→100, C 101 | 첫 문장(B·D, NULL 없음)은 전과 같은 글로 B 77, D 99. 둘째 문장(A·C)은 id 없음, A 1 그대로, C 100 |
| MySQL `srcv`(NULL 없음) | B 77, D 99 | 같은 글과 행 |
| MySQL `tgt2` | 3105, 멈춤 | 갱신 절에서 g가 빠졌지만 INSERT가 g에 NULL을 써서 같은 3105(위 "남은 것") |
| MySQL 한 행씩 | A id 1·note `dflt`, B 77, C 78 | 같은 글과 행 |
| PostgreSQL `src` | `nx=EXCLUDED.nx` 포함, A nx 100→NULL, B nx 99 | 갱신 절에 nx 없음, A nx 100 그대로, B nx 101 그대로(같은 문장). C nx NULL(새 행, 전과 같음) |
| PostgreSQL `srcn` | 23502, 멈춤 | 같은 23502(위 "남은 것") |
| PostgreSQL `srcv`(NULL 없음) | B 77/88/99, D 넣음 | 같은 글과 행 |
| PostgreSQL `tgt2` | 428C9, 멈춤 | 같은 428C9 |
| PostgreSQL 한 행씩 `src`·`srcn` | `src` A seq_no 5·rid 6(원본 값)·nx 100, `srcn` A seq_no·rid 1·nx 100 | 같은 글과 행 |

- 연결을 끊고 다시 연결한 뒤 MySQL·PostgreSQL `src`를 다시 넣어도 같은 글과 행. 끝난 뒤 시험용 데이터베이스를 지우고 카탈로그로 확인했다.

## 여러 행 INSERT를 쓰지 않는 대상 (2026-12-29, 작업 1075)

- 증상(26.5.1까지): 테이블 복사와 파일 가져오기에서 Oracle 같은 대상에 "여러 행 INSERT 문 사용"을 켜면 요약은 "INSERT마다 500행"이라고 했지만 한 행씩 넣었다.
- 원인: 넣는 코드(`JDBCTable.insertData`)는 방언이 `MultiValueInsertMode.GROUP_ROWS`라고 답할 때만 여러 행을 쓴다. 화면은 그것을 묻지 않았다.
- 고친 것: 화면도 같은 답을 본다(`DataTransferObjects.acceptsMultiRowInsert`). 쓰지 않는 대상이면 칸을 끄고 도구 설명에 까닭을 적으며, 요약에도 쓰지 않는다.
- 저장된 작업: 실행은 전과 같다. 그런 대상의 작업을 열어 다시 저장해도 저장된 값은 그대로다. 대상을 여러 행을 쓰는 데이터베이스로 바꾸면 칸이 저장된 값으로 돌아온다.
- "여러 행 INSERT 문에 값을 직접 쓰기"는 한 행씩 넣을 때도 값을 문장에 쓴다. 그래서 켠 채로 저장된 작업에서는 그런 대상이어도 끌 수 있게 두고 요약에 적는다.
- 여러 행을 받는 데이터베이스인데 방언이 그렇게 답하지 않는 곳은 늘리지 않았다.

## 여러 행 INSERT의 문장당 행 수 (2026-12-19, 결함 484)

- **증상:** 테이블 복사·가져오기에서 여러 행 INSERT를 켜면 문장 하나가 "문장당 행 수"보다 한 행 많을 수 있었다(문장당 1행에 3행이면 1, 2행, 문장당 2행에
  5행이면 2, 3행, 문장당 10행에 21행이면 10, 11행). 행은 모두 한 번씩 들어갔지만 문장이 서버의 매개 변수 한도를 넘을 수 있었다. SQL Server에서 열 200개,
  문장당 10행(2,000개)이면 마지막 문장이 11행(2,200개)이라 8003("too many parameters", 한도 2100)으로 넣기 전체가 실패했다.
- **근본 원인:** `ExecuteBatchWithMultipleInsert.processBatch`가 문장을 행 번호가 문장당 행 수의 배수일 때(`i % size == 0`) 끊고, 실행의 마지막 행은 쌓인
  행에 붙여 실행했다. 그래서 실행의 마지막 행 번호가 배수이면 앞 문장의 행(이미 문장당 행 수만큼)에 마지막 행이 더해졌다. 소비자(`DatabaseTransferConsumer.insertBatch`)는
  커밋 간격마다 그때까지 쌓인 행으로 이 메서드를 부르므로, 커밋 간격(일괄 처리 크기)이 문장당 행 수의 배수보다 1 많을 때마다 모든 커밋 묶음에서 일어났다
  (커밋 3행·문장당 2행이면 3, 3, 1행). 다시 시도 뒤(이미 실행한 행부터)에는 경계가 배수에 맞춰져 첫 문장이 짧았다(코드로 확인).
- **고친 것:** 문장의 행 수를 그 문장의 첫 행부터 센다. 행을 쌓고, 문장당 행 수에 이르거나 실행의 마지막 행이면 실행한다. 그래서 커밋 묶음마다 문장당 행 수만큼의
  문장과 나머지 한 문장이 되고, 다시 시도도 실패한 문장의 첫 행부터 같은 크기로 나눈다. 실패한 범위 기록(위 "연결이 끊긴 넣기")은 그대로 실행 중인 문장의 행이다.
  문장당 행 수가 1보다 작으면(손으로 고친 작업뿐, 화면의 최소는 2) 1로 본다. 전에는 0이면 0으로 나누기 오류로 넣기가 실패했다(코드로 확인).
- **바뀌지 않는 것:** 넣는 행과 값, 문장의 글(열 목록, 중복 키 절), 커밋 간격, 한 행씩 넣기(`ExecuteBatchImpl`), 대량 로드.

### 확인 (2026-12-19, `chromite/defect-484-multirow-batch-size`)

전 = 바탕 `7b259e7bec` 빌드, 후 = 이 브랜치 빌드. 사설 작업 공간·설정·데이터 폴더, 앱 안 테스트 에이전트, 영어·150 %. Tasks ▸ Copy Tables로 원본 `src_N`(N행,
`k` 1..N)을 빈 기존 테이블 `tgt`에 복사했고, 문장의 행 수는 쿼리 관리자 기록(로드 설정 "Record the INSERT statements in Query Manager")의 INSERT 문장에서 셌다.
매번 두 번째 연결로 `tgt`를 비우고, 끝난 뒤 행 수·서로 다른 `k` 수·최소·최대·합·값 일치를 읽었다. 문장당 1행은 화면 최소(2) 아래라 테스트 에이전트가 칸 값을 넣었다.

| 경우(행, 문장당, 커밋 간격) | 전: 문장의 행 수 | 후: 문장의 행 수 |
|---|---|---|
| PostgreSQL·MySQL 3, 1, 10000 | 1, 2 | 1, 1, 1 |
| PostgreSQL 4, 2 / 6, 2 / 7, 2 | | 2, 2 / 2, 2, 2 / 2, 2, 2, 1 |
| PostgreSQL·MySQL 5, 2, 10000 | 2, 3 | 2, 2, 1 |
| PostgreSQL 6, 3 / 8, 3 | | 3, 3 / 3, 3, 2 |
| PostgreSQL 7, 3, 10000 | 3, 4 | 3, 3, 1 |
| PostgreSQL 19, 10 / 20, 10 | | 10, 9 / 10, 10 |
| PostgreSQL·MySQL 21, 10, 10000 | 10, 11 | 10, 10, 1 |
| PostgreSQL·MySQL 7, 2, 3 | 3, 3, 1 | 2, 1, 2, 1, 1 |
| PostgreSQL 9, 3, 4 | 4, 4, 1 | 3, 1, 3, 1, 1 |
| PostgreSQL 11, 3, 5 / 21, 3, 7 | | 3, 2, 3, 2, 1 / (3, 3, 1)×3 |
| PostgreSQL·MySQL 9, 10, 4 (커밋 간격이 더 작음) | | 4, 4, 1 |
| SQL Server 열 200개, 21, 10 | 10, 11 → 8003, 0행 | 10, 10, 1, 21행 |

- 후의 모든 경우에 대상 행 수 = 서로 다른 `k` 수 = N, 최소 1·최대 N·합 N(N+1)/2, 중복 0, 값이 모두 원본과 같다. 전에도 SQL Server 말고는 행이 모두 한 번씩 들어갔다.
  MySQL은 6, 2 / 7, 3 / 8, 3 / 20, 10 / 9, 3, 4도 PostgreSQL과 같은 행 수다.
- 한 행씩(여러 행 INSERT 끔, 7행, 커밋 3): PostgreSQL·MySQL 모두 7행, JDBC 일괄 실행 3번(3, 3, 1행).
- 연결 세 개를 끊고 다시 연결한 뒤 PostgreSQL 21, 10과 MySQL 5, 2를 다시 넣어도 10, 10, 1 / 2, 2, 1과 같은 행. 끝난 뒤 시험용 데이터베이스를 지우고 카탈로그로 확인했다.

## 엑셀 칸 한도 (2026-12-21, 결함 659·663)

- **한도:** 엑셀 칸 하나는 32,767자(UTF-16 단위)까지다. Apache POI는 더 긴 글을 거절한다("The maximum length of cell contents (text) is 32767
  characters"). 그래서 XLSX 내보내기(`DataExporterXLSX`, `data.office`)는 더 긴 칸 글을 32,767자로 잘라 쓴다. 이것은 피할 수 없다.
- **거치는 칸:** 이 내보내기가 쓰는 모든 글 칸이 같은 한도를 거친다(결함 663).
  - 데이터 칸: 문자열 값, 글 LOB, 형식 설정의 NULL 글·참/거짓 글, 1900년 전 날짜를 날짜 형식으로 쓴 글.
  - 머리글 칸: 열 이름(Header format이 label·both), 열 설명(description·both). 열 설명은 테이블 열의 주석이다.
  - SQL 시트 칸: Export SQL을 켜면 다음 시트에 쓰는 원본 SQL(Split SQL Text를 켜면 줄마다 한 칸).
  - 한도를 넘을 수 없는 칸(행 번호, NULL·BINARY 표시, 숫자, 날짜)은 그대로 쓴다. 시트 이름은 따로 31자로 줄인다(`WorksheetUtils`).
- **증상(결함 663, 고치기 전):** 데이터 칸만 한도를 거쳤다. 열 설명이나 열 이름이 32,767자를 넘으면 POI가 첫 행을 쓸 때 거절해 내보내기가 실패했다
  ("Error while exporting table row The maximum length of cell contents (text) is 32767 characters"). SQL이 32,767자를 넘으면(Split SQL Text면 한 줄이)
  `dispose`가 예외를 잡아 로그에 "Dispose error"만 남기고, 파일의 SQL 시트는 그 칸부터 비어 있었다(내보내기는 성공으로 보임).
- **증상(고치기 전):** 잘린 것을 사용자에게 알리지 않았다(로그에 칸마다 경고 한 줄만). 그리고 `CommonUtils.truncateString`으로 32,767자째에서 잘라
  그 자리가 두 반쪽 문자(이모지 등)의 앞 반쪽이면 반쪽만 남았고, 파일의 UTF-8은 그것을 `?`로 썼다.
- **고친 것(사용자 결정 2026-12-21: 글자 단위로 자르고 알린다):**
  - 자르기는 `GeneralUtils.truncateText`로 두 반쪽 문자를 가르지 않는다(쌍 사이면 32,766자).
  - 자른 칸을 종류별로 세어, 행을 다 쓴 뒤(`exportFooter`) 경고 알림 하나로 알린다: 제목 "Excel Cells Cut"(한국어 "Excel 칸 잘림"), 글 "파일 이름:
    cells cut to 32,767 characters, the most an Excel cell holds: 종류들. CSV or TXT keeps the whole text."(문구 `DTMessages.data_exporter_xlsx_cells_cut*`).
    종류는 자른 칸이 있는 것만 쉼표로 잇는다: "data 수 (first: row 행, column 열)"(데이터 칸, 첫 칸의 데이터 행 번호와 열 이름), "header 수", "SQL text 수".
    한국어는 "데이터 1개(첫 칸: 2행, txt 열), 머리글 1개, SQL 글 1개". 첫 칸의 열 이름은 100자까지 쓰고 더 길면 잘라 "…"를 붙인다(열 이름도 칸 글만큼
    길 수 있다: SQLite에서 별칭 없는 식 열의 이름은 식의 글이다). SQL 시트는 알림 뒤의 `dispose`에서 쓰므로, `exportFooter`가 같은 글
    (`getSqlSheetTexts`)로 자를 칸을 미리 센다. 알리는 길은 넣기 롤백 알림과 같은 `DBPPlatformUI.showWarningNotification`(메인 창 오른쪽 아래의
    경고 알림, 로그에도 한 줄)이다. 내보내기 쪽에서 마법사로 결과를 넘기는 길은 없고 모델 코드가 사용자에게 알리는 길은 이것이라, 내보내기 마법사, 저장된
    작업, 결과 표의 Export to Excel (XLSX)…·Open in Excel이 모두 같은 알림을 낸다. 실패·취소한 내보내기는 `exportFooter`를 부르지 않으므로 알리지 않는다.
  - 칸마다 쓰던 로그 경고는 지웠다(알림이 같은 내용을 한 줄로 로그에 남긴다).
- **같은 원인의 다른 곳:** Agent의 `exportData` XLSX도 데이터 칸과 머리글 칸(열 이름)을 같은 한도로 자르고 결과 JSON으로 알린다([ai-agent.md](ai-agent.md)
  "모델에 가지 않는 글의 자르기"). CSV·TXT(최대 열 길이 기본 0 = 제한 없음)·JSON은 자르지 않는다.

### 확인 (2026-12-21, `chromite/defect-659-excel-cell-cut-notice`)

이 브랜치 빌드, 사설 작업 공간·설정·데이터 폴더, 앱 안 테스트 에이전트, 150 %, 한국어와 영어. 시험용 SQLite 파일의 표 `chr_659_cut`(끝에 파일째 지움):
1행 `txt` = `a` 32,766자 + U+1F600 + `z` 100자(32,767자째가 쌍의 앞 반쪽), 2행 `memo` = `c` 32,765자 + U+1F600 + `d`, 3행 `txt` = `b` 40,000자.
표의 Export Data 마법사 ▸ XLSX ▸ 마침.

- 진행 페이지: 성공, 3행. 메인 창에 경고 알림 "Excel 칸 잘림 / chr_659_cut.xlsx: Excel 칸 한도인 32,767자로 자른 칸 3개(첫 칸: 1행, txt 열). CSV나 TXT는 글
  전체를 씁니다."(영어로 다시 시작해서는 "Excel Cells Cut" 문구). 같은 줄이 작업 공간 로그에 경고로 남았다.
- 파일을 POI로 다시 읽음: 1행 `txt` 32,766자(`a`만), 2행 `memo` 32,767자(끝이 U+1F600), 3행 `txt` 32,767자, 짧은 칸은 그대로, 반쪽·`?` 없음.
  고치기 전의 자르기(32,767자째에서 `substring`)로 1행 `txt`를 같은 방법으로 쓰면 32,767자이고 끝이 `?`다.
- 같은 표를 CSV로 내보내면 알림이 없고, 칸은 UTF-16 32,868자·32,768자·40,000자로 원래 값 그대로다.
- 마법사는 끝난 뒤에도 열려 있고 알림은 메인 창에 뜬다. 새 작업 공간의 기본 메인 창(1280×800)에서는 가운데의 마법사(860×600)가 알림의 왼쪽 위 일부를
  가린다(메인 창이 넓으면 가리지 않는다).

### 확인 (2026-12-21, `chromite/defect-663-xlsx-other-cells-limit`)

고치기 전(`origin/command` b4c5f89b26)과 고친 뒤 빌드에서 같은 내보내기를 했다. 사설 작업 공간·설정·데이터 폴더, 앱 안 테스트 에이전트, 한국어(마지막 경우는
영어로도). 쿼리는 `@export` 명령과 같은 길(`DataExportWizard.openForExportCommand`, 형식 XLSX)로 마법사를 열어 마침. 시험용 SQLite 파일의 표 `chr_663_t`
(2행 `txt` = `a` 32,766자 + U+1F600 + `z` 100자)와 PostgreSQL 17의 시험 스키마 `chr_663`(표 `chr_663_desc`, `txt` 열 주석 = `d` 32,766자 + U+1F600 +
`e` 100자). 둘 다 끝에 지웠고 PostgreSQL은 카탈로그로 0개를 확인했다. 32,767자째는 모두 쌍의 앞 반쪽이다. 파일은 POI로 다시 읽었다.

| 경우 | 고치기 전 | 고친 뒤 |
|---|---|---|
| Export SQL, 32,869자 SQL 한 줄 | 성공으로 끝남. SQL 시트 A1이 빈 칸, 로그에 "Dispose error", 알림 없음 | SQL 시트 A1 32,766자(반쪽 없음), 알림 "SQL 글 1개" |
| Export SQL + Split SQL Text, 셋째 줄이 32,869자 | SQL 시트 A1·A2는 쓰고 A3이 빈 칸, 로그에 "Dispose error" | A3 32,766자, 알림 "SQL 글 1개" |
| 열 이름(별칭)이 32,866자, Header format label | 실패: "Error while exporting table row The maximum length of cell contents (text) is 32767 characters" | 성공, 머리글 A1 32,766자, 알림 "머리글 1개" |
| PostgreSQL 열 주석 32,868자, Header format both | 같은 오류로 실패 | 성공, 설명 행 B2 32,766자, 데이터 2행 그대로, 알림 "머리글 1개" |
| 위 셋을 한 번에(긴 별칭, 2행 `txt` 잘림, 72,931자 SQL) | (해당 없음) | 알림 "c5.xlsx: Excel 칸 한도인 32,767자로 자른 칸: 데이터 1개(첫 칸: 2행, txt 열), 머리글 1개, SQL 글 1개. CSV나 TXT는 글 전체를 씁니다." 영어는 "... holds: data 1 (first: row 2, column txt), header 1, SQL text 1. ..." |
| 짧은 SQL, Export SQL | 알림 없음, SQL 시트 42자 | 같음 |

- 고친 뒤 작업 공간 로그에는 알림 줄(경고)만 있고 "Dispose error"나 칸 길이 오류는 없다.

## 새 열의 문자 집합과 정렬 규칙 (2026-12-27, 작업 885)

- 증상: MySQL·MariaDB에서 `utf8mb4` 열을 `latin1` 데이터베이스로 복사하면 새 열이 대상의 기본값(`latin1`)이 되었다.
  - `ENUM('가','b')`는 `enum('?','b')`로 만들어지고 `가`가 `?`로 저장되었다. 엄격 모드에서도 복사는 성공으로 나왔다. 그런 값이 둘이면 CREATE가 거부되었다.
  - `VARCHAR`·`TEXT`의 `가`는 거부되어(1366) 빈 테이블만 남았다. 이미 있는 테이블에 더한 열도 같다.
  - `utf8mb4_bin` 열은 대소문자를 가리지 않게 되어, 기본 키면 `a`와 `A`가 중복으로 거부되고(1062) 아니면 알리지 않고 바뀌었다.
- 원인: 원본의 정렬 규칙은 대상이 `DBSCollationProvider`일 때만 옮겼는데 그것은 SQL Server뿐이다. SQL Server의 길은 바꾸지 않았다.
- 고침: 그것이 아닌 대상은 원본과 데이터 소스 클래스가 같으면 원본의 정렬 규칙을 새 열에 준다(`DatabaseMappingAttribute.getSameTypeCollation`).
  대상에 없는 이름은 새 열이 같은 문자 집합의 기본값으로 바꾼다([schema-compare.md](schema-compare.md) "열의 문자 집합과 정렬 규칙").
  - 클래스가 같은 것은 `mysql` 데이터 소스의 드라이버다: MySQL, MySQL 5 (Legacy), MySQL (Old), NDB Cluster, MariaDB. TiDB·OceanBase·StarRocks 드라이버는 자기 클래스를
    쓴다. MySQL 드라이버로 연결한 TiDB·Doris 같은 서버는 구별되지 않고, 시험하지 못했다.
  - PostgreSQL의 `text`·`varchar` 열과 SQLite의 `TEXT`·`VARCHAR`·`CHAR` 열도 원본의 것을 갖는다(작업 884). PostgreSQL의 `char(n)`과 배열 열은 대상의 기본값이다.
  - MySQL에 `DBSCollationProvider`를 만들지 않은 이유: 스키마 비교가 그것을 보고 SQL Server처럼 "기본값과 다를 때만" 쓰게 된다.
  - 문자 집합을 쓸 수 있는 형식에만 준다. 마법사에서 형식을 `uuid`로 바꾼 열에 쓰면 MariaDB가 거부한다(1064).
- 새 테이블의 문자 집합이나 정렬 규칙을 마법사의 테이블 속성에서 고르면 그것이 이긴다. 열에는 따로 쓰지 않아 테이블을 따른다. 둘 중 하나만 골라도 같다.
  - 매핑에는 사용자가 바꾼 속성만 들어 있으므로(저장한 작업은 `changedProperties`) 그 안의 `charset`, `collation`으로 안다. 새 테이블이 스스로 가진 값은 거기에 없다.
- 달라지는 점: `latin1` 테이블을 `utf8mb4` 데이터베이스로 복사하면 열이 `latin1`로 남는다. 전에는 `utf8mb4`가 되었다. 복사가 키가 받는 값을 바꾸면 안 되고,
  긴 `latin1` 키는 `utf8mb4`로 만들 수도 없다(`VARCHAR(1000)` 키는 1071). SQL Server도 이렇게 복사한다. `utf8mb4`로 바꾸려면 테이블 속성에서 문자 집합을 고른다.
- 남은 것
  - 다른 종류 DB에서 오면 대상의 기본값이다. 담지 못하는 글은 서버가 거부하고, 테이블 속성에서 문자 집합을 고르면 된다.
  - 대상에 문자 집합이 없거나(MariaDB의 `gb18030`) 테이블 속성에서 좁은 문자 집합을 고르면 ENUM·SET 값이 여전히 `?`가 될 수 있다. 만들기 전에 값을 확인하는 것은 따로 다룬다.
  - SQL Server는 대상 서버가 모르는 정렬 규칙이면 알리지 않고 대상의 기본값을 쓴다.
- 확인: MySQL 8.4와 MariaDB 11.8의 네 방향에서 `VARCHAR`·`TEXT`·값이 둘인 ENUM·SET·`utf8mb4_bin` 기본 키를, 각 서버 안에서 값이 하나인 ENUM, 기존 테이블에 더한 열,
  `latin1` `VARCHAR(1000)` 키를 복사했다. 모두 복사되고 바이트가 같다. 테이블 속성(문자 집합만, 정렬 규칙만)은 마법사의 코드와 저장한 작업에서 확인했다.
  SQL Server와 주고받는 다섯 방향은 전과 같다.

## 고유 키를 어기는 행만 건너뛰기 (2026-12-27, 작업 915)

- 증상: "고유 키를 어기는 행은 건너뛰기"를 켠 넣기가 NOT NULL, CHECK, 외래 키를 어긴 행도 말없이 버리고 성공으로 끝났다. 버린 행의 수도 알리지 않았다.
- 원인: 건너뛸지는 오류의 종류 `UNIQUE_KEY_VIOLATION`(`DBPErrorAssistant`)으로 정한다. `JDBCDataSource.discoverErrorType`은 SQLSTATE 23000을, SQLite는 오류 번호 19를
  고유 키 위반으로 보았는데, 둘 다 모든 제약 위반의 값이다. PostgreSQL은 제약마다 다른 SQLSTATE를 주어 맞았다.
- 규칙: 고유 키 위반임이 확실한 오류만 건너뛴다. 나머지는 옵션이 없을 때처럼 묻고(Stop, Retry, Skip, Skip All), 예약 실행은 물을 수 없어 실패한다.

| 대상 | 고유 키 위반의 증거 |
|---|---|
| 일반(`JDBCDataSource`) | SQLSTATE 23505 |
| SQLite | 드라이버의 확장 오류 코드 `SQLITE_CONSTRAINT_PRIMARYKEY`, `_UNIQUE`, `_ROWID`. 오류 번호에는 기본 코드 19만 있어 예외의 `resultCode`를 읽음 |
| SQL Server | 2627(기본 키·UNIQUE 제약), 2601(고유 인덱스) |
| MySQL, MariaDB | 1062, 1586 |
| Oracle | ORA-00001. 이 클래스를 물려받는 다른 DB의 드라이버가 1을 다른 뜻으로 쓸 수 있어 SQLSTATE 23000도 함께 봄 |
| Altibase 계열 | 69720(0x11058). 서버가 없어 확인하지 못함 |

- Altibase 계열의 번호는 제조사의 7.3 Error Message Reference(manual.altibase.com, "SM Error Code")에서, 드라이버가 그 번호를 `getErrorCode`로 그대로 주고 SQLSTATE는 23000인
  것은 드라이버의 클래스에서 확인했다.
- SAP HANA는 넣지 않았다: 고유 키 위반의 번호(301로 알려짐)를 SAP의 문서에서 직접 읽어 확인하지 못했다. HANA에서는 중복 행마다 묻는다.
- SQLSTATE 23000만 주고 번호를 모르는 드라이버에서는 중복 행마다 묻는다. 말없이 버리는 것보다 낫고, Skip All로 이어 갈 수 있다. 확장 코드를 주지 않는 SQLite 계열
  드라이버(LibSQL, Cloudflare D1)도 같다.
- 이 오류 종류를 읽는 곳은 `DatabaseTransferConsumer.insertBatch` 하나다.
- 알림: 실행 로그에 테이블마다 `Duplicate rows skipped in <테이블>: <수>`, 저장된 작업의 결과 글 맨 앞에 "중복 행 N개를 건너뜀"(`DTTaskHandlerTransfer`), 마법사는 끝난
  행의 메시지 칸에 같은 글(`DataTransferWizard.completeRow`). 사용자가 질문에서 Skip으로 버린 행은 세지 않는다.
- 확인(시험 서버와 SQLite 파일, 스크래치 작업 공간). 원본 8행 중 4번은 중복, 3번은 NOT NULL 열이 빔, 6번은 CHECK, 7번은 외래 키 위반이고 질문에는 Skip을 눌렀다:

| 대상 | 전: 말없이 버린 행 | 후: 말없이 버린 행 | 후: 물은 행 |
|---|---|---|---|
| SQL Server, Oracle | 3, 4, 6, 7 | 4 | 3, 6, 7 |
| MariaDB | 4, 6, 7 | 4 | 3, 6, 7 |
| MySQL | 4, 7 | 4 | 3, 6, 7 |
| SQLite | 4, 6 | 4 | 6 |
| PostgreSQL | 4 | 4 | 3, 6, 7 |

  SQLite에서는 빈 칸이 NULL이 아닌 값으로 들어가고 앱의 세션이 외래 키를 검사하지 않아 3번과 7번이 들어갔다. 제약 하나씩 어긴 INSERT로 오류의 종류도 확인했다: 여섯 DB 모두
  기본 키, UNIQUE, 고유 인덱스만 고유 키 위반이다. 예약 실행은 SQL Server의 3번, SQLite의 6번 행에서 실패로 끝났다. 1586은 일으켜 보지 못했다.
- DB가 스스로 건너뛰는 "중복 키일 때"의 변형은 아래 "INSERT 변형이 넣지 않은 행".

## INSERT 변형이 넣지 않은 행 (2026-12-27, 작업 919)

- 증상: "중복 키일 때"를 `INSERT IGNORE`로 둔 넣기가 행을 버려도 "성공"만 보였다. DB가 스스로 건너뛰므로 앱에는 오류가 오지 않고, 이름은 중복만 다루는 것처럼 읽힌다.

| 변형 | 오류 없이 빼는 행 | 그 밖의 오류 |
|---|---|---|
| MySQL·MariaDB `INSERT IGNORE` | 중복, CHECK, 외래 키 | NOT NULL 열의 NULL은 0 등으로, 긴 글은 잘라서 넣음 |
| SQLite `INSERT OR IGNORE` | 중복, CHECK, NOT NULL | 오류 |
| PostgreSQL `ON CONFLICT DO NOTHING` | 중복 | 오류 |
| Oracle `IGNORE_ROW_ON_DUPKEY_INDEX` 힌트 | 중복(기본 키, 기본 키가 없으면 하나뿐인 고유 인덱스) | 오류 |

- 수: 보낸 행 수에서 드라이버가 답한 영향 행 수를 뺀다. 문장마다(일괄 처리의 문장, 여러 행 INSERT, 한 행씩) `ExecuteBatchImpl.countRows`가 세고,
  행을 빼는 변형(`DBDInsertReplaceMethod.isLeavingRowsOut`)일 때만 `DBCStatistics.getRowsLeftOut`에 더한다. `REPLACE INTO`,
  `ON DUPLICATE KEY UPDATE`, `ON CONFLICT DO UPDATE`는 바꾼 행을 저마다의 방법으로 세므로(MySQL은 2) 세지 않는다.
- 모르는 수: 드라이버가 수를 답하지 않은 문장(`SUCCESS_NO_INFO`)이 있으면 "행을 N개 이상 넣지 않음". 아는 수가 0이면 이 글은 없고, 넣은 행의 수가 "이상"이 된다(아래 "넣은 행의 수").
- 알리는 곳: 중복 행의 수와 같다(실행 로그, 저장된 작업의 결과 글, 마법사의 메시지 칸). 글은 `DatabaseTransferConsumer.describeRowsLeftOut` 한 곳에서 만든다.
- 이름: MySQL·MariaDB "INSERT IGNORE(다른 오류도 무시, 값이 바뀔 수 있음)", SQLite "INSERT OR IGNORE(NOT NULL·CHECK 위반도 무시)". 확장점의 `label`이라 결과의 SQL 생성 메뉴에도
  같은 이름이 나온다.
- 확인(시험 서버와 SQLite 파일). 일괄 처리, 3행짜리 여러 행 INSERT, 한 행씩에서 모두 같은 수였다: MariaDB·MySQL 8행 중 3(중복, CHECK, 외래 키), SQLite 2(중복, CHECK),
  PostgreSQL 2(중복 둘), Oracle은 한 행씩에서 1. MariaDB 드라이버의 `rewriteBatchedStatements`·`useBulkStmts`를 켜도 같았다. `REPLACE INTO`, `ON DUPLICATE KEY UPDATE`,
  `INSERT OR REPLACE`, `ON CONFLICT DO UPDATE`는 수를 말하지 않았다. pgjdbc의 `reWriteBatchedInserts`를 켜면 드라이버가 수를 답하지 않아, 다시 쓴 묶음에서 빠진 행은 말하지 못한다(한 문장이
  답한 1행만 알 때 "1개 이상"). MySQL Connector/J로는 확인하지 못했다.
- Oracle의 힌트(작업 1342): 힌트는 고유 인덱스 하나를 이름으로 받는다. 26.5.1까지는 기본 키 제약조건의 이름을 썼으므로, 인덱스의 이름이 다르면 모든 INSERT가
  ORA-38913으로 실패했다. 이제 `OracleInsertReplaceMethodIgnore`가 문장을 만들 때마다 서버(`ALL_CONSTRAINTS`, `ALL_INDEXES`)에 묻는다.

| 테이블 | 하는 일 |
|---|---|
| 기본 키를 고유 인덱스가 지킴(이름을 바꾼 인덱스, 따로 만든 인덱스, 다른 스키마의 인덱스, IOT) | 그 인덱스의 이름을 힌트에 씀 |
| 기본 키가 없고 고유 인덱스가 하나 | 그 인덱스의 이름을 힌트에 씀 |
| 기본 키도 고유 인덱스도 없음 | 중복이 없으므로 보통 INSERT |
| 기본 키를 고유하지 않은 인덱스가 지킴(`DEFERRABLE` 등), 기본 키가 꺼짐, 고유 인덱스가 여럿이고 기본 키가 없음, 이름에 `*/`가 있음, 키를 읽지 못함 | 이유를 알리고 넣지 않음 |

  - 이름은 스키마 없이 쓴다. 인덱스가 다른 스키마에 있어도 그렇게 해야 하고, 스키마를 붙이면 서버가 힌트를 오류 없이 버린다. 열 목록을 쓰는 형식은 열을 제약조건이
    아니라 인덱스의 순서로 써야 맞으므로 쓰지 않는다.
  - 행은 하나씩 보낸다(`DBDInsertReplaceMethod.isBatchSupported`). JDBC 일괄 처리에서 힌트가 행을 빼면 서버(26ai)가 ORA-38911과 내부 오류를 내고 연결을 끊는다.
    그래서 "일괄 처리 사용 안 함"을 고르지 않아도 되지만, 일괄 처리보다 느리다.
  - 꺼진 기본 키의 고유 인덱스를 남겨 둔 테이블(`DISABLE … KEEP INDEX`)도 넣지 않는다. 서버가 그 인덱스를 키의 것으로 말하지 않는다.
- 바뀐 값의 수는 알리지 않는다. `getWarnings`가 행마다 1265·1048을 주지만, MySQL의 일괄 처리에서는 마지막 문장의 경고만 온다.

## 넣은 행의 수 (2026-12-27, 작업 921)

- 증상: 저장된 작업의 "수정한 행"과 마법사의 행 칸이 넣은 수와 달랐다.
- 원인: ① 드라이버가 수를 답하지 않은 문장을 언제나 1행으로 셌다. 빠졌을 수 있는 행(`ON CONFLICT DO NOTHING`)도 들어간 것이 되고, 여러 행 INSERT는 몇 행이든 1행이 됐다.
  ② 실패한 실행의 통계는 오류와 함께 사라졌다. 자동 커밋이면 그 실행에서 먼저 들어간 행은 남는데 세지 않았다.
- 고친 것:

| 답하지 않은 문장 | 전 | 후 |
|---|---|---|
| 일괄 처리나 여러 행 INSERT, 행을 빼지 않는 INSERT | 1 | 보낸 행 수(못 넣으면 오류이므로 확실하다) |
| 일괄 처리나 여러 행 INSERT, 행을 빼는 변형 | 1 | 세지 않고 "이상" |
| 일괄 처리의 키로 하는 UPDATE·DELETE | 1 | 1 |
| 한 행씩 실행한 문장 | 세지 않음 | 세지 않고 "이상" |

  - "이상"은 `DBCStatistics.isRowsUpdatedPartial`이다. 저장된 작업은 "수정한 행: N개 이상"(`rows modified: at least N`), 마법사의 행 칸은 "≥ N"으로 보인다. 아는 수가 0이어도 보인다.
    전에는 읽은 행 수가 대신 보였다.
  - 실패한 실행의 통계는 `ExecuteBatch.takeAppliedStatistics`가 한 번만 준다. 다시 시도는 실패한 행부터 하므로 두 번 세지 않는다. `DatabaseTransferConsumer`는 행이 남을 때만 더한다:
    자동 커밋이거나 트랜잭션이 없는 DB, 그리고 수동 커밋에서 저장점이 없어 트랜잭션에 남는 경우. 저장점으로 되돌리면(`restoreAppliedRows`) 비운다. 넣지 않은 행의 수도 함께 넘어와 정확해졌다.
- 이 수를 읽는 다른 곳: 결과 표의 저장(`ResultSetEditPersister`)은 한 행씩 실행하고 답이 없는 수를 "모름"(-1)으로 다룬다. 그래서 한 행씩일 때는 1로 세지 않고 그대로 두었다. 쿼리 실행, 스크립트
  작업, 도구 작업은 저마다 드라이버의 답을 더하므로 이 경로와 관계없다.
- 확인(시험 서버):

| 넣기(파일 8행) | 실제로 들어감 | 전 | 후 |
|---|---|---|---|
| PostgreSQL `ON CONFLICT DO NOTHING`, 드라이버의 `reWriteBatchedInserts` | 6 | 7 | 1 이상 |
| 같은 것, 3행짜리 여러 행 INSERT나 한 행씩 | 6 | 6 | 6 |
| PostgreSQL 자동 커밋, NOT NULL 위반 한 행을 건너뜀 | 7 | 5 | 7 |
| 같은 것, `ON CONFLICT DO NOTHING`(중복 하나) | 6 | 5, 넣지 않은 행은 말하지 못함 | 6, "행 1개를 넣지 않음" |
| 같은 것, 수동 커밋(저장점) | 7 | 7 | 7 |
| SQL Server `SET NOCOUNT ON`, 3행짜리 여러 행 INSERT | 8 | 3 | 8 |
| 같은 것, 일괄 처리 | 8 | 8 | 8 |
| 같은 것, 한 행씩 | 8 | 말하지 않음 | 0 이상 |

- 마법사(PostgreSQL, 5행 중 2행이 중복, `reWriteBatchedInserts`): 행 칸이 5에서 "≥ 1"로. 들어간 것은 3행이다.
- 저장된 작업의 "쿼리" 수에는 이제 실패한 실행의 문장도 든다. 앞의 행이 들어간 실행만이고, 실패한 문장까지 센다.
- 확인하지 못한 것: 저장점이 없는 DB의 수동 커밋, 여러 행을 실은 문장이 답하지 않는 다른 드라이버.

## 실패한 내보내기는 다 된 것처럼 보이지 않음 (2026-12-27, 작업 892)

- **문제:** 예약한 보고서를 받는 사람은 파일만 본다. 그런데 다 되지 않은 내보내기가 성공으로 끝나거나, 다 된 것 같은 파일을 남기거나, 어제 파일을 없앴다(아래 표).
- **원인:** ① 파일을 열자마자 있던 파일을 비우고 그 이름으로 바로 썼다. ② `PrintWriter`가 삼킨 쓰기 오류를 묻지 않았고, 통합 문서를 쓰는 `dispose`와 스트림 닫기의
  오류는 로그만 남겼다. ③ 읽지 못한 값은 NULL로, 만들 수 없는 폴더는 대체 폴더로, 결과 집합이 없는 문장은 "쓸 것이 없음"으로 바꿔 계속했다.
- **구조:** 파일은 모두 `ExportFile`(`com.seizia.chromite.tools.transfer.stream`)로 쓴다. `StreamTransferConsumer`(마법사, `@export`, 저장된 작업)와 `ResultSetExport`(표의 CSV·Excel
  내보내기, Excel에서 열기)가 함께 쓴다.
  - 같은 폴더의 `~chromite-export-<16진수>.tmp`에 쓰고, 성공했을 때만 이름을 바꿔 한 번에 바꿔치기한다. 나눈 파일·ZIP·여러 원본의 하나의 파일도 같다. 하나의 파일은
    마지막 원본까지 끝나야 생기고, 그래서 그 원본들은 동시에 읽지 않는다. 취소도 실패와 같다.
  - 덧붙이기(텍스트)는 있던 파일 끝에 바로 쓰고 실패하면 전 길이로 자른다. XLSX 덧붙이기는 전 내용을 읽어 새로 쓰므로 바꿔치기다. ZIP에는 덧붙일 수 없어 새 이름으로 쓴다.
  - 쿼리를 실행하기 전에 폴더와 파일에 쓸 수 있는지 본다(`startTransfer`).
  - 쓰기·머리글·바닥글·닫기 오류는 까닭과 함께 실패다("… 파일을 쓸 수 없습니다: 액세스가 거부됨"). 전에는 "Failed to finish transfer"였다. 디스크까지 내려쓰고(`fsync`) 닫는다.
  - 읽을 수 없는 값은 행 번호와 열 이름을 알리고 실패한다. 드라이버의 글에는 값이 들어 있을 수 있어 오류의 종류(SQLState)만 보인다.
  - 같은 이름이 되는 두 원본(예: `a.t`와 `b.t`를 `${table}`로): 한 번의 내보내기에서 먼저 이름을 잡은 원본만 그 이름을 쓴다(`ConsumerRuntimeParameters.takeFile`). 다 쓰기 전에는 파일이
    디스크에 없어서, 동시에 읽는 다른 원본은 파일이 있는지만 봐서는 알 수 없다. 뒤의 원본은 새 이름으로 쓰고, 덮어쓰기여도 같다. 덮어쓰기는 전 내보내기의 파일을 두고 고른 것이지
    이번에 쓴 다른 원본의 파일을 두고 고른 것이 아니다. 덧붙이기는 앞의 원본이 끝났으면 그 파일에, 아직 쓰고 있으면 새 이름으로 쓴다. 물어보기는 파일이 있을 때와 같이 묻는다(저장된 작업은
    실패). 나눈 파일의 다음 조각은 첫 조각의 새 이름을 이어 쓴다.
  - LOB를 따로 저장하는 파일(`files` 폴더)은 있던 파일을 덮어쓸 때만 `ExportFile`로 쓴다. 행마다 파일이 생기므로 새 파일은 바로 쓰고, 값을 끝까지 쓰지 못하거나
    취소하면 지운다(작업 1318). 26.5.1까지는 옛 파일을 지운 뒤 썼고, 잘린 파일이 남았다. 앞의 행에서 다 쓴 LOB 파일은 내보내기가 나중에 실패해도 남는다.
  - 읽다가 실패하면 원본의 오류를 그대로 알린다. "대상은 쓴 행을 그대로 둔다"는 넣기의 문구라 파일에는 맞지 않는다.
- **대체 출력 폴더:** 직접 내보낼 때만 쓰고 결과 표에 실제 경로를 보인다. 저장된 작업은 쓰지 않고 실패한다. 받는 사람이 보는 폴더에 파일이 없는데 성공이면 안 되기 때문이다.
- **"실패하면 파일 삭제"를 지웠다:** 다 되지 않은 파일이 남지 않으므로 할 일이 없다. 처리기 `failedExportFileCleaner`와 확인란이 없어졌다. 저장된 작업에 남은 그 처리기와
  `@export`의 `deleteFileInCaseOfFail`은 받아들이고 무시한다.
- **바꿔치기와 있던 파일의 권한(Windows 11 NTFS에서 시험):**

| 있던 파일 | 결과 |
|---|---|
| 그 파일에만 준 ACL 항목, 상속을 끈 ACL | 그대로 남음(임시 파일에 먼저 옮긴다). 이름만 바꾸면 사라진다 |
| 하드 링크 | 다른 이름은 전 내용으로 남는다. Windows의 Java는 링크 수를 알려 주지 않아 가리지 못한다. POSIX에서는 링크가 여럿이면 제자리에 쓴다 |
| 심볼릭 링크 | 링크는 두고 가리키는 파일을 바꾼다(코드로만 확인: 시험 계정에 링크를 만들 권한이 없음) |
| 읽기 전용 | 쿼리 전에 실패, 그대로 |
| 다른 프로그램이 쓰기를 막고 엶(Excel) | 쿼리 전에 실패, 그대로 |
| 다른 프로그램이 삭제만 막고 엶 | 다 쓴 내용을 제자리에 옮겨 쓴다 |
| 폴더에 새 파일은 못 만들고 그 파일은 쓸 수 있음 | 시스템 임시 폴더에 다 쓴 뒤 제자리에 옮겨 쓴다 |
| 공유 폴더(UNC, 이 컴퓨터의 `\\localhost`) | 로컬과 같음 |
| 로컬이 아닌 파일 시스템(ZIP 파일 시스템으로 시험) | 시스템 임시 폴더에 다 쓴 뒤 옮겨 쓴다 |

  제자리에 옮겨 쓰는 길은 옮기는 동안의 실패나 정전에는 전 파일을 지키지 못한다. 먼저 남은 공간을 보고, 실패하면 반만 쓴 파일을 지운다. 파일의 주인은 내보낸 사용자가 된다.
- **앱이 죽거나 전원이 나가면:** 보고서 이름의 파일은 전 그대로이고 임시 파일만 남는다(내보내는 중에 앱을 강제로 꺼서 확인). 하루 지난 임시 파일은 같은 폴더의 다음 내보내기가 지운다. 덧붙이던 텍스트 파일은 반만 쓴 행이
  남을 수 있다.

| 경우(PostgreSQL·SQL Server·SQLite) | 전 | 뒤 |
|---|---|---|
| 디스크가 참, XLSX | **성공**, 200,000행, 열리지 않는 파일 | 실패, 까닭, 어제 파일 그대로 |
| 디스크가 참, CSV·JSON | "Failed to finish transfer", 어제 파일 없어짐 | 실패, 까닭, 어제 파일 그대로 |
| 디스크가 참, 나눈 CSV·ZIP | (시험하지 않음) | 실패, 까닭, 어제 파일 모두 그대로 |
| 쓰기 한 번 실패, CSV | **성공** 300,000행, 다섯 행 빠지고 한 행 잘림 | 실패, 까닭, 어제 파일 그대로 |
| 폴더에 쓸 수 없음, 저장된 작업 | **성공**, 파일은 사용자의 임시 폴더에 | 쿼리 전에 실패: "… 폴더에 쓸 수 없습니다: 액세스가 거부됨" |
| 결과 집합이 없는 문장 | **성공**, 파일 없음 | 실패: "쿼리가 결과 집합을 돌려주지 않아 파일을 쓰지 않았습니다" |
| 읽을 수 없는 값 | NULL로 쓰고 **성공**(코드로 확인) | 실패: "41행 customer_no 열의 값을 읽을 수 없습니다(SQLException 22007)" |
| 같은 이름의 두 원본, 덮어쓰기, 차례로 | **성공**, 뒤의 것만 남음 | 둘 다 있음(뒤의 것은 새 이름) |
| 하나의 파일, 둘째 쿼리 실패 | 실패, 첫 시트만 있는 파일이 남음 | 실패, 어제 파일 그대로 |
| 하나의 파일 + ZIP | 마지막 쿼리만 보임(코드로 확인) | 모든 쿼리가 있음 |
| 덮어쓰기 중 세션 끊김·취소 | 실패, 어제 파일 없어짐 | 실패, 어제 파일 그대로 |
| 텍스트 덧붙이기가 중간에 실패 | (시험하지 않음) | 실패, 덧붙이기 전 내용 그대로 |
| 표의 CSV·Excel 내보내기 취소 | 어제 파일 없어짐(코드로 확인) | 어제 파일 그대로 |

- **드물지만 있을 수 있는 값**(CSV와 XLSX로 시험): 0인 날짜, 일부가 0인 날짜, 24시간을 넘거나 음수인 TIME, SQLite 날짜 열의 글과 숫자, PostgreSQL 무한대·기원전·NaN·간격, SQL Server
  `datetimeoffset`·`hierarchyid`·`geometry`·`sql_variant`, Oracle 기원전·간격·시간대·XMLTYPE은 내보내기를 멈추지 않는다. 멈추는 것은 둘이다: MySQL 드라이버로 연결하고 "날짜/시간 값을 데이터베이스 형식으로 표시"를 끈
  때의 일부가 0인 DATETIME(전에는 NULL), 디렉터리가 없는 Oracle BFILE(전에도 실패).
- **한계:** 나눈 파일은 하나씩 이름을 바꾸므로 그 사이 앱이 죽으면 일부만 새 파일이다. 여러 파일로 내보내면 실패 전에 끝난 파일은 남는다. LOB를 파일로 빼면 `files/` 폴더의 파일은
  바로 쓰이고 실패해도 남는다. 고른 문자 집합에 없는 글자는 `?`가 된다(기존 동작).
- **확인하지 못함:** Linux·macOS(POSIX 권한, 주인, 링크 수), 심볼릭 링크, 다른 컴퓨터의 공유 폴더, 실제 정전, 실제로 찬 디스크(쓰기 오류를 넣어 시험).
- 회귀 테스트는 실행하지 않았다. 영향받을 수 있는 기능: 파일·클립보드로 내보내기 전부(마법사, `@export`, 저장된 작업과 예약), 표의 CSV·Excel 내보내기와 Excel에서 열기, 끝난 뒤 처리기.

## 비트 열 (2026-12-27, 작업 932)

- 증상: MySQL·MariaDB의 `BIT(n)`(n > 1)을 같은 형식의 열로 복사하면 값이 알림 없이 바뀌었다(`BIT(64)`의 5가 101로, 3이 11로). 큰 값은 "Data too long"으로 실패했다. PostgreSQL `bit(64)`에서 `BIT(64)`로도 값이 바뀌었고,
  맨 위 비트가 1인 값은 PostgreSQL에서 실패하고 SQL Server의 글 열에는 `-`가 든 글자로 들어갔다. CSV의 `101`은 101로 들어갔다.
- 원인과 고침: 읽은 비트 글자를 쓸 때 십진수로 풀었다. 이제 비트로 읽는다([swing-grid-editing.md](swing-grid-editing.md) "비트 칸에 친 값").
- CSV의 `BIT(n)` 열은 `101`, `b'101'`, `0b101`을 받는다. `5`처럼 비트가 아닌 글자는 거절하고 다른 삽입 오류와 같은 대화 상자를 보인다. 전에는 십진수 `5`가 5로 들어갔으므로, 십진수로 쓴 CSV는 비트로 바꿔야 한다.
- 확인(서버에서 읽음): MySQL과 MariaDB 안에서와 서로 사이, PostgreSQL `bit(64)`·`bit(8)`로, SQL Server `varchar`로, PostgreSQL `bit(64)`에서 `BIT(64)`로, `BIGINT UNSIGNED`(최댓값 포함)에서 `BIT(64)`로, 내보낸 CSV를 다시 가져오기.
- PostgreSQL `bit(n)`에서 만드는 새 열의 형식은 아래 "원본에만 있는 형식"에 있다.
- 파일은 표에 보이는 비트를 쓴다: MySQL·MariaDB `b'101'`, PostgreSQL `101`. 표 메뉴의 CSV와 Excel, 내보내기 마법사가 같다. 표 메뉴의 Excel은 `b'b'101''`이라고 썼다(작업 1225).
  표가 넘긴 글을 `DataExporterXLSX`가 열의 처리기에 한 번 더 넣었기 때문이다. 표가 준 글은 이제 그대로 쓴다(`ResultSetExport.GridXlsxExporter`).

### 비트 열을 숫자 열로 (작업 933)

- 증상: MySQL·MariaDB `BIT(n)`과 PostgreSQL `bit(n)`·`varbit`을 숫자 열로 옮기면 비트 글자가 십진수로 들어갔다(`b'101'`이 101). 32비트 열에는 `-954437177`처럼 잘린 수가 들어가기도 했고, PostgreSQL `boolean`에는 늘 거짓이 들어갔다. 모두 알림이 없었다.
- 원인: 비트는 글자로 읽는데 대상 열의 값 처리기는 그것이 비트인 줄 모른다. 아는 것은 원본 열뿐이다.
- 고침: 전송 소비자(`DatabaseTransferConsumer.getNumberOfBits`)가 원본이 비트 열이고 대상이 숫자나 참거짓 열이면 글자를 부호 없는 수로 바꾼다(`b'101'`은 5). 대상도 비트 열이거나 글 열이면 글자 그대로다.
- 들어가지 않는 값은 거절한다. 정수와 `DECIMAL`은 아래 "정수 열에 들어가지 않는 수"를 따른다. 0과 1이 아닌 비트를 참거짓 열(`boolean`, SQL Server `bit`, `BIT(1)`)에 넣으면 앱이 거절한다.
- 실수 열은 다른 큰 정수처럼 가장 가까운 실수를 갖는다.
- CSV의 글자는 전과 같다. CSV에는 열 형식이 없다.
- 데이터 비교는 비트 열과 숫자 열을 비교하지 않고 건너뛴 열로 알린다. 전부터 그랬다. SQL 내보내기는 `b'101'`이라고 쓰므로 정수 열에 실행해도 5다.
- 확인: 앱에서 MySQL·MariaDB·PostgreSQL을 원본으로, 이 셋과 SQL Server·Oracle·SQLite를 대상으로 옮기고 저장된 값을 서버에서 읽었다. 비트 8개와 64개(모두 1, 최상위만 1), PostgreSQL `varbit` 100개, 비트 1개, NULL을 정수·`DECIMAL`·실수·참거짓 열에 넣었다. 쿼리 원본, 이미 있는 대상 테이블, 여러 행 INSERT, 값 직접 쓰기, 한 행씩 넣기, 대량 넣기(PostgreSQL, SQL Server)도 했다. 비트 열과 글 열로 가는 값은 비트 그대로다.
- 남은 것: 빈 `varbit`(`B''`)은 숫자 열에서 NULL이 된다(코드로 확인).

## 읽기 좋은 Excel 파일 (2026-12-27, 작업 896)

XLSX로 내보낸 파일을 열어 바로 읽고, 거르고, 인쇄할 수 있게 한다. 마법사, `@export`, 저장된 작업, 결과 표의 Export to Excel·Open in Excel, 쿼리 기록 내보내기가 모두
같은 엔진(`DataExporterXLSX`, `data.office`)을 쓴다. 새 설정이나 화면은 없다.

- **시트의 모양**(`Worksheet`): 머리글 행 고정, 필터, 인쇄할 때 쪽마다 머리글 반복, 인쇄 너비를 한 쪽에 맞춤. 머리글을 넣지 않으면 고정·필터·반복은 없다.
- **열 너비:** 시트마다 앞 100행과 머리글의 글자 수로 어림한다(한글·한자·가나는 두 칸, 가장 넓어도 60자). 좁히지는 않는다. POI의 자동 너비는 모든 칸을 글꼴로 재므로 쓰지 않는다
  (200,000행 × 8열에서 3.4초가 61.9초가 됨). 날짜와 긴 수(아래)의 칸만은 모든 행에서 본다: 좁은 칸의 글은 잘리고 "일반" 형식의 수는 줄여 보이지만,
  형식을 정한 칸은 `####`가 되기 때문이다.
- **날짜 형식:** "Excel 날짜 형식"의 기본값은 `by column type`이다. 날짜는 `yyyy-mm-dd`, 날짜와 시각은 `yyyy-mm-dd hh:mm:ss`, 시각은 `hh:mm:ss`. Oracle `DATE`는 시각이 있으므로 날짜와 시각이다.
  저장된 작업은 저장할 때의 형식(전 기본값 `MM/dd/yy`)을 그대로 쓴다. 다만 연·일이 든 형식을 시각에 쓰지는 않는다(전에는 `01/01/70`).
- **1900년 전 날짜:** 엑셀에 없는 날짜라 글로 쓴다. 글은 결과 표나 CSV와 같다(`1753-01-02`). 전에는 셀 형식으로 써서 1753년이 `01/02/53`이 되었다.
- **수:** 엑셀은 수를 15자리까지만 보이고 뒤를 0으로 채운다. 카드 번호 `4111111111111111`은 정확해 보이는 틀린 수 `4111111111111110`이 된다. 그래서 유효 숫자로 나눈다(끝의 0은 세지 않는다).
  - `real`, `double`은 늘 수다. NaN과 무한대만 글이다(전에는 `#NUM!`, `#DIV/0!`).
  - 정수와 소수(`decimal`)는 15자리까지 수(1000000000000000000은 한 자리), 그보다 길면 모든 자리를 글로 쓴다.
  - **계산한 소수는 길어도 수다:** 값의 소수 자릿수가 열이 선언한 것보다 많고 절댓값이 1E9보다 작으면 수로 쓴다. PostgreSQL과 Oracle의 `AVG`, 나눗셈이 그렇다. 정수 자리와 소수 6자리 이상은
    남고 나눗셈의 끝자리만 잃는다. 1E9 이상이면 글이다. 자릿수를 선언하지 않은 `numeric`·`NUMBER` 열에 저장한 값도 같은 규칙을 따른다.
  - 드라이버가 말하는 소수 자릿수: PostgreSQL은 선언이 없으면 0, Oracle은 0 또는 -127. SQL Server, MariaDB, MySQL은 계산한 값에도 늘 자릿수를 선언한다(`AVG(decimal(10,2))`는 SQL Server
    6, `AVG(int)`는 MariaDB·MySQL 4). 그래서 이 셋에서는 선언한 자릿수가 많은 계산(MariaDB·MySQL의 `AVG(decimal(20,10))`은 14)이 15자리를 넘으면 글이 된다.
  - **글로 쓴 수는 엑셀의 `SUM`이 더하지 않는다.** 한 열에 글과 수가 섞이면 합계에서 글만 빠진다. 합계가 필요하면 쿼리에서 셈한다.
  - **긴 수:** 절댓값이 1E11(12자리) 이상인 수는 엑셀의 "일반" 형식에서 `1.23457E+12`로 보이므로, 정수는 `0`, 소수가 있으면 그 자리만큼 `0.0`, `0.00`을 형식으로 준다. 더 작은 수는
    "일반" 그대로다. 60자를 넘는 수(1E120)는 가장 넓은 열에도 들어가지 않아 "일반"으로 둔다.
  - `real`(4바이트)은 화면에 보이는 값으로 쓴다: 0.1은 0.1이다(전에는 0.10000000149011612).
- **행이 없는 결과:** 성공이고, 머리글만 있는 시트다. 전에는 빈 행이 하나 있었다. 저장된 작업의 결과 글은 "가져온 행: 0"을 말한다(`DTTaskHandlerTransfer`, 모든 형식과 테이블 복사).
- **있던 시트에 덧붙이기**(`use existing sheets`): 그 시트의 모양은 건드리지 않는다. 시트의 필터가 마지막 행에서 끝났으면 덧붙인 행까지 늘린다.
- **함께 고친 오류:** 시트가 하나인 파일의 있던 시트에 덧붙이면 "Sheet index (1) is out of range"로 실패했다. 머리글에 열 설명을 넣고 행이 없는 테이블을 내보내면 실패했다. 둘 다 엔진의
  같은 자리(열 너비, 빈 행)에서 났다.

### 확인 (2026-12-27)

저장된 내보내기 작업을 앱에서 실행하고 파일을 풀어 읽었다. PostgreSQL, SQL Server, MariaDB, Oracle, SQLite.

| 경우 | 전 | 후 |
|---|---|---|
| 날짜 / 날짜와 시각(기본 형식) | `12/27/26` / `12/27/26` | `2026-12-27` / `2026-12-27 10:11:12` |
| SQL Server `time` | `01/01/70` | `10:11:12` |
| 1753-01-02 | 글 `01/02/53` | 글 `1753-01-02` |
| 4111111111111111 | `4.11111E+15` | 글, 모든 자리 |
| `decimal(20,2)` 12345678901234.56 / 1234567890123.45 | `1.23457E+13` / `1.23457E+12` | 글(16자리) / 수(15자리) |
| `bigint` 1000000000000000000 | `1E+18` | 수, 형식 `0` |
| PostgreSQL `avg(int)`, Oracle `AVG`, 두 DB의 1/3 | 수 | 수 |
| `decimal(38,18)` 0.123456789012345678 | 수, 끝자리가 달라짐 | 글, 모든 자리 |
| MariaDB·MySQL `AVG(decimal(20,10))` 333.33333333333333 | 수, 끝자리가 달라짐 | 글, 모든 자리 |
| `float8` 0.30000000000000004 | 수 | 수 |
| `bigint` 9007199254740993 | 수 9007199254740992 | 글 9007199254740993 |
| `decimal` 12345678901234567890.12 | 수 1.2345678901234567E19 | 글, 모든 자리 |
| MariaDB `bigint unsigned` 18446744073709551615 | 수 1.8446744073709552E19 | 글, 모든 자리 |
| 1234567890123, 1798329600123(밀리초) | `1.23457E+12`, `1.79833E+12` | 모든 자리, 형식 `0` |
| `decimal(20,2)` 123456789012.50 / -1234567890123.45 | `1.23457E+11` / `-1.23457E+12` | 형식 `0.0` / `0.00` |
| 99999999999 | "일반" | "일반" |
| 긴 수가 150행에만 있는 열 | `1.23457E+12` | 형식 `0`, 열 너비가 맞음 |
| 0.1(`real`) / NaN / 무한대 | 0.10000000149011612 / `#NUM!` / `#DIV/0!` | 0.1 / `NaN` / `Infinity` |
| 고치기 전에 저장한 작업 | `MM/dd/yy` | `MM/dd/yy` |
| 행이 없는 쿼리 | 머리글과 빈 행, 결과에 행 수 없음 | 머리글만, "가져온 행: 0" |
| 행이 없는 테이블, 열 설명 머리글 | 실패 | 머리글만 |
| 시트 하나인 파일의 시트에 덧붙이기 | 실패 | 7행, 필터 `A1:B7` |
| 행 수·열로 시트 나누기 | 모양 없음 | 시트마다 머리글 고정·필터 |
| 200,000행 × 8열 | 7.4초 | 6.7초(둘 다 첫 실행), 5.4초(다시 실행), 값은 모두 같음 |
| 결과 표의 Export to Excel | 날짜에 `00:00:00`, 큰 수가 달라짐 | 마법사와 같음 |

- **한계:** 수로 쓴 계산값과 `double`은 엑셀에서 15자리까지만 보인다. 한 열에서 긴 값만 글이 되므로 글과 수가 섞일 수 있다.
  앞 100행보다 넓은 값이 뒤에 있으면 글은 잘려 보이고 12자리보다 짧은 수는 줄여 보인다(칸의 값은 그대로). 있던 시트에 덧붙이면 그 시트의 열 너비를 바꾸지 않으므로 날짜와 긴 수가
  `####`로 보일 수 있다. 날짜의 소수 초는 1000분의 1초까지 들어 있지만 형식에 보이지 않는다.
- **확인하지 못함:** 실제 Excel에서 열기와 인쇄(파일을 풀어 읽어 확인함).
- 회귀 테스트는 실행하지 않았다. 영향받을 수 있는 기능: XLSX로 내보내는 모든 길, 저장된 전송 작업의 결과 글.

### 제목과 내보내기 정보 (2026-12-29, 로드맵 8)

받는 사람이 무슨 파일인지 알 수 있게 한다. 둘 다 형식 설정이고 기본은 꺼짐이다.

- **제목**(`title`): 시트마다 머리글 위에 굵은 14포인트 한 줄. 머리글과 함께 고정하고 인쇄할 때 쪽마다 반복한다. 머리글이 없으면 고정하지 않는다. 필터는 머리글 행부터다.
  - 데이터로 세지 않는다: 행 번호 열과 끝에 알리는 행 수가 제목이 없을 때와 같다. "시트 최대 행 수"는 시트의 행 수라 머리글처럼 제목도 든다.
  - 있던 시트에 덧붙일 때는 넣지 않는다.
  - 마법사는 다른 형식 설정과 달리 제목을 다음 내보내기에 기억하지 않는다: 제목은 보고서 하나의 것이다. 저장한 작업에는 남는다.
- **내보내기 정보:** "SQL 추출"을 켜면 쓰는 SQL 시트에, SQL 아래 빈 줄 하나 다음에 내보낸 시각, 연결 이름, 행 수를 쓴다. SQL의 자리는 그대로다.
  - 시각은 쿼리가 돈 때가 아니라 파일을 쓴 때다. 가져온 행 내보내기는 쿼리가 돈 뒤 한참 지나서 할 수 있고, 그때 쿼리의 시각은 남아 있지 않다.
  - 행 수는 그 원본에서 쓴 수다. 시트를 나누면 모두 더한 수다.
  - 원본이 쿼리일 때만 있다. 테이블에는 SQL 시트가 없다.

## 여러 결과 내보내기 (2026-12-29, 로드맵 8)

보고서 하나에 여러 쿼리의 결과를 담는다. 엔진은 원본을 여럿 받아 원본마다 시트를 만들 수 있었지만, 결과 표에서 연 마법사가 결과 하나만 넘겼다.

- **고르기:** 쿼리 창에 결과가 둘 이상이면 결과 표의 "데이터 내보내기"의 첫 단계가 결과 목록이다: 체크, 이름, 문장. 지금 실행의 결과와 고정한 탭이 나오고, 체크는 마법사를 연 결과만 되어 있다. 줄을 고르면 아래에 그 쿼리가 보인다.
  결과가 하나면 전과 같은 화면이다.
  - 다시 읽을 수 없는 결과(SELECT 하나가 아닌 문장, 배치의 둘째 결과 등)는 목록에 없다. 까닭은 [sql-batch-reread.md](sql-batch-reread.md).
  - 결과마다 자기 필터와 정렬로 읽는다. 다른 창의 결과는 나오지 않는다: 세션이 다르다.
- **이름:** 탭의 제목이 먼저 들어 있고 고칠 수 있다. 고정한 탭은 고정한 시각까지다: 두 번 실행한 결과의 이름이 같아서다. XLSX 시트의 이름과 파일 이름의 `${table}`이 된다. 엑셀이 받지 않는 글자, 31자를 넘는 부분, 같은 이름의 둘째부터는 시트 이름에서만 바꾼다. 결과 하나만 고르고 이름을 고치지 않으면 전과 같은 이름이다.
- **한 파일로:** 출력 단계의 "모든 개체를 한 파일에 쓰기"를 켜면 시트가 여럿인 파일 하나, 끄면 결과마다 파일 하나다. 다른 형식은 뒤이어 쓴다. 이 설정은 전부터 있던 것이고 기본값을 바꾸지 않았다.
  CSV 파일 하나에는 첫 결과의 머리글만 들어간다. 열이 다른 결과는 XLSX나 결과마다 파일 하나로 내보낸다.
- **가져온 행 내보내기**와 선택한 행은 마법사를 연 결과 하나만 골랐을 때 쓸 수 있다. 다른 결과의 표에 가져온 행은 마법사가 모른다.
- **작업으로 저장:** 이름과 쿼리를 함께 저장하고, 작업을 고칠 때 같은 목록이 열린다. 작업은 매개변수의 값을 이름마다 하나만 저장하므로([swing-database-tasks.md](swing-database-tasks.md) "작업 변수"), 고른 쿼리들이 같은 이름에 다른 값으로 돌았으면
  "작업으로 저장"이 꺼지고 도구 설명이 그 이름을 말한다. 글자가 같은 쿼리가 둘이면(고정한 결과와 다음 실행의 결과) 둘째부터 번호를 붙여 이름을 따로 저장한다.

구조: `ResultSetGrid.Host.getExportResults`(창의 다른 결과) → `DataExportWizard.openForQuery`(`ResultSource`마다 원본 하나) → `StreamMappingContainer.targetName`(설정에 저장) → `IStreamDataExporterSite.getTargetName` → `DataExporterXLSX`의 시트 이름.

## 정수 열에 들어가지 않는 수 (2026-12-27, 작업 937)

- 증상: 정수 열보다 큰 수가 다른 수로 저장되고 알림이 없었다. `NUMERIC` 5000000000은 `INT`에 705032704, `SMALLINT`에 -3584로, 99999999999999999999는 `BIGINT`에 7766279631452241919로 들어갔다. CSV 가져오기도 같았다. PostgreSQL `boolean`과 SQL Server `bit`에는 256과 5000000000이 거짓으로 들어갔다. 반대로 `INT UNSIGNED`에 들어가는 4294967295는 `NUMERIC`에서 오면 거절되었다.
- 원인: 값 처리기(`JDBCNumberValueHandler`)가 열의 JDBC 형식에 맞는 Java 정수로 바꿀 때 `intValue()`처럼 자르는 변환을 썼다. 참거짓 처리기(`JDBCBooleanValueHandler`)는 수의 마지막 바이트만 보았다. 숫자 형식으로 글자를 읽는 `NumberDataFormatter`도 같은 식으로 잘랐다.
- 고침: 형식에 들어가지 않는 수는 그 수 그대로(`long`, 더 크면 `BigDecimal`) 보내고 서버가 정한다. `INT UNSIGNED`와 `BIGINT UNSIGNED`는 받고, 다른 열은 거절한다. 들어가는 수는 전과 같은 Java 형식으로 보낸다. NaN과 무한대, 100자리가 넘는 정수는 보낼 수 없어 앱이 거절한다.
- 서버가 거절하지 않는 곳은 앱이 거절한다. 열이 `DBSAttributeValueGuard`를 구현하고, 행을 넣거나 고치기 직전에 쓰는 값만 확인한다. 필터 조건의 값은 확인하지 않는다: `v < 5000000000`은 `INT` 열에도 맞는 조건이다.
  - MySQL·MariaDB의 정수와 비트 열: strict 모드가 아니거나 `INSERT IGNORE`이면 서버가 가장 가까운 값을 저장한다. 모드를 묻지 않고 늘 확인하므로 strict 모드에서도 서버 대신 앱의 글이 나온다. 이 글에는 열과 값이 있다.
  - SQLite의 정수 열: 64비트를 넘는 정수는 실수로 저장된다. 그 실수가 같은 수가 아니면 거절한다. `NUMERIC`처럼 다른 수 열은 [sqlite-type-mapping.md](sqlite-type-mapping.md) "SQLite가 담지 못하는 수"에 있다.
- 참거짓 열: 0은 거짓, 다른 수는 모두 참이다. PostgreSQL의 형 변환과 SQL Server `bit`가 그렇게 한다. MySQL·MariaDB `BIT(1)`은 0과 1만 받는다.
- 거절하는 글은 한 곳(`DBValueFormatting.getOutOfRangeError`)에서 만든다: `Value [5000000000] is out of the range of column 'v' (int)`.
- 소수는 아래 "정수 열로 옮기는 소수"(작업 1251)에서 다룬다.
- 확인(MySQL 8.4, MariaDB 11.8, PostgreSQL, SQL Server 2022, Oracle, SQLite. MySQL과 MariaDB는 strict 모드와 `sql_mode=''` 모두):
  - 정수 열마다 경계 안팎의 수를 `NUMERIC`·정수·실수·글자로 넣고 다시 읽음. 바르게 저장되거나 거절된다.
  - 데이터 전송(한 행씩 묶음, 여러 행 INSERT, 값을 글자로 쓰기, 대량 적재, `INSERT IGNORE`), CSV 가져오기, 그리드의 칸 편집과 새 행, 필터 값 5000000000, 실행 취소 스크립트, Agent의 `insertRows`·`updateRows`·`importCsv`.
  - 속도(4000행): `long`만, `NUMERIC`만, 섞인 값의 차이는 PostgreSQL에 없다(`reWriteBatchedInserts`를 켜도 같다). MariaDB는 한 묶음에서 형식이 행마다 바뀌면 0.05초가 3.5초로, SQL Server는 10초가 57초로 늘었다. 형식이 바뀌는 것은 `NUMERIC`에서 `INT UNSIGNED`로 2^31 이상과 미만이 섞여 갈 때처럼 전에는 거절되던 값이 있을 때다.
- 남은 것
  - 다른 형식의 열은 아래 "MySQL·MariaDB가 바꿔 저장하는 값"(작업 1081)에서 다룬다.

## FLOAT 열로 옮기는 정수 (2027-01-02, 작업 1404)

- 증상(26.6.0까지): 이미 있는 `FLOAT` 열로 정수를 옮기면 7자리만 남고 알림이 없었다. `BIGINT` 123456789가 Oracle `FLOAT`, `REAL`, `DOUBLE PRECISION` 열에 123456790으로, SQL Server `float` 열에 123456792로 저장되었다. 원본이 어느 DB여도 같았다.
  SQLite의 `DECIMAL` 열은 새 Oracle 테이블에서도 그랬다. 앱이 그 열을 `DOUBLE PRECISION`으로 만들었다.
- 원인: 공통 처리기(`JDBCNumberValueHandler`)가 JDBC 형식이 `FLOAT`인 열에 정수를 늘 4바이트 실수로 보냈다. 이 형식은 열이 무엇을 담는지 말하지 않는다. PostgreSQL `float4`는 4바이트, SQL Server `float`은 8바이트, Oracle `FLOAT`은 십진
  약 38자리다. 글과 소수는 전부터 열에 맞게 보냈다.
- 고침
  - 정수도 그 열에 친 글과 같은 형식으로 보낸다(`toFloatColumn`). 처리기의 `getNumberType`이 정한다: Oracle은 `BigDecimal`, SQL Server는 `Double`, `float4`는 `Float`.
  - Oracle의 이 세 형식에는 `Double`도 십진수로 보낸다(`OracleFloatValueHandler`). 실수로 보내면 서버가 16자리로 줄인다: 9007199254740991이 9007199254740990이 되었다.
  - 정밀도 없는 수의 새 Oracle 열은 `NUMBER`다(아래 "정밀도 없는 수"). 스키마 비교가 만드는 열도 같다.
- 바뀐 것: 1e300처럼 Oracle의 범위를 넘는 정수는 무한대로 저장되었다. 이제 거절한다. 소수의 1e300은 전부터 거절했다.
- 이미 옮긴 값은 돌아오지 않는다. 전에 앱이 만든 Oracle의 `DOUBLE PRECISION` 열은 스키마 비교에서 `NUMBER`와의 차이로 나온다.
- 확인(123456789, 9007199254740991, 9007199254740993, 123456789.25, 1e300, -123456789, 16777217): 원본은 PostgreSQL, MySQL, MariaDB, SQL Server, SQLite, Oracle의 정수, 소수, 실수, 글 열이다. Oracle의 `FLOAT`, `DOUBLE PRECISION`, `REAL`, `BINARY_DOUBLE`,
  `BINARY_FLOAT`, `NUMBER` 열에 이미 있는 테이블과 새 테이블로 옮기고, 처리기에 Java의 수 형식마다 직접 보내고, Agent의 `insertRows`, `importCsv`, `copyTable`로 넣었다. Agent의 도구는 전부터 맞았다.
- 확인하지 못한 것: YashanDB(Oracle의 처리기와 방언을 쓴다)와, `FLOAT`으로 알려 주는 열이 있는 다른 DB.

## 십진수 열로 옮기는 실수 (2027-01-02, 작업 1413)

- 증상(26.6.0까지): `double precision`, `real` 같은 이진 실수를 이미 있는 십진수 열로 옮기면 끝자리가 알림 없이 달라졌다.

  | 실수 | 대상 | 전 | 이제 |
  |---|---|---|---|
  | 배정밀도 9007199254740991, 0.1234567890123456 | PostgreSQL `numeric`, Oracle `NUMBER` | 9007199254740990, 0.123456789012346 | 그대로 |
  | 단정밀도 16777216, 123456790 | PostgreSQL `numeric` | 16777200, 123457000 | 그대로 |
  | 배정밀도 0.1 | SQL Server `decimal(38,18)` | 0.100000000000000006 | 0.1 |
  | 단정밀도 1.1 | SQL Server `decimal(38,18)` | 1.100000023841857910 | 1.1 |
  | 단정밀도 123456790 | SQL Server `decimal(38,18)` | 123456792 | 123456790 |

- 원인: 앱이 이진 실수를 그대로 보내고 서버가 십진수로 바꾸었다. 바꾸는 방법은 서버마다 다르다. PostgreSQL은 `float8`을 15자리, `float4`를 6자리로 줄이고, Oracle은 16자리 안쪽으로 줄이고, SQL Server는 이진수의 값을 모두 편다.
- 고침: 값 처리기가 그 실수를 나타내는 가장 짧은 십진수를 보낸다(`JDBCNumberValueHandler.toShortestDecimal`). 앱의 그리드가 보이는 글과 같고, 다시 실수로 바꾸면 같은 실수가 된다. Agent의 `copyTable`이 전부터 넣던 값과도 같다.
  - SQL Server의 드라이버는 소수 38자리까지만 받으므로 열의 소수 자리에서 반올림해 보낸다(`SQLServerDecimalValueHandler`).
  - 실수 열에 넣는 단정밀도는 그대로다. 더 정밀한 실수 열에서 `real` 1.1은 1.100000023841858이다. 그 열의 값은 이진수이고 `real`이 담은 수가 바로 그 값이다.
  - NaN과 무한대는 전처럼 실수로 보낸다. PostgreSQL의 자릿수 없는 `numeric`은 받고 다른 DB는 거절한다.
- SQL Server의 `money`와 `smallmoney`에도 그 십진수를 소수 4자리로 반올림해 글로 보낸다(`SQLServerMoneyValueHandler`, 2027-01-02, 작업 1419). 26.6.0까지는 1천만 이상이거나
  0.001보다 작은 실수를 `1.2345678E7` 같은 글로 보내 서버가 거절했다. NaN과 무한대, 범위를 넘는 값은 전처럼 거절한다.
- 열의 소수 자리보다 긴 값은 전처럼 반올림된다. MySQL과 MariaDB는 전에도 가장 짧은 십진수를 저장했다.
- 데이터 비교는 이 열들을 견주지 않는다: 실수와 십진수는 형식이 다르다고 건너뛴다.
- 확인하지 못한 것: DB2(자기 처리기가 실수를 그대로 보낸다)와, 서버가 없는 다른 DB.

## 정수 열로 옮기는 소수 (2026-12-29, 작업 1251)

- 증상(26.5.1까지): 데이터 전송과 CSV 가져오기가 정수 열에 2.7을 알림 없이 다른 정수로 저장했다. 앱이 2로 잘라 보냈고, Oracle과 "값을 SQL에 직접 쓰기"에서는 서버가 3으로 반올림했다(SQL Server는 2로 자름).
- 사용자 결정(2026-12-29): 거절한다. 그 행이 실패하고 글이 행, 열, 형식, 값을 말한다. 2.0과 1E3은 전처럼 2와 1000으로 저장된다. 2.0000000000000004는 소수다.
- 고침(`DatabaseTransferConsumer.refuseFraction`): 값을 대상 형식으로 바꾸기 전에 확인한다. 한 행씩, 묶음, 여러 행 INSERT, 값을 글로 쓰기, 대량 적재가 모두 이 길을 지난다. 열 변환기가 있으면 그 결과를 확인한다.
- **정수 열**(`DBStructUtils.isWholeNumberType`): `TINYINT`부터 `BIGINT`까지, 비트 두 개 이상의 비트 열, 그리고 소수 자리가 0 이하인 십진수(`numeric(10,0)`, Oracle `NUMBER(10)`과 `INTEGER`)다. 십진수도 넣은 것은
  Oracle에는 그 밖의 정수 형식이 없고, 다른 서버도 말없이 반올림하기 때문이다.
- **정수의 배열**(작업 1411, `WholeNumberColumns.findFraction`): 요소에 소수가 있으면 그 행을 같은 글로 거절한다. 배열의 배열도 본다. 26.6.0까지 H2의 `INT ARRAY`, `BIGINT ARRAY`, `NUMERIC(10, 0) ARRAY`와 PostgreSQL `numeric(10,0)[]`에
  1.5가 말없이 2로 들어갔다. PostgreSQL `int[]`는 서버가 거절했다. 모델에는 요소의 형식이 없어 열의 형식 이름(`INTEGER ARRAY`, `_int4`, `numeric(10)[]`)으로 안다. 정수를 바탕으로 한 도메인의 배열은 알지 못한다.
  결과 표의 저장과 Agent의 도구도 같은 규칙을 쓴다(작업 1418, [swing-grid-editing.md](swing-grid-editing.md) "정수 열에 넣은 소수"). PostgreSQL `int[]`에 넣는 `1.0`은 전처럼 서버가 거절한다.
- 그대로 둔 것
  - 참거짓 열(`boolean`, 비트 하나): 0이 아닌 수는 모두 참이다.
  - SQLite의 정수 열은 2.7을 그대로 저장하므로 받는다. 잃는 것이 없다.
  - `DECIMAL(10,2)`에 넣는 1.239는 서버가 반올림한다. NaN과 무한대는 전처럼 거절된다.
  - 값 처리기(`JDBCNumberValueHandler`)는 바꾸지 않았다. 키와 검색 조건의 값도 이 처리기가 보낸다. 결과 표의 저장과 Agent의 행 도구는 따로 확인한다(작업 1299, [swing-grid-editing.md](swing-grid-editing.md) "정수 열에 넣은 소수").
  - Oracle `NUMBER(10,-2)`에 넣는 2는 서버가 0으로 반올림하고 알리지 않는다. 소수가 아니므로 이 규칙에 들지 않는다.
- 대량 적재는 글을 보내는데 PostgreSQL이 `INT` 열의 `2.0`을 거절했다. 이제 정수 열에는 소수점 없이 보낸다.
- **소수가 있는 값을 옮기려면**: 매핑에서 새 열의 형식을 `DECIMAL`로 고른다. 있는 테이블이면 열의 형식을 바꾼다. 그 행이 필요 없으면 오류 창에서 건너뛰기를 고른다. 반올림해서 넣으려면 원본을 쿼리(`ROUND(v)`)로 준다.
- **저장한 작업과 예약 실행**: 소수를 잘라 넣던 작업은 이제 그 행에서 멈춘다. 앱에서 실행하면 중지, 다시 시도, 건너뛰기를 묻는다. 창이 없는 예약 실행은 묻지 못하므로 실패로 끝난다. 오류를 어떻게 할지 작업에 저장하는 설정은 없다. 대량 적재는 행
  하나를 건너뛸 수 없어 늘 멈춘다.

## 참거짓 열에 넣는 글자 (2026-12-28, 작업 946)

- 증상: PostgreSQL과 Oracle의 `boolean` 열에 넣는 글자는 `true`(대소문자 무관)만 참이고 나머지는 알림 없이 거짓이 되었다. CSV의 `1`, `t`, `yes`, `on`과 글자 열에서 옮긴 값이 거짓으로 저장되었다. 필터에 `yes`를 넣으면 거짓인 행이 나왔다. Oracle `CLOB`에서 옮긴 값은 NULL이 되었다.
- 원인: 참거짓 처리기(`JDBCBooleanValueHandler`)가 `Boolean.valueOf`로 글자를 읽었다. PostgreSQL 배열의 원소(`PostgreValueParser`)는 첫 글자가 `t`인지만 보았다.
- 고침: 글자를 `DBValueFormatting.parseBoolean` 한 곳에서 읽는다. PostgreSQL이 받는 것과 같다: `true`, `false`, `yes`, `no`, `on`, `off`, `1`, `0`과 다른 말과 겹치지 않는 앞부분(`t`, `fal`, `y`, `of`). 대소문자와 앞뒤 공백은 가리지 않는다.
- 다른 글자는 거절한다: `Value [abc] is neither true nor false for column 'v' (bool)`. 배열의 원소는 글자 그대로 보내 서버가 거절한다(정수 배열과 같다).
- 글자 `2`는 거절한다. PostgreSQL과 Oracle이 글자 `2`를 거절한다. 수 2는 참이다("정수 열에 들어가지 않는 수"). SQL Server `bit`은 숫자 처리기를 쓰므로 그대로다: 글자 `256`은 1이 된다.
- 빈 글자는 숫자 열처럼 NULL이 된다(작업 949, 아래 "값이 될 수 없는 것"). 공백만 있는 글자는 거절한다.
- Oracle은 앞부분 가운데 한 글자(`t`, `f`, `y`, `n`)만 받는다. 앱이 참거짓으로 바꾸어 보내므로 `tr`도 저장된다.
- 달라지는 곳: 이 처리기를 쓰는 모든 DB(`BOOLEAN`으로 알려진 열, ClickHouse `Bool`)의 데이터 전송과 저장한 전송 작업, CSV 가져오기, 그리드에 붙여 넣기, 필터, 배열 편집. 전에 거짓으로 저장되던 `abc` 같은 값이 있으면 이제 전송이 멈추고 알린다.
- 확인(PostgreSQL, Oracle 26ai)
  - 글자 32가지를 서버에 직접 물은 답과 앱이 저장한 값을 비교함. PostgreSQL과 모두 같다. Oracle은 위의 앞부분만 다르다.
  - PostgreSQL로 데이터 전송: PostgreSQL `text`(한 행씩 묶음, 여러 행 INSERT, 값을 글자로 쓰기, 대량 적재), MySQL `varchar`·`TEXT`, SQL Server `varchar(max)`, Oracle `CLOB`. 글자 배열을 `boolean[]`로.
  - PostgreSQL의 CSV 가져오기, 그리드에 붙여 넣기와 필터, 배열 편집. Agent의 `insertRows`는 PostgreSQL, MySQL, MariaDB, SQL Server.

## 읽지 못한 값이 앞 행의 값이 되던 것 (2026-12-28, 작업 947)

- 증상: Oracle의 시간대가 있는 `TIMESTAMP` 열에 CSV를 가져올 때 앱이 읽지 못하는 날짜(`2026-13-01 …`)가 있으면 그 행에 **바로 앞 행의 날짜**가 저장되고 가져오기는 성공으로 끝났다.
- 원인: 처리기(`JDBCTemporalAccessorValueHandler`)가 날짜가 아닌 값이면 매개변수를 채우지 않고 돌아왔다. 묶음 실행은 문장 하나를 다시 쓰므로 앞 행이 채운 값이 남는다. 첫 행이거나 한 행씩
  실행하면 `ORA-17041`(매개변수 누락)이 났다.
- 고침: 채우지 못하는 값은 값과 열을 말하고 거절한다: `Value [2026-13-01 10:11:12.000 +0900] can't be read as a value of column 'TZ' (…)`. 글자를 드라이버에 넘기지 않는다: 서버가 세션의
  날짜 형식으로 읽어 다른 날짜가 될 수 있다.
- 같은 원인이 두 곳 더 있어 같이 고쳤다: 기하 처리기(`GISGeometryValueHandler`: MySQL, DuckDB, Exasol, H2GIS, Mimer)가 읽을 수 없는 기하 값, PostgreSQL의 복합 값
  처리기(`PostgreStructValueHandler`)가 다른 DB의 복합 값(ClickHouse 튜플). 모든 번들의 바인딩 메서드를 읽어 확인했고 나머지는 채우거나 거절한다.
- 달라지는 곳: 데이터 전송, CSV 가져오기, 그리드 편집, 값으로 거르기, 되돌리기, Agent의 행 쓰기. 시간 처리기를 쓰는 DB는 Oracle(드라이버 12.2 이상)뿐이다.
  "날짜/시간 값을 데이터베이스 형식으로 표시"를 켠 연결은 시간대 열을 글자로 읽으므로 그 열에 쓰기가 전처럼 실패하고, 이제 이유가 보인다.
- 확인(Oracle 26ai, `TIMESTAMP WITH TIME ZONE`)
  - CSV 가져오기: 나쁜 행이 첫 행, 가운데, 마지막일 때를 한 행씩 묶음, 여러 행 INSERT, 묶음 끄기로 실행함. 전에는 묶음과 여러 행 INSERT에서 가운데와 마지막 행이 앞 행의 값으로 저장되었다.
    이제 모두 거절한다. 건너뛰기를 고르면 나쁜 행만 빠지고 앞뒤 행은 제 값으로 들어간다.
  - 글자 열에서 옮기는 테이블 복사, 그리드의 한 칸과 두 칸 저장.
  - SQLite 기하 열의 글자 `POINT(3 3)`을 MySQL로 옮기면 앞 행의 점이 저장되던 것도 거절한다. 읽을 수 있는 기하 값과 PostgreSQL 복합 값의 복사는 그대로다.
  - ClickHouse 튜플을 PostgreSQL 복합 열로 옮기는 것은 ClickHouse 서버가 없어 실행하지 못했다.

## 값이 될 수 없는 것 (2026-12-28, 작업 949)

- 증상: Oracle `CLOB`을 숫자 열로 옮기면 모든 행이 알림 없이 NULL이 되었다. JSON과 XML, 이진 값, 배열, UUID, 시각을 숫자 열로 옮겨도 같았다. 배열, UUID, 날짜를 참거짓 열로 옮겨도 NULL이 되었다.
- 원인: 숫자와 참거짓 처리기가 모르는 값을 받으면 로그만 남기고 NULL을 돌려주었다. 긴 글자는 글자가 아니라 `DBDContent`로 온다.
- 고침
  - 긴 글자: 숫자, 참거짓, 날짜와 시각 열로 가는 `DBDContent`를 전송이 글자로 읽는다(`DatabaseTransferConsumer.readLongText`). 그 뒤는 보통 글자와 같다. DB마다 처리기가 글자를 읽는 규칙이 달라서, 처리기마다 넣지 않고 처리기를 부르기 전 한 곳에 두었다. 읽은 값은 바로 놓아 준다.
  - 이진 값은 거절한다. 전에는 글자로 읽히는 `bytea`나 `RAW`가 날짜 열에 들어갔다.
  - 2,000자가 넘으면 거절한다. 드라이버와 서버가 오류에 글자 전체를 넣기 때문이다. `CLOB`은 길이만 묻고 읽지 않는다. XML은 드라이버가 길이를 알려 주지 않아 한 번 읽는다.
  - 처리기가 모르는 값은 거절한다: `Value [[1, 2]] can't be read as a value of column 'v' (int8)`. 날짜 열도 같은 글로 거절한다. 전에는 `IllegalArgumentException: null`처럼 값과 열이 없는 글이 나왔다.
- 참거짓 열에 넣는 빈 글자는 숫자 열처럼 NULL이 된다. 전에는 거짓이 되었다.
  - `NOT NULL` 열이면 서버가 거절한다. 전송은 `NOT NULL` 열의 NULL을 INSERT에서 빼므로 기본값이 있는 열에는 기본값이 들어간다(숫자 열과 같다).
  - 글자 열은 그대로다: 빈 글자는 빈 글자로, 가져오기의 "빈 문자열을 NULL로" 옵션을 켜면 NULL로 들어간다.
  - 필터 창은 빈 글자를 잘못된 값이라고 알린다. Agent의 도구는 전처럼 거절한다.
- 달라지는 곳: 데이터 전송과 저장한 전송 작업이 NULL을 넣는 대신 멈추고 알린다. 그리드에서는 드라이버가 숫자 열에 모르는 값을 주면 NULL 대신 그 칸에 오류가 보인다.
- 확인
  - Oracle `CLOB`을 다섯 DB의 숫자, 참거짓, 날짜, 시각 열로 옮긴 27가지. PostgreSQL로는 `NCLOB`, `XMLTYPE`, `BLOB`, `RAW`(Oracle), `text`, `json`, `xml`, `bytea`(PostgreSQL), `varchar(max)`, `text`, `xml`, `varbinary(max)`(SQL Server), `longtext`, `json`, `BLOB`(MySQL, 앞뒤 둘은 MariaDB도), `TEXT`, `BLOB`(SQLite).
  - PostgreSQL의 `int4`, `boolean`, `numeric`, `int4[]`, `uuid`, `bytea`, `time`, `timetz`, `date`, `timestamptz`를 PostgreSQL, SQL Server, MySQL, Oracle의 숫자, 참거짓, 날짜, 시각 열로.
  - 한 행의 `CLOB` 다섯 개(NULL, 빈 글자, 30,000자 포함)를 숫자, 글자, 정수, 시각, 글자 열로. 한 행씩 묶음, 여러 행 INSERT, 값을 글자로 쓰기, 대량 적재에서 같다.
  - 빈 글자: PostgreSQL의 CSV 가져오기(옵션을 켤 때와 끌 때), 그리드에 붙여 넣기, 필터.
- 남은 것: Oracle `CLOB`을 MySQL `ENUM` 열로 옮기면 드라이버의 글로 거절된다.

## 숫자 뒤에 남는 글자 (2026-12-28, 작업 952)

- 증상: 숫자 열에 넣는 글자에서 앞의 숫자만 저장되고 알림이 없었다. `5abc`가 5, `1 234`가 1, `1.5 USD`가 1.5, `2024-02-29`가 2024, `0x10`이 0이 되었다. 필터에 `5abc`를 넣으면 5인 행이 나왔다. PostgreSQL `interval` `1 day`를 정수 열로 옮기면 1이 되었다.
- 원인: 숫자 형식(`NumberDataFormatter`)이 쓰는 Java의 `parse`는 모르는 글자를 만나면 거기까지만 읽고 돌려준다.
- 고침: 숫자가 아닌 글자가 남으면 거절한다: `Value [5abc] can't be read as a value of column 'v' (int8)`. 앞뒤 공백은 세지 않는다. 정수 열도 앞에 공백이 있는 ` 5`를 이제 받는다(소수 열은 전부터 받았다).
- 숫자 형식이 쓰는 글자는 모두 다시 읽힌다. 아주 작은 수에 쓰는 지수 모양은 사용자가 정한 앞뒤 글자나 `%`가 있어도 읽힌다.
- 서버가 거절하지 않는 곳은 "정수 열에 들어가지 않는 수"의 확인(`DBSAttributeValueGuard`)이 거절한다.
  - MySQL·MariaDB의 숫자 열: 값을 글자로 쓰는 전송은 숫자가 아닌 글자를 서버에 그대로 보냈다. strict 모드가 아니거나 `INSERT IGNORE`이면 서버가 앞의 숫자나 0을 저장한다.
  - SQLite의 정수 열: SQLite는 글자를 그대로 저장한다. 자릿수 구분 기호가 든 `1,234`도 SQLite에는 글자이므로 거절한다. 빈 글자는 전처럼 저장된다(CSV의 빈 칸). `POINT`와 `INTERVAL`은 SQLite의 규칙으로는 정수이지만 값이 글자이므로 확인하지 않는다. `NUMERIC`과 `REAL` 열도 확인하지 않는다.
- 달라지는 곳: 숫자 열이 있는 모든 DB의 데이터 전송과 저장한 전송 작업, CSV 가져오기, 그리드의 칸 편집과 붙여 넣기, 필터. 단위나 통화 기호가 붙은 CSV는 이제 가져오기가 멈추고 알린다. 글자가 든 SQLite 정수 열은 다른 SQLite 테이블의 정수 열로 옮길 수 없다.
- Agent의 도구는 전부터 이런 글자를 거절한다.
- 확인
  - 글자 40가지를 PostgreSQL, SQL Server, MySQL(strict 모드와 `sql_mode=''`), MariaDB(`sql_mode=''`), Oracle, SQLite의 정수, 소수, 실수 열에 넣고 다시 읽음. 온전한 숫자의 결과는 전과 같다.
  - 숫자 형식의 설정 12가지와 로캘 8가지로 쓴 수를 다시 읽음.
  - CSV 가져오기, 그리드에 치기와 붙여 넣기, 필터, Agent의 `insertRows`와 `updateRows`. MySQL로는 값을 글자로 쓰기, `INSERT IGNORE`, 여러 행 INSERT, 대량 적재도.
- 알려진 한계
  - 자릿수 구분 기호는 어디에 있어도 건너뛴다. 한국어 로캘에서 `1,5`는 15, `1,2,3`은 123으로 저장된다. 소수점이 쉼표인 파일은 설정 ▸ 데이터 형식의 로캘을 그 언어(예: 독일어)로 바꾼 뒤 가져온다. `1.234,56`은 한국어 로캘에서는 거절되고 독일어 로캘에서는 1234.56이다.
  - 프랑스어 로캘의 자릿수 구분 기호는 좁은 공백(U+202F)이라, 보통 공백으로 쓴 `1 234`는 거절된다.
  - `1e5`는 소수와 실수 열에서 100000이지만 정수 열에서는 거절된다. `1E5`는 어디서나 100000이다.

## 기하 값 (2026-12-28, 작업 980)

SQLite의 기하 열은 글자(WKT)나 GeoPackage의 이진 값(머리말, 좌표계 번호 SRID, WKB)을 담는다. SQLite에는 기하 형식이 없어 열의 선언만으로는 어느 쪽인지 알 수 없다.

- 증상
  - SQLite끼리 테이블을 복사하면 GeoPackage 값이 `POINT (1 2)` 글자가 되고 SRID가 없어졌다. NULL은 `com.seizia…DBGeometry@1b2c3d` 같은 Java 객체 이름이 되었다.
  - MySQL·MariaDB의 NULL 기하를 다른 DB의 글자 열로 옮겨도 객체 이름이 저장되었다. PostgreSQL의 NULL 배열은 `[NULL]`이라는 글자가 되고, 숫자·참거짓·날짜·UUID 열에서는 거절되었다.
  - SQL 내보내기는 기하 값을 따옴표 없는 글자로 써서 실행되지 않았다. 머리말보다 짧은 이진 값이 있으면 내보내기가 멈췄다.
- 고침
  - **읽은 그대로 쓴다.** GeoPackage 값은 읽은 바이트를 함께 갖는다(`SQLiteGeometryValueHandler.GeoPackageGeometry`). 고치지 않은 값은 그 바이트로 저장하므로 바이트 순서와 범위(envelope), SRID가 그대로다.
  - **열이 담은 형식을 따른다**(`ColumnForm`). `gpkg_geometry_columns`에 등록된 열이면 GeoPackage, 아니면 앞의 100,000행에서 처음 나오는 값의 형식이다. 처리기마다 한 번 읽고, 전송은 열마다 처리기 하나를 쓴다.
    - GeoPackage 열: 다른 DB의 기하와 WKT 글자를 GeoPackage 값으로 바꾼다. SRID가 없는 값은 열의 SRID를 받는다. 빈 글자는 숫자 열처럼 NULL이 되고, WKT가 아닌 글자는 값과 열을 말하며 거절한다.
    - 글자 열: WKT로 쓴다.
    - 값이 없는 열: 기하는 GeoPackage 값, 글자는 글자다.
  - **감싼 NULL은 NULL이다.** 기하나 배열처럼 객체 안에 든 NULL을 글자, 긴 글자, 숫자, 참거짓, UUID, 날짜와 시각 처리기가 모두 NULL로 본다.
  - **객체 이름을 저장하지 않는다.** 글자로 나타낼 수 없는 값은 글자 열에서 거절한다(`JDBCAbstractValueHandler.getTextForm`).
  - **SQL 글의 리터럴은 처리기가 준다**(`DBDValueHandler.getValueLiteral`). SQLite는 이름으로 열의 종류를 정해 `POINT`(INT가 들었다)는 숫자, `GEOMETRY`는 글자 열이 되므로, 열의 종류로 따옴표를 정하면 틀린다.
    GeoPackage 값은 `x'4750…'`, 글자는 `'POINT (5 6)'`이다. NATIVE 글자를 바꾸지 않은 것은 CSV가 숫자 종류의 열을 그 글자로 쓰기 때문이다. CSV와 JSON의 WKT는 그대로다.
- 확인
  - SQLite끼리 복사: 두 바이트 순서, 범위가 있는 값, Z가 있는 값, 짧은 이진 값, NULL이 같은 바이트다. WKT 열은 글자 그대로다.
  - MySQL과 MariaDB의 점(SRID 4326), 선(SRID 없음), NULL: SQLite의 빈 열, 글자 열, GeoPackage 열과 SQL Server, PostgreSQL, Oracle의 글자 열. 값을 글자로 쓰는 전송은 MySQL에서 SQLite의 글자 열과 GeoPackage 열로만 확인했다.
  - 좌표 순서: MySQL에 `POINT(37.5 127)`(SRID 4326, 위도 먼저), MariaDB에 `POINT(127 37.5)`로 넣은 점은 GeoPackage 값에서 x가 127(경도), y가 37.5다. 글자 열에는 `SRID=4326;POINT (127 37.5)`로 들어간다.
  - PostgreSQL의 배열, `point`, `jsonb`와 그 NULL: SQL Server, MySQL, Oracle, SQLite의 글자 열. NULL 배열: MariaDB, SQL Server, Oracle의 숫자, 참거짓, UUID, 날짜, 시각, 이진 열.
  - 내보낸 SQL을 실행해 `typeof`와 `hex`를 원본과 맞췄다. SQL 생성과 Copy As SQL은 글을 읽어 확인했다.
  - CSV 가져오기: GeoPackage 열과 글자 열.
- 남은 것
  - 새 테이블의 열은 아래 "다른 DB의 기하를 옮길 새 열"의 형식이다(작업 1355).
  - WKT 글자는 좌표의 열일곱째 유효 숫자를 잃을 수 있다. GeoPackage 값끼리는 바이트라서 해당하지 않는다.
  - 그리드에서 기하 칸은 고칠 수 없다. 전과 같다.
  - 확인하지 못한 것: LibSQL과 Cloudflare D1, SQL Server의 기하를 SQLite의 기하 열로 옮기기, 글자로 나타낼 수 없는 값의 거절(앱에서 이 거절에 닿은 복사가 없었다).

## SQL Server의 기하 열 (2026-12-28, 작업 1056)

- 증상
  - `geometry` 열이 든 행은 복제해서 저장할 수 없고 테이블 복사, 16진수가 든 CSV 가져오기도 실패했다("binding not supported", "Can't copy object value"). `geography`는 되었다.
  - `geography`는 다른 좌표계의 값을 말없이 바꿨다. MariaDB의 SRID 4269인 점을 옮기면 SRID 4326인 점이 되고 전송은 "성공"으로 끝났다. 좌표는 같지만 가리키는 자리가 다르다.
- 원인
  - 드라이버는 두 형식을 똑같이 바이트로 주고받는데, 모델은 `geography`만 이진 값으로, `geometry`는 객체로 다뤘다. 객체 처리기는 바이트를 복사하지 못한다.
  - 다른 DB의 기하는 WKT 글로 보낸다. 글에는 SRID가 없고, 서버는 글로 받은 값에 정해진 SRID를 준다: `geography`는 4326, `geometry`는 0.
- 고침
  - `geometry`도 이진 값이다(`SQLServerDataType`). SQL Server끼리는 서버의 바이트가 그대로 가므로 SRID, Z와 M, 곡선이 남는다.
  - 다른 DB의 값은 SRID와 함께 저장한다(`SQLServerSpatialValueHandler`, 작업 1100). 26.5.1까지는 SRID가 바뀔 값을 거절했다.
  - 값을 글자로 쓰는 전송은 WKT에 따옴표를 붙인다. 전에는 구문 오류로 실패했다.

| 원본 값의 SRID | `geography` 열 | `geometry` 열 |
|---|---|---|
| 4326 | 저장(4326) | 저장(4326). 26.5.1까지는 거절 |
| 0 또는 모름 | 저장. 전처럼 4326이 된다 | 저장(0) |
| 그 밖의 값 | 저장(그 값). 26.5.1까지는 거절 | 저장(그 값). 26.5.1까지는 거절 |
| `sys.spatial_reference_systems`에 없는 값(평면 좌표계 등) | 서버가 거절(24204) | 저장(그 값) |

- **SRID를 함께 보내는 방법**(작업 1100)
  - 값은 `SRID=4269;POINT(1 2)`라는 글 하나로 묶고, 문장의 식이 그 글을 나눠 `STGeomFromText`에 준다(`DBDValueBinder`). 전송 엔진은 열마다 매개 변수가 하나라고 세므로 둘로 나누지 않았다.
  - SRID가 문장이 아니라 값에 있어 SRID가 다른 행도 같은 문장으로 간다. NULL, 바이트, 서버가 SRID를 정하는 글은 전처럼 매개 변수 하나다.
  - `STGeomFromText`는 도형이 올바른지를 서버가 확인하게 한다. 바이트를 앱에서 만들면 그 표시도 앱이 정해야 한다.
  - 값을 글자로 쓰면 `geometry::STGeomFromText(N'POINT(1 2)', 4269)`가 된다. SQL Server는 `POINT Z (1 2 3)`의 `Z`와 `ZM`을 읽지 못하고 세 번째와 네 번째 수를 Z와 M으로 읽으므로 그 낱말을 뺀다.
- **글자 열과 CSV의 WKT**(작업 1100): `POINT(1 2)`나 `SRID=4269;POINT(1 2)`를 받는다. 26.5.1까지는 모든 글을 16진수로 읽어 "Invalid hexadecimal digit"으로 거절했다. 괄호나 `EMPTY`가 있는 글은
  16진수일 수 없으므로 둘이 섞이지 않는다. 빈 글은 숫자 열처럼 NULL이 된다.
- **문장 다시 쓰기**(작업 1100, `ExecuteBatchImpl.getStatementForm`): 묶음은 NULL의 자리가 같으면 앞 행의 문장을 다시 썼다. 매개 변수를 식으로 감싸는 열은 식이 값마다 다를 수 있어 그 글도 비교한다. Altibase 계열의
  기하는 식에 SRID가 들어 있어(`GEOMFROMTEXT(?, 4326)`) 다음 행이 앞 행의 SRID로 저장될 수 있었다. 값을 글자로 쓰는 전송은 이런 열에 값 대신 `?`를 남겼다. 두 가지는 코드에서 확인했다. Altibase 계열과 Hive 서버는 없다.
- **26.4.3까지 옮긴 테이블 확인:** 원본에서 `SELECT ST_SRID(g), COUNT(*) FROM t GROUP BY ST_SRID(g)`, 대상에서 `SELECT g.STSrid, COUNT(*) FROM t GROUP BY g.STSrid`를 실행해 비교한다. 원본에
  4326과 0이 아닌 SRID가 있는데 대상이 모두 4326이면 그 행이 잘못 저장된 것이다. 앱이 자동으로 고치지는 않는다.
- PostgreSQL과 MariaDB의 새 테이블로 옮기면 열이 `bytea`와 `LONGBLOB`이 되고 값은 SQL Server의 형식이다. 거기서 기하로 쓸 수 없다. MariaDB의 `GEOMETRY` 열로 옮기는 것은 전처럼 거절한다.
- 확인(SQL Server 2022)
  - MariaDB와 MySQL의 점(SRID 4326, 0, 4269), 선, NULL을 두 형식의 열로. 첫 행이 NULL일 때와 아닐 때.
  - SQL Server끼리: NULL, SRID가 다른 점과 다각형, Z와 M이 있는 점, 호. 이미 있는 테이블과 새 테이블.
  - 위의 전송은 묶음, 한 행씩, 값을 글자로 쓰기, 여러 행 INSERT로 실행했다. 새 테이블은 묶음으로, MySQL은 묶음으로만 실행했다.
  - 격자의 행 복제, 칸 고치기, 행 지우기와 그 실행 취소 스크립트, 16진수로 편집, 공간 보기, SQL 생성, Copy As SQL, 데이터 비교(SRID만 다른 값도 다르다고 나온다)와 그 스크립트.
  - 작업 1100: MariaDB와 MySQL의 SRID 0, 4326, 4269, 4258, 26910과 NULL, CSV와 PostgreSQL 글자 열의 WKT(SRID가 있는 것과 없는 것, Z, ZM, 빈 도형, 16진수, 빈 글)를 두 형식의 열로. 묶음, 한 행씩, 여러 행 INSERT, 값을
    글자로 쓰기. MySQL의 위도와 경도도 그대로다. 테이블의 UPDATE와 그 스크립트.
- 남은 것
  - `POINT M (1 2 3)`처럼 M만 있는 WKT는 서버가 거절한다(24142). 앱이 만든 새 열에서는 앱이 먼저 행과 열을 말하며 거절한다(아래 "다른 DB의 기하를 옮길 새 열").
  - Chromite Agent의 `copyTable`도 이 처리기를 쓴다(작업 1329, [ai-agent.md](ai-agent.md) "copyTable의 기하와 객체").
  - 확인하지 못한 것: PostGIS(시험 서버에 확장이 없다), SQL Server 2025의 `json`과 `vector`, 사용자 CLR 형식.

## 트리거가 결과를 내는 테이블 (2026-12-28, 작업 959)

SQL Server에서 `INSERT` 트리거가 행을 고치거나 `SELECT`한 뒤 오류를 내면, 거절되거나 롤백된 행이 없는데도 데이터 전송이 "성공"으로 끝났다. 트리거가 있는 테이블에서 행 수도 트리거의 것이 나왔다.

**원인**(mssql-jdbc 13.4, SQL Server 2022에서 잰 것). 서버는 한 문장에 여러 답(트리거의 행 수와 결과, 오류, 문장 자신의 행 수)을 보낸다. 오류가 첫 답 뒤에 오면 끝까지 읽어야 보인다. 읽지 않던 길은 셋이다.

| 보내는 방법 | 읽던 것 | 지금 |
|---|---|---|
| 값을 글자로 쓰는 INSERT(매개 변수 없는 문장) | 첫 답만 | `SQLServerStatement`가 끝까지 읽음 |
| 여러 행 INSERT | 문장 하나를 드라이버의 일괄 처리로 보냄. 드라이버가 결과 뒤의 `RAISERROR`를 알리지 않고 트리거의 행 수를 줌 | 답을 끝까지 읽는 문장(`DBCStatement.isEveryAnswerRead`)은 바로 실행 |
| 기본(드라이버의 일괄 처리) | 위와 같음. 트리거가 `SELECT`부터 하면 오류가 없어도 실패 | 트리거가 있는 테이블과 뷰만 `ExecuteBatchWithInsertRequests`로 보냄 |

**트리거가 있는 테이블과 뷰로 보내기**

- 요청 하나에 한 행짜리 INSERT를 64개까지 싣고 답을 끝까지 읽는다. 여러 행 INSERT 하나로 바꾸지 않는다. 트리거가 행마다가 아니라 문장마다 한 번 실행되어, 한 행만 다루는 트리거가 나머지 행을 빠뜨린다.
- 켜진 트리거가 있는지는 넣기 직전에 서버에 묻는다(`sys.triggers`, 종류는 가리지 않음). `INSERT` 권한만 있는 사용자도 자기가 넣을 수 있는 테이블의 트리거를 본다. 답이 없거나 물을 수 없으면 있는 것으로 다룬다. 느릴 뿐 틀리지 않는다.
- 뷰는 늘 있는 것으로 다룬다. 아래 테이블의 트리거도 실행되는데 뷰를 보고는 알 수 없다.
- NULL을 받는 열에는 NULL을 보내고, 나머지 NULL인 열은 전처럼 INSERT에서 뺀다("기본값이 있는 열의 NULL"). 그래서 뺀 열이 같은 이웃한 행만 한 요청에 싣는다.
- 요청의 행 수는 64, 32, 16, …, 1이다. 서버는 요청의 글마다 계획을 만들어 두는데, 글은 NULL인 열의 모양마다 많아야 일곱 가지이고 넣는 행의 수가 달라도 늘지 않는다. 매개 변수는 요청마다 2,000개까지다(서버의 한도 2,100). 열이
  1,000개를 넘는 테이블은 한 행씩 간다.
- 트리거가 없는 테이블은 전과 같은 길, 같은 속도다. 100,000행 CSV(열 2개): 트리거 없음 3.4–4.8초 → 3.4–3.7초, 트리거 있음 7.6–8.0초 → 20.4–20.5초.
- 뒤에 트리거를 지우거나 끄면 다음 전송부터 드라이버의 일괄 처리로 돌아간다.

**행 수와 오류**

- "rows modified"는 보낸 행의 수다. 요청의 답 가운데 어느 것이 INSERT의 것인지 알 수 없고, 트리거의 행 수를 쓰면 틀린다.
- **`INSTEAD OF` 트리거가 오류 없이 버린 행은 보이지 않는다.** 5행을 보내 4행이 저장되어도 5행으로 센다.
- `PRINT`, 심각도 10 이하의 `RAISERROR`, 트리거에 `SET NOCOUNT ON`이 없는 것은 오류가 아니다. 넣기는 그대로 끝난다.
- **트리거가 `RAISERROR`(심각도 11 이상)만 하고 롤백하지 않아도 이제 전송이 실패한다.** 행을 받아들이는 트리거라도 그렇다. 전에는 앞에 다른 답이 있을 때만 성공으로 나왔고, 앞에 답이 없거나 한 행씩 넣을 때는 전에도 실패했다. SSMS도 오류로
  보여 준다. 자동 커밋에서 한 행씩 넣으면 오류 창이 그 행을 넣지 못했다고 말하지만 행은 저장되어 있다. 서버가 문장을 되돌리지 않기 때문이다.
- 요청이 실패하면 그 요청의 행 가운데 어느 것이 실패했는지는 모른다. 오류 창에서 **Skip**을 고르면 그 요청의 행(64행까지)을 건너뛴다. 드라이버의 일괄 처리에서는 한 번에 읽은 행(기본 10,000행) 전부였다.
- 자동 커밋에서는 `THROW`나 `ROLLBACK`이 요청을 끝내 그 뒤 행이 저장되지 않고, `RAISERROR`는 뒤 행도 저장된다. 그래서 오류는 앞 요청까지를 "확실히 저장됨"으로, 실패한 요청을 "알 수 없음"으로 말한다. 끊긴 연결도 같다.

jTDS와 Sybase 드라이버는 전과 같다. 답을 되풀이하는 드라이버가 있어 묻지 않는다([swing-grid-editing.md](swing-grid-editing.md) "행을 바꾸지 못한 저장"). 다른 데이터베이스의 드라이버는 바꾸지 않았다.

### 확인 (2026-12-28, `chromite/task-959-trigger-answers`)

SQL Server 2022, 5행 CSV, 트리거가 id 3을 거절. 저장된 행은 두 번째 연결로 읽었다. "일괄"은 기본, "여러 행"은 문장당 2행, "글자"는 값을 글자로 씀.

| 트리거 | 방법 | 전 | 후 |
|---|---|---|---|
| UPDATE, SELECT 뒤 `THROW` 또는 `ROLLBACK` | 글자 | 성공, 4–5행만 저장 | 실패, 0행 |
| 마지막 행에서 `ROLLBACK` | 글자 | 성공, 0행 | 실패, 0행 |
| UPDATE, SELECT, 행을 지우고 `RAISERROR` | 일괄 | 성공 5행, 3행이 없음 | 실패, 0행 |
| 같음 | 여러 행 | 성공, 3행과 4행이 없음 | 실패, 0행 |
| `INSTEAD OF`, SELECT, `RAISERROR` | 일괄, 여러 행 | 성공, 거절된 행이 없음 | 실패, 0행 |
| UPDATE, SELECT, `RAISERROR`만 | 일괄, 여러 행, 글자 | 성공, 5행 | 실패, 0행 |
| UPDATE, SELECT(거절 없음) | 여러 행 | "3행" | "5행" |
| 3행을 고치고 SELECT(거절 없음) | 일괄 / 여러 행 | "15행" / "9행" | "5행" |
| `SET NOCOUNT ON`, SELECT(거절 없음) | 일괄 | 실패 | 성공, 5행 |
| 자동 커밋, 200행 중 150행에서 지우고 `RAISERROR` | 일괄 | 성공, 199행 | 실패, "확실히 128행, 129–192행은 알 수 없음", 191행 저장 |
| 200행 중 150행에서 `THROW`, Skip | 일괄 | 0행 | 136행 |

값은 드라이버의 일괄 처리로 넣은 것과 서버에서 비교해 같다: `varchar`·`nvarchar(max)`·`varbinary(max)`·`varchar(max)`·`datetime2`·`datetimeoffset`·`time`·`date`·`smalldatetime`·`money`·`decimal`·`bit`·`uniqueidentifier`·`float`·`real`·`bigint`와
NULL 300행, 열 200개 300행, 열 1,020개 70행, 자동 생성 열 옮기기(`IDENTITY_INSERT`) 150행, 모든 열이 NULL인 70행. 중복 행 건너뛰기, Retry, 몇 행마다 커밋, 취소는 전과 같다. `@@ROWCOUNT`를 보거나 임시 테이블을 쓰는 트리거는 행마다 1행으로 실행된다.

## 이진 열에 넣는 글 (2026-12-28, 작업 1000)

- 증상: 다른 연결의 JSON, XML, CLOB 값을 이진 열(`bytea`, `LONGBLOB`, `varbinary`, SQLite `BLOB`)로 옮기면, ASCII가 아닌 글자가 하나라도 있는 글은 끝이 잘렸다. `{"a":"가나"}`는 `{"a":"가`가 되었다.
  오류도 알림도 없었다. 열이 이진인 줄 모르고 만나는 경우도 있다: XML 열은 MySQL과 MariaDB의 새 테이블에서 `LONGBLOB`이 되고, Oracle `XMLTYPE`은 SQL Server에서 `varbinary(2000)`이 된다.
- 원인: 메모리에 든 글의 `getContentLength()`는 글자 수인데 `JDBCContentBytes.updateContents`가 그만큼의 바이트만 읽었다. 파일에 둔 긴 CLOB(10,000자부터)은 길이가 바이트 수라 잘리지 않았다.
- 고침
  - `JDBCContentBytes.updateContents`가 스트림을 끝까지 읽는다.
  - `JDBCContentBLOB`은 길이를 받아야 하는 드라이버에 스트림을 세어 바이트 수를 준다(`ContentUtils.calculateContentLength`). 길이 없는 메서드가 있는 드라이버는 전과 같다.
- 바이트의 문자 집합
  - 드라이버가 글로 준 값(PostgreSQL과 MySQL의 JSON, SQLite의 글)과 CLOB은 원본 연결의 `content.hex.encoding`(Options > Binary and LOB)을 쓴다. 기본값은 UTF-8이고 PC의 설정을 따르지 않는다.
  - XML은 늘 UTF-8이다.
- 다른 곳에서 쓰는 길이는 버퍼의 크기, 진행 표시, 메모리와 파일을 가르는 기준이라 값이 달라지지 않는다. Base64로 쓰는 내보내기는 이진 값만 그 길로 가고, 이진 값의 길이는 바이트 수다.
- 확인
  - PostgreSQL `json`, MySQL `json`, SQL Server `xml`, Oracle `clob`, SQLite의 글을 PostgreSQL, MariaDB, SQL Server, Oracle, SQLite의 이진 열로 보내 길이와 끝 바이트를 맞췄다.
    1~4바이트 글자, 60,000바이트와 100,000바이트의 글, 빈 글, NULL이다. Oracle은 빈 글을 NULL로 저장한다.
  - XML을 새 테이블로: MySQL, MariaDB, SQL Server(원본이 Oracle), SQLite.
  - 결과 격자의 파일 불러오기와 위 행 복사, CSV 가져오기, Agent의 `copyTable`은 이 길을 쓰지 않는다. 고치기 전에도 잘리지 않았다.
  - CSV, JSON, 텍스트, XML, DbUnit 내보내기의 Base64와 16진수(DbUnit은 Base64만, 텍스트는 SQLite에서만).
- 남은 것
  - `content.hex.encoding`을 UTF-8이 아닌 것으로 바꾸면 그 문자 집합에 없는 글자는 이진 열에 `?`로 들어가고 알리지 않는다.
  - 길이를 받아야 하는 드라이버는 실제 드라이버가 아니라 같은 오류를 내는 가짜 문장으로 확인했다.

### 다른 DB의 글은 글의 바이트 (작업 1012)

- 규칙: 원본 DB의 글자 열(`varchar`, `text`, CLOB)을 이진 열에 넣으면 그 글의 UTF-8 바이트를 저장한다. 모든 대상에서 같다. 16진수로 보이는 글도 글이다.

  | 대상 열 | 전 | 지금 |
  |---|---|---|
  | SQL Server `varbinary`, `binary`, `image` | '12'가 `0x12`, '0x12'도 `0x12`. 'abc'와 한글에서 복사가 멈춤 | `0x3132`, 글자의 바이트 |
  | Oracle `BLOB` | 'abc'가 `0ABC`, '12'가 `0x12`. '0x12'와 한글은 거절(ORA-01465) | 글자의 바이트 |
  | PostgreSQL `bytea`, MySQL·MariaDB `BLOB`, SQLite `BLOB`, Oracle `RAW` | 글자의 바이트. 'é'는 한 바이트 `E9`. 한글에서 복사가 멈춤 | 글자의 바이트. 'é'는 `C3A9` |
  | 같은 연결 안의 긴 글(Oracle `CLOB`, SQL Server `nvarchar(max)`) | 서버가 거절 | 글자의 바이트 |
  | PostgreSQL 대량 로드(`COPY`) | 모든 이진 값이 글 `decode('…','hex')`가 됨. 원본이 `bytea`여도 같다 | 같은 바이트 |

- 원인: 값 처리기는 글을 사용자가 격자에 친 것으로 보고, 격자가 이진 값을 보이는 형식으로 읽는다. SQL Server의 형식은 16진수이고 Oracle은 서버가 16진수로 읽는다. 원본이 DB인지는 전송만 안다.
- 고침: `DatabaseTransferConsumer.getTextBytes`가 글을 바이트로 바꿔 처리기에 넘긴다. `PostgreCopyLoader`는 `bytea`를 `COPY`가 읽는 `\x…`로 쓴다.
- 파일(CSV)의 글은 바꾸지 않는다. 내보낸 파일에는 바이트가 글로 들어 있다.
- 글이 그 형식의 값인 열은 전과 같다: SQL Server `uniqueidentifier`, `hierarchyid`, `geography`와 기하 형식. SQL Server는 `hierarchyid`에 아무 바이트나 저장하고 읽지 못한다.
- 저장된 작업: SQL Server와 Oracle `BLOB`에 16진수 글을 넣던 작업은 결과가 달라진다. 원본 쿼리에서 바이트로 바꿔야 한다(PostgreSQL `decode(열, 'hex')`). 다른 대상은 ASCII가 아닌 글자만 달라진다.
- 확인: PostgreSQL, SQL Server, Oracle, MySQL, MariaDB, SQLite의 짧은 글과 긴 글 열 열 가지를 이진 열 열한 가지로. 'abc', '12', '0x12', '0abc', '한글', 'DEADBEEF', 빈 글, NULL.
  한 행씩, 묶음, 여러 행 INSERT, 값을 글자로 쓰기, PostgreSQL 대량 로드. Oracle은 빈 글을 NULL로 저장한다.

## PostgreSQL 값의 글 (2026-12-28, 작업 1063)

- 값을 서버가 읽는 글로 써서 보내는 길이 넷 있다: 배열과 복합 값의 바인딩, 대량 로드(`COPY`), 값을 글자로 쓰는 INSERT, SQL 내보내기와 SQL 생성.
  이 글 가운데 일부가 서버가 읽는 글이 아니었다. 서버가 거절한 것도 있고, 다른 값으로 조용히 저장된 것도 있다.

  | 열 | 길 | 전 | 지금 |
  |---|---|---|---|
  | `xml` | 대량 로드 | 글 `[XML]`이 저장됨 | 같은 값 |
  | `xml[]` | 모두 | 요소마다 `[XML]`이 저장됨 | 같은 값 |
  | `bytea[]`, `bytea` 필드가 있는 복합 형식 | 모두 | 글 `decode('…','hex')`의 바이트가 저장됨 | 같은 바이트 |
  | `money[]` | 모두 | `$1,234.56`이 `$1.00`과 `$234.56` 두 요소로 저장됨 | 같은 값 |
  | 첫 번호가 1이 아닌 `text[]`(`[0:1]={a,b}`) | 모두 | 글 `[0:1]={a,b}`가 든 요소 하나로 저장됨 | 같은 값. 첫 번호도 같다 |
  | 첫 번호가 1이 아닌 다른 배열 | 모두 | 거절 | 같은 값. 첫 번호도 같다 |
  | `bytea`가 바탕인 도메인 | 한 행씩, 묶음 | ASCII가 아닌 바이트가 U+FFFD의 바이트로 저장되고, `00`이 있으면 거절 | 같은 바이트 |
  | `bytea`가 바탕인 도메인 | 값을 글자로 쓰기 | 글 `decode('…','hex')`의 바이트가 저장됨 | 같은 바이트 |
  | `bytea`가 바탕인 도메인 | 대량 로드 | 거절 | 같은 바이트 |
  | `varbit`의 NULL | 대량 로드 | 빈 비트열이 저장됨 | NULL |
  | `bit(n)`의 NULL | 대량 로드 | 거절 | NULL |
  | NULL이 든 `bit(n)[]`, `varbit[]`, 비트 필드가 NULL인 복합 값 | 모두 | 거절 | 같은 값 |
  | `bit(n)`이 바탕인 도메인 | 한 행씩, 묶음 | 거절 | 같은 값 |

- 원인: 배열 요소와 복합 값의 필드를 SQL 리터럴이나 격자에 보이는 글로 썼다. `COPY`도 열의 값을 그렇게 썼다. 도메인은 바탕 형식이 무엇인지 모른 채 글로 다뤘다.
- 고침
  - `PostgreArrayValueHandler.getServerText`가 서버의 입력 함수가 읽는 글을 한곳에서 만든다. 배열, 복합 값, `COPY`가 이것을 쓴다. 이진 값은 `\x…`, XML과 JSON은 그 글, 날짜와 시각은 서버의 형식이다.
  - 배열 글의 요소는 형식과 관계없이 쉼표, 따옴표, 백슬래시, 빈칸이 있으면 묶는다.
  - 첫 번호가 1이 아닌 배열은 차원마다 첫 번호를 가진다(`PostgreBoundedCollection`). 격자와 값 패널도 서버의 글(`[0:1]={a,b}`)을 보인다.
  - `PostgreValueParser`가 배열과 복합 값 안의 `bytea`를 바이트로 읽는다. 전에는 글 `\x00ff`의 바이트로 읽었다.
  - 도메인은 바탕 형식의 번호, 종류, 값 처리기를 가진다(`PostgreDataType.resolveValueTypeFromBaseType`, `PostgreValueHandlerProvider`). 도메인이 바탕인 도메인도 같다.
  - `timestamptz`가 바탕인 도메인은 오프셋을 쓴다. 서머타임이 끝나는 시간의 값이 한 시간 다른 값이 되지 않는다.
  - 날짜 글의 해가 10000 이상이면 앞에 `+`를 붙이지 않는다. 서버가 `+12026-06-01`을 읽지 못한다.
- 글로 쓸 수 없는 값은 거절하고 열과 까닭을 말한다. `[XML]` 같은 자리 표시 글은 쓰지 않는다. 다른 DB의 객체와 컬렉션(Oracle 객체, `VARRAY`)도 PostgreSQL 배열이나 복합 열에 넣지 않는다.
- 격자와 SQL 글
  - 배열과 복합 칸에서 `bytea` 요소에 친 `\x4142`는 두 바이트다. 다른 글은 서버의 `bytea` 이스케이프 형식으로 읽는다.
  - 도메인이 `bytea`인 칸은 `bytea` 칸과 같은 이진 편집 칸이다. 전에는 저장할 때 서버가 거절했다.
  - SQL 생성과 SQL 내보내기의 배열 글에서 날짜 요소에 붙던 작은따옴표가 없어졌고, 비트가 바탕인 도메인의 값은 따옴표로 묶는다(`'010'`).
- 확인: 형식과 도메인 100가지를 한 행씩과 대량 로드로 PostgreSQL에서 PostgreSQL로 복사해 서버가 준 글을 맞췄다. NULL, 빈 배열, NULL 요소, 배열의 배열, 첫 번호가 1이 아닌 배열, 도메인의 도메인, 배열과 복합 형식이 바탕인 도메인,
  복합 형식의 배열이 들어 있다. 값을 글자로 쓰는 INSERT와 여러 행 INSERT, 격자 저장, 내보낸 SQL을 다시 실행한 결과도 맞췄다.
- 남은 것
  - 확장이 있는 `hstore`, `geometry`, `geography`는 확인하지 못했다.

### 글자 열에 넣는 배열과 복합 값

- 증상: PostgreSQL의 배열과 복합 값을 `varchar`, `text`, `CLOB` 같은 글자 열로 옮기면 26.5.1까지는 앱이 만든 글이 저장되었다. `text[]`는 `{'007','a,b'}`, 복합 값은 `[5, b c, null]`이었다. 서버의 글이
  아니어서 다시 배열로 읽으면 다른 값이 된다. SQLite에는 격자에 보이는 글이 저장되었다.
- 원인: 글자 열의 값 처리기는 배열이나 복합 값의 형식을 모르고 `toString`의 글을 썼다.
- 고침: 값이 나온 데이터 원본에 글을 묻는다(`JDBCDataSource.getServerText`, 부르는 곳은 `JDBCAbstractValueHandler.getTextForm`). 대상 열은 다른 DB의 것일 수 있으므로 대상이 아니라 원본이 답한다. PostgreSQL은
  배열의 바인딩과 `COPY`가 쓰는 글(`PostgreArrayValueHandler.getServerText`)로 답한다.
- 서버의 글과 맞추려고 두 가지를 바꿨다. 서버는 둘 다 전의 글도 읽는다.
  - 복합 값의 필드에 빈칸이 있으면 묶는다: `(5,"b c",)`. 격자의 글도 이렇게 보인다.
  - 배열과 복합 값 안의 참과 거짓을 `t`, `f`로 쓴다. SQL 생성과 내보내기의 글도 같다. 격자는 전과 같다.
- 답하지 않는 데이터 원본(ClickHouse, H2, generic)의 배열은 전과 같은 글이다.
- 확인: 배열과 복합 형식의 열 27개를 PostgreSQL, SQL Server, MySQL, MariaDB, Oracle, SQLite의 글자 열로 옮겨 서버의 `::text`와 맞췄다. 24개가 같고, 같지 않은 셋은 아래에 적었다. 긴 글자 열과 대량 로드도 같다. 같은 형식의 PostgreSQL 열로 한 행씩과 대량 로드로 복사한 값, SQL 생성의 글을 서버가 읽은 값은 27개 모두 원본과 같다.
- 서버와 다른 채로 두는 글: 값은 같고 PostgreSQL이 다시 읽으면 같은 값이다.
  - 실수의 글: `100000.0`과 `1.0E300`(서버는 `100000`, `1e+300`). 배열이 아닌 실수 열을 옮길 때의 글과 같다.
  - `box[]`의 요소에 따옴표가 있다. 구분자가 `;`여서 서버는 쉼표를 묶지 않는다.

### varbit의 빈 비트열

- 증상: `varbit`의 빈 비트열(`B''`)을 다른 테이블로 복사하면 알림 없이 NULL이 되었다. 대량 로드와 값을 글자로 쓰는 INSERT는 그대로 저장했다.
- 원인: `PostgreBitStringValueHandler`가 모든 빈 글을 NULL로 묶었다. 격자에 친 빈 글과 파일의 빈 칸이 NULL이라는 뜻이기 때문이다.
- 고침: 처리기가 서버에서 읽거나 복사한 빈 비트열을 따로 가려 둔다(`EMPTY`). 친 빈 글은 가리지 않으므로 전처럼 NULL이다. 파일의 빈 칸은 `DatabaseTransferConsumer`가 NULL로 넘긴다.
- 이제 이렇게 저장한다.
  - 다른 DB나 테이블에서 온 빈 비트열과 빈 글: 빈 비트열. 길이가 정해진 `bit(n)`에는 서버가 빈 글을 거절한다.
  - 파일의 빈 칸: 언제나 NULL. **동작이 바뀐 곳이다.** 전에는 대량 로드와 값을 글자로 쓰는 INSERT가 `varbit`에 빈 비트열을 넣었고, `bit(n)`에서는 대량 로드가 실패했다.
  - 격자에 친 빈 글: NULL

### 비트 형식이 바탕인 도메인

- 증상: `varbit`이나 `bit`가 바탕인 도메인 열로 복사하면 알림 없이 다른 비트가 저장되었다. 도메인 열에서 숫자 열로 복사하면 비트의 글을 십진수로 읽었다.

  | 원본 | 대상 | 전 | 이제 |
  |---|---|---|---|
  | `varbit` `0001` | `varbit` 도메인 | `1` | `0001` |
  | `varbit` `1010` | `varbit` 도메인 | `10` | `1010` |
  | `varbit` `101` | `varbit` 도메인 | 서버가 거절 | `101` |
  | `bit(4)` `0001` | `bit(4)` 도메인 | 서버가 거절 | `0001` |
  | `varbit` 도메인 `1010` | `int` | `1010` | `10` |

- 원인: 데이터 옮기기가 비트 열을 형식의 이름(`bit`, `varbit`)으로만 알아보았다. 도메인은 자기 이름을 가지므로 대상을 숫자 열로 보고 비트를 수로 바꾸었다(`1010` → 10).
- 고침: 값 처리기가 비트열을 다룬다고 말한다(`DBDBitStringValueHandler`). PostgreSQL은 도메인을 바탕 형식까지 풀어서 처리기를 고르므로 도메인의 도메인도 같다.
- 넣는 방식(한 행씩, 여러 행, 값을 글자로 쓰는 INSERT, 대량 로드)과 원본 DB(MySQL의 `bit(n)`도 같은 길이다)에 관계없이 같다.
- 전부터 맞던 것: 도메인의 배열과 도메인이 든 복합 형식, 글자 열로 복사, SQL 내보내기, Agent의 `copyTable`에서 비트 열로 복사.
- **이미 저장된 값 찾기.** 잘못된 값은 26.4.3까지의 버전으로 도메인 열에 복사한 비트열에만 있고, 0과 1만으로 된 십진수(`0`, `1`, `10`, `11`, `100` …)다. 앞의 0이 없다.
  1. 비트 형식이 바탕인 도메인 열을 찾는다.

     ```sql
     WITH RECURSIVE d AS (
       SELECT oid, typbasetype FROM pg_type WHERE typtype = 'd'
       UNION ALL
       SELECT d.oid, t.typbasetype FROM d JOIN pg_type t ON t.oid = d.typbasetype WHERE t.typtype = 'd')
     SELECT a.attrelid::regclass, a.attname
     FROM d JOIN pg_attribute a ON a.atttypid = d.oid JOIN pg_class c ON c.oid = a.attrelid
     WHERE d.typbasetype IN ('bit'::regtype, 'varbit'::regtype) AND c.relkind IN ('r', 'p') AND NOT a.attisdropped;
     ```

  2. 복사한 원본과 키로 견준다. 고칠 값은 원본에 있다. 저장된 값만으로는 원본을 되살릴 수 없다(`10`은 `1010`일 수도 `001010`일 수도 있다).

     ```sql
     SELECT t.id, s.v, t.v FROM target t JOIN source s USING (id) WHERE t.v::varbit IS DISTINCT FROM s.v::varbit;
     ```

### 대량 로드의 열

- 증상
  - PostgreSQL 대량 로드는 대상 테이블의 열을 일부만 짝지으면 늘 실패했다(`missing data for column "…"`). 기본값이나 identity가 있는 열을 비워 둘 수 없었다.
  - 대량 로드를 시작하면 앱이 가진 그 테이블의 열 목록에서 시스템 열(`ctid`, `xmin` 등)이 사라졌다. 새로 고칠 때까지 돌아오지 않았다.
- 원인: `COPY`에 열 목록을 주지 않아 서버가 모든 열을 기다렸다. `PostgreCopyLoader`가 시스템 열을 빼려고 테이블이 가진 목록을 바로 고쳤다.
- 고침: 짝지은 열의 이름만 `COPY`에 준다(`COPY t (id,v) FROM STDIN …`). 나머지 열은 서버가 기본값, identity, NULL로 채운다. 테이블의 목록은 읽기만 한다.
- 확인: 기본값이 있는 열, identity 열과 순서가 다른 열, 생성된 열, 지운 열이 있는 테이블과 따옴표가 든 열 이름. 로드 뒤의 열 목록.

### 대량 로드의 오류

PostgreSQL의 대량 로드는 행을 임시 CSV 파일에 모아 끝에 한 번 보낸다. 서버는 파일의 끝에서 빠진 행을 알 수 없으므로, 모든 행을 보내거나 하나도 보내지 않는다(작업 1096).

- 어떤 오류든 COPY를 보내지 않고, 이번 실행의 행이 대상에 남지 않으며, 오류가 그것을 말한다(`DatabaseTransferConsumer.stopLoad`).
  - 임시 파일을 쓰거나 닫지 못함: 오류가 파일 이름과 이유를 말한다. 그 뒤에는 파일에 더 쓰지 않는다(`PostgreCopyLoader.stopLoad`).
  - 앱이 거절한 행
  - 원본을 끝까지 읽지 못함: 원본이 DB이면 문장이 닫힐 때 소비자가 끝난다. 이때는 읽기가 다 됐는지 알 수 없어서 읽기가 돌아온 뒤에 끝낸다(`DatabaseTransferProducer.DeliveryCounter.readRows`).
  - 서버가 COPY를 거절함
- 롤백 알림도 이번 실행의 행이 남아 있지 않다고 말한다. 구간으로 나눠 읽어 앞 구간을 커밋했으면 커밋한 행이 남아 있다고 말한다.
- 비우고 넣는 작업은 비우기도 롤백한다. 트랜잭션을 끄고 넣으면 비우기가 바로 커밋되며, 오류가 전에 있던 행이 없다고 말한다. 대량 로드가 아닌 넣기에서 비우기가 커밋된 뒤의 읽기 오류도 같다.
- 원본을 구간으로 나눠 읽으면 구간마다 COPY를 보낸다. 실패한 구간은 하나도 들어가지 않고, 오류가 앞 구간에서 들어간 행 수를 말한다.
- 오류가 난 행 건너뛰기는 대량 로드에 없다. 마법사는 대량 로드를 켜면 "고유 키를 어기는 행 건너뛰기"와 중복 키 처리를 끄고, 다시 시도와 건너뛰기를 묻는 질문은 INSERT에서만 나온다. 행을 건너뛰려면 대량 로드를 끈다.
- 실패하거나 취소해도 파일을 닫고 지운다. 닫지 않은 파일은 지워도 디스크 공간을 차지한다.
- 전과 후(PostgreSQL. 디스크가 찬 것은 파일 쓰기에 오류를 넣어 흉내 냈다)

  | 경우 | 전 | 후 |
  |---|---|---|
  | 200,000행 중 행을 쓰다 한 번 실패하고 그 뒤 공간이 생김 | 오류. 114,234행이 커밋되었고 그 가운데 4,427행은 중복 | 오류. 0행 |
  | 같은 경우, 비우고 넣기 | 오류. 전에 있던 행이 없어지고 114,234행이 커밋됨 | 오류. 전에 있던 행 그대로 |
  | 계속 실패함 | 오류. 0행. 파일을 닫지 않음 | 오류. 0행 |
  | 닫을 때만 실패함 | 성공 | 오류. 0행 |
  | 4,000행 가운데 3,000번째 행을 앱이 거절함 | 오류. 2,999행이 커밋됨 | 오류. 0행 |
  | 원본 뷰를 읽다가 60,000번째 행에서 실패함 | 오류. 50,000행이 커밋됨(오류가 그 수를 말함) | 오류. 0행 |
  | 서버가 값을 거절함 | 오류. 0행. 작업 기록에는 "IO error" | 오류. 0행. 작업 기록에 서버의 오류 |
  | 취소 | 0행. 파일을 닫지 않음 | 0행 |

- 26.4.3까지의 버전에서 한 대량 로드를 확인하는 방법
  - 작업이 "Error writing CSV line", "Error saving CSV data", 값을 거절한 오류로 끝났는데 대상에 행이 있으면 일부만 들어간 것이다. 앞의 두 오류 뒤에는 같은 행이 두 번 들어갔을 수 있다.
  - 고유 키가 없는 테이블의 중복은 원본에서 고유한 열로 찾는다: `SELECT id, count(*) FROM t GROUP BY id HAVING count(*) > 1`. 고유 키가 있으면 COPY가 실패해 하나도 들어가지 않는다.
  - 파일을 닫을 때만 실패하면 작업은 성공으로 끝났다. 원본과 대상의 행 수를 견준다.

## 가져올 파일의 인코딩 (2026-12-28, 작업 1078)

CSV 가져오기는 설정의 "인코딩"으로 파일을 읽는다. 그 인코딩의 글이 아닌 바이트가 있으면 오류로 끝난다. 대체 문자(U+FFFD)로 바꾸지 않고, 인코딩을 짐작하지도 않는다.

- 구조
  - `ImportFileReader`(`com.seizia.chromite.data.transfer`)가 파일을 읽는다. 오류는 파일, 줄, 인코딩을 말하고 "인코딩" 설정을 가리킨다. 가져오기(`DataImporterCSV`)와 마법사의 미리 보기(`DataImportWizard`)가 같이 쓴다.
  - 파일이 바이트 순서 표시로 시작하는데 그 표시가 고른 인코딩의 것이 아니면 읽기 전에 거절한다. 한 바이트 인코딩은 모든 바이트를 글자로 읽어 다른 오류가 나지 않는다. 고른 인코딩의 표시는 값에 넣지 않는다.
    UTF-16은 두 바이트 순서의 표시를 모두 읽는다.
  - 저장된 작업은 대상을 준비하기 전에 원본을 확인한다(`DTTaskHandlerTransfer.checkSources`). 원본을 되살리거나 읽다가 난 오류는 `DataTransferState.addSourceError`로 따로 둔다. 파일뿐 아니라 없어진 원본 테이블과
    연결하지 못한 원본도 여기서 끝난다. 원본이 여럿이면 하나만 읽지 못해도 아무것도 시작하지 않는다.
- 언제 알 수 있나
  - 머리글과 표본 행(기본 100행)은 대상을 만들거나 바꾸거나 비우기 전에 읽는다.
  - 그 뒤의 바이트는 읽을 때 안다. 시작하기 전에 파일 전체를 읽어 보지 않는다. 큰 파일을 두 번 읽게 되기 때문이다.
  - 넣는 중에 만나면 실패한 넣기와 같다(`DatabaseTransferConsumer.stopLoad`). 커밋한 행은 남고 나머지는 롤백한다. 대량 로드는 보내지 않는다. 오류가 이번 실행의 행 몇 개가 원본의 몇 번째 행까지 테이블에 남았는지 말한다.
    닫히지 않은 따옴표처럼 파일을 끝까지 읽지 못한 다른 오류도 같다. 전에는 오류 앞의 행을 말없이 커밋했다.
- 전과 후(PostgreSQL, 저장된 작업)

  | 경우 | 전 | 후 |
  |---|---|---|
  | 처음 100행 안에 다른 인코딩의 바이트 | 성공으로 끝나고 U+FFFD가 저장됨. 대상을 비우는 작업은 비운 뒤 저장 | 오류. 대상을 만들거나 비우지 않음 |
  | 그 뒤에 다른 인코딩의 바이트 | 성공으로 끝나고 U+FFFD가 저장됨 | 오류. 커밋한 행만 남고 그 수를 말함 |
  | UTF-8 파일을 UTF-16LE로 | 성공으로 끝나고 0행. 깨진 이름의 열이 대상에 생김 | 오류. 대상을 바꾸지 않음 |
  | 바이트 순서 표시가 고른 인코딩과 다름 | 깨진 이름의 열이 생기고 0행이거나 NULL | 오류. 대상을 바꾸지 않음 |
  | 파일 둘 가운데 둘째의 처음 100행이 나쁨 | 둘 다 저장. 둘째 테이블의 글이 손상됨 | 오류. 첫째도 시작하지 않음 |
  | 파일 둘 가운데 둘째의 그 뒤가 나쁨 | 둘 다 저장. 둘째 테이블의 글이 손상됨 | 첫째는 저장되고 둘째에서 오류 |
  | 테이블 둘을 복사하는데 둘째 원본이 없어짐 | 첫째 대상을 비우고 저장한 뒤 오류 | 오류. 아무것도 시작하지 않음 |
  | 마법사에서 없는 인코딩 이름 | 미리 보기는 기본 인코딩으로 보임 | 미리 보기에 오류 |
- 바뀌지 않은 것: UTF-8 파일의 바이트 순서 표시는 전처럼 값에 들어가지 않는다. 파일에 이미 들어 있는 U+FFFD는 글자이므로 그대로 넣는다. Agent의 CSV 가져오기는 전부터 읽지 못한 바이트를 거절한다.
- 읽는 속도(512 MB, 넣기 없이 읽기와 CSV 나누기만): UTF-8 15.7초에서 12.7초, CP949 9.0초에서 9.3초

## CSV의 역슬래시 (2026-12-28, 작업 1069)

새 CSV 가져오기는 이스케이프 문자를 쓰지 않는다. 내보낸 CSV는 값 안의 따옴표를 두 번 써서 구별하고 역슬래시는 그대로 쓴다. 가져오기의 "이스케이프 문자" 기본값이 `\`이어서 우리가 쓴 파일을 우리가 읽지 못했다.

- 기본값이 `\`일 때(내보내기와 가져오기 모두 기본 설정)

  | 값 | 내보낸 글 | 읽은 결과 |
  |---|---|---|
  | `C:\dir`, `a\nb` | 그대로 | 같음 |
  | 역슬래시 뒤에 따옴표 `a\"b` | `"a\""b"` | "Un-terminated quoted field" 오류 |
  | 역슬래시 둘 뒤에 따옴표 `a\\"b` | `"a\\""b"` | **오류 없이** `a\"b` |
  | 따옴표로 묶인 값이 역슬래시로 끝남 `a,b\` | `"a,b\"` | 오류 |

  무작위 표 20만 개를 쓰고 읽으면 오류 118,605개, 오류 없이 다른 값 9,494개였다. 행이 빠진 경우는 없었다. 이스케이프 문자가 없으면 20만 개가 모두 같다.
- 다른 프로그램의 파일
  - PostgreSQL의 `COPY … CSV`와 스프레드시트의 CSV는 따옴표를 두 번 쓴다. 비워 둔 기본값으로 읽는다.
  - MySQL의 `SELECT … INTO OUTFILE`은 기본으로 `\"`를 쓴다. "이스케이프 문자"에 `\`를 넣어 읽는다.
- 저장된 작업은 저장된 값을 쓴다. 마법사는 모든 설정을 저장하므로 전에 저장한 작업에는 `\`가 들어 있다. 값이 저장되지 않은 작업은 전에도 이스케이프 문자 없이 읽었고(`DataImporterCSV.openCSVReader`는 저장된 설정만 읽는다), 그대로다.
- 이스케이프 문자가 있는데 따옴표가 끝나지 않으면 오류가 그 설정과 고칠 방법을 말한다.
- Agent의 CSV 가져오기는 전부터 이스케이프 문자 없이 읽는다.
- 내보내기 설정 "문자 이스케이프"를 없앴다. 이 설정을 읽는 코드가 없어서 무엇을 골라도 파일이 같았다. 저장된 작업에 남은 값은 쓰이지 않는다.
- 마법사는 앱이 떠 있는 동안 마지막에 쓴 파일 설정을 새 가져오기와 내보내기에 다시 쓴다. 앱을 다시 시작하면 기본값부터 시작한다. 저장된 작업이나 `@export`를 연 마법사의 설정은 그 창에서만 쓴다(`editedProperties`). 작업에 남은 `\`가 새 가져오기로 옮겨 가지 않게 하기 위해서다.

## CSV의 줄 바꿈을 대신하는 글 (2027-01-02, 작업 1457)

- CSV 내보내기의 설정 "줄 바꿈 문자"는 값 안의 줄 바꿈을 대신하는 글이다. 비어 있으면 값을 그대로 쓴다.
- 증상(26.6.0까지): 이 글이 정규식의 치환 글로도 읽혔다. `$`나 역슬래시가 있으면 내보내기가 오류로 멈추거나 다른 글을 썼다.
- 지금은 글을 왼쪽에서 오른쪽으로 한 번 읽는다(`DataExporterCSV.readLineBreakText`). `\\`는 역슬래시 하나, `\t`, `\n`, `\r`은 탭과 줄 바꿈 문자이고, 그 밖의 역슬래시와 `$`는 그대로 쓴다.

  | 설정 | 전 | 지금 |
  |---|---|---|
  | `\n`(목록에 있음) | LF. 값 안의 CRLF도 LF가 된다 | 같음 |
  | `\\` | `\` | 같음 |
  | `\\n` | LF | `\n` 두 글자 |
  | `\`, `$`, `$1`, `${x}` | 오류 | 그대로 |
  | `a$0b` | `a`, 원래의 줄 바꿈, `b` | 그대로 |
  | `<br>`, `¶` | 그대로 | 같음 |

- 저장된 작업에는 입력한 글이 그대로 들어 있다.
- 다른 내보내기에는 설정의 글을 치환 글로 쓰는 곳이 없다.

## 이진 열과 CLOB에 넣는 수 (2026-12-28, 작업 992)

- 증상: 수를 형식이 다른 대상 열에 넣으면 값이 바뀌거나 거절되었다.

  | 대상 열 | 전 | 지금 |
  |---|---|---|
  | SQL Server `varbinary` | 12가 `0x12`. 7은 "Odd number of hexadecimal digits"로 거절 | 숫자 글자의 바이트. 12는 `0x3132` |
  | Oracle `CLOB` | 7이 글자 `37`, 12가 `3132` | `7`, `12` |
  | 모든 글자 열과 이진 열의 지수가 있는 소수 | `1E-10`, `1.000E-7`. 지수가 양수인 값은 `1E+10` 꼴 | `0.0000000001`, `0.0000001000` |

- 원인: `JDBCContentValueHandler`가 수를 글을 받는 `JDBCContentBytes` 생성자로 만들었다. 이 생성자는 글을 격자가 이진 값을 보이는 형식으로 읽는다. SQL Server의 형식은 16진수다.
  대상이 이진 열이 아니어도 바이트가 되어 Oracle이 `CLOB`에 16진수를 썼다.
- 고침: 이진 열(`BINARY` 종류이거나 이진 형식 번호)에는 글자의 바이트를, 나머지 열에는 글자를 넣는다.
- 글자의 모양은 글자 열로 갈 때와 같고 로캘과 표시 형식을 따르지 않는다.
  - 정수와 소수: 자릿수 그대로다. 소수 끝의 0을 지키고 지수를 쓰지 않는다(`JDBCAbstractValueHandler.getTextForm`).
  - 부동소수: Java의 글자다. 1은 `1.0`, 1e300은 `1.0E300`.
- 확인: PostgreSQL의 `integer`, `bigint`, `numeric(30,10)`, `numeric`, `double precision`, `real`, `boolean`, `varchar`, `timestamp`를 아래 열로 옮겨 전과 뒤를 견줬다.
  - SQL Server `varbinary(100)`, `varbinary(max)`, `text`, `ntext`, `varchar(max)`, `nvarchar(max)`
  - PostgreSQL `bytea`, `text`. MySQL과 MariaDB `LONGBLOB`, `LONGTEXT`. Oracle `BLOB`, `CLOB`, `RAW`, `VARCHAR2`
  - `numeric(30,10)`은 SQL Server `varbinary(100)`에 리터럴, 여러 행, 대량 방식으로도 넣었다.
- 수가 아닌 값은 이 고침의 대상이 아니고 전과 같다. `boolean`과 날짜는 글로 가고, SQL Server `varbinary`, Oracle `BLOB`·`RAW`, PostgreSQL `bytea`는 이를 거절한다.

## 내보낸 이진 값 (2026-12-28, 작업 1007)

- 새 내보내기는 이진 값을 16진수(`0x…`)로 쓴다. 전에는 "글"이 먼저 골라져 있었다. 이 인코딩은 바이트를 글로 읽어 쓰므로 글이 아닌 바이트가 `U+FFFD`가 되고 되돌릴 수 없다.
  - 26.5.1까지 이 인코딩의 이름은 "이진"이었다. 하는 일을 말하지 않아서 가져오기 설정 "이진 값"의 "text"와 같은 말로 바꿨다. 저장되는 값은 전과 같은 `BINARY`다.
  - 저장된 작업은 저장된 인코딩을 쓴다. 인코딩이 저장되지 않은 작업과 `lobEncoding`이 없는 저장된 설정은 전처럼 "글"이다(`StreamConsumerSettings.loadSettings`).
  - `@export` 명령에 `lobEncoding`이 없으면 새 내보내기와 같다.
- CSV의 이진 값과 NULL

  | 값 | 전 | 지금 |
  |---|---|---|
  | 이진 `A,"↵B`, 인코딩 "글" | `A,\"\nB`. 쉼표에서 칸이 나뉘고, 따옴표 때문에 우리 가져오기가 파일을 열지 못함 | `"A,""\nB"` |
  | PostgreSQL 이진 값, 인코딩 "네이티브" | `decode('00ff','hex')`가 두 칸으로 나뉨 | 따옴표로 묶여 한 칸 |
  | NULL인 이진 값 | 16진수면 `0x`, 네이티브면 빈 값의 리터럴. 빈 값과 구별되지 않고 "NULL string"을 따르지 않음 | 다른 NULL과 같음 |
  | 길이 0인 이진 값 | 인코딩에 따라 `0x` 또는 빈 칸 | `"0x"` 또는 `""` |

- 규칙: 이진 값은 늘 인용 문자로 묶는다. 값을 메모리에 다 올리지 않고 읽는 대로 쓰므로 미리 보고 정할 수 없다. "Never quote"면 묶지 않는다.
- 인코딩 "글"은 따옴표 앞에 역슬래시를 넣는다. CSV에서는 역슬래시 대신 따옴표를 겹쳐 쓴다. 둘 다 있으면 역슬래시를 아는 가져오기가 둘째 따옴표에서 칸을 끝낸다. 줄바꿈의 `\n` 등은 그대로다.
- 다른 형식(TXT, JSON, HTML, XML, Markdown, SQL)은 전부터 NULL을 다른 NULL과 같게 쓴다.
- 남은 것
  - 수식 이스케이프는 이진 값에 하지 않는다. 앞에 글자를 넣으면 Base64와 글이 다른 값이 된다.

## 가져온 이진 값 (2026-12-28, 작업 1007)

CSV의 글이 이진 열(`bytea`, `varbinary`, `BLOB`, `RAW` 등)로 가면 파일이 쓴 형식으로 바이트를 정한다. 전에는 대상 DB가 정해서 같은 파일이 DB마다 다른 값이 되었고, 우리가 16진수로 내보낸 파일도 SQL Server에서만 같은 값으로 돌아왔다.

- 가져오기 설정 "이진 값"(`binaryValues`, `BinaryTextFormat`)

  | 설정 | 읽는 방법 |
  |---|---|
  | not set(기본) | 16진수라고 표시한 글은 그 바이트. 나머지 글은 거절한다(아래) |
  | hex | 16진수. 표시가 있어도 된다 |
  | base64 | Base64 |
  | text | 글을 UTF-8 바이트로 |

- 16진수 표시: `0x…`, `x'…'`, `decode('…','hex')`, `\x…`. 앞의 셋은 CSV 내보내기의 "16진수"와 "네이티브"가, `\x…`는 PostgreSQL의 `COPY`와 psql이 쓰는 형식이다. 대소문자는 상관없다. 표시 안에 16진수 숫자가 아닌 글자가 있으면 표시로 보지 않는다. `\x` 뒤에 있으면 거절한다. PostgreSQL도 그런 글을 `bytea`로 받지 않는다.
- `\x…`는 가져오기의 "이스케이프 문자"가 비어 있어도, `\`여도 같은 값이다. 이스케이프 문자는 따옴표로 묶은 값 안에서 따옴표나 자기 앞에 있을 때만 뜻이 있다. 역슬래시를 두 번 쓴 파일(`"\\x6162"`)은 이스케이프 문자가 `\`이고 값이 따옴표로 묶여 있을 때만 표시로 읽는다.
- 표시는 "not set"과 "hex"에서만 뜻이 있다. "base64"나 "text"를 고르면 모든 글을 그 형식으로 읽는다. `0x61`은 옳은 Base64이기도 해서, 표시를 먼저 보면 알림 없이 다른 바이트가 된다.
- 고른 형식으로 읽을 수 없는 글과 숫자가 홀수인 표시한 글은 거절한다. 오류가 열, 형식, 까닭, 설정 이름을 말한다. 한 행씩 넣으면 건너뛸 수 있고, 대량 로드면 하나도 넣지 않는다(위 "대량 로드의 오류").
- 표시가 없고 설정도 없는 글은 거절한다. 무슨 바이트인지 파일만 알고, 전에는 PostgreSQL, MySQL, MariaDB, SQLite, Oracle `RAW`가 글자마다 한 바이트로, SQL Server와 Oracle `BLOB`이 16진수로 읽어 같은 파일이 다른 값이 되었다.
  - 가져오기는 대상 테이블을 만들거나 바꾸거나 비우기 전에 끝난다. 오류가 첫 글의 행, 대상 열, 설정 이름과 고를 값을 말한다. 행은 머리글을 빼고 센다. 파일이 여럿이면 모든 파일을 먼저 본다.
  - 설정이 없고 이진 열로 가는 열이 있을 때만 파일을 한 번 더 읽는다(`DataImporterCSV.checkImport`).
  - 새 테이블이나 새 열은 고른 형식이 이진인지 본다. 앱이 그 이름의 형식을 찾지 못하면 미리 알 수 없고, 가져오는 중에 그 행을 거절한다. 이때는 건너뛸 수 있고, 대량 로드면 하나도 넣지 않는다.
  - 빈 글은 거절하지 않는다. 형식과 관계없이 길이가 0인 값이다(Oracle은 `RAW`면 NULL, `BLOB`이면 빈 BLOB).
  - NULL은 거절하지 않는다. "빈 문자열을 NULL로"나 "NULL 문자열"로 NULL이 된 칸, 열이 모자란 행의 칸이 그렇다.
  - 다른 데이터베이스에서 오는 글은 이 규칙이 아니라 UTF-8 바이트다(위 "다른 DB의 글은 글의 바이트").
- 저장된 작업에는 이 설정이 없으므로 "not set"이다. **동작이 바뀐 곳:** PostgreSQL, MySQL, MariaDB, SQLite, Oracle `RAW`에서 표시한 글이 이제 그 바이트로 저장된다. 전에는 `0x616263`이라는 여덟 글자가 저장되었다. 표시가 없는 글을 이진 열로 가져오던 작업은 이제 시작할 때 실패한다. 글자를 저장하던 작업은 "text"를, SQL Server나 Oracle `BLOB`에 16진수를 넣던 작업은 "hex"를 고르면 전과 같은 값이다.
- `hierarchyid`, `geography`, `geometry`는 자기 글 형식을 쓰므로 전과 같다.
- 구조: `DataImporterCSV`가 설정을 `DatabaseTransferConsumer.setBinaryTextFormat`에 주고, `getFileBytes`가 바이트를 만든다. 거절한 값은 `RefusedValue`로 바꿔 넣을 때 오류를 낸다(`ExecuteBatchImpl.checkWrittenValues`). 긴 글자를 거절할 때도 같은 것을 쓴다.

## SQL 내보내기의 문장당 행 수 (2026-12-28, 작업 1065)

**문제.** SQL 내보내기의 기본은 INSERT 하나에 10행이다(`VALUES (…),(…)`). Oracle은 23ai 전에는 이 글을 받지 않고(문서로만 확인), 23ai부터도 `XMLTYPE` 열이 있으면 거절한다(26ai에서 확인, ORA-01465).
기본 설정으로 만든 파일이 그 파일을 만든 DB에서 실행되지 않았다. 방언은 여러 행을 다른 방법(`INSERT ALL`)으로 넣는다고 알리고 있었지만(`getDefaultMultiValueInsertMode`), 내보내기는 아무도 넘기지 않는 설정이 있을 때만 물었다.

**규칙.** 키워드가 `INSERT`이고 원본의 방언이 여러 행을 `INSERT ALL`로 넣는다고 하면(Oracle, YashanDB) "문당 데이터 행 수"와 상관없이 **행마다 문장 하나**다. 여러 행을 받지 않는다고 하는 방언도 같다(2026-12-29, 작업 1075). 저장된 작업도 같다.
설정의 설명(도구 설명)이 이것을 알린다. 그 밖의 방언은 전과 같이 설정을 따른다.

- 키워드가 `UPDATE OR`이면 원본과 상관없이 행마다 문장 하나다(2026-12-29, 작업 1240). `UPDATE OR INSERT INTO`는 Firebird의 문장이고, Firebird 문서는 `VALUES`에 한 행만 적는다. 26.5.1까지는 설정대로
  여러 행을 써서 기본 설정(10행)의 파일을 Firebird가 읽을 수 없었다. Firebird 서버가 없어 실행해 보지는 않았다. 같은 문장을 쓰는 Altibase에서도 한 행짜리 문장은 뜻이 같다.
- 그 밖의 키워드(`INSERT ALL`, `ON CONFLICT` 등)를 고르면 전과 같다. 파일을 읽을 DB가 원본과 다를 수 있어서 사용자가 고른 대로 쓴다.
- Oracle에서 `INSERT ALL`을 저절로 쓰지 않는다. 그 문장의 모든 행이 시퀀스 값 하나를 함께 써서, 내보내기가 빼는 identity 키가 겹친다(ORA-00001). 빠르기가 중요하고 그런 키가 없으면 사용자가 고를 수 있다.

| 원본의 방언 | 전 | 후 |
|---|---|---|
| `INSERT_ALL`: Oracle, YashanDB(Oracle 방언) | 설정대로, 파일이 실행되지 않을 수 있음 | 행마다 하나 |
| `GROUP_ROWS`(받는다고 함): PostgreSQL, MySQL·MariaDB, SQLite, SQL Server 2008부터, DB2, H2, Snowflake 등 | 설정대로 | 같음 |
| `SINGLE_ROW`(받지 않는다고 함, 작업 1075): Firebird, SAP HANA, Sybase, Netezza, 2008 전의 SQL Server | 설정대로, 파일이 실행되지 않음 | 행마다 하나 |
| `NOT_SUPPORTED`(아무 말도 하지 않음): Hive, Doris, StarRocks, DuckDB, HSQLDB, CUBRID 등 | 설정대로 | 같음 |

`NOT_SUPPORTED`는 방언의 기본값이라 "받지 않는다"가 아니라 "말한 적이 없다"는 뜻이다. 그 가운데 여러 행을 받는 DB에서 행마다 문장 하나를 쓰면 느려지기만 하지 않는다. 문장마다 작업을 시작하거나(Hive) 데이터의 새 버전을
만드는(Doris, StarRocks) DB에서는 잘 실행되던 파일이 끝까지 실행되지 않을 수 있다(실행해 보지 않음). 정말 받지 않는데 말하지 않는 DB의 파일은 전과 같이 실행되지 않으며, "문당 데이터 행 수"를 1로 하면 된다.

**받지 않는다고 하는 방언 (작업 1075).** 만든 회사의 문서로 정했고, 서버에서 실행해 보지 않았다.

- Firebird(5.0까지), SAP HANA(Cloud까지), SAP ASE, Netezza의 문서는 INSERT의 `VALUES`에 한 행만 적는다. SQL Server는 2008(버전 10)부터 여러 행을 받는다. 버전은 이미 읽어 둔 값을 보고, 읽지 못했으면 전과 같다.
- Sybase 계열은 방언이 하나라서 여러 행을 받는 SAP IQ도 행마다 문장 하나다.
- 드라이버 설정 "여러 행 INSERT 지원"을 켠 Firebird, SAP HANA, Netezza 드라이버는 그 설정을 따른다.
- 넣지 않은 DB: Informix와 Access는 받지 않지만 자기 방언이 없어 여러 DB가 함께 쓰는 일반 방언이 답한다. Phoenix는 `INSERT`가 없고 `UPSERT`만 있어 한 행씩 써도 실행되지 않는다. Db2 for z/OS는 서버의
  기능 수준에 따라 다르다. Teradata는 문서에서 확인하지 못했다.
- 테이블 복사와 가져오기는 전에도 이 DB들에 한 행씩 넣었다("여러 행 INSERT를 쓰지 않는 대상"). Databend와 TiDB Lake의 드라이버는 여러 행을 받는다고 설정되어 있고, 그대로 두었다.

Oracle 26ai에서 100,000행(열 4개)의 파일을 한 세션에서 실행해 쟀다. 원격 서버라 왕복 시간이 거의 전부이고, 문장 수가 시간을 정한다.

| 형태 | 문장 | 시간 |
|---|---|---|
| `INSERT ALL`, 100행씩 | 1,000 | 62초 |
| 여러 행의 `VALUES`, 10행씩(23ai부터) | 10,000 | 143초 |
| 행마다 하나 | 100,000 | 끝까지 재지 않음. 처음 2,000행이 39초, 다른 때의 10,000행이 479초(문장마다 19~48ms) |

가까운 서버에서는 재지 않았다. 큰 테이블을 먼 서버로 옮길 때는 파일보다 테이블 복사가 낫다.

## SQL 내보내기가 빼는 열 (2026-12-29, 작업 1169)

증상(26.5.1까지): "생성된 열 포함"이 꺼져 있어도, 쿼리를 다시 실행하는 내보내기는 SQL Server의 계산 열·`rowversion`과 Oracle의 identity·가상 열·`ROWID`를 INSERT에 써서
서버가 거절했다(ORA-32795, ORA-54013, ORA-01733). 두 드라이버는 결과의 열이 어느 테이블의 것인지 알리지 않고, 데이터 전송은 드라이버가 알린 열만 테이블 열에 이었다.
반대로 여러 테이블을 읽는 쿼리에서는 다른 DB도 identity 등의 값을 말없이 버렸다(`SELECT s, count(*) … GROUP BY s`가 `INSERT INTO export (c)`).

지금

| 쿼리 | INSERT의 테이블 | 서버가 만드는 열(identity, `AUTO_INCREMENT`, serial, 계산 열, `rowversion`) | 의사 열(`ROWID`) |
|---|---|---|---|
| 테이블 하나 | 그 테이블 | 뺌. "생성된 열 포함"을 켜면 씀 | 뺌 |
| 조인, 하위 쿼리, `WITH`, `GROUP BY`, `UNION` | 지어낸 이름(`t_t2`, `export`) | 씀 | 뺌 |

- **왜 여러 테이블에서는 쓰나:** 지어낸 이름의 테이블에서는 서버가 만드는 열이 아니라 보통 값이다. 빼면 파일에 그 값이 없다는 것을 알 길이 없다.
- 사용자가 테이블 이름을 적어도 쿼리로 정한다: 테이블 하나를 읽는 쿼리면 뺀다.
- **테이블 열을 찾는 곳:** 형식이 `IStreamDataExporter.usesTableColumns`로 청할 때만 드라이버가 테이블을 알리지 않는 열도 쿼리 글로 찾는다(`ResultColumnTables`). SQL 형식만 청한다.
  테이블 복사와 열 매핑은 청하지 않는다: 새 테이블은 테이블 열에서 형식 말고도 identity 같은 성질을 받으므로, 지금 받지 않는 것을 받게 된다.
- **비용:** 결과 창이 그 쿼리를 보였으면 서버에 더 묻지 않는다. 연결 뒤 처음이면 테이블 하나에 메타데이터 문장이 SQL Server 8개, Oracle 4개 더 간다(결과 창이 읽는 것과 같다).
- 가져온 행 내보내기도 같은 규칙이다.

한계(전처럼 쓰는 열): SQL Server와 Oracle에서 동의어, SQL Server의 `#임시` 테이블, 뷰를 거쳐 읽은 계산 열, `ROWNUM`. 연결의 메타데이터 읽기를 끄고 테이블이 캐시에 없을 때.

## SQL 내보내기의 열 이름 (2026-12-29, 작업 1182)

증상(26.5.1까지): INSERT의 열 이름이 드라이버가 주는 대로였다. PostgreSQL, SQL Server, Oracle, SQLite는 별칭, MariaDB와 H2는 테이블 열의 이름이다. 별칭이 다른 열의 이름이면
(`SELECT a AS b, b AS a FROM t`) 파일이 오류 없이 실행되면서 두 열의 값을 서로 바꿔 넣었다. 가져온 행은 MariaDB와 H2에서도 별칭이었다.

| 열 | 이름 |
|---|---|
| INSERT의 테이블이 쿼리의 테이블이고, 그 테이블의 열로 확인된 열 | 테이블 열의 이름 |
| 식(`id + 0 AS a`), 확인되지 않은 열 | 별칭 |
| 여러 테이블을 읽는 쿼리(지어낸 테이블) | 별칭 |
| 사용자가 다른 테이블 이름을 적음 | 별칭: 그 테이블의 열 이름을 별칭으로 적을 수 있다 |

- 한 열을 두 번 읽으면(`SELECT id, a, a AS b`) 첫 번째만 쓴다. INSERT는 같은 열을 두 번 받지 않고, 두 값은 같은 행의 같은 열이라 잃는 값이 없다.
- 식의 별칭이 다른 열의 이름과 같으면(`SELECT id + 0 AS a, a AS b`) 열 목록에 `a`가 두 번 들어간다. 어느 값을 넣을지 앱이 정할 수 없다. 서버는 거절하지만
  SQLite는 받아들여 첫 값(여기서는 식의 값)을 넣는다.
- 뷰는 뷰의 열 이름을 쓴다. 다시 실행하는 내보내기와 가져온 행이 같은 이름을 쓴다.

## Oracle SQL 내보내기의 BLOB과 INTERVAL (2026-12-29, 작업 1181)

증상(26.5.1까지): 쿼리를 다시 실행하는 SQL 내보내기의 INSERT를 Oracle이 거절했다.

| 값 | 26.5.1까지 | 지금 |
|---|---|---|
| BLOB | `HEXTORAW(''0A0B'')`(ORA-00907) | `HEXTORAW('0A0B')` |
| 빈 BLOB | `HEXTORAW('''')`(ORA-00917) | `EMPTY_BLOB()`. Oracle은 `''`를 NULL로 읽는다 |
| INTERVAL DAY TO SECOND | `1 2:3:4.0`(ORA-00917) | `'1 2:3:4.0'` |
| INTERVAL YEAR TO MONTH | `1-2`(ORA-00932: 뺄셈으로 읽음) | `'1-2'` |

- BLOB: `OracleBLOBValueHandler`가 따옴표를 쓰는데 `OracleBinaryFormatter`도 썼다. RAW와 SQL 생성은 포맷터만 써서 맞았다.
- INTERVAL: 드라이버의 값은 객체이고 결과 열의 종류도 글자가 아니라 객체라, 글이 따옴표 없이 나갔다. SQL 생성과 INSERT로 복사는 테이블의 열(글자)을 봐서 맞았다. 이제 방언
  (`OracleSQLDialect.escapeScriptValue`)이 형식 이름으로 판단하므로 테이블을 모르는 결과 열도 같다.
- 한계: 한 글자 리터럴의 한도(4000바이트)를 넘는 BLOB은 INSERT 문장에 쓸 수 없다. 가져온 행은 표가 BLOB을 읽지 않으므로 값 대신 주석을 쓴다("가져온 행 내보내기"의 "읽지 않은 값").

## PHP 내보내기의 문자열 (2026-12-29, 작업 1181)

원인(26.5.1까지): PHP 파일의 글을 JSON의 규칙으로 썼다. PHP가 읽지 못하는 파일이거나, 읽어도 값이 다른 파일이었다.

| 내용 | 26.5.1까지 | 지금 |
|---|---|---|
| 이진 값 | 따옴표 없음: `\u0001\u0002`, `AQI=`는 문법 오류, `0x0102`는 정수 258이고 8바이트를 넘으면 소수 | LOB 인코딩의 글을 문자열로 |
| 쿼리의 변수 이름 | `$SELECT * FROM t = array(`: 문법 오류 | `$SELECT_FROM_t`: 쓸 수 없는 글자를 `_`로 |
| `/` | `a\/b`: PHP에서는 역슬래시가 값에 남는다 | `a/b` |
| 큰따옴표 안의 `$이름` | 변수로 바뀐다 | `\$이름` |
| 큰따옴표 안의 제어 문자 | `\u0001`: PHP 7부터 문법 오류 | `\x01` |
| 작은따옴표 안의 `'`와 줄바꿈 | `it's`는 문법 오류, `\n`은 두 글자 | `it\'s`, 줄바꿈 그대로 |

- `IStreamDataExporterSite.writeBinaryText`에 이스케이프하지 않은 글을 받는 길을 더했다. LOB 인코딩 BINARY는 JSON의 이스케이프를 넣어 쓰는데, PHP는 자기 규칙으로 쓴다. 다른 형식은 전과 같다.
- 한계: 인코딩 BINARY는 다른 형식처럼 바이트를 글자로 읽으므로 UTF-8이 아닌 바이트는 U+FFFD가 된다. 기본값 HEX는 모든 바이트를 쓴다.

## JSON과 PHP의 NaN과 무한대 (2026-12-30, 작업 1366)

실수 열의 `NaN`과 무한대를 Java의 이름 그대로 썼다. JSON에는 이런 수가 없어 다른 프로그램이 파일 전체를 읽지 못했고, PHP는 `NaN`과 `Infinity`라는 상수를 모른다.

| 값 | JSON, 26.6.0까지 | JSON, 지금 | PHP, 26.6.0까지 | PHP, 지금 |
|---|---|---|---|---|
| NaN | `NaN` | `"NaN"` | `NaN` | `NAN` |
| 양의 무한대 | `Infinity` | `"Infinity"` | `Infinity` | `INF` |
| 음의 무한대 | `-Infinity` | `"-Infinity"` | `-Infinity` | `-INF` |

- JSON에서 글을 고른 까닭: `null`은 값이 없다는 뜻이라 원본과 달라지고 알리지도 않는다. PostgreSQL의 `to_json`과 앱의 Agent 도구도 이 글을 쓴다. 이 열에는 수와 글이 섞일 수 있다.
- 그리드의 Copy As JSON은 전부터 글로 쓴다. 배열 안의 값도 배열 전체가 글이라 그대로다.
- CSV, Markdown, SQL, DbUnit은 전과 같다. 앱에는 JSON 파일을 읽는 가져오기가 없다.

## XML의 숫자 (2026-12-30, 작업 1376)

26.6.0까지 XML에는 표에 보이는 숫자가 쓰였다(값 형식의 기본값이 "표시"다). 자릿수 구분 기호는 앱의 로캘을 따르고, 보이지 않는 자리는 빠졌다. 파일을 읽는 쪽은 빠진 것을 알 수 없다.

| 값 | 전(값 형식 "표시") | 지금 |
|---|---|---|
| `1234567.891` | `1,234,567.891` | `1234567.891` |
| `0.12345678901234567890`(`numeric`) | `0.123456789` | `0.12345678901234567890` |
| `1.0000000000001`(실수) | `1` | `1.0000000000001` |
| `1.5E300`, 무한대 | 301자리 글, `∞` | `1.5E300`, `Infinity` |

- CSV, Markdown과 같은 규칙이다: 값 형식과 관계없이 모든 자리를 쓰고, 형식 설정의 "숫자 서식 지정"(`formatNumbers`, 기본값 꺼짐)을 켜면 값 형식을 따른다. 값 형식이 "편집"과 "데이터베이스 기본 형식"이면 전에도 모든 자리였다.
- **저장된 작업:** 이 속성이 없는 작업은 꺼진 것으로 읽는다. 그래서 값 형식이 "표시"인 XML 작업(예약 실행 포함)은 다음 실행부터 숫자의 글이 다르다. 전의 글이 필요하면 작업에서 "숫자 서식 지정"을 켜고 저장한다.
- 마법사, 저장된 작업, `@export`가 모두 같은 내보내기(`DataExporterXML`)를 쓴다. 표 메뉴의 바로 내보내기와 Agent의 `exportData`에는 XML이 없다.
- 날짜와 시각은 전과 같다([exact-times.md](exact-times.md) "CSV와 XML"). 배열의 숫자는 전부터 모든 자리였다.
- HTML과 TXT는 사람이 읽는 글이라 표에 보이는 대로 둔다. 모든 자리가 필요하면 값 형식에서 "편집"을 고른다.

## DbUnit 내보내기의 소수 (2026-12-28, 작업 1050)

소수를 결과 메타데이터의 소수 자릿수로 반올림해 썼고, 자릿수를 모르거나 0이면 한 자리만 썼다. 값이 말없이 바뀐 파일이 성공으로 끝났다.
지금은 값 그대로를 지수 없이 쓴다(`DataExporterDbUnit`).

| 열 | 값 | 전 | 지금 |
|---|---|---|---|
| Oracle `NUMBER`, PostgreSQL `numeric` | 1.2345 | `1.2` | `1.2345` |
| Oracle `BINARY_DOUBLE`, SQL Server `float` | 2.71828 | `2.7` | `2.71828` |
| Oracle `NUMBER`인 정수 | 1 | `1.0` | `1` |
| PostgreSQL `float8` | 2.71828 | `2.71828000000000000` | `2.71828` |
| PostgreSQL `numeric(10,3)` | 1.500 | `1.500` | 같음 |
| 소수인 가상 열 | 1.5 | 내보내기 실패(NullPointerException) | `1.5` |

## DbUnit 내보내기의 시간대가 있는 시각 (2026-12-29, 작업 1086)

PostgreSQL `timetz`를 `10:20:30 +0900`으로 썼다. DbUnit은 `TIME` 열의 글을 `Time.valueOf`로 읽고, 이 함수는 시간대가 있는 글을 거절하므로 파일을 읽지 못했다.
지금은 이 컴퓨터의 시간대로 바꾼 시·분·초를 쓴다(`DataExporterDbUnit.toLocalTime`).

| 값(이 컴퓨터는 `+09`) | 26.5.1까지 | 지금 |
|---|---|---|
| `10:20:30+09` | `10:20:30 +0900` | `10:20:30` |
| `10:20:30.123456+00` | `10:20:30 +0000` | `19:20:30` |
| `01:02:03+09:30:15` | `01:02:03 +09:30:15` | `00:31:48` |
| `24:00:00+09` | `24:00:00 +0900` | `00:00:00` |

- **시간대로 바꾸는 까닭:** DbUnit은 값을 `java.sql.Time`으로 읽고 쓴다. 이 형식에는 시간대가 없고, PostgreSQL 드라이버는 컴퓨터의 시간대로 바꿔 준다. 드라이버의 `getTime`과 같은 글이라 같은 시간대의
  컴퓨터에서 DbUnit으로 넣으면 같은 시각이다. `timestamptz`도 전부터 컴퓨터의 시간대로 쓴다. 시간대를 그냥 빼면 다른 시각이 된다.
- 원래의 시간대와 소수 초는 파일에 남지 않는다. `java.sql.Time`에 담을 수 없다.
- 시간대가 없는 `time`의 `24:00:00`은 그대로 쓴다. DbUnit은 `00:00:00`으로 읽는다. `Time.valueOf`가 그렇게 답하고, `00:00:00`으로 써도 결과가 같다.
- `timetz[]`는 배열의 글이라 그대로다.

## DbUnit 내보내기의 오프셋이 있는 날짜와 시각 (2026-12-29, 작업 1314)

26.5.1까지 SQL Server `datetimeoffset`과 Oracle `TIMESTAMP WITH TIME ZONE`은 화면의 글이라 밀리초에서 잘렸다. 화면의 형식을 바꾸면 DbUnit이 읽지 못하는 글이 되기도 했다.
지금은 화면의 형식과 관계없이 `2026-03-04 10:20:30.1234567 +0530`처럼 값의 오프셋과 모든 자리를 쓴다(`DataExporterDbUnit.toZonedText`).

- 밀리초까지인 값은 기본 형식에서 전과 같은 글이다.
- DbUnit이 읽는 오프셋은 빈칸, 부호, 숫자 넷이다. 초가 있는 오프셋은 같은 순간을 분까지의 오프셋으로 쓴다.
- 1년 전과 9999년 뒤의 날짜는 거절한다(아래 "DbUnit 내보내기가 거절하는 날짜").
- 드라이버가 `LocalDateTime`으로 주는 시각도 모든 자리를 쓴다.
- 다른 형식: CSV, XML, JSON, 소스 코드, Excel은 이미 모든 자리를 쓴다. HTML, Markdown, TXT는 화면의 글로 둔다([exact-times.md](exact-times.md)).
- PostgreSQL `timestamptz`와 Oracle `TIMESTAMP WITH LOCAL TIME ZONE`은 26.6.0까지 오프셋이 없었다. 이제 이 컴퓨터의 시간대로 오프셋을 쓴다(작업 1362, [exact-times.md](exact-times.md) "파일로 내보내는 순간").
  DbUnit의 `TimestampDataType`은 오프셋이 없는 글을 읽는 컴퓨터의 시간대로 읽고, 있으면 그 순간으로 읽는다. `OracleDataTypeFactory`는 세 `TIMESTAMP` 형식에 모두 이 클래스를 쓴다. 2.4.8(2010년)보다 낮은 버전은 오프셋을 읽지 못한다.
- **DbUnit 쪽의 한계:** DbUnit은 오프셋을 순간으로 계산한 뒤 시간대가 없는 `java.sql.Timestamp`로 넣는다. DbUnit 2.7.3보다 낮은 버전은 이 컴퓨터의 시간대에 일광 절약 시간이 있으면 한 시간 다르게 읽을 수 있다.

## DbUnit 내보내기가 거절하는 날짜 (2026-12-30, 작업 1337)

26.5.1까지 기원전 날짜를 시대 없이 써서 `0044-03-15 BC`가 `0044-03-15`가 되었다. DbUnit으로 넣으면 오류 없이 서기 44년이 저장된다.
DbUnit은 날짜를 `java.sql.Date.valueOf`와 `Timestamp.valueOf`로 읽는다. 두 함수가 읽는 글을 Java 25에서 확인했다.

| 글 | `Date.valueOf` | `Timestamp.valueOf` |
|---|---|---|
| `0044-03-15` | 서기 44년 | 서기 44년 |
| `0044-03-15 BC`, `-0043-03-15`, `-0044-03-15` | 거절 | 거절 |
| `0000-12-31` | 서기 1년 12월 31일 | 서기 1년 12월 31일 |
| `12026-06-01`, `+12026-06-01`, `10000-01-01` | 거절 | 거절 |

1년 전과 9999년 뒤의 날짜에는 쓸 글이 없으므로 내보내기를 멈추고 "3행 d 열: DbUnit은 1년 전과 9999년 뒤의 날짜를 읽지 못합니다."라고 알린다(`DataExporterDbUnit.checkYear`).
파일은 남지 않는다. 그 열을 매핑에서 빼거나 쿼리에서 글로 바꾸면 내보낼 수 있다.

- 모든 날짜와 날짜·시각 형식에 적용한다. `time`에는 날짜가 없어 보지 않는다.
- PostgreSQL의 `infinity`는 전처럼 그 글로 쓴다. 다른 날짜로 읽히지 않고, `[NULL]`처럼 DbUnit의 `ReplacementDataSet`으로 바꿔 넣을 수 있다.
- 배열 속의 날짜는 배열의 글이라 그대로다.

## MySQL과 MariaDB의 TIMESTAMP (2026-12-30, 작업 1359)

`TIMESTAMP`는 순간을 담지만, 서버와 드라이버는 **세션 시간대의 벽시계 시각**으로 주고받는다. 데이터 전송은 그 시각을 앱의 시간대의 시각으로 보았다. 세션의 시간대가 앱과 다르면 넣을 때도 읽을 때도 그 차이만큼 다른 순간이 되었고
오류도 알림도 없었다. 26.6.0까지 그랬다.

앱의 시간대가 `Asia/Seoul`일 때 순간 `2026-06-01 04:50:30Z`:

| 옮김 | 세션의 시간대 | 26.6.0까지 저장된 순간 | 지금 |
|---|---|---|---|
| PostgreSQL `timestamptz`, SQL Server `datetimeoffset`, Oracle과 H2의 `WITH TIME ZONE` → `TIMESTAMP` | UTC | 13:50:30Z(9시간 늦음) | 04:50:30Z |
| 같음 | `America/New_York` | 17:50:30Z(13시간, 겨울은 14시간 늦음) | 04:50:30Z |
| `TIMESTAMP` → 위의 형식 | UTC | 전날 19:50:30Z(9시간 이름) | 04:50:30Z |
| `TIMESTAMP` → `TIMESTAMP` | 뉴욕 → UTC | 00:50:30Z(4시간, 겨울은 5시간 이름) | 04:50:30Z |
| `TIMESTAMP` → `TIMESTAMP` | 양쪽이 같음 | 04:50:30Z | 같음 |
| 파일의 시간대를 정한 CSV, 오프셋이 있는 CSV → `TIMESTAMP` | `America/New_York` | 13시간 늦음 | 04:50:30Z |

- **순간만 바꾼다.** 시간대가 없는 값(`timestamp`, `datetime2`, `DATETIME`, 글)을 `TIMESTAMP`에 넣으면 전처럼 그 벽시계 시각이 세션의 시각이다. `TIMESTAMP`를 시간대 없는 열과 글자 열로 옮기면 전처럼 세션의 시각이다.
  순간을 `DATETIME` 열에 넣으면 전처럼 앱의 시간대의 시각이다. 어느 시간대인지 말해 줄 것이 대상에 없다.
- **표에 보이는 시각은 원본과 다를 수 있다.** 서울의 앱에서 PostgreSQL의 13:50:30을 세션이 뉴욕인 MySQL로 옮기면 그 표에는 00:50:30이 보인다. 같은 순간이다. 표가 세션의 시각을 보이는 것은 바뀌지 않았다.
- **세션의 시간대는 서버에 묻는다.** `@@time_zone`은 `SYSTEM`이나 서버만 아는 이름일 수 있고, 서버의 시간대 표가 Java와 다를 수도 있다. 그래서 이름 대신 `FROM_UNIXTIME`이 준 시각으로 오프셋이 바뀌는 때를 찾는다
  (`MySQLSessionZone`: 주, 시간, 분, 초의 순서로 좁힌다). 사용자가 세션에서 바꾼 `time_zone`도 그대로 읽힌다. 물음은 드라이버를 확인하는 것 하나와 오프셋을 읽는 것 하나이고, 서머타임이 있는 시간대면 셋이 더 든다(모두 0.1~0.2초).
  - 매핑에 `TIMESTAMP` 열이 없으면 묻지 않는다. 원본은 순간을 담는 열로 갈 때 행을 읽기 전에(행을 받는 동안에는 같은 세션에서 문장을 실행할 수 없다), 대상은 첫 순간을 만났을 때 한 번 묻는다. 다른 DB에는 아무것도 묻지 않는다.
  - 서버가 답하지 않으면 전송이 까닭을 말하고 실패한다. 짐작해서 넣지 않는다.
- **드라이버가 스스로 바꾸는 연결**(MySQL Connector/J의 `connectionTimeZone=SERVER&preserveInstants=true`, MariaDB의 `timezone=…`)에서도 한 번만 바뀐다. 넣을 때는 드라이버가 건드리지 않는 글로 묶고, 읽을 때는 드라이버가 바꾸지 않는 `LocalDateTime`을 읽는다.
- **두 번 있는 시각**(서머타임이 끝나는 날 뉴욕의 01:30):
  - 읽을 때: 서버가 주는 글로는 두 순간을 구별할 수 없다. 앞의 순간으로 읽는다. 세션과 앱의 시간대가 같으면 드라이버가 주는 순간을 전처럼 그대로 쓴다(MariaDB 드라이버는 뒤의, Connector/J는 앞의 순간). 원본의 세션을 UTC로 두면 두 순간이 모두 맞다.
  - 쓸 때: 앞의 순간은 그 시각으로 넣는다. 뒤의 순간은 MySQL 8.0.19부터 `… +00:00`을 붙인 글로 넣는다. MariaDB와 더 오래된 MySQL은 받지 않으므로 행과 열, 시각을 말하고 거절한다. 전에는 세션과 앱의 시간대가 같아도 한 시간 이른 순간이 되었다.
- **그대로인 것:** 그리드의 표시와 편집, 되돌리기 스크립트, 내보내기, 데이터 비교. 세션의 시각을 읽어 세션의 시각으로 쓰므로 같은 세션 안에서는 어긋나지 않는다.
- **전에 옮긴 행을 찾는 법:** 원본이 있으면 두 쪽을 UTC로 맞춰 비교한다. MySQL과 MariaDB는 `SELECT UNIX_TIMESTAMP(열)`, PostgreSQL은 `extract(epoch from 열)`이다. 차이가 옮길 때의 앱과 세션의 시간대 차이와 같으면 전에 옮긴 행이다.
  저장한 작업이 같은 테이블에 계속 넣어 왔다면 옛 행과 새 행이 섞인다. 옛 행을 `CONVERT_TZ(열, '앱의 시간대', @@session.time_zone)`로 고치거나 비우고 다시 옮긴다.
- **구조:** `model`의 `DBDSessionZone`(세션의 시간대)과 `DBDSessionZone.Reader`(데이터 원본의 어댑터), `ext.mysql`의 `MySQLSessionZone`과 `MySQLDataSource.getAdapter`, `data.transfer`의 `DatabaseTransferConsumer`(`readSourceZone`,
  `getSourceInstant`, `getSessionTime`), `DatabaseTransferProducer`, `StreamImporterAbstract`, `StreamTransferResultSet.setOffsetColumn`. `data.transfer`는 MySQL을 모른다. 값의 변환기(매핑의 transformer)는 전처럼 순간 자체를 받고, 세션의 시각으로 바꾸는 일은 그 뒤에 한다.
- 남은 것
  - `TIMESTAMP` 열로 새 테이블을 만들면 다른 DB의 열은 시간대가 없는 형식이다. 세션의 시각이 들어간다.
  - MySQL과 MariaDB가 아닌 서버(TiDB 등)와 MySQL 8.0.19보다 오래된 서버에서는 확인하지 못했다.

## MySQL·MariaDB가 바꿔 저장하는 값 (2026-12-28, 작업 1081)

strict 모드가 아니거나 `INSERT IGNORE`이면 서버는 열에 들어가지 않는 값을 다른 값으로 저장하고 경고만 준다. 데이터 전송, CSV 가져오기, 그리드의
저장은 성공으로 끝났다. 이제 쓰기 전에 앱이 값과 열을 말하고 거절한다(`MySQLTableColumn.checkWrittenValue`, `MySQLValueCheck`).

| 열 | 값 | 전에 저장된 값 | 지금 |
|---|---|---|---|
| `VARCHAR(5)`, `CHAR(5)` | `abcdefgh` | `abcde` | 거절(글자 수로 셈) |
| `TINYTEXT`, `TEXT`, `MEDIUMTEXT` | 255, 65535, 16777215바이트보다 긴 글자 | 앞부분 | 거절(열의 문자 집합의 바이트로 셈) |
| `VARBINARY(3)`, `BINARY(3)`, `TINYBLOB`, `BLOB`, `MEDIUMBLOB` | 더 긴 이진 값 | 앞부분 | 거절 |
| `latin1`, `ascii`, `utf8mb3`인 글자 열 | 그 문자 집합에 없는 글자(`가`, 이모지) | `?` | 거절 |
| `DECIMAL(5,2)` | 1000, 999.995 | 999.99 | 거절. 자릿수보다 긴 소수는 모든 DB처럼 반올림 |
| `FLOAT`, `DOUBLE`, `UNSIGNED`인 소수 | 범위 밖의 수, 음수 | 가장 가까운 수, 0 | 거절 |
| `ENUM`, `SET` | 허용 값에 없는 글자나 번호 | 빈 글자, 있는 값만 | 거절 |
| `DATE`, `DATETIME`, `TIMESTAMP` | 2026-13-01, 25:00:00, 날짜가 아닌 글자, 범위 밖의 해 | `0000-00-00` | 거절 |
| `TIME` | 900:00:00, 10:60:00 | 838:59:59, 00:00:00 | 거절 |
| `YEAR` | 1800 | 0000 | 거절 |

설계

- 어느 `sql_mode`에서도 그대로 저장되지 않는 값만 거절한다. 모드에 달린 값은 아래 "sql_mode에 달린 값"(작업 1091)에서 다룬다. 거절하는 값은 strict 모드의
  서버도 모두 거절한다.
- 길이와 허용 값은 형식의 글(`COLUMN_TYPE`)에서 읽는다. 열을 고친 뒤에는 모델의 다른 값이 옛것일 수 있다.
- 거절하기 전에 열의 형식과 정렬 규칙이 그대로인지 서버에 묻는다. 그리드는 열 때 읽은 열을 쓰므로, 거절된 사용자가 열을 넓히고 다시 저장해도 거절되었다.
  937의 정수 열도 그랬다. 물음은 거절할 때만 한다.
- `ENUM`과 `SET`은 열의 정렬 규칙으로 비교한다. `_bin`은 글자 그대로, 잘 알려진 규칙(`general`, `unicode`, `0900`, `uca1400`, `latin1_swedish_ci`)은 ASCII,
  한글, 자주 쓰는 한자만 있는 글에서 대소문자만 가리지 않는다. 악센트가 있거나 다른 규칙이면 서버에 맡긴다. 이런 글자가 서로 다르다는 것은 두 서버의
  규칙마다 확인했다. MySQL의 `euckr_korean_ci`는 다른 한자를 같다고 해서 뺐다.
- 번호로 넣는 `ENUM`(`1`)과 비트로 넣는 `SET`(`3`)은 서버가 받는 대로 둔다. 빈 글자는 이미 있는 오류 값일 수 있어 거절하지 않는다.
- 끝의 공백이 넘치는 것은 세지 않는다. `CHAR(10)`에서 온 공백일 수 있고, 서버는 strict 모드에서도 자른다.
- `TIMESTAMP`는 시간대 때문에 한계 앞뒤 이틀은 서버에 맡긴다. 끝은 2038년, MariaDB 11.5부터 2106년이다.
- MySQL과 MariaDB가 아닌 서버(TiDB, Doris 등)에서는 거절하지 않는다. 무엇을 저장하는지 모른다. `PERFORMANCE_SCHEMA` 엔진이 목록에 있는지로 안다.
- strict 모드에서도 서버 대신 앱의 글이 나온다. 묶음을 끈 전송과 CSV 가져오기는 그 행을 건너뛸 수 있다.

남은 것(전처럼 서버에 맡김)

- `latin1`, `ascii`, `utf8mb3`이 아닌 문자 집합(`euckr`, `sjis` 등)에 없는 글자와, 그런 `TINYTEXT` 등의 정확한 바이트 수. 글자마다 적어도 1바이트로 센다.
- 자릿수를 정한 `FLOAT(5,2)`에 넣는 999.996, `DATETIME`의 소수 초.
- SQL 편집기에서 사용자가 실행하는 문장.

속도: SQLite에서 100,000행, 8열(`VARCHAR`, `TEXT`, `latin1`, `DECIMAL`, `DATETIME`, `ENUM`, `SET`)을 네 번씩 옮겼다. 전에는 MySQL 21~28초, MariaDB 7~14초,
지금은 MySQL 25~31초, MariaDB 8~10초로 같은 전송끼리의 차이 안에 있다. 확인만 따로 재면 800,000개 값에 0.3~0.5초다.

### sql_mode에 달린 값 (2026-12-28, 작업 1091)

달력에 없는 날짜와 `NOT NULL` 열의 NULL은 세션의 설정에 따라 그대로 저장되기도, 다른 값으로 저장되기도 한다. strict 모드가 아닌 세션에서 다른 값으로 저장될 것만 거절한다.
strict 모드의 서버에는 전과 똑같이 보낸다.

| 값 | `DATE`, `DATETIME` | `TIMESTAMP` |
|---|---|---|
| `2026-02-31`(그 달에 없는 날) | `ALLOW_INVALID_DATES`가 없으면 거절 | 거절 |
| `2026-00-10`(0인 월이나 일) | `NO_ZERO_IN_DATE`가 있으면 거절 | 거절 |
| `0000-05-10` | 그대로 저장 | 거절 |
| `0000-00-00` | 그대로 저장 | 그대로 저장 |
| `0000-00-00 10:20:30` | `DATETIME`은 `NO_ZERO_IN_DATE`가 있으면 거절 | 거절 |

거절하지 않으면 서버는 `0000-00-00`을 저장한다. 0년의 2월은 28일까지다.

| `NOT NULL` 열의 NULL | 한 행 INSERT(열을 빼고 보냄) | 여러 행 INSERT, UPDATE |
|---|---|---|
| 기본값이 없음 | 거절(서버는 0이나 빈 글자를 저장) | 거절 |
| 기본값이 있음, `ENUM` | 전처럼 기본값(첫 항목) | 거절(서버는 기본값이 아니라 0이나 빈 글자를 저장) |
| `TIMESTAMP` | 위와 같음 | MariaDB와 `explicit_defaults_for_timestamp`를 끈 MySQL은 지금 시각을 저장하므로 전처럼, 아니면 거절 |
| `AUTO_INCREMENT` | 전처럼 다음 번호 | INSERT는 전처럼 다음 번호, UPDATE는 거절(서버는 0을 저장) |
| 생성 열 | 전처럼 | 전처럼 |
| `BEFORE` 트리거가 있는 테이블 | 전처럼 | 전처럼 |

설계

- 값을 확인하는 `DBSAttributeValueGuard`에 기본 메서드 `getSessionGuard(session, nullUse)`를 더했다. `ExecuteBatchImpl`이 실행마다 열에 한 번 부른다. 다른 DB의 열은 자신을 돌려준다.
  문장이 NULL을 빼는지, INSERT나 UPDATE로 보내는지(`NullUse`)를 함께 받는 것은 그에 따라 서버가 다른 값을 넣기 때문이다.
- `MySQLSessionValueCheck`는 그런 값이 올 때만 서버에 묻는다. 묶음의 열마다 `@@sql_mode`를 한 번, NULL이면 열의 지금 정의와 트리거를 한 번 읽는다. 그리드가 가진 정의는 옛것일 수 있다.
- 값을 쓰는 세션에 묻는다. `sql_mode`는 세션마다 다르다.
- 그리드에서 새 행의 `NOT NULL` 열을 비우면, 기본값이 없을 때 저장이 거절된다. 전에는 0이나 빈 글자가 저장되었다.

두 서버에서 형식, 값, 모드, 문장의 꼴을 바꾸며 710가지를 앱과 SQL로 저장해 비교했다. 앱은 서버가 말없이 바꾼 값을 모두 거절했고, 남은 것은 위 표에서 "전처럼"인 경우뿐이다. 0이 든 날짜는
그것을 허용하는 MySQL과 MariaDB 사이에서 다섯 방식 모두 그대로 옮겨진다. 50,000행 복사는 그런 값이 있을 때와 없을 때 모두 9~12초다.

남은 것

- strict 모드에서도 `INSERT IGNORE`는 날짜와 NULL을 바꾸고 경고만 한다. `STRICT_TRANS_TABLES`인 세션의 MyISAM 테이블도 둘째 행부터 그렇다고 MySQL 문서가 말한다. 둘 다 시험하지 않았다.
- 트리거를 볼 권한(`TRIGGER`)이 없으면 트리거가 채울 NULL도 거절한다. 권한이 없는 계정으로는 시험하지 못했다.

## 최대 형식 길이 (2026-12-28, 작업 1088)

설정 "최대 형식 길이"(`maxTypeLengthMapping`, 기본 32767)에 결함이 둘 있었다.

- **원본의 모델이 바뀌었다.** 새 열의 형식을 정할 때 설정의 길이를 원본 열에 썼다. 대상 연결의 한계가 1000이면 전송 뒤에 Oracle 원본의 디자이너가 `VARCHAR2(4000)` 열의 기본값만 고쳐도
  `MODIFY A VARCHAR2(1000) DEFAULT 'r'`을 보내 열이 실제로 짧아졌다. SQL Server 원본의 `ALTER COLUMN`과 DDL도 같았다. 더 긴 값이 이미 있으면 두 서버가 거절한다(ORA-01441, 오류 2628). 테이블을 새로 고치면
  원래 길이로 돌아왔다. 한계를 되돌린 뒤의 다음 전송도 짧은 길이를 썼고, H2 원본은 한계 10에서 `DECIMAL(20,2)`가 `(10,2)`가 되었다.
- **값이 거절되었다.** `VARCHAR(40000)`이 `varchar(32767)`이 되어 35,000자 값이 들어가지 않았다. 잘리지는 않았다.

규칙:

- **전송은 원본의 모델을 바꾸지 않는다.** 길이는 매핑의 것이다. `MappedSourceColumn`이 원본 열을 길이만 바꿔 보여 주고, 형식 매핑과 새 열은 이것을 읽는다.
- **32767은 제한 없음이다.** 새 열은 원본의 길이를 따르고, 대상의 한도보다 길면 대상의 긴 글자 형식이 된다. 대상이 한도를 알리지 않으면(일반 드라이버) 32767보다 긴 글자 열은 긴 글자 형식이 된다. 그런 형식이 없으면 전처럼 32767이다.
  - 저장된 값이 32767인 연결과 작업도 같다. 설정 화면은 세 값을 함께 저장하므로, 저장된 32767이 사용자가 고른 것인지 알 수 없다.
- **다른 값은 사용자의 한계다.** 원본의 글자·이진 열이 더 길면 새 열을 그 길이로 만들고, 더 긴 값은 열 이름과 함께 거절한다. SQLite 대상은 선언한 길이를 지키지 않으므로 대개 그대로 담는다.
  - 숫자의 자릿수와 시각에는 쓰지 않는다. 전에는 H2 원본의 자릿수를 줄였다.
  - PostgreSQL 원본에도 이제 적용된다. 전에는 그 열의 길이를 바꿀 수 없어 적용되지 않았다.
  - MySQL과 MariaDB 사이에서는 적용되지 않는다. 원본의 형식 글을 그대로 옮긴다(전과 같다).
  - 쿼리 결과의 열에는 적용되지 않는다(전과 같다).
- 매핑에 저장된 형식(사용자가 직접 넣은 형식)과 이미 있는 대상 테이블은 바뀌지 않는다. 테이블을 만든 작업을 다시 실행하면 그 테이블을 찾아 기존 열에 넣는다.
- CSV 가져오기: 열의 길이는 읽은 값 가운데 가장 긴 것의 길이를 올림한 것이다(`StreamDataImporterColumnInfo.updateMaxLength`). 한계보다 길면 다음 행에서 다시 잘리던 것도 고쳤다.

확인(PostgreSQL, MySQL, MariaDB, SQL Server, Oracle, SQLite, H2):

| | 고치기 전 | 고친 뒤 |
|---|---|---|
| Oracle 원본, 대상 한계 1000, 전송 뒤 기본값 바꾸기 | `VARCHAR2(1000)` | `VARCHAR2(4000)` |
| SQL Server 원본, 같은 한계, 전송 뒤 NOT NULL로 | `nvarchar(1000)` | `nvarchar(4000)` |
| 35,000자, 원본 다섯(`VARCHAR(40000)`) × 대상 일곱, 기본 설정 | `varchar(32767)`인 대상은 거절(SQLite에서 SQLite로는 저장) | 모두 저장 |
| 3,000자, 원본 다섯 × 대상 일곱, 한계 1000 | SQLite 대상과 MySQL 계열 사이는 저장, 나머지는 거절. PostgreSQL 원본은 한계 없이 저장 | PostgreSQL 원본도 거절, 나머지는 같음 |
| MySQL `MEDIUMTEXT`, `LONGTEXT`, `MEDIUMBLOB`, `LONGBLOB` → H2 | `VARCHAR(32767)`, `BINARY VARYING(32767)`, 긴 값은 거절 | CLOB, BLOB, 값이 같음 |
| CSV의 35,000자 → PostgreSQL, SQLite, H2의 새 테이블 | 거절 | `varchar(65536)`, 저장 |
| CSV의 35,000자 → MySQL, SQL Server, Oracle의 새 테이블 | 저장 | 저장 |

### H2와 SQLite의 긴 열

"최대 형식 길이"의 기본값(32767)이 이 두 대상의 긴 형식을 가리고 있었다. H2와 SQLite가 자기 한도를 직접 알린다.

| 대상 | 글자의 한도(`FEATURE_MAX_STRING_LENGTH`) | 더 긴 원본 열 |
|---|---|---|
| H2 | 서버가 알리는 `CHARACTER VARYING`의 길이(2.1.210까지 1,048,576, 그 뒤 1,000,000,000) | `H2SQLDialect.convertExternalDataType`: 1,048,576보다 길면 `CHARACTER LARGE OBJECT`, `BINARY LARGE OBJECT`(1.x는 `CLOB`, `BLOB`) |
| SQLite | 1,000,000,000(`SQLITE_MAX_LENGTH`의 기본값) | 길이 없이 씀. `longtext(4294967295)`가 아니라 `longtext` |

- H2의 버전과 관계없이 1,048,576을 쓰는 까닭: H2 2.x의 모든 버전이 받는 길이이고, H2는 `VARCHAR`와 `VARBINARY`를 메모리에 둔다.
- 길이를 아는 LOB은 길이도 쓴다. MySQL `MEDIUMTEXT`는 `CHARACTER LARGE OBJECT(16777215)`가 된다. 새 테이블을 만드는 문장이 원본의 길이를 붙이므로, 형식에 길이가 없으면 스키마 비교가 방금 만든 열을 늘 다르다고 했다.
- 스키마 비교도 같은 형식을 쓴다. 전에 만든 H2 테이블의 `CHARACTER VARYING(16777215)` 열은 이제 형식의 차이로 나온다.

## 기본값이 있는 열의 NULL (2026-12-29, 작업 1191)

- 증상(26.5.1까지): 원본의 NULL이 대상 열의 기본값이 되었다. 작업은 "성공"으로 끝났고 알리지 않았다. 테이블 복사, 쿼리 결과의 복사, "빈 문자열을 NULL로"를 켠 파일 가져오기가 그랬다. "여러 행 INSERT 문 사용"과
  대량 로드는 NULL을 넣었다.
- 원인: 한 행씩 넣는 INSERT는 NULL인 열을 뺀다(`ExecuteInsertBatchImpl`). 서버는 빠진 열에 기본값을 넣는다. 그리드의 새 행에서 비워 둔 칸에는 맞지만, 옮긴 행의 NULL은 원본의 값이다. DBeaver에서 온 코드다.
- 고친 것: 데이터 전송이 새 선택 `DBSDataManipulator.OPTION_WRITE_NULLS`로 NULL도 값이라고 알리고, INSERT는 NULL을 받는 열에 NULL을 보낸다. 그리드는 새 행의 칸이 값을 가졌을 때만 이 선택을 쓴다(작업 1194,
  [swing-grid-editing.md](swing-grid-editing.md) "새 행의 NULL").

| 원본이 NULL일 때 대상 열 | 전 | 지금 |
|---|---|---|
| NULL을 받는 열(기본값이 있거나 없거나) | 기본값, 없으면 NULL | NULL |
| `NOT NULL`인 열 | 기본값, 없으면 서버가 거절 | 전과 같음 |
| 데이터베이스가 값을 만드는 열(identity, serial, 자동 증가, `rowversion`, 생성 열) | 만든 값 | 전과 같음 |
| NULL을 받는지 알 수 없는 열 | 기본값 | 전과 같음 |
| 건너뛴 열, 짝지은 원본이 없는 열 | 기본값 | 전과 같음 |

- **저장된 작업도 이제 NULL을 넣는다.** 새 선택 칸은 없다. 기본값을 원하면 원본 쿼리에서 `COALESCE`로 바꾸거나 그 열을 건너뛴다.
- **고유 키가 겹칠 때 갱신:** 원본의 NULL이 있던 행의 그 열도 NULL로 바꾼다. 전에는 열의 기본값으로 바꾸었다. 데이터베이스가 값을 만드는 열은 전처럼 그대로 둔다.
- **모든 열이 NULL인 행:** NULL을 받는 열이 하나라도 있으면 네 DB 모두 NULL인 행이 된다. 전에는 PostgreSQL과 SQL Server가 기본값의 행을, MariaDB와 Oracle이 NULL의 행을 넣었다.
- **Oracle의 빈 글자:** Oracle은 `''`를 NULL로 본다. 처리기가 보낸 빈 글자는 전에도 INSERT에 있었으므로 서버가 NULL을 저장했고, 지금도 NULL이다. 기본값이 들어가던 것은 원본이 NULL인 칸뿐이다.
- **NULL을 받는지 알 수 없는 열**은 열이 스스로 말한다(`DBSEntityAttribute.isNullabilityKnown`). NULL을 보냈다가 돌던 작업이 실패하지 않도록 전처럼 뺀다.
  - 뷰의 열. 아래 테이블의 `NOT NULL`을 뷰는 모른다.
  - JDBC 드라이버가 `columnNullableUnknown`으로 답한 열(드라이버로만 여는 DB), Manticore Search의 모든 열.
  - PostgreSQL에서 `NOT NULL` 도메인이거나 그런 도메인 위의 도메인인 열, 형식을 읽지 못한 열. 열 자신은 `NOT NULL`이 아니므로 `isRequired`와 DDL, 스키마 비교, 테이블 디자이너는 그대로다.
- `NOT NULL`을 `CHECK` 제약이나 도메인의 `CHECK (VALUE IS NOT NULL)`로만 둔 열은 가려낼 수 없다. 전에는 기본값이 들어갔고 지금은 서버가 거절해 작업이 멈춘다.
- 드라이버가 모르는 형식의 열(Oracle `VECTOR`. MariaDB `INET4`·`INET6`은 작업 1228에서 고침)은 NULL도 묶을 수 없다. 전처럼 빼므로 기본값이 없으면 NULL이 된다. 값은 전부터 묶지 못해 작업이 멈춘다. 값을 매개 변수 없이 글로 쓰는 선택을 켜면 `NULL`을 쓴다.
- **문장 수:** 뺀 열이 달라질 때만 문장을 새로 준비한다. NULL인 자리가 행마다 다른 6행은 INSERT가 여섯 문장에서 하나가 되었다. 네트워크 너머의 서버로 이런 1,000행을
  넣으면 PostgreSQL은 47초에서 3초로, SQL Server는 14초에서 2초로 줄었다. NULL이 없거나 늘 같은 자리에 있으면 전과 같다.
- NULL의 형식: 값 처리기가 열의 형식으로 보낸다. NULL이 먼저 오는 행과 값이 먼저 오는 행을 섞어 확인했다. PostgreSQL 45가지(`varbit`, enum, 배열, 복합 형식, `json`, `xml`, 범위), MariaDB 32가지, MySQL 31가지,
  SQL Server 36가지(`varbinary(max)`, `image`, `xml`, `sql_variant`, `hierarchyid`, `geometry`), Oracle 35가지(LOB, `LONG`, `XMLTYPE`, `SDO_GEOMETRY`, 사용자 형식). H2와 SQLite는 글자와 수만 확인했다. Oracle의 네 형식은
  [model-fixes.md](model-fixes.md) "Oracle이 받지 않던 NULL"(작업 1202)이 먼저 있어야 한다.
- Oracle은 "여러 행 INSERT 문 사용"과 대량 로드를 켜도 한 행씩 넣는다.
- "여러 행 INSERT 문 사용"은 모든 열에 NULL을 썼다. 작업 1228부터는 아래 "여러 행 INSERT와 NULL".
- 실행하지 못한 것: Manticore Search, StarRocks, ShardSphere(Altibase 계열), Hive.

## SQL Server에서 반올림되던 소수 (2026-12-29, 작업 1255)

- 증상(26.5.1까지): SQL Server로 테이블을 복사하거나 파일을 가져올 때 "여러 행 INSERT 문 사용"을 켜면 `decimal`·`numeric` 값의 소수가 반올림되어 저장되었다. 작업은 "성공"으로 끝났고 알리지 않았다.

| 한 문장에 함께 든 값(대상 열) | 전 | 지금 |
|---|---|---|
| 4.125와 NULL(`decimal(12,3)`) | 4.000 | 4.125 |
| 7.5와 NULL(`numeric(30,10)`) | 8 | 7.5 |
| 4.125와 3. 원본이 PostgreSQL `numeric`이나 CSV 파일(`decimal(12,3)`) | 4.000 | 4.125 |
| 0.0000000001과 7.5. 원본은 위와 같음(`numeric(30,10)`) | 0 | 0.0000000001 |
| 값을 글로 쓰는 선택도 켬: 소수 38자리 값과 0. 원본이 CSV 파일(`decimal(38,38)`) | 끝자리가 달라짐 | 저장된 값 그대로 |

- 원인: 드라이버는 값마다 `decimal(38, 그 값의 소수 자리 수)`로 알리고, NULL은 소수 자리 없이 알린다. 여러 행의 `VALUES`에서 서버는 한 열의 값들을 한 형식으로 맞춘다. 38자리를 넘으면 정수 자리를 지키고 소수 자리를 가장 적은 값에
  맞춰 줄인다. 원본이 SQL Server이고 NULL이 없으면 모든 값의 자리 수가 같아서 드러나지 않았다. DBeaver에서 온 코드다.
- 고친 것: `SQLServerDecimalValueHandler`가 값을 적어도 **대상 열의 소수 자리 수**로 보내고 NULL은 글 형식(`varchar`)으로 보낸다. 정수도 `bigint`가 아니라 이 형식으로 보낸다(`bigint`는 정수 자리 19개로 친다). 38자리에 들어가지 않는 값은 그대로 보내고 서버가 거절한다.
  열보다 소수 자리가 많은 값은 전처럼 서버가 열에 맞춰 반올림한다.
- 값을 글로 쓰는 문장에서 소수점 없는 수는 `int`이고 정수 자리 10개로 친다. 그래서 소수 자리가 28개를 넘는 열에서만 `0`을 `0.000…`으로 쓴다. 다른 열의 글은 그대로다. SQL 내보내기와 SQL 생성도 같은 글을 쓴다.
- **Microsoft 드라이버에서만 바뀐다**(`SQLServerUtils.isDriverMicrosoft`). "MS SQL Server (Generic)" 아래에 이 드라이버로 직접 만든 항목은 일반 모델을 쓰므로 `SQLServerMetaModel`이 처리기를 준다. Sybase 드라이버도 같은 플러그인을 쓰지만 전과 같다. Sybase는 글을 십진수로 저절로 바꾸지 않아 글로 보낸 NULL을 거절할 수 있고, 시험할 서버가 없다.
  jTDS로 SQL Server에 연결한 때도 전과 같다. 같은 결함이 있는지 확인하지 못했다. 거기서는 이 선택을 끄면 된다.
- 이미 옮긴 데이터 찾기: 이 선택을 켜고 SQL Server로 옮긴 테이블의 `decimal`·`numeric` 열마다 `SUM`이나 값을 원본과 비교한다. 소수 자리가 0으로만 끝나는 값이 갑자기 많으면 의심한다.
- 같은 원인을 찾아본 곳
  - 다른 형식: `money`, `smallmoney`, `float`, `real`, `datetime2`, `datetime`, `date`, `time`, `datetimeoffset`, `varbinary`, `binary`, `varchar`, `nvarchar`, `char`, `sql_variant`, 별칭 형식(`CREATE TYPE … FROM`), 정수. 자리 수와 길이가 다른 값을 섞어 여러 행과 한 행씩을 비교했고 같았다.
  - PostgreSQL `numeric`과 CSV의 소수 0·2·18자리 값, 정수 20자리 값, 0, NULL을 한 문장으로 `decimal(38,18)`에 넣은 결과도 원본과 같았다.
  - 한 행씩, 묶음, 그리드 저장: 문장 하나에 한 행이라 해당하지 않는다. Agent의 `insertRows`·`importCsv`·`copyTable`은 MySQL·MariaDB에만 여러 행 문장을 쓴다. 둘은 코드로 확인했다.
  - 키로 찾기(`IN (?, ?)`): 서버가 값마다 따로 비교한다. 자리 수가 다른 값을 섞어도 맞는 행만 찾았다.
  - 다른 서버: PostgreSQL, MariaDB, H2는 값을 하나씩 대상 열의 형식으로 바꾼다. 같은 비교에서 네 방법이 모두 원본과 같았다. Oracle과 대량 로드는 여러 행 문장을 쓰지 않는다(대량 로드는 PostgreSQL `COPY`뿐).
- 실행하지 못한 것: Azure, Fabric, Babelfish, jTDS 드라이버, 여러 행 INSERT를 쓰는 DB2, BigQuery, Snowflake, Vertica, Exasol.

## sql_variant의 값 (2026-12-29, 작업 1259)

**증상(26.5.1까지).** SQL Server의 `sql_variant` 열로 옮긴 값은 모두 `nvarchar`가 되었고 작업은 "성공"으로 끝났다. 글이 된 `5`는 `5`와 같지 않아서 비교와 조인이 행을 찾지 못한다. UTF-8 글이 아닌 이진 값에서는 작업이 멈췄다.
그렇게 옮긴 값은 원본에서 다시 옮겨야 한다.

**원인.** `sql_variant`의 처리기에 `INSTANCE`가 없어서 `SQLServerSQLVariantValueHandler.INSTANCE`가 상속받은 글자 처리기였다. 그 처리기는 값을 글로 바꿔 글로 보낸다. 서버는 값을 보낸 형식을 값과 함께 저장한다.

**지금.** 값을 드라이버가 준 Java 형식 그대로 보낸다. 행 묶음, 한 행씩, 여러 행 INSERT, 값을 글로 쓰는 INSERT의 결과가 같다.

| 원본 값의 형식 | 저장되는 형식 |
|---|---|
| `int`, `smallint`, `bigint`, `bit`, `float`, `real`, `datetime2`, `date`, `time`, `datetimeoffset`, `varbinary`, `nvarchar`, NULL | 같음 |
| `decimal(p, s)`, `money`, `smallmoney` | `decimal(38, s)`. 값은 같음 |
| `tinyint` | `smallint`. 값은 같음 |
| `smalldatetime` | `datetime2`. 값은 같음 |
| `datetime` | `datetime2`. 보이는 글은 같지만 원본의 1/300초 단위 값과 같다고 비교되지 않을 수 있음(`.127`) |
| `binary`, `char`, `varchar` | `varbinary`, `nvarchar`. 값은 같음 |
| `uniqueidentifier` | `nvarchar`. 전과 같음 |

- 다른 형식의 열에서 온 비트와 순간은 아래 "원본 열의 형식을 아는 값"을 본다.
- 표의 아래쪽은 드라이버가 저장된 형식의 이름을 알려 주지 않기 때문이다. Java 형식이 같으면 구별할 수 없다. 그 형식을 지켜야 하면 서버 안에서 `INSERT … SELECT`로 옮긴다.
- 1582년 10월 5일부터 14일까지의 날짜는 드라이버가 `sql_variant`에서 10일 뒤로 읽는다. 고치지 못한다. 다른 열에서 온 그 날짜는 맞게 저장한다.
- 다른 DB의 값도 형식대로 저장한다(수, 이진 값, 날짜, 시각, UUID, 참·거짓). 정수 열의 값은 `bigint`가 된다. 38자리가 넘는 소수, `NaN`, 무한대는 이 서버에 없으므로 글로 둔다. CSV의 글은 전처럼 `nvarchar`다.
- **표의 칸에 넣은 글**(작업 1254): 칸에 든 값의 종류를 지킨다. 이진 값이 든 칸에 붙여넣거나 친 `0x…`(짝수 자리 16진수)는 그 바이트다. 26.5.1까지는 말없이 글 `0x…`이 저장되었다. `0x`가 없거나 자릿수가 홀수거나 16진수가 아닌 글자가 있으면
  전처럼 글이다. 다른 값이나 NULL이 든 칸과 새 행에서는 `0x…`도 글이다: 값을 읽는 형식이 칸마다 하나여야 하고, 글 `0x0A`를 저장하려는 것일 수 있다.
  - 칸마다 데이터베이스에서 읽은 값으로 정한다(`ResultSetEditModel.setTypedValue`). 붙여넣기, 칸 편집기, 레코드 보기, 값 패널, 찾아 바꾸기가 모두 이 길을 지난다. 위나 아래 행의 값을 복사하는 명령은 원래 값의 형식을 지킨다.
  - 칸 편집기와 레코드 보기의 편집기는 이진 값의 글을 `0x…`로 시작한다(`ResultSetEditModel.getEditText`). 그래서 `0x0A0B`를 `0x0A0C`로 고치면 이진 값으로 남는다. 앞의 `0x`를 지우면 글이다. 표에는 전처럼 `0x` 없이 보인다.
    표가 앞부분만 보이는 2,000바이트가 넘는 값은 편집기를 열지 않는다: 잘린 글이 값 전체로 저장된다. 16진수로 편집을 쓴다.
  - 일부러 다른 곳: 값 패널은 이진 값을 16진수 덤프로 보이기만 하고, 외부 편집기는 바이트가 든 파일을 연다. 찾아 바꾸기는 표에 보이는 글을 바꾸므로 `0x`가 없고, 바꾼 값은 글이 된다.
  - 수, 날짜, 시각, 참·거짓이 든 칸에 넣은 글은 그 종류의 값으로 읽히면 그 종류로 저장한다. 26.5.1까지는 5를 6으로 고쳐도 `nvarchar`가 되어 `v = 6`으로 찾지 못했다.
    종류를 지키고 형식은 글을 따른다: 옛 형식을 지키면 서버가 값을 거절하거나 반올림할 수 있다.

    | 칸에 든 값 | 읽는 글 | 저장되는 형식 |
    |---|---|---|
    | 정수 | `6`, `-3` | 칸의 형식. 들어가지 않으면 담을 수 있는 다음 형식(`int`, `bigint`, `decimal(38, 0)`). `tinyint`는 `smallint` |
    | 정수, `decimal`, `money` | `3.5`, `1.50` | `decimal(38, 글의 소수 자릿수)` |
    | `float`, `real` | `5`, `2.25`, `1.0E300` | `float`나 `real`. `real`에 정확히 담지 못하면 `float`, 거기에도 담지 못하면 `decimal` |
    | `bit` | `true`, `false` | `bit` |
    | `date`, `datetime`, `smalldatetime`, `datetime2`, `datetimeoffset` | `2022-12-31` | `date` |
    | 위와 같음 | `2022-12-31 10:11:12`, 소수 초 7자리까지 | `datetime2` |
    | 위와 같음 | `2022-12-31 10:11:12.1234567 +09:00` | `datetimeoffset` |
    | `time` | `10:11:12`, 소수 초 7자리까지 | `time` |

  - 표가 보이고 복사하는 꼴만 읽는다. 이 열은 사용자의 수·날짜 형식을 쓰지 않으므로 그 형식의 `1,234`나 `2022/12/31`도 글이다. `007`, `+5`, `1e3`, `10:11`, `2022-1-5`, `bit` 칸의 `1`처럼 다른 뜻일 수 있는 글, 없는 날짜,
    서버에 없는 값(38자리가 넘는 수, 0년, `+15:00`)도 글로 둔다. 거절하지 않는다.
  - 고치지 않은 글은 읽은 값 그대로다: `datetime`도 `datetime`으로 남는다. 다른 칸에서 복사한 값은 위의 표를 따른다. 값은 같고, `datetime`과 `uniqueidentifier`는 위 첫 표의 까닭으로 `datetime2`와 `nvarchar`가 된다.
  - NULL이나 글이 든 칸과 새 행은 전처럼 `nvarchar`다. 친 수를 모두 수로 저장하면 `00123`과 `12345`를 함께 붙여넣은 열에 글과 수가 섞인다(SQLite의 형식 없는 열과 같은 규칙, [sqlite-untyped-columns.md](sqlite-untyped-columns.md) "친 글과 숫자").
  - `time`의 소수 초를 표와 파일에 보인다. 26.5.1까지는 `10:11:12.1234567`이 `10:11:12`로 보여 복사한 글과 CSV에서 잘렸다. 이 열의 다른 날짜와 시각은 모든 자리를 보이고 있었다.
- **`CAST(? AS sql_variant)`:** 여러 행의 VALUES에서 서버는 한 열의 값들을 한 형식으로 맞춘다. 그대로 쓰면 수와 글이 섞인 문장을 서버가 거절한다. 매개 변수와 리터럴마다 `sql_variant`로 바꾸면 맞추지 않는다. SQL 만들기와 SQL 내보내기의 글도 그렇다.
  전에는 날짜와 참·거짓이 실행되지 않는 글이었고, 날짜만 있는 값(`2026-01-02`)은 뺄셈으로 계산되었다.
- **시각:** 드라이버는 시각을 `datetime`으로 보낸다([exact-times.md](exact-times.md)). 글로 묶고 문장에서 `CAST(? AS time)`으로 형식을 정한다. `real`도 드라이버가 `float`로 보내므로 같게 한다. 소수 초는 드라이버의 `java.sql.Time`에 없어서 `LocalTime`으로 다시 읽는다.
- **`datetimeoffset`**(작업 1361): 드라이버의 객체(`microsoft.sql.DateTimeOffset`)를 읽자마자 `OffsetDateTime`으로 바꾼다. 26.6.0까지는 객체 그대로여서 데이터 전송에서 `datetime2`,
  PostgreSQL·MySQL·Oracle의 날짜와 시각 열이 `can't be read as a value of column`으로 거절했다. 지금은 `datetimeoffset` 열과 같은 규칙이다: 시간대가 없는 열에는 앱의 시간대의 시각, 시간대가 있는 열에는 그 순간이 들어가고,
  `date`와 `time` 열은 거절한다. 글자 열에는 전과 같은 글(`2026-07-01 10:20:30.1234567 +05:30`)이 들어간다. `datetimeoffset` 열의 글(`2026-07-01T10:20:30.123456700+05:30`)은 SQL Server가 다시 읽지 못해 따르지 않았다.
  - 드라이버가 `sql_variant`에 보내는 1582년 전의 값은 며칠 옮겨졌다: `1500-03-01`이 `1500-02-20`이 되었다. 다른 DB의 시간대 있는 시각도 그랬다. 이런 값만 글로 묶고 `CAST(? AS datetimeoffset)`으로 형식을 정한다.
    다른 값은 드라이버가 그대로 보낸다: 행을 고칠 때의 조건에는 `CAST`가 없어서 글이면 행을 찾지 못한다. 1582년 전의 값이 든 `sql_variant`가 키인 행은 전처럼 찾지 못한다.
  - Oracle `TIMESTAMP WITH TIME ZONE`은 `nvarchar`가 되었고 이제 `datetimeoffset`이다.
- **NULL:** NULL의 글이 값의 글과 다르면 행마다 문장을 새로 준비하므로 `DBDValueBinder.makeNullBind`를 두었다. NULL은 글 형식으로 묶는다. 글과 NULL이 번갈아 나오는 4,000행이 약 43초에서 1초가 되었다.
- **속도:** 한 묶음 안에서 형식이 바뀔 때마다 드라이버가 요청을 따로 보낸다. 형식이 행마다 다른 4,000행은 왕복 11ms인 연결에서 45초, "여러 행 INSERT 문 사용"을 켜면 1.6초다.
- 표에서 행을 지우거나 고칠 때 `sql_variant` 열이 조건에 들어가도 행을 찾는다. 전에는 글이 아닌 값은 찾지 못했다. `datetime`, `time`, `uniqueidentifier`는 지금도 찾지 못한다.
- jTDS와 Sybase 드라이버는 값을 어떤 형식으로 보내는지 확인하지 않았으므로 전과 같다.

## 원본 열의 형식을 아는 값 (2027-01-02, 작업 1356·1380)

값의 Java 형식만으로는 모르는 것이 둘 있다. `Timestamp`는 PostgreSQL `timestamptz`의 순간일 수도, MySQL `DATETIME`에 적힌 시각일 수도 있다. `Byte`는 비트일 수도, 수일 수도 있다. 대상의 값 처리기는 원본 열을 몰라서 26.6.0까지 이렇게 저장했다.

| 원본 | 대상 | 26.6.0까지 | 지금 |
|---|---|---|---|
| PostgreSQL `timestamptz`, Oracle `WITH LOCAL TIME ZONE` | `sql_variant` | `datetime2`, 앱의 시간대의 시각 | `datetimeoffset`, 그 순간 |
| SQL Server `bit`, MySQL·MariaDB `BIT(1)` 열 | `sql_variant` | `smallint` | `bit` |
| PostgreSQL `timestamptz`의 1908년 4월 전(서울) | Oracle `WITH LOCAL TIME ZONE` | 33분이나 52초 늦은 순간 | 그 순간([offset-seconds.md](offset-seconds.md) "Oracle의 지방 평균시") |

- **구조:** 전송은 행을 넘기기 직전에 대상의 처리기가 `DBDCopiedValueHandler`이면 원본 열과 그 처리기를 함께 준다. 처리기가 저장할 값을 돌려준다(`OracleTimestampValueHandler`, `SQLServerSQLVariantValueHandler`).
  전송은 어떤 서버의 형식 번호도 모른다. 순간인지는 원본의 처리기가 답한다(`DBDInstantValueHandler.getInstant`).
- 매핑의 변환기가 값을 본 다음이다. 그래서 변환기가 받는 값은 전과 같다.
- 적힌 시각(`timestamp`, `DATETIME`)은 전과 같다. MySQL·MariaDB `TIMESTAMP`도 `sql_variant`에는 세션의 시각이 `datetime2`로 들어간다: 그 열은 순간을 담는 열이 아니어서 세션의 시간대를 묻지 않는다("MySQL과 MariaDB의 TIMESTAMP").
- 저장된 작업도 다음 실행부터 새 형식으로 저장한다. 전에 옮긴 행은 그대로이고, `sql_variant`에서 `bit`의 1과 `smallint`의 1은 같다고 비교되지만 `datetime2`와 `datetimeoffset`은 다른 값이다.
- Agent의 `copyTable`도 `timestamptz`를 `sql_variant`에 `datetimeoffset`으로 넣는다(`CopiedObjects`). 비트는 전부터 `bit`였다.

## rowversion의 복사 (2027-01-02, 작업 1355)

SQL Server의 `rowversion`(서버와 드라이버가 부르는 이름은 `timestamp`) 값은 서버만 만든다. 26.6.0까지 이 열이 있는 테이블을 SQL Server의 새 테이블로 옮기면 `Table '…' does not have the identity property`(8106)로 실패하고 빈 테이블이 남았다.

- **원인은 둘이다.**
  - `SQLServerTableBase.isIdentity`가 `isAutoGenerated()`로 판단했다. 계산 열과 `rowversion` 열에서도 참이라, identity가 없는 테이블에 `IDENTITY_INSERT`를 켰다.
  - 새 열이 원본과 같은 `timestamp`였다. 서버는 이 형식의 열에 값을 받지 않는다(273). `copyTable`도 이 오류로 실패했다.
- **새 열은 `binary(8)`이다.** 값은 원본의 8바이트 그대로이고 원본의 `NOT NULL`도 받는다. 형식은 대상의 방언이 정한다(`SQLDataTypeConverter.getCopiedType`). 데이터 전송과 `copyTable`이 같은 규칙을 쓴다. 스키마 비교는 전과 같이 `timestamp`로 만든다: 값을 옮기지 않는다.
- "자동 생성 열(ID, serial)의 값 복사"를 끄면 테이블의 `rowversion` 열은 옮기지 않으므로 새 열도 전과 같이 `timestamp`이고 서버가 새 값을 만든다. 쿼리의 결과에서는 드라이버가 이 열을 자동 생성 열로 알리지 않아 옵션과 관계없이 옮긴다.
- 매핑에서 고른 형식과 이미 있는 테이블은 그대로 둔다. `rowversion`이나 계산 열로 가는 매핑은 이제 서버의 까닭(273, 271)으로 거절된다. 그 열을 "건너뛰기"로 두면 나머지 열을 옮긴다.

## 여러 행 INSERT와 NULL (2026-12-29, 작업 1228)

증상(26.5.1까지): NULL이 있는 행을 옮기면 작업이 실패했다. 소수가 반올림되던 것은 위의 작업 1255다.

| 경우 | 전 | 지금 |
|---|---|---|
| "여러 행 INSERT 문 사용", `NOT NULL`이고 기본값이 있는 열의 NULL | 서버가 거절 | 한 행씩 넣을 때처럼 기본값 |
| 같은 선택, 데이터베이스가 값을 만드는 열의 NULL | PostgreSQL과 SQL Server가 거절. MariaDB는 번호를 만듦 | 만든 값 |
| 같은 선택, SQL Server `time` 열에 NULL과 소수 초가 있는 시각이 함께 있음 | 서버가 거절(241) | 저장된 값 그대로 |
| SQL Server identity 열의 값도 옮기는데 어떤 행은 NULL(모든 방법) | 서버가 거절(545, 515, 339) | 그 행만 만든 값 |
| MariaDB `INET4`·`INET6` 열의 값(값을 글로 쓰는 선택이 꺼져 있을 때 모든 방법) | "binding not supported" | 저장됨 |

- **열을 빼는 규칙:** 여러 행 문장도 열을 뺀다(`ExecuteBatchWithMultipleInsert.isNullWritten`). `DEFAULT`라고 쓰는 길은 고르지 않았다. SQL Server는 identity 열의 `DEFAULT`를 받지 않고 SQLite에는 그 말이 없다.
- 문장 하나에는 열 목록이 하나다. 그래서 빼는 열이 달라지는 행에서 새 문장을 시작한다. NULL이 `NOT NULL` 열에 번갈아 나오면 문장마다 행이 적어진다. 그런 행은 전에는 실패했다.
- 여러 행에서는 **확실히** 받지 않는 열만 뺀다. NULL을 받는지 모르는 열(뷰 등)에는 전처럼 NULL을 보낸다. 한 행씩은 반대로 확실히 받는 열에만 보낸다. 두 방법이 모르는 열에서 다른 것은 전과 같다.
- 중복 키일 때 갱신: 규칙이 한 행씩과 같아졌다. NULL인 행은 AUTO_INCREMENT 번호를 지키고, 값이 있는 행은 그 값으로 바꾼다. 전에는 같은 문장에 NULL인 행이 있으면 값이 있는 행도 번호를 바꾸지 않았다.
- **SQL Server `time`:** 드라이버는 NULL인 `time`을 `datetime`으로 알린다. 값은 정밀도 때문에 글로 보낸다([exact-times.md](exact-times.md)). 한 문장의 같은 열에 둘이 있으면 서버가 글을 `datetime`으로 바꾸려다 실패한다. NULL도 글 형식으로 보낸다. Microsoft 드라이버에서만 그렇게 하고 jTDS와 Sybase 드라이버는 전과 같다.
- **SQL Server identity:** 값을 옮기는 동안 `IDENTITY_INSERT`가 켜져 있고, 켜져 있으면 서버는 identity가 빠진 INSERT를 거절한다(`DEFAULT`와 NULL도 거절). 그 행을 넣기 전에 끄고 값이 있는 행 앞에서 다시 켠다
  (`SQLServerTableBase.switchIdentityInsert`). 지금 켜 둔 테이블은 실행 컨텍스트가 안다. 그리드와 Agent의 INSERT는 켜지 않으므로 그대로다. 두 종류가 번갈아 나오면 행마다 두 문장을 더 보낸다.
- **MariaDB `INET4`·`INET6`:** 글로 묶는다. 값 처리기는 플러그인의 형식 목록(`plugin.xml`)으로 찾으므로 거기에도 있어야 한다.

## 모든 열을 건너뛴 테이블 (2026-12-29, 작업 1269)

- 증상(26.5.1까지): 테이블 복사에서 모든 열을 "건너뛰기"로 두면 작업은 성공이라 하고 원본의 행 수만큼 기본값이나 NULL뿐인 행을 넣었다. "대상 비우기"나 테이블 다시 만들기를 함께 고르면 전에 있던
  행이 사라졌다. "여러 행 INSERT 문 사용"을 켜면 비운 뒤에 `/ by zero` 오류로 멈췄다.
- 고침: 넣을 열이 하나도 없으면 원본과 대상의 이름을 말하고 거절한다(`DatabaseTransferConsumer.checkMappedColumns`). 저장된 작업도 같다. 테이블이 여럿이면 모두 확인한 뒤에 첫 대상을 만들거나 비우므로
  ("결과에 없는 원본 열"과 같은 규칙), 하나라도 그러면 아무것도 옮기지 않는다. 테이블째로 건너뛴 것은 오류가 아니다.
- 파일 가져오기 마법사는 전부터 매핑 단계에서 거절했다.
- 거절하지 않는 것: 자동 생성 열뿐인 테이블을 그 열 없이 옮기기, 열이 없는 원본 테이블(PostgreSQL의 `CREATE TABLE t ()`). 원본의 행마다 대상이 값을 만드는 행을 넣는다. MySQL과 MariaDB, 그리고
  "여러 행 INSERT 문 사용"은 `/ by zero`로 멈췄으나 이제 넣는다(`ExecuteInsertBatchImpl`).

## 한 열로 가는 두 열 (2026-12-29, 작업 979)

원본의 두 열이 대상의 한 열로 가면 대상을 만들거나 비우기 전에 두 열의 이름을 말하고 거절한다. 까닭과 규칙은 [generic-keys.md](generic-keys.md) "이름이 따옴표째인 열"에 있다.

## 대상이 같은 이름으로 보는 두 열 (2026-12-29, 작업 1282)

- 증상(작업 1282 전, 26.5.1은 코드로 확인): 원본에 `a`와 `A`가 있는 테이블을 "다시 만들기"로 MySQL, MariaDB, SQL Server, SQLite에 옮기면 기존 테이블이 지워진 뒤 `CREATE TABLE`이 거절되어 테이블과 행이 없어졌다.
  Oracle과 H2에서는 새 테이블이 만들어졌지만 INSERT가 한 열을 두 번 불러 빈 테이블만 남았다.
- 원인은 둘이다.
  - 전송 전의 검사(위 "한 열로 가는 두 열")가 이름을 글자 그대로만 비교했다.
  - `DatabaseMappingContainer.getAttributeMapping`이 원본 이름을 대상의 대소문자로 바꾼 뒤 찾았다. Oracle과 H2에서는 `a`도 `A`가 되어 `A`가 `a`의 매핑을 받았다. 지금은 원본의 이름 그대로 먼저 찾는다.
- 지금은 대상이 한 이름으로 보는 두 열을 무엇이든 지우거나 만들기 전에 거절한다. 두 열을 말하고, 아무것도 바꾸지 않았다고 말한다. 저장한 작업도 같은 곳(`DTTaskHandlerTransfer`)을 지난다. 대상이 둘을 다 가질 수 있으면 둘 다 옮긴다.
- 무엇이 같은 이름인지는 서버마다 달라서 대상에 묻는다(`DBStructUtils.findSameColumnNames`). 방언이 답하고(`SQLDialect.isSameColumnName`), SQL Server는 데이터베이스가 자기 collation으로 서버에서 비교한다(`DBSColumnNameComparator`).
- SQL Server에 묻는 질의는 `UNION ALL`로 쓴다. `FROM (VALUES …)`는 SQL Server 2005와 Azure Synapse의 전용 풀이 받지 않는다(제조사 문서, 서버에서 확인하지 않음).
  - 서버가 질의를 거절하면 로그(debug)에 남기고 방언의 규칙(대소문자만 같게 봄)으로 답한다. 이 확인 때문에 전송이 막히지 않는다. 취소와 끊긴 연결은 오류로 남는다.
  - 열린 트랜잭션 안에서는 묻지 않고 방언의 규칙으로 답한다. "단일 연결"에서는 메타데이터 세션이 사용자의 세션이고, `XACT_ABORT ON`이면 거절된 질의가 그 트랜잭션을 되돌린다(서버에서 확인). 이때 `ß`와 `ss`는 거절하지 못한다.

| 한 테이블에 두 이름 (서버에서 잰 것) | MySQL 8.4 | MariaDB | SQL Server (CI_AS) | SQLite | Oracle, H2, PostgreSQL |
|---|---|---|---|---|---|
| `a`, `A` | 거절 | 거절 | 거절 | 거절 | 받음 |
| `é`, `É` | 거절 | 거절 | 거절 | 받음 | 받음 |
| `é`, `e` | 받음 | 받음 | 받음 | 받음 | 받음 |
| `ß`, `ss` | 받음 | 받음 | 거절 | 받음 | 받음 |
| 전각 `ａ`, `a` | 받음 | 받음 | 거절 | 받음 | 받음 |
| `ı`, `I` | 받음 | 거절 | 받음 | 받음 | 받음 |
| `ς`, `σ` | 받음 | 거절 | 거절 | 받음 | 받음 |

- 방언의 규칙: 따옴표 없는 이름의 대소문자를 바꾸는 서버(Oracle, PostgreSQL)는 따옴표 안의 이름을 그대로 두므로 `a`와 `A`가 다르다. 그대로 두는 서버는 대소문자를 가리지 않는다고 본다. SQLite는 영문자만, ClickHouse는 아무것도 같게 보지 않는다.
- 따옴표 안의 이름도 대소문자를 가리지 않는 제품(작업 1320). **제조사 문서와 공개된 드라이버 소스로만 정했고 서버에서 실행하지 않았다.**
  - Redshift: 영문자를 소문자로 바꾼다. 드라이버는 따옴표 안의 이름을 그대로 둔다고 답하므로 방언이 따로 답한다. `enable_case_sensitive_identifier`(기본 꺼짐)를 켠 서버는 `a`와 `A`를 다 가질 수 있지만 앱은 거절한다.
  - Vertica, BigQuery, Athena: 이름의 대소문자를 가리지 않는다. 드라이버의 소스가 공개되지 않아 무엇이라고 답하는지 모르므로 방언이 답한다.
  - DuckDB, Hive, CUBRID, Spanner(GoogleSQL): 드라이버의 답으로 이미 한 이름이 된다. 고치지 않았다.
  - 다루지 않음: Snowflake는 `QUOTED_IDENTIFIERS_IGNORE_CASE`(기본 꺼짐)를 켤 때만 가리지 않는다. Databricks의 문서는 Unity Catalog 테이블의 열 이름을 가리지 않는다고 하지만 드라이버가 무엇이라고 답하는지 모른다. Doris와 Teradata는 열 이름의 규칙을 말하는 제조사 문서를 찾지 못했다.
- 남은 것
  - MySQL은 `ı`와 `I`, `ς`와 `σ`를 함께 받지만 앱은 거절한다. 잃는 것은 없고 한 열의 이름을 바꾸면 된다.
  - 포함된(contained) SQL Server 데이터베이스는 열 이름을 데이터베이스의 collation이 아닌 것으로 비교한다. 확인하지 못했다.
  - ClickHouse와 그 밖의 드라이버는 서버에서 확인하지 못했다.

## Oracle의 SDO_GEOMETRY 열 (2026-12-30, 작업 1263)

- 증상(작업 1263 전): 기하 열은 어느 DB에서 오든 Oracle에 `MDSYS.SDO_GEOMETRY` 열로 만들어지는데, 값을 넣다가 "Error creating struct"(ORA-17060)로 멈추고 빈 테이블이 남았다. H2, MySQL, MariaDB, SQLite에서 확인했다. Oracle끼리의 복사는 되었다.
- 원인: Oracle의 객체 처리기는 Oracle이 준 객체만 알았다. 다른 DB의 기하는 형식을 모르는 구조체로 묶여 `Object`라는 형식으로 보내졌다.
- 지금은 값을 묶을 때 `SDO_GEOMETRY` 객체를 만들어 보낸다(`OracleObjectValueHandler`, `OracleGeometryConverter`). 글자 열과 파일의 WKT(`SRID=4326;POINT (1 2)`)도 같다. 빈 글은 NULL이다.
- 긴 글 열(`CLOB`)의 WKT도 같다. 전송은 큰 값을 처리기가 받자마자 놓아 주는데, 객체 처리기는 감싸기만 해서 묶을 때는 비어 있었고 말없이 NULL이 저장되었다(H2 `CLOB`에서 확인). 이제 받을 때 읽는다. `SDO_GEOMETRY`가 아닌 객체 열도 같은 처리기를 쓴다.

| 값 | Oracle에 저장되는 것 (서버에서 확인) |
|---|---|
| 점 | `SDO_POINT`. M이 있으면 `SDO_ORDINATES` |
| 선, 면, 여러 점·선·면, 모음 | `SDO_ELEM_INFO`와 `SDO_ORDINATES`. 모음 안의 모음은 풀어서 넣는다 |
| 면의 고리 | 바깥은 시계 반대 방향, 안쪽은 시계 방향으로 돌려 넣는다. Oracle이 그렇게 받는다 |
| Z, M | `SDO_GTYPE`에 차원과 M의 자리를 쓴다(`3001`, `3301`, `4402`) |
| SRID | 그대로. 0은 NULL. Oracle은 저장할 때 모르는 번호(999999)도 받는다 |

- 거절하는 값: 빈 도형(`POINT EMPTY`), 곡선, 읽지 못하는 글. 묶을 때 거절하므로 "건너뛰기"를 고르면 그 행만 빠진다.
- 남은 것
  - SQL Server의 `geometry`와 `geography`는 서버의 이진 형식 그대로 와서 바꾸지 못한다. 전과 같이 멈추고, 이제 이유를 말한다. 원본 쿼리에서 `g.ToString()`으로 읽어 이미 있는 `SDO_GEOMETRY` 열에 넣으면 된다. SRID는 빠진다.
  - "값을 문장에 직접 쓰기"는 Oracle의 객체를 쓰지 못한다(ORA-00936). 앱이 만든 새 열에서는 앱이 먼저 행과 열을 말하며 거절한다(아래 "다른 DB의 기하를 옮길 새 열").
  - Z가 있는 값의 SRID가 4326이면 저장은 되지만 Oracle의 검사(`VALIDATE_GEOMETRY_WITH_CONTEXT`)가 ORA-13029를 준다. 번호를 말없이 바꾸지 않는다.
  - PostGIS가 있는 서버가 없어 PostgreSQL의 기하는 확인하지 못했다.

## MySQL과 MariaDB의 기하 열 (2026-12-30, 작업 1330, 1335, 1333, 1346)

- 증상(작업 1330 전): 다른 DB에서 온 다음 값을 기하 열이 거절했다. SRID가 앞에 없는 WKB, 큰 값(`BLOB`, `CLOB`)의 모든 내용, SQLite 기하 열의 올바른 WKT.
- 고친 곳: `MySQLGeometryValueHandler.readForeignValue`. 데이터 전송과 CSV 가져오기가 같은 처리기를 쓴다. 그리드의 기하 칸은 전부터 읽기 전용이다.
- **바이트의 형식:** MySQL의 형식은 SRID 4바이트 뒤에 WKB가 온다. 앞의 몇 바이트로 짐작하지 않고 바이트 전체의 구조(바이트 순서, 형식, 개수, 길이)를 끝까지 본다(`isWholeWKB`).

| 바이트 전체가 맞는 형식 | 읽는 방법 |
|---|---|
| MySQL의 형식 | 전과 같다. 앞의 4바이트가 SRID |
| WKB | SRID 0. 확장 WKB(PostGIS)처럼 값이 SRID를 가지면 그 값 |
| 둘 다 | MySQL의 형식(전과 같다). 무작위 기하 400,000개에서는 한 번도 나오지 않았다 |
| 어느 것도 아님 | 전과 같다. WKT의 바이트이면 읽고, 아니면 거절 |

- **SRID를 짐작하지 않는다.** 다만 열이 SRID를 정해 두었으면(`geometry SRID 4326`) SRID가 0인 값은 전부터 그 열의 SRID로 저장한다. 그 열은 다른 SRID를 받지 않는다. WKB도 WKT와 같다.
- **Z와 M:** 두 서버에는 Z와 M이 없다. 값에 Z나 M이 있으면 어디서 왔든 거절한다(작업 1335, `checkFlat`). 작업 1330까지는 글자 열, CSV, 다른 DB의 기하 열에서 온 `POINT Z (5 6 7)`이 말없이 `POINT (5 6)`으로 저장되었다.
  - 데이터 전송은 그 행을 건너뛸지 묻는다("행을 읽을 때 거절하는 값"). 그런 행이 있는 저장된 작업은 전에는 말없이 끝났지만 이제 묻고, 답할 사람이 없으면 오류로 멈춘다. 2차원만 옮기려면 원본 쿼리에서 Z와 M을 뺀다(예: `ST_Force2D(g)`).
  - 서버에서 읽은 값은 거절하지 않는다(`fetchColumnValue`).
- **SQL Server의 `geometry`와 `geography`:** 드라이버가 서버의 이진 형식을 그대로 준다. 바이트 전체의 구조로 알아보고(`isWholeSQLServerForm`) 옮길 방법과 함께 거절한다(작업 1333).
  - 전에는 "Unknown WKB type 12"라는 오류였다. 빈 기하(`POINT EMPTY` 등)는 빈 MULTIPOINT로 읽혔고, MariaDB에는 읽을 수 없는 값(`MULTIPOINT)`)으로 말없이 저장되었다.
  - 옮기는 방법: 원본 쿼리에서 `g.STAsBinary()`나 `g.ToString()`으로 읽는다. 둘 다 SRID를 주지 않는다. SRID도 옮기려면 `CONCAT('SRID=', g.STSrid, ';', g.ToString())`으로 읽는다. `STAsBinary()`는 SQL Server가 Z와 M을 빼고 준다.
  - 드라이버의 `Geometry` 클래스로 읽지 않는 까닭: 서버의 글(`AsTextZM()`)과 34개 값을 견주니 말없이 다른 기하를 주는 값이 있었다(mssql-jdbc 13.4.0). `1E+20`은 2147483647이 되고, 묶음 안의 묶음은 도형이 다른 묶음으로 옮겨 갔다.
- **빈 도형과 숫자가 아닌 좌표:** 두 서버에는 빈 도형이 `GEOMETRYCOLLECTION EMPTY`(다른 묶음 안의 것도)뿐이다. 그 밖의 빈 도형, 그것이 든 묶음, NaN이나 무한대 좌표는 거절한다(작업 1346, `checkReadable`). 전에는 `POINT EMPTY`가 말없이 아래처럼 저장되었다.

| 전에 보낸 바이트 | MySQL 8.4 | MariaDB 11.8 |
|---|---|---|
| 빈 점, 빈 점이 든 묶음 | 저장하고 읽지 못함("Invalid GIS data") | `POINT(0 0)` |
| 그 밖의 빈 도형, 그것이 든 묶음 | 서버가 거절 | 깨진 값(`POLYGON)`, `MULTIPOINT)`, `NULL`) |
| NaN이나 무한대 좌표 | 저장하고 읽지 못함(`NULL`) | 그 좌표가 0 |
| `GEOMETRYCOLLECTION EMPTY`, 묶음 안의 것 | 그대로 | 그대로 |

  - 이미 저장된 값은 그대로 보이고, 그 행을 복제해도 거절하지 않는다. 다른 테이블로 옮기면(같은 서버라도) 거절한다.
  - SQL 글(값을 문장에 쓰는 방식, SQL로 복사): 서버가 WKT에서 읽지 못하는 값은 서버의 바이트(`0x…`)로 쓴다. MariaDB는 빈 묶음이 든 묶음의 WKT를 `NULL`로 바꾼다. MySQL에서도 같은 글을 쓴다.
- 남은 것: 16진수 글(`0101…`, `0x0101…`)과 빈 글은 전송과 CSV가 똑같이 거절한다. DuckDB, Exasol, H2GIS, Mimer의 기하 처리기도 큰 값과 글만 가진 기하를 거절한다(코드에서 확인, 서버가 없어 고치지 않았다).

## 글자 열에 넣는 기하 (2026-12-30, 작업 1355)

기하를 글자 열로 옮기면 26.6.0까지 `POINT (1 2)`만 남았다. 어느 좌표계의 값인지 알 수 없었고, 그 글을 기하 열로 되돌리면 SRID가 0이나 대상 열의 기본값이 되었다.
이제 값의 SRID가 0이 아니면 글 앞에 적는다: `SRID=4326;POINT (1 2)`. SRID가 0이면 글은 전과 같다. SRID는 행마다 값의 것이다.

| 원본 | 글자 열에 들어가는 글 |
|---|---|
| MySQL·MariaDB의 기하, SQLite의 GeoPackage 값 | `SRID=4326;POINT (1 2)` |
| PostGIS | 같다(코드에서 확인. 시험 서버에 PostGIS가 없다) |
| H2 | 전부터 SRID, Z, M이 있다("드라이버 객체의 글") |
| SQLite의 글(WKT) | 담긴 글 그대로. SRID를 짐작하지 않는다 |
| Oracle `SDO_GEOMETRY` | 전과 같은 `[2001, 4326, [1, 2, null], null, null]`. 둘째 값이 SRID다 |
| SQL Server `geometry`, `geography` | 전처럼 거절한다("글자 열에 넣는 이진 값") |

- **고친 곳:** `DatabaseTransferConsumer.getDriverObjectText`. Agent의 `copyTable`도 이 메서드를 쓰므로 같은 글이다. `DBGeometry`를 알아야 해서 `data.transfer`가 `data.gis`에 의존한다.
- **형식을 이렇게 정한 까닭:** 앱의 기하 처리기가 모두 읽고, PostGIS, H2, Oracle은 서버도 읽는다.
- **되돌리기:** 데이터 전송은 이 글을 MySQL, MariaDB, SQL Server(`geometry`, `geography`), Oracle, H2, GeoPackage의 기하 열에 SRID와 함께 넣는다. SRID가 없는 글은 전과 같다.
  `copyTable`도 같다(`CopiedObjects`). MySQL과 MariaDB는 글을 기하로 받지 않고 SQL Server는 `SRID=`를 읽지 못해, 앱이 읽어서 보낸다.
- **서버의 함수:** MySQL과 SQL Server의 WKT 함수는 `SRID=4326;`이 있는 글을 거절하고, MariaDB는 알리지 않고 NULL을 준다. 앞부분을 떼고 준다. MariaDB: `ST_GeomFromText(SUBSTRING_INDEX(t, ';', -1), 4326)`.
  MySQL 8은 셋째 인수도 준다: `'axis-order=long-lat'`. 앱의 글은 경도가 먼저다. Oracle(23.26에서 확인)의 `SDO_UTIL.FROM_WKTGEOMETRY`와 `SDO_GEOMETRY`는 SRID까지 읽는다.
- **길이:** 글이 10자쯤 길어져 꼭 맞던 `VARCHAR` 열에 들어가지 않을 수 있다. 자르지 않고 행과 열을 말하며 거절한다(`refuseTooLongGeometry`). SQLite는 선언한 길이를 지키지 않으므로 모두 저장한다.
- **저장된 작업:** 이런 값을 글자 열로 옮기는 작업은 이제 다른 글을 쓴다. 26.6.0까지 쓴 행은 바뀌지 않아 한 테이블에 두 가지 글이 있을 수 있다.
- 그대로인 것
  - 파일과 결과 표: MySQL, MariaDB, SQLite의 글에는 SRID가 없다. SQL 내보내기는 전부터 SRID를 쓴다.
  - 값이 글(WKT)인 SQLite의 기하 열로 옮긴 값은 그 열의 다른 값처럼 SRID가 없는 글이다("기하 값").
- 확인: MySQL 8.4와 MariaDB 11.8의 점(SRID 0, 3857, 4269, 4326), 다각형, 빈 묶음, NULL과 SQLite의 GeoPackage 값, WKT를 PostgreSQL, SQL Server, Oracle, MariaDB, SQLite의 글자 열로. 전송과 `copyTable`의 결과가 같다.

## 다른 DB의 기하를 옮길 새 열 (2027-01-02, 작업 1355)

- 증상(26.6.0까지): MySQL과 MariaDB의 기하를 새 테이블로 옮기면 대상이 만든 열에 값이 들어가지 않거나 글로만 남았다. 형식을 원본 형식의 이름으로 골랐기 때문이다: 이름이 같은 다른 형식(PostgreSQL `point`),
  이름을 모를 때의 기본값(`varchar(100)`, H2 `INTERVAL`), 이진 형식(`bytea`, `varbinary(max)`).
- 지금은 원본 열의 값이 앱이 읽는 기하이면(`GISGeometryLimits.isGeometryColumn`) 대상의 방언이 기하 형식을 고른다. 이름은 보지 않는다.

| 원본 → 새 열 | 26.6.0까지 | 지금 |
|---|---|---|
| MySQL·MariaDB `geometry` → SQL Server, PostgreSQL | `varbinary(max)`, `bytea`. 거절 | SQL Server `geometry`, PostgreSQL 아래 |
| MySQL·MariaDB `point`, `polygon` → PostgreSQL | `point`, `polygon`. 거절 | 아래 |
| 그 밖의 도형 형식, H2 `geometry` → PostgreSQL | `varchar`. 글 | 아래 |
| MySQL·MariaDB의 도형 형식, H2와 SQLite의 기하 → SQL Server | `varchar(100)`, `nvarchar(max)`. 글. 100자가 넘으면 거절 | `geometry` |
| MySQL·MariaDB의 도형 형식 → Oracle | `VARCHAR2(100)`. 글. 100자가 넘으면 거절 | `SDO_GEOMETRY`. `geometry`는 전부터 |
| MySQL·MariaDB의 도형 형식 → H2 | `INTERVAL`. 거절 | `GEOMETRY` |
| MariaDB `geometry` → H2 | `BINARY VARYING`. 글의 바이트만 있고 SRID가 없었다 | `GEOMETRY` |

- **PostgreSQL:** PostGIS가 있으면 `geometry`, 없으면 `text`다. `text`에는 `SRID=4326;POINT (1 2)`가 들어간다("글자 열에 넣는 기하").
- **Oracle:** 서버에 `SDO_GEOMETRY`가 없으면 `CLOB`이다.
- **SQL Server:** PostGIS `geography`도 `geometry`가 된다. SQL Server의 `geography`는 다각형의 점이 도는 방향으로 안과 밖을 정하므로 옮긴 다각형이 지구의 나머지가 될 수 있다.
- **SRID와 좌표:** SRID는 값의 것이 그대로 들어가고 좌표의 순서는 바뀌지 않는다. 경도가 x다. Oracle은 모르는 SRID(12345, 1000000)도 저장한다.
- **달라지지 않는 것:** 있는 테이블, 매핑에서 고른 형식, 저장된 작업에 적힌 형식. SQL Server와 Oracle의 기하를 다른 DB로 옮기는 것, PostgreSQL의 `point`와 `polygon`.
- **저장된 작업:** 열의 형식을 적지 않은 작업이 테이블을 새로 만들거나 다시 만들면 이제 기하 열을 만든다. 글자 열을 원하면 매핑에서 열의 형식을 글자 형식으로 고른다.

기하 형식은 글자 열과 달리 모든 기하를 담지 못한다. 앱이 형식을 고른 열이면 담지 못하는 값을 행과 열, 피할 방법을 말하며 거절한다(`DatabaseTransferConsumer.refuseGeometry`):
`Row 2, column V (MDSYS.SDO_GEOMETRY): this type can't hold the geometry POINT EMPTY (Oracle has no empty shape). Choose a text type for the column in the mapping.`
다른 거절처럼 건너뛸 수 있다. 기하가 아닌 바이트(SQLite)는 글자 열도 담지 못하므로 이진 형식을 권한다. 무엇을 담지 못하는지는 대상의 처리기가 안다(`GISGeometryLimits.getRefusedPart`).

| 대상 | 담지 못하는 값 |
|---|---|
| Oracle | 빈 도형(모음 안의 것도), 절댓값이 1e126 이상인 좌표, 곡선과 읽지 못하는 글, "값을 문장에 직접 쓰기"로 쓰는 모든 기하 |
| SQL Server | Z 없이 M만 있는 값, 0~999999가 아닌 SRID, NaN과 무한대 좌표, 읽지 못하는 글 |
| MySQL, MariaDB(H2의 기하) | Z나 M이 있는 값, 빈 도형, NaN과 무한대 좌표. 전부터 거절했고 이제 행과 피할 방법을 말한다 |

- **SQL Server의 긴 좌표:** 서버는 수 하나를 30자까지만 읽는다. 지수 없이 쓴 `0.00000000000000012246467991473532`나 1e300이 거절되었다. 30자가 넘는 수는 지수로 쓴다(`1.2246467991473532E-16`). 있는 기하 열에도 이제 들어간다.
- **빈 글:** SQLite의 기하 열에 있는 빈 글은 SQL Server와 Oracle의 기하 열에서 NULL이 된다. CSV의 빈 글과 같다.
- **SQLite → MySQL, MariaDB, H2:** 전처럼 긴 글자 열이다. SQLite의 기하 열은 아무 글이나 담고, MySQL은 Z, M, 빈 도형, 모르는 SRID, 범위 밖의 위도와 경도까지 거절한다. 마지막 둘은 서버만 알아 행과 피할 방법을 말할 수 없다.
- Schema Compare가 만드는 테이블도 같은 방언의 매핑을 쓴다. Agent의 `copyTable`도 같다([ai-agent.md](ai-agent.md) "copyTable이 만드는 기하 열").
- 확인: MySQL 8.4, MariaDB 11.8, H2 2.2, SQLite(WKT와 GeoPackage)에서 SQL Server 2022, Oracle 23.26, PostgreSQL(PostGIS 없음), SQLite, MySQL, MariaDB, H2의 새 테이블로. 일곱 도형 형식, NULL, SRID 0, 3857, 4326, 5179, 12345, 1000000, Z, M, ZM,
  빈 도형, 200개 점의 선, 아주 크고 작은 좌표. 저장된 값의 SRID와 좌표를 서버에서 읽었다. 거절되는 값은 형식을 글자로 고른 매핑으로 다시 옮겼다. 묶음, 여러 행 INSERT, 값을 문장에 직접 쓰기, 쿼리 원본, 다시 만들기.
- 확인하지 못한 것: PostGIS(시험 서버에 확장이 없다)로 가는 것과 거기서 오는 것, Oracle Spatial이 없는 Oracle, Sybase, TiDB.

## MariaDB의 VECTOR 열 (2026-12-30, 작업 1333)

- 증상(작업 1333 전): `VECTOR` 열로 옮기면 "binding not supported"로 실패했다. 같은 서버의 `VECTOR` 열에서 온 값도 그랬고, 값을 문장에 쓰는 방식만 되었다.
- 원인: 이 형식의 대상 열에 값 처리기가 없었다. `plugin.xml`의 형식 목록과 `MySQLValueHandlerProvider`에 넣어 `JDBCContentValueHandler`를 준다. 드라이버가 숫자들의 바이트(하나에 4바이트)를 주고, 서버도 그것만 받는다.
- 글(`[1,2.5,-3]`)과 길이가 다른 바이트는 서버가 거절한다("Incorrect vector value"). 글자 수가 바이트 길이와 같은 글도 숫자로 읽지 않는다. 글을 넣으려면 `VEC_FromText`를 쓴다.
- MySQL 9의 `VECTOR`는 서버가 없어 확인하지 못했다.

## 행을 읽을 때 거절하는 값 (2026-12-30, 작업 1264)

- 증상(작업 1264 전): SRID가 앞에 없는 WKB 바이트를 MySQL이나 MariaDB의 기하 열로 옮기면 "Unknown WKB type 0"으로 옮기기가 끝났다. 건너뛸지 묻지 않았고 "모두 건너뛰기"를 골라 두었어도 같았다.
- 원인: 건너뛰기는 넣기(`insertBatch`)의 오류에만 묻는다. 값을 읽고 대상의 값으로 바꾸는 일은 그 전에 `writeRow`가 하고, 거기서 난 오류는 옮기기 전체를 끝냈다. 기하만의 일이 아니었다.
- 지금은 그런 값을 `RefusedValue`로 바꿔 넣을 때 거절한다(`DatabaseTransferConsumer.refuseValue`). 다른 거절과 같이 중지, 다시 시도, 건너뛰기를 묻고, 건너뛰면 그 행만 빠진다.

| 값 | 확인한 예 |
|---|---|
| 대상의 처리기가 받지 않는 값 | 기하가 아닌 바이트, 참·거짓 열의 `abc` |
| 원본에서 읽지 못한 값 | H2 `JAVA_OBJECT`의 깨진 바이트 |
| 숫자, 참·거짓, 날짜 열로 가는 긴 글 | `INT` 열로 가는 3,000자 `CLOB` |
| 한 비트나 참·거짓 열로 가는 여러 비트 | `BIT(1)` 열로 가는 `B'10'` |
| 행의 값 때문에 계산하지 못한 식 | `100 / G`에서 G가 0 |

- 그대로 멈추는 것: 읽지 못하는 식(`100 / (`)과 원본에 없는 이름(어느 행도 쓸 수 없다), 끊긴 연결과 취소, 대량 로드(모두 넣거나 하나도 넣지 않는다). 미리 보기도 전처럼 오류를 낸다.
- 거절한 값을 쓰는 식도 거절한다. 전에는 오류 표시용 글(`[BLOB]` 등)이 식의 값이 될 수 있었다. 상수와 NULL 변환은 값을 쓰지 않으므로 그 행도 들어간다.
- 남은 것
  - SRID가 앞에 없는 WKB, `BLOB` 열의 바이트, SQLite의 WKT는 작업 1330부터 저장된다("MySQL과 MariaDB의 기하 열").
  - 서버가 거절한 값은 전처럼 일괄 넣기의 묶음이 통째로 빠진다. 일부만 건너뛰려면 일괄 삽입을 끈다.

## 식이 읽는 원본 행 (2027-01-02, 작업 1456)

- 증상(26.6.0까지): 열 값을 식으로 정하면 식이 다른 열의 값을 읽을 수 있었다. 작업은 "성공"으로 끝났다.
- 원인: 식에 준 행은 대상에 넣을 값이었다. 대상 열의 순서이고 건너뛴 열이 없으며 앞의 변환이 이미 바꾼 값인데, 이름은 원본의 순서로 찾았다.
- 지금은 `DatabaseTransferConsumer.writeRow`가 원본 행(`sourceRow`)을 따로 모아 식에 준다. 복사하지 않는 열(건너뛴 열, 값을 옮기지 않는 자동 생성 열)은 식이 있을 때만 읽는다(`IDataTransferAttributeTransformer.isRowRead`). 가상 열의 식도 같은 행을 읽는다.

| 원본 `id 1, a 'x', price 1.50, b 10, qty 5` | 전 | 지금 |
|---|---|---|
| `a`를 건너뛰고 `b = price * 2` | 20.00(`b`의 값) | 3.00 |
| `price`를 건너뛰고 `b = price * 2` | 20.00 | 3.00 |
| `id`를 건너뛰고 `a = a + '-' + id` | `1.50-x` | `x-1` |
| `price = price * 2`, `b = price + 1` | 4.00 | 2.50 |
| `id`를 옮기지 않고 `b = id * 10` | 15.00(`price`의 값) | 10.00 |
| MySQL에서 `SELECT price AS b, b AS price`, `price = b * 2` | 20.00 | 3.00 |
| `b = nope ?: 7`(없는 열) | 7 | 멈추고 오류 |

- **이름:** 매핑 화면이 보이는 이름이고 대소문자를 가린다. 가상 열의 식과 같은 규칙이다. 별명을 붙인 쿼리의 열은 같은 이름이 없을 때만 테이블의 열 이름으로도 찾는다(MySQL과 MariaDB가 알려 준다).
- **틀린 이름:** 원본에 없는 이름과 둘 이상인 이름은 첫 행에서 멈추고 오류를 낸다(`DataTransferTransformerExpression.checkNames`). 오류는 원본의 열 이름을 모두 보인다. 전에는 없는 이름이 행마다 건너뛸지 묻는 오류였고, JEXL이 봐주는 자리에서는
  값이 없는 것으로 계산되었다.
- **값:** 대상의 형식으로 바꾸기 전의 값이다. 다만 원본의 드라이버나 서버만 읽는 값은 전과 같이 읽은 것을 준다: 수 열로 가는 `money`와 비트 형식은 수, 글인 LOB은 그 글.
- **파일:** 파일에는 글만 있고 JEXL은 글 `1`과 `2`를 더해 `12`로 만든다. 그래서 복사하는 열은 대상 열이 받는 값을, 복사하지 않는 열은 가져오기가 수 열로 알아낸 열이면 수를 준다.
- **결과:** 식이 원본의 값을 그대로 내면(`flag ? doc : null`) 복사하는 열의 값처럼 대상의 값으로 바꿔 넣는다(`getCopiedValue`). 세션의 시간대로 읽어야 하는 시각(MySQL과 MariaDB의 `TIMESTAMP`)은 그 시각을 낸 열의 것으로 읽는다.
- 복사하지 않는 열을 읽다가 난 오류는 그 열을 쓰는 식만 거절한다.
- NULL로 계산하는 식은 전과 같이 그 행을 거절한다.

## 읽지 못한 큰 값 (2026-12-29, 작업 1020)

- 증상(26.5.1까지): 옮기는 동안 큰 값(LOB)을 읽지 못하면 다른 값이 저장되었고 작업은 "성공"으로 끝났다. 큰 값은 임시 파일을 거치므로, 파일이 지워지거나 디스크를 읽지 못하면 일어난다. 값을 글로 쓰는 문장에서는 메모리가 모자라도 같다.
- 원인: `ContentUtils.getContentStringValue`와 `getContentBinaryValue`가 읽기 오류를 로그에만 쓰고 화면의 글(`[CLOB]`)이나 `null`을 주었다. `SQLUtils.convertStreamToSQL`은 모든 오류를 `NULL`로 바꾸었다. DBeaver에서 온 코드다.
- 고친 것: 두 함수는 `DBCException`을, `convertStreamToSQL`은 `DBRuntimeException`을 낸다. 읽는 도중 취소해도 앞부분만 주지 않고 오류를 낸다. 화면에 보이는 글은 전과 같다.

| 임시 파일을 지우며 확인한 것 | 전 | 지금 |
|---|---|---|
| Oracle `CLOB` → PostgreSQL, MySQL, SQL Server, SQLite의 글자 열 | 모든 행이 `[CLOB]` | 멈추고 오류. 저장된 행 없음 |
| Oracle → Oracle, 값을 글로 쓰는 INSERT | `CLOB`은 `[CLOB]`, `BLOB`은 NULL | 멈추고 열 이름과 함께 오류. 저장된 행 없음 |
| 테이블을 SQL로 내보내기 | `TO_CLOB('[CLOB]')` | 멈추고 오류 |
| CSV와 JSON으로 내보내기, Oracle → Oracle(매개 변수로) | 멈추고 오류 | 전과 같음 |
| 결과의 SQL 생성(INSERT, UPDATE) | `NULL`이나 `[CLOB]` | 문장 대신 오류 |
| 결과를 SQL INSERT·SQL IN으로 복사 | 읽지 않았다는 주석 | 전과 같음 |

- **저장한 뒤의 확인:** 행 수만으로 알 수 없는 저장(트리거가 있는 테이블, 뷰)은 행을 다시 읽어 비교한다(`SavedRowCheck`). 읽지 못한 두 값은 전에는 같은 글(`[CLOB]`)이라 저장된 것으로 보였다. 이제 "저장했는지 알 수 없는
  행"으로 알리고 변경 내용을 표에 남긴다.
- **변환을 부르는 곳:** 넣기와 변경 스크립트(`ExecuteBatchImpl.makeLiteral`), 필터 조건(`StandardSQLDialectQueryGenerator`), SQL 생성(`SQLGeneratorResultSet`)은 `DBException`으로 바꿔 알린다. 다른 형식으로 복사는 오류를 보이고
  클립보드를 그대로 둔다. 자동 완성은 그 값만 제안하지 않는다.
- 되돌리기 스크립트는 이 변환을 쓰지 않는다. 서버가 만든 글을 읽고, 읽지 못하면 전부터 거절한다.
- 멈추기 전에 커밋한 묶음의 행은 다른 오류로 멈춘 때와 같이 대상에 남는다.

## 글자 열에 넣는 이진 값 (2026-12-29, 작업 1013)

- 증상(26.5.1까지): 이진 열(`BLOB`, `bytea`, `varbinary`, `RAW`)을 글자 열로 옮기면 UTF-8이 아닌 바이트가 대체 문자(U+FFFD)로 저장되었다. 작업은 "성공"으로 끝났고 원래 바이트는 대상에 없었다.
- 원인: 값 처리기가 이진 값을 UTF-8 글로 읽는다. 자바의 읽기는 글이 아닌 바이트를 오류 없이 U+FFFD로 바꾼다.
- 규칙: 이진 값이 UTF-8 글이면 그 글을 저장하고, 아니면 그 행을 거절한다. 오류는 행 번호, 열, 대상 형식을 말하고 매핑에서 이진 형식을 고르라고 한다. 행을 건너뛰는 선택은 다른 거절된 행과 같다.
- 구조: `DatabaseTransferConsumer.writeRow`가 처리기가 만든 글을 본다(`isDamagedText`). U+FFFD가 없으면 끝이고, 있으면 원본 바이트를 엄격한 UTF-8로 읽어 비교한다. 바이트에 원래 U+FFFD(`EFBFBD`)가 있는 글은 그대로 저장된다.
  큰 값의 임시 파일을 읽는 쪽은 그런 바이트를 스스로 오류로 알리고, 같은 문구로 바꿔 보인다.

| 원본 값(SQLite, MySQL, PostgreSQL, SQL Server의 이진 열, Oracle `BLOB`) | 전 | 지금 |
|---|---|---|
| `616263`, `EAB080`, `EFBFBD41`, 빈 값 → MariaDB, PostgreSQL, SQL Server, Oracle의 글자 열 | 그 글 | 전과 같음 |
| `FFFE` → 같은 열 | U+FFFD 두 글자 | 거절 |
| 모든 바이트 → SQLite `TEXT` 열 | 바이트 그대로 | 전과 같음 |

- **같은 연결 안의 Oracle `BLOB` → `CLOB`:** 앱은 바이트를 그대로 보냈고 서버가 U+FFFD로 바꾸었다. 이제 다른 연결로 옮길 때처럼 앱이 글로 바꿔 넣으므로 같은 규칙을 따른다(`getBytesText`). H2와 SQL Server
  `varbinary(max)`의 같은 연결 복사도 이 길로 간다.
- **형식 없는 SQLite 열의 바이트 (2026-12-30, 작업 1360):** 이 값은 바이트 배열로 온다. Oracle `CLOB` 열에는 `61 62 63`이 글 `616263`으로 들어갔다. 서버가 바이트를 16진수로 바꾸었다. 이제 다른 이진 값처럼 글이면 글로, 아니면 거절한다.
- **바이트가 글일 수 없는 형식 (2026-12-30, 작업 1328):** SQL Server `hierarchyid`, `rowversion`, `geometry`, `geography`와 MariaDB `VECTOR`의 바이트는 서버만 아는 모양이다. 우연히 UTF-8로
  읽히면 위의 규칙을 지나 틀린 글이 저장되었다. 이제 글자 열로 가는 이 형식의 값을 언제나 거절하고 형식의 이름을 말한다(`getBinaryForm`).

  | 원본 값 → 글자 열 | 26.5.1까지 | 지금 |
  |---|---|---|
  | `hierarchyid` `/1/2/`, `/1/`, `/` | `[@`, `X`, 빈 글 | 거절 |
  | `geometry` `POINT(0 0)`, SRID 0 | 제어 문자 22개 | 거절 |
  | `rowversion` `0x0000000000247F1E` | 제어 문자가 든 글 | 거절 |
  | MariaDB `VECTOR` `[0,2]` | 제어 문자 7개와 `@` | 거절 |

  - 글로 옮기려면 원본 쿼리에서 바꾼다: `h.ToString()`, `g.ToString()`, `CONVERT(varchar(18), CAST(r AS binary(8)), 1)`, `VEC_ToText(v)`.
  - 이진 열과 같은 형식의 열로 가는 값, SQLite 대상(바이트 그대로)은 전과 같다. `binary`, `varbinary`, `image`, `BLOB`에는 글의 바이트가 들 수 있어 위의 규칙 그대로다.
  - 한계: MariaDB의 드라이버는 결과에서 `VECTOR`를 다른 이름으로 알린다. 테이블이 아니라 쿼리가 원본이면 앱이 이 형식을 알지 못해 위의 규칙만 쓴다.
- **다른 인코딩의 글:** `BLOB`에 든 EUC-KR이나 UTF-16 글도 거절한다. 바이트만으로는 어느 인코딩인지 알 수 없다. 원본 쿼리에서 글로 바꾸거나(MySQL `CONVERT(열 USING euckr)`, PostgreSQL `convert_from(열, 'EUC_KR')`) 이진 열로 옮긴다.
- **저장된 전송 작업:** 지금까지 끝까지 가던 작업이 이런 값에서 멈출 수 있다. 그 전에 저장한 값은 이미 바뀌어 있으므로 다시 옮겨야 한다.
- 원본 연결의 `content.hex.encoding`(Options > Binary and LOB)을 바꾸면 다른 연결의 `BLOB`은 그 인코딩의 글로 읽는다. 이 설정으로 옮기는 것은 앱에서 확인하지 않았다.
- SQL Server `sql_variant`에 든 이진 값도 다른 제품의 새 테이블에서 글자 열이 되므로 같은 규칙을 따른다. `sql_variant` 열로 옮기면 이진 값 그대로다(아래 "sql_variant의 값").

## SQL Server varchar 열의 글자 (2026-12-29, 작업 1242)

- 증상(26.5.1까지): 열의 코드 페이지에 없는 글자가 말없이 바뀌어 저장되었다. 기본 정렬 규칙(`SQL_Latin1_General_CP1_CI_AS`)의 `varchar`에서 `가`는 `?`가, `Korean_Wansung_CI_AS`의
  `varchar`에서 `é`는 `e`가 되었다. 작업은 "성공"으로 끝났다.
- 원인: 앱은 글을 유니코드로 보내고, `varchar`, `char`, `text` 열에 넣을 때 서버가 코드 페이지로 바꾼다. 서버는 없는 글자를 오류 없이 `?`나 비슷한 글자로 바꾼다.
- 규칙: 바뀔 글자가 든 행을 거절한다. 오류는 열, 형식, 정렬 규칙, 글자, 값(100자까지)을 말한다. `nvarchar`, `nchar`, `ntext`와 UTF-8 정렬 규칙의 열은 모든 글자를 받는다. 이런 글자를
  넣으려면 매핑에서 `nvarchar`를 고르거나 열의 형식이나 정렬 규칙을 바꾼다.
- 구조: `SQLServerTableColumn.getSessionGuard`가 저장할 값을 `SQLServerCodePage`로 본다. 데이터 옮기기와 그리드의 저장이 함께 쓰는 길이다.
  - **서버에 묻는다.** Java의 문자 집합으로 판단하면 틀린다. Java가 받는 글자 가운데 932의 12자와 936의 1자(U+2641)를 서버는 바꾸고, 서버가 지키는 글자를 Java가 거절하는 코드 페이지도 있다.
  - U+0080부터의 16비트 글자 전부와 이모지 하나를 한 번에 보내 그 정렬 규칙의 `varchar(max)`로 바꾼 답을 받는다. 연결과 정렬 규칙마다 한 번, ASCII가 아닌 글자를 처음 쓸 때 묻는다.
    답은 Java에서 견준다. 서버의 비교에서는 `é`와 `e`가 같을 수 있다.
  - 메타데이터 세션에서 묻는다. "단일 연결"이 아니면 사용자의 트랜잭션 밖이다. 답을 얻지 못하면 전처럼 저장하고 다시 묻지 않는다.
- 비용: 한글 10,000행(행마다 70자 남짓)을 `Korean_Wansung_CI_AS` 열에 넣는 복사가 전에 3초, 지금 2초였다(시계는 초 단위, 한 번씩).
- 막지 않는 것
  - 사용자가 쓴 SQL과 스크립트, SQL 내보내기 파일의 실행, 프로시저의 인자.
  - 일반 모델로 연결한 SQL Server(열의 정렬 규칙을 모른다).
  - 드라이버 속성 `sendStringParametersAsUnicode=false`. 드라이버가 먼저 데이터베이스의 코드 페이지로 바꾼다. 열이 그보다 많은 글자를 받아도 데이터베이스의 코드 페이지에 없으면 `?`가 된다.
- Oracle의 `VARCHAR2`도 데이터베이스 문자 집합에 없는 글자를 바꿀 수 있다. 시험 서버가 AL32UTF8뿐이라 재지 못했고, 고치지 않았다.

## 원본에만 있는 형식 (2026-12-28, 작업 903)

- 증상: 다른 종류 DB로 새 테이블을 만들어 옮기면, 대상에 없는 형식의 값이 알리지 않고 바뀌었다. 형식이 이름이나 데이터 종류로 골라져 원본의 모든 값을 담지 못했다.
- 고침: 형식마다 원본의 모든 값을 담는 형식을 대상 방언의 `convertExternalDataType`이 정한다. 그런 형식이 없으면 글로 둔다. 글의 길이는 원본 형식의 것이고, 알 수 없으면
  대상의 가장 긴 글 형식이다(`DBStructUtils.getForeignTextLength`, `getMoneyModifiers`). 같은 종류 DB 사이와 MySQL·MariaDB 사이는 그대로다.

| 원본 | 전에 일어난 일 | 새 열 |
|---|---|---|
| Oracle `RAW(n)`, H2 `BINARY VARYING(n)` | MySQL·MariaDB `BINARY(n)`이 뒤를 0으로 채움 | `VARBINARY(n)` |
| Oracle `ROWID`, `UROWID` | PostgreSQL `oid`, MySQL `BINARY`, SQL Server `uniqueidentifier`가 되어 거절되거나 NULL | 글 18자, `UROWID`는 긴 글. SQLite는 전부터 `TEXT` |
| PostgreSQL `bit(n)`, `varbit` | 실수가 되어 앞의 0과 53비트를 넘는 자리를 잃음 | 글 n자, 길이가 없으면 긴 글 |
| PostgreSQL `timetz`, H2 `TIME WITH TIME ZONE` | 1970-01-01의 날짜시각이 되어 시간대를 잃음 | 글 24자(`23:59:59.999999+15:59:59`). H2의 자릿수는 아래 "남은 것" |
| 배열, 행 형식, `tsvector`, `tsquery`, Oracle 객체 형식 | SQL Server `varchar(100)`에서 `가`가 `?`. 다른 곳은 100자가 넘으면 거절 | 긴 글 |
| SQL Server `money`, `smallmoney` | MySQL·MariaDB `FLOAT`가 여섯 자리로 반올림. PostgreSQL `money`는 소수 둘째 자리까지 | 십진수 `(19,4)`, `(10,4)` |
| PostgreSQL `money` | `BIGINT`나 `DECIMAL`이 되어 거절. SQL Server `money`는 큰 값을 거절 | 십진수 `(23,4)`: 소수 자리가 서버의 `lc_monetary`에 달려 있어 앞 19자리, 뒤 4자리 |
| `TIME` | MySQL·MariaDB와 H2의 `TIME`은 초로 반올림(`23:59:59.999999`가 `24:00:00`) | `TIME(6)` |
| XML | MySQL·MariaDB `LONGBLOB`에서 끝이 잘림. Oracle XMLTYPE은 SQL Server `varbinary(2000)`에서 읽을 수 없는 글. H2 `BLOB` | `LONGTEXT`, SQL Server `xml`, H2 `CLOB` |
| MySQL·MariaDB `ENUM`, `SET` | SQL Server `nchar`, Oracle `CHAR`, H2 `CHARACTER`가 뒤에 빈칸을 붙임 | 가변 길이 글. 길이는 가장 긴 값 |
| MySQL·MariaDB `BIGINT UNSIGNED` | PostgreSQL `int4`. 21억이 넘으면 거절 | `bigint` |
| Oracle `DATE` | H2 `DATE`가 시각을 잃음 | `TIMESTAMP` |
| 시간대가 있는 날짜시각 | H2 `TIMESTAMP`가 시간대를 잃음 | `TIMESTAMP WITH TIME ZONE` |
| H2 `CLOB`, PostgreSQL `json`·`jsonb`, Oracle `NCLOB`·`JSON` | PostgreSQL `bytea`, Oracle `BLOB`, H2 `BLOB`인 이진 열 | 긴 글. JSON 열이 있는 대상은 전과 같이 JSON |

- 긴 글은 MySQL·MariaDB `LONGTEXT`, SQL Server `nvarchar(MAX)`(비트는 `varchar(MAX)`), PostgreSQL `text`, Oracle과 H2 `CLOB`이다.
- PostgreSQL에서 `BIGINT UNSIGNED`를 `numeric(20)`으로 하지 않은 까닭: 자동 증가 열은 `smallint`, `integer`, `bigint`여야 하고, `numeric` 열은 `bigint` 키를 가리키는 외래 키가 될 수
  없다. 9223372036854775807이 넘는 값은 서버가 거절하므로 말없이 바뀌지 않는다. 그런 값이 있으면 매핑에서 `numeric(20)`을 고른다.
- PostgreSQL `money`의 값은 수로 읽는다(아래 "PostgreSQL의 money"). SQLite는 글로 받는다.
- H2의 `CLOB`에는 원본 열에 길이가 있으면 `(1073741823)`을 쓴다. 길이가 없는 형식에는 새 테이블의 문장이 원본 열의 길이를 붙이는데, Oracle `JSON`은 8200, 객체 형식은 1이라 값이
  거절된다. H2의 `TIME`은 이제 소수 자릿수를 보인다. 전에는 `TIME(6)` 열이 `TIME`으로 보이고 새 테이블에도 그렇게 쓰였다.
- 문자 집합은 다른 글과 같다(위 "새 열의 문자 집합과 정렬 규칙"): `latin1` 데이터베이스에 만드는 `LONGTEXT`는 `가`를 거절한다. 전에 `LONGBLOB`이던 XML도 이제 그렇다.
- **달라지는 점**: 배열·행 형식·`tsvector`·`UROWID`·길이 없는 비트열이 키인 테이블은 이제 MySQL·MariaDB, SQL Server, Oracle, H2에서 키가 만들어지지 않는다. 긴 글 형식은 그 서버들에서 키가 될 수 없다. 전에는
  100자까지 담는 열이 키가 되고 더 긴 값이 거절되었다. 매핑에서 길이가 있는 형식(예: `VARCHAR(200)`)을 고르면 된다. PostgreSQL과 SQLite는 긴 글도 키가 된다.
  서버의 오류와 실행한 문장이 나오고 행은 하나도 들어가지 않는다. 키 앞에 만든 빈 테이블은 남는다. 스키마 비교는 그런 키를 만들지 않고 주석을 쓴다.
- JSON은 대상에 JSON 열이 있으면 전과 같이 JSON이다. 그 서버가 값을 바꿀 수 있다. 큰 수나 되풀이된 키가 있으면 매핑에서 `LONGTEXT`나 `CLOB`을 고른다.
  - MySQL 8.4: 17자리가 넘는 수는 배정밀도로 줄고(`12345678901234567890.123456789` → `1.2345678901234567e19`), 되풀이된 키는 마지막 것만 남는다. `1e400`과 100단계가
    넘는 깊이는 거절한다.
  - Oracle: 50자리 수는 39자리쯤으로 줄고 `1e400`은 글 `"Inf"`가 된다. 되풀이된 키는 거절한다.
- 저장한 전송 작업은 사용자가 매핑에서 고른 형식만 저장한다. 고르지 않은 열은 실행할 때 정하므로 새 형식이 된다. Agent의 `copyTable`이 만드는 테이블은 자기 표(`TransferTools.targetType`)를 써서 그대로다(작업 904).
- 스키마 비교도 같은 형식을 쓴다. 전에 만든 테이블은 형식이 다르다고 나온다. 그 열의 값은 이미 바뀌어 있으므로, 형식만 고치는 스크립트로는 돌아오지 않는다. 다시 옮긴다.
  - 저장된 값을 서버가 말없이 바꿀 열은 스크립트가 바꾸지 않고 주석으로 알린다([schema-compare.md](schema-compare.md) "저장된 값이 바뀌는 열"). Oracle은 값이 있는 열을 거절하고
    (ORA-01439, ORA-22858), H2는 드라이버가 열 형식을 바꾸지 못해 주석만 쓴다.
- 남은 것
  - 소수 초는 대상의 여섯 자리까지다. SQL Server `datetime2(7)`·`time(7)`의 일곱째 자리와 Oracle `TIMESTAMP(9)`의 뒤 세 자리는 말없이 잘리거나 반올림된다. 받는 형식이 더
    긴 자릿수를 가질 때는(Oracle `TIMESTAMP(9)`, H2 `TIMESTAMP(9)`, SQL Server `datetime2(7)`) 매핑에서 그 형식을 고른다.
  - H2 `TIME WITH TIME ZONE`은 저장된 시각과 오프셋을 옮긴다. 26.5.1까지는 이 PC의 시간대로 바꾼 시각이었다(`23:59:59+09:30`이 `23:29:59`). 소수 7~9자리이면서 오프셋에 초가 있는 값은 24자를 넘어 거절된다(`23:59:59.123456789+15:59:59`).
  - 도메인과 `uuid`는 아래 "도메인과 uuid", SQLite 대상은 [sqlite-type-mapping.md](sqlite-type-mapping.md)에 있다.

### 대상이 거절하던 형식

- 증상: 새 열이 만들어지지만 원본의 값을 받지 않거나, `CREATE TABLE`이 거절되었다. 값이 말없이 바뀌지는 않지만 매핑에서 형식을 손으로 고쳐야 했다.
- 고침: 위와 같은 규칙으로 같은 곳에서 정한다.

| 원본 | 전에 일어난 일 | 새 열 |
|---|---|---|
| MySQL·MariaDB `YEAR` | 날짜시각 열이 되어 수 `2024`를 거절 | `smallint`, PostgreSQL `int2`, Oracle `NUMBER(4)` |
| MySQL·MariaDB `bit(n)`, n > 1 | SQL Server가 `bit(8)`을 거절 | SQL Server `varchar(n)`. 다른 곳은 그대로 |
| MySQL·MariaDB `BIGINT UNSIGNED` | SQL Server `bigint`가 9223372036854775807이 넘는 값을 거절 | SQL Server `decimal(20,0)`. IDENTITY와 외래 키에도 쓸 수 있다 |
| MySQL `JSON` | H2 `JSON`에는 앱이 값을 넣지 못했음 | H2 `CLOB` |
| MariaDB `INET4`, `INET6` | 100자까지의 글, H2는 `INTERVAL YEAR` | 글 15자, 45자 |
| PostgreSQL `interval` | 날짜시각 열이 되어 거절 | 글 100자 |
| PostgreSQL `inet`·`cidr`, `macaddr`, `macaddr8`, `"char"`, `xid`·`cid`, `xid8`, `tid`, `pg_lsn` | 100자까지의 글, H2는 `INTERVAL YEAR` | 글 49, 17, 23, 4, 10, 20, 18, 17자 |
| PostgreSQL `oid` | 21억이 넘으면 거절 | `bigint`, Oracle `INTEGER` |
| PostgreSQL 범위 형식, `point`·`polygon` 등 PostGIS가 아닌 기하 형식 | 100자가 넘으면 거절, MySQL의 같은 이름 형식은 모든 값을 거절 | 긴 글 |
| SQL Server `sql_variant`, Oracle `VECTOR` | 100자가 넘으면 거절, H2는 `INTERVAL YEAR` | 긴 글. `VECTOR` 열이 있는 대상은 그대로 |
| Oracle `INTERVAL` | 글 5자, 11자. 더 길면 거절 | 글 13자(`-999999999-11`), 29자(`-999999999 23:59:59.999999999`) |
| Oracle `SDO_GEOMETRY` | PostGIS가 없는 PostgreSQL에서 100자까지의 글 | `text` |
| SQL Server `binary(n)`, n > 255, `hierarchyid` | MySQL·MariaDB가 `BINARY(300)`을 거절 | `VARBINARY(n)` |
| H2 `BINARY VARYING(n)` | 이진 열의 길이를 모두 합쳐 65,535바이트가 넘으면 MySQL·MariaDB가 테이블을 거절 | 그때 3,072바이트가 넘는 열은 `LONGBLOB`. 키가 될 수 있는 짧은 열은 길이를 지킨다 |
| SQL Server `tinyint` | H2 `TINYINT`가 127이 넘는 값을 거절 | H2 `SMALLINT` |
| Oracle `JSON`, H2 `JSON` | Oracle에 `JSON(8200)`으로 쓰여 거절(ORA-03077) | Oracle `JSON`. Oracle에서 Oracle로 옮길 때도 같다 |

- 글의 길이는 형식의 규칙에서 센 가장 긴 값이다. `interval`은 서버의 출력 형식 가운데 가장 긴 것이 92자다.
- **달라지는 점**: 범위 형식과 `sql_variant`가 키인 테이블은 MySQL·MariaDB, SQL Server, Oracle, H2에서 키가 만들어지지 않는다. 까닭과 방법은 위의 배열과 같다.
- MySQL·MariaDB의 공간 형식은 그대로다. 앱이 읽는 글은 좌표의 순서가 저장된 것과 다를 수 있어서(`POINT(1 2)`, SRID 4326이 `POINT (2 1)`), 긴 글 열을 만들지 않는다.
- H2 `JSON`의 값을 MySQL `JSON`(3144)과 PostgreSQL `jsonb`(42804)에 넣지 못하던 것은 고쳤다(아래 "H2의 JSON과 ROW").

### Oracle의 자릿수가 이름 안에 있는 형식

- 증상(2026-12-29, 작업 1143): Oracle에서 Oracle로 테이블을 복사하면 `TIMESTAMP(9)`가 `TIMESTAMP(6)`이, `INTERVAL DAY(9) TO SECOND(3)`이
  `INTERVAL DAY(2) TO SECOND(0)`이 되었다. `INTERVAL DAY TO SECOND(6)`도 `SECOND(0)`이 되었다. 줄어든 초의 소수는 오류 없이 잘렸고, 큰 날과 해는 ORA-01873으로 거절되었다.
- 원인: 앱은 형식의 자릿수를 이름 뒤의 괄호로만 쓰고 읽었다. 이 형식들은 자릿수가 이름 안에 있다(`TIMESTAMP(9) WITH TIME ZONE`, `INTERVAL DAY(9) TO SECOND(3)`,
  `INTERVAL YEAR(9) TO MONTH`). 읽을 때는 첫 괄호 뒤를 버려서, 매핑에 `TIMESTAMP(9) WITH TIME ZONE`을 적으면 시간대도 빠졌다.
- 고침: `OracleTableColumn.getFullTypeName`이 자릿수를 제자리에 쓰고(`getTypeWithDigits`), `setFullTypeName`이 같은 꼴을 읽는다. 열의 DDL(`OracleTableColumnManager`)도
  같은 글을 쓴다. 그래서 복사, 스키마 비교, 테이블 디자이너가 함께 바뀐다.
- `TIMESTAMP(6)`과 `INTERVAL YEAR(2)`, `DAY(2)`는 Oracle의 기본값이라 자릿수 없이 보인다. 다른 종류의 DB에서 오는 열은 전처럼 `TIMESTAMP`이고, 비교할 때 차이로 나오지 않는다.
- 스키마 비교는 전에 `TIMESTAMP(3)`과 `TIMESTAMP(9)`의 차이를 보지 못했다. 이제 차이로 나온다. 전에 앱이 만든 복사본도 그렇다. 다른 종류의 DB와 비교할 때도 대상이
  `TIMESTAMP(6)`이 아니면 나온다. 값이 있는 열의 자릿수를 줄이는 `MODIFY`는 서버가 거절한다(ORA-30082).
- 디자이너: `TIMESTAMP(9)` 열의 다른 속성을 바꾸면 `MODIFY … TIMESTAMP`가 되어 자릿수가 바뀌는 문장이었다. 이제 자릿수를 지킨다. 형식 칸에 `TIMESTAMP(3)`을 적거나 Scale을
  바꿀 수 있다.
- 저장된 작업은 사용자가 매핑에서 고른 형식만 저장한다. 고르지 않은 열은 실행할 때마다 원본에서 정하므로, 테이블을 만들거나 다시 만들 때 새 자릿수를 쓴다.
- 쿼리 결과를 새 테이블로 복사할 때의 자릿수는 아래 "Oracle 쿼리 결과의 형식"(작업 1150). 테이블의 `FLOAT(20)`은 Oracle에서 `FLOAT(20)`이 된다([swing-table-designer.md](swing-table-designer.md) "Oracle의 NUMBER").

### Oracle 쿼리 결과의 형식

- 증상(2026-12-29, 작업 1150): Oracle의 쿼리 결과를 새 테이블로 복사하면 값이 오류 없이 줄었다. 26.4.4까지의 앱도 같은 코드다.
  - `NN+1` 같은 식은 `NUMBER(38,0)`이 되어 2.25가 2가 되었다.
  - `TIMESTAMP(9)`는 `TIMESTAMP(6)`이 되어 초의 소수가 6자리로 줄었다.
  - `FLOAT(20)`은 MySQL과 MariaDB에서 `DECIMAL(10,0)`이 되어 소수를 잃었다.
  - 정밀도 없는 `NUMBER` 열과 `SUM`은 `NUMBER(38,-127)`, `INTERVAL`은 `INTERVALDS`가 되어 거절되었다. 바이트로 센 `VARCHAR2`보다 긴 한글도 거절되었다.
- 원인: Oracle 드라이버는 결과의 자릿수를 모를 때 null이 아니라 수로 말한다. `NUMBER` 열과 집계는 (0, -127), 식은 (0, 0), `FLOAT(p)`는 (이진 자릿수 p, -127)이다. 자릿수가 이름 안에
  있는 형식은 이름을 자릿수 없이 주고, 앱은 그 자리를 채우지 않았다.
- 고침
  - 결과의 열은 `OracleColumnMetaData`(`OracleJdbcFactory`가 만든다)이고, 모르는 정밀도와 소수 자릿수를 테이블의 열처럼 null로 말한다. 그래서 어느 DB로 옮기든 정밀도 없는 수의 형식이
    된다. 진짜 `NUMBER(38,0)`은 그대로다.
  - 자릿수가 이름 안에 있는 형식은 방언이 이름을 만든다(`SQLDialect.getTypeNameWithDigits`). 기본은 null이라 다른 데이터베이스는 바뀌지 않는다. 테이블의 열도 이 길로 이름을 얻는다.
  - 형식 이름(`INTERVALDS`)은 드라이버가 말한 대로 둔다. 값을 읽고 보이는 방법이 이름으로 정해지기 때문이다. SQL의 이름은 전체 이름에만 쓴다.
- 길이 단위: 드라이버는 `VARCHAR2`와 `CHAR`의 길이가 바이트인지 글자인지 말하지 않는다. 앱이 새로 만드는 열에만 `CHAR`를 적는다(`getTypeNameWithDigits`의 `newColumn`,
  `DBStructUtils.mapTargetDataType`). 글자로 센 길이는 같은 수의 바이트를 모두 담는다. 결과의 형식을 보이는 곳(메타데이터 패널 등)은 아는 것만 말해야 하므로 단위 없이 `VARCHAR2(9)`다.
  `NVARCHAR2`와 `NCHAR`는 늘 글자로 세므로 단위가 없다. `CHAR(27)` 열은 27글자까지 공백으로 채워진다.
- 화면에서 바뀐 것은 결과 열의 형식 글뿐이다(메타데이터 패널, 머리글 도움말, 열 필터). `NUMBER(38,-127)` 대신 `NUMBER`, `TIMESTAMP` 대신 `TIMESTAMP(9)`, `INTERVALDS` 대신
  `INTERVAL DAY(9) TO SECOND(9)`이다. 셀의 값, 복사, CSV 내보내기는 같다.
- 테이블의 열을 그대로 고른 결과(`SELECT * FROM 테이블`)는 전처럼 테이블 열의 형식을 쓴다.
- `NUMBER(5,-2)`처럼 소수 자릿수가 음수인 열은 SQL Server, MySQL, MariaDB, H2에 `numeric(7,0)`이 된다(작업 1422, [postgresql-negative-scale.md](postgresql-negative-scale.md)).
  PostgreSQL은 15부터 그대로 받고, 그보다 낮은 서버는 거절한다. YashanDB는 드라이버가 무엇을 말하는지 확인하지 못해서 전과 같다.

### Oracle의 큰 값과 길이

- 증상(2027-01-02, 작업 1477, 26.6.0까지): Oracle의 `BLOB` 열을 H2의 새 테이블로 옮기면 열이 `BINARY LARGE OBJECT(4000)`이 되어 4,000바이트보다 긴 값이 거절되었다(22001). `BFILE` 열은 H2에서
  `BINARY LARGE OBJECT(530)`, SQL Server에서 `varbinary(530)`이 되었다. 테이블과 쿼리 결과가 같다.
- 원인: 카탈로그의 `DATA_LENGTH`와 드라이버가 말하는 결과 열의 크기는 큰 값에서 행 안에 두는 만큼(`BLOB`과 `CLOB` 4000, `BFILE` 530, `JSON` 8200)이다. 값의 한도가 아닌데 모델이 열의 길이로 읽었다.
  형식 이름에 `LOB`이 있으면 길이를 쓰지 않아서 대부분의 대상에서는 드러나지 않았다. H2의 이름은 `BINARY LARGE OBJECT`다.
- 고침: 대상이 아니라 원본의 모델을 고친다. Oracle의 `BLOB`, `CLOB`, `NCLOB`, `BFILE`, `JSON`, `XMLTYPE` 열과 결과 열은 길이가 없다(-1, `OracleTableColumn`, `OracleColumnMetaData`). PostgreSQL의 `text`처럼 길이 없는 열이
  쓰는 값이다. SQL Server는 `BFILE`을 모르므로 길이가 없으면 매핑 화면의 형식이 1바이트를 뜻하는 `varbinary`가 된다(만드는 열은 원본의 길이도 옮겨 `varbinary(MAX)`다). 보이는 형식도 같도록 `BLOB`처럼 `varbinary(MAX)`로 정한다(`SQLServerDialectMssql`). 이진 내용 전체가 아니라 이름으로 고른다. 글인 내용(`xml` 등)이 이진 열이 되지
  않게 하기 위해서다.
- 상세 창의 길이 칸은 이런 열에서 비어 있다. 전에는 4000이 보였다. `LONG`과 `LONG RAW`의 0도 보이지 않는다. 디자이너에서 LOB 열의 형식을 길이 없이 `VARCHAR2`로 적으면 전처럼 `VARCHAR2(4000)`이다.
- 열의 길이를 읽는 곳은 새 열의 형식과 스키마 비교의 형식 매핑이다. 스키마 비교의 차이, DDL, Oracle에서 Oracle로의 복사는 형식의 글을 쓰고 그 글에는 전에도 길이가 없었다. 결과 표와 내보내기는 이 길이를 쓰지 않는다.
- 전에 만든 H2 테이블의 `BINARY LARGE OBJECT(4000)` 열은 그대로다. 스키마 비교가 이제 차이로 보인다.

### MySQL 쿼리 결과의 소수 초

- 증상(2026-12-29, 작업 1160): MySQL과 MariaDB의 쿼리 결과를 새 테이블로 복사하면 식(`NOW(6)`, `d6 + INTERVAL 1 DAY`, `CAST(… AS TIME(6))`, `IFNULL(s6, s6)`)의 열이
  자릿수 없는 `DATETIME`, `TIMESTAMP`, `TIME`이 되었다. 서버는 초 아래를 오류 없이 버렸다(1.5초가 MySQL에서는 반올림되어 2초, MariaDB에서는 1초). MariaDB에서
  서브쿼리를 감싼 결과는 테이블의 열도 식으로 와서 같았다. 26.4.4까지의 앱도 같은 코드다.
- MySQL과 TiDB 사이의 복사는 테이블의 `datetime(6)` 열도 `DATETIME`으로 만들었다. 형식의 이름이 같아서 바꿀 것이 없다고 보고 이름만 썼다.
- 고침(`MySQLDialect`)
  - 결과의 열은 `getTypeNameWithDigits`가 자릿수를 쓴다. 0이거나 모르면 쓰지 않고, 6보다 크면 6이다. 테이블의 열은 전처럼 자기 형식의 글을 쓴다.
  - 드라이버마다 자릿수를 말하는 곳이 다르다. MariaDB 드라이버는 scale이고, MySQL Connector/J는 `DECIMAL`이 아니면 scale이 늘 0이라 길이(`DATETIME` 19, `DATETIME(6)` 26)로
    안다. MariaDB 드라이버로 MySQL 서버에 연결하면 길이가 바이트(76)라서, 맞지 않는 길이는 모르는 것으로 본다.
  - MySQL과 TiDB 사이는 `convertExternalDataType`이 원본의 형식 글을 그대로 쓴다.
- 화면에서 바뀐 것은 결과 열의 형식 글뿐이다(`DATETIME` 대신 `DATETIME(6)`). 셀의 값과 복사는 같다.
- 쿼리 결과로 만드는 새 테이블의 열은 식이 NOT NULL이어도 NULL을 받는다(아래 "새 테이블의 NOT NULL").
- MySQL에서 TiDB로 만드는 `ENUM`, `SET`, `MEDIUMTEXT`, `YEAR` 열은 아래 "MySQL 계열 서버 사이의 형식"에서 고쳤다.
- Oracle, SQL Server, PostgreSQL, H2에서 오는 시각은 전부터 `DATETIME(6)`과 `TIME(6)`이다(작업 903). 7~9자리 값은 6자리가 된다.
- **26.4.4까지 만든 복사본은 소수 초를 이미 잃었다.** 그 버전에서는 테이블 복사(MySQL과 MariaDB 사이)를 쓰거나, 매핑에서 형식을 `DATETIME(6)`으로 적거나, 테이블을 먼저 만든다.
- 확인: MySQL 8.4와 MariaDB 11.8을 MariaDB 드라이버와 Connector/J 8.2로. TiDB는 서버가 없어 TiDB 드라이버로 MySQL 서버에 연결해 문장과 값을 봤다. OceanBase는 확인하지 못했다.

### MySQL 계열 서버 사이의 형식

- 증상(2026-12-29, 작업 1179)
  - **MySQL이나 MariaDB의 쿼리 결과를 새 테이블로 복사하면 `DECIMAL(10,2) UNSIGNED`인 식(`MAX(d)`)이 `DECIMAL UNSIGNED`, 곧 `DECIMAL(10,0)`이 되었다. 12345678.25가 오류 없이
    12345678이 되었다.** 같은 연결 안에서도 그랬다. 테이블의 열을 그대로 고른 결과와 부호 있는 `DECIMAL`은 맞았다.
  - 같은 자리의 `MEDIUMTEXT`, `TINYTEXT` 식은 `MEDIUMTEXT(65535)`처럼 길이가 붙어 서버가 문장을 거절했다. 다른 연결로 옮기면 `YEAR` 식이 `TIMESTAMP`가 되어 행이 거절되고,
    MySQL의 `JSON` 식은 `VARCHAR(100)`이 되었다.
  - MySQL이나 MariaDB와 TiDB 사이는 테이블 복사도 이름으로 형식을 찾았다. `ENUM(3)`, `SET(3)`, `MEDIUMTEXT(255)`는 거절되고, `BIGINT UNSIGNED`는 `BIGINT`, `VARCHAR(1000)`은
    `TEXT(255)`, `JSON`은 `VARCHAR(100)`, `GEOMETRY`는 `BINARY`가 되었다. TiDB의 `YEAR`는 그리드에 2024-01-01로 보였고 MySQL에서 옮긴 값 2024를 거절했다.
- 고침
  - MySQL, MariaDB, TiDB, OceanBase는 형식을 같은 글로 쓴다. 테이블의 열은 서버가 준 형식의 글(`COLUMN_TYPE`)을 그대로 쓴다(`MySQLDialect.getFamilyTypeName`). MySQL과 MariaDB
    사이는 전부터 그랬다.
  - 결과의 식은 드라이버의 이름에 자릿수를 붙인다(`getTypeNameWithDigits`): `DECIMAL(p,s) UNSIGNED`, 길이 없는 `MEDIUMTEXT`, 그대로인 `YEAR`, `JSON`, 기하.
  - MariaDB의 `UUID`, `INET4`, `INET6`은 TiDB에 없어 전처럼 글자 열이 된다.
  - TiDB에는 공간 형식이 없다(TiDB 문서 "MySQL Compatibility"). 기하는 WKT를 담는 `LONGTEXT`가 된다(`TiDBDialect`). 좌표계 번호(SRID)는 글 앞에 적힌다("글자 열에 넣는 기하", TiDB 서버로는 확인하지 못했다).
  - TiDB의 `YEAR`를 MySQL처럼 수로 읽고 쓴다(`TiDBMySQLDataSource`).
- **26.5.1까지 만든 복사본은 소수를 이미 잃었다.** 그 버전에서는 매핑에서 형식을 `DECIMAL(10,2) UNSIGNED`로 적거나 테이블을 먼저 만든다.
- 스키마 비교는 MariaDB와 TiDB 사이에서도 `int(11) | int`처럼 표시 너비만 다른 열을 다르다고 보여 준다. MySQL과 MariaDB 사이는 전부터 그렇다.
- 확인: 형식 41개의 테이블과 식을 MySQL 8.4와 MariaDB 11.8 사이에서 옮기고 값을 비교했다. TiDB는 서버가 없어 TiDB 드라이버로 MySQL 서버에 연결해 봤다. 실제 TiDB와 OceanBase에서는
  확인하지 못했다.

### H2의 DECIMAL

- 증상(2026-12-29, 작업 1151): H2에서 H2로 테이블을 복사하면 `DECIMAL(12,2)` 열이 자릿수 없는 `DECIMAL`이 되었다. H2 2.x는 그것을 `DECIMAL(100000,0)`으로 읽어서
  1.25가 오류 없이 1이 되었다. 스키마 비교의 `CREATE TABLE`, 쿼리 결과의 복사, 테이블 디자이너의 새 열, 매핑에 적은 `DECIMAL(12,2)`도 같았다. `NUMERIC(12,2)`는 맞았다.
- 원인: H2 2.x의 드라이버는 `DECIMAL`로 선언한 열의 형식을 `DECIMAL`이라고 말하지만 형식 목록(`getTypeInfo`)에는 `NUMERIC`만 넣는다. 새 열은 형식의 종류를 그 목록에서
  얻고, 없으면 글로 여긴다. 글에는 소수 자릿수를 쓰지 않는다.
- 고침: `H2DataSource.resolveDataKind`가 `DECIMAL`, `DEC`, `NUMBER`를 수로 알고, `H2SQLDialect`가 `DEC`에도 자릿수를 쓴다.
- **26.4.4까지 만든 복사본은 소수를 이미 잃었다.** 원본에서 다시 복사해야 한다. 스키마 비교는 그런 열을 `DECIMAL(12,2) | DECIMAL(100000,0)`으로 보여 준다.
- 다른 종류의 DB에서 H2로 만드는 열은 `NUMERIC(p,s)`라 그대로고, Agent의 `copyTable`과 `createTable`은 형식의 글을 그대로 쓰므로 자릿수를 잃지 않았다.
- 자기 열의 형식을 형식 목록에 넣지 않는 다른 일반(generic) 드라이버도 같은 방식으로 자릿수를 잃을 수 있다. 서버가 없어서 확인하지 못했다.

### H2의 자릿수가 이름 안에 있는 형식

- 증상(2026-12-29, 작업 1161): 26.5.1까지의 앱도 자릿수를 쓰지 않았다(26.4.4의 코드로 확인). 거기서는 `TIME(9)`도 0자리가 되었다.
  - H2에서 H2로 복사하면 `TIMESTAMP(9)`와 `TIMESTAMP(9) WITH TIME ZONE`이 6자리, `TIME(3) WITH TIME ZONE`이 0자리가 되었다. 서버는 나머지를 오류 없이 반올림했다. 스키마 비교의
    `CREATE TABLE`과 쿼리 결과의 복사도 같았다.
  - Oracle의 `TIMESTAMP(9)`와 SQL Server의 `datetime2(7)`, `datetimeoffset(7)`도 6자리 열이 되었다.
  - 테이블 디자이너에 적은 `TIMESTAMP(9) WITH TIME ZONE`은 시간대 없는 `TIMESTAMP`, `VARCHAR(5) ARRAY`는 배열이 아닌 `VARCHAR(5)`, `INTERVAL DAY(5) TO SECOND(9)`는
    `INTERVAL DAY`가 되었다.
  - `ENUM('a', 'b')`, `ROW(…)`, `INTEGER ARRAY[5]`가 있는 테이블은 복사와 스키마 비교의 `CREATE TABLE`이 거절되었고, `GEOMETRY(POINT, 4326)`은 조건 없는 `GEOMETRY`가 되었다.
- 원인: 드라이버는 이 자릿수를 이름과 따로 말하는데 앱은 쓰지 않았다. 새 열의 형식 글은 공통 코드가 첫 괄호에서 잘랐다.
- 고침
  - 저장된 열과 결과의 열은 `H2SQLDialect.getTypeNameWithDigits`가 자릿수를 붙인 이름을 만든다. H2의 기본값(`TIMESTAMP`는 6, `TIME`은 0, `INTERVAL`은 2와 6)이면 H2의 `SCRIPT`처럼
    쓰지 않는다.
  - 새 열(`H2TableColumn`)은 적은 글을 그대로 쓴다.
  - 다른 DB의 시각은 소수가 7~9자리일 때만 그 자릿수로 만든다. 6자리 이하는 전처럼 `TIMESTAMP`와 `TIME(6)`이다.
- 화면에서 바뀐 것은 H2 열의 형식 글이다(`TIMESTAMP` 대신 `TIMESTAMP(9)`). 값을 읽는 방법은 드라이버의 이름으로 정해지므로 그대로다.
- **26.5.1까지 만든 복사본은 자릿수를 이미 잃었다.** 스키마 비교는 그런 열을 `TIMESTAMP(9) | TIMESTAMP`로 보여 준다. 그 버전에서는 테이블을 먼저 만들고 그 테이블로 복사한다.
- 그대로 둔 것
  - H2의 `INTERVAL`과 `ENUM` 열에 값을 넣는 복사는 전처럼 메시지와 함께 멈춘다("binding not supported").
  - `TIME(9)`의 값도 소수까지 옮긴다(작업 1001, 1214). 대상이 담는 자리까지다(SQL Server 7자리, MySQL·MariaDB·PostgreSQL 6자리).
  - `DECFLOAT(10)`은 더 넓은 `DECFLOAT`가 되고 값은 그대로다. H2의 저장된 열은 앱이 형식을 바꾸지 못한다.
  - H2 1.x는 서버가 없어 확인하지 못했다. 드라이버가 말하는 소수 자릿수가 9보다 크면 쓰지 않는다.
  - 새 `TIMESTAMP` 열의 소수 자릿수 칸은 쓰이지 않는다. 형식에 `TIMESTAMP(9)`로 적는다.

### 소수 열의 Infinity

- 증상(2026-12-29, 작업 914): H2 `DECFLOAT`의 `Infinity`와 `-Infinity`를 H2나 PostgreSQL의 `numeric`으로 옮기면 "can't be read as a value"로 거절되었다. 칸에 친 값도 같았다. `NaN`은
  되었다. 26.5.1까지의 앱도 같은 코드다.
- 원인: H2 드라이버는 이 값을 수로 주지 않아 앱이 글로 읽는다. 그 글을 소수 열의 값으로 바꾸는 `BigDecimal`에는 무한대가 없다. 실수 열은 `Double`이라 전부터 받았다.
- 고침: `DBValueFormatting`이 소수 열에서도 `Infinity`를 실수 열처럼 읽는다. 그리드, 붙여 넣기, CSV 가져오기도 이 길을 쓴다. 담지 못하는 서버는 저장할 때 거절한다.

### PostgreSQL의 money

- 증상: `money` 열을 MySQL, MariaDB, SQL Server, Oracle로 옮기면 모든 행이 거절되었다. 26.5.1도 같다.
- 원인: 서버는 `money`를 `lc_monetary`의 형식으로 쓴 글로만 준다(`$1,234.50`, `1.234,50 €`). 앱은 그 글을 그대로 수 열에 넣으려 했다.
- 고침: 대상이 수 열이면 글을 수로 읽는다(`DBDNumberTextHandler`, `PostgreMoneyValueHandler.getNumberReader`). 구분 기호는 해석하지 않는다. 글에 금액의 숫자가 모두 있으므로,
  소수 자릿수와 음수 표시만 알면 된다. 그 둘은 같은 세션에서 서버가 1과 -1을 쓴 글로 한 번 알아 낸다.
  - 앞뒤의 글자가 그 두 글과 다르면 수로 읽지 않는다. 그 행은 전처럼 거절된다.
  - 표와 내보내기, 글자 열로 가는 복사는 전처럼 서버의 글이다. PostgreSQL의 `money` 열로 갈 때도 글을 그대로 보낸다. 두 서버의 `lc_monetary`가 다르면 서버가 거절하거나 다른
    금액으로 읽을 수 있다. 그때는 매핑에서 형식을 `numeric(19,2)`처럼 고른다.
### H2의 JSON과 ROW

- 증상(26.5.1도 같다):
  - `ROW` 값은 표, 내보내기, 다른 DB로 가는 복사에서 Java 객체의 이름(`rs71: org.h2.result.SimpleResult@…`)이 되었다. 복사는 성공으로 끝났다.
  - `JSON` 값은 표와 내보내기에서 16진수였다. SQLite의 `TEXT` 열에는 blob으로 저장되고, MySQL `JSON`과 PostgreSQL `jsonb`는 거절했다. 표에서 고친 값은 저장되지 않았다.
- 고침: 두 형식에 값 처리기를 두었다(`H2JSONValueHandler`, `H2RowValueHandler`).
  - `JSON`은 드라이버의 `getString`이 주는 글이다. 보낼 때는 UTF-8 바이트로 보낸다. H2는 글로 받으면 값 전체를 JSON 문자열 하나로 저장한다. SQL에는 `JSON '…'`로 쓴다.
  - `ROW`는 요소마다 형식에 맞게 쓴 글(`ROW (1, 'a')`)이다. H2가 스스로 주는 글에는 따옴표가 없다(`ROW (null, x,y)`).
  - SQL에는 요소의 형식까지 적는다(`ROW (CAST(5 AS BIGINT), 'a')`). H2 2.2.220은 행을 열의 형식으로 바꿀 때 형식이 다른 요소를 만나면 그 뒤의 요소를 모두 그 요소의 형식으로 바꾼다.
    `ROW ('NaN', 1)`을 `ROW(a DOUBLE PRECISION, b INT)`에 넣으면 `(NaN, 1.0)`이 된다.
  - `ROW` 열에 매개변수로 넣기는 전처럼 거절한다. 표에서 고치기와 H2 사이의 복사가 그렇다. 드라이버가 준 행을 그대로 보내면 `SMALLINT`가 `INTEGER`가 되어 위의 문제로 뒤의 값이 바뀔 수
    있다. 복사는 "여러 행 INSERT 문에 값을 직접 쓰기"를 켜면 된다.
  - 결과 표의 "가져온 행 내보내기"는 표가 읽어 둔 값을 준다. 처리기가 드라이버의 결과 집합만 받아서 `ROW` 열이 있으면 모든 형식의 내보내기가 멈추던 것을 고쳤다(2026-12-29 작업 1082, 26.5.1 뒤에 생긴 결함).
  - `JSON`과 `ROW`의 배열도 요소를 같은 방법으로 읽는다. `ROW` 배열을 H2로 보낼 때는 전처럼 드라이버가 준 행을 쓴다. 위의 H2 문제는 여기에 남아 있다.
- 그대로 둔 것: 새 테이블을 만들 때 다른 DB의 JSON은 H2에서 전처럼 `CLOB`이 된다. 이미 있는 H2 `JSON` 열에는 이제 들어간다.

### H2의 기하 열

- 증상(26.5.1도 같다): H2 `GEOMETRY` 열에 값을 매개변수로 넣지 못했다. 테이블 복사(H2, MySQL, 글자 열에서), 파일 가져오기, 칸 편집의 저장이 모두 "binding not supported"로 실패했다. "여러 행 INSERT 문에 값을 직접
  쓰기"로 복사하면 되었다.
- 원인: H2의 `GEOMETRY`에 값 처리기가 없어 기본 처리기가 맡았고, 기본 처리기는 아무 값도 보내지 않는다.
- 고침: `H2GeometryValueHandler`를 두었다. H2GIS 드라이버는 전처럼 자기 처리기를 쓴다.
  - 기하 값은 H2가 저장하는 형식(SRID, Z, M이 든 WKB)의 바이트로 보낸다. SQL 내보내기가 쓰는 것과 같은 바이트다.
  - 글은 그대로 보내고 H2가 읽는다. `SRID=4326;POINT ZM(1 2 3 4)`도 된다. 기하가 아닌 글은 H2가 거절하고(22018), 같은 묶음의 앞 행도 저장되지 않는다. 앱의 WKT 읽기는 읽지 못한 SRID(`SRID=abc;`)를 0으로 보므로 쓰지 않는다.
    빈 글은 수 열처럼 NULL이다.
- **글에 SRID, Z, M이 있다**(`SRID=4326;POINT ZM(1 2 3 4)`). 결과 표, 칸 편집, 복사, 파일 내보내기(CSV, JSON, XML, DbUnit, 텍스트)가 모두 같은 글이다. 26.5.1까지는 `POINT (1 2)`만 남았고 알리지 않았다. H2가 쓰는 글이라
  내보낸 파일을 H2의 기하 열로 가져오면 같은 값이 된다. 좌표는 모든 자리를 쓴다(전에는 16자리). SRID, Z, M이 없는 기하의 글은 전과 같다. 배열의 요소도 같은 처리기를 쓴다.
- 남은 한계
  - 좌표가 없는 `POINT Z EMPTY`는 `POINT EMPTY`가 된다. Z와 M은 좌표에서 안다. SQL 내보내기도 같다.
  - PostGIS, MySQL, H2GIS 등 다른 처리기를 쓰는 기하의 파일에는 SRID가 없다. Z와 M은 있다.
- 확인(H2 2.2.220): 점, SRID, Z, M, ZM, 선, 구멍이 있는 다각형, 여러 점, 모음, 빈 점, 빈 다각형, NULL, 17자리 좌표의 13행을 기하 열과 글자 열에서 복사했다. 저장된 바이트가 모두 원본과 같다. `GEOMETRY(POINT Z, 4326)` 열,
  MySQL의 점(SRID 4326)과 다각형을 H2로, CSV 가져오기, 칸 편집 네 가지도 확인했다. H2 1.x와 2.4는 실행하지 않았다.

### H2와 PostgreSQL 사이의 배열

- 증상(26.6.0까지): H2의 배열은 형식이 무엇이든 PostgreSQL로 옮길 때 거절되었다. PostgreSQL에서 H2로는 날짜와 시각, `bytea[]`, `xml[]`, enum의 배열에서 멈추거나 말없이 달라졌다.
  달라진 값: 기원전 44년 3월 15일이 0010-12-02, 1500-02-28이 1500-03-08, `time[]`의 마이크로초가 밀리초까지, `timetz[]`의 오프셋, `infinity`가 기원전 292275055년, `24:00:00`이 `00:00:00`,
  JSON이 그 글을 담은 JSON 문자열.
- 원인: PostgreSQL은 제 형식이 아닌 요소의 글을 만들 수 없어 거절했다. H2로 보낼 때는 공통 코드가 요소의 형식을 가진 쪽, 곧 원본의 연결로 드라이버 배열을 만들었다. H2는 그 배열을 PostgreSQL 드라이버가 준 `java.sql` 값으로 읽었다.
- 해결: 대상의 배열 처리기가 요소를 하나씩 대상의 요소 형식으로 바꾼다(`H2ArrayValueHandler.convertCollection`, `PostgreArrayValueHandler.convertCollection`). 매개 변수, 값을 문장에 쓰는 방식, 대량 로드가 같은 값을 쓴다.
  - 요소가 자바의 값(수, 글, 참거짓, UUID, 바이트, 날짜와 시각)일 때만 바꾼다. 원본의 형식이 모델의 공통 클래스(`JDBCDataType`)일 때만 그렇게 본다. Oracle의 VARRAY에도 글과 수가 들어 있어서 값만으로는 DB를 가를 수 없고, Oracle의 형식은 제 클래스다.
  - 순간인지는 값이 아니라 원본 처리기가 답한다(`DBDInstantValueHandler`). PostgreSQL 드라이버는 `timestamptz`도 `TIMESTAMP`라고 한다.
  - 읽을 수 없는 요소는 NULL로 만들지 않고 행을 거절한다. H2로: `infinity`, `24:00:00`, `interval`, 날짜나 시각만 담는 열에 넣는 날짜와 시각.
  - PostgreSQL로는 요소의 종류가 같을 때만 넣는다. 수를 `text[]`에, 글을 `int[]`에, 시간대 없는 시각을 `timestamptz[]`에 넣으면 전처럼 거절한다. 글은 `json[]`과 `xml[]`에도 들어가고, 서버가 검사한다.
  - 행, 복합 값, 기하, 간격, 자바 객체의 배열과 Oracle의 VARRAY는 전처럼 거절한다.
- 남은 것
  - 첫 번호가 1이 아닌 PostgreSQL 배열(`[0:1]={a,b}`)은 H2에 `[a, b]`로 들어간다. H2의 배열에는 첫 번호가 없다.
  - H2의 `JSON`은 공백을 지우므로 PostgreSQL의 `json[]`이 되돌아오면 공백이 없다. `jsonb[]`는 같다.
  - 정수의 배열(`INT ARRAY`, `numeric(10)[]`)에 넣는 소수는 거절한다(위 "정수 열로 옮기는 소수"). `timetz[]`를 `TIME ARRAY`에 넣으면 적힌 시각이 오프셋 없이 들어간다([exact-times.md](exact-times.md) "오프셋이 있는 시각"). 둘 다 작업 1411.
  - Agent의 `copyTable`도 이 처리기를 쓴다. 다른 점은 [ai-agent.md](ai-agent.md) "copyTable이 옮기는 배열"에 있다.
- 확인: H2 2.2.220과 PostgreSQL 17에서 배열 열 26개(NULL, NULL 요소, 빈 배열, 배열의 배열 포함)를 양쪽으로 옮기고 PostgreSQL → H2 → PostgreSQL로 되돌려 서버의 글을 맞췄다. 위의 첫 번호와 `json[]`의 공백만 달랐다.
  배열이 있는 다른 DB(DuckDB, HSQLDB, Trino 등)에서 PostgreSQL로 옮기는 것도 이제 받아들이지만 그 DB로는 확인하지 못했다.

### 드라이버 객체의 글

- 증상(26.5.1도 같다): H2의 기하 열을 글자 열로 복사하면 `SRID=4326;POINT ZM(1 2 3 4)`가 `POINT (1 2)`가 되었다. 알리지 않았다. SQL Server의 `geometry` 열로 복사해도 SRID, Z, M을 잃었다.
- 원인: 글을 받는 열의 처리기는 드라이버가 준 객체의 `toString()`을 넣는다. 그 글이 값의 전부인지는 객체를 만든 드라이버에 달렸다.
- 고침: 원본 열의 처리기에 자기 글이 있으면 그 글을 넣는다(`DatabaseTransferConsumer.getDriverObjectText`). 칸을 고칠 때의 글(`EDIT`)이라 따옴표가 없고 결과 표의 표시 형식을 따르지 않는다.
  - 드라이버의 객체에만 쓴다. 수, 참거짓, 날짜와 시각 열, 자바 표준 값, 배열, 모델이 감싼 값(LOB, 배열, 다른 DB의 기하 `DBGeometry`)에는 저마다 규칙이 있다. 기하의 규칙은 "글자 열에 넣는 기하"에 있다.
  - 처리기의 글이 기본 글과 같으면 전처럼 객체를 넘긴다. 글이 없는 객체는 전처럼 거절한다.
  - 객체를 받는 열(H2·MySQL·PostGIS의 기하)은 객체를 그대로 받는다. 이진 열에는 전처럼 글의 UTF-8 바이트가 들어간다. SQLite의 `BLOB` 열에는 기하의 글이 글자로 들어갔고, 이제 다른 글처럼 바이트다.
- 지금 이 규칙에 드는 값은 H2의 기하다. 값 처리기의 글을 모두 읽어 보니 다른 처리기는 모델이 감싼 값이나 자바 표준 값을 주거나, 드라이버 객체의 글을 그대로 보인다(H2와 Oracle의 `INTERVAL` 등).
- 확인: H2, PostgreSQL, SQL Server, Oracle, MySQL의 여러 형식으로 된 100열을 H2의 `VARCHAR`와 `CLOB` 열로 고치기 전과 뒤에 복사했다. H2의 기하만 달라졌다. H2의 기하는 PostgreSQL `text`, MySQL `LONGTEXT`와 `GEOMETRY`,
  SQL Server `nvarchar(max)`와 `geometry`, `geography`, SQLite의 열 여섯 가지로도 복사했다.
- SQL Server는 M만 있는 글(`POINT M(1 2 4)`)을 거절한다. 전에는 M 없이 저장되었다.

### Oracle의 빈 BLOB

- 증상: 길이가 0인 이진 값이 Oracle `BLOB` 열에 NULL로 저장되었다. 알리지 않았다. 26.5.1도 같다.
- 원인: Oracle은 0바이트로 묶은 값과 `HEXTORAW('')`를 NULL로 읽는다.
- 고침: 빈 LOB을 묶는다(`OracleBLOBValueHandler.bindParameter`). 드라이버의 `oracle.sql.BLOB.getEmptyBLOB()`이다. 문장에 글로 쓸 때는 `EMPTY_BLOB()`이다.
- `RAW`와 글자 열은 그대로다. `RAW`는 빈 값을 담지 못한다. 빈 글은 Oracle에서 NULL이고 `CLOB`도 전처럼 NULL이다.

### 대상보다 긴 십진수

- 증상(2027-01-02, 작업 1407): 26.6.0까지의 앱은 대상이 가질 수 없는 긴 십진수를 그대로 새 테이블에 썼다. 데이터 옮기기, 스키마 비교, 쿼리 결과의 저장이 같다.
  - H2 `DECIMAL(100000,0)`, `DECIMAL(70,0)`, `DECIMAL(100,50)`은 MySQL과 MariaDB가 테이블을 거절했다.
  - SQL Server와 Oracle의 새 열은 정밀도만 38로 줄고 소수 자릿수는 그대로였다. SQL Server에서는 `DECIMAL(100,50)`이 정수 부분이 없는 `decimal(38,38)`이 되었다.
- 고침: 방언이 가질 수 있는 자릿수를 말하고(`SQLDataTypeConverter.getDecimalLimits`), `DBStructUtils.mapWideDecimal`이 그보다 긴 열을 아래처럼 만든다. 드라이버의 한도는 쓰지 않는다: MySQL의 소수 자릿수를 308이라고 말한다.

| 원본 | 새 열 |
|---|---|
| 정수: `DECIMAL(100000,0)` | 대상의 가장 긴 정수: MySQL, MariaDB `(65,0)`, SQL Server, Oracle `(38,0)` |
| 소수가 있음: `DECIMAL(100,50)` | Oracle은 `NUMBER`. MySQL과 MariaDB는 소수를 30자리, SQL Server는 18자리까지 지키고 나머지를 정수 부분에 준다: `(65,30)`, `(38,18)`. 정수 부분이 짧으면 소수를 더 지킨다: SQL Server에서 `(40,38)`은 `(38,36)` |

- 한도: SQL Server 38자리, Oracle 38자리에 소수 127자리, MySQL 65자리에 소수 30자리(MariaDB 10.2부터 38자리).
- 음수이거나 정밀도보다 큰 소수 자릿수는 먼저 같은 수를 담는 자릿수로 바꾼 다음에 잰다([postgresql-negative-scale.md](postgresql-negative-scale.md)). Oracle `NUMBER(38,-5)`는 정수 43자리이고 SQL Server에서는 `decimal(38,0)`이 된다.
- 이렇게 고른 열이 담지 못하는 수는 "정밀도 없는 수"와 같은 규칙으로 거절한다.
- 한도 안의 자릿수와 같은 제품 사이의 복사는 전과 같다. PostgreSQL(1000자리), H2, SQLite를 비롯한 다른 대상도 전과 같다.

### 정밀도 없는 수

- 증상(2026-12-29, 작업 914): 26.5.1까지의 앱에서 새 테이블로 복사하면 값이 오류 없이 바뀌었다.
  - H2 `DECFLOAT`은 Oracle과 SQL Server에서 소수 자리가 없는 열이 되어 12.34가 12, 0.1이 0이 되었다. `DECFLOAT(20)`은 PostgreSQL에서도 `numeric(20)`이 되었다. MySQL과 MariaDB에서는
    `DECIMAL(10,0)`이 되어 소수가 없고, 큰 값이 있으면 거절하고 빈 테이블을 남겼다.
  - PostgreSQL `numeric`과 Oracle `NUMBER`는 H2에서 `DOUBLE`이 되어 약 16자리만 남았다. 키 123456789012345678과 123456789012345679가 같은 값이 되었다.
- 원인: 드라이버는 `DECFLOAT`의 정밀도를 100000(`DECFLOAT(20)`은 20), 소수 자릿수를 0이라고 말한다. 앱은 이를 정수로 읽었다. `DECFLOAT`의 정밀도는 값의 자릿수이고 소수점의 자리는 값마다 다르다.
- 고침
  - `DBStructUtils.isDecimalWithoutPrecision`이 `DECFLOAT`도 정밀도 없는 수로 본다. 이름으로 안다. DB2와 Firebird의 같은 이름도 그렇다.
  - 새 열에 원본의 자릿수를 옮기는 곳은 하나다(`DBStructUtils.copyDigits`, 데이터 옮기기와 스키마 비교). `DECFLOAT`의 자릿수는 옮기지 않는다.
  - H2는 정밀도 없는 수를 `DECFLOAT`으로 만든다. H2 1.x에는 이 형식이 없어 전처럼 `DOUBLE`이다(코드로만 봄).

| 원본: PostgreSQL `numeric`, Oracle `NUMBER`, H2 `DECFLOAT` | 새 열 | 값 |
|---|---|---|
| Oracle | `NUMBER`. SQLite의 `DECIMAL`, `BOOLEAN`처럼 정밀도를 말하지 않는 다른 이름도 같다(2027-01-02, 작업 1404) | 약 40자리까지 정확. 그보다 긴 값은 말없이 잘린다 |
| PostgreSQL | `numeric`. SQLite의 `DECIMAL`, `BOOLEAN`도 같다(2027-01-02, 작업 1405) | 정확 |
| H2 | `DECFLOAT` | 정확 |
| SQLite | `NUMERIC` | 정수는 2^63까지 정확. 나머지는 15~17자리([sqlite-type-mapping.md](sqlite-type-mapping.md)) |
| MySQL, MariaDB, TiDB | `DECIMAL(65,30)` | 정수 부분 35자리, 소수 30자리(TiDB는 재지 않음) |
| SQL Server | `decimal(38,18)` | 정수 부분 20자리, 소수 18자리 |

- PostgreSQL과 같은 방언을 쓰는 서버는 저마다 `numeric`에 자릿수가 없을 때의 뜻이 다르다. Redshift는 `numeric(18,0)`이어서 소수가 말없이 사라진다. 그래서 서버 형식이 답한다(`PostgreServerExtension.supportsUnlimitedNumeric`).
  - 자릿수를 정하지 않는 PostgreSQL(TimescaleDB, Google Cloud SQL 포함), EDB, YugabyteDB, CockroachDB, Greenplum 계열만 `numeric`이다. PostgreSQL 말고는 공개 문서로만 확인했다.
  - Redshift, Materialize, RisingWave, CrateDB, Yellowbrick, GaussDB, Kingbase와 모르는 서버는 전처럼 `double precision`이다.
  - 26.6.0까지는 PostgreSQL에서도 SQLite의 `DECIMAL`, `NUMERIC`, `BOOLEAN` 열이 `double precision`이 되었다. 약 16자리만 말없이 남아 9007199254740993이 9007199254740992가 되었다. Oracle `NUMBER`와 H2 `DECFLOAT`은
    이름으로 찾으므로 전부터 `numeric`이다.
- MySQL, MariaDB, SQL Server의 새 열은 26.5.1까지 `DOUBLE`과 `float`이었고 약 16자리만 말없이 남았다. 이제 방언이 형식을 말한다(`SQLDataTypeConverter.getUnlimitedDecimalType`). 값에 없는 소수도
  0으로 채워 보인다(12.34가 12.340000000000000000).
- **담지 못하는 수는 거절한다.** 정수 부분의 자리가 하나라도 바뀌거나, 줄이고 남는 유효 숫자가 15자리보다 적으면 그 행을 거절하고 행 번호, 열, 형식, 값을 말한다. 실수가 지키는
  만큼은 늘 지키는 셈이다. 1/3(소수 40자리)은 소수 18자리나 30자리로 들어간다. MySQL, MariaDB, SQL Server는 1E100과 1E-100을 거절한다.
  - 규칙은 하나다(`DBStructUtils.isNumberHeld`). 자릿수가 정해진 형식은 그 자릿수로, Oracle `NUMBER`와 SQLite `NUMERIC`은 열이 답하는 자릿수(`DBSLimitedDecimal`)로 본다. Oracle은 정수 부분의
    자릿수가 짝수면 40자리, 홀수면 39자리를 지킨다.
  - `NaN`과 무한대도 같은 글로 거절한다. H2와 PostgreSQL만 받는다. 전에는 SQLite가 `NaN`을 NULL이나 글로 말없이 저장했다. SQLite의 수 열은 이미 있는 열에서도 같은 규칙으로 거절한다([sqlite-type-mapping.md](sqlite-type-mapping.md) "SQLite가 담지 못하는 수").
  - SQLite 말고는 새 열이고 그 형식을 앱이 골랐을 때만 본다(`DatabaseMappingAttribute.isChosenDecimalType`). 사용자가 형식을 고르면 그 형식대로 줄인다. 이미 있는 테이블과, 원본의 형식을
    그대로 쓰는 같은 제품 사이의 복사도 전과 같다. 1E100이 필요하면
    매핑에서 `DOUBLE`(SQL Server는 `float`)을 고른다.
  - 원본을 미리 훑지 않는다. 거절은 그 행에 이르러 나온다.
- 원본의 실수는 십진수로 바꿔 보낸다("십진수 열로 옮기는 실수").
- 원본 열의 NOT NULL은 다른 형식과 같은 규칙으로 옮긴다("새 테이블의 NOT NULL").
- 스키마 비교는 전에 앱이 만든 열을 다르다고 보여 준다: H2의 `DOUBLE` 열은 `DECFLOAT | DOUBLE PRECISION`, MySQL과 MariaDB의 `DOUBLE`, SQL Server의 `float` 열도 새 형식과 나란히 나온다. 이미 만든 복사본의 값은 돌아오지 않는다.
- 그대로 둔 것: Agent의 `copyTable`은 소수만 이 대응을 쓴다([ai-agent.md](ai-agent.md) "copyTable이 만드는 수와 시각의 열"). DB2와 Firebird는 서버가 없어 확인하지 못했다.

### Oracle의 INTEGER

- 증상(2026-12-29, 작업 1206): 26.5.1까지의 앱은 Oracle `INTEGER`, `SMALLINT`, `DECIMAL`, `NUMBER(*,0)` 열을 MySQL과 MariaDB에서는 `DOUBLE`, SQL Server에서는 `float`으로 만들었다.
  키 123456789012345678과 123456789012345679가 같은 값이 되었다. 기본 키면 중복으로 멈추고, 다른 열이면 말없이 바뀌었다.
- 원인: 카탈로그는 이 열의 정밀도를 비우고 소수 자릿수 0만 말한다. 앱은 정밀도가 없으면 소수점의 자리가 값마다 다른 `NUMBER`로 보았다. 같은 열을 쿼리로 읽으면 드라이버가
  38자리라고 말해서 쿼리 결과의 복사는 전부터 `NUMERIC(38,0)`이었다.
- 고침: 열이 스스로 자릿수를 말한다(`DBSEntityAttribute.getImpliedPrecision`, `OracleTableColumn`은 38). `DBStructUtils.mapTargetDataType`은 대상의 소수 형식이 그만큼 담을 때
  `NUMERIC(38,0)`으로 만든다. `NUMBER(*,2)`도 같은 길로 `NUMERIC(38,2)`가 된다. 38자리를 담지 못하는 대상(DB2는 31자리, 코드로만 봄)은 전처럼 `DOUBLE`이다.
  - "정밀도가 없고 소수 자릿수가 0"이라는 것만으로는 정하지 않는다. 소수가 있는 수에도 0을 말하는 드라이버가 있다.
  - PostgreSQL `numeric`, H2 `DECFLOAT`, SQLite `NUMERIC`은 그대로다. 38자리보다 긴 값도 받는다.
- Oracle은 이 열에 38자리보다 긴 값도 넣게 해 준다(1E100도 들어간다). MySQL, MariaDB, SQL Server로 가는 복사는 그런 값에서 거절하고 멈춘다. 전에는 약 16자리로 줄여 넣었다.
- 스키마 비교는 전에 앱이 만든 열을 `NUMERIC(38,0) | double`(SQL Server는 `numeric(38,0) | float`)로 보여 준다. 스크립트가 형식을 고쳐도 이미 줄어든 값은 돌아오지 않는다.
- Oracle의 `INTEGER` 식별 열을 스키마 비교로 MySQL이나 MariaDB에 만들 때는 `BIGINT`가 된다([schema-compare.md](schema-compare.md) "소수 형식의 식별 열").
- `NUMBER(*,-2)`처럼 소수 자릿수가 음수인 열은 정밀도 없는 수와 같다(위 "정밀도 없는 수").
- 그대로 둔 것: Agent의 `copyTable`은 소수만 이 대응을 쓴다([ai-agent.md](ai-agent.md) "copyTable이 만드는 수와 시각의 열").

### 도메인과 uuid

- 증상(26.5.1까지, 작업 903의 셋째): PostgreSQL 도메인 열을 다른 종류의 DB로 복사하거나 스키마 비교로 만들면 바탕 형식의 열과 다른 형식이 되었다.

  | 바탕 형식 | 바탕 형식의 열 (MySQL) | 도메인 열 (전) |
  | --- | --- | --- |
  | `numeric(10,2)` | `NUMERIC(10,2)` | `DOUBLE PRECISION` |
  | `bit(4)` | `VARCHAR(4)` | `DOUBLE PRECISION` |
  | `money` | `DECIMAL(23,4)` | `BIGINT` |
  | `date`, `interval` | `DATE`, `VARCHAR(100)` | `TIMESTAMP` |
  | `varchar(50)`, `uuid` | `VARCHAR(50)`, `CHAR(36)` | `LONGTEXT` |
  | `json`, `jsonb`, `xml` | `JSON`, `LONGTEXT` | `LONGBLOB` |

  다른 대상도 같은 모양이었다. H2로 가는 `uuid`는 도메인이 아니어도 `INTERVAL YEAR`(PostgreSQL), `CHARACTER(16)`(SQL Server), 서버가 거절하는 `UUID(36)`(MariaDB)이 되었다.
- 원인: 다른 DB에는 도메인의 이름을 가진 형식이 없다. 그래서 값의 종류만 보고 형식을 골랐다. 길이와 자릿수는 열이 아니라 도메인에 있어 함께 빠졌다.
- 고침
  - `DBSEntityAttribute.getDomainBaseColumn`이 같은 열을 바탕 형식으로 준다. PostgreSQL의 테이블 열(`PostgreTableColumn`)만 구현한다. 도메인의 도메인은 끝의 바탕 형식까지 따라간다.
  - `DBStructUtils.resolveDomain`이 대상이 다른 종류의 DB일 때만 그 열을 쓴다. PostgreSQL끼리는 도메인이 그대로 남는다.
  - 데이터 전송의 최대 형식 길이와, 스키마 비교가 저장된 값이 바뀌는 열을 가려내는 규칙도 도메인을 바탕 형식으로 본다.
  - H2로 가는 `uuid`와 `uniqueidentifier`는 `UUID`다.
- 도메인의 `NOT NULL`, `CHECK`, 기본값은 전처럼 옮기지 않는다.
- **26.5.1까지 만든 복사본은 `numeric` 도메인의 큰 수와 소수가 이미 배정밀도로 줄었을 수 있다.** 그 버전에서는 테이블을 먼저 만들고 그 테이블로 복사한다. PostgreSQL의 쿼리 결과로 복사할 때 `x::numeric(10,2)`처럼
  바탕 형식으로 바꾸어도 된다.

## upstream 대비 변경점

- SWT `data.transfer.ui` 마법사 대신 Swing 마법사(SSMS 단계 구성). 원격 파일 시스템은 이 화면에 없다. 동시에 읽는 테이블 수와 결과 표의 가져온 행은
  2026-12-15에 원본 읽기 설정에 더했다(위 "데이터 전송 남은 이식"). 실행 명령 이벤트 처리기는
  2026-12-15에 출력 단계에 더했다(위 "끝나면 명령 실행"). SWT의 "구성" 링크와 대화상자 대신 출력 단계의 칸이고,
  명령을 기억하지 않는다(SWT 마법사는 노드 설정 전체를 대화상자 설정에 저장해 다음 내보내기에 다시 썼다).
  형식 프로필, 열 고르기, 분할 파일, 원본 읽기 설정은 2026-11-08에 더했다(위 "고급 옵션").
- 테이블 복사의 대상은 트리 대화상자 대신 연결·데이터베이스·스키마 콤보로 고른다. 매핑 저장·불러오기(작업 저장으로 대신)는 없다. 매핑 규칙, 열 값(변환기),
  중복 키 처리는 2026-11-08에, 새 테이블 속성 탭과 기존 테이블 고르기(트리 대신 거르는 목록)는 2026-12-15에 더했다.
- 비우기·다시 만들기를 대상 DDL 탭과 요약에 보이고 Finish에서 한 번 묻는다(SWT는 비우기를 체크할 때 묻고 다시 만들기는 고를 때만).
- 비우기 전에 대상 테이블의 열을 읽어 두는 모델 수정(`DatabaseTransferConsumer`, 위 "비우기 뒤 멈춤").
- `fetchStart`가 실패해도 수신기를 닫고(`DBDDataReceiver.startFetchWorkflow`), 넣기 트랜잭션의 롤백을 알리며, 별도 연결을 끈 넣기 전에 그 세션의 열린 트랜잭션을 묻는
  모델 수정(`DatabaseTransferConsumer`, 위 "취소·실패 때 넣기 트랜잭션"). SWT에도 같은 결함이 있었다.
- 실패한 행을 버리지 않는 일괄 실행과 건너뛰기·복구 뒤 처리(`ExecuteBatchImpl`, `DBSDataManipulator.ExecuteBatch`의 기본 메서드 2개, `DatabaseTransferConsumer`),
  사용자 취소를 오류로 묻지 않음(2026-11-08, 위 "한 행씩 넣기의 다시 시도와 복구", "넣는 중 취소"). SWT에도 같은 결함이 있었다.
- 수동 커밋 넣기의 실행마다 저장점, 실패 뒤 저장점 되돌리기와 트랜잭션을 잃었을 때의 멈춤, 건너뛴 뒤 남은 행 바로 넣기, 중지 뒤 마지막 넣기 안 함,
  롤백 알림의 원본 행 범위(`DatabaseTransferConsumer`, 2026-11-09, 위 "오류가 트랜잭션을 끝내는 DB의 건너뛰기"). SWT에도 같은 결함이 있었다.
- 결과를 모르는 문장을 다시 보내지 않음: 자동 커밋 넣기의 자동 복구 끔과 결과를 모르는 행으로 멈춤, 커밋·대량 로드 중 끊김의 알림, 수동 커밋 넣기는 트랜잭션에
  이번 실행만 있을 때만 복구, 소비자에게 행을 넘긴 원본 읽기를 되풀이하지 않음, 다시 시도의 다시 연결, 여러 행 INSERT의 실패 범위 기록
  (`DatabaseTransferConsumer`, `DatabaseTransferProducer`, `DBExecUtils`, `ExecuteBatchImpl`, `ExecuteBatchWithMultipleInsert`, `DBSDataManipulator.ExecuteBatch`의
  기본 메서드 3개, 2026-11-12, 위 "연결이 끊긴 넣기"). 업스트림과 SWT도 같은 결함이 있다.
- 여러 행 INSERT의 문장당 행 수를 문장의 첫 행부터 셈(`ExecuteBatchWithMultipleInsert`, 2026-12-19, 위 "여러 행 INSERT의 문장당 행 수"). 업스트림과 SWT도
  같은 결함이 있다(마지막 문장이 한 행 더 실음).
- XLSX 내보내기가 머리글을 고정하고 필터·열 너비·인쇄 설정을 넣으며, 날짜 형식을 종류별로 고르고, 15자리가 넘는 정수·소수를 글로 쓴다(2026-12-27, 위 "읽기 좋은 Excel 파일").
  업스트림은 모든 날짜를 `MM/dd/yy`로 쓰고 큰 수의 끝자리를 바꾼다.
- XLSX 내보내기가 32,767자를 넘는 칸을 두 반쪽 문자 사이에서 자르지 않고, 자른 칸을 종류별로 경고 알림으로 알린다(`DataExporterXLSX`, 2026-12-21,
  위 "엑셀 칸 한도"). 머리글 칸과 SQL 시트 칸도 한도를 거친다. 업스트림과 SWT는 반쪽을 남길 수 있고 로그에만 적으며, 긴 열 설명·이름에는 내보내기가
  실패하고 긴 SQL에는 SQL 시트가 빈다.
- 원본 테이블 자신을 대상으로 한 매핑을 막고, 건너뛴 테이블의 파이프는 실행하지 않는다.
- 가져오기 자동 매핑에서 맞는 열이 없는 원본 열은 새 열 만들기가 아니라 건너뛰기.
- 데이터베이스 노드의 원본 목록은 스키마별로 묶어 보이고(SWT는 데이터베이스에서 내보내기를 열 수 없음), 가져오기는 첫 단계에서 대상 테이블(기존 또는 새 테이블)을 고른다.
  여러 스키마의 같은 이름 테이블이 같은 파일·같은 대상 테이블로 가는 것을 막는다.
- 새 테이블의 형식 매핑과 값 바인딩, Oracle 열의 문자 길이 단위를 모델·방언에서 고쳤다(위 "새 테이블의 형식 매핑", SWT에도 적용). 그 밖의 모델 코드 변경은 오류 문구의 대상 이름(`DatabaseMappingContainer.getTargetFullName`, 2026-11-07),
  새 테이블의 기본 키와 NULL 열이 바뀌는 행의 삽입(`DatabaseTransferUtils`, `ExecuteBatchImpl`, 2026-11-07 밤, 위 "남은 매핑과 기본 키")이다. SWT는 새 테이블에 기본 키를 만들지 않았다.

## 확인 (2026-11-06)

- 빌드: `-Pproduct-chromite-swt,product-chromite-swing` BUILD SUCCESS. 새 번들 의존 없음(`MANIFEST.MF` 변경 없음).
- 로컬 Docker DB 세 개(PostgreSQL 17, SQL Server 2022, MariaDB 11)에 `chr_data_transfer` DB를 만들고 `orders`(1,500행: 숫자, 날짜시각, NULL,
  쉼표·큰따옴표·줄바꿈·`=`로 시작하는 글자), `products`(50행, 불리언), 뷰 `v_big_orders`(700행), 빈 `orders_import`를 넣어 Swing 제품에서 확인했다.
  여러 Swing 앱이 동시에 떠 있어 OS 입력으로는 창 활성화가 계속 빼앗겨, 시험용 에이전트(Attach API, 저장소 밖 임시 코드)가 EDT에서 공개 Swing API
  (`doClick`, `setText`, 표 모델)로 메뉴·단추를 누르게 하고 창을 그림으로 저장했다(처음 몇 번은 마우스·키보드로 같은 흐름을 확인).
  - **Export Data (Object Explorer, 4개 객체 한 번에):** PostgreSQL에서 CSV, DbUnit, HTML, JSON, Markdown, Source code(PHP), SQL, TXT, XLSX, XML 10개 형식 모두 성공
    (행 수 1500/0/50/700, XLSX 시트 1,501행 = 머리글 + 1,500). SQL Server·MariaDB에서 CSV, XLSX, JSON, SQL 성공(같은 행 수).
  - **결과 표 Export Data:** 연결 최대 행 수(200)에서 멈춘 표에서 쿼리를 다시 실행해 PostgreSQL 1,200행, SQL Server(`TOP 900`) 900행, MariaDB 1,000행을 XLSX로 내보냄.
    SQL Server `select 1; select 2` 배치의 두 표, `select 1; delete …` 배치의 표, PostgreSQL `SELECT … FOR UPDATE` 표는 메뉴가 꺼지고 도구 설명이 이유를 알림.
  - **Import Data (CSV → `orders_import`):** 세 DB 모두 1,500행, `amount` 합계가 원본과 같고, 원본과 행별로 비교해 1,500행 일치
    (내보낸 CSV의 수식 이스케이프 `'`와 NULL → 빈 문자열은 CSV 기본 설정 그대로). 테이블에 없는 열이 있는 CSV(MariaDB)는 그 열이 `[skip]`이 되고 테이블 구조가 바뀌지 않음,
    빈 숫자 칸은 NULL, 따옴표 안 쉼표 유지.
  - **취소:** 300만 행 테이블 내보내기 중 Cancel → "The transfer was canceled", 진행 중 행 Canceled·다음 행 Canceled, 쓰다 만 파일 삭제.
  - 라이트·다크 테마의 모든 단계 화면.
- 첫 실행에서 찾아 고친 것: 임시 작업 상태 `null`로 인한 NPE(위 "실행"), `GO` 배치 첫 결과 표의 메뉴 켜짐(위 "내보내기"), 오류 문구 칸이 보이지 않던 것, 빈 테이블의 행 수 칸.
- 회귀 테스트는 실행하지 않았다(CLAUDE.md 7번).

### 테이블 복사 (2026-11-06)

- 같은 Docker DB 세 개에 `chr_db_copy`를 만들었다. PostgreSQL `public.customers`(1,500행: 기본 키, `varchar` NOT NULL, NULL 이메일 300개, 불리언, 날짜, 이름 일부에 한글)와
  `public.orders`(1,500행: `serial` 기본 키, `customers` 외래 키, `numeric(12,2)`, `timestamp`, NULL 375개·작은따옴표·쉼표가 든 `text`), 빈 스키마 `copy`,
  MariaDB에는 같은 이름의 기존 테이블(외래 키 포함)에 지울 행 2개씩을 넣었다. 확인 값: 행 수, `sum(amount)`, `count(distinct customer_id)`, `count(distinct name)`,
  `count(email)`, `sum(active)`, NULL 수, 특정 행(한글 이름, 따옴표 글).
  - **PostgreSQL → SQL Server(새 테이블):** Tasks ▸ Copy Tables…, 대상 `chr_db_copy.dbo`, 두 테이블 "새로 만들기", `customers.name`의 대상 형식을 `nvarchar(100)`으로 바꿈
    → DDL 미리 보기에 반영. 두 테이블 1,500행, 모든 확인 값이 원본과 같음(747277.50 / 1500 / 1500 / 1200 / 1000 / NULL 375, 한글 유지).
    "끝나면 대상 테이블 열기"로 쿼리 창 2개가 열리고 `SELECT TOP 1000`이 실행됨.
  - **SQL Server → MariaDB(기존 테이블, 비우기):** 매핑이 자동으로 "기존", 열은 이름으로 대응. TRUNCATE + 참조 무결성 끄기 + 여러 행 INSERT(500) → 비울 테이블 확인 →
    1,500행씩, 지울 행 0, 확인 값 같음, 끝난 뒤 `@@foreign_key_checks = 1`, 외래 키 유지. 영어 화면에서 PostgreSQL → MariaDB로도 같은 결과.
  - **같은 서버 복사(PostgreSQL `public` → `copy`):** Export Data…의 형식 "Database"로. 처음 고른 `public`(원본 스키마)에서는 두 테이블이 원본 자신이라 다음으로 가지 않음.
    `copy`로 바꾸면 "새로 만들기", 복사 후 `id`로 원본과 행별 비교 1,500 / 1,500행 일치. 다시 같은 대상으로 `customers` "삭제 후 다시 만들기"(확인 대화상자, DDL에 `DROP TABLE` + `CREATE TABLE`),
    `orders` "건너뛰기" → 진행 표에 한 행만, `customers` 1,500행, `orders`는 그대로.
  - **취소:** 30만 행 테이블을 SQL Server 새 테이블로 복사하던 중 Cancel → 모델의 Stop/Retry/Skip 질문 → Stop → "The transfer was canceled", 행 Canceled(커밋된 210,000행은 남음).
  - 한국어(OS 기본)·`-nl en`, 라이트·다크 화면.

### 데이터베이스 노드 (2026-11-06)

- 같은 Docker DB 세 개에 `chr_db_node_transfer`를 만들었다. SQL Server `dbo.customers`(1,200행, 한글 이름 120개, NULL 이메일 300개), `dbo.orders`(2,500행),
  `dbo.import_target`(빈 테이블), `sales.regions`(5행, `서울`), `sales.orders`(800행 — `dbo.orders`와 이름이 같음). PostgreSQL은 `public`·`sales`에 같은 테이블과 뷰
  `sales.v_big_orders`(467행), 빈 스키마 `copy_target`. MariaDB는 `customers`·`orders`·`import_target`. 가져올 CSV는 300행(머리글, 쉼표·큰따옴표가 든 이름, 한글 이름 42개, 빈 금액 33개, 금액 합계 50126.25).
  검사는 `docker exec`로 행 수·합계·NULL 수·한글 행.
- **메뉴:** SQL Server·PostgreSQL·MariaDB 데이터베이스 노드에서 세 명령이 켜지고 도구 설명이 데이터베이스용, 백업·복원과 같은 작업 메뉴에 함께 있음.
  데이터베이스가 하나인 PostgreSQL 연결 노드(펼친 뒤)는 켜짐, 데이터베이스가 여럿인 SQL Server 연결과 펼치지 않은 연결은 꺼지고 도구 설명이 쓸 노드를 알림.
  PostgreSQL 스키마 노드는 전과 같음(가져오기 꺼짐, 내보내기·복사 켜짐).
- **내보내기:** SQL Server 데이터베이스에서 `dbo` 2개 + `sales` 1개를 CSV(1201/2501/6줄), `dbo.orders`·`sales.orders`·`sales.regions`를 XLSX(2501/801/6행).
  같은 이름 `orders` 두 개는 기본 패턴에서 출력 단계가 막히고 `${schema}_${table}_${timestamp}`로 바꾸자 `dbo_orders`·`sales_orders` 파일로 나감.
  PostgreSQL 연결 노드에서 `public` 2개 + `sales.regions` + 뷰를 CSV, 데이터베이스 노드에서 3개를 XLSX, MariaDB 데이터베이스에서 3개를 CSV·XLSX(행 수 모두 원본과 같음).
  시스템 스키마 표시를 켜면 SQL Server `INFORMATION_SCHEMA`·`sys`를 그때 읽어 보이고, 끄면 숨겨짐. 테이블이 없는 `db_owner`·`guest` 등은 보이지 않음.
- **테이블 복사:** SQL Server `dbo.customers`·`dbo.orders`·`sales.orders`·`sales.regions` → PostgreSQL `copy_target`: `orders` 두 개가 같은 대상이라 매핑 단계에서 막히고,
  `sales.orders`의 대상을 `sales_orders`로 바꾸자 4개 모두 성공(1200/2500/800/5행, 이메일 900, 합계 781562.50·961200.00, 한글 유지).
  PostgreSQL `public.customers`·`sales.orders`·`sales.regions` → SQL Server `copy_target`: 1200/800/5행, 합계 같음.
  PostgreSQL → MariaDB 새 테이블은 모델 형식 매핑이 `int4`를 `tinyint(4)`로 만들어 `id` 범위 오류가 났다(데이터베이스 노드와 관계없는 기존 모델 동작, 2026-11-07 고침 — 아래 "새 테이블의 형식 매핑").
- **가져오기:** SQL Server 데이터베이스에서 대상 단계로 `dbo.import_target`(기존) → 300행, 금액 267개 합계 50126.25, 한글 42행. `sales`에 새 테이블 `products_new`, 열 탭에서
  `name`을 `nvarchar(100)`, `amount`를 `price`로 바꿈 → DDL 미리 보기와 실제 테이블이 같고 300행. PostgreSQL 기존 `public.import_target` 300행, 이름을 비운 새 테이블은
  `products_2026`으로 만들어짐(300행). MariaDB 기존 `import_target`, 새 `products_new`(금액 형식 `decimal(12,2)`로 바꿈) 모두 300행·합계 같음. 새 테이블이면 테이블 비우기가 꺼짐.
- 한국어(OS 기본)·`-nl en`, 라이트·다크 화면.
- 첫 실행에서 찾아 고친 것: 데이터베이스에서 연 가져오기 생성자가 대상 테이블이 없을 때 NPE, 영어 대상 단계 설명이 잘리던 것(문구를 줄임).

### 새 테이블의 형식 매핑 (2026-11-07)

- 빌드: `-Pproduct-chromite-swt,product-chromite-swing` BUILD SUCCESS(origin/devel `38b6e0c39d` 위).
- 네 Docker DB에 `chr_type_mapping`(PostgreSQL·SQL Server·MariaDB 데이터베이스, Oracle 사용자)과 대상 스키마(`from_pg` 등, MariaDB는 `chr_type_mapping_from_pg` 등,
  Oracle은 `CHR_TM_FROM_PG` 등)를 만들고 위 원본 `type_matrix`를 넣었다. 고치기 전 제품(같은 모델 코드의 이전 빌드)과 고친 빌드에서 같은 시험을 했다.
- 각 쌍은 시험용 에이전트가 Swing 제품의 Tasks ▸ Copy Tables…를 EDT에서 눌러(대상 연결·데이터베이스·스키마 고르기 → 매핑 → "대상 DDL" 탭 읽기 → 마침) 실행했고,
  DDL은 마법사의 "대상 DDL" 탭에서, 데이터는 위 비교기로 확인했다(위 "데이터 확인" 표). 시각대 있는 값의 비교는 JVM 시각대(Asia/Seoul)에서 했다.
- UI는 바뀌지 않아 한국어·영어, 라이트·다크 화면은 다시 찍지 않았다.
- 회귀 테스트는 실행하지 않았다(CLAUDE.md 7번). 영향받을 수 있는 기능: 모든 데이터 전송의 새 테이블·새 열 형식(SWT 포함), `datetimeoffset`·`timestamptz`·Oracle
  `TIMESTAMP WITH TIME ZONE` 값 편집과 바인딩(`OffsetDateTime`/`ZonedDateTime`/`Timestamp`), PostgreSQL `text`·`bytea` 열 DDL의 길이.

### Oracle 대상 복사 (2026-11-07 오후)

- 빌드: `-Pproduct-chromite-swt,product-chromite-swing` BUILD SUCCESS(devel `fe9f9b150f` 위).
- 네 Docker DB에 `chr_oracle_target`(PostgreSQL·SQL Server·MariaDB 데이터베이스, Oracle 사용자 `CHR_ORACLE_TARGET`)과 대상 스키마(`from_pg` 등, MariaDB는
  `chr_oracle_target_from_pg` 등, Oracle은 `CHR_OT_FROM_PG` 등)를 만들고 위 `type_matrix`에 `c_korean_full`, `c_numeric_free`(PostgreSQL)를 더해 넣었다.
  같은 시험(위 "새 테이블의 형식 매핑 (2026-11-07)"의 에이전트·비교기)을 이 작업 전 devel 빌드와 고친 빌드에서 했다(결과는 위 "Oracle 대상과 남은 매핑", "데이터 확인").
- sqlplus로 확인: `CHR_OT_FROM_PG.TYPE_MATRIX`의 문자열 열이 `CHAR_USED = 'C'`, 한글 100자 = 300바이트, `c_double` 1.235E+300, `c_time` `1970-01-01 23:59:58`,
  `c_numeric_free` `NUMBER`(`12345678901234567890.123456789` 그대로).
- Oracle 표 편집: `CHR_ORACLE_TARGET.TYPE_MATRIX`를 "상위 1000개 행 선택"으로 열고 한 행의 `C_DOUBLE`(`BINARY_DOUBLE`)을 `1.5E300`·`-2.5E-300`으로,
  `C_KOREAN_FULL`(`VARCHAR2(100 CHAR)`)을 한글 100자로 바꿔 저장 → sqlplus에서 값과 100자/300바이트 확인 후 원래 값으로 되돌림.
- UI는 바뀌지 않아 한국어·영어, 라이트·다크 화면은 다시 찍지 않았다.
- 회귀 테스트는 실행하지 않았다(CLAUDE.md 7번). 영향받을 수 있는 기능: 다른 데이터 소스의 LOB·이진·JSON 값을 받는 모든 데이터 전송(내용 객체 변환), 시각 문자열을
  받는 `TIMESTAMP` 열, Oracle `BINARY_FLOAT`/`BINARY_DOUBLE` 값 편집, Oracle 문자 길이(`CHAR`) 열의 DDL·표 디자이너의 형식 입력, Oracle `NUMBER` 새 열의 DDL.

### 남은 매핑과 기본 키 (2026-11-07 밤)

- 빌드: `-Pproduct-chromite-swing` BUILD SUCCESS(origin/devel `897c37749e` 위). 시험 작업 공간 사본과 이 빌드로 앱 하나를 띄우고, 같은 프로세스의 시험 에이전트로
  Tasks ▸ Copy Tables…를 EDT에서 눌렀다(OS 입력 없음). 원본: PostgreSQL `postgres.chr_mfb.pk_src`(`code varchar(20)`, `id int`, `flag boolean`, `note text`,
  기본 키 `(code, id)`, NULL 위치가 다른 3행), SQL Server `chr_mfb.dbo.pk_src`(`id int` 기본 키, `flag bit`, `name nvarchar(30)`, 3행), Oracle `CHR_MFB.NUM_SRC`
  (`ID NUMBER(10,0)` 기본 키, `AMOUNT NUMBER(12,2)`, `NAME VARCHAR2(50 CHAR)`, `CODE VARCHAR2(20)`, 2행).
- PostgreSQL → SQL Server(`chr_mfb.from_pg`): 대상 DDL `code nvarchar(20) NOT NULL, id int NOT NULL, flag bit NULL, note nvarchar(MAX) NULL` +
  `ALTER TABLE chr_mfb.from_pg.pk_src ADD PRIMARY KEY (code, id)`, SUCCESS 3행. `sys.key_constraints`에 `PRIMARY_KEY_CONSTRAINT`(`code` 1, `id` 2), 값 `A|1|1|한글`, `B|2|0|NULL`, `C|3|NULL|x`.
  `ExecuteBatchImpl`을 고치기 전 빌드: 같은 복사가 `C` 행에서 오류 245, `B`의 `note`가 `한글`(기본 키 없는 원본 `nopk_src`도 같음).
- SQL Server → PostgreSQL(`chr_mfb_from_mssql`): `id int NOT NULL, flag boolean NULL, name varchar(30) NULL` + `ADD PRIMARY KEY (id)`, SUCCESS 3행.
  `pg_constraint` `pk_src_pkey PRIMARY KEY (id)`, `flag`는 `boolean`(`t`, `f`, NULL).
- Oracle → PostgreSQL(`chr_mfb_from_ora`): `"ID" numeric(10) NOT NULL, "AMOUNT" numeric(12, 2)` + `ADD PRIMARY KEY ("ID")`, SUCCESS 2행.
  `information_schema.columns`에서 `ID numeric` 정밀도 10·소수 자리 0, `num_src_pkey PRIMARY KEY ("ID")`, `1234567890`·`12.34`·`한글이름` 그대로.
- 모델 확인(같은 앱 안에서 부름): `DBStructUtils.mapTargetDataType` — SQL Server `flag bit` → PostgreSQL `boolean`, PostgreSQL `bool` → SQL Server `bit`(그대로),
  Oracle `NUMBER(10,0)` → `numeric(10,0)`. Oracle `NAME VARCHAR2(50 CHAR)` 열을 열 관리자로 복사한 새 열의 DDL `ADD NAME VARCHAR2(50 CHAR) NULL`,
  `CODE VARCHAR2(20)`(바이트)는 `VARCHAR2(20)`. Oracle 방언의 한도: 시험 DB `MAX_STRING_SIZE = STANDARD`라 4000(`system` 연결이 `V$PARAMETER`를 읽음).
  `EXTENDED` 경로는 시험하지 못했다(바꾸면 되돌릴 수 없는 설정이라 바꾸지 않음).
- 대상 테이블·시험 스키마·사용자는 확인 뒤 지웠다. UI 문구는 바뀌지 않아 화면 언어·테마별 그림은 찍지 않았다.
- 회귀 테스트는 실행하지 않았다(CLAUDE.md 7번). 영향받을 수 있는 기능: 새 테이블을 만드는 모든 데이터 전송(기본 키 추가, 키 열 NOT NULL), 행마다 실행하는
  모든 삽입(데이터 전송, `ExecuteBatchImpl`을 쓰는 결과 저장의 INSERT)과 값을 넣은 INSERT 스크립트, PostgreSQL 대상의 `bit` 매핑, Oracle 열 복사, Oracle 대상 문자열 한도.

### 고급 옵션 확인 (2026-11-08)

`-Pproduct-chromite-swing` 빌드를 작업 공간·`CHROMITE_DATA`를 scratch에 둔 앱 하나로 띄우고, 같은 프로세스 안의 시험 코드(Swing API로 칸·단추·표를 다룸,
화면 좌표·전면 창 입력 없음)로 마법사를 진행했다. Docker DB의 `chr_transfer_adv` 데이터베이스(PostgreSQL `public.customers` 1,000행·`"Order Lines"` 300행·`copy.items`·`copy.tags`,
MariaDB `items`·`tags`, SQL Server `dbo.customers`에 지울 행 2개). 한국어(OS 기본)와 `-nl en`.

- **PostgreSQL → SQL Server(한국어):** 원본 읽기 가져오기 크기 500, 매핑 규칙 소문자·밑줄 → `"Order Lines"`가 `order_lines`, 열 `line_amount`·`product_name`
  (DDL 탭 `CREATE TABLE chr_transfer_adv.dbo.order_lines …`). `customers.note`에 상수 `(copied)`, 비우기 → DDL 탭에 `-- 복사하기 전에 chr_transfer_adv.dbo.customers의
  모든 행을 삭제합니다…`. 넣기: 중복 키 콤보는 SQL Server에 변형이 없어 꺼짐, 여러 행 INSERT, 커밋 200, 쿼리 관리자 기록. Finish → "복사 전 행 삭제"(기본 단추·초점 취소)
  → 취소 → 마법사 그대로, 대상 2행 그대로·`order_lines` 없음. 다시 Finish → 삭제하고 복사 → 1,000·300행 성공. 확인: 1,000행, `sum(amount)` 625625.00(원본과 같음),
  `count(email)` 800, `note`는 모두 `(copied)`, 지울 행 0, `고객 10` 한글 유지, `order_lines` 300행·합계 22575.00, 열린 트랜잭션 세션 없음.
  - 고치기 전에는 같은 복사가 "Complete metadata load"에서 멈췄다(위 "비우기 뒤 멈춤").
- **MariaDB → PostgreSQL(한국어):** 구간 읽기(2행씩), 대상 `copy` 스키마. `tags` "삭제 후 다시 만들기" → 확인(취소 기본) → 취소하면 "기존" 그대로, 다시 골라 확인 →
  DDL `DROP TABLE "copy".tags;` + `CREATE TABLE`. `items.price`에 식 `price * 2`, 중복 키일 때 `ON CONFLICT DO UPDATE SET`(목록: 삽입, `ON CONFLICT DO NOTHING`,
  `ON CONFLICT DO UPDATE SET`). 대량 로드를 켜면 중복 키 콤보가 꺼지고, 하나씩 삽입을 켜면 "고유 키를 어기는 행 건너뛰기"가 켜짐. Finish 확인에 다시 만들 테이블 목록.
  결과: `items` 1 `new one` 3.00(기존 행 갱신), 2 `second` 5.00, 3 `세 번째` 7.00, 99 `keep me` 9.99(그대로), `tags` 1 red·2 blue(기존 500 없어짐).
- **내보내기(한국어):**
  - CSV: 시각 형식 `yyyy-MM-dd'T'HHq` → "시각 형식이 올바르지 않습니다"로 다음으로 가지 않음. `yyyy-MM-dd'T'HH`, BOM, 나누기 20,000바이트 → `customers_2026-11-08T09.csv`,
    `_2`…`_5` 다섯 파일, 첫 3바이트 `EF BB BF`, 줄 1,005(머리글 5 + 1,000행).
  - JSON: 열 선택에서 `email`·`note`·`created`를 끔 → "테이블 1개에서 일부 열", 요약 `customers의 열: id, name, amount (3/6)`, 전역 형식 프로필, ZIP →
    `customers.json.zip` 안의 1,000개 객체가 `id`·`name`·`amount`만 가짐.
  - SQL: 가져오기 크기 100, 300행씩 구간 → 파일 1,000행. 진행 표 행 수는 고치기 전 900(마지막 구간 통계 빠짐, 위 모델 수정), 고친 뒤 1,000.
  - `@export {"type": "csv", "consumer": {…"outputTimestampPattern": "yyyyMMdd", "splitOutFiles": true, "maxOutFileSize": 15000}, "producer": {"fetchSize": 250,
    "extractType": "SEGMENTS", "segmentSize": 400, "queryRowCount": false}}`: 마법사의 원본 읽기 칸(250, 구간 켬, 400, 행 수 세기 끔)과 출력 칸(yyyyMMdd, 나누기, 15000)에
    값이 들어감. 결과 `cmd_customers.csv`·`cmd_customers_2.csv` 1,000행.
- **영어(`-nl en`):** PostgreSQL → SQL Server 다시: 매핑 규칙 대화상자, `order_lines`가 기존 테이블이 되어 "Drop and re-create" 확인(기본 Cancel), `customers.name`에 식
  `name + ' (en)'`, 비우기, 하나씩 삽입 + 고유 키 위반 행 건너뛰기. Finish 확인에 두 목록("All rows of these tables are deleted…", "These tables are dropped and created again…").
  결과 1,000행(`고객 10 (en)`), `order_lines` 300행. CSV 내보내기: 열 4/6, `yyyyMMdd`, BOM, 30,000바이트 → `customers_20261108.csv`·`_2` 두 파일.
  - 같은 영어 복사의 첫 실행 한 번은 `customers` 19번째 행에서 SQL Server 오류 "The value is not set for the parameter number 2"(Stop/Retry/Skip 질문)로 멈췄다.
    같은 설정을 두 번 더 실행했을 때와 식 없이·일괄 처리로 나눠 실행했을 때는 모두 성공해 다시 만들지 못했다(아래 "남긴 것"). "고유 키 위반 행 건너뛰기"는 모델이
    행마다 커밋하므로(`DatabaseTransferConsumer.insertBatch`) Stop 때 비우기와 앞 18행은 이미 커밋되어 있었다.
- **작업 저장(#175를 병합한 뒤, 한국어):** MariaDB → PostgreSQL 복사(구간 2행·가져오기 크기 700, `tags` 다시 만들기, `price * 2`, `ON CONFLICT DO UPDATE SET`,
  여러 행 INSERT·값 직접 쓰기·쿼리 관리자 기록)를 작업으로 저장 → 저장 때는 삭제 확인이 나오지 않음 → 데이터베이스 작업 편집으로 다시 열면 모든 칸과 매핑이 그대로
  → Finish에서 다시 만들기 확인(취소 기본) → 같은 결과(`items` 3.00/5.00/7.00/9.99, `tags` 2행). CSV 내보내기 작업(가져오기 크기 333, 행 수 세기 끔, 열 4/6, 시각 형식
  `yyyyMMdd`, 나누기 25,000바이트)도 다시 열면 칸이 그대로이고 두 파일로 1,000행. 전역 형식 프로필은 다시 열면 "원본 연결의 형식"으로 돌아간다(위 "고급 옵션"의 프로필 항목).
- 회귀 테스트는 실행하지 않았다(CLAUDE.md 7번). 영향받을 수 있는 기능: 모든 Export Data·Copy Tables(원본 설정이 새 페이지에서 옴), `@export` 명령, 비우기를 쓰는
  모든 데이터 전송(비우기 전 열 읽기), 구간 읽기의 행 수 통계, 매핑 규칙을 쓰는 연결 설정(같은 키).
- 시험 DB(`chr_transfer_adv` 세 개), 앱 작업 공간·데이터 폴더는 확인 뒤 지웠다.

## 남긴 것

- 결과 표의 쿼리를 다른 DB 테이블로 복사(모델은 지원, 이 마법사에서는 확인하지 않아 "Database"를 두지 않음).
- 테이블 복사의 외래 키 옮기기: 모델에 빈 연결 고리만 있다(위 "외래 키 옮기기"). 매핑은 작업으로 저장한다(2026-11-08:
  [swing-database-tasks.md](swing-database-tasks.md) "데이터 전송 작업").
- 이름 붙인 데이터 형식 프로필을 만드는 화면(내보내기는 있는 프로필을 고르기만 함).
- SQL Server로 하나씩 삽입할 때 한 번 본 "The value is not set for the parameter number 2"(위 "고급 옵션 확인"). 2026-11-08에 같은 설정으로 두 번 더 실행했으나
  다시 만들지 못해 원인을 찾지 못했다(위 "취소·실패 때 넣기 트랜잭션"의 확인).
- ~~복사를 취소할 때 넣기 세션이 열린 트랜잭션을 쥔 채 남는 경우~~ 2026-11-08 고침(위 "취소·실패 때 넣기 트랜잭션").
- ~~넣는 중 취소가 중지/다시 시도/건너뛰기 질문으로 나오는 것, 한 행씩 넣기에서 다시 시도·복구가 실패한 행을 다시 넣지 않는 것(모델, 위 확인에서 봄).~~
  2026-11-08 고침(위 "한 행씩 넣기의 다시 시도와 복구", "넣는 중 취소").
- ~~PostgreSQL 대상에서 수동 커밋 넣기가 실패하면 트랜잭션이 중단되어(25P02) 뒤 행이 모두 실패한다. 이때 모두 건너뛰기를 고르면 뒤 행은 기록만 남고
  커밋 지점의 COMMIT은 서버가 롤백으로 처리한다(PgJDBC 기본은 오류를 내지 않음). 조용히 빠지는 경로라 따로 다뤄야 한다.~~
  2026-11-09 고침(위 "오류가 트랜잭션을 끝내는 DB의 건너뛰기").
- ~~(2026-11-09 확인에서 찾음) 자동 커밋(트랜잭션 끔) + 일괄 처리 넣기에서 연결이 묶음 도중 끊기면, 묶음의 앞 행 일부가 이미 커밋되어 있는데 복구·다시 시도가
  묶음을 처음부터 다시 넣는다(`ExecuteBatchImpl`은 묶음 단위로만 실패 범위를 안다. 끊긴 연결은 행별 결과를 주지 않음). 기본 키가 있으면 키 위반 질문,
  없으면 행이 조용히 두 번 들어간다. 묶음을 다시 넣지 않고 멈출지, 한 행씩 다시 넣을지 정해야 한다(이번 범위 밖).~~
  2026-11-12 고침: 사용자가 "멈추고 알린다"를 골랐다. 결과를 모르는 행은 다시 보내지 않고 그 테이블의 넣기를 멈추며 확실히 쓴 행 수와 결과를 모르는 원본 행
  범위를 알린다. 같은 원인의 다른 경로(한 행씩 넣기, 여러 행 INSERT, 커밋·대량 로드 중 끊김, 수동 커밋 넣기의 앞 행 손실, 원본 연결이 끊긴 뒤 처음부터 다시
  읽기)도 함께 고쳤다(위 "연결이 끊긴 넣기").
- ~~(2026-11-09 확인에서 찾음) SQL Server에서 묶음 도중 세션이 `KILL`되면 첫 오류가 596(S0001)이라 연결 끊김으로 분류되지 않아 자동 복구가 없고, 같은 읽기에서
  복구가 한 번 실패하면(`DBExecUtils`의 `recoveryFailed`) 다시 시도도 다시 연결하지 않는다. 596을 연결 끊김으로 보면 바로 위의 자동 커밋 중복이 자동으로
  일어나므로 함께 정해야 한다(이번 범위 밖).~~ 2026-11-12 고침: 596(과 Altibase 4163)을 그 DB의 분류에서 연결 끊김으로 보고, 다시 시도는 실패한 복구 뒤에도
  다시 연결한다. 자동 커밋 넣기는 위 규칙으로 멈추므로 중복이 생기지 않는다([connection-lifecycle.md](connection-lifecycle.md) "끊긴 세션의 오류 분류", 위 "연결이 끊긴 넣기").
- XLSX 가져오기(모델에 처리기 없음), 여러 파일 한 번에 가져오기. 새 테이블로 가져오기는 데이터베이스 노드에서만 된다(테이블·스키마 노드는 전과 같음).
- 형식 매핑에 남은 것: MariaDB `TIME`의 24시간 넘는 값 → Oracle. (2026-11-07 오후에 Oracle 대상 값 바인딩, MariaDB `uuid`, 바이트 길이,
  정밀도 없는 `numeric`을, 밤에 `bit` → `boolean`, Oracle 열 복사의 길이 단위, `MAX_STRING_SIZE`를 고쳤고 `NUMBER(p,0)` → `numeric(p,0)`을 확인 —
  위 "Oracle 대상과 남은 매핑", "남은 매핑과 기본 키")
- 새 테이블을 만든 뒤의 문장이 실패하면 오류에 실행한 스크립트를 보이고, 이미 만든 빈 테이블은 지우지 않고 남긴다.
- 새 테이블에는 기본 키만 옮긴다. 고유 키·인덱스·외래 키·CHECK, 기본값, 자동 증가(IDENTITY·AUTO_INCREMENT·AUTOINCREMENT)와 생성 열은
  옮기지 않는다. 자동 생성 열의 값을 복사하지 않을 때만 번호 열이 자동 증가가 된다(아래 "번호를 옮기지 않는 새 테이블"). 모든 DB가 같다. 화면은 이것을 따로 알리지 않고, 대상 DDL 탭의 문장에 없는 것으로만 보인다.
- `MAX_STRING_SIZE = EXTENDED` 경로는 시험 DB에서 확인하지 못했다.
- 여러 스키마를 복사할 때 원본 스키마마다 같은 이름의 대상 스키마로 나눠 보내기(모델의 대상 컨테이너가 하나라 다루지 않음).
- 데이터베이스가 여럿인 연결 노드에서 데이터베이스를 고르게 하기(지금은 꺼짐), 펼치지 않은 연결 노드에서 켜기(메타데이터를 EDT에서 읽지 않기 위해 꺼짐).

## 저장된 쿼리가 읽는 DB (2026-12-29, 작업 1241)

- 증상(26.5.1까지): 쿼리를 내보내는 저장된 작업이 "기본값으로 설정"으로 옮긴 다른 DB(PostgreSQL은 다른 스키마)의 같은 이름 테이블을 읽고 "성공"으로 끝났다. 쿼리를 테이블로 복사하는 작업은 그 행을 대상에 썼다.
  예약 실행도 같다. MariaDB, MySQL, SQL Server, PostgreSQL에서 확인했다.
- 원인: 저장된 쿼리에는 자기 창이 없어 연결의 주 세션이 문맥이다.
  - "별도 연결 사용"을 끄면 주 세션이 있는 곳에서 읽었고, 작업에 저장된 DB를 보지 않았다.
  - 켜면 새 세션이 주 세션이 있는 곳에서 시작했고, 저장된 이름만 거기에 덮어썼다. 저장된 DB가 없으면 옮긴 곳에서 읽었다.
  - 열을 고른 작업은 읽기 전에 쿼리를 한 번 실행해 열을 알아낸다(`DTUtils.getAttributes`). 이 실행은 늘 주 세션에서 돌아 다른 테이블의 열을 받았다.
- 이제 쿼리가 자기가 읽는 DB·스키마를 갖는다(`SavedTransferQuery`).

  | 읽는 곳 | 저장된 DB가 있음 | 없음 |
  |---|---|---|
  | 별도 연결 | 새 세션이 저장된 DB·스키마에서 시작 | 새 세션이 연결의 기본값에서 시작. MySQL에서 기본 DB도 없으면 서버가 거절(오류 1046) |
  | 주 세션(별도 연결 끔, 내장 DB) | 세션이 그곳에 있을 때만 읽음 | 세션이 연결의 기본값에 있을 때만 읽음 |

  - 다르면 첫 읽기 전에 거절하고 세션이 있는 곳과 작업이 읽는 곳을 말한다. 사용자의 세션이라 옮기지 않는다. 대상을 만들거나 바꾸기 전에도 본다(`DatabaseTransferProducer.checkTransfer`): 다시 만들 대상
    테이블을 지운 뒤에 거절하면 데이터를 잃는다. 예약 실행은 이 까닭으로 실패한다.
  - 규칙은 SQL 스크립트 작업과 같은 `SessionPlace.findMismatch`다([swing-database-tasks.md](swing-database-tasks.md) "스크립트가 도는 세션과 DB").
  - 작업의 실행 문맥(`taskContext`, SWT가 저장한 것)의 DB·스키마가 있으면 그것이 저장된 곳이다. 전에는 별도 연결을 끄면 사용자의 주 세션을 그곳으로 옮겼다.
- **"기본값으로 설정"을 따라가던 작업은 달라진다.** DB가 저장되지 않은 작업은 이제 연결의 기본 DB를 읽는다. 다른 DB를 읽으려면 그 DB의 쿼리 창에서 결과를 내보내며 작업으로 다시 저장하거나 이름을 `db.table`로 쓴다.
  - 쿼리를 테이블로 복사하는 작업은 이 앱의 마법사가 만들지 않는다(쿼리의 결과에는 대상 "데이터베이스"가 없고, 그런 작업은 마법사로 열리지도 않는다). SWT가 저장한 작업에만 있다. DB가 저장되지 않았으면 연결의 기본 DB를 읽어야 할
    DB로 정한다.
- 원본이 테이블이나 뷰인 작업은 전과 같다: 이름을 DB까지 붙여 읽는다. 넣는 쪽도 대상의 이름을 DB까지 붙인다.
- 쿼리 창의 결과는 여기 들지 않는다. 창의 세션에서 읽고 `SQLQueryDataContainer.checkResultPlace`가 본다(위 "고급 옵션").

## 행 보안이 있는 테이블의 복사 (2027-01-02, 작업 1399)

행 보안이 있는 테이블에서 서버는 로그인이 볼 수 없는 행을 오류 없이 뺀다. 데이터 전송은 행과 열, 키를 옮기고 행 보안은 옮기지 않는다. 그래서 테이블 복사는 두 가지를 말한다.

| 글 | 말하는 때 |
|---|---|
| 행 보안 없이 만드는 새 테이블: … | 새로 만들거나 다시 만드는 대상이고, 원본이나 다시 만들려고 지우는 테이블에 켜진 행 보안이 있을 때 |
| 행 보안이 이 로그인에게 행을 숨길 수 있음: … | 원본의 행 보안이 이 로그인에게 적용될 때 |

- **자리:** 마법사의 요약(복사하기 전), 진행 페이지의 테이블마다의 결과, 저장한 작업의 로그와 결과. 글은 `CopiedRowSecurity`가 만든다.
- **PostgreSQL 계열:** `pg_class.relrowsecurity`와 `row_security_active`. 슈퍼유저, `BYPASSRLS` 역할, `FORCE`가 없는 테이블의 소유자에게는 행 보안이 적용되지 않아 둘째 글이 없다. 이 함수가 없는 서버에는 묻지 않는다.
- **SQL Server:** 켜진 보안 정책의 조건자. 둘째 글은 필터 조건자가 있을 때다. 정책의 함수가 행을 정하므로 관리자에게도 말한다. 정책은 `VIEW DEFINITION`이나 `ALTER ANY SECURITY POLICY` 권한이 있어야 보인다.
  **이 권한이 없는 로그인에게는 두 글이 나오지 않는다.** 행이 숨겨졌는지 알 수 없다는 글을 전송마다 로그에 한 번만 쓴다. 보통 로그인은 대개 이 권한이 없어, 화면에 쓰면 복사할 때마다 보이는 줄이 된다.
- **Oracle:** `ALL_POLICIES`의 켜진 정책(VPD). 둘째 글은 `SELECT`에 적용되는 정책이 있을 때다.
- **비용:** 원본 테이블마다 작은 조회 한두 번이다. 다른 DB에는 아무것도 보내지 않는다. 요약에 쓸 값은 넣기 설정 단계를 떠날 때, 결과에 쓸 값은 대상을 준비하기 전에 읽는다(다시 만드는 대상은 그 뒤에 없다).
- **구조:** 카탈로그를 읽는 `SQLRowSecurity`는 `model.sql`에 둔다. Agent의 `copyTable`도 쓴다([ai-agent.md](ai-agent.md) "copyTable과 행 보안").
- **한계:** 원본이 쿼리이거나 뷰이면 그 안의 테이블은 보지 않는다. 쿼리 창에서 `SET ROLE`로 바꾼 역할은 그 창의 세션에만 있어 여기에는 쓰이지 않는다. 파일로 내보내기는 이 글을 적지 않는다.

## 변경 이력

- 2027-01-02 작업 1477(`chromite/task-1477-lob-length`): Oracle의 `BLOB` 같은 큰 값의 열에 길이를 두지 않음("Oracle의 큰 값과 길이"). `ext.oracle`의 `OracleTableColumn`, `OracleColumnMetaData`, `OracleSQLDialect`, `ext.mssql`의 `SQLServerDialectMssql`, `ext.h2`는 주석만. 새 회귀 테스트는 쓰지 않았고
  기존 테스트는 전체를 실행했다. 영향받을 수 있는 기능: Oracle의 큰 값 열과 쿼리 결과를 다른 DB의 새 테이블로 옮기는 데이터 전송과 스키마 비교, Oracle 열의 상세 창
- 2027-01-02 작업 1457(`chromite/task-1457-csv-line-break-text`): CSV 내보내기가 줄 바꿈을 대신하는 글의 `$`와 역슬래시를 그대로 씀("CSV의 줄 바꿈을 대신하는 글"). `data.transfer`의 `DataExporterCSV`. 새 회귀 테스트는 쓰지 않았고
  기존 테스트는 전체를 실행했다. 영향받을 수 있는 기능: "줄 바꿈 문자"를 정한 CSV 내보내기와 저장된 작업
- 2027-01-02 작업 1456(`chromite/task-1456-expression-source-row`): 열 값의 식과 가상 열이 원본 행을 이름으로 읽음("식이 읽는 원본 행"). `data.transfer`의 `DatabaseTransferConsumer`, `IDataTransferAttributeTransformer`, `DataTransferTransformerExpression`,
  `DTMessages`. 새 회귀 테스트는 쓰지 않았고 기존 테스트는 전체를 실행했다. 영향받을 수 있는 기능: 열 값을 식으로 정한 복사, 가져오기와 저장된 작업, 가상 열이 있는 원본의 복사
- 2027-01-02 작업 1463(`chromite/task-1463-lenient-key`): MySQL과 MariaDB의 `sql_mode`가 strict가 아니어도, 값을 받지 못하는 기본 키 열이 새 테이블에 있으면 첫 행에서 멈춤("번호를 옮기지 않는 새 테이블"). `model`의 `DBSAttributeNumbering`(설명만), `ext.mysql`의
  `MySQLTableColumn`. 새 회귀 테스트는 쓰지 않았고 기존 테스트는 전체를 실행했다. 영향받을 수 있는 기능: strict가 아닌 MySQL과 MariaDB로 새 테이블을 만들면서 자동 생성 열의 값을 옮기지 않는 데이터 전송과 저장된 작업
- 2027-01-02 작업 1436(`chromite/task-1436-insert-ignore-key`): 값을 옮기지 않는 번호 열이 새 테이블에서 값을 꼭 받아야 하면 "중복 키일 때"의 변형을 골라도 첫 행에서 멈춤("번호를 옮기지 않는 새 테이블"). `data.transfer`. 새 회귀 테스트는 쓰지 않았고
  기존 테스트는 전체를 실행했다. 영향받을 수 있는 기능: 새 테이블을 만들면서 이 옵션을 끄고 "중복 키일 때"를 고른 데이터 전송과 저장된 작업
- 2027-01-02 작업 1435(`chromite/task-1435-oracle-identity-type`): 번호를 옮기지 않는 새 테이블에서 소수 형식의 번호 열이 정수 형식이 됨("번호를 옮기지 않는 새 테이블"). `model`, `cmp.simple`, `data.transfer`, `ui.swing`. 새 회귀 테스트는 쓰지 않았고 기존 테스트는 전체를 실행했다.
  영향받을 수 있는 기능: 이 옵션을 끈 데이터 전송과 저장된 작업, 테이블 복사 마법사의 매핑, 식별 열이 있는 테이블의 스키마 비교(규칙의 자리만 옮김)
- 2027-01-02 작업 1424(`chromite/task-1424-serial-results`): PostgreSQL `serial` 열의 쿼리 결과를 새 테이블의 정수 열로 옮김("serial 열의 쿼리 결과"). `ext.postgresql`의 `PostgreColumnMetaData`·`PostgreDialect`, `model`은 주석만.
  회귀 테스트는 실행하지 않았다. 영향받을 수 있는 기능: PostgreSQL과 그 계열의 쿼리 결과의 데이터 전송과 형식 표시
- 2027-01-02 작업 1395(`chromite/task-1395b-h2-sqlite`): H2와 SQLite도 원본과 대상이 됨("번호를 옮기지 않는 새 테이블"). `ext.generic`, `ext.h2`, `ext.sqlite`. 새 회귀 테스트는 쓰지 않았고 기존 테스트는 전체를 실행했다. 영향받을 수 있는 기능: 이 옵션을 끈
  데이터 전송과 저장된 작업, 공통 드라이버를 쓰는 원본
- 2027-01-02 작업 1395(`chromite/task-1395-generated-columns`): 자동 생성 열의 값을 복사하지 않으면 새 테이블의 번호 열이 스스로 번호를 매기고, 할 수 없는 열은 첫 행에서 이유를 말함("번호를 옮기지 않는 새 테이블"). `model`, `data.transfer`, `ext.mssql`, `ext.mysql`, `ext.postgresql`, `ext.oracle`. 새 회귀 테스트는 쓰지 않았고 기존
  테스트는 전체를 실행했다. 영향받을 수 있는 기능: 이 옵션을 끈 데이터 전송과 저장된 작업, 대상 DDL 탭, MySQL·MariaDB의 새 테이블에서 기본 키를 만드는 문장
- 2027-01-02 작업 1407(`chromite/task-1407-wide-decimals`): 대상의 한도보다 긴 십진수 열("대상보다 긴 십진수"). `model`, `data.transfer`, `ext.mssql`, `ext.mysql`, `ext.oracle`. 회귀 테스트는 실행하지 않았다.
  영향받을 수 있는 기능: 다른 제품으로 옮기는 새 테이블의 십진수 열(데이터 옮기기, 스키마 비교, 쿼리 결과의 저장)
- 2027-01-02 작업 1419(`chromite/task-1419-money-doubles`): SQL Server `money`, `smallmoney` 열에 1천만 이상의 실수를 넣을 수 있음("십진수 열로 옮기는 실수"). `ext.mssql`. 회귀 테스트는 실행하지 않았다.
  영향받을 수 있는 기능: `money` 열의 편집과 가져오기, 실수를 `money` 열로 옮기는 데이터 옮기기
- 2027-01-02 작업 1405(`chromite/task-1405-pg-numeric`): SQLite의 정밀도 없는 수의 열이 새 PostgreSQL 테이블에서 `numeric`이 됨("정밀도 없는 수"). `ext.postgresql`, `ext.greenplum`. 회귀 테스트는 실행하지 않았다.
  영향받을 수 있는 기능: 정밀도 없는 소수 열을 PostgreSQL과 그 계열로 옮기는 데이터 옮기기와 스키마 비교, Agent의 `copyTable`이 만드는 소수 열
- 2027-01-02 작업 1413(`chromite/task-1413-decimal-doubles`): 실수를 십진수 열에 그 실수의 가장 짧은 십진수로 저장함("십진수 열로 옮기는 실수"). `model.jdbc`, `ext.mssql`. 회귀 테스트는 실행하지 않았다.
  영향받을 수 있는 기능: 실수를 십진수 열로 옮기는 데이터 옮기기, 모든 JDBC DB의 십진수 열에 쓰는 실수
- 2027-01-02 작업 1404(`chromite/task-1404-oracle-double`): 다른 DB의 정수가 Oracle `FLOAT`·`REAL`·`DOUBLE PRECISION`과 SQL Server `float` 열에 그대로 저장되고, SQLite의 정밀도 없는 `DECIMAL` 열이 새 Oracle 테이블에서
  `NUMBER`가 됨("FLOAT 열로 옮기는 정수", "정밀도 없는 수"). 회귀 테스트는 실행하지 않았다. 영향받을 수 있는 기능: JDBC 형식이 `FLOAT`인 열이 있는 모든 DB의 칸 편집, 데이터 옮기기와 CSV 가져오기, SQLite와 Oracle의 스키마 비교
- 2027-01-02 행 보안이 있는 테이블의 복사(작업 1399, `chromite/task-1399b-copy-notes`): 요약과 결과가 행 보안 없이 만드는 새 테이블과, 행이 숨겨질 수 있는 원본을 말함(위 "행 보안이 있는 테이블의 복사").
  `model.sql`, `data.transfer`, `model.ai.tools`, `ui.swing`. 회귀 테스트는 실행하지 않았다. 영향받을 수 있는 기능: 테이블 복사 마법사, 저장한 복사 작업, Agent의 `copyTable`.
- 2027-01-02 작업 1355(`chromite/task-1355a-spatial-columns`): MySQL과 MariaDB의 새 기하 열도 담지 못하는 H2의 기하를 피할 방법과 함께 거절함("다른 DB의 기하를 옮길 새 열"). `ext.mysql`의 `MySQLGeometryValueHandler`.
  새 회귀 테스트는 쓰지 않았고 기존 테스트는 전체를 실행했다. 영향받을 수 있는 기능: H2의 기하 열을 MySQL과 MariaDB의 새 테이블로 옮기는 데이터 전송.
- 2027-01-02 작업 1355(`chromite/task-1355a-spatial-columns`): 다른 DB의 기하를 옮길 새 열을 기하 형식으로 만들고, 그 형식이 담지 못하는 값을 행과 열, 피할 방법을 말하며 거절함("다른 DB의 기하를 옮길 새 열"). `data.gis`, `data.transfer`, `ext.mssql`, `ext.oracle`, `ext.postgresql`, `ext.h2`.
  새 회귀 테스트는 쓰지 않았고 기존 테스트는 전체를 실행했다. 영향받을 수 있는 기능: 기하 열을 다른 DB의 새 테이블로 옮기는 데이터 전송과 저장된 작업, Schema Compare가 만드는 테이블, SQL Server 기하 열에 넣는 긴 좌표와 빈 글.
- 2027-01-02 작업 1355(`chromite/task-1355c-rowversion`): `rowversion` 열이 있는 테이블을 SQL Server의 새 테이블로 옮김("rowversion의 복사"). `SQLDataTypeConverter`, `DatabaseMappingAttribute`, `SQLServerDialectMssql`, `SQLServerTableBase`, `TransferTools`.
  새 회귀 테스트는 쓰지 않았고 기존 테스트는 전체를 실행했다. 영향받을 수 있는 기능: 계산 열, `rowversion`, identity 열이 있는 SQL Server 테이블로 가는 데이터 전송과 저장된 작업, SQL Server 사이의 `copyTable`.
- 2027-01-02 작업 1356·1380(`chromite/task-1356b-local-zone-target`): 원본 열의 형식이 있어야 아는 순간과 비트를 대상의 처리기가 정함(`DBDCopiedValueHandler`, 위 "원본 열의 형식을 아는 값"). `model`, `data.transfer`, `ext.oracle`, `ext.mssql`, `model.ai.tools`.
  새 회귀 테스트는 쓰지 않았고 기존 테스트는 전체를 실행했다. 영향받을 수 있는 기능: `sql_variant`와 Oracle `WITH LOCAL TIME ZONE`으로 가는 데이터 전송과 저장된 작업, `sql_variant`로 가는 `copyTable`.
- 2027-01-02 작업 1375(`chromite/task-1375-copy-from-timestamp`): Agent의 `copyTable`도 `TIMESTAMP`를 세션의 시간대로 읽음([ai-agent.md](ai-agent.md) "MySQL과 MariaDB의 TIMESTAMP를 복사할 때"). 이 문서에서는 남은 것만 고침.
- 2026-12-30 작업 1355(`chromite/task-1355b-srid-text`): 글자 열에 넣는 기하의 글에 SRID를 적고, 길어진 글이 열에 들어가지 않으면 행과 열을 말하며 거절함("글자 열에 넣는 기하"). `DatabaseTransferConsumer`, `CopiedObjects`.
  새 회귀 테스트는 쓰지 않았고 기존 테스트는 전체를 실행했다(`mvn -B verify`). 영향받을 수 있는 기능: 기하 열을 글자 열로 옮기는 데이터 전송과 저장된 작업, `copyTable`.
- 2026-12-30 작업 1359(`chromite/task-1359-mysql-timestamp-instant`): MySQL과 MariaDB의 `TIMESTAMP`로 옮기거나 거기서 읽은 순간을 세션의 시간대로 바꿈("MySQL과 MariaDB의 TIMESTAMP"). `DBDSessionZone`, `MySQLSessionZone`, `MySQLDataSource`,
  `DatabaseTransferConsumer`, `DatabaseTransferProducer`, `StreamImporterAbstract`, `StreamTransferResultSet`. 새 회귀 테스트는 쓰지 않았고 기존 테스트는 전체를 실행했다(`mvn -B verify`).
  영향받을 수 있는 기능: 원본이나 대상이 MySQL·MariaDB의 `TIMESTAMP` 열인 데이터 전송, 저장된 작업, 가져오기.
- 2026-12-30 작업 1346(`chromite/task-1346-empty-geometries`): MySQL과 MariaDB의 기하 열이 서버에 값이 없는 빈 도형과 NaN·무한대 좌표를 거절함("MySQL과 MariaDB의 기하 열"). WKT로 쓰면 서버가 읽지 못하는 값의 SQL 글은 바이트로 씀. `MySQLGeometryValueHandler`. 회귀 테스트는 실행하지 않았다.
  영향받을 수 있는 기능: MySQL과 MariaDB의 기하 열로 하는 데이터 전송, 저장된 작업, 가져오기, 기하 값을 SQL로 복사하기.
- 2026-12-30 작업 1333(`chromite/task-1333-spatial-and-vector`): MySQL과 MariaDB의 기하 열이 SQL Server의 기하를 옮길 방법과 함께 거절하고("MySQL과 MariaDB의 기하 열"), MariaDB의 `VECTOR` 열로 옮길 수 있음("MariaDB의 VECTOR 열"). `MySQLGeometryValueHandler`, `MySQLValueHandlerProvider`, `plugin.xml`. 회귀 테스트는 실행하지 않았다.
  영향받을 수 있는 기능: MySQL과 MariaDB의 기하 열과 `VECTOR` 열로 하는 데이터 전송과 가져오기, `VECTOR` 값의 표시와 저장.
- 2026-12-30 작업 1335(`chromite/task-1335-mysql-geometry-z`): MySQL과 MariaDB의 기하 열이 Z나 M이 있는 값을 어디서 왔든 거절함("MySQL과 MariaDB의 기하 열"). 전에는 Z와 M이 말없이 빠졌다. `MySQLGeometryValueHandler`. 회귀 테스트는 실행하지 않았다.
  영향받을 수 있는 기능: MySQL과 MariaDB의 기하 열로 하는 데이터 전송, 저장된 작업, 가져오기, 기하 값 읽기.
- 2026-12-30 작업 1330(`chromite/task-1330-mysql-geometry-bytes`): MySQL과 MariaDB의 기하 열이 SRID가 앞에 없는 WKB, 큰 값, SQLite의 WKT를 받음("MySQL과 MariaDB의 기하 열"). `MySQLGeometryValueHandler`. 회귀 테스트는 실행하지 않았다.
  영향받을 수 있는 기능: MySQL과 MariaDB의 기하 열로 하는 데이터 전송과 가져오기, 기하 값 읽기.
- 2026-12-30 작업 1264(`chromite/task-1264-refuse-row-values`): 읽지 못하거나 대상의 값으로 바꾸지 못한 값과 식의 오류에도 건너뛸지 물음("행을 읽을 때 거절하는 값"). `DatabaseTransferConsumer`, `DataTransferTransformerExpression`. 회귀 테스트는 실행하지 않았다.
  영향받을 수 있는 기능: 데이터베이스로 가는 데이터 전송과 가져오기의 오류 처리, 식 변환.
- 2026-12-30 작업 1263(`chromite/task-1263-h2-geometry-oracle`): 다른 DB의 기하와 WKT를 Oracle의 `SDO_GEOMETRY` 열에 저장함("Oracle의 SDO_GEOMETRY 열"). `OracleObjectValueHandler`, `OracleCollectionValueHandler`, 새 `OracleGeometryConverter`. 회귀 테스트는 실행하지 않았다.
  영향받을 수 있는 기능: Oracle로 가는 데이터 전송과 CSV 가져오기의 `SDO_GEOMETRY` 열.
- 2026-12-29 작업 1320(`chromite/task-1320-case-of-quoted-columns`): Redshift, Vertica, BigQuery, Athena에서 대소문자만 다른 두 열을 한 이름으로 봄("대상이 같은 이름으로 보는 두 열"). 네 방언의 `isSameColumnName`. 서버와 회귀 테스트는 실행하지 않았다.
- 2026-12-29 작업 1282(`chromite/task-1282-same-name-columns`): 대상이 한 이름으로 보는 두 열을 대상을 지우기 전에 거절하고, Oracle과 H2에는 둘 다 옮김("대상이 같은 이름으로 보는 두 열"). `SQLDialect`, `DBStructUtils`, 새 인터페이스 `DBSColumnNameComparator`, SQL Server·SQLite·ClickHouse, `DatabaseTransferConsumer`, `DatabaseMappingContainer`. 회귀 테스트는 실행하지 않았다.
- 2026-12-29 작업 1251(`chromite/task-1251-refuse-fraction`): 정수 열로 가는 소수를 거절함("정수 열로 옮기는 소수"). `DatabaseTransferConsumer`, `DBStructUtils`, `WholeNumberColumns`. 회귀 테스트는 실행하지 않았다.
  영향받을 수 있는 기능: 정수 열로 가는 데이터 전송과 CSV 가져오기, 저장한 전송 작업과 예약 실행, PostgreSQL 대량 적재.
- 2026-12-29 작업 1241(`chromite/task-1241-export-place`): 저장된 쿼리를 저장된 DB나 연결의 기본 DB에서만 읽음("저장된 쿼리가 읽는 DB"). 회귀 테스트는 실행하지 않았다. 영향받을 수 있는 기능: 쿼리를 내보내거나
  복사하는 저장된 작업(예약 실행 포함), 단일 연결의 SQL 스크립트 작업(같은 검사를 씀).
- 2026-11-06 최초 작성: Export Data(Object Explorer·결과 표, 모든 스트림 형식), Import Data(CSV → 기존 테이블).
- 2026-11-06 필터·정렬한 결과 표의 Export Data…가 원래 쿼리(모든 행, 원래 순서)를 내보내던 문제: 뷰어가 서버에서 읽은 필터·정렬을 producer에 넘기고,
  표 안에서만 한 정렬은 마법사에 알린다.
- 2026-11-06 꺼진 Export Data…의 도구 설명이 실제 이유(바인딩한 실행 등) 대신 늘 "SELECT 하나인 쿼리만"이던 문제.
- 2026-11-06 테이블 복사: Tasks ▸ Copy Tables…와 Export Data…의 "Database" 대상(`DatabaseCopyPages`, `DatabaseCopyMappings`, `DbCopyMessages`).
- 2026-11-06 데이터베이스 노드: Import Data… / Export Data… / Copy Tables…를 데이터베이스 노드와 데이터베이스가 하나인 연결 노드에서 켬. 스키마별 원본 목록과 시스템 스키마 표시,
  같은 이름 파일·같은 대상 테이블 검사, 가져오기 대상 테이블 고르기와 새 테이블로 가져오기(`DataImportTargetPage`), 메뉴 도구 설명.
- 2026-11-07 새 테이블의 형식 매핑(모델·방언, SWT에도 적용): PostgreSQL `int4`/`int8` → MariaDB `TINYINT`, 다른 DB 문자열 → SQL Server `varchar`(한글 손실) 등을
  JDBC 형식·값 범위와 방언 변환기로 고침(`DBStructUtils`, SQL Server·MySQL·PostgreSQL·Oracle 방언), 시각대 있는 값과 JSON 내용의 바인딩(`JDBCDateTimeValueHandler`,
  `SQLServerDateTimeOffsetHandler`, `TemporalAccessorValueHandler`, `PostgreJSONValueHandler`). 매핑 표와 4×3 복사 확인.
- 2026-11-07 기존 테이블로 보낸 전송의 오류에 대상 이름 대신 `….null`이 나오던 것(`DatabaseMappingContainer.getTargetFullName`, SWT에도 적용).
  [swing-followup-fixes.md](swing-followup-fixes.md) "전송 대상 이름".
- 2026-11-07 Oracle 대상 복사와 남은 매핑(모델·방언, SWT에도 적용): 다른 DB의 내용 객체를 대상 처리기의 내용으로 바꿔 바인딩(`JDBCContentValueHandler`, PostgreSQL `json` → Oracle
  ORA-17004), 텍스트 시각 → `TIMESTAMP`(`JDBCDateTimeValueHandler`, MariaDB → Oracle ORA-01843), `BINARY_FLOAT`/`BINARY_DOUBLE`을 IEEE 값으로 바인딩
  (`OracleBinaryFloatValueHandler`), 다른 DB 문자열 → `VARCHAR2(n CHAR)`/`CHAR(n CHAR)`와 Oracle 열의 문자 길이 단위(`OracleTableColumn`, `OracleSQLDialect`),
  정밀도 없는 소수 → 배정밀도·Oracle `NUMBER`(`DBStructUtils`, `OracleSQLDialect`), MariaDB `uuid` → PostgreSQL `uuid`(`PostgreDialect`). 4×3 복사 다시 확인과 Oracle 표 편집.
- 2026-11-07 `@export` 명령: 조용히 무시되고 다음 쿼리가 실행되던 것을 고침. Swing pragma 처리기 `SqlExportPragma`가 다음 쿼리를 실행하지 않고 형식·옵션을 채운 Export Data 마법사를 연다(`DataExportWizard.openForExportCommand`). 모르는 형식·옵션, SELECT가 아닌 다음 문장은 오류. PostgreSQL(CSV, 구분자 `;`)·SQL Server(JSON)에서 파일 생성 확인. 위 "@export 명령".
- 2026-11-07 남은 매핑과 기본 키(모델·방언, SWT에도 적용): 새 테이블에 원본의 기본 키(`DatabaseTransferUtils`, #39), Oracle 열 복사의 문자 길이 단위
  (`OracleTableColumnManager`, #51), `MAX_STRING_SIZE`에 따른 `VARCHAR2` 한도(`OracleSQLDialect`, #52), 다른 DB의 한 비트 `BIT` → PostgreSQL `boolean`(`PostgreDialect`, #53),
  NULL 열이 바뀌는 행을 행마다 삽입할 때 앞 행의 문장을 쓰던 것(`ExecuteBatchImpl`). `NUMBER(p,0)` → `numeric(p,0)`은 확인만 함.
- 2026-11-08 Query Library가 값을 바인딩한 결과의 Export Data…를 켬: 데이터 컨테이너가 같은 값을 바인딩해 다시 읽음([swing-query-library.md](swing-query-library.md)).
- 2026-11-08 `"D:/exports"`처럼 슬래시를 쓴 Windows 경로가 "File system schema 'D' not recognized"로 실패하던 것을 고침(`DBFFileSystemManager.URI_SCHEME_PREFIX`가 두 글자 이상의 스킴만 받음).
  위 "@export 명령"의 경로 항목 갱신. [model-fixes.md](model-fixes.md) "작은 모델·안전·라이선스 수정".
- 2026-11-08 `MAX_STRING_SIZE` 조회가 `SQLException`만 잡아, 문장을 주지 않는 세션(SQL 파서 시험의 mock)에서 `NullPointerException`이 방언 설정 밖으로 나가
  Oracle 파서 시험 11개가 실패하던 것: 모든 실패를 4000으로(`OracleSQLDialect.readMaxVarchar2Length`). 위 "`MAX_STRING_SIZE`(#52)",
  [regression-tests.md](regression-tests.md) "실행 결과".
- 2026-11-08 쿼리 내보내기의 "행 수 세기"가 동작함: 모델 `SQLQueryDataContainer.countData`가 늘 -1이라 쿼리 결과는 전체 행 수를 몰랐다.
  이제 내보내기 전에 COUNT 쿼리 하나를 더 실행한다(SWT 쿼리 결과와 같음, 옵션을 끄면 실행하지 않음). [swing-grid-navigation.md](swing-grid-navigation.md) "전체 행 수".
- 2026-11-08 세 마법사에 작업으로 저장… 단추, Database Tasks 편집…이 저장된 데이터 전송 작업(SWT 작업 포함)을 마법사로 엶(`chromite/transfer-tasks`,
  [swing-database-tasks.md](swing-database-tasks.md) "데이터 전송 작업"). 복사 단계는 건너뛴 테이블의 파이프를 실행·저장 때만 빼고 되살린다.
- 2026-11-08 고급 옵션(SWT 대조 C-36, C-37): 원본 읽기 설정 단계(`DataTransferExtractPage`), 내보내기의 시각 형식·파일 나누기·데이터 형식 프로필·열 고르기,
  테이블 복사의 중복 키 처리·고유 키 위반 행 건너뛰기·값 직접 쓰기·쿼리 관리자 기록·매핑 규칙·열 값(`DataTransferOptionDialogs`), 비우기를 DDL 탭·요약에 보이고
  Finish에서 비우기와 다시 만들기를 한 번에 묻기. `@export`의 원본·나누기·시각 옵션은 화면 칸으로. 모델: 비우기 전에 대상 열 읽기(`DatabaseTransferConsumer`,
  SQL Server 멈춤), 마지막 구간 통계(`DatabaseTransferProducer`). 위 "고급 옵션".
- 2026-11-08 결과 표의 Export Data: 배치 결과는 그 결과를 만든 SELECT만 다시 실행(첫 결과 집합만이던 제한을 없앰), 문장을 정하지 못한 결과는 끄고 이유를 보임.
  [sql-batch-reread.md](sql-batch-reread.md).
- 2026-11-08 후속 36(`chromite/followups-4`): 취소·실패 때 넣기 연결이 커밋하지 않은 비우기를 쥔 채 남던 것(`DBDDataReceiver.startFetchWorkflow`가 `fetchStart`
  실패 때 `close`를 부르지 않음), 넣기 트랜잭션의 조용한 롤백을 알림으로, 별도 연결을 끈 넣기 전 열린 트랜잭션 질문. 위 "취소·실패 때 넣기 트랜잭션".
- 2026-11-08 후속 29 b·c(`chromite/followups-5`): 실패한 행을 버리지 않는 일괄 실행(`ExecuteBatchImpl`, `ExecuteBatch.skipFailedRows`·`restoreAppliedRows`) —
  다시 시도·자동 복구가 실패한 행부터, 건너뛰기는 그 행만. 사용자 취소로 취소된 넣기 문장은 묻지 않고 취소로 끝냄. 위 "한 행씩 넣기의 다시 시도와 복구", "넣는 중 취소".
- 2026-11-09 후속 30 a·c(`chromite/followups-6`): 수동 커밋 넣기의 실행마다 저장점, 오류가 트랜잭션을 끝내는 DB(PostgreSQL, SQL Server 트리거 오류 등)에서
  건너뛰기가 앞 행을 조용히 잃던 것, 잃었으면 멈추고 원본 행 범위를 알림, 건너뛴 뒤 남은 행이 버려지던 것, 중지 뒤의 마지막 넣기. 일괄 처리 복구 확인과
  남은 결함 2개. 위 "오류가 트랜잭션을 끝내는 DB의 건너뛰기".
- 2026-11-12 앱 변경 #75(`chromite/transfer-lost-connection`): 결과를 모르는 문장은 다시 보내지 않고 멈추며 확실히 쓴 행과 결과를 모르는 행을 알림(사용자 결정).
  자동 커밋 넣기의 복구·다시 시도가 끊긴 묶음을 다시 넣어 키 없는 테이블에 행이 두 번 들어가던 것, 수동 커밋 한 행씩 넣기의 복구가 앞 행을 조용히 잃던 것,
  원본 연결이 끊기면 처음부터 다시 읽어 넣은 행이 두 번 들어가던 것, 복구가 실패한 읽기에서 다시 시도가 다시 연결하지 않던 것. 위 "연결이 끊긴 넣기".
- 2026-11-16 앱 변경 #137(`chromite/result-grid-menu`): 결과 그리드의 Export Data…는 SELECT 하나인 결과에서만 보임(`appliesExportQuery`), "SELECT 하나인 쿼리만"
  도구 설명 문구(`editor_grid_export_data_single`) 삭제. [context-menus.md](context-menus.md) "결과 그리드".
- 2026-11-22 앱 변경 #157(`chromite/queue-data-commands`): 가져오기·테이블 복사의 대상 판단이 모델의 넣기 기능을 물음(`DataTransferObjects.acceptsRows`).
  행을 받지 않는 객체(큐)에는 Import Data…가 숨고 대상 목록에 나오지 않으며 그 이름은 대상 오류가 됨. 위 "행을 받지 않는 객체".
- 2026-11-22 앱 변경 #163(`chromite/shardsphere-stream-completion`): 객체 관리자가 없는 기존 대상에 다시 만들기·새 열을 내지 않고, 잘라내기·지우기를 받지 않는
  대상은 비우지 않음(`isStructureEditable`, `acceptsEmptying`). 위 "구조를 바꿀 수 없는 대상".
- 2026-12-06 앱 변경 266(`chromite/readonly-query-export`): 읽기 전용 연결에서 원본이 쿼리인 내보내기(저장된 작업 포함)가 바꾸는 문장을 보내지 않음
  (`SQLQueryDataContainer.readData`). 위 "내보내기"의 "읽기 전용 연결".
- 2026-12-07 앱 변경 291(`chromite/data-transfer-source-rollback`): 별도 연결을 끈 원본 읽기가 사용자의 수동 커밋 트랜잭션을 롤백하지 않음.
  전에는 행 수 세기가 실패하면(모든 DB), PostgreSQL에서는 내보내기가 끝날 때마다 쿼리 창·기본 세션의 열린 트랜잭션 전체를 묻지 않고 롤백했다.
  위 "원본 읽기 설정 단계", [transactions.md](transactions.md) "데이터 전송 원본의 트랜잭션".
- 2026-12-07 앱 변경 296(`chromite/export-summary-source-session`): "별도 연결"을 끈 요약 줄이 "연결의 기본 세션으로 읽습니다"라 결과 표·`@export`
  (쿼리 창의 세션)에서 틀리던 것을 "별도 연결 없이 읽습니다"로, 키 `summary_extract_main_session` → `summary_extract_no_new_connection`.
  위 "고급 옵션"의 요약 줄. 회귀 테스트는 실행하지 않았다(영향받을 수 있는 기능: 데이터 내보내기·테이블 복사 마법사의 요약).
- 2026-12-07 앱 변경 301(`chromite/transfer-ddl-keeps-user-transaction`): 단일 연결에서 새 대상 테이블의 DDL이 기본 세션을 커밋해 사용자의 열린 트랜잭션을
  묻지 않고 커밋하던 것. 별도 연결이 켜져 있으면 DDL을 새 연결에서, 꺼져 있으면 기존 질문을 DDL 전에. 위 "취소·실패 때 넣기 트랜잭션",
  [transactions.md](transactions.md) "데이터 전송 대상 DDL의 트랜잭션".
- 2026-12-15 앱 변경 #371(`chromite/port-export-command`, SWT 대조 C-38): 내보내기 출력 단계의 끝나면 명령 실행(명령, 작업 폴더), 저장된 작업의 명령을
  칸에 넣음, 출력 단계 스크롤. 예약 동의 지문과 확인 문구에 작업 폴더. 위 "끝나면 명령 실행".
- 2026-12-15 앱 변경 406(`chromite/port-platform-leftovers`, SWT 이식 P18): HTML 형식을 클립보드로 내보내면 HTML과 일반 텍스트 두 형식(일반 텍스트는 전과 같음). 위 "클립보드로 내보낸 HTML".
- 2026-12-15 앱 변경 411(`chromite/port-data-transfer-leftovers`, SWT 대조 C-36·C-37·C-40, 감사 P10): 테이블 복사의 새 테이블 속성 탭과 기존 테이블 고르기,
  결과 표의 가져온 행·선택한 행·열 내보내기, 동시에 읽는 테이블 수와 진행 페이지의 스레드별 행 끝내기, 옵션의 대체 출력 폴더. 외래 키 옮기기는 모델에
  길이 없어 만들지 않음. 위 "데이터 전송 남은 이식".
- 2026-12-15 앱 변경 411 검토: 가져온 행 내보내기가 칸의 값 객체와 이진 칸의 바이트를 씀(bytea·varbinary가 표시 글자로 나가 SQL INSERT가 깨졌음), 동시에 읽다
  실패한 행마다 자기 오류를 보이고 행 수는 넣은 수를 먼저 씀. 트랜잭션·값·실패 경로 확인과 한계(설명 덮어씀, 날짜의 SQL 형식, 동시에 읽을 때 메시지)를 위
  "가져온 행 내보내기", "동시에 읽는 테이블 수", "새 테이블 속성"에 적음.
- 2026-12-16 결함 419(`chromite/data-transfer-description-and-labels`): 테이블 속성에 적은 설명이 원본 주석으로 덮이던 것(모델이 원본 주석을 먼저 넣음),
  좁은 마법사에서 체크 상자 글·보조 설명이 잘리던 것(줄을 바꿈), 출력 페이지의 옆 스크롤, 원본 읽기·로드 설정 페이지가 최소 크기에서 넘치던 것(스크롤), 테이블 매핑의 비우기 체크 상자(단추 위 자기 줄), 매핑 규칙 대화상자의
  잘리던 높이. 위 "새 테이블 속성", "좁은 마법사의 체크 상자 글".
- 2026-12-19 앱 변경 447(P43, D29, `chromite/port-open-results-in-excel`): 결과 표 Open in Excel. 위 "Excel에서 열기".
- 2026-12-19 결함 477(`chromite/defect-477-transfer-conflict-placeholder`): 한 행씩 넣을 때 중복 키 갱신 절이 INSERT가 뺀 identity·serial·AUTO_INCREMENT·생성
  열을 쓰지 않음(충돌한 행의 번호가 바뀌고 ALWAYS identity·생성 열이 있으면 모든 행이 실패했음). 위 "중복 키일 때 갱신". 회귀 테스트는 실행하지 않았다
  (영향받을 수 있는 기능: 테이블 복사·가져오기의 중복 키 처리 중 PostgreSQL DO UPDATE와 MySQL·MariaDB ON DUPLICATE KEY UPDATE).
- 2026-12-19 결함 482(`chromite/defect-482-transfer-multirow-conflict`): 여러 행 INSERT에서도 문장의 어느 행이든 NULL을 보내는 identity·serial·AUTO_INCREMENT·
  `nextval`·생성 열을 중복 키 갱신 절에서 뺌(MySQL에서 충돌한 행의 번호가 새 AUTO_INCREMENT 값으로 바뀌었음). 위 "여러 행 INSERT". 회귀 테스트는 실행하지
  않았다(영향받을 수 있는 기능: 테이블 복사·가져오기의 여러 행 INSERT 중 PostgreSQL DO UPDATE와 MySQL·MariaDB ON DUPLICATE KEY UPDATE).
- 2026-12-19 결함 484(`chromite/defect-484-multirow-batch-size`): 여러 행 INSERT의 문장당 행 수를 그 문장의 첫 행부터 셈(실행의 마지막 행 번호가 문장당 행 수의
  배수이면 마지막 문장이 한 행 더 실었고, SQL Server에서 매개 변수 한도 2100을 넘어 실패했음). 위 "여러 행 INSERT의 문장당 행 수". 회귀 테스트는 실행하지
  않았다(영향받을 수 있는 기능: 테이블 복사·가져오기의 여러 행 INSERT, 그 실패 뒤 다시 시도·건너뛰기와 결과를 모르는 행 범위).
- 2026-12-21 결함 659(`chromite/defect-659-excel-cell-cut-notice`): XLSX 내보내기가 32,767자를 넘는 칸을 두 반쪽 문자 사이에서 자르지 않고, 자른 칸 수와
  첫 칸을 경고 알림으로 알림(전에는 로그에만 적고 반쪽이 `?`로 남을 수 있었음). 위 "엑셀 칸 한도". 회귀 테스트는 실행하지 않았다(영향받을 수 있는 기능:
  내보내기 마법사·저장된 작업·결과 표의 XLSX 내보내기와 Open in Excel).
- 2026-12-21 결함 663(`chromite/defect-663-xlsx-other-cells-limit`): XLSX 내보내기의 머리글 칸(열 이름·설명), SQL 시트 칸, 형식 설정의 글로 쓰는 데이터
  칸도 32,767자 한도로 자르고 알림에 종류별로 셈(전에는 긴 열 설명·이름이 내보내기를 실패시켰고 긴 SQL은 SQL 시트를 말없이 비웠음). 위 "엑셀 칸 한도".
  회귀 테스트는 실행하지 않았다(영향받을 수 있는 기능: XLSX 내보내기의 머리글과 Export SQL 시트, 자른 칸 알림).
- 2026-12-26 결함 729(`chromite/task-729-copy-to-sqlite`): `ALTER TABLE`이 없는 대상(SQLite 등)의 새 테이블은 기본 키를 `CREATE TABLE` 안에 넣고, 키가 없는
  대상에는 키 문장을 만들지 않음(전에는 키 문장이 실패해 빈 테이블만 남고 행이 복사되지 않음). 다른 대상의 문장은 그대로. 위 "남은 매핑과 기본 키". 회귀 테스트는
  실행하지 않았다(영향받을 수 있는 기능: 새 테이블을 만드는 테이블·데이터베이스 복사와 그 저장된 작업, 대상 DDL 탭).
- 2026-12-26 결함 731: 키를 `CREATE TABLE` 안에 넣는 규칙을 Schema Compare와 함께 쓰는 `SQLCreateTableKeys`로 옮김(문장은 그대로).
  [schema-compare.md](schema-compare.md) "ALTER TABLE이 없는 대상의 키"
- 2026-12-26 결함 732(`chromite/task-732-quoted-names-in-copy`): 이름에 대상의 따옴표가 든 새 테이블·열을 만든 뒤 찾음(전에는 "New table … not found in container"로
  멈춰 행이 복사되지 않음). 이름을 벗기는 방언의 공통 메서드를 고쳤다. [model-fixes.md](model-fixes.md) "따옴표가 든 이름 벗기기". 회귀 테스트는 실행하지 않았다.
- 2026-12-26 작업 741(`chromite/task-741-result-place`): 쿼리 결과의 내보내기는 결과가 나온 DB/스키마에서 읽음. 새 연결은 거기서 시작하고(전에는 창이 지금 있는 곳), 창의 세션으로 읽을 때
  세션이 다른 곳에 있으면 거절("고급 옵션", [swing-sql-editor-plus.md](swing-sql-editor-plus.md) "결과가 나온 DB에서만 다시 읽기"). 회귀 테스트는 실행하지 않았다(영향받을 수 있는 기능:
  쿼리 결과의 Export Data).
- 2026-12-27 새 연결 없는 넣기와 내보내기의 저장점이 그 사이 사용자가 같은 세션에서 실행한 문장을 되돌리지 않음(작업 799, `chromite/task-799-own-savepoint-statement`). 회귀 테스트는 실행하지 않았다. 영향받을 수
  있는 기능: 새 연결 없는 넣기와 내보내기
- 2026-12-27 답이 오지 않은 커밋(시간 초과 포함)의 행과 비우기를 롤백했다고 알리지 않음(작업 803, `chromite/task-803-unanswered-commit-model`, [transactions.md](transactions.md) "답이 오지 않은 커밋"). 회귀 테스트는 실행하지
  않았다. 영향받을 수 있는 기능: 데이터 전송의 넣기
- 2026-12-27 대상 테이블을 만들다 취소하면 반만 만든 테이블을 커밋하고 말없이 끝나지 않음(작업 837, `chromite/task-837-designer-cancel`), 위 "대상 테이블을 만들다 취소하면".
  회귀 테스트는 실행하지 않았다. 영향받을 수 있는 기능: 데이터 가져오기와 테이블 복사의 대상 만들기.
- 2026-12-27 작업 885(`chromite/task-885-transfer-column-charset`): MySQL·MariaDB의 새 열이 원본의 문자 집합과 정렬 규칙을 가짐(위 "새 열의 문자 집합과 정렬 규칙"). `data.transfer`.
  회귀 테스트는 실행하지 않았다. 영향받을 수 있는 기능: MySQL·MariaDB로 새 테이블이나 열을 만드는 데이터 옮기기와 저장한 작업.
- 2026-12-27 취소를 누른 전송도 취소가 아닌 오류로 끝났으면 실패, 다 끝난 전송은 성공(작업 883, `chromite/task-883-task-commit-fails`), 위 "취소한 전송의 오류". 회귀 테스트는 실행하지 않았다.
  영향받을 수 있는 기능: 데이터 내보내기·가져오기·테이블 복사의 취소, 저장된 전송 작업의 결과.
- 2026-12-27 작업 887(`chromite/task-887-postgres-type-mapping`): 대상에 대응하는 형식이 없는 `inet`·범위·`sql_variant` 같은 열을 목록의 첫 형식(SQL Server `geometry` 등) 대신
  `varchar(100)`으로 만듦([schema-compare.md](schema-compare.md) "대상에 없는 형식"). `com.seizia.chromite.model`. 회귀 테스트는 실행하지 않았다.
  영향받을 수 있는 기능: 다른 종류 DB로 새 테이블이나 열을 만드는 데이터 옮기기.
- 2026-12-27 작업 892(`chromite/task-892-export-never-looks-complete`): 다 쓴 뒤에만 파일을 바꿔치기하고, 쓰기·값 읽기·폴더·결과 집합 오류를 까닭과 함께 실패로 알림. "실패하면 파일
  삭제"를 지움(위 "실패한 내보내기는 다 된 것처럼 보이지 않음"). `data.transfer`, `data.office`, `ui.swing`. 회귀 테스트는 실행하지 않았다.
- 2026-12-27 자동 커밋 넣기를 취소하면 결과를 모르는 행을 알림, 드라이버의 시간 초과로 끝난 한 행은 다시 시도를 묻지 않고 멈춤(작업 908, `chromite/task-908-transfer-cancel-unknown`),
  위 "자동 커밋 넣기의 취소". 회귀 테스트는 실행하지 않았다. 영향받을 수 있는 기능: "트랜잭션 사용"을 끈 데이터 전송·가져오기의 취소와 삽입 오류.
- 2026-12-27 글 열이나 CSV의 값을 소수 자리가 있는 `DECIMAL` 열에 넣을 때 `Double`로 어림하지 않음(작업 916, `chromite/task-916-decimal-exact`, [swing-grid-editing.md](swing-grid-editing.md) "소수 칸에 친 값").
  회귀 테스트는 실행하지 않았다.
- 2026-12-27 "고유 키를 어기는 행은 건너뛰기"가 고유 키 위반만 건너뛰고 그 수를 알림(작업 915, `chromite/task-915-ignore-duplicates-only`), 위 "고유 키를 어기는 행만 건너뛰기". 회귀 테스트는 실행하지
  않았다. 영향받을 수 있는 기능: 그 옵션을 켠 테이블 복사·가져오기와 저장된 작업, 저장된 전송 작업의 결과 글.
- 2026-12-27 복사·가져오기 마법사가 끝난 행의 메시지 칸에 건너뛴 중복 행의 수를 보임(작업 915, `chromite/task-915-wizard-duplicates`), 위 "고유 키를 어기는 행만 건너뛰기". 회귀 테스트는
  실행하지 않았다. 영향받을 수 있는 기능: 전송 마법사의 진행 표.
- 2026-12-27 Altibase 계열의 고유 키 위반(69720)도 앎(작업 915, `chromite/task-915-altibase-duplicates`), 위 "고유 키를 어기는 행만 건너뛰기". 서버가 없어 확인하지 못함. 회귀 테스트는
  실행하지 않았다. 영향받을 수 있는 기능: Altibase 계열 대상의 넣기에서 고유 키를 어기는 행 건너뛰기.
- 2026-12-27 글 열이나 CSV의 값을 Oracle `FLOAT` 열에 넣을 때 `Float`으로 어림하지 않음(작업 917, `chromite/task-917-oracle-float-exact`, [swing-grid-editing.md](swing-grid-editing.md) "Oracle FLOAT 칸에 친 값").
  회귀 테스트는 실행하지 않았다.
- 2026-12-27 `INSERT IGNORE`처럼 행을 오류 없이 빼는 변형이 넣지 않은 행의 수를 알리고, 이름이 무엇을 더 무시하는지 말함. Oracle에도 변형이 있다고 고침(작업 919,
  `chromite/task-919-insert-ignore-count`), 위 "INSERT 변형이 넣지 않은 행". 회귀 테스트는 실행하지 않았다. 영향받을 수 있는 기능: "중복 키일 때"를 고른 테이블 복사와 저장된 작업, 결과의 SQL 생성
  메뉴의 이름, 데이터 전송 밖에서 같은 일괄 INSERT를 쓰는 기능(수를 세지 않음).
- 2026-12-27 글·`numeric` 열이나 CSV의 아주 크거나 작은 수를 이진 실수 열에 그대로 넣고, 범위를 벗어난 수는 `Infinity`나 0으로 넣지 않고 삽입 오류로 알림(작업 922, `chromite/task-922-binary-float-range`,
  [swing-grid-editing.md](swing-grid-editing.md) "실수 칸의 아주 크거나 작은 수"). 회귀 테스트는 실행하지 않았다.
- 2026-12-27 넣은 행의 수: 드라이버가 답하지 않은 문장과 실패한 자동 커밋 실행에서 남은 행(작업 921, `chromite/task-921-rows-modified-count`), 위 "넣은 행의 수". 회귀 테스트는
  실행하지 않았다. 영향받을 수 있는 기능: 테이블 복사와 파일 가져오기의 행 수, 저장된 작업의 결과 글, 오류 뒤 건너뛰기·다시 시도.
- 2026-12-27 `BIT(n)` 열의 값을 비트로 넣음. MySQL·MariaDB 사이의 복사가 `b'101'`을 101로 바꾸던 문제(작업 932, `chromite/task-932-mysql-bit-string`), 위 "비트 열"
- 2026-12-27 읽기 좋은 Excel 파일(작업 896, `chromite/task-896-readable-excel`): 머리글 고정·필터·열 너비·인쇄 설정, 종류별 날짜 형식, 정확한 수, 행이 없는 결과. 위 "읽기 좋은 Excel 파일".
  회귀 테스트는 실행하지 않았다.
- 2026-12-27 비트 열의 값을 숫자 열에 그 비트의 수로 넣음. 전에는 `b'101'`이 101로 들어갔다(작업 933, `chromite/task-933-bits-into-number`), 위 "비트 열을 숫자 열로". 회귀 테스트는 실행하지 않았다. 영향받을 수 있는 기능: MySQL·MariaDB `BIT(n)`과
  PostgreSQL `bit(n)`·`varbit`에서 숫자·참거짓 열로 가는 데이터 전송, 비트 열이 있는 다른 DB(Altibase는 확인하지 못함)
- 2026-12-27 정수 열에 들어가지 않는 수를 자르지 않음. `NUMERIC` 5000000000이 `INT`에 705032704로 들어갔다(작업 937, `chromite/task-937-integer-overflow`), 위 "정수 열에 들어가지 않는 수". 회귀 테스트는 실행하지 않았다. 영향받을 수 있는 기능: 모든
  DB의 정수·참거짓 열에 쓰는 데이터 전송, CSV 가져오기, 결과 그리드 저장, 필터 값, Agent의 행 쓰기 도구
- 2026-12-28 참거짓 열에 넣는 글자를 서버처럼 읽고 다른 글자는 거절함. CSV의 `1`, `t`, `yes`가 거짓으로 저장되었다(작업 946, `chromite/task-946-boolean-text`), 위 "참거짓 열에 넣는 글자". 회귀 테스트는 실행하지 않았다. 영향받을 수 있는
  기능: `BOOLEAN` 열이 있는 모든 DB의 데이터 전송, CSV 가져오기, 결과 그리드 편집과 필터, PostgreSQL 배열과 복합 값, Agent의 행 쓰기 도구
- 2026-12-28 읽지 못한 값이 앞 행의 값으로 저장되던 것을 거절함(작업 947, `chromite/task-947-unbound-temporal`), 위 "읽지 못한 값이 앞 행의 값이 되던 것". 회귀 테스트는 실행하지 않았다. 영향받을 수 있는
  기능: Oracle 시간대 열의 데이터 전송, CSV 가져오기, 그리드 편집, 기하 값의 전송, PostgreSQL 복합 값의 전송
- 2026-12-28 숫자, 참거짓, 날짜 열이 받을 수 없는 값을 NULL로 넣지 않고 거절하고, Oracle `CLOB` 같은 긴 글자는 글자로 읽음. 빈 글자는 참거짓 열에서 NULL이 됨(작업 949, `chromite/task-949-clob-into-number`), 위 "값이 될 수 없는 것". 회귀 테스트는 실행하지
  않았다. 영향받을 수 있는 기능: 모든 DB의 데이터 전송, CSV 가져오기, 결과 그리드의 읽기, 편집, 필터
- 2026-12-28 숫자 뒤에 다른 글자가 남는 글자를 숫자 열에서 거절함(작업 952, `chromite/task-952-text-after-number`), 위 "숫자 뒤에 남는 글자". 회귀 테스트는 실행하지 않았다. 영향받을 수 있는
  기능: 숫자 열이 있는 모든 DB의 데이터 전송, CSV 가져오기, 결과 그리드 편집과 필터, 숫자 형식 설정
- 2026-12-28 PostgreSQL과 SQLite의 새 열도 원본의 정렬 규칙을 가짐(작업 884, `chromite/task-884-compare-column-collation`), 위 "새 열의 문자 집합과 정렬 규칙". 회귀 테스트는
  실행하지 않았다. 영향받을 수 있는 기능: PostgreSQL끼리, SQLite끼리의 테이블 복사
- 2026-12-28 SQLite의 형식 없는 열을 형식 없이 만들고 그 열의 이진 값을 바이트로 넣음(작업 960, [sqlite-untyped-columns.md](sqlite-untyped-columns.md)). 회귀 테스트는 실행하지 않았다.
- 2026-12-28 SQLite로 보내는 날짜와 시각을 밀리초 대신 글로 씀(작업 969, [sqlite-date-text.md](sqlite-date-text.md)). 회귀 테스트는 실행하지 않았다.
- 2026-12-28 다른 DB의 글 열을 SQLite에서 글 열로 만들고, CLOB과 XML을 글로 저장함(작업 971, [sqlite-type-mapping.md](sqlite-type-mapping.md)). 회귀 테스트는 실행하지 않았다.
- 2026-12-28 "기하 값"(작업 980, `chromite/task-980-geometry-values`): SQLite의 기하를 열이 담은 형식과 바이트 그대로 쓰고, 감싼 NULL을 NULL로 넣고, 객체 이름 대신 거절하며, SQL 글에 기하를 리터럴로 씀.
  회귀 테스트는 실행하지 않았다. 영향받을 수 있는 기능: SQLite·LibSQL·Cloudflare D1의 기하 열, 모든 DB의 글자·숫자·날짜 열로 가는 전송, SQL 생성과 SQL 내보내기
- 2026-12-28 SQL Server 트리거의 결과 뒤에 온 오류를 읽음. 거절된 행이 없는데도 전송이 성공으로 끝났고 행 수도 트리거의 것이었다(작업 959, `chromite/task-959-trigger-answers`), 위 "트리거가 결과를 내는 테이블". 회귀 테스트는 실행하지 않았다. 영향받을 수
  있는 기능: SQL Server(Azure, Fabric, Babelfish 포함)로 보내는 데이터 전송과 CSV 가져오기. 특히 트리거가 있는 테이블과 뷰, 여러 행 INSERT, 값을 글자로 쓰는 INSERT
- 2026-12-28 다른 연결의 JSON, XML, CLOB을 이진 열에 넣을 때 끝이 잘리지 않음(작업 1000, `chromite/task-1000-content-bytes`), 위 "이진 열에 넣는 글". 회귀 테스트는 실행하지 않았다.
  영향받을 수 있는 기능: 모든 DB의 이진 열로 가는 데이터 전송
- 2026-12-28 수를 이진 열과 CLOB에 넣을 때 숫자 글자를 그대로 씀(작업 992, `chromite/task-992-number-digits`), 위 "이진 열과 CLOB에 넣는 수". 회귀 테스트는 실행하지 않았다.
  영향받을 수 있는 기능: 수를 글자 열, 이진 열, CLOB으로 옮기는 데이터 전송. 특히 SQL Server와 Oracle 대상, 지수가 있는 소수
- 2026-12-28 SQL Server `time`과 `datetime2`의 소수 초를 지킴(작업 1001, `chromite/task-1001-exact-times`), [exact-times.md](exact-times.md). 회귀 테스트는 실행하지 않았다. 영향받을 수 있는 기능: `time` 열이 있는 데이터 전송, 값을 글자로 쓰는 `datetime2`
- 2026-12-28 위 "가져온 행"의 한계를 고쳐 씀: PostgreSQL `timestamp`·`timestamptz`는 결함 434부터 소수 초와 오프셋을 다 쓴다(작업 1009). 코드는 바꾸지 않았다.
- 2026-12-28 다른 DB의 글을 모든 대상의 이진 열에 그 글의 바이트로 넣고, PostgreSQL 대량 로드가 `bytea`에 바이트를 넣음(작업 1012, `chromite/task-1012-text-into-binary`), 위 "다른 DB의 글은 글의 바이트".
  회귀 테스트는 실행하지 않았다. 영향받을 수 있는 기능: 글자 열을 이진 열로 옮기는 데이터 전송. 특히 SQL Server와 Oracle `BLOB` 대상, PostgreSQL 대량 로드
- 2026-12-28 길이 없는 문자 열(SQL Server `varchar(MAX)`)의 새 열이 PostgreSQL에서 `varchar(100)`이 아니라 `text`(작업 1054, `chromite/task-1054-invented-length`,
  [schema-compare.md](schema-compare.md) "길이 없는 문자 형식"). 회귀 테스트는 실행하지 않았다.
- 2026-12-28 CSV의 이진 값을 따옴표로 묶고 NULL을 다른 NULL처럼 쓰고, 새 내보내기의 이진 인코딩을 16진수로 함(작업 1007, `chromite/task-1007-binary-csv-export`), 위 "내보낸 이진 값".
  회귀 테스트는 실행하지 않았다. 영향받을 수 있는 기능: 이진 열이 있는 CSV 내보내기, 이진 열이 있는 새 파일 내보내기
- 2026-12-28 SQL 내보내기가 여러 행을 `INSERT ALL`로 넣는 원본(Oracle, YashanDB)에는 행마다 INSERT 하나를 씀(작업 1065, `chromite/task-1065-sql-export-rows`, "SQL 내보내기의 문장당 행 수"). 회귀 테스트는 실행하지 않았다.
  영향받을 수 있는 기능: SQL 내보내기(마법사, 저장된 작업, Chromite Agent)
- 2026-12-28 DbUnit 내보내기가 소수를 값 그대로 씀(작업 1050, 위 "DbUnit 내보내기의 소수"). 회귀 테스트는 실행하지 않았다. 영향받을 수 있는 기능: DbUnit 내보내기
- 2026-12-28 SQLite 글자 열이 선언한 길이의 열로 만들어지고, 선언보다 긴 값은 대상 열에 들어가지 않으면 열 이름과 함께 거절됨(작업 1060, `chromite/task-1060-sqlite-length`,
  [sqlite-text-length.md](sqlite-text-length.md)). 회귀 테스트는 실행하지 않았다.
- 2026-12-28 MySQL·MariaDB가 바꿔 저장할 값을 거절함(작업 1081, `chromite/task-1081-changed-values`, 위 "MySQL·MariaDB가 바꿔 저장하는 값"). 회귀 테스트는
  실행하지 않았다. 영향받을 수 있는 기능: MySQL·MariaDB로 보내는 데이터 전송과 저장된 작업, CSV 가져오기, 그리드 편집, 되돌리기
- 2026-12-28 PostgreSQL의 배열, 복합 값, 도메인, 대량 로드가 서버가 읽는 글을 씀. `bytea[]`, `xml[]`, `money[]`와 대량 로드의 `xml`이 다른 값으로 조용히 저장되었다(작업 1063, `chromite/task-1063-value-text`),
  위 "PostgreSQL 값의 글". 회귀 테스트는 실행하지 않았다. 영향받을 수 있는 기능: PostgreSQL 계열 DB의 데이터 전송과 CSV 가져오기, 배열과 복합 칸의 편집과 값 패널, 도메인 열의 격자, SQL 생성과 SQL 내보내기
- 2026-12-28 PostgreSQL 대량 로드가 짝지은 열만 보내고, 앱이 가진 열 목록을 바꾸지 않음(작업 1063, `chromite/task-1063b-copy-columns`), 위 "대량 로드의 열". 회귀 테스트는 실행하지 않았다.
  영향받을 수 있는 기능: PostgreSQL 계열 DB로 보내는 대량 로드
- 2026-12-28 H2와 SQLite가 글자의 한도를 알리고, 다른 DB의 긴 글자·이진 열이 H2에서 CLOB·BLOB이 됨(작업 1088, `chromite/task-1088-max-type-length`, 위 "최대 형식 길이").
  회귀 테스트는 실행하지 않았다. 영향받을 수 있는 기능: H2와 SQLite로 만드는 새 테이블(데이터 전송, 스키마 비교)
- 2026-12-28 "최대 형식 길이"가 원본의 모델을 바꾸지 않고, 기본값 32767은 제한 없음이 됨(작업 1088, `chromite/task-1088-max-type-length`, 위 "최대 형식 길이"). 회귀 테스트는 실행하지 않았다.
  영향받을 수 있는 기능: 데이터 전송과 저장된 작업이 만드는 새 테이블과 열, CSV를 새 테이블로 가져오기
- 2026-12-28 CSV 가져오기가 고른 인코딩의 글이 아닌 바이트에서 오류로 끝나고, 원본을 읽지 못한 작업은 대상을 바꾸기 전에 끝남. 전에는 글이 U+FFFD로 바뀌어 저장되었다. 파일 읽기 오류 뒤에는 커밋하지 않은 행을 롤백함(작업 1078,
  `chromite/task-1078-import-encoding`), 위 "가져올 파일의 인코딩". 회귀 테스트는 실행하지 않았다. 영향받을 수 있는 기능: CSV 가져오기, 저장된 데이터 전송 작업, 가져오기 마법사의 미리 보기
- 2026-12-28 "SQL Server의 기하 열"(작업 1056, `chromite/task-1056-geometry-save`): `geometry` 열이 든 행을 저장하고 옮김. 다른 DB의 기하는 SRID가 바뀌면 거절함. 회귀 테스트는 실행하지 않았다.
  영향받을 수 있는 기능: SQL Server `geometry`·`geography` 열의 데이터 전송과 저장된 전송 작업, CSV 가져오기, 격자 편집과 행 복제, SQL 생성, 공간 보기.
- 2026-12-28 새 CSV 가져오기의 이스케이프 문자 기본값을 비움. 우리가 내보낸 CSV를 읽지 못하거나 역슬래시 하나를 말없이 잃었다(작업 1069, `chromite/task-1069-csv-escape`), 위 "CSV의 역슬래시".
  회귀 테스트는 실행하지 않았다. 영향받을 수 있는 기능: 새 CSV 가져오기, `\"`를 쓰는 파일(MySQL `INTO OUTFILE`)의 가져오기
- 2026-12-28 아무 코드도 읽지 않던 CSV 내보내기 설정 "문자 이스케이프"를 없앰(작업 1069, `chromite/task-1069-csv-escape`), 위 "CSV의 역슬래시". 내보낸 파일은 바뀌지 않는다. 회귀 테스트는 실행하지 않았다.
- 2026-12-28 대량 로드가 모든 행을 넣거나 하나도 넣지 않음(작업 1096, `chromite/task-1096-copy-file`), 위 "대량 로드의 오류". 오류 앞의 행을 커밋했고, 파일 쓰기 오류 뒤에는 같은 행을 두 번 넣기도 했다.
  회귀 테스트는 실행하지 않았다. 영향받을 수 있는 기능: PostgreSQL 계열 DB로 보내는 대량 로드, CSV 가져오기의 오류 문구
- 2026-12-28 저장된 작업을 고친 마법사의 파일 설정이 새 가져오기와 내보내기의 기본값이 되지 않음(작업 1069, `chromite/task-1069c-task-options`), 위 "CSV의 역슬래시". 회귀 테스트는 실행하지 않았다.
  영향받을 수 있는 기능: 가져오기와 내보내기 마법사가 기억하는 파일 설정
- 2026-12-28 복사한 `varbit`의 빈 비트열이 NULL이 되지 않음. 파일의 빈 칸은 넣는 방식과 관계없이 NULL(작업 1095, `chromite/task-1095-empty-varbit`), 위 "varbit의 빈 비트열". 회귀 테스트는 실행하지 않았다.
  영향받을 수 있는 기능: PostgreSQL 비트 열의 복사, CSV 가져오기, 격자 저장
- 2026-12-28 CSV 가져오기가 바이트의 형식을 말하지 않는 글을 이진 열에 넣지 않고, 대상을 바꾸기 전에 거절함(작업 1007, `chromite/task-1007-unmarked-binary`), 위 "가져온 이진 값". 회귀 테스트는 실행하지 않았다.
  영향받을 수 있는 기능: 이진 열로 가는 CSV 가져오기와 저장된 작업, 데이터 전송의 준비 단계
- 2026-12-28 CSV 가져오기가 이진 열의 값을 파일이 쓴 형식으로 읽음: 16진수 표시와 새 설정 "이진 값"(작업 1007, `chromite/task-1007-binary-import`), 위 "가져온 이진 값". 회귀 테스트는 실행하지 않았다.
  영향받을 수 있는 기능: 이진 열로 가는 CSV 가져오기, 긴 글자를 거절하는 데이터 옮기기(`RefusedValue`)
- 2026-12-28 비트 형식이 바탕인 도메인을 비트 열로 봄. `1010`이 알림 없이 `10`이 되었다(작업 1105, `chromite/task-1105-domain-bits`), 위 "비트 형식이 바탕인 도메인". 회귀 테스트는 실행하지 않았다.
  영향받을 수 있는 기능: PostgreSQL 비트 열과 그 도메인의 데이터 복사
- 2026-12-28 MySQL·MariaDB에서 세션의 `sql_mode`에 달린 값을 거절함(작업 1091, `chromite/task-1091-sql-mode-values`, 위 "sql_mode에 달린 값"). 회귀 테스트는 실행하지 않았다.
  영향받을 수 있는 기능: MySQL·MariaDB로 보내는 데이터 전송과 저장된 작업, CSV 가져오기, 그리드 편집. 묶음 실행(`ExecuteBatchImpl`)은 모든 DB가 쓴다
- 2026-12-28 다른 종류의 DB에 만드는 새 열이 원본의 값을 알림 없이 바꾸지 않음(작업 903, `chromite/task-903-1-silent`, 위 "원본에만 있는 형식"). 회귀 테스트는 실행하지 않았다.
  영향받을 수 있는 기능: 다른 종류 DB 사이의 데이터 전송(새 테이블)과 스키마 비교. 저장한 작업은 사용자가 고른 형식만 저장하고, 나머지는 실행할 때 정한다
- 2026-12-28 다른 종류의 DB에 만드는 새 열이 원본의 값을 거절하지 않음(작업 903, `chromite/task-903-2-refused`, 위 "대상이 거절하던 형식"). 회귀 테스트는 실행하지 않았다.
  영향받을 수 있는 기능: 앞 항목과 같고, Oracle `JSON` 열의 형식 표시(길이 `(8200)`이 없어짐)와 그 열이 있는 테이블의 복사·비교
- 2026-12-28 대상 테이블을 만들다 오류로 멈추면 적용한 문장과 빈 채로 남은 테이블들을 말함(작업 1128, `chromite/task-1128-tables-left`, 위 "대상 테이블을 만들다 취소하면").
  회귀 테스트는 실행하지 않았다. 영향받을 수 있는 기능: 새 테이블을 만드는 데이터 전송과 저장된 작업
- 2026-12-29 Oracle `TIMESTAMP(n)`과 `INTERVAL`의 자릿수를 새 열과 비교, 디자이너가 지킴(작업 1143, `chromite/task-1143-oracle-digits`, 위 "Oracle의 자릿수가 이름 안에 있는 형식").
  회귀 테스트는 실행하지 않았다. 영향받을 수 있는 기능: Oracle과 YashanDB 열의 형식 표시, Oracle이 대상인 데이터 전송과 스키마 비교, 테이블 디자이너
- 2026-12-28 MySQL과 MariaDB에서 파일이나 커밋 구간의 처음 행을 앱이 거절했을 때 건너뛰기가 넣기를 멈추지 않음, 트랜잭션이 없는 테이블은 자동 커밋으로 넣음(작업 1123, `chromite/task-1123-skip-first-rows`), 위 "오류가 트랜잭션을 끝내는 DB의 건너뛰기". 회귀 테스트는 실행하지 않았다.
  영향받을 수 있는 기능: 데이터 전송과 CSV 가져오기의 건너뛰기와 다시 시도, 대상을 비우는 전송, MyISAM 테이블로 보내는 전송
- 2026-12-29 H2의 새 `DECIMAL` 열이 자릿수를 지킴(작업 1151, `chromite/task-1151-h2-decimal`, 위 "H2의 DECIMAL"). 회귀 테스트는 실행하지 않았다.
  영향받을 수 있는 기능: H2가 대상인 테이블 복사와 스키마 비교, H2 테이블 디자이너의 새 열
- 2026-12-29 로드맵 8(`chromite/roadmap8-xlsx-title`): XLSX 내보내기의 제목과 SQL 시트의 내보내기 정보. 위 "제목과 내보내기 정보". 회귀 테스트는 실행하지 않았다. 영향받을 수 있는 기능: 제목이나 "SQL 추출"을 켠 XLSX 내보내기.
- 2026-12-29 로드맵 8(`chromite/roadmap8-workbook`): 결과 표의 내보내기 마법사가 같은 창의 여러 결과를 이름과 함께 받음. 위 "여러 결과 내보내기". 회귀 테스트는 실행하지 않았다. 영향받을 수 있는 기능: 결과 표에서 연 내보내기 마법사, 저장한 내보내기 작업의 편집, 파일 이름의 `${table}`.
- 2026-12-29 Oracle의 `XMLTYPE`, `ANYDATA`와 객체 형식 열이 있는 테이블을 Oracle로 복사함(작업 1152, schema-compare.md "Oracle의 스키마에 속한 형식"). 회귀 테스트는
  실행하지 않았다.
- 2026-12-29 작업 1085(`chromite/task-1085-fetched-rows-sql`): 가져온 행의 SQL 내보내기가 가상 열과 서버가 만드는 열을 INSERT에서 뺌("가져온 행 내보내기"). 회귀 테스트는 실행하지 않았다.
  영향받을 수 있는 기능: 가져온 행과 선택한 행·열의 SQL 내보내기(serial·`AUTO_INCREMENT` 키가 기본으로 빠진다), 가져온 행의 다른 형식.
- 2026-12-29 Oracle 쿼리 결과를 새 테이블로 복사할 때 소수와 자릿수를 지킴(작업 1150, `chromite/task-1150-oracle-query-types`, 위 "Oracle 쿼리 결과의 형식"). 회귀 테스트는
  실행하지 않았다. 영향받을 수 있는 기능: Oracle 쿼리 결과의 복사(대상은 모든 DB), 결과 열의 형식 표시, Oracle 테이블 열의 형식 이름
- 2026-12-29 MySQL·MariaDB 쿼리 결과를 새 테이블로 복사할 때와 MySQL과 TiDB 사이의 테이블 복사에서 소수 초 자릿수를 지킴(작업 1160,
  `chromite/task-1160-mysql-fractions`, 위 "MySQL 쿼리 결과의 소수 초"). 회귀 테스트는 실행하지 않았다. 영향받을 수 있는 기능: MySQL 계열 쿼리 결과의 복사와 형식 표시, MySQL과
  TiDB 사이의 테이블 복사와 스키마 비교
- 2026-12-29 작업 1205(`chromite/fix-grid-excel-export`): 결과 표의 Excel로 내보내기와 Excel에서 열기, 쿼리 기록의 Excel로 내보내기가 26.5.0에서 늘
  실패하던 것을 고침. SQL 시트에 쓸 연결 이름을 세션에서 읽었는데 이 세 내보내기에는 세션이 없다. 이제 열의 데이터 소스에서 읽고, 데이터 소스가 없으면(쿼리 기록) 비운다. 회귀 테스트는 실행하지 않았다. 영향받을 수 있는 기능: 모든 Excel 내보내기
- 2026-12-29 H2의 `TIMESTAMP(9)`, 시간대가 있는 시각, `INTERVAL`, 배열, `ENUM`, `ROW`를 자릿수와 함께 만들고, 다른 DB의 7~9자리 시각을 H2에 그 자릿수로 만듦(작업 1161,
  `chromite/task-1161-h2-digits`, 위 "H2의 자릿수가 이름 안에 있는 형식"). 회귀 테스트는 실행하지 않았다. 영향받을 수 있는 기능: H2 열의 형식 표시와 테이블 디자이너, H2를 대상으로 하는 복사와
  스키마 비교
- 2026-12-29 작업 1169(`chromite/task-1169-export-server-made`): SQL 내보내기가 SQL Server와 Oracle에서도 서버가 만드는 열을 빼고, 여러 테이블을 읽는 쿼리에서는 모든 DB에서 씀(위 "SQL 내보내기가 빼는 열").
  회귀 테스트는 실행하지 않았다. 영향받을 수 있는 기능: SQL 형식 내보내기(쿼리를 다시 실행, 가져온 행)
- 2026-12-29 작업 1182(`chromite/task-1182-export-column-names`): SQL 내보내기가 쿼리의 테이블에 넣을 때 별칭이 아니라 테이블 열의 이름을 씀(위 "SQL 내보내기의 열 이름").
  회귀 테스트는 실행하지 않았다. 영향받을 수 있는 기능: SQL 형식 내보내기(별칭이 있는 쿼리, 같은 열을 두 번 읽는 쿼리)
- 2026-12-29 작업 1181(`chromite/task-1181-oracle-php-literals`): Oracle SQL 내보내기의 BLOB과 INTERVAL, PHP 내보내기의 이진 값·문자열·변수 이름(위 "Oracle SQL 내보내기의 BLOB과 INTERVAL",
  "PHP 내보내기의 문자열"). 회귀 테스트는 실행하지 않았다. 영향받을 수 있는 기능: Oracle의 SQL 형식 내보내기, 소스 코드(PHP) 형식 내보내기, Oracle 결과의 SQL 생성
- 2026-12-29 작업 1190(`chromite/task-1190-unread-values`): 가져온 행의 SQL 내보내기가 표가 읽지 않은 LOB의 화면 글을 값으로 쓰지 않고, 마법사가 읽지 않은 값의 수를 알림. 표에서 고친 LOB는
  그 값으로 나감("가져온 행 내보내기"의 "읽지 않은 값"). 회귀 테스트는 실행하지 않았다. 영향받을 수 있는 기능: 가져온 행과 선택한 행·열의 모든 형식 내보내기, 표의 "SQL INSERT로 복사"와 "SQL IN 목록",
  전송 결과의 글
- 2026-12-29 작업 1086(`chromite/task-1086-dbunit-timetz`): DbUnit 내보내기가 시간대가 있는 시각을 DbUnit이 읽는 글로 씀(위 "DbUnit 내보내기의 시간대가 있는 시각").
  회귀 테스트는 실행하지 않았다. 영향받을 수 있는 기능: DbUnit 내보내기
- 2026-12-29 MySQL 계열 서버 사이의 새 열이 원본의 형식을 그대로 갖게 하고, 쿼리 결과의 부호 없는 `DECIMAL`이 소수를 잃지 않게 함. TiDB의 `YEAR`는 수(작업 1179,
  `chromite/task-1179-mysql-family-types`, 위 "MySQL 계열 서버 사이의 형식"). 회귀 테스트는 실행하지 않았다. 영향받을 수 있는 기능: MySQL 계열 쿼리 결과의 복사, TiDB·OceanBase와 주고받는
  테이블 복사와 스키마 비교, TiDB 그리드의 `YEAR` 열
- 2026-12-29 PostgreSQL 도메인 열이 다른 종류의 DB에서 바탕 형식의 열과 같은 형식이 됨. H2로 가는 uuid는 `UUID`(작업 903, `chromite/task-903-3-domains`, 위 "도메인과 uuid").
  회귀 테스트는 실행하지 않았다. 영향받을 수 있는 기능: PostgreSQL에서 다른 DB로 가는 복사와 스키마 비교, H2의 `UUID` 열
- 2026-12-29 소수 열이 `Infinity`를 받음(작업 914, `chromite/task-914-unscaled-numbers`, 위 "소수 열의 Infinity"). 회귀 테스트는 실행하지 않았다. 영향받을 수 있는 기능: 소수 열의 칸 편집, 붙여 넣기,
  CSV 가져오기, 데이터 전송
- 2026-12-29 새 열에 원본의 길이와 자릿수를 옮기는 곳을 `DBStructUtils.copyDigits` 하나로 함(작업 914, `chromite/task-914-unscaled-numbers`). 데이터 옮기기와 스키마 비교가 같은 코드를 따로 갖고 있었다. 동작은
  바뀌지 않는다. 회귀 테스트는 실행하지 않았다
- 2026-12-29 H2 `DECFLOAT`이 새 테이블에서 소수를 잃지 않게 하고, 정밀도 없는 `numeric`과 `NUMBER`를 H2에서 `DECFLOAT`으로 만듦(작업 914, `chromite/task-914-unscaled-numbers`, 위 "정밀도 없는 수").
  MySQL, MariaDB, SQL Server는 아직 약 16자리만 담는다. 회귀 테스트는 실행하지 않았다. 영향받을 수 있는 기능: H2와 주고받는 테이블 복사와 스키마 비교, DB2·Firebird의 `DECFLOAT` 열
- 2026-12-29 작업 1197(`chromite/task-1197-unread-quick-exports`): 표 메뉴의 CSV·Excel 내보내기와 Excel에서 열기가 읽지 않은 LOB의 칸 수를 알림("가져온 행 내보내기"의 "읽지 않은 값").
  회귀 테스트는 실행하지 않았다. 영향받을 수 있는 기능: 표 메뉴의 CSV·Excel 내보내기, Excel에서 열기, 쿼리 기록 내보내기, 데이터 내보내기 마법사의 결과 알림
- 2026-12-29 Oracle `INTEGER`와 `NUMBER(*,s)` 열을 MySQL, MariaDB, SQL Server에서 `DOUBLE` 대신 38자리 소수 형식으로 만듦(작업 1206, `chromite/task-1206-oracle-integer`, 위 "Oracle의 INTEGER").
  회귀 테스트는 실행하지 않았다. 영향받을 수 있는 기능: Oracle에서 다른 DB로 가는 테이블 복사와 스키마 비교
- 2026-12-29 PostgreSQL의 배열과 복합 값이 글자 열에 서버의 글로 저장됨. 앱이 만든 글이 저장되었다(작업 1199, `chromite/task-1199-array-text`), 위 "글자 열에 넣는 배열과 복합 값". 회귀 테스트는 실행하지 않았다.
  영향받을 수 있는 기능: 데이터 옮기기와 붙여넣기의 글자 열, PostgreSQL 복합 값의 격자 글, 배열과 복합 값의 SQL 생성과 내보내기.
- 2026-12-29 데이터 전송이 원본의 NULL을 기본값이 있는 열에도 NULL로 넣음(작업 1191, `chromite/task-1191-transfer-null`, 위 "기본값이 있는 열의 NULL"). 회귀 테스트는 실행하지 않았다. 영향받을 수
  있는 기능: 모든 DB로의 테이블·쿼리 복사와 파일 가져오기, 저장된 전송 작업, 고유 키가 겹칠 때 갱신, 트리거가 있는 SQL Server 테이블로 보내기, 값을 글로 쓰는 INSERT

## SQL Server 열의 성질 (2026-12-29, 작업 1076)

- 새 SQL Server 테이블은 원본 열의 `MASKED`, `SPARSE`, `ROWGUIDCOL`, XML 스키마 컬렉션을 받는다([mssql-schema-ddl.md](mssql-schema-ddl.md) "열의 성질"). 26.5.1까지는 말없이 빠졌다.
- 암호화한 열(`ENCRYPTED`)에서 만든 새 SQL Server 열은 암호화하지 않고, 만드는 문장에 주석이 붙는다([mssql-schema-ddl.md](mssql-schema-ddl.md) "암호화한 열"). 암호화한 값의 전송은 시험하지 않았다.
- 시스템 버전 관리 테이블에서 만든 새 테이블은 보통 테이블이다([mssql-schema-ddl.md](mssql-schema-ddl.md) "시스템 버전 관리 테이블"). 이력은 옮기지 않는다.
- 다른 제품의 새 테이블은 가림이 없어, 가린 열의 값이 그대로 보인다. 마법사는 따로 알리지 않는다.
- 열 집합(`COLUMN_SET`)은 새 테이블에 쓰지 않는다. 열 집합이 있으면 `SELECT *`가 희소 열 대신 XML 하나를 돌려주고 한 `INSERT`가 둘을 함께 쓸 수 없다. XML을 거친 값은 실수의 마지막 자리와 `xml` 안의 공백을 잃는다.
- 원본 테이블에 열 집합이 있으면 다른 테이블로 옮길 때 희소 열을 하나씩 읽고 열 집합의 XML 열은 옮기지 않는다(아래 "결과에 없는 원본 열"). 표와 파일 내보내기는 서버가 `SELECT *`에 주는 대로 XML 열 하나를 보인다.

- 2026-12-29 작업 1076(`chromite/task-1076-column-attributes`). 회귀 테스트는 실행하지 않았다. 영향받을 수 있는 기능: SQL Server에서 SQL Server로 가는 데이터 전송의 새 테이블.
- 2026-12-29 읽지 못한 큰 값이 있으면 옮기기, SQL 생성, SQL 내보내기가 멈춤. NULL이나 `[CLOB]`이 저장되었다(작업 1020, `chromite/task-1020-unread-values`, 위 "읽지 못한 큰 값"). 회귀 테스트는 실행하지 않았다.
  영향받을 수 있는 기능: 큰 값이 있는 데이터 옮기기와 SQL 내보내기, 결과의 SQL 생성, 변경 스크립트 미리 보기, 트리거가 있는 테이블의 저장, 값으로 거르기, 자동 완성의 값 제안
- 2026-12-29 UTF-8 글이 아닌 이진 값을 글자 열에 넣을 때 거절함. 모르는 바이트가 말없이 U+FFFD로 저장되었다(작업 1013, `chromite/task-1013-bytes-as-text`, 위 "글자 열에 넣는 이진 값"). 회귀 테스트는 실행하지 않았다.
  영향받을 수 있는 기능: 이진 열을 글자 열로 옮기는 테이블·쿼리 복사와 저장된 전송 작업, 같은 연결 안의 큰 이진 값 복사, 행 건너뛰기와 대량 로드
- 2026-12-29 여러 행 INSERT를 쓰지 않는 대상이면 그 선택을 끄고 까닭을 알림(작업 1075, `chromite/task-1075-multi-row-page`, 위 "여러 행 INSERT를 쓰지 않는 대상"). 회귀 테스트는 실행하지 않았다. 영향받을 수
  있는 기능: 테이블 복사와 파일 가져오기의 넣기 설정과 요약, 저장된 전송 작업을 열고 저장하기
- 2026-12-29 여러 행 INSERT를 받지 않는 DB(Firebird, SAP HANA, Sybase, Netezza, 2008 전의 SQL Server)의 SQL 내보내기가 행마다 문장 하나를 씀(작업 1075, `chromite/task-1075-sql-export-single-row`, 위 "SQL
  내보내기의 문장당 행 수"). 회귀 테스트는 실행하지 않았다. 영향받을 수 있는 기능: 그 DB들과 SQL Server의 SQL 내보내기, `SQLDialect.MultiValueInsertMode`를 읽는 테이블 복사와 가져오기
- 2026-12-29 H2의 `TIME WITH TIME ZONE`이 저장된 오프셋과 자릿수로 옮겨짐(작업 1214, [bc-dates.md](bc-dates.md) "H2"). 회귀 테스트는 실행하지 않았다.
- 2026-12-29 작업 1209(`chromite/task-1209-cut-values-in-files`): 표 메뉴의 CSV·Excel 내보내기와 Excel에서 열기가 표에서 잘려 보이는 값을 전부 씀("가져온 행 내보내기"의 "잘린 글"). `abab...`이 값처럼 파일에 쓰였다.
  회귀 테스트는 실행하지 않았다. 영향받을 수 있는 기능: 표 메뉴의 CSV·Excel 내보내기, Excel에서 열기, 가져온 행 내보내기, LOB 복사, 처리기가 없는 이진 값을 보이는 곳
- 2026-12-29 작업 1209(`chromite/task-1209-short-binary-hex`): 표 메뉴의 CSV·Excel 내보내기와 Excel에서 열기가 짧은 이진 값도 `0x…`로 씀("잘린 글"). 회귀 테스트는 실행하지 않았다. 영향받을 수 있는 기능: 이진 열이 있는 그 파일들, 표에서 고친 이진 값이 있는 가져온 행 내보내기

## 새 테이블의 NOT NULL (2026-12-29, 작업 1230)

26.5.1까지는 대상 형식에 길이나 자릿수가 있으면 NOT NULL이 말없이 빠졌고, 그런 것이 없으면 쿼리의 열에도 붙었다. 드라이버가 쿼리의 열에 대해 알리는 것은 아래 테이블의
것이어서, `LEFT JOIN`의 결과처럼 NULL이 있는 행에서 전송이 멈췄다. 지금은 형식이 아니라 원본의 종류로 정한다(`DatabaseTransferUtils.isNotNullCopied`).

| 원본 | 새 테이블의 열 |
|---|---|
| 테이블 | 원본 열이 NOT NULL이면 NOT NULL |
| 뷰, 쿼리 | NULL을 받음. 뷰도 쿼리라서 열의 NOT NULL을 믿을 수 없다 |
| 테이블 → Oracle, 글자와 LOB 열 | NULL을 받음. Oracle은 빈 글자를 NULL로 저장하므로, 다른 제품의 NOT NULL 열에 있는 빈 글자를 거절한다. Oracle 원본이면 NOT NULL |
| PostgreSQL의 외부 테이블(`DBPForeignObject`) | NULL을 받음. 서버는 외부 테이블의 NOT NULL을 확인하지 않는다 |
| 매핑에 변환기(NULL로 설정, 상수, 식)가 있는 열 | NULL을 받음. 변환한 값은 NULL일 수 있다 |
| 기본 키의 열 | 언제나 NOT NULL |

- 이미 있는 테이블에 더하는 새 열은 NULL을 받는다. 있던 행에는 값이 없어 서버가 NOT NULL을 거절한다.
- PostgreSQL의 `serial` 열에는 NULL을 쓰지 않는다(`PostgreTableColumnManager`). 형식이 스스로 NOT NULL이고, 함께 쓰면 서버가 거절한다. 테이블 디자이너에서 NOT NULL을 끈 `serial` 열을
  더할 때다. 쿼리의 `serial` 열은 정수 열이 된다(아래 "serial 열의 쿼리 결과").
- 쿼리로 만드는 새 테이블에는 주석을 달지 않는다(테이블과 뷰의 주석은 아래 "새 테이블의 주석"). 26.5.1까지는 앱 안의 글 "SQL Query"가 주석이 되었다(작업 1234, `getSourceDescription`).
- MySQL의 날짜 `0000-00-00`은 NOT NULL과 관계없이 옮겨지지 않는다. 글자 그대로 보내고 대상 서버가 거절한다(PostgreSQL 22008, strict 모드의 MySQL 1292).
- 확인(시험 서버와 SQLite 파일): PostgreSQL, SQL Server, MySQL, MariaDB의 테이블(정수, `numeric(9,2)`, `varchar(20)`, 긴 글자, 이진, 소수 자리가 있는 시각, NULL을 받는 열)을 같은 제품과
  Oracle, SQL Server, PostgreSQL, SQLite의 새 테이블로. 빈 글자와 빈 이진 값을 Oracle로. PostgreSQL과 SQL Server의 쿼리, MySQL의 뷰, PostgreSQL의 `LEFT JOIN`.
- 원본 테이블에 NULL이 있는데 NOT NULL로 보이면 대상이 그 행을 거절한다. PostgreSQL 18의 `NOT NULL … NOT VALID`는 전부터 있던 NULL을 그대로 두고, 모델은 이것을 읽지 않는다. SQL Server,
  Greenplum, Redshift의 외부 테이블은 모델에 공통의 표시가 없어 보통 테이블로 본다.
- 확인하지 않은 것: Oracle 원본, H2와 그 밖의 대상, 디자이너의 `serial` 열, 외부 테이블의 행(대상의 정의만 확인).
- 2026-12-29 작업 1230(`chromite/task-1230-transfer-not-null`). 회귀 테스트는 실행하지 않았다. 영향받을 수 있는 기능: 새 테이블을 만드는 모든 복사와 파일 가져오기,
  PostgreSQL 테이블 디자이너와 스키마 비교의 `serial` 열

## serial 열의 쿼리 결과 (2027-01-02, 작업 1424)

PostgreSQL의 `serial`은 형식이 아니라 "정수, NOT NULL, 스스로 번호를 매김"을 함께 쓰는 열의 선언이다. 쿼리의 결과 열에는 정수만 있고, 바깥 조인이나 `ROLLUP`의 결과에는 NULL도 있다.
26.6.0까지 그런 열로 만든 새 테이블의 열도 `serial`이었다. NULL은 1부터 세는 번호가 되어 들어갔고 오류는 없었다.

| 원본 열 | 새 PostgreSQL 테이블의 열, 26.6.0까지 | 지금 |
|---|---|---|
| 쿼리의 `serial`, `identity` 열 | `serial`, `serial4`나 `int4 NULL` | `int4 NULL` |
| 쿼리의 `smallserial`, `bigserial` 열 | `smallserial`, `bigserial` | `int2 NULL`, `int8 NULL` |
| 테이블의 `serial4` 열 | `serial4 NOT NULL` | 같음 |

- **드라이버의 형식.** pgjdbc는 시퀀스에서 값을 얻는 열(`identity`도)의 형식 이름을 `serial`, `smallserial`, `bigserial`로 준다. `PostgreColumnMetaData.getTypeName`이 정수 형식으로 읽는다.
  테이블의 열로 이어지지 않은 결과 열은 그리드에도 정수 형식으로 보인다.
- **이어진 열.** 테이블의 `serial` 열로 이어진 결과 열은 그 열의 형식을 쓴다. 새 열의 형식만 `PostgreDialect.getCopiedType`이 정수로 정한다. 테이블을 옮길 때와 테이블의 DDL, 스키마 비교는 전과 같다.
- **Agent의 `copyTable`.** 원본이 테이블이므로 `createTarget`은 전과 같이 드라이버가 준 `serial`로 열을 만들고, 그 열은 번호를 매긴다(`identity` 열도 `serial`이 된다). 그 카운터가 복사한 번호보다 뒤처지면 답이 알린다([ai-agent.md](ai-agent.md) "넣은 번호와 카운터"). 이 도구는 결과 열이 아니라 드라이버의
  메타데이터를 읽고, 거기에는 이름을 바꾸지 않았다.
- "자동 생성 열(ID, serial)의 값 복사"를 끈 쿼리에서는 테이블의 `serial` 열로 이어진 열만 전처럼 `serial4`가 되어 번호를 매긴다. 이어지지 않은 열은 쿼리의 `identity` 열처럼 빈 정수 열이 된다.
- 확인(PostgreSQL 17): `serial`, `smallserial`, `bigserial`, `identity` 열이 있는 테이블의 `LEFT JOIN`(하위 쿼리로 감싼 것도), `ROLLUP`, `UNION ALL`, 테이블 복사, `copyTable`, 스키마 비교, 그리드의 편집과
  SQL 생성. 다른 대상은 MySQL, MariaDB, SQL Server, H2, SQLite. Greenplum, Redshift 같은 계열 서버는 확인하지 않았다.

## 새 테이블의 주석 (2026-12-29, 작업 1258)

데이터 전송이 만드는 새 테이블은 원본 테이블과 열의 주석을 받는다. 26.5.1까지는 Oracle이 양쪽에서, MySQL과 MariaDB가 원본일 때 빠졌다.

- **Oracle로 옮길 때:** 테이블의 주석이 말없이 사라졌다. `OracleTableManager`가 `COMMENT ON TABLE`을 "comment" 속성이 바뀐 명령에만 썼는데, 전송(`transferComment`)은 테이블에 주석을
  바로 넣는다. 이제 새 테이블에 주석이 있으면 쓴다. 열의 주석은 전부터 이렇게 썼다. 매핑의 테이블 속성에서 주석을 바꾸거나 비우면 전처럼 그 값이 이긴다.
- **Oracle에서 옮길 때:** 앱에서 주석을 아직 보지 않은 테이블이면 테이블과 열의 주석이 모두 빠졌다. 모델은 주석을 처음 볼 때 읽는데(`DBPObjectWithLazyDescription`), 전송은 읽은 것만 보았다.
  이제 `DatabaseTransferUtils.getSourceDescription`이 서버에서 읽는다. Vertica도 같은 방식이다.
- **MySQL과 MariaDB에서 옮길 때:** 같은 까닭으로 테이블의 주석이 빠졌다(열의 주석은 열과 함께 읽는다). `MySQLTable`도 이제 `DBPObjectWithLazyDescription`이다. 그래서 ER 다이어그램에서
  설명을 보일 때도 읽는다.
- SQLite에는 주석이 없어 옮기지 않는다.
- 서버가 주석 읽기를 거절하면 주석 없이 옮기고, 객체의 이름과 이유를 로그에 경고로 남긴다(작업의 로그에도 보인다). MySQL 계열의 일부 서버는 테이블의 상태를 묻는 질의에 답하지 않을 수 있는데,
  주석 때문에 예약한 복사가 멈추면 안 된다. 주석은 메타데이터 세션에서 읽어 옮기는 세션에는 영향이 없다.
- 확인하지 않은 것: Vertica, H2, 뷰의 주석(코드 경로는 같다).
- 2026-12-29 작업 1258(`chromite/task-1258-transfer-comments`). 회귀 테스트는 실행하지 않았다. 영향받을 수 있는 기능: 새 테이블을 만드는 데이터 전송, Oracle에서 테이블 만들기, MySQL의 ER 다이어그램.

## 번호를 옮기지 않는 새 테이블 (2027-01-02, 작업 1395)

- 증상(26.6.0까지): "자동 생성 열(ID, serial)의 값 복사"를 끄고 IDENTITY나 AUTO_INCREMENT 열이 있는 테이블을 새 테이블로 옮기면 모든 행이 거절되었다(SQL Server 515, MySQL·MariaDB 1364, PostgreSQL 23502,
  Oracle ORA-01400, H2 23502, SQLite 19). 같은 제품끼리도, 다시 만드는 테이블도 같았다.
- 원인: 새 열은 원본의 NOT NULL을 받고 번호를 매기는 성질은 받지 않는다. 값도 보내지 않으므로 서버가 넣을 것이 없었다.
- 이제 이 옵션이 꺼져 있고 원본 열이 NOT NULL인 번호 열이면 **새 테이블의 열이 스스로 번호를 매긴다**. 1부터 1씩이고, 문장이 준 번호도 받는다(BY DEFAULT). 원본의 시작 값과 간격은 쓰지 않는다. 옵션이 켜져 있으면 전과 같이 값만 옮기고 번호 열로 만들지 않는다.
- 새 번호는 원본의 번호와 다르므로 **함께 복사한 다른 테이블의 외래 키 값과 맞지 않는다.** 참조하는 테이블도 옮길 때는 옵션을 켠다.

| 대상 | 새 열 | 번호 열이 되는 조건 |
|---|---|---|
| SQL Server | `IDENTITY(1,1)` | 정수, 소수 자리가 없는 `decimal`·`numeric`. 테이블에 하나 |
| MySQL, MariaDB | `AUTO_INCREMENT` | 정수. 기본 키의 첫 열. 테이블에 하나 |
| PostgreSQL 10 이상 | `GENERATED BY DEFAULT AS IDENTITY` | `smallint`, `integer`, `bigint`. 여러 열도 된다 |
| Oracle 12.1 이상 | `GENERATED BY DEFAULT AS IDENTITY` | `NUMBER`, `FLOAT`. 테이블에 하나 |
| H2 | `AUTO_INCREMENT` | 소수 자리가 없는 수. 여러 열도 된다 |
| SQLite | `INTEGER`. `AUTOINCREMENT`는 쓰지 않는다 | 정수. 기본 키의 하나뿐인 열 |

- 조건에 맞지 않는 열과, 값을 꼭 받아야 하는 계산 열(SQL Server의 `PERSISTED NOT NULL` 등)은 **첫 행에서 멈추고** 열 이름과 피할 방법을 말한다(`DatabaseTransferConsumer.findColumnWithoutValues`). 방법은 옵션을 켜기, 매핑에서 열을 건너뛰기, 번호 열이면 정수
  형식으로 바꾸기다. 전에는 서버의 오류만 보였다.
  - 테이블을 만들기 전에 거절하지 않는다. 행이 없는 원본은 전부터 빈 테이블이 되었고, 구조만 옮기는 데 쓸 수 있다.
  - 이 전송이 만든 테이블에서만 멈춘다. 있던 테이블에는 값을 넣는 트리거가 있을 수 있어 서버에 맡긴다.
  - "중복 키일 때"의 INSERT 변형을 골라도(2027-01-02, 작업 1436, `isLeftToServer`), MySQL과 MariaDB의 `sql_mode`가 strict가 아니어도(작업 1463, `MySQLTableColumn.isValueNeeded`) 멈춘다. 26.6.0까지는 아래와 같이 행을 오류 없이 잃었다.

    | 대상과 변형 | 값을 주지 않은 NOT NULL 열 | 이제 |
    |---|---|---|
    | MySQL·MariaDB, 열이 기본 키에 있음 | | 모드, 변형, "고유 키를 어기는 행은 건너뛰기"와 관계없이 첫 행에서 멈춤 |
    | – `INSERT IGNORE` | 모든 행에 0. 키가 같아진 행은 첫 행만 남는다 | |
    | – strict, 그 밖의 INSERT | 서버가 거절(1364) | |
    | – strict가 아님, `INSERT` | 모든 행에 0. 키가 같아진 둘째 행이 중복 키 오류. "고유 키를 어기는 행은 건너뛰기"를 켜면 오류 없이 첫 행만 남는다 | |
    | – strict가 아님, `REPLACE INTO`, `ON DUPLICATE KEY UPDATE` | 모든 행에 0. 키가 같아진 행은 마지막 행만 남는다 | |
    | MySQL·MariaDB, 열이 기본 키에 없음 | strict가 아니거나 `INSERT IGNORE`이면 모든 행이 0으로 남고, 아니면 서버가 거절 | 그대로. 변형 없는 INSERT를 서버가 거절할 행은 앱이 먼저 멈춤 |
    | SQLite `INSERT OR IGNORE` | 기본 키와 관계없이 모든 행을 건너뛴다 | 첫 행에서 멈춤 |
    | SQLite `INSERT OR REPLACE`, PostgreSQL `ON CONFLICT`, Oracle 힌트 | 서버가 거절 | 앱이 먼저 멈춤 |

    여러 열의 기본 키에서 다른 열이 행을 가르면 0이어도 잃는 행이 없지만 그때도 멈춘다. 다른 열의 값이 겹치는지는 모든 행을 읽어야 알 수 있고, 번호 열이 키에 있는 것은 대개 그것이 겹치기 때문이다. strict 모드에서도 늘 거절된다.
- 소수 형식의 번호 열(2027-01-02, 작업 1435): Oracle의 번호 열은 모두 `NUMBER`라서 새 열이 소수 형식이 되고, 위 조건에 맞지 않아 모든 행이 거절되었다. 이제 번호를 매겨야 하는 열의 형식을 대상이 번호로 받지 않으면 **매핑이 정수 형식을 보이고** 그대로 만든다
  (`DatabaseMappingAttribute.getNumberingType`). 규칙은 스키마 비교와 같은 것을 쓴다(`DBStructUtils.getNumberingType`, [schema-compare.md](schema-compare.md) "소수 형식의 식별 열").

  | 대상 | 소수 자리가 없는 원본(`NUMBER(9)`) | 자릿수를 정하지 않은 원본(`NUMBER`) | 키 조건 |
  |---|---|---|---|
  | PostgreSQL | `BIGINT` | `BIGINT` | 없음 |
  | MySQL, MariaDB | `BIGINT` | `BIGINT` | 기본 키의 첫 열. 아니면 전처럼 소수 형식이고 첫 행에서 멈춘다 |
  | SQL Server | 그대로(`numeric(9,0)`) | `BIGINT`. 전에는 `decimal(38,18)` | 없음 |
  | SQLite | `INTEGER` | `INTEGER` | 기본 키의 하나뿐인 열. 원본이 정수 형식일 때도 `INTEGER`로 보인다 |
  | H2, Oracle | 그대로 | 그대로 | 없음 |

  - 옵션을 켜면 전과 같은 형식이다. 옵션은 매핑 다음 단계에 있으므로, 바꾼 뒤 매핑으로 돌아가면 형식과 대상 DDL이 옵션을 따른다.
  - 사용자가 고른 형식은 바꾸지 않는다. 저장된 작업도 고른 형식만 갖고 있으므로 실행할 때의 옵션으로 정한다. 형식 칸을 열기만 하고 바꾸지 않은 것은 고른 것이 아니다.
  - 소수 자리가 있는 번호 열(`NUMBER(9,2)`)과 `FLOAT`는 그대로다. 첫 행에서 멈추고, 매핑에서 정수 형식을 고르면 된다. 고른 정수 열이 원본의 소수 자릿수를 받아 SQL Server와 H2에서 번호 열이 되지 못하던 것도 고쳤다(`DatabaseTransferUtils.isIntegerType`). 번호를 매기지 않는 열의 자릿수는 그대로다.
  - 기본 키에 달린 형식은 화면 스레드에서 키를 읽지 않도록 매핑을 정할 때 키를 읽어 둔다(`DatabaseMappingContainer.getKeyPlace`).
- MySQL과 MariaDB는 키가 없는 AUTO_INCREMENT를 거절한다. 그래서 이 열이 있으면 기본 키를 나중에 더하지 않고 `CREATE TABLE` 안에 쓴다(`isKeyNeededForNumbering`).
- SQLite는 형식 이름이 정확히 `INTEGER`이고 혼자 기본 키인 열에만 번호를 매긴다. 그래서 매핑의 `INT`나 `BIGINT`를 `INTEGER`로 쓴다. SQLite의 정수는 모두 8바이트까지 담으므로 담는 값은 같다.
- 공통 드라이버(`GenericTableColumn`)는 원본의 번호 열은 알려 주지만 새 열은 H2와 SQLite만 만든다. 다른 서버의 절과 조건은 확인하지 못했다. 그 서버로 옮기면 전처럼 서버의 오류가 보인다.
- 구조: 번호 열을 만드는 절과 조건은 드라이버의 열이 안다(`DBSAttributeNumbering`: `isNumbering`, `startNumbering`, `isValueNeeded`). `isAutoGenerated`는 계산 열과 `rowversion`에서도 참이라 쓰지 않는다. `DatabaseTransferUtils.startNumbering`은 기본 키에서의 자리와 이미
  번호 열이 있는지만 알려 준다. 대상 DDL 탭도 같은 문장을 보인다.
- 저장된 작업도 같다. 대상을 다시 만드는 작업이 이 옵션을 끄고 있었다면 전에는 모든 행이 실패했고, 이제 실행할 때마다 1부터 번호를 매긴다.
- 그대로인 것: 쿼리와 뷰(열의 NOT NULL을 받지 않으므로 그 열이 NULL이 된다), NULL을 받는 계산 열과 기본값이 `nextval(…)`인 PostgreSQL 열(NULL이 된다), 기존 테이블에 행을 더하는 전송. MySQL과 MariaDB의 생성 열,
  Oracle의 가상 열은 자동 생성 열로 보지 않아 옵션과 관계없이 값을 옮긴다.
- 확인(시험 서버): SQL Server, MySQL, PostgreSQL, Oracle, H2, SQLite 사이의 모든 방향과 MariaDB 대상. 옵션을 켬과 끔, 새 테이블과 다시 만드는 테이블, 같은 대상에 두 번째 실행(번호가 이어진다), 여러 열의 키, 키가 없는 테이블, 식별 열이 둘인 테이블, 빈 원본, 계산 열, 빈 `sql_mode`, 대량 로드.
  MariaDB는 여러 행을 한 번에 넣은 뒤 번호를 건너뛸 수 있다(1, 2 다음에 4).
- 확인하지 않은 것: YashanDB와 PostgreSQL 호환 서버(절을 몰라 번호 열로 만들지 않는다), Oracle 12.1 전, PostgreSQL 10 전.

## 저장한 작업이 모르는 열 (2026-12-29, 작업 1256)

저장한 전송·가져오기 작업은 원본에 새 열이 생기면 대상 테이블에도 그 열을 만들었다(26.5.1까지). 혼자 도는 작업이 사용자가 보지 못한 변경을 대상에 했다.
이제 매핑에 없는 원본 열은 건너뛰고, 작업의 결과와 실행 로그에 `작업의 매핑에 없어 옮기지 않은 원본 열: 테이블.열, …`을 적는다(원본이 쿼리면 `열 → 대상 테이블`). 실행은 성공이다. 손으로, 예약으로, 작업 그룹에서 돌 때 모두 같다.

| 경우 | 하는 일 |
|---|---|
| 대상 테이블이 있고 같은 이름의 열이 없음 | 건너뛰고 알림 |
| 대상 테이블에 같은 이름의 열이 있음 | 전과 같이 이름으로 이어 옮김. 테이블을 바꾸지 않는다 |
| 대상을 만들거나 다시 만드는 작업 | 새 열도 들어감. "만들기" 작업도 두 번째부터는 테이블이 이미 있으므로 건너뛰고 알린다 |
| 사용자가 "만들기"로 이은 열, "건너뛰기"로 둔 열 | 매핑대로. 건너뛴 열은 알리지 않는다 |
| 원본에서 사라진 열, 이름이 바뀐 열 | 아무것도 쓰지 않고 거절함(아래 "원본에서 사라진 열") |

- 마법사는 전과 같다. 저장한 복사 작업을 열면 새 열이 "만들기"로 보이고, 사용자가 확인하고 실행하면 더한다. 가져오기 작업을 열면 대상에 없는 열은 "건너뛰기"로 보인다.
  작업이 새 열을 옮기게 하려면 이렇게 열어 잇고 다시 저장한다.
- 구조: `DatabaseMappingContainer.loadSettings`가 저장한 매핑에 없는 열을 기억하고, 작업의 실행(`DTTaskHandlerTransfer.executeTask`)만 `skipUnknownAttributes`를 부른다.
- 옛 버전의 작업도 구별한다: 건너뛴 열도 `mappingType: skip`으로 저장되어 있어, 파일에 이름이 없는 열은 저장할 때 원본에 없던 열이다. 예외는 둘이다.
  Oracle의 `INVISIBLE` 열은 26.5.1까지 저장되지 않았으므로 전부터 있던 열도 모르는 열로 알린다. 열의 매핑이 아예 없는 파일은 모든 열을 모르는 열로 보아, 이름이 같은 열만 옮기고 나머지를 알린다.
- 앱이 원본의 열 목록을 읽어 둔 뒤 다른 세션이 열을 더하면 행을 읽을 때에야 드러난다. 이때도 건너뛰고 알린다. 전에는 "Can't find target attribute"로 실패했다.
  대상에 같은 이름의 열이 있어도 그 실행에서는 옮기지 않는다. 원본을 새로 고치거나 다시 연결하면 잇는다. 대상을 만드는 작업은 전과 같이 실패한다.
- 헤더가 없는 CSV는 열을 자리로 잇는다. 대상에 그 자리의 열이 있으면 옮기고, 없으면 건너뛰고 알린다.

## 원본에서 사라진 열 (2026-12-29, 작업 1302)

저장한 작업이 옮기는 열이 원본에서 지워지면 그 열은 말없이 빠지고 대상에는 기본값이나 NULL이 들어갔다. 작업은 성공이라고 했다(26.5.1까지).
이제 저장한 매핑이 옮기는("이미 있음", "만들기") 열이 원본에 없으면 작업이 실패하고, 테이블과 열의 이름을 말한다. 건너뛰기로 둔 열은 보지 않는다. 손으로, 예약으로, 작업 그룹에서 돌 때 모두 같다.

- 쓰기, 비우기(TRUNCATE), 만들기, 다시 만들기 전에 멈춘다. 테이블이 여럿이면 하나만 그래도 어느 테이블에도 쓰지 않는다.
- 이름이 바뀐 열이면 옛 이름으로 거절하고, 매핑에 없는 새 이름을 함께 적는다. 앱은 둘을 잇지 않는다. 같은 열인지 알 수 없다.
- 이름은 대소문자를 가리지 않고 잇는다. 원본에 그 이름의 다른 열이 따로 매핑되어 있으면 사라진 것이다(`v`와 `"V"`가 있던 테이블에서 `v`를 지움).
- 앱의 열 목록이 옛것일 수 있으므로 거절하기 전에 원본 테이블을 한 번 새로 고친다. 열이 돌아와 있으면 매핑을 다시 읽고 옮긴다.
- 거꾸로 앱이 열 목록을 읽은 뒤에 지워진 열은 행을 읽을 때 드러난다("결과에 없는 원본 열"). 저장한 작업은 테이블이 여럿이거나 대상을 만들 때 첫 테이블을 건드리기 전에 원본 테이블마다 한 행을 읽어 확인한다.
  원본이 쿼리이면 두 번 실행하지 않으려고 이 확인은 하지 않는다.
  큰 테이블에서도 한 행만 읽도록 첫 행부터 한 행이라고 말한다(작업 1350). 시작 행을 비우면(-1) 제한을 쿼리에 넣는 MariaDB, MySQL, ClickHouse 등에 `LIMIT -1, 1`이 가서 확인이 실패한다.
- CSV도 같다. 헤더가 없으면 자리로 잇기 때문에 열이 줄어든 파일에서 뒤쪽 열이 없다고 한다. 내용이 없는 파일은 아래 "내용이 없는 파일".
- 앱이 매핑에서 빼는 열(SQL Server의 열 집합)은 옛 작업의 파일에 있어도 사라진 것이 아니다. 문서 원본(MongoDB 등)은 보지 않는다.
- 마법사는 묻거나 막지 않는다. 저장한 작업을 열면 사라진 열은 매핑에 보일 수 없으므로 매핑 화면의 안내 아래에 이름을 한 줄로 적는다(작업 1304). 없으면 줄도 없다. 가져오기에서 그 열이 있는 다른 파일을 고르면 사라진다.
  확인하고 다시 저장하면 작업이 돈다.
- 구조: `DatabaseMappingContainer.loadSettings`가 저장한 매핑에만 있는 열을 기억하고(`getColumnsGone`), 작업의 실행(`DTTaskHandlerTransfer.checkSavedColumns`)만 거절한다.

## 내용이 없는 파일 (2026-12-29, 작업 1305)

헤더가 있다고 저장한 가져오기 작업은 파일이 0바이트이거나 BOM만 있어도 말없이 성공했다(26.5.1까지). 파일을 만드는 쪽이 실패한 것인지 행이 없는 것인지 알 수 없었다.

| 파일 | 헤더가 있다고 저장한 작업 | 헤더가 없다고 저장한 작업 |
|---|---|---|
| 0바이트, BOM만 | 아무것도 쓰지 않고 실패함("원본에서 사라진 열"과 같은 글) | 성공, "가져온 행: 0" |
| 헤더만 | 성공, "가져온 행: 0" | (행으로 읽는다) |
| 빈 줄이나 공백만 있음, 첫 줄이 빈 줄 | 실패함. 첫 줄에 매핑한 열이 없다 | 열이 둘 이상 매핑되어 있으면 실패함. 첫 줄에 뒤쪽 열이 없다 |

- 파일이 여럿이면 하나만 그래도 어느 테이블에도 쓰지 않는다.
- 가져오기의 결과도 테이블 복사처럼 "가져온 행"을 센다(`StreamTransferProducer.getStatistics`). 헤더는 세지 않는다.
- 구조: `DataImporterCSV.readColumnsInfo`가 줄이 없는 파일을 `StreamEntityMapping.isHeaderMissing`으로 알리고, `DatabaseMappingContainer.loadSettings`가 저장한 열을 모두 사라진 것으로 본다.
- 마법사는 전과 같다. 내용이 없는 파일은 다음 화면으로 넘어가지 않는다.
- 행이 없는 파일과 "비우기"를 함께 쓰면 대상이 비워진다(아래 "행이 없는 원본과 비우기").

## 행이 없는 원본과 비우기 (2026-12-30, 작업 1311)

- 증상(26.6.0까지): "비우기"를 켠 전송에서 원본이 0행이면 PostgreSQL, SQL Server, SQLite의 대상에는 옛 행이 남고, MySQL, MariaDB, Oracle의 대상은 비워졌다. 전송은 어디서나 성공이라고 했다.
- 원인: 비우기는 넣기와 함께 커밋하는데, 넣은 행이 없으면 커밋하지 않고 닫을 때 되돌렸다. `TRUNCATE`가 스스로 커밋하는 DB에서만 남았다.
- 이제 "비우기"를 켜면 원본이 0행이어도 모든 데이터베이스에서 대상을 비운다. 테이블 복사, 쿼리 원본, 파일 가져오기, 저장된 작업과 예약된 작업이 같다. 커밋 간격과 상관없다.
- 결과 화면과 작업의 결과가 "비우고 0행을 복사함(테이블)"이라고 말한다.
- **실패한 원본은 0행인 원본이 아니다.** 읽기가 끝나면 부르는 `fetchEnd`는 실패한 읽기 뒤에도 불리므로 소비자는 둘을 가르지 못한다. 그래서 끝까지 읽은 쪽이 알린다
  (`DatabaseTransferConsumer.sourceRead`). 알리지 않은 채 끝나면 커밋하지 않는다.
  - DB에서 읽을 때는 문장이 닫힐 때 `fetchEnd`가 불려 읽기가 성공했는지 아직 모른다. 행이 하나도 없으면 대량 로드처럼 읽기가 돌아온 뒤에 끝낸다(`DatabaseTransferProducer.DeliveryCounter`).
  - 파일은 끝까지 읽은 뒤에 알린다(`DataImporterCSV`). 대량 로드도 알리지 않았으면 행을 보내지 않는다.
- 첫 행 전에 실패하거나 취소하면 전처럼 비우기를 되돌리고 알린다. `TRUNCATE`를 바로 커밋하는 DB와 "트랜잭션 사용"을 끈 전송에서는 되돌릴 수 없다.
- 비우기를 서버가 거절하면(뷰, 외래 키가 가리키는 테이블) 전송이 그 오류로 끝난다. 행만 받는 대상(ShardSphere의 스트림)은 비우지 않는다.
- 사용자의 열린 트랜잭션을 커밋하지 않는다. 새 연결 없이 그 세션에서 넣으면 시작하기 전에 묻는다(`endOpenTransaction`).

## 번호를 매기는 카운터 (2026-12-29, 작업 1275)

- 증상(26.5.1까지): 번호가 든 행을 PostgreSQL이나 Oracle의 테이블로 옮기면 다음에 번호 없이 넣는 행이 키 중복으로 실패했다. 전송은 성공이라고만 했다. 마법사, 저장된 작업, 예약된 작업, CSV 가져오기가 모두 그랬다.
- 원인: 이 서버들은 문장이 준 번호를 카운터에 반영하지 않는다. SQL Server IDENTITY와 MySQL·MariaDB AUTO_INCREMENT는 서버가 스스로 맞춘다.
- 이제 카운터가 넣은 번호에 뒤처져 있으면 열마다 한 줄로 알리고 고치는 문장을 적는다. 결과 화면, 작업의 결과, 실행 로그에 나온다. **앱은 카운터를 바꾸지 않는다.** 대상의 상태를 묻지 않고 바꾸는 일이고, 여러 테이블이 함께 쓰는 시퀀스일 수 있다.

| 대상 열 | 카운터를 읽는 곳 | 적는 문장 |
|---|---|---|
| PostgreSQL 10 이상의 serial, `GENERATED BY DEFAULT` identity, 기본값이 `nextval(…)`뿐인 수 열 | 시퀀스의 `last_value`, `is_called` | `SELECT setval(…)`. 그 사이에 더 나아간 시퀀스는 되돌리지 않는다 |
| Oracle의 `GENERATED BY DEFAULT [ON NULL]` identity | `ALL_SEQUENCES.LAST_NUMBER` | `ALTER TABLE … MODIFY (… (START WITH LIMIT VALUE))`. 다른 옵션은 그대로 남는다. DDL이라 커밋하고, 테이블을 바꿀 권한이 필요하다 |

- 구조: 드라이버의 열이 `DBSAttributeCounter`로 카운터를 번호를 쓰지 않고 읽고 고치는 문장을 준다. 소비자(`DatabaseTransferConsumer`)는 `TransferredNumbers`에 넣은 번호의 가장 큰 것과 가장 작은 것을 모은다.
  그래서 테이블을 다시 읽지 않는다. COPY로 넣을 때도 같다. 거꾸로 세는 카운터는 가장 작은 번호와 비교한다.
- 커밋한 행의 번호만 센다. 중복이라 건너뛴 행과 되돌린 행은 세지 않는다. 앞의 행을 커밋한 뒤 실패하거나 취소한 전송은 결과 대신 로그에 적는다.
- INSERT 변형(`ON CONFLICT DO NOTHING`)이 행을 뺐으면 서버가 어느 행인지 말하지 않는다. 그 실행의 번호로만 뒤처졌으면 테이블의 번호를 읽어 확인한다. 열이 인덱스의 첫 열일 때만 읽고, 아니면 알리지 않는다.
- 카운터는 마지막 커밋 뒤에 같은 세션에서 읽는다. 그 읽기가 연 트랜잭션은 바로 끝낸다. 사용자의 트랜잭션이 열려 있으면 읽지 않는다. 읽지 못하면 로그에만 남고 전송은 성공이다.

알리지 않는 것

- Oracle의 `LAST_NUMBER`는 서버가 미리 잡아 둔 번호(기본 20개) 다음이다. 한 번이라도 쓴 카운터는 실제 다음 번호가 그만큼 앞일 수 있다. 넣은 번호가 그 사이에 있으면 뒤처졌어도 알 수 없다. 측정: 다섯 번 쓴 카운터의 `LAST_NUMBER`는 21이고 다음 번호는 6이었다.
  PostgreSQL에서 `CACHE`를 정한 시퀀스도 다른 세션이 잡아 둔 번호는 보이지 않는다.
- 카운터를 볼 권한이 없는 경우. 아무 말이 없는 것이 카운터가 맞다는 뜻은 아니다.
- SQL Server와 MariaDB에서 기본값이 시퀀스인 열, Oracle에서 기본값이 `시퀀스.NEXTVAL`인 열과 트리거로 번호를 넣는 열, H2, DB2와 그 밖의 DB. PostgreSQL과 카탈로그가 다른 호환 서버와 PostgreSQL 9도 그렇다.
- Agent의 `copyTable`, `importCsv`, `insertRows`는 INSERT를 스스로 만들어 이 알림이 없다. 도구의 답이 알린다([ai-agent.md](ai-agent.md) "넣은 번호와 카운터").

확인: PostgreSQL 17과 Oracle 26ai. serial, identity, 다른 스키마의 시퀀스, 따옴표가 든 이름, 거꾸로 세는 카운터, 이미 앞선 카운터, 빈 원본, 번호 열을 뺀 전송, 중복 건너뛰기, `ON CONFLICT DO NOTHING`, COPY, 트랜잭션 없는 전송,
두 번 커밋한 뒤의 실패, 수동 커밋인 연결을 함께 쓰는 전송, 카운터 읽기의 실패. 적힌 문장을 그대로 실행한 뒤 번호 없는 행이 들어갔다. `GENERATED ALWAYS`는 서버가 번호를 거절해 전송이 실패한다.

## 결과에 없는 원본 열 (2026-12-29, 작업 1229)

매핑한 원본 열이 읽은 행에 없으면 그 열의 값은 말없이 빠졌다(26.5.1까지). 두 가지로 막는다.

- **열을 이름으로 읽음**: SQL Server는 열 집합(`COLUMN_SET`)이 있는 테이블의 `SELECT *`에 희소 열 대신 XML 하나를 준다. 대상이 데이터베이스인 전송은 이런 테이블의 열을 이름으로 읽고(`DBSEntitySeparateColumns`,
  `DBSDataContainer.FLAG_SEPARATE_COLUMNS`), 매핑에도 열 집합을 넣지 않는다. `SELECT`가 받는 열은 4096개까지여서 그보다 넓은 테이블은 전처럼 `SELECT *`로 읽고 아래 규칙으로 멈춘다.
- **없는 열에서 멈춤**: 모든 데이터베이스에서, 매핑한 원본 열이 결과에 없으면 열 이름을 말하고 멈춘다(`DatabaseTransferConsumer.checkMappedColumns`). 행을 쓰기 전이고 대상을 비우기(TRUNCATE) 전이다. 건너뛰기로 둔 열은 보지
  않는다. 결과의 선택한 열만 보낼 때와 문서 원본도 보지 않는다. 매핑이 "다시 만들기"이고 원본이 테이블이나 뷰이면
  옛 대상을 지우기 전에 한 행을 읽어 확인한다(`checkSourceColumns`, 작업 1249). 저장한 작업은 더 많은 경우에 확인한다(위 "원본에서 사라진 열"). 테이블이 여럿이면 모두 확인한 뒤에 첫 대상을 지운다. 원본이 쿼리이면 두 번 실행하지 않으려고 확인하지 않으므로, 멈춘 뒤에 남는 것은 새 빈 테이블이다.

이름으로 견준다. 이름이 같은 결과 열 둘은 매핑 하나를 함께 쓰므로 순서로는 견줄 수 없다. 확인한 경우:

| 원본 | 결과 |
| --- | --- |
| 별칭, 대소문자만 다른 이름, 식, 생성 열과 identity, 가상 열이 있는 쿼리와 테이블 | 전과 같음 |
| 이름이 같은 결과 열 둘 | 전처럼 서버가 거절 |
| 매핑한 뒤 서버에서 지우거나 이름을 바꾼 열 | 멈춤, 대상의 행은 그대로 |
| MySQL, MariaDB, Oracle의 `INVISIBLE` 열 | 값을 옮김(아래 "INVISIBLE 열") |
| 파일(CSV 등) | 매핑이 파일의 열로 만들어지므로 전과 같음 |

- 2026-12-29 작업 1229(`chromite/task-1229-transfer-missing-columns`). 회귀 테스트는 실행하지 않았다. 영향받을 수 있는 기능: 모든 데이터베이스로의 테이블·쿼리 복사와 파일 가져오기, 저장된 전송 작업, 열 집합이 있는
  SQL Server 테이블의 전송
- 2026-12-29 작업 1249(`chromite/task-1249-check-before-recreate`): 대상을 다시 만들기 전에 원본 테이블의 열을 확인. 회귀 테스트는 실행하지 않았다. 영향받을 수 있는 기능: 대상 테이블을 다시 만드는 복사

### INVISIBLE 열 (2026-12-29, 작업 1246)

MySQL, MariaDB, Oracle은 사용자가 `INVISIBLE`로 선언한 열을 `SELECT *`에 주지 않아 값이 말없이 빠졌다(26.5.1까지). 다른 테이블로 옮기는 전송은 이런 열이 있는 테이블도 열을 이름으로 읽는다
(`MySQLTableBase`와 `OracleTableBase`의 `getSeparateColumns`). Oracle 뷰의 `INVISIBLE` 열도 같다.

- MySQL은 `sql_generate_invisible_primary_key`를 켠 서버에서 키 없는 테이블마다 `my_row_id` 열을 만든다. 이 열은 매핑에 넣지 않는다. 그 번호는 테이블 밖에서 뜻이 없고, 같은 열이 있는 대상의 번호와 겹친다. MySQL이 따로 표시하지
  않으므로 이름, `INVISIBLE`, `AUTO_INCREMENT`로 가려낸다. 대상에 이 열이 있으면 서버가 번호를 만든다.
- Oracle이 스스로 숨긴 열(함수 기반 인덱스의 `SYS_NC…$` 등)은 옮기지 않는다. `ALL_TAB_COLS`의 `USER_GENERATED`로 가려낸다. 객체 테이블과 `XMLTYPE` 테이블은 전처럼 `SELECT *`로 읽는다.
- 새 테이블에서는 보통 열이 된다. 같은 제품 사이에서도 `INVISIBLE`을 옮기지 않는다.
- 저장한 전송 작업의 매핑에 Oracle의 `INVISIBLE` 열이 없으면 건너뛴다(`DatabaseMappingContainer.loadSettings`). 26.5.1까지의 매핑에는 이 열이 없었고, 혼자 도는 작업이
  대상 테이블에 열을 더하면 안 된다. 옮기려면 작업을 열어 매핑에서 그 열을 고르고 다시 저장한다. MySQL과 MariaDB의 `INVISIBLE` 열은 전에도 매핑에 있었다.
- 표와 파일 내보내기는 서버의 `SELECT *` 그대로여서 `INVISIBLE` 열이 없다.
- 2026-12-29 작업 1246(`chromite/task-1246-invisible-columns`). 회귀 테스트는 실행하지 않았다. 영향받을 수 있는 기능: `INVISIBLE` 열이 있는 MySQL, MariaDB, Oracle 테이블과 뷰를 다른 테이블로 옮기기
- 2026-12-29 정밀도 없는 수(Oracle `NUMBER`, PostgreSQL `numeric`, H2 `DECFLOAT`)의 새 열이 MySQL과 MariaDB에서 `DECIMAL(65,30)`, SQL Server에서 `decimal(38,18)`이 됨(작업 914,
  `chromite/task-914-decimal-limits`, 위 "정밀도 없는 수"). 회귀 테스트는 실행하지 않았다. 영향받을 수 있는 기능: 그 세 서버가 대상인 테이블 복사, CSV가 아닌 원본의 데이터 옮기기, 스키마 비교.
- 2026-12-29 앱이 고른 형식이 담지 못하는 수를 거절함(작업 914, 같은 브랜치). 회귀 테스트는 실행하지 않았다. 영향받을 수 있는 기능: 새 테이블을 만드는 데이터 옮기기 가운데 정밀도 없는 수가 있는 것.
- 2026-12-29 SQL Server `varchar`, `char`, `text` 열의 코드 페이지에 없는 글자를 거절함(작업 1242, `chromite/task-1242-varchar-code-page`, 위 "SQL Server varchar 열의 글자"). 회귀 테스트는
  실행하지 않았다. 영향받을 수 있는 기능: SQL Server가 대상인 데이터 옮기기와 CSV 가져오기, SQL Server 결과 표의 저장.
- 2026-12-29 작업 1255(`chromite/task-1255-multi-row-decimals`): SQL Server로 옮길 때 여러 행 INSERT가 `decimal`·`numeric`의 소수를 반올림하던 것("SQL Server에서 반올림되던 소수"). 회귀 테스트는 실행하지 않았다.
  영향받을 수 있는 기능: SQL Server의 `decimal`·`numeric` 열이 있는 데이터 전송, 가져오기, 그리드 저장과 필터, 소수 자리가 28개를 넘는 그런 열의 SQL 내보내기
- 2026-12-29 작업 1228(`chromite/task-1228-multi-row-null`): 여러 행 INSERT도 `NOT NULL` 열과 데이터베이스가 값을 만드는 열의 NULL은 열을 뺌, SQL Server의 NULL인 `time`과 identity, MariaDB `INET4`·`INET6`("여러 행 INSERT와 NULL").
  회귀 테스트는 실행하지 않았다. 영향받을 수 있는 기능: 테이블 복사·가져오기의 여러 행 INSERT(중복 키일 때 갱신 포함), SQL Server로 옮기기, 그리드에서 SQL Server `time`을 NULL로 저장, MariaDB의 두 형식 열 편집
- 2026-12-29 "SQL Server의 기하 열"(작업 1100, `chromite/task-1100-mssql-geometry-srid`): 다른 DB의 기하를 SRID와 함께 저장하고, 글자 열과 CSV의 WKT를 받음. 매개 변수를 식으로 감싸는 열은 식이 다르면 문장을 새로 준비함.
  회귀 테스트는 실행하지 않았다. 영향받을 수 있는 기능: SQL Server의 `geometry`와 `geography` 열, 모든 DB의 묶음 INSERT와 UPDATE, Altibase 계열의 기하 열, Hive의 이진 열
- 2026-12-29 작업 1240(`chromite/task-1240-update-or-one-row`): SQL 내보내기의 키워드 `UPDATE OR`는 행마다 문장 하나를 씀("SQL 내보내기의 문장당 행 수"). 회귀 테스트는 실행하지 않았다.
  영향받을 수 있는 기능: 키워드를 `UPDATE OR`로 고른 SQL 내보내기
- 2026-12-29 PostgreSQL `money`를 다른 DB의 수 열에 수로 넣음(작업 909, `chromite/task-909-transfer-value-rest`, 위 "PostgreSQL의 money"). 회귀 테스트는 실행하지 않았다. 영향받을 수 있는 기능: `money` 열의 데이터 옮기기.
- 2026-12-29 H2의 `JSON`과 `ROW`를 글로 읽음(작업 909, `chromite/task-909-h2-json-row`, 위 "H2의 JSON과 ROW"). 회귀 테스트는 실행하지 않았다. 영향받을 수 있는 기능: H2의 그 열을 보이는 표, 내보내기, SQL 만들기, 데이터 옮기기.
- 2026-12-29 길이가 0인 값을 Oracle `BLOB`에 빈 BLOB으로 저장함(작업 909, 같은 브랜치, 위 "Oracle의 빈 BLOB"). 회귀 테스트는 실행하지 않았다. 영향받을 수 있는 기능: Oracle `BLOB` 열에 쓰는 데이터 옮기기, CSV 가져오기, 표 편집.
- 2026-12-29 이진 열의 NULL이 기하 열에서 거절되지 않게 함(작업 909, 같은 브랜치). `GISGeometryValueHandler`가 NULL을 "기하가 아닌 값"으로 보았다. 회귀 테스트는 실행하지 않았다. 영향받을 수 있는 기능: 기하 열로 가는 데이터 옮기기.
- 2026-12-29 모든 열을 건너뛴 테이블을 대상을 건드리기 전에 거절함(작업 1269, `chromite/task-1269-no-mapped-column`, 위 "모든 열을 건너뛴 테이블"). 회귀 테스트는 실행하지 않았다. 영향받을 수 있는 기능:
  테이블 복사, 가져오기, 저장된 데이터 전송 작업.
- 2026-12-29 SQL Server `sql_variant`로 옮긴 값이 모두 `nvarchar`가 되던 것(작업 1259, `chromite/task-1259-sql-variant`, 위 "sql_variant의 값"). 26.5.1까지 있던 결함이다. 회귀 테스트는 실행하지 않았다.
  영향받을 수 있는 기능: `sql_variant` 열로 옮기기와 가져오기, 그 열의 표 편집, SQL 만들기와 SQL 내보내기. `DBDValueBinder`를 쓰는 기하 열의 INSERT.
- 2026-12-29 표 메뉴의 Excel이 MySQL·MariaDB의 여러 비트 열을 `b'b'101''`로 쓰던 것(작업 1225, `chromite/task-1225-bit-files`, 위 "비트 열"). 회귀 테스트는 실행하지 않았다.
  영향받을 수 있는 기능: 결과 표와 쿼리 기록의 Excel 내보내기, 내보내기 마법사의 Excel.
- 2026-12-29 작업 1254(`chromite/task-1254-variant-bytes`): SQL Server `sql_variant`에서 이진 값이 든 칸에 넣은 `0x…`를 이진 값으로 저장함(위 "sql_variant의 값"). 26.5.1까지 있던 결함이다. 회귀 테스트는 실행하지 않았다.
  영향받을 수 있는 기능: 그 열의 셀 편집, 붙여넣기, 찾아 바꾸기.
- 2026-12-29 작업 1254의 둘째 커밋: 수, 날짜, 시각, 참·거짓이 든 `sql_variant` 칸에 친 글을 그 종류로 저장함(위 "sql_variant의 값"). `time`의 소수 초를 보임. 회귀 테스트는 실행하지 않았다.
  영향받을 수 있는 기능: 그 열의 셀 편집, 붙여넣기, 찾아 바꾸기, 그리고 `time` 값의 표시, 복사, 파일 내보내기.
- 2026-12-29 작업 1254의 셋째 커밋(`chromite/task-1254-variant-editor`): `sql_variant`의 이진 값을 고치는 편집기가 `0x…`로 시작함(위 "sql_variant의 값"). 회귀 테스트는 실행하지 않았다.
  영향받을 수 있는 기능: 그 열의 칸 편집기와 레코드 보기.
- 2026-12-30 작업 1361(`chromite/task-1361-variant-values`): `sql_variant`에 든 `datetimeoffset`을 날짜와 시각 열로 옮기고, `sql_variant`에 넣는 1582년 전의 순간과 Oracle의 시간대 있는 시각을 지킴(위 "sql_variant의 값").
  26.6.0까지 있던 결함이다. 전체 빌드 성공. 다섯 순간을 15가지 열로 옮긴 결과가 `datetimeoffset` 열과 같고, `sql_variant` 키로 행을 고칠 수 있다. 회귀 테스트는 실행하지 않았다. 영향받을 수 있는 기능: `sql_variant` 열이 원본이나 대상인 데이터 전송과 Agent의 `copyTable`, 그 열의 표 편집과 내보내기.
- 2026-12-29 H2 `ROW` 열이 있는 결과 표의 "가져온 행 내보내기"가 멈추던 것(작업 1082, `chromite/task-904-agent-copy-types`, 위 "H2의 JSON과 ROW"). 회귀 테스트는 실행하지 않았다.
  영향받을 수 있는 기능: H2 `ROW` 열을 보이는 표와 내보내기.
- 2026-12-29 넣은 번호에 뒤처진 카운터를 결과와 로그에 알림(작업 1275, `chromite/task-1275-counter`, 위 "번호를 매기는 카운터"). 26.5.1까지 말이 없었다. 회귀 테스트는 실행하지 않았다.
  영향받을 수 있는 기능: 데이터베이스로 옮기기와 가져오기(마법사와 작업)의 행 넣기, 커밋, 건너뛰기와 끝맺음, 결과에 적는 알림.
- 2026-12-29 저장한 작업이 원본의 새 열을 대상 테이블에 더하지 않고 알림(작업 1256, `chromite/task-1256-new-columns`, 위 "저장한 작업이 모르는 열"). 회귀 테스트는 실행하지 않았다.
  영향받을 수 있는 기능: 저장한 전송 작업과 CSV 가져오기 작업의 열 매핑과 결과 글(손으로, 예약, 작업 그룹).
- 2026-12-29 저장한 작업이 옮기는 열이 원본에 없으면 아무것도 쓰지 않고 실패함(작업 1302, `chromite/task-1302-gone-columns`, 위 "원본에서 사라진 열"). 회귀 테스트는 실행하지 않았다.
  영향받을 수 있는 기능: 저장한 전송 작업과 가져오기 작업의 시작, 열 매핑을 읽는 모든 곳(마법사 포함).
- 2026-12-29 헤더가 있다고 저장한 가져오기 작업이 내용이 없는 파일에서 실패하고, 행이 없으면 "가져온 행: 0"을 적음(작업 1305, `chromite/task-1305-empty-files`, 위 "내용이 없는 파일"). 회귀 테스트는 실행하지 않았다.
  영향받을 수 있는 기능: 파일 가져오기(마법사와 작업)의 시작과 결과 글.
- 2026-12-29 저장한 작업을 마법사로 열면 원본에서 사라진 열의 이름을 매핑 화면에 적음(작업 1304, `chromite/task-1304-gone-columns-line`, 위 "원본에서 사라진 열"). 회귀 테스트는 실행하지 않았다.
  영향받을 수 있는 기능: 테이블 복사와 파일 가져오기 마법사의 매핑 화면.
- 2026-12-29 작업 1314(`chromite/task-1314-dbunit-zoned-times`): DbUnit 내보내기가 오프셋이 있는 날짜와 시각의 모든 자리를 씀(위 "DbUnit 내보내기의 오프셋이 있는 날짜와 시각"). 회귀 테스트는 실행하지 않았다. 영향받을 수 있는 기능: DbUnit 내보내기.
- 2026-12-29 따로 저장하는 LOB 파일을 쓰다가 실패하거나 취소해도 옛 파일이 남고, 잘린 새 파일은 지움(작업 1318, `chromite/task-1318-lob-files`, 위 "실패한 내보내기는 다 된 것처럼 보이지 않음"). 회귀 테스트는 실행하지 않았다.
  영향받을 수 있는 기능: LOB를 파일로 저장하는 데이터 내보내기(마법사, `@export`, 저장된 작업).
- 2026-12-29 H2의 `GEOMETRY` 열에 기하 값과 글을 저장함(작업 1315, `chromite/task-1315-h2-geometry-copy`, 위 "H2의 기하 열"). 회귀 테스트는 실행하지 않았다.
  영향받을 수 있는 기능: H2의 기하 열로 하는 테이블 복사, 파일 가져오기, 칸 편집과 붙여 넣기.
- 2026-12-29 H2 기하의 글에 SRID, Z, M과 좌표의 모든 자리를 씀(작업 1315, `chromite/task-1315-h2-geometry-text`, 위 "H2의 기하 열"). 회귀 테스트는 실행하지 않았다.
  영향받을 수 있는 기능: H2의 기하 열과 기하 배열이 든 결과 표, 복사, 파일 내보내기, 칸 편집.
- 2026-12-30 드라이버의 객체를 글자 열에 넣을 때 원본 처리기의 글을 씀(작업 1322, `chromite/task-1322-text-target`, 위 "드라이버 객체의 글"). 회귀 테스트는 실행하지 않았다.
  영향받을 수 있는 기능: H2의 기하 열을 글자, 이진, SQL Server 기하 열로 옮기는 데이터 전송.
- 2026-12-30 바이트가 글일 수 없는 형식(`hierarchyid`, `rowversion`, `geometry`, `geography`, MariaDB `VECTOR`)의 값을 글자 열에 넣지 않고 거절함(작업 1328, `chromite/task-1328-formed-bytes`, 위
  "글자 열에 넣는 이진 값"). `/1/2/`가 `[@`로 저장되었다. 회귀 테스트는 실행하지 않았다. 영향받을 수 있는 기능: 이 형식의 열을 글자 열로 옮기는 테이블·쿼리 복사와 저장된 전송 작업.
- 2026-12-30 내보내기의 이진 인코딩 "이진"의 이름을 "글"로 바꿈(작업 1332, `chromite/task-1332-text-encoding`, 위 "내보낸 이진 값"). 쓰는 내용과 저장된 작업은 그대로다. 회귀 테스트는 실행하지 않았다.
  영향받을 수 있는 기능: 내보내기 마법사의 이진 인코딩 목록.
- 2026-12-30 작업 1337(`chromite/task-1337-dbunit-era`): DbUnit 내보내기가 1년 전과 9999년 뒤의 날짜를 거절함(위 "DbUnit 내보내기가 거절하는 날짜"). 기원전 44년이 서기 44년으로 쓰였다. 회귀 테스트는 실행하지 않았다.
  영향받을 수 있는 기능: DbUnit 내보내기와 저장된 DbUnit 내보내기 작업.
- 2026-12-30 작업 1362(`chromite/task-1362-export-offset`): DbUnit 내보내기가 PostgreSQL `timestamptz`와 Oracle `TIMESTAMP WITH LOCAL TIME ZONE`에 오프셋을 씀(위 "DbUnit 내보내기의 오프셋이 있는 날짜와 시각"). 회귀 테스트는 실행하지 않았다.
- 2026-12-30 작업 1342(`chromite/task-1342-dupkey-index`): Oracle의 중복 키를 건너뛰는 INSERT가 제약조건의 이름 대신 서버가 말하는 인덱스를 힌트에 쓰고, 행을 하나씩 보내고, 뺄 수 없는 키는 거절함(위 "INSERT 변형이 넣지 않은 행").
  회귀 테스트는 실행하지 않았다. 영향받을 수 있는 기능: Oracle로 가는 "중복 키일 때" 전송과 저장된 작업, 결과의 SQL 생성 메뉴, 다른 DB의 INSERT 변형.
- 2026-12-30 작업 1350(`chromite/task-1350-first-row-limit`): 원본의 열을 확인하는 읽기가 시작 행을 0으로 말함(위 "원본에서 사라진 열"). MariaDB와 MySQL이 원본인 저장한 작업이 대상을 만들 때 실패했다(26.5.1에는 없던 결함).
  회귀 테스트는 실행하지 않았다. 영향받을 수 있는 기능: 대상을 만들거나 다시 만들거나 테이블이 여럿인 저장한 작업, 마법사의 "다시 만들기".
- 2026-12-30 원본이 0행이어도 "비우기"를 켜면 대상을 비움(작업 1311, `chromite/task-1311-truncate-empty`, 위 "행이 없는 원본과 비우기"). 회귀 테스트는 실행하지 않았다. 영향받을 수 있는 기능: 비우기를 켠 테이블 복사와
  가져오기, 행이 없는 원본의 전송, 대량 로드, 저장된 작업과 예약된 작업.
- 2026-12-30 JSON과 PHP 내보내기가 `NaN`과 무한대를 읽을 수 있는 모양으로 씀(작업 1366, `chromite/task-1366-export-nan`, 위 "JSON과 PHP의 NaN과 무한대"). 회귀 테스트는 실행하지 않았다. 영향받을 수 있는 기능:
  실수 열이 있는 결과와 테이블의 JSON, PHP 내보내기.
- 2026-12-30 XML 내보내기가 숫자를 모든 자리로 씀(작업 1376, `chromite/task-1376-xml-numbers`, 위 "XML의 숫자"). 회귀 테스트는 실행하지 않았다. 영향받을 수 있는 기능: 숫자 열이 있는 결과와
  테이블의 XML 내보내기, XML로 내보내는 저장된 작업.
- 2026-12-30 PostgreSQL의 `xml`을 글을 가진 값으로 읽음(작업 1193, `chromite/task-1193-postgresql-xml`, 위 "PostgreSQL의 `xml`"). 회귀 테스트는 실행하지 않았다. 영향받을 수 있는 기능: `xml` 열이 있는 결과의 표시, 편집, 복사, 행 복제,
  집계, 내보내기, SQL 생성, 데이터 전송.
- 2027-01-02 H2와 PostgreSQL 사이에서 배열을 옮김. H2의 배열은 모두 거절되었고, PostgreSQL의 옛 날짜와 마이크로초, JSON은 H2에 다른 값으로 들어갔다(작업 1215, `chromite/task-1215-h2-postgresql-arrays`), 위 "H2와 PostgreSQL 사이의 배열".
  회귀 테스트는 실행하지 않았다. 영향받을 수 있는 기능: 배열 열로 옮기는 데이터 전송, 다른 DB에서 복사한 배열 칸의 붙여넣기.
- 2027-01-02 정수의 배열에 넣는 소수를 거절하고, `timetz[]`를 H2 `TIME ARRAY`에 적힌 시각으로 넣음(작업 1411, `chromite/task-1411-h2-written-values`), 위 "정수 열로 옮기는 소수"의 "정수의 배열"과 "H2와 PostgreSQL 사이의 배열".
  회귀 테스트는 실행하지 않았다. 영향받을 수 있는 기능: 정수의 배열 열로 옮기는 데이터 전송과 저장한 작업(소수가 있으면 이제 그 행에서 멈춘다).
- 2027-01-02 소수 자릿수가 음수이거나 전체 자리보다 큰 수 열을 다른 DB에 같은 수를 담는 자릿수로 만듦(작업 1422, `chromite/task-1422-negative-scale`), [postgresql-negative-scale.md](postgresql-negative-scale.md).
  회귀 테스트는 실행하지 않았다. 영향받을 수 있는 기능: 그런 열이 있는 PostgreSQL과 Oracle 테이블을 새 테이블로 옮기는 데이터 전송과 Schema Compare.
