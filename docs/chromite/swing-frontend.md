# Swing 프런트엔드

## 목적

DBeaver의 SWT/Eclipse RCP UI를 Swing으로 새로 만든다.
화면 배치와 동작은 SSMS를 따르고, 모양은 다크·라이트 모두 DataGrip New UI를 따른다(2026-11-06 결정, 목표 사양은 [design-spec.md](design-spec.md)).

2026-11-07부터 Chromite는 Swing 제품만 만든다. SWT 제품과 SWT UI 번들은 삭제했다([swt-removal.md](swt-removal.md)).
이 문서에서 "SWT 버전", "SWT 구현"으로 가리키는 클래스와 파일 링크(`ui.*`, `ext.*.ui`, `core` 번들)는 Swing으로 옮길 때 참고한
삭제 전 코드다. 삭제 직전 커밋 `263b8ddb45`(git 이력)에서 볼 수 있다.

## 왜 Swing인가

- DataGrip(IntelliJ 플랫폼)이 Swing 기반이다. DataGrip 수준의 디자인을 내려면 Swing이 유리하다.
- SWT는 각 OS의 네이티브 위젯을 쓰므로 트리, 탭, 스크롤바 등의 모양을 바꾸는 데 한계가 있다.
- SWT 안에 Swing을 섞는 방식(SWT_AWT 브리지)은 포커스, 키 입력, HiDPI 문제가 잦아 쓰지 않는다.

## 현재 코드 규모 (2026-11-06 측정)

| 구분 | 규모 |
|---|---|
| 전체 Java 파일 | 6,949개, 플러그인 163개 |
| UI 계층 (SWT·JFace·Eclipse UI·`com.seizia.chromite.ui` 의존) | 약 2,050개 파일, 약 38.6만 줄 → 새로 작성 |
| 모델 계층 (UI 무관) | 약 5,200개 파일 → 재사용 |

UI는 SWT 위젯뿐 아니라 Eclipse RCP 워크벤치(뷰, 편집기, 퍼스펙티브, 명령, 단축키, 설정 화면, `plugin.xml` UI 확장)에 묶여 있어
점진적으로 바꿀 수 없다. Swing UI를 새로 만들고 모델 계층 위에 올린다.

## 구조

```
┌──────────────────────────────────────────┐
│ Chromite Swing UI (새 플러그인)            │
│  FlatLaf 테마 · 도킹 · SQL 편집기 · 그리드  │
│  SwingPlatformUI (DBPPlatformUI 구현)      │
├──────────────────────────────────────────┤
│ 기존 모델 계층 (재사용)                     │
│  model · model.sql · registry · data.transfer · ext.* │
├──────────────────────────────────────────┤
│ OSGi (Equinox) 런타임                      │
└──────────────────────────────────────────┘
```

- **출발점:** [com.seizia.chromite.headless](../../plugins/com.seizia.chromite.headless) 플러그인이 SWT 없이 모델 계층을 띄운다.
  `ChromiteHeadlessApplication`(`DesktopApplicationImpl` 상속), `ChromiteTestPlatform`(`BasePlatformImpl` 상속),
  `ChromiteTestPlatformUI`(`ConsoleUserInterface` 상속)로 구성되며, 의존하는 번들은
  `equinox.app`, `core.resources`, `model`, `model.rcp`, `registry`뿐이다.
- **새 플러그인:** headless 앱과 같은 방식으로 `DesktopApplicationImpl`을 상속하고, 시작할 때 Swing 창을 연다.
- **모델 → UI 호출:** 모델 계층은 오류 표시, 확인 질문, 비밀번호 입력 등을
  [DBPPlatformUI](../../plugins/com.seizia.chromite.model/src/com/seizia/chromite/runtime/ui/DBPPlatformUI.java)(메서드 약 28개)로 요청한다.
  이것을 Swing으로 구현하면 모델 계층을 고치지 않고 쓸 수 있다.
- **스레드:** 화면 작업은 Swing EDT에서 하고, DB 작업은 모델 계층의 Job으로 백그라운드에서 실행한다.
- **제품 구성:** SWT UI 플러그인을 뺀 Swing 전용 `.product`를 새로 만든다. 2026-11-07부터 유일한 제품이다.
- **Java 버전:** 새 Swing 코드는 Java 25를 기준으로 한다(권장, [runtime.md](runtime.md) 참고).

## 외부 라이브러리 (후보)

| 라이브러리 | 용도 | 라이선스 |
|---|---|---|
| FlatLaf | IntelliJ/Darcula 계열 테마, JBR 사용자 정의 제목 표시줄 지원 | Apache 2.0 |
| RSyntaxTextArea | SQL 편집기 (구문 강조, 자동완성 팝업, C단계 도입) | BSD |
| ModernDocking | 도구 창 도킹 (2026-11-06 도입, "도구 창 도킹") | MIT |
| JSVG | 탐색기 SVG 아이콘 그리기 (B단계 도입) | MIT |

도입 전에 각 라이브러리의 최신 라이선스를 다시 확인한다. ModernDocking은 B단계에서 검토만 했고 2026-11-06에 도입했다("도구 창 도킹").

## 기존 코드 재사용 분석

| 기능 | 핵심 클래스 | 위치 | 판단 |
|---|---|---|---|
| 연결 정보, 드라이버 목록 | `DataSourceDescriptor`, `DriverDescriptor` | `registry` | 그대로 재사용 |
| 자동완성 | `SQLQueryCompletionAnalyzer` (SWT 기본 엔진), `SQLCompletionAnalyzer` (예전 엔진) | `model.sql` (SWT 의존 없음) | 분석 로직 재사용, 팝업 UI만 새로 작성. F단계에서 SWT 기본값과 같은 새 엔진을 연결("구현 현황 — F단계") |
| SQL 문장 분리 | `SQLScriptParser` | `model.sql` | 그대로 재사용 |
| DDL 보기, Script as | `DBPScriptObject` | `model` | 그대로 재사용 |
| 결과 내보내기 | `DataExporterCSV` 등 | `data.transfer` (SWT 의존 없음) | 엔진 재사용, 설정 화면만 새로 작성. E단계의 결과 표 내보내기는 표가 표시 문자열만 가지고 있어 Swing 번들에서 CSV를 직접 쓴다("구현 현황 — E단계"). XLSX는 F단계에서 `DataExporterXLSX`(`data.office`)를 그대로 쓴다("구현 현황 — F단계") |
| 쿼리 실행 | `SQLQueryExecuteJob` + `SQLQueryExecuteHandler` | `model.sql` (SWT 의존 없음) | 2026-11-06 `SQLQueryJob`에서 분리 완료. 그대로 재사용 ("쿼리 실행 계층") |
| 결과 데이터 모델 | `ResultSetModel` (1,261줄, UI import 1개) | `ui.editors.data` | 색상 처리를 떼어 낸 뒤 이전 ("쿼리 실행 계층"의 결과 모델 분석). G단계에서는 옮기지 않고 모델 계층 인터페이스 `DBDResultSetModel`을 Swing 번들에서 구현("구현 현황 — G단계") |
| 결과 편집 저장 | `ResultSetPersister` (816줄, UI import 4개) | `ui.editors.data` | `ResultSetViewer` 의존을 끊은 뒤 이전 (같은 곳). G단계에서는 옮기지 않고 모델 계층 저장 엔진 `DBDResultSetDataUpdater`를 Swing 번들에서 상속(같은 곳) |

## MVP 범위

1. **메인 창 (SSMS 배치):** 왼쪽 Object Explorer, 가운데 쿼리 탭, 아래 Results / Messages 탭, 오른쪽 Properties
2. **연결:** 범용 연결 화면 하나로 전체 드라이버를 지원한다. 드라이버 정의의 속성 목록으로 화면을 자동으로 구성한다
   (호스트, 포트, DB, 계정 + 드라이버 속성 표). 저장 형식은 기존 모델 계층을 그대로 써서 SWT 버전과 연결 목록을 공유한다.
3. **Object Explorer:** 서버 → DB → 스키마 → 테이블·뷰·프로시저 트리
4. **쿼리 편집기:** 구문 강조, 자동완성, 실행 (아래 "쿼리 실행 사양")
5. **결과 그리드:** 조회 결과 표시, 복사, 편집·저장 (SSMS의 Edit Top 200 Rows에 해당)
6. **Script as / DDL 보기:** 객체 우클릭 → CREATE·SELECT 스크립트 생성, DDL 보기
7. **결과 내보내기:** CSV, Excel
8. **테마:** 다크·라이트 모두 DataGrip New UI 모양(목표 사양은 [design-spec.md](design-spec.md))

MVP 이후: 테이블 디자이너, ER 다이어그램, 데이터 비교, AI 기능 등.

## 쿼리 실행 사양

| 단축키 | 동작 |
|---|---|
| F5 (또는 Alt+X, 2026-11-15 [shortcuts.md](shortcuts.md)) | 선택 영역이 있으면(1자 이상) 선택한 내용만 실행하고, 없으면 편집기 전체를 실행한다 |
| Ctrl+Enter, Alt+P 등 | 커서 위치 문장, 커서부터, 행 수, 식(2026-11-08, [swing-query-commands.md](swing-query-commands.md)) |

- SWT 버전의 "스크립트 실행" 명령([SQLEditor.java:2965](../../plugins/com.seizia.chromite.ui.editors.sql/src/com/seizia/chromite/ui/editors/sql/SQLEditor.java:2965))도
  같은 방식이지만 선택 길이가 2자 이상일 때만 선택으로 본다. Swing 버전은 1자부터 선택으로 본다.
- **SQL Server:** SSMS처럼 `GO`를 기준으로 배치를 나눠 배치 단위로 서버에 보낸다.
  같은 배치 안에서 `DECLARE`한 변수를 이어서 쓸 수 있어야 한다.
  (기존 DBeaver 방식은 구분자로 문장을 나눠 하나씩 실행한다.)
- **결과 표시:** 위 탭 `Grid | Text | Messages | Server Output | 실행 계획`, 결과 집합마다 Grid 안의 아래쪽 자식 탭 하나(Result 1, Result 2…)다. 메시지(영향받은 행 수,
  오류, 경고)는 Messages 탭, 서버 출력(PRINT, NOTICE, DBMS_OUTPUT)은 Server Output 탭이다.
  처음에는 SSMS처럼 결과 창 하나에 결과 표를 위아래로 쌓았는데, 2026-11-08 사용자 결정으로 결과별 탭으로 바꿨고("결과 탭"), 2026-11-11 사용자 결정으로
  두 단계 탭이 되었다("결과 영역 두 단계 탭").
- F5 사양은 Swing 버전에만 적용한다. SWT 버전의 단축키는 바꾸지 않는다.

## 쿼리 실행 계층

SQL 실행 로직을 SWT 플러그인에서 모델 계층으로 옮겨 Swing 편집기가 그대로 쓰게 했다.

### 무엇을 옮겼나

| 클래스 | 위치 | 역할 |
|---|---|---|
| `SQLQueryExecuteJob` | `model.sql` 번들, `com.seizia.chromite.model.sql.exec` | 실행 엔진. `SQLQueryJob`의 실행 코드를 그대로 옮겼다 |
| `SQLQueryExecuteHandler` | 같은 곳 | 실행 중 UI가 개입하는 지점(결과 수신기, 대화상자, 편집기 설정값)을 모은 인터페이스 |
| `SQLQueryJob` | `ui.editors.sql` (기존) | `SQLQueryExecuteJob`을 상속하고 SWT용 `SQLQueryExecuteHandler` 구현만 둔다 |

- **엔진에 남은 일 (UI 무관):** 세션 열기, 쿼리 관리자(QM) 기록, pragma·제어 명령(`@set`, `@include` 등) 처리,
  매개변수 바인딩(`SQLScriptContext.fillQueryParameters`), 필터 적용, 문장 준비(`DBUtils.makeStatement`), 시간 제한,
  실행과 연결 끊김 복구(`DBExecUtils.tryExecuteRecover`), 다중 결과 순회(`nextResults`), `DBDDataReceiver`로 행 전달,
  최대 행 수 제한, 영향받은 행 수·경고 수집(`SQLQueryResult`), 트랜잭션(자동 커밋 전환, COMMIT/ROLLBACK 문, 끝날 때 커밋·롤백),
  오류 처리 방식(`SQLScriptErrorHandling`), 통계(`DBCStatistics`)와 통계 결과 집합 생성, 쿼리 이벤트(`SQLQueryListener`).
- **핸들러로 넘긴 일 (분리 전 `SQLQueryJob` 위치):**

  | 핸들러 메서드 | 분리 전 코드 | SWT 구현 | 기본 구현 |
  |---|---|---|---|
  | `getDataReceiver` | `SQLResultsConsumer.getDataReceiver` (:519, :764) | 결과 탭 | 없음(필수) |
  | `getStatisticsDataReceiver` | `IDataTransferConsumer` 제외 (:874-875) | 내보내기면 제외 | `getDataReceiver` |
  | `isSmartAutoCommit` | `DBCSmartTransactionManager` 검사 (:596) | 같음 | false |
  | `confirmQueryExecution` | SWT 확인 대화상자 (:1164-1227, :494-505) | 같은 대화상자 | `DBPPlatformUI.confirmAction` |
  | `handleExecutionError` | `ExecutionQueueErrorJob.showError` (:271) | 같음 | `DBPPlatformUI.showErrorStopRetryIgnore` |
  | `confirmFetchManyResultSets` | 결과 집합이 너무 많을 때 확인 (:732-742) | 같은 문구 | `DBPPlatformUI.confirmAction` |
  | `isIncludedScript` | `IncludedScriptFileEditorInput` 검사 (:376-378) | 같음 | false |
  | `getExecutionController` | `partSite.getPart()` (:690) | 같음 | null |
  | `getStatementTimeout`, `isInvalidateBeforeExecute`, `getMaxResultSetsPerQuery`, `isKeepStatementOpen`, `isShowExecutionResult` | `SQLPreferenceConstants`, `ResultSetPreferences` 읽기 (:564, :702, :732, :867-907, :1069) | 같은 설정 키 | SWT 설정 기본값 |
  | `getDefaultResultSetName`, `getStatisticsResultSetName` | `SQLEditorMessages` (:933, :950, :1025) | 같은 문구 | "Results", "Statistics" |

  줄 번호는 분리 전 `SQLQueryJob.java`(커밋 d57fcea821) 기준이다.
- **SWT 동작:** 바뀌지 않는다. 설정값은 분리 전처럼 쓰는 순간마다 연결의 설정 저장소에서 읽고(단일 쿼리 결과를 새로 고칠 때 같은 Job을 다시 쓰므로),
  대화상자도 같은 것을 띄운다. 공개 메서드와 `STATS_RESULTS`는 상위 클래스에서 물려받아 호출부(`QueryProcessor`, `QueryResultsContainer`, `SQLEditor`)를 고치지 않았다.
  로그 이름도 실제 클래스 이름(`SQLQueryJob`)을 쓰고, Job 상태의 플러그인 ID도 `getStatusPluginId()`로 그대로 둔다.
- **기존 `SQLScriptProcessor`(model.sql)를 쓰지 않은 이유:** 작업(task)의 "SQL 스크립트 실행"용이라 결과 수신기가 하나뿐이고(결과 집합 번호 없음),
  쿼리 이벤트·쿼리별 결과(`SQLQueryResult`)·최대 행 수 제한·확인 대화상자가 없다. 편집기 결과 창에는 부족하다.
- **새 번들을 만들지 않은 이유:** 엔진이 쓰는 것(`SQLScriptContext`, `SQLCommandsRegistry`, `SQLQueryDataContainer`)이 모두 `model.sql`에 있다.
  새 번들은 기능(feature)·제품 구성까지 바꿔야 해서, 기존 번들에 Chromite 패키지(`com.seizia.chromite.model.sql.exec`)를 추가하고 내보냈다.

### Swing 편집기가 호출할 API

```java
// 1. 결과 받을 곳과 UI 동작을 구현한다 (getDataReceiver만 필수)
SQLQueryExecuteHandler handler = new SQLQueryExecuteHandler() {
    public DBDDataReceiver getDataReceiver(SQLQuery query, int resultSetNumber) {
        return resultsPanel.newGridReceiver(query, resultSetNumber);   // 결과 표 하나 = 수신기 하나
    }
};
// 2. 쿼리 이벤트는 SQLQueryListener로 받는다 (Messages 탭)
SQLQueryListener listener = new SQLQueryListener() {
    public void onEndQuery(DBCSession s, SQLQueryResult r, DBCStatistics st) { /* 행 수, 오류, 경고 */ }
    public void onEndScript(DBCStatistics st, boolean hasErrors) { /* 완료 표시 */ }
};
// 3. Job을 만들어 실행한다
SQLQueryExecuteJob job = new SQLQueryExecuteJob(
    "Execute query", executionContext, null, scriptElements, scriptContext, listener, handler);
job.setCommitType(SQLScriptCommitType.NO_COMMIT);           // 선택: 기본값은 SWT 설정 기본값과 같다
job.setErrorHandling(SQLScriptErrorHandling.STOP_ROLLBACK);
job.schedule();                                             // 또는 작업 스레드에서 job.runDirectly(monitor)
```

- 생성자: `SQLQueryExecuteJob(String name, DBCExecutionContext, @Nullable DBSDataContainer, List<SQLScriptElement>, SQLScriptContext, @Nullable SQLQueryListener, SQLQueryExecuteHandler)`.
  `scriptContext`는 `new SQLScriptContext(null, contextProvider, sourceFile, outputWriter, null)`처럼 만든다(SQLEditor와 같은 방식).
- 선택 설정: `setCommitType`, `setErrorHandling`, `setFetchResultSets`, `setResultSetLimit(offset, maxRows)`(기본 최대 행 수는 연결의 `ModelPreferences.RESULT_SET_MAX_ROWS`), `setFetchSize`.
- 취소: `job.cancel()`. 실행 중 문장은 `getCurrentStatement()`로 얻어 서버 출력(`DBCServerOutputReader`)을 읽을 수 있다.
- 핸들러 메서드는 Job 스레드에서 불린다. 화면을 바꾸거나 대화상자를 띄우는 구현은 `SwingUtilities.invokeAndWait`로 EDT에서 처리한다.
  `DBDDataReceiver.fetchRow`도 Job 스레드에서 불리므로 행은 모아 두었다가 `fetchEnd`에서 EDT로 넘긴다.
- 대화상자 기본 구현은 `DBWorkbench.getPlatformUI()`를 쓰므로 `SwingPlatformUI`(DBPPlatformUI 구현)가 있으면 따로 구현하지 않아도 된다.

### F5와 GO 배치를 실행 계층에 연결하는 방법 (Phase B)

- **F5 선택/전체:** 편집기에서 선택 길이가 1자 이상이면 선택 범위, 아니면 전체 텍스트를 `SQLScriptParser.extractScriptQueries`로 나눠
  `List<SQLScriptElement>`를 만들고 위 Job 하나에 넘긴다. 문장이 1개여도 같은 경로를 쓴다(SWT처럼 단일 쿼리용 경로를 따로 두지 않는다).
- **SQL Server `GO` 배치:** SQL Server 방언은 `getScriptDelimiters()`가 `;`와 `GO`, `getBatchDelimiters()`가 `GO`다
  ([SQLServerDialectBase.java:121-129](../../plugins/com.seizia.chromite.ext.mssql/src/com/seizia/chromite/ext/mssql/model/SQLServerDialectBase.java)).
  `extractScriptQueries(..., includeBatchDelimiterElements = true)`로 나누면 `GO` 자리에 `SQLBatchDelimiterElement`가 들어온다.
  Swing 편집기는 두 `GO` 사이의 문장들을 원문 범위 그대로 하나의 `SQLQuery`로 합쳐 Job에 넘긴다
  (C단계에서 `SQLScriptBatches`로 구현, "구현 현황 — C단계").
  엔진은 `SQLQuery` 하나를 JDBC 실행 한 번으로 보내므로 배치 안에서 `DECLARE`한 변수가 유지되고,
  배치가 돌려준 결과 집합마다 `getDataReceiver(query, n)`이 불려 결과 표가 차례로 쌓인다.
  영향받은 행 수는 `SQLQueryResult.getExecuteResults()`, PRINT 출력과 경고는 `SQLQueryResult.getWarnings()`(JDBC `SQLWarning`)로 받아 Messages 탭에 쓴다.
  `SQLBatchDelimiterElement`는 엔진에 넘기지 않는다(엔진은 `SQLQuery`와 제어 명령만 실행한다).
- 배치 문장은 JSQLParser가 하나의 문장으로 해석하지 못하므로 SELECT로 보지 않는다. 그래서 행 수 제한이 쿼리 변환(`TOP`)이 아니라
  가져오기 단계(최대 행 수까지만 읽기)에서만 적용되고, 운영(confirm) 연결에서는 실행 확인을 묻는다. 의도한 동작이다.

### 결과 모델 분석 (`ResultSetModel`, `ResultSetPersister`, 이번에는 옮기지 않음)

| 클래스 | 막는 의존 (파일:줄) | 해결 방향 |
|---|---|---|
| `ResultSetModel` | `SearchQuickFilterInfo`(`com.seizia.chromite.ui` 번들, :39, :74, :109-119) — 클래스 자체는 SWT 없음 | 모델 번들로 옮기거나 `Predicate<ResultSetRow>`로 바꾼다 |
| | `ResultSetRowColorHelper`(:101, :104, :818, :822, :852, :1207) — SWT `Color`/`RGB`, `UIUtils` 사용 | 색상 계산을 결과 모델 밖(표시 계층)으로 옮긴다 |
| | `ResultSetRow.ColorInfo`(ResultSetRow.java:19, :41-49) — SWT `Color` 필드 | 색상을 문자열/RGB 값으로 저장하고 표시 계층이 변환한다 |
| | `ResultSetPreferences` 상수(:174, :1227), `ResultSetCellLocation` | SWT 없음. 함께 옮기면 된다 |
| `ResultSetPersister` | `ResultSetViewer`(:128-137, :174-215, :409-423, :481-547, :572-611, :722-811) — 다시 그리기, 상태 표시, 데이터 읽기 잠금 | 저장 결과를 콜백 인터페이스로 알리고, 화면 갱신은 UI가 한다 |
| | `UIUtils.asyncExec/syncExec/runInProgressService`(:106, :403, :567, :778), `UITask`(:523) | 콜백 인터페이스로 바꾼다 |
| | `ValidateUniqueKeyUsageDialog`(:523), `ConfirmationDialog`(:593-596), `ResultSetMessages`·`NLS`(:41, :577-584) | 키 확인·0행 경고를 콜백으로 바꾼다 |
| | `ResultSetJobAbstract`, `ResultSetExecutionSource`(:217, :703-710) | UI 번들 클래스. 행 새로 고침 Job을 모델 쪽 Job으로 바꾼다 |
| | `IStatus`/`Status`(:19-20) | Eclipse 런타임이라 문제 없음 |

- 저장 핵심 로직(INSERT/UPDATE/DELETE 생성, 키 판별, 트랜잭션)은 이미 모델 계층의 `DBDResultSetDataUpdater`, `DataUpdaterJob`
  (`model/data/resultset`)에 있다. `ResultSetPersister`는 그 위에 화면 갱신을 붙인 얇은 층이다.
- **Swing 그리드 계획 (Phase B 이후):**
  1. 첫 단계는 `ResultSetModel`을 옮기지 않는다. Swing 그리드는 자체 `DBDDataReceiver`로 행(`Object[]`)과 `DBDAttributeBinding`을 받아 `AbstractTableModel`로 보여 준다(조회 전용 MVP).
  2. 편집·저장(Edit Top 200 Rows)이 필요해지면 위 표의 의존을 끊어 `ResultSetModel`·`ResultSetRow`를 모델 번들로 옮기고,
     `ResultSetPersister`의 `ResultSetViewer` 호출을 콜백 인터페이스로 바꾼다. SWT 결과 뷰어는 그 인터페이스를 구현한다.
  3. 저장은 `DBDResultSetDataUpdater`를 그대로 쓴다.
  - G단계에서 2번 대신 한 것: 저장 계약이 이미 모델 계층의 인터페이스·추상 클래스로 나뉘어 있어 SWT 클래스를 옮기지 않고 Swing 번들에서 구현·상속했다("구현 현황 — G단계").

## 위험과 주의 사항

- **연결 설정 화면:** 각 DB의 전용 연결 화면은 SWT로 된 `ext.*.ui` 플러그인에 있어 재사용할 수 없다. MVP는 범용 화면으로 대신한다.
  드라이버별 특수 설정이 범용 화면에서 되는 것과 안 되는 것은 "구현 현황 — D단계"의 "범용 화면에서 아직 못 하는 드라이버별 설정"에 정리했다.
- **결과 편집 저장:** 키 판별, 트랜잭션, 오류 처리가 필요해 MVP에서 가장 신경 쓸 부분이다.
- **기능 공백:** SWT 버전에 있던 기능 중 Swing으로 아직 만들지 않은 것은 SWT 삭제와 함께 없어졌다. 목록은 [swt-removal.md](swt-removal.md) "Swing으로 옮길 때까지 없는 기능".
- **디자인 자산:** JetBrains와 Microsoft의 아이콘, 로고 등 고유 디자인 자산은 복사하지 않는다.
  배치와 사용 흐름, 색감만 참고하고, 아이콘은 직접 그리거나 공개 라이선스 아이콘 세트를 쓴다.
- **아이콘 규모:** 기존 플러그인 아이콘은 약 1,060개다. 자주 보이는 것부터 단계적으로 만든다.

## 구현 현황 — A단계

A단계의 목표는 SWT 없이 모델 계층을 띄우고 빈 메인 창을 여는 배관 작업이다.
SSMS 배치, Object Explorer 등 실제 화면은 B단계에서 만든다.

### 식별자

새 Chromite 코드는 Java 패키지와 OSGi ID 모두 `com.seizia.chromite` 접두어를 쓴다(2026-11-06 결정). DBeaver에서 온 코드도 2026-11-07 같은 접두어로 바꿨다([internal-rename.md](internal-rename.md)).

| 구분 | ID / 위치 |
|---|---|
| 번들 | `com.seizia.chromite.ui.swing` ([plugins/com.seizia.chromite.ui.swing](../../plugins/com.seizia.chromite.ui.swing)), 패키지 `com.seizia.chromite.ui.swing` |
| Equinox 애플리케이션 | `com.seizia.chromite.ui.swing.application` |
| 제품 확장 | `com.seizia.chromite.ui.swing.product` (`org.eclipse.core.runtime.products`) |
| `com.seizia.chromite.application` 확장 | `chromite-swing` (이름 `Chromite`, `GeneralUtils.getProductName()`이 읽음) |
| 피처 | `com.seizia.chromite.swing.feature` ([features/com.seizia.chromite.swing.feature](../../features/com.seizia.chromite.swing.feature)). 공개판 내장 드라이버 피처 `com.seizia.chromite.drivers.public.feature`를 포함한다([drivers.md](drivers.md)). 설치 폴더의 `licenses/`(`docs/root`)도 이 피처가 넣는다 |
| 제품 정의 | uid `com.seizia.chromite.swing.product`, [product/swing/chromite-swing.product](../../product/swing/chromite-swing.product) |
| 실행 파일 | `Chromite.exe` / `Chromite.app/Contents/MacOS/Chromite` (0.1.4까지 SWT 제품의 `chromite`와 나누려고 붙인 `chromite-swing`, 2026-11-12 `Chromite`로, [launcher-name.md](launcher-name.md). macOS 폴더는 2026-11-09 `ChromiteSwing.app`에서 `Chromite.app`으로, [distribution.md](distribution.md) "macOS 앱 이름") |
| Maven 프로파일 | `product-chromite-swing` ([product/pom.xml](../../product/pom.xml)). Windows x64, macOS arm64만 빌드 |
| Maven groupId | `com.seizia.chromite` (번들, 피처, 제품 모듈) |

번들과 피처는 `plugins/pom.xml`, `features/pom.xml`의 `desktop` 프로파일(헤드리스 빌드가 아닐 때 기본 활성)에 넣었다.

```bash
mvn package -f product/aggregate/pom.xml -T1C -Pproduct-chromite-swing
```

결과물: `product/swing/target/products/com.seizia.chromite.swing.product/win32/win32/x86_64/chromite-swing/`,
`.../macosx/cocoa/aarch64/Chromite.app/`

### 시작 흐름

헤드리스 앱([com.seizia.chromite.headless](../../plugins/com.seizia.chromite.headless))과 같은 구조로 만들었다.

| 클래스 | 역할 |
|---|---|
| `ChromiteSwingActivator` (`Plugin`) | 제품 번들. `ModelPreferences.setMainBundle()`, 설정 저장소, 상태 폴더(인증서 저장소) 제공 |
| `ChromiteSwingApplication` (`DesktopApplicationImpl`) | Equinox `IApplication` 진입점 |
| `ChromiteSwingPlatform` (`BasePlatformImpl`, `DBPPlatformDesktop`) | `DesktopPlatform`(SWT)의 초기화 순서를 UI 의존 없이 재구현 |
| `SwingPlatformUI` (`DBPPlatformUI`) | 모델 계층의 UI 요청을 Swing 대화상자로 처리 |
| `MainFrame` (`JFrame`) | 메인 창. File > Exit 메뉴, 상태 표시줄 |
| `ChromiteIcons` | 창 아이콘(여러 크기) |

1. Equinox가 `ChromiteSwingApplication.start()`를 애플리케이션 스레드(main)에서 호출한다.
2. EDT에서 FlatLaf(`FlatLightLaf.setup()`)를 적용한다.
3. 작업 공간을 잠근다. `-data`가 없으면 SWT 버전과 같은 기본 작업 공간(`ChromiteData/workspace6`)을 쓴다(현재 폴더와 무관).
   잠글 수 없으면 오류 대화상자를 띄우고 끝낸다. `-data`가 없었으면 위치를 고치기 전 빌드의 작업 공간을 한 번 복사하고, 그 뒤에 처음 설정 저장소를
   만든다(`ChromiteSwingActivator.initPreferences`, [workspace-location.md](workspace-location.md)).
4. `initializeApplicationServices()` → 디버그 로그(`.metadata/dbeaver-debug.log`, 표준 출력/오류를 함께 기록) →
   `DBWorkbench.getPlatform()`으로 플랫폼을 초기화한다(인증서 저장소 → `DesktopWorkspaceImpl` → 프로젝트 → Query Manager → 탐색기 모델).
   작업 공간 형식, 기본 프로젝트 이름(`General`), 탐색기 모델(`DesktopNavigatorModel`)은 SWT 버전과 같아서 연결 목록을 공유한다.
5. `postInitialize()`로 플러그인 서비스와 연결 감시 Job을 시작한다(SWT에서는 워크벤치 창 어드바이저가 호출).
6. 작업 공간의 모든 프로젝트에서 연결 수를 세어 상태 표시줄 문구(`N connections in workspace`)를 만든다.
   모델 계층이 정상으로 떴는지 확인하는 용도다. (D단계부터 계산은 `MainFrame.describeWorkspace`에 있고, 연결을 추가·삭제하면 다시 센다.)
7. EDT에서 `MainFrame`을 열고, 창이 닫힐 때까지 애플리케이션 스레드가 기다린다(`start()`가 반환되면 Equinox가 종료되기 때문).
8. 창을 닫거나 File > Exit를 누르면 창이 dispose되고, 애플리케이션 스레드가 작업 공간을 저장하고 플랫폼을 정리한 뒤 반환한다.
   `IApplication.stop()`(외부 종료 요청)은 창을 닫아 같은 경로로 끝낸다.

제품 설정에서 `org.eclipse.core.runtime`을 시작 수준 4로 자동 시작한다. SWT 제품에서는 워크벤치 번들이 시작시키지만
Swing 제품에는 그런 번들이 없어서, 빼면 `Unable to acquire application service` 오류로 실행되지 않는다(2026-11-06 확인).

SWT 버전의 `DesktopPreferencesInitializer`(`com.seizia.chromite.core`)가 정하던 기본 설정은 Swing 제품에 없다.
A단계에서는 디버그 로그 순환 한도(`logs.files.output.maxSize`, `logs.files.output.maxCount`)만 같은 값으로 정한다.
이 값이 없으면 한도가 0이 되어 로그가 쓸 때마다 순환되어 사라진다(2026-11-06 확인).

### DBPPlatformUI 구현 현황

모든 대화상자는 EDT에서 띄운다. 호출 스레드가 EDT가 아니면 `SwingUtilities.invokeAndWait`로 결과를 기다린다.

| 메서드 | A단계 구현 | B단계에서 할 일 |
|---|---|---|
| `showError` (3종) | `JOptionPane` 오류 대화상자. 상태·예외 메시지를 줄바꿈되는 텍스트로 표시 | DB 오류별 처리(연결 끊김, 드라이버 파일 없음), 상세 정보 창 |
| `showMessageBox`, `showWarningMessageBox` | `JOptionPane` 정보·오류·경고 대화상자 | |
| `confirmAction` (3종) | 예/아니오 또는 지정 버튼/취소. 경고일 때 기본 버튼은 취소 | |
| `showUserChoice` | 선택 버튼 + "모두 적용" 체크박스(서로 배타) | |
| `showErrorStopRetryIgnore` | Stop/Retry(+Skip/Skip All), SWT `ExecutionQueueErrorDialog`와 같은 응답 매핑 | |
| `promptUserCredentials` (2종) | 사용자/비밀번호/비밀번호 저장 입력 대화상자 | |
| `promptUserPasswordChange` | 사용자/이전 비밀번호/새 비밀번호/확인 입력, 불일치 시 다시 묻기 | |
| `promptProperty` (2종), `promptText` | 한 줄/여러 줄 입력 대화상자 | |
| `acceptLicense` | 라이선스 본문 + Accept/Decline | |
| `executeInMainThread` | EDT에서 동기 실행(SWT의 `syncExec`와 같음) | |
| `executeProcess` | 콘솔 구현과 같음(실패 시 오류 대화상자) | |
| `copyTextToClipboard` | 시스템 클립보드에 일반 텍스트 | HTML 형식 |
| `executeShellProgram` | `Desktop.open`(파일) / `Desktop.browse`(URL) | |
| `showInSystemExplorer` | Windows `explorer /select,`, macOS `open -R` | |
| `openFileSystemSelector` | SWT `DesktopUI`와 같이 "지원하지 않음" 메시지 후 `null` | |
| `showNotification`, `showWarningNotification` | **로그만 남김** | 모달이 아닌 알림 팝업(피드백 동작 포함) |
| `selectObject` | **`null` 반환** | 탐색기 트리 선택 대화상자 |
| `openEntityEditor` (2종) | **아무것도 하지 않음** | 객체 편집기(속성, DDL) |
| `openConnectionEditor` | **아무것도 하지 않음** | 범용 연결 화면(MVP 2번) |
| `executeWithProgressBlocking` | **호출 스레드에서 실행, 진행 표시 없음** | Job + 진행 표시 |
| `runWithMonitor`, `runWithProgress` | **호출 스레드에서 실행, 진행 표시 없음** | 진행 대화상자 |
| `createLoadingService` | **콘솔 구현과 같음(Job 스레드에서 완료 통지)** | Swing 로딩 표시, EDT에서 완료 통지 |
| `readAndDispatchEvents` | **`false`** | EDT에서 기다릴 때 `SecondaryLoop` 사용 검토 |
| `promptAuthModelCredentials` (기본 메서드) | **인터페이스 기본값 `false`** | 인증 모델별 입력 화면 |

코드에서는 B단계 항목을 `// Phase B:` 주석으로 표시했다.

### 외부 라이브러리 연결 방식

| 라이브러리 | 버전 | 라이선스 | 출처 |
|---|---|---|---|
| FlatLaf (`com.formdev:flatlaf`) | 3.8 | Apache 2.0 | Maven Central. SHA-1 `5e06f19b28ef1fa1543fa99ac632903aa2cede6b`, SHA-256 `8d8489dee6b9512a669be7670fd2d010f6a7dcfb23b622329ce3c61f8529e76b` 확인 |

- FlatLaf jar에는 OSGi 매니페스트가 없다(`Bundle-SymbolicName` 없음). 그래서 번들 안에 넣고 `Bundle-ClassPath: ., lib/flatlaf.jar`로 쓴다.
  이 방식은 기존 `com.seizia.chromite.core`의 `lib/awt.injector-1.0.0.jar`와 같다.
- 바이너리를 커밋하지 않는다. 번들 `pom.xml`의 `maven-dependency-plugin:copy`가 `generate-resources` 단계(컴파일 전)에
  Maven Central에서 받아 `lib/flatlaf.jar`로 복사한다. 버전은 `pom.xml`의 `flatlaf.version` 한 곳에만 있다.
  `lib/`는 번들의 `.gitignore`로 제외한다.
- 다른 방법(`pomDependencies`의 `wrapAsBundle`)은 루트 POM의 공유 빌드 설정과 피처·제품 모듈까지 바꿔야 해서 쓰지 않았다.
- FlatLaf의 네이티브 라이브러리(Windows 창 장식 등)는 jar 안에 들어 있고, FlatLaf가 실행 중에 임시 폴더로 풀어서 쓴다.
- `NOTICE`에 출처를 적었다. 라이브러리를 추가하면 이 표와 `NOTICE`를 함께 갱신한다.

### 창 아이콘과 JVM 실행 방식

JBR/JetBrains 브랜드가 화면에 보이지 않게 한다.

- **창 아이콘:** 모든 최상위 창에 Chromite 아이콘을 지정한다(`ChromiteIcons`, `Window.setIconImages`).
  크기는 16, 20, 24, 32, 40, 48, 64, 128, 256이다(번들의 `icons/chromite<크기>.png`).
  `tools/branding/gen_app_icons.py`가 크기마다 그 크기의 픽셀 격자에 맞춰 그린다([branding.md](branding.md) "아이콘").
  지정하지 않으면 JBR의 기본 아이콘(JetBrains "JB")이 제목 표시줄과 작업 표시줄에 나온다.
- **대화상자:** `SwingPlatformUI`는 활성 창(없으면 보이는 프레임)을 부모로 넘겨 대화상자가 그 아이콘을 물려받는다.
  부모 없이 띄우는 대화상자는 Swing의 공유 소유 프레임(`JOptionPane.getRootFrame()`)이 소유하므로,
  시작할 때 그 프레임에도 아이콘을 지정한다. 시작 오류(작업 공간 잠김 등)는 2026-11-12부터 소유자 없는 자기 창이라 아이콘을 직접 지정하고
  작업 표시줄 단추가 생긴다([exit-process.md](exit-process.md) "원인 2").
- **JVM 실행 방식 (Windows):** Equinox 런처는 `-vm`에 따라 JVM을 다르게 띄운다(2026-11-06 확인).
  - `-vm ...\bin\javaw.exe`: 런처(`Chromite.exe`, 2026-11-12 전 `chromite-swing.exe`)가 별도 `javaw.exe` 프로세스를 띄우고 창은 그 프로세스에 속한다.
    `javaw.exe`의 실행 파일 아이콘은 JetBrains 아이콘이고, 작업 표시줄 그룹·고정도 `javaw.exe` 기준이 된다.
    창 아이콘을 지정하기 전에는 작업 표시줄에 "JB" 아이콘이 보였다.
  - `-vm ...\bin\server\jvm.dll` 또는 런처 옆 `jre/` 폴더(내장 런타임): 런처가 JVM을 자기 프로세스 안에 올린다.
    프로세스는 Chromite 아이콘의 `Chromite.exe` 하나다. 내장 런타임 배포([runtime.md](runtime.md))에서는 이 방식이 된다.
- **AppUserModelID:** 보류. 지정하려면 JNA로 `SetCurrentProcessExplicitAppUserModelID`를 부를 수 있지만, 명시적 ID를 쓰면
  같은 ID와 재실행 명령(`System.AppUserModel.RelaunchCommand`)을 가진 바로가기가 있어야 작업 표시줄 고정이 제대로 동작한다.
  설치 프로그램을 만들 때(런타임 내장 단계) 바로가기와 함께 정한다. 그 전까지는 in-process 실행으로 `Chromite.exe` 기준 그룹이 된다.

### Java 버전 결정

- 새 번들은 `Bundle-RequiredExecutionEnvironment: JavaSE-25`이고, 번들 `pom.xml`에서 `java.version`을 25로 바꾼다.
  공유 설정(`deps/dbeaver-common/root/pom.xml`의 `java.version` 21)과 루트 `pom.xml`의 `tycho-compiler-plugin` 설정은
  `${java.version}`을 참조하므로, 이 번들에서만 25로 컴파일된다. `deps/`와 공유 빌드 설정은 고치지 않았다.
- 확인 결과(2026-11-06, Tycho 5.0.4, JBR 25.0.4): 빌드 로그에 이 번들의 컴파일이 `javac [debug release 25]`로 나오고,
  만든 클래스 파일의 major 버전이 69(Java 25)다. 피처·제품 단계의 의존성 해석에도 문제가 없었다.
- 제품 실행 옵션은 `-Dosgi.requiredJavaVersion=25`다. 나머지 JVM 옵션은 SWT 제품과 같고,
  macOS의 `-XstartOnFirstThread`(SWT용, AWT를 막음)는 넣지 않았다.

### SWT 미포함 확인 (2026-11-06)

Windows x64 결과물의 `plugins/`에는 번들 128개가 있고, `swt`, `jface`, `org.eclipse.ui`, `org.eclipse.e4.ui`가 들어간 이름은 0개다
(macOS arm64 결과물은 129개, 같은 검사 0개). 런타임 피처(`com.seizia.chromite.runtime.feature`)와 DB 피처(`com.seizia.chromite.db.feature`)를
그대로 포함하고, Equinox 번들은 필요한 것만 직접 넣었다.

### A단계에서 남긴 것 (B단계 이후)

- 이전 버전 작업 공간 이전, 인스턴스 서버, CLI 명령 처리(SWT 앱의 `ChromiteApplication`에 있음). 작업 공간 선택·전환은 2026-12-15에 옮겼고 잠긴 작업 공간 무시하고 열기는 두지 않는다([workspace-switch.md](workspace-switch.md))
- SWT `DesktopPreferencesInitializer`의 나머지 기본 설정(Query Manager 기록 기간 등). Swing용 기본 설정 초기화가 필요하다.
- 설정 저장 위치: 설정은 이 번들 ID(`com.seizia.chromite.ui.swing`) 기준으로 저장된다(SWT 버전은 자기 제품 번들 기준이라 공유되지 않았다).
- 테마 전환(DataGrip풍 다크), macOS 메뉴 막대 통합, Windows AppUserModelID(위 "창 아이콘과 JVM 실행 방식")
- macOS arm64 실행은 확인하지 못했다(빌드 결과만 확인). AWT는 Equinox 런처가 만든 보조 스레드에서 시작된다.

## 구현 현황 — B단계

B단계의 목표는 SSMS식 메인 창, 실제 데이터를 보여 주는 Object Explorer, 라이트/다크 테마다.
SQL 편집기, 결과 그리드, 연결 화면은 C단계에서 만든다.

### 화면 배치

```
┌ 메뉴(File · View · Help, FlatLaf 통합 제목 표시줄 안) ─────────────────────────┐
│ Object Explorer │ 문서 탭 (Welcome)                        │ Properties      │
│  [Refresh] [×]  │                                          │  [×]            │
│  연결            ├──────────────────────────────────────────┤  이름 / 종류     │
│   └ Tables      │ Results | Messages                  [×] │  속성 표         │
│      └ 테이블    │                                          │                 │
├─────────────────┴──────────────────────────────────────────┴─────────────────┤
│ 상태 표시줄 (N connections in workspace)                                       │
└──────────────────────────────────────────────────────────────────────────────┘
```

| 클래스 | 역할 |
|---|---|
| `MainFrame` | 메인 창. 분할 창 3개, 메뉴, 상태 표시줄, 창·도구 창 배치 저장, 알림 표시 |
| `ToolWindow` | 도구 창 하나(분할 창의 한쪽). 머리말(제목, 숨기기 아이콘 `—`. 디자인 적용 전에는 도구 단추와 `×`), View 메뉴 토글, 크기·표시 여부 저장 |
| `ObjectExplorerPanel` | 탐색기 트리 |
| `PropertiesPanel` | 선택한 노드의 이름·종류·설명과 속성 표 |
| `NodeIcons` | 노드 아이콘(`DBPImage`) → Swing `Icon` |
| `ChromiteTheme`, `ChromiteLightLaf`, `ChromiteDarkLaf` | 테마와 그 저장 |
| `AboutDialog` | Help > About Chromite |
| `ProgressDialog`, `NotificationToast` | `DBPPlatformUI`의 진행 대화상자, 비모달 알림 |
| `SwingConnectionService` | `DBServiceConnections` 구현(탐색기에서 연결 열기) |
| `JsvgLogManager` | JSVG 로깅 공급자(JSVG 번들이 필수로 요구하는 능력, 아래 "외부 라이브러리") |

- **분할 구조:** Object Explorer | ((문서 탭 / Results·Messages) | Properties). Properties는 SSMS처럼 문서와 결과 옆에 세로로 길게 붙는다.
  창을 키우면 늘어난 공간은 문서 영역이 가져가고 도구 창 크기는 그대로다(오른쪽·아래 분할 창의 `resizeWeight = 1`).
- **숨기기:** View 메뉴 토글(Object Explorer F8, Properties F4, Results Ctrl+R, SSMS와 같은 단축키) 또는 도구 창의 `×`.
  숨긴 컴포넌트는 분할 창에서 빼지 않고 `setVisible(false)`로 감추고 구분선 크기를 0으로 둔다(테마 전환이 숨은 창에도 적용되게).
- **Results / Messages:** 지금은 자리 표시용 내용만 있다. 탭 줄 오른쪽에 숨기기 단추가 있다(FlatLaf `JTabbedPane.trailingComponent`).
- **문서 탭:** Welcome 탭 하나. SQL 편집기 탭은 C단계에서 넣는다. (2026-11-06 Welcome 탭을 없애고 빈 문서 영역으로 바꿈: "빈 문서 영역")
- **메뉴:** File(Exit), View(도구 창 3개, Theme > Light/Dark), Help(About Chromite). F5는 쿼리 실행용으로 비워 둔다.
- **About:** 제품명, 부제, 버전, 저작권("© 2026 Chromite contributors. Based on DBeaver Community © DBeaver Corp"), 링크 세 줄
  (제품 사이트 https://chromite.seizia.com, 그 아래 저장소 https://github.com/froiibn/chromite, 누르면 기본 브라우저로 연다.
  그 아래 서드파티 라이선스 목록, [third-party-licenses.md](third-party-licenses.md) "구조").
  제품명·부제·저작권은 `plugin.xml` 제품 확장의 속성에서 읽는다. 제품 사이트 주소는 업데이트 사이트 상수 `UpdateService.ORIGIN_TEXT`를
  다시 쓴다(사이트와 업데이트가 한 주소, [distribution.md](distribution.md) "결정 사항").
  버전은 SWT 버전과 같이 제품 번들 버전(`GeneralUtils.getPlainVersion()`)이라, Swing 번들 버전을 제품 버전과 같은 `26.2.5`로 바꿨다
  (SWT의 제품 번들 `com.seizia.chromite.ui.app.standalone`과 같은 방식. 이전 `1.0.0`은 About에 그대로 나왔다).
  (2026-11-15 제품 사이트 링크 추가, 앱 변경 #120. 2026-12-28 라이선스 목록 링크 추가, 작업 965)

### 도킹 라이브러리 검토 (ModernDocking 대 `JSplitPane`)

B단계는 `JSplitPane`만 쓴다. (2026-11-06 사용자가 끌어서 옮기기·떠 있는 창을 요청해 ModernDocking으로 바꿨다: "도구 창 도킹". 아래는 B단계 당시 판단이다.)

- B단계 배치는 SSMS의 기본 배치 하나(고정 위치의 도구 창 3개 + 문서 탭)이고, 필요한 동작은 크기 조절·숨기기·저장뿐이라 분할 창으로 충분하다.
- ModernDocking(MIT)을 쓰면 OSGi 매니페스트 없는 jar를 FlatLaf처럼 빌드 때 받아 `Bundle-ClassPath`에 넣고, `NOTICE`·체크섬을 관리하고,
  라이브러리 자체의 배치 저장 형식(XML)을 따라야 한다. 지금 얻는 것(끌어다 놓기, 떠 있는 창, 자동 숨김)에 비해 의존성과 테마·포커스 문제를 살필 범위가 크다.
- 도구 창은 `ToolWindow` 하나로 감싸 두었으므로, 끌어다 놓기나 떠 있는 창이 필요해지면 `ToolWindow`와 `MainFrame`의 배치 부분만 도킹 라이브러리로 바꾸면 된다.

### Object Explorer 데이터 흐름과 스레드

1. 트리 뿌리(보이지 않음)는 활성 프로젝트의 `DBNProject`다. 첫 단계에 `DBNProject.getDatabases()`의 자식(연결 폴더 `DBNLocalFolder`, 연결 `DBNDataSource`)을 읽는다.
   탐색기 모델은 SWT 버전과 같은 `DBWorkbench.getPlatform().getNavigatorModel()`(`DesktopNavigatorModel`)이다.
2. 자식이 있을 수 있는 노드(메타데이터만 보고 DB를 읽지 않음)에는 "Loading…" 자식을 미리 넣어 펼칠 수 있게 한다.
   SWT 트리와 달리 탐색 불가 항목도 자식으로 친다("Object Explorer 후속 수정" 절).
3. 노드를 펼치면(`TreeWillExpandListener`) `AbstractJob`을 예약하고, Job 스레드에서 `DBNNode.getChildren`을 부른 뒤 숨은 객체를 빼고 정렬한다.
   EDT에서는 모델을 읽지 않는다.
4. 결과는 `SwingUtilities.invokeLater`로 EDT에서 트리 모델에 반영한다(`nodeStructureChanged`, 펼친 상태 유지). 노드마다 읽기 번호를 두어
   새로 고침으로 더 새 읽기가 시작되었으면 늦게 끝난 이전 결과를 버린다.
5. **연결:** 연결 노드의 자식을 읽으면 `DBNDatabaseNode.getChildren` → `initializeNode` → `DBUtils.initDataSource` →
   `DBWorkbench.getService(DBServiceConnections.class).initConnection(monitor, …)`로 연결한다
   ([DBNDatabaseNode.java:221-243](../../plugins/com.seizia.chromite.model/src/com/seizia/chromite/model/navigator/DBNDatabaseNode.java),
   [DBUtils.java:2792-2808](../../plugins/com.seizia.chromite.model/src/com/seizia/chromite/model/DBUtils.java)).
   SWT 제품에서는 `com.seizia.chromite.core`의 `UIServiceConnectionsImpl`이 이 서비스인데 Swing 제품에는 없어서, 서비스가 없으면
   연결하지 않고 "Connection was canceled"로 끝난다. 그래서 `SwingConnectionService`를 `com.seizia.chromite.service` 확장으로 등록했다.
   SWT `DataSourceHandler.connectToDataSource`의 UI 없는 부분(이미 연결 중이면 그 Job을 기다림, 모델 계층의 `ConnectJob`을 탐색기 Job 스레드에서 `runSync`)을 옮겼다.
   공유 자격 증명 확인(팀/클라우드 기능)과 기능 사용 통계는 옮기지 않았다.
6. **오류:** Job에서 난 예외는 `DBWorkbench.getPlatformUI().showError`(`SwingPlatformUI`)로 보여 주고, 노드를 접고 "Loading…" 자식을 되돌려 다시 펼치면 다시 읽는다.
   연결 실패·취소(`DBInterruptedException`)는 연결 서비스가 이미 알렸으므로 다시 알리지 않는다.
7. **새로 고침:** Object Explorer 머리말의 Refresh 단추, 오른쪽 클릭 메뉴 "Refresh", 트리에 초점이 있을 때 F5로 한다(트리 밖의 F5는 쿼리 실행).
   선택한 노드에 `DBNNode.refreshNode(monitor, …)`를 부른 뒤 자식을 다시 읽는다. 고른 것이 없으면 메모리의 연결 목록을 다시 보일 뿐이고,
   서버도 연결 파일도 읽지 않는다(밖에서 바뀐 연결 파일은 [connection-files.md](connection-files.md) "밖에서 바뀐 파일"). 보이던 자식은 읽는 동안 그대로 두고 읽은 결과와 합쳐
   펼친 하위 노드·선택·스크롤 위치를 지키며, 새로 고침이 조상 노드로 넘어가면 그 조상 아래를 같은 방식으로 합친다(아래 "Object Explorer 새로 고침과 펼친 상태").
   자식을 읽지 않은 노드(잎, 펼친 적 없는 노드)는 객체만 다시 읽고 자식은 읽지 않는다. 연결되지 않은 연결 노드는 읽으면 연결이 열리므로
   다시 그리기만 한다(아래 "Object Explorer 잎 노드의 새로 고침").
8. **그리기는 DB를 읽지 않는다(2026-11-22, 앱 변경 #164).** 셀 렌더러(아이콘, 이름, 회색 보조 글자, 도구 설명, 기본값 굵게)는 모델이 메모리에 가진
   것만 쓴다. 렌더러는 Swing이 줄마다·그릴 때마다 부르므로, 거기서 서버를 읽으면 메타데이터 연결이 바쁠 때 창 전체가 멈추고 무효화와 겹치면 교착된다.
   아직 읽지 않은 값은 그리지 않고(기본 스키마는 보통 글꼴), 모델이 작업 스레드에서 읽은 뒤 그 가지를 다시 그릴 때 나타난다
   ([swing-explorer-productivity.md](swing-explorer-productivity.md) "기본값 굵게 표시").
9. **선택:** 선택이 바뀌면 Properties에 노드를 넘긴다. 더블클릭은 Swing 트리의 기본 동작(펼치기·접기)만 하고, 객체 편집기는 C단계 이후다.

### Properties

- 머리말에 이름(`getNodeDisplayName`), 종류(`getNodeTypeLabel`), 설명(`getNodeDescription`)을 보여 준다.
- 속성 표는 SWT 속성 보기와 같은 모델을 쓴다(`NavigatorAdapterFactory`의 변환): 노드가 감싼 객체(`DBSWrapper.getObject()`, 아니면 노드)가
  `DBPPropertySource`면 그것을, 아니면 `PropertyCollector`로 `@Property` 게터를 모은다. 둘 다 `com.seizia.chromite.model`에 있고 UI에 의존하지 않아 그대로 쓸 수 있었다.
- 값 읽기는 게으른 속성(DB 조회가 필요한 값)을 포함하므로 백그라운드 Job에서 모니터를 넘겨 읽는다. 선택이 바뀌면 이전 Job을 취소한다.
  범주가 있는 속성은 범주 이름 줄(굵게) 아래에 모은다. 읽기 전용이다.

### 노드 아이콘

- `DBNNode.getNodeIcon()`은 `DBIcon`이고 위치는 `platform:/plugin/<번들>/<경로>`다. `Bundle.getEntry`로 번들 안의 파일을 직접 찾는다(SWT `SwtIcons`와 같은 위치 규칙).
- DBeaver 트리 아이콘은 대부분 SVG다(예: `com.seizia.chromite.model/icons/tree`에 SVG 73개, PNG 2개). 그래서 PNG만 읽는 방식으로는 부족하고,
  SVG는 JSVG로 읽어 그릴 때마다 벡터로 그린다(HiDPI에서도 선명). PNG는 `@2x` 파일이 있으면 `BaseMultiResolutionImage`로 묶는다.
- 상태 겹침 아이콘(`DBIconComposite`, 예: 연결됨 표시)은 기본 아이콘 네 모서리에 겹쳐 그린다(SWT `OverlayImageDescriptor`와 같음).
- 읽을 수 없는 아이콘은 `DBIcon.TYPE_UNKNOWN`, 그것도 없으면 Look and Feel의 트리 잎 아이콘으로 대신한다. 위치별로 캐시한다(실패도 캐시).
- 아이콘 파일은 DBeaver 번들의 것(Apache 2.0)을 그대로 쓴다. JetBrains·Microsoft 아이콘은 쓰지 않는다.
- (디자인 적용, 2026-11-06) 자주 보는 모델 아이콘은 Chromite 아이콘 팩으로 바꿔 그리고, 연결의 PNG 겹침 아이콘 대신 상태 점을 쓴다. 아래 "디자인 적용"과
  [design-spec.md](design-spec.md) "적용 현황 — 아이콘 팩"을 본다.

### 테마

| 테마 | 클래스 | 바탕 | 바꾼 값 (`<클래스>.properties`) |
|---|---|---|---|
| Light (DataGrip New UI Light) | `ChromiteLightLaf` | `FlatLightLaf` | 디자인 토큰 전체(색, 치수, 글꼴). B단계에는 SSMS풍 강조색 `#0078d4`, 바탕 `#f3f3f3`만 바꿨다 |
| Dark (DataGrip New UI Dark) | `ChromiteDarkLaf` | `FlatDarkLaf` | 디자인 토큰 전체. B단계에는 `FlatDarculaLaf` 기반에 바탕·글자·강조색만 바꿨다 |

- 2026-11-06 디자인 적용으로 두 테마 모두 DataGrip New UI 값을 쓴다. 값과 FlatLaf 키는 [design-spec.md](design-spec.md) "디자인 토큰", 적용 결과는 같은 문서 "적용 현황"에 있다.
- FlatLaf는 Look and Feel 클래스 계층마다 "클래스 이름.properties"를 읽어 덮어쓴다. 그래서 외부 테마 파일 없이 색 변수 몇 개만 바꿨다.
  JetBrains·Microsoft의 테마 파일과 아이콘은 쓰지 않고 색감만 참고했다.
- View > Theme에서 바꾸면 바로 `FlatLaf.setup()` + `FlatLaf.updateUI()`로 열린 모든 창을 다시 그리고, 설정에 저장해 다음 시작에도 쓴다.
  Look and Feel 색을 쓰는 직접 만든 테두리(상태 표시줄, 도구 창 머리말)는 `updateUI()`에서 다시 만든다.
- 스크롤바 트랙은 스크롤하는 내용(뷰)의 바탕색으로 칠한다(`ChromiteScrollBarUI`). 편집기는 트리 갱신이 끝난 뒤 테마 색을 다시 적용하므로,
  스크롤바 UI가 뷰·뷰포트의 `background`·`opaque` 변경을 듣고 스크롤바를 다시 그린다(2026-11-07, 그 전에는 트랙이 옛 테마 색으로 남았다).
- 시작 순서: 작업 공간을 잠그기 전에는 설정을 읽을 수 없으므로(인스턴스 위치가 정해지기 전) 시작 오류 대화상자용으로 운영체제 설정의 테마를 먼저 설치하고
  (2026-11-11까지는 라이트), 메인 창을 열기 직전에 저장된 선택의 테마로 바꾼다([swing-options.md](swing-options.md) "테마"). 저장된 밀도(View > Compact Mode)가 기본(B)과 다를 때도 이때 다시 설치한다.
- View > Compact Mode(2026-11-08): 테마와 따로 저장하는 밀도 전환이다. 테마를 다시 설치하는 같은 길로 바로 바뀐다(다시 시작하지 않음).
  값과 구현은 [design-spec.md](design-spec.md) "적용 현황 — 촘촘한 모드".

#### 테마를 바꿀 때의 콤보 글 칸 (2026-12-26, 작업 734)

라이브러리 쿼리를 연 뒤 테마를 바꾸면 `NullPointerException`이 났고, 창이 반만 새 테마가 된 채 다시 시작할 때까지 테마를 바꿀 수 없었다.

- **원인:** Swing의 콤보 UI는 자기가 만든 편집기(`UIResource`)를 테마를 바꿀 때 버린다. 먼저 `setEditor(null)`을 부르므로 `editor` 속성을 듣던 코드(`QueryLibraryDefaultsPicker`,
  `QueryParameterForm`)는 편집기가 없는 순간에 불린다. 예외로 UI 떼기가 중간에 멈춘 콤보는 편집기를 잃어 그 뒤의 테마 변경도 모두 거기서 멈춘다.
- **같은 원인:** 글 칸을 필드에 잡아 둔 화면은 버려진 칸을 읽었다. 연결 대화상자를 연 채 테마가 바뀌면(시스템 테마 따르기) 서버 이름 칸이 비고 새로 적은 값은 저장되지 않으며,
  DB 칸도 비었다. Oracle의 TNS 별칭과 NLS 칸도 같다. 모든 콤보에서 입력을 끝내지 않은 글이 사라졌다(Agent 창의 DB 칸 등).
- **고침:** Look and Feel의 콤보 UI를 `ChromiteComboBoxUI`로 등록한다. 만드는 편집기가 `UIResource`가 아니라서 테마를 바꿔도 같은 글 칸, 리스너, 글, 캐럿이 남는다. 다시 설치하면서 고른 항목을
  칸에 다시 쓰는 것도 막는다. 새 화면은 `combo.getEditor().getEditorComponent()`에 리스너를 한 번만 붙이면 되고 `editor` 속성을 듣지 않는다.
- 자기 편집기를 넣는 `ConnectionDatabaseList`는 편집기가 붙는 동안 칸의 글을 지키도록 따로 고쳤다.
- Swing이 테마를 바꿀 때 버리는 다른 부분: 글 칸의 기본 하이라이터(캐럿도 같다). 16진수 편집기의 찾은 바이트 표시가 사라져 자기 하이라이터를 쓰게 했다.

### 설정 저장 위치

테마, 창 위치·크기·최대화 여부, 도구 창 크기·표시 여부는 이 번들의 설정 저장소(`BundlePreferenceStore`, 작업 공간
`.metadata/.plugins/org.eclipse.core.runtime/.settings/com.seizia.chromite.ui.swing.prefs`)에 저장한다.

| 키 | 값 |
|---|---|
| `ui.theme` | `SYSTEM` / `LIGHT` / `DARK`. 없으면 `SYSTEM`(운영체제 설정 따르기, 2026-11-11 앱 변경 #38, [swing-options.md](swing-options.md) "테마") |
| `ui.iconStyle` | `DUOTONE`(기본) / `COLOR` (디자인 적용) |
| `sqlEditor.font.family`, `sqlEditor.font.size` | 편집기 글꼴 이름(없으면·설치되지 않았으면 Cascadia Mono), 크기(기본 13) (2026-11-06) |
| `sqlEditor.color.<light\|dark>.<항목>` | 바꾼 편집기 색만: `rrggbb[,bold][,italic]`. 항목은 `text`, `keyword`, `operator`, `function`, `string`, `number`, `comment`, `data_type`, `variable`, `background`, `current_line`, `selection`, `line_number`, `current_line_number` (2026-11-06) |
| `mainWindow.bounds`, `mainWindow.maximized` | `x,y,너비,높이`(최대화 전 크기), 최대화 여부 |
| `results.size` | Results 높이. 도구 창 배치는 2026-11-06부터 배치 파일과 `<id>.restorePlace`("도구 창 도킹"). 표시 여부(`results.visible`)는 2026-11-07부터 저장하지 않는다("Results 자동 숨김") |

- Java Preferences 대신 이 저장소를 고른 이유: SWT 버전도 화면 설정을 작업 공간 설정에 둔다. Windows에서 Java Preferences는 레지스트리에 쓰므로
  작업 공간을 복사해 하는 스모크 테스트가 사용자 설정을 바꾸게 되고, 작업 공간과 함께 옮겨지지도 않는다. 기본 작업 공간은 사용자별 폴더에 있어 "사용자별 저장"도 된다.
- 창 배치는 창을 닫을 때 한 번 저장하고, 테마는 바꿀 때 바로 저장한다. 저장된 창 위치가 어느 화면에도 없으면(모니터 분리 등) 기본 크기로 가운데에 연다.
- 이 저장소는 기본값과 같은 값을 저장하지 않고 지운다(`BundlePreferenceStore.putBoolean` 등). 그래서 도구 창의 기본값(표시함, 기본 크기)을
  `setDefault`로 먼저 선언한 뒤 읽는다. 선언하지 않으면 숨김(`false`)이 저장되지 않아 다음 시작에 다시 보였다(2026-11-06 스모크 테스트에서 발견).

### DBPPlatformUI B단계 구현

| 메서드 | B단계 구현 |
|---|---|
| `runWithProgress`, `runWithMonitor` | EDT에서 부르면 작업을 `AbstractJob`으로 돌리고 모달 진행 대화상자(`ProgressDialog`, 도넛 스피너와 작업 이름(2026-11-12까지는 길이를 모르는 막대, 앱 변경 #60), Cancel)에서 기다린다. 다른 스레드면 그 스레드에서 실행 |
| `executeWithProgressBlocking` | SWT `DesktopUI`와 같은 Job. EDT에서는 진행 대화상자에서 기다리고(취소 시 `runnable.cancel()`), 다른 스레드는 `join` |
| `showNotification`, `showWarningNotification` | 로그 + 메인 창 오른쪽 아래의 비모달 알림(`NotificationToast`, 레이어 창에 올림(대화상자가 열려 있으면 그 대화상자가 소유한 창에 담아 대화상자의 오른쪽 위, 아래쪽 동작 단추를 가리지 않게), 몇 초 뒤 사라짐, 누르면 `feedback` 실행). 2026-12-15부터 정보 알림 끄기·닫힘 시간·작업 완료 소리 설정([swing-notifications.md](swing-notifications.md)) |

- 진행 대화상자는 짧은 작업에서 깜빡이지 않도록 처음 300ms는 대화상자 없이 기다린다(SWT의 짧은 대기와 같은 방식).
  기다리는 동안 EDT는 모달 대화상자의 이벤트 루프에 있으므로, 작업이 `invokeAndWait`로 띄우는 대화상자(비밀번호 입력 등)도 정상으로 뜬다.
- 취소(2026-11-22, 앱 변경 #161): `runTask`의 작업이 취소 1.5초 뒤에도 메타데이터 세션의 DB 호출 안에 있으면(바쁜 연결을 기다림, 응답 없는 연결) 창을 닫고
  호출한 쪽에 `DBInterruptedException`을 돌려준다. 작업은 그대로 끝나게 두고 결과와 오류는 버린다. `waitForJob`과 메타데이터가 아닌 작업은 전처럼 끝날 때까지
  기다린다([cancel-busy-connection.md](cancel-busy-connection.md)).
- 남은 항목(코드에 `// Phase C:`로 표시): `showError`의 DB별 처리와 상세 정보 창, `selectObject`(탐색기 선택 대화상자),
  `openEntityEditor`(객체 편집기), `openConnectionEditor`(범용 연결 화면), `createLoadingService`(Swing 로딩 표시, EDT에서 완료 통지),
  `copyTextToClipboard`의 HTML 형식, `readAndDispatchEvents`, `promptAuthModelCredentials`(인터페이스 기본값 `false`).

### 외부 라이브러리 (B단계 추가)

| 라이브러리 | 버전 | 라이선스 | 출처 |
|---|---|---|---|
| JSVG (`com.github.weisj.jsvg`) | 2.1.0 | MIT | Eclipse 2026-09 릴리스 저장소(빌드 대상 플랫폼)의 OSGi 번들. SHA-1 `c1a403f318de302fa81e4403fe8fb4bd6056a41f`, SHA-256 `a538142d27c57c55066da02a535cc8eee3afd0d37b3daff8eba6344bd0ffc1b6` 확인 |

- 이미 OSGi 번들(매니페스트에 `Bundle-License: MIT`, jar 안에 `META-INF/LICENSE`)이라 FlatLaf처럼 jar를 받아 넣을 필요 없이 `Require-Bundle`로 쓰고,
  Swing 피처(`com.seizia.chromite.swing.feature`)에 넣었다. 번들이 요구하는 SPI Fly(`org.apache.aries.spifly.dynamic.bundle`)는 런타임 피처에 이미 들어 있다.
- **SWT가 끌려 들어오는 문제:** JSVG 번들은 `Require-Capability`로 `osgi.serviceloader`(`com.github.weisj.jsvg.logging.LogManager` 공급자)를
  필수로 요구한다. Eclipse 저장소에서 이 능력을 제공하는 것은 SWT 조각 `org.eclipse.swt.svg`뿐이라, JSVG만 피처에 넣은 첫 빌드에서는
  p2가 `org.eclipse.swt`, `org.eclipse.swt.svg`, `org.eclipse.swt.win32.win32.x86_64`를 제품에 넣었다(2026-11-06 확인).
  그래서 Swing 번들이 같은 능력을 제공한다: `MANIFEST.MF`의 `Provide-Capability: osgi.serviceloader;…;register:=…JsvgLogManager`,
  `META-INF/services/com.github.weisj.jsvg.logging.LogManager`, `JsvgLogManager`(JSVG 로그를 Chromite 로그로 보냄).
  SPI Fly가 동작하지 않으면 JSVG는 기본 로거(java.util.logging)를 쓰며, 아이콘 그리기에는 영향이 없다.
- FlatLaf의 SVG 아이콘(`flatlaf-extras`의 `FlatSVGIcon`)도 JSVG를 쓰므로, JSVG를 직접 쓰고 `flatlaf-extras`는 넣지 않았다.
- `NOTICE`에 출처를 적었다.

### 확인 (2026-11-06)

- 빌드: `-Pproduct-chromite-swt,product-chromite-swing` BUILD SUCCESS. Swing 결과물 번들 수는 Windows x64 129개, macOS arm64 130개(A단계 + JSVG)이고,
  이름에 `swt`, `jface`, `org.eclipse.ui`, `org.eclipse.e4.ui`가 들어간 번들은 둘 다 0개다.
- Windows에서 in-process JVM(`-vm …\bin\server\jvm.dll`)으로 샘플 SQLite 연결이 있는 작업 공간 사본을 열어 키보드로 확인했다:
  연결 펼치기(연결됨, 연결 아이콘에 연결 표시) → 폴더(테이블, 뷰, 인덱스, 시퀀스, 테이블 트리거, 데이터 타입) → 테이블 12개 → 테이블 선택 시 Properties 표.
  Refresh 단추, Results 숨기기(Ctrl+R)·Properties 숨기기(F4), 실행 중 다크 테마 전환, About, 다시 시작했을 때 다크 테마와 숨긴 Properties 복원.
- 디버그 로그(`.metadata/dbeaver-debug.log`)에 ERROR/Exception 없음.
- macOS 실행은 확인하지 못했다.

### B단계에서 남긴 것 (C단계 이후)

- **SQL 편집기:** RSyntaxTextArea 기반 편집기 탭, F5 실행(선택 1자 이상이면 선택, 아니면 전체), SQL Server `GO` 배치 묶기를
  `SQLQueryExecuteJob`·`SQLQueryExecuteHandler`로 연결("F5와 GO 배치를 실행 계층에 연결하는 방법").
- **결과 그리드:** Results 탭에 결과 표 쌓기(자체 `DBDDataReceiver` + `AbstractTableModel`), Messages 탭에 행 수·경고·PRINT 출력.
- 탐색기: 활성 프로젝트 전환, 객체 편집기, Script as, 필터. (Script as와 DDL 보기는 E단계에서 구현했다)
  (연결 화면·연결 명령과 모델 이벤트로 트리 갱신은 D단계에서 구현했다. "구현 현황 — D단계")
- 위 "DBPPlatformUI B단계 구현"의 남은 항목.
- ~~도킹(끌어다 놓기, 떠 있는 창)이 필요해지면 ModernDocking 재검토.~~ 2026-11-06 도입("도구 창 도킹").

## 구현 현황 — C단계

C단계의 목표는 SSMS식 SQL 편집기와 결과 창이다: 편집기 탭을 열고, F5로 실행하고, 결과 표와 메시지를 본다.

### 구성

| 클래스 | 위치 | 역할 |
|---|---|---|
| `SqlEditorPanel` | Swing 번들 | 편집기 탭 하나(SSMS 쿼리 창). 도구 막대(Execute, Cancel, 연결 이름), RSyntaxTextArea 편집기, 쿼리 상태 줄, 실행 흐름 |
| `QueryResultsView` | Swing 번들 | 편집기 하나의 Results(결과 표 쌓기) / Messages(메시지) 내용 |
| `ResultSetGrid` | Swing 번들 | 결과 집합 하나의 읽기 전용 표(`JTable` + `AbstractTableModel`, 행 번호 머리글) |
| `ResultSetGridReceiver` | Swing 번들 | 엔진이 Job 스레드에서 부르는 `DBDDataReceiver`. 값을 표시 문자열로 바꿔 모은다 |
| `SQLScriptBatches` | `model.sql`, `com.seizia.chromite.model.sql.exec` | 편집기 텍스트 → 실행할 요소. 배치 구분자가 있는 방언은 `GO` 사이 문장을 쿼리 하나로 묶는다 |
| `MainFrame` (변경) | Swing 번들 | New Query(메뉴·도구 막대), Query 메뉴(F5, 취소), 닫을 수 있는 편집기 탭, 활성 편집기의 결과를 아래 탭에 끼우기 |
| `ObjectExplorerPanel` (변경) | Swing 번들 | 오른쪽 클릭 "New Query", 선택한 노드의 연결 조회 |

### 편집기 열기

- Object Explorer에서 연결이나 그 아래 아무 노드를 오른쪽 클릭 → **New Query**: 그 노드의 연결(`DBNDatabaseNode.getDataSourceContainer()`)로 연다.
- **File > New Query (Ctrl+N)**, 메뉴 아래 도구 막대의 **New Query**: 활성 문서 탭의 연결(쿼리 창이면 그 창의 현재 DB/스키마까지), 탭이 연결을 모르면
  Object Explorer에서 선택한 연결. 둘 다 없으면 안내 메시지(2026-11-22, 아래 "새 쿼리는 활성 탭의 연결과 DB로").
- 탭 제목은 SSMS처럼 `SQLQueryN.sql - <연결 이름>`(N은 실행 중 1부터 증가). 창에 서버 세션이 있으면 끝에 그 세션 번호 `(52)`가 붙는다
  ([swing-sql-editor-session-ui.md](swing-sql-editor-session-ui.md) "탭의 세션 번호", 2026-11-28). 편집기 탭에는 닫기 단추가 있고(FlatLaf `tabClosable`, 탭 줄은 여러 줄로 감지 않고 한 줄 스크롤), 닫으면 실행 중인 쿼리를 취소한다.
  아직 파일 저장이 없어서 닫을 때 저장 여부를 묻지 않는다. (E단계에서 파일 열기·저장과 닫을 때 저장 확인을 넣고, 제목에 고침 표시 `*`를 붙였다)
- 연결은 편집기를 열 때가 아니라 실행할 때 필요하면 연다(SSMS는 열 때 연결한다. 연결 실패를 실행 결과와 같은 곳에서 다루기 위해 실행 시점으로 했다).

### 편집기 (RSyntaxTextArea)

- `RSyntaxTextArea`(`SYNTAX_STYLE_SQL`) + `RTextScrollPane`(줄 번호). 실행 취소·다시 실행, 괄호 짝 표시 등은 라이브러리 기본 기능이다.
- 색은 테마마다 RSyntaxTextArea 테마 XML(`SqlEditorLight.xml`, `SqlEditorDark.xml`)로 정한다. C단계에는 라이트가 SSMS풍이었고,
  디자인 적용(2026-11-06)에서 두 테마 모두 DataGrip New UI 색으로 바꿨다가, "편집기 글꼴과 SQL 색"(2026-11-06)에서 SSMS 색으로 바꿨다
  ([design-spec.md](design-spec.md) "SQL 구문 색"). 색값만 옮겼고 SSMS·DataGrip의 테마 파일은 쓰지 않았다. 사용자가 Options에서 바꾼 색은 XML 위에 덮어쓴다(`EditorColors`).
  글꼴은 XML이 아니라 코드에서 정한다(`EditorFont`, Cascadia Mono 합성 글꼴. 2026-11-06 전에는 Look and Feel의 `monospaced.font`).
- 테마 전환: Look and Feel이 바뀌면(`updateUI`) 트리 갱신이 끝난 뒤(`invokeLater`) 현재 테마의 XML을 다시 적용한다. 거터(줄 번호) 색도 테마가 정하므로
  처음 적용은 스크롤 창을 만든 뒤에 한다.
- 구문 강조는 RSyntaxTextArea의 일반 SQL 규칙이다. DBeaver의 방언별 키워드는 아직 연결하지 않았다. (자동완성은 F단계에서 연결했다, "구현 현황 — F단계")
  → 2026-11-06 연결함: `SqlTokenClassifier`가 편집기 연결의 방언으로 키워드·함수·자료형을 고친다("편집기 글꼴과 SQL 색").

### 실행 흐름 (F5)

1. **범위:** 선택이 1자 이상이면 선택, 아니면 전체 텍스트("쿼리 실행 사양"). 공백뿐이면 실행하지 않는다.
   범위는 전체 텍스트 안의 위치로 넘기므로 쿼리의 위치가 편집기 위치와 같다(오류 줄 번호 계산에 씀).
2. **준비 Job (`AbstractJob`):** 연결이 없으면 `DBUtils.initDataSource`(→ `SwingConnectionService`)로 연결한다. 실행 문맥은 연결의 기본(주) 문맥
   (`DBUtils.getDefaultContext(dataSource.getDefaultInstance(), false)`)이다. 그다음 `SQLScriptBatches.extractQueries`로 나눈다.
3. **실행 Job:** `SQLQueryExecuteJob`을 만들어 예약한다(`runDirectly`가 아니라 예약하는 것은 `DataSourceJob`의 연결 잡기 `acquire/release`를 그대로 쓰기 위해서).
   EDT는 기다리지 않는다. 실행 중에는 상태 줄의 경과 시간이 0.25초마다 바뀐다.
4. **취소:** 메인 창 SQL Editor 도구 막대의 중지(■) 또는 Query > Cancel Executing Query(Alt+Break). 지금 도는 Job(준비 또는 실행)을 취소한다.
   준비 Job이 실행 Job을 예약하는 순간과 겹치지 않도록 같은 잠금 안에서 취소 표시를 확인하고 예약한다. 실행 Job의 취소는 `AbstractJob`이 실행 중인 문장을 취소한다.
5. **끝:** 실행 Job의 `done` 이벤트(또는 준비 단계의 조기 종료)에서 EDT로 상태를 마무리한다. 실행마다 `Execution` 객체를 두어, 끝난 실행의 늦은 결과가 다음 실행 화면에 섞이지 않게 한다.

- **커밋·오류 처리·최대 행 수:** 커밋 방식은 엔진 기본값 `NO_COMMIT`(연결의 자동 커밋 설정을 그대로 따름), 최대 행 수는 연결의
  `ModelPreferences.RESULT_SET_MAX_ROWS`(기본 200). 오류 처리는 2026-11-07부터 Options > Query Execution 설정을 넘긴다(멈춤 = `STOP_COMMIT`,
  건너뛰고 계속 = `IGNORE`). 그 전에는 엔진 기본값 `STOP_ROLLBACK`이어서 오류로 멈춘 스크립트가 수동 커밋 세션의 열린 트랜잭션을 묻지 않고 롤백했다
  ([swing-options.md](swing-options.md) "오류 처리와 트랜잭션").
- **핸들러(`SQLQueryExecuteHandler`):** `getDataReceiver`는 결과 집합마다 `ResultSetGridReceiver`를 만든다. `handleExecutionError`는 대화상자를 띄우지 않고
  `STOP`을 돌려준다(오류는 Messages 탭에 이미 썼다. 쿼리를 보내기 전에 난 오류 — 매개변수, pragma, 제어 명령 — 는 여기서 Messages에 쓴다).
  나머지(확인 대화상자, 설정값)는 인터페이스 기본 구현(`DBPPlatformUI` = `SwingPlatformUI`)이다.
- **스크립트 문맥:** 실행마다 새 `SQLScriptContext`(부모 없음, 매개변수 입력기 없음). 제어 명령 출력(`@echo` 등)은 Messages 탭에 쓴다.

### GO 배치 (`SQLScriptBatches`)

- 방언에 배치 구분자가 있으면(`SQLSyntaxManager.getBatchDelimiters()`, SQL Server·Sybase의 `GO`. 설정 `SCRIPT_IGNORE_NATIVE_DELIMITER`를 켜면 없음)
  `extractScriptQueries(..., includeBatchDelimiterElements = true)`로 나누고, 두 `SQLBatchDelimiterElement` 사이의 `SQLQuery`들을 첫 문장 시작부터 마지막 문장 끝까지의
  원문 그대로 `SQLQuery` 하나로 합친다(사이의 `;`·주석 포함, 매개변수는 합친 범위에서 다시 찾음). 문장이 하나뿐인 배치는 파서가 만든 쿼리를 그대로 쓴다.
- `GO 2`처럼 반복 횟수가 있으면 SSMS·sqlcmd처럼 그 배치를 그만큼 실행한다. 빈 배치(처음·연속 `GO`)는 건너뛴다. 제어 명령은 배치를 끊고 따로 실행한다.
  되풀이하는 배치는 같은 `SQLQuery` 객체다. 실행할 때마다 매개변수 값을 원래 글에 다시 넣는다(`SQLQueryExecuteJob.executeSingleElement`).
- 배치 구분자가 없는 방언은 지금까지처럼 문장마다 하나다.
- 배치 안의 여러 문장이 낸 오류와 결과는 [sql-batch-errors.md](sql-batch-errors.md)대로 읽는다(오류마다 줄 번호와 함께 Messages에 쓰고, 오류 뒤에 실행된
  문장의 결과도 읽고, 실행은 실패로 끝남).
- SQL Server인지 이름으로 검사하지 않고 구분자 유무로 판단해 같은 구분자를 쓰는 방언이 같은 경로를 쓴다.
  UI와 무관하고 단위 테스트할 수 있도록 실행 엔진 옆(`model.sql`의 `com.seizia.chromite.model.sql.exec`)에 두었다.
  파서 문맥은 SWT `SQLEditorBase`와 같이 만든다(연결의 설정 저장소, `loadRules(연결, false)`, `SQLPartitionScanner` 문서 분할기).

### Results / Messages

- SSMS처럼 결과는 쿼리 창마다 따로 있다. 메인 창 아래의 Results / Messages 탭에는 활성 편집기의 두 컴포넌트를 끼운다(편집기가 없으면 자리 표시. 2026-11-07부터는 Results 카드를 숨김, "Results 자동 숨김").
  탭에서 빠져 있던 컴포넌트는 테마 전환을 받지 못했을 수 있어 끼울 때 Look and Feel을 맞춘다(`updateComponentTreeUI`, 마지막으로 맞춘 Look and Feel을 기억).
  2026-11-08부터 바깥 탭은 없고 쿼리 창마다의 탭 줄을 통째로 끼운다("결과 탭"). 2026-11-12부터 그 탭 줄은 `Grid | Text | Messages | Server Output | Execution plan`("결과 영역 두 단계 탭").
- **Results:** 결과 집합마다 표 하나를 위아래로 쌓는다. 모두 최소 높이(140px) 이상으로 들어가면 높이를 똑같이 나눠 채우고, 아니면 바깥 세로 스크롤.
  2026-11-08부터 결과 집합마다 탭이다("결과 탭"), 2026-11-12부터 Grid 안의 자식 탭("결과 영역 두 단계 탭").
  - 값은 `ResultSetGridReceiver`가 Job 스레드에서 결과 집합이 열려 있는 동안 읽어(`DBUtils.getAttributeBindings`, `fetchValueObject`) 표시 문자열(`DBDDisplayFormat.UI`)로 바꾸고
    값을 놓아 준다(`DBUtils.releaseValue`). EDT는 문자열만 다룬다. 행은 모아 두었다가 `fetchEnd`에서 한 번에 넘긴다(실패로 `fetchEnd`가 없으면 `close`에서).
  - 열 이름은 바인딩 이름(열 별칭), NULL은 흐린 기울임꼴 "NULL", 숫자 열(`DBPDataKind.NUMERIC`)은 오른쪽 정렬, 열 너비는 머리글과 앞 200행 글자 너비(40–320px),
    왼쪽에 행 번호 머리글(누르면 그 행 선택), 칸 선택과 Ctrl+C(탭으로 나눈 표시 문자열) 복사. 편집은 아직 없다(G단계에서 구현, "구현 현황 — G단계").
  - 열 머리글(2026-11-07): 열 아이콘 + 이름 + 오른쪽 끝의 필터(깔때기)·정렬 아이콘. 깔때기는 그 열의 필터 팝업(서버에서 읽은 값 목록과 조건, 서버에서 다시 읽음),
    정렬 아이콘과 이름은 정렬. 결과 위의 WHERE 필터 줄은 없앴다. [swing-grid-column-filters.md](swing-grid-column-filters.md).
- **Messages:** 쿼리마다 경고(JDBC `SQLWarning` — SQL Server `PRINT`, PostgreSQL `NOTICE` 등), `(N rows affected)`(결과 집합은 읽은 행 수, 최대 행 수에 닿으면 그 사실도),
  `Execution time: N ms`를 쓴다. 오류는 빨간색으로 `Msg <오류 코드>, State <SQLSTATE>, Line L, Column C`와 예외 메시지를 쓴다.
  위치는 방언의 `DBPErrorAssistant.getErrorPosition`이 찾으면 그 위치(편집기 기준 줄·열), 못 찾으면 쿼리 시작 줄이다. 끝에 `Completion time`.
  글은 `TextPaneAppender`가 모아서 넣는다(2026-12-28, 작업 1052). 글 칸은 글을 한 번 넣을 때마다 그때까지의 모든 줄을 다시 배치하므로, 문장마다 넣으면 문장이 많은
  스크립트에서 화면이 멈춘다. EDT에 이미 줄 서 있던 일이 끝난 다음 모인 글을 한 번에 넣는다. 화면이 따라가는 동안에는 문장마다 보이고, 밀리면 밀린 만큼 한 번에 넣는다.
  타이머는 없다. 넣는 일이 EDT의 줄에 있어서 실행이 멈추거나 끝날 때, 그리고 오류·매개변수·커밋 질문이 떠 있는 동안에도 앞 문장의 메시지가 보인다.
- **탭 전환:** 오류가 있거나 결과 표가 하나도 없으면 SSMS처럼 Messages 탭을, 아니면 Results 탭을 보여 주고, Results 도구 창이 숨어 있으면 다시 보인다.
  편집기마다 마지막으로 본 탭을 기억해 편집기 탭을 바꾸면 그 탭을 다시 보여 준다. 2026-11-08부터의 규칙은 "결과 탭"(2026-11-12 두 단계 탭에서도 같음).
- **상태 줄(쿼리 창 아래):** "Executing query…" / "Query executed successfully." / "Query completed with errors." / "Query was canceled.", 경과 시간(`hh:mm:ss.SSS`), 읽은 행 수.

### 메뉴와 단축키

| 메뉴 | 항목 | 단축키 |
|---|---|---|
| File | New Query | Ctrl+N |
| Query | Execute | F5 |
| Query | Cancel Executing Query | Alt+Break |

Query 메뉴 항목은 활성 편집기에 적용되고, 메뉴 단축키라 포커스가 결과 표에 있어도 동작한다. 편집기가 없거나 실행 중이면 해당 항목이 꺼진다.

### DBPPlatformUI (C단계)

- 실행 중 오류는 `SQLQueryExecuteHandler.handleExecutionError`를 구현해 Messages 탭으로 보냈다. 그래서 `SwingPlatformUI`는 고치지 않았다.
- 연결 실패는 B단계처럼 `SwingConnectionService`가 `showError` 대화상자로 알리고, Messages에는 "Not connected to '…'"를 쓴다.
- 남은 항목(`// Phase C:` 표시 그대로): `showError`의 DB별 처리와 상세 정보 창, `selectObject`, `openEntityEditor`, `createLoadingService`,
  `copyTextToClipboard`의 HTML 형식, `readAndDispatchEvents`, `promptAuthModelCredentials`. (`openConnectionEditor`는 D단계에서 구현)

### 외부 라이브러리 (C단계 추가)

| 라이브러리 | 버전 | 라이선스 | 출처 |
|---|---|---|---|
| RSyntaxTextArea (`com.fifesoft:rsyntaxtextarea`) | 4.0.1 (2026-07 Maven Central 최신 안정판) | BSD 3-Clause | Maven Central. SHA-1 `d3fc52cef78c172174a8a64e9c89758ebe674f1c`(Central의 `.sha1`과 같음), SHA-256 `fbe88919231bc468f9dddbd4450ef30634612a6e2ef3f84dff4f2789c8fc508e` 확인 |

- jar에 OSGi 매니페스트가 있지만 모든 패키지가 `Private-Package`이고 `Export-Package`가 없어 `Require-Bundle`로 쓸 수 없다. 그래서 FlatLaf처럼
  `maven-dependency-plugin`으로 받아 `lib/rsyntaxtextarea.jar`로 넣고 `Bundle-ClassPath`에 더했다. 버전은 번들 `pom.xml`의 `rsyntaxtextarea.version` 한 곳에 있다.
- 라이선스 본문은 jar 안 `META-INF/LICENSE`에 있다. `NOTICE`에 출처를 적었다.
- Swing 번들의 `Require-Bundle`에 `com.seizia.chromite.model.sql`(실행 엔진, 파서)을 더했다. 이미 런타임 피처에 들어 있는 번들이다.

### 확인

- 빌드: `-Pproduct-chromite-swt,product-chromite-swing` BUILD SUCCESS. Swing 결과물 번들 수는 Windows x64 129개, macOS arm64 130개(B단계와 같음,
  RSyntaxTextArea는 Swing 번들 안의 jar)이고, 이름에 `swt`, `jface`, `org.eclipse.ui`, `org.eclipse.e4.ui`가 들어간 번들은 둘 다 0개다.
  Swing 번들 jar에 `lib/rsyntaxtextarea.jar`(SHA-256 위와 같음)와 테마 XML 두 개가 들어 있다.
- Windows에서 in-process JVM(`-vm …\bin\server\jvm.dll`)으로 샘플 SQLite 연결이 있는 작업 공간 사본을 열어 키보드·마우스로 확인했다:
  - Object Explorer 연결 오른쪽 클릭 → New Query: `SQLQuery1.sql - Chromite Sample Database (SQLite)` 탭, 연결 전 상태에서 F5 → 연결 후 실행.
  - SELECT 두 개인 스크립트 전체 F5 → 결과 표 두 개가 위아래로 높이를 나눠 쌓임(5행, 8행), NULL 표시, 숫자 오른쪽 정렬, 행 번호, 상태 줄 `13 rows`,
    Messages에 쿼리마다 `(N rows affected)`·실행 시간.
  - 두 번째 문장만 선택하고 F5 → 표 하나(8행)만.
  - Ctrl+N으로 새 편집기, `SELECT 1 AS ok;` + 없는 테이블 SELECT → Messages 탭으로 전환, 첫 쿼리 `(1 row affected)`, 오류 `Msg 1, Line 2`(SQLite는 오류 위치를 주지 않아 쿼리 시작 줄)와 SQLite 메시지(빨간색), 상태 줄 "Query completed with errors.".
  - 끝나지 않는 재귀 CTE 실행 중 EDT가 막히지 않음(경과 시간 갱신), Cancel 단추와 Alt+Break(Query 메뉴)로 취소 → "Query was canceled.".
  - 실행 중 다크 테마 전환 → 편집기(DataGrip풍 색)와 결과 표가 다크로 바뀜. 다른 편집기 탭의 결과·메시지(탭에서 빠져 있던 것)도 탭을 바꾸면 다크로 보임.
  - 편집기 탭 닫기 → 다음 편집기의 결과와 마지막으로 보던 탭(Messages)이 아래에 나옴.
- 디버그 로그(`.metadata/dbeaver-debug.log`)에 ERROR/WARN 없음. Eclipse 로그(`.metadata/.log`)에는 일부러 낸 SQL 오류(엔진이 `log.error`로 남김, SWT와 같음)만 있다.
  첫 시험에서 SQLite는 경고가 없을 때 `SQLQueryResult.getWarnings()`가 `null`이라 Messages가 비는 문제를 찾아 고쳤다.
- SQL Server `GO` 배치는 SQL Server가 없어 실행해 보지 못했다. 배치 묶기는 실제 SQL Server 방언으로 단위 테스트했다
  (`test/com.seizia.chromite.test.platform`의 `SQLScriptBatchesTest`: `GO` 사이 문장 합치기와 원문 범위, `GO 2` 반복, 빈 배치 건너뛰기, 배치 구분자 없는 방언).
  `mvn verify -Pproduct-chromite-swt -Dtest=SQLScriptBatchesTest`로 실행해 3개 모두 통과했다.
  SQL Server 방언은 `DECLARE`를 블록 머리로 보아 `DECLARE …; SELECT …;`를 파서가 이미 쿼리 하나로 돌려주고, 일반 문장 두 개(`SELECT 2; SELECT 3`)는 이 클래스가 합친다.
- macOS 실행은 확인하지 못했다.

### C단계에서 남긴 것 (D단계 이후)

- 편집기: 파일 열기·저장(닫을 때 저장 확인, E단계에서 구현), 방언별 키워드·자동완성(자동완성은 F단계에서 구현), 실행한 문장 강조, 오류 위치로 이동(Messages 더블클릭).
- 실행: 편집기별 별도 연결(SSMS는 쿼리 창마다 연결. 2026-11-07 구현, [transactions.md](transactions.md) "쿼리 창마다 별도 연결"), 오류 뒤 다음 배치 계속 실행(SSMS 기본 동작. 지금은 멈춤), 커밋 방식·트랜잭션 표시, 서버 출력 읽기
  (`DBCServerOutputReader`, Oracle `DBMS_OUTPUT`. 2026-11-07 구현, [swing-server-output.md](swing-server-output.md)), 매개변수 입력 대화상자, `@set` 변수의 편집기 단위 유지(2026-11-08 구현, [swing-query-commands.md](swing-query-commands.md)).
- 결과: 편집(Edit Top 200 Rows, "결과 모델 분석", G단계에서 구현), 더 읽기(최대 행 수 이후), 정렬, 결과 내보내기(CSV는 E단계에서 구현), 텍스트로 결과 보기.
- SQL Server `GO` 배치는 SQL Server로 실행해 보지 못했다(아래 확인 참고).

## 구현 현황 — D단계

D단계의 목표는 Swing 앱에서 연결을 만들고, 고치고, 지우고, 연결하고, 끊는 것이다(SSMS "Connect to Server"). MVP 2번
"범용 연결 화면 하나로 전체 드라이버를 지원"을 구현했다.

### 구성

| 클래스 | 역할 |
|---|---|
| `ConnectionDialog` | 연결 만들기(드라이버 고르기 → 설정 2단계)·편집 대화상자. Test Connection, Save, 이름 만들기 (→ 한 화면으로 바뀜: "Connect 대화상자 (SSMS식)") |
| `DriverSelectionPanel` | 1단계: 검색 칸, 범주 콤보, 아이콘이 있는 드라이버 목록 (→ "More database types…" 창으로 바뀜) |
| `ConnectionSettingsPanel` | 2단계: 드라이버 정의로 구성하는 범용 설정 화면(Main / Driver Properties / Provider Properties 탭) (→ 주 양식 + Options 탭으로 바뀜) |
| `ConnectionPropertiesTable` | 드라이버 속성·공급자 속성 표(범주·이름·값, 값 편집, 사용자 속성 추가·삭제, 기본값으로 되돌리기) |
| `ConnectionCommands` | 새로 만들기, 편집, 이름 바꾸기, 삭제, 연결, 연결 끊기, 다시 연결 |
| `SwingDriversService` | `UIServiceDrivers` 구현: 드라이버 파일이 없으면 내려받을지 묻고 진행 대화상자에서 내려받기 |
| `ObjectExplorerPanel` (변경) | 연결 명령 메뉴·단축키, 탐색기 모델 이벤트로 트리 갱신 |
| `MainFrame` (변경) | File > New Connection, 도구 막대 New Connection, 연결 레지스트리 이벤트로 상태 표시줄 연결 수 갱신 |
| `SwingPlatformUI` (변경) | `openConnectionEditor` = 연결 편집 대화상자(SWT처럼 닫힐 때까지 기다림) |

### 메뉴와 단축키

| 위치 | 항목 | 대상 |
|---|---|---|
| File, 도구 막대, Object Explorer 오른쪽 클릭(빈 곳 포함) | New Connection… | 활성 프로젝트(연결 폴더를 고른 상태면 그 폴더) |
| Object Explorer 오른쪽 클릭 | Connect / Disconnect / Reconnect | 선택한 노드가 속한 연결(연결 아래 어느 노드에서나) |
| Object Explorer 오른쪽 클릭, Enter | Edit Connection… | 연결 노드 (다른 노드에서 Enter는 펼치기·접기) |
| Object Explorer 오른쪽 클릭, F2 | Rename | 연결 노드 |
| Object Explorer 오른쪽 클릭, Delete | Delete (확인 후) | 연결 노드 |

### 새 연결: 드라이버 고르기

- 목록은 모델의 `DriverUtils.getAllDrivers()`(활성 공급자의 `getEnabledDrivers`: 꺼짐·대체됨·이 OS 미지원 제외, 이름순)에서
  임시 드라이버(`isTemporary`), 폐기된 드라이버 자리표시(`getDriverStub`), 상용 드라이버 자리표시(`DBPDriverWithLicense`, SWT도 설정을 켜야 보임),
  JDK 내장 ODBC 브리지(`isInternalDriver`)를 뺀 것이다.
- 검색은 SWT `DataSourceTypeViewer`처럼 대소문자·공백을 무시하고 이름, 전체 이름, ID, 설명, 범주에서 찾는다. 범주 콤보는 `getCategories()`로 거른다
  (`getCategory()`는 폐기 예정 API라 쓰지 않음). 아이콘은 Object Explorer와 같은 `NodeIcons`로 그린다.
- 검색 칸에서 위·아래 화살표로 목록을 움직이고, Enter·두 번 누르기·Next로 2단계로 간다. Back으로 돌아가 다른 드라이버를 고르면 이전 드라이버로 만든 설정은 버린다.

### 범용 설정 화면 (`ConnectionSettingsPanel`)

SWT 범용 화면(`GenericConnectionPage`)의 규칙을 모델 코드로 따랐다.

- **입력 칸:** 드라이버 `sampleURL`을 `DatabaseURL.getUrlPattern`으로 읽어 들어 있는 자리 표시의 칸만 보인다.
  `{host}`·`{port}` → Host·Port, `{server}` → Server, `{database}` → Database, `{file}` → Database file + Browse(파일 선택), `{folder}` → Folder + Browse(폴더 선택).
  예시 URL이 없거나 위 자리 표시가 하나도 없으면 URL만 입력한다(`GenericConnectionPage.parseSampleURL`과 같은 판단).
- **연결 방식:** Host(칸 입력. JDBC URL 칸은 읽기 전용으로 `DBPDriver.getConnectionURL`이 만든 URL을 입력하는 대로 보여 주고, 만들 수 없으면 이유를 도움말로) /
  URL(JDBC URL 직접 입력). `DBPDriverConfigurationType`(MANUAL/URL)으로 저장한다.
- **기본값(새 연결):** 드라이버의 기본 호스트(없으면 localhost)·포트·서버·DB·사용자(`ConnectionPageWithAuth`와 같음). 연결 종류는 기본 종류, 비밀번호 저장은 켬.
- **필수 값:** URL 템플릿의 필수 자리 표시(`getMandatoryPropertyNames`)가 비어 있으면 Test·Save를 끄고 무엇이 빠졌는지 보여 준다.
- **인증:** 사용자, 비밀번호, Save password. 드라이버가 익명 접속이면 숨긴다. 비밀번호를 저장하지 않으면 저장할 때 비밀번호(인증 방식의 비밀번호 속성 포함)를 지운다.
  Test Connection에는 입력한 비밀번호를 쓴다(SWT가 임시 연결에서 하는 것과 같음). 인증 방식은 고를 수 없고 연결의 현재 방식(`detectConnectionAuthModel`, 새 연결은 Database Native)을 저장한다.
- **Driver Properties 탭:** 처음 열 때 모델의 `DBPDataSourceProvider.getConnectionProperties`(JDBC 드라이버의 `getPropertyInfo`, SWT `ConnectionPropertiesControl`과 같은 호출)를
  현재 폼 값을 쓴 임시 연결로 진행 대화상자에서 읽는다. 드라이버 속성이 아닌 값은 "User Properties" 범주로 보인다. 값은 모델의 `PropertySourceCustom`에 두고,
  저장할 때 SWT `DriverPropertiesDialogPage.savePropertyValues`처럼 연결의 드라이버 속성을 그 값(원래 값 + 바꾼 값)으로 바꾼다. 탭을 열지 않았으면 드라이버 속성을 건드리지 않는다.
  읽기에 실패하면(드라이버 파일 없음, 오프라인 모드 등) 이유를 표 아래에 쓰고, 탭을 다시 열면 다시 읽는다.
- **Provider Properties 탭:** 드라이버 정의의 공급자 속성(`getProviderPropertyDescriptors`, `plugin.xml`의 `provider-properties`)이 있을 때만 보인다.
  표에 있는 속성만 연결의 공급자 속성(`setProviderProperty`/`removeProviderProperty`)으로 저장하고, 표에 없는 공급자 속성(다른 설정이 쓰는 것)은 그대로 둔다.
- **값 편집기:** 가능한 값이 있으면 편집 가능한 콤보, 불리언은 true/false 콤보, 나머지는 글자. 값을 지우면 기본값으로 돌아간다. 기본값과 다른 값은 굵게,
  이름에 password·token이 있는 값은 가린다(SWT와 같은 규칙).

### 저장, 시험, 편집

- **새 연결 Save** (SWT `NewConnectionWizard.persistDataSource`): 아직 등록하지 않은 `DataSourceDescriptor`(`registry.createDataSource(새 ID, 드라이버, 설정)`)에 폼을 쓰고
  `DBPDataSourceRegistry.addDataSource`로 등록한다. `addDataSource`가 설정 파일(`.dbeaver/data-sources.json`)을 바로 저장하고(`persistDataSourceCreate` → `saveDataSources`,
  [DataSourceRegistry.java:558-566, 626-636](../../plugins/com.seizia.chromite.registry/src/com/seizia/chromite/registry/DataSourceRegistry.java)) `OBJECT_ADD` 이벤트를 보낸다.
  그래서 `flushConfig`는 따로 부르지 않는다(SWT 마법사도 부르지 않음).
- **이름:** 비워 두면 SWT 기본 이름 규칙(`${host_or_database}`의 legacy 규칙, `ConnectionNameResolver`: DB 이름의 마지막 부분 → 호스트 → 서버 → 드라이버 이름, 50자)으로 만든다.
  다른 연결과 겹치면 `DataSourceUtils.generateUniqueDataSourceName`으로 `이름 (1)`처럼 만든다. 사용자가 바꾼 이름 규칙 설정(`navigator.settings.default.connectionPattern`)은 아직 읽지 않는다
  (`ConnectionNameResolver`가 SWT 번들에 있음).
- **Test Connection** (SWT `ConnectionWizard.testConnection`): 폼 값을 쓴 임시 연결(새 ID, `setTemporary`, 메타데이터 별도 연결 `NEVER`)로 모델의 `ConnectionTestJob`을 돌리고
  진행 대화상자(Cancel 가능)에서 기다린다. 성공하면 연결 시간, 서버 버전, 드라이버 버전을, 실패하면 오류를 보여 준다. 끝나면 임시 연결을 버린다.
- **편집** (SWT `EditConnectionWizard`): 원본의 사본(같은 ID)으로 폼을 채운다. Save에서 원본 사본과 바뀐 사본을 `equalSettings`로 비교해 바뀐 것이 있을 때만 원본에 쓰고
  `persistConfiguration`으로 저장한다. 연결 중이면 다시 연결할지 묻는다. 폼에 없는 설정(폴더, 연결 종류, 읽기 전용, 탐색기 설정, 필터, 초기화 SQL, 네트워크 핸들러)은 그대로 남는다.
- **이름 바꾸기:** `DBNDataSource.rename`(이름 저장 + 갱신 이벤트, SWT 이름 바꾸기와 같음).
- **삭제** (SWT `DataSourceDescriptorManager.deleteObject`): 확인 → 연결 중이면 `DisconnectJob`으로 끊은 뒤 → `DBPDataSourceRegistry.removeDataSource`(설정 파일 저장, 비밀 정보 삭제, `OBJECT_REMOVE`).
- **연결 / 끊기 / 다시 연결** (SWT `DataSourceHandler`): 연결은 `SwingConnectionService`(B단계, 연결 Job 예약), 끊기는 모델의 `DisconnectJob`(이미 연결·끊기 Job이 있으면 무시),
  다시 연결은 끊기가 끝난 뒤 연결. SWT가 끊기 전에 하던 열린 편집기 저장 확인은 아직 없다. 열린 트랜잭션은 끊기 전에 묻는다
  (2026-11-07, [idle-transactions.md](idle-transactions.md) "연결 끊기 전 질문").

### 드라이버 파일 내려받기 (`SwingDriversService`)

- 드라이버를 처음 쓸 때(연결, Test Connection, Driver Properties 읽기) `DriverLoaderDescriptor.downloadDriverLibraries`가 `UIServiceDrivers`를 부른다
  ([DriverLoaderDescriptor.java:414-428](../../plugins/com.seizia.chromite.registry/src/com/seizia/chromite/registry/driver/DriverLoaderDescriptor.java)).
  지시서에는 `DBPPlatformUI`의 메서드로 적혀 있었지만 실제 호출 지점은 이 서비스라서, `SwingConnectionService`처럼 `com.seizia.chromite.service` 확장으로 등록했다.
  SWT 제품은 `com.seizia.chromite.core`의 `UIServiceDriversImpl`(`DriverDownloadDialog`)이다. Swing 제품에는 이 서비스가 없어서 지금까지는 묻지 않고 바로 내려받았다.
- 없는 라이브러리 이름(이 OS용, 끄지 않은 필수 라이브러리 중 로컬 파일이 없는 것)을 보여 주고 Download / Cancel을 묻는다. Download면 모델의 `DriverUtils.downloadDriverFiles`를
  모달 진행 대화상자(Cancel 가능)에서 돌리고 호출한 Job은 기다린다. Cancel이면 모델이 드라이버 클래스를 찾지 못했다는 오류를 낸다.
- 오프라인 모드(`ui.drivers.offline`, [drivers.md](drivers.md))에서는 모델이 이 서비스를 부르지 않고 로컬 파일만 찾은 뒤, 없으면 이유를 설명하는 오류를 낸다.
  그 오류는 Test Connection 오류 대화상자나 Driver Properties 표 아래에 그대로 보인다. 버전 선택과 의존성 트리 보기는 없다.

### 탐색기 모델 이벤트

B단계에서 남겼던 "모델 이벤트로 트리 갱신"을 구현했다. 다른 곳(연결 대화상자, 모델 Job, 다른 창)에서 일어난 변경이 다시 시작하지 않아도 보인다.

- `ObjectExplorerPanel`이 `DBNModel.addListener(INavigatorListener)`로 듣는다. 모델은 이벤트를 모아 약 100ms마다 `DBPPlatformUI.executeInMainThread`(= EDT)로 보낸다
  ([DBNModel.java:602-636](../../plugins/com.seizia.chromite.model/src/com/seizia/chromite/model/navigator/DBNModel.java)). 연결 레지스트리 이벤트는 `DBNProjectDatabases`가
  탐색기 이벤트로 바꿔 준다([DBNProjectDatabases.java:351-470](../../plugins/com.seizia.chromite.model/src/com/seizia/chromite/model/navigator/DBNProjectDatabases.java)).
- **연결 목록**(활성 프로젝트의 `DBNDataSource`·`DBNLocalFolder`·`DBNProjectDatabases`): 추가·삭제·이름 변경(`REFRESH`)·목록 재구성(`STRUCT_REFRESH`)이면 목록을 백그라운드에서 다시 읽고,
  이미 있는 트리 노드(펼친 하위 트리와 펼침 상태 포함)와 선택은 그대로 둔다. 이 앱에서 만든 연결(`ADD` + `SELECT`)은 목록을 읽은 뒤 선택해 보여 준다.
- **연결 상태:** 끊김(`UNLOAD`)이면 그 연결을 접고 자식을 버려 다시 펼칠 때 연결해서 읽게 한다(그 연결을 지금 읽는 중이면 그대로 둔다: 연결 실패 처리가 끝나야 하므로).
  연결(`LOAD`, `BEFORE_LOAD`/`AFTER_LOAD`)이면 아이콘(연결 표시)을 다시 그린다.
- **DB 객체:** 모델이 지운 노드(`REMOVE`: 여기나 다른 곳의 삭제, 열 삭제와 함께 지운 키·인덱스, 키와 함께 모델에서 빠진 인덱스)는 부모가 읽어 둔
  자식 목록(`ExplorerNode.allChildren`)에서 빼고 그 목록으로 다시 보인다(`databaseNodeRemoved`). 폴더 개수와 "더 읽기" 행은 이 목록에서 세므로
  트리 행만 빼면 새로 고침 전까지 지운 개체를 셌다. 빠른 거르기에 가렸거나 쪽 뒤에 있어 트리 행이 없던 노드도 뺀다. DB는 다시 읽지 않는다.
  개수의 뜻은 그대로다: 읽은 개체 수(연결 필터가 걸렸으면 거른 뒤의 수와 "필터됨"), 빠른 거르기 중에는 "보인 수/전체".
  다른 곳에서 새로 만든 객체(`ADD`, 테이블 디자이너의 새 테이블·열)는 부모의 자식을 모델에서 다시 읽어 보이고, 다른 곳에서 새로 읽은 노드(`REFRESH`)는
  그 노드와 펼쳐 둔 하위 노드의 자식을 모델에서 다시 읽는다. 개수는 이 두 경로에서도 새 목록을 센다.
- 이 패널이 원천인 이벤트(Refresh의 `refreshNode(monitor, 이 패널)`)는 무시한다. 이미 `loadChildren`이 반영하기 때문이다.
- **상태 표시줄:** `MainFrame`이 모든 프로젝트의 연결 레지스트리에 `DBPEventListener`를 달아 연결 추가·삭제 때 `N connections in workspace`를 다시 센다.
  창을 닫을 때 두 리스너를 뗀다.

### 범용 화면에서 아직 못 하는 드라이버별 설정

SWT의 DB별 연결 화면(`ext.*.ui`, 32개 번들)에만 있는 설정은 범용 화면에서 고를 수 없다. 공급자 속성으로 정의된 것과 JDBC 드라이버 속성은 표로 고칠 수 있다.

| 드라이버 | 범용 화면에서 되는 것 | 아직 못 하는 것 (SWT 화면) |
|---|---|---|
| 공통 | 호스트·포트·DB·서버·파일, URL 직접 입력, 사용자·비밀번호, 드라이버 속성, 공급자 속성 | 인증 방식 선택(`AuthModelSelector`: Kerberos, NTLM, pgpass, 클라우드 IAM 등), SSH·프록시·SSL 네트워크 핸들러, 연결 종류·폴더·읽기 전용·설명(`ConnectionPageGeneral`), 초기화 SQL·자동 커밋·격리 수준(`ConnectionPageInitialization`), 드라이버 대체(Driver type), 드라이버 편집·라이선스 보기, 내장 DB 만들기(Create), 연결 변수 도움말 |
| SQL Server | 공급자 속성 "Show all schemas", "Trust Server Certificate", JDBC 드라이버 속성(`encrypt`, `integratedSecurity`, `authentication` 등, 드라이버 파일이 있을 때) | 인증 종류 콤보(SQL Server / Windows / Kerberos / Azure AD 인증 방식), Azure "Show All Databases"(`show-all-databases-azure`), "Encrypt password" |
| Oracle | 공급자 속성 "Service type"(SID/SERVICE), "Role"(SYSDBA 등), "Set Username to OS_USER", 메타데이터 옵션들 | 연결 방식 Basic/TNS/Custom 선택과 TNS 이름·`tnsnames.ora` 경로(`PROP_CONNECTION_TYPE`, `PROP_TNS_PATH`), Oracle 클라이언트(OCI) 선택 |
| PostgreSQL | 공급자 속성 "Show all databases", 템플릿·사용할 수 없는 DB 보기, "Read all data types", "Read table keys with columns", "Replace legacy timezone", `$$` 문자열 처리, "User role", JDBC 드라이버 속성(SSL 등) | "Show database statistics", "Use prepared statements"(공급자 속성 목록에 없음), pgpass 인증 |
| MySQL / MariaDB | 공급자 속성 "Show all databases", "Server Time Zone", JDBC 드라이버 속성(useSSL 등) | 고급 페이지(`MySQLConnectionPageAdvanced`)의 나머지 설정, 로컬 클라이언트 선택 |
| DuckDB, Snowflake, Vertica 등 | 공급자 속성이 정의된 것 | 각 `*ConnectionPageAdvanced`의 추가 설정 |

- 연결 편집에서 위 설정은 원래 값이 그대로 남는다(폼이 쓰지 않는다). 다만 Driver Properties 탭을 열고 저장하면 SWT처럼 연결의 드라이버 속성 전체를 표의 값으로 바꾼다.
- 인증 방식 선택은 인증 방식별 입력 화면(`promptAuthModelCredentials`와 같은 문제)이 필요해 다음 단계로 남긴다.
- (2026-11-06) "Connect 대화상자 (SSMS식)"에서 범용 칸(Login·Password)만으로 끝나는 인증 방식 선택과 연결 종류·읽기 전용·자동 커밋·기본 DB/스키마·keep-alive·유휴 연결 닫기를 추가했다.

### 확인 (2026-11-06)

- 빌드: `-Pproduct-chromite-swt,product-chromite-swing` BUILD SUCCESS. Swing 결과물 번들 수는 Windows x64 129개, macOS arm64 130개(C단계와 같음)이고,
  이름에 `swt`, `jface`, `org.eclipse.ui`, `org.eclipse.e4.ui`가 들어간 번들은 둘 다 0개다.
- Windows에서 in-process JVM(`-vm …\bin\server\jvm.dll`)으로 C단계 작업 공간 사본(샘플 SQLite 연결 1개)을 열어 키보드·마우스로 확인했다:
  - **새 연결:** 도구 막대 New Connection → 드라이버 목록(아이콘, 범주) → "sqlite" 검색 → Enter → 범용 화면에 `{file}`용 "Database file" + Browse만 보임(인증 칸 없음, SQLite는 익명 접속)
    → 샘플 Chinook.db 사본 경로 붙여 넣기 → JDBC URL 칸이 `jdbc:sqlite:<경로>`로 바로 바뀜 → Driver Properties 탭에 SQLite JDBC 드라이버 속성(application_id 등) 표시
    → Test Connection: "Connected (148 ms) / Server: SQLite 3.54.1 / Driver: SQLite JDBC 3.54.1.0" → Save → Object Explorer에 `test.db`가 바로 생기고 선택됨,
    상태 표시줄 `2 connections in workspace`, `.dbeaver/data-sources.json`에 연결 추가(이름 `test.db`, `configurationType` MANUAL, URL).
  - 펼치기 → 연결됨 표시 → 테이블 11개 → New Query에서 `select count(*) from Album` → `347`.
  - **편집:** 연결 노드에서 Enter → 편집 대화상자(값 채워짐) → 이름을 `Chinook Test`로 바꿔 Save → 트리 이름이 바로 바뀌고 정렬 위치가 바뀌었으며 펼친 하위 트리와 선택은 유지,
    "다시 연결할까요?" → 예 → 연결이 접히고(끊김) 다시 연결됨 표시.
  - **연결 끊기 / 연결:** 오른쪽 클릭 메뉴(연결 상태에 따라 Connect/Disconnect/Reconnect가 켜지고 꺼짐) → Disconnect → 연결 표시 사라짐 → Connect → 연결 표시.
  - **이름 바꾸기:** F2 → `Chinook F2` → 트리와 설정 파일에 반영.
  - **삭제:** Delete 키 → 확인 → (연결 중이라 끊은 뒤) 트리에서 사라지고 상태 표시줄 `1 connection in workspace`, 설정 파일에서 연결이 빠짐.
  - **PostgreSQL 범용 화면:** "postgres" 검색 → PostgreSQL이 맨 위 → Host·Port(5432)·Database(postgres)·User(postgres)·Password·Save password, JDBC URL `jdbc:postgresql://localhost:5432/postgres`,
    Provider Properties 탭(Show all databases 등 9개). 드라이버 파일이 없어 Driver Properties·Test Connection에서 "Download driver files" 확인이 떴고, Cancel하면
    표 아래·오류 대화상자에 드라이버 클래스를 찾지 못했다는 모델 오류가 보였다(내려받기는 실행하지 않음).
- 디버그 로그에 ERROR 없음. WARN/예외는 일부러 취소한 PostgreSQL 드라이버 내려받기("Can't load driver properties", `ClassNotFoundException: org.postgresql.Driver`)뿐이다.
- 확인하지 못한 것: 실제 드라이버 내려받기(네트워크), 오프라인 모드에서의 오류 문구(모델 코드 경로만 확인), 서버형 DB(PostgreSQL 등) 실제 연결, macOS 실행.

### 내장 드라이버 (2026-11-06)

- D단계 결과물에는 공개판 내장 드라이버(묶음 선언 번들과 설치 폴더 `drivers/`)가 없어서, SWT 제품에서는 내장된 PostgreSQL 드라이버도 내려받기를 물었다.
  둘을 `com.seizia.chromite.ce.feature`에서 전용 피처 `com.seizia.chromite.drivers.public.feature`로 옮기고 Swing 피처도 포함하게 했다(jar 목록은 그 피처 한곳).
- 확인: `-Pproduct-chromite-swt,product-chromite-swing` BUILD SUCCESS. Swing 결과물 Windows `chromite-swing/drivers/`, macOS `ChromiteSwing.app/Contents/Eclipse/drivers/`의
  파일 34개(18,917,823 bytes)가 SWT 제품의 `drivers/`와 이름·크기·SHA-256이 모두 같고, SWT 제품의 `drivers/`도 바꾸기 전과 같다.
  `com.seizia.chromite.drivers.public` 번들이 `bundles.info`에 들어가 번들 수는 Windows x64 130개, macOS arm64 131개이며, `swt`·`jface`·`org.eclipse.ui`·`org.eclipse.e4.ui` 번들은 여전히 0개다.
- Windows in-process JVM 실행(C단계 작업 공간 사본): New Connection → PostgreSQL → Driver Properties 탭이 내려받기 확인 없이 pgjdbc 속성(adaptiveFetch 등)을 바로 보였고,
  Test Connection은 pgjdbc의 "Connection refused"(localhost:5432, 서버 없음)로 끝났다. 사용자 드라이버 폴더(`ChromiteData/drivers`)에는 PostgreSQL jar가 없으므로 설치 폴더의 `drivers/postgresql`에서 불러온 것이다.

### D단계에서 남긴 것

- 인증 방식 선택, 네트워크 핸들러(SSH 등), 연결 일반 설정(폴더, 연결 종류, 읽기 전용, 설명), 초기화 설정 — 위 표.
- 연결 폴더 만들기·옮기기, 연결 복사, 연결 내보내기·가져오기.
- 지운 연결을 쓰는 열린 SQL 편집기는 그대로 남는다(실행하면 연결 오류). SSMS처럼 연결 끊김 상태로 표시하는 처리가 필요하다.
  연결 이름을 바꿔도 열린 편집기 탭 제목(`SQLQueryN.sql - 연결 이름`)은 바뀌지 않는다. (탭 제목은 E단계에서 연결 레지스트리 이벤트로 바뀌게 했다)
- 다른 곳에서 만든 DB 객체를 트리에 바로 넣기(`ADD` 이벤트), 활성 프로젝트 전환.
- 이름 규칙 설정(`navigator.settings.default.connectionPattern`) 읽기.

## 구현 현황 — E단계

E단계의 목표는 SSMS처럼 SQL 파일을 열고 저장하고, 편집기에서 연결과 기본 DB/스키마를 바꾸고, Object Explorer에서 스크립트를 만들고,
결과를 복사·내보내는 것이다. MVP 6번(Script as / DDL 보기)과 7번(결과 내보내기 중 CSV)을 구현했다.

### 구성

| 클래스 | 역할 |
|---|---|
| `SqlFileContent` (새) | SQL 파일 하나의 내용과 저장 형식(문자 집합, BOM, 줄바꿈). 읽기·쓰기 |
| `RecentFiles` (새) | File > Recent Files 목록(최근 10개) 저장 |
| `ObjectScripts` (새) | Script as / Select Top / View DDL의 SQL 만들기(모델의 SQL 생성기) |
| `DdlViewerPanel` (새) | View DDL 읽기 전용 문서 탭 |
| `ResultSetExport` (새) | 결과 표 복사(머리글 포함/미포함), CSV 내보내기 |
| `SqlEditorPanel` (변경) | 연결 없는 편집기, 연결 콤보, 기본 DB/스키마 콤보, 파일 내용·고침 표시, 편집기별 최대 행 수 |
| `MainFrame` (변경) | File 메뉴(Open File, Recent Files, Save, Save As), 닫을 때·끝낼 때 저장 확인, 스크립트 편집기·DDL 탭, 연결 변경을 편집기에 알림 |
| `ObjectExplorerPanel` (변경) | Select Top 1000 Rows, Script as, View DDL 메뉴 |
| `ResultSetGrid` (변경) | 오른쪽 클릭 메뉴(Copy, Copy with Headers, Export to CSV…) |

### 메뉴와 단축키

| 위치 | 항목 | 단축키 |
|---|---|---|
| File, 도구 막대 | Open File… | Ctrl+O |
| File | Recent Files ▸ (최근 10개, 번호 1–9가 니모닉) | |
| File, 도구 막대 | Save | Ctrl+S |
| File | Save As… | |
| File | Exit (고친 편집기가 있으면 저장 확인) | |
| Object Explorer 오른쪽 클릭 | Select Top 1000 Rows | |
| Object Explorer 오른쪽 클릭 | Script as ▸ CREATE To ▸ New Query Editor Window / Clipboard | |
| Object Explorer 오른쪽 클릭 | Script as ▸ SELECT To ▸ New Query Editor Window / Clipboard | |
| Object Explorer 오른쪽 클릭 | View DDL | |
| 결과 표 오른쪽 클릭 | Copy | Ctrl+C |
| 결과 표 오른쪽 클릭 | Copy with Headers | Ctrl+Shift+C (SSMS와 같음) |
| 결과 표 오른쪽 클릭 | Export to CSV… | |

### SQL 파일

- **열기:** File > Open File(Ctrl+O, `*.sql` 필터. 데이터베이스 파일은 아래 "데이터베이스 파일 열기") 또는 Recent Files. 새 편집기 탭으로 열고 탭 제목은 SSMS처럼 `파일 이름 - 연결 이름`, 도구 설명은 전체 경로다.
  연결은 Object Explorer에서 고른 연결(연결 아래 어느 노드든), 없으면 활성 편집기의 연결, 그것도 없으면 연결 없이 연다(`파일 이름 - not connected`).
  연결 없는 편집기는 서버를 한 번 고른다(2026-11-12부터: 도구 막대 서버 자리의 "서버 선택" 단추, Ctrl+9, 또는 F5·예상 계획을 누르면 뜨는 목록. 고른 뒤에는
  연결 변경 명령으로만 바뀐다, "쿼리 창은 한 서버의 창"·"쿼리 창의 연결 변경"). 이미 열린 파일을 다시 열면 그 탭을 보여 준다.
  없는 파일(최근 파일에서 지워진 것)은 알리고 목록에서 뺀다.
- **문자 집합(`SqlFileContent`):** BOM(UTF-8, UTF-16 LE/BE)이 있으면 그 문자 집합으로 읽고, 저장할 때 BOM을 다시 쓴다. BOM이 없으면 UTF-8로 엄격하게 읽고,
  잘못된 바이트가 있으면 운영체제 기본 문자 집합(`native.encoding`, 한국어 Windows는 MS949)으로 읽는다. 대체 문자로 읽은 뒤 저장해 원본을 망가뜨리지 않기 위해서다.
  저장할 때 그 문자 집합으로 쓸 수 없는 글자가 있으면 아무것도 쓰지 않고 오류를 보여 준다. 새 쿼리는 UTF-8(BOM 없음)이다.
  읽는 규칙은 다른 곳과 함께 쓴다([script-file-charset.md](script-file-charset.md)).
- **줄바꿈:** 편집기는 `\n`만 다루고, 들어온 줄바꿈은 기억했다가 실행하고 저장할 때 되돌린다([swing-sql-editor-plus.md](swing-sql-editor-plus.md) "줄바꿈"). 새 쿼리는 플랫폼 줄바꿈(Windows CRLF, SSMS와 같음)이다.
- **저장:** File > Save(Ctrl+S)는 파일이 있으면 그 파일에, 없으면(새 쿼리) Save As처럼 묻는다. Save As는 현재 이름(`SQLQueryN.sql` 또는 파일 이름)을 제안하고,
  확장자가 없으면 `.sql`을 붙이고, 다른 파일을 덮어쓸 때 확인한다. 저장하면 탭 제목이 파일 이름으로 바뀌고 최근 파일 맨 앞에 들어간다.
  파일 대화상자의 폴더는 실행 중에만 기억한다.
- **고침 표시:** 문서가 바뀌면(입력·삭제) 탭 제목 끝에 `*`(SSMS와 같음). 파일을 열거나 스크립트로 채운 직후와 저장한 뒤에는 없다.
  되돌리기로 원래 내용이 되어도 `*`는 남는다(SSMS와 같음).
- **닫을 때 확인:** 고친 편집기 탭을 닫으면 그 탭을 보여 주고 "Save changes to …?" Save / Don't Save / Cancel. Save에서 파일 선택을 취소하거나 저장에 실패하면 닫지 않는다.
- **끝낼 때 확인:** 창 닫기와 File > Exit는 고친 편집기를 모두 모아 한 번에 묻는다(SSMS "Save changes to the following items?"). Save는 하나씩 저장하고
  하나라도 취소·실패하면 끝내지 않는다. 그래서 메인 창은 `DO_NOTHING_ON_CLOSE`로 닫기를 직접 처리한다. 외부 종료 요청(`IApplication.stop`)은 묻지 않고 닫는다.
- **최근 파일(`RecentFiles`):** 이 번들 설정 저장소의 `sqlEditor.recentFiles`(경로를 줄바꿈으로 이음)에 열거나 저장할 때마다 바로 저장한다(비정상 종료에도 남게). 최대 10개.

### 데이터베이스 파일 열기 (2026-12-15, 앱 변경 375, SWT 이식 P37)

SWT 제품은 SQLite·DuckDB·MS Access 파일을 열면 그 파일의 연결을 만들었다(`ext.sqlite.ui`·`ext.duckdb.ui`·`ext.generic.ui`의 파일 처리기,
[swt-parity/D-db-specific.md](swt-parity/D-db-specific.md) §7). Swing에서는 File > Open File과 메인 창에 끌어 놓은 파일이 같은 일을 한다
(사용자 결정 D14. 명령줄로 여는 것은 D13과 함께 따로).

- **어느 파일인가:** 확장자로 정한다. 목록과 드라이버는 모델의 파일 처리기 확장점(`com.seizia.chromite.fileTypeHandler`, `FileTypeHandlerRegistry`)에
  이 번들의 `plugin.xml`이 SWT와 같은 값으로 낸다. SQLite(`sqlite_jdbc`): `db, sdb, sqlite, db3, s3db, sqlite3, sl3, db2, s2db, sqlite2, sl2`.
  MS Access(`msaccess_ucanaccess`): `accdb, mdb`. DuckDB(`duckdb_jdbc`): `duckdb, ddb`. 처리기 클래스는 `DatabaseFileHandler`의 `Sqlite`·`MsAccess`·`DuckDb`이고
  드라이버만 다르다. 파일 내용은 보지 않는다(SWT와 같음).
- **연결:** 같은 프로젝트에 같은 드라이버로 같은 파일을 가리키는 연결이 있으면 그 연결을 쓴다. 파일 경로는 연결 설정의 데이터베이스 이름이다(수동 입력이든
  URL이든 설정 화면이 그곳에 쓴다). 경로 비교는 파일 시스템 규칙을 따라 Windows에서는 대소문자를 가리지 않는다. 없으면 새 연결 대화상자의 Connect와 같이 만들어
  저장한다(`ConnectionDialog.addFileConnection`: 기본 연결 종류, 비밀번호 저장 켬, 이름은 파일 이름(대화상자에서 이름을 비웠을 때의 규칙), 겹치면
  `chr375_a.sqlite (1)`처럼 번호, 최상위). 확인은 묻지 않는다: 사용자가 그 파일을 열라고 했고, 연결 복제처럼 대화상자 없이 연결을 만드는 명령이 이미 있다.
  SWT는 "File - 전체 경로" 이름의 임시 연결(저장 안 됨)을 "File databases" 폴더에 만들었는데, 그러면 다시 열 때마다 새 연결이 생기고 다음 실행에 남지 않는다.
- **그 뒤:** Object Explorer를 보이고 그 연결을 고른다. 연결되지 않았으면 펼쳐서 연결한다(Registered Servers의 "Object Explorer"와 같은 길). 드라이버 파일이
  없으면(DuckDB, UCanAccess는 내장 드라이버가 아님, [drivers.md](drivers.md)) 기존 "드라이버 파일 내려받기" 질문이 뜨고, 취소하면 연결 오류만 보이고 연결은 남는다.
  이미 연결된 연결은 고르기만 한다: 세션을 건드리지 않는다. SWT는 연결한 뒤 기본 노드의 개체 편집기를 열었지만, 여기서는 트리를 펼치는 데서 멈춘다(창을 더 열지 않음).
- **SQLite가 아닌 `.db` 파일:** SWT처럼 SQLite 연결이 된다. SQLite는 연결할 때 파일을 읽지 않아 연결은 되고, Tables 등을 펼치면
  `[SQLITE_NOTADB] File opened that is not a database file` 오류가 보인다. 파일은 바뀌지 않는다. 연결은 사용자가 지운다.
- **그 밖의 파일:** 전처럼 스크립트로 연다(`MainFrame.openFile(Path)`, 위 "SQL 파일"). 없는 파일은 확장자와 상관없이 "파일을 찾을 수 없습니다"를 보인다.
  데이터베이스 파일은 최근 파일 목록에 넣지 않는다(그 목록은 스크립트 목록이다).
- **파일 대화상자:** SQL 파일 필터(기본으로 골라짐) 뒤에 처리기마다 필터가 하나씩 붙는다(`SQLite 파일 (*.db, …)`, `MS Access 파일 (…)`, `DuckDB 파일 (…)`,
  이름은 드라이버의 분류나 이름). 모든 파일 필터는 전과 같다. 다른 이름으로 저장 대화상자에는 붙이지 않는다. 한 번에 한 파일을 고르는 것도 전과 같다.
- **끌어 놓기(`FileDropHandler`):** 놓은 파일들을 놓인 차례대로 위처럼 연다(데이터베이스 파일은 연결, 나머지는 스크립트 창). Swing은 커서 아래의 가장 안쪽,
  놓기 대상이 있는 컴포넌트가 놓기를 받고 부모로 넘기지 않으므로, 메인 창 자체(도구 막대, 문서 탭 줄, 시작 화면, 상태 표시줄 등 자기 처리기가 없는 곳)와
  메인 창과 따로 띄운 쿼리 창의 SQL 편집 영역, Object Explorer 트리, 쿼리 디자이너의 캔버스가 받는다. 편집 영역에 놓은 파일은 글로 들어가지 않는다(전에는 파일 놓기를 받지 않았다).
  결과 표, Query Library(자기 `.sql` 가져오기가 있음), Registered Servers 트리는 그대로다. 놓기 동작은 늘 복사라 탐색기가 이동으로 끌어도 원본을 지우지 않는다.
  파일은 놓기가 끝난 뒤에 연다(내려받기 질문·오류 창이 끄는 프로그램을 붙잡지 않게).
- **받지 않는 놓기:** 결과가 보이고 쓸 수 있는 곳에서만 받는다. 대화상자 안의 SQL 편집 영역(스크립트 미리 보기, 필터 등)은 파일 놓기를 받지 않는다
  (글로도 넣지 않음): 열리는 창이 대화상자 뒤의 메인 창에 생기고, 데이터베이스 파일이면 드라이버 내려받기 질문이 거기서 뜬다. 앱의 모달 대화상자가 떠 있는
  동안에는 어디에 놓아도 받지 않는다. AWT의 Java 쪽 놓기 경로에는 모달로 막힌 창을 거르는 곳이 없어, 막힌 메인 창에 놓기가 오면 창과 대화상자가 모달 대화상자 뒤에 생긴다.

확인(2026-12-15, 앱 변경 375, 앱 안 테스트 에이전트, 직접 만든 SQLite 파일, 영어·한국어): File > Open으로 `.sqlite` → 새 연결(드라이버 `sqlite:sqlite_jdbc`, 경로,
이름 `chr375_a.sqlite`, 최상위, `data-sources.json`에 저장) 고름·펼침·연결. 같은 파일을 대문자 경로로 다시 → 연결 수 그대로, 데이터 소스 객체와 연결 시각이 같음.
`.sql` → 스크립트 창. SQLite가 아닌 `.db` → 연결, Tables에서 위 오류. 메인 창에 `.db`와 `.sql`을 함께 놓기 → 연결 하나와 스크립트 창 하나, 차례대로.
트리에 `.sqlite3` 놓기 → 연결. 편집 영역에 `.sql` 놓기 → 새 스크립트 창, 놓인 창의 글은 그대로. 다시 실행한 뒤 같은 파일 → 저장된 연결을 다시 씀.
다른 폴더의 같은 이름 파일 → `chr375_a.sqlite (1)`. DuckDB·Access 파일 → 연결(드라이버 `duckdb:duckdb_jdbc`, `generic:msaccess_ucanaccess`)과 내려받기 질문까지만
보고 취소했다(아무것도 내려받지 않음). 따로 띄운 쿼리 창의 편집 영역에 `.sql` 놓기 → 새 스크립트 창, 그 창의 글은 그대로.
모달이 아닌 대화상자와 스크립트 미리 보기 대화상자의 SQL 편집 영역에 `.sqlite3` 놓기 → 받지 않음(연결이 생기지 않고 대화상자의 글은 그대로). 미리 보기가 떠 있는 동안
메인 창과 트리에 놓기 → 받지 않음. Object Explorer의 테이블 이름 끌어 놓기와 SQLite 확장 오류의 "Open Extension Settings" 링크(Driver Properties의
`enable_load_extension` 행)는 그대로 동작. 놓기는 실제 `DropTarget`에 OS 끌기 대신 쓴 피어 객체로 넣었다. OS 끌기에서 어느 컴포넌트가 놓기를 받는지는 확인하지 않았다.

### 편집기 연결과 기본 DB/스키마

- **서버 표시(2026-11-12, 앱 변경 #69, 예전 연결 콤보):** 메인 창 SQL Editor 도구 막대 맨 앞(활성 쿼리 창의 것을 끼움)에 창의 서버를 고를 수 없는 표시로 보인다.
  열린 창의 서버는 연결 변경 단추(Query > Change Connection…, 문서 탭 메뉴와 같은 명령)로만 바뀐다(2026-11-12, 앱 변경 #73).
  같은 날 서버 표시는 없어지고 연결 변경 단추가 도구 막대의 첫 단추가 됐다(앱 변경 #74, "도구 막대는 연결 변경부터"). 서버가 없는 창은
  서버를 한 번 고른다. 연결은 C단계처럼 실행할 때 필요하면 연다. 자세한 것은 "쿼리 창은 한 서버의 창", "쿼리 창의 연결 변경".
- **기본 DB/스키마 콤보 (SSMS "Available Databases"):** SWT의 활성 스키마 선택(`SelectActiveSchemaHandler`)과 같은 모델 API를 쓴다.
  - 목록과 현재 값: 모델의 `ContextDefaultObjectsReader`(`com.seizia.chromite.model.impl.struct`)를 작업 스레드에서 돌린다. 주 자식 형식이 카탈로그면 카탈로그 목록
    (카탈로그 아래 스키마가 있고 스키마를 바꿀 수 있으면 현재 카탈로그의 스키마 목록), 스키마면 스키마 목록이다. SWT처럼 `DBSObjectContainer`인 것만 보이고,
    기본 객체 또는 그 부모를 고른다.
  - 바꾸기: `DBExecUtils.setExecutionContextDefaults(monitor, 데이터 소스, 문맥, 새 카탈로그, 현재 카탈로그, 새 스키마)`를 SWT와 같은 인자로 부른다
    (카탈로그를 고르면 새 카탈로그 = 그 이름, 스키마를 고르면 새 카탈로그 = 현재 카탈로그·새 스키마 = 그 이름). 실패하면 오류 대화상자를 띄우고 다시 읽는다.
  - 바꾼 기본값은 그 창의 실행 문맥에 적용된다. 2026-11-07부터 쿼리 창마다 자기 세션을 쓰므로(기본) 그 창에만 적용된다. 창들이 연결의 주 문맥을 함께 쓰는 설정이면
    같은 연결의 그 창들에도 적용된다([transactions.md](transactions.md) "쿼리 창마다 별도 연결").
  - 연결되어 있지 않거나, 문맥에 기본값 기능(`DBCExecutionContextDefaults`)이 없거나, 카탈로그·스키마를 바꿀 수 없으면 `< N/A >`로 끈다. SQLite가 그렇다.
  - 다시 읽는 때: 편집기를 열 때, 연결을 바꿀 때, 실행이 끝날 때(연결이 열렸거나 `USE`로 바뀌었을 수 있음), 연결 레지스트리 이벤트(연결, 끊기, 이름 바꾸기).
  - SWT가 하는 것 중 안 한 것: 트랜잭션 모드에서 기본값 변경이 트랜잭션에 속하는 DB(`isDefaultsChangeTransactional`)의 커밋 확인, 다른 인스턴스(카탈로그)로 넘어가 스키마 고르기.
- **연결 변경 알림:** `MainFrame`이 이미 듣던 연결 레지스트리 이벤트 중 `OBJECT_UPDATE`(연결, 끊기, 설정 저장·이름 바꾸기)를 그 연결을 쓰는 편집기에 알려
  탭 제목과 기본 스키마 콤보를 갱신한다. D단계에서 남긴 "연결 이름을 바꿔도 탭 제목이 바뀌지 않음"이 이것으로 해결되었다.

### Script as, Select Top 1000 Rows, View DDL (`ObjectScripts`)

SWT의 "Generate SQL" 메뉴가 쓰는 모델 계층 생성기(`com.seizia.chromite.model.sql.generator`, UI 의존 없음)를 그대로 쓴다. 모두 DB 메타데이터를 읽으므로
진행 대화상자(`ProgressDialog`, 300ms 뒤에 보임, Cancel)의 작업 스레드에서 만든다.

| 메뉴 | 대상 (노드의 객체) | 만드는 방법 |
|---|---|---|
| Script as > CREATE To | `DBPScriptObject`(테이블, 뷰, 프로시저, 함수, 트리거, 인덱스 등. 연결·폴더 제외) | `SQLGeneratorDDL`(SWT "Generate SQL > DDL"): 테이블·뷰는 `DBStructUtils.generateTableListDDL`, 그 밖은 `getObjectDefinitionText` |
| Script as > SELECT To | `DBSEntity`이면서 `DBSDataContainer`(테이블, 뷰) | `SQLGeneratorSelect`(SWT "Generate SQL > SELECT"): 숨은 열을 뺀 열 목록, 완전한 이름 |
| Select Top 1000 Rows | 위와 같음 | SELECT + 방언의 행 수 제한 → 새 편집기에서 바로 실행 |
| View DDL | Script as CREATE와 같음 | 같은 DDL을 읽기 전용 탭(`DdlViewerPanel`, 제목 `객체 이름 [DDL]`)에 보임 |

- **행 수 제한 문법:** 방언 이름으로 분기하지 않고, 실행 엔진이 최대 행 수를 SQL에 넣을 때 쓰는 연결의 `DBCQueryTransformProvider.createQueryTransformer(RESULT_SET_LIMIT)`로
  만든 SELECT를 바꾼다(`setParameters(0, 1000)` → `transformQueryString`). SQL Server는 `QueryTransformerTop`(`SELECT TOP 1000 …`), SQLite·MySQL·PostgreSQL 등은
  `QueryTransformerLimit`(`… LIMIT 1000`)이다. 변환기가 없거나 적용할 수 없으면 SELECT를 그대로 두고 가져오기 단계에서 자른다. 끝에 방언의 기본 구분자를 붙인다.
- **편집기 최대 행 수:** 편집기는 연결의 최대 행 수(`resultset.maxrows`, 기본 200)까지만 가져오므로 `LIMIT 1000`이어도 200행에서 멈춘다.
  그래서 Select Top으로 연 편집기는 최대 행 수를 1000(연결 설정이 더 크면 그 값)으로 올린다(`SqlEditorPanel.setMaxRows` → `SQLQueryExecuteJob.setResultSetLimit`).
  이 편집기에서 나중에 실행하는 쿼리에도 같은 한도가 적용된다.
- **New Query Editor Window:** 노드의 연결로 새 편집기(`SQLQueryN.sql`)를 열고 스크립트를 채운다. 만든 직후에는 고침 표시가 없다(다시 만들 수 있는 내용).
  **Clipboard:** `DBPPlatformUI.copyTextToClipboard`.
- **알려진 차이:** `SQLGeneratorDDL`은 `OPTION_INCLUDE_OBJECT_DROP`을 켠다. 이 옵션을 읽는 것은 지금 MySQL 테이블(`MySQLTableManager`)뿐이라
  MySQL 테이블의 CREATE 스크립트에는 SWT처럼 `DROP TABLE` 문이 앞에 붙는다(SSMS의 "CREATE To"에는 없음). 생성기 옵션(완전한 이름, 주석 포함 등)은 기본값이다.

### 결과 복사와 CSV 내보내기 (`ResultSetExport`)

- **Copy (Ctrl+C):** C단계와 같은 `JTable` 전송 처리기(선택한 칸의 표시 문자열, 탭·줄바꿈 구분). 메뉴 항목은 같은 동작을 부른다.
  2026-11-28부터 표의 전송 처리기는 Chromite 것이다: 탭·줄바꿈·`"`가 든 값은 큰따옴표로 감싸고 HTML 표는 이스케이프한다
  ([swing-grid-editing.md](swing-grid-editing.md) "엑셀로 붙여넣는 복사").
- **Copy with Headers (Ctrl+Shift+C):** 선택한 행·열의 열 이름 줄을 앞에 붙여 같은 형식으로 복사한다.
- 오른쪽 클릭한 칸이 선택 밖이면 그 칸을 선택하고 메뉴를 연다.
- **Export to CSV…:** 파일 대화상자 옆에 옵션(열 머리글 포함, 구분자 쉼표·세미콜론·탭, UTF-8 BOM(Excel용), 수식 이스케이프)과 안내 문구를 둔다.
  안내: "이 표가 이미 가져온 N행을 내보내며 쿼리를 다시 실행하지 않는다", 최대 행 수에서 멈춘 결과는 "그 뒤 행은 내보내지 않는다"를 굵게. 옵션은 실행 중에 기억한다.
  - 쓰기는 진행 대화상자의 작업 스레드에서 한다(1000행마다 진행·취소 확인). 취소하거나 실패하면 쓰다 만 파일을 지운다.
  - 형식은 RFC 4180: 구분자·큰따옴표·CR·LF가 있는 값만 큰따옴표로 감싸고 안의 큰따옴표는 두 번 쓴다. 줄 끝은 CRLF, 문자 집합은 UTF-8. NULL은 빈 칸(`DataExporterCSV` 기본값과 같음).
  - 수식 이스케이프(기본 켬, `DataExporterCSV`의 기본 동작과 같은 규칙): `= + - @`, 탭, CR, LF(전각 포함)로 시작하는 값 앞에 `'`를 붙인다(CSV injection 방지). 숫자 열과 NULL은 건드리지 않는다.
- **`DataExporterCSV`(data.transfer)를 쓰지 않은 이유:** `data.transfer` 번들은 Swing 제품에 들어 있지만(`com.seizia.chromite.runtime.feature`), 이 내보내기는 원래 값(`Object[]`),
  열 바인딩(`DBDAttributeBinding[]`), LOB 읽기용 열린 세션(`exportRow(DBCSession, …)`)이 필요하다. Swing 결과 표는 C단계 설계대로 작업 스레드에서 값을 표시 문자열로 바꾸고
  원래 값을 놓아 주므로(`ResultSetGridReceiver`) 그 입력이 없다. 원래 값을 결과 표에 계속 들고 있게 바꾸는 것은 LOB·세션 수명 문제가 커서, 화면에 보이는 값을 그대로 쓰는 쪽을 골랐다.
  그래서 숫자·날짜는 화면 표시 형식이다(숫자 묶음 기호는 기본 설정에서 꺼져 있음, `DataFormatterProfile`).
- **XLSX 내보내기: 보류(F단계에서 구현, "구현 현황 — F단계").** 모델의 XLSX 내보내기(`DataExporterXLSX`, `com.seizia.chromite.data.office`)는 SWT 의존이 없지만, 그 번들과 Apache POI 번들(`org.jkiss.bundle.apache.poi`)은
  `com.seizia.chromite.ext.office.feature`에만 있고 Swing 피처(`com.seizia.chromite.swing.feature`)에는 없다. 피처를 바꾸는 작업은 이번 범위(Swing 플러그인) 밖이고,
  위와 같은 이유로 원래 값도 필요하다. 메뉴에 넣지 않았다.

### 확인

- 빌드: `-Pproduct-chromite-swt,product-chromite-swing` BUILD SUCCESS. Swing 결과물 번들 수는 Windows x64 129개, macOS arm64 130개(D단계와 같음)이고,
  이름에 `swt`, `jface`, `org.eclipse.ui`, `org.eclipse.e4.ui`가 들어간 번들은 둘 다 0개다. 새 번들 의존은 없다(`data.transfer`·`data.office`를 쓰지 않음).
- Windows에서 in-process JVM(`-vm …\bin\server\jvm.dll`)으로 C단계 작업 공간 사본에 SQLite 연결 하나(`Chinook Copy`, Album 1번 제목을 `Copy: …`로 바꾼 사본)를 더해 열고
  키보드·마우스로 확인했다:
  - **파일:** Ctrl+O로 CRLF·BOM 없는 `test1.sql`을 Object Explorer 선택 없이 열기 → `test1.sql - not connected`, 기본 스키마 `< N/A >`. F5 → "연결을 먼저 고르라"는 안내.
    연결 콤보에서 `Chromite Sample Database` → 제목이 바뀌고 F5로 3행. 한 줄 입력 → 제목 끝 `*`. Ctrl+S → `*` 사라짐, 파일이 CRLF·BOM 없이 저장됨(바이트 확인).
    다시 입력 후 탭 닫기 → "Save changes to test1.sql?" → Cancel이면 탭이 남고, Don't Save면 닫히며 파일에는 저장한 내용만 있음.
    Object Explorer에서 연결을 고른 뒤 File > Recent Files > `1 …test1.sql` → 그 연결로 다시 열리고 저장한 내용이 그대로.
    UTF-8 BOM·LF·한글 주석 파일을 열어 고치고 저장 → BOM(`EF BB BF`), LF, 한글이 그대로.
  - **연결 바꾸기:** 같은 편집기에서 연결 콤보를 `Chinook Copy`로 바꾸고 F5 → 1행 제목이 `Copy: For Those About To Rock…`(사본 DB에서 실행), 탭 제목도 바뀜.
    SQLite는 카탈로그·스키마 기본값이 없어 기본 스키마 콤보는 `< N/A >`로 꺼져 있다.
  - **Script as > CREATE To > New Query Editor Window (Album):** `SQLQuery1.sql`에 `CREATE TABLE [Album] (…)`(기본 키, 외래 키, 인덱스 포함), 고침 표시 없음.
  - **View DDL (Album):** `Album [DDL]` 읽기 전용 탭, 같은 DDL. 이 탭에서는 아래 Results/Messages가 자리 표시로 바뀜.
  - **Select Top 1000 Rows (Track, 3503행):** `SELECT TrackId, Name, … FROM Track LIMIT 1000;`(SQLite 변환기의 `LIMIT`)이 바로 실행되어 1000행(연결 최대 행 수 200을 넘음).
  - **CSV (Album, Select Top으로 347행):** 결과 표 오른쪽 클릭 → Export to CSV… → 옵션과 "347 rows already fetched … not run again" 안내 → 저장.
    파일: UTF-8 BOM, 머리글 `AlbumId,Title,ArtistId`, 348줄, 줄 끝 CRLF, 쉼표가 있는 제목만 큰따옴표(`54,"Chronicle, Vol. 1",76`).
    특수 값 쿼리(`'a "q" b'`, `'x,y'`, NULL, `'=1+1'`, 줄바꿈이 든 값, `-5`)를 내보내면 `"a ""q"" b","x,y",,'=1+1,"l1␊l2",-5`.
  - **복사:** Ctrl+Shift+C는 머리글 줄 + 탭 구분 값, Ctrl+C는 값만(같은 형식).
  - **끝내기:** 고친 편집기가 있는 상태에서 File > Exit → "Save changes to the following items? SQLQuery3.sql" → Cancel이면 앱이 남고, Don't Save면 종료.
- 디버그 로그(`.metadata/dbeaver-debug.log`)에 ERROR/WARN/예외 없음. Eclipse 로그(`.metadata/.log`)에 새 항목 없음.
- 확인하지 못한 것: 기본 스키마 바꾸기(카탈로그·스키마가 있는 서버형 DB가 없음, 모델 코드 경로만 확인), SQL Server `TOP` 변환, MySQL 테이블 CREATE의 DROP 문, macOS 실행.

### E단계에서 남긴 것

- XLSX 내보내기(위 "결과 복사와 CSV 내보내기", F단계에서 구현), "다시 실행해서 모든 행 내보내기"(지금은 가져온 행만).
- 기본 스키마: 트랜잭션에 속하는 기본값 변경의 커밋 확인, 다른 카탈로그의 스키마 고르기. 서버형 DB에서 실행 확인.
- ~~편집기별 별도 연결(SSMS는 쿼리 창마다 연결) — 기본 스키마가 같은 연결의 모든 편집기에 적용되는 원인.~~ 2026-11-07 고침([transactions.md](transactions.md) "쿼리 창마다 별도 연결").
- 파일: 다른 프로그램이 바꾼 파일 다시 읽기, 문자 집합 직접 고르기(Save with Encoding), 파일 끌어다 놓기, 프로젝트 `Scripts` 폴더 연동.
- Script as의 DROP / ALTER / INSERT / UPDATE / DELETE, Edit Top 200 Rows(결과 편집, G단계에서 구현), 생성기 옵션 설정 화면.
  (2026-11-07: INSERT / UPDATE / DELETE 등은 "SQL 생성" 메뉴, DROP 스크립트는 삭제의 미리 보기로 옮김. "Object Explorer 개체 작업" 절)

## 구현 현황 — F단계

F단계의 목표는 DataGrip의 핵심 강점인 SQL 자동완성과, MVP 7번의 남은 항목인 결과 표 Excel(XLSX) 내보내기다.

### 구성

| 클래스 | 역할 |
|---|---|
| `SqlCompletionAnalysis` (새) | 제안 계산(작업 스레드). 커서 위치의 문장을 파서로 찾아 의미 모델을 만들고 model.sql의 `SQLQueryCompletionAnalyzer`를 돌린다 |
| `SqlCompletionPopup` (새) | 자동완성 팝업과 활성화(Ctrl+Space, `.`, 글자 입력), 비동기 분석·취소, 입력에 따른 거르기, 넣기 |
| `SqlEditorPanel` (변경) | 팝업 연결, `complete()`, 탭을 닫으면 분석 취소 |
| `MainFrame` (변경) | Query > Complete(Ctrl+Space), Query > Auto-Complete While Typing |
| `SQLScriptBatches` (변경, model.sql) | `createParserContext`를 공개(자동완성이 실행과 같은 파서 문맥을 씀) |
| `ResultSetGridReceiver` (변경) | 숫자·불리언·날짜 원래 값과 열 바인딩을 표시 문자열과 함께 넘김 |
| `ResultSetGrid` (변경) | `Data`에 원래 값·바인딩, 오른쪽 클릭 "Export to Excel (XLSX)…" |
| `ResultSetExport` (변경) | XLSX 내보내기(`DataExporterXLSX`), CSV와 같은 파일 대화상자·안내 문구를 함께 씀 |
| `com.seizia.chromite.swing.feature` (변경) | `com.seizia.chromite.data.office`, `org.jkiss.bundle.apache.poi`와 Apache Commons 번들 6개 |

### 자동완성: 분석기 선택 근거 (SWT 편집기 조사)

- **SWT가 쓰는 분석기:** `SQLCompletionProcessor.computeCompletionProposals`([SQLCompletionProcessor.java:177-233](../../plugins/com.seizia.chromite.ui.editors.sql/src/com/seizia/chromite/ui/editors/sql/syntax/SQLCompletionProcessor.java))는
  설정 `SQLEditor.ContentAssistant.experimental.mode`(기본값 `NEW`, `SQLEditorPreferencesInitializer.java:86`)가 새 엔진을 켜고, 고급 강조·메타데이터 읽기 설정이 켜져 있고(둘 다 기본 켬, 같은 파일 :115-116),
  방언이 `BasicSQLDialect`이면 새 엔진 `SQLQueryCompletionAnalyzer`(model.sql `semantics.completion`)를 쓴다. 예전 엔진 `SQLCompletionAnalyzer`는 모드가 `DEFAULT`/`COMBINED`이거나 새 엔진 조건이 안 맞을 때만 쓴다.
  `SQLDialect`를 구현하는 유일한 추상 클래스 `AbstractSQLDialect`의 하위 클래스는 `BasicSQLDialect` 하나라 모든 방언이 조건을 만족한다. 그래서 **SWT 기본 설정은 새 엔진만 쓴다.** Swing 편집기도 새 엔진만 쓴다.
- **실행 방식:** SWT는 분석기마다 시스템 Job(`ProposalSearchJob`/`NewProposalSearchJob`)을 예약하고 `DBExecUtils.tryExecuteRecover`(연결 끊김 복구)로 감싼다. UI 스레드는 `UIUtils.waitJobCompletion`으로 이벤트를 돌리며 기다리고,
  그동안 커서가 움직였으면(`evaluateJobResult`) 결과를 거르거나 Job을 다시 만든다. 시간 제한은 없고 취소만 있다.
- **요청 만들기:** `new SQLCompletionRequest(completionContext, document, offset, editor.extractQueryAtPos(offset), simpleMode)` + `setContentType(분할 영역)`. `simpleMode`는 자동 실행일 때 켠다.
  커서 바로 앞이 한 줄 주석·제어 명령이면 제안하지 않고, 커서 위치가 일반 SQL·문자열·따옴표 이름일 때만 분석한다.
- **완성 문맥:** 새 엔진은 SWT 편집기의 백그라운드 파싱 Job이 만든 의미 모델에서 문맥을 얻는다(`SQLBackgroundParsingJob.obtainCompletionContext`). Swing 편집기에는 그 Job이 없어서,
  요청마다 커서가 있는 문장 하나를 `SQLScriptParser.extractQueryAtPos`로 찾아 SWT 파싱 Job과 같은 인자로 `SQLQueryModelRecognizer.recognizeQuery`를 부르고
  `SQLDocumentSyntaxContext` → `SQLQueryCompletionContext.prepareCompletionContext`로 문맥을 만든다(모델 계층만 쓰는 선례: `model.lsp`의 `LspSQLCompletionContextParser`).
  문장 밖(빈 줄, 문장 사이)은 `prepareOffquery`(문장 첫 키워드)다.
- **완성 옵션(`SQLCompletionContext`):** SWT 설정 키(`SQLPreferenceConstants`)는 SWT 번들에 있고 Swing 제품에는 설정 화면이 없으므로 SWT 기본값을 그대로 옮겼다
  (이름 안 어디든 일치, 이름순 정렬, 제안 뒤 공백, 값 제안 끔, 프로시저 검색 끔 등). 짧은/완전한 이름 형식은 모델 설정(`SQLModelPreferences`)을 연결 설정에서 읽는다.
  메타데이터 읽기·함수 검사도 SWT 기본값(켬/끔)이다. 모델 계층에는 이 둘의 기본값이 없어 설정을 그대로 읽으면 꺼져서 테이블·열을 찾지 못한다. 연결의 `META_DISABLE_EXTRA_READ`는 SWT처럼 따른다.
- **안 한 것:** 스크립트 변수(`@set`) 추적(편집기 단위 변수 유지는 2026-11-08에 생겼지만 자동완성은 그 변수를 제안하지 않음), 제어 명령(`@`) 이름 제안, 템플릿, 제안 설명 창(설명은 목록 도구 설명으로만 보임).

### 자동완성: 동작

| 동작 | 내용 |
|---|---|
| Ctrl+Space (편집기, Query > Complete) | 커서 위치의 제안. 연결되어 있지 않으면 F5처럼 연결한다. 제안이 하나뿐이면 목록 없이 바로 넣는다(SWT 기본 "단일 제안 자동 삽입") |
| `.` 입력 | 별칭·스키마 뒤 이름 목록(항상 켬) |
| 글자·`_` 입력 | Query > Auto-Complete While Typing이 켜져 있으면(기본 켬, SWT도 기본 켬) 입력이 멈춘 뒤 자동 실행. 연결은 열지 않는다 |
| 위·아래, Page Up/Down | 목록 이동 |
| Enter, Tab, 두 번 누르기 | 넣기 |
| Esc | 닫기(분석 중이면 취소) |

- **비동기와 취소:** 분석은 시스템 Job에서 하고 EDT는 기다리지 않는다. 자동 실행은 마지막 입력 뒤 지연 시간(기본 200ms)이 지나야 시작하고, 분석 중에 문서가 바뀌면 그 Job을 취소하고
  지연 시간 뒤 새 위치에서 다시 분석한다(계속 입력하는 동안에는 분석을 끝까지 돌리지 않음). 요청 번호로 늦게 끝난 이전 결과를 버린다.
- **목록이 뜬 뒤:** 이름 글자를 더 입력하거나 지우면 다시 분석하지 않고 받은 제안을 거른다. 일치·점수는 엔진의 `SQLQueryCompletionProposal.validate`, 정렬은 SWT 팝업과 같은
  `SQLCompletionProposalComparator`(점수 → 이름 → 종류)다. 남는 제안이 없거나, 이름이 아닌 글자를 입력하거나, 커서가 단어 앞으로 가거나, 편집기가 초점을 잃거나 창이 움직이면 닫는다. `.`을 입력하면 닫고 새로 분석한다.
- **넣기:** SWT 새 엔진 제안(`SQLEditorQueryCompletionProposal.apply`)과 같이 교체 시작 위치부터 커서까지를 엔진이 만든 글자로 바꾸고 커서를 그 뒤에 둔다.
  따옴표가 필요한 이름의 따옴표, 대소문자, 테이블 별칭(`Album a`), 테이블·열 뒤 공백은 엔진(`SQLQueryCompletionTextProvider`, `prepareReplacementString`)이 정한다. 되돌리기 한 번에 취소되게 한 편집으로 묶었다.
  뒤 공백은 커서 뒤에 이미 공백이 있어도 붙는다(`select a.| from` → `a.Title  from`). SWT 새 엔진도 같은 방식으로 넣는다.
- **표시:** 아이콘은 Object Explorer와 같은 `NodeIcons`로 엔진이 고른 객체 종류 아이콘(테이블, 뷰, 열, 함수, 키워드 등)을 그리고, 오른쪽에 엔진의 꾸밈 글자(열의 테이블 등)를 흐리게 쓴다.
- **팝업 창:** 초점을 가져가지 않는 소유 창(`JWindow`, `focusableWindowState = false`)이라 입력은 편집기로 계속 가고, 목록 키는 편집기의 키 리스너가 키 바인딩보다 먼저 받아 소비한다.
  단어 아래(화면에 자리가 없으면 위)에 뜬다. 테마를 바꾸면 FlatLaf가 모든 창을 다시 그리므로 팝업도 바뀐다.

설정(이 번들 설정 저장소):

| 키 | 기본값 | 뜻 |
|---|---|---|
| `sqlEditor.completion.autoActivateOnLetters` | `true` | 글자·`_` 입력 뒤 자동 실행 (Query > Auto-Complete While Typing) |
| `sqlEditor.completion.autoActivationDelay` | `200` | 자동 실행 전 기다리는 시간(ms). 설정 화면은 없다 |

### AutoComplete 라이브러리를 쓰지 않은 이유

RSyntaxTextArea의 `com.fifesoft:autocomplete`(BSD-3) 3.3.2 소스를 확인했다.

- `AutoCompletion.refreshPopupWindow`(:818-839)가 EDT에서 `CompletionProvider.getCompletions`를 동기로 부르고, 목록이 떠 있는 동안 입력마다 다시 부른다(`AutoCompletePopupWindow.doAutocomplete`, :275).
  DB 메타데이터를 읽는 분석을 EDT 밖에서 취소하며 돌리려면 제공자를 결과 캐시로 바꾸고 활성화를 따로 만들어야 한다.
- `insertCompletion`(:627-650)은 커서 앞 "이미 입력한 글자"(`getAlreadyEnteredText`)만 바꾼다. 엔진 제안의 교체 시작 위치(따옴표 이름, 구조 구분자 뒤 등)를 쓰려면 이것도 바꿔야 한다.
- 제공자·활성화·넣기를 모두 바꾸면 남는 것은 팝업 창뿐이라, 의존성(빌드 때 받기, `Bundle-ClassPath`, 체크섬, NOTICE)을 늘리지 않고 팝업을 직접 만들었다(`SqlCompletionPopup`).

### XLSX 내보내기

- **번들:** `com.seizia.chromite.data.office`(`DataExporterXLSX`, SWT 의존 없음, `Require-Bundle`은 `data.transfer`와 POI뿐)와 `org.jkiss.bundle.apache.poi` 5.4.3
  (POI 5.4.0과 의존 jar를 담은 DBeaver 번들, `Require-Bundle`은 Apache Commons 6개, `Import-Package`는 `org.slf4j`)를 Swing 피처에 넣었다.
  두 번들은 Office 확장 피처 `com.seizia.chromite.ext.office.feature`에만 있고, 이 피처는 SWT 제품에 들어 있지 않다(설치 원본이던 CE 업데이트 저장소 `product/repositories`는 2026-11-07 삭제, [build.md](build.md) "빌드하는 제품").
  피처의 나머지 번들 `com.seizia.chromite.data.office.ui`(SWT)는 넣지 않았다. Swing 번들은 `data.transfer`·`data.office`를 `Require-Bundle`로 쓴다.
  B단계의 JSVG처럼 SWT만 제공하는 능력을 요구하는지 확인했다: 새 번들 매니페스트에 `Require-Capability`가 없고(POI 번들은 `osgi.ee`뿐), 빌드 결과에 SWT 계열 번들이 들어오지 않았다(아래 확인).
- **원래 값을 남기기로 한 근거:** E단계 결과 표는 값을 표시 문자열로만 가지고 있다. 표시 문자열을 다시 숫자로 읽는 방법은 정확하지 않다.
  숫자 표시 형식은 지역 설정의 `NumberFormat`이고(소수점 기호가 지역마다 다름) 최대 소수 자릿수가 10 이상으로 잘린다(`NumberFormatSample` :56, `NumberDataFormatter` :69-80). 날짜도 표시 형식을 알아야 다시 읽을 수 있다.
  그래서 수신기가 결과 집합이 열려 있는 동안 받은 값 중 숫자·불리언·날짜(`java.util.Date`, `java.sql.Time` 제외)만 표시 문자열과 함께 남긴다. 이 값들은 결과 집합·세션과 무관한 불변 객체라
  LOB처럼 수명 문제가 없다. 원래 값이 하나도 없는 행은 배열을 만들지 않는다.
- **메모리 측정 (2026-11-06):** 샘플 DB의 `Track` 1000행(9열: INTEGER 6, NVARCHAR 2, NUMERIC 1)을 JBR 25에서 같은 방식으로 담아 GC 후 힙 차이를 쟀다(20벌 평균).
  표시 문자열 행만 437,280바이트, 원래 값 사본을 더하면 146,950바이트가 늘었다(약 34%). 기본 최대 행 수(200)나 Select Top 1000 기준으로 결과 표 하나에 수백 KB 이내라 받아들였다.
- **쓰기:** 모델의 `DataExporterXLSX`를 그대로 쓴다(머리글 굵게·테두리, 숫자·불리언·날짜 셀, 셀 최대 글자 수, 시트당 최대 행 수 나누기 등 SWT와 같은 결과). 세션·결과 집합 없이 부르도록
  내보내기 사이트(`IStreamDataExporterSite`)를 결과 표 데이터로 구현했다: 열은 결과 집합의 바인딩, 행은 남긴 원래 값이 있으면 그 값, NULL이면 빈 칸, 나머지는 표시 문자열(값 처리기를 다시 거치지 않음).
  속성은 Office 확장의 "Open in Excel"(`OpenSpreadsheetHandler`)과 같은 `DataExporterXLSX.getDefaultProperties()`(행 번호 없음, 얇은 테두리, 기본 시트 이름)에 머리글 포함 여부를 더했다.
  날짜 형식, 수, 시트의 모양은 엔진의 기본값이다([swing-data-transfer.md](swing-data-transfer.md) "읽기 좋은 Excel 파일").
- **대화상자:** CSV처럼 저장 대화상자 옆에 "Include column headers"와 "이미 가져온 N행만 내보내며 쿼리를 다시 실행하지 않는다" 안내(최대 행 수에서 멈춘 결과는 굵게 경고).
  쓰기는 진행 대화상자의 작업 스레드에서 하고, 취소·실패하면 파일을 지운다. CSV 동작은 바뀌지 않았다(파일 대화상자·안내 문구 코드만 함께 씀).

### 확인 (2026-11-06)

- 빌드: `-Pproduct-chromite-swt,product-chromite-swing` BUILD SUCCESS. Swing 결과물 번들 수는 Windows x64 137개, macOS arm64 138개(E단계 130/131 + 7)이고,
  이름에 `swt`, `jface`, `org.eclipse.ui`, `org.eclipse.e4.ui`가 들어간 번들은 둘 다 0개다. 새 번들: `com.seizia.chromite.data.office`, `org.jkiss.bundle.apache.poi` 5.4.3,
  `org.apache.commons.commons-collections4` 4.6.0, `commons-compress` 1.28.0, `commons-io` 2.22.0, `lang3` 3.20.0, `text` 1.15.0
  (`commons-codec`은 이미 있었음). `bundles.info`에 모두 들어 있다.
- Windows에서 in-process JVM(`-vm …\bin\server\jvm.dll`)으로 E단계 작업 공간 사본(샘플 SQLite 연결 2개)을 열어 키보드·마우스로 확인했다. 팝업은 별도 창이라 창별로 찍어 확인했다.
  - **테이블:** `select * from Al` + Ctrl+Space → `Album a`, `Playlist p`, `PlaylistTrack pt`(이름 안 일치, 테이블 아이콘, "- Table") → Enter → `select * from Album a `.
    라이트 테마에서 `select * from A` + Ctrl+Space → 테이블 7개 목록, 아래 화살표 + Enter → `Artist a`.
  - **별칭 뒤 열:** `select a from Album a`에서 `a` 뒤에 `.` 입력 → 자동으로 `AlbumId : INTEGER`, `ArtistId : INTEGER`, `Title : NVARCHAR`(열 아이콘) → `Ti` 입력하면 `Title`, `ArtistId`로 걸러짐 → Enter → `a.Title`.
  - **키워드:** 새 줄에서 `sel` + Ctrl+Space → 제안이 하나라 바로 `SELECT `가 들어감. 글자 입력 자동 실행으로 `up` → `UPDATE`(키워드 아이콘) 목록.
  - **글자 입력 자동 실행:** `select * from Ar`을 입력하고 멈추면 `Artist a`, `PlaylistTrack pt`.
  - **연결 전:** 연결하지 않은 `Chinook Copy`의 새 편집기에서 `select * from Ge` + Ctrl+Space → 연결되고(탐색기에 연결 표시) `Genre g`가 들어감.
  - **테마:** 다크 테마에서 연 편집기를 라이트로 바꾼 뒤 처음 띄운 팝업이 다크 색으로 남는 문제를 찾아 고쳤다(팝업 창을 처음 만들 때 현재 테마로 맞춤). 고친 뒤 라이트 테마 팝업 확인.
  - **XLSX:** Album에서 Select Top 1000 Rows(347행) → 결과 표 오른쪽 클릭 → Export to Excel (XLSX)… → 옵션("Include column headers", "Exports the 347 rows already fetched…") → 저장.
    Python `zipfile` + `xml.etree`로 읽은 결과: 시트 1개, 348행(머리글 `AlbumId`, `Title`, `ArtistId` + 347행), `AlbumId`·`ArtistId`는 모두 숫자 셀, `Title`은 문자열.
    `select InvoiceId, InvoiceDate, BillingState, Total, Total > 10 as big from Invoice limit 5` → `Total`(NUMERIC) `1.98` 등 숫자 셀, NULL인 `BillingState`는 빈 칸,
    `styles.xml`에 날짜 형식 `yyyy-MM-dd HH:mm:ss`. SQLite 드라이버는 `InvoiceDate`(DATETIME)를 문자열로 돌려주어 날짜 셀은 실제로 확인하지 못했다(문자열 셀).
  - **CSV:** 같은 결과의 CSV 내보내기 대화상자·파일 형식이 E단계와 같음(`1,2009-01-01 00:00:00,,1.98,0`).
- 디버그 로그에 ERROR/WARN/예외 없음. 다만 XLSX를 처음 쓸 때 POI가 쓰는 Log4j API가 표준 오류로
  `Log4j API could not find a logging provider.`를 한 번 남긴다(Swing 제품에 Log4j 구현이 없음. 기록만 안 될 뿐 내보내기에는 영향 없음).
- 확인하지 못한 것: 날짜·시각 셀(날짜 객체를 돌려주는 서버형 DB 없음), 큰 스크립트에서의 분석 시간, macOS 실행.


### F단계에서 남긴 것

- 자동완성: 설정 화면(지연 시간, 이름 형식, 대소문자 등), 제안 설명 창(객체 정보), 스크립트 변수·제어 명령·템플릿 제안, 함수 인자 도움말, 편집기별 연결(지금은 연결의 기본 문맥).
  큰 스크립트에서 SWT처럼 의미 모델을 미리 만들어 두는 백그라운드 파싱(지금은 요청마다 커서 문장 하나만 분석).
- XLSX: 시트 이름·날짜 형식·행 번호 등 내보내기 옵션 화면, "다시 실행해서 모든 행 내보내기", 시각(`TIME`) 셀 형식.
  POI의 Log4j API 경고("could not find a logging provider")를 없애려면 Log4j를 slf4j로 보내는 구현 번들이나 실행 옵션이 필요하다(제품 구성 변경이라 이번에는 하지 않음).

## 구현 현황 — G단계

G단계의 목표는 쿼리 결과를 표에서 고치고 DB에 저장하는 것이다(SSMS "Edit Top 200 Rows", DataGrip 그리드 편집, MVP 5번의 남은 항목).

### 구성

| 클래스 | 역할 |
|---|---|
| `ResultSetEditModel` (새) | 편집할 수 있는 결과 하나의 행(지금 값·표시 문자열·처음 값·상태)과 편집 연산. 모델 계층의 `DBDResultSetModel` 구현. 편집 가능 판단(`getReadOnlyReason`) |
| `ResultSetEditPersister` (새) | 모델 계층의 저장 엔진 `DBDResultSetDataUpdater`를 상속. 저장 Job(`DataUpdaterJob` + 트랜잭션), 생성된 키 받기, 저장한 행 다시 읽기 |
| `ResultSetGridReceiver` (변경) | 값 객체가 아닌 원래 값을 `fetchEnd`까지 남기고, `DBExecUtils.bindAttributes`로 열을 테이블 열·키에 묶은 뒤 편집 모델을 함께 넘김 |
| `ResultSetGrid` (변경) | 셀 편집기, NULL·행 추가·삭제, 바뀐 셀 색, 표 위 상태 줄(Save / Cancel, 바뀐 수, 읽기 전용 이유), 저장 흐름 |
| `QueryResultsView` (변경) | 저장 메시지를 Messages에 쓰기, 편집기에 저장하지 않은 변경·저장 중 여부 알리기, 닫기 전 모두 저장 |
| `SqlEditorPanel` (변경) | 다시 실행 전 저장하지 않은 변경 확인, 저장 중 실행 막기 |
| `MainFrame` (변경) | 탭 닫기·앱 끝내기에서 결과 변경도 Save / Don't Save / Cancel로 묻기(E단계 확인 흐름 재사용) |

새 번들 의존은 없다. 저장 엔진(`com.seizia.chromite.model.data.resultset`), 행 다시 읽기(`RowDataReceiver`, `SQLQueryDataContainer`)는 이미 쓰던 `model`·`model.sql` 번들에 있다.

### SWT 편집 구조 조사와 재사용 방식

- **편집 가능 판단 (SWT):** `ResultSetDataReceiver.fetchEnd`가 `DBExecUtils.bindAttributes(session, entity, resultSet, bindings, rows)`를 부른다
  ([ResultSetDataReceiver.java:163](../../plugins/com.seizia.chromite.ui.editors.data/src/com/seizia/chromite/ui/controls/resultset/ResultSetDataReceiver.java)).
  이 함수가 결과 열을 테이블 열(`setEntityAttribute`)에 묶고, `bindUniqueIdentifiers` → `getBestIdentifier`(기본 키 인덱스 → 고유 인덱스 → 제약 조건 → ROWID → 가상 키)로
  테이블마다 `DBDRowIdentifier`를 만들어 각 열에 단다([DBExecUtils.java:759-1030](../../plugins/com.seizia.chromite.model/src/com/seizia/chromite/model/exec/DBExecUtils.java)).
  `ResultSetModel.setData`는 `DBExecUtils.detectSingleSourceTable`로 단일 원본 테이블을 정하고(열의 식별자 테이블이 둘 이상이면 없음),
  `ResultSetViewer.isReadOnly`/`getReadOnlyStatus`는 연결 상태(`DBExecUtils.getResultSetReadOnlyStatus`), 키(`isUniqueKeyUndefinedButRequired`)로,
  열 하나는 `DBExecUtils.isAttributeReadOnly`(메타 읽기 전용, 행 식별자, `DBSDataManipulator.FEATURE_DATA_UPDATE`)로 판단한다.
  행 추가·삭제는 원본 테이블의 `FEATURE_DATA_INSERT`/`FEATURE_DATA_DELETE`다([ResultSetViewer.java:2918-2975](../../plugins/com.seizia.chromite.ui.editors.data/src/com/seizia/chromite/ui/controls/resultset/ResultSetViewer.java)).
- **저장 (SWT):** `ResultSetViewer.saveChanges` → `ResultSetPersister`(`DBDResultSetDataUpdater` 상속) → `prepareStatements` → `DataUpdaterJob`.
  엔진은 테이블의 `DBSDataManipulator.insertData/updateData/deleteData`로 문장을 만들고 실행한다(SQL을 직접 만들지 않음). 성공하면 설정 `resultset.edit.refreshAfterUpdate`(기본 켬)에 따라
  추가·수정한 행을 키로 다시 읽는다(`refreshInsertedRows`/`RowRefreshJob`).
- **재사용 방식:** "결과 모델 분석"의 계획 2단계는 `ResultSetModel`·`ResultSetPersister`를 모델 번들로 옮기는 것이었다. 조사해 보니 저장에 필요한 계약은 이미 모델 계층의
  인터페이스(`DBDResultSetModel`, `DBDValueRow`)와 추상 클래스(`DBDResultSetDataUpdater`, `DBDDataStatementInfo`, `DataUpdaterJob`)로 나뉘어 있고,
  `ResultSetPersister`는 그 위에 `ResultSetViewer` 갱신, SWT 대화상자(가상 키 정의, 저장 미리 보기, 0행 경고)를 붙인 것이다. 그래서 SWT 클래스는 옮기지 않고(SWT 결과 뷰어를 바꾸지 않음)
  Swing 번들에서 같은 추상 클래스를 상속해 SWT와 같은 규칙으로 채웠다. 문장 생성·실행·저장점·키 받기는 모델 코드를 그대로 쓴다.

### 편집 가능 판단 (`ResultSetEditModel.getReadOnlyReason`)

수신기(`fetchEnd`, Job 스레드)가 `bindAttributes` 뒤에 차례로 검사한다. 읽기 전용이면 표 위 상태 줄에 `read-only: <이유>`를 쓴다.

| 순서 | 검사 | 이유 문구 |
|---|---|---|
| 1 | `DBExecUtils.getResultSetReadOnlyStatus`(연결 안 됨, 읽기 전용 연결, 읽기 전용 데이터, 편집 권한 없음), `isResultSetReadOnly` | 모델 번들의 문구(`ModelMessages.result_set_read_only_*`: `No connection to database`, `Connection is in read-only state`, `Read-only data container`, `Data edit restricted`, 한국어 화면은 "데이터베이스 연결 없음", "읽기 전용 연결", "읽기 전용 데이터 원본", "데이터 편집 제한"). `isResultSetReadOnly`만 참이면 `no connection to database` |
| 2 | `bindAttributes` 실패 | `can't read table metadata (…)` |
| 3 | 단일 원본 테이블 없음(`detectSingleSourceTable`) | 열에 식별자가 있으면 `columns of several tables`(조인), 없으면 `no table columns`(식, 상수, 테이블을 모르는 결과) |
| 4 | 원본 테이블이 `FEATURE_DATA_UPDATE`를 지원하지 않음(2026-11-22부터 Altibase 계열 큐, 앱 변경 #157, [altibase.md](altibase.md) "큐에 맞지 않는 데이터 명령". 2026-12-26부터 `FOR UPDATE`가 아닌 Oracle 구체화된 뷰, [oracle-materialized-view-names.md](oracle-materialized-view-names.md), PostgreSQL 계열(Kingbase 제외)과 Altibase 계열의 구체화된 뷰, [materialized-view-data-changes.md](materialized-view-data-changes.md)). 가상 키로도 편집할 수 없으므로 키보다 먼저 본다 | `the table doesn't support data changes` |
| 5 | 기본 행 식별자(첫 열 순서의 식별자, SWT `getDefaultRowIdentifier`)가 없거나 불완전하거나 유효하지 않음 | `no unique key` |
| 6 | 키 열 값을 읽지 못함(값 객체·읽기 오류) | `key values can't be read` |
| 7 | 편집할 수 있는 열이 하나도 없음 | `no editable columns` |

- **이유 문구의 번들:** 순서 1의 문구는 그 판단을 하는 모델 번들(`ModelMessages`, 영어·한국어)에, 2–7은 Swing 번들(`EditorMessages`)에 있다.
  이유는 화면에 보일 뿐 다른 곳에서 비교하거나 키로 쓰지 않는다. 상태 줄이 비교하는 것은 `no unique key`(가상 키 링크) 하나이고, 같은 `EditorMessages` 문구끼리 비교한다.
- **열 단위:** 원본 테이블의 열이면서 `DBExecUtils.isAttributeReadOnly(binding, true)`가 거짓이고, 의사 열(ROWID 등)이 아니고, 자료형이 문자열·숫자·불리언·날짜인 열만 편집한다.
  식 열(`upper(Name)`)은 같은 결과 안에서도 읽기 전용이다. 데이터베이스가 늘 값을 만드는 테이블 열(생성·계산 열, `GENERATED ALWAYS` identity, SQL Server IDENTITY·rowversion,
  Oracle 가상 열)도 `isAttributeReadOnly`가 읽기 전용으로 본다(2026-12-19, [swing-grid-editing.md](swing-grid-editing.md) "데이터베이스가 만드는 열"). LOB·배열·구조체처럼 값 객체로 오는 열은 수신기가 표시 문자열을 만든 뒤 놓아 주므로 편집하지 않는다(글자 편집기로 다룰 수 없음).
- **SWT와 다른 점:** 키가 없을 때 SWT는 가상 키를 정하는 대화상자(`ValidateUniqueKeyUsageDialog`, "모든 열을 키로")를 띄우지만 Swing은 읽기 전용으로 둔다(잘못된 행을 고칠 위험을 피함).
  SWT에서 가상 키를 이미 정해 둔 테이블은 모델이 그 키를 돌려주므로 편집할 수 있다. 조인 결과에서 한 테이블의 열만 고르면(`select a.* from Artist a join Album b …`) 단일 원본이 그 테이블이고
  키가 있으면 SWT처럼 편집할 수 있다(키로 찾으므로 안전하다).
- **수신기 변경:** 값 객체가 아닌 원래 값(문자열 포함)을 `fetchEnd`까지 남긴다. `bindAttributes`가 테이블 열의 값 처리기로 바꾼 열은 남긴 값을 변환하므로 표시 문자열도 다시 만든다.
  편집할 수 있으면 원래 값을 편집 모델에 넘기고, 읽기 전용이면 F단계처럼 XLSX용 값(숫자·불리언·날짜)만 남긴다. `bindAttributes`는 SWT가 모든 결과에 부르는 것과 같아서
  테이블 메타데이터(열, 인덱스, 제약 조건)를 처음 한 번 읽는다(연결 설정 `isExtraMetadataReadEnabled`가 꺼져 있으면 캐시만 씀).
- **연결한 뒤 다른 곳에서 만든 테이블:** 연결한 뒤 다른 연결이나 다른 도구가 만든 데이터베이스의 테이블, 표 목록을 이미 읽은 데이터베이스(스키마)에 다른 곳에서 만든
  테이블을 읽은 결과는 `no table columns`(테이블 열 없음)로 읽기 전용이다. 결과를 테이블에 묶는 일(`DBExecUtils.bindAttributes` → `DBUtils.getEntityFromMetaData` →
  `getObjectByPath` → 그릇의 `getChild`)은 연결이 읽어 둔 개체 목록에서 찾고, 목록을 다 읽은 캐시(`JDBCObjectCache`, `JDBCObjectLookupCache`)는 목록에 없는 이름을
  서버에 묻지 않고 없다고 한다. 드라이버마다 같다(예: MySQL `MySQLDataSource.getChild`는 읽어 둔 데이터베이스 목록만 본다). 기본 데이터베이스가 있든 없든 같다
  (2026-12-19 MySQL 8.4에서 확인, 결함 488).
  - 쿼리 창에서 `CREATE`로 만든 것은 실행 뒤 그 그릇을 다시 읽으므로([swing-query-commands.md](swing-query-commands.md) "DDL 뒤 탐색기 갱신") 편집된다.
  - 다른 곳에서 만든 것은 Object Explorer에서 그 데이터베이스·스키마(새 데이터베이스면 연결)를 새로 고치거나(Refresh) 다시 연결(Reconnect)한 뒤 쿼리를 다시 실행하면 편집된다.
  - 목록에 없는 이름을 서버에서 다시 찾는 것은 하지 않았다. 모든 드라이버의 이름 찾기(`getChild`와 그 캐시)가 바뀌기 때문이다(2026-12-19 사용자 결정).

### 결과 그리드의 테이블 묶기 (2026-11-15, 앱 변경 #121)

- **결함:** 결과 그리드가 쿼리가 읽은 테이블이 아니라 기본 스키마(카탈로그)의 같은 이름 테이블에 묶여 편집할 수 있었다. 저장하면 그 테이블에 썼다.
  `bindAttributes`는 열마다 드라이버 메타데이터(카탈로그·스키마·테이블 이름)로 `DBUtils.getEntityFromMetaData`를 부르고, 찾지 못하면 쿼리 글에서 읽은 단일 원본 테이블을 쓴다.
  두 경로가 각각 추측했다.
  1. `DBUtils.getObjectByPath`의 마지막 대체: 이름이 엔터티가 아니면 "카탈로그·스키마 이름이 생략됐을 수 있다"며 선택된 개체(기본 스키마·카탈로그)에서 같은 이름을 찾았다.
     이름이 주어져 그 컨테이너를 찾은 뒤에도 그렇게 했다. 드라이버가 기반 테이블의 스키마 + 쿼리에 쓴 이름(별칭, 파생 테이블·WITH 이름)을 주면 그 이름이 기본 스키마의 테이블로 풀렸다.
  2. `SQLQuery`의 단일 원본: `WITH u AS (…) SELECT * FROM u`의 `u`를 테이블로 보고, 한정하지 않은 이름이라 기본 스키마의 `u`로 풀었다.
- **규칙(지금):**
  - `getObjectByPath`([DBUtils.java](../../plugins/com.seizia.chromite.model/src/com/seizia/chromite/model/DBUtils.java)): 카탈로그나 스키마 이름이 주어져 남아 있으면(카탈로그 단계가 없는 데이터 원본은 카탈로그를 버림) 결과는 그 컨테이너의 자식이거나 null이다.
    선택된 개체에서 찾는 대체는 두 이름이 모두 없을 때만 한다. 그 컨테이너에서 찾은 엔터티가 아닌 개체(시노님 등)는 그대로 돌려준다(`getEntityFromMetaData`가 `DBSAlias`를 대상으로 바꿈).
  - `getEntityFromMetaData`: 메타데이터에 스키마가 없고 모델에 단계가 없는 카탈로그만 있으면(Altibase는 파생 테이블·WITH 열에 데이터베이스 이름 `mydb`만 줌) 테이블을 찾지 않는다.
    `getObjectByPath`는 그 카탈로그를 버리고 기본 스키마에서 찾기 때문이다. AI 도구는 한정하지 않은 이름에 연결의 카탈로그를 붙여 `getObjectByPath`를 직접 부르므로(`MetadataTools.objectDdl`) 그 경로는 그대로 둔다.
  - `SQLQuery`([SQLQuery.java](../../plugins/com.seizia.chromite.model/src/com/seizia/chromite/model/sql/SQLQuery.java) `isWithQueryName`): FROM의 한정하지 않은 이름이 WITH 절 쿼리 이름이면(대소문자·따옴표 무시) 단일 원본이 없다.
  - `DBExecUtils.bindAttributes`(2026-12-28, 작업 1021, [ResultColumnTables.java](../../plugins/com.seizia.chromite.model/src/com/seizia/chromite/model/exec/ResultColumnTables.java)):
    열의 테이블은 쿼리 글이 말하는 FROM의 테이블이다. 드라이버의 이름은 그것을 확인하고 조인의 `*`를 나누는 데만 쓴다([swing-grid-editing.md](swing-grid-editing.md)
    "결과 열이 어느 테이블의 열인지"). 쿼리가 스키마나 카탈로그로 한정한 테이블이 모델에서 풀리지 않으면(앱 변경 #125) 컨테이너가 없는 드라이버의 이름으로 다시 찾지 않는다.
  - SQLite 모델(`SQLiteDataSource.getChild`): 같은 이름의 테이블이 없으면 `main`(대소문자 무시, 따옴표는 파서가 벗김)은 데이터 원본 자신이다. 그래서 `main.t`는 쿼리 글로
    풀리고, `temp.t`와 `ATTACH`한 데이터베이스의 `t`는 풀리지 않아 읽기 전용이다. 루트의 자식이 테이블일 때만이다(Cloudflare D1은 자식이 데이터베이스(카탈로그)라 바뀌지 않음).
  - 결과: 쿼리 글의 테이블(별칭이 아니라 실제 이름)을 쓰고, 글이 증명하지 못하면 읽기 전용이다. 추측한 테이블에 묶지 않는다.
- **드라이버 메타데이터(측정, `ResultSetMetaData` 그대로):**

| 엔진(드라이버) | 열의 카탈로그·스키마·테이블 | 별칭 `other.t2 u` | 파생 테이블·WITH | 뷰 |
|---|---|---|---|---|
| PostgreSQL 17 (pgjdbc 42.7.14, Chromite가 `getBaseSchemaName`·`getBaseTableName`을 읽음) | 기반 테이블의 스키마·이름 | `chr_rb_other.chr_rb_t2` | 기반 테이블 | 뷰 이름 |
| MySQL 8.4 (Connector/J 9.7.0) | 카탈로그 = 기반 데이터베이스, 테이블 = 기반 이름 | 기반 이름 | 기반 테이블 | 뷰 이름 |
| MariaDB 11.8 (MariaDB Connector/J 3.5.10) | 카탈로그 = 기반 데이터베이스, 테이블 = 기반 이름 | 기반 이름 | 카탈로그 = 기반 데이터베이스, 테이블 = 파생 테이블·WITH 이름 | 뷰 이름, 카탈로그는 뷰가 읽는 테이블의 데이터베이스 |
| SQL Server 2022 (mssql-jdbc 13.4) | 모두 빈 값 | 빈 값 | 빈 값 | 빈 값 |
| Oracle 23ai (ojdbc11 23.2) | 모두 빈 값 | 빈 값 | 빈 값 | 빈 값 |
| Altibase 7.3 (Altibase JDBC 7.3.0.0.6) | 카탈로그 `mydb`, 스키마 = 기반 스키마, 테이블 = 쿼리에 쓴 이름 | `CHR_RB_OTHER.CHR_RB_U`(별칭) | 카탈로그 `mydb`, 스키마 없음, 테이블 = 파생 테이블·WITH 이름 | 뷰 이름 |
| SQLite 3.54 (xerial 3.54.1.0, `ATTACH`한 다른 데이터베이스) | 카탈로그·스키마 빈 값, 테이블 = 기반 이름 | 기반 이름(데이터베이스 이름 없음) | 기반 이름 | 시험하지 않음 |

  Altibase 시노님은 스키마 = 대상의 스키마, 테이블 = 시노님 이름이다(`CHR_RB_OTHER.CHR_RB_S`). 조인의 별칭도 테이블 이름으로 온다(`CHR_RB_USER.A`).

- **전후(실제 그리드, 2026-11-15, 시험 서버, `chr_rb_*` 테이블. 기본 스키마에 같은 열의 `chr_rb_u`를 둠).** 표의 값은 그리드가 묶인 테이블(편집 가능) 또는 읽기 전용 이유. 굵은 칸이 읽은 테이블과 다른 테이블이었다.

| 엔진 | 모양 | 전(devel) | 후 |
|---|---|---|---|
| PostgreSQL | 모든 모양(별칭, 조인, 파생, WITH, 대소문자, `search_path`의 둘째 스키마) | 읽은 테이블 | 같음 |
| MySQL | 모든 모양 | 읽은 테이블 | 같음 |
| MariaDB | `SELECT * FROM (SELECT * FROM chr_rb_other.chr_rb_t2) chr_rb_u` | **`chr_rb_main.chr_rb_u`** | 읽기 전용(no table columns) |
| MariaDB | `WITH chr_rb_u AS (…chr_rb_other.chr_rb_t2) SELECT * FROM chr_rb_u` | **`chr_rb_main.chr_rb_u`** | 읽기 전용 |
| SQL Server | `WITH chr_rb_u AS (…) SELECT * FROM chr_rb_u` | **`chr_rb_main.dbo.chr_rb_u`** | 읽기 전용 |
| Oracle | `WITH CHR_RB_U AS (…) SELECT * FROM CHR_RB_U` | **`CHR_RB_USER.CHR_RB_U`** | 읽기 전용 |
| Altibase(기본 스키마 없음, devel) | 모든 모양 | 읽은 테이블이거나 읽기 전용 | 같음 |
| Altibase + 기본 스키마(#116) | `CHR_RB_OTHER.CHR_RB_T2 CHR_RB_U`, `… "chr_rb_u"` | **`CHR_RB_USER.CHR_RB_U`**, **`CHR_RB_USER."chr_rb_u"`** | `CHR_RB_OTHER.CHR_RB_T2`(쿼리 글의 테이블) |
| Altibase + 기본 스키마(#116) | 조인 `SELECT * …`, `SELECT CHR_RB_U.* …` | **`CHR_RB_USER.CHR_RB_U`** | 읽기 전용 |
| Altibase + 기본 스키마(#116) | 파생 테이블, WITH | **`CHR_RB_USER.CHR_RB_U`** | 읽기 전용 |
| SQLite(#125) | `chr_rb_t`, `main.chr_rb_t`, `MAIN.chr_rb_t`, `"main".chr_rb_t` | 주 데이터베이스의 `chr_rb_t` | 같음(편집이 주 파일에 씀) |
| SQLite(#125) | `chr_rb_other.chr_rb_t2`(ATTACH, 주 데이터베이스에 같은 이름 테이블) | **주 데이터베이스의 `chr_rb_t2`** | 읽기 전용(두 파일 그대로) |
| SQLite(#125) | `temp.chr_rb_tt`(주 데이터베이스에 같은 이름 테이블) | **주 데이터베이스의 `chr_rb_tt`** 모델 개체 | 읽기 전용 |
| SQLite(#125) | `chr_rb_tt`(한정하지 않음, temp 테이블이 주 테이블을 가림) | 주 테이블의 모델 개체, 편집은 temp 테이블에 씀 | 같음(아래 한계) |
| SQLite(#125) | 뷰 `chr_rb_v` | 읽기 전용(no unique key) | 같음 |

  잘못 묶인 칸은 모두 그리드의 저장으로 실제로 고쳐 보았고, 다른 연결의 SELECT로 기본 스키마의 테이블이 바뀌고 읽은 테이블은 그대로인 것을 확인했다(전). 후에는 같은 편집이 읽기 전용이라 되지 않거나 읽은 테이블에 썼다.
  나머지 모양(한정하지 않은 자기 테이블, 다른 스키마·데이터베이스의 한정 이름, SQL Server 세 부분 이름, MySQL·MariaDB의 `db.table`, PostgreSQL `search_path`, 뷰, 대소문자만 다른 이름)은 전후가 같고 편집이 읽은 테이블에 쓴다.

- **시노님:** 바뀌지 않았다. Altibase + 기본 스키마의 private 시노님(`SELECT * FROM CHR_RB_S`)은 전에는 기본 스키마에서 시노님을 찾아 대상 `CHR_RB_OTHER.CHR_RB_T2`에 묶였고, 후에는 드라이버 이름(`CHR_RB_OTHER.CHR_RB_S`)을 찾지 못해 쿼리 글의 `CHR_RB_S` → 같은 시노님 → 대상에 묶인다.
  PUBLIC 시노님, Oracle 시노님, SQL Server 시노님은 전후 모두 읽기 전용이다. 시노님을 확실히 푸는 곳은 `getEntityFromMetaData`(이미 `DBSAlias`를 대상으로 바꿈)와 각 엔진 모델의 시노님 조회(PUBLIC 시노님은 `PUBLIC` 스키마나 별도 캐시)다. 이 변경에서는 넣지 않았다.
- **호출처(`getObjectByPath` 모든 오버로드, `getEntityFromMetaData`)와 변화:**

| 호출처 | 넘기는 이름 | 변화 |
|---|---|---|
| `ResultColumnTables.findTable`(2026-12-28부터, 전에는 `DBExecUtils.bindAttributes`) → `getEntityFromMetaData` | 쿼리 글의 FROM에 있는 테이블, 드라이버 메타데이터의 테이블 | 위 전후 표 |
| `SQLSemanticProcessor.isValidTableColumn`(`:369`, 결과 필터·정렬을 쿼리에 넣을 때) | 열의 드라이버 메타데이터 | 별칭 열(MariaDB 파생 테이블, Altibase 별칭)은 테이블 열이 아니라고 보고 필터를 바깥 쿼리로 감쌈. 전에는 엉뚱한 테이블의 열로 판단 |
| `DTUtils`(`:411`, 문서형 열), `PostgreUtils.findDataType`(`:408`), `JDBCCollection.makeCollectionFromArray`(`:225`) | 열의 드라이버 메타데이터 | 별칭·파생 이름이 기본 스키마의 같은 이름 테이블 열의 자료형을 빌려 쓰지 않음. PostgreSQL 드라이버는 기반 테이블을 주므로 PostgreSQL은 변화 없음 |
| `MetadataTools.objectDdl`(`:494`, `:498`, `:503`, AI 도구) | (연결 카탈로그, 스키마, 이름), 새로 고칠 부모는 (카탈로그, null, 스키마) | 한정한 이름이 그 스키마에 없으면 null("not found"). 부모 찾기 (카탈로그, null, 스키마)는 이제 스키마를 돌려줌(전: 기본 스키마에서 스키마 이름을 찾아 null) |
| `AIUtils.findObjectByFQN`(`:838`, `:841`, AI 테이블 상세) | 이름 부분 1~3개 | 한정한 이름이 그 스키마에 없으면 null. 한정하지 않은 이름은 그대로 기본 스키마 |
| `ERDDiagram`(`:493`, 저장된 ERD 불러오기) | 저장된 FQN | 그 스키마에 없는 테이블은 "Can't find entity"로 빠짐(전: 기본 스키마의 같은 이름 테이블). Swing 제품에는 ERD 화면이 없다 |
| `ListTableNamesFunction`(`:95`), `ListSchemaNamesFunction`(`:68`) | 개체 이름 null(컨테이너만) | 변화 없음(마지막 대체 앞에서 끝남) |
| `SQLQuery.getEntityMetadata` 호출처: `DTUtils.getTableNameFromQuery`(내보내기 파일 이름), `SQLServerUtils.getTableFromQuery`(columnstore 확인), `SQLQueryExecuteJob`(결과 탭 이름) | WITH 쿼리의 단일 원본 | WITH 쿼리 이름을 테이블 이름으로 쓰지 않음(코드로 확인): 내보내기 파일 이름은 기본 패턴, SQL Server는 기본 스키마의 같은 이름 테이블로 columnstore 여부를 보지 않음, 드라이버가 테이블 이름을 주지 않는 엔진(Oracle, SQL Server)의 결과 탭 이름은 WITH 이름 대신 결과 집합 이름이나 기본 이름 |

- **SQLite(앱 변경 #125로 고침):** `ATTACH`한 데이터베이스의 테이블(`SELECT * FROM chr_rb_other.chr_rb_t2`)이 주 데이터베이스의 같은 이름 테이블에 묶여 편집이 주 파일에 썼다(편집으로 확인).
  xerial 드라이버는 데이터베이스 이름을 주지 않아(카탈로그·스키마 빈 값) 한정하지 않은 이름으로 모델의 루트에서 찾았다. 위 `bindAttributes` 규칙과 `main` 풀이로 고쳤다.
- **`SQLiteDataSource.getChild("main")`을 쓰는 다른 곳(실행으로 확인):** 자동 완성 `SELECT * FROM main.`은 주 데이터베이스의 테이블을 제안한다(전: `main`을 찾지 못함).
  AI 테이블 찾기(`AIUtils.findObjectByFQN`)의 `main.chr_rb_t`는 그 테이블. `getObjectByPath(null, null, "main")`은 이제 데이터 원본 자신(전: null). 이름으로 찾는 하이퍼링크·객체 찾기도
  같은 `getChild`를 써서 `main.t`가 `t`로 간다(코드로 확인). 같은 이름의 테이블 `main`이 있으면 그 테이블이 우선이다. Cloudflare D1(`CloudflareD1DataSource extends SQLiteDataSource`)은
  루트의 자식이 데이터베이스라 이 풀이를 하지 않는다(코드로 확인, 연결하지 않음).
- **SQLite의 알려진 한계(26.1.0):** `ATTACH`한 데이터베이스의 테이블과 `temp.`로 한정한 테이블은 편집할 수 없다(읽기 전용). 모델에 그 데이터베이스가 없기 때문이다.
  한정하지 않은 이름을 temp 테이블이 가리면(`chr_rb_tt`가 temp와 주 데이터베이스에 모두 있음) 그리드는 주 테이블의 모델 개체(열·키)에 묶이지만, SQLite 테이블의 UPDATE·DELETE는
  한정하지 않은 이름으로 만들어지고 SQLite 창은 연결 하나(`Main` 문맥)를 같이 쓰므로, 저장은 읽을 때와 같은 이름 풀이로 temp 테이블에 쓴다(확인: temp 값이 바뀌고 주 파일은 그대로).
  다른 테이블에 쓰는 경우는 읽은 뒤 저장 전에 같은 세션에서 temp 테이블을 지우거나 만들 때뿐이다(저장이 그때의 이름 풀이를 따름). 주 테이블의 키가 temp 테이블에서 고유하지 않으면
  (temp `chr_rb_tm`에 같은 `id` 두 행) 그리드는 읽기 전용이었다(no unique key).
- **바꾸지 않은 것(보고):** `getObjectByPath`의 앞쪽 대체("Not found - try to find in selected object")는 주어진 컨테이너 이름을 선택된 개체 안에서 같은 이름으로 찾는다. 다른 이름을 추측하지 않아 그대로 두었다.
  다만 MySQL·MariaDB에서 쿼리 글의 `db.table`(파서가 `db`를 스키마로 줌)은 기본 데이터베이스 안에서 `db`를 찾다가 null이 된다(전후 같음, 드라이버 메타데이터가 대신 묶음).
- 회귀 테스트는 실행하지 않았다. 넣는다면 `DBUtilsTest`에 이름 모양별 `getObjectByPath`(주어진 스키마에 없는 이름 → null, 이름 없음 → 기본 스키마, 시노님 → 시노님)와 `SQLQuery`의 WITH 단일 원본 테스트다.

#### 배치의 둘째 이후 결과 (2026-12-15, 앱 변경 408)

- **결함:** SQL Server에서 `SELECT * FROM a; SELECT * FROM b`를 한 배치로 실행하면 Result 2(b의 행)의 `id` 열이 `a.id`에, 행 식별자가 a의 기본 키에 묶여
  편집할 수 있었다. 나머지 열은 묶이지 않아 읽기 전용. Result 2의 `id`를 고쳐 저장하면 `UPDATE … chr_408_a SET id=… WHERE id=…`가 실행되어 a의 행이 바뀌었다
  (미리 보기와 다른 연결의 읽기로 확인).
- **원인:** `DBExecUtils.bindAttributes`는 결과 집합의 문장이 실행한 쿼리(`DBCExecutionSource.getSourceDescriptor()`)의 글에서 단일 원본 테이블과 선택 항목을 읽는다.
  쿼리 창은 배치를 쿼리 하나로 보내므로(`SQLScriptBatches`) 모든 결과 집합의 원본이 배치 쿼리 하나이고, `SQLQuery`는 JSQLParser로 첫 문장만 읽는다. SQL Server
  드라이버는 열의 테이블 이름을 주지 않으므로(위 표) 모든 결과의 열이 첫 문장의 테이블로 대체되고, 그 테이블에 같은 이름의 열이 있는 열(`id`)만 묶였다.
  첫 문장이 UPDATE면 단일 원본은 있어도 선택 항목이 없어 아무 열도 묶이지 않았다.
- **고침:** 쿼리 창의 결과 수신기(`ResultSetGridReceiver.forQueryResult`, `SqlEditorPanel.QueryHandler.createGridReceiver`)가 결과를 만든 문장(배치 다시 읽기와 같은
  `SQLQueryDataContainer.restrictToResultSet`, [sql-batch-reread.md](sql-batch-reread.md))을 `bindAttributes`의 새 인자 `resultQuery`로 넘긴다. 실행한 쿼리가
  여러 문장 배치면 그 문장의 글로 묶고, 문장을 정하지 못한 결과(배치 안 EXEC 뒤, SET·DECLARE 뒤 결과)는 묶지 않는다(2026-12-28 작업 1021, 전에는 드라이버가 알려 준 테이블로 묶음).
  정하지 못하면 묶이는 열이 없어 기존 이유 "읽기 전용: 테이블 열 없음"이다. 문장 하나인 쿼리(따로 실행한 `CALL`·`EXEC`, 블록)는 결과가
  여럿이어도 모든 결과를 전처럼 그 쿼리 글로 묶는다. 문장 하나인지는 `restrictToResultSet`과 같은 방법으로 정한다(`SQLBatchResultStatement.find`가 첫 결과의
  문장으로 쿼리 자신을 돌려주면 문장 하나): 스크립트 파서가 문장 하나로 꺼낸 쿼리(`representsOneStatement`, 문장 하나인 SQL Server 배치 포함)와, 선택해서
  Ctrl+Enter로 실행해 그 표시가 없지만 방언의 분리기로 문장 하나인 쿼리가 여기에 든다. 다시 읽기(필터, 정렬, 새로 고침)는 이미 그 문장만 실행하므로 그대로다.
  인자가 없는 `bindAttributes`(내보내기의 `DTUtils`, `DataExporterCSV`, `DataExporterXLSX`)는 전처럼 실행한 쿼리를 쓴다.
- **전후(SQL Server 2022, 수동 커밋, 영어·한국어 같음):**

| 실행 | 전 | 후 |
|---|---|---|
| `SELECT * FROM a; SELECT * FROM b` | Result 1 a, Result 2 **a(`id`만, a의 키)** | Result 1 a, Result 2 b(모든 열, b의 키) |
| `SELECT * FROM a; SELECT * FROM b; SELECT * FROM c` | Result 2·3 **a** | b, c |
| `SELECT * FROM b; SELECT * FROM a` | Result 2(a의 행) **b(`id`만)** | a |
| `SELECT * FROM a; SELECT * FROM a WHERE id > 1` | 둘 다 a | 같음 |
| `UPDATE a …; SELECT * FROM b` | 읽기 전용(테이블 열 없음) | b |
| `SELECT 1/0 …; SELECT * FROM b`(0으로 나누기) | Result 2 읽기 전용 | Result 2 b |
| `SET NOCOUNT ON; SELECT * FROM b`, `EXEC proc`(두 결과) | 읽기 전용 | 같음 |
| 없는 테이블·없는 열·변환 오류가 첫 문장 | (서버가 배치를 멈춤, 뒤 결과 없음) | 같음 |
| 단일 SELECT, 조인, 식, 키 없는 테이블, Explorer Select Top 1000 Rows | a / 여러 테이블 / a / 고유 키 없음 / b | 같음 |
| 세미콜론 없는 여러 문장(`a` 줄바꿈 `b`, `a`·`b`·`c` 세 줄, 한 줄 `a b`, `a` 줄바꿈 `b; c`, `UPDATE a …` 줄바꿈 `b`), F5와 선택 뒤 Ctrl+Enter | 모든 결과 읽기 전용(코드로 판단) | 같음: 모든 결과 읽기 전용(테이블 열 없음) |
| 선택 뒤 Ctrl+Enter: `a; b` / `EXEC proc` | — | a, b / 둘 다 읽기 전용 |

  다른 DB: PostgreSQL·MariaDB·Oracle은 문장마다 따로 실행하므로 단일·조인·식·키 없음·두 문장·Select Top이 전후 같다. MariaDB `CALL proc()`(두 결과)는
  F5로도 선택 뒤 Ctrl+Enter로도 문장 하나라 전후 둘 다 `CALL` 글로 묶여 읽기 전용이다. Oracle `DBMS_SQL.RETURN_RESULT` 두 결과는 전후 읽기 전용.
- **한계:** 결과 집합 순서를 문장 종류로 맞추므로(sql-batch-reread.md "한계") 결과 집합을 돌려주는 트리거나, 결과 집합 없이 실패하고 계속된 SELECT가 있으면 결과가
  다른 SELECT의 문장으로 묶일 수 있다. SQL Server에서 시험한 실패는 어긋나지 않았다.
  세미콜론 없이 이어 쓴 T-SQL 문장들은 방언의 분리기가 나누지 못해 "문장 하나"로 보이고, 둘째 이후 결과에도 그 글이 넘어간다. 그래도 다른 테이블에 묶이지
  않는 것은 `SQLQuery`의 파서(JSQLParser 5.3)가 첫 문장 뒤의 `SELECT`·`UPDATE`에서 글 전체를 읽지 못해 단일 원본도 선택 항목도 만들지 않기 때문이다
  (위 표의 다섯 경우, 결과 1도 읽기 전용). 파서가 이런 글의 첫 문장만 읽게 바뀌면 이 경우가 원래 결함으로 돌아가므로, 그때는 둘째 이후 결과에 글을 넘기는
  조건을 `bindAttributes`가 글에서 쓰는 것(단일 원본 `getEntityMetadata`, 선택 항목)이 없을 때로 좁혀야 한다.
- 회귀 테스트는 실행하지 않았다.

### 편집 동작

| 동작 | 방법 |
|---|---|
| 셀 편집 | 두 번 누르기, F2, 오른쪽 클릭 "Edit Cell". Enter로 끝내고 Esc로 취소 |
| NULL | Ctrl+0, 오른쪽 클릭 "Set NULL"(선택한 칸 모두) |
| 행 추가 | Alt+Insert, 오른쪽 클릭 "Insert Row"(선택한 행 아래, 행 머리글 `*`) |
| 행 삭제 | Delete, 오른쪽 클릭 "Delete Row"(선택한 행. 새 행은 바로 사라지고, 다른 행은 저장 전까지 취소선) |
| 저장 | Ctrl+S(포커스가 표나 셀 편집기에 있을 때), 표 위 Save, 오른쪽 클릭 "Save Changes" |
| 취소 | 표 위 Cancel, 오른쪽 클릭 "Cancel Changes"(바뀐 셀·새 행·지울 행을 모두 되돌림) |

- **셀 편집기:** 값 처리기의 편집 형식(`DBDDisplayFormat.EDIT`)으로 시작하고, 끝낼 때 SWT `StringInlineEditor`처럼 `DBDValueHandler.getValueFromObject(session, 열, 글자, false, true)`로 값을 만든다
  (세션은 결과 실행 문맥의 유틸리티 세션, SWT와 같음). 숫자 열에 숫자가 아닌 글자를 넣으면 편집기에 빨간 테두리를 두르고 상태 줄에 이유를 쓴 뒤 편집을 계속한다.
  이유는 그 편집기가 열려 있는 동안만 보인다. 맞는 값의 Enter, Esc, 포커스 이동(값이 틀리면 편집을 취소), 표가 바뀌어 편집기가 없어지는 것이 모두
  `JTable.removeEditor`를 지나므로 거기서 지운다. 이유가 그 전의 알림(저장 실패, 붙여넣기 결과 등)을 지우지 않아, 편집을 취소하면 그 알림이 다시 보인다.
  날짜·시각 열은 값 처리기가 읽지 못한 글자를 오류 없이 그대로 값으로 돌려주므로 빨간 테두리 없이 보류 변경이 되고, 저장할 때 DB가 거절한다
  ([swing-grid-editing.md](swing-grid-editing.md) "남긴 것").
  글자를 바꾸지 않고 끝내면 값을 바꾸지 않는다(NULL 칸의 빈 편집기가 빈 문자열이 되지 않게). 빈 문자열과 NULL은 값 처리기 규칙을 따른다(숫자 열의 빈 글자는 NULL, 문자열 열은 빈 문자열).
- **글자 입력으로 편집 시작 안 함:** `JTable`은 처리하지 않은 키(F5, Ctrl+N 등 메뉴 단축키 포함)가 오면 메뉴보다 먼저 셀 편집을 시작한다. 그래서 `JTable.autoStartsEdit`를 끄고
  두 번 누르기·F2로만 시작한다.
- **색:** 바뀐 칸(노랑), 새 행(초록), 지울 행(빨강 + 취소선). 다크 테마는 어두운 같은 계열 색이다.
- **상태 줄(표 위):** `Editable (Artist) · 2 pending changes` / `Saving…` / `Save failed: …`. 바뀐 수는 SWT처럼 새 행·지울 행은 하나, 다른 행은 바뀐 칸 수로 센다.
  글은 Save·Cancel 단추 뒤의 남은 폭을 쓰고 넘치면 "…"로 준다. 잘못된 값의 이유(입력한 글자가 들어 있음)와 읽기 전용 이유(DB 오류일 수 있음)는 전체 글이 도구 설명이다.
  흐름 배치(FlowLayout)는 긴 글을 줄 높이가 보여 주지 않는 둘째 줄로 넘기므로 이 줄에 쓰지 않는다.
- **Ctrl+S:** 편집할 수 있는 표에 포커스가 있으면 바뀐 것이 없어도 표가 받는다(File > Save의 SQL 파일 저장 대화상자가 뜨지 않게). 읽기 전용 표에서는 지금처럼 SQL 파일 저장이다.
- **복사·내보내기:** 지금 보이는 내용(저장하지 않은 변경 포함)을 쓴다.

### 저장 (`ResultSetEditPersister`)

1. EDT: 열린 셀 편집을 끝내고(값이 틀리면 멈춤) 바뀐 행을 모아(`collectChanges`) SWT `checkEntityIdentifiers`와 같은 규칙으로 검사한다(실패하면 Messages에 쓰고 멈춤).
2. 저장 Job(`DataUpdaterJob`, `DataSourceJob`)에서 `prepareStatements`(DELETE → INSERT → UPDATE 문장 정보)와 엔진의 `executeStatements`를 실행한다. EDT는 기다리지 않는다(저장 중에는 편집과 F5를 막음).
3. **트랜잭션:**
   - 자동 커밋 연결: 저장 동안 자동 커밋을 끄고(`DBCTransactionManager.setAutoCommit(false)`) 모든 문장을 한 트랜잭션으로 실행한 뒤 커밋한다. 하나라도 실패하면 모두 롤백하고 자동 커밋을 되돌린다.
     SWT는 자동 커밋 연결에서 문장마다 커밋되어 중간에 실패하면 앞 문장만 적용되지만, Swing은 "전부 저장되거나 하나도 저장되지 않음"으로 해서 실패하면 바뀐 내용을 모두 그대로 둘 수 있게 했다.
   - 수동 커밋 연결: SWT처럼 열린 트랜잭션 안에서 실행한다. 엔진이 저장 앞에 저장점을 잡고 실패하면 그 저장점까지만 롤백해 그 전의 작업은 남긴다
     (2026-12-06부터, 앱 변경 290. 그 전에는 저장점이 없어 열린 트랜잭션 전체를 롤백했다, [swing-grid-editing.md](swing-grid-editing.md) "실패한 저장의 롤백").
     저장점을 만들 수 없는 드라이버는 롤백하지 않고 실패 뒤 롤백 / 유지를 묻는다(2026-12-07부터, 앱 변경 293). 성공하면 커밋은 사용자 몫이라
     Messages에 "manual commit mode … until you COMMIT"을 쓴다(Swing에는 아직 커밋 단추가 없으므로 편집기에서 `COMMIT`을 실행한다).
   - 트랜잭션을 지원하지 않는 연결: 문장마다 바로 적용된다. 실패하면 이미 실행한 문장의 행은 저장된 것으로 반영하고 나머지는 남긴다(SWT와 같음).
4. **INSERT 값:** 원본 테이블 열만 넣는다(`shouldInsertAttribute`). 엔진의 INSERT 묶음이 NULL 값을 빼므로 새 행에서 정하지 않은 열은 DB 기본값·자동 증가 값을 받는다.
   생성된 키는 SWT `KeyDataReceiver`와 같은 규칙(키 이름 → 자동 생성 열)으로 받아 새 행에 넣는다. 더해서 새 행에 기본 행 식별자의 키 값이 없으면 열이 자동 생성으로
   표시되지 않았어도 생성된 키를 요청하고(SQLite의 `INTEGER` 기본 키는 rowid 별칭이지만 모델이 자동 생성 열로 표시하지 않는다), 드라이버가 붙인 이름(`last_insert_rowid()`)의
   키 값 하나는 그 행에 없는 키 열에 넣는다. 그래야 새 행을 키로 다시 읽고 이어서 고치거나 지울 수 있다(SWT는 이 경우 키가 `NULL`로 남는다).
   생성된 키가 ROWID(Oracle)이면 키 열에 넣지 않고 그 위치로 키 값을 읽는다(2026-12-06, [swing-grid-editing.md](swing-grid-editing.md) "새 행의 생성된 키와 행 위치").
5. **끝(EDT):** 성공하면 Messages에 `Saved changes to Artist: 1 inserted, 1 updated, 0 deleted.`와 저장 시간을 쓰고,
   지운 행은 빼고 나머지는 저장된 값을 새 기준으로 삼는다. 서버의 행을 바꾸지 못한 변경은 보류로 남긴다([swing-grid-editing.md](swing-grid-editing.md) "행을 바꾸지 못한 저장"). 실패하면 Messages에 오류(무엇이 롤백되었는지와 DB 오류 메시지)를 빨간색으로 쓰고 Messages 탭을 보이며, 바뀐 내용은 그대로 둔다.
6. **저장 뒤 새로 고침:** SWT 기본값처럼 추가·수정한 행만 키로 다시 읽는다. 원래 쿼리를 키 조건으로 거른 쿼리(`SQLQueryDataContainer.readData` + 방언의 `addFiltersToQuery`)라 열 구성이 같고,
   DB가 정한 값(자동 증가 키, 기본값, 트리거가 바꾼 값)이 보인다. **쿼리를 다시 실행하지 않은 이유:** 편집기 실행은 스크립트 전체(다른 DML 포함)를 다시 실행하게 되고,
   같은 실행의 다른 결과 표와 스크롤·선택 위치가 사라진다. 다시 읽기에 실패해도 저장은 끝났으므로 입력한 값을 그대로 두고 로그만 남긴다. 키를 모르는 새 행(키가 생성되지 않은 경우)은 다시 읽지 않는다.

### 닫기·다시 실행 확인

- **탭 닫기:** 결과 표에 저장하지 않은 변경이 있으면 E단계 확인과 같은 "Save / Don't Save / Cancel"을 먼저 묻는다(`Save changes to the results of SQLQuery1.sql?`).
  Save면 결과 변경을 진행 대화상자에서 기다리며 저장하고, 실패하면 탭을 닫지 않는다(오류는 Messages). 그다음 편집기 글자가 고쳐져 있으면 E단계처럼 다시 묻는다.
- **앱 끝내기:** E단계의 "Save changes to the following items?" 목록에 `Results of SQLQuery1.sql (2 unsaved changes)` 항목을 더한다. Save면 결과 변경을 먼저 저장하고 SQL 파일을 저장한다.
  하나라도 실패하거나 취소되면 끝내지 않는다.
- **저장 중:** 결과를 저장하는 중인 편집기는 닫거나 끝내지 않고 "Try again when the save is over"를 알린다.
- **다시 실행(F5):** 실행하면 결과 표를 새로 만들므로, 저장하지 않은 변경이 있으면 "Discard and Execute / Cancel"을 묻는다. 저장 중에는 실행하지 않는다.

### 확인 (2026-11-06)

- 빌드: `-Pproduct-chromite-swt,product-chromite-swing` BUILD SUCCESS. Swing 결과물 번들 수는 Windows x64 137개, macOS arm64 138개(F단계와 같음, 새 번들 없음)이고,
  이름에 `swt`, `jface`, `org.eclipse.ui`, `org.eclipse.e4.ui`가 들어간 번들은 둘 다 0개다.
- Windows에서 in-process JVM(`-vm …\bin\server\jvm.dll`)으로 F단계 작업 공간 사본(연결 두 개를 사본 폴더의 DB 파일로 바꿈)을 열어 키보드·마우스로 확인했다.
  편집은 사본 DB(`chinook-copy.db`, `Chinook Copy (SQLite)` 연결)에만 했고, 저장 결과는 Python 표준 `sqlite3`로 DB 파일을 읽기 전용으로 열어 따로 확인했다.
  - **(a) 고치기:** `select * from Artist` → 표 위 `Editable (Artist) · no pending changes` → 2행 Name을 두 번 눌러 `Accept - edited in Chromite G`로 바꾸고 Enter →
    노란 칸, `1 pending change` → 표에서 Ctrl+S → `no pending changes`(선택 위치 유지), Messages `Saved changes to Artist: 0 inserted, 1 updated, 0 deleted.` →
    DB 파일 `(2, 'Accept - edited in Chromite G')` → F5 다시 실행 → 새 값.
  - **(b) 행 추가:** `select * from Artist where ArtistId > 270` → 마지막 행에서 Alt+Insert → 행 머리글 `*`, 초록 행, ArtistId `NULL` → Name `Chromite G New Artist` → Ctrl+S →
    표의 ArtistId가 `276`(생성된 키를 받아 키로 다시 읽음), `1 inserted`, DB 파일 `(276, 'Chromite G New Artist')`.
    첫 시험에서는 저장은 되었지만 표의 ArtistId가 `NULL`로 남았다. SQLite 모델이 rowid 별칭 키(`INTEGER` 기본 키)를 자동 생성 열로 표시하지 않아 엔진이 생성된 키를 요청하지 않았기 때문이다.
    키 값이 없는 새 행은 생성된 키를 요청하고, 드라이버가 붙인 이름(`last_insert_rowid()`)의 키 값 하나는 그 행에 없는 키 열에 넣도록 고쳤다.
  - **(c) 행 삭제:** 276행에서 Delete → 빨간 취소선 행, `1 pending change` → Ctrl+S → 행이 사라짐, `0 inserted, 0 updated, 1 deleted.`, DB 파일에서 275까지만 남음.
    첫 시험에서 실행하지 않은 종류의 수가 `-1`(값이 없는 `DBCStatistics`)로 나오던 것을 고쳤다.
  - **(d) 읽기 전용:** `select ar.ArtistId, ar.Name, al.AlbumId, al.Title from Artist ar join Album al on al.ArtistId = ar.ArtistId` → `read-only: columns of several tables`,
    두 번 눌러도 편집기가 열리지 않음. `select Name, upper(Name) as upper_name from Artist`(키 열 없음) → `read-only: no unique key`.
  - **(e) 오류:** 2행 Name 변경(먼저 실행되는 UPDATE) + 4행 ArtistId `abc` + 6행 Ctrl+0(`NULL`) → `3 pending changes` → Ctrl+S → Messages에 빨간색으로
    "Can't save changes to Artist. The save transaction was rolled back; nothing was saved. Your changes are kept in the grid." + `[SQLITE_MISMATCH] Data type mismatch`,
    Messages 탭으로 전환 → 표에 변경 3개 그대로(`Save failed: 3 pending changes kept (see Messages)`) → DB 파일의 2행 Name은 (a)의 값 그대로(먼저 실행된 UPDATE도 롤백됨)
    → Cancel → 모든 칸이 원래 값, `no pending changes`. 3행 ArtistId를 `1`로 바꿔 저장 → `[SQLITE_CONSTRAINT_PRIMARYKEY] A PRIMARY KEY constraint failed (UNIQUE constraint failed: Artist.ArtistId)`, DB 파일 그대로.
  - 숫자 열에 `abc`가 들어간 이유: SQLite 모델의 값 처리기(`SQLiteValueHandler`)는 SQLite의 동적 자료형을 따라 글자를 그대로 값으로 받는다(SWT도 같음). 그래서 편집기의
    "틀린 값" 표시(빨간 테두리, 편집 계속)는 이번 DB로 확인하지 못했다. DB가 거부한 값은 위처럼 저장 오류로 처리된다.
  - **닫기:** 변경 1개가 있는 탭의 × → `Save changes to the results of SQLQuery1.sql?` / `Results of SQLQuery1.sql (1 unsaved change)` → Cancel이면 탭이 남음 →
    다시 × → Save → DB 파일 `(3, 'Saved on close G')` → 이어서 E단계의 SQL 글자 확인 → Don't Save → 탭이 닫힘.
  - **다시 실행·끝내기:** 새 편집기에서 변경 1개를 둔 채 F5 → "The results have 1 unsaved change. Executing the query replaces them. Discard the changes?"(Discard and Execute / Cancel) → Cancel.
    Alt+F4 → `Save changes to the following items?` 목록에 `SQLQuery2.sql`, `Results of SQLQuery2.sql (1 unsaved change)` → Cancel이면 앱이 남고, 다시 Alt+F4 → Don't Save면 끝나며 DB 파일의 4행은 그대로.
- 디버그 로그(`.metadata/dbeaver-debug.log`)에 ERROR/WARN/예외 없음, Eclipse 로그(`.metadata/.log`) 없음.
- 확인하지 못한 것: 값 처리기가 거부하는 글자(서버형 DB의 숫자·날짜 열), 수동 커밋 연결·트랜잭션 없는 연결의 저장, 0행 경고, 다크 테마의 변경 색,
  읽기 전용 이유 중 연결 상태·테이블 기능에 따른 것, macOS 실행.

### G단계에서 남긴 것

- 커밋·롤백 명령은 2026-11-07([transactions.md](transactions.md)), 저장하고 커밋은 2026-11-08, 자식 행과 함께 지우기(SWT 연쇄 삭제)는 2026-12-19에 했다
  ([swing-grid-editing.md](swing-grid-editing.md)).
  SWT의 저장 미리 보기(`resultset.confirm.beforeSave`, 연결 종류의 "데이터 변경 확인")는 2026-11-07에 옮겼다("저장 전 스크립트 미리 보기").
- 키 없는 테이블의 가상 키 정의, 배열 값 편집기, 글자 입력으로 편집 시작. LOB·JSON 편집, 날짜 선택기·불리언 목록, 여러 칸 붙여넣기, 행 복제, 실행 취소(Ctrl+Z)는
  2026-11-08에 했다([swing-grid-editing.md](swing-grid-editing.md)).
- 원본 테이블이 `FEATURE_DATA_REFRESH_AFTER_UPDATE`를 지원하면 SWT는 저장 뒤 결과 전체를 다시 읽는다(관계형 DB에는 해당 없음). Swing은 행 다시 읽기만 한다.
- 편집기별 별도 연결: 저장은 결과를 읽은 문맥에서 자동 커밋을 잠시 끄므로, 같은 문맥을 쓰는 다른 편집기가 그 사이에 실행한 문장도 저장 트랜잭션에 들어갈 수 있다(SWT도 같은 문맥을 쓰면 같은 문제).
  2026-11-07부터 쿼리 창마다 자기 세션을 쓰면(기본) 다른 창의 문장이 섞이지 않는다. 창들이 주 문맥을 함께 쓰는 설정에서는 그대로다([transactions.md](transactions.md)).

### 저장 전 스크립트 미리 보기 (2026-11-07)

전수 조사 항목 B-R19([swt-parity/B-editors.md](swt-parity/B-editors.md)). SWT `ResultSetViewer.applyChanges`는 설정 `resultset.confirm.beforeSave`가 켜졌거나
연결 유형의 "데이터 변경 확인"(`DBPConnectionType.isConfirmDataChange()`, 시스템 유형 기본값: Test·Production 켬, Development 끔)이 켜졌으면
`SavePreviewDialog`로 저장할 SQL을 보여 주고 Save를 눌러야 저장했다. Swing `ResultSetGrid.save`는 키 검사 뒤 바로 저장 Job을 돌려서,
Test·Production 연결에서도 확인 없이 저장됐다. 설정값과 연결 유형 값은 남아 있었지만 효과가 없었다(조용히 끊김).

**동작**

- 결과 표 저장(Ctrl+S, Save 단추, 메뉴 Save Changes, 창을 닫거나 끝낼 때의 Save)은 키 검사(`checkEntityIdentifiers`) 뒤 조건을 본다
  (`ResultSetGrid.isSavePreviewRequired`). 설정은 SWT처럼 연결의 설정 저장소에서 읽는다. 연결별 값이 없으면 전체 설정을 따른다.
- 조건이 맞으면 저장할 문장을 만들어 `ScriptPreviewDialog.confirmSave`로 보여 준다.
  - 머리글: 연결 이름, 추가·변경·삭제 행 수, "저장하시겠습니까?".
  - 글 상자: 읽기 전용 SQL. 맨 위에 SWT와 같은 뜻의 주석 한 줄("자동 생성한 스크립트, 이진·복합 값은 실제와 다를 수 있음")을 둔다.
  - 단추: Copy, Save, Cancel. 기본 단추는 SWT처럼 Cancel이다(Enter로 바로 저장되지 않게).
- Save: 기존 저장 흐름 그대로다(`createSaveJob`, 트랜잭션 처리와 `finishSave`의 수동 커밋 안내 포함).
- Cancel: 아무 문장도 실행하지 않는다. 바뀐 내용은 표에 남고 상태 줄에 "Save canceled: N pending changes kept"를 보인다.
  창 닫기·끝내기에서 Cancel이면 `save(true)`가 false를 돌려주므로 닫기도 취소된다.
- 문장을 만들지 못하면 저장하지 않고, 저장 실패와 같은 방식으로 Messages에 오류를 쓴다. 문장 만들기를 진행 대화상자에서 취소해도 저장하지 않는다.

**설계**

- 미리 보기 문장은 저장과 같은 엔진으로 만든다. `ResultSetEditPersister.createScriptJob`은 `DataUpdaterJob`의 스크립트 생성 모드(`generateScript = true`)로
  `prepareStatements` 뒤 엔진의 `executeStatements`를 돌린다. 이 모드에서 `DBSDataManipulator.ExecuteBatch`는 문장을 실행하지 않고
  `generatePersistActions`로 동작(`DBEPersistAction`)만 모은다. SWT `ResultSetViewer.generateChangesScript`와 같은 길이고,
  저장 설정(`ResultSetSaveSettings`)도 저장 Job과 같으므로 미리 보기와 실제 저장 문장이 같다. 스크립트 글은 `SQLUtils.generateScript`로 만든다.
- 미리 보기와 저장은 같은 persister 객체를 쓴다. 저장 Job의 `prepareStatements`가 이전 문장과 동작을 지우고 다시 만들기 때문에 미리 보기의 상태가 남지 않는다.
- 미리 보기는 DB에서 아무 문장도 실행하지 않는다(엔진이 세션은 열지만 실행·자동 커밋 전환·저장점은 스크립트 모드에서 건너뜀).
  그래서 트랜잭션 동작은 바뀌지 않았다. 문장 만들기는 백그라운드 Job이고 EDT는 진행 대화상자(`ProgressDialog.waitForJob`)로 기다린다.
- 대화상자는 `ScriptPreviewDialog`를 다시 썼다. 머리글과 실행 단추 이름을 호출자가 정하는 생성자를 더했다. 저장 확인에서는 "Open in Query Window"를 숨긴다.
  바뀐 내용이 표에 남아 있어 쓸모가 적고, 결과 표의 `Host`에는 쿼리 창을 여는 방법이 없다.
- Options > General > Query Results에 "Show the SQL script before saving grid changes"(`resultset.confirm.beforeSave`, 기본 끔)를 두었다.
  (2026-11-08 Options > Query Results 탭으로 옮겼고 연결별 값도 둘 수 있다, [swing-options.md](swing-options.md) "연결별 설정".)
  Maximum rows처럼 플랫폼 설정 저장소에 쓴다. 키 이름은 SWT와 같아서 SWT 시절에 켠 값도 그대로 읽힌다.

**upstream 대비 변경점**

- SWT 결과 도구 막대의 토글(`toggleConfirmSave`)은 옮기지 않았다. Swing 결과 표에는 그 도구 막대가 없고, 설정은 Options에서 바꾼다.
- SWT `SavePreviewDialog`의 연쇄 삭제(Delete cascade, Deep cascade) 두 선택 대신 미리 보기에 "자식 행도 삭제" 하나를 둔다(늘 모든 단계,
  [swing-grid-editing.md](swing-grid-editing.md) "자식 행과 함께 지우기").
- Swing에는 연결 유형 편집 화면이 없다. 연결 편집의 Connection type 콤보로 유형만 고를 수 있고,
  "데이터 변경 확인" 값은 시스템 유형 기본값이나 `data-sources.json`의 `connection-types.<id>.confirm-data-change`를 따른다.

**확인 (2026-11-07)**

`product-chromite-swing` 빌드, 복사한 작업 공간, PostgreSQL 테스트 DB의 3행짜리 테스트 테이블.
화면 조작은 실행 중인 앱 안에서 Swing API로 했다.

- **Test 유형 연결**(복사본에서 연결 유형만 `test`로 바꿈): 칸 하나를 고치고 저장 → "변경 내용 미리 보기"가 열림.
  `UPDATE public.p1c_save_preview SET "name"='alpha-edited' WHERE id=1;`, 단추 복사·저장·취소, 기본 단추 취소.
  취소 → 표에 `alpha-edited`가 남고 상태 줄 "저장 취소: 보류 중인 변경 내용 1개를 유지함", DB는 그대로 `alpha`.
  이어서 행 하나를 지우고 저장 → 미리 보기에 DELETE와 UPDATE → 저장 → 보류 0개, DB `1|alpha-edited`, `2|beta`.
- **Development 유형 연결, 설정 끔**: 고치고 저장 → 미리 보기 없이 바로 저장, DB에 반영.
- **Development 유형 연결, Options에서 설정 켬**: 미리 보기가 열리고, 취소하면 남고, 저장하면 반영됨. 설정을 다시 끔.
- **영어(`-nl en`)**: Options 항목, "Preview Changes" 머리글·주석·단추(Copy, Save, Cancel), 새 행의 `INSERT INTO public.p1c_save_preview (id,"name") VALUES (4,'delta-en');`,
  취소 뒤 "Save canceled: 1 pending changes kept", DB에 4행 없음.
- 앱 로그에 오류 없음.
- 확인하지 못한 것: 창을 닫거나 끝낼 때의 저장 경로(같은 `save` 메서드), 수동 커밋 연결, SQL Server·Oracle·MariaDB, 다크 테마, macOS.

## 디자인 적용 (2026-11-06)

[design-spec.md](design-spec.md)의 P0 전체와 P1 일부를 적용했다(배치·동작은 SSMS, 모양은 DataGrip New UI 다크·라이트). 항목별 측정값과 못 한 것은 그 문서의 "적용 현황"에 있다.

### 구성

| 파일 | 바뀐 것 |
|---|---|
| `ChromiteLightLaf.properties`, `ChromiteDarkLaf.properties` | 디자인 토큰 전체(색, 선택, 트리·표·탭·컨트롤 치수, arc, 분할선, 글꼴). `Chromite.*` 키는 Chromite 컴포넌트가 읽는 값 |
| `ChromiteDarkLaf` | 상위 클래스 `FlatDarculaLaf` → `FlatDarkLaf`(Darcula의 삼각 화살표와 밝은 트리·표 바탕을 피함) |
| `ChromiteTheme` | Look and Feel 설치 전에 Inter·JetBrains Mono 글꼴 등록 |
| `UiIcons`(새 파일) | 아이콘 팩 SVG(현재 팩·테마를 그릴 때 고름), 비활성 아이콘, 연결 상태 점, 아이콘 단추 |
| `UiIconStyle`(새 파일) | 아이콘 팩 2종과 저장(View > Theme > Icon Style) |
| `NodeIcons` | 모델 아이콘 → 아이콘 팩 대응, Object Explorer 노드 아이콘(객체 종류, 펼친 폴더, 드라이버 로고 + 상태 점) |
| `ObjectExplorerPanel` | 머리말 아래 아이콘 도구 막대, Filter·Collapse All, 보조 글자, 마우스 올림 표시 |
| `ToolWindow` | 머리말 40, 숨기기 아이콘 단추. 쓰이지 않게 된 머리말 도구 인자 삭제 |
| `MainFrame` | 아이콘 주 도구 막대, 문서 탭(40, 편집기 바탕, 아이콘), 결과 탭(32, 아이콘), 1px 분할선, 상태 표시줄 28, Icon Style 메뉴 |
| `SqlEditorPanel`, `SqlEditorLight.xml`, `SqlEditorDark.xml` | 도구 막대 아이콘(▶ Execute, ■), 탭 아이콘, DataGrip 구문 색, 편집기 글꼴 |
| `ResultSetGrid`, `QueryResultsView` | 그리드 글꼴·격자선·머리글 정렬·행 번호 열·NULL·편집 색, Messages 글꼴·오류 색 |
| `icons/ui/**`, `tools/branding/gen_ui_icons.py` | 아이콘 팩 SVG 188개(2팩 × 2테마 × 47)와 생성기, `icons/ui/LICENSE-tabler.txt` |

### 외부 라이브러리 (디자인 적용 추가)

| 라이브러리 | 버전 | 라이선스 | 출처 |
|---|---|---|---|
| Inter 글꼴 (`com.formdev:flatlaf-fonts-inter`) | 4.1 | 글꼴 SIL OFL 1.1, jar Apache 2.0 | Maven Central. SHA-1 `5b22a28695d69d6865bceb206db1debb729e26ac`(Central `.sha1`과 같음), SHA-256 `053f7274d6489900e53d4ad397323440428733a41b7fe2f642daf3feb7c730e8` 확인 |
| JetBrains Mono 글꼴 (`com.formdev:flatlaf-fonts-jetbrains-mono`) | 2.304 | 글꼴 SIL OFL 1.1, jar Apache 2.0 | Maven Central. SHA-1 `68c779e849aec16c69f69d4405fb1edea04e9b8f`(Central `.sha1`과 같음), SHA-256 `bc8e93479960b2a5e3b45fe724e16439a69f28cc43cac3a2b87b7f7f325fd3a5` 확인 |
| Tabler Icons(모양만 참고해 다시 그림) | 3.50.0 | MIT | 아이콘 파일은 Chromite 생성기 출력. 라이선스 전문을 `icons/ui/LICENSE-tabler.txt`로 함께 배포 |

- 글꼴 jar는 FlatLaf와 같은 방식이다: `pom.xml`의 `maven-dependency-plugin:copy`가 `lib/`에 복사하고 `Bundle-ClassPath`·`bin.includes`에 넣는다. 저장소에는 넣지 않는다. `NOTICE`에 적었다.

### 확인 (2026-11-06)

- 빌드: `mvn -B clean package -f product/aggregate/pom.xml -T1C '-Pproduct-chromite-swt,product-chromite-swing'` → `BUILD SUCCESS`.
  Swing 제품의 `plugins/`에 `swt`·`jface`·`org.eclipse.ui`·`e4.ui` 번들 0개. Swing 번들 jar에 `lib/flatlaf-fonts-inter.jar`(1,988,916 bytes), `lib/flatlaf-fonts-jetbrains-mono.jar`(537,127 bytes), SVG 188개, `icons/ui/LICENSE-tabler.txt`가 들어 있다.
- 실행(작업 공간 사본, Windows 11, 150%): 라이트·다크 × 아이콘 팩 A·B 네 조합에서 트리(Tables → Album → 컬럼·Unique 키·인덱스, 뷰 폴더), SQL 편집기와 결과 그리드, Properties를 캡처해 사양 값과 비교했다(측정값은 design-spec.md "적용 현황").
  테마와 아이콘 팩은 실행 중 메뉴로 바뀌고, 다시 시작해도 저장된 값(`DARK`, `COLOR`)으로 열렸다. 연결 대화상자, 자동완성 목록, Filter(마스크 걸기·풀기와 `data-sources.json` 저장), 한글 트리·편집기·그리드, 연결 상태 점(연결됨 초록, 없는 폴더의 SQLite 파일로 연결 실패 빨강)도 확인했다.
- 디버그 로그(`.metadata/dbeaver-debug.log`)에 ERROR/WARN/예외 없음, Eclipse 로그(`.metadata/.log`) 없음.
- 회귀 테스트는 실행하지 않았다(요청 없음). 영향받을 수 있는 기능: 결과 그리드 편집 색과 행 번호 클릭, 트리 키 조작(Enter, F2, Delete), 도구 창 숨기기, 테마 전환.

## Connect 대화상자 (SSMS식)

D단계의 2단계 마법사(드라이버 고르기 → 설정, `< Back`/`Next >`)를 SSMS "Connect to Server"처럼 한 화면으로 바꿨다. 모양은 DataGrip New UI 기준의
[design-spec.md](design-spec.md) "11. 대화상자 (연결)"을 따르고, 드라이버 정의로 칸을 만드는 범용 구조(D단계)는 그대로 쓴다.
D단계 절의 "새 연결: 드라이버 고르기", 탭 구성(Main / Driver Properties / Provider Properties), "인증 방식은 고를 수 없음"은 이 절로 바뀌었다.

### 구성

| 클래스 | 역할 |
|---|---|
| `ConnectionDialog` (변경) | 한 화면 대화상자. 제목 `Connect to Server`(편집은 `Edit Connection - 이름`). 단추: 왼쪽 Test Connection, 오른쪽 **Connect**(편집은 Save) / Cancel / `Options >>` |
| `DatabaseTypeCombo` (새로) | 첫 줄 "Database type" 콤보: 주요 DB, 최근 드라이버, "More database types…"(전체 드라이버 검색 창) |
| `DriverSelectionPanel` (변경) | 1단계 화면 → "More database types…" 창의 내용(검색, 범주, 전체 드라이버 목록) |
| `ConnectionSettingsPanel` (변경) | 주 양식 + 접었다 펴는 Options 탭(Connection Properties, Driver Properties, Provider Properties, Additional Connection Parameters) |
| `ConnectionAuthModels` (새로) | Authentication 콤보에 넣을 인증 방식과 방식별 칸(Login, Password) 판단 |
| `ConnectionHistory` (새로) | 드라이버별 최근 서버 이름 10개, 최근 드라이버 10개(이 번들의 설정 저장소) |

`ConnectionPropertiesTable`, `ConnectionCommands`, `SwingDriversService`는 바꾸지 않았다.

### 화면 배치

```
Database type    [SQL Server ▾]            ← 공급자 아이콘
Server name      [localhost        ▾]      ← {host}·{port}: 호스트[:포트], 서버 기록
Database         [master          ]        ← {database} (파일 DB는 File + Browse…, 폴더 DB는 Folder)
                                            (묶음 사이 20)
Authentication   [SQL Server Authentication ▾]   ← 고를 방식이 둘 이상일 때만
Login            [                ]
Password         [                ]
                 [x] Remember password

Connection name  [비우면 DB·서버 이름으로]
[Test Connection]  (빠진 값 안내)          [Connect] [Cancel] [Options >>]
── Options >> 를 누르면 아래에 탭이 펼쳐짐 ──
Connection Properties | Driver Properties | Provider Properties | Additional Connection Parameters
```

- 라벨 끝에 `:`를 붙이지 않는다(SSMS). 간격은 design-spec 토큰: 라벨–입력 6, 줄 사이 6, 묶음 사이 20, 대화상자 안쪽 여백 10/12.
- 색은 코드에 쓰지 않고 테마 키에서 읽는다: 오류 글자 `Chromite.status.error`(없으면 `Component.error.focusedBorderColor`), 보조 글자
  `Chromite.secondaryForeground`(없으면 `Label.disabledForeground`), 콤보 목록 구분선 `Chromite.dividerColor`(없으면 `Separator.foreground`).
  다른 작업의 테마 파일이 이 키를 넣으면 그대로 적용된다.
- 대화상자 높이는 내용에 맞춘다(`pack`). 인증 방식을 바꿔 칸이 숨거나 보이면, Options를 펼치거나 접으면 다시 맞춘다. 폭은 최소 640이고 사용자가 넓힌 폭은 유지한다.
- 포커스는 처음 열 때 첫 입력 칸(Server name, File 등)에 둔다. 드라이버를 바꾸면 포커스는 Database type 콤보에 남는다(글자로 고르는 중에 칸이 바뀌어도 입력이 엉뚱한 칸에 들어가지 않게).

### Database type 콤보 (`DatabaseTypeCombo`)

- 순서: 드라이버 파일이 제품에 들어 있는 데이터베이스(내장 드라이버 묶음마다 하나, 묶음 선언 순서: SQL Server, PostgreSQL, MariaDB, Oracle, SQLite, ShardSphere)
  → 최근에 연결을 만든 다른 드라이버 → "More database types…". 손으로 적은 목록은 두지 않는다(2026-11-17, 앱 변경 #148,
  규칙과 전후 목록은 [drivers.md](drivers.md) "새 연결의 기본 목록"). 내장하지 않은 MySQL·Altibase 등은 검색·전체 목록·최근 목록으로 고른다.
  새 연결은 첫 항목(SQL Server)으로 시작한다(SSMS의 기본 서버 종류와 같음).
- "More database types…"는 D단계의 드라이버 고르기 화면(`DriverSelectionPanel`: 검색, 범주, 전체 드라이버)을 작은 창으로 연다. 고른 드라이버는 콤보의 주요 DB 다음에 들어간다.
- 콤보에 포커스가 있을 때 글자를 치면 이름이 그 글자들로 시작하는 항목으로 간다(1초 안에 친 글자를 이어 붙임. 예: `sqli` → SQLite).
- 목록을 연 채 화살표로 움직이는 동안에는 드라이버를 바꾸지 않고, 목록이 닫힐 때 고른 것으로 바꾼다(화살표마다 설정 화면을 다시 만들지 않게).
- 편집에서는 그 연결이 옮겨 갈 수 있는 드라이버만 담는다(아래 "있는 연결의 드라이버 바꾸기").
- 결정: 모든 드라이버(100개 이상)를 편집 가능한 콤보에 넣고 글자로 거르는 방식은 쓰지 않았다. Swing의 편집 가능한 콤보는 편집 칸에 공급자 아이콘을 보일 수 없고,
  목록이 길어 찾기 어렵다. design-spec의 "고급 드라이버 목록은 콤보의 More…"와 같은 결정이다.

### 있는 연결의 드라이버 바꾸기

저장한 연결을 같은 데이터베이스의 다른 드라이버로 옮긴다(2026-12-15, 앱 변경 390, SWT 이식 P31, 결정 D6). 연결의 ID와 설정, 그 ID를 가리키는 것은 그대로다.

- 위치: Edit Connection 대화상자의 Database type 콤보. 새 연결은 전과 같다(콤보 전체 목록, More database types…).
- 목록(`DatabaseTypeCombo.getReplacementDrivers`): 연결 드라이버와 **공급자가 같은** 연결 가능한 드라이버(`DriverSelectionPanel.getConnectableDrivers`: 임시·스텁·
  라이선스·내부 드라이버 제외, 사용자가 만든 같은 공급자의 드라이버 포함), 이름순. More… 항목과 구분선은 없다. 고를 것이 지금 드라이버뿐이면(Oracle 등) 콤보는 꺼져 있다.
  - 실행해서 본 목록: PostgreSQL 연결은 11개(CockroachDB, CrateDB, EDB, Google Cloud SQL - PostgreSQL, Materialize, PostgreSQL, Redshift, RisingWave,
    TimescaleDB, Yellowbrick, YugabyteDB), SQL Server 연결은 3개(Azure SQL Server, Babelfish via TDS (beta), SQL Server), SQLite 연결은 2개(LibSQL, SQLite).
    범용(generic) 공급자의 연결은 같은 규칙으로 범용 드라이버 전체가 나온다.
  - 근거: SWT의 "Change Connection(s) Driver"(`MigrateConnectionWizard`)는 모든 공급자의 드라이버를 보였지만, 모델의 `setDriver`는 드라이버만 바꾸고
    연결 설정은 그대로 둔다. 다른 공급자로 가면 공급자 속성, 인증 방식, 네트워크 핸들러, 개체 모델의 종류가 달라 남은 설정이 맞지 않는다. 그래서 같은 공급자로 좁혔다.
    SWT 연결 화면의 "Driver type" 콤보는 드라이버 대체(`driverSubstitution` 확장)용인데 이 제품에는 대체 선언이 없어 SWT에서도 보이지 않았다.
- 바꾸는 방법(`ConnectionDialog.changeDriver`): 지금 폼 값을 편집용 사본(ID 같음)에 쓰고, 모델의 `DataSourceDescriptor.setDriver`로 사본의 드라이버만 바꾼 뒤
  폼을 새 드라이버로 다시 만든다(Edit Driver… 뒤와 같은 흐름). 원본은 Save에서만 바뀐다(`setDriver` 뒤 폼 값을 씀, `persistConfiguration`). Cancel은 아무것도 바꾸지 않는다.
- 설정: 모델이 모두 그대로 둔다. 새 드라이버가 모르는 값(드라이버 속성, 공급자 속성, 다른 인증 방식)도 지우지 않으므로 대화상자에 따로 알릴 것이 없다.
  - 그대로: ID, 이름, 폴더, 저장한 비밀번호(보안 저장소는 ID로 찾음), 네트워크 핸들러(SSH·프록시·SSL), 연결 종류, 읽기 전용, 필터, 연결 직후 SQL, 연결별 설정, 색, 설명.
    그 ID를 가리키는 쿼리 창과 저장한 작업·일정도 그대로 쓴다.
  - 주소 칸으로 만든 연결은 Save 때 새 드라이버의 URL 템플릿으로 URL을 다시 만든다. JDBC URL을 직접 적은 연결은 적은 URL을 그대로 둔다(새 드라이버에 맞게 고치는 것은 사용자 몫,
    Test Connection으로 확인).
  - 단일 연결 여부(`forceUseSingleConnection`)는 저장하지 않는 값이라 모델이 새 드라이버의 기본값으로 맞춘다.
  - 설정 파일(`data-sources.json`)에는 새 드라이버가 `provider`·`driver`로, 연결을 처음 읽을 때의 드라이버가 `original-provider`·`original-driver`로 남는다
    (모델의 저장 형식, SWT와 같음). 처음 드라이버로 되돌리면 `original-*`는 없어진다. 다시 시작한 뒤에도 새 드라이버로 읽는다.
- 연결되어 있을 때: 바꾸지 않는다. 연결되어 있거나 연결 중이면 콤보를 끄고 도구 설명에 이유("드라이버를 바꾸려면 'X' 연결을 끊으십시오.")를 보인다. 대화상자를 연 뒤에
  연결되면 Save가 같은 문구로 거절하고 대화상자는 고친 값과 함께 남는다. 열린 세션을 묻지 않고 닫거나 트랜잭션을 정리하지 않기 위해서다.
  끊기는 기존 Disconnect 명령이 열린 트랜잭션(Commit / Roll back / Cancel)과 쿼리 창을 물은 뒤 한다. 끊은 뒤 연결하면 새 드라이버로 연결한다.
- 드라이버 파일: 바꿀 때는 받지 않는다. 새 드라이버 파일이 없으면 처음 연결(또는 Test Connection) 때 기존 내려받기 질문이 묻는다.
- 잠긴 연결은 드라이버 바꾸기도 다른 설정처럼 잠금 비밀번호를 묻는다.

### JDBC URL로 새 연결

JDBC URL을 붙여 넣어 새 연결 양식을 채운다(2026-12-15, 앱 변경 399, SWT 감사 B-C20, SWT `NewConnectionFromUrlDialog`).

- 위치: 새 연결의 Connect 대화상자, Database type 줄의 "From URL…" / "URL에서" 단추(Edit Driver… 왼쪽). 편집 대화상자에는 없다.
- 창(`ConnectionUrlDialog`): URL 칸, 맞는 드라이버 목록(Database type 목록과 같은 아이콘·이름), OK / Cancel. 입력이 300 ms 멈추면 다시 찾는다(SWT와 같음).
- 찾기: 모델의 URL 형식만 쓴다(DB마다 URL을 읽는 코드를 두지 않음).
  - 드라이버의 예시 URL(`sampleURL`)을 `DatabaseURL.getUrlPattern`으로 읽은 형식이 URL 앞부분을 읽으면 맞다. 뒤의 매개변수(`;encrypt=true`, `?ssl=true` 등)는 버린다.
  - 아니면 모델의 범용 형식(`DatabaseURL.Generic`, `jdbc:<종류>://[사용자:비밀번호@]호스트[:포트][/DB]`)이 읽은 종류가 드라이버 ID에 들어 있거나(SWT와 같음)
    드라이버 예시 URL이 `jdbc:<종류>://`로 시작하면 맞다.
  - 고를 수 있는 드라이버는 Database type 콤보와 같다(`DriverSelectionPanel.getConnectableDrivers`).
  - 순서: 자기 형식으로 맞은 것, 제품에 들어 있는 드라이버, 추천 점수, 이름. 첫 줄을 미리 고르고 여럿이면 사용자가 고른다(두 번 누르기 또는 OK).
  - 맞는 드라이버가 없으면 목록 아래에 "No driver matches this URL." / "이 URL에 맞는 드라이버가 없습니다." 한 줄, OK는 꺼진다.
- OK: Database type을 그 드라이버로 바꾸고 새 작업 사본으로 양식을 다시 만든 뒤 URL에서 읽은 호스트, 포트, 서버, DB(또는 파일), 사용자, 비밀번호를 칸에 넣는다.
  연결 이름 등 나머지는 새 연결의 기본값이다. 저장은 평소처럼 Connect / Save에서만 한다.
- 비밀번호: URL에 있는 비밀번호(범용 형식의 `사용자:비밀번호@`)는 양식의 Password 칸에만 들어간다. 저장 여부는 양식의 Remember password가 정한다(끄면 저장하지 않음).
  URL 자체는 저장하지 않고, 로그·도구 설명·창 제목에 쓰지 않는다(맞지 않는 드라이버의 로그는 드라이버 예시 URL만 적음).
  `;password=…`, `?password=…` 같은 매개변수 속의 비밀번호는 버려진다(위 "뒤의 매개변수").
- 맞지 않는 형태: 드라이버 URL 형식에 없는 형태는 찾지 못한다. Oracle은 서비스 이름 형식(`jdbc:oracle:thin:@호스트:포트/서비스`)만 맞고 SID 형식(`@호스트:포트:SID`),
  `@//호스트` 형식, TNS 설명문은 맞지 않는다(SWT와 같음).

### 서버 이름과 기록

- 드라이버의 URL 템플릿에 `{host}`가 있으면 Host·Port 두 칸 대신 "Server name" 한 칸이다. `호스트`, `호스트:포트`, SSMS식 `호스트,포트`, `[IPv6]:포트`를 받는다.
  포트를 적지 않으면 드라이버의 기본 포트로 저장하고, 기본 포트와 같은 포트는 칸에 보이지 않는다. 포트 자리가 숫자가 아니면 Connect·Test를 끈다.
  템플릿의 `{port}`가 필수(`[...]` 밖)여도 포트를 묻는 것("포트를 입력하세요")은 드라이버에 기본 포트가 없을 때뿐이다(2026-11-14, 앱 변경 #113).
  전에는 저장은 기본 포트를 쓰면서 검사는 포트를 요구해 Altibase(20300)·ShardSphere(55321)에서 호스트만 적으면 Connect가 꺼져 있었다(`ConnectionSettingsPanel.validateAddress`).
  템플릿에 `{port}`가 없으면 칸 전체가 호스트다. `{server}`는 `{host}`와 함께 있으면 "Server instance", 혼자면 "Server name"이다.
- 기록(`ConnectionHistory`): Connect(새 연결)나 Save(편집)가 끝나면 그때의 서버 이름을 드라이버 전체 ID별 목록 맨 앞에 넣는다(최대 10개). 저장 위치는
  이 번들의 설정 저장소(작업 공간 `.metadata`, 키 `connectDialog.serverHistory.<공급자:드라이버>`, 줄바꿈으로 구분)로, 최근 파일 목록(`RecentFiles`)과 같다.
  연결 설정 파일이 아니라 UI 설정에 두므로 연결을 지워도 서버 이름은 남는다(SSMS와 같음). 최근 드라이버는 `connectDialog.recentDrivers`.
- Server name은 편집 가능한 콤보로 기록을 목록에 보인다. 새 연결은 그 드라이버의 마지막 서버 이름으로 시작한다(없으면 드라이버의 기본 호스트, 그것도 없으면 localhost. SSMS는 마지막 서버로 시작).
- JDBC URL로 연결하는 경우(Additional Connection Parameters)는 기록하지 않는다.

### 인증 방식 (`ConnectionAuthModels`)

근거: 인증 방식은 `com.seizia.chromite.dataSourceAuth` 확장(`DataSourceAuthModelDescriptor`)이고, 드라이버에 맞는 목록은 모델 계층의
`DBPDataSourceProviderRegistry.getApplicableAuthModels`가 준다(데스크톱에서는 서버 앱 전용 제외, `replace`로 대체된 방식 제외,
[DataSourceProviderRegistry.java:857-875](../../plugins/com.seizia.chromite.registry/src/com/seizia/chromite/registry/DataSourceProviderRegistry.java)).
SWT는 방식마다 SWT 설정 화면(`propertyConfigurator`의 `uiClass`, 예: `DatabaseNativeAuthModelConfigurator`, `PostgreAuthPgPassConfigurator`)을 쓰는데,
Swing 제품에는 그 번들이 없다. 그래서 범용 칸(Login, Password)만으로 끝나는 방식만 고를 수 있게 했다. 판단은 모델 코드만으로 한다.

- 구현이 `AuthModelDatabaseNative`다(사용자·비밀번호를 연결의 `userName`·`userPassword`에 두고 `isUserNameApplicable`·`isUserPasswordApplicable`로 칸이 필요한지 알림.
  SWT 범용 화면 `DatabaseNativeAuthModelConfigurator.createControl`도 이 두 값만 본다).
- 자격 증명 객체의 보이는 속성(`createCredentialsSource`, 숨김 제외)이 `userName`·`userPassword`뿐이다.
- 보일 칸이 하나 이상이거나 자격 증명이 필요 없는 방식(`isCredentialsPromptRequired() == false`)이다.
- 외부 인증 공급자가 필요 없다(`getRequiredAuthProviderId`).
- 연결이 지금 쓰는 방식(`detectConnectionAuthModel` + `getReplacedBy`, SWT `ConnectionPageWithAuth.loadSettings`와 같음)은 조건과 관계없이 넣는다. 다른 화면에서 고른 방식을 편집에서 지우지 않기 위해서다.
- 칸 이름은 SSMS식 Login·Password이고, 자격 증명이 속성 이름을 바꾸면 그 이름을 쓴다(LibSQL의 `Token`). 순서는 SWT `AuthModelSelector`와 같다(기본 방식 먼저, 그다음 이름순).
  고를 방식이 하나뿐이면 Authentication 줄을 숨긴다(SWT도 둘 이상일 때만 콤보를 보임).
- 저장: 고른 방식의 ID를 `setAuthModelId`로 쓰고, 그 방식이 쓰는 칸만 쓴다(`DatabaseNativeAuthModelConfigurator.saveSettings`와 같음: 비밀번호 칸이 없는 방식은 비밀번호를 지움).
  `AuthModelDatabaseNative`가 아닌 방식은 사용자·비밀번호를 건드리지 않는다. 인증 속성(`authProperties`)은 어느 방식에서도 건드리지 않는다.

드라이버별로 고를 수 있는 방식(코드의 `plugin.xml` 선언과 위 규칙에서 나온 것. SQL Server·PostgreSQL은 실행해서 확인):

| 드라이버 | Authentication 콤보 | 칸 | 빠진 방식과 이유 |
|---|---|---|---|
| SQL Server (`microsoft`) | SQL Server Authentication(기본), Active Directory - Integrated, Active Directory - MFA, Active Directory - MSI, Active Directory - Password, Custom, NTLM, Windows Authentication | 기본·AD Password·Custom·NTLM: Login+Password. MFA·MSI: Login만(MSI는 클라이언트 ID). Integrated·Windows: 칸 없음 | 없음 |
| SQL Server jTDS (`jtds`) | SQL Server Authentication, Custom, Windows Authentication | 위와 같음 | NTLM·AD 방식은 jTDS에서 쓰지 않도록 선언되어 있다(`if="object.getDriverParameter('jtds') == null"`) |
| PostgreSQL 계열 | Username/password(기본), PostgreSQL PgPass | PgPass: Login만(비밀번호는 pgpass 파일) | 없음 |
| Oracle | Username/password(`oracle_native`), OS Authentication | OS: 칸 없음 | 없음 |
| MySQL, MariaDB 등 대부분 | 줄 없음(Username/password 하나) | Login+Password | 셸 명령 비밀번호(`shell_command`)는 명령·작업 폴더 칸이 필요해 뺐다(설정 `connection.shellAuthModelEnabled`를 켜야 보이는 방식) |
| ClickHouse (`com_clickhouse`) | 줄 없음(Username/password 하나) | Login+Password | ClickHouse Cloud SSO, SSO/OpenID Connect: 브라우저 로그인·클라이언트 ID 설정이 필요하다(자격 증명 속성을 모두 숨김) |
| SQLite, DuckDB 등 익명 접속 | 인증 칸 없음 | — | — |
| LibSQL, MotherDuck | 줄 없음(토큰 방식 하나) | LibSQL: Token. MotherDuck: Password(토큰) | — |
| BigQuery, Snowflake, Spanner, Cloudflare D1, OceanBase | 줄 없음(그 드라이버 전용 방식 하나, 지금 방식이라 넣음) | 전용 방식의 Login·Password | 전용 방식의 다른 설정(키 파일, 역할 등)은 Provider Properties에 있는 것만 고칠 수 있다(D단계와 같음) |

### Options 탭

- **Connection Properties**: 연결 종류(`DataSourceProviderRegistry.getConnectionTypes`), 자동 커밋(Default / Auto-commit / Manual commit → `bootstrap.defaultAutoCommit` null/true/false),
  Default database·Default schema(`bootstrap.defaultCatalogName`·`defaultSchemaName`, 비우면 설정 안 함), Read-only connection(`setConnectionReadOnly`),
  Keep-alive(초, `keepAliveInterval`), Close idle connection after(초, `closeIdleConnection`·`closeIdleInterval`).
  값과 저장 규칙은 SWT `ConnectionPageGeneral.saveSettings`(종류, 읽기 전용)와 `ConnectionPageInitialization.saveSettings`(나머지)를 따른다.
  연결 종류를 바꾸면 그 종류의 유휴 연결 닫기 기본값으로 바꾸고, 유휴 시간은 켜져 있고 종류의 기본값과 다를 때만 저장한다.
  `DBPConnectionConfiguration`에 연결 시간 초과 값은 없다(드라이버 속성으로 정함).
- **Driver Properties**, **Provider Properties**: D단계의 표 그대로. Driver Properties는 그 탭이 보일 때 처음 읽는다(Options를 펼쳤을 때 그 탭이 선택되어 있으면 그때).
- **Additional Connection Parameters**: 연결 방식(Server name and database fields / JDBC URL)과 JDBC URL 칸. 칸으로 연결하면 드라이버 템플릿으로 만든 URL을 읽기 전용으로 보인다.
  다른 드라이버 매개변수는 Driver Properties의 Add…로 넣는다. URL만 받는 드라이버는 이 탭 대신 주 양식에 JDBC URL 줄이 있다.
- 탭은 한 줄로 두고 넘치면 스크롤한다(여러 줄로 감으면 고른 탭 줄이 아래로 옮겨져 탭 위치가 바뀌기 때문이다).

### Connect, Test, Save

- **Connect**(새 연결): D단계의 저장(`addDataSource`)을 한 뒤 대화상자를 닫고 `ConnectionCommands.connect`로 연결한다. Object Explorer는 `ADD` + `SELECT` 이벤트로 새 연결을
  고르고, 연결되면 연결 표시를 그린다. 연결에 실패하면 연결 서비스가 오류를 보이고 연결 설정은 남는다(SSMS는 실패하면 대화상자를 다시 보이지만, 여기서는 연결 Job이 대화상자를 닫은 뒤 돈다).
- **Save**(편집), **Test Connection**: D단계와 같다. Test는 폼의 비밀번호를 저장 여부와 관계없이 쓴다.
- **Help**: 열 사용자 도움말 문서가 아직 없어 두지 않았다(지시대로).
- 드라이버 파일이 없거나 오프라인 모드: D단계의 흐름 그대로다(Test·Connect·Driver Properties 읽기 때 `SwingDriversService`가 내려받기를 묻고, 오프라인이면 모델 오류).

### 저장하지 않은 비밀번호로 연결

- **문제:** Remember password를 끄고 Password 칸에 비밀번호를 입력하면, 폼이 그 비밀번호를 연결 설정에 쓰지 않는다(`ConnectionSettingsPanel.saveSettings`,
  저장하지 않기 위해서). 모델은 비밀번호를 저장하지 않은 연결이면 연결할 때마다 묻는다(`DataSourceDescriptor.connect0`, 오래된 비밀번호 제공자 분기).
  그래서 Connect가 방금 입력한 비밀번호를 빈 칸으로 다시 물었다. SWT는 비밀번호 저장을 끄면 Password 칸을 꺼서 이 충돌이 없었다.
- **흐름:** 새 연결의 Connect와, 편집 Save 뒤 사용자가 받아들인 다시 연결은 입력했지만 저장하지 않은 로그인(`ConnectionSettingsPanel.getUnsavedCredentials`:
  인증 방식에 Password가 있고, Remember password가 꺼져 있고, 비밀번호를 입력했을 때만)을 그 연결 한 번에 넘긴다
  (`ConnectionCommands.connect(연결, 로그인)`, `reconnect(연결, 로그인)` → `DataSourceDescriptor.setConnectCredentials`).
  모델의 연결은 물어야 할 자리에서 묻지 않고 그 로그인을 실행용 사본(`resolvedConnectionInfo`)에 쓴다(`DataSourceDescriptor.java:1209`). 프롬프트에 입력한 비밀번호가 가는 바로 그 자리다.
  같은 연결 경로를 쓰는 인증 방식이 모두 해당한다(Username/password, SQL Server Authentication 등 사용자·비밀번호 칸이 있는 방식).
- **넘긴 값의 수명:** 디스크립터의 transient 필드(`DataSourceDescriptor.connectCredentials`)에만 있다. 연결 설정(`DBPConnectionConfiguration`)과
  그 실행 시 속성(사본끼리 공유됨)에는 넣지 않는다. 복사 생성자·`copyFrom`이 옮기지 않고, `equalSettings`가 비교하지 않고, 읽는 메서드가 없어
  저장(`DataSourceSerializerModern`, 보안 저장소·비밀 정보 저장, 연결 내보내기)과 Agent 도구가 닿지 않는다. 그 연결이 끝나면 결과와 관계없이 버린다
  (`DataSourceDescriptor.connect`의 `finally`(`DataSourceDescriptor.java:1132`)와, 이미 연결 중이거나 연결된 경우의 이른 반환). 연결이 돌지 않은 경우(이미 연결 중인 Job이 있음)는
  연결 서비스가 결과를 알릴 때 `ConnectionCommands`가 지운다. 편집 뒤 다시 연결에서 사용자가 열린 트랜잭션 질문을 취소하면 로그인은 다시 연결 작업의
  클로저에만 있다가 함께 사라진다.
- **비밀번호의 수명:** 실행용 사본에 들어간 비밀번호는 오늘 프롬프트로 입력한 비밀번호와 같다. 그 연결이 끊길 때(`DataSourceDescriptor.disconnect`의
  `finally`에서 `resolvedConnectionInfo = null`, `DataSourceDescriptor.java:1651`) 버려지고, 연결이 실패하면 다음 연결 시도가 새 사본을 만들 때 버려진다(`connect0`의 사본 만들기, `DataSourceDescriptor.java:1176`).
  그동안 같은 연결의 두 번째 세션(쿼리 창마다 별도 연결)과 다시 연결(무효화)이 그 사본으로 연결하므로 묻지 않는다. 디스크, 로그, 보안 저장소에는 쓰지 않는다.
- **그대로인 것:** 연결을 끊은 뒤 다시 연결하거나 Object Explorer에서 나중에 연결하면 묻는다(비밀번호를 저장하지 않았으므로). Remember password를 켜면 전과 같다.
  Password 칸을 비워 두면 Connect가 묻는다. 비밀번호가 틀리면 전과 같은 연결 오류가 나고, 넘긴 값은 이미 버려져 다음 시도는 묻는다. Test Connection은 원래처럼
  폼의 비밀번호를 쓰는 임시 연결이다. 편집 Save만으로는 연결하지 않으므로 그 뒤의 Connect는 묻는다.
- **다루지 않음:** SSH 터널과 프록시의 비밀번호(각자의 비밀번호 저장을 끈 경우)는 이 흐름에 넣지 않았다. SSH는 폼이 저장하지 않은 비밀번호를 버리고
  (`SSHUtils.saveHostConfiguration`) 연결이 터널마다 묻는다(`DataSourceDescriptor.initTunnelHandler`).

### 확인 (2026-11-06)

- 빌드: `-Pproduct-chromite-swt,product-chromite-swing` BUILD SUCCESS. Swing 결과물 `bundles.info`의 번들 수는 Windows x64 137개, macOS arm64 138개이고,
  `swt`·`jface`·`org.eclipse.ui`·`org.eclipse.e4.ui` 번들은 둘 다 0개다.
- Windows에서 in-process JVM(`-vm …\bin\server\jvm.dll`)으로 G단계 작업 공간 사본(SQLite 연결 2개, 연결 파일 경로를 사본으로 바꿈)을 열어 키보드·마우스로 확인했다:
  - **새 연결 기본 화면:** New Connection → `Connect to Server`, Database type SQL Server, Server name `localhost`, Database `master`,
    Authentication `SQL Server Authentication`, Login, Password, Remember password, Connection name. Authentication 목록은 SQL Server Authentication,
    Active Directory - Integrated / MFA / MSI / Password, Custom, NTLM, Windows Authentication 8개이고, Windows Authentication을 고르면 Login·Password 줄이 사라지고 대화상자 높이가 줄었다.
  - **SQLite:** Database type에서 `sqli`를 쳐서 SQLite → File + Browse만 남음(인증 칸 없음), 비어 있으면 "Enter the file." → 경로 붙여 넣기 → Connect →
    대화상자가 닫히고 Object Explorer에 `new-test.db`가 생겨 선택되고 연결 표시가 붙음 → New Query에서 `select count(*) from Album` → `347`.
  - **PostgreSQL + Options:** Server name `pg-test.local:5433` → Options >> → Connection Properties(연결 종류 Development, 자동 커밋, 기본 DB·스키마, 읽기 전용, keep-alive 0, 유휴 연결 닫기 14400),
    Additional Connection Parameters의 URL `jdbc:postgresql://pg-test.local:5433/postgres`, Driver Properties에 pgjdbc 속성(adaptiveFetch 등).
    Authentication 목록은 Username/password, PostgreSQL PgPass. Connect → 연결 서비스가 "Unknown host pg-test.local" 오류를 보이고 연결 설정은 남음
    (`host` pg-test.local, `port` 5433, `auth-model` native).
  - **서버 기록:** 다시 New Connection → PostgreSQL → Server name이 `pg-test.local:5433`으로 시작하고 목록에 그 서버가 보임.
  - **편집:** `new-test.db`에서 Enter → `Edit Connection - new-test.db`(Database type 꺼짐, 단추 Save) → 이름 `Chinook New Test`, Options의 Read-only connection 켬 → Save →
    트리 이름이 바로 바뀌고 정렬 위치가 바뀜, 설정 파일에 `"name": "Chinook New Test"`, `"read-only": true`.
  - **More database types…:** 콤보 끝 항목 → 드라이버 검색 창 → `duck` → Enter → DuckDB가 콤보에 들어가고 File 칸으로 바뀜.
- 디버그 로그에 이 기능의 오류·예외는 없다(있는 오류는 입력 도구가 잘못 친 SQL 한 건의 구문 오류).
- 확인하지 못한 것: 실제 SQL Server·PostgreSQL 서버 연결(서버 없음), Windows·AD 인증의 실제 연결, 드라이버 파일 내려받기와 오프라인 모드(D단계 흐름을 바꾸지 않음), macOS 실행,
  다크 테마 화면, 다른 작업이 넣을 `Chromite.*` 색 키가 있을 때의 모양.

### 남긴 것

- SSMS의 History(즐겨찾기, 최근 연결 목록 창), 연결 색(Color), Encrypt·Trust Server Certificate를 주 양식에 꺼내 두기(지금은 SQL Server의 Provider Properties·Driver Properties에 있음).
- 브라우저 로그인 인증 방식(ClickHouse SSO·OIDC, Azure 등 외부 공급자), 셸 명령 비밀번호, 인증 방식별 추가 칸(`AuthModelSelector`의 SWT 설정 화면 몫).
- 연결 실패 시 대화상자 다시 열기(SSMS), 비밀번호 보기 단추, 연결 폴더·설명, 격리 수준·초기화 SQL.

## Islands 적용 (2026-11-06)

사용자 의견("아직 딱딱하고 DBeaver 같다, DataGrip은 둥글다")에 따라 모양 기준을 DataGrip 2025.3부터의 기본 테마 **Islands**로 바꿨다.
값과 근거는 [design-spec.md](design-spec.md) "적용 현황 — Islands 적용"에 있다.

| 파일 | 바뀐 것 |
|---|---|
| `IslandPanel`(새 파일) | 둥근 카드: 자식을 그린 뒤 모서리 바깥을 캔버스 색으로 앤티에일리어싱해 덮음, 카드가 그리기 시작점 |
| `ToolWindow` | 도구 창(머리말 + 내용)을 카드로 감쌈 |
| `MainFrame` | 문서 탭 카드, 캔버스 바탕(내용 패널·분할 창·상태 표시줄, 좌우 6 틈), 분할선 = 6px 틈(선 없음), 주 도구 막대 투명, 문서 탭 `IslandTabbedPaneUI`(알약 선택, 밑줄 없음) |
| `ChromiteLightLaf.properties`, `ChromiteDarkLaf.properties` | Islands 팔레트(캔버스, 카드, 선택, 글자, 테두리, 강조색 `#3871E1`)와 `Chromite.island.*` 토큰, 제목 표시줄 캔버스색 |
| `SqlEditorDark.xml` | 편집기 바탕·거터 `#191A1C`, 현재 줄 `#212326` |

- 확인: `-Pproduct-chromite-swt,product-chromite-swing` BUILD SUCCESS, 작업 공간 사본으로 실행해 라이트·다크 × 아이콘 팩 A 캡처,
  실행 중 테마 전환. 회귀 테스트는 실행하지 않았다(요청 없음).
  영향받을 수 있는 기능: 도구 창 숨기기·크기 저장(카드 단위로 바뀜), 분할선 끌기(6px 틈), 테마 전환.

## P1 디자인 적용 (2026-11-06)

[design-spec.md](design-spec.md)의 P1 항목 중 아래를 적용했다(Islands 적용 위에). 측정값은 그 문서의 "적용 현황 — P1 결과"에 있다.

| 파일 | 바뀐 것 |
|---|---|
| `ResultSetGrid` | 열 너비 여백을 Look and Feel 렌더러·셀 테두리에서 계산, 행 번호를 눌러도 가로로 스크롤하지 않음 |
| `ChromiteLightLaf.properties`, `ChromiteDarkLaf.properties` | 제목 표시줄 40(`TitlePane.buttonSize` 46,40, 제목 글자 `text.secondary`), 메뉴 항목 24(`@menuItemMargin`), 스크롤바, Properties 분류 띠 색 |
| `EditMenu`(새 파일) | Edit 메뉴: Undo, Redo, Cut, Copy, Paste, Select All, Find…, Replace…, Find Next, Find Previous |
| `FindReplaceDialog`(새 파일) | 찾기·바꾸기 대화상자(RSyntaxTextArea `SearchEngine`) |
| `OptionsDialog`(새 파일) | Tools > Options: 테마, 아이콘 스타일, 입력 중 자동완성, 자동완성 지연, 최대 행 수 |
| `MainFrame` | 메뉴 순서 File, Edit, View, Query, Tools, Window, Help, Window 메뉴(Reset Window Layout, 열린 문서 탭), 탭 닫기 단추·가운데 단추, 쿼리 상태 줄 자리 |
| `ToolWindow` | 기본 크기로 되돌리기(`reset`) |
| `SqlEditorPanel`, `DdlViewerPanel` | 편집기 찾기 키, 상태 줄 `QueryStatusLine`, 탭 도구 설명(전체 경로, 연결·서버) |
| `QueryStatusLine`(새 파일) | SSMS 쿼리 상태 줄: 상태 아이콘, 문구, 서버, 사용자, DB/스키마, 시간, 행 수 |
| `ObjectExplorerPanel` | 트리에 초점이 있을 때 F5 = 새로 고침 |
| `PropertiesPanel` | SSMS 속성 그리드(분류별·이름순, 분류 접기, 설명 칸) |
| `SqlCompletionPopup` | 행 24, 오른쪽 형식 글자, 둥근 선택, 지연 설정 접근자 |
| `ChromiteScrollBarUI`(새 파일), `ChromiteLightLaf`, `ChromiteDarkLaf` | 스크롤바: 보이지 않는 트랙, 막대 7(마우스 올리면 9) |
| `icons/ui/**/categorized.svg`, `sort-alpha.svg`, `tools/branding/gen_ui_icons.py` | Properties 도구 막대 아이콘 2개 × 2팩 × 2테마(생성기에 추가, 기존 SVG는 바이트 단위로 같음) |

### 결과 그리드 머리글이 잘려 보이던 것 (근본 원인)

- 보고: 첫 데이터 열 머리글이 `AlbumId` 대신 `ıld`처럼 보였다.
- 원인: 열 너비 계산이 아니라 **가로 스크롤**이다. 같은 결과를 스크롤하지 않은 캡처에서는 `AlbumId` 열이 102px로 머리글이 다 보이고,
  잘린 캡처는 가로 스크롤 막대가 오른쪽으로 옮겨져 있고(막대 시작 525 → 580px) 행 번호 열(행 머리글, 스크롤하지 않음) 옆의 첫 열이 그만큼 가려져 있다.
  캡처 직전 단계가 Title 칸에서 Shift+→로 선택을 Artist 열까지 넓혔고, `JTable.changeSelection`이 선택한 칸 전체가 보이도록 표를 오른쪽으로 스크롤했다.
  키보드로 칸을 고를 때의 이 스크롤은 표의 정상 동작이라 바꾸지 않았다.
- 같은 원인으로 실제로 잘못된 경우: 행 번호를 누르면 `changeSelection`을 첫 열과 마지막 열에 두 번 불러, 표가 **마지막 열까지 가로로 스크롤**해 앞쪽 열이 가려졌다.
  행 번호 클릭은 자동 스크롤을 잠시 끄고 행을 고르도록 고쳤다(누른 행은 이미 보임).
- 함께 고친 것: 열 너비의 여백이 고정값 18(셀 여백 8 + 8 + 격자선 1을 가정)이었다. Look and Feel이 여백을 배율로 키우는 환경(FlatLaf 사용자 배율 > 1)이나 테마가
  `TableHeader.cellMargins`를 바꾸면 머리글이 잘린다. 머리글 너비는 머리글 렌더러의 선호 너비, 셀은 셀 테두리(`Table.cellNoFocusBorder`)의 여백으로 계산한다(모든 열).

### 제목 표시줄과 메뉴

- 제목 표시줄 40(창 단추 46×40, `TitlePane.buttonSize`), 제목 글자 `text.secondary`. 메뉴 항목 높이 24(`@menuItemMargin` 3,8,4,8). 팝업 모서리 8, 선택 arc 8·좌우 4는 디자인 적용 때 그대로.
- 주 메뉴는 SSMS 순서 File, Edit, View, Query, Tools, Window, Help.
- **Edit**(`EditMenu`): Undo부터 Select All까지는 키보드 초점 컴포넌트에 적용한다(Swing 메뉴는 초점을 가져가지 않음). 편집기(RSyntaxTextArea)는 실행 취소 기록,
  입력 칸은 `JTextComponent`, 표·트리의 복사는 그 컴포넌트의 전송 처리기다. 단축키는 메뉴 단축키라 초점 컴포넌트가 같은 키를 직접 처리하면 그쪽이 먼저다.
  켜고 끄기는 초점이 바뀔 때(컴포넌트 종류) 정하고, 메뉴를 열 때 선택·실행 취소 기록까지 보고 다시 정한다.
- **Find/Replace**(`FindReplaceDialog`): Ctrl+F, Ctrl+H(SSMS; macOS ⌘F, ⌥⌘F, [shortcuts.md](shortcuts.md)), F3·Shift+F3. 편집기가 이 키를 직접 받아(텍스트 영역의 Ctrl+H 뒤로 지우기보다 우선) 활성 문서 탭의 편집기를 대상으로 연다.
  RSyntaxTextArea `SearchEngine`(대소문자, 단어 단위, 정규식, 끝에서 처음으로 이어 찾기)을 쓰고, 맞는 곳을 모두 세고 표시한다([swing-sql-editor-plus.md](swing-sql-editor-plus.md) "많은 곳 찾기"). 대화상자는 모달이 아니고 닫으면 표시를 지운다. DDL 탭에서는 바꾸기를 끈다.
  RSTA의 찾기 대화상자(RSTAUI)는 별도 라이브러리라 넣지 않았다.
- **Tools > Options**(`OptionsDialog`): 이미 있는 설정만 한곳에 모았다. 테마·아이콘 스타일(`ui.theme`, `ui.iconStyle`), 입력 중 자동완성·지연(`sqlEditor.completion.*`),
  최대 행 수(`resultset.maxrows`, 실행 엔진이 연결 설정 저장소 → 플랫폼 설정 저장소 순으로 읽는 값, 0 = 제한 없음). OK를 누를 때 바뀐 값만 적용·저장한다.
  같은 설정을 보이는 메뉴 항목(View > Theme, Icon Style, Query > Auto-Complete While Typing)은 메뉴를 열 때 현재 값으로 맞춘다.
  자동완성 설정의 기본값은 처음 읽을 때 선언한다(편집기를 열기 전에 Options를 열어도 기본값이 보이게).
- **Window**: Reset Window Layout(도구 창을 모두 보이고 기본 크기로), 열린 문서 탭 목록(활성 탭에 표시, 고르면 그 탭으로). 2026-11-23부터 탭 뒤 구분선 다음에
  별도 창의 쿼리 창도 이어 번호 매겨 보이고(고르면 그 창이 앞으로), 표시는 활성 문서에 있다("쿼리 창을 별도 창으로"의 "열린 창 목록", 앱 변경 #176).

### 문서 탭

- 닫기 단추(×)는 선택한 탭과 마우스를 올린 탭에만 그린다(`IslandTabbedPaneUI.paintTabCloseButton`). 단추 자리는 모든 탭에 남겨 두어 마우스를 움직여도 탭 폭이 바뀌지 않는다.
- 가운데 단추로 누르면 닫는다(닫을 수 있는 탭만, 저장 확인은 닫기 단추와 같음).
- 도구 설명: 전체 파일 경로(저장 안 한 쿼리는 `SQLQueryN.sql (not saved)`)와 연결 이름·위치(URL 또는 파일)·DB 제품 버전.
- 오른쪽 클릭 메뉴, 탭 고정, 탭 위치, 여러 행(2026-11-12), 끌어서 순서 바꾸기(2026-11-22): 아래 "문서 탭 메뉴". 고정 탭은 닫기 단추와 가운데 단추 닫기가 없다.

### 문서 탭 메뉴 (2026-11-12, 앱 변경 #42)

사용자 요청(기업 환경 2026-11-09): 쿼리 편집창 위 탭의 오른쪽 클릭 메뉴가 없다. 다른 도구의 탭 메뉴 항목 가운데 적용할 수 있는 것을 넣는다.
`DocumentTabMenu`(새 파일)가 메인 창 문서 탭(쿼리 창, DDL 탭, 도구 문서, 테이블 디자이너)에 붙는다. 문구는 `internal.DocumentTabMessages`(영어 + `_ko`).

| 항목 (한국어) | 동작 | 켜지는 때 |
|---|---|---|
| Save (저장) | Ctrl+S와 같은 `MainFrame#saveEditor`(파일이 없으면 저장 대화상자, Query Library 창은 라이브러리에 저장). 메뉴에 Ctrl+S를 보임 | 쿼리 창 |
| Rename... (이름 바꾸기) | 파일이 있으면 Scripts 창의 이름 바꾸기처럼 같은 폴더에서 파일 이름을 바꿈(확장자 유지, 같은 이름이 있으면 " (2)"), 창이 새 파일을 따라가고 스크립트 연결·최근 파일·Scripts 창도 따라감. 저장 전 창(`SQLQueryN.sql`, Modify 창)은 이름만(탭 제목, 저장할 때 제안하는 파일 이름). Query Library 창은 트리의 Rename과 같은 `QueryLibrary#renameQuery`, 고친 창은 이름을 머리말의 이름 칸에 넣고 저장할 때 적용(파일을 밑에서 바꾸면 Reload 제안이 고친 글을 버리게 하므로) | 쿼리 창 |
| Close (닫기) | 탭마다 기존 닫기 경로(`closeDocumentTab`: 결과 표 변경, 저장하지 않은 변경, 열린 트랜잭션 질문 = 트랜잭션 안전 규칙, 테이블 디자이너·도구 문서의 확인) | 늘 (고정 탭도) |
| Close All Tabs (모든 탭 닫기) / Close Other Tabs (다른 탭 닫기) | 고정 탭을 빼고 왼쪽부터 탭마다 위 닫기 경로, 하나라도 취소하면 거기서 멈춤 | 닫을 탭이 있을 때 |
| Reopen Closed Tab (닫은 탭 다시 열기) | 최근 닫은 쿼리 창을 글·연결·파일·기본 DB/스키마·커서·고정과 함께 다시 엶. 자동 저장 기록([swing-query-window-recovery.md](swing-query-window-recovery.md) "탭 고정과 닫은 탭")과 같은 기록·복원, 최근 10개, 연결·실행하지 않음. 그 파일이 이미 열려 있으면 그 탭을 보임. 탭이 하나도 없으면 메뉴를 열 수 없어 Window 메뉴에도 둠 | 기록이 있을 때 |
| Copy Full Path (전체 경로 복사) / Open Containing Folder (상위 폴더 열기) | 파일의 절대 경로를 클립보드에 / 파일이 있는 폴더를 OS 파일 탐색기로(Query Library의 Open Folder와 같은 `Desktop.open`) | 파일이 있는 쿼리 창 |
| Pin Tab / Unpin Tab (탭 고정 / 탭 고정 해제) | 고정 탭은 왼쪽에 고정한 순서대로 모이고 아이콘 뒤에 핀(`pin`), 닫기 단추·가운데 단추 닫기 없음. 해제하면 고정 탭 바로 뒤로. 쿼리 창의 고정은 다시 시작 후 복원과 함께 저장 | 늘 |
| Tab Position ▸ Top / Left / Right (탭 위치 ▸ 위쪽 / 왼쪽 / 오른쪽) | `JTabbedPane.setTabPlacement`, 설정 `documentTabs.placement`(`top`·`left`·`right`) | 늘 |
| Show Tabs in Multiple Rows (여러 행에 탭 표시) | 켜면 줄바꿈 배치(`WRAP_TAB_LAYOUT`), 끄면 지금처럼 한 행 스크롤. 설정 `documentTabs.multipleRows` | 늘 |

- 탭 줄의 빈 곳을 누르면 Reopen Closed Tab과 배치 항목(탭 위치, 여러 행)만 보인다. 한국어 메뉴 이름에는 끝 말줄임표가 없다(앱 변경 #9).
- **여러 행**: 고른 탭의 행을 내용 쪽으로 옮기지 않는다(FlatLaf 스타일 `rotateTabRuns: false`). Swing 기본은 고른 탭의 행을 내용 바로 위로 돌려 놓아 누를 때마다
  행 순서가 바뀐다.
- **마우스 휠**: 한 행 배치에서는 FlatLaf의 휠 스크롤(`FlatWheelTabScroller`)이 탭 줄을 넘긴다(기존 동작). 여러 행 배치에서는 모든 탭이 보이므로 휠로 넘길 행이 없고,
  휠로 행을 바꾸는 동작은 Swing 탭에 없어 넣지 않았다.
- **새 창으로 이동**(2026-11-22, 앱 변경 #173): 쿼리 창 탭의 항목(배치 항목 묶음의 맨 앞)과 탭 줄 밖으로 끌어 놓기로 쿼리 창을 별도 창으로 옮긴다.
  아래 "쿼리 창을 별도 창으로". 쿼리 창이 아닌 탭에서는 항목이 숨는다. (2026-11-12의 "부동은 넣지 않음"은 이 변경으로 지웠다.)
- **단축키**: Reopen Closed Tab은 Ctrl+Shift+T(macOS ⇧⌘T, 앱 변경 #66). 키는 Window 메뉴 항목이 걸어서 탭 메뉴를 열지 않아도 된다. 전에 이 키를 쓰던
  View > Maximize Results(SWT 키)는 Ctrl+Shift+R(⇧⌘R)로 옮겼다([shortcuts.md](shortcuts.md)).
- 탭을 옮기는 API가 없어 고정·해제와 끌기는 탭을 빼고 다시 넣는다. 그 경로는 `MainFrame.EditorTabbedPane#moveTab` 하나다(2026-11-22, 앱 변경 #171에서
  `DocumentTabMenu`의 옮기기를 옮겨 옴): 제목, 아이콘, 도구 설명, 탭 컴포넌트, 켜짐을 옮기고, 고정·닫기 속성과 문서 자체(커서, 스크롤, 실행 중인 쿼리, 결과, 고침 표시)는
  컴포넌트에 있어 그대로 따라간다. 옮기는 동안은 선택 이벤트를 막고 끝에 한 번만 낸다. 막지 않으면 고른 탭을 뺄 때 이웃 탭이 잠깐 활성 문서가 되어 결과 카드·도구 막대·
  상태 표시줄이 그 창으로 바뀌고 Link with Editor가 Object Explorer 노드를 읽을 수 있다. 키보드 초점이 그 탭 안에 있었으면 다시 넣는다. FlatLaf가 닫기 단추 위에서
  바꿔 넣은 도구 설명은 옮기기 전에 되돌린다(탭 번호로 되돌리므로 옮긴 뒤에는 다른 탭에 들어감). 실행 중인 창의 스피너는 핀 아이콘 안에서도 돈다.
- **끌어서 순서 바꾸기(2026-11-22, 앱 변경 #171, `DocumentTabDrag`)**: 왼쪽 단추로 탭을 누르고 플랫폼의 끌기 문턱(`DragSource.getDragThreshold`)을 넘게 움직이면
  끌기가 시작되고, 놓으면 그 자리로 옮긴다. 모든 문서 탭 종류와 모든 배치(위쪽·왼쪽·오른쪽, 한 행·여러 행)에서 된다. 누르기·선택, 닫기 단추, 가운데 단추 닫기,
  오른쪽 클릭 메뉴는 그대로이고 닫기 단추에서 누른 것은 끌지 않는다.
  - 놓을 자리: 포인터에 가장 가까운 보이는 탭의 앞이나 뒤(위쪽 배치는 가로 가운데, 왼쪽·오른쪽 배치는 세로 가운데 기준). 테마의 밑줄 색(`TabbedPane.underlineColor`,
    밝은·어두운 테마 모두 정의) 2px 선을 탭 위에 그린다. 끄는 동안 다른 탭을 미리 옮기지 않는다(탭을 뺄 때마다 FlatLaf의 눌림·마우스 위 상태가 흔들림).
  - 고정 탭 규칙: 고정 탭은 고정 탭 사이에서만, 고정하지 않은 탭은 그 사이에서만 옮긴다(무리 밖을 가리키면 무리의 끝). 그래서 "고정 탭은 왼쪽에 모인다"가 늘 지켜진다.
    고정 탭끼리의 순서는 사용자가 끈 순서가 된다(다른 방법: 고정 탭은 끌 수 없게 하기. 고정 탭 순서를 바꿀 방법이 없어져서 고르지 않음).
  - 탭 줄(보이는 탭의 띠, 탭 두께의 반만큼 여유) 밖에서 놓으면 옮기지 않는다. 한 행 배치에서 포인터가 보이는 탭 줄의 끝(24px)에 있거나 그 너머(스크롤 단추 쪽)에 있으면
    탭 줄을 그쪽으로 넘긴다.
  - 다시 시작 후 복원은 쿼리 창을 탭 순서대로 쓰므로([swing-query-window-recovery.md](swing-query-window-recovery.md)) 끈 순서가 저장되고 그 순서로 돌아온다.
    닫은 탭 다시 열기는 탭 순서와 상관없어 그대로다.
  - **확인(2026-11-22, 150%·100%, 앱 안 시험 에이전트가 탭 창에 마우스 이벤트를 보냄, 시험 VM PostgreSQL 17·MariaDB 11.8):** 위쪽 한 행에서 고르지 않은 탭을 끌면
    그 탭이 골라지고 옮겨지며 커서(2500)·스크롤(1500)·결과 객체·고침 표시·도구 설명이 그대로, 키보드 초점이 옮긴 탭의 편집기에 있음. 짧은 누르기는 고르기만,
    탭 줄 아래(300px)에서 놓으면 옮기지 않음, 닫기 단추에서 누르고 끌면 옮기지도 닫지도 않음, 오른쪽 클릭 메뉴와 가운데 단추 닫기 그대로. 개체 찾기(도구 문서)
    탭도 옮겨짐. 고정 탭 둘: 고정하지 않은 탭을 첫 탭에 놓으면 고정 탭 바로 뒤, 고정 탭끼리 순서 바꿈, 고정 탭을 고정 안 한 탭 쪽에 놓으면 고정 무리의 끝.
    `pg_sleep(20)` 실행 중인 탭을 옮겨도 실행이 이어지고 옮긴 자리에서 중지가 됨("쿼리가 취소되었습니다"). 왼쪽·오른쪽 배치, 여러 행(23개 탭, 첫 행에서 마지막 행으로),
    30개 탭 한 행(포인터를 왼쪽 끝에 두면 탭 줄이 넘어감). 옮기는 동안 Query Manager 문장 0. 복원 파일의 창 순서가 끈 순서, 다시 시작 후 복원이 같은 순서와 고정으로
    돌아옴. 옮긴 뒤 닫은 탭 다시 열기 됨. 회귀 테스트는 실행하지 않았다.
- **확인(2026-11-12, 150%·100%, 테스트 에이전트, SQLite와 임시 PostgreSQL 17):** 메뉴 항목·켜짐 상태(저장 Ctrl+S 표시, 파일 없는 창은 경로 항목 꺼짐), 고정하면 맨 왼쪽으로 옮겨지고 핀 아이콘·닫기 단추 없음. 모든 탭 닫기에서 고친 창의 저장 질문에 취소 → 거기서 멈춤(고정 탭과 남은 탭 그대로), 다른 탭 닫기에서 저장 안 함 → 닫힘. 닫은 탭 다시 열기 → 저장하지 않은 글이 고침 상태로, 연결 창은 연결과 함께 돌아옴(Window 메뉴 항목도 켜짐/꺼짐이 따라감). 이름 바꾸기: 저장 전 창 → `Report Draft.sql`, 파일 창 → 디스크의 `renamed.sql`로 바뀌고 창이 따라감, Query Library 창 → 파일·`@name` 바뀜, 고친 Library 창 → 이름 칸에 넣고 안내. 전체 경로 복사 → 클립보드에 절대 경로. PostgreSQL 수동 커밋 창에 INSERT 뒤 메뉴의 닫기 → 저장 질문 다음 커밋하지 않은 트랜잭션 질문(커밋 / 롤백 / 취소, 취소가 기본): 취소하면 탭과 트랜잭션이 남고(`idle in transaction`), 롤백하면 닫힘(행 0). 그 창을 다시 열면 고정·글·연결 기본값과 함께 돌아오고 연결·실행하지 않음. 탭 위치 왼쪽과 고정이 다시 시작 뒤 복원됨. 한 행 배치에서 휠을 위로 굴리면 탭 줄이 왼쪽으로 넘어감.

### 쿼리 창을 별도 창으로 (2026-11-22, 앱 변경 #173)

사용자 요청(2026-11-22): 쿼리를 두 창에서 나란히 보고 싶다. 창을 떼어 놓을 수 없고 프로그램도 두 개 띄울 수 없다. 쿼리 탭을 떼어 별도 창에서 보게 한다.
둘째 인스턴스와 둘째 메인 창은 만들지 않는다(정해진 기본값).

- **나가는 길**: 쿼리 창 탭 메뉴의 "새 창으로 이동"(Move to New Window, 메인 창에서 계단식 자리)과 탭을 탭 줄 밖으로 끌어 놓기(놓은 자리, `DocumentTabDrag`). 탭 줄과
  여유 띠(탭 두께의 반) 사이에 놓으면 아무 일도 없고, 거기서 탭 두께의 반을 더 벗어나야 창이 열린다(순서를 바꾸려다 조금 벗어난 것이 창을 열지 않게).
  고정 탭은 고정이 풀린다(메뉴로 돌아오면 고정 안 한 탭의 끝, 끌어 넣으면 놓은 자리).
- **별도 창(`QueryWindowFrame`, 새 파일)**: 탭에 있던 `SqlEditorPanel` 객체를 그대로 옮긴다. 위에 SQL Editor 도구 막대(둘째 `SqlEditorToolBar`, Query 동작의 이 창만의 사본(2026-11-23 #175),
  DB 콤보는 이 창 편집기의 것), 가운데 편집기 카드(위에 탭 하나의 탭 줄, 2026-11-23 #178)와 아래 결과 카드(분할선, 결과 탭 줄 Grid·Text·Messages·Server Output·실행 계획·Terminal), 아래 상태 표시줄
  (메인 창의 `StatusBar`, 연결 색 띠), Islands 캔버스. 탭 줄은 메인 창의 문서 탭과 같은 `MainFrame.EditorTabbedPane`(`MainFrame#createDocumentTabs`)이라
  탭이 메인 창에서와 같게 그려지고(아이콘·실행 중 스피너, 제목 `파일 - 연결*`, 닫기 단추, 도구 설명, 선택 알약), 탭 메뉴는 아래 "주 창으로 이동"의 메뉴다. 제목은 `탭 제목 - Chromite`, 제품 창 아이콘, 소유 창이 없는 보통 창(작업 표시줄에 따로, 항상 위 아님, 최소화·최대화).
  크기는 아래 "크기", 자리는 놓은 점(창 제목 줄 왼쪽이 포인터 아래) 또는 메인 창에서 32px씩 계단식. 어느 화면에도 다 들어가지 않으면 그 점이 있는 화면
  (없으면 가장 많이 겹친 화면, 그것도 없으면 메인 창의 화면)의 작업 영역 안으로 옮기고 줄인다(`QueryWindowFrame.fitToScreen`).
- **크기(2026-11-22, 앱 변경 #174)**: 쿼리 창이 메인 창에서 차지하던 크기로 연다. 편집기 카드는 문서 탭의 편집기 영역(탭마다 같음), 결과 카드는 그 아래
  Results 카드의 내용 크기이고 분할선도 그 자리다. 창은 그 위아래에 도구 막대 줄·탭 줄(2026-11-23 #178, 150%에서 37)·상태 표시줄과 창 테두리를 더한다(`pack`):
  탭 줄은 편집기 위에 더해지므로 편집기와 결과는 전과 같은 크기이고 창이 탭 줄만큼 높다(기본 메인 창에서 편집기 338·결과 280, 창 높이 720 → 757).
  2/3 한도는 탭 줄을 넣은 창 높이로 재고, 넘는 높이는 전처럼 편집기에서 뺀다. `MainFrame.moveToNewWindow`가
  탭이 빠지기 전에 잰다(빠진 뒤에는 남은 쿼리 창이 없으면 Results 카드가 숨는다).
  - 까닭: 처음(#173)에는 메인 창의 60%, 그 안에서 편집기 60%였다. 결과 영역은 메인 창 높이의 약 1/4이고, 그 안의 고정 줄(위 탭 줄 29, Result 탭 줄 29,
    편집 줄 28, 열 머리글 26+테두리 2, 결과 상태 줄 40~60)이 약 155~175를 차지해 그리드 행이 0행(머리글만, 첫 행이 잘림)이었다. 크기가 보일 내용과
    관계없는 메인 창의 비율이었던 것이 원인이다.
  - 최소(그리고 메인 창이 그 카드를 주지 않을 때): 편집기 10줄(편집기 글의 줄 높이, 그 밖의 머리말 높이를 더함), 결과는 도구 탭 줄 둘(`size.tab.tool`)과
    결과 뷰어의 고정 줄 넷·그리드 5행(그리드 행 높이 `Table.rowHeight`, 배율 적용). 그래서 배율·밀도가 바뀌어도 줄·행 수로 맞는다. 고정 줄은 어림이라
    (탭 줄의 1px 선, 폭에 따라 두세 줄로 접히는 결과 상태 줄) 다섯째 행이 몇 px 잘릴 수 있다: 온전히 보이는 것은 4행 이상이다. 메인 창이 주지 않는
    경우: Results 카드를 숨겼거나 문서 옆(오른쪽)에 두었을 때는 결과 카드가 최소 높이이고 그만큼(분할선 포함)을 편집기 영역에서 덜어 창이 쿼리 창이
    차지하던 높이를 넘지 않는다(편집기가 최소 아래로 가면 그때만 창이 커짐). 메인 창이 최소화일 때는 둘 다 최소, 아주 작은 메인 창에서는 최소보다 작은
    카드만 최소로. 폭은 도구 막대 줄과 상태 표시줄이 다 들어가는 폭 이상(메인 창에서는 SQL Editor 도구 막대가 메인 창 폭에 걸쳐 다 보였다).
  - 한도: 창은 그 창이 열릴 화면 작업 영역(화면에서 작업 표시줄 등을 뺀 것)의 가로·세로 각각 2/3 이하다(`QueryWindowFrame.SCREEN_SHARE`). 메인 창 위가
    아니라 옆에 두고 두 쿼리를 나란히 보는 창이라서다: 처음 구현에서는 최대화한 메인 창(흔한 경우)에서 떼면 창이 화면을 거의 덮었다(150%에서
    1979×1321 / 작업 영역 2560×1392). 넘는 높이는 편집기에서 최소까지 빼고 결과는 잰 높이 그대로, 넘는 폭은 카드 폭에서 뺀다. 최소 줄·행과 도구 막대
    폭이 한도보다 앞서고, 실제 화면 작업 영역(`fitToScreen`)이 모든 것보다 앞선다. 화면 고르기는 `fitToScreen`과 같은 한 루틴(`getUsableArea`:
    왼쪽 위 모서리가 있는 화면, 없으면 가장 많이 겹친 화면, 없으면 메인 창의 화면)이다.
  - 그래도 화면보다 크면(최소 줄·행·도구 막대 폭이 화면을 넘는 아주 작은 화면) `fitToScreen`이 줄이고, 줄어든 높이는 편집기에서 뺀다(결과 카드는 그대로).
    창 크기를 바꾸면 늘고 준 높이의 60%가 편집기로 간다(resize weight, 전과 같음).
  - 넣지 않은 것: 마지막 크기 기억(창마다·다시 시작 뒤), 창의 최소 크기, 설정. 둘째·셋째 창도 같은 규칙이다(재는 때의 메인 창 배치로).
  - 확인(2026-11-22, 150%·100%(`-Dsun.java2d.uiScale`), 어두운·밝은 테마, 앱 안 시험 에이전트, 시험 VM PostgreSQL 17, 시험 개체 `chr_qws`는 끝에 지움):
    메인 창 기본 크기(1280×800)에서 편집기 338·결과 280 → 별도 창도 338·280, 그리드 5행(전: 창 768×480, 결과 152, 0행). 최대화한 메인 창 → 작업 영역의
    2/3(150%에서 1706×928, 결과 280·5행, 전: 1545×844), 최대화+Results 숨김 → 같은 한도, Results 숨김·옆(기본 크기) → 쿼리 창이 차지하던 높이 그대로
    (817×720, 편집기 346·결과 272), 900×600, Messages만, 최대화한 메인 창에서 화면 오른쪽 아래 모서리에 놓기(화면 안), 두 창, 돌아왔다 다시 떼기, 최소화한
    메인 창. 별도 창에서 실행·더 읽기(200 → 300행)·칸 고쳐 저장(한도를 넣기 전 빌드에서). 옮기기만 한 동안 Query Manager 문장 0.
- **옮길 때 지키는 것**: 세션, 실행 중인 쿼리(중지는 새 자리에서 됨), 결과·Messages 객체, 트랜잭션, 고침 표시가 같은 객체로 남는다. 다시 연결하거나 세션을 열거나
  문장을 보내지 않는다. 옮기는 동안 선택되는 다른 탭도 세션을 열지 않는다(`movingQueryWindow`: 그 탭의 커밋 방식 읽기는 세션이 이미 있을 때만).
- **"활성 편집기" 규칙(`MainFrame#getActiveDocument`, 한 곳)**: 마지막으로 활성이 된 별도 창의 쿼리 창. 그 뒤에 메인 창이 활성이 되면 메인 창의 선택한 탭.
  대화상자나 떠 있는 도구 창이 활성이 되어도 바뀌지 않는다(마지막으로 일하던 창이 남음). 다른 방법: 키보드 초점이 있는 컴포넌트의 창을 그때그때 찾기 — 도구 창·
  대화상자로 초점이 가면 활성 편집기가 없어져 고르지 않았다. 결과 카드, 메인 상태 표시줄, 메인 도구 막대의 DB 콤보는 늘 메인 창의 선택한 탭이다(`getTabEditor`).
  - **도구 막대는 자기 창의 상태(2026-11-23, 앱 변경 #175)**: 메인 창과 별도 창의 SQL Editor 도구 막대는 늘 자기 창의 쿼리 창(메인 창은 선택한 탭,
    `getTabEditor`)을 보인다. 어느 창이 활성이든 켜짐(실행, 중지, 계획, 커밋·롤백, 커밋 방식, 연결 변경), 선택(실제 계획 포함), 도구 설명(연결 변경 / 서버 선택,
    실제 계획이 꺼진 이유, 커밋 방식 글)이 그 창의 것이다. 메인 창의 선택한 탭이 쿼리 창이 아니면(DDL·도구 탭) 메인 도구 막대는 별도 창이 활성이어도 모두 꺼진다.
    - 원인(전): 모든 도구 막대가 Query 메뉴와 같은 `Action` 객체를 썼고 `MainFrame#updateQueryActions`가 켜짐·선택·도구 설명을 활성 편집기 하나로 정했다.
      단추는 동작을 따르므로 모든 막대가 활성 창의 상태를 보였다(메인 창이 실행 중이고 활성이면 쉬는 별도 창의 Execute 꺼짐·Stop 켜짐). 창마다였던 것은
      커밋 방식 글과 실제 계획이 꺼진 이유뿐이었다.
    - 구조: 도구 막대마다 Query 메뉴 동작 여덟 개(연결 변경, Execute, Stop, 예상 계획, 실제 계획, Commit, Roll Back, 커밋 방식)의 사본
      (`SqlEditorToolBar.QueryActions`, `MainFrame#createSqlEditorToolBar`)을 만든다. 사본은 메뉴 동작의 이름·설명·단축키(도구 설명 글자용, 단추는 키를 걸지
      않음)를 갖고 상태는 자기 것이다. 무엇을 허용하는지의 규칙은 한 곳(`MainFrame#updateQueryActions(QueryActions, SqlEditorPanel)`)에서 메뉴 묶음(활성 편집기)과
      각 막대의 사본(자기 창의 쿼리 창, `updateToolBarState`)에 같이 쓴다. 상태가 바뀌는 알림(`executionStateChanged`: 문장 끝, 트랜잭션 열림·끝남,
      연결·끊김, 커밋 방식)은 전처럼 모든 막대를 다시 정하므로 활성이 아닌 창의 막대도 창을 활성으로 하지 않고 따라간다.
    - 누르기: 사본은 먼저 자기 창의 쿼리 창을 활성 편집기로 하고(`setActiveQueryPane`(2026-12-01 #200 전 `setActiveQueryFrame`): 메인 창은 null, 별도 창은 그 창의 칸) 메뉴의 동작을 실행한다. 그래서 활성이 아닌
      창의 단추를 한 번 누르면 창의 활성 이벤트가 누르기보다 먼저 오든 뒤에 오든(오지 않아도) 그 창의 쿼리 창에 적용된다. 다른 방법: 사본마다 할 일을
      쿼리 창을 받는 함수로 다시 쓰기 — 메뉴 동작과 할 일이 두 벌이 되고 누르기와 활성 편집기가 어긋날 수 있어 고르지 않았다.
    - 그대로인 것: Query 메뉴(메인 창 메뉴 막대)의 켜짐과 실행, 모든 창에 건 단축키, 그 밖의 활성 편집기 명령은 `getActiveDocument` 그대로다. 활성이 아닌 창의
      쿼리 창에는 단축키가 적용되지 않는다. 도구 막대 자체의 동작(편집 명령, Query History)은 원래 막대마다 자기 쿼리 창이 있으면 켜져 같은 문제가 없었고,
      비교 단추는 열린 창 수를 따르는 전역 상태라 창마다 같다(어느 창을 고르는지는 앱 변경 #176). 단추 순서·아이콘·문구는 바꾸지 않았다.
    - 확인(2026-11-23, 150%, 어두운 테마와 첫 장면은 밝은 테마, 앱 안 시험 에이전트(합성 이벤트), 시험 VM PostgreSQL 17·MariaDB 11·SQL Server 2022, 시험 개체
      `chr_qwt` 스키마는 끝에 지우고 `pg_namespace`·`pg_class` 0건 확인): 메인 창 실행·활성 옆 쉬는 별도 창(전: 별도 창 Execute 꺼짐·Stop 켜짐, 후: 그 반대),
      반대 장면, 메인 창과 별도 창 둘 중 둘 실행, 한 별도 창만 수동 커밋·열린 트랜잭션(후: 그 창만 Commit·Roll Back 켜짐, 활성이 아닌 그 창의 Commit 한 번
      누르기로 그 창이 커밋), SQL Server 별도 창 하나만 실제 계획 켬, 실제 계획이 없는 PostgreSQL·MariaDB 창(후: 꺼짐과 이유), 서버 없는 별도 창(후: 서버 선택),
      메인 창 DDL 탭, 활성이 아닌 창의 문장 끝, 활성이 아닌 창의 연결 끊기(MariaDB). 활성이 아닌 창의 Execute·Stop 한 번 누르기는 활성 이벤트 없음·뒤·앞
      셋 다 그 창에만 적용(전: 없음·뒤는 메인 창의 문장을 실행). Query 메뉴 켜짐·F5·Alt+Break·Ctrl+L은 활성 창 그대로, 활성이 아닌 창의 F5는 문장 0. 돌아왔다
      다시 뗀 창, 창 바꾸기 10번: Query Manager 문장 0. 회귀 테스트는 실행하지 않았다.
  - 단축키: 메뉴 막대는 메인 창에만 있어, 메인 창의 File·Edit·Query·Window 메뉴 항목의 단축키(그리고 Execute의 Alt+X처럼 루트 창에 따로 건 같은 동작의 키)를
    별도 창에 같은 항목으로 건다. View·Tools(결과 카드, 도구 창)는 걸지 않아 별도 창에서는 아무 일도 없다. Execute 등의 "초점이 쿼리 창 안" 검사는 별도 창의
    결과 탭 줄도 쿼리 창으로 본다. 활성이 아닌 창의 쿼리 창에는 단축키가 적용되지 않는다(검사가 막음).
  - New Query(Ctrl+N)는 활성 편집기의 연결로 메인 창에 새 탭을 연다. 별도 창이 활성일 때 메인 창에 탭이 생기면 메인 창이 앞으로 온다.
    이미 열린 문서를 다시 보이는 명령(Ctrl+클릭한 개체의 세부 정보, 별도 창 Window 메뉴의 탭 항목 등)도 그 탭을 고른 뒤 같은 규칙을 따른다
    (`MainFrame.showDocumentTab`, 2026-12-05 앱 변경 247, [swing-sql-editor-ergonomics.md](swing-sql-editor-ergonomics.md) "별도 창에서 Ctrl+클릭").
  - **별도 창에서 탭을 보일 때(2026-12-05, 앱 변경 253)**: 탭에 있는 쿼리 창을 보이는 `MainFrame.showQueryWindow`와, 모두 저장·끝내기가 테이블 디자이너에
    묻기 전에 그 탭을 고르는 곳도 `showDocumentTab`을 쓴다. 전에는 탭만 골랐다.
    - 원인(전): 별도 창에서 모두 저장(Ctrl+Shift+S)을 하면 메인 창 탭의 저장 대화상자는 메인 창이 주인이라, 메인 창이 보이는 상태면 Windows가 메인 창을
      대화상자와 함께 올려 보였다. 그러나 메인 창이 최소화되어 있으면 메인 창은 최소화된 채로 저장 대화상자만 떠, 묻는 창(그 탭)을 볼 수 없었다. 끝내기의
      "저장" 뒤 파일 대화상자도 같다. 대화상자가 없는 경로는 메인 창이 보이는 상태에서도 드러났다: 별도 창에서 Ctrl+O로 메인 창 탭에 이미 열린 파일을 고르면
      그 탭이 메인 창 뒤에서(또는 최소화된 메인 창 안에서) 골라지고 아무 일도 없는 것처럼 보였다.
    - 고침: 위 규칙 그대로다. 별도 창이 활성이면 메인 창을 앞으로(최소화면 복원), 오른쪽 칸이 활성이면 탭을 활성 쪽으로, 탭이 이미 활성이면 아무것도 옮기지
      않는다(도킹한 경우의 초점 그대로). 세션은 건드리지 않는다. 취소하면 그 자리에서 멈추고, 앞으로 온 창은 그대로 둔다(별도 창을 앞으로 가져오던
      기존 흐름과 같음).
    - `showQueryWindow`를 부르는 곳(모두 이 고침을 받음): 모두 저장(`saveAll`), 끝내기의 저장(`requestExit`), 닫기 질문(`confirmClose`,
      `confirmResultChanges`, `checkNotSavingResults`), 파일 열기·최근 파일·Ctrl+O(이미 연 파일, `openFile`), 닫은 탭 다시 열기(파일이 이미 열림,
      `reopenQueryWindow`), Window 메뉴의 별도 창 항목, Query Library의 편집·실행·머리말 저장(`QueryLibraryEditor`), 다시 시작 후 복원
      (`QueryWindowRecovery`), Agent의 편집기 도구(`AiQueryWindowBridge`).
    - 바꾸지 않은 것: 연결 끊기 전 열린 트랜잭션 질문(`ExitTransactionCheck.confirmDisconnect`)은 활성 창(별도 창) 위에 뜨고 트랜잭션을 쥔 창 이름
      ("MS (SQLQuery1.sql)")을 목록으로 적는다. 한 창이 아니라 연결의 모든 세션을 묻는 질문이라 창을 앞으로 가져오지 않는다. 끝내기의 첫 질문(고친 창 목록)과
      트랜잭션 질문도 목록 질문이라 그대로다. 끝내기 때 도구 문서(`ToolDocument.confirmClose`)를 차례로 고르는 곳은 대부분의 문서가 묻지 않아 그대로
      두었다(디버거·실행 추적만 물음). "모든 탭 닫기"는 별도 창의 탭 메뉴에 없다.
- **닫기**: 창 닫기(X), 탭의 닫기 단추·가운데 단추, 탭 메뉴의 닫기는 탭 닫기와 같은 `MainFrame#closeQueryWindow`(결과 표 변경, 저장하지 않은 글, 자기 세션의 열린 트랜잭션: 커밋 / 롤백 / 취소).
  질문과 파일 대화상자는 그 창 위에 뜬다(`getDialogParent`). 취소하면 창이 남는다. 닫히면 닫은 탭 다시 열기에 들어가고, 다시 열면 메인 창의 탭으로 돌아온다.
- **주 창으로 이동(2026-11-23, 앱 변경 #178)**: 나가는 길(탭 메뉴, 탭 줄 밖으로 끌기)과 같게 돌아오는 길도 탭에 있다.
  - 원인(전): 별도 창에는 탭이 없어 끌 것도 오른쪽 클릭할 것도 없었고, 돌아오는 길은 도구 막대 오른쪽 끝의 이름 없는 ⋮ 단추 메뉴 하나뿐이었다(사용자가
    "다시 원래 창으로 넣는 기능이 없다"고 보고, 26.1.6). 사용자가 고른 방법: 탭 줄로 끌어 넣기.
  - 끌기: 별도 창의 탭을 왼쪽 단추로 누르고 플랫폼 끌기 문턱을 넘게 움직이면(메인 창과 같음, 닫기 단추에서 누른 것은 끌지 않음) 메인 창이 포인터 아래의
    놓을 자리를 메인 창 탭 끌기와 같은 띠·같은 계산·같은 2px 선(`DocumentTabDrag#dragFromOutside`)으로 보인다. 놓으면 그 자리(고정 안 한 탭 사이, 고정 탭
    뒤부터 마지막 탭 뒤까지)에 고른 탭으로 들어가고 메인 창이 앞으로 오며 초점은 편집기, 별도 창은 닫힌다. 같은 객체라 세션·실행 중인 쿼리·결과·열린
    트랜잭션·글·고침 표시가 그대로이고 연결하거나 문장을 보내지 않는다. 탭 위치 왼쪽·오른쪽, 여러 행에서도 같다. 그 밖(메인 창의 탭 줄 아닌 곳, 별도 창
    자신, 바탕 화면)에 놓으면 아무 일도 없다(창도 움직이지 않음).
  - 대상이 아닌 곳: 메인 창이 최소화됐거나 보이지 않을 때, 그리고 다른 Chromite 창이 메인 창 앞에 놓인 점. AWT는 창의 겹친 순서를 알려 주지 않으므로
    창을 앞으로 올리는 것으로 판단한다: 메인 창이 마지막으로 활성이 된 뒤에 활성이 된 창(누르기로 활성이 되는 끄는 창 자신 포함, `MainFrame#windowsInFront`,
    AWT 이벤트 리스너)과 메인 창이 소유한 창(대화상자)이 그 점을 덮으면 대상이 아니다. 최소화한 창은 덮지 않는 것으로 본다(보이는 상태로 남고
    최소화 전 자리를 그대로 알려 주므로 따로 뺀다, `MainFrame#coversAt`). 다른 응용 프로그램의 창은 알 수 없다(그 아래에 놓으면 들어감).
    참고: 메뉴로 뗀 창은 메인 창에서 계단식 자리라 메인 창 탭 줄의 대부분을 덮는다. 그 창은 옆으로 옮긴 뒤 끌어야 한다(자리 규칙은 바꾸지 않음).
  - 메인 창에 탭이 하나도 없으면 탭 줄이 없다: 문서 영역(빈 화면)이 대상이고 그 테두리를 같은 색 2px로 그린다(`MainFrame#showDocumentDropOutline`).
    다른 방법: 탭 줄 자리에 선 하나 — 탭 줄이 없는 곳에 선만 보여 무엇을 뜻하는지 덜 분명해 고르지 않았다.
  - 탭 메뉴(오른쪽 클릭): 메인 창 탭 메뉴(`DocumentTabMenu#showQueryWindowMenu`, 같은 코드·순서·문구)에서 메인 창의 탭 묶음에 대한 항목을 뺀 것:
    저장, 다른 이름으로 저장, 이름 바꾸기 │ 연결 변경 │ 닫기 │ 전체 경로 복사, 상위 폴더 열기 │ 주 창으로 이동(새 창으로 이동 자리, 고정 안 한 탭의 끝).
    뺀 것: 모든 탭·다른 탭 닫기, 닫은 탭 다시 열기(메인 창에 탭을 엶, Ctrl+Shift+T와 메인 창 Window 메뉴에 그대로), 탭 고정, 탭 위치, 여러 행.
    다른 이름으로 저장은 메인 창 탭 메뉴에 없지만 넣었다: 메뉴 막대와 단축키가 없어(Save As는 단축키 없음) 별도 창에서 마우스로 가는 길이 ⋮ 메뉴뿐이었다.
  - ⋮ 단추와 그 메뉴(`QueryWindowFrame#createWindowMenu`)는 지웠다: 같은 항목이 탭 메뉴에 있다(한 메뉴는 한 곳에). 새 문자열은 없다.
  - 확인(2026-11-23, 150%(어두운·밝은)·100%, 앱 안 시험 에이전트가 만든 이벤트, OS 마우스 아님, 시험 VM PostgreSQL 17·MariaDB 11): 아래 보고.
    확인 못 함: 실제 마우스(버튼을 누른 채 창 밖으로 나가는 것, 다른 응용 프로그램 창,
    배율이 다른 두 모니터), 한 행 30개 탭에서 끝에 머물 때 탭 줄 넘기기(합성 이벤트로는 메인 창 안의 끌기도 넘어가지 않아 이 변경과 따로 판단 못 함).
- **다른 명령과의 관계**: 끝내기는 메인 창 탭을 먼저, 그다음 별도 창을 한 질문에 나열한다(`getEditors` 순서). 취소 하나로 끝내기가 멈춘다. 모두 저장도 탭 다음 별도 창.
  다시 시작 후 복원은 별도 창을 **메인 창의 탭으로** 되살린다(탭 뒤에 이어서). 다른 방법(창으로, 마지막 자리에): 끈 모니터·바뀐 배율에서 창 자리가 틀릴 수 있어
  안전한 쪽을 골랐다. 테마 전환은 FlatLaf가 모든 창을 다시 그리고, 연결 변경·끊기 알림은 별도 창의 쿼리 창에도 간다. "모든 탭 닫기 / 다른 탭 닫기"는 메인 창의
  탭만 닫는다(별도 창은 탭이 아니고, 다른 창의 탭 메뉴로 사용자가 띄워 둔 창을 닫으면 놀람). 다른 방법: 별도 창도 닫기. 메인 창의 오른쪽 칸은 함께 닫는다(아래 "쿼리 창을 오른쪽에 나란히").
- **열린 창 목록: 비교와 Window 메뉴(2026-11-23, 앱 변경 #176)**: 두 목록이 메인 창의 `JTabbedPane`만 읽어 별도 창이 빠졌던 것(아래 원인)을 고쳐,
  둘 다 탭 뒤에 별도 창을 `MainFrame`이 가진 순서(옮긴 순서, `getSeparateEditors`)로 넣는다.
  - 원인: `TextCompareCommand`가 목록·켜짐·"앞서 활성이던 창"·제목을 탭 묶음에서 구했고(탭 선택 리스너, 컨테이너 리스너, `listWindows(tabs)`),
    `TextComparePanel`의 새로 고침이 `tabs.indexOfComponent`로 창을 다시 찾았으며, `fillWindowMenu`가 `documentTabs`만 돌았다. 별도 창의 쿼리 창은 어느 탭에도 없다.
  - 비교: 목록은 탭의 쿼리 창(탭 순서) → 별도 창의 쿼리 창 → DDL 탭. 별도 창의 행은 쿼리 창 자신의 탭 제목·아이콘(탭이 보이던 것, 돌아오면 다시 보일 것)으로
    탭 행과 같은 모양(아이콘, 제목, 연결 색 알약, `*`)이다. 켜짐은 어느 창에 있든 글이 있는 창이 둘 이상일 때이고, 메인 창이 별도 창으로 옮기기·되돌리기·닫기 때
    `TextCompareCommand#update`를 부른다(탭은 전처럼 컨테이너 리스너). 처음 값의 활성 창·앞서 활성이던 창은 탭 선택 대신 `getActiveDocument`(메인 창이
    `activeDocumentChanged`에서 알림)라 별도 창도 처음 값이 된다. 고르기 창은 활성 문서가 있는 창 위에 뜬다: 별도 창의 도구 막대 단추로 시작하면 그 창 위,
    처음 값은 그 창과 그 전에 활성이던 창. 비교 탭은 늘 메인 창에 열리고, 별도 창이 활성일 때 탭이 생기면 메인 창이 앞으로 오는 기존 규칙(New Query와 같음)을 따른다.
    비교에는 단축키가 없어(text-compare.md "설계 결정") 별도 창에서 키로 시작하는 길은 없다.
  - 비교 탭의 새로 고침은 창을 `TextCompareCommand#describe`로 지금 있는 곳(탭 또는 별도 창)에서 찾는다. 같은 컴포넌트이므로 비교를 연 뒤 메인 창으로 되돌리거나
    다시 떼어도 계속 읽고, 닫힌 창은 탭의 닫힌 창과 같이 마지막 글을 두고 머리글이 알린다.
  - Window 메뉴: 탭 항목 뒤에 구분선, 그 뒤에 별도 창 항목. 번호와 니모닉(1~9)은 두 묶음을 이어 센다. 항목 글은 창이 보이는 제목에서 제품 이름을 뺀 탭 제목
    (`SQLQuery3.sql - PG*`), 도구 설명은 탭과 같은 `getToolTip`. 고르면 그 창을 앞으로(최소화면 되살림, `showQueryWindow`) 하고 편집기에 초점을 준다. 라디오 표시는
    선택한 탭 대신 활성 문서(`getActiveDocument`) 하나다. 실제로는: 마우스로 메뉴를 열면 메인 창이 활성이 되어 활성 문서가 선택한 탭이므로 표시는 늘 탭에 있다.
    Alt+W는 메인 창의 메뉴 막대 니모닉이라 메인 창에서만 메뉴를 열고(그때도 탭), 별도 창에서는 아무 일도 없다(메뉴 항목의 단축키만 별도 창에 건다). 별도 창 항목에
    표시가 오는 것은 별도 창이 활성인 채 메뉴가 만들어질 때뿐이다(macOS 화면 메뉴 막대, 확인 못 함). 머리 글은 넣지 않았다.
  - 구분선은 넣었다: 제목이 탭과 같은 모양이라 구분선 없이는 어느 것이 별도 창인지 보이지 않는다. 다른 방법: 구분선 없이 이어 붙이기(번호가 이어져 목록 하나로
    읽히지만 별도 창을 가려낼 수 없음).
  - 탭 목록을 읽는 다른 곳(이 변경에서 고치지 않음): "모든 탭 닫기 / 다른 탭 닫기"와 탭 고정(`DocumentTabMenu`)은 정한 대로 탭만. Reset Window Layout이
    탭의 쿼리 창만 Results 숨김 표시를 지우던 것은 2026-11-25에 고쳤다(아래 "Results 숨김 표시"). 끝내기·모두 저장·저장 여부·도구 문서 정리는 이미 별도
    창을 다루거나(`getEditors`, `queryFrames`) 탭에만 있는 종류(도구 문서, 테이블 디자이너)다.
- **Results 숨김 표시(2026-11-25, 앱 변경 #186)**: 숨김(Ctrl+R, View 메뉴, — 단추)은 쿼리 창에 붙은 표시(`RESULTS_HIDDEN_KEY`)라 탭을 떼어도 따라간다.
  별도 창은 결과를 늘 편집기 아래에 보이므로 표시는 거기서 아무 일도 하지 않다가, 탭으로 되돌아오면 Results를 숨긴다. 표시를 지우는 두 곳이 별도 창에도 닿는다:
  Window > Reset Window Layout은 모든 쿼리 창(`getEditors`)의 표시를, 별도 창의 실행·실행 계획·터미널은 그 창의 표시를 지운다(`showResultsCard`).
  - 원인(전): `resetWindowLayout`이 `documentTabs`만 돌았고 `showResultsCard`는 메인 창의 선택한 탭에만 `setShown(true)`했다. 별도 창의 쿼리 창은 어느
    탭에도 없어 숨긴 탭을 뗀 뒤 배치를 다시 설정하거나 별도 창에서 실행해도, 되돌리면 Results가 숨은 채였다.
  - 배치 다시 설정의 나머지(도구 창 배치, Results 높이와 옆에 두기)는 메인 창의 것이라 별도 창에 할 일이 없다. 별도 창의 분할선은 그 창을 열 때 정한
    크기(위 "크기")라 다시 설정하지 않는다. 다른 방법: 별도 창의 결과 카드도 기본 높이로 — 별도 창에는 기본 높이가 없고 창마다 사용자가 맞춘 것이다.
  - 떼는 순간에 표시를 지우지는 않았다: 숨긴 채 떼었다 곧 되돌린 탭은 전처럼 숨은 채다(사용자가 그 창에서 한 선택).
  - 확인(2026-11-25, 150%, 어두운 테마, 앱 안 시험 에이전트, 시험 VM PostgreSQL 17, 시험 개체 없음): 탭의 Results 숨김 → 새 창으로 이동 → 창 레이아웃
    다시 설정 → 주 창으로 이동(전: 숨김, 후: 보임), 숨김 → 이동 → 별도 창에서 실행 → 되돌림(전: 숨김, 후: 보임), 숨김 → 이동 → 바로 되돌림(후에도 숨김). 커밋 방식
    도구 설명은 메인 창이 활성인 채 수동 커밋 별도 창과 자동 커밋 메인 창의 막대(한국어·영어, transactions.md). 회귀 테스트는 실행하지 않았다.
  - 확인(2026-11-23, 150%, 어두운·밝은 테마, 앱 안 시험 에이전트, 시험 VM PostgreSQL 17): 탭 ↔ 별도 창, 별도 창 둘(메인 창에 쿼리 탭 없음, 켜짐), 별도 창의 선택
    영역(1–2줄), 별도 창 도구 막대에서 시작(고르기 창 주인이 그 창, 처음 값이 그 창과 그 전 창), 고친 뒤·되돌린 뒤·다시 뗀 뒤·닫은 뒤 새로 고침, 탭 하나와 별도 창
    하나에서 별도 창을 닫으면 꺼짐과 이유, Window 메뉴로 별도 창(앞으로, 초점이 편집기), 최소화한 창(되살림), 되돌린 창(탭 항목), 창 13개(니모닉 1~9).
    Query Manager 문장 0.
- **쿼리 창만**: DDL 탭, 도구 문서, 테이블 디자이너, ER 다이어그램, Object Details는 항목이 숨고 탭 줄 밖에 놓아도 아무 일이 없다. 그 종류마다 필요한 것: 도구 문서는
  `ToolDocument`의 닫기 확인·정리를 창 닫기에, 테이블 디자이너는 Ctrl+S(`saveAction`)와 끝내기 질문을 별도 창 목록에, DDL 탭은 Find·비교 목록에 넣기.
- **남은 것**: 없음. 비교(Compare)와 Window 메뉴가 메인 창 탭만 보이던 한계는 2026-11-23에 고쳤다(위 "열린 창 목록", 앱 변경 #176).
- **확인(2026-11-22, 150%, 앱 안 시험 에이전트, 시험 VM PostgreSQL 17·MariaDB 11.8, 시험 개체 `chr_dtd_t`는 끝에 지우고 `pg_class` 0건 확인):** 메뉴·끌기로 뗌,
  별도 창에서 F5·Alt+Pause·중지 단추·더 읽기(200 → 400행)·결과 표 칸 고치고 Ctrl+S 저장(UPDATE)·Find(대화상자 주인이 별도 창)·자동완성·서식·주석·Save As와 Ctrl+S
  (제목이 따라감)·연결 변경(MA로, 제목이 따라감)·테마 전환(밝은·어두운)·별도 창 둘과 메인 창이 동시에 실행. 수동 커밋으로 UPDATE 뒤 창 닫기 → 저장 질문 → 열린
  트랜잭션 질문(창 위), 취소하면 창과 트랜잭션이 남음, 커밋·롤백 단추. 메인 창이 활성일 때 별도 창에 F5를 보내도 어느 창도 실행하지 않음. 별도 창에서 Ctrl+N → 그 창의
  연결로 메인 창에 새 탭, 메인 창이 앞으로. PostgreSQL 끊기(개체 탐색기의 Disconnect 경로) → 별도 창의 상태가 따라감. 주 창으로 이동 → 마지막 탭·선택.
  끝내기 → 한 질문에 탭과 별도 창의 파일이 모두, 취소하면 그대로, 저장 안 함 → 끝남 → 다시 시작 후 복원에 별도 창이 탭으로. 화면 밖 자리(-4000, -3000)는 (0, 0)으로,
  (5000, 3000)은 화면 안으로 옮겨짐. 이동 10번(뗌·돌아옴 5번씩)과 옮기며 선택된 쓰지 않은 탭: Query Manager 문장 0. 회귀 테스트는 실행하지 않았다.

### 쿼리 창을 오른쪽에 나란히 (2026-12-01, 앱 변경 #200)

사용자 요청(2026-12-01): 여러 쿼리를 보려고 창 떼어내기를 넣었지만 창 하나에서 둘을 나눠 보고 싶다. 사용자 결정: 탭 오른쪽 클릭 메뉴의 "우측 표시"로 그 탭이
오른쪽에 나타나고, 오른쪽 칸의 탭 메뉴는 "우측 표시 해제", "모든 탭 닫기"는 오른쪽 칸까지 모두 닫는다. 설계 검토는 (a-2) 1단계(칸마다 편집기와 결과, 왼쪽·오른쪽만,
메뉴만, 오른쪽 칸에 쿼리 창 하나, 다시 시작 후 유지하지 않음)를 따랐다.

- **보이는 것**: 쿼리 창 탭 메뉴의 "우측 표시"(Show on Right, "새 창으로 이동" 앞, 쿼리 창이 아닌 탭에서는 숨음)를 고르면 메인 창 문서 영역이 왼쪽·오른쪽으로
  반씩 나뉘고 그 쿼리 창이 오른쪽 칸으로 간다. 왼쪽은 문서 탭, 그 아래 Results 카드, 그 아래 왼쪽 쿼리 창의 상태 줄(아래 "상태 줄", 앱 변경 #203)이다.
  오른쪽 칸은 별도 창의 내용에서 도구 막대를 뺀 것이다: 탭 하나의 탭 줄, 편집기, 그 아래 결과, 자기 상태 줄. 메인 창의 SQL Editor 도구 막대 하나가 초점이 있는
  쪽의 쿼리 창에 적용된다(아래 "도구 막대", 앱 변경 #208). 오른쪽 결과는
  왼쪽 Results 카드와 같은 높이·같은 크기라 두 그리드의 행이 나란히 온다(두 칸 모두 결과 아래에 같은 높이의 상태 줄이 있다). 창 크기를 바꾸면 두 칸이 반씩 늘고
  준다. 고정 탭은 고정이 풀린다.
- **상태 줄(2026-12-01, 앱 변경 #203)**: 나누는 동안 왼쪽 쿼리 창의 상태 칸(상태, 서버, 사용자, DB/스키마, 커밋 방식, 시간, 행, 줄·열)은 왼쪽 문서 영역 아래의
  상태 표시줄에 있고, 메인 창 상태 표시줄에는 쿼리 창마다의 것이 아닌 것(작업 공간 연결 수, 업데이트 진행)만 남는다. 칸마다 자기 상태 줄이 그 아래에 있다.
  나누기가 풀리면(우측 표시 해제, 닫기, 왼쪽 탭 줄로 끌기, 새 창으로 이동, 모든 탭 닫기·다른 탭 닫기) 칸은 메인 창 상태 표시줄로 돌아간다. 나누지 않으면 바뀐 것이 없다.
  사용자 결정(2026-12-01): 안 (가). 전에는 왼쪽 칸이 메인 창 상태 표시줄의 오른쪽 끝, 곧 오른쪽 칸과 도구 창 아래, 오른쪽 칸의 상태 줄 바로 밑에 있었다.
  - 구조: 왼쪽 상태 표시줄(`MainFrame.leftStatusBar`)은 메인 창·별도 창·오른쪽 칸이 쓰는 같은 `MainFrame.StatusBar`(연결 색 바탕, 띠 위 글자 색)다. 문서 영역
    분할의 왼쪽이 `documentSplit`(문서 탭과 Results 카드)과 그 아래 이 표시줄을 담고, 표시줄은 오른쪽 칸이 있을 때만 보인다. 어느 표시줄에 칸을 끼울지는
    `attachStatusLine` 한 곳에서 정한다(선택한 탭이 바뀔 때, `moveToRight`, `removeRightPane`). 줄은 한 번에 한 표시줄에만 있다.
  - 높이: 왼쪽 표시줄이 나타나면 그만큼 문서 탭 영역이 줄고 Results 카드는 높이를 지킨다(분할의 남는 공간은 문서 쪽, `ToolWindow.SplitHost`). 그래서 오른쪽
    결과를 Results 카드와 같은 높이로 둔다. 전에 상태 줄만큼 낮추던 `QueryWindowPane#getStatusBarHeight`는 지웠다.
  - 왼쪽이 쿼리 창이 아니면(DDL 탭, 도구 문서, 탭 없음) 메인 창 상태 표시줄은 전처럼 작업 공간 글이고, 왼쪽 표시줄은 비어 있다(캔버스 색). 다른 방법: 그동안 왼쪽
    표시줄 숨기기 — 탭을 바꿀 때마다 문서 영역 높이가 오르내리고 두 칸의 아래 끝이 어긋나 고르지 않았다.
  - 확인(2026-12-01, 한국어, 150 %·100 %(`-Dsun.java2d.uiScale`), 어두운·밝은 테마, 앱 안 시험 에이전트, 시험 VM PostgreSQL 17·MariaDB 11.8, 시험 개체 없음):
    전(기준 커밋 빌드)에는 나누는 동안 왼쪽 PostgreSQL 칸이 메인 창 표시줄 오른쪽 끝에 있었다. 후: 나누면 왼쪽 칸이 왼쪽 표시줄에(문서 영역 왼쪽 아래, 오른쪽 칸
    표시줄과 같은 y·높이), 메인 창 표시줄은 "작업 영역의 연결 2개"만, 두 결과의 시작 y가 같다. 왼쪽 탭 바꾸기(실행하지 않은 탭은 "준비"), 초점 왼쪽·오른쪽(칸이
    움직이지 않음), 왼쪽 실행 중("실행 중")과 두 쪽 실행, 왼쪽 DDL 탭(왼쪽 표시줄 비고 메인 표시줄은 작업 공간 글), 도구 창 닫기·열기(표시줄이 칸 폭을 따라감),
    연결 색(PG 주황은 왼쪽, MA 파랑은 오른쪽 표시줄), 테마 전환. 우측 표시 해제·새 창으로 이동·탭을 왼쪽 탭 줄로 끌기·닫기·모든 탭 닫기 뒤에는 왼쪽 표시줄이 숨고
    칸이 메인 표시줄로 돌아옴. 나누기·해제는 문장을 보내지 않음(Query Manager). 다시 시작하면 나누기는 유지되지 않고 다시 나누면 같은 모양. 회귀 테스트는 실행하지
    않았다.
- **도구 창 폭(2026-12-01, 앱 변경 #203 검토)**: 나눈 동안 도구 창을 다시 보이면(숨겼다 보이기, 떠 있는 창을 다시 붙이기: 둘 다
  `ToolWindowDocking#show`) 그 열이 기억한 폭 대신 좁아졌다(오른쪽 열 636 → 105, Chromite Agent 글이 한 단어씩 줄바꿈). 우측 표시와 해제만으로는 폭이 바뀌지 않는다.
  - 원인: 문서 영역 분할(`documentsSplit`)의 선호 폭이 왼쪽과 오른쪽 칸(편집기, 결과, 그때는 자기 도구 막대도)의 선호 폭의 합이라 나눈 동안 1226 → 2458이 된다. 도킹
    라이브러리(`DockedSplitPanel#setDividerLocation(double)`)는 새 분할이 보이고 크기가 생긴 뒤에야 기억한 비율을 주고, 그 전에는 분할을 선호 크기로 배치한다.
    문서 쪽이 그때 커진 선호 폭만큼 자리를 가져가 다시 붙인 열이 좁아진 채 남았다. 문서의 최소 크기는 원인이 아니다(`DocumentsDockable`이 100으로 둔다).
    #200(5ae6a5ca02)의 동작이고 이 변경 전 클래스에서도 같은 수치로 재현했다.
  - 고침: 오른쪽 칸을 담는 `rightArea`의 선호 크기를 0으로 둔다(`MainFrame` 생성자). 칸의 폭은 분할의 반씩 나누기가 정하므로 선호 크기가 할 일이 없고, 문서
    영역의 선호 크기가 나누지 않을 때와 같아져 도구 창이 나누지 않을 때와 같은 폭으로 돌아온다. 다른 방법: `DocumentsDockable`의 선호 크기를 고정 — 나누지 않을 때의
    배치까지 바뀐다.
  - 범위 밖(이 변경에서 고치지 않음): 모든 도구 창을 숨겼다가 다시 보이면 개체 탐색기 열이 557 → 745로 넓어진다. 나누지 않아도 같고(아래 B) 숨긴 순서에 따른
    비율 계산의 일이다.
  - 확인(2026-12-02, 150 %, 어두운 테마, 앱 안 시험 에이전트, 연결 없는 쿼리 창): 창 레이아웃 다시 설정 뒤 (A) 우측 표시·해제만 → 폭 그대로(557 / 636),
    (B) 나누지 않고 도구 창 모두 숨김·보임 → 745 / 640, (C) 나눈 채 같은 일 → 전(기준 클래스): 745 / 105, 후: 745 / 640, 해제 뒤에도 그대로, (D) 나눈 채 쿼리
    라이브러리만 숨김·보임 → 557 / 636. 나눈 채 끝내고 다시 시작 → 556 / 636(반올림), 다시 나눠도 그대로. 회귀 테스트는 실행하지 않았다.
- **구조**: 별도 창(`QueryWindowFrame`)의 내용을 `QueryWindowPane`(새 파일)으로 꺼냈다. 별도 창은 그 칸을 담고 창만의 일(제목, 크기·자리, 단축키 다시 걸기, 창
  닫기)을 하고, 메인 창 오른쪽 칸도 같은 칸을 담는다. 두 번째 장치를 따로 만들지 않았다. 문서 영역은 처음부터 가로 분할(`MainFrame.documentsSplit`: 왼쪽 =
  지금까지의 문서 탭과 Results 카드, 오른쪽 = `rightArea`)이고 오른쪽 칸이 없으면 오른쪽이 숨고 분할선 두께가 0이다(숨긴 Results 카드와 같은 방법). 도킹
  (`ToolWindowDocking`)은 고치지 않았다: 가운데로 이 분할을 넘긴다.
  - 옮기기는 별도 창과 같은 길이다(`MainFrame#moveToRight`): 탭에서 `SqlEditorPanel` 객체를 빼서 칸에 넣는다. 세션, 실행 중인 쿼리, 결과, 열린 트랜잭션,
    글, 고침 표시가 같은 객체로 남고 연결하거나 문장을 보내지 않는다(`movingQueryWindow`로 다른 탭의 세션도 열지 않음).
  - 칸은 하나다. 다른 탭을 우측 표시하면 오른쪽에 있던 쿼리 창은 새로 가는 탭의 자리로 돌아간다(자리 바꾸기). 다른 방법: 마지막 탭 뒤로 — 바꾼 두 창이 서로
    떨어져 고르지 않았다.
  - 돌아오기: 오른쪽 칸 탭 메뉴의 "우측 표시 해제"(Stop Showing on Right, 마지막 탭 뒤, 고른 탭으로), 탭을 왼쪽 탭 줄로 끌어 놓기(별도 창 탭 끌기와 같은
    `queryTabDragged`/`queryTabDropped`, 놓은 자리로), 닫기. 셋 다 나누기가 풀린다. 오른쪽 칸에서 "새 창으로 이동"은 칸에서 별도 창으로 옮긴다(나누기가 풀림,
    창 크기는 칸의 편집기와 결과 크기). 돌아오는 길은 모두 `moveToMainWindow`·`moveToNewWindow`·`closeQueryWindow`의 "별도 창 또는 오른쪽 칸" 분기다.
  - 오른쪽 칸 탭 메뉴(`DocumentTabMenu#showQueryWindowMenu`, 같은 코드·순서·문구): 저장, 이름 바꾸기 │ 연결 변경 │ 닫기, 모든 탭 닫기, 다른 탭 닫기 │ 닫은 탭
    다시 열기 │ 전체 경로 복사, 상위 폴더 열기 │ 우측 표시 해제, 새 창으로 이동. 메인 창 안이라 메뉴 막대가 있어 다른 이름으로 저장은 넣지 않았고, 탭 줄의 탭이
    아니라 고정·탭 위치·여러 행은 뺐다.
- **활성 편집기(메인 창 안은 초점)**: "활성 편집기" 규칙(`getActiveDocument`)의 별도 창 자리를 칸(`activeQueryPane`: 별도 창의 칸 또는 오른쪽 칸)으로 넓혔다.
  한 창 안의 두 칸에는 창 활성 이벤트가 없으므로 키보드 초점으로 정한다(`MainFrame.focusListener`, 영구 초점 주인): 초점이 오른쪽 칸 안으로 가면 오른쪽, 왼쪽 문서
  영역(탭, Results 카드) 안으로 가면 선택한 탭, 도구 창·Agent 입력·대화상자로 가면 그대로(마지막으로 일하던 곳이 남음). 메인 창이 다시 활성이 되면 메인 창
  안에서 마지막으로 일한 쪽으로 돌아간다(`mainWindowPane`, 전에는 늘 탭). Query 메뉴와 단축키(F5, Ctrl+Enter 등), Find, Outline, Link with Editor, Agent,
  Query Library, 비교의 처음 값이 이 규칙을 따른다.
  - 도구 막대: 메인 창의 SQL Editor 도구 막대가 이 활성 쪽의 쿼리 창을 보이고 그 창에 적용된다(앱 변경 #208, 아래 "도구 막대"). #200에서는 오른쪽 칸에 자기 도구
    막대가 있었고 메인 도구 막대는 늘 왼쪽 선택한 탭의 것이라, 누르면 그 쪽을 활성으로 하고 초점이 다른 쪽에 있었으면 그 쪽 편집기로 옮겼다.
  - 오른쪽 칸이 활성일 때 왼쪽에 탭이 열리면(New Query, 파일 열기, DDL 보기, 닫은 탭 다시 열기) 왼쪽이 활성이 된다(별도 창이 활성일 때 메인 창이 앞으로 오는
    것과 같은 자리, `MainFrame.showDocumentTabs`). 이미 열린 세부 정보·다이어그램·디자이너·작업 모니터·도구 문서를 다시 보일 때도 같다(2026-12-05, 앱 변경 247). 탭의 쿼리 창을 보일 때(모두 저장·끝내기의 저장, 이미 연 파일 열기 등)와 모두 저장·끝내기가 디자이너 탭을 고를 때도 같다(2026-12-05, 앱 변경 253, 위 "별도 창에서 탭을 보일 때"). Window 메뉴에서 탭을 고르면 왼쪽, 오른쪽 칸 항목을 고르면 오른쪽에 초점이 간다. 오른쪽 칸이 닫히거나 빠질 때 초점이 그 안에 있었으면 왼쪽
    선택한 탭의 편집기로 준다(초점 순환의 다음 컴포넌트, 도구 막대 콤보로 가지 않게).
  - 활성 쪽을 따로 표시하지는 않았다: 초점이 있는 편집기의 캐럿, 그 쪽 탭 줄의 선택 표시, 메인 도구 막대의 DB 콤보(그 쪽 쿼리 창의 것)로 보인다.
- **도구 막대(2026-12-02, 앱 변경 #208)**: 사용자 요청 "창 분할 기능에서 상단의 기능아이콘은 제거한다. 메인 기능 아이콘은 커서가 있는 쿼리창에 적용되도록
  변경하라". 오른쪽 칸에는 도구 막대가 없고, 메인 창의 SQL Editor 도구 막대(연결 변경, DB 콤보, 실행, 중지, 계획, 커밋·롤백·커밋 방식, 편집 명령, 비교, 기록)가
  키보드 초점이 있는 쪽(오른쪽 칸 또는 왼쪽 선택한 탭)의 쿼리 창을 보이고 그 창에 적용된다. 초점이 도구 창·Agent 입력·대화상자로 가면 마지막으로 일한 쪽을 그대로
  보인다. 나누지 않으면 전처럼 선택한 탭이다. 별도 창은 다른 창이라 자기 도구 막대를 그대로 둔다.
  - 구조: 메인 도구 막대의 쿼리 창은 `MainFrame#getMainWindowEditor`(`mainWindowPane`이 있으면 그 칸의 것, 아니면 선택한 탭) 한 곳이다. 막대에 끼우는 쿼리
    창(DB 콤보, 편집 명령의 대상)은 활성 문서가 바뀔 때(`activeDocumentChanged`: 탭 선택, 초점이 쪽을 옮김, 메인 창 활성) 정하고, 켜짐·선택·커밋 방식은
    `updateQueryActions`가 같은 쿼리 창에서 정한다. 막대 단추는 누르면 먼저 그 쪽을 활성 편집기로 하고(`setActiveQueryPane(mainWindowPane)`: 별도 창이 활성이던
    순간의 클릭도 메인 창의 쪽으로) Query 메뉴 동작을 부른다. 초점은 옮기지 않는다(막대가 이미 초점이 있던 쪽의 것). 오른쪽 칸이 빠질 때 다른 창이 활성이어도
    막대가 빠진 칸의 쿼리 창을 들고 있지 않게 `removeRightPane`이 활성 문서 갱신을 부른다.
  - `QueryWindowPane`의 도구 막대는 이제 별도 창만 넘긴다(메인 창 오른쪽 칸은 null). 오른쪽 칸 도구 막대의 동작 사본을 만들던 `moveToRight`의
    `createSqlEditorToolBar` 호출을 지웠다.
  - DB 콤보는 쿼리 창마다의 것이라 고르면 그 쿼리 창의 세션만 옮긴다. 다른 쪽 창의 세션은 그대로다.
  - 확인(2026-12-02, 한국어, 150 %·100 %, 어두운·밝은 테마, 앱 안 시험 에이전트, 시험 VM PostgreSQL 17·MariaDB 11.8): 우측 표시 직후(초점 오른쪽) 막대는
    오른쪽 MA 창(DB 콤보도 그 창의 것), 초점 왼쪽 → 왼쪽 PG 창, 개체 탐색기로 초점 → 오른쪽 그대로, 오른쪽 칸의 도구 막대 없음. 초점 오른쪽에서 막대의 실행 →
    MA 문장만, 예상 계획 → MA의 EXPLAIN만, 서식 → 오른쪽 글만 바뀜, 커밋 방식 → 오른쪽만 수동 커밋, 다시 자동. 초점 왼쪽에서 `pg_sleep(8)` 실행 중 막대 → 중지만
    켜짐, 중지 → 왼쪽 취소, 오른쪽 막대 상태 그대로. 오른쪽에서 DB 콤보로 information_schema → `use information_schema`가 MA 창 세션에만, 오른쪽 `DATABASE()` =
    information_schema, 왼쪽 `current_database()` = postgres. 수동 커밋 두 창(서로 다른 세션)에 임시 테이블 INSERT로 트랜잭션을 연 뒤 초점 왼쪽에서 롤백 → 왼쪽만
    끝남, 초점 오른쪽에서 커밋 → 오른쪽만 끝남. 기록 단추 → 쿼리 기록 창. 우측 표시 해제 뒤 막대는 선택한 탭. 시험 개체는 세션 임시 테이블뿐(세션이 끝나면 없어짐).
    확인 못 함: 실제 마우스·키보드와 실제 창 초점(합성 이벤트), macOS. 회귀 테스트는 실행하지 않았다.
- **목록과 다른 명령**: 별도 창 목록(`getSeparateEditors`)을 그릇 목록(`getQueryPanes`: 오른쪽 칸, 그다음 별도 창)으로 넓혀 오른쪽 칸의 쿼리 창이 끝내기 질문,
  모두 저장, 저장 여부, 다시 시작 후 복원, 연결 변경 알림, Agent 편집기 도구, Scripts, Query Library, Window 메뉴(탭 뒤 구분선 다음), 비교 목록에 들어간다.
  "별도 창이 아니면 탭" 분기를 칸 기준으로 고쳤다: `showQueryWindow`(오른쪽 칸은 이미 보임), `showResultsCard`(결과가 늘 보이는 칸은 숨김 표시만 지움),
  `executionStateChanged`(칸의 도구 막대), `titleChanged`(칸의 탭 제목), `moveToNewWindow`, `moveToMainWindow`, `closeQueryWindow`, 탭이 열릴 때의
  컨테이너 리스너, `updateQueryActions`의 도구 막대 목록, `saveAll`·`hasModifiedDocuments`.
- **모든 탭 닫기 / 다른 탭 닫기(사용자 결정 2026-12-01)**: 왼쪽 탭(고정 탭 제외)을 왼쪽부터 닫고 그다음 오른쪽 칸의 쿼리 창을 닫는다. 다른 탭 닫기도 같은 규칙으로
  누른 탭만 남긴다(왼쪽 탭에서 고르면 오른쪽 칸도 닫힘, 오른쪽 칸에서 고르면 왼쪽 탭이 모두 닫힘). 하나라도 취소하면 거기서 멈춘다. 별도 창은 전처럼 닫지 않는다.
  각 창의 질문(결과 표 변경, 저장하지 않은 글, 자기 세션의 열린 트랜잭션: 커밋 / 롤백 / 취소)은 탭 닫기와 같은 `closeQueryWindow`다.
- **다시 시작**: 나누기는 유지하지 않는다. 오른쪽 칸의 쿼리 창은 별도 창처럼 저장되고(탭 다음) 복원하면 탭으로 돌아온다([swing-query-window-recovery.md](swing-query-window-recovery.md)).
- **넣지 않은 것(검토의 나중 단계)**: 오른쪽 칸에 탭 여럿, 끌어서 나누기, 위아래 나누기, 다시 시작 후 나누기 유지, 쿼리 창이 아닌 탭을 오른쪽에. 탭 줄 밖으로
  끌어 놓으면 전처럼 새 창이 열린다(오른쪽 칸 위에 놓아도).
- **바뀐 파일**: `QueryWindowPane.java`(새 파일), `QueryWindowFrame.java`, `MainFrame.java`, `DocumentTabMenu.java`, `internal/DocumentTabMessages*`(새 문구 둘).
  `ui.swing` 번들 하나다. 같은 클래스 계층 문제로 `QueryWindowPane`은 `MainFrame.CanvasPanel`을 상속하지 않고(메인 창이 칸의 Host를 구현해 순환 상속이 됨)
  투명하며, 별도 창이 캔버스 패널에 담는다.
- **확인(2026-12-01, 한국어, 150 %·100 %(`-Dsun.java2d.uiScale`), 어두운·밝은 테마, 앱 안 시험 에이전트가 만든 이벤트(OS 입력 아님), 시험 VM PostgreSQL 17·MariaDB 11.8,
  시험 개체 `chr_200_a` 데이터베이스는 끝에 지우고 `pg_database`·`information_schema.SCHEMATA` 0건 확인)**: 탭 메뉴(쿼리 창 탭에 우측 표시) → 오른쪽 칸(같은 객체·
  같은 세션, Query Manager 문장 0), 왼쪽 PostgreSQL·오른쪽 MariaDB 동시에 실행해 두 결과가 나란히(그리드 시작 높이 같음), 도구 막대가 칸마다 자기 상태(오른쪽만 실행 중
  Stop, 오른쪽만 수동 커밋 Commit·Roll Back). 초점: 오른쪽 편집기 Ctrl+Enter·F5 → 오른쪽만, 왼쪽 편집기 → 왼쪽만, 활성이 아닌 쪽 편집기로 보낸 키·개체 탐색기의
  F5 → 문장 0, 오른쪽 도구 막대 실행(초점이 왼쪽) → 오른쪽 실행·초점 오른쪽, 메인 도구 막대 실행(초점이 오른쪽) → 왼쪽, 메인 창 다시 활성 → 마지막 쪽, Window 메뉴로
  탭 → 왼쪽. 우측 표시 해제·다시 우측 표시·새 창으로 이동·주 창으로 이동·자리 바꾸기·왼쪽 탭 줄로 끌기 동안 같은 객체·같은 실행 문맥, 열린 트랜잭션 유지, 문장 0.
  `pg_sleep(6)` 실행 중 해제·다시 표시 → 실행이 이어져 결과가 옴. 수동 커밋 INSERT 뒤 오른쪽 칸 닫기 → 저장 질문 → 트랜잭션 질문(커밋 / 롤백 / 취소), 취소하면
  칸과 트랜잭션이 남음, 롤백으로 닫음(서버에서 행 0, 열린 트랜잭션 0). 고정 탭 → 고정 풀림. 다른 탭 닫기(왼쪽 탭에서 → 오른쪽 칸까지, 오른쪽에서 → 왼쪽 탭 모두),
  모든 탭 닫기(오른쪽 칸에서 → 전부). Window 메뉴·비교 켜짐·모두 저장 켜짐·Agent 창 목록에 오른쪽 칸. 끝내기 → 한 질문에 두 창 → 다시 시작 → 복원 → 둘 다 탭.
  확인 못 함: 실제 마우스·키보드와 실제 창 초점(초점은 포커스 관리자에 합성 이벤트로 줌), macOS. 회귀 테스트는 실행하지 않았다.

### F5 (SSMS)

트리에 초점이 있으면 F5 = 새로 고침, 그 밖에서는 F5 = 실행이다. 트리의 키 바인딩(초점 컴포넌트)이 메인 창 Query 메뉴의 F5 단축키(창 전체)보다 먼저 처리되는 Swing 순서를 쓴다.
Object Explorer 오른쪽 클릭 메뉴의 Refresh에 F5를 보인다.

### 쿼리 상태 줄 (SSMS)

- `QueryStatusLine`: 상태 아이콘 16 + 문구 │ 서버 │ 사용자 │ DB/스키마 │ 경과 시간 │ 행 수. 높이 28, 위 1px 선, 글자 `text.secondary`, 칸 사이 1px 구분선.
  상태 아이콘은 실행 전 연결 아이콘(연결되어 있으면 초록 상태 점), 실행 중 ▶, 성공 체크, 오류, 취소 경고다.
- 서버는 호스트[:포트], 파일 DB는 파일 이름이고, 도구 설명에 전체 URL·경로와 DB 제품 버전(SSMS의 "서버 (버전)")을 둔다. 사용자는 연결의 사용자 이름, DB/스키마는 편집기 도구 막대의 기본 DB/스키마 콤보 값이다. 빈 칸은 숨긴다.
- 위치: SSMS처럼 쿼리 창 맨 아래 = Results 카드의 아래쪽. Results를 숨기면(Ctrl+R) 문서 카드의 아래쪽(편집기 아래)으로 옮긴다(2026-11-08부터 메인 창 상태 표시줄, "상태 표시줄의 쿼리 창 칸"). 빈 문서 영역(예전 시작 탭)·DDL 탭에는 없다.
  상태 줄은 편집기마다 있고 메인 창이 활성 편집기의 것을 끼운다(결과 탭과 같은 방식, 탭에서 빠져 있던 동안의 테마 전환을 끼울 때 맞춤).

### Properties (SSMS 속성 그리드)

- 머리말 아래 도구 막대: 분류별·이름순 아이콘 토글(새 아이콘 `categorized`, `sort-alpha`). 열 머리글 없는 이름 | 값 두 열, 행 24.
- 분류 줄: 셰브런 + semibold 이름, 바탕 `Chromite.PropertyGrid.categoryBackground`(카드 바탕 위의 띠). 누르기, ←/→, Enter로 접고 편다. 분류 아래 속성 이름은 분류 이름 위치에 맞춰 들여 쓴다.
  분류 없는 속성은 SWT 속성 보기처럼 제목 없이 맨 앞이다.
- 가로선 `grid.lineSubtle`, 이름과 값 사이 1px `border.subtle`(속성 줄만). 아래 설명 칸: 고른 속성의 이름과 `DBPPropertyDescriptor.getDescription()`.
- 읽기 전용 그대로. 접은 분류와 정렬 방식은 실행 중에 기억한다.

### 자동완성 목록

- 행 24(고정 높이라 목록이 제안마다 렌더러 높이를 묻지 않음), 아이콘 16과 이름 사이 6, 오른쪽 형식·테이블 글자 `text.secondary`, 최대 12행, 폭은 내용에 맞추고 280~640.
- 선택은 테마 목록 선택과 같은 둥근 사각형(arc 8, 좌우 4)이고 글자색을 바꾸지 않는다. 목록은 초점을 갖지 않으므로(편집기가 초점 유지) 초점 있는 선택색을 테마에서 직접 읽는다.

### 스크롤바

`ChromiteScrollBarUI`(FlatLaf `FlatScrollBarUI` 상속, Look and Feel의 `ScrollBarUI`로 등록): 트랙은 스크롤하는 내용의 바탕색으로 칠해 보이지 않고, 막대는 폭 11 안의 둥근 7,
마우스를 스크롤바에 올리면 9로 넓어진다. 막대 색은 Islands `ScrollBar.thumbColor` `#80808059`, 마우스 올림 `#8080808C`(라이트도 같은 값).

### 확인 (2026-11-06)

- 빌드: `-Pproduct-chromite-swt,product-chromite-swing` BUILD SUCCESS. Swing 제품의 `plugins/`에 `swt`·`jface`·`org.eclipse.ui`·`e4.ui` 번들 0개.
- 실행(작업 공간 사본, Windows 11, 150%, in-process JVM):
  - 그리드 머리글 라이트·다크: `AlbumId` 머리글 전체 보임, 행 번호 5를 눌러도 가로 스크롤 막대가 왼쪽 그대로.
  - 메뉴(팝업은 별도 창으로 캡처), Options: 테마 Dark·최대 행 500으로 OK →
    창이 다크로 바뀌고 설정 파일에 `ui.theme=DARK`, `resultset.maxrows=500`.
  - 탭: 마우스를 올린 탭에만 ×와 옅은 알약, 도구 설명에 경로·연결·`SQLite 3.54.1`. 가운데 단추로 두 번째 탭이 닫힘.
  - F5: 사본 DB에 다른 프로그램(sqlite3)으로 테이블을 하나 만든 뒤 트리의 테이블 폴더에서 F5 → 다시 읽어 `테이블 14`와 `P1RefreshCheck`가 보임, 쿼리는 실행되지 않음.
  - 쿼리 상태 줄: 체크 아이콘, `Query executed successfully.` │ `chinook-copy.db` │ 시간 │ `39 rows`(SQLite라 사용자·DB 칸은 숨김).
  - Properties: 연결 노드의 Driver·Server 분류, Driver 접기, 고른 속성의 설명 칸.
  - 자동완성, 찾기·바꾸기(`ar.Name` 찾기, 끝에서 처음으로 이어 찾기).
- 회귀 테스트는 실행하지 않았다(요청 없음). 영향받을 수 있는 기능: 결과 그리드 열 너비·행 번호 클릭, 메뉴 단축키(Ctrl+Z/Y/X/C/V/A가 초점 컴포넌트에서 처리되지 않을 때),
  편집기 Ctrl+H(이제 바꾸기), Object Explorer F5, 상태 줄 위치(Results 숨김·보임), Properties 키 조작, 자동완성 목록 모양, 모든 스크롤 영역.

### 남긴 것

- 주 상태 표시줄 오른쪽 위젯(Ln/Col, 인코딩, 줄바꿈), 연결별 상태 줄 색(SSMS), 상태 줄의 사용자 spid.
- 자동완성 맞는 글자 강조(`completion.match`), 팝업 창 둥근 모서리(자동완성은 `JWindow`라 Windows 11 둥근 창이 아님).
- Properties 열 경계 끌기, 이름순·접힌 분류의 저장(지금은 실행 중에만 기억).
- ~~Options의 다른 설정(편집기 글꼴 등)은 설정 자체가 아직 없어 넣지 않았다.~~ 2026-11-06 Editor·Editor Colors 탭("편집기 글꼴과 SQL 색").

## 편집기 글꼴과 SQL 색 (2026-11-06)

사용자 결정에 따라 SQL 편집기 글꼴을 Cascadia Mono 13(번들)으로, 구문 색을 SSMS 기본 색으로 바꾸고, 둘 다 Tools > Options에서 바꿀 수 있게 했다.
결정, 색값, 근거, 라이선스는 [design-spec.md](design-spec.md) "SQL 구문 색"과 "적용 현황 — 편집기 글꼴과 SQL 색"에 있다.

| 파일 | 바뀐 것 |
|---|---|
| `EditorFont`(새 파일) | 편집기 글꼴: 번들 Cascadia Mono 지연 등록, 저장한 글꼴 → Cascadia Mono → JetBrains Mono 대체, 합성 글꼴(한글 대체), 고정폭 글꼴 목록, 설정 저장 |
| `EditorColors`(새 파일) | 편집기 색 항목 14개(토큰 9, 편집기 5), 테마 XML 기본값 + 바꾼 항목만 저장, 테마 XML에 덮어쓰기 |
| `SqlTokenClassifier`(새 파일) | RSTA SQL 토크나이저 결과를 방언(키워드·함수·자료형)과 SSMS 규칙(논리 연산자, 날짜 부분, `N'…'`, 변수, 문장 부호)으로 고침. 텍스트 영역마다 `TokenMakerFactory` |
| `SqlEditorPanel` | `SqlTextArea`: 토큰 분류기 설치, 연결 방언 반영(`setDataSourceContainer`, `refreshSchemas`에서), 색·글꼴 적용(`applyTheme`), 열린 모든 편집기에 적용(`applyThemeToAll`) |
| `SqlEditorLight.xml`, `SqlEditorDark.xml` | SSMS 토큰 색(숫자 연두색, 주석 기울임) |
| `OptionsDialog` | General·Editor·Editor Colors 탭, 미리 보기 |
| `ChromiteTheme` | Look and Feel 설치 전에 편집기 글꼴 등록 |
| `DdlViewerPanel`, `MainFrame`, `ObjectExplorerPanel` | View DDL이 객체의 연결을 넘겨 DDL 탭도 그 방언으로 강조 |
| `fonts/cascadia-mono/*`(새 파일), `build.properties`, `NOTICE` | Cascadia Mono 정적 TTF 4개와 OFL, 번들에 포함 |

### 확인 (2026-11-06)

Windows 11, 화면 배율 150%, JBR 25, 작업 공간 사본(연결 `Chinook Copy (SQLite)`), 창만 캡처.

- 시작 로그: `SQL editor font: Cascadia Mono 13 (font Cascadia Mono Regular, requested Cascadia Mono)`.
- 예문(`SELECT a.AlbumId, COUNT(*) AS cnt, UPPER(a.Title) -- 한글 주석` / `FROM Album a` / `WHERE a.Title LIKE N'%한글%' AND a.AlbumId > 42.5` / `GROUP BY a.AlbumId;`)을
  붙여 넣고 글자 픽셀의 가장 많은 색을 읽었다:

  | 토큰 | Light | Dark |
  |---|---|---|
  | `SELECT` | `#0000FF` | `#569CD6` |
  | `COUNT`, `UPPER` | `#FF00FF` | `#D48CF5` |
  | `N'%한글%'` | `#FF0000` | `#F07068` |
  | `42.5` | `#669900` | `#B5E853` |
  | `-- 한글 주석`(기울임) | `#008000` | `#57A64A` |
  | `LIKE`, `AND`, `,` | `#808080` | `#B4B4B4` |
  | `AlbumId` | `#000000` | `#DCDCDC` |

  한글은 □ 없이 맑은 고딕으로 보이고, 한글이 있는 1·3행과 없는 2·4행의 줄 간격이 같다(27px, 150%).
- 사용자 SSMS 사진의 문장을 다크 편집기에 넣어 나란히 비교: 키워드·연산자 단어·문자열·`DATEDIFF(SECOND, …)`·숫자 색이 사진과 같은 분류로 칠해진다.
  다른 점: 사진에서 파란 `NOLOCK`(테이블 힌트)은 SQLite 연결의 방언에 없는 단어라 글자색이다.
- Options: Editor 탭의 글꼴 목록에서 Lucida Sans Typewriter를
  고르면 미리 보기가 바로 바뀐다(취소함). Editor Colors에서 Keyword를 Bold로 하고 OK → 열린 편집기의 키워드가 바로 굵게 바뀌고
  설정 파일에 `sqlEditor.color.dark.keyword=569cd6,bold`만 저장됨. Reset to Defaults + OK → 그 키가 지워짐. Options에서 테마를 Light로 바꾸면 편집기 색도 라이트 값으로 바뀐다.
- 빌드: `-Pproduct-chromite-swt,product-chromite-swing` BUILD SUCCESS, Swing 제품 `plugins/`에 `swt`·`jface`·`org.eclipse.ui`·`e4.ui` 번들 0개, 번들 jar에 `fonts/cascadia-mono/*` 포함.
- 확인하지 못한 것: macOS(Cascadia Mono 등록, Apple SD Gothic Neo 대체), Windows 10(운영체제 Cascadia Mono 없음 → 번들 글꼴 등록 경로), DDL 탭의 방언 강조(화면 확인 안 함), 연결된 SQL Server 방언.
- 회귀 테스트는 실행하지 않았다(요청 없음). 영향받을 수 있는 기능: SQL 편집기·DDL 탭의 구문 강조와 글꼴, 테마 전환 뒤 편집기 색, Tools > Options(탭 구성), View DDL.
- 범위 밖 관찰: Options에서 라이트로 바꾼 직후 편집기 오른쪽(세로 스크롤 막대 자리)에 다크 바탕 띠가 한 번 남았고, 편집기를 누르니 다시 그려져 사라졌다(원인 미조사).

### 남긴 것

- 표·열·스키마 이름 색(SWT의 의미 분석 색), SSMS의 시스템 테이블·뷰(초록)·시스템 저장 프로시저(적갈색) 색.
- `@set` 같은 클라이언트 명령 색(SWT command), `[이름]`·`"이름"` 구분(지금 `"이름"`은 문자열 색, RSTA 토크나이저 그대로).
- 편집기 줄 간격 1.2(RSTA에 설정 없음), macOS의 Cascadia Mono·한글 대체 확인.

## 도구 막대 (2026-11-06)

사용자 결정("가")에 따라 주 도구 막대와 쿼리 창 도구 막대를 SSMS 배치로 늘렸다. 메뉴로만 갈 수 있던 기능을 단추로 꺼낸 것이고,
새 동작은 Save All 하나다. 나머지 단추는 메뉴와 같은 `Action`이라 켜고 끄기·단축키·동작이 메뉴와 같다.

> 2026-11-07: 쿼리 창 도구 막대는 쿼리 창마다 있지 않고 메인 창 둘째 줄의 SQL Editor 도구 막대가 되었다(사용자 결정). 구성과 단추는 같고,
> 바뀐 것은 아래 "SQL Editor 도구 막대" 절에 있다. 이 절의 쿼리 창 도구 막대 설명·측정은 2026-11-06 당시의 것이다.

### 구성

| 도구 막대 | 순서 (│ = 구분선) |
|---|---|
| 주 도구 막대 (SSMS Standard) | New Query(아이콘 + 글자), New Connection │ Open, Save, **Save All** │ **Undo**, **Redo** │ **Activity Monitor** │ **Registered Servers**, **Object Explorer**, **Query Library**, **Properties** │ **Find** │ Chromite Agent(아이콘 + 글자, 2026-11-12 아래 "Chromite Agent 단추를 단추 묶음의 마지막으로") |
| 쿼리 창 도구 막대 (SSMS SQL Editor) | Execute, Stop │ Estimated Plan, Actual Plan │ 연결 ▾ │ DB/스키마 ▾ │ **Comment**, **Uncomment** │ **Decrease Indent**, **Increase Indent** │ **Format SQL** │ **Query History** (2026-11-08부터 콤보가 맨 앞: "SQL Editor 도구 막대") |

| 단추 | 쓰는 동작 (다시 쓴 것) | 단축키 |
|---|---|---|
| Save All | 새 `MainFrame#saveAll` (File > Save All에도 추가) | Ctrl+Shift+S (SSMS) |
| Undo / Redo / Find | `EditMenu`의 Undo·Redo·Find… 동작(`getUndoAction` 등으로 내줌) | Ctrl+Z / Ctrl+Y / Ctrl+F (macOS ⌘Z / ⇧⌘Z / ⌘F) |
| Activity Monitor | Tools > Activity Monitor를 `Action`으로 바꿔 같이 씀(`openActivityMonitor`) | Ctrl+Alt+A (새로 붙임, SSMS) |
| 도구 창 4개 | `ToolWindow#getToggleAction`(View 메뉴 체크 항목과 같은 동작, `SELECTED_KEY`로 눌린 모양이 따라감) | Ctrl+Alt+G, F8, Ctrl+Alt+T, F4 |
| Comment ~ Format SQL | `SqlTextArea#runCommand`(Edit > Advanced와 같은 `SqlEditCommands`) | (Comment·Uncomment는 키 없음, 토글 Ctrl+/), Shift+Tab, Tab, Ctrl+Shift+F |
| Query History | Query > Query History…와 같은 `MainFrame#openQueryHistory`(`SqlEditorPanel.Host`에 추가) | 없음(메뉴에도 없음) |

도구 설명은 `ToolbarMessages`(영어 + `_ko`)에 있고 끝에 메뉴와 같은 단축키를 적는다(2026-11-12부터 아이콘 단추는 메뉴의 이름과 단축키: "아이콘 단추의 도구 설명"). 아이콘은 생성기로 13개를 새로 만들었고(`save-all`, `undo`, `redo`, `activity-monitor`,
`registered-servers`, `object-explorer`, `properties`, `comment`, `uncomment`, `indent`, `outdent`, `format`, `overflow`), Find·Query Library·Query History는 기존
`search`·`library`·`history`를 쓴다([design-spec.md](design-spec.md) "아이콘 팩").

### 설계 결정

- **Save All**: 고친 쿼리 창은 Save와 같은 `saveEditor`(파일이 없으면 저장 대화상자, Query Library 쿼리는 확장의 저장), 변경이 있는 테이블 디자이너는 디자이너의 Save
  (변경 스크립트 미리 보기)로 저장한다. 저장하는 문서를 앞으로 가져오고(탭이면 별도 창에서 시작해도 메인 창째, 2026-12-05 앱 변경 253), 취소하거나 실패하면 거기서 멈추며(끝내기 때의 저장과 같은 규칙), 끝나면 원래 탭으로 돌아온다.
  결과 표의 저장하지 않은 변경은 문서가 아니라서 넣지 않았다(닫을 때 묻기는 그대로). 고친 문서가 없으면 꺼진다(`titleChanged`, `designerChanged`에서 다시 셈).
- **Undo / Redo**: Edit 메뉴처럼 키보드 초점이 있는 편집기에 적용한다. 도구 막대 단추는 초점을 가져가지 않으므로 누르기 전의 편집기가 대상이다.
  단추가 늘 켜져 보이지 않도록 Undo·Redo의 켜고 끄기를 실행 취소 기록(`canUndo`/`canRedo`)에 맞췄다. 초점 편집기의 문서 변경을 듣고 다음 이벤트에서 다시 정한다
  (실행 취소 관리자는 문서 이벤트 뒤에 기록을 바꾸기 때문). 메뉴 단축키도 같은 상태를 따르지만 편집기가 Ctrl+Z/Ctrl+Y를 직접 받으므로 동작은 같다.
- **Activity Monitor**: Object Explorer에서 고른 연결, 없으면 활성 쿼리 창의 연결(`getCurrentConnection`). 둘 다 없으면 단추와 Tools 메뉴 항목이 꺼지고
  도구 설명이 "개체 탐색기에서 연결을 선택하거나…"로 바뀐다. Object Explorer 선택 이벤트(생성자 인자의 선택 리스너)와 활성 문서·연결 변경에서 다시 정한다.
  Locks 메뉴 항목은 이전처럼 안내 메시지를 띄운다.
- **넘침(`OverflowToolBar`)**: JToolBar 기본 배치는 넘치는 단추를 오른쪽에서 잘라 누를 수 없었다. 새 배치 관리자가 먼저 줄일 수 있다고 표시한 컴포넌트
  (쿼리 창의 연결·DB 콤보, 최소 100·100)를 기본 폭과의 차이에 비례해 줄이고, 그래도 넘치는 뒤쪽 단추는 크기 0으로 두고 오른쪽 끝 » 단추의 메뉴로 보인다(아이콘·이름,
  켜고 끄는 단추는 체크 항목, 꺼진 단추는 꺼진 항목). 넘친 자리 바로 앞의 구분선은 그리지 않는다. 배치 중에 보임 상태를 바꾸면 배치가 반복될 수 있어 크기 0으로 숨긴다.
  주 도구 막대는 1280px·150%(논리 폭 853)에서도 다 들어가므로 넘침은 그보다 좁을 때만 생긴다. 글자는 New Query만 보인다(SSMS).
- **높이**: 쿼리 창 도구 막대는 `size.toolbar.editor` 36(콤보 28 + 위아래 4), 주 도구 막대는 `size.toolbar.main` 36 그대로다. 새 배치 관리자도 높이는 가장 큰 컴포넌트로 정한다.
- **Increase Indent**: 기존 Edit > Advanced와 같이 RSyntaxTextArea의 Tab 동작이라, 선택이 없으면 커서 자리에 탭을 넣는다(여러 줄 선택은 줄마다 들여씀). 메뉴와 같게 두었다.

### 바뀐 파일

| 파일 | 바뀐 것 |
|---|---|
| `OverflowToolBar`(새 파일) | 줄일 수 있는 콤보와 넘침 메뉴가 있는 가로 도구 막대 |
| `internal/ToolbarMessages`(새 파일) + `.properties`, `_ko.properties` | 도구 설명, Save All, 편집 명령 이름, 넘침 단추 |
| `MainFrame` | 주 도구 막대 구성, Save All(메뉴·단축키), Activity Monitor 동작·켜고 끄기, Query History 진입점(`openQueryHistory`) |
| `EditMenu` | Undo·Redo·Find 동작을 내줌, Undo·Redo를 실행 취소 기록에 맞춰 켜고 끔 |
| `SqlEditorPanel` | 쿼리 창 도구 막대 단추, `Host#openQueryHistory`, 콤보 최소 폭 |
| `tools/branding/gen_ui_icons.py`, `icons/ui/**` | 아이콘 13개 × 2팩 × 2테마 |
| `ChromiteDarkLaf.properties` | `ToggleButton.toolbar.selectedBackground = #ffffff29`(눌린 단추와 같은 값). FlatLaf 기본값 `#2A2C2F`는 캔버스 `#26282C`·패널 `#2B2D30`과 거의 같아 눌린 도구 창 단추(기존 Properties의 범주별·Actual Plan도)가 안 보였다 |

### 확인 (2026-11-06)

Windows 11, 150%, JBR 25(`-vm …\bin\server\jvm.dll`), 개인 작업 공간, SQL Server 2022 테스트 DB `chr_toolbars`.
EDT 에이전트로 단추를 누르고(`doClick`) 결과를 읽었다.

- 처음(연결 없음): Activity Monitor 꺼짐, 도구 설명 = 이유. Save·Save All·Undo·Redo·Find 꺼짐. 보이는 도구 창 3개의 단추가 눌린 모양.
- Activity Monitor: Object Explorer에서 `TB MSSQL`을 고른 뒤 켜지고, 누르면 "작업 모니터 - TB MSSQL" 탭(프로세스·잠금)이 열림. Ctrl+Alt+A는 열린 탭을 앞으로.
- Save All: 새 쿼리 창 2개에 글을 넣고 누르면 저장 대화상자가 차례로 2번 → `q1.sql`, `q2.sql`이 디스크에 생기고 탭 제목의 `*`가 없어지며 Save All이 꺼짐.
  두 파일을 다시 고치고 누르면 대화상자 없이 둘 다 저장(파일 내용 확인). 원래 선택한 탭으로 돌아옴. Ctrl+Shift+S도 저장.
- Undo/Redo: 편집기에 `\nWHERE id = 1`을 넣고 Undo → 글이 없어짐, Redo → 다시 생김.
- Comment/Uncomment: 두 줄 선택 → `--SELECT…`/`--WHERE…` → 원래대로. Increase/Decrease Indent: 두 줄 앞에 탭 → 원래대로. Format SQL(선택 없음): 문서 전체가
  `SELECT\n    *\nFROM\n    dbo.items\nWHERE\n    id = 1`로 바뀜.
- Query History: "쿼리 기록" 창이 열림. Find: "찾기" 창이 열림.
- 도구 창 단추 4개: 누를 때마다 Object Explorer·Registered Servers·Query Library·Properties가 숨었다 나타나고, 단추의 눌린 모양이 따라감.
- 넘침: 1920px(논리 1280)에서 주 도구 막대는 460(영어 487)만 써서 넘침 없음.
  1280px(논리 853)에서도 주 도구 막대는 839 안에 다 들어감(잘림 없음). 600px까지 좁히면 뒤쪽 4개(개체 탐색기·쿼리 라이브러리·속성·찾기)가 » 메뉴로 감.
  쿼리 창 도구 막대(기본 배치: Registered Servers·Object Explorer와 Properties가 열린 상태): 1920px에서 642 폭이라 콤보가 최소(100·100)로 줄고, 한국어는 모두 보이며
  영어는 글자가 길어 Format SQL·Query History가 » 메뉴로 감. 1280px에서는 215 폭이라 Execute·Stop·Estimated Plan 뒤가 모두 » 메뉴(Actual Plan ~ Query History)로 가고,
  연결·DB 콤보는 메뉴에 넣을 수 없어 보이지 않는다(도구 창을 닫으면 다시 보임).
- 다크 테마에서 눌린 도구 창 단추 바탕이 `#494B4E`로 보임(바꾸기 전 `#2A2C2F`, 캔버스 `#26282C`).
- 회귀 테스트는 실행하지 않았다(요청 없음). 영향받을 수 있는 기능: Edit 메뉴 Undo/Redo의 켜고 끄기, Tools > Activity Monitor, File 메뉴, 쿼리 창 도구 막대 배치.

### Chromite Agent 단추를 오른쪽 끝으로 (2026-11-08, 앱 변경 #6)

> 2026-11-12 바뀜(앱 변경 #53): 사용자 뜻은 창 오른쪽 끝이 아니라 단추 묶음의 마지막이었다. 아래 "Chromite Agent 단추를 단추 묶음의 마지막으로".
> 이 절의 오른쪽 끝 정렬(`OverflowToolBar.setTrailing`)은 삭제했다.

사용자 요청(2026-11-08): "맨 위 단축 아이콘 중 Chromite Agent 아이콘을 가장 우측에 배치하고 아이콘과 글자를 함께 나타내라".
"가장 우측"은 도구 막대 오른쪽 끝 정렬로 해석했다(남는 공간을 사이에 둠, DataGrip의 AI 단추 자리).

- **자리와 모양:** 주 도구 막대 마지막 단추(Find) 뒤, 남는 공간 다음 오른쪽 끝. 아이콘 `ai-assistant` + 글자 "Chromite Agent"(토글 동작의 이름 = `AiMessages.ai_title`).
  글자 단추 여백은 New Query와 같다(`UiIcons.useToolButtonMargin`, 이번에 `createToolButton`의 여백 코드를 토글 단추도 쓰게 떼어 냄). 도구 창 단추 묶음에서는 빠졌고
  Properties 뒤 구분선 다음이 Find다.
- **그대로인 것:** 도구 창 토글 동작(`ToolWindow#getToggleAction`, 보이면 눌린 모양), 도구 설명 "Chromite Agent (Ctrl+Alt+I)", View 메뉴와 단축키.
- **오른쪽 끝 정렬(`OverflowToolBar.setTrailing`):** 이 배치 관리자는 컴포넌트를 기본 폭으로만 놓으므로 접착 컴포넌트(`Box.createHorizontalGlue`)로 공간을 채울 수 없고,
  넘침 순서도 정할 수 없다. 그래서 컴포넌트에 "오른쪽 끝" 표시를 두고, 배치할 때 그 폭을 오른쪽 끝에 먼저 잡은 뒤 나머지를 왼쪽부터 놓는다.
  폭이 모자라면 나머지 단추가 뒤에서부터 » 메뉴로 넘치고, » 단추는 Agent 단추 바로 왼쪽에 놓인다. 도구 막대가 Agent 단추와 » 단추도 못 담을 만큼 좁으면
  (실제 창에서는 생기지 않는 폭) Agent 단추도 다른 단추처럼 차례대로 놓이고 넘친다.

### Chromite Agent 단추를 단추 묶음의 마지막으로 (2026-11-12, 앱 변경 #53)

사용자 요청(2026-11-11): "가장 우측에 배치하라고 했는데 현재 화면의 우측에 배치되어 있다. 위치를 수정한다". 뜻은 도구 막대 단추들 가운데 맨 마지막(가장 오른쪽 단추)이다.

- **자리:** Find 뒤 구분선 다음, 단추 묶음의 마지막. 남는 공간은 그 뒤(오른쪽)에 남는다. 아이콘 + 글자, 토글 동작, 도구 설명 "Chromite Agent (Ctrl+Alt+I)", 단축키는 그대로다.
- **좁은 창:** 다른 단추처럼 뒤에서부터 » 메뉴로 넘친다. 맨 마지막이라 가장 먼저 넘친다(넘침 메뉴 항목은 체크 표시가 있는 "Chromite Agent").
- **삭제:** 오른쪽 끝 정렬만을 위해 넣은 `OverflowToolBar.setTrailing`, 그 표시 키(`chromite.toolBar.trailing`)와 배치 코드. 다른 곳에서 쓰지 않았다(검색으로 확인).
  » 단추 자리는 #6 전처럼 도구 막대 오른쪽 끝이다.
- **확인(2026-11-12, 150%·100%, 테스트 에이전트):** 1280px 창에서 Find(x 394) 뒤 구분선(x 420) 다음 Agent 단추(x 427, 폭 114), 그 뒤는 빈 공간.
  창 폭 420에서 Properties·Find·Agent가 » 메뉴로 넘침(폭 0).

## SQL Editor 도구 막대 (2026-11-07)

사용자 결정(2026-11-07): 메인 창 위의 도구 막대를 SSMS처럼 **두 줄**로 한다. 1줄은 지금의 Standard 도구 막대(그대로), 2줄은 **활성 쿼리 창**에 적용하는
SQL Editor 도구 막대다. 쿼리 창마다 있던 도구 막대는 없앴다(편집기가 한 줄 높아지고 단추가 늘 같은 자리에 있다).

### 구성과 동작

| 2줄 (│ = 구분선) | 연결 변경(2026-11-12 #74부터, 그 전에는 서버 표시, 처음에는 연결 ▾) │ DB/스키마 ▾ │ Execute(아이콘 + 글자), Stop │ Estimated Plan, Actual Plan(아이콘 + 글자, 토글) │ Commit, Roll Back, 커밋 방식 │ Comment, Uncomment │ Decrease Indent, Increase Indent │ Format SQL, 비교(2026-11-12 #105, [text-compare.md](text-compare.md)) │ Query History |
|---|---|

(2026-11-08 순서: 콤보가 맨 앞이다. 아래 "콤보를 맨 앞으로, 연결 콤보 220" 참고. Commit·Roll Back·커밋 방식은 [transactions.md](transactions.md).)

- **활성 쿼리 창을 따름:** 문서 탭을 바꾸면 2줄에 그 쿼리 창의 DB 콤보가 끼워지고(연결 변경 단추는 늘 같은 자리), 단추 상태(실행 중이면 Execute 꺼짐·Stop 켜짐, 예상 계획 중이면 계획 꺼짐,
  Actual Plan 눌림)가 그 창의 것으로 바뀐다. Actual Plan은 쿼리 창마다 기억한다(이전과 같음).
  창의 연결이 실제 계획을 주지 않으면(SQL Server·Oracle·Altibase 밖, 연결된 뒤 판단) Actual Plan은 꺼지고 도구 설명이 이유를 말한다
  ([swing-sql-editor-plus.md](swing-sql-editor-plus.md) "실제 계획 토글을 Altibase·Oracle로").
- **쿼리 창이 아닐 때:** 활성 문서가 테이블 디자이너·ER 다이어그램·도구 문서·DDL 탭이거나 문서가 없으면 2줄은 보인 채 모든 컨트롤이 꺼진다(SSMS).
  비교 단추만은 활성 창이 아니라 글이 있는 열린 창 수(둘 이상이면 켜짐)를 따른다.
  DB 콤보 자리에는 같은 폭의 빈 콤보(꺼짐)를 두어 막대가 움직이지 않는다(2026-11-12 #74까지는 서버 표시 자리의 빈 칸도).
- **단축키:** 그대로다. F5(Execute), Alt+Break(Stop), Ctrl+L(예상 계획), Ctrl+M(실제 계획, macOS ⇧⌘M)은 Query 메뉴 단축키이고, 2줄 단추는 같은 메뉴 동작을
  그 막대 창의 쿼리 창에 실행하는 사본이다(2026-11-23 #175, "쿼리 창을 별도 창으로"의 "활성 편집기" 규칙).
  편집 명령의 키(Ctrl+/ 주석 토글 등)는 편집 영역이 직접 받는다.
- **좁은 창:** 두 줄 모두 `OverflowToolBar`다. 폭이 모자라면 2줄의 콤보가 먼저 줄고(최소 100·100), 그래도 넘치는 뒤쪽 단추는 오른쪽 끝 » 메뉴로 간다.
  콤보는 메뉴에 넣을 수 없어 넘치면 보이지 않는다(창을 넓히면 다시 보임).
- **크기·모양:** 두 줄 모두 캔버스 위 투명 도구 막대(주 도구 막대 모양)이고 높이는 밀도 B 32다. 1줄은 `size.toolbar.main`(단추 24 + 위아래 4),
  2줄은 28px 콤보가 들어가는 `size.toolbar.editor`(콤보 28 + 위아래 2)를 쓴다. 같은 여백을 쓰면 2줄이 36이 되어 두 줄 높이가 달라진다.

### 설계

- **단추 = Query 메뉴 동작:** Execute·Stop·예상 계획은 `MainFrame`의 Query 메뉴 `Action`, Actual Plan은 Include Actual Execution Plan을 선택 상태가 있는 `Action`
  (`SELECTED_KEY`)으로 바꿔 메뉴 체크 항목과 토글 단추가 같이 쓴다. 켜짐은 `updateQueryActions`가 활성 쿼리 창의 `canExecute`·`canCancel`·`canExplain`으로 정한다.
  쿼리 창 도구 막대에 있던 세밀한 규칙(결과 저장 중·계획 중에는 Execute 끔, Stop을 누른 뒤에는 Stop 끔)이 이제 메뉴에도 적용된다.
  쿼리 창은 상태가 바뀔 때 `Host#executionStateChanged`로 알린다(Stop을 누를 때도).
- **콤보는 쿼리 창의 것:** DB 콤보(2026-11-12 #74까지는 서버 표시, 그 전에는 연결 콤보도)의 상태·리스너·켜짐(실행 중 끔, 스키마를 바꿀 수 없으면 끔)은 창마다의 상태다. 한 쌍을 두고 모델을 바꿔 끼우면
  `SqlEditorPanel`의 콤보 코드를 크게 고쳐야 하므로, 쿼리 창이 콤보를 만들고 가지며 2줄이 활성 창의 콤보를 그 자리에 끼운다(결과 탭·쿼리 상태 줄과 같은 방식).
  2줄 밖에 있던 콤보(비활성 창의 것, 빈 콤보)는 테마 전환을 받지 못했으므로 끼울 때 Look and Feel을 맞춘다(`MainFrame.updateLookAndFeel`).
- **편집 명령·Query History:** 2줄의 동작이다. 그 막대 창의 쿼리 창(메인 창은 선택한 탭)이 없으면 꺼지고, 편집 명령은 그 쿼리 창에 적용된다(2026-11-23 #175부터). 편집 명령은 Edit > Advanced와 같은 `SqlTextArea#runCommand`이고 편집 영역에 초점을 돌려준다.
  Query > Query History… 메뉴는 그대로 쿼리 창이 없어도 열린다.
- **Query Library 쿼리 창:** 머리말(이름·설명·대상)은 도구 막대 아래 대신 편집기 위에 붙는다.

### 바뀐 파일

| 파일 | 바뀐 것 |
|---|---|
| `SqlEditorToolBar`(새 파일) | 2줄: 단추, 활성 창 콤보 끼우기, 빈 콤보, 편집 명령·Query History 동작 |
| `MainFrame` | 두 줄 배치, Include Actual Execution Plan을 `Action`으로, Query 동작 켜짐을 쿼리 창 상태로, 활성 문서가 바뀌면 2줄 갱신, `updateLookAndFeel`을 2줄과 같이 씀 |
| `SqlEditorPanel` | 도구 막대 삭제, 콤보 설정을 `createPickers`로, `getConnectionCombo`·`getSchemaCombo`·`sizePicker`, `canExecute`·`canCancel`·`canExplain`, 실제 계획을 필드로 |
| `OverflowToolBar`, `UiSizes`, `SqlEditorExtension`, `QueryLibraryEditor`, `internal/ToolbarMessages` | 주석(쿼리 창 도구 막대 → SQL Editor 도구 막대) |
| `internal/EditorMessages`(`.properties`, `_ko`) | 쓰지 않게 된 `editor_sql_cancel` 삭제 |

지운 코드(규칙 4): `SqlEditorPanel`의 `createToolBar`, `createCommandButton`, `executeAction`·`cancelAction`·`estimatedPlanAction`, 실제 계획 토글 단추(`actualPlanButton`),
`Host#openQueryHistory`(이제 `MainFrame` 안의 메서드), 문구 `editor_sql_cancel`("Cancel"/"실행 취소", 쿼리 창 Stop 동작의 이름). 아이콘은 모두 2줄이 계속 쓴다.

### 확인 (2026-11-07)

빌드 `-Pproduct-chromite-swing` BUILD SUCCESS, `java tools/jre/BundleJre.java windows-x64`로 번들 JRE를 넣고 `-vm` 없이 실행. Windows 11, 150%, 창 1280×800 논리,
개인 작업 공간, 한국어(OS 기본)와 `-nl en`, 라이트·다크. 시험 DB는 SQL Server 2022와 PostgreSQL 17의 `chr_ssms_two_row_toolbar`.
프로세스 안 EDT 시험 에이전트(OS 입력 없음)로 2줄 단추를 누르고(`doClick`) 상태를 읽었다.

| 경우 | 결과 |
|---|---|
| 문서 없음 | 1줄·2줄 모두 높이 32. 2줄 단추·빈 콤보(260·200) 모두 꺼짐, 막대는 보임(`*-01-no-query`) |
| Object Explorer New Query로 SQL Server·PostgreSQL 쿼리 창 | 2줄 콤보가 활성 창의 것(연결 `TR PG`·스키마 `public` / `TR MSSQL`·DB `chr_ssms_two_row_toolbar`), 단추 켜짐 |
| 탭 바꾸기 | 연결·DB 콤보와 단추 상태가 그 창의 것으로 바뀜 |
| 2줄 Execute(PostgreSQL) | 실행, Results 탭에 결과 |
| SQL Server `WAITFOR DELAY '00:00:20'` 실행 중 | Execute 꺼짐·Stop 켜짐·콤보 꺼짐. PostgreSQL 탭으로 가면 Execute 켜짐·Stop 꺼짐, 돌아오면 다시 실행 중 상태 |
| 2줄 Stop | 취소, Messages 탭, Execute 켜짐·Stop 꺼짐 |
| 2줄 예상 계획 | Execution plan 탭에 계획(Clustered Index Seek) |
| 2줄 Actual Plan | 그 창만 켜짐(다른 탭에서는 꺼짐, 돌아오면 켜짐), 다시 누르면 꺼짐. F5(메뉴 단축키)로 실행 |
| 좁은 창(논리 560) | 2줄 콤보가 최소 100까지 줄고 들여쓰기·Format SQL·Query History가 » 메뉴로. 900에서는 콤보만 줄어듦(248·193) |
| 쿼리 창을 모두 닫음 | 2줄 다시 꺼짐(빈 콤보). 다크에서 빈 콤보도 다크(끼울 때 Look and Feel 맞춤 확인) |
| Results 기본 높이 | 처음 연 쿼리 창의 Results 카드 280(Change A) |

- 연결하는 중에 Stop을 누르면 "'TR MSSQL'에 연결하지 못했습니다 / Connection has been canceled" 오류 대화상자가 뜬다. Stop은 이전 쿼리 창 Cancel과 같은 `SqlEditorPanel#cancel`을 부르므로
  이번 변경과 무관하다(사용자가 취소한 연결을 오류로 보이는 것은 따로 볼 일).
- 회귀 테스트는 실행하지 않았다(요청 없음). 영향받을 수 있는 기능: Query 메뉴 Execute·Cancel·계획의 켜고 끄기, 연결·DB 콤보(연결 바꾸기, 기본 DB 바꾸기),
  Query Library 쿼리 창의 머리말 위치, 좁은 창의 도구 막대 넘침.

### 남긴 것

- 연결·DB 콤보가 넘침 메뉴에 들어가지 않는 것(이전과 같음). 아주 좁은 창에서는 콤보가 보이지 않는다.
- 관찰(이번 범위 밖, 고치지 않음): 문서 탭이 열린 채 테마를 바꾼 뒤 탭을 모두 닫고 새 쿼리 창을 열면 `BasicTabbedPaneUI.getTextViewForTab`에서
  `ArrayIndexOutOfBoundsException`이 나고 문서 탭이 깨진다. `MainFrame`의 문서 탭 `ContainerListener`(`updateDocumentCard`의 `CardLayout.show` → validate)가
  테마 전환으로 다시 등록된 탭 UI의 리스너보다 먼저 불려, UI가 탭 목록을 갱신하기 전에 배치하기 때문으로 보인다. 확인 중 테마는 문서가 없을 때만 바꿔 피했다.
- Actual Plan 토글은 글자 단추라 다른 단추(24)보다 1 높다(25, design-spec "Pretendard와 밀도 B"에 적은 것과 같음). 막대 높이(콤보 28)에는 영향이 없다.
  → 2026-11-12 UI 글꼴 13(앱 변경 #67)부터 Actual Plan·커밋 방식 단추도 도구 단추 여백(`UiIcons.useToolButtonMargin`)을 써서 24다
  (design-spec "적용 현황 — 운영체제 UI 글꼴 13").

### 콤보를 맨 앞으로, 연결 콤보 220 (2026-11-08, 앱 변경 #3)

사용자 요청(2026-11-08): "연결선택 콤보가 1번 DB 스키마 선택이 2번으로 되게 한다", "연결 선택 콤보의 크기를 조금 더 줄인다".

> 2026-11-12: 연결 콤보는 같은 자리·같은 폭(220)의 고를 수 없는 서버 표시로 바뀌었다("쿼리 창은 한 서버의 창"). 아래의 `CONNECTION_PICKER_WIDTH`,
> `emptyConnectionCombo`, `editor_sql_connection_selected_tip`은 지웠다(폭은 `QueryWindowServerIndicator.WIDTH`, 이름 전체는 서버 표시의 도구 설명).
> 같은 날 그 폭 안 오른쪽 끝에 연결 변경 단추가 들어갔다("쿼리 창의 연결 변경"). 그 뒤 서버 표시와 220 폭 자리가 모두 없어지고 연결 변경 단추가
> 막대의 첫 컴포넌트가 됐다("도구 막대는 연결 변경부터").

- **순서:** 연결 ▾ │ DB/스키마 ▾ │ Execute, Stop │ 예상 계획, 실제 계획 │ Commit, Roll Back, 커밋 방식 │ Comment, Uncomment │ Decrease Indent, Increase Indent │
  Format SQL │ Query History. 콤보 뒤의 순서와 구분선은 그대로다(`SqlEditorToolBar` 생성자).
- **연결 콤보 폭:** `SqlEditorPanel.CONNECTION_PICKER_WIDTH` 260 → 220(약 15%, DB/스키마 200보다는 넓게). 빈 콤보(`emptyConnectionCombo`)도 같은 상수라 같이 바뀐다.
- **긴 이름:** 콤보는 폭이 고정이라 긴 이름은 렌더러(JLabel)가 말줄임표로 줄인다. 그래서 두 콤보의 도구 설명에 고른 항목의 전체 이름을 넣었다
  (`editor_sql_connection_selected_tip` "이 쿼리 창의 연결: {0}", `editor_sql_schema_selected_tip`). 고른 것이 없으면 이전 도구 설명이다.
  항목은 `setModel`로 다시 채우므로(항목 이벤트 없음) 선택 이벤트와 `model` 속성 변경, 연결 이름 변경(`connectionChanged`)에서 다시 쓴다.
  DB/스키마 콤보도 같은 원인(고정 폭 200)이라 같이 고쳤다. 펼친 목록은 FlatLaf가 항목 폭에 맞춰 넓히므로 잘리지 않는다(아래 확인).
- **위치로 바꿔 끼우기:** 활성 쿼리 창이 바뀌면 `replace`가 빼낸 콤보의 위치(`getComponentIndex`)에 새 콤보를 넣으므로 순서와 상관없이 맞다(아래 확인).
- **좁은 창:** 배치(`OverflowToolBar`)는 그대로다. 콤보가 먼저 최소 100까지 줄고, 그래도 넘치면 뒤쪽 단추(Query History)부터 » 메뉴로 간다.
  콤보가 앞이라 Execute는 콤보 두 개가 최소 폭이 된 뒤에도 남는다.
- 확인 결과는 "도구 창 도킹"의 "확인 (2026-11-08, 앱 변경 #3·#6·#12)"에 함께 적었다.

## 자동 커밋 상태 (2026-11-07)

사용자 요청(2026-11-07): "AutoCommit이 지금 어떤상태인지 상태표시줄에 표시해준다". 이어서 사용자 결정:
- "상태표시줄에서 바꾸면 안된다. 사고난다. 옵션 설정은 설정 화면에서 하도록 해야 한다. 다만 상태표시줄에서 오토커밋을 클릭하면 옵션 창으로 안내까지는 허용한다."
- "열려있는 세션에도 반영되는 방법을 찾아야 한다." (설정을 바꾸면 다시 연결하지 않아도 열린 세션에 적용)
- "on일 경우 초록색 동그라미, off일 경우 빨간색 동그라미로 색상도 나타내야 한다."

2026-11-08 사용자 결정(B-S18): 열린 세션 하나의 방식은 Query &gt; Auto-Commit과 SQL Editor 도구 막대 단추로 바꾼다(연결 설정은 그대로,
[transactions.md](transactions.md) "커밋 방식 전환"). 상태 줄은 이 절대로 보이기와 설정 안내만 한다.

### 표시

- **위치: 쿼리 상태 줄**(서버 │ 사용자 │ DB/스키마 │ **커밋 방식** │ 시간 │ 행 │ Ln, Col). 커밋 방식은 쿼리 창이 쓰는 실행 컨텍스트(연결의 주 컨텍스트)의 상태라
  연결마다 다르다. 메인 창 상태 표시줄은 작업 공간 전체(연결 수)를 보이고, 연결별 정보(서버, 사용자, DB)는 쿼리 상태 줄에 있으므로(design-spec "9. 쿼리 상태 줄") 여기에 둔다.
  메인 창은 활성 쿼리 창의 상태 줄을 끼우므로 활성 쿼리 창의 값이 보이고, 쿼리 창이 없으면 줄 자체가 없다.
- **모양:** 점(size.statusDot 6) + 글자. 자동 커밋은 초록 점(`Chromite.status.success`) + "자동 커밋"/"Auto-commit", 수동 커밋은 빨간 점(`Chromite.status.error`) +
  "수동 커밋"/"Manual commit". 색은 두 테마의 상태 색 토큰을 그릴 때 읽는다(라이트 `#208A3C`/`#DB3B4B`, 다크 `#5FAD65`/`#DB5C5C`). 글자가 함께 있어 색만으로 구별하지 않는다.
  점은 연결 상태 점(`UiIcons.withStatusDot`)과 같은 크기·색 규칙의 새 `UiIcons.statusDot`이다.
- **숨김:** 연결되어 있지 않으면(연결 전, 연결 끊김) 칸을 숨긴다(빨간 점을 보이지 않는다). 트랜잭션 관리자가 없는 연결도 숨긴다.
- **도구 설명:** 상태 설명(수동 커밋은 "COMMIT을 실행할 때까지 열린 트랜잭션에 남는다, ROLLBACK은 버린다"), 연결 설정에 저장한 값이 실제 세션과 다르면
  "연결 설정은 지금 …입니다. 다시 연결하면 적용됩니다", 끝에 "클릭하면 연결의 자동 커밋 설정을 엽니다".
- **보이는 값은 열린 세션의 실제 상태다.** 연결 설정의 기본값이 아니라 컨텍스트의 `DBCTransactionManager#isAutoCommit`을 읽는다. 컨텍스트가 값을 캐시하지만 연결 직후 첫 읽기는
  드라이버에 묻으므로 작업 스레드에서 읽는다(`SqlEditorPanel#refreshTransactionMode`, SWT `DataSourceAutoCommitHandler#updateElement`와 같은 API).
- **갱신 시점:** 서버가 없던 창의 서버 고르기(2026-11-12까지 2줄 연결 콤보), 연결·연결 끊기·연결 설정 변경(연결 갱신 이벤트 → `connectionChanged`), 실행이 끝날 때, 기본 DB 바꾸기(모두 `refreshSchemas`를 거침),
  쿼리 창이 활성이 될 때(같은 연결의 다른 창이 세션을 함께 쓴다), 열린 세션에 적용한 뒤.
  SQL Server `SET IMPLICIT_TRANSACTIONS ON`처럼 드라이버의 자동 커밋 플래그를 바꾸지 않는 문은 알 수 없다(JDBC `getAutoCommit`은 그대로 true). 서버에 물어야 하므로 이번에는 하지 않았다.

### 바꾸기 (설정 화면에서만)

- 상태 줄은 커밋 방식을 **바꾸지 않는다**(토글·팝업 메뉴 없음). 칸을 누르면 활성 쿼리 창 연결의 **연결 편집** 대화상자가 Options를 펼치고
  Connection Properties 탭의 **Auto-commit** 칸에 초점을 둔 채 열린다(`ConnectionCommands.editAutoCommit` → `ConnectionDialog.openEditAutoCommit` → `ConnectionSettingsPanel.focusAutoCommit`).
  커밋 방식을 실제로 정하는 설정은 이것(연결의 bootstrap `defaultAutoCommit`, "기본값(연결 유형)"이면 연결 유형의 자동 커밋)뿐이다. Swing Options에는 커밋 방식 설정이 없다.
- **열린 세션에 적용(`AutoCommitApplier`):** 모델은 이 기본값을 컨텍스트를 열 때만 읽는다(`JDBCExecutionContext.connect`의 `isDefaultAutoCommit`).
  그래서 연결 편집에서 Save했을 때 Auto-commit의 실제 값(연결 유형 포함)이 바뀌었고 연결되어 있으면, 그 연결의 모든 인스턴스의 모든 컨텍스트(주 컨텍스트 = 쿼리 창들,
  메타데이터, 관리 도구의 격리 컨텍스트)에 `DBCTransactionManager#setAutoCommit`을 부른다. 다시 연결했을 때와 같은 결과이고, 다시 연결 질문은 그 밖의 설정도 바뀌었을 때만 묻는다.
- **안전:** 자동 커밋을 켜면 JDBC가 열린 트랜잭션을 조용히 커밋한다. 그래서 먼저 쿼리 관리자의 트랜잭션 추적(`QMUtils.isTransactionActive`)으로 커밋하지 않은 변경이 있는 컨텍스트를 찾고,
  있으면 한 대화상자에 목록(쿼리 창 이름과 연결, 쿼리 창이 아닌 세션은 "TR MSSQL의 Metadata 세션" 식)을 보이고 **커밋하고 적용 / 롤백하고 적용 / 취소**를 묻는다(기본은 취소).
  취소하면 열린 세션은 수동 커밋 그대로이고, 저장한 설정은 다음 연결부터 적용된다(도구 설명이 이를 알린다). 끄기(자동 → 수동)는 묻지 않는다.
- **오류:** 전환하지 못한 컨텍스트(드라이버 오류)는 창 이름과 오류 문구를 한 대화상자로 알린다. 끝나면 연결 갱신 이벤트를 보내 모든 쿼리 창이 실제 상태를 다시 읽으므로 상태 줄은 실제 값을 보인다.
- JDBC 호출(현재 값 읽기, 커밋·롤백, 전환)은 모두 작업 스레드에서 하고, 질문·결과만 EDT에서 보인다.

### 바뀐 파일

| 파일 | 바뀐 것 |
|---|---|
| `QueryStatusLine` | 커밋 방식 칸(점 + 글자, 도구 설명, 누르면 설정으로 안내하는 동작) |
| `SqlEditorPanel` | `refreshTransactionMode`(작업 스레드에서 실제 상태 읽기), `refreshSchemas`에서 부름, 칸의 동작을 연결 설정 열기로 |
| `MainFrame` | 쿼리 창이 활성이 되면 커밋 방식을 다시 읽음 |
| `AutoCommitApplier`(새 파일) | 열린 세션에 적용, 커밋하지 않은 변경 확인 대화상자, 오류 알림 |
| `ConnectionDialog` | `openEditAutoCommit`, Save 뒤 Auto-commit이 바뀌었으면 열린 세션에 적용하고 그 밖의 변경이 있을 때만 다시 연결 질문 |
| `ConnectionSettingsPanel` | `focusAutoCommit`(Options 펼치고 Auto-commit 칸에 초점) |
| `ConnectionCommands` | `editAutoCommit` |
| `UiIcons` | `statusDot`(아이콘 없는 상태 점) |
| `internal/EditorMessages`, `internal/ConnectionMessages`(`_ko`) | 칸 글자·도구 설명, 적용 대화상자 문구 |

### 확인 (2026-11-07)

빌드 `-Pproduct-chromite-swing` BUILD SUCCESS, 번들 JRE로 실행. 개인 작업 공간, SQL Server 2022·PostgreSQL 17의 `chr_ssms_two_row_toolbar`, EDT 시험 에이전트.

| 경우 | 결과 |
|---|---|
| SQL Server 쿼리 창 2개 + PostgreSQL 쿼리 창 1개, 처음 | 셋 다 초록 점 "Auto-commit"(연결 유형 Development 기본값) |
| 상태 줄 칸 클릭 | 연결 편집이 Options를 펼치고 Auto-commit 칸에 초점(`c-en-light-02-settings-dialog`) |
| SQL Server를 Manual commit으로 Save | 다시 연결 질문 없이 SQL Server 창 2개 모두 빨간 점 "Manual commit", PostgreSQL은 그대로 |
| 수동 커밋에서 `INSERT … (10, …)` 뒤 Auto-commit으로 Save | 대화상자에 "SQLQuery1.sql - TR MSSQL, SQLQuery2.sql - TR MSSQL"(`c-en-light-05-pending-dialog`). 롤백하고 적용 → 두 창 Auto-commit, `sqlcmd`로 Id 10 = 0행 |
| 같은 순서로 `INSERT … (11, …)` 뒤 커밋하고 적용 | 두 창 Auto-commit, Id 11 = 1행 |
| PostgreSQL에서 같은 두 경우 | 롤백 → id 10 없음, 커밋 → id 11 있음(`psql`) |
| PostgreSQL 수동 + 커밋 안 한 INSERT에서 Auto-commit으로 Save → 취소 | 세션은 Manual commit 그대로, 도구 설명 "The connection setting is now Auto-commit; it applies when you reconnect" |
| PostgreSQL 연결 끊기 | PostgreSQL 창의 칸이 숨겨짐(빨간 점 없음). 다시 실행해 연결하면 다시 보임 |
| 탭 바꾸기 | 각 창의 값(SQL Server 수동, PostgreSQL 자동)이 보임. 라이트·다크(`c-en-*`, `c-ko-*`) |
| 한국어: 2줄 연결 콤보로 SQL Server 창을 PostgreSQL로 바꿈 | 연결 전에는 칸 숨김, 실행해 연결하면 초록 점 "자동 커밋" |
| 한국어: SQL Server 수동 + `INSERT … (12, …)` → 자동 커밋으로 저장 | 대화상자 "• SQLQuery1.sql - TR MSSQL"(`c-ko-light-04-pending-dialog`), 롤백하고 적용 → Id 12 = 0행 |

- 기본 배치(Object Explorer·Properties가 열린 1280 창)에서는 칸이 하나 늘어 왼쪽 상태 문구가 "…"로 줄어든다(아이콘은 보임, 도구 설명에 전문).
  (2026-11-08 고침: 폭이 모자라면 서버 칸이 먼저 줄거나 빠진다. 상태 문구에는 도구 설명이 없었다. [swing-followup-fixes.md](swing-followup-fixes.md) "작은 화면 수정")
- 회귀 테스트는 실행하지 않았다(요청 없음). 영향받을 수 있는 기능: 연결 편집의 Save(다시 연결 질문 조건이 바뀜), 쿼리 상태 줄 배치(칸이 하나 늘어 좁은 창에서 왼쪽 상태 문구가 더 일찍 줄어듦),
  수동 커밋 연결의 실행.

### 남긴 것 (사용자에게 물을 것)

- 실행 중 커밋 방식 전환(토글)과 Commit/Rollback 단추는 요청 범위가 아니라 만들지 않았다. 지금 수동 커밋 연결에서 변경을 확정하려면 쿼리 창에서 `COMMIT`/`ROLLBACK`을 실행해야 한다.
  상태 줄에서는 바꾸지 않는다는 결정과 별개로, 도구 막대나 Query 메뉴에 Commit/Rollback을 둘지 결정이 필요하다.
- `SET IMPLICIT_TRANSACTIONS ON`(SQL Server) 같은 서버 쪽 트랜잭션 모드는 표시하지 않는다(위 "갱신 시점").
- 쿼리 창마다 따로 세션을 쓰는 기능이 생기면 적용 대상 목록의 이름 붙이기(지금은 주 컨텍스트 = 그 연결의 모든 쿼리 창)를 고쳐야 한다.

## 도구 창 도킹 (2026-11-06)

사용자 결정(2026-11-06): 도구 창을 익숙한 SQL Server 도구·IDE처럼 옮길 수 있게 한다. 머리말을 끌어 왼쪽·오른쪽·아래나 다른 도구 창 안(탭)에 놓고,
떠 있는 창으로 띄우고, 배치를 다음 실행에도 쓰고, Window > Reset Window Layout으로 기본 배치로 되돌린다. 자동 숨기기는 선택 사항이었고 라이브러리에 있어 넣었다.

### 배치

```
┌ 메뉴 · 주 도구 막대 (캔버스) ─────────────────────────────────────────────────────┐
│ Object Explorer   │ 문서 탭 (편집기, 디자이너, 다이어그램, 도구 문서)    │ Properties       │
│  (왼쪽 22%)        │                                                │  (오른쪽 18%)     │
├───────────────────┤                                                │  Query Library는 │
│ Registered Servers│────────────────────────────────────────────────│  보이면 이 위     │
│                   │ Results | Messages | Execution plan (쿼리 창 안) │                  │
├───────────────────┴────────────────────────────────────────────────┴──────────────────┤
│ 상태 표시줄                                                                            │
└────────────────────────────────────────────────────────────────────────────────────────┘
```

- **기본 배치:** 왼쪽 열 = Object Explorer(위 60%) + Registered Servers(아래 40%), 오른쪽 열 = Properties, Query Library는 숨김(Ctrl+Alt+T로 보이면 Properties 위 50%).
  이전 배치는 Registered Servers가 Object Explorer 위였다(사용자 결정으로 바꿈).
  **2026-11-08부터 오른쪽 열은 Query Library(위) + Chromite Agent(아래)이고 Properties는 숨김이다: 아래 "기본 배치: Query Library와 Chromite Agent".**
  위 그림과 너비(오른쪽 18%)는 그 전의 것이다.
- **너비:** 기본 열 너비는 픽셀이 아니라 비율이다(왼쪽 22%, 오른쪽 18%). 1280px 창에서 두 열이 300px이면 쿼리 창이 좁아(합친 뒤 약 215px) 문서 영역이 60%를 갖게 했다.
- **가운데:** 문서 영역(문서 탭 카드 + 그 아래 Results 카드)은 움직이지 않는 도킹 대상 하나다. Results/Messages/실행 계획은 SSMS처럼 쿼리 창 안이라 도킹하지 않고
  지금처럼 문서 영역의 분할 창 아래쪽이다(`ToolWindow.SplitHost`, Ctrl+R, 크기는 `results.size`. 표시 여부는 활성 쿼리 창이 정한다: "Results 자동 숨김").
- **도구 창 = 도킹 대상:** Object Explorer, Registered Servers, Properties, Query Library. 머리말(높이 40)이 끌기 손잡이이고 오른쪽에 [⋮ 옵션] [— 숨기기]가 있다.
  옵션 메뉴: Float(떠 있는 창), Dock(떠 있는 창·자동 숨기기에서 메인 창의 마지막 자리로), Auto Hide(창 가장자리 막대로 접기), Hide.
- **끌어 놓기:** 머리말을 끌면 놓을 자리가 강조색으로 칠해지고(창 가장자리 손잡이, 도구 창 손잡이: 위·아래·왼쪽·오른쪽·가운데=탭), 메인 창 밖에 놓으면 떠 있는 창이 된다.
  같은 탭 묶음의 도구 창은 아래쪽 탭으로 바꾼다. 문서 영역 한가운데에 놓으면 문서 탭에 섞이지 않도록 마우스에서 가장 가까운 가장자리에 놓는다.
- **View 메뉴와 단축키:** 그대로다(Object Explorer F8, Registered Servers Ctrl+Alt+G, Properties F4, Query Library Ctrl+Alt+T, Results Ctrl+R).
  토글 상태는 실제 배치에서 다시 읽으므로 떠 있는 창을 닫거나 탭을 닫아도 맞다. 숨긴 도구 창을 다시 보이면 숨기기 전 자리(이웃 도구 창이나 창 가장자리, 방향, 비율)에 놓는다.

### 라이브러리 선택: ModernDocking 1.4.9

| 항목 | 확인한 것 (2026-11-06) |
|---|---|
| 버전 | Maven Central `io.github.andrewauclair:modern-docking-api` 최신 1.4.9(`maven-metadata.xml` latest/release, 2026-06-10), GitHub 릴리스 1.4.9(prerelease 아님) |
| 라이선스 | MIT(POM `<licenses>`, GitHub 저장소 LICENSE `Copyright (c) 2022 Andrew Auclair`). jar 안에 LICENSE가 없어 전문을 `META-INF/LICENSE-ModernDocking.txt`로 번들에 넣었다 |
| 의존성 | `modern-docking-api`는 의존성 없음(module-info: `java.desktop`, `java.logging`만). `modern-docking-single-app`(전역 정적 인스턴스)과 `modern-docking-ui`(FlatLaf 머리말, 실행 시 `flatlaf-extras` 필요)는 쓰지 않는다 |
| SWT/OSGi | AWT/Swing만 쓰고 SWT 의존 없음. OSGi 매니페스트가 없어 FlatLaf처럼 `Bundle-ClassPath`에 넣었다(번들 안에서는 module-info를 무시). 바이트코드 Java 11(major 55) |
| JBR 25 | `-vm ...\jbrsdk-25\bin\server\jvm.dll`로 실행해 끌기 인식기(`sun.awt.windows.WMouseDragGestureRecognizer`), 떠 있는 창, 자동 숨기기, 배치 저장·복원 확인 |
| 체크섬 | jar SHA-1 `9228607916d1b696764c78c187039ca923cc2edf`(Central `.sha1`과 같음), SHA-256 `6897798a0f1f04c57c2d6916350e4dda37312675fda34fcbaa83f3deab76bb22` |
| Islands 모양 | 머리말은 `Dockable.createHeaderUI`로 직접 만들고, 패널 테두리·바탕은 바꿀 수 있어(아래 "모양") 그대로 쓸 수 있었다. 다른 라이브러리 검토는 하지 않았다 |

- jar는 FlatLaf와 같은 방식이다: 번들 `pom.xml`의 `maven-dependency-plugin:copy`가 `lib/modern-docking-api.jar`로 복사하고(버전은 `moderndocking.version` 한 곳),
  `MANIFEST.MF`의 `Bundle-ClassPath`와 `build.properties`의 `bin.includes`에 넣었다. `NOTICE`에 출처를 적었다.
- 라이브러리의 전역 설정 두 가지를 바꾼다: 마우스를 올린 도킹 패널의 테두리 강조를 끄고(Islands 카드가 이미 구분), AWT 전체의 끌기 문턱값(`awt.dnd.drag.threshold`)을
  바꾸지 않게 한다(트리·표의 끌기 동작 유지).

### 구성

| 파일 | 역할 |
|---|---|
| `ToolWindowDocking`(새 파일) | 메인 창의 `DockingAPI` 하나, 도킹 루트(Islands 카드 그리기), 문서 영역 도킹 대상, 도구 창 도킹 대상과 머리말·옵션 메뉴, 보이기·숨기기와 마지막 자리, 기본 배치, 배치 파일 읽기·검사·저장, 이전 설정 옮기기 |
| `ToolWindow` | 제목, View 메뉴 토글, 숨기기 단추, `isShown`/`setShown`(공개 API 그대로). 배치는 `ToolWindow.Host`: 도킹(`ToolWindowDocking`) 또는 분할 창(`SplitHost`, Results) |
| `MainFrame` | 도구 창을 `ToolWindowDocking`에 등록(기본 자리), Results는 `SplitHost`, Reset Window Layout = 기본 도킹 배치 + Results 기본 크기, 창을 닫을 때 저장·떠 있는 창 닫기 |
| `IslandPanel` | 모서리 덮기를 `paintCorners`로 떼어 냄(도킹 루트도 씀), 그리기 영역 밖의 모서리는 건너뜀 |
| `internal/DockingMessages`(새 파일, `_ko`) | 옵션 메뉴 문구 |
| `ChromiteLightLaf.properties`, `ChromiteDarkLaf.properties` | `ModernDocking.overlayBackground`(놓을 자리 강조색 30%), `handleBackground`·`handleForeground`(손잡이) |
| `icons/ui/**/more.svg`, `tools/branding/gen_ui_icons.py` | 머리말 옵션 아이콘 ⋮(두 팩 × 두 테마, 생성기에 추가) |

지운 코드(규칙 4): `ToolWindow.stackBelow`(한 열에 두 도구 창 쌓기)와 그 열 관리(`upper`/`lower`, `getSlot`, 열 숨기기), `setDefaultShown`,
도구 창마다의 `load`/`save`/`applySize`/`reset`(도킹 도구 창), 도구 창 머리말 `createHeader`/`SeparatedPanel`(→ `ToolWindowDocking.Header`),
`MainFrame`의 Object Explorer·Properties 분할 창(`explorerSplit`, `propertiesSplit`)과 바깥 여백 패널(`islands`, 여백은 도킹 루트가 그림).

### 저장

| 무엇 | 어디 |
|---|---|
| 도킹 배치(메인 창 트리, 탭 묶음, 자동 숨긴 도구 창, 떠 있는 창의 위치·크기·내용) | 작업 공간 `.metadata/chromite-window-layout-1.xml`(라이브러리 XML 형식) |
| 숨긴 도구 창의 마지막 자리 | 번들 설정 `<id>.restorePlace` = `이웃 id|방향|비율`(창 가장자리면 이웃 id 비움) |
| 회사 정책이 꺼서 배치에서 빠진 도구 창(Chromite Agent) | 번들 설정 `<id>.comesBack` = `true`. 정책이 없어진 다음 시작에 있던 자리로 돌아오고 지워진다([company-policy.md](company-policy.md)) |
| 메인 창 위치·크기·최대화, Results 크기 | 그대로(`mainWindow.*`, `results.size`). 배치 파일의 메인 창 크기는 쓰지 않는다. Results 표시 여부는 2026-11-07부터 저장하지 않는다("Results 자동 숨김") |

- 창을 닫을 때 한 번 저장한다(지금까지와 같음). 떠 있는 창은 메인 창이 보인 뒤에 연다(메인 창 뒤로 숨지 않게).
- **맞지 않는 파일:** 파일이 없거나, XML을 읽을 수 없거나, 모르는 도구 창 id·같은 id 두 번·문서 영역 없음·떠 있는 창의 문서 영역·최대화·지원하지 않는 노드가 있으면 경고 로그를 남기고 기본 배치로 시작한다.
  모르는 id를 라이브러리에 넘기면 저장된 클래스 이름으로 객체를 만들려 하므로 복원 전에 검사한다. 파일 이름의 `-1`은 형식 버전이라, 형식을 바꾸면 이름을 올려 예전 파일을 읽지 않는다.
- **이전 설정 옮기기:** 배치 파일이 없는 첫 실행은 기본 배치로 시작하고, 분할 창 배치가 저장했던 보이기 여부(`objectExplorer.visible` 등, 기본값과 다를 때만 저장되어 있음)만 옮긴 뒤
  `<id>.visible`·`<id>.size`를 지운다. 너비·높이와 Registered Servers가 위였던 순서는 옮기지 않는다(사용자 결정의 새 기본 배치를 쓰기 위해).

### 모양 (Islands)

[design-spec.md](design-spec.md) "적용 현황 — 도구 창 도킹"에 값이 있다. 요점: 라이브러리 패널(분할 창, 탭 묶음, 표시 패널)은 투명하게 하고 1px 테두리를 지운다.
도킹 루트가 캔버스와 카드(도구 창 하나 또는 탭 묶음 하나) 바탕을 칠하고, 자식을 그린 뒤 카드 모서리를 캔버스 색으로 덮는다(`IslandPanel`과 같은 방식, 루트가 그리기 시작점).
카드 사이 틈은 라이브러리 분할 창의 분할선(`SplitPane.dividerSize` 6)이다. 테마를 바꾸면 라이브러리가 테두리를 다시 넣으므로 그 뒤에 다시 꾸민다.

### 확인 (2026-11-06)

빌드 `-Pproduct-chromite-swt,product-chromite-swing` BUILD SUCCESS. Windows 11, 150%, JBR 25(`-vm ...\server\jvm.dll`), 개인 작업 공간.
프로세스 안 EDT 시험 에이전트(OS 입력 없음, 도킹 명령은 리플렉션으로 `ToolWindowDocking`·`DockingAPI` 호출)로 조작했다.

| 경우 | 결과 |
|---|---|
| 기본 배치 | `H(H(V(objectExplorer / registeredServers) | documents) | properties)`, Query Library 숨김, 토글 4개 상태 일치 |
| Registered Servers를 오른쪽 열로 | `dock(registeredServers, properties, NORTH)` → `... | V(registeredServers / properties)` |
| Properties와 Query Library 탭 | View 토글로 Query Library 보이기 → `dock(queryLibrary, properties, CENTER)` → `Tabs[properties queryLibrary]`, 아래쪽 탭 |
| Object Explorer 떠 있는 창 → 다시 도킹 | 옵션 메뉴 Float → 떠 있는 창 "개체 탐색기", 메뉴 Float 비활성·Dock 활성 → Dock → 숨기기 전 자리(`documents` 왼쪽) |
| 다시 시작 | 떠 있는 Object Explorer와 오른쪽 열·탭 묶음이 그대로 복원(배치 파일 내용 확인) |
| Reset Window Layout | 떠 있는 창이 닫히고 기본 배치, Query Library 숨김 |
| 자동 숨기기 | Properties Auto Hide → 오른쪽 가장자리 세로 막대, 다시 끄면 오른쪽 열로 |
| 테마 | 라이트 ↔ 다크 전환 뒤 카드·캔버스·머리말·탭 묶음 색 |
| 1280px | 기본 배치(창 1280×800, 도킹 영역 1266): Object Explorer 열 272, 문서 영역 745(59%), Properties 225. 1920에서 1280으로 줄이면 라이브러리 분할 창이 양쪽에서 줄여 문서 영역 728(57%). **2026-11-11부터 창 크기를 바꾸면 문서 영역만 바뀐다: "도구 창 크기 바꾸기"** |
| 이전 설정 옮기기 | `properties.visible=false`, `queryLibrary.visible=true`, `*.size`가 있는 작업 공간: 기본 배치에서 Properties 숨김, Query Library가 오른쪽 가장자리, 끝낸 뒤 `.visible`·`.size` 키 없음. Properties를 다시 보이면 오른쪽 가장자리 |
| 끌기 | 실제 마우스 끌기는 OS 입력이 필요해 하지 않았다. 머리말에 라이브러리 끌기 인식기가 붙어 있음을 확인했고, 놓는 자리 처리(`DockingAPI.dock`)는 위 API 호출로 확인했다 |

- 한국어(OS 기본)와 영어(`-nl en`) 둘 다 위 경우를 실행했다(옵션 메뉴 "부동 / 도킹 / 자동 숨기기 / 숨기기", "Float / Dock / Auto Hide / Hide"). 디버그 로그와 `.metadata/.log`에 오류 없음.
- 메인 창이 보이기 전(이전 설정을 옮기며 숨길 때)에는 분할선이 배치되지 않아 비율이 맞지 않으므로 마지막 자리를 기록하지 않는다(처음 확인에서 Properties의 자리가 `EAST 0.83`으로 저장되던 것을 고침).
- 회귀 테스트는 실행하지 않았다(요청 없음). 영향받을 수 있는 기능: 도구 창 보이기·숨기기와 단축키, 도구 막대의 도구 창 토글, Results 숨기기(Ctrl+R)와 쿼리 상태 줄 위치, 테마 전환, 창 닫을 때 저장.

### 남긴 것

- 문서 탭을 끌어 떠 있는 창으로 띄우기(선택 사항, 하지 않음). 떠 있는 창의 카드 둥근 모서리(떠 있는 창은 캔버스 바탕만 맞춤).
- 떠 있는 도구 창 안에서 메인 창 메뉴 단축키(F8 등)는 동작하지 않는다(메뉴 막대가 메인 창에만 있음).
- 숨긴 도구 창을 다시 보일 때 떠 있던 창이면 떠 있는 창이 아니라 메인 창의 마지막 자리에 놓는다.

### 도구 창 최소 폭 (2026-11-07)

사용자 보고(2026-11-07): Properties 창이 일정 폭 이하로 줄어들지 않는다.

- **원인:** 라이브러리의 분할 창(`JSplitPane`)은 양쪽 카드를 최소 크기보다 작게 만들지 않는다. 카드의 최소 폭은 머리말과 내용의 최소 폭에서 나왔고,
  Swing 기본값으로는 내용의 최소 폭이 사실상 전체 폭이었다. Properties(실행 중 덤프, 150%, 논리 픽셀):
  - 위쪽 이름·종류·설명 `JLabel`(`GridLayout`): 레이블의 최소 폭 = 글자 전체 폭. 긴 테이블 이름 378, 테이블 주석 575 → 카드 최소 591. 고른 개체에 따라 바뀐다.
  - 아래 설명 칸의 줄 바꿈 `JTextArea`: 줄 바꿈 뷰(`WrappedPlainView`)의 최소 폭 = 지금 폭이다. 그래서 아무것도 고르지 않아도 카드 최소 폭이 지금 폭(385)과 같아
    전혀 줄일 수 없었고, 한 번 넓히면(585) 다시 줄지 않았다.
  - 같은 원인(내용이 최소 폭을 정함)이 다른 도구 창에도 있었다: 도구 막대(`JToolBar`의 `BoxLayout`, 최소 폭 = 모든 단추) Object Explorer 174, Query Library 200,
    Registered Servers 95, 머리말 제목 레이블(전체 제목 폭 + 단추) Registered Servers 138(영어 제목은 더 넓음).
- **고친 것(`ToolWindowDocking`):** 카드의 최소 폭은 머리말(`Header.getMinimumSize`)이 정하고 내용(`ToolWindowDockable`)은 최소 폭이 없다(높이는 그대로).
  머리말 최소 폭 = 여백 + 제목 첫 글자와 말줄임표 + 간격 + [⋮ 옵션] [— 숨기기] 단추 전체. 한국어 99, 영어 96~98(논리 픽셀).
  내용은 이보다 좁게 배치되고 각 부분이 스스로 줄어든다: 레이블은 말줄임표(JLabel UI), 속성 그리드는 열이 좁아지고 칸 글자가 말줄임표, 줄 바꿈 칸은 다시 줄 바꿈,
  트리는 가로 스크롤.
- **도구 막대(`ObjectExplorerPanel`, `RegisteredServersPanel`, `QueryLibraryPanel`):** `OverflowToolBar`(주 도구 막대와 같음)로 바꿨다.
  들어가지 않는 뒤쪽 단추는 오른쪽 끝 » 메뉴로 간다(최소 폭에서 잘려 누를 수 없게 되지 않도록). Properties 도구 막대(단추 둘, 68)는 머리말 최소 폭보다 좁아 그대로 둔다.
- **왜 이 최소값인가:** 머리말 단추(옵션, 숨기기)는 늘 누를 수 있어야 하고, 제목 첫 글자가 있어야 어느 도구 창인지 안다. 그 이상은 사용자가 끌어서 정한다.
  내용 기준 최소값(가장 긴 레이블, 도구 막대 전체)은 데이터·언어·글꼴에 따라 바뀌고 줄 바꿈 칸처럼 커지기만 할 수도 있어 쓰지 않는다.
- 문서 영역 쪽 최소 크기는 바꾸지 않았다(2026-11-12에 고정값으로 바꿈, "도구 창 크기 바꾸기"의 "남은 원인"). 메인 창 최소 폭도 함께 작아진다(Properties 긴 이름 기준 1209 → 642).

확인(2026-11-07, `-Pproduct-chromite-swt,product-chromite-swing`, JBR 25 번들 런타임, 150%, 개인 작업 공간, PostgreSQL
`chr_toolwindow_min_width`의 긴 이름·주석 테이블). EDT 시험 에이전트가 분할선에 마우스 누르기·끌기·놓기 이벤트를 보내 끌었다.

| 경우 | 고치기 전 | 고친 뒤 |
|---|---|---|
| 긴 이름 테이블을 고르고 Properties 분할선을 오른쪽으로 끌기 | 385 → 591로 오히려 넓어지고(왼쪽 열이 밀림) 줄지 않음 | 99까지 줄고 제목 "속...", 이름·설명·그리드 칸이 말줄임표 |
| Properties를 585로 넓힌 뒤 다시 좁히기 | 585에서 멈춤 | 99 |
| Object Explorer·Registered Servers 열을 왼쪽으로 끌기 | 174에서 멈춤 | 98~99, 도구 막대 »에 연결 끊기·필터·새로 고침·모두 축소 |
| Query Library를 보인 오른쪽 열 | 최소 200(도구 막대) | 98~99, 도구 막대는 실행 + », 검색 칸 말줄임 |
| 한국어·영어(`-nl en`) × 라이트·다크 | | 위와 같음, 겹침·잘린 단추 없음 |

### Query Library 자리 (2026-11-07)

사용자 결정(2026-11-07): Query Library는 기본으로 숨기고, 보이면 오른쪽 위, Properties 위(같은 오른쪽 열을 위아래로 나눔)에 놓는다.

- **이미 맞던 것:** 기본 배치에서 숨김(`addToolWindow(..., false, ...)`), 처음 보이면 `Place.next(properties, NORTH, 0.5)`로 Properties 위.
  View 메뉴, 주 도구 막대 토글, Ctrl+Alt+T, Query Library의 "창 보이기"(Save to Query Library… 뒤)는 모두 같은 `ToolWindow.setShown(true)` → `ToolWindowDocking.show`를 거친다.
- **틀리던 경우(고치기 전 확인):** 한쪽이 숨어 있을 때 다른 쪽을 보이면 두 도구 창이 따로 열을 만들었다.
  - Properties를 숨기고 Query Library를 보인 뒤 Properties를 보이면 `[문서 | Query Library | Properties]` 두 열.
  - 그 상태에서 Query Library를 숨겼다가(마지막 자리 = 오른쪽 가장자리) Properties가 보일 때 다시 보이면(메뉴·도구 막대·Ctrl+Alt+T 모두) `[문서 | Properties | Query Library]`.
  - 분할 창 시절 설정(`properties.visible=false`, `queryLibrary.visible=true`)을 옮긴 첫 실행 뒤 Properties를 보일 때도 두 열(위 "확인"의 "이전 설정 옮기기" 줄).
  - 왼쪽 열도 같았다: Registered Servers와 Object Explorer를 차례로 숨기고 차례로 보이면 Object Explorer가 문서 영역 옆에 따로 열.
- **원인:** 숨긴 도구 창은 마지막 자리(`<id>.restorePlace`)로 돌아간다. 그 자리는 숨길 때 계산되므로, 이웃이 숨어 있던 때면 "오른쪽 가장자리"나 "문서 영역 왼쪽"처럼
  이웃을 모르는 자리다. 또 이웃 관계가 한쪽에만 있었다(Query Library → Properties 위, Registered Servers → Object Explorer 아래). Properties와 Object Explorer의 기본 자리는 가장자리뿐이었다.
- **고친 것:**
  - `MainFrame`: Properties의 기본 자리 맨 앞에 `next(queryLibrary, SOUTH, 0.5)`, Object Explorer에 `next(registeredServers, NORTH, 0.6)`.
    기본 배치는 그대로다(기본 배치는 앞에 놓인 이웃만 쓰고, Query Library는 숨김이며 Object Explorer가 Registered Servers보다 먼저 놓인다).
  - `ToolWindowDocking.show`: 마지막 자리가 문서 영역 옆 열(창 가장자리, 또는 문서 영역의 왼쪽·오른쪽)이고 기본 이웃이 지금 문서 영역의 같은 쪽에 있으면,
    마지막 자리보다 이웃 자리를 먼저 쓴다(`getNeighbourColumnPlace`). 쪽은 배치 트리에서 도구 창과 문서 영역을 함께 가진 첫 분할로 정한다(`getSideOfDocuments`,
    창이 보이기 전에도 같음). 마지막 자리가 다른 도구 창 옆(탭, 위아래)이면 그대로 쓴다.
- **저장된 배치는 옮기지 않는다(결정):** 배치 파일(`chromite-window-layout-1.xml`)은 사용자가 끌어서 만든 배치이고 형식도 같다. Query Library가 그 안에서 다른 곳에 보이면 사용자가
  옮긴 것이므로 그대로 복원한다. 숨김 상태로 저장된 경우는 다음에 보일 때 위 규칙으로 Properties 위에 간다. 이전 형식(분할 창 설정)은 보이기 여부만 옮기는 지금 방식 그대로다.
- **알려진 차이:** 오른쪽 가장자리에 `[Query Library | Properties]`를 일부러 두 열로 둔 뒤 Properties를 숨겼다가 보이면 Query Library 아래로 들어간다
  (마지막 자리 "오른쪽 가장자리"로는 두 경우를 구별할 수 없다). 다시 끌어 놓으면 된다.

확인(2026-11-07, 같은 빌드·환경, 새 작업 공간).

| 경우 | 고치기 전 | 고친 뒤 |
|---|---|---|
| S1 새 작업 공간, View > Query Library | `V(queryLibrary / properties)` (이미 맞음) | 같음 |
| S2 Properties 숨김 → Query Library 보임 → Properties 보임 | `H(... | queryLibrary) | properties` 두 열 | `V(queryLibrary / properties)` |
| S3 Query Library 마지막 자리 = 오른쪽 가장자리, 도구 막대 토글로 보임 | `... | properties) | queryLibrary` 두 열 | `V(queryLibrary / properties)` |
| S5 Ctrl+Alt+T 숨김·보임 | S3과 같음 | `V(queryLibrary / properties)` |
| S4 Registered Servers·Object Explorer 숨김 → 차례로 보임 | `registeredServers | H(objectExplorer | documents ...)` | `V(objectExplorer / registeredServers)` |
| S6 분할 창 설정을 옮긴 작업 공간 → Properties 보임 | `H(... | queryLibrary) | properties` | `V(queryLibrary / properties)` |
| S7 닫고 다시 시작 | | 배치 파일에서 `V(queryLibrary / properties)` 그대로 |
| 다크 테마 | | 카드·머리말 색 정상 |

### 기본 배치: Query Library와 Chromite Agent (2026-11-08, 앱 변경 #12)

사용자 요청(2026-11-08): "앱 최초 실행 시 우측의 기본 패널을 속성이 아닌 위에는 쿼리라이브러리, 아래는 Chromite Agent가 나타나게 하라".
기본 배치는 첫 실행(배치 파일 없음)과 Window > Reset Window Layout이 쓴다.

```
┌ 메뉴 · 주 도구 막대 (… Find ──── 남는 공간 ──── [Chromite Agent]) ───────────────────────┐
│ SQL Editor 도구 막대 ([연결 ▾] │ [DB/스키마 ▾] │ 실행 …)                                     │
│ Object Explorer   │ 문서 탭                                       │ Query Library (위 40%)  │
│  (왼쪽 22%)        │                                               │  Properties·Scripts·    │
├───────────────────┤                                               │  Outline·Database Tasks │
│ Registered Servers│                                               │  는 열면 이 자리의 탭     │
│                   │───────────────────────────────────────────────├─────────────────────────┤
│                   │ 결과 탭 (쿼리 창 안)                             │ Chromite Agent (아래 60%) │
├───────────────────┴───────────────────────────────────────────────┴─────────────────────────┤
│ 상태 표시줄                                                                                  │
└──────────────────────────────────────────────────────────────────────────────────────────────┘
```

- **오른쪽 열:** Query Library(위, 보임) + Chromite Agent(아래, 보임), 높이 0.4 / 0.6(대화가 높이를 더 씀, `MainFrame.UPPER_RIGHT_SHARE`).
  폭은 지금까지의 Agent 열 폭(오른쪽 18% + 7% = 25%)이고, 한 열이므로 `DEFAULT_RIGHT_SHARE`를 0.18에서 0.25로 바꾸고 Agent의 `+ 0.07`을 지웠다.
  왼쪽 22%와 합쳐 문서 영역은 53%다(1280×800 창: 오른쪽 카드 312, 문서 영역 658).
- **Properties:** 기본 숨김. 열면(F4, View, 도구 막대) 오른쪽 열 위쪽, Query Library 자리의 탭이 된다.
- **Scripts·Outline·Database Tasks:** 지금까지 Properties를 기준으로(그 위, 또는 Query Library 탭) 놓였다. 이제 Properties와 같은 기본 자리 목록을 쓴다:
  Query Library의 탭 → 없으면 Properties의 탭 → 둘 다 없으면 Chromite Agent 위(0.4) → 그것도 없으면 오른쪽 가장자리의 열(`MainFrame`의 `upperRightPlaces`).
  자기 자신을 가리키는 자리는 건너뛴다(`ToolWindowDocking.show`가 자기 자신은 대상으로 쓰지 않음).
- **한 열의 이웃:** Query Library의 기본 자리는 위 목록(→ Properties 탭 또는 Agent 위), Chromite Agent의 기본 자리는 Query Library 아래 → Properties 아래 → 오른쪽 가장자리다.
  한쪽을 숨긴 사이 다른 쪽을 보였다 다시 보여도 같은 열에 들어간다("Query Library 자리"의 이웃 규칙). 기본 배치는 앞에 놓인 이웃만 쓰므로 등록 순서상
  Query Library가 오른쪽 가장자리의 열을 만들고 Agent가 그 아래에 들어간다.
- **바꾸지 않은 것:** 창 id(`queryLibrary`, `aiAssistant`, `properties` 등), 배치 파일 이름·형식(`chromite-window-layout-1.xml`), `<id>.restorePlace` 형식.
  배치 파일이 있는 사용자는 저장한 배치 그대로 열리고, Reset Window Layout을 누르면 새 기본 배치가 된다.
- **Chromite Agent 공급자 미설정 안내:** 기본 배치에서 Agent가 시작할 때부터 보이자, 공급자를 설정하지 않았는데도 안내("시작하려면 AI 제공자…를 설정하세요" + 설정 단추)가
  보이지 않았다. 원인: 안내는 창이 보이게 될 때(`HierarchyEvent.SHOWING_CHANGED`) 모델 선택의 공급자로 정하는데, 대화 목록은 작업(`loadChats`)이 읽은 뒤에야
  모델 선택을 채운다. 시작할 때는 보이는 시점에 모델 선택이 비어 있어 안내를 숨긴 채로 남았다(전에도 저장한 배치에서 Agent가 보이던 사용자에게 같은 일이 있었고,
  Agent를 한 번 숨겼다 보이면 나타났다). `AiAssistantPanel.showChat`이 모델 선택을 채운 뒤 안내를 다시 정하게 고쳤다([ai-agent.md](ai-agent.md) "채팅 도구 창").

### 확인 (2026-11-08, 앱 변경 #3·#6·#12)

빌드 `-Pproduct-chromite-swing` BUILD SUCCESS. 제품 사본 하나를 JBR 25(`-vm ...\server\jvm.dll`)로, 빈 작업 공간, `CHROMITE_DATA`와 `-eclipse.keyring`을 작업 폴더로,
AI 관련 환경 변수를 지운 채 실행했다. Windows 11, 150%, 한국어. 프로세스 안 시험 에이전트(Attach API, EDT에서 Swing 객체를 직접 다룸, OS 입력 없음)로 확인했다.
채팅 요청은 보내지 않았다.

| 경우 | 결과 |
|---|---|
| 첫 실행(빈 작업 공간) | `H(H(V(objectExplorer / registeredServers @0.60) | documents @0.29) | V(queryLibrary / aiAssistant @0.40) @0.75)`. Properties·Scripts·Outline·Database Tasks·Query Manager 숨김, Query Library·Agent 토글 눌림. 1280 창에서 오른쪽 카드 312, Query Library 226 높이, Agent 358 높이 |
| 공급자 미설정 안내 | 고치기 전: 첫 실행에서 `configured=false`인데 안내 숨김(Agent를 숨겼다 보이면 나타남). 고친 뒤: 첫 실행부터 안내와 "Chromite Agent 설정…" 단추가 보임(`ko-light-07-first-run-notice`) |
| Properties·Scripts·Outline·Database Tasks 차례로 열기 | `Tabs[queryLibrary properties scripts outline databaseTasks] / aiAssistant` (`ko-light-03-upper-right-tabs`) |
| 탭을 모두 닫고 Query Library 숨김 → Properties 열기 | `V(properties / aiAssistant)` (Agent 위) |
| Agent 숨김 → Query Library 숨김 → Agent 열기 | `V(properties / aiAssistant)` (같은 열, 따로 열을 만들지 않음) |
| Window > Reset Window Layout | 첫 실행과 같은 배치, Properties 숨김 |
| 주 도구 막대 Agent 단추 | 오른쪽 끝(1266 폭에서 x 1144, 폭 114), 아이콘 + "Chromite Agent", 도구 설명 "Chromite Agent (Ctrl+Alt+I)", 누르면 숨김·다시 누르면 Query Library 아래로 돌아오고 눌린 모양이 따라감 |
| 좁은 창(폭 900·700·560·460) | 주 도구 막대: 460에서 도구 창 토글·Find가 » 메뉴로 가고 » 단추는 Agent 단추 바로 왼쪽(x 298), Agent 단추는 오른쪽 끝에 그대로. SQL Editor 도구 막대: 900에서 콤보만 줄고(193·178), 700에서 콤보 최소(100·100)와 Format SQL·Query History 넘침, 460에서도 Execute(x 222) 보임 (`ko-light-02-width-*`) |
| SQL Editor 도구 막대 순서 | 연결(x 8, 폭 220) │ DB/스키마(x 235, 폭 200) │ 실행 │ … │ Query History. 쿼리 창이 없으면 빈 콤보 220·200 꺼짐 |
| 긴 연결 이름(78자) | 콤보에 "PostgreSQL production re..."(말줄임표), 도구 설명 "이 쿼리 창의 연결: PostgreSQL production reporting replica (Seoul region, read only) - analytics", 펼친 목록 폭 461(콤보 220)로 이름 전체가 보임 (`crop-sql-toolbar-long-name`, `ko-light-connection-popup-list`) |
| 활성 쿼리 창 바꾸기(위치로 끼우기) | 긴 이름 창 → 짧은 이름 창 → 긴 이름 창: 콤보가 매번 맨 앞(x 8) 자리에 바뀌어 들어감 |
| Tab 순서 | 연결 콤보 다음이 DB/스키마 콤보(연결되지 않은 창에서는 DB/스키마 콤보가 꺼져 있어 시험 동안만 켜고 확인), 그 다음은 Object Explorer 거르기 칸. 도구 막대 단추는 초점을 받지 않음(이전과 같음) |
| 저장된 배치(이전 기본 배치 모양: Properties만 오른쪽, Query Library·Agent 숨김)로 다시 시작 | 그대로 복원(`... | properties @0.75)`). 여기서 Agent를 열면 Properties 아래, Query Library를 열면 Properties의 탭. Reset Window Layout은 새 기본 배치 |
| 다크 테마 | Agent 단추·오른쪽 열 카드 정상 (`ko-dark-05-default`) |

- 회귀 테스트는 실행하지 않았다(요청 없음). 영향받을 수 있는 기능: 도구 창 보이기·숨기기와 단축키(F4, Ctrl+Alt+T/L/O/I), Reset Window Layout, 좁은 창의 주 도구 막대·SQL Editor 도구 막대 넘침,
  연결·DB 콤보의 도구 설명, Chromite Agent 창의 공급자 미설정 안내.
- 알려진 차이: 숨긴 도구 창은 숨기기 전 자리(다른 도구 창 옆)로 먼저 돌아간다. 예를 들어 Properties가 위에 있을 때 Agent 위에서 숨겼던 Query Library를 다시 열면
  Properties의 탭이 아니라 Agent 바로 위에 들어간다(`V(V(properties / queryLibrary) / aiAssistant)`). "Query Library 자리"의 기존 규칙(마지막 자리가 다른 도구 창 옆이면 그대로)이다.
- 관찰(범위 밖, 고치지 않음): 1280×800에서 Agent 카드 높이 358 중 입력 칸과 안내가 아래를 차지해 대화 영역이 짧다(플레이북 목록은 스크롤).

### 도구 창 크기 바꾸기 (2026-11-11, 앱 변경 #45)

사용자 보고(기업 환경, 2026-11-09): "우측 패널의 크기를 조절하면 좌측 패널의 크기에 영향을 주는 문제가 있다".
기대 동작: 경계를 끌면 그 경계 양옆만 바뀐다. 창 크기를 바꾸면 양쪽 열은 폭(px)을 유지하고 문서 영역이 늘고 준다(DataGrip, SSMS와 같음).

- **원인:** 라이브러리 분할 창(`DockedSplitPanel`)은 `JSplitPane.setResizeWeight(0.5)`라서 분할 창 크기가 바뀌면 양쪽이 반씩 나눠 가진다.
  배치는 중첩 분할이다: 기본 배치 `H(H(V(objectExplorer / registeredServers) | documents) | V(queryLibrary / aiAssistant))`.
  오른쪽 열 경계(바깥 분할선)를 끌면 안쪽 분할 `[왼쪽 열 | 문서 영역]`의 폭이 바뀌고, 그 변화의 절반을 왼쪽 열이 가져갔다.
  창 크기를 바꿀 때도 모든 열이 비율대로 바뀌었고, 오른쪽 열을 숨기거나 보일 때도 왼쪽 열이 바뀌었다(같은 원인).
  왼쪽 경계는 안쪽 분할선이고 그 아래에 분할이 없어 바르게 동작했다.
- **고친 것(`ToolWindowDocking.updateResizeWeights`):** 도킹 변경 때마다(도킹 이벤트 때 바로, 그리고 예약된 갱신에서) 모든 도킹 분할 창의 resizeWeight를 정한다.
  - 문서 영역을 가진 분할: 문서 영역 쪽이 변화를 모두 갖는다(1 또는 0).
  - 문서 영역의 한쪽에 있는 같은 방향 분할(예: 왼쪽에 두 열): 문서 영역에 가까운 쪽이 갖는다. 그래서 문서 영역과 맞닿은 경계를 끌면 맞닿은 열만 바뀐다.
  - 문서 영역과 다른 방향(한 열 안의 위아래)과 떠 있는 창: 라이브러리 값 0.5 그대로.
  - 라이브러리는 분할선을 두 번 누르면 분할선을 resizeWeight 위치로 옮긴다. 이제 그 값이 0이나 1이라 열이 한쪽 끝으로 접히므로 그 마우스 처리를 뗐다
    (두 번 눌러도 아무 일 없음. 전에는 반으로 나눴는데, 테마를 바꾸면 분할선이 새로 만들어져 이미 사라지던 동작이다).
- **숨기기·보이기(다른 원인, 함께 고침):** 한 열의 두 도구 창을 하나씩 숨긴 뒤 먼저 숨긴 것부터 보이면 열 폭이 기본 비율(오른쪽 25%)로 돌아갔다.
  먼저 숨긴 도구 창의 마지막 자리는 "이웃 도구 창 위"인데 그 이웃이 아직 숨어 있어 기본 자리로 갔기 때문이다.
  `show`가 마지막 자리의 이웃이 숨어 있으면 그 이웃의 마지막 자리(열 가장자리와 폭 비율)를 이어서 쓴다(`getHiddenTargetPlace`). 이웃 열 규칙(`getNeighbourColumnPlace`)도
  그 자리에 똑같이 적용해 따로 열을 만들지 않는다.
- **저장 형식은 그대로:** 배치 파일(`chromite-window-layout-1.xml`, 분할 비율)과 `<id>.restorePlace`(비율) 형식을 바꾸지 않았다. 0.1.4가 저장한 배치를 그대로 읽는다.
  비율은 저장된 창 크기에서 다시 같은 폭이 된다. 숨겨 둔 사이에 창 크기를 바꾼 도구 창은 새 크기의 같은 비율로 돌아온다(px가 아님, 결정).
- **알려진 한계(바꾸지 않음):** 창을 줄여 문서 영역이 최소 폭(빈 문서 영역에서 약 420, 논리 픽셀. 2026-11-12부터 100, 아래 "남은 원인")에 닿으면 `JSplitPane`이 옆 열을 줄인다. 다시 넓혀도 그 열은
  줄어든 폭으로 남는다. Results도 같다: 편집기가 최소 높이(217)에 닿으면 Results가 줄고, 다시 늘려도 편집기만 늘어난다(`ToolWindow.SplitHost`는 이미 resizeWeight 1.0).

확인(2026-11-11, `-Pproduct-chromite-swing` BUILD SUCCESS, 제품 사본 하나, JBR 25 `-vm`, 작업 공간·`-configuration`·`CHROMITE_DATA`·keyring을 작업 폴더로,
Windows 11 150%, 한국어). 프로세스 안 시험 에이전트(Attach API, EDT에서 분할선에 마우스 누르기·끌기·놓기 이벤트, OS 입력 없음)로 카드 폭을 쟀다(논리 픽셀).

| 경우 (창 1600×1000, 왼쪽 열 / 문서 영역 / 오른쪽 열) | 고치기 전 | 고친 뒤 |
|---|---|---|
| 오른쪽 경계를 왼쪽으로 150 | 352/738/472 → **277**/663/622 | 343/827/392 → 343/677/542 |
| 왼쪽 경계를 오른쪽으로 150 | 352 → 502, 오른쪽 그대로 | 343 → 493, 오른쪽 그대로 |
| 창 폭 1600 → 1280(전)·1440(후) → 1920 | 왼쪽 272·432, 오른쪽 312·632 (모든 열 변함) | 왼쪽 343, 오른쪽 392 그대로, 문서 영역 667·1147 |
| 오른쪽 열 둘 다 숨김 | 왼쪽 352 → **591** | 왼쪽 343 그대로, 문서 영역 1225 |
| 다시 보임 | 왼쪽 392, 오른쪽 392 (472였음) | 343 / 392 그대로(보이는 순서 둘 다) |
| 오른쪽 542로 넓힌 뒤 Query Library → Agent 순서로 숨기고 같은 순서로 보임 | 오른쪽이 기본 25%로 돌아감 | 542 그대로(왼쪽 443도 그대로). 왼쪽 열 같은 순서, 오른쪽 세 도구 창(Properties 탭 포함)도 같음 |
| Query Manager(아래) 위 경계를 위로 100 | (위 분할 0.5) | 위쪽 영역만 598 → 498, Query Manager 257 → 357, 열 폭 그대로 |
| 창 높이 1000 → 800 → 1000 (Query Manager 보임) | 위·아래가 반씩 | Query Manager 257 그대로, 위쪽 영역만 바뀜 |
| 분할선 두 번 누르기 | 반으로 나눔 | 그대로(1176 → 1176) |
| 0.1.4가 저장한 배치(왼쪽 362, 오른쪽 572, Properties 탭) | | 361 / 573으로 열림(반올림 1px), 탭 묶음 그대로 |
| 최대화(2575×1407)에서 저장 → 다시 시작 | | 왼쪽 423 → 422, 오른쪽 512 → 512. 최대화를 풀어도(1600) 422 / 512 |

- 회귀 테스트는 실행하지 않았다(요청 없음). 영향받을 수 있는 기능: 도구 창 끌어 놓기·숨기기·보이기, Reset Window Layout, 떠 있는 창, 배치 저장·복원.

#### 남은 원인: 문서 영역의 최소 크기 (2026-11-12, 앱 변경 #68)

사용자 보고(2026-11-12, #218이 들어간 devel 빌드, 150%, 실제 마우스로 끌기): "우측 패널이 여전히 좌측 패널의 크기에 영향을 주고 있다. 우측 패널을 키우면
좌측 패널의 크기가 줄어든다. 우측 패널을 줄이는건 영향이 없다."

- **원인:** 오른쪽 경계(바깥 분할선)를 왼쪽으로 끌면 안쪽 분할 `[왼쪽 열 | 문서 영역]`이 좁아지고, #218의 resizeWeight로 그 변화는 문서 영역이 갖는다.
  그런데 `JSplitPane`은 한쪽을 최소 크기보다 작게 만들지 않고(`BasicSplitPaneUI.BasicHorizontalLayoutManager.distributeSpace`) 모자란 만큼 다른 쪽에서 가져간다.
  문서 영역(`ToolWindowDocking.DocumentsDockable`)의 최소 크기는 내용에서 나왔고, 내용의 최소 크기는 보이지 않는 탭까지 포함한 가장 넓은 내용이었다.
  실행 중 덤프(150%, 논리 픽셀):
  - 쿼리 창(빈 창, 결과, Messages, Query Library 편집 창 모두): **753**. 결과 영역 탭 창(`JTabbedPane`)의 최소 폭은 모든 탭 내용의 최소 폭 중 가장 큰 값이고,
    숨은 "실행 계획" 탭의 [도구 막대 249 + "실행 계획이 없습니다. 예상 계획을 표시하거나(Ctrl+L)…" 레이블 전체 폭 504]가 753이었다.
    그 밖에 결과 그리드 패널 624(숨은 차트 보기 도구 막대 492 + 값 패널 120 + 분할선), 결과 아래 줄 297. 100%에서는 816.
  - 시작 화면: 420(가로 로고 `WelcomePanel.LockupView`, 최소 = 선호 = 지금 폭에서 나온 크기, 최대 420).
  - 최소 높이 366(편집기 217 + 결과 143 + 분할선).

  1920 화면을 150%로 쓰면 창 폭이 1280(논리 픽셀)이라 기본 배치에서 문서 영역(약 660)이 이미 최소 폭 753보다 좁다. 그래서 오른쪽 열을 넓히는 만큼
  왼쪽 열이 줄고(최소 99까지), 줄일 때는 남는 폭이 모두 문서 영역으로 가서 왼쪽 열은 그대로였다(한쪽 방향만). 1600 창에서도 문서 영역이 753에 닿을 때까지만
  바르게 동작했다. Query Manager처럼 아래에 있는 도구 창의 위아래 방향도 같은 원인이었다(문서 영역 아래 도구 창이 Query Manager 경계를 끌 때 줄었다).
- **고친 것(`ToolWindowDocking`):**
  - `DocumentsDockable.getMinimumSize`: 내용 대신 고정 100×100(논리 픽셀, `DOCUMENTS_MINIMUM_SIZE`). 내용은 더 좁게 배치된다: 문서 탭 줄과 결과 탭 줄은 스크롤
    단추, 레이블은 말줄임표, 그리드는 가로 스크롤, 도구 막대(결과 아래 줄, 그리드 위 "가상 키 정하기")와 Query Library 편집 창 머리줄은 오른쪽이 잘린다.
    도구 창 카드 최소 폭(머리말, 약 99)과 같은 크기다.
  - 문서 영역이 그 최소에 닿은 뒤에도 끄는 쪽이 아닌 열이 줄지 않게: 문서 영역을 둘러싼 분할선을 누르는 동안(AWT 이벤트 리스너가 누르기부터 놓기까지 기억)
    그 분할의 문서 영역 쪽에 있고 문서 영역과 같은 방향의 다른 분할로 나뉜 도구 창(`isKeptByDividerDrag`, 오른쪽 경계를 끌 때 왼쪽 열)은 지금 크기가
    최소 크기다. 분할선 자신의 끌기 처리(`BasicSplitPaneDivider.DragController`)가 누를 때 이 최소 크기로 끌 범위를 정하므로 분할선이 문서 영역 최소에서 멈춘다.
    분할선 양옆의 도구 창과 다른 분할은 자기 최소 크기 그대로라 왼쪽 경계로 왼쪽 열을 줄이는 것은 전과 같다.
    분할선에 리스너를 붙이지 않은 것은 분할선의 처리보다 먼저 받아야 하고, 테마를 바꾸면 분할선이 새로 만들어지기 때문이다.
    놓은 뒤 도구 창의 모든 상위 컨테이너를 직접 무효화한다. `invalidate()`는 이미 무효인 상위에서 멈추는데, 끄는 동안 무효였던 상위가 그 사이 계산한 최소 크기를
    다시 배치된 뒤에도 갖고 있어 왼쪽 열이 계속 그 폭 아래로 줄지 않았다(확인 중 발견).
- 창을 줄이면 문서 영역이 100에 닿을 때까지 문서 영역만 줄고, 그다음은 전처럼 `JSplitPane`이 옆 열을 줄인다(위 "알려진 한계", 이제 100에서). 키보드로 분할선을
  옮기는 것(F8)은 이 리스너를 거치지 않는다(바꾸지 않음).

확인(2026-11-12, `-Pproduct-chromite-swing` BUILD SUCCESS, 제품 사본 하나, JBR 25 `-vm`, 작업 공간·`-configuration`·`CHROMITE_DATA`·keyring을 작업 폴더로,
Windows 11 150%와 `-Dsun.java2d.uiScale=1`, 한국어, SQLite 시험 연결). 프로세스 안 시험 에이전트(Attach API)가 EDT에서 분할선에 마우스 누르기·끌기(10단계)·놓기
이벤트를 보냈다(분할선 자신의 끌기 처리, OS 입력 없음). 고치기 전은 같은 devel 빌드. 숫자는 논리 픽셀, 창 1600×1000, 왼쪽 열 / 문서 영역 / 오른쪽 열.

| 경우 (150%) | 고치기 전 | 고친 뒤 |
|---|---|---|
| 시작 화면, 오른쪽 경계를 왼쪽으로 400 | 272/978/312 → 272/578/712 | 343/827/392 → 343/427/792 |
| 시작 화면, 오른쪽 경계를 끝까지 왼쪽으로 | **99**/420/1043 | 343/100/1119 |
| 빈 쿼리 창, 오른쪽 경계를 왼쪽으로 400 | 343/827/392 → **99**/753/710 | 343/827/392 → 343/427/792 |
| 빈 쿼리 창, 끝까지 왼쪽으로 | 99/753/710(더 움직이지 않음) | 343/100/1119 |
| 결과 그리드, Messages(한 줄 긴 오류), Query Library 편집 창(탭 4개) | 빈 쿼리 창과 같음 | 빈 쿼리 창과 같음 |
| 위 모든 상태, 오른쪽 경계를 끝까지 오른쪽으로 | 왼쪽 99 그대로(이미 줄어 있음), 오른쪽 99 | 왼쪽 343 그대로, 오른쪽 99, 문서 영역 1120 |
| 창 1280×690(1920 화면 150%), 결과 그리드 | Reset Window Layout 뒤 이미 99/753/390, 오른쪽 경계 끌기가 움직이지 않음 | 272/658/312, 왼쪽으로 60 → 272/598/372, 끝까지 → 272/100/870 |
| 왼쪽 경계를 오른쪽으로 400 / 끝까지 / 끝까지 왼쪽으로 | 417(753에서 멈춤) / 417 / 99, 오른쪽 392 그대로 | 743 / 1070(문서 100) / 99, 오른쪽 392 그대로 |
| 창 폭 1600 → 1300 → 1000 → 800 → 700 | 왼쪽 343 → 117 → 99, 오른쪽 392 → 110 | 문서 영역만 827 → 527 → 227 → 100, 그다음 왼쪽 270 → 170, 오른쪽 392 그대로 |
| 창 1100에서 오른쪽 열 둘 다 숨기고 보이기 | 99/753/210 → 숨김 99/969 → 99/752/211 | 343/327/392 → 숨김 343/725 → 343/327/392 |
| 한 열의 위아래(Query Library 아래 경계를 끝까지) | 열 폭 그대로 | 열 폭 그대로, Agent 높이만 225 ↔ 743 |
| 결과 영역 위 경계를 끝까지 위·아래로 | 열 폭·높이 그대로 | 같음 |
| Query Manager(창 아래 가장자리) + 문서 영역 아래에 Registered Servers, Query Manager 위 경계를 끝까지 위로 | 문서 아래 Registered Servers 178 → **79** | Registered Servers 178 그대로, 문서 영역 413 → 143(오른쪽 열 최소 높이 327에서 멈춤) |
| 같은 배치, Registered Servers 위 경계를 끝까지 위로 | 문서 영역 366에서 멈춤 | 문서 영역 100에서 멈춤 |
| Query Library를 떠 있는 창으로, Agent를 그 아래에 | 메인 창 왼쪽 343 그대로 | 같음. 떠 있는 창을 900으로 넓히고 안 분할선을 위로 150: 237 → 111(반씩 규칙 그대로) |

- 100%(`-Dsun.java2d.uiScale=1`)도 같은 결과다(고치기 전 쿼리 창 최소 폭 816, 오른쪽으로 400 끌면 왼쪽 341 → 99. 고친 뒤 왼쪽 341 그대로, 모든 경우 위 표와 같은 모양).
- 회귀 테스트는 실행하지 않았다(요청 없음). 영향받을 수 있는 기능: 분할선 끌기 전반(도구 창 사이, 결과 영역), 좁은 문서 영역에서의 편집기·결과·Query Library
  편집 창 배치, 창 크기 바꾸기, 떠 있는 창.

## 빈 문서 영역 (2026-11-06)

사용자 결정(2026-11-06): "Welcome"/"시작" 문서 탭을 없앤다. 문서가 하나도 열려 있지 않으면 가운데 문서 영역 자체가 시작 내용을 바탕으로 보인다(IDE의 빈 편집기 화면).
첫 문서가 열리면 사라지고 마지막 문서를 닫으면 돌아온다. 탭이 아니므로 닫을 것도, Window 메뉴의 문서 목록에 나올 것도 없다.

| 파일 | 바뀐 것 |
|---|---|
| `WelcomePanel`(새 파일) | 가로 로고(JSVG 벡터), 안내 두 줄, 단축키 세 줄(New Query Ctrl+N, Open File Ctrl+O, Registered Servers Ctrl+Alt+G) |
| `MainFrame` | 문서 카드 안을 `CardLayout`(문서 탭 / 빈 화면)으로, 문서 탭이 추가·삭제될 때 전환(`updateDocumentCard`). Welcome 탭 만들기 코드 삭제 |
| `icons/brand/lockup-light.svg`, `lockup-dark.svg`(새 파일), `tools/branding/gen_app_icons.py` | PR #41의 가로 잠금 로고(심볼 + "CHROMITE" + "DATABASE WORKBENCH", 원래 로고 글자)를 생성기가 Swing 번들에도 쓴다(여백 0, 바탕 없음). 손으로 복사하지 않는다 |
| `CoreMessages`(`_ko`) | 쓰지 않게 된 `main_welcome`(탭 제목 "Welcome"/"시작") 삭제. 안내 문구 `main_welcome_hint`, `main_welcome_next`는 그대로 씀 |
| `ChromiteIcons` | 주석만: 로고 아이콘(`getLogoIcon`)은 이제 About만 씀 |

- **로고:** 라이트 테마는 남색 글자 판(`lockup-light.svg`), 다크 테마는 흰 글자·회색 부제 판(`lockup-dark.svg`). 그릴 때마다 현재 테마를 보고 JSVG로 화면 배율에 맞게 벡터로 그린다(150%에서 선명).
  바탕 상자 없이 편집기 바탕(`Chromite.editorBackground`) 위다. 테마를 바꾸면 바로 바뀐다.
- **크기:** 가운데 정렬, 최대 너비 420(논리 픽셀), 문서 영역이 좁으면 양쪽 여백 32를 남기고 줄인다(최소 80).
- **글자:** 안내 두 줄(영어 "Expand a connection in Object Explorer…", "Right-click a connection and choose New Query (Ctrl+N)…", 한국어 그대로)과 단축키 이름은 `text.secondary`(`Chromite.secondaryForeground`), 작은 글꼴(FlatLaf `small`).
  단축키 줄은 메뉴와 같은 `Action`의 이름·단축키에서 만들고, 이름 끝의 "…"는 뺀다.
- **결과 카드:** 문서가 없으면 숨기므로 빈 화면이 문서 영역을 다 쓴다(2026-11-07 "Results 자동 숨김". 그 전에는 "결과가 없습니다" 자리 표시가 아래에 있었다).
- 이전 시작 탭의 정사각 아이콘 로고(128)와 큰 제품명 글자는 없앴다(가로 로고에 제품명이 있음).
- **전환 시점(2026-11-07 수정):** 빈 화면 ↔ 문서 탭 전환(`updateDocumentCard`)은 `EditorTabbedPane`의 `insertTab`·`removeTabAt`이 **끝난 뒤** 부른다.
  처음에는 문서 탭의 `ContainerListener`에서 불렀는데, 컨테이너 이벤트는 탭 추가 도중에 오고 `BasicTabbedPaneUI`는 탭마다의 제목 뷰(`htmlViews`)를
  자기 컨테이너 리스너에서 맞춘다. `updateUI`(테마 전환)가 그 리스너를 우리 리스너 뒤에 다시 붙이므로, 테마를 바꾼 뒤 탭을 모두 닫고 새로 열면
  `CardLayout.show`의 즉시 레이아웃이 UI보다 먼저 돌아 `ArrayIndexOutOfBoundsException`(`BasicTabbedPaneUI.getTextViewForTab`)이 났고,
  `insertTab`이 중간에 끊겨 탭 영역이 계속 깨졌다(선택 -1, 그릴 때마다 같은 예외). `invokeLater`로 미루지 않은 것은 전환이 늦으면 같은 이벤트 안의
  코드가 아직 숨은 탭 창을 볼 수 있기 때문이다(포커스 요청, `isShowing`). 다른 탭 창(Results 탭, 도구 창 탭, 대화상자 탭)에는 컨테이너 리스너가 없고, 선택 변경 리스너는 `updateUI` 중에 불리지 않는다.

### 확인 (2026-11-06)

"도구 창 도킹 — 확인"과 같은 실행에서 캡처했다: 한국어(OS 기본)·영어(`-nl en`) × 라이트·다크 × 1920·1280.
문서 탭이 없을 때 빈 화면, New Query로 탭이 생기면 문서 탭, 탭을 모두 닫으면 다시 빈 화면(카드 전환을 에이전트로 확인).

## Results 자동 숨김 (2026-11-07)

사용자 결정(2026-11-06, "DataGrip도 이렇게 동작한다"): 아래 Results 카드(Results / Messages / Execution plan 탭과 쿼리 상태 줄)는 **활성 문서 탭이 쿼리 창일 때만** 보인다.

| 활성 문서 | Results 카드 | Ctrl+R, View > Results |
|---|---|---|
| 없음(빈 문서 영역) | 숨김. 빈 화면(로고)이 문서 영역을 다 쓴다 | 꺼짐, 도구 설명 "Results (Ctrl+R): open or activate a query window first" / "결과(Ctrl+R): 먼저 쿼리 창을 열거나 활성화하십시오" |
| 쿼리 창(새 쿼리, 파일, 스크립트·개체 정의 편집 창) | 그 쿼리 창에서 숨기지 않았으면 보임 | 켜짐. 그 쿼리 창의 Results를 숨기고 보임 |
| 다른 문서(테이블 디자이너, ER 다이어그램, Activity Monitor·Find Objects 같은 도구 문서, DDL 탭) | 숨김 | 꺼짐 |

- **쿼리 창마다 기억:** Ctrl+R, View 메뉴, 탭 줄의 — 단추로 숨긴 것은 그 쿼리 창에만 남는다. 쿼리 A에서 숨기고 쿼리 B로 가면 B는 보이고, A로 돌아오면 다시 숨김이다.
  실행(F5)·예상 실행 계획(Ctrl+L)·실제 계획과 함께 실행은 지금처럼 그 쿼리 창의 Results를 다시 보인다(`showResults`/`showPlan`이 사용자 선택을 "보임"으로 바꿈).
- **크기:** Results 높이는 하나(전역)이고, 숨길 때 기억해 다시 보일 때 쓴다. 문서를 바꿔 숨겼다가 돌아와도, 다시 시작해도(`results.size`) 같은 높이다.
  사용자가 높이를 바꾸지 않았으면 기본 높이를 쓴다. 설정 저장소는 기본값과 같은 값을 저장하지 않으므로(`SplitHost.load`), 기본 높이를 바꾸면 높이를 바꾼 적 없는 사용자에게도 새 기본값이 적용된다.
- **Window > Reset Window Layout:** 기본 도킹 배치, Results 기본 높이(280. 2026-11-07 사용자 결정으로 220에서 바꿈, `MainFrame.DEFAULT_RESULTS_HEIGHT`), 열린 모든 쿼리 창의 "숨김"을 지운다(기본 = 보임). 쿼리 창이 활성이 아니면 숨긴 채로 둔다.
- **쿼리 상태 줄:** 지금처럼 Results가 보이면 Results 카드 아래, 숨겨져 있으면 문서 카드 아래(편집기 아래)다. 쿼리 창이 아니면 상태 줄이 없다.
  (2026-11-08부터 활성 쿼리 창의 칸은 Results 표시와 상관없이 메인 창 상태 표시줄에 있다, "상태 표시줄의 쿼리 창 칸".)
  활성 문서가 바뀔 때 먼저 Results를 보이거나 숨기고(`SplitHost.update`) 그다음 상태 줄을 끼우므로 두 위치가 항상 맞다.

### 설계

- **근본 원인:** 지금까지 Results 표시 여부는 `ToolWindow.SplitHost`가 가진 전역 상태 하나(카드의 `isVisible`, 설정 `results.visible`)였다. 그래서 문서를 바꿔도 그대로였고
  빈 문서 영역·다른 문서에서도 자리 표시 내용이 있는 Results 카드가 공간을 차지했다. 표시 여부를 문서별 규칙으로 바꾸기 위해 상태의 주인을 바꿨다.
- **`ToolWindow.SplitHost.Context`(새 인터페이스):** "지금 보일지"(`isShown`)와 "사용자가 고른 것 기억"(`setShown`). `SplitHost`는 자기 상태를 갖지 않고
  `setShown`(View 메뉴, — 단추, 명령)을 Context에 넘긴 뒤 `update()`로 Context가 말하는 대로 카드를 보이거나 숨긴다. 크기 기억·분할선 0·테마 전환을 위해 카드를 빼지 않고 감추는 방식은 그대로다.
- **`MainFrame`의 Context:** 활성 문서가 `SqlEditorPanel`이고 그 편집기에 숨김 표시(클라이언트 속성 `chromite.resultsHidden`)가 없으면 보임. 사용자 선택은 활성 쿼리 창의 클라이언트 속성에 쓴다.
  표시를 편집기 객체에 두어 편집기를 닫으면 같이 사라진다(따로 지울 목록이 없고, 동시 작업 중인 `SqlEditorPanel`을 고치지 않는다).
- **적용 시점:** 문서 탭이 바뀔 때(`activeEditorChanged`, 마지막 탭을 닫을 때 포함) `resultsSplit.update()`. 활성 문서가 정하는 값이라 저장하지 않는다.
- **토글 끄기:** `updateQueryActions`가 Results 토글 `Action`을 쿼리 창이 없으면 끄고 도구 설명을 넣는다(Activity Monitor 단추와 같은 방식). 꺼진 메뉴 항목의 단축키(Ctrl+R)는 동작하지 않는다.
- **도킹 배치와 충돌 없음:** Results는 도킹 대상이 아니라 배치 파일에 없다. 배치 파일·`<id>.restorePlace`는 그대로다.

### 바뀐 파일

| 파일 | 바뀐 것 |
|---|---|
| `ToolWindow` | `SplitHost.Context` 추가, `SplitHost`가 표시 여부를 Context에서 읽음(`update`), `reset`은 크기만, `load`/`save`는 크기만 |
| `MainFrame` | Results Context(활성 쿼리 창마다 숨김 기억), 문서 탭이 바뀔 때 `update`, 쿼리 창이 없으면 Results 토글 끔, Reset Window Layout이 쿼리 창들의 숨김을 지움, 클래스 Javadoc |
| `internal/CoreMessages`(`_ko`) | 꺼진 Results 토글의 도구 설명 `main_results_unavailable_tip` 추가 |

지운 코드(규칙 4): 설정 `results.visible`(`PREF_VISIBLE_SUFFIX`, 읽기·쓰기), 쿼리 창이 없을 때 Results / Messages / Execution plan 탭의 자리 표시
(`resultsPlaceholder`·`messagesPlaceholder`·`planPlaceholder`, `createPlaceholder`, 문구 `main_no_results`·`main_no_messages`·`main_no_plan`). 쿼리 창이 없으면 탭은 내용 없이(`null`) 숨겨진다.
예전 작업 공간에 남은 `results.visible` 값은 읽지 않는다(지우지는 않음).

### 확인 (2026-11-07)

빌드 `-Pproduct-chromite-swt,product-chromite-swing` BUILD SUCCESS. Windows 11, 150%, JBR 25(`-vm ...\server\jvm.dll`), 개인 작업 공간 둘(하나는 `-nl en`).
프로세스 안 EDT 시험 에이전트(OS 입력 없음, 리플렉션으로 상태 읽기)로 조작했다. SQL Server 2022 시험 DB `chr_results_autohide`(Customer, Orders).

| 경우 | 결과 |
|---|---|
| 빈 문서 영역 | 카드 숨김, 분할선 0, 빈 화면 높이 = 문서 영역 높이(686). Results 토글·View 메뉴 항목 꺼짐과 도구 설명, Ctrl+R 눌러도 그대로 |
| 쿼리 창 열고 F5 | 보임(높이 220), 상태 줄은 Results 아래 |
| 테이블 디자이너, ER 다이어그램, DDL 탭, Activity Monitor | 숨김, 토글 꺼짐, 상태 줄 없음. 쿼리 창으로 돌아오면 보임(같은 높이) |
| 쿼리 A에서 Ctrl+R → 새 쿼리 B → A → B | A 숨김(상태 줄은 편집기 아래) → B 보임 → A 숨김 → B 보임 |
| B의 — 단추 → View > Results | 숨김 → 보임 |
| 숨긴 A에서 F5 / 숨긴 A에서 Ctrl+L | 다시 보임(Results·Messages 탭) / 다시 보임(Execution plan 탭) |
| 모두 닫기 | 숨김, 빈 화면이 문서 영역을 다 씀 |
| 높이 기억 | 320으로 바꾸고 디자이너로 갔다가 돌아옴 → 320. 300으로 바꾸고 끝냄 → 다시 시작 뒤 쿼리 창 높이 300(`results.size=300`), `results.visible` 저장 안 함 |
| Reset Window Layout | 숨긴 쿼리 창이 활성일 때 → 보임, 높이 220. 디자이너가 활성일 때 → 숨김 유지, 쿼리 창으로 가면 보임 |
| 다시 시작 | 빈 문서 영역에서 숨김으로 시작, 다크 테마 유지 |

- 한국어(OS 기본)와 영어(`-nl en`), 라이트·다크로 캡처했다.
- 회귀 테스트는 실행하지 않았다(요청 없음). 영향받을 수 있는 기능: Results 숨기기·보이기(Ctrl+R, View 메뉴, — 단추), 실행·실행 계획 뒤 Results 표시, 쿼리 상태 줄 위치,
  Reset Window Layout, 창을 닫을 때 Results 높이 저장, 테마 전환 뒤 숨겨져 있던 결과 컴포넌트 모양.

## 오류 문구 (2026-11-07)

사용자 보고(2026-11-07, 테이블 복사 화면): 오류 문구가 `com.seizia.chromite.DBRuntimeException: Error while finishing result set fetching into '…':`로 시작했다.
화면 문구에 "dbeaver"와 Java 클래스 이름이 나오면 안 된다(브랜딩 규칙). 같은 날 보고된 백업·복원 메시지 끝의
`Service 'com.seizia.chromite.runtime.ui.UIServiceSystemAgent' not found`(followups #40)도 같은 묶음으로 고쳤다.

### 근본 원인

- **예외 → 문구를 곳곳에서 따로 만들었다.** Swing 번들의 30여 곳이 `CommonUtils.getAllExceptionMessages(e)`, `e.getMessage()`,
  `CommonUtils.getRootCause(e).getMessage()`로 문구를 만들었다. `getAllExceptionMessages`는 각 예외의 `getMessage()`를 이어 붙일 뿐이라
  `Throwable(Throwable cause)` 생성자로 만든 예외(메시지 = 원인의 `toString()` = `패키지.클래스: 메시지`)가 사슬에 있으면 클래스 이름이 그대로 나온다.
  모델 계층의 `GeneralUtils.getExceptionMessage`(작업 상태 `IStatus`의 메시지)도 클래스가 `toString()`을 선언하면 `toString()`을 쓴다.
  메시지가 없는 예외는 빈 문구가 되었고, JVM이 만든 NPE 문구(`Cannot invoke "org.jkiss…"`)는 패키지 이름을 담는다.
- **`UIServiceSystemAgent`가 Swing 제품에 없었다.** 네이티브 도구 처리기(`AbstractNativeToolHandler.notifyToolFinish`, `com.seizia.chromite.tasks.native`
  `AbstractNativeToolHandler.java:270`)가 작업이 끝나면 `DBWorkbench.getService(UIServiceSystemAgent.class)`를 부르고, 서비스가 없으면
  `DBWorkbench.getService`(`com.seizia.chromite.model` `DBWorkbench.java:86-92`)가 `log.debug("Service '…' not found")`를 남긴다. 작업 스레드의 로그는
  작업 출력(`Log.setLogWriter`)으로 가므로 메시지 페이지에 그대로 찍혔다. SWT 제품은 `com.seizia.chromite.core/plugin.xml:1112`의
  `com.seizia.chromite.service` 확장으로 `UIServiceSystemAgentImpl`(트레이 알림)을 등록하는데, Swing 제품에는 이 번들이 없다.

### 구조

| 클래스 | 역할 |
|---|---|
| `ErrorText`(새) | 예외·`IStatus` → 화면 문구의 유일한 변환기. `describe`(여러 줄), `describeMessages`(SQL 머리말이 따로 있는 곳), `describeLine`(상태 줄·셀·도구 설명), `summary`(가장 안쪽 메시지, 표 셀), `describe(IStatus)`, `clean`(모델이 넘긴 문자열), `stackTrace`, `isStackTraceLine` |
| `ErrorDialog`(새) | 오류 대화상자 본문: 문구 + 접힌 **자세히**(스택 추적) + **복사**. `JOptionPane`의 메시지 자리에 들어가므로 단추(확인, 중지/다시 시도/건너뛰기)는 호출하는 쪽이 정한다. 인라인 오류 영역용 `DetailsButton`("자세히") |
| `SwingSystemAgent`(새) | `UIServiceSystemAgent`의 Swing 구현. `plugin.xml`의 `com.seizia.chromite.service` 확장으로 등록(SWT와 같은 방식). 오래 걸린 작업이 끝나면 알림 창(`NotificationToast`)으로 알린다 |
| `internal/ErrorMessages`(새, `_ko`) | 위 문구. `CoreMessages`는 같은 날 PR #55가 고쳐 병합 충돌을 피하려고 따로 두었다 |

### 문구 규칙 (`ErrorText`)

1. 원인 사슬을 따라(같은 예외는 한 번, `SQLException.getNextException()` 사슬 포함: 배치 오류의 실제 원인이 거기 있다) 각 예외의 `getLocalizedMessage()`를 한 줄씩 모은다.
2. 메시지 앞의 예외 클래스 이름(`java.sql.SQLException: `, `Caused by: …`)을 떼고, 여러 겹이면 모두 뗀다. 클래스 이름뿐인 메시지는 버린다.
   "클래스 이름"은 소문자로 시작하는 패키지 + 대문자로 시작하는 이름이고, 그 이름이 사슬에 있는 예외 클래스이거나 `Exception`/`Error`/`Throwable`/`Warning`/`Fault`로 끝날 때만이다
   (`dbo.Table: …` 같은 DB 개체 이름은 건드리지 않는다).
3. 문장 안의 제품·플랫폼 패키지 이름(`org.jkiss.`, `com.seizia.`, `org.eclipse.`, `java.`, `javax.`, `jdk.`, `sun.`, `/` 표기 포함)은 단순 이름만 남긴다.
   다른 점 이름(`sales.dbo.Orders`, 드라이버 클래스 `org.postgresql.Driver`)은 사용자에게 필요한 정보라 그대로 둔다.
4. 앞 줄에 이미 들어 있는 메시지는 버리고, 바로 앞 줄을 품은 더 긴 메시지는 앞 줄을 대신한다(DBeaver 래퍼가 원인 메시지를 반복하는 경우).
5. 메시지가 인자뿐인 예외는 종류 이름을 붙인다: 알 수 없는 호스트, 파일을 찾을 수 없음(`NoSuchFileException`), 파일이 이미 있음, 액세스 거부, 폴더가 비어 있지 않음, 폴더가 아님, 클래스를 찾을 수 없음.
6. JVM이 코드를 설명하는 예외(`NullPointerException`, `ClassCastException`, `IndexOutOfBoundsException`, `ArrayStoreException`)의 메시지는 보이지 않는다.
7. 보여 줄 메시지가 하나도 없으면 "예기치 않은 오류가 발생했습니다(메모리 부족)"처럼 일반 문구 + 가장 안쪽 종류(메모리 부족, 스택 오버플로, 취소됨, 시간 초과, 입출력 오류, 내부 오류)만 보인다.
8. DB 오류 번호·SQLSTATE: `DBDatabaseException`이 메시지에 이미 넣는다(`SQL 오류 [208] [S0002]: …`). 문구에 번호나 상태가 없을 때만 쿼리 메시지 머리말과 같은 꼴
   (`메시지 208, 상태 S0002`, `EditorMessages.editor_sql_error_*`와 같은 용어)로 마지막 줄에 붙인다. 쿼리 메시지 탭은 머리말에 이미 있으므로 붙이지 않는다(`describeMessages`).
9. `IStatus`: 상태 메시지(정리한 것)와 상태의 예외 문구를 같은 중복 규칙으로 모은다. 대화상자의 자세히에는 상태 트리의 첫 예외 스택 추적을 넣는다.

**설계 결정 — 스택 추적은 접힌 자세히에만:** 스택 추적에는 패키지 이름(`com.seizia.chromite…`)이 그대로 있다. 버그 보고에 필요하므로 지우지 않고,
처음 보이는 문구에는 넣지 않으며, 오류 대화상자의 접힌 "자세히"(펼치면 고정폭 글꼴, 14줄)와 "복사"(문구 + 스택 추적을 클립보드로)로만 볼 수 있게 했다.
인라인 오류 영역(테이블 복사·데이터 전송의 진행 페이지, 백업·복원의 메시지 페이지)은 실패하면 "자세히" 단추가 나타나 같은 대화상자를 연다.
쿼리 메시지 탭, 상태 줄, 표 셀, 도구 설명에는 자세히를 두지 않았다(서버 오류는 스택 추적이 쓸모없고, 공간이 없다). 스택 추적은 지금처럼 디버그 로그에 남는다.

### 적용한 곳

| 위치 | 전 | 후 |
|---|---|---|
| `SwingPlatformUI.showError(…, Throwable)`, `showError(…, IStatus)` | `getAllExceptionMessages`, 상태 메시지 그대로 | `ErrorText.describe` + `ErrorDialog`(자세히·복사) |
| `SwingPlatformUI.showErrorStopRetryIgnore`(데이터 전송 중 "실행 오류") | `getAllExceptionMessages` | 같은 규칙 + 자세히·복사, 단추는 그대로 |
| `SwingPlatformUI.showError(title, message)`, `showMessageBox(…, true)`, 알림 창 | 모델 문자열 그대로 | `ErrorText.clean` |
| `DataTransferWizard` 진행 표 메시지 열 / 오류 영역 | `getRootCause().getMessage()` / `getAllExceptionMessages` | `summary` / `describe` + "자세히" |
| `DatabaseTaskDialog`(백업·복원) 메시지 페이지·스크립트·준비 오류 | `getAllExceptionMessages`, `JOptionPane` | `describe`, `ErrorDialog`, 실패 뒤 "자세히" |
| `SqlServerBackupDialog`·`SqlServerRestoreDialog` | `SQLServerBackupRestore.getErrorText`(SQL 아닌 오류는 가장 안쪽 메시지만) | SQL 오류는 서버 메시지 전부(그대로), 그 밖은 `describe` |
| `NativeBackupRestoreDialog` 메시지 페이지 | `\tat`, `\t...` 줄만 뺌 | 스택 추적 머리줄(`…Exception: …`, `Caused by:`, `Suppressed:`)도 빼고 남은 줄은 `clean` |
| `SqlEditorPanel` 메시지 탭(쿼리 오류 머리말 아래, 준비 오류, 실제 계획, 작업 상태 오류), 쿼리 기록 | `getAllExceptionMessages`, `status.getMessage()` | `describeMessages` / `describe` / `describe(IStatus)` |
| `SqlPlanExplainer`, `ActualPlanReceiver`(실행 계획 탭) | `getAllExceptionMessages` | `describe` |
| `ResultSetGrid`(저장 오류, 잘못된 값), `ResultSetGridReceiver`(셀 읽기 오류), `ResultSetEditModel`(읽기 전용 이유), `ResultSetViewerPanel`(다시 읽기 오류), `ResultSetValuePanel`(값 읽기, JSON·XML 오류) | `getMessage()`, `getAllExceptionMessages` | `describeLine` / `describe` |
| `LockManagerPanel`, `SessionManagerPanel`(관리 도구 상태 줄·도구 설명), `ObjectSearchPanel`(개체 찾기 문제 목록) | `getMessage()` | `describeLine` |
| `QueryScheduler`(예약 쿼리 실행 기록·알림), `QueryParameterForm`(조회 값 오류), `QueryParameterBinder`·`QueryLibraryParameter`(매개 변수 값 오류) | `getAllExceptionMessages`, `getMessage()` | `describe` / `describeLine` |
| `ConnectionSettingsPanel`(URL·드라이버 속성 오류), `RegisteredServerCommands`(그룹 이름 검사), `PropertiesPanel`, `DatabaseCopyPages`·`DataImportWizard`(DDL 미리 보기, 파일 미리 보기), `ChromiteSwingApplication`(시작 오류) | `getMessage()`, `getAllExceptionMessages` | `describe` / `describeLine` |
| `ProgressDialog.runTask` | 감싼 오류 `"Internal error"`(영어) | `ErrorMessages.error_unexpected`(지역화) |
| `SwingConnectionService`(연결 실패 대화상자) | 제목 = 모델 Job 이름 `Connect to 'X'`(영어) | 제목 "연결", 문구 "'X'에 연결하지 못했습니다." |
| `ConnectionCommands.disconnect` | 제목 = `Disconnect from 'X'`(영어) | 제목 "연결 끊기", 문구 "'X'의 연결을 끊지 못했습니다." |

그 밖의 오류 대화상자(테이블 디자이너, 개체 탐색기, ER 다이어그램, 쿼리 라이브러리, 연결 대화상자, 보안 편집기, 가져오기·내보내기 등)는 모두 `DBWorkbench.getPlatformUI().showError`를 거치므로 위 첫 줄로 함께 바뀐다.

### 사용자의 취소는 오류가 아님 (2026-11-22, 앱 변경 #167)

규칙: 사용자가 누른 취소는 오류 창을 열지 않고 실패로 말하지 않는다. 실제 오류(권한 없음, 연결 끊김, 문장 시간 초과, 다른 세션이 끊은 세션)는 전처럼 오류 창에 같은 글로 보인다.

- **판단은 한 곳:** `ErrorText.isUserCancel(Throwable)`. 아무 뜻도 더하지 않는 감싸개(`InvocationTargetException`, `UndeclaredThrowableException`,
  `ExecutionException`, `CompletionException`, 클래스가 정확히 `DBException`·`DBDatabaseException`·`DBCException`·`DBRuntimeException`·`RuntimeException`인 것)를
  원인 쪽으로 벗긴(`ErrorText.unwrap`) 예외가 `DBInterruptedException`, `InterruptedException`, `ClosedByInterruptException`, `OperationCanceledException`,
  `CancellationException`이면 취소다. `IStatus`는 심각도가 `CANCEL`이거나, 자식 없는 상태의 예외가 취소일 때다.
- **받지 않는 것:** 제 종류가 있는 감싸개 안의 취소(테이블 디자이너의 `PartialSaveException`, 보안·유지 관리 스크립트의 `ExecutionException`): 쓰기에서 무엇이
  적용됐는지 알리므로 오류 창을 그대로 연다. 드라이버 오류(취소를 알리는 것도): 문장 시간 초과·다른 세션이 보낸 취소가 같은 코드(PostgreSQL 57014, Oracle ORA-01013,
  MariaDB·MySQL 1317, SQL Server HY008)를 쓰므로 예외만 보고는 사용자의 취소인지 모른다.
- **드라이버의 취소 오류:** 취소를 누른 것을 아는 `ProgressDialog.runTask`가 정한다. 취소를 누른 뒤 작업이 감싸개만 두른 드라이버 오류로 끝났고 연결의 오류 도우미가 그것을
  `EXECUTION_CANCELED`로 보면(`DBExecUtils.isExecutionCanceled`) `DBInterruptedException`(원인으로 그 오류)으로 돌려준다. 그래서 `DBInterruptedException`을
  잡는 호출은 드라이버의 취소도 취소로 처리한다. 문구를 맞춰 보지 않는다.
- **적용한 곳:** `SwingPlatformUI.showError(…, Throwable)`, `showError(…, IStatus)`(무인 실행 메모 `UnattendedRuns.skip`보다 먼저: 예약 실행의 로그에 "건너뛴 오류 창"으로
  남지 않고 디버그 로그에만), `ErrorDialog.show`(이 창을 직접 띄우는 호출). `SwingPlatformUI`의 상태 오류 창은 상태의 첫 예외만 자세히에 넣으므로 `ErrorDialog.show`의 판단을
  거치지 않는다(다른 자식이 실제 오류일 수 있음).
- **오류 창을 거치지 않는 곳(2026-11-22, 앱 변경 #168):** 자기 메시지 상자를 띄우는 곳은 같은 판단으로 상자를 띄우지 않고, 화면 안의 글(미리 보기 영역 등)은
  중립 문구 `ErrorMessages.error_canceled`("작업을 취소했습니다.")를 보인다. 고친 곳과 취소가 오지 않아 제외한 곳은
  [cancel-busy-connection.md](cancel-busy-connection.md) "남은 곳".
- **DB별 취소 오류의 분류(`DBPErrorAssistant.discoverErrorType`, 2026-11-22 앱 변경 #169):** 드라이버가 "문장이 취소됨"을 알리는 오류는 `EXECUTION_CANCELED`다.
  PostgreSQL 57014(`PostgreDataSource`), SQLSTATE HY008(`JDBCDataSource`: SQL Server의 "쿼리가 취소되었습니다"·"쿼리 시간이 초과되었습니다", Altibase·ShardSphere의 4202
  "Query canceled by client"), Oracle ORA-01013(`OracleDataSource`), MariaDB·MySQL 1317 "Query execution was interrupted"와 MySQL Connector/J의
  `MySQLStatementCancelledException`(`MySQLDataSource`), SQLite 9 `SQLITE_INTERRUPT`(`SQLiteDataSource`, SQLSTATE가 없음). SQLSTATE 57014는 어느 드라이버에서나 취소다
  (`JDBCDataSource`, 작업 852. DB2와 H2의 문서에 있는 값이고, 서버가 없어 실행해 보지는 못했다). 시간 초과 전용 코드(MariaDB 1969, MySQL 3024, Connector/J `MySQLTimeoutException`, Altibase 4164)는 분류하지 않는다.
- **분류는 누구의 취소인지 말하지 않는다.** Oracle은 사용자의 `Statement.cancel`, `setQueryTimeout`, 다른 세션의 `ALTER SYSTEM CANCEL SQL`이 모두 같은
  `SQLTimeoutException` ORA-01013(72000)이고, PostgreSQL은 세 경우 모두 57014(서버의 `statement_timeout`만 글이 다름), MariaDB·MySQL은 사용자의 취소와 다른 세션의
  `KILL QUERY`가 같은 1317이다. 그래서 분류를 "사용자의 취소"로 받는 곳은 사용자가 취소를 요청했는지도 묻는다: `ProgressDialog.runTask`(취소 단추를 눌렀을 때만),
  `SQLQueryExecuteJob`(실행·읽기 오류는 모니터가 취소됐을 때와 프로세스 안의 중단 `DBExecUtils.isInterruption`만 취소), `OracleUtils.getDDL`(같음). 측정과 전후는
  [cancel-busy-connection.md](cancel-busy-connection.md) "드라이버 취소 오류의 분류".
- `runTask`를 부르는 129곳의 분류와 남은 곳은 [cancel-busy-connection.md](cancel-busy-connection.md) "취소는 오류가 아님".

### 오래 걸린 작업 알림 (`SwingSystemAgent`)

- 등록: Swing 번들 `plugin.xml`의 `com.seizia.chromite.service` 확장(`UIServiceSystemAgent` → `SwingSystemAgent`). SWT의 `com.seizia.chromite.core/plugin.xml:1112`와 같은 방식이고,
  `ServiceRegistry`가 확장 지점에서 읽어 `DBWorkbench.getService`가 찾는다(`SwingConnectionService`, `SwingDriversService`와 같음).
- 설정 키는 SWT와 같다(`agent.long.operation.notify`, `agent.long.operation.timeout`, `ChromitePreferences`). Swing 제품에는 기본값을 넣는 `DesktopPreferencesInitializer`가 없어
  값이 없으면 기본값(알림 켬, 30초)을 쓴다. SWT는 트레이가 있는 Windows만 기본으로 켜지만 Swing 알림 창은 모든 OS에 있어 켬으로 했다.
- 알림: 제목 "오래 걸린 작업 완료", 내용은 모델이 넘긴 문자열(`<작업 유형> - <작업 이름> has finished`, 모델 영어 문구)이다.

### 남긴 것

- 모델 계층의 영어 문구(오류 메시지 본문, 작업 이름, 진행 단계 이름, 위 알림 내용)는 번역하지 않았다. 사용자 보고의 `'chr_type_mapping_from_ora.null'`은
  `DBDDataReceiver`(`com.seizia.chromite.model`, `DBDDataReceiver.java:78`)가 대상 소비자의 `toString()`을 문구에 넣은 것으로, 모델 코드라 고치지 않았다.
- 쿼리 메시지 탭의 경고(`SQLWarning`, PRINT·NOTICE)는 서버 문구라 그대로 둔다(`SqlEditorPanel.reportQueryResult`).
- 이 변경 전에 저장된 쿼리 기록·예약 쿼리 기록의 오류 문구는 저장된 그대로 보인다.
- `ProgressDialog`의 "Canceling…"은 지역화되지 않은 영어 문구다(오류 문구 범위 밖, 보고만).
- 격리 컨텍스트 이름 등 화면에 나오지 않는 내부 이름은 그대로 둔다. 로그 파일 이름(`DBConstants.DEBUG_LOG_FILE_NAME`)은 내부 이름 변경에서 `chromite-debug.log`가 됐다([internal-rename.md](internal-rename.md)).

### 확인 (2026-11-07)

빌드 `-Pproduct-chromite-swt,product-chromite-swing` BUILD SUCCESS. Windows 11, JBR 25(`-vm ...\server\jvm.dll`), 개인 작업 공간,
한국어(OS 기본)와 `-nl en`. 프로세스 안 EDT 시험 에이전트(OS 입력 없음)로 조작했다. 시험 DB: PostgreSQL 17·SQL Server 2022의 `chr_error_text`.

| 경우 | 보이는 문구(클래스·패키지 이름 없음) | 자세히 |
|---|---|---|
| a. 테이블 복사 PostgreSQL `copy_src` → SQL Server 기존 `copy_src`(`varchar(3)`, 삽입 실패) | "실행 오류" 대화상자: `SQL 오류 [2628] [S0001]: String or binary data would be truncated …`. 진행 페이지 오류 영역: `Error while finishing result set fetching into '…'` / `Can't insert row` / `SQL 오류 [2628] …`(전에는 맨 앞에 `com.seizia.chromite.DBRuntimeException: `), 표 메시지 열은 가장 안쪽 메시지 | 실행 오류 대화상자와 오류 영역의 "자세히…" 모두 스택 추적(`DBDatabaseException: com.seizia.chromite.DBRuntimeException: …`이 원인이었음을 보여 줌) |
| b. `SELECT * FROM no_such_table` | PostgreSQL `메시지 0, 상태 42P01, 줄 1, 열 15` / `SQL 오류 [42P01]: ERROR: relation "no_such_table" does not exist`, SQL Server `메시지 208, 상태 S0002, 줄 1` / `SQL 오류 [208] [S0002]: Invalid object name …` | (메시지 탭, 해당 없음) |
| c. 잘못된 포트(55439) | 제목 "연결", `'ET Wrong Port'에 연결하지 못했습니다.` / 드라이버 메시지(전에는 제목 `Connect to 'ET Wrong Port'`) | 펼침, 고정폭 스택 추적, 복사 |
| d. pg_dump 백업 | 메시지 페이지 끝이 `Task … finished …` / `데이터베이스 'chr_error_text'을(를) 백업했습니다.`, `UIServiceSystemAgent` 줄 없음(작업 공간 디버그 로그에도 0건). 잘못된 파일 복원(pg_restore 실패) | 실패 뒤 "자세히…" 단추 → 스택 추적 |
| e. 테이블 디자이너 저장 실패(SQL Server `dsg.txt`를 int로) | `'dsg'을(를) 저장하지 못했습니다.` / `SQL 오류 [447] [S0001]: Expression type int is invalid for COLLATE clause.` | 펼침, 복사 → 클립보드에 문구 + 스택 추적 |

- 영어(`-nl en`)에서 a~d를 다시 확인했다(`Can't connect to 'ET Wrong Port'`, `Msg 208, State S0002, Line 1`, Details/Copy).
- 회귀 테스트는 실행하지 않았다(요청 없음). 영향받을 수 있는 기능: 모든 오류 대화상자(`showError`, 실행 오류 중지·다시 시도), 데이터 전송·테이블 복사 진행 페이지,
  백업·복원 메시지 페이지, 쿼리 메시지 탭·쿼리 기록·예약 쿼리 기록의 오류 문구, 관리 도구 상태 줄, 결과 그리드 편집 오류, 오래 걸린 네이티브 작업 뒤 알림 창.
- 시험 중 본 범위 밖 문제(보고만): 테이블 디자이너가 문자열 열을 `int`로 바꿀 때 `COLLATE`를 남긴 `ALTER COLUMN`을 만든다(위 e의 서버 오류).
  도킹 탭 넘침 단추의 도구 설명 "Show Hidden Tabs"(ModernDocking 라이브러리 문구)가 번역되지 않았다.

## Object Explorer 후속 수정 (2026-11-07)

통합 중 모은 후속 과제 중 탐색기 항목 #31, #34, #35, #36을 고쳤다(번호는 2026-11-06 통합 후속 목록). #2·#25(보조 글자 기준선)는
이미 고쳐져 있어 건너뛰었다: Object Explorer(`ExplorerCellRenderer.paint`)와 Registered Servers(`RegisteredServersPanel.java:913`)가 모두
레이블의 실제 기준선(`getBaseline`)에 보조 글자를 그린다(연결 색 알약 커밋 `1099b00c3b`).
화면 확인은 Swing 제품을 개인 작업 공간으로 실행해(`-vm` JBR 25) EDT 시험 에이전트로 했고, 이전 동작은 같은 순서를 수정 전 빌드
(`mssql-functions-folder` 작업 트리 제품)에서 돌려 확인했다.
회귀 테스트는 실행하지 않았다(요청 없음).

### Object Explorer 탐색 불가 항목

- 증상: 프로시저·함수 아래에 매개 변수가 없었다(#34). MySQL/MariaDB "시스템 정보" 아래 세션·전역 상태, 세션·전역 변수, 엔진,
  문자 집합의 데이터 정렬, 사용자 권한, 플러그인 폴더가 펼쳐지지 않았다(#31). MySQL 프로시저의 "프로시저 매개 변수" 폴더도 펼쳐지지 않았다.
- 근본 원인: 이 항목들은 `plugin.xml`에서 `navigable="false"`다(예: `ext.mssql/plugin.xml:130,135`, `ext.mysql/plugin.xml:91,129-152`,
  `ext.postgresql/plugin.xml:260`). Object Explorer는 SWT 트리처럼 `DBNNode.hasChildren(true)`(→ `DBXTreeNode.hasChildren(context, true)`,
  `DBXTreeNode.java:197-213`)로 펼칠 수 있는지 정하고 `DBNUtils.getNodeChildrenFiltered(monitor, node, true)`(`DBNUtils.java:101-136`)로
  탐색 불가 항목을 뺐다. SWT도 트리에서는 똑같이 빼지만(`DatabaseNavigatorContentProvider.java:91,108`, `TreeLoadService.java:50`)
  그 목록을 객체 편집기의 탭(`ItemListControl.java:286`, `forTree=false`)에서 보여 준다. Swing에는 객체 편집기가 없어 볼 곳이 없었다.
  같은 원인으로 인덱스·키·외래 키의 열, PostgreSQL 역할의 구성원 폴더도 보이지 않았다.
- 수정(`ObjectExplorerPanel`): `hasTreeChildren`이 탐색 가능 조건만 뺀 `DBXTreeNode.hasChildren(node, false)`로 펼침을 정하고,
  `readChildren`이 `DBNNode.getChildren` 뒤 숨김 노드(`DBPHiddenObject`)만 빼고 `DBNUtils.filterNavigableChildren(…, false)`로 정렬한다.
  `DBNNode.hasChildren(false)`를 그대로 쓰지 않은 것은 구조체 형식 열·매개 변수의 동적 속성(`DBNDatabaseNode.hasDynamicStructChildren`)까지
  찾아 EDT에서 데이터 형식을 읽기 때문이다(이전에도 이 트리에 없던 항목).
- 매개 변수 뒤 보조 글자는 형식이다(열처럼 길이 포함: `DBSTypedObject`이면 그 형식, 아니면 `DBSParameter.getParameterType()`).
- SQL Server 스칼라 함수의 반환 값은 이름 없는 매개 변수(`sys.parameters.parameter_id` 0)라 탐색기 이름이 `toString`(클래스 이름)이었다.
  이름이 없고 종류가 `RETURN`이거나 순서가 0인 매개 변수는 트리와 속성 창 제목에 "Returns"/"반환 값"으로 보인다
  (`ObjectExplorerPanel.getNodeText`, 새 묶음 `internal/NavigatorMessages`). MySQL·generic 모델은 이런 매개 변수에 모델에서 "RETURN" 이름을 붙인다
  (`MySQLCatalog.java:1007`, `GenericProcedure.java:179`).
- SWT 화면은 바뀌지 않는다(Swing 번들만 고침).
- 확인(SQL Server 2022, MariaDB 11, PostgreSQL 17, 한국어·영어, 라이트·다크): 수정 전에는 프로시저·함수가 펼쳐지지 않고 MariaDB 시스템 정보 폴더들이 잎 노드였다.
  수정 뒤 SQL Server `get_orders` 아래 `@customer nvarchar(100)`, `@min_amount decimal(10,2)`, `@total int`,
  `order_count` 아래 "반환 값 int"/"Returns int"와 `@customer`, MariaDB 프로시저의 "프로시저 매개 변수" 아래 `p_customer`, `p_total`(함수는 `RETURN` 포함),
  시스템 정보의 세션·전역 상태, 세션·전역 변수(수백 개), 엔진 8개, 문자 집합별 데이터 정렬이 보인다. 변수를 고르면 속성 창에 값이 나온다
  (`autocommit` = ON). PostgreSQL 함수·프로시저의 "함수 매개 변수" 폴더 아래 `p_customer varchar`,
  `p_min numeric` 등이 보인다. 인덱스 노드는 이제 열을 펼친다.

### SQL Server 스키마 새로 고침 뒤 트리거

- 증상(#36): 스키마(또는 그 아래 폴더)를 새로 고치면 테이블의 "트리거" 폴더가 다시 연결할 때까지 비었다.
- 근본 원인: `SQLServerSchema.refreshObject`(수정 전 `SQLServerSchema.java:193-205`)가 테이블·인덱스·제약 조건·프로시저 캐시는 비우고 트리거 캐시는
  비우지 않았다. 테이블 캐시를 다시 읽으면 테이블 객체가 새로 생기는데, 남은 트리거는 이전 테이블 객체를 가리키고 캐시는 "다 읽음" 상태라 다시 읽지 않는다.
  `SQLServerTableBase.getTriggers`(`SQLServerTableBase.java:321-333`)는 `this == trigger.getTable()`로 거르므로 새 테이블에는 트리거가 하나도 없다.
  스키마 아래 "테이블 트리거" 가상 폴더(`plugin.xml:144`)는 이전 테이블 객체의 트리거를 보여 줬다.
- 수정: `refreshObject`에서 `triggerCache.clearCache()`도 부른다. MySQL(`MySQLCatalog.java:550`)과 SQL Server 데이터베이스
  (`SQLServerDatabase.java:289`)의 새로 고침은 이미 트리거 캐시를 비운다. 테이블 하나의 새로 고침(`SQLServerTableBase.refreshObject`)은
  같은 테이블 객체를 다시 채우고 그 테이블의 트리거만 지워(`clearChildrenOf`, 캐시를 "덜 읽음"으로 돌림) 원래 문제가 없었다.
- 모델 수정이라 SWT에도 같이 적용된다(upstream에도 있는 버그).
- 확인(SQL Server 2022, 트리거 2개인 `orders`): 수정 전 빌드에서 `dbo`를 F5로 새로 고친 뒤 `orders` > 트리거가 비었다.
  수정 뒤에는 `trg_orders_delete`, `trg_orders_insert`가 그대로 보인다(한국어·영어).

### 새 객체의 부모 폴더

- 증상(#35): SQL Server "저장 프로시저"와 "함수" 폴더를 나눈 뒤(swing-l10n.md "SQL Server 함수 폴더"), 탐색기에 아직 없는 함수가 모델 추가 이벤트
  (`OBJECT_ADD`, 컨테이너 폴더 없이)로 들어오면 "저장 프로시저" 폴더 아래에 붙었다. Oracle·generic의 프로시저/함수 폴더도 같은 구조다.
- 근본 원인: `DBNModel.getParentNode`(수정 전 `DBNModel.java:418-450`)가 객체 클래스를 받는 첫 폴더를 부모로 골랐다. 두 폴더가 같은 클래스
  (`SQLServerProcedure`)를 받고 항목 속성(`proceduresOnly`/`functionsOnly`)으로 객체를 나누므로 클래스만으로는 폴더를 알 수 없다.
  `DBNModel.cacheNodeChildren`(수정 전 `DBNModel.java:385-415`, 객체로 노드를 찾을 때)도 같은 원인으로, 필터가 걸린 첫 폴더에 다른 폴더의 객체를 넣을 수 있었다.
- 수정: `DBNModel.findObjectFolder`는 클래스가 맞는 폴더가 여럿이면 읽은 폴더 중 항목 속성이 그 객체를 담는 폴더를 고른다
  (`DBNDatabaseNode.isCachedChildObject`: 속성을 `LocalCacheProgressMonitor`로 읽어 캐시만 본다. 이벤트는 UI 스레드에서 올 수 있어 DB를 읽지 않는다.
  객체 관리자는 이벤트 전에 객체를 캐시에 넣는다, `AbstractObjectManager.CreateObjectReflector`). 담는 폴더가 없으면 아직 읽지 않은 폴더,
  그것도 없으면 첫 폴더다. 폴더가 하나면 이전과 같고 아무것도 읽지 않는다. `cacheNodeChildren`은 필터로 걸러진 객체를 이 폴더에만 넣는다.
- 특정 드라이버를 분기하지 않았다. 같은 클래스를 받는 형제 폴더(SQL Server·Oracle·generic의 프로시저/함수) 모두에 적용되고, 모델 수정이라 SWT에도 적용된다.
- Swing의 "새 함수"는 실행 뒤 폴더를 새로 고치고(폴더의 새로 고침은 스키마를 다시 읽음) 폴더마다 자기 속성으로 다시 읽으므로 원래도 맞는 폴더에 보였다.
  이 문제는 객체 관리자로 만든 객체(SWT의 스키마 노드에서 만들기 등)나 다른 곳에서 모델에 추가한 객체에서 생긴다.
- 확인(SQL Server 2022): DB에 함수를 만든 뒤 시험 에이전트가 그 함수를 스키마의 루틴 캐시에 읽어 넣고 컨테이너 없이 `OBJECT_ADD`를 보냈다
  (객체 관리자와 같은 순서). 수정 전 빌드는 `getParentNode`가 `.../schema/dbo_1/procedure`를 돌려주고 새 함수가 "저장 프로시저" 아래에 붙었다.
  수정 뒤에는 `.../function`을 돌려주고 "함수" 아래에 붙는다.
  같은 방법으로 넣은 저장 프로시저는 "저장 프로시저" 아래에 붙는다.
  Swing "새 함수…"(New Function…) 템플릿을 실행한 뒤에도 `NewFunction`은 "함수"(Functions) 아래에 "Returns int", `@Param1`과 함께 보인다(영어).

## Object Explorer 개체 작업 (2026-11-07)

전수 조사 3순위의 탐색기 줄(C-10·11·12·17). 자세한 설계와 확인은 [swing-explorer-object-actions.md](swing-explorer-object-actions.md).

- 트리는 여러 노드를 고를 수 있다(`DISCONTIGUOUS_TREE_SELECTION`). 삭제, 이름 복사, SQL 생성은 선택 전체에 적용하고, 한 노드용 명령과
  속성 창은 둘 이상 고르면 꺼진다(`getSelectedNavigatorNode`가 null). 오른쪽 클릭이 고른 행 위면 선택을 유지한다.
- 삭제(Delete)·이름 바꾸기(F2): 연결·보안 주체·에이전트·스케줄러 갈래 다음에 DB 객체를 모델의 객체 관리자로 처리한다(`ExplorerObjectCommands`).
  확인(목록, 연쇄 삭제 옵션) → 스크립트 미리 보기(`ScriptPreviewDialog.confirmChange`, 취소가 기본) → 열린 트랜잭션 질문 → 실행.
- 이름 복사(Ctrl+C, Edit > 복사)·정규화된 이름 복사(Ctrl+Shift+C): 트리의 전송 처리기가 객체 이름을 복사한다.
- SQL 생성 메뉴: 생성기 확장점의 생성기(SELECT, INSERT, UPDATE, DELETE, MERGE, JOIN, CALL, DDL, PostgreSQL 전용 등). 결과는 새 쿼리 창.

## 제목 표시줄 (2026-11-07)

사용자 결정(2026-11-07): "화면 제목표시줄 가운데 chromite 문구는 안보이게 제거하라". 주 창의 FlatLaf 제목 표시줄은 창 제목을 그리지 않는다
(`JRootPane`의 `FlatClientProperties.TITLE_BAR_SHOW_TITLE = false`, `MainFrame` 생성자).

- 창 제목 자체("Chromite")는 그대로 둔다. Windows 작업 표시줄, Alt+Tab, macOS 창 메뉴는 이 이름을 쓴다.
- 주 창에만 건다. 테마 전체 설정(`TitlePane.showTitle`)으로 끄면 대화상자 제목까지 사라진다.

## 실행 확인의 기본 단추 (2026-11-08)

DDL·DML·작업·세션·파일을 바꾸는 확인과 스크립트 미리 보기 중 일부가 실행(Execute, 예, 확인)을 기본 단추로 두고 있었다.
습관처럼 Enter를 누르면 DROP, DELETE, 작업 실행, 세션 종료가 실행됐다. Object Explorer 삭제(#119), TRUNCATE·보안 편집기(#128)는 이미 고쳤고,
이번에 `ui.swing` 전체를 훑어 남은 곳을 같은 규칙으로 맞췄다.

### 규칙

- 무언가를 바꾸는 확인은 안전한 답(취소, 아니요, 닫기)이 기본 단추이고 처음 포커스도 그 단추에 있다. Enter는 아무것도 실행하지 않는다.
- 실행 단추에는 하는 일을 쓴다(삭제, Kill Session, 바꾸기, 실행…). 예/확인은 동사로 바꾸기 쉬운 곳만 바꿨다. 모델 계층의 질문(`confirmAction`)은
  문구를 호출자가 정하므로 예/아니요를 그대로 두고 기본만 아니요로 했다.
- 읽기만 하는 대화상자, 알림, 값을 입력받는 폼(OK가 폼을 적용하거나 사용자가 이미 고른 실행에 값을 넣는 것)은 그대로 둔다.
  폼의 OK가 바로 바꾸는 일을 시작하면(백업·복원, 전송 마법사의 Finish) 기본 단추를 없앤다. 폼에서 취소를 기본으로 하면 칸에서 친 Enter가
  설정을 버리고 창을 닫거나, 실행 중인 작업을 취소하기 때문이다.

### 공통 구현

| 위치 | 내용 |
|------|------|
| `SwingPlatformUI.confirmChange` (새 정적 메서드) | 동사 단추 / 취소 확인. `JOptionPane.showOptionDialog`의 초깃값을 취소로 주면 그 단추가 기본 단추이자 처음 포커스다(`BasicOptionPaneUI`). EDT에서 부른다 |
| `SwingPlatformUI.confirmAction(title, message, isWarning)` | 경고(`isWarning = true`)면 아니요가 기본. 단추 이름은 예/아니요 그대로. 경고가 아니면 예가 기본(전과 같음) |
| `ScriptPreviewDialog` | 실행 단추가 있든 없든 Cancel(Close)이 기본 단추이고 처음 포커스를 받는다. 늘 참이 된 `cancelDefault` 플래그를 지웠다 |
| `CoreMessages.common_replace` (새 키) | 파일 덮어쓰기 확인의 "Replace" / "바꾸기" |
| `DebugMessages.debug_compile_button` (새 키) | 디버그 컴파일 확인의 "Compile" / "컴파일" |

### 바꾼 대화상자

| 대화상자 (클래스) | 바꾸는 것 | 전: 단추(기본) | 후: 단추(기본) |
|------|------|------|------|
| 스크립트 미리 보기, 실행 단추 있음 (`ScriptPreviewDialog.show(…, true)`) | 테이블 디자이너 Save, SQL Server 에이전트 삭제·속성 OK, 작업 스케줄러 삭제·속성 OK의 스크립트 | Copy / Open / Execute / Cancel (Execute) | 같음 (Cancel, 포커스) |
| 결과 표 저장 미리 보기, 개체 변경 미리 보기 (`confirmSave`, `confirmChange`) | 결과 표 DML, Object Explorer 삭제·이름 바꾸기·유지 관리, 보안 편집기 | 같음 (Cancel) | 같음 (Cancel, 포커스 추가) |
| 모델의 경고 확인 (`SwingPlatformUI.confirmAction(…, true)`) | 확인이 필요한 연결 유형의 쿼리(`SQLQueryExecuteHandler.confirmQueryExecution` 기본 구현, 쿼리 창의 UPDATE·DELETE는 2026-12-25부터 `SqlConfirmDialog`), 결과 표 편집을 버리는 다시 읽기, 결과 집합이 많을 때 계속 읽기, Mimer 파일 이름 바꾸기, `@ai` 확인의 대체 경로 | 예 / 아니요 (예) | 예 / 아니요 (아니요) |
| 에이전트 개체 삭제 (`AgentCommands.delete`) | 작업·경고·운영자 DROP | 예 / 아니요 (예) | 삭제 / 취소 (취소) |
| 스케줄러 개체 삭제 (`SchedulerCommands.delete`) | 작업·이벤트 DROP | 예 / 아니요 (예) | 삭제 / 취소 (취소) |
| 지금 실행 (`SchedulerCommands`, Oracle) | 작업 실행 | 확인 / 취소 (확인) | 지금 실행 / 취소 (취소) |
| 연결 삭제 (`ConnectionCommands.delete`) | 연결 설정 삭제 | 예 / 아니요 (예) | 삭제 / 취소 (취소) |
| Kill Session (`LockManagerPanel`) | 잠금을 쥔 세션 종료 | 예 / 아니요 (예) | Kill Session / 취소 (취소) |
| 세션 명령 (`SessionManagerPanel`) | 세션 종료, 쿼리 취소 등 | 예 / 아니요 (예) | 명령 이름 / 취소 (취소) |
| 유지 관리 실행 (`MaintenanceDialog.confirm`) | VACUUM, OPTIMIZE, 인덱스 다시 작성 등 | 확인 / 취소 (확인) | 실행 / 취소 (취소) |
| 실행 중 닫기 (`MaintenanceDialog.closeRequested`) | 실행 중인 유지 관리 명령 취소 | 예 / 아니요 (예) | 예 / 아니요 (아니요) |
| 테이블 복사 TRUNCATE (`DatabaseCopyPages`) | 대상 테이블 행 삭제 | 예 / 아니요 (예) | 잘라내기 / 취소 (취소) |
| 테이블 복사 다시 만들기 (`DatabaseCopyPages`) | 매핑을 "삭제 후 다시 만들기"로 | 예 / 아니요 (예) | 삭제 후 다시 만들기 / 취소 (취소) |
| 가져오기 TRUNCATE (`DataImportWizard`) | 대상 테이블 행 삭제 | 예 / 아니요 (예) | 잘라내기 / 취소 (취소) |
| 데이터 전송 마법사 마지막 페이지 (`DataTransferWizard`) | 전송 시작 | Finish (Finish) | 같음 (기본 단추 없음. 앞 페이지의 Next, 진행 중 Cancel은 그대로) |
| 데이터베이스 작업 대화상자 (`DatabaseTaskDialog`) | 백업·복원 실행, 에이전트·스케줄러 속성 적용 | OK / Cancel (OK) | 같음 (기본 단추 없음) |
| 연결 가져오기 미리 보기 (`ConnectionImportDialog`) | 연결 추가, 충돌을 Replace로 둔 연결 바꾸기 | Import / Cancel (Import) | 같음 (Cancel, 포커스) |
| 오프라인 드라이버 묶음 설치 (`DriverBundleInstallDialog`) | 드라이버 파일 쓰기, 다른 파일 바꾸기 | Install / Cancel (바꿀 것이 있으면 Install) | 같음 (Cancel, 포커스) |
| 드라이버 삭제 (`DriverManagerDialog`) | 사용자 드라이버 삭제, 기본 드라이버 끄기 | 예 / 아니요 (예) | 삭제 / 취소 (취소) |
| 드라이버 라이브러리 제거 (`DriverLibrariesPanel`) | 드라이버 파일 목록에서 제거 | 예 / 아니요 (예) | 제거 / 취소 (취소) |
| 연결 유형 삭제 (`ConnectionTypesPage`) | 연결 유형 삭제, 쓰던 연결 옮기기 | 확인 / 취소 (확인) | 삭제 / 취소 (취소) |
| 서버 그룹 삭제 (`RegisteredServerCommands`) | 그룹 삭제, 서버 옮기기 | 예 / 아니요 (예) | 삭제 / 취소 (취소) |
| Query Library 삭제 (`QueryLibraryPanel`) | 쿼리 파일·폴더 삭제 | 확인 / 취소 (확인) | 삭제 / 취소 (취소) |
| 쿼리 기록 지우기 (`QueryHistoryDialog`) | 기록 전체 삭제 | 확인 / 취소 (확인) | 기록 지우기 / 취소 (취소) |
| AI 대화 삭제 (`AiAssistantPanel`) | 저장된 대화 삭제 | 확인 / 취소 (확인) | 대화 삭제 / 취소 (취소) |
| MCP 토큰 다시 만들기 (`AiOptionsPage`) | 기존 클라이언트의 토큰 무효화 | 확인 / 취소 (확인) | 다시 만들기 / 취소 (취소) |
| 디버그용 컴파일 (`DebugCommands`) | 루틴을 디버그 정보와 함께 다시 컴파일(DDL) | 확인 / 취소 (확인) | 컴파일 / 취소 (취소) |
| 비밀 기본값 경고 (`QueryParameterDefinitionsDialog`) | 비밀처럼 보이는 기본값을 공유 파일에 저장 | 예 / 아니요 (예) | 저장 / 취소 (취소) |
| 결과 표 변경 저장 질문 (`MainFrame.askSave`) | 쿼리 창 닫기·끝내기 때 결과 표 DML 저장(미리 보기가 꺼진 연결이면 바로 실행) | 저장 / 저장 안 함 / 취소 (저장) | 같음 (결과 표 변경이 있으면 취소, 텍스트 파일만이면 저장) |
| 파일 덮어쓰기 8곳 | 기존 파일 바꾸기: Save As(`MainFrame`), 결과 내보내기(`ResultSetExport`), ERD 그림(`ErdDiagramPanel`), 계획 원본(`PlanRawView`), Query Library 내보내기(`QueryLibraryPanel`)·Save As .sql(`QueryLibraryEditor`), 연결 내보내기(`ConnectionTransferCommands`), 드라이버 묶음(`DriverBundleCreateDialog`) | 예 / 아니요 (예) | 바꾸기 / 취소 (취소) |

### 이미 안전해서 그대로 둔 것

| 대화상자 (클래스) | 단추(기본) |
|------|------|
| Object Explorer 삭제 확인 (`ExplorerObjectCommands`, #119) | 삭제 / 취소 (취소) |
| TRUNCATE 확인 (`ObjectMaintenanceCommands`, #128) | 잘라내기 / 취소 (취소) |
| 보안 주체 삭제 (`SecurityCommands`, #128) | 삭제 / 취소 (취소) |
| 위험한 문·`@ai` 실행 확인 (`SqlConfirmDialog`) | 실행 / 취소 (취소, 포커스) |
| Chromite Agent 도구 확인 (`AiConfirmationDialog`) | 허용 / 거부, 트랜잭션이면 커밋 / 롤백 / 취소 (거부·취소, 포커스) |
| 셸 명령 승인 (`SwingShellCommandsService`) | 한 번 실행 / 항상 / 취소 (취소) |
| 열린 트랜잭션 질문 (`ExitTransactionCheck`, `AutoCommitApplier`, `ProcedureDebuggerPanel`) | 커밋 / 롤백 / 취소 (취소) |
| 결과 변경을 버리고 실행 (`SqlEditorPanel`) | 버리고 실행 / 취소 (취소) |
| Query Library 저장 충돌 (`QueryLibraryEditor.confirmOverwrite`) | 덮어쓰기 / 다시 읽기 / 취소 (취소) |
| SSH 호스트 키 (`JschUserInfoPrompter.promptYesNo`) | 예 / 아니요 (아니요) |
| 모델의 동사 확인 (`SwingPlatformUI.confirmAction(…, buttonLabel, true)`), 라이선스 동의 | 동사 / 취소 (취소), 동의 / 거절 (거절) |
| 생성 스크립트만 보기 (`ScriptPreviewDialog.show(…, false)`: Generate Script, 보안 Script) | Copy / Open / Close (Close) |
| MySQL 이벤트 스케줄러 상태 (`SchedulerCommands`) | 명령 열기 / 복사 / 닫기 (닫기) |

### 바꾸지 않은 것과 이유

- 텍스트 파일 저장 질문(`MainFrame.askSave`의 텍스트만, `TableDesignerPanel.confirmClose`): 저장이 기본. 텍스트 파일 저장은 DB를 바꾸지 않고,
  테이블 디자이너의 저장은 Cancel이 기본인 스크립트 미리 보기를 다시 거친다.
- 테이블 디자이너 Revert(`TableDesignerPanel.revert`): 확인이 기본. DB를 바꾸지 않고 디자이너의 편집만 버린다.
- 드라이버 파일 내려받기 질문(`SwingDriversService`): 내려받기가 기본. 사용자가 연결을 시작해서 뜬 질문이고, 없는 파일을 더하기만 한다.
- Query Library 가져오기 충돌(`QueryLibraryPanel`): 복사본 만들기가 기본(기존 쿼리를 바꾸지 않음). 지워진 쿼리 파일 다시 저장(`QueryLibraryEditor`): 사용자가 누른 저장이고 잃는 것이 없다.
- 지운 드라이버 되살리기(`DriverManagerDialog` Restore Deleted…): 되살리기만 한다.
- 값을 입력받는 폼: 연결 대화상자(Connect), 쿼리 매개변수(`QueryParameterDialog`의 Run과 스크립트 모드의 Execute: 사용자가 이미 고른 실행에 값을 넣음),
  디버그 시작(`DebugStartDialog`), 보안 속성(`PrincipalPropertiesDialog`, `ObjectPermissionsDialog`: OK가 Cancel 기본 미리 보기를 거침),
  일정(`AgentScheduleDialog`, `ScheduleBuilderDialog`, `QueryScheduleDialog`), 디자이너 하위 창(`DesignerDialogs`), Options, 드라이버 편집, 찾기·바꾸기,
  열 필터, Query Library 루트·기준값·매개변수 정의, 부트스트랩 쿼리, 연결 내보내기, 드라이버 묶음 만들기(파일 덮어쓰기는 따로 확인), 자격 증명·비밀번호·암호 문구·SSH 질문,
  Git 커밋 메시지(글 상자가 Enter를 받음), Query Library 저장 폼, 연결·서버 고르기.
- 모델 계층의 경고가 아닌 확인(`confirmAction(title, message)`): 예가 기본. 모두 가져오기, 바뀐 연결 다시 연결, AI 메타데이터 전송 동의, 새 비밀번호 저장 같은
  질문이 섞여 있어 기본을 일괄로 바꾸지 않았다. 이 중 변경을 하는 호출(Oracle PLAN_TABLE 만들기 `OracleDataSource`, 대상 DDL 자동 생성
  `DatabaseTransferUtils`, 리소스 복사·이동 `DBNPathBase`, 작업 실행 확인 `DBTaskUtils.confirmTask`)은 2026-11-08에 모델 호출자가 `isWarning`을 켜
  아니요가 기본이 됐다([model-fixes.md](model-fixes.md) "작은 모델·안전·라이선스 수정").

### 확인 (2026-11-08)

- `mvn package -Pproduct-chromite-swing` BUILD SUCCESS, `tools/rename/gate.py` ALL GATES PASSED. 회귀 테스트는 실행하지 않았다(요청 없음).
- 빌드한 앱(영어)을 테스트 DB에 붙여, 같은 프로세스 안에서 대화상자의 포커스 단추에 Enter 키 이벤트를 보내 확인했다(스크래치 객체만 쓰고 뒤에 지움).
  다섯 곳 모두 기본 단추·포커스가 취소(아니요)였고 Enter로 창만 닫혔다.

  | 대화상자 | 단추 (기본) | Enter 뒤 |
  |------|------|------|
  | Delete Connection (MariaDB 연결) | Delete / Cancel (Cancel) | 연결이 트리와 `data-sources.json`에 남음 |
  | 스케줄러 Delete (MariaDB 이벤트 `cds_evt`) | Delete / Cancel (Cancel) | `information_schema.EVENTS`에 이벤트 남음 |
  | Script - Delete cds_evt (`DROP EVENT`) | Copy / Open in Query Window / Execute / Cancel (Cancel) | 이벤트 남음 |
  | Confirm query execution (Production 유형 PostgreSQL, `DELETE … WHERE id = 1`) | Yes / No (No) | 행 남음, 트랜잭션 중인 세션 없음 |
  | Clear History | Clear History / Cancel (Cancel) | 기록 파일 3줄 그대로 |
- 영향받을 수 있는 기능: 위 표의 모든 확인(Enter가 이제 취소), 데이터베이스 작업 대화상자와 전송 마법사 마지막 페이지(Enter가 아무것도 하지 않음),
  모델의 경고 확인을 쓰는 확인 필요 연결 유형의 쿼리 실행.

## 앞 쿼리 창의 결과가 남던 문제 (2026-11-08)

사용자 보고(앱 변경 #18): 일반 쿼리 창에서 실행해 결과가 보이는 상태에서 Query Library > New Query로 연 탭(또는 이미 열린 그 탭)으로 가면
결과 창에 앞 창의 결과가 그대로 남았다.

### 재현과 근본 원인

- **재현:** 프로세스 안 시험 에이전트(OS 입력 없음)로 SQLite 쿼리 창 A를 실행하고, Query Library > New Query(`RtLib1`)를 만든 뒤 A → `RtLib1`로 돌아갔다.
  컴포넌트 트리는 맞았다: Results 탭의 컴포넌트는 `RtLib1`의 것이고 A의 결과 뷰어는 보이지 않았다(`isShowing() = false`).
  그런데 `RepaintManager`에 들어온 다시 그리기 요청을 기록하니 결과 영역에는 상태 줄과 26px 띠뿐이었다. 화면에는 A의 표 그림이 그대로 남는다.
- **근본 원인:** `MainFrame.attachResultTab`(origin/devel `MainFrame.java` 1868–1876행)은 `JTabbedPane.setComponentAt`으로 활성 쿼리 창의 컴포넌트를 끼운다.
  JDK의 `setComponentAt`은 컴포넌트를 바꿀 때 `revalidate()`만 하고 `repaint()`는 `null`로 바꿀 때만 한다. 끼운 컴포넌트가 전에 같은 탭에서 같은 크기로 배치된 적이 있으면
  배치가 위치·크기를 바꾸지 않으므로 다시 그리기 요청이 생기지 않는다. 결과 표가 있는 창은 표가 스스로 다시 그려 문제가 가려졌고, 결과가 없는 창(실행하지 않은 Query Library 편집 창)에서 드러났다.
- **같은 원인의 다른 경우:** 한 번 보였던 쿼리 창 중 결과 표가 없는 창은 모두 같다(실행 전 일반 쿼리 창, Query Library 실행·편집 창, 기록·Query Manager에서 연 창, 결과 없이 끝난 창).
  Messages·Execution plan·Terminal 탭도 같은 `attachResultTab`을 쓴다. 처음 여는 창은 컴포넌트 크기가 0에서 바뀌어 다시 그려졌고,
  DDL 탭·도구 문서 탭·빈 문서 영역은 Results 카드를 숨겼다가 다시 보이므로 카드 전체가 다시 그려졌다(같은 기록으로 확인).
- **수정:** 컴포넌트를 바꾼 뒤 탭 영역을 다시 그린다(`resultTabs.repaint()`). 같은 날 "결과 탭"으로 끼우는 단위가 쿼리 창의 탭 줄 전체가 되었고,
  그 끼우기(`MainFrame.attachResults`)도 바꾼 뒤 Results 카드를 다시 그린다. 같은 기록으로 모든 전환(쿼리 창 ↔ 쿼리 창, 실행하지 않은 Query Library 탭,
  새 쿼리 창, 새 Query Library 쿼리, DDL 탭에서 돌아오기)에서 카드 전체(745×279)가 다시 그려지는 것을 확인했다.

## 결과 탭 (2026-11-08)

사용자 요청(앱 변경 #7): "여러 쿼리를 실행한 결과가 한 화면의 스크롤로 나타난다. 이 부분은 ssms를 따라가지 말고 쿼리 결과별 탭으로 분리한다.
Result1, Result2 이런식으로 표시하면 된다". 결정: 한 줄에 나란히 `Result1 | Result2 | … | Messages`(메인 창 아래 Results / Messages 바깥 탭을 이 한 줄로 바꿈).

> 2026-11-12 "결과 영역 두 단계 탭"(앱 변경 #54)이 탭 배치를 바꿨다: 결과 탭은 Grid 안의 아래쪽 자식 탭 "Result 1"…(영어)이고, 서버 출력은 Server Output 탭이다.
> 아래의 앞으로 오는 탭, 중간 오류, 오류 점·개수, 행 수, 고정, 쿼리 창마다의 규칙은 그대로이고 "결과 탭"을 "Grid의 자식 탭"으로 읽는다.

### 동작

- **탭 줄:** `결과 탭… | Messages | Execution plan | Terminal`(Terminal은 그 쿼리 창이 SQL Terminal을 켰을 때만). 결과가 하나여도 "Result1"(한국어 "결과1")이다.
  번호는 실행마다 1부터 결과가 나온 순서다. 결과 탭의 도구 설명은 그 결과를 만든 SQL의 첫 줄(120자까지)이다. 탭이 넘치면 한 줄 스크롤과 숨은 탭 목록(FlatLaf).
- **앞으로 오는 탭:** 실행을 시작하면 Messages(아직 결과가 없다). 그 실행의 첫 결과가 나오면 Result1. 뒤의 결과는 탭만 생기고 사용자가 고른 탭을 빼앗지 않는다.
  끝났을 때 오류로 멈췄거나 결과가 하나도 없으면 Messages, 아니면 그대로다. SQL Terminal을 켠 실행은 지금처럼 Terminal이 앞이다.
- **중간 오류(기본, 멈춤):** `SELECT t1; SELECT t2; SELECT nope; SELECT t3` → Result1·Result2는 남고, 셋째 뒤는 실행하지 않으며, Messages가 앞으로 와 오류
  (`메시지 1, 줄 3`, 오류 위치로 가기)를 보인다. 오류 문장용 빈 Result3은 없다. 엔진은 오류에서 멈추고 커밋도 롤백도 하지 않는다(커밋 방식 `NO_COMMIT`, 트랜잭션 안전 규칙).
- **건너뛰고 계속(Options):** 실패한 문장은 Messages에 쓰고 다음 결과가 이어서 Result3이 된다. 끝난 뒤 결과가 있으면 결과 탭을 그대로 두고,
  Messages 탭에 오류 점(아이콘 오른쪽 아래 빨간 점)과 개수(`Messages (1)`, 도구 설명 "Errors in the messages: 1")를 붙인다. 오류 점·개수는 멈춤 모드에서도 붙고 다음 실행에서 지운다.
- **행 수(쿼리 상태 줄):** 고른 결과 탭의 행 수다. 다른 탭(Messages, 계획, 터미널)이 앞이면 그 실행에서 읽은 모든 결과의 행 수다. 탭을 바꾸거나 결과를 다시 읽으면(필터, 정렬, 더 읽기) 바뀐다.
- **결과 고정(Query &gt; Pin Results, Ctrl+Shift+P):** 고른 결과 탭(다른 탭이 앞이면 마지막으로 고른 결과 탭)을 고정한다. 탭에 핀 아이콘과 고정 시각
  (`Result3 (23:15:58)`, 도구 설명 `SELECT * FROM t3 (pinned at 23:15:58)`)이 붙고 닫기 단추가 생긴다. 다음 실행은 고정하지 않은 결과 탭만 지우고 새 결과(번호는 1부터)를
  고정 탭 앞에 놓는다. 이미 고정한 탭을 다시 고정하면 상태 줄에 "These results are pinned already."다. 고정 탭 닫기와 저장하지 않은 변경 묻기(기본 Cancel)는 그대로다.
- **쿼리 창마다:** 탭 줄은 쿼리 창마다 하나이고 메인 창이 활성 쿼리 창의 탭 줄을 Results 카드에 끼운다. 고른 탭은 창에 남아 다른 창에 갔다 돌아와도 그대로다.
  활성이 아닌 창의 실행도 그 창의 탭 줄을 바꾼다(돌아오면 그 실행의 결과나 Messages가 앞이다). Results 카드를 보이는 것은 활성 창만이다.

### 설계

- **탭 줄의 주인은 쿼리 창(`QueryResultsView`):** 전에는 메인 창의 탭 하나(`resultTabs`)에 활성 창의 Results·Messages·계획·터미널 컴포넌트를 탭 번호로 끼우고,
  창마다 마지막으로 본 탭을 따로 기억했다(`messagesTabSelected`, `planTabSelected`, `terminalTabSelected`). 결과 탭 수가 창마다·실행마다 달라지면 탭 번호가 고정일 수 없으므로,
  쿼리 창이 탭 줄 전체(`JTabbedPane`)를 갖고 메인 창은 그것을 통째로 끼운다(`MainFrame.attachResults`). 고른 탭은 탭 줄 자체가 기억하므로 따로 기억할 상태와 탭 번호 상수를 지웠다.
- **숨기기 단추:** Results 카드의 숨기기 단추(2026-11-11부터 × 닫기 아이콘, 앱 변경 #57)는 하나이고 끼운 탭 줄의 뒤쪽 컴포넌트(FlatLaf `JTabbedPane.trailingComponent`)로 옮긴다. 빼는 탭 줄에서는 속성을 지운다
  (FlatLaf가 다른 부모에 들어간 단추의 위치를 바꾸지 않게).
- **결과 탭 내용:** 결과 뷰어(`ResultSetViewerPanel`) 하나가 탭을 채운다. 높이를 나누던 `GridStack`, 최소 높이 `MIN_GRID_HEIGHT`, 바깥 스크롤, 결과가 없을 때의 자리 표시
  ("No results.", `editor_results_none`)와 고정 탭 줄의 첫 탭 이름(`editor_results_current`)을 지웠다. 결과가 없는 창은 Messages와 Execution plan 탭만 있다.
- **고정의 단위:** 전에는 지금 결과 표 전부를 고정 탭 하나로 옮겼다. 결과가 탭으로 나뉘었으므로 고른 결과 탭 하나를 고정한다. 탭은 그 자리에 두고(이름과 아이콘만 바뀜)
  다음 실행이 새 결과를 고정 탭 앞에 넣는다.
- **오류 뒤 Messages:** 멈춤 모드에서 오류가 났거나(`hasErrors && !continueOnError`) 결과가 없으면 Messages를 앞으로. 건너뛰고 계속은 결과가 남아 있으므로 결과를 두고
  탭의 점·개수로 알린다. 오류 처리 방식은 준비 Job이 엔진에 넘기는 값과 같은 값을 실행 객체에 둔다(`Execution.continueOnError`).
- **핀 아이콘:** 아이콘 생성기(`tools/branding/gen_ui_icons.py`)에 `pin`(Tabler pin을 16px 격자로 다시 그림, 두 팩·밝은/어두운 테마)을 더했다.

### 바뀐 파일

| 파일 | 바뀐 것 |
|---|---|
| `QueryResultsView` | 탭 줄(결과 탭, Messages, Execution plan, Terminal), 결과 탭 더하기·지우기, 고른 결과 탭 고정, Messages 오류 점·개수, 고른 결과 탭의 행 수. `GridStack`·자리 표시 삭제 |
| `SqlEditorPanel` | 탭 줄에 계획 탭을 넘김, 실행 시작 Messages, 첫 결과만 앞으로, 끝의 Messages 규칙(`continueOnError`), 상태 줄 행 수(`updateRowCount`), 고정 결과 문구, 터미널 탭 붙이고 빼기. `planTabSelected`·`terminalTabSelected`와 접근자, `getPlanView`·`getTerminalView` 삭제 |
| `MainFrame` | 바깥 Results / Messages / Execution plan / Terminal 탭과 탭 번호 상수·`switchingResults`·`selectResultTab`·`updateTerminalTab`·`attachResultTab` 삭제, `attachResults`, 숨기기 단추 옮기기, `showResults`·`showPlan`·`showTerminal`이 창의 탭 줄을 바꿈 |
| `internal/EditorMessages`(`_ko`) | `editor_results_tab`, `editor_results_pinned_tip`, `editor_results_already_pinned`, `editor_results_messages_errors`(`_tip`) 추가, `editor_results_pinned` 형식, `editor_results_none`·`editor_results_current` 삭제 |
| `tools/branding/gen_ui_icons.py`, `icons/ui/*/*/pin.svg` | 고정 탭 아이콘 |

### 확인 (2026-11-08)

빌드 `mvn -B clean package -f product/aggregate/pom.xml -T1C -Pproduct-chromite-swing` BUILD SUCCESS. Windows 11, 150%, 빌드 결과물 한 벌,
`CHROMITE_DATA`와 작업 공간을 scratch에 두고 실행했다. 조작은 같은 프로세스에 붙인 시험 에이전트가 EDT에서 Swing 객체를 직접 다뤘다(화면 좌표·키보드 입력 없음).
SQLite 시험 DB(t1 3행, t2 5행, t3 7행).

| 경우 | 결과 |
|---|---|
| SELECT 세 개 | `결과1 결과2 결과3 메시지 실행 계획`, 결과1이 앞, 도구 설명은 각 SQL, 상태 줄 `3개 행` |
| 결과2 / 메시지 고름 | 상태 줄 `5개 행` / `15개 행`(실행 전체) |
| 결과3 고정, 다시 고정 | `결과3 (23:15:58)`, 핀 아이콘, 닫기 단추 / "이미 고정한 결과입니다." |
| 다시 실행(SELECT 두 개) | `결과1 결과2 결과3 (23:15:58) 메시지 실행 계획`, 새 결과1이 앞, `1개 행` |
| 셋째 문장 오류(멈춤) | `결과1 결과2 [고정] 메시지 (1)`, 메시지가 앞(빨간 점), 결과3 없음, t3는 실행 안 됨. 오류 위치로 가기 → 3줄 |
| 셋째 문장 오류(건너뛰고 계속) | `결과1 결과2 결과3 [고정] 메시지 (1)`, 결과1이 앞 |
| 오류만 / UPDATE만 | 메시지가 앞, 결과 탭 없음(고정 탭만), `0개 행` |
| 새 창 Y → X로 돌아옴 | Y는 `메시지 실행 계획`만. X는 고른 결과2 그대로, `5개 행` |
| SQL Terminal 켬·실행·끔 | 실행 계획 뒤에 터미널 탭, 실행 중 터미널이 앞 / 끄면 탭이 빠지고 결과1이 앞 |
| SELECT 14개 | 결과1–결과14, 탭 줄 스크롤과 숨은 탭 목록 단추 |
| 고정 탭 닫기(변경 없음) | 묻지 않고 닫힘 |
| 탭 전환 다시 그리기(#18 기록) | 모든 전환에서 Results 카드 전체가 다시 그려짐 |

- 회귀 테스트는 실행하지 않았다(요청 없음). 영향받을 수 있는 기능: 결과 표 편집·저장과 다시 실행 전 버리기 묻기, 창을 닫을 때 결과 저장 묻기, 결과 다시 읽기(필터·정렬·더 읽기),
  Generate SQL, 실행 계획 탭(Ctrl+L, 실제 계획), SQL Terminal, Results 숨기기·옆에 놓기·최대화, 테마 전환 뒤 활성이 아니던 창의 탭 줄 모양, Chromite Agent·MCP가 연 쿼리 창.

## 결과 영역 두 단계 탭 (2026-11-12)

사용자 요청(앱 변경 #54): "결과1,2를 그냥 Result 1처럼 영어로 나타낸다. 그리고 상단에는 Grid, Text, 실행계획, Server Output 항목이 있고, Grid탭의 child탭으로
Result1, Result2를 나타내는 게 어떤가? 탭은 영역 아래쪽에 위치하게 하고". 결정(2026-11-11): 두 단계 구조, Messages와 Server Output은 따로 둔다.
"결과 탭"(2026-11-08)의 한 줄 탭 줄을 바꾼다.

다른 도구 비교(결정 때 정리, 화면 문구에는 제품 이름을 쓰지 않음): DBeaver와 DataGrip은 결과마다 탭 + 출력 탭이 한 줄이고 표/텍스트는 결과 안의 보기 전환,
SSMS는 Results / Messages / Execution plan 위 탭에 여러 결과를 한 화면에 쌓음, Oracle 계열 도구(Orange, Toad, SQL Developer)는 종류별 탭(Grid, Text/Script Output, Plan, DBMS Output).

### 동작

- **위 탭(순서 고정):** `Grid | Text | 메시지 | Server Output | 실행 계획 | (터미널)`. 터미널은 그 쿼리 창이 SQL Terminal을 켰을 때만 맨 끝이다.
  결과가 몇 개든 위 탭 자리가 바뀌지 않는다(전에는 결과가 많으면 Messages·계획 탭이 오른쪽으로 밀려 스크롤해야 보였다).
- **Grid의 자식 탭:** 결과 집합마다 아래쪽(엑셀 시트처럼) `Result 1 | Result 2 | …`. 이름은 화면 언어와 관계없이 영어다. 결과가 하나여도 자식 탭 줄이 보인다.
  자식 탭에는 아이콘이 없고(고정 탭만 핀), 도구 설명은 그 결과의 SQL 첫 줄이다. 넘치면 FlatLaf의 탭 줄 스크롤과 숨은 탭 목록이다.
  결과마다의 보기 단추(값 패널·레코드·텍스트·차트·참조·집계)는 결과 뷰어 아래 오른쪽에 그대로 있다.
- **Text:** Grid의 자식 탭 모두를 그 순서대로(고정 탭 포함) 고정폭 글자로 이어 쓴다. 결과마다 `Result 1: SELECT * FROM t1` 제목 줄, 결과의 텍스트 보기와 같은 표 글자,
  빈 줄. 탭이 앞에 있을 때 만들고, 결과가 늘거나 다시 읽히거나(필터·정렬·더 읽기) 고정 탭을 닫으면 다시 만든다.
- **Messages:** 오류, 행 수, 경고, 실행 시간, 완료 시간. 오류 점·개수와 오류 위치로 가기는 그대로다.
- **Server Output:** 서버가 낸 출력만(Oracle·CUBRID `DBMS_OUTPUT`, Altibase `PRINT`, SQL Server `PRINT`·낮은 심각도 `RAISERROR`, PostgreSQL `RAISE NOTICE`·`INFO`).
  무엇이 출력인지는 [swing-server-output.md](swing-server-output.md) "경고 중 무엇이 출력인가". 출력이 없는 실행에서도 탭은 그 자리에 비어 있다.
  탭이 앞에 없을 때 새 출력이 오면 아이콘 오른쪽 아래에 점(경고 색)과 도구 설명 "서버의 새 출력"이 붙고, 탭을 고르면 지운다. 실행마다 비운다.
- **앞으로 오는 탭(#206 그대로):** 실행을 시작하면 메시지, 첫 결과가 나오면 Grid와 Result 1. 뒤의 결과는 자식 탭만 생긴다. 오류로 멈췄거나 결과가 없으면 메시지.
  SQL Terminal을 켠 실행은 터미널. 그 실행의 첫 결과는 Grid가 앞에 없으면 Grid에서 골라 두므로, 터미널을 끄거나 나중에 Grid를 고르면 Result 1이 보인다.
- **중간 오류(멈춤):** 앞의 Result 1·Result 2는 남고, 실행은 멈추며, 메시지가 앞(오류 점·개수), 오류 문장의 빈 결과 탭은 없다. 건너뛰고 계속이면 Grid가 그대로 앞이다.
- **행 수(쿼리 상태 줄):** Grid가 앞이면 고른 자식 탭의 행 수, 다른 위 탭이 앞이면 그 실행에서 읽은 행 수.
- **결과 고정(Query &gt; Pin Results):** Grid에서 고른 자식 탭(다른 위 탭이 앞이어도 Grid 안에서 고른 탭)을 고정하고 Grid를 앞으로 가져온다.
  `Result 3 (00:56:32)`, 핀 아이콘, 닫기 단추. 다음 실행은 고정하지 않은 자식 탭만 지우고 새 결과를 고정 탭 앞에 놓는다.
- **그대로인 것:** 쿼리 창마다 탭 줄(고른 위 탭과 자식 탭이 창에 남음), #18의 다시 그리기(`MainFrame.attachResults`는 위 탭 줄을 끼움, 코드 그대로), 결과 편집·저장 묻기,
  다시 읽기, Generate SQL, 실행 계획 탭(#58이 실제 계획 토글을 따로 봄).

### 설계

- **위 탭 줄은 그대로 쿼리 창의 것:** `QueryResultsView.getComponent()`가 위 탭 줄(`JTabbedPane`)을 돌려주고 메인 창은 그것을 Results 카드에 끼운다. 그래서 `MainFrame`의
  끼우기·숨기기 단추·다시 그리기 코드는 바꾸지 않았다(클래스 설명만 고침).
- **자식 탭 줄은 Grid 탭의 내용:** `resultTabs`(`JTabbedPane.BOTTOM`, 위 탭과 같은 `TOOL_TABS_STYLE`)가 Grid 탭을 채운다. 고정 탭 닫기 콜백은 자식 탭 줄에 둔다.
- **마지막으로 고른 결과 탭 기억을 지움(규칙 4):** 한 줄 탭에서는 Messages가 앞이면 고른 결과 탭이 없어 `lastResultTab`에 따로 기억했다. 이제 자식 탭 줄의 선택이 그 역할을
  하므로 필드를 지웠다. `showResult`는 Grid를 앞으로 가져오기만 하고(결과가 없으면 메시지), 실행의 첫 결과를 고르는 일은 `addGrid`가 한다.
- **Text는 보일 때만 만듦:** 결과 표의 글자는 EDT에서 만든다(`ResultSetTextView.format`, 결과마다 2만 행까지). 보이지 않는 동안 다시 만들지 않으려고 탭이 앞일 때만 만든다.
  결과 뷰어가 글을 내주는 `ResultSetViewerPanel.formatText`를 더했다(텍스트 보기와 같은 글).
- **아이콘:** 새 아이콘을 만들지 않고 있는 것을 썼다. Grid `results`, Text `format`(글줄), Server Output `comment`(앞에 표시가 있는 글줄), 메시지·계획·터미널은 그대로.
- **이름:** 사용자가 쓴 이름 그대로 Grid, Text, Server Output은 두 언어 모두 영어이고(`editor_results_grid`, `editor_results_text`, `editor_results_server_output`의 한국어 값도 영어),
  메시지·실행 계획·터미널은 지금처럼 언어를 따른다. 결과 이름 `editor_results_tab`은 두 언어 모두 `Result {0}`.

### 바뀐 파일

| 파일 | 바뀐 것 |
|---|---|
| `QueryResultsView` | 위 탭 Grid / Text / Messages / Server Output / 계획 / 터미널, Grid 안 아래쪽 자식 탭 줄, Text 탭(`refreshTextIfShown`), Server Output 탭과 새 출력 점(`appendServerOutput`, `updateOutputTab`), 고정·행 수·`showResult`가 자식 탭 줄을 봄, `lastResultTab` 삭제 |
| `SqlEditorPanel` | 경고를 출력과 경고로 가름(`isServerOutput`), 서버 출력을 Server Output 탭에, 터미널은 출력 다음 메시지, 클래스 설명 |
| `ResultSetViewerPanel` | `formatText`(Text 탭용) |
| `MainFrame` | 클래스 설명만(결과 탭 줄 모양) |
| `internal/EditorMessages`(`_ko`) | `editor_results_grid`, `editor_results_text`, `editor_results_text_title`, `editor_results_server_output`, `editor_results_server_output_new_tip` 추가, `editor_results_tab` = `Result {0}`(두 언어) |

### 확인 (2026-11-12)

빌드 `mvn -B clean package -f product/aggregate/pom.xml -T1C -Pproduct-chromite-swing` BUILD SUCCESS. Windows 11, 150%, 빌드 결과물 한 벌,
`-data`·`-configuration`·`CHROMITE_DATA`를 scratch에 두고 실행했다. 조작은 같은 프로세스에 붙인 시험 에이전트가 EDT에서 Swing 객체를 직접 다뤘다(화면 좌표·키보드 입력 없음).
SQLite 시험 DB(t1 3행, t2 5행, t3 7행)와 이 PC의 임시 PostgreSQL 17.

| 경우 | 결과 |
|---|---|
| SELECT 세 개 | 위 `Grid Text 메시지 Server Output 실행 계획`, Grid가 앞, 자식 탭 아래쪽 `Result 1 Result 2 Result 3`(도구 설명 각 SQL), 상태 줄 `3개 행` |
| Result 2 / 메시지 고름 | `5개 행` / `15개 행`(실행 전체) |
| Text 고름 | `Result 1: SELECT * FROM t1`과 표 글자, 세 결과가 차례로 |
| SQLite에서 Server Output | 비어 있음, 점 없음 |
| 메시지가 앞일 때 고정(Grid에서 Result 3을 고른 뒤) | Grid가 앞, `Result 3 (00:56:32)` 핀, 다시 고정하면 "이미 고정한 결과입니다." |
| 다시 실행(SELECT 두 개) | `Result 1 Result 2 Result 3 (00:56:32)`, Result 1이 앞, Text에 고정 결과 포함 |
| 셋째 문장 오류(멈춤) | 메시지가 앞 `메시지 (1)`(빨간 점), Result 1·Result 2와 고정 탭만, 오류 위치로 가기 → 3줄 |
| 셋째 문장 오류(건너뛰고 계속) | Grid가 앞, `Result 1 Result 2 Result 3 [고정]`, `메시지 (1)` |
| 오류만 / UPDATE만 | 메시지가 앞, 자식 탭은 고정 탭만, `0개 행` |
| 새 창 Y → X로 돌아옴 | Y는 빈 Grid(자식 탭 없음). X는 Grid / Result 2 그대로, `5개 행` |
| SQL Terminal 켬·실행·끔 | 실행 계획 뒤에 터미널, 실행 중 터미널이 앞 / 끄면 Grid와 Result 1 |
| SELECT 14개 | Result 1–14, 자식 탭 줄 스크롤과 숨은 탭 목록 단추 |
| 고정 탭 닫기(변경 없음) / 결과 하나 | 묻지 않고 닫힘 / 자식 탭 줄 `Result 1` 표시 |
| PostgreSQL NOTICE·INFO·WARNING + SELECT | Server Output `hello notice`, `info line`과 점, 메시지에 `careful`(WARNING)·행 수. Server Output을 고르면 점이 지워짐 |
| PostgreSQL 출력 없는 실행 / NOTICE 뒤 예외 | Server Output 비고 점 없음 / Server Output `before error`, 메시지에 오류 |
| 영어 화면(`-nl en`) | `Grid Text Messages Server Output Execution plan`, `Result 1 Result 2` |

- Oracle `DBMS_OUTPUT`, SQL Server `PRINT`·`RAISERROR`의 Server Output은 실행하지 못했다(이 PC의 Docker가 꺼져 있음). 읽는 코드는 그대로이고 쓰는 곳만 바뀌었다.
- 회귀 테스트는 실행하지 않았다(요청 없음). 영향받을 수 있는 기능: 결과 표 편집·저장과 다시 실행 전 버리기 묻기, 결과 다시 읽기, Generate SQL, 실행 계획 탭(Ctrl+L, 실제 계획),
  SQL Terminal, Results 숨기기·옆에 놓기·최대화, 테마 전환 뒤 활성이 아니던 창의 탭 줄, Chromite Agent·MCP가 연 쿼리 창, 서버 출력이 있는 연결(Oracle, SQL Server, Altibase, CUBRID).

## 상태 표시줄의 쿼리 창 칸 (2026-11-08)

사용자 요청(앱 변경 #2): "결과 표 아래 상태표시줄에 나타나는 항목들을 화면전체 상태표시줄로 옮긴다". 결정: 표시줄 전체를 연결 색으로 칠한다.

### 동작

- **칸:** 활성 쿼리 창의 상태 칸(상태 아이콘·문구 │ 서버 │ 사용자 │ DB/스키마 │ 커밋 방식 │ 열린 트랜잭션 │ 경과 시간 │ 행 수 │ 줄·열)이 메인 창 상태 표시줄에 있다.
  상태 문구는 왼쪽, 칸은 오른쪽으로 붙고, 업데이트 받기 진행("새 버전 X 받는 중 (n%)"과 막대)은 그 뒤 오른쪽 끝이다. 폭이 모자라면 지금처럼 서버 칸이 먼저 줄거나 빠진다.
- **쿼리 창이 아닐 때:** 빈 문서 영역, DDL 탭, 도구 문서(테이블 디자이너, ER 다이어그램, Activity Monitor 등)에서는 지금 문구(작업 공간 연결 수)이고 바탕은 캔버스다.
- **연결 색:** 활성 쿼리 창의 연결에 색(연결에 정한 색, 없으면 연결 종류의 색)이 있으면 상태 표시줄 전체 바탕이 그 색이다. 테마 글자 색이 그 색과 4.5:1이 안 되면
  모든 글자를 대비 색(`ConnectionColors.getTextColor`)으로 그린다. 업데이트 진행 글자도 같다. 색이 없는 연결(기본 Development)은 캔버스 그대로다.
  탭을 바꿀 때, 연결 설정을 바꿀 때(`connectionChanged` → `setConnection`), 테마를 바꿀 때 바로 바뀐다.
- **누르기와 도구 설명:** 커밋 방식 칸(누르면 연결 설정의 Auto-commit으로 안내), 열린 트랜잭션 칸(누르면 커밋 / 롤백 / 트랜잭션 로그 메뉴), 모든 칸의 도구 설명은 그대로다.
- **결과 아래 줄은 없다:** Results 카드 아래(숨기면 편집기 아래)에 있던 쿼리 상태 줄 자리를 지웠다(규칙 4).

### 설계

- **칸은 쿼리 창의 것, 칠하기는 상태 표시줄:** `QueryStatusLine`은 쿼리 창마다 하나이고 그 창이 값을 넣는다(실행, 커밋 방식, 열린 트랜잭션 1초 갱신). 메인 창은 활성 창의
  줄을 상태 표시줄 가운데에 끼우고(`StatusBar.setLine`), 작업 공간 문구는 그동안 숨긴다. 줄은 바탕을 그리지 않고(투명) 연결 색과 대비 글자 색을 정해 속성
  `chromite.band`(`QueryStatusLine.BAND_PROPERTY`)로 알린다. 상태 표시줄이 그 값으로 바탕을 칠하고 대비 글자 색을 클라이언트 속성 `chromite.statusBarForeground`에 둔다.
  업데이트 진행 글자(`UpdateUi`)는 그릴 때 이 속성을 읽는다(FlatLaf 스타일은 이 번들의 익명 클래스에 색을 넣지 못하므로 보조 글자 색도 직접 읽는다, `QueryStatusLine`의 `BandLabel`과 같은 방식).
- **위 선과 높이:** 쿼리 상태 줄의 위 1px 선은 상태 표시줄에 구분선이 없으므로(`StatusBar.background` = 캔버스, `topBorderWidth 0`) 지웠다. 칸 높이는 상태 표시줄 높이
  (`size.statusBar`)이고 따로 있던 `size.statusLine.query`(`Chromite.size.queryStatusLine.height`, 테마 세 파일)를 지웠다. 두 값은 같았다(26, 촘촘한 모드 24).
- **테마 전환:** 활성이 아니던 창의 줄은 끼울 때 Look and Feel을 맞추고(`updateLookAndFeel`), 줄의 `updateUI`가 테마별 연결 종류 색을 다시 정해 알린다.
  상태 표시줄의 `updateUI`도 지금 줄의 색을 다시 칠한다(부모가 자식보다 먼저 불리므로 둘 다 필요하다).

### 바뀐 파일

| 파일 | 바뀐 것 |
|---|---|
| `MainFrame` | `StatusBar.setLine`·`applyBand`(연결 색, 대비 글자 색 속성 `STATUS_BAR_FOREGROUND_KEY`), `attachStatusLine`이 상태 표시줄에 끼움. `resultsStatusHolder`·`documentStatusHolder`·`placeStatusLine`·Results 카드의 표시 리스너 삭제, 클래스 Javadoc |
| `QueryStatusLine` | 투명, 위 1px 선 삭제, 연결 색을 `BAND_PROPERTY`로 알림(`getBandColor`, `getBandForeground`), 높이 `size.statusBar`, 클래스 Javadoc |
| `UpdateUi` | 진행 글자가 상태 표시줄의 대비 글자 색을 따름 |
| `UiSizes`, `ChromiteLightLaf`·`ChromiteDarkLaf`·`ChromiteCompact.properties` | `QUERY_STATUS_LINE_HEIGHT`(`Chromite.size.queryStatusLine.height`) 삭제 |
| `SqlEditorPanel` | 주석(상태 줄이 메인 창 상태 표시줄에 보임) |

### 확인 (2026-11-08)

"결과 탭"과 같은 환경(빌드 결과물 한 벌, scratch 작업 공간, EDT 시험 에이전트, 150%). 연결: RT Plain(색 없음), RT Prod(Production 유형 색), RT Dark(연결 색 40,40,120).

| 경우 | 결과 |
|---|---|
| 문서 없음 / DDL 탭 | 바탕 캔버스(233,234,238), "작업 영역의 연결 3개", 쿼리 칸 없음 |
| RT Plain | 바탕 캔버스, 쿼리 칸(상태, `rt.db`, 자동 커밋, 시간, `3개 행`, `줄 1, 열 18`), 작업 공간 문구 숨김, 높이 26, 결과 카드에는 탭 줄만 |
| RT Prod(밝은 테마 / 어두운 테마) | 바탕 250,207,207 / 97,61,63, 글자는 테마 색(대비 충분) |
| RT Dark + 업데이트 진행 | 바탕 40,40,120, 모든 칸과 진행 글자 흰색(대비 색), 진행은 오른쪽 끝 |
| RT Plain에 연결 색 255,200,0을 넣고 연결 변경 알림 / 지움 | 바탕 255,200,0 / 캔버스 |
| 수동 커밋으로 바꾸고 UPDATE | 열린 트랜잭션 칸(손 모양 커서, 도구 설명). 누르면 메뉴 `[커밋] [롤백] [트랜잭션 로그…]`, 롤백 → 칸 사라짐 |
| 커밋 방식 칸 | 손 모양 커서와 도구 설명(누르기 동작은 그대로) |

- 회귀 테스트는 실행하지 않았다(요청 없음). 영향받을 수 있는 기능: 상태 표시줄의 작업 공간 연결 수, 업데이트 받기 진행 표시, 쿼리 상태 칸의 커밋 방식·열린 트랜잭션 누르기,
  촘촘한 모드의 상태 표시줄 높이, Results 숨기기(Ctrl+R) 뒤의 상태 칸 위치.
- 그대로 둔 것(보고): 대비 색은 지금처럼 본문 글자 색(`Label.foreground`)으로만 판단한다. 어두운 테마의 Production 색(97,61,63) 위의 보조 글자(`#73767c`)는 대비가 낮다
  (전에도 같은 색의 줄이었다).

## 쿼리 창은 한 서버의 창 (2026-11-12, 앱 변경 #69)

사용자 결정(2026-11-12): "현재는 편집창을 열어놓고 위에 도구모음줄에서 서버와 데이터베이스를 고를 수 있다. 그런데 서버를 고를 수 있게 하는게 맞나 하는 의문이 든다."
→ "제거 해서 연결된 세션은 그 서버의 세션으로 두는게 맞다고 생각된다." 제품의 목적은 사고를 막는 것이다. 같은 글이 클릭 한 번이나 방향키 하나로 다른 서버에서
돌기 시작하면 안 된다. 그래서 쿼리 창은 한 서버의 창이고, "연결 바꾸기" 명령도 만들지 않는다. 다른 서버에서 같은 글을 돌리려면 그 서버로 새 쿼리 창을 연다.

> 2026-11-12 같은 날 바뀜(앱 변경 #73, 아래 "쿼리 창의 연결 변경"): "열린 창의 서버는 바꿀 수 없다"가 "열린 창의 서버는 연결 변경 명령 하나로만 바뀐다"가 됐다.
> 서버 이름은 그대로 고를 수 없는 표시이고, 콤보·방향키·끌어 놓기·Object Explorer 메뉴·Chromite Agent 도구로는 여전히 바뀌지 않는다.
> 아래 "창을 다른 서버에 다시 묶던 경로" 표의 지금 상태는 그 절의 "여전히 막힌 경로"가 이어 받는다.
> 같은 날 #74("도구 막대는 연결 변경부터")로 아래의 서버 표시(QueryWindowServerIndicator)와 "서버 선택" 단추는 지웠다. 서버는 문서 탭과 상태 표시줄이 보인다.

### 동작

- **서버 표시:** SQL Editor 도구 막대 맨 앞, 예전 연결 콤보 자리에 같은 폭(220, 좁은 창에서는 100까지 줄어듦)으로 창의 서버를 보인다. 드라이버 아이콘과 연결 이름이고,
  연결에 색(연결에 정한 색, 없으면 Test·Production 같은 연결 종류의 색)이 있으면 이름을 Object Explorer·Registered Servers와 같은 알약(`ConnectionPill`)으로 감싼다
  (Production은 테두리도 같음). 긴 이름은 말줄임표로 줄고 알약은 보이는 글자만 감싼다. 도구 설명은 문서 탭과 같은 "연결: 이름 - 주소 (제품)"에 서버를 바꾸는 방법
  (2026-11-12 #73부터 "이 쿼리 창의 서버는 연결 변경(오른쪽 단추)으로만 바뀝니다.")을 붙인다. 라벨이라 포커스·키·마우스 입력이 없고, 콤보 테두리가 없어 꺼진 콤보처럼 보이지 않는다.
  키보드 Tab은 DB/스키마 콤보부터다.
- **DB/스키마 콤보:** 그대로다(`USE`를 따라가는 것 포함, #220).
- **서버가 없는 창:** 같은 자리에 "서버 선택" 단추가 있다. 단추, Query > Select Connection…(Ctrl+9), 서버 없이 실행(F5 등)·예상 계획(Ctrl+L)이 모두 같은 걸러 고르는 목록
  (`ObjectChooserDialog`, 제목 "서버 선택")을 연다. 고르면 그 창은 그 서버의 창이 되어 다른 창처럼 고정되고, 실행·계획은 고른 서버에서 이어서 돈다. 취소하면 아무것도 바뀌지 않는다.
  예전에는 실행·계획 때 "먼저 도구 모음에서 연결을 선택하십시오" 안내만 띄웠다. 서버가 없던 창에는 세션이 없으므로 고를 때 끝낼 세션도, 물을 트랜잭션도 없다.
- **서버가 있는 창의 Ctrl+9:** 아무것도 바꾸지 않고 상태 줄에 바꾸는 방법을 알린다(2026-11-12 #73부터 "이 쿼리 창은 X에서 실행합니다. 다른 서버에서 실행하려면
  연결 변경(서버 이름 옆 단추나 쿼리 메뉴)을 쓰십시오.", #74부터 "쿼리 도구 막대의 첫 단추나 쿼리 메뉴").
- **창 닫기:** 그대로 열린 트랜잭션을 묻는다(`confirmEndSession`, 트랜잭션 안전 규칙). 다른 DB 인스턴스로 바꾸는 DB 콤보의 질문도 그대로다.

### 서버 없이 열리는 창 (2026-11-12 코드 기준)

`SqlEditorPanel` 생성자에 `null` 연결이 들어가는 경로다. 모두 위의 "서버 선택"으로 한 번 고른다.

| 경우 | 경로 |
|---|---|
| File > Open File·Recent Files, 스크립트 묶기 없음, Object Explorer 선택 없음, 활성 쿼리 창 없음(또는 그 창도 서버 없음) | `MainFrame.openFile` |
| 다시 시작 뒤 복원·닫은 탭 다시 열기: 서버 없이 저장된 창, 또는 연결이 지워진 창 | `QueryWindowRecovery.restore`(`findConnection`이 null) |
| Query Library 쿼리 편집: 대상이 "실행할 때 묻기"이거나 정한 연결을 찾지 못함 | `QueryLibraryEditor.edit`(`findDefaultTarget`이 null) |
| Chromite Agent·MCP의 `open_sql_editor`: 대화에 연결이 없음 | `AiQueryWindowBridge.openSqlEditor` → `AiAssistantPanel.openInEditor` |
| Query History·Query Manager에서 연 문장의 연결이 지워짐 | `MainFrame.openHistoryQuery`, `QueryManagerPanel` |

File > New Query는 연결이 없으면 창을 열지 않고 "먼저 연결을 선택하십시오"라고 알린다(그대로. 2026-11-22부터 활성 탭의 연결이 먼저다:
아래 "새 쿼리는 활성 탭의 연결과 DB로").

### 창을 다른 서버에 다시 묶던 경로

검색으로 확인한 결과(`SqlEditorPanel.dataSourceContainer`에 값을 넣는 곳은 생성자, 예전 연결 콤보 리스너, 지금의 `chooseServer`뿐):

| 경로 | 전 | 지금 |
|---|---|---|
| 도구 막대 연결 콤보 | 다른 연결을 고르면 창 세션을 끝내고(열린 트랜잭션은 물음) 그 서버로 바꿈 | 삭제. 고를 수 없는 서버 표시 |
| Query > Select Connection…(Ctrl+9) | 고른 연결을 창의 연결 콤보에 넣어 바꿈 | 서버가 없는 창만 한 번 고름. 서버가 있는 창은 상태 줄 안내 |
| 끌어 놓기, Object Explorer·Registered Servers 메뉴 | 열린 창을 다른 서버로 옮기는 경로 없음(모두 새 쿼리 창) | 그대로 |
| Query Library 실행(다른 연결에서 실행) | 같은 연결의 쉬는 창을 쓰거나 새 창을 엶(`QueryLibraryEditor.run`), 다시 묶지 않음 | 그대로 |
| Chromite Agent 도구(`open_sql_editor`, 쿼리 창 목록·읽기·고치기) | 새 창을 열거나 글만 다룸. 창의 연결을 바꾸는 도구 없음 | 그대로 |
| 스크립트 연결 묶기(Scripts) | 열린 창은 바꾸지 않음 | 그대로 |

범위 밖이라 그대로 둔 것(창 세션이 아님): Chromite Agent 패널의 연결 콤보(대화의 연결), Query Library 편집 창 머리말의 대상 선택(쿼리 항목의 기본 대상).

### 설계

- **표시는 창의 것:** `QueryWindowServerIndicator`(새 파일)는 쿼리 창마다 하나이고 DB/스키마 콤보처럼 `SqlEditorToolBar`가 활성 창의 것을 그 자리에 끼운다
  (`SqlEditorPanel#getServerIndicator`). 쿼리 창이 없을 때는 고를 동작이 없는 같은 폭의 빈 표시를 끼운다(예전 `emptyConnectionCombo`).
  서버가 생기면(서버 고르기) 표시가 단추에서 라벨로 바뀌므로, 막대에 끼운 것을 바꾸지 않도록 표시는 둘을 담는 판이다.
- **폭 단위:** 표시의 폭은 콤보(`SqlEditorPanel.sizePicker`)와 같은 단위(논리 픽셀 220)이고, `OverflowToolBar`가 좁은 창에서 DB 콤보와 함께 줄인다.
- **고르기는 한 곳:** `SqlEditorPanel#chooseServer`가 단추·Ctrl+9·실행·계획의 고르기를 모두 맡는다. 목록은 예전 Ctrl+9와 같다(활성 프로젝트의 숨김·임시가 아닌 연결, 이름순).
- **테마:** 연결 종류 색은 테마마다 다르므로 표시의 `updateUI`가 알약과 글자 색을 다시 정한다. 보이지 않는 쪽(단추 또는 라벨)도 테마를 맞춘다.

### 바뀐 파일

| 파일 | 바뀐 것 |
|---|---|
| `QueryWindowServerIndicator`(새 파일) | 서버 표시와 "서버 선택" 단추 |
| `SqlEditorPanel` | 연결 콤보·`ConnectionRenderer`·`reloadConnectionItems`·전환 리스너 삭제, `getConnectionCombo` → `getServerIndicator`, `chooseServer`, 실행·계획 전 서버 고르기, 클래스 Javadoc |
| `SqlEditorToolBar` | 연결 콤보 자리에 서버 표시, `emptyConnectionCombo` → 빈 서버 표시, 클래스 Javadoc |
| `MainFrame` | Ctrl+9가 `chooseServer`를 부름(목록 만들기 삭제), 주석 |
| `internal/EditorMessages`(`.properties`, `_ko`) | `editor_sql_connection_tip`, `editor_sql_connection_selected_tip`, `editor_sql_select_connection`, `editor_sql_choose_connection` 삭제, `editor_sql_select_server(_tip)`, `editor_sql_server_fixed(_tip)` 추가 |
| `internal/ObjectExplorerMessages`(`.properties`, `_ko`) | `oe_select_connection_tip`을 "서버가 없는 활성 쿼리 창의 서버를 선택합니다."로 |
| `ExitTransactionCheck`, `QueryWindowContext`, `ScriptsPanel` | 주석만(창이 연결을 바꾸는 경우를 지움) |
| 문서 | 이 절, 위의 "SQL 파일"·"편집기 연결과 기본 DB/스키마"·"SQL Editor 도구 막대"·"콤보를 맨 앞으로" 표시, transactions.md, connection-lifecycle.md, swing-explorer-productivity.md, swing-query-window-recovery.md, swing-scripts-explorer.md |

### 확인 (2026-11-12)

빌드 `-Pproduct-chromite-swing` 결과물 한 벌, scratch 작업 공간·설정·`CHROMITE_DATA`, 한국어, 프로세스 안 EDT 시험 에이전트(OS 입력 없음).
연결: FS Dev A(SQLite, Development, 색 없음), FS Test B(SQLite, Test), 78자 PostgreSQL Production 연결(연결하지 않음). 100%(`-Dsun.java2d.uiScale=1`) 라이트, 150% 다크.

| 경우 | 결과 |
|---|---|
| 쿼리 창 없음 | 서버 자리 빈 칸(폭 220), DB 콤보 꺼짐 |
| FS Dev A / FS Test B / Production 창 | 아이콘+이름 / 초록 알약 / 빨간 테두리 알약 "PostgreSQL production reportin…"(말줄임표), Object Explorer와 같은 색. 폭 220, 포커스 안 됨, 키 바인딩 없음 |
| 서버가 있는 창에서 Ctrl+9 | 서버 그대로, 상태 줄 "이 쿼리 창은 FS Test B의 창입니다. …" |
| 서버 없는 새 창 | "서버 선택" 단추, 제목 "SQLQuery4.sql - 연결 안 됨" |
| 그 창에서 F5 | "서버 선택" 목록(연결 3개) → FS Test B → 같은 실행이 이어져 1개 행, 제목·상태 줄·표시가 FS Test B. 다시 Ctrl+9는 안내만 |
| Open File(선택 없음) | `no-server.sql - 연결 안 됨`, 단추 → 목록 → 취소하면 그대로, Ctrl+9 → FS Dev A → F5 1개 행 |
| 좁은 창(논리 760) | 서버 표시·DB 콤보가 100까지 줄고 뒤 단추는 » 메뉴 |
| 다크 ↔ 라이트 전환 | 알약·글자 색이 테마를 따름 |

- 복원한 창의 연결이 지워진 경우, Query Library "실행할 때 묻기" 편집, Agent의 연결 없는 `open_sql_editor`는 같은 생성자 경로(`null`)라 실행해 보지 않았다.
- 회귀 테스트는 실행하지 않았다(요청 없음). 영향받을 수 있는 기능: 쿼리 창 열기(새 쿼리, 파일, 복원, Query Library, Agent, 기록), 서버 없는 창의 실행·예상 계획,
  Ctrl+9, 탭 제목·상태 줄의 연결, 좁은 창의 SQL Editor 도구 막대, 테마 전환.

### 운영 알약의 아래 테두리 (2026-11-12, 앱 변경 #71 a)

- **결함:** 한국어 150%(밝은 테마 새로 시작, 어두운 테마로 바꾼 뒤)에서 Production 연결의 서버 표시 알약이 아래 테두리를 잃었다.
- **원인:** 라벨(`QueryWindowServerIndicator.ServerLabel`)이 글자 줄 높이(ascent + descent + leading)만큼만 컸는데 `ConnectionPill.paint`는
  기준선 + descent + 아래 여백 1까지 그린다. leading이 0이라 알약이 라벨 밖으로 1 논리 px(150%에서 1.5 px) 넘쳐 잘렸다(#234의 표시, #236의 글꼴 치수로 드러남).
- **고침:** `ConnectionPill.getOverhang`이 그리기와 같은 계산(대문자 높이 + 위 여백, descent + 아래 여백)으로 글자 줄 밖으로 넘치는 높이를 알려 주고,
  라벨 테두리(`PillSpace`)가 그만큼 위아래에 같은 여백을 둔다(같은 양이라 이름이 도구 막대 가운데에 그대로 있음). 글꼴을 잴 때마다 읽어 테마·밀도 전환도 따른다.
  표시 높이는 18 → 20(도구 막대 32 안).
- **다른 알약:** Object Explorer·Registered Servers 트리 행은 행 높이(22, 촘촘한 모드 20)가 글자 줄(18)보다 커서 잘리지 않는다. 계산: 행 22에서 알약 2.9–21.0,
  촘촘한 모드 행 20에서 1.9–20.0(꼭 맞음). 문서 탭은 알약을 쓰지 않는다.
- **2026-11-12 #74:** 서버 표시가 없어져 그 라벨의 위아래 여백(PillSpace)도 함께 없어졌다. ConnectionPill.getOverhang은 연결 변경 목록의 행이 쓴다.
- **확인(테스트 에이전트, 같은 계산으로 알약 위·아래와 라벨 높이 비교):** 서버 표시·두 트리 모두 안쪽. 100%·150% × 한국어·영어 × 밝은 새로 시작·어두운 전환 뒤
  × 촘촘한 모드 켬·끔.

### 서버 도구 설명의 제품 줄 (2026-11-12, 앱 변경 #71 d)

- **결함:** 첫 실행 뒤 서버 표시의 도구 설명에 서버 배너 전체가 나왔다(SQL Server: 탭 문자가 든 다섯 줄, 저작권 줄까지).
- **원인:** `QueryStatusLine.describeServerDetails`가 `getDatabaseProductVersion()`을 그대로 붙였다. 이 글은 한 줄이 아니다: SQL Server·PostgreSQL 모델은
  드라이버의 버전 뒤에 서버 배너(`@@VERSION`, `version()`)를 다음 줄로 붙이고, Oracle 드라이버는 처음부터 두 줄이다. 같은 함수를 쓰는 문서 탭 도구 설명과
  상태 표시줄의 서버 칸 도구 설명도 같았다.
- **고침:** `QueryStatusLine.describeProduct`: 제품 이름 + 제품 버전 첫 줄의 첫 점 숫자(`\d+(\.\d+)+`), 숫자가 없으면 그 첫 줄. 세 도구 설명이 함께 바뀐다.
  Database 정보 등 배너 전체를 보이는 다른 화면은 그대로다.

| DB(테스트 VM) | 드라이버 이름 / 제품 버전(요약) | 표시 |
|---|---|---|
| SQL Server 2022 | `Microsoft SQL Server` / `16.00.4315` + 배너 4줄 | Microsoft SQL Server 16.00.4315 |
| Oracle 26ai Free | `Oracle` / `Oracle AI Database 26ai Free Release 23.26.3.0.0 - …` + `Version 23.26.3.0.0` | Oracle 23.26.3.0.0 |
| PostgreSQL 17 | `PostgreSQL` / `17.11 (Debian 17.11-1.pgdg13+2)` + `version()` 줄 | PostgreSQL 17.11 |
| MariaDB 11 | `MariaDB` / `11.8.9-MariaDB-ubu2404` | MariaDB 11.8.9 |
| MySQL 8.4 | `MySQL` / `8.4.13` | MySQL 8.4.13 |
| Altibase 7.3 | `Altibase` / `7.3.0.0.7` | Altibase 7.3.0.0.7 |

- **확인:** SQL Server·Oracle·PostgreSQL·MariaDB는 앱에서 연결해 서버 표시·문서 탭 도구 설명을 읽음. MySQL·Altibase 드라이버는 앱에 들어 있지 않아 같은 JDBC
  드라이버로 잰 글(`getDatabaseProductName/Version`)을 `describeProduct`에 넣어 확인.

## 쿼리 창의 연결 변경 (2026-11-12, 앱 변경 #73)

> 2026-11-12 #74("도구 막대는 연결 변경부터"): 아래의 "서버 표시 오른쪽 끝 단추"는 서버 표시와 함께 없어지고 연결 변경 단추는 SQL Editor 도구 막대의
> 첫 컴포넌트가 됐다. 서버 표시·setChangeButton·QueryWindowServerIndicator를 말하는 아래 줄은 그때의 모양이다.

사용자 결정(2026-11-12): "그냥 여기엔 처음에 니가 추천한대로 연결 변경을 하자. ssms도 보니까 연결 버튼과 연결변경 버튼이 있다".
#69("쿼리 창은 한 서버의 창")의 "열린 창의 서버는 바꿀 수 없다"를 "열린 창의 서버는 명시적인 명령 하나로만 바뀐다"로 바꾼다. 서버 이름은 그대로 고를 수 없는
표시이고, 클릭 한 번이나 방향키로 서버가 바뀌는 길(콤보)은 다시 만들지 않는다.

### 동작

- **명령 하나, 세 자리:** 연결 변경(Change Connection…, `SqlEditorPanel#changeConnection`)은 SQL Editor 도구 막대 서버 자리 오른쪽 끝의 아이콘 단추,
  문서 탭 오른쪽 클릭 메뉴(이름 바꾸기 뒤), Query 메뉴(Select Connection… 뒤)에 있다. 셋 다 메인 창의 동작 하나(`changeConnectionAction`)이거나 같은 메서드를
  부르고, 켜짐은 `canChangeConnection`(실행·예상 계획·결과 저장·커밋 방식 전환·열린 트랜잭션의 문장이 도는 동안 꺼짐)이다. 단축키는 없다.
- **목록:** 서버 선택과 같은 걸러 고르는 목록(`ObjectChooserDialog`, 제목 "연결 변경")에 지금 서버가 골라진 채로 열린다. 이름은 Object Explorer와 같은
  연결 색 알약으로 보이고(운영은 테두리), 정하는 단추 글자는 "변경"이다. 지금 서버를 고르거나 취소하면 아무것도 바뀌지 않는다.
- **결과 변경:** 결과 표에 저장하지 않은 변경이 있으면 "버리고 변경 / 취소"를 묻는다(기본 취소).
- **트랜잭션(안전 규칙):** 창의 자기 세션에 열린 트랜잭션이 있으면(DB의 답, 확인할 수 없는 것 포함) 창 닫기와 같은 질문(`ExitTransactionCheck.confirmEndSession`)이
  커밋 / 롤백 / 취소를 묻는다. 취소하면 서버·세션·트랜잭션·결과가 그대로다. DB가 아무것도 쥐지 않았으면 묻지 않는다. 창들이 연결의 주 문맥을 함께 쓰는 설정에서는
  창 닫기처럼 세션이 끝나지 않으므로 묻지 않는다(트랜잭션은 그 연결의 주 문맥에 남아 같은 연결의 창들이 보인다).
- **옮기기:** 옛 세션은 창 닫기처럼 닫고(`QueryWindowContext.release`), 서버 고르기와 같은 적용(`applyServer`)으로 서버 표시·알약, 탭 제목·아이콘·도구 설명,
  상태 표시줄, DB/스키마 콤보(새 서버의 목록과 기본값, 연결되어 있지 않으면 실행할 때 연결), 실제 계획 토글(`SQLActualPlanSupport`), 자동완성·강조 방언,
  Object Explorer 연결(Link with Editor), 다시 시작 뒤 복원 기록(10초마다 창 상태를 읽음, `QueryWindowRecovery.SAVE_INTERVAL_MS`)이 새 서버를 따른다. 편집기 글, `@set` 변수, Terminal 출력은 남는다.
  상태 줄에 "이 쿼리 창은 이제 X에서 실행합니다."
- **옛 서버의 결과:** 지운다(고정한 결과 포함, `QueryResultsView.clearAll`), Messages·Server Output·실행 계획도. #234 전의 콤보 전환은 결과를 그대로 두었다.
  결과 표의 편집 모델과 Export·필터·다음 페이지 다시 읽기는 결과를 만든 실행 문맥(옛 서버)을 쥐므로, 남겨 두면 새 서버를 보이는 창에서 옛 서버에 쓰거나 다시 읽는다
  (창이 세션을 함께 쓰는 설정이면 옛 연결의 주 문맥이 열려 있어 실제로 된다). 결과마다 막는 것보다 지우는 것이 작고 확실하다.
- **Modify 창:** 원본 객체(Debug, Trace, 실행 뒤 Object Explorer 다시 읽기)는 옛 서버의 개체라 지우고 보통 쿼리 창이 된다. 복원한 창의 기본 DB/스키마 이름도 옛 서버의 것이라 지운다.
- **서버가 없는 창:** 그대로 "서버 선택" 단추이고 연결 변경 단추를 두지 않는다. 메뉴의 연결 변경은 그 창에서 서버 선택과 같다(끝낼 세션이 없음).
- **Ctrl+9(Select Connection…):** 그대로다. 서버가 있는 창에서는 아무것도 바꾸지 않고 상태 줄에 바꾸는 방법(연결 변경)을 알린다.

### 결정

- **아이콘:** `UiIcons`에 연결 변경 아이콘이 없다. 서버 선택 단추와 같은 `connection`(서버 두 칸)을 쓴다: 둘 다 창의 서버를 고르는 명령이다. 따로 그린다면
  `connection`에 양방향 화살표 배지를 얹은 16px SVG(color·duotone 팩 각 light/dark)를 제안한다(이번에는 그리지 않음).
- **Query 메뉴:** Select Connection…(Ctrl+9, 서버 없는 창)과 Change Connection…(단축키 없음)을 나란히 둔다. 하나로 합치면 Ctrl+9가 서버가 있는 창의 서버를 바꾸게
  되어 "Ctrl+9는 그대로"와 어긋난다. 둘은 도구 막대의 두 모양(서버 선택 단추, 연결 변경 단추)과 짝이고 같은 목록·적용 코드(`listConnections`, `applyServer`)를 쓴다.
- **도구 막대 단추 하나:** 단추는 `SqlEditorToolBar`가 하나 만들고 활성 창의 서버 표시에 옮겨 끼운다(`QueryWindowServerIndicator#setChangeButton`). 빠진 창의
  표시는 단추를 놓는다(다시 그릴 때 활성 창의 단추를 빼앗지 않게). 단추는 표시 폭(220) 안 오른쪽 끝(BorderLayout EAST)이라 이름 길이와 상관없이 자리가 같다.
- **좁은 창:** 서버 표시가 `PICKER_MIN_WIDTH`(100)까지 줄 때 이름이 말줄임표로 먼저 줄고 단추(26×24, 촘촘한 모드 24×22, 다른 아이콘 단추와 같음)는 그대로다.
- **한국어 문구:** 다른 메뉴 항목처럼 끝의 "…"를 뺀 "연결 변경"이다.

### 여전히 막힌 경로 (2026-11-12 코드 검색)

`SqlEditorPanel.dataSourceContainer`에 값을 넣는 곳은 생성자와 `applyServer`뿐이고, `applyServer`는 `chooseServer`(서버 없는 창)와 `changeConnection`만 부른다.
`changeConnection`을 부르는 곳은 `MainFrame.changeConnectionAction`(Query 메뉴, 도구 막대 단추)과 `DocumentTabMenu`(탭 메뉴)뿐이다.

| 경로 | 지금 |
|---|---|
| 콤보·방향키 | 없음(서버 이름은 라벨, 포커스 안 됨) |
| 끌어 놓기 | 쿼리 창에 `TransferHandler`·`DropTarget` 없음(글자 끌어 놓기만) |
| Object Explorer·Registered Servers 메뉴 | 새 쿼리 창만 엶, 열린 창의 서버를 바꾸지 않음 |
| Chromite Agent·MCP 도구 | `changeConnection`·`chooseServer`를 부르는 곳 없음 |
| Query Library 실행, 스크립트 연결 묶기 | 그대로(새 창 또는 다음에 열 때) |

### 바뀐 파일

| 파일 | 바뀐 것 |
|---|---|
| `SqlEditorPanel` | `changeConnection`, `canChangeConnection`, 서버 고르기와 함께 쓰는 `applyServer`·`listConnections`, Ctrl+9 안내 문구, 클래스 Javadoc |
| `QueryWindowServerIndicator` | 오른쪽 끝 연결 변경 단추 자리(`setChangeButton`), 높이는 보이는 것 중 큰 것, 도구 설명 |
| `SqlEditorToolBar` | 단추 하나를 만들어 활성 창의 표시에 옮겨 끼움 |
| `MainFrame` | `changeConnectionAction`(Query 메뉴, 켜짐), Ctrl+9 Javadoc |
| `DocumentTabMenu` | 탭 메뉴의 연결 변경 |
| `ObjectChooserDialog` | 정하는 단추 글자와 연결 색 알약을 받는 `choose` |
| `QueryResultsView` | 고정 결과까지 지우는 `clearAll` |
| `internal/EditorMessages`(`.properties`, `_ko`) | `editor_sql_server_fixed*` → `editor_sql_server_change_hint`·`editor_sql_server_change_tip`, `editor_sql_select_server_tip` 고침, `editor_sql_change_connection*`, `editor_sql_connection_changed` |
| `ExitTransactionCheck`, `QueryWindowContext`, `ScriptsPanel` | 주석만 |
| 문서 | 이 절, "쿼리 창은 한 서버의 창"·"SQL 파일"·"편집기 연결과 기본 DB/스키마"·"콤보를 맨 앞으로", transactions.md, connection-lifecycle.md, swing-explorer-productivity.md, swing-scripts-explorer.md |

### 확인 (2026-11-12)

빌드 `-Pproduct-chromite-swing` 결과물 한 벌, scratch 작업 공간·설정·`CHROMITE_DATA`, 프로세스 안 EDT 시험 에이전트
(OS 입력 없음), 시험 DB는 SSH 터널(SQL Server 2022, PostgreSQL 17), scratch DB `chr_change_connection`(두 서버).

| 경우 | 결과 |
|---|---|
| SQL Server 창 → PostgreSQL(도구 막대 단추) → SQL Server(Query 메뉴) | 표시·탭 제목·도구 설명·상태 표시줄(호스트, 사용자, DB)·DB 콤보(master ↔ public)·실제 계획(켜짐 ↔ 꺼짐, 이유 도구 설명)이 따라옴. 바꾼 뒤마다 실행: `@@SERVERNAME` = 서버 컨테이너 이름, `version()` = PostgreSQL 17.11 |
| 수동 커밋 + 커밋하지 않은 INSERT → 연결 변경 → 취소 | 서버·세션·트랜잭션 그대로. 다른 세션: `READPAST` 0행, `NOLOCK` 1행(커밋 안 됨). 그 뒤 창이 커밋 → 다른 세션에서 보임 |
| 같은 경우 → 롤백(탭 메뉴) | 창이 PostgreSQL로, 다른 세션 `NOLOCK`으로도 0행 |
| 같은 경우 → 커밋(도구 막대) | 창이 PostgreSQL로, 다른 세션에서 행이 보임 |
| 열린 트랜잭션 없음 | 질문 없이 바뀜 |
| 옛 세션 | 바꾼 뒤 SQL Server `sys.dm_exec_sessions`의 창 세션 1 → 0 |
| `WAITFOR DELAY`·`pg_sleep` 실행 중 | 도구 막대 단추·Query 메뉴·탭 메뉴 모두 꺼짐, 끝나면 켜짐 |
| 고정 결과 + 저장하지 않은 셀 변경 | "버리고 변경 / 취소": 취소는 그대로(결과 2개, 고정 1), 버리고 변경은 결과 0, DB 값 그대로 |
| 서버 없는 창 | "서버 선택" 단추 그대로(연결 변경 단추 없음), 메뉴의 연결 변경은 "서버 선택" 목록(확인 단추) |
| 운영 연결이 대상·지금 서버 | 운영 알약(테두리)이 표시와 목록에 보이고 바꾸기·실행이 됨 |
| Ctrl+9(서버 있는 창) | 그대로, 상태 줄에 연결 변경 안내 |
| 모양 | 한국어 150%·영어 100%, 라이트·다크(시작·전환 뒤), 촘촘한 모드, 짧은·긴 이름, 좁은 창(서버 표시 100, 이름만 줄어듦). 단추 26×24(촘촘 24×22)로 다른 아이콘 단추와 같음, 운영 알약 테두리 온전 |

- 회귀 테스트는 실행하지 않았다(요청 없음). 영향받을 수 있는 기능: 서버 선택(서버 없는 창, Ctrl+9), Select Database/Schema 목록(같은 `ObjectChooserDialog`),
  SQL Editor 도구 막대 배치와 좁은 창, 문서 탭 메뉴, 결과 고정, 창 닫기의 트랜잭션 질문.

## 도구 막대는 연결 변경부터 (2026-11-12, 앱 변경 #74)

사용자 결정(2026-11-12): "연결되어있는 서버는 보여줄 필요 없다. 연결 변경부터 가장 좌측으로 땡겨서 아이콘 리스트가 시작되게 한다"

### 동작

- **도구 막대:** [연결 변경] │ [DB/스키마 ▾] │ [실행] [중지] … 서버 표시(드라이버 아이콘, 이름, 연결 색 알약), 서버가 없는 창의 "서버 선택" 글자 단추,
  쿼리 창이 없을 때의 220 폭 빈 칸이 모두 없어졌다. 연결 변경 단추는 막대의 첫 컴포넌트라 창을 바꿔도 DB 콤보와 뒤 단추들이 움직이지 않는다.
- **단추:** Query > Change Connection…과 같은 동작(`MainFrame.changeConnectionAction`, `connection` 아이콘). 켜짐은 `canChangeConnection`이고 쿼리 창이 없으면
  다른 단추처럼 꺼진다. 서버가 없는 창에서는 같은 단추가 서버를 고르고(`changeConnection` → `chooseServer`), 도구 설명과 접근성 이름이 "서버 선택"이 된다
  (`updateQueryActions`가 동작의 설명을 바꾸고 단추가 따른다). Query > Select Connection…(Ctrl+9)과 서버 없이 실행·계획하는 경로는 그대로다.
- **서버가 보이는 곳:** 문서 탭(드라이버 아이콘, `파일 - 연결 이름`, 도구 설명 `연결: 이름 - 주소 (제품)`), 상태 표시줄의 서버 칸(호스트:포트, 도구 설명에 제품)과
  연결 종류 색 띠(`QueryStatusLine`의 `BAND_PROPERTY`: 운영은 분홍 띠, 연결하기 전에도 보임), Object Explorer·Registered Servers의 알약. 창 제목 줄은 서버를 보이지 않는다.
  운영 창은 상태 표시줄의 띠로 한눈에 알아본다. 문서 탭은 연결 종류 색을 보이지 않는다(보고만, 새 표시는 더하지 않음).
- **Ctrl+9 안내:** 서버가 있는 창에서 "… 연결 변경(쿼리 도구 막대의 첫 단추나 쿼리 메뉴)을 쓰십시오."

### 지운 것

`QueryWindowServerIndicator`(`ServerLabel`, #71 a의 알약 위아래 여백 `PillSpace`, `WIDTH` 220, `setChangeButton`), `SqlEditorToolBar`의 빈 서버 표시와 단추를
활성 창의 표시로 옮기던 처리, `SqlEditorPanel`의 서버 표시 필드·`getServerIndicator`·표시를 고치던 세 줄, 표시만 쓰던 문구 `editor_sql_select_server_tip`,
`editor_sql_server_change_tip`. `SqlEditorPanel.PICKER_MIN_WIDTH`는 다시 `private`이다(서버 표시가 함께 쓰던 것). `ConnectionPill.getOverhang`은 연결 변경 목록의 행이
쓰므로 남겼다.

### 여백 (논리 px, 테스트 에이전트로 잰 값)

| | 보통 | 촘촘한 모드 |
|---|---|---|
| Standard 도구 막대: 왼쪽 여백 → 첫 단추 | 8 | 6 |
| SQL Editor 도구 막대: 왼쪽 여백 → 연결 변경 단추 | 8 | 8 |
| 단추 크기 | 26×24 (Standard와 같음) | 24×22 (Standard와 같음) |
| 단추 → 구분선 → DB 콤보 | 0, 구분선 7, 0 (Standard의 단추 → 구분선과 같음) | 같음 |

촘촘한 모드에서 SQL Editor 도구 막대의 왼쪽 여백(8)이 Standard(6)보다 2 넓은 것은 이번 변경 전부터다(`UiSizes.EDITOR_TOOL_BAR_PADDING`, 보고만).

### 좁은 창

DB 콤보가 먼저 100까지 줄고, 그다음 뒤쪽 단추(Query History, 서식, 들여쓰기…)부터 » 메뉴로 간다. 연결 변경 단추는 맨 앞이라 넘치지 않는다.

### 확인 (2026-11-12)

scratch 작업 공간·설정·`CHROMITE_DATA`, 프로세스 안 EDT 시험 에이전트. 한국어 150%·100%, 영어 100%, 라이트, 다크(시작·전환 뒤),
촘촘한 모드, 쿼리 창 없음, 서버 없는 창, 짧은·운영·긴 이름, 좁은 창(620).
서버 없는 창의 도구 설명·접근성 이름 "서버 선택", 서버 있는 창 "연결 변경",
쿼리 창 없음은 꺼짐. 회귀 테스트는 실행하지 않았다.

## 테마 전환 뒤 카드 테두리 (2026-11-12)

증상(앱 변경 #67 검토 중 사용자 보고): 실행 중 테마를 바꾸면 도구 창 카드(둥근 모서리) 밖에 회색 사각형 1px 테두리가 생긴다(왼쪽·위에 ㄱ자로 보임).
새로 시작한 창에는 없다.

- 테두리의 정체(측정: 테스트 에이전트로 문서 영역 루트 아래의 테두리가 있는 컴포넌트를 셈): 새로 시작하면 머리말(`Header`)의 아래 선 4개뿐이다.
  테마를 바꾸면 `DockedSimplePanel` 5개(카드마다 하나)에 `CompoundBorder(EmptyBorder, LineBorder(1, Component.borderColor))`가 붙는다
  (라이트 `#d1d3d9`, 다크 `#40434a`). 이것은 ModernDocking 1.4.9의 `ActiveDockableHighlighter.setNotSelectedBorder`가 만드는 테두리이고,
  라이브러리는 Look and Feel이 바뀔 때마다 `DockingAPI`의 `UIManager` 리스너가 `invokeLater`로 `DockingInternal.updateLAF`를 부르고, 그것이 모든 패널에
  이 테두리를 다시 넣는다(바이트코드 확인). `ToolWindowDocking.decorate()`가 이 테두리를 지운다.
- 원인: `ToolWindowDocking`의 Look and Feel 리스너가 `scheduleUpdate()`를 바로 불렀고, `scheduleUpdate`는 이미 예약된 갱신이 있으면 새로 예약하지 않는다.
  `ChromiteTheme.install`이 한 번의 설치에서 Look and Feel을 두 번 바꾸면(화면 언어의 글자가 semibold 글꼴에 없을 때 BOLD로 다시 설치) EDT 대기열이
  라이브러리 갱신 1 → 장식 → 라이브러리 갱신 2 순서가 되어, 두 번째 갱신이 다시 넣은 테두리가 남았다.
- 왜 #67에서 드러났나: #67 전에는 한국어 화면의 semibold 글꼴(Pretendard SemiBold)이 한글을 가져 설치가 한 번이었다. #67부터 Windows semibold 글꼴
  Segoe UI Semibold에 한글이 없어 한국어 화면의 테마 설치가 두 번이 됐다. 영어 화면은 지금도 한 번이라 테두리가 생기지 않는다(같은 측정: 4개 그대로).
  devel(#67 전)에서는 두 번 설치하는 화면 언어가 없어 나타나지 않는다(코드의 경쟁은 그대로 있었다).
- 고친 것: 리스너가 `SwingUtilities.invokeLater(this::scheduleUpdate)`로 한 단계 늦게 예약한다. 테마 설치는 EDT 작업 하나 안에서 끝나므로, 그 안에서 생긴
  라이브러리 작업이 모두 대기열에 들어간 뒤에 예약되어 장식이 마지막에 돈다. 사용자가 닿는 길(View > Theme, Options의 테마 단추, "시스템 설정 따르기"에서
  운영체제 테마 바뀜) 모두 `ChromiteTheme.install(true)`을 지난다.
- 두 번 설치도 줄였다(검토 요청): 한국어 화면에서는 테마·촘촘한 모드 전환, 운영체제 테마 바뀜마다 Look and Feel이 두 번 바뀌어 모든 `lookAndFeel` 리스너가
  두 번 돌았다. semibold 판단 결과는 프로세스 안에서 바뀌지 않으므로(플랫폼의 semibold 글꼴과 화면 언어가 고정) `UiSemibold`가 첫 판단을 기억하고,
  그 뒤의 설치는 `semibold.font = bold`를 처음부터 extra defaults에 넣어 한 번만 설치한다. 두 번 설치는 프로세스의 첫 설치(메인 창 전)뿐이다.
  위 장식 예약 수정은 그대로 둔다(설치가 두 번 바꾸는 경우가 다시 생겨도 장식이 마지막에 돈다).
- 측정(150%, 테스트 에이전트가 `UIManager`의 `lookAndFeel` 변경 수를 셈): 테마 전환·촘촘한 모드 전환 한 번에 한국어 2 → **1**, 영어 1 → 1(운영체제와 같은 테마로 "시스템 설정 따르기"는 설치하지 않아 0).
  카드 테두리(라이트 → 다크 → 시스템 → 촘촘한 모드 켜고 끄기 뒤): 두 수정 모두 머리말 선 4개뿐, 기억만(장식 예약 수정을 되돌린 빌드) 4개,
  장식 예약 수정만(기억 전 커밋) 4개, 둘 다 없음(#67 첫 커밋) 4개 + 카드 5개에 테두리. 두 수정이 각각 따로 테두리를 막는다.

## 테마 전환과 분할 창 위치 (2026-12-02, 앱 변경 #207)

증상(#203 작업 중 발견): 테마를 바꿀 때마다(라이트 ↔ 다크, "시스템 설정 따르기"에서 운영체제 테마 바뀜) 메인 창의 Results 카드가 몇 px씩 낮아진다.

- 측정(기준 커밋 282d1c5323, 테스트 에이전트가 화면의 모든 `JSplitPane`의 분할선 위치와 양쪽 크기를 전환마다 읽음, 논리 px):
  - 메인 창 Results 카드: 전환마다 **4px**씩 낮아짐(150%: 276 → 272 → 268 → 264 → 260, 100%: 280 → 276 → 272 → 268 → 264). 위의 문서 카드가 그만큼 커짐.
  - 우측 표시 중: 왼쪽·오른쪽 경계(`documentsSplit`, resizeWeight 0.5)가 전환마다 오른쪽으로 2px(973 → 975 → … → 981), 왼쪽 Results 카드 4px, 오른쪽 칸의
    Results 카드(`QueryWindowPane`의 분할, 0.6) 2px씩 줄어듦.
  - 그대로인 것: 도구 창 열(라이브러리의 분할 창 4개)과 별도 창의 편집기·Results 분할(272 그대로).
- 원인: ModernDocking은 Look and Feel이 바뀌면 `invokeLater`로 `DockingInternal.updateLAF`를 부르고, 그것이 모든 패널(`DockedSimplePanel`·`DockedTabbedPanel`)에
  `ActiveDockableHighlighter.setNotSelectedBorder`의 테두리(빈 1px + 선 1px, 한쪽 2px)를 다시 넣은 뒤 같은 작업 안에서 `updateComponentTreeUI`로 배치한다
  (바이트코드 확인, "테마 전환 뒤 카드 테두리"). `ToolWindowDocking.decorate()`는 그 뒤에 예약된 작업에서 테두리를 지웠다. 그 사이의 배치에서 문서 영역이
  가로·세로 4px 작았다(전환 중 크기 변화 추적: 1953×1262 → 1949×1258 → 1953×1262).
  분할 창은 UI가 바뀌면 새 배치 관리자(`BasicSplitPaneUI.resetLayoutManager`)를 쓰고, 새 관리자의 첫 배치는 지난 크기를 몰라 분할선을 픽셀 위치 그대로 둔다
  (줄어든 4px는 아래·오른쪽 카드가 잃음). 테두리를 지워 다시 커질 때는 resizeWeight대로 나눈다(Results 분할 1.0은 4px 모두 문서 카드, 0.5는 반씩).
  그래서 전환 한 번에 Results 카드가 4px, 오른쪽 칸 경계가 2px 옮겨진 채로 남는다. 별도 창은 도킹 밖이라 테두리가 없어 움직이지 않았다.
  도구 창 열의 분할 창은 테두리가 붙는 패널의 바깥에 있어 크기가 바뀌지 않았다.
- 고친 것(`ToolWindowDocking.decorate(Container)`): 장식한 패널에 `border` 속성 리스너를 달아, 라이브러리가 테두리를 넣는 순간 지운다. 테두리가 있는 배치가
  생기지 않으므로 문서 영역의 분할 창(Results, 우측 표시의 경계와 오른쪽 칸)이 고쳐지고, 문서·도구 창 안의 다른 분할 창(결과 그리드의 값 패널 1.0,
  관리 화면 0.45~0.75처럼 resizeWeight가 0보다 큰 것)도 같은 배치를 겪지 않는다(이것들은 코드로 판단, 측정하지 않음). 리스너는 지웠다가 다시 달아 한 번만 붙는다. 새 패널은 도킹이 바뀔 때마다 도는 장식에서 리스너를 받는다. 장식 예약(위 절)은 색·불투명 같은
  나머지 장식 때문에 그대로 둔다.
- `SplitHost`나 분할 창에서 전환 뒤 크기를 다시 맞추는 방법은 쓰지 않았다. 원인은 테두리가 붙은 한 번의 배치이고, 분할 창마다 고치면 손대지 않은
  분할 창(결과 그리드, 관리 화면)은 그대로 움직인다.
- 확인(이 브랜치 빌드, 연결 없는 쿼리 창 둘, 전환 4번씩): 150%·100% 모두 메인 Results 카드 280 그대로, 우측 표시 경계 973(100% 1614)과 양쪽 Results 280 그대로,
  별도 창 280 그대로, 도구 창 열 그대로. 전환 중 분할 창 크기 변화 추적에 크기·분할선 이벤트가 없다. 라이브러리 패널 5개 모두 테두리 없음(도구 창을 숨겼다
  다시 보인 뒤 전환해도 같음). 운영체제 테마 바뀜("시스템 설정 따르기")은 같은 `ChromiteTheme.install(true)`를 지나지만 운영체제 설정을 바꿔 보지는 않았다.

## 메뉴 간격과 구분선 (2026-11-12, 앱 변경 #98)

사용자(사내 PC, 26.0.5, 1920×1080, 100%): "상단 메뉴 스타일이 이상해졌다. 폰트때문인지 모르겠다. 여유가 없어보인다. 메뉴에서 단락 구분선도 추가한다".
뒤이은 범위 정정: "메뉴는 촘촘한 모드에서 어색한거 같다. 일반은 괜찮다". 그래서 기본 밀도(B)의 간격은 그대로 두고 촘촘한 모드(C)의 메뉴 간격만 바꿨다.
구분선은 두 밀도 모두에 해당한다.

### 측정 (0.1.4 대 26.0.5, 한국어 100%, 1280×800 창, 앱 안 시험 에이전트가 메뉴를 열고 창만 그려 픽셀로 잼)

| 항목 | 0.1.4 기본 | 0.1.4 촘촘한 | 26.0.5 기본 | 26.0.5 촘촘한 | 제안 촘촘한 |
|---|---|---|---|---|---|
| 글꼴 | Pretendard 12 (줄 15) | 같음 | Segoe UI 13 (줄 18), 한글은 맑은 고딕 | 같음 | 같음 |
| `@menuItemMargin` | 3,8,3,8 | 2,8,2,8 | 2,8,2,8 | 1,8,1,8 | **2,8,1,8** |
| 메뉴 항목 높이 | 22 | 20 | 22 | 20 | **21** |
| 한글 글자 잉크 높이 / 위·아래 빈칸 | 11 / 6·5 | 11 / 5·4 | 12 / 5·5 | 12 / **4·4** | 12 / 5·4 |
| 글자 시작 x (테두리 1 + 여백 8 + 아이콘 칸 16 + 간격 6) | 30–31 | 30–31 | 30–31 | 30–31 | 30–31 |
| 팝업 테두리 안쪽(`PopupMenu.borderInsets`) | 4,1,4,1 | 같음 | 같음 | 같음 | 같음 |
| 구분선(`PopupMenuSeparator.height` / 색) | 9 / 라이트 `#e9eaee`, 다크 `#26282c` | 같음 | 같음 | 같음 | 9 / 라이트 `#d1d3d9`, 다크 `#40434a` |
| 메뉴 막대 항목(`MenuBar.itemMargins` 3,8,3,8) | 높이 40, 좌우 8, "파일" 폭 36 | 같음 | 높이 40, 좌우 8, "파일" 폭 42 | 같음 | 26.0.5와 같음 |
| 제목 표시줄(메뉴 막대를 품음) | 41, 메뉴 막대 위·아래 0 | 같음 | 41(`Chromite.size.mainTitleBar.height` 40 + 아래 선 1) | 같음 | 같음 |

`MenuItem.iconTextGap` 6, `textAcceleratorGap` 24, `minimumWidth` 72, `selectionInsets` 0,4,0,4, `selectionArc` 8은 모든 경우 같다.
메뉴 막대와 제목 표시줄은 촘촘한 모드에서도 바뀌지 않는다(`ChromiteCompact.properties`에 그 키가 없음).

- **어디서 달라졌나:** #236(`0b1f440fd6`, 운영체제 UI 글꼴 13)이 글꼴을 Pretendard 12에서 Segoe UI 13(한글은 맑은 고딕 13)으로 바꾸면서
  글자 줄이 15에서 18로 커졌고, 같은 커밋이 항목 높이를 지키려고 여백을 1씩 줄였다(기본 3→2, 촘촘한 2→1). 행 높이는 같은데 한글 글자가 1px 커지고
  두꺼워져서, 촘촘한 모드의 글자 위·아래 빈칸이 5·4에서 4·4가 됐다. 기본 밀도는 5·5로 0.1.4(6·5)와 비슷해 사용자가 괜찮다고 했다.
  #219(대화상자 제목 표시줄 30)와 #230(macOS 한 장 창)은 메뉴 막대 높이를 바꾸지 않았다(주 창 제목 표시줄은 두 버전 모두 41).
- **구분선이 "없어 보인" 이유:** 메뉴 구분선은 0.1.4부터 있었지만 색이 `Separator.foreground`다. 라이트는 흰 메뉴 위의 `#e9eaee`(1.2:1)라 거의 보이지 않고,
  다크는 메뉴 바탕 `@menuBackground`와 같은 `#26282c`라 아예 보이지 않았다(그린 그림의 픽셀로 확인). 사용자가 구분선을 "추가"해 달라고 한 근본 원인이다.

### 바꾼 것

- **촘촘한 모드 메뉴 항목:** `ChromiteCompact.properties`의 `@menuItemMargin = 2,8,1,8` → 항목 21(기본 22보다 1 낮음). 글자 줄 위 2, 아래 1이라
  한글 잉크 위·아래 빈칸이 5·4로 0.1.4 촘촘한 모드와 같다. 위아래를 같게(20 또는 22) 하면 기본보다 낮지 않거나 지금처럼 빽빽하다.
  좌우 8, 메뉴 막대, 제목 표시줄, 팝업 안쪽은 그대로라 메뉴 막대와 제목 표시줄 단추·아래 도구 막대의 정렬도 그대로다.
- **메뉴 구분선 색:** `PopupMenuSeparator.foreground`(라이트 `#d1d3d9`, 다크 `#40434a` = 각 테마의 `Component.borderColor`, border.default)를
  두 테마 properties에 두고 `ChromitePopupMenuSeparatorUI`(새 파일, `FlatPopupMenuSeparatorUI` 상속)가 읽는다. Swing의 메뉴 구분선 UI는
  색 키가 `Separator.foreground`로 고정되어 있어 FlatLaf 키만으로는 메뉴 구분선만 바꿀 수 없다. `Separator.foreground`를 바꾸면 대화상자 구분선,
  제목 붙은 테두리, 메뉴 막대 아래 선(`MenuBar.borderColor`), 도구 창 도킹 선까지 바뀌므로 메뉴 구분선만 따로 읽게 했다.
  높이 9(위아래 4)는 그대로라 촘촘한 모드에서도 줄 하나보다 뚜렷한 끊김으로 보인다.
- **새 구분선(순서·이름은 그대로):** 보기의 결과 묶음 앞, 도구의 개체 찾기 앞과 옵션 앞(macOS는 옵션이 앱 메뉴에 있어 넣지 않음), 편집 > 고급의
  "구분 목록 바꾸기"와 "소스 코드로 복사" 사이. 코드: `MainFrame.createMenuBar`, `SqlEditCommands.createAdvancedMenu`.

### 메뉴 구조 (전 → 후, `---`가 구분선)

바뀐 메뉴만 적는다. 파일, 편집, 쿼리, 창(재설정·닫은 탭 다시 열기 --- 열린 탭, 탭이 없으면 구분선 없음), 도움말은 이미 뜻 묶음마다 구분선이 있어 그대로다.

```
보기 (전)                         보기 (후)
  개체 탐색기 … Chromite Agent      개체 탐색기 … Chromite Agent (도구 창 9개)
  결과                              ---
  결과를 편집기 옆에                결과
  결과 최대화                       결과를 편집기 옆에
  ---                               결과 최대화
  테마 >                            ---
  촘촘한 모드                       테마 >
                                    촘촘한 모드

도구 (전)                         도구 (후)
  작업 모니터                       작업 모니터
  잠금                              잠금
  서버 대시보드                     서버 대시보드
  공간 사용량                       공간 사용량
  서버 로그                         서버 로그
  유지 관리                         유지 관리
  복제                              복제
  열린 트랜잭션                     열린 트랜잭션
  개체 찾기                         ---
  스키마 비교                       개체 찾기
  ---                               스키마 비교
  드라이버 관리자                   ---
  네트워크 프로필                   드라이버 관리자
  옵션                              네트워크 프로필
                                    ---
                                    옵션          (macOS: 옵션과 그 앞 구분선 없음)

편집 > 고급 (전)                   편집 > 고급 (후)
  SQL 서식 지정                     SQL 서식 지정
  ---                               ---
  대문자로 / 소문자로 만들기         대문자로 / 소문자로 만들기
  ---                               ---
  주석 처리 / 주석 제거 / 블록 주석   주석 처리 / 주석 제거 / 블록 주석
  ---                               ---
  들여쓰기 늘리기 / 줄이기           들여쓰기 늘리기 / 줄이기
  ---                               ---
  공백 다듬기 >                     공백 다듬기 >
  구분 목록 바꾸기                  구분 목록 바꾸기
  소스 코드로 복사 >                ---
  선택 영역을 웹에서 검색           소스 코드로 복사 >
  ---                               선택 영역을 웹에서 검색
  자동 줄 바꿈                      ---
  접기 >                            자동 줄 바꿈
  ---                               접기 >
  템플릿 삽입                       ---
                                    템플릿 삽입
```

순서를 바꾸면 좋을 곳(바꾸지 않음): 도구의 "열린 트랜잭션"은 서버 보기(작업 모니터…복제) 묶음 끝에 있어 그대로 그 묶음에 두었다.
보기의 "촘촘한 모드"는 테마 하위 메뉴 안이 더 어울리지만 옮기지 않았다.

### 함께 바뀌는 곳

- `@menuItemMargin`은 모든 `JMenuItem`(메뉴 막대 메뉴, 오른쪽 클릭 메뉴, 도구 창 ⋮ 메뉴, 문서 탭 메뉴)에 쓰인다. 촘촘한 모드에서 이것들이 함께 21이 된다
  (측정: 개체 탐색기·편집기·문서 탭 메뉴 21). 콤보 상자 팝업과 자동 완성 팝업은 목록(`List.cellMargins`)이라 바뀌지 않는다.
  자동 완성·열 필터 팝업이 빌려 쓰는 `PopupMenu.border`도 바꾸지 않았다.
- 구분선 색은 모든 메뉴의 구분선에 적용된다(오른쪽 클릭 메뉴 포함). 대화상자의 `JSeparator`, 도구 막대 구분선은 그대로다.
- 150%·200%: 같은 논리 치수(항목 21·22, 팝업 안쪽 4). 쿼리 메뉴 높이는 150%에서 기본 705·촘촘한 677(논리 px)이라, 1080p 화면 150%(높이 720)에서
  기본 밀도는 작업 표시줄을 빼면 넘칠 수 있다(이번 변경 전과 같음, 이 변경은 기본 밀도의 쿼리 메뉴를 바꾸지 않음).
- macOS 화면 메뉴 막대: 메뉴가 네이티브 메뉴로 옮겨져 Swing 여백·구분선 색은 쓰이지 않는다. 구분선은 네이티브 구분선으로 나오고, 도구 메뉴는 옵션이
  없으므로 마지막이 "네트워크 프로필"이다(코드 확인, Mac에서는 확인하지 못함).

### 오른쪽 클릭 메뉴 (보고만)

- 개체 탐색기: "새 쿼리"부터 "유지 관리"까지 보이는 항목이 20개 남짓 한 덩어리다(만들기·디자인·실행·스크립트·작업). 노드 종류마다 숨는 항목이 달라
  구분선을 넣으려면 보이는 항목을 보고 구분선을 숨기는 처리가 필요해 이번에는 바꾸지 않았다.
- 결과 그리드(코드로 확인, DB에 연결한 그림은 없음): 편집 --- 행 --- 실행 취소·다시 실행·붙여넣기 --- 저장 --- 복사 --- 내보내기로 묶여 있다.
- 편집기, 문서 탭, 도구 창 ⋮(띄우기·도킹·자동 숨기기 --- 숨기기): 묶음마다 구분선이 있다.

### 확인

빌드한 제품을 scratch 작업 공간·설정·`CHROMITE_DATA`로 띄우고 앱 안 시험 에이전트(Swing 객체, OS 입력 없음)가 메뉴와 하위 메뉴를 열어 창만 그렸다.
0.1.4 배포 zip, 26.0.5 배포 zip(devel과 코드 같음), 이 브랜치 빌드. 한국어 100%(라이트·다크, 기본·촘촘한), 150%·200%(이 브랜치), 영어 100%(0.1.4 기본만; 이 브랜치의 영어 화면은 다시 찍지 않음).
보이는 구분선이 처음·끝에 오거나 두 개 이어지는 메뉴는 없었다(모든 메뉴·하위 메뉴·오른쪽 클릭 메뉴 자동 검사).
회귀 테스트는 실행하지 않았다.

## 아이콘 단추의 도구 설명 (2026-11-12, 앱 변경 #103)

사용자 요청(사내 환경, 26.0.5): "화면 전반 전반적으로 아이콘 툴팁을 설명보다 기능명으로 작성한다. 예를들어 쿼리 라이브러리를 표시하거나 숨깁니다 가 아니고
쿼리 라이브러리 라고만 표시하는 형식이다".

### 규칙

- 글자 없이 아이콘(또는 ←, ◀ 같은 기호)만 있는 단추의 도구 설명은 **기능 이름**이다. 같은 기능의 메뉴 항목·창 제목이 있으면 그 이름을 같은 메시지 키로 쓴다
  (문구를 두 번 적지 않음). 영어 메뉴 이름 끝의 "…"(대화상자를 여는 메뉴 표시)는 도구 설명에서 뺀다.
- 단축키가 있으면 이름 뒤 괄호에 적는다(`CoreMessages.common_tip_shortcut` "{0} ({1})", 한국어도 괄호 앞에 한 칸). 키 글자는 `UiKeys`가 플랫폼에 맞게 만든다.
  없는 단축키는 붙이지 않는다.
- 토글은 그 대상·모드의 이름이다("쿼리 라이브러리", "편집기와 연결"). 눌린 모양이 켜짐을 보인다.
- 이름만으로 알 수 없는 정보를 담은 도구 설명은 줄이지 않는다: 꺼진 이유, 지금 상태, 눌렀을 때 드러나지 않는 영향. 이름이 아예 없던 것은 첫 줄에 이름, 다음 줄에 이유를 둔다.
- 글자 단추, 입력 칸, 확인란, 콤보, 라벨, 표 칸, 상태 표시줄 글자, 메뉴 항목의 도구 설명은 바꾸지 않았다. 메뉴 항목은 같은 동작의 설명문을 계속 도구 설명으로 쓴다.

### 구조

| 구성 | 하는 일 |
|---|---|
| `UiIcons.createActionButton` (`ShortcutTipButton`) | 아이콘 단추의 도구 설명 = 동작 이름(끝 "…" 뺌) + 단축키. 동작의 설명(`SHORT_DESCRIPTION`)은 같은 동작을 쓰는 메뉴 항목용이라 단추에는 보이지 않는다 |
| `UiIcons.DESCRIPTION_TIP` (단추 속성) | 예외: 동작 설명이 도구 설명(꺼진 이유·상태). 설명이 없으면 이름. 작업 모니터(꺼졌을 때만 이유), 연결 변경("연결 변경"/"서버 선택"), 데이터베이스 작업의 편집(편집기가 없는 작업이면 이름 + 이유 두 줄), Query Manager의 보일 항목, SQL Editor 편집 명령(이름 + 단축키, 주석 넣기·빼기는 이름만) |
| `UiIcons.TIP_SHORTCUT` (`createActionButton(action, icon, key)`) | 동작의 가속기가 아니라 패널이 묶은 키(F5, Enter, Shift+F5, Ctrl+C, Ctrl+S)를 도구 설명에 적는다 |
| `MainFrame.createToolWindowButton` | 도구 창 토글의 도구 설명 = 창 제목(View 메뉴 이름) + 단축키 |
| 기호 단추(결과 ←/→, 레코드 보기 ◀/▶) | 동작 설명을 이름 + 단축키로(`UiIcons.withShortcut`) |

### 곳별 아이콘 단추 수 (코드로 찾음: `createActionButton` 호출, 아이콘만 있는 `JToggleButton`·`JButton`, 기호 단추, FlatLaf 단추)

| 곳 | 아이콘 단추 | 이름으로 바꿈 | 그대로(이미 이름) | 이유·상태라 둠 | 이름 + 이유로 | 보고 |
|---|---|---|---|---|---|---|
| 주 도구 막대 | 13 | 10 | 2(+ »), Undo·Redo는 한국어 괄호 앞 한 칸만 | 1(작업 모니터가 꺼졌을 때) | | |
| SQL Editor 도구 막대 | 12 | 10 | 1(») | 1(연결 변경) | | 글자 단추 3 |
| 도구 창 머리글(⋮, ×)·결과 카드 × | 3 | | 3 | | | |
| Object Explorer | 9 | 7 | 2 | | | |
| Registered Servers | 5 | 2 | 3 | | | |
| Query Library(창 8, 편집기 머리글 1) | 9 | 7 | 2 | | | |
| Chromite Agent | 8 | | 8(영어 설정 이름의 "…"만 빠짐) | | | |
| Properties | 2 | | 2 | | | |
| Scripts | 4 | 3 | 1 | | | |
| 데이터베이스 작업 | 6 | 5 | 1 | | 1(편집) | |
| Query Manager | 6 | 4 | 1 | 1(보일 항목) | | |
| 결과 영역(상태 줄, 찾기, 고정 결과 탭, 레코드 보기, 값 패널, 칸 단추, 날짜 고르기) | 15 | 10 | 5 | | | |
| 작업 모니터·관리 보기(세션, 잠금, 디스크, 로그, 유지 관리, 복제, 대시보드, Agent 표) | 13 | 9 | 4 | | | |
| 그 밖(개체 목록, ERD, 실행 계획, 디버거, 테이블 디자이너) | 12 | 5 | 7 | | | |
| 대화상자(옵션 테마 3, 숨겨진 탭 1)·알림 ×·검색 칸 지우기 × | 6 | | 4 | | | 2(도구 설명 없음) |
| 상태 표시줄 | 0 | | | | | |
| 합계 | 123 | 72 | 45 | 3 | 1 | 2 |

» 넘침 단추는 넘침 도구 막대가 있는 곳마다 하나씩 센다. 전체 전/후 표(한국어·영어, 이름의 출처)는 검토용으로 브랜치 밖에 둔다.

### 지운 메시지 키

도구 설명에만 쓰던 설명문과 도구 막대만의 이름 사본(영어·한국어 모두): `ToolbarMessages`의 `toolbar_undo_tip`, `toolbar_redo_tip`, `toolbar_activity_monitor_tip`,
`toolbar_registered_servers_tip`, `toolbar_object_explorer_tip`, `toolbar_query_library_tip`, `toolbar_properties_tip`, `toolbar_find_tip`, `toolbar_comment`(·`_tip`),
`toolbar_uncomment`(·`_tip`), `toolbar_outdent`(·`_tip`), `toolbar_indent`(·`_tip`), `toolbar_format`(·`_tip`), `toolbar_query_history`(·`_tip`); `AiMessages.ai_toolbar_tip`;
`EditorMessages`의 `editor_sql_cancel_tip`, `editor_sql_estimated_plan_tip`, `editor_sql_commit_tip`, `editor_sql_rollback_tip`, `editor_record_previous_tip`, `editor_record_next_tip`,
`editor_results_unpin_tip`; `CoreMessages`의 `explorer_connect_server_tip`, `explorer_expand_loaded_tip`; `ObjectExplorerMessages`의 `oe_link_editor_tip`, `oe_details_refresh_tip`;
`AgentMessages.agent_activity_refresh_tip`; `AdminViewMessages`의 `admin_space_refresh_tip`, `admin_logs_refresh_tip`; `ConnectionMessages`의 `locks_refresh_tip`,
`sessions_refresh_tip`, `sessions_open_query_tip`; `MaintenanceViewMessages`의 `maintview_refresh_tip`, `maintview_run_suggested_tip`, `maintview_repl_refresh_tip`;
`ErdMessages.erd_save_layout_tip`; `DebugMessages.debug_stop_tip`; `ToolsMessages`의 `designer_revert_tip`, `library_editor_save_tip`; `DatabaseTasksMessages.tasks_edit_tip`;
`GridEditMessages.gridedit_pick_date_tip`; `GridNavMessages`의 `gridnav_back_tip`, `gridnav_forward_tip`(51개).

### 함께 바뀌는 곳

- 메뉴 항목: 작업 모니터(Tools 메뉴)와 데이터베이스 작업의 편집(오른쪽 클릭)은 켜져 있을 때 설명문 도구 설명이 없다(꺼졌을 때만 이유). 다른 메뉴 항목의 도구 설명은 그대로다.
- 넘침(») 메뉴: 항목의 도구 설명이 단추를 따라 이름이 된다. SQL Editor 편집 명령의 넘침 항목 이름이 Edit &gt; Advanced 이름이 된다(예: Comment Out → Comment Selection).
- 접근성: Swing은 글자 없는 단추의 접근성 이름을 도구 설명에서 만들지 않는다(설명만 도구 설명에서 옴). 아이콘 단추의 접근성 이름은 아래 "아이콘 단추의 접근성 이름" 절이다.

### 확인

빌드한 제품(fbed5b8f1c와 이 브랜치)을 scratch 작업 공간·설정·`CHROMITE_DATA`로 한국어·영어로 띄우고 앱 안 시험 에이전트(Swing 객체, OS 입력 없음)가
메인 창의 아이콘 단추를 모두 훑어 도구 설명을 적고(주 도구 막대, SQL Editor 도구 막대, 열린 도구 창 4개의 머리글·도구 막대, 결과 카드 ×: 위 표와 같음),
주 도구 막대(쿼리 라이브러리, 찾기), SQL Editor 도구 막대(주석, 예상 계획), Object Explorer(연결), 도구 창 머리글(×), 옵션 대화상자(테마)의 도구 설명을
단추 아래에 그려 전·후를 찍었다. 문서 탭 밖의 창(작업 모니터, ERD, 디버거 등)은 코드로만 확인했다. 회귀 테스트는 실행하지 않았다.

## 아이콘 단추의 접근성 이름 (2026-12-15, 앱 변경 415, SWT 이식 P27)

글자 없이 아이콘이나 기호만 있는 단추는 Swing의 접근성 이름이 비어 있어(이름은 단추 글자에서만 오고, 도구 설명은 설명으로만 감) 화면 낭독기가 "단추"라고만 읽었다.
SWT 제품의 화면 낭독기 지원([A-platform.md](swt-parity/A-platform.md) A-U11)에 맞춰, 아이콘 단추가 도구 설명과 같은 이름을 화면 낭독기에 알린다. 화면에 보이는 것(글자, 도구 설명)은 바뀌지 않는다.

### 규칙 (새 아이콘 단추)

- 접근성 이름은 **명령의 이름**이다. 도구 설명에서 단축키를 뺀 것과 같다(끝 "…"도 뺌). 새 메시지 키를 만들지 않고 이름이 이미 있는 곳에서 가져온다.
- 동작(`Action`)이 있는 아이콘 단추는 `UiIcons.createActionButton`, 아이콘 토글은 `UiIcons.createActionToggleButton`으로 만든다. 이름을 따로 넣지 않아도 된다.
  이름은 화면 낭독기가 물을 때 동작의 이름에서 읽으므로, 나중에 동작 이름이 바뀌어도 따라간다. 단추에 직접 넣은 접근성 이름이 있으면 그것이 이긴다.
- 동작 없이 만드는 아이콘 단추와 기호 단추(←, ◀, ‹, ×)는 `getAccessibleContext().setAccessibleName(...)`으로 도구 설명의 이름과 같은 메시지 키를 넣는다.
  기호 글자만 있는 단추는 Swing이 기호를 이름으로 읽으므로("◀") 이름을 넣어야 한다.
- 토글의 켜짐은 `JToggleButton`이 접근성 상태(checked)로 알린다. 따로 하지 않는다.
- 클릭이나 포커스를 받는 그림 컴포넌트(`JComponent`를 바로 상속)는 접근성 정보가 없고 접근성 트리에도 들지 않는다. `Accessible`을 구현하고
  `getAccessibleContext`에서 역할(`AccessibleRole.CANVAS`)과 화면에 보이는 이름을 준다.

### 구조

| 구성 | 하는 일 |
|---|---|
| `UiIcons.ShortcutTipButton` (`createActionButton`) | 접근성 이름 = 단추 자신의 이름에 글자·숫자가 있으면 그것, 아니면 `UiIcons.getTipName(action)`(동작 이름, 끝 "…" 뺌). `getAccessibleContext`를 덮어써 물을 때 읽는다 |
| `UiIcons.ActionToggleButton` (`createActionToggleButton`) | 같은 규칙의 토글. `MainFrame.createToolWindowButton`(도구 창 토글 4개), `ObjectExplorerPanel.createToggleButton`(편집기와 연결)이 쓴다 |
| 직접 이름을 넣는 곳 | 결과 ←/→(`GridNavMessages` 뒤로·앞으로), 레코드 보기 ◀/▶(동작 이름 이전 행·다음 행), 날짜 고르기 ‹/›(이전 달·다음 달), 알림 ×(`CoreMessages.toolwindow_close` 닫기), Agent 답의 코드 블록 단추(복사, 쿼리 창에서 열기), Properties 토글(범주별, 사전순) |
| 그림 컴포넌트 | `PlanDiagramView`(보기 이름 "그래픽"), `ErdCanvas`("ER 다이어그램"): `Accessible` 구현, 역할 캔버스 |
| 원래 이름이 있던 곳(그대로) | SQL Editor 연결 변경, Chromite Agent 보내기·멈춤·설정 안내·모델 단추, 옵션 테마 토글, 쿼리 라이브러리 편집기 저장 |

### 하지 않은 것

| 곳 | 이유 |
|---|---|
| 문서 탭과 고정 결과 탭의 ×(FlatLaf가 탭 안에 그림) | 컴포넌트가 아니고 `JTabbedPane`의 접근성 트리는 탭 페이지만 보인다. 탭은 탭 제목으로 읽히고, 탭 메뉴의 닫기로도 닫는다 |
| 결과 표 머리글의 정렬·필터 영역 | 머리글 렌더러가 그리는 영역이다. 열 머리글이 열 이름으로 읽히고, 정렬·필터는 메뉴와 키로 할 수 있다 |
| Chromite Agent 대화 기록 목록의 × | 목록 렌더러가 그리는 영역이다. Delete 키로 지울 수 있다 |
| 결과 영역 오른쪽 끝 닫기 단추 | `createActionButton`이라 이름은 있지만 FlatLaf 탭 뒤 컴포넌트라 접근성 트리에 없다(라이브러리 구조) |
| 실행 계획·ERD 확대·축소 단추 이름의 "(Ctrl+휠)" | 동작 이름 자체에 마우스 조작이 들어 있다(도구 설명과 같음). 빼려면 이름만 담은 메시지 키를 하나 더 두어야 해서 그대로 두었다 |
| 공간 보기 지도(`ResultSetSpatialView.MapCanvas`), 결과·대시보드 차트, 텍스트 비교의 개요 띠 | 포커스를 받지 않는 그림이라 화면 낭독기가 머무르지 않는다. 클릭으로 하는 일(행 고르기, 이동)은 표와 키로도 된다 |
| FlatLaf 부품(검색 칸 지우기 ×, 콤보·스피너·스크롤 막대 화살표, 창 제목 줄 단추) | 라이브러리 부품이고 접근성 트리에 들지 않는다. 콤보·스피너는 자신의 역할로 읽힌다 |

### 확인

빌드한 제품(바꾸기 전 `command`와 이 브랜치)을 scratch 작업 공간·설정·`CHROMITE_DATA`로 영어·한국어로 띄우고, 앱 안 시험 에이전트(Swing 객체, OS 입력 없음)가
보이는 창의 컴포넌트 트리와 접근성 트리를 훑어, 글자 없는 단추류마다 클래스, 아이콘, 접근성 이름·설명·역할·상태, 도구 설명을 적었다.
쿼리 창과 결과(도구 창 Object Explorer·Outline·Query Manager, 결과 탭, 값 패널), 레코드 보기, 실행 계획 탭, 테이블 디자이너 탭, 옵션 대화상자,
연결 대화상자, 데이터 전송 마법사 앞 세 쪽에서, 이름 없는 단추가 바꾸기 전 55~58개(쿼리 창), 0개(대화상자)에서 두 언어 모두 0개가 되었다.
메인 창을 두 언어로 찍어 보이는 것이 바뀌지 않았음을 보았다. 화면 낭독기(NVDA 등)로 실제 낭독은 확인하지 않았다. 회귀 테스트는 실행하지 않았다.

## 새 쿼리는 활성 탭의 연결과 DB로 (2026-11-22, 앱 변경 #172)

사용자 요청: "새 쿼리"를 누르면 지금 열린 탭의 연결과 같은 데이터베이스로 새 쿼리 창이 열린다.

### 동작

File > New Query, 주 도구 막대의 New Query, Ctrl+N은 한 동작(`newQueryAction` → `MainFrame.newQuery`)이다.

| 활성 문서 탭 | 새 창의 연결 | 새 창의 DB/스키마 |
|---|---|---|
| 연결이 있는 쿼리 창 | 그 창의 연결 | 그 창의 DB 선택이 보이는 값(`SqlEditorPanel.getDefaultObjectNames`): 선택 상자로 고른 것, 그 창에서 실행한 `USE`, `SET search_path`, `ALTER SESSION SET CURRENT_SCHEMA`를 서버에서 다시 읽은 것(swing-sql-editor-session-ui.md "현재 DB 따라가기"), 다시 시작 뒤 아직 연결하지 않은 창은 복원할 이름 |
| DDL 탭, 테이블 디자이너, ERD, 개체 세부 정보, 작업 모니터 | 그 탭의 연결(탭이 이미 가진 접근자) | 연결의 기본값(Object Explorer에서 연 창과 같음) |
| 탭 없음, 서버 없는 쿼리 창, 연결을 모르는 탭(비교, 찾기, Agent 작업 등) | Object Explorer에서 선택한 연결(전과 같음) | 연결의 기본값 |
| 위 어느 것도 없음 | 창을 열지 않고 "먼저 연결을 선택하십시오"(전과 같음) | |

자기 연결을 정하는 명령은 그대로다: Object Explorer의 노드 메뉴 New Query와 두 번 클릭, Query Library, Scripts, 기록, Query Manager, Chromite Agent,
"Script as … New Query Editor Window". 도구 설명(`main_new_query_tip`, 영어·한국어)은 "활성 탭의 연결과 DB로, 없으면 개체 탐색기에서 선택한 연결로"다.

### 설계

- **DB/스키마를 넘기는 길은 복원과 같다.** 새 창에 이름(`DefaultObjectNames`)을 정해 두면(`SqlEditorPanel.setRestoredDefaults`) 새 창의 세션이 열릴 때
  (`openWindowContext`, 연결된 연결이면 곧 기본 DB 읽기에서, 아니면 첫 실행에서) `DBExecUtils.setExecutionContextDefaults`로 그 세션에만 정한다.
  다시 시작 뒤 복원(swing-query-window-recovery.md)이 이미 쓰는 길이라 DB마다 다른 코드가 없다: SQL Server·MariaDB/MySQL `USE`, PostgreSQL 다른 데이터베이스
  (창의 격리 세션이 그 DB로 다시 연결, `PostgreExecutionContext.setDefaultCatalog`)와 `search_path`, Oracle `CURRENT_SCHEMA`. 실행 문맥은 이미 그 값이면
  아무것도 보내지 않는다(SQL Server·MySQL·Oracle·PostgreSQL의 `setDefault*` 앞 비교).
- **활성 창은 읽기만 한다.** 활성 창의 세션에는 아무것도 실행하지 않고 트랜잭션도 건드리지 않는다. 이름은 활성 창이 이미 기억한 값(EDT, 서버 왕복 없음)이다.
- **세션을 함께 쓰는 창(연결 설정의 단일 연결, "Never")은 바꾸지 않는다.** 새 창도 주 세션을 쓰므로 바꿀 것이 없고, 복원 길의 기존 판단
  (`context != windowContext.getOwn(...)`)이 그 이름을 적용하지 않는다. 묻지도, 커밋·롤백하지도 않는다.
- **창이 모르는 값은 넘기지 못한다.** 저장 프로시저 안의 `USE`(끝나면 세션에 남지 않음), 목록에 없어 이름 글로만 보이는 현재 DB(Object Explorer 필터, DB
  하나만 보이는 연결: 이름으로 객체를 찾지 못해 새 창은 연결 기본값), PostgreSQL에서 그 DB에 없는 스키마로 `SET search_path`(창이 search_path의 첫 목록 스키마를
  보이므로 그 값), 연결이 끊긴 창(선택이 비어 있음). Altibase 계열은 스키마가 로그인 사용자로 고정이라 연결 기본값과 같다.
- 다른 문서 탭은 이미 있는 접근자만 쓴다(`DdlViewerPanel.getDataSourceContainer`, `ObjectDetailsPanel.getNode`, `ActivityMonitorPanel.getContainer`,
  `TableDesignerPanel.getSession().getTable()`, `ErdDiagramPanel.getRoot()`). 새 접근자는 더하지 않았다.

### 바뀐 파일

| 파일 | 내용 |
|---|---|
| `MainFrame` | `newQuery`: 활성 쿼리 창의 연결과 DB/스키마, 아니면 `getDocumentConnection`(새), 아니면 Object Explorer |
| `SqlEditorPanel` | 주석만: `setRestoredDefaults`·`openWindowContext`·클래스 설명이 New Query도 그 길을 씀 |
| `CoreMessages.properties`, `CoreMessages_ko.properties` | `main_new_query_tip` |

### 확인 (이 브랜치 빌드, GCP 테스트 VM, 앱 안 시험 에이전트, OS 입력 없음)

창의 선택·상태 줄, 새 창 세션에서 직접 읽은 현재 DB/스키마, 원래 창 세션의 같은 값.

| 경우 | 전 | 후 |
|---|---|---|
| SQL Server 창 `USE chr_nqt_db`, Object Explorer에 PG 선택, 메뉴 | PG 창 | MS `chr_nqt_db`(`db_name()`), 원래 창 그대로(같은 SPID, `chr_nqt_db`) |
| 그 새 창 선택 상자로 `chr_nqt_db2`, 도구 막대, Ctrl+N | MS `master` | MS `chr_nqt_db2` 두 번 |
| PostgreSQL 데이터베이스 `chr_nqt_db` 창 `SET search_path TO chr_nqt_s`, 주 세션은 `postgres` | `postgres`/`public` | `chr_nqt_db`/`chr_nqt_s`(`current_database()`, `current_schema()`) |
| Oracle 1522·1521 `ALTER SESSION SET CURRENT_SCHEMA = CHR_NQT_U` | `SYSTEM` | `CHR_NQT_U`(`SYS_CONTEXT`) |
| MariaDB `USE chr_nqt_db`(기본 DB 없는 연결) | `< N/A >` | `chr_nqt_db`(`DATABASE()`) |
| Altibase 7.3 | | `SYS`(바꿀 수 없음, 선택 꺼짐) |
| 개체 세부 정보 탭(MA), PG 선택 | | MA |
| 탭 없음, PG 선택 | PG | PG |
| 단일 세션(MS "Never"), 수동 커밋 `INSERT` 뒤 메뉴·Ctrl+N | | 질문 없음, QM 기록 0, 서버 `sys.dm_tran_session_transactions`의 같은 트랜잭션 ID, `@@TRANCOUNT` 1 그대로 |
| 연결 Refresh 뒤, DDL(`CREATE TABLE`) 뒤, 다시 연결 뒤 `USE` | | 각각 창의 DB로 엶 |

새 창이 보내는 문장(Query Manager): Object Explorer에서 연 창과 같고, DB/스키마가 연결 기본값과 다를 때 하나가 더해진다(SQL Server `use chr_nqt_db`,
Oracle `ALTER SESSION SET CURRENT_SCHEMA=CHR_NQT_U`, MariaDB `use chr_nqt_db`). PostgreSQL 다른 데이터베이스는 창의 세션을 그 DB로 다시 연결한다(연결 1번 더).
원래 창의 세션에는 아무 문장도 가지 않았다. 다시 시작 뒤 복원은 저장하는 값(`getDefaultObjectNames`)이 새 창에서 이름을 돌려주는 것까지 보았고 다시 시작해 보지는 않았다.
회귀 테스트는 실행하지 않았다(영향받을 수 있는 기능: New Query·Ctrl+N, 다시 시작 뒤 복원의 기본 DB 적용, Link with Editor).

## EDT에서 모델을 기다리는 곳 (2026-12-15, 앱 변경 406, SWT 이식 P18)

SWT는 UI 스레드에서 모델을 기다리는 동안 `DesktopUI.readAndDispatchEvents`로 이벤트를 돌리고, 지연 속성은 `createLoadingService`의 로딩 표시로 읽었다.
Swing의 두 메서드는 `false`와 Job 스레드에서의 완료 통지다(`SwingPlatformUI`). 이것이 화면을 멈추게 하는지는 EDT에서 부르는 곳이 있느냐에 달려 있어 먼저 찾았다.
결론: **EDT에서 부르는 곳이 없어 두 메서드를 바꾸지 않았다.**

### 찾은 것 (코드)

찾은 낱말: `readAndDispatchEvents(`, `RuntimeUtils.runTask(`, `executeJobsForEach(`, `acquireTaskLock(`, `acquireExclusiveLock(`, `createLoadingService(`,
그리고 `ui.swing`의 `Job.join`, `invokeAndWait`.

| 기다리는 곳 | 부르는 곳 | Swing에서 도는 스레드 |
|---|---|---|
| `RuntimeUtils.runTask`(`readAndDispatchEvents`가 `false`면 50ms씩 잠) | `JDBCDataSource`:300(연결 시간 제한), :532(연결 닫기) | 연결·끊기 Job(`ConnectionCommands`, `QueryWindowContext`의 닫기 Job, `AdminConnection`의 닫기 Job) |
| | `JDBCExecutionContext`:629(자동 커밋 상태를 모를 때) | 쿼리 창이 Job에서 읽음(`SqlEditorPanel`의 자동 커밋 읽기) |
| | `JDBCUtils`:490(연결 확인), `DBUtils`:2437(지연 인스턴스의 기본 문맥), `TransactionRecoveryGuard`:273 | 모델 Job 안 |
| | `BaseProjectImpl`:247(연결 목록 처음 읽기) | 시작 때 주 스레드(EDT 밖, `ChromiteSwingApplication`이 창을 열기 전에 셈) |
| | `DataSourceRegistry`:165(끝날 때 끊기) | 종료 때 주 스레드 |
| | `SQLCompletionHelper`:60, :73(진행 모니터가 없을 때 도움말) | Swing 자동완성은 이 경로를 쓰지 않음(`SqlCompletionPopup`은 제안의 설명 칸만 읽음) |
| | `AIChatSession`:171, :739 | Swing은 이 클래스를 만들지 않음 |
| `RuntimeUtils.executeJobsForEach` | 부르는 곳 없음 | - |
| `SimpleExclusiveLock.acquireTaskLock` | `InvalidateJob`:166, `acquireExclusiveLock`(연결·문맥 열기, 무효화) | 연결·무효화 Job |
| `createLoadingService` | `PropertySourceAbstract`:192(진행 모니터 없이 지연 속성을 읽고 `loadLazyProps`가 켜졌을 때만) | Swing 속성 표는 `loadLazyProps`를 끄거나(`PropertiesPanel`, `SessionManagerPanel`, `ExecutionPlanView`) 모니터를 넘겨 Job에서 읽음(`ObjectPropertyEdits`, `TableDesignSession`) |

Swing에서 EDT가 기다리는 곳은 진행 대화상자(`ProgressDialog`의 모달 루프)뿐이고 그 안의 일은 Job에서 돈다.

### 확인 (앱 안, EDT 표본)

앱 안 테스트 에이전트가 5ms마다 EDT의 스택을 보고 위 메서드가 있으면 세고, 50ms마다 이벤트 큐 지연을 쟀다. PostgreSQL 17(테스트 DB)과 SQLite로:
Object Explorer의 연결(EDT의 `ConnectionCommands.connect`), 테이블의 Object Details와 Columns 펼치기, 쿼리 실행, 끊기, 다시 연결, 다른 연결의 쿼리.

| 흐름 | 위 메서드가 EDT에 보인 표본 | 이벤트 큐 최대 지연 |
|---|---|---|
| 위 흐름 전체 | 0 | 23ms |
| 대조: EDT에서 일부러 `RuntimeUtils.runTask`(1.5초) | 504 (`RuntimeUtils.runTask`) | 1471ms, 스택 `RuntimeUtils.pause` ← `runTask` |

대조가 보이듯 EDT에서 부르면 화면이 그동안 멈춘다. 그런 호출이 생기면 `readAndDispatchEvents`를 채우지 말고 그 일을 Job으로 옮긴다(Swing은 다른 스레드에서
이벤트를 돌릴 수 없고, EDT에서 `SecondaryLoop`로 돌리면 그 사이 다른 이벤트가 같은 상태를 바꿀 수 있다).

## Object Explorer 잎 노드의 새로 고침 (2026-12-19, 결함 513)

Object Explorer의 Refresh(메뉴, 도구 막대, 트리의 F5)는 고른 노드의 객체를 서버에서 다시 읽는다. 노드 종류와 드라이버를 가리지 않는다.

| 고른 노드 | Refresh |
|---|---|
| 자식을 읽은 노드(펼친 적 있음) | `DBNNode.refreshNode` 뒤 자식을 다시 읽음(`loadChildren`, 아래 "Object Explorer 새로 고침과 펼친 상태") |
| 자식을 읽지 않은 노드(잎: 시퀀스·인덱스·함수·제약 조건·트리거·형식 등, 펼친 적 없는 노드) | 작업(Job)에서 `DBNNode.refreshNode`만 부름(`refreshNodeObject`). 자식은 읽지 않아 접힌 채다 |
| 연결되지 않은 연결 노드 | 다시 그리기만(읽으면 연결이 열림) |

- **근본 원인:** `ObjectExplorerPanel.refreshSelection`이 새로 고칠지를 트리의 자식 읽기 상태(`LoadState.NOT_LOADED`)로 정했다. 그 상태는 "자식을 아직 안 읽음"일 뿐인데
  "연결이 안 됨"의 뜻으로 써서, 잎과 펼친 적 없는 노드는 연결된 서버의 객체여도 다시 그리기만 했다. 그래서 다른 세션에서 바꾼 속성·DDL이 옛 값으로 남았다.
  이제 "다시 읽을 수 있는가"는 노드의 연결 상태(`getDataSourceContainer().isConnected()`)로 정하고, 자식 읽기 상태는 "자식도 다시 읽는가"에만 쓴다.
- **모델의 새로 고침을 그대로 씀:** Object Details의 Refresh, 펼친 노드의 Refresh와 같은 `DBNNode.refreshNode`다. 스스로 다시 읽을 수 없는 객체는 모델이
  위 노드로 넘긴다(PostgreSQL 인덱스·제약 조건 → 테이블, SQL Server 시퀀스 → 스키마). 그때는 그 위 노드의 하위 트리를 모델이 가진 것으로 다시 보이며
  펼침과 선택을 지킨다(`reloadLoadedSubtree`). 넘김은 모델이 정한다. 확인한 두 DB의 스키마 아래 객체는 많아야 스키마까지 넘어가고(두 DB의 스키마는
  스스로 다시 읽음), 연결 전체를 새로 고치는 것은 연결 노드를 고른 때뿐이다.
- 모델이 노드를 버렸으면(객체가 없어짐) 트리에서 뺀다. 모델이 아무것도 새로 고치지 않았는데 노드가 남아 있으면(이미 새로 고치는 중이라 잠김) 그대로 둔다.
- 여러 개를 고르면 전처럼 첫 번째 고른 노드에 적용된다([swing-explorer-object-actions.md](swing-explorer-object-actions.md) "여러 개 선택").
- 바뀐 파일: `ObjectExplorerPanel`(`refreshSelection`, 새 `refreshNodeObject`·`showNodeRefreshed`). 모델은 바꾸지 않았다.

### 확인 (2026-12-19)

시험 VM의 PostgreSQL 17과 SQL Server 2022, 시험 DB `chr_513`, 앱 안 시험 에이전트(OS 입력 없음). 노드를 고르고 Properties와 Object Details의 DDL을 읽은 뒤,
앱 밖의 둘째 세션(컨테이너 안 `psql`·`sqlcmd`)에서 객체를 바꾸고 그 노드 하나에서 Refresh(탐색기의 Refresh 동작)를 누른 뒤 다시 읽었다.
"전"은 `origin/command` e32a89b411 빌드, "후"는 이 변경의 빌드다. 둘째 세션 값은 Refresh 뒤 카탈로그에서 다시 읽은 서버 값이다.

| DB | 노드(트리 상태) | 둘째 세션 | 전 | 후 |
|---|---|---|---|---|
| PostgreSQL | 시퀀스(잎) | `ALTER SEQUENCE … INCREMENT BY 5`, `COMMENT ON SEQUENCE` | Increment By 1, 주석 before, DDL `INCREMENT BY 1` | 5, after, `INCREMENT BY 5` |
| | 인덱스(펼친 적 없음) | `COMMENT ON INDEX` | 주석 빈 값 | after |
| | 테이블(펼친 적 없음) | `ADD COLUMN c2`, `COMMENT ON TABLE` | 주석 before, DDL에 c2 없음 | after, DDL에 `c2 int4 NULL` |
| | 함수(펼친 적 없음) | 본문 바꿈 | DDL 새 본문(이 DB는 DDL을 늘 서버에서 읽음) | 같음 |
| SQL Server | 시퀀스(잎) | `ALTER SEQUENCE … INCREMENT BY 5` | Increment 1 | 5 |
| | 함수(펼친 적 없음) | `ALTER FUNCTION` | DDL `RETURN @a + 1` | `RETURN @a + 2` |
| | 테이블(펼친 적 없음) | `ADD c2`, `MS_Description` | 설명 빈 값, DDL에 c2 없음 | after, DDL에 `c2 int NULL` |
| 두 DB | 시퀀스·함수 둘을 고르고 Refresh | 시퀀스 7, 함수 본문 바꿈 | 시퀀스 1 | 시퀀스 7(첫 번째 고른 노드), 두 행 선택 그대로 |

- 넘긴 새로 고침(PostgreSQL 인덱스 → 테이블, SQL Server 시퀀스 → 스키마) 뒤에도 펼친 폴더(테이블의 Indexes, 스키마의 Functions·Sequences)와 고른 행이 그대로였다.
- 잎·펼친 적 없는 노드는 Refresh 뒤에도 접힌 채였고 오류 창은 없었다.
- SQL Server에서 지운 시퀀스의 Refresh: 행이 트리에서 빠졌다. 다른 곳에서 끊은 연결의 Refresh: 연결하지 않았다(연결 상태 false 그대로).
- 펼친 테이블의 Refresh: 전과 같이 테이블과 자식을 다시 읽고 테이블은 펼친 채였다.
- PostgreSQL에서 둘째 세션이 지운 잎 시퀀스, 펼친 적 없는 테이블, 펼친 테이블(결함 512의 모델 변경 뒤, 모델이 노드를 버리고 제거 사건을 냄): 그 노드에서
  Refresh하면 행이 한 번만 빠졌다. 같은 폴더의 다른 행과 폴더가 읽은 자식 목록이 일치했고, 지운 테이블의 인덱스 행은 스키마의 Indexes 폴더에서도 빠졌다.
  선택은 비고 오류 창·로그 오류는 없었다. 모델의 제거 사건(`databaseNodeRemoved`)과 이 새로 고침의 `removeNode` 중 늦게 온 쪽은 이미 빠진 노드를 다시
  빼지 않는다(부모가 없는 노드, 또는 부모의 읽은 자식 목록에서 다시 만든 행).

남은 것(모델 쪽, 이 변경 밖): SQL Server 인덱스의 설명(`MS_Description`)은 모델이 서버에서 읽지 않아 새로 고쳐도 빈 값이다.

## Object Explorer 새로 고침과 펼친 상태 (2026-12-20, 결함 621)

자식을 읽은 노드(폴더, 스키마, 데이터베이스, 연결, 펼친 테이블)의 Refresh(메뉴, 도구 막대, 트리의 F5)는 펼친 하위 노드, 선택, 스크롤 위치를 지킨다.

| 상황 | Refresh 뒤 |
|---|---|
| 펼친 폴더(Tables)의 F5·메뉴 Refresh | 폴더와 그 아래 펼친 노드(테이블, Columns)가 펼친 채, 폴더가 선택된 채, 스크롤 위치 그대로. 다른 곳에서 만든 테이블은 나타나고 지운 테이블은 빠진다 |
| 스키마·연결·펼친 테이블의 F5 | 그 아래 펼친 노드가 모두 펼친 채 |
| 고른 개체가 없어짐(다른 곳에서 삭제·이름 바꿈, 그 노드에서 F5) | 행이 빠지고 트리에 남은 가장 가까운 부모(폴더)를 고른다. 바뀐 이름은 폴더를 새로 고치면 나타난다 |
| 폴더의 마지막 개체가 다른 곳에서 지워짐, 폴더의 F5 | 폴더가 빈 채(펼침 표시 없음) 선택된 채 |
| 고른 것 없이 F5(연결 목록을 다시 보임) | 연결 노드들의 펼친 상태 그대로 |

- **근본 원인:** `ObjectExplorerPanel.loadChildren`이 새로 고칠 때마다 보이던 자식을 "Loading…" 하나로 바꾸고, 읽은 뒤 `showChildren`이 자식마다
  새 트리 노드를 만들었다(`setTreeChildren(…, false)`). 새 트리 노드는 펼쳐지지 않은 상태라 그 아래 펼친 노드가 모두 접히고, 빠진 노드에 있던 선택은 Swing
  트리가 지웠다. 폴더(`DBNDatabaseFolder`)는 스스로 다시 읽을 수 없어 모델이 새로 고침을 부모(스키마·테이블)로 넘기므로(`DBNNode.refreshNode`), 폴더의 F5는
  부모의 자식(폴더들)을 새로 만들어 고른 폴더 자체가 접히고 선택이 비었다. 같은 코드라 드라이버(전용 PostgreSQL, 전용 SQL Server, 범용)와 노드 종류를 가리지 않았다.
  모델은 다시 읽을 때 아직 있는 개체의 탐색기 노드를 그대로 쓰므로(`DBNDatabaseNode.reloadChildren`), 트리도 그 노드의 트리 노드를 그대로 쓸 수 있었다.
- **고침:** 이미 자식을 보인 노드는 읽는 동안 자식을 그대로 둔다. 읽은 결과는 모델의 다른 곳 새로 고침(`REFRESH` 사건)·빠른 거르기·"더 읽기"가 이미 쓰던
  `replaceChildrenPreserving`으로 합친다: 아직 있는 탐색기 노드의 트리 노드와 그 아래를 그대로 쓰고, 펼친 경로와 선택을 되돌린다. 모델은 새로 고침 때 읽어 둔
  하위 노드도 함께 다시 읽으므로, 펼친 하위 노드는 `reloadLoadedSubtree`로 모델이 가진 자식을 메모리에서 다시 보인다(DB를 다시 읽지 않음). 처음 읽는 노드는 전처럼
  "Loading…"을 보이고 새 트리 노드를 만든다. 다시 읽는 동안 보이는 것은 이전 자식이고, 결과가 오면 바뀐다.
- **사라진 선택:** 합친 뒤 고른 노드가 하나도 남지 않았고 그 까닭이 개체가 없어진 것(부모가 새로 읽은 자식에 없음)이면 트리에 남은 가장 가까운 조상을 고른다
  (`getGoneSelectionParent`). 빠른 거르기나 쪽 나눔이 숨긴 노드, "Loading…"·"더 읽기" 행, 이 창에서 뺀 서버(조상이 보이지 않는 뿌리)는 전처럼 선택을 비운다.
  모델의 제거 사건이나 새로 고침이 노드를 트리에서 바로 뺄 때도(`removeFromTree`) 선택이 그 안에 있었고 다른 선택이 없으면 부모를 고른다.
  탐색기의 Delete로 지운 개체도 같은 제거 사건을 거치므로, 지운 뒤 부모 폴더가 선택된다.
- 다시 읽는 동안 폴더의 노드는 `LOADING` 상태라, 그 사이 온 모델의 추가·제거 사건은 읽기가 끝난 뒤의 합치기가 반영한다(제거는 행을 바로 뺀다).
- 처음 읽기를 새로 고침이 대신한 노드(읽는 중에 F5, 펼친 적 없는 폴더의 Filter)는 조상 쪽 합치기 뒤에도 펼쳐져 있으면 그때 자식을 읽는다.
- 바뀐 파일: `ObjectExplorerPanel`(`loadChildren`, `showChildren`, `removeNode`, `databaseNodeRemoved`, `replaceChildrenPreserving`, 새 `removeFromTree`·`getGoneSelectionParent`).
  모델은 바꾸지 않았다(새로 고침의 사건과 노드 재사용은 맞게 동작한다).

### 확인 (2026-12-20)

시험 VM의 PostgreSQL 17(전용 드라이버)과 SQL Server 2022(전용 드라이버), 시험 DB `chr_621`(테이블 42개, 빈 폴더용 스키마 `s2`). 앱 안 시험 에이전트가
트리와 메뉴에 입력 사건(마우스 누름·뗌·클릭, 오른쪽 클릭과 메뉴 항목 클릭, F5·화살표 키, 휠)을 주어 창의 키 바인딩·마우스 처리·오른쪽 클릭 메뉴를 그대로 거쳤다
(OS 입력 없음). 바깥 변경은 앱 밖의 둘째 세션(컨테이너 안 `psql`·`sqlcmd`)에서 했다. "전"은 `origin/command` 8913ad7cc1 빌드, "후"는 이 변경의 빌드다.
DB를 적지 않은 줄은 두 DB에서 같았다.

| 경우 | 전 | 후 |
|---|---|---|
| t05와 그 Columns를 펼치고 열을 고른 뒤 Tables를 클릭하고 F5 | Tables가 접히고 선택 없음(행 79→25, PostgreSQL) | 모두 펼친 채, Tables 선택, 행 수·스크롤 위치 같음 |
| 같은 상태에서 Tables의 오른쪽 클릭 메뉴 Refresh | 같은 결함 | 같음(지킴) |
| 스키마의 F5 | 스키마 아래 폴더가 모두 접힘 | 펼친 채 |
| 연결의 F5 | 연결 아래가 모두 접힘(행 79→5) | 펼친 채 |
| 펼친 테이블 t05의 F5 | Columns가 접힘 | 펼친 채 |
| 열의 F5(모델이 테이블로 넘김) | 돌리지 않음 | 선택·펼침 그대로 |
| 펼친 t_ren을 다른 곳에서 이름 바꾸고 그 노드에서 F5 | 행이 빠지고 선택 없음 | 행이 빠지고 Tables 선택 |
| 펼친 적 없는 t_del을 다른 곳에서 지우고 F5 | 행이 빠지고 선택 없음 | 행이 빠지고 Tables 선택 |
| 다른 곳에서 t_new 만들고 t40 지운 뒤 Tables의 F5 | Tables가 접히고 선택 없음 | t_new·t_ren2가 나타나고 t40이 빠짐, t05·Columns 펼친 채, Tables 선택 |
| s2의 유일한 테이블을 다른 곳에서 지우고 s2 Tables의 F5 | Tables가 접히고 선택 없음 | Tables가 빈 채 선택됨 |
| 고른 것 없이 F5(연결 목록, PostgreSQL 연결만 펼침) | 돌리지 않음 | 연결·Databases 펼친 채 |
| 탐색기 Delete(확인, 스크립트 미리 보기의 Execute)로 테이블을 지움, PostgreSQL | 돌리지 않음 | 행이 빠지고 Tables 선택, 둘째 세션의 카탈로그에 테이블 없음 |
| 빠른 거르기로 고른 테이블이 숨음, PostgreSQL | 돌리지 않음 | 선택 없음(숨은 개체는 그대로라 부모로 옮기지 않음), 거르기를 지우면 행이 돌아옴 |

앱 로그에 오류·경고가 없었다. 회귀 테스트는 실행하지 않았다.

## 화면 글을 자르는 곳의 두 반쪽 문자 (2026-12-21, 결함 656)

화면(ui.swing)에서 사용자·DB 글을 글자 수로 자르는 곳은 모두 model 번들의 `GeneralUtils.characterEnd`로 자르는 곳을 정한다.
`GeneralUtils.truncateText`는 `CommonUtils.truncateString`(deps)처럼 자르되 이 규칙을 따른다. 자르는 곳의 앞 글자와 뒤 글자가 두 반쪽 문자
(UTF-16 서로게이트 쌍, 예: 이모지, 확장 한자)면 한 자 앞에서 자른다. 그래서 한 자 덜 남는다(`…`를 붙이는 곳은 그대로 붙인다). AI 번들의
`AITextUtils.characterEnd`([ai-agent.md](ai-agent.md) "두 반쪽 문자를 가르지 않는 자르기")도 이 함수를 불러, 규칙은 한 곳에만 있다.

- **원인:** 이 자리들은 `substring(0, n)`이나 `CommonUtils.truncateString`으로 n자째에서 잘랐다. n자째가 쌍의 앞 반쪽이면 뒤 반쪽 없이 남았다.
  반쪽은 유니코드가 아니라 화면에서 깨진 글자로 보이고, UTF-8로 쓰면 `?`로 바뀌거나 쓰기가 실패한다. `CommonUtils`는 deps에 있어 고치지 않고
  ui.swing의 호출을 `GeneralUtils.truncateText`로 바꿨다.
- **저장되는 값:**
  - 새 연결의 기본 이름(50자, `ConnectionDialog.generateName`): 이름을 비워 둔 새 연결, 데이터베이스 파일 열기(File ▸ Open, 끌어 놓기).
  - Query Library의 쿼리·폴더 파일 이름(120자, `QueryLibraryFile.toFileName`): 새 쿼리·폴더, 이름 바꾸기, 보관 파일 가져오기, 내보낼 파일 이름.
- **보이기만 하는 값:** 관리 표 칸의 도구 설명(`AdminGridTable`), 내보내기 마법사의 원본 이름 200자와 요약 300자(`DataExportWizard`), 계획 나무의
  쿼리 첫 줄 200자(`ExecutionPlanView`), 계획 그림 노드의 첫 줄 300자(`PlanDiagramBuilder`)와 도구 설명 600자·너비 맞춤(`PlanDiagramView`),
  계획 원문의 결과 집합 칸(`PlanRawView`), 쿼리 기록의 도구 설명 500자(`QueryHistoryDialog`), Query Manager의 문장 열과 도구 설명
  (`QueryManagerPanel`), 결과 탭의 도구 설명(`QueryResultsView`), 차트 글의 너비 맞춤(`ResultSetChart.fit`), 열 필터의 값 읽기 오류 80자
  (`ResultSetColumnFilterPopup`), 저장한 필터의 메뉴 글(`ResultSetSavedFilters.shorten`), 필터 메뉴의 값 60자와 읽기 오류 상태 200자
  (`ResultSetViewerPanel`), 가상 열 미리 보기 200자(`ResultSetVirtualColumns`), 스키마 비교의 값 글(`SchemaComparePanel`), Outline의 미리 보기와
  요약(`SqlOutlineBuilder`, `SqlOutlinePanel`), 트랜잭션 기록의 SQL 열(`TransactionLogDialog`), 되돌리기 스크립트를 만들지 못한 이유 600자(`SqlConfirmDialog`), 작업 실행 기록의 뒤쪽(`DatabaseTasksPanel`:
  앞을 잘라 뒤를 남기므로 쌍을 가를 때는 한 자 더 남는다).
- **LOB 글:** 값 패널이 읽는 앞 1,000,000자(`ResultSetCellContent.readText`)와 칸의 앞부분(`readPreview`)은 자른 곳 뒤 한 자를 더 읽어 같은
  규칙으로 정한다(앞 글자만으로는 쌍이 갈렸는지 알 수 없다). 값 패널의 글자 수 표시는 읽은 수 그대로다.
- **그대로 둔 곳:** 구분 문자(줄바꿈, `.`, `:`, ` - ` 같은 ASCII)를 찾아 자르는 곳, 접미사(`.sql`, `*`)를 떼는 곳, 문장·토큰의 위치로 자르는 곳,
  단어와 코드 포인트 단위로 줄을 나누는 `WrappingNote`, ISO 시각의 앞 19자(`AiOptionsPage`)는 쌍을 가를 수 없다.
- **다른 번들:** ui.swing 밖의 같은 자르기(서버에 알리는 앱 이름, 임시 파일 연결의 이름, TXT 칸과 LOB 글, XLSX 시트 이름, 작업·진행 글, 세션·찾기·추적의
  표시 값)도 이 규칙으로 자른다([model-fixes.md](model-fixes.md) "다른 번들의 글 자르기와 두 반쪽 문자", 결함 658).
- **XLSX 칸:** XLSX 내보내기(`DataExporterXLSX`)는 32,767자를 넘는 칸을 같은 규칙으로 자르고, 자른 칸 수와 첫 칸을 경고 알림으로 알린다
  ([swing-data-transfer.md](swing-data-transfer.md) "엑셀 칸 한도", 결함 659).

### 확인 (2026-12-21)

이 변경의 빌드, 빈 작업 공간, 앱 안 시험 에이전트(OS 입력 없음). "옛 규칙"은 같은 앱에서 이 변경 전의 자르기(`CommonUtils.truncateString`,
`substring(0, 120)`)로 만든 값이다. 연결 이름은 앱의 저장(`persistConfiguration`)으로, Query Library 파일은 그 이름으로 직접 썼다.

| 경우 | 옛 규칙 | 이 변경 |
|---|---|---|
| 데이터베이스 파일 열기(`addFileConnection`), 파일 이름 `a`×49 + 이모지 + `tail.db` | 이름 50자, 끝이 반쪽. 화면에 깨진 글자, 저장 파일과 다시 시작한 뒤 이름 끝이 `?` | 이름 49자(`a`×49), 저장 파일과 다시 시작한 뒤 같음 |
| 이모지가 자르는 곳 앞에 있는 파일 이름(대조) | - | 이름 그대로(이모지 포함) |
| Query Library 새 쿼리(`createQuery`), 이름 `q`×119 + 이모지 + `tail` | 파일 이름 120자 + `.sql`, 끝 앞이 반쪽(엄격한 UTF-8로 쓸 수 없음) | 파일 이름 `q`×119 + `.sql` |
| 이모지가 자르는 곳 앞에 있는 쿼리 이름(대조) | - | 파일 이름 그대로(이모지 포함) |
| 값 패널 LOB 글 1,000,005자, 쌍이 999,999~1,000,000자째 | 1,000,000자, 끝이 반쪽(코드로 본 것) | 999,999자, 글자 수 표시 1,000,000(길이 모름)·1,000,005(길이 앎) |
| 같은 글, 쌍이 999,998~999,999자째(자르는 곳 앞) | - | 1,000,000자, 쌍 그대로 |
| 저장한 필터 글, Outline 요약, 계획 그림 첫 줄, 차트 글 너비 맞춤(자르는 곳에 쌍) | 반쪽이 남음(Outline·계획 그림은 같은 글의 옛 자르기로 확인, 나머지는 코드로 본 것) | 반쪽 없음 |

`GeneralUtils.characterEnd`의 경계(끝 0, 끝 = 길이, 쌍 앞·안·뒤, 맨 앞·맨 끝의 쌍, 짝 없는 앞·뒤 반쪽, 빈 글)와 `truncateText`(null, 짧은 글, 같은 길이,
쌍을 가르는 자르기)도 앱 안에서 확인했고, `AITextUtils.characterEnd`가 같은 값을 돌려준다. 회귀 테스트는 실행하지 않았다.

## 변경 이력

- 2026-11-06 최초 작성. Swing 전환 결정, 구조, 재사용 분석, MVP 범위, F5 실행 사양을 정리.
- 2026-11-06 쿼리 실행 계층 분리: `SQLQueryJob`의 실행 로직을 `model.sql`의 `SQLQueryExecuteJob`·`SQLQueryExecuteHandler`로 옮기고,
  Swing 편집기 API, F5·GO 배치 연결 방법, `ResultSetModel`·`ResultSetPersister` 이전 분석을 추가.
- 2026-11-06 A단계 구현: `com.seizia.chromite.ui.swing` 번들(앱, 플랫폼, `SwingPlatformUI`, 메인 창), FlatLaf 3.8 연동,
  `com.seizia.chromite.swing.feature` 피처, `product-chromite-swing` 제품, Chromite 창 아이콘. "구현 현황 — A단계" 절 추가.
- 2026-11-06 B단계 구현: SSMS식 메인 창(Object Explorer, 문서 탭, Results/Messages, Properties, `JSplitPane` 기반 도구 창과 배치 저장),
  탐색기 모델 기반 Object Explorer(백그라운드 읽기, `SwingConnectionService`로 연결, JSVG 아이콘), 속성 표, 라이트/다크 테마와 저장,
  About 대화상자, 진행 대화상자·비모달 알림, Swing 번들 버전을 제품 버전(26.2.5)으로 변경. "구현 현황 — B단계" 절 추가.
- 2026-11-06 C단계 구현: RSyntaxTextArea 4.0.1 기반 SQL 편집기 탭(New Query, F5 실행·취소), `GO` 배치 묶기(`SQLScriptBatches`, model.sql),
  편집기별 Results(결과 표 쌓기)·Messages(행 수, 경고·PRINT, 오류 위치), 쿼리 상태 줄. "구현 현황 — C단계" 절 추가.
- 2026-11-06 D단계 구현: 연결 만들기·편집 대화상자(드라이버 고르기, 드라이버 정의로 구성하는 범용 설정 화면, 드라이버·공급자 속성 표, Test Connection),
  연결 명령(연결, 끊기, 다시 연결, 이름 바꾸기, 삭제), `openConnectionEditor`, 드라이버 파일 내려받기 확인(`UIServiceDrivers`),
  탐색기 모델 이벤트로 Object Explorer 갱신과 상태 표시줄 연결 수 갱신. "구현 현황 — D단계" 절 추가, B·C단계의 남긴 항목에서 구현한 것을 뺌.
- 2026-11-06 Swing 제품에 공개판 내장 드라이버 포함(`com.seizia.chromite.drivers.public.feature`). "내장 드라이버" 절 추가, D단계의 남긴 항목에서 뺌.
- 2026-11-06 E단계 구현: SQL 파일 열기·저장·다른 이름으로 저장·최근 파일(문자 집합·BOM·줄바꿈 유지), 고침 표시와 닫을 때·끝낼 때 저장 확인,
  편집기 도구 막대의 연결 콤보와 기본 DB/스키마 콤보, Object Explorer의 Select Top 1000 Rows·Script as(CREATE·SELECT)·View DDL,
  결과 표 오른쪽 클릭 메뉴(복사, 머리글 포함 복사, CSV 내보내기). "구현 현황 — E단계" 절 추가, 기존 단계의 남긴 항목에 구현 표시. XLSX 내보내기는 보류.
- 2026-11-06 F단계 구현: SQL 자동완성(model.sql의 `SQLQueryCompletionAnalyzer`, Ctrl+Space·`.`·글자 입력 뒤 자동 실행, 비동기 분석과 입력 중 취소, 엔진 일치 규칙으로 거르기),
  결과 표 XLSX 내보내기(`DataExporterXLSX`, 숫자·불리언·날짜 원래 값 유지), Swing 피처에 `data.office`·Apache POI·Commons 번들 추가, NOTICE 갱신.
  "구현 현황 — F단계" 절 추가, 재사용 분석 표와 이전 단계의 남긴 항목에 구현 표시.
- 2026-11-06 G단계 구현: 결과 표 편집·저장(단일 테이블·고유 키 결과만, 모델 계층 `DBDResultSetModel` 구현과 `DBDResultSetDataUpdater` 상속, `bindAttributes`로 편집 가능 판단),
  셀 편집·NULL·행 추가·삭제, 한 트랜잭션 저장과 저장 뒤 행 다시 읽기, 실패 시 Messages와 변경 유지, 닫기·끝내기·다시 실행 전 확인.
  "구현 현황 — G단계" 절 추가, 재사용 분석 표와 이전 단계의 남긴 항목에 구현 표시.
- 2026-11-06 디자인 방향 변경: 배치·동작은 SSMS, 모양은 다크·라이트 모두 DataGrip New UI. 목표 사양을 [design-spec.md](design-spec.md)로 분리하고 목적·MVP·테마 절에 연결.
- 2026-11-06 디자인 적용: design-spec.md의 P0 전체와 P1 일부 적용(다크 기반 `FlatDarkLaf`, 토큰 properties, Inter·JetBrains Mono 글꼴 jar,
  아이콘 팩 2종 duo-tone·SSMS color와 View > Theme > Icon Style, 트리·머리말·도구 막대·탭·그리드·편집기 모양, Object Explorer Filter·Collapse All).
  "디자인 적용" 절 추가, 테마·노드 아이콘·편집기 색·설정 키 절을 갱신.
- 2026-11-06 SSMS식 Connect 대화상자: 2단계 마법사 → 한 화면(Database type 콤보와 More database types…, Server name 한 칸과 드라이버별 서버 기록,
  Authentication 콤보(범용 칸만으로 되는 인증 방식), Options >> 탭(Connection Properties, Driver·Provider Properties, Additional Connection Parameters),
  새 연결 Connect = 저장 + 연결). "Connect 대화상자 (SSMS식)" 절 추가, D단계 절에 바뀐 곳 표시.
- 2026-11-06 Islands 적용: 모양 기준을 DataGrip Islands로 바꿈(캔버스 위 둥근 카드, 카드 사이 6px 틈의 분할선, 알약 모양 문서 탭, Islands 팔레트).
  "Islands 적용" 절 추가.
- 2026-11-06 P1 디자인 적용: 결과 그리드 머리글(가로 스크롤 원인, 행 번호 클릭 스크롤, 열 너비 여백), 제목 표시줄 40·메뉴 24, Edit·Tools·Window 메뉴(찾기·바꾸기, Options),
  문서 탭 닫기 단추·가운데 단추·도구 설명, F5 포커스 분기, SSMS 쿼리 상태 줄, SSMS 속성 그리드, 자동완성 목록, 스크롤바. "P1 디자인 적용" 절 추가.
- 2026-11-06 편집기 글꼴과 SQL 색: 편집기 글꼴 Cascadia Mono 13(번들, Options > Editor에서 변경), SSMS 구문 색, 방언 기반 단어 분류(`SqlTokenClassifier`),
  Options > Editor Colors(테마별 사용자 색), DDL 탭도 객체 연결의 방언. "편집기 글꼴과 SQL 색" 절 추가, 편집기·설정 키·P1 남긴 것 갱신.
- 2026-11-06 화면 문구에서 다른 제품 이름 제거: 아이콘 팩 "Duo-tone"·"Full color", Options > Editor Colors의 "Reset to Defaults".
- 2026-11-06 Registered Servers 도구 창(서버 그룹 = 연결 폴더), Object Explorer는 연 서버만 보이는 평평한 목록으로 바꿈.
  [swing-registered-servers.md](swing-registered-servers.md).
- 2026-11-06 관리 도구: Tools·Object Explorer 메뉴의 Activity Monitor(세션, 잠금)와 Find Objects. 설계는 [swing-admin-tools.md](swing-admin-tools.md).
- 2026-11-06 데이터 가져오기·내보내기: Object Explorer Tasks > Import Data… / Export Data…, 결과 표 Export Data…(쿼리를 다시 실행해 모든 행). 설계는 [swing-data-transfer.md](swing-data-transfer.md).
- 2026-11-06 결과 뷰어: 결과 표마다 값 패널(JSON·XML·이미지·16진수, 편집), 머리글 정렬(서버·표 안), WHERE 필터와 기록, 칸 값으로 거르기, 다음 페이지·모두 읽기, 레코드 보기,
  열 너비 맞춤, Copy As, 선택 집계. 설계는 [swing-result-viewer.md](swing-result-viewer.md).
- 2026-11-06 SQL 편집기 확장: Execution plan 탭(Ctrl+L, Ctrl+M), Query History, Edit > Advanced(서식·대소문자·주석·들여쓰기), 템플릿, 매개변수 대화상자, 상태 줄 Ln/Col.
  [swing-sql-editor-plus.md](swing-sql-editor-plus.md)에 정리.
- 2026-11-06 고급 연결 설정: 인증 방식별 칸, 네트워크 핸들러 탭(SSH, Proxy, SSL), SQL Server·Oracle 주 칸, 연결 색(쿼리 상태 줄, Object Explorer), 연결 직후 SQL.
  [swing-conn-advanced.md](swing-conn-advanced.md)로 분리. "Connect 대화상자 (SSMS식)"의 남긴 것 중 해당 항목은 그 문서에서 구현했다.
- 2026-11-06 테이블 디자이너: Object Explorer의 Design·New Table…, 열·키·외래 키·인덱스 편집과 변경 스크립트 미리 보기·저장, 다른 곳에서 추가·새로 읽은 객체 노드를 트리에 반영. [swing-table-designer.md](swing-table-designer.md) 참고.
- 2026-11-06 Query Library: 왼쪽 도구 창(Ctrl+Alt+T)에서 쿼리를 트리로 관리·실행, 매개변수 바인딩, 쿼리 창 확장 지점(`SqlEditorExtension`)과 실행 엔진의 네이티브 바인딩 지점.
  [swing-query-library.md](swing-query-library.md).
- 2026-11-06 알림(`NotificationToast`): 메시지가 있는 새 알림이 창 높이만큼 크게 그려지던 문제. `layoutToasts`가 한 번도 배치되지 않은 토스트의
  선호 높이를 재어 줄바꿈 글 상자가 너비 없이 줄을 나눴다. 토스트를 그 너비로 먼저 배치(`validate`)한 뒤 높이를 잰다.
- 2026-11-06 연결 색 알약: Registered Servers와 Object Explorer의 서버 이름을 연결 색 알약으로 감쌈(줄 전체·노드 바탕 대신), 색 규칙 통일, 보조 글자 기준선 고침.
  [swing-registered-servers.md](swing-registered-servers.md) "연결 색 알약".
- 2026-11-06 화면 언어: 화면 문구를 NLS 묶음(영어 기본, 한국어 `_ko`)으로 옮겨 OS 언어를 따르게 함, 한국어 semibold 한글을 굵은 대체 글꼴로 그림. [swing-l10n.md](swing-l10n.md).
- 2026-11-06 DBeaver 모델 번들 한국어 보충: 개체 탐색기 폴더·속성 이름·세션/잠금/계획 열·데이터 전송 속성·인증 방식 이름이 한국어로 나옴. [swing-l10n.md](swing-l10n.md) "DBeaver 플러그인 한국어 보충".
- 2026-11-06 창 아이콘 `icons/chromite<크기>.png`를 사용자가 고른 새 아이콘으로 교체(`tools/branding/gen_app_icons.py`로 생성). [branding.md](branding.md) "아이콘".
- 2026-11-06 ER 다이어그램: Object Explorer의 View Diagram(스키마·테이블), Java2D 다이어그램 탭(자동 배치, 까마귀발 관계선, 확대·이동, PNG·SVG·.erd 내보내기, 배치 저장). [swing-erd.md](swing-erd.md).
- 2026-11-06 개체 정의 편집: Object Explorer의 Modify, Script as ▸ ALTER To, New View… / New Procedure… / New Function…. [swing-source-editor.md](swing-source-editor.md).
- 2026-11-06 백업·복원: Object Explorer의 데이터베이스 Tasks ▸ Back Up… / Restore…(SQL Server T-SQL, PostgreSQL·MySQL 로컬 클라이언트 도구). [swing-backup-restore.md](swing-backup-restore.md).
- 2026-11-06 테이블 복사: Object Explorer Tasks > Copy Tables…, Export Data…의 "Database" 대상(다른 연결·DB로 테이블 복사, 매핑·대상 DDL 미리 보기). [swing-data-transfer.md](swing-data-transfer.md) "테이블 복사".
- 2026-11-06 보안 편집기: 로그인·사용자·역할 속성과 새로 만들기·삭제, 테이블·뷰·루틴의 사용 권한(SQL Server, PostgreSQL, MySQL/MariaDB). [swing-security.md](swing-security.md).
- 2026-11-06 도구 막대 확장(사용자 결정 "가"): 주 도구 막대를 SSMS Standard 배치로(Save All, Undo/Redo, Activity Monitor, 도구 창 켜고 끄기, Find), 쿼리 창 도구 막대에 Comment·Uncomment·들여쓰기·Format SQL·Query History, 좁은 창의 넘침 메뉴. "도구 막대" 절 추가.
- 2026-11-06 데이터베이스 노드의 Import Data… / Export Data… / Copy Tables…(스키마별 원본 목록, 가져오기 대상 테이블 고르기·새 테이블). [swing-data-transfer.md](swing-data-transfer.md) "데이터베이스 노드".
- 2026-11-06 도구 창 도킹: ModernDocking 1.4.9 도입, 분할 창 배치(`stackBelow`, `setDefaultShown`)를 대체, 끌어 옮기기·탭·떠 있는 창·자동 숨기기, 배치 파일 저장,
  기본 배치 Object Explorer 위·Registered Servers 아래, 기본 열 너비 비율(22%·18%). "도구 창 도킹" 절 추가, B단계 배치·설정 절에 표시.
- 2026-11-06 빈 문서 영역: Welcome 탭을 없애고 문서가 없을 때 문서 영역에 가로 로고(SVG, 테마별)·안내·단축키. "빈 문서 영역" 절 추가.
- 2026-11-07 Results 자동 숨김(사용자 결정): Results 카드는 활성 문서가 쿼리 창일 때만 보이고, 숨김은 쿼리 창마다 기억, 쿼리 창이 없으면 Ctrl+R·View > Results를 끔.
  표시 여부 설정 `results.visible`과 Results 자리 표시 삭제. "Results 자동 숨김" 절 추가, B단계 설정 표·C단계 Results 절·도구 창 도킹·빈 문서 영역 절에 표시.
- 2026-11-07 오류 문구: 예외를 화면 문구로 바꾸는 곳을 `ErrorText` 하나로 모아 클래스·패키지 이름이 보이지 않게 함, 오류 대화상자에 접힌 자세히(스택 추적)·복사,
  인라인 오류 영역에 "자세히…", Swing `UIServiceSystemAgent`(`SwingSystemAgent`) 등록으로 백업·복원 메시지의 "Service … not found" 줄 제거,
  연결·연결 끊기 오류 제목 지역화. "오류 문구" 절 추가.
- 2026-11-07 내부 이름 변경([internal-rename.md](internal-rename.md)): "식별자" 절과 오류 문구 절의 로그 파일 이름 설명 갱신. 문서 안 경로·클래스 이름은 도구가 함께 바꿨다.
- 2026-11-07 XLSX 내보내기 설명: Office 확장 피처의 설치 원본(CE 업데이트 저장소)을 삭제한 것을 반영.
- 2026-11-07 UI 글꼴 Pretendard 13(번들, `UiFont`)과 기본 밀도 B: 컴포넌트에 흩어져 있던 치수를 테마의 `Chromite.size.*` 키(`UiSizes`)로 모으고
  트리 22·그리드 24·도구 창 머리말 34·주 도구 막대 32 등으로 낮춤. 결과 창 기본 높이는 그대로(결정 대기). design-spec.md "치수 토큰", "적용 현황 — Pretendard와 밀도 B".
- 2026-11-07 Object Explorer 후속 수정: 탐색 불가 항목(프로시저·함수 매개 변수, MySQL/MariaDB 시스템 정보의 변수·상태·엔진 등)을 트리에 보여 줌,
  반환 값 매개 변수 이름. "Object Explorer 후속 수정" 절 추가, B단계 데이터 흐름 2·3 갱신.
- 2026-11-07 SQL Server 스키마를 새로 고친 뒤 테이블 트리거가 비던 문제(트리거 캐시도 비움). "Object Explorer 후속 수정" 절.
- 2026-11-07 새 객체의 부모 폴더: 같은 클래스를 받는 형제 폴더 중 객체를 담는 폴더를 고름(`DBNModel`, 새 함수가 "저장 프로시저"에 붙던 문제).
  "Object Explorer 후속 수정" 절.
- 2026-11-07 후속 수정(편집기·결과·도구): 자동완성 프로시저 제안 설정, 날짜/시간 데이터베이스 형식 설정, 남은 영어 문구 등. [swing-followup-fixes.md](swing-followup-fixes.md).
- 2026-11-07 서버 대시보드: Activity Monitor 첫 탭 "개요"(연결별 실시간 차트), Tools·Object Explorer의 Server Dashboard. [swing-dashboard.md](swing-dashboard.md).
- 2026-11-07 드라이버 관리자: Tools > Driver Manager…, Connect 대화상자의 Edit Driver…(드라이버 만들기·편집, 로컬 jar·폴더 라이브러리, 오프라인 모드). [swing-driver-manager.md](swing-driver-manager.md).
- 2026-11-07 SWT 프런트엔드 삭제([swt-removal.md](swt-removal.md)): 목적 절에 안내, 식별자 표(피처가 `licenses/`를 넣음, 실행 파일 이름을 유지하는 이유), 기능 공백·설정 저장 위치 설명 갱신.
- 2026-11-07 테마 전환 뒤 SQL 편집기·값 패널 세로 스크롤바 트랙이 옛 테마 색으로 남던 문제: `ChromiteScrollBarUI`가 뷰 바탕색 변경을 듣고 다시 그린다. "테마" 절.
- 2026-11-07 자동 업데이트: 제목 표시줄의 "새 버전 X · 다시 시작" 단추, 상태 표시줄의 받기 진행, Tools > Options > Updates, 끝낼 때 커밋하지 않은 트랜잭션 질문. [auto-update.md](auto-update.md).
- 2026-11-07 도구 창 최소 폭: 카드 최소 폭을 머리말(단추 + 제목 첫 글자와 말줄임표)이 정하고 내용은 최소 폭을 갖지 않음(Properties가 일정 폭 이하로 줄지 않던 문제),
  도구 창 도구 막대를 `OverflowToolBar`로. "도구 창 도킹 — 도구 창 최소 폭" 절.
- 2026-11-07 Query Library 자리: 한 열의 두 도구 창(Query Library·Properties, Object Explorer·Registered Servers)이 서로를 기본 이웃으로 두고,
  문서 영역 옆 열로 돌아가는 도구 창은 이웃이 같은 쪽에 있으면 이웃의 열로. "도구 창 도킹 — Query Library 자리" 절.
- 2026-11-07 Results 기본 높이 220 → 280(사용자 결정, 밀도 B 때 결정 대기였던 것). "Results 자동 숨김" 절의 크기·Reset Window Layout.
- 2026-11-07 Object Explorer 테이블 저장 방식 표시(Altibase 메모리 빨강, 디스크 파랑, 휘발성 호박색, 툴팁). [altibase.md](altibase.md).
- 2026-11-07 도구 막대 두 줄(사용자 결정): 쿼리 창마다의 도구 막대를 없애고 메인 창 둘째 줄에 활성 쿼리 창을 따르는 SQL Editor 도구 막대.
  "SQL Editor 도구 막대" 절 추가, "도구 막대" 절에 안내, C단계 취소·E단계 연결 콤보 위치 갱신.
- 2026-11-07 자동 커밋 상태(사용자 요청·결정): 쿼리 상태 줄의 커밋 방식 칸(초록·빨간 점), 누르면 연결 설정의 Auto-commit으로 안내,
  설정을 바꾸면 열린 세션에도 적용(커밋하지 않은 변경은 커밋/롤백/취소를 물음). "자동 커밋 상태" 절 추가.
- 2026-11-07 테마를 바꾼 뒤 문서 탭을 모두 닫고 새로 열면 문서 탭이 `ArrayIndexOutOfBoundsException`으로 깨지던 문제 수정:
  빈 화면 전환을 컨테이너 리스너 대신 탭 추가·삭제가 끝난 뒤에. "빈 문서 영역" 절에 원인과 설계.
- 2026-11-07 주 창 제목 표시줄 가운데의 "Chromite"를 그리지 않음(사용자 결정). "제목 표시줄" 절.
- 2026-11-07 작업 공간 위치: `-data`가 없으면 현재 폴더가 아니라 기본 작업 공간을 씀(시작 순서 3번, [workspace-location.md](workspace-location.md)).
- 2026-11-07 SQL Server 에이전트 관리: 개체 탐색기의 에이전트 노드, 작업·작업 활동 모니터·경고·운영자·오류 로그. [swing-sqlserver-agent.md](swing-sqlserver-agent.md).
- 2026-11-07 실행 계획 세 보기: 계획 탭에 그래픽(연산자 그림)·트리·원본 보기 전환. [swing-sql-editor-plus.md](swing-sql-editor-plus.md) "실행 계획 세 보기".
- 2026-11-07 결과 그리드 열 필터: WHERE 필터 줄 삭제, 열 머리글의 필터·정렬 아이콘과 열 필터 팝업, 상태 줄 필터 요약. "Results / Messages" 절, [swing-grid-column-filters.md](swing-grid-column-filters.md).
- 2026-11-07 AI 도우미(2단계): 오른쪽 도구 창 "AI Assistant", AI 도구 확인 대화상자, 쿼리 창 편집기의 "Ask AI About This Query", Options > AI Assistant, Query Library 기준값 편집. [ai-agent.md](ai-agent.md) "2단계 구현".
- 2026-11-07 작업 스케줄러(Oracle DBMS_SCHEDULER, PostgreSQL pg_cron, MySQL/MariaDB 이벤트): 탐색기 노드·명령·창·기록 탭. [swing-job-schedulers.md](swing-job-schedulers.md).
- 2026-11-07 결과 표 저장 전 스크립트 미리 보기: 설정 `resultset.confirm.beforeSave`와 연결 유형 "데이터 변경 확인"이 다시 동작(전수 조사 B-R19), Options 항목. "저장 전 스크립트 미리 보기" 절.
- 2026-11-07 Object Explorer 개체 작업: DB 객체 삭제·이름 바꾸기(스크립트 미리 보기, 열린 트랜잭션 질문), 이름·정규화된 이름 복사, 여러 개 선택,
  SQL 생성 메뉴. "Object Explorer 개체 작업" 절, E단계 남긴 것에 표시. [swing-explorer-object-actions.md](swing-explorer-object-actions.md).
- 2026-11-07 쿼리 실행의 오류 처리를 설정에서 넘김(오류 뒤 무확인 롤백 고침), C단계 "커밋·오류 처리" 항목 갱신. [swing-options.md](swing-options.md).
- 2026-11-07 쿼리 창마다 별도 연결: 기본 DB/스키마 콤보, E·G·C단계 "남긴 것"의 편집기별 별도 연결 항목 갱신. [transactions.md](transactions.md) "쿼리 창마다 별도 연결".
- 2026-11-07 Database type 콤보 설명: MySQL 드라이버 내장을 없앴으므로 "공개판에 드라이버가 내장된 주요 DB"를 "주요 DB"로 고침(목록은 그대로). [drivers.md](drivers.md).
- 2026-11-08 실행 확인의 기본 단추: 데이터·스키마·작업·세션·파일을 바꾸는 확인과 실행 미리 보기는 취소(아니요, 닫기)가 기본 단추이고 처음 포커스,
  실행 단추에 동사(삭제, Kill Session, 바꾸기…). 백업·복원 대화상자와 전송 마법사의 Finish는 기본 단추가 없음. "실행 확인의 기본 단추" 절.
- 2026-11-08 View > Compact Mode(촘촘한 모드): "테마" 절의 시작 순서와 전환 설명. 상세는 [design-spec.md](design-spec.md) "적용 현황 — 촘촘한 모드".
- 2026-11-08 "실행 확인의 기본 단추"의 쿼리 매개변수 폼: 쿼리 창 대화상자(`SqlParameterDialog`)가 `QueryParameterDialog`의 스크립트 모드로 합쳐짐
  ([swing-query-library.md](swing-query-library.md) "매개변수 대화상자와 바인딩 하나로").
- 2026-11-08 "바꾸지 않은 것과 이유"에 남겼던 모델 호출자 네 곳(PLAN_TABLE 만들기, 대상 DDL 자동 생성, 파일 복사·이동, 작업 실행 확인)을 경고 확인으로 바꿈
  ([model-fixes.md](model-fixes.md) "작은 모델·안전·라이선스 수정").
- 2026-11-08 결과 편집(B3): G단계 "남긴 것" 갱신, 수동 커밋 저장 안내 문구가 저장하고 커밋·쿼리 > 커밋을 가리킴. [swing-grid-editing.md](swing-grid-editing.md).
- 2026-11-08 "자동 커밋 상태"에 B-S18 사용자 결정(세션 전환은 Query 메뉴와 SQL Editor 도구 막대) 안내. [transactions.md](transactions.md) "커밋 방식 전환".
- 2026-11-08 SQL Editor 도구 막대: Actual Plan이 실제 계획을 주지 않는 연결에서 꺼지고 도구 설명이 이유를 말함. [swing-sql-editor-plus.md](swing-sql-editor-plus.md) "실제 계획 토글을 Altibase·Oracle로".
- 2026-11-08 앞 쿼리 창의 결과가 남던 문제(앱 변경 #18): 결과 탭에 컴포넌트를 끼운 뒤 다시 그림. "앞 쿼리 창의 결과가 남던 문제" 절.
- 2026-11-08 결과 탭(앱 변경 #7, 사용자 결정): 결과 집합마다 탭 Result1…, 쿼리 창마다의 탭 줄이 바깥 Results / Messages 탭을 대신함, 고른 결과 탭 고정,
  중간 오류 규칙, Messages 오류 점·개수, 상태 줄 행 수는 고른 결과 탭. "결과 탭" 절 추가, 쿼리 실행 사양·C단계 Results / Messages 절에 표시.
- 2026-11-08 상태 표시줄의 쿼리 창 칸(앱 변경 #2, 사용자 결정): 쿼리 상태 칸을 결과 아래에서 메인 창 상태 표시줄로 옮기고 표시줄 전체를 연결 색으로 칠함,
  `size.statusLine.query` 삭제. "상태 표시줄의 쿼리 창 칸" 절 추가, P1 쿼리 상태 줄·Results 자동 숨김 절에 표시.
- 2026-11-08 SQL Editor 도구 막대의 연결·DB 콤보를 맨 앞으로, 연결 콤보 260 → 220, 콤보 도구 설명에 전체 이름(앱 변경 #3): "콤보를 맨 앞으로, 연결 콤보 220" 절.
- 2026-11-08 주 도구 막대의 Chromite Agent 단추를 오른쪽 끝에 아이콘 + 글자로(앱 변경 #6, `OverflowToolBar.setTrailing`): "Chromite Agent 단추를 오른쪽 끝으로" 절.
- 2026-11-08 기본 배치의 오른쪽 열을 Query Library(위) + Chromite Agent(아래)로, Properties 기본 숨김(앱 변경 #12): "기본 배치: Query Library와 Chromite Agent" 절과
  "확인 (2026-11-08, 앱 변경 #3·#6·#12)", "도구 창 도킹" 배치 절에 표시.
- 2026-11-09 macOS 단축키(앱 변경 #24, `chromite/mac-ui`): Find/Replace, Edit 도구 막대, SQL Editor 도구 막대의 macOS 키를 적음. 표 전체는 [shortcuts.md](shortcuts.md), 화면 메뉴 막대는 [mac-ui.md](mac-ui.md).
- 2026-11-09 macOS 앱 묶음 이름을 `ChromiteSwing.app`에서 `Chromite.app`으로 바꾼 것을 반영(앱 변경 #22, `chromite/install-update-2`, [distribution.md](distribution.md) "macOS 앱 이름"). 지난 확인 기록의 옛 이름은 그때의 결과라 그대로 둠.
- 2026-11-11 `ui.theme`에 `SYSTEM`(기본값)을 더하고 시작 순서의 첫 테마를 운영체제 설정의 테마로(앱 변경 #38, [swing-options.md](swing-options.md) "테마").
- 2026-11-11 도구 창 크기 바꾸기(앱 변경 #45): 끈 경계의 양옆만, 창 크기는 문서 영역만 바뀌게 도킹 분할 창의 resizeWeight를 문서 영역 쪽으로, 한 열을 하나씩 숨긴 뒤 보일 때 열 폭 유지. "도구 창 크기 바꾸기" 절 추가, 도구 창 도킹 확인 표의 1280px 줄에 표시.
- 2026-11-12 Chromite Agent 단추를 창 오른쪽 끝에서 단추 묶음의 마지막(Find 뒤)으로, `OverflowToolBar.setTrailing` 삭제(앱 변경 #53, `chromite/tabs-toolbar`):
  "Chromite Agent 단추를 단추 묶음의 마지막으로" 절 추가, 구성 표와 "Chromite Agent 단추를 오른쪽 끝으로" 절에 표시. 회귀 테스트는 실행하지 않았다.
- 2026-11-12 문서 탭 메뉴(앱 변경 #42, `chromite/tabs-toolbar`): 저장, 이름 바꾸기, 닫기·모든 탭·다른 탭 닫기, 닫은 탭 다시 열기(Window 메뉴에도), 전체 경로 복사,
  상위 폴더 열기, 탭 고정, 탭 위치, 여러 행. 부동은 넣지 않음. "문서 탭 메뉴" 절 추가, "문서 탭" 절에 표시. 회귀 테스트는 실행하지 않았다.
- 2026-11-12 결과 영역 두 단계 탭(앱 변경 #54, `chromite/result-area-2`): 위 탭 `Grid | Text | Messages | Server Output | 실행 계획`, Grid 안 아래쪽 자식 탭 "Result 1"…(영어), Text 탭, 서버 출력은 Server Output 탭(새 출력 점). "결과 영역 두 단계 탭" 절 추가, 쿼리 실행 사양·C단계 Results / Messages·"결과 탭" 절에 표시.
- 2026-11-12 UI 글꼴 13(앱 변경 #67): Actual Plan 토글 높이 메모 갱신(도구 단추 여백으로 24). 회귀 테스트는 실행하지 않았다.
- 2026-11-12 쿼리 창은 한 서버의 창(앱 변경 #69, `chromite/editor-fixed-server`): 연결 콤보를 고를 수 없는 서버 표시로, 서버 없는 창은 한 번 고름(단추, Ctrl+9, 실행·계획),
  "연결 바꾸기" 명령은 만들지 않음. "쿼리 창은 한 서버의 창" 절 추가, 앞의 연결 콤보 설명에 표시. 회귀 테스트는 실행하지 않았다.
- 2026-11-12 Reopen Closed Tab에 Ctrl+Shift+T(⇧⌘T), View > Maximize Results는 Ctrl+Shift+R(⇧⌘R)로(앱 변경 #66, `chromite/small-fixes-r2`): "문서 탭 메뉴"의 단축키 줄을 고침.
- 2026-11-12 테마 전환 뒤 카드 밖 사각형 테두리(앱 변경 #67 검토): ToolWindowDocking의 장식 예약을 테마 설치의 작업들 뒤로, "테마 전환 뒤 카드 테두리" 절 추가.
- 2026-11-12 테마 설치의 두 번 설치를 프로세스의 첫 설치로 줄임(UiSemibold가 semibold 판단을 기억), "테마 전환 뒤 카드 테두리" 절에 측정 추가.
- 2026-11-12 화면 재점검(앱 변경 #71 a, `chromite/visual-recheck-fixes`): 서버 표시 라벨이 알약의 넘치는 높이만큼 여백을 둠(`ConnectionPill.getOverhang`).
  "쿼리 창은 한 서버의 창" 아래 "운영 알약의 아래 테두리" 절. 회귀 테스트는 실행하지 않았다.
- 2026-11-12 화면 재점검(앱 변경 #71 d, `chromite/visual-recheck-fixes`): 서버 도구 설명의 제품은 이름과 버전 한 줄(`QueryStatusLine.describeProduct`).
  "서버 도구 설명의 제품 줄" 절. 회귀 테스트는 실행하지 않았다.
- 2026-11-12 쿼리 창의 연결 변경(앱 변경 #73, `chromite/change-connection`): 서버 표시 오른쪽 끝 단추, 문서 탭 메뉴, Query > Change Connection…이 같은 명령.
  열린 트랜잭션은 창 닫기와 같은 질문, 옛 서버의 결과는 지움. "쿼리 창의 연결 변경" 절, 앞 절들의 옛 규칙 줄 고침. 회귀 테스트는 실행하지 않았다.
- 2026-11-12 도구 막대는 연결 변경부터(앱 변경 #74, `chromite/change-connection`): 서버 표시를 지우고 연결 변경 단추가 SQL Editor 도구 막대의 첫 컴포넌트.
  "도구 막대는 연결 변경부터" 절, 앞 절들의 서버 표시 줄에 표시. 회귀 테스트는 실행하지 않았다.
- 2026-11-12 런처 이름 `Chromite`(앱 변경 #65, `chromite/launcher-rename`, [launcher-name.md](launcher-name.md))를 반영. 지난 확인 기록의 옛 이름(`chromite-swing`)은 그때의 결과라 그대로 둠.
- 2026-11-12 메뉴 간격과 구분선(앱 변경 #98, `chromite/menu-spacing`): 촘촘한 모드 메뉴 항목 20 → 21(`@menuItemMargin` 2,8,1,8), 메뉴 구분선 색(`PopupMenuSeparator.foreground`,
  `ChromitePopupMenuSeparatorUI`), 보기·도구·편집 > 고급에 구분선. 기본 밀도의 간격은 그대로. "메뉴 간격과 구분선" 절. 회귀 테스트는 실행하지 않았다.
- 2026-11-12 아이콘 단추의 도구 설명(앱 변경 #103, `chromite/icon-tooltips`): 설명문 대신 메뉴·창 제목과 같은 이름과 단축키(`UiIcons`), 꺼진 이유·상태는 둠,
  도구 설명에만 쓰던 키 51개 삭제. "아이콘 단추의 도구 설명" 절. 회귀 테스트는 실행하지 않았다.
- 2026-11-12 SQL Editor 도구 막대의 Format SQL 옆 비교 단추(앱 변경 #105, `chromite/text-compare`): 열린 두 창의 글을 나란히 비교하는 문서 탭, [text-compare.md](text-compare.md). 회귀 테스트는 실행하지 않았다.
- 2026-11-14 Connect 대화상자: URL 템플릿의 {port}가 필수여도 드라이버에 기본 포트가 있으면 포트를 묻지 않음(앱 변경 #113, `chromite/shardsphere-driver`, "서버 이름과 기록").
- 2026-11-15 About 대화상자: 제품 사이트 링크(https://chromite.seizia.com)를 저장소 링크 위에 더함(앱 변경 #120, `chromite/about-site-link`, "구현 현황 — B단계"의 About). 회귀 테스트는 실행하지 않았다.
- 2026-11-15 결과 그리드가 읽은 테이블이 아닌 기본 스키마의 같은 이름 테이블에 묶이지 않게(앱 변경 #121, `chromite/result-binding-fallback`): `DBUtils.getObjectByPath`는 이름이 주어지면 기본 스키마에서
  찾지 않고, `getEntityFromMetaData`는 모델에 없는 카탈로그만 있는 메타데이터를 찾지 않으며, `SQLQuery`는 WITH 쿼리 이름을 단일 원본으로 보지 않음. 6개 엔진 전후 표와 편집 증명은
  "결과 그리드의 테이블 묶기" 절. 회귀 테스트는 실행하지 않았다.
- 2026-11-15 "쿼리 실행 사양"의 F5 줄에 둘째 키 Alt+X(앱 변경 #122, `chromite/execute-alt-x`, [shortcuts.md](shortcuts.md)).
- 2026-11-15 SQLite에서 ATTACH한 데이터베이스·`temp.` 테이블이 주 데이터베이스의 같은 이름 테이블에 묶이지 않게(앱 변경 #125, `chromite/sqlite-qualified-binding`):
  `bindAttributes`는 쿼리가 한정했으나 풀리지 않은 테이블을 컨테이너 없는 열 이름으로 다시 찾지 않고, SQLite 모델은 `main`을 데이터 원본 자신으로 푼다. "결과 그리드의 테이블 묶기" 절. 회귀 테스트는 실행하지 않았다.
- 2026-11-17 Database type 콤보의 맨 위 목록을 손으로 적은 주요 DB 대신 내장 드라이버 묶음에서 정함(앱 변경 #148, `chromite/connection-default-drivers`): ShardSphere 들어옴, MySQL 빠짐.
  Altibase 공급자 연결의 Options > 설정 탭 제목은 연결의 데이터베이스 유형 이름(ShardSphere). [drivers.md](drivers.md) "새 연결의 기본 목록". 회귀 테스트는 실행하지 않았다.
- 2026-11-22 편집 가능 판단 6번(`FEATURE_DATA_UPDATE`)에 걸리는 첫 모델: Altibase 계열 큐(앱 변경 #157). 그리드 코드는 바꾸지 않았다. [altibase.md](altibase.md) "큐에 맞지 않는 데이터 명령".
- 2026-11-22 진행 대화상자의 취소: 바쁜 메타데이터 연결을 기다리는 작업은 취소 1.5초 뒤 창을 닫음(앱 변경 #161), 위 "DBPPlatformUI B단계 구현",
  [cancel-busy-connection.md](cancel-busy-connection.md).
- 2026-11-22 사용자의 취소는 오류 창을 열지 않음(앱 변경 #167, `chromite/cancel-not-an-error`): "오류 문구"의 "사용자의 취소는 오류가 아님".
- 2026-11-22 오류 창을 거치지 않는 곳의 취소(앱 변경 #168, `chromite/cancel-remaining-callers`): 백업 개체 읽기의 경고 상자, 가져오기·복사의 DDL 미리 보기.
  중립 문구를 `ErrorMessages.error_canceled`로 옮김. "사용자의 취소는 오류가 아님".
  회귀 테스트는 실행하지 않았다(영향받을 수 있는 기능: 모든 오류 창, 진행 창 작업의 취소).
- 2026-11-22 DB별 취소 오류의 분류에 Oracle ORA-01013, MariaDB·MySQL 1317과 Connector/J의 취소 예외를 넣고, 쿼리 창(`SQLQueryExecuteJob`)과 Oracle DDL 읽기는 취소를
  요청했을 때만 드라이버의 취소 보고를 취소로 봄(앱 변경 #169, `chromite/driver-cancel-classification`): "사용자의 취소는 오류가 아님"의 "DB별 취소 오류의 분류".
  회귀 테스트는 실행하지 않았다(영향받을 수 있는 기능: 진행 창 작업의 취소, 쿼리 창의 중지·시간 초과·다른 세션의 취소, Oracle DDL 보기, Query Manager의 읽기 오류).
- 2026-11-22 문서 탭을 끌어서 순서 바꾸기(앱 변경 #171, `chromite/document-tab-reorder`): `DocumentTabDrag`(새 파일), 탭 옮기기를 `MainFrame.EditorTabbedPane#moveTab`
  하나로(`DocumentTabMenu`의 옮기기를 옮겨 옴), "문서 탭 메뉴"의 "끌어서 순서 바꾸기". 회귀 테스트는 실행하지 않았다(영향받을 수 있는 기능: 탭 고정·해제, 탭 누르기·닫기·
  오른쪽 클릭 메뉴, 다시 시작 후 복원의 창 순서).
- 2026-11-22 New Query(메뉴, 도구 막대, Ctrl+N)가 활성 문서 탭의 연결로, 쿼리 창이면 그 창의 현재 DB/스키마로 엶. 탭이 연결을 모르면 전처럼 Object Explorer에서 고른 연결
  (앱 변경 #172, `chromite/new-query-active-tab`): "새 쿼리는 활성 탭의 연결과 DB로". 회귀 테스트는 실행하지 않았다(영향받을 수 있는 기능: New Query, 복원 뒤 기본 DB).
- 2026-11-22 쿼리 창을 별도 창으로(앱 변경 #173, `chromite/document-tab-detach`): `QueryWindowFrame`(새 파일), 활성 편집기 규칙 `MainFrame#getActiveDocument`,
  문서 탭 메뉴의 새 창으로 이동과 탭 줄 밖에 놓기, "부동은 넣지 않음" 삭제. "쿼리 창을 별도 창으로". 회귀 테스트는 실행하지 않았다(영향받을 수 있는 기능:
  Query 메뉴·SQL Editor 도구 막대의 켜짐과 단축키, 탭 닫기·끝내기·모두 저장의 질문, Link with Editor, Outline, Find, 다시 시작 후 복원).
- 2026-11-22 별도 창의 크기를 메인 창의 60% 대신 메인 창에서의 편집기 영역과 Results 카드 크기로, 최소 편집기 10줄·그리드 5행, 화면 작업 영역의 2/3 이하(앱 변경 #174,
  `chromite/query-window-default-size`): "쿼리 창을 별도 창으로"의 "크기". 회귀 테스트는 실행하지 않았다(영향받을 수 있는 기능: 새 창으로 이동·탭 끌어 놓기의
  창 크기와 자리, 별도 창의 분할선).
- 2026-11-23 비교와 Window 메뉴가 별도 창의 쿼리 창도 보임(앱 변경 #176, `chromite/query-window-open-lists`): "쿼리 창을 별도 창으로"의 "열린 창 목록", "남은 것"
  해소, [text-compare.md](text-compare.md). 회귀 테스트는 실행하지 않았다(영향받을 수 있는 기능: 비교의 목록·켜짐·처음 값·새로 고침, Window 메뉴의 항목과 표시).
- 2026-11-23 SQL Editor 도구 막대마다 Query 동작의 사본을 두어 각 막대가 자기 창의 쿼리 창 상태를 보이고, 누르면 그 창의 쿼리 창에 적용(앱 변경 #175,
  `chromite/query-window-toolbar-state`): "쿼리 창을 별도 창으로"의 "도구 막대는 자기 창의 상태", "SQL Editor 도구 막대"의 단축키 항목. 회귀 테스트는
  실행하지 않았다(영향받을 수 있는 기능: SQL Editor 도구 막대 단추의 켜짐·누르기·도구 설명, Query 메뉴의 켜짐, 커밋·롤백·커밋 방식 단추).
- 2026-11-23 별도 쿼리 창에 탭 하나의 탭 줄, 그 탭을 메인 창 탭 줄로 끌어 넣기, 탭 메뉴(주 창으로 이동), ⋮ 단추 삭제, 창이 탭 줄만큼 높아짐(앱 변경 #178,
  `chromite/query-window-tab-strip`): "쿼리 창을 별도 창으로"의 배치·크기·닫기·"주 창으로 이동". 회귀 테스트는 실행하지 않았다(영향받을 수 있는 기능:
  메인 창 문서 탭 메뉴와 탭 끌기, 새 쿼리 창 탭 추가, 별도 창의 크기와 닫기).
- 2026-11-25 Reset Window Layout과 별도 창의 실행이 별도 창의 쿼리 창에서도 Results 숨김 표시를 지움(앱 변경 #186, `chromite/separate-window-leftovers`):
  "쿼리 창을 별도 창으로"의 "Results 숨김 표시", "열린 창 목록"의 보고만 한 줄 해소. 커밋 방식 도구 설명의 "활성" 삭제는 [transactions.md](transactions.md).
  회귀 테스트는 실행하지 않았다(영향받을 수 있는 기능: Window > Reset Window Layout, 탭으로 되돌린 쿼리 창의 Results 보임, Ctrl+R 숨김).
- 2026-11-25 "SQL Editor 도구 막대"의 편집 명령·Query History 문장을 활성 쿼리 창 대신 그 막대 창의 쿼리 창으로 바로잡음(#175 뒤 틀린 문장, 앱 변경 #186,
  `chromite/toolbar-comment-fix`, 주석만 고침). 회귀 테스트는 실행하지 않았다(동작 변경 없음).
- 2026-11-28 탭 제목의 세션 번호 한 줄(앱 변경 #193, `chromite/query-tab-session-id`): 자세한 것은 [swing-sql-editor-session-ui.md](swing-sql-editor-session-ui.md) "탭의 세션 번호".
- 2026-11-28 "결과 복사와 CSV 내보내기"의 Copy: 표의 전송 처리기가 Chromite 것이 되어 필요할 때 큰따옴표, 이스케이프한 HTML 표(앱 변경 #189,
  `chromite/grid-copy-excel`, [swing-grid-editing.md](swing-grid-editing.md) "엑셀로 붙여넣는 복사").
- 2026-12-01 쿼리 창을 오른쪽에 나란히(앱 변경 #200, `chromite/query-split-right`): 탭 메뉴 "우측 표시"와 오른쪽 칸(`QueryWindowPane`, 별도 창의 내용을 꺼냄),
  메인 창 안의 활성 편집기는 초점, 모든 탭·다른 탭 닫기가 오른쪽 칸도 닫음("쿼리 창을 오른쪽에 나란히"). 회귀 테스트는 실행하지 않았다.
- 2026-12-01 우측 표시 동안 왼쪽 쿼리 창의 상태 칸을 왼쪽 문서 영역 아래 상태 표시줄로(앱 변경 #203, `chromite/split-status-line`, 사용자 결정 안 (가)): 메인 창
  표시줄에는 작업 공간 글만, 오른쪽 결과는 Results 카드와 같은 높이("쿼리 창을 오른쪽에 나란히" "상태 줄"). 회귀 테스트는 실행하지 않았다.
- 2026-12-02 우측 표시 동안 다시 보인 도구 창이 좁아지던 것(#200의 동작): 오른쪽 칸을 담는 영역의 선호 크기를 0으로(앱 변경 #203 검토,
  "쿼리 창을 오른쪽에 나란히" "도구 창 폭"). 회귀 테스트는 실행하지 않았다.
- 2026-12-02 우측 표시의 오른쪽 칸에서 도구 막대를 뺌: 메인 창의 SQL Editor 도구 막대가 초점이 있는 쪽의 쿼리 창에 적용됨(앱 변경 #208,
  "쿼리 창을 오른쪽에 나란히" "도구 막대"). 회귀 테스트는 실행하지 않았다.
- 2026-12-02 SQL Editor 도구 막대 편집 명령의 도구 설명: 두 키 조합 대신 Format SQL Ctrl+Shift+F, 주석 넣기·빼기는 이름만(앱 변경 #220,
  [shortcuts.md](shortcuts.md) "주석 키와 템플릿 키").
- 2026-12-02 테마를 바꿀 때마다 Results 카드가 4px씩 낮아지고 우측 표시 경계가 2px씩 옮겨지던 문제(앱 변경 #207,
  `chromite/theme-results-height`): 도킹 라이브러리가 테마 전환 때 다시 넣는 패널 테두리를 넣는 순간 지움(`ToolWindowDocking`).
  "테마 전환과 분할 창 위치" 절. 회귀 테스트는 실행하지 않았다.
- 2026-12-05 별도 창이 활성일 때 이미 열린 문서 탭을 다시 보이는 명령(Ctrl+클릭한 개체의 세부 정보, Window 메뉴의 탭 항목 등)도 새 탭처럼 메인 창을
  앞으로, 오른쪽 칸이 활성이면 탭을 활성 쪽으로(`MainFrame.showDocumentTab`·`showDocumentTabs`, 앱 변경 247, `chromite/open-object-details-paths`).
  "별도 창"·"우측 표시" 절. 회귀 테스트는 실행하지 않았다.
- 2026-12-05 탭의 쿼리 창을 보이는 `MainFrame.showQueryWindow`와 모두 저장·끝내기의 디자이너 탭 고르기도 같은 규칙(`showDocumentTab`): 별도 창에서 모두 저장·
  끝내기를 할 때 최소화된 메인 창 탭의 저장 대화상자가 메인 창 없이 뜨던 것, Ctrl+O로 이미 연 파일이 메인 창 뒤에서 골라지던 것(앱 변경 253,
  `chromite/separate-window-show-query`). "별도 창에서 탭을 보일 때" 절. 회귀 테스트는 실행하지 않았다.
- 2026-12-06 G단계 INSERT: 생성된 키가 ROWID이면 그 위치로 새 행의 키 값을 읽음(Oracle 새 행의 키 칸에 ROWID가 보이고 다시 읽기가 ORA-00904로
  실패하던 것, 앱 변경 288, `chromite/oracle-new-row-generated-key`, [swing-grid-editing.md](swing-grid-editing.md)). 회귀 테스트는 실행하지 않았다.
- 2026-12-06 G단계 저장 절차의 "엔진이 저장점까지 롤백" 문장을 고침: 그때까지는 저장점이 없어 열린 트랜잭션 전체를 롤백했고, 이제 저장 앞에 잡은 저장점까지만
  롤백한다(앱 변경 290, `chromite/result-set-save-own-rollback`, [swing-grid-editing.md](swing-grid-editing.md) "실패한 저장의 롤백").
- 2026-12-07 G단계 저장 절차: 저장점을 만들 수 없는 드라이버에서 저장이 실패하면 롤백하지 않고 롤백 / 유지를 묻는다(사용자 결정 "B: 실패 뒤 묻기",
  앱 변경 293, `chromite/save-no-savepoint-ask`, [swing-grid-editing.md](swing-grid-editing.md) "저장점을 만들 수 없는 드라이버"). 회귀 테스트는 실행하지 않았다.
- 2026-12-13 "편집 가능 판단": 순서 1의 이유(`DBExecUtils.getResultSetReadOnlyStatus`)를 모델 번들 `ModelMessages`(영어·한국어)에서 가져온다. 한국어 화면의 읽기 전용 줄이 "읽기 전용: Connection is in read-only state"처럼 영어 이유를 보이던 문제(앱 변경 336, `chromite/readonly-reason-text`). 영어 화면의 문구는 그대로다. 회귀 테스트는 실행하지 않았다.
- 2026-12-15 "DBPPlatformUI B단계 구현"의 알림 줄: 알림 설정(정보 알림 끄기, 닫힘 시간, 작업 완료 소리)을 [swing-notifications.md](swing-notifications.md)로 가리킴
  (앱 변경 379, `chromite/port-notification-settings`). 회귀 테스트는 실행하지 않았다.
- 2026-12-15 "데이터베이스 파일 열기" 절: File > Open과 메인 창에 끌어 놓은 SQLite·DuckDB·MS Access 파일이 그 파일의 연결(있으면 그것, 없으면 새로 저장)을 Object Explorer에 보임, 파일 대화상자의 데이터베이스 필터, 메인 창·따로 띄운 쿼리 창의 편집 영역·트리·메인 창의 파일 놓기(대화상자 안과 모달 대화상자가 떠 있을 때는 받지 않음)(앱 변경 375, SWT 이식 P37, `chromite/port-open-database-files`). 회귀 테스트는 실행하지 않았다.
- 2026-12-15 "탐색기 모델 이벤트": 모델이 지운 노드를 부모가 읽은 자식 목록에서도 빼, 삭제 뒤 폴더 개수와 "더 읽기" 행이 새로 고침 전까지 그대로이던 문제를 고침(앱 변경 381, `chromite/explorer-folder-count-after-change`). 같은 절의 `ADD`가 반영되지 않는다던 틀린 문장도 고침. 회귀 테스트는 실행하지 않았다.
- 2026-12-15 "있는 연결의 드라이버 바꾸기" 절: Edit Connection의 Database type 콤보가 같은 공급자의 드라이버로 연결을 옮김(ID와 설정 유지, Save에서만 저장),
  연결되어 있으면 바꾸지 않음(앱 변경 390, SWT 이식 P31, `chromite/port-change-connection-driver`). "Database type 콤보"의 "편집에서는 콤보를 끈다"를 고침. 회귀 테스트는 실행하지 않았다.
- 2026-12-15 "JDBC URL로 새 연결" 절: 새 연결 대화상자의 "From URL…"이 모델의 URL 형식으로 맞는 드라이버를 찾아 양식을 채움, URL 속 비밀번호는 Password 칸에만
  (앱 변경 399, SWT 감사 B-C20, `chromite/port-connection-dialog-extras`). 회귀 테스트는 실행하지 않았다.
- 2026-12-15 "저장하지 않은 비밀번호로 연결" 절: Remember password를 끄고 입력한 비밀번호를 새 연결의 Connect와 편집 뒤 받아들인 다시 연결이 묻지 않고 씀
  (모델의 연결 한 번짜리 넘기기, 저장하지 않음, 앱 변경 404, `chromite/typed-password-reasked`). 회귀 테스트는 실행하지 않았다.
- 2026-12-15 "EDT에서 모델을 기다리는 곳" 절: `readAndDispatchEvents`·`createLoadingService`를 EDT에서 부르는 곳이 없음을 코드와 앱 안 EDT 표본으로 확인, 바꾸지 않음
  (앱 변경 406, SWT 이식 P18, `chromite/port-platform-leftovers`). 회귀 테스트는 실행하지 않았다.
- 2026-12-15 "결과 그리드의 테이블 묶기"의 "배치의 둘째 이후 결과": 여러 문장 배치의 쿼리 창 결과의 열을 배치 글이 아니라 그 결과를 만든 문장의 글로 묶음(문장 하나인
  쿼리는 전처럼, 세미콜론 없는 T-SQL 문장들은 파서가 읽지 못해 읽기 전용임을 확인). SQL Server 배치의 둘째 이후 결과가 첫 문장의 테이블과 키에 묶여 편집이 그 테이블에 쓰던 결함(앱 변경 408, `chromite/batch-result-wrong-table-binding`). 회귀 테스트는 실행하지 않았다.
- 2026-12-15 "편집 동작"의 상태 줄(표 위): 글이 Save·Cancel 뒤의 남은 폭에서 "…"로 줄고 잘못된 값·읽기 전용 이유의 전체 글이 도구 설명. 흐름 배치에서 긴 글이
  보이지 않던 것(결함 413, `chromite/picker-error-text-hidden`, [swing-value-editors.md](swing-value-editors.md) "설명 열"). 회귀 테스트는 실행하지 않았다.
- 2026-12-15 "아이콘 단추의 접근성 이름" 절: 아이콘 단추·토글·기호 단추가 도구 설명과 같은 명령 이름(단축키 뺌)을 화면 낭독기에 알림(`UiIcons.createActionButton`·`createActionToggleButton`이 동작 이름에서, 동작 없는 단추는 같은 메시지 키로),
  실행 계획 그림과 ERD 캔버스에 접근성 역할과 이름. "아이콘 단추의 도구 설명"의 접근성 줄을 고침(앱 변경 415, SWT 이식 P27, `chromite/port-accessible-names`). 회귀 테스트는 실행하지 않았다.
- 2026-12-16 "편집 동작"의 셀 편집기: 잘못된 값의 이유는 편집기가 열려 있는 동안만 상태 줄에 보임. Esc, 포커스 이동, 열이 바뀌어 편집기가 없어진 뒤에도
  이유가 남던 것(결함 417, `chromite/grid-invalid-value-status`). 날짜·시각 열의 읽지 못한 글자가 보류 변경이 되는 것을 적음. 회귀 테스트는 실행하지 않았다.
- 2026-12-19 "G단계에서 남긴 것"과 저장 전 미리 보기의 upstream 대비 변경점: 연쇄 삭제는 미리 보기의 "자식 행도 삭제"로 넣음(앱 변경 453, SWT 이식 P41,
  `chromite/port-delete-with-child-rows`). 회귀 테스트는 실행하지 않았다.
- 2026-12-19 "편집 가능 판단"의 열 단위: 데이터베이스가 늘 값을 만드는 열은 읽기 전용(결함 460, `chromite/defect-460-generated-columns-readonly`,
  [swing-grid-editing.md](swing-grid-editing.md) "데이터베이스가 만드는 열"). 회귀 테스트는 실행하지 않았다.
- 2026-12-19 "편집 가능 판단"에 연결한 뒤 다른 곳에서 만든 데이터베이스·테이블의 결과가 읽기 전용인 이유와 새로 고침·다시 연결을 적음. 서버에서 다시 찾기는
  하지 않기로 함(사용자 결정, 결함 488에서 찾음, 문서 작업 501, `chromite/docs-501-readonly-results`). [swing-grid-editing.md](swing-grid-editing.md) "남긴 것"의 같은 줄을 이리 옮김. 코드는 바꾸지 않았다.
- 2026-12-19 "Object Explorer 잎 노드의 새로 고침": 자식을 읽지 않은 노드(잎, 펼친 적 없는 노드)의 Refresh가 객체를 다시 읽음. "Object Explorer 데이터 흐름과
  스레드"의 새로 고침 항목을 고침(결함 513, `chromite/defect-513-explorer-refresh-leaf`). 회귀 테스트는 실행하지 않았다.
- 2026-12-20 "Object Explorer 새로 고침과 펼친 상태": 자식을 읽은 노드의 Refresh가 펼친 하위 노드·선택·스크롤 위치를 지키고, 없어진 개체의 선택은 부모로 옮김.
  "Object Explorer 데이터 흐름과 스레드"의 새로 고침 항목(트리의 F5 포함)과 "잎 노드의 새로 고침" 표의 첫 줄을 고침
  (결함 621, `chromite/defect-621-explorer-refresh-keeps-expansion`). 회귀 테스트는 실행하지 않았다.
- 2026-12-21 "화면 글을 자르는 곳의 두 반쪽 문자": 화면에서 사용자·DB 글을 글자 수로 자르는 곳(새 연결의 기본 이름, Query Library 파일 이름,
  계획·결과·기록·Outline 등의 표시 글, LOB 글)이 두 반쪽 문자를 가르지 않음. 규칙은 model `GeneralUtils.characterEnd` 하나이고
  `AITextUtils.characterEnd`도 그것을 부름(결함 656, `chromite/defect-656-ui-text-cuts`). 회귀 테스트는 실행하지 않았다.
- 2026-12-21 "화면 글을 자르는 곳의 두 반쪽 문자": "남은 것"의 다른 번들 자르기를 같은 규칙으로 고쳐 "다른 번들" 항목으로 옮김. 남은 것은 XLSX
  칸(작업 659)(결함 658, `chromite/defect-658-text-cuts-other-bundles`, [model-fixes.md](model-fixes.md)). 회귀 테스트는 실행하지 않았다.
- 2026-12-21 "화면 글을 자르는 곳의 두 반쪽 문자": "남은 것"의 XLSX 칸 자르기를 고쳐 "XLSX 칸" 항목으로 옮김(자른 칸은 알림으로 알림, 결함 659,
  `chromite/defect-659-excel-cell-cut-notice`). 회귀 테스트는 실행하지 않았다.
- 2026-12-21 "DBPPlatformUI B단계 구현": 대화상자가 열려 있을 때 띄운 알림은 그 대화상자의 오른쪽 위에 뜸(동작 단추가 아래쪽에 있어서)(작업 662, `chromite/defect-662-notification-over-dialog`,
  [swing-notifications.md](swing-notifications.md) "알림의 자리"). 회귀 테스트는 실행하지 않았다.
- 2026-12-26 "테마를 바꿀 때의 콤보 글 칸": 콤보 UI `ChromiteComboBoxUI`(작업 734, `chromite/task-734-theme-change`). 회귀 테스트는 실행하지 않았다. 영향받을 수 있는 기능: 직접 입력하는
  모든 콤보의 입력·목록 고르기·테마와 촘촘한 모드 전환, 표 안의 콤보 편집기, 16진수 편집기의 찾기.
- 2026-12-26 "편집 가능 판단": 데이터 변경을 받지 않는 테이블을 고유 키보다 먼저 봄(작업 760, `chromite/task-760-oracle-mview-edit`)
- 2026-12-26 "편집 가능 판단": PostgreSQL 계열과 Altibase 계열의 구체화된 뷰도 데이터 변경을 받지 않음(작업 761, `chromite/task-761-mview-read-only`)
- 2026-12-26 회사 정책이 끈 도구 창을 배치에서 빼고 나중에 되돌림(작업 739, `chromite/task-739-company-policy-agent`, 위 "저장"). 회귀 테스트는 실행하지 않았다.
- 2026-12-27 "화면 글을 자르는 곳의 두 반쪽 문자": 되돌리기 스크립트를 만들지 못한 이유의 600자 자르기도 같은 규칙(작업 774, `chromite/task-774-undetermined-preview`). 회귀 테스트는 실행하지 않았다.
- 2026-12-27 "DB별 취소 오류의 분류": SQLite 9와 SQLSTATE 57014도 취소(작업 852, `chromite/task-852-saved-task-cancel`). 회귀 테스트는 실행하지 않았다. 영향받을 수 있는 기능: SQLite 문장의 취소,
  쿼리 기록의 취소 표시.
- 2026-12-28 "GO 배치": 매개변수가 있는 배치의 `GO n`이 두 번째부터 이미 값을 넣은 글에 값을 다시 넣던 것을 고침. 값이 `${n}`보다 짧으면 범위 오류, 길면 틀린 값이 오류 없이 들어갔다(작업 985,
  `chromite/task-985-go-repeat-variables`). 회귀 테스트는 실행하지 않았다. 영향받을 수 있는 기능: 매개변수가 있는 문장의 실행(쿼리 창, Query Library 예약 실행).
- 2026-12-28 "결과 그리드의 테이블 묶기": 열의 테이블을 드라이버의 이름이 아니라 쿼리 글로 정함(작업 1021, `chromite/task-1021-unproven-columns`,
  [swing-grid-editing.md](swing-grid-editing.md) "결과 열이 어느 테이블의 열인지"). 회귀 테스트는 실행하지 않았다. 영향받을 수 있는 기능: 모든 DB의 쿼리 결과 편집.
- 2026-12-28 "Results / Messages": 메시지를 모아 한 번에 넣고, 상태 칸의 문장 번호를 문장마다 스크립트 전체를 훑어 세지 않음(작업 1052, `chromite/task-1052-messages`).
  회귀 테스트는 실행하지 않았다. 영향받을 수 있는 기능: 쿼리 창의 Messages와 Terminal, 실행 중 문장 번호.
- 2026-12-29 "Object Explorer 데이터 흐름과 스레드"의 새로 고침 항목과 Refresh의 도구 설명: 고른 것이 없을 때의 새로 고침은 "모든 연결"이 아니라 연결 목록만
  다시 보인다. 26.5.1까지는 도구 설명이 모든 연결을 새로 고친다고 했다. 동작은 바꾸지 않았다(작업 1284). 회귀 테스트는 실행하지 않았다.
