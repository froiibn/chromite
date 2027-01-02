# Swing SQL 편집기 확장: 실행 계획, 쿼리 기록, 서식, 템플릿, 매개변수

Swing 프런트엔드([swing-frontend.md](swing-frontend.md))의 SQL 편집기(쿼리 창)에 DBeaver SWT SQL 편집기
(`com.seizia.chromite.ui.editors.sql`)의 기능을 SQL Server 편집기 사용 방식(SSMS 단축키·화면 배치)으로 옮긴 작업이다.
화면 문구에는 다른 제품 이름을 쓰지 않는다.

## 목적

- 실행 계획: 예상 계획(Ctrl+L)과 실행하면서 받는 실제 계획(Ctrl+M 켜고 실행)을 결과 옆 **Execution plan** 탭에서 본다.
  탭 안에서 그래픽(연산자 그림) · 트리(속성 표) · 원본(서버가 돌려준 글자) 세 보기로 바꿔 본다(아래 "실행 계획 세 보기").
- 쿼리 기록: 쿼리 창에서 실행한 모든 문장을 남기고(재시작 뒤에도), **Query > Query History…** 창에서 찾고 다시 열거나 실행한다.
- SQL 서식과 편집 명령: Format SQL, 대문자·소문자, 주석 넣기·빼기, 들여쓰기.
- 템플릿: 이름 + Tab(`sel` + Tab), Ctrl+Shift+X 목록, Tools > Options > Templates에서 편집.
- 매개변수: `:name`, `${var}`가 있는 문장을 실행하면 값을 묻는다.
- 상태 줄: 서버, 사용자, DB, 경과 시간, 행 수(이미 있음)에 커서 위치(Ln, Col)를 더한다.

## 구조

| 파일 | 역할 |
|---|---|
| `plugins/com.seizia.chromite.model.sql/src/com/seizia/chromite/model/sql/exec/SQLActualPlanProvider.java` | 실행하면서 실제 계획을 받는 연결의 어댑터. 실행마다 `startRun`이 세션에서 켜고 `Run`이 문장마다 계획을 읽고(결과 집합, 열린 문장, 닫은 문장) `finish`가 되돌림 |
| `plugins/com.seizia.chromite.model.sql/.../exec/SQLQueryExecuteHandler.java`, `SQLQueryExecuteJob.java` | `afterStatementExecuted`: 문장이 오류 없이 끝나고 결과를 다 읽은 뒤, 닫기 전에 부름(Altibase 실제 계획) |
| `plugins/com.seizia.chromite.ext.mssql/src/com/seizia/chromite/ext/mssql/model/plan/SQLServerQueryPlanner.java` | SQL Server 계획기: `DBCQueryPlanner`(예상, `SET SHOWPLAN_XML`) + `SQLActualPlanProvider`(실제, `SET STATISTICS XML`) |
| `plugins/com.seizia.chromite.ext.oracle/.../plan/OracleActualPlanProvider.java`, `OracleActualPlanNode.java` | Oracle 실제 계획: 세션 `statistics_level = ALL`, 문장마다 커서의 `V$SQL_PLAN_STATISTICS_ALL` 행과 `DISPLAY_CURSOR('ALLSTATS LAST')` 글자. 노드는 실행 통계(Starts, A-Rows, A-Time, Buffers, Reads)를 더한 하위 클래스 |
| `plugins/com.seizia.chromite.ext.altibase/.../plan/AltibaseActualPlanProvider.java` | Altibase 실제 계획: 드라이버 `setExplainPlan(ON)`, 열린 문장의 `getExplainPlan()` 글자 |
| `.../plan/SQLServerExecutionPlan.java`, `SQLServerPlanNode.java` | showplan XML을 DBeaver 계획 모델(`DBCPlan`, `DBCPlanCostNode`)로 바꿈 |
| `plugins/com.seizia.chromite.ext.mssql/.../model/SQLServerDataSource.java` | `getAdapter`에서 위 계획기를 돌려줌(Babelfish 제외) |
| `plugins/com.seizia.chromite.registry/.../BasePlatformImpl.java` | `getLocalConfigurationFile`이 작업 공간 설정 폴더를 만듦(매개변수 값 저장) |
| `plugins/com.seizia.chromite.ui.swing/.../ExecutionPlanView.java` | Execution plan 탭: 보기 전환 도구 막대, 문장별 계획 트리 표 + 노드 속성 표, 그래픽·원본 보기를 담음 |
| `.../PlanDiagram.java`, `PlanDiagramView.java` | 그래픽 계획: 계획 모델을 모르는 그림 내용(문장, 연산자 상자)과 그것을 배치·그리는 컴포넌트(확대, 도구 설명, 선택) |
| `.../PlanDiagramBuilder.java` | 계획 모델(`DBCPlan`)을 그림 내용으로: DB별 비용 %, 예상·실제 행, 경고, 연산자 아이콘 |
| `.../PlanRawView.java` | 원본 보기: 계획 원문(읽기 전용, XML·JSON 구문 색), 복사, 다른 이름으로 저장 |
| `.../internal/PlanMessages*.properties` | 세 보기의 화면 문구(영어, 한국어) |
| `plugins/com.seizia.chromite.ext.oracle/.../plan/OracleExecutionPlan.java` | `DBMS_XPLAN.DISPLAY` 글자를 계획 원문으로 남김 |
| `.../SqlPlanExplainer.java` | 계획기로 문장들의 예상 계획을 구하는 Job |
| `plugins/com.seizia.chromite.model.sql/.../exec/SQLPlanResultReader.java` | 직접 친 EXPLAIN의 결과에서 계획을 읽는 어댑터. 세션을 받지 않아 서버에 아무것도 보내지 못함 |
| `plugins/com.seizia.chromite.ext.postgresql/.../plan/PostgreExplainResultReader.java`, `PostgrePlanNodeJSON.java` | PostgreSQL의 그 어댑터(TEXT·JSON·XML)와 JSON 계획의 노드 |
| `.../ExplainResultReceiver.java` | 결과 표 수신기를 감싸 계획 결과의 첫 열을 따로 모으는 수신기 |
| `.../ActualPlanReceiver.java` | 실행 중 계획 결과 집합을 계획으로, 나머지는 결과 표로 보내는 수신기 |
| `.../QueryHistoryExport.java`, `QueryHistoryDateRange.java`, `QueryHistoryReads.java` | 기록 내보내기, 기간의 날짜 고르기, "Changes only"의 읽기 판정 |
| `.../QueryHistoryRecorder.java`, `QueryHistoryTransactions.java`, `QueryHistoryAgent.java` | 쿼리 창 밖의 변경: 기록하는 처리기, 문장마다 트랜잭션이 어떻게 끝났는지, 에이전트 감사 기록의 변경 |
| `.../QueryHistory.java`, `QueryHistoryDialog.java` | 쿼리 기록 저장소(작업 공간 `.metadata/chromite-query-history.jsonl`)와 Query History 창 |
| `.../SqlEditCommands.java` | Format SQL, 대소문자, 주석, 들여쓰기, Edit > Advanced 메뉴, 서식 설정 |
| `.../SqlTemplates.java`, `SqlTemplatesPage.java` | 템플릿 저장소·넣기와 Options의 Templates 탭 |
| `.../QueryParameterDialog.java`, `QueryParameterBinder.java` | 매개변수 값 대화상자(스크립트 모드)와 엔진의 매개변수 제공자(`QueryParameterBinder.ScriptProvider`). 2026-11-08에 Query Library와 합침(처음에는 `SqlParameterDialog.java`) |
| `SqlEditorPanel`, `MainFrame`, `OptionsDialog`, `QueryStatusLine`, `SqlCompletionPopup` | 위 기능을 잇는 작은 연결 지점(아래 "upstream·기존 코드 대비 변경점") |
| `tools/branding/gen_ui_icons.py`, `icons/ui/*/*/plan.svg`, `history.svg` | 실행 계획·쿼리 기록 아이콘(생성기에 추가, 두 팩 × 두 테마) |
| `icons/ui/*/*/plan-*.svg`, `copy.svg` | 그래픽 계획의 연산자 아이콘 17개와 원본 보기의 복사 아이콘(같은 생성기) |

## 단축키와 메뉴

| 기능 | 키 | 메뉴 |
|---|---|---|
| 예상 실행 계획 | Ctrl+L | Query > Display Estimated Execution Plan, 메인 창 SQL Editor 도구 막대의 계획 단추 |
| 실행 계획 불러오기 | - | Query > Load Execution Plan…, 계획 탭 도구 막대의 열기 단추 |
| 실제 실행 계획 포함 | Ctrl+M (macOS ⇧⌘M, 쿼리 창마다 켜고 끔) | Query > Include Actual Execution Plan, SQL Editor 도구 막대의 Actual Plan 토글(메뉴와 같은 동작, 활성 쿼리 창의 값을 보임) |
| 쿼리 기록 | - | Query > Query History… |
| SQL 서식 | Ctrl+Shift+F | Edit > Advanced > Format SQL |
| 대문자 / 소문자 | Ctrl+Shift+U / Ctrl+Shift+L | Edit > Advanced > Make Uppercase / Make Lowercase |
| 주석 토글 | Ctrl+/ | Edit > Advanced > Toggle Comment (Comment / Uncomment Selection 항목은 키 없음) |
| 들여쓰기 / 내어쓰기 | Tab / Shift+Tab (여러 줄 선택) | Edit > Advanced > Increase / Decrease Indent |
| 템플릿 | 이름 + Tab, Ctrl+Shift+X(목록). 넣은 뒤 Tab / Shift+Tab 다음·앞 변수, 변수나 끝 자리에서 Esc 세션 끝 | Edit > Advanced > Insert Template… |

키는 모두 한 번 누르는 키다(앱 변경 #220). 예전의 SQL Server식 두 번 누르는 키(Ctrl+K, Ctrl+C 등)는 없앴고 Ctrl+K는 아무것도 하지
않는다([shortcuts.md](shortcuts.md) "주석 키와 템플릿 키").

## 설계 결정과 이유

### 실행 계획

- **계획 모델은 DBeaver 것을 그대로 쓴다.** SWT 편집기는 연결의 `DBCQueryPlanner` 어댑터로 계획을 구하고(`SQLEditor.explainQueryPlan`,
  `ExplainPlanViewer.ExplainPlanService.evaluate`) 단순 보기(`PlanNodesTree`)가 노드 클래스의 `@Property(viewable = true)`를 열로 보인다.
  Swing의 `SqlPlanExplainer`와 `ExecutionPlanView`는 이 순서와 열 결정 방법을 그대로 따른다(UTIL 세션, `DBExecUtils.tryExecuteRecover`,
  `OPTION_KEEP_ORIGINAL`, TABLE_SCAN 오류 색·INDEX_SCAN 경고 색). 그래서 PostgreSQL(`PostgreQueryPlaner`, `EXPLAIN (FORMAT XML)`)과
  MySQL/MariaDB(`MySQLPlanAnalyser`, `EXPLAIN FORMAT=JSON`)는 새 코드 없이 같은 화면에 나온다. 계획기 설정 대화상자
  (`DBEObjectConfigurator`, SWT UI 플러그인)는 쓰지 않는다. PostgreSQL만 문장을 실행하지 않는 EXPLAIN 옵션을 계획 탭에서 고른다
  (아래 "PostgreSQL 예상 계획 옵션"), 다른 DB는 기본 설정으로 계획한다.
- **계획은 창의 세션에서 구하고 그 트랜잭션을 끝내지 않는다(2026-12-07, 앱 변경 298).** PostgreSQL 계획기(`PostgreExecutionPlan.explain`)는 끝에서 늘
  트랜잭션 전체를 롤백해 수동 커밋 창에서 저장하지 않은 변경이 Ctrl+L만으로 사라졌다. 이제 계획기의 트랜잭션(자동 커밋을 껐거나 EXPLAIN 전 잃을 것이 없음)일
  때만 통째로, 그 밖에는 EXPLAIN 앞 저장점까지만 롤백한다([transactions.md](transactions.md) "실행 계획의 트랜잭션"). Exasol·HANA 계획기는 2026-12-10(앱 변경 312)부터 수동 커밋
  세션에서 잃을 것이 있을 수 있으면 문장을 보내기 전에 거절하고 그 까닭을 계획 탭의 오류로 보인다(두 DB는 트랜잭션을 물을 수 없어 상태 줄과 같은 앱의 기록으로
  정함: 마지막 Commit·Roll Back 뒤 문장이 없을 때만 진행, 실제 서버에서 확인하지 않음).
- **SQL Server 계획기를 모델 플러그인에 추가했다.** DBeaver CE의 `ext.mssql`에는 계획기가 없다. UI 번들에서 SQL을 실행하지 않는다는
  아키텍처 규칙(AGENTS-Architecture.md)에 따라 Swing 번들이 아니라 `ext.mssql`에 Chromite 패키지로 넣고, 다른 DB와 같이 `getAdapter`로 노출했다.
  SWT 편집기에서도 SQL Server 계획을 볼 수 있게 된다.
- **예상 계획(SQL Server)**: `SET SHOWPLAN_XML ON` → 문장 실행(서버는 실행하지 않고 계획 XML 한 행을 돌려줌) → `SET SHOWPLAN_XML OFF`(오류가 나도 실행).
  켜는 문장이 취소돼도 끈다(작업 855): 취소는 답을 기다리는 동안 가므로 서버는 이미 켰을 수 있다. 전에는 그 세션의 다음 문장이 모두 실행되지 않고 계획 XML만 돌려줬다.
  실제 계획의 `STATISTICS XML`도 같다. 켜는 동안 Stop을 누르면 켜진 채 남아, 그 창의 다음 실행마다 계획 XML 결과 집합이 하나씩 더 붙었다.
  SET 문은 일괄 처리에 혼자 있어야 해서 따로 실행한다. 비용 %는 연산자 자신의 비용(하위 트리 비용 - 자식 하위 트리 비용) / 문장 비용으로,
  SQL Server 계획 도구의 "Cost: N %"와 같은 정의다. 문장 행의 %는 일괄 처리 대비다. `GO` 배치 하나는 계획 하나이고 그 아래에 문장마다
  SELECT 등의 문장 노드가 있다(머리말의 문장 수는 문장 노드 수).
- **실제 계획은 문장을 한 번만 실행하면서 받는다(SSMS와 같음).** 어댑터 `SQLActualPlanProvider`가 있는 연결(SQL Server, Oracle, Altibase)만
  토글을 켤 수 있다. 편집기는 실행 직전에 창의 실행 문맥(같은 JDBC 연결)에서 `startRun`으로 켜고, 실행 Job이 끝나면(오류·취소 포함) `finish`로 되돌린다.
  `DBCQueryPlanner`는 "계획만 따로 구하기" API라 이 방식을 나타낼 수 없어서 어댑터를 따로 만들었다. DB별로 계획을 받는 때가 다르다
  (아래 "실제 계획 토글을 Altibase·Oracle로").
  - SQL Server: `SET STATISTICS XML ON` / `OFF`. 서버가 문장마다 계획 XML 결과 집합을 하나 더 돌려준다. 엔진은 열 정보를 `fetchStart`에서야 알려 주므로
    `ActualPlanReceiver`가 먼저 받아 열 이름이 `Microsoft SQL Server 2005 XML Showplan`이면 원래 값(XML 전체)을 읽어 계획으로, 아니면 결과 표 수신기에
    그대로 넘긴다. 계획마다 "Query N" 행의 글자는 계획 XML의 `StatementText`(배치 전체가 아니라 그 문장)이고, 계획 결과 집합은 Messages의 행 수에 넣지 않는다.
  - 어댑터가 없는 연결(PostgreSQL, MySQL/MariaDB 등): 토글이 꺼지고 도구 설명이 이유를 말한다. 처음에는 실행이 끝난 뒤 성공한 읽기 SELECT를 계획기의
    `ANALYZE`(PostgreSQL `EXPLAIN (ANALYZE)`)로 **다시 실행**해 보였는데, 2026-11-08 사용자 결정으로 지웠다(문장을 두 번 실행하는 실제 계획은 따로 설계).
- **탭 배치**: 메인 창의 Results / Messages 옆에 Execution plan 탭을 늘 둔다(SQL Server 도구는 계획이 있을 때만 탭을 보이지만,
  탭을 넣고 빼면 `MainFrame`의 탭 번호 처리가 늘어 다른 작업과 겹치기 쉬워 고정 탭으로 했다). 쿼리 창마다 마지막으로 본 탭을 기억한다.
  Ctrl+L은 계획 탭을 앞으로 가져오고, 실제 계획은 결과를 먼저 보인다(계획 탭은 눌러서 본다).
- **그래픽 계획 도면은 처음에 미뤘다가 2026-11-07에 더했다**(아래 "실행 계획 세 보기").
- **열 너비는 내용에 맞춘다.** 처음에는 모든 열을 고정 비율(연산 320, 나머지 110)로 보기 안에 밀어 넣어(`AUTO_RESIZE_SUBSEQUENT_COLUMNS`)
  속성 열이 많은 SQL Server 계획에서 연산 이름이 잘렸다. 계획이 들어올 때 머리글과 보이는 행을 표의 렌더러로 재어(들여쓰기 포함) 맞추고
  (연산 열 200~700px, 속성 열 60~360px, SWT `PlanNodesTree`의 상위 `ObjectListControl.java:520-541`이 내용을 채운 뒤 열을 다시 맞추는 것과 같은 의도),
  열이 보기보다 좁으면 보기를 채우고 넓으면 가로로 스크롤한다(`getScrollableTracksViewportWidth`). 연산 열은 계획 노드만 잰다:
  "Query N" 행은 SQL 글이라 길고, 전체는 오른쪽 상세 표에 보인다.

### PostgreSQL 예상 계획 옵션 (2026-12-15, 앱 변경 380)

사용자 결정(2026-12-15, D53): SWT 계획기 설정 대화상자(`PostgreExplainPlanConfigurator`)의 EXPLAIN 옵션 가운데 문장을 실행하지 않는 것만
옮긴다. 문장을 실행하는 ANALYZE와, ANALYZE가 있어야 하는 WAL·TIMING은 두지 않는다(2026-11-08 결정: 예상 계획은 문장을 실행하지 않는다).

- **자리:** 계획 탭의 작은 도구 막대(보기 전환, 확대·축소와 같은 줄)의 **Options** 단추. 누르면 확인란 메뉴가 열린다. 쿼리 창의 연결이
  옵션을 줄 때만 보인다: 연결할 때·창의 연결을 바꿀 때·예상 계획을 만들 때 `SqlPlanExplainer.getOptions`로 다시 정한다(연결이 끊기면 숨음).
  보기 전환처럼 탭 자체의 고르기라 따로 대화상자를 두지 않았다.
- **옵션과 버전:** 옵션 이름은 SQL 낱말 그대로 보인다(번역하지 않음). 서버가 ANALYZE 없이 받는 버전에서만 보인다(PostgreSQL 문서의 EXPLAIN).

  | 옵션 | 기본값 | 보이는 서버 | 계획에 더해지는 것 |
  |---|---|---|---|
  | VERBOSE | 끔 | 9.0 이상 | 노드의 출력 열(`Output`), 이름의 스키마 |
  | COSTS | 켬 | 9.0 이상 | 끄면 `COSTS FALSE`(비용·행 추정이 빠짐) |
  | SETTINGS | 끔 | 12 이상 | 기본값과 다른 계획 설정(`Settings`) |
  | SUMMARY | 끔 | 10 이상 | 계획 시간(`Planning-Time`) |
  | BUFFERS | 끔 | 13 이상(그 전에는 ANALYZE가 있어야 함) | 계획하며 읽은 버퍼(`Planning`) |

  XML 계획이 없는 PostgreSQL 계열 서버(서버 종류의 `supportsExplainPlanXML`이 거짓: 9.0 전 PostgreSQL, CockroachDB, 12 전 Greenplum 등.
  모델이 옛 `EXPLAIN` 문법을 써서 옵션을 넣을 곳이 없다)와 다른 DB에는 단추가 없다. PostgreSQL 계열 서버는 보고한 서버 버전으로 옵션을 고른다.
- **값:** 사용자 설정 `plan.postgresql.<옵션>`(계획 보기 `plan.view`와 같은 저장소). 기본값이 서버의 기본값이라 아무것도 고치지 않으면
  예전과 같은 `EXPLAIN (FORMAT XML) <문장>`을 보낸다. 값은 다음 예상 계획부터 쓰이고, 이미 보이는 계획은 바꾸지 않는다.
- **문장:** 모델(`PostgreExecutionPlan.getPlanQueryString`)이 계획기 설정의 값으로 EXPLAIN을 만든다(SWT 대화상자와 같은 매개 변수
  `PostgreQueryPlaner.PARAM_*`). UI는 값만 넣는다. ANALYZE 값은 넣지 않으므로 모델이 TIMING도 붙이지 않는다. 트랜잭션 처리(계획기의 트랜잭션이면
  롤백, 사용자의 트랜잭션이면 저장점까지)는 그대로다.
- 그래픽·트리 보기는 `Plan` 노드만 그리므로 SETTINGS·SUMMARY·BUFFERS의 계획 바깥 값은 원본 보기(서버가 준 XML)에 보인다.

#### 확인 (2026-12-15, 이 브랜치 빌드, 사설 작업 공간·설정·데이터 폴더, 앱 안 테스트 에이전트, 영어·한국어·150 %, PostgreSQL 17, 시험용 데이터베이스 `chr_380`)

| 확인 | 결과 |
|---|---|
| 기본값(아무것도 안 고침)으로 보낸 문장 | `EXPLAIN (FORMAT XML) SELECT …`(전과 같음) |
| COSTS 끔 | `EXPLAIN (FORMAT XML,COSTS FALSE) …`, 계획에 `Total-Cost` 없음. 설정에 남고 다시 켜면 기본값으로 |
| VERBOSE·SETTINGS·SUMMARY·BUFFERS 켬 | `EXPLAIN (FORMAT XML,VERBOSE,SETTINGS,SUMMARY,BUFFERS) …`, 계획에 `Output`·`Settings`·`Planning-Time`·`Planning` 있음, `Actual-Rows` 없음 |
| 모든 옵션으로 `DELETE`·`UPDATE`·`INSERT … SELECT` 계획 | 다른 세션에서 본 행(개수, 글자 수 합, 최대 키)이 전후 같음(1000 / 32000 / 1000) |
| 모든 옵션을 다시 끔 | `EXPLAIN (FORMAT XML) …` |
| 연결 끊음 / 다시 연결 | Options 단추 숨음 / 보임 |
| 한국어 | 단추 "옵션", 메뉴의 옵션 이름은 SQL 낱말 그대로 |

### 계획 파일 저장과 불러오기 (2026-12-15, 앱 변경 410)

- **목적:** SWT의 계획 불러오기(`load.plan`)를 옮긴다. 저장한 계획을 다른 때·다른 사람이 계획 탭에서 다시 본다.
- **형식:** 계획 파일(`.dbplan`)은 SWT와 같은 모델의 계획 직렬화(`DBCQueryPlannerSerializable`)다. JSON에 형식 버전, 서명(드라이버 이름), 날짜, 문장, 노드 트리를 쓴다.
  원본 보기가 저장하는 서버 원문(showplan XML, `EXPLAIN` XML·JSON, `DBMS_XPLAN` 글자)은 이 형식이 아니어서 불러오기가 읽지 못한다(모델의 읽기는 직렬화 JSON만 안다).
  그래서 원본 보기의 다른 이름으로 저장에 두 번째 형식 "Chromite 계획(*.dbplan)"을 두었다. 기본 형식은 그대로 서버 원문이고, 원문이 없는 계획(불러온 계획)은 계획 파일로만 저장한다.
  형식을 바꾸면 파일 이름의 확장자도 따라 바뀐다.
- **되는 연결:** 계획기가 직렬화를 구현한 연결(PostgreSQL, Oracle, MySQL·MariaDB, Altibase, Exasol, OceanBase, Ocient). SQL Server 계획기는 구현하지 않아
  SQL Server 계획은 계획 파일로 저장하는 형식이 없고, 불러오기는 상태 줄에 "이 연결의 실행 계획은 파일에서 불러올 수 없습니다"를 보인다(계획 탭은 그대로).
  계획 파일로 저장하는 것은 예상 계획뿐이다(SWT도 예상 계획 보기에서 저장했다). 실제 계획은 원문만 저장한다.
- **불러오기:** Query > Load Execution Plan… 또는 계획 탭 도구 막대의 열기 단추. 실행 중이거나 계획을 만드는 중이면 꺼진다(예상 계획과 같은 조건).
  - 창에 연결이 없으면 예상 계획처럼 연결을 먼저 고르고, 연결이 끊겨 있으면 연결한다. 모델의 읽기가 파일의 서명을 연결된 데이터 소스의 드라이버 이름과 비교하므로
    연결된 데이터 소스가 있어야 한다. 연결 말고는 서버에 아무것도 보내지 않는다(문장·EXPLAIN 없음).
  - 파일 고르기는 "Chromite 계획(*.dbplan)" 거르개와 모든 파일이다. 읽기는 작업 스레드에서 한다.
  - 읽으면 계획 탭을 비우고 그 계획 하나를 예상 계획으로 보이며(세 보기, 문장은 파일의 문장), 계획 탭을 앞으로 가져온다. 불러온 계획도 다시 계획 파일로 저장할 수 있다.
  - 계획 파일이 아니거나 다른 드라이버의 계획이거나 읽지 못하면 오류 대화상자("이 연결의 실행 계획으로 파일을 불러오지 못했습니다", 세부 정보는 접힘)이고 계획 탭은 그대로다.
- **불러온 계획 = 예상 계획:** 불러온 계획의 트리 보기 행(모든 열)과 노드 세부 정보는 같은 문장의 예상 계획과 같다(PostgreSQL, Oracle, MariaDB, Altibase에서 조인 계획을
  저장·불러오기 전후로 비교). 파일 형식에 없어 불러온 계획에 없는 것은 다음뿐이다.
  - 서버 원문: 원본 보기에 보일 서버의 계획 원문(`EXPLAIN` XML·JSON, `DBMS_XPLAN` 글자)은 파일에 없다. 불러온 계획은 원본 보기가 비고, 다시 저장하면 계획 파일로만 저장한다.
  - 실제 계획: 파일은 예상 계획만 담는다(위 "되는 연결").
  - PostgreSQL 노드 세부 정보의 속성 순서: 값은 같지만 PostgreSQL 계획기의 읽기(`PostgrePlanNodeExternal`)가 속성을 순서 없는 맵에 담아 순서가 바뀐다.
    파일에는 순서대로 있다(PostgreSQL 묶음은 이 변경의 범위 밖이라 고치지 않았다).
- **모델 읽기 수정(앱 변경 410):** 처음에는 Oracle, MySQL·MariaDB, Altibase의 불러온 계획이 틀렸다. 원인과 수정:
  - `AbstractExecutionPlanSerializer.getNodeAttributes`가 JSON 값(`JsonElement`)을 그대로 넘겨, 읽는 쪽(`JSONUtils.getString`은 `toString`)에서 글자에 따옴표가 붙고
    (`"SELECT STATEMENT"`) 글자로 저장된 수(MySQL 비용)는 NaN이 되었다. 이제 글자·수·참거짓은 Java 값으로, 배열·객체는 JSON 그대로 넘기고, 파일의 순서를 지킨다.
    이 메서드를 쓰는 읽기: Oracle(`OraclePlanNode`), MySQL 평문·JSON(`MySQLPlanAnalyser`), Altibase(`AltibasePlanNode`), Exasol(`ExasolPlanNode`, 글자 따옴표가 없어짐,
    시험 서버가 없어 실행하지 못함). OceanBase·Ocient는 `getNodeAttributesAsStrings`를 써서 바뀌지 않는다. PostgreSQL은 이 메서드를 쓰지 않는다.
  - MySQL·MariaDB JSON 노드는 읽을 때 노드 종류(`type`)를 받지 못해 연산 이름이 비었다. 읽기가 종류를 생성자에 넘긴다(`MySQLPlanNodeJSON`).
  - Oracle은 쓰는 쪽이 표시용 연산(연산과 옵션, `TABLE ACCESS (FULL)`)을 `operation`으로 저장해 불러오면 옵션이 두 번 붙었다(`TABLE ACCESS (FULL) (FULL)`).
    이미 저장된 파일도 그 형식이라 읽는 쪽(`OraclePlanNode`)이 끝에 붙은 옵션을 뗀다.
- **SWT와 다른 점:** SWT는 계획 보기의 단추와 저장 단추가 따로였다. Swing은 저장을 원본 보기의 다른 이름으로 저장에 합쳤다(저장 단추가 둘이 되지 않게).

### 실행 계획 세 보기 (2026-11-07)

사용자 결정: 계획 탭에 세 보기를 두고 탭 자체의 작은 도구 막대에 있는 분할 단추로 바꾼다.

| 보기 | 내용 |
|---|---|
| **그래픽** (기본) | SQL Server 계획 도구 같은 연산자 그림. 데이터는 오른쪽(잎)에서 왼쪽(뿌리 SELECT)으로 흐르고, 화살표 굵기는 행 수, 상자는 아이콘·연산·개체·비용 % |
| **트리** | 기존 트리 표(위 설명 그대로) |
| **원본** | 서버가 돌려준 계획 글자 그대로(읽기 전용, 고정폭, XML·JSON 구문 색), 복사, 다른 이름으로 저장 |

- **배치(도구 막대):** `[그래픽 | 트리 | 원본]` 분할 단추(둥근 테두리 안 토글 단추 셋, FlatLaf에 분할 단추 형식이 없어 `ExecutionPlanView.SegmentedPanel`이 테두리를 그림),
  그다음에 보이는 보기의 도구(그래픽: 축소·배율(누르면 100%)·확대·창에 맞추기, 원본: 계획 목록·복사·다른 이름으로 저장), 오른쪽에 기존 머리말 글자
  ("예상 실행 계획 - 문 N개"). 그래픽·트리는 오른쪽 속성 표를 함께 쓰고, 원본은 탭 전체를 쓴다.
- **마지막 보기 기억:** 고른 보기를 이 번들의 사용자 설정 `plan.view`(`GRAPHICAL`·`TREE`·`RAW`)에 저장하고 새 쿼리 창의 계획 탭도 그 보기로 연다.
- **선택 연동:** 그림에서 상자를 누르면 트리의 같은 노드 행을 고르고(접힌 가지 안이면 속성만 보임), 트리에서 행을 고르면 그림의 상자도 선택된다.
  그래서 "상자를 누르면 오른쪽 속성 표에 전체 속성"이 트리 보기와 같은 코드(`showDetails`)로 된다. 문장 머리말을 누르면 문장 속성(문, 계획 쿼리, 예상/실제)이 보인다. 한 번에 계획한 일괄 처리(SQL Server는 스크립트 전체가 계획 하나이고 그 안에 문장 노드가 여럿)는
  머리말이 그 문장 노드를 고른다(모두 같은 계획을 고르면 모든 머리말이 함께 선택되어 보였다).
- **SQL 편집기는 바꾸지 않았다.** `SqlEditorPanel`은 `ExecutionPlanView`의 `clear`·`addEntry`·`getComponent`만 쓰므로 세 보기는 이 클래스 안에서 끝난다.
  `MainFrame`도 그대로다(탭에 끼우는 컴포넌트가 같음).

#### 그래픽 보기

- **라이브러리 없이 직접 배치한다.** 계획은 트리라서 배치가 간단하다: 깊이가 열(뿌리 문장이 왼쪽 첫 열), 부모는 첫 자식과 같은 줄, 다음 자식은 앞 자식의
  하위 트리 아래 줄부터. SQL Server 계획 도구와 같은 모양이고 선이 겹치지 않는다. JGraphX(BSD, 약 1.5MB, 개발 중단)나 JUNG 같은 그래프 라이브러리는
  일반 그래프 배치를 위한 것이라 이 트리에는 과하고, 테마 색·확대·도구 설명을 다시 맞춰야 해서 쓰지 않았다.
- **모델과 그림을 나눴다.** `PlanDiagramView`는 `PlanDiagram`(문장, 연산자 상자: 글자, 아이콘 id, 비용 %, 예상·실제 행, 경고, 도구 설명 줄)만 그리고,
  DB별 해석은 `PlanDiagramBuilder` 한곳에 있다. 새 DB를 지원할 때 그림 코드는 바뀌지 않는다.
- **상자:** 폭 168, 연산자 아이콘 32(16px 아이콘을 두 배로, 아이콘 팩·테마를 따름), 연산 이름(굵게), 개체(SQL Server는 DB·스키마를 뺀 `[테이블].[인덱스] [별칭]`,
  개체가 없는 조인은 논리 연산 `(Inner Join)`), `비용: N%`, 행(예상 계획 `N행`, 실제 계획 `실제 / 예상 (비율)`). 글자가 넘치면 …로 자르고 전체는 도구 설명과 속성 표에 있다.
- **비싼 연산자:** 문장 안에서 연산자 비용 %가 가장 큰 상자(1% 이상)는 오류 색(`Chromite.status.error`) 2px 테두리와 옅은 오류 색 바탕, 비용 글자도 오류 색 굵게.
  그 밖에 25% 이상인 상자는 경고 색 테두리.
- **경고 배지:** 서버가 계획에 적은 경고가 있으면 아이콘 오른쪽 아래에 경고 아이콘(`warning`)을 그리고, 도구 설명에 종류와 서버의 세부 내용을 보인다.
  - SQL Server(모델이 showplan에서 읽음, 아래 "모델 변경"): 암시적 변환(`PlanAffectingConvert`), 디스크 넘침(`SpillToTempDb`, `Sort/Hash/ExchangeSpillDetails`),
    조인 조건자 없음(`NoJoinPredicate`), 통계 없는 열(`ColumnsWithNoStatistics`), 메모리 부여(`MemoryGrantWarning`), 누락 인덱스(`MissingIndexes`), 그 밖의 경고 요소.
    문장 단위 경고(암시적 변환, 메모리 부여, 누락 인덱스)는 뿌리 SELECT 상자에 붙는다. 누락 인덱스는 문장 머리말에도 성공 색으로
    `누락 인덱스(영향 94): CREATE NONCLUSTERED INDEX … ON [dbo].[t] ([status], [amount])`를 보인다.
  - PostgreSQL(계획 속성으로 판단): 디스크 정렬(`Sort-Space-Type` = Disk), 해시 일괄 처리 증가(`Hash-Batches` &gt; 1), 해시 집계 디스크 사용(`Disk-Usage` &gt; 0).
    PostgreSQL 계획에는 암시적 변환·누락 인덱스 보고가 없다.
- **예상과 실제:** 실제 계획에서 상자의 행 줄은 `실제 / 예상 (비율)`이다. 두 값은 모두 "모든 실행" 합계다(SQL Server: 1회 예상 행 × 예상 실행 수
  (`1 + EstimateRebinds + EstimateRewinds`)와 스레드 합계 실제 행, PostgreSQL: 루프 1회 값 × `Actual-Loops`). 큰 값이 작은 값(1 이상)의 10배 이상이고
  차이가 100행 이상이면 행 줄을 경고 색 굵게 그리고 도구 설명에 "예상이 N배 어긋났습니다"를 더한다(몇 행짜리 차이는 표시하지 않음).
- **화살표:** 자식 상자 왼쪽에서 부모 상자 오른쪽으로(데이터 흐름 방향, 머리는 부모 쪽). 굵기는 그 연산자가 넘기는 행 수(실제 계획이면 실제, 아니면 예상)를
  문장 안 최대 행 수에 대한 로그 비율로 1~10px. 행 수 그대로 비례시키면 몇 행짜리 화살표는 보이지 않고 큰 화살표는 상자를 덮는다. 화살표에 마우스를 올리면 행 수가 보인다.
  자식이 여럿이면 부모에 들어가는 높이를 7px씩 내려 선이 합쳐지지 않게 한다.
- **여러 문장:** 문장마다 그림 하나를 위아래로 쌓고, 머리말은 트리와 같은 번호로 `쿼리 N: 쿼리 비용(일괄 처리 기준): X%`와 문장 첫 줄이다.
  일괄 처리 기준 비용은 탭의 모든 문장 비용(SQL Server 문장 하위 트리 비용, PostgreSQL 뿌리 Total-Cost, 그 밖은 뿌리 비용)의 합에 대한 비율이다.
  계획을 만들지 못한 문장은 머리말 아래에 오류 색으로 `계획 없음: 오류`를 보인다.
- **확대·이동:** 도구 막대 단추, Ctrl+휠(마우스 아래 점 고정), Ctrl+= / Ctrl+- / Ctrl+0(그림에 포커스가 있을 때). 배율 10~300%. 휠은 스크롤, 빈 곳을 끌면 화면 이동
  (ER 다이어그램 `ErdCanvas`와 같은 조작). 창에 맞추기는 100%를 넘지 않는다.
- **도구 설명:** 연산, 논리 연산, 개체(전체 이름), 연산자 비용, 예상 행(모든 실행), 실제 행, 하위 트리 비용, 실행 횟수, 시간, 조건자, 경고. 긴 값은 줄을 나누고 600자에서 자른다.
- **색:** 모두 테마 키를 그릴 때마다 읽는다(캔버스 `Chromite.editorBackground`, 상자 바탕은 캔버스에 글자색 3.5%, 테두리 `Component.borderColor`, 선택
  `Table.selectionBackground` + `Component.focusedBorderColor`, 보조 글자 `Chromite.secondaryForeground`, 화살표는 캔버스와 글자색의 45% 섞음,
  상태 색 `Chromite.status.*`). 경고 노랑은 밝은 바탕에서 글자로 읽기 어려워 글자에 쓸 때는 글자색과 35% 섞는다. 그래서 라이트·다크 전환 뒤 다시 그리기만 하면 된다.
- **아이콘:** 생성기(`gen_ui_icons.py`)에 연산자 17개를 더했다. 데이터 객체는 중립색, 동작은 파랑, 데이터 변경은 표 위 배지(삽입 초록 +, 수정 파랑 연필, 삭제 빨강 ×).
  `plan-select`(문), `plan-scan`, `plan-seek`, `plan-lookup`(키), `plan-join-nested`, `plan-join-hash`(#), `plan-join-merge`, `plan-sort`, `plan-aggregate`(Σ),
  `plan-filter`, `plan-compute`(=), `plan-top`, `plan-parallelism`, `plan-insert`, `plan-update`, `plan-delete`, `plan-operator`(그 밖).
  연산 이름의 낱말로 고른다(`PlanDiagramBuilder.classify`): DB마다 같은 연산의 이름이 달라(`Clustered Index Seek` / `Index Scan`+`Index-Cond` / `INDEX RANGE SCAN` /
  MySQL `access_type` ref) 공통 종류(`DBCPlanNodeKind`)로는 Seek·Scan·Lookup을 나누지 못한다. 순서가 중요하다: 해시로 하는 집계는 집계, 병렬 스캔은 스캔.
  이름에 읽는 방법이 없는 DB는 모델이 따로 둔 값을 낱말로 바꿔 넘긴다(PostgreSQL `Index-Cond`, MySQL `access_type`, Altibase 계열 노드의 옵션, 아래
  "Altibase 계열 계획의 연산자 아이콘").

#### 원본 보기

- 계획 모델이 남긴 원문(`DBCPlan.getPlanSourceData`)을 바꾸지 않고 보인다. 서식을 다시 맞추지 않으므로 SQL Server showplan XML은 한 줄이고,
  2,000자보다 긴 줄이 있으면 화면에서만 줄을 접는다(복사·저장은 원문 그대로). 구문 색은 RSyntaxTextArea가 아는 XML·JSON, 테마와 고정폭 글꼴은 값 패널과 같이
  SQL 편집기 테마 파일과 `monospaced.font`다.
- 계획이 여럿이면(실제 계획은 문장마다 XML 하나) 도구 막대에 `쿼리 N` 목록이 보인다. 계획이 더 들어와도 보던 항목을 유지한다.
- 다른 이름으로 저장: 형식에 맞는 확장자 하나(SQL Server showplan `.sqlplan`, 그 밖의 XML `.xml`, JSON `.json`, 글자 `.txt`), UTF-8. 파일이 있으면 바꿀지 묻는다.
- DB별 원문(모델이 실제로 남기는 것, 확인한 코드):

| DB | 원문 | 모델 |
|---|---|---|
| SQL Server | showplan XML(예상 `SHOWPLAN_XML`, 실제 `STATISTICS XML`) | `SQLServerExecutionPlan.getPlanSourceData` (원래도 남김) |
| PostgreSQL | `EXPLAIN (FORMAT XML …)` 결과 XML. DBeaver 계획기가 XML 형식으로 요청하므로 JSON이 아니라 XML이다(서버가 돌려준 그대로) | `PostgreExecutionPlan.planText` (원래도 남김) |
| MySQL / MariaDB | `EXPLAIN FORMAT=JSON` 결과 JSON(예전 서버는 `EXPLAIN EXTENDED` 결과 집합 → 열 맞춘 표 글자) | `MySQLPlanJSON.jsonPlan`, `MySQLPlanClassic.rawResultSet` (원래도 남김) |
| Oracle | `DBMS_XPLAN.DISPLAY(plan_table, statement_id, 'TYPICAL')` 글자. 읽지 못하면(권한 등) PLAN_TABLE 행 표 글자 | **모델 변경**: 원래는 PLAN_TABLE 행(`CachedResultSet`)만 남아 Oracle 사용자가 읽는 형태가 아니었다 |

#### 계획을 만들지 못한 문장

계획기가 오류로 끝난 문장(서버가 EXPLAIN을 거절, 계획기가 예외를 던짐, 보내기 전에 거절 — 예: Exasol·HANA의 "Commit or roll back first: the plan
would end the open transaction.")은 `ExecutionPlanView.Entry`에 계획 없이 오류 글(`ErrorText.describe`)만 들고 온다. 세 보기는 모두 그 같은 오류 글을 보인다.

| 보기 | 보이는 것 |
|---|---|
| 그래픽 | 문장 머리말 아래 오류 색 `No plan: 오류`(`PlanDiagramBuilder`, 한 줄. 1,200px(배율 100% 기준)보다 길면 …로 자름, 그림은 가로로 스크롤) |
| 트리 | 문장 줄 `Query N: 문장 첫 줄 - 오류`(오류 색, 한 줄. 열은 700px(배율 100% 기준)까지 넓어짐) |
| 원본 | 가운데에 그래픽과 같은 `No plan: 오류`. 줄을 바꾸는 안내(`WrappingNote`, 값 패널의 메시지와 같은 배치)라 탭이 좁아도 끝까지 보인다 |
| 상세 표(그래픽·트리 오른쪽) | `Error` 행의 값이 열 폭에서 줄을 바꾸고 행이 그 줄 수만큼 높아진다(`WrappingNote.MessageArea`). 다른 행은 전처럼 한 줄과 도구 설명 |

- 원본 보기의 "The server returned no plan text for this statement."(`plan_raw_none`)는 계획이 왔는데 원문이 비었을 때(또는 원문을 읽지 못했을 때)만이다.
  전에는 계획기가 실패한 문장에도 이 글을 보였다: `PlanRawView.createSource`가 항목의 계획만 받아 계획이 없으면 원문 없음으로 두었고 오류는 버렸다.
- 그래픽 글과 트리 줄은 한 줄이라 긴 오류는 잘릴 수 있다. 온전한 글을 읽는 곳은 상세 표의 `Error` 행이다(문장 줄이 처음에 선택되어 있어 계획 탭을 열면 바로 보인다).
  상세 표의 행 높이는 값 열 폭이 바뀔 때(창·분할선·열 경계)와 테마가 행 높이를 다시 정할 때 다시 잰다(`ExecutionPlanView.fitWrappedRow`).
- 탭 머리 글(도구 막대 오른쪽의 한 줄 라벨: 계획 수, 계획을 만들기 전에 실패한 까닭 — 연결 안 됨, 계획기 없음, 실제 계획을 포함하지 못한 까닭)은
  한 줄 그대로다. 좁은 탭에서는 보기 전환 단추와 보기 도구가 도구 막대 폭을 다 써서 머리 글이 놓일 자리가 없다. 계획기가 문장을 실패한 경우(위 표)의
  오류는 이 글에 나오지 않는다.
- 실제 계획(`ActualPlanReceiver`, `SqlEditorPanel`의 실제 계획 받기)의 실패 항목도 같은 `Entry`라 같은 표시다.

#### 보이지 못하는 계획 (2026-12-21, 결함 645)

계획기는 계획을 돌려주었지만 세 보기가 그 노드를 읽지 못하는 경우다. 세 보기는 EDT에서 노드를 읽는다(`ExecutionPlanView.addEntry`의
`collectColumns`·`collectClasses`, 트리 행과 열 너비를 재는 표 렌더러, `PlanDiagramBuilder`, `PlanRawView`).

- 전: 노드 게터가 예외를 던지거나 모델이 약속한 값이 null이면(`getNodeKind()`가 null, 속성 맵이 null인 PostgreSQL 노드, `getNested()` 안의 null,
  뿌리 목록의 null) 예외가 EDT로 나가 `addEntry`가 중간에 멈췄다. 탭은 "Making the estimated plan"에 머물러 비었거나, 트리만 반쯤 그려지고 그래픽·원본은
  비었다. 오류는 디버그 로그에만 남았다. 고른 노드의 상세 표만 읽는 값(설명, 속성 목록)을 읽지 못하면 상세 표가 앞 노드의 값에 머물렀다.
- 같은 꼴의 다른 원인: `clear`가 속성 열 목록만 비우고 표에는 알리지 않았다. 다음 계획의 노드 클래스에 속성 열이 없으면 빈 목록이 같다고 보아 표의 열이
  그대로 남았고, 표가 없는 열을 읽다(`getValue`, ArrayIndexOutOfBoundsException) 멈췄다. 쿼리 창이 속성 열이 있는 계획(PostgreSQL, SQL Server) 다음에
  보기용 속성(`@Property(viewable = true)`, 노드 종류 말고)이 없는 노드만 있는 계획을 보일 때다. 이 저장소의 계획 노드 클래스에는 그런 것이 없어(검색으로
  확인) 가짜 노드로만 보았다.
- 지금:
  - `addEntry`가 세 보기를 만들다 예외가 나면 그 문장을 계획기가 실패한 문장과 같이 보인다(위 "계획을 만들지 못한 문장": 계획 없는 `Entry`와
    `ErrorText.describe` 글, 트리 문장 줄 끝, 그래픽 `No plan: 오류`, 원본 같은 글, 상세 표 Error 행, 머리 글 "1 without a plan"). 앞에 보인 계획은 그대로다.
    예외의 스택은 디버그 로그에 남는다. 예상 계획, 실제 계획, 불러온 계획 파일이 모두 `addEntry`를 지나므로 같다.
  - 노드 목록의 null은 노드가 없는 것으로 보고 건너뛴다. 세 보기가 모델의 `DBCPlanUtils`(`getRootNodes`, `getChildNodes`)로 같은 목록을 읽는다.
    계획 파일 쓰기와 Agent 실행 계획도 같은 것을 쓴다(결함 646·647). 모델은 `getNested()`가 null일 수
    있다고만 하고 목록 안의 null은 막지 않는다. null 하나가 나머지 계획을 가리지 않게 했다. 뿌리가 모두 null이면 노드 없는 계획과 같이 문장 줄만 보인다.
  - 고른 노드의 상세 값을 읽다 예외가 나면 읽은 값 다음에 Error 행(줄을 바꾸는 행)이 보인다.
  - `clear`가 속성 열을 비울 때 표에도 알린다.
  - 계획 파일 저장(원본 보기의 다른 이름으로 저장, `.dbplan`)은 계획기가 다 쓴 뒤에 파일을 쓴다. 계획기의 직렬화(`AbstractExecutionPlanSerializer`,
    모델)도 노드 목록의 null을 건너뛰므로 계획 보기가 보이는 null 자식·뿌리의 계획은 저장된다(결함 646). 직렬화가 노드를 읽지 못하면(게터의 예외)
    오류 창이 "The file could not be saved."와 "The execution plan has a node that can't be read"를 보이고, 전에 남던 0바이트 파일은 생기지 않는다
    ([model-fixes.md](model-fixes.md) "계획 파일 쓰기와 Agent 실행 계획의 null 노드").
- NaN 비용·행 수는 예외가 아니다. 그래픽 상자에 "NaN rows"로 보이고 비용 %는 보이지 않는다(바꾸지 않음).
- 확인(이 브랜치 빌드, 사설 작업 공간·설정·데이터 폴더, 앱 안 테스트 에이전트, 영어·150 %): 쿼리 창의 예상 계획 흐름(`SqlPlanExplainer.explain`, 창의
  세션, `planView::addEntry`)에 위 노드를 가진 가짜 계획을 돌려주는 계획기를 넣었다. 고치기 전: 여덟 경우 모두 `addEntry`에서 EDT 예외, 탭이 비거나 반쯤
  그려짐(정상 노드만 있는 가짜 계획도 앞 PostgreSQL 계획 다음이라 열 예외). 고친 뒤: 정상·null 자식·null 뿌리·NaN은 계획이 보이고, null 종류·게터 예외·
  속성 맵이 null인 PostgreSQL 노드는 문장 줄의 오류, 설명 게터 예외는 그 노드의 상세 표 Error 행이다. PostgreSQL 17과 SQL Server 2022의 카탈로그
  질의 예상 계획은 고치기 전과 뒤의 트리·상세 표·그림이 같았다(그림 파일이 바이트까지 같음).

#### DB별 지원 범위

| DB | 그래픽 보기 | 원본 |
|---|---|---|
| SQL Server | 전체: 연산자 아이콘(Key Lookup 포함), 연산자 비용 %, 예상·실제 행(모든 실행), 어긋남 표시, 경고 배지 전부, 누락 인덱스 머리말, 일괄 처리 기준 문장 비용 | showplan XML |
| PostgreSQL | 전체: 비용 %(Total-Cost에서 자식 비용을 뺀 값), 예상·실제 행(× Actual-Loops), 어긋남 표시, 넘침 경고, 문장 상자(SQL 첫 단어) | EXPLAIN XML |
| MySQL / MariaDB | 공통 모델: JSON 노드 이름(`query_block`, `nested_loop`, `table`…), 개체 `테이블 (access_type)`, `access_type`으로 Seek/Scan 아이콘, 예상 행(`rows`/`rows_examined_per_scan`), 비용 %(공통 방식. 자기 비용이 없는 중간 노드는 0%, 하위 트리 비용은 자식 비용의 합 — 2026-11-07 모델 수정, [model-fixes.md](model-fixes.md)). 뿌리 `select`/`query_block`이 문장 상자. 실제 계획 없음(아래 "미룬 일") | JSON |
| Oracle | 공통 모델: 연산(옵션)(`TABLE ACCESS (FULL)`, `INDEX (RANGE SCAN)`…, 뿌리 `SELECT STATEMENT`가 문장 상자), 개체 `소유자.이름`, 비용 %(하위 트리 COST에서 자식 COST를 뺀 값), 예상 행(CARDINALITY). 적응 계획은 쓰는 행만(아래 "Oracle 적응 계획"). 실제 계획(2026-11-08): 실제 행(A-Rows), 예상 행 × Starts, 어긋남 표시, 실행 횟수, 시간 | 예상 DBMS_XPLAN.DISPLAY, 실제 DISPLAY_CURSOR(ALLSTATS LAST) 글자 |
| Altibase | 공통 모델: 계획 줄 이름(`PROJECT`, `SCAN`…), 아이콘과 개체는 노드의 옵션에서(읽는 방법, 조인 방법, `TABLE`·`INDEX`, 아래 "Altibase 계열 계획의 연산자 아이콘"). 실제 계획(2026-11-08)은 같은 모양이고 계획 글자의 ACCESS가 그 실행의 실제 접근 수(예상은 `??`) | 드라이버가 준 계획 글자 |
| 그 밖의 DB | 공통 모델(`DBCPlanNode` 이름·개체·조건, `DBCPlanCostNode` 비용·행). 아이콘은 연산 이름의 낱말로 | 모델이 남긴 원문 |

#### 모델 변경

- `SQLServerExecutionPlan`/`SQLServerPlanNode`(Chromite 파일): showplan의 경고(`RelOp/Warnings`, `QueryPlan/Warnings`), 누락 인덱스(`QueryPlan/MissingIndexes`),
  예상 실행 수(`EstimateRebinds`/`EstimateRewinds`)를 읽는다. 속성 표에 `예상 실행 횟수`, `경고`(서버가 쓴 요소 이름과 세부 내용), `누락 인덱스`(CREATE 문)가 더해진다
  (번들 지역화 `meta.*` 키, 영어·한국어). 키 조회는 XML에서 `PhysicalOp="Clustered Index Seek"`이고 `IndexScan Lookup="1"`로만 구별되므로
  연산 이름을 SQL Server 도구처럼 `Key Lookup`으로 바꿨다(트리 보기에도 같은 이름이 보인다).
- `ext.mssql` MANIFEST: Swing 번들이 SQL Server 계획 노드를 읽도록 `com.seizia.chromite.ext.mssql.model.plan`을 내보낸다(다른 DB의 계획 패키지는 원래 내보냄).
- `ext.altibase` MANIFEST(2026-12-21, 결함 637): 같은 까닭으로 `com.seizia.chromite.ext.altibase.model.plan`을 내보낸다. Swing 번들이 필요로 하는 DB의
  계획 패키지 가운데 이것만 내보내지 않았다.
- `OracleExecutionPlan`(DBeaver 파일, Chromite 수정 표시와 Javadoc): 계획 행을 읽은 뒤 같은 세션·같은 STATEMENT_ID로 `DBMS_XPLAN.DISPLAY` 글자를 읽어 원문으로 둔다.
  `getPlanSourceDataFormat`은 그 글자가 있으면 TEXT, 없으면 예전처럼 RESULT_SET이다. 이 값을 읽는 다른 코드는 없다(검색으로 확인: `getPlanSourceData` 호출은 원본 보기뿐).

#### Oracle 적응 계획 (2026-11-08, 후속 과제 #71)

- 증상: 적응 계획(adaptive plan)의 트리·그림에 쓰이지 않는 행이 함께 보였다. 예: `t1 JOIN t2 … WHERE t1.grp = 3 AND t1.val LIKE 'v1%'`의 PLAN_TABLE은 9행
  (`HASH JOIN` 아래 `NESTED LOOPS` ×2, `STATISTICS COLLECTOR`, `INDEX (RANGE SCAN)`, `TABLE ACCESS (BY INDEX ROWID)`, `TABLE ACCESS (FULL)` ×2)인데
  `DBMS_XPLAN.DISPLAY` 기본 출력(원본 보기)은 4행(`SELECT STATEMENT` → `HASH JOIN` → `T1`, `T2` 전체 읽기)이다. `+ADAPTIVE`로 보면 나머지 5행은 '-'(쓰지 않음)다.
- 원인: `OracleExecutionPlan.readPlanNodes`는 PLAN_TABLE의 모든 행을 PARENT_ID로 이었다. 어느 행을 쓰는지는 첫 계획 행(ID 1)의 `OTHER_XML` 안
  `<display_map>`에 있다: 행마다 `op`(PLAN_TABLE ID), `dis`(보이는 번호), `par`(보이는 부모의 번호), `skp`(1이면 쓰지 않음). 쓰는 행의 부모는 PARENT_ID가 아니라
  `par`일 수 있다(위 예에서 `T1`의 PARENT_ID는 `STATISTICS COLLECTOR`, 보이는 부모는 `HASH JOIN`).
- 고친 것: 계획 행을 다 읽은 뒤 `display_map`에 `skp="1"` 행이 있으면 그 행을 빼고 나머지를 `par`의 노드 아래로 다시 잇는다(`hideInactiveRows`,
  `OraclePlanNode.clearNested`·`linkToDisplayParent`). 문장 행(ID 0)은 맵에 없어 그대로다. 비용 합계(`updateCosts`)는 다시 이은 뒤에 한다.
  모델에서 거르므로 트리·그림 보기와 Chromite Agent의 계획 도구(`PlanTools`)가 같은 계획을 본다. 원본 보기(DBMS_XPLAN 글자)는 원래 쓰는 행만 보였다.
- 적응 계획이 아니거나 쓰지 않는 행이 없으면, 또는 `OTHER_XML`을 읽지 못하면 예전처럼 모든 행을 PARENT_ID로 잇는다.
- `EXPLAIN PLAN`의 적응 계획은 실행 전 기본 계획(옵티마이저가 처음 고른 쪽)이다. 실행 중 통계 수집기가 다른 조인으로 바꿀 수 있지만 그것은 실제 계획(V$SQL_PLAN)에서만 보인다.
  2026-11-08부터 실제 계획 토글이 커서 계획을 같은 코드로 거른다(커서의 display_map은 실행 중 고른 계획, 아래 "실제 계획 토글을 Altibase·Oracle로").
- 확인(2026-11-08, Oracle 23ai, 시험 스키마 `CHR_RESULTS_PLAN`의 t1 10,000행·t2 50,000행): 트리 `SELECT STATEMENT`(77) → `HASH JOIN`(77) → `TABLE ACCESS (FULL) T1`(9),
  `TABLE ACCESS (FULL) T2`(68). 그림은 `HASH JOIN` 0%·`T1` 12%·`T2` 88%. 적응 계획이 아닌 `WHERE id = 7`은 `TABLE ACCESS (BY INDEX ROWID)` → `INDEX (UNIQUE SCAN)` 그대로.
  같은 계획의 PLAN_TABLE 9행과 display_map은 `sqlplus`로 읽어 맞춰 보았다.

#### Altibase 계열 계획의 연산자 아이콘 (2026-12-21, 결함 637)

- 증상: Altibase 계열 연결의 그래픽 계획에서 모든 `SCAN`이 Scan 아이콘이었다(인덱스 범위 읽기도 Seek가 아님). 조인은 `MERGE-JOIN` 계열 말고는
  모두 기본 아이콘(`plan-operator`)이었고, 상자의 개체 줄은 연산 이름을 한 번 더 썼다.
- 원인: 그래픽 계획은 아이콘을 연산 이름의 낱말로 고르고(`classify`), Altibase 계열 노드의 연산 이름(`getNodeType`)과 노드 이름(`getNodeName`)은 모두
  `SCAN`, `JOIN` 같은 이름뿐이다. 읽는 방법과 조인 방법, 테이블과 인덱스는 노드의 옵션(`SCAN ( TABLE: T1, INDEX: T1_IDX, RANGE SCAN, … )`,
  `JOIN ( METHOD: HASH, … )`)에 있다. Swing 번들은 이 옵션을 읽을 수 없었다: `ext.altibase`가 계획 패키지를 내보내지 않았다.
  노드 종류(`DBCPlanNodeKind`, 결함 635)로는 고칠 수 없다. 인덱스 범위 읽기와 인덱스 전체 읽기가 모두 `INDEX_SCAN`이고, `RID SCAN`은 종류가 없다.
- 고친 것: `ext.altibase`가 계획 패키지를 내보내고(위 "모델 변경"), `PlanDiagramBuilder`가 MySQL `access_type`처럼 Altibase 계열 노드의 옵션을 읽는다.
  옵션은 쉼표로 나눈 항목이고 `이름: 값` 항목은 이름으로, 나머지(읽는 방법)는 그 글자로 본다.
  - `SCAN`: `RANGE SCAN`과 `RANGE SCAN DESC`는 Seek, `RID SCAN`은 Lookup, `FULL SCAN`(테이블 전체, 인덱스 전체, 파티션)은 Scan. 안내서(Altibase 7.3
    Performance Tuning Guide)의 SCAN 노드 항목이 적은 읽는 방법이 이 셋이다. 다른 연산의 옵션에 있는 `FULL SCAN`(예: `COUNT`)은 보지 않는다.
  - 조인(`METHOD`): `INDEX_NL`과 `ANTI`(완전 외부 조인의 anti outer nested loop)는 Nested Loops, `HASH`는 Hash Match, `MERGE`는 Merge Join.
    안내서의 계획 예시에 나오는 방법은 이 넷뿐이라 그 밖의 방법은 연산 이름의 낱말로 고른다(`MERGE-JOIN`은 그대로 Merge Join).
  - 개체 줄: `TABLE` 값(별칭 포함)과 `INDEX` 값, 둘 다 있으면 `EMPLOYEES E (EMP_IDX1)`. 둘 다 없으면 비운다(연산 이름을 되풀이하지 않음).
    도구 설명과 속성 표의 개체도 같은 값이다.
- 트리 보기, 계획 표의 행 바탕색(노드 종류), 저장한 계획 파일은 바뀌지 않는다.
- 확인(이 브랜치 빌드, 사설 작업 공간·설정·데이터 폴더, 앱 안 테스트 에이전트): Altibase 계열 서버가 없어, 안내서 형식의 계획 글 넷(인덱스 조인과 부질의,
  완전 외부 해시 조인, 왼쪽 외부 조인과 anti outer 조인, 병합 조인과 `RANGE SCAN DESC`·`RID SCAN`)을 `AltibasePlanBuilder`로 노드로 만들어 쿼리 창의
  계획 탭에 넣었다. 고치기 전: `SCAN` 10개가 모두 Scan, `JOIN`·`FULL-OUTER-JOIN`·`LEFT-OUTER-JOIN`·`ANTI-OUTER-JOIN`이 기본 아이콘, 개체 줄은 연산 이름.
  고친 뒤: 범위 읽기 4개 Seek, `RID SCAN` Lookup, 전체 읽기 5개 Scan, 조인은 Nested Loops 셋·Hash Match 하나, 개체 줄은 테이블과 인덱스.
  PostgreSQL 17과 SQL Server 2022의 예상 계획(시스템 카탈로그 조인과 정렬)은 고치기 전과 뒤의 상자 목록과 그림이 같았다(그림 파일이 바이트까지 같음).

### 실제 계획 토글을 Altibase·Oracle로 (2026-11-08)

사용자 결정: 실행 계획은 SSMS처럼 동작한다. 실제 계획은 사용자가 쿼리 창마다 켤 때만(기본 꺼짐) 실행 결과와 함께 보이고, 예상 계획(Ctrl+L)은 실행하지 않는다.
SQL Server에만 있던 토글을 Oracle과 Altibase로 넓혔다. 문장은 **한 번**, 창의 세션·트랜잭션에서 실행되고, 아무것도 암묵적으로 커밋·롤백하지 않으며,
바꾼 세션 설정은 문장이 실패해도 되돌린다.

#### 어댑터 모양

예전 `SQLActualPlanProvider`는 "켜는 SQL 목록, 끄는 SQL 목록, 계획 결과 집합 판별"이었다. Altibase는 드라이버 API로 켜야 하고, Oracle은 켜기 전 값을 읽어 두었다
되돌려야 해서 SQL 목록으로 나타낼 수 없다. 그래서 `startRun(session)`이 실행 단위 `Run`(켜기 전 값을 담음)을 돌려주고, `Run`에 계획을 받는 세 자리를 두었다.

| 자리 | 언제 | 쓰는 DB |
|---|---|---|
| `isPlanResultSet` / `parsePlan` | 결과 집합을 받을 때(`ActualPlanReceiver`) | SQL Server |
| `readOpenStatementPlan` | 문장이 오류 없이 끝나고 결과를 다 읽은 뒤, 닫기 전. 엔진 처리기의 새 훅 `afterStatementExecuted`(엔진 `SQLQueryExecuteJob.executeStatement`) | Altibase |
| `readStatementPlan` | 문장을 닫은 뒤, 문장 끝 이벤트(`onEndQuery`)의 맨 앞(서버 출력 읽기·스마트 커밋보다 먼저) | Oracle |
| `finish` | 실행 Job이 끝날 때(오류·취소 포함), 준비 중 예외로 Job이 시작하지 못했을 때, 한 번만 | 모두 |

켜기에 실패하면(권한 등) Messages에 이유를 쓰고 문장은 원래대로(계획 없이) 실행한다. 계획 탭에는 같은 이유가 보인다.
되돌리기에 실패하면 Messages에 오류로 알린다.

#### Oracle

- 세션 `ALTER SESSION SET STATISTICS_LEVEL = ALL`로 행 원천 통계를 모으고, 실행이 끝나면 켜기 전 값(`V$PARAMETER`는 이 세션의 값, 보통 TYPICAL)으로 되돌린다.
  이미 ALL이면 바꾸지 않는다. 켜기 전 값을 읽지 못하면 되돌릴 값을 모르므로 켜지 않는다. `ALTER SESSION`은 트랜잭션을 끝내지 않는다.
- Chromite Agent의 `getActualPlan`(`PlanTools`)은 `GATHER_PLAN_STATISTICS` 힌트와 표시 주석을 문장에 끼우고 V$SQL에서 그 주석으로 커서를 찾는다.
  쿼리 창에서는 쓰지 않았다: 사용자 문장 글자가 바뀌면 오류 위치(드라이버가 주는 글자 위치)가 어긋나고, 원본 보기에 힌트가 보이며, 사용자의 힌트와 합쳐야 한다.
  가져온 것은 같은 계획 행 뷰(`V$SQL_PLAN_STATISTICS_ALL`), `DISPLAY_CURSOR(sql_id, child, 'ALLSTATS LAST')` 글자, 권한 안내(`GRANT SELECT_CATALOG_ROLE`),
  DISPLAY_CURSOR가 권한 없음을 글자로 돌려주는 경우의 판별이다.
- 커서 찾기: 문장이 열려 있을 때 드라이버가 준 SQL_ID(`OracleStatement.getSqlId()`, ojdbc 23부터, 2026-11-12 "실제 계획 토글 점검")와, 문장을 닫은 직후
  같은 세션의 `V$SESSION.PREV_SQL_ID/PREV_CHILD_NUMBER`. PREV가 같은 SQL_ID면 그 자식 번호, 아니면 그 SQL_ID에서 가장 최근에 쓰인 자식이다. SQL_ID를 주지 않는
  옛 드라이버는 PREV만 쓴다. 커서를 닫아야 그 실행의 통계가 끝난다(200행만 가져온 SELECT도 A-Rows는 가져온 만큼). 그 사이 같은 세션에서 다른 문장이 돌았으면 엉뚱한 계획을 보이지 않도록, 커서 글자(`V$SQL.SQL_TEXT`, 앞 1,000자)가 실행한 글자와 같은지 본다
  (공백 차이, 드라이버가 `?`를 바꾼 `:1`은 같게 본다). 다르면 그 문장 항목에 이유를 보인다.
- 계획이 없는 문장(PL/SQL 블록, DDL, COMMIT 등)은 첫 낱말(앞 주석·괄호 다음, SELECT/WITH/INSERT/UPDATE/DELETE/MERGE)로 걸러 서버에 묻지 않는다.
- 계획 모델: `OracleExecutionPlan.readCursorPlan`이 커서 계획 행을 PLAN_TABLE과 같은 코드(`readNodes`)로 잇는다. 열 이름이 같고, 적응 계획 거르기(`hideInactiveRows`)도
  그대로 쓴다. 노드는 `OracleActualPlanNode`(마지막 실행의 Starts, A-Rows, A-Time(ms), Buffers(일관+현재 모드), Reads). 하위 클래스로 둔 이유는 트리 열이 노드
  클래스의 보이는 속성이라 예상 계획에 빈 열이 생기지 않게 하려는 것이다. 문장 행(ID 0)의 CARDINALITY는 커서 계획에서 NULL이라 예상 행을 비운다.
  그래픽 보기는 실제 행, 예상 행 × Starts(E-Rows는 시작 1회 값), 실행 횟수, 시간을 보인다(`PlanDiagramBuilder`). 원본 보기는 DISPLAY_CURSOR 글자다.
- 필요한 권한: `V$PARAMETER`, `V$SESSION`, `V$SQL`, `V$SQL_PLAN_STATISTICS_ALL` 읽기(`SELECT_CATALOG_ROLE` 또는 `SELECT ANY DICTIONARY`). Diagnostics/Tuning Pack은 필요 없다.

#### Altibase

- 세션의 계획 모드를 드라이버 API `setExplainPlan(byte)`로 `EXPLAIN PLAN = ON`(1)으로 바꾸고, 끝나면 켜기 전 값으로 되돌린다(보통 OFF 0).
  SQL(`ALTER SESSION SET EXPLAIN PLAN = ON`)로 바꾸지 않는 이유: 드라이버가 모드를 따로 기억하고 그 값이 꺼짐이면 `getExplainPlan()`이 오류(334404)를 낸다
  (드라이버 7.3 바이트코드 `AltibaseConnection.setExplainPlan`, `AltibaseStatement.throwErrorForExplainTurnedOff`로 확인). 켜기 전 값은 드라이버의
  `explainPlanMode()`(패키지 전용)로 읽는다. 읽지 못하면 켜지 않는다.
- 계획은 문장이 열려 있는 동안 `getExplainPlan()`으로 받는다(준비된 문장의 id로 서버에 묻는다). 결과를 다 읽은 뒤라 ACCESS는 그 실행의 실제 접근 수다.
  모델은 예상 계획과 같은 `AltibaseExecutionPlan`(계획 글자 → `AltibasePlanBuilder`)이고, 원본 보기는 그 글자다. 계획이 없는 문장은 항목을 만들지 않는다.
- `setExplainPlan`은 세션 속성만 보내므로 트랜잭션을 끝내지 않는다(열린 트랜잭션에서 모드를 바꾼 뒤 다른 세션에서 미확정 값이 보이지 않고 롤백되는 것을 확인).
- 예상 계획(Ctrl+L)은 그대로 `EXPLAIN PLAN = ONLY`(전역 설정 `altibase.explain.plan.type`의 기본값)이고, 그 설정은 Options에 두지 않는다.
  예상 계획도 같은 메서드로 켜기 전 값을 읽어 두었다가 끝날 때(오류 포함) 되돌린다([model-fixes.md](model-fixes.md) "Altibase 계열 예상 계획의 오류와 계획 모드").

#### 지원하지 않는 연결

- 어댑터를 주지 않는 서버의 창은 토글이 꺼지고, 도구 설명(메뉴 항목과 SQL Editor 도구 막대 단추)이 이유를 말한다
  ("실제 실행 계획은 SQL Server, Oracle, Altibase 연결에서 쓸 수 있습니다. 이 연결에서는 계획을 보려면 문장을 한 번 더 실행해야 합니다.").
  2026-11-12부터 연결 전에 드라이버로 판단해 처음부터 꺼진다(아래 "실제 계획이 없는 DB는 토글을 처음부터 끔"). 전에는 연결된 뒤에야 알아 연결 전에 켤 수 있었다.
  어댑터가 없는 서버의 창은 토글이 켜져 있었어도 실행할 때 계획을 구하지 않는다.
- SQL Server 연결이라도 Babelfish는 어댑터가 없다(`SQLServerQueryPlanner.isSupported`, 2026-11-12에 `SQLServerDataSource.getAdapter`에서 옮김). 연결한 뒤에는
  서버의 답도 본다([sqlserver-server-kind.md](sqlserver-server-kind.md)).

#### 확인 (2026-11-08)

빌드 `BUILD SUCCESS`, `tools/rename/gate.py` ALL GATES PASSED. 빌드한 제품을 개인 작업 공간과 `CHROMITE_DATA`로 한 벌 띄우고, 시험용 EDT 에이전트(제품에 넣지 않음)가
자기 프로세스 안에서 Query 메뉴 동작(Ctrl+M과 같은 `Action`)과 실행을 불러 확인했다(화면 좌표·전경 창 입력 없음). 영어(`-nl en`)와 한국어(`-nl ko`).

| 항목 | 결과 |
|---|---|
| Oracle 23ai SELECT(수동 커밋, 시험 사용자 `CHR_APLAN` + `SELECT_CATALOG_ROLE`) | 결과 10행과 계획 1개. 트리 열에 시작 횟수·실제 행·실제 시간·버퍼·디스크 읽기, `HASH JOIN` 예상 6,080 / 실제 5,560, 원본은 DISPLAY_CURSOR(ALLSTATS LAST) 글자 |
| Oracle UPDATE(수동 커밋) | 1,000행, 계획 1개(`UPDATE STATEMENT` → `UPDATE` → `TABLE ACCESS (FULL)` A-Rows 1,000). 다른 세션(system)에서: 바뀐 행 0(미확정), 그 창 세션의 `V$TRANSACTION` 1건(USED_UREC 1000), 커서 `EXECUTIONS=1`, 세션 `statistics_level=typical`(되돌림) |
| Oracle 오류 문장 | ORA-00942, 계획 없음, `statistics_level=typical`, 앞의 트랜잭션은 그대로 열림 |
| Oracle 섞인 스크립트 | PL/SQL 블록·CREATE TABLE·COMMIT은 계획 없음(서버에 묻지 않음), INSERT와 머리 주석이 있는 SELECT는 계획 2개 |
| Oracle 적응 계획 | `t1.val LIKE 'v12%' AND t1.grp = 2`: "this is an adaptive plan", 실행 중 해시 조인으로 바뀜. V$SQL_PLAN 9행 중 쓰는 4행만 트리·그림에(문장 행 포함 5행), T2 예상 5 / 실제 50,000 어긋남 표시 |
| Oracle 권한 없음(`CHR_APLAN_NOPRIV`) | Messages와 계획 탭에 "Can't include … GRANT SELECT_CATALOG_ROLE …", 문장은 그대로 실행(1행) |
| Altibase 7.3(`chromite-test-altibase`, 수동 커밋) | SELECT: 계획 글자의 ACCESS 400·10(실제), 원본 보기. UPDATE: 50행, 계획 1개(ACCESS 500), 다른 세션에서 바뀐 행 0(미확정), 상태 줄 열린 트랜잭션. 끝난 뒤 창 연결의 드라이버 모드 0(OFF, 되돌림) |
| SQL Server | 두 문장: 결과 5행·1행, 계획 2개(실제 / 예상 행, 실행 횟수), 계획 결과 집합은 행 수에 없음(이전과 같음) |
| PostgreSQL | 연결 전 토글 켜고 실행: 계획 탭에 지원 안 함 이유. 연결 뒤 토글·도구 막대 단추 꺼짐, 도구 설명이 이유(영어·한국어) |

회귀 테스트는 실행하지 않았다.

### 실제 계획 토글 점검 (2026-11-12, 앱 변경 #58)

사용자 보고(기업 환경): "실제 실행계획 토글이 제대로 안 켜지는 문제, 쿼리가 실행되고 실행계획이 제대로 안 나오는 문제". 재현 조건은 몰랐다.
기대 동작(SSMS와 같음, 설계 그대로): 예상 계획 단추는 실행하지 않고 바로 예상 계획, 실제 계획은 끌 때까지 켜져 있는 토글이고 켜져 있으면 실행할 때마다
결과와 함께 실행 계획 탭에 실제 계획(문장은 한 번만 실행).

시험 DB VM(SQL Server 2022, Oracle 23.26 Free, PostgreSQL 17, MariaDB 11, MySQL 8.4)에서 devel 빌드로 재현했다. 찾은 원인은 셋이고, 토글 자체가
꺼지는 경우는 찾지 못했다(아래 "토글").

#### 원인 1: Oracle, 최대 행 수에 닿은 쿼리의 계획이 나오지 않음

- 증상: 결과가 최대 행 수(기본 200) 이상인 쿼리는 계획 탭에 계획 대신 "The statement ran, but another statement ran on the session before its plan was read".
  200행 미만이면 나온다. 실무 쿼리는 대개 200행을 넘으므로 "가끔 안 나온다"로 보였다.
- 근거: 세션 SQL trace로 문장 사이에 다른 문장이 돌지 않은 것을 확인했다. 같은 연결에서 JDBC로 다시 해 보니 `setMaxRows(200)`을 건 문장을 끝까지 읽지 않고
  닫으면 `V$SESSION.PREV_SQL_ID`가 그 문장이 아니라 그 앞 문장을 가리킨다(`setMaxRows(0)`이면 맞게 가리킨다). Chromite는 모든 쿼리에 결과 행 수 제한을
  `setMaxRows`로 건다(`JDBCStatementImpl.setLimit`).
- 고침: 커서의 SQL_ID를 문장이 열려 있는 동안 드라이버에게 받아 둔다(`OracleActualPlanProvider`의 `Run.readOpenStatementPlan`, 엔진 훅
  `afterStatementExecuted`). 계획은 지금처럼 닫은 뒤 읽는다(통계가 끝난 뒤). 자식 커서는 PREV가 같은 SQL_ID면 그 번호, 아니면 그 SQL_ID에서 가장 최근에
  쓰인 자식(`statistics_level = ALL` 세션은 따로 자식 커서를 쓰므로 다른 세션과 섞일 일이 거의 없다). 커서 글자 확인은 그대로다. 같은 원인의 다른 경우:
  가져오다 취소한 쿼리, 결과를 끝까지 읽지 않은 모든 쿼리. 남는 경우: ojdbc 23 전 드라이버는 SQL_ID를 주지 않아 지금처럼 PREV만 쓴다.

#### 원인 2: SQL Server, SHOWPLAN 권한이 없는 로그인은 문장이 실행되지 않음

- 증상: 토글을 켜고 실행하면 모든 문장이 "SHOWPLAN permission denied in database …"(오류 262)로 실패하고 빈 결과 표가 생기며, 계획 탭은 "서버가 실제 실행
  계획을 반환하지 않았습니다". 사용자에게는 쿼리도 계획도 안 나오는 것으로 보인다.
- 원인: `SET STATISTICS XML ON`은 권한 없이도 성공하고, 권한은 문장을 실행할 때 확인된다(SSMS도 같은 오류를 낸다).
- 고침: 켜기 전에 세션의 현재 DB에서 `HAS_PERMS_BY_NAME(DB_NAME(), 'DATABASE', 'SHOWPLAN')`을 확인한다(`SQLServerQueryPlanner.startRun`). 없으면 켜지 않고,
  Messages와 계획 탭에 "실제 실행 계획을 포함하지 못했습니다: Actual plans need the SHOWPLAN permission in database '…' (GRANT SHOWPLAN TO &lt;user&gt;)"를
  보이며 문장은 계획 없이 실행된다(Oracle 권한 부족과 같은 흐름). 이 확인은 표를 읽지 않으므로 수동 커밋에서도 암묵 트랜잭션을 시작하지 않는다.
  남는 경우: 실행 중 `USE`로 권한 없는 DB로 옮기면 그 뒤 문장은 서버 오류 262로 실패한다(SSMS와 같음).

#### 원인 3: 계획이 와도 결과 탭이 앞에 남아 보이지 않음

- #226(두 단계 탭) 뒤 계획은 위 탭 줄의 실행 계획 탭에 쓰이지만, 실행이 끝나면 Grid(오류면 Messages)가 앞에 오고 계획 탭에는 아무 표시가 없었다.
- 고침: 실제 계획을 켠 실행이 끝나면 실행 계획 탭이 앞에 없을 때 점을 붙인다(`QueryResultsView.markPlanUnread`). 계획이 왔으면 초록 점("방금 실행의 실행 계획"),
  계획 대신 이유만 있으면(권한·지원 안 함·계획 없음) 노란 점("방금 실행의 실제 실행 계획 없음: 이유는 탭에 있습니다"). 탭을 보면 점이 없어지고, 다음 실행이 지운다.
  탭을 앞으로 가져오지 않는 것은 SSMS와 같다(결과가 앞).

#### 토글

토글이 꺼지는 경우는 재현되지 않았다. 확인한 것: 도구 막대 단추, Query 메뉴 항목, Ctrl+M(쿼리 창 글 칸에 보낸 키 이벤트)이 같은 상태를 바꾸고, 실행 뒤·다른 쿼리
창으로 갔다 온 뒤·DB 바꾼 뒤에도 켜진 모양(회색 바탕)이 남는다. 창마다 따로다(새 창은 꺼짐). 사용자가 "안 켜진다"고 볼 수 있는 경우는 설계대로인 하나다:
연결하기 전에는 어댑터를 몰라 켤 수 있고, 실행해 연결된 뒤 지원하지 않는 연결(PostgreSQL, MySQL·MariaDB 등)이면 단추가 꺼지고 흐려지며 도구 설명과 계획 탭이
이유를 말한다. 이 경우는 앱 변경 #70에서 연결 전부터 끄는 것으로 바뀌었다(아래 "실제 계획이 없는 DB는 토글을 처음부터 끔").

#### 확인 (2026-11-12)

빌드 `BUILD SUCCESS`, `tools/rename/gate.py` ALL GATES PASSED. 시험 DB VM에 터널로 붙어, 빌드한 제품 한 벌을 개인 작업 공간·설정·`CHROMITE_DATA`로 띄우고
프로세스 안 시험 에이전트(제품에 넣지 않음, OS 입력 없음)가 도구 막대 단추(`doClick`)·Query 메뉴 항목·Ctrl+M 키 이벤트로 토글하고 실행했다. 한국어, Windows 11 150%.
권한을 줄인 계정(SQL Server 로그인 SHOWPLAN 없음, Oracle 사용자 CREATE SESSION과 표 권한만)은 브랜치 이름의 시험 DB에 만들었다가 지웠다.

| 항목 | 고치기 전(devel) | 고친 뒤 |
|---|---|---|
| SQL Server sa: 한 문장, 여러 문장(SELECT·UPDATE·0행), 선택, GO 일괄 처리, 200행 넘는 결과 | 계획 나옴(`SELECT 1`처럼 FROM 없는 문장은 서버가 계획을 주지 않음) | 같음, 실행 계획 탭에 초록 점, 탭을 보면 점 없어짐 |
| SQL Server SHOWPLAN 없는 로그인 | 두 문장 모두 오류 262, 빈 결과 표, 계획 탭 "서버가 실제 실행 계획을 반환하지 않았습니다" | 결과 5행·1행, Messages와 계획 탭에 권한 안내, 노란 점 |
| SQL Server 수동 커밋에서 토글 켜고 `SELECT 1` 뒤 `@@TRANCOUNT` | - | 0(권한 확인이 트랜잭션을 열지 않음) |
| Oracle system: 200행 미만 SELECT·UPDATE·0행 | 계획 나옴 | 같음 |
| Oracle system: 최대 행 수(200)에 닿은 SELECT(넘음·딱 200행), 그 문장만 선택 | "another statement ran on the session before its plan was read" | 계획 나옴(A-Rows 200), 다섯 문장 스크립트에서 계획 5개 |
| Oracle 오류 문장 | 오류, 계획 탭 "반환하지 않았습니다" | 같음, 노란 점 |
| Oracle V$ 권한 없는 사용자 | Messages와 계획 탭에 권한 안내, 문장 실행 | 같음, 노란 점 |
| PostgreSQL 17, MariaDB 11, MySQL 8.4(MariaDB Connector/J) | 연결 전 켜고 실행: 계획 탭에 지원 안 함 이유, 단추 꺼지고 흐려짐, 도구 설명에 이유 | 같음, 노란 점 |
| 토글 유지 | 실행 뒤, 다른 쿼리 창 갔다 옴, DB 선택 바꿈: 켜진 모양 유지. 창마다 따로. 끄면 다음 실행은 계획 없음 | 같음 |

회귀 테스트는 실행하지 않았다(사용자 요청 없음).

### 실제 계획이 없는 DB는 토글을 처음부터 끔 (2026-11-12, 앱 변경 #70)

사용자 결정(2026-11-12): 실제 계획을 주지 않는 DB에서 토글을 처음부터 비활성으로 보일지 물음에 "처음부터 비활성". 전에는 어댑터
(`SQLActualPlanProvider`)를 데이터 소스가 만들어 연결된 뒤에야 알았으므로, PostgreSQL·MariaDB·MySQL 창에서도 연결 전에는 토글을 켤 수 있었고 첫 실행 뒤
꺼지고 흐려졌다(#58 보고의 "토글이 제대로 안 켜진다"로 보였을 수 있음). #69 뒤로 창마다 서버가 정해져 있으므로 서버가 정해지는 때에 판단한다.

#### 연결 전 판단

- 어댑터를 주는 데이터 소스는 셋뿐이다: `SQLServerDataSource`(Babelfish 제외, 드라이버로 가림), `OracleDataSource`(그 하위 클래스인 YashanDB 포함),
  `AltibaseDataSource`. 어떤 데이터 소스 클래스가 생기는지는 연결하지 않고도 드라이버의 데이터 소스 제공자(일반 JDBC 제공자는 드라이버의 메타 모델)로 정해진다.
  그래서 제공자가 답하는 인터페이스 `SQLActualPlanSupport`(`model.sql`)를 두었다. 구현: `SQLServerDataSourceProvider`(`SQLServerQueryPlanner.isSupported`:
  데이터 소스 어댑터와 같은 드라이버 조건을 한 곳에 모음), `OracleDataSourceProvider`(늘 참, YashanDB 제공자가 물려받음), `GenericDataSourceProvider`
  (`GenericMetaModelRegistry.getMetaModel`이 고르는 메타 모델에 물음: 드라이버 매개변수·드라이버 클래스만 읽음), `AltibaseMetaModel`(늘 참).
  이것을 구현하지 않은 제공자의 연결은 실제 계획이 없다고 본다(PostgreSQL, MySQL·MariaDB 등 그 밖의 모든 DB).
- plugin.xml에 능력 속성을 두지 않은 이유: 어댑터는 데이터 소스 클래스가 정하고, Altibase처럼 일반 JDBC 메타 모델로 생기는 경우까지 같은 곳에서 답하려면
  데이터 소스를 만드는 코드(제공자·메타 모델)가 답하는 편이 어긋나지 않는다.
- 편집기는 연결 여부와 상관없이 이 선언만 본다(`SqlEditorPanel.getActualPlanSupport`). 그래서 토글 모양이 연결 전후에 바뀌지 않는다. 실행할 때는 지금처럼
  데이터 소스의 어댑터를 쓴다. 선언과 어댑터가 어긋나는 경우(선언은 참인데 어댑터가 없음)만 계획 탭에 지원 안 함 이유가 남는다(`finishActualPlan`).
- 연결해야 알 수 있는 조건은 그대로 실행 때 알린다: Oracle V$ 권한, SQL Server SHOWPLAN 권한(#233, 위 "원인 2").

#### 동작

- 지원하지 않는 서버의 창: 도구 막대 단추, Query 메뉴 항목, Ctrl+M이 처음부터 꺼지고(`Action` 하나를 함께 씀) 눌린 모양이 아니며, 도구 설명(단추와 메뉴 항목)이
  이유를 말한다. 연결한 뒤에도 같다.
- 탭을 바꾸면 활성 창의 서버로 바로 다시 정한다(`MainFrame.updateQueryActions`, 원래 흐름).
- 서버가 없는 창: 토글은 켜져 있다(어느 서버가 될지 모름). 서버를 고르면(`chooseServer`) 그 서버로 정한다. 켜 둔 채 지원하지 않는 서버를 고르면 토글이 꺼진 모양이
  되고 그 창의 실행은 계획을 구하지 않는다(서버 없이 F5를 눌러 실행 중에 고른 경우도 같음).

#### 확인 (2026-11-12)

빌드 `BUILD SUCCESS`, `tools/rename/gate.py` ALL GATES PASSED. 시험 DB VM에 터널로 붙어, 빌드한 제품 한 벌을 개인 작업 공간·설정·`CHROMITE_DATA`로 띄우고
프로세스 안 시험 에이전트(제품에 넣지 않음, OS 입력 없음)로 확인했다. 한국어. 시험 DB에는 아무것도 만들지 않았다(시스템 카탈로그 조회만).

| 항목 | 결과 |
|---|---|
| PostgreSQL 17, MariaDB 11, MySQL 8.4(MariaDB Connector/J), 연결 전 | 단추·동작·메뉴 항목 꺼짐, 눌리지 않음, 도구 설명에 이유. PostgreSQL 창에서 단추 클릭·메뉴 항목 클릭·Ctrl+M: 상태 그대로(꺼짐) |
| MySQL 드라이버(`mysql8`, 한 번도 연결하지 않음, 드라이버 파일 없음) | 꺼짐 |
| 위 세 DB 실행 뒤(연결됨) | 그대로 꺼짐, 계획 탭은 빈 안내(계획을 구하지 않음) |
| SQL Server 2022, Oracle 23.26, Altibase 7.3, 연결 전 | 켜짐(누를 수 있음) |
| SQL Server(단추로 켬), Oracle(Ctrl+M), Altibase(메뉴 항목) 실행 | 결과와 실제 계획 1개씩, 실행 계획 탭에 초록 점, 토글은 켜진 채 |
| 탭 전환 PostgreSQL ↔ SQL Server(켜짐) | 새로 고치지 않은 상태로 바로 꺼짐 ↔ 켜짐·눌림, 메뉴 항목도 같음 |
| 서버 없는 창 | 켜짐. 켜 둔 채 PostgreSQL을 고르면 꺼짐·눌리지 않음, SQL Server를 고르면 켜짐. 켜 둔 채 F5 → 실행 중 PostgreSQL 고름: 결과 1행, 계획 없음 |

꺼진 단추는 FlatLaf의 꺼진 아이콘·글자 색이고, 이 변경 전 연결 뒤 꺼질 때와 같은 모양이다. 회귀 테스트는 실행하지 않았다(사용자 요청 없음).

### 직접 친 EXPLAIN의 계획 (2026-12-28, 작업 1130)

- **목적:** PostgreSQL 쿼리 창에서 사용자가 친 `EXPLAIN`·`EXPLAIN ANALYZE`의 결과를 실행 계획 탭의 그래픽·트리·원본으로도 본다. 앱은 받은 결과를 읽을 뿐 문장을
  다시 실행하지 않는다. 결과 표는 그대로 앞에 있고 계획 탭에는 초록 점이 붙는다.
- **실제와 예상:** 뿌리 노드에 실행 수치(Actual Rows)가 있으면 실제 계획, 없으면 예상 계획이다. 한 스크립트에 둘 다 있으면 머리말이 따로 센다
  ("실제 실행 계획 - 문 1개, 예상 실행 계획 - 문 1개").
- **구조:** 연결이 `SQLPlanResultReader` 어댑터를 주면 쿼리 창이 결과 표 수신기를 `ExplainResultReceiver`로 감싼다. `SQLActualPlanProvider`와 따로 둔 것은 그 어댑터가
  실제 계획 토글을 켜기 때문이다. 어댑터는 주석을 뺀 문장이 EXPLAIN으로 시작하고 결과의 열이 `QUERY PLAN` 하나일 때만 계획 결과로 본다. 그 밖의 결과는 아무것도 베끼지 않는다.
- **실행을 건드리지 않음:** 모든 호출을 결과 표 수신기에 먼저 넘기고, 계획을 읽다 난 오류는 디버그 로그에만 남긴다. 문장이 오류로 끝났거나 실행을 취소했으면 계획을 보이지 않는다.
- **한도:** 첫 열은 10,000행, 2,000,000자까지만 모은다. 넘거나 결과가 최대 행 수에 닿으면(뒤가 잘렸을 수 있음) 계획도 오류도 없다.
- **확실하지 않은 나무는 보이지 않는다.** 원문이 결과 표에 있으므로 틀린 그림보다 그림이 없는 편이 낫다.
  - TEXT는 `explain.c`가 쓰는 자리에 꼭 맞는 줄만 읽는다. 따옴표가 줄 끝에서 닫히지 않는 줄(줄바꿈이 든 이름이나 글), 모르는 줄, 수치가 일부 노드에만 있는 계획은 거절한다.
  - CTE 이름은 서버가 따옴표 없이 쓰므로, `CTE` 줄이 있는 계획은 문장에 노드처럼 보이는 줄이나 `U&"`가 있으면 거절한다.
  - 규칙으로 문장 하나가 계획 여러 개가 되면 TEXT는 거절하고, JSON·XML은 뿌리 여러 개로 보인다.
  - 100노드보다 깊은 계획은 거절한다([model-fixes.md](model-fixes.md) "깊은 XML 계획"). XML 읽기는 DOCTYPE을 거절하고 아무것도 불러오지 않는다.
  - YAML은 읽지 않는다. 결과 표만 나온다.

| 실행 | 계획 탭 |
|---|---|
| 스크립트(F5), 선택, 커서부터 | EXPLAIN 문장마다 하나씩 차례로 더함. 실행의 첫 계획이 전에 있던 내용을 지움 |
| 문장 하나(Ctrl+Enter), 선택을 한 문장으로 | 같음. 여러 문장을 한 문장으로 보내면 글이 EXPLAIN으로 시작할 때만 읽음 |
| EXPLAIN이 없는 실행, 계획을 읽지 못한 실행 | 전에 있던 계획이 그대로 있고 점은 없음 |
| SQL 터미널을 켠 창 | 같음 |
| 결과 표의 다음 행, 필터, 다시 읽기 | EXPLAIN 결과는 SELECT가 아니라 표에서 다시 읽을 수 없다(전과 같음). 계획 탭도 그대로 |
| 예약 쿼리, SQL 스크립트 작업, Chromite Agent의 `runSql` | 계획 탭이 없음. 이 창의 실행만 수신기를 감쌈 |

- `EXPLAIN ANALYZE`는 전과 같이 문장을 실제로 실행한다. UPDATE면 데이터가 바뀌고 트랜잭션도 같다. 위험한 문장 확인과 읽기 전용 연결의 거절은 바꾸지 않았다.
- 이 계획은 실제 계획처럼 원문만 저장한다(계획 파일 없음). TEXT 계획은 디스크 정렬 경고를 그림에 보이지 않는다(그 속성이 JSON·XML에만 있음).
- 남은 불확실함: 서버가 따옴표 없이 쓰는 다른 글(파일을 읽는 외부 테이블의 경로, 확장의 이름, `EXPLAIN EXECUTE`가 부르는 문장의 CTE 이름)에 노드 모양의 줄바꿈이 들면
  가려내지 못한다.

#### 확인 (2026-12-28, PostgreSQL 17.12)

시험 코드와 시험용 EDT 에이전트(제품에 넣지 않음, OS 입력 없음)로 확인했다. 시험 스키마는 끝에 지웠다.

| 항목 | 결과 |
|---|---|
| 같은 문장의 TEXT를 JSON과 비교: 문장 약 65개 × 옵션 6가지 × 계획기 설정 3가지(병렬, JIT 포함), 계획 1,230개 | 1,161개 같음(노드 3,838개의 종류·깊이·수치), 69개 거절, 다른 것 0개. 13개는 두 실행의 병렬 작업자가 달라 다시 비교해 같음. XML도 JSON과 같음 |
| 거절한 69개 | 이름·조건·열·트리거 이름에 줄바꿈이 든 것 |
| 실행 시간까지 비교 | 63개, 다른 것 0개 |
| JSON을 2,563곳, XML을 3,486곳에서 자름 | 보인 것 0개 |
| DOCTYPE, 외부 엔티티, 엔티티 폭탄 | 거절, 읽는 동안 나간 요청 0개 |
| 9,901행 계획 / 10,051행 계획 / 300만 자 한 줄 | 보임 / 계획 없음 / 계획 없음. 셋 다 결과 표는 그대로 |
| 고치기 전 빌드와 같은 27가지 실행 비교(스크립트, 선택, 커서부터, 오류, 취소, 최대 행 수, UPDATE·DELETE, BEGIN·ROLLBACK, 읽기 전용) | 질문, 결과, 메시지, 행 수, 트랜잭션 상태가 같고 계획 탭만 다름 |

확인하지 못한 것: Greenplum, Redshift, CockroachDB와 PostgreSQL의 다른 버전. 회귀 테스트는 실행하지 않았다(사용자 요청 없음).

### 쿼리 기록

- DBeaver 쿼리 관리자(QM)를 다시 쓰지 않은 이유: CE의 `QMUtils.getEventBrowser`는 `QMRegistryImpl`의 기본 이벤트 브라우저(이번 실행의 메모리 기록)이고,
  파일 기록(`QMLogFileWriter`)은 메타데이터 읽기 같은 내부 쿼리까지 섞인 글자 로그라 검색·재실행용으로 다시 읽을 수 없다.
- 그래서 편집기가 실행한 문장만 엔진의 문장 끝 이벤트(`SQLQueryListener.onEndQuery`)에서 `QueryHistory`에 남긴다:
  시각, 연결 ID·이름, 기본 DB/스키마(실행 문맥의 기본값, 서버 호출 없음), 문장이 시작한 DB/스키마, 문장, 실행 시간, 행 수(가져온 행 또는 바뀐 행), 결과(성공·실패·취소), 오류 메시지.
  문장은 엔진이 서버에 보낸 글자다: 매개변수는 넣은 값으로 바뀌어 있고(다시 실행하면 같은 값), SQL Server `GO` 배치는 배치 하나가 한 기록이다.
  Query Library가 값을 바인딩한 문장은 서버에 `?`로 가므로 대신 `:name`이 남은 글자와 바인딩한 값을 남기고, 기록에서 Execute하면 같은 값을 다시 바인딩한다
  ([swing-query-library.md](swing-query-library.md) "매개변수 대화상자와 바인딩 하나로", 2026-11-08 전에는 값을 SQL 리터럴로 넣은 글자).
  실제 계획 결과 집합은 행 수에 넣지 않는다.
- 저장은 작업 공간 `.metadata/chromite-query-history.jsonl`에 기록마다 JSON 한 줄 덧붙이기다. 실행할 때마다 파일 전체를 다시 쓰지 않고,
  비정상 종료되어도 그때까지 남는다. 처음 읽을 때 보관 기간이 지난 기록과 깨진 줄을 빼고 다시 쓴다. 20,000개를 넘으면 오래된 조회부터 버리고, 변경은 100,000개까지 남긴다
  (아래 "쿼리 창 밖의 변경"의 "한도").
- 파일은 기록마다 열고 닫지 않고 열어 둔다(작업 1107). 연 지 1초가 지났으면 다음 기록이 닫고 다시 연다. 다음 기록이 없으면 앱을 끝낼 때까지 열려 있다. 여는 데 드는 시간이 기록 하나의 거의 전부였다(잰 값: 기록 하나에 152~272 µs에서 22~45 µs, SQLite 연결, 2,000개씩 네 번). 줄마다 바로 쓰므로 Agent의 `getEditorHistory`는 방금 끝난 문장도 읽고,
  앱이 비정상 종료되어도 잃는 줄이 없다. 열려 있는 동안에도 다른 프로그램이 지우거나 이름을 바꿀 수 있다. 그 뒤 1초까지의 기록은 지운(옮긴) 파일로 가고, 그 다음부터 새 파일에 쓴다. 파일을 다시 쓰기 전(한도, Clear, 보관 기간)과 앱을 끝낼 때 닫는다.
  쓰지 못하면(디스크 가득 참) 로그에 적고 쓰다 만 줄을 지운다. 문장의 실행은 그대로고, 다음 기록이 다시 연다. 작업 공간은 한 프로세스만 열 수 있으므로 두 Chromite가 같은 파일에 쓰지 않는다.
- 깨진 바이트는 그 줄에서만 잃는다(작업 1133). 글자 하나가 잘린 파일도 끝까지 읽는다: 깨진 자리는 `�`가 되고, JSON이 아니게 된 줄만 빠진다. Agent의 `getEditorHistory`도 같다.
  파일을 끝까지 읽지 못했으면(입출력 오류, 권한 없음) 읽은 데까지만 보이고, 그 실행 동안 파일을 다시 쓰지 않는다: 다시 쓰면 읽지 못한 기록이 사라진다. 새 기록은 덧붙이고, Clear History는 비운다.
- 파일이 줄바꿈 없이 끝나 있으면 새 기록은 새 줄에서 시작한다(작업 1137). 앱이 줄바꿈만 못 쓰고 죽으면 마지막 기록은 온전히 읽히므로 파일을 다시 쓰지 않는다. 전에는 다음 기록이 그 줄에 붙어
  둘 다 읽을 수 없었다. 파일의 끝은 앱을 켜고 처음 쓸 때와 쓰지 못한 뒤에만 본다. 1초마다 다시 열 때는 보지 않는다.
- 보관 기간: Tools > Options > General > Query History "Keep history" (일, 기본 30, 0이면 기록하지 않음). 이 번들의 설정 저장소 키 `sqlEditor.history.retentionDays`.
- Query History 창: 모달이 아닌 창 하나. 찾기(문장·연결·DB, 대소문자 무시), 연결, 기간(Today, Last 7 days, Last 30 days, All, Choose dates…), Changes only로 거르고,
  두 번 누르기·Enter·Open in Editor는 기록의 연결로 새 쿼리 창에 문장을 넣고, Execute는 넣고 실행한다. 연결을 지웠으면 연결 없이 연다.

#### 기록 내보내기 (2026-12-27, 작업 810)

Query History 창의 **Export…**가 목록에 보이는 기록을 CSV나 엑셀 파일로 저장한다. 언제 어떤 연결에서 무엇을 실행했는지 남에게 건네는 용도다. 앱은 파일을 이 컴퓨터에
쓰기만 하고 어디로도 보내지 않는다.

- **무엇을 내보내나.** 찾기, 연결, 기간, Changes only로 거른 그대로다. 열은 시각(시간대 차이를 붙임), 연결, 데이터베이스, 출처, 문장, 바인딩 값, 행, 상태, 오류,
  트랜잭션, 로그인, OS 사용자, 컴퓨터다. 출처와 트랜잭션부터는 아래 "쿼리 창 밖의 변경"을 켠 동안의 기록에만 있다. 없는 칸은 비우고, 내보내는 사람과 컴퓨터로 채우지 않는다.
- **기간의 "Choose dates…".** 시작일과 종료일을 고른다(두 날 모두 포함, 이 컴퓨터의 시간대). 고른 날짜는 닫힌 목록에 보인다.
- **비밀번호는 가린다.** 문장과 오류는 `AISecretMask`([ai-agent.md](ai-agent.md))로, 이름이 비밀번호인 바인딩 값(`:new_password`)은 값 전체를 `***`로 쓴다. 오류가 그 값을 되풀이하면
  거기서도 가린다. 창의 목록과 기록 파일은 그대로다: 다시 실행하려면 원래 글자가 있어야 한다. `WHERE password = 'x'`처럼 데이터로 쓴 값은 가리지 않는다.
- **긴 문장.** 엑셀 칸은 32,767자까지라 더 긴 글은 자르고 끝에 `… [cut, 40030 characters in total]`처럼 적는다. CSV는 자르지 않는다. CSV의 "Escape formulas"가 켜져 있으면(기본) `--`로
  시작하는 문장 앞에 `'`가 붙는다(결과 표 내보내기와 같은 선택).
- 저장 대화상자, CSV·XLSX 쓰기는 결과 표의 것을 함께 쓴다(`ResultSetExport`). 가리기와 쓰기는 파일을 고른 뒤 진행 대화상자의 작업 스레드에서 한다.

**Changes only**는 읽기라고 확실한 문장만 감춘다(`QueryHistoryReads`). 감사에 쓸 목록에서 변경이 빠지는 것이 조회가 섞이는 것보다 나쁘기 때문이다.

| 글 | Changes only |
|---|---|
| `SELECT`, `WITH … SELECT`, `SHOW`, `DESCRIBE`, `EXPLAIN`이고 아는 내장 함수만 부름 | 감춤 |
| 이름을 모르는 함수를 부르는 조회(`SELECT archive_orders(7)`), `SELECT … INTO`, `FOR UPDATE`, `NEXTVAL` | 남음 |
| 프로시저 호출, 블록, `SET`·`USE`, 여러 문장 중 하나라도 위의 조회가 아닌 글 | 남음 |
| 어디까지가 문자열인지 DB마다 다르게 읽는 글(역슬래시, `$$`, `q'`)에 바꾸는 낱말이 있음 | 남음 |

- 실행 때의 읽기 전용 판정(`SQLReadOnlyCheck`)을 쓰지 않는다. 연결된 데이터 소스가 있어야 하는데 기록에는 끊긴 연결과 지운 연결의 문장도 있고, 그 판정은 함수 호출처럼 알 수 없는 문장에
  "쓰기 아님"으로 답한다.
- 판정은 작업 스레드에서 문장마다 한 번만 한다. 끝나기 전의 문장은 목록에 보인다.
- Oracle은 인수 없는 함수를 괄호 없이 부를 수 있어(`SELECT f FROM dual`) 열 이름과 구별되지 않는다. 이런 조회는 감춰진다.

**파일에 없는 것.** 쿼리 창 밖에서 한 변경은 아래 설정을 켜야 기록된다. 꺼져 있으면 저장 대화상자가 "Changes made outside query windows are not included."라고 말하고, 켜져 있으면
그래도 빠지는 것을 말한다. 기록 파일은 사용자가 고칠 수 있는 파일이라 위조를 막지 못한다. 보관 기간(기본 30일)이 지난 기록은 지워지고, 창의 개수 글이 그 기간을 보인다.

확인(실제 앱, 만들어 넣은 기록):

| 확인한 것 | 결과 |
|---|---|
| 기록 10개를 CSV와 엑셀로, 비밀번호 3개가 문장·바인딩 값·오류에 있음 | 두 파일 어디에도 없음(`***`). 창의 목록에는 그대로 |
| 40,030자 문장 | CSV는 전부. 엑셀은 32,767자이고 끝에 잘렸다는 표시와 전체 길이 |
| 줄바꿈, 큰따옴표, 쉼표, `=`로 시작하는 글 | CSV를 다시 읽으면 같은 글(`=`와 `--` 앞에는 `'`). 엑셀에서는 수식이 아닌 글자 칸 |
| Changes only, 지운 연결의 기록 포함 | 조회 2개만 감춤. `SELECT archive_orders(7)`, `EXEC`는 남음 |
| 날짜 고르기 | 두 날을 포함해 거름. 없는 날짜나 앞뒤가 바뀐 날짜는 OK가 꺼짐. 취소하면 전의 기간 |
| 기록 19,991개 | 체크한 뒤 0.2초 안에 5,003개로 거름, 그 5,003개의 내보내기는 0.5초 안 |
| 결과 표의 CSV·엑셀 내보내기 | 전과 같은 파일 이름 제안과 내용 |

회귀 테스트는 실행하지 않았다(사용자 요청 없음).

#### 쿼리 창 밖의 변경 (2026-12-27, 작업 810)

Tools > Options > General > Query History의 **Also record changes made outside query windows**(기본 꺼짐)를 켜면 결과 표의 저장, 개체 변경, 작업, 도구가 실행한 변경도 쿼리 기록에
남는다. 그때부터 모든 기록에 로그인, OS 사용자, 컴퓨터, 트랜잭션이 어떻게 끝났는지도 남는다. 바꾼 값이 작업 공간에 저장되므로 사용자가 고르게 했다. 어디로도 보내지 않는다.
끄면 기록 파일과 창이 전과 같다.

| 출처 | 무엇 | 어디서 오나 |
|---|---|---|
| Query window | 쿼리 창에서 실행한 문장(조회 포함) | 편집기(전과 같음) |
| Results grid | 표에 저장한 행마다 문장 하나, 값이 들어간 글자 | `QueryHistoryRecorder` |
| Object change | 탐색기와 디자이너가 만든 DDL | 〃 |
| Task | SQL 스크립트 작업, 예약한 라이브러리 쿼리 | 〃 |
| Tool | 유지 관리, 세션 끝내기 같은 도구 | 〃 |
| Chromite Agent, MCP | 읽기가 아닌 도구 호출 | 감사 기록([ai-agent.md](ai-agent.md) "감사 기록")을 목록이 열 때 읽음 |

- **한 곳에서 받는다.** `QueryHistoryRecorder`는 쿼리 관리자의 처리기다. 변경이 저마다 다른 코드에서 나가지만 모두 세션을 거치므로 기능마다 기록 코드를 넣지 않았다. 쿼리 창의 문장은
  편집기가 자기 스레드를 표시하고 직접 남기므로 두 번 남지 않는다. 에이전트의 호출은 감사 기록에 이미 있어 다시 쓰지 않는다(`AIToolExecutor.isRunning`).
- **빼는 것.** 앱이 스스로 하는 메타데이터 읽기, 조회, 세션 설정, 실행 계획 표, 서버 출력 읽기, 디버거의 문장.
- **글자.** 창 밖의 문장은 비밀번호를 가리고 65,536자에서 잘라 저장한다(자른 자리에 표시와 전체 길이). 창 밖의 기록은 편집기에서 열 수만 있고 Execute는 꺼진다.
- **에이전트의 기록**은 감사 기록에 있는 만큼이다: 문장은 2,000자까지, 행 수는 비고, 트랜잭션은 "Not known"이다. 문장이 없는 도구는 도구 이름과 인수가 보인다. 소요 시간은 확인을 기다린 시간을 포함한다. Clear History는 그 전의
  호출을 목록에서 빼고 감사 기록은 건드리지 않는다.

**트랜잭션** 칸은 넷 중 하나다. 틀린 답보다 "Not known"이 낫다. 이 때문에 DB에 더 묻지 않고, Chromite가 커밋하거나 롤백하는 일도 없다.

| 값 | 언제 |
|---|---|
| Auto-commit | 자동 커밋 방식에서 실행했고 열린 트랜잭션이 없었음. 실패한 문장도 이 방식이면 이 값이다 |
| Committed, Rolled back | 문장이 든 트랜잭션의 커밋이나 롤백이 성공한 것을 Chromite가 봄. 저장점까지 롤백하면 그 뒤의 문장만 Rolled back |
| Not known | 아직 열려 있음, 세션이 끊기거나 닫힘, 답을 받지 못한 커밋, 앱이 먼저 끝남, 트랜잭션을 끝냈을 수 있는 다른 문장이 사이에 있음 |

- 자동 커밋이라도 `BEGIN`을 실행한 뒤의 문장은 그 트랜잭션의 끝을 따른다. 프로시저 호출이나 블록이 트랜잭션을 열어 두었는지는 쿼리 관리자가 실행 뒤에 이미 받은 답으로 안다.
- MySQL, MariaDB, Oracle처럼 DDL이 스스로 커밋하는 DB에서 트랜잭션 안의 DDL과 그 앞의 문장은, 나중에 롤백하면 "Not known"이다. 커밋하면 "Committed"다.
- 안에서 `COMMIT`하는 블록, 커밋 방식을 바꾸는 `SET autocommit`, SQL Server에서 트랜잭션까지 롤백한 오류 뒤도 "Not known"이다.
- 결과는 트랜잭션이 끝난 뒤에 알 수 있어 기록 파일에 새 줄(`{"outcomeOf": [...], "transaction": "COMMITTED"}`)로 덧붙인다. 그 줄이 없으면 "Not known"으로 읽는다.
- 저장점까지의 롤백이 어느 문장부터인지 알도록 `JDBCExecutionContext.setSavepoint`가 저장점을 쿼리 관리자에 알린다(전에는 롤백만 알림).

**한도.** 20,000개를 넘으면 오래된 조회부터 버리고, 변경은 100,000개까지 남긴다. 문장을 모두 합쳐 1억 자를 넘어도 오래된 것부터 버린다(큰 값이 많은 저장이 메모리를 채우지 않게).
잰 값(변경 하나가 약 100자, 최대 힙 1 GB):

| 기록 | 파일 | 처음 읽기 | 메모리 |
|---|---|---|---|
| 20,000개 | 8.7 MB | 0.1~0.2초 | 5~6 MB |
| 100,000개 | 44~46 MB | 0.4~0.9초 | 30 MB |

기록 읽기와 쓰기는 UI 스레드에서 하지 않는다. 100,000개를 여는 동안 UI가 멈춘 가장 긴 시간은 0.07초, Changes only로 거를 때는 0.1초였다.

**켜도 없는 것.** 가져오거나 복사한 행과 PostgreSQL COPY, 외부 도구(백업 등), 비밀번호를 바꾸는 창의 문장, 프로시저나 트리거가 안에서 바꾼 것, 다른 프로그램에서 한 일. 파일을 고치는 것을 막지
못하고, 회사 정책으로 이 설정을 강제하는 것은 아직 없다. 스키마 비교의 스크립트는 쿼리 창에서 실행하므로 Query window로 남는다.

확인(실제 앱, SQLite, PostgreSQL 17, SQL Server 2022, MariaDB 11, Oracle 23.26의 시험 객체):

| 확인한 것 | 결과 |
|---|---|
| 설정 끔: 쿼리 창과 표 저장 | 쿼리 창의 문장만, 새 항목 없음. 창의 열도 전과 같음 |
| 표 저장, 탐색기의 표 삭제와 같은 명령, SQL 스크립트 작업, VACUUM | 출처와 결과가 맞음. 작업 안의 `SELECT`는 기록하지 않음 |
| 자동 커밋에서 `BEGIN` … `COMMIT` / `ROLLBACK`, 한 번에 실행한 세 문장 | Committed / Rolled back |
| 저장점까지 롤백한 뒤 커밋(PostgreSQL, SQL Server) | 그 사이 문장만 Rolled back, 나머지 Committed |
| 중단된 PostgreSQL 트랜잭션의 `COMMIT` | Rolled back |
| 트랜잭션 안에서 세션이 끊김 | Not known |
| 트랜잭션 안의 DDL 뒤 `ROLLBACK`(MariaDB, Oracle), 안에서 커밋하는 Oracle 블록 | DDL과 그 앞은 Not known, 뒤의 문장은 Rolled back |
| 트랜잭션을 열어 둔 SQL Server 프로시저, `XACT_ABORT` 오류 | 프로시저와 중단된 트랜잭션의 문장은 Not known, 열린 뒤의 문장은 그 끝을 따름 |
| 표에 저장한 접속 문자열의 비밀번호 | 기록 파일, CSV, 엑셀에 없음(`***`) |
| 70,000자 값 저장 | 65,536자와 잘렸다는 표시 |
| 에이전트의 `runSql`, `insertRows`(가짜 로컬 모델) | 감사 기록에서 한 번만 보임. Clear History 뒤 목록에서 사라짐 |
| 앱을 다시 시작 | 결과 줄이 합쳐져 같은 값 |

확인하지 못한 것: 예약한 라이브러리 쿼리, MCP, MySQL 서버.

회귀 테스트는 실행하지 않았다(사용자 요청 없음).

#### 기록의 DB에서 다시 실행 (2026-12-26, 작업 735)

기록에서 연 창의 첫 실행(Execute, F5)이나 실행 계획은 그 문장이 돌았던 DB/스키마에서 한다. 전에는 연결의 기본 DB에서 돌아, 두 DB에 같은 이름의 테이블이 있으면
A에서 돌린 `UPDATE`가 B를 바꿨다.

- **기록하는 값.** `QueryHistory.Entry`의 `catalog`, `schema`에 문장이 **시작한** 곳을 남긴다. 목록에 보이는 `database`는 문장이 끝난 뒤의 곳을 `DB.스키마`로 이은 글자라,
  `UPDATE …; USE B`를 다시 돌릴 곳으로 쓸 수 없고 이름에 점이 있으면 나눌 수도 없다. 옛 버전은 모르는 칸을 읽지 않고 넘긴다.
- **두 칸이 없는 옛 기록**은 `database` 글자로 찾는다(`SqlEditorPanel.RecordedPlace.resolve`). 이름에 점이 있어 잘못 나누면 없는 이름이 되어 거절된다. 그 글자도 없으면 전처럼 연다.
- **여는 길.** `MainFrame.openRecordedText` → `SqlEditorPanel.setRecordedPlace`. 첫 실행이 `openRecordedPlace`에서 Query Library 머리말 DB와 같은 길(`getRunContext`,
  `QueryDefaults`)로 옮기고 확인한다. 주 세션을 함께 쓰는 창은 자기 세션을 열므로 다른 창의 세션은 움직이지 않는다.
- **쓸 수 없으면** 아무것도 보내지 않고 이유를 Messages에 보인다("The query was not run: Database 'A' was not found on connection …"). 다시 실행해도 거절한다. 기본 DB에 같은
  이름의 테이블이 있을 수 있어서다. DB 선택에서 DB를 고르면(보이는 것을 다시 골라도) 거기서 돈다.
- 첫 실행이 그곳에 닿은 뒤에는 보통 쿼리 창이다. DB 선택과 글의 `USE`가 창을 옮긴다. 한 번도 돌리지 않은 창은 다시 시작하거나 탭을 다시 열어도 그곳을 기억한다(`RunPlace.recordedPlace`).
- SQL Server는 세션의 스키마를 바꿀 수 없으므로 DB만 본다.
- 문장이 시작한 곳이 맞도록 세션의 DB를 다시 읽는 때를 늘렸다: 실패한 문장 뒤(실패한 배치도 `USE`를 돌렸을 수 있다), 조회·DML로 시작하지만 `USE`나 `set_config`가 들어 있는 글
  뒤. 함수 안에서 `search_path`를 바꾸는 조회는 전처럼 실행 끝에 읽는다.

기억한 글을 여는 다른 곳:

| 곳 | 도는 DB |
|---|---|
| Query Manager "쿼리 창에서 열기" | 기록의 DB/스키마, 같은 길([swing-query-manager.md](swing-query-manager.md) "열 때의 DB") |
| 다시 시작 복원, 닫은 탭 다시 열기 | 창의 DB/스키마([swing-query-window-recovery.md](swing-query-window-recovery.md)) |
| 되돌리기 스크립트 열기 | 문장이 돈 DB/스키마([undo-script.md](undo-script.md)) |
| 최근 파일, 파일 열기 | 파일에 DB가 없다. 연결의 기본 DB |
| 활동 모니터 "쿼리 창에서 열기" | 서버 전체를 보는 조회. 연결의 기본 DB |
| 결과의 필터·정렬·다음 페이지·새로 고침 | 결과가 나온 DB/스키마. 창의 세션이 다른 곳에 있으면 읽지 않고 거절한다(아래 "결과가 나온 DB에서만 다시 읽기") |
| SQL 스크립트 작업 | 작업에 정한 DB/스키마, 없으면 연결의 기본 DB. 작업 자신의 세션([swing-database-tasks.md](swing-database-tasks.md) "스크립트가 도는 세션과 DB") |

#### 결과가 나온 DB에서만 다시 읽기 (2026-12-26, 작업 741)

A에서 나온 결과는 A의 것이다. 그 뒤 창의 세션이 B로 옮겨 가도(DB 선택, 글의 `USE`, 세션을 함께 쓰는 다른 창) 결과에서 하는 일은 A에 닿거나, 이유를 말하고 거절한다.

**전의 동작(앱에서 확인).** 결과의 쿼리 글자를 창의 세션에서 다시 실행하므로 B의 같은 이름 테이블을 읽었다. SQL Server, MySQL, MariaDB, Oracle(스키마), PostgreSQL(스키마)이 모두 같았다.

- 필터·정렬·새로 고침은 B의 행을 A의 결과처럼 보였고, 열이 B의 테이블에 묶여 저장이 B에 쓰였다.
- 다음 페이지는 A의 행 뒤에 B의 행을 붙였다. 열은 A에 묶여 있어, 보이는 B의 행을 고쳐 저장하면 **같은 키를 가진 A의 다른 행이 바뀌었다.**
- 행 수, 값 목록, 내보내기(별도 연결이어도)가 B의 것이었다.
- 저장은 A에 바로 닿았지만, 저장 뒤 새로 고침이 그 행을 B의 값으로 바꿔 보였다.

**규칙과 자리.** 쿼리 창이 결과의 컨테이너에 문장이 **시작한** DB/스키마를 준다(`SqlEditorPanel.QueryHandler.createGridReceiver` → `SQLQueryDataContainer.setResultPlace`).
컨테이너는 다시 읽기 전에 그 세션이 지금 있는 곳을 서버에 묻고(왕복 한 번), 다르면 보내지 않는다: "This result is from A, but the session is in B now. Choose A in the window's list to
read it again." 결과 표의 행은 그대로 남고, DB 선택에서 A로 돌아가면 모든 동작이 다시 된다.

| 결과에서 하는 일 | 문장이 닿는 곳 | 글에 DB가 있는가 | 창이 B로 옮긴 뒤 |
|---|---|---|---|
| 필터, 서버 정렬, 새로 고침, 다음 페이지, 모두 가져오기 | 창의 세션 | 없음(사용자의 글) | 거절 |
| 행 수 세기, 열 필터의 값 목록 | 창의 세션 | 없음 | 거절 |
| 내보내기, 별도 연결 | 새 세션 | 없음 | 새 세션이 A에서 시작해 A를 내보냄(`DataExportWizard.readContextDefaults`). 새 세션이 A에 있지 못하면 거절 |
| 내보내기, 창의 세션 / Choose Columns의 열 읽기 | 창의 세션 | 없음 | 거절 |
| 가져온 행 내보내기, 복사, 차트, 집계, 값 패널 | 닿지 않음(표의 행) | – | 그대로 |
| 편집 저장과 그 미리 보기 | 창의 세션 | 있음(PostgreSQL은 스키마) | A의 행에 닿음 |
| 저장 뒤 새로 고침 | 창의 세션 | 없음 | 읽지 않고 입력한 값을 둠. 트리거나 계산 열이 바꾼 값은 A로 돌아가 새로 고쳐야 보임 |
| 외래 키 따라가기, 참조 패널, 사전 | 창의 세션이나 메타데이터 세션 | 있음(PostgreSQL은 스키마) | A의 행을 읽음 |
| Generate SQL | 실행하지 않음 | 있음(PostgreSQL은 스키마) | 행의 문장은 A를 가리킴. CREATE TABLE의 새 테이블과 여는 창은 전처럼 창의 세션이 있는 곳 |
| 영향받는 행 미리 보기, 되돌리기 스크립트 | 문장 바로 앞, 같은 세션 | 문장과 같음 | 옮길 틈이 없음 |

**DB마다.**

| DB | 견주는 것 | 거절을 고른 이유 |
|---|---|---|
| SQL Server | DB | 세션의 스키마는 바꿀 수 없다. 글의 이름은 테이블뿐 아니라 뷰·동의어·함수·`#임시`일 수 있어 DB를 붙이면 뜻이 바뀐다 |
| MySQL, MariaDB | 현재 DB | 위와 같음. 임시 테이블은 세션에만 있다 |
| Oracle | `CURRENT_SCHEMA` | 위와 같음(공용 동의어, 패키지 함수) |
| PostgreSQL | DB와 `current_schema()` | `search_path`가 함수와 연산자도 찾는다. 창의 목록은 지금 DB의 스키마만 보이므로 결과를 둔 채 다른 DB로 옮기는 화면 경로는 없다 |

- **세션을 A로 옮겼다 되돌리지 않는다.** 열린 트랜잭션, 도중의 실패, 세션을 함께 쓰는 창이 문제이고, 명령은 있는 세션을 다른 DB로 옮기지 않는다. 새 세션에서 읽지도 않는다: 임시
  테이블과 커밋하지 않은 변경이 보이지 않는다. 거절은 열린 트랜잭션을 건드리지 않는다.
- 글이 `A.dbo.t`처럼 이름을 다 적었어도 거절한다. 그 뷰나 함수가 무엇을 읽는지 글로는 알 수 없고, 돌아가는 데 한 번 고르면 된다.
- 실행한 곳을 모르는 쿼리(저장된 내보내기 작업)와 이름을 모르는 단계는 견주지 않는다.
- **글 안의 `USE`.** 결과의 곳은 그 문장이 시작한 곳이다. `SELECT …; USE B`는 A의 결과이므로 끝난 뒤 바로 다시 읽으면 거절하고 A를 고르면 읽는다. `USE B; SELECT …`는 문장마다 따로 보내는
  DB(MySQL, MariaDB, Oracle의 `ALTER SESSION`, PostgreSQL의 `SET search_path`)에서 B의 결과다. SQL Server는 배치 하나로 보내므로 결과를 만든 문장을 정하지 못해 다시 읽지 않는다
  ([sql-batch-reread.md](sql-batch-reread.md)). 세미콜론 없는 `SELECT … USE B`도 같다. `GO`로 나누면 배치마다 자기 곳을 갖는다.
- **한계.** PostgreSQL의 `search_path`는 첫 스키마만 견준다. 첫 스키마가 같고 뒤가 달라졌으면 알지 못한다.
- **PostgreSQL 창에 DB 선택을 더할 때.** 창의 실행 문맥은 다른 DB의 세션으로 바뀔 수 있고(`PostgreExecutionContext.setDefaultCatalog`), 저장하는 문장은 스키마까지만 적는다. 모델 호출로 옮겨 보면
  A의 결과를 고쳐 저장한 것이 B의 같은 키 행에 쓰인다. 지금은 그 호출에 닿는 화면이 없다. 그런 선택을 더하면 저장도 결과가 나온 DB인지 봐야 한다.

### SQL 서식과 편집 명령

- 서식은 SWT의 서식 전략(`SQLFormattingStrategy.format`)과 같이 DBeaver 서식기(`SQLFormatterConfiguration`, `SQLFormatterConfigurationRegistry`)를 쓴다.
  연결 방언과 연결 설정 저장소로 `SQLSyntaxManager`를 만들고, 연결이 없으면 표준 SQL 방언이다(연결 안 된 연결은 드라이버의 스크립트 방언).
- 설정: Tools > Options > Editor > Formatting의 Style(Default, Compact = 서식기 `default`, `compact`)과 Keyword case(Database default, Upper, Lower, As typed).
  SWT 설정과 같은 플랫폼 설정 키(`sql.format.formatter`, `sql.format.keywordCase`)에 쓰므로 연결별로 따로 정하지 않은 모든 연결에 적용된다.
  기본값은 DBeaver 그대로(Default, Database default: 키워드를 DB가 이름을 저장하는 대소문자로 바꿈)다.
  같은 절의 세부 설정(2026-12-15, 앱 변경 389): 공백으로 들여쓰기·들여쓰기 크기(Swing 키, 기본 공백 4칸), 쉼표·닫는 괄호 앞 줄 바꿈(Default만),
  빈 줄에 문 구분 기호(SWT 모델 키). Editor 페이지의 미리 보기가 저장하지 않은 값으로 서식한 견본을 보인다([swing-options.md](swing-options.md) "서식기 세부 설정").
  외부 서식기는 두지 않는다(결정 D33): Format SQL은 default·compact만 쓰고, 저장된 값이 다른 서식기이면 Default로 서식한다.
- 선택이 있으면 선택만, 없으면 문서 전체를 바꾸고 되돌리기 한 번에 취소된다(`beginAtomicEdit`). 서식기가 지운 선택 끝의 줄바꿈은 되살린다.
- 서식기와 생성기(`SQLFormatterTokenized`, `IndentFormatter`, `SQLTableManager` 등)는 플랫폼 줄바꿈(`GeneralUtils.getDefaultLineSeparator`, Windows에서
  `\r\n`)을 쓴다. 문서에는 `\n`만 두므로 Format SQL의 결과(`SqlEditCommands.formatSql`)와 View DDL 탭(`DdlViewerPanel`)은 `SqlFileContent.toEditorText`로
  바꿔 넣고, 새 쿼리 창은 받은 줄바꿈을 기억한다(아래 "줄바꿈"). 붙여넣기(전송 처리기), 템플릿(`SqlTemplates.expand`), Agent의 창 편집
  (`AiQueryWindowBridge`), Modify 스크립트(`SourceScripts`)는 원래 바꿔 넣는다. 고치기 전(앱 변경 #217)에는 Format SQL과 Generate SQL ▸ DDL이 문서에 CR을
  남겨, CRLF 파일을 저장하면 줄 끝이 `\r\r\n`이었다.
- 주석: 방언의 한 줄 주석 기호(`--`, MySQL·MariaDB `-- `)를 선택한 줄의 가장 작은 들여쓰기 위치에 넣고(빈 줄 제외), 빼기는 줄 앞(들여쓰기 뒤)의
  기호를 지운다. Ctrl+/ 토글은 빈 줄이 아닌 모든 줄이 주석이면 빼고 아니면 넣는다(`SqlEditCommands.toggleComment`).
- 들여쓰기는 RSyntaxTextArea 동작(여러 줄 선택에서 Tab = 들여쓰기, `RSTA.DecreaseIndentAction`)을 그대로 쓴다.
- 편집 명령의 키는 편집 영역의 키 바인딩이고 같은 키가 Edit > Advanced 항목의 가속기다(서식 Ctrl+Shift+F, 주석 토글 Ctrl+/, 블록 주석
  Ctrl+Shift+/, 템플릿 Ctrl+Shift+X). 2026-12-02까지 있던 두 번 누르는 키(키 리스너가 둘째 키를 받던 구조)는 앱 변경 #220에서 지웠다.

### 줄바꿈

쿼리 창은 들어온 글의 줄바꿈을 기억하고, 그 줄바꿈으로 실행하고 저장한다(작업 1325). 26.6.0까지는 모두 `\n`으로 실행해서, CRLF 파일의 문자열 값과
루틴 본문, 기본값이 서버에 LF로 저장됐다. 줄바꿈이 섞인 파일은 저장할 때 첫 줄바꿈 하나로 바뀌었다.

규칙:

- 고치지 않은 파일은 실행하는 문장이 파일의 글이고, 저장하면 같은 바이트다. 줄바꿈이 섞여 있어도 같다.
- 입력하거나 붙여넣은 줄, 새로 쓴 글(Format SQL, 대·소문자 바꾸기, 템플릿, 글 전체 바꾸기, 옮긴 줄)은 **창의 줄바꿈**을 쓴다: `\n`으로 끝나는 첫 줄의 것이고,
  그런 줄이 없으면 홀로 있는 CR이다.
- 지운 줄바꿈은 잊는다. 되돌리면 글과 함께 돌아온다. 주석 토글, 들여쓰기, 찾아 바꾸기는 줄 안만 고치므로 줄바꿈이 그대로다.
- 줄바꿈이 없는 새 창은 창의 줄바꿈이 아직 없다. 입력한 줄은 `\n`으로 실행하고, 저장할 때 플랫폼의 줄바꿈(Windows CRLF)으로 정한다. 저장한 뒤에는 파일에
  있는 대로 실행한다. 저장한 창과 그 파일을 다시 연 창이 같은 글을 실행한다.
- 앱이 만든 글로 연 창(Generate SQL, Script as, 쿼리 기록, Agent)은 파일을 연 것과 같다. 그래서 `\n`으로 만든 스크립트는 Windows에서도 LF 파일로 저장된다.
  저장하면서 CRLF로 바꾸면 값 안의 줄바꿈도 바뀌어, 저장한 파일은 화면의 스크립트와 다른 값을 넣는다.
- 문자열, 따옴표 이름, 달러 따옴표 본문, 여러 줄 주석 밖에 홀로 있는 CR은 실행할 때만 `\n`이다([model-fixes.md](model-fixes.md) "홀로 있는 CR"과 같은 규칙).
  저장하면 CR이다.

구조:

- `SqlDocument`(편집기의 문서): 글은 `\n`만 둔다. 창의 줄바꿈 하나와, 그것과 다른 줄바꿈의 자리만 기억한다. 자리는 넣고 지울 때 함께 옮기고, 지운 자리는 그 편집의
  되돌리기가 갖는다. Swing의 `Position`은 지운 줄바꿈이 뒤의 다른 줄바꿈을 가리키게 되어 쓰지 않았다.
- `SqlSentText`(실행하고 저장하는 글): 실행은 문장 나누기부터 서버의 오류 자리까지 이 글 하나와 그 오프셋으로 한다. 문서의 자리와는 실행을 시작할 때(선택, 커서)와
  편집기에 보일 때(실행 중·실패한 문장의 표시, 오류 자리, Oracle 컴파일 오류의 줄)만 바꾼다. 예상 실행 계획도 같다.
- `SqlFileContent`: `text`는 파일의 글 그대로이고, 문서에는 `editorText()`를 넣는다. `lineSeparator`는 창의 줄바꿈이고 아직 없으면 null이다.
- 실행한 문장을 보이는 곳(Messages와 Terminal, 기록의 미리 보기, 매개변수 대화상자, 실행 계획의 속성)은 `toEditorText`로 바꿔 넣는다.
- 쿼리 기록은 실행한 글을 그대로 갖는다. 기록에서 열면 같은 문장이다. 복원은 [swing-query-window-recovery.md](swing-query-window-recovery.md) "줄바꿈",
  라이브러리는 [swing-query-library.md](swing-query-library.md) "저장 형식".

알아둘 점:

- PostgreSQL의 "위치: N"처럼 서버가 센 글자 수는 CR도 센 것이다. Messages의 줄과 열, 오류로 가기는 편집기의 자리다.
- 복사한 글과 Agent가 읽는 글은 `\n`이다. 클립보드의 줄바꿈으로는 원래 줄바꿈을 알 수 없어 붙여넣을 때도 쓰지 않는다.
- SQL Server에서 CR만 있는 파일의 루틴이 `GO` 바로 앞의 CR로 끝나면, 그 마지막 줄바꿈이 창과 `@include`에서는 LF로, SQL 스크립트 작업이 직접 실행하면 CR로 저장된다.
- 스키마 비교의 스크립트도 정의와 값의 줄바꿈을 원본 그대로 쓴다(작업 1357). 비교는 줄 끝만 다른 정의를 같게 본다([schema-compare.md](schema-compare.md) "줄바꿈").

서버의 정의와 `@include` 파일도 같은 규칙이다:

- **수정, ALTER 대상, CREATE 대상, DDL 탭의 쿼리 창에서 열기**: 정의를 서버가 준 줄바꿈 그대로 연다. 고치지 않고 실행하면 같은 정의가 저장된다. 앱이 붙이는 줄(`USE`, `GO`, `DELIMITER`)과
  수정 창에 입력하는 줄은 정의에 CRLF가 하나라도 있으면 CRLF, 없으면 LF다. 정의마다 다르므로 플랫폼의 줄바꿈을 쓰지 않는다.
- **`@include`**: 파일을 창에서 연 것과 같다. SQL 스크립트 작업과 예약 실행에서도 같다. 26.6.0까지는 파일의 CRLF를 LF로 읽었으므로, `@include`를 쓰는 저장된 작업은 이제 CRLF 파일의
  문자열 값과 루틴 본문을 CRLF로 저장한다. 작업이 직접 실행하는 파일은 전에도 그대로였다.
- 오류 자리(파일 이름, 줄, 열)는 그 파일을 편집기에 연 자리다. 문자열 안에 홀로 있는 CR도 줄로 센다.
- Oracle: `DBMS_METADATA`는 CRLF를 LF로 바꾸어 준다(문자열 안도). 뷰와 구체화된 뷰의 질의를 `ALL_VIEWS`, `ALL_MVIEWS`의 글로 되돌리고(`OracleUtils.restoreLineBreaks`, 하나에 조회 한 번 더), DDL에 딸린
  트리거를 `ALL_SOURCE`의 글로 되돌린다(`restoreTriggerLineBreaks`, 트리거가 있는 개체만). 트리거를 되돌리지 않으면 뷰의 정의를 고치지 않고 실행해도 `INSTEAD OF` 트리거가 LF로 바뀐다(작업 1357).
  서버가 덧붙이는 머리글의 줄바꿈은 LF다. 사전에서 글을 찾지 못하면 `DBMS_METADATA`의 글을 그대로 쓴다.
  테이블의 DDL에서는 열의 기본값, 가상 열의 식, CHECK, 식 인덱스도 되돌린다(`restoreTableLineBreaks`, `restoreIndexLineBreaks`, 작업 1365). 26.6.0까지는 DDL로 다시 만든 테이블의 기본값과
  CHECK가 LF를 가졌다. 줄바꿈만 다른 두 기본값이 있을 수 있으므로 그 열, 그 제약, 그 인덱스의 자리에서만 찾는다. 앱이 이미 읽어 둔 열과 제약의 글을 쓰므로 조회가 늘지 않는다(Compact 형식에서 열을 아직 읽지 않았으면 한 번). 그래서 다른
  세션이 그 뒤에 바꾼 기본값은 테이블을 새로 고쳐야 줄바꿈이 맞는다(열의 설명도 전부터 그렇다).

한계:

- 줄바꿈 없이 끝나는 SQL Server 정의는 `GO` 앞에 줄바꿈이 하나 붙어 저장된다(전과 같음).
- Oracle 테이블의 DDL에서 열의 기본값, CHECK, 식 인덱스 안의 CRLF는 LF다(`DBMS_METADATA`). 여러 열에 같은 글이 있을 수 있어 글을 찾아 바꾸는 방법으로는 되돌리지 못한다. 설명(`COMMENT ON`)은 그대로다.
- CREATE 대상이 뷰의 정의 앞에 붙이는 주석(`-- 이름 소스`)은 플랫폼의 줄바꿈이다. 정의의 줄바꿈은 바뀌지 않지만, Windows에서 LF 뷰의 그 창에 입력하는 줄은 CRLF다. 수정에는 이 주석이 없다.

확인(2026-12-30, 이 브랜치 빌드, Docker 테스트 DB):

| 확인 | 결과 |
|---|---|
| CRLF 파일의 문자열 값, 함수 본문, 기본값 (PostgreSQL) | 전 LF, 지금 CRLF |
| 값에 CRLF, LF, CR이 든 INSERT 스크립트를 새 창에서 실행 | 세 값 모두 그대로 |
| 같은 스크립트를 LF, CRLF, 섞인 줄바꿈으로 (PostgreSQL·SQL Server·MySQL·MariaDB·Oracle 23개, CR만 있는 파일은 PostgreSQL·SQL Server 14개) | 문장, 오류 줄·열·자리, 표시, 커서, 묻는 대화상자가 같음. 다른 것은 PostgreSQL의 "위치: N"뿐 |
| 임의의 편집·되돌리기·다시 하기 252,000번, 임의의 파일 3,000개 | 기억한 줄바꿈이 모두 맞고, 고치지 않은 파일은 같은 글 |
| 5 MB(134,504문장) LF / CRLF / 섞임: 열기 | 861 / 1,000 / 487 ms |
| 같은 파일의 첫 문장 실행 | 2.8 / 2.6 / 2.8초 (문장 하나를 골라도 파일 전체를 살피는 시간) |
| CRLF, LF, 섞인 줄바꿈의 정의를 수정으로 열어 그대로 실행 (PostgreSQL 함수·프로시저·뷰, SQL Server·MySQL·MariaDB의 함수·프로시저·뷰·트리거, Oracle은 패키지까지) | 줄바꿈이 모두 그대로. 전에는 PostgreSQL 함수, SQL Server, Oracle이 LF가 됨 |
| 같은 개체의 CREATE 대상과 DDL 탭에서 열기 (61개) | 서버의 줄바꿈 그대로, 두 글이 같음 |
| CRLF, LF, 섞임, CR 파일을 `@include`, 창에서 열기, SQL 스크립트 작업의 `@include`, 작업의 파일로 실행 (PostgreSQL, SQL Server, MySQL, Oracle) | 네 길의 저장된 글이 같음. 다른 것은 위의 SQL Server CR 파일뿐 |
| 네 파일에 오류를 넣어 `@include` | 줄과 열이 같음 |

### 저장할 때 디스크의 파일과 비교

- SQL 파일의 창은 마지막으로 읽거나 쓴 바이트의 해시(SHA-256, `SqlFileContent.fileHash`)를 기억하고, 저장하기 바로 앞에 파일을 읽어 비교한다(`SqlEditorPanel.isFileChanged`).
  다르면 "… 파일이 디스크에서 바뀌었습니다. 이 창의 글로 바꾸시겠습니까?"를, 없어졌으면 "… 파일이 디스크에 없습니다. 이 창의 글로 다시 만드시겠습니까?"를 묻는다. 26.6.0까지는 묻지 않고 덮어써서 다른 프로그램이나 다른 사람의 변경이 사라졌다.
- 모두 저장, 창을 닫거나 앱을 끝낼 때의 저장, 다른 이름으로 저장에서 같은 파일을 고른 것도 같은 곳(`MainFrame.saveEditor`)을 지난다. 취소하면 저장하지 않은 것이므로 창도 닫히지 않는다.
- 무엇이 바꿨는지는 상관없다: 다른 프로그램, Git 명령, 라이브러리의 Save As나 설정 가져오기가 열린 파일 위에 쓴 것. 창이 다시 읽지 못한 파일(문자 집합을 알 수 없음)도 말없이 덮어쓰지 않는다.
  Scripts 도구 창은 열린 파일의 이름만 바꾸고 내용은 쓰지 않는다.
- 시각과 크기가 아니라 바이트를 비교한다. 시각만 바뀐 파일에는 묻지 않고, 시각과 크기가 같은 변경도 놓치지 않는다. 쓰려는 것과 이미 같은 파일이면 잃을 것이 없으므로 묻지 않는다.
- **닿지 않는 네트워크 폴더:** 저장은 전부터 EDT에서 하므로 Windows가 포기할 때까지 창이 멈춘다(없는 주소로 잼: 21초). 비교하려고 읽다가 실패하면 거기서 같은 오류를 보이고 끝내므로 기다리는 것은 전처럼 한 번이다.
- 비교와 쓰기 사이(몇 ms)에 바뀐 파일은 알아채지 못한다. 파일을 감시하지 않으므로 바뀐 것은 저장할 때에야 안다(쿼리 라이브러리의 Git 명령이 바꾼 파일은 바로 알린다, [swing-query-library.md](swing-query-library.md) "바뀐 SQL 파일의 창").
- 라이브러리 쿼리의 창은 머리말까지 비교하는 자기 물음이 있다([swing-query-library.md](swing-query-library.md)).

확인(2027-01-02, 작업 1488): 다른 프로그램이 바꿈(취소하면 파일 그대로, 바꾸기, 이어서 다시 저장은 묻지 않음), 시각만 바뀜, 창의 글과 같아짐, 같은 글을 UTF-16으로 바꿔 씀, 닫을 때, 모두 저장, 같은 파일로 다른 이름으로 저장,
지워짐, 폴더가 없음(오류), 닿지 않는 네트워크 폴더, 브랜치를 바꿔 없어진 파일, 끝낸 동안 바뀐 파일의 복원된 창, Pull이 읽을 수 없는 파일로 바꿈. 읽기 권한이 없는 파일은 확인하지 못했다.

### 많은 곳 찾기

찾는 글이 수만 곳에 있어도 찾기가 창을 멈추지 않는다(작업 1272). 26.6.0까지는 다음 찾기를 누를 때마다 30,000곳이면 1.6~2.3초, 한 줄에 3,000곳이면 4.8초 멈췄고, 한 줄에 10,000곳은 55초 안에 끝나지 않았다.

- 까닭: RSyntaxTextArea의 "모두 표시"가 일치하는 곳마다 남은 글을 새로 복사하고, 표시마다 화면의 자리를 계산했다. 한 줄이 길면 그 자리를 줄의 처음부터 다시 잰다. 그 일을 누를 때마다 처음부터 했다.
- 세기(`SearchMatches`): 글을 한 번만 훑는다. 찾은 자리를 모두 기억해 개수, 표시, 다음·이전 찾기, 바꾸기가 같은 것을 쓴다. 글과 찾는 조건이 같은 동안 센 것을 다시 쓴다. 입력, 실행 취소, 서식처럼 글이 바뀌면 문서가 알려 주어 버린다.
- 표시: 글에서 1,000곳, 한 줄에서 200곳까지다. 넘으면 표시하지 않고 대화상자가 "일치 항목 30,000개, 표시 안 함"이라고 한다. 개수는 언제나 모두 센 값이고, 다음 찾기는 전처럼 하나씩 고른다.
  일부만 표시하면 나머지에는 없는 것으로 보이므로 모두 표시하거나 하나도 표시하지 않는다.
- 글 전체로 찾는다(작업 1392). 26.6.0까지 다음 찾기, 이전 찾기, 바꾸기는 라이브러리가 커서 뒤(앞)의 글만 새 글로 보고 찾아 모두 바꾸기와 다른 곳에 섰다.
  - `^a`는 줄의 처음에서만 맞는다. 전에는 찾은 곳 바로 뒤의 `a`에도 섰다. `\b`, `(?<=a)b`, 단어 단위도 커서 앞의 글자를 본다.
  - `^`, `$`, `^$`, `a*`처럼 빈 곳에 맞는 정규식도 하나씩 넘어간다. 전에는 커서가 움직이지 않았다. 커서가 이미 빈 일치에 있으면 그다음으로 간다.
  - 일치하는 곳은 글의 처음부터 센 것이다. `aaa`에서 `aa`는 한 곳이라, 커서를 가운데에 두어도 뒤의 `aa`에 서지 않는다.
  - 이전 찾기가 끝으로 돌아갈 때 글의 마지막 글자까지 본다. 전에는 글의 맨 끝에서 끝나는 일치를 놓쳤다.
- 바꾸기는 고른 곳을 글 전체에서 찾은 그룹으로 바꾸고 다음 곳을 고른다. 고른 것이 없으면 커서 뒤의 첫 곳이다. 마지막까지 바꾸면 처음으로 돌아간다(전에는 정규식이면 돌아가지 않았다).
- 바꿀 내용에 없는 그룹(`$7`)이 있거나 끝이 `\`, `$`이면 대화상자에 알린다. 26.6.0까지는 화면에 아무 일도 없고 디버그 로그에만 남았다.
- 전과 다른 것
  - 대/소문자를 가리지 않는 정규식의 개수와 표시가 다음 찾기와 같다. 전에는 표시할 때 정규식까지 소문자로 바꾸어 `\S`를 `\s`로, `\D`를 `\d`로 세었다.
  - 잘못된 정규식은 "텍스트를 찾을 수 없습니다" 대신 "잘못된 정규식: …"이다. 라이브러리가 오류를 삼켜서 있던 문구가 나오지 않았다.
  - `İ`처럼 소문자로 바꾸면 길이가 달라지는 글자 뒤의 표시와 선택이 한 칸씩 밀리지 않는다.
- 남은 것
  - 자동 줄바꿈을 켠 30,000줄의 글에서는 한 번에 1.6초쯤 걸린다. 표시가 아니라 줄바꿈한 화면을 다시 재는 시간이다(표시 없이 찾기만 해도 같음).
  - 오래 되짚는 정규식(`(a+)+$`)은 창을 멈춘다. 전에는 누를 때마다 두 번(표시, 찾기) 훑었고, 이제 글이 같으면 처음에만 한 번이다.
  - 정규식에서 단어 단위를 켜면 정규식의 앞뒤에 `\b`를 붙인다. `a|b`는 `(a|b)`로 묶이지 않는다(전과 같음).

| 누를 때마다(ms, 첫 번째/그다음) | 전 | 지금 |
|---|---|---|
| 1,000곳 | 5 / 4 | 9 / 4 |
| 10,000곳, 정규식 | 261 / 284 | 9 / 0 |
| 30,000곳 | 2,298 / 1,779 | 6 / 1 |
| 30,000곳, 자동 줄바꿈 | 2,703 / 3,723 | 110 / 117 |
| 한 줄에 1,000곳 | 220 / 204 | 0 / 0 |
| 한 줄에 1,000곳, 자동 줄바꿈 | 455 / 435 | 1 / 1 |
| 5 MB 글의 끝에서 정규식, 다음 찾기 | 69 / 1 | 68 / 0 |
| 5 MB 글의 끝에서 정규식, 이전 찾기 | 60 / 53 | 0 / 0 |

### 모두 바꾸기

바꾸기 전의 글 전체에서 일치하는 곳을 모두 찾아 한 번에 바꾼다(작업 1383, `SearchMatches.replaceAll`).

- 까닭: 26.6.0까지 쓴 RSyntaxTextArea의 모두 바꾸기는 하나 바꿀 때마다 나머지 글을 새 글로 보고 다시 찾았다. 그래서 나머지 글의 첫 자리가 줄과 낱말의 시작이 되고, 바로 앞 글자는 보지 못했다.
  곳마다 커서를 옮겨 화면도 다시 쟀다.

| 찾기 → 바꾸기 | 글 | 26.6.0까지 | 지금 |
|---|---|---|---|
| `^` → `-- ` | `a⏎bc⏎d` | `-- a-- ⏎-- b-- c-- ⏎-- d` | `-- a⏎-- bc⏎-- d` |
| `^a` → `X` | `aab⏎aba` | `XXb⏎XbX` | `Xab⏎Xba` |
| `^\s*` → 공백 2칸 | `a⏎ b` | `  a  b` | `  a⏎  b` |
| `\bfoo` → `X` | `foofoo foo` | `XX X` | `Xfoo X` |
| `(?<=a)b` → `X` | `abab ab` | `aXab aX` | `aXaX aX` |
| `(?<!a)b` → `X` | `bbab` | `XXaX` | `XXab` |
| `a*` → `X` | `baac` | `XbXcX` | `XbXXcX` (Java, Perl과 같음) |

- 그대로인 것: 글자 그대로 찾기(대/소문자, 단어 단위), `$`, `^(\w+)$`, `\s+$`, `\n`, `^$`, 바꿀 글의 `$1`과 `\n`·`\t`, 실행 취소 한 번, 읽기 전용이면 바꾸지 않음.
  없는 그룹(`$7`)이나 끝의 `\`는 전처럼 오류이고, 바꿀 글을 모두 만든 뒤에 고치므로 글은 그대로다.
- 바뀐 줄마다 한 번 고친다. 글 전체를 한 번에 바꾸면 바뀌지 않은 줄의 접힘, 오류 표시, 여백의 아이콘과 `SqlDocument`가 기억한 줄바꿈을 잃는다. 한 곳마다 고치면 긴 한 줄을 그때마다 다시 잰다.
- 전과 다른 것(위의 표 말고)
  - 커서가 마지막으로 바꾼 글 바로 뒤에 선다. 전에는 한 글자 더 뒤였다.
  - 접힌 곳 안을 바꿔도 접힌 채로 둔다. 커서가 서는 마지막 곳만 펼친다. 전에는 바꾼 곳이 있는 접힘이 모두 펼쳐졌다.
  - 잘못된 정규식은 "0개를 바꿨습니다" 대신 "잘못된 정규식: …"이다.
  - 탭을 공백으로 바꾸는 설정이면 바꿀 글의 탭도 입력한 탭처럼 다음 탭 자리까지의 공백이 된다. 전에는 바꾸기 전 글의 길이로 셈해 한 칸씩 어긋났고, `\S+`처럼 넣은 공백 둘레에 다시 맞는 정규식은 끝나지 않았다.
  - 낱말 끝의 `Σ`도 대/소문자를 가리지 않고 찾는다.
- 실행 취소도 빠르다([swing-sql-editor-ergonomics.md](swing-sql-editor-ergonomics.md) "많은 줄의 실행 취소").

| 모두 바꾸기(ms) | 전 | 지금 |
|---|---|---|
| 3,000줄에 한 곳씩 | 796~1,625 | 353 |
| 3,000줄, 정규식 | 308~1,254 | 57 |
| 10,000줄 | 6,200~7,200 | 245~470 |
| 30,000줄 | 45초 안에 끝나지 않음 | 359~749 |
| 한 줄에 1,000곳 | 14,900~16,000 | 11 |
| 한 줄에 10,000곳 | 재지 않음 | 41 |
| 200줄, 자동 줄바꿈 | 4,982~5,825 | 22 |
| 500줄, 자동 줄바꿈 | 30,170 | 39 |
| 1,000줄, 자동 줄바꿈 | 60초 안에 끝나지 않음 | 69 |

### 대화상자와 패널의 줄바꿈

편집기 밖의 `SqlTextArea`(대화상자의 글 상자, 패널의 원본·미리 보기)도 문서에 `\n`만 둔다(앱 변경 #223). Swing 문서(`setText`)는 줄바꿈을 바꾸지
않으므로, 서버 글이나 모델이 만든 글이 CRLF이면 CR이 문서에 남아 End가 CR 뒤에 서고(Col이 하나 큼) 입력한 줄만 LF가 된다.

- 서버로 돌려보내는 글 상자: SQL Server 에이전트 작업 단계 명령(`AgentJobStepDialog`), MySQL·MariaDB 이벤트 본문(`MySQLEventDialog`),
  Oracle 작업의 PL/SQL 블록(`OracleJobDialog`), pg_cron 명령(`PgCronJobDialog`). 넣을 때 `SqlFileContent.toEditorText`, 보낼 때
  `SqlFileContent.fromEditorText(글, 원래 글)`: 고치지 않았으면 원래 글 그대로(서버에 보내는 문장이 없다), 고쳤으면 원래 글의 줄바꿈(첫 줄바꿈이
  `\r\n`이면 CRLF)으로 되돌린다. SSMS 등 Windows 도구가 저장한 CRLF 글을 고치면 서버에 CRLF로 가고, LF 글은 LF로 간다.
  고치기 전에는 입력한 줄만 LF라 CRLF·LF가 섞여 저장됐다. 문서 필터로 모든 `SqlTextArea`에서 바꾸지 않은 것은 이 대화상자들이 서버 글을 그대로
  비교해(문자열 같음) 바뀐 것만 보내기 때문이다: 바꾸기만 하면 열고 OK만 눌러도 SQL Server는 모든 단계를 지우고 다시 만들고, MySQL은
  `ALTER EVENT … DO`, Oracle은 `job_action`을 다시 쓴다.
- 읽기 전용 미리 보기: 스크립트 미리 보기(`ScriptPreviewDialog`, `SQLUtils.generateScript`는 플랫폼 줄바꿈), 실행 확인(`SqlConfirmDialog`),
  Agent 확인(`AiConfirmationDialog`), 세션 관리자의 쿼리(`SessionManagerPanel`, 서버가 받은 글 그대로), Query Manager와 트랜잭션 기록의 문장
  (`QueryManagerPanel`, `TransactionLogDialog`)은 `toEditorText`로 바꿔 넣는다. 같은 글이면 다시 넣지 않는 비교도 바꾼 글로 한다.
- 줄 번호를 서버와 맞추는 원본: 실행 추적(`ExecutionTracePanel`, `sys.sql_modules.definition`)과 프로시저 디버거(`ProcedureDebuggerPanel`)는
  CRLF만 `\n`으로 바꾸고 홀로 있는 CR은 둔다. SQL Server(`ERROR_LINE`)와 PostgreSQL(오류 문맥의 line)은 홀로 있는 CR을 줄로 세지 않으므로
  (CR로만 줄을 나눈 루틴에서 1/0의 줄이 둘 다 1), CR까지 바꾸면 추적·중단점 줄이 문서의 줄과 어긋난다.
- 바꾸지 않은 곳(CR이 들어올 곳이 없음): 유지 관리 미리 보기(`MaintenanceCommand`가 `\n`으로 잇고 문장은 코드가 만듦), 실행 기록·매개변수
  창(편집기 글), 템플릿 패턴(XML로 읽음), Options 미리 보기(고정 글), 텍스트 비교(`TextDiff`가 `\R`로 줄을 나눔). Agent 답의 코드 블록(`AiMarkdownView`)은
  공급자의 답 글이라 확인하지 않았다.
- 서식기 들여쓰기(`IndentFormatter.formatSpace`, model.sql): 주석 뒤 공백 토큰에서 마지막 줄바꿈을 `System.lineSeparator()`로 찾아, Windows에서
  `\n`만 있는 편집기 글은 한 줄 주석 다음 줄이 사용자의 들여쓰기를 그대로 남겼다(`SELECT a, -- c` 다음 `   b`가 Default 서식에서 4칸이 아니라
  3칸, Compact에서 0칸이 아니라 3칸). `\n`으로 찾도록 고쳤다(`\r\n`도 `\n`으로 끝나므로 CRLF 글의 결과는 같다).

### 템플릿

- SWT 템플릿(`SQLTemplatesRegistry`, `SQLTemplateStore`)은 JFace 템플릿 저장소라 SWT UI 플러그인에만 있다. 필요한 부분만 `SqlTemplates`로 다시 만들었다.
- 기본 템플릿: SWT `templates/default-templates.xml`의 다섯 개(scount, swhere, scgb, sob, sf — 같은 id·내용)와 Chromite의 sel, ins, upd, del.
- 사용자 템플릿은 SWT와 같은 작업 공간 설정 파일 `templates.xml`(`DBConfigurationController`)에 JFace `TemplateReaderWriter` 형식으로 둔다.
  id 없는 항목 = 사용자 템플릿, 기본 템플릿과 같은 id = 바꾼 기본 템플릿, `deleted="true"` = 지운 기본 템플릿. 같은 작업 공간의 SWT 제품과 함께 쓸 수 있다.
- 넣기: 커서 바로 앞 단어가 템플릿 이름이면 Tab이 템플릿으로 바꾼다. `${name}`은 이름 글자로 넣고 첫 변수를 선택한다. `$$`는 `$`.
  여러 줄 템플릿은 현재 줄 들여쓰기를 잇는다.
  자동완성 목록이 떠 있을 때 템플릿 이름 뒤의 Tab은 목록을 닫고 템플릿을 넣는다(Enter는 그대로 제안을 넣음, `SqlCompletionPopup`의 작은 연결 지점).
- 변수 세션(`SqlTemplates.Session`, 2026-11-28 VOC V190): SWT linked mode처럼 같은 이름 변수의 모든 자리가 함께 바뀐다(한 자리를 고치면 문서 필터가
  같은 편집을 다른 자리에도 하고, 여럿을 바꾼 편집은 되돌리기 한 번). Tab은 글 순서로 다음 변수로, 마지막 변수 뒤에는 `${cursor}`(없으면 템플릿 끝)로 간다.
  그 끝 자리에서 누른 Tab은 보통 Tab이고 세션이 끝난다(템플릿이 자기 이름으로 끝나도 다시 펼치지 않는다). 끝 자리에서 무엇이든 고쳐도 세션이 끝난다.
  Shift+Tab은 앞 변수로, 첫 변수에서는 끝 자리로, 끝 자리에서는 마지막 변수로 간다(SWT 템플릿의 맨 위 linked mode는 순환이 켜져 있고 끝 자리가
  마지막 Tab 자리라 첫 변수의 Shift+Tab이 끝 자리로 갔다. 끝 자리의 Tab은 위처럼 보통 Tab이므로 이렇게 해도 끝 자리에서 다시 펼치는 일은 없다).
  Shift+Tab으로 테이블·열 변수에 들어가도 Tab처럼 이름 목록이 뜬다. 캐럿(선택)이 변수 자리 안이나 끝 자리에 있을 때 Esc는 세션을 끝내고 캐럿은 그
  자리에 둔다(SWT와 같다, `Session.isAtPosition`). 이름 목록이나 자동완성 목록이 떠 있으면 첫 Esc는 목록만 닫고(목록의 키 처리가 Esc를 먹는다), 다음
  Esc가 세션을 끝내며, 그 뒤의 Esc는 세션이 없을 때와 같다. 편집기의 Esc 동작은 세션이 있고 캐럿이 그 자리에 있을 때만 켜지고, 그 밖에는 키가 부모
  창의 키로 그대로 넘어간다: 템플릿을 채운 뒤 글의 다른 곳을 눌러 캐럿을 옮겼으면 사용자는 템플릿을 떠난 것이라(SWT는 그때 linked mode를 나왔다)
  Esc를 세션이 가져가지 않는다(대화상자 안의 편집 영역에서 첫 Esc가 대화상자를 닫는다). 그 남은 세션은 밖의 편집이나 다른 곳의 Tab·Shift+Tab에서
  끝나고, 캐럿을 다시 변수에 두면 Esc가 다시 세션을 끝낸다. 아직 오지 않은 이름 목록은 보이는 것이 아니라 Esc 한 번에 버려지고 세션도 끝난다. 변수 밖을 고치거나(입력, 되돌리기 포함) 다른 곳에서 Tab·Shift+Tab을 누르면 세션이 끝나고 그 키는 보통 Tab·내어쓰기다.
  세션 밖의 Shift+Tab은 그대로 내어쓰기(여러 줄 선택이면 모든 줄)이고, 열 선택 중의 Shift+Tab도 예전처럼 걸친 줄을 보통 선택으로 바꾼 뒤 내어 쓴다
  (`SqlColumnSelection.LINE_ACTIONS`에 편집기의 Shift+Tab 바인딩 이름 `SqlTextArea.BACK_TAB_ACTION`). SWT linked mode와 다른 점은 하나다: SWT는 끝
  자리도 Tab 자리여서 거기서 Tab을 누르면 첫 변수로 돌아갔다(VOC V190에서 끝 자리의 Tab은 보통 Tab으로 정했다). 변수 자리의 오프셋은 Swing
  `Position` 대신 세션이 편집마다 직접 고친다: `Position`은 바꾼 변수 자리가 빈 범위로 줄고, 템플릿 끝은 바로 뒤에 친 글까지 늘어 다음 템플릿 이름의
  Tab을 가로챘다.
- 테이블·열 이름 변수(2026-12-15, 앱 변경 412, `SqlTemplateValues`): 변수는 SWT JFace 문법 `${이름:형식(인자)}`이고, 형식이 없으면 이름이 형식이다.
  SWT 해석기(`SQLEntityResolver`, `SQLAttributeResolver`)처럼 형식 `table`은 창 세션의 현재 스키마(없으면 현재 데이터베이스, 그것도 없으면 연결)의 테이블·뷰
  이름, `column`은 인자로 준 변수(없으면 `table`)에 쓴 테이블의 열 이름이다. 그 변수에 들어가면(템플릿을 넣을 때, Tab, Shift+Tab) 이름 목록이 변수 아래에
  뜨고, 위·아래·Enter·Esc나 클릭으로 고른다. 캐럿이 움직이거나 편집기가 포커스를 잃거나 숨으면(다른 창으로 전환, 탭 닫기) 닫힌다. 고른 이름은 같은 이름의 모든 자리에 들어간다(linked mode 그대로). 이름은 백그라운드 작업이 모델
  캐시에서 읽고(테이블 이름은 방언대로 따옴표, 열 이름은 숨은 열 제외), 읽는 동안 보인 목록을 닫는 일(Esc, 캐럿 이동, 포커스 잃음, 편집기 숨음)이
  있었으면 늦게 온 목록은 버린다. 도착했을 때도 같은 변수를 고르고 있고 편집기가 보이며 포커스를 가졌을 때만 보인다. 읽기는 멈추지 않는다(중간에 멈추면
  모델 캐시에 일부만 남을 수 있다). 창이 아직
  실행하지 않아 자기 세션이 없으면 완성처럼 연결의 기본 세션으로 읽는다(연결도 세션도 열지 않는다). 연결이
  없거나 테이블 변수가 비었거나 이름이 없으면 목록 없이 지금처럼 변수 이름 글자가 남는다. 기본 템플릿은 그대로다(SWT 기본 템플릿도
  `${table}`, `${column}`을 쓴다). `scgb`처럼 열 변수가 테이블 변수보다 앞이면 열 변수에 들어갈 때 테이블 변수에는 아직 이름 글자 `table`이 있어 그 이름의
  테이블을 찾으므로 목록이 없다. 테이블을 고른 뒤 Shift+Tab으로 열 변수로 돌아가면 고른 테이블의 열 목록이 뜬다. SWT는 템플릿을 넣을 때 테이블 변수에
  첫 테이블 이름을 미리 넣고 그 열을 열 변수의 값으로 넣었다(여기서는 미리 넣지 않는다). 기본 템플릿 가운데 이 모양은 `scgb`뿐이다.
- 템플릿 목록(Ctrl+Shift+X, 예전 Ctrl+K Ctrl+X)에서 고른 템플릿은 선택(없으면 캐럿 자리)을 바꾼다. 예전에는 이름을 캐럿에 넣은 뒤 캐럿 앞 낱말을 템플릿 이름으로 보고 지워,
  `from` 바로 뒤에서 고르면 `from`까지 사라졌다.
- Options > Templates: 목록과 이름·설명·내용·사용 여부 편집, New, Remove, Restore Defaults(기본 템플릿을 원래대로, 사용자 템플릿은 그대로). OK에서 저장.
  내용 칸은 쿼리 창과 같은 SQL 편집 영역이지만 템플릿 키는 끈다(`SqlTextArea.disableTemplates`): Tab은 보통 Tab, Ctrl+Shift+X(템플릿 목록)는 아무것도 하지 않는다.
  예전에는 내용에 템플릿 이름(자기 이름 포함)을 치고 Tab을 누르면 그 템플릿이 펼쳐져 `${변수}`가 이름 글자로 바뀐 채 저장됐다.

### 매개변수

- SWT의 `SQLEditorParametersProvider` + `SQLQueryParameterBindDialog`를 옮겼다. 엔진의 `SQLScriptContext`에 `QueryParameterBinder.ScriptProvider`
  (`SQLParametersProviderBase`, 2026-11-08 전에는 `SqlParameterDialog.Provider`)를 넘기면, 스크립트 변수·기본값으로 채워지지 않은 매개변수가 있을 때만
  엔진이 부른다(작업 스레드에서 EDT 대화상자를 열고 기다림). 대화상자는 Query Library와 같은 `QueryParameterDialog`의 스크립트 모드다(위에 그 문장, 줄마다 입력란).
- 값은 SWT와 같이 SQL 글자로 문장에 들어간다(문자열은 따옴표). 이름이 같은 매개변수는 한 줄. 마지막 값은 DBeaver의 `SQLQueryParameterRegistry`
  (`parameter-bindings.xml`)에 저장되어 다음에 미리 채워진다. 단추는 SWT와 같은 Execute, Ignore(이 스크립트 끝까지 매개변수 무시), Cancel.
- 값이 저장되지 않던 근본 원인: `BasePlatformImpl.getLocalConfigurationFile`은 작업 공간 `.metadata/.config/<파일>` 경로를 돌려주는데
  폴더를 만들지 않고, 호출하는 쪽(매개변수 바인딩, 열·필터 상태 등)은 모두 그 파일을 바로 쓴다. SWT 제품에서는 다른 설정 저장이 먼저 폴더를 만들어 드러나지 않았고,
  Swing 제품의 새 작업 공간에서는 `NoSuchFileException`으로 저장되지 않았다(`.metadata/.log`). 호출하는 곳마다 고치지 않고 경로를 주는 쪽에서 폴더를 만든다.
- 쿼리 라이브러리의 매개변수 입력과 하나로 합쳤다(2026-11-08, [swing-query-library.md](swing-query-library.md) "매개변수 대화상자와 바인딩 하나로").
  값이 SQL 글자로 들어가는 것, 값 기억, Execute / Ignore / Cancel은 그대로다. 표 대신 입력란이라 Enter가 Execute다.
- Cancel: 엔진(`SQLQueryExecuteJob`)은 매개변수 채우기가 취소되면(`fillQueryParameters`가 false) 오류 없이 스크립트를 멈추고 Job은
  OK 상태("SQL job completed")로 끝난다. 실행 확인 대화상자의 취소도 같다. 그래서 상태 줄이 "Query executed successfully"였다.
  엔진이 이 두 경우를 `isCanceledByUser()`로 알리고, 편집기는 그때 취소 상태("Query was canceled", Messages에 "Query was canceled by user.")를 보인다.
  Job 상태는 바꾸지 않았다: SWT `SQLQueryJob`이 같은 엔진을 쓰고 그 동작(오류·취소 표시 없음)은 그대로 둔다.

### 상태 줄

- 서버, 사용자, DB/스키마, 경과 시간, 행 수는 P1에서 이미 `QueryStatusLine`에 있다. SQL Server 도구의 Ln/Col을 끝 칸으로 더했다(편집 영역의 커서 리스너).

## upstream·기존 코드 대비 변경점

- DBeaver 파일: `SQLServerDataSource.getAdapter`에 계획기 어댑터(저작권 줄 아래 Chromite 수정 표시, 클래스 Javadoc 추가),
  `BasePlatformImpl.getLocalConfigurationFile`이 작업 공간 설정 폴더를 만듦(위 "매개변수"), `IndentFormatter.formatSpace`가 주석 뒤 줄바꿈을
  `\n`으로 찾음(위 "대화상자와 패널의 줄바꿈", 클래스 Javadoc 추가).
- Chromite 기존 파일(작은 연결 지점):
  - `SqlEditorPanel`: 실행 계획(도구 막대 단추, Ctrl+L 동작, 실제 계획 켜기·끄기, 수신기 감싸기), 기록 남기기, 매개변수 제공자, 편집 영역 키(편집 명령, 두 번 누르는 키, 템플릿 Tab), 커서 위치.
  - `MainFrame`: Execution plan 탭, Query 메뉴 4항목(예상 계획, 계획 불러오기, 실제 계획 포함, Query History…), Edit > Advanced 하위 메뉴, `Host.showPlan`.
  - `OptionsDialog`: Formatting 두 줄, Query History 한 줄, Templates 탭.
  - `QueryStatusLine`: Ln/Col 칸. `SqlCompletionPopup`: 템플릿 이름 뒤 Tab.
- `ResultSetGrid`, `QueryResultsView`, `ResultSetGridReceiver`는 바꾸지 않았다(계획 결과 집합은 감싸는 수신기에서 걸러 냄).

## 미룬 일

- ~~그래픽 계획 도면~~: 2026-11-07 "실행 계획 세 보기"로 더함.
- 원본 보기의 서식 맞춤(SQL Server showplan XML 들여쓰기): 요청이 "서버가 돌려준 그대로"라 넣지 않았다. 지금은 긴 줄을 화면에서만 접는다.
- ~~MySQL/MariaDB 그래픽 보기의 중간 노드 비용~~: 2026-11-07 `MySQLPlanNodeJSON.getNodeCost`가 자식 비용을 소수로 더하도록 고침(`long`으로 더해 하위 트리 비용이 0,
  뿌리에 문장 비용 전체가 몰렸다). [model-fixes.md](model-fixes.md) "MySQL/MariaDB 계획의 비용". 2026-11-08 다시 확인(MariaDB 11, `t1 JOIN t2`):
  `nested_loop#1` 하위 트리 비용 0.205, `nested_loop#2` 0.981, 그림은 `t1` 17%·`t2` 83%(합 100%), 중간 노드 0%.
- ~~Oracle 적응 계획: PLAN_TABLE에는 쓰이지 않는 행도 있어 트리·그림에 함께 보인다.~~ 2026-11-08 고침(위 "Oracle 적응 계획").
- 문장 머리말의 누락 인덱스 줄을 눌러 CREATE 문을 편집기로 여는 동작(SQL Server 도구에는 있음): 요청 범위 밖.
- PostgreSQL·MySQL/MariaDB 등의 실제 계획: `EXPLAIN ANALYZE`(MariaDB `ANALYZE FORMAT=JSON`)는 결과를 보이려면 문장을 한 번 더 실행해야 해서
  토글을 끈다(2026-11-08 사용자 결정). 하지 않기로 했다([roadmap-post-1.0.md](roadmap-post-1.0.md) 13번).
  PostgreSQL에서 사용자가 직접 친 `EXPLAIN ANALYZE`의 계획은 보인다(위 "직접 친 EXPLAIN의 계획").
- ~~템플릿 변수의 같은 이름 동시 편집(linked mode)~~: 2026-11-28 더함(VOC V190, 위 "템플릿"). 문맥 값 제안(테이블·열 이름 목록)은 2026-12-15 더함(앱 변경 412).
- 매개변수 대화상자의 Cancel은 그 문장을 실행하지 않고 끝내지만, 엔진이 이를 오류나 취소로 알리지 않아 상태 줄은 "Query executed successfully"로 남는다(실행 엔진 `SQLQueryExecuteJob`의 결과 보고를 바꿔야 함).

## 확인 (2026-11-06)

빌드: `mvn -B clean package -f product/aggregate/pom.xml -T1C -Pproduct-chromite-swt,product-chromite-swing` → `BUILD SUCCESS`.
빌드한 Swing 제품을 개인 작업 공간으로 띄우고, 로컬 테스트 DB(PostgreSQL 17, SQL Server 2022, MariaDB 11)에 `chr_sql_editor_plus` DB를 만들어
`customers`(500행), `orders`(20,000행, `customer_id` 인덱스)로 확인했다. 다른 프로그램이 Windows 전경 창을 계속 잡고 있어 키 입력 대신
시험용 Java 에이전트(제품에 넣지 않음, 작업 폴더에만 있음)가 EDT에서 메뉴·단추·키 이벤트를 보내는 방법으로 조작했다(키 이벤트는 편집 영역에 직접 보내 바인딩·리스너를 그대로 탄다).

| 항목 | 결과 |
|---|---|
| SQL Server 예상 계획(Ctrl+L) | 두 문장 배치: 문장 노드 2개, Sort/Stream Aggregate/Nested Loops/Hash Match/Clustered Index Scan·Seek, 비용 %(Scan 52.1%), 술어·출력 열·Seek 술어 |
| SQL Server 실제 계획(Ctrl+M + F5) | 결과 3행 + 10행, 계획 2개(문장마다), 실제 행·시간·실행 수. Messages에 계획 결과 집합의 "(1 row affected)"가 없음 |
| PostgreSQL 예상 / 실제 계획 | `EXPLAIN (FORMAT XML)` 노드(Hash Join, Bitmap Heap/Index Scan, Seq Scan), 실제 계획은 머리말 "Actual", Time 열에 실행 시간 |
| MariaDB 예상 계획 / Ctrl+M | `EXPLAIN FORMAT=JSON` 노드. Ctrl+M로 실행하면 계획기가 ANALYZE를 모르므로 "Estimated"로 표시 |
| 쿼리 기록 | 세 DB의 실행이 남고 앱을 다시 시작해도(새 빌드 포함) 10개 그대로. 찾기 "seoul" 4개, 연결 MSSQL과 함께 3개. Open in Editor가 기록의 연결로 새 쿼리 창을 엶 |
| 서식·편집 | Ctrl+K Ctrl+D 서식, Ctrl+Shift+U/L 대소문자, Ctrl+K Ctrl+C/U 주석(MariaDB는 방언 기호 `-- `), Options Keyword case Upper 후 Ctrl+Shift+F에서 키워드만 대문자 |
| 템플릿 | `sel`+Tab → `select * from table;`(table 선택), `upd`+Tab 후 Tab으로 변수 이동, 들여쓰기 유지, 템플릿 이름이 아닌 단어의 Tab은 그대로 탭. Options에서 만든 `cnt`가 `templates.xml`에 저장되고 바로 쓰임 |
| 매개변수 | `:cid`, `:cname`(같은 이름 두 번은 한 줄) 값 입력 후 2행 결과, 값이 `parameter-bindings.xml`에 저장되고 다음 실행에 미리 채워짐 |
| 상태 줄 | 서버, 사용자, DB/스키마, 시간, 행 수, Ln/Col |

회귀 테스트는 실행하지 않았다.

## 확인 — 여러 문장 템플릿과 자기 이름 (2026-11-28, VOC V190)

사용자 보고: "템플릿에 여러 쿼리가 있으면 동작을 잘 안 한다, 템플릿 쿼리 안에 템플릿 이름이 있으면 그런 것 같다". 고치기 전 빌드와 고친 빌드를 같은 작업 공간
(Options에서 만든 템플릿 7개)으로 띄워 시험용 EDT 에이전트(제품에 넣지 않음)로 키를 보내 확인했다. 실행은 테스트 DB(PostgreSQL 17, SQL Server 2022,
Oracle 1521)에서 SELECT와 빈 PL/SQL 블록만 썼다.

| 경우 | 고치기 전 | 고친 뒤 |
|---|---|---|
| 자기 이름으로 끝나는 템플릿(`emp` = `select * from emp`) + Tab, Tab | `select * from select * from select * from emp` | 한 번 펼친 뒤 Tab은 보통 탭 |
| 같은 변수 두 번(`dept`: `select … ${deptno};` / `delete … ${deptno};`)에 10 | `delete from dept where deptno = deptno;` | 두 문장 모두 10 |
| 여러 문장 + `${cursor}`(`multi`) | 마지막 변수 뒤 Tab이 첫 변수로 돌아가고(빈 자리) `${cursor}`에 가지 않음, 둘째 문장 `table` | 둘째 문장도 `orders`, 마지막 변수 뒤 Tab이 `${cursor}` 줄로 |
| 템플릿을 채운 뒤 Enter, `sel` + Tab | 펼치지 않고 첫 템플릿 변수로 돌아감 | `sel`이 펼쳐짐 |
| Ctrl+K Ctrl+X를 `select * from` 바로 뒤에서 | `from`이 지워짐 | 캐럿 자리에 넣음, 선택이 있으면 선택을 바꿈 |
| Options 내용 칸에서 `dept` + Tab | 템플릿이 펼쳐져 `${deptno}`가 `deptno`로 바뀜 | 보통 탭 |
| 펼친 글 실행(F5, 문장마다 Ctrl+Enter) | `GO`(SQL Server), `/`(Oracle) 두 문장 | 같음. 연결 새로 고침 뒤에도 같음 |
| 저장, 다시 시작 | 내용 그대로 | 같음(저장 형식은 바꾸지 않음) |

되돌리기(Ctrl+Z)는 두 자리를 함께 되돌리고 세션을 끝낸다. 그 뒤의 입력은 한 자리에만 들어간다.
회귀 테스트는 실행하지 않았다.

## 확인 — 실행 계획 세 보기 (2026-11-07)

빌드: `mvn -B clean package -f product/aggregate/pom.xml -T1C -Pproduct-chromite-swing` → `BUILD SUCCESS`, `java tools/jre/BundleJre.java windows-x64` → 런타임 설치.
빌드한 제품을 개인 작업 공간으로 띄워 한국어(OS 기본)와 `-nl en`, 라이트·다크에서 시험용 EDT 에이전트(제품에 넣지 않음)로 조작했다.
DB는 로컬 테스트 DB에 만든 `chr_plan_three_views`(`chr_plan_customer` 5,000행, `chr_plan_order` 200,000행(MariaDB 50,000, Oracle 100,000), `customer_id` 인덱스,
SQL Server는 통계를 다시 계산하지 않는 `chr_plan_stale`)이다.

| 항목 | 결과 |
|---|---|
| SQL Server 예상 계획(네 문장 일괄 처리) | 문장마다 그림 하나, 머리말 일괄 처리 기준 30% / 1% / 69% / 0%. 조인 + Key Lookup(97%, 오류 색 강조) + Sort, `N'…'` 비교의 암시적 변환 경고(SELECT 상자 배지), 누락 인덱스 머리말(영향 94, `CREATE NONCLUSTERED INDEX … ([status], [amount])`), 쉼표 조인의 "조인 조건자 없음" 배지 |
| SQL Server 실제 계획 | 실제 / 예상 행(`240 / 예상 255 (94%)`), 오래된 통계의 어긋남(`40,000 / 예상 1`, 경고 색), `MAX_GRANT_PERCENT = 0` 정렬의 디스크 넘침(`SpillLevel=8`)과 메모리 부여 경고 |
| PostgreSQL EXPLAIN / EXPLAIN ANALYZE | Hash Join(Inner) + Parallel Seq Scan(71%) + Hash + Seq Scan, Gather Merge(병렬 아이콘), 실제 행 = 루프 값 × Actual-Loops(40,000), 원본은 EXPLAIN XML |
| MariaDB | JSON 노드(select → filesort → temporary_table → nested_loop → table `c (range)`/`o (ref)` Seek 아이콘), 원본 JSON |
| Oracle | `SELECT STATEMENT`, `SORT (ORDER BY)`, `HASH JOIN`, `NESTED LOOPS`, `TABLE ACCESS (BY INDEX ROWID BATCHED)`(Lookup), `INDEX (RANGE SCAN)`(Seek), 원본은 DBMS_XPLAN 글자 |
| 선택·속성 | 그림의 Key Lookup·Parallel Seq Scan 상자를 누르면 오른쪽 속성 표에 모든 속성(SQL Server 예상 실행 횟수 254.93, PostgreSQL 계획 속성 전체) |
| 도구 설명 | 상자: 연산·논리 연산·개체·비용·예상 행·하위 트리 비용·조건자·경고, 화살표: 행 수 (창 캡처에는 도구 설명 창이 담기지 않아 글자로 확인) |
| 원본 보기 | 복사 → 클립보드에 showplan XML, 다른 이름으로 저장… → `.xml` 확장자를 붙여 저장(PostgreSQL), 여러 계획이면 `쿼리 N` 목록 |
| 보기 기억 | 트리를 고르고 다시 시작 → 설정 `plan.view=TREE`, 새 계획 탭이 트리로 열림 |

회귀 테스트는 실행하지 않았다.

## 변경 이력

- 2026-11-06 최초 작성: 실행 계획(예상·실제, SQL Server 계획기), 쿼리 기록, SQL 서식·편집 명령, 템플릿, 매개변수 대화상자, 상태 줄 Ln/Col.
- 2026-11-06 실행 계획 표: 열이 너무 좁아 연산 이름이 잘리던 문제. 열을 내용에 맞추고 넘치면 가로 스크롤.
- 2026-11-06 매개변수 대화상자 Cancel 뒤 "Query executed successfully"가 보이던 문제: 엔진이 사용자 취소를 `isCanceledByUser()`로 알림.
- 2026-11-07 계획 단추와 Actual Plan 토글이 메인 창 둘째 줄의 SQL Editor 도구 막대로 옮겨짐(사용자 결정). [swing-frontend.md](swing-frontend.md) "SQL Editor 도구 막대".
- 2026-11-07 실행 계획 세 보기(사용자 결정): 그래픽(연산자 그림, 비용·행·경고·예상 어긋남), 트리, 원본(복사·저장) 보기 전환과 마지막 보기 기억.
  SQL Server 계획 모델이 경고·누락 인덱스·예상 실행 수를 읽고 키 조회를 Key Lookup으로, Oracle 계획 원문을 DBMS_XPLAN 글자로. "미룬 일"의 그래픽 계획 도면 항목을 닫음.
- 2026-11-07 MySQL/MariaDB 계획의 중간 노드 비용(#70): 모델이 자식 비용을 소수로 더함. "미룬 일"의 항목을 닫음.
- 2026-11-08 Oracle 적응 계획(#71): `OTHER_XML`의 display_map으로 쓰지 않는 행을 빼고 보이는 부모로 다시 이음. "미룬 일"의 항목을 닫음. #70을 MariaDB에서 다시 확인.
- 2026-11-08 매개변수 대화상자를 Query Library의 `QueryParameterDialog`(스크립트 모드)로 합치고 `SqlParameterDialog`를 지움. 엔진 제공자는 `QueryParameterBinder.ScriptProvider`.
  바인딩한 실행의 기록은 리터럴 대신 `:name` 글자와 값. "미룬 일"의 대화상자 통합 항목을 닫음.
- 2026-11-08 실제 계획 토글을 Oracle·Altibase로(사용자 결정, "실제 계획 토글을 Altibase·Oracle로"): 어댑터를 실행 단위(`startRun`/`Run`)로 바꾸고 엔진 훅
  `afterStatementExecuted`를 더함. Oracle은 `statistics_level = ALL` + 커서 계획(`OracleActualPlanProvider`, `OracleActualPlanNode`), Altibase는 드라이버
  `EXPLAIN PLAN = ON`(`AltibaseActualPlanProvider`). 어댑터가 없는 연결에서 SELECT를 `EXPLAIN ANALYZE`로 다시 실행하던 실제 계획을 지우고 토글을 끔(도구 설명에 이유).
- 2026-11-09 실제 계획 포함의 macOS 키 ⇧⌘M(⌘M은 최소화, 앱 변경 #24, `chromite/mac-ui`, [shortcuts.md](shortcuts.md)).
- 2026-11-12 실제 계획 토글 점검(앱 변경 #58, "실제 계획 토글 점검"): Oracle은 커서를 드라이버의 SQL_ID로 찾음(최대 행 수에 닿은 쿼리의 계획이 나오지 않던 것),
  SQL Server는 켜기 전에 SHOWPLAN 권한을 확인(권한 없는 로그인에서 모든 문장이 오류 262로 실패하던 것), 실행 계획 탭의 새 계획 점.
- 2026-11-12 실제 계획이 없는 DB는 토글을 처음부터 끔(앱 변경 #70, "실제 계획이 없는 DB는 토글을 처음부터 끔"): 제공자가 연결 전에 답하는
  `SQLActualPlanSupport`, SQL Server 드라이버 조건을 `SQLServerQueryPlanner.isSupported`로 모음.
- 2026-11-28 여러 문장 템플릿과 자기 이름이 든 템플릿(VOC V190, "확인 — 여러 문장 템플릿과 자기 이름"): 같은 이름 변수를 함께 고치는 변수 세션
  (`SqlTemplates.Session`, 문서 필터), 마지막 변수 뒤 `${cursor}`/끝에서 세션 끝, 끝 자리의 Tab은 보통 Tab(자기 이름 다시 펼치기 막음), 템플릿 뒤에 친
  글은 세션에 들지 않음. Ctrl+K Ctrl+X는 선택을 바꿈. Options 내용 칸은 템플릿 키를 끔. "미룬 일"의 linked mode 항목을 닫음.
- 2026-12-02 편집 명령의 키를 한 번 누르는 키로: Ctrl+/ 주석 토글, Ctrl+Shift+X 템플릿 목록, 서식은 Ctrl+Shift+F만(앱 변경 #220,
  `chromite/comment-shortcut`, [shortcuts.md](shortcuts.md) "주석 키와 템플릿 키"). 회귀 테스트는 실행하지 않았다.
- 2026-12-02 줄바꿈을 `\n`으로 바꿔 문서에 넣음(앱 변경 #217, "SQL 서식과 편집 명령"): Format SQL 결과(`SqlEditCommands.formatSql`), `SqlFileContent` 생성자
  (`toEditorText`, Generate SQL ▸ DDL 등 새 창의 글과 저장할 글), View DDL 탭. 서식기의 `\r\n`이 문서에 CR로 남아 저장한 파일 줄 끝이 `\r\r\n`·CRLF 섞임이 됐다.
- 2026-12-02 대화상자와 패널의 줄바꿈(앱 변경 #223, `chromite/dialog-sql-crlf`, "대화상자와 패널의 줄바꿈"): 작업 단계·이벤트·Oracle 작업·pg_cron
  글 상자는 `\n`으로 넣고 고친 글만 원래 줄바꿈으로 되돌려 보냄(`SqlFileContent.fromEditorText`), 스크립트 미리 보기·실행 확인·Agent 확인·세션 쿼리·
  Query Manager·트랜잭션 기록은 `\n`으로, 실행 추적·디버거 원본은 CRLF만 바꿈. `IndentFormatter`가 주석 뒤 줄바꿈을 `\n`으로 찾음. 회귀 테스트는 실행하지 않았다.
- 2026-12-07 실행 계획이 창의 트랜잭션을 끝내지 않음(`chromite/explain-keeps-user-transaction`, 앱 변경 298, "실행 계획" 절): PostgreSQL 계획기가 EXPLAIN 앞
  저장점까지만 롤백. 회귀 테스트는 실행하지 않았다.
- 2026-12-10 Exasol·HANA 계획기가 수동 커밋 세션에 잃을 것이 있을 수 있으면(상태 줄과 같은 앱의 기록) 트랜잭션을 끝내지 않고 거절
  (`chromite/plan-refuses-open-transaction`, 앱 변경 312, "실행 계획" 절). 실제 서버에서 실행하지 않았다. 회귀 테스트는 실행하지 않았다.
- 2026-12-15 계획을 만들지 못한 문장(`chromite/plan-tab-planner-error`, 앱 변경 350, "계획을 만들지 못한 문장"): 원본 보기가 "서버가 계획 텍스트를 반환하지
  않았다" 대신 그래픽과 같은 `No plan: 오류`를 보이고, 원본 보기의 안내와 상세 표의 Error 행이 좁은 탭에서 줄을 바꿈(한 줄 라벨·칸이라 끝이 잘렸다).
  회귀 테스트는 실행하지 않았다.
- 2026-12-15 PostgreSQL 예상 계획 옵션(`chromite/port-postgresql-command-options`, 앱 변경 380, 위 "PostgreSQL 예상 계획 옵션"): 계획 탭의 Options로
  VERBOSE·COSTS·SETTINGS·SUMMARY·BUFFERS를 고른다. 회귀 테스트는 실행하지 않았다. 영향받을 수 있는 기능: 모든 DB의 예상 계획, 계획 탭 도구 막대.
- 2026-12-15 Format SQL 서식기 세부 설정(`chromite/port-formatter-dialect-settings`, 앱 변경 389, 위 "SQL 서식과 편집 명령"): 들여쓰기·줄 바꿈·빈 줄 구분 기호를
  Options에서 정하고, Format SQL은 default·compact 서식기만 쓴다. 회귀 테스트는 실행하지 않았다.
- 2026-12-15 계획 파일 저장과 불러오기(`chromite/port-outline-structure-load-plan`, 앱 변경 410, P24, 위 "계획 파일 저장과 불러오기"): Query > Load Execution Plan…과
  계획 탭의 열기 단추, 원본 보기 저장의 계획 파일(`.dbplan`) 형식. 원본 파일은 불러오기가 읽지 못한다. 회귀 테스트는 실행하지 않았다.
  영향받을 수 있는 기능: 계획 탭 도구 막대, 원본 보기의 다른 이름으로 저장, 예상 계획.
- 2026-12-15 불러온 계획의 모델 읽기 수정(앱 변경 410, 검토 뒤, 위 "계획 파일 저장과 불러오기"): 노드 속성을 Java 값으로 넘기고(`AbstractExecutionPlanSerializer`),
  MySQL JSON 노드의 종류와 Oracle 연산의 옵션을 바로 읽는다. 불러온 계획이 예상 계획과 같음을 PostgreSQL·Oracle·MariaDB·Altibase에서 확인했다.
  회귀 테스트는 실행하지 않았다. 영향받을 수 있는 기능: 위 계획기들의 계획 파일 읽기(Exasol은 확인하지 못함).
- 2026-12-15 템플릿의 테이블·열 이름 변수: 변수에 들어가면 창의 연결에서 읽은 이름 목록(SWT 해석기 `table`·`column`)(앱 변경 412, P09, SWT 대조 B-S29,
  `chromite/port-editor-small-tools`, 위 "템플릿")
- 2026-12-15 테이블·열 이름 변수: 실행 전인 새 창은 연결의 기본 세션으로 읽음, 편집기가 포커스를 잃거나 숨으면 목록을 닫음(앱 변경 412 검토)
- 2026-12-16 테이블·열 이름 목록이 읽는 동안 Esc, 캐럿 이동, 포커스 잃음, 편집기 숨음이 있었으면 늦게 온 목록을 버림(작업 420,
  `chromite/template-value-list-late-arrival`, 위 "템플릿"): 도착할 때 변수가 선택되어 있는지만 보아 Esc 뒤에도 목록이 떴다. 변수 세션의 SWT와 다른 점
  (끝 자리의 Tab, Shift+Tab, Esc)과 `scgb`의 열 목록을 바로 적음. 회귀 테스트는 실행하지 않았다. 영향받을 수 있는 기능: 템플릿 변수의 이름 목록.
- 2026-12-16 템플릿 세션의 Shift+Tab과 Esc(작업 422, 사용자 결정 "권장대로", `chromite/template-session-shift-tab-esc`, 위 "템플릿"): Shift+Tab은 앞
  변수(첫 변수에서 끝 자리, 끝 자리에서 마지막 변수)로 가고 테이블·열 변수에서는 이름 목록을 보이며, 캐럿이 변수나 끝 자리에 있을 때 Esc는 세션을
  끝낸다(캐럿이 템플릿을 떠났으면 Esc는 부모 창의 것). 세션 밖 Shift+Tab과 끝 자리의
  Tab은 그대로. Options 템플릿 안내 문구에 Shift+Tab. 회귀 테스트는 실행하지 않았다. 영향받을 수 있는 기능: 쿼리 편집기의 Shift+Tab(내어쓰기, 열 선택
  중 포함)과 Esc, 템플릿 변수의 이름 목록.
- 2026-12-21 Altibase 계열 예상 계획이 계획 모드를 켜기 전 값으로 되돌리고 실패를 서버의 오류로 보임(결함 631,
  [model-fixes.md](model-fixes.md) "Altibase 계열 예상 계획의 오류와 계획 모드").
- 2026-12-21 "Altibase 계열 계획의 연산자 아이콘"(결함 637): 그래픽 계획이 Altibase 계열 노드의 옵션에서 읽는 방법(`RANGE SCAN` Seek, `RID SCAN` Lookup,
  `FULL SCAN` Scan), 조인 방법(`METHOD`), 개체(`TABLE`·`INDEX`)를 읽음. `ext.altibase`가 계획 패키지를 내보냄. 회귀 테스트는 실행하지 않았다.
  영향받을 수 있는 기능: Altibase 계열 연결의 그래픽 계획(예상·실제), 그 밖의 DB 그래픽 계획(PostgreSQL 17, SQL Server 2022에서 같음을 확인).
- 2026-12-21 "보이지 못하는 계획"(결함 645, `chromite/defect-645-plan-view-edt-errors`): 세 보기가 노드를 읽지 못하는 계획은 문장 줄의 오류로 보임
  (전: EDT 예외로 계획 탭이 비고 오류는 로그에만), 노드 목록의 null은 건너뜀, 상세 표가 읽지 못한 노드 값에 Error 행, `clear`가 속성 열을 표에서도
  지움, 계획 파일은 다 쓴 뒤에 저장(실패하면 빈 파일이 남았다). 회귀 테스트는 실행하지 않았다. 영향받을 수 있는 기능: 쿼리 창 계획 탭의 세 보기와
  상세 표(예상·실제·불러온 계획), 계획 파일 저장(PostgreSQL 17, SQL Server 2022의 예상 계획이 같음을 확인).
- 2026-12-21 "보이지 못하는 계획"의 계획 파일 저장: 모델의 직렬화가 null 자식·뿌리를 건너뛰어 그 계획이 저장되고, 읽지 못하는 노드는
  "The execution plan has a node that can't be read" 오류 창(결함 646, [model-fixes.md](model-fixes.md) "계획 파일 쓰기와 Agent 실행 계획의 null 노드",
  문서만, 코드는 model).
- 2026-12-21 "보이지 못하는 계획": 세 보기의 노드 목록을 모델의 `DBCPlanUtils`로 읽고 `ExecutionPlanView`의 같은 사본을 지움(결함 647,
  `chromite/defect-647-plan-view-shared-helper`). 보이는 것은 같다(null 자식·null 뿌리·세 문장 가짜 계획, PostgreSQL 17 카탈로그 질의 예상 계획).
  회귀 테스트는 실행하지 않았다. 영향받을 수 있는 기능: 쿼리 창 계획 탭의 세 보기(예상·실제·불러온 계획)
- 2026-12-26 `chromite/task-735-history-database`(작업 735): "기록의 DB에서 다시 실행". 회귀 테스트는 실행하지 않았다. 영향받을 수 있는 기능: 쿼리 기록과 Query Manager에서 연 창의
  첫 실행·예상 계획, DB 선택, 다시 시작 복원, `USE`가 든 배치와 실패한 문장 뒤의 DB 선택 표시.
- 2026-12-26 `chromite/task-741-result-place`(작업 741): "결과가 나온 DB에서만 다시 읽기". 회귀 테스트는 실행하지 않았다. 영향받을 수 있는 기능: 쿼리 결과의 필터·정렬·새로 고침·다음 페이지·
  행 수·값 목록·내보내기, 저장 뒤 새로 고침.
- 2026-12-27 `chromite/task-810-history-export`(작업 810): "기록 내보내기", 기간의 날짜 고르기, Changes only. 회귀 테스트는 실행하지 않았다. 영향받을 수 있는 기능: Query History 창의
  거르기, 결과 표의 CSV·엑셀 내보내기와 Excel에서 열기(쓰기 코드를 함께 씀).
- 2026-12-27 `chromite/task-810-record-changes`(작업 810): "쿼리 창 밖의 변경". 회귀 테스트는 실행하지 않았다. 영향받을 수 있는 기능: 쿼리 기록의 저장과 읽기, Query History 창, 기록 내보내기,
  Clear History, 쿼리 창의 실행, 설정을 켰을 때 결과 표 저장·개체 변경·작업·도구, Chromite Agent의 도구 실행, 저장점을 쓰는 데이터 전송.
- 2026-12-27 SQL Server 계획 설정을 켜는 문장이 취소돼도 끔(작업 855, `chromite/task-855-session-move-search`), 위 "예상 계획(SQL Server)". 회귀 테스트는 실행하지 않았다.
  영향받을 수 있는 기능: SQL Server 예상 계획과 실제 계획, 계획을 켜는 동안의 Stop.
- 2026-12-28 쿼리 기록의 파일을 기록 사이에 열어 두고(연 지 1초가 지나면 다음 기록이 다시 엶), 쓰다 만 줄을 지움(작업 1107, `chromite/task-1107a-history-file`), "쿼리 기록". 회귀 테스트는 실행하지 않았다.
  영향받을 수 있는 기능: 쿼리 기록의 저장, 한도와 Clear History, Chromite Agent의 `getEditorHistory`.
- 2026-12-28 PostgreSQL에서 직접 친 EXPLAIN의 계획을 실행 계획 탭에도 보임(작업 1130, `chromite/task-1130-typed-explain-analyze`), 위 "직접 친 EXPLAIN의 계획". 회귀 테스트는 실행하지 않았다.
  영향받을 수 있는 기능: PostgreSQL 쿼리 창의 결과 받기, 실행 계획 탭의 머리말과 점(SQL Server·Oracle·Altibase 실제 계획 포함).
- 2026-12-28 직접 친 `EXPLAIN (FORMAT XML)`도 100노드 깊이까지 읽음(작업 1135, `chromite/task-1135-plan-depth`). 회귀 테스트는 실행하지 않았다. 영향받을 수 있는 기능: 위와 같음.
- 2026-12-28 쿼리 기록의 깨진 바이트는 그 줄에서만 잃고, 다 읽지 못한 파일은 다시 쓰지 않음(작업 1133, `chromite/task-1133-damaged-history`), "쿼리 기록". 전에는 글자 하나가 잘려도 기록
  전체가 비어 보였고, 한도나 보관 기간으로 파일을 다시 쓸 때 모두 사라졌다. 회귀 테스트는 실행하지 않았다. 영향받을 수 있는 기능: 쿼리 기록의 읽기, 한도, 보관 기간, Clear History, `getEditorHistory`.
- 2026-12-28 줄바꿈 없이 끝난 쿼리 기록 파일에 새 줄에서 이어 씀(작업 1137, `chromite/task-1137-history-line-end`), "쿼리 기록". 회귀 테스트는 실행하지 않았다.
  영향받을 수 있는 기능: 쿼리 기록의 쓰기.
- 2026-12-30 쿼리 창이 들어온 줄바꿈 그대로 실행하고 저장함(작업 1325, `chromite/task-1325-line-ends`), "줄바꿈". 회귀 테스트는 실행하지 않았다.
  영향받을 수 있는 기능: 쿼리 창의 열기·저장·실행·예상 실행 계획, 문장 표시와 오류로 가기, 되돌리기, 창 복원과 닫은 탭 다시 열기, 쿼리 기록, 쿼리 라이브러리와 예약 실행,
  Messages와 Terminal.
- 2026-12-30 수정과 스크립트 만들기가 연 정의, `@include` 파일도 줄바꿈 그대로 실행함(작업 1325, `chromite/task-1325c-line-ends-modify`), "줄바꿈". 저장된 작업과 예약 실행의 `@include`가 CRLF 파일에서 저장하는 값이
  LF에서 CRLF로 바뀐다. 회귀 테스트는 실행하지 않았다. 영향받을 수 있는 기능: 수정, ALTER 대상, CREATE 대상, DDL 탭에서 열기, 새 개체 템플릿, 소스로 가기와 컴파일 오류로 가기, `@include`를 쓰는
  쿼리 창·SQL 스크립트 작업·예약 실행, Oracle 뷰의 정의.
- 2026-12-30 Oracle의 구체화된 뷰와 DDL에 딸린 트리거의 줄바꿈도 되돌리고, 스키마 비교의 스크립트가 줄바꿈을 지킴(작업 1357, `chromite/task-1357-compare-line-ends`), "줄바꿈". 회귀 테스트는 실행하지 않았다.
  영향받을 수 있는 기능: Oracle 뷰·구체화된 뷰·트리거가 있는 테이블의 DDL과 수정, 스키마 비교의 스크립트.
- 2027-01-02 Oracle 테이블 DDL의 기본값, 가상 열의 식, CHECK, 식 인덱스의 줄바꿈도 되돌림(작업 1365, `chromite/task-1365-oracle-ddl-line-ends`), "줄바꿈". 회귀 테스트는 실행하지 않았다.
  영향받을 수 있는 기능: Oracle 테이블과 인덱스의 DDL 탭, CREATE 대상, 스키마 DDL, 스키마 비교의 인덱스.
- 2027-01-02 수만 곳이 일치하는 찾기가 창을 멈추지 않게 함: 한 번에 세고, 1,000곳(한 줄 200곳)을 넘으면 표시하지 않음(작업 1272, `chromite/task-1272-find-many`), "많은 곳 찾기". 회귀 테스트는 실행하지 않았다.
  영향받을 수 있는 기능: 쿼리 창과 DDL 탭의 찾기, 바꾸기, 다음 찾기(F3).
- 2027-01-02 모두 바꾸기가 글 전체에서 찾아 한 번에 바꿈: `^`, `\b`, 앞을 보는 정규식, 빈 일치가 맞고 수만 곳도 빠름(작업 1383, `chromite/task-1383-replace-all`), "모두 바꾸기". 회귀 테스트는 실행하지 않았다.
  영향받을 수 있는 기능: 쿼리 창과 DDL 탭의 모두 바꾸기와 그 실행 취소.
- 2027-01-02 다음 찾기, 이전 찾기, 바꾸기도 글 전체에서 찾아 개수, 표시, 모두 바꾸기와 같아짐. 바꿀 내용이 잘못되면 대화상자에 알림(작업 1392, `chromite/task-1392-find-whole-text`), "많은 곳 찾기". 회귀 테스트는 실행하지 않았다.
  영향받을 수 있는 기능: 쿼리 창과 DDL 탭의 찾기, 바꾸기, 다음 찾기(F3), 이전 찾기(Shift+F3).
- 2027-01-02 저장하기 전에 디스크의 파일이 바뀌었는지 비교하고 덮어쓸지 물음(작업 1488, `chromite/task-1488-changed-file`), 위 "저장할 때 디스크의 파일과 비교". 회귀 테스트는 실행하지 않았다.
  영향받을 수 있는 기능: SQL 파일의 저장, 모두 저장, 다른 이름으로 저장, 창 닫기와 앱 종료, 쿼리 창 복원.
