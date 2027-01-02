# 연결 수명 주기: 끊기·다시 연결·끝내기와 남은 조용히 끊긴 항목

## 목적

SWT 대조([swt-parity-audit.md](swt-parity-audit.md))의 4순위 B2 묶음이다. 연결을 끊고 다시 열고 앱을 끝내는 경로에서 SWT에 있던 기능을 옮기고,
화면 없이 멈춰 있던(조용히 끊김) 남은 항목을 고친다. 모든 경로는 사용자 규칙 "트랜잭션 안전"을 따른다: 세션을 닫거나 다시 여는 경로는
커밋하지 않은 트랜잭션을 먼저 찾아 커밋 / 롤백 / 취소를 묻고, 묻지 않고 커밋하거나 롤백하지 않는다.

| 대조 항목 | 내용 | 절 |
|---|---|---|
| A-S10, K4 (A-platform §1 S10) | H2 초기화 SQL(URL의 `INIT=`, 초기화 쿼리) 실행 전 승인 | "초기화 SQL과 SQLite 확장 승인" |
| A-S11, K5 (A-platform §1 S11) | SQLite 네이티브 확장 불러오기 승인 | 같은 절 |
| A-C7 | 모두 끊기, 다른 연결 끊기, 서버 그룹(폴더)·프로젝트 단위 끊기 | "여러 연결 끊기" |
| A-C8 | 무효화·다시 연결(연결을 끊지 않고 세션을 다시 엶) | "무효화·다시 연결" |
| A-C15, A-U3 | 연결 끊김 대화상자, 드라이버 설정 오류 안내, 드라이버 라이선스 오류 | "연결 끊김·드라이버 오류 대화상자" |
| A-S2 (A-platform §5.3) | 끝낼 때 실행 중인 작업 | "끝낼 때 실행 중인 작업" |
| A-S2, A-C27, A-U8 (결정 D8, D9) | 끝낼지 묻는 질문과 "다시 묻지 않음" | "끝내기 질문과 다시 묻지 않음" |
| B-S16 | 스마트 커밋 | "스마트 커밋" |
| A-C4 | 트랜잭션 로그의 지난 트랜잭션 | "트랜잭션 로그의 지난 트랜잭션" |
| A-S8 (A-platform §1 S8) | 시스템 절전 때 연결 닫기 | "절전" |
| (규칙) | 모든 닫기 경로가 트랜잭션 질문을 거치는지 | "닫기 경로 전수 점검" |
| (규칙, #109) | 연결 새로 고침이 세션을 닫지 않음(PostgreSQL) | "연결 새로 고침과 세션" |

범위 밖: 실행 중 자동/수동 커밋 전환(B-S18)은 사용자 결정이 필요해 손대지 않았다. 2026-11-08 결정 뒤 [transactions.md](transactions.md) "커밋 방식 전환"에서 더했다.

## 구조

| 부분 | 번들 | 클래스 |
|---|---|---|
| 초기화 SQL 승인 서비스 | `ui.swing` | `SwingConnectionInitService`(`UIServiceConnectionInit`, `plugin.xml` 서비스 등록) |
| SQLite 확장 승인 서비스 | `ui.swing` | `SwingSqliteExtensionConfirmation`(`SQLiteExtensionConfirmation`, `plugin.xml` 서비스 등록, `MANIFEST.MF`에 `ext.sqlite`) |
| SQLite 확장 오류의 설정 링크 | `ui.swing` | `SqlEditorPanel.getErrorAction`, `QueryResultsView.ErrorAction`, `ConnectionDialog.openEditDriverProperty`, `ConnectionSettingsPanel.focusDriverProperty`, `ConnectionPropertiesTable.showProperty` |
| 승인 대화상자 | `ui.swing` | `ExecutionApprovalDialog`(셸 명령 승인과 같은 모양, `SwingShellCommandsService.createNote/createValue` 공용) |
| 여러 연결 끊기, 무효화·다시 연결 | `ui.swing` | `ConnectionCommands.disconnect(Component, Collection)`, `ConnectionCommands.invalidate` |
| 트랜잭션 질문 | `ui.swing` | `ExitTransactionCheck.confirmDisconnect(Component, Collection)`, `confirmReconnect` |
| 메뉴 | `ui.swing` | `ObjectExplorerPanel`(다른 연결 끊기, 모두 연결 끊기, 무효화/다시 연결) |
| 다시 열 연결 범위 | `model` | `InvalidateJob.collectDependentDataSources`(공개로 바꿈) |
| DB 오류 대화상자 | `ui.swing` | `DatabaseErrorDialogs`, `SwingPlatformUI.showError`, `SwingConnectionService`(연결 실패) |
| 끝낼 때 실행 중인 작업 | `ui.swing` | `RunningJobsCheck`, `MainFrame.requestExit` |
| 끝내기 질문, 다시 묻지 않음 | `ui.swing` | `MainFrame.confirmExit`, `ConfirmationAnswers`, `SwingDriversService.confirmDownload`, `OptionsDialog`(General > Confirmations) |
| 스마트 커밋 | `ui.swing` | `SmartCommit`, `SqlEditorPanel`(`QueryHandler.isSmartAutoCommit`, `QueryListener`, 상태 줄의 커밋 방식 다시 읽기), `ConnectionTypesPage` |
| 지난 트랜잭션 | `model`, `ui.swing` | `QMUtils.getRecentTransactionStatements`, `TransactionLogDialog` |
| 절전 | `model`, `ui.swing` | `DataSourceMonitorJob`(`isInUse`), `ChromiteSwingApplication.installDesktopHandlers` |
| 문구 | `ui.swing` | `LifecycleMessages`(영어·한국어) |

## 함께 온 연결 요청

끊긴 연결을 여러 곳이 같은 때 필요로 할 수 있다(같은 시각의 예약 실행들, 쿼리 창과 탐색기). 연결은 한 번에 하나만 하고, 나중에 온 호출은 그 연결을
기다려 결과를 함께 받는다. 기다리는 곳은 `DataSourceDescriptor.connect` 하나다. 연결을 요청하는 경로(아래 표)가 모두 이 함수를 지나고 대부분 결과를
보지 않아, 호출자마다 기다리게 하면 빠지는 곳이 생긴다.

- 진행 중인 연결이나 끊기는 `ConnectionChange` 하나로 나타낸다. 확인과 시작을 한 잠금 안에서 하므로 두 스레드가 함께 시작하지 못한다.
- 기다린 호출의 결과: 연결되면 참, 실패하면 **같은 예외**, 사용자가 로그인 질문을 취소했으면 거짓.
- 스스로 연결하는 때: 진행 중이던 것이 끊기였거나, 그 연결이 **그 호출자의 사정**으로 끝났을 때(취소, 물을 수 없는 예약 실행
  `DBRQuestionRefusedException`). 그때도 한 호출만 연결하고 나머지는 다시 기다린다.
- 기다리던 호출을 취소하면 그 기다림만 끝난다. `ConnectJob`은 취소되면 연 연결을 끊는데, `isOpenedByAnother`로 남이 연 연결은 두고 간다.
- 기다리지 않고 바로 거짓을 돌려주는 때(교착 방지): 연결이나 끊기를 하는 바로 그 스레드의 겹친 호출, EDT(진행 중인 연결이 비밀번호 질문에 EDT를 쓴다).
  질문 창이 열려 있는 동안 다른 호출은 백그라운드에서 답을 기다린다. 끊기는 자기를 쓰는 Job을 먼저 취소하므로 기다리던 Job이 끊기를 막지 않는다.
- 연결 대화상자의 테스트와 데이터베이스 목록은 임시 연결이라 서로 기다리지 않는다.
- 함께 받은 실패의 오류 창은 한 번만 뜬다(`SwingConnectionService.isFirstToShow`, 같은 예외인지로 가림).

| 호출하는 곳 | 경로 |
|---|---|
| 쿼리 창, 탐색기 펼치기, Activity Monitor, 검색, 비교, 복사 마법사, Query Library 예약과 매개변수 목록, 데이터 전송의 대상 | `DBUtils.initDataSource` → `SwingConnectionService` → `ConnectJob.runSync` |
| 연결 메뉴, 연결 대화상자의 연결 | `SwingConnectionService`(모니터 없음) → 예약한 `ConnectJob`. 이미 연결 Job이 있으면 그 Job에 맡김 |
| 저장된 작업(스크립트 작업, 쿼리 원본, 개체 찾기 `DBUtils.findObjectById`), Agent 도구, 다이어그램, 디버거, 가상 모델 | `connect`를 직접 |

## 초기화 SQL과 SQLite 확장 승인

SWT 제품은 두 서비스를 `core`(`UIServiceConnectionInitImpl`)와 `ext.sqlite.ui`(`SQLiteExtensionConfirmationImpl`)에 두었다. Swing 제품에는 두 번들이 없어
모델이 서비스를 찾지 못했고, 서비스가 없으면 승인 안 됨으로 보아 연결을 거부했다(안전한 쪽으로 실패). 그래서 H2 연결에 초기화 SQL을 넣거나
SQLite에서 확장 불러오기를 켜면 연결이 "not approved. Connection cancelled"로 끝났다. 두 서비스를 Swing에 등록했다.

- 대화상자(`ExecutionApprovalDialog`): 셸 명령 승인(#99, [shell-command-approval.md](shell-command-approval.md))과 같은 모양이다. 설명, 연결·URL, 실행할 내용을
  고칠 수 없는 고정폭 칸으로 그대로, 허용하면 무엇을 기억하는지, 취소하면 무엇이 멈추는지. 단추는 **허용하고 연결** / **취소**이고 기본 단추와
  처음 초점은 취소다(Enter나 창 닫기로 실행되지 않게).
- H2(`SwingConnectionInitService`): 연결 Job이 `H2DataSource.validateConnectionParameters`에서 부른다. URL의 `INIT=`는 스크립트마다, 연결의 초기화 쿼리는
  한 번에 묻는다(모델의 순서 그대로). 허용하면 그 연결(프로젝트 경로·연결 ID·드라이버)·URL·SQL의 지문을 전역 설정 파일
  `confirmed_connection_init_scripts.json`에 기록한다. SQL이나 URL이 바뀌면 다시 묻는다.
  헤드리스 모드에서는 묻지 않고 거부한다.
- SQLite(`SwingSqliteExtensionConfirmation`): 연결 설정에 확장 불러오기가 켜져 있으면(`enable_load_extension`, 확장 라이브러리) 연결 Job이 묻는다.
  내용은 SWT와 같다: 연결, URL, 라이브러리, 초기화 SQL. 승인 기억은 모델(`SQLiteExtensionPermissionStore`, 설정 지문)이 하고 설정이 바뀌면 다시 묻는다.
- 두 창의 URL 줄은 비밀번호를 `***`로 가리고, 가린 것이 있으면 셸 명령 승인과 같은 "***: 숨긴 비밀 값"을 보인다.
  - 무엇을 가리는지는 아래 "URL의 비밀번호 가리기"에 있다.
  - 실행할 SQL은 비밀번호가 있어도 그대로 보인다. 무엇을 허용하는지 알아야 하기 때문이다.
  - 지문은 가리지 않은 URL로 만든다. 비밀번호만 바뀌어도 다시 묻는다.
  - 예약 실행이 질문을 거절하면 작업 로그에 SQLite는 가린 URL을, H2는 연결 이름과 "초기화 SQL"이라는 것만 남긴다. SQL에 비밀번호가 있을 수 있다.
- 두 기록의 지문은 셸 명령 승인과 같이 보안 저장소의 키로 만든다(`ApprovalFingerprint`, [shell-command-approval.md](shell-command-approval.md) "변수").
  URL에는 비밀번호가 있을 수 있고, 키 없는 해시로는 그것을 지키지 못하기 때문이다.
  - 보안 저장소를 쓸 수 없으면 기억하지 않고 매번 묻는다. 이때 "기억합니다" 안내는 보이지 않는다. 이미 있는 승인은 지우지 않아 저장소가 돌아오면 다시 쓴다.
  - 키 없이 만든 예전 항목은 쓰지 않는다. 각 파일을 처음 확인할 때 모두 지우고, 연결마다 한 번 다시 묻는다.
- 취소하면 두 경우 모두 모델이 연결을 멈추고 아무것도 실행하지 않는다. 오류 창에 모델 문구("… not approved. Connection cancelled")가 나온다.
- 확장 설정 링크(앱 변경 376, SWT `resultset.error`의 `SQLiteExtensionsErrorAction`): 쿼리 창에서 SQLite 문장의 `load_extension(…)`이
  확장 불러오기가 꺼져 거부되면 Messages의 오류 아래 줄에 링크 **확장 설정 열기**(Open Extension Settings)가 붙는다. 누르면 그 연결의 편집 대화상자가
  Options를 펼치고 **Driver Properties** 탭의 `enable_load_extension` 줄을 골라 열린다(`SqlEditorPanel.getErrorAction` →
  `ConnectionDialog.openEditDriverProperty` → `ConnectionSettingsPanel.focusDriverProperty` → `ConnectionPropertiesTable.showProperty`).
  - 알아보는 방법: 모델의 `SQLiteExtensionLoading.isLoadingDenied`(SWT와 같음). 드라이버는 이 오류를 일반 `SQLITE_ERROR`(코드 1)의 글 "not authorized"로만
    주고 따로 구별할 코드나 예외 형식이 없다. 그래서 문장이 `load_extension`을 부르고 글이 "not authorized"일 때만이다. 연결의 데이터 소스가
    `SQLiteDataSource`일 때만 본다. 켜진 상태에서 라이브러리를 찾지 못한 오류, 다른 SQLite 오류, 다른 DB의 오류에는 링크가 없다.
    모델의 `SQLiteExtensionLoadingException`은 연결 직후 SQL(초기화 쿼리)이 실패할 때만 나오고 쿼리 창 문장에는 쓰이지 않는다.
  - SWT와 다른 점: SWT 동작은 누르면 승인을 묻고 설정을 켠 뒤 스스로 다시 연결했다. 여기서는 아무것도 저절로 바꾸지 않는다. 사용자가 값을
    `true`로 바꾸고 Save하면 연결 편집의 기존 흐름대로 다시 연결할지 묻는다(`enable_load_extension`은 연결을 열 때 드라이버가 읽는 값이라 다시
    연결해야 적용된다. 다시 연결은 열린 트랜잭션을 먼저 묻는 기존 경로다). 다시 연결할 때 위 승인 대화상자가 그대로 묻는다.
  - 오류를 보이는 같은 길(`reportQueryResult`)을 F5 전체·선택 실행, Ctrl+Enter, 커서부터 실행이 함께 쓴다. SQL 터미널 탭은 글만 보이므로 링크가 없다.
  - Messages의 링크는 `QueryResultsView.ErrorAction`(이름과 동작)으로, 다른 오류도 같은 방법으로 링크를 줄 수 있다. 지금은 이 오류 하나뿐이다.
  - 확인(2026-12-15, 한국어·영어, scratch SQLite 파일): 꺼진 상태의 `load_extension` 오류는 F5 전체·선택, Ctrl+Enter 모두 링크가 붙고, 링크는
    연결 편집을 Driver Properties 탭의 `enable_load_extension` 줄을 고른 채 연다. 값을 `true`로 Save → 다시 연결 질문에 아니오 → 같은 오류(설정은
    다시 연결해야 적용). 다시 연결 → 승인 대화상자 → 허용 → 없는 라이브러리 오류는 링크 없음, 보통 문장은 그대로. 없는 테이블 오류(SQLite),
    PostgreSQL의 `load_extension`·없는 테이블 오류에는 링크 없음. 대화상자에서 Cancel하면 연결 설정은 그대로다.

## URL의 비밀번호 가리기

연결 URL에는 비밀번호가 들 수 있다. 사람이 보거나 기록에 남는 URL은 `DataSourceVariableResolver.maskUrl`을 지난다. 연결을 모르는 곳은
`ConnectionUrlMask.mask`를 쓴다. 규칙은 `ConnectionUrlMask` 한 곳에 있다.

- 쓰는 곳: 승인 창 두 개, 예약 실행의 작업 로그, 오류 "Invalid JDBC URL"과 연결의 디버그 로그(`JDBCDataSource`), 저장한 URL과 다르다는 경고
  (`GenericDataSource`), 닫히지 않은 문장의 경고(`QMMConnectionInfo`).
- 가리는 것: 주소 앞 로그인의 비밀번호, 이름이 비밀번호·토큰·키를 뜻하는 매개 변수, 변수가 URL에 넣은 비밀 값. H2의 매개 변수는 드라이버와 같은 규칙으로
  나눈다.
- 나머지(서버, 포트, 데이터베이스, 사용자, 다른 매개 변수)는 그대로 둔다. 틀린 URL에서 잘못을 찾을 수 있어야 한다.
- 비밀번호에 구분 글자가 그대로 있어 끝이 분명하지 않으면 더 넓게 가린다. 이때는 옆의 글도 `***`가 될 수 있다.
- 변수 없이 URL에 직접 적은 글은 비밀번호와 같아도 가리지 않는다. 가리면 그 자리의 글이 비밀번호라는 것을 알려 주게 된다.
- 가린 URL은 보이기만 한다. 연결, 지문, 비교에는 원래 URL을 쓴다.
- 가리다 오류가 나면 부르는 곳에 따라 다르다.
  - 로그와 오류 글(`maskUrlForLog`)에는 URL 자리에 `[URL not shown]`을 쓴다. 로그 한 줄이 연결의 성공을 정하지 않는다. 오류의 글에는 URL이 들어 있을 수
    있어 디버그 로그에 예외의 형식 이름만 남긴다.
  - 승인 창(`maskUrl`)은 오류를 그대로 내어 연결을 멈춘다. 무엇을 허용하는지 보일 수 없으면 허용할 수 없다. SQLite는 확장을 켠 연결만 이 길을 지난다.
- 드라이버가 스스로 만든 오류 글은 여기서 가리지 않는다.

## 여러 연결 끊기

SWT의 모두 끊기(`DataSourceDisconnectAllHandler`), 다른 연결 끊기(`…OtherHandler`), 프로젝트 끊기(`…ProjectHandler`), 폴더 끊기(`FolderDisconnectHandler`)를 옮겼다.

- 자리(2026-11-11부터, 앱 변경 #48): Object Explorer의 연결 메뉴. **연결 끊기** 아래에 **다른 연결 끊기**, **모두 연결 끊기**. 대상은 프로젝트의
  연결된 연결 모두(Object Explorer에 보이지 않는 것 포함)라 모두 끊기가 SWT의 프로젝트 끊기다. 끊을 연결이 없으면 메뉴가 꺼진다. 끊은 서버는
  **연결 끊기**처럼 Object Explorer에서 빠진다(SSMS).
- 전에는 Registered Servers 창의 메뉴(서버, 그룹, 빈 곳)에 있었다. 사용자 요청 "등록된 서버는 커넥션을 맺는 게 아니고 서버 정보만 등록해 놓는 것이다"에 따라
  그 창의 연결·끊기 메뉴를 모두 뺐다([swing-registered-servers.md](swing-registered-servers.md) "서버 정보만"). Object Explorer에는 그룹이 없어
  그룹 연결 끊기(SWT `FolderDisconnectHandler`)는 옮기지 않고 없앴다(문구 `disconnect_group`도 지움).
- 트랜잭션: SWT는 연결마다 물었다. Chromite는 끊을 연결 모두의 열린 트랜잭션을 **한 질문**으로 묻는다(`ExitTransactionCheck.confirmDisconnect(Component, Collection)`,
  끝낼 때 질문과 같은 찾기·끝내기, 끊긴 세션은 버리기, 답이 없는 세션은 먼저 버리기를 물음). 취소하면 아무 연결도 끊지 않는다. 연결·끊기 Job이 이미 있는 연결은 빼고 묻는다(하나 끊기와 같음).

## 무효화·다시 연결

SWT `DataSourceInvalidateHandler`(연결 메뉴 Invalidate/Reconnect)를 옮겼다. 연결을 끊지 않고 모든 세션(주, 메타데이터, 쿼리 창마다의 세션, 도구 세션)을
다시 연다. 쿼리 창과 Object Explorer는 그대로다. 기존 **다시 연결**은 끊은 뒤 연결하므로 쿼리 창의 세션이 닫히고 새로 열린다.

- 자리: Object Explorer 연결 메뉴의 **무효화/다시 연결**(다시 연결 아래). 연결되어 있지 않으면 연결한다.
- 범위: 다시 열기는 그 연결과 같은 네트워크 처리기(공유 SSH 터널)를 쓰는 연결까지 한다(`InvalidateJob.collectDependentDataSources`, 이를 위해 공개로 바꿈).
- 트랜잭션: 다시 열면 옛 JDBC 연결이 닫혀 열린 트랜잭션이 끝난다. 그래서 그 범위 모두의 열린 트랜잭션을 먼저 묻는다(`ExitTransactionCheck.confirmReconnect`).
  SWT도 `confirmInvalidate`에서 연결마다 `checkAndCloseActiveTransaction`을 물었다. 취소하면 아무것도 하지 않는다.
- 실행: 모델의 `InvalidateJob`(알림 처리기 `DefaultInvalidationFeedbackHandler`: 성공하면 "다시 연결" 정보 알림). 세션 하나라도 다시 열지 못하면
  실패 알림 대신 아래 연결 끊김 대화상자(다시 연결 실패 모양)를 띄운다(SWT와 같음).
- 모델 버그 고침(`InvalidateJob`): 다시 열기는 세 단계(닫기, 다시 열기, 뒤처리)로 하는데 결과를 마지막 단계만 셌다. 다시 열기(INVALIDATE)가 실패해도 뒤처리
  (AFTER_INVALIDATE)는 늘 성공하므로 "데이터 원본 연결을 다시 설정했습니다. 활성 연결 수: 3/3"이 뜨고 호출자도 성공으로 보았다(실행해 보고 찾음: 프록시를 끊은 PostgreSQL에서
  세 문맥 모두 "연결이 거부되었습니다"인데 3/3). 이제 단계마다 같은 자리(처리기·문맥)의 결과를 합쳐 한 단계라도 실패하면 실패로 센다. 같은 함수를 쓰는 연결 유지 핑의
  실패 횟수, 실행 복구의 다시 연결 알림, 사용자가 고른 다시 연결(`TransactionRecoveryGuard.reconnect`)도 이제 실패를 실패로 본다.
- 터널을 같이 쓰는 연결들을 동시에 다시 열 때(작업 1454): `InvalidateJob.invalidateDataSource`는 범위 안 연결의 잠금을 모두 잡고 시작한다. 전에는 자기 연결부터
  잡아서, 두 연결에서 한꺼번에 시작하면(연결 유지 핑, 오류 복구, 사용자의 명령) 서로 상대의 잠금을 기다려 둘 다 끝나지 않았고, 그 뒤의 다시 연결도 모두 멈췄다.
  이제 어느 쪽에서 시작해도 연결 ID 순서로 잡는다. 늦은 쪽은 기다린 연결을 건너뛰고, 나머지는 한 번 더 다시 연다(전부터 그렇다). 잠금을 잡는 도중 오류가 나면 잡은 것을 놓는다(전에는 남았다).
  묻고 다시 여는 순서는 그대로 누른 연결이 먼저다.

### 닫힌 세션을 다시 열 때 (2026-11-25, 앱 변경 #186)

수동 커밋 연결을 시험하다 서버에 "Metadata" 이름의 유휴 세션이 여럿 보였다(#170 전후 같음). 메타데이터 세션이 언제 열리고 몇 개이며 언제 닫히는지 확인했다.

**설계(바꾸지 않음).** 메타데이터 세션은 원격 인스턴스마다 하나다(`JDBCRemoteInstance.initializeMetaContext`, 연결 설정 "메타데이터 읽기에 별도 연결"이
"안 함"이거나 내장 드라이버면 주 세션을 같이 쓴다). 늘 자동 커밋으로 연다(`connect(monitor, true, …)`). SQL Server·MySQL·Oracle은 연결당 인스턴스가 하나라
메타데이터 세션도 하나다. PostgreSQL은 데이터베이스마다 인스턴스(`PostgreDatabase`, 세션 이름 `Metadata <DB>`)라서, 모든 데이터베이스 표시로 여러 DB를 열면 연
DB마다 주·메타데이터 세션 한 쌍이 생기고 연결을 끊을 때까지 둔다. 시험 VM에서 확인(서버 목록 `pg_stat_activity`·`sys.dm_exec_sessions`, 이 앱 세션만 클라이언트
이름 앞머리로 골라 봄):

| 동작 | PostgreSQL 17(수동 커밋) | SQL Server 2022(수동 커밋) |
|---|---|---|
| 연결 | 주 1, 메타데이터 1(자동 커밋), `idle` | 주 1, 메타데이터 1, `sleeping`, 열린 트랜잭션 0 |
| 쿼리 창 셋 열기 / 닫기 | 창마다 세션 하나 / 닫은 창의 세션만 닫힘 | 같음 |
| Invalidate/Reconnect(다른 일 없음) | 모든 세션이 새 pid, 수 같음 | 같음 |
| Reconnect, 연결 끊기 | 새 세션 / 이 앱 세션 0 | 같음 |

**결함(고침).** Invalidate/Reconnect는 모든 세션을 닫은 뒤(BEFORE_INVALIDATE) 하나씩 다시 연다(INVALIDATE, 세션마다 배타 잠금). 그 사이에 메타데이터를 읽으면
(탐색기, 자동 완성, 배경 작업) 읽는 쪽이 닫힌 세션을 `getConnection` → `connect(monitor)`로 스스로 다시 열었다. 이때 두 가지가 틀렸다.

1. `connect`는 세션이 닫혔는지를 잠금을 잡기 **전에** 보고, 잠금을 기다린 뒤에는 다시 보지 않았다. 무효화가 먼저 그 세션을 다시 열면 읽는 쪽이 하나를 더 열어
   덮어썼고, 덮인 JDBC 연결은 닫히지 않은 채 서버에 남았다(PostgreSQL에서 연결을 끊은 뒤에도 남음을 확인. 몇 분 뒤에는 없어졌는데 무엇이 닫았는지는 확인하지 못함).
   잠금은 50ms마다 다시 보는 방식이라 막 잠금을 놓았다 다시 잡는 무효화가 거의 늘 먼저다.
2. 읽는 쪽의 다시 열기는 그 세션의 설정이 아니라 연결의 기본값(커밋 방식, 격리 수준, 원본 없음)을 썼다. 메타데이터 세션이 수동 커밋 연결의 기본값으로 열려 첫
   읽기부터 트랜잭션을 쥐었고(PostgreSQL `idle in transaction`과 `backend_xmin`, SQL Server `open_transaction_count` 1), 이후 모든 메타데이터 읽기가 그 트랜잭션
   안에서 돌아 연결을 끊을 때까지 끝나지 않았다. 다시 열기가 실패한 뒤(서버가 잠시 내려감) 처음 읽을 때도 같았다.

**고치기 전 재현**(이 PC의 지연 프록시를 거친 연결, 수동 커밋): 연결·쿼리 창 하나 → 프록시 멈춤 → Invalidate/Reconnect → 메타데이터 세션으로 읽기 → 프록시 풀기.
PostgreSQL: `Metadata #10` 세션이 둘(하나 `idle`, 하나 `idle in transaction`, xmin 고정), 문맥의 메타데이터 연결은 자동 커밋 꺼짐. 다음 읽기도 같은 트랜잭션,
연결 끊기 뒤에도 `idle` 하나가 남음. SQL Server: `Metadata #13` 둘, 그중 하나 열린 트랜잭션 1, 메타데이터 연결 자동 커밋 꺼짐.

**고친 것**(`JDBCExecutionContext`, 공용 한 파일).

| 자리 | 바꾼 것 |
|---|---|
| `connect` | 배타 잠금을 잡은 뒤 다른 스레드가 그새 연 세션이 있으면 하나 더 열지 않고 돌아간다 |
| `getConnection(monitor, true)`의 다시 열기 | 무효화의 다시 열기(`invalidateContext`)와 같게 그 문맥의 커밋 방식·격리 수준·상태(`initFrom` = 자신)로 연다. 한 번도 연결되지 않은 문맥(커밋 방식을 모름)은 전처럼 기본값 |

둘 중 누가 먼저 열든 같은 설정의 세션 하나만 남는다. 읽는 쪽이 무효화 중인 세션을 기다리지 않고 스스로 여는 것은 그대로다(기다리게 하면 그동안의 요청이
오류가 됨, [cancel-busy-connection.md](cancel-busy-connection.md) "남은 것"의 "다른 길"). 바뀌는 것: 실패한 다시 열기 뒤나 무효화 중에 읽기가 다시 연 쿼리 창
세션은 연결의 기본 DB·스키마로 돌아가지 않고 쓰던 것을 지킨다(무효화가 다시 열 때와 같음).

**확인**(고친 빌드, 같은 방법):

- PostgreSQL: 프록시를 5초 멈춘 뒤 읽기 10/10 — 매번 메타데이터 세션 하나(`idle`, 트랜잭션 없음), 문맥의 메타데이터 연결은 자동 커밋, 무효화 작업이 남지 않음.
  20초 멈춤 10회는 다시 열기가 시간 초과(08001, 연결 끊김 대화상자)로 실패한 뒤 읽기가 메타데이터 세션을 다시 연 경우인데, 그때도 세션 하나·자동 커밋이었다.
- SQL Server: 20초 멈춘 뒤 읽기 6/6 — 매번 메타데이터 세션 하나(`sleeping`, 열린 트랜잭션 0), 자동 커밋.

## 연결 끊김·드라이버 오류 대화상자

SWT `DesktopUI.showDatabaseError`는 모델이 `showError`로 넘긴 오류의 종류(`DBExecUtils.discoverErrorType`)를 보고 따로 된 대화상자를 띄웠다. Swing은 모두 일반
오류 창이었다. `SwingPlatformUI.showError`가 일반 오류 창 전에 `DatabaseErrorDialogs.show`를 부른다.

| 오류 | 조건 | 대화상자 | 단추(기본은 마지막) |
|---|---|---|---|
| 드라이버 라이선스 | 원인 사슬에 `DBCDriverLicenseException` | "연결 오류: {드라이버}의 드라이버 라이선스가 활성화되어 있지 않습니다" + 오류 상세 | 확인 |
| 연결 끊김 | `CONNECTION_LOST`이고 연결이 열려 있음(연결 중 오류는 일반 오류 창) | 제목 "연결 끊김: {연결}", 원래 문구, 안내, 오류 상세(접힘)·복사 | **다시 연결** / 닫기 |
| 다시 연결 실패 | 무효화·다시 연결에서 세션을 다시 열지 못함 | 같은 제목, "다시 열지 못했습니다" | **연결 끊기** / **다시 시도** / 닫기 |
| 드라이버 클래스 없음 | `DRIVER_CLASS_MISSING`(연결 중 `ClassNotFoundException`) | "{드라이버}의 드라이버 클래스를 찾지 못했습니다 …" + 오류 상세 | **드라이버 편집** / 닫기 |

- 다시 연결과 다시 시도는 위 무효화·다시 연결로 가서 열린 트랜잭션을 먼저 묻는다. 연결 끊기는 `ConnectionCommands.disconnect`로 가서 같은 질문을 거친다.
- 기본 단추: 세션을 바꾸는 동작이라 닫기가 기본이다(사용자 규칙 "실행 확인의 기본 단추"). SWT는 다시 연결·끊기가 기본이었고 다시 연결 실패 창을 닫으면 끊었다.
  Chromite는 닫으면 아무것도 하지 않는다.
- 드라이버 편집은 Driver Manager의 편집 대화상자(`DriverEditorDialog.openEdit`)다.
- 연결 실패: 연결 Job의 상태(`GeneralUtils.makeExceptionStatus`)에는 데이터 원본을 가진 연결 예외(`DBCConnectException`)가 빠지고 그 원인만 남는다.
  그래서 오류만 보고는 드라이버 클래스 없음을 알 수 없다(SWT도 같아서 이 경우 일반 오류 창이었다, 실행해 보고 찾음). 연결 서비스(`SwingConnectionService`)가 연결을 함께 넘겨
  `DatabaseErrorDialogs.showConnectError`가 상태의 예외 사슬에서 `ClassNotFoundException`·`DBCDriverLicenseException`을 찾는다.
- 쿼리 창의 실행 오류는 이 경로를 지나지 않는다. Messages 탭에 쓰고, 끊긴 연결은 실행 복구와 그 알림이 맡는다([transactions.md](transactions.md) "오류 복구와 열린 트랜잭션").
  이 대화상자가 뜨는 곳은 모델이 `showError`를 부르는 곳이다: Object Explorer 읽기 오류, 연결 Job 오류, 데이터 전송·작업 오류 등.
- 드라이버 라이선스 오류를 만드는 코드(`new DBCDriverLicenseException`)는 지금 저장소에 없다(검색 0). 상용 드라이버 쪽에서 올 수 있어 SWT처럼 처리만 두었다.

## 끊긴 세션의 오류 분류 (2026-11-12, 앱 변경 #75)

연결 끊김(`DBPErrorAssistant.ErrorType.CONNECTION_LOST`)은 각 DB의 데이터 소스가 `discoverErrorType`에서 정한다. 기본(`JDBCDataSource`)은 SQLState
08000·08003·08006·08007·08S01과 소켓 오류다. 이 분류를 보고 실행 복구(`DBExecUtils.tryExecuteRecover`)가 다시 연결하고, 끊긴 세션 처리
(`TransactionRecoveryGuard`)와 연결 끊김 대화상자, 데이터 전송의 "결과를 모르는 문장" 판단([swing-data-transfer.md](swing-data-transfer.md) "연결이 끊긴 넣기")이 움직인다.

번들 DB에서 다른 세션이 내 세션을 끊었을 때 드라이버가 실제로 내는 오류(2026-11-12, 공용 시험 VM, 시험용 JDBC 프로그램이 자기 세션 id만 끊음):

| DB(끊는 문장) | 실행 중인 문장의 오류 | 쉬던 세션의 다음 문장·그 뒤 | 분류(전 → 후) |
|---|---|---|---|
| SQL Server 2022(`KILL`), mssql-jdbc 13.4 | **596 "Cannot continue the execution because the session is in the kill state"(S0001)**, 일괄 실행도 같음 | 08S01 "연결이 닫혔습니다" | 596: 일반 → **연결 끊김**. 08S01은 전부터 연결 끊김 |
| PostgreSQL 17(`pg_terminate_backend`), PgJDBC | 57P01 "terminating connection due to administrator command"(일괄 실행은 `BatchUpdateException` 57P01, 다음 예외 08006) | 57P01, 그 뒤 08003 | 전부터 연결 끊김(57P01은 `PostgreDataSource`) |
| MariaDB 11(`KILL CONNECTION`), MariaDB Connector/J 3.5 | 08000 "Socket error" | 08000 "Connection is closed" | 전부터 연결 끊김 |
| MySQL 8.4(`KILL CONNECTION`), Connector/J 9.7 | 08S01 "Communications link failure" | 08003 | 전부터 연결 끊김 |
| Oracle 26ai Free(`ALTER SYSTEM KILL SESSION … IMMEDIATE`), ojdbc11 23.2 | ORA-00028 "세션이 종료되었습니다"(`SQLRecoverableException`, SQLState 08006) | 08000(ORA-17410), 그 뒤 08003(ORA-17008) | 전부터 연결 끊김 |
| Altibase 7.3(`ALTER DATABASE mydb SESSION CLOSE`), Altibase JDBC | **4163 "The session has been closed by the server"(SQLState 08004)** | 08S01 "Communication link failure" | 4163: 일반 → **연결 끊김** |

- 고친 곳: `SQLServerDataSource.discoverErrorType`(`SQLServerConstants.EC_SESSION_KILLED`), `AltibaseDataSource.discoverErrorType`(`AltibaseConstants.EC_SESSION_CLOSED`).
  각 DB의 분류 자리에서 고쳤고 데이터 전송에 따로 둔 예외는 없다.
- SQL Server는 바깥 오류의 코드만 본다(`SQLState.getCodeFromException`, 2026-11-08 "로그인 오류가 아니면 `getNextException()` 사슬을 읽지 않음"과 같은 이유).
  596은 드라이버가 첫 예외로 준다. Altibase는 원인과 다음 예외 사슬을 모두 본다(`JDBCUtils.matchesSQLException`).
- SQLState 08004는 표준에서 "서버가 연결을 거부함"(연결할 때)이라 기본 분류에 넣지 않고 Altibase의 코드로만 정했다.
- 고치기 전에는 596이 일반 오류라 자동 복구가 없었다. 고친 뒤에는 다른 DB처럼 복구 경로를 탄다. 데이터 전송은 그 복구가 결과를 모르는 문장을 다시 보내지
  않게 함께 고쳤다(앞 링크). 쿼리 창·스크립트·저장의 복구도 같은 규칙으로 고쳤다: 다시 실행하는 것은 읽기만 하는 SELECT 하나뿐이다
  ([transactions.md](transactions.md) "연결이 끊긴 쿼리", 앱 변경 #86). 이것 없이 596만 분류하면 `KILL`된 SQL Server 배치가 다시 실행되어 앞 INSERT가
  두 번 들어갔다(확인함).

## 끝낼 때 실행 중인 작업

SWT는 끝낼 때 작업 관리자의 실행 중인 작업을 취소할지 물었다(`ApplicationWorkbenchAdvisor.cancelRunningTasks`). Swing은 묻지 않고 닫았고, 실행 중인 쿼리·내보내기는
플랫폼 종료가 끊었다.

- 순서(`MainFrame.requestExit`): 끝내기 질문(아래 절) → 저장 질문 → 도구 문서(디버거) → **실행 중인 작업** → 열린 트랜잭션 질문 → 닫기. 트랜잭션 질문보다 먼저인 이유: 문장이 멈춰야
  커밋·롤백을 할 수 있고, 멈춘 문장이 남긴 트랜잭션도 그 질문에 나온다.
- 대상(`RunningJobsCheck`): 실행 중이거나 곧 실행될(대기) Job 중 시스템 Job이 아닌 것(연결 감시, 자동 완성 분석 같은 내부 작업은 시스템 Job)과 현재 프로젝트
  작업 관리자의 실행 중인 작업. Job 이름으로 최대 10개를 보이고 나머지는 "…외 N개".
- 질문: "다음 작업이 아직 실행 중입니다 …" 단추 **기다린 뒤 끝내기** / **멈추고 끝내기** / **취소**. 기본 단추는 취소이고 취소하면 앱을 닫지 않으며 작업도 그대로 실행된다.
  - 기다린 뒤 끝내기: 진행 대화상자에서 모두 끝날 때까지 기다린 뒤 끝내기를 계속한다(그다음 트랜잭션 질문). 기다리는 중에 취소하면 앱을 닫지 않는다.
  - 멈추고 끝내기: Job을 취소하고(문장 취소) 작업 관리자의 작업도 취소한다. 멈출 때까지 최대 10초 기다린 뒤 끝내기를 계속한다.

## 끝내기 질문과 다시 묻지 않음

결정 D8, D9(2026-12-15). SWT는 끝낼 때 "Exit?"를 묻고(`confirm.exit`), 드라이버 파일을 받기 전과 시험한 연결을 저장할 때도 물었다. 세 질문에는
"다시 묻지 않음"이 있었다. Swing에는 끝내기 질문이 없었고, 드라이버 다운로드 질문에는 "다시 묻지 않음"이 없었다.

- 대상: **끝내기**와 **드라이버 다운로드** 질문. 트랜잭션 질문과 위험한 SQL 질문에는 "다시 묻지 않음"을 두지 않고, 기억한 답으로 건너뛰지도 않는다(D8).
- 시험한 연결 저장: Swing의 연결 대화상자 Test Connection은 늘 임시 데이터 소스로 시험하고 저장을 묻지 않는다(`ConnectionDialog.testConnection`).
  물을 질문이 없어 만들지 않았다.
- 키: SWT와 같은 설정 키 `com.seizia.chromite.core.confirm.exit`, `com.seizia.chromite.core.confirm.driver_download`(접두어는 모델의
  `ConfirmationConstants.CONFIRM_PREF_KEY_PREFIX`). 값은 SWT처럼 `always`·`never`이면 묻지 않고, 비었거나 `prompt`이면 묻는다(`ConfirmationAnswers`).
- 긍정 답만 기억한다: 상자를 켜고 **끝내기**·**다운로드**를 누를 때만 `always`를 쓴다. 상자를 켜고 취소하면 아무것도 쓰지 않는다. 기억한 "아니요"는
  끝내기나 다운로드를 말없이 막기 때문이다. SWT도 끝내기의 `never`를 `always`처럼 다뤘다.
- 끝내기 질문 "Chromite를 끝내시겠습니까?" 단추 **끝내기** / **취소**, 기본 단추와 Esc는 취소(SWT의 기본도 No). 처음에는 묻는다(SWT 기본값, D9).
- 순서: `requestExit`의 맨 처음. SWT도 편집기를 저장하기 전에 물었다. 취소하면 아무것도 바뀌지 않고, 그 뒤의 저장·디버거·실행 중인 작업·열린 트랜잭션 질문은
  여기서 기억한 답과 상관없이 그대로 묻는다. 끝내기 질문이 다른 질문을 대신하지 않으므로 두 번 묻는 일도 없다.
- 경로: 창 닫기 단추, File > Exit, macOS 끝내기(`ChromiteSwingApplication.requestQuit` → `WINDOW_CLOSING`)는 묻는다. 업데이트의 [지금 다시 시작]은 묻지 않는다
  (`UpdateUi.isRestartRequested`): 사용자가 업데이트 메뉴에서 이미 고른 일이다. 두 번째 인스턴스나 강제 끝내기 경로는 Swing에 없다.
- 드라이버 다운로드: 기억한 답은 "지금 다운로드하시겠습니까?" 질문만 건너뛴다. 라이선스 동의는 모델이 따로 묻고(`DriverDescriptor.acceptLicense`),
  다운로드 진행 대화상자는 그대로 보이며 취소할 수 있다. 예약 실행처럼 사람이 없는 실행은 전처럼 질문 전에 실패한다(`UnattendedRuns.refuseQuestion`).
- 되돌리기: Options > General > Confirmations의 "Confirm exit", "Confirm driver file downloads" 스위치. 켜면 `prompt`를 써서 다시 묻는다
  ([swing-options.md](swing-options.md) "General의 Confirmations").

## 스마트 커밋

자동 커밋 연결에서 쿼리 창의 문장이 데이터를 바꾸면 그 세션을 수동 커밋으로 바꿔, 변경을 아직 롤백할 수 있게 한다. 커밋·롤백 뒤에는 자동 커밋으로 돌아간다.
실행 엔진은 처리기의 `isSmartAutoCommit()`이 참일 때만 문장마다 이것을 하는데(`SQLQueryExecuteJob` → `DBExecUtils.checkSmartAutoCommit`), Swing 쿼리 창은 켜지 않아
연결 유형의 `smartCommit`이 저장만 되고 효과가 없었다(B-S16).

- 켜기: 연결의 설정 저장소에 `transaction.smart.commit`이 있으면 그 값, 없으면 연결 유형의 값(SWT `SQLEditor.isSmartAutoCommit`과 같음).
  화면은 Options > Connection Types의 트랜잭션 묶음 **스마트 커밋**, **커밋하거나 롤백한 뒤 자동 커밋으로 돌아가기**(앞 칸이 켜졌을 때만 켬). 모든 기본 유형은 꺼짐이다(업스트림 기본값).
- 바꾸는 판단: 자동 커밋이고 보낼 글의 어느 부분이든 데이터나 개체를 바꾸면(`SQLDialect.isTransactionModifyingQuery`, 아래 "바꾸는 글의 판단") 실행 전에
  수동 커밋으로 바꾼다. 수동 커밋으로 바꾸는 것은 잃을 것이 없다(`BEGIN`으로 연 트랜잭션은 그대로 이어지고, SQLite는 바꾸지 않는다. 아래 "SQLite의 BEGIN").
- 글이 실패하거나 취소되면: 남은 변경이 없을 때만 자동 커밋으로 되돌린다(아래 "실패하거나 취소된 글").
- 바뀐 뒤: 상태 줄은 수동 커밋과 열린 트랜잭션을 보이고(되돌아가면 자동 커밋. 상태 줄은 1초마다 쿼리 관리자가 본 커밋 방식을 보고 바뀌면 다시 읽는다.
  전에는 실행·창 바꾸기 때만 읽어, 실행 밖에서 바뀐 커밋 방식이 계속 옛 값으로 보였다), 유휴 알림·열린 트랜잭션 목록·끝내기 질문이 다른 수동 커밋 세션과 똑같이 그 트랜잭션을 본다.
- 되돌리기(`SmartCommit`): 쿼리 창 문장 전에 자동 커밋이었고 끝난 뒤 수동 커밋이면 그 세션을 기억한다. 쿼리 관리자 처리기가 그 세션의 커밋·롤백(Query 메뉴,
  상태 줄, 유휴 알림, 끝내기 질문 등)을 받으면 Job에서 자동 커밋으로 바꾼다. 다만 그 세션에 열린 트랜잭션이 있거나 실행 중이면
  바꾸지 않고 다음 커밋·롤백을 기다린다. 자동 커밋으로 바꾸면 JDBC가 열린 트랜잭션을 묻지 않고 커밋하기 때문이다(트랜잭션 안전 규칙).
  편집기에 친 `COMMIT`·`ROLLBACK`은 아래 "친 COMMIT과 ROLLBACK"이 되돌린다. 수동 커밋을 입력한 글이 정했으면 되돌리지 않는다("입력한 커밋 방식").
- 문장 전의 커밋 방식(`SmartCommit.isAutoCommit`)은 쿼리 관리자가 기록한 방식만 읽는다(2026-12-28, 작업 1052). `QMUtils.getTransactionState`가 주는 방식과 같은 값이지만,
  그것은 열린 트랜잭션의 문장을 최대 1,000개까지 다시 센다. 문장마다 물으면 수동 커밋의 긴 스크립트가 느려진다.
- 업스트림과 다른 점: 업스트림 `recoverSmartCommit`은 켜져 있으면 **모든** 커밋·롤백 뒤 자동 커밋으로 바꿔서, 처음부터 수동 커밋인 연결도 커밋 한 번에 자동 커밋이
  되었다. Chromite는 스마트 커밋이 바꾼 세션만 되돌린다. 결과 표 저장이 잠시 자동 커밋을 끄는 것도 스마트 커밋으로 보지 않는다.
- 연결별 값(연결 대화상자 Options > Settings)은 이 작업에서 더하지 않았다(그 화면은 [swing-options.md](swing-options.md)의 다른 작업이 맡는다). 저장된 연결별 값은 읽는다.

### 바꾸는 글의 판단 (2026-12-26, 작업 730)

원인: 방언의 판단이 글의 첫 낱말만 보았다. SQL Server `SELECT 1; DELETE …` 배치, PostgreSQL `SELECT … INTO t`와 고른 글 `SELECT 1; DELETE …`,
`EXPLAIN ANALYZE DELETE …`, MariaDB 실행 주석 안의 DELETE는 자동 커밋으로 남아 변경이 바로 커밋되었다. 거꾸로 `WITH … SELECT`와 `DECLARE …; SELECT`는
바꾸는 것이 없는데 수동 커밋으로 바뀌었다.

`AbstractSQLDialect.isTransactionModifyingQuery`가 서버가 실행할 글(`SQLUtils.getExecutedText`: 실행 주석을 연 글)을 `SQLChangeFinder`(model,
`model.sql.parser`)에 넘긴다.

- 문장의 첫 낱말이 바꾸는 말인지는 전과 같이 방언의 규칙(`isTransactionModifyingKeyword`)이 정한다. 새로 더한 것은 그 규칙을 글 안의 모든 문장에 쓰는 것이다.
- `COMMIT`, `END`, `ROLLBACK`은 바꾸는 문장이 아니다(작업 733). 트랜잭션을 끝낼 뿐인데 방언의 규칙은 바꾸는 말로 세어, 자동 커밋에서 치면 세션이 수동 커밋으로 바뀌었다.
- WITH는 목록 안과 뒤의 문장이, `EXPLAIN ANALYZE`는 설명하는 문장이, SELECT는 INTO 뒤의 대상이 정한다. 임시 테이블과 변수에 넣는 SELECT … INTO는 바꾸지 않는다.
  WITH의 문장 자리는 `SQLWithListReader`가 찾는다([swing-sql-exec-safety.md](swing-sql-exec-safety.md) "WITH 목록의 SEARCH·CYCLE 절").
- T-SQL은 구분자 없이 문장이 이어지므로 바꾸는 문장의 머리 낱말을 배치 어디서나 찾는다(조인 힌트 `MERGE JOIN`, 커서의 `FOR UPDATE`, `EXECUTE AS`는 뺌). 첫 낱말이
  DECLARE, PRINT, IF, WHILE, BEGIN 등이면 그 뒤가 정한다.
- 배치의 뒤쪽에 있는 CREATE·ALTER·DROP DATABASE와 FULLTEXT는 세지 않는다. 트랜잭션 안에서 실행할 수 없는 문장이라, 바꾸면 되던 배치가 오류 226으로 실패한다.
- 서버와 다르게 읽을 수 있는 토큰(백슬래시가 든 문자열 등)이 있으면 글에 바꾸는 낱말이 있는지로 정한다. 필요 없는 전환은 커밋 한 번으로 끝나지만 놓친 전환은 되돌릴 수 없다.

읽기의 증명(`SQLSelectProof`, [swing-sql-exec-safety.md](swing-sql-exec-safety.md) "읽기만 하는 글의 증명")을 거꾸로 쓰지 않는다. SET, SHOW, USE, PRINT에도 바뀌기
때문이다. 읽기 전용 판단(`SQLReadOnlyCheck`)은 model.sql에 있어 방언이 부를 수 없고, EXEC를 쓰기로 보지 않는 등 뜻이 다르다. 토큰을 읽는 법과 의심스러운
토큰의 판단만 `SQLSelectProof`와 함께 쓴다.

실제 서버에서 스마트 커밋을 켜고 실행한 뒤 롤백하고, 다른 연결로 다시 읽었다.

| DB | 글 | 전 | 후 |
|---|---|---|---|
| SQL Server | `SELECT 1; DELETE …`, `SELECT 1 DELETE …`, `SET NOCOUNT ON; DELETE …` | 자동 커밋, 커밋됨 | 수동 커밋, 롤백됨 |
| SQL Server | `SELECT 1; EXEC p`, `…; TRUNCATE`·`CREATE`·`DROP`, `SELECT 1; WITH … UPDATE`, `SELECT … INTO t` | 자동 커밋, 커밋됨 | 수동 커밋, 롤백됨 |
| SQL Server | `DECLARE …; SELECT`, `IF 1=1 SELECT`, `WITH … SELECT` | 수동 커밋 | 자동 커밋 그대로 |
| SQL Server | `SELECT 1; SELECT …`, `SET`, `USE`, `SELECT 'DELETE …'`, `SELECT … INTO #t` | 자동 커밋 그대로 | 같음 |
| PostgreSQL | `SELECT … INTO t`, 고른 글 `SELECT 1; DELETE …`, `EXPLAIN ANALYZE DELETE …` | 자동 커밋, 커밋됨 | 수동 커밋, 롤백됨 |
| PostgreSQL | `WITH x AS (DELETE … RETURNING id) SELECT …` | 수동 커밋, 롤백됨 | 같음 |
| PostgreSQL, Oracle, SQLite | `WITH … SELECT` | 수동 커밋 | 자동 커밋 그대로 |
| MariaDB | `/*!50000 DELETE … */`, `/*M! INSERT INTO t */ SELECT …` | 자동 커밋, 커밋됨 | 수동 커밋, 롤백됨 |

속도: 첫 낱말로 끝나거나 찾는 낱말이 글에 없으면 토큰을 만들지 않는다. 짧은 문장은 0.001~0.06 ms(처음 한 번 0.2 ms 아래)다. 1MB 글은 INSERT로 시작하면 0.5 ms, 문장
하나인 큰 조회는 3 ms, 토큰을 끝까지 읽어야 하는 글(여러 조회, WITH, 바꾸는 낱말이 든 긴 문자열)은 200~320 ms다(전 0.4~1.1 ms).

이 판단을 쓰는 곳:

- `DBExecUtils.checkSmartAutoCommit`: 부르는 곳은 `SQLQueryExecuteJob` 하나이고, 처리기가 스마트 커밋을 켤 때만이다(쿼리 창). 예약 쿼리와 스크립트 작업은 켜지 않아
  바뀌는 것이 없다.
- 쿼리 관리자가 문장을 기록할 때(`QMMStatementExecuteInfo`): 상태 줄의 "변경 있음"과 닫기 질문이 배치 뒤쪽의 변경도 세고, 읽기뿐인 WITH와 DECLARE 배치는 세지 않는다.
- Chromite Agent의 읽기 횟수(`AgentSql`)와 예약 실행 뒤 남은 변경의 판단(`SQLUncommittedChanges`)도 같은 답을 받는다.
- `@ai`의 "자동 커밋 끄기"(`AIUtils.disableAutoCommitIfNeeded`)는 파서의 문장 분류를 쓰며 이 판단과 관계없다. 결과 표 저장은 `DBCSmartTransactionManager`만 본다.

한계:

- SELECT가 부르는 함수가 바꾸는 것은 보지 않는다. Oracle 자율 트랜잭션처럼 스스로 커밋한 것은 롤백할 수 없다.
- 필요 없이 바뀌는 글: 테이블 변수에 넣는 T-SQL, 바꾸는 낱말이 든 PostgreSQL 태그 달린 달러 문자열·`E'…\'…'`와 MariaDB의 백슬래시 문자열, 서버가 버전 때문에 건너뛰는
  실행 주석, SQLite의 `SELECT …; DELETE …`(SQLite는 첫 문장만 실행한다).

### 실패하거나 취소된 글 (2026-12-26, 작업 730)

원인: 글이 실패하거나 취소되면 엔진이 늘 자동 커밋으로 되돌렸고, JDBC는 그때 열린 트랜잭션을 커밋한다. 그래서 `DECLARE …; DELETE …; WAITFOR …` 배치를 멈추면
이미 실행된 DELETE가 커밋되었고, 중간에 실패한 MariaDB 프로시저의 앞 변경도 커밋되었다.

이제 `DBExecUtils.returnToAutoCommit`이 서버에 묻고 정한다.

- 열린 트랜잭션이 있으면 수동 커밋으로 두고, 상태 줄이 열린 트랜잭션을 보인다. 사용자가 커밋하거나 롤백한다. 메뉴의 롤백 뒤에는 자동 커밋으로 돌아간다.
- 트랜잭션이 없거나 중단되었으면(PostgreSQL) 자동 커밋으로 돌아간다. 글이 수동 커밋을 스스로 정했으면 돌아가지 않는다("입력한 커밋 방식").
- 물을 수 없는 DB(SQLite 등)에서는 쿼리 관리자의 기록을 따르므로, 바꾸는 문장이 실패하면 수동 커밋으로 남는다.

INSERT·UPDATE·DELETE 하나뿐인 글도 묻는다. 실패한 문장 하나는 통째로 되돌려진다고 볼 수 없기 때문이다. 실제 서버에서 확인한 것:

| DB | 실패하거나 취소된 문장 하나 | 남는 것 |
|---|---|---|
| SQL Server | `INSERT INTO t EXEC p`(문자열 실행도 같음): 프로시저 안의 중복 키, 취소 | 프로시저가 다른 테이블에 넣은 행. 중복 키이면 t에 넣은 행도 |
| SQL Server | `INSERT INTO t VALUES …`: 트리거의 RAISERROR, `XACT_ABORT OFF`인 트리거 안의 중복 키나 취소 | 넣은 행과 트리거가 넣은 행. `SET NOCOUNT ON`이면 행 수도 오지 않아 오류만 보인다 |
| SQL Server | 중복 키, 트리거의 THROW | 없음. 중복 키 뒤에는 트랜잭션이 열려 있고 서버가 변경이 있다고 답한다 |
| SQLite | `ON CONFLICT FAIL` 제약, 트리거의 `RAISE(FAIL)` | 실패한 행 앞의 행 |
| MariaDB | 변경하는 함수를 부르는 INSERT의 중복 키 | 없음(InnoDB). MyISAM 테이블의 행은 남지만 이미 저장된 것이라 롤백할 수 없다 |
| PostgreSQL | 모든 오류 | 없음(트랜잭션 중단) |
| Oracle | 변경하는 함수를 부르는 INSERT의 중복 키 | 없음. 자율 트랜잭션이 저장한 것은 롤백할 수 없다 |

그래서 SQL Server·MariaDB·SQLite에서는 중복 키처럼 남은 것이 없는 실패 뒤에도 수동 커밋으로 남을 수 있다. 필요 없는 롤백 한 번이 말없이 저장된 행보다 낫다.

### SQLite의 BEGIN (2026-12-26, 작업 748)

원인: 방언의 판단이 `BEGIN`을 바꾸는 말로 세어 스마트 커밋이 먼저 수동 커밋으로 바꾸었다. SQLite 드라이버는 그때 스스로 `begin;`을 보내므로 사용자의 `BEGIN`이 "cannot start a transaction
within a transaction"으로 실패했고, 스크립트(F5)는 거기서 멈추었다. PostgreSQL, SQL Server, MariaDB는 겹친 시작을 받아들인다.

이제 번들 SQLite 드라이버에서는 `BEGIN`이 커밋 방식을 바꾸지 않는다(`SQLiteSQLDialect.isTransactionModifyingQuery`). `BEGIN`은 자동 커밋에서 사용자의 트랜잭션을 열고, 뒤의 변경은 그 안에서
실행된다. 스마트 커밋은 열린 트랜잭션이 있는 동안 수동 커밋으로 바꾸지 못하고(transactions.md "실패한 전환") 자동 커밋으로 남는데, 변경은 이미 롤백할 수 있으므로 잃는 것이 없다. 트랜잭션은 스마트 커밋이
꺼진 창과 똑같이 상태 줄·열린 트랜잭션 목록·유휴 알림·닫기 질문에 보이고, 친 `COMMIT`·`ROLLBACK`이나 메뉴로 끝난다. 끝난 뒤의 변경에는 스마트 커밋이 다시 수동 커밋으로 바꾼다.

SQLite는 어떤 오류(`INSERT OR ROLLBACK`의 제약 위반 등)에서 트랜잭션을 스스로 롤백한다. 자동 커밋에서 `BEGIN`으로 연 트랜잭션도 문장이 실패한 뒤 아직 있는지 물어(`isTransactionOpen`), 없으면
롤백으로 끝났다고 기록한다(`JDBCExecutionContext.readEndedTransaction`). 문장만 실패하는 보통의 오류에서는 트랜잭션이 그대로 열려 있다.

수동 커밋에서 친 `BEGIN`은 전과 같이 실패한다. 드라이버가 이미 트랜잭션을 열어 두었고, 앞뒤 문장은 그 트랜잭션에서 실행된다.

SQL Server, PostgreSQL, MariaDB의 `BEGIN`은 전과 같이 수동 커밋으로 바꾼다.

확인(실제 앱, 스마트 커밋을 켠 창, SQLite 고치기 전 → 뒤):

| 실행 | 고치기 전 | 고친 뒤 |
| --- | --- | --- |
| `BEGIN` | "cannot start a transaction within a transaction", 세션은 수동 커밋 | 성공, 자동 커밋, "열린 트랜잭션 (문장 1개)" |
| `BEGIN`; `UPDATE`; `COMMIT` / `ROLLBACK` 하나씩 | 첫 문장만 오류, 드라이버의 트랜잭션에서 저장 / 취소 | 저장 / 취소, 표시 없어짐 |
| `BEGIN; UPDATE; COMMIT; UPDATE` 스크립트(F5) | `BEGIN`에서 멈춤, 아무것도 실행하지 않음 | 끝까지 실행. 첫 `UPDATE`는 저장, 끝의 `UPDATE`는 스마트 커밋의 열린 트랜잭션 |
| `BEGIN`; `UPDATE` 뒤 창 닫기, 메뉴의 커밋·롤백 | 묻고 답대로 끝냄 | 같음 |
| `BEGIN`; `UPDATE`; `INSERT OR ROLLBACK` 실패 | (스마트 커밋을 끈 창) 트랜잭션이 없는데 열린 것으로 계속 보임 | 표시와 목록에서 없어짐 |

SQL Server, PostgreSQL, MariaDB에서 같은 순서의 결과는 고치기 전과 같다.

### 입력한 커밋 방식 (2026-12-28, 작업 1043)

원인: 스마트 커밋은 문장 앞뒤의 커밋 방식만 비교해서, 입력한 `SET autocommit = 0`이 바꾼 것도 자기가 바꾼 것으로 기억하고 다음 커밋·롤백 뒤에 자동 커밋으로
되돌렸다. 스마트 커밋이 이미 수동 커밋으로 바꾼 세션에서 같은 글을 치면 방식이 달라지지 않아, 사용자가 정한 것을 알 수도 없었다. 뒤의 문장은 사용자가 정한 것과 달리
자동 커밋에서 돌았다.

이제 세션의 문맥이 지금의 방식을 앱이 마지막으로 바꾼 뒤에 글이 정했는지 기억하고(`DBCTransactionManager.isManualCommitTyped`), 그런 수동 커밋은 스마트 커밋이 되돌리지 않는다.
커밋·롤백 뒤(`SmartCommit`)와 글이 실패한 뒤(`DBExecUtils.returnToAutoCommit`) 모두 그렇다.
공유 세션에서 스크립트 작업이 실행한 글도 같다(에이전트가 공유 세션에 보낸 방식 전환은 실행 전에 거절된다). 앱이 방식을 바꾸면(메뉴, 스마트 커밋) 지워진다. 그래서 자동 커밋으로 돌아온 뒤에는 스마트 커밋이 전과 같이 바꾸고 되돌린다.

- 방식을 정하는 글: `SET … AUTOCOMMIT`(MariaDB, MySQL, H2 등), SQL Server의 `SET IMPLICIT_TRANSACTIONS`·`SET ANSI_DEFAULTS`. 주석과 문자열 안의 글은 세지 않는다.
- 실패한 글도 센다. 배치에서 오류보다 앞선 SET은 실행되었을 수 있고, 수동 커밋으로 남는 쪽은 사용자가 커밋하지 않은 것을 확정하지 않는다.
- 한계: 글로만 판단하므로 `UPDATE t SET autocommit = 1`처럼 이름이 같은 열을 바꾸는 문장도 방식을 정한 것으로 본다. 세션은 커밋 뒤에도 수동 커밋으로 남고, 상태 줄이 그렇게 보인다.

스마트 커밋과 자동 커밋으로 돌아가기를 켠 창에서 확인한 것(MariaDB, SQL Server, H2):

| 순서 | 전 | 지금 |
|---|---|---|
| 수동 커밋을 입력, 변경, 커밋(메뉴 또는 입력) | 자동 커밋 | 수동 커밋 |
| 변경(스마트 커밋이 바꿈), 수동 커밋을 입력, 롤백 | 자동 커밋 | 수동 커밋 |
| 변경과 수동 커밋을 정하는 SET이 든 한 배치, 커밋(SQL Server) | 자동 커밋 | 수동 커밋 |
| 수동 커밋을 정하고 없는 테이블을 바꾸는 한 배치(SQL Server, 실패) | 자동 커밋 | 수동 커밋 |
| 변경, 커밋 | 자동 커밋 | 자동 커밋 |
| 수동 커밋을 입력, 롤백, 자동 커밋을 입력, 변경, 커밋 | 자동 커밋 | 자동 커밋 |
| 변경, 주석이나 문자열에만 든 SET, 커밋 | 자동 커밋 | 자동 커밋 |

### 친 COMMIT과 ROLLBACK (2026-12-26, 작업 733)

원인: 편집기에 친 `ROLLBACK`도 쿼리 관리자의 롤백으로 기록되지만, 그 기록은 실행 작업이 도는 동안 온다. 되돌리는 Job은 그 세션에서 작업이 도는 것을 보고 그만두었고
다시 부르는 것이 없어, 세션이 수동 커밋으로 남았다. 메뉴의 커밋·롤백은 실행 작업 밖이라 되돌아갔다.

이제 쿼리 창의 글이 끝날 때마다(`SmartCommit.afterStatement`, 실패한 글도) 스마트 커밋이 바꾼 세션이고 글에 `COMMIT`이나 `ROLLBACK`이 있거나 글이 `END`이면, 같은 작업 스레드에서 서버에
트랜잭션이 있는지 묻는다. **서버가 트랜잭션이 없다고 답할 때만** 자동 커밋으로 바꾼다. 물을 수 없는 DB(SQLite 등)는 쿼리 관리자의 기록이 "없음"일 때만 바꾼다.

글자로는 언제 물을지만 정하고, 끝났는지는 정하지 않는다. T-SQL은 구분자 없이 `UPDATE … COMMIT`이 이어지고, 저장점 롤백과 `COMMIT AND CHAIN`은 `ROLLBACK`·`COMMIT`으로 시작하지만
트랜잭션이 남으며, 실패한 `COMMIT`은 트랜잭션을 끝내기도(PostgreSQL, Oracle) 남기기도(SQLite) 하기 때문이다. 빈 트랜잭션이라는 답에도 바꾸지 않는다. `COMMIT AND CHAIN`이 연 것이기
때문이다.

실제 서버에서 스마트 커밋을 켜고 확인한 것(상태 줄과 두 번째 연결):

| 친 글(스마트 커밋이 수동 커밋으로 바꾼 뒤) | SQL Server | PostgreSQL | MariaDB | Oracle | SQLite |
|---|---|---|---|---|---|
| `ROLLBACK`, `COMMIT`, `COMMIT WORK`·`END` 등 그 DB가 받는 다른 꼴 | 자동 커밋 | 자동 커밋 | 자동 커밋 | 자동 커밋 | 자동 커밋 |
| 저장점으로 롤백 | 수동, 열림 | 수동, 열림 | 수동, 열림 | 수동, 열림 | 수동, 열림 |
| `COMMIT AND CHAIN` | 없는 문장 | 수동 | 수동, 열림 | 없는 문장 | 없는 문장 |
| 지연 제약으로 실패한 `COMMIT` | 없는 제약 | 자동 커밋(서버가 롤백) | 없는 제약 | 자동 커밋(서버가 롤백) | 수동, 열림 |
| 한 글로 보낸 `ROLLBACK; UPDATE …` | 수동, UPDATE가 열림 | 자동 커밋(아래 한계) | 드라이버가 거절 | 보낼 수 없음 | 첫 문장만 실행, 자동 커밋 |
| F5 `UPDATE; COMMIT; UPDATE` | 수동, 둘째가 열림 | 같음 | 같음 | 같음 | 같음 |

- 사용자가 수동 커밋으로 연 세션은 기억하지 않으므로 친 `COMMIT`·`ROLLBACK` 뒤에도 수동 커밋이다.
- 자동 커밋에서 친 `COMMIT`·`ROLLBACK`은 커밋 방식을 바꾸지 않는다. SQL Server와 SQLite는 끝낼 트랜잭션이 없다는 서버의 오류를 보인다.
- 스크립트(F5)에서는 `COMMIT` 바로 뒤에 자동 커밋으로 돌아가므로, 뒤의 조회는 트랜잭션을 열지 않고 뒤의 변경은 다시 수동 커밋으로 바꾼다. 한 배치로 가는 SQL Server는
  배치가 끝난 뒤에 묻는다.

한계:

- PostgreSQL에서 `ROLLBACK; UPDATE …`를 한 글로 고르고 보내면(Ctrl+Enter) 뒤의 UPDATE는 서버가 바로 커밋한다. 글 안의 ROLLBACK 뒤에는
  트랜잭션이 없고, 서버는 글의 끝에서 남은 문장을 커밋하기 때문이다. 사용자가 고른 수동 커밋에서도 같다.
  F5는 문장마다 보내므로 해당하지 않는다.
- SQL Server의 `UPDATE …; COMMIT; SELECT …` 배치는 수동 커밋으로 남는다. SELECT가 빈 트랜잭션을 새로 열기 때문이다. 다음 커밋이나 롤백 뒤에 돌아간다.
- 프로시저 안의 `COMMIT`은 글에 없으므로 묻지 않는다. 다음 커밋이나 롤백 뒤에 돌아간다.

## 트랜잭션 로그의 지난 트랜잭션

SWT 트랜잭션 로그의 "Show previous transactions"를 옮겼다(A-C4의 남은 것).

- 트랜잭션 로그 위쪽의 **지난 트랜잭션 보이기**. 켜면 그 세션의 최근 트랜잭션 20개(현재 것 포함)의 문장을 보이고, **트랜잭션** 열에 각 문장의 트랜잭션이
  어떻게 끝났는지 적는다: "커밋함 12:01:05", "롤백함 12:01:05", "열림".
- 문장 기준은 현재 트랜잭션 로그·상태 줄과 같다(`QMUtils.isUserStatement`: 메타데이터 읽기·내부 작업 제외). 자동 커밋으로 실행한 문장은 트랜잭션이 없어 넣지 않는다.
- 쿼리 관리자가 메모리에 둔 그 세션의 기록만 읽는다(`QMUtils.getRecentTransactionStatements`, 최근 문장 5000개까지). 다시 연결하거나 다시 시작하면 그 전 기록은 없다.
- 커밋 방식을 바꾸면 쿼리 관리자는 그때까지의 트랜잭션을 커밋으로 기록한다(JDBC도 수동 → 자동 전환에서 커밋한다). 그래서 "커밋함"으로 보인다.
- "모든 문장(메타데이터 포함) 보이기"는 옮기지 않았다.

## 절전

`connection.closeOnSleep`(macOS 기본 켬)이면 시스템이 잠들 때 연결을 닫고, 깨어나면 연결을 다시 초기화한다(`DataSourceMonitorJob`). Swing에는 절전 알림을
받는 곳이 없어 닫기 경로가 한 번도 돌지 않았고(A-S8), 깨어난 뒤 다시 초기화는 감시 간격이 20초를 넘으면 돌았다.

- 절전 알림: `ChromiteSwingApplication.installDesktopHandlers`가 JDK의 `SystemSleepListener`를 등록해 `OperationSystemState.toggleSleepMode`를 부른다(SWT
  `ApplicationWorkbenchAdvisor.systemSleepListener`와 같음). JDK는 이 알림을 macOS에서만 준다(`Desktop.Action.APP_EVENT_SYSTEM_SLEEP`). Windows·Linux에서는 깨어남만
  감시 간격으로 알아챈다. 감시 Job은 3초마다 돌므로 잠들기 전에 한 번 돌지 못하면 닫기는 일어나지 않는다(업스트림과 같은 한계).
- 트랜잭션 안전: 잠들기 직전에는 물을 수 없고 깨어난 직후에는 사용자가 자리에 없을 수 있다. 그래서 묻는 대신 **쓰는 중인 연결은 건너뛴다**(`DataSourceMonitorJob.isInUse`,
  유휴 연결 닫기와 같은 기준: 어느 세션이든 열린 트랜잭션, 실행 중인 문장·Job·작업, Chromite Agent 세션). 전에는 절전 닫기가 모든 연결을 끊었고(끊기가 롤백),
  깨어난 뒤 다시 초기화가 모든 세션을 다시 열었다(옛 연결을 닫으며 롤백). 깨어난 뒤 다시 초기화는 같은 터널을 쓰는 연결까지 본다.
- 건너뛴 연결의 세션이 절전 동안 끊겼으면 다음 문장이나 연결 유지 핑의 복구가 다시 연결 전에 묻는다([transactions.md](transactions.md) "오류 복구와 열린 트랜잭션",
  "끊긴 세션의 쿼리 창").

## 닫기 경로 전수 점검

세션을 닫거나 다시 여는 모든 경로를 검색으로 찾아(`disconnect(`, `DisconnectJob`, `invalidateContext`, `invalidateDataSource`, `reconnect(`, `closeConnection`,
`openIsolatedContext`의 닫기) 트랜잭션 질문을 거치는지 확인했다(2026-11-08).

| 경로 | 위치 | 열린 트랜잭션 처리 | 상태 |
|---|---|---|---|
| 연결 끊기(Object Explorer, Registered Servers) | `ConnectionCommands.disconnect` | `ExitTransactionCheck.confirmDisconnect` | 이미 있음(#97) |
| 다시 연결 | `ConnectionCommands.reconnect` → 끊기 | 같음 | 이미 있음 |
| 연결 삭제 | `ConnectionCommands.delete` → 끊기 | 같음 | 이미 있음 |
| 연결 편집 뒤 다시 연결 | `ConnectionDialog` → `ConnectionCommands.reconnect` | 같음 | 이미 있음 |
| 모두·다른·그룹 연결 끊기 | `ConnectionCommands.disconnect(Component, Collection)` | 한 질문(`confirmDisconnect(Component, Collection)`) | 이번에 더함 |
| 무효화·다시 연결, 연결 끊김 대화상자의 다시 연결·다시 시도 | `ConnectionCommands.invalidate` | `confirmReconnect`(같은 터널의 연결 포함) | 이번에 더함 |
| 연결 끊김 대화상자의 연결 끊기 | `ConnectionCommands.disconnect` | `confirmDisconnect` | 이번에 더함 |
| 쿼리 창 닫기, DB 인스턴스 바꾸기, 연결 변경(연결 콤보는 2026-11-12에 없어지고 같은 날 명시적인 연결 변경 명령이 생김, [swing-frontend.md](swing-frontend.md) "쿼리 창의 연결 변경") | `SqlEditorPanel` | `ExitTransactionCheck.confirmEndSession` | 이미 있음 |
| Chromite 끝내기(창 닫기, File > Exit, 업데이트 다시 시작, macOS 끝내기) | `MainFrame.requestExit` | 끝내기 질문(기억한 답이 있거나 업데이트 다시 시작이면 건너뜀)과 실행 중인 작업 질문 뒤 `ExitTransactionCheck.confirm`. 그 뒤 플랫폼 종료(`DataSourceRegistry.closeConnections`)는 질문으로 끝난 뒤라 남은 트랜잭션이 없다 | 작업 질문을 이번에 더함 |
| 유휴 연결 닫기 | `DataSourceMonitorJob.endIdleConnection` | 쓰는 중이면 닫지 않음, 끊기 직전 다시 확인 | 이미 있음(`isInUse`로 뺌) |
| 유휴 트랜잭션 자동 롤백 | `EndIdleTransactionsJob` | 연결에서 사용자가 켰을 때만, 뒤에 알림(규칙의 예외) | 이미 있음 |
| 절전 때 연결 닫기 | `DataSourceMonitorJob.closeAllConnections` | 쓰는 중이면 건너뜀 | **고침**(전에는 묻지 않고 모두 끊음) |
| 깨어난 뒤 다시 초기화 | `DataSourceMonitorJob.invalidateSleptConnections` | 쓰는 중이면 건너뜀(같은 터널 포함) | **고침**(전에는 묻지 않고 모든 세션을 다시 엶) |
| 실행 복구(끊긴 연결, 중단된 트랜잭션), 연결 유지 핑 | `DBExecUtils.tryExecuteRecover`, `KeepAlivePingJob` | `TransactionRecoveryGuard`(멈추고 알림, 사용자가 고른 다시 연결) | 이미 있음 |
| 끊긴 격리 세션 다시 열기 | `TransactionRecoveryGuard.reopenLostSession` | 확인으로 끊긴 것이 확인된 세션만 | 이미 있음 |
| 무효화 뒤 모두 실패하면 끊기 | `InvalidateJob`(`disconnectOnFailure`) | 그 호출자가 먼저 거름(핑: `holdReconnect`, 깨어남: `isInUse`). 이때는 세션이 이미 닫혀 있다 | 해당 없음 |
| Chromite Agent `disconnect` 도구 | `ConnectionTools.disconnect` | 실행기의 `AIToolTransactionGuard`(커밋 / 롤백 / 취소, [ai-agent.md](ai-agent.md) "트랜잭션 안전") | 이미 있음 |
| Activity Monitor 창 닫기 | `AdminConnection.close` | 자기 격리 세션은 늘 자동 커밋이라 잃을 것이 없음(`keepAutoCommit`) | 해당 없음 |
| 연결 시험, 연결 실패 뒤 정리 | `ConnectionTestJob`, `ConnectJob` | 사용자 세션이 아님(임시 연결, 막 연 연결) | 해당 없음 |
| 탐색기 새로 고침의 다시 연결 | `DataSourceDescriptor.refreshObject` | JDBC 데이터 소스는 `DBPRefreshableObject`라 다시 연결하지 않음. JDBC가 아닌 소스는 연결에 쓰이지 않음(아래 "새로 고침의 다시 연결 갈래") | 해당 없음 |
| 연결 새로 고침(연결·Databases 폴더의 Refresh, DDL 뒤 연결 전체 새로 고침) | 각 엔진의 `refreshObject` | PostgreSQL(과 이를 잇는 엔진)은 모든 세션을 닫고 다시 열었다(2026-11-08 점검에서 빠짐, 위 줄이 JDBC 데이터 소스 안쪽을 보지 않았다). 이제 세션을 닫지 않는다(아래 "연결 새로 고침과 세션") | **고침**(2026-11-13, #109) |
| 실행 전 다시 검증 | `SQLQueryExecuteJob`(`isInvalidateBeforeExecute`) | Swing은 켜지 않음(기본 `false`) | 해당 없음 |
| 결과 저장의 다시 열기 | `AbstractCommandContext.saveChanges` | 연결이 없을 때만 다시 엶(잃을 것 없음) | 해당 없음 |
| 프로젝트 닫기·삭제 | `BaseProjectImpl` → `DataSourceRegistry.dispose` | Swing에 프로젝트를 닫는 명령이 없음 | 해당 없음 |

## 연결 새로 고침과 세션 (2026-11-13, 앱 변경 #109)

### 문제

PostgreSQL 연결을 새로 고치면 그 연결의 세션이 모두 닫혔다. 새로 고침에 이르는 길은 Object Explorer의 연결 노드와 Databases 폴더의 Refresh(F5),
쿼리 창 DDL 뒤 연결 전체 새로 고침(`SqlMetadataRefresh`: `CREATE DATABASE`, `DROP DATABASE`, 갈래를 모르는 개체의 DDL, 예: `DROP TYPE`·`DROP DOMAIN`·
`DROP EXTENSION`·`CREATE ROLE`·`DROP ROLE`)이다. 데이터베이스·스키마·Tables 폴더의 Refresh는 세션을 닫지 않았다.

확인(2026-11-13, 고치기 전 빌드 `8b161d5e46`, PostgreSQL 17, 창 A·B, 서버는 Chromite가 갖지 않은 따로 연 JDBC 세션에서 `pg_stat_activity`와 행으로 봄):

| 경우 | 닫힌 것 | 잃은 것 | 앱이 한 말 |
|---|---|---|---|
| B 수동 커밋 + `INSERT`, A에서 연결 Refresh | 주·메타데이터·A·B 세션(서버 pid 모두 바뀜) | B의 행(조용한 롤백), search_path, `SET work_mem`, 임시 테이블, B의 수동 커밋 방식(다시 열린 세션은 자동 커밋) | 아무것도 묻지 않음. B의 상태 줄에서 커밋 방식·열린 트랜잭션 칸이 비고 "쿼리를 실행했습니다"는 그대로. 끊기 질문 목록 비어 있음 |
| B 자동 커밋 + `BEGIN` + `INSERT`, 같은 Refresh | 같음 | B의 행 | 같음. 뒤에 B에서 `COMMIT`하면 새 세션에서 "쿼리를 실행했습니다"(없는 트랜잭션을 커밋한 것처럼 보임), 행 없음 |
| A의 `CREATE DATABASE`, 그 뒤 `DROP DATABASE` | 첫 번째: 모든 세션. B가 다시 열린 뒤 두 번째: B는 목록 밖 인스턴스라 닫히지 않음 | B의 행. B가 다시 열린 세션에서 친 `INSERT`는 자동 커밋으로 바로 커밋됨(사용자는 수동 커밋으로 알고 있음) | 묻지 않음 |
| A의 `DROP TYPE`(갈래 OTHER) | 모든 세션 | B의 행 | 묻지 않음 |
| Databases 폴더 Refresh | 모든 세션 | B의 행 | 묻지 않음 |
| 데이터베이스·스키마·Tables 폴더 Refresh | 없음 | 없음 | 트랜잭션 그대로 |
| B에서 `pg_sleep(8)` 실행 중 A에서 Refresh | B의 세션을 닫고 새 세션을 바로 다시 엶. 서버의 옛 백엔드는 문장 끝까지 돎 | — | 묻지 않음 |

원인: `PostgreDataSource.refreshObject`(upstream, 2018년 `#3893`부터)가 `shutdown`으로 모든 데이터베이스 인스턴스의 문맥을 닫고(`JDBCRemoteInstance.shutdown`,
닫기 전에 `JDBCDataSource.closeConnection`이 `rollback`) `initializeRemoteInstance`로 데이터베이스 객체(인스턴스)를 새로 만들었다. 쿼리 창의 문맥은
옛 인스턴스에 남는다. 그 문맥은 다음에 쓰일 때 `JDBCExecutionContext.getConnection`이 스스로 다시 연결해(`connect`, `initFrom` 없이) 옛 인스턴스의 목록에
들어간다. 창의 기본 DB 읽기 작업(`SqlEditorPanel` → `ContextDefaultObjectsReader` → 옛 `PostgreDatabase.getSchemas` → `checkInstanceConnection`)은 옛 인스턴스에
주·메타데이터 세션 한 쌍을 새로 연다. 데이터 소스의 인스턴스 목록에 없는 이 세션들은:

- 연결 끊기가 닫지 않는다(`JDBCDataSource.shutdown`은 목록의 인스턴스만 닫음). 앱을 끝낼 때 닫힌다.
- 끊기·끝내기 질문, 열린 트랜잭션 목록, 상태 줄 세션 수가 보지 못한다(모두 `getAvailableInstances`를 셈).
- 쿼리 관리자도 다시 열린 연결을 모른다. Refresh 뒤 B에서 수동 커밋으로 `INSERT`하면 서버는 `idle in transaction`(행 잠금 3개)인데 B의 상태 줄과
  끊기 질문은 열린 트랜잭션이 없다고 보고, 끊은 뒤에도 그 트랜잭션이 잠금을 쥔 채 서버에 남았다(B 창은 문맥이 없어 롤백도 할 수 없음).
- 쌓임: 첫 Refresh가 옛 인스턴스 하나와 그 위의 세션 한 쌍을 남긴다. 창들은 그 옛 인스턴스에 묶여 다음 Refresh에서는 닫히지 않으므로, Refresh 다섯 번
  뒤 끊기 후 남은 세션은 4개(옛 주·메타데이터 한 쌍, A·B 창)였다. Refresh 뒤 창을 닫아도 옛 주·메타데이터 한 쌍은 남았다.

다른 번들 엔진의 연결 새로 고침(`refreshObject`)은 세션을 닫지 않는다(코드와 실행으로 확인, 위와 같은 경우 1a: B의 세션 id와 커밋하지 않은 행이 Refresh 뒤에도 그대로,
롤백 뒤 0행):

| 엔진 | `refreshObject` | 하는 일 | 실행 확인 |
|---|---|---|---|
| SQL Server | `SQLServerDataSource.java:616` | 캐시 비우기 | SPID 60, `open_transaction_count` 1 그대로 |
| MySQL | `MySQLDataSource.java:471` | 캐시 비우기, `initialize` | 연결 id 4643, `innodb_trx` RUNNING 그대로 |
| MariaDB | 같은 클래스 | 같음 | 연결 id 9685, `innodb_trx` RUNNING 그대로 |
| Oracle | `OracleDataSource.java:651` | 캐시 비우기, `initialize` | SID 176 그대로 |
| Altibase(Generic 기반) | `AltibaseDataSource.java:181`, `GenericDataSource.java:625` | 캐시 비우기, `initialize` | SESSION_ID 5 그대로 |
| DB2, Cubrid, Dameng, Denodo, Exasol, IoTDB, Mimer | 각 `*DataSource.refreshObject` | `shutdown`·`close`·`reconnect` 없음(코드만 읽음) | 번들 시험 서버 없음 |
| PostgreSQL을 잇는 엔진(Greenplum, Kingbase, GaussDB 등) | `PostgreDataSource.refreshObject`를 물려받음 | 이 고침이 함께 적용됨 | 시험 서버 없음 |
| JDBC가 아닌 데이터 소스 | `DataSourceDescriptor.refreshObject` → `reconnect` | `DBPRefreshableObject`가 아니면 다시 연결 | 닿는 데이터 소스 없음(아래 "새로 고침의 다시 연결 갈래", 2026-11-15 #111) |

### 새로 고침의 다시 연결 갈래 (2026-11-15, 앱 변경 #111)

`DataSourceDescriptor.refreshObject`(registry, 818행)는 데이터 소스가 `DBPRefreshableObject`가 아니면 `reconnect`로 다시 연결한다. 이 갈래에 닿는
데이터 소스가 있는지 코드로 찾았다(실행할 수 있는 경우가 없어 실행 확인은 없음).

- `DBPDataSource`를 구현하는 클래스는 `AbstractDataSource`(model) 아래 둘뿐이다: `JDBCDataSource`(model.jdbc, `DBPRefreshableObject` 구현, 84행)와
  `AbstractSimpleDataSource`. 그 밖의 구현은 SQL 의미 분석의 가짜 객체(`SQLQueryConnectionDummyContext.DummyDbObject`)라 연결에 쓰이지 않는다.
- `plugin.xml`에 등록된 데이터 소스 제공자는 `StreamDataSourceProvider`(data.transfer) 하나를 빼고 모두 `JDBCDataSourceProvider<DATASOURCE extends JDBCDataSource>`를
  잇는다(Cloudflare D1은 `SQLiteDataSourceProvider`). 그래서 연결이 만드는 데이터 소스는 컴파일할 때부터 `JDBCDataSource`다. SQLite·H2·DuckDB도 Generic이라 같다.
- `AbstractSimpleDataSource`를 잇는 유일한 클래스 `StreamDataSource`(파일 가져오기)는 `StreamDataSourceContainer`에 붙고 `DataSourceDescriptor`에 붙지 않는다.
  `MissingDataSourceProvider`(드라이버가 없는 연결)는 `openDataSource`가 예외라 연결되지 않는다.
- 연결이 끊긴 컨테이너(데이터 소스 null)는 `instanceof`가 거짓이라 `reconnect` 갈래로 가지만, 이 함수를 부르는 유일한 탐색기 경로
  `DBNDatabaseNode.refreshNode`(367행)가 데이터 소스가 null이면 `refreshObject`를 부르지 않는다. 끊긴 연결에는 세션도 트랜잭션도 없다.

결론: 사용자 세션(수동 커밋 쿼리 창, 임시 개체)을 가진 데이터 소스는 이 갈래에 닿지 않는다. 코드는 바꾸지 않았다. 앞으로 JDBC가 아닌 데이터 소스
제공자를 더하면 그 새로 고침이 세션을 닫지 않는지 이 절을 다시 본다.

### 바꾼 것: 새로 고침은 세션을 닫지 않는다

`PostgreDataSource.refreshObject`는 이제 서버를 다시 읽기만 한다(`reloadDatabases`).

- 데이터베이스 목록을 연결할 때와 같은 질의로 다시 읽는다(`loadAvailableDatabases`, 목록을 읽지 않는 설정이면 연결 설정의 데이터베이스 하나).
- 세션이 있는 데이터베이스(`isInstanceConnected` 또는 문맥이 하나라도 있음)는 **같은 객체**를 둔다. 그 세션들(주, 메타데이터, 쿼리 창, 도구)은 열린 채이고
  트랜잭션, search_path, 임시 테이블, 커밋 방식이 남는다. 그 데이터베이스의 정보와 캐시는 `PostgreDatabase.refreshObject`로 다시 읽는다
  (데이터베이스 노드의 Refresh와 같은 일: 정보, 스키마·역할·확장 등 캐시 비우기, 데이터 형식 다시 읽기).
- 세션이 없는 데이터베이스는 방금 읽은 객체로 바꾼다(전과 같음). 새로 생긴 데이터베이스는 목록에 들어오고, 세션 없이 사라진 데이터베이스는 빠진다.
- 목록에서 사라졌지만 세션이 있는 데이터베이스(필터로 뺐거나 접속이 막힌 데이터베이스)는 다음 연결까지 목록에 남는다. 닫으면 그 세션의 트랜잭션이 끝나고,
  쿼리 창이 그 문맥을 목록 밖에서 다시 열기 때문이다. 연결을 끊을 때 다른 세션과 같이 질문을 거쳐 닫힌다. 서버에서 지운 데이터베이스는 바로 빠지고, 세션은 같은 질문을 거쳐 닫힌다
  (2027-01-02, 작업 1432, [navigator-refresh-dropped-object.md](navigator-refresh-dropped-object.md) "PostgreSQL의 데이터베이스").
- 작업 중인 데이터베이스(`activeDatabaseName`)는 아직 목록에 있으면 그대로 둔다. 전에는 연결 설정의 데이터베이스로 돌아갔다(세션을 새로 열었으므로).
- 설정 캐시를 비우고 다시 읽고, 서버 정보(`initialize`: 버전, 데이터 소스 정보, 기본 데이터베이스의 데이터 형식)를 다시 읽는 것은 전과 같다.
- 목록을 읽다가 실패하면(서버가 응답하지 않음) 아무것도 바꾸지 않는다. 전에는 세션을 다 닫은 뒤에 실패해 빈 연결이 남았다.
- 죽은 세션은 새로 고침이 고치지 않는다. 메타데이터 세션이 끊겼으면 새로 고침이 오류를 내고, 실행 복구(`DBExecUtils.tryExecuteRecover`,
  `TransactionRecoveryGuard`)가 다시 연결 전에 묻는다. 세션을 새로 여는 것은 **무효화/다시 연결**이 한다.

고른 이유: 세션을 닫지 않으면 물을 것이 없고(묻지 않는 롤백이 생기지 않음), 옛 인스턴스가 생기지 않아 남는 세션도 생길 수 없다. 묻는 쪽(새로 고침 전에
커밋/롤백/취소를 묻고 DDL 뒤 새로 고침은 미루기)은 새로 고침 때마다 세션 상태(search_path, 임시 테이블, 커밋 방식)를 잃는 것을 그대로 두고, 남는 세션은
따로 고쳐야 한다. upstream이 닫았던 이유는 데이터베이스 객체를 새로 만들기 때문이었다(2018년 "database list refresh fix"). 목록만 다시 읽으면 되므로 객체를
두어도 된다. 고친 곳은 `PostgreDataSource` 하나이고 새로 고침 호출자(`ObjectExplorerPanel`, `SqlMetadataRefresh`)는 바꾸지 않았다.

- 세션이 있는 데이터베이스를 다시 읽는 것(`PostgreDatabase.refreshObject`)과 설정 미리 읽기는 새로 고침 상태(`isConnectionRefreshing`)가 끝난 뒤에 한다.
  그 상태에서는 `DBUtils.getDefaultContext`가 메타데이터 세션을 주지 않아 데이터 형식 읽기가 "Default context not found"로 실패했다(첫 빌드에서 실행해 보고 찾음).
  upstream의 설정 미리 읽기도 같은 이유로 새로 고침 때는 늘 조용히 실패했다.

### 확인 (2026-11-13, 고친 빌드)

같은 스크립트, 같은 서버 관찰. 서버의 pid는 처음 연결한 것 그대로였다(주 56877, 메타데이터 56878, A 56880, B 56881).

| 경우 | 결과 |
|---|---|
| B 수동 커밋 + `INSERT`, 연결 Refresh | B는 같은 pid, `idle in transaction`(잠금 3), 상태 줄·끊기 질문 목록 그대로. B 안에서 search_path `chr_pg_refresh_s, public`, `work_mem` 7MB, 임시 테이블, 자기 행 1이 보임. 커밋 → 서버에 행 1 |
| `BEGIN` + `INSERT`, Refresh, `COMMIT` | 행 3이 커밋됨 |
| `CREATE DATABASE` / `DROP DATABASE` / `DROP TYPE` / 노드 4가지 Refresh | 세션 4개 그대로, B의 트랜잭션 그대로(25초), 롤백하니 행 10 없음. DB 콤보 `public`(객체) |
| 다른 세션이 만든 DB·형식·테이블 | Refresh 뒤 Databases 폴더에 `chr_pg_refresh_z`가 보이고 지운 뒤 빠짐, 모델 목록에 `chr_pg_refresh_y`, 형식 `chr_pg_refresh_ty2`가 형식 캐시에 들어옴(전에는 없음), 새 테이블이 Tables에 보이고 지운 뒤 빠짐 |
| B에서 `pg_sleep(8)` 중 Refresh | B의 백엔드 그대로 끝까지 실행, 새 세션 없음 |
| Refresh 다섯 번 뒤 B의 `INSERT`, 끊기 | 질문에 "PG (B.sql)". 취소 → 그대로, 롤백 → 끊김, 서버에 내 세션 0, 행 없음 |
| Refresh 뒤 창 둘을 닫고 끊기 | 창을 닫으면 그 세션이 닫히고(주·메타데이터만 남음), 끊은 뒤 0 |
| 다시 연결 뒤, `CREATE DATABASE`·`DROP DATABASE` 뒤 #89·#108 | PostgreSQL: `CREATE TABLE chr_pg_refresh_s.t2`의 대상은 그 스키마, search_path를 바꾸고 만든 뒤 콤보 `chr_pg_refresh_s`(객체), 다시 연결 뒤 `public`. SQL Server: `USE chr_pg_refresh; CREATE TABLE dbo.…; SELECT DB_NAME()` 뒤 콤보 `chr_pg_refresh`(객체), `dbo.t`의 대상은 `dbo` 스키마, `CREATE DATABASE`·`DROP DATABASE` 뒤에도 콤보 그대로 |

확인하지 못한 것: Chromite Agent 세션, 실행 중인 데이터 전송·예약 작업, 디버거(모두 데이터베이스 인스턴스의 문맥이라 같은 경로로 남는다고 코드로만 봄),
결과를 가져오는 중인 커서, 목록을 읽지 않는 설정(데이터베이스 하나)과 목록에서 사라졌지만 세션이 있는 데이터베이스(코드로만 봄), PostgreSQL을 잇는 엔진.

## 열다가 실패한 연결 (2026-12-27, 작업 790)

- 증상: 연결에 실패했다고 나오는데 서버에는 세션이 남았다. 다시 시도할 때마다 하나씩 늘었다.
- 원인: `JDBCDataSource.openConnection`이 드라이버가 연결을 연 뒤에 실패하면 그 연결을 닫지 않았다.
  - 읽기 전용 연결에서 드라이버가 `setReadOnly(true)`를 거절할 때
  - 연결 열기 시간 초과(`connection.open.timeout`): 여는 작업은 계속 돌고, 드라이버가 나중에 연 연결은 아무도 쓰지도 닫지도 않았다.
- 고친 것: 메서드가 연결을 돌려주지 못하고 끝나면 어떤 오류든 `JDBCConnectionOpener.discard`를 부른다. 이미 열린 연결은 바로 닫고, 아직 여는 중이면
  열린 뒤 여는 작업이 닫는다. 보이는 오류는 전과 같다.

| 경우(MariaDB, 실제 드라이버를 감싸 거절·지연) | 전: 서버에 남은 세션 | 후 |
|---|---|---|
| 읽기 전용 거절 | 1 | 0 |
| 읽기 전용 거절, 시간 초과 설정 있음 | 1 | 0 |
| 시간 초과 뒤에 열림 | 1 | 0 |
| 성공한 연결(시간 초과 설정 있음·없음), 연결 끊기 전 / 뒤 | 2 / 0 | 2 / 0 |

연 뒤에 데이터 소스가 하는 확인(작업 793):

- MariaDB: 드라이버가 연 연결로 `SELECT 1`을 보내 암호가 만료됐는지 본다(`MySQLDataSource.openConnection`). 그 문장이 실패하면 연결을 닫지 않아, 실패할 때와
  암호를 바꾸거나 `serverTimezone`을 넣고 다시 열 때 하나씩 남았다. 이제 확인이 어떤 오류로 끝나든 다시 열기 전에 닫는다.
- HANA(`HANADataSource.openConnection`): 라이선스를 바꾼 뒤 새 연결을 열 때와 확인 중 `SQLException`이 아닌 예외에서 남았다. 이제 메서드가 돌려주지 않는 연결은 언제나
  닫는다. 라이선스를 바꾸지 않으면(취소, 실패) 전과 같이 처음 연결을 그대로 돌려준다. HANA 서버가 없어 코드로만 확인했다.
- PostgreSQL은 연 뒤에 실패할 수 있는 일이 `setClientInfo`뿐이고 그 오류는 무시하므로 남지 않는다(코드 읽기).

| 경우(MariaDB 11.8) | 전: 서버에 남은 세션 | 후 |
|---|---|---|
| 만료된 계정, 암호 창 취소 | 1 | 0 |
| 만료된 계정, 암호 바꾸기 실패 | 1 | 0 |
| 만료된 계정, 암호를 바꾸고 연결, 연결 끊기 전 / 뒤 | 3 / 1 | 2 / 0 |
| 확인이 다른 오류로 실패(드라이버를 감싸 만듦) | 1 | 0 |
| 확인이 시간대 오류로 실패, 다시 열어 연결(드라이버를 감싸 만듦), 연결 끊기 전 / 뒤 | 3 / 1 | 2 / 0 |

## 롤백이 실패한 연결 닫기 (2026-12-27, 작업 818)

- 증상: Oracle에서 커밋하지 않은 변경이 있는 세션을 닫을 때 롤백이 오류로 끝나면 그 변경이 커밋되었다.
- 원인: `JDBCDataSource.closeConnection`은 롤백한 뒤 닫고, 롤백이 실패해도 닫는다. Oracle 드라이버의 `close()`는 자동 커밋이 아닌 연결의 열린 트랜잭션을 커밋한다.
- 고친 것: 롤백이 실패하면 닫기 전에 `Connection.abort`로 끊는다. 끊긴 세션의 트랜잭션은 서버가 롤백한다. 연결이 이미 끊겨서 실패한 롤백도 같다(더 끊을 것이 없다).
  `abort`가 없는 드라이버는 전처럼 닫기만 한다. 끊기도 전과 같은 작업 안에서 돌아 닫기 시간 제한(`CONNECTION_CLOSE_TIMEOUT`)이 그대로 걸린다.
- 모든 연결 닫기가 이 메서드를 거친다. 롤백이 성공하면 달라지는 것이 없다.

| 수동 커밋에서 `UPDATE`(1행)한 세션 닫기. 값은 다른 연결에서 읽음 | 전 | 후 |
|---|---|---|
| 롤백 성공 (Oracle, MariaDB, MySQL, PostgreSQL, SQL Server) | 커밋되지 않음 | 같음 |
| 롤백 실패(주입), Oracle | **커밋됨** | 커밋되지 않음 |
| 롤백 실패(주입), MariaDB, MySQL, PostgreSQL, SQL Server | 커밋되지 않음 | 같음 |

## 설계 결정과 이유

- **새 문구 묶음 `LifecycleMessages`**: 다른 작업이 같은 묶음 파일을 동시에 고치므로 충돌을 줄이려고 따로 두었다(셸 명령 승인과 같은 방식).
- **여러 연결 끊기는 한 질문**: 연결마다 물으면 열린 연결 수만큼 대화상자가 뜬다. 끝낼 때 질문과 같은 목록 방식으로 했다.
- **승인 대화상자는 셸 명령 승인과 같은 모양**: 저장된 설정의 코드를 실행하기 전 질문이라는 점이 같아서 같은 규칙(정확한 내용, 취소 기본)을 따랐다.
- **예전 승인을 이어받지 않고 다시 묻는다**: 이어받으려면 키 없는 지문을 계속 읽고 계산해야 한다. 한 번 더 묻고 예전 항목을 모두 지우는 쪽이 단순하고, 예전 지문도 남지 않는다.
- **절전은 묻지 않고 건너뜀**: 잠들기 직전에는 대화상자를 띄울 시간이 없고, 열린 트랜잭션을 버리는 것은 규칙 위반이다. 건너뛴 연결은 이후 복구 경로가 묻는다.
- **스마트 커밋은 바꾼 세션만 되돌림**: 업스트림처럼 모든 커밋 뒤 되돌리면 처음부터 수동 커밋인 연결의 커밋 방식이 사용자 모르게 바뀐다.
- **연결 새로 고침은 세션을 두고 다시 읽음(묻지 않음)**: 묻는 방식은 세션 상태를 매번 잃고 남는 세션을 따로 고쳐야 한다. 세션을 두면 물을 것도, 남을 것도 없다
  ("연결 새로 고침과 세션").

## upstream 대비 변경점

- 모델: `JDBCExecutionContext`가 닫힌 세션을 읽기가 다시 열 때 그 문맥의 설정으로 열고 잠금을 기다린 뒤 이미 열렸으면 하나 더 열지 않음("닫힌 세션을 다시 열 때"),
  `InvalidateJob.collectDependentDataSources` 공개, `InvalidateJob`의 결과를 모든 단계로 셈(마지막 단계만 세어 실패를 성공으로 알리던 버그), `QMUtils.getRecentTransactionStatements` 추가, `DataSourceMonitorJob`의 절전 닫기·깨어남 다시 초기화가
  쓰는 중인 연결을 건너뜀(`isInUse`, 유휴 연결 닫기의 조건을 이 함수로 뺌).
- PostgreSQL: `PostgreDataSource.refreshObject`가 `shutdown`하지 않고 세션이 있는 데이터베이스 객체를 둔 채 목록과 캐시를 다시 읽음(`reloadDatabases`),
  작업 중인 데이터베이스를 연결 설정의 것으로 되돌리지 않음.
- SWT UI 클래스(`UIServiceConnectionInitImpl`, `SQLiteExtensionConfirmationImpl`, `ConnectionLostDialog`, `DataSourceInvalidateHandler`, `DataSourceDisconnect*Handler`,
  `FolderDisconnectHandler`, `TransactionLogDialog`의 지난 트랜잭션, `ApplicationWorkbenchAdvisor.cancelRunningTasks`·`systemSleepListener`)는 #68에서 지워졌다.
  Swing 클래스는 동작만 맞춰 새로 썼다.
- SWT와 다른 동작: 연결 끊김 대화상자의 기본 단추(닫기), 여러 연결 끊기의 한 질문, 스마트 커밋 되돌리기 범위, 실행 중인 작업 질문에 "기다리기"를 더함.

## 확인 (2026-11-08)

이 브랜치의 제품 빌드를 복사해 자기 작업 공간·데이터 폴더(`CHROMITE_DATA`)로 실행하고, 프로세스 안에서 Swing API로 누르는 스크립트(OS 입력 없음)로
한국어(OS 기본)와 영어(`-nl en`) 두 번 확인했다. 연결: PostgreSQL 17(55432, 수동 커밋, 끊김 시험을 위해 내가 띄운 TCP 전달기 55499를 거침), PostgreSQL 자동 커밋
(스마트 커밋 시험용 유형), SQL Server 2022(51433, 수동 커밋), H2 2.4 내장(scratch 파일, URL에 `INIT=`), SQLite(scratch 파일, `enable_load_extension=true`).
확인용 DB `chr_p4_lifecycle`은 확인 뒤 지웠다. H2 드라이버는 앱이 Maven Central에서 scratch 데이터 폴더로 내려받았다.

| 확인 | 결과 |
|---|---|
| H2 연결(URL `INIT=`) | 승인 대화상자(연결·URL·SQL, 허용하고 연결 / 취소, 기본 취소). 취소 → "H2 initialization SQL execution was not approved", 연결 안 됨. 허용 → 연결, `settings\confirmed_connection_init_scripts.json`에 기록, 끊고 다시 연결하면 묻지 않음 |
| SQLite 확장 | 승인 대화상자(연결·URL). 취소 → 연결 안 됨. 허용 → 연결, 끊고 다시 연결하면 묻지 않음 |
| 그룹 연결 끊기·다른 연결 끊기(PG·SQL Server 창에 열린 UPDATE) | 한 질문에 두 세션("MSSQL test (SQLQuery2.sql)", "PG test (SQLQuery1.sql)"), 기본 취소. 취소 → 둘 다 연결 유지. 롤백 → 둘 다 끊김, 서버 세션 0, 행 그대로 |
| 무효화/다시 연결(PG 창에 열린 UPDATE) | 질문 "세션을 다시 열면 트랜잭션이 끝납니다". 취소 → 서버 `idle in transaction` 그대로. 롤백 → 주·메타데이터·창 세션이 모두 새 pid, 행 `orig`, 쿼리 창 그대로 |
| 연결 끊김(전달기를 끊고 PG에서 문장 오류를 `showError`로) | "연결 끊김: PG test", 08006 오류, 다시 연결 / 닫기(기본 닫기) |
| 다시 연결 실패(전달기 꺼짐) | 고치기 전: "활성 연결 수 3/3"이라는 거짓 성공 알림만(`InvalidateJob` 버그). 고친 뒤: "다시 열지 못했습니다" 08001, 연결 끊기 / 다시 시도 / 닫기. 전달기를 켜고 다시 시도 → "2/2" 성공. 영어에서 연결 끊기 → 끊김 |
| 드라이버 클래스 없음(H2 드라이버 클래스 이름을 메모리에서만 바꿈) | 고치기 전: 일반 오류 창. 고친 뒤: "드라이버 클래스를 찾지 못했습니다", 드라이버 편집… / 닫기 → 드라이버 편집 창이 열림 |
| 끝내기 + 실행 중인 쿼리(SQL Server `WAITFOR`) | "실행 중인 작업: Execute query", 기본 취소. 취소 → 앱·쿼리 그대로. 멈추고 끝내기(한국어) → 트랜잭션 질문 → 롤백 → 앱 종료, 행 `orig`, 서버 세션 0. 기다린 뒤 끝내기(영어) → 쿼리가 끝난 뒤 트랜잭션 질문 → 롤백 → 종료 |
| 스마트 커밋(Options > Connection Types에서 켬) | 자동 커밋 창에서 `SELECT`는 자동 커밋 그대로. `UPDATE` → 수동 커밋·열린 트랜잭션. 롤백·커밋 뒤 자동 커밋으로 돌아감(고치기 전 상태 줄은 수동 커밋으로 남아 보였음). 롤백한 행은 `orig`, 커밋한 행은 바뀜 |
| 트랜잭션 로그의 지난 트랜잭션 | PG: "커밋함 05:02:22", "롤백함 05:02:30", "열림" 세 줄. SQL Server(영어): Committed / Rolled back / Open |
| 절전(`OperationSystemState.toggleSleepMode`를 앱 안에서 부름, `connection.closeOnSleep` 켬) | 열린 트랜잭션이 있는 연결만 유지("kept open for sleep mode"), 나머지 원격 연결은 끊김. 한국어: PG 유지, SQL Server·PG 자동 끊김. 영어: SQL Server 유지, PG 둘 끊김 |

확인하지 못한 것: macOS의 실제 절전 알림(Windows에서는 JDK가 주지 않음), 깨어난 뒤 다시 초기화(감시 간격 20초 넘는 공백이 필요), 드라이버 라이선스 오류(만드는 코드가 없음).
## 남은 일

- 스마트 커밋의 연결별 값 화면(연결 대화상자 Options > Settings).
- Windows·Linux의 절전 알림(JDK가 주지 않는다). 깨어남은 감시 간격으로만 알아챈다.
- 스마트 커밋이 수동 커밋으로 바꾼 세션의 상태 줄 도구 설명은 "연결 설정은 지금 자동 커밋입니다. 다시 연결하면 적용됩니다"를 보인다(기존 문구). 커밋·롤백 뒤 돌아간다는 설명이 더 맞다.
- 끝낼 때 작업 목록의 이름은 모델 Job 이름이라 영어다(예: "Execute query").

## 변경 이력

- 2026-11-08 최초 작성: H2 초기화 SQL·SQLite 확장 승인, 여러 연결 끊기, 무효화·다시 연결, 연결 끊김·드라이버 오류 대화상자, 끝낼 때 실행 중인 작업,
  스마트 커밋, 트랜잭션 로그의 지난 트랜잭션, 절전 닫기·깨어남 다시 초기화의 트랜잭션 안전, 닫기 경로 전수 점검 (`chromite/p4-conn-lifecycle`).
  실행 확인 중 찾아 함께 고침: `InvalidateJob`의 거짓 성공, 연결 실패의 드라이버 클래스 없음 판단, 상태 줄 커밋 방식 다시 읽기
- 2026-11-08 B-S18(실행 중 커밋 방식 전환)을 [transactions.md](transactions.md) "커밋 방식 전환"에서 더해 범위 밖 줄을 고치고 남은 일에서 뺌
- 2026-11-11 다른 연결 끊기·모두 연결 끊기를 Registered Servers에서 Object Explorer 연결 메뉴로 옮기고 그룹 연결 끊기는 없앰(앱 변경 #48, `chromite/servers-tree`)
- 2026-11-12 닫기 경로 표의 쿼리 창 줄에 연결 변경(앱 변경 #73, `chromite/change-connection`)
- 2026-11-12 끊긴 세션의 오류 분류: 번들 DB 여섯 가지가 끊긴 세션에 내는 오류를 재고, SQL Server 596과 Altibase 4163을 연결 끊김으로
  (앱 변경 #75, `chromite/transfer-lost-connection`)
- 2026-11-13 "연결 새로 고침과 세션": PostgreSQL 연결 새로 고침이 모든 세션을 닫아 다른 창의 트랜잭션을 묻지 않고 롤백하고, 목록 밖 인스턴스에 다시 열린
  세션이 끊은 뒤에도 남던 것을 고침. 다른 번들 엔진은 닫지 않음을 확인. 닫기 경로 표에 새로 고침 줄(앱 변경 #109, `chromite/pg-refresh-sessions`).
  회귀 테스트는 실행하지 않았다. 영향받을 수 있는 기능: PostgreSQL 계열의 Object Explorer 새로 고침, DDL 뒤 탐색기 갱신, DB 콤보, 데이터 형식 목록
- 2026-11-15 "새로 고침의 다시 연결 갈래": `DataSourceDescriptor.refreshObject`의 `reconnect` 갈래에 사용자 세션을 가진 데이터 소스가 닿지 않음을
  코드로 확인(앱 변경 #111 (b), `chromite/refresh-followups`). 코드는 바꾸지 않았다
- 2026-11-25 "닫힌 세션을 다시 열 때": 메타데이터 세션의 설계(인스턴스마다 하나, 자동 커밋)를 적고, Invalidate/Reconnect 중의 읽기가 세션을 하나 더 열어 남기고
  메타데이터 세션을 수동 커밋으로 바꾸던 것을 고침(앱 변경 #186, `chromite/context-init-deadlock-others`). 회귀 테스트는 실행하지 않았다. 영향받을 수 있는 기능:
  모든 JDBC 연결의 Invalidate/Reconnect, 끊긴 세션 다시 열기, 실패한 다시 열기 뒤의 첫 읽기, 쿼리 창 세션의 커밋 방식·DB 선택
- 2026-12-15 SQLite 확장 오류의 "확장 설정 열기" 링크(앱 변경 376, P50, 결정 D57, `chromite/port-sqlite-extension-settings`). 남은 일에서 뺌
- 2026-12-15 "끝내기 질문과 다시 묻지 않음"(앱 변경 384, P33, 결정 D8·D9, `chromite/port-dont-ask-again`). 남은 일에서 뺌
- 2026-12-26 "함께 온 연결 요청": 연결 중에 온 다른 연결 요청이 바로 실패하던 것을 고침(결함 726, `chromite/task-726-wait-for-connect`). 스크립트 작업과
  저장된 쿼리 원본은 연결의 결과를 본다. 회귀 테스트는 실행하지 않았다. 영향받을 수 있는 기능: 모든 연결 요청, 연결 취소, 다시 연결
- 2026-12-26 "바꾸는 글의 판단", "실패하거나 취소된 글"(작업 730, `chromite/task-730-smart-commit-batches`): 스마트 커밋이 첫 낱말만 보아 배치 뒤쪽의 변경을
  자동 커밋으로 실행하고, 실패·취소 뒤 자동 커밋으로 되돌리며 앞 변경을 커밋하던 것을 고침. 회귀 테스트는 실행하지 않았다. 영향받을 수 있는 기능: 스마트 커밋,
  상태 줄과 닫기 질문의 "변경 있음", 트랜잭션 로그, 조회만 한 트랜잭션 끝내기
- 2026-12-26 "친 COMMIT과 ROLLBACK"(작업 733, `chromite/task-733-typed-rollback`): 편집기에 친 COMMIT·ROLLBACK 뒤에도 스마트 커밋이 바꾼 세션이 자동 커밋으로
  돌아가고, 자동 커밋에서 친 두 낱말이 커밋 방식을 바꾸지 않음. 회귀 테스트는 실행하지 않았다. 영향받을 수 있는 기능: 스마트 커밋, 쿼리 창의 COMMIT·ROLLBACK 문장, F5
  스크립트의 COMMIT·ROLLBACK
- 2026-12-26 "SQLite의 BEGIN"(작업 748, `chromite/task-748-sqlite-begin`): 스마트 커밋을 켠 창에서 친 `BEGIN`이 SQLite에서 실패하던 것을 고침. 회귀 테스트는 실행하지 않았다. 영향받을 수 있는
  기능: SQLite의 스마트 커밋, 트랜잭션 로그의 "변경 있음"
- 2026-12-27 "바꾸는 글의 판단"(작업 784, `chromite/task-784-with-search-cycle-change`): 스마트 커밋이 PostgreSQL의 SEARCH·CYCLE 절 뒤의 UPDATE를 놓치지 않음. 회귀 테스트는 실행하지 않았다
- 2026-12-27 "열다가 실패한 연결"(작업 790, `chromite/task-790-readonly-connect-leak`): 연 뒤에 실패한 연결을 닫음. 회귀 테스트는 실행하지 않았다. 영향받을 수 있는
  기능: 모든 JDBC 연결 열기, 연결 테스트, 연결 열기 시간 초과
- 2026-12-27 "열다가 실패한 연결"에 연 뒤의 확인을 더함(작업 793, `chromite/task-793-connect-check-leak`): MariaDB의 만료된 암호 확인과 HANA의 라이선스 확인이
  연결을 남기지 않음. 회귀 테스트는 실행하지 않았다. 영향받을 수 있는 기능: MySQL·MariaDB(OceanBase·TiDB의 MySQL 모델 포함)와 HANA의 연결 열기, 만료된 암호 바꾸기
- 2026-12-27 "롤백이 실패한 연결 닫기"(작업 818, `chromite/task-818-commit-text-and-close`): 롤백이 실패하면 닫기 전에 끊음. 회귀 테스트는 실행하지 않았다. 영향받을 수 있는
  기능: 모든 JDBC 세션 닫기(연결 끊기, 다시 연결, 창 닫기, 끝내기) 중 롤백이 실패한 경우
- 2026-12-28 "스마트 커밋": 문장 전의 커밋 방식을 기록에서 바로 읽음(작업 1052, `chromite/task-1052-messages`). 오류 복구가 문장마다 읽는
  트랜잭션 상태(`TransactionRecoveryGuard.Attempt`)는 작업 1099가 빠르게 함([idle-transactions.md](idle-transactions.md) "문장 분류"). 회귀 테스트는 실행하지 않았다. 영향받을 수 있는 기능: 스마트 커밋
- 2026-12-28 "입력한 커밋 방식": 입력한 글이 정한 수동 커밋을 스마트 커밋이 자동 커밋으로 되돌리지 않음(작업 1043, `chromite/task-1043-typed-commit-mode`). 회귀 테스트는 실행하지 않았다.
  영향받을 수 있는 기능: 스마트 커밋을 켠 창의 커밋 방식
- 2026-12-29 "초기화 SQL과 SQLite 확장 승인": 승인 기록의 지문을 보안 저장소의 키로 만듦(작업 1185, `chromite/task-1185-approval-fingerprints`). 회귀 테스트는 실행하지 않았다.
  영향받을 수 있는 기능: 초기화 SQL이 있는 H2 연결, 확장을 불러오는 SQLite 연결, 변수가 있는 셸 명령의 승인
- 2026-12-29 "URL의 비밀번호 가리기": 연결 오류와 앱 로그의 URL에서도 비밀번호를 가리고, 예약 실행의 작업 로그에 H2의 초기화 SQL을 적지 않음
  (작업 1200). 회귀 테스트는 실행하지 않았다.
- 2026-12-29 "URL의 비밀번호 가리기": 로그의 URL을 가리다 난 오류가 연결을 실패시키지 않음 (작업 1200)
- 2026-12-29 "초기화 SQL과 SQLite 확장 승인": 승인 창과 예약 실행의 작업 로그에 보이는 URL의 비밀번호를 가림(작업 1192). 회귀 테스트는 실행하지 않았다.
  영향받을 수 있는 기능: 초기화 SQL이 있는 H2 연결, 확장을 불러오는 SQLite 연결, 변수가 있는 셸 명령의 승인
- 2027-01-02 "연결 새로 고침과 세션": 서버에서 지운 PostgreSQL 데이터베이스는 세션이 있어도 목록에서 빠짐(작업 1432). 회귀 테스트는 실행하지 않았다.
  영향받을 수 있는 기능: PostgreSQL 연결의 새로 고침과 끊기
- 2027-01-02 "무효화·다시 연결": 터널을 같이 쓰는 연결들을 동시에 다시 연결하면 끝나지 않던 것을 고침(작업 1454). 회귀 테스트는 실행하지 않았다. 영향받을 수
  있는 기능: 무효화/다시 연결, 오류 뒤 자동 복구, 연결 유지 핑의 다시 연결
