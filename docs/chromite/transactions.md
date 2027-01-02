# 트랜잭션 명령, 트랜잭션 로그, 열린 트랜잭션 목록

## 목적

수동 커밋 연결을 Swing에서 안전하게 쓰려면 SQL을 직접 치지 않고 커밋·롤백하고, 지금 트랜잭션에 무엇이 들어 있는지,
어느 연결이 트랜잭션을 쥐고 있는지 볼 수 있어야 한다. SWT 제품에는 있었지만 Swing에는 없던 세 가지를 옮긴다(SWT 대조 3순위,
[swt-parity-audit.md](swt-parity-audit.md), 영역 A-C1·A-C3·A-C4, 영역 B-S17·B-S20·B-S21).

- Commit / Roll Back 명령: Query 메뉴, SQL Editor 도구 막대 단추, 단축키.
- 트랜잭션 로그: 현재 트랜잭션의 문장(시각, 종류, SQL, 걸린 시간, 행, 결과).
- 열린 트랜잭션 목록: 모든 연결에서 열린 트랜잭션이 있는 세션, 거기서 커밋·롤백.
- 커밋 방식 전환(2026-11-08, B-S18): Query > Auto-Commit과 SQL Editor 도구 막대 단추로 활성 쿼리 창 세션의 자동/수동 커밋을 바꿈.
- 격리 수준 바꾸기(2026-12-15, B-S19): Query > Isolation Level로 활성 쿼리 창 세션의 격리 수준을 바꿈.
- 커밋·롤백 뒤 알림(2026-12-15): 고른 커밋·롤백이 트랜잭션을 끝내면 알림, Options > Notifications에서 끔.
- 문장 시간 제한(2026-12-15, B-C15의 실행 시간 제한): Options > Query Execution의 초 단위 설정.

열린 트랜잭션 표시(쿼리 창 상태 줄)와 유휴 트랜잭션 처리는 [idle-transactions.md](idle-transactions.md)에 있다. 이 문서의 기능은 그 위에 얹었다.

## 구조

| 부분 | 번들 | 클래스 |
|---|---|---|
| 트랜잭션 상태·문장 읽기 | `com.seizia.chromite.model` | `QMUtils.getTransactionState`, `QMUtils.getTransactionStatements`(이번에 더함) |
| 커밋·롤백 공용 경로 | `com.seizia.chromite.model`, `ui.swing` | `IdleTransactionMonitor.endTransaction`, `SwingIdleTransactionService.endTransaction` |
| Query 메뉴·단축키 | `com.seizia.chromite.ui.swing` | `MainFrame`(`commitAction`, `rollbackAction`, `transactionLogAction`, `updateQueryActions`) |
| 도구 막대 단추 | `com.seizia.chromite.ui.swing` | `SqlEditorToolBar` |
| 쿼리 창 쪽 | `com.seizia.chromite.ui.swing` | `SqlEditorPanel`(`getOpenTransaction`, `endOpenTransaction(boolean)`, `showTransactionLog`) |
| 상태 줄 메뉴 | `com.seizia.chromite.ui.swing` | `QueryStatusLine.OpenTransactionActions`(`end`, `showLog`) |
| 트랜잭션 로그 | `com.seizia.chromite.ui.swing` | `TransactionLogDialog` |
| 열린 트랜잭션 목록 | `com.seizia.chromite.ui.swing` | `OpenTransactionsDialog`(Tools > Open Transactions…) |
| 문구 | `com.seizia.chromite.ui.swing` | `CoreMessages`(`main_commit` 등), `EditorMessages`(`editor_txn_log_*`, `editor_txn_list_*` 등), 영어·한국어 |
| 오류 복구의 트랜잭션 보호 | `com.seizia.chromite.model` | `runtime.jobs.TransactionRecoveryGuard`(판단, 사용자가 고른 다시 연결), `DBExecUtils.tryExecuteRecover`, `KeepAlivePingJob`, `UIServiceIdleTransactions` |
| 오류 복구 알림 | `com.seizia.chromite.ui.swing` | `SwingIdleTransactionService`(`showTransactionAborted`, `showReconnectHeld`, `showSessionReopened`), `ConnectionMessages`(`recovery_*`) |
| 실패한 개체 저장의 트랜잭션(#230) | `com.seizia.chromite.model`, `ui.swing` | `AbstractCommandContext.saveChanges`(실패한 명령의 트랜잭션을 늘 롤백하고 쿼리 관리자에 기록), `ExitTransactionCheck.describe`, `UpdateMessages.exit_txn_aborted_item`(중단된 트랜잭션의 질문 줄) |
| 끊긴 세션(확인, 그 세션만 다시 열기, 버리기) | `com.seizia.chromite.model`, `ui.swing` | `TransactionRecoveryGuard`(`isSessionLost`, `reopenLostSession`, `discardLostTransaction`), `ExitTransactionCheck`(`findLost`, `confirmDiscard`), `ConnectionMessages`(`lost_txn_*`) |
| 데이터 전송 원본의 트랜잭션(291) | `com.seizia.chromite.data.transfer`, `model` | `DatabaseTransferProducer.transferData`(읽기 앞 저장점, `rollbackOwnStatements`), `QMUtils.isNothingToLose`, `QMTransactionTracker.handleTransactionRollback`(저장점 롤백 뒤 묻지 않음) |
| 실행 계획의 트랜잭션(298, 312) | `com.seizia.chromite.ext.postgresql`, `ext.hana`, `ext.exasol` | `PostgreExecutionPlan.explain`(EXPLAIN 앞 저장점, 계획기의 트랜잭션일 때만 통째 롤백), `HANAPlanAnalyser.explain`·`ExasolPlanAnalyser.explain`(수동 커밋에서 잃을 것이 있을 수 있으면 문장을 보내기 전에 거절) |
| SQL Server 백업·복원의 트랜잭션(299) | `com.seizia.chromite.model.admin`, `ui.swing` | `SQLServerBackupRestore.execute`(잃을 것이 있으면 자동 커밋을 켜지 않고 거절), `SqlServerBackupDialog`·`SqlServerRestoreDialog.confirmRun`(`ExitTransactionCheck.confirmObjectChange`) |
| 데이터 전송 대상 DDL의 트랜잭션(301) | `com.seizia.chromite.data.transfer` | `DatabaseTransferConsumer.createTargetDatabaseObjects`(DDL 문맥 고르기), `isLoadInNewConnection`, `hasOpenTransaction`, `endOpenTransaction`(기존 질문을 DDL 전에도) |
| 커밋 방식 전환(B-S18) | `com.seizia.chromite.ui.swing` | `CommitModeSwitch`(질문과 전환), `SqlEditorPanel`(`getAutoCommit`, `canSwitchCommitMode`, `switchCommitMode`, `isSharedSession`), `MainFrame`(`commitModeAction`), `SqlEditorToolBar`(`setCommitMode`), `LifecycleMessages`(`commit_mode_*`) |
| 격리 수준 바꾸기(B-S19) | `com.seizia.chromite.ui.swing` | `CommitModeSwitch.switchIsolation`(같은 질문), `SqlEditorPanel`(`getIsolationLevels`, `getIsolationLevel`, `switchIsolation`), `MainFrame.fillIsolationMenu`, `LifecycleMessages`(`isolation_*`) |
| 커밋·롤백 뒤 알림 | `com.seizia.chromite.ui.swing` | `SwingIdleTransactionService.showTransactionEnded`, `NotificationsOptionsPage`(`transaction.show.notifications`), `LifecycleMessages`(`txn_end_*`) |
| 문장 시간 제한 | `com.seizia.chromite.ui.swing`, `model.sql`(읽기만) | `SqlEditorPanel.QueryHandler.getStatementTimeout`, `SqlExecutionOptionsPage`(`statement.timeout`), 모델 `SQLQueryExecuteJob`(`setStatementTimeout`) |

## Commit / Roll Back 명령

- 자리:
  - Query 메뉴: 실행 계획 항목 아래 묶음에 Commit, Roll Back, Transaction Log….
  - SQL Editor 도구 막대(메인 창 둘째 줄): 실제 계획 단추 뒤에 Commit, Roll Back 아이콘 단추(아이콘 팩의 `commit`, `rollback`). Query 메뉴와 같은 `Action`이라 켜짐과 단축키가 같다.
  - SWT는 메인 도구 막대와 Database 메뉴에 두었다. Swing에는 Database 메뉴가 없고 쿼리 창 명령은 Query 메뉴와 SQL Editor 도구 막대에 있으므로 그 자리에 두었다.
- 단축키(SWT `core` `plugin.xml`, 기준 커밋 `263b8ddb45`의 key 바인딩과 같음):

  | 명령 | Windows | macOS·Linux |
  |---|---|---|
  | Commit | Ctrl+Alt+Shift+K | Ctrl+4 |
  | Roll Back | Ctrl+Alt+Shift+R | Ctrl+8 |

  도구 막대 단추의 도구 설명은 동작의 단축키를 읽어 적는다(`WelcomePanel.getKeyText`). 플랫폼마다 단축키가 달라서다.
- 켜짐: 활성 쿼리 창이 열린 트랜잭션을 보이고(상태 줄의 "열린 트랜잭션" 칸과 같은 조건: 수동 커밋, 마지막 커밋·롤백 뒤 사용자 문장 있음),
  그 문맥에서 문장이 실행 중이 아니고, 그 쿼리 창이 실행 중이 아닐 때. 자동 커밋이거나 트랜잭션이 없으면 꺼진다.
  쿼리 창이 1초마다, 그리고 다른 곳의 작업이 상태를 바꾼 직후에("다른 곳의 작업이 곧바로 보임") 상태를 읽고, 트랜잭션이 열리거나 끝나거나 바뀌거나 실행 중 여부가 바뀔 때만 메인 창에 알린다(`Host.executionStateChanged`).
- 동작: 지금 보이는 트랜잭션(시작 시각)을 상태 줄 메뉴와 같은 경로로 끝낸다. 새 커밋 경로를 만들지 않았다.
  - `SwingIdleTransactionService.endTransaction` → 작업 스레드에서 `IdleTransactionMonitor.endTransaction` → `DBCTransactionManager.commit`/`rollback`(UTIL 세션).
  - 그 사이 다른 트랜잭션이 시작되었거나 문장·Job이 실행 중이면 아무것도 하지 않고 "아무것도 하지 않았습니다"를 알린다. 실패하면 오류 대화상자.
- 확인 질문은 없다. 사용자가 명령을 고른 것이 곧 답이다(상태 줄 메뉴, SWT 명령과 같음). 묻지 않고 끝내는 경로는 생기지 않았다.

## 트랜잭션 로그

- 여는 곳: Query > Transaction Log…, 쿼리 창 상태 줄의 열린 트랜잭션 칸 메뉴(Commit / Roll Back 아래), 열린 트랜잭션 목록의 Transaction Log… 단추.
  쿼리 창이 연결되어 있지 않으면 그렇다고 알린다(Query 메뉴는 연결될 때 다시 그려지지 않아 명령을 끄지 않았다).
- 내용: 그 실행 문맥의 현재 트랜잭션 문장, 오래된 것부터(`QMUtils.getTransactionStatements`). 상태 줄의 "문장 N개"와 같은 기준이다
  (메타데이터 읽기·내부 작업 제외, SELECT 포함). 위에는 세션(그 문맥을 쓰는 쿼리 창 이름, 아니면 문맥 이름)과 요약
  ("…부터 열린 트랜잭션: 문장 N개, 데이터 변경 M개", 트랜잭션이 없으면 그 이유: 자동 커밋 또는 마지막 커밋·롤백 뒤 문장 없음).
- 열: 시각(문장 시작, 밀리초까지), 종류(SQL의 첫 키워드, `SQLUtils.getFirstKeyword`), SQL(한 줄로 줄임, 고르면 아래 미리 보기에 전체를 연결 방언으로 강조),
  걸린 시간, 행(바꾼 행 수 또는 읽은 행 수), 결과(성공, 오류 메시지, 실행 중).
  시각, 종류, 걸린 시간, 트랜잭션 열은 기본 창 크기에서 글이 다 보이는 너비다(2026-12-27). 넓힌 만큼 SQL 열이 준다. SQL은 아래 미리 보기에 전체가 있다.
- 모달이 아니고 문맥마다 하나다. 1초마다, 그리고 그 문맥의 트랜잭션 상태가 바뀐 직후에("다른 곳의 작업이 곧바로 보임") 다시 읽는다(쿼리 관리자 메모리 기록만 읽음). 고른 문장, 스크롤, 미리 보기의 자리는 그대로다. 다른 쿼리 창에서 실행하거나 커밋하면 따라온다.
- SWT와 다른 점:
  - SWT는 기본으로 데이터를 바꾸는 문장만 보이고 "모든 문장 보이기"를 두었다. Chromite는 SELECT도 보인다. SELECT도 트랜잭션에 잠금·스냅숏을 남길 수 있고
    (PostgreSQL·MySQL의 테이블 잠금, REPEATABLE READ), 열림 여부는 DB에 물어 정하기 때문이다([idle-transactions.md](idle-transactions.md) "트랜잭션 상태").
  - "지난 트랜잭션 보이기"는 2026-11-08에 더했다([connection-lifecycle.md](connection-lifecycle.md) "트랜잭션 로그의 지난 트랜잭션").
  - SWT는 쿼리 관리자 보기(`QueryLogViewer`)를 그대로 썼다. 만들 때 Swing에는 그 보기가 없어(A-C6) 표를 새로 만들었다.
    2026-11-08부터 View > Query Manager가 있다([swing-query-manager.md](swing-query-manager.md)). 그 창의 트랜잭션 보기는 지난 트랜잭션도 고를 수 있고 메타데이터·내부 쿼리도 보일 수 있다.
    이 창은 한 문맥의 지금 트랜잭션을 늘 보는 용도라 그대로 둔다.

## 열린 트랜잭션 목록

- 여는 곳: Tools > Open Transactions…. 하나만 여는 모달 아닌 대화상자다.
- 도구 창이 아니라 대화상자로 한 이유: 가끔 여는 점검 화면이고, 도구 창으로 하면 도킹 배치 저장(`ToolWindowDocking`)과 View 메뉴가 늘어난다. SWT도 대화상자였다.
- 대상: 작업 공간 모든 프로젝트의 연결된 연결에서, 모든 인스턴스의 모든 실행 문맥 중 열린 트랜잭션(`QMTransactionState.isOpen`, DB의 답, 확인할 수 없는 것 포함)이 있는 것.
  상태 줄, 유휴 트랜잭션 감시, Commit 명령과 같은 기준이라 세 곳이 같은 트랜잭션을 보인다.
- 열: 연결, 데이터베이스(문맥의 기본 카탈로그·스키마, 없으면 연결 설정의 DB), 세션(쿼리 창 이름 또는 문맥 이름), 시작 시각, 문장 수(데이터 변경 수),
  유휴(마지막 문장 끝부터, 실행 중이면 "실행 중").
- Commit / Roll Back: 고른 행이 보여 준 트랜잭션만 끝낸다. 경로와 확인 규칙은 위 명령과 같다. 실행 중인 행은 단추가 꺼진다. 끝나면 목록을 다시 읽는다.
- 1초마다, 그리고 트랜잭션 상태가 바뀐 직후에("다른 곳의 작업이 곧바로 보임") 다시 채우고 고른 행은 같은 문맥이면 유지한다. 다시 채우는 동안 Commit·Roll Back은 꺼지지 않는다.
- 고른 트랜잭션이 끝나면 고른 것이 없게 되고 단추가 꺼진다. 다른 행을 대신 고르면, 누르려던 Commit이 다른 트랜잭션을 끝내게 된다. 첫 행은 비어 있던 목록이 채워질 때만 고른다.
- 보이지 않는 것: Chromite Agent·MCP 도구의 격리 세션(쿼리 관리자를 거치지 않음). 설명 문구에 적었다. 끝낼 때와 끊을 때는 `ExitTransactionCheck`가 이들도 묻는다.
- SWT와 다른 점: SWT의 "Show all connections"(트랜잭션 없는 문맥도 보이기)와 아래 붙은 로그는 두지 않았다. 끝낼 것이 없는 문맥이고, 로그는 단추로 연다.

## 쿼리 창마다 별도 연결

### 문제

Swing 쿼리 창은 모두 연결의 주 실행 문맥(서버 세션 하나)을 썼다. 그래서 수동 커밋 연결에서 창 A의 Commit이 창 B의 변경까지 커밋하고,
A의 Roll Back이 B의 작업도 버렸다. 한 창에서 바꾼 기본 DB/스키마도 같은 연결의 모든 창에 적용되었다. SWT는 SQL 편집기마다 격리된 실행 문맥을 열었다
(SWT 대조 B-S22, [swt-parity-audit.md](swt-parity-audit.md) 3순위).

### 구조

| 부분 | 클래스 |
|---|---|
| 창의 세션(열기, 읽기, 닫기, 설정 판단, 세션 수) | `QueryWindowContext`(새 파일) |
| 창이 쓰는 문맥 | `SqlEditorPanel.getExecutionContext`, `confirmEndSession` |
| 세션을 끝내기 전 질문 | `ExitTransactionCheck.confirmEndSession`(끝낼 때·끊을 때와 같은 커밋·롤백 코드) |
| 창 이름 붙이기 | `SwingIdleTransactionService.describeQueryWindows`(열린 트랜잭션 목록, 트랜잭션 로그, 유휴 알림, 끊기·끝내기 질문), `AutoCommitApplier` |
| 상태 줄 세션 수 | `QueryStatusLine.setSessions` |
| 자동완성 | `SqlCompletionPopup`, `SqlCompletionAnalysis.Request.executionContext` |
| Chromite Agent | `AiAssistantPanel.getCurrentDatabase(SqlEditorPanel)` |
| 설정 | `SqlExecutionOptionsPage`(Options > Query Execution > Sessions), `ConnectionSettingsPanel`(Connection Properties > Query window sessions), `ConnectionDialog` |
| 문구 | `SettingsMessages`(`exec_separate_connection*`), `ConnectionMessages`(`settings_separate_connection*`, `window_txn_*`), `EditorMessages`(`editor_status_session_*`), 영어·한국어 |

### 설정

- 키는 SWT와 같은 `database.editor.separate.connection`, 값은 `ModelPreferences.SeparateConnectionBehavior`(`DEFAULT` / `ALWAYS` / `NEVER`)다.
  SWT 사용자가 저장해 둔 값(전역, 연결별)이 그대로 적용된다.
- 기본값은 SWT와 같다: `DEFAULT` = 창마다 세션, 단 연결이 "단일 연결"(`isForceUseSingleConnection`)이거나 드라이버가 내장 DB(`isEmbedded`, SQLite·H2 등)이면 함께 씀
  (SWT `SQLEditorUtils.isOpenSeparateConnection`). Swing에서도 그대로 켰다. 끌 이유를 찾지 못했다: 세션이 창 수만큼 늘지만 SSMS도 쿼리 창마다 연결한다.
- 전역: Tools > Options > Query Execution > Sessions의 "Query window sessions"(창마다(기본) / 항상 창마다 / 함께 씀). 기본을 고르면 값을 지운다.
- 연결별: 연결 편집 > Connection Properties의 "Query window sessions"(Options 설정을 따름 / 창마다 / 함께 씀). 연결의 설정 저장소(`data-sources.json`의
  `custom-properties`)에 쓴다. 이것만 바꾸면 다시 연결을 묻지 않는다(`ConnectionDialog`, 자동 커밋과 같은 방식).
- 적용 시점: 창이 한 연결(데이터 소스)에서 처음 문맥을 얻을 때 정하고 그 연결 동안 유지한다. 바꾼 뒤 연결하는 창(새 창, 다시 연결)부터 적용된다.
  이미 정한 창을 바꾸지 않는 이유: 그 창의 열린 트랜잭션이 갑자기 다른 세션의 것처럼 보이게 된다.

### 세션의 수명

- 열기: 창이 연결된 연결을 가질 때(창을 열 때, 연결될 때, 연결을 바꿀 때, 상태 줄의 커밋 방식 읽기와 기본 DB 읽기 작업) 또는 처음 실행할 때 작업 스레드에서
  `DBSInstance.openIsolatedContext(monitor, "SQLEditor <파일 이름>", 주 문맥)`으로 연다. SWT와 같은 이름이라 서버의 세션 목록(클라이언트 이름)에서 창을 구별할 수 있다.
  주 문맥을 `initFrom`으로 넘겨 기본 카탈로그·스키마를 복사한다(PostgreSQL search_path, SQL Server·MySQL 현재 DB). 자동 커밋·격리 수준은 연결 설정을 따른다.
  개체에서 연 창(Modify·New 스크립트 창 포함)은 복사한 뒤 그 세션만 개체의 DB/스키마로 옮긴다(`MainFrame.runWhereObjectIs`, 주 문맥은 바뀌지 않음).
- 공유 창의 자기 세션(2026-11-29): 설정이 "함께 씀"이어도 SQL Server·MySQL/MariaDB·Oracle 창의 실행이 다른 DB/스키마여야 하면(Query Library 머리말, 프로시저 실행 창)
  그 창만 같은 방법으로 자기 세션을 열고 그때부터 쓴다(`QueryWindowContext.openOwn`). 함께 쓰던 주 세션과 그 트랜잭션은 그대로 남는다
  ([swing-sql-editor-session-ui.md](swing-sql-editor-session-ui.md) "주 세션을 함께 쓰는 창의 자기 세션").
- 닫기: 창을 닫을 때, 창의 연결을 바꿀 때 작업 스레드에서 닫는다.
- 연결 끊기: 인스턴스가 모든 문맥을 닫는다(`JDBCRemoteInstance.shutdown`). 끊기 전 질문(`ExitTransactionCheck.confirmDisconnect`)은 연결의 모든 문맥을 보므로
  창마다의 세션이 모두 목록에 나오고, 목록은 문맥 이름 대신 창 이름("연결 (SQLQuery1.sql)")이다. 다시 연결하면 창마다 새 세션을 연다.
- 다시 연결(연결 유지 실패 등 무효화): 같은 문맥 객체가 다시 연결되므로 창은 같은 세션을 계속 쓴다. 창의 세션 하나만 끊겼으면 그 세션만 다시 연다
  (아래 "끊긴 세션의 쿼리 창").
- 연결 새로 고침(Object Explorer의 Refresh, DDL 뒤 연결 전체 새로 고침): 세션을 닫지 않는다. 2026-11-13 전에는 PostgreSQL이 모든 세션을 닫고
  다시 열어 다른 창의 트랜잭션이 묻지 않고 롤백되었다([connection-lifecycle.md](connection-lifecycle.md) "연결 새로 고침과 세션", 앱 변경 #109).

### 트랜잭션 안전

창의 자기 세션을 끝내는 동작은 열린 트랜잭션(`QMTransactionState.isOpen()`, 상태 줄·끊기·끝내기 질문과 같은 기준, 2026-11-08부터 DB의 답
[idle-transactions.md](idle-transactions.md) "트랜잭션 상태")이 있으면 먼저 Commit / Roll back / Cancel을 묻는다.

| 동작 | 질문 | 취소하면 |
|---|---|---|
| 쿼리 창 닫기 | 저장 질문 뒤에 "쿼리 창 X의 세션에 커밋하지 않은 트랜잭션이 있습니다" | 창이 열린 채 남음 |
| ~~연결 콤보로 연결 바꾸기~~ | 2026-11-12 삭제: 쿼리 창은 한 서버의 창이라 연결 콤보가 없다([swing-frontend.md](swing-frontend.md) "쿼리 창은 한 서버의 창") | |
| 연결 변경(2026-11-12, 앱 변경 #73: SQL Editor 도구 막대의 첫 단추, 문서 탭 메뉴, Query > Change Connection…) | 목록에서 다른 서버를 고르고 "변경"을 누른 뒤 같은 질문(창 닫기와 같은 `confirmEndSession`). 저장하지 않은 결과 변경이 있으면 그 전에 버릴지 묻는다([swing-frontend.md](swing-frontend.md) "쿼리 창의 연결 변경") | 창의 서버·세션·트랜잭션·결과가 그대로 |
| 기본 DB 콤보로 다른 인스턴스의 DB 고르기(PostgreSQL) | 같음. 격리 문맥은 다른 DB로 다시 연결한다(`PostgreExecutionContext.setDefaultCatalog`) | 콤보가 이전 DB로 돌아감 |
| 연결 끊기, 다시 연결, 삭제, Chromite 끝내기 | 기존 질문(#97)이 창마다의 세션을 창 이름으로 보임 | 기존과 같음 |

창들이 주 문맥을 함께 쓰는 설정에서는 창을 닫아도 세션이 끝나지 않는다. 같은 문맥에서 도는 다른 창이 남으면 그 창의 상태 줄이 트랜잭션을 보이므로 묻지 않는다.
그 문맥(연결의 기본 DB의 것이든, PostgreSQL에서 다른 DB의 개체로 연 창이 묶인 그 DB의 것이든)에서 도는 마지막 창을 닫거나 연결을 바꾸면 그 트랜잭션을 보일 창이
없으므로 같은 커밋/롤백/취소를 묻는다(`ExitTransactionCheck.confirmWindowLeave`, [swing-sql-editor-session-ui.md](swing-sql-editor-session-ui.md)
"다른 DB에 묶인 마지막 창이 떠날 때", "함께 쓰는 주 세션의 마지막 창이 떠날 때"). 세션은 닫지 않는다.

오류 복구(아래 "오류 복구와 열린 트랜잭션", `TransactionRecoveryGuard`)와 함께:
- 창의 세션은 인스턴스의 문맥 목록(`getAllContexts`)에 들어가므로 복구가 끝낼 문맥을 셀 때 창마다의 세션이 모두 들어간다. 코드를 바꿀 필요가 없었다.
- 중단된 트랜잭션(PostgreSQL 25P02)의 롤백은 실패한 창의 문맥 하나만 대상이다. 알림은 그 창 이름으로 뜨고 다른 창의 트랜잭션은 그대로다.
- 한 창의 세션이 끊기면 복구는 그 창의 세션만 다시 연다(2026-11-08, 아래 "끊긴 세션의 쿼리 창"). 주 문맥(창들이 함께 쓰는 설정)이나 메타데이터 문맥이
  끊겼을 때만 데이터 소스 전체를 다시 연결하려 하고, 다른 창에 열린 트랜잭션이 있으면 다시 연결하지 않고 "연결 끊김" 알림이 그 창들을 이름으로 보인다
  (`SwingIdleTransactionService.describeQueryWindows`가 창의 실제 문맥을 비교). 알림의 다시 연결을 고르면 모든 창의 세션이 다시 연결된다.

### 창의 문맥을 따르는 것

| 기능 | 어떻게 |
|---|---|
| 실행(F5), 실제 계획 켜기·끄기, 쿼리 기록의 DB/스키마 | 준비 작업이 `QueryWindowContext.open`으로 얻은 문맥에서 엔진을 돌린다 |
| 예상 계획(Ctrl+L), 실제 계획 다시 계획 | 같은 문맥 |
| 기본 DB/스키마 콤보 | 그 문맥의 기본값을 읽고 바꾼다(이 창에만 적용) |
| 상태 줄 커밋 방식·열린 트랜잭션 칸, Query > Commit / Roll Back, 도구 막대 단추, 단축키, Transaction Log | `SqlEditorPanel.getExecutionContext`(1초마다와 상태가 바뀐 직후 읽음, 서버를 부르지 않음) |
| 열린 트랜잭션 목록 | 모든 문맥을 보므로 창마다 한 줄. 세션 열은 그 문맥을 쓰는 창 이름 |
| 유휴 알림·자동 롤백, 유휴 연결 닫기 | 모델 감시가 모든 문맥을 본다. 알림의 창 이름은 그 문맥을 쓰는 창 |
| 결과 표 편집·저장, `@export` | 결과를 읽은 문맥을 넘겨받는다(`SQLQueryDataContainer`, `ResultSetEditModel`). 저장이 자동 커밋을 잠시 끄는 문맥도 이 창의 것이다 |
| 자동완성 | 요청에 창의 문맥을 넣는다(기본 스키마). 아직 세션이 없으면 주 문맥 |
| Chromite Agent | 새 대화와 "이 쿼리에 대해 묻기"의 현재 DB는 창의 문맥. `openInEditor`는 새 창을 열고 새 창은 자기 세션을 연다 |
| 연결 설정의 자동 커밋 적용(`AutoCommitApplier`) | 이미 연결의 모든 문맥에 적용한다. 질문의 이름이 창 이름이다 |

### 늦은 작업의 세션 (2026-11-12)

- **결함:** 창의 기본 DB 읽기(`SqlEditorPanel.refreshSchemas`)와 커밋 방식 읽기(`refreshTransactionMode`)는 작업 스레드에서 `openWindowContext` →
  `QueryWindowContext.open`으로 창의 세션을 연다. 연결 변경(앱 변경 #73)이나 창 닫기 전에 옛 서버를 위해 시작된 작업이 `release` 뒤에 `open`에 오면 묶음이 비어 있어
  옛 서버에 새 자기 세션을 열었다. 다음 서버의 `open`은 묶음을 바꾸며 그 세션을 닫지 않으므로 연결을 끊을 때까지 주인 없는 세션이 남았다(옛 서버가 운영일 수 있다).
- **고침:** `QueryWindowContext`가 창의 지금 서버를 안다(`setServer`: 창을 만들 때, 서버를 고르거나 바꿀 때 `applyServer`). `open`은 그 서버의 데이터 소스가 아니면
  세션 없이 `DBException`으로 거절한다. `release`(연결 변경, 창 닫기 `dispose`)는 서버를 비워 그 사이에 온 작업도 거절한다. 모든 여는 경로가 `open`을 지난다.
  거절만 한다: 문맥을 닫거나 트랜잭션을 끝내지 않는다. 늦은 작업의 결과는 창이 이미 버리고(일련번호), 두 읽기는 거절을 디버그 기록으로만 남긴다.
- **증명(임시 시험 고리로 `open`을 8초 늦춤, 커밋에는 없음):** PostgreSQL 창을 열자마자 SQL Server로 연결 변경, 15초 뒤 두 번째 세션으로 셈.
  고치기 전: `pg_stat_activity`에 `SQLEditor <LATE2.sql>`(idle, 트랜잭션 없음)이 남고 창을 닫은 뒤에도 남음. 고친 뒤: PostgreSQL 0, SQL Server 1(창의 세션),
  디버그 기록에 거절. 늦은 작업이 걸린 채 창을 닫은 경우도 0. 지연 없이 바꾸면 옛 세션 1 → 0, 새 세션 1, 실행 `@@SERVERNAME`.
- **남은 경로(보고):** 작업이 `release` 전에 이미 옛 세션을 얻어 그 위에서 읽고 있는 중에 연결을 바꾸거나 창을 닫으면, `release`가 그 세션을 닫는다(창 닫기와 같은 예전 경로).
  수동 커밋 세션에서 그 읽기가 트랜잭션을 시작했다면 닫을 때 끝난다. 이번 고침은 이 경로를 바꾸지 않았다.

### 세션 수

쿼리 상태 줄의 커밋 방식 칸 도구 설명 맨 아래에 "세션: 이 창만 쓰는 세션(이 연결에 열린 세션 N개)" 또는 "…다른 쿼리 창과 함께 쓰는 세션(…)"을 보인다.
N은 연결의 모든 인스턴스의 실행 문맥 수다(주, 메타데이터, 쿼리 창, Activity Monitor, Chromite Agent 등 Chromite가 서버에 연 세션 모두). 1초마다 다시 센다(메모리 목록만).

### 확인 (2026-11-07)

이 브랜치의 제품 빌드를 복사해 자기 작업 공간으로 실행하고, 앱 안에서 Swing API로 누르는 스크립트(OS 입력 없음)로 확인했다.
연결은 수동 커밋, 이 작업 전용 DB `chr_p3_sepconn`의 `sep_test`(행 1~10).
행 값과 세션은 다른 세션(`docker exec … psql` / `sqlcmd`)에서 읽었다.

| 확인 | PostgreSQL 17 (55432) | SQL Server 2022 (51433) |
|---|---|---|
| 두 창의 세션 | `pg_backend_pid` 34029 / 34032, 서버 `application_name` `Chromite 0.1.0 - SQLEditor <SQLQuery1.sql>` 등 | `@@SPID` 54 / 55, `program_name` `… SQLEditor <SQLQuery4.sql>` 등 |
| A의 UPDATE(행 1)가 커밋 전 B에 안 보임(B에서 확인) | B의 SELECT: 행 1 = `orig`(A 안에서는 `A-pending`) | B의 `WITH (READPAST)` SELECT: 행 1이 A의 잠금으로 빠지고 행 2만 |
| 상태 줄 세션 줄 | "세션: 이 창만 쓰는 세션(이 연결에 열린 세션 4개)" | 같음 |
| 열린 트랜잭션 목록 | `SQLQuery1.sql`, `SQLQuery2.sql` 두 줄 | `SQLQuery4.sql`, `SQLQuery5.sql` 두 줄 |
| A에서 Commit | 행 1 = `A-pending`, B의 행 2 = `orig`(B의 상태 줄은 여전히 열린 트랜잭션) | 행 1 커밋, B의 변경은 뒤에 끊기 질문에서 롤백되어 행 2 = `orig`(A의 커밋에 들어가지 않음) |
| 열린 트랜잭션이 있는 A 닫기 | 저장 질문 뒤 "쿼리 창 SQLQuery1.sql의 세션에 커밋하지 않은 트랜잭션…"; 취소 → 창·트랜잭션 남음; 롤백 → 창 닫힘, 행 3 = `orig`, 서버에서 A 세션 사라짐 | 같은 질문, 롤백 → 행 3 = `orig` |
| 끊기 | 질문 목록 "PostgreSQL 테스트 (SQLQuery2.sql)", "(SQLQuery3.sql)"; 취소 → 그대로; 롤백 → 끊김, 행 2·4 = `orig`, 서버 세션 0 | "SQL Server 테스트 (SQLQuery5.sql)", "(SQLQuery6.sql)"; 롤백 → 끊김, 행 4 = `orig` |
| 설정 끄기 | Options > Query Execution "한 연결의 쿼리 창들이 한 세션을 함께 씀": 두 창 pid 같음(34131 = Main), B의 UPDATE를 C가 봄, 목록 한 줄 "SQLQuery2.sql, SQLQuery3.sql", C의 Commit이 B의 변경을 커밋(행 5 = `B-shared`) | 연결 대화상자 "쿼리 창들이 한 세션을 함께 씀"(`custom-properties`에 `NEVER` 저장): 두 창 SPID 52 = Main, B의 Commit이 A의 변경을 커밋(행 5 = `A-shared`) |

오류 복구(#120)와 함께(2026-11-08, PostgreSQL, 수동 커밋):
- B에 열린 트랜잭션(UPDATE), A에서 UPDATE → `SELECT 1/0` → `SELECT 1`: 알림 "서버가 트랜잭션을 중단함 … 쿼리 창 SQLQuery1.sql …"은 A에만 뜨고,
  B는 같은 세션(pid 34716)에서 `idle in transaction` 그대로. A는 알림의 롤백으로 끝냄.
- A의 세션을 밖에서 `pg_terminate_backend` → A에서 `SELECT 4`: 알림 "연결 끊김 … 57P01 … 쿼리 창 SQLQuery2.sql: 00:11:16부터 문장 2개", 다시 연결하지 않음.
  B는 같은 pid로 `idle in transaction`, 행 2는 밖에서 `orig`(커밋도 롤백도 되지 않음).

확인한 뒤 행을 `orig`로 되돌리고 확인용 DB를 지웠다. 연결 콤보로 연결 바꾸기와 PostgreSQL 다른 DB 고르기의 질문은 실행해 보지 않았다(창 닫기와 같은 `confirmEndSession` 경로).

### SWT와 다른 점

- SWT 편집기의 "별도 연결 전환" 명령(`SQLEditorHandlerSeparateConnectionSwitch`)은 옮기지 않았다. 연결 대화상자의 연결별 값으로 대신한다.
- SWT는 설정이 바뀌면 열린 편집기의 문맥을 바로 바꿨다(`EDITOR_SEPARATE_CONNECTION` 속성 변경 이벤트). Chromite는 열린 트랜잭션이 다른 세션으로
  옮겨진 것처럼 보이지 않도록 바꾼 뒤 연결하는 창부터 적용한다.
- SWT `OpenContextJob`은 새 문맥의 기본값을 정한 뒤 그 문맥을 커밋했다. Chromite는 기본값을 따로 정하지 않고 `initFrom` 복사만 쓴다(모델의 문맥 초기화가 이미 커밋한다).
- SWT 스크립트 파일에 저장해 둔 기본 스키마 복원(`SQLEditor.autoSaveActiveSchema`)은 Swing에 그 기능이 없어 없다.

## 오류 복구와 열린 트랜잭션

문장이 실패하면 모델의 실행 복구(`DBExecUtils.tryExecuteRecover`)가 원인에 따라 복구하고 다시 실행한다. 업스트림 복구는 묻지 않고 트랜잭션을 끝냈다
(설정 작업 에이전트가 2026-11-07에 발견).

| 경로 | 언제 | 업스트림이 한 일 | 잃는 것 |
|---|---|---|---|
| 중단된 트랜잭션(`TRANSACTION_ABORTED`) | PostgreSQL(과 그 계열, Trino): 트랜잭션 안에서 문장이 실패한 뒤의 문장이 "current transaction is aborted"(25P02) | 그 문맥(오류에 문맥이 없으면 데이터 소스의 모든 문맥)을 롤백하고 다시 실행. 롤백은 쿼리 관리자에 기록하지 않음(`InvalidateJob.invalidateTransaction`, `enableLogging(false)`) | 서버가 이미 중단한 트랜잭션이라 커밋할 수 있는 데이터는 없다. 그러나 사용자는 앞 문장이 아직 있다고 믿고, 상태 줄도 계속 "열린 트랜잭션"을 보였다 |
| 끊긴 연결(`CONNECTION_LOST`) | 모든 DB: SQLState 08xxx, 소켓 오류(SQL Server "Connection reset", MariaDB·PostgreSQL에서 세션이 끊김 등) | 데이터 소스와 그 네트워크 처리기를 쓰는 데이터 소스의 **모든** 문맥을 닫고(수동 커밋이면 닫기 전에 롤백, `JDBCDataSource.closeConnection`) 다시 연결한 뒤 다시 실행. 알림은 "다시 연결함" 정보뿐 | 끊긴 문맥의 트랜잭션(서버가 이미 버림)과 **끊기지 않은 다른 문맥**(Chromite Agent 세션 등)의 살아 있는 트랜잭션 |
| 연결 유지 핑(`KeepAlivePingJob`) | 연결 설정의 연결 유지 간격이 있을 때, 문맥 하나라도 죽었으면 | 위와 같은 다시 연결 | 위와 같음 |

복구를 거치는 호출: 쿼리 창의 읽기만 하는 SELECT 하나(2026-11-12부터 허용 목록, 아래 "연결이 끊긴 쿼리"), 메타데이터 읽기,
실행 계획, 자동 완성 분석, 데이터 전송 등. 쓰는 저장(결과 표, 표 디자이너, 개체 변경)은 다시 연결만 하고 다시 실행하지 않는다(같은 절의 전수 확인 표).

### 바꾼 것: 멈추고 묻는다

- **판단.** 복구가 끝낼 문맥 중 열린 트랜잭션이 있으면(`QMTransactionState.isOpen()`: 2026-11-08부터 DB가 무언가를 쥐었다고 답했거나 명시적으로 시작했거나
  확인할 수 없음, 상태 줄·목록과 같은 기준, [idle-transactions.md](idle-transactions.md) "트랜잭션 상태") 복구하지 않는다.
  다시 연결은 Chromite Agent 세션(`DBServiceUnrecordedSessions.isConnectionInUse`)도 본다. 판단은 `TransactionRecoveryGuard`(모델)가 한다.
  - 실패한 시도 자신의 문장은 셈에서 뺀다: 세션으로 부른 복구는 첫 시도 전의 트랜잭션 상태를 기억하고(`TransactionRecoveryGuard.Attempt`), 그 문맥은 그때 열려
    있었을 때만 연 것으로 본다. 커밋 직후 첫 SELECT에서 연결이 끊긴 경우처럼 잃을 것이 없으면 전처럼 다시 연결한다.
  - 자동 커밋 문맥과 메타데이터 읽기만 한 문맥은 잃을 것이 없으므로 전처럼 복구한다.
  - 한 세션에서 여러 문장을 실행하는 작업(SQL 스크립트 작업) 중에는 DB의 마지막 답이 그 문장들보다 먼저라서 문장 분류로 정한다(2026-12-06, 아래 "실행 중인 작업의 트랜잭션 상태").
- **멈춤.** 복구하지 않고 원래 오류를 호출자에게 그대로 돌려준다(쿼리 창의 Messages 탭에 서버 오류). 핑은 다시 연결하지 않고 연결을 그대로 둔다.
- **알림(닫을 때까지 남음, `UIServiceIdleTransactions` → `SwingIdleTransactionService`).**
  - 중단된 트랜잭션: "서버가 트랜잭션을 중단함 — 오류가 나서 서버가 {쿼리 창}의 열린 트랜잭션을 중단했습니다. {시각}부터 실행한 문장 N개는 사라졌고 커밋해도
    저장되지 않습니다. 계속하려면 롤백하십시오." 단추 **롤백**은 다른 커밋·롤백과 같은 경로(`IdleTransactionMonitor.endTransaction`, 보여 준 트랜잭션만)다.
    같은 트랜잭션의 알림이 떠 있으면 다시 띄우지 않는다(멈춘 뒤의 문장은 모두 같은 오류).
  - 끊긴 연결: "연결 끊김 — 연결 X이(가) 끊겼습니다: {오류 첫 줄}. 다시 연결하면 아래의 열린 트랜잭션이 끝나므로 자동으로 다시 연결하지 않았습니다: {세션: 문장 N개}…
    아직 동작하는 세션의 변경을 남기려면 먼저 커밋하십시오(도구 > 열린 트랜잭션). 다시 연결하면 나머지는 버려집니다." 단추 **다시 연결**은 업스트림 복구와 같은
    `InvalidateJob.invalidateDataSource`를 사용자가 고른 뒤에 하고(`TransactionRecoveryGuard.reconnect`), 끝낸 트랜잭션을 쿼리 관리자에 롤백으로 기록한다
    (다시 연결은 문맥 객체를 그대로 두고 옛 연결을 기록 없이 닫아 상태 줄이 사라진 문장을 계속 보였기 때문이다). 핑은 같은 연결 객체에 한 번만 알린다.
- **왜 "알림만 하고 복구"가 아니라 "멈추고 묻기"인가.** 중단된 트랜잭션은 롤백 말고 할 일이 없지만, 사용자가 무엇이 사라졌는지 보고 직접 끝내야 다음 문장이 새
  트랜잭션이라는 것을 안다. 끊긴 연결은 살아 있는 다른 문맥의 트랜잭션까지 끝내므로 먼저 커밋할 기회를 주어야 한다.
- **PostgreSQL의 COMMIT.** 중단된 트랜잭션에 COMMIT을 보내면 서버가 ROLLBACK으로 끝낸다(pgjdbc 기본 설정에서 오류 없음). 그래서 알림에 "커밋해도 저장되지 않습니다"를 적었다.
- 절전 뒤 다시 검증(`DataSourceMonitorJob.invalidateSleptConnections`)과 절전 때 연결 닫기는 2026-11-08부터 쓰는 중인 연결(열린 트랜잭션 등)을 건너뛴다
  ([connection-lifecycle.md](connection-lifecycle.md) "절전"). 쿼리 창의 "실행 전 연결 다시 검증"(`isInvalidateBeforeExecute`)은 Swing이 켜지 않는다(기본 `false`, 재정의 없음).
  오류로 멈춘 스크립트의 자동 롤백(`STOP_ROLLBACK`)은 #117이 고쳤다([swing-options.md](swing-options.md)).
- 문장 오류 때 롤백(`query.rollback-on-error`)과 취소가 안 될 때 세션 단위 취소(`execute.cancel.checkTimeout`)는 2026-11-08부터 모델이 읽지 않는다.
  설정 파일이나 가져오기로 다시 켤 수 없고, 남은 값은 시작할 때 지운다([swing-options.md](swing-options.md) "Errors and Timeouts"의 "두 키를 끄는 방법").

### 확인 (2026-11-07)

이 브랜치의 제품 빌드를 복사해 자기 작업 공간으로 실행하고 프로세스 안에서 Swing API로 누르는 스크립트(OS 입력 없음)로 확인했다. 연결은 수동 커밋,
전용 DB `chr_srd`의 `t`. 세션을 끊는 것은 다른 세션(`docker exec`)에서 했다(PostgreSQL `pg_terminate_backend`, SQL Server `KILL`, MariaDB `KILL`).

| 확인 | 결과 |
|---|---|
| PostgreSQL: INSERT → `SELECT 1/0`(오류) → `SELECT 1` | `SELECT 1`은 25P02 오류로 멈춤, 알림 "서버가 트랜잭션을 중단함 … 23:31:51부터 실행한 문장 3개는 사라졌고 커밋해도 저장되지 않습니다", 상태 줄 "열린 트랜잭션 (문장 3개)" 그대로, 서버 `idle in transaction (aborted)`(롤백되지 않음). 다음 문장도 같은 오류지만 알림은 하나 |
| 알림의 롤백 | 서버 `idle`·`ROLLBACK`, 상태 줄 칸 사라짐, 다음 문장 정상 |
| PostgreSQL: SELECT·INSERT(열린 트랜잭션) 뒤 세션 끊김 → `SELECT 4` | 다시 연결하지 않음(서버에 주 세션 없음), 알림 "연결 끊김 … 57P01 … 쿼리 창 SQLQuery1.sql: 문장 3개", 상태 줄 그대로 |
| 알림의 다시 연결 | 다시 연결("활성 연결 수 2/2"), 상태 줄 칸 사라짐(쿼리 관리자에 롤백 기록), 다음 문장 정상 |
| PostgreSQL: 롤백 뒤(열린 트랜잭션 없음) 세션 끊김 → `SELECT 6` | 전처럼 묻지 않고 다시 연결해 실행(로그 "Invalidate datasource"), 알림 없음 |
| SQL Server: INSERT → `SELECT 1/0`(오류) → `SELECT 7` | 알림 없음, 서버 `open_tran = 1`(INSERT가 그대로 남음, SQL Server는 문장 오류로 트랜잭션을 끝내지 않음) |
| SQL Server: 세션 `KILL` → `SELECT 8` → 다시 연결 | 다시 연결하지 않고 알림("08S01 연결이 닫혔습니다", 문장 3개) → 다시 연결 뒤 칸 사라짐, 정상 |
| MariaDB: INSERT → 없는 표 SELECT(오류) → `SELECT 7` | 알림 없음, 서버 `trx_state RUNNING, rows_modified 1`(INSERT가 그대로) |
| MariaDB: 세션 `KILL` → `SELECT 8` → 다시 연결 | 다시 연결하지 않고 알림("08000 Socket error", 문장 4개) → 다시 연결 뒤 칸 사라짐, 정상 |

연결 유지 핑 경로(`KeepAlivePingJob`)는 같은 판단을 쓰지만 연결 유지 간격을 켜고 실행해 보지는 않았다.

## 실패한 개체 저장의 트랜잭션 (2026-12-05, 앱 변경 #230)

### 보고와 실제

- 보고(앱 변경 #227 중 관찰): PostgreSQL 수동 커밋 연결에서 개체 저장(이름 바꾸기, 속성 편집, 디자이너 저장, 삭제처럼 스크립트 미리 보기를 지나 주 세션에서 도는 명령)이
  실패하면 주 세션의 트랜잭션이 중단된 채 열려 남고, 뒤 문장이 모두 25P02로 실패하며, 아무도 이유를 알리지 않는다.
- 다시 보니(`origin/command` 125e0e8012 빌드) **서버에는 중단된 트랜잭션이 남지 않았다.** 표 이름 바꾸기 `t1 → t2`(42P07)와 기본 DB 이름 바꾸기(0A000) 뒤
  `pg_stat_activity`의 주 세션은 `idle`(트랜잭션 없음)이었다. 모델의 저장(`AbstractCommandContext.saveChanges`)이 오류 뒤에 그 세션을 롤백했기 때문이다.
  틀린 것은 **앱의 표시뿐**이었다.
- 그 롤백은 쿼리 관리자에 기록하지 않았다(`session.enableLogging(false)` → `JDBCExecutionContext.rollback`이 `handleTransactionRollback`을 부르지 않음).
  트랜잭션 상태(`QMTransactionTracker`)는 저장 세션이 닫힐 때 물은 답(pgjdbc `getTransactionState` = `FAILED` → `Hold.ABORTED`)을 그대로 지녀,
  앱의 모든 열린 트랜잭션 표시가 서버에 없는 "중단된 트랜잭션"을 보였다. 다음 개체 변경은 그 유령 트랜잭션을 두고 커밋 / 롤백 / 취소를 물었고
  ("잠금 유지 또는 명시적으로 시작함"으로 적힘), 끊기·끝내기 질문과 열린 트랜잭션 목록도 같았다. #227의 "중단된 채 남는다"는 이 표시를 본 것이다.
- 같은 원인이 SQL Server에도 있었다: 표 이름 바꾸기 실패(15335) 뒤 주 세션은 서버에서 `open_transaction_count` 0인데 앱은 "열린 트랜잭션: 데이터 변경 있음"을 보였다.
  MariaDB는 DDL이 바로 커밋되어 답이 "트랜잭션 없음"이라 유령이 없었다.

### 바꾼 것 (사용자 결정 2026-12-05, B: 명령이 스스로 롤백한다)

- `AbstractCommandContext.saveChanges`의 오류 처리(수동 커밋 세션, 저장이 세션을 자동 커밋으로 바꾸지 않은 경우): 실패한 명령의 트랜잭션을 전처럼 명령이 직접
  롤백한다. 모든 DB에서, 서버가 트랜잭션을 중단했어도(PostgreSQL) 같다. 바뀐 것은 그 롤백을 **쿼리 관리자에 기록**하는 것 하나다(`enableLogging(false)` 삭제).
  그래서 열린 트랜잭션 표시가 롤백 뒤 서버와 같이 "트랜잭션 없음"이 되고, 쿼리 관리자에 그 세션의 "트랜잭션 / 롤백" 행이 남는다.
- 묻지 않고 롤백해도 되는 이유: 개체 변경 전 질문(`ExitTransactionCheck.confirmObjectChange`)이 그 연결의 열린 트랜잭션을 먼저 커밋·롤백·취소로 끝내게 하므로,
  이 트랜잭션에는 실패한 명령 자신의 문장만 있다. 중단된 트랜잭션은 롤백으로만 끝나고, 롤백하지 않으면 명령의 반만 커밋할 수 있게 된다(디자이너의
  "저장이 중간에 실패할 때"도 이 롤백을 전제로 한다). 사용자에게 묻는다면 답할 때까지 그 세션을 쓸 수 없다.
- 열린 트랜잭션 질문의 목록(`ExitTransactionCheck.describe`): 중단된 트랜잭션을 "오류로 중단된 트랜잭션: 롤백해야 끝남, 커밋해도 저장되지 않음"
  (`UpdateMessages.exit_txn_aborted_item`)으로 적는다. 전에는 "잠금 유지 또는 명시적으로 시작함"이었다. 개체 저장 뒤에는 이제 이 상태가 남지 않고, 수동 커밋
  쿼리 창의 문장이 실패해 서버가 트랜잭션을 중단했을 때 보인다(아래 확인 표). 쿼리 창 상태 줄의 열린 트랜잭션 칸은 전부터 도구 설명에 "오류로 중단됨(롤백해야 끝남)"을
  보인다. 열린 트랜잭션 목록(도구 > 열린 트랜잭션)에는 쥔 것을 보이는 열이 없어 바꾸지 않았다.
- 같은 저장 경로를 지나는 것: Object Explorer의 이름 바꾸기·삭제·새 개체(`ExplorerObjectCommands.runChange`), 속성 편집(`ObjectPropertyEdits`), 표 디자이너
  (`TableDesignSession.save`), 데이터 전송의 대상 표 만들기(`DatabaseTransferUtils`). 결과 표 저장(`ResultSetEditPersister`)은 다른 경로다: 저장 앞에 개체 변경 전 같은
  질문이 없어 사용자의 트랜잭션 안에서 실행한다. 이 절을 쓸 때는 "실패하면 롤백하지 않고 사용자의 트랜잭션에 둔다"고 적었으나 틀렸다. 실제로는 엔진
  (`DBDResultSetDataUpdater.rollbackChanges`)이 저장점 없이 열린 트랜잭션 전체를 롤백했다. 2026-12-06에 저장점까지만 롤백하도록 고쳤다(아래 "실패한 결과 표 저장의 트랜잭션").
- 쿼리 창의 실패한 문장: 원인이 다르다(조용한 롤백이 없고 서버가 실제로 중단). 상태 줄이 열린 트랜잭션(도구 설명 "오류로 중단됨")을 보이고 다음 문장의 25P02에서
  "서버가 트랜잭션을 중단함" 알림이 뜬다. 바꾸지 않았다.

### 다른 DB

| DB | 문장 오류 뒤 트랜잭션 | 이번 경로 |
|---|---|---|
| PostgreSQL(과 같은 방언을 쓰는 서버) | 중단됨(25P02, 롤백만 받음, COMMIT은 롤백이 됨) | 명령이 롤백, 기록됨 |
| SQL Server | `XACT_ABORT OFF`(기본): 트랜잭션은 그대로(문장만 실패). `XACT_ABORT ON`: 서버가 트랜잭션 전체를 바로 롤백(`@@TRANCOUNT` 0). 커밋할 수 없는(`XACT_STATE() = -1`) 트랜잭션은 그 배치의 CATCH 안에만 있고 배치가 끝나면 서버가 롤백한다 | 명령이 롤백, 기록됨 |
| MariaDB·MySQL | 문장만 롤백(교착 상태 1213은 트랜잭션 전체). DDL은 바로 커밋 | 유령 없음, 바뀐 것 없음 |
| Oracle | 문장 단위 롤백, DDL은 바로 커밋 | 확인하지 않음(코드 경로는 같음) |

### 확인

전 = `origin/command` 125e0e8012 빌드, 후 = 이 브랜치 빌드(B). 사설 작업 공간·설정·데이터 폴더, 앱 안 시험 에이전트(OS 입력 없음), 한국어 150 %.
시험 VM PostgreSQL 17 `chr_230`, SQL Server 2022 `chr_230`, 수동 커밋 연결. 서버 상태는 다른 세션에서 `pg_stat_activity`·`sys.dm_exec_sessions`로 읽었다.

| 경우 | 전 | 후 |
|---|---|---|
| PostgreSQL 표 이름 바꾸기 `t1 → t2`(42P07) 실행 | 오류 창만. 서버 주 세션 `idle`, 앱 상태 `ABORTED`(유령) | 오류 창만(알림 없음). 서버 주 세션 `idle`(마지막 문장 `ROLLBACK`), 앱 트랜잭션 없음, 쿼리 관리자 "Main <chr_230> 트랜잭션 롤백" |
| 그다음 이름 바꾸기 `t1 → t3`, 되돌리기 `t3 → t1` | 유령 트랜잭션을 두고 커밋/롤백/취소 질문 | 질문 없이 둘 다 성공, 쿼리 관리자 커밋 두 번, 다른 세션에서 표 `t1` 확인. 연결 끊기·끝내기 질문(`ExitTransactionCheck`)도 묻지 않음 |
| 삭제: 뷰가 기대는 `t1` DROP(2BP01) | — | 오류 창만, 쿼리 관리자 `ROLLBACK`, 앱·서버 트랜잭션 없음, 끝내기 질문 없음 |
| SQL Server 표 이름 바꾸기 실패(15335) | 서버 `open_transaction_count` 0, 앱 "열린 트랜잭션: 데이터 변경 있음"(유령), 다음 변경이 그것을 물음 | 쿼리 관리자 "Main 트랜잭션 롤백", 서버 0, 앱 트랜잭션 없음, 다음 이름 바꾸기와 되돌리기가 질문 없이 성공, 끊기·끝내기 질문 없음 |
| 쿼리 창에 커밋하지 않은 `INSERT`가 있을 때 이름 바꾸기 | 질문 | 같은 질문 "… (SQLQuery1.sql) - 열린 트랜잭션: 데이터 변경 있음", 취소 → 이름 바꾸기 안 함, 쿼리 창 트랜잭션 그대로(서버 `idle in transaction`) |
| 쿼리 창 `INSERT` → `SELECT 1/0` 뒤 연결 끊기 질문 | 줄 "잠금 유지 또는 명시적으로 시작함" | 줄 "오류로 중단된 트랜잭션: 롤백해야 끝남, 커밋해도 저장되지 않음", 취소 |

- 시험 트랜잭션은 모두 쿼리 창의 `ROLLBACK`으로 명시적으로 끝냈다. 시험 DB는 끝에 지웠다(카탈로그 조회 0건).
- 회귀 테스트는 실행하지 않았다.

## 실패한 결과 표 저장의 트랜잭션 (2026-12-06, 앱 변경 290)

- 문제: 수동 커밋 쿼리 창에서 결과 표 저장이 실패하면 그 세션의 열린 트랜잭션 전체(그 전에 저장한 행, 창에서 실행한 문장)가 묻지 않고 롤백되었다.
  알림은 "이번 저장의 문을 롤백했습니다"였다. Oracle·PostgreSQL·SQL Server·MariaDB에서 같았다.
- 원인: 저장 엔진(`DBDResultSetDataUpdater`)이 저장점을 `supportsSavepoints()`가 참일 때만 잡는데 JDBC에서는 늘 거짓이라, 실패 뒤 `rollback(session, null)`
  = `Connection.rollback()`이었다. 위 절(#230)의 개체 저장과 달리 저장 앞에 열린 트랜잭션을 묻는 질문이 없어, 그 롤백이 사용자의 작업을 지웠다.
- 바꾼 것(사용자 결정 2026-12-05와 같은 모양: 명령은 자기 문장만 롤백): 저장 앞에 저장점을 만들어 보고, 실패하면 그 저장점까지만 롤백한다. DB가 트랜잭션이
  이미 없다고 답하면(SQL Server `XACT_ABORT ON`) 롤백하지 않고 서버가 전체를 롤백했다고 알린다. 저장점을 만들 수 없는 드라이버는 아무것도 롤백하지 않고
  실패 뒤 롤백 / 유지를 묻는다(사용자 결정 2026-12-07 "B: 실패 뒤 묻기", 앱 변경 293. 롤백은 쿼리 > 롤백의 공용 경로로 트랜잭션 전체를, 유지는 아무것도 보내지
  않는다. 그 전에는 묻지 않고 전체를 롤백했다). 저장 전 트랜잭션에 잃을 것이 없었으면(아래 "앱이 통째로 롤백해도 되는 트랜잭션") 저장점 없이
  실패할 때 트랜잭션 전체를 롤백해 쥔 것 없는 트랜잭션을 남기지 않는다(검토 반영). 자세한 것과 DB별 확인 표: [swing-grid-editing.md](swing-grid-editing.md) "실패한 저장의 롤백".
- 취소한 저장(2026-12-07, 앱 변경 295): 저장 중 취소는 실패한 저장과 같은 규칙으로 끝난다(저장점까지, 잃을 것이 없던 트랜잭션은 통째로, 저장점이 없으면
  롤백 / 유지를 물음). 전에는 문장 사이의 취소가 아무것도 되돌리지 않아 실행된 저장 문장이 열린 트랜잭션에 남았는데 알림은 "이번 저장의 문만 롤백"이었고,
  표는 모든 변경을 남겨 다시 저장하면 같은 문장을 또 보냈다. 자세한 것: [swing-grid-editing.md](swing-grid-editing.md) "취소한 저장".
- 쿼리 관리자: 저장점 만들기·롤백은 기록되지 않는다. 실패한 저장 뒤 트랜잭션은 열린 채이고(맞음), 데이터 변경 수는 되돌려진 문장까지 센다(앱 변경 287 관련, 고치지 않음).

## 실패한 커밋 뒤의 트랜잭션 (2026-12-07, 앱 변경 300)

- 문제: PostgreSQL(지연 제약)·Oracle(ORA-02091)은 실패한 COMMIT에서 트랜잭션을 롤백한다. 그런데 결과 표의 저장하고 커밋은 "열린 트랜잭션에 저장했지만 커밋하지
  못했습니다"라고 알리고 저장한 행을 받아들였고, 쿼리 > 커밋과 끝내기 질문(창 닫기·끊기·연결 바꾸기·앱 끝내기 등)에서 고른 커밋은 "트랜잭션을 끝내지 못했습니다"라고
  알렸다. 사용자는 남지 않은 트랜잭션을 끝내려 하거나, 사라진 변경이 남았다고 믿었다.
- 바꾼 것: 커밋이 실패하면 같은 작업 스레드에서 DB에 묻는다(`SwingIdleTransactionService.checkFailedCommit` → `QMUtils.refreshTransactionState`, 쿼리 관리자는
  실패한 커밋도 기록하고 다시 묻는다). 없음 = "커밋하지 못해 DB가 트랜잭션을 롤백했습니다. 변경 내용은 저장되지 않았습니다", 열림 = 전과 같음, 알 수 없음 =
  "트랜잭션이 아직 열려 있는지 확인하지 못했습니다". 커밋·롤백을 더하지 않는다. 결과 표 저장은 롤백된 변경을 보류 중으로 남긴다. 자세한 것과 DB별 확인:
  [swing-grid-editing.md](swing-grid-editing.md) "커밋이 실패한 저장하고 커밋".
- 롤백이 실패한 경우의 글("끝내지 못했습니다")은 바꾸지 않았다.
- 2026-12-27(작업 901): 쿼리 > 커밋·롤백, 열린 트랜잭션 목록, 조회 트랜잭션 끝내기와 끝내기 질문의 오류 창은 위의 글 아래에 까닭(`ErrorText.describe`)을 보인다
  (`SwingIdleTransactionService.describeFailedEnd`). 전에는 접힌 "자세히"에만 있어, 오류로 중단된 트랜잭션에 커밋을 다시 누르게 했다. 답이 오지 않은 커밋의 첫 문장은 그대로
  "저장되었는지 알 수 없습니다"이고, 예외도 같은 문장으로 시작하므로 두 번 쓰지 않는다. Chromite Agent의 트랜잭션은 드라이버의 오류만 보인다.
- 연결이 끊긴 때는 2026-12-27부터 따로 다룬다(아래 "답이 오지 않은 커밋").
- 2026-12-08(앱 변경 287): 쿼리 관리자 기록도 같은 답을 따른다. 전에는 `JDBCExecutionContext.commit`이 `finally`에서 커밋을 알려, 실패한 커밋이
  "transaction END committed=true"로 남았다(스마트 커밋도 그 커밋을 들었다). 이제 성공한 커밋만 커밋으로 알리고, 실패하면 예외를 넘기기 전에 같은 스레드가
  DB에 묻는다(`QMUtils.handleTransactionEndFailure`): 없음 = 기록을 롤백으로 끝냄, 열림·답 없음 = 기록을 연 채 둠. 위 글은 바뀌지 않았다
  (아래 "기록과 서버가 다를 때"의 "287").

### 답이 오지 않은 커밋 (2026-12-27, 작업 797·803)

- 문제: 커밋을 보낸 뒤 연결이 끊기면 서버가 커밋했는지 앱은 알 수 없다. 창을 닫을 때 고른 커밋이 이렇게 실패하면 앱은 "커밋하지 않은 변경은 이미 사라졌습니다"라고 했고(PostgreSQL에서
  커밋된 것을 확인), 결과 표의 저장은 "아무것도 저장하지 않았습니다"라고 했다. 저장한 뒤 그 창에서 실행한 문장의 오류도 서버가 트랜잭션을 롤백했다고 했다.
- 바꾼 것: `SwingIdleTransactionService.checkFailedCommit`이 DB에 묻기 전에 답이 오지 않은 커밋(`FailedCommit.LOST`)인지 본다. 연결이 없는 세션에 물으면 "트랜잭션 없음"이 나와
  롤백으로 읽힐 수 있기 때문이다. 오류의 SQLState가 08이거나, 드라이버의 분류가 연결 끊김이거나, `SQLTimeoutException`이거나, 연결 확인이 실패하면 `LOST`다(작업 803부터 앞의 셋은 아래처럼 커밋이 정한다).
  - 쿼리 > 커밋: "{0}의 트랜잭션 커밋에 서버가 응답하지 않아 변경 내용이 저장되었는지 알 수 없습니다. 다시 변경하기 전에 데이터를 확인하십시오."
  - 창 닫기·끊기·끝내기에서 고른 커밋: "커밋하는 중에 연결이 끊겼습니다 … 변경 내용이 저장되었는지 알 수 없습니다 … 이 세션을 버리고 계속하시겠습니까?" 단추 **버리기** / **취소**.
    세션의 줄은 커밋을 보내기 전의 것이다(작업 902). 답이 없으면 쿼리 관리자의 기록이 끝나 있어, 데이터를 바꾼 트랜잭션을 "잠금 유지 또는 명시적으로 시작함"이라고 했다.
  - 커밋 방식 전환과 연결 설정의 자동 커밋 적용에서 바꾸기 전에 보낸 커밋: 전환 실패 알림의 오류가 쿼리 > 커밋의 글이다.
  - 결과 표: [swing-grid-editing.md](swing-grid-editing.md) "결과를 알 수 없는 저장".
  - 쿼리 창에 쓴 `COMMIT`은 전부터 "이 쿼리가 커밋했는지는 알 수 없습니다"라고 해서 바꾸지 않았다(`SQLQueryRecovery`).
- 세션이 없어졌으면 쿼리 관리자의 기록을 그 자리에서 끝낸다(`TransactionRecoveryGuard.discardLostTransaction`, 다시 연결할 때 하던 것과 같음). 열린 것으로 두면 다음 문장의 오류가 그 트랜잭션이
  세션과 함께 롤백되었다고 말한다.
- 끊긴 세션의 질문은 변경이 이미 사라졌다고 단정하지 않는다(아래 "끊긴 세션의 쿼리 창").

작업 803: 화면 밖의 커밋도 같다. 스크립트, 개체 변경의 저장, 데이터 전송이 테이블을 만드는 DDL은 드라이버의 오류만 보였고, 쿼리 관리자는 그 트랜잭션을 롤백으로 적었다. 끊긴 뒤 그 창의 다음 문장은
"서버가 세션과 함께 트랜잭션을 롤백했습니다"라고 했다. 서버에는 커밋되어 있었다.

- 원인: 답이 오지 않았다는 것을 커밋을 부르는 곳마다 따로 판단해야 했고, 판단하지 않는 곳은 실패로 읽었다.
- 커밋 하나를 보내는 곳이 판단하고 `DBCUnansweredCommitException`을 던진다: `JDBCExecutionContext.commit`, 열린 트랜잭션이 있을 때 자동 커밋으로 바꾸기(`setAutoCommit`, 바꾸는 것이 곧 커밋이다),
  `IdleTransactionMonitor.commitOrRollback`이 문장으로 보내는 커밋. 메시지가 쿼리 > 커밋의 글이고 원인이 드라이버의 오류라서, 부르는 곳은 고치지 않아도 아는 것만 말한다.
  판단은 `DBExecUtils.isAnswerLost`(SQLState 08, 드라이버의 분류, `SQLTimeoutException`)이거나 세션이 없어진 것이다.
- 이미 끊긴 세션의 커밋은 보내지 않은 것이라 전과 같은 오류다. 그 트랜잭션은 세션과 함께 롤백되었다.
- `DBExecUtils.tryExecuteRecover`는 이 오류 뒤에 다시 연결하되 작업을 다시 실행하지 않는다. 첫 번째가 저장되었을 수 있다.
- 쿼리 관리자의 기록(`QMMTransactionInfo.isCommitUnanswered`)은 커밋도 롤백도 아니다. 쿼리 관리자 창은 "커밋(응답 없음)", 트랜잭션 로그는 "커밋 응답 없음 {시각}", 로그 파일은 `COMMIT NOT ANSWERED`다.
  쿼리 창에 쓴 `COMMIT`도 같다(전에는 커밋된 것으로 적었다). 이런 커밋 뒤에 다시 연결할 때는 "커밋하지 않은 트랜잭션이 끝났습니다"라고 알리지 않는다(`TransactionRecoveryGuard`).
- 데이터 전송의 넣기(`DatabaseTransferConsumer.stopWhenOutcomeUnknown`)는 시간이 다 된 커밋도 이렇게 보고, 행이 없는 커밋(테이블 비우기만)이 끊겨도 비우기를 롤백했다고 하지 않는다.
- 테이블 디자이너의 저장이 일부를 적용한 뒤 연결이 끊기면 나머지를 "적용하지 못함"이 아니라 "적용하지 못했거나 적용되었는지 알 수 없음"으로 보인다.
- 커밋이 아닌 문장은 `DBExecUtils.isStatementAnswerLost`가 판단한다(2026-12-27 작업 879). MariaDB와 Oracle의 드라이버는 서버가 멈춘 문장(시간 한도, `KILL QUERY`)도 `SQLTimeoutException`으로 알려,
  세션이 살아 있는데 연결이 끊겼다고 했다. 서버의 오류 번호가 있고 그 오류가 "멈춘 문장"(분류 `EXECUTION_CANCELED`이거나 SQLSTATE 70100)일 때만 서버의 답이다. 나머지 `SQLTimeoutException`은 전처럼 알 수 없는 것으로 본다.
  - SQL Server의 시간 초과(HY008)는 번호가 0이고 드라이버가 만든다. 문장이 끝난 뒤 답만 늦어도 나온다(아래 표). 그래서 알 수 없는 것으로 남긴다. 롤백한 저장은 아니다(작업 894, 아래 "드라이버가 만든 취소").
  - 커밋은 `isAnswerLost` 그대로다. 멈춘 커밋도 저장되었을 수 있다.
  - 쓰는 곳: 테이블 디자이너의 저장, 탐색기의 개체 변경, 유지 관리 명령, 쿼리 기록의 자동 커밋 문장, Chromite Agent의 테이블 복사가 만드는 테이블.
- SQL Server 에이전트의 바꾸기(`SQLServerAgentManager.execute`, 2026-12-27 작업 818)는 `COMMIT TRANSACTION`을 문장으로 보내므로 여기서도 같은 판단으로 이 예외를 던진다. 전에는 서버가 작업을 만들었는데
  드라이버의 오류만 보였다.
- 오류 창(`SwingPlatformUI.showError`)은 이 오류면 부르는 쪽의 첫 문장("변경 내용을 적용하지 못했습니다" 등)을 뺀다(작업 818). SQL Server 에이전트, 스케줄러, 보안 창이 "저장되었는지 알 수 없습니다"
  위에 그 문장을 붙였다.

확인(실제 앱, 시험용 중계가 COMMIT을 서버에 넘기고 답을 버린 뒤 끊음. 저장된 값은 다른 연결로 읽음. 세 DB 모두 서버에는 커밋됨):

| 경우 | 전 | 후 |
|---|---|---|
| 끝에 커밋하는 스크립트, 수동 커밋(PostgreSQL·MariaDB·SQL Server) | 드라이버의 오류만. 그 창의 다음 SELECT는 "서버가 … 롤백했습니다"라며 실행되지 않음 | 저장되었는지 알 수 없다는 글. 다음 SELECT는 새 세션에서 실행됨 |
| 개체 변경의 저장, 자동 커밋(PostgreSQL·MariaDB, SQL Server는 후만 확인) | 드라이버의 오류만, 기록은 롤백 | 저장되었는지 알 수 없다는 글, 기록은 커밋(응답 없음) |
| 데이터 전송의 DDL(`DatabaseTransferUtils.executeDDL`), 수동 커밋(세 DB) | 드라이버의 오류만, 기록은 열림 | 위와 같음 |
| 열린 트랜잭션이 있을 때 자동 커밋으로(PostgreSQL·SQL Server, MariaDB는 후만 확인) | 드라이버의 오류만, 다음 문장이 "롤백했습니다" | 저장되었는지 알 수 없다는 글 |
| 쿼리 > 커밋, 결과 표의 저장, 쓴 `COMMIT`(세 DB) | 글은 맞고, 기록은 앞의 둘이 롤백, 쓴 `COMMIT`은 커밋 | 기록은 커밋(응답 없음) |
| 커밋을 보내기 전에 이미 끊긴 세션(세 DB). 서버에는 없음 | 드라이버의 오류, "롤백했습니다" | 같음 |
| 둘째 열을 더하다 끊긴 테이블 디자이너의 저장(MariaDB, 후만 확인) | 코드로는 둘째 문장을 "적용하지 못함"이라고 함 | "적용하지 못했거나 적용되었는지 알 수 없음" |
| 답이 온 커밋과 롤백(세 DB와 SQLite) | 커밋·롤백 | 같음 |
| 개체 변경의 저장이 실패하고 롤백도 실패(주입, 네 DB, 전은 PostgreSQL·MariaDB만 확인) | 첫 오류만. 세션이 말없이 수동 커밋으로 남음 | "세션이 수동 커밋 모드이고, 롤백하지 못한 변경이 열린 트랜잭션에 있습니다"와 첫 오류 |

문장의 시간 초과(작업 879, 시험용 중계로 확인. 드라이버: MariaDB Connector/J 3.5.10, Microsoft 13.4, Oracle 23.2, PostgreSQL 42.7.14. MySQL 8.4는 MariaDB 드라이버로):

| 경우 | MariaDB·MySQL | Oracle | PostgreSQL | SQL Server |
|---|---|---|---|---|
| 시간 한도에 서버가 멈춤 | `SQLTimeoutException` 1969·1317, 세션이 답함 | `SQLTimeoutException` 1013, 세션이 답함 | 57014, 세션이 답함 | `SQLTimeoutException` HY008 번호 0, 세션이 답함 |
| 문장은 끝났고 답이 한도보다 늦음 | 오류 없음 | 오류 없음 | 오류 없음 | 위와 같은 오류. UPDATE와 ALTER TABLE은 적용됨 |
| 한도가 지났고 서버의 답이 오지 않다가 끊김(MySQL은 확인하지 않음) | SQLSTATE 08, 연결 닫힘 | 같음 | 같음 | 같음 |

MySQL Connector/J의 시간 초과와 Oracle의 세션 종료는 확인하지 않았다.

#### 드라이버가 만든 취소 (2026-12-27, 작업 894)

- 문제: SQL Server의 드라이버는 취소도 시간 초과처럼 스스로 오류로 만든다(`SQLServerException` "The query was canceled.", HY008, 번호 0). 문장이 끝난 뒤 답만 늦어도 나온다. 그런데 취소를 알리는
  창은 멈춘 문장을 늘 "적용하지 않음"에 넣었고, 그 문장 하나뿐이면 아무 창도 보이지 않았다. 지워진 데이터베이스와 비워진 테이블이 그랬다.
- 판단: SQLSTATE HY008에 서버의 오류 번호가 없으면 드라이버가 만든 것이다(`DBExecUtils.isStatementAnswerLost`, 커밋은 `isAnswerLost`). HY는 드라이버의 호출 인터페이스가 내는 오류의 분류다. 번호가 없다는 것만으로는
  부족하다: PostgreSQL의 취소(57014)도 번호가 0이지만 서버의 답이다. MariaDB·MySQL(1317)과 Oracle(1013)은 번호가 있고, 답만 늦은 문장에는 오류를 내지 않는다.
- 저장이 자기 트랜잭션을 롤백했으면 답이 없어도 적용되지 않은 것이다. `AbstractCommandContext.isStoppedStatementUnknown`이 저장이 끝난 뒤에 알린다. 그래서 SQL Server의 열 삭제는 취소든 시간 초과든 "적용하지 않음"이고,
  트랜잭션 밖에서 도는 `DROP DATABASE`는 "알 수 없음"이다. 답이 오지 않은 커밋은 늘 알 수 없다.
- 보안 창과 유지 관리 명령은 `CanceledChangesException.isNextUnknown`으로 알린다. 적용한 것이 없어도 던진다.
- 화면: 일부가 적용되었으면 둘째 목록의 제목이 "적용하지 못했거나 적용되었는지 알 수 없음"이다(`script_canceled_partial_lost`). 적용한 것이 없으면 "취소했습니다."와 그 목록만 보인다(`script_canceled_lost`).
  SQL Server에서는 서버가 정말 멈춘 문장에도 이 글이 나온다. 드라이버가 둘을 가르지 않는다.
- 쿼리 창은 "사용자가 쿼리를 취소했습니다." 아래에 "문장이 실행되었을 수 있습니다. 데이터를 확인하십시오."를 쓴다(`SQLUncommittedChanges.mayHaveBeenDone`). 자동 커밋이고, 열린 트랜잭션이 있다고 알려지지 않았고,
  글이 읽기만 한다는 것이 보이지 않을 때다. 배치는 문장마다 본다. 프로시저 호출은 무엇을 하는지 보이지 않으므로 쓴다. 스마트 커밋이 수동 커밋으로 바꿔 실행한 문장에는 쓰지 않는다.
- 스크립트 작업의 상태는 "취소됨" 그대로이고, 같은 조건이면 작업 로그에 "The statement may have been done: check the data"를 쓴다.
  SQL 도구 작업(인덱스 다시 만들기 등)의 로그도 같다(작업 907). Chromite Agent의 결과는 [ai-agent.md](ai-agent.md) "답 없이 끝난 문장".
- MySQL과 Oracle의 작업 스케줄러 창은 서버가 취소를 알리므로 그대로다.

확인(SQL Server, Microsoft 13.4. 시험용 중계가 답을 3~4초 늦추고 0.9초 뒤에 취소. 값은 다른 연결로 읽음):

| 경우 | 데이터베이스 | 전 | 후 |
|---|---|---|---|
| 탐색기에서 데이터베이스 둘을 지우다 둘째에서 취소 | 둘 다 지워짐 | 둘째를 "적용하지 않음" | "적용하지 못했거나 적용되었는지 알 수 없음" |
| 데이터베이스 하나를 지우다 취소 | 지워짐 | 창 없음(코드로 봄, 재지 않음) | "취소했습니다."와 그 문장 |
| 테이블 둘을 비우다 둘째에서 취소 / 하나를 비우다 취소 | 모두 비워짐 | "적용하지 않음" / 창 없음 | "알 수 없음" / "취소했습니다."와 그 문장 |
| 보안 창의 문장 둘 / 하나 | 모두 적용됨 | "적용하지 않음" / 창 없음 | 위와 같음 |
| 디자이너의 저장, 탐색기의 열 삭제 | 롤백됨, 열이 있음 | "적용하지 않음" | 같음 |
| 디자이너의 문장 하나 | 열이 있음 | 창 없음, 변경은 대기 | 같음 |
| 디자이너의 시간 초과(`queryTimeout`) | 열이 있음 | "적용하지 못했거나 알 수 없음" | "적용하지 못함" |
| 쿼리 창, 자동 커밋의 UPDATE 하나 / 셋인 배치 | 적용됨 | "취소했습니다.", 기록의 트랜잭션은 자동 커밋 | 데이터를 확인하라는 줄, 기록은 알 수 없음 |
| 쿼리 창, SELECT / `DECLARE`와 SELECT | - | "취소했습니다." | 같음 |
| 쿼리 창, 수동 커밋 / `BEGIN TRAN` 뒤의 다음 배치 | 열린 트랜잭션에 있음 | "취소했습니다." | 같음 |
| 스크립트 작업(오류에서 멈춤 / 무시) | 적용됨 | "취소됨" | "취소됨", 로그에 한 줄 |

테이블 비우기를 취소한 MariaDB와 PostgreSQL(서버가 멈춤), 저장하다 끊긴 MariaDB의 디자이너는 전과 같다. HY008을 번호 없이 내는 다른 드라이버(jTDS, Cloudflare D1)와 Oracle은 확인하지 않았다.

## 데이터 전송 원본의 트랜잭션 (2026-12-07, 앱 변경 291)

### 문제

데이터 내보내기(데이터베이스 복사·저장된 데이터 전송 작업 포함)의 원본 읽기(`DatabaseTransferProducer.transferData`)가 사용자의 수동 커밋 세션에서 읽을 때
그 세션의 열린 트랜잭션 전체(사용자가 실행하고 커밋하지 않은 UPDATE 등)를 묻지 않고 롤백했다. 내보내기는 "성공"으로 끝나고 알림이 없었다.

- 원인: 롤백할 저장점을 `supportsSavepoints()`가 참일 때만 잡았는데 JDBC에서는 늘 거짓(`JDBCDataSourceInfo`)이라, `rollback(session, null)` =
  `Connection.rollback()`이었다. 두 곳이다. 행 수 세기(`SELECT COUNT(*) FROM (…)`)가 실패한 뒤(어느 DB든), 그리고 끝에서 "새 연결 열기"가 꺼졌어도
  LOB에 트랜잭션이 필요한 DB(`FEATURE_LOB_REQUIRE_TRANSACTIONS`, PostgreSQL·Derby)이면 늘.
- 사용자의 세션에 닿는 경로("새 연결 열기"를 끈 경우. 켜 두면(기본값) 원본은 자기 연결에서 읽는다):

  | 진입 | 원본 세션 |
  |---|---|
  | 결과 표의 데이터 내보내기(`ResultSetGrid`, `ResultSetViewerPanel` → `DataExportWizard.openForQuery`) | 그 쿼리 창의 세션 |
  | `@export` 명령(`SqlExportPragma` → `openForExportCommand`) | 그 쿼리 창의 세션(코드로 확인) |
  | 탐색기 테이블의 데이터 내보내기(`ObjectExplorerPanel` → `openForObject`), 데이터베이스 복사(`DatabaseCopyPages`) | 연결의 기본 세션(주 문맥). 별도 연결 NEVER인 쿼리 창이 함께 쓴다 |
  | 저장된 데이터 전송 작업(쿼리·테이블 원본) | 연결의 기본 세션(`DataSourceContextProvider`, `DBUtils.getDefaultContext`) |

  Chromite Agent 도구는 데이터 전송을 부르지 않는다.

### 바꾼 것 (앱 변경 290과 같은 모양: 명령은 자기 문장만 롤백)

- 읽기가 자기 트랜잭션에서 하는 경우(새 연결, 또는 자동 커밋이던 세션을 이 읽기가 수동으로 바꾼 경우)는 전처럼 끝에서 전체를 롤백한다.
- 사용자의 수동 커밋 세션에서 읽으면(자동 커밋에서 `BEGIN`으로 연 트랜잭션도 저장점 길로 감, 아래 "자동 커밋에서 BEGIN으로 연 트랜잭션과 기능") 읽기 앞에서 트랜잭션에 잃을 것이 있는지 본다(`QMUtils.isNothingToLose`, 아래 "앱이 통째로 롤백해도 되는 트랜잭션"). 없으면
  자기 트랜잭션으로 보고 끝에서 전체를 롤백한다. 있을 수 있으면 저장점을 만들어 보고(`supportsSavepoints()`는 켜지 않는다. 그때는 `SQLQueryColumnValues`가 그 값을 물었다. 앱 변경 294 B부터 그것도 만들어 본다), 행 수 세기
  실패 뒤와 읽기 실패·취소 뒤에는 그 저장점까지만 롤백하고, 끝에서 저장점을 놓는다(Oracle·SQL Server는 놓기가 없음). 그 사이 사용자가 같은 세션에서 문장을 실행했으면 아래 "앱의 저장점과 그 사이의 문장"을 따른다. 성공한 읽기 뒤에는
  롤백하지 않는다. 저장점을 만들 수 없는 드라이버에서는 아무것도 롤백하지 않고 묻지도 않는다. 읽기 실패가 트랜잭션을 중단시키는 드라이버면 사용자의
  트랜잭션이 중단된 채 남는다(확인하지 않음).
- 가져온 행만 내보내는 설정(`FetchedRowsPolicy`, 저장된 작업 설정의 `fetchedRowsOnly`·`selectedRowsOnly`·`selectedColumnsOnly`에서만 켜지고 화면은 켜지
  않는다)도 같은 규칙으로 저장점을 잡는다(검토 반영). 그 설정은 새 연결을 끄지만 `FLAG_USE_FETCHED_ROWS`를 읽는 데이터 컨테이너가 없어 세기와 읽기가
  사용자의 세션에 질의를 보낸다.
- 쿼리 관리자의 트랜잭션 추적(`QMTransactionTracker`): 저장점까지의 롤백 뒤에는 작은 작업으로 DB에 묻지 않고 "다시 물을 것"만 표시한다. 첫 수정 뒤
  PostgreSQL 행 수 실패에서 내보내기는 성공했지만 창의 트랜잭션이 중단되었다(디버그 로그 `savepoint "chromite_txn_probe" does not exist`). 저장점 롤백이
  부른 묻기 작업이 내보내기와 같은 연결에서 동시에 돌았고, 내보내기가 자기 저장점을 놓으며 질의의 안쪽 저장점을 지워 질의의 `RELEASE`가 실패했다. 같은
  모양이 적재의 삽입 저장점(`DatabaseTransferConsumer.keepLoadTransaction`)에도 있었다. 다음 사용자 작업이나 질문(`refreshTransactionState`)이 묻는다.

### 확인 (2026-12-07, 시험 VM, 스크래치 작업 공간, Oracle 1521·PostgreSQL·SQL Server·MariaDB)

수동 커밋 쿼리 창에서 `UPDATE chr_291_t SET v = 'typed' WHERE id = 3`(커밋하지 않음) 뒤 그 창의 결과 표에서 내보내기("새 연결 열기" 끔). 각 경우 뒤 창의 세션에서
트랜잭션 ID(`pg_current_xact_id_if_assigned`, `dbms_transaction.local_transaction_id`, `@@TRANCOUNT`, `innodb_trx`)와 행 3을 읽고, 창에서 명시적으로 롤백했다.
행 수 세기 실패: Oracle 시퀀스 `NEXTVAL`(ORA-02287), PostgreSQL `WITH TIES`(ORDER BY가 빠짐), SQL Server 같은 열 이름 두 번(8156), MariaDB `GROUP BY id, id`(1060).
중간 실패: 900번째 행에서 여러 행을 내는 하위 질의. 취소: 교차 조인 읽기 중 Cancel.

| DB | 성공 | 행 수 실패 | 중간 실패 | 취소 |
|---|---|---|---|---|
| PostgreSQL, 고치기 전 | 잃음("성공") | 잃음("성공") | 잃음(읽기 실패 알림) | 잃음("취소됨") |
| Oracle·SQL Server·MariaDB, 고치기 전 | 남음 | 잃음("성공") | 남음 | 남음 |
| 네 DB, 고친 뒤 | 남음, 같은 트랜잭션 ID | 남음, 같은 ID | 남음, 같은 ID | 남음, 같은 ID |

- 주 문맥(별도 연결 NEVER인 창, 탐색기 테이블 내보내기): 고치기 전 PostgreSQL 잃음, 나머지 남음. 고친 뒤 네 DB 모두 남음.
- 바뀌지 않은 경우(고친 뒤): 새 연결 내보내기(성공·행 수 실패)는 창의 트랜잭션이 그대로이고, 자동 커밋 창의 내보내기는 트랜잭션 없이 끝난다(네 DB).
  저장된 데이터 전송 작업(테이블 원본, 주 문맥을 함께 쓰는 창에 UPDATE)은 새 연결 끔·켬 모두 오류 없이 끝나고 UPDATE가 남았다. SQL Server에서 새 연결
  읽기는 창의 UPDATE가 쥔 행 잠금을 창이 끝날 때까지 기다린다(`LCK_M_S`, 서버의 잠금 읽기라 이번 변경과 관계없음).
- PostgreSQL 디버그 로그에 `chromite_txn_probe` 오류가 없다(첫 수정에서는 행 수 실패 뒤 있었다).
- 회귀 테스트는 실행하지 않았다.

## 실행 계획의 트랜잭션 (2026-12-07, 앱 변경 298)

### 문제

PostgreSQL 수동 커밋 쿼리 창에서 커밋하지 않은 변경이 있을 때 실행 계획(Ctrl+L)만 보면 그 변경이 묻지 않고 사라졌다. 서버의 세션은 `idle`(트랜잭션 없음),
상태 줄은 열린 트랜잭션 없음이었다. 계획을 구한 문장이 SELECT여도, 계획이 실패해도(없는 테이블) 같았다. 창이 주 세션을 함께 쓰면(단일 연결) 연결의 기본 세션이
같은 일을 겪는다.

- 원인: `PostgreExecutionPlan.explain`이 끝에서 늘 `Connection.rollback()`을 불렀다("EXPLAIN은 문장을 실제로 실행하니 INSERT/UPDATE일 수 있다").
  세션은 창의 세션(`SqlEditorPanel.explainEstimatedPlan` → `openWindowContext` → `SqlPlanExplainer`의 UTIL 세션)이라 그 트랜잭션 전체가 롤백됐다.
- 문장을 실행하는 EXPLAIN ANALYZE는 화면 명령으로 보내지 않는다. Ctrl+L은 일반 `EXPLAIN (FORMAT XML)`만 보내고(계획기 설정 `ANALYZE`를 넣는 코드가
  없음), PostgreSQL 연결은 실제 계획 토글이 꺼져 있다(`SQLActualPlanProvider` 없음, 2026-11-08 사용자 결정). Chromite Agent의 실제 계획(`PlanTools`)은
  계획기를 쓰지 않고 자기 경로(`AgentSql`)로 간다. 그래도 계획기는 `ANALYZE` 설정을 받으므로 되돌리기는 남긴다.

### 바꾼 것 (앱 변경 290/291과 같은 모양: 명령은 자기 문장만 롤백)

| 경우 | 끝에서 |
|---|---|
| 자동 커밋, 열린 트랜잭션 없음 | 전처럼 자동 커밋을 끄고 EXPLAIN을 실행한 뒤 그 트랜잭션(계획기의 것)을 통째로 롤백하고 자동 커밋을 되돌린다 |
| 수동 커밋, EXPLAIN 전 잃을 것이 없음(`QMUtils.isNothingToLose`) | 트랜잭션을 통째로 롤백한다(계획기의 것). 세션은 트랜잭션 없이 남는다 |
| 수동 커밋, 사용자의 문장이 든 트랜잭션(커서, `SET`, 스냅숏, 일반 SELECT도). 자동 커밋에서 `BEGIN`으로 연 트랜잭션(작업 751) | EXPLAIN 앞에 저장점을 만들어 보고(`SessionSavepoints.set`, `supportsSavepoints()`는 늘 거짓이라 묻지 않음), 성공·실패 모두 그 저장점까지 롤백하고 놓는다 |
| 저장점을 만들 수 없음 | 아무것도 롤백하지 않는다. 데이터를 바꾸는 문장의 `ANALYZE`는 보내지 않고 거절한다(아래 "저장점이 없는 서버"). 그 밖의 EXPLAIN이 실패하면 중단된 트랜잭션이 그대로 남는다 |

저장점 롤백은 실행 문맥의 트랜잭션 관리자로 해서 쿼리 관리자에 저장점 롤백으로 기록된다(트랜잭션은 열린 채). 통째 롤백은 전처럼 `JDBCSession.rollback()`이다.

### 같은 원인의 다른 곳

계획기와 그 밖의 기능에서 사용자의 문맥(쿼리 창 세션, 연결의 기본 세션)에 롤백·커밋·자동 커밋 전환을 부르는 곳을 모두 찾았다. 묻지도 지키지도 않는 곳:

- `ExasolPlanAnalyser.explain`(문장을 실행하고 롤백한 뒤 `FLUSH STATISTICS`를 커밋)과 `HANAPlanAnalyser.explain`(`EXPLAIN_PLAN_TABLE`을 지우고 롤백):
  이때는 보고만 했고, 2026-12-10(앱 변경 312)에 실행 전 거절로 고쳤다(아래 "Exasol·HANA: 실행 전 거절").
- `SQLServerBackupRestore.execute`의 단일 연결 경로(앱 변경 299에서 따로 고침), `DatabaseTransferUtils.executeDDL`(메타데이터 세션 커밋,
  앱 변경 301에서 따로 고침: 아래 "데이터 전송 대상 DDL의 트랜잭션"),
  `PostgreDatabase.supportsSysTypCategoryColumn`(8.4~9.x에서 확인 질의 실패 뒤 메타데이터 세션 롤백): 보고만 했다(아래 "남은 일").

### 확인 (2026-12-07, 시험 VM PostgreSQL 17, 스크래치 작업 공간, DB `chr_298`)

수동 커밋 창에서 `UPDATE chr_298_t SET v = 'changed' WHERE id = 1`(커밋하지 않음) 뒤 각 동작. 서버는 다른 세션의 `pg_stat_activity`(state, `backend_xid`)로,
앱은 상태 줄과 `QMUtils.getTransactionState`로 보았다. 계획기의 `ANALYZE`는 화면 명령이 없어 시험 도구로 계획기를 창의 세션에서 직접 불렀다.

| 동작 | 고치기 전 | 고친 뒤 |
|---|---|---|
| Ctrl+L, SELECT | 변경 잃음, 세션 `idle`, 앱 상태 트랜잭션 없음 | 변경 남음, 같은 `backend_xid`, 앱 상태 열림(변경) |
| Ctrl+L, 없는 테이블(실패) | 변경 잃음 | 변경 남음, 트랜잭션이 중단되지 않음(다음 SELECT 성공) |
| 계획기 `ANALYZE`, `UPDATE … id = 2` | 두 변경 모두 잃음 | id 1 변경 남음, id 2 변경 되돌림 |
| 주 세션을 함께 쓰는 창(단일 연결), Ctrl+L | (같은 코드) | 변경 남음, 같은 `backend_xid` |
| 앞선 일 없음: Ctrl+L SELECT·UPDATE·실패, 계획기 `ANALYZE` | 트랜잭션 없음 | 트랜잭션 없음, 표 그대로 |
| 자동 커밋 창: Ctrl+L, 실패, 계획기 `ANALYZE UPDATE` | 트랜잭션 없음, id 2 그대로 | 같음 |

- 대조(고치기 전·후 같음): MariaDB·SQL Server·Oracle 1521 수동 커밋 창에서 변경 뒤 Ctrl+L, 변경이 남는다.
- 회귀 테스트는 실행하지 않았다.

### Exasol·HANA: 실행 전 거절 (2026-12-10, 앱 변경 312)

- 문제: `HANAPlanAnalyser.explain`은 `DELETE FROM SYS.EXPLAIN_PLAN_TABLE`, `EXPLAIN PLAN FOR …` 뒤 읽고 롤백하고, `finally`에서 다시 롤백한다.
  `ExasolPlanAnalyser.explain`은 프로파일을 켜고 문장을 실제로 실행하고 롤백한 뒤 `FLUSH STATISTICS`를 커밋하고, `finally`에서 롤백한다. 세션은 PostgreSQL과
  같이 창의 세션(Ctrl+L)이라 수동 커밋이면 사용자의 저장하지 않은
  일이 묻지 않고 롤백(HANA)되거나 롤백·커밋(Exasol)됐다. 두 파일은 upstream `devel`과 같고 upstream에도 고침이 없다.
  Chromite Agent `explainQuery`의 계획기 경로(`PlanTools.genericPlan`)는 사용자의 세션을 쓰지 않는다: 에이전트 자기 세션의 늘 롤백되는 트랜잭션에서
  계획하고, "단일 연결" 연결에서는 묻기 전에 거절한다([ai-agent.md](ai-agent.md) "드라이버 계획기의 예상 계획").
- 사용자 결정(2026-12-10, "실행 전에 막기"): 두 계획기가 보내는 문장은 그대로 두고, 그 앞에서 막는다.

| 경우 | 동작 |
|---|---|
| 자동 커밋 | 전과 같다: 자동 커밋을 끄고 문장을 보내고, 그 트랜잭션(계획기의 것)을 끝낸 뒤 자동 커밋을 되돌린다 |
| 수동 커밋, 잃을 것이 없음(아래 조건) | 전과 같다: 문장을 보내고 끝에서 롤백한다. 그 트랜잭션에는 사용자의 일이 없다 |
| 수동 커밋, 사용자의 일이 있을 수 있음 | 문장을 하나도 보내지 않고, 자동 커밋을 건드리지 않고, 커밋·롤백 없이 `DBCException`으로 거절한다 |

- 조건(두 파일의 `isNothingToLose(JDBCSession)`, 같은 코드): 진행은 `!getAutoCommit()`이고 다음이 참일 때다.
  - DB에 물을 수 있으면(방언이 `JDBCTransactionProbe`): `QMUtils.isNothingToLose(context)`(아래 "앱이 통째로 롤백해도 되는 트랜잭션").
    HANA·Exasol 방언은 지금 이것이 아니다. 둘에 묻는 방법이 생기면 이 엄격한 규칙이 먼저 적용되도록 둔 것이다.
  - 물을 수 없으면(HANA·Exasol): `QMUtils.getTransactionState(context)`가 `isTransactionMode()`(앱의 기록이 있고 수동 커밋)이고 `Status.NONE`.
    상태 줄의 열린 트랜잭션 표시와 닫기·끊기·종료 질문(`ExitTransactionCheck.confirmEndSession` 등, `isOpen()` = NONE이 아님)이 읽는 바로 그 값이다.
    `OPEN`(변경, 잠그는 읽기, 실패한 문장, 명시적 BEGIN)과 `UNKNOWN`(그 밖의 문장, SELECT만 해도)은 거절한다. 기록이 없으면(`getCurrentConnection`이
    없거나 닫힘) `getTransactionState`가 `NONE`이지만 `isTransactionMode()`가 거짓이라 거절한다.
  - 왜 이 기록인가: 마지막 커밋·롤백 뒤 사용자 문장(메타데이터·내부 작업 제외)이 없으면 서버의 트랜잭션은 내부 읽기만 한 것이라 끝내도 잃을 것이 없다.
    앱에서 Commit·Roll Back(Query 메뉴, 상태 줄, 닫기 질문)이 성공하면 기록이 끝나고(`QMTransactionTracker.transactionEnded`가 `since`를 0으로)
    다음 Ctrl+L은 진행한다. 그래서 거절 문구의 "Commit or roll back first"가 사실이다.
- 거절 문구(영어, 예외 문구는 이 코드베이스에서 영어): "Commit or roll back first: the plan would end the open transaction." 할 일을 앞에 두고 짧게 했다
  (계획 탭 줄의 "No plan: "을 붙여 76자, 기본 창 폭에서 끝까지 보인다). 수동 커밋의 HANA·Exasol은 SELECT 하나로도 트랜잭션을 시작하므로(두 DB의 일반
  동작, 서버로 확인하지 않음) "UNKNOWN"에서도 "open transaction"은 맞다.
- 거절은 `getAutoCommit()`을 읽은 바로 뒤, 롤백하는 `finally`를 가진 `try` 앞에서 던진다. 그래서 그 `finally`의 롤백이 돌지 않는다. 자동 커밋 읽기가
  실패할 때도 이제 그 `try` 밖에서 끝나 롤백하지 않는다(전에는 `finally`가 롤백했다).
- 저장점이 아닌 이유: Exasol은 중간에 커밋해야 해서 저장점으로 지킬 수 없고, 두 DB 모두 실행해 볼 서버가 없어 오래 써 온 upstream 문장의 동작을
  바꾸지 않기로 했다. 거절은 문장을 바꾸지 않는다.
- 물을 수 없는 DB에서 `QMUtils.isNothingToLose`만 조건으로 쓰지 않는 이유: 그 값은 서버의 답이 있어야 참이다. 묻는 방법이 없으면
  추적기의 서버 답이 늘 비어 늘 거짓이므로, 수동 커밋에서는 커밋한 뒤에도 늘 거절하고 "Commit or roll back first"가 사실이 아니게 된다. 그래서 물을 수
  없을 때는 위의 앱 기록으로 정한다.
- 기록이 "없음"(서버 확인 아님)인데 세션에 사용자의 일이 있을 수 있는 경우. Ctrl+L(창 문맥 `SqlEditorPanel` → `SqlPlanExplainer.explain`)이 읽는
  기록이다. Agent `explainQuery`(`PlanTools.genericPlan`)는 에이전트 자기 문맥의 기록을 읽는다: 그 문맥의 `ROLLBACK` 호출은 자동 커밋을 끈 동안
  기록도 수동 커밋으로 두므로 두 계획기는 호출 자신의 새 트랜잭션을 보고 진행한다(ai-agent.md "드라이버 계획기의 예상 계획").

| 경우 | 생기나 | 이 조건 | 상태 줄·닫기 질문(같은 기록) |
|---|---|---|---|
| 쿼리 관리자 기록 없음(`getCurrentConnection` 없음·닫힘) | JDBC 문맥은 열 때 늘 기록된다(`JDBCExecutionContext.connect` → `handleContextOpen`). 닫힌 문맥은 연결이 없어 계획도 실패 | 거절(`isTransactionMode()` 거짓) | 표시 없음, 묻지 않음 |
| `tracked == null`·`since == 0` | 추적기는 기록과 같은 `handleContextOpen`에서 만들어지고 레지스트리 생성 때 등록된다(`QMRegistryImpl`). `since`는 커밋·롤백 뒤 0이고 첫 사용자 문장(수동 커밋의 내부 문장 포함)에서 정해진다 | 그 뒤 사용자 문장이 없으면 진행(잃을 것 없음) | 같음 |
| 기록을 끈 세션의 문장 | 데이터 전송 "새 연결 없이" 적재(`DatabaseTransferConsumer` 885-886, 기본 문맥, `enableQmLogging` 끔): 적재 중 넣은 행은 기록에 없다. 끝에는 늘 롤백한다(995-1021). 그 롤백이 실패하고 연결이 살아 있으면 앞선 커밋 뒤의 행이 남는데 기록은 "없음" | **진행(남은 위험)**: 적재가 도는 동안, 또는 끝의 롤백이 실패한 뒤 | 같이 보이지 않음(변경 306·287의 알려진 한계) |
| 단일 연결의 Chromite Agent 문장 | "단일 연결 사용" 연결에서 `AgentSql`은 기본 문맥을 JDBC로 직접 쓰지만, 수동 커밋 호출이 실행한 문장을 기록에 알린다(`QMUtils.handleUnloggedWork`, 아래 "에이전트의 공유 세션 작업과 기록") | 변경·실패는 거절, 읽기만은 "확인할 수 없음"이라 거절 | 열림으로 보임 |
| 다시 연결(Invalidate/Reconnect) 전의 일 | 다시 연결은 연결을 닫으며 롤백하고(`disconnect` 396) 새 서버 세션을 연다. 기록은 알리지 않아 그대로 남는다 | 앞의 일은 서버에 없다. 기록이 남아 있으면 거절(지나친 거절) | 같은 기록이 열림으로 보인다. 다시 연결 전 질문(`confirmReconnect`)이 먼저 묻는다 |
| 다른 창과 함께 쓰는 세션(단일 연결, 주 세션) | 같은 문맥이라 그 창들의 문장도 같은 기록에 있다 | 거절 | 열림으로 보임 |
| 입력한 COMMIT·ROLLBACK | 성공하면 트랜잭션 관리자에 문장이 끝냈다고 알린다(`SQLQueryExecuteJob.handleTransactionStatements` → `transactionEndedByStatement`) → 기록이 끝남. 드라이버가 뒤따르는 커밋·롤백을 거절해도(SQLite) 끝난 것으로 기록한다(앱 변경 313, "드라이버가 뒤따르는 커밋·롤백을 거절할 때") | 진행. 거절한 드라이버를 수동 커밋으로 되돌리지 못하면 기록이 열린 채라 거절(지나친 거절) | 같음 |
| 실패한 문장 | 기록에 "변경"으로 남는다(`QMMStatementExecuteInfo.close` 125-134) | 거절 | 열림 |
| DDL | `isTransactionModifyingQuery`로 변경(92행) | 거절(HANA처럼 DDL을 스스로 커밋하는 DB에서는 지나친 거절) | 열림 |

  기록으로 가릴 수 있는 경우는 모두 거절한다. 남은 위험(기록을 끈 적재)은 두 번들 안에서 알 방법이 없고, 상태 줄과 닫기 질문도 같은 이유로 보지 못한다.
- 보이는 곳: Ctrl+L은 실행 계획 탭의 문장 줄에 빨간 "No plan: …"과 세부 정보의 Error 칸(`SqlPlanExplainer` → `ErrorText.describe`), Chromite Agent는 도구 결과의
  `error`(`AIToolExecutor.describe`, 대화의 도구 카드는 160자까지 보임; 이 문구는 그보다 짧다). 연결 복구는 다시 시도하지 않는다(오류 종류가 연결 끊김·중단된
  트랜잭션이 아님).
- 확인: Exasol·HANA 서버가 없어 두 계획기의 `explain`은 실행해 보지 못했다. 표시 경로는 PostgreSQL로 대신 보았다(시험 VM PostgreSQL, 스크래치 작업 공간,
  만든 개체 없음): 없는 테이블의 Ctrl+L과 `explainQuery`가 실패한 계획기의 오류 문구를 그대로 보이고, 창의 계획 작업에 이 거절 예외를 던지는 대신 계획기를 넣으면
  Ctrl+L 탭에 그 문구가 빨갛게 보인다. Raw 보기와 세부 정보의 Error 칸도 같은 문구를 끝까지 보인다(앱 변경 350,
  [swing-sql-editor-plus.md](swing-sql-editor-plus.md) "계획을 만들지 못한 문장").
- 조건 확인(2026-12-10, 빌드한 앱 사본, 스크래치 작업 공간, 제품에 든 SQLite 드라이버로 연 스크래치 파일, 표 `chr_312_t`은 끝에 지우고 `sqlite_master`로 0개 확인).
  SQLite 방언도 `JDBCTransactionProbe`가 없어 HANA·Exasol과 같은 가지를 탄다. 시험 도구가 앱 안에서 두 계획기 클래스의 `isNothingToLose(JDBCSession)`을
  그대로 불렀다(계획기 문장은 보내지 않음). 수동 커밋 연결의 창 문맥:

| 상태 | 기록 | 조건 | 상태 줄 |
|---|---|---|---|
| (a) 새 창(기본 문맥도 같음) | NONE, 문장 0 | 진행 | Manual commit |
| CREATE TABLE 뒤 / Query > Commit 뒤 | OPEN / NONE | 거절 / 진행 | Open transaction (changes) / 표시 없음 |
| (b) INSERT 뒤 | OPEN, 문장 1 | 거절 | Open transaction 00:00:02 (changes) |
| (d) Query > Commit 뒤 | NONE, 문장 0 | 진행 | 표시 없음 |
| (c) SELECT만 | UNKNOWN, 문장 1 | 거절 | Transaction unverified (1 statement) |
| Query > Roll Back 뒤 | NONE | 진행 | 표시 없음 |
| UPDATE 뒤 | OPEN | 거절 | Open transaction (changes) |
| (e) 입력한 ROLLBACK 뒤(앱 변경 313 전에 잰 값, 아래) | OPEN, 문장 2 | 거절 | Open transaction (changes) |
| 실패한 문장 뒤 | OPEN | 거절 | Open transaction (changes) |
| (f) 자동 커밋 연결, 새 창·INSERT 뒤 | 수동 커밋 아님 | 진행(조건을 보지 않음, 전처럼 자동 커밋을 끄고 계획) | Auto-commit |

  (e)는 SQLite 드라이버 때문이다: ROLLBACK 문장은 서버의 트랜잭션을 끝냈지만, 이어서 앱이 알리려고 부른 `Connection.rollback()`을 xerial 드라이버가
  "cannot rollback - no transaction is active"로 거절해 기록이 열린 채 남았다. 그 뒤 Query > Roll Back도 같은 오류로 실패해("The transaction of … could not
  be ended.") 다시 연결할 때까지 열림으로 보이고 거절된다(지나친 거절이지 잃는 쪽이 아님). 코드로 보면 드라이버의 `rollback()`이 성공하는 DB에서는
  `handleTransactionStatements` → `transactionEnded`로 기록이 끝나 진행한다. HANA·Exasol 드라이버가 어느 쪽인지는 확인하지 못했다.
  앱 변경 313부터는 드라이버가 거절해도 기록을 끝내고 드라이버의 수동 커밋을 되살린다. 313의 SQLite 확인에서 입력한 `ROLLBACK` 뒤 기록은 NONE이고 상태 줄
  표시가 없었다("드라이버가 뒤따르는 커밋·롤백을 거절할 때"). (e)의 조건은 313 뒤에 다시 재지 않았다. 같은 기록을 읽으므로 위 조건대로면 진행이다.
- 회귀 테스트는 실행하지 않았다.

### Oracle 계획 테이블 만들기 (2026-12-27, 작업 805, `chromite/task-805-oracle-plan-table`)

- 문제: 계획 테이블(`PLAN_TABLE`, 또는 연결 설정에 적은 이름)이 없으면 `OracleDataSource.getPlanTableName`이 만들지 묻고, 예를 고르면 계획을 구하던 세션에서 `CREATE TABLE`을 보냈다.
  Oracle은 DDL 앞에서 그 세션의 트랜잭션을 커밋한다. 수동 커밋 창에서 커밋하지 않은 변경이 묻지 않고 커밋됐고, `CREATE`가 실패해도 그랬다. 상태 줄은 그 뒤에도 열린 트랜잭션으로 보여 롤백을 눌러도
  변경이 남았다.
- 고친 것: `createPlanTable`이 `openIsolatedContext`로 연결을 새로 열어 그 연결에서 만들고 닫는다. 한 연결만 쓰는 설정(단일 연결)에서도 새 연결이 열린다. 새 연결을 열 수 없으면 만들지 않고 오류를 보인다.
  커밋·롤백·취소를 묻지 않는 이유: 사용자의 트랜잭션을 건드리지 않으므로 물을 것이 없다.
- 이름에 스키마가 없으면 계획을 구하는 세션의 현재 스키마를 붙인다. `EXPLAIN PLAN … INTO`가 그 스키마에서 이름을 찾는다.

확인(Oracle 23ai, 수동 커밋, `UPDATE` 뒤 Ctrl+L, 설정에 없는 테이블 이름을 넣음, 변경은 다른 세션에서 봄):

| 질문의 답 | 고치기 전 | 고친 뒤 |
|---|---|---|
| 예 | 변경이 커밋됨, 롤백해도 남음 | 커밋되지 않음, 롤백하면 되돌아감 |
| 예, 없는 스키마의 이름이라 만들기 실패 | 변경이 커밋됨 | 커밋되지 않음 |
| 아니오 | 그대로 | 같음 |

다른 방언의 계획기는 DDL을 사용자의 세션에서 보내지 않는다. DB2의 `DB2Utils.createExplainTables`는 설명 테이블을 메타데이터 세션에서 `SYSINSTALLOBJECTS`로 만든다. 단일 연결에서는 그 세션이 창과 같은
세션인데, 이 프로시저가 커밋하는지는 확인하지 못했다(서버가 없음).

## SQL Server 백업·복원의 트랜잭션 (2026-12-07, 앱 변경 299)

### 문제

연결 설정이 "단일 연결"이면 SQL Server 백업·복원(`SQLServerBackupRestore.execute`)은 기본 문맥, 곧 쿼리 창이 함께 쓰는 주 세션에서 실행한다.
BACKUP/RESTORE는 트랜잭션 안에서 실행할 수 없으므로 수동 커밋이면 `Connection.setAutoCommit(true)`를 부르는데, JDBC는 이때 열린 트랜잭션을 커밋한다.
그래서 창의 커밋하지 않은 변경이 묻지 않고 커밋됐다. 백업이 실패해도(경로 오류) 커밋은 이미 끝났고, 앱의 상태 줄은 여전히 "열린 트랜잭션"이었다.

### 바꾼 것

- 백업·복원 대화상자(`SqlServerBackupDialog`, `SqlServerRestoreDialog`)는 단일 연결이면 실행 전에(`DatabaseTaskDialog.confirmRun`) 개체 변경과 같은 질문
  (`ExitTransactionCheck.confirmObjectChange`: 커밋 / 롤백 / 취소)을 묻는다. 취소하면 아무것도 실행하지 않는다. 사용자가 고른 커밋·롤백만 한다.
- 모델(`SQLServerBackupRestore.execute`, `restore`도 거침)은 기본 문맥에 잃을 것이 있는 트랜잭션(`QMUtils.isNothingToLose`가 거짓)이 있으면 자동 커밋을 켜지 않고
  `DBException`으로 거절한다. 묻지 않는 호출 경로(AI 도구 `AdminTools`)도 커밋하지 않는다.
- 열린 트랜잭션이 없으면, 그리고 단일 연결이 아니면(격리 문맥) 전과 같다. 수동 커밋 모드는 실행 뒤 되돌린다(전과 같음).

### 확인 (2026-12-07, 시험 VM, 스크래치 작업 공간, SQL Server)

수동 커밋 연결의 쿼리 창에서 `UPDATE chr_299_t SET v = 'changed' WHERE id = 1`(커밋하지 않음) 뒤 백업 대화상자 OK. 백업 경로는 서버에 없는 폴더라
백업 파일은 만들어지지 않는다. 서버 쪽은 다른 세션에서 `open_transaction_count`와 `LOCK_TIMEOUT 0` 읽기로 봤다.

| 경우 | 고치기 전 | 고친 뒤 |
|---|---|---|
| 단일 연결, 변경 열림, 백업 OK | 묻지 않음, 백업 실패, 변경이 커밋됨(다른 세션에서 `changed` 읽힘) | 질문이 뜸 |
| 위에서 취소 | — | 아무것도 실행하지 않음, 트랜잭션 그대로(잠금 시간 초과), 수동 커밋 |
| 위에서 롤백 | — | 롤백 뒤 백업 실행(경로 오류로 실패), 행 1 `one`, 수동 커밋 |
| 대화상자 없이 모델 호출(`execute`, `restore`) | — | 거절, 트랜잭션 그대로 |
| 단일 연결, 열린 트랜잭션 없음 | 묻지 않음 | 묻지 않음, 전과 같은 실패 메시지, 수동 커밋 |
| 단일 연결 끔(대조) | 묻지 않음, 변경 남음 | 같음 |

- 확인하지 못한 것: 복원 대화상자의 질문(백업 파일을 만들 수 없어 화면에서 복원을 시작하지 못함, 같은 `confirmRun`이고 모델 `restore`의 거절은 확인),
  질문에서 커밋을 고른 경우(다른 명령과 같은 공용 경로).
- 회귀 테스트는 실행하지 않았다.

## 데이터 전송 대상 DDL의 트랜잭션 (2026-12-07, 앱 변경 301)

### 문제

테이블 복사·가져오기·데이터 전송 작업이 대상에 새 테이블을 만들 때, DDL은 넣기보다 먼저 메타데이터 세션에서 돈다
(`DTTaskHandlerTransfer.initializePipes`가 모든 파이프의 `startTransfer`를 작업 실행 전에 부름 → `DatabaseTransferConsumer.createTargetDatabaseObjects`
→ `DBUtils.openMetaSession`). 끝에서 `DatabaseTransferUtils.executeDDL`(`DatabaseTransferUtils.java:728`)이 그 세션을 커밋한다.
단일 연결(또는 내장 드라이버)에서는 메타데이터 문맥이 곧 기본 문맥(`getDefaultContext(obj, true) == getDefaultContext(obj, false)`)이라,
쿼리 창이 함께 쓰는 세션에 사용자가 열어 둔 트랜잭션이 묻지 않고 커밋됐다. "별도 연결 사용"을 끈 넣기의 질문(`endOpenTransaction`)은
`fetchStart` → `initExporter`에서 묻는데, 이때는 DDL 커밋이 이미 트랜잭션을 끝내 질문도 나오지 않았다.

같은 원인의 다른 경로: 동적 메타데이터 대상(NoSQL)의 `createTargetDynamicTable`(`AbstractCommandContext.saveChanges`의 커밋)도 같은 세션에서 돈다.
`executeDDL`과 `createTargetDynamicTable`은 이 소비자에서만 부른다(`generateTargetTableDDL`의 `TargetCommandContext`는 DDL 글만 만든다).

### 바꾼 것

`createTargetDatabaseObjects`가 DDL 전에, 메타데이터 문맥이 기본 문맥이고 열린 트랜잭션이 있으면(넣기 질문과 같은 기준
`QMUtils.isTransactionActive` 또는 `QMTransactionState.isOpen`):

- "대상에 별도 연결 사용"이 켜져 있으면(내장 드라이버·미리 보기 제외, 넣기가 새 연결을 쓰는 조건과 같음) DDL을 그 DDL만의 새 연결
  ("Data transfer target metadata")에서 실행하고 닫는다. 묻지 않는다. 기존 질문은 "새 연결을 열지 않는다"고 말하므로 이 경우 맞지 않는다.
- 꺼져 있으면 넣기의 기존 질문(커밋 / 롤백 / 취소, 기본 취소)을 DDL 전에 묻는다. 취소면 테이블을 만들지 않는다. 답한 뒤에는 트랜잭션이 없어 넣기 때 다시 묻지 않는다.
  아직 없는 테이블의 이름은 대상 컨테이너 이름 + 매핑 이름으로 보인다(`getTargetName`, 전에는 "?"로 보였다).

새 대화상자·문구는 없다. 한 번들(`com.seizia.chromite.data.transfer`)만 바꿨다.

### 확인 (2026-12-07, 시험 VM, 스크래치 작업 공간, PostgreSQL·SQL Server·MariaDB·Oracle 1521)

단일 연결, 수동 커밋 창에서 `UPDATE … SET v = 'changed' WHERE id = 1`(커밋하지 않음) 뒤 Copy Tables로 대상 스키마에 새 테이블. 다른 세션에서 행과 테이블을 읽었다.

| 경우 | 고치기 전 | 고친 뒤 |
|---|---|---|
| 새 연결 켬(네 DB) | 묻지 않고 커밋, 마법사는 성공 | 묻지 않음, DDL은 새 연결에서, 행 복사, UPDATE 남음(PostgreSQL 같은 xid) |
| 새 연결 끔(PostgreSQL·SQL Server; 고친 뒤 MariaDB·Oracle도) | 묻지 않고 커밋(넣기 질문도 안 나옴) | DDL 전에 기존 질문 |
| …취소 | — | 테이블 없음, UPDATE 남음 |
| …롤백(PostgreSQL·SQL Server) | — | 롤백 뒤 테이블 만들고 넣음, 질문 한 번 |
| 열린 트랜잭션 없음, 새 연결 끔 | 성공 | 묻지 않고 성공 |
| 기존 테이블, 새 연결 끔 | 넣기 때 질문, 취소면 남음 | 같은 질문(`startTransfer` 때) |
| 기존 테이블, 새 연결 켬 | 남음 | 남음 |
| 단일 연결 끔 | 남음, 묻지 않음 | 같음 |
| 저장한 작업, 새 연결 끔, 예약 실행처럼 물을 수 없음 | — | "A scheduled run can't ask…"로 실패, 커밋 없음, 테이블 없음 |
| 저장한 작업, 직접 실행, 취소 | — | "Data load into … not started…"로 실패, UPDATE 남음 |

- 다시 확인(같은 날, 앱 변경 297·298·299와 #483~#485를 합친 빌드, PostgreSQL·SQL Server): 내부 읽기가 트랜잭션 상태를 남기는 변경(#484)
  뒤에도 질문은 DDL 전에 한 번뿐이다. 롤백을 고르면 주 문맥의 `QMUtils.getTransactionState`가 곧 `NONE`(`isTransactionActive` 거짓)이 되고
  DDL·모델 새로 고침·넣기 동안 그대로라 넣기 때 다시 묻지 않는다. 열린 트랜잭션이 없으면 마법사의 메타데이터 읽기 전후 모두 `NONE`이라 묻지 않는다.
  취소는 테이블을 만들지 않고 UPDATE가 남으며, 새 연결 켬은 묻지 않고 UPDATE가 남는다(PostgreSQL 같은 `backend_xid`). 느려지거나 멈춘 것은 없었다.

### 확인하지 못한 것

- 내장 드라이버, 동적 메타데이터(NoSQL) 대상(같은 문맥 고르기, 코드로만), 질문의 "커밋" 답, CSV 가져오기로 새 테이블(같은 소비자, 코드로만).
- 단일 연결에서 DDL의 카탈로그 전환은 그대로 기본 세션에서 돌고 되돌린다(전부터 있던 것, 범위 밖).
- 예약 작업의 실행 전 확인(`TaskScheduler.checkBeforeRun`)은 스크립트 작업만 열린 트랜잭션을 본다(범위 밖).
- 회귀 테스트는 실행하지 않았다.

## 자동 커밋에서 BEGIN으로 연 트랜잭션과 기능 (2026-12-26, 작업 751)

자동 커밋 세션에서도 사용자는 `BEGIN`, `BEGIN TRANSACTION`, `START TRANSACTION`으로 트랜잭션을 연다. 자기 작업 때문에 자동 커밋을 잠시 끄는 기능이 이 세션에서 돌면 드라이버는 열린 트랜잭션을
이어받는다. 그 뒤 기능의 커밋·롤백·자동 커밋 되돌리기(JDBC에서는 커밋)가 사용자의 트랜잭션을 끝낸다.

### 규칙

- **끄기 전에 묻는다**: `QMUtils.isAutoCommitTransactionOpen(문맥)`. 자동 커밋이고 트랜잭션이 열려 있으면 참이다. 창의 열린 트랜잭션 표시와 같은 답이고, DB에 물을 수 있으면 먼저 묻는다
  (`refreshTransactionState`). 물을 수 없는 SQLite는 입력한 `BEGIN`과 그 뒤 `COMMIT`·`ROLLBACK`의 기록으로 답한다. 왕복이 있으므로 EDT에서 부르지 않는다.
- **열려 있으면 그 안에서 한다**: 자동 커밋을 끄지 않고, 저장점을 잡고, 자기 문장만 되돌린다. 수동 커밋의 열린 트랜잭션에서 하는 것과 같다.
- **저장점은 `SessionSavepoints`로**: 수동 커밋이면 드라이버의 저장점, 자동 커밋이면 방언의 문장(`SQLDialect.getSavepointQuery` 등. 기본은 `SAVEPOINT`, T-SQL은 `SAVE TRANSACTION`이고 놓기가 없음)이다.
  자동 커밋에서 드라이버의 저장점은 PostgreSQL과 SQL Server가 거절하고 SQLite 드라이버는 말없이 방식을 바꾼다.
- **끝내기는 사용자가 고른 때만**, `IdleTransactionMonitor.commitOrRollback`으로 한다. 자동 커밋에서 `DBCTransactionManager`의 커밋·롤백은 드라이버가 거절하거나, 아무 일도 하지 않고 성공으로 돌아온다(SQL Server의 커밋,
  PostgreSQL의 롤백).

### 고친 곳

| 기능 | 고치기 전 | 고친 뒤 |
| --- | --- | --- |
| 결과 표 저장 | 사용자의 트랜잭션을 커밋하거나 롤백. SQLite는 거절 | 그 트랜잭션 안에서 저장([swing-grid-editing.md](swing-grid-editing.md) "자동 커밋에서 BEGIN으로 연 트랜잭션 안의 저장") |
| PostgreSQL 실행 계획(`PostgreExecutionPlan`) | 계획만 보아도(실패해도) 트랜잭션 전체를 롤백 | 저장점까지만 롤백 |
| 새 연결 없는 내보내기의 원본 읽기(`DatabaseTransferProducer`), PostgreSQL | 내보내기가 성공해도 트랜잭션 전체를 롤백 | 그 안에서 읽고, 세기나 읽기가 실패하면 저장점까지만 롤백 |
| 새 연결 없는 넣기 앞의 커밋 / 롤백 / 취소 질문(`DatabaseTransferConsumer`) | 답을 실행하지 못해 넣기가 시작되지 않거나, 트랜잭션이 열린 채 넣기가 이어짐 | 답대로 끝내고 넣기 시작 |

PostgreSQL에서 실행 계획과 실패한 내보내기는 창의 다음 문장까지 "current transaction is aborted"로 실패하게 했다. 자동 커밋이 바뀐 것을 안 쿼리 관리자가 다른 스레드에서 확인 질의를 보내, 그 질의의 저장점과
기능의 롤백이 같은 연결에서 섞였기 때문이다. 자동 커밋을 바꾸지 않으므로 이제 섞이지 않는다.

내보내기의 한계: pgjdbc는 자동 커밋에서 커서로 나눠 읽지 않고 큰 개체 API도 쓰지 못한다. `BEGIN`으로 연 트랜잭션 안에서 새 연결 없이 내보내면 결과를 한꺼번에 읽는다. 기본값(새 연결)은 그대로다.

### 바꾸지 않은 곳

자동 커밋을 바꾸거나 끝내는 나머지 곳은 자기 세션에서 돌거나, 먼저 묻거나, 수동 커밋일 때만 한다.

- 자기 세션: 스크립트 작업, 데이터 찾기, 유지 관리, 보안, `pg_cron`, 디버거, Chromite Agent의 자기 세션, 새 연결로 넣기·내보내기.
- 먼저 묻는 곳(`ExitTransactionCheck.confirmObjectChange`, `CommitModeSwitch`): 개체 저장, 테이블 디자이너, 탐색기 명령, 커밋 방식 전환, 복원.
- 자동 커밋이면 아무것도 하지 않는 곳: 실행 뒤 스마트 커밋이 아닌 `SQLQueryExecuteJob`, 데이터 전송 대상 DDL, 영향받는 행 미리 보기(거절).
- Exasol·HANA 실행 계획은 자동 커밋을 끄지만, 두 DB에는 트랜잭션을 여는 문장이 없다.

### 확인 (실제 앱, 고치기 전 → 뒤. 자동 커밋, 스마트 커밋 끔, `BEGIN`; `UPDATE` 행 1 뒤 기능, 끝에 `COMMIT`)

| 기능 | DB | 고치기 전 | 고친 뒤 |
| --- | --- | --- | --- |
| 실행 계획(성공, 없는 열) | PostgreSQL | 행 1의 변경 잃음. 다음 `SELECT`가 25P02로 실패 | `COMMIT`이 행 1을 저장 |
| 계획기의 `ANALYZE`로 `UPDATE` 행 3 | PostgreSQL | 같음 | 행 3은 되돌리고 행 1은 저장 |
| 새 연결 없는 내보내기(성공, 읽기 실패, 세기 실패) | PostgreSQL | 행 1의 변경 잃음 | `COMMIT`이 행 1을 저장 |
| 넣기 앞 질문의 커밋, 롤백 | SQLite, SQL Server, PostgreSQL, MariaDB | 드라이버가 거절하거나(넣기 시작 안 됨) 트랜잭션이 남음(MariaDB는 보지 않음) | 답대로 끝남 |
| 열린 트랜잭션 없음: `ANALYZE`, 내보내기 | PostgreSQL | 자기 트랜잭션만 롤백 | 같음 |

## 앱이 보낸 문장의 실패 (2026-12-26, 작업 759)

PostgreSQL은 문장 하나가 실패하면 열린 트랜잭션 전체를 못 쓰게 만든다. 그 뒤의 `COMMIT`은 롤백으로 끝난다. 사용자가 쓴 문장이 실패했을 때는 그대로 둔다. 앱이 스스로 사용자의 세션에 보낸 문장(필터, 행 수 세기,
값 목록 등)이 실패했을 때는 사용자의 트랜잭션이 남아야 한다.

### 규칙

- 앱이 사용자의 세션에 보내는 문장은 `SessionStatementGuard`로 감싼다. 앞에 저장점(`SessionSavepoints`)을 두고, 실패하면 그 저장점까지만 되돌린다. 커밋이나 전체 롤백은 하지 않는다.
- 저장점은 필요한 때만 둔다. 방언이 `SQLDialect.isTransactionAbortedByError`로 답하는 데이터베이스(PostgreSQL 서버)에서, 수동 커밋이거나 자동 커밋에서 `BEGIN`으로 연 트랜잭션이 있을 때다. 다른
  데이터베이스는 실패한 문장만 취소되므로 묻지도, 저장점을 두지도 않는다. 트랜잭션이 열려 있는지는 드라이버의 프로토콜 상태로 왕복 없이 안다. PostgreSQL 방언을 쓰는 다른 서버(Redshift, CockroachDB 등)는 트랜잭션 상태 묻기와 같은 까닭으로 뺐다: 저장점이 없는 서버에서는 실패한
  `SAVEPOINT`가 트랜잭션을 중단시킨다.
- 저장점을 두지 못하면 지키지 않고 그대로 보낸다.
- "단일 연결" 연결의 Agent가 사용자의 세션에서 실행하는 문장도 같은 저장점으로 지킨다. 지킬 수 없는 문장은 실행 전에 묻는다([ai-agent.md](ai-agent.md) "공유 세션에서 실패한 문장").
- 사용자의 중지는 지키는 문장에만 닿는다. 저장점을 두거나 놓는 문장이 취소되면 그 실패가 트랜잭션을 중단시키므로, 그 문장에는 작업의 모니터를 넘기지 않는다. 저장점을 두는 동안 온 중지는 지키는 문장을
  보내지 않는 것으로 받는다. 상태 묻기(`probeTransaction`)로 열린 트랜잭션을 확인하면 그 질의가 중지에 맞아 트랜잭션이 중단되었다(필터를 건 직후 73 ms에 중지).
  상태 묻기가 중지에 맞는 것 자체는 작업 746에서 막았다("다른 세션이 결과를 읽는 동안").
- 세션이 하나인 연결에서 사용자의 트랜잭션과 관계없는 읽기(데이터 찾기, 매개변수 값 목록)는 저장점 대신 거절한다. 수동 커밋에서 하던 것과 같다. 데이터 찾기는 테이블마다 읽어, 읽은 테이블의 잠금을
  사용자의 트랜잭션이 끝날 때까지 남긴다. 저장점은 그것을 막지 못한다.

### 고친 곳

| 기능 | 고치기 전에 중단된 트랜잭션 | 고친 뒤 |
| --- | --- | --- |
| 결과 다시 읽기(필터, 서버 정렬, 다음 행, 외래 키 이동, 참조 패널: `ResultSetViewerPanel.readData`) | `BEGIN`, 수동 커밋 | 저장점 |
| 행 수 세기(`DBUtils.readRowCount`) | `BEGIN`, 수동 커밋 | 저장점 |
| 저장한 행 다시 읽기(`ResultSetEditPersister.refreshRows`). 저장되었다고 보인 변경이 커밋에서 롤백되었다 | `BEGIN`, 수동 커밋 | 저장점 |
| 내보내기의 열 고르기(`DTUtils.getAttributes`가 쿼리를 한 행만 실행) | `BEGIN`, 수동 커밋 | 저장점 |
| 없는 커서의 이름을 가진 `refcursor` 값(놓아 줄 때의 `CLOSE`) | `BEGIN`, 수동 커밋 | 앱이 커서를 읽지도 닫지도 않음([swing-value-editors.md](swing-value-editors.md) "PostgreSQL 커서") |
| 열 필터의 값 목록(`SQLQueryColumnValues`) | `BEGIN` | 저장점. 수동 커밋은 전부터 자기 저장점이 있음 |
| 이름 없는 레코드 열의 속성 이름(`PostgreStructValueHandler`). 레코드를 돌려주는 함수나 같은 이름의 열이 둘인 쿼리 | `BEGIN` | 저장점. 수동 커밋은 전부터 자기 저장점이 있음 |
| 세션이 하나인 연결의 매개변수 값 목록(`QueryParameterLookup`), 데이터 찾기(`DataSearch`) | `BEGIN` | 읽지 않고 까닭을 보임 |

### 비용

- 자동 커밋에서 열린 트랜잭션이 없으면 왕복이 늘지 않는다. PostgreSQL 드라이버가 트랜잭션 상태를 알고 있다.
- 수동 커밋과 `BEGIN`으로 연 트랜잭션에서는 저장점과 놓기로 왕복 2번이다.
- 레코드 열의 이름은 읽기 하나에서 열마다 한 번만 묻고 값마다 묻지 않는다(실패도 기억한다). 레코드 열 3개, 2000행(칸 6000개) 읽기에서 저장점은 3번이고, 왕복 약 50 ms 연결의 시간은 열린 트랜잭션이
  없을 때 약 0.2초(고치기 전과 같음), `BEGIN` 안에서 약 0.6초다.

### 확인 (실제 앱, PostgreSQL, 고치기 전 → 뒤. `UPDATE` 행 1 뒤 실패하는 기능, 끝에 `COMMIT`)

| 기능 | 고치기 전 | 고친 뒤 |
| --- | --- | --- |
| 위 표의 저장점을 둔 기능과 없는 커서의 이름, 자동 커밋의 `BEGIN`과 수동 커밋 | 다음 `SELECT`가 25P02로 실패하고 `COMMIT`이 롤백으로 끝나 행 1의 변경 잃음 | 기능의 오류만 보이고(이름을 못 읽은 레코드와 커서는 글자 그대로) `COMMIT`이 행 1을 저장 |
| 위 표의 거절하는 기능, `BEGIN` | 같음 | 보내지 않고 까닭을 보임. `COMMIT`이 행 1을 저장 |

- `BEGIN`으로 연 트랜잭션 안의 레코드 보기 저장, 창을 닫을 때와 앱을 끝낼 때의 저장: 그 트랜잭션 안에 저장되고 커밋 / 롤백 / 취소 질문이 나온다. 닫을 때의 저장이 실패하면 창이 남고 앞의 변경도 남는다.
- 느린 필터·행 수 세기·값 목록을 시작한 뒤 0–1.4초에 중지(각 40번, `BEGIN`과 수동 커밋): 트랜잭션이 중단되지 않고 `COMMIT`이 행 1을 저장.
  시작 뒤 약 0.2초 안의 중지는 읽기를 멈추지 못하기도 한다: 결과를 버릴 뿐 문장은 끝까지 실행된다(열린 트랜잭션이 없어도 같다)
- SQL Server 백업(세션이 하나인 연결): 열린 트랜잭션이 있으면 먼저 커밋 / 롤백 / 취소를 묻는다. 서버까지 가면 "Cannot perform a backup or restore operation within a transaction."으로 거절하고 트랜잭션은 남는다.

### 남은 것

- 별도 메타데이터 연결을 끈 연결은 메타데이터 읽기(외래 키 값 고르기, 탐색기의 행 수 등)를 사용자의 세션에서 한다. 저장점을 두지 않는다.

## 앱이 통째로 롤백해도 되는 트랜잭션 (2026-12-27, 작업 769)

앱은 사용자의 수동 커밋 세션에서 자기 읽기나 저장을 한 뒤, 그 앞의 트랜잭션에 잃을 것이 없었으면 트랜잭션을 통째로 롤백한다. "잃을 것이 없다"를 조회만 했거나 쥔 것이 없는 트랜잭션으로
정해서, 사용자가 연 커서와 설정까지 없어졌다. PostgreSQL에서 커서를 연 창이 실행 계획을 보면 다음 `FETCH`가 실패했다(34000).

### 규칙

`QMUtils.isNothingToLose` 한 곳이 정한다(값은 `QMTransactionState.isNothingToLose`). 참이면 그 트랜잭션은 앱의 것이고 앱이 끝까지 책임진다(통째 롤백). 거짓이면 저장점을 잡는다.

| 서버의 답 | 참인 때 |
|---|---|
| 트랜잭션 없음 | 늘 |
| 쥔 것 없음, 답이 빠짐없음(SQL Server) | 늘. 저장점 자체가 SQL Server에서 로그를 남겨 변경이 있는 트랜잭션으로 보이므로 필요 없는 저장점을 잡지 않는다 |
| 쥔 것 없음, 답에 빠진 것이 있을 수 있음(PostgreSQL, `DBCServerTransaction.mayHoldMore`) | 사용자의 문장과 앱의 `SET`이 없을 때 |
| 읽기 잠금·스냅숏만(PostgreSQL, MySQL, MariaDB) | 위와 같음. 앱의 내부 읽기만 든 트랜잭션이다 |
| 열린 커서(`Hold.CURSOR`), 그 밖에 쥔 것, 답 없음(실패, 다른 세션이 읽는 중) | 거짓 |

- 사용자의 문장이 하나라도 있으면 일반 SELECT여도 거짓이다. SELECT가 부른 함수가 설정을 바꾸거나 알림을 보냈는지 서버도 문장도 알려 주지 않는다. 그 트랜잭션의 읽기 잠금과 REPEATABLE READ
  스냅숏도 사용자의 것이다.
- 이미 아는 상태로 정할 수 있으면 묻지 않는다. 물을 때도 전과 같은 질의 한 번이고 트랜잭션을 열지 않는다.
- `isReadOnly`(사용자가 고른 끝내기와 자동으로 끝내기)는 이보다 넓다. 열린 커서와, 롤백하면 되돌아가는 `SET`이 있으면 이것도 거짓이다([idle-transactions.md](idle-transactions.md)
  "조회만 한 트랜잭션 끝내기").

### ROLLBACK이 끝내는 것 (서버에서 확인: PostgreSQL 17, SQL Server 2022, Oracle Free 23ai, MariaDB 11, MySQL 8.4)

| DB | 상태 질의가 보는 것 | 보이지 않는 것 | 롤백에도 남는 것 |
|---|---|---|---|
| PostgreSQL | 변경, `FOR UPDATE`, `ACCESS SHARE`보다 강한 `LOCK TABLE`, 권고 트랜잭션 잠금, `ON COMMIT DROP` 임시 표, 격리 수준의 스냅숏, 이 트랜잭션이 연 커서(`DECLARE`, 함수가 돌려준 `refcursor`, `WITH HOLD`) | 모든 `SET`(`SET LOCAL`만이 아님)과 `set_config`, `SET CONSTRAINTS`, `LISTEN`, `NOTIFY`, `pg_export_snapshot()` | `PREPARE`, 이미 커밋한 `WITH HOLD` 커서와 `LISTEN`, 세션 권고 잠금 |
| SQL Server | 변경, 잠금(`sp_getapplock` 포함), SNAPSHOT, `CURSOR_CLOSE_ON_COMMIT ON`일 때 열린 T-SQL 커서 | 찾지 못함 | 기본 설정의 커서, `USE`, `SET`, `CONTEXT_INFO` |
| Oracle | `SET TRANSACTION`, `SET CONSTRAINTS`, `FOR UPDATE`, `LOCK TABLE`, 임시 표의 행, `DBMS_LOCK`(커밋 때 풀기)이 모두 트랜잭션 ID를 만든다 | 찾지 못함 | 일반 SELECT는 트랜잭션이 없다 |
| MariaDB, MySQL | 변경, 행 잠금, `LOCK TABLES`, 읽기 뷰(스냅숏) | 찾지 못함 | `GET_LOCK`, 사용자 변수, 임시 표, `HANDLER` |

PostgreSQL의 커서는 상태 질의에 `pg_cursors` 조건을 더해 같은 왕복에서 읽는다. 질의 자신의 이름 없는 포털과 드라이버가 나눠 읽는 결과의 포털(`C_1`)은 뺀다. SQL Server는
`sys.dm_exec_cursors(@@SPID)`를 그 설정이 켜져 있을 때만 읽는다.

### 부르는 곳

| 부르는 곳 | 참일 때 | 거짓일 때 |
|---|---|---|
| 열 필터의 값 목록(`SQLQueryColumnValues`) | 끝에서 통째 롤백(전에는 실패했을 때만) | 저장점, 실패하면 그 저장점까지 |
| 새 연결 없는 내보내기(`DatabaseTransferProducer`) | 끝에서 통째 롤백(전에는 PostgreSQL처럼 읽기에 트랜잭션이 필요한 DB만) | 저장점, 실패하면 그 저장점까지 |
| PostgreSQL 실행 계획(`PostgreExecutionPlan`) | 끝에서 통째 롤백 | 저장점까지 |
| MariaDB·MySQL(TiDB 포함)과 Oracle의 실행 계획(`OwnStatementTransaction`) | 끝에서 통째 롤백 | 그대로 둠. 실패한 문장이 트랜잭션을 중단시키지 않는 DB라 저장점이 필요 없다 |
| 단일 연결의 Activity Monitor와 SQL Server Agent 창(`AdminConnection`, `OwnStatementTransaction`) | 끝에서 통째 롤백 | PostgreSQL은 끝에서 저장점까지, 그 밖은 그대로 둠([swing-admin-tools.md](swing-admin-tools.md) "단일 연결의 읽기") |
| 결과 표 저장(`DBDResultSetDataUpdater`) | 실패하면 통째 롤백 | 실패하면 저장점까지 |
| 함께 지우기의 자식 행 읽기(`DeleteCascadePlanner`) | 끝에서 통째 롤백(저장은 자기 트랜잭션을 새로 연다) | 실패하면 저장점까지 |
| SQL Server 백업·복원의 단일 연결(`SQLServerBackupRestore`) | 자동 커밋을 켬 | 거절 |
| SQL Server 영향받는 행 미리 보기(`SQLAffectedRowsPreview`) | 읽고 통째 롤백 | 읽지 않음(열린 트랜잭션) |
| Exasol·HANA 실행 계획 | 서버에 물을 수 없어 앱의 기록만 본다(커밋이나 롤백 뒤 사용자의 문장이 없을 때 참). 위 "Exasol·HANA: 실행 전 거절" | |

값 목록, 내보내기, 실행 계획, 함께 지우기의 읽기는 자기가 연 트랜잭션을 성공한 뒤에도 끝낸다. 두면 손대지 않은 창에 조회 트랜잭션이 보이고, 그 표의 잠금이 다른 세션의 `ALTER TABLE`을 막는다. 읽는 동안 사용자가 같은 세션에서 문장을 실행했으면
(내보내는 동안의 그 쿼리 창, 연결을 함께 쓰는 창) 그 트랜잭션은 사용자의 것이 되어 롤백하지 않는다. 보는 것과 롤백은 한 동작이다(아래 "묻고 롤백하기를 한 동작으로").

PostgreSQL에서 자동 커밋 창의 쿼리를 새 연결 없이 내보내면 앱이 읽는 동안 자동 커밋을 끈다. 그 사이 사용자가 실행한 문장은 읽기 트랜잭션에 들어간다. 이때도 롤백하지 않고, 자동 커밋으로 되돌릴 때 드라이버가
커밋한다. 자동 커밋 창에서 기대하는 결과다. 읽기나 행 수 세기가 실패해 트랜잭션이 중단됐으면 사용자의 문장도 이미 되돌아간 것이라, 내보내기의 오류가 그렇다고 알린다(커밋 방식과 상관없다).

### 확인 (실제 앱, 수동 커밋 쿼리 창, 고치기 전 → 뒤)

| DB | 창에서 먼저 한 일 | 그 뒤 앱의 동작 | 고치기 전 | 고친 뒤 |
|---|---|---|---|---|
| PostgreSQL | 함수가 돌려준 `refcursor` | 내보내기, 실패한 값 목록, 실패한 저장, 실패한 함께 지우기, 실행 계획 | 다음 `FETCH`가 34000 | `FETCH`가 이어짐 |
| PostgreSQL | 표를 읽지 않는 `DECLARE` 커서 | 실행 계획 | 34000 | 이어짐 |
| PostgreSQL | `SET work_mem` | 내보내기, 실패한 값 목록, 실패한 저장, 실행 계획 | 기본값으로 되돌아감 | 남음 |
| PostgreSQL | `SET LOCAL`, `set_config`, `SET TRANSACTION … REPEATABLE READ` | 실행 계획 | 되돌아감 | 남음 |
| PostgreSQL | `refcursor`, 또는 `SET` 뒤 SELECT | 자동으로 끝내기(연결 유형 설정) | 34000, 되돌아감 | 끝내지 않음 |
| PostgreSQL | 일반 SELECT | 자동으로 끝내기 | 끝냄 | 같음 |
| SQL Server | `CURSOR_CLOSE_ON_COMMIT ON`과 커서 | 실패한 값 목록, 실패한 저장 | 다음 `FETCH`가 16917 | 이어짐 |
| SQL Server | 기본 설정의 커서, 일반 SELECT | 실패한 값 목록, 실패한 저장 | 커서 남음, 트랜잭션 표시 없음 | 같음 |
| MariaDB | SELECT(REPEATABLE READ), 다른 세션이 행을 넣음 | 실패한 저장 | 스냅숏을 잃음(3행 → 4행) | 3행 |
| Oracle | `SET TRANSACTION READ ONLY`, 다른 세션이 행을 넣음 | 값 목록, 내보내기 | 3행 그대로 | 같음 |
| PostgreSQL, MariaDB | 없음(손대지 않은 창) | 값 목록 | 조회 트랜잭션이 남음 | 없음 |
| MariaDB | 없음 | 내보내기 | 조회 트랜잭션이 남음 | 없음 |
| PostgreSQL | 없음 | 실패한 값 목록, 내보내기, 실행 계획 | 없음 | 같음 |
| SQL Server, Oracle | 없음 | 값 목록, 내보내기 | 없음 | 같음 |
| MariaDB | 없음 | 실행 계획(성공, 실패) | 열린 트랜잭션이 남고 다른 세션의 `ALTER TABLE`이 1205 | 없음, 통과 |
| Oracle | 없음, 또는 SELECT만 | 실행 계획(성공, 실패) | 열린 트랜잭션이 남음 | 없음 |
| MariaDB, Oracle | `UPDATE` | 실행 계획(성공, 실패) | 남음 | 같음 |
| PostgreSQL, MariaDB | 없음 | 함께 지우기의 저장 창에서 취소 | 조회 트랜잭션이 남고 다른 세션의 잠금(MariaDB는 `ALTER TABLE`)이 시간 초과 | 없음, 통과 |
| SQL Server, Oracle | 없음 | 함께 지우기의 저장 창에서 취소 | 없음 | 같음 |
| 네 DB | `UPDATE` | 함께 지우기의 저장 창에서 취소 | 남음 | 같음 |

내보내는 동안 그 창에서 `UPDATE`를 실행하면 내보내기가 끝난 뒤에도 변경이 남는다. 수동 커밋에서는 열린 트랜잭션으로 남고(PostgreSQL, MariaDB, SQL Server, Oracle), 자동 커밋에서는 저장된다. DB와 커밋 방식마다
15번씩 행을 읽는 동안 실행했다. 고치기 전 PostgreSQL의 자동 커밋 창은 6번 모두 잃었다. 이 시험은 커밋 방식을 바꾸는 순간과 내보내기가 끝나는 순간을 지나지 않았고, PostgreSQL의 자동 커밋은 창마다 한 번씩만 내보냈다.
그 순간에는 여전히 잃거나 트랜잭션이 남아 아래 "묻고 롤백하기를 한 동작으로"에서 고쳤다. 읽기가 실패하면(PostgreSQL) 내보내기의 오류가, 행 수 세기가 실패하면 그 문장의 오류(25P02)도 되돌아갔다고 알린다.
SQL Server에서 내보내는 동안 `COMMIT` 뒤 `UPDATE`를 실행했을 때와, PostgreSQL에서 값 목록을 읽는 동안 `UPDATE`를 실행했을 때도 남는다.

### 남은 것

- PostgreSQL에서 사용자의 SELECT 뒤 결과 표 저장이 실패하면 그 트랜잭션이 열린 채 남는다. 되돌린 저장이 받은 트랜잭션 ID가 남아 "조회 트랜잭션"이 아니라 "열린 트랜잭션"으로 보인다.
- SQL Server에서 `CURSOR_CLOSE_ON_COMMIT ON`으로 연 커서가 있을 때 앱의 읽기나 저장이 저장점을 잡으면, 바뀐 것이 없어도 상태가 "변경 있음"으로 보일 수 있다. 저장점이 로그를 남기기 때문이다.
- 함수가 SELECT 안에서 부른 `set_config`·`pg_notify`는 알 방법이 없어, 연결 유형에서 자동으로 끝내기를 켜면 그 문장 뒤에 되돌아간다. 설정은 `SET`으로 바꾸거나 `BEGIN`으로 시작한다.
- `SET LOCAL`이나 `LISTEN`만 든 PostgreSQL 트랜잭션은 전처럼 열린 트랜잭션으로 보이지 않는다(실제로 쥔 것만 보이는 규칙).
- OceanBase, DB2, Altibase, CUBRID의 실행 계획은 트랜잭션을 다루지 않는다. 손대지 않은 창에 트랜잭션을 남기는지는 확인하지 못했다(서버가 없음).
- MariaDB·MySQL의 `SET TRANSACTION`(다음 트랜잭션에만 적용)은 앱의 읽기가 먼저 쓴다.

## 묻고 롤백하기를 한 동작으로 (2026-12-27, 작업 782, `chromite/task-782-rollback-own-atomic`)

앱은 자기가 연 트랜잭션을 롤백하기 전에 사용자가 그 사이 같은 세션에서 문장을 실행했는지 본다. 그 앞뒤의 틈에서 사용자의 문장이 말없이 사라지거나 세션이 멈췄다.

### 원인

- **묻기와 롤백 사이.** 둘이 한 동작이 아니어서, 그 사이에 시작한 문장은 롤백에 들어갔다. 앱의 읽기를 기다리던 문장은 읽기가 끝나는 바로 그때 시작한다.
- **커밋 방식을 바꾸는 동안**(PostgreSQL, 자동 커밋의 내보내기). 드라이버의 방식은 바로 바뀌지만, 앱은 격리 수준을 읽으러 서버에 다녀온 뒤에 쿼리 관리자에 알리고 그때 기록이 새로 시작한다. 그 사이에 보낸
  문장의 기록이 지워져, 내보내기는 사용자가 일하지 않았다고 보고 롤백했다(약 60ms. 1ms마다 기록을 재어 확인).
- **자동 커밋으로 되돌리는 호출과 겹침**(PostgreSQL). 드라이버는 문장 앞에 `BEGIN`을 보낼지를 자기 잠금을 얻기 전에 정한다. 그때 온 문장이나 상태 질의가 자동 커밋 창에 트랜잭션을 연 채 남겼다. 그 안에
  사용자의 변경이 커밋되지 않은 채 들어 있기도 했다.
- **MariaDB의 저장점.** MariaDB Connector/J(3.5.10)의 `setSavepoint()`는 커밋·롤백과 달리 드라이버의 잠금 없이 보낸다. 같은 연결의 다른 문장과 겹치면 두 스레드가 한 소켓을 읽다가 둘 다 멈춘다. 드라이버만으로도
  재현되고, 26.3.2의 결과 표 저장에서도 재현된다.

### 규칙

- `DBCTransactionManager.getOtherWork(session)`는 다른 세션이 이 트랜잭션에 보낸 마지막 문장의 번호다(메타데이터 읽기는 세지 않음, 서버에 묻지 않음). 앱은 "잃을 것이 있는가"를 묻기 **전에** 읽는다. 묻는 동안
  시작한 문장도 "그 사이"의 것이어야 하기 때문이다. 이 기록은 커밋, 전체 롤백, 커밋 방식 바꾸기의 드라이버 호출 안에서 비운다. 새 문장은 그 뒤에 시작하므로 지워지지 않는다.
- `rollbackOwn(session, otherWork)`가 비교와 롤백을 한 번에 한다. 번호가 커졌거나, 다른 세션의 문장이 실행 중이거나 기다리면 롤백하지 않고 거짓을 돌려준다. 아니면 롤백이 끝날 때까지 새 문장이 기다린다.
  거짓이면 그 트랜잭션은 사용자의 것이고 앱은 롤백하지 않는다.
- 롤백하지 않는 것으로는 사용자의 문장을 지킬 수 없는 일은 `holdConnection`으로 끝날 때까지 다른 세션의 문장을 기다리게 한다. 되돌리지 않으면 앱의 변경이 남거나(PostgreSQL의 `EXPLAIN ANALYZE`, 결과 표 저장),
  실패가 트랜잭션 전체를 이미 중단시키기 때문이다(PostgreSQL의 저장과 자식 행 읽기).
- 트랜잭션 제어 호출(커밋, 롤백, 저장점, 커밋 방식 바꾸기)은 연결에서 혼자 돈다. 다른 스레드의 문장과 상태 질의가 끝난 뒤 시작하고, 새 문장은 그 뒤에 시작한다.

| 부르는 곳 | 방법 |
|---|---|
| 새 연결 없는 내보내기(두 커밋 방식), SQL Server 영향받는 행 미리 보기 | `getOtherWork` + `rollbackOwn` |
| MariaDB·MySQL과 Oracle의 실행 계획(수동 커밋) | `getOtherWork` + `rollbackOwn` |
| PostgreSQL 실행 계획, 결과 표 저장, 함께 지우기의 자식 행 읽기(모두 두 커밋 방식), 열 필터의 값 목록(수동 커밋) | `holdConnection` |

사용자의 트랜잭션 안에서 앱의 저장점까지만 롤백하는 일은 아래 "앱의 저장점과 그 사이의 문장"에 있다.

### 기다림

- 저장이나 실행 계획이 도는 동안 같은 연결의 문장은 실행 중인 다른 문장 뒤에서처럼 기다린다("다른 세션이 결과를 읽는 동안"). 문장 사이의 짧은 틈에도 끼어들지 않는 것만 다르다. 상태 줄은 이때도 "실행 중"과 지난
  시간을 보이고, 기다린다는 말은 따로 없다.
- 기다리는 문장을 중지하면 실행되지 않고 끝난다. 쿼리 창은 그 뒤 세션의 기본 스키마를 다시 읽는데 이 읽기도 연결을 기다리므로, 앞의 일이 끝날 때까지 "취소 중"으로 보인다. 앞의 것이 다른 문장일 때도 같다.
- 저장이 서버의 잠금에 막혀도 중지할 수 있다. 저장은 자기 스레드가 붙든 연결을 기다리는 것이 아니므로 중지를 드라이버에 보낸다(`isServingOtherSession`). 저장이 끝나면 기다리던 문장이 이어진다.
- 잠금(`connectionLock`)은 서버를 기다리는 동안 쥐지 않는다. 안에서는 표시만 하고, 기다리는 쪽이 그 표시를 본다. 저장, 실행 계획, 자식 행 읽기와 이 롤백은 작업(Job) 스레드에서 돈다.

### 확인 (실제 앱, 시험 서버)

기능을 시작한 뒤 같은 연결의 다른 세션에서 `UPDATE`를 4~6ms씩 늦춰 가며 40번 보냈다. 표는 남은 변경의 수다(고치기 전 → 뒤, 40번 중). 편집기가 아니라 모델의 세션으로 보냈으므로, 고치기 전의 비율이 실제 사용의
비율은 아니다.

| 기능 | PostgreSQL 자동 | PostgreSQL 수동 | MariaDB 자동 | MariaDB 수동 | SQL Server 자동 | SQL Server 수동 | Oracle 자동 | Oracle 수동 |
|---|---|---|---|---|---|---|---|---|
| 내보내기 | 16 → 40 | 40 → 40 | 40 → 40 | 40 → 40 | 40 → 40 | 40 → 40 | 40 → 40 | – → 40 |
| 행 수를 먼저 세는 내보내기 | 24 → 40 | 40 → 40 | | | | | | |
| 실패한 저장 | 1 → 40 | 28 → 40 | 32 → 40 | 첫 번째에서 멈춤 → 40 | 16 → 40 | 36 → 40 | 1 → 40 | – → 40 |
| 값 목록 | | 31 → 40 | | – → 40 | | 40 → 40 | | – → 40 |
| 실행 계획 | 13 → 40 | 27 → 40 | | | | | | |
| 데이터를 바꾸는 문장의 `EXPLAIN ANALYZE` | 11 → 40 | 35 → 40 | | | | | | |
| 실패한 자식 행 읽기 | | 0 → 40 | | | | | | |
| 영향받는 행 미리 보기 | | | | | | 9 → 40 | | |

"–"는 고치기 전을 재지 않은 것, 빈 칸은 재지 않은 것이다. 고친 뒤에는 자동 커밋 창에 트랜잭션이 남은 일도, `EXPLAIN ANALYZE`의 변경이 남은 일도 없었다. 한 창에서 15번 이어서 내보내도(내보내는 동안 `UPDATE`) 모두 남는다.
MariaDB 수동 커밋의 실패한 저장은 3 × 40번 더 돌려 멈추지 않았다.

다른 세션의 잠금에 막힌 저장은 네 DB의 두 커밋 방식에서 모두 중지되고(Oracle은 2.7초, 나머지는 0.1~0.3초), 기다리던 문장이 이어졌다. 중지한 대기 문장은 실행되지 않았다.

### 남은 것

- 앱의 롤백을 기다리던 문장은 그 롤백보다 먼저 쿼리 관리자에 기록되어 트랜잭션 로그에 나오지 않을 수 있다. 서버의 답이 변경을 보이므로 상태 표시와 닫을 때의 물음은 맞다.
- Exasol과 HANA의 실행 계획은 자기 트랜잭션을 이 방법 없이 롤백한다(확인할 서버가 없음).

## 앱의 저장점과 그 사이의 문장 (2026-12-27, 작업 799, `chromite/task-799-own-savepoint-statement`)

앱은 사용자의 트랜잭션 안에서 읽을 때 저장점을 잡고, 실패하거나 취소되면 그 저장점까지만 롤백한다. 그 사이 같은 세션에서 사용자가 실행한 문장도 저장점 뒤의 것이라 말없이 함께 되돌아갔다. 반대로 사용자가
그 사이 커밋했으면 앱의 저장점은 이미 없고, 없는 저장점을 놓는 문장이 PostgreSQL에서 사용자의 새 트랜잭션을 중단시켰다. 이때는 내보내기가 성공해도 문장을 잃었다.

### 규칙

- **짧은 일은 연결을 쥔다**(`holdConnection`). 저장점을 잡기 전부터 놓은 뒤까지 다른 세션의 문장이 기다린다. 어차피 앱의 문장 하나가 끝나기를 기다리던 문장이라 더 오래 기다리지 않고, 되돌릴 것도 알릴 것도 없다.
- **내보내기는 쥐지 않는다.** 오래 걸릴 수 있어 사용자가 그동안 일할 수 있어야 한다. 대신 `DBCTransactionManager.setOwnSavepoint`의 저장점이 그 사이 다른 세션이 문장을 실행했는지 기억한다. 저장점을 잡고, 롤백하고,
  놓는 순간에만 연결을 쥐므로 묻기와 롤백은 한 동작이다. 기다리던 문장은 그 뒤에 실행되고 되돌아가지 않는다.

| 그 사이 다른 세션의 문장 | 읽기가 실패했을 때 | 저장점 놓기 |
|---|---|---|
| 없음 | 저장점까지 롤백 | 놓는다 |
| 있음, 트랜잭션이 중단되지 않음 | 롤백하지 않는다 | 놓는다. 사용자의 문장이 저장점을 이미 없앴을 수 있어, 새 저장점 안에서 놓고 실패하면 거기까지 되돌린다 |
| 있음, 오류가 트랜잭션을 중단시킴(PostgreSQL) | 저장점까지 롤백하고, 그 문장도 되돌아갔다고 내보내기의 오류가 알린다. 취소했을 때도 알린다 | 놓는다 |
| `SAVEPOINT`가 든 문장 | 위와 같다 | 놓지 않는다. 앱의 것을 놓으면 그 뒤에 잡은 사용자의 저장점도 없어진다(PostgreSQL, MariaDB). 트랜잭션이 끝날 때 없어진다 |
| 커밋이나 롤백, 그 뒤 문장 없음 | 수동 커밋이면 내보내기가 새로 연 트랜잭션을 통째로 롤백 | 놓지 않는다(이미 없음) |
| 커밋이나 롤백, 그 뒤 문장 있음 | 롤백하지 않는다. PostgreSQL에서 중단됐으면 되돌아갔다고 알리고, 트랜잭션은 사용자가 끝낸다 | 놓지 않는다 |

- 트랜잭션이 중단됐는지는 PostgreSQL 드라이버가 안다. PostgreSQL 방언을 쓰는 다른 서버에서는 드라이버의 답을 믿지 않으므로 새 저장점을 잡아 보고, 실패하면 중단된 것으로 본다.
- Oracle과 SQL Server는 저장점을 놓을 수 없다. 전처럼 트랜잭션이 끝날 때까지 남고, 아무것도 막지 않는다.
- Chromite Agent가 보낸 문장은 여기서 글을 알 수 없어 `SAVEPOINT`가 든 것으로 본다.

### 부르는 곳

| 부르는 곳 | 방법 |
|---|---|
| 새 연결 없는 내보내기(`DatabaseTransferProducer`): 행 수 세기와 읽기 | `setOwnSavepoint` |
| 열 필터의 값 목록(`SQLQueryColumnValues`, 수동 커밋) | 쥔다. 자기 트랜잭션일 때도 |
| 영향받는 행 미리 보기와 되돌리기 스크립트(`SQLAffectedRowsPreview`) | 저장점을 둘 때 쥔다 |
| `SessionStatementGuard`(PostgreSQL): 행 수 세기, 결과 표의 다시 읽기, 저장 뒤 다시 읽기, 내보내기의 열 고르기, 자동 커밋의 값 목록, 단일 연결의 Activity Monitor | 저장점을 둘 때 쥔다 |
| 이름 없는 레코드 열의 속성 이름(`PostgreStructValueHandler`), 매개변수의 형식 맞추기(`PostgreParameterTypes`) | 쥔다 |
| 넣기(`DatabaseTransferConsumer`)의 삽입 저장점 | 새 연결 없이 넣을 때 삽입 한 번마다 쥔다. 오류를 묻는 창을 띄우기 전에 놓는다 |
| 결과 표 저장, 실행 계획, 함께 지우기 | 이미 쥔다(위 "묻고 롤백하기를 한 동작으로") |

Chromite Agent의 읽기 도구는 연결을 함께 쓰는 세션에서 돌지 않아 해당하지 않는다.

### 쥔 연결을 기다리는 스레드의 잠금

메타데이터 읽기는 개체 캐시의 잠금을 쥔 채 연결을 기다릴 수 있다. 연결을 쥔 쪽이 같은 캐시를 읽으면 둘 다 영원히 멈췄다(네 DB에서 시험 스레드로 재현. 실제 화면에서 겪은 것은 아니다). 쥔 연결을 기다리는 동안에도 다른 세션의
읽기를 기다릴 때처럼 0.5초마다 이것을 확인한다.

- 메타데이터 읽기는 지나가게 한다. 쥔 쪽은 자기 문장 사이에 멈춰 있고, 그 롤백은 메타데이터 읽기에서 잃을 것이 없다.
- 다른 문장은 실행하지 않고 오류로 끝낸다.
- 화면 스레드는 쥔 연결을 5초까지만 기다린다.

### 확인 (실제 앱, 시험 서버)

사용자의 트랜잭션에서 행 2를 바꾼 뒤 기능을 시작하고, 같은 연결의 다른 세션에서 행 1의 `UPDATE`를 조금씩 늦춰 가며 20번 보냈다. 자동 커밋은 `BEGIN`으로 연 트랜잭션이다. 편집기가 아니라 모델의 세션으로 보냈으므로, 고치기
전의 비율이 실제 사용의 비율은 아니다.

표는 말없이 잃은 횟수다(고치기 전 → 뒤, 20번 중). 빈 칸은 재지 않은 것이다.

| 기능 | PostgreSQL 자동 | PostgreSQL 수동 | MariaDB 자동 | MariaDB 수동 | SQL Server 자동 | SQL Server 수동 | Oracle 수동 |
|---|---|---|---|---|---|---|---|
| 성공한 내보내기 | 0 → 0 | 0 → 0 | 0 → 0 | 0 → 0 | 0 → 0 | 0 → 0 | 0 → 0 |
| 대상이 실패한 내보내기 | 14 → 0 | 19 → 0 | 6 → 0 | 3 → 0 | 17 → 0 | 15 → 0 | 19 → 0 |
| 취소한 내보내기 | 12 → 0 | 17 → 0 | 12 → 0 | 17 → 0 | 9 → 0 | 9 → 0 | 13 → 0 |
| 원본 읽기가 실패한 내보내기 | 12 → 0 (19번 알림) | 19 → 0 (19번 알림) | 1 → 0 | 4 → 0 | 7 → 0 | 4 → 0 | 9 → 0 |
| 행 수 세기가 실패한 내보내기 | 10 → 0 (19번 알림) | 16 → 0 (19번 알림) | | | | | |
| 실패한 행 수 세기 | 17 → 0 | 18 → 0 | | | | | |
| 실패한 영향받는 행 미리 보기 | | 15 → 0 | | | | | 17 → 0 |
| 실패한 값 목록 | 0 → 0 | 1 → 0 | 0 → 0 | 7 → 0 | 0 → 0 | 17 → 0 | 8 → 0 |
| 매개변수의 형식 맞추기 | 5 → 0 | 8 → 0 | | | | | |
| 새 연결 없는 넣기(모든 행이 중복 키로 실패, 건너뛰기) | 3 → 0 | | | | | | |

- 고친 뒤 알림이 아닌 결과는 모두 `UPDATE`가 남은 것이다. 행 2의 변경은 한 번도 잃지 않았고, 앱의 저장점이 트랜잭션에 남지 않았다(PostgreSQL, MariaDB에서 확인. SQL Server와 Oracle은 확인할 방법이 없음).
- 서버에서 도는 읽기를 취소해 트랜잭션이 중단된 경우(PostgreSQL 자동·수동): 앞에 실행한 `UPDATE`는 되돌아가고 알린다. 40번 중 말없이 잃은 것은 없다.
- 고치기 전에는 매개변수의 형식 맞추기와 넣기에서 앱의 실패한 문장과 롤백 사이에 온 사용자의 문장이 25P02로 거절되기도 했다. 형식 맞추기는 40번 중 5번 사용자의 트랜잭션 전체를 중단된 채로 두었다.
- 내보내는 동안 사용자가 커밋한 경우(PostgreSQL 두 커밋 방식): 고치기 전에는 커밋 뒤에 연 트랜잭션이 중단되어 그 안의 `UPDATE`를 잃었다. 자동 커밋에서는 내보내기가 성공했을 때도 그랬다. 커밋하면 서버가 커서를
  닫아 다음 읽기가 실패한다. 고친 뒤에는 그 실패 뒤에 온 `UPDATE`는 남고, 그 앞에 끝난 `UPDATE`는 실패가 트랜잭션을 중단시켜 되돌아가며 내보내기의 오류가 그렇다고 알린다. 다른 세 DB에서는 앞뒤 모두 남는다.
- 내보내는 동안 `SAVEPOINT u`와 `UPDATE`를 실행하고, 끝난 뒤 `ROLLBACK TO SAVEPOINT u`: 고치기 전 PostgreSQL은 "저장점이 없음"(3B001)으로 실패했다. 고친 뒤에는 네 DB에서 된다. 앱의 저장점은 이때만
  트랜잭션이 끝날 때까지 남는다.
- 쥔 연결과 캐시의 잠금: 네 DB에서 멈추던 것이 끝난다.

### 남은 것

- PostgreSQL에서 내보내는 동안 커밋하면 다음 읽기의 실패가 사용자의 새 트랜잭션을 중단시킨다. 알리지만 막지는 못한다. 사용자가 그 트랜잭션을 롤백해야 한다.
- 롤백하지 않은 트랜잭션에는, 내보낸 문장이 데이터를 바꾸는 것이면 실패하기 전까지 바꾼 것이 남는다. 사용자가 롤백할 수 있다.
- SQL Server에서 `XACT_ABORT ON`이거나 변환 오류(245)처럼 서버가 트랜잭션 전체를 끝내는 오류로 읽기가 실패하면 사용자의 일을 모두 잃는다. 앱의 롤백이 아니라 서버가 하는 일이고, 내보내기의 오류는 그렇다고 말하지 않는다.
- 새 연결 없는 넣기는 연결의 기본 세션에서 자기 트랜잭션을 커밋하거나 통째로 롤백한다. 그 사이 사용자가 그 세션에서 실행한 문장은 넣기의 트랜잭션에 들어 함께 끝난다.
- PostgreSQL에서 결과 표를 다시 읽는 동안은 행을 모두 받을 때까지 같은 연결의 다른 문장이 기다린다.

## 저장점이 없는 서버 (2026-12-27, 작업 764)

PostgreSQL 방언을 쓰는 Redshift, Materialize, RisingWave에는 `SAVEPOINT`가 없다. 드라이버는 그것을 모르고 문장을 보낸다. 그 실패가 열린 트랜잭션을 중단시키므로, 사용자의 트랜잭션을 지키려던 저장점이 오히려
그것을 잃게 했다.

### 규칙

- **방언이 답한다**: `SQLDialect.getSavepointQuery`가 null이면 서버에 저장점이 없다. `PostgreDialect`가 위의 세 서버 형식에서 null로 답한다.
- **보내기 전에 거절한다**: `SessionSavepoints.set`은 수동 커밋과 자동 커밋 모두에서 아무것도 보내지 않고 실패한다. 드라이버나 문장으로 저장점을 직접 만드는 곳은 먼저 `SessionSavepoints.isSupported`를 묻는다.
- 저장점이 없을 때 하는 일은 저장점을 만들 수 없는 드라이버와 같다: 기능의 문장은 저장점 없이 보내고, 실패해도 트랜잭션 전체를 롤백하지 않는다. 그 실패는 서버가 트랜잭션을 중단시킨다. 결과 표 저장은 롤백 / 유지를
  묻는다([swing-grid-editing.md](swing-grid-editing.md) "저장점을 만들 수 없는 드라이버").
- **데이터를 바꾸는 문장의 EXPLAIN ANALYZE는 거절한다**: 사용자의 트랜잭션에서 저장점을 잡지 못하면, 까닭이 무엇이든 보내지 않는다. 바꾼 것이 남아 사용자의 변경과 함께 커밋되기 때문이다. 무엇이 바꾸는 문장인지는
  `SQLReadOnlyCheck`가 정한다. SELECT가 부르는 함수가 하는 일은 알 수 없다.

### 저장점을 직접 만드는 곳

| 기능 | 저장점이 없는 서버에서 |
| --- | --- |
| 열 필터의 값 목록(`SQLQueryColumnValues`), 내보내기의 원본 읽기, 함께 지울 자식 행 읽기, 결과 표 저장, 실행 계획 | `SessionSavepoints.set`이 거절. 저장점 없이 실행 |
| 넣기(`DatabaseTransferConsumer`) | 저장점 없이 넣는다 |
| 이름 없는 레코드 열의 속성 이름(`PostgreStructValueHandler`) | 열린 트랜잭션에서는 묻지 않고 순서대로 붙인 이름을 쓴다 |
| 매개변수의 형식 맞추기(`PostgreParameterTypes`) | 열린 트랜잭션에서는 묻지 않고 드라이버의 형식으로 보낸다 |
| Chromite Agent의 `profileColumns`와 진단 도구(`DiagnosticSqlTool`) | 저장점 없이 읽는다. 처음 실패한 뒤의 값은 오류로 나온다 |

`SessionStatementGuard`, 트랜잭션 상태 묻기, 영향받는 행 미리 보기는 PostgreSQL 서버에서만 저장점을 쓰므로 바꾸지 않았다.

### 다른 서버 형식

Greenplum 계열(Cloudberry 포함), EDB, YugabyteDB, GaussDB, Kingbase, CockroachDB는 공식 문서에 `SAVEPOINT`가 있어 그대로 둔다. CrateDB와 Yellowbrick은 앱이 트랜잭션을 쓰지 않는다.

### 확인 (실제 앱, 고치기 전 → 뒤. `UPDATE` 행 1 뒤 기능, 끝에 `COMMIT`. 자동 커밋의 `BEGIN`과 수동 커밋)

세 서버는 없어서 가짜로 확인했다. PostgreSQL 앞의 프록시가 `SAVEPOINT`, `ROLLBACK TO`, `RELEASE`의 첫 낱말을 망가뜨려, 서버가 모르는 문장으로 거절하고 트랜잭션을 중단시킨다. 앱은 RisingWave 드라이버와,
서버 형식이 Redshift인 사용자 드라이버로 연결했다.

| 기능 | 고치기 전 | 고친 뒤 |
| --- | --- | --- |
| 값 목록(수동 커밋), 내보내기, 실행 계획, 매개변수, 결과 표 저장, 레코드 열(RisingWave 형식) | 다음 `SELECT`가 25P02로 실패하고 `COMMIT`이 롤백으로 끝나 행 1의 변경 잃음 | 기능이 되고 `COMMIT`이 행 1을 저장 |
| `EXPLAIN ANALYZE UPDATE`, `… WITH … DELETE`(Redshift 형식) | 같음 | 거절하고 `COMMIT`이 행 1만 저장 |
| `EXPLAIN ANALYZE SELECT`(Redshift 형식) | 같음 | 계획이 나오고 `COMMIT`이 행 1을 저장 |
| 테이블을 비우고 넣기 | 실패하고 롤백 | 성공 |
| `profileColumns`, `listSessions`, `getServerInfo` | 도구 전체가 실패 | 결과가 나옴 |

고친 뒤 프록시가 받은 문장에 저장점 문장은 하나도 없었다(고치기 전 38번).

### 확인하지 못한 것

- 실제 Redshift, Materialize, RisingWave 서버와 Redshift JDBC 드라이버. 문장이 없다는 것은 세 서버의 공식 명령 목록으로만 확인했다.
- 지금은 화면의 실행 계획도 Chromite Agent도 이 계획기에 `ANALYZE`를 넘기지 않는다. 위의 `ANALYZE` 줄은 계획기를 직접 불러 확인했다. 거절은 계획기가 받는 그 옵션을 누가 켜든 지키려는 것이다.
- Redshift나 RisingWave에 PostgreSQL 드라이버로 연결하면 앱은 PostgreSQL 서버로 본다. 그때는 전과 같다.

## 끊긴 세션의 쿼리 창

### 문제 (#124를 만들며 발견, 2026-11-07 저녁 후속 10·11번)

1. 쿼리 창의 자기 세션이 끊기면(서버가 세션을 끊음, 네트워크 끊김) 창을 닫을 수 없었다. 닫기 질문이 커밋 / 롤백 / 취소를 물었지만 커밋과 롤백이 모두
   끊긴 연결에서 실패해 창이 남았다. 끊긴 연결을 끊을 때(연결 끊기, 다시 연결, 삭제)와 Chromite를 끝낼 때도 같았다(`ExitTransactionCheck`의 한 경로).
2. 세션 하나가 끊기면 복구가 연결 전체를 다시 연결하려 했고, #120의 멈춤이 다른 창의 열린 트랜잭션 때문에 그 다시 연결을 막았다. 그래서 끊긴 창은
   다른 창의 트랜잭션이 끝날 때까지 쓸 수 없었고, 알림의 다시 연결을 고르면 다른 창의 트랜잭션이 버려졌다.

### 바꾼 것

- **끊긴 세션 알아보기**(`TransactionRecoveryGuard.isSessionLost`, 모델). 문맥에 연결이 없거나, 연결 확인(`DBCExecutionContext.checkContextAlive`, 연결 유지 핑과 같은
  확인. PostgreSQL·SQL Server는 `Connection.isValid`, 테스트 SQL이 있는 DB는 그 SQL)이 3초 안에 실패하면 끊긴 것이다. 3초 안에 답하지 않거나(아래 "답이 없는 연결 확인") 문맥에서 문장이
  실행 중이면 살아 있다고 본다. 살아 있는 세션을 끊긴 것으로 보면 트랜잭션을 묻지 않고 버리게 되므로 모를 때는 예전처럼 묻는다.
  확인은 서버에 왕복 하나를 보내지만 트랜잭션을 끝내지 않고 쿼리 관리자에도 기록되지 않는다.
- **끝내기 전 질문**(`ExitTransactionCheck`: 창 닫기, 연결 끊기·다시 연결·삭제, Chromite 끝내기, 탐색기 개체 변경). 열린 트랜잭션이 있는 세션을
  찾은 뒤 위 확인을 진행 대화상자에서 한다(빨리 끝나면 대화상자는 보이지 않는다).
  - 모두 끊겼으면: "다음 세션의 연결이 끊겼습니다 … 이 세션에서는 더 이상 커밋도 롤백도 할 수 없습니다. 커밋하지 않은 변경은 서버가 롤백합니다. 응답을 받지 못한 커밋이 있으면
    저장되었을 수 있으니 데이터를 확인하십시오. 버리고 계속하시겠습니까?" 단추 **버리기** / **취소**. 버리기는 쿼리 관리자에 롤백으로 적고(`discardLostTransaction`, 상태 줄·목록에서 사라짐) 하던 일(창 닫기,
    끊기)을 계속한다. 취소하면 아무것도 바꾸지 않는다.
  - 살아 있는 세션과 섞였으면: 기존 커밋 / 롤백 / 취소 질문이 살아 있는 세션만 나열하고, 아래에 "다음 세션은 연결이 끊겨 버립니다. 커밋하지 않은
    변경은 서버가 롤백합니다"를 덧붙인다. 커밋·롤백은 살아 있는 세션에만 한다.
  - 확인이 답하지 않아 살아 있다고 본 세션의 커밋·롤백이 연결 끊김 오류(`DBExecUtils.discoverErrorType` = `CONNECTION_LOST`)로 실패하면 그 세션에 대해 버리기를
    묻는다. 고른 것이 커밋이면 저장되었는지 알 수 없다고 적는다(위 "답이 오지 않은 커밋"). 전에는 여기서 오류를 보이고 멈췄다.
- **끊긴 세션만 다시 열기**(`TransactionRecoveryGuard.reopenLostSession`). 실행 복구(`DBExecUtils.tryExecuteRecover`의 끊긴 연결)와 연결 유지 핑에서, 실패한 문맥이
  인스턴스의 주 문맥도 메타데이터 문맥도 아니고(격리 문맥: 쿼리 창의 자기 세션, Activity Monitor 등 도구의 세션) 위 확인으로 정말 끊겼으면 그 문맥만 다시 연다
  (`DBCExecutionContext.invalidateContext`, 데이터 소스 다시 연결이 문맥마다 하는 것과 같은 단계, 인스턴스 잠금 안에서). 주·메타데이터 문맥과 다른 창의 세션,
  그 트랜잭션은 그대로다. 그 뒤 실행 복구는 같은 문장을 새 세션에서 다시 실행한다(업스트림 다시 연결 뒤와 같음).
  - 옛 연결은 닫혔으므로 쿼리 관리자에 롤백으로 적는다(상태 줄의 "열린 트랜잭션"이 사라진 문장을 계속 보이지 않게).
  - 알림(`showSessionReopened`): 실패한 시도 전에 사용자 문장이 있었으면 "세션 끊김 — {연결}의 쿼리 창 {창}의 세션이 끊겼습니다: {오류 첫 줄}. 이 세션만 새로
    열었고 다른 세션과 그 트랜잭션은 건드리지 않았습니다. 커밋하지 않은 트랜잭션({시각}부터 문장 N개)은 사라졌습니다 …"(닫을 때까지 남음). 문장 수는 쿼리
    관리자의 그 트랜잭션 문장 수(상태 줄과 같은 기준, 실패한 시도 자신은 빼고)다. 잃은 것이 없으면 잠시 보이는 정보 알림 "세션 다시 열림"이다.
  - 다시 열지 못하면(서버가 아예 내려감, SSH 터널이 죽음 등) 예전 경로로 간다: 데이터 소스 전체 다시 연결과 #120의 멈춤.
  - 주 문맥(창들이 함께 쓰는 설정)이나 메타데이터 문맥이 끊긴 경우는 바꾸지 않았다. 여러 창과 탐색기가 함께 쓰므로 #120의 멈춤과 사용자가 고르는 다시 연결을 그대로 쓴다.
- **살아 있는 세션은 묻지 않고 끝내지 않는다.** 다시 열기와 버리기는 확인으로 끊긴 것이 확인된 세션에만 한다. 끊긴 세션의 트랜잭션은 서버가 세션과 함께
  롤백하므로(PostgreSQL `pg_terminate_backend`, SQL Server `KILL`, 네트워크가 끊기면 서버가 끊김을 알아챌 때) 버려도 잃을 것이 없다.

### 확인 (2026-11-08)

이 브랜치의 제품 빌드를 복사해 자기 작업 공간으로 실행하고 프로세스 안에서 Swing API로 누르는 스크립트(OS 입력 없음)로 확인했다. 연결은 수동 커밋,
전용 DB `chr_dead_session`의 `ds_test`(행 1~10, `orig`). 세션은 밖에서(`docker exec`) PostgreSQL `pg_terminate_backend`, SQL Server `KILL`로 끊었다.

| 확인 | PostgreSQL 17 (55432) | SQL Server 2022 (51433) |
|---|---|---|
| A·B에 열린 UPDATE, A의 세션을 끊고 A 닫기 | 저장 질문 뒤 "다음 세션의 연결이 끊겼습니다: PG test (SQLQuery1.sql) …" 버리기 / 취소 → 버리기로 창 닫힘. B는 같은 pid 35358로 `idle in transaction`(xid 있음), 상태 줄 그대로, 행 1·2 `orig` (`pg-02-…`) | 같은 질문 → 닫힘. B는 같은 SPID 55, `open_transaction_count` 1, `READPAST`로 행 2가 B의 잠금으로 빠짐 (`ms-02-…`) |
| 새 창 C에 열린 UPDATE, C의 세션을 끊고 C에서 `SELECT 4` | C만 새 세션(pid 35405 → 35420)으로 실행됨. 알림 "세션 끊김 … 57P01 … 커밋하지 않은 트랜잭션(00:32:52부터 문장 2개)은 사라졌습니다". 주 35356·메타데이터 35357·B 35358 그대로 (`pg-06-…`) | C만 새 세션(08S01 "연결이 닫혔습니다", 문장 1개), 주 52·메타데이터 53·B 55(`open_transaction_count` 1) 그대로 (`ms-06-…`) |
| C에 살아 있는 열린 트랜잭션, B의 세션을 끊고 연결 끊기 | "PG test (SQLQuery3.sql)" 커밋 / 롤백 / 취소 + "다음 세션은 연결이 끊겨 … 이 세션들은 버립니다: PG test (SQLQuery2.sql)" → 취소로 그대로 (`pg-07-…`) | 같음 (`ms-07-…`) |
| C를 롤백한 뒤 다시 연결 끊기 | "다음 세션의 연결이 끊겼습니다: PG test (SQLQuery2.sql)" 버리기 / 취소 → 버리기로 끊김, 서버 세션 0, 행 1~5 `orig` (`pg-08-…`) | 같음, 서버 세션 0 (`ms-08-…`) |

연결 유지 핑 경로와 네트워크가 끊긴 경우(확인이 3초 안에 답하지 않음)는 이때 실행해 보지 않았다(뒤에 확인함, 아래 "답이 없는 연결 확인"). 확인한 뒤 확인용
DB를 지웠다.

## 답이 없는 연결 확인

작업 1453. 연결 유지 간격을 켠 연결에서 네트워크가 잠깐 멈추면 확인(`DBCExecutionContext.checkContextAlive`)이 두 가지로 잘못되었다.

- **확인이 세션을 닫았다.** 확인은 `Connection.isValid(초)`를 썼다. PostgreSQL, Oracle, MariaDB 드라이버는 그 시간이 지나면 연결을 닫는다. 그래서 PostgreSQL과 Oracle에서는 열린 트랜잭션과
  임시 테이블이 있는 창의 세션이 확인 때문에 끝났고, 앱은 그 세션을 끊긴 것으로 보고 새로 열었다.
- **답이 없는 것을 살아 있다고 했다.** SQL Server 드라이버는 닫지 않고 기다리고, MySQL과 MariaDB는 제한 없는 `SELECT 1`을 쓴다. 이때 확인은 "살아 있음"으로
  끝나 사용자는 아무 말도 듣지 못했고, 차례마다 기다리는 스레드가 하나씩 늘었다.

### 세 가지 결과

| 결과 | `checkContextAlive` | 뜻 |
|---|---|---|
| 살아 있음 | 그대로 돌아옴 | 서버가 답했거나 세션이 일하는 중이다 |
| 끊김 | `DBCException` "Connection is dead" | 연결이 닫혔거나 질문이 오류로 끝났다 |
| 답이 없음 | `DBCUnansweredCheckException` | 기다릴 만큼 기다렸다. 세션은 남아 있을 수 있다 |

- **드라이버에는 시간 제한을 주지 않는다**(`JDBCUtils.isConnectionAlive`: 테스트 SQL 또는 `isValid(0)`). 제한은 앱이 기다리는 시간에만 있다(연결 확인 시간,
  `connection.validation.timeout`, 적어도 1초). 멈춘 동안의 질문은 네트워크가 돌아오면 답을 받고 세션과 트랜잭션은 그대로다. 다섯 드라이버로 7초 멈춤을 재서 정했다.
  `setQueryTimeout`을 건 `SELECT 1`은 PostgreSQL에서 트랜잭션을 중단시켜 쓰지 않는다.
- **연결 설정에 소켓 시간 제한이 있으면**(PostgreSQL·MariaDB·SQL Server `socketTimeout`, Oracle `oracle.jdbc.ReadTimeout`) 드라이버가 그 시간에 세션을 닫는다.
  그런 세션은 트랜잭션이 열려 있는 동안 묻지 않는다(`Connection.getNetworkTimeout()`이 0이 아니거나 알 수 없음). 그래서 서버가 그 세션을 끝냈어도 다음 문장이
  실패할 때까지는 살아 있다고 본다. 연결 유지 핑도 그동안은 찾지 못한다.
- **드라이버가 이미 닫힌 것을 알면 묻지 않고 끊김이다**(`JDBCUtils.isConnectionClosed`). 물을 수 있는지보다 먼저 본다: 닫힌 연결은
  `getNetworkTimeout()`도 오류를 내서, 순서가 반대면 끊긴 세션이 살아 있는 것으로 보인다.
  Agent의 문장이 돈 세션은 쿼리 관리자가 그 트랜잭션을 모르므로 열린 것으로 본다.
- **세션마다 기다리는 확인은 하나다.** 질문은 자기 작업에서 기다린다. 그동안 다시 부르면 두 번째 질문을 보내지 않고 같은 답을 기다린다. 그 세션의 문장은
  앱 안에서 차례를 기다리므로 취소할 수 있다. 세션을 닫으면 그 확인을 잊어, 새 세션의 문장이 옛 확인을 기다리지 않는다.

### 답이 없을 때 하는 일

- **연결 유지 핑**(`UnansweredSessions`). 세션이 무엇을 쥐었는지로 나눈다.
  - 사용자나 Agent의 문장이 도는 세션(창의 세션, Agent의 세션, 그런 문장이 돈 주 세션): 그대로 둔다. 연결마다 한 번 알리고(`showUnansweredSessions`) 다시 연결은
    사용자가 고른다. 그 단추는 다시 연결 명령과 같아서 열린 트랜잭션을 묻는다. 답이 다시 오면 알림을 거둔다.
  - 앱의 읽기만 한 세션(메타데이터 세션, 메타데이터 읽기 말고는 아무것도 돌지 않은 주 세션): 같은 확인이 두 번째 차례에도 답을 받지 못하면 그 세션만 새로 연다. 열지 못하면
    연결 전체를 다시 연결하는데, 위와 같은 세션이 하나라도 있으면 하지 않고 알리기만 한다.
  - 주 세션을 누가 썼는지는 `DBCExecutionContext.isMetadataReadsOnly()`가 답한다. JDBC 문맥은 세션을 연 뒤 메타데이터 읽기가 아닌 문장이 시작되었는지를 기억한다.
    세션을 열 때 앱이 보내는 문장과 시작 쿼리는 새 세션에서도 다시 도므로 세지 않는다. 알 수 없는 문맥은 "아니요"다.
- **끊긴 세션 찾기**(`TransactionRecoveryGuard.isSessionLost`): 살아 있다고 본다. 전과 같지만, 연결 확인 시간이 3초보다 짧아도 그렇다.
- **실패한 커밋 뒤**(`SwingIdleTransactionService.checkFailedCommit`): 트랜잭션이 어떻게 되었는지 모른다고 한다. 세션이 끊겼다고 기록하지 않고, 트랜잭션이
  열렸는지도 묻지 않는다(그 질문도 같은 자리에서 기다린다).
- 끊긴 것이 확인된 세션은 전과 같이 다룬다(위 "오류 복구와 열린 트랜잭션", "끊긴 세션의 쿼리 창").

앱 안에서 PostgreSQL, Oracle, SQL Server, MariaDB로 확인했다(연결 확인 시간 2초, 네트워크를 세 차례 동안 멈춤). 열린 트랜잭션은 뒤에 커밋되어 행이 남고, 임시
테이블도 남는다. 알림은 한 번 뜨고 답이 오면 사라진다. 앱의 읽기만 한 두 세션은 두 번째 차례에 혼자 새로 열리고, 새 연결도 막혀 있으면 네트워크가 돌아온 뒤에 열린다.

## 닫히지 않는 연결

작업 1453. 서버가 답하지 않는 연결을 사용자가 다시 연결하거나 끊으면 세 가지가 잘못되었다.

- **다시 연결이 끝나지 않았다.** 옛 연결에서 답을 기다리는 호출(트랜잭션 확인 등)이 그 문맥의 "도는 호출"로 남아, 새 세션의 첫 문장이 그 뒤에서 기다렸다.
  이제 `JDBCExecutionContext.disconnect`가 옛 연결의 호출을 잊는다(`forgetCalls`). 늦게 끝난 호출은 지울 것을 찾지 못하고, 늦게 온 트랜잭션 확인의 답은 버리고 새
  세션에 다시 묻는다. 끊는 일을 하는 스레드의 호출은 남긴다: 그 스레드는 멈춰 있지 않고 새 세션에서 하던 일을 이을 수 있다.
- **닫기를 기다리는 스레드가 남았다.** 닫기가 제한 시간(`connection.close.timeout`) 안에 돌아오지 않으면 `Connection.abort()`를 부른다
  (`JDBCDataSource.closeConnection`). 닫기로 이미 정했고, 열린 트랜잭션이 없다고 확실히 아는 세션만이다. 알 수 없는 세션, Agent의 문장이 돈 세션, 문장이 도는 세션은 열린
  것으로 본다. 그런 세션에는 abort를 쓰지 않으므로 네트워크가 돌아오거나 끊길 때까지 스레드가 남을 수 있다. SQL Server 드라이버는 abort도 멈춘 호출 뒤에서 기다려,
  abort에는 2초 제한이 따로 있다.
- **커밋이나 롤백을 고르면 끝없이 기다렸다.** 답이 없는 세션도 살아 있다고 보고 커밋 / 롤백 / 취소를 물었다. 이제 세션을 닫는 기능(끊기, 다시 연결, 삭제, 창 닫기, 끝내기)은
  답이 없는 세션을 먼저 따로 보이고 버리기 / 취소를 묻는다(`ExitTransactionCheck`, `TransactionRecoveryGuard.checkSession`). Agent의 세션도 같다. 취소하면 아무것도 바뀌지
  않고, 답이 다시 오면 커밋할 수 있다. 버리면 세션을 닫고, 커밋하지 않은 것은 서버가 롤백한다. 세션을 닫지 않는 기능(개체 변경 등)은 전과 같이 묻고, 기다림은 진행
  대화상자에서 취소한다.

네트워크를 멈춘 채 네 서버(PostgreSQL, MariaDB, SQL Server, Oracle)에서 쟀다. 커밋 방식을 수동으로 바꾼 창이 있으면 다시 연결이 PostgreSQL 말고는 120초 안에
끝나지 않았는데 이제 2~18초에 끝난다(Oracle은 드라이버의 닫기를 기다려 가장 길다). 명령이 끝난 때 남은 스레드는 많게는 5개에서, 트랜잭션이 열려 있던 경우 1개, 아니면 0개로
줄었다.

## 연결이 끊긴 쿼리 (2026-11-12, 앱 변경 #86)

사용자 규칙(앱 변경 #75에서 정함, 2026-11-12): **결과를 모르는 문장은 Chromite가 스스로 다시 보내지 않는다.**

### 문제

쿼리 창의 실행 복구는 금지 목록이었다(`SQLQueryExecuteJob.shouldRecoverQuery`): 하나로 파싱된 INSERT·UPDATE·DELETE·SELECT INTO만 빼고 모두 다시 실행했다.
SQL Server의 F5는 `GO` 사이를 한 배치로 보내므로(파서가 한 문장으로 읽지 못함) `INSERT …` + `WAITFOR` + `SELECT`가 실행 중에 연결이 끊기면 세션을 다시 열고 배치를
통째로 다시 실행했다. 앞 INSERT는 이미 커밋돼 있어 두 번 들어갔고 상태는 "쿼리를 실행했습니다"였다. devel에서도 네트워크 끊김(08S01)이면 같았고,
#75가 세션 종료(596)를 연결 끊김으로 분류하면서 `KILL`에서도 일어나게 되었다. 같은 모양이 프로시저 호출, DDL, 블록, 파싱하지 못한 글에도 있었다.
SQL 스크립트 작업(`SQLScriptProcessor`)은 모든 문장을 다시 실행했다. 결과 표 저장, 표 디자이너·개체 변경 저장도 저장 전체를 다시 실행했다.

### 규칙과 지키는 곳

- **허용 목록**(`SQLQueryRecovery.canRunAgain`, 쿼리 창·Query Library 실행·SQL 터미널·예약 쿼리(`SQLQueryExecuteJob`)와 SQL 스크립트 작업(`SQLScriptProcessor`)이
  같이 씀): 연결이 끊긴 뒤 자동으로 다시 실행하는 것은 파서(JSQLParser)가 읽은 SELECT이고, **글 전체가 읽기뿐임이 증명되며**
  ([swing-sql-exec-safety.md](swing-sql-exec-safety.md) "읽기만 하는 글의 증명"), `INTO`가 없고, `FOR UPDATE`·`FOR SHARE`가 없으며,
  `WITH` 안의 모든 항목이 SELECT(데이터를 바꾸는 `INSERT/UPDATE/DELETE … RETURNING`이 아님)이고, `UNION` 등의 모든 부분이 같은 조건일 때뿐이다.
  INSERT·UPDATE·DELETE·MERGE, DDL, `EXEC`·`CALL`, 바꾸는 문장이 든 배치, 블록, `VALUES`, 파싱하지 못한 글은 다시 실행하지 않는다.
  읽기라도 세션에 열린 트랜잭션이 있었으면(`TransactionRecoveryGuard.Attempt`, 상태 줄과 같은 기준) 다시 실행하지 않는다.
  이 조건들은 **연결이 끊긴 뒤에만** 쓴다. 모든 실행은 전처럼 `DBExecUtils.tryExecuteRecover`를 지나고(판단은 한 곳, 실행 함수 안), 서버가 트랜잭션을
  중단한 경우(PostgreSQL 25P02)는 서버가 문장을 거부해 결과를 모르는 것이 없으므로 devel과 같다: 사용자 문장을 쥔 세션이 없으면 롤백하고 다시 실행, 있으면
  멈추고 알림(`TransactionRecoveryGuard.holdAbortedTransactionRollback`). SQL 편집기는 devel처럼 한 INSERT·UPDATE·DELETE·SELECT INTO를 이 복구에서 뺀다
  (스크립트 작업은 devel처럼 모든 문장).
- **다시 실행하지 않을 때:** 오류에 "이 쿼리를 실행하는 중에(또는 서버에 보내기 전에) 서버 연결이 끊겨 다시 실행하지 않았습니다"와 함께 —
  한 문장이면 "반영되었는지 알 수 없습니다", 여러 문장·프로시저 호출·블록이면 "일부가 실행되었을 수 있습니다", 열린 트랜잭션이 있었으면 — 끊긴 문장이 스스로 커밋할 수 없는 한 문장(SELECT·INSERT·UPDATE·DELETE·MERGE)일 때만 "서버가 세션과 함께
  롤백했습니다", 그 밖(DDL: Oracle·MySQL·MariaDB는 DDL 전에 트랜잭션을 커밋, 배치, 블록, 프로시저 호출)은 "트랜잭션은 세션과 함께 끝났고, 이 쿼리가 그 일부를
  커밋했는지는 알 수 없습니다" — 를 붙인다(`ModelSQLMessages.model_sql_exec_lost_*`, 영어·한국어). Messages 탭에 원래 오류(예: "메시지 596")와 함께 나오고, 상태 줄은
  "쿼리가 완료되었지만 오류가 있습니다", 기록은 오류다. 그리고 끊긴 격리 세션(쿼리 창의 자기 세션)을 **문장을 보내지 않고** 그 자리에서 다시 연다
  (`TransactionRecoveryGuard.reopenLostSession`: 연결의 자동 복구 설정(`EXECUTE_RECOVER_ENABLED`)이 켜져 있을 때만 — 복구의 다시 연결과 같은 설정 —, 세션이 정말
  끊겼을 때만, 잃은 트랜잭션이 있으면 경고 알림 "세션 끊김 … 커밋하지 않은 트랜잭션(…문장 N개)은 세션과 함께 끝났습니다 … 실행 중이던 문장이 커밋했을 수
  있습니다"(2026-11-12 문구를 고침: 전에는 "서버가 롤백합니다"라고만 해 DDL 등에서 틀렸다)와 열린 트랜잭션 표시 지우기, 없으면 잠시 보이는 "세션 다시 열림"). 전에는 다시 실행하지 않는 문장(INSERT 등)이 끊기면 세션이 죽은 채 남아
  다음 읽기 문장이 복구할 때까지 쓰기 문장이 보내지지도 않고 실패했고 열린 트랜잭션 표시도 남았다. 공유 세션(창마다 별도 연결을 끈 경우)은 다시 열지 않는다(전과 같음).
- **읽기를 다시 실행했을 때:** Messages 탭 맨 위에 "이 쿼리를 실행하는 중에 서버 연결이 끊겼습니다. 데이터를 읽기만 하는 쿼리라 새 세션에서 다시 실행했습니다"를
  쓴다(`SQLQueryResult`의 경고, 표시 코드는 그대로). SQL 스크립트 작업은 로그에만 쓴다.
- **쓰는 저장**(결과 표 저장 `DBDResultSetDataUpdater`, 표 디자이너 `TableDesignSession`, 개체 변경 `ExplorerObjectCommands.runChange`):
  `DBExecUtils.tryExecuteReconnectOnly` — 연결이 끊기면 복구가 다시 연결하지만(다음 저장이 되도록) 저장을 다시 실행하지 않고 "변경을 저장하는 중에 연결이
  끊겼습니다. 다시 연결했지만 변경을 다시 보내지 않았습니다 …"(`ModelMessages.error_save_connection_lost`)로 실패한다. 원래 오류는 suppressed로 둔다.
- **쿼리를 원본으로 읽는 데이터 전송**(`DatabaseTransferProducer`, `DTUtils.getAttributes`): 원본이 쿼리이면 `SQLQueryRecovery.canReadAgain`일 때만 복구가 다시 읽는다.
- 남는 위험: SELECT 안에서 부르는 함수의 부작용(시퀀스, 데이터를 바꾸는 사용자 함수)은 파서로 알 수 없어 그런 SELECT는 다시 실행된다(전과 같음).

### 확인 (2026-11-12, `chromite/transfer-lost-connection`)

시험 VM의 공용 서버에 만든 `chr_transfer_lost_connection`(SQL Server·PostgreSQL)의 `qlog`·`qt`(`qt`에 느린 트리거)를 썼고 끝나고 지웠다. 앱(한국어, 영어는 캡처만)에
붙인 시험 코드가 쿼리 창을 열고 F5로 실행했다. 끊은 것은 그 창의 세션 하나뿐이다(프로그램 이름 `SQLEditor <창>` + 내 데이터베이스, 하나일 때만). 네트워크
끊김은 내 연결만 지나는 내 TCP 중계(21433 → 1433)의 소켓을 모두 끊고(08S01 "Connection reset") 중계는 계속 듣게 해서 만들었다. 행 수는 다른 세션에서 셌다.
"devel"은 `origin/devel` 886ea68e84 빌드.

| 경우 | devel SQL Server | 브랜치 SQL Server | 브랜치 PostgreSQL(분류 바뀌지 않음) |
|---|---|---|---|
| 1. 자동 커밋, 긴 읽기 배치 `WAITFOR …` + `SELECT 1`(PG `SELECT pg_sleep(30), 1`), 끊음 | 596 오류, 다시 실행 없음 | 다시 실행 안 함(배치): "…다시 실행하지 않았습니다. 일부가 실행되었을 수 있습니다…" + 596, 세션 다시 열림 알림 | 한 SELECT라 다시 실행: Messages 맨 위 "…새 세션에서 다시 실행했습니다", 성공 38 s |
| 1'. 자동 커밋, `WAITFOR` 없는 긴 SELECT 하나(SQL Server `COUNT(*)` 교차 조인), 끊음 | 596 오류(47 s), 다시 실행 없음 | 다시 실행: "…새 세션에서 다시 실행했습니다", "쿼리를 실행했습니다"(47 s, 영어 55 s). 고치기 전 빌드는 첫 시도의 596이 남아 실패로 보였음(`SQLQueryResult.startAgain`으로 고침) | (1과 같음) |
| 2a. 자동 커밋, UPDATE 하나(트리거로 느림), 끊음 | 596 오류, 0행 바뀜 | "반영되었는지 알 수 없습니다" + 596, 0행 | 같음(57P01), 0행 |
| 2b. 자동 커밋, `INSERT` + `WAITFOR` + `SELECT` 배치, 끊음 | 596 오류, `m2b` **1행** | "일부가 실행되었을 수 있습니다" + 596, **1행**, 기록 오류(쿼리 관리자 END error) | PG 스크립트 `INSERT …; SELECT pg_sleep(30);`(문장별 실행): INSERT 1행, 끊긴 SELECT만 다시 실행 → **1행** |
| 2b'. 같은 배치, 네트워크 끊김(08S01) | **다시 실행, "쿼리를 실행했습니다", `m8` 2행**(devel의 결함) | 다시 실행 안 함, "일부가 실행되었을 수 있습니다" + 08S01, **1행** | — |
| 2c. PG `WITH x AS (INSERT … RETURNING) SELECT pg_sleep(30) FROM x` | — | — | 다시 실행 안 함(데이터를 바꾸는 WITH), "반영되었는지 알 수 없습니다", 0행(한 문장이라 롤백) |
| 2d. 프로시저 `EXEC dbo.p_ins_wait`(PG `CALL p_ins_wait`: INSERT 뒤 대기), 끊음 | 596 오류, 1행 | 다시 실행 안 함, "일부가 실행되었을 수 있습니다", 1행 | 다시 실행 안 함, 같은 문구, 0행(PG 프로시저는 한 트랜잭션) |
| 3. 수동 커밋, 열린 `INSERT` 뒤 긴 읽기, 끊음 | 596 오류, 알림 없음, 상태 줄은 **여전히 "열린 트랜잭션 (변경 있음)"**, 0행 | 다시 실행 안 함, "세션에 커밋하지 않은 트랜잭션이 있었고, 서버가 세션과 함께 롤백했습니다" + 596, 세션 다시 열림(잃은 문장 1개 경고 알림, 로그), 열린 트랜잭션 표시 사라짐, 0행 | 같음(57P01), 0행 |
| 4. 각 경우 뒤 다음 문장 `SELECT n` | 세션을 다시 열고 실행(08S01 경로), 성공 | 이미 다시 열린 세션에서 바로 성공 | 같음 |
| 5. Agent `runSql`(도구 클래스 직접, AI 공급자 없음), 배치 INSERT + 대기, 끊음 | 오류 "kill state", 1행, 다시 실행 없음. 다음 호출 "연결이 닫혔습니다" | 같음(바뀌지 않음, `AgentSql`은 복구를 쓰지 않음) | 같음(57P01, 0행), 다음 호출 "이 연결은 닫혔습니다" |
| 6. Object Explorer 펼치기 중 끊김 | 실행하지 않음 | 코드로: `DBNDatabaseNode`가 `tryExecuteRecover`로 메타데이터를 읽음(읽기). 596이 연결 끊김이 되어 오류 대신 주·메타데이터 문맥 다시 연결(`holdReconnect`가 열린 트랜잭션이면 멈춤) | 원래 같은 경로 |

- 같은 경로를 쓰는 곳: Query Library의 실행과 SQL 터미널 출력은 쿼리 창의 `SQLQueryExecuteJob`이고, 예약 쿼리(`QueryScheduler`)도 `SQLQueryExecuteJob`,
  SQL 스크립트 작업은 `SQLScriptProcessor`(같은 `SQLQueryRecovery`). 따로 실행해 보지 않았다.
- Altibase(코드로): 4163도 연결 끊김이라 같은 경로다. 프로시저 호출(`EXEC p`)은 파서가 `Execute`로 읽어 허용 목록 밖이므로 다시 실행하지 않고 "일부가 실행되었을
  수 있습니다"를 보인다. 서버에서 실행해 보지 않았다.
- 결과 표 저장·표 디자이너·개체 변경의 "다시 연결만"은 실행해 보지 않았다(코드와 `tryExecuteReconnectOnly`만).

#### 고친 뒤 다시 확인 (2026-11-12, 같은 날 검토 뒤)

| 경우 | devel(코드: `SQLQueryExecuteJob.shouldRecoverQuery`가 DDL·SELECT를 `tryExecuteRecover`로, 25P02는 `TransactionRecoveryGuard.holdAbortedTransactionRollback`) | 처음 판(684d164c71) | 고친 뒤 |
|---|---|---|---|
| PG 수동 커밋, `SELECT 1/0` 뒤 `CREATE TABLE t_a` | 복구 경로: 실패한 문장이 트랜잭션에 있어 멈추고 알림 | 복구를 거치지 않아 25P02만, 알림 없음 | 25P02 + 알림("Transaction aborted by the server, not rolled back automatically: … ta.sql", 로그), 세션은 `idle in transaction (aborted)` 그대로, `t_a` 없음 |
| PG 수동 커밋, 사용자 INSERT, `SELECT 1/0`, `SELECT 2` | 멈추고 알림, 롤백하지 않음 | 25P02만, 알림 없음 | 25P02 + 알림(tb.sql), 세션 `idle in transaction (aborted)`(롤백 안 함) |
| PG 수동 커밋, `SELECT 1/0` 뒤 `INSERT` | 복구하지 않음(한 INSERT), 25P02 | 같음 | 같음, `pc` 0행 |
| MariaDB 수동 커밋, INSERT(`md`) 뒤 `ALTER TABLE big … ALGORITHM=COPY`를 끊음 | (596 분류와 무관, 08000) | "서버가 세션과 함께 롤백했습니다"(틀림) | "트랜잭션은 세션과 함께 끝났고, 이 쿼리가 그 일부를 커밋했는지는 알 수 없습니다", 다른 세션에서 `md` **1행**(DDL 전의 암묵적 커밋) |
| SQL Server M2b(KILL), M8(08S01), M7, 경우 3 | — | 1행, 1행, 다시 실행, "롤백했습니다" | 1행, 1행, 다시 실행(Messages 줄), 경우 3은 배치(`WAITFOR`+`SELECT`)라 "커밋했는지 알 수 없습니다", `m3` 0행 |

알림 창은 시험 코드로 읽지 못해 앱 로그(`.log`의 `SwingIdleTransactionService` 줄)로 확인했다.

### `tryExecuteRecover` 호출 전수 확인

| 호출 | 하는 일 | 다시 실행하면 | 판단·조치 |
|---|---|---|---|
| `SQLQueryExecuteJob`(쿼리 창, Query Library, SQL 터미널, 예약 쿼리) | 사용자 문장 | 쓰기·배치가 두 번 | **고침**: 허용 목록 |
| `SQLScriptProcessor:247`(SQL 스크립트 작업) | 사용자 문장 | 같음 | **고침**: 같은 허용 목록 |
| `DBDResultSetDataUpdater:352`(결과 표 저장) | INSERT·UPDATE·DELETE | 자동 커밋이면 앞 문장이 두 번 | **고침**: 다시 연결만 |
| `TableDesignSession:925`(표 디자이너 저장) | DDL(SQL Server 테이블 다시 만들기의 INSERT … SELECT 포함) | 실행 중이던 문장이 두 번(`AbstractCommandContext`는 실행한 문장을 건너뛰지만 실행 중이던 것은 다시 보냄) | **고침**: 다시 연결만 |
| `ExplorerObjectCommands:590`(이름 바꾸기·삭제·속성 변경) | DDL | 같음 | **고침**: 다시 연결만 |
| `DTUtils:258` | 원본 쿼리를 1행 실행해 열 정보 읽기 | 원본이 쓰는 쿼리면 두 번 | **고침**: 읽기만 다시 |
| `DatabaseTransferProducer:360` | 원본 읽기 | 쓰는 쿼리면 두 번, 넘긴 행이 두 번(#75) | **고침**: 읽기이고 넘긴 행이 없을 때만 |
| `DatabaseTransferConsumer:521` | 넣기 | #75 규칙 | 수동 커밋 트랜잭션에 이번 실행만 있을 때만(#75) |
| `PostgreExecutionContext:283` | `SET search_path` | 같은 값 | 멱등 |
| `DBUtils:2822` | `SELECT COUNT(*)`(행 수) | 읽기 | 읽기 |
| `DBNDatabaseNode:369`, `:663` | 개체 새로 고침, 자식 읽기 | 메타데이터 읽기 | 읽기 |
| `ObjectPropertyDescriptor:483` | 늦은 속성 읽기 | 메타데이터 읽기 | 읽기 |
| `DiagramObjectCollector:243`, `ERDUtils:174` | ERD 구조 읽기 | 메타데이터 읽기 | 읽기 |
| `JDBCExecutionContext:314`, `:364` | `getTransactionIsolation`·`getAutoCommit` | 드라이버 값 읽기 | 읽기 |
| `JDBCRemoteInstance:161` | 격리 문맥 연결 | 연결 다시 시도 | 멱등(문장 없음) |
| `SqlCompletionAnalysis:196` | 자동 완성 메타데이터 | 읽기 | 읽기 |
| `SqlPlanExplainer:105` | 추정 실행 계획(ANALYZE 없음, Oracle은 PLAN_TABLE에 새 행) | 문장을 실행하지 않음 | 읽기 |

## 실행 중인 작업의 트랜잭션 상태 (2026-12-06, 앱 변경 282)

### 문제

PostgreSQL 수동 커밋 연결의 SQL 스크립트 작업에서 문장이 실패한 뒤 "오류 무시"로 다음 문장을 실행하면, 그 문장의 25P02("current transaction is aborted")를
실행 복구(`DBExecUtils.tryExecuteRecover` → `InvalidateJob.invalidateTransaction`)가 **묻지 않고 롤백**하고 문장을 다시 보냈다. 앞에서 성공한 INSERT는 사라졌고
작업은 성공한 것처럼 이어졌으며 알림도 없었다. 위 "오류 복구와 열린 트랜잭션"의 멈춤(`TransactionRecoveryGuard.holdAbortedTransactionRollback`)이 막지 못했다.

### 근본 원인

- 열린 트랜잭션의 기준은 DB의 답이다([idle-transactions.md](idle-transactions.md) "트랜잭션 상태"). 그런데 DB에 묻는 때는 그 문맥의 작업 세션이 모두
  끝날 때(작업 끝), 커밋·롤백·커밋 방식 변경 뒤뿐이다(`QMTransactionTracker.java:137`, `:142`, `:249`).
- SQL 스크립트 작업은 스크립트 전체를 세션 하나로 실행한다(`SQLScriptProcessor.java:139`). 그래서 스크립트가 도는 동안 그 문맥의 마지막 답은 스크립트를
  시작하기 전의 "트랜잭션 없음"이다.
- `QMUtils.getTransactionState`(`QMUtils.java:188`)는 그 답 뒤에 사용자 문장이 실행되었다는 표시(`Snapshot.pending`)를 보지 않고 낡은 "없음"을 믿었다.
- 그래서 복구 판단이 열린 트랜잭션을 보지 못했다: 첫 시도 전 상태를 기억하는 `TransactionRecoveryGuard.Attempt`(`DBExecUtils.java:286-287`)와
  `findOpenTransactions`(`TransactionRecoveryGuard.java:319-332`, `wasOpen` `:326`)가 모두 "열린 트랜잭션 없음"을 읽고, `holdAbortedTransactionRollback`
  (`DBExecUtils.java:327`)이 멈추지 않아 `invalidateTransaction`(`:336`)이 롤백했다.
- 같은 원인의 다른 경로: 연결이 끊긴 경우의 다시 연결(`holdReconnect`)과 다시 실행 판단(`SQLQueryRecovery.java:179` `mayRunAgain`), 끊긴 세션의 잃은
  문장 수, 연결 유지 핑(`KeepAlivePingJob`)도 같은 상태를 읽는다. 확인에서 스크립트 작업 중 주 세션이 끊기자 데이터 소스 전체를 묻지 않고 다시 연결했고,
  쿼리 창 F5 한 번(INSERT + 긴 SELECT) 중 창의 세션이 끊기자 SELECT를 새 세션에서 다시 실행하며 "잃은 문장 0"이라고 했다(INSERT는 사라짐).
  `findOpenTransactions`는 데이터 소스의 모든 문맥을 보므로, 메타데이터 읽기·행 수·ERD 등 다른 호출의 복구도 실행 중인 스크립트의 문맥을 열린 것으로 보지 못했다.

### 바꾼 것

- `QMUtils.getTransactionState`: DB의 마지막 답이 "쥔 것 없음"(`NONE`·`EMPTY`)이어도 그 뒤 사용자 문장이 있었고(`pending`) 그 문장들이 변경·실패한 문장·
  잠그는 읽기·명시적 BEGIN을 보이면(자동 커밋 모드에서는 명시적 BEGIN만) 그 답을 쓰지 않고 DB에 물을 수 없을 때처럼 문장 분류로 정한다. 작업이 끝나 DB에
  다시 물으면 그 답이 이를 대신한다. 문장이 SELECT뿐이면 전처럼 "없음"이다.
- 복구 코드(`DBExecUtils`, `TransactionRecoveryGuard`, `SQLQueryRecovery`)와 스크립트 처리기는 바꾸지 않았다. 바른 상태를 읽으면 기존 멈춤이 그대로 동작한다.
  암묵적 커밋·롤백은 더하지 않았다.
- 모델 번들 하나(`com.seizia.chromite.model`)만 바뀐다. 쿼리 관리자 기록 클래스(`QMM*`)는 고치지 않았다.

### 확인 (2026-12-06)

이 브랜치와 origin/command(`415c4c57ac`)의 제품 빌드를 각각 복사해 자기 작업 공간·설정·데이터 폴더로 실행하고, 프로세스 안에서 Swing API로 누르는 에이전트
(OS 입력 없음)로 확인했다. PostgreSQL 전용 DB `chr_282`의 `chr_282_t`(처음 행 1개), 연결 PGM(수동 커밋)·PGA(자동 커밋). 세션 끊기는 다른 연결에서
`pg_terminate_backend`. 스크립트 `INSERT 10; INSERT 없는 표; INSERT 11; SELECT COUNT(*)`, 끊기 스크립트 `INSERT 20; SELECT pg_sleep(12); SELECT COUNT(*)`.

| 경우 | 보낸 문장 (전 → 후) | 남은 행 (전 → 후) | 사용자에게 물은 것 (전 → 후) | 작업 로그 (전 → 후) |
|---|---|---|---|---|
| 스크립트 작업, 오류에서 멈춤 | INSERT 10, 없는 표(42P01)에서 멈춤 → 같음 | 1 → 1 | 끝 질문 커밋/롤백/열어 두기 → 같음 | "Committed the transaction in the session of PGM"(커밋을 고른 경우) → 같음 |
| 스크립트 작업, 오류 무시 | INSERT 10, 42P01, INSERT 11(25P02) → **묻지 않고 롤백**, INSERT 11 다시 보냄, SELECT(2행) → INSERT 10, 42P01, INSERT 11(25P02), SELECT(25P02), 다시 보내지 않음 | 1, 11 (10 사라짐) → 1 | 끝 질문만 → 알림 "서버가 트랜잭션을 중단함 … 문장 3개는 사라졌고 커밋해도 저장되지 않습니다 [롤백]" + 끝 질문 | "Invalidate context … transactions" → "Transaction aborted by the server in PGM: not rolled back automatically", "Script executed with errors. Changes were not committed." |
| 스크립트 작업, INSERT 20 뒤 SELECT 중 세션 끊김 | 데이터 소스 전체 다시 연결(문맥 3개), SELECT 다시 실행 → 다시 연결·다시 실행 안 함(57P01 오류) | 1 (20 사라짐, 알림 없음) → 1 (서버가 끊긴 세션과 함께 롤백, 오류로 알림) | 없음 → 끝 질문(끊긴 세션, 아래 "범위 밖") | "Invalidate datasource 'PGM' connections" → "서버 연결이 끊겨 다시 실행하지 않았습니다. 세션에 커밋하지 않은 트랜잭션이 있었고, 서버가 세션과 함께 롤백했습니다" |
| 쿼리 창, 한 번 실행에 INSERT 20 + 긴 SELECT, 창 세션 끊김 | SELECT를 새 세션에서 다시 실행 → 다시 실행 안 함 | 1 (20 사라짐) → 1 | 없음("읽기만 하는 쿼리라 새 세션에서 다시 실행했습니다") → 오류 메시지 "다시 실행하지 않았습니다 … 서버가 세션과 함께 롤백했습니다" | "uncommitted statements lost: 0" → "uncommitted statements lost: 1" |
| 쿼리 창 스크립트, 42P01 뒤 다음 실행의 SELECT | 쿼리 창 스크립트는 첫 오류에서 멈추고 다음 실행 때는 상태가 이미 DB의 답이라 전에도 25P02로 멈춤 → 같음 | 1 → 1 | 알림 "서버가 트랜잭션을 중단함" → 같음 | — |

남겨 둔 경우(바꾸기 전과 같음):

| 경우 | 결과 (전과 후 같음) |
|---|---|
| 스크립트 작업, SELECT만 하는 중 주 세션 끊김 | 다시 연결("활성 연결 수 3/3"), SELECT 다시 실행, 작업 성공 |
| 쿼리 창, SELECT만 하는 중 창 세션 끊김 | 창 세션만 다시 열고 다시 실행, "읽기만 하는 쿼리라 새 세션에서 다시 실행했습니다" |
| 자동 커밋(PGA) 스크립트 작업, INSERT 20 뒤 SELECT 중 끊김 | 다시 연결·다시 실행, 행 20은 이미 커밋되어 남음 |

회귀 테스트는 실행하지 않았다.

### 끝 질문의 커밋 로그 (2026-12-06, 앱 변경 282 둘째)

서버가 중단한 트랜잭션에 스크립트 작업의 끝 질문에서 커밋을 고르면 서버는 롤백하는데 작업 로그는 "Committed the transaction in the session of PGM"이라고
썼다(`SQLScriptExecuteHandler.endTransaction`). 사용자 결정: 안 (a), 로그가 실제 결과를 말한다(질문의 선택지는 그대로).

- **앱이 아는 것.** 드라이버는 COMMIT의 결과를 알려 주지 않는다. pgjdbc 42.7.14의 `commit()`은 프로토콜 상태가 IDLE이 아니면 COMMIT을 보내고, 그 처리기
  (`PgConnection$TransactionCommandHandler`)는 경고만 받고 명령 태그("ROLLBACK")를 버린다(바이트코드로 확인). 이 판에는 `raiseExceptionOnSilentRollback`
  설정이 없다. 커밋 뒤 상태는 어느 쪽이든 IDLE이다. 커밋 **전**의 서버 상태는 안다: 끝 질문 때 추적기의 답이 이미 `ABORTED`다(작업 세션이 닫힐 때 물음,
  pgjdbc 프로토콜 상태 FAILED, 문장을 보내지 않음).
- **바꾼 것.** 커밋을 고르면 커밋 직전에 `QMUtils.refreshTransactionState`로 DB에 다시 묻고(트랜잭션을 끝내는 문장 없음), 보내는 것은 그대로 사용자가 고른
  커밋이다. 로그:
  - DB의 답에 `Hold.ABORTED`(PostgreSQL 실패한 트랜잭션, SQL Server `XACT_STATE() = -1`): "Not committed: the server rolled back the transaction in
    the session of PGM (an error had aborted it)"
  - DB의 답이 "변경을 쥔 트랜잭션 없음"(`isServerChecked()`이고 상태 NONE: 서버가 먼저 끝냈거나 아무것도 쥐지 않음): "Nothing to commit: the server held
    no transaction with changes in the session of MSM"
  - 그 밖(쥔 것이 있음, 물을 수 없음): 전처럼 "Committed …". 롤백을 고르면 전처럼 "Rolled back …".
  작업 로그의 다른 줄처럼 영어이며 번역하지 않는다. 커밋 전의 물음은 쿼리 관리자에 행을 남기지 않는다(확인 표).
  `com.seizia.chromite.data.transfer` 번들 하나만 바뀐다.
- **DB별.** 드라이버만으로 확인(`TxOther.java`, 수동 커밋, INSERT 뒤 실패한 문장, `commit()`):

  | DB | 커밋 결과 | 앱이 쓰는 것 (전 → 후) |
  |---|---|---|
  | PostgreSQL 17 (pgjdbc 42.7.14) | 오류 없이 돌아오고 행 없음(서버가 롤백) | "Committed" → "Not committed: the server rolled back …" |
  | SQL Server 2022 (`XACT_ABORT ON`, 실행 중 오류) | 서버가 오류 때 이미 롤백(`@@TRANCOUNT` 0), `commit()`은 오류 없이 돌아오고 행 없음. 일괄 처리 사이에 `XACT_STATE() = -1`로 남지 않음 | 끝 질문은 쿼리 관리자 기록으로 뜸: "Committed" → "Nothing to commit …" |
  | Oracle(FREEPDB1, ojdbc 23.2, 지연 기본 키 위반) | `commit()`이 ORA-02091(SQLState 40000)을 던지고 롤백 | 전과 같음: "Can't end the transaction … ORA-02091" 줄과 오류 대화상자(커밋했다고 쓰지 않음, 코드로 확인, 앱에서 실행하지 않음) |
  | MariaDB·MySQL(테스트 VM, InnoDB, MariaDB Connector/J 3.5.10) | 문장 오류가 트랜잭션을 끝내지 않음, 커밋 뒤 행 있음 | 전과 같음: "Committed". 교착 상태 희생자(1213)는 서버가 전체를 롤백하므로 DB의 답이 "없음"이면 "Nothing to commit"(실행해 보지 않음) |

- **확인.** 이 브랜치와 origin/command(`9432c06f9e`) 빌드를 각각 자기 작업 공간·설정·데이터 폴더로 실행. PostgreSQL `chr_282`(연결 PGM, 수동 커밋),
  SQL Server `chr_282`(연결 MSM, 수동 커밋). 스크립트 `INSERT 10; INSERT 없는 표; INSERT 11; SELECT COUNT(*)`(PostgreSQL),
  `SET XACT_ABORT ON; INSERT 10; SELECT 1/0; SELECT COUNT(*)`(SQL Server), 정상 대조 `INSERT 40; INSERT 41; SELECT COUNT(*)`. 끝 질문은 모두 커밋.

  | 경우 | 작업 로그 (전 → 후) | 쿼리 관리자 (전·후 같음) | 남은 행 (전·후 같음) |
  |---|---|---|---|
  | PostgreSQL, 오류에서 멈춤 | "Committed …" → "Not committed: the server rolled back … (an error had aborted it)" | INSERT 10 OK, 없는 표 ERROR, 트랜잭션 기록 COMMITTED | 1 (10 없음) |
  | PostgreSQL, 오류 무시 | "Committed …" → "Not committed: …" | INSERT 10 OK, ERROR 3개, 트랜잭션 기록 COMMITTED | 1 (10 없음) |
  | SQL Server, 오류에서 멈춤 | "Committed …" → "Nothing to commit: …" | SET·INSERT·`SELECT 1/0` 모두 OK로 기록, 트랜잭션 기록 COMMITTED | 1 (10 없음) |
  | SQL Server, 오류 무시 | "Committed …" → "Nothing to commit: …" | 위와 같고 SELECT COUNT OK | 1 (10 없음) |
  | PostgreSQL 정상 대조 | "Committed …" → 같음 | INSERT 2개·SELECT OK, COMMITTED | 1, 40, 41 |
  | PostgreSQL, 오류에서 멈춤, 롤백을 고름(후만) | "Rolled back …" | ROLLED BACK | 1 |

  회귀 테스트는 실행하지 않았다.

### 남긴 것

- 끝 질문의 커밋 로그는 위 "끝 질문의 커밋 로그"로 고쳤다(2026-12-06). 같은 원인으로 아직 "커밋함"이라고 하는 곳(이번 번들 밖):
  - 쿼리 관리자와 트랜잭션 로그의 트랜잭션 기록은 서버가 롤백한 커밋도 "Committed"다(`JDBCExecutionContext.commit`이 `handleTransactionCommit`으로 기록,
    모델·쿼리 관리자 기록 클래스).
  - 쿼리 창의 Commit(Query 메뉴·도구 막대·상태 줄·열린 트랜잭션 목록·알림)은 성공 글을 보이지 않고 디버그 로그에만 "Committed the transaction of …"를 쓴다
    (`SwingIdleTransactionService.endTransaction`, `ui.swing`). 사용자에게는 앞서 뜬 "서버가 트랜잭션을 중단함 … 커밋해도 저장되지 않습니다" 알림이 있다.
  - 쿼리 창에 친 COMMIT 문장(#466, `SQLQueryExecuteJob`)과 Chromite Agent의 커밋 도구("Committed N open transaction(s)", `ConnectionTools`)도
    커밋 전 상태를 보지 않는다. 실행해 보지 않았다.
  - 결과 표 저장의 커밋과 실패한 개체 저장은 같은 원인이 아니다: 저장 문장이 성공했을 때만 커밋하고, 중단된 트랜잭션에서는 저장 문장이 25P02로 실패한다.
- 스크립트 작업의 끝 질문은 끊긴 세션에도 커밋/롤백을 묻는다(쿼리 창의 "끊긴 세션의 쿼리 창" 같은 처리가 없음).
- 중단된 트랜잭션에도 끝 질문이 커밋을 선택지로 보인다(안 (b), 이번에 하지 않음).
- SQL Server에서 결과를 읽는 중에 난 오류(`SELECT 1/0`)를 쿼리 관리자가 OK로 기록한다(확인 중 발견, 고치지 않음).

## 커밋 방식 전환

SWT 대조 B-S18(영역 A-C5의 자동 커밋 부분): 열린 세션의 자동 커밋 / 수동 커밋을 연결을 고치지 않고 바꾼다.

### 사용자 결정 (2026-11-08)

- Query 메뉴와 SQL Editor 도구 막대에 둔다. 상태 줄에는 두지 않는다(B-S18a, swing-frontend.md "자동 커밋 상태"의 2026-11-07 결정). 상태 줄은 방식을 보이기만 하고, 누르면 예전처럼 연결 설정의 Auto-commit으로 안내한다.
- 수동 → 자동에서 열린 트랜잭션이 있으면 커밋 / 롤백 / 취소를 묻고 취소가 기본이다. 자동 → 수동은 묻지 않는다. 실행 중에는 바꾸지 않는다.

### 자리와 모양

- Query 메뉴: Commit, Roll Back, Transaction Log… 아래의 확인 표시 항목 **Auto-Commit**(한국어 "자동 커밋"). 자동 커밋이면 표시가 켜져 있다. 글자가 바뀌지 않는 확인 항목이라 "켜짐 = 자동 커밋"이 헷갈리지 않는다.
- SQL Editor 도구 막대: Roll Back 단추 뒤에 상태 줄과 같은 점(자동 커밋 초록, 수동 커밋 빨강)과 지금 방식의 글자("자동 커밋"/"수동 커밋") 단추. 누르면 다른 방식으로 바꾼다. Swing 아이콘 팩에 SWT의 트랜잭션 방식 아이콘(`TXN_COMMIT_AUTO`/`MANUAL`)에 해당하는 것이 없어 상태 줄의 점을 썼다. 글자가 지금 방식을 말하므로 눌림 상태(토글 단추)는 쓰지 않는다. 쿼리 창이 없거나 연결되지 않았으면 "커밋 방식"으로 꺼진다.
- 메뉴 항목은 `MainFrame.commitModeAction`, 도구 막대 단추는 막대마다의 사본이다(2026-11-23 앱 변경 #175, swing-frontend.md "쿼리 창을 별도 창으로"의 "도구 막대는 자기 창의 상태"). 도구 설명은 지금 방식과 누르면 무엇이 되는지, 세션을 함께 쓰면 그 창들에도 적용된다는 것을 말한다(`CommitModeSwitch.describe`). 메뉴는 활성 쿼리 창, 막대는 자기 창의 쿼리 창을 말하므로 도구 설명은 어느 창인지 이름 붙이지 않고 "쿼리 창의 세션"이라 한다(2026-11-25 앱 변경 #186: 전에는 "활성 쿼리 창의 세션"이라 활성이 아닌 별도 창이나 메인 창의 막대에서 틀렸다).
- 켜짐(`SqlEditorPanel.canSwitchCommitMode`): 상태 줄이 방식을 보이고(연결됨), 그 창이 실행·예상 계획·결과 저장 중이 아니고, 열린 트랜잭션에서 문장이 실행 중이 아니고, 전환 중이 아닐 때. 상태 줄이 보이는 방식이 바뀌면(`showAutoCommit`) 메인 창에 알려 메뉴와 단추가 따라온다(스마트 커밋이 되돌린 경우, 연결 설정의 Auto-commit을 열린 세션에 적용한 경우도).

### 동작 (`CommitModeSwitch.switchMode`)

1. 대상은 그 창의 실행 문맥이다(`getExecutionContext`: 창의 자기 세션, 또는 주 문맥). 연결 설정의 기본값(`bootstrap.autocommit`)은 바꾸지 않는다. 그래서 다시 연결하면 설정의 방식으로 돌아가고, 그동안 상태 줄 도구 설명에 "연결 설정은 지금 …입니다. 다시 연결하면 적용됩니다"가 나온다. 무효화·다시 연결은 문맥의 지금 방식을 이어받는다(`JDBCExecutionContext.invalidateContext`가 `autoCommit`을 넘김).
2. 수동 → 자동이고 세션에 커밋하지 않은 문장이 있으면(상태 줄의 열린 트랜잭션 `QMTransactionState.isOpen`, 또는 데이터를 바꾼 실행 `QMUtils.isTransactionActive`) **커밋하고 바꾸기 / 롤백하고 바꾸기 / 취소**(취소 기본)를 묻는다. JDBC `setAutoCommit(true)`가 열린 트랜잭션을 묻지 않고 커밋하기 때문이다. 상태 줄이 열린 트랜잭션을 보이는 기준과 같다: 2026-11-08부터 DB가 쥔 것이 있다고 답할 때다
  (SELECT … FOR UPDATE의 잠금, PostgreSQL·MySQL SELECT의 테이블 잠금은 묻고, SQL Server의 쥔 것 없는 SELECT는 묻지 않는다, [idle-transactions.md](idle-transactions.md) "트랜잭션 상태").
3. 창이 세션을 함께 쓰면(쿼리 창마다 별도 연결이 꺼졌거나 "단일 연결") "PG test의 쿼리 창들이 한 세션을 함께 씁니다(SQLQuery1.sql, SQLQuery2.sql). 커밋 방식이 그 창 모두에서 바뀝니다"를 알린다. 열린 트랜잭션 질문이 있으면 그 질문에 넣고, 없으면 **…으로 바꾸기 / 취소**(취소 기본)로 묻는다. 자기 세션이면 자동 → 수동은 묻지 않는다.
4. 진행 대화상자(`ProgressDialog.runTask`)의 작업 스레드에서 다시 확인한다: 그 세션에서 문장이나 `DataSourceJob`이 돌고 있으면 아무것도 하지 않고 "세션에서 문장이 실행 중입니다…"를 알린다. 질문 뒤 트랜잭션이 바뀌었거나(시작 시각) 묻지 않았는데 트랜잭션이 생겼으면(함께 쓰는 다른 창) "질문한 뒤 세션의 트랜잭션이 바뀌었습니다… 커밋, 롤백, 전환 모두 하지 않았습니다"를 알린다.
5. 답에 따라 UTIL 세션으로 `IdleTransactionMonitor.commitOrRollback`을 먼저 하고 `DBCTransactionManager.setAutoCommit`을 부른다. 실패하면 오류 대화상자(창과 연결 이름, 원인). 끝나면 창이 실제 방식을 다시 읽는다. 함께 쓰는 다른 창은 1초마다의 쿼리 관리자 상태 읽기가 방식 변화를 보고 다시 읽는다(`refreshOpenTransaction`).

### 실패한 전환 (2026-12-26, 작업 748)

원인 둘:

- `JDBCExecutionContext.setAutoCommit`은 드라이버의 호출이 실패해도 요청한 방식을 쿼리 관리자에 기록했다. 문맥(도구 막대, 상태 줄의 방식)은 전의 방식이고 기록(열린 트랜잭션, 스마트 커밋의
  판단)은 새 방식이 되었다. 드라이버와 관계없이 모든 DB에서 같다.
- 번들 SQLite 드라이버는 자기 방식 표시를 먼저 바꾸고 `begin;`이나 `commit;`을 보낸다. `BEGIN`으로 연 트랜잭션이 있으면 `begin;`이 실패하고 드라이버만 수동 커밋이 된다. 화면은 자동 커밋인데
  뒤의 변경이 저장되지 않고 남았다.

이제:

- 기록에는 드라이버가 답한 방식(`getAutoCommit`)만 쓴다(`commitModeSwitched`). 실패한 뒤에도 드라이버에 물어, 방식이 그대로면 아무것도 기록하지 않고 바뀌었으면 문맥과 기록을 함께 바꾼다.
  답할 수 없으면(끊긴 연결) 전의 방식을 둔다. 앱이 자기 일을 위해 바꾼 방식을 되돌리는 때는 다르다(아래 "연결이 끊긴 세션의 커밋 방식").
- 자동 커밋으로 바꾸는 호출은 커밋을 겸한다. 실패하고 수동 커밋으로 남으면 트랜잭션이 아직 있는지 DB에 묻는다(`QMUtils.handleTransactionEndFailure`).
- SQLite(`JDBCTransactionRestore`): 수동 커밋으로 바꾸기 전에 `BEGIN`을 보내 열린 트랜잭션이 있는지 본다. 있으면 드라이버를 건드리지 않고 "세션에 열린 트랜잭션이 있습니다…"로 거절한다.
  없으면 방금 연 빈 트랜잭션을 `COMMIT`으로 닫고 바꾼다. 자동 커밋으로 바꾸다 실패하면 드라이버를 수동 커밋으로 되돌린다. 어느 쪽도 사용자의 트랜잭션을 커밋하거나 롤백하지 않는다.
- 커밋 방식과 격리 수준을 바꾸지 못했다는 대화상자는 이유를 본문에도 보인다(`CommitModeSwitch.change`). 전에는 접힌 "자세히"에만 있었다.

SQLite에서 거절하고, 트랜잭션을 쥔 채 수동 커밋으로 넘기지 않은 이유: 자동 커밋 세션을 잠시 수동으로 바꿨다가 커밋하는 기능이 있다. 넘기면 그 커밋이 사용자가 `BEGIN`으로 연
트랜잭션까지 저장한다. 결과 표 저장처럼 그 트랜잭션 안에서 할 수 있는 기능은 바꾸기 전에 묻고 바꾸지 않는다(아래 "자동 커밋에서 BEGIN으로 연 트랜잭션과 기능").

확인(실제 앱, 고치기 전 → 뒤. 방식은 드라이버 / 문맥 / 기록 / 도구 막대 순):

| 상황 | 고치기 전 | 고친 뒤 |
| --- | --- | --- |
| SQLite, 자동 커밋에서 `BEGIN`; `UPDATE`; 도구 막대로 수동 커밋 | 오류, 수동 / 자동 / 수동 / 자동 | 이유를 보이며 거절, 넷 모두 자동. 트랜잭션은 열린 채이고 다음 `UPDATE`와 메뉴의 커밋이 함께 저장 |
| SQLite, 위에서 커밋한 뒤 다시 수동 커밋, 자동 커밋 | 드라이버만 수동이라 저장되지 않는 변경이 생김 | 넷이 함께 바뀜 |
| SQLite, 수동 커밋에서 지연 외래 키를 어긴 채 자동 커밋으로 | 자동 / 수동 / 자동 / 수동, 열린 트랜잭션 목록이 비고 메뉴의 커밋도 끝내지 못함 | 넷 모두 수동, 목록에 보임. 어긴 행을 지우고 메뉴로 커밋하면 저장 |
| PostgreSQL, 같은 상황(서버가 롤백) | 수동 / 수동 / 자동 / 수동 | 넷 모두 수동, 열린 트랜잭션 없음 |
| 끊긴 연결에서 수동 커밋으로(SQLite, PostgreSQL, SQL Server, MariaDB) | 문맥과 도구 막대는 자동, 기록은 수동 | 셋 모두 자동(드라이버는 답하지 못함) |
| 열린 `BEGIN`이 있을 때 수동 커밋으로(PostgreSQL, SQL Server, MariaDB) | 트랜잭션을 쥔 채 넷 모두 수동 | 같음 |
| 수동 커밋에서 자동 커밋으로 바꿀 때의 질문(네 DB) | 커밋 / 롤백 / 취소 | 같음 |

### 연결이 끊긴 세션의 커밋 방식 (2026-12-27, 작업 802)

원인: 앱의 몇 기능은 자기 일을 하는 동안 세션의 커밋 방식을 바꾸고 끝에 되돌린다. 그 사이 연결이 끊기면 되돌리는 `setAutoCommit`이 실패하거나, 그 앞의 롤백이 실패해 부르지 않는다.
문맥(`JDBCExecutionContext`)은 기억하는 방식으로 다시 연결하므로 새 세션이 앱이 바꾼 방식으로 열렸다. 자동 커밋을 쓰던 사용자의 다음 변경은 커밋되지 않고 남고, 수동 커밋을 쓰던
사용자의 스크립트(자동 커밋으로 실행하는 작업) 뒤에는 다음 변경이 묻지 않고 커밋되었다.

이제(`DBCTransactionManager`):

- `restoreAutoCommit`: 앱이 바꾼 방식을 되돌린다. 세션이 없으면 실패하지 않고 다음에 여는 세션의 방식을 정한다. 열린 트랜잭션이 있으면 자동 커밋으로 되돌리는 것이 곧 커밋이므로(자동 커밋을 끄고
  실행한 스크립트), 그때 끊기면 다음 세션의 방식을 정하고도 실패로 알린다.
- `restoreLostSessionMode`: 세션이 없을 때만 다음 세션의 방식을 정하고 참을 돌려준다. 롤백이 실패한 뒤에는 이것만 부른다(결과 표 저장, 내보내기와 넣기, 개체 변경의 저장). 세션이 살아 있으면 자동 커밋으로 바꾸는 호출이 롤백하지 못한 문장을
  커밋하기 때문에 앱이 바꾼 방식을 그대로 둔다.
- 개체 변경의 저장은 롤백이 실패해 세션이 수동 커밋으로 남으면 오류 앞에 그것을 말한다(`ModelMessages.error_save_manual_commit`, 작업 803). 앱의 내부 DB가 쓰는 `JDBCTransaction`도 롤백이 실패하면 자동 커밋으로
  바꾸지 않는다(작업 803, 코드로 확인).
- 세션이 없다는 것은 드라이버가 닫았다고 답하거나(`isClosed`) 다시 연결하지 못해 연결이 없는 때다. 오류의 종류로 가르지 않는다. 살아 있는 세션을 없다고 보면 위의 커밋이 일어난다.
- 끊긴 세션의 트랜잭션이 쿼리 관리자에 열린 것으로 남았으면 방식을 바꾸기 전에 끝낸다(`TransactionRecoveryGuard.discardLostTransaction`). 기록은 방식이 바뀔 때 열린 트랜잭션을 커밋된 것으로 적는다.
- 방식이 이미 같으면 아무것도 바꾸지 않는다. 격리 수준이 남고, 사용자의 잃은 트랜잭션은 다시 연결할 때 알린다.
- `setAutoCommit`도 세션이 이미 없고 열린 것으로 기록된 트랜잭션이 없으면 다음 세션의 방식만 정한다. 실패하면 방식을 바꾸고 시작하는 기능(결과 표 저장, 스크립트)이 첫 문장까지 가지 못하는데, 끊긴
  것을 알고 다시 연결하는 것은 그 문장이다. 저장은 다시 연결한 뒤 자동으로 다시 보내지 않으므로 사용자가 한 번 더 저장한다. 도구 막대로 바꾼 방식도 다음 세션에 쓴다.
- 살아 있는 줄 알고 바꾸다 연결이 끊긴 것을 안 때는 전과 같이 실패하고 전의 방식을 둔다.

| 기능 | 바꾸는 방향 |
| --- | --- |
| 결과 표 저장(`ResultSetEditPersister`) | 자동 → 수동 |
| 새 연결 없는 내보내기(`DatabaseTransferProducer`, LOB에 트랜잭션이 필요한 PostgreSQL·Derby)와 넣기(`DatabaseTransferConsumer`) | 자동 → 수동, 넣기의 "트랜잭션 사용"을 끄면 수동 → 자동 |
| 개체 변경의 저장(`AbstractCommandContext`), 트랜잭션 밖에서 해야 하는 동작(`SQLDatabasePersistActionAtomic`) | 자동 → 수동, 수동 → 자동 |
| SQL 스크립트 작업과 실행(`SQLScriptProcessor`, `SQLQueryExecuteJob`) | 둘 다, 수동 → 자동 |
| 일반 드라이버의 카탈로그 바꾸기(`GenericExecutionContext`) | 수동 → 자동 |

바꾸지 않은 것: 실행 계획, 에이전트의 SQL, SQL Server 백업·복원은 드라이버의 방식만 바꿔 문맥이 사용자의 방식을 기억한다. 영향받는 행 미리 보기와 되돌리기 스크립트는 방식을 바꾸지 않는다.
관리 작업, 데이터 검색, 확장 이벤트 추적은 자기 연결을 쓰고 닫는다. 스마트 커밋이 수동으로 바꾼 세션은 끊긴 뒤 다음 커밋이나 롤백까지 수동으로 남는다.

확인(실제 앱, 앱과 서버 사이의 시험용 중계로 끊음. PostgreSQL·MariaDB·SQL Server. 끊긴 뒤 다시 연 세션의 방식, 고치기 전 → 뒤):

| 상황 | 고치기 전 | 고친 뒤 |
| --- | --- | --- |
| 자동 커밋, 결과 표 저장의 커밋에서 끊김(보내기 전, 답이 오기 전) | 수동 | 자동. "세션이 수동 커밋 모드입니다"도 나오지 않음 |
| 자동 커밋, 결과 표 저장의 `UPDATE`에서 끊김 | PostgreSQL 자동, MariaDB·SQL Server 수동 | 자동 |
| 결과 표 저장의 롤백 실패, 세션은 살아 있음(주입) | 수동, 열린 트랜잭션과 글이 보임 | 같음 |
| 개체 변경 저장의 롤백 실패, 세션은 살아 있음(주입) | 자동. 바꾸면서 남은 문장이 커밋됨 | 수동 |
| 자동 커밋, 자동 커밋을 끄고 실행한 스크립트 끝의 커밋에서 끊김 | 수동, 실패로 알림 | 자동, 실패로 알림 |
| 수동 커밋, 저장하고 커밋에서 끊김 | 수동 | 같음 |
| 자동 커밋, 새 연결 없는 내보내기의 행 수 세기·읽기에서 끊김(PostgreSQL). 다시 읽어 성공함 | 수동 | 자동 |
| 자동 커밋, 넣기에서 끊김(넣기의 끝 코드를 직접 부름) | 수동 | 자동 |
| 자동 커밋, 개체 변경의 저장에서 끊김(명령 문맥을 직접 부름, PostgreSQL·MariaDB) | 수동. 오류는 "연결이 닫혔다"뿐 | 자동. 끊긴 오류가 그대로 보임 |
| 수동 커밋, 자동 커밋으로 실행하는 스크립트에서 끊김(자동 복구를 끔) | 자동 | 수동 |
| 위의 끊긴 저장 뒤 그대로 다시 저장 | 첫 번째는 다시 연결만 하고 두 번째는 수동 커밋의 트랜잭션에 | 첫 번째는 다시 연결만 하고 두 번째는 저장됨 |

### 스마트 커밋, 상태 줄과의 관계

- 스마트 커밋이 수동 커밋으로 바꾼 세션을 여기서 자동 커밋으로 바꾸면(같은 질문을 거침), 모델의 `handleTransactionAutocommit`으로 스마트 커밋의 되돌릴 목록에서 빠진다. 여기서 수동 커밋으로 바꾼 세션은 스마트 커밋이 바꾼 것이 아니어서 커밋·롤백 뒤에도 수동 커밋으로 남는다(사용자가 고른 방식).
- 연결 편집의 Auto-commit 저장(`AutoCommitApplier`)은 지금처럼 열린 세션을 설정 값으로 맞춘다. 여기서 바꾼 세션도 그때 설정 값으로 돌아가고, 열린 트랜잭션이 있으면 그쪽 질문이 묻는다.

### SWT와 다른 점

- SWT `DataSourceAutoCommitHandler`(도구 막대 토글)와 `DataSourceTransactionModeContributor`(Database > Transaction Mode의 Auto-Commit / Manual Commit 라디오)는 활성 편집기의 문맥에 바로 `setAutoCommit`을 불렀다. 열린 트랜잭션을 묻지 않아 수동 → 자동에서 JDBC가 커밋했다. Chromite는 묻는다.
- SWT는 실행 중에도 단추가 켜져 있었다(작업으로 바꿈). Chromite는 끄고, 작업에서도 다시 확인한다.
- SWT는 권한(`PERMISSION_PROJECT_ADMIN`/`DATABASE_DEVELOPER`)을 확인했다. CE 데스크톱에서는 늘 허용이라 옮기지 않았다.
- SWT 메뉴는 수동 커밋 항목에 격리 수준 이름을 붙이고 격리 수준과 스마트 커밋 항목을 함께 두었다. 격리 수준은 Query > Isolation Level(아래 "격리 수준 바꾸기"), 스마트 커밋은 Options > Connection Types에 있다.

### 확인 (2026-11-08)

이 브랜치의 제품 빌드를 복사해 자기 작업 공간·데이터 폴더(`CHROMITE_DATA`)로 실행하고 프로세스 안에서 Swing API로 누르는 스크립트(OS 입력 없음)로 확인했다.
연결은 수동 커밋(`bootstrap.autocommit = false`), 전용 DB `chr_commit_toggle`의 `ct_test`(PostgreSQL·SQL Server), Oracle은 `SYSTEM.CHR_CT_TEST`(행 1~10, `orig`).
행 값과 열린 트랜잭션은 다른 세션(`docker exec … psql` / `sqlcmd` / `sqlplus`)에서 읽었다.

| 확인 (한국어, 창마다 세션) | PostgreSQL 17 | SQL Server 2022 | Oracle 23 Free |
|---|---|---|---|
| 처음: 메뉴 "자동 커밋" 표시 꺼짐, 단추 "● 수동 커밋", 연결 전에는 "커밋 방식" 꺼짐 | 예 | 예 | 예 |
| A: UPDATE id 1 → 전환 → 질문 → 취소 | 수동 그대로, 트랜잭션 그대로(`idle in transaction`, xid 있음), id 1 `orig` | 그대로(SPID 54 `open_transaction_count` 1, `READPAST`로 id 1 빠짐) | 그대로(`v$transaction`에 SID 61), id 1 `orig` |
| 다시 전환 → 롤백하고 바꾸기 | 자동, id 1 `orig`, 트랜잭션 없음 | 같음 | 같음 |
| 같은 연결의 창 B(자기 세션) | 수동 그대로 | 수동 그대로 | 수동 그대로 |
| 도구 막대 단추로 자동 → 수동 | 질문 없음, 수동 | 같음 | 같음 |
| UPDATE id 2 → 단추 → 커밋하고 바꾸기 | 자동, id 2 바뀜 | 같음 | 같음 |
| 자동 커밋에서 UPDATE id 3 | 바로 커밋(열린 트랜잭션 칸 없음, 밖에서 바뀜) | 같음 | 같음 |
| 실행 중(`pg_sleep(8)`, `WAITFOR`, `DBMS_SESSION.SLEEP`) | 메뉴·단추 꺼짐, 메뉴를 눌러도 바뀌지 않음, 끝나면 켜짐 | 같음 | 같음 |

| 확인 (영어, `-nl en`) | 결과 |
|---|---|
| PostgreSQL, 세션을 함께 쓰는 설정(`database.editor.separate.connection = NEVER`): UPDATE 뒤 전환 | 질문에 "The query windows of PG test share one session (SQLQuery1.sql, SQLQuery2.sql)…"가 들어감. Cancel → 그대로(`idle in transaction`), Roll Back and Switch → 두 창 모두 자동, id 1 `orig` |
| 함께 쓰는 세션의 자동 → 수동 | "Switch to Manual Commit / Cancel"(Cancel 기본). Cancel → 자동 그대로, Switch → 두 창 모두 수동 |
| SQL Server: UPDATE id 4 → Commit and Switch, 다시 수동 | id 4 `EN-committed`, 열린 트랜잭션 0, 수동으로 바꿀 때 질문 없음 |
| Oracle: UPDATE id 4 → Roll Back and Switch, 메뉴로 다시 수동 | id 4 `orig`, `v$transaction` 0 |

전환 뒤에도 작업 공간의 `data-sources.json`의 세 연결은 `"autocommit": false` 그대로였다(연결의 기본값을 바꾸지 않음). 확인한 뒤 확인용 DB와 표를 지웠다.

## 격리 수준 바꾸기 (2026-12-15, 앱 변경 392, 결정 D1, B-S19)

열린 쿼리 창 세션의 트랜잭션 격리 수준을 연결을 고치지 않고 바꾼다. 커밋 방식 전환과 같은 질문과 같은 경로를 쓴다.

### 자리와 모양

- Query 메뉴: Auto-Commit 바로 아래 하위 메뉴 **Isolation Level**(한국어 "격리 수준"). 메뉴를 열 때 활성 쿼리 창 DB가 지원한다고 알린 수준을
  라디오 항목으로 채우고(`MainFrame.fillIsolationMenu`), 세션의 지금 수준에 표시가 붙는다. "없음"은 고를 수준이 아니라 빼고, 연결 설정 화면의 격리
  수준 목록과 같은 기준이다(`DBPDataSourceInfo.getSupportedTransactionsIsolation`, 켜진 수준만).
  - PostgreSQL·SQL Server·MariaDB: Read uncommitted, Read committed, Repeatable read, Serializable. Oracle: Read committed, Serializable.
- 켜짐은 Auto-Commit과 같다(`SqlEditorPanel.canSwitchCommitMode`: 연결됨, 그 창이 실행·계획·저장 중이 아님). 연결 전이나 실행 중에는 꺼진다.
- 도구 설명은 "쿼리 창 세션의 트랜잭션 격리 수준입니다. 연결 설정은 바뀌지 않습니다."다.
- 수동 커밋 세션이 아직 수준을 읽지 않았으면 모델이 드라이버에서 비동기로 읽는다. 그 사이 처음 연 메뉴에는 표시가 없을 수 있다.
  자동 커밋 세션은 모델이 수준을 기억하지 않아(`JDBCExecutionContext.setAutoCommit(true)`가 지움) 여기서 바꾸기 전에는 표시가 없다.
- 도구 막대와 상태 줄에는 두지 않았다. SWT는 도구 막대의 커밋 방식 드롭다운에도 두었지만, Swing 도구 막대의 커밋 방식 단추는 글자 단추라 하위 목록이 없다.

### 동작 (`CommitModeSwitch.switchIsolation`)

1. 대상은 그 창의 실행 문맥이다(창의 자기 세션, 또는 창들이 함께 쓰는 주 문맥). 다른 창의 자기 세션과 연결 설정의 기본 격리 수준
   (`bootstrap.defaultTransactionIsolation`)은 바꾸지 않는다. 그래서 다시 연결하면 연결 설정(없으면 드라이버 기본값)의 수준으로 돌아간다.
2. 세션에 열린 트랜잭션이 있으면(커밋 방식 전환과 같은 기준) **커밋하고 바꾸기 / 롤백하고 바꾸기 / 취소**(취소 기본)를 묻는다. 트랜잭션 안에서
   격리 수준을 바꾸면 드라이버마다 결과가 달라서(오류, 다음 트랜잭션부터 적용, 커밋) 먼저 끝낸다. 열린 트랜잭션이 없으면 묻지 않는다.
3. 창들이 세션을 함께 쓰면 "PGW의 쿼리 창들이 한 세션을 함께 씁니다(…). 격리 수준이 그 창 모두에서 …(으)로 바뀝니다"를 알린다. 열린 트랜잭션 질문에
   넣거나, 없으면 **바꾸기 / 취소**(취소 기본)로 묻는다.
4. 진행 대화상자의 작업 스레드에서 다시 확인하고(실행 중이면, 질문 뒤 트랜잭션이 바뀌었으면 아무것도 하지 않음), 답에 따라 UTIL 세션으로 커밋·롤백을 먼저
   한 뒤 `DBCTransactionManager.setTransactionIsolation`을 부른다. 실패하면 오류 대화상자. 공용 부분은 `CommitModeSwitch.change`다.

### SWT와 다른 점

- SWT `DataSourceTransactionModeContributor`(Database > Transaction Mode와 도구 막대 드롭다운의 격리 수준 라디오, 기준 커밋 `263b8ddb45`)는 활성 편집기의
  문맥에 `setTransactionIsolation`을 바로 불렀다. 열린 트랜잭션을 묻지 않았다. Chromite는 묻는다.
- SWT는 같은 명령에서 연결의 기본 격리 수준도 저장했다(`getBootstrap().setDefaultTransactionIsolation`, `persistConfiguration`). Chromite는 세션만 바꾼다.
  커밋 방식 전환과 같은 기준이고(연결 설정의 기본값은 그대로), 기본값은 연결 설정 화면에 있다.

### 확인 (2026-12-15)

제품 빌드를 자기 작업 공간·설정·데이터 폴더로 실행하고, 프로세스 안에서 Swing 객체를 누르는 스크립트(OS 입력 없음, 150%)로 확인했다. 연결은 수동 커밋, 시험
개체는 DB `chr_392`의 표 `chr_392_t`(Oracle은 `CHR_392_T`). 서버 쪽 값은 다른 세션에서 읽었다. 확인 뒤 시험 개체를 지웠다.

| 확인 (한국어, 창마다 세션) | PostgreSQL 17 | SQL Server 2022 | MariaDB 11 | Oracle 23 Free |
|---|---|---|---|---|
| 연결 전 | 꺼짐 | - | - | - |
| 목록과 표시 | 네 수준, 커밋된 읽기 ● | 네 수준, 커밋된 읽기 ● | 네 수준, 반복 읽기 | 두 수준, 커밋된 읽기 ● |
| 열린 트랜잭션 없이 바꾸기 | 질문 없음, JDBC 8 | 질문 없음, `dm_exec_sessions` 3(반복 읽기) | 질문 없음, JDBC 8 | 질문 없음, JDBC 8 |
| UPDATE 뒤 바꾸기 → 취소 | 그대로, 트랜잭션 열림, 행 그대로 | 그대로(서버 수준 3, `open_transaction_count` 1) | 그대로 | 그대로(`v$transaction` ACTIVE, 직렬화 표시) |
| 롤백하고 바꾸기 | 롤백, 새 수준 | 롤백, 서버 수준 4(직렬화) | 롤백, 새 수준 | 롤백, 새 수준 |
| UPDATE 뒤 커밋하고 바꾸기 | 커밋(밖에서 바뀜), 새 수준 | 같음 | 같음 | 같음 |
| 실행 중(`pg_sleep(6)`) | 메뉴 꺼짐, 끝나면 켜짐 | - | - | - |
| 같은 연결의 다른 창 | 그대로(드라이버 기본값) | - | - | - |
| 다시 연결 뒤 | 드라이버 기본값(커밋된 읽기), 연결 설정은 비어 있는 그대로 | 같음(영어) | - | - |

- PostgreSQL의 수동 커밋 SELECT는 테이블 잠금을 쥐어 열린 트랜잭션으로 보이므로 SELECT 뒤에도 묻는다.
- 영어(`-nl en`): SQL Server·Oracle·MariaDB 목록과 질문, PostgreSQL 세션을 함께 쓰는 설정(`database.editor.separate.connection = NEVER`)에서 "The query windows
  of PGW share one session (SQLQuery2.sql, SQLQuery3.sql)…" 질문, Cancel은 그대로, Change는 두 창 모두 Serializable, UPDATE 뒤 Roll Back and Switch는 두 창 모두
  Read committed이고 행 그대로.
- 작업 공간의 `data-sources.json`에는 격리 수준이 저장되지 않았다(네 연결 모두 기본값 없음).

## 커밋·롤백 뒤 알림 (2026-12-15, 앱 변경 392, 결정 D4)

고른 커밋이나 롤백이 트랜잭션을 끝내면 오른쪽 아래 정보 알림을 띄운다. 제목은 "커밋함" / "롤백함", 본문은 "PGW의 쿼리 창 SQLQuery1.sql: 문장 1개, 2초"
(문맥 이름, 트랜잭션의 문장 수, 걸린 시간). 새 대화상자는 없다.

- 경로: `SwingIdleTransactionService.endTransactionAndReport`가 끝낸 뒤 `showTransactionEnded`를 부른다. 그래서 Query > Commit / Roll Back(메뉴, 도구 막대,
  단축키), 상태 줄 메뉴, 유휴 알림의 답, 열린 트랜잭션 목록, 결과 표의 실패한 저장 뒤 롤백이 모두 알린다. 끝내기 전의 상태(`QMUtils.getTransactionState`)를
  읽어 둔다. 아무것도 하지 않았거나 실패하면 알리지 않는다.
- 알리지 않는 것: 입력한 `COMMIT`·`ROLLBACK` 문장(결과 창에 결과가 있음), 커밋 방식·격리 수준을 바꾸기 전의 커밋·롤백(답한 질문이 곧 알림).
- 설정: Options > Notifications의 **Notify after Commit and Roll Back**(한국어 "커밋·롤백 뒤 알림", 키 `transaction.show.notifications`, 기본 켬, SWT와 같은
  키와 기본값). 정보 알림 표시를 끄면 이 줄도 꺼지고 알림도 나오지 않는다(`NotificationToast.show`의 정보 알림 규칙).
- SWT `DataSourceCommitHandler`/`DataSourceRollbackHandler`는 "Transaction has been committed/rolled back" 알림에 문장 수와 시간을 적었다.
  문구를 짧게 하고 기존 알림 모양을 따랐다.
- 확인: PostgreSQL·SQL Server·MariaDB·Oracle에서 한국어와 영어로 Query > Commit / Roll Back 뒤 알림이 한 번 나옴. 설정을 끄면(Options 줄을 눌러 저장됨) 커밋 뒤
  알림이 나오지 않음. 세션을 함께 쓰는 창은 본문에 창들을 모두 적는다("query window SQLQuery2.sql, SQLQuery3.sql on PGW").

## 문장 시간 제한 (2026-12-15, 앱 변경 392, 결정 D3)

쿼리 창 실행의 문장마다 시간 제한을 둔다. Options > Query Execution의 오류 묶음에 **Statement timeout (seconds)**(한국어 "문장 시간 제한(초)", 키
`statement.timeout`, 기본 0 = 제한 없음, SWT와 같은 키). 연결별 값도 둘 수 있다(연결 설정의 설정 덮어쓰기).

- 읽는 곳: `SqlEditorPanel.QueryHandler.getStatementTimeout`이 연결의 설정 저장소에서 읽는다. 모델 실행 작업(`SQLQueryExecuteJob`)이 이미 그 값을
  `DBCStatement.setStatementTimeout`(JDBC `setQueryTimeout`)으로 넘기고 있었고, Swing 실행 처리기만 읽지 않았다(기본 0).
- 시간 제한에 걸린 문장은 다른 오류와 같다. 열린 트랜잭션은 그대로 두고(오류 처리는 트랜잭션을 끝내지 않음), 상태 줄이 계속 보인다. 서버가 스스로
  트랜잭션을 중단하는 DB(PostgreSQL)는 서버 쪽에서 중단된 채 열려 있고, 사용자가 Roll Back으로 끝낸다.

| DB (한국어 3초, MariaDB는 영어 2초도) | 10초 대기 | 결과 | 트랜잭션 |
|---|---|---|---|
| PostgreSQL 17 (`pg_sleep(10)`) | 3.5초에 끝남 | `57014 canceling statement due to user request` | 그대로(`idle in transaction (aborted)`), 앞의 UPDATE는 Roll Back 뒤 원래 값 |
| SQL Server 2022 (`WAITFOR DELAY`) | 3.5초에 끝남 | 오류 | 그대로(`open_transaction_count` 1, 앞의 UPDATE 커밋되지 않음) |
| MariaDB 11 (`SELECT SLEEP(10)`) | 3.2초(영어 2.2초)에 끝남 | 오류 | 그대로(`innodb_trx` 1행 변경) |
| Oracle 23 Free (`DBMS_SESSION.SLEEP(10)`) | 10.5초에 끝남 | `ORA-01013` 사용자 취소 요청 | 그대로(`v$transaction` ACTIVE) |

Oracle은 3초에 취소 요청을 받았지만 `DBMS_SESSION.SLEEP`이 끝날 때까지 돌아오지 않았다(드라이버의 취소가 그 호출을 끊지 못함). 오류는 시간 제한의
오류다.

## COMMIT/ROLLBACK 문장 (2026-12-06, 앱 변경 270, `chromite/query-manager-records`)

### 문제

수동 커밋에서 쿼리 창에 `ROLLBACK`(또는 `COMMIT`)을 입력해 실행하면 쿼리 관리자에 트랜잭션 끝이 두 행(서로 다른 트랜잭션 번호)으로 남았다. 도구 막대의 Commit·Roll Back은
한 행이었다. 확인하다가 더 큰 문제를 찾았다: 연결 종류가 실행 확인을 묻는 것(Production)일 때 입력한 `COMMIT`에 "아니오"로 답하면 문장은 서버에 가지 않는데
앞의 INSERT가 커밋되었다(다른 세션이 `LOCK_TIMEOUT 2000`으로 바로 1행을 읽음). 묻지 않은 커밋이다.

### 근본 원인

`SQLQueryExecuteJob`이 수동 커밋의 COMMIT/ROLLBACK 문장 뒤에 트랜잭션 관리자로 끝내는 `handleTransactionStatements`를 두 곳에서 불렀다.

- `executeSingleElement`(지금 `SQLQueryExecuteJob.java:713`): 문장이 서버에서 성공한 뒤(`SQLQueryRecovery.execute` 다음).
- `run`의 문장 반복(고치기 전 `:308`–`:313`, `executeSingleQuery` 바로 뒤): 결과와 관계없이. 실패한 문장, 중지한 문장, 실행 확인·매개변수 창에서 거절해 보내지
  않은 문장 뒤에도 불렀다.

둘 다 upstream `SQLQueryJob`에서 왔다. 한 번 성공한 문장에는 둘 다 불려 JDBC `commit()`/`rollback()`이 두 번 가고(`JDBCExecutionContext.commit`·`rollback`이
매번 쿼리 관리자에 끝을 알림) 두 행이 되었다. 두 번째 끝은 새로 열린 빈 트랜잭션을 끝내므로 서버 상태는 같았다.

### 고친 것

`run` 반복의 호출을 지웠다. 문장이 성공한 뒤의 호출 하나만 남는다(`handleTransactionStatements` Javadoc에 이유). 트랜잭션 상태를 되돌리는 때는 바꾸지 않았다:
성공한 COMMIT/ROLLBACK 문장 뒤 같은 자리에서 한 번 끝낸다. 실패·중지·거절한 문장 뒤에는 이제 아무것도 끝내지 않는다(트랜잭션 안전 규칙: 묻지 않고 커밋·롤백하지 않음).

### 확인 (2026-12-06, 시험 VM, 스크래치 작업 공간, 수동 커밋, 표 `chr_269_t`)

쿼리 관리자 기록(앱 안 시험 드라이버가 실행 끝·트랜잭션 끝 사건을 받아 적음)과 상태(열린 트랜잭션 표시 `QMUtils.getTransactionState`, `QMTransactionTracker`,
`ExitTransactionCheck.findActive`의 목록 수):

| DB | 입력한 ROLLBACK 뒤 트랜잭션 행 (전 / 뒤) | 입력한 COMMIT 뒤 (전 / 뒤) | 도구 막대 Roll Back·Commit (전 / 뒤) |
|---|---|---|---|
| PostgreSQL 17 | 2 / 1 | 2 / 1 | 1·1 / 1·1 |
| SQL Server 2022 | 2 / 1 | 2 / 1 | 1·1 / 1·1 |
| MySQL 8.4 | 2 / 1 | 2 / 1 | 1·1 / 1·1 |
| Oracle 26ai | 2 / 1 | 2 / 1 | 1·1 / 1·1 |
| MariaDB 11.8 | 2 / 1 | 2 / 1 | 1·1 / 1·1 |

- 상태는 다섯 DB 모두 전후 같다: INSERT 뒤 OPEN, 추적기 HOLDING, 끝내기 질문 목록 1 → 끝낸 뒤 NONE, NONE, 0.
- Production(실행 확인) SQL Server, INSERT에 "예" 뒤 입력한 `COMMIT`에 "아니오": 고치기 전 커밋됨(다른 세션 1행) → 고친 뒤 트랜잭션이 열린 채 남음(OPEN, 목록 1,
  다른 세션은 `Lock request time out period exceeded`). 그 뒤 입력한 `ROLLBACK`으로 끝내고 다른 세션 0행.
- 자동 커밋으로 되돌릴 때의 트랜잭션 끝 한 행(`setAutoCommit`)은 전후 같다.
- 실패하거나 중지한 COMMIT/ROLLBACK 문장 뒤의 끝내기가 없어진 것은 코드로만 확인했다(실행해 보지 않음).

### 중첩 트랜잭션의 커밋 (2026-12-28, `chromite/nested-commit`)

SQL Server의 `COMMIT`은 `@@TRANCOUNT`를 하나만 줄인다. 트랜잭션 안에서 `BEGIN TRAN`을 하면(수동 커밋에서는 처음의 `BEGIN TRAN`도) 2가 되고, 한 번의
`COMMIT` 뒤에 바깥 트랜잭션이 남는다. 앱이 이것을 놓친 곳:

- **메뉴로 고른 커밋이 하나만 끝냄.** 수동 커밋의 저장하고 커밋과, "커밋하고 바꾸기"(커밋 방식, 격리 수준)가 트랜잭션 관리자의 커밋을 한 번만 불렀다.
  격자는 "변경 내용을 커밋했습니다"라고 했지만 행은 바깥 트랜잭션에 남아, 뒤의 Roll Back이 되돌렸다. 자동 커밋에서 입력한 `BEGIN TRAN` 뒤에 격리 수준을
  바꾸며 커밋을 고르면 아무것도 커밋되지 않았다. 자동 커밋에서는 드라이버의 `commit()`이 아무것도 보내지 않는다.
- **입력한 커밋이 둘을 끝냄.** 수동 커밋에서 `COMMIT` 문장 뒤에 앱이 드라이버의 `commit()`(`IF @@TRANCOUNT > 0 COMMIT TRAN`)을 더 불러, 사용자가 커밋하지 않은
  바깥 트랜잭션까지 묻지 않고 커밋했다.
- **SQL Server Agent의 변경이 사라짐.** 작업·일정·경고의 저장(`SQLServerAgentManager.execute`)은 자기 세션에서 `BEGIN TRANSACTION`과 `COMMIT TRANSACTION`을 보낸다.
  기본이 수동 커밋인 연결에서는 그 `BEGIN TRANSACTION`이 둘째 단계라, 적용했다고 알린 변경이 세션을 닫을 때 롤백됐다.

규칙:

| 커밋 | 끝내는 것 | 코드 |
|---|---|---|
| 앱의 명령으로 고른 커밋 | 트랜잭션 전체 | `IdleTransactionMonitor.commitOrRollback`: SQL Server에서는 트랜잭션이 없다고 답할 때까지 되풀이 |
| SQL Server Agent의 변경 | 트랜잭션 전체(그 세션에는 앱의 문장만 있음) | `WHILE @@TRANCOUNT > 0 COMMIT TRANSACTION` |
| 입력한 `COMMIT` | 그 문장이 끝낸 단계 하나 | `JDBCExecutionContext.transactionEndedByStatement`: 드라이버의 커밋을 보내지 않고 서버에 물음 |

- 커밋 뒤에 트랜잭션이 남을 수 있는 DB인지는 한곳(`JDBCTransactionProbe.commitMayLeaveTransaction`)에서 정하고 위의 두 커밋이 함께 쓴다. SQL Server만 그렇다.
  - 다른 DB는 오류 없는 커밋이 트랜잭션 전체를 끝낸다. 되풀이하지 않고 답도 기다리지 않는다. 확인 질의가 늘 실패하는 서버(Oracle에서 `DBMS_TRANSACTION`의
    실행 권한이 없을 때 등)에서도 저장하고 커밋은 커밋했다고 한다. 창들이 세션을 함께 쓰면 커밋과 확인 사이에 다른 창의 문장이 새 트랜잭션을 시작할 수 있다. 되풀이하면
    그것까지 묻지 않고 커밋한다.
  - SQL Server에서는 `commitOrRollback`이 트랜잭션이 끝났다고 답했는지 돌려준다. 저장하고 커밋은 그때만 커밋했다고 한다. 답이 없으면 한 번 더 묻고, 그래도 모르면
    "커밋이 실패한 저장하고 커밋"과 같은 글로 알린다(swing-grid-editing.md).
- 입력한 `COMMIT` 뒤의 질문은 `JDBCTransactionProbe.isOpenAfterCommit`(`SELECT @@TRANCOUNT`)이다. 다른 DB에는 묻지 않고, 보내는 것도 그대로다.
  - 0이면 커밋으로 기록한다. 서버에 끝낼 것이 없으므로 드라이버의 커밋은 보내지 않는다. 그래서 왕복 수가 전과 같고, 세션을 함께 쓰는 다른 창이 그 사이에 시작한
    트랜잭션을 커밋하지 않는다.
  - 0보다 크면 기록을 끝내지 않는다. 상태 줄, 트랜잭션 로그, 창 닫기·연결 끊기의 질문이 문장을 그대로 보인다.
  - 답이 없으면 열린 것으로 본다. 묻지 않은 커밋보다 필요 없는 질문이 낫다. 다음 문장이나 Query > Commit 뒤의 답이 바로잡는다.
  - Babelfish와 Fabric 계열에는 묻지 않는다. 트랜잭션 상태도 묻지 않는 서버라 틀린 답을 바로잡을 다음 답이 없다. 이 서버들에서는 전과 같다(시험할 서버가 없음).
- 창 없이 실행하는 것 가운데 이 알림을 쓰는 것은 예약 쿼리뿐이다. 수동 커밋 연결에서 `BEGIN TRAN` / `INSERT` / `COMMIT`을 `GO`로 나눈 예약 쿼리는 전에는 저장됐지만, 이제
  "변경한 내용이 저장되지 않았습니다…" 오류로 끝난다. 한 배치로 쓴 같은 쿼리는 전에도 그랬다. `COMMIT`을 하나 더 쓰거나 연결을 자동 커밋으로 쓰면 저장된다. SQL 스크립트
  작업, Chromite Agent의 스크립트, 접속 때 쿼리는 이 알림을 쓰지 않아 달라지지 않는다.

| SQL Server, `@@TRANCOUNT` 2 (따로 표시한 것은 다름) | 전 | 후 |
|---|---|---|
| 수동 커밋, 저장하고 커밋 → Roll Back | 1 남음, 값이 되돌아감 | 끝남, 값이 남음 |
| 수동 커밋(3), 격리 수준을 바꾸며 커밋 | 2 남음, 행 잠김 | 끝남, 행 저장 |
| 자동 커밋의 `BEGIN TRAN` 두 번, 격리 수준을 바꾸며 커밋 | 2 남음, 문장 기록은 지워짐 | 끝남, 행 저장 |
| 수동 커밋, 입력한 `COMMIT` | 0, 바깥까지 커밋 | 1, 열린 트랜잭션으로 보이고 닫을 때 물음 |
| 수동 커밋(3), 입력한 `COMMIT` 세 번 | 셋째가 오류 3902 | 셋째에서 끝남 |
| 수동 커밋(1), `INSERT` → `COMMIT` | 커밋 | 같음 |
| `COMMIT; BEGIN TRAN` 한 글 → `INSERT` → `COMMIT` | 0, 둘 다 커밋 | 1, 앞의 행만 커밋 |
| 수동 커밋, 입력한 `ROLLBACK` | 0 | 같음 |
| 기본이 수동 커밋인 연결, SQL Server Agent의 변경 | 적용했다고 알리고 사라짐 | 저장 |

시간(SSH 터널 너머의 SQL Server, 스크립트의 `INSERT`와 `COMMIT` 500쌍, 번갈아 세 번): 드라이버의 커밋을 보내는 길 90.6 / 82.0 / 101.4초, 서버에 묻는 길 89.0 / 87.9 / 90.2초.
앞의 것은 같은 앱에서 이 질문과 트랜잭션 상태 질문을 함께 끄고 쟀으므로, 고치기 전보다 느리게 잡힌 값이 아니다.
회귀 테스트는 실행하지 않았다.

### 여러 문장인 글의 COMMIT과 ROLLBACK (2026-12-26, 작업 733, `chromite/task-733-typed-rollback`)

`SQLQuery.getType()`은 여러 문장인 글을 첫 문장으로 분류한다. 그래서 SQL Server의 `COMMIT; UPDATE …` 배치 뒤에도 `handleTransactionStatements`가 JDBC `commit()`을 보내 뒤의 UPDATE를
묻지 않고 커밋했고, `ROLLBACK; UPDATE …` 뒤에는 `rollback()`이 UPDATE를 버렸다(메시지는 "1개 행 적용됨"). 이제 글이 COMMIT이나 ROLLBACK 문장 하나뿐일 때만 끝을 알린다
(`SQLTransactionEnds.certainCommit`: 스크립트 작업과 Chromite Agent의 기록이 쓰는 판단). 여러 문장인 글 뒤의 상태는 서버의 답으로 정해지고, 뒤의 변경은 열린 트랜잭션에 남는다.

| SQL Server, 수동 커밋, `UPDATE` 뒤 한 글로 보냄 | 전 | 후 |
|---|---|---|
| `ROLLBACK; UPDATE …` | 둘째 UPDATE가 사라짐 | 열린 트랜잭션에 남음, 메뉴의 롤백으로 되돌림 |
| `COMMIT; UPDATE …` | 둘째 UPDATE가 커밋됨 | 열린 트랜잭션에 남음, 메뉴의 롤백으로 되돌림 |

### 드라이버가 뒤따르는 커밋·롤백을 거절할 때 (2026-12-10, 앱 변경 313, `chromite/typed-transaction-end-driver-refuses`)

#### 문제

SQLite(번들 드라이버 Xerial sqlite-jdbc 3.54.1.0), 수동 커밋 쿼리 창에서 `UPDATE` 뒤 입력한 `ROLLBACK`(또는 `COMMIT`)은 DB에서 트랜잭션을 끝내는데
쿼리 창에는 "Query completed with errors."와 `SQL Error [1]: [SQLITE_ERROR] … (cannot rollback - no transaction is active)`가 나오고, 상태 줄은
`Open transaction … (changes)`를 계속 보였다. 쿼리 관리자에는 문장 행(성공)만 있고 트랜잭션 끝 행이 없었다. 더 큰 문제는 그 뒤다. 같은 창의 다음
`UPDATE`는 바로 커밋되었다(다른 연결이 새 값을 읽고 `BEGIN IMMEDIATE`가 성공, 파일에 쓰기 트랜잭션 없음). 상태 줄은 `Manual commit`과 열린 트랜잭션을
보이는데 사용자가 커밋하지 않은 변경이 이미 커밋된 것이다. Query > Roll Back은 "The transaction of … could not be ended.", Query > Commit은 "The commit
… failed. Whether the transaction is still open could not be determined."로 거절되고, 끊기 질문의 Roll Back도 "… could not be ended. The connection
stays open."으로 끝났다. 다시 연결할 때까지 그대로였다. 같은 창에서 문장 여러 개를 F5로 실행하면 `ROLLBACK`에서 오류로 멈춰 뒤 문장은 실행되지 않았다.

#### 원인

- 쿼리 창은 수동 커밋의 COMMIT/ROLLBACK 문장이 성공한 뒤 기록에 끝을 알리려고 트랜잭션 관리자의 `commit()`/`rollback()`을 한 번 더 불렀다
  (`SQLQueryExecuteJob.handleTransactionStatements`). 이것이 JDBC `Connection.commit()`/`rollback()`이 된다(`JDBCExecutionContext.commit`·`rollback`).
- SQLite 드라이버의 `commit()`/`rollback()`은 `commit;`/`rollback;`을 보내고 이어 다음 트랜잭션의 `begin;`을 보낸다(`SQLiteConnection.commit`·`rollback`,
  드라이버 바이트코드). 입력한 문장이 이미 트랜잭션을 끝냈으므로 첫 문장을 SQLite가 거절하고, 예외로 빠져 `begin;`은 가지 않는다. 드라이버는 여전히 수동
  커밋(`getAutoCommit()`이 false)이지만 SQLite 엔진은 자동 커밋이 되어, 뒤 문장이 하나씩 커밋되고 앱과 드라이버의 커밋·롤백은 모두 같은 이유로 거절된다.
- 실패한 커밋·롤백은 기록을 끝내지 않고 DB에 묻는다(`QMUtils.handleTransactionEndFailure`, 앱 변경 287). SQLite에는 `JDBCTransactionProbe`가 없어 답이
  없으므로 기록은 열린 채 남는다. 실패를 그대로 넘겨 성공한 문장이 오류가 되었다.
- 다른 DB의 드라이버는 같은 호출을 받아들인다. PostgreSQL(pgjdbc)은 트랜잭션 밖이면 아무것도 보내지 않고, MariaDB는 서버가 트랜잭션 없는 `ROLLBACK`·`COMMIT`을
  받아들이며, SQL Server(mssql-jdbc)는 `IF @@TRANCOUNT > 0 …`을 보내고, Oracle은 트랜잭션 없는 커밋·롤백을 받아들인다. 이 DB들은 다음 문장에서 트랜잭션을
  스스로 시작하므로(서버 쪽 수동 커밋) 드라이버의 BEGIN이 필요 없다.

#### 고친 것 (`com.seizia.chromite.model`, `com.seizia.chromite.model.jdbc`, `com.seizia.chromite.model.sql`)

- `DBCTransactionManager.transactionEndedByStatement(session, commit)`: 세션의 COMMIT/ROLLBACK 문장이 트랜잭션을 끝냈다는 알림. 기본 구현은 `commit`·`rollback`.
- `SQLQueryExecuteJob.handleTransactionStatements`가 커밋·롤백 대신 이 알림을 부른다(부르는 때와 조건은 그대로: 수동 커밋, 성공한 COMMIT/ROLLBACK 문장 뒤 한 번).
- `JDBCExecutionContext.transactionEndedByStatement`는 전과 같은 드라이버 호출(`commit()`/`rollback()`)을 보낸다. 받아들이는 드라이버에는 아무것도 바뀌지 않는다.
  드라이버가 거절하면 실패로 넘기지 않는다. 문장이 이미 끝냈기 때문이다. 대신 드라이버의 수동 커밋을 되살린다(`restoreManualCommit`: 드라이버를 자동 커밋으로
  바꿨다가 다시 수동으로 바꿔 드라이버가 새 트랜잭션을 시작하게 함). 그 뒤 입력한 문장대로 커밋·롤백으로 기록한다(쿼리 관리자 행, 추적기, 듣는 쪽).
  - 바꾸기는 아무것도 커밋하지 않는다. 문장이 방금 트랜잭션을 끝냈고 드라이버도 트랜잭션이 없다고 답했다. SQLite 드라이버는 자동 커밋으로 바꾼 뒤 `commit;`이
    같은 이유로 거절되어 예외를 던지므로, 바꿨는지(`getAutoCommit()`)만 본다.
  - 드라이버가 바꾸지 않거나 수동으로 돌아오지 않으면 전처럼 원래 거절을 넘긴다(DB에 묻고, 기록은 열린 채, 문장은 오류).
  - 롤백 경고(PostgreSQL `25P01`)는 전처럼 롤백으로 본다.
- 새 설정·대화상자·문구는 없다.

고르지 않은 방법:

- 드라이버를 부르지 않고 기록만 끝내기: SQLite는 드라이버의 커밋·롤백이 다음 트랜잭션을 시작하는 유일한 길이라, 기록만 끝내면 뒤 문장이 모르게 커밋된다.
  받아들이는 DB에서도 보내는 것이 바뀐다(SQL Server는 위 "중첩 트랜잭션의 커밋"부터 드라이버를 부르지 않고 서버에 물음).
- SQLite 방언에서 `BEGIN`을 보내기: `ext.sqlite` 번들을 고쳐야 하고, 다른 드라이버가 같은 방식이면 다시 고쳐야 한다. JDBC의 자동 커밋 바꾸기는 드라이버마다의
  SQL 없이 같은 일을 한다.
- 거절 문구로 판단하기: 드라이버마다 다르고 SQL 상태가 없다(SQLite는 오류 코드 1).

#### 확인 (고치기 전 시작 커밋 f58eb1c7a8, 고친 빌드, 같은 앱 사본, 스크래치 작업 공간, 시험 개체 `chr_313_t`, AI 공급자 없음)

SQLite는 스크래치 파일, 진실은 같은 파일의 두 번째 연결(자동 커밋)이 읽은 값과 `BEGIN IMMEDIATE` 성공 여부(쓰기 트랜잭션이 있으면 `SQLITE_BUSY`).

| SQLite 단계 | 고치기 전 | 고친 뒤 |
|---|---|---|
| `UPDATE` → 입력한 `ROLLBACK` | "Query completed with errors.", 상태 줄 열림(changes), 쿼리 관리자 문장 행만, 다른 연결은 원래 값 | "Query executed successfully.", 상태 줄 숨김, 롤백 행 하나(committed=false), 다른 연결 원래 값 |
| 그 뒤 `UPDATE` | 바로 커밋됨(다른 연결이 새 값, 쓰기 트랜잭션 없음) | 트랜잭션 안(다른 연결은 원래 값, `SQLITE_BUSY`) |
| Query > Roll Back | 거절 대화상자, 기록 열림, 커밋된 값 남음 | 롤백됨(행 하나, 원래 값, 잠금 없음) |
| `UPDATE` → 입력한 `COMMIT` → `UPDATE` → Query > Commit/Roll Back | 같은 오류, 뒤 `UPDATE`가 바로 커밋, Commit·Roll Back 거절 | 커밋 행 하나, 상태 줄 숨김, 뒤 `UPDATE`는 트랜잭션 안, Commit은 커밋 |
| F5 `UPDATE; ROLLBACK; UPDATE; SELECT` | `ROLLBACK`에서 오류로 멈춤(뒤 두 문장 실행 안 함) | 네 문장 모두 성공, 롤백 행 하나, 뒤 `UPDATE`는 트랜잭션 안 |
| F5 `UPDATE; COMMIT; UPDATE` | (고친 뒤에만 실행) | 커밋 행 하나, 첫 값만 커밋, 뒤 `UPDATE`는 트랜잭션 안 |
| `SAVEPOINT` … `ROLLBACK TO SAVEPOINT` | (고친 뒤에만 실행, 이 경로를 지나지 않음) | 트랜잭션 끝 행 없음, 열린 채, Commit으로 커밋 |
| 입력한 `ROLLBACK` 뒤 `UPDATE`, 끊기 질문 Roll Back | "could not be ended. The connection stays open.", 값은 커밋된 채 | 롤백되고 끊김 |
| 자동 커밋 창의 `COMMIT`·`ROLLBACK` | (이 경로를 지나지 않음) | 전처럼 SQLite가 문장을 거절("no transaction is active") |

대조(PostgreSQL 17, MariaDB 11, SQL Server 2022, Oracle 26ai 1521; 수동 커밋 창 + 두 번째 연결): 입력한 `ROLLBACK`·`COMMIT`, 그 뒤 `UPDATE`와 Query > Roll Back·Commit,
F5 스크립트, 저장점 롤백(`ROLLBACK TO SAVEPOINT`·SQL Server `ROLLBACK TRANSACTION sp1`), 끊기 질문, 자동 커밋 창의 `COMMIT`·`ROLLBACK`. 상태 줄, 메시지, 쿼리
관리자의 사용자 문장 행과 트랜잭션 끝 행, 기록, 다른 세션이 읽은 값이 고치기 전과 같았다(시간을 지운 요약 줄 비교에서 차이 0줄: PostgreSQL·MariaDB·Oracle
107줄, SQL Server 103줄). 입력한 `ROLLBACK`·`COMMIT` 뒤에는 네 DB 모두 전후 같이 끝 행 하나, 상태 줄 숨김, 뒤 `UPDATE`는 트랜잭션 안이다. SQL Server의 F5 스크립트는
문장 하나(배치)로 가서 이 경로를 지나지 않는다(전후 같음).

#### 같은 원인의 다른 곳

- 앱이 문장 뒤에 드라이버를 다시 부르는 곳은 쿼리 창(`SQLQueryExecuteJob.handleTransactionStatements`) 하나다. SQL 스크립트 작업(`SQLScriptProcessor`)은 문장 뒤에
  부르지 않고 끝에만 커밋·롤백한다. Chromite Agent(`AgentSql`)는 문장 뒤에 부르지 않는다.
- 드라이버를 다시 부르지 않는 경로(쿼리 창의 `END`·`COMMIT TRANSACTION` 등, 스크립트 작업, Chromite Agent)에서 SQLite 문장이 트랜잭션을 끝내면 드라이버의
  `begin;`이 없는 것은 같다. 아래 "문장이 트랜잭션을 끝낸 뒤 드라이버의 BEGIN"(앱 변경 315)이 모든 경로에서 고친다.

#### 남은 것 (보고만)

쿼리 창의 COMMIT·ROLLBACK 문장에서 SQLite의 드라이버 상태는 이제 문장의 실행 끝이 먼저 되살린다(아래 앱 변경 315). 이 절의 되살리기
(`restoreManualCommit`)는 실행 끝이 되살리지 못했을 때와 같은 방식으로 거절하는 다른 드라이버를 위해 남는다.

### 문장이 트랜잭션을 끝낸 뒤 드라이버의 BEGIN (2026-12-10, 앱 변경 315, `chromite/sqlite-transaction-end-by-statement`)

#### 문제

SQLite(번들 드라이버 Xerial sqlite-jdbc 3.54.1.0)의 수동 커밋 세션에서 문장이 트랜잭션을 끝내면 엔진이 자동 커밋이 되어 뒤 문장이 사용자가 모르게 하나씩
커밋됐다. 앱은 `Manual commit`과 열린 트랜잭션을 보이고, Query > Commit·Roll Back은 "… could not be ended. … no transaction is active"로 다시 연결할 때까지
거절됐다. 앱 변경 313은 쿼리 창에 입력한 `COMMIT`·`ROLLBACK`만 고쳤다. 고치기 전(앱 변경 313의 병합 a320ba5800과 같은 트리) 재현한 경로:

- 쿼리 창에 입력한 `END`, `END TRANSACTION`, `COMMIT TRANSACTION`, `ROLLBACK TRANSACTION`(문장 종류가 UNKNOWN이라 쿼리 창이 드라이버를 다시 부르지 않음)
- F5 스크립트 `UPDATE; END; UPDATE; SELECT`
- SQL 스크립트 작업(`SQLScriptProcessor`)의 `UPDATE; ROLLBACK; UPDATE`와 `UPDATE; COMMIT; UPDATE`
- Chromite Agent `runSql` `COMMIT`·`ROLLBACK`, `runScript` `UPDATE; COMMIT; UPDATE`("단일 연결 사용" 연결의 공유 세션)

#### 원인

드라이버는 수동 커밋을 클라이언트에서 흉내 낸다. `SQLiteConnection.commit()`·`rollback()`이 `commit;`/`rollback;` 뒤에 다음 트랜잭션의 `begin;`을 보내고
(`setAutoCommit(false)`도 `begin;`), `getAutoCommit()`은 드라이버의 설정만 읽는다. 문장이 트랜잭션을 끝내면 `begin;`을 보낼 곳이 없다. 다른 DB는 서버가
다음 문장에서 트랜잭션을 스스로 시작하므로 이 문제가 없다.

#### 드라이버가 알려 주는 것

엔진의 자동 커밋 상태(`sqlite3_get_autocommit`)를 공개하지 않는다. `org.sqlite.core.DB`·`NativeDB`에 그 호출이 없고, `DB.ensureAutoCommit`은 패키지
전용이며 JDBC 자동 커밋에서만 움직인다. 커밋·롤백 훅(`SQLiteConnection.addCommitListener`)은 읽기만 한 트랜잭션의 커밋에는 오지 않고 드라이버 클래스로만
닿는다(`com.seizia.chromite.ext.sqlite`에는 `org.sqlite` 컴파일 접근이 없음). 그래서 `BEGIN`을 보내 본다. 트랜잭션이 있으면 SQLite가 "cannot start a
transaction within a transaction"으로 거절하고 아무것도 바뀌지 않는다. 없으면 그 `BEGIN`이 드라이버가 보내지 못한 시작이 된다. 커밋도 롤백도 하지 않는다.

#### 고른 방법과 비용

- 고른 것: 문장의 실행 끝(`JDBCExecutionContext.statementExecuteEnded`)이 방언에 묻는다(`JDBCTransactionRestore`, `com.seizia.chromite.model.jdbc`).
  모든 문장 경로가 지난다. 쿼리 창·F5·스크립트 작업·데이터 전송·편집기는 `JDBCStatementImpl.afterExecute`, Chromite Agent의 직접 문장은
  `AgentSql`이 문장의 글과 오류를 넘겨 부르는 `statementExecuteEnded(Object, query, error)`.
  - 다른 DB: 문장마다 방언의 `instanceof` 하나. 보내는 것은 없다.
  - SQLite(드라이버 클래스 `org.sqlite.JDBC`만, LibSQL·Cloudflare D1은 같은 방언이지만 제외): 수동 커밋 세션의 문장마다 첫 단어 확인. `BEGIN`은 첫 단어가
    `COMMIT`·`END`·`ROLLBACK`인 문장, 실패한 문장(SQLite는 디스크 가득 참, I/O 오류, `ON CONFLICT ROLLBACK`, `RAISE(ROLLBACK)`에서 트랜잭션을 롤백함), 글을
    모르는 문장 뒤에만 보낸다. 글을 모르는 것은 Agent 도구가 스스로 만든 문장(`Runner.track`: `DataTools`의 INSERT, `TransferTools`의 내보내기·적재,
    `PlanTools`의 계획, `QueryTools`의 서버 검사)뿐이다. `ROLLBACK TO`는 트랜잭션이 남아 `BEGIN`이 거절된다.
- 고르지 않은 것:
  - SQLite의 `JDBCTransactionProbe`: 묻기가 트랜잭션을 시작하면 안 되고 쥔 것을 알 수 없다. 상태 줄, 유휴 연결 닫기, 앱 변경 312·314의 엄격한 규칙이
    모두 바뀐다.
  - 문장 계층(`JDBCStatementImpl`)에서 모든 DB의 끝 문장을 분류: Agent의 직접 문장을 지나지 않는다.
  - 드라이버 연결을 감싸는 대리 객체: 연결을 쓰는 모든 곳이 바뀐다.

#### 고친 것 (`com.seizia.chromite.model.jdbc`, `com.seizia.chromite.ext.sqlite`, `com.seizia.chromite.model.ai.tools`의 `AgentSql`)

- `JDBCTransactionRestore.restoreTransaction(dataSource, connection, query, error)`: 문장이 트랜잭션을 끝냈으면 다시 시작하고 끝난 방식(커밋·롤백)을, 아니면
  null을 돌려준다. `SQLiteSQLDialect`가 구현한다. 커밋으로 돌려주는 것은 성공한 `COMMIT`·`END` 문장뿐이다. 실패한 문장과 글을 모르는 문장은 롤백이다(커밋했다고
  알 수 없음).
- `JDBCStatementImpl.afterExecute`: 다른 세션의 문장이 연결을 쓰기 전에(실행 중 문장 목록에서 빼기 전에) 묻고, 문장 자신의 기록 뒤에 끝을 기록한다
  (`transactionEndedAtStatement`, 기록을 끈 세션은 `QMUtils.handleUnloggedTransactionEnd`). 앞에 기록하면 그 문장이 새 트랜잭션에 들어간다.
- 쿼리 창이 이어 부르는 `transactionEndedByStatement`(앱 변경 313)는 그 세션의 끝이 이미 기록됐으면 아무것도 보내지 않고 듣는 쪽에만 알린다. 끝 행은 하나다.
  그 표시는 세션의 다음 문장이나 닫기에서 지운다(`abortedEndMarkExpired`).
- Agent 직접 문장의 끝은 그 세션에 바로 기록한다(기록을 끈 세션이라 따를 문장 기록이 없음). `Runner.execute`·`queryPage`·`update`는 문장의 글과 첫
  오류를 넘기므로 쿼리 창과 같이 분류된다(`COMMIT`·`END`는 커밋, `ROLLBACK`과 실패한 문장은 롤백). 도구가 스스로 만든 문장은 글이 없어 끝이 있으면 롤백으로
  기록한다(그 문장들은 오류로만 트랜잭션을 끝낼 수 있음).
- 끝을 기록한 문장이 있으면 `AgentSql`은 그 호출에서 마지막 끝 뒤의 문장만 기록에 알린다(`recordSharedWork`, 앱 변경 314의 알림). 끝 앞의 문장은 끝난
  트랜잭션의 것이고, 끝 뒤에 문장이 없으면 알릴 것이 없다. 그래서 Agent의 `COMMIT` 하나 뒤에는 기록이 "없음"이고 결과의 `transactionOpen`은 false다.
- 다시 시작한 트랜잭션은 드라이버 기본(DEFERRED) `BEGIN`이다. `transaction_mode`를 바꾼 연결은 다음 커밋·롤백에서 그 방식으로 돌아온다.
- 새 설정·대화상자·문구는 없다.

#### 확인 (고치기 전: 앱 변경 313의 병합 a320ba5800과 같은 트리, 고친 빌드, 같은 앱 사본, 스크래치 작업 공간, 단일 연결 켬, 시험 개체 `chr_315_t`, AI 공급자 없음)

SQLite는 스크래치 파일, 진실은 같은 파일의 두 번째 연결(자동 커밋)이 읽은 값과 `BEGIN IMMEDIATE` 성공 여부. Agent는 `AIToolExecutor.execute`(CHAT, 공급자 없음).

| SQLite 경로 | 고치기 전 | 고친 뒤 |
|---|---|---|
| 쿼리 창 `UPDATE` → `END` / `END TRANSACTION` / `COMMIT TRANSACTION` / `ROLLBACK TRANSACTION` → `UPDATE` → Roll Back | 끝 행 없음, 상태 줄 열림, 뒤 `UPDATE` 바로 커밋, Roll Back 거절 대화상자 | 끝 행 하나(커밋·커밋·커밋·롤백), 상태 줄 숨김, 뒤 `UPDATE`는 트랜잭션 안(`SQLITE_BUSY`), Roll Back이 롤백 |
| 쿼리 창 `COMMIT`·`ROLLBACK`(앱 변경 313) | 끝 행 하나, 뒤 `UPDATE` 트랜잭션 안 | 같음(끝 행 하나) |
| F5 `UPDATE; END; UPDATE; SELECT` | 뒤 `UPDATE` 커밋, Roll Back 거절 | 커밋 행 하나, 첫 값만 커밋, 뒤 `UPDATE` 트랜잭션 안, Roll Back이 롤백 |
| 스크립트 작업 `UPDATE; ROLLBACK; UPDATE` / `UPDATE; COMMIT; UPDATE` | 뒤 `UPDATE` 커밋, Roll Back 거절 | 롤백·커밋 행 하나, 뒤 `UPDATE` 트랜잭션 안, Roll Back이 롤백 |
| Agent `runSql` `COMMIT` / `ROLLBACK`(공유 세션, 사용자 `UPDATE` 뒤) → 사용자 `UPDATE` → Roll Back | 결과 `transactionOpen` true와 "not committed", 기록 OPEN, 뒤 사용자 `UPDATE` 바로 커밋, Roll Back 거절 | 끝 행 하나(커밋 / 롤백), 결과 `transactionOpen` false(글 없음), `sharedOpen` false, 기록 NONE, 상태 줄 숨김, 뒤 `UPDATE` 트랜잭션 안, Roll Back이 롤백 |
| Agent `runScript` `UPDATE; COMMIT; UPDATE` → Roll Back | 둘째 값까지 커밋, 기록 OPEN(문장 3) | 커밋 행 하나, 첫 값만 커밋, 둘째는 트랜잭션 안, 기록 OPEN(문장 1, 변경 1), `transactionOpen`·`sharedOpen` true, 상태 열림, Roll Back이 롤백 |
| Agent `runSql` `COMMIT`이 `SQLITE_BUSY`(다른 연결이 읽기를 쥠) | 오류, `transactionOpen` true, 기록 OPEN, Roll Back이 롤백 | 같음(끝 행 없음) |
| 쿼리 창 `UPDATE` → `INSERT OR ROLLBACK`(기본 키 중복, SQLite가 트랜잭션을 롤백) → `UPDATE` → Roll Back | 오류, 끝 행 없음, 기록 OPEN, 뒤 `UPDATE` 바로 커밋(다른 연결이 u2), Roll Back 거절 대화상자 | 오류, 롤백 행 하나, 상태 줄 숨김, 다른 연결은 u1을 보지 않음, 뒤 `UPDATE` 트랜잭션 안(`SQLITE_BUSY`), Roll Back이 롤백 |
| 쿼리 창 `UPDATE` → 문법 오류 문장 → Roll Back | 오류, 트랜잭션과 기록 열림, 끝 행 없음 | 같음(`BEGIN`은 거절됨, 첫 `UPDATE`는 커밋되지 않은 채) |
| 저장점(`SAVEPOINT`·`ROLLBACK TO`·`RELEASE`) | 끝 행 없음, 열린 채 | 같음 |
| 수동 커밋에서 입력한 `BEGIN` | SQLite 오류(트랜잭션 안) | 같음 |
| 다른 연결이 읽기를 쥔 채 `COMMIT`(`SQLITE_BUSY`) | 오류, 트랜잭션과 기록 열림, Roll Back이 롤백 | 같음 |
| 자동 커밋 창의 `COMMIT`·`END`·`ROLLBACK` | SQLite가 거절("no transaction is active") | 같음 |

Agent 호출 바로 뒤의 상태 줄 표본은 기록보다 늦을 수 있다(주기 갱신). 3초 뒤 다시 본 상태 줄은 `runSql` `COMMIT`·`ROLLBACK` 뒤 숨김, `runScript` 뒤
열림으로 기록과 같았다.

대조(PostgreSQL 17, MariaDB 11, SQL Server 2022, Oracle 26ai 1521; 수동 커밋 창 + 두 번째 연결): 입력한 `ROLLBACK`·`COMMIT`·`END`·`COMMIT TRANSACTION`·
`ROLLBACK TRANSACTION`과 그 뒤 `UPDATE`, Query > Roll Back, 스크립트 작업 `UPDATE; ROLLBACK; UPDATE`, F5 스크립트, 사용자 `UPDATE` 뒤 Agent `runSql` `COMMIT`(결과
`transactionOpen` false). 첫 경우부터
시간을 지운 요약 줄(PostgreSQL 178줄, MariaDB 179줄, SQL Server 174줄, Oracle 179줄)에서 MariaDB·SQL Server·Oracle은 차이 0줄이었다. PostgreSQL은 한 줄,
스크립트 작업이 끝난 바로 뒤의 상태 줄 표본이 달랐다(고치기 전 열림, 고친 뒤 숨김, 기록은 같이 OPEN). 다른 세 DB와 SQLite는 고치기 전에도 그 자리가
숨김이라 갱신 시점의 차이다. 같은 대조를 PostgreSQL에서 한 번 더 돌리니 그 뒤 Query > Roll Back이 아무것도 하지 않은 적이 한 번 있었다. 그 순간 메뉴
동작이 꺼져 있었고(`enabled=false`, 고치기 전 실행에서도 같은 자리가 `enabled=false`), PostgreSQL 방언은 `JDBCTransactionRestore`가 아니어서 이 변경이
보내거나 기록하는 것이 없다.

Agent 경우의 대조(같은 네 DB, a320ba5800과 고친 빌드): 사용자 `UPDATE` 뒤 `runSql` `COMMIT`, 사용자 `UPDATE` 뒤 `runSql` `ROLLBACK`, `runScript`
`UPDATE; COMMIT; UPDATE`와 각각 그 뒤 Query > Roll Back. 요약 줄과 도구 결과·`sharedOpen` 줄(각 71줄)이 PostgreSQL·MariaDB·SQL Server는 차이 0줄이었다.
Oracle은 첫 실행에서 `runScript` 뒤 Query > Roll Back이 아무것도 하지 않았다. 그 순간 메뉴 동작이 꺼져 있었고(`enabled=false`), 도구 결과·`sharedOpen`·
다른 세션이 읽은 값은 같았다. 고친 빌드에서 세 번 더 돌린 것은 모두 차이 0줄이었다. Oracle 방언은 `JDBCTransactionRestore`가 아니어서 `AgentSql`이 받는 답은 늘 null이고 알림은 전과 같다.

#### 남은 것 (보고만)

- 어느 문장이 끝냈을 수 있는지는 앱 변경 352부터 문맥이 글 전체를 문장으로 나눠 읽는다(아래 "보낸 텍스트 안의 끝"). 글의 첫 단어만 보던 때는 주석 뒤의
  `COMMIT`·`END`를 놓쳤다.
- Agent 도구가 스스로 만든 문장(`Runner.track`)은 글이 없어 SQLite 수동 커밋 공유 세션에서 문장마다 `BEGIN`을 보내 본다(`DataTools`가 행마다 보내는 INSERT
  등). 그 문장이 오류로 트랜잭션을 끝냈으면 롤백으로 기록한다.

### 입력한 BEGIN이 끝난 뒤의 수동 커밋 (2026-12-28, 작업 978, `chromite/task-978a-open-blocks`)

#### 문제와 원인

H2의 `BEGIN`은 트랜잭션이 끝날 때 세션을 자동 커밋으로 돌린다. 드라이버가 수동 커밋이었어도 같다. 수동 커밋 창에서 `BEGIN`을 입력해 쓰고 커밋이나 롤백을 하면(입력한 문장이든 도구 모음이든)
그 뒤의 문장은 하나씩 바로 커밋됐다. 창은 "Manual commit"과 열린 트랜잭션을 보였고 Roll Back은 아무것도 되돌리지 못했다.

#### 규칙 (`JDBCExecutionContext`)

- **트랜잭션이 끝난 바로 뒤, 앱의 방식이 수동 커밋이고 드라이버가 `getAutoCommit()` = true라고 할 때만 `setAutoCommit(false)`로 되돌린다**(`takeManualCommitBack`). 끝은 성공한 `COMMIT`·`ROLLBACK`·
  `END`가 든 글, 실패한 문장, 드라이버의 `commit()`·`rollback()`이다. 쿼리 창, 스크립트, 작업, 스마트 커밋, Agent의 공유 세션, 닫기·끊기 질문이 모두 이 길을 지난다.
- **커밋하는 것이 없다.** H2가 자동 커밋이 되는 것은 트랜잭션이 끝났을 때뿐이고, 되돌리기 전에는 다른 문장이 실행되지 않는다. `COMMIT; BEGIN; INSERT`를 한 글로 보내면 새 트랜잭션이 열려
  있고 드라이버는 수동 커밋이라고 답하므로 되돌릴 것이 없다. 실패한 `COMMIT`도 방식을 바꾸지 않는다.
- **결과를 읽는 동안에는 하지 않는다.** 열린 결과가 있으면 다음 문장을 보내기 전이나 세션을 닫을 때 한다.
- **되돌리지 못하면 창이 드라이버의 방식을 따른다**(`keepManualCommit`). 도구 모음과 상태 줄이 자동 커밋으로 바뀌고 "트랜잭션이 끝난 뒤 수동 커밋으로 되돌리지 못했습니다. 세션은 이제 자동
  커밋입니다"를 알린다. 스크립트는 거기서 오류로 멈추고 다음 문장을 보내지 않는다.
- **드라이버가 방식을 말하지 못하면 아무것도 하지 않는다.** `getAutoCommit()`이 오류를 내면(확인하지 않는 예외도) 아는 것이 없으므로 되돌리지 않고, 알리지 않고, 문장을 그대로 보낸다.
  드라이버가 수동 커밋이라고 말한 적이 있고 지금 자동 커밋이라고 말할 때만 되돌리고, 그때 `setAutoCommit(false)`가 실패하거나 듣지 않는 것만 "되돌리지 못한" 것이다.
- **사용자가 고른 방식은 되돌리지 않는다.** `SET autocommit`이 바꾼 방식은 앱이 따르고(아래 "입력한 SET autocommit"), 끝내는 낱말 없이 방식을 바꾼 글 뒤에는 건드리지 않는다. 세션이 드라이버만 자동 커밋으로 바꾼 동안(백업 등)도 같다.
- 메타데이터 호출의 결과를 감싼 문장(`JDBCFakeStatementImpl`)은 드라이버에 아무것도 보내지 않으므로 이 판단에 들지 않는다.
- 물어볼 수 있는 DB(`JDBCTransactionProbe`: PostgreSQL, MySQL·MariaDB, SQL Server, Oracle 계열)의 드라이버는 방식을 스스로 바꾸지 않아 제외한다. SQLite는 위 앱 변경 315의 길을 쓴다.

#### 서버에 더 묻지 않는다

`getAutoCommit()`은 드라이버 안의 값을 읽는다. pgjdbc 42.7.14, MariaDB 3.5.10, mssql-jdbc 13.4.0, ojdbc11 23.2, sqlite-jdbc 3.54.1.0, H2 2.2.220(내장, TCP)의 바이트코드로 확인했고, H2 TCP에서는
보낸 바이트가 0이었다. `setAutoCommit(false)`는 되돌릴 때만 한 번 간다.

#### 확인 (이 브랜치 빌드, 사설 작업 공간, 앱 안 시험 에이전트, H2 2.2.220 메모리 DB, 다른 연결에서 행을 셈. —는 고치기 전에 재지 않은 것)

| 수동 커밋 창 | 고치기 전 | 고친 뒤 |
|---|---|---|
| `begin; insert 2;` → Roll Back → `insert 3;` | 3이 바로 보임, 상태 줄은 Manual commit | 3이 보이지 않음, 열린 트랜잭션 |
| 그 뒤 Roll Back | 3이 남음 | 3이 없어짐 |
| 같은 순서를 Commit으로 | 3이 바로 보이고 남음 | 2만 저장, 3은 되돌림 |
| `begin; insert 4; commit; insert 5;`(F5, `begin work`도) → Roll Back | 4와 5가 남음 | 4만 남음 |
| `insert 1; commit; begin; insert 4;` → Roll Back | — | 1만 남음 |
| 한 글로 보낸 `commit; begin; insert 8` → Roll Back | — | 8은 되돌려짐 |
| 한 글로 보낸 `select …(3,000행); commit`, `insert 9; commit` 뒤 `insert 2;` → Roll Back | — | 2가 없어짐 |
| 실패한 `commit transaction nope`, `commit and chain`(H2에서 구문 오류) | — | 트랜잭션이 그대로 열림 |
| 스마트 커밋, `begin; insert 4; commit; insert 5;` → Roll Back | — | 4만 남음 |
| 단일 연결을 함께 쓰는 Agent `runSql`·`runScript`의 `begin`·`commit`·`rollback` 뒤 `insert` → Roll Back | — | 되돌려짐 |
| 작업(자동 커밋 끔), `begin; insert 2; commit; insert 3;` | — | 3을 두고 묻고, 롤백하면 2만 남음 |
| `setAutoCommit(false)`가 실패(대리 연결) | — | 창이 Auto-commit, 알림, 스크립트가 멈추고 다음 `insert`는 보내지 않음 |
| `getAutoCommit()`이 연결부터 늘 실패(`SQLException`, `UnsupportedOperationException`) | — | 문장이 실행됨, 알림 없음 |
| `getAutoCommit()`이 나중에 한 번 실패: 트랜잭션 안에서, 끝난 바로 뒤에 | — | 문장이 실행됨. 끝난 뒤면 다음 문장 앞에서 다시 묻고 되돌림 |
| 드라이버의 `commit()`이 실패(대리 연결) | — | 오류, 트랜잭션이 그대로 열림, 수동 커밋 |

PostgreSQL, MariaDB, SQL Server, Oracle, SQLite의 수동 커밋 창에서 `insert; commit; insert` → Roll Back은 앞 행만 남기고, PostgreSQL과 MariaDB의 `COMMIT AND CHAIN` 뒤에도 수동 커밋이다.

`begin; insert; commit; insert`를 한 글로 보내면 H2가 둘째 `insert`를 스스로 커밋한다. 앱은 글이 끝난 뒤에만 되돌릴 수 있다.

확인하지 못한 것: DuckDB는 드라이버가 없어 확인하지 못했다. 서버가 오류로 트랜잭션을 롤백한 경우(교착 상태)는 시험에서 창이 희생자로 뽑히지 않아 보지 못했다. 회귀 테스트는 실행하지 않았다.

### 커밋 방식을 말하지 못하는 드라이버 (2026-12-28, 작업 994, `chromite/task-994-unknown-commit-mode`)

`getAutoCommit()`이 오류를 내는 드라이버(`SQLException`이든 확인하지 않는 예외든)는 전환이 됐는지 물을 수 없다. **`setAutoCommit`이 성공했으면 요청한 방식이 세션의 방식이다**
(`JDBCExecutionContext.connect`, `setAutoCommit`). 드라이버가 답하면 전처럼 그 답을 쓴다.

전에는 연결할 때 답이 없으면 늘 수동 커밋으로 적었고, 전환은 성공한 뒤에 오류로 끝나 창의 방식이 그대로였다. 연결을 시작하는 동안 앱이 메타데이터 세션을 자동 커밋으로 바꿨다가 되돌리는데,
첫 전환이 오류로 보여 되돌리지 않았다. 그래서 드라이버는 자동 커밋인데 창은 "Manual commit"과 열린 트랜잭션을 보였다.

- **전환 자체가 실패하면 아무것도 가정하지 않는다.** 방식은 그대로고 오류를 알린다. 연결할 때 실패했고 답도 없으면 전처럼 수동 커밋으로 적는다.
- **`driverManualCommit`은 거짓이다.** 드라이버가 수동 커밋이라고 말한 적이 없으므로 "입력한 BEGIN이 끝난 뒤의 수동 커밋"의 되돌리기는 이런 드라이버에 작동하지 않는다.

확인(H2 2.2.220을 감싸 `getAutoCommit()`이 늘 실패하게 한 시험 드라이버, 두 예외 각각, 다른 연결에서 행을 셈):

| 경우 | 고치기 전 | 고친 뒤 |
|---|---|---|
| 기본값이 수동 커밋인 연결, `insert` → Roll Back | 행이 바로 보이고 남음, 창은 Manual commit | 보이지 않음, 되돌려짐 |
| 기본값이 자동 커밋인 연결 | 창은 Manual commit, 드라이버는 자동 커밋 | 둘 다 자동 커밋 |
| Query > Auto-Commit으로 전환, 두 방향 | 전환되고도 오류, 창은 늘 Manual commit | 전환됨, 뒤의 `insert`가 그 방식대로 |
| `setAutoCommit`이 실패, 두 방향 | — | 오류를 알리고 방식은 그대로 |

회귀 테스트는 실행하지 않았다.

### 입력한 SET autocommit (2026-12-28, 작업 988, `chromite/task-988-typed-commit-mode`)

#### 문제와 원인

창은 앱이 마지막으로 정한 커밋 방식을 보였고, 입력한 `SET AUTOCOMMIT FALSE`(H2), `SET autocommit = 0`(MariaDB·MySQL)이 바꾼 방식은 보지 않았다.

- **자동 → 수동(H2)이 위험했다.** 커밋하지 않은 변경이 있는데 상태 줄은 "Auto-commit"이고 열린 트랜잭션이 없었다. Roll Back은 아무것도 하지 않았고, 창을 닫으면 묻지 않고 변경이 없어졌다.
  저장된 SQL 스크립트 작업은 성공으로 끝나고 `SET` 뒤의 행은 저장되지 않았다. 서버에 물어볼 수 있는 MariaDB는 열린 트랜잭션을 보였다.
- **수동 → 자동**에서는 이미 커밋된 변경이 H2에서 열린 트랜잭션으로 보였고 Roll Back이 되돌리지 못했다. 두 DB 모두 창은 "Manual commit"이었다.

#### 규칙

- **앱이 세션을 따른다. 앱의 방식을 세션에 밀어 넣지 않는다.** `SET … AUTOCOMMIT`이 든 글의 앞과 뒤에 드라이버의 `getAutoCommit()`을 읽고, 달라졌으면 문맥이 그 방식을 따른다
  (`JDBCExecutionContext.takeTypedCommitMode`). 도구 모음, 상태 줄, 닫기·끊기 질문, Commit·Roll Back, 스크립트와 작업이 모두 이 값을 본다. 서버에 더 묻지 않는다.
- **실패한 글도 본다.** 문장이 여럿인 글은 오류 전에 방식을 바꿨을 수 있다. 드라이버가 답하지 못하면 아무것도 바꾸지 않는다.
- **앱의 방식이 아니라 글 앞의 드라이버와 비교한다.** H2는 자동 커밋 창에서 `BEGIN`을 입력하면 그 트랜잭션 동안 수동 커밋이라고 답한다. 이것은 사용자가 고른 방식이 아니다.
- **수동에서 자동으로 바꾸면 열린 트랜잭션은 커밋된 것으로 기록한다.** 사용자가 입력한 문장이 서버에서 그렇게 했다. 자동 커밋에서 `BEGIN`으로 연 트랜잭션도 같다(H2).
- **이 세션만 바뀐다.** 연결 유형과 연결의 설정은 그대로고, 다시 연결하면 설정한 방식이다.
- **작업.** `SET`이 남긴 열린 트랜잭션은 입력한 `BEGIN`이 남긴 것처럼 끝에서 커밋 / 롤백 / 열어 두기를 묻는다. 작업의 "자동 커밋"은 앞 스크립트가 남긴 열린 트랜잭션이 있으면 다음 스크립트 앞에서 세션을 자동
  커밋으로 바꾸지 않는다. 바꾸면 묻지 않고 커밋된다(`SQLScriptExecuteHandler.processScript`).
- **Agent.** "단일 연결"의 공유 세션에서는 Agent의 `SET autocommit`을 실행하지 않고 거절한다([ai-agent.md](ai-agent.md) "공유 세션의 트랜잭션을 끝내는 글"). 글로 알 수 없어 실행된 것(`EXECUTE IMMEDIATE`)은 창이
  따른다(`AgentSql`). Agent 자신의 세션은 사용자의 창이 쓰지 않으므로 그대로다.

#### 확인한 결과

H2는 서버에 트랜잭션을 물어볼 수 없는 DB, MariaDB는 물어볼 수 있는 DB의 예다.

| 상황 | 전 (H2) | 전 (MariaDB) | 지금 (둘 다) |
|---|---|---|---|
| 자동 커밋 창에서 끄고 INSERT | "Auto-commit", 열린 트랜잭션 없음 | "Auto-commit", 열린 트랜잭션 | "Manual commit", 열린 트랜잭션 |
| 그 뒤 Roll Back | 아무것도 하지 않음 | 되돌림 | 되돌림 |
| 그 뒤 창 닫기 | 묻지 않고 변경이 없어짐 | 커밋 / 롤백 / 취소를 물음 | 커밋 / 롤백 / 취소를 물음 |
| 수동 커밋 창에서 INSERT 뒤 켜기 | 커밋됐는데 "Manual commit", 열린 트랜잭션 | "Manual commit" | "Auto-commit", 열린 트랜잭션 없음, 닫을 때 묻지 않음 |

H2의 SQL 스크립트 작업 `INSERT 1; SET AUTOCOMMIT FALSE; INSERT 2`는 전에 성공으로 끝나고 2가 저장되지 않았다. 지금은 끝에서 묻는다.

#### 한계

- SQL Server의 `SET IMPLICIT_TRANSACTIONS`는 드라이버가 모른다. 아래 "입력한 IMPLICIT_TRANSACTIONS"가 다룬다.
- **글에 `SET … AUTOCOMMIT`이 없는 전환은 보지 않는다**(프로시저 안의 `SET` 등). MySQL과 MariaDB는 본다(아래 "MySQL이 알리는 커밋 방식").
- **H2의 자동 커밋 창에서 `BEGIN` 안에 `SET AUTOCOMMIT FALSE`를 실행하면 수동 커밋이 남지 않는다.** 드라이버는 `BEGIN` 때부터 수동 커밋이라고 답해 바뀐 것이 보이지 않는다. 열린 트랜잭션은 보이고, 끝나면 창과 세션이 모두 자동 커밋이다.
- **물어볼 수 없는 DB에 여러 문장을 한 글로 보내면**(`SET AUTOCOMMIT FALSE; INSERT …`) 그 글의 변경은 열린 트랜잭션으로 보이지 않을 수 있다. 창과 스크립트는 문장마다 따로 보낸다.
- 드라이버가 `BEGIN`을 자동 커밋으로 답하고 서버에 물어볼 수도 없는 DB에서, `BEGIN` 뒤에 수동 커밋을 켰을 때 열린 트랜잭션이 계속 보이는지는 확인하지 못했다(서버 없음).

### MySQL이 알리는 커밋 방식 (2026-12-29, 작업 1188, `chromite/task-1188-mysql-commit-mode`)

#### 문제와 원인

26.5.1까지 MySQL에서는 입력한 `SET autocommit`이 창에 보이지 않았다. MySQL Connector/J의 `getAutoCommit()`은 `setAutoCommit()`으로 마지막에 준 값(`ServerSession.isAutoCommit()`)을 그대로
돌려준다. 입력한 문장은 이 값을 바꾸지 않으므로 앞과 뒤가 같다. MariaDB의 드라이버는 서버의 상태 비트를 읽어 입력한 `SET`은 보였지만, 글에 `SET … AUTOCOMMIT`이 없는 `CALL`과 블록은 어느 쪽에서도 보지 않았다.

- **켜기가 위험했다.** 수동 커밋 창에서 `SET autocommit = 1` 뒤에도 "Manual commit"인데 `INSERT`마다 바로 커밋됐다. Roll Back이 되돌릴 것이 없고, 닫을 때 묻지 않았다.
- 끄면 창은 "Auto-commit"이었지만 열린 트랜잭션은 보였고(서버에 묻는다) 닫기와 끊기가 물었다.

#### 규칙

- **서버가 답마다 알리는 값을 본다.** MySQL 프로토콜의 답은 세션의 커밋 방식을 상태 비트(`SERVER_STATUS_AUTOCOMMIT`)로 싣고 드라이버가 마지막 것을 기억한다(`MySQLDialect.readReportedCommitMode`). 드라이버 호출이 끝날 때마다
  이 값을 본다(`JDBCExecutionContext.noticeReportedMode`). 글을 읽지 않으므로 여러 값을 정하는 `SET`, 프로시저, 블록, `EXECUTE`, 여러 문장이 든 글, 연결의 초기 SQL이 모두 같다.
  `SET GLOBAL autocommit`과 사용자 변수 `@autocommit`은 세션의 비트를 바꾸지 않는다.
- **호출 하나의 앞과 뒤를 비교한다.** 앱도 이 문맥 모르게 드라이버만 바꾼다. Chromite Agent는 자기 세션의 읽기, 되돌리는 호출, 한 트랜잭션으로 하는 호출에서 드라이버를 수동 커밋으로 바꿨다가 되돌린다.
  문맥의 방식과만 비교하면 그 사이에 끝난 메타데이터 읽기 하나가 이 전환을 서버의 것으로 여겨, 호출이 끝난 뒤에도 문맥이 수동 커밋으로 남는다. 앱의 전환은 문장의 드라이버 호출과 호출 사이에 있으므로,
  실행, 다음 결과, 닫기, 커밋 같은 호출 하나가 도는 동안 바뀐 것만 서버가 바꾼 것으로 본다. 결과를 아직 읽는 문장이 있어도 문장끼리 섞이지 않는다.
- **Agent의 문장은 끝나자마자 따른다.** Agent의 문장은 문장 계층을 거치지 않아 닫을 때 볼 것이 없다(`statementExecuteEnded`). 자기 세션에서 `SET autocommit`을 실행하면 그 세션의 문맥, 드라이버, 서버가 함께 바뀌고 다음 호출은 그 방식에서 시작한다.
- **보통 문장 뒤에는 서버에 더 묻지 않는다.** 다를 때만 `SELECT @@SESSION.autocommit`으로 확인하고, 드라이버에 그 값을 `setAutoCommit()`으로 준다(`followServerCommitMode`). 드라이버도 맞아야 Commit과 Roll Back이 듣는다.
  이미 그 방식인 세션에 다시 보내는 `SET autocommit`은 MySQL 8.4와 MariaDB에서 열린 트랜잭션을 커밋하지 않았다. 같은 드라이버를 쓰는 다른 서버에서는 열린 트랜잭션이 없을 때만 준다.
- **오류의 답에는 이 비트가 없다.** `SET` 뒤에 실패한 프로시저는 다음 답으로 안다. 대개 문장 뒤에 트랜잭션 상태를 묻는 답이고(`probeTransaction`), 아니면 다음 문장의 답이다.
  이 비교도 물음의 앞과 뒤로 한다. 그 사이에 앱이 드라이버의 방식을 바꾸면 서버의 방식도 새로 정해지므로 따를 것이 없다.
  Agent의 문장이 실패하면 그 자리에서 서버에 한 번 묻는다. 뒤이은 Agent의 트랜잭션 물음은 문장의 호출 밖이어서, 그 답에 온 방식은 앱의 전환과 가를 수 없다.
- **비트를 믿을 수 있는지 본다.** 앱이 방식을 바꿀 때마다 서버가 그 값을 알리는지 확인하고, 다르면 그 세션에서는 쓰지 않는다(`serverModeReported`). 프로토콜만 같은 서버가 늘 같은 값을 알리면 창이 사용자가 고른 방식을 되돌리게 된다.
  그때와 드라이버가 비트를 주지 않을 때(MySQL 5용 드라이버)는 글에 `SET … AUTOCOMMIT`이 든 문장 뒤에만 서버에 묻는다.
- **커밋 방식 단추는 서버의 값이 다르면 늘 보낸다.** 문맥이 이미 그 방식이라고 알아도, 다른 문장이 도는 중이라 아직 따르지 못했어도 그렇다(`setAutoCommit`).
- 프로시저가 정한 수동 커밋도 입력한 것처럼 다룬다. 스마트 커밋이 되돌리지 않는다. 스마트 커밋이 그 `CALL` 앞에서 이미 수동 커밋으로 바꿨으면 달라진 것이 없어 되돌린다.

#### 확인한 결과

MySQL 8.4(Connector/J 9.7), MariaDB(MariaDB 드라이버), MySQL 드라이버로 연결한 MariaDB에서 재었다. 둘째 연결로 행이 커밋됐는지 보았다.

| 상황 | 전 | 지금 |
|---|---|---|
| 수동 커밋 창에서 `SET autocommit = 1`(`@@`, `SESSION`, `LOCAL`, `ON`, `DEFAULT`, 여러 값을 정하는 `SET`) 뒤 `INSERT` | MySQL: "Manual commit", 바로 커밋됨 | "Auto-commit", 바로 커밋됨 |
| 자동 커밋 창에서 `SET autocommit = 0` 뒤 `INSERT` | MySQL: "Auto-commit", 열린 트랜잭션 | "Manual commit", 열린 트랜잭션, 닫을 때 물음 |
| 프로시저, 준비된 문장, MariaDB의 `BEGIN NOT ATOMIC` 안의 `SET autocommit` | 보지 않음 | 같은 문장이 끝나면 창이 따름 |
| `SET` 뒤에 오류로 끝난 프로시저 | 보지 않음 | 창이 따름 |
| `SET autocommit = 1; START TRANSACTION; INSERT …`를 한 글로 | MySQL: "Manual commit" | "Auto-commit", 열린 트랜잭션이 남고 Roll Back이 되돌림 |
| `START TRANSACTION`, `INSERT` 뒤 `SET autocommit = 1`(자동 커밋 창) | 열린 트랜잭션 | 같음 |
| 연결의 초기 SQL이 정한 수동 커밋 | MySQL: "Auto-commit" | "Manual commit" |
| `SET` 뒤 커밋 방식 단추 | - | 창, 드라이버, 서버가 같은 방식 |
| Agent의 자기 세션에서 읽기, 메타데이터, 되돌리는 호출, 한 트랜잭션으로 하는 호출(오류 있는 것과 없는 것, 그 안의 메타데이터 읽기 포함) | 같음 | 호출 뒤에 문맥, 드라이버, 서버가 같은 방식 |
| 단일 연결에서 `SET autocommit = 0` 뒤 Agent 호출 | MySQL: "Auto-commit" | "Manual commit"이 그대로이고 열린 트랜잭션이 보임 |

#### 한계

- MySQL 5용 드라이버는 상태 비트를 주지 않아, 프로시저 안의 `SET autocommit`은 보이지 않는다. 이 드라이버로는 확인하지 못했다.
- TiDB, OceanBase, Doris, StarRocks는 확인하지 못했다(서버 없음).
- MariaDB에서 Agent가 자기 세션의 호출을 문장 계층으로 보낸 실패한 `CALL`로 끝내면, 그 프로시저가 바꾼 방식을 문맥이 모를 수 있다. Agent가 사용자의 글을 그렇게 보내는 곳은 찾지 못했다.
- 드라이버가 결과를 다 읽기 전에는 그 뒤 문장의 상태 비트가 오지 않는다. 결과를 닫을 때 본다.

### 입력한 IMPLICIT_TRANSACTIONS (2026-12-28, 작업 998, `chromite/task-998-implicit-transactions`)

#### 문제와 원인

SQL Server의 수동 커밋은 세션 옵션 `IMPLICIT_TRANSACTIONS`다. 드라이버는 `setAutoCommit`으로 이 옵션을 보내고 자기가 보낸 값만 기억한다. 사용자가
`SET IMPLICIT_TRANSACTIONS`나 이것을 포함하는 `SET ANSI_DEFAULTS`를 입력하면 `getAutoCommit()`은 전과 같은 답을 하므로, 위의 "입력한 SET autocommit"으로는 알 수 없다.

- **끄기가 위험했다.** 수동 커밋 창에서 끄면 창, 문맥, 드라이버는 계속 "Manual commit"인데 서버는 변경마다 바로 커밋했다. Roll Back이 되돌릴 것이 없었다.
- **"단일 연결"에서는 다음 작업까지 이어졌다.** 창이나 작업이 끈 세션에서 뒤에 실행한 SQL 스크립트 작업은 수동 커밋으로 보고 시작했지만 첫 문장부터 커밋돼, 끝에서 물을 것이 없었다.
- 켜면 열린 트랜잭션은 보였지만(서버에 묻는다) 창은 "Auto-commit"이었다.

#### 규칙

- **서버에 묻고 따른다. 앱이 스스로 세션의 옵션을 바꾸지 않는다.** 두 옵션의 이름이 든 글이 끝나면 `SELECT @@OPTIONS & 2, @@TRANCOUNT`를 한 번 보낸다
  (`JDBCExecutionContext.followServerCommitMode`, `SQLServerDialectMssql.readCommitMode`). 테이블을 읽지 않는 `SELECT`는 트랜잭션을 시작하지 않는다. 다른 글 뒤에는 묻지 않는다.
  글만 보고 정하지 않으므로 문자열이나 주석에 든 이름은 아무것도 바꾸지 않고, 한 글에 여러 `SET`이 있어도 마지막 상태가 보인다.
- **문장이 끝나기 전에 묻는다.** 다음 문장과 다음 작업은 이미 맞는 방식을 읽는다.
- **드라이버는 트랜잭션을 끝내지 않을 때만 따라간다.** 드라이버도 맞아야 Commit과 Roll Back이 듣는다. 답을 받은 그 자리에서, 다른 문장이 끼어들 수 없을 때 `setAutoCommit`을 부른다.
  - 자동으로: 드라이버가 `IF @@TRANCOUNT > 0 COMMIT TRAN`을 함께 보낸다. 같은 답에서 `@@TRANCOUNT`가 0일 때만 부른다.
  - 수동으로: Microsoft 드라이버는 `set implicit_transactions on`만 보내, 열린 트랜잭션과 `@@TRANCOUNT`(1과 2)가 그대로였다(13.4.0). 이 드라이버에서는 트랜잭션이 열려 있어도 부른다.
    JDBC 규격은 이때 커밋해도 된다고 하므로 다른 드라이버는 `@@TRANCOUNT`가 0일 때만 부른다.
- **열린 트랜잭션이 있을 때 끄면 창은 바로 "Auto-commit"이고, 드라이버는 그 트랜잭션이 끝난 뒤 따라간다**(`driverModeBehind`).
  - 그동안 문장은 여전히 그 트랜잭션에 들어간다. 상태 줄과 트랜잭션 로그가 열린 트랜잭션과 그 문장을 그대로 보이고, 창 닫기와 연결 끊기가 묻는다. 쿼리 관리자는 방식이 바뀌면 그 앞의 트랜잭션을 커밋된 것으로
    기록하므로, 전환은 트랜잭션이 끝난 뒤에 알린다.
  - 조회만 한 트랜잭션도 끈 뒤에는 열린 트랜잭션으로 보인다. 그 뒤의 변경이 그 안에 들어가기 때문이다.
  - Query > Commit·Roll Back과 입력한 `COMMIT`·`ROLLBACK`이 모두 끝낼 수 있고, 끝낸 대로 기록된다(`DBCTransactionManager.isStatementEndReported`).
  - 그 전에 다시 켜거나 Query > Auto-Commit으로 수동을 고르면 같은 트랜잭션이 이어진다. 드라이버는 이미 수동이라 아무것도 보내지 않으므로 방언이 옵션을 보낸다(`enterManualCommit`).
- **답이 없으면 아무것도 바꾸지 않고**, 트랜잭션 상태를 다음에 물을 때 함께 다시 묻는다.
- **이 세션만 바뀐다.** 다시 연결하면 연결에 설정한 방식이다.

#### 확인한 결과

| SQL Server | 전 | 지금 |
|---|---|---|
| 수동 커밋 창에서 끄고 `INSERT` | "Manual commit", 바로 커밋됨 | "Auto-commit", 바로 커밋됨 |
| 자동 커밋 창에서 켜고 `INSERT` | "Auto-commit", 열린 트랜잭션 | "Manual commit", 열린 트랜잭션 |
| `BEGIN TRAN`(한 번과 두 번), `INSERT` 뒤 켜기 | "Auto-commit" | "Manual commit", `@@TRANCOUNT` 그대로, 끊을 때 물음 |
| `INSERT` 뒤 끄기 | "Manual commit" | "Auto-commit", 열린 트랜잭션, 닫을 때와 끊을 때 물음 |
| 그 뒤 커밋이나 롤백(메뉴, 입력) | 끝남, 다음 `INSERT`는 "Manual commit"인데 커밋됨 | 끝남, 다음 `INSERT`는 "Auto-commit"이고 커밋됨 |

"단일 연결"의 세션을 함께 쓰는 SQL 스크립트 작업은 앞에 남은 방식을 그대로 받는다. 작업의 로그에는 커밋 방식을 쓰지 않는다.

| 작업 전 세션 | 작업(`INSERT` 두 파일) | 전 | 지금 |
|---|---|---|---|
| 수동 커밋, 창이나 앞 작업이 끔 | "자동 커밋" 꺼짐 | 커밋되고 묻지 않음, 창은 "Manual commit" | 커밋되고 묻지 않음, 창은 "Auto-commit" |
| 자동 커밋, 창이나 앞 작업이 켬 | "자동 커밋" 꺼짐 | 재지 않음 | 끝에서 물음, 고른 대로 저장되거나 되돌아감 |
| 자동 커밋, 창이 켬 | "자동 커밋" 켜짐 | 재지 않음 | 커밋됨, 끝나면 세션은 다시 수동 커밋 |
| 자동 커밋, 창이 켰지만 서버가 답하지 않음 | "자동 커밋" 꺼짐 | 재지 않음 | 끝에서 물음, 첫 문장 뒤의 답으로 창도 "Manual commit" |

보통 연결의 작업은 자기 세션을 새로 열어 앞의 방식을 받지 않는다. 스크립트 안에서 `INSERT` 뒤에 끄면 뒤의 문장과 파일도 그 트랜잭션에 들어가고, 끝에서 한 번 묻는다.
회귀 테스트는 실행하지 않았다.

#### 한계

- 서버가 답하지 않는 동안에는 창이 전의 방식을 보인다. 끈 뒤라면 "Manual commit"인데 커밋될 수 있다. 다음 답이 바로잡는다.
- 프로시저나 `EXEC('…')` 안의 `SET`은 그것이 끝나면 서버가 되돌리므로 볼 것이 없다.
- Babelfish와 Fabric 계열에는 묻지 않는다. 전과 같다(시험할 서버가 없음).
- jTDS와 13.4.0보다 오래된 Microsoft 드라이버(사용자가 드라이버를 바꾸면 sqljdbc4까지)는 확인하지 못했다.

### 다른 곳의 작업이 곧바로 보임 (2026-12-28, 작업 993, `chromite/task-993-transaction-state-at-once`)

#### 문제와 원인

"단일 연결"에서 Agent가 변경을 남긴 직후, 또는 같은 세션의 다른 창이 변경을 남긴 직후에 Roll Back을 누르면 아무 일도 없었다. 트랜잭션 상태는 곧바로 맞았지만, 쿼리 창은 자기 실행이 끝날 때와
1초 시계에서만 상태를 읽었고 Commit·Roll Back은 창이 읽어 둔 상태로 켜졌다. 끊기·닫기의 질문은 상태를 바로 읽어 이 동안에도 물었다.

#### 규칙

- **상태가 바뀌면 추적기가 알리고 창이 읽는다.** `QMTransactionTracker`가 문맥을 알리고(`QMUtils.addTransactionStateListener`), 그 문맥에서 도는 쿼리 창이 이미 아는 상태를 다시 보인다
  (`SqlEditorPanel.showOpenTransaction`): 상태 줄, Commit·Roll Back, 커밋 방식. 트랜잭션이 생길 때와 끝날 때 모두 같다.
- **서버에 묻는 일은 늘지 않는다.** 알림은 상태를 읽을 뿐이다. 트랜잭션이 끝난 뒤 세션의 DB·스키마를 다시 읽는 일은 1초 시계가 하던 대로 한다(`refreshOpenTransaction`).
- **작업이 끝났을 때 알린다.** 문장마다나 도는 스크립트 안의 커밋마다 알리지 않는다. 그동안은 같은 세션의 다른 창도 트랜잭션을 끝낼 수 없다.
- **앱의 읽기가 끝날 때도 알린다.** 문장이 도는 동안에는 Commit·Roll Back이 꺼져 있다. 창이 상태를 읽는 순간에 앱의 읽기(트랜잭션이 끝난 뒤의 기본 DB·스키마 읽기)가 돌고 있으면 단추가 꺼진 채 남으므로,
  그 읽기의 세션이 닫힐 때 다시 알린다(`QMTransactionTracker.handleSessionClose`). 서버에 묻는 조건은 그대로다.
- **50밀리초 동안의 알림은 한 번으로 보인다.** 기다리는 동안 온 알림은 시계를 미루지 않으므로, 커밋을 되풀이하는 Agent의 스크립트나 데이터 적재도 창을 1초에 스무 번 넘게 고치지 않고 표시도 늦추지 않는다.
- **수신자는 창마다 하나다.** 창이 닫힐 때 뺀다. 문맥이 아니라 추적기에 붙고 알림이 올 때 창의 지금 문맥과 견주므로, 연결을 바꾸거나 다시 연결하거나 문맥이 닫혀도 남는 것이 없다. 추적기의 잠금 밖에서 부르고,
  수신자의 오류는 기록만 하며 문장에 닿지 않는다.
- **열린 트랜잭션 목록과 트랜잭션 로그도 같은 알림을 받는다**(작업 1051). 목록은 모든 문맥, 로그는 자기 문맥의 알림에 다시 읽고, 기다리는 시간은 창과 같은 50밀리초다. 대화상자가 닫힐 때 수신자를 뺀다. 둘 다 이미 아는 상태만
  읽는다. H2의 `INSERT; COMMIT` 2,000번은 두 대화상자를 닫고 4.4~7.2초, 열고 4.2~9.8초다(번갈아 3번씩).
- **명령은 누를 때 상태를 새로 읽지 않는다.** 사용자가 보지 못한 트랜잭션을 끝낼 수 있기 때문이다. 보이던 트랜잭션이 이미 끝나고 다른 것이 시작됐으면 전처럼 아무것도 하지 않고 알린다.

#### 확인한 결과

시험 VM과 H2, 스크래치 작업 공간, "단일 연결". 상태가 바뀐 때부터 Roll Back 단추가 바뀔 때까지(밀리초, 중앙값과 최댓값, 전은 20번씩, 후는 60번씩, 1초 시계와 겹치지 않게 간격을 달리함).

| DB | 바꾼 곳 | 생김: 전 | 생김: 후 | 끝남: 전 | 끝남: 후 |
|---|---|---|---|---|---|
| H2 | Agent | 531, 844 | 52, 131 | 604, 848 | 52, 107 |
| H2 | 다른 창 | 547, 827 | 53, 56 | 580, 855 | 53, 57 |
| MariaDB | Agent | 443, 977 | 51, 67 | 426, 725 | 51, 87 |
| MariaDB | 다른 창 | 420, 841 | 183, 473 | 383, 676 | 110, 236 |
| SQL Server | Agent | 305, 802 | 52, 154 | 421, 860 | 51, 259 |
| SQL Server | 다른 창 | 377, 665 | 83, 315 | 421, 887 | 79, 268 |

- MariaDB와 SQL Server의 다른 창에서 남는 시간은 서버에 묻는 시간이다. 문장이 끝난 것은 곧바로 알지만 트랜잭션이 무엇을 쥐었는지는 서버의 답이 와야 정해지고, 알림은 그 뒤에 온다.
- 서버에 보낸 문장(MariaDB 세션의 `Questions`): `INSERT` 1,000개의 스크립트가 전과 후 모두 1,004개다. 아무것도 하지 않는 창에서는 10초 동안 알림이 0번이다.
- 걸린 시간: 한 앱에서 수신자를 뺀 것과 넣은 것을 번갈아 쟀다. H2의 `INSERT; COMMIT` 5,000번은 창에서 빼고 8.5~15.9초, 넣고 8.8~12.6초이고 Agent에서 빼고 8.4~19.2초, 넣고 8.8~13.0초다.
  UI 스레드가 쓴 시간은 창에서 빼고 7.3~9.7초, 넣고 7.5~9.6초이고 Agent에서 0.1초보다 짧다.
  창의 `INSERT` 10,000개는 빼고 84~120초, 넣고 92~96초다.
- 수신자가 오류를 내도 문장은 성공하고 다른 창은 상태를 보인다. 창을 닫으면 수신자가 하나 줄고, 끊고 다시 연결해도 늘지 않으며 새 세션의 상태를 보인다.

#### 남은 것

- 다른 창의 스크립트가 도는 동안에는 1초 시계가 상태를 보인다.

### 보낸 텍스트 안의 끝 (2026-12-15, 앱 변경 352, `chromite/transaction-end-records`)

#### 문제

트랜잭션을 DB에 물어볼 수 없는 연결(방언이 `JDBCTransactionProbe`가 아님)의 수동 커밋 세션에서, 앱의 기록은 문장이 트랜잭션을 끝냈는지를 보낸 글로만 안다.
쿼리 창은 자기 문장의 분류(`SQLQuery.getType()`, 앱 변경 313)로 알았지만 다른 경로는 그 분류를 지나지 않았다.

- A. SQLite가 아닌 연결(확인은 Altibase 7.3): Chromite Agent가 `runSql`·`runScript`로 보낸 `COMMIT`·`ROLLBACK`, SQL 스크립트 작업(`SQLScriptProcessor`)의
  `COMMIT` 뒤에도 기록이 열린 채였다. 상태 줄은 열린 트랜잭션을 보였고, Query > Commit·Roll Back은 아무것도 없는 트랜잭션에 작용했으며, 끊기 질문은 이미
  커밋된 작업을 "커밋하지 않은 트랜잭션"으로 물었다. Agent의 결과도 `transactionOpen` true와 "not committed"였다.
- B. SQLite: 앱 변경 315의 방언이 글의 첫 단어만 봐서, 주석 뒤의 끝(`/* … */ -- …` 다음 줄의 `COMMIT`·`END`)을 놓쳤다. 그 뒤 엔진은 자동 커밋이 되어
  뒤 문장이 사용자가 모르게 하나씩 커밋되고, Roll Back은 "no transaction is active"로 거절됐다. Agent `runSql`, F5 스크립트, 스크립트 작업이 모두 그랬다.

#### 근본 원인

끝 문장을 찾는 곳이 SQLite 방언 하나(`SQLiteSQLDialect.restoreTransaction`, 글의 첫 단어)뿐이었고, 문맥은 방언이 `JDBCTransactionRestore`일 때만 그곳을
불렀다(`JDBCExecutionContext.restoreEndedTransaction`). 그래서 다른 DB의 Agent·스크립트 작업 경로에는 끝을 찾는 곳이 없었고(A), SQLite는 글을 문장으로
나누지 않고 첫 단어만 봤다(B). 원인은 하나다: 끝을 찾는 규칙이 한 방언, 한 모양에만 있었다.

#### 고친 것 (`com.seizia.chromite.model.sql`, `com.seizia.chromite.model.jdbc`, `com.seizia.chromite.ext.sqlite`, `AgentSql` 주석)

- `SQLTransactionEnds.read(dataSource, text)`(`com.seizia.chromite.model.sql.exec`, 새 클래스): 드라이버가 받은 글을 쿼리 창과 같은 분리기
  (`SQLScriptParser.parseScript`)로 문장으로 나누고, 각 문장의 첫 단어를 방언의 토크나이저로 읽는다(주석·문자열은 건너뜀). 답은 셋이다.
  - 끝냈을 수 있다: 어느 문장이 `COMMIT`·`END`·`ROLLBACK`으로 시작한다(`ROLLBACK TO` 포함).
  - 모두 커밋이다: 그런 문장이 모두 `COMMIT`·`END`로 시작한다.
  - 확실한 끝: 글이 문장 하나이고 쿼리 창의 분류가 `COMMIT`이나 `ROLLBACK`이다(`ROLLBACK TO SAVEPOINT`, 접두어가 붙은 문장은 아님).
  세 단어가 글에 낱말로 하나도 없으면 나누지 않는다(문장마다 불리고, 데이터 적재는 행마다 문장 하나).
- `JDBCExecutionContext.readEndedTransaction`: 모든 문장 경로가 지나는 실행 끝(`statementExecuteEnded`, 문장 계층과 Agent의 직접 문장)에서 한 번 읽는다.
  - 물어볼 수 있는 DB(`JDBCTransactionProbe`: PostgreSQL, MariaDB·MySQL, SQL Server, Oracle): 읽지 않는다. 전과 같다.
  - SQLite(`JDBCTransactionRestore`): 끝냈을 수 있는 문장, 실패한 문장, 글을 모르는 문장 뒤에 방언이 `BEGIN`을 보내 본다(앱 변경 315). 커밋으로 기록하는
    것은 성공했고 끝낼 수 있는 문장이 모두 커밋일 때뿐이다. 방언은 글을 받지 않는다(`restoreTransaction(dataSource, connection, committed)`).
  - 그 밖의 DB: 보내는 것은 없다. 확실한 끝이 수동 커밋 연결에서 성공했을 때만 끝으로 본다(드라이버의 `getAutoCommit()`).
- 끝을 기록하는 때:
  - Agent의 직접 문장: 바로(앱 변경 315와 같은 길). `AgentSql`은 마지막 끝 뒤의 문장만 기록에 알리고(`recordSharedWork`), 결과의 `transactionOpen`은
    그 기록을 따른다.
  - 문장 계층(쿼리 창, F5, 스크립트 작업): 그 세션에 맡겨 둔다. 쿼리 창은 끝 문장 바로 뒤 `transactionEndedByStatement`를 부르고, 그 커밋·롤백이 전과 같이
    드라이버에 가며 끝을 기록한다(끝 행 하나). 부르지 않는 경로(스크립트 작업)는 그 세션의 다음 문장 앞이나 닫기에서 기록한다(`abortedEndMarkExpired`,
    문장 자신의 기록 뒤). 그 사이 다른 세션의 문장이 연결을 쓰면 기록하지 않는다(그 문장이 이미 기록에 셌을 수 있어, 끝이 그 작업을 숨길 수 있음).
- 새 설정·대화상자·문구는 없다. 쿼리 창의 분류와 `transactionEndedByStatement`(앱 변경 313)는 그대로다.

#### 문장 모양 (보낸 글 하나가 그 모양일 때)

| 모양 | SQLite(번들 드라이버) | 물어볼 수 없는 다른 DB(Altibase 등) | 물어볼 수 있는 DB |
|---|---|---|---|
| `COMMIT`, `ROLLBACK`, `ROLLBACK WORK` 하나(주석 뒤 포함) | 처리: `BEGIN`으로 다시 시작, 커밋/롤백 기록 | 처리: 성공했으면 커밋/롤백 기록 | DB의 답(바뀌지 않음) |
| `END`, `END TRANSACTION`, `COMMIT TRANSACTION`, `COMMIT WORK` | 처리(`COMMIT`·`END`로 시작: 커밋) | 알 수 없음: 쿼리 창 분류가 끝이 아님, 기록은 열린 채(묻는 쪽) | DB의 답 |
| `ROLLBACK TO SAVEPOINT` | 끝 아님: `BEGIN`이 거절되어 그대로 | 끝 아님 | DB의 답 |
| `SAVEPOINT`, `RELEASE` | 끝 아님(보내는 것 없음) | 끝 아님 | DB의 답 |
| 안에서 커밋하는 프로시저 호출 | 알 수 없음(SQLite에는 프로시저 없음) | 알 수 없음: 기록은 열린 채 | DB의 답 |
| 여러 문장 글(`UPDATE; COMMIT; UPDATE`, `COMMIT; BEGIN`) | 처리: 끝낼 수 있는 문장이 있으면 `BEGIN`을 보내 봄. 번들 드라이버의 `execute`는 첫 문장만 실행한다 | 알 수 없음: 어디까지 실행됐는지 모름, 기록은 열린 채 | DB의 답 |
| 끝 뒤에 따로 보낸 `BEGIN` | SQLite 오류(이미 다시 시작함, 앱 변경 315와 같음) | 문장이 시작한 트랜잭션은 다음 사용자 문장처럼 기록 | DB의 답 |
| 실패한 끝 문장 | 처리: `BEGIN`을 보내 봄, 끝났으면 롤백으로 기록 | 끝 아님: 기록은 열린 채 | DB의 답 |
| 트리거 본문의 `END`(`CREATE TRIGGER … BEGIN …; END`) | 끝 아님: `BEGIN`이 거절됨 | 끝 아님(확실한 끝이 아님) | DB의 답 |
| 자동 커밋 연결 | 보내는 것 없음 | 기록하지 않음 | 바뀌지 않음 |

"알 수 없음"은 끝났을 수 있지만 기록을 열린 채 둔다(트랜잭션 안전: 숨기지 않고 한 번 더 묻는 쪽). 그때 Commit·Roll Back은 아무것도 없는 트랜잭션에
작용할 수 있다.

#### 공유 트랜잭션에서 사용자에게 보이는 것

"단일 연결 사용" 연결에서 Agent의 `COMMIT`·`ROLLBACK`은 그 세션의 트랜잭션, 곧 사용자가 쿼리 창에서 한 작업도 끝낸다. 이 변경은 그 동작을 바꾸지 않는다.
Agent의 `runSql`은 연결의 규칙대로 묻거나 실행하고(기본 WRITE 확인), 끝낸 뒤에는 상태 줄 칸이 사라지고 Query > Commit·Roll Back이 꺼지며, 끊기·닫기가
더 묻지 않는다. Agent 결과는 `transactionOpen` false다. 사용자의 작업이 커밋됐는지 롤백됐는지는 쿼리 관리자 기록의 끝 행(committed true/false)에 남는다.

#### 확인 (고치기 전: 시작 커밋 736a275bb0의 빌드, 고친 빌드, 같은 앱 사본, 스크래치 작업 공간, 단일 연결 켬, 시험 개체 `chr_352_t`, AI 공급자 없음)

진실은 두 번째 연결(자동 커밋)이 읽은 값이고, SQLite는 같은 파일의 `BEGIN IMMEDIATE` 성공 여부도 본다. Agent는 `AIToolExecutor.execute`(CHAT, 공급자
없음), 스크립트 작업은 `SQLScriptProcessor`다. 드라이버는 SQLite 번들 드라이버(Xerial 3.54.1.0)와 Altibase 7.3 JDBC 드라이버다.

| 경로 (사용자 `UPDATE` 뒤) | 고치기 전 | 고친 뒤 |
|---|---|---|
| Altibase Agent `runSql` `COMMIT` → Query > Roll Back | 다른 연결은 커밋된 값을 봄, 기록 OPEN, 결과 `transactionOpen` true·"not committed", Roll Back이 아무것도 없는 것에 롤백 행 | 커밋 행 하나, 기록 NONE, `transactionOpen` false, Roll Back 꺼짐 |
| Altibase Agent `runSql` `ROLLBACK` | 사용자 값 롤백됨, 기록 OPEN | 롤백 행 하나, 기록 NONE, `transactionOpen` false |
| Altibase Agent `runSql` 주석 뒤 `COMMIT` | 기록 OPEN | 커밋 행 하나, 기록 NONE |
| Altibase Agent `runScript` `UPDATE; COMMIT` / `UPDATE; COMMIT; UPDATE` | 기록 OPEN(앞 호출까지 합쳐 셈) | 커밋 행 하나, 기록 NONE / 마지막 `UPDATE` 하나만 OPEN, Roll Back이 그것만 롤백 |
| Altibase 스크립트 작업 `UPDATE; COMMIT;` / `UPDATE; COMMIT; UPDATE;` | 커밋됐는데 기록 OPEN, 다음 작업이 같은 기록에 쌓임 | 커밋 행 하나, 기록 NONE / 마지막 `UPDATE` 하나만 OPEN |
| Altibase 끊기 질문(사용자 `UPDATE` 뒤 Agent `COMMIT`) | "커밋하지 않은 트랜잭션"을 물음 | 묻지 않고 끊음 |
| Altibase 쿼리 창 `COMMIT`·`ROLLBACK`, F5 `UPDATE; COMMIT; UPDATE`(앱 변경 313) | 끝 행 하나 | 같음(끝 행 하나, 드라이버 커밋·롤백도 전과 같이 감) |
| Altibase Agent `COMMIT WORK`, 실패한 `ROLLBACK TO SAVEPOINT`, `SAVEPOINT`·`ROLLBACK TO SAVEPOINT`, 여러 문장 글(드라이버가 문법 오류로 거절) | 기록 OPEN | 같음(기록 OPEN, 묻는 쪽). `COMMIT WORK`는 서버에서 커밋됨 |
| Altibase Agent 안에서 커밋하는 프로시저 `EXEC` | 이번에 재지 않음 | 기록 OPEN(묻는 쪽). 서버에서는 사용자의 `UPDATE`까지 커밋됨 |
| Altibase Agent `END`, `COMMIT TRANSACTION` | 이번에 재지 않음 | Altibase 문법 오류, 기록 OPEN |
| Altibase 자동 커밋 연결의 Agent `COMMIT` | 기록 없음 | 같음 |
| SQLite Agent `runSql` 주석(`/* */ --`) 뒤 `COMMIT` → 사용자 `UPDATE` → Roll Back | 커밋됐는데 기록 OPEN, 뒤 `UPDATE`가 바로 커밋, Roll Back 거절("no transaction is active") | 커밋 행 하나, 기록 NONE, 뒤 `UPDATE`는 트랜잭션 안(`SQLITE_BUSY`), Roll Back이 롤백 |
| SQLite F5 `UPDATE; /* */ -- … END; UPDATE` → Roll Back | 둘째 `UPDATE`까지 커밋, 기록 OPEN, Roll Back 거절 | 커밋 행 하나, 첫 값만 커밋, 둘째는 트랜잭션 안, Roll Back이 롤백 |
| SQLite 스크립트 작업 `UPDATE; /* */ -- … COMMIT; UPDATE;` | 같은 증상 | 같은 고침 |
| SQLite Agent 줄 주석 뒤 `COMMIT`, `runSql` `COMMIT; UPDATE`, 쿼리 창 주석 뒤 `COMMIT` | 끝 행 하나(첫 단어로 찾음, 쿼리 창은 앱 변경 313) | 같음 |
| SQLite Agent `END`, `COMMIT TRANSACTION` | 이번에 재지 않음(앱 변경 315의 첫 단어 규칙) | 커밋 행 하나, 기록 NONE, 뒤 `UPDATE`는 트랜잭션 안 |
| SQLite 트리거 본문의 `END`(선택 영역 한 문장) | 열린 채 | 같음 |
| SQLite Agent `SAVEPOINT`·`RELEASE`, `SAVEPOINT`·`ROLLBACK TO SAVEPOINT` | 이번에 재지 않음 | 열린 채, Roll Back이 롤백 |
| SQLite Agent `runSql` `UPDATE; COMMIT; UPDATE`(글 하나), 선택 영역 Ctrl+Enter 같은 글 | 드라이버가 첫 문장만 실행, 기록과 진실 모두 열림 | 같음(`BEGIN`은 거절됨) |
| SQLite Agent `runScript` `COMMIT; BEGIN` | 이번에 재지 않음 | 커밋 행 하나, 둘째 `BEGIN`은 SQLite 오류(이미 다시 시작함), 기록 OPEN(실패한 문장 하나) |

Agent 호출 바로 뒤의 상태 줄 표본은 기록보다 늦을 수 있다(주기 갱신, 앱 변경 315와 같음).

대조(DB에 물을 수 있는 PostgreSQL 17, SQL Server 2022, MariaDB 11, Oracle 26ai 1521; 수동 커밋 단일 연결 + 자동 커밋 두 번째 연결; 고치기 전 빌드와 고친
빌드를 각각 새로 띄운 앱에서): 입력한 `COMMIT`·`ROLLBACK`, 사용자 `UPDATE` 뒤 Agent `runSql` `COMMIT`·`ROLLBACK`·주석 뒤 `COMMIT`, Agent `runScript`
`UPDATE; COMMIT`, 스크립트 작업 `UPDATE; COMMIT;`, F5 `UPDATE; COMMIT; UPDATE`, 각각 그 뒤 Query > Roll Back. 명령, 다른 연결이 읽은 값, 끝 행, 사용자 문장
기록, 도구 결과, `sharedOpen`, 기록 상태 줄(PostgreSQL 104줄, SQL Server 101줄, MariaDB 104줄, Oracle 104줄)은 네 DB 모두 차이 0줄이었다. 다른 것은 Agent가
트랜잭션을 끝낸 직후의 표본뿐이었다: Query > Roll Back 메뉴가 아직 켜져 있어 "Nothing was done" 대화상자가 뜬 것(고치기 전 PostgreSQL 2, MariaDB 2, Oracle 1번,
고친 뒤 0번)과 추적기의 `pending` 표본(양쪽 방향 모두 나옴). 모두 기록이 이미 NONE인 때의 갱신 시점 차이이고, 물어볼 수 있는 방언은 `readEndedTransaction`
첫 줄에서 돌아가므로 보내거나 기록하는 것이 없다. 앱 로그의 "ended the transaction" 줄도 네 DB 실행 동안 하나도 없었다.

#### 남은 것 (보고만)

- `COMMIT WORK`, 안에서 커밋하는 프로시저, 여러 문장을 한 글로 보낸 것은 SQLite 밖의 물어볼 수 없는 DB에서 끝났어도 기록이 열린 채다(묻는 쪽). 쿼리 창도
  `COMMIT WORK`를 끝으로 보지 않는다(앱 변경 313의 분류).
- 번들 SQLite 드라이버의 `Statement.execute`와 준비된 문장은 여러 문장 글의 첫 문장만 실행하고 나머지를 말없이 버린다(Agent `runSql`, 쿼리 창의 선택 영역
  Ctrl+Enter). 기록과 서버는 같이 맞지만, 사용자는 뒤 문장이 실행되지 않았다는 것을 듣지 못한다.
- 물어볼 수 있는 방언을 쓰지만 그 서버에 질의가 없는 서버 형식(방언의 `probeTransaction`이 null)은 이 변경의 읽기를 지나지 않아 전과 같다.
## 늦은 취소 (2026-12-07, 앱 변경 297, `chromite/late-cancel-next-statement`)

### 문제

중지(작업 취소)는 `AbstractJob.canceling`이 그 순간 가장 안쪽 블록을 잡아 비동기 작업 "Operation cancel"(`AbstractJob.JobCanceler`)로 드라이버에 보낸다.
작업은 블록이 끝났는지 보지 않고(작업 전체가 끝났는지만 봄) 보내므로, 취소가 서버에 닿을 때 연결은 이미 **같은 세션의 다음 호출**을 실행하고 있을 수 있었다.
문장을 취소하면 PostgreSQL 수동 커밋 트랜잭션은 중단되고, 세이브포인트 문장(`RELEASE SAVEPOINT` 등)이 멈추면 사용자의 트랜잭션이 끝까지 못 쓰게 된다.

고치기 전 측정(시험 VM, 스크래치 작업 공간, 시험 개체 `chr_297`, 스크립트로 작업을 직접 취소, OS 입력 없음):

| DB | 길 | 고치기 전 | 고친 뒤 |
|---|---|---|---|
| PostgreSQL | 메타데이터 문맥의 작업, 문장 사이에서 취소(세션 블록 → `cancelQuery`), 1–35 ms 뒤 시작한 다음 문장 | 8/8 "canceling statement due to user request" | 8/8 정상(다음 문장이 0.1–0.2초 늦게 시작) |
| PostgreSQL | 같은 작업, 문장 안에서 취소(문장 블록) | 늦은 취소 없음(pgjdbc 문장 취소가 끝난 문장을 무시) | 같음 |
| PostgreSQL | 쿼리 창 중지 바로 뒤 실행(9번) | 다음 문장 0/9 | 0/9 |
| PostgreSQL | 창 세션의 `RELEASE SAVEPOINT` 바로 앞 취소(10번) | 0/10(서버에서 마이크로초라 창이 좁음) | 0/10, 트랜잭션 그대로 |
| MariaDB | 문장 끝 직전 7–41 ms에 취소(문장 블록 → `KILL QUERY`), 바로 이은 다음 문장 | 3/3 "Query execution was interrupted" | 0/3 |
| MariaDB | 쿼리 창 중지 바로 뒤 실행(9번) | 1/9(중지 63 ms 뒤 시작한 문장) | 0/9 |
| SQL Server, Oracle | 메타데이터 문맥의 작업(문장 끝 ±160 ms) | 늦은 취소 없음 | 같음 |

`KILL QUERY`와 `cancelQuery`는 두 번째 연결로 0.1–0.14초 뒤 서버에 닿는다(창). 취소를 요청하기 **전에** 시작한 문장(그 순간의 블록)은 고친 뒤에도 전처럼 멈춘다.

### 규칙

취소는 **요청한 그 호출에만** 닿는다(`JDBCExecutionContext.sendCancel`).

- 문맥(연결)마다 취소 관문이 있다. 취소는 관문을 쥔 채 대상이 아직 진행 중인지 보고 보낸다. 추적하는 드라이버 호출(문장 실행·결과 열기·다음 결과로 넘어가기·
  문장 닫기(2026-12-12, 아래 "실행이 돌아온 뒤의 중지"), 트랜잭션 관리자와 세션의 자동 커밋·저장점·저장점 해제·커밋·롤백)은 관문을 지나서 시작하므로,
  보내는 동안 다음 호출이 시작하지 않는다.
- 문장 블록의 취소: 그 문장이 아직 드라이버 호출 안에 있을 때만 보낸다.
- Chromite Agent 문장의 취소(채팅 중지, MCP 취소 알림, `cancelQuery`)도 같은 관문을 지난다(2026-12-07, 앱 변경 303, 아래 "Chromite Agent 문장").
  에이전트 문장도 문맥의 실행 중인 문장 목록에 들어, 다른 세션의 문장 뒤에서 기다리는 문장에는 쿼리 창 문장처럼 취소를 보내지 않는다(#161 규칙,
  앱 변경 308, 아래 "공유 세션의 에이전트 문장").
- 다른 세션의 문장 뒤의 문장은 드라이버가 아니라 앱에서 기다리고, 그동안의 취소는 드라이버에 아무것도 보내지 않고 기다림을 끝낸다. 문장은 실행되지
  않는다. "단일 연결 사용" 연결만이 아니라 두 세션이 서로 다른 스레드에서 문장을 실행하는 모든 문맥(메타데이터 문맥, 쿼리 창이 함께 쓰는 주 문맥 등)에
  적용된다(2026-12-08, 앱 변경 309, 아래 "기다리는 문장의 취소"의 "적용 범위").
- 세션 블록의 취소(`cancelCurrentExecution`: PostgreSQL `cancelQuery`, Oracle `Connection.cancel`, 연결 취소가 없는 드라이버는 그 세션이 연 문장들의
  `Statement.cancel()`(2026-12-12, 아래 "결과를 읽는 중의 중지")): 어느 세션의 추적 호출도 진행 중이 아닐 때만 보낸다.
  세션이 가장 안쪽 블록이면 그 세션의 문장은 실행 중이 아니었으므로, 그때 도는 추적 호출은 취소를 요청한 뒤에 시작했거나 다른 세션의 것이다(#161).
  추적하지 않는 호출(`DatabaseMetaData`, 결과 읽기)은 전처럼 취소된다.
- 커밋·롤백·저장점 호출은 세션 취소로 멈추지 않는다(짧고, 멈추면 트랜잭션이 깨짐).
- 세션을 닫거나 트랜잭션을 끝내지 않는다. 기다림은 호출 쪽과 취소 쪽 모두 10초(`CANCEL_GATE_TIMEOUT_MS`, pgjdbc가 취소 보내기를 포기하는 시간)까지이고,
  넘으면 호출은 그냥 시작하고 취소는 보내지 않는다(디버그 로그).

### 한계

- 추적하지 않는 호출(메타데이터 읽기, 결과 읽기)이 취소를 요청한 **뒤에** 같은 문맥에서 시작하면 PostgreSQL·Oracle의 세션 취소가 그것을 멈출 수 있다.
- 중지가 작업의 다음 문장 바로 앞(문장 사이)에 눌리면 그 문장은 이제 멈추지 않는다. 전에는 PostgreSQL에서만 늦은 `cancelQuery`가 우연히 멈췄다(MariaDB·SQL Server
  ·Oracle은 전에도 멈추지 않음). 쿼리 창 스크립트는 문장마다 취소를 보고 멈춘다(`SQLQueryExecuteJob`).
- 기본 `cancelCurrentExecution`의 스레드 인터럽트는 이제 일어나지 않는다(블록 스레드는 추적 호출 안에서만 있고, 세션 취소는 추적 호출이 없을 때만 감).
  드라이버 시험에서 인터럽트는 PostgreSQL·MariaDB·SQL Server 문장을 멈추지 못하고 다음 호출의 스레드에 인터럽트 표시만 남겼다. 그래서 기본 구현은
  드라이버에 아무것도 보내지 않았다고 답하고(false), 세션이 연 문장들의 취소를 보낸다(아래 "결과를 읽는 중의 중지").
- 관문은 문맥 안의 연결에만 적용된다. 쿼리 창마다 별도 연결이면 다른 창의 문장은 원래 닿지 않는다.

### 확인 (2026-12-07, 고친 빌드, 같은 방법)

- 위 표의 "고친 뒤". 취소를 요청하기 전에 시작한 문장은 네 DB 모두 전처럼 멈췄다(PostgreSQL·MariaDB·SQL Server·Oracle 각 1–5건).
- 긴 문장의 쿼리 창 중지(10초 대기 문장, 1.5초에 중지 → 다시 실행할 수 있게 되기까지): PostgreSQL 115 → 121 ms, MariaDB 217 → 204 ms, SQL Server 201 → 128 ms,
  Oracle 4783 → 4766 ms(Oracle은 대기 함수가 끝나는 틈에 멈춤).
- 결과 표 저장 취소(30행 추가, 마지막 문장에서 취소, PostgreSQL 3번): 측정한 빌드에서 고치기 전과 같았다(같은 트랜잭션이 열린 채 30행, 표는 변경 30개를 유지).
  측정한 빌드(10415c236a)에는 앱 변경 295("취소한 저장")가 없었다(290·293만 있었음). 295가 바꾼 취소한 저장의 끝은 이 측정에 들지 않는다.
- 회귀 테스트는 실행하지 않았다.

### 실행이 돌아온 뒤의 중지 (2026-12-12, 앱 변경 325, `chromite/query-cancel-running-statement`)

#### 문제

SQL Server 쿼리 창에서 문장마다 오류가 나는 끝나지 않는 루프(예: `SET IDENTITY_INSERT … ON` 뒤 열 목록에 ID가 없는 `INSERT`를 되풀이하는 `WHILE`)를
중지하면 창이 "취소하는 중"에 머물고 중지 단추가 꺼진 채 서버의 요청이 계속 돌았다. 다른 세션에서 그 세션을 끝내야(`KILL`) 멈췄다.

#### 원인

- SQL Server는 execute가 돌아온 뒤에도 배치의 나머지를 실행하며 결과와 오류를 보낸다. 드라이버는 그것을 `Statement.getMoreResults`, 결과 읽기,
  `Statement.close`(남은 응답을 끝까지 읽음) 안에서 읽는다. 끝나지 않는 배치에서는 이 호출들이 끝나지 않는다.
- 중지는 그 순간 가장 안쪽 블록 하나에만 한 번 취소를 보낸다(`AbstractJob.canceling`). 문장의 블록과 추적하는 드라이버 호출은 execute와 결과 열기에만
  있었으므로 위 호출 중에는 가장 안쪽 블록이 세션이었다. 세션 취소(`JDBCConnectionImpl.cancelBlock` → `cancelCurrentExecution`)는 SQL Server와
  MariaDB/MySQL에서 블록 스레드 인터럽트뿐이고 그 스레드는 추적 호출 안에서만 있으므로 아무것도 보내지 않았다. 드라이버의 `Statement.cancel()`은 이때도
  배치를 멈출 수 있었다(mssql-jdbc는 지금 명령에 attention을 보냄).
- 스크립트의 오류 넘어 읽기(`SQLBatchErrors`)는 취소된 모니터를 보고 다음 결과 읽기를 멈추지만, 이어지는 닫기가 남은 응답을 끝없이 읽었다(스레드 덤프:
  `SQLQueryExecuteJob.closeStatement` → `JDBCStatementImpl.close` → `SQLServerStatement.closeInternal` → `TDSCommand.close` → `getNextResult`).
- PostgreSQL·Oracle은 세션 취소가 연결 단위 취소(`cancelQuery`, `Connection.cancel`)라 같은 자리에서도 멈췄다.

#### 고친 것 (`com.seizia.chromite.model.jdbc`)

`JDBCStatementImpl.getMoreResults()`·`getMoreResults(int)`와 `close()`의 드라이버 닫기를 execute·결과 열기처럼 그 문장의 블록 안, 추적하는 드라이버 호출로
부른다(`callTracked`). 그동안의 중지는 문장 블록의 취소가 되어 관문 아래에서 `Statement.cancel()`을 보낸다(297 규칙 그대로: 그 호출이 진행 중일 때만).
드라이버 호출이 없는 문장(`JDBCFakeStatementImpl`, `waitsForConnection()`이 false)의 닫기는 전처럼 추적하지 않는다. 세션을 닫거나 커밋·롤백하지 않는다.

이 문장을 쓰는 모든 경로가 같다: 쿼리 창 실행(F5)과 SQL 스크립트 작업(`SQLScriptProcessor`의 `SQLBatchErrors.nextResults`), 데이터 내보내기와 결과 표 읽기의
문장 닫기, `JDBCStatement`로 `getMoreResults`를 부르는 SQL Server 실행 계획(`SQLServerQueryPlanner`)·SQL Server Agent 작업 읽기(`SQLServerAgentSql`)·
유지 관리(`MaintenanceDialect`). 드라이버 문장을 직접 쓰는 곳(SQL Server 실행 추적·백업 복원, Chromite Agent 도구)은 이 경로를 지나지 않아 바뀌지 않는다.

#### 확인 (시험 VM, 스크래치 작업 공간, 시험 DB `chr_325`, 자동 커밋, 실행 8초 뒤 중지, 서버 요청은 다른 세션에서 2초마다 봄)

| DB | 문장 | 고치기 전 | 고친 뒤 |
|---|---|---|---|
| SQL Server 2022 | 오류가 나는 루프(위), 단추·메뉴·Alt+Pause | 45초 넘게 "취소하는 중", 중지 꺼짐, 메시지 없음, 서버 요청 계속(열린 트랜잭션 0). 다른 세션에서 끝냄 | 셋 다 0.3초에 "쿼리가 취소되었습니다", 다음 폴링부터 요청 없음, 같은 세션(SPID)으로 다음 문장 실행, 행 0 |
| SQL Server | 같은 루프, `BEGIN TRANSACTION`과 `INSERT` 1행 뒤 | (측정 안 함) | 0.3초에 멈춤, `@@TRANCOUNT` 1, 행 1 그대로(롤백되지 않음), 상태 표시줄 "열린 트랜잭션 (변경 있음)". 입력한 `ROLLBACK`으로 끝냄 |
| SQL Server | `WAITFOR DELAY '00:01:00'`, 큰 교차 조인 `COUNT_BIG`, 오류 없는 `WHILE 1 = 1` | 0.3초(단추·메뉴·키) | 0.3초 |
| SQL Server | 여러 결과와 중간 오류(`SELECT 1`, `SELECT 1/0`, `SELECT 2`) | — | 결과 2개, 오류 메시지 8134, 전과 같음 |
| PostgreSQL 17 | `pg_sleep(60)`, `generate_series` 교차 조인, 끝없는 `DO` 루프 | 0.3초 | 0.3초 |
| MariaDB 11.8 | `SLEEP(60)`, 시퀀스 교차 조인, 끝없는 `BEGIN NOT ATOMIC` 루프 | 0.3–0.5초 | 0.5초 |
| Oracle 26ai | `DBMS_SESSION.SLEEP(60)`, `CONNECT BY` 교차 조인, 끝없는 PL/SQL 루프 | 4.4초, 0.3초, 0.3초 | 1.3초, 0.3초, 0.3초 |

#### 한계

- 결과 값을 읽는 중의 중지와 문장의 두 호출 사이(다음 결과 읽기가 돌아오고 다음 호출이나 닫기가 시작하기 전)에 눌린 중지는 세션 블록에 간다. SQL Server·
  MariaDB/MySQL에서는 세션이 연 문장의 `Statement.cancel()`이 이것을 멈춘다(2026-12-12, 아래 "결과를 읽는 중의 중지").
- 회귀 테스트는 실행하지 않았다.

### 결과를 읽는 중의 중지 (2026-12-12, 앱 변경 328, `chromite/query-cancel-during-read`)

#### 문제

SQL Server 쿼리 창에서 행을 읽는 동안(서버가 다음 행이나 긴 값의 나머지를 늦게 보낼 때) 중지하면 창이 "취소하는 중"에 머물고 중지 단추가 꺼진 채 서버의
요청이 끝까지 돌았다. 다른 세션에서 그 세션을 끝내야(`KILL`) 멈췄다. 데이터 내보내기·결과 표처럼 페치 크기를 쓰는 읽기는 MariaDB/MySQL에서도 같았다.

#### 원인

- 결과 읽기(`ResultSet.next`, `getObject` 등)는 추적하는 드라이버 호출이 아니므로 그동안의 가장 안쪽 블록은 세션이다. 세션 취소
  (`JDBCConnectionImpl.cancelBlock` → `JDBCDataSource.cancelCurrentExecution`)는 PostgreSQL·Oracle만 연결 단위 취소를 보내고, 나머지 드라이버는 블록 스레드
  인터럽트뿐이었다. 블록 스레드는 추적 호출 안에서만 있으므로 아무것도 보내지 않았다.
- 드라이버가 읽는 자리(스레드 덤프):
  - mssql-jdbc는 행을 4 KB 패킷으로 받고 긴 값(`varchar(max)`)은 `getObject`에서 읽는다(`SQLServerResultSet.getObject` → `PLPInputStream`).
    쿼리 창의 `ResultSetGridReceiver.fetchRow` 자리, 내보내기·결과 표의 `JDBCResultSetImpl.getAttributeValue` 자리 모두 같다.
  - MariaDB Connector/J는 페치 크기가 없으면 execute 안에서 결과를 모두 받는다(추적 호출이라 중지가 전에도 닿음). 페치 크기가 있으면
    (`DatabaseProducerSettings`의 내보내기 기본 10000, 결과 집합 페치 크기 설정) `next`에서 다음 묶음을 기다린다.
  - pgjdbc는 자동 커밋이면 execute 안에서 모두 받고, 수동 커밋과 페치 크기면 커서로 `next`에서 받는다. ojdbc는 미리 받은 행 뒤를 `next`에서 받는다.
    둘 다 세션 취소가 연결 단위 취소라 멈췄다.
- 쿼리 창의 읽기 반복은 행 사이에서 취소를 보고 멈추지만, 이어지는 `ResultSet.close`(추적하지 않음)도 SQL Server에서 남은 응답을 읽어 같은 자리에서 기다렸다.

#### 두 방법의 비교

1. 결과 읽기를 추적하는 방법(`callTracked`처럼 `next`와 값 읽기마다 문장 블록과 관문): 같은 앱 안에서 앱의 기본 요소(모니터 블록, 관문, 표시)를 그대로
   두르고 50만 칸을 읽어 비교했다(PostgreSQL, 자동 커밋, 각 5번 두 차례, 칸당 ns, 첫 번째 실행은 JIT 때문에 뺌).

   | 결과 | 추적 없음 | `next`만 | `next`와 값 |
   |---|---|---|---|
   | 1열 50만 행 | 22–81 | 41–53 | 63–113 |
   | 10열 5만 행 | 16–20 | 18–30 | 37–63 |

   값까지 추적하면 칸당 약 2배가 되고, SQL Server는 값 읽기(`getObject`)에서 기다리므로 `next`만으로는 부족하다. 또 문장 블록의 취소는 `Statement.cancel()`인데,
   pgjdbc의 커서 읽기와 MySQL Connector/J의 스트리밍 읽기에서 `Statement.cancel()`은 아무것도 멈추지 않았다(문장 상태가 이미 끝남, 60초 대기). 지금은
   PostgreSQL이 세션 취소(`cancelQuery`)로 멈추므로 PostgreSQL 커서 읽기가 나빠진다. 두 호출 사이와 `ResultSet.close`도 여전히 세션에 간다.
2. 세션 취소가 그 세션이 연 문장에 `Statement.cancel()`을 보내는 방법: 읽기 경로에 아무것도 더하지 않는다(문장을 열고 닫을 때 집합에 넣고 빼기만). 세션
   취소는 이미 관문 아래에서 어느 추적 호출도 없을 때만 가므로, 그 순간 세션의 문장은 결과를 읽고 있거나 쉬고 있다. 쉬는 문장의 취소가 뒤 문장에 닿는지
   드라이버마다 따로 쟀다: 결과를 끝까지 읽은 문장 X에 `cancel()` 뒤 같은 연결의 새 문장과 X 다시 실행(1초 걸리는 문장, 자동 커밋·수동 커밋, 각 3번).
   SQL Server, MariaDB(MariaDB 11.8, MySQL 8.4에 MariaDB 드라이버), MySQL Connector/J 8.2, PostgreSQL, Oracle 모두 뒤 문장 12번 중 멈춘 것 0.

2를 골랐다. 1은 읽기 비용과 PostgreSQL 커서 읽기의 회귀가 있고, 2는 같은 결과를 그 비용 없이 낸다.

#### 고친 것 (`com.seizia.chromite.model.jdbc`)

- `JDBCStatementImpl`: 드라이버 문장을 연 뒤(`waitsForConnection()`인 문장) 세션에 알리고, 닫기의 추적 호출 안에서 뺀다. 세션 취소는 추적 호출이 없을 때만
  보내므로 닫는 중이거나 닫힌 문장의 취소를 보내지 않는다.
- `JDBCConnectionImpl.cancelBlock`: `cancelCurrentExecution`이 false면(드라이버에 연결 취소가 없음) 같은 관문 아래에서 세션이 연 문장마다
  `JDBCDataSource.cancelStatementExecute`를 부른다.
- `JDBCDataSource.cancelCurrentExecution`의 기본(스레드 인터럽트만)은 false를 돌려준다. PostgreSQL·Oracle의 연결 취소는 true 그대로라 바뀌지 않는다.

세션을 닫거나 커밋·롤백하지 않는다. 열린 트랜잭션은 그대로 열려 있고 상태 줄에 보인다. 읽은 행은 지금까지처럼 중단된 읽기로 남는다.

같은 세션 취소를 쓰는 경로가 모두 같다: 쿼리 창 실행, SQL 스크립트 작업, 결과 표 읽기, 데이터 내보내기(`JDBCStatementImpl`로 읽는 모든 곳). 메타데이터 읽기의
세션 취소도 그 세션이 연 문장의 취소를 보낸다(#161 규칙 그대로: 다른 세션의 추적 호출이 있으면 보내지 않음). Chromite Agent 도구는 드라이버 문장을 직접 쓰고
읽기까지 자기 추적 구간으로 두므로 바뀌지 않는다. 긴 값을 나중에 읽는 값 보기(내용 편집기)는 확인하지 않았다.

#### 확인 (시험 VM, 스크래치 작업 공간, 시험 DB `chr_328`, 실행 8초 뒤 중지, 서버 요청은 다른 세션에서 2초마다 봄)

| DB | 읽기 | 고치기 전 | 고친 뒤 |
|---|---|---|---|
| SQL Server 2022 | 쿼리 창, 8000자 3행 뒤 오래 걸리는 집계 행 | 5·20·60초에 요청 실행 중, "취소하는 중", 중지 꺼짐. 다른 세션에서 `KILL`해야 끝남 | 0.3초에 "쿼리가 취소되었습니다", 3행 남음, 다음 폴링부터 요청 없음, 같은 SPID로 다음 문장 실행 |
| SQL Server | 같은 읽기, `BEGIN TRANSACTION`과 `INSERT` 1행 뒤 | 같음(5분 넘게 실행 중, 열린 트랜잭션 1) | 0.3초에 멈춤, `@@TRANCOUNT` 1, 행 1 그대로, 상태 줄 "열린 트랜잭션 (변경 있음)". 입력한 `ROLLBACK`으로 끝냄 |
| SQL Server | 작업 읽기(`getAttributeValue`), 같은 문장 | 30초 뒤에도 `getObject`에서 읽는 중, 요청 실행 중 | 다음 폴링부터 요청 없음, 읽기 끝 |
| MariaDB 11.8 | 작업 읽기, 페치 크기 1, 100만 자 3행 뒤 `SLEEP(60)` | `next`에서 30초 넘게 읽는 중, 요청이 `SLEEP`이 끝날 때까지 실행 | 다음 폴링부터 요청 없음, 오류 1317(중단됨), 3행 |
| MySQL 8.4(MariaDB 드라이버) | 같은 읽기, `SLEEP(40)` | 같음(취소 32초 뒤 스스로 끝남) | 다음 폴링부터 요청 없음, 오류 1317 |
| MariaDB | 쿼리 창, `SLEEP` 행(execute 안) | 0.5초 | 0.5초, 같은 연결로 다음 문장 |
| PostgreSQL 17 | 쿼리 창(자동 커밋), 수동 커밋 커서 작업 읽기(페치 크기 1) | 0.3초, 3초 안 | 0.3초, 3초 안(바뀌지 않음) |
| Oracle 26ai | 작업 읽기, 페치 크기 10, 25행 뒤 오래 걸리는 집계 | ORA-01013, 다음 폴링부터 요청 없음 | 같음 |

MySQL Connector/J(mysql8 드라이버)는 앱에서 확인하지 못했다(시험 앱에 드라이버 파일이 없음). 드라이버만 따로 쟀을 때 스트리밍 읽기 중의
`Statement.cancel()`은 아무것도 멈추지 못했으므로 그 드라이버의 읽기 중 중지는 고친 뒤에도 서버에 닿지 않는다.

#### 한계

- MySQL Connector/J의 스트리밍 읽기(위). 드라이버의 취소가 읽기 중에 아무것도 보내지 않는다.
- 쉬는 문장의 취소가 뒤 문장에 닿지 않는 것은 위 다섯 드라이버에서만 쟀다. 다른 드라이버(연결 취소가 없는 모든 드라이버)도 세션 취소에서 열린 문장의
  `Statement.cancel()`을 받는다.
- 한 문맥을 두 세션이 쓸 때 이 세션의 중지가 다른 세션의 읽기를 멈추던 것은 2026-12-26에 고쳤다("다른 세션이 결과를 읽는 동안").
- 회귀 테스트는 실행하지 않았다.

### Chromite Agent 문장 (2026-12-07, 앱 변경 303, `chromite/agent-sql-cancel-gate`)

에이전트 SQL 도구(`AgentSql`, `model.ai.tools`)는 `JDBCSession.getOriginal()`의 JDBC 연결에 직접 문장을 만들어 실행한다. 그래서 그 문장은
`JDBCStatementImpl`을 지나지 않고 관문의 추적 호출로 잡히지 않았으며, 취소 셋(채팅 중지: `AbstractJob`의 가장 안쪽 블록을 비동기 "Operation cancel"로,
MCP `notifications/cancelled`: `AIMcpServer.cancel`이 모니터의 모든 블록을, `cancelQuery`: `AgentSql.cancelRunning`)이 모두 `Statement.cancel()`을
바로 불렀다. 문장이 끝난 뒤 도착한 MariaDB `KILL QUERY`가 같은 에이전트 세션의 다음 문장을 멈췄다.

- 규칙: 문장마다 `Runner.track`의 true부터 false까지(실행과 결과 읽기)가 관문이 추적하는 호출 하나다(`AgentSql.StatementBlock`). 취소는 관문을 쥔 채
  그 구간 안일 때만 `Statement.cancel()`로 간다(`JDBCExecutionContext.sendCancel`, 세 취소 모두). 구간의 끝도 관문을 지나므로, 보내는 중인 취소가
  돌아올 때까지 문장이 끝나지 않는다. 에이전트가 문장 뒤에 부르는 것(다음 문장, 읽기 호출의 롤백·자동 커밋 복원, 쓰기 뒤 트랜잭션 확인 질의)은 대부분
  관문이 추적하지 않는 JDBC 직접 호출이라, 다음 호출의 시작에서 기다리는 쿼리 창 방식만으로는 막지 못한다.
- 구간이 추적 호출이므로, 그동안 같은 문맥의 세션 취소(MCP 취소가 함께 보내는 에이전트 세션 블록의 취소, 공유 세션이면 쿼리 창 세션의 취소)는 보내지
  않는다. 문장 취소가 그 문장을 멈춘다.
- 결과 읽기(`getMoreResults` 포함)도 구간 안이라 전처럼 취소된다(쿼리 창 문장은 실행과 결과 열기만 추적한다). 에이전트 취소가 전에 닿던 곳을 줄이지 않으려는 것이다.
- 보내는 것은 전과 같은 `Statement.cancel()`이다(데이터 원본의 `cancelStatementExecute`는 래퍼 문장을 받으므로 쓰지 않음).

측정(시험 VM, 스크래치 작업 공간, 도구 코드 경로를 직접 부름(`AgentSql.run` NATIVE, `Runner.execute`로 A = 0.5초 대기, 바로 뒤 B = 2초 대기), AI 공급자 없음,
A 시작 뒤 400–560 ms에 10 ms 간격으로 17번씩 취소). "늦은 취소"는 A가 실행 중일 때 요청한 취소로 A는 정상으로 끝나고 B가 멈춘 경우다:

| DB | 채팅 중지(작업) | MCP 취소 | `cancelQuery` |
|---|---|---|---|
| MariaDB | 7 → 0 | 6 → 0 | 6 → 0 |
| PostgreSQL | 0 → 0 | 3 → 0 (세션 블록의 `cancelQuery`) | 0 → 0 |
| SQL Server | 0 → 0 | 0 → 0 | 0 → 0 |
| Oracle | 0 → 0 | 0 → 0 | 0 → 0 |

- 고친 뒤 B를 추적하지 않는 JDBC 직접 호출로 바꿔도(롤백·확인 질의와 같은 처지) MariaDB 작업·MCP, PostgreSQL MCP 모두 0/17.
- A 실행 중에 보낸 취소가 A가 끝난 뒤 닿으면 이제 아무것도 멈추지 않는다("효과 없음", MariaDB 11–12/17). B 실행 중에 요청한 취소는 B를 멈춘다(네 DB 모두).
- 긴 문장(10초 대기, 1.5초에 취소 → 호출이 돌아오기까지, 작업/MCP/`cancelQuery`): MariaDB 165/139/139 → 189/213/206 ms(끝에서 `KILL QUERY`가
  돌아오기를 기다림), PostgreSQL 124/61/125 → 89/119/120 ms, SQL Server 123/15/117 → 16/127/126 ms, Oracle 4571/1664/1658 → 1576/770/1672 ms
  (Oracle은 대기 함수가 끝나는 틈에 멈춰 흩어짐). 에이전트 SQL 경로에는 도구 자체의 시간 제한이 없다(`setQueryTimeout`도 쓰지 않음).
- 회귀 테스트는 실행하지 않았다.

### 공유 세션의 에이전트 문장 (2026-12-07, 앱 변경 308, `chromite/agent-cancel-shared-session`)

"단일 연결 사용"(`isForceUseSingleConnection`) 연결에서 에이전트는 격리 문맥 없이 쿼리 창과 같은 기본 문맥, 같은 JDBC 연결에서 실행한다
([ai-agent.md](ai-agent.md) "실행 문맥"). 에이전트의 문맥별 잠금은 에이전트 호출끼리만 막고, 쿼리 창 문장이 실행 중이어도 에이전트 호출을 막는 것은
없다. 그래서 한쪽 문장이 실행 중일 때 시작한 다른 쪽 문장은 드라이버 안에서 연결을 기다린다. 에이전트 문장은 `JDBCStatementImpl`을 지나지 않아
#161의 실행 중인 문장 목록(`JDBCExecutionContext.isServingOtherSession`)에 없었고, PostgreSQL(백엔드 취소 요청)과 MariaDB(`KILL QUERY`)의 문장 취소는
연결이 지금 실행하는 것을 멈춘다.

- 규칙: 에이전트 문장의 구간(`Runner.track` true부터 false까지)은 호출 세션의 실행 중인 문장으로 문맥에 알려진다
  (`JDBCExecutionContext.statementExecuteStarted(Object, DBCSession)`, 관문 안에서 구간 표시와 함께). 에이전트 문장의 취소는 구간 안이고 **연결이 다른
  세션의 문장을 먼저 실행하고 있지 않을 때만** 보낸다(`AgentSql.StatementBlock.cancel`). 쿼리 창 문장의 취소(`JDBCStatementImpl.cancelBlock`)는 원래
  규칙 그대로 에이전트 문장을 먼저 본다. 두 방향 모두 막힌다.
- 기다리던 문장은 이제 앱에서 기다리고, 그동안의 취소(쿼리 창 중지, 채팅 중지, MCP 취소, `cancelQuery`)는 그 문장을 실행하지 않고 끝낸다
  (2026-12-08 앱 변경 309, 아래 "기다리는 문장의 취소"). 이 변경 당시(308)에는 기다리던 문장이 취소되지 않고 앞 문장이 끝난 뒤 실행됐다.
- 격리 문맥에는 에이전트 세션 하나의 문장만 있으므로 앱 변경 303의 동작은 그대로다.
- 308 당시의 한계(에이전트가 받은 결과를 읽는 동안 쿼리 창 문장이 실행을 시작하면 에이전트 취소가 그 문장에 닿을 수 있음)는 309로 없어졌다. 에이전트
  구간(결과 읽기 포함)이 끝날 때까지 쿼리 창 문장은 앱에서 기다린다.

측정(시험 VM, 스크래치 작업 공간, 단일 연결 켬, 내 쿼리 창이 U = 10초 대기를 실행(`JDBCStatementImpl`), 1초 뒤 에이전트 도구 코드 경로가 A = 10초 대기
(`AgentSql.run` NATIVE, `Runner.execute`), A 시작 2초 뒤 A의 호출을 취소. "반대"는 A를 먼저 시작하고 1초 뒤 U, 그 2초 뒤 쿼리 창 중지. AI 공급자 없음,
에이전트 문맥이 쿼리 창 문맥과 같은 객체임을 확인):

| DB | 채팅 중지(작업) | MCP 취소 | `cancelQuery` | 반대(쿼리 창 중지) |
|---|---|---|---|---|
| PostgreSQL | U 멈춤(57014), A 끝까지 → 둘 다 끝까지 | 같음 → 같음 | 같음 → 같음 | A 멈춤, U 끝까지 → 둘 다 끝까지 |
| MariaDB | U 멈춤(1317), A 끝까지 → 둘 다 끝까지 | 같음 → 같음 | 같음 → 같음 | A 멈춤, U 끝까지 → 둘 다 끝까지 |
| SQL Server | 둘 다 끝까지 → 같음 | 같음 → 같음 | 같음 → 같음 | 둘 다 끝까지 → 같음 |
| Oracle | 둘 다 끝까지 → 같음 | 같음 → 같음 | 같음(`cancelQuery` 0건) → 같음 | 둘 다 끝까지 → 같음 |

- SQL Server: 기다리는 문장의 `Statement.cancel()`은 그 문장에만 걸려 다른 쪽에 닿지 않았다(취소는 효과 없음). Oracle: 에이전트 A가
  `createStatement`에서 연결을 기다려 아직 구간 밖이었고(`cancelQuery` 0건), 작업·MCP 취소의 세션 블록은 U의 추적 호출 때문에 보내지 않았다.
- 고친 뒤 단일 연결에서 에이전트 문장만 실행할 때(10초 대기, 1.5초에 취소 → 호출이 돌아오기까지, 작업/MCP/`cancelQuery`): PostgreSQL 62/40/85 ms,
  MariaDB 147/145/206 ms, 모두 A가 멈춤.
- 대조(단일 연결 끔, 격리 문맥): 고치기 전과 뒤 모두 A만 멈추고 U는 끝까지, 쿼리 창 중지는 U만 멈춤(PostgreSQL·MariaDB).
- 앱 변경 303의 MariaDB 늦은 취소(A 0.5초, B 2초, 400–560 ms, 17번): 고친 빌드에서 격리 문맥의 작업·MCP 모두 늦은 취소 0/17(A 멈춤 1, 효과 없음 12, B 실행 중 요청 4건은 B 멈춤),
  단일 연결의 작업도 0/17. 긴 문장 취소(작업, 1.5초) 156 ms.
- 회귀 테스트는 실행하지 않았다.

### 기다리는 문장의 취소 (2026-12-08, 앱 변경 309, `chromite/cancel-waiting-statement`)

#### 문제

"단일 연결 사용" 연결에서 한 세션의 문장 U가 실행 중일 때 다른 세션이 시작한 문장 B(에이전트 도구의 문장, 다른 쿼리 창의 문장)는 연결을 기다린다.
B를 취소해도(채팅 중지, MCP 취소, `cancelQuery`, 쿼리 창 중지) B는 U가 끝난 뒤 서버에서 실행됐다. 쓰기(INSERT)도 그대로 들어갔고, 수동 커밋이면 사용자의
트랜잭션 안에서 실행됐다. 호출한 쪽이 받은 것은 에이전트는 정상 결과, 쿼리 창은 "쿼리가 취소되었습니다"였다. 두 세션이 한 문맥을 함께 쓰는 다른
문맥(아래 "적용 범위")에서도 원인은 같다. 측정은 "단일 연결 사용" 연결에서만 했다.

#### 원인

B는 드라이버 안의 연결 잠금에서 기다렸다(PostgreSQL·MariaDB·SQL Server는 execute 안, Oracle은 `createStatement`·`prepareStatement` 안, #161의 스레드
덤프). 그 기다림은 인터럽트할 수 없고, 드라이버의 취소는 연결이 지금 실행하는 U에 닿으므로 #161·308은 기다리는 B의 취소를 보내지 않았다
(`JDBCStatementImpl.cancelBlock`의 `isServingOtherSession` 검사, `AgentSql.StatementBlock.cancel`의 같은 조건, `JDBCConnectionImpl.cancelBlock`의
`hasDriverCallsInProgress` 조건). 취소가 아무 데도 남지 않아 B는 연결을 얻자 실행됐다.

#### 고친 것

B는 드라이버가 아니라 **앱에서** 기다린다(`JDBCExecutionContext`).

- `statementExecuteStarted(문장, 세션)`: 다른 세션의 문장이 실행 중이면 끝나기를 기다린 뒤 실행 중인 문장으로 등록한다. 확인과 등록이 한 잠금 아래 한
  단계라, 여럿이 기다리면 하나만 들어가고 나머지는 그 뒤에서 다시 기다린다. `JDBCStatementImpl.beforeExecute`(문장 블록 아래, 관문 앞)와
  `AgentSql.StatementBlock.started`(관문 밖)가 부른다.
- `awaitConnection(세션)`: 등록 없이 같은 기다림. Oracle은 문장을 열 때 연결 잠금을 기다리므로 `JDBCStatementImpl` 생성자(문장 열기 앞),
  에이전트 호출의 첫 드라이버 호출 앞(`AgentSql.run`의 공유 세션 분기), `Runner.execute`·`queryPage`·`update`의 문장 열기 앞에서 부른다.
- `cancelWaiting(세션)`: 그 세션의 기다림을 끝낸다. 드라이버에는 아무것도 보내지 않으므로 U는 건드리지 않는다. 기다리던 호출은
  `SQLException`("Canceled while waiting for the connection, which another session's statement was using; the statement did not run")을 던지고 문장은
  드라이버에 닿지 않는다. `JDBCStatementImpl.cancelBlock`, `JDBCConnectionImpl.cancelBlock`(Oracle의 문장 열기 중에는 세션 블록이 가장 안쪽),
  `AgentSql.StatementBlock.cancel`(세 취소 모두, 호출 단계의 기다림도 `running`에 블록으로 등록)이 먼저 부른다.
- 기다림은 스레드 인터럽트로 끝나지 않는다(남은 인터럽트 표시가 문장을 버리지 않게). 같은 스레드가 연 다른 세션의 문장은 기다리지 않는다(자기를 기다리게 됨).
- 쿼리 관리자 기록용 가짜 문장(`JDBCFakeStatementImpl`, 드라이버 호출 없음)은 기다리지 않는다.
- 취소를 커밋·롤백으로 처리하지 않는다. 트랜잭션은 그대로다(아래 측정의 수동 커밋 줄).

호출한 쪽이 받는 것: 쿼리 창은 실행 중 문장의 중지와 같은 "쿼리가 취소되었습니다"(모니터 취소, `SQLQueryExecuteJob`), 에이전트의 채팅 중지·MCP 취소는
모니터가 취소되어 `AIToolExecutor`의 CANCELED, `cancelQuery`는 ERROR와 위 오류 글(실행 중 문장의 취소는 드라이버의 취소 오류와 `transactionNote`).

#### 적용 범위

코드는 "단일 연결 사용"을 보지 않는다. `JDBCStatementImpl`의 기다림(`statementExecuteStarted`, `awaitConnection`)은 한 문맥에서 두 세션이 서로 다른
스레드에서 문장을 실행하면 어느 문맥에서나 일어난다. 세션은 `openSession`을 부를 때마다 새로 생기므로(`JDBCExecutionContext.openSession` →
`createConnection`, JDBCExecutionContext.java:428) 한 문맥을 동시에 쓰는 작업은 서로 다른 세션이다. 코드에서 찾은 그런 문맥:

- **메타데이터 문맥**: 모델의 메타데이터 읽기는 `DBUtils.openMetaSession`(DBUtils.java:2094, 2104)으로 메타데이터 문맥에 세션을 연다
  (`JDBCRemoteInstance.getDefaultContext(true)`, JDBCRemoteInstance.java:192). Object Explorer는 노드를 펼칠 때마다 따로 작업을 예약하므로
  (ObjectExplorerPanel.java:2301 `new AbstractJob("Load …")`) 두 노드를 함께 펼치면 두 세션이 같은 문맥에서 동시에 읽는다. 다른 메타데이터 읽기
  (Scheduler 화면 등, SchedulerCommands.java:697)도 같은 문맥을 쓴다.
- **메타데이터 문맥이 따로 없는 연결의 주 문맥**: "단일 연결", 내장 DB 드라이버, 메타데이터 연결 설정 "사용 안 함"이면 메타데이터 문맥이 주 문맥이다
  (JDBCRemoteInstance.java:125-136). 메타데이터 읽기와 쿼리 창(아래)이 같은 문맥을 쓴다.
- **쿼리 창이 함께 쓰는 주 문맥**: 쿼리 창의 별도 연결 설정이 "사용 안 함"이거나, 기본값에서 "단일 연결"·내장 DB 드라이버이면 쿼리 창은 모두 주 문맥을
  쓴다(QueryWindowContext.java:138-143). 두 창이 함께 실행하면 두 세션이다. 공유 세션의 Chromite Agent도 여기에 든다("단일 연결"일 때만,
  `AgentSql`의 격리 문맥은 에이전트 세션 하나).
- **목록에 들지 않는 것**: 연결 유지 확인(`JDBCExecutionContext.checkContextAlive` → `JDBCUtils.isConnectionAlive`)과 트랜잭션 확인(`probeTransaction` →
  방언의 `probeTransaction`)은 JDBC 연결을 직접 쓴다. 2026-12-26부터 연결이 바쁘면 유지 확인은 건너뛰고(살아 있음) 트랜잭션 확인은 앱에서 5초까지 기다린다(아래 절).
  `DatabaseMetaData` 호출(`JDBCFakeStatementImpl`)은 전처럼 드라이버 안에서 기다린다. 예외는 다른 세션이 MariaDB·MySQL에서 행을 조금씩 받는 동안뿐이다(아래 절).

이 문맥들에서 실행 순서는 고치기 전 드라이버의 연결 잠금이 준 것과 같다(측정한 PostgreSQL·MariaDB·SQL Server·Oracle): 한 번에 한 세션의 문장이 드라이버에
들어가고, 다른 세션의 문장은 앞 문장의 execute가 끝난 뒤 들어간다. 여럿이 기다릴 때 누가 먼저인지는 전에도(드라이버 잠금) 정해지지 않았고 지금도
정하지 않는다. 달라진 것은 기다리는 자리(드라이버 안 → 앱)와, 그래서 기다리는 동안의 취소가 그 문장을 실행하지 않고 끝낸다는 것뿐이다. 결과 읽기
(`ResultSet.next`)는 이 목록에 들지 않는다. 읽는 동안의 규칙은 2026-12-26부터 드라이버마다 다르다("다른 세션이 결과를 읽는 동안").

#### 고르지 않은 방법

| 방법 | 버린 이유 |
|---|---|
| 취소를 기억했다가 B가 드라이버에 들어간 뒤 보냄 | B가 연결을 얻는 순간 U 다음으로 실행되므로 B가 이미 일부 실행됐을 수 있고(짧은 INSERT는 다 끝남), 보내는 시점을 맞추지 못하면 297의 늦은 취소가 됨. SQL Server는 기다리는 문장의 `cancel`이 효과가 없었다(308 측정) |
| 연결을 얻은 B가 취소된 모니터를 보고 실행하지 않음(`beforeExecute`에서 거절) | 취소된 모니터로 일부러 실행하는 경로가 있고(#161 "왜 이것이 가장 작은가"), 드라이버 안에서 기다리는 B에는 닿지 않음 |
| 문맥마다 앱 수준 실행 잠금(모든 호출 앞) | #161에서 버린 방식. 이번 기다림은 실행 중인 문장 목록(이미 있는 것)을 보고 문장 시작 두 곳과 에이전트 세 곳에서만 기다리며, 커밋·`DatabaseMetaData`는 그대로 |

#### 측정 (2026-12-08, 시험 VM, 스크래치 작업 공간, 단일 연결 켬, 시험 개체 `chr_309`, AI 공급자 없음)

내 쿼리 창이 U = 10초 대기를 실행, 1초 뒤 B 시작, B 시작 2초 뒤 취소. B는 `chr_309` 표에 INSERT. 에이전트 B는 도구 코드 경로(`AgentSql.run` NATIVE,
`Runner.execute`), 쿼리 창 B는 같은 연결의 두 번째 창. "행"은 관찰 연결(단일 연결 끔)에서 본 B의 행.

| DB | 채팅 중지(작업) | MCP 취소 | `cancelQuery` | 쿼리 창 중지 |
|---|---|---|---|---|
| PostgreSQL | 행 있음(U 끝 10.1초) → 없음 | 있음 → 없음 | 있음 → 없음 | 있음 → 없음 |
| MariaDB | 있음(10.0초) → 없음 | 있음 → 없음 | 있음 → 없음 | 있음 → 없음 |
| SQL Server | 있음(10.1초) → 없음 | 있음 → 없음 | 있음 → 없음 | 있음 → 없음 |
| Oracle | 있음(10.1초) → 없음 | 있음 → 없음 | 있음 → 없음 | 있음 → 없음 |

- 호출한 쪽: 고치기 전 에이전트는 세 경로 모두 정상 결과(B 실행), 쿼리 창은 "쿼리가 취소되었습니다"(그런데 행이 들어감). 고친 뒤 에이전트는 취소 3000 ms에 바로
  돌아옴(작업·MCP는 CANCELED, `cancelQuery`는 ERROR), 쿼리 창은 "쿼리가 취소되었습니다"(실행 시간 2.0초).
- U는 고치기 전과 뒤 모두 10초 끝까지 정상(모든 줄).
- 에이전트 호출이 이미 일하는 중에 U가 시작하고 그 뒤 B를 실행(문장 단계의 기다림): 고친 뒤 네 DB × 세 경로 모두 행 없음. Oracle은 `Runner`의 문장 열기 앞
  기다림을 넣기 전 빌드에서 세 경로 모두 행이 들어갔다(`createStatement`에서 드라이버 안 기다림).
- 수동 커밋(창에서 INSERT 900으로 트랜잭션을 연 뒤 같은 세션에서 U, 에이전트 B = INSERT 901, 쿼리 창 B = INSERT 902): 고치기 전 901이 사용자 트랜잭션
  안에서 실행됨(창 자신의 조회에 900·901, 창의 ROLLBACK으로 둘 다 사라짐). 고친 뒤 창의 조회에 900만, 트랜잭션은 열린 채 그대로(창의 ROLLBACK으로 정리).
  네 DB 모두.
- 308 경우: 에이전트 A(10초)가 먼저, 1초 뒤 쿼리 창 U, 그 2초 뒤 창 중지 → A 10초 끝까지, U는 실행되지 않음(창은 "취소", 실행 시간 2.0초). 창 U가 먼저,
  에이전트 A가 뒤(작업 취소) → U 끝까지, A는 실행되지 않음. 네 DB.
- 다른 세션이 없는 실행 중 문장의 취소(10초, 1.5초에 취소 → 호출이 돌아오기까지, 작업/MCP/`cancelQuery`): PostgreSQL 116/85/90 ms, MariaDB 183/183/214 ms,
  SQL Server 119/119/94 ms, Oracle 4602/1588/1676 ms(Oracle은 대기 함수가 끝나는 틈에 멈춤, 303의 측정과 같은 흩어짐). 쿼리 창 중지(1.5초) → 창이 다시 쉬기까지
  PostgreSQL 241, MariaDB 226, SQL Server 187, Oracle 1786 ms. 모두 문장이 멈춤.
- 대조(단일 연결 끔, 격리 문맥): 에이전트 A만 멈추고 U는 끝까지(네 DB).
- 앱 변경 303의 MariaDB 늦은 취소(A 0.5초, B 2초, 400–560 ms, 10 ms 간격 17번, 작업 취소): 격리 문맥 늦은 취소 0/17(A 멈춤 3, 효과 없음 13,
  B 실행 중 요청 1건은 B 멈춤), 공유 문맥 0/17(A 멈춤 1, 효과 없음 14, B 실행 중 요청 2건은 B 멈춤).
- 빌드: 위 표와 세 경로·수동 커밋·308·실행 중 취소는 첫 고친 빌드(`Runner`의 문장 열기 앞 기다림 전)에서, Oracle과 "일하는 중" 경우는 그 기다림을 넣은
  둘째 빌드에서 쟀다. 둘째 빌드로 PostgreSQL·MariaDB·SQL Server의 세 경로와 "일하는 중" 경우, 쿼리 창 중지, 실행 중 취소, 303 경우를 다시 재서 같은 결과를 얻었다.

#### 한계

- 쿼리 창 B는 "취소"로 끝나지만 창은 U가 끝날 때까지 바쁨으로 남는다. 작업 끝의 세션 기본값 읽기(`SqlEditorPanel.onEndSqlJob` → `readSessionDefaults`)가
  같은 연결을 쓰기 때문이다(스레드 덤프: `PostgreExecutionContext.refreshDefaults`의 문장이 앱에서 기다림). 고치기 전에도 같았다(창이 쉬는 때 10.2초 → 10.2초).
- 문장 단계에서 취소된 에이전트 호출은 U가 끝날 때 돌아온다(2026-12-26부터 늦어도 5초 뒤). 호출 뒤 공유 세션의 트랜잭션 확인(`AgentSql.run` →
  `QMUtils.refreshTransactionState` → 방언의 확인 질의)이 U를 기다리기 때문이다. 호출 단계에서 취소되면 확인 전이라 바로 돌아온다.
- 앱의 기다림을 지나지 않는 호출은 전처럼 드라이버 안에서 기다리고 취소되지 않는다(커밋·롤백·저장점과 `DatabaseMetaData`가 MariaDB의 읽기를 기다리는 것은
  예외, 아래 절): `DatabaseMetaData` 호출, 커밋·롤백·저장점, 에이전트 도구가 직접 만드는
  문장의 열기(`DataTools`·`PlanTools`·`QueryTools`·`TransferTools`가 `Runner.track` 전에 `createStatement`·`prepareStatement`를 부르는 곳, Oracle만 해당:
  다른 DB는 `track`에서 기다림), `PlanTools`가 `track` 전에 실행하는 설정 문장. 호출 단계의 기다림이 호출 시작 때 이미 실행 중인 U는 덮는다.
- 기다림이 끝나는 순간과 관문 통과 사이, 문장 블록이 시작된 뒤 기다리기 직전의 틈에 온 취소는 보내지 않는다(297 "한계"의 "문장 사이" 줄과 같은 종류).
- 스레드에 안전하지 않은 드라이버(Redshift·Mimer·Timeplus, `threadSafe="false"`)는 앱의 기다림 전에 문맥의 문장 잠금(`SingleThreadLock`)에서 기다린다.
- 기다림에는 시간 제한이 없다(드라이버 안에서 기다릴 때와 같음). 앞 문장이 끝나지 않으면 취소로 풀려난다.
- **문장을 나누지 않는 드라이버에서는 동작이 바뀐다(측정하지 않음).** "앱의 기다림이 드라이버의 연결 잠금을 대신한다"는 것은 한 연결에서 한 번에
  한 문장만 실행하는 드라이버에서만 맞다(측정: PostgreSQL·MariaDB·SQL Server·Oracle). 한 연결의 두 문장을 동시에 실행하게 두는 드라이버(HTTP로 요청마다
  따로 보내는 드라이버가 그럴 수 있다)에서는 전에 한 문맥의 두 세션 문장이 함께 돌았고, 309부터는 뒤 문장이 앞 문장의 execute가 끝날 때까지 앱에서
  기다린다. 보일 수 있는 곳은 "적용 범위"의 문맥이다: 메타데이터 문맥에서 함께 펼친 탐색기 노드의 읽기, 주 문맥을 함께 쓰는 쿼리 창들(쿼리 창 별도 연결
  "사용 안 함", 내장 DB 드라이버, "단일 연결"), 메타데이터 문맥이 따로 없는 연결에서 쿼리 창 실행 중의 메타데이터 읽기. 스레드에 안전하지 않다고 표시한
  드라이버(`threadSafe="false"`)는 전에도 앱이 문맥의 문장 잠금(`SingleThreadLock`, JDBCExecutionContext.java:155)으로 나눴으므로 바뀌지 않는다.
  저장소에서 그런 드라이버가 있는지는 정하지 못했다: 번들 드라이버의 jar는 저장소에 없고(빌드·실행 때 받음), 저장소에 든 jar 하나(ShardSphere)의 연결
  잠금은 살피지 않았다. 고칠 방법(드라이버별로 기다림을 끄는 설정 등)은 선택지로만 남기고 코드는 넣지 않았다.
- 회귀 테스트는 실행하지 않았다.

### 다른 세션이 결과를 읽는 동안 (2026-12-26, 작업 746, `chromite/task-746-cancel-shared-session`)

#### 문제

한 연결을 두 세션이 함께 쓸 때(위 "적용 범위"의 문맥) 앱은 execute 호출만 알았다. 한 세션 B가 execute를 마치고 행을 읽는 동안 다른 세션 A가 문장을
실행하거나 A를 중지하면 드라이버마다 다르게 틀렸다.

| DB | 고치기 전 |
|---|---|
| SQLite | A의 중지가 B의 읽기를 `SQLITE_INTERRUPT`로 끝냄(매번. 무작위 취소 60번에서 B의 읽기 191번 중 27번 실패) |
| PostgreSQL, 수동 커밋과 페치 크기(커서) | A의 중지가 B의 다음 FETCH를 57014로 끝냄 |
| MariaDB, 페치 크기 | 취소가 없어도 A의 문장·커밋·상태 확인만으로 B가 같은 행을 두 번 받음(150행 → 155행)거나 오류 없이 중간에서 끝남. 메타데이터 연결에서는 두 스레드가 같은 소켓을 읽다가 둘 다 멈춤 |
| SQL Server | A를 중지해도 효과가 없음. 중지한 INSERT가 그대로 들어가고, 중지한 SELECT가 13~20초 돌았음 |
| PostgreSQL 자동 커밋, Oracle, 페치 크기 없는 MariaDB·MySQL | 틀린 경우를 찾지 못함 |

#### 원인

- 취소 관문은 "A의 호출이 아직 진행 중인가"만 확인했다. SQLite의 interrupt와 PostgreSQL의 취소는 연결에 보내는 것이라, A의 호출이 드라이버 안에서 B의 읽기
  뒤에 줄을 서 있으면 B에 닿는다.
- MariaDB Connector/J는 페치 크기가 있으면 행을 소켓에서 조금씩 읽는다. 다른 문장이 오면 남은 행을 먼저 메모리로 받는데, 같은 때 읽는 스레드와 겹치면 행을
  두 번 넣는다. 결과를 닫는 `Result.close`는 남은 행을 잠금 없이 건너뛴다(`skipRemaining`).
- mssql-jdbc는 A의 execute 안에서 B의 남은 결과를 메모리로 받는다. 그동안 A의 취소는 버려지고, A의 문장은 그 뒤에 실행된다.

메타데이터 읽기에도 페치 크기가 있다: 이름으로 한 개체를 찾는 읽기(`JDBCStructLookupCache.reloadObject`, `JDBCObjectLookupCache`)는 1, 목록 읽기는
1000(`DBConstants.METADATA_FETCH_SIZE`). 그래서 MariaDB의 메타데이터 읽기도 대부분 조금씩 받는 읽기였다. 작업 1089부터는 앱의 목록을 실행할 때 한 번에 받는다
(아래 "목록을 읽는 두 스레드").

#### 규칙

`JDBCExecutionContext`가 다 읽지 않은 결과를 문장·세션·스레드와 함께 기억하고(`resultOpened`, `resultClosed`), 데이터 소스가 드라이버의 읽는 방식을
말한다(`JDBCDataSource.getResultReading` → `JDBCResultReading`).

| 방식 | 언제 | 다른 세션의 문장 | 다른 세션의 취소 |
|---|---|---|---|
| `RECEIVED` | PostgreSQL: 커서로 읽지 않을 때(자동 커밋이거나 페치 크기 없음). MariaDB·MySQL: 페치 크기 없음 | 전과 같음 | 전과 같음. 결과를 execute 안에서 다 받았으므로 취소가 닿을 읽기가 없다 |
| `EXCLUSIVE` | MariaDB: 페치 크기가 있을 때. MySQL Connector/J: 페치 크기가 `Integer.MIN_VALUE`일 때 | 읽기가 끝날 때까지 앱에서 기다림(execute를 기다리는 것과 같은 기다림). MySQL Connector/J는 전에 이때 문장을 거절했다 | 기다리는 문장은 바로 끝남. 이미 드라이버 안에 있는 호출의 취소는 읽기가 끝날 때까지 미룸 |
| `RECEIVED_BY_NEXT` | SQL Server: Microsoft 드라이버 | 사용자가 실행한 문장이면 빈 배치(`--`)를 먼저 보내 남은 결과를 받게 함. 그동안 중지하면 문장을 보내지 않음 | 전과 같음. 이 드라이버의 취소는 자기 문장에만 닿는다 |
| `ENDED_BY_CANCEL` | SQLite: 언제나. PostgreSQL: 수동 커밋에 페치 크기(커서) | 전과 같음 | 다른 세션의 읽기가 끝나거나 그 읽기도 중지될 때까지 미룸. 그때도 문장이 실행 중이면 보내고 끝났으면 버림 |
| `SHARED` | Oracle, 커서로 읽는 MySQL Connector/J, **그 밖의 모든 드라이버**(jTDS, Redshift 포함) | 전과 같음 | 취소할 호출이 다른 세션의 읽기 호출을 기다리는 동안만 미룸. 연결을 쥔 호출이면 바로 보냄 |

`ENDED_BY_CANCEL`인 두 DB는 문장 하나의 취소가 쉬고 있는 읽기까지 끝낸다: `sqlite3_interrupt`는 연결의 열린 문장을 모두 끝내고, PostgreSQL은 취소된 문장이 트랜잭션을
중단시켜 커서도 없어진다.

그 밖의 드라이버의 취소는 그 순간 연결이 처리하는 것에 닿는다. 읽기가 끝날 때까지 미루면 취소가 끝내 나가지 않는다: 읽는 쪽의 다음 행도 A의 문장이 끝나야 오기 때문이다
(Oracle에서 재 보니 3.5초면 멎던 문장이 100초를 다 돌았다). 그래서 취소할 때 A의 스레드가 읽는 스레드의 잠금을 기다리는지 보고(`isWaitingFor`), 기다리면 0.2초마다 다시 본다.
목록에 없는 드라이버는 `SHARED`를 받는다. 세션이 연결을 혼자 쓰면 미룰 일이 없다.

취소를 미루는 동안 쿼리 창의 상태 칸은 "취소하는 중" 대신 "이 연결의 다른 읽기가 끝나면 취소"를 보인다(`DBCExecutionContext.isCancelHeld`, 잠금 없이 읽는 값). 취소가 나가면
"취소하는 중"으로 돌아간다. 실행 확인 창의 행 수 세기와 Chromite Agent의 호출에는 이 문구가 없다.

SQL Server에 앱의 기다림을 쓰지 않은 이유: 드라이버는 B의 남은 결과를 서버가 보내는 대로 받고 A를 진행시킨다(B가 9초 동안 읽지 않아도 A는 5.2초 뒤 돌아옴).
앱에서 B의 읽기 끝을 기다리면 지금보다 훨씬 오래 걸릴 수 있다. 빈 배치는 그 기다림을 문장 앞으로 옮길 뿐이라 걸리는 시간이 같다(빈 배치 자체는 왕복 한 번, 약 35 ms).

- 빈 배치는 다른 세션에 다 받지 않은 결과가 있고 `DBCExecutionPurpose.isUser()`인 세션일 때만 보낸다. 메타데이터 읽기, 상태 확인, 연결 유지, 값 바인딩은 보내지 않는다.
- 연결의 쿼리 시간 제한을 쓰지 않는다(`setQueryTimeout(0)`). 문장의 시간 제한은 문장이 시작할 때부터 센다.
- 실패하면: 연결이 끊긴 것이면 그 오류를 문장의 오류로 던진다(복구도 문장이 실패한 것과 같음). 아니면 기록만 하고 문장을 보낸다.

사용자의 문장 앞에는 같은 스레드의 메타데이터 조회가 있을 수 있다(Babelfish, Synapse, jTDS는 SELECT의 테이블을 찾아 본다: `SQLServerDataSource.isForceTransform`. 작업 1475까지는 SQL Server도 그랬다). 단일 연결이면
그 조회도 같은 연결을 쓴다. 그때 누른 중지는 드라이버가 버리거나(SQL Server), 읽기가 끝날 때까지 미뤄졌다가 조회가 끝나 버려지거나, 조회의 기다림만 끝내고
오류는 기록만 된다. 그래서 문맥이 그런 중지를 스레드로 기억하고, 이어지는 사용자의 문장은 작업이 취소된 상태면 보내지 않는다(`checkUndeliveredCancel`).
출처(`DBCExecutionSource`)가 있는 문장만 막는다: 취소 뒤에 세션 옵션을 되돌리는 문장은 실행해야 한다.

`EXCLUSIVE`인 읽기 중에 문장 밖에서 드라이버를 부르는 것:

- 커밋·롤백·저장점·커밋 방식·격리 수준, `DatabaseMetaData`: 문장처럼 기다린다. 드라이버 안에서도 읽기가 끝나야 돌아왔으므로 걸리는 시간은 같다.
- 트랜잭션 상태 확인(`probeTransaction`): 기다리지 않고 "답 없음"(`FAILED`)으로 둔다. 그동안 상태 표시는 앱의 기록을 따르고, 읽기가 끝나면 작업으로 다시 묻는다.
  `ENDED_BY_CANCEL`인 읽기 중에도 같다(확인의 제한 시간이 보내는 취소가 읽기를 끝낸다). 다른 세션의 문장이 실행 중이면 앱에서 5초까지 기다리고, 그래도 끝나지 않으면
  "답 없음"이다. 전에는 드라이버 안에서 기다렸는데, pgjdbc는 기다리는 동안에도 제한 시간(5초)을 세어 다른 창의 문장을 오류 57014로 멈췄다. 확인하는 동안 시작하는 문장은
  확인이 끝나기를 기다린다. `EXCLUSIVE`인 읽기를 하는 스레드 자신의 확인은 기다리지 않고 바로 묻는다.
- 연결 유지 확인(`checkContextAlive`): 살아 있는 것으로 본다. 세션을 닫을 때의 `getWarnings`는 건너뛴다(서버에 묻는 호출).

상태 확인은 취소도 받지 않는다. 사용자가 BEGIN으로 연 트랜잭션에서 확인이 취소되면 PostgreSQL이 그 트랜잭션을 중단시키고, 뒤의 COMMIT은 롤백으로 끝난다. 전에는 문장과 문장
사이에 누른 중지(세션 취소)나 막 끝난 문장의 중지가 확인에 닿을 수 있었다. 지금은:

- 확인은 취소 관문을 지나 시작한다. 보내는 중인 취소가 서버에 닿은 뒤에 시작하므로, 끝난 문장의 취소가 확인에 닿지 않는다.
- 확인이 도는 동안의 취소는 확인이 끝날 때까지 미룬다(보통 0.1초 안). 그때도 취소할 호출이 그대로면 보내고, 아니면 버린다. 미룬 취소의 작업이 이어서 사용자의 문장을 보내려
  하면 보내지 않는다(`checkUndeliveredCancel`).
- 확인이 드라이버 안에서 바로 그 호출(행 읽기)을 기다리고 있으면 미루지 않는다. 그때 연결을 쥔 것은 취소할 호출이다.

연결 유지 확인에도 같은 규칙을 쓴다.

#### 등록이 남지 않는 이유

열린 결과는 execute 호출 앞에서 등록하고 다음 때 뺀다: execute가 결과 없이 끝나거나 실패할 때, 결과를 닫은 **뒤**(드라이버의 `close()`가 남은 행을 다 건너뛰고
돌아온 뒤), 행을 읽다가 실패할 때, 다음 결과가 없을 때, 문장을 다시 실행하거나 닫을 때, 세션을 닫을 때(문장을 닫지 않았어도), 연결을 끊을 때(전부).
연결을 끊으면 미룬 취소는 버리지 않고 보낸다: 끝나지 않는 SQLite 문장은 연결을 닫아도 계속 돈다.
그래서 결과를 열지 않은 문장도 문장이나 세션을 닫으면 빠진다. 기다리는 문장은 연결을 끊으면 "The connection was closed while the statement waited for it;
the statement did not run"으로 끝난다.

#### 서로 기다리지 않는 이유

- 결과를 조금씩 받는 스레드는 다른 읽기를 기다리지 않는다. 한 세션으로 읽고 쓰는 데이터 전송, 행마다 읽는 메타데이터·사전, 값 바인딩, 저장점, 커밋이 여기에 든다.
- 같은 세션은 자기 읽기를 기다리지 않는다. 커서·컬렉션 값은 등록하지 않는다(셀에 열린 채 오래 남는다).
- 화면 스레드는 읽기를 기다리지 않고, 문장이 오류로 끝난다(전에는 드라이버 안에서 읽기가 끝날 때까지 화면이 멈췄다).
- 메타데이터 읽기는 개체 목록의 잠금을 쥔 채 문장을 실행한다. 읽는 스레드가 그 잠금을 기다리면 둘이 서로 기다리게 되므로, 기다리는 쪽이 0.5초마다 확인해서 그러면
  문장을 실행하지 않고 오류로 끝낸다. 읽는 스레드가 이미 다 읽었으면 끝내지 않는다(작업 1089).
- 미룬 취소는 읽기를 끝낸 스레드가 아니라 작업이 보낸다. 중지한 세션의 읽기는 다른 세션의 취소를 더는 막지 않는다(`cancelWaiting`이 모든 취소의 첫 단계).
  그래서 둘 다 중지하면 두 취소가 바로 나간다. 닫기 시작한 결과도 막지 않는다(`resultClosing`): SQLite의 `close()`는 A의 호출이 끝나기를 기다린다.

#### 확인한 것 (고치기 전 앱과 고친 앱, 시험 서버)

| 경우 | 고치기 전 | 고친 뒤 |
|---|---|---|
| SQLite: B가 150행을 읽는 동안 A 중지 | B가 `SQLITE_INTERRUPT`로 실패 | B 150행. A의 중지는 미뤄짐 |
| PostgreSQL 커서: 같은 경우 | B가 57014로 실패 | B 150행. A의 중지는 미뤄짐 |
| SQLite·PostgreSQL 커서: 끝나지 않는 A, 쉬는 B | A가 바로 멎고 B는 다음 행에서 실패 | A만 중지하면 기다림. B를 중지하거나, B가 결과를 닫거나, 연결을 끊으면 둘 다 끝나고 연결을 다시 쓸 수 있음 |
| PostgreSQL 수동 커밋: B가 10초짜리 문장을 실행하는 동안 A가 실행 확인 창을 엶 | 상태 확인의 5초 제한이 B를 57014로 멈춤(3번 중 3번) | B가 끝까지 실행됨(3번 중 3번). A의 창은 행 수를 세지 않음 |
| PostgreSQL, BEGIN 안에서 짧은 읽기 앞뒤의 무작위 중지 180번 | 중지가 상태 확인에 닿음 14번(이 보호만 없는 빌드에서 잼) | 0번. 문장을 멈춘 경우 말고는 트랜잭션이 그대로 |
| MariaDB 페치 크기: B가 읽는 동안 A가 문장·커밋 | B가 150행을 155행으로 받거나 중간에서 끝남 | B 150행, 모두 다름 |
| MariaDB 메타데이터 연결: 덜 읽은 결과를 닫는 동안 `SHOW ENGINES` | 첫 번째에서 두 스레드가 멈춤 | 60번, 모델의 테이블 찾기로 600번 모두 끝남 |
| SQL Server: B가 읽는 동안 A 중지 | SELECT가 13~20초 돎, INSERT가 들어감 | 약 6초에 끝남, INSERT는 실행되지 않음 |
| Oracle: 같은 경우 | B 150행, A는 바로 멎음 | 같음 |

40만 행(SQLite는 100만 행) 읽기는 전과 같다: PostgreSQL 약 0.9초, MariaDB 약 0.3초, SQL Server 약 0.25초, SQLite 약 0.35초. 행마다 하는 일이 없다.

#### 한계

- 연결을 끊으면 앱은 그 연결의 작업을 하나씩 멈춘다(`DataSourceDescriptor.releaseDataSourceUsers`). 읽던 창이 먼저 멈추면 기다리던 창의 문장이 자기 차례가 되어
  실행될 수 있다. execute를 기다리는 문장도 전부터 같았다. 창에는 실행된 대로 보인다.
- SQLite와 PostgreSQL 커서에서는 A만 중지하면 A나 B가 끝날 때까지 효과가 없다. A가 도는 동안 B도 나아가지 못하므로, 끝나지 않는 A는 B도 중지해야 멎는다.
  B를 지키는 값이고, 상태 칸이 까닭을 말한다. 이때 멎은 B는 오류로 끝난다. 다 읽은 결과로 보이지 않는다.
- `SHARED`에서 취소를 보내기로 한 순간과 서버에 닿는 순간 사이에 A가 끝나고 B가 다음 행을 부르면 취소가 B에 닿을 수 있다. 행마다 하는 일을 늘리지 않으려고 이 틈은 막지 않았다.
- SQL Server에서 빈 배치가 끝나고 문장이 서버로 나간 뒤의 중지는 보통의 취소다. 문장이 서버에서 이미 끝났으면(짧은 INSERT의 왕복 한 번, 약 60 ms) 창은 취소로
  보이고 행은 남는다. 빈 배치를 기다리는 동안의 중지는 문장을 보내지 않는다(그동안 중지한 10번 모두 0행).
- MariaDB 드라이버로 연결하는 다른 종류(MySQL 데이터 소스를 쓰지 않는 드라이버 정의)는 `SHARED`를 받으므로 행이 겹치는 문제가 남는다.
- `Connection`을 직접 받아 문장을 만드는 코드(Doris·StarRocks 유틸리티 등)는 이 규칙을 지나지 않는다. Chromite Agent가 자기 연결에 묻는 상태 확인
  (`AgentSql.isTransactionOpen`)도 같다. Agent 문장의 취소는 전부터 관문에서 끝나므로 그 확인에 닿지 않는다.
- 세션은 열었지만 문장을 아직 보내지 않은 짧은 순간의 중지는 보낼 곳이 없어 사라지고, 이어지는 문장은 끝까지 돈다(결과는 버림). 전부터 같다. 위에서 말한 미룬 취소와 버려진
  중지만 이어지는 문장을 막는다.
- 회귀 테스트는 실행하지 않았다.

### 목록을 읽는 두 스레드 (2026-12-28, 작업 1089, `chromite/task-1089-metadata-reads`)

#### 문제

MySQL과 MariaDB에서 두 스레드가 같은 데이터베이스의 목록(테이블, 열, 키, 인덱스, 트리거)을 함께 읽으면 한쪽이 "Another session reads its result on the
connection and needs an object that this statement's work has locked; the statement did not run"으로 실패했다. 탐색기는 그 노드의 내용을 읽을 수 없다는 오류 창을
보이고 노드를 접는다. 실패한 목록은 기억하지 않으므로 다시 펼치거나 새로 고치면 읽힌다. 26.4.0(작업 746)부터다.

목록은 여러 창이 함께 쓰는 메타데이터 연결로 읽으므로 "단일 연결"이 아니어도 일어난다.

#### 원인

걸린 잠금은 둘이다: 목록의 잠금(예: `MySQLCatalog`의 테이블·열 목록, `MySQLTable`)과, 결과를 조금씩 읽는 동안의 연결(`EXCLUSIVE`).

1. **이미 끝난 읽기를 두고 거절했다.** B가 목록의 잠금을 쥔 채 A의 읽기를 기다린다. A는 읽기를 마치고 이어서 B의 잠금을 기다린다. 깨어난 B는 "A가 나를 기다린다"만 보고
   포기했다. 그때 연결은 이미 비어 있었다. 대부분이 이 경우였다.
2. **실제로 서로 기다렸다.** 트리거나 인덱스를 조금씩 읽는 A가 행마다 테이블이나 열의 목록을 찾는데, B가 그 목록을 쥔 채 연결을 기다린다. 한쪽은 실패해야 했다.

#### 고친 것

- `JDBCExecutionContext.awaitOtherSessions`: 포기하기 전에 A가 아직 읽는지(연결을 쥔 것이면 아직 쥐는지) 다시 본다. 이 확인과 포기는 `connectionLock`을 쥔 한
  단계다. 아직 읽으면서 B를 기다리는 A는 B가 놓기 전에 나아갈 수 없으므로 답이 바뀌지 않는다. 그렇지 않으면 전처럼 0.5초마다 다시 본다. 앱의 읽기를 기다리는 자리
  (`awaitAppReads`)도 같다.
- `JDBCDataSource.isMetadataReadWhole`: MySQL 데이터 소스(OceanBase MySQL 모드·TiDB 포함)는 `DBCExecutionPurpose.META` 세션의 문장에 페치 크기를 두지 않는다
  (`JDBCStatementImpl.setFetchSize`). 드라이버가 목록을 execute 안에서 모두 받아 `RECEIVED`가 되므로, 읽는 동안 다른 세션을 막지 않는다. MySQL Connector/J는 전부터 이렇게
  받았다.
- 이 데이터 소스에서 페치 크기를 두는 메타데이터 읽기는 개체 목록의 캐시(`JDBCObjectCache`와 그 하위 클래스)뿐이다. 데이터베이스, 테이블, 열, 인덱스, 키, 루틴, 트리거, 이벤트,
  시퀀스, 패키지, 파티션의 목록이다. 사용자의 결과, 데이터 비교, 영향받는 행의 미리 보기는 다른 메서드(`setResultsFetchSize`)로 두므로 그대로 조금씩 받는다. 내보내기와
  Chromite Agent도 META 세션이 아니다. 전송 마법사가 쿼리의 열을 알아내려고 META 세션으로 한 행을 읽는 것은 행 수 제한을 쓰고, 스트리밍을 뜻하는
  `Integer.MIN_VALUE`는 META에서도 그대로 둔다.

#### 확인한 결과 (MariaDB 컨테이너, 스크래치 작업 공간)

| 시험 | 고치기 전 | 첫 번째 수정만 | 둘 다 |
|---|---|---|---|
| 한 데이터베이스의 목록을 두 스레드가 함께 읽음 | 30번 중 23번 실패 | 10번 모두 됨 | 10번 모두 됨 |
| 트리거·인덱스를 거듭 읽는 옆에서 열을 거듭 읽음(30초) | 열 읽기 82번 중 72번 실패 | 82번 중 74번 실패 | 1,476번 모두 됨 |
| 두 테이블의 폴더를 함께 펼침 | 90번 중 1번 실패 | 40번 모두 됨 | 40번 모두 됨 |

첫 번째 수정만으로도 멈춘 채 남은 스레드는 없었다. 실제로 서로 기다리면 전처럼 한쪽이 오류로 끝나고 다른 쪽은 끝까지 읽는다.

- 한 번에 받는 값(열 200,000개, 테이블 250개): 조금씩 받을 때 1.1~1.3초에 힙 최대 156~184 MB, 한 번에 받으면 1.4~1.5초에
  196~239 MB. 읽은 뒤에 남는 것은 약 113 MB로 같다(목록 자체).
- 취소: 목록을 받는 도중에 취소하면 0.1~0.2초 뒤 서버의 취소 오류(1317)로 끝나고, 이어지는 읽기는 된다.
- PostgreSQL과 SQL Server는 앱의 목록을 `EXCLUSIVE`로 읽지 않는다. 같은 시험 5번씩에서 실패가 없었다.

#### 한계

- 사용자의 결과를 조금씩 받는 중에는(단일 연결) 다른 세션이 전처럼 기다린다. 그 읽기가 기다리는 쪽의 잠금을 기다리면 기다리는 쪽이 전처럼 오류로 끝난다.
- 오류를 로그에만 남기던 곳이 둘 있다: 열의 키 표시(`DBNDatabaseNode.readAttributeKeys`)와 `MySQLDialect`의 열과 키 조회. 이 오류가 거기에 닿으면 열쇠 표시가 말없이 빠졌다. 이제는 이 원인으로
  실패하지 않으므로 그대로 두었다.

### 앱의 읽기를 기다리는 문장 (2026-12-28, 작업 999, `chromite/task-999-short-reads`)

#### 문제와 원인

SQLite에서 테이블을 지우면 가끔 "database table is locked"(`SQLITE_LOCKED`)로 실패하고, 다시 하면 됐다. SQLite 연결은 쿼리 창, Object Explorer, 개체 창이 연결 하나를
함께 쓴다. SQLite는 그 연결에 다 읽지 않은 결과가 하나라도 있으면 다른 테이블이라도 지우기를 거절한다. 위의 규칙에서 SQLite의 읽기는 다른 세션의 **취소**만 미루고 문장은
기다리게 하지 않으므로, 앱이 열이나 키 목록을 읽는 몇 ms 사이에 온 `DROP TABLE`이 거절되었다. 테이블을 복사하면 앱이 새 테이블의 개체 창을 열고 목록을 읽으므로 그
직후에 잘 일어난다.

번들 드라이버(3.54.1.0)로 잰 것. 첫 행만 읽은 결과를 열어 두고 같은 연결에서 실행했다. 열린 결과가 `sqlite_master`, 다른 테이블, `PRAGMA table_info` 가운데 무엇이든 같다.

| 거절됨 | 실행됨 |
|---|---|
| `DROP TABLE`(어느 테이블이든), `DROP INDEX`, `VACUUM`, `VACUUM INTO`, `PRAGMA wal_checkpoint`, `PRAGMA journal_mode=WAL` | `SELECT`, `INSERT`, `UPDATE`, `DELETE`, `REPLACE`, `CREATE`, `ALTER`(열과 이름 바꾸기, 열 지우기 포함), `REINDEX`, `ANALYZE`, `DROP VIEW`, `DROP TRIGGER`, 저장점 |

#### 규칙

`JDBCExecutionContext.awaitAppReads`: 데이터베이스가 거절할 수 있는 문장은 앱의 읽기가 끝나기를 앱 안에서 기다린다.

- **무엇이 기다리나**: 데이터 원본이 글을 보고 답한다(`JDBCDataSource.isRefusedDuringRead`, 기본은 아니오). SQLite는 위 표의 "실행됨"에 드는 첫 낱말로 시작하는 문장 하나만
  기다리지 않는다. `DROP`, `PRAGMA`, `VACUUM`, 여러 문장이 든 글, 글을 모르는 문장(단일 연결을 쓰는 Agent)은 기다린다. 잘못 넣은 문장은 쓸데없이 기다릴 뿐이다.
- **무엇을 기다리나**: 다른 세션의 용도 `META`인 읽기만이다. 메타데이터 호출(`DatabaseMetaData`)은 드라이버가 그 안에서 여러 결과를 읽으므로 호출하는 동안도 읽기로 본다
  (`metadataCallStarted`). 거꾸로 메타데이터 호출은 거절될 수 있는 문장이 실행되는 동안 기다린다. 그러지 않으면 그 문장이 드라이버에 닿기 전에 호출이 끼어든다.
- **얼마나**: 읽기 하나에 5초이고, 처음 기다린 문장부터 센다. 5초가 지난 읽기는 아무도 다시 기다리지 않으므로 문장 1,000개짜리 스크립트도 한 번만 기다린다. 읽기가 끊이지 않고
  이어져도 문장 하나는 5초 넘게 기다리지 않는다. 그 뒤에는 문장을 보내고 데이터베이스의 답(전과 같은 오류)을 보인다.
- **바로 보내는 경우**: 읽는 쪽이 이 스레드나 세션을 기다릴 수 있을 때다. 이 세션이나 스레드가 연결을 쥐고 있거나(`holdConnection`), 문장을 실행 중이거나, 자기 결과를 열어 두었을 때,
  읽는 스레드가 이 스레드의 잠금을 기다릴 때(50 ms마다 봄), 화면 스레드, 자동 커밋에서 입력한 `BEGIN`으로 연 트랜잭션 안.
- **중지**: 기다리는 문장의 중지는 다른 기다림과 같다. 바로 끝나고 문장은 실행되지 않는다.

기다리지 않는 것: 사용자의 결과(쿼리 창의 그리드), 내보내기처럼 오래 열려 있을 수 있는 읽기, 용도 `UTIL`인 읽기(행 수, 사전 값). 이때는 전과 같이 오류다.

세션의 용도는 바꾸지 않았다. 테이블 복사는 대상 테이블을 `META` 세션에서 지우고 만들지만, 문장의 글이 테이블을 바꾼다는 것을 말해 주므로 `META_DDL`로 바꿀 까닭이 없다.

#### 다른 드라이버

기다리는 것은 SQLite 번들 드라이버뿐이다. LibSQL과 Cloudflare D1은 같은 데이터 원본 클래스를 쓰지만 서버에 묻는 드라이버라 넣지 않았다.
연결 하나를 함께 쓰는 다른 드라이버:

| 드라이버 | 확인 |
|---|---|
| H2(내장) | 쟀다(2.2.220). 열린 결과가 막는 문장이 없었다 |
| DuckDB, Derby 내장, Firebird 내장, HSQLDB 내장, H2GIS 내장, CSV, DBF, MS Access | 재지 않음 |
| LibSQL, Athena, BigQuery, ClickHouse, Databricks, JDBCX, Phoenix, GemFire XD, SnappyData, Spark, Kyuubi, Drill, Snowflake, Spanner | 재지 않음 |
| 사용자가 "단일 연결"로 바꾼 연결 | 재지 않음 |

Derby는 열린 결과가 읽는 테이블을 지우거나 이름을 바꾸는 것을 거절한다고 공개된 이슈(DERBY-2994)에 있다. 필요하면 재고 나서 `isRefusedDuringRead`를 재정의한다.

#### 확인한 결과 (SQLite, 고치기 전 빌드와 고친 빌드, 스크래치 작업 공간)

| 경우 | 고치기 전 | 고친 뒤 |
|---|---|---|
| Object Explorer처럼 모든 테이블의 열·키·관계를 쉬지 않고 읽는 동안 `DROP TABLE` | 1,000번 중 337번 거절 | 3,000번 중 0번. 평균 20 ms, 가장 긴 것 160 ms |
| 외래 키 41개, 열 153개인 테이블을 복사하고 앱이 연 개체 창이 읽는 동안: 쿼리로 지우기, 탐색기의 삭제, 다시 만드는 복사(각 60번, 다른 테이블도 계속 읽음) | 12, 11, 14번 거절 | 모두 0번 |
| 7초 열려 있는 앱의 읽기, `DROP TABLE IF EXISTS` 1,000문장 | 0.4초 | 5.2초(한 번만 기다림). 이어지는 `DROP TABLE`은 바로 오류, 읽기가 끝난 뒤에는 실행됨 |
| 앱의 읽기가 겹치며 끊이지 않음, `DROP TABLE` | 바로 오류 | 5.0초 뒤 오류 |
| 쿼리 창에서 `DROP TABLE` 세 문장, 4초 읽기, 0.7초 뒤 중지 | 첫 문장에서 오류 | 바로 멈춤, 세 테이블이 모두 남음 |
| 사용자의 결과가 열려 있음, 입력한 `BEGIN` 안, 세션이 연결을 쥠, 같은 스레드의 결과가 열려 있음 | 바로 오류 | 같음 |
| 읽는 스레드가 지우는 스레드의 잠금을 기다림 | 바로 오류 | 0.3초 뒤(읽는 쪽이 잠금을 기다리기 시작한 때) 오류. 읽기는 끝까지 감 |
| 테이블을 계속 읽는 동안 INSERT 5,000문장(세 번) | 38.6초, 37.5초, 35.9초 | 36.9초, 37.5초, 35.9초 |

#### 한계

- 글을 모르는 Agent의 문장은 단일 연결에서 `SELECT`라도 앱의 읽기를 기다린다. 읽기는 보통 몇 ms이고, 길어도 읽기 하나에 5초다.
- 입력한 `BEGIN` 안에서는 전과 같이 거절될 수 있다.
- 회귀 테스트는 실행하지 않았다.

### 자기 트랜잭션을 기다리는 읽기 (2026-12-28, 작업 1126, `chromite/task-1126-own-transaction-wait`)

#### 문제

SQL Server에서 수동 커밋 창(또는 `BEGIN TRAN`을 입력한 창)이 `ALTER TABLE`, `CREATE INDEX`, `CREATE TABLE`을 실행하고 그 테이블을 `SELECT`하면 창이 끝없이 멈췄다.
중지는 읽기 하나만 멈추고 다음 읽기가 다시 기다렸다. 두 번째 중지는 듣지 않았고, 문장이 실행 중이라 롤백도 거절됐다. 앱을 끝내야 풀렸다.
그 테이블의 열과 인덱스를 앱이 이미 읽은 뒤면 멈추지 않는다.

SELECT 때문이 아니라 앱의 읽기 때문이다. 창의 SELECT는 자기 트랜잭션의 잠금에 막히지 않지만, 앱은 테이블 정보를 다른 세션(메타데이터 세션)으로 읽는다. 그 읽기는 커밋하지 않은 DDL의
잠금을 기다리고, 창은 그 읽기를 기다린다. 서버에는 한 세션이 다른 세션을 기다리는 것만 보여 교착으로 풀리지 않는다.

읽는 자리는 둘이다.

| 자리 | 무엇을 위해 | 읽지 못하면 |
|---|---|---|
| 문장을 보내기 전, `SQLServerDataSource.isForceTransform` | 클러스터형 columnstore 인덱스가 있는 테이블이면 행 수 제한을 `TOP`으로 적음. 서버가 그런 테이블에 스크롤 커서를 거절하기 때문이다 | 첫 페이지는 같다. 그런 테이블이면 "다음 행 읽기"가 서버의 오류 35370으로 끝남. 값이 달라지거나 말없이 빠지지 않는다 |
| 결과가 온 뒤, `DBExecUtils.bindAttributes` | 결과의 열을 테이블의 열과 키에 이음(편집) | 결과가 읽기 전용이고 표가 이유를 말함 |

작업 1475부터 SQL Server에서는 첫째 자리를 읽지 않는다. 문장의 글만 보고 `TOP`을 적고 커서를 쓰지 않으므로 "다음 행 읽기"의 오류 35370도 없다(model-fixes.md "함수 안을 자르던 행 수 제한").
첫째 자리는 드라이버의 제한을 그대로 쓰는 같은 계열의 서버(Babelfish, Synapse, jTDS)에만 남아 있다. 아래 시간과 결과는 그 전에 잰 것이다.

#### 고친 것

`SQLServerExecutionContext.statementExecuteStarted`: 이 연결의 다른 세션에 열린 트랜잭션이 있는 동안(수동 커밋 세션이 문장을 실행하는 중에도) 메타데이터 세션은 잠금을 1초만 기다린다(`SET LOCK_TIMEOUT 1000`).
넘으면 서버가 오류 1222로 답한다. 트랜잭션이 끝나면 다음 읽기부터 원래 값으로 돌아간다.

- **어느 세션인가**: 앱의 메타데이터 세션만이다. 사용자의 세션에는 아무것도 보내지 않는다. "단일 연결"에는 메타데이터 세션이 없고, 한 세션은 자기 잠금에 막히지 않는다.
- **왜 읽는 자리가 아니라 세션인가**: 탐색기나 자동완성의 읽기가 먼저 잠금을 기다리면 창의 읽기는 그 세션의 차례를 기다린다. 두 자리에만 한도를 두면 그때 다시 멈춘다.
- **왜 문장마다 보나**: 한 세션이 여러 문장을 읽는 사이에 창이 DDL을 실행할 수 있다. 시작한 문장은 이 연결의 다른 세션을 기다리게 하므로 문장이 나가기 전에 값이 바뀌지 않는다. 서버에 보내는 것은 값이 바뀔 때뿐이다.
- **왜 쿼리 제한 시간이 아닌가**: 잠금을 기다리는 시간만 센다. 느린 서버에서 오래 걸리는 읽기는 전과 같다.
- **시작 쿼리의 `SET LOCK_TIMEOUT`**: 처음 바꾸기 전에 읽어 두었다가 되돌린다. 1초보다 짧으면 그 값을 쓴다.
- **열린 트랜잭션이 없으면** 전과 같이 기다린다. 그 잠금은 남의 것이고, 창은 그것을 놓을 수 없는 상태가 아니다.

#### 확인한 결과 (SQL Server, 시험 서버, 스크래치 작업 공간)

| 경우 (수동 커밋) | 고치기 전 | 고친 뒤 |
|---|---|---|
| 새 연결에서 `ALTER TABLE` 뒤 `SELECT` | 끝나지 않음, 롤백 거절 | 2.2초, 읽기 전용, 롤백됨 |
| 새 연결에서 `CREATE INDEX` 뒤, `CREATE TABLE` 뒤 `SELECT` | 끝나지 않음, 롤백 거절 | 2.1~2.4초, 롤백됨 |
| 테이블 목록만 읽은 뒤 `ALTER TABLE`, `SELECT` | 끝나지 않음, 중지하면 끝남 | 2.4초, 롤백됨 |
| 테이블을 이미 조회한 뒤 `ALTER TABLE`, `SELECT` | 0.2초 | 0.2초 |
| `UPDATE` 뒤 `SELECT` | 0.3초 | 0.3초 |
| 자동 커밋에서 입력한 `BEGIN TRAN`, `ALTER TABLE`, `SELECT` | 재지 않음 | 2.3초. 입력한 `ROLLBACK` 뒤에는 0.2초이고 편집됨 |
| `ALTER TABLE` 뒤 결과의 필터, 행 수 세기, 예상 실행 계획 | 재지 않음 | 필터 2.2초, 행 수와 계획은 기다리지 않음 |
| columnstore 테이블에 `ALTER TABLE`, `SELECT`, 다음 행 읽기 | 재지 않음 | 첫 200행은 보이고, 다음 행은 오류 35370. 롤백하고 다시 실행하면 다음 행도 읽힘(작업 1475부터는 바로 읽힘) |
| 창이 트랜잭션을 20번 열고 끝내는 옆에서 여덟 스레드가 메타데이터를 읽음 | | 읽기 771번에 오류 없음, 열려 있는 동안 늘 1000, 끝난 뒤 늘 -1 |
| 시작 쿼리가 5000 또는 300으로 둔 연결, 그 사이에 다시 연 메타데이터 세션 | | 트랜잭션 동안 1000 또는 300, 끝난 뒤 5000 또는 300 |

- PostgreSQL과 MariaDB에서는 같은 순서가 0.2~0.3초였다. PostgreSQL의 카탈로그 읽기는 잠금을 기다리지 않고, MariaDB와 MySQL의 DDL은 바로 커밋된다. MySQL과 Oracle에서는 실행해 보지 않았다.
- 언제부터인가: 작업 1011이 없는 빌드에서도 같은 두 자리에서 멈췄다. 문장을 보내기 전의 읽기는 26.1.0부터 26.4.3까지 모든 판의 코드에 그대로 있다. 그 판들을 실행해 보지는 않았다.

#### 한계

- 트랜잭션이 열려 있는 동안 같은 테이블을 다시 실행해도 매번 약 2초를 기다린다. 읽지 못한 것은 기억하지 않는다.
- 그동안 Object Explorer와 개체 창도 그 잠금에 걸리는 목록을 읽지 못하고 1초 뒤 "Lock request time out period exceeded" 오류를 보인다. 전에는 트랜잭션이 끝날 때까지 기다렸다. 끝난 뒤 새로 고치면 읽힌다.
- 메타데이터 세션으로 대상 테이블을 만드는 테이블 복사와 가져오기도 자기 창의 잠금에 걸리면 기다리지 않고 1초 뒤 오류로 끝난다. 실행해 보지 않았다. 탐색기와 디자이너의 DDL은 다른 세션이라 전과 같다.
- `BEGIN TRAN`과 DDL을 한 번에 보낸 자동 커밋 창에서는, 그 문장이 실행되는 동안 시작한 앱의 읽기가 한도 없이 기다린다. 이어지는 실행은 그 읽기를 기다리지만 중지할 수 있고, 창이 비어 있으므로 롤백도 된다.
- 다른 프로그램이나 다른 연결의 트랜잭션이 잠근 테이블은 전과 같이 그것이 끝날 때까지 기다린다. 중지는 듣는다.
- Azure Synapse, Babelfish, Fabric은 서버가 없어 확인하지 못했다. 서버가 `SET LOCK_TIMEOUT`을 거절하면 전처럼 한도 없이 기다린다.
- 회귀 테스트는 실행하지 않았다.

### 첫 질의 전의 트랜잭션 (2026-12-29, 작업 1139, `chromite/task-1139-first-query`)

#### 문제

26.5.1까지 PostgreSQL 쿼리 창에서 `BEGIN` 뒤의 `SET TRANSACTION ISOLATION LEVEL …`이 "must be called before any query"(25001)로 거절되고 트랜잭션이 중단되었다. psql에서는 된다.
수동 커밋에서는 첫 `SET TRANSACTION`은 되고 두 번째가 같은 오류로 끝났다. Chromite Agent의 `runSql`과 `runScript`도 같았다.
`BEGIN ISOLATION LEVEL REPEATABLE READ` 뒤에 다른 세션이 커밋한 행은 창의 첫 질의에 보이지 않았다. psql에서는 보인다.

원인은 앱의 읽기다. PostgreSQL은 앱이 보낸 `SELECT`도 트랜잭션의 첫 질의로 세고 스냅숏을 잡는다. 저장점으로 되돌려도 그대로다. 사용자의 문장이 끝날 때마다 앱이 보낸 것은 다음과 같다.

| 보낸 것 | 무엇을 위해 | 지금 (첫 질의 전) |
|---|---|---|
| `pg_settings`의 `reset_val` | 세션이 시작할 때의 `search_path` | 세션을 열 때 한 번만 읽음 |
| `SELECT current_schema(),session_user` | 창이 보이는 기본 스키마 | 보내지 않음. `search_path`·역할을 바꾸는 `SET`·`RESET` 뒤에만 `SHOW`로 읽음 |
| 저장점 안의 `pg_locks`·`pg_cursors` 질의 | 트랜잭션이 무엇을 쥐고 있나(상태 줄, 닫기 질문, 유휴 감시, Agent) | 보내지 않음. 보낸 문장에서 안 것으로 답함 |

Agent가 호출마다 읽는 `SHOW search_path`는 스냅숏을 잡지 않아 그대로 둔다.

첫 번째 읽기는 `statement_timeout`이 아주 짧은 세션에서 시간 초과로 끊겨 사용자의 트랜잭션을 중단시키기도 했다. 앱의 읽기라 창은 아무 말도 하지 않았고, 뒤의 `COMMIT`이 롤백이 되었다.

#### 규칙

`JDBCTransactionStart`(드라이버 연결마다 하나)가 "아직 질의를 실행하지 않은 트랜잭션"과 그것이 쥔 것을 기억한다. 그동안 `JDBCTransactionProbe.probe`는 묻지 않고 그 답을 준다.

- **트랜잭션이 없다는 말은 하지 않는다.** 그것은 전처럼 드라이버의 프로토콜 상태(`IDLE`)만 말한다. 중단된 트랜잭션(`FAILED`)도 전과 같다.
- **시작**: 앱이 아는 문장 하나가 프로토콜 상태를 `IDLE`에서 `OPEN`으로 바꾼 때만. 드라이버가 첫 문장 앞에 `BEGIN`을 보내는 수동 커밋도 같다. 이미 열려 있던 트랜잭션은 모르는 것이라 묻는다.
- **아는 문장**(`PostgreDialect.readBeforeFirstQuery`): 서버가 스냅숏 없이 실행하는 `BEGIN`, `START TRANSACTION`, `SET`, `RESET`, `SHOW`, `SAVEPOINT`, `RELEASE`, `LOCK`, `LISTEN`, `UNLISTEN`, `NOTIFY`. 한 글에 문장이 하나일 때만이다.
  `BEGIN`·`START TRANSACTION`·`SET TRANSACTION`은 "명시적으로 시작함", `LOCK`은 "잠금"으로 답하므로 창 닫기와 연결 끊기는 전처럼 묻는다.
- **끝**: 그 밖의 모든 문장, 오류, 저장점까지의 롤백, 커밋과 롤백, 커밋 방식 바꾸기, 다시 연결(새 연결이다), 그리고 문장의 층을 거치지 않는 것(드라이버의 메타데이터 호출, 매개변수 형식 묻기, `COPY`, Agent의 읽기 도구).
  끝난 뒤에는 전처럼 서버에 묻는다. 한 연결에 두 문장이 겹쳐 보내지면 둘 다 모르는 것으로 센다.
- **PostgreSQL 자신(Timescale, Google Cloud SQL 포함)만** 한다. 같은 방언을 쓰는 다른 서버는 전에도 상태를 묻지 않았고, 어떤 명령이 스냅숏을 잡는지 확인하지 못했다.

첫 질의 뒤에 남은 `SELECT current_schema(),session_user`는 저장점 안에서 보낸다. 실패해도 사용자의 트랜잭션은 중단되지 않는다.

#### 확인한 결과 (PostgreSQL 17, 시험 서버, 스크래치 작업 공간, 서버로 가는 문장을 기록함)

| 경우 | 고치기 전 | 고친 뒤 |
|---|---|---|
| `BEGIN`, `SET TRANSACTION ISOLATION LEVEL SERIALIZABLE`(한 번에, 따로) | 25001, 중단됨 | 됨, `serializable` |
| 이어서 `SET TRANSACTION READ ONLY, DEFERRABLE` | 중단됨 | 됨 |
| 수동 커밋에서 `SET TRANSACTION` 두 번, `SET` 뒤의 `SET TRANSACTION` | 두 번째가 25001 | 됨 |
| `BEGIN ISOLATION LEVEL REPEATABLE READ`(또는 수동 커밋의 `SET TRANSACTION`), 다른 세션이 1행을 커밋, 첫 `count(*)` | 0 | 1 |
| 다른 세션이 내보낸 스냅숏으로 `SET TRANSACTION SNAPSHOT`, 그 세션 뒤에 커밋된 행 | 25001 | 됨, 그 행은 보이지 않음 |
| `BEGIN`, `SET LOCAL search_path`, `SET TRANSACTION …` | 25001 | 됨. 창은 바꾼 스키마를 보임 |
| Agent의 `runSql` 여러 번, `runScript` 한 번으로 같은 순서(자동 커밋, `runSql`은 수동 커밋도) | 25001 | 됨. 결과는 트랜잭션이 열려 있다고 말함 |
| `BEGIN`, `INSERT`, `SET LOCAL statement_timeout = 1`, `COMMIT` | 말없이 중단, 저장되지 않음 | 저장됨 |
| `BEGIN`, `LOCK TABLE` 뒤 상태 줄, 유휴 알림, 창 닫기, 연결 끊기 | 열린 트랜잭션, 알림, 물음(창 닫기는 재지 않음) | 같음, 창 닫기도 물음 |
| 단일 연결에서 `BEGIN` 뒤 Object Explorer가 테이블을 읽음 | 재지 않음 | 그 뒤는 서버에 묻고, `SET TRANSACTION … DEFERRABLE`은 25001 |
| `BEGIN` 뒤 연결이 끊김 | 재지 않음 | 새 세션은 트랜잭션 없음, 다시 `BEGIN`과 `SET TRANSACTION`이 됨 |

수동 커밋에서 `SET TRANSACTION`만 실행한 창의 상태 줄은 "조회 트랜잭션 · 스냅숏 유지"에서 "열린 트랜잭션"으로 바뀌었고, 창을 닫으면 묻는다. 전에 보이던 스냅숏은 앱의 질의가 잡은 것이었다.

#### 한계

- 단일 연결에서는 Object Explorer, 자동완성, 디자이너, DDL 탭의 읽기도 사용자의 트랜잭션에서 돈다. `BEGIN`과 첫 질의 사이에 읽으면 그것이 첫 질의가 된다.
- 첫 질의 전에 `search_path`를 바꾸면 창은 경로에서 존재하는 첫 스키마를 보인다. 사용 권한이 없는 스키마면 첫 질의 뒤에 바로잡힌다. 스키마 목록을 아직 읽지 않았으면 전의 스키마를 보인다.
- 한 글에 문장이 여럿이거나 문자열에 `;`가 든 `SET`처럼 앱이 확신하지 못하는 글 뒤에는 전처럼 서버에 묻는다. 그것이 첫 질의가 된다.
- Agent의 호출이 `search_path`를 바꾸면(`SET LOCAL`도) 앱은 다음 호출 전에 되돌린다([ai-agent.md](ai-agent.md) "호출이 시작하는 DB와 스키마"). 그 문장이 첫 질의라서 다음 호출의 `SET TRANSACTION ISOLATION LEVEL`은 거절된다. `runScript` 한 번에 함께 보내면 된다.
- 서버의 설정 파일이나 역할의 기본 `search_path`가 바뀌면 이미 열린 세션은 다시 연결할 때까지 전의 시작 경로를 쓴다.
- `COPY`와 매개변수 형식 묻기가 기억을 지우는 것은 코드로만 확인했다. 다른 PostgreSQL 계열 서버는 없어 확인하지 못했다.

## 기록과 서버가 다를 때 (2026-12-08, 앱 변경 287·289·302·305·306, `chromite/transaction-record-follows-server`)

앱은 연결의 트랜잭션을 두 곳에 둔다. 쿼리 관리자 기록(`QMMConnectionInfo`·`QMMTransactionInfo`: 트랜잭션 로그의 행, `QMUtils.isTransactionActive`)은 앱이
부른 커밋·롤백과 실행한 문장으로 만든다. 추적기(`QMTransactionTracker`)는 DB에 물은 답을 둔다(상태 줄, 닫기·끊기·종료 질문). 서버가 스스로 트랜잭션을
끝내거나, 호출이 실패하거나, 호출이 알려지지 않으면 기록이 틀린다.

### 재현 (고치기 전, 시작 커밋 ce8e12fc90, 시험 VM, 스크래치 작업 공간, 수동 커밋, 시험 개체 `chr_tx`)

- **302** PostgreSQL: `UPDATE` 뒤 `SELECT ROW(1, 'a') AS r`. 익명 레코드의 속성을 읽는 `PostgreStructValueHandler`가 저장점을 잡고 되돌리는데
  (`JDBCTransactionSavepoint`), `JDBCConnectionImpl.rollback(Savepoint)`가 드라이버의 저장점으로 바꾼 변수를 넘겨 쿼리 관리자는 늘 `null`을 받았다.
  기록은 트랜잭션 전체의 롤백("transaction END committed=false", 새 트랜잭션 시작)이 되어 트랜잭션 로그가 비고 `isTransactionActive`가 거짓, 시작 시각이
  바뀌었다. 서버는 `idle in transaction`(xid 그대로). 상태 줄과 닫기 질문은 추적기의 답(HOLDING) 덕분에 맞았다. 이 경로를 부르는 곳은 PostgreSQL뿐이다.
  같은 원인의 둘째: 저장점을 넘겨도 `QMMTransactionInfo.rollback`이 찾는 저장점이 없으면(수집기는 저장점을 기록하지 않음) 트랜잭션을 "롤백됨"으로 닫았다.
  표 저장의 저장점 롤백(#479/#481) 뒤 열린 트랜잭션이 "지난 트랜잭션"에서 "롤백됨"으로 보였다.
- **289** SQL Server: 아무것도 없을 때 입력한 `ROLLBACK`(3903), `XACT_ABORT ON`에서 실패한 문장 뒤의 `ROLLBACK`(3903)·`COMMIT`(3902). Oracle: 첫 DML이
  실패(ORA-02290, 서버에 트랜잭션 없음). 실패한 문장은 늘 `transactional`이라 `isTransactionActive`가 참으로 남고, 추적기는 서버 확인 `NONE`인데도 자동 커밋
  전환이 "커밋하지 않은 트랜잭션이 있습니다", 새 연결 없는 표 복사가 "Uncommitted Transaction"을 물었다. 닫기·끊기는 추적기만 보아 묻지 않았다.
  PostgreSQL·MariaDB의 입력한 `ROLLBACK`은 오류가 아니라 해당 없음. PostgreSQL 중단된 트랜잭션, MariaDB 실패 문장은 서버에 트랜잭션이 남아 맞게 물었다.
- **306** 새 연결 없는 데이터 적재가 창의 세션을 쓸 때(창이 주 문맥을 함께 쓰고 메타데이터 문맥은 따로: "단일 연결" 끔 + 쿼리 창 별도 연결 "사용 안 함").
  적재 세션은 기록이 꺼져 있어(`DatabaseTransferConsumer.initExporter`, `enableLogging(settings.isEnableQmLogging())`) 사용자가 질문에 "Commit"/"Roll Back"으로
  답해 끝낸 트랜잭션을 기록도 추적기도 듣지 못했다. 네 DB 모두 서버는 끝났는데(관찰 세션: 행이 커밋되었거나 되돌려짐, 트랜잭션 없음) 상태 줄 "열린 트랜잭션
  (변경)", 트랜잭션 로그 1행, 닫기·끊기·자동 커밋 전환 질문이 모두 떴다. 다음 문장이 이미 끝난 문장과 한 트랜잭션으로 세어졌다. "단일 연결"이면 대상 DDL 전
  질문이 기록하는 세션으로 먼저 묻기 때문에 이 경로에 닿지 않았다.

### 고친 것 (모델 번들 두 개: `com.seizia.chromite.model`, `com.seizia.chromite.model.jdbc`)

- 302: `JDBCConnectionImpl.rollback(Savepoint)`는 받은 저장점(`JDBCSavepointImpl`, 아니면 감싼 것)을 쿼리 관리자에 넘긴다. `QMMTransactionInfo.rollback`은
  저장점까지의 롤백이면 트랜잭션을 닫지 않고, 기록된 저장점이 있을 때만 그 뒤의 저장점을 닫는다.
- 289: `QMUtils.isTransactionActive`는 `getTransactionState`가 서버 확인 `NONE`이면 거짓이다. #484/#490의 같은 판단(추적기의 서버 확인 답)을 다시 쓴다.
  그 답은 뒤에 실행된 문장이 "다시 물을 것"으로 만들고 변경·실패한 문장이 보이면 무시되므로(2026-12-06 "실행 중인 작업의 트랜잭션 상태") 새 트랜잭션을
  가리지 않는다. 답할 수 없는 DB(질의 없음, 권한 없음)는 전처럼 기록을 본다.
- 306: 기록을 끈 세션의 커밋·롤백이 성공하면(`JDBCExecutionContext.commit/rollback`, `JDBCConnectionImpl.commit/rollback/rollback(Savepoint)`)
  `QMUtils.handleUnloggedTransactionEnd`가 문맥의 기록을 끝내고(`QMMConnectionInfo.commit/rollback`) 추적기에 알린다
  (`QMTransactionTracker.handleUnloggedTransactionEnd`: "없음", 시작 시각 지움, "다시 물을 것"; 저장점이면 "다시 물을 것"만).
  - 보이는 것과 떼어 둔 방법: 처리기 목록(`QMUtils.getDefaultHandler()`)을 거치지 않고 기록 객체와 추적기를 직접 부른다. 수집기의 `tryFireMetaEvent`를
    거치지 않으므로 Query Manager 창·SQL 로그 파일에 행이 생기지 않고, 스마트 커밋(`SmartCommit.RecoverHandler`)도 듣지 않는다(문맥을 연 뒤의 커밋과
    무효화의 롤백이 기록을 끈 이유가 바로 스마트 커밋이었다). 그 세션의 문장은 전처럼 기록되지 않으므로 트랜잭션 로그에도 나오지 않는다.
  - 작업으로 묻지 않는 이유: 기록을 끈 세션은 문장을 알리지 않아 언제 끝나는지 모르고, 적재는 커밋 뒤에도 같은 연결로 계속 넣는다. 곁에서 묻는 작업은
    저장점 롤백 뒤와 같은 위험이 있다(앱 변경 291). 그래서 그 "없음"은 DB에 묻지 않고 정한 답인데, `getTransactionState`는 서버의 답처럼
    `serverChecked`로 준다. 실제로 다시 묻는 것은 다음 중 먼저 오는 것이다: 그 문맥에서 다음 사용자 작업의 세션이 닫힐 때와 수동 커밋 문맥의
    내부 세션(메타데이터 읽기 등)이 닫힐 때(`QMTransactionTracker.handleSessionClose`), 기록되는 커밋·롤백·커밋 방식 변경(`changed`의 작업; 적재가
    시작할 때 커밋 방식을 바꿨으면 끝에 되돌리는 `DatabaseTransferConsumer.closeExporter`의 `setAutoCommit`), `refreshTransactionState`를 부르는
    곳(스크립트 작업의 커밋, Agent, 실패한 커밋 뒤, 조회만 한 트랜잭션 끝내기)과 `isNothingToLose`를 부르는 곳(표 저장, 값 목록, 실행 계획, 내보내기
    읽기, 백업). 닫기·연결 끊기·종료·커밋 방식 전환·자동 커밋 적용·예약 작업의 질문은 기억된 답만 읽고 묻지 않는다.
  - 실패한 호출(2026-12-08 검토 뒤): 기록은 그대로 두고, 예외를 넘기기 전에 실패한 호출의 스레드가 DB에 한 번 묻는다
    (그때 `QMUtils.handleUnloggedTransactionFailure`, 287부터 기록을 켠 세션과 함께 `QMUtils.handleTransactionEndFailure`
    → `QMTransactionTracker.refresh`; `JDBCExecutionContext.commit/rollback`,
    `JDBCConnectionImpl.commit/rollback/rollback(Savepoint)`). 앞선 커밋 뒤 정한 "없음"이 남으면 적재 끝의 롤백이 실패하고 연결이 살아 있을 때
    커밋하지 않은 행을 가렸다(열린 트랜잭션을 숨기지 않는다는 원칙). 작업이 아니라 그 호출의 스레드가 드라이버 호출이 끝난 뒤 묻으므로 곁에서
    도는 것이 없다. 질의는 연결에 직접 보내는 방언의 질의라 문장 등록(`statementExecuteStarted`, 앱 변경 309의 기다림)을 거치지 않고, 같은
    스레드라 자기를 기다리지도 않는다. 끊긴 연결은 답이 없다(트랜잭션도 함께 끝남). 원래 예외는 그대로 넘어가고 질의의 실패는 debug로 남긴다.
    롤백 경고(`JDBCUtils.isRollbackWarning`)는 성공이다. 기록을 켠 경로는 이때 바꾸지 않았고 287에서 고쳤다(아래 "287").

고르지 않은 방법: (1) 기록을 끈 세션에서도 `handleTransactionCommit`을 처리기 목록으로 보내기 — 스마트 커밋이 듣고 자동 커밋으로 바꿀 수 있다(세션 변경).
(2) 추적기에만 알리기 — 상태 줄은 맞지만 트랜잭션 로그가 끝난 문장을 지금 트랜잭션으로 보이고 다음 문장과 섞는다. (3) 289를 호출하는 곳마다
(`CommitModeSwitch`, `DatabaseTransferConsumer`, `SQLScriptExecuteHandler` 등 7곳) 고치기 — 같은 원인이 남는다. (4) 3903/3902 오류 번호로 기록을 끝내기 —
SQL Server 전용이고 Oracle의 첫 DML 실패를 못 다룬다.

### 확인 (고친 빌드, 같은 방법)

| 경우 | PostgreSQL | SQL Server | MariaDB | Oracle |
|---|---|---|---|---|
| 302 익명 레코드 읽기 뒤 기록 | 전: END committed=false, 로그 0행 / 후: 트랜잭션 열림, 로그 2행, 시작 시각 그대로, 서버 `idle in transaction` | 경로 없음 | 경로 없음 | 경로 없음 |
| 289 입력한 ROLLBACK(3903) 뒤 자동 커밋 전환 | 해당 없음(오류 아님) | 전: 트랜잭션 질문 / 후: 공유 세션 안내만 | 해당 없음 | 해당 없음 |
| 289 `XACT_ABORT` 롤백 뒤 ROLLBACK, 전환·표 복사 | - | 전: 두 질문 / 후: 질문 없이 적재 | - | - |
| 289 첫 DML 실패 뒤 자동 커밋 전환 | 묻는다(중단된 트랜잭션, 서버 OPEN), 전후 같음 | 묻는다(서버 OPEN), 전후 같음 | 묻는다(서버 LOCKS), 전후 같음 | 전: 트랜잭션 질문 / 후: 안내만(서버 NONE) |
| 306 적재 질문에 Commit 뒤 상태 줄·닫기·끊기·전환 | 전: 열림·셋 다 물음 / 후: 숨김·묻지 않음 | 같음 | 같음 | 같음 |
| 306 적재 질문에 Roll Back (PostgreSQL) | 전: 열림·셋 다 물음 / 후: 숨김·묻지 않음 | - | - | - |
| 기록을 끈 세션: 커밋 뒤 넣은 행, 롤백 실패(연결 살아 있음) | 전(ddcba0e7ab): `NONE`·닫기·끊기 묻지 않음, 서버 `idle in transaction` / 후: `OPEN`(CHANGES, LOCKS)·닫기·끊기·전환 물음 | 같음(서버 열린 트랜잭션 1, 행 12) | 같음(INNODB_TRX RUNNING, 바뀐 행 1) | 같음(답 HOLDING) |

대조(고친 빌드): 쿼리 창의 커밋·롤백(기록 END committed=true/false, 상태 줄), 표 저장의 저장점 롤백 뒤 사용자 트랜잭션이 열림으로 남음(기록도 "열림",
전에는 "롤백됨"), 정말 열린 트랜잭션에서 닫기·끊기·전환 질문(물음)과 없을 때(묻지 않음), "새 연결 열기" 켬(사용자 트랜잭션 그대로 열림, 닫기 질문)과
끔(열린 것 없을 때 질문 없이 적재)은 네 DB 모두 전과 같았다. 적재 뒤 유휴 알림(PostgreSQL, 알림 15초): 적재 뒤 상태는 `NONE`이라 유휴 감시가 볼 트랜잭션이
없고 45초 동안 알림 창이 없었다. 다만 열린 트랜잭션을 45초 둔 대조에서도 대화상자를 찾지 못해, 알림이 뜨는 모양은 이 시험으로 확인하지 못했다.

### 남은 것

- 306의 정한 "없음"(위 "작업으로 묻지 않는 이유"): 새 연결 없는 적재가 도는 동안 창의 문맥은 묻지 않은 "없음"이다. 적재의 중간 커밋 뒤 넣은 행이
  서버에 남아 있어도 상태 줄은 숨고, 그 사이 닫기·끊기·종료·전환 질문은 묻지 않는다. 적재가 끝나면 `closeExporter`의 롤백이 실제로 트랜잭션을
  끝내므로 답이 맞아진다. 그 롤백이 실패하고 연결이 살아 있으면 실패한 호출이 묻는 답(위 "실패한 호출")이 남은 행을 열린 트랜잭션으로 보인다.
- 적재 끝 롤백이 실패하면 `closeExporter`가 `setAutoCommit` 되돌리기(1021)도 건너뛴다(자동 커밋 연결에서 시작한 적재는 수동 커밋으로 남음).
  이 작업에서 고치지 않았다(보고만).
- 트랜잭션 로그의 행은 여전히 기록에서 온다. 289에서 서버가 롤백한 뒤에도 실패한 `ROLLBACK`·롤백된 `UPDATE`가 "없음" 요약 아래 행으로 보인다
  (287에서도 고치지 않음, 보고만).
- 287은 아래 "287"에서 고쳤다. 305(서버가 스스로 끝낸 트랜잭션의 알림, 선택지 (f))는 사용자 결정(2026-12-08)으로 하지 않는다: 추적기가 바뀔 때의
  알림도, "커밋 없이 끝났습니다" 같은 글도 없다. 드라이버 API 조사(그때 기록): pgjdbc 42.7.14는 중단된 트랜잭션의 `commit()`을 오류 없이 보내고
  (`raiseExceptionOnSilentRollback` 같은 설정은 이 판에 없음) 상태를 왕복 없이 `BaseConnection.getTransactionState()`(IDLE/OPEN/FAILED)로 준다.
  MariaDB는 `getContext().getServerStatus()`(이미 `MySQLDialect`의 질의가 씀), ojdbc는 내부 `oracle.jdbc.internal.OracleConnection.getTransactionState()`,
  mssql-jdbc는 공개 API가 없다(`IF @@TRANCOUNT > 0 COMMIT TRAN`이라 조용함).

### 287: 커밋은 커밋했을 때만 (2026-12-08, `chromite/commit-says-what-happened`)

사용자 결정(2026-12-08): 위 조사의 셋 중 확실한 둘만 고친다. ② PostgreSQL 중단된 트랜잭션의 커밋, ③ 성공한 커밋만 커밋으로 기록. ①(305의 알림)은 하지 않는다.

재현(시작 커밋 38772fb4fc, 시험 VM PostgreSQL 17·Oracle, 스크래치 작업 공간, 수동 커밋, 시험 개체 `chr_tx`; 중단은 CHECK 제약 위반 UPDATE, 커밋 실패는
지연 UNIQUE 제약):

- ② Query > Commit, 입력한 `COMMIT`, 닫기 질문의 Commit, "커밋하고 전환", 스크립트 작업 끝 질문의 Commit: 모두 기록 "END committed=true", 추적기 없음,
  서버는 롤백(행 그대로, `idle`). 오류 창은 없었다(닫기 질문은 그 전에 "중단된 트랜잭션: 롤백만 끝낸다"고 말함). Chromite Agent의 commitTransaction은 "1개 끝냄",
  서버에는 COMMIT이 가고 행은 그대로. 입력한 `END`는 기록이 열린 채 남았다(서버는 끝남, `END`는 COMMIT으로 분류되지 않음).
- ③ 결과 표의 저장하고 커밋·Query > Commit의 커밋이 지연 제약으로 실패(PostgreSQL 23505, Oracle ORA-02091): 기록 "END committed=true". 화면 글(#490의
  "커밋하지 못해 DB가 트랜잭션을 롤백했습니다")은 맞았다. 자동 커밋 세션의 `BEGIN` 트랜잭션에 문맥 커밋(드라이버가 25P01로 거절, 트랜잭션은 남음): 추적기의
  시작 시각이 지워졌다(실패한 커밋을 알렸음).

근본 원인:

- ② pgjdbc는 중단된(FAILED) 트랜잭션의 `commit()`에 COMMIT을 보내고, 서버는 롤백하며 오류 없이 답한다. 앱이 보내는 커밋
  (`JDBCExecutionContext.commit`, `JDBCConnectionImpl.commit()`, `AgentSql.endTransaction`·`runAtomic`, 자동 커밋 모드의 `IdleTransactionMonitor.commitOrRollback`)은
  성공으로 끝나 커밋으로 기록·보고했다. 입력한 COMMIT·END도 서버의 답은 성공이라, 쿼리 창이 COMMIT 뒤 부르는 트랜잭션 관리자 커밋이 커밋으로 기록했다.
- ③ `JDBCExecutionContext.commit`·`rollback`이 `finally`에서 `handleTransactionCommit`/`handleTransactionRollback`을 불러, 실패한 호출도 끝난 것으로 기록했다.
  `JDBCConnectionImpl.commit()/rollback()`은 이미 성공한 뒤에만 알렸다(306 이후).

고친 것(번들 넷: `model`, `model.jdbc`, `ext.postgresql`, `model.ai.tools`):

- 드라이버가 아는 상태를 한곳에 둠: `JDBCTransactionProbe.readDriverTransaction`(기본 null = 모름), `readDriver`, `isAborted`. PostgreSQL 구현
  (`PostgreDialect.readDriverTransaction`)은 `probeTransaction`이 이미 읽는 `getTransactionState()`를 같은 도우미로 읽는다(왕복 없음, 둘째 반영 경로 없음).
  문맥은 `DBCTransactionProbe.isTransactionAborted`로 내보낸다(모델 번들의 `IdleTransactionMonitor`용).
- ② 앱이 보내는 커밋은 `isAborted`이면 보내지 않고 영어 예외로 실패한다(`DBCTransactionProbe.ABORTED_COMMIT_MESSAGE`, SQL 상태 없음: 25P02면 실행 복구가 중단된
  트랜잭션을 롤백한다). 트랜잭션은 그대로 남고 사용자가 롤백한다. 문맥을 처음 열 때의 커밋(검색 경로 설정 뒤)은 중단됐으면 롤백한다(그 세션에는 사용자의 일이 없음).
- ② 입력한 문장: `JDBCStatementImpl`이 실행 전 중단 여부를 읽고, 성공한 뒤 드라이버가 "없음"이면(`COMMIT`·`END` 등, `ROLLBACK`은 제외해 전처럼 호출한 쪽이
  기록) 기록을 롤백으로 끝내고 문장의 출력에 경고(SQL 상태 01000)를 붙인다. 수동 커밋이면 그 문장의 세션에 표시해, 쿼리 창이 이어 부르는 커밋이 커밋을 한 번 더
  기록하지 않게 한다(`JDBCExecutionContext.abortedTransactionEndedByStatement`; 그때 드라이버가 여전히 "없음"일 때만 따름, 규칙은 아래 "검토 뒤"). PostgreSQL의 `ABORT`도 기록을 롤백으로
  끝내되 경고는 붙이지 않는다(물은 대로 끝남).
- ③ 성공한 커밋·롤백만 기록한다. 실패하면 예외를 넘기기 전에 그 스레드가 DB에 묻는다(`QMUtils.handleTransactionEndFailure`, 306의 실패한 호출과 같은 길,
  기록을 켠 세션까지): 서버에 트랜잭션이 없으면 기록을 롤백으로 끝내고(기록하는 세션은 처리기 목록으로, 끄면 306의 직접 기록) 추적기는 없음, 남았으면 기록은
  열린 채이고 추적기는 그 답, 답이 없으면(끊긴 연결, 질의가 없는 DB, 질의 실패) 기록은 열린 채 둔다. 묻는 쪽으로 틀리는 이유: 열린 트랜잭션을 "없음"으로 보이면
  닫기·끊기·종료 질문이 묻지 않고 지나가 커밋하지 않은 일을 조용히 잃게 한다. 열림으로 남은 것은 다음 질문이나 다음 답이 바로잡는다.
  같은 스레드가 드라이버 호출이 끝난 뒤 묻으므로 곁에서 도는 작업이 없다. 롤백도 같다(롤백 경고는 성공).
- `IdleTransactionMonitor.commitOrRollback`(자동 커밋 모드의 COMMIT 문장)은 성공한 뒤에만 알렸다(그대로). `TransactionRecoveryGuard`의 두 롤백 알림은 연결이 끊긴
  세션(트랜잭션도 끝남)에 대한 것이라 맞다(그대로).
- 스마트 커밋(`SmartCommit.RecoverHandler`)은 알린 커밋을 듣고 자동 커밋으로 돌아간다. 전에는 실패한 커밋도 들었다(실패한 저장하고 커밋 뒤 자동 커밋으로 돌아갈
  수 있었음). 이제 실패한 커밋은 듣지 않고, 서버가 롤백했으면 롤백으로 듣는다.

새 글:

- 예외(영어): "Not committed: an earlier error aborted the transaction, and the database would roll it back instead of committing it. Nothing was sent.
  Only a rollback ends an aborted transaction." 거절 뒤의 상태는 말하지 않는다: 개체 편집기 저장(`AbstractCommandContext`)은 실패하면 스스로 롤백한다(앱 변경
  #230의 결정).
  화면에서는 `ErrorText`가 이 글을 화면 언어로 바꾼다(`error_commit_aborted`, 2026-12-27 작업 891). 한국어: "커밋하지 않았습니다. 앞선 오류로 트랜잭션이 중단되어, 커밋을 보내면
  DB가 롤백합니다. 그래서 아무것도 보내지 않았습니다. 중단된 트랜잭션은 롤백해야만 끝납니다." 로그, 작업 기록 파일, Chromite Agent의 답은 영어 그대로다.
- Chromite Agent 원자 호출(영어): "Not committed: an error aborted the call's transaction, so none of its work was kept (rolled back)."
- 문장 출력(`ModelMessages.model_jdbc_aborted_transaction_rolled_back`): "An earlier error had aborted the transaction: the database rolled it back. Nothing was
  committed." / "앞선 오류로 중단된 트랜잭션이라 DB가 롤백했습니다. 커밋된 것은 없습니다."

부르는 곳에서 보이는 것(거절된 커밋 뒤): Query > Commit·도구 막대·목록 = "PG의 트랜잭션을 끝내지 못했습니다" + 예외(작업 901부터), 닫기·끊기·종료 질문의 Commit =
"…끝내지 못했습니다. 세션이 열린 채 남습니다" + 예외(닫지 않음), 커밋하고 전환 = 커밋 방식을 바꾸지 못했다는 글(수동 커밋 그대로), 자동 커밋 적용 = 그 세션의 이유,
스크립트 작업 끝 질문 = "트랜잭션을 끝내지 못했습니다. 아직 열려 있습니다" + 예외, 데이터 적재 전 질문 = 적재가 예외로 실패(트랜잭션 그대로),
Chromite Agent commitTransaction = "Commit failed: " + 예외(열린 것으로 남음). 모두 맞다. 결과 표의 저장하고 커밋은 중단된 트랜잭션에서 저장 문장이 먼저
실패해 커밋에 닿지 않는다(전후 같음). 개체 편집기 저장은 선택적 동작이 실패해 트랜잭션이 중단된 경우에 닿을 수 있고, 거절 뒤 스스로 롤백한다
(전에는 커밋으로 보고되었으나 서버는 롤백). 예외 글이 상태를 말하지 않는 이유다.

DB별 적용: 드라이버 상태는 `PostgreServerPostgreSQL`(그 하위 Google Cloud·Timescale 포함)일 때만 읽는다. Greenplum, Redshift, CockroachDB, YugabyteDB,
Materialize, CrateDB, RisingWave, Kingbase, GaussDB, EDB 등 PostgreSQL 번들을 다시 쓰는 서버 형식과 pgjdbc가 아닌 드라이버는 "모름"(중단 아님)이라 전과 같다
(같은 프로토콜이라도 서버의 COMMIT 동작을 확인하지 않았으므로 넓히지 않음). 다른 DB의 방언은 읽기를 두지 않아 전과 같다. ③은 모든 DB에 적용된다.

고르지 않은 방법: (1) 드라이버 설정으로 오류 내기 — 번들 pgjdbc 판에 없음. (2) 중단된 트랜잭션의 커밋을 롤백으로 바꿔 보내기 — 사용자가 고른 것이 아닌
롤백이다(묵시적 롤백 금지). (3) 입력한 COMMIT을 보내지 않기 — 사용자의 문장이다. (4) 커밋 실패 뒤 추적기의 작업으로 묻기 — 실패한 호출 곁에서 도는
작업이 생긴다(306과 같은 이유). (5) 오류 번호(23505, ORA-02091)로 롤백을 정하기 — DB마다 다르고 서버에 남은 경우를 못 가린다.

확인(고친 빌드, 같은 방법; 관찰 세션의 서버 답):

| 경우 | 전 | 후 |
|---|---|---|
| ② Query > Commit (PG) | END committed=true, 없음, 서버 롤백(`idle`) | 이벤트 없음, "끝내지 못했습니다", 기록·추적기 열림(ABORTED), 상태 줄 열림, 서버 `idle in transaction (aborted)` |
| ② 입력한 COMMIT | END committed=true, 글 없음 | END committed=false 한 번, 메시지 탭에 새 글, 상태 줄 숨김, 서버 `idle`(롤백) |
| ② 입력한 END | 기록 열림(3문장), 추적기 없음 | END committed=false, 새 글, 기록·추적기 없음, 서버 `idle` |
| ② 닫기 질문 Commit | END committed=true, 창 닫힘 | "…세션이 열린 채 남습니다", 창 그대로, 서버 중단된 채 |
| ② 커밋하고 전환 | END committed=true, 자동 커밋 | 전환 실패 글, 수동 커밋 그대로, 서버 중단된 채 |
| ② 스크립트 작업 끝 질문 Commit | END committed=true, 작업 로그 "서버가 롤백" | 예외를 붙인 "끝내지 못했습니다. 아직 열려 있습니다", 작업 로그 같은 이유, 서버 중단된 채 |
| ② Agent commitTransaction | "1개 끝냄", 서버 COMMIT(롤백) | "Commit failed: Not committed: …", 열린 것 그대로, 서버 중단된 채(그 뒤 롤백으로 정리) |
| ② 결과 표 저장하고 커밋 | 저장 문장 실패, 롤백/유지 질문 | 같음 |
| ② 입력한 ROLLBACK, ROLLBACK TO SAVEPOINT | END committed=false / 추적기 EMPTY | 같음 |
| ③ 저장하고 커밋, Query > Commit 지연 제약 (PG·Oracle) | END committed=true, #490 글 | END committed=false, #490 글 그대로("…DB가 트랜잭션을 롤백했습니다"), 추적기 없음, 서버 행 그대로 |
| ③ 자동 커밋 + BEGIN 뒤 문맥 커밋(25P01, PG) | 추적기 시작 시각 지워짐 | 시작 시각 그대로, HOLDING, 서버 `idle in transaction` |

대조(같은 빌드): 네 DB의 Query > Commit/Roll Back과 입력한 COMMIT/ROLLBACK(END committed=true/false 순서 그대로), 302(PG: 기록 열림, 로그 2행), 289(SQL Server:
전환·끊기·표 복사 질문 없음), 306 적재 질문 Commit(PG: 상태 숨김, 닫기·끊기 묻지 않음), 스마트 커밋의 성공한 커밋(자동 커밋으로 돌아감)이 모두 전과 같았다.
확인하지 못한 것: 한국어 글은 화면에서 보지 않았다(영어 UI로 시험). 개체 편집기의 선택적 동작 실패, 답이 없는 실패(끊긴 연결)는 재현하지 않았다.
`ABORT`와 스크립트 작업 안의 입력한 COMMIT은 아래 "검토 뒤"에서 확인했다.

#### 검토 뒤: 표시는 그 문장의 세션에 바로 이은 커밋만 (2026-12-08)

처음의 표시는 문맥 전체에 걸린 값이라, 커밋이 따르지 않는 경로에서 남았다. 남은 표시는 같은 문맥의 다음 커밋이 드라이버가 "없음"일 때 그 커밋을 지웠다.
드라이버가 "없음"인지만 보는 것으로는 막지 못한다. 입력한 COMMIT이 정말 커밋해도 드라이버는 "없음"이 되기 때문이다.

- 표시가 남던 경로(코드): 스크립트 작업(`SQLScriptProcessor`는 `handleTransactionStatements`를 부르지 않고 따로 연 USER_SCRIPT 세션을 쓴다. 작업은 커밋 방식을
  `NO_COMMIT`이나 `AUTOCOMMIT`으로 두어 171-177의 커밋에 닿지 않는다). 쿼리 창의 문장 중에는 PostgreSQL `END`(COMMIT으로 분류되지 않음)와
  커밋 방식 `AUTOCOMMIT`이 있었다.
- 재현(고치기 전 빌드 6a0a2bcbb9):
  1. 중단된 트랜잭션에서 스크립트 작업이 `COMMIT`을 실행했다.
  2. 같은 창에서 UPDATE를 하고 입력한 `COMMIT`을 실행했다.
  3. 결과: 서버에는 커밋됐지만(행 바뀜) 기록은 열린 채였다. END committed=true가 없었고, 그 뒤의 롤백 정리까지 한 트랜잭션으로 묶였다.
- 규칙: 표시는 문장을 실행한 세션(`JDBCConnectionImpl`)에 묶는다(`JDBCExecutionContext.abortedTransactionEndedByStatement(session)`).
  - 그 세션이 다음 문장을 시작하거나(`JDBCStatementImpl.beforeExecute`) 닫히면 지운다(`abortedEndMarkExpired`).
  - 그 세션의 커밋 한 번이 가져간다(`takeAbortedEndByStatement`). 이때 드라이버가 여전히 "없음"일 때만 그 커밋을 건너뛴다.
  - 다른 세션의 커밋은 표시를 보지도 지우지도 않는다.
  - 문맥의 아무 문장에서나 지우는 규칙은 쓰지 않았다. 공유 문맥에서 문장과 쿼리 창의 커밋 사이에 다른 세션의 문장이 끼면 표시가 지워져, 기록에 끝이 두 번 남는다.
  - 쿼리 창은 같은 세션으로 문장을 실행하고 이어 커밋한다(`SQLQueryExecuteJob` 709-714). 그 사이에 이 세션의 다른 문장은 없다.
- 반대로 어긋나는 경우(쿼리 창은 COMMIT으로 분류하고 문장 쪽은 아님): 이제 표시는 문장 쪽 분류와 상관없이, 수동 커밋에서 `ROLLBACK`이 아닌 모든 문장에 붙는다.
  따라서 END committed=true가 두 번째로 나올 수 없다. 두 쪽은 같은 글을 같은 `SQLQuery`로 분류하므로, ROLLBACK을 두고 어긋나는 경우는 닿지 않는다.
- 확인(고친 빌드):
  - 같은 순서에서 입력한 `COMMIT`이 END committed=true를 한 번 기록했고, 서버도 커밋했다.
  - 스크립트 작업의 `COMMIT`은 작업 로그에 새 글을 남기고, END committed=false를 한 번 기록했다(전후 같음).
  - 대조: 쿼리 창의 입력한 `COMMIT`은 END committed=false 한 번과 메시지 탭의 새 글을 남겼다. `ABORT`는 END committed=false 한 번이고 글이 없다.

더 본 부르는 곳(중단된 PostgreSQL 트랜잭션에서 커밋하는 곳):

| 부르는 곳 | 닿는가 | 전 | 후 |
|---|---|---|---|
| `SQLQueryExecuteJob` 367-372, `SQLScriptProcessor` 171-177 | 아니오. 커밋 방식이 `NO_COMMIT`이나 `AUTOCOMMIT`이라 커밋하지 않는다. 쿼리 창과 예약 실행은 커밋 방식을 바꾸지 않는다 | 작업이 스스로 커밋하지 않음 | 같음 |
| `DatabaseTransferConsumer` 942(사용자 세션에서 오류를 무시하는 적재, 적재 자체의 커밋) | 예 | 적재가 성공으로 끝나고 사용자의 문장은 롤백되어 사라짐 | 적재가 거절 글로 실패하고, 트랜잭션은 중단된 채 남아 사용자가 롤백한다(글이 맞음) |
| `DatabaseTransferConsumer` 619 | 저장점을 지원하지 않을 때만(743-746). 보통은 행마다 저장점을 두고 `keepLoadTransaction`(792-800)을 쓴다 | "성공", 행 잃음 | 실패 글, 그 뒤 `closeExporter`의 롤백("Data Load Rolled Back") |
| `DatabaseTransferUtils` 728, `DBExecUtils.commitContextTransaction`(부르는 곳 `PostgreDataSource`), `PostgreCopyLoader` 222, `PostgreCronManager` 203, `ObjectMaintenanceActions` 552, `SecurityDialect` 434 | 중단된 상태로는 닿지 않는다(바로 앞 문장이 실패하면 커밋하지 않거나 다른 세션) | - | - |
| 디버그 세션(PostgreSQL 686, Oracle 683) | PostgreSQL은 FAILED에서 롤백만 고르게 한다. Oracle에는 중단 상태가 없다 | - | - |

네 번들 밖의 글 중에 틀린 것은 없었다.

끊긴 연결에서 커밋이 실패할 때(코드로 확인): `handleTransactionEndFailure`가 다시 묻지만, 네트워크 시간 제한을 두 번 기다리지는 않는다.
- pgjdbc는 실행 중 IOException이 나면 연결을 닫는다(`abort`). 묻기는 `checkClosed`에서 바로 실패하고, 트랜잭션 상태는 남은 값(FAILED 또는 OPEN)이라 기록은 열린 채다.
- SQL Server(mssql-jdbc)도 입출력 실패에서 연결을 끝내므로, 다음 호출이 "The connection is closed."로 바로 실패한다.
- 문맥이 이미 연결을 놓았으면 묻기는 "없음"을 돌려주고, 기록을 롤백으로 끝낸다.
- 고치기 전에도 #490의 화면 경로(`checkFailedCommit`)가 실패한 커밋 뒤 같은 묻기를 했다. 화면을 더 오래 잡지 않으므로 바꾸지 않았다.
- 실제 끊김(방화벽·터널 차단)은 시험 규칙상 재현하지 않았다.

## 에이전트의 공유 세션 작업과 기록 (2026-12-10, 앱 변경 314, `chromite/agent-work-seen-without-probe`)

### 문제

"단일 연결 사용" 연결에서 Chromite Agent는 쿼리 창과 같은 세션(기본 문맥)에서 실행한다([ai-agent.md](ai-agent.md) "공유 세션의 작업과 기록").
DB에 트랜잭션을 물을 수 없는 연결(방언의 질의가 없는 SQLite)의 수동 커밋 세션에서 에이전트의 UPDATE는 커밋되지 않은 채 남았는데, 앱은 그것을 몰랐다:
상태 줄에 열린 트랜잭션이 없고, `commitTransaction`은 오류 대신 상태를 답했고, 종료·끊기가 묻지 않아 변경이 사라졌다.

### 근본 원인

- 에이전트는 기록을 끈 UTIL 세션에서 JDBC로 직접 실행한다(`AgentSql.run`의 공유 세션 분기). 쿼리 관리자의 기록에도, `QMTransactionTracker`에도
  그 문장이 없다.
- `QMUtils.getTransactionState`는 DB의 답이 없으면(`JDBCTransactionProbe`가 null) 트랜잭션이 끝난 뒤의 사용자 문장으로 정한다. 사용자 문장이 0개라
  `NONE`이었다. 호출 뒤의 `refreshTransactionState`도 같은 값을 읽어 `sharedOpen`이 거짓이었다.
- 같은 상태를 읽는 곳이 모두 따라 틀렸다: 상태 줄, `ExitTransactionCheck`(종료·끊기), 유휴 연결 닫기(`DataSourceMonitorJob.isInUse`), #92의 공유 세션
  거절(`ConnectionTools.endTransaction`), 결과의 `transactionOpen`. `DBServiceUnrecordedSessions`(`AgentSql.isInUse`)는 에이전트 자신의 `pending`과
  잠금만 보며 공유 세션의 트랜잭션은 위 상태에 맡긴다.
- DB에 물을 수 있는 연결(PostgreSQL, SQL Server, MariaDB, Oracle)은 호출 뒤 묻는 답이 정하므로 보였다.

### 바꾼 것 (모델 번들 두 개: `com.seizia.chromite.model`, `com.seizia.chromite.model.ai.tools`)

- `QMUtils.handleUnloggedWork` → `QMTransactionTracker.handleUnloggedWork`: 기록을 끈 세션이 수동 커밋 문맥에서 실행한 문장 수, 그중 변경 문장 수,
  처음·마지막 시각을 문맥마다 따로 둔다(`Snapshot.unlogged`). 이벤트, 쿼리 관리자 행, 트랜잭션 로그 줄을 만들지 않고, 묻거나 "다시 물을 것"으로
  표시하지도 않는다(#494의 기록을 끈 커밋·롤백과 같은 규칙).
- `getTransactionState`는 수동 커밋이고 DB의 답이 없거나 `UNVERIFIED`일 때만 그것을 사용자 문장과 함께 센다. `NONE`·`HOLDING`·`EMPTY` 답은 그대로
  혼자 정한다. 그래서 변경은 "열린 트랜잭션 (변경)", 읽기만은 사용자 SELECT처럼 "확인할 수 없는 트랜잭션"이다.
- 지우는 때: 기록되는 커밋·롤백, 기록을 끈 세션의 커밋·전체 롤백, 커밋 방식 변경, DB의 현재 "없음" 답, 문맥을 다시 열거나 닫을 때.
- `AgentSql`: 공유 세션의 수동 커밋 호출이 끝나면(실패·취소·끊김 포함) `recordSharedWork`가 알리고, 그 뒤 원래대로 `refreshTransactionState`로
  `sharedOpen`을 정한다. 시작 대기에서 취소되면 아무것도 실행하지 않았으므로 알리지 않는다. 호출의 문장이 트랜잭션을 끝내 문맥이 끝을 기록했으면
  (SQLite, 앱 변경 315 "문장이 트랜잭션을 끝낸 뒤 드라이버의 BEGIN") 마지막 끝 뒤의 문장만 알린다. 세는 법은 ai-agent.md에 있다.
- 받아들인 차이: 상태 줄의 문장 수에는 에이전트 문장이 들어가고, 트랜잭션 로그에는 기록된 문장만 나온다.

버린 방법:
- 에이전트 문장을 기록을 켠 세션으로 실행하기: 쿼리 관리자 행과 트랜잭션 로그 줄이 생긴다(설계가 일부러 빼 둔 것).
- 기록에 가짜 `QMMStatementExecuteInfo`를 넣기: 같은 이유로 트랜잭션 로그 줄이 생기고, 커밋·롤백 기록을 바꾼다.
- 추적기에 "쥠"이라는 DB 답을 지어 넣기: 다음 묻기(SQLite는 null)가 지우고, 묻는 DB에서는 DB의 답과 섞인다.
- `AgentSql.isInUse`에 `sharedOpen`을 더하기: 유휴 연결 닫기만 고치고 상태 줄·종료·끊기·#92는 그대로 틀린다.

### 확인 (고치기 전 시작 커밋 f58eb1c7a8과 고친 빌드, 시험 VM과 스크래치 SQLite 파일, 스크래치 작업 공간, 도구는 `AIToolExecutor.execute` CHAT)

"단일 연결 사용"은 연결의 설정(`setForceUseSingleConnection(true)`)으로 켰다. SQLite 드라이버(`sqlite_jdbc`)는 기본이 단일 연결이 아니다. 사실은 단일
연결이 아닌 자동 커밋 연결 하나로 같은 파일을 읽어 확인했다.

| 단계 (SQLite, 수동 커밋) | 전 | 후 |
|---|---|---|
| 1. 에이전트 `runSql` UPDATE | `transactionOpen: false`, 상태 줄 없음, 상태 `NONE` | `transactionOpen: true`와 공유 세션 글, "Open transaction (changes)", `OPEN [CHANGES]` |
| 2. `getTransactionStatus` | `otherOpenTransactions: []` | `["Main"]` |
| 4. `commitTransaction`·`rollbackTransaction` | 성공처럼 상태를 답함(커밋하지 않음) | #92 오류 "Nothing was committed/rolled back…", 트랜잭션 그대로 |
| 3. 종료·끊기 질문 | 묻지 않음, 끊으면 변경이 사라짐 | Commit/Roll Back/Cancel로 물음 |
| 3. 쿼리 창 닫기 | 묻지 않음 | 묻지 않음(공유 기본 문맥의 창은 닫아도 세션이 남으므로 설계대로) |
| 5. 사용자 UPDATE 뒤 에이전트 UPDATE, Commit | 열림, 둘 다 커밋 | 같음(문장 수 2, 변경 2) |
| 5. Commit 뒤 에이전트 UPDATE, 사용자 SELECT | 상태 없음 → SELECT 뒤 "unverified (1 statement)" | "Open transaction (changes)", Roll Back이 그 변경을 되돌림 |
| 사용자 SELECT만 | "unverified (1 statement)" | 같음 |
| 에이전트 SELECT만(`runReadOnlySql`, `runSql`) | 상태 없음 | "unverified (1 statement)", "(2 statements)" |
| 에이전트의 실패한 INSERT | 상태 없음, "No transaction is open…" | "Open transaction (changes)" |
| 에이전트 DDL(CREATE TABLE) | 상태 없음, 끊기가 묻지 않고 표가 사라짐 | "Open transaction (changes)", 끊기가 물음 |
| 문장 중 취소(SQLITE_INTERRUPT) | 상태 없음 | "Open transaction (changes)" |
| 끊긴 연결의 호출 | 상태 없음, 끊기가 묻지 않음 | 끊기가 "These sessions lost their connection…"으로 물음 |
| 대조: SQLite 자동 커밋 | 열린 것 없음, 묻지 않음 | 같음 |

DB에 묻는 네 DB(PostgreSQL 5432, SQL Server 1433, MariaDB 3306, Oracle 1521, "단일 연결 사용", 수동 커밋)의 UPDATE, `getTransactionStatus`,
`commitTransaction`, 종료·끊기 질문, Roll Back, SELECT, 실패한 INSERT는 전후가 같았다(상태, 쥔 것, 문장 수, 질문 글).

### 남은 것

- 에이전트가 직접 보낸 `COMMIT`·`ROLLBACK`은 DB에 물을 수 없는 연결에서도 기록을 끝낸다(SQLite는 앱 변경 315, 다른 DB는 앱 변경 352의
  "보낸 텍스트 안의 끝"). 다른 DB에서는 글이 그 문장 하나이고 성공했을 때만이다. `COMMIT WORK`, 커밋하는 프로시저, 여러 문장 글처럼 끝났는지
  글로 알 수 없으면 열린 것으로 남아 한 번 더 묻는다(숨기지는 않음).
- 자동 커밋 세션에서 에이전트가 직접 연 `BEGIN`은 DB에 물을 수 없으면 보이지 않는다.
- 쓰기 호출이 공유 세션의 시작 대기가 아니라 호출 안의 대기에서 취소되면 실행한 것이 없어도 변경 하나로 센다(묻는 쪽).
- `AgentSql`의 격리 문맥(단일 연결이 아닌 연결)은 DB에 물을 수 없으면 수동 커밋에서 늘 `pending`이다(묻는 쪽, 바꾸지 않음). MCP 도구 호출은 같은
  `AgentSql.run`을 지나므로 같이 고쳐진다. "새 연결 없이" 데이터 적재가 사용자 세션에 남기는 행도 같은 원인(기록을 끈 문장)일 수 있으나 보지 않았다.
- SQLite 드라이버는 수동 커밋 세션에서 문장이 트랜잭션을 끝내면 드라이버의 `BEGIN`이 없어 문장마다 커밋했다. 앱 변경 315부터 쿼리 창, 스크립트 작업,
  에이전트가 보낸 문장 모두 그 문장의 실행 끝에서 트랜잭션을 다시 시작하고 끝을 기록한다("문장이 트랜잭션을 끝낸 뒤 드라이버의 BEGIN").

## 설계 결정과 이유

- **한 커밋 경로**: Query 메뉴·도구 막대·단축키·목록이 모두 #97의 `SwingIdleTransactionService.endTransaction`을 쓴다. 오래된 화면이 새 트랜잭션을 끝내지 않는 보호(시작 시각 비교, 실행 중이면 하지 않음)를 그대로 얻는다.
- **같은 기준**: 상태 줄, 로그, 목록, 유휴 감시가 모두 `QMUtils`의 같은 문장 기준(`isUserStatement`)을 쓴다. 로그의 행 수와 상태 줄의 문장 수가 다르지 않게 하려고 기준을 한 함수로 뺐다.
- **확인 없음**: 명령을 고르는 것이 사용자의 선택이다(트랜잭션 안전 규칙은 "조용히" 끝내는 것을 막는다).

## upstream 대비 변경점

- SWT `DataSourceCommitHandler`/`DataSourceRollbackHandler`/`DataSourceTransactionLogHandler`/`DataSourcePendingTransactionsHandler`,
  `TransactionLogDialog`/`PendingTransactionsDialog`는 SWT 제거 때 지워졌다. Swing 클래스는 새로 썼고 SWT 코드를 옮기지 않았다.
- SWT 커밋 명령은 끝낸 뒤 설정(`transaction.show.notifications`)에 따라 알림을 띄웠다. Swing도 같은 키로 알린다(위 "커밋·롤백 뒤 알림", 문구는 짧게).
- 모델: `QMUtils.getTransactionStatements` 추가, 문장 기준을 `isUserStatement`로 뺌(`getTransactionState`의 결과는 같음).

## 확인 (2026-11-07)

제품 빌드(`-Pproduct-chromite-swing`)를 복사해 자기 작업 공간으로 실행하고, 프로세스 안에서 Swing API로 누르는 스크립트(OS 입력 없음)로 확인했다.
연결은 수동 커밋(`bootstrap.autocommit = false`), 이 작업 전용 DB `chr_p3_txn_export`의 `txn_test`(행 1~10).

| 확인 | PostgreSQL 17 (55432) | SQL Server 2022 (51433) |
|---|---|---|
| 문장 실행 전 Query 메뉴의 커밋·롤백 꺼짐 | 예(`커밋(disabled), 롤백(disabled)`) | - |
| UPDATE 뒤 켜짐, 상태 줄 "열린 트랜잭션 … (문장 1개)" | 예 | 예 |
| Query 메뉴 커밋(행 1) / 롤백(행 2) | 1 바뀜 / 2 그대로 | 1 바뀜 / 2 그대로 |
| 도구 막대 커밋(행 3) / 롤백(행 4) | 3 바뀜 / 4 그대로 | 3 바뀜 / 4 그대로 |
| Ctrl+Alt+Shift+K(행 5) / Ctrl+Alt+Shift+R(행 6) | 5 바뀜 / 6 그대로 | 5 바뀜 / 6 그대로 |
| 트랜잭션 로그(상태 줄 메뉴·Query 메뉴·목록 단추) | UPDATE·SELECT·UPDATE 3행, 행 수(1행 변경, 2행 읽음), 시간, 성공 | 1행(SQL Server는 세 문장이 한 배치로 실행됨, `SQLScriptBatches`) |
| 열린 트랜잭션 목록 | `PostgreSQL 테스트 / chr_p3_txn_export.public / SQLQuery1.sql / 3개(데이터 변경 2개) / 11초` | `SQL Server 테스트 / chr_p3_txn_export.dbo / SQLQuery2.sql / 1개(데이터 변경 1개)` |
| 목록에서 롤백(행 7, 9) / 커밋(행 8) | 7·9 그대로 / 8 바뀜, 목록 비고 "열린 트랜잭션이 없습니다." | 같음 |

행 값은 다른 세션(`docker exec … psql` / `sqlcmd`)에서 읽었다. 확인용 DB는 확인 뒤 지웠다.

## 남은 일

- 트랜잭션 로그의 "모든 문장(메타데이터 포함) 보이기". "지난 트랜잭션 보이기"는 2026-11-08에 더했다.
- 실행 중 자동/수동 커밋 전환(B-S18)은 2026-11-08에 더했다(위 "커밋 방식 전환"). 실행 중 세션의 격리 수준 바꾸기(B-S19)는 2026-12-15에 더했다(위 "격리 수준 바꾸기"). 스마트 커밋(B-S16)은 2026-11-08에 더했다([connection-lifecycle.md](connection-lifecycle.md) "스마트 커밋"). 쿼리 창마다 별도 연결(B-S22)은 2026-11-07에 더했다(위 절).
- 서버가 스스로 트랜잭션 전체를 롤백하는 경우(SQL Server 교착 상태 희생자 1205·`XACT_ABORT ON`, MariaDB 교착 상태 1213)는 Chromite의 복구가 아니라서
  알리지 않는다. 상태 줄은 2026-11-08부터 실행이 끝날 때 서버에 묻으므로 닫힘으로 바뀐다(SQL Server `XACT_ABORT` 확인,
  [idle-transactions.md](idle-transactions.md) "확인: DB별 경우표"). 롤백되었다는 알림은 아직 없다.
- PostgreSQL의 중단된 트랜잭션에 Query > Commit을 누르면 서버가 롤백하고 오류가 없었다(번들 pgjdbc 42.7.14에는 이것을 오류로 바꾸는 설정이 없음).
  2026-12-08(앱 변경 287)부터 앱이 보내는 커밋은 보내지 않고 실패하며, 입력한 COMMIT·END는 롤백으로 기록된다(위 "기록과 서버가 다를 때"의 "287").
  PostgreSQL 번들을 다시 쓰는 다른 서버 형식(Greenplum, Redshift, CockroachDB 등)은 드라이버 상태를 읽지 않아 전과 같다.
- 사용자가 고른 다시 연결 뒤 Chromite Agent의 열린 트랜잭션 기록(`AgentSql`)은 지우지 않는다(모델에서 위 번들을 알 수 없다). 에이전트가 끝내거나 끊을 때 정리된다.
- 주 문맥(창들이 세션을 함께 쓰는 설정)이나 메타데이터 문맥이 끊기면 여전히 데이터 소스 전체를 다시 연결하고, 다른 창에 열린 트랜잭션이 있으면 #120의 멈춤이 막는다.
  끊긴 격리 세션은 2026-11-08부터 그 세션만 다시 연다("끊긴 세션의 쿼리 창").
- "연결 끊김" 알림(#120)의 목록은 끊긴 세션의 트랜잭션도 "다시 연결하면 끝나는 트랜잭션"으로 센다. 끊긴 세션은 이미 끝났으므로 그 목록에서 빼는 것이 더 정확하다.
- 데이터 전송 원본 읽기(앱 변경 291)는 저장점을 만들 수 없는 드라이버에서 아무것도 롤백하지 않고 묻지도 않는다. 읽기 실패가 트랜잭션을 중단시키는
  드라이버면 사용자의 트랜잭션이 중단된 채 남는다(확인하지 않음). 결과 표 저장은 같은 드라이버에서 실패 뒤 롤백 / 유지를 묻는다(앱 변경 293).
  `SQLQueryColumnValues`(열 값 읽기)도 2026-12-07(앱 변경 294 B)부터 같은 판단이다: 잃을 것이 없으면 저장점 없이 읽고 끝에서 전체를, 있으면 저장점을
  만들어 보고 실패하면 그 저장점까지만 롤백한다([swing-grid-column-filters.md](swing-grid-column-filters.md) "같은 실행 문맥인 이유").
- Chromite Agent 세션(`AgentSql`)은 쿼리 관리자 밖이라 끝내기 전 질문에서 끊긴 세션인지 확인하지 않는다. 그 세션이 끊겼으면 커밋·롤백이 실패해 예전처럼 멈춘다.
- 실행 계획(앱 변경 312): Exasol·HANA 계획기의 실행 전 거절은 실제 서버에서 확인하지 않았다(조건은 SQLite로 앱 안에서 확인, 위 "Exasol·HANA: 실행 전
  거절"). 확인할 것: 수동 커밋 창에서 변경 뒤 Ctrl+L과 `explainQuery`가 거절되고 변경이 남는지, Commit·Roll Back 뒤와 새 창에서는 계획이 나오고 트랜잭션이
  남지 않는지, 입력한 ROLLBACK 뒤 기록이 끝나는지(`transactionEndedByStatement`: 드라이버의 `rollback()`, 거절하면 수동 커밋 되살리기, 앱 변경 313), 자동 커밋 창의 계획이 전처럼 나오는지. 남은 위험(앱의 기록이 "없음"인데
  사용자의 일이 있을 수 있음): "새 연결 없이" 데이터 전송 적재가 도는 동안이나 끝의 롤백이 실패한 뒤. 상태 줄과 닫기 질문도 보지 못한다("단일 연결 사용"
  연결의 Chromite Agent 문장은 기록에 닿는다, 위 "에이전트의 공유 세션 작업과 기록").
- 같은 찾기에서 나온 것(보고만): `PostgreDatabase.supportsSysTypCategoryColumn`은 8.4~9.x 서버에서 확인
  질의가 실패하면 메타데이터 세션을 롤백한다(단일 연결, 별도 메타데이터 연결 없음이면 주 세션일 수 있음). 같은 찾기의 `DatabaseTransferUtils.executeDDL`
  (대상 테이블을 만든 뒤 주 세션일 수 있는 메타데이터 세션을 커밋)은 앱 변경 301에서 고쳤다(위 "데이터 전송 대상 DDL의 트랜잭션").

## 변경 이력
- 2026-12-28 작업 1051(`chromite/task-1051-transaction-dialogs`): 열린 트랜잭션 목록과 트랜잭션 로그가 상태가 바뀐 직후에 따라옴. 1초마다 Commit 단추가 꺼졌다 켜져 키보드 초점을 잃고 로그의 미리 보기가 처음으로
  돌아가던 것, 고른 트랜잭션이 끝나면 다른 트랜잭션이 골라지던 것을 고침. 회귀 테스트는 실행하지 않았다. 영향받을 수 있는 기능: 두 대화상자

- 2026-11-07 최초 작성: Query > Commit / Roll Back(SWT 단축키, SQL Editor 도구 막대 단추), 트랜잭션 로그, 열린 트랜잭션 목록.
  PostgreSQL·SQL Server에서 실행 확인(위 "확인")
- 2026-11-07 쿼리 창마다 별도 연결(SWT 대조 B-S22): 창마다 격리된 세션, 창 닫기·연결 바꾸기·DB 인스턴스 바꾸기 전 트랜잭션 질문,
  상태 줄·명령·로그·목록·유휴 알림·결과 저장·자동완성·Chromite Agent가 창의 세션을 따름, Options와 연결 대화상자의 설정, 세션 수 표시.
  PostgreSQL·SQL Server에서 실행 확인("쿼리 창마다 별도 연결 > 확인")
- 2026-11-07 오류 복구와 열린 트랜잭션: 실행 복구와 연결 유지 핑이 열린 트랜잭션을 묻지 않고 롤백(PostgreSQL 중단된 트랜잭션)하거나
  다시 연결로 끝내던 것을 막음. 멈추고 롤백·다시 연결을 알림으로 물음(`TransactionRecoveryGuard`). PostgreSQL·SQL Server·MariaDB에서 확인
- 2026-11-08 origin/devel(#120 오류 복구, #121, #122) 병합: 오류 복구가 창마다의 세션을 보는지 확인하고 "쿼리 창마다 별도 연결 > 트랜잭션 안전"과 남은 일에 적음
- 2026-11-08 끊긴 세션의 쿼리 창: 끝내기 전 질문이 끊긴 세션에 버리기 / 취소를 물음(커밋·롤백이 실패해 창을 닫거나 끊을 수 없던 것), 실행 복구와 연결 유지 핑이
  끊긴 격리 세션만 다시 열고 잃은 문장 수를 알림(다른 창의 세션과 트랜잭션은 그대로). PostgreSQL·SQL Server에서 확인("끊긴 세션의 쿼리 창 > 확인")
- 2026-11-08 트랜잭션 로그의 지난 트랜잭션, 스마트 커밋, 절전 경로의 트랜잭션 안전은 [connection-lifecycle.md](connection-lifecycle.md)에 적고 이 문서의 해당 줄을 고침
- 2026-11-08 커밋 방식 전환(SWT 대조 B-S18, 사용자 결정: Query 메뉴와 SQL Editor 도구 막대): Query &gt; Auto-Commit과 도구 막대 단추가 활성 창 세션만 바꿈,
  수동 → 자동은 열린 트랜잭션이 있으면 커밋하고 바꾸기 / 롤백하고 바꾸기 / 취소(취소 기본), 세션을 함께 쓰면 그 창들을 알리고 확인, 실행 중 꺼짐,
  연결의 기본값은 그대로(`chromite/commit-mode-toggle`). PostgreSQL·SQL Server·Oracle, 한국어·영어에서 확인("커밋 방식 전환 > 확인")
- 2026-11-08 문장 오류 때 롤백과 세션 단위 취소의 두 키를 모델이 읽지 않음(`chromite/safety-defaults`, [swing-options.md](swing-options.md))
- 2026-11-09 열린 트랜잭션의 기준을 DB의 답으로 바꾼 것을 반영(창의 세션 끝내기 질문, 오류 복구 판단, 커밋 방식 전환 질문, 목록, 로그, 서버가 스스로 롤백한 뒤의 상태 줄)
  ([idle-transactions.md](idle-transactions.md) "트랜잭션 상태", `chromite/txn-real-state`)
- 2026-11-12 "트랜잭션 안전" 표에 쿼리 창의 연결 변경 줄(앱 변경 #73, `chromite/change-connection`, [swing-frontend.md](swing-frontend.md) "쿼리 창의 연결 변경")
- 2026-11-12 연결 변경 단추의 자리를 SQL Editor 도구 막대의 첫 단추로 고침(앱 변경 #74, `chromite/change-connection`)
- 2026-11-12 "늦은 작업의 세션": 쿼리 창의 세션은 창의 지금 서버에서만 열림(`QueryWindowContext.setServer`, `chromite/change-connection`)
- 2026-11-12 "연결이 끊긴 쿼리"(앱 변경 #86, `chromite/transfer-lost-connection`): 연결이 끊긴 뒤 자동 재실행을 읽기만 하는 SELECT 하나로(허용 목록),
  다시 실행하지 않을 때의 문구와 세션 다시 열기, 쓰는 저장은 다시 연결만, `tryExecuteRecover` 호출 전수 확인. 위 "끊긴 세션의 쿼리 창" 확인 표의 "C에서
  `SELECT 4`"(열린 트랜잭션이 있는 세션의 읽기)는 이제 다시 실행하지 않고 알림과 오류로 끝난다
- 2026-11-12 "연결이 끊긴 쿼리" 고침(앱 변경 #86 검토): 허용 목록은 연결 끊김에만, 중단된 트랜잭션(25P02) 복구는 devel 그대로, 다시 열기는 자동 복구 설정을 따름,
  열린 트랜잭션의 "롤백했다"는 확실할 때만, 세션 끊김 알림 문구. 취소한 실행은 복구가 다시 부르지 않게 함(`DBExecUtils.preventRecovery`, 코드 검토로 고침, 실행해 확인하지 않음)
- 2026-11-13 "세션의 수명"에 연결 새로 고침 줄: 새로 고침은 세션을 닫지 않음(앱 변경 #109, `chromite/pg-refresh-sessions`)
- 2026-11-17 문장 접두어(앱 변경 #139 작업 6a, [swing-sql-exec-safety.md](swing-sql-exec-safety.md) "문장 접두어"): 트랜잭션을 바꾸는 문장인지
  (`isTransactionModifyingQuery`, 쿼리 관리자의 트랜잭션 표시와 스마트 커밋이 씀)를 접두어를 뺀 본문의 첫 키워드로 정함. 전에는 `NODE[all] DELETE …`가
  트랜잭션을 바꾸지 않는 문장으로 세어졌다. 접두어가 있는 COMMIT·ROLLBACK은 문장 종류를 UNKNOWN으로 두어, 쿼리 창이 그 뒤에 세션 전체를 커밋·롤백하지 않는다
- 2026-11-25 커밋 방식 도구 설명에서 "활성"을 뺌(앱 변경 #186, `chromite/separate-window-leftovers`): 도구 막대마다 자기 창의 쿼리 창을 보이므로(#175)
  활성이 아닌 창의 막대에서 틀린 말이었다. "커밋 방식 전환 > 자리와 모양". 회귀 테스트는 실행하지 않았다(영향받을 수 있는 기능: Query 메뉴와 도구 막대의
  커밋 방식 도구 설명)
- 2026-11-29 "세션의 수명"의 Modify·New 줄을 고침: 그 창도 개체에서 연 창처럼 자기 세션만 개체의 DB/스키마로 옮기고 주 문맥을 바꾸지 않는다
  (`chromite/commands-keep-main-session`, [swing-sql-editor-session-ui.md](swing-sql-editor-session-ui.md) "주 세션을 옮기던 명령: 개체의 DB/스키마에서 여는 창")
- 2026-11-29 "세션의 수명"에 공유 창의 자기 세션 줄(`chromite/shared-window-own-session`, 앱 변경 #196,
  [swing-sql-editor-session-ui.md](swing-sql-editor-session-ui.md) "주 세션을 함께 쓰는 창의 자기 세션")
- 2026-12-02 "트랜잭션 안전": 함께 쓰는 설정의 예외, 기본 DB가 아닌 DB의 주 세션에서 도는 마지막 창을 닫거나 연결을 바꿀 때의 질문(`chromite/close-shared-db-tx`, 앱 변경 #212,
  [swing-sql-editor-session-ui.md](swing-sql-editor-session-ui.md) "다른 DB에 묶인 마지막 창이 떠날 때")
- 2026-12-05 "실패한 개체 저장의 트랜잭션"(`chromite/pg-manual-commit-guidance`, 앱 변경 #230): 실패한 저장 뒤의 롤백을 쿼리 관리자에 기록(전에는 기록하지 않아
  PostgreSQL·SQL Server에서 서버에 없는 트랜잭션이 표시됨). 롤백은 서버가 트랜잭션을 중단했어도 명령이 직접 한다(사용자 결정 B; 같은 날의 첫 안 "중단되었으면
  롤백하지 않고 알림"은 버림). 질문 목록의 "오류로 중단된 트랜잭션" 줄(쿼리 창의 실패한 문장). 회귀 테스트는 실행하지 않았다.
- 2026-12-06 "COMMIT/ROLLBACK 문장"(앱 변경 270, `chromite/query-manager-records`): 수동 커밋의 COMMIT/ROLLBACK 문장 뒤 트랜잭션 관리자의 끝내기를 성공한 뒤
  한 번만(`SQLQueryExecuteJob`). 쿼리 관리자에 끝이 두 행이던 것과, 거절·실패·중지한 COMMIT/ROLLBACK 문장 뒤의 묻지 않은 커밋·롤백을 없앰. 회귀 테스트는 실행하지
  않았다(영향받을 수 있는 기능: 쿼리 창의 수동 커밋 COMMIT/ROLLBACK 문장, 스크립트 실행, 트랜잭션 로그, 열린 트랜잭션 표시)
- 2026-12-06 "실행 중인 작업의 트랜잭션 상태"(`chromite/script-task-aborted-transaction`, 앱 변경 282): 작업 중에는 DB의 낡은 "없음" 답 뒤의 변경·실패·잠금·
  명시적 BEGIN을 문장 분류로 셈(`QMUtils.getTransactionState`). 스크립트 작업의 오류 무시 실행에서 중단된 트랜잭션을 묻지 않고 롤백하고 다시 보내던 것,
  스크립트 작업·쿼리 창 실행 중 끊긴 세션을 묻지 않고 다시 연결하고 다시 실행하던 것을 막음. 회귀 테스트는 실행하지 않았다(영향받을 수 있는 기능: 실행 복구,
  연결 유지 핑, 상태 줄·열린 트랜잭션 목록·끝내기 질문의 실행 중 상태)
- 2026-12-06 "끝 질문의 커밋 로그"(`chromite/script-task-aborted-commit-log`, 앱 변경 282 둘째, 사용자 결정 안 (a)): 스크립트 작업의 끝 질문에서 커밋을 고르면
  커밋 직전에 DB에 물어 서버가 중단한 트랜잭션은 "Not committed: the server rolled back …", 변경을 쥔 트랜잭션이 없으면 "Nothing to commit …"으로 씀
  (PostgreSQL·SQL Server에서 확인, Oracle·MariaDB·MySQL은 드라이버만 확인). "남긴 것"의 첫 줄을 고침. 회귀 테스트는 실행하지 않았다(영향받을 수 있는 기능:
  SQL 스크립트 작업의 실행 전·후 질문에서 고른 커밋과 그 로그)
- 2026-12-06 "실패한 결과 표 저장의 트랜잭션"(`chromite/result-set-save-own-rollback`, 앱 변경 290): 실패한 결과 표 저장이 저장점까지만 롤백. "실패한 개체 저장의
  트랜잭션"의 결과 표 저장 문장(롤백하지 않는다고 적었던 것)을 고침. 저장 전 잃을 것이 없던 트랜잭션은 실패할 때 통째로 롤백(검토 반영). 회귀 테스트는 실행하지 않았다(영향받을 수 있는 기능: 결과 표 저장, 저장하고 커밋, 트랜잭션 상태 표시)
- 2026-12-07 "실패한 결과 표 저장의 트랜잭션"(`chromite/save-no-savepoint-ask`, 앱 변경 293, 사용자 결정 "B: 실패 뒤 묻기"): 저장점을 만들 수 없는 드라이버는
  롤백하지 않고 실패 뒤 롤백 / 유지를 물음. "남긴 것"의 결정 대기 줄을 지움. 회귀 테스트는 실행하지 않았다(영향받을 수 있는 기능: 결과 표 저장, 저장하고 커밋,
  쿼리 > 롤백, 트랜잭션 상태 표시)
- 2026-12-07 "데이터 전송 원본의 트랜잭션"(`chromite/data-transfer-source-rollback`, 앱 변경 291): 내보내기·DB 복사·데이터 전송 작업의 원본 읽기가 사용자의
  세션에서 저장점까지만 롤백, 저장점 롤백 뒤 트랜잭션 추적이 곁에서 묻지 않음. 구조 표 줄, 남은 일 두 줄. 회귀 테스트는 실행하지 않았다(영향받을 수 있는 기능:
  데이터 내보내기·DB 복사·데이터 전송 작업의 원본 읽기, 결과 표 저장의 판단, 적재의 삽입 저장점 롤백 뒤 상태 줄)
- 2026-12-07 "실패한 결과 표 저장의 트랜잭션"(`chromite/canceled-save-own-statements`, 앱 변경 295): 취소한 저장을 실패한 저장의 규칙으로 되돌림. "남은 일"의
  취소 줄을 지움. 회귀 테스트는 실행하지 않았다(영향받을 수 있는 기능: 결과 표 저장·저장하고 커밋·변경 미리 보기의 취소, 창 닫기·끝내기 저장의 취소,
  트랜잭션 상태 표시)
- 2026-12-07 열 필터 값 목록의 저장점(`chromite/column-values-savepoint`, 앱 변경 294 B): `SQLQueryColumnValues`가 저장점을 드라이버에 직접 만들어 봄.
  읽기 전 잃을 것이 없으면 저장점 없이 읽고 실패하면 전체를 롤백(검토 반영, 290·291과 같은 판단).
  "데이터 전송 원본의 트랜잭션"의 괄호와 남은 일 줄을 고침. 회귀 테스트는 실행하지 않았다(영향받을 수 있는 기능: 수동 커밋 연결의 열 필터 값 목록)
- 2026-12-07 "실행 계획의 트랜잭션"(`chromite/explain-keeps-user-transaction`, 앱 변경 298): PostgreSQL 실행 계획이 사용자의 수동 커밋 트랜잭션을
  롤백하지 않음(EXPLAIN 앞 저장점까지만, 계획기의 트랜잭션일 때만 통째로). 구조 표 줄, 남은 일 두 줄(Exasol·HANA, 같은 찾기에서 나온 곳). 회귀 테스트는
  실행하지 않았다(영향받을 수 있는 기능: PostgreSQL 계열 연결의 실행 계획(Ctrl+L)과 Chromite Agent explainPlan의 계획기 경로, 계획 뒤 상태 줄의 트랜잭션 표시)
- 2026-12-07 "SQL Server 백업·복원의 트랜잭션"(`chromite/backup-restore-open-transaction`, 앱 변경 299): 단일 연결의 백업·복원이 주 세션의 열린 트랜잭션을
  묻지 않고 커밋하던 것. 대화상자는 실행 전에 커밋 / 롤백 / 취소를 묻고, 모델은 잃을 것이 있으면 거절. 구조 표 줄. 회귀 테스트는 실행하지 않았다(영향받을 수 있는 기능:
  SQL Server 백업·복원 대화상자, AI 도구의 백업·복원)
- 2026-12-07 "늦은 취소"(`chromite/late-cancel-next-statement`, 앱 변경 297): 취소 관문(`JDBCExecutionContext`), 문장 취소는 문장이 드라이버 호출 안에 있을 때만,
  세션 취소는 추적 호출이 없을 때만, 트랜잭션 제어 호출을 추적. 네 DB 전후 측정, 규칙과 한계. 회귀 테스트는 실행하지 않았다(영향받을 수 있는 기능: 쿼리 창 중지,
  결과 표 저장 취소, 데이터 전송 취소, 탐색기·메타데이터 읽기 취소, 진행 창 취소, MCP·Agent 작업 취소, 커밋·롤백·저장점 호출)
- 2026-12-07 "데이터 전송 대상 DDL의 트랜잭션"(`chromite/transfer-ddl-keeps-user-transaction`, 앱 변경 301): 단일 연결에서 새 대상 테이블의 DDL이
  기본 세션을 커밋하던 것. 별도 연결이 켜져 있으면 DDL을 새 연결에서, 꺼져 있으면 기존 질문을 DDL 전에. 구조 표 줄. 회귀 테스트는 실행하지 않았다
  (영향받을 수 있는 기능: 테이블 복사·가져오기·데이터 전송 작업의 새 테이블 만들기와 넣기 전 질문)
- 2026-12-07 "실패한 커밋 뒤의 트랜잭션"(`chromite/commit-failed-says-what-is-true`, 앱 변경 300): 실패한 커밋 뒤 DB에 물어 롤백되었으면 그렇게 알림(결과 표의
  저장하고 커밋, 쿼리 > 커밋, 끝내기 질문의 커밋). 회귀 테스트는 실행하지 않았다(영향받을 수 있는 기능: 저장하고 커밋, 쿼리 > 커밋, 창 닫기·끊기·끝내기 질문의 커밋,
  트랜잭션 상태 표시)
- 2026-12-07 "늦은 취소"의 "Chromite Agent 문장"(`chromite/agent-sql-cancel-gate`, 앱 변경 303): 에이전트 문장의 취소(채팅 중지, MCP 취소, `cancelQuery`)가
  관문을 지나고, 문장의 끝은 보내는 중인 취소를 기다림. "한계"의 `AgentSql.StatementBlock` 줄을 지우고 "규칙"에 한 줄. 네 DB 전후 측정. 회귀 테스트는
  실행하지 않았다(영향받을 수 있는 기능: Chromite Agent 채팅 중지, MCP 도구 취소, `cancelQuery`, 에이전트 SQL 도구 전부의 실행과 그 뒤 롤백·커밋·확인 질의,
  "단일 연결" 연결에서 에이전트와 쿼리 창이 같은 세션을 쓸 때의 취소)
- 2026-12-07 "늦은 취소"의 "공유 세션의 에이전트 문장"(`chromite/agent-cancel-shared-session`, 앱 변경 308): 에이전트 문장의 구간을 문맥의 실행 중인 문장
  목록에 알리고, 다른 세션의 문장 뒤에서 기다리는 에이전트 문장에는 취소를 보내지 않음. "규칙"에 한 줄. 네 DB 전후 측정, 격리 문맥 대조, 303의 MariaDB 늦은
  취소 재측정. 회귀 테스트는 실행하지 않았다(영향받을 수 있는 기능: Chromite Agent 채팅 중지, MCP 도구 취소, `cancelQuery`, 쿼리 창 중지와 진행 창 취소의
  #161 판단(같은 목록), "단일 연결" 연결에서 에이전트와 쿼리 창이 함께 실행할 때)
- 2026-12-08 "기다리는 문장의 취소"(`chromite/cancel-waiting-statement`, 앱 변경 309): 다른 세션의 문장 뒤의 문장이 앱에서 기다리고 그동안의 취소가 그 문장을
  실행하지 않고 끝냄. "규칙"에 한 줄, "공유 세션의 에이전트 문장"의 기다리던 문장 줄과 한계 줄을 고침. 네 DB 전후 측정(세 에이전트 경로, 쿼리 창 중지, 수동 커밋),
  308 경우, 실행 중 문장의 취소, 격리 문맥 대조, 303 재측정. 회귀 테스트는 실행하지 않았다(영향받을 수 있는 기능: 단일 연결 연결의 쿼리 창 실행·중지, 같은 문맥을
  쓰는 메타데이터 읽기·탐색기·진행 창 작업의 취소, Chromite Agent 채팅 중지·MCP 취소·`cancelQuery`, 에이전트 SQL 도구 전부의 실행)
- 2026-12-08 "기다리는 문장의 취소" 검토 뒤 문서·주석만(앱 변경 309): "적용 범위"를 새로 씀(기다림은 "단일 연결 사용"만이 아니라 두 세션이 다른
  스레드에서 문장을 실행하는 모든 문맥: 메타데이터 문맥, 함께 쓰는 주 문맥. 실행 순서는 드라이버 잠금과 같음). "규칙" 줄을 같이 고치고, "한계"에 문장을
  나누지 않는 드라이버에서의 동작 변경(측정하지 않음)을 넣음. 등록 뒤 끝내지 못하는 경로가 없음을 코드로 확인(코드 변경 없음)
- 2026-12-08 "기록과 서버가 다를 때"(`chromite/transaction-record-follows-server`, 앱 변경 287·289·302·305·306): 저장점까지의 롤백이 쿼리 관리자 기록에서
  트랜잭션을 끝내지 않음(302), `isTransactionActive`가 DB의 "없음" 답을 따름(289), 기록을 끈 세션의 커밋·롤백을 이벤트 없이 기록·추적기에 반영(306).
  287·305는 재현·측정만(사용자 결정 대기). "남은 일"의 pgjdbc 설정 이름을 고침(번들 판에 없음). 네 DB 전후 표와 대조. 회귀 테스트는 실행하지 않았다(영향받을 수
  있는 기능: 자동 커밋 전환·새 연결 없는 데이터 적재·SQL 스크립트 작업·작업 예약·오류 복구·스마트 커밋·유휴 연결 닫기의 질문, 상태 줄과 닫기·끊기·종료 질문,
  트랜잭션 로그와 지난 트랜잭션, 표 저장의 저장점 롤백, PostgreSQL 익명 레코드 읽기, 데이터 적재 뒤 유휴 알림)
- 2026-12-08 "기록과 서버가 다를 때" 검토 뒤 문서·주석만: 306의 "없음"이 묻지 않고 정한 답이며 실제로 다시 묻는 것을 적음, "남은 것"에 적재 중의
  "없음"과 적재 끝 롤백이 실패한 경우(고르지 않은 방법 포함)를 넣음, "확인"에서 로컬 증거 경로를 뺌(코드 변경 없음)
- 2026-12-08 "기록과 서버가 다를 때" 검토 뒤: 기록을 끈 세션의 커밋·롤백이 실패하면 실패한 호출의 스레드가 DB에 한 번 묻는다
  (`QMUtils.handleUnloggedTransactionFailure`). "남은 것"의 롤백 실패 경우를 "실패한 호출"로 옮기고, 적재 중의 "없음"은 한계로 남김. 네 DB 전후 확인,
  306·289 재확인. 회귀 테스트는 실행하지 않았다(영향받을 수 있는 기능: 데이터 적재의 실패한 커밋·롤백, 무효화한 연결의 롤백, 상태 줄과 닫기·끊기·종료 질문)
- 2026-12-08 "기록과 서버가 다를 때"에 "287" 절(`chromite/commit-says-what-happened`, 앱 변경 287 ②③): PostgreSQL 중단된 트랜잭션에 앱이 보내는 커밋은 보내지
  않고 실패, 입력한 COMMIT·END는 롤백으로 기록하고 문장 출력에 알림, 성공한 커밋·롤백만 기록하고 실패하면 DB에 물어 정함. "실패한 커밋 뒤의 트랜잭션"에
  한 줄, "남은 것"(305는 사용자 결정으로 하지 않음)과 "남은 일"의 PostgreSQL 줄을 고침. 전후 표와 네 DB 대조. 회귀 테스트는 실행하지 않았다(영향받을 수
  있는 기능: 모든 커밋·롤백 경로의 쿼리 관리자 기록과 상태 줄, 스마트 커밋, 쿼리 창의 COMMIT/END/ROLLBACK 문장, 문장 실행마다 드라이버 상태 읽기,
  닫기·끊기·종료·커밋 방식 전환 질문의 Commit, 스크립트 작업 끝 질문, 데이터 적재, 개체 편집기 저장, Chromite Agent commitTransaction·원자 호출)
- 2026-12-08 "287" 검토 뒤: 입력한 문장이 중단된 트랜잭션을 끝냈다는 표시를 그 문장의 세션에 묶었다. 그 세션의 다음 문장이나 닫기에서 지운다.
  수동 커밋의 `ROLLBACK`이 아닌 모든 문장에 붙인다. 스크립트 작업의 COMMIT 뒤에 남은 표시가 정말 한 커밋을 기록에서 지우던 것을 전후로 재현했다.
  더 본 부르는 곳의 표, 스크립트 작업과 `ABORT` 확인, 끊긴 연결의 실패를 추가했다. 회귀 테스트는 실행하지 않았다
  (영향받을 수 있는 기능: 쿼리 창의 COMMIT/END 뒤 커밋 기록, 스크립트 작업, 공유 문맥의 문장 실행)
- 2026-12-10 "실행 계획의 트랜잭션"에 "Exasol·HANA: 실행 전 거절"(`chromite/plan-refuses-open-transaction`, 앱 변경 312, 사용자 결정 "실행 전에 막기"):
  두 계획기가 수동 커밋에서 잃을 것이 있을 수 있으면 문장을 보내기 전에 "Commit or roll back first: the plan would end the open transaction."으로 거절.
  DB에 물을 수 없으면 상태 줄·닫기 질문과 같은 앱의 기록(`QMUtils.getTransactionState`가 수동 커밋이고 `NONE`)일 때만 진행. 구조 표 줄, "같은 원인의
  다른 곳" 줄, 남은 일의 Exasol·HANA 줄(실제 서버 확인, 남은 위험, 표시 문제), "기록이 없음인데 일이 있을 수 있는" 경우의 표, SQLite로 앱 안에서 본 조건
  확인. Exasol·HANA 서버가 없어 두 계획기는 실행해 보지 않았고 표시 경로만 PostgreSQL로 보았다. 회귀 테스트는 실행하지 않았다(영향받을 수 있는 기능:
  Exasol·HANA 연결의 실행 계획(Ctrl+L)과 Chromite Agent `explainQuery`의 계획기 경로)
- 2026-12-10 "에이전트의 공유 세션 작업과 기록" 추가(앱 변경 314): "단일 연결 사용" 연결의 수동 커밋 세션에서 에이전트 호출이 실행한 문장을
  기록을 끈 채 추적기에 알리고, DB에 물을 수 없을 때 트랜잭션 상태가 사용자 문장과 함께 센다. SQLite에서 에이전트의 변경이 보이지 않고 끊기·종료가
  묻지 않아 사라지던 것. 전후 표와 네 DB 대조. 회귀 테스트는 실행하지 않았다(영향받을 수 있는 기능: DB에 물을 수 없는 연결의 상태 줄 문장 수와
  열림, 닫기·끊기·종료 질문, 유휴 연결 닫기, Chromite Agent 도구 결과의 transactionOpen과 commitTransaction·rollbackTransaction의 공유 세션 거절)
- 2026-12-10 "COMMIT/ROLLBACK 문장"에 "드라이버가 뒤따르는 커밋·롤백을 거절할 때"(`chromite/typed-transaction-end-driver-refuses`, 앱 변경 313): 쿼리 창이
  입력한 COMMIT·ROLLBACK 뒤 트랜잭션 관리자에 문장이 끝냈다고 알리고(`transactionEndedByStatement`), 드라이버가 뒤따르는 커밋·롤백을 거절하면(SQLite) 끝난 것으로
  기록하고 드라이버의 수동 커밋을 되살린다. 전에는 문장이 오류로 보이고 기록이 열린 채였으며, 그 뒤 문장이 모르게 하나씩 커밋되고 Commit·Roll Back이 다시 연결할
  때까지 거절됐다. 받아들이는 드라이버에는 같은 호출을 보낸다(네 DB 대조). 회귀 테스트는 실행하지 않았다(영향받을 수 있는 기능: 쿼리 창의 수동 커밋
  COMMIT·ROLLBACK 문장과 그 뒤 쿼리 관리자 기록·상태 줄·트랜잭션 로그, 스마트 커밋, F5 스크립트의 COMMIT·ROLLBACK, 모든 커밋·롤백 경로가 지나는
  `JDBCExecutionContext.commit`·`rollback`)
- 2026-12-10 "문장이 트랜잭션을 끝낸 뒤 드라이버의 BEGIN" 추가(`chromite/sqlite-transaction-end-by-statement`, 앱 변경 315): 문장의 실행 끝에서 SQLite 방언이
  그 문장이 끝낸 트랜잭션을 `BEGIN`으로 다시 시작하고 끝을 기록한다(`JDBCTransactionRestore`). 쿼리 창의 `END`·`COMMIT TRANSACTION` 등, F5 스크립트, 스크립트
  작업, 트랜잭션을 롤백하는 실패(`INSERT OR ROLLBACK`), Chromite Agent 문장 뒤 SQLite 드라이버의 `begin;`이 없어 뒤 문장이 모르게 하나씩 커밋되고
  Commit·Roll Back이 거절되던 것. `AgentSql`은 문장의 글과 오류를 넘기고 마지막 끝 뒤의 문장만 기록에 알린다(Agent `COMMIT` 뒤 기록 없음, `transactionOpen` false). "드라이버가 뒤따르는
  커밋·롤백을 거절할 때"의 "같은 원인의 다른 곳"과 "남은 것"을 지금 상태로 고침. 다른 DB에 보내는 것은 없다(네 DB 대조). 회귀 테스트는 실행하지 않았다
  (영향받을 수 있는 기능: SQLite 수동 커밋 연결의 모든 문장 실행 끝과 그 뒤 쿼리 관리자 기록·상태 줄·트랜잭션 로그, 쿼리 창의 COMMIT·ROLLBACK 문장,
  스크립트 작업, 데이터 전송·적재, Chromite Agent SQL 도구와 "단일 연결 사용" 연결의 공유 세션 알림·`transactionOpen`, 모든 DB의
  `JDBCStatementImpl.afterExecute`와 `JDBCExecutionContext.statementExecuteEnded`)
- 2026-12-12 "늦은 취소"에 "실행이 돌아온 뒤의 중지" 추가(`chromite/query-cancel-running-statement`, 앱 변경 325): 문장의 다음 결과로 넘어가기와 닫기를
  그 문장의 추적하는 드라이버 호출로 둬, 그동안의 중지가 `Statement.cancel()`을 보낸다. SQL Server에서 오류가 나는 끝나지 않는 루프가 중지로 멈추지 않고
  닫기가 남은 응답을 끝없이 읽던 것. "규칙"의 추적 호출 목록을 고침. 결과 값을 읽는 중의 중지는 한계로 남김. 회귀 테스트는 실행하지 않았다(영향받을 수 있는
  기능: 모든 DB의 쿼리 창 실행·중지와 여러 결과 배치, SQL 스크립트 작업, 결과 표·데이터 내보내기의 문장 닫기, SQL Server 실행 계획·Agent 작업·유지 관리,
  취소 관문을 지나는 다른 호출의 시작)
- 2026-12-12 "결과를 읽는 중의 중지" 추가(`chromite/query-cancel-during-read`, 앱 변경 328): 연결 취소가 없는 드라이버에서 세션 취소가 그 세션이 연 문장의
  `Statement.cancel()`을 보낸다. SQL Server의 행·긴 값 읽기와 MariaDB/MySQL의 페치 크기 읽기 중 중지가 서버의 요청을 멈추지 못하던 것. "규칙"의 세션 블록 취소,
  "한계"의 스레드 인터럽트, "실행이 돌아온 뒤의 중지"의 "한계"를 고침. 회귀 테스트는 실행하지 않았다(영향받을 수 있는 기능: PostgreSQL·Oracle 밖 모든 DB의
  쿼리 창·스크립트 작업·결과 표·데이터 내보내기·메타데이터 읽기의 중지, 문장 열기와 닫기)
- 2026-12-15 "Exasol·HANA: 실행 전 거절"의 확인과 남은 일에서 실행 계획 탭 표시 문제를 지움(앱 변경 350): Raw 보기와 세부 정보의 Error 칸이 거절 문구를
  끝까지 보인다([swing-sql-editor-plus.md](swing-sql-editor-plus.md) "계획을 만들지 못한 문장")
- 2026-12-15 "보낸 텍스트 안의 끝" 추가(`chromite/transaction-end-records`, 앱 변경 352): 문장이 트랜잭션을 끝냈는지 문맥이 보낸 글을 문장으로 나눠 한곳에서
  읽는다(`SQLTransactionEnds`). DB에 물을 수 없는 연결(Altibase 등)에서 Chromite Agent의 `COMMIT`·`ROLLBACK`과 스크립트 작업의 `COMMIT` 뒤 기록이 열린 채
  남아 Commit·Roll Back과 끊기 질문이 아무것도 없는 트랜잭션에 작용하던 것, SQLite가 주석 뒤의 `COMMIT`·`END`를 놓쳐 뒤 문장이 하나씩 커밋되던 것.
  확실한 끝(문장 하나인 `COMMIT`·`ROLLBACK`의 성공)만 기록하고 나머지는 열린 채 둔다. 문장 모양 표, 전후 표, 네 DB 대조. "문장이 트랜잭션을 끝낸 뒤
  드라이버의 BEGIN"과 "에이전트의 공유 세션 작업과 기록"의 "남은 것"을 지금 상태로 고침. 회귀 테스트는 실행하지 않았다(영향받을 수 있는 기능: DB에 물을 수
  없는 모든 연결의 수동 커밋 문장 실행 끝과 쿼리 관리자 기록·상태 줄·Query 메뉴·닫기·끊기 질문, 쿼리 창의 COMMIT·ROLLBACK 문장(앱 변경 313), 스크립트
  작업, SQLite 문장 뒤의 `BEGIN`(앱 변경 315), Chromite Agent SQL 도구의 `transactionOpen`과 공유 세션 알림)
- 2026-12-15 Chromite Agent `explainQuery`·`comparePlans`의 계획기 경로가 연결의 기본 문맥 대신 에이전트 자기 세션의 롤백되는 트랜잭션에서 계획함(앱 변경
  351). 계획기가 문장을 실행하거나(Exasol, Altibase `EXPLAIN PLAN = ON`) 계획 표에 쓰면(DB2) 그 문맥, "단일 연결"이면 쿼리 창의 세션과 사용자의
  트랜잭션에 닿았다. 호출 동안 그 문맥의 기록도 수동 커밋으로 두어 Exasol·HANA 계획기가 자동 커밋 연결에서도 진행한다. "Exasol·HANA: 실행 전
  거절"의 Agent 경로 설명을 고침([ai-agent.md](ai-agent.md) "드라이버 계획기의 예상 계획")
- 2026-12-15 SWT 이식 P29(앱 변경 392, 결정 D1·D3·D4): "격리 수준 바꾸기"(Query > Isolation Level, 열린 트랜잭션은 커밋 방식 전환과 같은 질문,
  세션만 바꿈), "커밋·롤백 뒤 알림"(`transaction.show.notifications`), "문장 시간 제한"(`statement.timeout`, Swing 실행 처리기가 읽음) 추가.
  PostgreSQL·SQL Server·MariaDB·Oracle에서 한국어·영어로 확인. 회귀 테스트는 실행하지 않았다(영향받을 수 있는 기능: Query > Auto-Commit의 질문과 전환,
  Query > Commit / Roll Back과 상태 줄·유휴 알림·열린 트랜잭션 목록의 커밋·롤백, 쿼리 창 실행의 문장 실행)
- 2026-12-16 결과 표의 커서 읽기(앱 변경 414): 결과를 읽을 때 PostgreSQL `refcursor`의 행을 읽는 `MOVE`·`FETCH`가 실패하거나 취소돼도 사용자의
  트랜잭션이 중단되지 않게, 읽기마다 앞에 저장점을 두고 그 저장점까지만 롤백한다([swing-value-editors.md](swing-value-editors.md) "커서 보기")
- 2026-12-19 "트랜잭션 안전": 함께 쓰는 주 세션의 기본 DB 예외를 없앰. 연결의 기본 DB의 주 세션에서 도는 마지막 창도 닫거나 연결을 바꾸기 전에 묻는다
  (`chromite/defect-449-close-shared-session-tx`, 결함 449, [swing-sql-editor-session-ui.md](swing-sql-editor-session-ui.md) "함께 쓰는 주 세션의 마지막 창이 떠날 때")
- 2026-12-19 "데이터 전송 원본의 트랜잭션"의 진입 표: 연결의 기본 세션을 함께 쓰는 것에서 테이블 데이터 탭을 뺌. Swing 제품에는 테이블 데이터 탭이 없고
  테이블 데이터는 Select Top 1000 Rows가 여는 쿼리 창으로 본다(앱 변경 461, 문서만)
- 2026-12-26 "연결이 끊긴 쿼리"의 허용 목록: 첫 문장만 보아 SQL Server `SELECT …; INSERT …` 배치가 다시 실행되던 것을 고침. SELECT만 든 배치는 전처럼 다시 실행
  (작업 724, `chromite/task-724-confirm-every-write`). 회귀 테스트는 실행하지 않았다
- 2026-12-26 쿼리 관리자의 "변경" 표시(`isTransactionModifyingQuery`)가 글 전체를 봄: SQL Server 배치 뒤쪽의 변경을 세고, 읽기뿐인 WITH와 DECLARE 배치는 세지
  않는다. 스마트 커밋과 같은 판단이다([connection-lifecycle.md](connection-lifecycle.md) "바꾸는 글의 판단", 작업 730). 회귀 테스트는 실행하지 않았다
- 2026-12-26 "여러 문장인 글의 COMMIT과 ROLLBACK"(작업 733, `chromite/task-733-typed-rollback`): SQL Server 배치의 첫 문장이 COMMIT·ROLLBACK이면 뒤 문장의 변경을 묻지 않고
  커밋하거나 버리던 것을 고침. 회귀 테스트는 실행하지 않았다. 영향받을 수 있는 기능: 쿼리 창의 COMMIT·ROLLBACK 문장, 쿼리 관리자의 트랜잭션 끝 행
- 2026-12-26 "실패한 전환"(작업 748, `chromite/task-748-sqlite-begin`): 실패한 커밋 방식 전환이 쿼리 관리자에는 바뀐 것으로, SQLite 드라이버에는 바뀐 채로 남던 것을 고침. SQLite는
  `BEGIN`으로 연 트랜잭션이 있으면 수동 커밋으로 바꾸기를 거절한다. 회귀 테스트는 실행하지 않았다. 영향받을 수 있는 기능: 커밋 방식 전환, 연결 설정의 Auto-commit 적용, 스마트 커밋,
  자동 커밋에서의 결과 표 저장, 데이터 전송과 스크립트 작업의 커밋 방식
- 2026-12-26 "자동 커밋에서 BEGIN으로 연 트랜잭션과 기능"(작업 751, `chromite/task-751-typed-begin-features`): 결과 표 저장, PostgreSQL 실행 계획, 새 연결 없는 내보내기가 사용자가 `BEGIN`으로 연 트랜잭션을 끝내던 것과, 넣기 앞
  질문의 답이 그 트랜잭션을 끝내지 못하던 것을 고침. 회귀 테스트는 실행하지 않았다. 영향받을 수 있는 기능: 결과 표 저장, PostgreSQL 실행 계획, 데이터 내보내기와 넣기
- 2026-12-26 "앱이 보낸 문장의 실패"(작업 759, `chromite/task-759-savepoint-queries`): 앱이 사용자의 세션에 보낸 문장이 실패하면 PostgreSQL에서 열린 트랜잭션이 중단되던 것을 고침. 회귀 테스트는 실행하지
  않았다. 영향받을 수 있는 기능: 결과 표의 필터·정렬·다음 행·행 수 세기·외래 키 이동·값 목록, 저장 뒤 다시 읽기, 내보내기의 열 고르기, PostgreSQL 레코드와 `refcursor` 값, 데이터 찾기, 매개변수 값 목록
- 2026-12-26 앱이 PostgreSQL `refcursor`를 읽지도 닫지도 않음(작업 763, `chromite/task-763-refcursor-close`): 결과 표의 커서 읽기와 그 저장점을 없앰([swing-value-editors.md](swing-value-editors.md)
  "PostgreSQL 커서"). 회귀 테스트는 실행하지 않았다. 영향받을 수 있는 기능: PostgreSQL `refcursor` 열이 있는 결과
- 2026-12-26 "다른 세션이 결과를 읽는 동안"(작업 746, `chromite/task-746-cancel-shared-session`): 한 연결을 함께 쓰는 창의 중지가 다른 창의 읽기를 멈추던 것(SQLite,
  PostgreSQL 커서), MariaDB에서 행이 두 번 오거나 연결이 멈추던 것, SQL Server에서 중지한 문장이 실행되던 것, 트랜잭션 상태 확인이 다른 창의 문장을 멈추거나 중지에
  맞아 트랜잭션을 중단시키던 것(PostgreSQL)을 고침. 회귀 테스트는 실행하지 않았다.
  영향받을 수 있는 기능: 실행·중지, 데이터 전송, 메타데이터 읽기, 커밋·롤백, 연결 끊기, Chromite Agent의 공유 세션
- 2026-12-27 "저장점이 없는 서버"(작업 764, `chromite/task-764-no-savepoint-servers`): Redshift, Materialize, RisingWave에 저장점 문장을 보내 사용자의 트랜잭션을 중단시키던 것을 고침. 저장점을 잡지 못하면 데이터를
  바꾸는 문장의 EXPLAIN ANALYZE를 거절. 회귀 테스트는 실행하지 않았다. 영향받을 수 있는 기능: 열 필터의 값 목록, 데이터 내보내기와 넣기, 함께 지우기, 결과 표 저장, PostgreSQL 실행 계획, 레코드 값, 쿼리 매개변수,
  Chromite Agent의 `profileColumns`와 진단 도구
- 2026-12-27 "앱이 통째로 롤백해도 되는 트랜잭션"(작업 769, `chromite/task-769-open-cursor-not-lost`): 앱이 자기 읽기나 실패한 저장 뒤에 사용자의 커서·설정·스냅숏이 든 트랜잭션을 롤백하던 것과, 값 목록·내보내기가
  손대지 않은 창에 조회 트랜잭션을 남기던 것을 고침. 회귀 테스트는 실행하지 않았다. 영향받을 수 있는 기능: 값 목록, 새 연결 없는 내보내기, PostgreSQL 실행 계획, 결과 표 저장, 함께 지우기, SQL Server 백업·복원과 영향받는
  행 미리 보기, 상태 줄의 열린 트랜잭션 칸, 조회만 한 트랜잭션 끝내기
- 2026-12-27 "묻고 롤백하기를 한 동작으로"(작업 782, `chromite/task-782-rollback-own-atomic`): 앱의 롤백에 사용자의 문장이 함께 되돌아가던 것, PostgreSQL의 자동 커밋 창에 트랜잭션이 열린 채
  남던 것, MariaDB에서 저장점과 다른 문장이 겹쳐 세션이 멈추던 것을 고침. 회귀 테스트는 실행하지 않았다. 영향받을 수 있는 기능: 커밋·롤백·커밋 방식 바꾸기와 저장점을 쓰는 모든 기능(문장이나 상태 질의가 도는 동안 기다림), 한 연결을 함께 쓰는 창, 값 목록, 새 연결 없는
  내보내기, 결과 표 저장, 함께 지우기, PostgreSQL 실행 계획, SQL Server 영향받는 행 미리 보기
- 2026-12-27 "답이 오지 않은 커밋"(작업 797, `chromite/task-797-save-commit-unknown`): 커밋하는 중에 연결이 끊기면 변경이 사라졌다거나 저장되지 않았다고 하던 것을 고침. 회귀 테스트는 실행하지 않았다. 영향받을 수 있는
  기능: 쿼리 > 커밋, 열린 트랜잭션 목록의 커밋, 커밋 방식 전환, 연결 설정의 자동 커밋 적용, 창 닫기·연결 끊기·끝내기의 질문, 결과 표 저장, 저장하고 커밋
- 2026-12-27 "앱의 저장점과 그 사이의 문장"(작업 799, `chromite/task-799-own-savepoint-statement`): 사용자의 트랜잭션 안에서 앱의 읽기가 실패하면 그 사이 같은 세션에서 실행한 사용자의
  문장이 말없이 되돌아가던 것, 내보내는 동안 커밋하면 PostgreSQL에서 다음 트랜잭션이 중단되던 것, 쥔 연결과 개체 캐시의 잠금을 서로 기다려 멈출 수 있던 것을 고침. 회귀 테스트는 실행하지
  않았다. 영향받을 수 있는 기능: 새 연결 없는 내보내기와 넣기, 값 목록, 영향받는 행 미리 보기와 되돌리기 스크립트, PostgreSQL의 행 수 세기·결과 표 다시 읽기·저장 뒤 다시 읽기·레코드 값·쿼리 매개변수, 한 연결을
  함께 쓰는 창과 탐색기의 메타데이터 읽기
- 2026-12-27 MariaDB·MySQL과 Oracle의 실행 계획, 함께 지우기의 자식 행 읽기가 자기가 연 트랜잭션을 끝냄(작업 783, `chromite/task-783-plan-leftover-transaction`). 회귀 테스트는 실행하지 않았다. 영향받을 수 있는
  기능: 두 계획기의 실행 계획(TiDB 포함, Chromite Agent의 다른 DB 계획), 결과 표에서 함께 지우기
- 2026-12-27 "Oracle 계획 테이블 만들기"(작업 805, `chromite/task-805-oracle-plan-table`): 계획 테이블을 만드는 DDL이 사용자의 열린 트랜잭션을 커밋하던 것을 고침. 회귀 테스트는 실행하지 않았다. 영향받을 수 있는 기능:
  계획 테이블이 없는 Oracle 연결의 예상 실행 계획(Chromite Agent 포함)
- 2026-12-27 "연결이 끊긴 세션의 커밋 방식"(작업 802, `chromite/task-802-reconnect-commit-mode`): 앱이 자기 일을 위해 커밋 방식을 바꾼 동안 연결이 끊기면 다음 세션이 그 방식으로 열리던 것을 고침. 회귀
  테스트는 실행하지 않았다. 영향받을 수 있는 기능: 결과 표 저장, 새 연결 없는 내보내기와 넣기, 개체 변경의 저장, SQL 스크립트 작업, 일반 드라이버의 카탈로그 바꾸기, 끊긴 뒤의 다시 연결
- 2026-12-27 "답이 오지 않은 커밋"을 화면 밖으로 넓힘(작업 803, `chromite/task-803-unanswered-commit-model`): 커밋을 보내는 곳이 답이 오지 않은 것을 `DBCUnansweredCommitException`으로 알리고 쿼리 관리자가
  롤백으로 적지 않음. 롤백이 실패한 개체 변경의 저장이 수동 커밋으로 남은 것을 말하고, `JDBCTransaction`이 롤백이 실패한 뒤 자동 커밋으로 바꾸지 않음. 회귀 테스트는 실행하지 않았다. 영향받을 수 있는 기능: 커밋을
  보내는 모든 기능(쿼리 > 커밋, 커밋 방식 전환, 스크립트, 결과 표와 개체 변경의 저장, 데이터 전송)의 오류 글, 끊긴 뒤의 다시 연결, 쿼리 관리자와 트랜잭션 로그
- 2026-12-27 트랜잭션 로그의 시각, 종류, 걸린 시간, 트랜잭션 열을 넓혀 밀리초까지의 시각, "ROLLBACK", 머리글 "걸린 시간", "커밋 응답 없음 10:07:30"이 기본 크기에서 잘리지 않음(`chromite/transaction-log-columns`). 회귀 테스트는 실행하지 않았다.
  영향받을 수 있는 기능: 트랜잭션 로그의 열 너비
- 2026-12-27 SQL Server 에이전트의 바꾸기가 답이 오지 않은 커밋을 알리고, 오류 창이 그때 "적용하지 못했습니다"라고 하지 않음(작업 818, `chromite/task-818-commit-text-and-close`, "답이 오지 않은 커밋").
  회귀 테스트는 실행하지 않았다. 영향받을 수 있는 기능: SQL Server 에이전트의 바꾸기, 커밋 중 연결이 끊긴 때의 오류 창
- 2026-12-27 서버가 멈춘 문장을 끊긴 연결로 읽지 않음(작업 879, `chromite/task-879-mariadb-timeout-not-lost`, "답이 오지 않은 커밋"). 회귀 테스트는 실행하지 않았다.
  영향받을 수 있는 기능: 일부만 적용된 디자이너 저장·개체 변경·유지 관리 명령의 오류 창, 쿼리 기록의 트랜잭션 표시, Chromite Agent의 테이블 복사
- 2026-12-27 보내지 않은 커밋의 까닭을 화면 언어로 보임(작업 891, `chromite/task-891-aborted-commit-text`, "기록과 서버가 다를 때"의 새 글). 회귀 테스트는 실행하지 않았다.
  영향받을 수 있는 기능: 오류 창, 쿼리 메시지, 데이터베이스 작업의 마지막 결과
- 2026-12-27 쿼리 > 커밋·롤백과 끝내기 질문이 실패한 까닭을 보임(작업 901, `chromite/task-901-commit-refused-reason`, "실패한 커밋 뒤의 트랜잭션"). 회귀 테스트는 실행하지 않았다.
  영향받을 수 있는 기능: 커밋·롤백·연결 끊기·창 닫기·앱 끝내기의 오류 창
- 2026-12-27 SQL Server에서 취소한 문장이 적용되었을 수 있음을 알림(작업 894, `chromite/task-894-mssql-cancel-took-effect`, "드라이버가 만든 취소"). 회귀 테스트는 실행하지 않았다.
  영향받을 수 있는 기능: 디자이너 저장, 탐색기의 개체 변경, 유지 관리 명령, 보안 창, 쿼리 창의 중지, 쿼리 기록, 스크립트 작업의 로그
- 2026-12-27 커밋하다 끊긴 세션의 버리기 질문이 트랜잭션에 무엇이 있었는지 맞게 보임(작업 902, `chromite/task-902-lost-commit-question`, "답이 오지 않은 커밋"). 회귀 테스트는 실행하지 않았다.
  영향받을 수 있는 기능: 창 닫기·연결 끊기·앱 끝내기·개체 변경 앞의 트랜잭션 질문
- 2026-12-27 "부르는 곳"에 단일 연결의 Activity Monitor를 더함(작업 924, `chromite/task-924-monitor-leaves-transaction`). 회귀 테스트는 실행하지 않았다.
- 2026-12-28 입력한 `BEGIN`의 트랜잭션이 끝난 뒤 수동 커밋을 되돌림(작업 978, `chromite/task-978a-open-blocks`, "입력한 BEGIN이 끝난 뒤의 수동 커밋"). 회귀 테스트는 실행하지 않았다.
  영향받을 수 있는 기능: H2처럼 물어볼 수 없는 DB의 수동 커밋 창, 스크립트와 작업, 스마트 커밋, Agent의 공유 세션, 창 닫기·연결 끊기의 질문
- 2026-12-28 커밋 방식을 말하지 못하는 드라이버는 전환이 성공했으면 요청한 방식으로 봄(작업 994, `chromite/task-994-unknown-commit-mode`, "커밋 방식을 말하지 못하는 드라이버"). 회귀 테스트는 실행하지 않았다.
  영향받을 수 있는 기능: 연결할 때의 커밋 방식, Query > Auto-Commit, 스마트 커밋과 스크립트의 커밋 방식 전환.
- 2026-12-28 창이 입력한 `SET autocommit`이 바꾼 커밋 방식을 따름(작업 988, `chromite/task-988-typed-commit-mode`, "입력한 SET autocommit"). 회귀 테스트는 실행하지 않았다.
  영향받을 수 있는 기능: 쿼리 창의 커밋 방식과 열린 트랜잭션, 창 닫기·연결 끊기의 질문, SQL 스크립트 작업의 끝 질문과 "자동 커밋", Agent의 공유 세션, 스마트 커밋.
- 2026-12-28 Agent나 같은 세션의 다른 창이 바꾼 트랜잭션이 쿼리 창에 곧바로 보임(작업 993, `chromite/task-993-transaction-state-at-once`, "다른 곳의 작업이 곧바로 보임"). 회귀 테스트는 실행하지 않았다.
  영향받을 수 있는 기능: 상태 줄의 열린 트랜잭션과 커밋 방식, Commit·Roll Back 단추, "단일 연결"의 Agent, 데이터 적재, 읽기만 한 트랜잭션 자동 끝내기의 알림.
- 2026-12-28 "단일 연결"의 Agent가 사용자의 열린 트랜잭션을 커밋·롤백하거나 커밋 방식을 바꾸는 글을 거절함(작업 1010, `chromite/task-1010-agent-shared-transaction`, [ai-agent.md](ai-agent.md) "공유 세션의 트랜잭션을 끝내는 글"). 회귀 테스트는 실행하지 않았다.
- 2026-12-28 "단일 연결"의 Agent 문장이 실패해도 사용자의 트랜잭션이 남게 함(작업 1010, `chromite/task-1010-agent-statement-guard`, [ai-agent.md](ai-agent.md) "공유 세션에서 실패한 문장"). 회귀 테스트는 실행하지 않았다.
- 2026-12-28 중첩 `BEGIN TRAN`에서 저장하고 커밋과 "커밋하고 바꾸기"가 트랜잭션 전체를 커밋함(`chromite/nested-commit`, "중첩 트랜잭션의 커밋"). 회귀 테스트는 실행하지 않았다.
  영향받을 수 있는 기능: 격자의 저장하고 커밋, 커밋 방식과 격리 수준 바꾸기.
- 2026-12-28 SQL Server에 입력한 `COMMIT`은 중첩 트랜잭션의 한 단계만 끝냄(`chromite/nested-commit`, "중첩 트랜잭션의 커밋"). 회귀 테스트는 실행하지 않았다.
  영향받을 수 있는 기능: 수동 커밋 쿼리 창에 입력한 `COMMIT`, 수동 커밋 연결의 예약 쿼리.
- 2026-12-28 기본이 수동 커밋인 연결에서 SQL Server Agent의 변경이 사라지지 않음(`chromite/nested-commit`, "중첩 트랜잭션의 커밋"). 회귀 테스트는 실행하지 않았다.
  영향받을 수 있는 기능: 작업·일정·경고·운영자의 저장, 작업 시작·중지·사용 전환, Chromite Agent의 작업 도구.
- 2026-12-28 SQLite의 테이블 지우기가 앱의 짧은 읽기를 기다림(작업 999, `chromite/task-999-short-reads`, "앱의 읽기를 기다리는 문장"): 앱이 목록을 읽는 동안 지우기가 "database table is locked"로 실패하던 것. 회귀 테스트는 실행하지 않았다.
  영향받을 수 있는 기능: SQLite의 `DROP`·`VACUUM`·`PRAGMA`와 여러 문장이 든 글, 그 중지, 모든 DB의 메타데이터 호출(`DatabaseMetaData`), 단일 연결의 Agent.
- 2026-12-28 창이 SQL Server에 입력한 `SET IMPLICIT_TRANSACTIONS`와 `SET ANSI_DEFAULTS`가 바꾼 커밋 방식을 따름(작업 998, `chromite/task-998-implicit-transactions`, "입력한 IMPLICIT_TRANSACTIONS"). 회귀 테스트는 실행하지 않았다.
  영향받을 수 있는 기능: SQL Server 쿼리 창의 커밋 방식과 열린 트랜잭션, 입력한 `COMMIT`·`ROLLBACK`, 창 닫기·연결 끊기의 질문, 트랜잭션 로그, "단일 연결"의 SQL 스크립트 작업.
- 2026-12-28 MySQL과 MariaDB에서 두 스레드가 목록을 함께 읽으면 한쪽이 실패하던 것을 고침(작업 1089, `chromite/task-1089-metadata-reads`, "목록을 읽는 두 스레드"). 26.4.0부터다. 회귀 테스트는 실행하지 않았다.
  영향받을 수 있는 기능: MySQL·MariaDB·TiDB·OceanBase(MySQL 모드)의 개체 목록 읽기와 그 취소, 단일 연결에서 다른 창이 결과를 읽는 동안의 문장(모든 DB).
- 2026-12-28 SQL Server에서 창이 자기 트랜잭션의 DDL을 기다리는 앱의 읽기 때문에 끝없이 멈추던 것을 고침(작업 1126, `chromite/task-1126-own-transaction-wait`, "자기 트랜잭션을 기다리는 읽기"). 회귀 테스트는 실행하지 않았다.
  영향받을 수 있는 기능: SQL Server에서 트랜잭션이 열려 있는 동안의 Object Explorer·개체 창·자동완성 읽기, 결과의 편집, 테이블 복사와 가져오기의 대상 만들기.
- 2026-12-29 MySQL과 MariaDB에서 문장, 프로시저, 초기 SQL이 바꾼 커밋 방식을 창이 따름(작업 1188, `chromite/task-1188-mysql-commit-mode`, "MySQL이 알리는 커밋 방식"). 회귀 테스트는 실행하지 않았다.
  영향받을 수 있는 기능: MySQL·MariaDB와 같은 드라이버를 쓰는 DB의 커밋 방식 표시와 전환, 트랜잭션 상태와 닫기·끊기의 질문, 스마트 커밋, SQL 스크립트 작업, Chromite Agent의 호출.
- 2026-12-29 PostgreSQL에서 `BEGIN` 뒤의 `SET TRANSACTION`이 거절되지 않고, 스냅숏을 사용자의 첫 질의가 잡음(작업 1139, `chromite/task-1139-first-query`, "첫 질의 전의 트랜잭션"). 회귀 테스트는 실행하지 않았다.
  영향받을 수 있는 기능: PostgreSQL 쿼리 창의 기본 스키마 표시와 열린 트랜잭션 표시, 창 닫기·연결 끊기의 질문, 유휴 트랜잭션 알림, Chromite Agent의 `transactionOpen`, 모든 DB의 문장 실행과 커밋·롤백(기억을 지우는 자리).
- 2026-12-29 문장이 1,000개를 넘는 트랜잭션도 닫기·끊기·종료 전에 물음(작업 1296, `chromite/task-1296-begin-limit`). DB에 물을 수 있는 것과 문장으로 정하는 것, 기억을 지우는 때는
  [idle-transactions.md](idle-transactions.md) "문장이 1,000개를 넘을 때". 회귀 테스트는 실행하지 않았다.
- 2026-12-29 앱의 기록이 없는 열린 세션의 트랜잭션도 닫기·끊기·종료 전에 물음(작업 1296, `chromite/task-1296-unknown-state`). [idle-transactions.md](idle-transactions.md) "앱의 기록이 없을 때".
  회귀 테스트는 실행하지 않았다.
- 2027-01-02 네트워크가 멈춘 동안의 연결 확인이 세션을 닫거나 살아 있다고 하던 것을 고침(작업 1453, `chromite/task-1453-unanswered-check`, "답이 없는 연결 확인"). 회귀 테스트는
  실행하지 않았다. 영향받을 수 있는 기능: 연결 유지, 끊긴 세션의 복구, 창 닫기·연결 끊기·종료의 질문, 실패한 커밋 뒤의 글.
- 2027-01-02 답이 없는 연결의 다시 연결이 끝나지 않던 것, 닫기를 기다리는 스레드가 남던 것, 답이 없는 세션에 커밋·롤백을 묻던 것을 고침(작업 1453,
  "닫히지 않는 연결"). 회귀 테스트는 실행하지 않았다. 영향받을 수 있는 기능: 연결 끊기, 다시 연결, 창 닫기, 끝내기, 오류 뒤 자동 복구.
